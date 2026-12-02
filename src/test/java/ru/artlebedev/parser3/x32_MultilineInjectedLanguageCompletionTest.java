package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.lookup.impl.LookupImpl;
import com.intellij.injected.editor.DocumentWindow;
import com.intellij.injected.editor.EditorWindow;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.EditorTestUtil;
import com.intellij.testFramework.TestModeFlags;
import ru.artlebedev.parser3.injector.InjectorUtils;
import ru.artlebedev.parser3.psi.Parser3CssBlock;
import ru.artlebedev.parser3.psi.Parser3HtmlBlock;

import java.util.ArrayList;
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

	public void testCssCompletionKeepsSingleInjectedRootAfterFullDocumentWasRequested() {
		PsiFile configuredFile = createParser3File(
				"css_single_root_after_expression.p",
				"@main[]\n" +
						"<style>\n" +
						"\t.item {\n" +
						"\t\tcolor: red;\n" +
						"\t\t$value\n" +
						"\t\t<caret>\n" +
						"\t}\n" +
						"</style>\n"
		);
		InjectedLanguageManager manager = InjectedLanguageManager.getInstance(getProject());
		PsiFile hostFile = manager.getTopLevelFile(configuredFile);
		List<Parser3CssBlock> cssBlocks = new ArrayList<>();
		for (PsiElement child = hostFile.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child instanceof Parser3CssBlock) {
				cssBlocks.add((Parser3CssBlock) child);
			}
		}
		assertTrue("В fixture должно быть несколько CSS host-ов", cssBlocks.size() >= 2);

		PsiFile firstInjected = getInjectedFile(manager, cssBlocks.get(0));
		Parser3CssBlock caretHost = cssBlocks.get(cssBlocks.size() - 1);
		List<Pair<PsiElement, TextRange>> lateHostInjections = manager.getInjectedPsiFiles(caretHost);
		if (lateHostInjections != null) {
			for (Pair<PsiElement, TextRange> injection : lateHostInjections) {
				assertSame("Поздний CSS host не должен создавать пересекающийся injected-root",
						firstInjected, injection.first.getContainingFile());
			}
		}

		Lookup lookup = typeAndWaitForAutoPopup("bord", "border");
		assertAutoPopupLookup("border", lookup);

		List<PsiFile> cachedCssFiles = manager.getCachedInjectedDocumentsInRange(
				hostFile,
				caretHost.getTextRange()
		).stream()
				.map(document -> PsiDocumentManager.getInstance(getProject()).getCachedPsiFile(document))
				.filter(file -> file != null && "CSS".equals(file.getLanguage().getID()))
				.collect(Collectors.toList());
		assertEquals("Поздний CSS host должен покрываться только одним физическим injected-root",
				1, cachedCssFiles.size());
		assertSame("Физический CSS injected-root не должен подменяться focused-root",
				firstInjected, cachedCssFiles.get(0));
	}

	public void testRegularPsiCopyDoesNotActAsCompletionInjectionHost() {
		PsiFile configuredFile = createParser3File(
				"regular_psi_copy_injection_owner.p",
				"@main[]\n<div>value</div>\n"
		);
		PsiFile hostFile = InjectedLanguageManager.getInstance(getProject()).getTopLevelFile(configuredFile);
		PsiFile copy = (PsiFile) hostFile.copy();
		assertNotSame("Fixture должна создать отдельную PSI-копию", hostFile, copy);
		assertNotSame("Обычная PSI-копия должна ссылаться на original file", copy, copy.getOriginalFile());
		Parser3HtmlBlock copyHost = PsiTreeUtil.findChildOfType(copy, Parser3HtmlBlock.class);
		assertNotNull("В PSI-копии должен сохраниться HTML host", copyHost);

		assertFalse("Обычная PSI-копия не должна отключать first-host fast-path",
				InjectorUtils.isCompletionCopyHost(copyHost));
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

	public void testHtmlCompletionKeepsSingleInjectedRootAfterFullDocumentWasRequested() {
		PsiFile configuredFile = createParser3File(
				"html_single_root_after_assignments.p",
				"@main[]\n" +
						"<div>one</div>\n" +
						"$markup{<div>value</div>}\n" +
						"<div>two</div>\n" +
						"$markup2[<div>value</div>]\n" +
						"<div><caret></div>\n"
		);
		InjectedLanguageManager manager = InjectedLanguageManager.getInstance(getProject());
		PsiFile hostFile = manager.getTopLevelFile(configuredFile);
		List<Parser3HtmlBlock> htmlBlocks = new ArrayList<>();
		for (PsiElement child = hostFile.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child instanceof Parser3HtmlBlock) {
				htmlBlocks.add((Parser3HtmlBlock) child);
			}
		}
		assertTrue("В fixture должно быть несколько HTML host-ов", htmlBlocks.size() >= 2);

		PsiFile firstInjected = getInjectedFile(manager, htmlBlocks.get(0));
		Parser3HtmlBlock caretHost = htmlBlocks.get(htmlBlocks.size() - 1);

		Lookup lookup = typeAndWaitForAutoPopup("<stro", "strong");
		assertAutoPopupLookup("strong", lookup);

		List<DocumentWindow> cachedDocuments = manager.getCachedInjectedDocumentsInRange(
				hostFile,
				caretHost.getTextRange()
		);
		assertEquals("Поздний HTML host должен покрываться только одним физическим injected-root",
				1, cachedDocuments.size());
		PsiFile cachedInjected = PsiDocumentManager.getInstance(getProject())
				.getCachedPsiFile(cachedDocuments.get(0));
		assertSame("Физический HTML injected-root не должен подменяться focused-root",
				firstInjected, cachedInjected);
	}

	public void testParser3CompletionInsideCurlyAssignmentDoesNotInjectUnrelatedOuterHtmlHosts() {
		assertCompletionContains(
				"parser3_completion_inside_curly_assignment.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[test]\n" +
						"]\n" +
						"<div>outside</div>\n" +
						"$markup{\n" +
						"\t$data.na<caret>\n" +
						"}\n",
				"name"
		);
	}

	public void testCompletionCopyDummyHostDoesNotRegisterUnrelatedHtmlParts() {
		PsiFile configuredFile = createParser3File(
				"completion_copy_dummy_host.p",
				"@main[]\n" +
						"<div>outside</div>\n" +
						"^if(\n" +
						"\t" + CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED + "\n"
		);
		InjectedLanguageManager manager = InjectedLanguageManager.getInstance(getProject());
		PsiFile hostFile = manager.getTopLevelFile(configuredFile);
		PsiFile completionCopy = (PsiFile) hostFile.copy();
		Parser3HtmlBlock dummyHost = PsiTreeUtil.findChildrenOfType(completionCopy, Parser3HtmlBlock.class).stream()
				.filter(block -> block.getText().contains(CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion-копия должна содержать dummy HTML host", dummyHost);
		assertTrue("Dummy host должен распознаваться как completion-копия",
				InjectorUtils.isCompletionCopyHost(dummyHost));

		List<Pair<PsiElement, TextRange>> injected = manager.getInjectedPsiFiles(dummyHost);
		assertTrue("Dummy host внутри Parser3-кода не должен получать чужую HTML-инъекцию",
				injected == null || injected.isEmpty());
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

	public void testHtmlAutoPopupConfidenceIgnoresParser3LessThanOperator() {
		assertParser3AutoPopupConfidence(
				"html_autopopup_after_less_than_operator.p",
				"@main[]\n^if($left < $right){\n\ttext<caret>\n}\n",
				com.intellij.util.ThreeState.YES
		);
	}

	public void testHtmlAutoPopupConfidenceIgnoresPlainText() {
		assertParser3AutoPopupConfidence(
				"html_plain_text_autopopup_confidence.p",
				"@main[]\n<div>text<caret></div>\n",
				com.intellij.util.ThreeState.YES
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
		Lookup lookup = typeAndWaitForAutoPopup(typedText, expectedLookup);
		assertAutoPopupLookup(expectedLookup, lookup);
	}

	private Lookup typeAndWaitForAutoPopup(String typedText, String expectedLookup) {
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

		return waitForLookupContaining(hostEditor, expectedLookup, 5, TimeUnit.SECONDS);
	}

	private void assertAutoPopupLookup(String expectedLookup, Lookup lookup) {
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

	private void assertParser3AutoPopupConfidence(
			String fileName,
			String content,
			com.intellij.util.ThreeState expected
	) {
		PsiFile configuredFile = createParser3File(fileName, content);
		InjectedLanguageManager manager = InjectedLanguageManager.getInstance(getProject());
		PsiFile hostFile = manager.getTopLevelFile(configuredFile);
		int hostOffset = myFixture.getEditor().getCaretModel().getOffset();
		if (myFixture.getEditor().getDocument() instanceof DocumentWindow) {
			hostOffset = ((DocumentWindow) myFixture.getEditor().getDocument()).injectedToHost(hostOffset);
		}
		PsiElement contextElement = hostFile.findElementAt(Math.max(0, hostOffset - 1));
		assertNotNull("В Parser3 host-файле должен быть PSI element перед caret", contextElement);

		com.intellij.util.ThreeState actual = new ru.artlebedev.parser3.lang.Parser3CompletionConfidence()
				.shouldSkipAutopopup(contextElement, hostFile, hostOffset);
		assertEquals("HTML auto-popup gate должен вернуть ожидаемое решение", expected, actual);
	}

	private Lookup findActiveLookup(Editor hostEditor) {
		Editor editor = myFixture.getEditor();
		Lookup lookup = LookupManager.getActiveLookup(editor);
		if (lookup == null && editor instanceof EditorWindow) {
			lookup = LookupManager.getActiveLookup(((EditorWindow) editor).getDelegate());
		}
		return lookup != null ? lookup : LookupManager.getActiveLookup(hostEditor);
	}

	private <T extends PsiLanguageInjectionHost> PsiFile getInjectedFile(
			InjectedLanguageManager manager,
			T host
	) {
		List<Pair<PsiElement, TextRange>> injected = manager.getInjectedPsiFiles(host);
		assertNotNull("Для host-а должен существовать injected-файл", injected);
		assertFalse("Для host-а должен существовать injected-root", injected.isEmpty());
		return injected.get(0).first.getContainingFile();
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
