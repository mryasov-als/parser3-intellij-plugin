package ru.artlebedev.parser3.visibility;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import com.intellij.psi.PsiManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.use.P3UseResolver;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;
import ru.artlebedev.parser3.utils.Parser3FileUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Основной сервис для определения видимости файлов в Parser3.
 *
 * Для заданного файла F определяет упорядоченный список файлов,
 * из которых видны методы:
 * 1. main_auto (если задан)
 * 2. auto.p chain (от document_root до директории F)
 * 3. use-файлы (из F и из auto.p файлов)
 * 4. сам файл F
 *
 * Результаты кешируются и инвалидируются при изменении файлов.
 */
@Service(Service.Level.PROJECT)
public final class P3VisibilityService implements Disposable {

	private final Project project;
	private final PsiManager psiManager;
	private final P3AutoChainService autoChainService;
	private final P3UseResolver useResolver;
	private volatile @NotNull AllProjectFilesCacheEntry allProjectFilesCache =
			new AllProjectFilesCacheEntry(-1L, -1L, false, List.of());
	private final @NotNull Object allProjectFilesCacheLock = new Object();
	private final @NotNull LinkedHashMap<VirtualFile, VisibleFilesCacheEntry> visibleFilesCache =
			new LinkedHashMap<>(128, 0.75f, true);
	private final @NotNull Map<VirtualFile, Set<VirtualFile>> dependencyRoots = new ConcurrentHashMap<>();
	private final @NotNull Map<VirtualFile, P3ScopeSnapshotCache.StructuralFingerprint>
			pendingVfsStructureFingerprints = new ConcurrentHashMap<>();
	private final @NotNull Map<VirtualFile, AtomicLong> visibilityGenerations = new ConcurrentHashMap<>();
	private final @NotNull AtomicLong visibilityGenerationSequence = new AtomicLong();
	private final @NotNull AtomicLong globalVisibilityGeneration = new AtomicLong();
	private final @NotNull AtomicLong projectFileSetGeneration = new AtomicLong();
	private final @NotNull AtomicLong allProjectFilesFullBuildCount = new AtomicLong();
	private final @NotNull Object visibilityCacheLock = new Object();

	private static final int MAX_USE_DEPTH = 50; // Защита от циклических зависимостей
	private static final int VISIBLE_FILES_CACHE_LIMIT = 1024;
	private static final int VISIBILITY_GENERATION_LIMIT = 2048;
	private static final int CONCURRENT_RETRY_LIMIT = 3;
	private static final boolean DEBUG_PERF = false;

	public P3VisibilityService(@NotNull Project project) {
		this.project = project;
		this.psiManager = PsiManager.getInstance(project);
		this.autoChainService = P3AutoChainService.getInstance(project);
		this.useResolver = new P3UseResolver(project);
		project.getMessageBus().connect(this).subscribe(VirtualFileManager.VFS_CHANGES,
				new BulkFileListener() {
					@Override
					public void before(@NotNull List<? extends VFileEvent> events) {
						captureVfsStructureSignatures(events);
					}

					@Override
					public void after(@NotNull List<? extends VFileEvent> events) {
						handleVfsEvents(events);
					}
				});
	}

	@Override
	public void dispose() {
		synchronized (visibilityCacheLock) {
			visibleFilesCache.clear();
			dependencyRoots.clear();
			pendingVfsStructureFingerprints.clear();
			visibilityGenerations.clear();
		}
		synchronized (allProjectFilesCacheLock) {
			allProjectFilesCache = new AllProjectFilesCacheEntry(-1L, -1L, false, List.of());
		}
	}

	public static P3VisibilityService getInstance(@NotNull Project project) {
		return project.getService(P3VisibilityService.class);
	}

