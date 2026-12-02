package ru.artlebedev.parser3.utils;

import org.jetbrains.annotations.NotNull;

/**
 * Общие правила для хвоста переменной в completion и индексировании цепочек.
 *
 * Под "хвостом" понимается часть после курсора или после уже распознанной цепочки:
 * - для InsertHandler это остаток старого имени, который нужно удалить;
 * - для парсера это символы, которыми считается завершённым чтение $var.a.b.
 */
public final class Parser3VariableTailUtils {

	private Parser3VariableTailUtils() {
	}

	public static boolean isVariableIdentifierChar(char ch) {
		return Parser3IdentifierUtils.isVariableIdentifierChar(ch);
	}

	public static int skipIdentifierChars(@NotNull CharSequence text, int from, int limit) {
		int i = from;
		while (i < limit && isVariableIdentifierChar(text.charAt(i))) {
			i++;
		}
		return i;
	}

	public static boolean isTailStopChar(char ch) {
		return !isVariableIdentifierChar(ch);
	}

	public static boolean hasCompletedReadChainTerminator(
			@NotNull CharSequence text,
			int from,
			int limit,
			int dotChainSize
	) {
		return hasCompletedReadChainTerminator(
				text,
				from,
				limit,
				dotChainSize,
				false
		);
	}

	public static boolean hasCompletedReadChainTerminator(
			@NotNull CharSequence text,
			int from,
			int limit,
			int dotChainSize,
			boolean acceptFinalLineBreak
	) {
		int pos = from;
		boolean hasHorizontalWhitespaceTerminator = false;
		boolean hasLineBreak = false;
		while (pos < limit && Character.isWhitespace(text.charAt(pos))) {
			char whitespace = text.charAt(pos);
			if (isLineBreak(whitespace)) {
				hasLineBreak = true;
			} else if (isHorizontalWhitespace(whitespace)) {
				hasHorizontalWhitespaceTerminator = true;
			}
			pos++;
		}

		if (acceptFinalLineBreak && hasLineBreak) {
			return true;
		}
		if (pos >= limit) {
			// Без явного завершающего символа цепочку не фиксируем:
			// иначе недописанный хвост на последней строке попадает в completion сам на себя.
			return false;
		}

		char ch = text.charAt(pos);
		if (hasHorizontalWhitespaceTerminator && !hasLineBreak) return true;
		if (ch == '-') return true;
		if (isTailStopChar(ch)) return true;
		if (!Parser3IdentifierUtils.isIdentifierStart(ch)) return false;

		int wordEnd = pos + 1;
		while (wordEnd < limit && isVariableIdentifierChar(text.charAt(wordEnd))) {
			wordEnd++;
		}
		return isParser3WordOperator(text.subSequence(pos, wordEnd).toString());
	}

	private static boolean isParser3WordOperator(@NotNull String word) {
		return "def".equals(word)
				|| "is".equals(word)
				|| "eq".equals(word)
				|| "ne".equals(word)
				|| "lt".equals(word)
				|| "gt".equals(word)
				|| "le".equals(word)
				|| "ge".equals(word)
				|| "in".equals(word);
	}

	private static boolean isHorizontalWhitespace(char ch) {
		return ch == ' ' || ch == '\t' || ch == '\f';
	}

	private static boolean isLineBreak(char ch) {
		return ch == '\n' || ch == '\r';
	}
}
