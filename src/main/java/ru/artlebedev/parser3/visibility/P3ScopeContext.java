package ru.artlebedev.parser3.visibility;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.Parser3Language;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3MethodCallIndex;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.use.P3UseResolver;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Общий контекст области видимости для конкретной позиции курсора.
 *
 * Этот класс собирает в одном месте правила выбора файлов для completion,
 * navigation, documentation и references. Низкоуровневый граф подключений
 * остаётся в P3VisibilityService, а позиционные правила Parser3 применяются тут.
 */
public final class P3ScopeContext {

	private static final int MAX_USE_OFFSET_DEPTH = 10;
	private static final boolean DEBUG_PERF = false;
	private static final boolean DEBUG_REVERSE_CLASS_SEARCH = false;
	private static final int REVERSE_CLASS_PROGRESS_STEP = 100;
	private static final int REVERSE_CLASS_SLOW_MS = 25;
	private static final int REVERSE_CLASS_CACHE_MAX_SIZE = 256;
	private static final int MAX_REVERSE_USE_CONTEXT_DEPTH = 3;
	private static final int MAX_REVERSE_USE_CONTEXTS = 64;
	private static final int CLASS_SEARCH_FILES_CACHE_LIMIT = 256;
	private static final int INHERITED_MAIN_LOCALS_CACHE_LIMIT = 256;
	private static final int REVERSE_USE_CALLER_ORDERING_OFFSET = Integer.MIN_VALUE + 1;
	private static final @NotNull Object REVERSE_CLASS_SEARCH_CACHE_LOCK = new Object();
	private static final @NotNull Map<ReverseClassSearchCacheKey, List<VirtualFile>> REVERSE_CLASS_SEARCH_CACHE = new ConcurrentHashMap<>();
	private static final @NotNull Object REVERSE_CLASS_NAVIGATION_CACHE_LOCK = new Object();
	private static final @NotNull Map<ReverseClassNavigationCacheKey, List<VirtualFile>> REVERSE_CLASS_NAVIGATION_CACHE = new ConcurrentHashMap<>();
	private static final @NotNull Object REVERSE_USE_CONTEXT_CACHE_LOCK = new Object();
	private static final @NotNull Map<ReverseClassSearchCacheKey, ReverseUseContextData> REVERSE_USE_CONTEXT_CACHE = new ConcurrentHashMap<>();
	private static final Pattern REPLACE_USE_PATTERN = Pattern.compile(
			"\\^use\\s*\\[\\s*([^\\];]+)\\s*;[^\\]]*\\$\\.replace\\s*\\(\\s*true\\s*\\)[^\\]]*\\]",
			Pattern.MULTILINE | Pattern.CASE_INSENSITIVE
	);
	private static final Pattern CLASS_METHOD_CALL_PATTERN = Pattern.compile(
			"\\^\\s*(" + Parser3IdentifierUtils.NAME_REGEX + ")\\s*::?\\s*"
					+ Parser3IdentifierUtils.METHOD_NAME_REGEX + "\\s*([\\[\\(\\{])",
			Pattern.MULTILINE
	);

	private final @NotNull Project project;
	private final @NotNull VirtualFile currentFile;
	private final int cursorOffset;
	private final boolean allMethodsMode;
	private final @NotNull List<VirtualFile> visibleFiles;
	private final @NotNull List<VirtualFile> positionallyVisibleFiles;
	private final @NotNull List<VirtualFile> allProjectFiles;
	private final @NotNull List<VirtualFile> methodSearchFiles;
	private volatile @Nullable List<VirtualFile> classSearchFiles;
	private final @NotNull SharedClassSearchData sharedClassSearchData;
	private final @NotNull P3BoundedCache<String, List<VirtualFile>> classSearchFilesForClass;
	private final @NotNull List<VirtualFile> variableSearchFiles;
	private final @NotNull Map<VirtualFile, Integer> useOffsetMap;
	private final long useOffsetRevision;
	private final @NotNull Map<VirtualFile, Integer> variableUseOffsetMap;
	private final @NotNull Map<VirtualFile, Integer> variableSourceMaxOffsetMap;
	private final long variableOffsetRevision;
	private final boolean offsetSnapshotConsistent;
	private final @NotNull P3ScopeOffsetTracker offsetTracker;
	private final @NotNull Map<VirtualFile, Boolean> inheritedMainLocalsMap;
	private final @NotNull P3BoundedCache<VirtualFile, Boolean> inheritedMainLocalsFallbackCache;
	private final @NotNull SharedCurrentClassData sharedCurrentClassData;
	private final @NotNull SharedExternalScopeHash sharedExternalScopeHash;
	private final boolean hasAutouse;

	static void clearProjectCaches(@NotNull Project project) {
		String projectLocationHash = project.getLocationHash();
		if (projectLocationHash == null) {
			projectLocationHash = "";
		}
		String locationHash = projectLocationHash;
		synchronized (REVERSE_CLASS_SEARCH_CACHE_LOCK) {
			REVERSE_CLASS_SEARCH_CACHE.keySet().removeIf(
					key -> key.projectLocationHash.equals(locationHash));
		}
		synchronized (REVERSE_CLASS_NAVIGATION_CACHE_LOCK) {
			REVERSE_CLASS_NAVIGATION_CACHE.keySet().removeIf(
					key -> key.projectLocationHash.equals(locationHash));
		}
		synchronized (REVERSE_USE_CONTEXT_CACHE_LOCK) {
			REVERSE_USE_CONTEXT_CACHE.keySet().removeIf(
					key -> key.projectLocationHash.equals(locationHash));
		}
	}

