package ru.artlebedev.parser3.lexer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Regression-тесты восстановления парных скобок рядом с кавычками.
 */
public class Parser3BracketQuoteRecoveryTest {

	@Test
	public void unpairedQuoteInsideJunctionDoesNotHideClosingBrace() {
		String input = "$.message{Text with a quote \" and tag}";
		int open = input.indexOf('{');

		assertEquals(input.lastIndexOf('}'),
				Parser3LexerUtils.findMatchingCodeBrace(input, open, input.length()));
	}

	@Test
	public void unpairedQuoteInsideNestedJunctionDoesNotHideOuterSquareBracket() {
		String input = "$data[\n" +
				"\t$.message{Text with a quote \"}\n" +
				"]";
		int open = input.indexOf('[');

		assertEquals(input.lastIndexOf(']'),
				Parser3LexerUtils.findMatchingCodeSquareBracket(input, open, input.length()));
	}

	@Test
	public void quotedSquareBracketInsideExpressionDoesNotCloseOuterSquareBracket() {
		String input = "$data[^if($value eq \"]\"){ok}]";
		int open = input.indexOf('[');

		assertEquals(input.lastIndexOf(']'),
				Parser3LexerUtils.findMatchingCodeSquareBracket(input, open, input.length()));
	}

	@Test
	public void quotedBraceInsideExpressionDoesNotCloseOuterJunction() {
		String input = "$code{^if($value eq \"}\"){ok}}";
		int open = input.indexOf('{');

		assertEquals(input.lastIndexOf('}'),
				Parser3LexerUtils.findMatchingCodeBrace(input, open, input.length()));
	}

	@Test
	public void genericMatcherKeepsQuotedBraceInsideSqlText() {
		String input = "{field = '}', next = 1}";

		assertEquals(input.lastIndexOf('}'),
				Parser3LexerUtils.findMatchingBrace(input, 0, input.length()));
	}
}
