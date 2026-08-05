package ru.artlebedev.parser3;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Проверяет единые offsets сохранённого CRLF-файла, Document, PSI и resolver-а.
 */
public final class x35_CrlfOffsetParityTest extends Parser3TestCase {
	private static final String CONTENT =
			"@main[]\n"
					+ "$var[\n"
					+ "\t$.xxx[asdf]\n"
					+ "]\n"
					+ "----------\n"
					+ "$var.xxx\n"
					+ "\n"
					+ "\n"
					+ "$data[^hash::create[]]\n"
					+ "\n"
					+ "^list.foreach[;data]{\n"
					+ "\t$data\n"
					+ "}\n"
					+ "$data\n"
					+ "\n"
					+ "@method[data]\n"
					+ "$data\n";

	public void testSavedCrlfCurrentFileNavigationUsesDocumentOffsets() throws Exception {
		setDocumentRoot("www");
		VirtualFile file = createSavedCrlfFile();

		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		rewriteStoredContentWithCrlf(file, document);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		String storedText = new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
		assertTrue("Fixture на диске должен сохранять CRLF", storedText.contains("\r\n"));
		assertTrue("CRLF-текст на диске должен быть длиннее LF Document",
				storedText.length() > document.getTextLength());
		assertFalse("Document IntelliJ не должен содержать CR",
				document.getText().contains("\r"));
		assertFalse("Fixture должен быть сохранённым",
				FileDocumentManager.getInstance().isDocumentUnsaved(document));

		int bindingLineOffset = document.getText().indexOf("^list.foreach[;data]");
		assertTrue("Fixture должен содержать iterator-binding", bindingLineOffset >= 0);
		int bindingOffset = bindingLineOffset + "^list.foreach[;".length();
		int usageLineOffset = document.getText().indexOf("\t$data", bindingOffset);
		assertTrue("Fixture должен содержать использование iterator-параметра", usageLineOffset >= 0);
		int usageOffset = usageLineOffset + 1;

		myFixture.getEditor().getCaretModel().moveToOffset(usageOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				usageOffset
		);

		assertNotNull("Goto Declaration должен вернуть target", targets);
		assertEquals("Goto Declaration должен вернуть один точный target", 1, targets.length);
		assertEquals("Переход из CRLF-файла должен вести на iterator-параметр в координатах Document",
				bindingOffset, targets[0].getTextOffset());
	}

	private @NotNull VirtualFile createSavedCrlfFile() throws IOException {
		VirtualFile directory = createDirectory("www");
		byte[] bytes = CONTENT.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
		VirtualFile[] created = new VirtualFile[1];
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				created[0] = directory.createChildData(this, "crlf_offset_navigation.p");
				created[0].setBinaryContent(bytes);
				created[0].setDetectedLineSeparator("\r\n");
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		return created[0];
	}

	private void rewriteStoredContentWithCrlf(@NotNull VirtualFile file, @NotNull Document document) {
		byte[] bytes = document.getText().replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				file.setBinaryContent(bytes);
				file.setDetectedLineSeparator("\r\n");
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		FileDocumentManager.getInstance().reloadFiles(file);
	}
}