	/**
	 * Возвращает упорядоченный список файлов, видимых из заданного файла.
	 * Результат кешируется и зависит от изменений файлов.
	 *
	 * @param file целевой файл
	 * @return упорядоченный список видимых файлов (включая сам файл)
	 */
	public @NotNull List<VirtualFile> getVisibleFiles(@NotNull VirtualFile file) {
		P3ScopeSnapshotCache.getInstance(project);
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		if (!file.isValid() || psiManager.findFile(file) == null) {
			// Запасной вариант: вернуть только сам файл
			List<VirtualFile> result = new ArrayList<>();
			result.add(file);
			if (DEBUG_PERF) {
				System.out.println("[P3Visibility.PERF] getVisibleFiles TOTAL: "
						+ (System.currentTimeMillis() - startTime) + "ms"
						+ " file=" + file.getName()
						+ " psiFile=null result=1");
			}
			return result;
		}

		for (int attempt = 0; attempt < CONCURRENT_RETRY_LIMIT; attempt++) {
			VisibleFilesCacheKey cacheKey = buildVisibleFilesCacheKey(file);
			synchronized (visibilityCacheLock) {
				VisibleFilesCacheEntry cached = visibleFilesCache.get(file);
				if (cached != null
						&& cached.key.equals(cacheKey)
						&& cacheKey.equals(buildVisibleFilesCacheKey(file))) {
					P3CompletionPerfLog.recordCache("visibleFiles", "hit");
					if (DEBUG_PERF) {
						System.out.println("[P3Visibility.PERF] getVisibleFiles TOTAL: "
								+ (System.currentTimeMillis() - startTime) + "ms"
								+ " file=" + file.getName()
								+ " visible=" + cached.files.size()
								+ " cacheHit=true");
					}
					return cached.files;
				}
			}

			long computeStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			ComputedVisibility computed = computeVisibleFiles(file);
			List<VirtualFile> visible = Collections.unmodifiableList(computed.files);
			VisibleFilesCacheKey computedKey = buildVisibleFilesCacheKey(file);
			if (!computedKey.equals(cacheKey)) {
				P3CompletionPerfLog.recordCounter("scope.visibility.concurrentRetry");
				continue;
			}
			synchronized (visibilityCacheLock) {
				if (!computedKey.equals(buildVisibleFilesCacheKey(file))) {
					P3CompletionPerfLog.recordCounter("scope.visibility.concurrentRetry");
					continue;
				}
				storeVisibleFiles(file,
						new VisibleFilesCacheEntry(computedKey, visible, computed.dependencies));
			}
			P3CompletionPerfLog.recordCache("visibleFiles", "miss");
			if (DEBUG_PERF) {
				System.out.println("[P3Visibility.PERF] getVisibleFiles cacheCompute: "
						+ (System.currentTimeMillis() - computeStart) + "ms"
						+ " file=" + file.getName()
						+ " visible=" + visible.size());
				System.out.println("[P3Visibility.PERF] getVisibleFiles TOTAL: "
						+ (System.currentTimeMillis() - startTime) + "ms"
						+ " file=" + file.getName()
						+ " visible=" + visible.size()
						+ " cacheHit=false");
			}
			return visible;
		}
		throw new ProcessCanceledException();
	}

	private @NotNull VisibleFilesCacheKey buildVisibleFilesCacheKey(@NotNull VirtualFile file) {
		long totalStart = P3CompletionPerfLog.now();
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		long rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
		VisibleFilesCacheKey result = new VisibleFilesCacheKey(
				rootStamp,
				getVisibilityGeneration(file),
				settings.getDocumentRootPath(),
				settings.getMainAutoPath()
		);
		P3CompletionPerfLog.recordStage("P3Visibility", "stage=buildCacheKey", elapsedSince(totalStart));
		return result;
	}

	private static long elapsedSince(long startMs) {
		return startMs > 0 ? System.currentTimeMillis() - startMs : 0;
	}

