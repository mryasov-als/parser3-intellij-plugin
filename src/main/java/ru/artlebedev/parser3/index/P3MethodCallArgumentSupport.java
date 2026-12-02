package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Единый разбор позиционных аргументов вызова Parser3-метода.
 */
final class P3MethodCallArgumentSupport {
	private P3MethodCallArgumentSupport() {
	}

	static @Nullable ArgumentRange findArgumentRange(
			@NotNull String text,
			@NotNull P3MethodCallFileIndex.MethodCallInfo callInfo,
			int argumentIndex
	) {
		int openBracket = findOpenBracket(text, callInfo);
		if (openBracket < 0) return null;
		List<ArgumentRange> ranges = findConsecutiveArgumentRanges(text, openBracket);
		return argumentIndex >= 0 && argumentIndex < ranges.size()
				? ranges.get(argumentIndex)
				: null;
	}

	static int findOpenBracket(
			@NotNull String text,
			@NotNull P3MethodCallFileIndex.MethodCallInfo callInfo
	) {
		char open = callInfo.bracketType.getOpen().charAt(0);
		int limit = Math.min(text.length(), callInfo.offset + 2048);
		for (int i = Math.max(0, callInfo.offset); i < limit; i++) {
			if (text.charAt(i) == open) return i;
		}
		return -1;
	}

	static @NotNull List<ArgumentRange> findConsecutiveArgumentRanges(
			@NotNull String text,
			int firstOpenBracket
	) {
		List<ArgumentRange> result = new ArrayList<>();
		int openBracket = firstOpenBracket;
		for (int group = 0; group < 16 && openBracket < text.length(); group++) {
			char open = text.charAt(openBracket);
			if (open != '[' && open != '(' && open != '{') break;
			int closeBracket = P3VariableParser.findMatchingBracket(
					text,
					openBracket,
					text.length(),
					open);
			if (closeBracket < 0) break;
			List<ArgumentRange> groupRanges = open == '{'
					? List.of(new ArgumentRange(openBracket + 1, closeBracket, open))
					: findTopLevelArgumentRanges(text, openBracket + 1, closeBracket);
			if (groupRanges.size() != 1
					|| groupRanges.get(0).start < groupRanges.get(0).end) {
				result.addAll(groupRanges);
			}
			int next = closeBracket + 1;
			while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
			if (next >= text.length()) break;
			char nextChar = text.charAt(next);
			if (nextChar != '[' && nextChar != '(' && nextChar != '{') break;
			openBracket = next;
		}
		return result;
	}

	private static @NotNull List<ArgumentRange> findTopLevelArgumentRanges(
			@NotNull String text,
			int from,
			int to
	) {
		List<ArgumentRange> result = new ArrayList<>();
		int argumentStart = from;
		int depth = 0;
		for (int i = from; i <= to; i++) {
			boolean atEnd = i == to;
			char c = atEnd ? ';' : text.charAt(i);
			if (!atEnd && ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, i)) {
				continue;
			}
			if (!atEnd && (c == '[' || c == '(' || c == '{')) {
				depth++;
			} else if (!atEnd && (c == ']' || c == ')' || c == '}')) {
				depth = Math.max(0, depth - 1);
			}
			if (atEnd || (c == ';' && depth == 0)) {
				result.add(trimArgumentRange(text, argumentStart, i, text.charAt(from - 1)));
				argumentStart = i + 1;
			}
		}
		return result;
	}

	private static @NotNull ArgumentRange trimArgumentRange(
			@NotNull String text,
			int from,
			int to,
			char openingBracket
	) {
		while (from < to && Character.isWhitespace(text.charAt(from))) from++;
		while (to > from && Character.isWhitespace(text.charAt(to - 1))) to--;
		return new ArgumentRange(from, to, openingBracket);
	}

	static final class ArgumentRange {
		final int start;
		final int end;
		final char openingBracket;

		ArgumentRange(int start, int end, char openingBracket) {
			this.start = start;
			this.end = end;
			this.openingBracket = openingBracket;
		}
	}
}