	public P3ScopeContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		this(P3ScopeSnapshotCache.getInstance(project).getPrototype(currentFile, cursorOffset), cursorOffset);
	}

	private P3ScopeContext(@NotNull P3ScopeContext source, int cursorOffset) {
		this.project = source.project;
		this.currentFile = source.currentFile;
		this.cursorOffset = cursorOffset;
		this.allMethodsMode = source.allMethodsMode;
		this.visibleFiles = source.visibleFiles;
		this.positionallyVisibleFiles = source.positionallyVisibleFiles;
		this.allProjectFiles = source.allProjectFiles;
		this.methodSearchFiles = source.methodSearchFiles;
		this.sharedClassSearchData = source.sharedClassSearchData;
		this.classSearchFiles = sharedClassSearchData.files;
		this.classSearchFilesForClass = sharedClassSearchData.filesForClass;
		this.variableSearchFiles = source.variableSearchFiles;
		this.useOffsetMap = source.useOffsetMap;
		this.useOffsetRevision = source.useOffsetRevision;
		this.variableUseOffsetMap = source.variableUseOffsetMap;
		this.variableSourceMaxOffsetMap = source.variableSourceMaxOffsetMap;
		this.variableOffsetRevision = source.variableOffsetRevision;
		this.offsetSnapshotConsistent = source.offsetSnapshotConsistent;
		this.offsetTracker = source.offsetTracker;
		this.inheritedMainLocalsMap = source.inheritedMainLocalsMap;
		this.inheritedMainLocalsFallbackCache = source.inheritedMainLocalsFallbackCache;
		this.sharedCurrentClassData = source.sharedCurrentClassData;
		this.sharedExternalScopeHash = source.sharedExternalScopeHash;
		this.hasAutouse = source.hasAutouse;
	}

	/**
	 * Создаёт дешёвое представление того же structural segment для точного offset курсора.
	 */
	public @NotNull P3ScopeContext atCursorOffset(int cursorOffset) {
		return this.cursorOffset == cursorOffset ? this : new P3ScopeContext(this, cursorOffset);
	}

	static @NotNull StableFacts buildStableFacts(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull P3ScopeOffsetTracker offsetTracker
	) {
		return computeAtStableOffsetRevision(offsetTracker, offsetRevision -> {
			boolean allMethodsMode = Parser3ProjectSettings.getInstance(project).getMethodCompletionMode()
					== Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS;
			P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
			long visibleStart = perfNow();
			List<VirtualFile> visibleFiles = List.copyOf(visibilityService.getVisibleFiles(currentFile));
			logPerf("getVisibleFiles", visibleStart, currentFile, -1,
					"visibleFiles=" + visibleFiles.size());
			long allProjectStart = perfNow();
			List<VirtualFile> allProjectFiles = allMethodsMode
					? List.copyOf(visibilityService.getAllProjectFiles())
					: List.of();
			logPerf("getAllProjectFiles", allProjectStart, currentFile, -1,
					"allMethodsMode=" + allMethodsMode + " allProjectFiles=" + allProjectFiles.size());
			long useOffsetStart = perfNow();
			Map<VirtualFile, Integer> useOffsetMap = Map.copyOf(buildUseOffsetMap(project, currentFile));
			logPerf("buildUseOffsetMap", useOffsetStart, currentFile, -1,
					"useOffsets=" + useOffsetMap.size());
			return new StableFacts(
					allMethodsMode,
					visibleFiles,
					allProjectFiles,
					useOffsetMap,
					offsetTracker,
					offsetRevision);
		});
	}

	static <T> @NotNull T computeAtStableOffsetRevision(
			@NotNull P3ScopeOffsetTracker offsetTracker,
			@NotNull LongFunction<T> computation
	) {
		for (int attempt = 0; attempt < 3; attempt++) {
			long revision = offsetTracker.getRevision();
			T result = computation.apply(revision);
			if (offsetTracker.getRevision() == revision) {
				return result;
			}
			P3CompletionPerfLog.recordCounter("scope.stableFacts.concurrentRetry");
		}
		throw new ProcessCanceledException();
	}

	static @NotNull P3ScopeContext createFromStableFacts(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull StableFacts stableFacts
	) {
		return new P3ScopeContext(project, currentFile, cursorOffset, stableFacts);
	}

	private P3ScopeContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull StableFacts stableFacts
	) {
		this.project = project;
		this.currentFile = currentFile;
		this.cursorOffset = cursorOffset;
		this.allMethodsMode = stableFacts.allMethodsMode;
		this.visibleFiles = stableFacts.visibleFiles;
		this.allProjectFiles = stableFacts.allProjectFiles;
		this.useOffsetMap = stableFacts.useOffsetMap;
		this.useOffsetRevision = stableFacts.useOffsetRevision;
		this.offsetTracker = stableFacts.offsetTracker;
		this.sharedClassSearchData = new SharedClassSearchData();
		this.classSearchFilesForClass = sharedClassSearchData.filesForClass;
		this.inheritedMainLocalsFallbackCache =
				new P3BoundedCache<>(INHERITED_MAIN_LOCALS_CACHE_LIMIT);
		P3ScopeOffsetTracker.OffsetMapSnapshot<VirtualFile> currentUseOffsets =
				stableFacts.currentUseOffsetMap();
		Map<VirtualFile, Integer> currentUseOffsetMap = currentUseOffsets.offsets;
		long currentOffsetRevision = currentUseOffsets.revision;

		long totalStart = perfNow();
		long positionalStart = perfNow();
		this.positionallyVisibleFiles = List.copyOf(filterPositionallyVisibleFiles(
				visibleFiles, currentFile, currentUseOffsetMap, cursorOffset));
		logPerf("filterPositionallyVisibleFiles", positionalStart, currentFile, cursorOffset,
				"positionallyVisibleFiles=" + positionallyVisibleFiles.size());
		long modeStart = perfNow();
		this.methodSearchFiles = List.copyOf(buildModeSearchFiles());
		logPerf("buildModeSearchFiles", modeStart, currentFile, cursorOffset,
				"methodSearchFiles=" + methodSearchFiles.size());
		long inheritedStart = perfNow();
		this.inheritedMainLocalsMap = P3EffectiveScopeService.getInstance(project)
				.buildInheritedMainLocalsMap(positionallyVisibleFiles, currentFile, currentUseOffsetMap);
		logPerf("buildInheritedMainLocalsMap", inheritedStart, currentFile, cursorOffset,
				"inheritedMainLocals=" + inheritedMainLocalsMap.size());
		long classStart = perfNow();
		this.sharedCurrentClassData = loadCurrentClassData();
		this.sharedExternalScopeHash = new SharedExternalScopeHash();
		logPerf("findClassAtOffset", classStart, currentFile, cursorOffset,
				"currentClass=" + (sharedCurrentClassData.currentClass != null
						? sharedCurrentClassData.currentClass.getName()
						: "null"));
		long autouseStart = perfNow();
		this.hasAutouse = hasAutouseInFiles(project, methodSearchFiles);
		logPerf("hasAutouseInFiles", autouseStart, currentFile, cursorOffset,
				"hasAutouse=" + hasAutouse);
		long variableSearchStart = perfNow();
		VariableSearchData variableSearchData = buildVariableSearchData(
				project, currentFile, methodSearchFiles, hasAutouse && !allMethodsMode,
				List.of(), currentUseOffsetMap);
		this.variableSearchFiles = List.copyOf(variableSearchData.files);
		this.variableUseOffsetMap = Map.copyOf(variableSearchData.useOffsetMap);
		this.variableSourceMaxOffsetMap = Map.copyOf(variableSearchData.sourceMaxOffsetMap);
		this.variableOffsetRevision = currentOffsetRevision;
		this.offsetSnapshotConsistent = offsetTracker.getRevision() == currentOffsetRevision;
		logPerf("buildVariableSearchFiles", variableSearchStart, currentFile, cursorOffset,
				"variableSearchFiles=" + variableSearchFiles.size()
						+ " variableUseOffsets=" + variableUseOffsetMap.size());
		logPerf("total", totalStart, currentFile, cursorOffset,
				"allMethodsMode=" + allMethodsMode
						+ " visibleFiles=" + visibleFiles.size()
						+ " positionallyVisibleFiles=" + positionallyVisibleFiles.size()
						+ " methodSearchFiles=" + methodSearchFiles.size()
						+ " classSearchFiles=lazy"
						+ " variableSearchFiles=" + variableSearchFiles.size()
						+ " hasAutouse=" + hasAutouse);
	}

	private static long perfNow() {
		return DEBUG_PERF || P3CompletionPerfLog.metricsEnabled() ? System.currentTimeMillis() : 0;
	}

	private static void logPerf(
			@NotNull String step,
			long startTime,
			@NotNull VirtualFile file,
			int cursorOffset,
			@NotNull String details
	) {
		if (startTime <= 0) return;
		long elapsed = System.currentTimeMillis() - startTime;
		if (P3CompletionPerfLog.metricsEnabled()) {
			P3CompletionPerfLog.recordStage("P3ScopeContext", "stage=" + step, elapsed);
		}
		if (!DEBUG_PERF) return;
		System.out.println("[P3ScopeContext.PERF] " + step + ": "
				+ elapsed + "ms"
				+ " file=" + file.getName()
				+ " offset=" + cursorOffset
				+ " " + details);
	}

	static final class StableFacts {
		final boolean allMethodsMode;
		final @NotNull List<VirtualFile> visibleFiles;
		final @NotNull List<VirtualFile> allProjectFiles;
		final @NotNull Map<VirtualFile, Integer> useOffsetMap;
		final @NotNull P3ScopeOffsetTracker offsetTracker;
		final long useOffsetRevision;

		private StableFacts(
				boolean allMethodsMode,
				@NotNull List<VirtualFile> visibleFiles,
				@NotNull List<VirtualFile> allProjectFiles,
				@NotNull Map<VirtualFile, Integer> useOffsetMap,
				@NotNull P3ScopeOffsetTracker offsetTracker,
				long useOffsetRevision
		) {
			this.allMethodsMode = allMethodsMode;
			this.visibleFiles = visibleFiles;
			this.allProjectFiles = allProjectFiles;
			this.useOffsetMap = useOffsetMap;
			this.offsetTracker = offsetTracker;
			this.useOffsetRevision = useOffsetRevision;
		}

		private @NotNull P3ScopeOffsetTracker.OffsetMapSnapshot<VirtualFile> currentUseOffsetMap() {
			return offsetTracker.translateOffsets(useOffsetMap, useOffsetRevision);
		}

		@NotNull StableFacts rebased(@NotNull P3ScopeOffsetTracker rebasedOffsetTracker) {
			P3ScopeOffsetTracker.OffsetMapSnapshot<VirtualFile> currentOffsets =
					currentUseOffsetMap();
			return new StableFacts(
					allMethodsMode,
					visibleFiles,
					allProjectFiles,
					currentOffsets.offsets,
					rebasedOffsetTracker,
					rebasedOffsetTracker.getRevision());
		}
	}

	private static final class SharedClassSearchData {
		private volatile @Nullable List<VirtualFile> files;
		private final @NotNull P3BoundedCache<String, List<VirtualFile>> filesForClass =
				new P3BoundedCache<>(CLASS_SEARCH_FILES_CACHE_LIMIT);
	}

	private static final class SharedCurrentClassData {
		private volatile @Nullable P3ClassDeclaration currentClass;
		private volatile @Nullable CurrentClassRevision revision;

		private SharedCurrentClassData(
				@Nullable P3ClassDeclaration currentClass,
				@Nullable CurrentClassRevision revision
		) {
			this.currentClass = currentClass;
			this.revision = revision;
		}
	}

	private static final class SharedExternalScopeHash {
		private @Nullable Long value;

		synchronized @Nullable Long get() {
			return value;
		}

		synchronized long putIfAbsent(long hash) {
			if (value == null) value = hash;
			return value;
		}
	}

	private record CurrentClassRevision(
			boolean hasDocument,
			long documentStamp,
			long fileStamp
	) {
	}

	private @NotNull List<VirtualFile> buildModeSearchFiles() {
		if (allMethodsMode) {
			return allProjectFiles;
		}
		return positionallyVisibleFiles;
	}

	private @NotNull List<VirtualFile> buildClassSearchFiles(@NotNull P3VisibilityService visibilityService) {
		if (allMethodsMode) {
			return allProjectFiles;
		}
		return methodSearchFiles;
	}

	public @NotNull Project getProject() {
		return project;
	}

	public @NotNull VirtualFile getCurrentFile() {
		return currentFile;
	}

	public int getCursorOffset() {
		return cursorOffset;
	}

	public boolean isAllMethodsMode() {
		return allMethodsMode;
	}

	public @NotNull List<VirtualFile> getVisibleFiles() {
		return visibleFiles;
	}

	public @NotNull List<VirtualFile> getPositionallyVisibleFiles() {
		return positionallyVisibleFiles;
	}

	public @NotNull List<VirtualFile> getMethodSearchFiles() {
		return methodSearchFiles;
	}

	public @NotNull List<VirtualFile> getClassSearchFiles() {
		List<VirtualFile> cached = classSearchFiles;
		if (cached != null) {
			return cached;
		}
		cached = sharedClassSearchData.files;
		if (cached != null) {
			this.classSearchFiles = cached;
			return cached;
		}

		synchronized (sharedClassSearchData) {
			cached = sharedClassSearchData.files;
			if (cached == null) {
				P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
				long classSearchStart = perfNow();
				cached = List.copyOf(buildClassSearchFiles(visibilityService));
				sharedClassSearchData.files = cached;
				logPerf("buildClassSearchFiles", classSearchStart, currentFile, cursorOffset,
						"classSearchFiles=" + cached.size());
			}
			this.classSearchFiles = cached;
			return cached;
		}
	}

	public @NotNull List<VirtualFile> getClassSearchFilesForClass(@NotNull String className) {
		List<VirtualFile> cached = classSearchFilesForClass.get(className);
		if (cached != null) {
			if (DEBUG_PERF) {
				System.out.println("[P3ScopeContext.PERF] getClassSearchFilesForClass cacheHit: "
						+ " file=" + currentFile.getName()
						+ " offset=" + cursorOffset
						+ " class=" + className
						+ " result=" + cached.size());
			}
			return cached;
		}

		List<VirtualFile> classSearchFiles = getClassSearchFiles();
		List<VirtualFile> result;
		if (allMethodsMode) {
			result = classSearchFiles;
			return cacheClassSearchFiles(className, result);
		}
		if (hasAutouse) {
			result = extendWithAutouseClassFiles(className, classSearchFiles);
			return cacheClassSearchFiles(className, result);
		}

		int replaceOffset = findLastReplaceUseOffsetForClass(className);
		if (replaceOffset < 0) {
			result = classSearchFiles;
			return cacheClassSearchFiles(className, result);
		}

		result = new ArrayList<>();
		for (VirtualFile file : classSearchFiles) {
			if (file.equals(currentFile)) {
				result.add(file);
				continue;
			}

			int useOffset = getUseOffset(file);
			if (useOffset >= replaceOffset) {
				result.add(file);
			}
		}
		return cacheClassSearchFiles(className, result);
	}

	private @NotNull List<VirtualFile> cacheClassSearchFiles(
			@NotNull String className,
			@NotNull List<VirtualFile> files
	) {
		List<VirtualFile> immutableFiles = List.copyOf(files);
		return classSearchFilesForClass.putIfAbsent(className, immutableFiles);
	}

	private @NotNull List<VirtualFile> extendWithAutouseClassFiles(
			@NotNull String className,
			@NotNull List<VirtualFile> baseFiles
	) {
		LinkedHashSet<VirtualFile> result = new LinkedHashSet<>(baseFiles);
		LinkedHashSet<VirtualFile> autouseFiles = resolveAutouseClassFiles(project, className, methodSearchFiles);
		result.addAll(autouseFiles);
		if (DEBUG_PERF) {
			System.out.println("[P3ScopeContext.PERF] extendWithAutouseClassFiles: "
					+ " file=" + currentFile.getName()
					+ " offset=" + cursorOffset
					+ " class=" + className
					+ " baseFiles=" + baseFiles.size()
					+ " autouseFiles=" + autouseFiles.size()
					+ " result=" + result.size());
		}
		return new ArrayList<>(result);
	}

	public @NotNull List<VirtualFile> getVariableSearchFiles() {
		return variableSearchFiles;
	}

	boolean isOffsetSnapshotConsistent() {
		return offsetSnapshotConsistent;
	}

	public @Nullable P3ClassDeclaration getCurrentClass() {
		CurrentClassRevision revision = getCurrentClassRevision();
		if (revision == null) {
			return P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, cursorOffset);
		}
		if (revision.equals(sharedCurrentClassData.revision)) {
			return sharedCurrentClassData.currentClass;
		}

		synchronized (sharedCurrentClassData) {
			revision = getCurrentClassRevision();
			if (revision == null) {
				return P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, cursorOffset);
			}
			if (!revision.equals(sharedCurrentClassData.revision)) {
				SharedCurrentClassData refreshed = loadCurrentClassData();
				sharedCurrentClassData.currentClass = refreshed.currentClass;
				sharedCurrentClassData.revision = refreshed.revision;
			}
			return sharedCurrentClassData.currentClass;
		}
	}

	private @NotNull SharedCurrentClassData loadCurrentClassData() {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		for (int attempt = 0; attempt < 3; attempt++) {
			CurrentClassRevision before = getCurrentClassRevision();
			P3ClassDeclaration currentClass = classIndex.findClassAtOffset(currentFile, cursorOffset);
			if (before == null) {
				return new SharedCurrentClassData(currentClass, null);
			}
			CurrentClassRevision after = getCurrentClassRevision();
			if (before.equals(after)) {
				return new SharedCurrentClassData(currentClass, before);
			}
		}
		throw new ProcessCanceledException();
	}

	private @Nullable CurrentClassRevision getCurrentClassRevision() {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(currentFile);
		if (document != null && !PsiDocumentManager.getInstance(project).isCommitted(document)) {
			return null;
		}
		return new CurrentClassRevision(
				document != null,
				document != null ? document.getModificationStamp() : -1L,
				currentFile.getModificationStamp());
	}

	public boolean hasAutouse() {
		return hasAutouse;
	}

	public boolean canSeeMethodSourceFile(@NotNull VirtualFile sourceFile, @Nullable String ownerClassName) {
		if (methodSearchFiles.contains(sourceFile)) {
			return true;
		}
		return ownerClassName != null && !"MAIN".equals(ownerClassName) && hasAutouse;
	}

	public boolean canSeeClassSourceFile(@NotNull VirtualFile sourceFile) {
		return getClassSearchFiles().contains(sourceFile);
	}

	/**
	 * Проверяет видимость source-файла переменной в текущей позиции.
	 */
	public boolean canSeeVariableSourceFile(
			@NotNull VirtualFile sourceFile,
			@Nullable String ownerClassName
	) {
		if (allMethodsMode || sourceFile.equals(currentFile)) {
			return true;
		}
		if (ownerClassName != null) {
			return getClassSearchFilesForClass(ownerClassName).contains(sourceFile);
		}
		return variableSearchFiles.contains(sourceFile)
				&& isVariableSourceVisibleAtCursor(sourceFile);
	}

	private boolean canSeeClassSourceFile(
			@NotNull VirtualFile sourceFile,
			@NotNull List<String> classNames
	) {
		if (getClassSearchFiles().contains(sourceFile)) {
			return true;
		}
		if (classNames.isEmpty()) {
			return false;
		}
		for (String className : classNames) {
			if (getClassSearchFilesForClass(className).contains(sourceFile)) {
				return true;
			}
		}
		return false;
	}

	public int getUseOffset(@NotNull VirtualFile sourceFile) {
		return offsetTracker.toCurrentOffset(
				useOffsetMap.getOrDefault(sourceFile, -1), useOffsetRevision);
	}

	public int getVariableUseOffset(@NotNull VirtualFile sourceFile) {
		return offsetTracker.toCurrentOffset(
				variableUseOffsetMap.getOrDefault(sourceFile, -1), variableOffsetRevision);
	}

	public int getVariableSourceMaxOffset(@NotNull VirtualFile sourceFile) {
		int offset = variableSourceMaxOffsetMap.getOrDefault(sourceFile, Integer.MAX_VALUE);
		return sourceFile.equals(currentFile)
				? offsetTracker.toCurrentOffset(offset, variableOffsetRevision)
				: offset;
	}

	public boolean hasVariableUseOffset(@NotNull VirtualFile sourceFile) {
		return variableUseOffsetMap.containsKey(sourceFile);
	}

	public boolean isSourceVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		return allMethodsMode || isSourcePositionallyVisibleAtCursor(sourceFile);
	}

	public boolean isVariableSourceVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		if (allMethodsMode || sourceFile.equals(currentFile)) return true;
		int useOffset = getVariableUseOffset(sourceFile);
		return useOffset < 0 || useOffset < cursorOffset;
	}

	public boolean isSourcePositionallyVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		if (sourceFile.equals(currentFile)) return true;
		int useOffset = getUseOffset(sourceFile);
		return useOffset < 0 || useOffset < cursorOffset;
	}

	public boolean hasInheritedMainLocalsForSourceFile(@NotNull VirtualFile sourceFile) {
		Boolean inheritedFromCurrentVisibility = inheritedMainLocalsMap.get(sourceFile);
		if (inheritedFromCurrentVisibility != null) {
			return inheritedFromCurrentVisibility;
		}
		Boolean cached = inheritedMainLocalsFallbackCache.get(sourceFile);
		if (cached != null) return cached;
		boolean computed = P3EffectiveScopeService.getInstance(project)
				.hasInheritedMainLocalsAtFileEnd(sourceFile);
		return inheritedMainLocalsFallbackCache.putIfAbsent(sourceFile, computed);
	}

	public @Nullable Long getCachedExternalVariableScopeHash() {
		return sharedExternalScopeHash.get();
	}

	public long cacheExternalVariableScopeHash(long hash) {
		return sharedExternalScopeHash.putIfAbsent(hash);
	}

	public static @NotNull List<VirtualFile> getAllProjectFiles(@NotNull Project project) {
		return P3VisibilityService.getInstance(project).getAllProjectFiles();
	}

	public static @NotNull List<VirtualFile> getReverseClassSearchFiles(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile
	) {
		ReverseClassSearchCacheKey cacheKey = buildReverseClassSearchCacheKey(project, sourceFile);
		List<VirtualFile> cached = REVERSE_CLASS_SEARCH_CACHE.get(cacheKey);
		if (cached != null) {
			if (DEBUG_REVERSE_CLASS_SEARCH) {
				System.out.println("[P3ClassNav.PERF] reverseClassSearch CACHE HIT"
						+ " source=" + sourceFile.getPath()
						+ " result=" + cached.size());
			}
			return new ArrayList<>(cached);
		}

		long waitStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		synchronized (REVERSE_CLASS_SEARCH_CACHE_LOCK) {
			cached = REVERSE_CLASS_SEARCH_CACHE.get(cacheKey);
			if (cached != null) {
				if (DEBUG_REVERSE_CLASS_SEARCH) {
					System.out.println("[P3ClassNav.PERF] reverseClassSearch CACHE HIT_AFTER_WAIT"
							+ " wait=" + (System.currentTimeMillis() - waitStart) + "ms"
							+ " source=" + sourceFile.getPath()
							+ " result=" + cached.size());
				}
				return new ArrayList<>(cached);
			}
			List<VirtualFile> computed = computeReverseClassSearchFiles(project, sourceFile);
			if (REVERSE_CLASS_SEARCH_CACHE.size() >= REVERSE_CLASS_CACHE_MAX_SIZE) {
				REVERSE_CLASS_SEARCH_CACHE.clear();
			}
			REVERSE_CLASS_SEARCH_CACHE.put(cacheKey, List.copyOf(computed));
			return computed;
		}
	}

	public static @NotNull List<VirtualFile> getReverseClassNavigationFiles(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile,
			@NotNull String className
	) {
		ReverseClassNavigationCacheKey cacheKey = buildReverseClassNavigationCacheKey(project, sourceFile, className);
		List<VirtualFile> cached = REVERSE_CLASS_NAVIGATION_CACHE.get(cacheKey);
		if (cached != null) {
			if (DEBUG_REVERSE_CLASS_SEARCH) {
				System.out.println("[P3ClassNav.PERF] reverseClassNavigationSearch CACHE HIT"
						+ " source=" + sourceFile.getPath()
						+ " class=" + className
						+ " result=" + cached.size());
			}
			return new ArrayList<>(cached);
		}

		long waitStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		synchronized (REVERSE_CLASS_NAVIGATION_CACHE_LOCK) {
			cached = REVERSE_CLASS_NAVIGATION_CACHE.get(cacheKey);
			if (cached != null) {
				if (DEBUG_REVERSE_CLASS_SEARCH) {
					System.out.println("[P3ClassNav.PERF] reverseClassNavigationSearch CACHE HIT_AFTER_WAIT"
							+ " wait=" + (System.currentTimeMillis() - waitStart) + "ms"
							+ " source=" + sourceFile.getPath()
							+ " class=" + className
							+ " result=" + cached.size());
				}
				return new ArrayList<>(cached);
			}
			List<VirtualFile> computed = computeReverseClassNavigationFiles(project, sourceFile, className);
			if (REVERSE_CLASS_NAVIGATION_CACHE.size() >= REVERSE_CLASS_CACHE_MAX_SIZE) {
				REVERSE_CLASS_NAVIGATION_CACHE.clear();
			}
			REVERSE_CLASS_NAVIGATION_CACHE.put(cacheKey, List.copyOf(computed));
			return computed;
		}
	}

	private static @NotNull List<VirtualFile> computeReverseClassNavigationFiles(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile,
			@NotNull String className
	) {
		long totalStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		if (isAllMethodsMode(project)) {
			return getAllProjectFiles(project);
		}

		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3MethodCallIndex callIndex = P3MethodCallIndex.getInstance(project);
		LinkedHashSet<VirtualFile> candidateFiles = new LinkedHashSet<>();
		candidateFiles.add(sourceFile);

		long candidatesStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		for (P3ClassDeclaration declaration : classIndex.findByName(className)) {
			candidateFiles.add(declaration.getFile());
		}
		candidateFiles.addAll(classIndex.findChildClassFiles(className));
		candidateFiles.addAll(callIndex.findClassUsageFiles(className));
		long candidatesElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - candidatesStart : 0;

		long classNamesStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		List<String> sourceClassNames = getClassNamesFromFile(project, sourceFile);
		long classNamesElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - classNamesStart : 0;
		if (DEBUG_REVERSE_CLASS_SEARCH) {
			System.out.println("[P3ClassNav.PERF] reverseClassNavigationSearch START"
					+ " source=" + sourceFile.getPath()
					+ " class=" + className
					+ " sourceClasses=" + sourceClassNames
					+ " candidates=" + candidateFiles.size()
					+ " candidatesTime=" + candidatesElapsed + "ms"
					+ " classNamesTime=" + classNamesElapsed + "ms");
		}

		List<VirtualFile> result = new ArrayList<>();
		int slowCandidates = 0;
		for (VirtualFile candidateFile : candidateFiles) {
			long candidateStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
			P3ScopeContext candidateContext = new P3ScopeContext(project, candidateFile, getFileEndOffset(candidateFile));
			long contextElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - candidateStart : 0;
			long visibleStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
			boolean visible = candidateContext.canSeeClassSourceFile(sourceFile, sourceClassNames);
			long visibleElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - visibleStart : 0;
			long candidateElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - candidateStart : 0;
			if (visible) {
				result.add(candidateFile);
			}
			if (DEBUG_REVERSE_CLASS_SEARCH && candidateElapsed >= REVERSE_CLASS_SLOW_MS) {
				slowCandidates++;
				System.out.println("[P3ClassNav.PERF] reverseClassNavigationSearch SLOW candidate: "
						+ candidateElapsed + "ms"
						+ " context=" + contextElapsed + "ms"
						+ " canSee=" + visibleElapsed + "ms"
						+ " visible=" + visible
						+ " hasAutouse=" + candidateContext.hasAutouse()
						+ " methodFiles=" + candidateContext.getMethodSearchFiles().size()
						+ " file=" + candidateFile.getPath());
			}
		}

		if (DEBUG_REVERSE_CLASS_SEARCH) {
			System.out.println("[P3ClassNav.PERF] reverseClassNavigationSearch TOTAL: "
					+ (System.currentTimeMillis() - totalStart) + "ms"
					+ " source=" + sourceFile.getPath()
					+ " class=" + className
					+ " candidates=" + candidateFiles.size()
					+ " result=" + result.size()
					+ " slowCandidates=" + slowCandidates);
		}
		return result;
	}

	private static @NotNull List<VirtualFile> computeReverseClassSearchFiles(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile
	) {
		long totalStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		if (isAllMethodsMode(project)) {
			List<VirtualFile> allFiles = getAllProjectFiles(project);
			if (DEBUG_REVERSE_CLASS_SEARCH) {
				System.out.println("[P3ClassNav.PERF] reverseClassSearch allMethodsMode: "
						+ (System.currentTimeMillis() - totalStart) + "ms"
						+ " source=" + sourceFile.getPath()
						+ " result=" + allFiles.size());
			}
			return allFiles;
		}

		List<VirtualFile> result = new ArrayList<>();
		long classNamesStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		List<String> sourceClassNames = getClassNamesFromFile(project, sourceFile);
		long classNamesElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - classNamesStart : 0;
		long allFilesStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
		List<VirtualFile> allFiles = getAllProjectFiles(project);
		long allFilesElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - allFilesStart : 0;
		if (DEBUG_REVERSE_CLASS_SEARCH) {
			System.out.println("[P3ClassNav.PERF] reverseClassSearch START"
					+ " source=" + sourceFile.getPath()
					+ " sourceClasses=" + sourceClassNames
					+ " allFiles=" + allFiles.size()
					+ " classNamesTime=" + classNamesElapsed + "ms"
					+ " allFilesTime=" + allFilesElapsed + "ms");
		}

		int processed = 0;
		int slowCandidates = 0;
		for (VirtualFile candidateFile : allFiles) {
			processed++;
			long candidateStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
			P3ScopeContext candidateContext = new P3ScopeContext(project, candidateFile, getFileEndOffset(candidateFile));
			long contextElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - candidateStart : 0;
			long visibleStart = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() : 0;
			boolean visible = candidateContext.canSeeClassSourceFile(sourceFile, sourceClassNames);
			long visibleElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - visibleStart : 0;
			long candidateElapsed = DEBUG_REVERSE_CLASS_SEARCH ? System.currentTimeMillis() - candidateStart : 0;
			if (visible) {
				result.add(candidateFile);
			}
			if (DEBUG_REVERSE_CLASS_SEARCH) {
				if (candidateElapsed >= REVERSE_CLASS_SLOW_MS) {
					slowCandidates++;
					System.out.println("[P3ClassNav.PERF] reverseClassSearch SLOW candidate: "
							+ candidateElapsed + "ms"
							+ " context=" + contextElapsed + "ms"
							+ " canSee=" + visibleElapsed + "ms"
							+ " visible=" + visible
							+ " hasAutouse=" + candidateContext.hasAutouse()
							+ " methodFiles=" + candidateContext.getMethodSearchFiles().size()
							+ " file=" + candidateFile.getPath());
				} else if (processed % REVERSE_CLASS_PROGRESS_STEP == 0) {
					System.out.println("[P3ClassNav.PERF] reverseClassSearch progress"
							+ " processed=" + processed + "/" + allFiles.size()
							+ " matched=" + result.size()
							+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
				}
			}
		}
		if (DEBUG_REVERSE_CLASS_SEARCH) {
			System.out.println("[P3ClassNav.PERF] reverseClassSearch TOTAL: "
					+ (System.currentTimeMillis() - totalStart) + "ms"
					+ " source=" + sourceFile.getPath()
					+ " allFiles=" + allFiles.size()
					+ " result=" + result.size()
					+ " slowCandidates=" + slowCandidates);
		}
		return result;
	}

	private static @NotNull ReverseClassSearchCacheKey buildReverseClassSearchCacheKey(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new ReverseClassSearchCacheKey(
				project.getLocationHash(),
				sourceFile.getPath(),
				PsiModificationTracker.getInstance(project)
						.forLanguage(Parser3Language.INSTANCE)
						.getModificationCount(),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				settings.getMethodCompletionMode(),
				settings.getDocumentRootPath(),
				settings.getMainAutoPath()
		);
	}

	private static @NotNull ReverseClassNavigationCacheKey buildReverseClassNavigationCacheKey(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile,
			@NotNull String className
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new ReverseClassNavigationCacheKey(
				project.getLocationHash(),
				sourceFile.getPath(),
				className,
				PsiModificationTracker.getInstance(project)
						.forLanguage(Parser3Language.INSTANCE)
						.getModificationCount(),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				settings.getMethodCompletionMode(),
				settings.getDocumentRootPath(),
				settings.getMainAutoPath()
		);
	}

	private static final class ReverseClassSearchCacheKey {
		private final @NotNull String projectLocationHash;
		private final @NotNull String sourcePath;
		private final long parser3ModificationCount;
		private final long rootModificationCount;
		private final @NotNull Parser3ProjectSettings.MethodCompletionMode completionMode;
		private final @NotNull String documentRootPath;
		private final @NotNull String mainAutoPath;

		private ReverseClassSearchCacheKey(
				@Nullable String projectLocationHash,
				@NotNull String sourcePath,
				long parser3ModificationCount,
				long rootModificationCount,
				@NotNull Parser3ProjectSettings.MethodCompletionMode completionMode,
				@Nullable String documentRootPath,
				@Nullable String mainAutoPath
		) {
			this.projectLocationHash = projectLocationHash != null ? projectLocationHash : "";
			this.sourcePath = sourcePath;
			this.parser3ModificationCount = parser3ModificationCount;
			this.rootModificationCount = rootModificationCount;
			this.completionMode = completionMode;
			this.documentRootPath = documentRootPath != null ? documentRootPath : "";
			this.mainAutoPath = mainAutoPath != null ? mainAutoPath : "";
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ReverseClassSearchCacheKey)) return false;
			ReverseClassSearchCacheKey key = (ReverseClassSearchCacheKey) other;
			return parser3ModificationCount == key.parser3ModificationCount
					&& rootModificationCount == key.rootModificationCount
					&& projectLocationHash.equals(key.projectLocationHash)
					&& sourcePath.equals(key.sourcePath)
					&& completionMode == key.completionMode
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath);
		}

		@Override
		public int hashCode() {
			int result = projectLocationHash.hashCode();
			result = 31 * result + sourcePath.hashCode();
			result = 31 * result + Long.hashCode(parser3ModificationCount);
			result = 31 * result + Long.hashCode(rootModificationCount);
			result = 31 * result + completionMode.hashCode();
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			return result;
		}
	}

	private static final class ReverseClassNavigationCacheKey {
		private final @NotNull String projectLocationHash;
		private final @NotNull String sourcePath;
		private final @NotNull String className;
		private final long parser3ModificationCount;
		private final long rootModificationCount;
		private final @NotNull Parser3ProjectSettings.MethodCompletionMode completionMode;
		private final @NotNull String documentRootPath;
		private final @NotNull String mainAutoPath;

		private ReverseClassNavigationCacheKey(
				@Nullable String projectLocationHash,
				@NotNull String sourcePath,
				@NotNull String className,
				long parser3ModificationCount,
				long rootModificationCount,
				@NotNull Parser3ProjectSettings.MethodCompletionMode completionMode,
				@Nullable String documentRootPath,
				@Nullable String mainAutoPath
		) {
			this.projectLocationHash = projectLocationHash != null ? projectLocationHash : "";
			this.sourcePath = sourcePath;
			this.className = className;
			this.parser3ModificationCount = parser3ModificationCount;
			this.rootModificationCount = rootModificationCount;
			this.completionMode = completionMode;
			this.documentRootPath = documentRootPath != null ? documentRootPath : "";
			this.mainAutoPath = mainAutoPath != null ? mainAutoPath : "";
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ReverseClassNavigationCacheKey)) return false;
			ReverseClassNavigationCacheKey key = (ReverseClassNavigationCacheKey) other;
			return parser3ModificationCount == key.parser3ModificationCount
					&& rootModificationCount == key.rootModificationCount
					&& projectLocationHash.equals(key.projectLocationHash)
					&& sourcePath.equals(key.sourcePath)
					&& className.equals(key.className)
					&& completionMode == key.completionMode
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath);
		}

		@Override
		public int hashCode() {
			int result = projectLocationHash.hashCode();
			result = 31 * result + sourcePath.hashCode();
			result = 31 * result + className.hashCode();
			result = 31 * result + Long.hashCode(parser3ModificationCount);
			result = 31 * result + Long.hashCode(rootModificationCount);
			result = 31 * result + completionMode.hashCode();
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			return result;
		}
	}

	private static @NotNull List<String> getClassNamesFromFile(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile
	) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		LinkedHashSet<String> result = new LinkedHashSet<>();
		for (P3ClassDeclaration declaration : classIndex.findInFile(sourceFile)) {
			String name = declaration.getName();
			if (name != null && !name.isEmpty() && !"MAIN".equals(name)) {
				result.add(name);
			}
		}
		return new ArrayList<>(result);
	}

	public static @NotNull List<VirtualFile> filterFilesThatCanSeeMethod(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile,
			@Nullable String ownerClassName,
			@NotNull List<VirtualFile> candidateFiles
	) {
		if (isAllMethodsMode(project)) {
			return candidateFiles;
		}

		List<VirtualFile> result = new ArrayList<>();
		for (VirtualFile candidateFile : candidateFiles) {
			P3ScopeContext candidateContext = new P3ScopeContext(project, candidateFile, getFileEndOffset(candidateFile));
			if (candidateContext.canSeeMethodSourceFile(sourceFile, ownerClassName)) {
				result.add(candidateFile);
			}
		}
		return result;
	}

	public static @NotNull List<VirtualFile> filterFilesThatCanSeeVariable(
			@NotNull Project project,
			@NotNull VirtualFile sourceFile,
			@Nullable String ownerClassName,
			@NotNull List<VirtualFile> candidateFiles
	) {
		if (isAllMethodsMode(project)) {
			return candidateFiles;
		}

		List<VirtualFile> result = new ArrayList<>();
		for (VirtualFile candidateFile : candidateFiles) {
			P3ScopeContext candidateContext =
					new P3ScopeContext(project, candidateFile, Integer.MAX_VALUE);
			if (candidateContext.canSeeVariableSourceFile(sourceFile, ownerClassName)) {
				result.add(candidateFile);
			}
		}
		return result;
	}

	private static boolean isAllMethodsMode(@NotNull Project project) {
		return Parser3ProjectSettings.getInstance(project).getMethodCompletionMode()
				== Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS;
	}

	private int findLastReplaceUseOffsetForClass(@NotNull String className) {
		P3UseResolver useResolver = P3UseResolver.getInstance(project);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		int result = -1;
		String text = readFileTextSmart(currentFile);

		Matcher matcher = REPLACE_USE_PATTERN.matcher(text);
		while (matcher.find()) {
			if (matcher.start() >= cursorOffset) continue;

			String usePath = matcher.group(1).trim();
			VirtualFile resolved = useResolver.resolve(usePath, currentFile);
			if (resolved == null || !resolved.isValid()) continue;

			for (P3ClassDeclaration cls : classIndex.findInFile(resolved)) {
				if (className.equals(cls.getName())) {
					result = Math.max(result, matcher.start());
					break;
				}
			}
		}

		return result;
	}

	private static @NotNull String readFileTextSmart(@NotNull VirtualFile file) {
		String text = Parser3FileTextUtils.readTextForEditorOffsets(file);
		return text != null ? text : "";
	}

	private static int getFileEndOffset(@NotNull VirtualFile file) {
		return readFileTextSmart(file).length();
	}

	public static @NotNull List<VirtualFile> filterPositionallyVisibleFiles(
			@NotNull List<VirtualFile> files,
			@NotNull VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> useOffsetMap,
			int cursorOffset
	) {
		List<VirtualFile> result = new ArrayList<>();
		for (VirtualFile file : files) {
			if (isSourcePositionallyVisibleAtCursor(file, currentFile, useOffsetMap, cursorOffset)) {
				result.add(file);
			}
		}
		return result;
	}

	public static boolean isSourcePositionallyVisibleAtCursor(
			@NotNull VirtualFile sourceFile,
			@NotNull VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> useOffsetMap,
			int cursorOffset
	) {
		if (sourceFile.equals(currentFile)) return true;
		Integer useOffset = useOffsetMap.get(sourceFile);
		return useOffset == null || useOffset < cursorOffset;
	}

	public static @NotNull Map<VirtualFile, Integer> buildUseOffsetMap(
			@NotNull Project project,
			@NotNull VirtualFile currentFile
	) {
		Map<VirtualFile, Integer> map = new HashMap<>();
		Set<VirtualFile> visited = new HashSet<>();
		visited.add(currentFile);

		P3UseResolver useResolver = P3UseResolver.getInstance(project);
		addAlwaysVisibleAutoUseOffsets(project, currentFile, map, visited, useResolver);

		for (P3UseFileIndex.UseInfo info : P3UseFileIndex.getUseInfosSmart(currentFile, project, true)) {
			VirtualFile resolved = useResolver.resolve(info.fullPath, currentFile);
			if (resolved != null) {
				if (info.main) {
					addMainOptionAutoChainUseOffsets(project, resolved, info.offset, map, visited, useResolver, 0);
				}
				if (!visited.contains(resolved)) {
					addTransitiveUseOffsets(project, resolved, info.offset, map, visited, useResolver, 0);
				}
			}
		}

		return map;
	}

	private static void addAlwaysVisibleAutoUseOffsets(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> map,
			@NotNull Set<VirtualFile> visited,
			@NotNull P3UseResolver useResolver
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		VirtualFile mainAuto = settings.getMainAuto();
		if (mainAuto != null && mainAuto.isValid() && !mainAuto.equals(currentFile)) {
			addTransitiveUseOffsets(project, mainAuto, -1, map, visited, useResolver, 0);
		}

		P3AutoChainService autoChainService = P3AutoChainService.getInstance(project);
		for (VirtualFile autoP : autoChainService.buildChain(currentFile)) {
			if (!autoP.equals(currentFile)) {
				addTransitiveUseOffsets(project, autoP, -1, map, visited, useResolver, 0);
			}
		}
	}

	public static @NotNull VariableSearchData buildVariableSearchData(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull List<VirtualFile> baseSearchFiles
	) {
		Map<VirtualFile, Integer> useOffsetMap = buildUseOffsetMap(project, currentFile);
		boolean hasAutouse = !isAllMethodsMode(project) && hasAutouseInFiles(project, baseSearchFiles);
		return buildVariableSearchData(
				project, currentFile, baseSearchFiles, hasAutouse, List.of(), useOffsetMap);
	}

	private static @NotNull VariableSearchData buildVariableSearchData(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull List<VirtualFile> baseSearchFiles,
			boolean hasAutouse,
			@NotNull List<VirtualFile> classSearchFiles,
			@NotNull Map<VirtualFile, Integer> baseUseOffsetMap
	) {
		Map<VirtualFile, Integer> variableUseOffsetMap = new HashMap<>(baseUseOffsetMap);
		Map<VirtualFile, Integer> sourceMaxOffsetMap = new HashMap<>();
		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>(baseSearchFiles);
		if (hasAutouse) {
			addAutouseClassLoadedFiles(project, currentFile, baseSearchFiles, classSearchFiles,
					variableUseOffsetMap, files);
		}
		addReverseUseCallerContexts(project, currentFile, variableUseOffsetMap, sourceMaxOffsetMap, files);
		return new VariableSearchData(new ArrayList<>(files), variableUseOffsetMap, sourceMaxOffsetMap);
	}

	private static void addReverseUseCallerContexts(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> variableUseOffsetMap,
			@NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap,
			@NotNull LinkedHashSet<VirtualFile> resultFiles
	) {
		ReverseUseContextData data = getReverseUseContextData(project, currentFile);
		P3ScopeSnapshotCache.getInstance(project).registerReverseDependencies(
				currentFile, data.sourceMaxOffsetMap.keySet());
		resultFiles.addAll(data.files);
		for (Map.Entry<VirtualFile, Integer> entry : data.useOffsetMap.entrySet()) {
			variableUseOffsetMap.putIfAbsent(entry.getKey(), entry.getValue());
		}
		for (Map.Entry<VirtualFile, Integer> entry : data.sourceMaxOffsetMap.entrySet()) {
			Integer existingMaxOffset = sourceMaxOffsetMap.get(entry.getKey());
			if (existingMaxOffset == null || entry.getValue() < existingMaxOffset) {
				sourceMaxOffsetMap.put(entry.getKey(), entry.getValue());
			}
		}
	}

	private static @NotNull ReverseUseContextData getReverseUseContextData(
			@NotNull Project project,
			@NotNull VirtualFile currentFile
	) {
		ReverseClassSearchCacheKey cacheKey = buildReverseClassSearchCacheKey(project, currentFile);
		ReverseUseContextData cached = REVERSE_USE_CONTEXT_CACHE.get(cacheKey);
		if (cached != null) {
			P3CompletionPerfLog.recordCache("reverseUseContext", "hit");
			return cached;
		}

		synchronized (REVERSE_USE_CONTEXT_CACHE_LOCK) {
			cached = REVERSE_USE_CONTEXT_CACHE.get(cacheKey);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("reverseUseContext", "lockedHit");
				return cached;
			}
			P3CompletionPerfLog.recordCache("reverseUseContext", "miss");
			ReverseUseContextData computed = computeReverseUseContextData(project, currentFile);
			if (REVERSE_USE_CONTEXT_CACHE.size() >= REVERSE_CLASS_CACHE_MAX_SIZE) {
				REVERSE_USE_CONTEXT_CACHE.clear();
			}
			REVERSE_USE_CONTEXT_CACHE.put(cacheKey, computed);
			return computed;
		}
	}

	private static @NotNull ReverseUseContextData computeReverseUseContextData(
			@NotNull Project project,
			@NotNull VirtualFile currentFile
	) {
		Map<VirtualFile, Integer> variableUseOffsetMap = new HashMap<>();
		Map<VirtualFile, Integer> sourceMaxOffsetMap = new HashMap<>();
		LinkedHashSet<VirtualFile> resultFiles = new LinkedHashSet<>();
		P3UseResolver useResolver = P3UseResolver.getInstance(project);
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		FileBasedIndex index = FileBasedIndex.getInstance();
		GlobalSearchScope scope = P3IndexMaintenance.getParser3IndexScope(project);
		Set<String> visitedEdges = new HashSet<>();
		int[] contextCount = {0};
		addReverseUseCallerContexts(
				project,
				currentFile,
				useResolver,
				visibilityService,
				index,
				scope,
				variableUseOffsetMap,
				sourceMaxOffsetMap,
				resultFiles,
				visitedEdges,
				contextCount,
				0);
		P3CompletionPerfLog.recordCounter("scope.reverseUse.contexts", contextCount[0]);
		P3CompletionPerfLog.recordCounter("scope.reverseUse.compute");
		return new ReverseUseContextData(
				List.copyOf(resultFiles),
				Map.copyOf(variableUseOffsetMap),
				Map.copyOf(sourceMaxOffsetMap));
	}

	private static void addReverseUseCallerContexts(
			@NotNull Project project,
			@NotNull VirtualFile targetFile,
			@NotNull P3UseResolver useResolver,
			@NotNull P3VisibilityService visibilityService,
			@NotNull FileBasedIndex index,
			@NotNull GlobalSearchScope scope,
			@NotNull Map<VirtualFile, Integer> variableUseOffsetMap,
			@NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap,
			@NotNull LinkedHashSet<VirtualFile> resultFiles,
			@NotNull Set<String> visitedEdges,
			@NotNull int[] contextCount,
			int depth
	) {
		if (depth >= MAX_REVERSE_USE_CONTEXT_DEPTH || contextCount[0] >= MAX_REVERSE_USE_CONTEXTS) return;

		Collection<VirtualFile> candidateFiles = index.getContainingFiles(
				P3UseFileIndex.NAME,
				targetFile.getName(),
				scope
		);
		for (VirtualFile callerFile : candidateFiles) {
			if (contextCount[0] >= MAX_REVERSE_USE_CONTEXTS) return;
			if (!callerFile.isValid() || callerFile.equals(targetFile)) continue;

			List<P3UseFileIndex.UseInfo> useInfos =
					P3UseFileIndex.getUseInfosSmart(callerFile, project, true);
			if (useInfos == null || useInfos.isEmpty()) continue;

			for (P3UseFileIndex.UseInfo useInfo : useInfos) {
				if (contextCount[0] >= MAX_REVERSE_USE_CONTEXTS) return;
				if (useInfo.inComment) continue;
				VirtualFile resolved = useResolver.resolve(useInfo.fullPath, callerFile);
				if (!targetFile.equals(resolved)) continue;

				String edgeKey = callerFile.getPath() + "\n" + useInfo.offset + "\n" + targetFile.getPath();
				if (!visitedEdges.add(edgeKey)) continue;
				contextCount[0]++;
				addReverseUseCallerPrefix(
						project,
						callerFile,
						useInfo.offset,
						visibilityService,
						variableUseOffsetMap,
						sourceMaxOffsetMap,
						resultFiles);
				addReverseUseCallerContexts(
						project,
						callerFile,
						useResolver,
						visibilityService,
						index,
						scope,
						variableUseOffsetMap,
						sourceMaxOffsetMap,
						resultFiles,
						visitedEdges,
						contextCount,
						depth + 1);
			}
		}
	}

	private static void addReverseUseCallerPrefix(
			@NotNull Project project,
			@NotNull VirtualFile callerFile,
			int useOffset,
			@NotNull P3VisibilityService visibilityService,
			@NotNull Map<VirtualFile, Integer> variableUseOffsetMap,
			@NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap,
			@NotNull LinkedHashSet<VirtualFile> resultFiles
	) {
		Map<VirtualFile, Integer> callerUseOffsetMap = buildUseOffsetMap(project, callerFile);
		List<VirtualFile> callerVisiblePrefix = filterPositionallyVisibleFiles(
				visibilityService.getVisibleFiles(callerFile),
				callerFile,
				callerUseOffsetMap,
				useOffset
		);
		for (VirtualFile visibleFile : callerVisiblePrefix) {
			resultFiles.add(visibleFile);
			variableUseOffsetMap.putIfAbsent(visibleFile, REVERSE_USE_CALLER_ORDERING_OFFSET);
			if (visibleFile.equals(callerFile)) {
				Integer existingMaxOffset = sourceMaxOffsetMap.get(visibleFile);
				if (existingMaxOffset == null || useOffset < existingMaxOffset) {
					sourceMaxOffsetMap.put(visibleFile, useOffset);
				}
			}
		}
	}

	private static void addAutouseClassLoadedFiles(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull List<VirtualFile> sourceFiles,
			@NotNull List<VirtualFile> classSearchFiles,
			@NotNull Map<VirtualFile, Integer> variableUseOffsetMap,
			@NotNull LinkedHashSet<VirtualFile> resultFiles
	) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		Set<VirtualFile> classSearchFileSet = new HashSet<>(classSearchFiles);
		boolean filterByClassSearchFiles = !classSearchFiles.isEmpty();

		for (VirtualFile sourceFile : sourceFiles) {
			if (!sourceFile.isValid()) continue;
			String text = readFileTextSmart(sourceFile);
			if (text.isEmpty()) continue;

			Matcher matcher = CLASS_METHOD_CALL_PATTERN.matcher(text);
			while (matcher.find()) {
				if (ru.artlebedev.parser3.utils.Parser3ClassUtils.isOffsetInComment(text, matcher.start())) continue;
				String className = matcher.group(1);
				if ("MAIN".equals(className) || "BASE".equals(className)) continue;

				int loadOffset = sourceFile.equals(currentFile)
						? matcher.start()
						: variableUseOffsetMap.getOrDefault(sourceFile, -1);
				for (P3ClassDeclaration declaration : classIndex.findByName(className)) {
					VirtualFile classFile = declaration.getFile();
					if (!classFile.isValid()) continue;
					if (filterByClassSearchFiles && !classSearchFileSet.contains(classFile)) continue;
					resultFiles.add(classFile);
					Integer existingOffset = variableUseOffsetMap.get(classFile);
					if (existingOffset == null || loadOffset < existingOffset) {
						variableUseOffsetMap.put(classFile, loadOffset);
					}
				}
			}
		}
	}

	private static @NotNull LinkedHashSet<VirtualFile> resolveAutouseClassFiles(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> sourceFiles
	) {
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3UseResolver useResolver = P3UseResolver.getInstance(project);
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		LinkedHashSet<VirtualFile> result = new LinkedHashSet<>();
		boolean hasVisibleAutouse = false;

		for (VirtualFile file : sourceFiles) {
			if (!file.isValid()) continue;
			List<P3MethodDeclaration> methods = methodIndex.findInFiles("autouse", java.util.Collections.singletonList(file));
			for (P3MethodDeclaration method : methods) {
				P3ClassDeclaration clazz = classIndex.findClassAtOffset(method.getFile(), method.getOffset());
				if (clazz != null && !clazz.isMainClass() && !"MAIN".equals(clazz.getName())) {
					continue;
				}
				hasVisibleAutouse = true;
				for (String usePath : extractAutouseUsePaths(method, className)) {
					VirtualFile resolved = useResolver.resolve(usePath, method.getFile());
					if (resolved == null || !resolved.isValid()) {
						continue;
					}
					result.add(resolved);
					result.addAll(visibilityService.getVisibleFiles(resolved));
				}
			}
		}

		if (result.isEmpty() && hasVisibleAutouse) {
			for (P3ClassDeclaration declaration : classIndex.findByName(className)) {
				VirtualFile classFile = declaration.getFile();
				if (classFile == null || !classFile.isValid()) {
					continue;
				}
				result.add(classFile);
				result.addAll(visibilityService.getVisibleFiles(classFile));
			}
		}

		return result;
	}

	private static @NotNull List<String> extractAutouseUsePaths(
			@NotNull P3MethodDeclaration method,
			@NotNull String className
	) {
		String text = readFileTextSmart(method.getFile());
		if (text.isEmpty() || method.getOffset() < 0 || method.getOffset() >= text.length()) {
			return List.of();
		}
		int end = findNextMethodOffset(text, method.getOffset() + 1);
		String body = text.substring(method.getOffset(), end);
		List<String> result = new ArrayList<>();
		int pos = 0;
		while (pos < body.length()) {
			int start = body.indexOf("^use[", pos);
			if (start < 0) {
				break;
			}
			int pathStart = start + "^use[".length();
			int pathEnd = body.indexOf(']', pathStart);
			if (pathEnd < 0) {
				break;
			}
			String path = body.substring(pathStart, pathEnd).trim();
			String resolvedPath = substituteAutouseClassName(path, method.getParameterNames(), className);
			if (!resolvedPath.isEmpty() && resolvedPath.indexOf('$') < 0) {
				result.add(resolvedPath);
			}
			pos = pathEnd + 1;
		}
		return result;
	}

	private static int findNextMethodOffset(@NotNull String text, int startOffset) {
		int pos = startOffset;
		while (pos < text.length()) {
			int lineStart = text.indexOf('\n', pos);
			if (lineStart < 0 || lineStart + 1 >= text.length()) {
				return text.length();
			}
			int candidate = lineStart + 1;
			if (text.charAt(candidate) == '@'
					&& candidate + 1 < text.length()
					&& (Character.isLetter(text.charAt(candidate + 1)) || text.charAt(candidate + 1) == '_')) {
				return candidate;
			}
			pos = candidate;
		}
		return text.length();
	}

	private static @NotNull String substituteAutouseClassName(
			@NotNull String path,
			@NotNull List<String> parameterNames,
			@NotNull String className
	) {
		String result = stripQuotes(path);
		for (String parameterName : parameterNames) {
			result = result.replace("${" + parameterName + "}", className);
			result = result.replace("$" + parameterName, className);
		}
		return result;
	}

	private static @NotNull String stripQuotes(@NotNull String value) {
		if (value.length() >= 2) {
			char first = value.charAt(0);
			char last = value.charAt(value.length() - 1);
			if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
				return value.substring(1, value.length() - 1);
			}
		}
		return value;
	}

	public static final class VariableSearchData {
		public final @NotNull List<VirtualFile> files;
		public final @NotNull Map<VirtualFile, Integer> useOffsetMap;
		public final @NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap;

		private VariableSearchData(
				@NotNull List<VirtualFile> files,
				@NotNull Map<VirtualFile, Integer> useOffsetMap,
				@NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap
		) {
			this.files = files;
			this.useOffsetMap = useOffsetMap;
			this.sourceMaxOffsetMap = sourceMaxOffsetMap;
		}
	}

	private static final class ReverseUseContextData {
		private final @NotNull List<VirtualFile> files;
		private final @NotNull Map<VirtualFile, Integer> useOffsetMap;
		private final @NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap;

		private ReverseUseContextData(
				@NotNull List<VirtualFile> files,
				@NotNull Map<VirtualFile, Integer> useOffsetMap,
				@NotNull Map<VirtualFile, Integer> sourceMaxOffsetMap
		) {
			this.files = files;
			this.useOffsetMap = useOffsetMap;
			this.sourceMaxOffsetMap = sourceMaxOffsetMap;
		}
	}

	private static void addTransitiveUseOffsets(
			@NotNull Project project,
			@NotNull VirtualFile file,
			int rootUseOffset,
			@NotNull Map<VirtualFile, Integer> map,
			@NotNull Set<VirtualFile> visited,
			@NotNull P3UseResolver useResolver,
			int depth
	) {
		if (depth >= MAX_USE_OFFSET_DEPTH || !visited.add(file)) return;

		map.put(file, rootUseOffset);

		for (P3UseFileIndex.UseInfo info : P3UseFileIndex.getUseInfosSmart(file, project, true)) {
			VirtualFile resolved = useResolver.resolve(info.fullPath, file);
			if (resolved != null) {
				if (info.main) {
					addMainOptionAutoChainUseOffsets(project, resolved, rootUseOffset, map, visited, useResolver, depth + 1);
				}
				if (!visited.contains(resolved)) {
					addTransitiveUseOffsets(project, resolved, rootUseOffset, map, visited, useResolver, depth + 1);
				}
			}
		}
	}

	private static void addMainOptionAutoChainUseOffsets(
			@NotNull Project project,
			@NotNull VirtualFile targetFile,
			int rootUseOffset,
			@NotNull Map<VirtualFile, Integer> map,
			@NotNull Set<VirtualFile> visited,
			@NotNull P3UseResolver useResolver,
			int depth
	) {
		if (depth >= MAX_USE_OFFSET_DEPTH) return;

		P3AutoChainService autoChainService = P3AutoChainService.getInstance(project);
		for (VirtualFile autoP : autoChainService.buildChain(targetFile)) {
			addTransitiveUseOffsets(project, autoP, rootUseOffset, map, visited, useResolver, depth + 1);
		}
	}

	private static boolean hasAutouseInFiles(
			@NotNull Project project,
			@NotNull List<VirtualFile> files
	) {
		return P3MethodIndex.getInstance(project)
				.hasTopLevelMethodInFiles("autouse", files);
	}
}
