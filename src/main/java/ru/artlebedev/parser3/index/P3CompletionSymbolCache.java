package ru.artlebedev.parser3.index;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3MethodCallBracketStyle;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.visibility.P3EffectiveScopeService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Хранит лёгкий каталог методов и классов отдельно от completion request.
 */
@Service(Service.Level.PROJECT)
public final class P3CompletionSymbolCache implements Disposable {

	private static final boolean DEBUG = false;
	private static final int SCOPE_CACHE_LIMIT = 128;
	private static final long SCOPE_CACHE_WEIGHT_LIMIT = 32_768L;
	private static final int COLD_SCOPE_FILE_LIMIT = 64;
	private static final long EDIT_REFRESH_DELAY_MS = 100L;
	private static final long DEFERRED_FULL_REFRESH_DELAY_MS = 750L;
	private static final long FILE_OPEN_PREWARM_DELAY_MS = 5_000L;
	private static final long COLD_FULL_REFRESH_DELAY_MS = 250L;
	private static final int UNSAVED_PREFIX_CACHE_LIMIT = 128;
	private static final int PREFIX_EXISTENCE_CACHE_LIMIT = 256;

	private final @NotNull Project project;
	private final @NotNull Object cacheLock = new Object();
	private final @NotNull Object fullRefreshLock = new Object();
	private final @NotNull Object refreshScheduleLock = new Object();
	private final @NotNull LinkedHashMap<VirtualFile, Long> dirtyFiles = new LinkedHashMap<>();
	private final @NotNull LinkedHashMap<VirtualFile, Long> blockingDirtyFiles = new LinkedHashMap<>();
	private final @NotNull LinkedHashMap<VirtualFile, Long> queryRefreshableFiles = new LinkedHashMap<>();
	private final @NotNull LinkedHashSet<VirtualFile> pendingVariableRootFiles = new LinkedHashSet<>();
	private final @NotNull LinkedHashMap<VirtualFile, UnsavedPrefixSnapshot> unsavedPrefixCache =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(
						Map.Entry<VirtualFile, UnsavedPrefixSnapshot> eldest
				) {
					return size() > UNSAVED_PREFIX_CACHE_LIMIT;
				}
			};
	private final @NotNull LinkedHashMap<PrefixExistenceKey, Boolean> variableRootPrefixCache =
			new LinkedHashMap<>(64, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(
						Map.Entry<PrefixExistenceKey, Boolean> eldest
				) {
					return size() > PREFIX_EXISTENCE_CACHE_LIMIT;
				}
			};
	private final @NotNull AtomicBoolean refreshScheduled = new AtomicBoolean();
	private final @NotNull AtomicBoolean completionRetryRequested = new AtomicBoolean();
	private final @NotNull AtomicLong globalVariableRootBuildCount = new AtomicLong();
	private final @NotNull LinkedHashMap<ScopeKey, ScopeSymbols> scopeCache =
			new LinkedHashMap<>(64, 0.75f, true);

	private volatile @Nullable CatalogState state;
	private volatile @Nullable VariableRootState variableRootState;
	private volatile @NotNull Map<VirtualFile, FileOffsetOverrides> offsetOverrides = Map.of();
	private volatile @Nullable ScheduledFuture<?> scheduledRefresh;
	private volatile long scheduledRefreshDeadlineNanos = Long.MAX_VALUE;
	private volatile boolean refreshWorkerRunning;
	private volatile boolean scheduledRefreshPostponable;
	private volatile boolean testRefreshPaused;
	private volatile int coldScopeFileLimit = COLD_SCOPE_FILE_LIMIT;
	private volatile boolean disposed;
	private volatile @Nullable Runnable beforeRefreshWorkForTests;
	private long refreshTaskSequence;
	private long scheduledRefreshTaskId;
	private boolean fullRefreshRequested;
	private boolean variableRootRefreshRequested;
	private boolean variableRootStateUncertain;
	private long dirtyGeneration;
	private long offsetGeneration;
	private long variableRootGeneration;
	private long refreshComputationGeneration;

	public P3CompletionSymbolCache(@NotNull Project project) {
		this.project = project;
		EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
				new DocumentListener() {
					@Override
					public void documentChanged(@NotNull DocumentEvent event) {
						VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
						if (file != null && Parser3FileUtils.isParser3File(file)
								&& belongsToProject(file)) {
							applyDocumentChange(file, event);
						}
					}
				},
				this);
		project.getMessageBus().connect(this).subscribe(
				VirtualFileManager.VFS_CHANGES,
				new BulkFileListener() {
					@Override
					public void after(@NotNull List<? extends VFileEvent> events) {
						for (VFileEvent event : events) {
							VirtualFile file = event.getFile();
							if (file == null) continue;
							if ((Parser3FileUtils.isParser3File(file) || containsFile(file))
									&& belongsToProject(file)) {
								if (event instanceof VFileContentChangeEvent
										&& FileDocumentManager.getInstance().getCachedDocument(file) != null) {
									if (hasPendingVariableRootFile(file)) {
										markVariableRootStateUncertain("savedDocument", EDIT_REFRESH_DELAY_MS);
									}
									continue;
								}
								if (event instanceof VFileContentChangeEvent) {
									markVariableRootFilePending(file, "vfsContent");
								} else {
									markVariableRootStateUncertain("vfsStructure", 0L);
								}
								requestFileRefresh(file, true, true);
							}
						}
					}
				});
		project.getMessageBus().connect(this).subscribe(
				FileEditorManagerListener.FILE_EDITOR_MANAGER,
				new FileEditorManagerListener() {
					@Override
					public void fileOpened(
							@NotNull FileEditorManager source,
							@NotNull VirtualFile file
					) {
						if (state == null
								&& Parser3FileUtils.isParser3File(file)
								&& belongsToProject(file)) {
							requestFullRefreshAfterFileActivity();
						}
					}
				});
	}

	public static @NotNull P3CompletionSymbolCache getInstance(@NotNull Project project) {
		return project.getService(P3CompletionSymbolCache.class);
	}

	@Override
	public void dispose() {
		disposed = true;
		beforeRefreshWorkForTests = null;
		P3MethodCallBracketStyle.clearCachesOnProjectDispose();
		synchronized (refreshScheduleLock) {
			scheduledRefreshTaskId = ++refreshTaskSequence;
			ScheduledFuture<?> scheduled = scheduledRefresh;
			if (scheduled != null) {
				scheduled.cancel(true);
				scheduledRefresh = null;
			}
			scheduledRefreshDeadlineNanos = Long.MAX_VALUE;
			refreshWorkerRunning = false;
			scheduledRefreshPostponable = false;
			refreshScheduled.set(false);
		}
		synchronized (cacheLock) {
			state = null;
			dirtyFiles.clear();
			blockingDirtyFiles.clear();
			queryRefreshableFiles.clear();
			pendingVariableRootFiles.clear();
			unsavedPrefixCache.clear();
			variableRootPrefixCache.clear();
			scopeCache.clear();
			offsetOverrides = Map.of();
			variableRootState = null;
			variableRootRefreshRequested = false;
			variableRootStateUncertain = false;
			completionRetryRequested.set(false);
		}
	}

	@TestOnly
	public void clearStateForTests() {
		synchronized (cacheLock) {
			state = null;
			scopeCache.clear();
			unsavedPrefixCache.clear();
			variableRootPrefixCache.clear();
			offsetOverrides = Map.of();
			fullRefreshRequested = true;
			variableRootState = null;
			variableRootStateUncertain = true;
			invalidateVariableRootStateLocked();
		}
		scheduleRefresh(0L);
	}

	@TestOnly
	public void clearScopeCacheForTests() {
		synchronized (cacheLock) {
			scopeCache.clear();
		}
	}

	@TestOnly
	public void setRefreshPausedForTests(boolean paused) {
		testRefreshPaused = paused;
		if (paused) {
			cancelAndAwaitRefreshWorkerForTests();
		} else {
			scheduleRefresh(0L);
		}
	}

	private void cancelAndAwaitRefreshWorkerForTests() {
		long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
		synchronized (refreshScheduleLock) {
			ScheduledFuture<?> scheduled = scheduledRefresh;
			if (scheduled != null) scheduled.cancel(true);
			if (!refreshWorkerRunning) {
				scheduledRefreshTaskId = 0L;
				refreshTaskSequence++;
				scheduledRefresh = null;
				scheduledRefreshDeadlineNanos = Long.MAX_VALUE;
				scheduledRefreshPostponable = false;
				refreshScheduled.set(false);
				return;
			}
			while (refreshWorkerRunning && System.nanoTime() < deadlineNanos) {
				try {
					TimeUnit.MILLISECONDS.timedWait(refreshScheduleLock, 10L);
				} catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
					throw new ProcessCanceledException(exception);
				}
			}
			if (refreshWorkerRunning) {
				throw new IllegalStateException("Фоновое обновление кеша не остановилось");
			}
		}
	}

	@TestOnly
	public void setColdScopeFileLimitForTests(int limit) {
		coldScopeFileLimit = Math.max(1, limit);
	}

	@TestOnly
	public long getGlobalVariableRootBuildCountForTests() {
		return globalVariableRootBuildCount.get();
	}

	/**
	 * Строит каталог вне completion request. Используется benchmark-ом и prewarm-слоем.
	 */
	public boolean refreshNow() {
		DumbService dumbService = DumbService.getInstance(project);
		if (disposed || project.isDisposed() || dumbService.isDumb()) {
			return false;
		}
		synchronized (fullRefreshLock) {
			long generation;
			long currentOffsetGeneration;
			long currentVariableRootGeneration;
			long currentRefreshComputationGeneration;
			synchronized (cacheLock) {
				generation = dirtyGeneration;
				currentOffsetGeneration = offsetGeneration;
				currentVariableRootGeneration = variableRootGeneration;
				currentRefreshComputationGeneration = ++refreshComputationGeneration;
				fullRefreshRequested = false;
				variableRootRefreshRequested = false;
			}
			FullRefreshState computed = dumbService.tryRunReadActionInSmartMode(
					() -> buildFullRefreshState(null), null);
			if (computed == null) {
				synchronized (cacheLock) {
					fullRefreshRequested = true;
					if (variableRootState == null) variableRootRefreshRequested = true;
				}
				return false;
			}
			if (!isRefreshComputationCurrent(currentRefreshComputationGeneration)) return false;
			boolean installed = installFullState(
					computed.catalog, generation, currentOffsetGeneration);
			installVariableRootState(computed.variableRoots, currentVariableRootGeneration);
			return installed;
		}
	}

	public void requestFullRefresh() {
		requestFullRefresh(DEFERRED_FULL_REFRESH_DELAY_MS, false);
	}

	private void requestFullRefreshAfterFileActivity() {
		requestFullRefresh(FILE_OPEN_PREWARM_DELAY_MS, true);
	}

	private void requestFullRefresh(long delayMs, boolean postponable) {
		if (disposed) return;
		P3CompletionPerfLog.recordCounter("symbolCatalog.variableRootRefresh.full");
		synchronized (cacheLock) {
			fullRefreshRequested = true;
			if (variableRootState == null) variableRootRefreshRequested = true;
		}
		scheduleRefresh(delayMs, postponable);
	}

	private void requestImmediateFullRefresh() {
		if (disposed) return;
		P3CompletionPerfLog.recordCounter("symbolCatalog.variableRootRefresh.full");
		synchronized (cacheLock) {
			fullRefreshRequested = true;
			if (variableRootState == null) variableRootRefreshRequested = true;
		}
		scheduleRefresh(0L);
	}

	private void markVariableRootStateUncertain(@NotNull String reason, long delayMs) {
		P3CompletionPerfLog.recordCounter("symbolCatalog.variableRootRefresh." + reason);
		synchronized (cacheLock) {
			variableRootStateUncertain = true;
			invalidateVariableRootStateLocked();
		}
		scheduleRefresh(delayMs);
	}

	private void markVariableRootFilePending(@NotNull VirtualFile file, @NotNull String reason) {
		P3CompletionPerfLog.recordCounter("symbolCatalog.variableRootFilePending." + reason);
		synchronized (cacheLock) {
			pendingVariableRootFiles.add(file);
		}
	}

	private boolean hasPendingVariableRootFile(@NotNull VirtualFile file) {
		synchronized (cacheLock) {
			return pendingVariableRootFiles.contains(file);
		}
	}

	private void invalidateVariableRootStateLocked() {
		variableRootRefreshRequested = true;
		variableRootGeneration++;
	}

	public @NotNull List<MethodDescriptor> getMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject
	) {
		return getMainMethods(methodSearchFiles, allProject, null);
	}

	public @NotNull List<MethodDescriptor> getMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@Nullable VirtualFile priorityFile
	) {
		InitialCatalogState initial = getInitialStateForScope(methodSearchFiles, allProject);
		CatalogState current = initial.state;
		if (initial.scoped) {
			P3CompletionPerfLog.recordCache("symbolCatalog", "miss");
			return buildMethodScope(
					current, methodSearchFiles, allProject, priorityFile).methods;
		}
		current = ensureFilesPresent(current, methodSearchFiles);
		current = refreshQueryFiles(current, methodSearchFiles, allProject);
		if (requestRefreshIfStale(current)) {
			P3CompletionPerfLog.recordCache("symbolCatalogStale", "miss");
			cancelCompletionUntilCatalogReady();
		}
		if (hasDirtyFiles(methodSearchFiles, allProject)) {
			P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
			cancelCompletionUntilCatalogReady();
		}

		ScopeKey key = new ScopeKey(
				methodSearchFiles, ScopeKind.METHODS, allProject, null, priorityFile);
		synchronized (cacheLock) {
			if (hasDirtyFilesLocked(methodSearchFiles, allProject)) {
				P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
				cancelCompletionUntilCatalogReady();
			}
			CatalogState ready = state == null ? current : state;
			ScopeSymbols cached = scopeCache.get(key);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("symbolCatalog", "hit");
				return cached.methods;
			}
			P3CompletionPerfLog.recordCache("symbolCatalog", "miss");
			ScopeSymbols computed = buildMethodScope(
					ready, methodSearchFiles, allProject, priorityFile);
			putScopeCacheLocked(key, computed);
			return computed.methods;
		}
	}

	/**
	 * Возвращает MAIN-методы для popup. Если общий каталог ещё не готов, непустой
	 * prefix обслуживается точным запросом к индексным ключам без обхода проекта.
	 */
	public @NotNull List<MethodDescriptor> getMainMethodsForCompletion(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		return getMainMethodsForCompletion(
				methodSearchFiles, allProject, null, prefix, nameMatcher);
	}

	public @NotNull List<MethodDescriptor> getMainMethodsForCompletion(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@Nullable VirtualFile priorityFile,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		CatalogState current = state;
		if (prefix.isEmpty()
				|| !allProject && methodSearchFiles.size() <= coldScopeFileLimit
				|| current != null
						&& (!allProject || current.fullProject)
						&& containsFiles(current, methodSearchFiles)) {
			return getMainMethods(methodSearchFiles, allProject, priorityFile);
		}
		if (DumbService.getInstance(project).isDumb()) {
			cancelCompletionUntilCatalogReady();
		}
		long indexStamp = coldMethodIndexStamp();
		long generation;
		ScopeKey key;
		synchronized (cacheLock) {
			generation = dirtyGeneration;
			key = coldPrefixKey(
					methodSearchFiles, ScopeKind.METHODS, allProject,
					priorityFile, prefix, indexStamp, generation);
			ScopeSymbols cached = scopeCache.get(key);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("coldMethodPrefix", "hit");
				return cached.methods;
			}
		}
		P3CompletionPerfLog.recordCache("coldMethodPrefix", "miss");
		List<MethodDescriptor> computed =
				buildColdIndexedMainMethods(
						methodSearchFiles, allProject, priorityFile, prefix, nameMatcher);
		cacheColdPrefixResult(
				key,
				new ScopeSymbols(
						computed, List.of(), methodDescriptorFiles(computed)),
				ScopeKind.METHODS,
				indexStamp,
				generation);
		return computed;
	}

	private @NotNull List<MethodDescriptor> buildColdIndexedMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@Nullable VirtualFile priorityFile,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		Set<VirtualFile> scopeFiles = new HashSet<>(methodSearchFiles);
		LinkedHashSet<VirtualFile> candidateFiles = new LinkedHashSet<>();
		P3CompletionPerfLog.recordIndexAccess(
				"getContainingFilesColdPrefix", "parser3.files");
		for (VirtualFile file : index.getContainingFiles(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.methodPrefixKey(prefix),
				P3IndexMaintenance.getParser3IndexScope(project))) {
			if (allProject || scopeFiles.contains(file)) candidateFiles.add(file);
		}
		synchronized (cacheLock) {
			for (VirtualFile file : dirtyFiles.keySet()) {
				if (allProject || scopeFiles.contains(file)) candidateFiles.add(file);
			}
		}
		if (candidateFiles.isEmpty()) return List.of();

		LinkedHashMap<String, MethodDescriptor> selected = new LinkedHashMap<>();
		List<VirtualFile> orderedFiles = allProject
				? P3IndexMaintenance.orderIndexedParser3Files(project, candidateFiles)
				: methodSearchFiles;
		if (allProject && !methodSearchFiles.isEmpty()) {
			LinkedHashSet<VirtualFile> prioritized = new LinkedHashSet<>(orderedFiles.size());
			if (priorityFile != null && candidateFiles.contains(priorityFile)) {
				prioritized.add(priorityFile);
			}
			for (VirtualFile file : methodSearchFiles) {
				if (candidateFiles.contains(file)) prioritized.add(file);
			}
			prioritized.addAll(orderedFiles);
			orderedFiles = List.copyOf(prioritized);
		} else if (allProject && priorityFile != null && candidateFiles.contains(priorityFile)) {
			LinkedHashSet<VirtualFile> prioritized = new LinkedHashSet<>(orderedFiles.size());
			prioritized.add(priorityFile);
			prioritized.addAll(orderedFiles);
			orderedFiles = List.copyOf(prioritized);
		}
		for (VirtualFile file : orderedFiles) {
			ProgressManager.checkCanceled();
			if (!candidateFiles.contains(file)
					|| !file.isValid()
					|| !Parser3FileUtils.isParser3File(file)) {
				continue;
			}
			Map<String, List<P3MethodFileIndex.MethodInfo>> methodData =
					getColdCompletionMethodData(index, file);
			P3CompletionPerfLog.recordFilesScanned(
					"symbolCatalogColdMethodCandidate", 1);
			for (Map.Entry<String, List<P3MethodFileIndex.MethodInfo>> entry
					: methodData.entrySet()) {
				if (!nameMatcher.test(entry.getKey())) continue;
				for (P3MethodFileIndex.MethodInfo info : entry.getValue()) {
					if (info.ownerClass == null) {
						selected.putIfAbsent(
								entry.getKey(),
								new MethodDescriptor(entry.getKey(), file, info, info.offset));
					}
				}
			}
		}
		return List.copyOf(selected.values());
	}

	private @NotNull Map<String, List<P3MethodFileIndex.MethodInfo>>
	getColdCompletionMethodData(
			@NotNull FileBasedIndex index,
			@NotNull VirtualFile file
	) {
		boolean dirty;
		synchronized (cacheLock) {
			dirty = dirtyFiles.containsKey(file);
		}
		if (dirty) {
			Document document = FileDocumentManager.getInstance().getCachedDocument(file);
			if (document != null) {
				return P3MethodFileIndex.indexTextForCompletion(
						document.getImmutableCharSequence().toString()).methods();
			}
		}
		P3CompletionPerfLog.recordIndexAccess(
				"getFileDataColdCompletion", "parser3.methods");
		return index.getFileData(P3MethodFileIndex.NAME, file, project);
	}

	/**
	 * Возвращает точные объявления метода, только если фоновый снимок уже готов.
	 * Общие resolver-ы используют этот метод как быстрый источник и сохраняют
	 * прежний индексный query, пока новый или изменённый файл ещё обновляется.
	 */
	public @Nullable List<MethodDescriptor> getReadyMethodDeclarations(
			@NotNull String methodName,
			@NotNull List<VirtualFile> visibleFiles
	) {
		CatalogState current = getReadyStateForFiles(visibleFiles);
		if (current == null) return null;

		ArrayList<MethodDescriptor> result = new ArrayList<>();
		for (VirtualFile file : visibleFiles) {
			FileSymbols symbols = current.files.get(file);
			if (symbols == null) continue;
			result.addAll(symbols.methodsByName.getOrDefault(methodName, List.of()));
		}
		return List.copyOf(result);
	}

	/**
	 * Возвращает все методы файла без повторного чтения FileBasedIndex.
	 */
	public @NotNull List<MethodDescriptor> getFileMethods(@NotNull VirtualFile file) {
		InitialCatalogState initial = getInitialStateForScope(List.of(file), false);
		CatalogState current = initial.state;
		if (initial.scoped) {
			FileSymbols symbols = current.files.get(file);
			return symbols == null ? List.of() : symbols.methodOrder;
		}
		current = ensureFilesPresent(current, List.of(file));
		current = refreshQueryFiles(current, List.of(file), false);
		if (requestRefreshIfStale(current)) cancelCompletionUntilCatalogReady();
		if (hasDirtyFiles(List.of(file), false)) cancelCompletionUntilCatalogReady();
		synchronized (cacheLock) {
			if (hasDirtyFilesLocked(List.of(file), false)) {
				cancelCompletionUntilCatalogReady();
			}
			CatalogState ready = state == null ? current : state;
			FileSymbols symbols = ready.files.get(file);
			return symbols == null ? List.of() : symbols.methodOrder;
		}
	}

	public @Nullable List<MethodDescriptor> getReadyFileMethods(@NotNull VirtualFile file) {
		CatalogState current = getReadyStateForFiles(List.of(file));
		if (current == null) return null;
		FileSymbols symbols = current.files.get(file);
		return symbols == null ? List.of() : symbols.methodOrder;
	}

	/**
	 * Возвращает getter-ы класса и его базовых классов из готового каталога.
	 * Снимок привязан к тому же списку видимых файлов и очищается вместе с ним.
	 */
	public @NotNull List<MethodDescriptor> getClassGetterMethods(
			@NotNull String className,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		InitialCatalogState initial = getInitialStateForScope(classSearchFiles, false);
		CatalogState current = initial.state;
		if (initial.scoped) {
			P3CompletionPerfLog.recordCache("classGetterCatalog", "miss");
			return buildGetterScope(current, className, classSearchFiles).methods;
		}
		current = ensureFilesPresent(current, classSearchFiles);
		current = refreshQueryFiles(current, classSearchFiles, false);
		if (requestRefreshIfStale(current)) {
			P3CompletionPerfLog.recordCache("symbolCatalogStale", "miss");
			cancelCompletionUntilCatalogReady();
		}
		if (hasDirtyFiles(classSearchFiles, false)) {
			P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
			cancelCompletionUntilCatalogReady();
		}

		ScopeKey key = new ScopeKey(
				classSearchFiles, ScopeKind.GETTERS, false, className);
		synchronized (cacheLock) {
			if (hasDirtyFilesLocked(classSearchFiles, false)) {
				P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
				cancelCompletionUntilCatalogReady();
			}
			CatalogState ready = state == null ? current : state;
			ScopeSymbols cached = scopeCache.get(key);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("classGetterCatalog", "hit");
				return cached.methods;
			}
			P3CompletionPerfLog.recordCache("classGetterCatalog", "miss");
			ScopeSymbols computed = buildGetterScope(ready, className, classSearchFiles);
			putScopeCacheLocked(key, computed);
			return computed.methods;
		}
	}

	public @NotNull List<ClassDescriptor> getClasses(
			@NotNull List<VirtualFile> classSearchFiles,
			boolean allProject
	) {
		InitialCatalogState initial = getInitialStateForScope(classSearchFiles, allProject);
		CatalogState current = initial.state;
		if (initial.scoped) {
			P3CompletionPerfLog.recordCache("symbolCatalog", "miss");
			return buildClassScope(current, classSearchFiles, allProject).classes;
		}
		current = ensureFilesPresent(current, classSearchFiles);
		current = refreshQueryFiles(current, classSearchFiles, allProject);
		if (requestRefreshIfStale(current)) {
			P3CompletionPerfLog.recordCache("symbolCatalogStale", "miss");
			cancelCompletionUntilCatalogReady();
		}
		if (hasDirtyFiles(classSearchFiles, allProject)) {
			P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
			cancelCompletionUntilCatalogReady();
		}

		ScopeKey key = new ScopeKey(classSearchFiles, ScopeKind.CLASSES, allProject);
		synchronized (cacheLock) {
			if (hasDirtyFilesLocked(classSearchFiles, allProject)) {
				P3CompletionPerfLog.recordCache("symbolCatalogDirty", "miss");
				cancelCompletionUntilCatalogReady();
			}
			CatalogState ready = state == null ? current : state;
			ScopeSymbols cached = scopeCache.get(key);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("symbolCatalog", "hit");
				return cached.classes;
			}
			P3CompletionPerfLog.recordCache("symbolCatalog", "miss");
			ScopeSymbols computed = buildClassScope(ready, classSearchFiles, allProject);
			putScopeCacheLocked(key, computed);
			return computed.classes;
		}
	}

	/**
	 * Возвращает классы для popup без ожидания полного каталога. Холодный путь
	 * читает только файлы классов, чьи индексные ключи совпали с prefix.
	 */
	public @NotNull List<ClassDescriptor> getClassesForCompletion(
			@NotNull List<VirtualFile> classSearchFiles,
			boolean allProject,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		CatalogState current = state;
		if (prefix.isEmpty()
				|| !allProject && classSearchFiles.size() <= coldScopeFileLimit
				|| current != null
						&& (!allProject || current.fullProject)
						&& containsFiles(current, classSearchFiles)) {
			return getClasses(classSearchFiles, allProject);
		}
		if (DumbService.getInstance(project).isDumb()) {
			cancelCompletionUntilCatalogReady();
		}
		long indexStamp = coldClassIndexStamp();
		long generation;
		ScopeKey key;
		synchronized (cacheLock) {
			generation = dirtyGeneration;
			key = coldPrefixKey(
					classSearchFiles, ScopeKind.CLASSES, allProject,
					null, prefix, indexStamp, generation);
			ScopeSymbols cached = scopeCache.get(key);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("coldClassPrefix", "hit");
				return cached.classes;
			}
		}
		P3CompletionPerfLog.recordCache("coldClassPrefix", "miss");
		List<ClassDescriptor> computed = buildColdIndexedClasses(
				classSearchFiles, allProject, prefix, nameMatcher);
		cacheColdPrefixResult(
				key,
				new ScopeSymbols(
						List.of(), computed, classDescriptorFiles(computed)),
				ScopeKind.CLASSES,
				indexStamp,
				generation);
		return computed;
	}

	private @NotNull List<ClassDescriptor> buildColdIndexedClasses(
			@NotNull List<VirtualFile> searchFiles,
			boolean allProject,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		Set<VirtualFile> scopeFiles = new HashSet<>(searchFiles);
		LinkedHashSet<VirtualFile> candidateFiles = new LinkedHashSet<>();
		P3CompletionPerfLog.recordIndexAccess(
				"getContainingFilesColdPrefix", "parser3.files");
		for (VirtualFile file : index.getContainingFiles(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.classPrefixKey(prefix),
				P3IndexMaintenance.getParser3IndexScope(project))) {
			if (allProject || scopeFiles.contains(file)) candidateFiles.add(file);
		}
		synchronized (cacheLock) {
			for (VirtualFile file : dirtyFiles.keySet()) {
				if (allProject || scopeFiles.contains(file)) candidateFiles.add(file);
			}
		}
		if (candidateFiles.isEmpty()) return List.of();

		LinkedHashMap<String, ClassDescriptor> selected = new LinkedHashMap<>();
		List<VirtualFile> orderedFiles = allProject
				? P3IndexMaintenance.orderIndexedParser3Files(project, candidateFiles)
				: searchFiles;
		for (VirtualFile file : orderedFiles) {
			ProgressManager.checkCanceled();
			if (!candidateFiles.contains(file)
					|| !file.isValid()
					|| !Parser3FileUtils.isParser3File(file)) {
				continue;
			}
			FileSymbols symbols = getColdCompletionFileSymbols(file);
			P3CompletionPerfLog.recordFilesScanned(
					"symbolCatalogColdClassCandidate", 1);
			for (ClassDescriptor descriptor : symbols.classes) {
				if (!"MAIN".equals(descriptor.name)
						&& nameMatcher.test(descriptor.name)) {
					selected.putIfAbsent(descriptor.name, descriptor);
				}
			}
		}
		return List.copyOf(selected.values());
	}

	private static @NotNull ScopeKey coldPrefixKey(
			@NotNull List<VirtualFile> files,
			@NotNull ScopeKind kind,
			boolean allProject,
			@Nullable VirtualFile priorityFile,
			@NotNull String prefix,
			long indexStamp,
			long generation
	) {
		return new ScopeKey(
				files,
				kind,
				allProject,
				"cold\u0000" + prefix + "\u0000" + indexStamp + "\u0000" + generation,
				priorityFile);
	}

	private void cacheColdPrefixResult(
			@NotNull ScopeKey key,
			@NotNull ScopeSymbols symbols,
			@NotNull ScopeKind kind,
			long indexStamp,
			long generation
	) {
		long currentIndexStamp = kind == ScopeKind.METHODS
				? coldMethodIndexStamp()
				: coldClassIndexStamp();
		synchronized (cacheLock) {
			if (disposed
					|| dirtyGeneration != generation
					|| currentIndexStamp != indexStamp) {
				return;
			}
			putScopeCacheLocked(key, symbols);
		}
	}

	private long coldMethodIndexStamp() {
		FileBasedIndex index = FileBasedIndex.getInstance();
		long candidateStamp = index.getIndexModificationStamp(P3ProjectFileIndex.NAME, project);
		long methodStamp = index.getIndexModificationStamp(P3MethodFileIndex.NAME, project);
		return 31L * candidateStamp + methodStamp;
	}

	private long coldClassIndexStamp() {
		FileBasedIndex index = FileBasedIndex.getInstance();
		long candidateStamp = index.getIndexModificationStamp(P3ProjectFileIndex.NAME, project);
		long classStamp = index.getIndexModificationStamp(P3ClassFileIndex.NAME, project);
		return 31L * candidateStamp + classStamp;
	}

	private static @NotNull Set<VirtualFile> methodDescriptorFiles(
			@NotNull List<MethodDescriptor> descriptors
	) {
		if (descriptors.isEmpty()) return Set.of();
		LinkedHashSet<VirtualFile> result = new LinkedHashSet<>();
		for (MethodDescriptor descriptor : descriptors) result.add(descriptor.file);
		return Set.copyOf(result);
	}

	private static @NotNull Set<VirtualFile> classDescriptorFiles(
			@NotNull List<ClassDescriptor> descriptors
	) {
		if (descriptors.isEmpty()) return Set.of();
		LinkedHashSet<VirtualFile> result = new LinkedHashSet<>();
		for (ClassDescriptor descriptor : descriptors) result.add(descriptor.file);
		return Set.copyOf(result);
	}

	private void putScopeCacheLocked(
			@NotNull ScopeKey key,
			@NotNull ScopeSymbols symbols
	) {
		scopeCache.put(key, symbols);
		while (scopeCache.size() > SCOPE_CACHE_LIMIT
				|| scopeCacheWeightLocked() > SCOPE_CACHE_WEIGHT_LIMIT) {
			java.util.Iterator<ScopeKey> iterator = scopeCache.keySet().iterator();
			if (!iterator.hasNext()) break;
			iterator.next();
			iterator.remove();
		}
	}

	private long scopeCacheWeightLocked() {
		long weight = 0L;
		for (Map.Entry<ScopeKey, ScopeSymbols> entry : scopeCache.entrySet()) {
			ScopeSymbols symbols = entry.getValue();
			weight += entry.getKey().files.size();
			weight += symbols.files.size();
			weight += symbols.methods.size();
			weight += symbols.classes.size();
		}
		return weight;
	}

	private @NotNull FileSymbols getColdCompletionFileSymbols(
			@NotNull VirtualFile file
	) {
		boolean dirty;
		synchronized (cacheLock) {
			dirty = dirtyFiles.containsKey(file);
		}
		return dirty ? buildCurrentFileSymbols(file) : buildFileSymbols(file);
	}

	public @Nullable List<ClassDescriptor> getReadyClassDeclarations(
			@NotNull String className
	) {
		CatalogState current = getReadyStateForFiles(List.of());
		if (current == null || !current.fullProject) return null;
		synchronized (cacheLock) {
			if (state != current || fullRefreshRequested || hasDirtyFilesLocked(List.of(), true)) return null;
		}
		return current.classesByName.getOrDefault(className, List.of());
	}

	public @Nullable List<ClassDescriptor> getReadyClassDeclarations(
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles
	) {
		CatalogState current = getReadyStateForFiles(visibleFiles);
		if (current == null) return null;

		ArrayList<ClassDescriptor> result = new ArrayList<>();
		for (VirtualFile file : visibleFiles) {
			FileSymbols symbols = current.files.get(file);
			if (symbols == null) continue;
			for (ClassDescriptor descriptor : symbols.classes) {
				if (className.equals(descriptor.name)) result.add(descriptor);
			}
		}
		return List.copyOf(result);
	}

	public boolean hasClassNamePrefix(@NotNull String prefix) {
		CatalogState current = stateForConservativePrefixCheck();
		if (current == null) {
			if (hasUnsavedClassNamePrefix(prefix)) return true;
			return hasColdIndexedClassNamePrefix(prefix);
		}
		for (String className : current.classesByName.keySet()) {
			if (className.regionMatches(true, 0, prefix, 0, prefix.length())) {
				return true;
			}
		}
		return false;
	}

	public @NotNull Collection<String> getAllClassNames() {
		CatalogState current = stateForConservativePrefixCheck();
		return current == null ? List.of() : current.classesByName.keySet();
	}

	public boolean hasGetterNamePrefix(@NotNull String prefix) {
		CatalogState current = stateForConservativePrefixCheck();
		if (current == null) {
			if (hasUnsavedGetterNamePrefix(prefix)) return true;
			return hasColdIndexedGetterNamePrefix(prefix);
		}
		for (Map.Entry<String, List<MethodDescriptor>> entry : current.methodsByName.entrySet()) {
			if (!entry.getKey().regionMatches(true, 0, prefix, 0, prefix.length())) continue;
			for (MethodDescriptor descriptor : entry.getValue()) {
				if (descriptor.info.isGetter) return true;
			}
		}
		return false;
	}

	/**
	 * Проверяет глобальный prefix только по заранее собранным именам index keys.
	 * Пока снимок обновляется, возвращает консервативный ответ и не подавляет popup.
	 */
	public boolean hasVariableRootNamePrefix(@NotNull String prefix) {
		if (prefix.isEmpty()) return true;
		VariableRootState current = variableRootState;
		boolean uncertain;
		synchronized (cacheLock) {
			uncertain = variableRootStateUncertain;
		}
		if (current == null) {
			synchronized (cacheLock) {
				variableRootRefreshRequested = true;
			}
			scheduleRefresh(0L);
			if (hasUnsavedVariableRootNamePrefix(prefix)) return true;
			return hasColdIndexedVariableRootNamePrefix(prefix);
		}
		if (uncertain) {
			synchronized (cacheLock) {
				variableRootRefreshRequested = true;
			}
			scheduleRefresh(0L);
			if (hasUnsavedVariableRootNamePrefix(prefix)) return true;
			return hasColdIndexedVariableRootNamePrefix(prefix);
		}
		String normalizedPrefix = prefix.toLowerCase(java.util.Locale.ROOT);
		int position = java.util.Collections.binarySearch(current.names, normalizedPrefix);
		if (position < 0) position = -position - 1;
		if (position < current.names.size()
				&& current.names.get(position).startsWith(normalizedPrefix)) {
			return true;
		}
		synchronized (cacheLock) {
			if (pendingVariableRootFiles.isEmpty()) return false;
		}
		return hasUnsavedVariableRootNamePrefix(prefix);
	}

	private boolean hasColdIndexedVariableRootNamePrefix(@NotNull String prefix) {
		if (DumbService.getInstance(project).isDumb()) return true;
		FileBasedIndex index = FileBasedIndex.getInstance();
		String normalizedPrefix = prefix.toLowerCase(java.util.Locale.ROOT);
		long indexStamp = index.getIndexModificationStamp(P3ProjectFileIndex.NAME, project);
		PrefixExistenceKey cacheKey = new PrefixExistenceKey(normalizedPrefix, indexStamp);
		synchronized (cacheLock) {
			Boolean cached = variableRootPrefixCache.get(cacheKey);
			if (cached != null) {
				P3CompletionPerfLog.recordCache("variableRootPrefix", "hit");
				return cached;
			}
		}
		P3CompletionPerfLog.recordCache("variableRootPrefix", "miss");
		P3CompletionPerfLog.recordIndexAccess(
				"getContainingFilesColdPrefix", "parser3.files");
		boolean result = !index.getContainingFiles(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.variablePrefixKey(normalizedPrefix),
				P3IndexMaintenance.getParser3IndexScope(project)).isEmpty();
		if (index.getIndexModificationStamp(P3ProjectFileIndex.NAME, project) == indexStamp) {
			synchronized (cacheLock) {
				variableRootPrefixCache.put(cacheKey, result);
			}
		}
		return result;
	}

	private boolean hasColdIndexedGetterNamePrefix(@NotNull String prefix) {
		if (DumbService.getInstance(project).isDumb()) return true;
		P3CompletionPerfLog.recordIndexAccess(
				"getContainingFilesColdPrefix", "parser3.files");
		return !FileBasedIndex.getInstance().getContainingFiles(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.getterPrefixKey(prefix),
				P3IndexMaintenance.getParser3IndexScope(project)).isEmpty();
	}

	private boolean hasColdIndexedClassNamePrefix(@NotNull String prefix) {
		if (DumbService.getInstance(project).isDumb()) return true;
		P3CompletionPerfLog.recordIndexAccess(
				"getContainingFilesColdPrefix", "parser3.files");
		return !FileBasedIndex.getInstance().getContainingFiles(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.classPrefixKey(prefix),
				P3IndexMaintenance.getParser3IndexScope(project)).isEmpty();
	}

	private boolean hasUnsavedVariableRootNamePrefix(@NotNull String prefix) {
		return hasUnsavedPrefix(prefix, true);
	}

	private boolean hasUnsavedGetterNamePrefix(@NotNull String prefix) {
		return hasUnsavedPrefix(prefix, false);
	}

	private boolean hasUnsavedClassNamePrefix(@NotNull String prefix) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>();
		synchronized (cacheLock) {
			files.addAll(dirtyFiles.keySet());
		}
		for (Document document : documentManager.getUnsavedDocuments()) {
			VirtualFile file = documentManager.getFile(document);
			if (file != null && Parser3FileUtils.isParser3File(file) && belongsToProject(file)) {
				files.add(file);
			}
		}
		String normalizedPrefix = prefix.toLowerCase(java.util.Locale.ROOT);
		for (VirtualFile file : files) {
			Document document = documentManager.getCachedDocument(file);
			if (document == null || !documentManager.isDocumentUnsaved(document)) continue;
			UnsavedPrefixSnapshot snapshot = getUnsavedPrefixSnapshot(file, document);
			if (containsNamePrefix(snapshot.classes, normalizedPrefix)) return true;
		}
		return false;
	}

	private boolean hasUnsavedPrefix(@NotNull String prefix, boolean variableRoot) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>();
		synchronized (cacheLock) {
			files.addAll(variableRoot ? pendingVariableRootFiles : dirtyFiles.keySet());
		}
		for (Document document : documentManager.getUnsavedDocuments()) {
			VirtualFile file = documentManager.getFile(document);
			if (file != null && Parser3FileUtils.isParser3File(file) && belongsToProject(file)) {
				files.add(file);
			}
		}
		String normalizedPrefix = prefix.toLowerCase(java.util.Locale.ROOT);
		for (VirtualFile file : files) {
			Document document = documentManager.getCachedDocument(file);
			if (document == null || !documentManager.isDocumentUnsaved(document)) continue;
			UnsavedPrefixSnapshot snapshot = getUnsavedPrefixSnapshot(file, document);
			List<String> names = variableRoot ? snapshot.variableRoots : snapshot.getters;
			if (containsNamePrefix(names, normalizedPrefix)) return true;
		}
		return false;
	}

	private @NotNull UnsavedPrefixSnapshot getUnsavedPrefixSnapshot(
			@NotNull VirtualFile file,
			@NotNull Document document
	) {
		long stamp = document.getModificationStamp();
		synchronized (cacheLock) {
			UnsavedPrefixSnapshot cached = unsavedPrefixCache.get(file);
			if (cached != null && cached.documentStamp == stamp) return cached;
		}
		String text = document.getImmutableCharSequence().toString();
		TreeSet<String> variableRoots = new TreeSet<>(
				P3ProjectFileIndex.collectVariableRootNames(text));
		TreeSet<String> getters = new TreeSet<>();
		TreeSet<String> classes = new TreeSet<>();
		for (P3MethodFileIndex.CompletionName method
				: P3MethodFileIndex.collectCompletionNames(text)) {
			if (method.getter()) {
				getters.add(method.name().toLowerCase(java.util.Locale.ROOT));
			}
		}
		for (String className : P3ClassFileIndex.collectCompletionNames(text)) {
			classes.add(className.toLowerCase(java.util.Locale.ROOT));
		}
		UnsavedPrefixSnapshot computed = new UnsavedPrefixSnapshot(
				stamp,
				List.copyOf(variableRoots),
				List.copyOf(getters),
				List.copyOf(classes));
		synchronized (cacheLock) {
			if (document.getModificationStamp() == stamp) {
				unsavedPrefixCache.put(file, computed);
			}
		}
		return computed;
	}

	private static boolean containsNamePrefix(
			@NotNull List<String> names,
			@NotNull String normalizedPrefix
	) {
		int position = java.util.Collections.binarySearch(names, normalizedPrefix);
		if (position < 0) position = -position - 1;
		return position < names.size() && names.get(position).startsWith(normalizedPrefix);
	}

	private @Nullable CatalogState stateForConservativePrefixCheck() {
		CatalogState current = state;
		if (current == null) return null;
		if (requestRefreshIfStale(current) || hasDirtyFiles(List.of(), true)) {
			scheduleRefresh(0L);
			return null;
		}
		return current;
	}

	private @Nullable CatalogState getReadyStateForFiles(
			@NotNull List<VirtualFile> requestedFiles
	) {
		CatalogState current = state;
		if (current == null) return null;
		if (requestRefreshIfStale(current)) return null;

		boolean missing = false;
		for (VirtualFile file : requestedFiles) {
			if (!file.isValid() || !Parser3FileUtils.isParser3File(file)
					|| current.files.containsKey(file)) {
				continue;
			}
			requestMissingFileRefresh(file);
			missing = true;
		}
		if (missing || hasDirtyFiles(requestedFiles, false)) {
			scheduleRefresh(0L);
			return null;
		}
		return current;
	}

	public int getEffectiveMethodOffset(@NotNull MethodDescriptor descriptor) {
		FileOffsetOverrides overrides = offsetOverrides.get(descriptor.file);
		return overrides == null ? descriptor.offset : overrides.methodOffset(descriptor);
	}

	public @NotNull ClassRange getEffectiveClassRange(@NotNull ClassDescriptor descriptor) {
		FileOffsetOverrides overrides = offsetOverrides.get(descriptor.file);
		return overrides == null
				? new ClassRange(descriptor.startOffset, descriptor.endOffset)
				: overrides.classRange(descriptor);
	}

	private void requestFileRefresh(@NotNull VirtualFile file, boolean blocksCompletion) {
		requestFileRefresh(file, blocksCompletion, false);
	}

	private void requestFileRefresh(
			@NotNull VirtualFile file,
			boolean blocksCompletion,
			boolean queryRefreshable
	) {
		if (queryRefreshable && hasCurrentFileSymbols(file)) return;
		synchronized (cacheLock) {
			long generation = ++dirtyGeneration;
			dirtyFiles.put(file, generation);
			if (blocksCompletion) blockingDirtyFiles.put(file, generation);
			if (queryRefreshable) queryRefreshableFiles.put(file, generation);
		}
		scheduleRefresh(EDIT_REFRESH_DELAY_MS);
	}

	private @NotNull CatalogState ensureFilesPresent(
			@NotNull CatalogState current,
			@NotNull List<VirtualFile> requestedFiles
	) {
		ArrayList<VirtualFile> missingFiles = new ArrayList<>();
		for (VirtualFile file : requestedFiles) {
			if (!file.isValid() || !Parser3FileUtils.isParser3File(file)
					|| current.files.containsKey(file)) {
				continue;
			}
			requestMissingFileRefresh(file);
			missingFiles.add(file);
		}
		if (missingFiles.isEmpty()) return current;

		long start = P3CompletionPerfLog.now();
		synchronized (fullRefreshLock) {
			installFileRefreshBatch(buildFileRefreshes(captureDirtyFiles(missingFiles)));
		}
		P3CompletionPerfLog.recordStage(
				"P3CompletionSymbolCache",
				"stage=blockingMissingFileRefresh files=" + missingFiles.size(),
				P3CompletionPerfLog.now() - start);

		CatalogState refreshed = state;
		if (refreshed == null) cancelCompletionUntilCatalogReady();
		for (VirtualFile file : missingFiles) {
			if (file.isValid() && Parser3FileUtils.isParser3File(file)
					&& (!refreshed.files.containsKey(file)
					|| hasDirtyFiles(List.of(file), false))) {
				cancelCompletionUntilCatalogReady();
			}
		}
		return refreshed;
	}

	private @NotNull CatalogState refreshQueryFiles(
			@NotNull CatalogState current,
			@NotNull List<VirtualFile> scopeFiles,
			boolean allProject
	) {
		Set<VirtualFile> scope = allProject ? Set.of() : new HashSet<>(scopeFiles);
		CatalogState refreshed = current;
		for (int attempt = 0; attempt < 4; attempt++) {
			LinkedHashMap<VirtualFile, Long> pending = new LinkedHashMap<>();
			synchronized (cacheLock) {
				for (Map.Entry<VirtualFile, Long> entry : queryRefreshableFiles.entrySet()) {
					if (allProject || scope.contains(entry.getKey())) {
						pending.put(entry.getKey(), entry.getValue());
					}
				}
			}
			if (pending.isEmpty()) return refreshed;

			long start = P3CompletionPerfLog.now();
			synchronized (fullRefreshLock) {
				installFileRefreshBatch(buildFileRefreshes(pending));
			}
			P3CompletionPerfLog.recordStage(
					"P3CompletionSymbolCache",
					"stage=blockingVfsFileRefresh files=" + pending.size(),
					P3CompletionPerfLog.now() - start);
			CatalogState installed = state;
			if (installed == null) cancelCompletionUntilCatalogReady();
			refreshed = installed;
		}

		synchronized (cacheLock) {
			for (VirtualFile file : queryRefreshableFiles.keySet()) {
				if (allProject || scope.contains(file)) {
					cancelCompletionUntilCatalogReady();
				}
			}
		}
		return refreshed;
	}

	private @NotNull Map<VirtualFile, Long> captureDirtyFiles(
			@NotNull Collection<VirtualFile> files
	) {
		LinkedHashMap<VirtualFile, Long> result = new LinkedHashMap<>();
		synchronized (cacheLock) {
			for (VirtualFile file : files) {
				Long generation = dirtyFiles.get(file);
				if (generation != null) result.put(file, generation);
			}
		}
		return result;
	}

	private @NotNull Map<VirtualFile, FileRefresh> buildFileRefreshes(
			@NotNull Map<VirtualFile, Long> requestedFiles
	) {
		LinkedHashMap<VirtualFile, FileRefresh> result = new LinkedHashMap<>();
		for (VirtualFile file : requestedFiles.keySet()) {
			ProgressManager.checkCanceled();
			checkRefreshWorkerCanceled();
			Long generation;
			FileOffsetOverrides expectedOffsets;
			synchronized (cacheLock) {
				generation = dirtyFiles.get(file);
				expectedOffsets = offsetOverrides.get(file);
			}
			if (generation == null) continue;
			FileSymbols symbols = buildCurrentFileSymbols(file);
			result.put(file, new FileRefresh(symbols, expectedOffsets, generation));
		}
		return result;
	}

	private void requestMissingFileRefresh(@NotNull VirtualFile file) {
		boolean requested = false;
		synchronized (cacheLock) {
			CatalogState current = state;
			if ((current == null || !current.files.containsKey(file))
					&& !dirtyFiles.containsKey(file)) {
				long generation = ++dirtyGeneration;
				dirtyFiles.put(file, generation);
				blockingDirtyFiles.put(file, generation);
				queryRefreshableFiles.put(file, generation);
				requested = true;
			}
		}
		if (requested) scheduleRefresh(0L);
	}

	private boolean hasDirtyFiles(
			@NotNull List<VirtualFile> scopeFiles,
			boolean allProject
	) {
		synchronized (cacheLock) {
			return hasDirtyFilesLocked(scopeFiles, allProject);
		}
	}

	private boolean hasDirtyFilesLocked(
			@NotNull List<VirtualFile> scopeFiles,
			boolean allProject
	) {
		if (blockingDirtyFiles.isEmpty()) return false;
		if (allProject) return true;
		Set<VirtualFile> scope = new HashSet<>(scopeFiles);
		for (VirtualFile file : blockingDirtyFiles.keySet()) {
			if (scope.contains(file)) return true;
		}
		return false;
	}

	private void clearDirtyFileLocked(@NotNull VirtualFile file, long generation) {
		Long currentGeneration = dirtyFiles.get(file);
		if (currentGeneration != null && currentGeneration == generation) {
			dirtyFiles.remove(file);
		}
		Long blockingGeneration = blockingDirtyFiles.get(file);
		if (blockingGeneration != null && blockingGeneration <= generation) {
			blockingDirtyFiles.remove(file);
		}
		Long queryGeneration = queryRefreshableFiles.get(file);
		if (queryGeneration != null && queryGeneration <= generation) {
			queryRefreshableFiles.remove(file);
		}
	}

	private void applyDocumentChange(
			@NotNull VirtualFile file,
			@NotNull DocumentEvent event
	) {
		synchronized (cacheLock) {
			unsavedPrefixCache.remove(file);
		}
		if (mayChangeVariableRootNames(event)) {
			markVariableRootFilePending(file, "document");
		}
		boolean semanticRangeChanged = false;
		synchronized (cacheLock) {
			offsetGeneration++;
			CatalogState current = state;
			FileSymbols symbols = current == null ? null : current.files.get(file);
			if (symbols != null) {
				FileOffsetOverrides previous = offsetOverrides.get(file);
				if (previous == null) previous = FileOffsetOverrides.from(symbols);
				semanticRangeChanged = previous.intersectsSemanticWriteRange(
						event.getOffset(), event.getOldLength());
				LinkedHashMap<VirtualFile, FileOffsetOverrides> shifted =
						new LinkedHashMap<>(offsetOverrides);
				shifted.put(file, previous.shift(
						event.getOffset(), event.getOldLength(), event.getNewLength()));
				offsetOverrides = java.util.Collections.unmodifiableMap(shifted);
				P3CompletionPerfLog.recordCounter("symbolCatalog.offsetShift");
			}
		}
		boolean declarationChanged = isCatalogDeclarationChange(event);
		if (semanticRangeChanged || declarationChanged) {
			requestFileRefresh(file, true);
		}
	}

	private static boolean mayChangeVariableRootNames(@NotNull DocumentEvent event) {
		String oldFragment = event.getOldFragment().toString();
		String newFragment = event.getNewFragment().toString();
		if (oldFragment.contains("IntellijIdeaRulezzz")
				|| newFragment.contains("IntellijIdeaRulezzz")) {
			return false;
		}
		if (oldFragment.indexOf('$') >= 0 || newFragment.indexOf('$') >= 0) {
			return true;
		}
		if (oldFragment.indexOf('^') >= 0
				|| P3ProjectFileIndex.containsCaretReceiverRoot(
						newFragment, 0, newFragment.length())) {
			return true;
		}
		CharSequence text = event.getDocument().getCharsSequence();
		int offset = Math.max(0, Math.min(event.getOffset(), text.length()));
		int lineStart = offset;
		while (lineStart > 0 && text.charAt(lineStart - 1) != '\n'
				&& text.charAt(lineStart - 1) != '\r') {
			lineStart--;
		}
		int lineEnd = offset;
		while (lineEnd < text.length() && text.charAt(lineEnd) != '\n'
				&& text.charAt(lineEnd) != '\r') {
			lineEnd++;
		}
		for (int i = lineStart; i < lineEnd; i++) {
			if (text.charAt(i) == '$') return true;
		}
		if (P3ProjectFileIndex.containsCaretReceiverRoot(text, lineStart, lineEnd)) {
			return true;
		}
		return oldFragment.indexOf('.') >= 0
				&& P3ProjectFileIndex.containsCaretRootToken(text, lineStart, lineEnd);
	}

	private static boolean isCatalogDeclarationChange(@NotNull DocumentEvent event) {
		String oldFragment = event.getOldFragment().toString();
		String newFragment = event.getNewFragment().toString();
		if (oldFragment.indexOf('@') >= 0 || newFragment.indexOf('@') >= 0
				|| oldFragment.indexOf('#') >= 0 || newFragment.indexOf('#') >= 0) {
			return true;
		}
		CharSequence text = event.getDocument().getCharsSequence();
		int offset = Math.max(0, Math.min(event.getOffset(), text.length()));
		int lineStart = offset;
		while (lineStart > 0 && text.charAt(lineStart - 1) != '\n'
				&& text.charAt(lineStart - 1) != '\r') {
			lineStart--;
		}
		int lineEnd = offset;
		while (lineEnd < text.length() && text.charAt(lineEnd) != '\n'
				&& text.charAt(lineEnd) != '\r') {
			lineEnd++;
		}
		String currentLine = text.subSequence(lineStart, lineEnd).toString();
		int localOffset = Math.max(0, Math.min(offset - lineStart, currentLine.length()));
		int currentFragmentEnd = Math.min(
				currentLine.length(), localOffset + event.getNewLength());
		String previousLineText = currentLine.substring(0, localOffset)
				+ event.getOldFragment()
				+ currentLine.substring(currentFragmentEnd);
		String line = currentLine.trim();
		if (line.startsWith("@") || line.startsWith("^@") || line.startsWith("#")) {
			return true;
		}
		if (line.contains("$result") || line.contains("^return")) return true;
		if (hasMethodResultDependencyEffect(currentLine)
				|| hasMethodResultDependencyEffect(previousLineText)) return true;
		String previousLine = previousNonEmptyLine(text, lineStart);
		if (previousLine.equalsIgnoreCase("@CLASS")
				|| previousLine.equalsIgnoreCase("@BASE")
				|| previousLine.equalsIgnoreCase("@OPTIONS")) {
			return true;
		}
		return "@OPTIONS".equalsIgnoreCase(previousDirective(text, lineStart));
	}

	private static boolean hasMethodResultDependencyEffect(@NotNull String line) {
		if (line.indexOf('$') < 0 && line.indexOf('^') < 0) return false;
		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(line + "\n");
		for (P3ParserOperation operation : parsed.operations) {
			if (operation.lookupMode == P3LookupMode.WRITE) return true;
		}
		return false;
	}

	private static @NotNull String previousDirective(
			@NotNull CharSequence text,
			int beforeOffset
	) {
		int cursor = beforeOffset;
		int lowerBound = Math.max(0, beforeOffset - 4096);
		while (cursor > lowerBound) {
			while (cursor > lowerBound && (text.charAt(cursor - 1) == '\n'
					|| text.charAt(cursor - 1) == '\r')) {
				cursor--;
			}
			int end = cursor;
			while (cursor > lowerBound && text.charAt(cursor - 1) != '\n'
					&& text.charAt(cursor - 1) != '\r') {
				cursor--;
			}
			String line = text.subSequence(cursor, end).toString().trim();
			if (line.startsWith("@") || line.startsWith("^@")) return line;
		}
		return "";
	}

	private static @NotNull String previousNonEmptyLine(
			@NotNull CharSequence text,
			int beforeOffset
	) {
		int cursor = beforeOffset;
		while (cursor > 0) {
			while (cursor > 0 && (text.charAt(cursor - 1) == '\n'
					|| text.charAt(cursor - 1) == '\r')) {
				cursor--;
			}
			int end = cursor;
			while (cursor > 0 && text.charAt(cursor - 1) != '\n'
					&& text.charAt(cursor - 1) != '\r') {
				cursor--;
			}
			String line = text.subSequence(cursor, end).toString().trim();
			if (!line.isEmpty()) return line;
		}
		return "";
	}

	private boolean requestRefreshIfStale(@NotNull CatalogState current) {
		long rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
		if (rootStamp == current.rootStamp) return false;
		synchronized (cacheLock) {
			fullRefreshRequested = true;
		}
		scheduleRefresh(0L);
		return true;
	}

	private @NotNull InitialCatalogState getInitialStateForScope(
			@NotNull List<VirtualFile> requestedFiles,
			boolean allProject
	) {
		CatalogState current = state;
		if (current != null && (!allProject || current.fullProject)) {
			P3CompletionPerfLog.recordCache("symbolCatalogState", "hit");
			return new InitialCatalogState(current, false);
		}
		if (DumbService.getInstance(project).isDumb()) {
			cancelCompletionUntilCatalogReady();
		}

		List<VirtualFile> coldScopeFiles = allProject
				? collectBoundedProjectFiles()
				: requestedFiles;
		if (current != null && containsFiles(current, coldScopeFiles)) {
			P3CompletionPerfLog.recordCache("symbolCatalogState", "hit");
			return new InitialCatalogState(current, false);
		}

		if (coldScopeFiles.size() > coldScopeFileLimit) {
			requestImmediateFullRefresh();
			if (current != null) cancelCompletionUntilCatalogReady();
			return new InitialCatalogState(getOrAwaitInitialState(), false);
		}

		long generation;
		long currentOffsetGeneration;
		synchronized (cacheLock) {
			generation = dirtyGeneration;
			currentOffsetGeneration = offsetGeneration;
		}
		long start = P3CompletionPerfLog.now();
		LinkedHashSet<VirtualFile> uniqueFiles = new LinkedHashSet<>(coldScopeFiles);
		ArrayList<VirtualFile> fileOrder = new ArrayList<>(uniqueFiles.size());
		LinkedHashMap<VirtualFile, FileSymbols> files = new LinkedHashMap<>();
		for (VirtualFile file : uniqueFiles) {
			ProgressManager.checkCanceled();
			if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) continue;
			fileOrder.add(file);
			files.put(file, buildCurrentFileSymbols(file));
			P3CompletionPerfLog.recordFilesScanned("symbolCatalogColdScope", 1);
		}
		CatalogState scoped = mergeState(fileOrder, files, allProject);
		P3CompletionPerfLog.recordStage(
				"P3CompletionSymbolCache",
				"stage=coldScopeBuild files=" + files.size(),
				P3CompletionPerfLog.now() - start);
		if (allProject) {
			if (!installFullState(scoped, generation, currentOffsetGeneration)) {
				requestImmediateFullRefresh();
				cancelCompletionUntilCatalogReady();
			}
			CatalogState installed;
			synchronized (cacheLock) {
				if (state == scoped) fullRefreshRequested = false;
				installed = state;
			}
			return new InitialCatalogState(installed, false);
		}

		requestFullRefresh();
		current = state;
		return current != null && containsFiles(current, coldScopeFiles)
				? new InitialCatalogState(current, false)
				: new InitialCatalogState(scoped, true);
	}

	private @NotNull List<VirtualFile> collectBoundedProjectFiles() {
		return P3IndexMaintenance.getBoundedIndexedParser3Files(
				project, coldScopeFileLimit);
	}

	private static boolean containsFiles(
			@NotNull CatalogState current,
			@NotNull List<VirtualFile> files
	) {
		for (VirtualFile file : files) {
			if (!current.files.containsKey(file)) return false;
		}
		return true;
	}

	private @NotNull CatalogState getOrAwaitInitialState() {
		CatalogState current = state;
		if (current != null) {
			P3CompletionPerfLog.recordCache("symbolCatalogState", "hit");
			return current;
		}
		requestImmediateFullRefresh();
		if (DumbService.getInstance(project).isDumb()) {
			cancelCompletionUntilCatalogReady();
		}
		P3CompletionPerfLog.recordCounter("symbolCatalog.initializationDeferred");
		cancelCompletionUntilCatalogReady();
		throw new ProcessCanceledException();
	}

	private void cancelCompletionUntilCatalogReady() {
		if (DEBUG) {
			CatalogState current = state;
			String caller = StackWalker.getInstance().walk(frames -> frames
					.skip(1)
					.limit(5)
					.map(frame -> frame.getClassName() + ":" + frame.getLineNumber())
					.reduce((left, right) -> left + " <- " + right)
					.orElse("unknown"));
			int dirtyCount;
			int blockingCount;
			String dirtyNames;
			String queryNames;
			synchronized (cacheLock) {
				dirtyCount = dirtyFiles.size();
				blockingCount = blockingDirtyFiles.size();
				dirtyNames = blockingDirtyFiles.keySet().stream()
						.map(VirtualFile::getName)
						.reduce((left, right) -> left + "," + right)
						.orElse("");
				queryNames = queryRefreshableFiles.keySet().stream()
						.map(VirtualFile::getName)
						.reduce((left, right) -> left + "," + right)
						.orElse("");
			}
			System.out.println("[P3CompletionSymbolCache] cancel caller=" + caller
					+ " stateFiles=" + (current == null ? -1 : current.files.size())
					+ " dirty=" + dirtyCount
					+ " blocking=" + blockingCount
					+ " dirtyFiles=" + dirtyNames
					+ " queryFiles=" + queryNames);
		}
		completionRetryRequested.set(true);
		scheduleRefresh(0L);
		throw new ProcessCanceledException();
	}

	private void publishCompletionRetryIfReady() {
		if (disposed
				|| !completionRetryRequested.compareAndSet(true, false)
				|| project.isDisposed()) return;
		ApplicationManager.getApplication().invokeLater(() -> {
			if (disposed || project.isDisposed()) return;
			Editor editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
			if (editor == null || editor.isDisposed()) return;
			VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
			if (file == null || !Parser3FileUtils.isParser3File(file)) return;
			AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
		});
	}

	private void scheduleRefresh(long delayMs) {
		scheduleRefresh(delayMs, false);
	}

	private void scheduleRefresh(long delayMs, boolean postponable) {
		long safeDelayMs = Math.max(0L, delayMs);
		long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(safeDelayMs);
		synchronized (refreshScheduleLock) {
			if (disposed || project.isDisposed() || testRefreshPaused) {
				return;
			}
			if (refreshScheduled.get()) {
				if (refreshWorkerRunning) return;
				boolean shouldPostpone = postponable && scheduledRefreshPostponable;
				if (!shouldPostpone && deadlineNanos >= scheduledRefreshDeadlineNanos) return;
				ScheduledFuture<?> scheduled = scheduledRefresh;
				if (scheduled == null || !scheduled.cancel(false)) return;
			}
			long taskId = ++refreshTaskSequence;
			scheduledRefreshTaskId = taskId;
			refreshScheduled.set(true);
			scheduledRefreshDeadlineNanos = deadlineNanos;
			scheduledRefreshPostponable = postponable;
			scheduledRefresh = AppExecutorUtil.getAppScheduledExecutorService().schedule(
					() -> runRefreshWorker(taskId),
					safeDelayMs,
					TimeUnit.MILLISECONDS);
		}
	}

	private void runRefreshWorker(long taskId) {
		boolean coldFullRefreshDeferred = false;
		boolean ownsSchedule = false;
		try {
			synchronized (refreshScheduleLock) {
				if (disposed || taskId != scheduledRefreshTaskId) return;
				refreshWorkerRunning = true;
				ownsSchedule = true;
			}
			Runnable beforeRefresh = beforeRefreshWorkForTests;
			if (beforeRefresh != null) beforeRefresh.run();
			checkRefreshWorkerCanceled();
			DumbService dumbService = DumbService.getInstance(project);
			while (!disposed && !project.isDisposed()) {
				if (dumbService.isDumb()) {
					coldFullRefreshDeferred = true;
					break;
				}
				boolean refreshAll;
				boolean refreshVariableRoots;
				Map<VirtualFile, Long> files;
				long fullGeneration;
				long currentOffsetGeneration;
				long currentVariableRootGeneration;
				long currentRefreshComputationGeneration;
				VariableRootState readyVariableRoots;
				synchronized (cacheLock) {
					refreshAll = fullRefreshRequested;
					fullRefreshRequested = false;
					refreshVariableRoots = variableRootRefreshRequested || variableRootState == null;
					variableRootRefreshRequested = false;
					files = refreshAll ? Map.of() : new LinkedHashMap<>(dirtyFiles);
					fullGeneration = dirtyGeneration;
					currentOffsetGeneration = offsetGeneration;
					currentVariableRootGeneration = variableRootGeneration;
					currentRefreshComputationGeneration = refreshComputationGeneration;
					readyVariableRoots = variableRootState;
				}
				if (!refreshAll && !refreshVariableRoots && files.isEmpty()) break;
				if (refreshAll && refreshVariableRoots && variableRootState == null) {
					VariableRootState computed = runBackgroundReadAction(
							this::buildVariableRootState);
					if (computed == null) {
						restoreRefreshDemand(refreshAll, refreshVariableRoots);
						coldFullRefreshDeferred = true;
						break;
					}
					if (!isRefreshComputationCurrent(currentRefreshComputationGeneration)) break;
					installVariableRootState(computed, currentVariableRootGeneration);
					synchronized (cacheLock) {
						if (!disposed) fullRefreshRequested = true;
					}
					coldFullRefreshDeferred = true;
					break;
				}
				if (refreshAll) {
					synchronized (cacheLock) {
						fullGeneration = dirtyGeneration;
						currentOffsetGeneration = offsetGeneration;
						currentVariableRootGeneration = variableRootGeneration;
					}
					VariableRootState reusableRoots = refreshVariableRoots
							? null
							: readyVariableRoots;
					FullRefreshState computed = runBackgroundReadAction(
							() -> buildFullRefreshState(reusableRoots));
					if (computed == null) {
						restoreRefreshDemand(refreshAll, refreshVariableRoots);
						coldFullRefreshDeferred = true;
						break;
					}
					if (!isRefreshComputationCurrent(currentRefreshComputationGeneration)) break;
					synchronized (fullRefreshLock) {
						installFullState(
								computed.catalog, fullGeneration, currentOffsetGeneration);
						installVariableRootState(
								computed.variableRoots, currentVariableRootGeneration);
					}
				} else {
					if (refreshVariableRoots) {
						VariableRootState computed = runBackgroundReadAction(
								this::buildVariableRootState);
						if (computed == null) {
							restoreRefreshDemand(refreshAll, refreshVariableRoots);
							coldFullRefreshDeferred = true;
							break;
						}
						if (!isRefreshComputationCurrent(currentRefreshComputationGeneration)) break;
						installVariableRootState(computed, currentVariableRootGeneration);
					}
					if (!files.isEmpty()) {
						Map<VirtualFile, FileRefresh> computed =
								runBackgroundReadAction(
										() -> buildFileRefreshes(files));
						if (computed == null) {
							coldFullRefreshDeferred = true;
							break;
						}
						if (!isRefreshComputationCurrent(currentRefreshComputationGeneration)) break;
						synchronized (fullRefreshLock) {
							installFileRefreshBatch(computed);
						}
					}
				}
			}
		} finally {
			boolean releasedSchedule = false;
			synchronized (refreshScheduleLock) {
				if (ownsSchedule && taskId == scheduledRefreshTaskId) {
					refreshWorkerRunning = false;
					scheduledRefresh = null;
					scheduledRefreshTaskId = 0L;
					scheduledRefreshDeadlineNanos = Long.MAX_VALUE;
					scheduledRefreshPostponable = false;
					refreshScheduled.set(false);
					releasedSchedule = true;
				}
				refreshScheduleLock.notifyAll();
			}
			if (releasedSchedule) {
				boolean hasPending;
				synchronized (cacheLock) {
					hasPending = fullRefreshRequested
							|| variableRootRefreshRequested
							|| !dirtyFiles.isEmpty();
				}
				if (hasPending && !disposed) {
					schedulePendingRefresh(coldFullRefreshDeferred
							? COLD_FULL_REFRESH_DELAY_MS
							: EDIT_REFRESH_DELAY_MS);
				}
			}
		}
	}

	private void restoreRefreshDemand(boolean refreshAll, boolean refreshVariableRoots) {
		synchronized (cacheLock) {
			if (disposed) return;
			if (refreshAll) fullRefreshRequested = true;
			if (refreshVariableRoots) variableRootRefreshRequested = true;
		}
	}

	private boolean isRefreshComputationCurrent(long generation) {
		synchronized (cacheLock) {
			return !disposed && refreshComputationGeneration == generation;
		}
	}

	private void schedulePendingRefresh(long delayMs) {
		DumbService dumbService = DumbService.getInstance(project);
		if (dumbService.isDumb()) {
			dumbService.runWhenSmart(() -> {
				if (!disposed && !project.isDisposed()) scheduleRefresh(delayMs);
			});
			return;
		}
		scheduleRefresh(delayMs);
	}

	private <T> @Nullable T runBackgroundReadAction(@NotNull Callable<? extends T> action) {
		DumbService dumbService = DumbService.getInstance(project);
		AtomicBoolean dumbModeEntered = new AtomicBoolean(dumbService.isDumb());
		if (dumbModeEntered.get()) return null;
		try {
			return ReadAction.nonBlocking(action)
					.inSmartMode(project)
					.expireWith(this)
					.expireWhen(() -> {
						boolean dumb = dumbService.isDumb();
						if (dumb) dumbModeEntered.set(true);
						return dumb;
					})
					.executeSynchronously();
		} catch (ProcessCanceledException exception) {
			if (dumbModeEntered.get()
					&& !disposed
					&& !project.isDisposed()
					&& !Thread.currentThread().isInterrupted()) {
				return null;
			}
			throw exception;
		}
	}

	private void checkRefreshWorkerCanceled() {
		if (disposed || project.isDisposed() || Thread.currentThread().isInterrupted()) {
			throw new ProcessCanceledException();
		}
	}

	private @NotNull CatalogState buildFullState() {
		long start = P3CompletionPerfLog.now();
		List<VirtualFile> projectFiles = P3ScopeContext.getAllProjectFiles(project);
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		P3EffectiveScopeService effectiveScopeService =
				P3EffectiveScopeService.getInstance(project);
		Set<VirtualFile> selectedFiles = selectedParser3Files();
		ArrayList<VirtualFile> fileOrder = new ArrayList<>(projectFiles.size());
		LinkedHashMap<VirtualFile, FileSymbols> files = new LinkedHashMap<>();
		for (VirtualFile file : projectFiles) {
			ProgressManager.checkCanceled();
			checkRefreshWorkerCanceled();
			if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) continue;
			P3CompletionPerfLog.recordFilesScanned("symbolCatalogBuild", 1);
			fileOrder.add(file);
			Document document = documentManager.getCachedDocument(file);
			Map<String, List<P3VariableFileIndex.VariableRecord>> variableData =
					selectedFiles.contains(file)
							? Map.of()
							: variableIndex.prewarmExternalVariableFileData(file);
			if (P3VariableIndex.requiresInheritedMainLocalsForExternalVisibility(variableData)) {
				effectiveScopeService.hasInheritedMainLocalsAtFileEnd(file);
			}
			files.put(file, document != null && documentManager.isDocumentUnsaved(document)
					? buildCurrentFileSymbols(file)
					: buildFileSymbols(file, document));
		}
		CatalogState result = mergeState(fileOrder, files, true);
		P3CompletionPerfLog.recordStage(
				"P3CompletionSymbolCache",
				"stage=fullBuild files=" + files.size(),
				P3CompletionPerfLog.now() - start);
		return result;
	}

	private @NotNull FullRefreshState buildFullRefreshState(
			@Nullable VariableRootState reusableVariableRoots
	) {
		CatalogState catalog = buildFullState();
		VariableRootState variableRoots = reusableVariableRoots != null
				? reusableVariableRoots
				: buildVariableRootStateFromProjectFiles(catalog.fileOrder);
		TreeSet<String> mergedNames = new TreeSet<>(variableRoots.names);
		for (FileSymbols symbols : catalog.files.values()) {
			ProgressManager.checkCanceled();
			checkRefreshWorkerCanceled();
			mergedNames.addAll(symbols.variableRootNames);
		}
		return new FullRefreshState(
				catalog,
				mergedNames.size() == variableRoots.names.size()
						? variableRoots
						: new VariableRootState(List.copyOf(mergedNames)));
	}

	private @NotNull VariableRootState buildVariableRootState() {
		long start = P3CompletionPerfLog.now();
		globalVariableRootBuildCount.incrementAndGet();
		TreeSet<String> names = new TreeSet<>();
		P3CompletionPerfLog.recordIndexAccess("processAllKeysBackground", "parser3.variables");
		FileBasedIndex index = FileBasedIndex.getInstance();
		index.processAllKeys(
				P3VariableFileIndex.NAME,
				key -> {
					ProgressManager.checkCanceled();
					checkRefreshWorkerCanceled();
					String name = P3VariableIndex.extractPureVarName(key)
							.toLowerCase(java.util.Locale.ROOT);
					if (!name.isEmpty()) names.add(name);
					return true;
				},
				project);
		VariableRootState result = new VariableRootState(List.copyOf(names));
		P3CompletionPerfLog.recordStage(
				"P3CompletionSymbolCache",
				"stage=variableRootBuild names=" + names.size(),
				P3CompletionPerfLog.now() - start);
		return result;
	}

	private @NotNull VariableRootState buildVariableRootStateFromProjectFiles(
			@NotNull List<VirtualFile> projectFiles
	) {
		long start = P3CompletionPerfLog.now();
		TreeSet<String> names = new TreeSet<>();
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		Set<VirtualFile> selectedFiles = selectedParser3Files();
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		for (VirtualFile file : projectFiles) {
			ProgressManager.checkCanceled();
			checkRefreshWorkerCanceled();
			Document document = selectedFiles.contains(file)
					? documentManager.getCachedDocument(file)
					: null;
			if (document != null) {
				names.addAll(P3ProjectFileIndex.collectVariableRootNames(
						document.getImmutableCharSequence().toString()));
			} else {
				names.addAll(normalizeVariableRootNames(
						variableIndex.prewarmExternalVariableFileData(file).keySet()));
			}
		}
		VariableRootState result = new VariableRootState(List.copyOf(names));
		P3CompletionPerfLog.recordStage(
				"P3CompletionSymbolCache",
				"stage=variableRootBuild names=" + names.size(),
				P3CompletionPerfLog.now() - start);
		return result;
	}

	private @NotNull Set<VirtualFile> selectedParser3Files() {
		HashSet<VirtualFile> result = new HashSet<>();
		for (VirtualFile file : FileEditorManager.getInstance(project).getSelectedFiles()) {
			if (file.isValid() && Parser3FileUtils.isParser3File(file)) result.add(file);
		}
		return result;
	}

	private @NotNull FileSymbols buildFileSymbols(@NotNull VirtualFile file) {
		return buildFileSymbols(file, null);
	}

	private @NotNull FileSymbols buildFileSymbols(
			@NotNull VirtualFile file,
			@Nullable Document document
	) {
		return buildFileSymbols(file, document, false);
	}

	private @NotNull FileSymbols buildFileSymbols(
			@NotNull VirtualFile file,
			@Nullable Document document,
			boolean includeVariableRoots
	) {
		if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) {
			return FileSymbols.EMPTY;
		}
		FileBasedIndex index = FileBasedIndex.getInstance();
		Map<String, List<P3MethodFileIndex.MethodInfo>> methodData =
				index.getFileData(P3MethodFileIndex.NAME, file, project);
		Map<String, List<P3ClassFileIndex.ClassInfo>> classData =
				index.getFileData(P3ClassFileIndex.NAME, file, project);
		Set<String> variableRootNames = includeVariableRoots
				? normalizeVariableRootNames(
						index.getFileData(P3VariableFileIndex.NAME, file, project).keySet())
				: Set.of();
		boolean hasInferredResult = hasInferredMethodResult(methodData);
		List<P3MethodFileIndex.WriteRange> semanticWriteRanges = document == null || !hasInferredResult
				? List.of()
				: P3MethodFileIndex.parseSemanticWriteRanges(
						document.getImmutableCharSequence().toString());
		return createFileSymbols(
				file,
				methodData,
				classData,
				variableRootNames,
				semanticWriteRanges,
				document != null,
				document == null ? -1L : document.getModificationStamp(),
				file.getModificationStamp());
	}

	private static boolean hasInferredMethodResult(
			@NotNull Map<String, List<P3MethodFileIndex.MethodInfo>> methodData
	) {
		int checked = 0;
		for (List<P3MethodFileIndex.MethodInfo> declarations : methodData.values()) {
			for (P3MethodFileIndex.MethodInfo declaration : declarations) {
				if ((checked++ & 127) == 0) ProgressManager.checkCanceled();
				if (declaration.inferredResult != null) return true;
			}
		}
		return false;
	}

	private @NotNull FileSymbols buildCurrentFileSymbols(@NotNull VirtualFile file) {
		if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) return FileSymbols.EMPTY;
		Document document = FileDocumentManager.getInstance().getCachedDocument(file);
		if (document == null) return buildFileSymbols(file, null, true);
		String text = document.getImmutableCharSequence().toString();
		P3MethodFileIndex.CompletionAnalysis methodAnalysis =
				P3MethodFileIndex.indexTextForCompletion(text);
		return createFileSymbols(
				file,
				methodAnalysis.methods(),
				P3ClassFileIndex.indexText(text),
				normalizeVariableRootNames(methodAnalysis.variableKeys()),
				methodAnalysis.semanticWriteRanges(),
				true,
				document.getModificationStamp(),
				file.getModificationStamp());
	}

	private static @NotNull FileSymbols createFileSymbols(
			@NotNull VirtualFile file,
			@NotNull Map<String, List<P3MethodFileIndex.MethodInfo>> methodData,
			@NotNull Map<String, List<P3ClassFileIndex.ClassInfo>> classData,
			@NotNull Set<String> variableRootNames,
			@NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges,
			boolean semanticWriteRangesKnown,
			long documentStamp,
			long fileStamp
	) {
		LinkedHashMap<String, List<MethodDescriptor>> methodsByName = new LinkedHashMap<>();
		ArrayList<MethodDescriptor> methodOrder = new ArrayList<>();
		for (Map.Entry<String, List<P3MethodFileIndex.MethodInfo>> entry : methodData.entrySet()) {
			ArrayList<MethodDescriptor> descriptors = new ArrayList<>(entry.getValue().size());
			for (P3MethodFileIndex.MethodInfo info : entry.getValue()) {
				MethodDescriptor descriptor = new MethodDescriptor(
						entry.getKey(), file, info, info.offset);
				descriptors.add(descriptor);
				methodOrder.add(descriptor);
			}
			methodsByName.put(entry.getKey(), List.copyOf(descriptors));
		}

		ArrayList<ClassDescriptor> classes = new ArrayList<>();
		for (Map.Entry<String, List<P3ClassFileIndex.ClassInfo>> entry : classData.entrySet()) {
			for (P3ClassFileIndex.ClassInfo info : entry.getValue()) {
				ArrayList<MethodDescriptor> classMethods = new ArrayList<>();
				for (MethodDescriptor method : methodOrder) {
					if (method.offset >= info.startOffset && method.offset < info.endOffset) {
						classMethods.add(method);
					}
				}
				classes.add(new ClassDescriptor(
						entry.getKey(), file, info, List.copyOf(classMethods),
						info.startOffset, info.endOffset));
			}
		}
		return new FileSymbols(
				Map.copyOf(methodsByName),
				List.copyOf(methodOrder),
				List.copyOf(classes),
				Set.copyOf(variableRootNames),
				List.copyOf(semanticWriteRanges),
				semanticWriteRangesKnown,
				documentStamp,
				fileStamp);
	}

	private static @NotNull Set<String> normalizeVariableRootNames(
			@NotNull Collection<String> variableKeys
	) {
		TreeSet<String> names = new TreeSet<>();
		for (String key : variableKeys) {
			ProgressManager.checkCanceled();
			String name = P3VariableIndex.extractPureVarName(key)
					.toLowerCase(java.util.Locale.ROOT);
			if (!name.isEmpty()) names.add(name);
		}
		return names.isEmpty() ? Set.of() : Set.copyOf(names);
	}

	private @NotNull CatalogState mergeState(
			@NotNull List<VirtualFile> fileOrder,
			@NotNull Map<VirtualFile, FileSymbols> files,
			boolean fullProject
	) {
		P3CompletionPerfLog.recordCounter("symbolCatalog.fullStateMerge");
		LinkedHashMap<String, List<MethodDescriptor>> methodsByName = new LinkedHashMap<>();
		LinkedHashMap<String, List<ClassDescriptor>> classesByName = new LinkedHashMap<>();
		for (VirtualFile file : fileOrder) {
			FileSymbols symbols = files.get(file);
			if (symbols == null) continue;
			for (MethodDescriptor method : symbols.methodOrder) {
				methodsByName.computeIfAbsent(method.name, ignored -> new ArrayList<>()).add(method);
			}
			for (ClassDescriptor classDescriptor : symbols.classes) {
				classesByName.computeIfAbsent(classDescriptor.name, ignored -> new ArrayList<>())
						.add(classDescriptor);
			}
		}
		return mergeState(
				List.copyOf(fileOrder),
				Map.copyOf(files),
				copyLists(methodsByName),
				copyLists(classesByName),
				FileBasedIndex.getInstance().getIndexModificationStamp(P3MethodFileIndex.NAME, project),
				FileBasedIndex.getInstance().getIndexModificationStamp(P3ClassFileIndex.NAME, project),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				fullProject);
	}

	private static @NotNull CatalogState mergeState(
			@NotNull List<VirtualFile> fileOrder,
			@NotNull Map<VirtualFile, FileSymbols> files,
			@NotNull Map<String, List<MethodDescriptor>> methodsByName,
			@NotNull Map<String, List<ClassDescriptor>> classesByName,
			long methodIndexStamp,
			long classIndexStamp,
			long rootStamp,
			boolean fullProject
	) {
		return new CatalogState(
				fileOrder,
				files,
				methodsByName,
				classesByName,
				methodIndexStamp,
				classIndexStamp,
				rootStamp,
				fullProject);
	}

	private @NotNull CatalogState replaceFileState(
			@NotNull CatalogState current,
			@NotNull VirtualFile file,
			@NotNull FileSymbols replacement
	) {
		FileSymbols previous = current.files.get(file);
		ArrayList<VirtualFile> fileOrder = new ArrayList<>(current.fileOrder);
		LinkedHashMap<VirtualFile, FileSymbols> files = new LinkedHashMap<>(current.files);
		if (replacement == FileSymbols.EMPTY) {
			fileOrder.remove(file);
			files.remove(file);
		} else {
			if (!files.containsKey(file)) fileOrder.add(file);
			files.put(file, replacement);
		}
		if (previous != null && previous.hasSameSymbolLayout(replacement)) {
			return replaceFileStatePreservingOrder(current, file, replacement, files);
		}

		LinkedHashMap<VirtualFile, Integer> filePositions = new LinkedHashMap<>();
		for (int i = 0; i < fileOrder.size(); i++) filePositions.put(fileOrder.get(i), i);
		Comparator<MethodDescriptor> methodOrder = Comparator.comparingInt(
				descriptor -> filePositions.getOrDefault(descriptor.file, Integer.MAX_VALUE));
		Comparator<ClassDescriptor> classOrder = Comparator.comparingInt(
				descriptor -> filePositions.getOrDefault(descriptor.file, Integer.MAX_VALUE));

		LinkedHashSet<String> methodNames = new LinkedHashSet<>();
		if (previous != null) methodNames.addAll(previous.methodsByName.keySet());
		methodNames.addAll(replacement.methodsByName.keySet());
		LinkedHashMap<String, List<MethodDescriptor>> methodsByName =
				new LinkedHashMap<>(current.methodsByName);
		for (String methodName : methodNames) {
			ArrayList<MethodDescriptor> descriptors = new ArrayList<>();
			for (MethodDescriptor descriptor : current.methodsByName.getOrDefault(methodName, List.of())) {
				if (!descriptor.file.equals(file)) descriptors.add(descriptor);
			}
			descriptors.addAll(replacement.methodsByName.getOrDefault(methodName, List.of()));
			descriptors.sort(methodOrder);
			if (descriptors.isEmpty()) methodsByName.remove(methodName);
			else methodsByName.put(methodName, List.copyOf(descriptors));
		}

		LinkedHashSet<String> classNames = new LinkedHashSet<>();
		if (previous != null) {
			for (ClassDescriptor descriptor : previous.classes) classNames.add(descriptor.name);
		}
		for (ClassDescriptor descriptor : replacement.classes) classNames.add(descriptor.name);
		LinkedHashMap<String, List<ClassDescriptor>> classesByName =
				new LinkedHashMap<>(current.classesByName);
		for (String className : classNames) {
			ArrayList<ClassDescriptor> descriptors = new ArrayList<>();
			for (ClassDescriptor descriptor : current.classesByName.getOrDefault(className, List.of())) {
				if (!descriptor.file.equals(file)) descriptors.add(descriptor);
			}
			for (ClassDescriptor descriptor : replacement.classes) {
				if (className.equals(descriptor.name)) descriptors.add(descriptor);
			}
			descriptors.sort(classOrder);
			if (descriptors.isEmpty()) classesByName.remove(className);
			else classesByName.put(className, List.copyOf(descriptors));
		}
		P3CompletionPerfLog.recordCounter("symbolCatalog.projectReorder");
		methodsByName = orderMethodNames(fileOrder, files, methodsByName);
		classesByName = orderClassNames(fileOrder, files, classesByName);

		FileBasedIndex index = FileBasedIndex.getInstance();
		return mergeState(
				List.copyOf(fileOrder),
				Map.copyOf(files),
				java.util.Collections.unmodifiableMap(methodsByName),
				java.util.Collections.unmodifiableMap(classesByName),
				index.getIndexModificationStamp(P3MethodFileIndex.NAME, project),
				index.getIndexModificationStamp(P3ClassFileIndex.NAME, project),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				current.fullProject);
	}

	private @NotNull CatalogState replaceFileStatePreservingOrder(
			@NotNull CatalogState current,
			@NotNull VirtualFile file,
			@NotNull FileSymbols replacement,
			@NotNull Map<VirtualFile, FileSymbols> files
	) {
		LinkedHashMap<String, List<MethodDescriptor>> methodsByName =
				new LinkedHashMap<>(current.methodsByName);
		for (Map.Entry<String, List<MethodDescriptor>> entry : replacement.methodsByName.entrySet()) {
			methodsByName.put(entry.getKey(), replaceMethodDescriptorsForFile(
					current.methodsByName.getOrDefault(entry.getKey(), List.of()),
					entry.getValue(), file));
		}

		LinkedHashMap<String, List<ClassDescriptor>> classesByName =
				new LinkedHashMap<>(current.classesByName);
		LinkedHashMap<String, List<ClassDescriptor>> replacementClassesByName = new LinkedHashMap<>();
		for (ClassDescriptor replacementClass : replacement.classes) {
			replacementClassesByName.computeIfAbsent(
					replacementClass.name, ignored -> new ArrayList<>()).add(replacementClass);
		}
		for (Map.Entry<String, List<ClassDescriptor>> entry : replacementClassesByName.entrySet()) {
			classesByName.put(entry.getKey(), replaceClassDescriptorsForFile(
					current.classesByName.getOrDefault(entry.getKey(), List.of()),
					entry.getValue(), file));
		}

		FileBasedIndex index = FileBasedIndex.getInstance();
		return mergeState(
				current.fileOrder,
				Map.copyOf(files),
				java.util.Collections.unmodifiableMap(methodsByName),
				java.util.Collections.unmodifiableMap(classesByName),
				index.getIndexModificationStamp(P3MethodFileIndex.NAME, project),
				index.getIndexModificationStamp(P3ClassFileIndex.NAME, project),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				current.fullProject);
	}

	private static @NotNull List<MethodDescriptor> replaceMethodDescriptorsForFile(
			@NotNull List<MethodDescriptor> current,
			@NotNull List<MethodDescriptor> replacements,
			@NotNull VirtualFile file
	) {
		ArrayList<MethodDescriptor> result = new ArrayList<>(current.size());
		int replacementIndex = 0;
		for (MethodDescriptor descriptor : current) {
			if (!descriptor.file.equals(file)) {
				result.add(descriptor);
				continue;
			}
			result.add(replacements.get(replacementIndex++));
		}
		return List.copyOf(result);
	}

	private static @NotNull List<ClassDescriptor> replaceClassDescriptorsForFile(
			@NotNull List<ClassDescriptor> current,
			@NotNull List<ClassDescriptor> replacements,
			@NotNull VirtualFile file
	) {
		ArrayList<ClassDescriptor> result = new ArrayList<>(current.size());
		int replacementIndex = 0;
		for (ClassDescriptor descriptor : current) {
			result.add(descriptor.file.equals(file)
					? replacements.get(replacementIndex++)
					: descriptor);
		}
		return List.copyOf(result);
	}

	private static @NotNull LinkedHashMap<String, List<MethodDescriptor>> orderMethodNames(
			@NotNull List<VirtualFile> fileOrder,
			@NotNull Map<VirtualFile, FileSymbols> files,
			@NotNull Map<String, List<MethodDescriptor>> values
	) {
		LinkedHashMap<String, List<MethodDescriptor>> ordered = new LinkedHashMap<>();
		for (VirtualFile file : fileOrder) {
			FileSymbols symbols = files.get(file);
			if (symbols == null) continue;
			for (MethodDescriptor descriptor : symbols.methodOrder) {
				List<MethodDescriptor> descriptors = values.get(descriptor.name);
				if (descriptors != null) ordered.putIfAbsent(descriptor.name, descriptors);
			}
		}
		values.forEach(ordered::putIfAbsent);
		return ordered;
	}

	private static @NotNull LinkedHashMap<String, List<ClassDescriptor>> orderClassNames(
			@NotNull List<VirtualFile> fileOrder,
			@NotNull Map<VirtualFile, FileSymbols> files,
			@NotNull Map<String, List<ClassDescriptor>> values
	) {
		LinkedHashMap<String, List<ClassDescriptor>> ordered = new LinkedHashMap<>();
		for (VirtualFile file : fileOrder) {
			FileSymbols symbols = files.get(file);
			if (symbols == null) continue;
			for (ClassDescriptor descriptor : symbols.classes) {
				List<ClassDescriptor> descriptors = values.get(descriptor.name);
				if (descriptors != null) ordered.putIfAbsent(descriptor.name, descriptors);
			}
		}
		values.forEach(ordered::putIfAbsent);
		return ordered;
	}

	private @NotNull CatalogState mergeState(
			@NotNull List<VirtualFile> fileOrder,
			@NotNull Map<VirtualFile, FileSymbols> files,
			long methodIndexStamp,
			long classIndexStamp,
			long rootStamp,
			boolean fullProject
	) {
		LinkedHashMap<String, List<MethodDescriptor>> methodsByName = new LinkedHashMap<>();
		LinkedHashMap<String, List<ClassDescriptor>> classesByName = new LinkedHashMap<>();
		for (VirtualFile file : fileOrder) {
			FileSymbols symbols = files.get(file);
			if (symbols == null) continue;
			for (MethodDescriptor method : symbols.methodOrder) {
				methodsByName.computeIfAbsent(method.name, ignored -> new ArrayList<>()).add(method);
			}
			for (ClassDescriptor classDescriptor : symbols.classes) {
				classesByName.computeIfAbsent(classDescriptor.name, ignored -> new ArrayList<>())
						.add(classDescriptor);
			}
		}
		return mergeState(
				List.copyOf(fileOrder),
				Map.copyOf(files),
				copyLists(methodsByName),
				copyLists(classesByName),
				methodIndexStamp,
				classIndexStamp,
				rootStamp,
				fullProject);
	}

	private boolean installFullState(
			@NotNull CatalogState computed,
			long completedGeneration,
			long completedOffsetGeneration
	) {
		boolean installed;
		synchronized (cacheLock) {
			if (disposed) return false;
			if (dirtyGeneration != completedGeneration
					|| offsetGeneration != completedOffsetGeneration) {
				fullRefreshRequested = true;
				cacheLock.notifyAll();
				return false;
			}
			CatalogState previous = state;
			state = computed;
			offsetOverrides = retainCompatibleOffsets(previous, computed, offsetOverrides);
			dirtyFiles.entrySet().removeIf(entry -> entry.getValue() <= completedGeneration);
			blockingDirtyFiles.entrySet().removeIf(entry -> entry.getValue() <= completedGeneration);
			queryRefreshableFiles.entrySet().removeIf(entry -> entry.getValue() <= completedGeneration);
			pendingVariableRootFiles.clear();
			unsavedPrefixCache.clear();
			scopeCache.clear();
			cacheLock.notifyAll();
			installed = true;
		}
		if (installed) publishCompletionRetryIfReady();
		return true;
	}

	private boolean installVariableRootState(
			@NotNull VariableRootState computed,
			long completedGeneration
	) {
		boolean installed;
		synchronized (cacheLock) {
			if (disposed) return false;
			if (variableRootGeneration != completedGeneration) {
				variableRootRefreshRequested = true;
				return false;
			}
			variableRootState = computed;
			variableRootRefreshRequested = false;
			variableRootStateUncertain = false;
			variableRootPrefixCache.clear();
			installed = true;
		}
		if (installed) publishCompletionRetryIfReady();
		return true;
	}

	private boolean installFileRefreshBatch(
			@NotNull Map<VirtualFile, FileRefresh> refreshes
	) {
		if (disposed) return false;
		if (refreshes.isEmpty()) return true;
		if (refreshes.size() == 1) {
			Map.Entry<VirtualFile, FileRefresh> entry = refreshes.entrySet().iterator().next();
			FileRefresh refresh = entry.getValue();
			return installFileSymbols(
					entry.getKey(), refresh.symbols, refresh.expectedOffsets, refresh.generation);
		}

		for (int attempt = 0; attempt < 3; attempt++) {
			if (disposed) return false;
			CatalogState current = state;
			if (current == null) {
				synchronized (cacheLock) {
					fullRefreshRequested = true;
				}
				return false;
			}
			Map<VirtualFile, FileRefresh> valid = selectValidFileRefreshes(refreshes);
			if (valid.isEmpty()) return false;
			CatalogState merged = ReadAction.compute(() -> replaceFilesState(current, valid));
			boolean installed = false;
			synchronized (cacheLock) {
				if (state != current) continue;
				Map<VirtualFile, FileRefresh> stillValid = selectValidFileRefreshes(refreshes);
				if (!stillValid.keySet().equals(valid.keySet())) continue;
				state = merged;
				mergeVariableRootNamesLocked(valid.values());
				removeOffsetOverrides(valid.keySet());
				invalidateScopesContaining(valid.keySet());
				for (Map.Entry<VirtualFile, FileRefresh> entry : valid.entrySet()) {
					pendingVariableRootFiles.remove(entry.getKey());
					unsavedPrefixCache.remove(entry.getKey());
					clearDirtyFileLocked(entry.getKey(), entry.getValue().generation);
				}
				P3CompletionPerfLog.recordFilesScanned(
						"symbolCatalogFileRefresh", valid.size());
				P3CompletionPerfLog.recordCounter("symbolCatalog.fileRefreshBatches");
				installed = true;
			}
			if (installed) {
				publishCompletionRetryIfReady();
				return true;
			}
		}
		synchronized (cacheLock) {
			fullRefreshRequested = true;
		}
		return false;
	}

	private @NotNull Map<VirtualFile, FileRefresh> selectValidFileRefreshes(
			@NotNull Map<VirtualFile, FileRefresh> refreshes
	) {
		LinkedHashMap<VirtualFile, FileRefresh> valid = new LinkedHashMap<>();
		synchronized (cacheLock) {
			for (Map.Entry<VirtualFile, FileRefresh> entry : refreshes.entrySet()) {
				VirtualFile file = entry.getKey();
				FileRefresh refresh = entry.getValue();
				Long latestGeneration = dirtyFiles.get(file);
				if (latestGeneration == null || latestGeneration > refresh.generation) continue;
				if (offsetOverrides.get(file) != refresh.expectedOffsets) continue;
				if (!matchesBuiltSource(file, refresh.symbols)) continue;
				valid.put(file, refresh);
			}
		}
		return valid;
	}

	private @NotNull CatalogState replaceFilesState(
			@NotNull CatalogState current,
			@NotNull Map<VirtualFile, FileRefresh> replacements
	) {
		ArrayList<VirtualFile> fileOrder = new ArrayList<>(current.fileOrder);
		LinkedHashMap<VirtualFile, FileSymbols> files = new LinkedHashMap<>(current.files);
		LinkedHashSet<VirtualFile> replacementFiles = new LinkedHashSet<>(replacements.keySet());
		LinkedHashSet<String> methodNames = new LinkedHashSet<>();
		LinkedHashSet<String> classNames = new LinkedHashSet<>();
		boolean requiresProjectReorder = false;
		for (Map.Entry<VirtualFile, FileRefresh> entry : replacements.entrySet()) {
			VirtualFile file = entry.getKey();
			FileSymbols replacement = entry.getValue().symbols;
			FileSymbols previous = files.get(file);
			if (previous != null) {
				methodNames.addAll(previous.methodsByName.keySet());
				for (ClassDescriptor descriptor : previous.classes) {
					classNames.add(descriptor.name);
				}
			}
			methodNames.addAll(replacement.methodsByName.keySet());
			for (ClassDescriptor descriptor : replacement.classes) {
				classNames.add(descriptor.name);
			}
			requiresProjectReorder |= previous == null
					|| !previous.hasSameSymbolLayout(replacement);
			if (replacement == FileSymbols.EMPTY) {
				fileOrder.remove(file);
				files.remove(file);
			} else {
				if (!files.containsKey(file)) fileOrder.add(file);
				files.put(file, replacement);
			}
		}

		LinkedHashMap<VirtualFile, Integer> filePositions = new LinkedHashMap<>();
		for (int i = 0; i < fileOrder.size(); i++) filePositions.put(fileOrder.get(i), i);
		Comparator<MethodDescriptor> methodOrder = Comparator.comparingInt(
				descriptor -> filePositions.getOrDefault(descriptor.file, Integer.MAX_VALUE));
		Comparator<ClassDescriptor> classOrder = Comparator.comparingInt(
				descriptor -> filePositions.getOrDefault(descriptor.file, Integer.MAX_VALUE));

		LinkedHashMap<String, List<MethodDescriptor>> methodsByName =
				new LinkedHashMap<>(current.methodsByName);
		for (String methodName : methodNames) {
			ArrayList<MethodDescriptor> descriptors = new ArrayList<>();
			for (MethodDescriptor descriptor : current.methodsByName.getOrDefault(
					methodName, List.of())) {
				if (!replacementFiles.contains(descriptor.file)) descriptors.add(descriptor);
			}
			for (FileRefresh refresh : replacements.values()) {
				descriptors.addAll(refresh.symbols.methodsByName.getOrDefault(
						methodName, List.of()));
			}
			descriptors.sort(methodOrder);
			if (descriptors.isEmpty()) methodsByName.remove(methodName);
			else methodsByName.put(methodName, List.copyOf(descriptors));
		}

		LinkedHashMap<String, List<ClassDescriptor>> replacementClassesByName =
				new LinkedHashMap<>();
		for (FileRefresh refresh : replacements.values()) {
			for (ClassDescriptor descriptor : refresh.symbols.classes) {
				replacementClassesByName.computeIfAbsent(
						descriptor.name, ignored -> new ArrayList<>()).add(descriptor);
			}
		}
		LinkedHashMap<String, List<ClassDescriptor>> classesByName =
				new LinkedHashMap<>(current.classesByName);
		for (String className : classNames) {
			ArrayList<ClassDescriptor> descriptors = new ArrayList<>();
			for (ClassDescriptor descriptor : current.classesByName.getOrDefault(
					className, List.of())) {
				if (!replacementFiles.contains(descriptor.file)) descriptors.add(descriptor);
			}
			descriptors.addAll(replacementClassesByName.getOrDefault(className, List.of()));
			descriptors.sort(classOrder);
			if (descriptors.isEmpty()) classesByName.remove(className);
			else classesByName.put(className, List.copyOf(descriptors));
		}

		if (requiresProjectReorder) {
			P3CompletionPerfLog.recordCounter("symbolCatalog.projectReorder");
			methodsByName = orderMethodNames(fileOrder, files, methodsByName);
			classesByName = orderClassNames(fileOrder, files, classesByName);
		}
		FileBasedIndex index = FileBasedIndex.getInstance();
		return mergeState(
				List.copyOf(fileOrder),
				Map.copyOf(files),
				java.util.Collections.unmodifiableMap(methodsByName),
				java.util.Collections.unmodifiableMap(classesByName),
				index.getIndexModificationStamp(P3MethodFileIndex.NAME, project),
				index.getIndexModificationStamp(P3ClassFileIndex.NAME, project),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				current.fullProject);
	}

	private boolean installFileSymbols(
			@NotNull VirtualFile file,
			@NotNull FileSymbols symbols,
			@Nullable FileOffsetOverrides expectedOffsets,
			long completedGeneration
	) {
		for (int attempt = 0; attempt < 3; attempt++) {
			if (disposed) return false;
			CatalogState current = state;
			if (current == null) {
				synchronized (cacheLock) {
					fullRefreshRequested = true;
				}
				return false;
			}
			CatalogState merged = ReadAction.compute(() -> replaceFileState(current, file, symbols));
			boolean installed = false;
			synchronized (cacheLock) {
				if (state != current) continue;
				Long latestGeneration = dirtyFiles.get(file);
				if (latestGeneration != null && latestGeneration > completedGeneration) return false;
				if (!matchesBuiltSource(file, symbols)) return false;
				if (offsetOverrides.get(file) != expectedOffsets) return false;
				state = merged;
				mergeVariableRootNamesLocked(symbols.variableRootNames);
				pendingVariableRootFiles.remove(file);
				unsavedPrefixCache.remove(file);
				removeOffsetOverrides(file);
				invalidateScopesContaining(file);
				clearDirtyFileLocked(file, completedGeneration);
				P3CompletionPerfLog.recordFilesScanned("symbolCatalogFileRefresh", 1);
				installed = true;
			}
			if (installed) {
				publishCompletionRetryIfReady();
				return true;
			}
		}
		synchronized (cacheLock) {
			fullRefreshRequested = true;
		}
		return false;
	}

	private void mergeVariableRootNamesLocked(@NotNull Set<String> additions) {
		if (additions.isEmpty() || variableRootState == null) return;
		TreeSet<String> merged = new TreeSet<>(variableRootState.names);
		if (merged.addAll(additions)) {
			variableRootState = new VariableRootState(List.copyOf(merged));
		}
	}

	private void mergeVariableRootNamesLocked(@NotNull Collection<FileRefresh> refreshes) {
		if (variableRootState == null) return;
		TreeSet<String> merged = new TreeSet<>(variableRootState.names);
		boolean changed = false;
		for (FileRefresh refresh : refreshes) {
			changed |= merged.addAll(refresh.symbols.variableRootNames);
		}
		if (changed) variableRootState = new VariableRootState(List.copyOf(merged));
	}

	private static boolean matchesBuiltSource(
			@NotNull VirtualFile file,
			@NotNull FileSymbols symbols
	) {
		if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) {
			return symbols == FileSymbols.EMPTY;
		}
		return symbols.matchesCurrentSource(file);
	}

	private static @NotNull Map<VirtualFile, FileOffsetOverrides> retainCompatibleOffsets(
			@Nullable CatalogState previous,
			@NotNull CatalogState computed,
			@NotNull Map<VirtualFile, FileOffsetOverrides> current
	) {
		if (previous == null || current.isEmpty()) return Map.of();
		LinkedHashMap<VirtualFile, FileOffsetOverrides> retained = new LinkedHashMap<>();
		for (Map.Entry<VirtualFile, FileOffsetOverrides> entry : current.entrySet()) {
			FileSymbols symbols = computed.files.get(entry.getKey());
			if (symbols != null && entry.getValue().isCompatible(symbols)) {
				retained.put(entry.getKey(), entry.getValue());
			}
		}
		return retained.isEmpty()
				? Map.of()
				: java.util.Collections.unmodifiableMap(retained);
	}

	private void removeOffsetOverrides(@NotNull VirtualFile file) {
		if (!offsetOverrides.containsKey(file)) return;
		LinkedHashMap<VirtualFile, FileOffsetOverrides> retained =
				new LinkedHashMap<>(offsetOverrides);
		retained.remove(file);
		offsetOverrides = retained.isEmpty()
				? Map.of()
				: java.util.Collections.unmodifiableMap(retained);
	}

	private void removeOffsetOverrides(@NotNull Set<VirtualFile> files) {
		if (offsetOverrides.isEmpty()) return;
		LinkedHashMap<VirtualFile, FileOffsetOverrides> retained =
				new LinkedHashMap<>(offsetOverrides);
		if (!retained.keySet().removeAll(files)) return;
		offsetOverrides = retained.isEmpty()
				? Map.of()
				: java.util.Collections.unmodifiableMap(retained);
	}

	private void invalidateScopesContaining(@NotNull VirtualFile file) {
		scopeCache.entrySet().removeIf(entry ->
				entry.getKey().allProject || entry.getValue().files.contains(file));
	}

	private void invalidateScopesContaining(@NotNull Set<VirtualFile> files) {
		scopeCache.entrySet().removeIf(entry -> {
			if (entry.getKey().allProject) return true;
			for (VirtualFile file : files) {
				if (entry.getValue().files.contains(file)) return true;
			}
			return false;
		});
	}

	private boolean containsFile(@NotNull VirtualFile file) {
		CatalogState current = state;
		return current != null && current.files.containsKey(file);
	}

	private boolean hasCurrentFileSymbols(@NotNull VirtualFile file) {
		CatalogState current = state;
		FileSymbols symbols = current == null ? null : current.files.get(file);
		return symbols != null && symbols.matchesCurrentSource(file);
	}

	private boolean belongsToProject(@NotNull VirtualFile file) {
		return containsFile(file) || ProjectFileIndex.getInstance(project).isInContent(file);
	}

	private static @NotNull ScopeSymbols buildMethodScope(
			@Nullable CatalogState state,
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@Nullable VirtualFile priorityFile
	) {
		if (state == null) return ScopeSymbols.EMPTY;
		LinkedHashMap<String, MethodDescriptor> selected = new LinkedHashMap<>();
		if (allProject) {
			LinkedHashMap<VirtualFile, Integer> priorityRanks = new LinkedHashMap<>();
			int nextRank = 0;
			if (priorityFile != null) priorityRanks.put(priorityFile, nextRank++);
			for (int i = 0; i < methodSearchFiles.size(); i++) {
				if (!priorityRanks.containsKey(methodSearchFiles.get(i))) {
					priorityRanks.put(methodSearchFiles.get(i), nextRank++);
				}
			}
			for (Map.Entry<String, List<MethodDescriptor>> entry : state.methodsByName.entrySet()) {
				MethodDescriptor fallback = null;
				int fallbackRank = Integer.MAX_VALUE;
				for (MethodDescriptor descriptor : entry.getValue()) {
					if (descriptor.info.ownerClass != null) continue;
					if (fallback == null) fallback = descriptor;
					Integer rank = priorityRanks.get(descriptor.file);
					if (rank != null && rank < fallbackRank) {
						fallback = descriptor;
						fallbackRank = rank;
						if (rank == 0) break;
					}
				}
				if (fallback != null) selected.put(entry.getKey(), fallback);
			}
			return new ScopeSymbols(
					List.copyOf(selected.values()),
					List.of(),
					Set.copyOf(state.files.keySet()));
		}

		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>();
		for (VirtualFile file : methodSearchFiles) {
			FileSymbols symbols = state.files.get(file);
			if (symbols == null) continue;
			files.add(file);
			for (MethodDescriptor descriptor : symbols.methodOrder) {
				if (descriptor.info.ownerClass == null) {
					selected.putIfAbsent(descriptor.name, descriptor);
				}
			}
		}
		return new ScopeSymbols(
				List.copyOf(selected.values()), List.of(), Set.copyOf(files));
	}

	private static @NotNull ScopeSymbols buildClassScope(
			@Nullable CatalogState state,
			@NotNull List<VirtualFile> classSearchFiles,
			boolean allProject
	) {
		if (state == null) return ScopeSymbols.EMPTY;
		LinkedHashMap<String, ClassDescriptor> selected = new LinkedHashMap<>();
		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>();
		if (allProject) {
			for (Map.Entry<String, List<ClassDescriptor>> entry : state.classesByName.entrySet()) {
				if ("MAIN".equals(entry.getKey()) || entry.getValue().isEmpty()) continue;
				selected.put(entry.getKey(), entry.getValue().get(0));
			}
			files.addAll(state.files.keySet());
		} else {
			for (VirtualFile file : classSearchFiles) {
				FileSymbols symbols = state.files.get(file);
				if (symbols == null) continue;
				files.add(file);
				for (ClassDescriptor descriptor : symbols.classes) {
					if (!"MAIN".equals(descriptor.name)) {
						selected.putIfAbsent(descriptor.name, descriptor);
					}
				}
			}
		}
		return new ScopeSymbols(
				List.of(), List.copyOf(selected.values()), Set.copyOf(files));
	}

	private static @NotNull ScopeSymbols buildGetterScope(
			@Nullable CatalogState state,
			@NotNull String className,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		if (state == null) return ScopeSymbols.EMPTY;
		LinkedHashMap<String, List<MethodDescriptor>> gettersByOwner = new LinkedHashMap<>();
		LinkedHashMap<String, ClassDescriptor> lastClasses = new LinkedHashMap<>();
		LinkedHashSet<VirtualFile> files = new LinkedHashSet<>();
		for (VirtualFile file : classSearchFiles) {
			FileSymbols symbols = state.files.get(file);
			if (symbols == null) continue;
			files.add(file);
			for (ClassDescriptor descriptor : symbols.classes) {
				lastClasses.put(descriptor.name, descriptor);
			}
			for (MethodDescriptor descriptor : symbols.methodOrder) {
				String ownerClass = descriptor.info.ownerClass;
				if (ownerClass == null) {
					ownerClass = findDescriptorOwnerClass(descriptor, symbols.classes);
				}
				if (ownerClass != null && descriptor.info.isGetter
						&& descriptor.info.callType.allowsDynamicCall()) {
					gettersByOwner.computeIfAbsent(ownerClass, ignored -> new ArrayList<>())
							.add(descriptor);
				}
			}
		}

		ArrayList<MethodDescriptor> methods = new ArrayList<>();
		collectGetterHierarchy(
				className, gettersByOwner, lastClasses, methods, new HashSet<>());
		return new ScopeSymbols(List.copyOf(methods), List.of(), Set.copyOf(files));
	}

	private static @Nullable String findDescriptorOwnerClass(
			@NotNull MethodDescriptor method,
			@NotNull List<ClassDescriptor> classes
	) {
		for (ClassDescriptor descriptor : classes) {
			if (method.offset >= descriptor.startOffset && method.offset <= descriptor.endOffset) {
				return descriptor.name;
			}
		}
		return null;
	}

	private static void collectGetterHierarchy(
			@NotNull String className,
			@NotNull Map<String, List<MethodDescriptor>> gettersByOwner,
			@NotNull Map<String, ClassDescriptor> lastClasses,
			@NotNull List<MethodDescriptor> result,
			@NotNull Set<String> visitedClasses
	) {
		if (!visitedClasses.add(className)) return;
		result.addAll(gettersByOwner.getOrDefault(className, List.of()));
		ClassDescriptor declaration = lastClasses.get(className);
		if (declaration != null && declaration.info.baseClassName != null) {
			collectGetterHierarchy(
					declaration.info.baseClassName,
					gettersByOwner,
					lastClasses,
					result,
					visitedClasses);
		}
	}

	private static <T> @NotNull Map<String, List<T>> copyLists(
			@NotNull LinkedHashMap<String, List<T>> source
	) {
		LinkedHashMap<String, List<T>> result = new LinkedHashMap<>();
		for (Map.Entry<String, List<T>> entry : source.entrySet()) {
			result.put(entry.getKey(), List.copyOf(entry.getValue()));
		}
		return java.util.Collections.unmodifiableMap(result);
	}

	public static final class MethodDescriptor {
		public final @NotNull String name;
		public final @NotNull VirtualFile file;
		public final @NotNull P3MethodFileIndex.MethodInfo info;
		public final int offset;
		private final @NotNull MethodKey key;

		private MethodDescriptor(
				@NotNull String name,
				@NotNull VirtualFile file,
				@NotNull P3MethodFileIndex.MethodInfo info,
				int offset
		) {
			this.name = name;
			this.file = file;
			this.info = info;
			this.offset = offset;
			this.key = new MethodKey(name, info);
		}
	}

	public static final class ClassDescriptor {
		public final @NotNull String name;
		public final @NotNull VirtualFile file;
		public final @NotNull P3ClassFileIndex.ClassInfo info;
		public final @NotNull List<MethodDescriptor> methods;
		public final int startOffset;
		public final int endOffset;
		private final @NotNull ClassKey key;

		private ClassDescriptor(
				@NotNull String name,
				@NotNull VirtualFile file,
				@NotNull P3ClassFileIndex.ClassInfo info,
				@NotNull List<MethodDescriptor> methods,
				int startOffset,
				int endOffset
		) {
			this.name = name;
			this.file = file;
			this.info = info;
			this.methods = methods;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.key = new ClassKey(name, info);
		}
	}

	public static final class ClassRange {
		public final int startOffset;
		public final int endOffset;

		private ClassRange(int startOffset, int endOffset) {
			this.startOffset = startOffset;
			this.endOffset = endOffset;
		}
	}

	private static final class FileSymbols {
		private static final FileSymbols EMPTY =
				new FileSymbols(Map.of(), List.of(), List.of(), Set.of(), List.of(), true, -1L, -1L);

		private final @NotNull Map<String, List<MethodDescriptor>> methodsByName;
		private final @NotNull List<MethodDescriptor> methodOrder;
		private final @NotNull List<ClassDescriptor> classes;
		private final @NotNull Set<String> variableRootNames;
		private final @NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges;
		private final boolean semanticWriteRangesKnown;
		private final long documentStamp;
		private final long fileStamp;

		private FileSymbols(
				@NotNull Map<String, List<MethodDescriptor>> methodsByName,
				@NotNull List<MethodDescriptor> methodOrder,
				@NotNull List<ClassDescriptor> classes,
				@NotNull Set<String> variableRootNames,
				@NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges,
				boolean semanticWriteRangesKnown,
				long documentStamp,
				long fileStamp
		) {
			this.methodsByName = methodsByName;
			this.methodOrder = methodOrder;
			this.classes = classes;
			this.variableRootNames = variableRootNames;
			this.semanticWriteRanges = semanticWriteRanges;
			this.semanticWriteRangesKnown = semanticWriteRangesKnown;
			this.documentStamp = documentStamp;
			this.fileStamp = fileStamp;
		}

		private boolean matchesCurrentSource(@NotNull VirtualFile file) {
			Document document = FileDocumentManager.getInstance().getCachedDocument(file);
			if (document != null) {
				return documentStamp >= 0L && document.getModificationStamp() == documentStamp;
			}
			return fileStamp >= 0L && file.getModificationStamp() == fileStamp;
		}

		private boolean hasSameSymbolLayout(@NotNull FileSymbols other) {
			if (this == EMPTY || other == EMPTY
					|| methodOrder.size() != other.methodOrder.size()
					|| classes.size() != other.classes.size()) {
				return false;
			}
			for (int i = 0; i < methodOrder.size(); i++) {
				MethodDescriptor left = methodOrder.get(i);
				MethodDescriptor right = other.methodOrder.get(i);
				if (!left.name.equals(right.name)
						|| !java.util.Objects.equals(left.info.ownerClass, right.info.ownerClass)) {
					return false;
				}
			}
			for (int i = 0; i < classes.size(); i++) {
				if (!classes.get(i).name.equals(other.classes.get(i).name)) return false;
			}
			return true;
		}

	}

	private record MethodKey(
			@NotNull String name,
			@NotNull P3MethodFileIndex.MethodInfo info
	) {}

	private record ClassKey(
			@NotNull String name,
			@NotNull P3ClassFileIndex.ClassInfo info
	) {}

	private static final class FileOffsetOverrides {
		private final @NotNull Map<MethodKey, Integer> methodOffsets;
		private final @NotNull Map<ClassKey, ClassRange> classRanges;
		private final @NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges;
		private final boolean requiresInitialSemanticRefresh;

		private FileOffsetOverrides(
				@NotNull Map<MethodKey, Integer> methodOffsets,
				@NotNull Map<ClassKey, ClassRange> classRanges,
				@NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges,
				boolean requiresInitialSemanticRefresh
		) {
			this.methodOffsets = methodOffsets;
			this.classRanges = classRanges;
			this.semanticWriteRanges = semanticWriteRanges;
			this.requiresInitialSemanticRefresh = requiresInitialSemanticRefresh;
		}

		private static @NotNull FileOffsetOverrides from(@NotNull FileSymbols symbols) {
			LinkedHashMap<MethodKey, Integer> methods = new LinkedHashMap<>();
			boolean hasInferredResult = false;
			for (MethodDescriptor descriptor : symbols.methodOrder) {
				methods.put(descriptor.key, descriptor.offset);
				if (descriptor.info.inferredResult != null) hasInferredResult = true;
			}
			LinkedHashMap<ClassKey, ClassRange> classes = new LinkedHashMap<>();
			for (ClassDescriptor descriptor : symbols.classes) {
				classes.put(descriptor.key,
						new ClassRange(descriptor.startOffset, descriptor.endOffset));
			}
			return new FileOffsetOverrides(
					java.util.Collections.unmodifiableMap(methods),
					java.util.Collections.unmodifiableMap(classes),
					symbols.semanticWriteRanges,
					!symbols.semanticWriteRangesKnown && hasInferredResult);
		}

		private @NotNull FileOffsetOverrides shift(int editOffset, int oldLength, int newLength) {
			LinkedHashMap<MethodKey, Integer> methods = new LinkedHashMap<>();
			for (Map.Entry<MethodKey, Integer> entry : methodOffsets.entrySet()) {
				methods.put(entry.getKey(),
						shiftOffset(entry.getValue(), editOffset, oldLength, newLength));
			}
			LinkedHashMap<ClassKey, ClassRange> classes = new LinkedHashMap<>();
			for (Map.Entry<ClassKey, ClassRange> entry : classRanges.entrySet()) {
				ClassRange range = entry.getValue();
				classes.put(entry.getKey(), new ClassRange(
						shiftOffset(range.startOffset, editOffset, oldLength, newLength),
						shiftOffset(range.endOffset, editOffset, oldLength, newLength)));
			}
			ArrayList<P3MethodFileIndex.WriteRange> semanticWrites =
					new ArrayList<>(semanticWriteRanges.size());
			for (P3MethodFileIndex.WriteRange range : semanticWriteRanges) {
				semanticWrites.add(new P3MethodFileIndex.WriteRange(
						shiftOffset(range.startOffset(), editOffset, oldLength, newLength),
						shiftOffset(range.endOffset(), editOffset, oldLength, newLength)));
			}
			return new FileOffsetOverrides(
					java.util.Collections.unmodifiableMap(methods),
					java.util.Collections.unmodifiableMap(classes),
					List.copyOf(semanticWrites),
					requiresInitialSemanticRefresh);
		}

		private boolean intersectsSemanticWriteRange(int editOffset, int oldLength) {
			if (requiresInitialSemanticRefresh) return true;
			int editEnd = editOffset + oldLength;
			for (P3MethodFileIndex.WriteRange range : semanticWriteRanges) {
				if (oldLength == 0) {
					if (editOffset >= range.startOffset() && editOffset <= range.endOffset()) {
						return true;
					}
				} else if (editOffset < range.endOffset() && editEnd > range.startOffset()) {
					return true;
				}
			}
			return false;
		}

		private int methodOffset(@NotNull MethodDescriptor descriptor) {
			return methodOffsets.getOrDefault(descriptor.key, descriptor.offset);
		}

		private @NotNull ClassRange classRange(@NotNull ClassDescriptor descriptor) {
			return classRanges.getOrDefault(
					descriptor.key,
					new ClassRange(descriptor.startOffset, descriptor.endOffset));
		}

		private boolean isCompatible(@NotNull FileSymbols symbols) {
			if (methodOffsets.size() != symbols.methodOrder.size()
					|| classRanges.size() != symbols.classes.size()) return false;
			for (MethodDescriptor descriptor : symbols.methodOrder) {
				if (!methodOffsets.containsKey(descriptor.key)) return false;
			}
			for (ClassDescriptor descriptor : symbols.classes) {
				if (!classRanges.containsKey(descriptor.key)) return false;
			}
			return true;
		}
	}

	private static int shiftOffset(
			int original,
			int editOffset,
			int oldLength,
			int newLength
	) {
		int oldEnd = editOffset + oldLength;
		if (original >= oldEnd) {
			return original + newLength - oldLength;
		}
		if (original >= editOffset) {
			return editOffset + newLength;
		}
		return original;
	}

	private static final class InitialCatalogState {
		private final @NotNull CatalogState state;
		private final boolean scoped;

		private InitialCatalogState(@NotNull CatalogState state, boolean scoped) {
			this.state = state;
			this.scoped = scoped;
		}
	}

	private record FullRefreshState(
			@NotNull CatalogState catalog,
			@NotNull VariableRootState variableRoots
	) {}

	private record PrefixExistenceKey(
			@NotNull String prefix,
			long indexStamp
	) {}

	private record FileRefresh(
			@NotNull FileSymbols symbols,
			@Nullable FileOffsetOverrides expectedOffsets,
			long generation
	) {}

	private static final class VariableRootState {
		private final @NotNull List<String> names;

		private VariableRootState(@NotNull List<String> names) {
			this.names = names;
		}
	}

	private static final class CatalogState {
		private final @NotNull List<VirtualFile> fileOrder;
		private final @NotNull Map<VirtualFile, FileSymbols> files;
		private final @NotNull Map<String, List<MethodDescriptor>> methodsByName;
		private final @NotNull Map<String, List<ClassDescriptor>> classesByName;
		private final long methodIndexStamp;
		private final long classIndexStamp;
		private final long rootStamp;
		private final boolean fullProject;

		private CatalogState(
				@NotNull List<VirtualFile> fileOrder,
				@NotNull Map<VirtualFile, FileSymbols> files,
				@NotNull Map<String, List<MethodDescriptor>> methodsByName,
				@NotNull Map<String, List<ClassDescriptor>> classesByName,
				long methodIndexStamp,
				long classIndexStamp,
				long rootStamp,
				boolean fullProject
		) {
			this.fileOrder = fileOrder;
			this.files = files;
			this.methodsByName = methodsByName;
			this.classesByName = classesByName;
			this.methodIndexStamp = methodIndexStamp;
			this.classIndexStamp = classIndexStamp;
			this.rootStamp = rootStamp;
			this.fullProject = fullProject;
		}
	}

	private enum ScopeKind {
		METHODS,
		CLASSES,
		GETTERS
	}

	private static final class ScopeKey {
		private final @NotNull List<VirtualFile> files;
		private final @NotNull ScopeKind kind;
		private final boolean allProject;
		private final @Nullable String selector;
		private final @Nullable VirtualFile priorityFile;

		private ScopeKey(
				@NotNull List<VirtualFile> files,
				@NotNull ScopeKind kind,
				boolean allProject
		) {
			this(files, kind, allProject, null, null);
		}

		private ScopeKey(
				@NotNull List<VirtualFile> files,
				@NotNull ScopeKind kind,
				boolean allProject,
				@Nullable String selector
		) {
			this(files, kind, allProject, selector, null);
		}

		private ScopeKey(
				@NotNull List<VirtualFile> files,
				@NotNull ScopeKind kind,
				boolean allProject,
				@Nullable String selector,
				@Nullable VirtualFile priorityFile
		) {
			this.files = files;
			this.kind = kind;
			this.allProject = allProject;
			this.selector = selector;
			this.priorityFile = priorityFile;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof ScopeKey key)) return false;
			return files == key.files && kind == key.kind && allProject == key.allProject
					&& priorityFile == key.priorityFile
					&& java.util.Objects.equals(selector, key.selector);
		}

		@Override
		public int hashCode() {
			int result = 31 * System.identityHashCode(files) + kind.hashCode();
			result = 31 * result + Boolean.hashCode(allProject);
			result = 31 * result + System.identityHashCode(priorityFile);
			return 31 * result + java.util.Objects.hashCode(selector);
		}
	}

	private static final class ScopeSymbols {
		private static final ScopeSymbols EMPTY =
				new ScopeSymbols(List.of(), List.of(), Set.of());

		private final @NotNull List<MethodDescriptor> methods;
		private final @NotNull List<ClassDescriptor> classes;
		private final @NotNull Set<VirtualFile> files;

		private ScopeSymbols(
				@NotNull List<MethodDescriptor> methods,
				@NotNull List<ClassDescriptor> classes,
				@NotNull Set<VirtualFile> files
		) {
			this.methods = methods;
			this.classes = classes;
			this.files = files;
		}
	}

	private static final class UnsavedPrefixSnapshot {
		private final long documentStamp;
		private final @NotNull List<String> variableRoots;
		private final @NotNull List<String> getters;
		private final @NotNull List<String> classes;

		private UnsavedPrefixSnapshot(
				long documentStamp,
				@NotNull List<String> variableRoots,
				@NotNull List<String> getters,
				@NotNull List<String> classes
		) {
			this.documentStamp = documentStamp;
			this.variableRoots = variableRoots;
			this.getters = getters;
			this.classes = classes;
		}
	}
}
