package ru.artlebedev.parser3.index;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionsService;
import ru.artlebedev.parser3.visibility.P3EffectiveScopeService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3VariableScopeContext;
import ru.artlebedev.parser3.utils.Parser3ChainUtils;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;
import ru.artlebedev.parser3.utils.Parser3BuiltinStaticPropertyUsageUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Сервис для поиска типов переменных в Parser3.
 *
 * ЕДИНСТВЕННЫЙ ИСТОЧНИК ИСТИНЫ для видимости переменных.
 * Основной метод: getVisibleVariables() — собирает все видимые переменные.
 * Всё остальное (автокомплит, навигация, тип переменной) — обёртки над ним.
 */
@Service(Service.Level.PROJECT)
public final class P3VariableIndex {

	private static final boolean DEBUG_ALWAYS = false;
	private static final boolean DEBUG_PERF = false;
	private static final Map<String, P3HashEntry> TRY_EXCEPTION_HASH_KEYS = createTryExceptionHashKeys();
	private static final List<String> STRING_MATCH_COLUMNS = List.of("prematch", "match", "postmatch", "1");
	private static final int EXTERNAL_VARIABLE_QUERY_CACHE_LIMIT = 2048;
	private static final int EXTERNAL_VISIBLE_VARIABLES_CACHE_LIMIT = 256;
	private static final int CURRENT_FILE_VARIABLES_CACHE_LIMIT = 256;
	private static final int CHAIN_RESOLVE_RESULT_CACHE_LIMIT = 512;
	private static final ThreadLocal<ResolveRequestCache> RESOLVE_REQUEST_CACHE =
			ThreadLocal.withInitial(ResolveRequestCache::new);

	private final Project project;
	private final Object externalVariableQueryCacheLock = new Object();
	private final LinkedHashMap<ExternalVariableQueryKey, CachedVisibleVariable> externalVariableQueryCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<ExternalVariableQueryKey, CachedVisibleVariable> eldest) {
					return size() > EXTERNAL_VARIABLE_QUERY_CACHE_LIMIT;
				}
			};
	private final Object externalVisibleVariablesCacheLock = new Object();
	private final LinkedHashMap<ExternalVisibleVariablesKey, ExternalVisibleVariablesSnapshot> externalVisibleVariablesCache =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<ExternalVisibleVariablesKey, ExternalVisibleVariablesSnapshot> eldest) {
					return size() > EXTERNAL_VISIBLE_VARIABLES_CACHE_LIMIT;
				}
			};
	private final Object currentFileVariablesCacheLock = new Object();
	private final LinkedHashMap<CurrentFileVariablesKey, CurrentFileParseSnapshot> currentFileVariablesCache =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<CurrentFileVariablesKey, CurrentFileParseSnapshot> eldest) {
					return size() > CURRENT_FILE_VARIABLES_CACHE_LIMIT;
				}
			};
	private final Object chainResolveResultCacheLock = new Object();
	private final LinkedHashMap<ChainResolveResultKey, P3ResolveResult> chainResolveResultCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<ChainResolveResultKey, P3ResolveResult> eldest) {
					return size() > CHAIN_RESOLVE_RESULT_CACHE_LIMIT;
				}
			};

	public P3VariableIndex(@NotNull Project project) {
		this.project = project;
	}

	public static P3VariableIndex getInstance(@NotNull Project project) {
		return project.getService(P3VariableIndex.class);
	}

	public <T> T withSharedResolveCache(@NotNull Supplier<T> supplier) {
		return withResolveRequestCache(supplier);
	}

	public void cacheScopeContextForRequest(@NotNull P3ScopeContext scopeContext) {
		cacheScopeContextForRequest(scopeContext, scopeContext.getCursorOffset());
	}

	public void cacheScopeContextForRequest(@NotNull P3ScopeContext scopeContext, int lookupOffset) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		if (cache.depth <= 0) {
			return;
		}
		ScopeFilesKey key = new ScopeFilesKey(scopeContext.getCurrentFile(), lookupOffset);
		cache.scopeContexts.put(key, scopeContext);
		cache.scopeFiles.put(key, new CachedScopeFiles(
				scopeContext.getVariableSearchFiles(),
				scopeContext.getClassSearchFiles()));
		cache.variableScopeContexts.put(key, new P3VariableScopeContext(scopeContext, lookupOffset));
	}

	private <T> T withResolveRequestCache(@NotNull Supplier<T> supplier) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		cache.depth++;
		long startTime = DEBUG_PERF && cache.depth == 1 ? System.currentTimeMillis() : 0;
		if (DEBUG_PERF && cache.depth == 1) {
			System.out.println("[P3VarIndex.CACHE] REQUEST START");
		}
		try {
			return supplier.get();
		} finally {
			cache.depth--;
			if (cache.depth == 0) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] REQUEST END: "
							+ (System.currentTimeMillis() - startTime) + "ms"
							+ " scopeFiles=" + cache.scopeFiles.size()
							+ " scopeContexts=" + cache.scopeContexts.size()
							+ " cursorContexts=" + cache.cursorContexts.size()
							+ " variableScopeContexts=" + cache.variableScopeContexts.size()
							+ " visibleVariablesFast=" + cache.visibleVariablesFast.size()
							+ " parsedCurrentFiles=" + cache.parsedCurrentFiles.size()
							+ " currentFileValueGraphs=" + cache.currentFileValueGraphs.size()
							+ " externalFileValueGraphs=" + cache.externalFileValueGraphs.size()
							+ " externalOccurrences=" + cache.externalOccurrences.size()
							+ " fileListHashes=" + cache.fileListHashes.size());
				}
				cache.clear();
			}
		}
	}

	private static final class ResolveRequestCache {
		int depth = 0;
		final @NotNull Map<ScopeFilesKey, P3ScopeContext> scopeContexts = new HashMap<>();
		final @NotNull Map<ScopeFilesKey, CachedScopeFiles> scopeFiles = new HashMap<>();
		final @NotNull Map<ScopeFilesKey, CursorContext> cursorContexts = new HashMap<>();
		final @NotNull Map<ScopeFilesKey, P3VariableScopeContext> variableScopeContexts = new HashMap<>();
		final @NotNull Map<VisibleVariablesFastRequestKey, List<VisibleVariable>> visibleVariablesFast = new HashMap<>();
		final @NotNull Map<VisibleVariablesRequestKey, List<VisibleVariable>> visibleVariables = new HashMap<>();
		final @NotNull Map<ScopeFilesKey, CurrentFileParseSnapshot> parsedCurrentFiles = new HashMap<>();
		final @NotNull Map<CurrentFileValueGraphKey, P3ValueGraph> currentFileValueGraphs = new HashMap<>();
		final @NotNull Map<VirtualFile, P3ValueGraph> externalFileValueGraphs = new HashMap<>();
		final @NotNull Map<ExternalOccurrenceKey, CachedOccurrence> externalOccurrences = new HashMap<>();
		final @NotNull Map<FileListHashKey, Long> fileListHashes = new HashMap<>();

		void clear() {
			scopeContexts.clear();
			scopeFiles.clear();
			cursorContexts.clear();
			variableScopeContexts.clear();
			visibleVariablesFast.clear();
			visibleVariables.clear();
			parsedCurrentFiles.clear();
			currentFileValueGraphs.clear();
			externalFileValueGraphs.clear();
			externalOccurrences.clear();
			fileListHashes.clear();
		}
	}

	private static final class CachedScopeFiles {
		final @NotNull List<VirtualFile> variableFiles;
		final @NotNull List<VirtualFile> classFiles;

		CachedScopeFiles(
				@NotNull List<VirtualFile> variableFiles,
				@NotNull List<VirtualFile> classFiles
		) {
			this.variableFiles = variableFiles;
			this.classFiles = classFiles;
		}
	}

	private static final class CachedOccurrence {
		final @Nullable P3VariableOccurrence value;

		CachedOccurrence(@Nullable P3VariableOccurrence value) {
			this.value = value;
		}
	}

	private static final class CurrentFileParseSnapshot {
		final @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables;
		final @NotNull List<P3VariableOccurrence> occurrences;
		final @NotNull List<P3ParserOperation> operations;

		CurrentFileParseSnapshot(
				@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
				@NotNull List<P3VariableOccurrence> occurrences,
				@NotNull List<P3ParserOperation> operations
		) {
			this.variables = variables;
			this.occurrences = occurrences;
			this.operations = operations;
		}
	}

	private static final class ScopeFilesKey {
		final @NotNull VirtualFile file;
		final int offset;

		ScopeFilesKey(@NotNull VirtualFile file, int offset) {
			this.file = file;
			this.offset = offset;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ScopeFilesKey)) return false;
			ScopeFilesKey key = (ScopeFilesKey) other;
			return offset == key.offset && file.equals(key.file);
		}

		@Override
		public int hashCode() {
			return 31 * file.hashCode() + offset;
		}
	}

	private static final class CurrentFileValueGraphKey {
		final @NotNull VirtualFile file;
		final int offset;
		final boolean hideIncompleteReadChains;

		CurrentFileValueGraphKey(
				@NotNull VirtualFile file,
				int offset,
				boolean hideIncompleteReadChains
		) {
			this.file = file;
			this.offset = offset;
			this.hideIncompleteReadChains = hideIncompleteReadChains;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof CurrentFileValueGraphKey)) return false;
			CurrentFileValueGraphKey key = (CurrentFileValueGraphKey) other;
			return offset == key.offset
					&& hideIncompleteReadChains == key.hideIncompleteReadChains
					&& file.equals(key.file);
		}

		@Override
		public int hashCode() {
			int result = 31 * file.hashCode() + offset;
			return 31 * result + Boolean.hashCode(hideIncompleteReadChains);
		}
	}

	private static final class VisibleVariablesRequestKey {
		final @NotNull VirtualFile file;
		final int offset;
		final long searchFilesHash;
		final long scopeHash;

		VisibleVariablesRequestKey(
				@NotNull VirtualFile file,
				int offset,
				long searchFilesHash,
				long scopeHash
		) {
			this.file = file;
			this.offset = offset;
			this.searchFilesHash = searchFilesHash;
			this.scopeHash = scopeHash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof VisibleVariablesRequestKey)) return false;
			VisibleVariablesRequestKey key = (VisibleVariablesRequestKey) other;
			return offset == key.offset
					&& searchFilesHash == key.searchFilesHash
					&& scopeHash == key.scopeHash
					&& file.equals(key.file);
		}

		@Override
		public int hashCode() {
			int result = file.hashCode();
			result = 31 * result + offset;
			result = 31 * result + Long.hashCode(searchFilesHash);
			result = 31 * result + Long.hashCode(scopeHash);
			return result;
		}
	}

	private static final class VisibleVariablesFastRequestKey {
		final @NotNull VirtualFile file;
		final int offset;
		final @NotNull List<VirtualFile> searchFiles;

		VisibleVariablesFastRequestKey(
				@NotNull VirtualFile file,
				int offset,
				@NotNull List<VirtualFile> searchFiles
		) {
			this.file = file;
			this.offset = offset;
			this.searchFiles = searchFiles;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof VisibleVariablesFastRequestKey)) return false;
			VisibleVariablesFastRequestKey key = (VisibleVariablesFastRequestKey) other;
			return offset == key.offset
					&& searchFiles == key.searchFiles
					&& file.equals(key.file);
		}

		@Override
		public int hashCode() {
			int result = file.hashCode();
			result = 31 * result + offset;
			result = 31 * result + System.identityHashCode(searchFiles);
			return result;
		}
	}

	private static final class ExternalVariableQueryKey {
		final @NotNull String varKey;
		final @NotNull VirtualFile currentFile;
		final int currentOffset;
		final long projectRootStamp;
		final @NotNull String documentRootPath;
		final @NotNull String mainAutoPath;
		final @NotNull String methodCompletionMode;
		final @NotNull String ownerClass;
		final long classHierarchyHash;
		final long visibleFilesHash;
		final long variableFilesHash;
		final long useOffsetsHash;

		ExternalVariableQueryKey(
				@NotNull String varKey,
				@NotNull VirtualFile currentFile,
				int currentOffset,
				long projectRootStamp,
				@NotNull String documentRootPath,
				@NotNull String mainAutoPath,
				@NotNull String methodCompletionMode,
				@NotNull String ownerClass,
				long classHierarchyHash,
				long visibleFilesHash,
				long variableFilesHash,
				long useOffsetsHash
		) {
			this.varKey = varKey;
			this.currentFile = currentFile;
			this.currentOffset = currentOffset;
			this.projectRootStamp = projectRootStamp;
			this.documentRootPath = documentRootPath;
			this.mainAutoPath = mainAutoPath;
			this.methodCompletionMode = methodCompletionMode;
			this.ownerClass = ownerClass;
			this.classHierarchyHash = classHierarchyHash;
			this.visibleFilesHash = visibleFilesHash;
			this.variableFilesHash = variableFilesHash;
			this.useOffsetsHash = useOffsetsHash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ExternalVariableQueryKey)) return false;
			ExternalVariableQueryKey key = (ExternalVariableQueryKey) other;
			return currentOffset == key.currentOffset
					&& projectRootStamp == key.projectRootStamp
					&& classHierarchyHash == key.classHierarchyHash
					&& visibleFilesHash == key.visibleFilesHash
					&& variableFilesHash == key.variableFilesHash
					&& useOffsetsHash == key.useOffsetsHash
					&& varKey.equals(key.varKey)
					&& currentFile.equals(key.currentFile)
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath)
					&& methodCompletionMode.equals(key.methodCompletionMode)
					&& ownerClass.equals(key.ownerClass);
		}

		@Override
		public int hashCode() {
			int result = varKey.hashCode();
			result = 31 * result + currentFile.hashCode();
			result = 31 * result + currentOffset;
			result = 31 * result + Long.hashCode(projectRootStamp);
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			result = 31 * result + methodCompletionMode.hashCode();
			result = 31 * result + ownerClass.hashCode();
			result = 31 * result + Long.hashCode(classHierarchyHash);
			result = 31 * result + Long.hashCode(visibleFilesHash);
			result = 31 * result + Long.hashCode(variableFilesHash);
			result = 31 * result + Long.hashCode(useOffsetsHash);
			return result;
		}
	}

	private static final class CachedVisibleVariable {
		final @Nullable VisibleVariable value;

		CachedVisibleVariable(@Nullable VisibleVariable value) {
			this.value = value;
		}
	}

	private static final class CurrentFileVariablesKey {
		final @NotNull VirtualFile file;
		final long contentHash;
		final int textLength;

		CurrentFileVariablesKey(
				@NotNull VirtualFile file,
				long contentHash,
				int textLength
		) {
			this.file = file;
			this.contentHash = contentHash;
			this.textLength = textLength;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof CurrentFileVariablesKey)) return false;
			CurrentFileVariablesKey key = (CurrentFileVariablesKey) other;
			return contentHash == key.contentHash
					&& textLength == key.textLength
					&& file.equals(key.file);
		}

		@Override
		public int hashCode() {
			int result = file.hashCode();
			result = 31 * result + Long.hashCode(contentHash);
			result = 31 * result + textLength;
			return result;
		}
	}

	private static final class ExternalVisibleVariablesKey {
		final @NotNull VirtualFile currentFile;
		final long projectRootStamp;
		final @NotNull String documentRootPath;
		final @NotNull String mainAutoPath;
		final @NotNull String methodCompletionMode;
		final @NotNull String ownerClass;
		final long classHierarchyHash;
		final long searchFilesHash;
		final long useOffsetsHash;

		ExternalVisibleVariablesKey(
				@NotNull VirtualFile currentFile,
				long projectRootStamp,
				@NotNull String documentRootPath,
				@NotNull String mainAutoPath,
				@NotNull String methodCompletionMode,
				@NotNull String ownerClass,
				long classHierarchyHash,
				long searchFilesHash,
				long useOffsetsHash
		) {
			this.currentFile = currentFile;
			this.projectRootStamp = projectRootStamp;
			this.documentRootPath = documentRootPath;
			this.mainAutoPath = mainAutoPath;
			this.methodCompletionMode = methodCompletionMode;
			this.ownerClass = ownerClass;
			this.classHierarchyHash = classHierarchyHash;
			this.searchFilesHash = searchFilesHash;
			this.useOffsetsHash = useOffsetsHash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ExternalVisibleVariablesKey)) return false;
			ExternalVisibleVariablesKey key = (ExternalVisibleVariablesKey) other;
			return projectRootStamp == key.projectRootStamp
					&& classHierarchyHash == key.classHierarchyHash
					&& searchFilesHash == key.searchFilesHash
					&& useOffsetsHash == key.useOffsetsHash
					&& currentFile.equals(key.currentFile)
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath)
					&& methodCompletionMode.equals(key.methodCompletionMode)
					&& ownerClass.equals(key.ownerClass);
		}

		@Override
		public int hashCode() {
			int result = currentFile.hashCode();
			result = 31 * result + Long.hashCode(projectRootStamp);
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			result = 31 * result + methodCompletionMode.hashCode();
			result = 31 * result + ownerClass.hashCode();
			result = 31 * result + Long.hashCode(classHierarchyHash);
			result = 31 * result + Long.hashCode(searchFilesHash);
			result = 31 * result + Long.hashCode(useOffsetsHash);
			return result;
		}
	}

	private static final class ExternalVisibleVariablesSnapshot {
		final @NotNull Map<String, VisibleVariable> dedup;
		final @NotNull Map<String, Integer> effectiveOffsets;
		final int withDataCount;
		final int skippedInvalidCount;
		final int skippedCurrentCount;
		final int skippedInvisibleCount;
		final int emptyIndexCount;

		ExternalVisibleVariablesSnapshot(
				@NotNull Map<String, VisibleVariable> dedup,
				@NotNull Map<String, Integer> effectiveOffsets,
				int withDataCount,
				int skippedInvalidCount,
				int skippedCurrentCount,
				int skippedInvisibleCount,
				int emptyIndexCount
		) {
			this.dedup = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(dedup));
			this.effectiveOffsets = java.util.Collections.unmodifiableMap(new HashMap<>(effectiveOffsets));
			this.withDataCount = withDataCount;
			this.skippedInvalidCount = skippedInvalidCount;
			this.skippedCurrentCount = skippedCurrentCount;
			this.skippedInvisibleCount = skippedInvisibleCount;
			this.emptyIndexCount = emptyIndexCount;
		}
	}

	// ===== Видимая переменная — результат работы единственного источника =====

	/**
	 * Одна видимая переменная с полной информацией.
	 * Ключ индекса (varKey) сохраняется — для поиска по конкретному имени.
	 */
	public static final class VisibleVariable {
		public final @NotNull String varKey;          // Ключ индекса: "var", "self.var", "MAIN:var"
		public final @NotNull String cleanName;       // Чистое имя без префикса: "var"
		public final @NotNull String className;       // Тип (имя класса) или METHOD_CALL_MARKER (не резолвлено)
		public final @Nullable String ownerClass;     // Класс-владелец: null = MAIN, "ClassName" = класс
		public final @NotNull VirtualFile file;       // Файл определения
		public final int offset;                      // Offset определения в файле
		public final @Nullable List<String> columns;  // Колонки таблицы (для table::create{col1\tcol2})
		public final @Nullable String columnShape;    // Источник фиксированного набора колонок, например file:list
		public final @Nullable String sourceVarKey;   // Ключ переменной-источника (для table::create[$var])
		public final @NotNull P3SourceRef sourceRef;  // Typed-представление sourceVarKey для resolver-а
		public final @Nullable java.util.Map<String, P3HashEntry> hashKeys; // Ключи хеша (для hash-литералов)
		public final @Nullable java.util.List<String> hashSourceVars; // Переменные-источники ключей хеша
		public final boolean isAdditive;             // true если запись только добавляет структуру и не должна затирать тип
		public final boolean syntheticReadChainOnly; // true если точка перехода слабая и получена только из read-chain
		public final boolean isLocal;                // true если простая $var локальна в своём методе

		public final boolean isMethodParam;           // true если это параметр метода

		// Для ленивого резолва METHOD_CALL_MARKER
		public final @Nullable String methodName;        // Имя метода (для METHOD_CALL_MARKER)
		public final @Nullable String targetClassName;   // Класс метода (для METHOD_CALL_MARKER)
		public final @Nullable String receiverVarKey;    // Receiver для object method call

		// Полный конструктор
		private VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
								@Nullable String ownerClass, @NotNull VirtualFile file, int offset,
								@Nullable List<String> columns, @Nullable String sourceVarKey,
								@Nullable String methodName, @Nullable String targetClassName,
								@Nullable java.util.Map<String, P3HashEntry> hashKeys,
								@Nullable java.util.List<String> hashSourceVars,
								boolean isAdditive,
								boolean isLocal,
								boolean isMethodParam,
								@Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, null, sourceVarKey,
					methodName, targetClassName, hashKeys, hashSourceVars, isAdditive, isLocal,
					isMethodParam, receiverVarKey);
		}

		private VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
								@Nullable String ownerClass, @NotNull VirtualFile file, int offset,
								@Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
								@Nullable String methodName, @Nullable String targetClassName,
								@Nullable java.util.Map<String, P3HashEntry> hashKeys,
								@Nullable java.util.List<String> hashSourceVars,
								boolean isAdditive,
								boolean isLocal,
								boolean isMethodParam,
								@Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, columnShape, sourceVarKey,
					methodName, targetClassName, hashKeys, hashSourceVars, isAdditive, isLocal,
					isMethodParam, receiverVarKey,
					computeSyntheticReadChainOnly(className, columns, sourceVarKey, methodName, targetClassName,
							hashKeys, hashSourceVars, isAdditive, receiverVarKey));
		}

		private VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
								@Nullable String ownerClass, @NotNull VirtualFile file, int offset,
								@Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
								@Nullable String methodName, @Nullable String targetClassName,
								@Nullable java.util.Map<String, P3HashEntry> hashKeys,
								@Nullable java.util.List<String> hashSourceVars,
								boolean isAdditive,
								boolean isLocal,
								boolean isMethodParam,
								@Nullable String receiverVarKey,
								boolean syntheticReadChainOnly) {
			this.varKey = varKey;
			this.cleanName = cleanName;
			this.className = className;
			this.ownerClass = ownerClass;
			this.file = file;
			this.offset = offset;
			this.columns = columns;
			this.columnShape = columnShape;
			this.sourceVarKey = sourceVarKey;
			this.sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
			this.methodName = methodName;
			this.targetClassName = targetClassName;
			this.receiverVarKey = receiverVarKey;
			this.hashKeys = hashKeys;
			this.hashSourceVars = hashSourceVars;
			this.isAdditive = isAdditive;
			this.syntheticReadChainOnly = syntheticReadChainOnly;
			this.isLocal = isLocal;
			this.isMethodParam = isMethodParam;
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset) {
			this(varKey, cleanName, className, ownerClass, file, offset, null, null, null, null, null, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, null, null, null, null, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, null, null, null, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName, targetClassName, null, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName, targetClassName, hashKeys, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName, targetClassName, hashKeys, hashSourceVars, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars,
							   @Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName, targetClassName, hashKeys, hashSourceVars, false, false, false, receiverVarKey);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars,
							   boolean isAdditive,
							   @Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName,
					targetClassName, hashKeys, hashSourceVars, isAdditive, false, false, receiverVarKey);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars,
							   boolean isAdditive,
							   boolean isLocal,
							   @Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, sourceVarKey, methodName,
					targetClassName, hashKeys, hashSourceVars, isAdditive, isLocal, false, receiverVarKey);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, columnShape, sourceVarKey,
					methodName, targetClassName, hashKeys, null, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, columnShape, sourceVarKey,
					methodName, targetClassName, hashKeys, hashSourceVars, false, false, false, null);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars,
							   boolean isAdditive,
							   @Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, columnShape, sourceVarKey,
					methodName, targetClassName, hashKeys, hashSourceVars, isAdditive, false, false, receiverVarKey);
		}

		public VisibleVariable(@NotNull String varKey, @NotNull String cleanName, @NotNull String className,
							   @Nullable String ownerClass, @NotNull VirtualFile file, int offset,
							   @Nullable List<String> columns, @Nullable String columnShape, @Nullable String sourceVarKey,
							   @Nullable String methodName, @Nullable String targetClassName,
							   @Nullable java.util.Map<String, P3HashEntry> hashKeys,
							   @Nullable java.util.List<String> hashSourceVars,
							   boolean isAdditive,
							   boolean isLocal,
							   @Nullable String receiverVarKey) {
			this(varKey, cleanName, className, ownerClass, file, offset, columns, columnShape, sourceVarKey,
					methodName, targetClassName, hashKeys, hashSourceVars, isAdditive, isLocal, false, receiverVarKey);
		}

		/** Factory-метод для параметра метода. */
		public static VisibleVariable ofMethodParam(@NotNull String paramName, @Nullable String paramType,
													@NotNull VirtualFile file, int offset) {
			String type = (paramType != null && !paramType.isEmpty()) ? paramType : "";
			return new VisibleVariable(paramName, paramName, type, null, file, offset,
					null, null, null, null, null, null, false, true, true, null);
		}

		public static VisibleVariable ofMethodParam(
				@NotNull String paramName,
				@NotNull String paramType,
				@NotNull VirtualFile file,
				int offset,
				@Nullable List<String> columns,
				@Nullable java.util.Map<String, P3HashEntry> hashKeys
		) {
			return new VisibleVariable(paramName, paramName, paramType, null, file, offset,
					columns, null, null, null, hashKeys, null, false, true, true, null);
		}

		/**
		 * true если тип требует ленивого резолва (METHOD_CALL_MARKER).
		 */
		public boolean needsTypeResolve() {
			return P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
		}

		/**
		 * Тип для отображения в UI (скрывает METHOD_CALL_MARKER).
		 */
		public @NotNull String getDisplayType() {
			if (needsTypeResolve()) return "";
			if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) return "";
			return className;
		}
	}

	public static final class VariableCompletionInfo {
		public final @NotNull VisibleVariable variable;
		public final @Nullable List<String> columns;
		public final @Nullable String columnShape;
		public final @Nullable Map<String, P3HashEntry> hashKeys;
		public final boolean appendDot;
		public final @Nullable P3ResolvedElement resolvedElement;

		private VariableCompletionInfo(
				@NotNull VisibleVariable variable,
				@Nullable List<String> columns,
				@Nullable String columnShape,
				@Nullable Map<String, P3HashEntry> hashKeys,
				boolean appendDot
		) {
			this(variable, columns, columnShape, hashKeys, appendDot, null);
		}

		private VariableCompletionInfo(
				@NotNull VisibleVariable variable,
				@Nullable List<String> columns,
				@Nullable String columnShape,
				@Nullable Map<String, P3HashEntry> hashKeys,
				boolean appendDot,
				@Nullable P3ResolvedElement resolvedElement
		) {
			this.variable = variable;
			this.columns = columns;
			this.columnShape = columnShape;
			this.hashKeys = hashKeys;
			this.appendDot = appendDot;
			this.resolvedElement = resolvedElement;
		}
	}

	public static final class ChainResolveInfo {
		public final @Nullable String className;
		public final @Nullable VisibleVariable rootVariable;
		public final @Nullable P3HashEntry hashEntry;
		public final @Nullable Map<String, P3HashEntry> hashKeys;
		public final @Nullable List<String> columns;
		public final @Nullable String columnShape;
		public final @NotNull List<ChainSegmentInfo> segments;

		public ChainResolveInfo(
				@Nullable String className,
				@Nullable VisibleVariable rootVariable,
				@Nullable P3HashEntry hashEntry,
				@Nullable Map<String, P3HashEntry> hashKeys,
				@Nullable List<String> columns
		) {
			this(className, rootVariable, hashEntry, hashKeys, columns, null);
		}

		public ChainResolveInfo(
				@Nullable String className,
				@Nullable VisibleVariable rootVariable,
				@Nullable P3HashEntry hashEntry,
				@Nullable Map<String, P3HashEntry> hashKeys,
				@Nullable List<String> columns,
				@Nullable String columnShape
		) {
			this(className, rootVariable, hashEntry, hashKeys, columns, columnShape, java.util.Collections.emptyList());
		}

		public ChainResolveInfo(
				@Nullable String className,
				@Nullable VisibleVariable rootVariable,
				@Nullable P3HashEntry hashEntry,
				@Nullable Map<String, P3HashEntry> hashKeys,
				@Nullable List<String> columns,
				@Nullable String columnShape,
				@NotNull List<ChainSegmentInfo> segments
		) {
			this.className = className;
			this.rootVariable = rootVariable;
			this.hashEntry = hashEntry;
			this.hashKeys = hashKeys;
			this.columns = columns;
			this.columnShape = columnShape;
			this.segments = java.util.Collections.unmodifiableList(new ArrayList<>(segments));
		}
	}

	public static final class ChainSegmentInfo {
		public final @NotNull String lookupName;
		public final @NotNull P3ResolvedElement.Kind kind;
		public final @Nullable String className;
		public final @Nullable List<String> columns;
		public final @Nullable String columnShape;
		public final @Nullable Map<String, P3HashEntry> hashKeys;
		public final @Nullable P3HashEntry hashEntry;
		public final @NotNull P3Provenance provenance;

		public ChainSegmentInfo(
				@NotNull String lookupName,
				@NotNull P3ResolvedElement.Kind kind,
				@Nullable String className,
				@Nullable List<String> columns,
				@Nullable String columnShape,
				@Nullable Map<String, P3HashEntry> hashKeys,
				@Nullable P3HashEntry hashEntry,
				@NotNull P3Provenance provenance
		) {
			this.lookupName = lookupName;
			this.kind = kind;
			this.className = className;
			this.columns = columns;
			this.columnShape = columnShape;
			this.hashKeys = hashKeys;
			this.hashEntry = hashEntry;
			this.provenance = provenance;
		}
	}

	// ===== Контекст курсора =====

	static final class CursorContext {
		final @Nullable String text;
		final @Nullable List<Parser3ClassUtils.ClassBoundary> classBoundaries;
		final @Nullable List<Parser3ClassUtils.MethodBoundary> methodBoundaries;
		final @Nullable String ownerClass;
		final @Nullable Parser3ClassUtils.MethodBoundary method;
		final boolean inheritedMainLocals;
		final boolean hasLocals;
		final int offset;
		/** Иерархия классов: текущий класс + все @BASE предки. Для MAIN — пустой. */
		final @NotNull java.util.Set<String> classHierarchy;

		CursorContext(@Nullable String text,
					  @Nullable List<Parser3ClassUtils.ClassBoundary> classBoundaries,
					  @Nullable List<Parser3ClassUtils.MethodBoundary> methodBoundaries,
					  @Nullable String ownerClass,
					  @Nullable Parser3ClassUtils.MethodBoundary method,
					  boolean inheritedMainLocals, boolean hasLocals, int offset,
					  @NotNull java.util.Set<String> classHierarchy) {
			this.text = text;
			this.classBoundaries = classBoundaries;
			this.methodBoundaries = methodBoundaries;
			this.ownerClass = ownerClass;
			this.method = method;
			this.inheritedMainLocals = inheritedMainLocals;
			this.hasLocals = hasLocals;
			this.offset = offset;
			this.classHierarchy = classHierarchy;
		}
	}

	private static final class TemporaryScope {
		final int startOffset;
		final int endOffset;

		TemporaryScope(int startOffset, int endOffset) {
			this.startOffset = startOffset;
			this.endOffset = endOffset;
		}
	}

	private @NotNull CursorContext buildCursorContext(@NotNull VirtualFile file, int offset) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		ScopeFilesKey key = new ScopeFilesKey(file, offset);
		if (cache.depth > 0) {
			CursorContext cached = cache.cursorContexts.get(key);
			if (cached != null) {
				return cached;
			}
		}

		String text = readFileTextSmart(file);
		CursorContext result;
		if (text == null) {
			result = new CursorContext(null, null, null, null, null, false, false, offset,
					java.util.Collections.emptySet());
			if (cache.depth > 0) {
				cache.cursorContexts.put(key, result);
			}
			return result;
		}
		List<Parser3ClassUtils.ClassBoundary> cb = Parser3ClassUtils.findClassBoundaries(text);
		List<Parser3ClassUtils.MethodBoundary> mb = Parser3ClassUtils.findMethodBoundaries(text, cb);
		String ownerClass = Parser3ClassUtils.findOwnerClass(offset, cb);
		Parser3ClassUtils.MethodBoundary method = Parser3ClassUtils.findOwnerMethod(offset, mb);
		boolean inheritedMainLocals = ownerClass == null
				&& P3EffectiveScopeService.getInstance(project).hasInheritedMainLocals(file, offset);
		// @OPTIONS locals (уровень класса) ИЛИ [locals] у текущего метода
		int localsCheckOffset = method != null ? method.start : offset;
		boolean hasLocals = inheritedMainLocals
				|| hasLocalsForContextBefore(text, ownerClass, cb, localsCheckOffset)
				|| (method != null && method.hasLocals);

		// Собираем иерархию классов (@BASE цепочка)
		java.util.Set<String> classHierarchy = buildClassHierarchy(ownerClass);

		result = new CursorContext(text, cb, mb, ownerClass, method, inheritedMainLocals, hasLocals, offset, classHierarchy);
		if (cache.depth > 0) {
			cache.cursorContexts.put(key, result);
		}
		return result;
	}

	private @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parseCurrentFileVariables(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return parseCurrentFileSnapshot(ctx, currentFile, currentOffset).variables;
	}

	private @NotNull List<P3VariableOccurrence> parseCurrentFileOccurrences(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return parseCurrentFileSnapshot(ctx, currentFile, currentOffset).occurrences;
	}

	private @NotNull CurrentFileParseSnapshot parseCurrentFileSnapshot(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		if (ctx.text == null) {
			return new CurrentFileParseSnapshot(
					java.util.Collections.emptyMap(),
					java.util.Collections.emptyList(),
					java.util.Collections.emptyList()
			);
		}

		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		ScopeFilesKey key = new ScopeFilesKey(currentFile, currentOffset);
		if (cache.depth > 0) {
			CurrentFileParseSnapshot cached = cache.parsedCurrentFiles.get(key);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] currentFileParse request HIT"
							+ " file=" + currentFile.getName()
							+ " offset=" + currentOffset);
				}
				return cached;
			}
		}

		CurrentFileVariablesKey crossRequestKey = new CurrentFileVariablesKey(
				currentFile,
				hashTextForCurrentFileParseCache(ctx.text),
				ctx.text.length());
		synchronized (currentFileVariablesCacheLock) {
			CurrentFileParseSnapshot cached = currentFileVariablesCache.get(crossRequestKey);
			if (cached != null) {
				if (cache.depth > 0) {
					cache.parsedCurrentFiles.put(key, cached);
				}
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] currentFileParse crossRequest HIT"
							+ " file=" + currentFile.getName()
							+ " offset=" + currentOffset
							+ " textLength=" + ctx.text.length());
				}
				return cached;
			}
		}

		long parseStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3VariableParser.ParseResult parsedResult = P3VariableFileIndex.parseVariablesAndOperationsFromText(ctx.text);
		Map<String, List<P3VariableFileIndex.VariableRecord>> parsed =
				copyVariableFileData(parsedResult.variables);
		List<P3ParserOperation> operations = List.copyOf(parsedResult.operations);
		CurrentFileParseSnapshot snapshot = new CurrentFileParseSnapshot(
				parsed,
				List.copyOf(P3VariableFileIndex.buildOccurrencesFromOperations(operations, parsed, currentFile)),
				operations
		);
		synchronized (currentFileVariablesCacheLock) {
			currentFileVariablesCache.put(crossRequestKey, snapshot);
		}
		if (cache.depth > 0) {
			cache.parsedCurrentFiles.put(key, snapshot);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.CACHE] currentFileParse MISS built: "
					+ (System.currentTimeMillis() - parseStart) + "ms"
					+ " file=" + currentFile.getName()
					+ " offset=" + currentOffset
					+ " textLength=" + ctx.text.length()
					+ " variableKeys=" + parsed.size()
					+ " operations=" + operations.size()
					+ " occurrences=" + snapshot.occurrences.size());
		}
		return snapshot;
	}

	private @NotNull P3ValueGraph buildCurrentFileValueGraph(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			boolean hideIncompleteReadChains
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		CurrentFileValueGraphKey key = new CurrentFileValueGraphKey(currentFile, currentOffset, hideIncompleteReadChains);
		if (cache.depth > 0) {
			P3ValueGraph cached = cache.currentFileValueGraphs.get(key);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] currentValueGraph request HIT"
							+ " file=" + currentFile.getName()
							+ " offset=" + currentOffset);
				}
				return cached;
			}
		}

		long graphStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		CurrentFileParseSnapshot snapshot = parseCurrentFileSnapshot(ctx, currentFile, currentOffset);
		List<P3ParserOperation> visibleOperations = new ArrayList<>();
		for (P3ParserOperation operation : snapshot.operations) {
			if (isCurrentFileOperationVisibleAtOffset(operation, currentOffset, hideIncompleteReadChains)) {
				visibleOperations.add(operation);
			}
		}
		List<P3VariableOccurrence> visibleOccurrences = new ArrayList<>();
		for (P3VariableOccurrence occurrence : snapshot.occurrences) {
			if (isCurrentFileOccurrenceVisibleAtOffset(occurrence, currentOffset, hideIncompleteReadChains)) {
				visibleOccurrences.add(occurrence);
			}
		}
		P3ValueGraph graph = P3ValueGraph.fromOperations(visibleOperations, visibleOccurrences);
		if (cache.depth > 0) {
			cache.currentFileValueGraphs.put(key, graph);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.CACHE] currentValueGraph MISS built: "
					+ (System.currentTimeMillis() - graphStart) + "ms"
					+ " file=" + currentFile.getName()
					+ " offset=" + currentOffset
					+ " visibleOperations=" + visibleOperations.size()
					+ " visibleOccurrences=" + visibleOccurrences.size());
		}
		return graph;
	}

	private static boolean isCurrentFileOperationVisibleAtOffset(
			@NotNull P3ParserOperation operation,
			int currentOffset,
			boolean hideIncompleteReadChains
	) {
		if (operation.startOffset >= currentOffset) {
			return false;
		}
		if (hideIncompleteReadChains
				&& operation instanceof P3AccessOperation
				&& operation.endOffset > currentOffset) {
			return false;
		}
		return true;
	}

	private static boolean isCurrentFileOccurrenceVisibleAtOffset(
			@NotNull P3VariableOccurrence occurrence,
			int currentOffset,
			boolean hideIncompleteReadChains
	) {
		if (occurrence.offset >= currentOffset) {
			return false;
		}
		if (hideIncompleteReadChains
				&& occurrence.kind == P3VariableOccurrence.Kind.READ_CHAIN
				&& occurrenceEndOffset(occurrence) > currentOffset) {
			return false;
		}
		return true;
	}

	private static int occurrenceEndOffset(@NotNull P3VariableOccurrence occurrence) {
		if (!occurrence.segmentEndOffsets.isEmpty()) {
			return occurrence.segmentEndOffsets.get(occurrence.segmentEndOffsets.size() - 1);
		}
		return occurrence.offset;
	}

	private @NotNull P3ValueGraph buildValueGraphForFile(
			@NotNull VirtualFile graphFile,
			@NotNull P3ResolverContext context
	) {
		if (graphFile.equals(context.currentFile)) {
			CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
			return buildCurrentFileValueGraph(
					cursorContext,
					context.currentFile,
					context.offset,
					context.mode == P3ResolverContext.Mode.COMPLETION);
		}

		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		if (cache.depth > 0) {
			P3ValueGraph cached = cache.externalFileValueGraphs.get(graphFile);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] externalValueGraph request HIT"
							+ " file=" + graphFile.getName());
				}
				return cached;
			}
		}

		long graphStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		Map<String, List<P3OperationFileIndex.OperationInfo>> operationData =
				FileBasedIndex.getInstance().getFileData(P3OperationFileIndex.NAME, graphFile, project);
		List<P3ParserOperation> operations = new ArrayList<>();
		for (List<P3OperationFileIndex.OperationInfo> sameRootOperations : operationData.values()) {
			for (P3OperationFileIndex.OperationInfo operation : sameRootOperations) {
				P3ParserOperation parserOperation = parserOperationFromIndexed(operation);
				if (parserOperation != null) {
					operations.add(parserOperation);
				}
			}
		}
		operations.sort(Comparator
				.comparingInt((P3ParserOperation operation) -> operation.startOffset)
				.thenComparingInt(operation -> operation.endOffset));
		Map<String, List<P3VariableFileIndex.VariableRecord>> variableData =
				FileBasedIndex.getInstance().getFileData(P3VariableFileIndex.NAME, graphFile, project);
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				operations,
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, variableData, graphFile));
		if (cache.depth > 0) {
			cache.externalFileValueGraphs.put(graphFile, graph);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.CACHE] externalValueGraph MISS built: "
					+ (System.currentTimeMillis() - graphStart) + "ms"
					+ " file=" + graphFile.getName()
					+ " operationKeys=" + operationData.size()
					+ " operations=" + operations.size()
					+ " variableKeys=" + variableData.size());
		}
		return graph;
	}

	private static @Nullable P3ParserOperation parserOperationFromIndexed(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		return switch (operation.kind) {
			case ACCESS -> new P3AccessOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.segmentEndOffsets,
					operation.segmentAccessKinds,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod
			);
			case ASSIGNMENT -> new P3AssignmentOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.segmentEndOffsets,
					operation.segmentAccessKinds,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod,
					operation.rightHandExpression,
					operation.valueShape
			);
			case MUTATION -> new P3MutationOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.segmentEndOffsets,
					operation.segmentAccessKinds,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod
			);
			case ITERATOR_BINDING -> new P3IteratorBindingOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.segmentEndOffsets,
					operation.segmentAccessKinds,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod,
					operation.iteratorKeyParameterName,
					operation.iteratorKeyParameterOffset,
					operation.iteratorValueParameterName,
					operation.iteratorValueParameterOffset,
					operation.iteratorOwnerMethodHasLocals
			);
			case ALIAS -> new P3AliasOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod,
					operation.sourceExpression
			);
			case COPY -> new P3CopyOperation(
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod,
					operation.sourceExpression,
					operation.valueShape
			);
			case CALL, CONSTRUCTOR_CALL -> null;
		};
	}

	private static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> copyVariableFileData(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> source
	) {
		if (source.isEmpty()) {
			return java.util.Collections.emptyMap();
		}
		Map<String, List<P3VariableFileIndex.VariableRecord>> copy = new LinkedHashMap<>();
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : source.entrySet()) {
			copy.put(entry.getKey(), List.copyOf(entry.getValue()));
		}
		return java.util.Collections.unmodifiableMap(copy);
	}

	/**
	 * Собирает цепочку наследования: текущий класс + все @BASE предки.
	 * Для MAIN (ownerClass=null) возвращает пустой набор.
	 */
	private @NotNull java.util.Set<String> buildClassHierarchy(@Nullable String ownerClass) {
		java.util.Set<String> hierarchy = new java.util.LinkedHashSet<>();
		if (ownerClass == null) return hierarchy;

		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		String current = ownerClass;
		while (current != null && !hierarchy.contains(current)) {
			hierarchy.add(current);
			List<ru.artlebedev.parser3.model.P3ClassDeclaration> classes = classIndex.findByName(current);
			if (DEBUG_ALWAYS) System.out.println("[buildClassHierarchy] current=" + current + " found=" + classes.size()
					+ " baseName=" + (!classes.isEmpty() ? classes.get(classes.size() - 1).getBaseClassName() : "N/A"));
			if (!classes.isEmpty()) {
				current = classes.get(classes.size() - 1).getBaseClassName();
			} else {
				current = null;
			}
		}
		if (DEBUG_ALWAYS) System.out.println("[buildClassHierarchy] result=" + hierarchy);
		return hierarchy;
	}

	/**
	 * Собирает цепочку наследования от БАЗОВОГО класса (без текущего).
	 * Для $BASE:var — ищем только в @BASE предках.
	 */
	private @NotNull java.util.Set<String> buildBaseOnlyHierarchy(@NotNull String ownerClass) {
		java.util.Set<String> hierarchy = new java.util.LinkedHashSet<>();
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);

		// Находим базовый класс текущего класса
		List<ru.artlebedev.parser3.model.P3ClassDeclaration> classes = classIndex.findByName(ownerClass);
		if (classes.isEmpty()) return hierarchy;

		String baseName = classes.get(classes.size() - 1).getBaseClassName();
		if (baseName == null) return hierarchy;

		// Собираем иерархию от базового класса
		String current = baseName;
		while (current != null && !hierarchy.contains(current)) {
			hierarchy.add(current);
			classes = classIndex.findByName(current);
			if (!classes.isEmpty()) {
				current = classes.get(classes.size() - 1).getBaseClassName();
			} else {
				current = null;
			}
		}
		return hierarchy;
	}

	// ===== ЕДИНСТВЕННЫЙ ИСТОЧНИК: getVisibleVariables =====

	/**
	 * ЕДИНСТВЕННЫЙ ИСТОЧНИК видимых переменных.
	 *
	 * Возвращает ВСЕ переменные видимые из данной позиции курсора.
	 * Автокомплит, навигация, определение типа — всё через эту функцию.
	 *
	 * Для каждого cleanName возвращается последнее присваивание (наибольший offset).
	 * Дедупликация по cleanName+ownerClass: $var и $self.var (одно и то же без locals) → одна запись.
	 */
	public @NotNull List<VisibleVariable> getVisibleVariables(
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		P3VariableScopeContext cachedScopeContext =
				getCachedVariableScopeContext(currentFile, cursorOffset, visibleFiles);
		if (cachedScopeContext != null) {
			return getVisibleVariables(cachedScopeContext);
		}
		P3ScopeContext.VariableSearchData variableSearchData = P3ScopeContext.buildVariableSearchData(
				project, currentFile, cursorOffset, visibleFiles);
		return getVisibleVariables(new P3VariableScopeContext(
				project, currentFile, cursorOffset, variableSearchData.files,
				variableSearchData.useOffsetMap, variableSearchData.sourceMaxOffsetMap));
	}

	private @Nullable P3VariableScopeContext getCachedVariableScopeContext(
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull List<VirtualFile> visibleFiles
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		P3VariableScopeContext cached = cache.variableScopeContexts.get(new ScopeFilesKey(currentFile, cursorOffset));
		if (cached == null) {
			return null;
		}
		return cached.getSearchFiles().equals(visibleFiles) ? cached : null;
	}

	public @NotNull List<VisibleVariable> getVisibleVariables(
			@NotNull P3VariableScopeContext scopeContext
	) {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		VirtualFile currentFile = scopeContext.getCurrentFile();
		int cursorOffset = scopeContext.getCursorOffset();
		ResolveRequestCache requestCache = RESOLVE_REQUEST_CACHE.get();
		VisibleVariablesFastRequestKey fastRequestKey = null;
		VisibleVariablesRequestKey requestKey = null;
		if (requestCache.depth > 0) {
			fastRequestKey = new VisibleVariablesFastRequestKey(
					currentFile,
					cursorOffset,
					scopeContext.getSearchFiles()
			);
			List<VisibleVariable> fastCached = requestCache.visibleVariablesFast.get(fastRequestKey);
			if (fastCached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] visibleVariables request FAST HIT: "
							+ (System.currentTimeMillis() - startTime) + "ms"
							+ " file=" + currentFile.getName()
							+ " offset=" + cursorOffset
							+ " searchFiles=" + scopeContext.getSearchFiles().size()
							+ " resultVars=" + fastCached.size());
				}
				return new ArrayList<>(fastCached);
			}
			requestKey = new VisibleVariablesRequestKey(
					currentFile,
					cursorOffset,
					hashFilesForCrossRequestCacheCached(scopeContext.getSearchFiles(), currentFile),
					hashScopeForExternalVisibleCache(scopeContext, currentFile)
			);
			List<VisibleVariable> cached = requestCache.visibleVariables.get(requestKey);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] visibleVariables request HIT: "
							+ (System.currentTimeMillis() - startTime) + "ms"
							+ " file=" + currentFile.getName()
							+ " offset=" + cursorOffset
							+ " searchFiles=" + scopeContext.getSearchFiles().size()
							+ " resultVars=" + cached.size());
				}
				return new ArrayList<>(cached);
			}
		}
		long cursorContextStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		CursorContext ctx = buildCursorContext(currentFile, cursorOffset);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] buildCursorContext: "
					+ (System.currentTimeMillis() - cursorContextStart) + "ms"
					+ " file=" + currentFile.getName()
					+ " ownerClass=" + ctx.ownerClass
					+ " method=" + (ctx.method != null ? ctx.method.name : "null")
					+ " hasLocals=" + ctx.hasLocals
					+ " inheritedMainLocals=" + ctx.inheritedMainLocals);
		}
		boolean debug = DEBUG_ALWAYS;
		if (debug) System.out.println("[P3VarIndex.getVisibleVariables] file=" + currentFile.getName()
				+ " offset=" + cursorOffset + " ownerClass=" + ctx.ownerClass + " hasLocals=" + ctx.hasLocals
				+ " method=" + (ctx.method != null ? ctx.method.name : "null"));

		// Ключ дедупликации: cleanName + "|" + ownerClass → последнее VisibleVariable
		Map<String, VisibleVariable> dedup = new LinkedHashMap<>();
		// Параллельная карта: dedupKey → "эффективный offset" в контексте текущего файла
		// Для текущего файла: эффективный offset = реальный offset переменной
		// Для других файлов: эффективный offset = offset ^use[] в текущем файле
		Map<String, Integer> dedupEffectiveOffset = new HashMap<>();
		Map<String, List<P3VariableFileIndex.VariableRecord>> currentFileData = null;

		if (debug) System.out.println("[P3VarIndex.getVisibleVariables] searchFiles="
				+ scopeContext.getSearchFiles().size());

		// 1. Текущий файл — парсим из Document (несохранённые изменения)
		if (ctx.text != null) {
			long currentParseStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			currentFileData = parseCurrentFileVariables(ctx, currentFile, cursorOffset);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] parseCurrentFileVariables: "
						+ (System.currentTimeMillis() - currentParseStart) + "ms"
						+ " keys=" + currentFileData.size()
						+ " textLength=" + ctx.text.length()
						+ " file=" + currentFile.getName());
			}
			long currentCollectStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			collectVisibleFromFileData(currentFileData, currentFile, ctx, cursorOffset, true, dedup, dedupEffectiveOffset);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] collectCurrentFileVariables: "
						+ (System.currentTimeMillis() - currentCollectStart) + "ms"
						+ " dedup=" + dedup.size()
						+ " file=" + currentFile.getName());
			}
		}

		// 2. Остальные файлы — из кешируемого baseline по индексам.
		long otherFilesStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		ExternalVisibleVariablesSnapshot externalSnapshot =
				getExternalVisibleVariables(scopeContext, ctx, currentFile);
		mergeExternalVisibleVariables(externalSnapshot, dedup, dedupEffectiveOffset);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] otherFilesLoop: "
					+ (System.currentTimeMillis() - otherFilesStart) + "ms"
					+ " searchFiles=" + scopeContext.getSearchFiles().size()
					+ " withData=" + externalSnapshot.withDataCount
					+ " empty=" + externalSnapshot.emptyIndexCount
					+ " skippedCurrent=" + externalSnapshot.skippedCurrentCount
					+ " skippedInvalid=" + externalSnapshot.skippedInvalidCount
					+ " skippedInvisible=" + externalSnapshot.skippedInvisibleCount
					+ " cachedExternal=" + externalSnapshot.dedup.size());
		}

		// 3. Параметры текущего метода — перезаписывают глобальные переменные с тем же именем.
		// Если в dedup уже есть присваивание из текущего метода — параметр не перезаписывает его.
		long paramsStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		int paramsCount = 0;
		long parameterTypeTime = 0;
		if (ctx.method != null && ctx.text != null) {
			Set<String> params = getMethodParams(ctx.method, ctx.text);
			paramsCount = params.size();
			for (String paramName : params) {
				String dedupKey = paramName + "|null";
				VisibleVariable existing = dedup.get(dedupKey);
				// Если уже есть локальное присваивание внутри текущего метода — не перезаписываем
				boolean hasLocalAssignment = hasLocalAssignmentInCurrentMethod(dedup, paramName, currentFile, ctx.method);
				if (hasLocalAssignment) continue;
				long parameterTypeStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
				String paramType = findParameterType(paramName, currentFile, cursorOffset);
				if (DEBUG_PERF) {
					parameterTypeTime += System.currentTimeMillis() - parameterTypeStart;
				}
				int paramOffset = findParamOffsetInMethod(paramName, ctx.method, ctx.text);
				VisibleVariable specialParam = createSpecialMethodParam(paramName, currentFile, paramOffset, ctx.method, ctx.text);
				dedup.put(dedupKey, specialParam != null
						? specialParam
						: VisibleVariable.ofMethodParam(paramName, paramType, currentFile, paramOffset));
			}
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] methodParams: "
					+ (System.currentTimeMillis() - paramsStart) + "ms"
					+ " params=" + paramsCount
					+ " findParameterTypeTime=" + parameterTypeTime + "ms");
		}

		addCurrentIteratorBindingVariables(ctx, currentFile, cursorOffset, dedup, dedupEffectiveOffset);
		addImplicitResultVariable(ctx, currentFile, dedup, dedupEffectiveOffset);

		long tryStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		addTryExceptionVariable(ctx, currentFile, currentFileData, dedup);
		addStringMatchVariable(ctx, currentFile, dedup);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] addTemporaryVariables: "
					+ (System.currentTimeMillis() - tryStart) + "ms");
		}

		if (DEBUG_PERF) {
			long elapsed = System.currentTimeMillis() - startTime;
			System.out.println("[P3VarIndex.PERF] getVisibleVariables: " + elapsed + "ms"
					+ " visibleFiles=" + scopeContext.getSearchFiles().size()
					+ " otherFilesWithData=" + externalSnapshot.withDataCount
					+ " resultVars=" + dedup.size()
					+ " file=" + currentFile.getName());
		}

		List<VisibleVariable> result = new ArrayList<>(dedup.values());
		if (requestKey != null) {
			requestCache.visibleVariablesFast.put(fastRequestKey, result);
			requestCache.visibleVariables.put(requestKey, result);
		}
		return new ArrayList<>(result);
	}

	private @NotNull ExternalVisibleVariablesSnapshot getExternalVisibleVariables(
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile
	) {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		ExternalVisibleVariablesKey key = buildExternalVisibleVariablesKey(scopeContext, ctx, currentFile);
		synchronized (externalVisibleVariablesCacheLock) {
			ExternalVisibleVariablesSnapshot cached = externalVisibleVariablesCache.get(key);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] externalVisibleVariables HIT"
							+ " file=" + currentFile.getName()
							+ " searchFiles=" + scopeContext.getSearchFiles().size()
							+ " result=" + cached.dedup.size()
							+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
				}
				return cached;
			}
		}

		ExternalVisibleVariablesSnapshot computed = buildExternalVisibleVariablesSnapshot(scopeContext, ctx, currentFile);
		synchronized (externalVisibleVariablesCacheLock) {
			externalVisibleVariablesCache.put(key, computed);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.CACHE] externalVisibleVariables MISS built"
					+ " file=" + currentFile.getName()
					+ " searchFiles=" + scopeContext.getSearchFiles().size()
					+ " result=" + computed.dedup.size()
					+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
		}
		return computed;
	}

	private @NotNull ExternalVisibleVariablesSnapshot buildExternalVisibleVariablesSnapshot(
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile
	) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		Map<String, VisibleVariable> externalDedup = new LinkedHashMap<>();
		Map<String, Integer> externalEffectiveOffset = new HashMap<>();
		int withDataCount = 0;
		int skippedInvalidCount = 0;
		int skippedCurrentCount = 0;
		int skippedInvisibleCount = 0;
		int emptyIndexCount = 0;
		long otherIndexTime = 0;
		long otherCollectTime = 0;

		for (VirtualFile file : scopeContext.getSearchFiles()) {
			com.intellij.openapi.progress.ProgressManager.checkCanceled();
			if (!file.isValid()) {
				skippedInvalidCount++;
				continue;
			}
			if (file.equals(currentFile)) {
				skippedCurrentCount++;
				continue;
			}
			if (!scopeContext.isSourceVisibleAtCursor(file)) {
				skippedInvisibleCount++;
				continue;
			}

			long fileIndexStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			var fileData = index.getFileData(P3VariableFileIndex.NAME, file, project);
			if (DEBUG_PERF) {
				otherIndexTime += System.currentTimeMillis() - fileIndexStart;
			}
			if (fileData.isEmpty()) {
				emptyIndexCount++;
				continue;
			}

			withDataCount++;
			int useOffset = scopeContext.getOrderingOffset(file);
			int sourceMaxOffset = scopeContext.getSourceMaxOffset(file);
			boolean inheritedMainLocals = scopeContext.hasInheritedMainLocalsForSourceFile(file);
			long fileCollectStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			collectVisibleFromOtherFile(fileData, file, ctx.classHierarchy, externalDedup, externalEffectiveOffset,
					useOffset, sourceMaxOffset, inheritedMainLocals);
			if (DEBUG_PERF) {
				long collectElapsed = System.currentTimeMillis() - fileCollectStart;
				otherCollectTime += collectElapsed;
				if (collectElapsed > 20) {
					System.out.println("[P3VarIndex.PERF] collectOtherFileVariables SLOW: "
							+ collectElapsed + "ms"
							+ " file=" + file.getName()
							+ " keys=" + fileData.size()
							+ " dedup=" + externalDedup.size()
							+ " useOffset=" + useOffset
							+ " inheritedMainLocals=" + inheritedMainLocals);
				}
			}
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] buildExternalVisibleVariablesSnapshot: "
					+ "indexTime=" + otherIndexTime + "ms"
					+ " collectTime=" + otherCollectTime + "ms"
					+ " result=" + externalDedup.size());
		}
		return new ExternalVisibleVariablesSnapshot(
				externalDedup,
				externalEffectiveOffset,
				withDataCount,
				skippedInvalidCount,
				skippedCurrentCount,
				skippedInvisibleCount,
				emptyIndexCount);
	}

	private void mergeExternalVisibleVariables(
			@NotNull ExternalVisibleVariablesSnapshot snapshot,
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull Map<String, Integer> dedupEffectiveOffset
	) {
		for (Map.Entry<String, VisibleVariable> entry : snapshot.dedup.entrySet()) {
			String dedupKey = entry.getKey();
			VisibleVariable external = entry.getValue();
			int externalEffective = snapshot.effectiveOffsets.getOrDefault(dedupKey, Integer.MIN_VALUE);
			int existingEffective = dedupEffectiveOffset.getOrDefault(dedupKey, Integer.MIN_VALUE);
			VisibleVariable existing = dedup.get(dedupKey);
			boolean existingSyntheticReadChain = existing != null && isSyntheticReadChainOnly(existing);
			boolean externalSyntheticReadChain = isSyntheticReadChainOnly(external);

			if (existing != null && existing.isAdditive && !external.isAdditive) {
				dedup.put(dedupKey, mergeVisibleVariableShapes(external, existing));
				dedupEffectiveOffset.put(dedupKey, externalEffective);
				continue;
			}

			if (existing != null && !existing.isAdditive && external.isAdditive && !externalSyntheticReadChain) {
				dedup.put(dedupKey, mergeVisibleVariableShapes(existing, external));
				continue;
			}

			if (existing != null && existingSyntheticReadChain && !externalSyntheticReadChain) {
				dedup.put(dedupKey, mergeVisibleVariableShapes(external, existing));
				dedupEffectiveOffset.put(dedupKey, externalEffective);
				continue;
			}

			if (existing != null && !existingSyntheticReadChain && externalSyntheticReadChain) {
				continue;
			}

			if (existing == null ||
					externalEffective > existingEffective ||
					(externalEffective == existingEffective && (!external.file.equals(existing.file) || external.offset > existing.offset))) {
				dedup.put(dedupKey, external);
				dedupEffectiveOffset.put(dedupKey, externalEffective);
			} else if (existing.isAdditive
					&& !external.isAdditive
					&& !isTrivialUnknownVariable(external)) {
				Map<String, P3HashEntry> mergedHashKeys = mergeHashEntryMaps(existing.hashKeys, external.hashKeys);
				List<String> mergedHashSourceVars = external.hashSourceVars;
				if (existing.hashSourceVars != null && !existing.hashSourceVars.isEmpty()) {
					if (mergedHashSourceVars == null) {
						mergedHashSourceVars = existing.hashSourceVars;
					} else {
						mergedHashSourceVars = new ArrayList<>(mergedHashSourceVars);
						for (String sourceVar : existing.hashSourceVars) {
							if (!mergedHashSourceVars.contains(sourceVar)) mergedHashSourceVars.add(sourceVar);
						}
					}
				}
				dedup.put(dedupKey, new VisibleVariable(
						external.varKey,
						external.cleanName,
						external.className,
						external.ownerClass,
						external.file,
						external.offset,
						external.columns,
						external.columnShape,
						external.sourceVarKey,
						external.methodName,
						external.targetClassName,
						mergedHashKeys,
						mergedHashSourceVars,
						false,
						external.receiverVarKey));
			}
		}
	}

	private static boolean hasLocalAssignmentInCurrentMethod(
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull String paramName,
			@NotNull VirtualFile currentFile,
			@NotNull Parser3ClassUtils.MethodBoundary method
	) {
		for (VisibleVariable variable : dedup.values()) {
			if (variable.isMethodParam) continue;
			if (!paramName.equals(variable.cleanName)) continue;
			if (!variable.file.equals(currentFile)) continue;
			if (variable.offset <= method.start || variable.offset >= method.end) continue;
			if (variable.varKey.startsWith("self.") || variable.varKey.startsWith("MAIN:")) continue;
			return true;
		}
		return false;
	}

	private void addCurrentIteratorBindingVariables(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull Map<String, Integer> dedupEffectiveOffset
	) {
		if (ctx.text == null || ctx.method == null) {
			return;
		}

		String ownerMethodName = ctx.method.name;
		for (P3VariableOccurrence occurrence : parseCurrentFileOccurrences(ctx, currentFile, cursorOffset)) {
			if (occurrence.offset >= cursorOffset) continue;
			if (!isIteratorValueBindingOccurrence(occurrence)) continue;
			if (!Objects.equals(occurrence.ownerClass, ctx.ownerClass)) continue;
			if (!Objects.equals(occurrence.ownerMethod, ownerMethodName)) continue;

			String cleanName = extractPureVarName(occurrence.varKey);
			String varPrefix = extractVarPrefix(occurrence.varKey);
			String dedupKey = (ctx.hasLocals && varPrefix != null ? varPrefix : "")
					+ cleanName + "|" + occurrence.ownerClass;
			int existingEffective = dedupEffectiveOffset.getOrDefault(dedupKey, Integer.MIN_VALUE);
			VisibleVariable existing = dedup.get(dedupKey);
			if (existingEffective > occurrence.offset) {
				if (existing != null
						&& occurrence.sourceVarKey != null
						&& P3SourceRef.fromLegacy(occurrence.sourceVarKey).isForeachScoped()
						&& existing.hashKeys != null
						&& !existing.hashKeys.isEmpty()
						&& !existing.sourceRef.isForeachScoped()) {
					dedup.put(dedupKey, withIteratorBindingSource(existing, occurrence));
				}
				continue;
			}

			VisibleVariable iteratorVariable = new VisibleVariable(
					occurrence.varKey,
					cleanName,
					P3VariableFileIndex.UNKNOWN_TYPE,
					occurrence.ownerClass,
					currentFile,
					occurrence.offset,
					existing != null ? existing.columns : null,
					existing != null ? existing.columnShape : null,
					occurrence.sourceVarKey,
					occurrence.methodName,
					occurrence.targetClassName,
					existing != null ? existing.hashKeys : null,
					existing != null ? existing.hashSourceVars : null,
					false,
					true,
					false,
					occurrence.receiverVarKey);
			dedup.put(dedupKey, iteratorVariable);
			dedupEffectiveOffset.put(dedupKey, occurrence.offset);
		}
	}

	private static @NotNull VisibleVariable withIteratorBindingSource(
			@NotNull VisibleVariable existing,
			@NotNull P3VariableOccurrence occurrence
	) {
		return new VisibleVariable(
				existing.varKey,
				existing.cleanName,
				existing.className,
				existing.ownerClass,
				existing.file,
				existing.offset,
				existing.columns,
				existing.columnShape,
				occurrence.sourceVarKey,
				occurrence.methodName,
				occurrence.targetClassName,
				existing.hashKeys,
				existing.hashSourceVars,
				existing.isAdditive,
				existing.isLocal,
				existing.isMethodParam,
				occurrence.receiverVarKey,
				existing.syntheticReadChainOnly
		);
	}

	private static void addImplicitResultVariable(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull Map<String, Integer> dedupEffectiveOffset
	) {
		if (ctx.method == null) {
			return;
		}
		if (ctx.text != null && isCursorOnResultAssignmentName(ctx.text, ctx.offset)) {
			return;
		}

		String dedupKey = "result|" + ctx.ownerClass;
		if (dedup.containsKey(dedupKey)) {
			return;
		}

		dedup.put(dedupKey, new VisibleVariable(
				"result",
				"result",
				"result",
				ctx.ownerClass,
				currentFile,
				ctx.method.start,
				null,
				null,
				null,
				null,
				null,
				null,
				false,
				true,
				null));
		dedupEffectiveOffset.put(dedupKey, ctx.method.start);
	}

	private static boolean isCursorOnResultAssignmentName(@NotNull String text, int offset) {
		if (text.isEmpty() || offset < 0 || offset > text.length()) {
			return false;
		}

		int pos = Math.min(offset, text.length() - 1);
		while (pos > 0 && isIdentifierChar(text.charAt(pos))) {
			pos--;
		}
		if (pos >= text.length() || text.charAt(pos) != '$') {
			return false;
		}

		int nameStart = pos + 1;
		int nameEnd = nameStart;
		while (nameEnd < text.length() && isIdentifierChar(text.charAt(nameEnd))) {
			nameEnd++;
		}
		if (!"result".contentEquals(text.subSequence(nameStart, nameEnd))) {
			return false;
		}

		int next = nameEnd;
		while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
			next++;
		}
		return next < text.length() && text.charAt(next) == '[';
	}

	private static boolean isIdentifierChar(char ch) {
		return Character.isLetterOrDigit(ch) || ch == '_';
	}

	private @Nullable VisibleVariable createSpecialMethodParam(
			@NotNull String paramName,
			@NotNull VirtualFile currentFile,
			int paramOffset,
			@NotNull Parser3ClassUtils.MethodBoundary method,
			@NotNull String text
	) {
		if (!"unhandled_exception".equals(method.name)) {
			return null;
		}

		List<String> params = getMethodParamsInOrder(method, text);
		int paramIndex = params.indexOf(paramName);
		if (paramIndex == 0) {
			return VisibleVariable.ofMethodParam(paramName, "hash", currentFile, paramOffset,
					null, TRY_EXCEPTION_HASH_KEYS);
		}
		if (paramIndex == 1) {
			return VisibleVariable.ofMethodParam(paramName, "table", currentFile, paramOffset,
					new ArrayList<>(TRY_EXCEPTION_HASH_KEYS.keySet()), null);
		}
		return null;
	}

	private void addTryExceptionVariable(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			@Nullable Map<String, List<P3VariableFileIndex.VariableRecord>> currentFileData,
			@NotNull Map<String, VisibleVariable> dedup
	) {
		if (ctx.text == null) return;

		TemporaryScope scope = findTryExceptionScope(ctx.text, ctx.offset);
		if (scope == null) return;
		Map<String, P3HashEntry> hashKeys = mergeHashEntryMaps(
				TRY_EXCEPTION_HASH_KEYS,
				attachHashEntryFiles(collectTryExceptionHashKeys(ctx, scope, currentFileData), currentFile)
		);

		dedup.put("exception|null", new VisibleVariable(
				"exception",
				"exception",
				"hash",
				ctx.ownerClass,
				currentFile,
				scope.startOffset,
				null,
				null,
				null,
				null,
				hashKeys,
				null
		));
	}

	private void addStringMatchVariable(
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile,
			@NotNull Map<String, VisibleVariable> dedup
	) {
		if (ctx.text == null) return;

		TemporaryScope scope = findStringMatchScope(ctx.text, ctx.offset);
		if (scope == null) return;

		dedup.put("match|null", new VisibleVariable(
				"match",
				"match",
				"table",
				ctx.ownerClass,
				currentFile,
				scope.startOffset,
				STRING_MATCH_COLUMNS,
				null,
				null,
				null,
				null,
				(java.util.Map<String, P3HashEntry>) null,
				null
		));
	}

	private @Nullable Map<String, P3HashEntry> collectTryExceptionHashKeys(
			@NotNull CursorContext ctx,
			@NotNull TemporaryScope scope,
			@Nullable Map<String, List<P3VariableFileIndex.VariableRecord>> currentFileData
	) {
		if (ctx.text == null || currentFileData == null) return null;
		List<P3VariableFileIndex.VariableRecord> infos = currentFileData.get("exception");
		if (infos == null || infos.isEmpty()) return null;

		Map<String, P3HashEntry> result = null;
		for (P3VariableFileIndex.VariableRecord info : infos) {
			if (info.offset >= ctx.offset) continue;
			if (!info.isAdditive) continue;
			if (info.hashKeys == null || info.hashKeys.isEmpty()) continue;
			if (isCursorInsideAssignmentRHS(ctx.text, info.offset, ctx.offset)) continue;
			if (!isVariableVisible(info, ctx, null)) continue;
			TemporaryScope infoScope = findTryExceptionScope(ctx.text, info.offset);
			if (!isSameTemporaryScope(scope, infoScope)) continue;

			result = mergeHashEntryMaps(result, info.hashKeys);
		}
		return result;
	}

	private static boolean isSameTemporaryScope(
			@NotNull TemporaryScope expected,
			@Nullable TemporaryScope actual
	) {
		return actual != null
				&& expected.startOffset == actual.startOffset
				&& expected.endOffset == actual.endOffset;
	}

	private static @Nullable TemporaryScope findTryExceptionScope(@NotNull String text, int cursorOffset) {
		TemporaryScope result = null;
		int safeOffset = Math.max(0, Math.min(cursorOffset, text.length()));

		for (int i = 0; i + 4 <= safeOffset; i++) {
			if (text.charAt(i) != '^') continue;
			if (i > 0 && text.charAt(i - 1) == '^') continue;
			if (ru.artlebedev.parser3.utils.Parser3ClassUtils.isOffsetInComment(text, i)) continue;

			int pos = findExceptionBodyStart(text, i);
			if (pos >= text.length() || text.charAt(pos) != '{') continue;

			int firstBlockEnd = ru.artlebedev.parser3.lexer.Parser3LexerUtils.findMatchingBracket(
					text, pos, text.length(), '{', '}');
			if (firstBlockEnd < 0) continue;

			pos = skipWhitespace(text, firstBlockEnd + 1);
			if (pos >= text.length() || text.charAt(pos) != '{') continue;

			int catchStart = pos;
			int catchEnd = ru.artlebedev.parser3.lexer.Parser3LexerUtils.findMatchingBracket(
					text, catchStart, text.length(), '{', '}');
			if (catchEnd < 0) continue;

			if (safeOffset > catchStart && safeOffset <= catchEnd) {
				result = new TemporaryScope(catchStart, catchEnd);
			}
		}

		return result;
	}

	private static @Nullable TemporaryScope findStringMatchScope(@NotNull String text, int cursorOffset) {
		TemporaryScope result = null;
		int safeOffset = Math.max(0, Math.min(cursorOffset, text.length()));

		for (int i = 0; i + 7 <= safeOffset; i++) {
			if (text.charAt(i) != '^') continue;
			if (i > 0 && text.charAt(i - 1) == '^') continue;
			if (ru.artlebedev.parser3.utils.Parser3ClassUtils.isOffsetInComment(text, i)) continue;

			int headerEnd = findParserCallHeaderEnd(text, i + 1);
			if (headerEnd <= i + 1) continue;
			String header = text.substring(i + 1, headerEnd);
			if (!header.endsWith(".match")) continue;

			int pos = skipWhitespace(text, headerEnd);
			boolean hasArguments = false;
			while (pos < text.length()) {
				char ch = text.charAt(pos);
				if (ch != '[' && ch != '(') break;
				char close = ch == '[' ? ']' : ')';
				int end = ru.artlebedev.parser3.lexer.Parser3LexerUtils.findMatchingBracket(
						text, pos, text.length(), ch, close);
				if (end < 0) break;
				hasArguments = true;
				pos = skipWhitespace(text, end + 1);
			}
			if (!hasArguments || pos >= text.length() || text.charAt(pos) != '{') continue;

			int replacementStart = pos;
			int replacementEnd = ru.artlebedev.parser3.lexer.Parser3LexerUtils.findMatchingBracket(
					text, replacementStart, text.length(), '{', '}');
			if (replacementEnd < 0) continue;

			if (safeOffset > replacementStart && safeOffset <= replacementEnd) {
				result = new TemporaryScope(replacementStart, replacementEnd);
			}
		}

		return result;
	}

	private static int findParserCallHeaderEnd(@NotNull String text, int pos) {
		int result = pos;
		while (result < text.length()) {
			char ch = text.charAt(result);
			if (ch == '[' || ch == '(' || ch == '{' || Character.isWhitespace(ch)) break;
			result++;
		}
		return result;
	}

	private static int findExceptionBodyStart(@NotNull String text, int caretOffset) {
		if (startsWithParserOperator(text, caretOffset, "try")) {
			return skipWhitespace(text, caretOffset + 4);
		}
		if (startsWithParserOperator(text, caretOffset, "cache")) {
			int pos = skipWhitespace(text, caretOffset + 6);
			while (pos < text.length()) {
				char ch = text.charAt(pos);
				if (ch != '[' && ch != '(') break;
				char close = ch == '[' ? ']' : ')';
				int end = ru.artlebedev.parser3.lexer.Parser3LexerUtils.findMatchingBracket(
						text, pos, text.length(), ch, close);
				if (end < 0) return text.length();
				pos = skipWhitespace(text, end + 1);
			}
			return pos;
		}
		return text.length();
	}

	private static boolean startsWithParserOperator(
			@NotNull String text,
			int caretOffset,
			@NotNull String operatorName
	) {
		int nameStart = caretOffset + 1;
		if (!text.startsWith(operatorName, nameStart)) return false;
		int nameEnd = nameStart + operatorName.length();
		return nameEnd >= text.length() || !isIdentChar(text.charAt(nameEnd));
	}

	private static int skipWhitespace(@NotNull String text, int pos) {
		int result = pos;
		while (result < text.length() && Character.isWhitespace(text.charAt(result))) {
			result++;
		}
		return result;
	}

	private static boolean isIdentChar(char ch) {
		return Character.isLetterOrDigit(ch) || ch == '_';
	}

	private static @NotNull Map<String, P3HashEntry> createTryExceptionHashKeys() {
		Map<String, P3HashEntry> keys = new LinkedHashMap<>();
		keys.put("type", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("source", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("comment", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("file", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("lineno", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("colno", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		keys.put("handled", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1));
		return keys;
	}

	private static @Nullable Map<String, P3HashEntry> attachHashEntryFiles(
			@Nullable Map<String, P3HashEntry> hashKeys,
			@NotNull VirtualFile file
	) {
		if (hashKeys == null || hashKeys.isEmpty()) return hashKeys;
		Map<String, P3HashEntry> result = new LinkedHashMap<>(hashKeys.size());
		for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			result.put(entry.getKey(), entry.getValue().withFile(file));
		}
		return result;
	}

	/**
	 * Собирает видимые переменные из данных текущего файла.
	 * Эффективный offset = реальный offset переменной.
	 */
	private void collectVisibleFromFileData(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> fileData,
			@NotNull VirtualFile file,
			@NotNull CursorContext ctx,
			int maxOffset,
			boolean isCurrentFile,
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull Map<String, Integer> dedupEffectiveOffset
	) {
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : fileData.entrySet()) {
			String varKey = entry.getKey();
			List<P3VariableFileIndex.VariableRecord> infos = entry.getValue();

			P3VariableEffectiveShape shape = new P3VariableEffectiveShape(extractPureVarName(varKey), true);

			for (P3VariableFileIndex.VariableRecord info : infos) {
				if (info.offset >= maxOffset) continue;
				// Пропускаем присваивание, внутри правой части которого находится курсор.
				// $var[^var.split[,]] — курсор внутри [...], переменная ещё не перезаписана.
				if (isCurrentFile && ctx.text != null
						&& isCursorInsideAssignmentRHS(ctx.text, info.offset, maxOffset)) {
					continue;
				}
				String pureVarName = extractPureVarName(varKey);
				if (isCurrentFile
						&& ctx.text != null
						&& isTemporaryVariableName(pureVarName)
						&& !isTemporaryVariableInfoVisibleAtCursor(ctx.text, pureVarName, info.offset, ctx.offset)) {
					continue;
				}
				if (!isVariableVisible(info, ctx, null)) continue;
				shape.add(info);
			}

			if (shape.hasVisible()) {
				P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
				if (structuralVisible == null) continue;
				// ЛЕНИВЫЙ РЕЗОЛВ: не вызываем resolveClassName(), сохраняем сырой тип
				// METHOD_CALL_MARKER + methodName/targetClassName для резолва по запросу
				String className = shape.className();

				// Используем merged hashKeys/sourceVars вместо только lastVisible
				Map<String, P3HashEntry> fileHashKeys = attachHashEntryFiles(shape.hashKeys(), file);
				List<String> effectiveColumns = P3VariableEffectiveShape.applyColumnHashMutations(structuralVisible.columns, fileHashKeys);
				List<String> fileHashSourceVars = shape.hashSourceVars();
				String effectiveSourceVarKey = shape.effectiveSourceVarKey();
				boolean isTryExceptionCopy = "exception".equals(effectiveSourceVarKey)
						&& ctx.text != null
						&& findTryExceptionScope(ctx.text, structuralVisible.offset) != null;
				boolean isStringMatchCopy = "match".equals(effectiveSourceVarKey)
						&& ctx.text != null
						&& findStringMatchScope(ctx.text, structuralVisible.offset) != null;
				if (isTryExceptionCopy) {
					if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) {
						className = "hash";
					}
					if (fileHashKeys == null || fileHashKeys.isEmpty()) {
						fileHashKeys = TRY_EXCEPTION_HASH_KEYS;
					}
				}
				if (isStringMatchCopy) {
					if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) {
						className = "table";
					}
					if (effectiveColumns == null || effectiveColumns.isEmpty()) {
						effectiveColumns = STRING_MATCH_COLUMNS;
					}
				}

				String cleanName = extractPureVarName(varKey);
				// При @OPTIONS locals: $setting и $self.setting — разные переменные.
				// Включаем prefix в ключ дедупликации чтобы они не мержились.
				String varPrefix = extractVarPrefix(varKey);
				String dedupKey = (ctx.hasLocals && varPrefix != null ? varPrefix : "")
						+ cleanName + "|" + structuralVisible.ownerClass;

				if (DEBUG_ALWAYS) System.out.println("[collectVisible] varKey=" + varKey + " cleanName=" + cleanName
						+ " dedupKey=" + dedupKey + " className=" + className
						+ " columns=" + effectiveColumns + " sourceVarKey=" + structuralVisible.sourceVarKey
						+ " already=" + dedup.containsKey(dedupKey));
				boolean isLocal = isInfoLocal(structuralVisible, ctx.inheritedMainLocals);

				// Дедупликация по cleanName+ownerClass: $var, $self.var, $MAIN:var — одна переменная.
				// Для текущего файла: эффективный offset = реальный offset переменной.
				int effectiveOffset = structuralVisible.offset;
				int existingEffective = dedupEffectiveOffset.getOrDefault(dedupKey, Integer.MIN_VALUE);

				VisibleVariable existing = dedup.get(dedupKey);
				boolean candidateSyntheticReadChain = P3VariableEffectiveShape.isSyntheticReadChainAdditive(structuralVisible);
				VisibleVariable candidate = new VisibleVariable(varKey, cleanName, className,
						structuralVisible.ownerClass, file, structuralVisible.offset, effectiveColumns,
						structuralVisible.columnShape,
						effectiveSourceVarKey,
						structuralVisible.methodName, structuralVisible.targetClassName, fileHashKeys, fileHashSourceVars,
						structuralVisible.isAdditive, isLocal, false, structuralVisible.receiverVarKey,
						candidateSyntheticReadChain);
				VisibleVariable mergedSameFileAlias = mergeSameFileEquivalentAliasShape(existing, candidate);
				if (mergedSameFileAlias != null) {
					dedup.put(dedupKey, mergedSameFileAlias);
					dedupEffectiveOffset.put(dedupKey,
							mergedSameFileAlias == existing ? existingEffective : mergedSameFileAlias.offset);
					continue;
				}
				if (existing != null && !isSyntheticReadChainOnly(existing) && candidateSyntheticReadChain) {
					dedup.put(dedupKey, mergeVisibleVariableShapes(existing, candidate));
					continue;
				}
				if (existing == null || effectiveOffset > existingEffective) {
					// Мержим hashKeys с предыдущей записью только для кросс-файловых дополнений.
					// Внутри того же файла одноимённые переменные из разных foreach/блоков
					// не должны наследовать структуру друг друга.
					Map<String, P3HashEntry> mergedHashKeys = fileHashKeys;
					List<String> mergedHashSourceVars = fileHashSourceVars;
					boolean shouldMergeExistingShape = existing != null && !file.equals(existing.file);
					if (shouldMergeExistingShape && existing.hashKeys != null && !existing.hashKeys.isEmpty()) {
						mergedHashKeys = mergeHashEntryMaps(existing.hashKeys, fileHashKeys);
					}
					if (shouldMergeExistingShape && existing.hashSourceVars != null && !existing.hashSourceVars.isEmpty()) {
						if (mergedHashSourceVars == null) {
							mergedHashSourceVars = existing.hashSourceVars;
						} else {
							mergedHashSourceVars = new ArrayList<>(existing.hashSourceVars);
							for (String sv : fileHashSourceVars) {
								if (!mergedHashSourceVars.contains(sv)) mergedHashSourceVars.add(sv);
							}
						}
					}

					String mergedClassName = preferExistingClassNameForAdditive(existing, className, structuralVisible.isAdditive);

					dedup.put(dedupKey, new VisibleVariable(candidate.varKey, candidate.cleanName, mergedClassName,
							candidate.ownerClass, candidate.file, candidate.offset, candidate.columns,
							candidate.columnShape, candidate.sourceVarKey,
							candidate.methodName, candidate.targetClassName, mergedHashKeys, mergedHashSourceVars,
							candidate.isAdditive, candidate.isLocal, false, candidate.receiverVarKey,
							candidate.syntheticReadChainOnly));
					dedupEffectiveOffset.put(dedupKey, effectiveOffset);
				} else if (existing != null && fileHashKeys != null && !fileHashKeys.isEmpty()) {
					// Offset меньше — не перезаписываем, но мержим hashKeys
					Map<String, P3HashEntry> mergedHashKeys = mergeHashEntryMaps(existing.hashKeys, fileHashKeys);
					dedup.put(dedupKey, new VisibleVariable(existing.varKey, existing.cleanName, existing.className,
							existing.ownerClass, existing.file, existing.offset, existing.columns, existing.columnShape, existing.sourceVarKey,
							existing.methodName, existing.targetClassName, mergedHashKeys, existing.hashSourceVars,
							existing.isAdditive, existing.isLocal, false, existing.receiverVarKey,
							existing.syntheticReadChainOnly));
				}
			}
		}
	}

	/**
	 * Собирает видимые переменные из другого файла:
	 * - Глобальные MAIN переменные (ownerClass=null, !isLocal)
	 * - Переменные из @BASE классов (ownerClass входит в classHierarchy)
	 * Учитывает локальность из индекса и унаследованный @OPTIONS locals.
	 *
	 * @param useOffset "виртуальный offset" ^use[] в текущем файле (-1 для auto.p chain)
	 */
	private void collectVisibleFromOtherFile(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> fileData,
			@NotNull VirtualFile file,
			@NotNull java.util.Set<String> classHierarchy,
			@NotNull Map<String, VisibleVariable> dedup,
			@NotNull Map<String, Integer> dedupEffectiveOffset,
			int useOffset,
			int sourceMaxOffset,
			boolean inheritedMainLocals
	) {
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : fileData.entrySet()) {
			String varKey = entry.getKey();
			List<P3VariableFileIndex.VariableRecord> infos = entry.getValue();
			String pureVarName = extractPureVarName(varKey);
			String fileText = null;

			P3VariableEffectiveShape shape = new P3VariableEffectiveShape(pureVarName, true);
			for (P3VariableFileIndex.VariableRecord info : infos) {
				if (info.offset >= sourceMaxOffset) continue;
				// Локальные переменные не видны из других файлов
				if (isInfoLocal(info, inheritedMainLocals)) continue;
				if (isTemporaryVariableName(pureVarName)) {
					if (fileText == null) fileText = readFileTextSmart(file);
					if (fileText != null && findTemporaryVariableScope(fileText, pureVarName, info.offset) != null) continue;
				}

				if (info.ownerClass == null) {
					// MAIN переменная — видна
				} else if (!classHierarchy.isEmpty() && classHierarchy.contains(info.ownerClass)) {
					// Переменная из @BASE класса — видна через наследование
				} else {
					// Переменная чужого класса — не видна
					continue;
				}

				shape.add(info);
			}

			if (shape.hasVisible()) {
				P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
				if (structuralVisible == null) continue;
				// ЛЕНИВЫЙ РЕЗОЛВ: не вызываем resolveClassName(), сохраняем сырой тип
				String className = shape.className();
				Map<String, P3HashEntry> fileHashKeys = attachHashEntryFiles(shape.hashKeys(), file);
				List<String> effectiveColumns = P3VariableEffectiveShape.applyColumnHashMutations(structuralVisible.columns, fileHashKeys);
				List<String> fileHashSourceVars = shape.hashSourceVars();
				String effectiveSourceVarKey = shape.effectiveSourceVarKey();
				boolean candidateSyntheticReadChain = P3VariableEffectiveShape.isSyntheticReadChainAdditive(structuralVisible);

				String cleanName = extractPureVarName(varKey);
				String dedupKey = cleanName + "|" + structuralVisible.ownerClass;

				// Дедупликация с учётом позиции ^use[] в текущем файле:
				// - useOffset > existingEffective → этот файл подключён позже → перезаписываем
				// - useOffset == existingEffective, другой файл → позже в цепочке → перезаписываем
				// - useOffset == existingEffective, тот же файл → больший offset побеждает
				// - useOffset < existingEffective → не перезаписываем
				int existingEffective = dedupEffectiveOffset.getOrDefault(dedupKey, Integer.MIN_VALUE);
				VisibleVariable existing = dedup.get(dedupKey);
				boolean existingSyntheticReadChain = existing != null && isSyntheticReadChainOnly(existing);
				VisibleVariable candidate = new VisibleVariable(varKey, cleanName, className,
						structuralVisible.ownerClass, file, structuralVisible.offset, effectiveColumns,
						structuralVisible.columnShape, effectiveSourceVarKey,
						structuralVisible.methodName, structuralVisible.targetClassName, fileHashKeys, fileHashSourceVars,
						structuralVisible.isAdditive, false, false, structuralVisible.receiverVarKey,
						candidateSyntheticReadChain);
				VisibleVariable mergedSameFileAlias = mergeSameFileEquivalentAliasShape(existing, candidate);
				if (mergedSameFileAlias != null) {
					dedup.put(dedupKey, mergedSameFileAlias);
					dedupEffectiveOffset.put(dedupKey,
							mergedSameFileAlias == existing ? existingEffective : useOffset);
					continue;
				}

				if (existing != null && existing.isAdditive && !candidate.isAdditive && !existingSyntheticReadChain) {
					dedup.put(dedupKey, mergeVisibleVariableShapes(candidate, existing));
					dedupEffectiveOffset.put(dedupKey, useOffset);
					continue;
				}

				if (existing != null && !existing.isAdditive && candidate.isAdditive && !candidateSyntheticReadChain) {
					dedup.put(dedupKey, mergeVisibleVariableShapes(existing, candidate));
					continue;
				}

				if (existing != null && !existingSyntheticReadChain && candidateSyntheticReadChain) {
					continue;
				}

				if (existing == null ||
						useOffset > existingEffective ||
						(useOffset == existingEffective && (!file.equals(existing.file) || structuralVisible.offset > existing.offset))) {
					String mergedClassName = preferExistingClassNameForAdditive(existing, className, structuralVisible.isAdditive);
					Map<String, P3HashEntry> mergedHashKeys = fileHashKeys;

					dedup.put(dedupKey, new VisibleVariable(candidate.varKey, candidate.cleanName, mergedClassName,
							candidate.ownerClass, candidate.file, candidate.offset, candidate.columns, candidate.columnShape, candidate.sourceVarKey,
							candidate.methodName, candidate.targetClassName, mergedHashKeys, candidate.hashSourceVars,
							candidate.isAdditive, false, false, candidate.receiverVarKey,
							candidate.syntheticReadChainOnly));
					dedupEffectiveOffset.put(dedupKey, useOffset);
				} else if (existing != null
						&& existing.isAdditive
						&& !structuralVisible.isAdditive
						&& className != null
						&& !className.isEmpty()
						&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) {
					Map<String, P3HashEntry> mergedHashKeys = mergeHashEntryMaps(existing.hashKeys, fileHashKeys);
					List<String> mergedHashSourceVars = fileHashSourceVars;
					if (existing.hashSourceVars != null && !existing.hashSourceVars.isEmpty()) {
						if (mergedHashSourceVars == null) {
							mergedHashSourceVars = existing.hashSourceVars;
						} else {
							mergedHashSourceVars = new ArrayList<>(mergedHashSourceVars);
							for (String sv : existing.hashSourceVars) {
								if (!mergedHashSourceVars.contains(sv)) mergedHashSourceVars.add(sv);
							}
						}
					}
					dedup.put(dedupKey, new VisibleVariable(varKey, cleanName, className,
							structuralVisible.ownerClass, file, structuralVisible.offset, effectiveColumns, structuralVisible.columnShape, effectiveSourceVarKey,
							structuralVisible.methodName, structuralVisible.targetClassName, mergedHashKeys, mergedHashSourceVars,
							false, false, false, structuralVisible.receiverVarKey,
							false));
				}
			}
		}
	}

	private static @Nullable String preferExistingClassNameForAdditive(
			@Nullable VisibleVariable existing,
			@Nullable String newClassName,
			boolean isAdditive
	) {
		if (!isAdditive || existing == null) {
			return newClassName;
		}
		if (newClassName == null || newClassName.isEmpty() || "hash".equals(newClassName)
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(newClassName)) {
			if (existing.className != null && !existing.className.isEmpty()
					&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(existing.className)) {
				return existing.className;
			}
		}
		return newClassName;
	}

	// ===== Публичные обёртки =====

	/**
	 * Нормализует список видимых переменных по контексту обращения.
	 *
	 * contextType определяет какие переменные видны:
	 * - "normal" / "$" → MAIN в MAIN-контексте, текущий класс + @BASE в CLASS-контексте
	 * - "self" → только текущий класс и @BASE иерархия (в CLASS) или MAIN (в MAIN)
	 * - "MAIN" → только MAIN (ownerClass=null)
	 *
	 * @param variables результат getVisibleVariables()
	 * @param contextType "normal", "self", "MAIN"
	 * @param cursorOwnerClass класс курсора (null = MAIN)
	 * @return Map: чистое имя → VisibleVariable
	 */
	public static @NotNull Map<String, VisibleVariable> filterByContext(
			@NotNull List<VisibleVariable> variables,
			@NotNull String contextType,
			@Nullable String cursorOwnerClass
	) {
		return filterByContext(variables, contextType, cursorOwnerClass, null);
	}

	/**
	 * Нормализует список видимых переменных по контексту обращения.
	 * Вариант с иерархией классов для $self.var — учитывает @BASE предков.
	 *
	 * @param classHierarchy набор классов: текущий + @BASE предки (null — без учёта иерархии)
	 */
	public static @NotNull Map<String, VisibleVariable> filterByContext(
			@NotNull List<VisibleVariable> variables,
			@NotNull String contextType,
			@Nullable String cursorOwnerClass,
			@Nullable java.util.Set<String> classHierarchy
	) {
		return filterByContext(variables, contextType, cursorOwnerClass, classHierarchy, false, null);
	}

	public static @NotNull Map<String, VisibleVariable> filterByContext(
			@NotNull List<VisibleVariable> variables,
			@NotNull String contextType,
			@Nullable String cursorOwnerClass,
			@Nullable java.util.Set<String> classHierarchy,
			boolean hasLocals,
			@Nullable java.util.Set<String> methodParams
	) {
		return filterByContext(variables, contextType, cursorOwnerClass, classHierarchy, hasLocals, methodParams, null);
	}

	public static @NotNull Map<String, VisibleVariable> filterByContext(
			@NotNull List<VisibleVariable> variables,
			@NotNull String contextType,
			@Nullable String cursorOwnerClass,
			@Nullable java.util.Set<String> classHierarchy,
			boolean hasLocals,
			@Nullable java.util.Set<String> methodParams,
			@Nullable VirtualFile currentFile
	) {
		long filterStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		int duplicateCount = 0;
		int syntheticCheckCount = 0;
		long syntheticCheckTime = 0;
		int syntheticExistingWins = 0;
		int syntheticNewSkipped = 0;
		Map<String, VisibleVariable> result = new LinkedHashMap<>();

		for (VisibleVariable v : variables) {
			if (v.isMethodParam) {
				// Plain $var параметр затеняет одноимённые outer/self значения.
				// Для явных $self.var/$MAIN:var параметр работает как method-frame alias
				// только если более точного self/MAIN source уже нет.
				if ("normal".equals(contextType)) {
					result.put(v.cleanName, v);
				} else if ("self".equals(contextType) || "MAIN".equals(contextType)) {
					result.putIfAbsent(v.cleanName, v);
				}
				continue;
			}

			// В normal-контексте ($var): если X является параметром метода,
			// он затеняет $self.X — не показываем $self.X в списке.
			if ("normal".equals(contextType)
					&& v.varKey.startsWith("self.")
					&& methodParams != null && methodParams.contains(v.cleanName)) {
				continue;
			}

			// Фильтрация по контексту
			if ("MAIN".equals(contextType)) {
				// $MAIN:var — только MAIN
				if (v.ownerClass != null) continue;
				// При hasLocals: простая $var — локальная, не MAIN-переменная
				if (hasLocals && v.isLocal && !v.varKey.startsWith("MAIN:") && !v.varKey.startsWith("self.")) continue;
			} else if ("BASE".equals(contextType)) {
				// $BASE:var — только переменные из @BASE иерархии (без текущего класса)
				if (classHierarchy != null && !classHierarchy.isEmpty()) {
					if (!classHierarchy.contains(v.ownerClass)) continue;
				} else {
					// Нет иерархии — нечего показывать
					continue;
				}
			} else if ("normal".equals(contextType) && cursorOwnerClass != null && !"MAIN".equals(cursorOwnerClass)) {
				// В именованном классе голый $var читает method-frame, затем self.
				// MAIN-переменные доступны только через явный $MAIN:var.
				if (v.ownerClass == null) continue;
				if (classHierarchy != null && !classHierarchy.isEmpty()) {
					if (!classHierarchy.contains(v.ownerClass)) continue;
				} else {
					if (!cursorOwnerClass.equals(v.ownerClass)) continue;
				}
			} else if ("self".equals(contextType) && cursorOwnerClass != null) {
				// $self.var в CLASS — текущий класс и @BASE иерархия
				// В MAIN: ownerClass=null эквивалентен "MAIN"
				// При hasLocals: простая $var — локальная, в $self. её быть не должно
				if (hasLocals && v.isLocal && !v.varKey.startsWith("self.")) continue;
				String effectiveOwner = v.ownerClass;
				if (effectiveOwner == null && "MAIN".equals(cursorOwnerClass)) {
					effectiveOwner = "MAIN";
				}
				if (classHierarchy != null && !classHierarchy.isEmpty()) {
					if (!classHierarchy.contains(effectiveOwner)) continue;
				} else {
					if (!cursorOwnerClass.equals(effectiveOwner)) continue;
				}
			}
			// "normal" — Parser3 method-frame: MAIN в MAIN-контексте, self/@BASE в CLASS-контексте.

			// Дедупликация по cleanName: первый побеждает,
			// но локальная $var всегда побеждает над $self.var (при @OPTIONS locals),
			// и параметр метода не перезаписывается ничем.
			if (result.containsKey(v.cleanName)) {
				duplicateCount++;
				VisibleVariable existing = result.get(v.cleanName);
				if (existing.isMethodParam) continue; // параметр не перезаписываем
				VisibleVariable rootReadOnlyWinner = preferRootOnlySyntheticAliasSource(existing, v);
				if (rootReadOnlyWinner != null) {
					result.put(v.cleanName, rootReadOnlyWinner);
					continue;
				}
				if (currentFile != null && shouldKeepCurrentAdditiveSource(existing, existing.isAdditive, v, currentFile)) {
					result.put(v.cleanName, mergeVisibleVariableShapes(existing, v));
					continue;
				}
				if (currentFile != null && shouldKeepCurrentAdditiveSource(v, v.isAdditive, existing, currentFile)) {
					result.put(v.cleanName, mergeVisibleVariableShapes(v, existing));
					continue;
				}
				long syntheticStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
				boolean existingSyntheticReadChain = isSyntheticReadChainOnly(existing);
				boolean newSyntheticReadChain = isSyntheticReadChainOnly(v);
				if (DEBUG_PERF) {
					syntheticCheckCount += 2;
					syntheticCheckTime += System.currentTimeMillis() - syntheticStart;
				}
				if (existingSyntheticReadChain && !newSyntheticReadChain) {
					syntheticExistingWins++;
					result.put(v.cleanName, v);
					continue;
				}
				if (!existingSyntheticReadChain && newSyntheticReadChain) {
					syntheticNewSkipped++;
					continue;
				}
				if ("normal".equals(contextType)
						&& existing.varKey.startsWith("MAIN:")
						&& !v.varKey.startsWith("MAIN:")
						&& !v.varKey.startsWith("self.")) {
					result.put(v.cleanName, v);
					continue;
				}
				if ("MAIN".equals(contextType)
						&& !existing.varKey.startsWith("MAIN:")
						&& v.varKey.startsWith("MAIN:")) {
					result.put(v.cleanName, v);
					continue;
				}
				// Если в result уже $self.var, а новый — простой $var (без self.) — заменяем
				if (existing.varKey.startsWith("self.") && !v.varKey.startsWith("self.")) {
					result.put(v.cleanName, v);
				}
			} else {
				result.put(v.cleanName, v);
			}
		}

		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] filterByContext: "
					+ (System.currentTimeMillis() - filterStart) + "ms"
					+ " context=" + contextType
					+ " input=" + variables.size()
					+ " output=" + result.size()
					+ " duplicates=" + duplicateCount
					+ " syntheticChecks=" + syntheticCheckCount
					+ " syntheticCheckTime=" + syntheticCheckTime + "ms"
					+ " syntheticExistingWins=" + syntheticExistingWins
					+ " syntheticNewSkipped=" + syntheticNewSkipped
					+ " hasLocals=" + hasLocals
					+ " owner=" + cursorOwnerClass);
		}

		return result;
	}

	private static boolean isSyntheticReadChainOnly(@NotNull VisibleVariable variable) {
		if (variable.syntheticReadChainOnly) return true;
		if (!variable.isAdditive) return false;
		P3VariableFileIndex.VariableRecord info = new P3VariableFileIndex.VariableRecord(
				variable.offset, variable.className, variable.ownerClass, null,
				variable.methodName, variable.targetClassName, extractVarPrefix(variable.varKey), variable.isLocal,
				variable.columns, variable.columnShape, variable.sourceVarKey, variable.hashKeys, variable.hashSourceVars,
				variable.isAdditive, variable.receiverVarKey);
		return P3VariableEffectiveShape.isSyntheticReadChainAdditive(info);
	}

	private static boolean hasOnlySyntheticReadChainHashKeys(@Nullable Map<String, P3HashEntry> hashKeys) {
		if (hashKeys == null || hashKeys.isEmpty()) return false;
		for (P3HashEntry entry : hashKeys.values()) {
			if (entry == null
					|| !entry.syntheticReadChain
					|| P3VariableParser.isDeletedHashEntry(entry)
					|| entry.sourceVarKey != null
					|| entry.methodName != null
					|| entry.targetClassName != null
					|| entry.receiverVarKey != null) {
				return false;
			}
		}
		return true;
	}

	private static boolean computeSyntheticReadChainOnly(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String sourceVarKey,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable Map<String, P3HashEntry> hashKeys,
			@Nullable List<String> hashSourceVars,
			boolean isAdditive,
			@Nullable String receiverVarKey
	) {
		if (!isAdditive) return false;
		if (columns != null) return false;
		if (sourceVarKey != null) return false;
		if (hashSourceVars != null && !hashSourceVars.isEmpty()) return false;
		if (methodName != null || targetClassName != null || receiverVarKey != null) return false;
		if (hashKeys == null || hashKeys.isEmpty()) return P3VariableFileIndex.UNKNOWN_TYPE.equals(className);
		for (P3HashEntry entry : hashKeys.values()) {
			if (entry == null || !entry.syntheticReadChain) return false;
		}
		return P3VariableFileIndex.UNKNOWN_TYPE.equals(className);
	}

	/**
	 * ЕДИНСТВЕННАЯ ТОЧКА ВХОДА для поиска переменной по varKey.
	 * Используется везде: автокомплит, навигация, определение типа, ключи хеша.
	 *
	 * Логика: getVisibleVariables() → filterByContext() → поиск по cleanName.
	 * Параметры метода уже включены в getVisibleVariables() (шаг 3).
	 *
	 * Для поиска только в текущем файле — передавать visibleFiles = [currentFile].
	 */
	public @Nullable VisibleVariable findVariable(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		String prefix = extractVarPrefix(varKey);
		String pureVarName = extractPureVarName(varKey);

		List<VisibleVariable> allVisible = getVisibleVariables(visibleFiles, currentFile, currentOffset);
		return findVariableInVisibleVariables(varKey, prefix, pureVarName, allVisible, currentFile, currentOffset);
	}

	private @Nullable VisibleVariable findVariableInVisibleVariables(
			@NotNull String varKey,
			@Nullable String prefix,
			@NotNull String pureVarName,
			@NotNull List<VisibleVariable> allVisible,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		CursorContext ctx = buildCursorContext(currentFile, currentOffset);
		String contextType;
		if ("MAIN:".equals(prefix)) contextType = "MAIN";
		else if ("self.".equals(prefix)) contextType = "self";
		else if ("BASE:".equals(prefix)) contextType = "BASE";
		else contextType = "normal";

		Set<String> hierarchyForFilter = ctx.classHierarchy;
		if ("BASE".equals(contextType) && ctx.ownerClass != null) {
			hierarchyForFilter = buildBaseOnlyHierarchy(ctx.ownerClass);
		}

		Set<String> methodParamsSet = (ctx.method != null && ctx.text != null)
				? getMethodParams(ctx.method, ctx.text) : null;
		Map<String, VisibleVariable> filtered = filterByContext(allVisible, contextType, ctx.ownerClass,
				hierarchyForFilter, ctx.hasLocals, methodParamsSet, currentFile);

		return filtered.get(pureVarName);
	}

	/**
	 * Находит offset параметра в сигнатуре метода.
	 */
	private int findParamOffsetInMethod(@NotNull String paramName,
										@NotNull Parser3ClassUtils.MethodBoundary method, @NotNull String text) {
		int bracketStart = text.indexOf('[', method.start);
		if (bracketStart < 0) return method.start;
		int bracketEnd = text.indexOf(']', bracketStart);
		if (bracketEnd < 0) return method.start;
		int pos = text.indexOf(paramName, bracketStart + 1);
		return (pos >= 0 && pos < bracketEnd) ? pos : method.start;
	}

	/**
	 * Результат поиска определения переменной.
	 */
	public static final class VariableDefinitionLocation {
		public enum Kind {
			VARIABLE,
			METHOD
		}

		public final @NotNull VirtualFile file;
		public final int offset;
		public final @NotNull Kind kind;
		public final @Nullable P3MethodDeclaration methodDeclaration;
		public final @Nullable String methodName;

		public VariableDefinitionLocation(@NotNull VirtualFile file, int offset) {
			this(file, offset, Kind.VARIABLE, null, null);
		}

		private VariableDefinitionLocation(
				@NotNull VirtualFile file,
				int offset,
				@NotNull Kind kind,
				@Nullable P3MethodDeclaration methodDeclaration,
				@Nullable String methodName
		) {
			this.file = file;
			this.offset = offset;
			this.kind = kind;
			this.methodDeclaration = methodDeclaration;
			this.methodName = methodName;
		}

		public static @NotNull VariableDefinitionLocation variable(@NotNull VirtualFile file, int offset) {
			return new VariableDefinitionLocation(file, offset);
		}

		public static @NotNull VariableDefinitionLocation method(@NotNull P3MethodDeclaration method) {
			return new VariableDefinitionLocation(
					method.getFile(),
					method.getOffset(),
					Kind.METHOD,
					method,
					method.getName()
			);
		}
	}

	/**
	 * Находит место определения переменной через общий resolver.
	 */
	public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		if (result == null || !result.hasNavigationTarget || result.navigationFile == null) {
			return null;
		}

		P3MethodDeclaration getter = findGetterDefinitionForResolvedLocation(
				varKey,
				currentFile,
				currentOffset,
				result.navigationFile,
				result.navigationOffset
		);
		if (getter != null) {
			return VariableDefinitionLocation.method(getter);
		}
		return VariableDefinitionLocation.variable(result.navigationFile, result.navigationOffset);
	}

	/**
	 * Находит определение переменной через тот же scope, который использует completion.
	 *
	 * Для навигации важно передавать не только список файлов, но и готовый
	 * P3ScopeContext: внутри него уже посчитаны variableSearchFiles,
	 * positional use-offsets и правила @autouse. Иначе Go To Declaration может
	 * уйти по другой ветке видимости, чем popup автокомплита.
	 */
	public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(
			@NotNull String varKey,
			@NotNull P3ScopeContext scopeContext
	) {
		return findVariableDefinitionLocation(varKey, scopeContext, scopeContext.getCursorOffset());
	}

	/**
	 * Находит определение переменной через scope автокомплита, но с отдельным
	 * lookup-offset для позиционного выбора source.
	 *
	 * Это нужно для Go To Declaration по `$var`: область видимости берётся из
	 * позиции токена, а отсечение текущего присваивания должно работать от
	 * offset символа `$`, который хранится в индексе.
	 */
	public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(
			@NotNull String varKey,
			@NotNull P3ScopeContext scopeContext,
			int lookupOffset
	) {
		return withResolveRequestCache(() -> {
			cacheScopeContextForRequest(scopeContext, lookupOffset);
			return findVariableDefinitionLocation(
					varKey,
					scopeContext.getVariableSearchFiles(),
					scopeContext.getCurrentFile(),
					lookupOffset);
		});
	}

	private @Nullable P3MethodDeclaration findGetterDefinitionForResolvedLocation(
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull VirtualFile resolvedFile,
			int resolvedOffset
	) {
		String propertyName = extractPureVarName(varKey);
		if (propertyName.isEmpty() || propertyName.contains(".")) return null;

		CursorContext ctx = buildCursorContext(currentFile, currentOffset);
		String prefix = extractVarPrefix(varKey);
		java.util.Set<String> ownerCandidates;
		if ("BASE:".equals(prefix)) {
			ownerCandidates = ctx.ownerClass != null
					? buildBaseOnlyHierarchy(ctx.ownerClass)
					: java.util.Collections.emptySet();
		} else if ("MAIN:".equals(prefix)) {
			ownerCandidates = java.util.Collections.singleton(null);
		} else if (ctx.ownerClass != null) {
			ownerCandidates = buildClassHierarchy(ctx.ownerClass);
		} else {
			ownerCandidates = java.util.Collections.singleton(null);
		}
		if (ownerCandidates.isEmpty() && ctx.ownerClass != null) return null;

		List<VirtualFile> classFiles = getVisibleFilesForClassMembers(currentFile, currentOffset);
		P3MethodDeclaration getter = findGetterInOwners(propertyName, ownerCandidates, classFiles);
		if (getter == null) return null;
		return getter.getFile().equals(resolvedFile) && getter.getOffset() == resolvedOffset
				? getter
				: null;
	}

	public @Nullable String findVariableClassInFiles(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				)
		);
		return result != null ? result.currentShape.className : null;
	}

	public @NotNull VariableCompletionInfo analyzeVariableCompletion(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return withResolveRequestCache(() -> {
			P3ResolverContext context = new P3ResolverContext(
					project,
					currentFile,
					currentOffset,
					visibleFiles,
					P3ResolverContext.Mode.COMPLETION,
					P3ResolverContext.LookupMode.READ,
					false
			);
			return analyzeVariableCompletion(variable, context);
		});
	}

	public @NotNull VariableCompletionInfo analyzeVariableCompletion(
			@NotNull VisibleVariable variable,
			@NotNull P3ResolverContext context
	) {
		context.rememberKnownRootVariable(variable);
		P3ResolveResult fallbackResult = null;
		String fallbackChain = variable.varKey;
		for (String chain : completionResolveChainsForVisibleVariable(variable)) {
			P3ResolveResult result = resolveChainResult(chain, context);
			if (result == null) {
				continue;
			}
			if (hasConcreteRootCompletionShape(result)) {
				return variableCompletionInfoFromResolveResult(
						chain,
						result,
						context.currentFile,
						context.offset
				);
			}
			if (fallbackResult == null) {
				fallbackResult = result;
				fallbackChain = chain;
			}
		}
		if (fallbackResult != null) {
			return variableCompletionInfoFromResolveResult(
					fallbackChain,
					fallbackResult,
					context.currentFile,
					context.offset
			);
		}
		P3ResolvedShape shape = new P3ResolvedShape(
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null
		);
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				variable.file,
				variable.offset,
				variable.varKey,
				false
		);
		P3ResolvedElement resolvedElement = new P3ResolvedElement(
				variable.cleanName,
				P3ResolvedElement.Kind.VARIABLE,
				shape,
				P3ValueId.variable(variable.varKey, variable.file, variable.offset, variable.ownerClass, null),
				provenance,
				null
		);
		return new VariableCompletionInfo(
				variable,
				null,
				null,
				null,
				false,
				resolvedElement
		);
	}

	private static @NotNull List<String> completionResolveChainsForVisibleVariable(@NotNull VisibleVariable variable) {
		ArrayList<String> result = new ArrayList<>();
		result.add(variable.varKey);
		if (!variable.varKey.equals(variable.cleanName)) {
			return result;
		}
		if (variable.isMethodParam || variable.isLocal) {
			return result;
		}
		if (variable.ownerClass == null) {
			result.add("MAIN:" + variable.cleanName);
		} else {
			result.add("self." + variable.cleanName);
		}
		return result;
	}

	private static boolean hasConcreteRootCompletionShape(@NotNull P3ResolveResult result) {
		P3ResolvedShape shape = result.currentShape;
		if (shape.hashKeys != null && !shape.hashKeys.isEmpty()) return true;
		if (shape.columns != null && !shape.columns.isEmpty()) return true;
		return "date".equals(shape.className) || hasObjectCompletionShape(shape);
	}

	public @Nullable VariableCompletionInfo resolveEffectiveVariable(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return withResolveRequestCache(() -> resolveEffectiveVariableInternal(
				varKey,
				visibleFiles,
				currentFile,
				currentOffset,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		));
	}

	private @Nullable VariableCompletionInfo resolveEffectiveVariableInternal(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ,
						false
				).withResolutionState(visitedValues, resolvingVarKeys)
		);
		return result != null
				? variableCompletionInfoFromResolveResult(varKey, result, currentFile, currentOffset)
				: null;
	}

	private @Nullable VariableCompletionInfo resolveRootVariableCompletionInfoInternal(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys,
			boolean rootCompletionShapeFastPath,
			boolean callCompletionItemsFastPath
	) {
		String resolveKey = currentFile.getPath() + "|" + currentOffset + "|" + varKey;
		if (!resolvingVarKeys.add(resolveKey)) {
			if (DEBUG_ALWAYS) {
				System.out.println("[P3VarIndex.resolveEffectiveVariable] цикл резолва остановлен: " + resolveKey);
			}
			return null;
		}

		VisibleVariable variable = findRawVisibleVariable(varKey, visibleFiles, currentFile, currentOffset);
		boolean canPreferGetter = variable == null || shouldPreferGetterProperty(variable);
		VariableCompletionInfo getterInfo = canPreferGetter
				? findGetterPropertyCompletionInfo(
						varKey,
						currentFile,
						currentOffset,
						visitedValues,
						resolvingVarKeys,
						rootCompletionShapeFastPath
				)
				: null;
		if (getterInfo != null) {
			resolvingVarKeys.remove(resolveKey);
			return getterInfo;
		}
		if (variable == null) {
			resolvingVarKeys.remove(resolveKey);
			return getterInfo;
		}
		if (rootCompletionShapeFastPath && shouldUseFastRootCompletionInfo(variable, visibleFiles, currentFile, currentOffset)) {
			resolvingVarKeys.remove(resolveKey);
			return fastRootCompletionInfoFromKnownVariable(variable);
		}
		if (rootCompletionShapeFastPath
				&& variable.needsTypeResolve()
				&& variable.methodName != null
				&& callCompletionItemsFastPath) {
			VariableCompletionInfo resolvedInfo = analyzeResolvedVariableInternal(
					variable,
					visibleFiles,
					currentFile,
					currentOffset,
					visitedValues,
					resolvingVarKeys
			);
			P3ResolvedShape resolvedShape = resolvedInfo != null
					? new P3ResolvedShape(
							resolvedInfo.variable.className,
							resolvedInfo.columns,
							resolvedInfo.columnShape,
							resolvedInfo.hashKeys
					)
					: null;
			if (resolvedInfo != null && hasConcreteRootCompletionShape(resolvedShape)) {
				resolvingVarKeys.remove(resolveKey);
				return resolvedInfo;
			}
		}
		if (callCompletionItemsFastPath && shouldUseCurrentForeachRootHashKeysForCallCompletion(variable, currentFile)) {
			resolvingVarKeys.remove(resolveKey);
			return fastRootCompletionInfoFromKnownVariable(variable);
		}
		try {
			return analyzeResolvedVariableInternal(
					variable,
					visibleFiles,
					currentFile,
					currentOffset,
					visitedValues,
					resolvingVarKeys
			);
		} finally {
			resolvingVarKeys.remove(resolveKey);
		}
	}

	private static @NotNull VariableCompletionInfo variableCompletionInfoFromResolveResult(
			@NotNull String varKey,
			@NotNull P3ResolveResult result,
			@NotNull VirtualFile fallbackFile,
			int fallbackOffset
	) {
		P3ResolvedShape shape = result.currentShape;
		VirtualFile file = result.hasNavigationTarget && result.navigationFile != null
				? result.navigationFile
				: result.currentOccurrence != null && result.currentOccurrence.provenance.file != null
				? result.currentOccurrence.provenance.file
				: result.provenance.file != null
				? result.provenance.file
				: fallbackFile;
		int offset = result.hasNavigationTarget && result.navigationOffset >= 0
				? result.navigationOffset
				: result.currentOccurrence != null
				? result.currentOccurrence.offset
				: result.provenance.offset >= 0
				? result.provenance.offset
				: fallbackOffset;
		String className = shape.className;
		Map<String, P3HashEntry> hashKeys = shape.hashKeys;
		boolean hashWithKeys = hashKeys != null && !hashKeys.isEmpty();
		if (hashWithKeys && (className == null
				|| className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className))) {
			className = "hash";
		}
		P3VariableOccurrence occurrence = result.currentOccurrence;
		VisibleVariable variable = new VisibleVariable(
				varKey,
				extractPureVarName(varKey),
				className != null ? className : P3VariableFileIndex.UNKNOWN_TYPE,
				occurrence != null ? occurrence.ownerClass : null,
				file,
				offset,
				shape.columns,
				shape.columnShape,
				shape.sourceVarKey,
				shape.methodName,
				shape.targetClassName,
				hashKeys,
				shape.hashSourceVars,
				occurrence != null && occurrence.isAdditiveShape(),
				occurrence != null && occurrence.local,
				shape.receiverVarKey
		);
		boolean tableWithColumns = shape.columns != null && !shape.columns.isEmpty();
		boolean dateWithFields = "date".equals(variable.className);
		P3ResolvedElement resolvedElement = new P3ResolvedElement(
				extractPureVarName(varKey),
				P3ResolvedElement.Kind.VARIABLE,
				new P3ResolvedShape(variable.className, shape.columns, shape.columnShape, hashWithKeys ? hashKeys : null),
				result.currentValue.valueId,
				result.provenance,
				null
		);
		return new VariableCompletionInfo(
				variable,
				shape.columns,
				shape.columnShape,
				hashWithKeys ? hashKeys : null,
				tableWithColumns || hashWithKeys || dateWithFields,
				resolvedElement
		);
	}

	private boolean shouldPreferGetterProperty(@Nullable VisibleVariable variable) {
		if (variable == null) return true;
		if (isSyntheticReadChainOnly(variable)) return true;
		if (variable.isMethodParam || variable.isLocal) return false;
		return variable.isAdditive || isTrivialUnknownVariable(variable);
	}

	private @Nullable VariableCompletionInfo findGetterPropertyCompletionInfo(
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys,
			boolean rootCompletionShapeFastPath
	) {
		String propertyName = extractPureVarName(varKey);
		if (propertyName.isEmpty() || propertyName.contains(".")) return null;

		CursorContext ctx = buildCursorContext(currentFile, currentOffset);
		String prefix = extractVarPrefix(varKey);
		java.util.Set<String> ownerCandidates;
		if ("BASE:".equals(prefix)) {
			ownerCandidates = ctx.ownerClass != null
					? buildBaseOnlyHierarchy(ctx.ownerClass)
					: java.util.Collections.emptySet();
		} else if ("MAIN:".equals(prefix)) {
			ownerCandidates = java.util.Collections.singleton(null);
		} else if (ctx.ownerClass != null) {
			ownerCandidates = buildClassHierarchy(ctx.ownerClass);
		} else {
			ownerCandidates = java.util.Collections.singleton(null);
		}
		if (ownerCandidates.isEmpty() && ctx.ownerClass != null) return null;

		List<VirtualFile> classFiles = getVisibleFilesForClassMembers(currentFile, currentOffset);
		P3MethodDeclaration getter = findGetterInOwners(propertyName, ownerCandidates, classFiles);
		if (getter == null) return null;

		P3MethodDocTypeResolver resolver = P3MethodDocTypeResolver.getInstance(project);
		P3ResolvedMethodResult methodResult = resolver.getMethodResolveResult(getter.getName(), getter.getOwnerClass(), classFiles);
		P3ResolvedShape resolved = methodResult != null ? methodResult.valueRef.shape : null;
		VisibleVariable getterVariable = new VisibleVariable(
				varKey,
				propertyName,
				resolved != null ? resolved.className : P3VariableFileIndex.UNKNOWN_TYPE,
				getter.getOwnerClass(),
				getter.getFile(),
				getter.getOffset(),
				resolved != null ? resolved.columns : null,
				resolved != null ? resolved.columnShape : null,
				resolved != null ? resolved.sourceVarKey : null,
				resolved != null ? resolved.methodName : null,
				resolved != null ? resolved.targetClassName : null,
				resolved != null ? attachHashEntryFiles(resolved.hashKeys, getter.getFile()) : null,
				resolved != null ? resolved.hashSourceVars : null,
				false,
				resolved != null ? resolved.receiverVarKey : null
		);
		if (rootCompletionShapeFastPath && hasConcreteRootCompletionShape(resolved)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] getterRootShapeFastResult varKey=" + varKey
						+ " getter=" + getter.getName()
						+ " class=" + resolved.className
						+ " columns=" + (resolved.columns != null ? resolved.columns.size() : 0)
						+ " hashKeys=" + (resolved.hashKeys != null ? resolved.hashKeys.size() : 0));
			}
			Map<String, P3HashEntry> hashKeys = resolved.hashKeys != null && !resolved.hashKeys.isEmpty()
					? attachHashEntryFiles(resolved.hashKeys, getter.getFile())
					: null;
			boolean tableWithColumns = resolved.columns != null && !resolved.columns.isEmpty();
			boolean hashWithKeys = hashKeys != null && !hashKeys.isEmpty();
			boolean dateWithFields = "date".equals(getterVariable.className);
			return new VariableCompletionInfo(
					getterVariable,
					resolved.columns,
					resolved.columnShape,
					hashKeys,
					tableWithColumns || hashWithKeys || dateWithFields
			);
		}
		return analyzeResolvedVariableInternal(
				getterVariable,
				classFiles,
				getter.getFile(),
				Math.max(0, getter.getOffset() + 1),
				visitedValues,
				resolvingVarKeys
		);
	}

	private static boolean hasConcreteRootCompletionShape(@Nullable P3ResolvedShape shape) {
		if (shape == null) return false;
		if (shape.hashKeys != null && !shape.hashKeys.isEmpty()) return true;
		if (shape.columns != null && !shape.columns.isEmpty()) return true;
		return Parser3BuiltinMethods.isBuiltinClass(shape.className);
	}

	private @Nullable P3MethodDeclaration findGetterInOwners(
			@NotNull String propertyName,
			@NotNull java.util.Set<String> ownerCandidates,
			@NotNull List<VirtualFile> classFiles
	) {
		List<P3MethodDeclaration> methods = P3MethodIndex.getInstance(project).findInFiles(propertyName, classFiles);
		for (String ownerClass : ownerCandidates) {
			P3MethodDeclaration fallback = null;
			for (P3MethodDeclaration method : methods) {
				if (!method.isGetter()) continue;
				if (!Objects.equals(ownerClass, method.getOwnerClass())) continue;
				fallback = method;
				if (classFiles.contains(method.getFile())) {
					return method;
				}
			}
			if (fallback != null) return fallback;
		}
		return null;
	}

	private @Nullable VisibleVariable findRawVisibleVariable(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		VisibleVariable fast = findVariableInCurrentFileRaw(varKey, currentFile, currentOffset);
		boolean fastAdditiveSource = fast != null
				&& (fast.isAdditive || isCurrentFileAdditiveOccurrence(fast, currentFile, currentOffset));
		if (fast != null && !fastAdditiveSource && !isTrivialUnknownVariable(fast)) {
			return fast;
		}

		VisibleVariable snapshot = findVariable(varKey, visibleFiles, currentFile, currentOffset);
		if (snapshot != null
				&& !snapshot.file.equals(currentFile)
				&& !isTrivialUnknownVariable(snapshot)) {
			if (fast != null && fastAdditiveSource) {
				if (shouldKeepCurrentAdditiveSource(fast, fastAdditiveSource, snapshot, currentFile)) {
					return mergeVisibleVariableShapes(fast, snapshot);
				}
				return mergeVisibleVariableShapes(snapshot, fast);
			}
			if (fast == null || isTrivialUnknownVariable(fast)) {
				return snapshot;
			}
		}

		VisibleVariable indexed = findVariableByIndexQuery(varKey, visibleFiles, currentFile, currentOffset);
		if (indexed != null && fast != null && fastAdditiveSource) {
			if (shouldKeepCurrentAdditiveSource(fast, fastAdditiveSource, indexed, currentFile)) {
				return mergeVisibleVariableShapes(fast, indexed);
			}
			return mergeVisibleVariableShapes(indexed, fast);
		}
		if (indexed != null && !indexed.isAdditive) {
			return indexed;
		}

		return snapshot;
	}

	private boolean isCurrentFileAdditiveOccurrence(
			@NotNull VisibleVariable variable,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		if (!variable.file.equals(currentFile)) {
			return false;
		}
		CursorContext cursorContext = buildCursorContext(currentFile, currentOffset);
		for (P3VariableOccurrence occurrence : parseCurrentFileOccurrences(cursorContext, currentFile, currentOffset)) {
			if (occurrence.offset == variable.offset && occurrence.varKey.equals(variable.varKey)) {
				return occurrence.isAdditiveShape();
			}
		}
		return false;
	}

	private static boolean shouldKeepCurrentAdditiveSource(
			@NotNull VisibleVariable current,
			boolean currentAdditiveSource,
			@NotNull VisibleVariable external,
			@NotNull VirtualFile currentFile
	) {
		return current.file.equals(currentFile)
				&& !external.file.equals(currentFile)
				&& currentAdditiveSource
				&& current.varKey.startsWith("MAIN:")
				&& external.isAdditive
				&& (isSyntheticReadChainOnly(external)
				|| (external.sourceVarKey == null
				&& external.columns == null
				&& external.hashKeys != null
				&& !external.hashKeys.isEmpty()));
	}

	private static @NotNull VisibleVariable mergeVisibleVariableShapes(
			@NotNull VisibleVariable base,
			@NotNull VisibleVariable overlay
	) {
		Map<String, P3HashEntry> mergedHashKeys = mergeHashEntryMaps(base.hashKeys, overlay.hashKeys);
		List<String> mergedHashSourceVars = mergeHashSourceVars(base.hashSourceVars, overlay.hashSourceVars);
		List<String> mergedColumns = overlay.columns != null ? overlay.columns : base.columns;
		String mergedColumnShape = overlay.columns != null ? overlay.columnShape : base.columnShape;
		String mergedClassName = !P3VariableFileIndex.UNKNOWN_TYPE.equals(base.className) && !base.className.isEmpty()
				? base.className
				: overlay.className;
		return new VisibleVariable(
				base.varKey,
				base.cleanName,
				mergedClassName,
				base.ownerClass,
				base.file,
				base.offset,
				mergedColumns,
				mergedColumnShape,
				overlay.sourceVarKey != null ? overlay.sourceVarKey : base.sourceVarKey,
				base.methodName != null ? base.methodName : overlay.methodName,
				base.targetClassName != null ? base.targetClassName : overlay.targetClassName,
				mergedHashKeys,
				mergedHashSourceVars,
				false,
				base.isLocal,
				false,
				base.receiverVarKey != null ? base.receiverVarKey : overlay.receiverVarKey,
				base.syntheticReadChainOnly
		);
	}

	private static @Nullable VisibleVariable mergeSameFileEquivalentAliasShape(
			@Nullable VisibleVariable existing,
			@NotNull VisibleVariable candidate
	) {
		if (existing == null) return null;
		if (!existing.file.equals(candidate.file)) return null;
		if (existing.varKey.equals(candidate.varKey)) return null;
		if (!existing.cleanName.equals(candidate.cleanName)) return null;
		if (!Objects.equals(existing.ownerClass, candidate.ownerClass)) return null;

		if (candidate.isAdditive && !existing.isAdditive) {
			return candidate.offset > existing.offset
					? mergeVisibleVariableShapes(existing, candidate)
					: existing;
		}
		if (existing.isAdditive && !candidate.isAdditive) {
			return existing.offset > candidate.offset
					? mergeVisibleVariableShapes(candidate, existing)
					: candidate;
		}
		if (candidate.isAdditive && existing.isAdditive) {
			return mergeAdditiveAliasShapes(existing, candidate);
		}
		return null;
	}

	private static @NotNull VisibleVariable mergeAdditiveAliasShapes(
			@NotNull VisibleVariable left,
			@NotNull VisibleVariable right
	) {
		VisibleVariable rootReadOnlyWinner = preferRootOnlySyntheticAliasSource(left, right);
		if (rootReadOnlyWinner != null) {
			return rootReadOnlyWinner;
		}
		VisibleVariable older = left.offset <= right.offset ? left : right;
		VisibleVariable newer = left.offset <= right.offset ? right : left;
		Map<String, P3HashEntry> mergedHashKeys = mergeHashEntryMaps(older.hashKeys, newer.hashKeys);
		List<String> mergedHashSourceVars = mergeHashSourceVars(older.hashSourceVars, newer.hashSourceVars);
		String mergedClassName = preferExistingClassNameForAdditive(older, newer.className, true);
		return new VisibleVariable(
				newer.varKey,
				newer.cleanName,
				mergedClassName,
				newer.ownerClass,
				newer.file,
				newer.offset,
				newer.columns != null ? newer.columns : older.columns,
				newer.columns != null ? newer.columnShape : older.columnShape,
				newer.sourceVarKey != null ? newer.sourceVarKey : older.sourceVarKey,
				newer.methodName != null ? newer.methodName : older.methodName,
				newer.targetClassName != null ? newer.targetClassName : older.targetClassName,
				mergedHashKeys,
				mergedHashSourceVars,
				true,
				newer.isLocal,
				false,
				newer.receiverVarKey != null ? newer.receiverVarKey : older.receiverVarKey,
				newer.syntheticReadChainOnly
		);
	}

	private static @Nullable VisibleVariable preferRootOnlySyntheticAliasSource(
			@NotNull VisibleVariable left,
			@NotNull VisibleVariable right
	) {
		if (!isRootOnlySyntheticReadVariable(left) || !isRootOnlySyntheticReadVariable(right)) {
			return null;
		}
		boolean leftPrefixed = hasExplicitRootPrefix(left.varKey);
		boolean rightPrefixed = hasExplicitRootPrefix(right.varKey);
		if (leftPrefixed && !rightPrefixed) return left;
		if (!leftPrefixed && rightPrefixed) return right;
		return left.offset <= right.offset ? left : right;
	}

	private static boolean isRootOnlySyntheticReadVariable(@NotNull VisibleVariable variable) {
		return variable.syntheticReadChainOnly
				&& (variable.sourceVarKey == null || variable.sourceVarKey.isEmpty())
				&& (variable.hashKeys == null || variable.hashKeys.isEmpty())
				&& (variable.hashSourceVars == null || variable.hashSourceVars.isEmpty())
				&& (variable.columns == null || variable.columns.isEmpty());
	}

	private static boolean hasExplicitRootPrefix(@NotNull String varKey) {
		return varKey.startsWith("MAIN:") || varKey.startsWith("self.") || varKey.startsWith("BASE:");
	}

	private @Nullable VisibleVariable findVariableInCurrentFileRaw(
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		String prefix = extractVarPrefix(varKey);
		String pureVarName = extractPureVarName(varKey);
		List<VisibleVariable> currentVisible = getVisibleVariables(new P3VariableScopeContext(
				project,
				currentFile,
				currentOffset,
				java.util.Collections.singletonList(currentFile),
				java.util.Collections.emptyMap(),
				java.util.Collections.emptyMap()
		));
		return findVariableInVisibleVariables(varKey, prefix, pureVarName, currentVisible, currentFile, currentOffset);
	}

	private static boolean isTrivialUnknownVariable(@NotNull VisibleVariable variable) {
		return P3VariableFileIndex.UNKNOWN_TYPE.equals(variable.className)
				&& (variable.sourceVarKey == null || variable.sourceVarKey.isEmpty())
				&& (variable.hashKeys == null || variable.hashKeys.isEmpty())
				&& (variable.columns == null || variable.columns.isEmpty());
	}

	private @NotNull VariableCompletionInfo analyzeResolvedVariable(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return analyzeResolvedVariableInternal(
				variable,
				visibleFiles,
				currentFile,
				currentOffset,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		);
	}

	private @NotNull VariableCompletionInfo analyzeResolvedVariableInternal(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		VisibleVariable resolved = variable;
		if (resolved.needsTypeResolve()) {
			resolved = resolveMethodCallVariableInternal(
					resolved,
					visibleFiles,
					currentFile,
					currentOffset,
					visitedValues,
					resolvingVarKeys
			);
		}
		if (P3VariableFileIndex.UNKNOWN_TYPE.equals(resolved.className)
				&& resolved.sourceVarKey != null
				&& !resolved.sourceVarKey.isEmpty()) {
			resolved = resolveSourceVariableInternal(
					resolved,
					visibleFiles,
					currentFile,
					currentOffset,
					5,
					visitedValues,
					resolvingVarKeys
			);
		}

		List<String> columns = resolved.columns;
		if ("table".equals(resolved.className)
				&& resolved.sourceVarKey != null
				&& !resolved.sourceVarKey.isEmpty()) {
			String sourceVarKey = P3VariableEffectiveShape.decodeHashSourceVarKey(resolved.sourceVarKey);
			int sourceLookupOffset = P3VariableEffectiveShape.decodeHashSourceLookupOffset(resolved.sourceVarKey, currentOffset);
			List<String> sourceColumns = resolveColumnsForChain(
					sourceVarKey,
					visibleFiles,
					currentFile,
					sourceLookupOffset);
			if (sourceColumns != null && !sourceColumns.isEmpty()) {
				columns = sourceColumns;
			}
		}
		Map<String, P3HashEntry> hashKeys = resolved.hashKeys;
		boolean hashWithKeys = false;
		if ("hash".equals(resolved.className) || "array".equals(resolved.className)) {
			hashKeys = resolveAllHashKeys(resolved, visibleFiles, currentFile, currentOffset);
			hashWithKeys = hashKeys != null && !hashKeys.isEmpty();
		}

		if (!hashWithKeys && hashKeys != null && !hashKeys.isEmpty()) {
			hashWithKeys = true;
		}

		if (!hashWithKeys
				&& P3VariableFileIndex.UNKNOWN_TYPE.equals(resolved.className)
				&& resolved.sourceRef.isPlainChain()
				&& resolved.sourceRef.expressionOrLegacy().contains(".")
				&& !resolved.sourceRef.expressionOrLegacy().startsWith("self.")
				&& !resolved.sourceRef.expressionOrLegacy().startsWith("MAIN:")) {
			String sourceVarKey = resolved.sourceRef.expressionOrLegacy();
			int sourceLookupOffset = resolved.sourceRef.isSnapshot() && resolved.sourceRef.lookupOffset >= 0
					? resolved.sourceRef.lookupOffset
					: currentOffset;
			P3ResolveResult sourceResult = resolveSourceChainResultForHashKeys(
					sourceVarKey,
					visibleFiles,
					currentFile,
					sourceLookupOffset,
					visitedValues,
					resolvingVarKeys
			);
			hashKeys = sourceResult != null ? sourceResult.currentShape.hashKeys : null;
			hashWithKeys = hashKeys != null && !hashKeys.isEmpty();
		}

		if (hashWithKeys && isWildcardOnlyHashKeys(hashKeys, resolved)) {
			hashWithKeys = false;
		}
		if ("table".equals(resolved.className)) {
			columns = P3VariableEffectiveShape.applyColumnHashMutations(columns, hashKeys);
		}
		String columnShape = resolved.columnShape;

		VisibleVariable completionVariable = resolved;
		if (hashWithKeys && (completionVariable.className == null
				|| completionVariable.className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(completionVariable.className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(completionVariable.className))) {
			completionVariable = new VisibleVariable(
					completionVariable.varKey,
					completionVariable.cleanName,
					"hash",
					completionVariable.ownerClass,
					completionVariable.file,
					completionVariable.offset,
					completionVariable.columns,
					completionVariable.sourceVarKey,
					completionVariable.methodName,
					completionVariable.targetClassName,
					hashKeys != null ? hashKeys : completionVariable.hashKeys,
					completionVariable.hashSourceVars,
					completionVariable.isAdditive,
					completionVariable.receiverVarKey
			);
		}

		boolean tableWithColumns = columns != null && !columns.isEmpty();
		boolean dateWithFields = "date".equals(completionVariable.className);
		return new VariableCompletionInfo(completionVariable, columns, columnShape, hashWithKeys ? hashKeys : null, tableWithColumns || hashWithKeys || dateWithFields);
	}

	private static boolean isWildcardOnlyHashKeys(
			@Nullable Map<String, P3HashEntry> hashKeys,
			@NotNull VisibleVariable variable
	) {
		return hashKeys != null
				&& hashKeys.size() == 1
				&& hashKeys.containsKey("*")
				&& (variable.hashSourceVars == null || variable.hashSourceVars.isEmpty())
				&& (variable.sourceVarKey == null || variable.sourceVarKey.isEmpty());
	}

	public static @NotNull String decodeSourceVarKey(@NotNull String sourceVarKey) {
		return P3VariableEffectiveShape.decodeHashSourceVarKey(sourceVarKey);
	}

	public static int decodeSourceLookupOffset(@NotNull String sourceVarKey, int fallbackOffset) {
		return P3VariableEffectiveShape.decodeHashSourceLookupOffset(sourceVarKey, fallbackOffset);
	}

	public @NotNull P3ResolvedValue resolveValueRef(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return withResolveRequestCache(() -> resolveValueRefInternal(
				toResolvedValue(variable),
				visibleFiles,
				currentFile,
				currentOffset,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		));
	}

	private @NotNull P3ResolvedValue resolveValueRefInternal(
			@NotNull P3ResolvedValue value,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		String visitKey = currentFile.getPath() + "|" + currentOffset + "|" + value.className + "|" + value.sourceVarKey + "|" + value.methodName + "|"
				+ value.targetClassName + "|" + value.receiverVarKey;
		if (!visited.add(visitKey)) {
			return value;
		}

		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className)
				&& value.methodName != null) {
			String ownerClass = value.targetClassName;
			if ((ownerClass == null || ownerClass.isEmpty()) && value.receiverVarKey != null) {
				ownerClass = resolveReceiverClassName(
						value.receiverVarKey,
						visibleFiles,
						currentFile,
						currentOffset,
						visited,
						resolvingVarKeys
				);
			}
			if ((ownerClass == null || ownerClass.isEmpty()) && value.receiverVarKey == null) {
				ru.artlebedev.parser3.model.P3ClassDeclaration currentClass =
						P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, currentOffset);
				if (currentClass != null && currentClass.getName() != null && !"MAIN".equals(currentClass.getName())) {
					ownerClass = currentClass.getName();
				}
			}

			if (ownerClass != null || value.receiverVarKey == null) {
				P3ResolvedMethodResult methodResult = resolveMethodResultForOwner(
						value.methodName,
						ownerClass,
						visibleFiles,
						currentFile,
						currentOffset
				);
				P3ResolvedValue resolvedMethod = methodResult != null ? methodResult.valueRef.shape.toResolvedValue() : null;
				if (resolvedMethod != null) {
					return resolveValueRefInternal(
							resolvedMethod,
							visibleFiles,
							currentFile,
							currentOffset,
							visited,
							resolvingVarKeys
					);
				}
			}

			return value;
		}

		if (isUnknownClassName(value.className)
				&& value.sourceVarKey != null
				&& value.sourceRef.isSnapshot()) {
			String sourceVarKey = value.sourceRef.expressionOrLegacy();
			int sourceLookupOffset = value.sourceRef.lookupOffset >= 0
					? Math.min(value.sourceRef.lookupOffset, currentOffset)
					: currentOffset;
			P3ResolveResult sourceResult = resolveSourceChainResultForHashKeys(
					sourceVarKey,
					visibleFiles,
					currentFile,
					sourceLookupOffset,
					visited,
					resolvingVarKeys
			);
			P3ResolvedShape sourceShape = sourceResult != null ? sourceResult.currentShape : null;
			if (sourceShape != null) {
				P3HashEntry valueEntry = sourceShape.hashKeys != null
						? resolveHashEntry(sourceShape.hashKeys, "*")
						: null;
				if (valueEntry != null) {
					return P3ResolvedValue.of(
							valueEntry.className,
							valueEntry.columns,
							valueEntry.columnShape,
							valueEntry.sourceVarKey,
							valueEntry.nestedKeys,
							null,
							valueEntry.methodName,
							valueEntry.targetClassName,
							valueEntry.receiverVarKey
					);
				}
				if (sourceShape.hashKeys != null && !sourceShape.hashKeys.isEmpty()) {
					return P3ResolvedValue.of(
							sourceShape.className,
							sourceShape.columns,
							sourceShape.columnShape,
							null,
							sourceShape.hashKeys,
							null,
							sourceShape.methodName,
							sourceShape.targetClassName,
							sourceShape.receiverVarKey
					);
				}
				if ("hash".equals(sourceShape.className) || "array".equals(sourceShape.className)) {
					return P3ResolvedValue.of("hash", null, null, null, null, null, null, null);
				}
			}
			if (sourceVarKey.endsWith(".*")) {
				return P3ResolvedValue.of("hash", null, null, null, null, null, null, null);
			}
		}

		if (isUnknownClassName(value.className)
				&& value.sourceVarKey != null
				&& !value.sourceVarKey.isEmpty()) {
			String sourceVarKey = value.sourceRef.expressionOrLegacy();
			int sourceLookupOffset = value.sourceRef.isSnapshot() && value.sourceRef.lookupOffset >= 0
					? Math.min(value.sourceRef.lookupOffset, currentOffset)
					: currentOffset;
			P3ResolveResult sourceResult = resolveSourceChainResultForHashKeys(
					sourceVarKey,
					visibleFiles,
					currentFile,
					sourceLookupOffset,
					visited,
					resolvingVarKeys
			);
			P3ResolvedShape shape = sourceResult != null ? sourceResult.currentShape : null;
			if (shape != null && shape.className != null) {
				Map<String, P3HashEntry> hashKeys = ("hash".equals(shape.className) || "array".equals(shape.className))
						? shape.hashKeys
						: null;
				return P3ResolvedValue.of(shape.className, shape.columns, null, hashKeys, null, null, null, null);
			}
		}

		if (("hash".equals(value.className) || "array".equals(value.className))
				&& value.sourceVarKey != null
				&& !value.sourceVarKey.isEmpty()) {
			String sourceVarKey = value.sourceRef.expressionOrLegacy();
			int sourceLookupOffset = value.sourceRef.isSnapshot() && value.sourceRef.lookupOffset >= 0
					? Math.min(value.sourceRef.lookupOffset, currentOffset)
					: currentOffset;
			if (value.sourceRef.isSnapshot() && value.sourceRef.isOperationMarker() && sourceLookupOffset > 0) {
				sourceLookupOffset--;
			}
			Map<String, P3HashEntry> sourceKeys = null;
			if (value.sourceRef.isTableOperation()) {
				sourceKeys = resolveTableOperationKeys(
						sourceVarKey,
						visibleFiles,
						currentFile,
						sourceLookupOffset,
						5,
						visited,
						resolvingVarKeys
				);
			} else if (value.sourceRef.isHashOperation()) {
				sourceKeys = resolveHashOperationKeys(sourceVarKey, visibleFiles, currentFile, sourceLookupOffset, 5);
			}
			if (sourceKeys != null && !sourceKeys.isEmpty()) {
				Map<String, P3HashEntry> mergedSourceKeys = containsOnlyHashMutationMarkers(sourceKeys)
						? mergeHashEntryMaps(value.hashKeys, sourceKeys)
						: mergeHashEntryMaps(sourceKeys, value.hashKeys);
				return P3ResolvedValue.of(
						value.className,
						value.columns,
						null,
						mergedSourceKeys,
						null,
						value.methodName,
						value.targetClassName,
						value.receiverVarKey
				);
			}
		}

		return value;
	}

	private @Nullable String resolveReceiverClassName(
			@NotNull String receiverVarKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		String key = receiverVarKey + "|" + currentFile.getPath() + "|" + currentOffset;
		if (!resolvingVarKeys.add("receiver:" + key)) return null;
		try {
			P3ResolveResult result = resolveChainResult(
					receiverVarKey,
					new P3ResolverContext(
							project,
							currentFile,
							currentOffset,
							visibleFiles,
							P3ResolverContext.Mode.TYPE_INFERENCE,
							P3ResolverContext.LookupMode.READ,
							false
					).withResolutionState(visited, resolvingVarKeys)
			);
			String className = result != null ? result.currentShape.className : null;
			if (className == null || className.isEmpty()) {
				return null;
			}
			if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) return null;
			if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className)) return null;
			return className;
		} finally {
			resolvingVarKeys.remove("receiver:" + key);
		}
	}

	private static final class ExternalOccurrenceKey {
		final @NotNull VirtualFile file;
		final @NotNull String varKey;
		final int offset;

		ExternalOccurrenceKey(
				@NotNull VirtualFile file,
				@NotNull String varKey,
				int offset
		) {
			this.file = file;
			this.varKey = varKey;
			this.offset = offset;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) return true;
			if (!(object instanceof ExternalOccurrenceKey key)) return false;
			return offset == key.offset
					&& file.equals(key.file)
					&& varKey.equals(key.varKey);
		}

		@Override
		public int hashCode() {
			return Objects.hash(file, varKey, offset);
		}
	}

	private static final class FileListHashKey {
		final @NotNull List<VirtualFile> files;
		final @NotNull VirtualFile currentFile;

		FileListHashKey(
				@NotNull List<VirtualFile> files,
				@NotNull VirtualFile currentFile
		) {
			this.files = files;
			this.currentFile = currentFile;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof FileListHashKey)) return false;
			FileListHashKey key = (FileListHashKey) other;
			return files == key.files && currentFile.equals(key.currentFile);
		}

		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(files) + currentFile.hashCode();
		}
	}

	private static final class ChainResolveResultKey {
		final @NotNull String chain;
		final @NotNull VirtualFile currentFile;
		final int currentOffset;
		final @NotNull String mode;
		final @NotNull String lookupMode;
		final boolean completionItemsRequired;
		final boolean allowAutouseClassAwareRetry;
		final long projectRootStamp;
		final long currentFileStamp;
		final @NotNull String documentRootPath;
		final @NotNull String mainAutoPath;
		final @NotNull String methodCompletionMode;
		final @NotNull String ownerClass;
		final long sqlInjectionsHash;
		final long knownRootVariablesHash;
		final long visibleFilesHash;
		final long classFilesHash;

		ChainResolveResultKey(
				@NotNull String chain,
				@NotNull VirtualFile currentFile,
				int currentOffset,
				@NotNull String mode,
				@NotNull String lookupMode,
				boolean completionItemsRequired,
				boolean allowAutouseClassAwareRetry,
				long projectRootStamp,
				long currentFileStamp,
				@NotNull String documentRootPath,
				@NotNull String mainAutoPath,
				@NotNull String methodCompletionMode,
				@NotNull String ownerClass,
				long sqlInjectionsHash,
				long knownRootVariablesHash,
				long visibleFilesHash,
				long classFilesHash
		) {
			this.chain = chain;
			this.currentFile = currentFile;
			this.currentOffset = currentOffset;
			this.mode = mode;
			this.lookupMode = lookupMode;
			this.completionItemsRequired = completionItemsRequired;
			this.allowAutouseClassAwareRetry = allowAutouseClassAwareRetry;
			this.projectRootStamp = projectRootStamp;
			this.currentFileStamp = currentFileStamp;
			this.documentRootPath = documentRootPath;
			this.mainAutoPath = mainAutoPath;
			this.methodCompletionMode = methodCompletionMode;
			this.ownerClass = ownerClass;
			this.sqlInjectionsHash = sqlInjectionsHash;
			this.knownRootVariablesHash = knownRootVariablesHash;
			this.visibleFilesHash = visibleFilesHash;
			this.classFilesHash = classFilesHash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ChainResolveResultKey)) return false;
			ChainResolveResultKey key = (ChainResolveResultKey) other;
			return currentOffset == key.currentOffset
					&& completionItemsRequired == key.completionItemsRequired
					&& allowAutouseClassAwareRetry == key.allowAutouseClassAwareRetry
					&& projectRootStamp == key.projectRootStamp
					&& currentFileStamp == key.currentFileStamp
					&& sqlInjectionsHash == key.sqlInjectionsHash
					&& knownRootVariablesHash == key.knownRootVariablesHash
					&& visibleFilesHash == key.visibleFilesHash
					&& classFilesHash == key.classFilesHash
					&& chain.equals(key.chain)
					&& currentFile.equals(key.currentFile)
					&& mode.equals(key.mode)
					&& lookupMode.equals(key.lookupMode)
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath)
					&& methodCompletionMode.equals(key.methodCompletionMode)
					&& ownerClass.equals(key.ownerClass);
		}

		@Override
		public int hashCode() {
			int result = chain.hashCode();
			result = 31 * result + currentFile.hashCode();
			result = 31 * result + currentOffset;
			result = 31 * result + mode.hashCode();
			result = 31 * result + lookupMode.hashCode();
			result = 31 * result + Boolean.hashCode(completionItemsRequired);
			result = 31 * result + Boolean.hashCode(allowAutouseClassAwareRetry);
			result = 31 * result + Long.hashCode(projectRootStamp);
			result = 31 * result + Long.hashCode(currentFileStamp);
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			result = 31 * result + methodCompletionMode.hashCode();
			result = 31 * result + ownerClass.hashCode();
			result = 31 * result + Long.hashCode(sqlInjectionsHash);
			result = 31 * result + Long.hashCode(knownRootVariablesHash);
			result = 31 * result + Long.hashCode(visibleFilesHash);
			result = 31 * result + Long.hashCode(classFilesHash);
			return result;
		}
	}

	private static boolean isDotPathReference(@NotNull String varKey) {
		if (varKey.startsWith("foreach")) return false;
		String normalized = varKey;
		if (normalized.startsWith("self.")) {
			normalized = normalized.substring(5);
		} else if (normalized.startsWith("MAIN:")) {
			normalized = normalized.substring(5);
		}
		return normalized.contains(".");
	}

	private @NotNull java.util.List<VirtualFile> getVisibleFilesForCurrent(
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return getScopeFiles(currentFile, cursorOffset).variableFiles;
	}

	private @NotNull java.util.List<VirtualFile> getVisibleFilesForClassMembers(
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return getScopeFiles(currentFile, cursorOffset).classFiles;
	}

	private void putScopeFiles(
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull List<VirtualFile> variableFiles,
			@NotNull List<VirtualFile> classFiles
	) {
		RESOLVE_REQUEST_CACHE.get().scopeFiles.put(
				new ScopeFilesKey(currentFile, cursorOffset),
				new CachedScopeFiles(variableFiles, classFiles));
	}

	private @NotNull CachedScopeFiles getScopeFiles(
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		ScopeFilesKey key = new ScopeFilesKey(currentFile, cursorOffset);
		CachedScopeFiles cached = cache.scopeFiles.get(key);
		if (cached != null) {
			return cached;
		}

		P3ScopeContext scopeContext = getScopeContextForRequest(currentFile, cursorOffset);
		CachedScopeFiles computed = new CachedScopeFiles(
				scopeContext.getVariableSearchFiles(),
				scopeContext.getClassSearchFiles());
		cache.scopeFiles.put(key, computed);
		return computed;
	}

	private @NotNull P3ScopeContext getScopeContextForRequest(
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		ScopeFilesKey key = new ScopeFilesKey(currentFile, cursorOffset);
		if (cache.depth > 0) {
			P3ScopeContext cached = cache.scopeContexts.get(key);
			if (cached != null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.CACHE] scopeContext request HIT"
							+ " file=" + currentFile.getName()
							+ " offset=" + cursorOffset);
				}
				return cached;
			}
		}
		P3ScopeContext scopeContext = new P3ScopeContext(project, currentFile, cursorOffset);
		if (cache.depth > 0) {
			cache.scopeContexts.put(key, scopeContext);
		}
		return scopeContext;
	}

	private static @NotNull P3ResolvedValue toResolvedValue(@NotNull VisibleVariable variable) {
		return P3ResolvedValue.of(
				variable.className,
				variable.columns,
				variable.columnShape,
				variable.sourceVarKey,
				variable.hashKeys,
				variable.hashSourceVars,
				variable.methodName,
				variable.targetClassName,
				variable.receiverVarKey
		);
	}

	private @NotNull VisibleVariable applyResolvedValue(
			@NotNull VisibleVariable variable,
			@NotNull P3ResolvedValue resolved
	) {
		String resolvedClass = resolved.className;
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(resolvedClass)) {
			resolvedClass = P3VariableFileIndex.UNKNOWN_TYPE;
		}
		boolean canMergeOwnHashShape = canCarryHashShape(resolvedClass);
		Map<String, P3HashEntry> mergedHashKeys = canMergeOwnHashShape
				? mergeHashEntryMaps(resolved.hashKeys, variable.hashKeys)
				: resolved.hashKeys;
		List<String> mergedHashSourceVars = canMergeOwnHashShape
				? mergeHashSourceVars(resolved.hashSourceVars, variable.hashSourceVars)
				: resolved.hashSourceVars;

		return new VisibleVariable(
				variable.varKey,
				variable.cleanName,
				resolvedClass,
				variable.ownerClass,
				variable.file,
				variable.offset,
				resolved.columns,
				resolved.columnShape,
				resolved.sourceVarKey,
				resolved.methodName,
				resolved.targetClassName,
				mergedHashKeys,
				mergedHashSourceVars,
				variable.isAdditive,
				resolved.receiverVarKey
		);
	}

	private static boolean canCarryHashShape(@NotNull String className) {
		return P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				|| "hash".equals(className)
				|| "array".equals(className)
				|| "table".equals(className);
	}

	private static boolean isUnknownClassName(@Nullable String className) {
		return className == null
				|| className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(className);
	}

	private static @Nullable List<String> mergeHashSourceVars(
			@Nullable List<String> oldVars,
			@Nullable List<String> newVars
	) {
		if (oldVars == null || oldVars.isEmpty()) return newVars;
		if (newVars == null || newVars.isEmpty()) return oldVars;

		List<String> result = new ArrayList<>(oldVars);
		for (String var : newVars) {
			if (!result.contains(var)) result.add(var);
		}
		return result;
	}

	private @NotNull VisibleVariable resolveMethodCallVariableInternal(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		if (!variable.needsTypeResolve()) {
			return variable;
		}

		VirtualFile resolveFile = variable.file;
		int resolveOffset = Math.max(0, variable.offset + 1);
		return applyResolvedValue(
				variable,
				resolveValueRefInternal(
						toResolvedValue(variable),
						visibleFiles,
						resolveFile,
						resolveOffset,
						visitedValues,
						resolvingVarKeys
				)
		);
	}

	/**
	 * Прямой поиск переменной через индекс по ключу.
	 * Вместо загрузки ВСЕХ переменных из ВСЕХ файлов — запрашиваем только нужные ключи.
	 * FileBasedIndex использует BTree — поиск по ключу O(log N), не O(N).
	 *
	 * Эквивалентные ключи зависят от контекста чтения: plain class-read не читает MAIN.
	 *
	 * Возвращает null если:
	 * - Переменная не найдена в других файлах
	 * - Тип = UNKNOWN_TYPE без структуры
	 */
	private @Nullable VisibleVariable findVariableByIndexQuery(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		String prefix = extractVarPrefix(varKey);
		String pureName = extractPureVarName(varKey);

		CursorContext ctx = buildCursorContext(currentFile, currentOffset);

		// Эквивалентные ключи для поиска с учётом Parser3 scope.
		List<String> searchKeys = equivalentVariableKeysForContext(varKey, ctx);

		// Set для быстрой проверки видимости файла
		java.util.Set<VirtualFile> visibleSet = new java.util.HashSet<>(visibleFiles);

		FileBasedIndex index = FileBasedIndex.getInstance();
		com.intellij.psi.search.GlobalSearchScope scope =
				P3IndexMaintenance.getParser3IndexScope(project);

		// Собираем результаты из всех эквивалентных ключей
		Map<String, VisibleVariable> dedup = new LinkedHashMap<>();
		Map<String, Integer> dedupEffectiveOffset = new HashMap<>();

		P3VariableScopeContext scopeContext =
				getCachedVariableScopeContext(currentFile, currentOffset, visibleFiles);
		if (scopeContext == null) {
			P3ScopeContext.VariableSearchData variableSearchData = P3ScopeContext.buildVariableSearchData(
					project, currentFile, currentOffset, visibleFiles);
			scopeContext = new P3VariableScopeContext(
					project, currentFile, currentOffset, variableSearchData.files,
					variableSearchData.useOffsetMap, variableSearchData.sourceMaxOffsetMap);
		}
		visibleSet.addAll(scopeContext.getSearchFiles());
		if (!hasExternalCandidateInCachedVisibleVariables(pureName, scopeContext, currentFile)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] findVariableByIndexQuery skipped by visible snapshot: "
						+ (System.currentTimeMillis() - t0) + "ms"
						+ ", varKey=" + varKey);
			}
			return null;
		}
		ExternalVariableQueryKey externalCacheKey = buildExternalVariableQueryKey(
				varKey,
				visibleFiles,
				scopeContext,
				currentFile,
				currentOffset,
				ctx);
		CachedVisibleVariable cachedExternal = getExternalVariableQuery(externalCacheKey);
		if (cachedExternal != null) {
			return cachedExternal.value;
		}
		P3VariableScopeContext finalScopeContext = scopeContext;

		try {
			for (String key : searchKeys) {
				index.processValues(P3VariableFileIndex.NAME, key, null,
						(file, infos) -> {
							// Пропускаем текущий файл (уже проверен в fast path)
							if (file.equals(currentFile)) return true;
							// Пропускаем файлы вне области видимости
							if (!visibleSet.contains(file)) return true;
							if (!finalScopeContext.isSourceVisibleAtCursor(file)) return true;
							int sourceMaxOffset = finalScopeContext.getSourceMaxOffset(file);

							boolean inheritedMainLocals = finalScopeContext.hasInheritedMainLocalsForSourceFile(file);
							String fileText = isTemporaryVariableName(pureName) ? readFileTextSmart(file) : null;
							P3VariableEffectiveShape shape = new P3VariableEffectiveShape(extractPureVarName(key), true);
							for (P3VariableFileIndex.VariableRecord info : infos) {
								if (info.offset >= sourceMaxOffset) continue;
								if (isInfoLocal(info, inheritedMainLocals)) continue;
								if (isTemporaryVariableName(pureName)
										&& fileText != null
										&& findTemporaryVariableScope(fileText, pureName, info.offset) != null) {
									continue;
								}
								if (info.ownerClass == null) {
									if (ctx.ownerClass != null && (prefix == null || prefix.isEmpty())) {
										continue;
									}
									// MAIN переменная — видна
								} else if (!ctx.classHierarchy.isEmpty()
										&& ctx.classHierarchy.contains(info.ownerClass)) {
									// Переменная из @BASE класса — видна
								} else {
									continue;
								}
								shape.add(info);
							}

							VisibleVariable candidate = createVisibleVariableFromShape(key, file, shape, false);
							if (candidate != null) {
								String dedupKey = candidate.cleanName + "|" + candidate.ownerClass;
								int useOffset = finalScopeContext.getUseOffset(file);
								int existingEffective = dedupEffectiveOffset.getOrDefault(dedupKey, Integer.MIN_VALUE);
								VisibleVariable existing = dedup.get(dedupKey);
								VisibleVariable mergedSameFileAlias = mergeSameFileEquivalentAliasShape(existing, candidate);
								if (mergedSameFileAlias != null) {
									dedup.put(dedupKey, mergedSameFileAlias);
									dedupEffectiveOffset.put(dedupKey,
											mergedSameFileAlias == existing ? existingEffective : useOffset);
									return true;
								}

								boolean existingSyntheticReadChain = existing != null && isSyntheticReadChainOnly(existing);
								boolean candidateSyntheticReadChain = isSyntheticReadChainOnly(candidate);
								if (existing != null && existing.isAdditive && !candidate.isAdditive && !existingSyntheticReadChain) {
									dedup.put(dedupKey, mergeVisibleVariableShapes(candidate, existing));
									dedupEffectiveOffset.put(dedupKey, useOffset);
									return true;
								}

								if (existing != null && !existing.isAdditive && candidate.isAdditive && !candidateSyntheticReadChain) {
									dedup.put(dedupKey, mergeVisibleVariableShapes(existing, candidate));
									return true;
								}

								if (existing != null && !existingSyntheticReadChain && candidateSyntheticReadChain) {
									return true;
								}

								if (existing == null ||
										useOffset > existingEffective ||
										(existingSyntheticReadChain && !candidateSyntheticReadChain) ||
										(useOffset == existingEffective && (!file.equals(existing.file) || candidate.offset > existing.offset))) {
									dedup.put(dedupKey, candidate);
									dedupEffectiveOffset.put(dedupKey, useOffset);
								}
							}
							return true;
						}, scope);
			}
		} catch (com.intellij.ide.startup.ServiceNotReadyException ignored) {
			return null;
		}

		if (dedup.isEmpty()) {
			if (DEBUG_PERF) System.out.println("[P3VarIndex.PERF] findVariableByIndexQuery: "
					+ (System.currentTimeMillis() - t0) + "ms, varKey=" + varKey + " → NOT FOUND");
			putExternalVariableQuery(externalCacheKey, null);
			return null;
		}

		// Фильтрация по контексту
		String contextType;
		if ("MAIN:".equals(prefix)) contextType = "MAIN";
		else if ("self.".equals(prefix)) contextType = "self";
		else if ("BASE:".equals(prefix)) contextType = "BASE";
		else contextType = "normal";

		java.util.Set<String> hierarchyForFilter = ctx.classHierarchy;
		if ("BASE".equals(contextType) && ctx.ownerClass != null) {
			hierarchyForFilter = buildBaseOnlyHierarchy(ctx.ownerClass);
		}

		Map<String, VisibleVariable> filtered = filterByContext(
				new ArrayList<>(dedup.values()), contextType, ctx.ownerClass, hierarchyForFilter,
				false, null, currentFile);

		VisibleVariable result = filtered.get(pureName);

		if (DEBUG_PERF) System.out.println("[P3VarIndex.PERF] findVariableByIndexQuery: "
				+ (System.currentTimeMillis() - t0) + "ms, varKey=" + varKey
				+ " → " + (result != null ? result.className : "null")
				+ " dedup=" + dedup.size() + " filtered=" + filtered.size());

		if (result == null) {
			putExternalVariableQuery(externalCacheKey, null);
			return null;
		}

		if (isTrivialUnknownVariable(result)) {
			putExternalVariableQuery(externalCacheKey, null);
			return null;
		}

		putExternalVariableQuery(externalCacheKey, result);
		return result;
	}

	private boolean hasExternalCandidateInCachedVisibleVariables(
			@NotNull String pureName,
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull VirtualFile currentFile
	) {
		ResolveRequestCache requestCache = RESOLVE_REQUEST_CACHE.get();
		if (requestCache.depth <= 0) {
			return true;
		}
		if (!hasExternalSearchFile(scopeContext.getSearchFiles(), currentFile)) {
			return true;
		}
		VisibleVariablesFastRequestKey fastRequestKey = new VisibleVariablesFastRequestKey(
				currentFile,
				scopeContext.getCursorOffset(),
				scopeContext.getSearchFiles()
		);
		List<VisibleVariable> fastCached = requestCache.visibleVariablesFast.get(fastRequestKey);
		if (fastCached != null) {
			return hasExternalCandidateInVisibleSnapshot(pureName, fastCached, currentFile);
		}
		VisibleVariablesRequestKey requestKey = new VisibleVariablesRequestKey(
				currentFile,
				scopeContext.getCursorOffset(),
				hashFilesForCrossRequestCacheCached(scopeContext.getSearchFiles(), currentFile),
				hashScopeForExternalVisibleCache(scopeContext, currentFile)
		);
		List<VisibleVariable> cached = requestCache.visibleVariables.get(requestKey);
		if (cached == null) {
			return true;
		}
		return hasExternalCandidateInVisibleSnapshot(pureName, cached, currentFile);
	}

	private static boolean hasExternalSearchFile(
			@NotNull List<VirtualFile> searchFiles,
			@NotNull VirtualFile currentFile
	) {
		for (VirtualFile file : searchFiles) {
			if (!file.equals(currentFile)) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasExternalCandidateInVisibleSnapshot(
			@NotNull String pureName,
			@NotNull List<VisibleVariable> snapshot,
			@NotNull VirtualFile currentFile
	) {
		for (VisibleVariable variable : snapshot) {
			if (variable.file.equals(currentFile)) continue;
			if (!pureName.equals(variable.cleanName)) continue;
			if (isTrivialUnknownVariable(variable)) continue;
			return true;
		}
		return false;
	}

	private static @Nullable VisibleVariable createVisibleVariableFromShape(
			@NotNull String varKey,
			@NotNull VirtualFile file,
			@NotNull P3VariableEffectiveShape shape,
			boolean isLocal
	) {
		if (!shape.hasVisible()) return null;
		P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
		if (structuralVisible == null) return null;

		Map<String, P3HashEntry> fileHashKeys = attachHashEntryFiles(shape.hashKeys(), file);
		List<String> effectiveColumns = P3VariableEffectiveShape.applyColumnHashMutations(
				structuralVisible.columns, fileHashKeys);
		String cleanName = extractPureVarName(varKey);
		boolean syntheticReadChainOnly = P3VariableEffectiveShape.isSyntheticReadChainAdditive(structuralVisible);
		return new VisibleVariable(
				varKey,
				cleanName,
				shape.className(),
				structuralVisible.ownerClass,
				file,
				structuralVisible.offset,
				effectiveColumns,
				structuralVisible.columnShape,
				shape.effectiveSourceVarKey(),
				structuralVisible.methodName,
				structuralVisible.targetClassName,
				fileHashKeys,
				shape.hashSourceVars(),
				structuralVisible.isAdditive,
				isLocal,
				false,
				structuralVisible.receiverVarKey,
				syntheticReadChainOnly
		);
	}

	/**
	 * Резолвит тип по цепочке точек: "user.u_var2" → "hash".
	 */
	public @Nullable String resolveChainedType(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				)
		);
		return result != null ? result.currentShape.className : null;
	}

	public @Nullable ChainResolveInfo resolveEffectiveChain(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				)
		);
		return result != null ? buildChainResolveInfoView(result) : null;
	}

	public @Nullable ChainResolveInfo resolveEffectiveChain(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull List<VirtualFile> classFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				),
				classFiles
		);
		return result != null ? buildChainResolveInfoView(result) : null;
	}

	private @Nullable CachedVisibleVariable getExternalVariableQuery(@NotNull ExternalVariableQueryKey key) {
		synchronized (externalVariableQueryCacheLock) {
			return externalVariableQueryCache.get(key);
		}
	}

	private void putExternalVariableQuery(
			@NotNull ExternalVariableQueryKey key,
			@Nullable VisibleVariable value
	) {
		synchronized (externalVariableQueryCacheLock) {
			externalVariableQueryCache.put(key, new CachedVisibleVariable(value));
		}
	}

	private @Nullable P3ResolveResult getChainResolveResult(@NotNull ChainResolveResultKey key) {
		synchronized (chainResolveResultCacheLock) {
			return chainResolveResultCache.get(key);
		}
	}

	private void putChainResolveResult(
			@NotNull ChainResolveResultKey key,
			@NotNull P3ResolveResult value
	) {
		synchronized (chainResolveResultCacheLock) {
			chainResolveResultCache.put(key, value);
		}
	}

	private @NotNull ChainResolveResultKey buildChainResolveResultKey(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles,
			boolean allowAutouseClassAwareRetry
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
		return new ChainResolveResultKey(
				chain,
				context.currentFile,
				context.offset,
				context.mode.name(),
				context.lookupMode.name(),
				context.completionItemsRequired,
				allowAutouseClassAwareRetry,
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				getFileContentStampForCache(context.currentFile),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				settings.getMethodCompletionMode().name(),
				Objects.toString(cursorContext.ownerClass, ""),
				currentSqlInjectionsHash(),
				context.knownRootVariablesHash(),
				hashFilesForCrossRequestCacheCached(context.visibleFiles, context.currentFile),
				classFiles != null ? hashFilesForCrossRequestCacheCached(classFiles, context.currentFile) : 0L
		);
	}

	private static long currentSqlInjectionsHash() {
		Parser3SqlInjectionsService service =
				com.intellij.openapi.application.ApplicationManager.getApplication()
						.getService(Parser3SqlInjectionsService.class);
		return service != null
				? hashStringListForCrossRequestCache(service.getNormalizedPrefixesCopy())
				: 0L;
	}

	private @NotNull ExternalVariableQueryKey buildExternalVariableQueryKey(
			@NotNull String varKey,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull CursorContext ctx
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new ExternalVariableQueryKey(
				varKey,
				currentFile,
				currentOffset,
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				settings.getMethodCompletionMode().name(),
				Objects.toString(ctx.ownerClass, ""),
				hashStringsForExternalCache(ctx.classHierarchy),
				hashFilesForCrossRequestCacheCached(visibleFiles, currentFile),
				hashFilesForCrossRequestCacheCached(scopeContext.getSearchFiles(), currentFile),
				hashScopeForExternalVisibleCache(scopeContext, currentFile)
		);
	}

	private @NotNull ExternalVisibleVariablesKey buildExternalVisibleVariablesKey(
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull CursorContext ctx,
			@NotNull VirtualFile currentFile
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new ExternalVisibleVariablesKey(
				currentFile,
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				settings.getMethodCompletionMode().name(),
				Objects.toString(ctx.ownerClass, ""),
				hashStringsForExternalCache(ctx.classHierarchy),
				hashFilesForCrossRequestCacheCached(scopeContext.getSearchFiles(), currentFile),
				hashScopeForExternalVisibleCache(scopeContext, currentFile)
		);
	}

	private static long hashFilesForCrossRequestCacheCached(
			@NotNull List<VirtualFile> files,
			@NotNull VirtualFile currentFile
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		if (cache.depth <= 0) {
			return hashFilesForCrossRequestCache(files, currentFile);
		}
		FileListHashKey key = new FileListHashKey(files, currentFile);
		Long cached = cache.fileListHashes.get(key);
		if (cached != null) {
			return cached;
		}
		long hash = hashFilesForCrossRequestCache(files, currentFile);
		cache.fileListHashes.put(key, hash);
		return hash;
	}

	private static long hashFilesForCrossRequestCache(
			@NotNull List<VirtualFile> files,
			@NotNull VirtualFile currentFile
	) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + files.size();
		for (VirtualFile file : files) {
			hash = 1099511628211L * hash + file.getPath().hashCode();
			if (!file.equals(currentFile)) {
				hash = 1099511628211L * hash + getFileContentStampForCache(file);
			}
		}
		return hash;
	}

	private static long hashScopeForExternalVisibleCache(
			@NotNull P3VariableScopeContext scopeContext,
			@NotNull VirtualFile currentFile
	) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + scopeContext.getSearchFiles().size();
		for (VirtualFile file : scopeContext.getSearchFiles()) {
			if (file.equals(currentFile)) continue;
			hash = 1099511628211L * hash + file.getPath().hashCode();
			hash = 1099511628211L * hash + scopeContext.getUseOffset(file);
			hash = 1099511628211L * hash + scopeContext.getSourceMaxOffset(file);
			hash = 1099511628211L * hash + (scopeContext.isSourceVisibleAtCursor(file) ? 1 : 0);
			hash = 1099511628211L * hash + (scopeContext.hasInheritedMainLocalsForSourceFile(file) ? 1 : 0);
		}
		return hash;
	}

	private static long getFileContentStampForCache(@NotNull VirtualFile file) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getModificationStamp();
		}
		long stamp = file.getModificationStamp();
		stamp = 31 * stamp + file.getTimeStamp();
		stamp = 31 * stamp + file.getLength();
		return stamp;
	}

	private static long hashTextForCurrentFileParseCache(@NotNull String text) {
		long hash = 1469598103934665603L;
		for (int i = 0; i < text.length(); i++) {
			hash ^= text.charAt(i);
			hash *= 1099511628211L;
		}
		return hash;
	}

	private static long hashUseOffsetsForExternalCache(
			@NotNull List<VirtualFile> files,
			@NotNull Map<VirtualFile, Integer> useOffsetMap,
			@NotNull VirtualFile currentFile
	) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + useOffsetMap.size();
		for (VirtualFile file : files) {
			if (file.equals(currentFile)) continue;
			Integer useOffset = useOffsetMap.get(file);
			hash = 1099511628211L * hash + file.getPath().hashCode();
			hash = 1099511628211L * hash + (useOffset != null ? useOffset : Integer.MIN_VALUE);
		}
		return hash;
	}

	private static long hashStringsForExternalCache(@NotNull java.util.Set<String> values) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + values.size();
		for (String value : values) {
			hash = 1099511628211L * hash + value.hashCode();
		}
		return hash;
	}

	private static boolean isForeachIteratorVariable(@Nullable VisibleVariable variable) {
		if (variable == null || variable.sourceVarKey == null || variable.sourceVarKey.isEmpty()) return false;
		return P3SourceRef.fromLegacy(variable.sourceVarKey).isForeachScoped();
	}

	private static long hashStringListForCrossRequestCache(@NotNull List<String> values) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + values.size();
		for (String value : values) {
			hash = 1099511628211L * hash + value.hashCode();
		}
		return hash;
	}

	private static boolean isNumericTableColumn(@NotNull String propName) {
		if (propName.isEmpty()) return false;
		for (int i = 0; i < propName.length(); i++) {
			if (!Character.isDigit(propName.charAt(i))) return false;
		}
		return true;
	}

	private @Nullable Map<String, P3HashEntry> resolveHashEntryValueRefs(
			@Nullable Map<String, P3HashEntry> hashKeys,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return resolveHashEntryValueRefs(
				hashKeys,
				visibleFiles,
				currentFile,
				currentOffset,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		);
	}

	private @Nullable Map<String, P3HashEntry> resolveHashEntryValueRefs(
			@Nullable Map<String, P3HashEntry> hashKeys,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		if (hashKeys == null || hashKeys.isEmpty()) return hashKeys;
		Map<String, P3HashEntry> result = null;
		for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = resolveMethodResultHashEntry(
					oldInfo,
					visibleFiles,
					currentFile,
					currentOffset,
					visited,
					resolvingVarKeys
			);
			if (newInfo != oldInfo && !newInfo.equals(oldInfo)) {
				if (result == null) result = new LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private @NotNull P3HashEntry resolveMethodResultHashEntry(
			@NotNull P3HashEntry entry,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return resolveMethodResultHashEntry(
				entry,
				visibleFiles,
				currentFile,
				currentOffset,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		);
	}

	private @NotNull P3HashEntry resolveMethodResultHashEntry(
			@NotNull P3HashEntry entry,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		boolean hasMethodRef = P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(entry.className)
				&& entry.methodName != null
				&& !entry.methodName.isEmpty();
		boolean hasSourceRef = P3VariableFileIndex.UNKNOWN_TYPE.equals(entry.className)
				&& entry.sourceVarKey != null
				&& !entry.sourceVarKey.isEmpty();
		boolean hasHashSourceRef = ("hash".equals(entry.className) || "array".equals(entry.className))
				&& entry.sourceVarKey != null
				&& !entry.sourceVarKey.isEmpty();
		if (!hasMethodRef && !hasSourceRef && !hasHashSourceRef) {
			return entry;
		}

		VirtualFile lookupFile = entry.file != null ? entry.file : currentFile;
		int lookupOffset = entry.offset > 0 ? entry.offset - 1 : currentOffset;
		P3ResolvedValue resolved = resolveValueRefInternal(
				P3ResolvedValue.of(
						entry.className,
						entry.columns,
						entry.sourceVarKey,
						entry.nestedKeys,
						null,
						entry.methodName,
						entry.targetClassName,
						entry.receiverVarKey
				),
				preferEntryFile(visibleFiles, entry.file),
				lookupFile,
				lookupOffset,
				visited,
				resolvingVarKeys
		);
		if (resolved == null || resolved.isUnknown()) {
			return entry;
		}

		return new P3HashEntry(
				resolved.className,
				resolved.columns != null ? resolved.columns : entry.columns,
				mergeHashEntryMaps(resolved.hashKeys, entry.nestedKeys),
				entry.offset,
				entry.file,
				resolved.sourceVarKey != null ? resolved.sourceVarKey : entry.sourceVarKey,
				resolved.methodName != null ? resolved.methodName : entry.methodName,
				resolved.targetClassName != null ? resolved.targetClassName : entry.targetClassName,
				resolved.receiverVarKey != null ? resolved.receiverVarKey : entry.receiverVarKey,
				entry.syntheticReadChain
		);
	}

	private static @NotNull List<VirtualFile> preferEntryFile(
			@NotNull List<VirtualFile> visibleFiles,
			@Nullable VirtualFile entryFile
	) {
		if (entryFile == null || !visibleFiles.contains(entryFile)) return visibleFiles;
		java.util.ArrayList<VirtualFile> result = new java.util.ArrayList<>(visibleFiles.size());
		result.add(entryFile);
		for (VirtualFile file : visibleFiles) {
			if (!file.equals(entryFile)) result.add(file);
		}
		return result;
	}

	private @NotNull VisibleVariable resolveSourceVariableInternal(
			@NotNull VisibleVariable var,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		if (maxDepth <= 0) return var;
		// Резолвим только UNKNOWN переменные с sourceVarKey
		// Для типизированных (array, hash) sourceVarKey используется через resolveAllHashKeys
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(var.className)) return var;
		if (var.sourceVarKey == null || var.sourceVarKey.isEmpty()) return var;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(var.sourceVarKey);
		String sourceVarKey = sourceRef.expressionOrLegacy();
		boolean snapshotSourceLookup = sourceRef.isSnapshot()
				|| var.varKey.equals(sourceVarKey)
				|| sourceVarKey.startsWith(var.varKey + ".");
		int decodedSourceLookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
				? sourceRef.lookupOffset
				: currentOffset;
		int sourceLookupOffset = snapshotSourceLookup
				? Math.min(decodedSourceLookupOffset, Math.max(0, var.offset - 1))
				: decodedSourceLookupOffset;
		if (!snapshotSourceLookup && isDotPathReference(sourceVarKey)) {
			sourceLookupOffset = findReferenceAliasSourceLookupOffset(var, sourceVarKey, currentOffset);
		}

		if (sourceRef.isForeachScoped()) {
			java.util.Map<String, P3HashEntry> resolvedKeys = resolveAllHashKeys(var, visibleFiles, currentFile, currentOffset);
			if (resolvedKeys != null && !resolvedKeys.isEmpty()) {
				return new VisibleVariable(var.varKey, var.cleanName, "hash", var.ownerClass,
						var.file, var.offset, var.columns, var.columnShape, var.sourceVarKey, null, null, resolvedKeys);
			}
		}

		if (sourceRef.isHashOperation()) {
			String[] parts = sourceVarKey.split("\\n", -1);
			String sourceVarName = parts.length >= 3 ? parts[2] : "";
			P3ResolvedShape effectiveSourceShape = !sourceVarName.isEmpty()
					? resolveSourceShapeForHashExpansion(sourceVarName, visibleFiles, currentFile, sourceLookupOffset)
					: null;
			java.util.Map<String, P3HashEntry> resolvedKeys = resolveAllHashKeys(var, visibleFiles, currentFile, currentOffset);
			String resolvedClass = effectiveSourceShape != null && "table".equals(effectiveSourceShape.className) ? "table" : "hash";
			java.util.List<String> resolvedColumns = effectiveSourceShape != null && "table".equals(effectiveSourceShape.className)
					? effectiveSourceShape.columns : null;
			String resolvedColumnShape = effectiveSourceShape != null && "table".equals(effectiveSourceShape.className)
					? effectiveSourceShape.columnShape : null;
			return new VisibleVariable(var.varKey, var.cleanName, resolvedClass, var.ownerClass,
					var.file, var.offset, resolvedColumns, resolvedColumnShape, null, null, null, resolvedKeys);
		}

		// Dotpath: $var[$data.key1] → резолвим тип через цепочку
		if (isDotPathReference(sourceVarKey)) {
			P3ResolveResult sourceResult = resolveSourceChainResultWithAliasScopeFallback(
					sourceVarKey,
					visibleFiles,
					currentFile,
					sourceLookupOffset,
					var,
					visitedValues,
					resolvingVarKeys
			);
			P3ResolvedShape sourceShape = sourceResult != null ? sourceResult.currentShape : null;
			if (sourceShape != null && sourceShape.className != null
					&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(sourceShape.className)) {
				if (DEBUG_ALWAYS) System.out.println("[resolveSourceVariable] dotPath " + var.varKey + " → sourceVarKey=" + sourceVarKey + " → type=" + sourceShape.className);
				// Возвращаем псевдо-переменную с нужным типом и структурой найденного значения.
				boolean canMergeOwnHashShape = canCarryHashShape(sourceShape.className);
				Map<String, P3HashEntry> mergedHashKeys = canMergeOwnHashShape
						? mergeHashEntryMaps(sourceShape.hashKeys, var.hashKeys)
						: sourceShape.hashKeys;
				List<String> mergedHashSourceVars = canMergeOwnHashShape
						? var.hashSourceVars
						: null;
				return new VisibleVariable(var.varKey, var.cleanName, sourceShape.className, var.ownerClass,
						var.file, var.offset, sourceShape.columns != null ? sourceShape.columns : var.columns,
						sourceShape.columns != null ? sourceShape.columnShape : var.columnShape,
						null, null, null, mergedHashKeys, mergedHashSourceVars);
			}
		}

		P3ResolveResult sourceResult = resolveSourceChainResultWithAliasScopeFallback(
				sourceVarKey,
				visibleFiles,
				currentFile,
				sourceLookupOffset,
				var,
				visitedValues,
				resolvingVarKeys
		);
		P3ResolvedShape sourceShape = sourceResult != null ? sourceResult.currentShape : null;
		if (sourceShape == null) return var;
		boolean hasKnownClass = sourceShape.className != null
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(sourceShape.className);
		boolean hasKnownShape = (sourceShape.hashKeys != null && !sourceShape.hashKeys.isEmpty())
				|| (sourceShape.columns != null && !sourceShape.columns.isEmpty());
		if (!hasKnownClass && !hasKnownShape) return var;

		if (DEBUG_ALWAYS) System.out.println("[resolveSourceVariable] " + var.varKey + " → sourceVarKey=" + sourceVarKey
				+ " → className=" + sourceShape.className);

		boolean canMergeOwnHashShape = canCarryHashShape(sourceShape.className);
		Map<String, P3HashEntry> mergedHashKeys = canMergeOwnHashShape
				? mergeHashEntryMaps(sourceShape.hashKeys, var.hashKeys)
				: sourceShape.hashKeys;
		List<String> mergedHashSourceVars = canMergeOwnHashShape
				? var.hashSourceVars
				: null;
		return new VisibleVariable(
				var.varKey,
				var.cleanName,
				sourceShape.className != null ? sourceShape.className : P3VariableFileIndex.UNKNOWN_TYPE,
				var.ownerClass,
				var.file,
				var.offset,
				sourceShape.columns != null ? sourceShape.columns : var.columns,
				sourceShape.columns != null ? sourceShape.columnShape : var.columnShape,
				null,
				null,
				null,
				mergedHashKeys,
				mergedHashSourceVars
		);
	}

	private @Nullable P3ResolveResult resolveSourceChainResultWithAliasScopeFallback(
			@NotNull String sourceVarKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int sourceLookupOffset,
			@NotNull VisibleVariable aliasVariable,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		P3ResolveResult sourceResult = resolveSourceChainResultForHashKeys(
				sourceVarKey,
				visibleFiles,
				currentFile,
				sourceLookupOffset,
				visitedValues,
				resolvingVarKeys
		);
		if (hasUsefulSourceShape(sourceResult)) {
			return sourceResult;
		}

		int aliasSourceOffset = Math.max(0, aliasVariable.offset - 1);
		if (aliasVariable.file.equals(currentFile) && aliasSourceOffset == sourceLookupOffset) {
			return sourceResult;
		}
		P3ResolveResult aliasScopeResult = resolveSourceChainResultForHashKeys(
				sourceVarKey,
				visibleFiles,
				aliasVariable.file,
				aliasSourceOffset,
				visitedValues,
				resolvingVarKeys
		);
		return hasUsefulSourceShape(aliasScopeResult) ? aliasScopeResult : sourceResult;
	}

	private static boolean hasUsefulSourceShape(@Nullable P3ResolveResult result) {
		if (result == null) return false;
		P3ResolvedShape shape = result.currentShape;
		if (shape == null) return false;
		if (shape.hashKeys != null && !shape.hashKeys.isEmpty()) return true;
		if (shape.columns != null && !shape.columns.isEmpty()) return true;
		return shape.className != null
				&& !shape.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(shape.className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(shape.className);
	}

	/**
	 * Собирает все ключи хеша для переменной, включая ключи из переменных-источников.
	 * Например: $data2[$data $.key2[val]] → мержит ключи $data + собственный key2.
	 * Рекурсивно разрешает вложенные источники (защита глубины = 5).
	 *
	 * @param rootVar переменная с hashKeys и/или hashSourceVars
	 * @param currentFile текущий файл
	 * @param currentOffset offset курсора
	 * @return объединённая карта ключей, или null
	 */
	/** Защита от циклических ссылок при резолве hash-ключей */
	private static final ThreadLocal<java.util.Set<String>> RESOLVE_VISITED =
			ThreadLocal.withInitial(java.util.HashSet::new);

	public @Nullable java.util.Map<String, P3HashEntry> resolveAllHashKeys(
			@NotNull VisibleVariable rootVar,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return withResolveRequestCache(() ->
				resolveAllHashKeys(rootVar, getVisibleFilesForCurrent(currentFile, currentOffset), currentFile, currentOffset));
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveAllHashKeys(
			@NotNull VisibleVariable rootVar,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		java.util.Set<String> visited = RESOLVE_VISITED.get();
		// Ключ: varKey + файл + offset — уникальная переменная
		String visitKey = rootVar.varKey + "|" + rootVar.file.getPath() + "|" + rootVar.offset;
		if (!visited.add(visitKey)) {
			// Уже обрабатываем эту переменную выше по стеку — цикл, останавливаемся
			return rootVar.hashKeys;
		}
		try {
			return resolveAllHashKeysInternal(rootVar, visibleFiles, currentFile, currentOffset, 10);
		} finally {
			visited.remove(visitKey);
		}
	}

	private static boolean getInheritedMainLocalsForSourceFile(
			@NotNull P3EffectiveScopeService effectiveScopeService,
			@NotNull Map<VirtualFile, Boolean> inheritedMainLocalsMap,
			@NotNull VirtualFile sourceFile,
			int cursorOffset
	) {
		Boolean inheritedFromCurrentVisibility = inheritedMainLocalsMap.get(sourceFile);
		if (inheritedFromCurrentVisibility != null) {
			return inheritedFromCurrentVisibility;
		}
		return effectiveScopeService.hasInheritedMainLocals(sourceFile, cursorOffset);
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveAllHashKeysInternal(
			@NotNull VisibleVariable rootVar,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth
	) {
		if (maxDepth <= 0) return rootVar.hashKeys;
		boolean hasOwn = rootVar.hashKeys != null && !rootVar.hashKeys.isEmpty();
		boolean hasSources = rootVar.hashSourceVars != null && !rootVar.hashSourceVars.isEmpty();
		boolean hasSourceVarKey = rootVar.sourceVarKey != null && !rootVar.sourceVarKey.isEmpty();
		P3SourceRef rootSourceRef = P3SourceRef.fromLegacy(rootVar.sourceVarKey);
		String rootSourceVarKey = hasSourceVarKey ? rootSourceRef.expressionOrLegacy() : null;
		int rootSourceLookupOffset = rootSourceRef.isSnapshot() && rootSourceRef.lookupOffset >= 0
				? rootSourceRef.lookupOffset
				: currentOffset;

		if (hasSourceVarKey && rootSourceRef.isHashOperation()) {
			java.util.Map<String, P3HashEntry> opKeys =
					resolveHashOperationKeys(rootSourceVarKey, visibleFiles, currentFile, rootSourceLookupOffset, maxDepth - 1);
			if (hasOwn && opKeys != null) {
				opKeys = containsOnlyHashMutationMarkers(opKeys)
						? mergeHashEntryMaps(rootVar.hashKeys, opKeys)
						: mergeHashEntryMaps(opKeys, rootVar.hashKeys);
			}
			return opKeys;
		}

		// === foreach_field:varName:fieldPath — элемент поля переменной ===
		// ^hash.meets.foreach[;v] → v.sourceVarKey="foreach_field:hash:meets"
		// Возвращаем вложенные ключи ЭЛЕМЕНТОВ поля "meets" у "hash"
		// (аналогично foreach: — берём nestedKeys каждого элемента, не сами ключи поля)
		java.util.Map<String, P3HashEntry> foreachKeys = null;
		if (hasSourceVarKey && rootSourceRef.kind == P3SourceRef.Kind.FOREACH_FIELD) {
			String rest = rootSourceVarKey.substring("foreach_field:".length());
			// Правильно определяем позицию разделителя ':' между varName и fieldPath.
			// Для "MAIN:varName:field" первый ':' — часть префикса MAIN:, нужен второй.
			// Для "self.varName:field" первый ':' — разделитель (в self. нет двоеточия).
			int colonIdx;
			if (rest.startsWith("MAIN:")) {
				colonIdx = rest.indexOf(':', 5); // пропускаем "MAIN:" и ищем следующий ':'
			} else {
				colonIdx = rest.indexOf(':');
			}
			if (colonIdx > 0) {
				String srcVarName = rest.substring(0, colonIdx);
				String fieldPath = rest.substring(colonIdx + 1);
				String sourceChain = srcVarName + "." + fieldPath;
				P3ResolveResult fieldResult = resolveSourceChainResultForHashKeys(
						sourceChain,
						visibleFiles,
						currentFile,
						currentOffset
				);
				if (fieldResult != null) {
					P3ResolvedShape sourceShape = fieldResult.currentShape;
					if ("table".equals(sourceShape.className)
							&& sourceShape.columns != null
							&& !sourceShape.columns.isEmpty()) {
						foreachKeys = hashKeysFromColumns(sourceShape.columns);
					} else if (sourceShape.hashKeys != null && !sourceShape.hashKeys.isEmpty()) {
						foreachKeys = collectForeachElementKeys(sourceShape.hashKeys);
					}
				}
				if (foreachKeys != null && !foreachKeys.isEmpty()) {
					if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] foreach_field:" + srcVarName
							+ ":" + fieldPath + " → fieldKeys="
							+ "local"
							+ " → foreachKeys(nested): " + foreachKeys.keySet());
				} else {
					// Поле существует но без ключей — foreachKeys пустой, чтобы не упасть в обычную логику
					foreachKeys = new java.util.LinkedHashMap<>();
				}
			}
		}

		// === foreach:varName — ключи элементов массива/хеша ===
		// $arr[$.x[];$.y[];$.z[$.inner[]]] → ^arr.for[k;v]{$v.} → x, y, z.
		// v пробегает по ЭЛЕМЕНТАМ массива (0,1,2...), каждый элемент — хеш с ключами x/y/z
		// Берём nestedKeys каждого элемента (индекса) — это и есть ключи v
		if (hasSourceVarKey && rootSourceRef.kind == P3SourceRef.Kind.FOREACH_VALUE) {
			String srcVarName = rootSourceVarKey.substring(8); // после "foreach:"
			foreachKeys = new java.util.LinkedHashMap<>();
			P3ResolvedShape sourceShape =
					resolveSourceShapeForHashExpansion(srcVarName, visibleFiles, currentFile, currentOffset);
			if (sourceShape != null) {
				java.util.Map<String, P3HashEntry> elementKeys = null;
				if ("table".equals(sourceShape.className)
						&& sourceShape.columns != null
						&& !sourceShape.columns.isEmpty()) {
					elementKeys = hashKeysFromColumns(sourceShape.columns);
				} else {
					elementKeys = collectForeachElementKeys(sourceShape.hashKeys);
				}
				if (elementKeys != null) {
					foreachKeys = mergeHashEntryMaps(foreachKeys, elementKeys);
				}
			}
			if (foreachKeys.isEmpty()) foreachKeys = null;
			if (DEBUG_ALWAYS && foreachKeys != null) System.out.println("[resolveAllHashKeys] foreach:" + srcVarName
					+ " → keys: " + foreachKeys.keySet());
		}

		// Мержим foreachKeys + собственные ключи
		if (foreachKeys != null) {
			if (hasOwn) {
				foreachKeys = mergeHashEntryMaps(foreachKeys, rootVar.hashKeys);
			}
			return foreachKeys.isEmpty() ? null : foreachKeys;
		}

		// === Нет foreach — обычная логика ===
		if (!hasOwn && !hasSources) {
			// Пробуем sourceVarKey (для $copy[$original] и ^array::copy[$arr])
			if (hasSourceVarKey) {
				java.util.Map<String, P3HashEntry> sourceKeys =
						resolveSourceHashKeysForHashExpansion(rootSourceVarKey, visibleFiles, currentFile, rootSourceLookupOffset);
				if (sourceKeys != null && !sourceKeys.isEmpty()) {
					if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] chain sourceVarKey='" + rootSourceVarKey + "'");
					return sourceKeys;
				}
			}
			return null;
		}
		if (hasOwn && !hasSources) {
			if (hasSourceVarKey && shouldMergeOwnKeysWithSourceVarKey(rootSourceVarKey)) {
				java.util.Map<String, P3HashEntry> sourceKeys =
						resolveSourceHashKeysForHashExpansion(rootSourceVarKey, visibleFiles, currentFile, rootSourceLookupOffset);
				if (sourceKeys != null && !sourceKeys.isEmpty()) {
					java.util.Map<String, P3HashEntry> realOwnKeys = withoutSyntheticReadChainKeys(rootVar.hashKeys);
					return realOwnKeys != null && !realOwnKeys.isEmpty()
							? mergeHashEntryMaps(sourceKeys, realOwnKeys)
							: sourceKeys;
				}
			}
			return rootVar.hashKeys;
		}

		// Мержим: сначала ключи из источников, потом собственные (перезаписывают)
		java.util.Map<String, P3HashEntry> merged = new java.util.LinkedHashMap<>();
		java.util.List<String> operationSources = new java.util.ArrayList<>();

		// Ключи из переменных-источников
		for (String sourceVarKey : rootVar.hashSourceVars) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
			int sourceLookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
					? sourceRef.lookupOffset
					: currentOffset;
			String srcVarName = sourceRef.expressionOrLegacy();
			if (sourceRef.isTableOperation()) {
				if (!sourceRef.isSnapshot()) {
					sourceLookupOffset = operationReceiverLookupOffset(rootVar, srcVarName, sourceLookupOffset);
				}
				java.util.Map<String, P3HashEntry> tableKeys =
						resolveTableOperationKeys(srcVarName, visibleFiles, currentFile, sourceLookupOffset, maxDepth - 1);
				if (tableKeys != null) {
					merged = mergeHashEntryMaps(merged, tableKeys);
					if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] merged tableop: " + tableKeys.keySet());
				}
				continue;
			}
			if (sourceRef.isHashOperation()) {
				operationSources.add(sourceVarKey);
				continue;
			}
			if (isDotPathReference(srcVarName)) {
				java.util.Map<String, P3HashEntry> sourceKeys =
						resolveSourceHashKeysForHashExpansion(srcVarName, visibleFiles, currentFile, sourceLookupOffset);
				if (sourceKeys != null && !sourceKeys.isEmpty()) {
					merged = mergeHashEntryMaps(merged, sourceKeys);
					if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] merged chain source '" + srcVarName + "': " + sourceKeys.keySet());
					continue;
				}
			}
			java.util.Map<String, P3HashEntry> srcKeys =
					resolveSourceHashKeysForHashExpansion(srcVarName, visibleFiles, currentFile, sourceLookupOffset);
			if (srcKeys == null || srcKeys.isEmpty()) {
				if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] source '" + srcVarName + "' not found");
				continue;
			}
			merged = mergeHashEntryMaps(merged, srcKeys);
			if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] merged from '" + srcVarName + "': " + srcKeys.keySet());
		}

		// Собственные ключи дополняют унаследованную форму без потери wildcard/nested-источников.
		if (hasOwn) {
			merged = mergeHashEntryMaps(merged, rootVar.hashKeys);
		}

		for (String sourceVarKey : operationSources) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
			int sourceLookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
					? sourceRef.lookupOffset
					: currentOffset;
			String decodedSourceVarKey = sourceRef.expressionOrLegacy();
			if (!sourceRef.isSnapshot()) {
				sourceLookupOffset = operationReceiverLookupOffset(rootVar, decodedSourceVarKey, sourceLookupOffset);
			}
			java.util.Map<String, P3HashEntry> opKeys =
					resolveHashOperationKeys(decodedSourceVarKey, visibleFiles, currentFile, sourceLookupOffset, maxDepth - 1);
			if (opKeys != null) {
				merged = mergeHashEntryMaps(merged, opKeys);
				if (DEBUG_ALWAYS) System.out.println("[resolveAllHashKeys] merged hashop: " + opKeys.keySet());
			}
		}

		return merged.isEmpty() ? null : merged;
	}

	private static boolean shouldMergeOwnKeysWithSourceVarKey(@Nullable String sourceVarKey) {
		if (sourceVarKey == null || sourceVarKey.isEmpty()) return false;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		if (sourceRef.isForeachScoped()) return false;
		String source = sourceRef.expressionOrLegacy();
		if (source.startsWith("self.")) {
			return source.indexOf('.', 5) > 0;
		}
		if (source.startsWith("MAIN:") || source.startsWith("BASE:")) {
			return source.indexOf('.', 5) > 0;
		}
		return source.indexOf('.') > 0;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> withoutSyntheticReadChainKeys(
			@Nullable java.util.Map<String, P3HashEntry> keys
	) {
		if (keys == null || keys.isEmpty()) return keys;
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : keys.entrySet()) {
			P3HashEntry value = entry.getValue();
			if (value == null || value.syntheticReadChain) {
				continue;
			}
			if (result == null) result = new java.util.LinkedHashMap<>();
			result.put(entry.getKey(), value);
		}
		return result;
	}

	private static int operationReceiverLookupOffset(
			@NotNull VisibleVariable rootVar,
			@NotNull String operationSource,
			int fallbackOffset
	) {
		String receiver = operationReceiverVarKey(operationSource);
		if (receiver == null || receiver.isEmpty()) {
			return fallbackOffset;
		}
		if (receiver.equals(rootVar.varKey) || receiver.startsWith(rootVar.varKey + ".")) {
			return rootVar.offset > 0 ? Math.min(fallbackOffset, rootVar.offset - 1) : fallbackOffset;
		}
		return fallbackOffset;
	}

	private static @Nullable String operationReceiverVarKey(@NotNull String operationSource) {
		String[] parts = operationSource.split("\\n", -1);
		if (parts.length >= 3 && ("hashop".equals(parts[0]) || "tableop".equals(parts[0]))) {
			return parts[2];
		}
		return null;
	}

	private static boolean containsOnlyHashMutationMarkers(@Nullable Map<String, P3HashEntry> hashKeys) {
		if (hashKeys == null || hashKeys.isEmpty()) return false;
		for (P3HashEntry info : hashKeys.values()) {
			if (!P3VariableParser.isDeletedHashEntry(info) && !P3VariableParser.isRenamedHashEntry(info)) {
				return false;
			}
		}
		return true;
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveSourceHashKeysForHashExpansion(
			@NotNull String sourceChain,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolvedShape sourceShape = resolveSourceShapeForHashExpansion(
				sourceChain,
				visibleFiles,
				currentFile,
				currentOffset
		);
		if (sourceShape == null) return null;
		if ("table".equals(sourceShape.className)
				&& sourceShape.columns != null
				&& !sourceShape.columns.isEmpty()) {
			return hashKeysFromColumns(sourceShape.columns);
		}
		return sourceShape.hashKeys != null && !sourceShape.hashKeys.isEmpty()
				? sourceShape.hashKeys
				: null;
	}

	private @Nullable P3ResolvedShape resolveSourceShapeForHashExpansion(
			@NotNull String sourceChain,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult sourceResult = resolveSourceChainResultForHashKeys(
				sourceChain,
				visibleFiles,
				currentFile,
				currentOffset
		);
		return sourceResult != null ? sourceResult.currentShape : null;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> hashKeysFromResolvedElements(
			@NotNull java.util.List<P3ResolvedElement> elements
	) {
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		for (P3ResolvedElement element : elements) {
			if (element.kind != P3ResolvedElement.Kind.HASH_KEY
					|| element.hashEntry == null
					|| P3VariableParser.isDeletedHashEntry(element.hashEntry)) {
				continue;
			}
			result.put(element.lookupName, element.hashEntry);
		}
		return result.isEmpty() ? null : result;
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveTableOperationKeys(
			@NotNull String sourceVarKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth
	) {
		return resolveTableOperationKeys(
				sourceVarKey,
				visibleFiles,
				currentFile,
				currentOffset,
				maxDepth,
				new java.util.HashSet<>(),
				new java.util.HashSet<>()
		);
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveTableOperationKeys(
			@NotNull String sourceVarKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		if (maxDepth <= 0) return null;
		String[] parts = sourceVarKey.split("\\n", -1);
		if (parts.length < 4 || !"tableop".equals(parts[0])) return null;
		String resolvingKey = "tableop|" + currentFile.getPath() + "|" + currentOffset + "|" + sourceVarKey;
		if (!resolvingVarKeys.add(resolvingKey)) {
			return null;
		}

		try {
			String tableVarName = parts[2];
			String valueMode = parts[3];
			P3ResolveResult tableResult = resolveSourceChainResultForHashKeys(
					tableVarName,
					visibleFiles,
					currentFile,
					currentOffset,
					visitedValues,
					resolvingVarKeys
			);
			P3ResolvedShape tableShape = tableResult != null ? tableResult.currentShape : null;
			if (tableShape == null
					|| tableShape.columns == null
					|| tableShape.columns.isEmpty()) {
				return null;
			}

			java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
			if ("scalar".equals(valueMode)) {
				result.put("*", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE));
				return result;
			}

			java.util.Map<String, P3HashEntry> nested = new java.util.LinkedHashMap<>();
			for (String column : tableShape.columns) {
				nested.put(column, new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE));
			}
			result.put("*", new P3HashEntry("hash", null, nested));
			return result;
		} finally {
			resolvingVarKeys.remove(resolvingKey);
		}
	}

	/**
	 * Находит ключи хеша для цепочки доступа.
	 * Например, для $data.key → возвращает вложенные ключи data.key
	 * Для $data → возвращает верхнеуровневые ключи data
	 *
	 * @param varKey полная цепочка: "data", "data.key", "self.data.key.sub"
	 * @return Map ключей или null
	 */
	public @Nullable java.util.Map<String, P3HashEntry> findHashKeysForChain(
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		List<VirtualFile> visibleFiles = getVisibleFilesForCurrent(currentFile, currentOffset);
		List<P3ResolvedElement> elements = resolveCompletionElements(
				varKey,
				visibleFiles,
				currentFile,
				currentOffset,
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		if (elements.isEmpty()) return null;
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		for (P3ResolvedElement element : elements) {
			if (element.kind != P3ResolvedElement.Kind.HASH_KEY
					|| element.hashEntry == null
					|| P3VariableParser.isDeletedHashEntry(element.hashEntry)) {
				continue;
			}
			result.put(element.lookupName, element.hashEntry);
		}
		return result.isEmpty() ? null : result;
	}

	/**
	 * Находит тип значения хеш-ключа для цепочки доступа.
	 * Например, для $data.key.list → тип "table" (если $.key[$.list[^table::create{...}]])
	 *
	 * @param varKey полная цепочка: "data.key.list"
	 * @return P3HashEntry для последнего сегмента, или null
	 */
	/**
	 * При fallback на wildcard '*' мержит nestedKeys из '*' + nestedKeys всех явных ключей.
	 * Пример: $data[$.key1[$.xxx[]] $.key2[$.yyy[]]] + ^data.add[^hash::sql{...}]
	 * → $data.x. → {xxx, yyy} (от key1, key2) + {name, value} (от *)
	 */
	private @Nullable P3HashEntry resolveWildcardEntry(
			@NotNull java.util.Map<String, P3HashEntry> currentKeys
	) {
		return P3VariableEffectiveShape.resolveWildcardEntry(currentKeys);
	}

	/**
	 * Динамический сегмент .[$key] нормализуется в "*".
	 * Если явного wildcard нет, берём объединённую форму всех известных значений.
	 */
	private @Nullable P3HashEntry resolveDynamicHashEntry(
			@NotNull java.util.Map<String, P3HashEntry> currentKeys
	) {
		return P3VariableEffectiveShape.resolveDynamicHashEntry(currentKeys);
	}

	private @Nullable P3HashEntry resolveHashEntry(
			@NotNull java.util.Map<String, P3HashEntry> currentKeys,
			@NotNull String key
	) {
		return P3VariableEffectiveShape.resolveHashEntry(currentKeys, key);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> collectForeachElementKeys(
			@Nullable java.util.Map<String, P3HashEntry> collectionKeys
	) {
		return P3VariableEffectiveShape.collectForeachElementKeys(collectionKeys);
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveHashOperationKeys(
			@NotNull String sourceVarKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth
	) {
		if (maxDepth <= 0) return null;
		String[] parts = sourceVarKey.split("\\n", -1);
		if (parts.length < 3 || !"hashop".equals(parts[0])) return null;

		String operation = parts[1];
		String selfVarName = parts[2];
		String argVarName = parts.length >= 4 ? parts[3] : "";

		java.util.Map<String, P3HashEntry> selfKeys = resolveHashOperationVarKeys(selfVarName, visibleFiles, currentFile, currentOffset, maxDepth);
		if ("copy".equals(operation) || "select".equals(operation)) {
			return selfKeys;
		}

		java.util.Map<String, P3HashEntry> argKeys = !argVarName.isEmpty()
				? resolveHashOperationVarKeys(argVarName, visibleFiles, currentFile, currentOffset, maxDepth)
				: null;

		if ("union".equals(operation)) {
			if (selfKeys == null || selfKeys.isEmpty()) return argKeys;
			if (argKeys == null || argKeys.isEmpty()) return selfKeys;
			java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>(selfKeys);
			for (java.util.Map.Entry<String, P3HashEntry> entry : argKeys.entrySet()) {
				result.putIfAbsent(entry.getKey(), entry.getValue());
			}
			return result;
		}

		if ("intersection".equals(operation)) {
			if (selfKeys == null || selfKeys.isEmpty() || argKeys == null || argKeys.isEmpty()) return null;
			java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
			for (java.util.Map.Entry<String, P3HashEntry> entry : selfKeys.entrySet()) {
				if (argKeys.containsKey(entry.getKey())) {
					result.put(entry.getKey(), entry.getValue());
				}
			}
			return result.isEmpty() ? null : result;
		}

		if ("sub_mutation".equals(operation)) {
			if (argKeys == null || argKeys.isEmpty()) return null;
			java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
			for (String key : argKeys.keySet()) {
				result.put(key, new P3HashEntry("__deleted__"));
			}
			return result;
		}

		return selfKeys;
	}

	private @Nullable java.util.Map<String, P3HashEntry> resolveHashOperationVarKeys(
			@NotNull String varName,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			int maxDepth
	) {
		if (maxDepth <= 0) return null;
		P3ResolveResult result = resolveSourceChainResultForHashKeys(
				varName,
				visibleFiles,
				currentFile,
				currentOffset
		);
		if (result == null) return null;
		if ("table".equals(result.currentShape.className)
				&& result.currentShape.columns != null
				&& !result.currentShape.columns.isEmpty()) {
			return hashKeysFromColumns(result.currentShape.columns);
		}
		if (result.currentShape.hashKeys != null
				&& !result.currentShape.hashKeys.isEmpty()) {
			return result.currentShape.hashKeys;
		}
		return hashKeysFromResolvedElements(result.completionItems);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> hashKeysFromColumns(
			@Nullable java.util.List<String> columns
	) {
		return P3VariableEffectiveShape.hashKeysFromColumns(columns);
	}

	private static @Nullable P3HashEntry findHashEntryInResolvedChain(
			@Nullable java.util.Map<String, P3HashEntry> rootKeys,
			@NotNull String fieldPath
	) {
		if (rootKeys == null || rootKeys.isEmpty() || fieldPath.isEmpty()) return null;
		java.util.Map<String, P3HashEntry> currentKeys = unwrapWildcardOnlyKeys(rootKeys);
		P3HashEntry currentEntry = null;
		for (String segment : P3VariableAccessExpression.parse(fieldPath).segments) {
			if (currentKeys == null || currentKeys.isEmpty()) return null;
			currentEntry = currentKeys.get(segment);
			if (currentEntry == null) return null;
			currentKeys = currentEntry.nestedKeys != null ? unwrapWildcardOnlyKeys(currentEntry.nestedKeys) : null;
		}
		return currentEntry;
	}

	private static @NotNull java.util.Map<String, P3HashEntry> unwrapWildcardOnlyKeys(
			@NotNull java.util.Map<String, P3HashEntry> keys
	) {
		return P3VariableEffectiveShape.unwrapWildcardOnlyKeys(keys);
	}

	private static @NotNull java.util.Map<String, P3HashEntry> completionHashKeys(
			@NotNull java.util.Map<String, P3HashEntry> keys
	) {
		return P3VariableEffectiveShape.completionHashKeys(keys);
	}

	private static @NotNull P3HashEntry mergeP3HashEntry(
			@NotNull P3HashEntry oldInfo,
			@NotNull P3HashEntry newInfo
	) {
		return P3VariableEffectiveShape.mergeP3HashEntry(oldInfo, newInfo);
	}

	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findBuiltinInstanceProperty(
			@NotNull String className,
			@NotNull String propertyName
	) {
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getPropertiesForClass(className)) {
			if (property.name.equals(propertyName)) {
				return property;
			}
		}
		return null;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> mergeHashEntryMaps(
			@Nullable java.util.Map<String, P3HashEntry> oldMap,
			@Nullable java.util.Map<String, P3HashEntry> newMap
	) {
		return P3VariableEffectiveShape.mergeHashEntryMaps(oldMap, newMap);
	}

	/**
	 * Возвращает параметры метода в позиции offset, если @OPTIONS locals активны.
	 * Используется в contributor для фильтрации self.X при normal-контексте.
	 */
	public @Nullable java.util.Set<String> getMethodParamsAtOffset(
			@NotNull VirtualFile file, int offset) {
		CursorContext ctx = buildCursorContext(file, offset);
		if (ctx.method == null || ctx.text == null) return null;
		return getMethodParams(ctx.method, ctx.text);
	}

	public boolean hasLocalsAtOffset(@NotNull VirtualFile file, int offset) {
		return buildCursorContext(file, offset).hasLocals;
	}
	/**
	 * Строит строку пути из segments[from..to) через точку.
	 */
	private static @NotNull String buildFieldPath(@NotNull String[] segments, int from, int to) {
		StringBuilder sb = new StringBuilder();
		for (int i = from; i < to; i++) {
			if (i > from) sb.append('.');
			sb.append(segments[i]);
		}
		return sb.toString();
	}

	public @Nullable P3HashEntry findHashEntryForChain(
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(varKey);
		if (!expression.isNested()) return null;
		List<VirtualFile> visibleFiles = getVisibleFilesForCurrent(currentFile, currentOffset);
		P3ResolvedElement element = findCompletionElement(
				expression.parentChain,
				expression.lookupName,
				visibleFiles,
				currentFile,
				currentOffset
		);
		return element != null ? element.hashEntry : null;
	}

	private static @Nullable P3HashEntry findLastResolvedHashEntry(@NotNull P3ResolveResult result) {
		for (int i = result.resolvedSegments.size() - 1; i >= 0; i--) {
			P3HashEntry hashEntry = result.resolvedSegments.get(i).hashEntry;
			if (hashEntry != null && !P3VariableParser.isDeletedHashEntry(hashEntry)) {
				return hashEntry;
			}
		}
		return null;
	}

	/**
	 * Возвращает ровно тот P3HashEntry, из которого dot-completion показывает ключ.
	 * Навигация по ключу должна использовать этот же источник, а не заново угадывать target.
	 */
	public @Nullable P3HashEntry findCompletionHashKeyEntry(
			@NotNull String parentChain,
			@NotNull String keyName,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolvedElement element = findCompletionElement(parentChain, keyName, visibleFiles, currentFile, currentOffset);
		return element != null ? element.hashEntry : null;
	}

	public @Nullable P3ResolvedElement findCompletionElement(
			@NotNull String parentChain,
			@NotNull String keyName,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		if ("*".equals(keyName)) return null;
		List<P3ResolvedElement> elements = resolveCompletionElements(
				parentChain,
				visibleFiles,
				currentFile,
				currentOffset,
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ
		);
		for (P3ResolvedElement element : elements) {
			if (!keyName.equals(element.lookupName)) {
				continue;
			}
			if (element.hashEntry != null && P3VariableParser.isDeletedHashEntry(element.hashEntry)) {
				continue;
			}
			if (element.hasNavigationTarget) {
				return element;
			}
		}
		return null;
	}

	public @Nullable P3ResolvedSegment findResolvedSegment(
			@NotNull String fullChain,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				fullChain,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		if (result == null || result.resolvedSegments.isEmpty()) return null;
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		if (segment.hashEntry != null && P3VariableParser.isDeletedHashEntry(segment.hashEntry)) return null;
		return segment;
	}

	public @NotNull Map<String, P3HashEntry> resolveCompletionHashKeys(
			@NotNull String parentChain,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		List<P3ResolvedElement> elements = resolveCompletionElements(
				parentChain,
				visibleFiles,
				currentFile,
				currentOffset,
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		LinkedHashMap<String, P3HashEntry> result = new LinkedHashMap<>();
		for (P3ResolvedElement element : elements) {
			if (element.kind != P3ResolvedElement.Kind.HASH_KEY
					|| element.hashEntry == null
					|| P3VariableParser.isDeletedHashEntry(element.hashEntry)) {
				continue;
			}
			result.put(element.lookupName, element.hashEntry);
		}
		return result;
	}

	public @NotNull List<P3ResolvedElement> resolveCompletionElements(
			@NotNull String parentChain,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull P3ResolverContext.Mode mode,
			@NotNull P3ResolverContext.LookupMode lookupMode
	) {
		P3ResolverContext context = new P3ResolverContext(project, currentFile, currentOffset, visibleFiles, mode, lookupMode);
		return resolveCompletionElements(parentChain, context);
	}

	public @NotNull List<P3ResolvedElement> resolveCompletionElements(
			@NotNull String parentChain,
			@NotNull P3ResolverContext context
	) {
		P3ResolverContext completionContext = context.withCompletionItemsRequired(true);
		P3ResolveResult result = resolveChainResult(parentChain, completionContext);
		return result != null ? result.completionItems : java.util.Collections.emptyList();
	}

	public @NotNull List<P3ResolvedElement> resolveObjectMethodElements(
			@NotNull String receiverChain,
			@NotNull String methodName,
			@NotNull P3ResolverContext context
	) {
		P3ResolveResult receiverResult = resolveChainResult(
				receiverChain,
				context.withLookupMode(P3ResolverContext.LookupMode.READ)
		);
		if (receiverResult == null) {
			return java.util.Collections.emptyList();
		}

		P3ResolvedValueRef receiverValue = receiverResult.currentValue;
		String className = receiverResult.currentShape.className;
		if (className == null || className.isEmpty()) {
			return java.util.Collections.emptyList();
		}
		if (Parser3BuiltinMethods.isBuiltinClass(className)) {
			return resolveBuiltinObjectMethodElements(receiverChain, methodName, className, receiverValue.valueId);
		}

		List<VirtualFile> classSearchFiles =
				getScopeContextForRequest(context.currentFile, context.offset).getClassSearchFilesForClass(className);
		return resolveUserClassMethodElements(className, methodName, receiverValue.valueId, classSearchFiles);
	}

	private @NotNull List<P3ResolvedElement> resolveBuiltinObjectMethodElements(
			@NotNull String receiverChain,
			@NotNull String methodName,
			@NotNull String className,
			@NotNull P3ValueId receiverValueId
	) {
		ArrayList<P3ResolvedElement> result = new ArrayList<>();
		for (Parser3BuiltinMethods.BuiltinCallable method : Parser3BuiltinMethods.getMethodsForClass(className)) {
			if (!methodName.equals(method.name)) {
				continue;
			}
			result.add(P3ResolvedElement.builtin(
					methodName,
					P3ResolvedElement.Kind.BUILTIN_METHOD,
					className,
					receiverChain + "." + methodName
			));
		}
		return result;
	}

	private @NotNull List<P3ResolvedElement> resolveUserClassMethodElements(
			@NotNull String className,
			@NotNull String methodName,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles
	) {
		return resolveUserClassMethodElements(
				className,
				methodName,
				receiverValueId,
				visibleFiles,
				true,
				true,
				null,
				true,
				new HashSet<>()
		);
	}

	private @NotNull List<P3ResolvedElement> resolveUserClassMethodElements(
			@NotNull String className,
			@NotNull String methodName,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters,
			@Nullable P3MethodCallType methodCallType
	) {
		return resolveUserClassMethodElements(
				className,
				methodName,
				receiverValueId,
				visibleFiles,
				includeMethods,
				includeGetters,
				methodCallType,
				true
		);
	}

	private @NotNull List<P3ResolvedElement> resolveUserClassMethodElements(
			@NotNull String className,
			@NotNull String methodName,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters,
			@Nullable P3MethodCallType methodCallType,
			boolean shapeRequired
	) {
		return resolveUserClassMethodElements(
				className,
				methodName,
				receiverValueId,
				visibleFiles,
				includeMethods,
				includeGetters,
				methodCallType,
				shapeRequired,
				new HashSet<>()
		);
	}

	private @NotNull List<P3ResolvedElement> resolveUserClassMethodElements(
			@NotNull String className,
			@NotNull String methodName,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters,
			@Nullable P3MethodCallType methodCallType,
			boolean shapeRequired,
			@NotNull Set<String> visitedClasses
	) {
		if (!visitedClasses.add(className)) {
			return java.util.Collections.emptyList();
		}

		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		List<P3ClassDeclaration> visibleClassDecls = classIndex.findInFiles(className, visibleFiles);
		if (visibleClassDecls.isEmpty()) {
			return java.util.Collections.emptyList();
		}

		ArrayList<VirtualFile> classFiles = new ArrayList<>();
		for (P3ClassDeclaration declaration : visibleClassDecls) {
			if (!classFiles.contains(declaration.getFile())) {
				classFiles.add(declaration.getFile());
			}
		}

		ArrayList<P3ResolvedElement> result = new ArrayList<>();
		List<P3MethodDeclaration> methods = P3MethodIndex.getInstance(project).findInFiles(methodName, classFiles);
		for (P3MethodDeclaration method : methods) {
			if (!isMethodAllowedForResolverCall(method, methodCallType)) {
				continue;
			}
			boolean getter = method.isGetter();
			if (getter && !includeGetters) {
				continue;
			}
			if (!getter && !includeMethods) {
				continue;
			}
			String ownerClass = method.getOwnerClass();
			if (ownerClass != null && !className.equals(ownerClass)) {
				continue;
			}
			P3ResolvedShape methodShape = getter && shapeRequired
					? resolveGetterMethodShape(method, visibleFiles)
					: new P3ResolvedShape(
							method.getResultType() != null ? method.getResultType() : className,
							null,
							null,
							null
					);
			result.add(P3ResolvedElement.sourceBacked(
					methodName,
					getter ? P3ResolvedElement.Kind.GETTER : P3ResolvedElement.Kind.METHOD,
					methodShape,
					receiverValueId,
					getter ? P3Provenance.Kind.GETTER : P3Provenance.Kind.METHOD,
					method.getFile(),
					method.getOffset(),
					"@" + methodName
			));
		}
		if (!result.isEmpty()) {
			return result;
		}

		P3ClassDeclaration lastClassDeclaration = visibleClassDecls.get(visibleClassDecls.size() - 1);
		String baseClassName = lastClassDeclaration.getBaseClassName();
		if (baseClassName == null || baseClassName.isEmpty()) {
			return java.util.Collections.emptyList();
		}
		return resolveUserClassMethodElements(
				baseClassName,
				methodName,
				receiverValueId,
				visibleFiles,
				includeMethods,
				includeGetters,
				methodCallType,
				shapeRequired,
				visitedClasses
		);
	}

	/**
	 * Общий вход resolver-а для completion, navigation, documentation и type inference.
	 * Внешние compatibility API строят свои старые view поверх этого результата.
	 */
	public @Nullable P3ResolveResult resolveChainResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context
	) {
		return resolveChainResultCached(chain, context, null, true);
	}

	public @Nullable P3ResolveResult resolveChainResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@NotNull List<VirtualFile> classFiles
	) {
		return resolveChainResultCached(chain, context, classFiles, false);
	}

	private @Nullable P3ResolveResult resolveChainResultCached(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles,
			boolean allowAutouseClassAwareRetry
	) {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		String cacheKey = context.cacheKey(chain) + (classFiles != null
				? "\nclassFiles:" + classFilesCacheKey(classFiles)
				: "\nclassFiles:auto");
		P3ResolveResult cached = context.resolveCache.get(cacheKey);
		if (cached != null) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain request HIT"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry)
						+ " items=" + cached.completionItems.size()
						+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
			}
			return cached;
		}
		if (context.unresolvedCache.contains(cacheKey)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain request NULL-HIT"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry)
						+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
			}
			return null;
		}
		ChainResolveResultKey crossRequestKey = buildChainResolveResultKey(
				chain,
				context,
				classFiles,
				allowAutouseClassAwareRetry
		);
		P3ResolveResult crossRequestCached = getChainResolveResult(crossRequestKey);
		if (crossRequestCached != null) {
			context.resolveCache.put(cacheKey, crossRequestCached);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain crossRequest HIT"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry)
						+ " items=" + crossRequestCached.completionItems.size()
						+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
			}
			return crossRequestCached;
		}
		String resolvingKey = "resolveResult|" + context.currentFile.getPath() + "|" + context.offset + "|" + cacheKey;
		if (!context.resolvingVarKeys.add(resolvingKey)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain recursion SKIP"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry));
			}
			return null;
		}
		try {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain MISS start"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry));
			}
			P3ResolveResult result = resolveChainResultUncached(chain, context, classFiles);
			if (allowAutouseClassAwareRetry) {
				P3ResolveResult classAwareResult = resolveAutouseClassAwareChainResult(chain, context, result);
				if (isBetterResolveResult(context, result, classAwareResult)) {
					result = classAwareResult;
				}
			}
			if (result != null) {
				context.resolveCache.put(cacheKey, result);
				putChainResolveResult(crossRequestKey, result);
			} else {
				context.unresolvedCache.add(cacheKey);
			}
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.CACHE] resolveChain MISS end"
						+ " chain=" + chain
						+ " " + debugContext(context, classFiles, allowAutouseClassAwareRetry)
						+ " result=" + (result != null ? result.currentShape.className : "null")
						+ " items=" + (result != null ? result.completionItems.size() : 0)
						+ " requestCacheSize=" + context.resolveCache.size()
						+ " unresolvedCacheSize=" + context.unresolvedCache.size()
						+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
			}
			return result;
		} finally {
			context.resolvingVarKeys.remove(resolvingKey);
		}
	}

	private static @NotNull String debugContext(
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles,
			boolean allowAutouseClassAwareRetry
	) {
		return "file=" + context.currentFile.getName()
				+ " offset=" + context.offset
				+ " mode=" + context.mode
				+ " lookup=" + context.lookupMode
				+ " completionItemsRequired=" + context.completionItemsRequired
				+ " finalReadSegmentShapeRequired=" + context.finalReadSegmentShapeRequired
				+ " visibleFiles=" + context.visibleFiles.size()
				+ " classFiles=" + (classFiles != null ? classFiles.size() : "auto")
				+ " autouseRetry=" + allowAutouseClassAwareRetry;
	}

	private @Nullable P3ResolveResult resolveChainResultUncached(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles
	) {
		P3ResolveResult methodReceiverResult = resolveMethodCallReceiverResult(chain, context, classFiles);
		if (methodReceiverResult != null) {
			return methodReceiverResult;
		}
		if (shouldResolveFinalCallSegment(context)) {
			P3ResolveResult callResult = resolveCallChainResult(chain, context, classFiles);
			if (callResult != null) {
				return callResult;
			}
		}
		P3ResolveResult builtinStaticPropertyResult = buildBuiltinStaticPropertyResolveResult(chain, context);
		if (builtinStaticPropertyResult != null) {
			return withCompletionItemsIfRequested(chain, context, builtinStaticPropertyResult, null);
		}
		return resolveOccurrenceChainResult(chain, context, classFiles);
	}

	private @Nullable P3ResolveResult resolveAutouseClassAwareChainResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable P3ResolveResult directResult
	) {
		if (context.mode != P3ResolverContext.Mode.NAVIGATION
				&& context.mode != P3ResolverContext.Mode.COMPLETION) {
			return null;
		}
		if (directResult != null
				&& Parser3BuiltinMethods.isBuiltinClass(directResult.currentShape.className)
				&& (directResult.currentOccurrence == null || !directResult.currentOccurrence.isAdditiveShape())) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] skipAutouseClassAwareRetry builtin"
						+ " chain=" + chain
						+ " class=" + directResult.currentShape.className);
			}
			return null;
		}
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain);
		if (expression.root.equals(chain) || expression.root.isEmpty()) {
			return null;
		}
		if (shouldSkipAutouseRetryForResolvedNavigationMember(context, directResult, expression)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] skipAutouseClassAwareRetry resolvedMember"
						+ " chain=" + chain);
			}
			return null;
		}
		if (shouldSkipAutouseRetryForResolvedHashPathCompletion(context, directResult, expression)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] skipAutouseClassAwareRetry resolvedHashPath"
						+ " chain=" + chain);
			}
			return null;
		}

		P3ScopeContext scopeContext = getScopeContextForRequest(context.currentFile, context.offset);
		if (!scopeContext.hasAutouse()) {
			return null;
		}

		P3ResolveResult rootResult = resolveChainResultCached(
				expression.root,
				context.withCompletionItemsRequired(false),
				null,
				false
		);
		String className = rootResult != null ? rootResult.currentShape.className : null;
		if (!isUserClassResolveName(className)) {
			return null;
		}

		List<VirtualFile> classSearchFiles = scopeContext.getClassSearchFilesForClass(className);
		if (classSearchFiles.isEmpty()) {
			return null;
		}
		P3ResolveResult classAwareResult = resolveChainResultCached(
				chain,
				context,
				classSearchFiles,
				false
		);
		return isBetterResolveResult(context, directResult, classAwareResult) ? classAwareResult : null;
	}

	private static boolean shouldSkipAutouseRetryForResolvedNavigationMember(
			@NotNull P3ResolverContext context,
			@Nullable P3ResolveResult directResult,
			@NotNull P3VariableAccessExpression expression
	) {
		if (directResult == null
				|| context.mode != P3ResolverContext.Mode.NAVIGATION
				|| context.lookupMode != P3ResolverContext.LookupMode.READ
				|| context.completionItemsRequired
				|| context.finalReadSegmentShapeRequired) {
			return false;
		}
		P3ResolvedSegment finalSegment = lastResolvedSegmentForLookup(directResult, expression.leaf);
		return finalSegment != null
				&& isParser3ObjectMemberKind(finalSegment.kind)
				&& hasResolvedRealSegmentSource(finalSegment);
	}

	private static boolean shouldSkipAutouseRetryForResolvedHashPathCompletion(
			@NotNull P3ResolverContext context,
			@Nullable P3ResolveResult directResult,
			@NotNull P3VariableAccessExpression expression
	) {
		if (directResult == null
				|| context.mode != P3ResolverContext.Mode.COMPLETION
				|| context.lookupMode != P3ResolverContext.LookupMode.CALL
				|| !context.completionItemsRequired) {
			return false;
		}
		P3ResolvedSegment finalSegment = lastResolvedSegmentForLookup(directResult, expression.leaf);
		return finalSegment != null
				&& finalSegment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& finalSegment.hashEntry != null
				&& !P3VariableParser.isDeletedHashEntry(finalSegment.hashEntry);
	}

	private static boolean isBetterResolveResult(
			@NotNull P3ResolverContext context,
			@Nullable P3ResolveResult currentResult,
			@Nullable P3ResolveResult candidateResult
	) {
		if (candidateResult == null) return false;
		if (currentResult == null) return true;
		if (context.mode == P3ResolverContext.Mode.COMPLETION) return true;
		P3ResolvedSegment currentSegment = findLastNavigableResolvedSegment(currentResult);
		P3ResolvedSegment candidateSegment = findLastNavigableResolvedSegment(candidateResult);
		if (currentSegment == null && candidateSegment != null) return true;
		if (currentSegment != null
				&& currentSegment.hashEntry != null
				&& currentSegment.hashEntry.syntheticReadChain
				&& candidateSegment != null
				&& candidateSegment.hashEntry != null
				&& !candidateSegment.hashEntry.syntheticReadChain) {
			return true;
		}
		return false;
	}

	private static @Nullable P3ResolvedSegment findLastNavigableResolvedSegment(@Nullable P3ResolveResult result) {
		if (result == null) return null;
		for (int i = result.resolvedSegments.size() - 1; i >= 0; i--) {
			P3ResolvedSegment segment = result.resolvedSegments.get(i);
			if (segment.hashEntry != null && "__deleted__".equals(segment.hashEntry.className)) {
				continue;
			}
			if (hasResolvedNavigationSource(segment)) {
				return segment;
			}
		}
		return null;
	}

	private static boolean hasResolvedNavigationSource(@Nullable P3ResolvedSegment segment) {
		return segment != null && segment.hasNavigationTarget;
	}

	private static boolean isUserClassResolveName(@Nullable String className) {
		return className != null
				&& !className.isEmpty()
				&& !Parser3BuiltinMethods.isBuiltinClass(className)
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
	}

	private @Nullable P3ResolvedMethodResult resolveMethodResultForOwner(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3MethodDocTypeResolver resolver = P3MethodDocTypeResolver.getInstance(project);
		P3ResolvedMethodResult result = resolver.getMethodResolveResult(methodName, ownerClass, visibleFiles);
		if (result != null || !isUserClassResolveName(ownerClass)) {
			return result;
		}

		List<VirtualFile> classSearchFiles =
				getScopeContextForRequest(currentFile, currentOffset).getClassSearchFilesForClass(ownerClass);
		if (classSearchFiles.isEmpty() || sameVirtualFileList(visibleFiles, classSearchFiles)) {
			return null;
		}
		return resolver.getMethodResolveResult(methodName, ownerClass, classSearchFiles);
	}

	private static boolean sameVirtualFileList(
			@NotNull List<VirtualFile> left,
			@NotNull List<VirtualFile> right
	) {
		if (left.size() != right.size()) return false;
		for (int i = 0; i < left.size(); i++) {
			if (!Objects.equals(left.get(i), right.get(i))) return false;
		}
		return true;
	}

	private static @NotNull String classFilesCacheKey(@NotNull List<VirtualFile> classFiles) {
		StringBuilder key = new StringBuilder();
		for (VirtualFile file : classFiles) {
			if (key.length() > 0) key.append('|');
			key.append(file.getPath());
		}
		return key.toString();
	}

	private @Nullable P3ResolveResult resolveMethodCallReceiverResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles
	) {
		MethodCallReceiver receiver = parseMethodCallReceiver(chain);
		if (receiver == null) {
			return null;
		}

		String ownerClass = receiver.ownerClass;
		P3ResolveResult receiverChainResult = null;
		if (receiver.receiverChain != null && !receiver.receiverChain.isEmpty()) {
			P3ResolverContext receiverContext = context.withLookupMode(P3ResolverContext.LookupMode.READ)
					.withFinalReadSegmentShapeRequired(true);
			receiverChainResult = classFiles != null
					? resolveChainResult(receiver.receiverChain, receiverContext, classFiles)
					: resolveChainResult(receiver.receiverChain, receiverContext);
			if (receiverChainResult == null) {
				return null;
			}
			ownerClass = receiverChainResult.currentShape.className;
			if (ownerClass == null || ownerClass.isEmpty()
					|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(ownerClass)) {
				return null;
			}
		} else if (ownerClass == null) {
			P3ClassDeclaration currentClass =
					getScopeContextForRequest(context.currentFile, context.offset).getCurrentClass();
			ownerClass = currentClass != null && !currentClass.isMainClass()
					? currentClass.getName()
					: null;
		}

		P3ResolvedMethodResult methodResult = resolveMethodResultForOwner(
				receiver.methodName,
				ownerClass,
				context.visibleFiles,
				context.currentFile,
				context.offset
		);
		if (methodResult == null) {
			return null;
		}

		P3ResolvedValueRef ref = methodResult.valueRef;
		P3ResolveResult result = new P3ResolveResult(
				chain,
				ref.shape,
				ref.valueId,
				ref.provenance,
				receiverChainResult != null ? receiverChainResult.currentValue : null,
				null,
				receiverChainResult != null ? receiverChainResult.resolvedSegments : java.util.Collections.emptyList(),
				java.util.Collections.emptyList(),
				receiverChainResult != null ? receiverChainResult.diagnostics : java.util.Collections.emptyList()
		);
		if (!context.completionItemsRequired) {
			return result;
		}
		Map<String, P3HashEntry> completionHashKeys = ref.shape.hashKeys != null
				? ref.shape.hashKeys
				: java.util.Collections.emptyMap();
		P3CompletionElementsResult completionResult = buildResolvedCompletionElements(
				chain,
				context.currentFile,
				context,
				null,
				completionHashKeys,
				result
		);
		return result.withCompletionItemsAndDiagnostics(
				completionResult.elements,
				completionResult.diagnostics
		);
	}

	private @NotNull P3ResolveResult withCompletionItemsIfRequested(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult result,
			@Nullable ChainResolveInfo chainInfo
	) {
		if (!context.completionItemsRequired || !canBuildResolvedCompletionItems(result, context)) {
			return result;
		}
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		Map<String, P3HashEntry> hashKeys = result.currentShape.hashKeys != null
				? result.currentShape.hashKeys
				: java.util.Collections.emptyMap();
		P3CompletionElementsResult completionResult = buildResolvedCompletionElements(
				chain,
				context.currentFile,
				context,
				chainInfo,
				hashKeys,
				result
		);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] withCompletionItemsIfRequested chain=" + chain
					+ " items=" + completionResult.elements.size()
					+ " diagnostics=" + completionResult.diagnostics.size()
					+ " hashKeys=" + hashKeys.size()
					+ " elapsed=" + (System.currentTimeMillis() - startTime) + "ms");
		}
		return result.withCompletionItemsAndDiagnostics(
				completionResult.elements,
				completionResult.diagnostics
		);
	}

	private static @Nullable MethodCallReceiver parseMethodCallReceiver(@NotNull String chain) {
		if (chain.isEmpty()) return null;
		int close = chain.length() - 1;
		char closeChar = chain.charAt(close);
		char openChar;
		if (closeChar == ']') {
			openChar = '[';
		} else if (closeChar == ')') {
			openChar = '(';
		} else if (closeChar == '}') {
			openChar = '{';
		} else {
			return null;
		}
		int open = findMatchingOpenBracket(chain, close, openChar, closeChar);
		if (open <= 0) return null;

		String callHead = chain.substring(0, open).trim();
		if (callHead.isEmpty()) return null;
		if (callHead.contains("::")) {
			return null;
		}

		int dot = Parser3ChainUtils.findLastTopLevelDot(callHead);
		if (dot >= 0) {
			String receiverChain = callHead.substring(0, dot);
			String methodName = callHead.substring(dot + 1);
			return isValidMethodCallName(methodName)
					? new MethodCallReceiver(receiverChain, methodName, null)
					: null;
		}

		int colon = callHead.indexOf(':');
		if (colon > 0 && colon < callHead.length() - 1) {
			String ownerClass = callHead.substring(0, colon);
			String methodName = callHead.substring(colon + 1);
			return isValidMethodCallName(methodName)
					? new MethodCallReceiver(null, methodName, ownerClass)
					: null;
		}

		return isValidMethodCallName(callHead)
				? new MethodCallReceiver(null, callHead, null)
				: null;
	}

	private static int findMatchingOpenBracket(
			@NotNull String text,
			int closeOffset,
			char openChar,
			char closeChar
	) {
		int depth = 0;
		for (int i = closeOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == closeChar) {
				depth++;
			} else if (ch == openChar) {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

	private static boolean isValidMethodCallName(@NotNull String methodName) {
		if (methodName.isEmpty()) return false;
		for (int i = 0; i < methodName.length(); i++) {
			char ch = methodName.charAt(i);
			if (!(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-')) {
				return false;
			}
		}
		return true;
	}

	private static final class MethodCallReceiver {
		final @Nullable String receiverChain;
		final @NotNull String methodName;
		final @Nullable String ownerClass;

		MethodCallReceiver(
				@Nullable String receiverChain,
				@NotNull String methodName,
				@Nullable String ownerClass
		) {
			this.receiverChain = receiverChain;
			this.methodName = methodName;
			this.ownerClass = ownerClass;
		}
	}

	private static boolean shouldResolveFinalCallSegment(@NotNull P3ResolverContext context) {
		return context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& context.mode != P3ResolverContext.Mode.COMPLETION;
	}

	private @Nullable P3ResolveResult resolveCallChainResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles
	) {
		if (context.lookupMode != P3ResolverContext.LookupMode.CALL) {
			return null;
		}
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain);
		if (expression.parentChain == null || expression.leaf.isEmpty()) {
			return null;
		}

		String receiverChain = expression.parentChain;
		String methodName = expression.leaf;
		P3ResolverContext receiverContext = context.withLookupMode(P3ResolverContext.LookupMode.READ)
				.withFinalReadSegmentShapeRequired(true);
		P3ResolveResult receiverResult = classFiles != null
				? resolveChainResult(receiverChain, receiverContext, classFiles)
				: resolveChainResult(receiverChain, receiverContext);
		if (receiverResult == null) {
			return null;
		}

		List<P3ResolvedElement> methods = resolveObjectMethodElements(receiverChain, methodName, context);
		if (methods.isEmpty()) {
			return null;
		}
		P3ResolvedElement method = methods.get(0);
		ArrayList<P3ResolvedSegment> segments = new ArrayList<>(receiverResult.resolvedSegments);
		segments.add(new P3ResolvedSegment(
				method.lookupName,
				method.kind,
				method.shape,
				method.valueId,
				method.provenance,
				method.hashEntry
		));
		return new P3ResolveResult(
				chain,
				method.shape,
				method.valueId,
				method.provenance,
				receiverResult.currentValue,
				receiverResult.currentOccurrence,
				segments,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
	}

	/**
	 * Occurrence-first evaluator для цепочек, где receiver и каждый следующий segment уже доказаны shape-ом
	 * предыдущего значения. Старые API получают ChainResolveInfo только как внешний view над этим результатом.
	 */
	private @Nullable P3ResolveResult resolveOccurrenceChainResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> classFiles
	) {
		long totalStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult START"
					+ " chain=" + chain
					+ " root=" + expression.root
					+ " segments=" + expression.segments.size()
					+ " " + debugContext(context, classFiles, false));
		}
		if (expression.segments.isEmpty()) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult EMPTY"
						+ " chain=" + chain
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return null;
		}
		long rootStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		VariableCompletionInfo rootInfo = resolveKnownRootInfo(expression.root, context);
		if (rootInfo == null) {
			rootInfo = resolveKnownRootHashPathInfo(expression, context);
		}
		if (rootInfo == null) {
			rootInfo = resolveCurrentRootHashKeysInfo(expression.root, context);
		}
		if (rootInfo == null) {
			rootInfo = resolveRootVariableCompletionInfoInternal(
					expression.root,
					context.visibleFiles,
					context.currentFile,
					context.offset,
					new java.util.HashSet<>(),
					context.resolvingVarKeys,
					context.rootCompletionShapeFastPath,
					context.mode == P3ResolverContext.Mode.COMPLETION
							&& context.lookupMode == P3ResolverContext.LookupMode.CALL
							&& context.completionItemsRequired
			);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult rootInfo"
					+ " chain=" + chain
					+ " found=" + (rootInfo != null)
					+ " class=" + (rootInfo != null ? rootInfo.variable.className : "null")
					+ " varKey=" + (rootInfo != null ? rootInfo.variable.varKey : "null")
					+ " file=" + (rootInfo != null ? rootInfo.variable.file.getName() : "null")
					+ " offset=" + (rootInfo != null ? rootInfo.variable.offset : -1)
					+ " elapsed=" + (System.currentTimeMillis() - rootStart) + "ms");
		}
		if (rootInfo == null) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult NO_ROOT"
						+ " chain=" + chain
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return null;
		}
		if (isKnownRootShapeRequest(expression, context)) {
			P3ResolveResult result = buildKnownRootResolveResult(chain, rootInfo);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] rootCompletionFastResult chain=" + chain
						+ " class=" + result.currentShape.className
						+ " columns=" + (result.currentShape.columns != null ? result.currentShape.columns.size() : 0)
						+ " hashKeys=" + (result.currentShape.hashKeys != null ? result.currentShape.hashKeys.size() : 0));
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult TOTAL"
						+ " chain=" + chain
						+ " route=knownRootShape"
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return result;
		}
		if (shouldUseRootCompletionShapeResult(expression, context, rootInfo)) {
			P3ResolveResult result = buildKnownRootResolveResult(chain, rootInfo);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] rootCompletionShapeFastResult chain=" + chain
						+ " class=" + result.currentShape.className
						+ " columns=" + (result.currentShape.columns != null ? result.currentShape.columns.size() : 0)
						+ " hashKeys=" + (result.currentShape.hashKeys != null ? result.currentShape.hashKeys.size() : 0));
			}
			P3ResolveResult withItems = withCompletionItemsIfRequested(chain, context, result, null);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult TOTAL"
						+ " chain=" + chain
						+ " route=rootCompletionShape"
						+ " items=" + withItems.completionItems.size()
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return withItems;
		}
		P3ResolveResult rootHashPathResult = resolveKnownRootHashPathCompletionResult(chain, expression, context, rootInfo);
		if (rootHashPathResult != null) {
			P3ResolveResult withItems = withCompletionItemsIfRequested(chain, context, rootHashPathResult, null);
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult TOTAL"
						+ " chain=" + chain
						+ " route=rootHashPathShape"
						+ " items=" + withItems.completionItems.size()
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return withItems;
		}

		long rootOccurrenceStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3VariableOccurrence rootOccurrence = findOccurrenceForVariable(context, rootInfo.variable);
		P3Provenance getterProvenance = findGetterRootProvenanceForVariable(expression.root, context, rootInfo.variable);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult rootOccurrence"
					+ " chain=" + chain
					+ " occurrence=" + (rootOccurrence != null)
					+ " getter=" + (getterProvenance != null)
					+ " elapsed=" + (System.currentTimeMillis() - rootOccurrenceStart) + "ms");
		}
		P3Provenance currentProvenance = getterProvenance != null
				? getterProvenance
				: rootOccurrence != null
				? rootOccurrence.provenance
				: new P3Provenance(
						P3Provenance.Kind.VARIABLE,
						rootInfo.variable.file,
						rootInfo.variable.offset,
						rootInfo.variable.varKey,
						false
				);
		P3ValueId currentValueId = rootOccurrence != null
				? rootOccurrence.valueId
				: P3ValueId.variable(
						rootInfo.variable.varKey,
						rootInfo.variable.file,
						rootInfo.variable.offset,
						rootInfo.variable.ownerClass,
						null
		);
		long rootValueStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3ResolvedValue rootResolvedValue = resolveRootValueForOccurrence(rootInfo.variable, context);
		Map<String, P3HashEntry> rootInfoHashKeys = rootResolvedValue.hashKeys != null && !rootResolvedValue.hashKeys.isEmpty()
				? withoutSyntheticReadChainKeys(rootInfo.hashKeys)
				: rootInfo.hashKeys;
		Map<String, P3HashEntry> rootHashKeys = hasHashOperationSource(rootInfo.variable)
				? rootInfoHashKeys != null ? rootInfoHashKeys : rootResolvedValue.hashKeys
				: canCarryHashShape(rootResolvedValue.className)
				? mergeHashEntryMaps(rootResolvedValue.hashKeys, rootInfoHashKeys)
				: rootResolvedValue.hashKeys;
		if ((rootHashKeys == null || rootHashKeys.isEmpty())
				&& expression.segments.size() > 1
				&& rootInfoHashKeys != null
				&& !rootInfoHashKeys.isEmpty()) {
			rootHashKeys = rootInfoHashKeys;
		}
		P3ResolvedShape currentShape = new P3ResolvedShape(
				rootResolvedValue.className,
				rootResolvedValue.columns != null ? rootResolvedValue.columns : rootInfo.columns,
				rootResolvedValue.columnShape != null ? rootResolvedValue.columnShape : rootInfo.columnShape,
				rootHashKeys
		);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult rootValue"
					+ " chain=" + chain
					+ " class=" + rootResolvedValue.className
					+ " columns=" + (rootResolvedValue.columns != null ? rootResolvedValue.columns.size() : 0)
					+ " hashKeys=" + (rootHashKeys != null ? rootHashKeys.size() : 0)
					+ " elapsed=" + (System.currentTimeMillis() - rootValueStart) + "ms");
		}
		Map<String, P3HashEntry> iteratorValueKeys =
				resolveCurrentFileIteratorValueHashKeys(rootOccurrence, rootInfo.variable, context);
		if (iteratorValueKeys != null && !iteratorValueKeys.isEmpty()) {
			currentShape = new P3ResolvedShape(
					canCarryHashShape(currentShape.className) ? currentShape.className : "hash",
					currentShape.columns,
					currentShape.columnShape,
					mergeHashEntryMaps(currentShape.hashKeys, iteratorValueKeys)
			);
		}
		if (expression.segments.size() == 1 && isUnderdeterminedOccurrenceShape(currentShape)) {
			P3ResolveResult underdeterminedResult = new P3ResolveResult(
					chain,
					currentShape,
					currentValueId,
					currentProvenance,
					rootOccurrence,
					java.util.Collections.emptyList(),
					java.util.Collections.emptyList()
			);
			if (context.mode == P3ResolverContext.Mode.NAVIGATION && underdeterminedResult.hasNavigationTarget) {
				return underdeterminedResult;
			}
			if (context.mode == P3ResolverContext.Mode.TYPE_INFERENCE) {
				return underdeterminedResult;
			}
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult UNDERDETERMINED"
						+ " chain=" + chain
						+ " class=" + currentShape.className
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return null;
		}
		ArrayList<P3ResolvedSegment> resolvedSegments = new ArrayList<>();
		ArrayList<P3ResolverDiagnostic> diagnostics = new ArrayList<>();
		P3ResolvedValueRef receiverValue = null;
		P3HashEntry currentEntry = null;

		long segmentsStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		for (int i = 1; i < expression.segments.size(); i++) {
			long segmentStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			String lookupName = expression.segments.get(i);
			if (lookupName == null || lookupName.isEmpty()) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult EMPTY_SEGMENT"
							+ " chain=" + chain
							+ " segmentIndex=" + i
							+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
				}
				return null;
			}
			String currentChain = String.join(".", expression.segments.subList(0, i + 1));
			String parentChain = String.join(".", expression.segments.subList(0, i));
			P3ResolverContext segmentContext = i == expression.segments.size() - 1
					? context
					: context.withLookupMode(P3ResolverContext.LookupMode.READ);
			receiverValue = new P3ResolvedValueRef(
					parentChain,
					currentShape,
					currentValueId,
					currentProvenance,
					i == 1 ? rootOccurrence : null
			);
			P3ResolvedSegment resolvedSegment = resolveOccurrenceSegment(
					currentChain,
					lookupName,
					isDynamicAccessSegment(expression, i),
					currentShape,
					currentValueId,
					currentProvenance,
					rootInfo.variable,
					currentEntry,
					segmentContext
			);
			P3ResolvedSegment objectMemberSegment = resolveObjectMemberOccurrenceSegment(
					parentChain,
					lookupName,
					currentShape,
					currentValueId,
					currentProvenance,
					classFiles,
					segmentContext,
					i < expression.segments.size() - 1
			);
			resolvedSegment = selectResolvedSegmentWinner(resolvedSegment, objectMemberSegment, diagnostics);
			if (resolvedSegment == null) {
				if (DEBUG_PERF) {
					System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult SEGMENT_MISS"
							+ " chain=" + chain
							+ " currentChain=" + currentChain
							+ " lookup=" + lookupName
							+ " parentClass=" + currentShape.className
							+ " elapsed=" + (System.currentTimeMillis() - segmentStart) + "ms"
							+ " total=" + (System.currentTimeMillis() - totalStart) + "ms");
				}
				return null;
			}
			resolvedSegments.add(resolvedSegment);
			currentShape = resolvedSegment.shape;
			currentValueId = resolvedSegment.valueId;
			currentProvenance = resolvedSegment.provenance;
			currentEntry = resolvedSegment.hashEntry;
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult segment"
						+ " chain=" + chain
						+ " currentChain=" + currentChain
						+ " lookup=" + lookupName
						+ " kind=" + resolvedSegment.kind
						+ " class=" + currentShape.className
						+ " columns=" + (currentShape.columns != null ? currentShape.columns.size() : 0)
						+ " hashKeys=" + (currentShape.hashKeys != null ? currentShape.hashKeys.size() : 0)
						+ " elapsed=" + (System.currentTimeMillis() - segmentStart) + "ms");
			}
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult segmentsDone"
					+ " chain=" + chain
					+ " segments=" + Math.max(0, expression.segments.size() - 1)
					+ " elapsed=" + (System.currentTimeMillis() - segmentsStart) + "ms");
		}

		P3ResolveResult result = new P3ResolveResult(
				chain,
				currentShape,
				currentValueId,
				currentProvenance,
				receiverValue,
				rootOccurrence,
				resolvedSegments,
				java.util.Collections.emptyList(),
				diagnostics
		);
		long parentElementStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3ResolveResult parentElementResult = buildResultFromParentCompletionElement(chain, context, result, classFiles);
		if (parentElementResult != null) {
			result = parentElementResult;
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult parentElement"
					+ " chain=" + chain
					+ " replaced=" + (parentElementResult != null)
					+ " elapsed=" + (System.currentTimeMillis() - parentElementStart) + "ms");
		}
		ChainResolveInfo occurrenceChainInfo = buildOccurrenceChainInfoView(result, rootInfo.variable);
		if (!context.completionItemsRequired) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult TOTAL"
						+ " chain=" + chain
						+ " route=noCompletionItems"
						+ " result=" + result.currentShape.className
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return result;
		}
		Map<String, P3HashEntry> completionHashKeys = result.currentShape.hashKeys != null
				? result.currentShape.hashKeys
				: java.util.Collections.emptyMap();
		if (completionHashKeys.isEmpty()
				&& !hasCompletionColumns(result)
				&& !canBuildResolvedCompletionItems(result, context)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult NO_COMPLETION_SHAPE"
						+ " chain=" + chain
						+ " class=" + result.currentShape.className
						+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
			}
			return null;
		}
		long completionStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3CompletionElementsResult completionResult = buildResolvedCompletionElements(
				chain,
				context.currentFile,
				context,
				occurrenceChainInfo,
				completionHashKeys,
				result
		);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult completionItems"
					+ " chain=" + chain
					+ " items=" + completionResult.elements.size()
					+ " diagnostics=" + completionResult.diagnostics.size()
					+ " hashKeys=" + completionHashKeys.size()
					+ " elapsed=" + (System.currentTimeMillis() - completionStart) + "ms");
			System.out.println("[P3VarIndex.PERF] resolveOccurrenceChainResult TOTAL"
					+ " chain=" + chain
					+ " route=completionItems"
					+ " result=" + result.currentShape.className
					+ " items=" + completionResult.elements.size()
					+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
		}
		return result.withCompletionItemsAndDiagnostics(
				completionResult.elements,
				completionResult.diagnostics
		);
	}

	private @Nullable VariableCompletionInfo resolveKnownRootInfo(
			@NotNull String root,
			@NotNull P3ResolverContext context
	) {
		if (context.mode != P3ResolverContext.Mode.COMPLETION) {
			return null;
		}
		VisibleVariable knownVariable = context.knownRootVariables.get(root);
		if (knownVariable == null) {
			return null;
		}
		if (context.rootCompletionShapeFastPath && shouldUseFastRootCompletionInfo(
				knownVariable,
				context.visibleFiles,
				context.currentFile,
				context.offset
		)) {
			return fastRootCompletionInfoFromKnownVariable(knownVariable);
		}
		if (context.rootCompletionShapeFastPath
				&& context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& context.completionItemsRequired
				&& shouldUseCurrentRootHashKeysForCallCompletion(knownVariable, context.currentFile)) {
			return fastRootCompletionInfoFromKnownVariable(knownVariable);
		}
		if (context.completionItemsRequired) {
			return null;
		}
		return analyzeResolvedVariableInternal(
				knownVariable,
				context.visibleFiles,
				context.currentFile,
				context.offset,
				context.visitedValues,
				context.resolvingVarKeys
		);
	}

	private @Nullable VariableCompletionInfo resolveKnownRootHashPathInfo(
			@NotNull P3VariableAccessExpression expression,
			@NotNull P3ResolverContext context
	) {
		if (expression.segments.size() <= 1
				|| context.mode != P3ResolverContext.Mode.COMPLETION
				|| context.lookupMode != P3ResolverContext.LookupMode.CALL
				|| !context.completionItemsRequired
				|| !context.rootCompletionShapeFastPath) {
			return null;
		}
		VisibleVariable knownVariable = context.knownRootVariables.get(expression.root);
		if (knownVariable == null) {
			knownVariable = findVariableInCurrentFileRaw(expression.root, context.currentFile, context.offset);
		}
		if (knownVariable == null || isTrivialUnknownVariable(knownVariable)) return null;
		Map<String, P3HashEntry> hashKeys = knownVariable.hashKeys;
		P3HashEntry entry = hashKeys != null ? hashKeys.get(expression.segments.get(1)) : null;
		if (entry == null) {
			hashKeys = currentFileGraphRootHashKeys(expression.root, context);
			entry = hashKeys != null ? hashKeys.get(expression.segments.get(1)) : null;
		}
		if (entry == null || P3VariableParser.isDeletedHashEntry(entry)) return null;
		VisibleVariable graphVariable = new VisibleVariable(
				knownVariable.varKey,
				knownVariable.cleanName,
				"hash",
				knownVariable.ownerClass,
				knownVariable.file,
				knownVariable.offset,
				knownVariable.columns,
				knownVariable.columnShape,
				knownVariable.sourceVarKey,
				null,
				null,
				hashKeys,
				null,
				false,
				knownVariable.isLocal,
				knownVariable.isMethodParam,
				null
		);
		return fastRootCompletionInfoFromKnownVariable(graphVariable);
	}

	private @Nullable VariableCompletionInfo resolveCurrentRootHashKeysInfo(
			@NotNull String root,
			@NotNull P3ResolverContext context
	) {
		if (context.mode != P3ResolverContext.Mode.COMPLETION
				|| context.lookupMode != P3ResolverContext.LookupMode.CALL
				|| !context.completionItemsRequired
				|| !context.rootCompletionShapeFastPath) {
			return null;
		}
		VisibleVariable variable = context.knownRootVariables.get(root);
		if (variable == null) {
			variable = findVariableInCurrentFileRaw(root, context.currentFile, context.offset);
		}
		if (variable == null
				|| !canUseCurrentRootGraphHashKeysForCallCompletion(variable, context.currentFile)) {
			return null;
		}
		String sourceRoot = P3VariableAccessExpression.parse(variable.sourceRef.expressionOrLegacy()).root;
		if (sourceRoot.isEmpty()
				|| findVariableInCurrentFileRaw(sourceRoot, context.currentFile, context.offset) == null) {
			return null;
		}
		Map<String, P3HashEntry> hashKeys = variable.hashKeys;
		if (hashKeys == null || hashKeys.isEmpty()) {
			hashKeys = currentFileGraphRootHashKeys(root, context);
		}
		if (hashKeys == null || hashKeys.isEmpty() || isWildcardOnlyHashKeys(hashKeys, variable)) {
			return null;
		}
		VisibleVariable graphVariable = new VisibleVariable(
				variable.varKey,
				variable.cleanName,
				"hash",
				variable.ownerClass,
				variable.file,
				variable.offset,
				variable.columns,
				variable.columnShape,
				variable.sourceVarKey,
				null,
				null,
				hashKeys,
				null,
				false,
				variable.isLocal,
				variable.isMethodParam,
				null
		);
		return fastRootCompletionInfoFromKnownVariable(graphVariable);
	}

	private @Nullable Map<String, P3HashEntry> currentFileGraphRootHashKeys(
			@NotNull String root,
			@NotNull P3ResolverContext context
	) {
		CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
		P3ValueGraph graph = buildCurrentFileValueGraph(
				cursorContext,
				context.currentFile,
				context.offset,
				true);
		Map<String, P3HashEntry> hashKeys = graph.valueShape(root).toHashKeys(context.currentFile);
		return hashKeys != null && !hashKeys.isEmpty() ? hashKeys : null;
	}

	private boolean shouldUseFastRootCompletionInfo(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		if (isSnapshotWildcardSource(variable)) {
			return false;
		}
		if (canUseKnownRootCompletionShapeFastPath(variable)) {
			VariableCompletionInfo fastInfo = fastRootCompletionInfoFromKnownVariable(variable);
			P3ResolvedShape fastShape = fastInfo.resolvedElement != null ? fastInfo.resolvedElement.shape : null;
			if (fastInfo.appendDot || hasConcreteRootCompletionShape(fastShape)) {
				return true;
			}
		}
		return variable.sourceRef.isPlainChain()
				&& variable.sourceRef.isWildcardChain()
				&& (variable.className == null
				|| variable.className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(variable.className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(variable.className)
				|| Parser3BuiltinMethods.isBuiltinClass(variable.className))
				&& (variable.columns == null || variable.columns.isEmpty())
				&& (variable.hashKeys == null || variable.hashKeys.isEmpty())
				&& !sourceRootHasCheapCompletionShape(variable, visibleFiles, currentFile, currentOffset);
	}

	private static boolean canUseKnownRootCompletionShapeFastPath(@NotNull VisibleVariable variable) {
		if (variable.needsTypeResolve()) {
			return false;
		}
		if (isSyntheticReadChainOnly(variable)) {
			return true;
		}
		if (variable.sourceRef.isPlainChain()
				&& !variable.sourceRef.isSnapshot()
				&& variable.sourceRef.expressionOrLegacy().contains(".")
				&& hasConcreteKnownRootHashKeys(variable)) {
			return true;
		}
		if (variable.hashSourceVars != null && !variable.hashSourceVars.isEmpty()) {
			return false;
		}
		return !variable.sourceRef.isPresent();
	}

	private static boolean hasConcreteKnownRootHashKeys(@NotNull VisibleVariable variable) {
		if (variable.hashKeys == null
				|| variable.hashKeys.isEmpty()
				|| isWildcardOnlyHashKeys(variable.hashKeys, variable)) {
			return false;
		}
		for (P3HashEntry entry : variable.hashKeys.values()) {
			if (entry == null
					|| P3VariableParser.isDeletedHashEntry(entry)
					|| entry.sourceVarKey != null
					|| entry.methodName != null
					|| entry.targetClassName != null
					|| entry.receiverVarKey != null) {
				return false;
			}
		}
		return true;
	}

	private static boolean shouldUseCurrentForeachRootHashKeysForCallCompletion(
			@NotNull VisibleVariable variable,
			@NotNull VirtualFile currentFile
	) {
		return variable.file.equals(currentFile)
				&& !variable.isMethodParam
				&& variable.sourceRef.isForeachScoped()
				&& variable.hashKeys != null
				&& !variable.hashKeys.isEmpty()
				&& !isWildcardOnlyHashKeys(variable.hashKeys, variable);
	}

	private static boolean shouldUseCurrentRootHashKeysForCallCompletion(
			@NotNull VisibleVariable variable,
			@NotNull VirtualFile currentFile
	) {
		return variable.file.equals(currentFile)
				&& !variable.isMethodParam
				&& "hash".equals(variable.className)
				&& variable.hashKeys != null
				&& !variable.hashKeys.isEmpty()
				&& !isWildcardOnlyHashKeys(variable.hashKeys, variable);
	}

	private static boolean canUseCurrentRootGraphHashKeysForCallCompletion(
			@NotNull VisibleVariable variable,
			@NotNull VirtualFile currentFile
	) {
		return variable.file.equals(currentFile)
				&& !variable.isMethodParam
				&& variable.sourceRef.isPlainChain()
				&& !variable.sourceRef.isSnapshot()
				&& !variable.sourceRef.isWildcardChain();
	}

	private static boolean isSnapshotWildcardSource(@NotNull VisibleVariable variable) {
		return variable.sourceRef.isSnapshot() && variable.sourceRef.isWildcardChain();
	}

	private boolean sourceRootHasCheapCompletionShape(
			@NotNull VisibleVariable variable,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		String source = variable.sourceRef.expressionOrLegacy();
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(source);
		if (expression.segments.isEmpty()) {
			return false;
		}
		int lookupOffset = variable.sourceRef.isSnapshot() && variable.sourceRef.lookupOffset >= 0
				? variable.sourceRef.lookupOffset
				: currentOffset;
		VisibleVariable sourceRoot = findRawVisibleVariable(expression.root, visibleFiles, currentFile, lookupOffset);
		if (sourceRoot == null) {
			return false;
		}
		if (sourceRoot.columns != null && !sourceRoot.columns.isEmpty()) {
			return true;
		}
		if (sourceRoot.hashKeys != null && !sourceRoot.hashKeys.isEmpty()) {
			return true;
		}
		if (!sourceRoot.sourceRef.isPresent()
				&& ("hash".equals(sourceRoot.className) || "table".equals(sourceRoot.className))) {
			return true;
		}
		return sourceRoot.sourceRef.isHashOperation() || sourceRoot.sourceRef.isTableOperation();
	}

	private static @NotNull VariableCompletionInfo fastRootCompletionInfoFromKnownVariable(
			@NotNull VisibleVariable variable
	) {
		String className = variable.className != null && !variable.className.isEmpty()
				? variable.className
				: P3VariableFileIndex.UNKNOWN_TYPE;
		Map<String, P3HashEntry> hashKeys = variable.hashKeys;
		boolean hashWithKeys = hashKeys != null
				&& !hashKeys.isEmpty()
				&& !isWildcardOnlyHashKeys(hashKeys, variable);
		if (hashWithKeys && (className == null
				|| className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className))) {
			className = "hash";
		}
		VisibleVariable completionVariable = variable;
		if (!className.equals(variable.className)) {
			completionVariable = new VisibleVariable(
					variable.varKey,
					variable.cleanName,
					className,
					variable.ownerClass,
					variable.file,
					variable.offset,
					variable.columns,
					variable.sourceVarKey,
					variable.methodName,
					variable.targetClassName,
					hashWithKeys ? hashKeys : variable.hashKeys,
					variable.hashSourceVars,
					variable.isAdditive,
					variable.receiverVarKey
			);
		}
		boolean tableWithColumns = "table".equals(className)
				&& variable.columns != null
				&& !variable.columns.isEmpty();
		boolean dateWithFields = "date".equals(className);
		P3ResolvedShape shape = new P3ResolvedShape(
				className,
				variable.columns,
				variable.columnShape,
				hashWithKeys ? hashKeys : null,
				variable.sourceVarKey,
				variable.hashSourceVars,
				variable.methodName,
				variable.targetClassName,
				variable.receiverVarKey
		);
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				variable.file,
				variable.offset,
				variable.varKey,
				false
		);
		P3ResolvedElement resolvedElement = new P3ResolvedElement(
				variable.cleanName,
				P3ResolvedElement.Kind.VARIABLE,
				shape,
				P3ValueId.variable(variable.varKey, variable.file, variable.offset, variable.ownerClass, null),
				provenance,
				null
		);
		return new VariableCompletionInfo(
				completionVariable,
				variable.columns,
				variable.columnShape,
				hashWithKeys ? hashKeys : null,
				tableWithColumns || hashWithKeys || dateWithFields,
				resolvedElement
		);
	}

	private static boolean isKnownRootShapeRequest(
			@NotNull P3VariableAccessExpression expression,
			@NotNull P3ResolverContext context
	) {
		return expression.segments.size() == 1
				&& context.mode == P3ResolverContext.Mode.COMPLETION
				&& !context.completionItemsRequired
				&& context.knownRootVariables.containsKey(expression.root);
	}

	private boolean shouldUseRootCompletionShapeResult(
			@NotNull P3VariableAccessExpression expression,
			@NotNull P3ResolverContext context,
			@NotNull VariableCompletionInfo rootInfo
	) {
		if (expression.segments.size() != 1) return false;
		if (context.mode != P3ResolverContext.Mode.COMPLETION || !context.completionItemsRequired) return false;
		if (!context.rootCompletionShapeFastPath) return false;
		if (rootInfo.variable.isAdditive && !isSyntheticReadChainOnly(rootInfo.variable)) return false;
		if (rootInfo.variable.isMethodParam) return false;
		P3ResolvedShape shape = new P3ResolvedShape(
				rootInfo.variable.className,
				rootInfo.columns,
				rootInfo.columnShape,
				rootInfo.hashKeys
		);
		if (shouldUseFastRootCompletionInfo(rootInfo.variable, context.visibleFiles, context.currentFile, context.offset)
				&& !rootInfo.appendDot
				&& (rootInfo.columns == null || rootInfo.columns.isEmpty())
				&& (rootInfo.hashKeys == null || rootInfo.hashKeys.isEmpty())) {
			return true;
		}
		if (canUseKnownRootCompletionShapeFastPath(rootInfo.variable)
				&& (rootInfo.appendDot
				|| hasCompletionColumns(shape)
				|| (shape.hashKeys != null && !shape.hashKeys.isEmpty())
				|| Parser3BuiltinMethods.isBuiltinClass(shape.className))) {
			return true;
		}
		if (isSyntheticReadChainOnly(rootInfo.variable)
				&& (rootInfo.appendDot
				|| hasCompletionColumns(shape)
				|| (shape.hashKeys != null && !shape.hashKeys.isEmpty()))) {
			return true;
		}
		if (context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& hasOnlySyntheticReadChainHashKeys(shape.hashKeys)) {
			return true;
		}
		if (context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& rootInfo.hashKeys != null
				&& !rootInfo.hashKeys.isEmpty()
				&& shouldUseCurrentForeachRootHashKeysForCallCompletion(rootInfo.variable, context.currentFile)) {
			return true;
		}
		if (context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& rootInfo.hashKeys != null
				&& !rootInfo.hashKeys.isEmpty()
				&& shouldUseCurrentRootHashKeysForCallCompletion(rootInfo.variable, context.currentFile)) {
			return true;
		}
		if (rootInfo.variable.file.equals(context.currentFile) && !rootInfo.variable.varKey.startsWith("self.")) {
			return false;
		}
		return rootInfo.appendDot
				|| hasCompletionColumns(shape)
				|| (shape.hashKeys != null && !shape.hashKeys.isEmpty())
				|| Parser3BuiltinMethods.isBuiltinClass(shape.className);
	}

	private @Nullable P3ResolveResult resolveKnownRootHashPathCompletionResult(
			@NotNull String chain,
			@NotNull P3VariableAccessExpression expression,
			@NotNull P3ResolverContext context,
			@NotNull VariableCompletionInfo rootInfo
	) {
		if (expression.segments.size() <= 1) return null;
		if (context.mode != P3ResolverContext.Mode.COMPLETION
				|| context.lookupMode != P3ResolverContext.LookupMode.CALL
				|| !context.completionItemsRequired
				|| !context.rootCompletionShapeFastPath) {
			return null;
		}
		Map<String, P3HashEntry> rootHashKeys = rootInfo.hashKeys;
		if (rootHashKeys == null || rootHashKeys.isEmpty()) return null;
		if (!shouldUseCurrentForeachRootHashKeysForCallCompletion(rootInfo.variable, context.currentFile)
				&& !shouldUseCurrentRootHashKeysForCallCompletion(rootInfo.variable, context.currentFile)
				&& !hasOnlySyntheticReadChainHashKeys(rootHashKeys)) {
			return null;
		}

		P3ResolveResult rootResult = buildKnownRootResolveResult(expression.root, rootInfo);
		P3ResolvedShape currentShape = rootResult.currentShape;
		P3ValueId currentValueId = rootResult.currentValue.valueId;
		P3Provenance currentProvenance = rootResult.provenance;
		P3ResolvedValueRef receiverValue = null;
		P3HashEntry currentEntry = null;
		ArrayList<P3ResolvedSegment> resolvedSegments = new ArrayList<>();

		for (int i = 1; i < expression.segments.size(); i++) {
			String lookupName = expression.segments.get(i);
			if (lookupName == null || lookupName.isEmpty()) return null;
			Map<String, P3HashEntry> hashKeys = currentShape.hashKeys;
			if (hashKeys == null || hashKeys.isEmpty()) return null;
			P3HashEntry entry = hashKeys.get(lookupName);
			if (entry == null || P3VariableParser.isDeletedHashEntry(entry)) return null;
			if (requiresLazyHashEntryResolveForCompletion(entry)
					&& !hasConcreteHashEntryCompletionShape(entry)
					&& !canUseLazyHashEntryForCallCompletionSegment(entry, expression, i, context)) {
				return null;
			}
			if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(entry.className)
					&& entry.methodName != null
					&& !entry.methodName.isEmpty()) {
				entry = resolveMethodResultHashEntry(
						entry,
						context.visibleFiles,
						context.currentFile,
						context.offset,
						context.visitedValues,
						context.resolvingVarKeys
				);
			}

			String currentChain = String.join(".", expression.segments.subList(0, i + 1));
			String parentChain = String.join(".", expression.segments.subList(0, i));
			receiverValue = new P3ResolvedValueRef(
					parentChain,
					currentShape,
					currentValueId,
					currentProvenance,
					null
			);
			P3ResolvedShape segmentShape = P3ResolvedShape.fromHashEntry(entry);
			P3Provenance segmentProvenance = P3Provenance.fromHashEntry(entry, context.currentFile, currentChain);
			P3ValueId segmentValueId = currentValueId.child(lookupName, segmentProvenance);
			P3ResolvedSegment segment = new P3ResolvedSegment(
					lookupName,
					P3ResolvedElement.Kind.HASH_KEY,
					segmentShape,
					segmentValueId,
					segmentProvenance,
					entry
			);
			resolvedSegments.add(segment);
			currentShape = segmentShape;
			currentValueId = segmentValueId;
			currentProvenance = segmentProvenance;
			currentEntry = entry;
		}
		if (requiresLazyHashEntryResolveForCompletion(currentEntry)
				&& !canBuildResolvedCompletionItems(new P3ResolveResult(
				chain,
				currentShape,
				currentValueId,
				currentProvenance,
				receiverValue,
				null,
				resolvedSegments,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		), context)) {
			return null;
		}
		return new P3ResolveResult(
				chain,
				currentShape,
				currentValueId,
				currentProvenance,
				receiverValue,
				null,
				resolvedSegments,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
	}

	private static boolean canUseLazyHashEntryForCallCompletionSegment(
			@NotNull P3HashEntry entry,
			@NotNull P3VariableAccessExpression expression,
			int segmentIndex,
			@NotNull P3ResolverContext context
	) {
		return segmentIndex == expression.segments.size() - 1
				&& context.mode == P3ResolverContext.Mode.COMPLETION
				&& context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& context.completionItemsRequired
				&& (entry.offset >= 0 || Parser3BuiltinMethods.isBuiltinClass(entry.className));
	}

	private static boolean requiresLazyHashEntryResolveForCompletion(@Nullable P3HashEntry entry) {
		return entry != null
				&& (entry.sourceVarKey != null
				|| entry.methodName != null
				|| entry.targetClassName != null
				|| entry.receiverVarKey != null);
	}

	private static boolean hasConcreteHashEntryCompletionShape(@NotNull P3HashEntry entry) {
		return (entry.columns != null && !entry.columns.isEmpty())
				|| (entry.nestedKeys != null && !entry.nestedKeys.isEmpty())
				|| hasObjectCompletionShape(P3ResolvedShape.fromHashEntry(entry))
				|| Parser3BuiltinMethods.isBuiltinClass(entry.className);
	}

	private static boolean hasCompletionColumns(@NotNull P3ResolvedShape shape) {
		return shape.columns != null && !shape.columns.isEmpty();
	}

	private static @NotNull P3ResolveResult buildKnownRootResolveResult(
			@NotNull String chain,
			@NotNull VariableCompletionInfo rootInfo
	) {
		VisibleVariable variable = rootInfo.variable;
		String className = variable.className != null && !variable.className.isEmpty()
				? variable.className
				: P3VariableFileIndex.UNKNOWN_TYPE;
		Map<String, P3HashEntry> hashKeys = rootInfo.hashKeys != null && !rootInfo.hashKeys.isEmpty()
				? rootInfo.hashKeys
				: null;
		P3ResolvedShape shape = new P3ResolvedShape(
				className,
				rootInfo.columns,
				rootInfo.columnShape,
				hashKeys,
				variable.sourceVarKey,
				variable.hashSourceVars,
				variable.methodName,
				variable.targetClassName,
				variable.receiverVarKey
		);
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				variable.file,
				variable.offset,
				variable.varKey,
				false
		);
		return new P3ResolveResult(
				chain,
				shape,
				P3ValueId.variable(variable.varKey, variable.file, variable.offset, variable.ownerClass, null),
				provenance,
				null,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
	}

	private @Nullable Map<String, P3HashEntry> resolveCurrentFileIteratorValueHashKeys(
			@Nullable P3VariableOccurrence rootOccurrence,
			@NotNull VisibleVariable rootVariable,
			@NotNull P3ResolverContext context
	) {
		if (rootOccurrence == null
				|| !isIteratorValueBindingOccurrence(rootOccurrence)
				|| rootOccurrence.provenance.file == null
				|| !rootOccurrence.provenance.file.equals(context.currentFile)) {
			return null;
		}
		if (rootOccurrence.valueEdge != null
				&& rootOccurrence.valueEdge.kind != P3ValueEdge.Kind.ITERATOR_VALUE) {
			return null;
		}
		CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
		P3ValueGraph graph = buildCurrentFileValueGraph(
				cursorContext,
				context.currentFile,
				context.offset,
				context.mode == P3ResolverContext.Mode.COMPLETION);
		P3ValueGraph.ValueShape shape = graph.iteratorValueShape(
				rootOccurrence.ownerClass,
				rootOccurrence.ownerMethod,
				rootOccurrence.varKey,
				rootOccurrence.offset
		);
		String receiverExpression = graph.iteratorReceiverExpression(
				rootOccurrence.ownerClass,
				rootOccurrence.ownerMethod,
				rootOccurrence.varKey,
				rootOccurrence.offset
		);
		Map<String, P3HashEntry> graphKeys = shape.toHashKeys(context.currentFile);
		graphKeys = filterIteratorGraphKeysVisibleAfterBinding(graphKeys, rootOccurrence.offset, receiverExpression);
		int receiverResolveOffset = graph.iteratorReceiverResolveOffset(
				rootOccurrence.ownerClass,
				rootOccurrence.ownerMethod,
				rootOccurrence.varKey,
				rootOccurrence.offset
		);
		Map<String, P3HashEntry> sourceKeys =
				resolveIteratorSourceHashKeys(rootOccurrence, receiverResolveOffset, context);
		Map<String, P3HashEntry> receiverKeys =
				resolveIteratorReceiverElementHashKeys(receiverExpression, receiverResolveOffset, context);
		Map<String, P3HashEntry> mutationKeys =
				resolveCurrentFileIteratorValueMutationHashKeys(rootOccurrence, cursorContext, context);
		Map<String, P3HashEntry> ownKeys =
				resolveIteratorValueOwnHashKeys(rootVariable, context);
		return mergeHashEntryMaps(
				mergeHashEntryMaps(
						mergeHashEntryMaps(mergeHashEntryMaps(receiverKeys, sourceKeys), graphKeys),
						mutationKeys),
				ownKeys);
	}

	private @Nullable Map<String, P3HashEntry> resolveCurrentFileIteratorValueMutationHashKeys(
			@NotNull P3VariableOccurrence rootOccurrence,
			@NotNull CursorContext cursorContext,
			@NotNull P3ResolverContext context
	) {
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				parseCurrentFileVariables(cursorContext, context.currentFile, context.offset);
		List<P3VariableFileIndex.VariableRecord> records = variables.get(rootOccurrence.varKey);
		if (records == null || records.isEmpty()) return null;
		P3VariableEffectiveShape mutationShape = new P3VariableEffectiveShape(rootOccurrence.varKey, true);
		for (P3VariableFileIndex.VariableRecord record : records) {
			if (record.offset <= rootOccurrence.offset || record.offset >= context.offset) continue;
			if (!Objects.equals(record.ownerClass, rootOccurrence.ownerClass)) continue;
			if (!Objects.equals(record.ownerMethod, rootOccurrence.ownerMethod)) continue;
			if (!record.isAdditive) continue;
			if ((record.hashKeys == null || record.hashKeys.isEmpty())
					&& (record.hashSourceVars == null || record.hashSourceVars.isEmpty())) {
				continue;
			}
			mutationShape.add(record);
		}
		P3ResolvedValue value = mutationShape.toResolvedValue();
		if (value == null
				|| (value.hashKeys == null || value.hashKeys.isEmpty())
				&& (value.hashSourceVars == null || value.hashSourceVars.isEmpty())) {
			return null;
		}
		VisibleVariable mutationVariable = new VisibleVariable(
				rootOccurrence.varKey,
				extractPureVarName(rootOccurrence.varKey),
				"hash",
				rootOccurrence.ownerClass,
				context.currentFile,
				rootOccurrence.offset,
				null,
				null,
				null,
				null,
				value.hashKeys,
				value.hashSourceVars,
				true,
				true,
				rootOccurrence.receiverVarKey
		);
		return resolveAllHashKeys(
				mutationVariable,
				context.visibleFiles,
				context.currentFile,
				context.offset);
	}

	private @Nullable Map<String, P3HashEntry> resolveIteratorValueOwnHashKeys(
			@NotNull VisibleVariable rootVariable,
			@NotNull P3ResolverContext context
	) {
		boolean hasOwnKeys = rootVariable.hashKeys != null && !rootVariable.hashKeys.isEmpty();
		boolean hasOwnSources = rootVariable.hashSourceVars != null && !rootVariable.hashSourceVars.isEmpty();
		if (!hasOwnKeys && !hasOwnSources) return null;
		VisibleVariable ownShape = new VisibleVariable(
				rootVariable.varKey,
				rootVariable.cleanName,
				"hash",
				rootVariable.ownerClass,
				rootVariable.file,
				rootVariable.offset,
				null,
				null,
				null,
				null,
				rootVariable.hashKeys,
				rootVariable.hashSourceVars,
				rootVariable.isAdditive,
				rootVariable.isLocal,
				rootVariable.receiverVarKey
		);
		return resolveAllHashKeys(
				ownShape,
				context.visibleFiles,
				context.currentFile,
				context.offset);
	}

	private static @Nullable Map<String, P3HashEntry> filterIteratorGraphKeysVisibleAfterBinding(
			@Nullable Map<String, P3HashEntry> keys,
			int bindingOffset,
			@Nullable String receiverExpression
	) {
		if (keys == null || keys.isEmpty()) {
			return keys;
		}
		Set<String> receiverPathKeys = receiverPathKeys(receiverExpression);
		Map<String, P3HashEntry> result = keys;
		for (Map.Entry<String, P3HashEntry> entry : keys.entrySet()) {
			P3HashEntry value = entry.getValue();
			boolean oldSynthetic = value != null && value.syntheticReadChain && value.offset < bindingOffset;
			boolean receiverPathBeforeBinding = value != null
					&& receiverPathKeys.contains(entry.getKey())
					&& value.offset <= bindingOffset;
			if (!oldSynthetic && !receiverPathBeforeBinding) {
				continue;
			}
			if (result == keys) {
				result = new LinkedHashMap<>(keys);
			}
			result.remove(entry.getKey());
		}
		return result.isEmpty() ? null : result;
	}

	private static @NotNull Set<String> receiverPathKeys(@Nullable String receiverExpression) {
		if (receiverExpression == null || receiverExpression.isEmpty()) {
			return java.util.Collections.emptySet();
		}
		String chain = receiverExpression.startsWith("$")
				? receiverExpression.substring(1)
				: receiverExpression;
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain);
		if (expression.segments.size() <= 1) {
			return java.util.Collections.emptySet();
		}
		return new java.util.HashSet<>(expression.segments.subList(1, expression.segments.size()));
	}

	private @Nullable Map<String, P3HashEntry> resolveIteratorSourceHashKeys(
			@NotNull P3VariableOccurrence rootOccurrence,
			int receiverResolveOffset,
			@NotNull P3ResolverContext context
	) {
		if (!rootOccurrence.sourceRef.isForeachScoped()) {
			return null;
		}
		VisibleVariable sourceVariable = new VisibleVariable(
				rootOccurrence.varKey,
				extractPureVarName(rootOccurrence.varKey),
				P3VariableFileIndex.UNKNOWN_TYPE,
				rootOccurrence.ownerClass,
				context.currentFile,
				rootOccurrence.offset,
				null,
				rootOccurrence.sourceVarKey,
				rootOccurrence.methodName,
				rootOccurrence.targetClassName,
				null,
				null,
				false,
				true,
				rootOccurrence.receiverVarKey);
		return resolveAllHashKeys(
				sourceVariable,
				context.visibleFiles,
				context.currentFile,
				receiverResolveOffset >= 0 ? receiverResolveOffset : context.offset);
	}

	private @Nullable Map<String, P3HashEntry> resolveIteratorReceiverElementHashKeys(
			@Nullable String receiverExpression,
			int receiverResolveOffset,
			@NotNull P3ResolverContext context
	) {
		if (receiverExpression == null || receiverExpression.isEmpty()) return null;
		String receiverChain = receiverExpression.startsWith("$")
				? receiverExpression.substring(1)
				: receiverExpression;
		if (receiverChain.isEmpty()) return null;
		P3ResolverContext receiverContext = receiverResolveOffset >= 0
				? context.withOffset(receiverResolveOffset)
				: context;
		P3ResolveResult receiverResult = resolveChainResult(
				receiverChain,
				receiverContext.withLookupMode(P3ResolverContext.LookupMode.READ)
						.withCompletionItemsRequired(false)
		);
		if (receiverResult == null) return null;
		P3ResolvedShape receiverShape = receiverResult.currentShape;
		if ("table".equals(receiverShape.className)
				&& receiverShape.columns != null
				&& !receiverShape.columns.isEmpty()) {
			return hashKeysFromColumns(receiverShape.columns);
		}
		Map<String, P3HashEntry> directKeys = resolveForeachElementKeys(receiverShape.hashKeys, receiverContext);
		if ((directKeys == null || directKeys.isEmpty())
				&& receiverShape.sourceVarKey != null
				&& !receiverShape.sourceVarKey.isEmpty()) {
			P3ResolvedValue resolvedReceiver = resolveValueRefInternal(
					receiverShape.toResolvedValue(),
					receiverContext.visibleFiles,
					receiverContext.currentFile,
					receiverContext.offset,
					receiverContext.visitedValues,
					receiverContext.resolvingVarKeys
			);
			if (resolvedReceiver != null) {
				if ("table".equals(resolvedReceiver.className)
						&& resolvedReceiver.columns != null
						&& !resolvedReceiver.columns.isEmpty()) {
					directKeys = hashKeysFromColumns(resolvedReceiver.columns);
				} else {
					directKeys = resolveForeachElementKeys(resolvedReceiver.hashKeys, receiverContext);
				}
			}
		}
		Map<String, P3HashEntry> parentElementKeys =
				resolveIteratorReceiverElementHashKeysFromParentResult(receiverChain, receiverContext);
		return mergeHashEntryMaps(directKeys, parentElementKeys);
	}

	private @Nullable Map<String, P3HashEntry> resolveForeachElementKeys(
			@Nullable Map<String, P3HashEntry> collectionKeys,
			@NotNull P3ResolverContext context
	) {
		Map<String, P3HashEntry> result = collectForeachElementKeys(collectionKeys);
		if (collectionKeys == null || collectionKeys.isEmpty()) {
			return result;
		}
		for (Map.Entry<String, P3HashEntry> entry : collectionKeys.entrySet()) {
			P3HashEntry collectionEntry = entry.getValue();
			P3HashEntry wildcard = "*".equals(entry.getKey())
					? collectionEntry
					: collectionEntry != null && collectionEntry.nestedKeys != null
					? collectionEntry.nestedKeys.get("*")
					: null;
			if (wildcard == null || wildcard.sourceVarKey == null || wildcard.sourceVarKey.isEmpty()) {
				continue;
			}
			P3ResolvedValue resolved = resolveValueRefInternal(
					P3ResolvedValue.of(
							wildcard.className,
							wildcard.columns,
							wildcard.columnShape,
							wildcard.sourceVarKey,
							wildcard.nestedKeys,
							null,
							wildcard.methodName,
							wildcard.targetClassName,
							wildcard.receiverVarKey
					),
					context.visibleFiles,
					context.currentFile,
					context.offset,
					context.visitedValues,
					context.resolvingVarKeys
			);
			if (resolved == null || resolved.hashKeys == null || resolved.hashKeys.isEmpty()) {
				continue;
			}
			result = mergeHashEntryMaps(result, resolved.hashKeys);
		}
		return result;
	}

	private @Nullable Map<String, P3HashEntry> resolveIteratorReceiverElementHashKeysFromParentResult(
			@NotNull String receiverChain,
			@NotNull P3ResolverContext context
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(receiverChain);
		if (expression.parentChain == null || expression.lookupName.isEmpty()) return null;
		P3ResolveResult parentResult = resolveChainResult(
				expression.parentChain,
				context.withLookupMode(P3ResolverContext.LookupMode.READ)
						.withCompletionItemsRequired(true)
		);
		if (parentResult == null || parentResult.completionItems.isEmpty()) return null;
		for (P3ResolvedElement element : parentResult.completionItems) {
			if (!expression.lookupName.equals(element.lookupName)) continue;
			if ("table".equals(element.shape.className)
					&& element.shape.columns != null
					&& !element.shape.columns.isEmpty()) {
				return hashKeysFromColumns(element.shape.columns);
			}
			Map<String, P3HashEntry> elementKeys = resolveForeachElementKeys(element.shape.hashKeys, context);
			if (elementKeys != null && !elementKeys.isEmpty()) {
				return elementKeys;
			}
			return element.hashEntry != null
					? resolveForeachElementKeys(element.hashEntry.nestedKeys, context)
					: null;
		}
		return null;
	}

	private @NotNull P3ResolvedValue resolveRootValueForOccurrence(
			@NotNull VisibleVariable rootVariable,
			@NotNull P3ResolverContext context
	) {
		int valueResolveOffset = P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(rootVariable.className)
				&& rootVariable.methodName != null
				&& rootVariable.offset > 0
				? rootVariable.offset - 1
				: context.offset;
		P3ResolvedValue resolved = resolveValueRefInternal(
				toResolvedValue(rootVariable),
				context.visibleFiles,
				context.currentFile,
				valueResolveOffset,
				context.visitedValues,
				context.resolvingVarKeys
		);
		if (isUnknownClassName(resolved.className) && rootVariable.sourceRef.isForeachScoped()) {
			Map<String, P3HashEntry> resolvedKeys = resolveAllHashKeys(
					rootVariable,
					context.visibleFiles,
					context.currentFile,
					valueResolveOffset
			);
			if (resolvedKeys != null && !resolvedKeys.isEmpty()) {
				return P3ResolvedValue.of(
						"hash",
						rootVariable.columns,
						rootVariable.columnShape,
						null,
						resolvedKeys,
						null,
						rootVariable.methodName,
						rootVariable.targetClassName,
						rootVariable.receiverVarKey
				);
			}
		}
		return resolved;
	}

	private static boolean hasHashOperationSource(@NotNull VisibleVariable rootVariable) {
		if (rootVariable.sourceVarKey != null && !rootVariable.sourceVarKey.isEmpty()) {
			if (P3SourceRef.fromLegacy(rootVariable.sourceVarKey).isHashOperation()) {
				return true;
			}
		}
		if (rootVariable.hashSourceVars == null || rootVariable.hashSourceVars.isEmpty()) {
			return false;
		}
		for (String rawSourceVarKey : rootVariable.hashSourceVars) {
			if (P3SourceRef.fromLegacy(rawSourceVarKey).isHashOperation()) {
				return true;
			}
		}
		return false;
	}

	private static boolean canBuildResolvedCompletionItems(
			@NotNull P3ResolveResult result,
			@NotNull P3ResolverContext context
	) {
		P3ResolvedShape shape = result.currentShape;
		if (hasObjectCompletionShape(shape)) return true;
		String className = shape.className;
		if (className != null && Parser3BuiltinMethods.isBuiltinClass(className)) return true;
		return context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& (isSupportedUnknownBuiltinStaticProperty(result.chain)
				|| result.currentValue.hasNavigationTarget
				|| result.currentValue.provenance.kind == P3Provenance.Kind.METHOD
				|| result.currentValue.provenance.kind == P3Provenance.Kind.BUILTIN);
	}

	private static @NotNull Map<String, P3HashEntry> mergeMissingNestedCompletionKeys(
			@NotNull Map<String, P3HashEntry> base,
			@Nullable Map<String, P3HashEntry> candidates
	) {
		if (candidates == null || candidates.isEmpty()) return base;
		Map<String, P3HashEntry> result = base;
		for (Map.Entry<String, P3HashEntry> entry : candidates.entrySet()) {
			P3HashEntry info = entry.getValue();
			if (info == null
					|| info.nestedKeys == null
					|| info.nestedKeys.isEmpty()
					|| P3VariableParser.isDeletedHashEntry(info)) {
				continue;
			}
			P3HashEntry existing = result.get(entry.getKey());
			if (existing != null && existing.nestedKeys != null && !existing.nestedKeys.isEmpty()) {
				continue;
			}
			if (result == base) {
				result = new LinkedHashMap<>(base);
			}
			result.put(entry.getKey(), existing != null ? mergeP3HashEntry(existing, info) : info);
		}
		return result;
	}

	private static boolean hasCompletionColumns(@NotNull P3ResolveResult result) {
		List<String> columns = result.currentShape.columns;
		return columns != null && !columns.isEmpty();
	}

	private static boolean hasObjectCompletionShape(@NotNull P3ResolvedShape shape) {
		String className = shape.className;
		if (className == null || className.isEmpty()) return false;
		if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)) return false;
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className)) return false;
		return !"hash".equals(className)
				&& !"array".equals(className)
				&& !"table".equals(className)
				&& !"string".equals(className)
				&& !"int".equals(className)
				&& !"double".equals(className)
				&& !"bool".equals(className);
	}

	private static boolean isDynamicAccessSegment(
			@NotNull P3VariableAccessExpression expression,
			int segmentIndex
	) {
		if (segmentIndex < 0 || segmentIndex >= expression.segments.size()) return false;
		if (expression.segmentAccessKinds.get(segmentIndex) == P3SegmentAccessKind.DYNAMIC_KEY) return true;
		return "*".equals(expression.segments.get(segmentIndex))
				&& "*".equals(expression.segmentSources.get(segmentIndex));
	}

	private @Nullable P3ResolvedSegment resolveOccurrenceSegment(
			@NotNull String currentChain,
			@NotNull String lookupName,
			boolean dynamicAccessSegment,
			@NotNull P3ResolvedShape receiverShape,
			@NotNull P3ValueId receiverValueId,
			@NotNull P3Provenance receiverProvenance,
			@NotNull VisibleVariable rootVariable,
			@Nullable P3HashEntry receiverEntry,
			@NotNull P3ResolverContext context
	) {
		Map<String, P3HashEntry> receiverKeys = receiverShape.hashKeys;
		boolean hashLikeByShape = isHashLikeOccurrenceReceiver(receiverShape);
		if (hashLikeByShape) {
			boolean dynamicFallbackForConcreteKey = false;
			P3HashEntry entry = null;
			P3HashEntry sourceEntry = null;
			if (receiverKeys != null && !receiverKeys.isEmpty()) {
				if ("*".equals(lookupName)) {
					entry = resolveWildcardSegmentEntry(receiverKeys, receiverShape, context);
				} else {
					P3HashEntry exactEntry = receiverKeys.get(lookupName);
					if (exactEntry != null) {
						entry = resolveHashEntry(receiverKeys, lookupName);
						sourceEntry = entry;
					} else {
						P3HashEntry directArrayElementEntry = resolveDirectArrayElementEntry(receiverKeys, receiverShape, lookupName);
						if (directArrayElementEntry != null) {
							entry = directArrayElementEntry;
							sourceEntry = entry;
						} else {
							P3HashEntry wildcardEntry = resolveWildcardEntry(receiverKeys);
							boolean hasOwnTopLevelKeys = P3VariableEffectiveShape.hasOwnTopLevelKeysBesideWildcard(receiverKeys);
							P3HashEntry wildcardNestedEntry = hasOwnTopLevelKeys
									? resolveNestedHashEntry(wildcardEntry, lookupName)
									: null;
							if (wildcardNestedEntry != null) {
								entry = wildcardNestedEntry;
								sourceEntry = entry;
							} else if (hasOwnTopLevelKeys) {
								entry = receiverKeys.containsKey("*") ? wildcardEntry : null;
								dynamicFallbackForConcreteKey = entry != null;
							} else {
								entry = wildcardEntry;
								dynamicFallbackForConcreteKey = entry != null;
							}
						}
					}
				}
			}
			if (entry == null || P3VariableParser.isDeletedHashEntry(entry)) {
				entry = buildElementShapeHashEntryFromValueGraph(currentChain, receiverProvenance, context);
				if (entry == null || P3VariableParser.isDeletedHashEntry(entry)) {
					return null;
				}
			}
			sourceEntry = realHashNavigationEntry(sourceEntry);
			entry = resolveMethodResultHashEntry(
					entry,
					context.visibleFiles,
					context.currentFile,
					context.offset,
					context.visitedValues,
					context.resolvingVarKeys
			);
			entry = enrichHashEntryFromValueGraph(entry, currentChain, receiverProvenance, context);
			entry = preserveHashNavigationTarget(entry, sourceEntry);
			P3ResolvedShape shape = P3ResolvedShape.fromHashEntry(entry);
			if (dynamicAccessSegment) {
				shape = shape.withDynamicAccess();
			}
			P3Provenance provenance = dynamicFallbackForConcreteKey
					? new P3Provenance(P3Provenance.Kind.UNKNOWN, null, -1, currentChain, true)
					: P3Provenance.fromHashEntry(entry, context.currentFile, currentChain);
			return new P3ResolvedSegment(
					lookupName,
					P3ResolvedElement.Kind.HASH_KEY,
					shape,
					"*".equals(lookupName)
							? receiverValueId.wildcardChild(provenance)
							: receiverValueId.child(lookupName, provenance),
					provenance,
					dynamicFallbackForConcreteKey ? null : entry
			);
		}

		if ("table".equals(receiverShape.className)) {
			List<String> columns = receiverShape.columns;
			if ((columns != null && columns.contains(lookupName))
					|| ((columns == null || columns.isEmpty()) && isNumericTableColumn(lookupName))) {
				P3Provenance provenance = buildTableColumnProvenance(
						currentChain,
						lookupName,
						rootVariable,
						receiverEntry,
						context.currentFile
				);
				P3ResolvedShape shape = new P3ResolvedShape("string", null, receiverShape.columnShape, null);
				return new P3ResolvedSegment(
						lookupName,
						P3ResolvedElement.Kind.TABLE_COLUMN,
						shape,
						receiverValueId.child(lookupName, provenance),
						provenance,
						null
				);
			}
		}
		return null;
	}

	private @Nullable P3HashEntry resolveWildcardSegmentEntry(
			@NotNull Map<String, P3HashEntry> receiverKeys,
			@NotNull P3ResolvedShape receiverShape,
			@NotNull P3ResolverContext context
	) {
		P3HashEntry directWildcard = receiverKeys.get("*");
		if (directWildcard != null
				&& ("array".equals(receiverShape.className)
				|| context.mode == P3ResolverContext.Mode.TYPE_INFERENCE)) {
			P3HashEntry dynamic = resolveDynamicHashEntry(receiverKeys);
			return isRicherHashEntry(dynamic, directWildcard) ? dynamic : directWildcard;
		}
		return resolveDynamicHashEntry(receiverKeys);
	}

	private static boolean isRicherHashEntry(
			@Nullable P3HashEntry candidate,
			@NotNull P3HashEntry base
	) {
		if (candidate == null || candidate == base) return false;
		if ((base.nestedKeys == null || base.nestedKeys.isEmpty())
				&& candidate.nestedKeys != null
				&& !candidate.nestedKeys.isEmpty()) {
			return true;
		}
		if ((base.columns == null || base.columns.isEmpty())
				&& candidate.columns != null
				&& !candidate.columns.isEmpty()) {
			return true;
		}
		return isUnknownClassName(base.className) && !isUnknownClassName(candidate.className);
	}

	private @Nullable P3HashEntry resolveDirectArrayElementEntry(
			@NotNull Map<String, P3HashEntry> receiverKeys,
			@NotNull P3ResolvedShape receiverShape,
			@NotNull String lookupName
	) {
		if (!"array".equals(receiverShape.className) || !isNumericHashKey(lookupName)) {
			return null;
		}
		return receiverKeys.get("*");
	}

	private static boolean isNumericHashKey(@NotNull String key) {
		if (key.isEmpty()) return false;
		for (int i = 0; i < key.length(); i++) {
			if (!Character.isDigit(key.charAt(i))) return false;
		}
		return true;
	}

	private @Nullable P3HashEntry resolveNestedHashEntry(
			@Nullable P3HashEntry parentEntry,
			@NotNull String lookupName
	) {
		if (parentEntry == null
				|| parentEntry.nestedKeys == null
				|| parentEntry.nestedKeys.isEmpty()) {
			return null;
		}
		if (!parentEntry.nestedKeys.containsKey(lookupName)
				&& P3VariableEffectiveShape.hasOwnTopLevelKeysBesideWildcard(parentEntry.nestedKeys)) {
			return null;
		}
		P3HashEntry nestedEntry = resolveHashEntry(parentEntry.nestedKeys, lookupName);
		return nestedEntry != null && !P3VariableParser.isDeletedHashEntry(nestedEntry)
				? nestedEntry
				: null;
	}

	private static @Nullable P3HashEntry realHashNavigationEntry(@Nullable P3HashEntry entry) {
		if (entry == null
				|| entry.offset < 0
				|| entry.syntheticReadChain
				|| P3VariableParser.isDeletedHashEntry(entry)) {
			return null;
		}
		return entry;
	}

	private static @NotNull P3HashEntry preserveHashNavigationTarget(
			@NotNull P3HashEntry entry,
			@Nullable P3HashEntry sourceEntry
	) {
		if (sourceEntry == null || entry.offset >= 0) {
			return entry;
		}
		return new P3HashEntry(
				entry.className,
				entry.columns,
				entry.columnShape,
				entry.nestedKeys,
				sourceEntry.offset,
				sourceEntry.file,
				entry.sourceVarKey,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey,
				entry.syntheticReadChain
		);
	}

	private @NotNull P3HashEntry enrichHashEntryFromValueGraph(
			@NotNull P3HashEntry entry,
			@NotNull String currentChain,
			@NotNull P3Provenance receiverProvenance,
			@NotNull P3ResolverContext context
	) {
		VirtualFile graphFile = entry.file != null
				? entry.file
				: receiverProvenance.file != null ? receiverProvenance.file : context.currentFile;
		P3ValueGraph graph = buildValueGraphForFile(graphFile, context);
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(currentChain);
		Map<String, P3HashEntry> graphKeys = graph.valueShape(currentChain).toHashKeys(graphFile);
		if (expression.parentChain != null
				&& (isDynamicAccessSegment(expression, expression.segments.size() - 1)
				|| shouldMergeParentElementShapeIntoExactEntry(entry))) {
			P3HashEntry elementEntry = buildElementShapeHashEntryFromValueGraph(
					currentChain,
					P3Provenance.fromHashEntry(entry, graphFile, currentChain),
					context
			);
			if (elementEntry != null && elementEntry.nestedKeys != null && !elementEntry.nestedKeys.isEmpty()) {
				graphKeys = mergeHashEntryMaps(graphKeys, elementEntry.nestedKeys);
			}
		}
		if (graphKeys == null || graphKeys.isEmpty()) {
			return entry;
		}
		return entry.withNestedKeys(mergeHashEntryMaps(entry.nestedKeys, graphKeys));
	}

	private static boolean shouldMergeParentElementShapeIntoExactEntry(@NotNull P3HashEntry entry) {
		if (entry.columns != null || entry.columnShape != null) {
			return false;
		}
		return entry.nestedKeys == null || !entry.nestedKeys.containsKey("*");
	}

	private @Nullable P3HashEntry buildElementShapeHashEntryFromValueGraph(
			@NotNull String currentChain,
			@NotNull P3Provenance receiverProvenance,
			@NotNull P3ResolverContext context
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(currentChain);
		if (expression.parentChain == null) {
			return null;
		}
		VirtualFile graphFile = receiverProvenance.file != null ? receiverProvenance.file : context.currentFile;
		Map<String, P3HashEntry> elementKeys = buildValueGraphForFile(graphFile, context)
				.elementShape(expression.parentChain)
				.toHashKeys(graphFile);
		if (elementKeys == null || elementKeys.isEmpty()) {
			return null;
		}
		return new P3HashEntry(
				"hash",
				null,
				null,
				elementKeys,
				-1,
				graphFile,
				null,
				null,
				null,
				null,
				true
		);
	}

	private static @Nullable P3ResolvedSegment selectResolvedSegmentWinner(
			@Nullable P3ResolvedSegment currentSegment,
			@Nullable P3ResolvedSegment objectMemberSegment,
			@NotNull ArrayList<P3ResolverDiagnostic> diagnostics
	) {
		if (objectMemberSegment == null) return currentSegment;
		if (currentSegment == null) return objectMemberSegment;
		P3ResolvedSegment winner = currentSegment;
		if (currentSegment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& currentSegment.hashEntry != null
				&& currentSegment.hashEntry.syntheticReadChain
				&& isParser3ObjectMemberKind(objectMemberSegment.kind)) {
			winner = objectMemberSegment;
		} else if (objectMemberSegment.priority > currentSegment.priority
				&& !hasResolvedRealSegmentSource(currentSegment)
				&& objectMemberSegment.hasNavigationTarget) {
			winner = objectMemberSegment;
		}
		diagnostics.add(new P3ResolverDiagnostic(
				P3ResolverDiagnostic.Kind.CANDIDATE,
				"segment candidate: " + winner.lookupName,
				null,
				winner
		));
		P3ResolvedSegment rejected = winner == currentSegment ? objectMemberSegment : currentSegment;
		diagnostics.add(new P3ResolverDiagnostic(
				P3ResolverDiagnostic.Kind.CONFLICT,
				"duplicate segment candidate: " + currentSegment.lookupName,
				null,
				rejected
		));
		return winner;
	}

	private static boolean isHashLikeOccurrenceReceiver(@NotNull P3ResolvedShape receiverShape) {
		return "hash".equals(receiverShape.className)
				|| "array".equals(receiverShape.className)
				|| isUnknownClassName(receiverShape.className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(receiverShape.className)
				|| (receiverShape.hashKeys != null && !receiverShape.hashKeys.isEmpty());
	}

	private static @Nullable String parentChainOf(@NotNull String chain) {
		return P3VariableAccessExpression.parse(chain).parentChain;
	}

	private @Nullable P3ResolvedSegment resolveObjectMemberOccurrenceSegment(
			@NotNull String parentChain,
			@NotNull String lookupName,
			@NotNull P3ResolvedShape receiverShape,
			@NotNull P3ValueId receiverValueId,
			@NotNull P3Provenance receiverProvenance,
			@Nullable List<VirtualFile> classFiles,
			@NotNull P3ResolverContext context,
			boolean intermediateSegment
	) {
		String className = receiverShape.className;
		if (!hasObjectCompletionShape(receiverShape)
				&& (className == null || !Parser3BuiltinMethods.isBuiltinClass(className))) {
			return null;
		}
		P3ResolveResult receiverResult = new P3ResolveResult(
				parentChain,
				receiverShape,
				receiverValueId,
				receiverProvenance,
				null,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
		P3ResolvedElement element = findObjectMemberResolvedElement(
				parentChain,
				lookupName,
				context,
				receiverResult.currentShape,
				receiverResult.currentValue,
				classFiles,
				null,
				shouldResolveTargetedMemberShape(context, intermediateSegment)
		);
		if (element != null) {
			return resolvedSegmentFromElement(lookupName, element);
		}
		return null;
	}

	private static boolean isUnderdeterminedOccurrenceShape(@NotNull P3ResolvedShape shape) {
		boolean hasClass = shape.className != null
				&& !shape.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(shape.className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(shape.className);
		boolean hasHashKeys = shape.hashKeys != null && !shape.hashKeys.isEmpty();
		boolean hasColumns = shape.columns != null && !shape.columns.isEmpty();
		return !hasClass && !hasHashKeys && !hasColumns;
	}

	private @Nullable P3VariableOccurrence findOccurrenceForVariable(
			@NotNull P3ResolverContext context,
			@NotNull VisibleVariable variable
	) {
		if (!variable.file.equals(context.currentFile)) {
			P3VariableOccurrence indexedOccurrence = findExternalOperationOccurrenceForVariable(variable);
			if (indexedOccurrence != null) {
				return indexedOccurrence;
			}
			return P3VariableOccurrence.fromVisibleVariable(variable);
		}
		CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
		for (P3VariableOccurrence occurrence : parseCurrentFileOccurrences(
				cursorContext,
				context.currentFile,
				context.offset
		)) {
			if (occurrence.offset == variable.offset && occurrence.varKey.equals(variable.varKey)) {
				return occurrence;
			}
		}
		if (variable.sourceRef.isForeachScoped()) {
			P3VariableOccurrence iteratorOccurrence = findCurrentFileIteratorOccurrence(
					context,
					cursorContext,
					variable
			);
			if (iteratorOccurrence != null) {
				return iteratorOccurrence;
			}
		}
		return P3VariableOccurrence.fromVisibleVariable(variable);
	}

	private @Nullable P3VariableOccurrence findCurrentFileIteratorOccurrence(
			@NotNull P3ResolverContext context,
			@NotNull CursorContext cursorContext,
			@NotNull VisibleVariable variable
	) {
		String ownerMethodName = cursorContext.method != null ? cursorContext.method.name : null;
		P3VariableOccurrence best = null;
		for (P3VariableOccurrence occurrence : parseCurrentFileOccurrences(
				cursorContext,
				context.currentFile,
				context.offset
		)) {
			if (occurrence.offset >= context.offset) continue;
			if (occurrence.kind != P3VariableOccurrence.Kind.ITERATOR_BINDING) continue;
			if (!occurrence.varKey.equals(variable.varKey)) continue;
			if (!Objects.equals(occurrence.ownerClass, variable.ownerClass)) continue;
			if (!Objects.equals(occurrence.ownerMethod, ownerMethodName)) continue;
			if (best == null || occurrence.offset > best.offset) {
				best = occurrence;
			}
		}
		return best;
	}

	private @Nullable P3VariableOccurrence findExternalOperationOccurrenceForVariable(
			@NotNull VisibleVariable variable
	) {
		ResolveRequestCache cache = RESOLVE_REQUEST_CACHE.get();
		ExternalOccurrenceKey key = new ExternalOccurrenceKey(variable.file, variable.varKey, variable.offset);
		if (cache.depth > 0) {
			CachedOccurrence cached = cache.externalOccurrences.get(key);
			if (cached != null) {
				return cached.value;
			}
		}

		FileBasedIndex index = FileBasedIndex.getInstance();
		Map<String, List<P3OperationFileIndex.OperationInfo>> operationData =
				index.getFileData(P3OperationFileIndex.NAME, variable.file, project);
		if (operationData.isEmpty()) {
			cacheExternalOccurrence(cache, key, null);
			return null;
		}
		P3OperationFileIndex.OperationInfo operation = findIndexedOperationForVariable(variable, operationData);
		if (operation == null) {
			cacheExternalOccurrence(cache, key, null);
			return null;
		}

		Map<String, List<P3VariableFileIndex.VariableRecord>> variableData =
				index.getFileData(P3VariableFileIndex.NAME, variable.file, project);
		IndexedCompatibilityInfo compatibilityInfo =
				findIndexedCompatibilityInfo(variable, operation, variableData);
		String occurrenceVarKey = compatibilityInfo != null ? compatibilityInfo.varKey : variable.varKey;
		P3VariableOccurrence occurrence = P3VariableOccurrence.fromIndexedOperation(
				operation,
				occurrenceVarKey,
				compatibilityInfo != null ? compatibilityInfo.info : null,
				variable.file
		);
		cacheExternalOccurrence(cache, key, occurrence);
		return occurrence;
	}

	private static void cacheExternalOccurrence(
			@NotNull ResolveRequestCache cache,
			@NotNull ExternalOccurrenceKey key,
			@Nullable P3VariableOccurrence occurrence
	) {
		if (cache.depth > 0) {
			cache.externalOccurrences.put(key, new CachedOccurrence(occurrence));
		}
	}

	private static boolean isIteratorValueBindingOccurrence(@NotNull P3VariableOccurrence occurrence) {
		return occurrence.sourceRef.isForeachScoped()
				|| occurrence.valueEdge != null
				&& occurrence.valueEdge.kind == P3ValueEdge.Kind.ITERATOR_VALUE;
	}

	private static @Nullable P3OperationFileIndex.OperationInfo findIndexedOperationForVariable(
			@NotNull VisibleVariable variable,
			@NotNull Map<String, List<P3OperationFileIndex.OperationInfo>> operationData
	) {
		P3OperationFileIndex.OperationInfo best = null;
		for (List<P3OperationFileIndex.OperationInfo> operations : operationData.values()) {
			for (P3OperationFileIndex.OperationInfo operation : operations) {
				if (operation.startOffset != variable.offset) {
					continue;
				}
				if (!operation.root.equals(variable.varKey)
						&& !extractPureVarName(operation.root).equals(variable.cleanName)) {
					continue;
				}
				if (best == null || isBetterIndexedOperation(operation, best)) {
					best = operation;
				}
			}
		}
		return best;
	}

	private static boolean isBetterIndexedOperation(
			@NotNull P3OperationFileIndex.OperationInfo candidate,
			@NotNull P3OperationFileIndex.OperationInfo current
	) {
		if (candidate.kind == current.kind) {
			return candidate.segments.size() > current.segments.size();
		}
		return indexedOperationPriority(candidate.kind) > indexedOperationPriority(current.kind);
	}

	private static int indexedOperationPriority(@NotNull P3OperationFileIndex.OperationKind kind) {
		if (kind == P3OperationFileIndex.OperationKind.COPY) return 7;
		if (kind == P3OperationFileIndex.OperationKind.ALIAS) return 6;
		if (kind == P3OperationFileIndex.OperationKind.ASSIGNMENT) return 5;
		if (kind == P3OperationFileIndex.OperationKind.MUTATION) return 4;
		if (kind == P3OperationFileIndex.OperationKind.ITERATOR_BINDING) return 3;
		if (kind == P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL) return 2;
		if (kind == P3OperationFileIndex.OperationKind.CALL) return 2;
		if (kind == P3OperationFileIndex.OperationKind.ACCESS) return 1;
		return 0;
	}

	private static @Nullable IndexedCompatibilityInfo findIndexedCompatibilityInfo(
			@NotNull VisibleVariable variable,
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variableData
	) {
		IndexedCompatibilityInfo best = null;
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : variableData.entrySet()) {
			for (P3VariableFileIndex.VariableRecord info : entry.getValue()) {
				if (info.offset != operation.startOffset) {
					continue;
				}
				IndexedCompatibilityInfo candidate = new IndexedCompatibilityInfo(entry.getKey(), info);
				if (best == null || isBetterIndexedCompatibilityInfo(variable, operation, candidate, best)) {
					best = candidate;
				}
			}
		}
		return best;
	}

	private static boolean isBetterIndexedCompatibilityInfo(
			@NotNull VisibleVariable variable,
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull IndexedCompatibilityInfo candidate,
			@NotNull IndexedCompatibilityInfo current
	) {
		if (candidate.varKey.equals(variable.varKey) && !current.varKey.equals(variable.varKey)) {
			return true;
		}
		if (candidate.varKey.equals(operation.root) && !current.varKey.equals(operation.root)) {
			return true;
		}
		if (candidate.info.hashKeys != null && current.info.hashKeys == null) {
			return true;
		}
		return candidate.varKey.length() > current.varKey.length();
	}

	private static final class IndexedCompatibilityInfo {
		final @NotNull String varKey;
		final @NotNull P3VariableFileIndex.VariableRecord info;

		IndexedCompatibilityInfo(
				@NotNull String varKey,
				@NotNull P3VariableFileIndex.VariableRecord info
		) {
			this.varKey = varKey;
			this.info = info;
		}
	}

	private @Nullable P3Provenance findGetterRootProvenanceForVariable(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@NotNull VisibleVariable variable
	) {
		P3MethodDeclaration getter = findGetterDefinitionForResolvedLocation(
				chain,
				context.currentFile,
				context.offset,
				variable.file,
				variable.offset
		);
		if (getter == null) {
			return null;
		}
		return new P3Provenance(
				P3Provenance.Kind.GETTER,
				getter.getFile(),
				getter.getOffset(),
				"@GET_" + getter.getName(),
				false
		);
	}

	private static @NotNull ChainResolveInfo buildChainResolveInfoView(@NotNull P3ResolveResult result) {
		return buildOccurrenceChainInfoView(result, visibleVariableFromOccurrence(result.currentOccurrence));
	}

	private static @Nullable VisibleVariable visibleVariableFromOccurrence(@Nullable P3VariableOccurrence occurrence) {
		if (occurrence == null || occurrence.provenance.file == null) {
			return null;
		}
		return new VisibleVariable(
				occurrence.varKey,
				extractPureVarName(occurrence.varKey),
				occurrence.shape.className,
				occurrence.ownerClass,
				occurrence.provenance.file,
				occurrence.offset,
				occurrence.shape.columns,
				occurrence.shape.columnShape,
				occurrence.sourceVarKey,
				occurrence.methodName,
				occurrence.targetClassName,
				occurrence.shape.hashKeys,
				occurrence.shape.hashSourceVars,
				occurrence.isAdditiveShape(),
				occurrence.local,
				occurrence.receiverVarKey
		);
	}

	private static @NotNull ChainResolveInfo buildOccurrenceChainInfoView(
			@NotNull P3ResolveResult result,
			@Nullable VisibleVariable rootVariable
	) {
		ArrayList<ChainSegmentInfo> segments = new ArrayList<>(result.resolvedSegments.size());
		P3HashEntry lastEntry = null;
		for (P3ResolvedSegment segment : result.resolvedSegments) {
			lastEntry = segment.hashEntry;
			segments.add(new ChainSegmentInfo(
					segment.lookupName,
					segment.kind,
					segment.shape.className,
					segment.shape.columns,
					segment.shape.columnShape,
					segment.shape.hashKeys,
					segment.hashEntry,
					segment.provenance
			));
		}
		return new ChainResolveInfo(
				result.currentShape.className,
				rootVariable,
				lastEntry,
				result.currentShape.hashKeys,
				result.currentShape.columns,
				result.currentShape.columnShape,
				segments
		);
	}

	private @Nullable P3ResolveResult buildResultFromParentCompletionElement(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult currentResult,
			@Nullable List<VirtualFile> classFiles
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain);
		if (expression.parentChain == null || expression.lookupName.isEmpty()) {
			return null;
		}
		P3ResolvedSegment currentSegment = lastResolvedSegmentForLookup(currentResult, expression.lookupName);
		P3ResolvedElement targetedElement = findParentObjectMemberResolvedElement(
				expression.parentChain,
				expression.lookupName,
				context,
				currentResult,
				classFiles
		);
		if (targetedElement != null) {
			return buildResultFromParentElement(chain, currentResult, targetedElement);
		}
		if (shouldSkipParentCompletionElementLookup(context, currentResult, currentSegment)) {
			return null;
		}
		P3ResolverContext parentContext = context.withCompletionItemsRequired(true);
		P3ResolveResult parentResult = classFiles != null
				? resolveChainResult(expression.parentChain, parentContext, classFiles)
				: resolveChainResult(expression.parentChain, parentContext);
		if (parentResult == null) {
			return null;
		}
		P3ResolvedElement element = null;
		for (P3ResolvedElement candidate : parentResult.completionItems) {
			if (!expression.lookupName.equals(candidate.lookupName)) {
				continue;
			}
			if (candidate.hashEntry != null && P3VariableParser.isDeletedHashEntry(candidate.hashEntry)) {
				continue;
			}
			if (candidate.hasNavigationTarget) {
				element = selectResolvedElementWinner(
						element,
						candidate,
						P3ResolvedElementSelectionMode.PARENT_RESOLVE
				);
			}
		}
		if (element == null) {
			return null;
		}
		if (hasResolvedRealSegmentSource(currentSegment)
				&& !shouldParentElementOverrideCurrentSegment(currentSegment, element)) {
			return null;
		}
		return new P3ResolveResult(
				chain,
				preferResolvedSegmentShape(element.shape, currentResult.currentShape),
				element.valueId,
				element.provenance,
				parentResult.currentValue,
				parentResult.currentOccurrence,
				appendResolvedSegment(parentResult.resolvedSegments, element, currentResult.currentShape),
				java.util.Collections.emptyList(),
				currentResult.diagnostics
		);
	}

	private @Nullable P3ResolvedElement findParentObjectMemberResolvedElement(
			@NotNull String parentChain,
			@NotNull String lookupName,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult currentResult,
			@Nullable List<VirtualFile> classFiles
	) {
		P3ResolvedValueRef receiverValue = currentResult.receiverValue;
		if (receiverValue == null || !hasObjectCompletionShape(receiverValue.shape)) {
			return null;
		}
		P3ResolvedElement element = findObjectMemberResolvedElement(
				parentChain,
				lookupName,
				context,
				receiverValue.shape,
				receiverValue,
				classFiles,
				null,
				shouldResolveTargetedMemberShape(context, false)
		);
		P3ResolvedSegment currentSegment = lastResolvedSegmentForLookup(currentResult, lookupName);
		if (element == null
				|| (hasResolvedRealSegmentSource(currentSegment)
				&& !shouldParentElementOverrideCurrentSegment(currentSegment, element))) {
			return null;
		}
		return element;
	}

	private @Nullable P3ResolveResult buildResultFromParentElement(
			@NotNull String chain,
			@NotNull P3ResolveResult currentResult,
			@NotNull P3ResolvedElement element
	) {
		P3ResolvedValueRef receiverValue = currentResult.receiverValue;
		if (receiverValue == null) {
			return null;
		}
		return new P3ResolveResult(
				chain,
				preferResolvedSegmentShape(element.shape, currentResult.currentShape),
				element.valueId,
				element.provenance,
				receiverValue,
				receiverValue.occurrence,
				appendResolvedSegment(parentSegments(currentResult), element, currentResult.currentShape),
				java.util.Collections.emptyList(),
				currentResult.diagnostics
		);
	}

	private static @NotNull List<P3ResolvedSegment> parentSegments(@NotNull P3ResolveResult result) {
		if (result.resolvedSegments.isEmpty()) {
			return java.util.Collections.emptyList();
		}
		return result.resolvedSegments.subList(0, result.resolvedSegments.size() - 1);
	}

	private static @NotNull List<P3ResolvedSegment> appendResolvedSegment(
			@NotNull List<P3ResolvedSegment> parentSegments,
			@NotNull P3ResolvedElement element,
			@NotNull P3ResolvedShape currentShape
	) {
		ArrayList<P3ResolvedSegment> segments = new ArrayList<>(parentSegments);
		segments.add(new P3ResolvedSegment(
				element.lookupName,
				element.kind,
				preferResolvedSegmentShape(element.shape, currentShape),
				element.valueId,
				element.provenance,
				element.hashEntry
		));
		return segments;
	}

	private static boolean shouldSkipParentCompletionElementLookup(
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult currentResult,
			@Nullable P3ResolvedSegment currentSegment
	) {
		if (context.mode == P3ResolverContext.Mode.NAVIGATION
				&& context.lookupMode == P3ResolverContext.LookupMode.READ
				&& !context.completionItemsRequired
				&& isRealHashNavigationSegment(currentSegment)) {
			return true;
		}
		if (context.mode == P3ResolverContext.Mode.TYPE_INFERENCE
				&& context.lookupMode == P3ResolverContext.LookupMode.READ
				&& !context.completionItemsRequired
				&& isRealHashNavigationSegment(currentSegment)) {
			return true;
		}
		if (!hasResolvedRealSegmentSource(currentSegment)) {
			return false;
		}
		if (currentSegment.kind != P3ResolvedElement.Kind.HASH_KEY) {
			return true;
		}
		if (currentSegment.shape.hashKeys != null && !currentSegment.shape.hashKeys.isEmpty()) {
			return true;
		}
		if (context.mode == P3ResolverContext.Mode.NAVIGATION
				&& context.lookupMode == P3ResolverContext.LookupMode.READ
				&& !context.completionItemsRequired) {
			return true;
		}
		P3ResolvedValueRef receiverValue = currentResult.receiverValue;
		return receiverValue == null || !hasObjectCompletionShape(receiverValue.shape);
	}

	private static boolean isRealHashNavigationSegment(@Nullable P3ResolvedSegment segment) {
		return segment != null
				&& segment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& segment.hashEntry != null
				&& segment.hashEntry.file != null
				&& segment.hashEntry.offset >= 0
				&& !segment.hashEntry.syntheticReadChain
				&& segment.hasNavigationTarget;
	}

	private static @NotNull Map<String, P3HashEntry> chooseCompletionHashKeys(
			@Nullable Map<String, P3HashEntry> resolvedShapeKeys,
			@Nullable Map<String, P3HashEntry> chainKeys
	) {
		Map<String, P3HashEntry> merged = mergeHashEntryMaps(chainKeys, resolvedShapeKeys);
		return merged != null ? merged : java.util.Collections.emptyMap();
	}

	private static @Nullable P3ResolvedSegment lastResolvedSegmentForLookup(
			@NotNull P3ResolveResult result,
			@NotNull String lookupName
	) {
		if (result.resolvedSegments.isEmpty()) {
			return null;
		}
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		return lookupName.equals(segment.lookupName) ? segment : null;
	}

	private static boolean hasResolvedRealSegmentSource(@Nullable P3ResolvedSegment segment) {
		if (segment == null) {
			return false;
		}
		if (segment.hashEntry != null && segment.hashEntry.syntheticReadChain) {
			return false;
		}
		if (segment.provenance.synthetic) {
			return false;
		}
		if (segment.hashEntry != null
				&& segment.hashEntry.file != null
				&& segment.hashEntry.offset >= 0
				&& !segment.hashEntry.syntheticReadChain) {
			return true;
		}
		return segment.hasNavigationTarget;
	}

	private static boolean shouldParentElementOverrideCurrentSegment(
			@NotNull P3ResolvedSegment currentSegment,
			@NotNull P3ResolvedElement parentElement
	) {
		return currentSegment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& isParser3ObjectMemberKind(parentElement.kind);
	}

	private static @NotNull P3ResolvedShape preferResolvedSegmentShape(
			@NotNull P3ResolvedShape elementShape,
			@NotNull P3ResolvedShape currentShape
	) {
		return P3ResolvedShape.mergeGuardStub(elementShape, currentShape);
	}

	private static boolean isParser3ObjectMemberKind(@NotNull P3ResolvedElement.Kind kind) {
		return kind == P3ResolvedElement.Kind.CLASS_PROPERTY
				|| kind == P3ResolvedElement.Kind.GETTER
				|| kind == P3ResolvedElement.Kind.METHOD;
	}

	private @Nullable P3Provenance findGetterRootProvenance(
			@NotNull String chain,
			@NotNull P3ResolverContext context,
			@Nullable ChainResolveInfo chainInfo
	) {
		if (chainInfo == null || chainInfo.rootVariable == null) {
			return null;
		}
		P3MethodDeclaration getter = findGetterDefinitionForResolvedLocation(
				chain,
				context.currentFile,
				context.offset,
				chainInfo.rootVariable.file,
				chainInfo.rootVariable.offset
		);
		if (getter == null) {
			return null;
		}
		return new P3Provenance(
				P3Provenance.Kind.GETTER,
				getter.getFile(),
				getter.getOffset(),
				"@GET_" + getter.getName(),
				false
		);
	}

	private @Nullable P3ResolveResult buildBuiltinStaticPropertyResolveResult(
			@NotNull String chain,
			@NotNull P3ResolverContext context
	) {
		P3ResolvedShape shape = resolveBuiltinStaticPropertyShape(chain, context);
		if (shape == null || shape.className.isEmpty()) {
			if (!isSupportedUnknownBuiltinStaticProperty(chain)) {
				return null;
			}
			shape = new P3ResolvedShape(P3VariableFileIndex.UNKNOWN_TYPE, null, null, null);
		}
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.BUILTIN,
				null,
				-1,
				chain,
				false
		);
		P3ValueId valueId = P3ValueId.of("builtin:" + chain);
		return new P3ResolveResult(
				chain,
				shape,
				valueId,
				provenance,
				null,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
	}

	private @Nullable P3VariableOccurrence findCurrentFileRootOccurrence(
			@NotNull P3ResolverContext context,
			@Nullable ChainResolveInfo chainInfo
	) {
		if (chainInfo == null || chainInfo.rootVariable == null) return null;
		VisibleVariable root = chainInfo.rootVariable;
		if (!root.file.equals(context.currentFile)) return null;
		CursorContext cursorContext = buildCursorContext(context.currentFile, context.offset);
		for (P3VariableOccurrence occurrence : parseCurrentFileOccurrences(
				cursorContext,
				context.currentFile,
				context.offset
		)) {
			if (occurrence.offset == root.offset && occurrence.varKey.equals(root.varKey)) {
				return occurrence;
			}
		}
		return null;
	}

	private @NotNull P3CompletionElementsResult buildResolvedCompletionElements(
			@NotNull String parentChain,
			@NotNull VirtualFile currentFile,
			@NotNull P3ResolverContext context,
			@Nullable ChainResolveInfo chainInfo,
			@NotNull Map<String, P3HashEntry> hashKeys,
			@NotNull P3ResolveResult receiverResult
	) {
		long totalStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		LinkedHashMap<String, P3ResolvedElement> elements = new LinkedHashMap<>();
		ArrayList<P3ResolverDiagnostic> diagnostics = new ArrayList<>();
		List<String> columns = chainInfo != null ? chainInfo.columns : receiverResult.currentShape.columns;
		Map<String, P3HashEntry> completionHashKeys = completionHashKeys(hashKeys);
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements START"
					+ " parentChain=" + parentChain
					+ " class=" + receiverResult.currentShape.className
					+ " columns=" + (columns != null ? columns.size() : 0)
					+ " hashKeys=" + completionHashKeys.size()
					+ " mode=" + context.mode
					+ " lookup=" + context.lookupMode);
		}
		if (columns != null) {
			long columnsStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			for (String column : columns) {
				if (column == null || column.isEmpty()) continue;
				ColumnSource columnSource = chainInfo != null
						? findTableColumnSource(chainInfo, column)
						: new ColumnSource(
								receiverResult.currentValue.navigationFile,
								receiverResult.currentValue.navigationOffset
						);
				putResolvedCompletionElement(elements, P3ResolvedElement.tableColumn(
						parentChain,
						receiverResult.currentValue.valueId,
						column,
						chainInfo != null ? chainInfo.columnShape : receiverResult.currentShape.columnShape,
						receiverResult.currentValue.provenance,
						columnSource.file,
						columnSource.offset
				), diagnostics);
			}
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements columns"
						+ " parentChain=" + parentChain
						+ " elapsed=" + (System.currentTimeMillis() - columnsStart) + "ms"
						+ " elements=" + elements.size());
			}
		}
		boolean deferChildShape = shouldDeferChildCompletionShapes(completionHashKeys, context);
		long hashStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		for (Map.Entry<String, P3HashEntry> entry : completionHashKeys.entrySet()) {
			if ("*".equals(entry.getKey()) || P3VariableParser.isDeletedHashEntry(entry.getValue())) {
				continue;
			}
			long entryStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			P3HashEntry entryInfo = enrichHashEntryFromResolvedChildResult(
					parentChain,
					entry.getKey(),
					entry.getValue(),
					context,
					deferChildShape
			);
			putResolvedCompletionElement(elements, P3ResolvedElement.hashKey(
					parentChain,
					receiverResult.currentValue.valueId,
					entry.getKey(),
					entryInfo,
					currentFile
			), diagnostics);
			if (DEBUG_PERF) {
				long entryElapsed = System.currentTimeMillis() - entryStart;
				if (entryElapsed > 20) {
					System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements hashEntry SLOW"
							+ " parentChain=" + parentChain
							+ " key=" + entry.getKey()
							+ " class=" + entryInfo.className
							+ " nested=" + (entryInfo.nestedKeys != null ? entryInfo.nestedKeys.size() : 0)
							+ " elapsed=" + entryElapsed + "ms");
				}
			}
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements hash"
					+ " parentChain=" + parentChain
					+ " elapsed=" + (System.currentTimeMillis() - hashStart) + "ms"
					+ " elements=" + elements.size()
					+ " deferChildShape=" + deferChildShape);
		}
		long classStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		for (P3ResolvedElement classMember : buildClassCompletionElements(parentChain, context, receiverResult)) {
			putResolvedCompletionElement(elements, classMember, diagnostics);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements classMembers"
					+ " parentChain=" + parentChain
					+ " elapsed=" + (System.currentTimeMillis() - classStart) + "ms"
					+ " elements=" + elements.size());
			System.out.println("[P3VarIndex.PERF] buildResolvedCompletionElements TOTAL"
					+ " parentChain=" + parentChain
					+ " elements=" + elements.size()
					+ " diagnostics=" + diagnostics.size()
					+ " elapsed=" + (System.currentTimeMillis() - totalStart) + "ms");
		}
		return new P3CompletionElementsResult(
				new ArrayList<>(elements.values()),
				diagnostics
		);
	}

	private @NotNull P3HashEntry enrichHashEntryFromResolvedChildResult(
			@NotNull String parentChain,
			@NotNull String lookupName,
			@NotNull P3HashEntry entry,
			@NotNull P3ResolverContext context,
			boolean deferChildShape
	) {
		if (hasConcreteCompletionShape(entry)) {
			return entry;
		}
		String childChain = parentChain + "." + lookupName;
		if (shouldDeferChildCompletionShape(entry, context, deferChildShape)) {
			if (DEBUG_PERF) {
				System.out.println("[P3VarIndex.PERF] deferChildCompletionShape child=" + childChain
						+ " class=" + entry.className
						+ " source=" + entry.sourceVarKey
						+ " method=" + entry.methodName
						+ " targetClass=" + entry.targetClassName
						+ " receiver=" + entry.receiverVarKey
						+ " synthetic=" + entry.syntheticReadChain);
			}
			return entry;
		}
		if (!needsResolvedChildCompletionShape(entry) && entry.file == null && entry.offset < 0) {
			return entry;
		}
		String resolvingKey = "completionChildShape|" + context.currentFile.getPath() + "|" + context.offset + "|" + childChain;
		if (!context.resolvingVarKeys.add(resolvingKey)) {
			return entry;
		}
		try {
			P3ResolveResult childResult = resolveChainResult(
					childChain,
					context.withLookupMode(P3ResolverContext.LookupMode.READ).withCompletionItemsRequired(false)
			);
			if (childResult == null) {
				return entry;
			}
			P3ResolvedShape childShape = childResult.currentShape;
			if (!hasResolvedCompletionShape(childShape)) {
				return entry;
			}
			Map<String, P3HashEntry> nestedKeys = mergeHashEntryMaps(childShape.hashKeys, entry.nestedKeys);
			return new P3HashEntry(
					preferResolvedClassName(entry.className, childShape.className),
					childShape.columns != null ? childShape.columns : entry.columns,
					childShape.columnShape != null ? childShape.columnShape : entry.columnShape,
					nestedKeys,
					entry.offset,
					entry.file,
					entry.sourceVarKey,
					entry.methodName,
					entry.targetClassName,
					entry.receiverVarKey,
					entry.syntheticReadChain
			);
		} finally {
			context.resolvingVarKeys.remove(resolvingKey);
		}
	}

	private static boolean needsResolvedChildCompletionShape(@NotNull P3HashEntry entry) {
		return entry.sourceVarKey != null
				|| entry.methodName != null
				|| entry.targetClassName != null
				|| entry.receiverVarKey != null
				|| entry.syntheticReadChain;
	}

	private static boolean shouldDeferChildCompletionShapes(
			@NotNull Map<String, P3HashEntry> hashKeys,
			@NotNull P3ResolverContext context
	) {
		if (context.mode == P3ResolverContext.Mode.NAVIGATION && context.completionItemsRequired) {
			return true;
		}
		if (context.mode != P3ResolverContext.Mode.COMPLETION || !context.completionItemsRequired) {
			return false;
		}
		if (context.lookupMode == P3ResolverContext.LookupMode.CALL) {
			return true;
		}
		int expensiveChildShapes = 0;
		for (P3HashEntry entry : hashKeys.values()) {
			if (entry == null
					|| P3VariableParser.isDeletedHashEntry(entry)
					|| hasConcreteCompletionShape(entry)
					|| (!needsResolvedChildCompletionShape(entry) && entry.file == null && entry.offset < 0)) {
				continue;
			}
			expensiveChildShapes++;
			if (expensiveChildShapes > 4) {
				return true;
			}
		}
		return false;
	}

	private static boolean shouldDeferChildCompletionShape(
			@NotNull P3HashEntry entry,
			@NotNull P3ResolverContext context,
			boolean deferChildShape
	) {
		return deferChildShape
				&& (context.mode == P3ResolverContext.Mode.COMPLETION
				|| context.mode == P3ResolverContext.Mode.NAVIGATION)
				&& context.completionItemsRequired
				&& !hasConcreteCompletionShape(entry);
	}

	private static boolean hasConcreteCompletionShape(@NotNull P3HashEntry entry) {
		if (entry.nestedKeys != null || entry.columns != null || entry.columnShape != null) {
			return true;
		}
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(entry.className)) {
			return false;
		}
		return entry.className != null
				&& !entry.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(entry.className)
				&& !"string".equals(entry.className);
	}

	private static boolean hasResolvedCompletionShape(@NotNull P3ResolvedShape shape) {
		if (shape.hashKeys != null && !shape.hashKeys.isEmpty()) return true;
		if (shape.columns != null && !shape.columns.isEmpty()) return true;
		return shape.className != null
				&& !shape.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(shape.className)
				&& !"string".equals(shape.className);
	}

	private static @NotNull String preferResolvedClassName(
			@NotNull String entryClassName,
			@Nullable String resolvedClassName
	) {
		if (resolvedClassName == null
				|| resolvedClassName.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(resolvedClassName)) {
			return entryClassName;
		}
		if (P3VariableFileIndex.UNKNOWN_TYPE.equals(entryClassName)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(entryClassName)
				|| "string".equals(entryClassName)) {
			return resolvedClassName;
		}
		return entryClassName;
	}

	private static void putResolvedCompletionElement(
			@NotNull LinkedHashMap<String, P3ResolvedElement> elements,
			@NotNull P3ResolvedElement element,
			@NotNull ArrayList<P3ResolverDiagnostic> diagnostics
	) {
		diagnostics.add(new P3ResolverDiagnostic(
				P3ResolverDiagnostic.Kind.CANDIDATE,
				"completion candidate: " + element.lookupName,
				element,
				null
		));
		P3ResolvedElement existing = elements.get(element.lookupName);
		if (existing == null) {
			elements.put(element.lookupName, element);
			return;
		}
		P3ResolvedElement winner = selectResolvedElementWinner(
				existing,
				element,
				P3ResolvedElementSelectionMode.COMPLETION_RENDER
		);
		P3ResolvedElement rejected = winner == existing ? element : existing;
		diagnostics.add(new P3ResolverDiagnostic(
				P3ResolverDiagnostic.Kind.CONFLICT,
				"duplicate completion item: " + element.lookupName,
				rejected,
				null
		));
		elements.put(element.lookupName, winner);
	}

	private static void putResolvedCompletionElement(
			@NotNull LinkedHashMap<String, P3ResolvedElement> elements,
			@NotNull P3ResolvedElement element
	) {
		putResolvedCompletionElement(elements, element, new ArrayList<>());
	}

	private static @NotNull P3ResolvedElement selectResolvedElementWinner(
			@Nullable P3ResolvedElement current,
			@NotNull P3ResolvedElement candidate,
			@NotNull P3ResolvedElementSelectionMode mode
	) {
		if (current == null) {
			return candidate;
		}
		if (mode == P3ResolvedElementSelectionMode.COMPLETION_RENDER) {
			if (isAlwaysReplacingCompletionKind(candidate.kind)) {
				return candidate;
			}
			if (current.kind == P3ResolvedElement.Kind.HASH_KEY && isParser3ObjectMemberKind(candidate.kind)) {
				return candidate;
			}
			return current;
		}
		if (candidate.hasNavigationTarget && !current.hasNavigationTarget) {
			return candidate;
		}
		if (!candidate.provenance.synthetic && current.provenance.synthetic) {
			return candidate;
		}
		if (isParser3ObjectMemberKind(candidate.kind) && !isParser3ObjectMemberKind(current.kind)) {
			return candidate;
		}
		if (candidate.priority > current.priority
				&& candidate.hasNavigationTarget
				&& !current.hasNavigationTarget) {
			return candidate;
		}
		return current;
	}

	private enum P3ResolvedElementSelectionMode {
		COMPLETION_RENDER,
		PARENT_RESOLVE
	}

	private static final class P3CompletionElementsResult {
		final @NotNull List<P3ResolvedElement> elements;
		final @NotNull List<P3ResolverDiagnostic> diagnostics;

		P3CompletionElementsResult(
				@NotNull List<P3ResolvedElement> elements,
				@NotNull List<P3ResolverDiagnostic> diagnostics
		) {
			this.elements = elements;
			this.diagnostics = diagnostics;
		}
	}

	private static boolean isAlwaysReplacingCompletionKind(@NotNull P3ResolvedElement.Kind kind) {
		return kind == P3ResolvedElement.Kind.GETTER
				|| kind == P3ResolvedElement.Kind.BUILTIN_PROPERTY
				|| kind == P3ResolvedElement.Kind.METHOD
				|| kind == P3ResolvedElement.Kind.BUILTIN_METHOD;
	}

	private @Nullable P3ResolvedElement findObjectMemberResolvedElement(
			@NotNull String parentChain,
			@NotNull String lookupName,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolvedShape receiverShape,
			@NotNull P3ResolvedValueRef receiverValue,
			@Nullable List<VirtualFile> explicitClassFiles,
			@Nullable P3MethodCallType methodCallType,
			boolean shapeRequired
	) {
		String className = receiverShape.className;
		String staticPropertyClassName = resolveBuiltinStaticPropertyType(parentChain, context);
		if (staticPropertyClassName != null) {
			className = staticPropertyClassName;
		} else if (context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& isSupportedUnknownBuiltinStaticProperty(parentChain)) {
			return findElementByLookupName(buildDynamicBuiltinMethodElements(parentChain), lookupName);
		}
		if (className == null || className.isEmpty()) {
			if (context.lookupMode == P3ResolverContext.LookupMode.CALL
					&& (isSupportedUnknownBuiltinStaticProperty(parentChain)
					|| receiverValue.hasNavigationTarget
					|| receiverValue.provenance.kind == P3Provenance.Kind.METHOD
					|| receiverValue.provenance.kind == P3Provenance.Kind.BUILTIN)) {
				return findElementByLookupName(buildDynamicBuiltinMethodElements(parentChain), lookupName);
			}
			return null;
		}
		if (Parser3BuiltinMethods.isBuiltinClass(className) && methodCallType == null) {
			return findElementByLookupName(
					buildBuiltinClassCompletionElements(parentChain, className, context.lookupMode),
					lookupName
			);
		}
		List<VirtualFile> classSearchFiles = explicitClassFiles != null
				? explicitClassFiles
				: getScopeContextForRequest(context.currentFile, context.offset).getClassSearchFilesForClass(className);
		boolean visibleUserClassForExplicitCall = methodCallType != null
				&& !P3ClassIndex.getInstance(project).findInFiles(className, classSearchFiles).isEmpty();
		if (Parser3BuiltinMethods.isBuiltinClass(className) && !visibleUserClassForExplicitCall) {
			return findElementByLookupName(
					buildBuiltinClassCompletionElements(parentChain, className, context.lookupMode, methodCallType),
					lookupName
			);
		}

		P3ResolvedElement method = findElementByLookupName(resolveUserClassMethodElements(
				className,
				lookupName,
				receiverValue.valueId,
				classSearchFiles,
				context.lookupMode == P3ResolverContext.LookupMode.CALL,
				true,
				methodCallType,
				shapeRequired
		), lookupName);
		if (method != null) {
			return method;
		}
		return getClassVariableResolvedElement(className, lookupName, classSearchFiles, shapeRequired);
	}

	private static boolean shouldResolveTargetedMemberShape(
			@NotNull P3ResolverContext context,
			boolean intermediateSegment
	) {
		return intermediateSegment
				|| context.finalReadSegmentShapeRequired
				|| context.lookupMode == P3ResolverContext.LookupMode.CALL
				|| context.mode != P3ResolverContext.Mode.NAVIGATION
				|| context.completionItemsRequired;
	}

	private static @Nullable P3ResolvedElement findElementByLookupName(
			@NotNull List<P3ResolvedElement> elements,
			@NotNull String lookupName
	) {
		for (P3ResolvedElement element : elements) {
			if (lookupName.equals(element.lookupName)) {
				return element;
			}
		}
		return null;
	}

	private static @NotNull P3ResolvedSegment resolvedSegmentFromElement(
			@NotNull String lookupName,
			@NotNull P3ResolvedElement element
	) {
		return new P3ResolvedSegment(
				lookupName,
				element.kind,
				element.shape,
				element.valueId,
				element.provenance,
				element.hashEntry
		);
	}

	private @NotNull List<P3ResolvedElement> buildClassCompletionElements(
			@NotNull String parentChain,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult receiverResult
	) {
		return buildClassCompletionElements(parentChain, context, receiverResult, null, null);
	}

	/**
	 * Общий вход для completion свойств/методов уже известного класса.
	 * Нужен для синтаксиса без обычного receiver-chain, например `$BASE:`.
	 */
	public @NotNull List<P3ResolvedElement> resolveClassCompletionElements(
			@NotNull String className,
			@NotNull P3ValueId receiverValueId,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> explicitClassFiles
	) {
		return resolveClassCompletionElements(className, receiverValueId, context, explicitClassFiles, null);
	}

	/**
	 * Общий вход для completion методов класса с явным режимом Parser3-вызова.
	 * `^Class:method[]` и `^Class::method[]` используют один resolver, но разные method call filters.
	 */
	public @NotNull List<P3ResolvedElement> resolveClassCompletionElements(
			@NotNull String className,
			@NotNull P3ValueId receiverValueId,
			@NotNull P3ResolverContext context,
			@Nullable List<VirtualFile> explicitClassFiles,
			@Nullable P3MethodCallType methodCallType
	) {
		P3ResolveResult receiverResult = new P3ResolveResult(
				"class:" + className,
				new P3ResolvedShape(className, null, null, null),
				receiverValueId,
				new P3Provenance(
						P3Provenance.Kind.UNKNOWN,
						context.currentFile,
						context.offset,
						"class:" + className,
						false
				),
				null,
				java.util.Collections.emptyList(),
				java.util.Collections.emptyList()
		);
		return buildClassCompletionElements(
				receiverResult.chain,
				context,
				receiverResult,
				explicitClassFiles,
				methodCallType
		);
	}

	private @NotNull List<P3ResolvedElement> buildClassCompletionElements(
			@NotNull String parentChain,
			@NotNull P3ResolverContext context,
			@NotNull P3ResolveResult receiverResult,
			@Nullable List<VirtualFile> explicitClassFiles,
			@Nullable P3MethodCallType methodCallType
	) {
		P3ResolvedValueRef receiverValue = receiverResult.currentValue;
		String className = receiverResult.currentShape.className;
		String staticPropertyClassName = resolveBuiltinStaticPropertyType(parentChain, context);
		if (staticPropertyClassName != null) {
			className = staticPropertyClassName;
		} else if (context.lookupMode == P3ResolverContext.LookupMode.CALL
				&& isSupportedUnknownBuiltinStaticProperty(parentChain)) {
			return buildDynamicBuiltinMethodElements(parentChain);
		}
		if (className == null || className.isEmpty()) {
			if (context.lookupMode == P3ResolverContext.LookupMode.CALL
					&& (isSupportedUnknownBuiltinStaticProperty(parentChain)
					|| receiverValue.hasNavigationTarget
					|| receiverValue.provenance.kind == P3Provenance.Kind.METHOD
					|| receiverValue.provenance.kind == P3Provenance.Kind.BUILTIN)) {
				return buildDynamicBuiltinMethodElements(parentChain);
			}
			return java.util.Collections.emptyList();
		}
		if (Parser3BuiltinMethods.isBuiltinClass(className) && methodCallType == null) {
			return buildBuiltinClassCompletionElements(parentChain, className, context.lookupMode);
		}
		List<VirtualFile> classSearchFiles = explicitClassFiles != null
				? explicitClassFiles
				: getScopeContextForRequest(context.currentFile, context.offset).getClassSearchFilesForClass(className);
		boolean visibleUserClassForExplicitCall = methodCallType != null
				&& !P3ClassIndex.getInstance(project).findInFiles(className, classSearchFiles).isEmpty();
		if (Parser3BuiltinMethods.isBuiltinClass(className) && !visibleUserClassForExplicitCall) {
			return buildBuiltinClassCompletionElements(parentChain, className, context.lookupMode, methodCallType);
		}

		LinkedHashMap<String, P3ResolvedElement> result = new LinkedHashMap<>();
		List<P3ResolvedElement> methods = getUserClassMethodResolvedElements(
				className,
				receiverValue.valueId,
				classSearchFiles,
				context.lookupMode == P3ResolverContext.LookupMode.CALL,
				true,
				methodCallType
		);
		Set<String> methodNames = new HashSet<>();
		for (P3ResolvedElement method : methods) {
			methodNames.add(method.lookupName);
			putResolvedCompletionElement(result, method);
		}
		for (P3ResolvedElement classVariable : getClassVariableResolvedElements(className, classSearchFiles)) {
			if (methodNames.contains(classVariable.lookupName)) {
				continue;
			}
			putResolvedCompletionElement(result, classVariable);
		}
		return new ArrayList<>(result.values());
	}

	private @Nullable String resolveBuiltinStaticPropertyType(
			@NotNull String parentChain,
			@NotNull P3ResolverContext context
	) {
		P3ResolvedShape shape = resolveBuiltinStaticPropertyShape(parentChain, context);
		return shape != null ? shape.className : null;
	}

	private @Nullable P3ResolvedShape resolveBuiltinStaticPropertyShape(
			@NotNull String parentChain,
			@NotNull P3ResolverContext context
	) {
		int colon = parentChain.indexOf(':');
		if (colon <= 0 || colon >= parentChain.length() - 1) {
			return null;
		}
		if (parentChain.indexOf('.', colon + 1) >= 0) {
			return null;
		}

		String className = parentChain.substring(0, colon);
		String propertyName = parentChain.substring(colon + 1);
		if (!Parser3BuiltinMethods.supportsStaticPropertyAccess(className)) {
			return null;
		}
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getStaticPropertiesForClass(className)) {
			if (propertyName.equals(property.name)) {
				if (property.returnType == null) {
					return null;
				}
				return new P3ResolvedShape(
						property.returnType,
						null,
						null,
						hashKeysFromBuiltinFields(className, property.name)
				);
			}
		}

		String currentText = loadCurrentFileText(context.currentFile);
		if (currentText != null
				&& Parser3BuiltinStaticPropertyUsageUtils
				.collectPropertyNames(currentText, className, context.offset)
				.contains(propertyName)) {
			return new P3ResolvedShape(
					Parser3BuiltinStaticPropertyUsageUtils.getLocalPropertyTypeText(className),
					null,
					null,
					null
			);
		}
		return null;
	}

	private static @Nullable Map<String, P3HashEntry> hashKeysFromBuiltinFields(
			@NotNull String className,
			@NotNull String propertyName
	) {
		List<Parser3BuiltinMethods.BuiltinField> fields =
				Parser3BuiltinMethods.getStaticPropertyFieldsForClass(className, propertyName);
		if (fields.isEmpty()) {
			return null;
		}
		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		for (Parser3BuiltinMethods.BuiltinField field : fields) {
			result.put(field.name, new P3HashEntry(field.returnType, null, null, -1, field.description));
		}
		return result;
	}

	private static boolean isSupportedUnknownBuiltinStaticProperty(@NotNull String parentChain) {
		int colon = parentChain.indexOf(':');
		if (colon <= 0 || colon >= parentChain.length() - 1) {
			return false;
		}
		if (parentChain.indexOf('.', colon + 1) >= 0) {
			return false;
		}
		String className = parentChain.substring(0, colon);
		String propertyName = parentChain.substring(colon + 1);
		if (propertyName.isEmpty() || !Parser3BuiltinMethods.supportsStaticPropertyAccess(className)) {
			return false;
		}
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getStaticPropertiesForClass(className)) {
			if (propertyName.equals(property.name)) {
				return false;
			}
		}
		return true;
	}

	private @Nullable String loadCurrentFileText(@NotNull VirtualFile currentFile) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(currentFile);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getText();
		}
		try {
			return VfsUtilCore.loadText(currentFile);
		} catch (IOException ignored) {
			return null;
		}
	}

	private @NotNull List<P3ResolvedElement> buildBuiltinClassCompletionElements(
			@NotNull String parentChain,
			@NotNull String className,
			@NotNull P3ResolverContext.LookupMode lookupMode
	) {
		return buildBuiltinClassCompletionElements(parentChain, className, lookupMode, null);
	}

	private @NotNull List<P3ResolvedElement> buildBuiltinClassCompletionElements(
			@NotNull String parentChain,
			@NotNull String className,
			@NotNull P3ResolverContext.LookupMode lookupMode,
			@Nullable P3MethodCallType methodCallType
	) {
		ArrayList<P3ResolvedElement> result = new ArrayList<>();
		if (lookupMode == P3ResolverContext.LookupMode.CALL) {
			for (Parser3BuiltinMethods.BuiltinCallable method : getBuiltinCallablesForClassCall(className, methodCallType)) {
				result.add(P3ResolvedElement.builtin(
						method.name,
						P3ResolvedElement.Kind.BUILTIN_METHOD,
						className,
						parentChain + "." + method.name
				));
			}
		}
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getPropertiesForClass(className)) {
			String typeText = property.returnType != null ? property.returnType : className;
			result.add(P3ResolvedElement.builtinProperty(
					property.name,
					className,
					typeText,
					parentChain + "." + property.name
			));
		}
		return result;
	}

	private static @NotNull List<Parser3BuiltinMethods.BuiltinCallable> getBuiltinCallablesForClassCall(
			@NotNull String className,
			@Nullable P3MethodCallType methodCallType
	) {
		if (methodCallType == P3MethodCallType.CONSTRUCTOR) {
			return Parser3BuiltinMethods.getConstructorsForClass(className);
		}
		if (methodCallType == P3MethodCallType.STATIC) {
			return Parser3BuiltinMethods.getStaticMethodsForClass(className);
		}
		return Parser3BuiltinMethods.getMethodsForClass(className);
	}

	private @NotNull List<P3ResolvedElement> buildDynamicBuiltinMethodElements(
			@NotNull String parentChain
	) {
		LinkedHashMap<String, P3ResolvedElement> result = new LinkedHashMap<>();
		for (Parser3BuiltinMethods.CaretConstructor meta : Parser3BuiltinMethods.getAllMethodsMeta()) {
			result.putIfAbsent(meta.callable.name, P3ResolvedElement.builtin(
					meta.callable.name,
					P3ResolvedElement.Kind.BUILTIN_METHOD,
					meta.className,
					parentChain + "." + meta.callable.name
			));
		}
		return new ArrayList<>(result.values());
	}

	private @NotNull List<P3ResolvedElement> getUserClassMethodResolvedElements(
			@NotNull String className,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters
	) {
		return getUserClassMethodResolvedElements(
				className,
				receiverValueId,
				visibleFiles,
				includeMethods,
				includeGetters,
				null
		);
	}

	private @NotNull List<P3ResolvedElement> getUserClassMethodResolvedElements(
			@NotNull String className,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters,
			@Nullable P3MethodCallType methodCallType
	) {
		return getUserClassMethodResolvedElements(
				className,
				receiverValueId,
				visibleFiles,
				includeMethods,
				includeGetters,
				methodCallType,
				new HashSet<>()
		);
	}

	private @NotNull List<P3ResolvedElement> getUserClassMethodResolvedElements(
			@NotNull String className,
			@NotNull P3ValueId receiverValueId,
			@NotNull List<VirtualFile> visibleFiles,
			boolean includeMethods,
			boolean includeGetters,
			@Nullable P3MethodCallType methodCallType,
			@NotNull Set<String> visitedClasses
	) {
		if (!visitedClasses.add(className)) {
			return java.util.Collections.emptyList();
		}

		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		List<P3ClassDeclaration> visibleClassDecls = classIndex.findInFiles(className, visibleFiles);
		if (visibleClassDecls.isEmpty()) {
			return java.util.Collections.emptyList();
		}

		ArrayList<VirtualFile> classFiles = new ArrayList<>();
		for (P3ClassDeclaration declaration : visibleClassDecls) {
			if (!classFiles.contains(declaration.getFile())) {
				classFiles.add(declaration.getFile());
			}
		}

		LinkedHashMap<String, P3ResolvedElement> result = new LinkedHashMap<>();
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		for (VirtualFile classFile : classFiles) {
			for (P3MethodDeclaration method : methodIndex.findInFile(classFile)) {
				if (!isMethodAllowedForResolverCall(method, methodCallType)) {
					continue;
				}
				boolean getter = method.isGetter();
				if (getter && !includeGetters) {
					continue;
				}
				if (!getter && !includeMethods) {
					continue;
				}
				String ownerClass = method.getOwnerClass();
				if (ownerClass != null && !className.equals(ownerClass)) {
					continue;
				}
				P3ResolvedShape methodShape = getter
						? resolveGetterMethodShape(method, visibleFiles)
						: new P3ResolvedShape(
								method.getResultType() != null ? method.getResultType() : className,
								null,
								null,
								null
						);
				result.put(method.getName(), P3ResolvedElement.sourceBacked(
						method.getName(),
						getter ? P3ResolvedElement.Kind.GETTER : P3ResolvedElement.Kind.METHOD,
						methodShape,
						receiverValueId,
						getter ? P3Provenance.Kind.GETTER : P3Provenance.Kind.METHOD,
						method.getFile(),
						method.getOffset(),
						"@" + method.getName()
				));
			}
		}

		P3ClassDeclaration lastClassDeclaration = visibleClassDecls.get(visibleClassDecls.size() - 1);
		String baseClassName = lastClassDeclaration.getBaseClassName();
		if (baseClassName != null && !baseClassName.isEmpty()) {
			for (P3ResolvedElement baseElement : getUserClassMethodResolvedElements(
					baseClassName,
					receiverValueId,
					visibleFiles,
					includeMethods,
					includeGetters,
					methodCallType,
					visitedClasses
			)) {
				result.putIfAbsent(baseElement.lookupName, baseElement);
			}
		}
		return new ArrayList<>(result.values());
	}

	private static boolean isMethodAllowedForResolverCall(
			@NotNull P3MethodDeclaration method,
			@Nullable P3MethodCallType methodCallType
	) {
		if (methodCallType == P3MethodCallType.STATIC) {
			return method.getCallType().allowsStaticCall();
		}
		if (methodCallType == P3MethodCallType.ANY) {
			return true;
		}
		return method.getCallType().allowsDynamicCall();
	}

	private @NotNull P3ResolvedShape resolveGetterMethodShape(
			@NotNull P3MethodDeclaration method,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ResolvedMethodResult resolvedResult = P3MethodDocTypeResolver.getInstance(project)
				.getMethodResolveResult(method.getName(), method.getOwnerClass(), visibleFiles);
		if (resolvedResult != null) {
			return resolvedResult.valueRef.shape;
		}
		return new P3ResolvedShape(
				method.getResultType() != null ? method.getResultType() : P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null
		);
	}

	private @NotNull ColumnSource findTableColumnSource(
			@NotNull ChainResolveInfo chainInfo,
			@NotNull String column
	) {
		VirtualFile sourceFile = null;
		int sourceOffset = -1;
		if (chainInfo.hashEntry != null && chainInfo.hashEntry.columns != null
				&& chainInfo.hashEntry.columns.contains(column)) {
			sourceFile = chainInfo.hashEntry.file;
			sourceOffset = chainInfo.hashEntry.offset;
		}
		if ((sourceFile == null || sourceOffset < 0) && chainInfo.rootVariable != null) {
			sourceFile = chainInfo.rootVariable.file;
			sourceOffset = chainInfo.rootVariable.offset;
		}
		if (sourceFile == null || sourceOffset < 0) {
			return ColumnSource.EMPTY;
		}

		String text = loadTextForColumnSource(sourceFile);
		if (text == null) {
			return ColumnSource.EMPTY;
		}
		int columnOffset = findTableColumnOffsetInDefinitionText(text, sourceOffset, column);
		return columnOffset >= 0 ? new ColumnSource(sourceFile, columnOffset) : ColumnSource.EMPTY;
	}

	private @NotNull P3Provenance buildTableColumnProvenance(
			@NotNull String sourceExpression,
			@NotNull String column,
			@Nullable VisibleVariable rootVar,
			@Nullable P3HashEntry currentEntry,
			@NotNull VirtualFile currentFile
	) {
		VirtualFile sourceFile = null;
		int sourceOffset = -1;
		if (currentEntry != null && currentEntry.columns != null && currentEntry.columns.contains(column)) {
			sourceFile = currentEntry.file;
			sourceOffset = currentEntry.offset;
		}
		if ((sourceFile == null || sourceOffset < 0) && rootVar != null) {
			sourceFile = rootVar.file;
			sourceOffset = rootVar.offset;
		}
		if (sourceFile == null) {
			sourceFile = currentFile;
		}

		int columnOffset = -1;
		if (sourceOffset >= 0) {
			String text = loadTextForColumnSource(sourceFile);
			if (text != null) {
				columnOffset = findTableColumnOffsetInDefinitionText(text, sourceOffset, column);
			}
		}
		return new P3Provenance(
				P3Provenance.Kind.TABLE_COLUMN,
				sourceFile,
				columnOffset >= 0 ? columnOffset : sourceOffset,
				sourceExpression,
				false
		);
	}

	private @Nullable String loadTextForColumnSource(@NotNull VirtualFile file) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getText();
		}
		try {
			return VfsUtilCore.loadText(file);
		} catch (IOException ignored) {
			return null;
		}
	}

	public static int findTableColumnOffsetInDefinitionText(
			@NotNull String text,
			int sourceOffset,
			@NotNull String column
	) {
		if (sourceOffset < 0 || sourceOffset >= text.length() || column.isEmpty()) {
			return -1;
		}
		int searchLimit = Math.min(text.length(), sourceOffset + 4000);
		int constructorStart = findTableConstructorStart(text, sourceOffset, searchLimit);
		if (constructorStart < 0) {
			return -1;
		}
		int statementEnd = findTableConstructorBodyEnd(text, constructorStart, searchLimit);
		int occurrence = text.indexOf(column, constructorStart);
		while (occurrence >= 0 && occurrence < statementEnd) {
			int end = occurrence + column.length();
			if (isTableColumnNameBoundary(text, occurrence - 1)
					&& isTableColumnNameBoundary(text, end)) {
				return occurrence;
			}
			occurrence = text.indexOf(column, occurrence + 1);
		}
		return -1;
	}

	private static int findTableConstructorStart(
			@NotNull String text,
			int sourceOffset,
			int searchLimit
	) {
		String[] markers = {
				"^table::create",
				"^table:create",
				"^table::sql",
				"^table:sql",
				"table::create",
				"table:create",
				"table::sql",
				"table:sql"
		};
		int best = -1;
		for (String marker : markers) {
			int occurrence = text.indexOf(marker, sourceOffset);
			if (occurrence >= 0 && occurrence < searchLimit && (best < 0 || occurrence < best)) {
				best = occurrence;
			}
		}
		return best;
	}

	private static int findTableConstructorBodyEnd(
			@NotNull String text,
			int constructorStart,
			int searchLimit
	) {
		int bodyStart = -1;
		char open = 0;
		char close = 0;
		for (int i = constructorStart; i < searchLimit; i++) {
			char ch = text.charAt(i);
			if (ch == '[' || ch == '(' || ch == '{') {
				bodyStart = i;
				open = ch;
				close = ch == '[' ? ']' : ch == '(' ? ')' : '}';
				break;
			}
			if (ch == '\n' || ch == '\r') {
				return searchLimit;
			}
		}
		if (bodyStart < 0) {
			return searchLimit;
		}

		int depth = 0;
		for (int i = bodyStart; i < searchLimit; i++) {
			char ch = text.charAt(i);
			if (ch == open) {
				depth++;
			} else if (ch == close) {
				depth--;
				if (depth == 0) {
					return i + 1;
				}
			}
		}
		return searchLimit;
	}

	private static boolean isTableColumnNameBoundary(@NotNull String text, int offset) {
		if (offset < 0 || offset >= text.length()) return true;
		char ch = text.charAt(offset);
		return !Character.isLetterOrDigit(ch) && ch != '_' && ch != '-';
	}

	private static final class ColumnSource {
		private static final ColumnSource EMPTY = new ColumnSource(null, -1);

		private final @Nullable VirtualFile file;
		private final int offset;

		private ColumnSource(@Nullable VirtualFile file, int offset) {
			this.file = file;
			this.offset = offset;
		}
	}

	private @Nullable P3ResolveResult resolveSourceChainResultForHashKeys(
			@NotNull String chain,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		return resolveChainResult(
				chain,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ,
						false
				)
		);
	}

	private @Nullable P3ResolveResult resolveSourceChainResultForHashKeys(
			@NotNull String chain,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset,
			@NotNull java.util.Set<String> visitedValues,
			@NotNull java.util.Set<String> resolvingVarKeys
	) {
		return resolveChainResult(
				chain,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ,
						false
				).withResolutionState(visitedValues, resolvingVarKeys)
		);
	}

	private static @NotNull String extractRootVarKey(@NotNull String fullChain) {
		return P3VariableAccessExpression.parse(fullChain).root;
	}

	private static @Nullable String extractChainSuffixAfterRoot(@NotNull String fullChain) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(fullChain);
		if (expression.segments.size() <= 1) return null;
		return String.join(".", expression.segments.subList(1, expression.segments.size()));
	}

	private static @NotNull List<VirtualFile> preferFile(
			@NotNull List<VirtualFile> files,
			@NotNull VirtualFile preferred
	) {
		if (files.isEmpty() || preferred.equals(files.get(0)) || !files.contains(preferred)) {
			return files;
		}
		ArrayList<VirtualFile> result = new ArrayList<>(files.size());
		result.add(preferred);
		for (VirtualFile file : files) {
			if (!file.equals(preferred)) result.add(file);
		}
		return result;
	}

	private @Nullable SourceAssignmentInfo resolveSourceAssignmentChainFromParsed(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsed,
			@NotNull String rootVarKey,
			@NotNull CursorContext ctx,
			int maxOffset
	) {
		SourceAssignmentSelection selection = new SourceAssignmentSelection();
		for (String key : equivalentVariableKeysForContext(rootVarKey, ctx)) {
			String readPrefix = extractVarPrefix(key);
			List<P3VariableFileIndex.VariableRecord> infos = parsed.get(key);
			if (infos == null || infos.isEmpty()) continue;
			for (P3VariableFileIndex.VariableRecord info : infos) {
				if (info.offset >= maxOffset) continue;
				if (!isVariableVisible(info, ctx, readPrefix)) continue;
				selection.accept(info);
			}
		}
		P3VariableFileIndex.VariableRecord selected = selection.select();
		if (selected == null) return null;
		String chain = decodePlainSourceChain(selected.sourceVarKey);
		if (chain == null || chain.isEmpty()) return null;
		int lookupOffset = P3VariableEffectiveShape.decodeHashSourceLookupOffset(
				selected.sourceVarKey,
				selected.offset
		);
		return new SourceAssignmentInfo(chain, lookupOffset);
	}

	private @Nullable P3VariableFileIndex.VariableRecord resolveMethodCallAssignmentFromParsed(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsed,
			@NotNull String rootVarKey,
			@NotNull CursorContext ctx,
			int maxOffset
	) {
		P3VariableFileIndex.VariableRecord best = null;
		for (String key : equivalentVariableKeysForContext(rootVarKey, ctx)) {
			P3VariableFileIndex.VariableRecord candidate =
					selectVisibleParsedInfo(parsed, key, ctx, maxOffset,
							info -> info.methodName != null && !info.methodName.isEmpty());
			if (candidate != null && (best == null || candidate.offset > best.offset)) {
				best = candidate;
			}
		}
		return best;
	}

	private @Nullable ResultSourceInfo resolveResultSourceChainFromParsed(
			@NotNull PsiFile psiFile,
			@NotNull P3MethodDeclaration method
	) {
		String text = psiFile.getText();
		int methodStart = Math.max(0, method.getOffset());
		int methodEnd = findMethodEndOffset(method.getFile(), methodStart);
		if (methodEnd <= methodStart || methodEnd > text.length()) methodEnd = text.length();

		Map<String, List<P3VariableFileIndex.VariableRecord>> parsed =
				copyVariableFileData(P3VariableFileIndex.parseVariablesFromText(text));
		List<P3VariableFileIndex.VariableRecord> infos = parsed.get("result");
		if (infos == null || infos.isEmpty()) return null;

		String bestChain = null;
		int bestOffset = Integer.MIN_VALUE;
		for (P3VariableFileIndex.VariableRecord info : infos) {
			if (info.offset < methodStart || info.offset >= methodEnd) continue;
			if (!isPlainSourceChain(info.sourceVarKey)) continue;
			if (info.offset > bestOffset) {
				bestChain = decodePlainSourceChain(info.sourceVarKey);
				bestOffset = info.offset;
			}
		}

		return bestChain != null ? new ResultSourceInfo(bestChain, bestOffset) : null;
	}

	private int findMethodEndOffset(@NotNull VirtualFile methodFile, int methodStart) {
		List<P3MethodDeclaration> declarations = P3MethodIndex.getInstance(project).findInFile(methodFile);
		int end = Integer.MAX_VALUE;
		for (P3MethodDeclaration declaration : declarations) {
			int offset = declaration.getOffset();
			if (offset > methodStart && offset < end) end = offset;
		}
		if (end != Integer.MAX_VALUE) return end;
		PsiFile psiFile = PsiManager.getInstance(project).findFile(methodFile);
		return psiFile != null ? psiFile.getTextLength() : methodStart;
	}

	private @Nullable P3VariableFileIndex.VariableRecord selectVisibleParsedInfo(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsed,
			@NotNull String key,
			@NotNull CursorContext ctx,
			int maxOffset,
			@NotNull java.util.function.Predicate<P3VariableFileIndex.VariableRecord> predicate
	) {
		List<P3VariableFileIndex.VariableRecord> infos = parsed.get(key);
		if (infos == null || infos.isEmpty()) return null;
		String readPrefix = extractVarPrefix(key);
		P3VariableFileIndex.VariableRecord best = null;
		for (P3VariableFileIndex.VariableRecord info : infos) {
			if (info.offset >= maxOffset) continue;
			if (!isVariableVisible(info, ctx, readPrefix)) continue;
			if (!predicate.test(info)) continue;
			if (best == null || info.offset > best.offset) {
				best = info;
			}
		}
		return best;
	}

	private static @NotNull List<String> equivalentVariableKeys(@NotNull String varKey) {
		String clean = extractPureVarName(varKey);
		if (clean.isEmpty()) return java.util.Collections.singletonList(varKey);
		java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
		result.add(varKey);
		result.add(clean);
		result.add("MAIN:" + clean);
		result.add("self." + clean);
		return new ArrayList<>(result);
	}

	private static @NotNull List<String> equivalentVariableKeysForContext(
			@NotNull String varKey,
			@NotNull CursorContext ctx
	) {
		String clean = extractPureVarName(varKey);
		if (clean.isEmpty()) return java.util.Collections.singletonList(varKey);
		String prefix = extractVarPrefix(varKey);
		java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
		if ("MAIN:".equals(prefix)) {
			result.add("MAIN:" + clean);
			result.add(clean);
		} else if ("BASE:".equals(prefix)) {
			result.add("BASE:" + clean);
		} else if ("self.".equals(prefix)) {
			result.add("self." + clean);
			result.add(clean);
			if (ctx.ownerClass == null) {
				result.add("MAIN:" + clean);
			}
		} else if (ctx.ownerClass != null) {
			result.add(clean);
			result.add("self." + clean);
		} else {
			result.add(clean);
			result.add("MAIN:" + clean);
			result.add("self." + clean);
		}
		return new ArrayList<>(result);
	}

	private static boolean isPlainSourceChain(@Nullable String sourceVarKey) {
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		String source = sourceRef.expressionOrLegacy();
		return sourceRef.isPlainChain()
				&& !source.isEmpty()
				&& source.indexOf('\n') < 0;
	}

	private static @Nullable String decodePlainSourceChain(@Nullable String sourceVarKey) {
		if (sourceVarKey == null || sourceVarKey.isEmpty()) return null;
		return P3SourceRef.fromLegacy(sourceVarKey).expressionOrLegacy();
	}

	private static final class SourceAssignmentSelection {
		private @Nullable P3VariableFileIndex.VariableRecord source;
		private @Nullable P3VariableFileIndex.VariableRecord reset;
		private @Nullable P3VariableFileIndex.VariableRecord mutation;

		void accept(@NotNull P3VariableFileIndex.VariableRecord info) {
			if (isPlainSourceChain(info.sourceVarKey)) {
				source = later(source, info);
			} else if (!info.isAdditive) {
				reset = later(reset, info);
			} else if (info.hashKeys != null
					&& !info.hashKeys.isEmpty()
					&& !P3VariableEffectiveShape.isSyntheticReadChainAdditive(info)) {
				mutation = later(mutation, info);
			}
		}

		private static @NotNull P3VariableFileIndex.VariableRecord later(
				@Nullable P3VariableFileIndex.VariableRecord current,
				@NotNull P3VariableFileIndex.VariableRecord candidate
		) {
			return current == null || candidate.offset > current.offset ? candidate : current;
		}

		private @Nullable P3VariableFileIndex.VariableRecord select() {
			if (source == null) return null;
			if (reset != null && reset.offset > source.offset) return null;
			if (mutation != null && mutation.offset > source.offset) return null;
			return source;
		}
	}

	private static final class SourceAssignmentInfo {
		final @NotNull String chain;
		final int lookupOffset;

		SourceAssignmentInfo(@NotNull String chain, int lookupOffset) {
			this.chain = chain;
			this.lookupOffset = lookupOffset;
		}
	}

	private static final class ResultSourceInfo {
		final @NotNull String chain;
		final int offset;

		ResultSourceInfo(@NotNull String chain, int offset) {
			this.chain = chain;
			this.offset = offset;
		}
	}

	/**
	 * Находит колонки таблицы для переменной (если тип = table и колонки проиндексированы).
	 * Если переменная — копия другой таблицы (sourceVarKey), резолвим колонки рекурсивно.
	 * Используется для автокомплита ^list.name, $list.name.
	 */
	public @Nullable java.util.List<String> findVariableColumns(
			@NotNull String varKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		P3ResolveResult result = resolveChainResult(
				varKey,
				new P3ResolverContext(
						project,
						currentFile,
						currentOffset,
						visibleFiles,
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				)
		);
		return result != null ? result.currentShape.columns : null;
	}

	private static final ThreadLocal<java.util.Set<String>> RESOLVE_COLUMNS_CHAIN_VISITED =
			ThreadLocal.withInitial(java.util.HashSet::new);

	private @Nullable java.util.List<String> resolveColumnsForChain(
			@NotNull String varKey,
			@NotNull java.util.List<VirtualFile> visibleFiles,
			@NotNull VirtualFile currentFile,
			int currentOffset
	) {
		java.util.Set<String> visited = RESOLVE_COLUMNS_CHAIN_VISITED.get();
		String key = varKey + "|" + currentFile.getPath() + "|" + currentOffset;
		if (!visited.add(key)) return null;
		try {
			P3ResolveResult result = resolveChainResult(
					varKey,
					new P3ResolverContext(
							project,
							currentFile,
							currentOffset,
							visibleFiles,
							P3ResolverContext.Mode.TYPE_INFERENCE,
							P3ResolverContext.LookupMode.READ,
							false
					)
			);
			return result != null ? result.currentShape.columns : null;
		} finally {
			visited.remove(key);
		}
	}

	private @Nullable VariableCompletionInfo getClassVariableInfo(
			@NotNull String className,
			@NotNull String propertyName,
			@NotNull List<VirtualFile> visibleFiles
	) {
		VariableCompletionInfo best = null;
		FileBasedIndex index = FileBasedIndex.getInstance();

		for (VirtualFile file : visibleFiles) {
			if (!file.isValid()) continue;

			var fileData = index.getFileData(P3VariableFileIndex.NAME, file, project);
			if (fileData.isEmpty()) continue;

			for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : fileData.entrySet()) {
				String varKey = entry.getKey();
				String cleanName = varKey;
				if (varKey.startsWith("self.")) {
					cleanName = varKey.substring(5);
				} else if (varKey.startsWith("MAIN:")) {
					continue;
				}
				if (!propertyName.equals(cleanName)) continue;

				P3VariableEffectiveShape shape = new P3VariableEffectiveShape(cleanName, true);
				for (P3VariableFileIndex.VariableRecord info : entry.getValue()) {
					if (!className.equals(info.ownerClass)) continue;
					if (info.isSimpleVar() && info.isLocal) continue;
					shape.add(info);
				}
				if (!shape.hasVisible()) continue;

				P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
				if (structuralVisible == null) continue;

				Map<String, P3HashEntry> fileHashKeys = attachHashEntryFiles(shape.hashKeys(), file);
				VisibleVariable raw = new VisibleVariable(
						varKey,
						cleanName,
						shape.className(),
						structuralVisible.ownerClass,
						file,
						structuralVisible.offset,
						structuralVisible.columns,
						structuralVisible.columnShape,
						shape.effectiveSourceVarKey(),
						structuralVisible.methodName,
						structuralVisible.targetClassName,
						fileHashKeys,
						shape.hashSourceVars(),
						structuralVisible.isAdditive,
						structuralVisible.receiverVarKey
				);

				VariableCompletionInfo resolved = analyzeResolvedVariable(
						raw,
						visibleFiles,
						file,
						Math.max(0, structuralVisible.offset + 1)
				);
				if (best == null || resolved.variable.offset > best.variable.offset) {
					best = resolved;
				}
			}
		}

		return best;
	}

	private @Nullable P3ResolvedElement getClassVariableResolvedElement(
			@NotNull String className,
			@NotNull String propertyName,
			@NotNull List<VirtualFile> visibleFiles,
			boolean shapeRequired
	) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		java.util.Set<String> visitedClasses = new java.util.HashSet<>();
		String currentClassName = className;
		while (currentClassName != null && !visitedClasses.contains(currentClassName)) {
			visitedClasses.add(currentClassName);
			if (shapeRequired) {
				VariableCompletionInfo resolved = getClassVariableInfo(currentClassName, propertyName, visibleFiles);
				if (resolved != null) {
					VisibleVariable variable = resolved.variable;
					return P3ResolvedElement.sourceBacked(
							propertyName,
							P3ResolvedElement.Kind.CLASS_PROPERTY,
							variable.className,
							resolved.columns,
							resolved.columnShape,
							attachHashEntryFiles(resolved.hashKeys, variable.file),
							P3ValueId.of("class:" + currentClassName),
							P3Provenance.Kind.CLASS_PROPERTY,
							variable.file,
							variable.offset,
							"$self." + propertyName
					);
				}
			} else {
				VisibleVariable variable = getClassVariableRawSource(currentClassName, propertyName, visibleFiles);
				if (variable != null) {
					Map<String, P3HashEntry> hashKeys = variable.hashKeys != null && !variable.hashKeys.isEmpty()
							? attachHashEntryFiles(variable.hashKeys, variable.file)
							: null;
					return P3ResolvedElement.sourceBacked(
							propertyName,
							P3ResolvedElement.Kind.CLASS_PROPERTY,
							variable.className,
							variable.columns,
							variable.columnShape,
							hashKeys,
							P3ValueId.of("class:" + currentClassName),
							P3Provenance.Kind.CLASS_PROPERTY,
							variable.file,
							variable.offset,
							"$self." + propertyName
					);
				}
			}

			List<P3ClassDeclaration> classes = classIndex.findInFiles(currentClassName, visibleFiles);
			if (!classes.isEmpty()) {
				currentClassName = classes.get(classes.size() - 1).getBaseClassName();
			} else {
				currentClassName = null;
			}
		}
		return null;
	}

	private @Nullable VisibleVariable getClassVariableRawSource(
			@NotNull String className,
			@NotNull String propertyName,
			@NotNull List<VirtualFile> visibleFiles
	) {
		VisibleVariable best = null;
		FileBasedIndex index = FileBasedIndex.getInstance();

		for (VirtualFile file : visibleFiles) {
			if (!file.isValid()) continue;

			var fileData = index.getFileData(P3VariableFileIndex.NAME, file, project);
			if (fileData.isEmpty()) continue;

			for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : fileData.entrySet()) {
				String varKey = entry.getKey();
				String cleanName = varKey;
				if (varKey.startsWith("self.")) {
					cleanName = varKey.substring(5);
				} else if (varKey.startsWith("MAIN:")) {
					continue;
				}
				if (!propertyName.equals(cleanName)) continue;

				P3VariableEffectiveShape shape = new P3VariableEffectiveShape(cleanName, true);
				for (P3VariableFileIndex.VariableRecord info : entry.getValue()) {
					if (!className.equals(info.ownerClass)) continue;
					if (info.isSimpleVar() && info.isLocal) continue;
					shape.add(info);
				}
				if (!shape.hasVisible()) continue;

				P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
				if (structuralVisible == null) continue;

				Map<String, P3HashEntry> fileHashKeys = attachHashEntryFiles(shape.hashKeys(), file);
				VisibleVariable variable = new VisibleVariable(
						varKey,
						cleanName,
						shape.className(),
						structuralVisible.ownerClass,
						file,
						structuralVisible.offset,
						structuralVisible.columns,
						structuralVisible.columnShape,
						shape.effectiveSourceVarKey(),
						structuralVisible.methodName,
						structuralVisible.targetClassName,
						fileHashKeys,
						shape.hashSourceVars(),
						structuralVisible.isAdditive,
						structuralVisible.receiverVarKey
				);
				if (best == null || variable.offset > best.offset) {
					best = variable;
				}
			}
		}

		return best;
	}

	private @Nullable VariableCompletionInfo getClassGetterPropertyInfo(
			@NotNull String className,
			@NotNull String propertyName,
			@NotNull List<VirtualFile> visibleFiles
	) {
		java.util.Set<String> ownerCandidates = buildClassHierarchy(className);
		if (ownerCandidates.isEmpty()) {
			ownerCandidates = java.util.Collections.singleton(className);
		}

		P3MethodDeclaration getter = findGetterInOwners(propertyName, ownerCandidates, visibleFiles);
		if (getter == null) return null;

		P3MethodDocTypeResolver resolver = P3MethodDocTypeResolver.getInstance(project);
		P3ResolvedMethodResult methodResult = resolver.getMethodResolveResult(
				getter.getName(),
				getter.getOwnerClass(),
				visibleFiles
		);
		P3ResolvedShape resolved = methodResult != null ? methodResult.valueRef.shape : null;
		VisibleVariable getterVariable = new VisibleVariable(
				propertyName,
				propertyName,
				resolved != null ? resolved.className : P3VariableFileIndex.UNKNOWN_TYPE,
				getter.getOwnerClass(),
				getter.getFile(),
				getter.getOffset(),
				resolved != null ? resolved.columns : null,
				resolved != null ? resolved.columnShape : null,
				resolved != null ? resolved.sourceVarKey : null,
				resolved != null ? resolved.methodName : null,
				resolved != null ? resolved.targetClassName : null,
				resolved != null ? attachHashEntryFiles(resolved.hashKeys, getter.getFile()) : null,
				resolved != null ? resolved.hashSourceVars : null,
				false,
				resolved != null ? resolved.receiverVarKey : null
		);
		return analyzeResolvedVariable(
				getterVariable,
				visibleFiles,
				getter.getFile(),
				Math.max(0, getter.getOffset() + 1)
		);
	}

	public @NotNull Map<String, String> getClassVariableTypes(
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		Map<String, String> result = new HashMap<>();
		for (P3ResolvedElement element : getClassVariableResolvedElements(className, visibleFiles)) {
			String typeName = element.shape.className;
			if (typeName != null) {
				result.put(element.lookupName, typeName);
			}
		}
		if (DEBUG_PERF) System.out.println("[P3VarIndex.PERF] getClassVariableTypes('" + className + "'): " + (System.currentTimeMillis() - t0) + "ms"
				+ " vars=" + result.size());
		return result;
	}

	public @NotNull List<P3ResolvedElement> getClassVariableResolvedElements(
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		Map<String, P3ResolvedElement> result = new java.util.LinkedHashMap<>();
		FileBasedIndex index = FileBasedIndex.getInstance();
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		java.util.Set<String> visitedClasses = new java.util.HashSet<>();
		String currentClassName = className;

		while (currentClassName != null && !visitedClasses.contains(currentClassName)) {
			visitedClasses.add(currentClassName);

			for (VirtualFile file : visibleFiles) {
				if (!file.isValid()) continue;

				var fileData = index.getFileData(P3VariableFileIndex.NAME, file, project);
				if (fileData.isEmpty()) continue;

				for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : fileData.entrySet()) {
					String varKey = entry.getKey();
					List<P3VariableFileIndex.VariableRecord> infos = entry.getValue();

					P3VariableEffectiveShape shape = new P3VariableEffectiveShape(varKey, true);
					for (P3VariableFileIndex.VariableRecord info : infos) {
						if (!currentClassName.equals(info.ownerClass)) continue;
						if (info.isSimpleVar() && info.isLocal) continue;
						shape.add(info);
					}

					if (!shape.hasVisible()) continue;
					P3VariableFileIndex.VariableRecord structuralVisible = shape.structuralVisible();
					if (structuralVisible == null) continue;

					String cleanName = varKey;
					if (varKey.startsWith("self.")) {
						cleanName = varKey.substring(5);
					} else if (varKey.startsWith("MAIN:")) {
						continue;
					}
					if (result.containsKey(cleanName)) continue;

					VisibleVariable raw = new VisibleVariable(
							varKey,
							cleanName,
							shape.className(),
							structuralVisible.ownerClass,
							file,
							structuralVisible.offset,
							structuralVisible.columns,
							structuralVisible.columnShape,
							shape.effectiveSourceVarKey(),
							structuralVisible.methodName,
							structuralVisible.targetClassName,
							attachHashEntryFiles(shape.hashKeys(), file),
							shape.hashSourceVars(),
							structuralVisible.isAdditive,
							structuralVisible.receiverVarKey
					);
					VariableCompletionInfo resolved = analyzeResolvedVariable(
							raw,
							visibleFiles,
							file,
							Math.max(0, structuralVisible.offset + 1)
					);
					String typeName = resolved.variable.className;
					if (typeName == null) continue;

					result.put(cleanName, P3ResolvedElement.sourceBacked(
							cleanName,
							P3ResolvedElement.Kind.CLASS_PROPERTY,
							typeName,
							resolved.columns,
							resolved.columnShape,
							attachHashEntryFiles(resolved.hashKeys, file),
							P3ValueId.of("class:" + currentClassName),
							P3Provenance.Kind.CLASS_PROPERTY,
							file,
							structuralVisible.offset,
							"$self." + cleanName
					));
				}
			}

			List<P3ClassDeclaration> classes = classIndex.findInFiles(currentClassName, visibleFiles);
			if (!classes.isEmpty()) {
				currentClassName = classes.get(classes.size() - 1).getBaseClassName();
			} else {
				currentClassName = null;
			}
		}

		if (DEBUG_PERF) System.out.println("[P3VarIndex.PERF] getClassVariableResolvedElements('" + className + "'): "
				+ (System.currentTimeMillis() - t0) + "ms vars=" + result.size());
		return new java.util.ArrayList<>(result.values());
	}

	private static boolean isTemporaryVariableName(@NotNull String pureVarName) {
		return "exception".equals(pureVarName) || "match".equals(pureVarName);
	}

	private static @Nullable TemporaryScope findTemporaryVariableScope(
			@NotNull String text,
			@NotNull String pureVarName,
			int offset
	) {
		if ("exception".equals(pureVarName)) {
			return findTryExceptionScope(text, offset);
		}
		if ("match".equals(pureVarName)) {
			return findStringMatchScope(text, offset);
		}
		return null;
	}

	private static boolean isTemporaryVariableInfoVisibleAtCursor(
			@NotNull String text,
			@NotNull String pureVarName,
			int infoOffset,
			int cursorOffset
	) {
		TemporaryScope infoScope = findTemporaryVariableScope(text, pureVarName, infoOffset);
		if (infoScope == null) {
			return true;
		}

		TemporaryScope cursorScope = findTemporaryVariableScope(text, pureVarName, cursorOffset);
		if (cursorScope == null) {
			return false;
		}

		return infoScope.startOffset == cursorScope.startOffset
				&& infoScope.endOffset == cursorScope.endOffset;
	}

	// ===== Проверка видимости — ЕДИНСТВЕННЫЙ ИСТОЧНИК =====

	/**
	 * Проверяет видимость переменной из позиции курсора.
	 *
	 * Правила (parser3-scope-language.md §10):
	 * - Разные классы → не видна (кроме MAIN переменных)
	 * - Без locals: $var = $self.var, $MAIN:var — отдельно
	 * - С @OPTIONS locals: $var локальна, $self.var глобальна класса, $MAIN:var глобальна MAIN
	 * - С [locals] у метода: $var из этого метода локальна
	 */
	private static boolean isVariableVisible(
			@NotNull P3VariableFileIndex.VariableRecord info,
			@NotNull CursorContext ctx,
			@Nullable String readPrefix
	) {
		String debugId = (info.varPrefix != null ? info.varPrefix : "") + "(" + info.className + ")@" + info.offset
				+ "[owner=" + info.ownerClass + " method=" + info.ownerMethod + "]";

		if (!Objects.equals(info.ownerClass, ctx.ownerClass)) {
			if (info.ownerClass == null) {
				if (ctx.ownerClass != null && readPrefix != null && readPrefix.isEmpty()) {
					if (DEBUG_ALWAYS) System.out.println("[isVarVisible] " + debugId + " REJECT: MAIN var for plain class read");
					return false;
				}
				if (readPrefix != null && !readPrefix.isEmpty() && !"MAIN:".equals(readPrefix)) {
					if (DEBUG_ALWAYS) System.out.println("[isVarVisible] " + debugId + " REJECT: MAIN var, readPrefix=" + readPrefix);
					return false;
				}
			} else if (ctx.classHierarchy.contains(info.ownerClass)) {
				if (DEBUG_ALWAYS) System.out.println("[isVarVisible] " + debugId + " ACCEPT: base class in hierarchy");
			} else {
				if (DEBUG_ALWAYS) System.out.println("[isVarVisible] " + debugId + " REJECT: ownerClass mismatch, ctx=" + ctx.ownerClass);
				return false;
			}
		}

		if (readPrefix != null && !readPrefix.isEmpty()) {
			if (!isInfoMatchesReadPrefix(info, readPrefix, ctx)) {
				return false;
			}
		}

		if (isInfoLocal(info, ctx.inheritedMainLocals)) {
			if (ctx.method == null) return false;
			return ctx.method.name.equals(info.ownerMethod)
					&& Objects.equals(ctx.ownerClass, info.ownerClass);
		}

		return true;
	}

	private static boolean isInfoLocal(
			@NotNull P3VariableFileIndex.VariableRecord info,
			boolean inheritedMainLocals
	) {
		if (info.isLocal) return true;
		if (isMainInitializerMethod(info)) return false;
		return inheritedMainLocals
				&& info.ownerClass == null
				&& info.ownerMethod != null
				&& info.isSimpleVar();
	}

	private static boolean isMainInitializerMethod(@NotNull P3VariableFileIndex.VariableRecord info) {
		return info.ownerClass == null
				&& ("auto".equals(info.ownerMethod) || "conf".equals(info.ownerMethod));
	}

	private static boolean isInfoMatchesReadPrefix(
			@NotNull P3VariableFileIndex.VariableRecord info,
			@NotNull String readPrefix,
			@NotNull CursorContext ctx
	) {
		boolean inMain = (ctx.ownerClass == null);
		boolean readingMainVar = "MAIN:".equals(readPrefix);
		boolean readingSelfVar = "self.".equals(readPrefix);

		if (inMain) {
			if (ctx.hasLocals) {
				if (!readingMainVar && !readingSelfVar) {
					if (!info.isSimpleVar()) return false;
				} else {
					if (info.isSimpleVar()) return false;
				}
			}
		} else {
			if (readingMainVar) {
				if (!info.isMainVar()) return false;
			} else if (ctx.hasLocals) {
				if (!readingSelfVar) {
					if (!info.isSimpleVar()) return false;
				} else {
					if (!info.isSelfVar()) return false;
				}
			}
		}
		return true;
	}

	/**
	 * Проверяет, находится ли курсор внутри правой части присваивания переменной.
	 *
	 * Пример: $var[^var.split[,]] — курсор внутри [...], переменная ещё не перезаписана.
	 * assignmentOffset — offset начала $var, cursorOffset — позиция курсора.
	 *
	 * Ищем открывающую скобку ([, ( или {) после имени переменной,
	 * затем парную закрывающую. Если курсор между ними — true.
	 */
	private static boolean isCursorInsideAssignmentRHS(
			@NotNull String text, int assignmentOffset, int cursorOffset
	) {
		int len = text.length();
		int pos = assignmentOffset;

		if (pos >= len || text.charAt(pos) != '$') return false;
		pos++;

		if (pos + 5 <= len && text.substring(pos, pos + 5).equals("self.")) {
			pos += 5;
		} else if (pos + 5 <= len && text.substring(pos, pos + 5).equals("MAIN:")) {
			pos += 5;
		}

		while (pos < len && (Character.isLetterOrDigit(text.charAt(pos)) || text.charAt(pos) == '_')) pos++;
		while (pos < len && Character.isWhitespace(text.charAt(pos))) pos++;

		if (pos >= len) return false;
		char openBracket = text.charAt(pos);
		if (openBracket != '[' && openBracket != '(' && openBracket != '{') return false;
		if (cursorOffset <= pos) return false;

		int closePos = P3VariableParser.findMatchingBracket(text, pos, len, openBracket);

		if (closePos == -1) return true;
		return cursorOffset > pos && cursorOffset <= closePos;
	}

	// ===== Вспомогательные =====

	/**
	 * Возвращает все имена параметров метода из его сигнатуры @method[p1;p2;...].
	 */
	private static @NotNull java.util.Set<String> getMethodParams(
			@NotNull Parser3ClassUtils.MethodBoundary method,
			@NotNull String text
	) {
		java.util.Set<String> params = new java.util.HashSet<>();
		int bracketStart = text.indexOf('[', method.start);
		if (bracketStart < 0) return params;
		int bracketEnd = text.indexOf(']', bracketStart);
		if (bracketEnd < 0) return params;
		String paramsStr = text.substring(bracketStart + 1, bracketEnd).trim();
		if (paramsStr.isEmpty()) return params;
		for (String p : paramsStr.split(";")) {
			String trimmed = p.trim();
			if (!trimmed.isEmpty()) params.add(trimmed);
		}
		return params;
	}

	private static @NotNull List<String> getMethodParamsInOrder(
			@NotNull Parser3ClassUtils.MethodBoundary method,
			@NotNull String text
	) {
		List<String> params = new ArrayList<>();
		int bracketStart = text.indexOf('[', method.start);
		if (bracketStart < 0) return params;
		int bracketEnd = text.indexOf(']', bracketStart);
		if (bracketEnd < 0) return params;
		String paramsStr = text.substring(bracketStart + 1, bracketEnd).trim();
		if (paramsStr.isEmpty()) return params;
		for (String p : paramsStr.split(";")) {
			String trimmed = p.trim();
			if (!trimmed.isEmpty()) params.add(trimmed);
		}
		return params;
	}

	private @Nullable String findParameterType(@NotNull String varName, @NotNull VirtualFile file, int offset) {
		String text = readFileTextSmart(file);
		if (text == null) return null;

		List<Parser3ClassUtils.ClassBoundary> cb = Parser3ClassUtils.findClassBoundaries(text);
		List<Parser3ClassUtils.MethodBoundary> mb = Parser3ClassUtils.findMethodBoundaries(text, cb);
		Parser3ClassUtils.MethodBoundary currentMethod = Parser3ClassUtils.findOwnerMethod(offset, mb);
		if (currentMethod == null) return null;

		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<ru.artlebedev.parser3.model.P3MethodDeclaration> methods = methodIndex.findInFile(file);
		for (ru.artlebedev.parser3.model.P3MethodDeclaration method : methods) {
			if (method.getName().equals(currentMethod.name) && method.getOffset() == currentMethod.start) {
				String paramType = method.getParamType(varName);
				if (paramType != null) return paramType;
				break;
			}
		}
		return null;
	}

	private @Nullable String resolveClassName(
			@NotNull P3VariableFileIndex.VariableRecord info,
			@NotNull VirtualFile file,
			@NotNull List<VirtualFile> visibleFiles
	) {
		if (info.isMethodCallType()) {
			P3ResolvedShape resolved = resolveIndexedMethodCallShape(info, file, visibleFiles);
			return resolved != null ? resolved.className : null;
		}
		return info.className;
	}

	private @Nullable P3ResolvedShape resolveIndexedMethodCallShape(
			@NotNull P3VariableFileIndex.VariableRecord info,
			@NotNull VirtualFile file,
			@NotNull List<VirtualFile> visibleFiles
	) {
		String ownerClass = info.targetClassName;
		if ((ownerClass == null || ownerClass.isEmpty())
				&& info.receiverVarKey != null
				&& !info.receiverVarKey.isEmpty()) {
			P3ResolveResult receiverResult = resolveChainResult(
					info.receiverVarKey,
					new P3ResolverContext(
							project,
							file,
							info.offset,
							visibleFiles,
							P3ResolverContext.Mode.TYPE_INFERENCE,
							P3ResolverContext.LookupMode.READ
					)
			);
			ownerClass = receiverResult != null ? receiverResult.currentShape.className : null;
		}
		if (info.receiverVarKey != null && (ownerClass == null || ownerClass.isEmpty())) {
			return null;
		}

		P3MethodDocTypeResolver resolver = P3MethodDocTypeResolver.getInstance(project);
		P3ResolvedMethodResult methodResult = resolver.getMethodResolveResult(info.methodName, ownerClass, visibleFiles);
		return methodResult != null ? methodResult.valueRef.shape : null;
	}

	private int findReferenceAliasSourceLookupOffset(
			@NotNull VisibleVariable alias,
			@NotNull String sourceVarKey,
			int currentOffset
	) {
		VirtualFile aliasFile = alias.file;
		String text = readFileTextSmart(aliasFile);
		if (text == null || text.isEmpty()) {
			return currentOffset;
		}
		int resetOffset = findNextFullChainAssignmentOffset(text, sourceVarKey, alias.offset + 1, currentOffset);
		if (resetOffset >= 0) {
			return Math.max(0, resetOffset - 1);
		}
		return currentOffset;
	}

	private static int findNextFullChainAssignmentOffset(
			@NotNull String text,
			@NotNull String sourceVarKey,
			int fromOffset,
			int toOffset
	) {
		String pattern = "$" + sourceVarKey;
		int from = Math.max(0, fromOffset);
		int limit = Math.min(Math.max(from, toOffset), text.length());
		while (from < limit) {
			int occurrence = text.indexOf(pattern, from);
			if (occurrence < 0 || occurrence >= limit) return -1;
			int end = occurrence + pattern.length();
			if (end <= text.length()
					&& !ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, occurrence)
					&& !Parser3ClassUtils.isOffsetInComment(text, occurrence)
					&& isFullChainAssignmentAt(text, end)) {
				return occurrence;
			}
			from = occurrence + 1;
		}
		return -1;
	}

	private static boolean isFullChainAssignmentAt(@NotNull String text, int chainEndOffset) {
		int pos = chainEndOffset;
		while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
			pos++;
		}
		if (pos >= text.length()) return false;
		char nextChar = text.charAt(pos);
		return nextChar == '[' || nextChar == '(' || nextChar == '{';
	}

	public static @Nullable String extractVarPrefix(@NotNull String varKey) {
		if (varKey.startsWith("self.")) return "self.";
		if (varKey.startsWith("MAIN:")) return "MAIN:";
		if (varKey.startsWith("BASE:")) return "BASE:";
		return null;
	}

	public static @NotNull String extractPureVarName(@NotNull String varKey) {
		if (varKey.startsWith("self.")) return varKey.substring(5);
		if (varKey.startsWith("MAIN:")) return varKey.substring(5);
		if (varKey.startsWith("BASE:")) return varKey.substring(5);
		return varKey;
	}

	private static boolean hasLocalsForContext(@NotNull String text, @Nullable String ownerClass,
											   @NotNull List<Parser3ClassUtils.ClassBoundary> classBoundaries) {
		if (ownerClass == null) {
			return Parser3ClassUtils.hasMainLocals(text, classBoundaries);
		}
		for (Parser3ClassUtils.ClassBoundary cb : classBoundaries) {
			if (cb.name.equals(ownerClass)) return Parser3ClassUtils.hasClassLocals(text, cb);
		}
		return false;
	}

	private static boolean hasLocalsForContextBefore(@NotNull String text, @Nullable String ownerClass,
													 @NotNull List<Parser3ClassUtils.ClassBoundary> classBoundaries,
													 int offset) {
		if (ownerClass == null) {
			return Parser3ClassUtils.hasMainLocalsBefore(text, classBoundaries, offset);
		}
		for (Parser3ClassUtils.ClassBoundary cb : classBoundaries) {
			if (cb.name.equals(ownerClass)) return Parser3ClassUtils.hasClassLocalsBefore(text, cb, offset);
		}
		return false;
	}

	private static @Nullable Parser3ClassUtils.MethodBoundary findMethodByNameAndClass(
			@NotNull List<Parser3ClassUtils.MethodBoundary> boundaries,
			@NotNull String methodName, @Nullable String ownerClass, int offset) {
		for (Parser3ClassUtils.MethodBoundary mb : boundaries) {
			if (mb.name.equals(methodName) && Objects.equals(mb.ownerClass, ownerClass)
					&& offset >= mb.start && offset < mb.end) {
				return mb;
			}
		}
		return null;
	}

	/**
	 * Параметр метода с типом из документации.
	 */
	public static final class MethodParameter {
		public final @NotNull String name;
		public final @Nullable String type; // из документации # $param(type)
		public final int offset;

		MethodParameter(@NotNull String name, @Nullable String type, int offset) {
			this.name = name;
			this.type = type;
			this.offset = offset;
		}
	}

	/**
	 * Возвращает параметры текущего метода (в котором находится offset) с типами из документации.
	 * Используется для автокомплита переменных — параметры показываются как переменные.
	 */
	public @NotNull List<MethodParameter> getMethodParameters(@NotNull VirtualFile file, int offset) {
		String text = readFileTextSmart(file);
		if (text == null) return java.util.Collections.emptyList();

		List<Parser3ClassUtils.ClassBoundary> cb = Parser3ClassUtils.findClassBoundaries(text);
		List<Parser3ClassUtils.MethodBoundary> mb = Parser3ClassUtils.findMethodBoundaries(text, cb);
		Parser3ClassUtils.MethodBoundary currentMethod = Parser3ClassUtils.findOwnerMethod(offset, mb);
		if (currentMethod == null) return java.util.Collections.emptyList();

		// Парсим параметры из @methodName[param1;param2]
		int bracketStart = text.indexOf('[', currentMethod.start);
		if (bracketStart < 0) return java.util.Collections.emptyList();
		int bracketEnd = text.indexOf(']', bracketStart);
		if (bracketEnd < 0) return java.util.Collections.emptyList();

		String paramsStr = text.substring(bracketStart + 1, bracketEnd).trim();
		if (paramsStr.isEmpty()) return java.util.Collections.emptyList();

		// Получаем типы параметров из документации метода
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<ru.artlebedev.parser3.model.P3MethodDeclaration> methods = methodIndex.findInFile(file);
		ru.artlebedev.parser3.model.P3MethodDeclaration methodDecl = null;
		for (ru.artlebedev.parser3.model.P3MethodDeclaration m : methods) {
			if (m.getName().equals(currentMethod.name) && m.getOffset() == currentMethod.start) {
				methodDecl = m;
				break;
			}
		}

		List<MethodParameter> result = new java.util.ArrayList<>();
		for (String param : paramsStr.split(";")) {
			String paramName = param.trim();
			if (paramName.isEmpty()) continue;
			String paramType = methodDecl != null ? methodDecl.getParamType(paramName) : null;
			result.add(new MethodParameter(paramName, paramType,
					findParamOffsetInMethod(paramName, currentMethod, text)));
		}
		return result;
	}

	private @Nullable String readFileTextSmart(@NotNull VirtualFile file) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document doc = documentManager.getCachedDocument(file);
		if (doc != null && documentManager.isDocumentUnsaved(doc)) return doc.getText();
		return readFileText(file);
	}

	private static @Nullable String readFileText(@NotNull VirtualFile file) {
		try {
			byte[] content = file.contentsToByteArray();
			return new String(content, file.getCharset());
		} catch (Exception e) {
			return null;
		}
	}
}
