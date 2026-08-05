package ru.artlebedev.parser3.utils;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/**
 * Читает Parser3-файлы в системе смещений Document и PSI.
 */
public final class Parser3FileTextUtils {

	private Parser3FileTextUtils() {
	}

	/**
	 * Для несохранённого файла возвращает Document, для сохранённого — свежий текст VFS.
	 * Переводы строк всегда нормализованы в LF без создания Document для закрытого файла.
	 */
	public static @Nullable String readTextForEditorOffsets(@NotNull VirtualFile file) {
		if (!file.isValid() || file.isDirectory()) return null;
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getText();
		}
		return readStoredTextForEditorOffsets(file);
	}

	/**
	 * Читает сохранённое содержимое VFS и переводит его в LF-систему смещений.
	 */
	public static @Nullable String readStoredTextForEditorOffsets(@NotNull VirtualFile file) {
		if (!file.isValid() || file.isDirectory()) return null;
		try {
			String text = new String(file.contentsToByteArray(), file.getCharset());
			return normalizeLineSeparators(text);
		} catch (IOException ignored) {
			return null;
		}
	}

	public static @NotNull String normalizeLineSeparators(@NotNull String text) {
		if (text.indexOf('\r') < 0) return text;
		return StringUtil.convertLineSeparators(text);
	}
}