	private @NotNull ComputedVisibility computeVisibleFiles(@NotNull VirtualFile file) {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		// Используем LinkedHashSet для сохранения порядка и избежания дубликатов
		Set<VirtualFile> visible = new LinkedHashSet<>();
		Set<VirtualFile> visited = new LinkedHashSet<>();

		// 1. Добавить main_auto (если задан)
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		VirtualFile mainAuto = settings.getMainAuto();
		if (mainAuto != null && mainAuto.isValid()) {
			long mainAutoStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			visible.add(mainAuto);
			// Собрать use из main_auto
			collectUsesRecursive(mainAuto, visible, visited, 0);
			if (DEBUG_PERF) {
				System.out.println("[P3Visibility.PERF] computeVisibleFiles mainAuto: "
						+ (System.currentTimeMillis() - mainAutoStart) + "ms"
						+ " file=" + file.getName()
						+ " mainAuto=" + mainAuto.getName()
						+ " visible=" + visible.size()
						+ " visited=" + visited.size());
			}
		}

		// 2. Добавить auto.p chain
		long autoChainBuildStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		List<VirtualFile> autoChain = autoChainService.buildChain(file);
		if (DEBUG_PERF) {
			System.out.println("[P3Visibility.PERF] computeVisibleFiles buildAutoChain: "
					+ (System.currentTimeMillis() - autoChainBuildStart) + "ms"
					+ " file=" + file.getName()
					+ " autoChain=" + autoChain.size());
		}
		long autoChainCollectStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		for (VirtualFile autoP : autoChain) {
			visible.add(autoP);
			// Собрать use из каждого auto.p
			collectUsesRecursive(autoP, visible, visited, 0);
		}
		if (DEBUG_PERF) {
			System.out.println("[P3Visibility.PERF] computeVisibleFiles collectAutoChainUses: "
					+ (System.currentTimeMillis() - autoChainCollectStart) + "ms"
					+ " file=" + file.getName()
					+ " autoChain=" + autoChain.size()
					+ " visible=" + visible.size()
					+ " visited=" + visited.size());
		}

		// 3. Собрать use из текущего файла
		long currentUseStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		collectUsesRecursive(file, visible, visited, 0);
		if (DEBUG_PERF) {
			System.out.println("[P3Visibility.PERF] computeVisibleFiles collectCurrentUses: "
					+ (System.currentTimeMillis() - currentUseStart) + "ms"
					+ " file=" + file.getName()
					+ " visible=" + visible.size()
					+ " visited=" + visited.size());
		}

		// 4. Добавить сам текущий файл (в конце)
		visible.add(file);

		List<VirtualFile> result = new ArrayList<>(visible);
		if (DEBUG_PERF) {
			System.out.println("[P3Visibility.PERF] computeVisibleFiles TOTAL: "
					+ (System.currentTimeMillis() - startTime) + "ms"
					+ " file=" + file.getName()
					+ " visible=" + result.size()
					+ " visited=" + visited.size());
		}
		return new ComputedVisibility(result, Set.copyOf(visited));
	}

	private void storeVisibleFiles(
			@NotNull VirtualFile rootFile,
			@NotNull VisibleFilesCacheEntry entry
	) {
		synchronized (visibilityCacheLock) {
			VisibleFilesCacheEntry previous = visibleFilesCache.put(rootFile, entry);
			if (previous != null) {
				unregisterDependencies(rootFile, previous.dependencies);
			}
			for (VirtualFile dependency : entry.dependencies) {
				dependencyRoots.computeIfAbsent(dependency, ignored -> ConcurrentHashMap.newKeySet())
						.add(rootFile);
			}
			trimVisibleFilesCacheLocked();
		}
	}

	private void trimVisibleFilesCacheLocked() {
		while (visibleFilesCache.size() > VISIBLE_FILES_CACHE_LIMIT) {
			VirtualFile evictionCandidate = null;
			for (VirtualFile cachedRoot : visibleFilesCache.keySet()) {
				if (!P3ScopeSnapshotCache.getInstance(project).isTracked(cachedRoot)) {
					evictionCandidate = cachedRoot;
					break;
				}
			}
			if (evictionCandidate == null) {
				trimVisibilityGenerationsLocked();
				return;
			}
			VisibleFilesCacheEntry removed = visibleFilesCache.remove(evictionCandidate);
			if (removed != null) unregisterDependencies(evictionCandidate, removed.dependencies);
			visibilityGenerations.remove(evictionCandidate);
		}
		trimVisibilityGenerationsLocked();
	}

	private void trimVisibilityGenerationsLocked() {
		if (visibilityGenerations.size() <= VISIBILITY_GENERATION_LIMIT) return;
		for (VirtualFile generationFile : new ArrayList<>(visibilityGenerations.keySet())) {
			if (visibilityGenerations.size() <= VISIBILITY_GENERATION_LIMIT) return;
			if (visibleFilesCache.containsKey(generationFile)) continue;
			if (P3ScopeSnapshotCache.getInstance(project).isTracked(generationFile)) continue;
			visibilityGenerations.remove(generationFile);
		}
	}

	private void unregisterDependencies(
			@NotNull VirtualFile rootFile,
			@NotNull Set<VirtualFile> dependencies
	) {
		for (VirtualFile dependency : dependencies) {
			Set<VirtualFile> roots = dependencyRoots.get(dependency);
			if (roots == null) continue;
			roots.remove(rootFile);
			if (roots.isEmpty()) {
				dependencyRoots.remove(dependency, roots);
			}
		}
	}

