package ru.artlebedev.parser3.visibility;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Считает эффективные опции Parser3 с учётом порядка подключения файлов.
 *
 * Индекс переменных хранит локальность, вычисленную только по тексту файла.
 * Для Parser3 этого недостаточно: @OPTIONS locals из уже подключённого auto.p
 * или use-файла действует на MAIN-методы последующих файлов.
 */
@Service(Service.Level.PROJECT)
public final class P3EffectiveScopeService implements Disposable {

	private static final int OWN_MAIN_LOCALS_CACHE_LIMIT = 16384;
	private static final int INHERITED_MAIN_LOCALS_CACHE_LIMIT = 16384;

	private final Project project;
	private final @NotNull Object ownMainLocalsCacheLock = new Object();
	private final @NotNull LinkedHashMap<FileStampKey, Boolean> ownMainLocalsCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<FileStampKey, Boolean> eldest) {
					return size() > OWN_MAIN_LOCALS_CACHE_LIMIT;
				}
			};
	private final @NotNull Object inheritedMainLocalsCacheLock = new Object();
	private final @NotNull LinkedHashMap<InheritedMainLocalsCacheKey, Boolean> inheritedMainLocalsCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(
						Map.Entry<InheritedMainLocalsCacheKey, Boolean> eldest
				) {
					return size() > INHERITED_MAIN_LOCALS_CACHE_LIMIT;
				}
			};

	public P3EffectiveScopeService(@NotNull Project project) {
		this.project = project;
	}

	public static @NotNull P3EffectiveScopeService getInstance(@NotNull Project project) {
		return project.getService(P3EffectiveScopeService.class);
	}

	@Override
	public void dispose() {
		synchronized (ownMainLocalsCacheLock) {
			ownMainLocalsCache.clear();
		}
		synchronized (inheritedMainLocalsCacheLock) {
			inheritedMainLocalsCache.clear();
		}
	}

	public boolean hasInheritedMainLocals(@NotNull VirtualFile file, int cursorOffset) {
		for (int attempt = 0; attempt < 3; attempt++) {
			InheritedMainLocalsCacheKey key = buildInheritedMainLocalsCacheKey(file, cursorOffset);
			if (key == null) {
				return buildInheritedMainLocalsMapForCurrentFile(file, cursorOffset)
						.getOrDefault(file, false);
			}
			synchronized (inheritedMainLocalsCacheLock) {
				Boolean cached = inheritedMainLocalsCache.get(key);
				if (cached != null) {
					if (key.equals(buildInheritedMainLocalsCacheKey(file, cursorOffset))) {
						P3CompletionPerfLog.recordCache("inheritedMainLocals", "hit");
						return cached;
					}
					continue;
				}
			}
			P3CompletionPerfLog.recordCache("inheritedMainLocals", "miss");
			boolean computed = buildInheritedMainLocalsMapForCurrentFile(file, cursorOffset)
					.getOrDefault(file, false);
			InheritedMainLocalsCacheKey currentKey = buildInheritedMainLocalsCacheKey(file, cursorOffset);
			if (!key.equals(currentKey)) continue;
			synchronized (inheritedMainLocalsCacheLock) {
				inheritedMainLocalsCache.put(key, computed);
			}
			if (key.equals(buildInheritedMainLocalsCacheKey(file, cursorOffset))) {
				return computed;
			}
		}
		throw new ProcessCanceledException();
	}

	public boolean hasInheritedMainLocalsAtFileEnd(@NotNull VirtualFile file) {
		return hasInheritedMainLocals(file, Integer.MAX_VALUE);
	}

	private @Nullable InheritedMainLocalsCacheKey buildInheritedMainLocalsCacheKey(
			@NotNull VirtualFile file,
			int cursorOffset
	) {
		if (!file.isValid() || file.isDirectory()) return null;
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		return new InheritedMainLocalsCacheKey(
				file,
				cursorOffset,
				contentStamp(file),
				P3VisibilityService.getInstance(project).getVisibilityGeneration(file),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""));
	}

	public boolean hasInheritedMainLocals(
			@NotNull VirtualFile file,
			@NotNull List<VirtualFile> orderedVisibleFiles
	) {
		return buildInheritedMainLocalsMap(orderedVisibleFiles).getOrDefault(file, false);
	}

	public @NotNull Map<VirtualFile, Boolean> buildInheritedMainLocalsMap(
			@NotNull List<VirtualFile> orderedVisibleFiles
	) {
		return buildInheritedMainLocalsMap(orderedVisibleFiles, null);
	}

	public @NotNull Map<VirtualFile, Boolean> buildInheritedMainLocalsMap(
			@NotNull List<VirtualFile> orderedVisibleFiles,
			VirtualFile currentFile
	) {
		return buildInheritedMainLocalsMap(orderedVisibleFiles, currentFile, Map.of());
	}

	public @NotNull Map<VirtualFile, Boolean> buildInheritedMainLocalsMap(
			@NotNull List<VirtualFile> orderedVisibleFiles,
			VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> sourceUseOffsetMap
	) {
		Map<VirtualFile, Boolean> result = new LinkedHashMap<>();
		boolean mainLocals = false;
		boolean currentCanInfluenceUsedFiles = currentFile != null
				&& !sourceUseOffsetMap.isEmpty()
				&& hasOwnMainLocals(currentFile);
		String currentText = currentCanInfluenceUsedFiles
				? readUtf8(currentFile)
				: null;
		List<Parser3ClassUtils.ClassBoundary> currentClassBoundaries = currentText != null
				? Parser3ClassUtils.findClassBoundaries(currentText)
				: List.of();
		Map<Integer, Boolean> currentLocalsBeforeCache = new HashMap<>();

		for (VirtualFile visibleFile : orderedVisibleFiles) {
			boolean inheritedMainLocals = mainLocals || hasCurrentMainLocalsBeforeUse(
					visibleFile,
					currentFile,
					sourceUseOffsetMap,
					currentText,
					currentClassBoundaries,
					currentLocalsBeforeCache);
			result.putIfAbsent(visibleFile, inheritedMainLocals);
			if ((currentFile == null || !visibleFile.equals(currentFile)) && hasOwnMainLocals(visibleFile)) {
				mainLocals = true;
			}
		}
		return result;
	}

	public @NotNull Map<VirtualFile, Boolean> buildInheritedMainLocalsMapForCurrentFile(
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		P3CompletionPerfLog.recordCounter("scope.effectiveScope.rebuild");
		List<VirtualFile> visibleFiles = P3VisibilityService.getInstance(project).getVisibleFiles(currentFile);
		Map<VirtualFile, Integer> useOffsetMap = P3ScopeContext.buildUseOffsetMap(project, currentFile);
		return buildInheritedMainLocalsMap(P3ScopeContext.filterPositionallyVisibleFiles(
				visibleFiles, currentFile, useOffsetMap, cursorOffset), currentFile, useOffsetMap);
	}

	public boolean hasOwnMainLocals(@NotNull VirtualFile file) {
		FileStampKey cacheKey = FileStampKey.from(file);
		if (cacheKey != null) {
			synchronized (ownMainLocalsCacheLock) {
				Boolean cached = ownMainLocalsCache.get(cacheKey);
				if (cached != null) return cached;
			}
		}
		String text = readUtf8(file);
		boolean result = text != null
				&& mayContainOptionsLocals(text)
				&& Parser3ClassUtils.hasMainLocals(text, Parser3ClassUtils.findClassBoundaries(text));
		if (cacheKey != null) {
			synchronized (ownMainLocalsCacheLock) {
				ownMainLocalsCache.put(cacheKey, result);
			}
		}
		return result;
	}

	private static String readUtf8(@NotNull VirtualFile file) {
		return Parser3FileTextUtils.readTextForEditorOffsets(file);
	}

	private static boolean hasCurrentMainLocalsBeforeUse(
			@NotNull VirtualFile visibleFile,
			VirtualFile currentFile,
			@NotNull Map<VirtualFile, Integer> sourceUseOffsetMap,
			String currentText,
			@NotNull List<Parser3ClassUtils.ClassBoundary> currentClassBoundaries,
			@NotNull Map<Integer, Boolean> currentLocalsBeforeCache
	) {
		if (currentFile == null || visibleFile.equals(currentFile) || currentText == null) return false;
		Integer useOffset = sourceUseOffsetMap.get(visibleFile);
		if (useOffset == null) return false;
		Boolean cached = currentLocalsBeforeCache.get(useOffset);
		if (cached != null) return cached;
		boolean result = Parser3ClassUtils.hasMainLocalsBefore(currentText, currentClassBoundaries, useOffset);
		currentLocalsBeforeCache.put(useOffset, result);
		return result;
	}

	private static boolean mayContainOptionsLocals(@NotNull String text) {
		return text.indexOf("@OPTIONS") >= 0 && indexOfIgnoreCase(text, "locals") >= 0;
	}

	private static int indexOfIgnoreCase(@NotNull String text, @NotNull String needle) {
		int max = text.length() - needle.length();
		for (int i = 0; i <= max; i++) {
			if (text.regionMatches(true, i, needle, 0, needle.length())) {
				return i;
			}
		}
		return -1;
	}

	private static long contentStamp(@NotNull VirtualFile file) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		com.intellij.openapi.editor.Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getModificationStamp();
		}
		long stamp = file.getModificationStamp();
		stamp = 31 * stamp + file.getTimeStamp();
		stamp = 31 * stamp + file.getLength();
		return stamp;
	}

	private static final class FileStampKey {
		private final @NotNull VirtualFile file;
		private final long stamp;

		private FileStampKey(@NotNull VirtualFile file, long stamp) {
			this.file = file;
			this.stamp = stamp;
		}

		private static FileStampKey from(@NotNull VirtualFile file) {
			if (!file.isValid() || file.isDirectory()) return null;
			return new FileStampKey(file, contentStamp(file));
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof FileStampKey)) return false;
			FileStampKey key = (FileStampKey) other;
			return stamp == key.stamp && file.equals(key.file);
		}

		@Override
		public int hashCode() {
			return 31 * file.hashCode() + Long.hashCode(stamp);
		}
	}

	private static final class InheritedMainLocalsCacheKey {
		private final @NotNull VirtualFile file;
		private final int cursorOffset;
		private final long contentStamp;
		private final long visibilityGeneration;
		private final long projectRootStamp;
		private final @NotNull String documentRootPath;
		private final @NotNull String mainAutoPath;

		private InheritedMainLocalsCacheKey(
				@NotNull VirtualFile file,
				int cursorOffset,
				long contentStamp,
				long visibilityGeneration,
				long projectRootStamp,
				@NotNull String documentRootPath,
				@NotNull String mainAutoPath
		) {
			this.file = file;
			this.cursorOffset = cursorOffset;
			this.contentStamp = contentStamp;
			this.visibilityGeneration = visibilityGeneration;
			this.projectRootStamp = projectRootStamp;
			this.documentRootPath = documentRootPath;
			this.mainAutoPath = mainAutoPath;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof InheritedMainLocalsCacheKey key)) return false;
			return cursorOffset == key.cursorOffset
					&& contentStamp == key.contentStamp
					&& visibilityGeneration == key.visibilityGeneration
					&& projectRootStamp == key.projectRootStamp
					&& file.equals(key.file)
					&& documentRootPath.equals(key.documentRootPath)
					&& mainAutoPath.equals(key.mainAutoPath);
		}

		@Override
		public int hashCode() {
			return Objects.hash(
					file,
					cursorOffset,
					contentStamp,
					visibilityGeneration,
					projectRootStamp,
					documentRootPath,
					mainAutoPath);
		}
	}
}
