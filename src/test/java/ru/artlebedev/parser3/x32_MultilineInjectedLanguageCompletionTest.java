package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.lookup.impl.LookupImpl;
import com.intellij.injected.editor.DocumentWindow;
import com.intellij.injected.editor.EditorWindow;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.EditorTestUtil;
import com.intellij.testFramework.TestModeFlags;
import ru.artlebedev.parser3.injector.InjectorUtils;
import ru.artlebedev.parser3.psi.Parser3CssBlock;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class x32_MultilineInjectedLanguageCompletionTest extends Parser3TestCase {

	public void testCssPropertyCompletionWorksInSingleLineStyle() {
		assertCompletionContains(
				"css_single_line_completion.p",
				"@main[]\n<style>.item { bord<caret> }</style>\n",
				"border"
		);
	}

	public void testCssPropertyCompletionWorksAfterLineBreak() {
		assertCompletionContains(
				"css_multiline_completion.p",
				"@main[]\n" +
						"<style>\n" +
						"\t.item {\n" +
						"\t\tbord<caret>\n" +
						"\t}\n" +
						"</style>\n",
				"border"
		);
	}

	public void testCssPropertyCompletionWorksAfterParser3Expression() {
		assertCompletionContains(
				"css_completion_after_parser3_expression.p",
				"@main[]\n" +
						"<style>\n" +
						"\t.item {\n" +
						"\t\tcolor: $color;\n" +
						"\t\tbord<caret>\n" +
						"\t}\n" +
						"</style>\n",
				"border"
		);
	}

	public void testHtmlTagCompletionWorksInSingleLineMarkup() {
		assertCompletionContains(
				"html_single_line_completion.p",
				"@main[]\n<div class=\"item\"><stro<caret></div>\n",
				"strong"
		);
	}

	public void testHtmlTagCompletionWorksAfterLineBreak() {
		assertCompletionContains(
				"html_multiline_completion.p",
				"@main[]\n" +
						"<div class=\"item\">\n" +
						"\t<stro<caret>\n" +
						"</div>\n",
				"strong"
		);
	}

	public void testHtmlAttributeCompletionKeepsContextAcrossParser3Expression() {
		assertCompletionContains(
				"html_attribute_after_parser3_expression.p",
				"@main[]\n<div data-value=\"$value\" cla<caret>></div>\n",
				"class"
		);
	}

	public void testCssPropertyAutoPopupWorksAfterLineBreak() {
		assertAutoPopupContains(
				"css_multiline_autopopup.p",
				"@main[]\n" +
						"<style>\n" +
						"\t.item {\n" +
						"\t\t<caret>\n" +
						"\t}\n" +
						"</style>\n",
				"bord",
				"border"
		);
	}

	public void testCssPropertyAutoPopupWorksAfterParser3Expression() {
		assertAutoPopupContains(
				"css_autopopup_after_parser3_expression.p",
				"@main[]\n" +
						"<style>\n" +
						"\t.item {\n" +
						"\t\tcolor: $color;\n" +
						"\t\t<caret>\n" +
						"\t}\n" +
						"</style>\n",
				"bord",
				"border"
		);
	}

	public void testHtmlTagAutoPopupWorksAfterLineBreak() {
		assertAutoPopupContains(
				"html_multiline_autopopup.p",
				"@main[]\n" +
						"<div class=\"item\">\n" +
						"\t<caret>\n" +
						"</div>\n",
				"<stro",
				"strong"
		);
	}

	public void testHtmlAttributeAutoPopupKeepsContextAcrossParser3Expression() {
		assertAutoPopupContains(
				"html_attribute_autopopup_after_parser3_expression.p",
				"@main[]\n<div data-value=\"$value\" <caret>></div>\n",
				"cla",
				"class"
		);
	}

	public void testHtmlAttributeAutoPopupIgnoresClosingBracketInsideQuotes() {
		assertAutoPopupContains(
				"html_attribute_autopopup_with_bracket_in_value.p",
				"@main[]\n<div data-value=\"a > b\" <caret>></div>\n",
				"cla",
				"class"
		);
	}

	public void testFocusedCssContextIsBoundedBySourceLength() {
		StringBuilder content = new StringBuilder("@main[]\n<style>\n.remote-marker {");
		for (int i = 0; i < 700; i++) {
			content.append("^void[]");
		}
		content.append("\n\tbord<caret>\n}\n</style>\n");
		createParser3File("css_focused_context_limit.p", content.toString());

		Editor editor = myFixture.getEditor();
		int caretOffset = editor.getCaretModel().getOffset();
		PsiFile hostFile = myFixture.getFile();
		if (editor.getDocument() instanceof DocumentWindow) {
			DocumentWindow window = (DocumentWindow) editor.getDocument();
			caretOffset = window.injectedToHost(caretOffset);
			hostFile = PsiDocumentManager.getInstance(getProject()).getPsiFile(window.getDelegate());
		}
		assertNotNull("Host Parser3-файл должен существовать", hostFile);
		Parser3CssBlock host = PsiTreeUtil.getParentOfType(
				hostFile.findElementAt(caretOffset - 1),
				Parser3CssBlock.class,
				false
		);
		assertNotNull("CSS host у caret должен существовать", host);

		InjectorUtils.InjectionPart<Parser3CssBlock> focusedPart =
				InjectorUtils.createFocusedCssPart(host);
		assertFalse("Focused context не должен читать селектор за пределом 4096 исходных символов",
				focusedPart.prefix.contains("remote-marker"));
	}

	private void assertCompletionContains(String fileName, String content, String expectedLookup) {
		createParser3File(fileName, content);

		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен открыть popup", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion должен содержать " + expectedLookup + ", есть: " + names,
				names.contains(expectedLookup));

		Lookup lookup = myFixture.getLookup();
		assertNotNull("Popup completion должен оставаться открытым", lookup);
		assertNotNull("Первый пункт popup должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбран должен быть первый пункт popup",
				elements[0].getLookupString(), lookup.getCurrentItem().getLookupString());
	}

	private void assertAutoPopupContains(
			String fileName,
			String content,
			String typedText,
			String expectedLookup
	) {
		createParser3File(fileName, content);
		Editor editor = myFixture.getEditor();
		Editor hostEditor = editor instanceof EditorWindow
				? ((EditorWindow) editor).getDelegate()
				: editor;

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			for (int i = 0; i < typedText.length(); i++) {
				EditorTestUtil.performTypingAction(hostEditor, typedText.charAt(i));
			}
			PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались multiline auto-popup для " + expectedLookup, e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		Lookup lookup = waitForLookupContaining(hostEditor, expectedLookup, 5, TimeUnit.SECONDS);
		assertNotNull("После обычного набора должен открыться popup для " + expectedLookup, lookup);
		List<String> names = lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Auto-popup должен содержать " + expectedLookup + ", есть: " + names,
				names.contains(expectedLookup));
		assertNotNull("Первый пункт auto-popup должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбран должен быть первый пункт auto-popup",
				names.get(0), lookup.getCurrentItem().getLookupString());
		assertTrue("Auto-popup должен использовать LookupImpl", lookup instanceof LookupImpl);
		assertEquals("Визуально должна быть выбрана первая строка auto-popup",
				0, ((LookupImpl) lookup).getSelectedIndex());
	}

	private Lookup findActiveLookup(Editor hostEditor) {
		Editor editor = myFixture.getEditor();
		Lookup lookup = LookupManager.getActiveLookup(editor);
		if (lookup == null && editor instanceof EditorWindow) {
			lookup = LookupManager.getActiveLookup(((EditorWindow) editor).getDelegate());
		}
		return lookup != null ? lookup : LookupManager.getActiveLookup(hostEditor);
	}

	private Lookup waitForLookupContaining(
			Editor hostEditor,
			String expectedLookup,
			long timeout,
			TimeUnit unit
	) {
		long deadline = System.nanoTime() + unit.toNanos(timeout);
		Lookup lookup = null;
		do {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			lookup = findActiveLookup(hostEditor);
			if (lookup != null && lookup.getItems().stream()
					.anyMatch(item -> expectedLookup.equals(item.getLookupString()))) {
				return lookup;
			}
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return lookup;
			}
		} while (System.nanoTime() < deadline);
		return lookup;
	}
}
