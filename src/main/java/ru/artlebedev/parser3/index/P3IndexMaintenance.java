package ru.artlebedev.parser3.index;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.FileContentUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.util.indexing.ID;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.utils.Parser3FileUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Обслуживание Parser3-индексов после установки и обновления плагина.
 */
public final class P3IndexMaintenance {
	public static final String BOOTSTRAP_VERSION = "parser3-index-bootstrap-2026-05-30-operations-2";
	private static final boolean DEBUG = false;

	private static final List<ID<?, ?>> PARSER3_INDEXES = List.of(
			P3ProjectFileIndex.NAME,
			P3MethodFileIndex.NAME,
			P3ClassFileIndex.NAME,
			P3UseFileIndex.NAME,
			P3MethodCallFileIndex.NAME,
			P3VariableFileIndex.NAME,
			P3OperationFileIndex.NAME,
			P3OperationUsageFileIndex.NAME,
			P3CssClassFileIndex.NAME
	);

	private P3IndexMaintenance() {
	}

	public static void bootstrapIndexesIfNeeded(@NotNull Project project) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		if (BOOTSTRAP_VERSION.equals(settings.getIndexBootstrapVersion())) {
			if (DEBUG) {
				System.out.println("[P3IndexMaintenance] bootstrap skip project=" + project.getName()
						+ " version=" + BOOTSTRAP_VERSION);
			}
			return;
		}