	/**
	 * Инвалидирует изменённый файл и только scope roots, которые реально от него зависели.
	 */
	public void invalidateForFile(@NotNull VirtualFile changedFile) {
		boolean changedFileIsTracked = P3ScopeSnapshotCache.getInstance(project)
				.isTracked(changedFile);
		synchronized (visibilityCacheLock) {
			Set<VirtualFile> affectedRoots = new HashSet<>();
			if (changedFileIsTracked || visibleFilesCache.containsKey(changedFile)) {
				affectedRoots.add(changedFile);
			}
			Set<VirtualFile> dependants = dependencyRoots.get(changedFile);
			if (dependants != null) affectedRoots.addAll(dependants);
			long generation = affectedRoots.isEmpty()
					? 0L
					: visibilityGenerationSequence.incrementAndGet();
			for (VirtualFile rootFile : affectedRoots) {
				VisibleFilesCacheEntry removed = visibleFilesCache.remove(rootFile);
				if (removed != null) {
					unregisterDependencies(rootFile, removed.dependencies);
				}
				visibilityGenerations.computeIfAbsent(rootFile, ignored -> new AtomicLong())
						.set(generation);
			}
			trimVisibilityGenerationsLocked();
		}
	}

	public long getVisibilityGeneration(@NotNull VirtualFile file) {
		long globalGeneration = globalVisibilityGeneration.get();
		AtomicLong generation = visibilityGenerations.get(file);
		return generation != null ? Math.max(globalGeneration, generation.get()) : globalGeneration;
	}

	private void invalidateAllVisibility() {
		synchronized (visibilityCacheLock) {
			globalVisibilityGeneration.set(visibilityGenerationSequence.incrementAndGet());
			visibleFilesCache.clear();
			dependencyRoots.clear();
			pendingVfsStructureFingerprints.keySet().removeIf(file -> !file.isValid());
			trimVisibilityGenerationsLocked();
		}
	}

	private void captureVfsStructureSignatures(
			@NotNull List<? extends VFileEvent> events
	) {
		for (VFileEvent event : events) {
			if (!(event instanceof VFileContentChangeEvent)) continue;
			VirtualFile file = event.getFile();
			if (file == null || !isRelevantParser3FileOrDependency(event.getPath(), file)) continue;
			if (P3ScopeSnapshotCache.getInstance(project).isTracked(file)) continue;
			if (!dependencyRoots.containsKey(file)) continue;
			pendingVfsStructureFingerprints.put(
					file,
					P3ScopeSnapshotCache.computeVisibilityDependencyFingerprint(
							readFileTextSmart(file)));
		}
	}

	private void handleVfsEvents(@NotNull List<? extends VFileEvent> events) {
		boolean topologyChanged = false;
		boolean incrementalTopology = true;
		List<VirtualFile> addedContentFiles = new ArrayList<>();
		List<VirtualFile> removedFiles = new ArrayList<>();
		List<String> removedDirectoryPaths = new ArrayList<>();
		Set<VirtualFile> contentChanges = new HashSet<>();
		for (VFileEvent event : events) {
			VirtualFile file = event.getFile();
			if (event instanceof VFileContentChangeEvent) {
				if (file == null
						|| !isRelevantParser3FileOrDependency(event.getPath(), file)) continue;
				P3ScopeSnapshotCache.StructuralFingerprint previousFingerprint =
						pendingVfsStructureFingerprints.remove(file);
				if (previousFingerprint != null) {
					P3ScopeSnapshotCache.StructuralFingerprint currentFingerprint =
							P3ScopeSnapshotCache.computeVisibilityDependencyFingerprint(
									readFileTextSmart(file));
					if (!previousFingerprint.equals(currentFingerprint)) {
						contentChanges.add(file);
					}
					continue;
				}
				if (P3ScopeSnapshotCache.getInstance(project).isTracked(file)) {
					continue;
				}
			} else if (isRelevantParser3TopologyEvent(event)) {
				topologyChanged = true;
				if (event instanceof VFileCreateEvent
						&& file != null
						&& !file.isDirectory()
						&& isParser3Path(event.getPath(), file)
						&& ProjectFileIndex.getInstance(project).isInContent(file)) {
					addedContentFiles.add(file);
				} else if (event instanceof VFileDeleteEvent && file != null) {
					if (file.isDirectory()) {
						removedDirectoryPaths.add(normalizePath(event.getPath()));
					} else if (isParser3Path(event.getPath(), file)) {
						removedFiles.add(file);
					} else {
						incrementalTopology = false;
					}
				} else {
					incrementalTopology = false;
				}
			}
		}
		if (topologyChanged) {
			publishProjectFileTopologyChange(
					incrementalTopology,
					addedContentFiles,
					removedFiles,
					removedDirectoryPaths);
			pendingVfsStructureFingerprints.clear();
			invalidateAllVisibility();
			return;
		}
		for (VirtualFile file : contentChanges) {
			invalidateForFile(file);
		}
	}

