package ru.artlebedev.parser3.utils;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Собирает статические HTML-имена полей формы из текста одного Parser3-файла.
 */
public final class Parser3FormFieldNameExtractor {

	private static final Set<String> FORM_CONTROL_TAGS =
			Set.of("input", "select", "textarea", "button");

	private Parser3FormFieldNameExtractor() {
	}

	public static @NotNull Set<String> collect(@NotNull CharSequence text) {
		LinkedHashSet<String> result = new LinkedHashSet<>();
		int offset = 0;
		while (offset < text.length()) {
			if (startsWith(text, offset, "<!--")) {
				offset = skipUntil(text, offset + 4, "-->");
				continue;
			}
			if (text.charAt(offset) == '#' && isLineCommentStart(text, offset)) {
				offset = skipLine(text, offset + 1);
				continue;
			}
			if (startsWith(text, offset, "^rem{")) {
				offset = skipRemBlock(text, offset + 5);
				continue;
			}
			if (text.charAt(offset) == '<') {
				offset = parseTag(text, offset, result);
				continue;
			}
			offset++;
		}
		return Collections.unmodifiableSet(result);
	}

	private static int parseTag(
			@NotNull CharSequence text,
			int tagStart,
			@NotNull Set<String> result
	) {
		int offset = tagStart + 1;
		if (offset >= text.length()) {
			return text.length();
		}
		char first = text.charAt(offset);
		if (first == '/' || first == '!' || first == '?') {
			return skipTag(text, offset + 1);
		}

		int tagNameStart = offset;
		while (offset < text.length() && isTagNameChar(text.charAt(offset))) {
			offset++;
		}
		if (offset == tagNameStart) {
			return tagStart + 1;
		}

		String tagName = text.subSequence(tagNameStart, offset).toString()
				.toLowerCase(java.util.Locale.ROOT);
		if (!FORM_CONTROL_TAGS.contains(tagName)) {
			return skipTag(text, offset);
		}

		while (offset < text.length()) {
			offset = skipWhitespace(text, offset);
			if (offset >= text.length()) {
				return text.length();
			}
			char ch = text.charAt(offset);
			if (ch == '>') {
				return offset + 1;
			}
			if (ch == '/' && offset + 1 < text.length() && text.charAt(offset + 1) == '>') {
				return offset + 2;
			}

			int attributeStart = offset;
			while (offset < text.length() && isAttributeNameChar(text.charAt(offset))) {
				offset++;
			}
			if (offset == attributeStart) {
				offset++;
				continue;
			}

			String attributeName = text.subSequence(attributeStart, offset).toString();
			offset = skipWhitespace(text, offset);
			if (offset >= text.length() || text.charAt(offset) != '=') {
				continue;
			}
			offset = skipWhitespace(text, offset + 1);
			AttributeValue value = readAttributeValue(text, offset);
			if (value == null) {
				continue;
			}
			offset = value.endOffset;
			if ("name".equalsIgnoreCase(attributeName)) {
				String lookupName = normalizeLookupName(value.text);
				if (lookupName != null) {
					result.add(lookupName);
				}
			}
		}
		return text.length();
	}

	private static @Nullable AttributeValue readAttributeValue(
			@NotNull CharSequence text,
			int offset
	) {
		if (offset >= text.length()) {
			return null;
		}
		char first = text.charAt(offset);
		if (first == '"' || first == '\'') {
			int valueStart = offset + 1;
			int end = valueStart;
			while (end < text.length() && text.charAt(end) != first) {
				end++;
			}
			return new AttributeValue(
					text.subSequence(valueStart, end).toString(),
					end < text.length() ? end + 1 : end
			);
		}

		int end = offset;
		while (end < text.length()) {
			char ch = text.charAt(end);
			if (Character.isWhitespace(ch) || ch == '>' || ch == '/') {
				break;
			}
			end++;
		}
		if (end == offset) {
			return null;
		}
		return new AttributeValue(text.subSequence(offset, end).toString(), end);
	}

	private static @Nullable String normalizeLookupName(@NotNull String value) {
		String trimmed = value.trim();
		if (trimmed.isEmpty() || trimmed.indexOf('$') >= 0 || trimmed.indexOf('^') >= 0) {
			return null;
		}
		if (Parser3IdentifierUtils.isIdentifierStart(trimmed.charAt(0))) {
			boolean plainName = true;
			for (int i = 1; i < trimmed.length(); i++) {
				if (!Parser3IdentifierUtils.isVariableIdentifierChar(trimmed.charAt(i))) {
					plainName = false;
					break;
				}
			}
			if (plainName) {
				return trimmed;
			}
		}
		return "[" + trimmed + "]";
	}

	private static int skipTag(@NotNull CharSequence text, int offset) {
		char quote = 0;
		while (offset < text.length()) {
			char ch = text.charAt(offset++);
			if (quote != 0) {
				if (ch == quote) {
					quote = 0;
				}
				continue;
			}
			if (ch == '"' || ch == '\'') {
				quote = ch;
			} else if (ch == '>') {
				break;
			}
		}
		return offset;
	}

	private static int skipRemBlock(@NotNull CharSequence text, int offset) {
		int depth = 1;
		while (offset < text.length() && depth > 0) {
			char ch = text.charAt(offset);
			if (!isEscapedByCaret(text, offset)) {
				if (ch == '{') {
					depth++;
				} else if (ch == '}') {
					depth--;
				}
			}
			offset++;
		}
		return offset;
	}

	private static boolean isEscapedByCaret(@NotNull CharSequence text, int offset) {
		int carets = 0;
		for (int i = offset - 1; i >= 0 && text.charAt(i) == '^'; i--) {
			carets++;
		}
		return (carets & 1) != 0;
	}

	private static boolean isLineCommentStart(@NotNull CharSequence text, int offset) {
		for (int i = offset - 1; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '\n' || ch == '\r') {
				return true;
			}
			if (!Character.isWhitespace(ch)) {
				return false;
			}
		}
		return true;
	}

	private static int skipLine(@NotNull CharSequence text, int offset) {
		while (offset < text.length()) {
			char ch = text.charAt(offset++);
			if (ch == '\n' || ch == '\r') {
				break;
			}
		}
		return offset;
	}

	private static int skipUntil(
			@NotNull CharSequence text,
			int offset,
			@NotNull String suffix
	) {
		while (offset < text.length() && !startsWith(text, offset, suffix)) {
			offset++;
		}
		return Math.min(text.length(), offset + suffix.length());
	}

	private static int skipWhitespace(@NotNull CharSequence text, int offset) {
		while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) {
			offset++;
		}
		return offset;
	}

	private static boolean isTagNameChar(char ch) {
		return Character.isLetterOrDigit(ch) || ch == '-' || ch == ':';
	}

	private static boolean isAttributeNameChar(char ch) {
		return Character.isLetterOrDigit(ch) || ch == '-' || ch == '_' || ch == ':';
	}

	private static boolean startsWith(
			@NotNull CharSequence text,
			int offset,
			@NotNull String expected
	) {
		if (offset < 0 || offset + expected.length() > text.length()) {
			return false;
		}
		for (int i = 0; i < expected.length(); i++) {
			if (text.charAt(offset + i) != expected.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	private static final class AttributeValue {
		private final @NotNull String text;
		private final int endOffset;

		private AttributeValue(@NotNull String text, int endOffset) {
			this.text = text;
			this.endOffset = endOffset;
		}
	}
}
