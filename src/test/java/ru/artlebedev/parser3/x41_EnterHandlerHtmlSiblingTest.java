package ru.artlebedev.parser3;

import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;

/**
 * Регрессионные тесты Enter между соседними HTML-тегами.
 */
public class x41_EnterHandlerHtmlSiblingTest extends Parser3TestCase {

	public void testEnterBetweenSiblingTagsKeepsParentIndent() {
		createParser3File(
				"html_sibling_enter.p",
				"<div>\n" +
						"\t<p>текст 1</p><caret><p>текст 2</p>\n" +
						"</div>"
		);

		myFixture.type("\n");

		assertEquals(
				"<div>\n" +
						"\t<p>текст 1</p>\n" +
						"\t<p>текст 2</p>\n" +
						"</div>",
				getHostText("html_sibling_enter.p")
		);
	}

	public void testEnterInsideTagContentKeepsExistingExpansion() {
		createParser3File(
				"html_content_enter.p",
				"<div>\n" +
						"\t<p><caret>текст 1</p>\n" +
						"\t<p>текст 2</p>\n" +
						"</div>"
		);

		myFixture.type("\n");

		assertEquals(
				"<div>\n" +
						"\t<p>\n" +
						"\t\tтекст 1\n" +
						"\t</p>\n" +
						"\t<p>текст 2</p>\n" +
						"</div>",
				getHostText("html_content_enter.p")
		);
	}

	private String getHostText(String fileName) {
		VirtualFile file = myFixture.findFileInTempDir(fileName);
		assertNotNull("Должен существовать исходный Parser3-файл", file);
		com.intellij.openapi.editor.Document document =
				FileDocumentManager.getInstance().getDocument(file);
		assertNotNull("Должен существовать document исходного Parser3-файла", document);
		return document.getText();
	}
}
