package ru.artlebedev.parser3.visibility;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.index.P3MethodFileIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.use.P3UseResolver;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Хранит file-level scope facts отдельно от дешёвых позиционных представлений.
 */
@Service(Service.Level.PROJECT)
public final class P3ScopeSnapshotCache implements Disposable {

	private static final int STABLE_CACHE_LIMIT = 256;
	private static final int CURSOR_CACHE_LIMIT = 1024;
	private static final int STRUCTURE_CACHE_LIMIT = 1024;
	private static final int OFFSET_HISTORY_LIMIT = 256;
	private static final int CONCURRENT_RETRY_LIMIT = 3;
	private static final Pattern CLASS_CALL_PATTERN = Pattern.compile(
			"\\^\\s*(" + Parser3IdentifierUtils.NAME_REGEX + ")\\s*::?\\s*"
					+ Parser3IdentifierUtils.METHOD_NAME_REGEX + "\\s*([\\[\\(\\{])",
			Pattern.MULTILINE);
	private static final Pattern COMPLETE_USE_PATTERN = Pattern.compile(
			"\\^use\\s*\\[\\s*([^\\];]+)(?:;([^\\]]*))?\\]",
			Pattern.CASE_INSENSITIVE);

	private final @NotNull Project project;
	private final @NotNull Object cacheLock = new Object();
	private final @NotNull Map<VirtualFile, FileStructureState> structures =
			new LinkedHashMap<>(128, 0.75f, true);
	private final @NotNull Map<VirtualFile, UseInfosSnapshot> useInfosSnapshots =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<VirtualFile, UseInfosSnapshot> eldest) {
					return size() > STRUCTURE_CACHE_LIMIT;
				}
			};
	private final @NotNull AtomicLong structureGenerationSequence = new AtomicLong();
	private final @NotNull Map<VirtualFile, Long> reverseDependencyGenerations = new LinkedHashMap<>();
	private final @NotNull Map<VirtualFile, Set<VirtualFile>> reverseTargetsByCaller = new LinkedHashMap<>();
	private final @NotNull Map<VirtualFile, Set<VirtualFile>> reverseCallersByTarget = new LinkedHashMap<>();
	private final @NotNull Map<VirtualFile, Integer> documentChangesInProgress = new LinkedHashMap<>();
	private final @NotNull Map<VirtualFile, Long> documentMutationGenerations = new LinkedHashMap<>();
	private final @NotNull LinkedHashMap<StableCacheKey, P3ScopeContext.StableFacts> stableCache =
			new LinkedHashMap<>(64, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<StableCacheKey, P3ScopeContext.StableFacts> eldest) {
					return size() > STABLE_CACHE_LIMIT;
				}
			};
	private final @NotNull LinkedHashMap<CursorCacheKey, P3ScopeContext> cursorCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<CursorCacheKey, P3ScopeContext> eldest) {
					return size() > CURSOR_CACHE_LIMIT;
				}
			};

	public P3ScopeSnapshotCache(@NotNull Project project) {
		this.project = project;
		EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
				new DocumentListener() {
					@Override
					public void beforeDocumentChange(@NotNull DocumentEvent event) {
						handleBeforeDocumentChange(event);
					}

					@Override
					public void documentChanged(@NotNull DocumentEvent event) {
						handleDocumentChange(event);
					}
				},
				this);
		project.getMessageBus().connect(this).subscribe(VirtualFileManager.VFS_CHANGES,
				new BulkFileListener() {
					@Override
					public void after(@NotNull List<? extends VFileEvent> events) {
						handleVfsEvents(events);
					}
				});
	}

	public static @NotNull P3ScopeSnapshotCache getInstance(@NotNull Project project) {
		return project.getService(P3ScopeSnapshotCache.class);
	}

	boolean isTracked(@NotNull VirtualFile file) {
		synchronized (cacheLock) {
			return structures.containsKey(file);
		}
	}

	@Override
	public void dispose() {
		synchronized (cacheLock) {
			structures.clear();
			useInfosSnapshots.clear();
			reverseDependencyGenerations.clear();
			reverseTargetsByCaller.clear();
			reverseCallersByTarget.clear();
			documentChangesInProgress.clear();
			documentMutationGenerations.clear();
			stableCache.clear();
			cursorCache.clear();
		}
		P3ScopeContext.clearProjectCaches(project);
	}

	@NotNull P3ScopeContext getPrototype(@NotNull VirtualFile file, int cursorOffset) {
		long totalStart = P3CompletionPerfLog.now();
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		long visibilityGeneration = visibilityService.getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		StableCacheKey stableKey = buildStableKey(file, structure.generation, visibilityGeneration);
		P3ScopeContext.StableFacts stableFacts;
		synchronized (cacheLock) {
			stableFacts = stableCache.get(stableKey);
		}
		if (stableFacts == null) {
			P3CompletionPerfLog.recordCache("scopeStableFacts", "miss");
			stableFacts = P3ScopeContext.buildStableFacts(project, file, structure.offsetTracker);
			synchronized (cacheLock) {
				P3ScopeContext.StableFacts existing = stableCache.get(stableKey);
				if (existing != null) {
					stableFacts = existing;
				} else {
					stableCache.put(stableKey, stableFacts);
				}
			}
		} else {
			P3CompletionPerfLog.recordCache("scopeStableFacts", "hit");
		}

		int segmentId;
		synchronized (cacheLock) {
			FileStructureState latest = structures.get(file);
			segmentId = (latest != null ? latest : structure).segmentAt(cursorOffset);
		}
		long reverseDependencyGeneration = getReverseDependencyGeneration(file);
		CursorCacheKey cursorKey = new CursorCacheKey(
				stableKey, segmentId, reverseDependencyGeneration);
		P3ScopeContext cached;
		synchronized (cacheLock) {
			cached = cursorCache.get(cursorKey);
		}
		if (cached != null && isCurrentSnapshotKey(file, cursorOffset, stableKey, cursorKey)) {
			P3CompletionPerfLog.recordCache("scopeSnapshot", "hit");
			P3CompletionPerfLog.recordStage("P3ScopeSnapshot", "stage=total",
					elapsedSince(totalStart));
			return cached;
		}
		if (cached != null) {
			P3CompletionPerfLog.recordCounter("scope.snapshot.concurrentRetry");
			return rebuildPrototypeAfterConcurrentInvalidation(file, cursorOffset);
		}

		P3CompletionPerfLog.recordCache("scopeSnapshot", "miss");
		P3ScopeContext computed = P3ScopeContext.createFromStableFacts(
				project, file, cursorOffset, stableFacts);
		if (!computed.isOffsetSnapshotConsistent()
				|| !isCurrentSnapshotKey(file, cursorOffset, stableKey, cursorKey)) {
			P3CompletionPerfLog.recordCounter("scope.snapshot.concurrentRetry");
			return rebuildPrototypeAfterConcurrentInvalidation(file, cursorOffset);
		}
		synchronized (cacheLock) {
			P3ScopeContext existing = cursorCache.get(cursorKey);
			if (existing != null) {
				computed = existing;
			} else {
				cursorCache.put(cursorKey, computed);
			}
		}
		if (!computed.isOffsetSnapshotConsistent()
				|| !isCurrentSnapshotKey(file, cursorOffset, stableKey, cursorKey)) {
			throw new ProcessCanceledException();
		}
		P3CompletionPerfLog.recordStage("P3ScopeSnapshot", "stage=total",
				elapsedSince(totalStart));
		return computed;
	}

	private @NotNull P3ScopeContext rebuildPrototypeAfterConcurrentInvalidation(
			@NotNull VirtualFile file,
			int cursorOffset
	) {
		long visibilityGeneration = P3VisibilityService.getInstance(project)
				.getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		StableCacheKey stableKey = buildStableKey(file, structure.generation, visibilityGeneration);
		P3ScopeContext.StableFacts stableFacts;
		synchronized (cacheLock) {
			stableFacts = stableCache.get(stableKey);
		}
		if (stableFacts == null) {
			stableFacts = P3ScopeContext.buildStableFacts(project, file, structure.offsetTracker);
		}
		int segmentId;
		synchronized (cacheLock) {
			FileStructureState latest = structures.get(file);
			segmentId = (latest != null ? latest : structure).segmentAt(cursorOffset);
		}
		CursorCacheKey cursorKey = new CursorCacheKey(
				stableKey, segmentId, getReverseDependencyGeneration(file));
		P3ScopeContext computed = P3ScopeContext.createFromStableFacts(
				project, file, cursorOffset, stableFacts);
		if (computed.isOffsetSnapshotConsistent()
				&& isCurrentSnapshotKey(file, cursorOffset, stableKey, cursorKey)) {
			synchronized (cacheLock) {
				stableCache.putIfAbsent(stableKey, stableFacts);
				cursorCache.putIfAbsent(cursorKey, computed);
			}
		}
		if (!computed.isOffsetSnapshotConsistent()
				|| !isCurrentSnapshotKey(file, cursorOffset, stableKey, cursorKey)) {
			throw new ProcessCanceledException();
		}
		return computed;
	}

	private boolean isCurrentSnapshotKey(
			@NotNull VirtualFile file,
			int cursorOffset,
			@NotNull StableCacheKey expectedStableKey,
			@NotNull CursorCacheKey expectedCursorKey
	) {
		long visibilityGeneration = P3VisibilityService.getInstance(project)
				.getVisibilityGeneration(file);
		FileStructureState current = ensureStructure(file, visibilityGeneration);
		StableCacheKey currentStableKey = buildStableKey(
				file, current.generation, visibilityGeneration);
		CursorCacheKey currentCursorKey = new CursorCacheKey(
				currentStableKey,
				current.segmentAt(cursorOffset),
				getReverseDependencyGeneration(file));
		return expectedStableKey.equals(currentStableKey)
				&& expectedCursorKey.equals(currentCursorKey);
	}

	public @NotNull GenerationToken getGenerationToken(@NotNull VirtualFile file) {
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		long visibilityGeneration = visibilityService.getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		return new GenerationToken(
				visibilityGeneration,
				structure.generation,
				structure.offsetTracker.getRevision(),
				getReverseDependencyGeneration(file));
	}

	public @NotNull SegmentToken getSegmentToken(
			@NotNull VirtualFile file,
			int cursorOffset
	) {
		P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
		long visibilityGeneration = visibilityService.getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		StableCacheKey stableKey = buildStableKey(
				file, structure.generation, visibilityGeneration);
		return new SegmentToken(
				stableKey,
				structure.segmentAt(cursorOffset),
				getReverseDependencyGeneration(file));
	}

	@NotNull List<ClassMethodCall> getClassMethodCalls(@NotNull VirtualFile file) {
		long visibilityGeneration = P3VisibilityService.getInstance(project).getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		synchronized (cacheLock) {
			if (structures.get(file) != structure || documentChangesInProgress.containsKey(file)) {
				throw new ProcessCanceledException();
			}
			P3CompletionPerfLog.recordCache("scopeClassMethodCalls", "hit");
			if (structure.offsetTracker.getRevision() == 0L) return structure.classMethodCalls;
			List<ClassMethodCall> result = new ArrayList<>(structure.classMethodCalls.size());
			for (ClassMethodCall call : structure.classMethodCalls) {
				result.add(new ClassMethodCall(call.className(), structure.offsetTracker.toCurrentOffset(call.offset(), 0L)));
			}
			return List.copyOf(result);
		}
	}

	record ClassMethodCall(@NotNull String className, int offset) {
	}

	/** Переиспользует готовую структуру или разбирает только USE, без остальных фактов файла. */
	public @NotNull List<P3UseFileIndex.UseInfo> getActiveUseInfos(@NotNull VirtualFile file) {
		long visibilityGeneration = P3VisibilityService.getInstance(project).getVisibilityGeneration(file);
		synchronized (cacheLock) {
			if (documentChangesInProgress.containsKey(file)) throw new ProcessCanceledException();
			FileStructureState structure = structures.get(file);
			if (structure != null && structure.visibilityGeneration == visibilityGeneration) {
				P3CompletionPerfLog.recordCache("scopeUseInfos", "structureHit");
				if (structure.offsetTracker.getRevision() == 0L) return structure.activeUseInfos;
				return structure.activeUseInfos.stream().map(info -> new P3UseFileIndex.UseInfo(
						info.fullPath, structure.offsetTracker.toCurrentOffset(info.offset, 0L),
						info.inComment, info.replace, info.main)).toList();
			}
			UseInfosSnapshot cached = useInfosSnapshots.get(file);
			if (cached != null && cached.isCurrent(file)) {
				P3CompletionPerfLog.recordCache("scopeUseInfos", "hit");
				return cached.infos;
			}
		}
		FileContentSnapshot content = captureFileContent(file);
		List<P3UseFileIndex.UseInfo> infos = List.copyOf(P3UseFileIndex.parseUseInfosFromText(content.text, true));
		P3CompletionPerfLog.recordParsedChars("scopeUseInfos", content.text.length());
		synchronized (cacheLock) {
			if (documentChangesInProgress.containsKey(file) || !content.isCurrent(file)) {
				throw new ProcessCanceledException();
			}
			useInfosSnapshots.put(file, new UseInfosSnapshot(
					content.fromDocument, content.documentStamp, content.fileStamp, infos));
		}
		P3CompletionPerfLog.recordCache("scopeUseInfos", "miss");
		return infos;
	}

	private record UseInfosSnapshot(boolean fromDocument, long documentStamp, long fileStamp,
			@NotNull List<P3UseFileIndex.UseInfo> infos) {
		private boolean isCurrent(@NotNull VirtualFile file) {
			return isFileContentCurrent(file, fromDocument, documentStamp, fileStamp);
		}
	}

	public @NotNull Set<String> getTopLevelMethodNames(@NotNull VirtualFile file) {
		long visibilityGeneration = P3VisibilityService.getInstance(project).getVisibilityGeneration(file);
		FileStructureState structure = ensureStructure(file, visibilityGeneration);
		synchronized (cacheLock) {
			if (structures.get(file) != structure || documentChangesInProgress.containsKey(file)) {
				throw new ProcessCanceledException();
			}
			return structure.topLevelMethodNames;
		}
	}

	public static final class GenerationToken {
		private final long visibilityGeneration;
		private final long structureGeneration;
		private final long offsetRevision;
		private final long reverseDependencyGeneration;

		private GenerationToken(
				long visibilityGeneration,
				long structureGeneration,
				long offsetRevision,
				long reverseDependencyGeneration
		) {
			this.visibilityGeneration = visibilityGeneration;
			this.structureGeneration = structureGeneration;
			this.offsetRevision = offsetRevision;
			this.reverseDependencyGeneration = reverseDependencyGeneration;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof GenerationToken token)) return false;
			return visibilityGeneration == token.visibilityGeneration
					&& structureGeneration == token.structureGeneration
					&& offsetRevision == token.offsetRevision
					&& reverseDependencyGeneration == token.reverseDependencyGeneration;
		}

		@Override
		public int hashCode() {
			return Objects.hash(
					visibilityGeneration,
					structureGeneration,
					offsetRevision,
					reverseDependencyGeneration);
		}
	}

	public static final class SegmentToken {
		private final @NotNull StableCacheKey stableKey;
		private final int segmentId;
		private final long reverseDependencyGeneration;

		private SegmentToken(
				@NotNull StableCacheKey stableKey,
				int segmentId,
				long reverseDependencyGeneration
		) {
			this.stableKey = stableKey;
			this.segmentId = segmentId;
			this.reverseDependencyGeneration = reverseDependencyGeneration;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof SegmentToken token)) return false;
			return segmentId == token.segmentId
					&& reverseDependencyGeneration == token.reverseDependencyGeneration
					&& stableKey.equals(token.stableKey);
		}

		@Override
		public int hashCode() {
			int result = 31 * stableKey.hashCode() + segmentId;
			return 31 * result + Long.hashCode(reverseDependencyGeneration);
		}
	}

	void registerReverseDependencies(
			@NotNull VirtualFile targetFile,
			@NotNull Set<VirtualFile> callerFiles
	) {
		synchronized (cacheLock) {
			if (!structures.containsKey(targetFile)) return;
			Set<VirtualFile> previousCallers = reverseCallersByTarget.put(
					targetFile, Set.copyOf(callerFiles));
			if (previousCallers != null) {
				for (VirtualFile callerFile : previousCallers) {
					Set<VirtualFile> targets = reverseTargetsByCaller.get(callerFile);
					if (targets == null) continue;
					targets.remove(targetFile);
					if (targets.isEmpty()) reverseTargetsByCaller.remove(callerFile);
				}
			}
			for (VirtualFile callerFile : callerFiles) {
				reverseTargetsByCaller.computeIfAbsent(callerFile, ignored -> new java.util.HashSet<>())
						.add(targetFile);
			}
		}
	}

	private long getReverseDependencyGeneration(@NotNull VirtualFile file) {
		synchronized (cacheLock) {
			return reverseDependencyGenerations.getOrDefault(file, 0L);
		}
	}

	private void invalidateReverseDependants(@NotNull VirtualFile callerFile) {
		synchronized (cacheLock) {
			incrementReverseDependantsLocked(callerFile);
		}
	}

	private void incrementReverseDependantsLocked(@NotNull VirtualFile callerFile) {
		Set<VirtualFile> targets = reverseTargetsByCaller.get(callerFile);
		if (targets == null) return;
		for (VirtualFile targetFile : targets) {
			incrementReverseDependencyGenerationLocked(targetFile);
		}
	}

	private void incrementReverseDependencyGenerationLocked(@NotNull VirtualFile file) {
		if (!structures.containsKey(file)) return;
		reverseDependencyGenerations.merge(file, 1L, Long::sum);
	}

	private @NotNull StableCacheKey buildStableKey(
			@NotNull VirtualFile file,
			long structureGeneration,
			long visibilityGeneration
	) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new StableCacheKey(
				file,
				structureGeneration,
				visibilityGeneration,
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				settings.getMethodCompletionMode().name());
	}

	private @NotNull FileStructureState ensureStructure(
			@NotNull VirtualFile file,
			long visibilityGeneration
	) {
		for (int attempt = 0; attempt < CONCURRENT_RETRY_LIMIT; attempt++) {
			long mutationGeneration;
			synchronized (cacheLock) {
				FileStructureState cached = structures.get(file);
				if (!documentChangesInProgress.containsKey(file)
						&& cached != null
						&& cached.visibilityGeneration == visibilityGeneration) {
					return cached;
				}
				if (documentChangesInProgress.containsKey(file)) {
					P3CompletionPerfLog.recordCounter("scope.structure.documentChangeRetry");
					continue;
				}
				mutationGeneration = documentMutationGenerationLocked(file);
			}

			FileContentSnapshot content = captureFileContent(file);
			P3CompletionPerfLog.recordParsedChars("scopeStructure", content.text.length());
			FileStructureState computed = FileStructureState.parse(
					content.text, nextStructureGeneration(), visibilityGeneration, true);
			synchronized (cacheLock) {
				FileStructureState existing = structures.get(file);
				if (!documentChangesInProgress.containsKey(file)
						&& existing != null
						&& existing.visibilityGeneration == visibilityGeneration) {
					return existing;
				}
				if (documentChangesInProgress.containsKey(file)
						|| documentMutationGenerationLocked(file) != mutationGeneration
						|| !content.isCurrent(file)
						|| P3VisibilityService.getInstance(project).getVisibilityGeneration(file)
						!= visibilityGeneration) {
					P3CompletionPerfLog.recordCounter("scope.structure.concurrentRetry");
					continue;
				}
				storeStructureLocked(file, computed);
				return computed;
			}
		}
		throw new ProcessCanceledException();
	}

	private void handleBeforeDocumentChange(@NotNull DocumentEvent event) {
		VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
		if (file == null || !shouldTrackDocumentChange(file)) return;
		synchronized (cacheLock) {
			documentChangesInProgress.merge(file, 1, Integer::sum);
			documentMutationGenerations.merge(file, 1L, Long::sum);
		}
	}

	private boolean shouldTrackDocumentChange(@NotNull VirtualFile file) {
		synchronized (cacheLock) {
			if (structures.containsKey(file) || reverseTargetsByCaller.containsKey(file)) {
				return true;
			}
		}
		if (!Parser3FileUtils.isParser3File(file)) return false;
		return P3VisibilityService.getInstance(project).hasDocumentScopeDependency(file);
	}

	private void handleDocumentChange(@NotNull DocumentEvent event) {
		VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
		if (file == null) return;
		synchronized (cacheLock) {
			if (!documentChangesInProgress.containsKey(file)) return;
		}
		try {
			processDocumentChange(file, event);
		} finally {
			finishDocumentChange(file);
		}
	}

	private void processDocumentChange(
			@NotNull VirtualFile file,
			@NotNull DocumentEvent event
	) {
		boolean structuralChange;
		Set<String> affectedUsePaths;
		synchronized (cacheLock) {
			FileStructureState state = structures.get(file);
			if (state == null) {
				structuralChange = FileStructureState.isUntrackedStructuralChange(event);
				UseInfosSnapshot useSnapshot = useInfosSnapshots.get(file);
				if (!structuralChange && useSnapshot != null && !useSnapshot.infos.isEmpty()) {
					List<P3UseFileIndex.UseInfo> currentUses = P3UseFileIndex.parseUseInfosFromText(
							event.getDocument().getText(), true);
					structuralChange = !sameUseStructure(useSnapshot.infos, currentUses);
				}
				affectedUsePaths = structuralChange
						? FileStructureState.changedUsePaths(event)
						: Set.of();
			} else {
				structuralChange = state.isStructuralChange(event);
				if (structuralChange) {
					java.util.HashSet<String> paths = new java.util.HashSet<>(state.usePaths);
					paths.addAll(FileStructureState.changedUsePaths(event));
					affectedUsePaths = Set.copyOf(paths);
					incrementReverseDependantsLocked(file);
					removeFileStateLocked(file);
				} else {
					state.offsetTracker.recordEdit(
							event.getOffset(), event.getOldLength(), event.getNewLength());
					P3CompletionPerfLog.recordCounter("scope.structure.offsetTrack");
					if (state.offsetTracker.getEditCount() >= OFFSET_HISTORY_LIMIT) {
						rebaseStructureLocked(file, state);
						P3CompletionPerfLog.recordCounter("scope.structure.offsetRebase");
					}
					affectedUsePaths = Set.of();
				}
			}
		}

		if (structuralChange) {
			P3VisibilityService.getInstance(project).invalidateForFile(file);
			P3CompletionPerfLog.recordCounter("scope.structure.structuralInvalidation");
			P3CompletionPerfLog.recordCounter("scope.structure.dependencyInvalidation");
			invalidateReverseTargetsForUsePaths(file, affectedUsePaths);
			invalidateReverseDependants(file);
		} else {
			invalidateReverseDependants(file);
		}
	}

	private void finishDocumentChange(@NotNull VirtualFile file) {
		synchronized (cacheLock) {
			Integer depth = documentChangesInProgress.get(file);
			if (depth == null || depth <= 1) {
				documentChangesInProgress.remove(file);
				if (!structures.containsKey(file)) {
					documentMutationGenerations.remove(file);
				}
			} else {
				documentChangesInProgress.put(file, depth - 1);
			}
		}
	}

	private long documentMutationGenerationLocked(@NotNull VirtualFile file) {
		return documentMutationGenerations.getOrDefault(file, 0L);
	}

	private static boolean sameUseStructure(
			@NotNull List<P3UseFileIndex.UseInfo> before, @NotNull List<P3UseFileIndex.UseInfo> after
	) {
		if (before.size() != after.size()) return false;
		for (int i = 0; i < before.size(); i++) {
			P3UseFileIndex.UseInfo first = before.get(i);
			P3UseFileIndex.UseInfo second = after.get(i);
			if (!first.fullPath.equals(second.fullPath) || first.main != second.main || first.replace != second.replace) return false;
		}
		return true;
	}

	private void handleVfsEvents(@NotNull List<? extends VFileEvent> events) {
		boolean topologyChanged = false;
		for (VFileEvent event : events) {
			VirtualFile file = event.getFile();
			if (!(event instanceof VFileContentChangeEvent)) {
				if (P3VisibilityService.getInstance(project)
						.isRelevantParser3TopologyEvent(event)) topologyChanged = true;
				continue;
			}
			if (file == null || !isTracked(file) && !P3VisibilityService.getInstance(project)
					.isRelevantParser3FileOrDependency(event.getPath(), file)) continue;
			invalidateReverseDependants(file);

			boolean semanticChange;
			boolean dependencyChange;
			Set<String> affectedUsePaths;
			FileStructureState previous;
			long mutationGeneration;
			synchronized (cacheLock) {
				if (documentChangesInProgress.containsKey(file)) continue;
				previous = structures.get(file);
				if (previous == null && reverseCallersByTarget.isEmpty()) continue;
				mutationGeneration = documentMutationGenerationLocked(file);
			}
			P3VisibilityService visibilityService = P3VisibilityService.getInstance(project);
			long visibilityGeneration = visibilityService.getVisibilityGeneration(file);
			FileContentSnapshot content = captureFileContent(file);
			FileStructureState current = FileStructureState.parse(
					content.text,
					nextStructureGeneration(),
					visibilityGeneration,
					false);
			synchronized (cacheLock) {
				if (structures.get(file) != previous
						|| documentChangesInProgress.containsKey(file)
						|| documentMutationGenerationLocked(file) != mutationGeneration
						|| !content.isCurrent(file)
						|| visibilityService.getVisibilityGeneration(file) != visibilityGeneration) {
					P3CompletionPerfLog.recordCounter("scope.structure.vfsConcurrentDiscard");
					continue;
				}
				semanticChange = previous != null
						&& !previous.semanticFingerprint.equals(current.semanticFingerprint);
				dependencyChange = previous != null
						&& !previous.dependencyFingerprint.equals(current.dependencyFingerprint);
				if (previous == null || !previous.useFingerprint.equals(current.useFingerprint)) {
					java.util.HashSet<String> paths = new java.util.HashSet<>(current.usePaths);
					if (previous != null) paths.addAll(previous.usePaths);
					affectedUsePaths = Set.copyOf(paths);
				} else {
					affectedUsePaths = Set.of();
				}
				if (previous == null) {
					storeStructureLocked(file, current);
				} else if (semanticChange || !previous.hasSameCurrentStructure(current)) {
					storeStructureLocked(file, current);
				} else {
					previous.visibilityGeneration = current.visibilityGeneration;
				}
			}
			if (dependencyChange) {
				visibilityService.invalidateForFile(file);
			}
			if (semanticChange) {
				P3CompletionPerfLog.recordCounter("scope.structure.vfsSemanticInvalidation");
			} else {
				P3CompletionPerfLog.recordCounter("scope.structure.vfsRefresh");
			}
			invalidateReverseTargetsForUsePaths(file, affectedUsePaths);
		}
		if (topologyChanged) {
			synchronized (cacheLock) {
				reverseDependencyGenerations.clear();
				reverseTargetsByCaller.clear();
				reverseCallersByTarget.clear();
				List<VirtualFile> invalidFiles = structures.keySet().stream()
						.filter(file -> !file.isValid())
						.toList();
				for (VirtualFile invalidFile : invalidFiles) removeFileStateLocked(invalidFile);
			}
		}
	}

	private void invalidateReverseTargetsForUsePaths(
			@NotNull VirtualFile callerFile,
			@NotNull Set<String> usePaths
	) {
		if (usePaths.isEmpty()) return;
		P3CompletionPerfLog.recordCounter("scope.reverseInvalidation.calls");
		P3CompletionPerfLog.recordCounter("scope.reverseInvalidation.usePaths", usePaths.size());
		P3UseResolver resolver = P3UseResolver.getInstance(project);
		LinkedHashSet<VirtualFile> targets = new LinkedHashSet<>();
		for (String usePath : usePaths) {
			VirtualFile target = resolver.resolve(usePath, callerFile);
			if (target == null || !target.isValid()) continue;
			targets.add(target);
		}
		synchronized (cacheLock) {
			LinkedHashSet<VirtualFile> affectedTargets = new LinkedHashSet<>(targets);
			for (VirtualFile target : targets) {
				Set<VirtualFile> reverseDependants = reverseTargetsByCaller.get(target);
				if (reverseDependants != null) affectedTargets.addAll(reverseDependants);
			}
			P3CompletionPerfLog.recordCounter(
					"scope.reverseInvalidation.targets", affectedTargets.size());
			for (VirtualFile target : affectedTargets) {
				incrementReverseDependencyGenerationLocked(target);
			}
		}
	}

	static @NotNull StructuralFingerprint computeVisibilityDependencyFingerprint(
			@NotNull String text
	) {
		return FileStructureState.parse(text, 0L, 0L, true).dependencyFingerprint;
	}

	private long nextStructureGeneration() {
		return structureGenerationSequence.incrementAndGet();
	}

	private void rebaseStructureLocked(
			@NotNull VirtualFile file,
			@NotNull FileStructureState state
	) {
		if (structures.get(file) != state) return;
		FileStructureState rebased = state.rebased(nextStructureGeneration());
		List<Map.Entry<StableCacheKey, P3ScopeContext.StableFacts>> stableEntries =
				stableCache.entrySet().stream()
						.filter(entry -> entry.getKey().file.equals(file)
								&& entry.getKey().structureGeneration == state.generation)
						.map(entry -> Map.entry(entry.getKey(), entry.getValue()))
						.toList();
		stableCache.entrySet().removeIf(entry -> entry.getKey().file.equals(file));
		cursorCache.entrySet().removeIf(entry -> entry.getKey().stableKey.file.equals(file));
		structures.put(file, rebased);
		for (Map.Entry<StableCacheKey, P3ScopeContext.StableFacts> entry : stableEntries) {
			stableCache.put(
					entry.getKey().withStructureGeneration(rebased.generation),
					entry.getValue().rebased(rebased.offsetTracker));
		}
	}

	private void storeStructureLocked(
			@NotNull VirtualFile file,
			@NotNull FileStructureState state
	) {
		structures.put(file, state);
		if (structures.size() <= STRUCTURE_CACHE_LIMIT) return;
		VirtualFile eldest = structures.keySet().iterator().next();
		if (eldest.equals(file) && structures.size() > 1) {
			java.util.Iterator<VirtualFile> iterator = structures.keySet().iterator();
			iterator.next();
			eldest = iterator.next();
		}
		removeFileStateLocked(eldest);
	}

	private void removeFileStateLocked(@NotNull VirtualFile file) {
		structures.remove(file);
		stableCache.entrySet().removeIf(entry -> entry.getKey().file.equals(file));
		cursorCache.entrySet().removeIf(entry -> entry.getKey().stableKey.file.equals(file));
		reverseDependencyGenerations.remove(file);
		if (!documentChangesInProgress.containsKey(file)) {
			documentMutationGenerations.remove(file);
		}
		Set<VirtualFile> callers = reverseCallersByTarget.remove(file);
		if (callers != null) {
			for (VirtualFile caller : callers) {
				Set<VirtualFile> targets = reverseTargetsByCaller.get(caller);
				if (targets == null) continue;
				targets.remove(file);
				if (targets.isEmpty()) reverseTargetsByCaller.remove(caller);
			}
		}
		Set<VirtualFile> targets = reverseTargetsByCaller.remove(file);
		if (targets != null) {
			for (VirtualFile target : targets) {
				Set<VirtualFile> targetCallers = reverseCallersByTarget.get(target);
				if (targetCallers == null) continue;
				java.util.HashSet<VirtualFile> updated = new java.util.HashSet<>(targetCallers);
				updated.remove(file);
				reverseCallersByTarget.put(target, Set.copyOf(updated));
			}
		}
	}

	private static long elapsedSince(long startMs) {
		return startMs > 0 ? System.currentTimeMillis() - startMs : 0L;
	}

	private static @NotNull String readFileTextSmart(@NotNull VirtualFile file) {
		String text = Parser3FileTextUtils.readTextForEditorOffsets(file);
		return text != null ? text : "";
	}

	private static @NotNull FileContentSnapshot captureFileContent(@NotNull VirtualFile file) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		for (int attempt = 0; attempt < CONCURRENT_RETRY_LIMIT; attempt++) {
			Document document = documentManager.getCachedDocument(file);
			if (document != null && documentManager.isDocumentUnsaved(document)) {
				long documentStamp = document.getModificationStamp();
				long fileStamp = file.getModificationStamp();
				String text = document.getText();
				if (document == documentManager.getCachedDocument(file)
						&& documentManager.isDocumentUnsaved(document)
						&& document.getModificationStamp() == documentStamp
						&& file.getModificationStamp() == fileStamp) {
					return new FileContentSnapshot(text, true, documentStamp, fileStamp);
				}
				continue;
			}

			long fileStamp = file.getModificationStamp();
			String text = Parser3FileTextUtils.readStoredTextForEditorOffsets(file);
			if (text == null) text = "";
			Document currentDocument = documentManager.getCachedDocument(file);
			if (file.getModificationStamp() == fileStamp
					&& (currentDocument == null || !documentManager.isDocumentUnsaved(currentDocument))) {
				return new FileContentSnapshot(text, false, -1L, fileStamp);
			}
		}
		throw new ProcessCanceledException();
	}

	private static final class FileContentSnapshot {
		private final @NotNull String text;
		private final boolean fromDocument;
		private final long documentStamp;
		private final long fileStamp;

		private FileContentSnapshot(
				@NotNull String text,
				boolean fromDocument,
				long documentStamp,
				long fileStamp
		) {
			this.text = text;
			this.fromDocument = fromDocument;
			this.documentStamp = documentStamp;
			this.fileStamp = fileStamp;
		}

		private boolean isCurrent(@NotNull VirtualFile file) {
			return isFileContentCurrent(file, fromDocument, documentStamp, fileStamp);
		}
	}

	private static boolean isFileContentCurrent(
			@NotNull VirtualFile file, boolean fromDocument, long documentStamp, long fileStamp
	) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		if (fromDocument) {
			return document != null
					&& documentManager.isDocumentUnsaved(document)
					&& document.getModificationStamp() == documentStamp
					&& file.getModificationStamp() == fileStamp;
		}
		return file.getModificationStamp() == fileStamp
				&& (document == null || !documentManager.isDocumentUnsaved(document));
	}

	static final class StructuralFingerprint {
		private final @NotNull List<StructuralFact> facts;

		private StructuralFingerprint(@NotNull List<StructuralFact> facts) {
			this.facts = List.copyOf(facts);
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof StructuralFingerprint fingerprint)) return false;
			return facts.equals(fingerprint.facts);
		}

		@Override
		public int hashCode() {
			return facts.hashCode();
		}
	}

	private record StructuralFact(
			@NotNull String kind,
			@NotNull String value,
			int flags
	) {
	}

	private static final class FileStructureState {
		private long generation;
		private long visibilityGeneration;
		private final @NotNull StructuralFingerprint semanticFingerprint;
		private final @NotNull StructuralFingerprint dependencyFingerprint;
		private final @NotNull StructuralFingerprint useFingerprint;
		private final @NotNull Set<String> usePaths;
		private final @NotNull List<P3UseFileIndex.UseInfo> activeUseInfos;
		private final @NotNull Set<String> topLevelMethodNames;
		private final @NotNull List<ClassMethodCall> classMethodCalls;
		private int @NotNull [] boundaries;
		private int @NotNull [][] structuralRanges;
		private final int @NotNull [] structuralRangePrefixMaxEnds;
		private final @NotNull P3ScopeOffsetTracker offsetTracker;

		private FileStructureState(
				long generation,
				long visibilityGeneration,
				@NotNull StructuralFingerprint semanticFingerprint,
				@NotNull StructuralFingerprint dependencyFingerprint,
				@NotNull StructuralFingerprint useFingerprint,
				@NotNull Set<String> usePaths,
				@NotNull List<P3UseFileIndex.UseInfo> activeUseInfos,
				@NotNull Set<String> topLevelMethodNames,
				@NotNull List<ClassMethodCall> classMethodCalls,
				int @NotNull [] boundaries,
				int @NotNull [][] structuralRanges
		) {
			this.generation = generation;
			this.visibilityGeneration = visibilityGeneration;
			this.semanticFingerprint = semanticFingerprint;
			this.dependencyFingerprint = dependencyFingerprint;
			this.useFingerprint = useFingerprint;
			this.usePaths = usePaths;
			this.activeUseInfos = activeUseInfos;
			this.topLevelMethodNames = topLevelMethodNames;
			this.classMethodCalls = classMethodCalls;
			this.boundaries = boundaries;
			this.structuralRanges = structuralRanges;
			this.structuralRangePrefixMaxEnds = buildStructuralRangePrefixMaxEnds(structuralRanges);
			this.offsetTracker = new P3ScopeOffsetTracker();
		}

		private static int @NotNull [] buildStructuralRangePrefixMaxEnds(
				int @NotNull [][] structuralRanges
		) {
			int[] result = new int[structuralRanges.length];
			int maxEnd = Integer.MIN_VALUE;
			for (int i = 0; i < structuralRanges.length; i++) {
				maxEnd = Math.max(maxEnd, structuralRanges[i][1]);
				result[i] = maxEnd;
			}
			return result;
		}

		private static @NotNull FileStructureState parse(
				@NotNull String text,
				long generation,
				long visibilityGeneration,
				boolean cancellable
		) {
			TreeSet<Integer> boundaries = new TreeSet<>();
			List<int[]> ranges = new ArrayList<>();
			List<StructuralFact> semanticFacts = new ArrayList<>();
			List<StructuralFact> dependencyFacts = new ArrayList<>();
			List<StructuralFact> useFacts = new ArrayList<>();
			LinkedHashSet<String> usePaths = new LinkedHashSet<>();
			List<P3UseFileIndex.UseInfo> activeUseInfos = new ArrayList<>();
			List<ClassMethodCall> classMethodCalls = new ArrayList<>();
			Set<String> topLevelMethodNames = P3MethodFileIndex.collectTopLevelMethodNames(text);
			for (String methodName : topLevelMethodNames) {
				StructuralFact fact = new StructuralFact("main-method", methodName, 0);
				semanticFacts.add(fact);
				dependencyFacts.add(fact);
			}
			Parser3ClassUtils.CommentOffsetIndex commentOffsets = Parser3ClassUtils.buildCommentOffsetIndex(text);
			boundaries.add(0);

			int useIndex = 0;
			for (P3UseFileIndex.UseInfo info : P3UseFileIndex.parseUseInfosFromText(text, false)) {
				if (cancellable && (useIndex++ & 127) == 0) ProgressManager.checkCanceled();
				if (!info.inComment) {
					activeUseInfos.add(info);
					boundaries.add(Math.min(text.length(), info.offset + 1));
					addLineRange(text, info.offset, ranges);
					usePaths.add(info.fullPath);
					int flags = (info.replace ? 1 : 0) | (info.main ? 2 : 0);
					StructuralFact fact = new StructuralFact("use", info.fullPath, flags);
					useFacts.add(fact);
					semanticFacts.add(fact);
					dependencyFacts.add(fact);
				}
			}
			Matcher completeUseMatcher = COMPLETE_USE_PATTERN.matcher(text);
			while (completeUseMatcher.find()) {
				if (commentOffsets.contains(completeUseMatcher.start())) continue;
				boundaries.add(Math.min(text.length(), completeUseMatcher.start() + 1));
				ranges.add(new int[]{completeUseMatcher.start(), completeUseMatcher.end()});
			}

			int lineStart = 0;
			int lineIndex = 0;
			boolean inUseBlock = false;
			boolean inOptionsBlock = false;
			boolean expectClassValue = false;
			while (lineStart < text.length()) {
				if (cancellable && (lineIndex++ & 255) == 0) ProgressManager.checkCanceled();
				int lineEnd = findLineEnd(text, lineStart);
				int nonWhitespace = lineStart;
				while (nonWhitespace < lineEnd
						&& (text.charAt(nonWhitespace) == ' ' || text.charAt(nonWhitespace) == '\t')) {
					nonWhitespace++;
				}
				String currentLine = text.substring(lineStart, lineEnd);
				String trimmedLine = currentLine.trim();
				if (nonWhitespace < lineEnd && text.charAt(nonWhitespace) == '@') {
					boundaries.add(nonWhitespace);
					ranges.add(new int[]{lineStart, lineEnd});
					String directiveKind = scopeDirectiveKind(trimmedLine);
					if (!directiveKind.isEmpty()) {
						StructuralFact fact = new StructuralFact(
								"directive:" + directiveKind, trimmedLine, 0);
						semanticFacts.add(fact);
						dependencyFacts.add(fact);
					} else {
						semanticFacts.add(new StructuralFact(
								"method-boundary", trimmedLine, 0));
					}
					inUseBlock = isUseDirective(trimmedLine);
					inOptionsBlock = directiveKind.equals("OPTIONS");
					expectClassValue = isClassValueDirective(trimmedLine);
				} else {
					if (inUseBlock) {
						ranges.add(new int[]{lineStart, lineEnd});
					}
					if (inOptionsBlock) {
						ranges.add(new int[]{lineStart, lineEnd});
						if (!trimmedLine.isEmpty()) {
							StructuralFact fact = new StructuralFact(
									"options-value", trimmedLine, 0);
							semanticFacts.add(fact);
							dependencyFacts.add(fact);
						}
					}
					if (expectClassValue && !trimmedLine.isEmpty()) {
						ranges.add(new int[]{lineStart, lineEnd});
						StructuralFact fact = new StructuralFact(
								"class-value", trimmedLine, 0);
						semanticFacts.add(fact);
						dependencyFacts.add(fact);
						expectClassValue = false;
					}
				}
				int localClassPathOffset = currentLine.indexOf("CLASS_PATH");
				int classPathOffset = localClassPathOffset >= 0 ? lineStart + localClassPathOffset : -1;
				if (classPathOffset >= 0
						&& classPathOffset < lineEnd
						&& !commentOffsets.contains(classPathOffset)) {
					boundaries.add(nonWhitespace);
					ranges.add(new int[]{lineStart, lineEnd});
					StructuralFact fact = new StructuralFact(
							"class-path", text.substring(lineStart, lineEnd).trim(), 0);
					semanticFacts.add(fact);
					dependencyFacts.add(fact);
				}
				lineStart = skipLineBreak(text, lineEnd);
			}

			Matcher classCallMatcher = CLASS_CALL_PATTERN.matcher(text);
			int classCallIndex = 0;
			while (classCallMatcher.find()) {
				if (cancellable && (classCallIndex++ & 127) == 0) ProgressManager.checkCanceled();
				if (commentOffsets.contains(classCallMatcher.start())) continue;
				classMethodCalls.add(new ClassMethodCall(classCallMatcher.group(1), classCallMatcher.start()));
				boundaries.add(classCallMatcher.start());
				boundaries.add(classCallMatcher.end());
				ranges.add(new int[]{classCallMatcher.start(), classCallMatcher.end()});
				StructuralFact fact = new StructuralFact(
						"class-call", classCallMatcher.group(), 0);
				semanticFacts.add(fact);
				dependencyFacts.add(fact);
			}

			int[] boundaryArray = boundaries.stream().mapToInt(Integer::intValue).toArray();
			int[][] rangeArray = ranges.toArray(int[][]::new);
			Arrays.sort(rangeArray, java.util.Comparator.comparingInt(range -> range[0]));
			return new FileStructureState(
					generation,
					visibilityGeneration,
					new StructuralFingerprint(semanticFacts),
					new StructuralFingerprint(dependencyFacts),
					new StructuralFingerprint(useFacts),
					Set.copyOf(usePaths),
					List.copyOf(activeUseInfos),
					topLevelMethodNames,
					List.copyOf(classMethodCalls),
					boundaryArray,
					rangeArray);
		}

		private @NotNull FileStructureState rebased(long generation) {
			P3ScopeOffsetTracker.RebasedOffsets rebased =
					offsetTracker.rebaseOffsets(boundaries, structuralRanges);
			return new FileStructureState(
					generation,
					visibilityGeneration,
					semanticFingerprint,
					dependencyFingerprint,
					useFingerprint,
					usePaths,
					activeUseInfos.stream().map(info -> new P3UseFileIndex.UseInfo(info.fullPath,
							offsetTracker.toCurrentOffset(info.offset, 0L), info.inComment, info.replace, info.main)).toList(),
					topLevelMethodNames,
					classMethodCalls.stream().map(call -> new ClassMethodCall(
							call.className(), offsetTracker.toCurrentOffset(call.offset(), 0L))).toList(),
					rebased.offsets,
					rebased.ranges);
		}

		private boolean hasSameCurrentStructure(@NotNull FileStructureState other) {
			if (boundaries.length != other.boundaries.length
					|| structuralRanges.length != other.structuralRanges.length) {
				return false;
			}
			for (int i = 0; i < boundaries.length; i++) {
				if (offsetTracker.toCurrentOffset(boundaries[i], 0L) != other.boundaries[i]) {
					return false;
				}
			}
			for (int i = 0; i < structuralRanges.length; i++) {
				if (offsetTracker.toCurrentOffset(structuralRanges[i][0], 0L)
						!= other.structuralRanges[i][0]
						|| offsetTracker.toCurrentOffset(structuralRanges[i][1], 0L)
						!= other.structuralRanges[i][1]) {
					return false;
				}
			}
			return true;
		}

		private int segmentAt(int offset) {
			offset = offsetTracker.toStructuralOffset(offset);
			int low = 0;
			int high = boundaries.length;
			while (low < high) {
				int middle = (low + high) >>> 1;
				if (boundaries[middle] <= offset) {
					low = middle + 1;
				} else {
					high = middle;
				}
			}
			return low;
		}

		private boolean isStructuralChange(@NotNull DocumentEvent event) {
			if (containsBoundaryTrigger(event.getOldFragment())
					|| containsBoundaryTrigger(event.getNewFragment())) {
				return true;
			}
			int start = offsetTracker.toStructuralOffset(event.getOffset());
			int end = offsetTracker.toStructuralOffset(event.getOffset() + event.getOldLength());
			boolean intersectsStructuralRange = intersectsStructuralRange(
					start, end, event.getOldLength() == 0);

			CharSequence chars = event.getDocument().getCharsSequence();
			int lineStart = event.getOffset();
			while (lineStart > 0 && chars.charAt(lineStart - 1) != '\n' && chars.charAt(lineStart - 1) != '\r') {
				lineStart--;
			}
			int lineEnd = Math.min(event.getOffset() + event.getNewLength(), chars.length());
			while (lineEnd < chars.length() && chars.charAt(lineEnd) != '\n' && chars.charAt(lineEnd) != '\r') {
				lineEnd++;
			}
			String currentLine = chars.subSequence(lineStart, lineEnd).toString();
			int localOffset = Math.max(0, Math.min(
					event.getOffset() - lineStart, currentLine.length()));
			int currentFragmentEnd = Math.min(
					currentLine.length(), localOffset + event.getNewLength());
			String previousLine = currentLine.substring(0, localOffset)
					+ event.getOldFragment()
					+ currentLine.substring(currentFragmentEnd);
			String currentTrimmed = currentLine.trim();
			String previousTrimmed = previousLine.trim();
			if (methodHeaderNamesChanged(currentLine, previousLine)) return true;
			if (isPlainMethodBoundary(currentTrimmed) && isPlainMethodBoundary(previousTrimmed)
					&& !currentTrimmed.equals(previousTrimmed)) return true;
			if (currentTrimmed.startsWith("@") != previousTrimmed.startsWith("@")) {
				return true;
			}
			String currentDirective = scopeDirectiveKind(currentTrimmed);
			String previousDirective = scopeDirectiveKind(previousTrimmed);
			if (!currentDirective.equals(previousDirective)) return true;
			if (!currentDirective.isEmpty() && !currentLine.equals(previousLine)) return true;
			if (!useLineFacts(currentLine).equals(useLineFacts(previousLine))) return true;
			if (!classCallLineFacts(currentLine).equals(classCallLineFacts(previousLine))) return true;
			if (currentLine.contains("CLASS_PATH") != previousLine.contains("CLASS_PATH")) return true;
			return intersectsStructuralRange
					&& !(isPlainMethodBoundary(currentTrimmed)
					&& isPlainMethodBoundary(previousTrimmed));
		}

		private boolean intersectsStructuralRange(int start, int end, boolean insertion) {
			int low = 0;
			int high = structuralRanges.length;
			long searchSteps = 0L;
			while (low < high) {
				searchSteps++;
				int middle = (low + high) >>> 1;
				int rangeStart = structuralRanges[middle][0];
				if (rangeStart < end || (insertion && rangeStart == end)) {
					low = middle + 1;
				} else {
					high = middle;
				}
			}
			P3CompletionPerfLog.recordCounter("scope.structure.rangeSearchStep", searchSteps);
			int candidate = low - 1;
			if (candidate < 0) return false;
			P3CompletionPerfLog.recordCounter("scope.structure.rangeProbe");
			int maxEnd = structuralRangePrefixMaxEnds[candidate];
			return insertion ? maxEnd >= start : maxEnd > start;
		}

		private static boolean isUntrackedStructuralChange(@NotNull DocumentEvent event) {
			if (containsBoundaryTrigger(event.getOldFragment())
					|| containsBoundaryTrigger(event.getNewFragment())) {
				return true;
			}
			LineChange lines = lineChange(event);
			if (methodHeaderNamesChanged(lines.current, lines.previous)) return true;
			if (lines.current.trim().startsWith("@") != lines.previous.trim().startsWith("@")) {
				return true;
			}
			if (!scopeDirectiveKind(lines.current.trim()).equals(
					scopeDirectiveKind(lines.previous.trim()))) {
				return true;
			}
			return !useLineFacts(lines.current).equals(useLineFacts(lines.previous))
					|| !classCallLineFacts(lines.current).equals(classCallLineFacts(lines.previous))
					|| isInsideMultilineUseBlock(event)
					|| isInsideMultilineOptionsBlock(event);
		}

		private static @NotNull Set<String> changedUsePaths(@NotNull DocumentEvent event) {
			LineChange lines = lineChange(event);
			java.util.HashSet<String> paths = new java.util.HashSet<>();
			collectUsePathsFromLine(lines.current, paths);
			collectUsePathsFromLine(lines.previous, paths);
			if (isInsideMultilineUseBlock(event)) {
				String currentPath = lines.current.trim();
				String previousPath = lines.previous.trim();
				if (looksLikeUsePath(currentPath)) paths.add(currentPath);
				if (looksLikeUsePath(previousPath)) paths.add(previousPath);
			}
			return Set.copyOf(paths);
		}

		private static void collectUsePathsFromLine(
				@NotNull String line,
				@NotNull Set<String> paths
		) {
			Matcher matcher = COMPLETE_USE_PATTERN.matcher(line);
			while (matcher.find()) {
				if (!Parser3ClassUtils.isOffsetInComment(line, matcher.start())) {
					paths.add(matcher.group(1).trim());
				}
			}
			String trimmed = line.trim();
			if (scopeDirectiveKind(trimmed).equals("USE")) {
				String value = trimmed.substring(Math.min(trimmed.length(), "@USE".length())).trim();
				if (looksLikeUsePath(value)) paths.add(value);
			}
		}

		private static boolean looksLikeUsePath(@NotNull String value) {
			return !value.isEmpty()
					&& !value.startsWith("#")
					&& (value.contains("/") || value.endsWith(".p") || value.endsWith(".p3"));
		}

		private static boolean isInsideMultilineUseBlock(@NotNull DocumentEvent event) {
			return enclosingMultilineDirective(event).equals("USE");
		}

		private static boolean isInsideMultilineOptionsBlock(@NotNull DocumentEvent event) {
			return enclosingMultilineDirective(event).equals("OPTIONS");
		}

		private static @NotNull String enclosingMultilineDirective(@NotNull DocumentEvent event) {
			CharSequence chars = event.getDocument().getCharsSequence();
			int lineStart = event.getOffset();
			while (lineStart > 0 && chars.charAt(lineStart - 1) != '\n' && chars.charAt(lineStart - 1) != '\r') {
				lineStart--;
			}
			int cursor = lineStart;
			while (cursor > 0) {
				int previousEnd = cursor - 1;
				if (previousEnd > 0 && chars.charAt(previousEnd) == '\n'
						&& chars.charAt(previousEnd - 1) == '\r') {
					previousEnd--;
				}
				int previousStart = previousEnd;
				while (previousStart > 0
						&& chars.charAt(previousStart - 1) != '\n'
						&& chars.charAt(previousStart - 1) != '\r') {
					previousStart--;
				}
				String line = chars.subSequence(previousStart, previousEnd).toString().trim();
				if (line.startsWith("@")) return scopeDirectiveKind(line);
				cursor = previousStart;
			}
			return "";
		}

		private static @NotNull LineChange lineChange(@NotNull DocumentEvent event) {
			CharSequence chars = event.getDocument().getCharsSequence();
			int lineStart = event.getOffset();
			while (lineStart > 0 && chars.charAt(lineStart - 1) != '\n' && chars.charAt(lineStart - 1) != '\r') {
				lineStart--;
			}
			int lineEnd = Math.min(event.getOffset() + event.getNewLength(), chars.length());
			while (lineEnd < chars.length() && chars.charAt(lineEnd) != '\n' && chars.charAt(lineEnd) != '\r') {
				lineEnd++;
			}
			String current = chars.subSequence(lineStart, lineEnd).toString();
			int localOffset = Math.max(0, Math.min(event.getOffset() - lineStart, current.length()));
			int fragmentEnd = Math.min(current.length(), localOffset + event.getNewLength());
			String previous = current.substring(0, localOffset)
					+ event.getOldFragment()
					+ current.substring(fragmentEnd);
			return new LineChange(current, previous);
		}

		private static final class LineChange {
			private final @NotNull String current;
			private final @NotNull String previous;

			private LineChange(@NotNull String current, @NotNull String previous) {
				this.current = current;
				this.previous = previous;
			}
		}

		private static boolean containsBoundaryTrigger(@NotNull CharSequence fragment) {
			for (int i = 0; i < fragment.length(); i++) {
				char ch = fragment.charAt(i);
				if (ch == '@' || ch == '\n' || ch == '\r') {
					return true;
				}
			}
			return false;
		}

		private static boolean isUseDirective(@NotNull String line) {
			return line.matches("(?i)^@USE(?:\\s.*)?$");
		}

		private static boolean isClassValueDirective(@NotNull String line) {
			return line.matches("(?i)^@(CLASS|BASE)\\s*$");
		}

		private static @NotNull String scopeDirectiveKind(@NotNull String line) {
			String upper = line.toUpperCase(java.util.Locale.ROOT);
			if (matchesDirective(upper, "@CLASS")) return "CLASS";
			if (matchesDirective(upper, "@BASE")) return "BASE";
			if (matchesDirective(upper, "@OPTIONS")) return "OPTIONS";
			if (matchesDirective(upper, "@USE")) return "USE";
			if (matchesDirective(upper, "@AUTOUSE")) return "AUTOUSE";
			return "";
		}

		private static boolean matchesDirective(
				@NotNull String line,
				@NotNull String directive
		) {
			if (!line.startsWith(directive)) return false;
			if (line.length() == directive.length()) return true;
			char next = line.charAt(directive.length());
			return Character.isWhitespace(next) || next == '[' || next == ':';
		}

		private static boolean isPlainMethodBoundary(@NotNull String line) {
			return line.startsWith("@") && scopeDirectiveKind(line).isEmpty();
		}

		private static boolean methodHeaderNamesChanged(@NotNull String current, @NotNull String previous) {
			return (current.indexOf('@') >= 0 || previous.indexOf('@') >= 0)
					&& !P3MethodFileIndex.collectTopLevelMethodNames(current)
							.equals(P3MethodFileIndex.collectTopLevelMethodNames(previous));
		}

		private static @NotNull List<String> useLineFacts(@NotNull String line) {
			Matcher matcher = COMPLETE_USE_PATTERN.matcher(line);
			List<String> facts = new ArrayList<>();
			while (matcher.find()) {
				if (!Parser3ClassUtils.isOffsetInComment(line, matcher.start())) {
					facts.add(matcher.group());
				}
			}
			return facts;
		}

		private static @NotNull List<String> classCallLineFacts(@NotNull String line) {
			Matcher matcher = CLASS_CALL_PATTERN.matcher(line);
			List<String> facts = new ArrayList<>();
			while (matcher.find()) {
				if (!Parser3ClassUtils.isOffsetInComment(line, matcher.start())) {
					facts.add(matcher.group());
				}
			}
			return facts;
		}

		private static void addLineRange(
				@NotNull String text,
				int offset,
				@NotNull List<int[]> ranges
		) {
			int start = Math.max(0, Math.min(offset, text.length()));
			while (start > 0 && text.charAt(start - 1) != '\n' && text.charAt(start - 1) != '\r') {
				start--;
			}
			ranges.add(new int[]{start, findLineEnd(text, start)});
		}

		private static int findLineEnd(@NotNull String text, int start) {
			int end = start;
			while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
				end++;
			}
			return end;
		}

		private static int skipLineBreak(@NotNull String text, int offset) {
			int result = offset;
			if (result < text.length() && text.charAt(result) == '\r') result++;
			if (result < text.length() && text.charAt(result) == '\n') result++;
			return result;
		}
	}

	private static final class StableCacheKey {
		private final @NotNull VirtualFile file;
		private final long structureGeneration;
		private final long visibilityGeneration;
		private final long rootGeneration;
		private final @NotNull String documentRoot;
		private final @NotNull String mainAuto;
		private final @NotNull String completionMode;

		private StableCacheKey(
				@NotNull VirtualFile file,
				long structureGeneration,
				long visibilityGeneration,
				long rootGeneration,
				@NotNull String documentRoot,
				@NotNull String mainAuto,
				@NotNull String completionMode
		) {
			this.file = file;
			this.structureGeneration = structureGeneration;
			this.visibilityGeneration = visibilityGeneration;
			this.rootGeneration = rootGeneration;
			this.documentRoot = documentRoot;
			this.mainAuto = mainAuto;
			this.completionMode = completionMode;
		}

		private @NotNull StableCacheKey withStructureGeneration(long generation) {
			return new StableCacheKey(
					file,
					generation,
					visibilityGeneration,
					rootGeneration,
					documentRoot,
					mainAuto,
					completionMode);
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof StableCacheKey key)) return false;
			return structureGeneration == key.structureGeneration
					&& visibilityGeneration == key.visibilityGeneration
					&& rootGeneration == key.rootGeneration
					&& file.equals(key.file)
					&& documentRoot.equals(key.documentRoot)
					&& mainAuto.equals(key.mainAuto)
					&& completionMode.equals(key.completionMode);
		}

		@Override
		public int hashCode() {
			return Objects.hash(file, structureGeneration, visibilityGeneration,
					rootGeneration, documentRoot, mainAuto, completionMode);
		}
	}

	private static final class CursorCacheKey {
		private final @NotNull StableCacheKey stableKey;
		private final int segmentId;
		private final long reverseDependencyGeneration;

		private CursorCacheKey(
				@NotNull StableCacheKey stableKey,
				int segmentId,
				long reverseDependencyGeneration
		) {
			this.stableKey = stableKey;
			this.segmentId = segmentId;
			this.reverseDependencyGeneration = reverseDependencyGeneration;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof CursorCacheKey key)) return false;
			return segmentId == key.segmentId
					&& reverseDependencyGeneration == key.reverseDependencyGeneration
					&& stableKey.equals(key.stableKey);
		}

		@Override
		public int hashCode() {
			int result = 31 * stableKey.hashCode() + segmentId;
			return 31 * result + Long.hashCode(reverseDependencyGeneration);
		}
	}
}
