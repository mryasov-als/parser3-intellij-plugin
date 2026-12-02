package ru.artlebedev.parser3.lexer;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * Regression-тесты для code/junction-значений внутри hash-литералов.
 *
 * Семантика фигурного значения основана на parser3/tests/322.html:
 * $.key{code} хранит code/junction, а не строку.
 */
public class Parser3HashCurlyBodyLexerTest {

	@Test
	public void nestedHashCurlyBodyRemainsParserCode() {
		String input = "@main[]\n" +
				"$data[\n" +
				"\t$.message{\n" +
				"\t\tText for $data.title\n" +
				"\t}\n" +
				"]\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "TEMPLATE_DATA", "Text for ");
		assertFalse("Фигурное hash-значение не должно становиться STRING",
				hasToken(tokens, "STRING", "Text for "));
	}

	@Test
	public void ordinaryVariableCurlyBodyInsideSquareRemainsParserCode() {
		// Адаптированный реальный синтаксис из parser3/tests/054.html.
		String input = "@main[]\n" +
				"$outer[\n" +
				"\t$code{Text $value[item]}\n" +
				"]\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "TEMPLATE_DATA", "Text ");
		assertFalse("Обычное фигурное значение внутри [] не должно становиться STRING",
				hasToken(tokens, "STRING", "Text "));
	}

	@Test
	public void nestedHashCurlyBodyWithHtmlBecomesHtmlData() {
		String input = "@main[]\n" +
				"$data[\n" +
				"\t$.html{\n" +
				"\t\tText <strong>tag</strong>\n" +
				"\t}\n" +
				"]\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "HTML_DATA", "<strong>tag</strong>");
		assertFalse("HTML внутри фигурного hash-значения не должен оставаться STRING",
				hasToken(tokens, "STRING", "<strong>tag</strong>"));
	}

	@Test
	public void nestedHashCurlyHtmlDoesNotLeakIntoOuterCode() {
		String input = "@main[]\n" +
				"$data[\n" +
				"\t$.html{\n" +
				"\t\tText <strong>tag\n" +
				"\t}\n" +
				"]\n" +
				"\n" +
				"outside parser text\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "HTML_DATA", "<strong>tag");
		assertHasToken(tokens, "TEMPLATE_DATA", "outside parser text");
		assertFalse("HTML-режим фигурного hash-значения не должен выходить за закрывающую скобку",
				hasToken(tokens, "HTML_DATA", "outside parser text"));
	}

	@Test
	public void nestedHashCurlyBodyDoesNotInheritOuterHtmlMode() {
		String input = "@main[]\n" +
				"<div>outer html</div>\n" +
				"$data[\n" +
				"\t$.code{\n" +
				"\t\tplain junction text\n" +
				"\t}\n" +
				"]\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "HTML_DATA", "<div>outer html</div>");
		assertHasToken(tokens, "TEMPLATE_DATA", "plain junction text");
		assertFalse("Junction без HTML не должен наследовать HTML-режим внешнего метода",
				hasToken(tokens, "HTML_DATA", "plain junction text"));
	}

	@Test
	public void outerHtmlModeResumesAfterNestedHashCurlyBody() {
		String input = "@main[]\n" +
				"<div>before junction</div>\n" +
				"$data[\n" +
				"\t$.html{\n" +
				"\t\t<strong>nested html\n" +
				"\t}\n" +
				"]\n" +
				"<section>after junction</section>\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "HTML_DATA", "<strong>nested html");
		assertHasToken(tokens, "HTML_DATA", "<section>after junction</section>");
	}

	@Test
	public void nestedHashSquareValueWithHtmlStaysString() {
		String input = "@main[]\n" +
				"$data[\n" +
				"\t$.html[\n" +
				"\t\tText <strong>tag</strong>\n" +
				"\t]\n" +
				"]\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "STRING", "<strong>tag</strong>");
		assertFalse("Квадратное hash-значение должно сохранять строковую семантику",
				hasToken(tokens, "HTML_DATA", "<strong>tag</strong>"));
	}

	@Test
	public void ordinaryVariableSquareHtmlDoesNotLeakIntoFollowingTemplateText() {
		String input = "@main[]\n" +
				"$code{<div>first</div>}\n" +
				"outside before square\n\n" +
				"$markup[<div>second</div>]\n" +
				"outside after square\n" +
				"<section>actual output</section>\n";

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertHasToken(tokens, "STRING", "<div>second</div>");
		assertHasToken(tokens, "TEMPLATE_DATA", "outside after square");
		assertFalse("HTML из строкового присваивания не должен включать HTML-режим до конца метода",
				hasToken(tokens, "HTML_DATA", "outside after square"));
		assertHasToken(tokens, "HTML_DATA", "<section>actual output</section>");
	}

	@Test
	public void bracedVariableReferenceKeepsItsOwnTokenStructure() {
		String input = "@main[]\n" +
				"$data[\n" +
				"\t$.title[Item]\n" +
				"]\n" +
				"$text[${data.title}]\n";
		int referenceStart = input.indexOf("${data.title}");

		List<Parser3LexerCore.CoreToken> tokens = tokenize(input);

		assertExactToken(tokens, "DOLLAR_VARIABLE", referenceStart, referenceStart + 1);
		assertExactToken(tokens, "LBRACE", referenceStart + 1, referenceStart + 2);
		assertExactToken(tokens, "VARIABLE", referenceStart + 2, referenceStart + 6);
		assertExactToken(tokens, "DOT", referenceStart + 6, referenceStart + 7);
		assertExactToken(tokens, "VARIABLE", referenceStart + 7, referenceStart + 12);
		assertExactToken(tokens, "RBRACE", referenceStart + 12, referenceStart + 13);
	}

	private static List<Parser3LexerCore.CoreToken> tokenize(String input) {
		System.clearProperty("parser3.lexer.legacy");
		Parser3LexerCore.setUserSqlInjectionPrefixesSupplier(List::of);
		return new Parser3EntityCache().getTokens(input, 0, input.length());
	}

	private static void assertExactToken(
			List<Parser3LexerCore.CoreToken> tokens,
			String type,
			int start,
			int end
	) {
		assertNotNull("Ожидался токен " + type + " в диапазоне [" + start + ", " + end + ")",
				findExactToken(tokens, type, start, end));
	}

	private static void assertHasToken(
			List<Parser3LexerCore.CoreToken> tokens,
			String type,
			String textPart
	) {
		assertNotNull("Ожидался токен " + type + " с текстом: " + textPart,
				findTokenContaining(tokens, type, textPart));
	}

	private static boolean hasToken(
			List<Parser3LexerCore.CoreToken> tokens,
			String type,
			String textPart
	) {
		return findTokenContaining(tokens, type, textPart) != null;
	}

	private static Parser3LexerCore.CoreToken findExactToken(
			List<Parser3LexerCore.CoreToken> tokens,
			String type,
			int start,
			int end
	) {
		for (Parser3LexerCore.CoreToken token : tokens) {
			if (type.equals(token.type) && token.start == start && token.end == end) {
				return token;
			}
		}
		return null;
	}

	private static Parser3LexerCore.CoreToken findTokenContaining(
			List<Parser3LexerCore.CoreToken> tokens,
			String type,
			String textPart
	) {
		for (Parser3LexerCore.CoreToken token : tokens) {
			if (type.equals(token.type)
					&& token.debugText != null
					&& token.debugText.contains(textPart)) {
				return token;
			}
		}
		return null;
	}
}