	private void publishProjectFileTopologyChange(
			boolean incrementalTopology,
			@NotNull List<VirtualFile> addedContentFiles,
			@NotNull List<VirtualFile> removedFiles,
			@NotNull List<String> removedDirectoryPaths
	) {
		synchronized (allProjectFilesCacheLock) {
			long previousGeneration = projectFileSetGeneration.get();
			long currentGeneration = projectFileSetGeneration.incrementAndGet();
			if (!incrementalTopology) return;

			long rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
			AllProjectFilesCacheEntry snapshot = allProjectFilesCache;
			if (!snapshot.matches(rootStamp, previousGeneration)) return;

			ArrayList<VirtualFile> updated = new ArrayList<>(snapshot.files);
			updated.removeIf(candidate -> removedFiles.contains(candidate)
					|| removedDirectoryPaths.stream().anyMatch(path ->
							isSameOrAncestor(path, normalizePath(candidate.getPath()))));
			List<VirtualFile> addedBaseFiles = addedContentFiles.stream()
					.filter(this::isUnderProjectBase)
					.filter(file -> !updated.contains(file))
					.sorted(Parser3FileUtils::compareCanonicalProjectFiles)
					.toList();
			List<VirtualFile> addedIndexedFiles = addedContentFiles.stream()
					.filter(file -> !isUnderProjectBase(file))
					.filter(file -> !updated.contains(file))
					.sorted(Parser3FileUtils::compareCanonicalProjectFiles)
					.toList();
			updated.addAll(0, addedBaseFiles);
			int indexedStart = firstIndexedExternalPosition(updated);
			updated.addAll(indexedStart, addedIndexedFiles);
			allProjectFilesCache = new AllProjectFilesCacheEntry(
					rootStamp, currentGeneration, snapshot.dumbMode, List.copyOf(updated));
		}
	}

	private boolean isUnderProjectBase(@NotNull VirtualFile file) {
		String basePath = project.getBasePath();
		return basePath != null
				&& isSameOrAncestor(normalizePath(basePath), normalizePath(file.getPath()));
	}

	private int firstIndexedExternalPosition(@NotNull List<VirtualFile> files) {
		for (int i = 0; i < files.size(); i++) {
			if (!isUnderProjectBase(files.get(i))) return i;
		}
		return files.size();
	}

	private static boolean isParser3Path(
			@NotNull String path,
			@Nullable VirtualFile file
	) {
		if (file != null && Parser3FileUtils.isParser3File(file)) return true;
		String lowerPath = path.toLowerCase(java.util.Locale.ROOT);
		return lowerPath.endsWith(".p") || lowerPath.endsWith(".p3");
	}

	static boolean isRelevantParser3ProjectFile(
			@NotNull Project project,
			@NotNull String path,
			@NotNull VirtualFile file
	) {
		return isParser3Path(path, file) && isRelevantProjectEntry(project, path, file);
	}

	boolean isRelevantParser3FileOrDependency(
			@NotNull String path,
			@NotNull VirtualFile file
	) {
		if (!isParser3Path(path, file)) return false;
		return isRelevantProjectEntry(project, path, file)
				|| dependencyRoots.containsKey(file)
				|| P3ScopeSnapshotCache.getInstance(project).isTracked(file);
	}

	boolean hasDocumentScopeDependency(@NotNull VirtualFile file) {
		if (dependencyRoots.containsKey(file)) return true;
		synchronized (visibilityCacheLock) {
			return visibleFilesCache.containsKey(file);
		}
	}

	static boolean isRelevantParser3TopologyEntry(
			@NotNull Project project,
			@NotNull String path,
			@Nullable VirtualFile file
	) {
		if (!isRelevantProjectEntry(project, path, file)) return false;
		return isParser3Path(path, file) || file != null && file.isDirectory();
	}