		if (DEBUG) {
			System.out.println("[P3IndexMaintenance] bootstrap run project=" + project.getName()
					+ " oldVersion=" + settings.getIndexBootstrapVersion()
					+ " newVersion=" + BOOTSTRAP_VERSION);
		}
		// На старте не запрашиваем rebuild/reindex вручную: IntelliJ сама
		// пересобирает индексы при смене getVersion(), а ручной rebuild доступен
		// из настроек. Иначе большой проект получает повторную тяжёлую индексацию
		// и шумные FileBasedIndex health-check warnings.
		settings.setIndexBootstrapVersion(BOOTSTRAP_VERSION);
	}

	public static void requestParser3IndexRebuild(@NotNull Project project, @NotNull String reason) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		for (ID<?, ?> id : PARSER3_INDEXES) {
			if (DEBUG) {
				System.out.println("[P3IndexMaintenance] requestRebuild reason=" + reason + " index=" + id.getName());
			}
			index.requestRebuild(id);
		}
	}

	public static @NotNull Collection<VirtualFile> requestParser3FileReindex(
			@NotNull Project project,
			@NotNull String reason
	) {
		Collection<VirtualFile> files = ReadAction.compute(() -> Parser3FileUtils.getProjectParser3Files(project));
		requestParser3FileReindex(project, files, reason);
		return files;
	}

	public static void requestParser3FileReindexAsync(
			@NotNull Project project,
			@NotNull String reason,
			@NotNull Runnable afterRequest
	) {
		ReadAction.nonBlocking(() -> Parser3FileUtils.getProjectParser3Files(project))
				.finishOnUiThread(ModalityState.defaultModalityState(), files -> {
					requestParser3FileReindex(project, files, reason);
					afterRequest.run();
				})
				.submit(AppExecutorUtil.getAppExecutorService());
	}

	public static void requestParser3FileReindex(
			@NotNull Project project,
			@NotNull Collection<VirtualFile> files,
			@NotNull String reason
	) {
		if (DEBUG) {
			System.out.println("[P3IndexMaintenance] requestParser3FileReindex reason=" + reason
					+ " project=" + project.getName()
					+ " files=" + files.size()
					+ " sample=" + samplePaths(files));
		}
		FileBasedIndex index = FileBasedIndex.getInstance();
		for (VirtualFile file : files) {
			if (file.isValid()) {
				index.requestReindex(file);
			}
		}
		if (!files.isEmpty()) {
			FileContentUtil.reparseFiles(project, files, true);
		}
	}

	public static void ensureParser3IndexesUpToDate(@NotNull Project project) {
		if (DumbService.getInstance(project).isDumb()) {
			return;
		}
		if (DEBUG) {
			System.out.println("[P3IndexMaintenance] indexes are smart project=" + project.getName());
		}
	}

	public static @NotNull GlobalSearchScope getParser3IndexScope(@NotNull Project project) {
		return GlobalSearchScope.allScope(project);
	}

	public static @NotNull List<VirtualFile> getIndexedParser3Files(@NotNull Project project) {
		LinkedHashSet<VirtualFile> result = new LinkedHashSet<>();
		if (DumbService.getInstance(project).isDumb()) {
			result.addAll(Parser3FileUtils.getProjectParser3Files(project));
			if (DEBUG) {
				System.out.println("[P3IndexMaintenance] getIndexedParser3Files dumb project=" + project.getName()
						+ " files=" + result.size());
			}
			return new ArrayList<>(result);
		}

		ArrayList<VirtualFile> projectFiles = new ArrayList<>();
		ArrayList<VirtualFile> indexedExternalFiles = new ArrayList<>();
		P3CompletionPerfLog.recordIndexAccess(
				"processValuesProjectFileSet", "parser3.files");
		FileBasedIndex.getInstance().processValues(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.ALL_FILES_KEY,
				null,
				(file, value) -> {
					if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) return true;
					if (isProjectIndexableForOrdering(project, file)) {
						projectFiles.add(file);
					} else if (P3ProjectFileIndex.isTextFileValue(value)) {
						indexedExternalFiles.add(file);
					}
					return true;
				},
				getParser3IndexScope(project));
		projectFiles.addAll(Parser3FileUtils.getUnindexedProjectParser3Files(project));
		List<VirtualFile> ordered = orderCategorizedParser3Files(
				projectFiles, indexedExternalFiles);

		if (DEBUG) {
			System.out.println("[P3IndexMaintenance] getIndexedParser3Files project=" + project.getName()
					+ " total=" + ordered.size()
					+ " sample=" + samplePaths(ordered));
		}

		return ordered;
	}

	/**
	 * Возвращает не более {@code limit + 1} файлов из того же набора, что и
	 * полный каталог. Лишний элемент сообщает вызывающей стороне, что нужно фоновое обновление.
	 */
	public static @NotNull List<VirtualFile> getBoundedIndexedParser3Files(
			@NotNull Project project,
			int limit
	) {
		int safeLimit = Math.max(1, limit);
		if (DumbService.getInstance(project).isDumb()) {
			List<VirtualFile> files = orderCategorizedParser3Files(
					Parser3FileUtils.getProjectParser3Files(project), List.of());
			return files.size() <= safeLimit
					? files
					: List.copyOf(files.subList(0, safeLimit + 1));
		}

		LinkedHashSet<VirtualFile> projectCandidates = new LinkedHashSet<>();
		LinkedHashSet<VirtualFile> externalCandidates = new LinkedHashSet<>();
		P3CompletionPerfLog.recordIndexAccess(
				"processValuesProjectFileSetBounded", "parser3.files");
		FileBasedIndex.getInstance().processValues(
				P3ProjectFileIndex.NAME,
				P3ProjectFileIndex.ALL_FILES_KEY,
				null,
				(file, value) -> {
					if (file.isValid() && Parser3FileUtils.isParser3File(file)) {
						if (isProjectIndexableForOrdering(project, file)) {
							projectCandidates.add(file);
						} else if (P3ProjectFileIndex.isTextFileValue(value)) {
							externalCandidates.add(file);
						}
					}
					return projectCandidates.size() + externalCandidates.size() <= safeLimit;
				},
				getParser3IndexScope(project));
		if (projectCandidates.size() + externalCandidates.size() <= safeLimit) {
			for (VirtualFile file : Parser3FileUtils.getUnindexedProjectParser3Files(project)) {
				projectCandidates.add(file);
				if (projectCandidates.size() + externalCandidates.size() > safeLimit) break;
			}
		}
		return orderCategorizedParser3Files(projectCandidates, externalCandidates);
	}

	/**
	 * Единый порядок полного каталога и точных холодных кандидатов.
	 */
	public static @NotNull List<VirtualFile> orderIndexedParser3Files(
			@NotNull Project project,
			@NotNull Collection<VirtualFile> files
	) {
		ArrayList<VirtualFile> projectFiles = new ArrayList<>();
		ArrayList<VirtualFile> indexedExternalFiles = new ArrayList<>();
		for (VirtualFile file : files) {
			if (!file.isValid() || !Parser3FileUtils.isParser3File(file)) continue;
			if (isProjectIndexableForOrdering(project, file)) {
				projectFiles.add(file);
			} else {
				indexedExternalFiles.add(file);
			}
		}
		return orderCategorizedParser3Files(projectFiles, indexedExternalFiles);
	}

	private static @NotNull List<VirtualFile> orderCategorizedParser3Files(
			@NotNull Collection<VirtualFile> projectFiles,
			@NotNull Collection<VirtualFile> indexedExternalFiles
	) {
		ArrayList<VirtualFile> orderedProjectFiles = new ArrayList<>();
		for (VirtualFile file : projectFiles) {
			if (file.isValid() && Parser3FileUtils.isParser3File(file)) {
				orderedProjectFiles.add(file);
			}
		}
		ArrayList<VirtualFile> orderedExternalFiles = new ArrayList<>();
		for (VirtualFile file : indexedExternalFiles) {
			if (file.isValid() && Parser3FileUtils.isParser3File(file)) {
				orderedExternalFiles.add(file);
			}
		}
		orderedProjectFiles.sort(Parser3FileUtils::compareCanonicalProjectFiles);
		orderedExternalFiles.sort(Parser3FileUtils::compareCanonicalProjectFiles);
		LinkedHashSet<VirtualFile> ordered = new LinkedHashSet<>();
		ordered.addAll(orderedProjectFiles);
		ordered.addAll(orderedExternalFiles);
		return List.copyOf(ordered);
	}

	private static boolean isProjectIndexableForOrdering(
			@NotNull Project project,
			@NotNull VirtualFile file
	) {
		P3CompletionPerfLog.recordCounter("indexMaintenance.projectClassification.calls");
		return Parser3FileUtils.isProjectIndexableParser3File(project, file);
	}

	private static @NotNull String samplePaths(@NotNull Collection<VirtualFile> files) {
		StringBuilder sb = new StringBuilder();
		int count = 0;
		for (VirtualFile file : files) {
			if (count > 0) {
				sb.append(", ");
			}
			sb.append(file.getPath());
			count++;
			if (count >= 5) {
				break;
			}
		}
		if (files.size() > count) {
			sb.append(", ...");
		}
		return sb.toString();
	}
}
