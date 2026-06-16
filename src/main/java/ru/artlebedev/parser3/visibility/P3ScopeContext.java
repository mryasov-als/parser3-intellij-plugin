package ru.artlebedev.parser3.visibility;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.Parser3Language;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3MethodCallIndex;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.use.P3UseResolver;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
	private static final @NotNull Object REVERSE_CLASS_SEARCH_CACHE_LOCK = new Object();
	private static final @NotNull Map<ReverseClassSearchCacheKey, List<VirtualFile>> REVERSE_CLASS_SEARCH_CACHE = new ConcurrentHashMap<>();
	private static final @NotNull Object REVERSE_CLASS_NAVIGATION_CACHE_LOCK = new Object();
	private static final @NotNull Map<ReverseClassNavigationCacheKey, List<VirtualFile>> REVERSE_CLASS_NAVIGATION_CACHE = new ConcurrentHashMap<>();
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
	private @Nullable List<VirtualFile> classSearchFiles;
	private final @NotNull Map<String, List<VirtualFile>> classSearchFilesForClass = new HashMap<>();
	private final @NotNull List<VirtualFile> variableSearchFiles;
	private final @NotNull Map<VirtualFile, Integer> useOffsetMap;
	private final @NotNull Map<VirtualFile, Integer> variableUseOffsetMap;
	private final @NotNull Map<VirtualFile, Integer> variableSourceMaxOffsetMap;
	private final @NotNull Map<VirtualFile, Boolean> inheritedMainLocalsMap;
	private final @Nullable P3ClassDeclaration currentClass;
	private final boolean hasAutouse;

	public P3ScopeContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		this.project = project;
		this.currentFile = currentFile;
		this.cursorOffset = cursorOffset;
		this.allMethodsMode = Parser3ProjectSettings.getInstance(project).getMethodCompletionMode()
				== Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS;

		long totalStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		long visibleStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.visibleFiles = visibilityService.getVisibleFiles(currentFile);
		logPerf("getVisibleFiles", visibleStart, currentFile, cursorOffset,
				"visibleFiles=" + visibleFiles.size());
		long allProjectStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.allProjectFiles = allMethodsMode
				? visibilityService.getAllProjectFiles()
				: new ArrayList<>();
		logPerf("getAllProjectFiles", allProjectStart, currentFile, cursorOffset,
				"allMethodsMode=" + allMethodsMode + " allProjectFiles=" + allProjectFiles.size());
		long useOffsetStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.useOffsetMap = buildUseOffsetMap(project, currentFile);
		logPerf("buildUseOffsetMap", useOffsetStart, currentFile, cursorOffset,
				"useOffsets=" + useOffsetMap.size());
		long positionalStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.positionallyVisibleFiles = filterPositionallyVisibleFiles(
				visibleFiles, currentFile, useOffsetMap, cursorOffset);
		logPerf("filterPositionallyVisibleFiles", positionalStart, currentFile, cursorOffset,
				"positionallyVisibleFiles=" + positionallyVisibleFiles.size());
		long modeStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.methodSearchFiles = buildModeSearchFiles();
		logPerf("buildModeSearchFiles", modeStart, currentFile, cursorOffset,
				"methodSearchFiles=" + methodSearchFiles.size());
		long inheritedStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.inheritedMainLocalsMap = P3EffectiveScopeService.getInstance(project)
				.buildInheritedMainLocalsMap(positionallyVisibleFiles, currentFile);
		logPerf("buildInheritedMainLocalsMap", inheritedStart, currentFile, cursorOffset,
				"inheritedMainLocals=" + inheritedMainLocalsMap.size());
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		long classStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.currentClass = classIndex.findClassAtOffset(currentFile, cursorOffset);
		logPerf("findClassAtOffset", classStart, currentFile, cursorOffset,
				"currentClass=" + (currentClass != null ? currentClass.getName() : "null"));
		long autouseStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		this.hasAutouse = hasAutouseInFiles(project, methodSearchFiles);
		logPerf("hasAutouseInFiles", autouseStart, currentFile, cursorOffset,
				"hasAutouse=" + hasAutouse);
		long variableSearchStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		VariableSearchData variableSearchData = buildVariableSearchData(
				project, currentFile, methodSearchFiles, hasAutouse && !allMethodsMode, List.of(), useOffsetMap);
		this.variableSearchFiles = variableSearchData.files;
		this.variableUseOffsetMap = variableSearchData.useOffsetMap;
		this.variableSourceMaxOffsetMap = variableSearchData.sourceMaxOffsetMap;
		logPerf("buildVariableSearchFiles", variableSearchStart, currentFile, cursorOffset,
				"variableSearchFiles=" + variableSearchFiles.size()
						+ " variableUseOffsets=" + variableUseOffsetMap.size());
		if (DEBUG_PERF) {
			System.out.println("[P3ScopeContext.PERF] TOTAL: "
					+ (System.currentTimeMillis() - totalStart) + "ms"
					+ " file=" + currentFile.getName()
					+ " offset=" + cursorOffset
					+ " allMethodsMode=" + allMethodsMode
					+ " visibleFiles=" + visibleFiles.size()
					+ " positionallyVisibleFiles=" + positionallyVisibleFiles.size()
					+ " methodSearchFiles=" + methodSearchFiles.size()
					+ " classSearchFiles=lazy"
					+ " variableSearchFiles=" + variableSearchFiles.size()
					+ " hasAutouse=" + hasAutouse);
		}
	}

	private static void logPerf(
			@NotNull String step,
			long startTime,
			@NotNull VirtualFile file,
			int cursorOffset,
			@NotNull String details
	) {
		if (!DEBUG_PERF) return;
		System.out.println("[P3ScopeContext.PERF] " + step + ": "
				+ (System.currentTimeMillis() - startTime) + "ms"
				+ " file=" + file.getName()
				+ " offset=" + cursorOffset
				+ " " + details);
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

		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		long classSearchStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		List<VirtualFile> computed = buildClassSearchFiles(visibilityService);
		this.classSearchFiles = computed;
		logPerf("buildClassSearchFiles", classSearchStart, currentFile, cursorOffset,
				"classSearchFiles=" + computed.size());
		return computed;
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
			classSearchFilesForClass.put(className, result);
			return result;
		}
		if (hasAutouse) {
			result = extendWithAutouseClassFiles(className, classSearchFiles);
			classSearchFilesForClass.put(className, result);
			return result;
		}

		int replaceOffset = findLastReplaceUseOffsetForClass(className);
		if (replaceOffset < 0) {
			result = classSearchFiles;
			classSearchFilesForClass.put(className, result);
			return result;
		}

		result = new ArrayList<>();
		for (VirtualFile file : classSearchFiles) {
			if (file.equals(currentFile)) {
				result.add(file);
				continue;
			}

			Integer useOffset = useOffsetMap.get(file);
			if (useOffset != null && useOffset >= replaceOffset) {
				result.add(file);
			}
		}
		classSearchFilesForClass.put(className, result);
		return result;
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

	public @Nullable P3ClassDeclaration getCurrentClass() {
		return currentClass;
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
		return useOffsetMap.getOrDefault(sourceFile, -1);
	}

	public int getVariableUseOffset(@NotNull VirtualFile sourceFile) {
		return variableUseOffsetMap.getOrDefault(sourceFile, -1);
	}

	public int getVariableSourceMaxOffset(@NotNull VirtualFile sourceFile) {
		return variableSourceMaxOffsetMap.getOrDefault(sourceFile, Integer.MAX_VALUE);
	}

	public boolean hasVariableUseOffset(@NotNull VirtualFile sourceFile) {
		return variableUseOffsetMap.containsKey(sourceFile);
	}

	public boolean isSourceVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		return allMethodsMode || isSourcePositionallyVisibleAtCursor(sourceFile);
	}

	public boolean isVariableSourceVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		return allMethodsMode || isSourcePositionallyVisibleAtCursor(
				sourceFile, currentFile, variableUseOffsetMap, cursorOffset);
	}

	public boolean isSourcePositionallyVisibleAtCursor(@NotNull VirtualFile sourceFile) {
		return isSourcePositionallyVisibleAtCursor(sourceFile, currentFile, useOffsetMap, cursorOffset);
	}

	public boolean hasInheritedMainLocalsForSourceFile(@NotNull VirtualFile sourceFile) {
		Boolean inheritedFromCurrentVisibility = inheritedMainLocalsMap.get(sourceFile);
		if (inheritedFromCurrentVisibility != null) {
			return inheritedFromCurrentVisibility;
		}
		return P3EffectiveScopeService.getInstance(project)
				.hasInheritedMainLocals(sourceFile, getFileEndOffset(sourceFile));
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
		com.intellij.openapi.fileEditor.FileDocumentManager documentManager =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance();
		com.intellij.openapi.editor.Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getText();
		}
		try {
			return new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
		} catch (Exception ignored) {
			return "";
		}
	}

	private static int getFileEndOffset(@NotNull VirtualFile file) {
		com.intellij.openapi.fileEditor.FileDocumentManager documentManager =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance();
		com.intellij.openapi.editor.Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getTextLength();
		}
		try {
			return new String(file.contentsToByteArray(), StandardCharsets.UTF_8).length();
		} catch (Exception ignored) {
			return 0;
		}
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
		FileBasedIndex index = FileBasedIndex.getInstance();
		Map<String, List<P3UseFileIndex.UseInfo>> useData = index.getFileData(P3UseFileIndex.NAME, currentFile, project);

		for (List<P3UseFileIndex.UseInfo> infos : useData.values()) {
			for (P3UseFileIndex.UseInfo info : infos) {
				if (info.inComment) continue;
				VirtualFile resolved = useResolver.resolve(info.fullPath, currentFile);
				if (resolved != null && !visited.contains(resolved)) {
					addTransitiveUseOffsets(project, resolved, info.offset, map, visited, useResolver, 0);
				}
			}
		}

		return map;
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

			Map<String, List<P3UseFileIndex.UseInfo>> fileData =
					index.getFileData(P3UseFileIndex.NAME, callerFile, project);
			List<P3UseFileIndex.UseInfo> useInfos = fileData.get(targetFile.getName());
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
			variableUseOffsetMap.putIfAbsent(visibleFile, -1);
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

		FileBasedIndex index = FileBasedIndex.getInstance();
		Map<String, List<P3UseFileIndex.UseInfo>> useData = index.getFileData(P3UseFileIndex.NAME, file, project);

		for (List<P3UseFileIndex.UseInfo> infos : useData.values()) {
			for (P3UseFileIndex.UseInfo info : infos) {
				if (info.inComment) continue;
				VirtualFile resolved = useResolver.resolve(info.fullPath, file);
				if (resolved != null && !visited.contains(resolved)) {
					addTransitiveUseOffsets(project, resolved, rootUseOffset, map, visited, useResolver, depth + 1);
				}
			}
		}
	}

	private static boolean hasAutouseInFiles(
			@NotNull Project project,
			@NotNull List<VirtualFile> files
	) {
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		for (VirtualFile file : files) {
			List<P3MethodDeclaration> methods = methodIndex.findInFiles("autouse", java.util.Collections.singletonList(file));
			for (P3MethodDeclaration method : methods) {
				P3ClassDeclaration clazz = classIndex.findClassAtOffset(method.getFile(), method.getOffset());
				if (clazz == null || clazz.isMainClass() || "MAIN".equals(clazz.getName())) {
					return true;
				}
			}
		}
		return false;
	}
}