	static boolean isRelevantParser3TopologyEvent(
			@NotNull Project project,
			@NotNull VFileEvent event
	) {
		VirtualFile file = event.getFile();
		if (event instanceof VFileCreateEvent && file != null && file.isDirectory()) {
			return false;
		}
		for (String path : topologyEventPaths(event)) {
			if (isRelevantParser3TopologyEntry(project, path, file)) return true;
		}
		return false;
	}

	boolean isRelevantParser3TopologyEvent(@NotNull VFileEvent event) {
		if (isRelevantParser3TopologyEvent(project, event)) return true;
		VirtualFile file = event.getFile();
		if (file == null || !file.isDirectory()) return false;
		List<String> eventPaths = topologyEventPaths(event);
		for (VirtualFile dependency : dependencyRoots.keySet()) {
			String dependencyPath = normalizePath(dependency.getPath());
			for (String eventPath : eventPaths) {
				if (isSameOrAncestor(normalizePath(eventPath), dependencyPath)) return true;
			}
		}
		return false;
	}

	private static @NotNull List<String> topologyEventPaths(@NotNull VFileEvent event) {
		LinkedHashSet<String> paths = new LinkedHashSet<>();
		paths.add(event.getPath());
		VirtualFile file = event.getFile();
		if (file != null) paths.add(file.getPath());
		if (event instanceof VFilePropertyChangeEvent propertyChange
				&& propertyChange.isRename()
				&& file != null
				&& file.getParent() != null) {
			String parentPath = file.getParent().getPath();
			paths.add(parentPath + "/" + propertyChange.getOldValue());
			paths.add(parentPath + "/" + propertyChange.getNewValue());
		}
		return List.copyOf(paths);
	}

	private static boolean isRelevantProjectEntry(
			@NotNull Project project,
			@NotNull String eventPath,
			@Nullable VirtualFile file
	) {
		if (project.isDisposed()) return false;
		if (file != null && file.isValid()
				&& ProjectFileIndex.getInstance(project).isInContent(file)) return true;

		String normalizedEventPath = normalizePath(eventPath);
		String normalizedFilePath = file != null ? normalizePath(file.getPath()) : normalizedEventPath;
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		String mainAutoPath = normalizeConfiguredPath(settings.getMainAutoPath());
		if (mainAutoPath != null
				&& (FileUtil.pathsEqual(mainAutoPath, normalizedEventPath)
				|| FileUtil.pathsEqual(mainAutoPath, normalizedFilePath)
				|| file != null && file.isDirectory()
				&& (isSameOrAncestor(normalizedEventPath, mainAutoPath)
						|| isSameOrAncestor(normalizedFilePath, mainAutoPath)))) {
			return true;
		}
		String documentRootPath = normalizeConfiguredPath(settings.getDocumentRootPath());
		if (documentRootPath != null
				&& (isSameOrAncestor(documentRootPath, normalizedEventPath)
				|| isSameOrAncestor(documentRootPath, normalizedFilePath))) return true;

		String basePath = project.getBasePath();
		if (basePath == null) return false;
		String normalizedBasePath = normalizePath(basePath);
		return isSameOrAncestor(normalizedBasePath, normalizedEventPath)
				|| isSameOrAncestor(normalizedBasePath, normalizedFilePath);
	}

	private static boolean isSameOrAncestor(
			@NotNull String ancestor,
			@NotNull String path
	) {
		return FileUtil.pathsEqual(ancestor, path) || FileUtil.isAncestor(ancestor, path, true);
	}

	private static @NotNull String normalizePath(@NotNull String path) {
		return FileUtil.toSystemIndependentName(path.trim());
	}

	private static @Nullable String normalizeConfiguredPath(@Nullable String path) {
		if (path == null || path.isBlank()) return null;
		String normalized = path.trim();
		if (normalized.contains("://")) {
			normalized = VfsUtilCore.urlToPath(normalized);
		}
		return normalizePath(normalized);
	}

	private static @NotNull String readFileTextSmart(@NotNull VirtualFile file) {
		String text = Parser3FileTextUtils.readTextForEditorOffsets(file);
		return text != null ? text : "";
	}

	private static final class AllProjectFilesCacheEntry {
		private final long rootStamp;
		private final long generation;
		private final boolean dumbMode;
		private final @NotNull List<VirtualFile> files;

		private AllProjectFilesCacheEntry(
				long rootStamp,
				long generation,
				boolean dumbMode,
				@NotNull List<VirtualFile> files
		) {
			this.rootStamp = rootStamp;
			this.generation = generation;
			this.dumbMode = dumbMode;
			this.files = files;
		}

