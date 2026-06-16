package ru.artlebedev.parser3.editor;

import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import ru.artlebedev.parser3.Parser3TestCase;

import java.awt.datatransfer.StringSelection;

/**
 * Regression-тесты для обработчика вставки Parser3.
 */
public class Parser3PasteHandlerTest extends Parser3TestCase {

	public void testCustomPasteDisabledOutsideWriteAction() {
		assertFalse("Кастомная вставка не должна синхронно запрашивать write action из write-intent paste action",
				Parser3PasteHandler.canUseCustomPasteNow());
	}

	public void testCustomPasteAllowedInsideWriteAction() {
		ApplicationManager.getApplication().runWriteAction(() ->
				assertTrue("Кастомная вставка допустима только когда write access уже получен",
						Parser3PasteHandler.canUseCustomPasteNow())
		);
	}

	public void testPasteKeepsCurrentIndentInsideNestedBlockAfterMultilineCall() {
		createParser3FileWithCaret("paste-indent.p",
				"^deals.foreach[k;v]{\n" +
						"\t$text[s1]\n" +
						"\t$text[$text^#0As2]\n" +
						"\t$text[$text^#0As3]\n" +
						"\t^if(def $a){\n" +
						"\t\t$f[^create_form[\n" +
						"\t\t\t$.options[^hash::create[]]\n" +
						"\t\t;3;$.notCreateLink(true)]]\n" +
						"\t\t<selection>вставить текст</selection>\n" +
						"\t}\n" +
						"}");

		String pastedText = "$text[s1]\n" +
				"$text[$text^#0As2]\n" +
				"$text[$text^#0As3]";
		CopyPasteManager.getInstance().setContents(new StringSelection(pastedText));

		Parser3PasteHandler handler = new Parser3PasteHandler(null);
		ApplicationManager.getApplication().runWriteAction(() ->
				handler.execute(myFixture.getEditor(), null, () -> new StringSelection(pastedText))
		);
		PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

		myFixture.checkResult(
				"^deals.foreach[k;v]{\n" +
						"\t$text[s1]\n" +
						"\t$text[$text^#0As2]\n" +
						"\t$text[$text^#0As3]\n" +
						"\t^if(def $a){\n" +
						"\t\t$f[^create_form[\n" +
						"\t\t\t$.options[^hash::create[]]\n" +
						"\t\t;3;$.notCreateLink(true)]]\n" +
						"\t\t$text[s1]\n" +
						"\t\t$text[$text^#0As2]\n" +
						"\t\t$text[$text^#0As3]\n" +
						"\t}\n" +
						"}"
		);
	}
}
