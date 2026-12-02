package ru.artlebedev.parser3.utils;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.util.Arrays;

/**
 * Утилиты для форматирования путей относительно document_root.
 */
public final class Parser3PathFormatter {

	private static final Key<CachedValue<int[]>> LINE_STARTS = Key.create("parser3.navigation.lineStarts");

	private Parser3PathFormatter() {
	}

	/**
	 * Форматирует путь к файлу для показа в UI (popup, completion, etc).
	 *
	 * Правила:
	 * - Если document_root указан - показываем путь относительно него
	 * - Если файл выше document_root - показываем с /../
	 * - Если document_root не указан - показываем от корня проекта
	 *
	 * Примеры:
	 * - inner-project/www/test1.p → test1.p (если document_root = inner-project/www)
	 * - inner-project/www/dir1/auto.p → dir1/auto.p
	 * - inner-project/data/classes/use_out.p → /../data/classes/use_out.p
	 * - inner-project/www/test1.p → inner-project/www/test1.p (если document_root не указан)
	 */
	public static @NotNull String formatFilePathForUI(
			@NotNull VirtualFile file,
			@NotNull Project project
	) {
		VirtualFile projectRoot = project.getBaseDir();
		if (projectRoot == null) {
			return file.getName();
		}

		// Получаем document_root из настроек (с fallback на корень проекта)
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);
		VirtualFile documentRoot = settings.getDocumentRootWithFallback();

		// Если document_root не определён - показываем от корня проекта
		if (documentRoot == null) {
			String projectPath = projectRoot.getPath();
			String filePath = file.getPath();
			if (filePath.startsWith(projectPath + "/")) {
				return filePath.substring(projectPath.length() + 1);
			}
			return file.getName();
		}

		String documentRootFullPath = documentRoot.getPath();
		String fileFullPath = file.getPath();

		// Случай 1: Файл внутри document_root
		if (fileFullPath.startsWith(documentRootFullPath + "/")) {
			return fileFullPath.substring(documentRootFullPath.length() + 1);
		}

		// Случай 2: Файл выше document_root - считаем сколько уровней вверх
		String projectRootPath = projectRoot.getPath();
		if (fileFullPath.startsWith(projectRootPath + "/")
				&& documentRootFullPath.startsWith(projectRootPath + "/")) {
			// Оба пути от корня проекта, можем вычислить относительный путь
			String relativeFromProject = fileFullPath.substring(projectRootPath.length() + 1);
			String documentRootFromProject = documentRootFullPath.substring(projectRootPath.length() + 1);

			// Формируем путь с ../
			String[] fileParts = relativeFromProject.split("/");
			String[] docRootParts = documentRootFromProject.split("/");

			int commonPrefix = 0;
			while (commonPrefix < Math.min(fileParts.length, docRootParts.length) &&
					fileParts[commonPrefix].equals(docRootParts[commonPrefix])) {
				commonPrefix++;
			}

			// Убираем лишние ../ за общую часть
			int levelsUp = docRootParts.length - commonPrefix;
			StringBuilder result = new StringBuilder();
			for (int i = 0; i < levelsUp; i++) {
				result.append("../");
			}

			// Добавляем остаток пути к файлу
			for (int i = commonPrefix; i < fileParts.length; i++) {
				if (i > commonPrefix) {
					result.append("/");
				}
				result.append(fileParts[i]);
			}

			// Добавляем начальный / только если путь не пустой
			String finalPath = result.toString();
			if (!finalPath.isEmpty() && !finalPath.startsWith("/")) {
				return "/" + finalPath;
			}
			return finalPath;
		}

		// Fallback - просто имя файла
		return file.getName();
	}

	/**
	 * Форматирует путь к файлу для показа в UI.
	 * Если файл совпадает с текущим — возвращает "current file".
	 */
	public static @NotNull String formatFilePathForUI(
			@NotNull VirtualFile file,
			@NotNull Project project,
			@org.jetbrains.annotations.Nullable VirtualFile currentFile
	) {
		if (currentFile != null && file.equals(currentFile)) {
			return "current file";
		}
		return formatFilePathForUI(file, project);
	}

	/**
	 * Форматирует путь к файлу с номером строки для показа в UI.
	 * Если файл совпадает с текущим — показывает "current file:42".
	 */
	public static @NotNull String formatFilePathWithLineForUI(
			@NotNull VirtualFile file,
			@NotNull Project project,
			int offset,
			@org.jetbrains.annotations.Nullable VirtualFile currentFile
	) {
		String path = formatFilePathForUI(file, project, currentFile);
		int lineNumber = offsetToLine(file, offset);
		return path + ":" + lineNumber;
	}

	/**
	 * Упрощённый вариант - только имя файла для случаев где не нужен полный путь
	 */
	public static @NotNull String formatFileNameForUI(@NotNull VirtualFile file) {
		return file.getName();
	}

	/**
	 * Форматирует путь к файлу с номером строки для показа в UI.
	 * Формат: path/to/file.p:42
	 *
	 * @param file файл
	 * @param project проект
	 * @param offset смещение в файле (будет преобразовано в номер строки)
	 * @return путь с номером строки
	 */
	public static @NotNull String formatFilePathWithLineForUI(
			@NotNull VirtualFile file,
			@NotNull Project project,
			int offset
	) {
		String path = formatFilePathForUI(file, project);
		int lineNumber = offsetToLine(file, offset);
		return path + ":" + lineNumber;
	}

	/**
	 * Форматирует подпись по уже найденному PSI-файлу без чтения файла с диска.
	 */
	public static @NotNull String formatFilePathWithLineForUI(
			@NotNull VirtualFile file,
			@NotNull PsiFile psiFile,
			int offset
	) {
		Project project = psiFile.getProject();
		Document document = PsiDocumentManager.getInstance(project).getCachedDocument(psiFile);
		int lineNumber;
		if (document != null) {
			lineNumber = document.getLineNumber(Math.max(0, Math.min(offset, document.getTextLength()))) + 1;
		} else {
			int[] lineStarts = CachedValuesManager.getCachedValue(psiFile, LINE_STARTS,
					() -> CachedValueProvider.Result.create(collectLineStarts(psiFile.getNode().getChars()), psiFile));
			int index = Arrays.binarySearch(lineStarts, Math.max(0, offset));
			lineNumber = index >= 0 ? index + 1 : -index - 1;
		}
		return formatFilePathForUI(file, project) + ":" + lineNumber;
	}

	private static int[] collectLineStarts(@NotNull CharSequence text) {
		int[] starts = new int[StringUtil.countChars(text, '\n') + 1];
		int nextLine = 1;
		for (int i = 0; i < text.length(); i++) {
			if ((i & 4095) == 0) {
				ProgressManager.checkCanceled();
			}
			if (text.charAt(i) == '\n') {
				starts[nextLine++] = i + 1;
			}
		}
		return starts;
	}

	/**
	 * Преобразует offset в номер строки (1-based).
	 */
	private static int offsetToLine(@NotNull VirtualFile file, int offset) {
		try {
			byte[] content = file.contentsToByteArray();
			String text = new String(content, file.getCharset());
			int line = 1;
			for (int i = 0; i < Math.min(offset, text.length()); i++) {
				if (text.charAt(i) == '\n') {
					line++;
				}
			}
			return line;
		} catch (Exception e) {
			return 1;
		}
	}
}