		private boolean matches(long rootStamp, long generation) {
			return this.rootStamp == rootStamp && this.generation == generation;
		}

		private boolean matches(long rootStamp, long generation, boolean dumbMode) {
			return matches(rootStamp, generation) && this.dumbMode == dumbMode;
		}
	}

	private static final class VisibleFilesCacheEntry {
		final @NotNull VisibleFilesCacheKey key;
		final @NotNull List<VirtualFile> files;
		final @NotNull Set<VirtualFile> dependencies;

		private VisibleFilesCacheEntry(
				@NotNull VisibleFilesCacheKey key,
				@NotNull List<VirtualFile> files,
				@NotNull Set<VirtualFile> dependencies
		) {
			this.key = key;
			this.files = files;
			this.dependencies = dependencies;
		}
	}

	private static final class ComputedVisibility {
		final @NotNull List<VirtualFile> files;
		final @NotNull Set<VirtualFile> dependencies;

		private ComputedVisibility(
				@NotNull List<VirtualFile> files,
				@NotNull Set<VirtualFile> dependencies
		) {
			this.files = files;
			this.dependencies = dependencies;
		}
	}

	private static final class VisibleFilesCacheKey {
		final long rootStamp;
		final long visibilityGeneration;
		final @NotNull String documentRootPath;
		final @NotNull String mainAutoPath;

		private VisibleFilesCacheKey(
				long rootStamp,
				long visibilityGeneration,
				@org.jetbrains.annotations.Nullable String documentRootPath,
				@org.jetbrains.annotations.Nullable String mainAutoPath
		) {
			this.rootStamp = rootStamp;
			this.visibilityGeneration = visibilityGeneration;
			this.documentRootPath = documentRootPath != null ? documentRootPath : "";
			this.mainAutoPath = mainAutoPath != null ? mainAutoPath : "";
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof VisibleFilesCacheKey)) return false;
			VisibleFilesCacheKey key = (VisibleFilesCacheKey) other;
			return rootStamp == key.rootStamp
					&& visibilityGeneration == key.visibilityGeneration
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath);
		}

		@Override
		public int hashCode() {
			int result = Long.hashCode(rootStamp);
			result = 31 * result + Long.hashCode(visibilityGeneration);
			result = 31 * result + documentRootPath.hashCode();
			result = 31 * result + mainAutoPath.hashCode();
			return result;
		}
	}

	/**
	 * Возвращает все Parser3 файлы проекта.
	 * Используется в режиме "Все методы".
	 * БЫСТРО - использует FileTypeIndex вместо рекурсивного сканирования.
	 *
	 * @return список всех Parser3 файлов
	 */
	public @NotNull List<VirtualFile> getAllProjectFiles() {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		boolean cacheHit = false;
		List<VirtualFile> result = null;
		for (int attempt = 0; attempt < CONCURRENT_RETRY_LIMIT; attempt++) {
			long rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
			long generation = projectFileSetGeneration.get();
			boolean dumbMode = DumbService.getInstance(project).isDumb();
			AllProjectFilesCacheEntry snapshot = allProjectFilesCache;
			if (snapshot.matches(rootStamp, generation, dumbMode)
					&& isAllProjectFilesSnapshotCurrent(rootStamp, generation)) {
				cacheHit = true;
				result = new ArrayList<>(snapshot.files);
				break;
			}

			synchronized (allProjectFilesCacheLock) {
				rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
				generation = projectFileSetGeneration.get();
				dumbMode = DumbService.getInstance(project).isDumb();
				snapshot = allProjectFilesCache;
				if (snapshot.matches(rootStamp, generation, dumbMode)
						&& isAllProjectFilesSnapshotCurrent(rootStamp, generation)) {
					cacheHit = true;
					result = new ArrayList<>(snapshot.files);
					break;
				}
				allProjectFilesFullBuildCount.incrementAndGet();
				List<VirtualFile> computed = List.copyOf(
						P3IndexMaintenance.getIndexedParser3Files(project));
				if (rootStamp != ProjectRootModificationTracker.getInstance(project).getModificationCount()
						|| generation != projectFileSetGeneration.get()
						|| dumbMode != DumbService.getInstance(project).isDumb()) {
					continue;
				}
				allProjectFilesCache = new AllProjectFilesCacheEntry(
						rootStamp, generation, dumbMode, computed);
				result = new ArrayList<>(computed);
				break;
			}
		}
		if (result == null) throw new ProcessCanceledException();
		if (DEBUG_PERF) {
			System.out.println("[P3Visibility.PERF] getAllProjectFiles: "
					+ (System.currentTimeMillis() - startTime) + "ms"
					+ " files=" + result.size()
					+ " cacheHit=" + cacheHit);
		}
		P3CompletionPerfLog.recordCache("allProjectFiles", cacheHit ? "hit" : "miss");
		return result;
	}

	boolean isAllProjectFilesSnapshotCurrent(long rootStamp, long generation) {
		return rootStamp == ProjectRootModificationTracker.getInstance(project).getModificationCount()
				&& generation == projectFileSetGeneration.get();
	}

	/**
	 * Рекурсивно собирает файлы из use директив.
	 * Использует P3UseFileIndex для быстрого получения USE без парсинга PSI.
	 * Защищает от циклических зависимостей через ограничение глубины и отслеживание visited.
	 */
	private void collectUsesRecursive(
			@NotNull VirtualFile file,
			@NotNull Set<VirtualFile> visible,
			@NotNull Set<VirtualFile> visited,
			int depth
	) {
		long startTime = DEBUG_PERF ? System.currentTimeMillis() : 0;
		if (depth >= MAX_USE_DEPTH) {
			if (DEBUG_PERF) {
				System.out.println("[P3Visibility.PERF] collectUsesRecursive depthLimit file="
						+ file.getName() + " depth=" + depth);
			}
			return; // Слишком глубоко, останавливаем рекурсию
		}

		if (visited.contains(file)) {
			if (DEBUG_PERF) {
				System.out.println("[P3Visibility.PERF] collectUsesRecursive visitedSkip file="
						+ file.getName() + " depth=" + depth);
			}
			return; // Уже посещали, избегаем циклической зависимости
		}

		visited.add(file);

		// Получаем USE пути из индекса в порядке появления в файле.
		long indexStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		List<ru.artlebedev.parser3.index.P3UseFileIndex.UseInfo> uses =
				getUseInfosSmart(file);
		long indexElapsed = DEBUG_PERF ? System.currentTimeMillis() - indexStart : 0;

		// Разрешить и добавить каждый use
		long resolveElapsed = 0;
		for (ru.artlebedev.parser3.index.P3UseFileIndex.UseInfo useInfo : uses) {
			long resolveStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			VirtualFile resolved = useResolver.resolve(useInfo.fullPath, file);
			if (DEBUG_PERF) {
				resolveElapsed += System.currentTimeMillis() - resolveStart;
			}
			if (resolved != null) {
				if (useInfo.main) {
					collectMainOptionAutoChain(resolved, visible, visited, depth + 1);
				}
				if (!visible.contains(resolved)) {
					visible.add(resolved);
					// Рекурсивно собрать use из подключенного файла
					collectUsesRecursive(resolved, visible, visited, depth + 1);
				}
			}
		}
		if (DEBUG_PERF) {
			long elapsed = System.currentTimeMillis() - startTime;
			if (elapsed > 5 || !uses.isEmpty()) {
				System.out.println("[P3Visibility.PERF] collectUsesRecursive: "
						+ elapsed + "ms"
						+ " file=" + file.getName()
						+ " depth=" + depth
						+ " uses=" + uses.size()
						+ " indexTime=" + indexElapsed + "ms"
						+ " resolveTime=" + resolveElapsed + "ms"
						+ " visible=" + visible.size()
						+ " visited=" + visited.size());
			}
		}
	}

	private @NotNull List<ru.artlebedev.parser3.index.P3UseFileIndex.UseInfo> getUseInfosSmart(
			@NotNull VirtualFile file
	) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			P3CompletionPerfLog.recordParsedChars("scopeUnsavedUse", document.getTextLength());
		}
		return ru.artlebedev.parser3.index.P3UseFileIndex.getUseInfosSmart(
				file, project, true);
	}

	private void collectMainOptionAutoChain(
			@NotNull VirtualFile targetFile,
			@NotNull Set<VirtualFile> visible,
			@NotNull Set<VirtualFile> visited,
			int depth
	) {
		if (depth >= MAX_USE_DEPTH) return;

		for (VirtualFile autoP : autoChainService.buildChain(targetFile)) {
			visible.add(autoP);
			collectUsesRecursive(autoP, visible, visited, depth);
		}
	}
}
