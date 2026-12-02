package ru.artlebedev.parser3.completion;

import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.editor.Document;
import com.intellij.codeInsight.completion.PrefixMatcher;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3SegmentAccessKind;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.lexer.Parser3LexerCore;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.Parser3VariableTailUtils;

/**
 * Общие утилиты для completion в Parser3.
 */
public final class P3CompletionUtils {

	private P3CompletionUtils() {}
	private static final int MAX_HTML_CSS_AUTO_POPUP_LOOKBACK = 65536;

	private static final String[] SQL_KEYWORDS = {
			"SELECT", "FROM", "WHERE", "AND", "OR", "ORDER", "GROUP", "BY", "HAVING", "LIMIT",
			"JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "IN", "IS", "NOT", "NULL",
			"AS", "INSERT", "UPDATE", "DELETE", "VALUES", "SET"
	};

	public static boolean isHtmlAutoPopupContext(@NotNull CharSequence text, int offset) {
		return isFirstHtmlIdentifierCharacter(text, offset) && isInsideHtmlTag(text, offset);
	}

	public static boolean isHtmlAutoPopupPrefixContext(@NotNull CharSequence text, int offset) {
		return hasLetterBeforeOffset(text, offset) && isInsideHtmlTag(text, offset);
	}

	public static boolean isCssAutoPopupContext(@NotNull CharSequence text, int offset) {
		return isFirstCssIdentifierCharacter(text, offset) && isInsideStyleBlock(text, offset);
	}

	public static boolean isCssAutoPopupPrefixContext(@NotNull CharSequence text, int offset) {
		return hasLetterBeforeOffset(text, offset);
	}

	public static boolean isFirstCssIdentifierCharacter(@NotNull CharSequence text, int offset) {
		int typedOffset = offset - 1;
		if (typedOffset < 0 || typedOffset >= text.length()
				|| !Character.isLetter(text.charAt(typedOffset))) {
			return false;
		}
		if (typedOffset == 0) {
			return true;
		}
		char previous = text.charAt(typedOffset - 1);
		return !Character.isLetterOrDigit(previous) && previous != '_' && previous != '-';
	}

	private static boolean isFirstHtmlIdentifierCharacter(@NotNull CharSequence text, int offset) {
		int typedOffset = offset - 1;
		if (!hasLetterBeforeOffset(text, offset)) {
			return false;
		}
		return typedOffset == 0 || !isHtmlTagNameCharacter(text.charAt(typedOffset - 1));
	}

	private static boolean hasLetterBeforeOffset(@NotNull CharSequence text, int offset) {
		int typedOffset = offset - 1;
		return typedOffset >= 0 && typedOffset < text.length()
				&& Character.isLetter(text.charAt(typedOffset));
	}

	private static boolean isInsideHtmlTag(@NotNull CharSequence text, int offset) {
		int start = Math.max(0, offset - MAX_HTML_CSS_AUTO_POPUP_LOOKBACK);
		char quote = 0;
		for (int i = Math.min(offset - 2, text.length() - 1); i >= start; i--) {
			char c = text.charAt(i);
			if (quote != 0) {
				if (c == quote && (i == 0 || text.charAt(i - 1) != '\\')) {
					quote = 0;
				}
			} else if (c == '\'' || c == '"') {
				quote = c;
			} else if (c == '>') {
				return false;
			} else if (c == '<') {
				return true;
			}
		}
		return false;
	}

	private static boolean isHtmlTagNameCharacter(char c) {
		return Character.isLetterOrDigit(c) || c == '-' || c == ':';
	}

	private static boolean isInsideStyleBlock(@NotNull CharSequence text, int offset) {
		int start = Math.max(0, offset - MAX_HTML_CSS_AUTO_POPUP_LOOKBACK);
		for (int i = Math.min(offset - 1, text.length() - 1); i >= start; i--) {
			if (text.charAt(i) != '<') {
				continue;
			}
			if (regionMatchesIgnoreCase(text, i, "</style")) {
				return false;
			}
			if (regionMatchesIgnoreCase(text, i, "<style")) {
				return true;
			}
		}
		return false;
	}

	private static boolean regionMatchesIgnoreCase(
			@NotNull CharSequence text,
			int offset,
			@NotNull String expected
	) {
		if (offset < 0 || offset + expected.length() > text.length()) {
			return false;
		}
		for (int i = 0; i < expected.length(); i++) {
			if (Character.toLowerCase(text.charAt(offset + i)) != expected.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	public static boolean isSqlKeywordAutoPopupContext(@NotNull CharSequence text, int offset) {
		return isInsideSqlInjectionCallBody(text, offset)
				&& !isParser3AutoPopupPrefixContext(text, offset)
				&& !isEmbeddedParser3CallInsideSql(text, offset)
				&& !isInsideParser3PrefixInSql(text, offset);
	}

	public static void addSqlKeywordCompletions(
			@NotNull CompletionResultSet result,
			@NotNull CharSequence text,
			int offset
	) {
		String prefix = extractIdentifierPrefix(text, offset);
		CompletionResultSet sqlResult = makeCaseInsensitive(result.withPrefixMatcher(prefix));
		for (String keyword : SQL_KEYWORDS) {
			sqlResult.addElement(PrioritizedLookupElement.withPriority(
					LookupElementBuilder.create(keyword).withBoldness(true),
					50.0
			));
		}
	}

	public static final class HashDeleteKeyContext {
		public final @NotNull String receiverChain;
		public final @NotNull String prefix;
		public final int receiverStartOffset;

		private HashDeleteKeyContext(@NotNull String receiverChain, @NotNull String prefix, int receiverStartOffset) {
			this.receiverChain = receiverChain;
			this.prefix = prefix;
			this.receiverStartOffset = receiverStartOffset;
		}
	}

	/**
	 * Методы, которые не вызываются явно и не должны показываться в автокомплите.
	 */
	private static final java.util.Set<String> UNCALLABLE_METHODS = java.util.Set.of(
			"auto", "conf", "main", "unhandled_exception"
	);

	/**
	 * Проверяет, что метод не должен показываться в автокомплите вызовов.
	 */
	public static boolean isUncallableMethod(@NotNull String methodName) {
		return UNCALLABLE_METHODS.contains(methodName);
	}

	/**
	 * Делает CompletionResultSet регистронезависимым.
	 */
	public static @NotNull CompletionResultSet makeCaseInsensitive(@NotNull CompletionResultSet result) {
		PrefixMatcher original = result.getPrefixMatcher();
		return result.withPrefixMatcher(createCaseInsensitiveMatcher(original.getPrefix()));
	}

	private static @NotNull PrefixMatcher createCaseInsensitiveMatcher(@NotNull String prefix) {
		return new PrefixMatcher(prefix) {
			@Override
			public boolean prefixMatches(@NotNull String name) {
				String p = getPrefix().toLowerCase(java.util.Locale.ROOT);
				String n = name.toLowerCase(java.util.Locale.ROOT);
				if (p.isEmpty()) return true;
				return n.startsWith(p);
			}

			@Override
			public @NotNull PrefixMatcher cloneWithPrefix(@NotNull String newPrefix) {
				return createCaseInsensitiveMatcher(newPrefix);
			}
		};
	}

	public static boolean matchesAnyLookup(
			@NotNull PrefixMatcher matcher,
			@NotNull String... lookupStrings
	) {
		for (String lookupString : lookupStrings) {
			if (matcher.prefixMatches(lookupString)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Проверяет, является ли символ частью идентификатора переменной Parser3.
	 * Идентификатор: буквы, цифры, '_', '-'.
	 */
	public static boolean isVarIdentChar(char c) {
		return Parser3VariableTailUtils.isVariableIdentifierChar(c);
	}

	/**
	 * Пропускает символы идентификатора начиная с позиции from.
	 * Возвращает позицию первого не-идентификаторного символа.
	 */
	public static int skipIdentifierChars(@NotNull CharSequence text, int from, int limit) {
		return Parser3VariableTailUtils.skipIdentifierChars(text, from, limit);
	}

	/**
	 * Проверяет, что символ обрывает префикс метода при обратном поиске ^.
	 */
	public static boolean isMethodPrefixStopChar(char ch) {
		if (Character.isWhitespace(ch)) return true;
		return switch (ch) {
			case '$', '/', '\\', '&', '|', '=', '+', '*', ',', ';', '<', '>', '!', '?', '"', '\'', '`' -> true;
			default -> false;
		};
	}

	/**
	 * Проверяет, есть ли в диапазоне символ, обрывающий префикс метода.
	 */
	public static boolean hasMethodPrefixStopChar(@NotNull CharSequence text, int from, int to) {
		int start = Math.max(0, from);
		int end = Math.min(text.length(), to);
		for (int i = start; i < end; i++) {
			if (isMethodPrefixStopChar(text.charAt(i))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Определяет контекст аргумента ключа в ^хеш.delete[...].
	 * В этом месте нужны ключи receiver-цепочки, а не методы или переменные.
	 */
	public static @Nullable HashDeleteKeyContext detectHashDeleteKeyContext(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int openOffset = findCurrentArgumentOpeningBracket(text, safeOffset);
		if (openOffset < 0) return null;

		int methodEnd = openOffset;
		while (methodEnd > 0 && Character.isWhitespace(text.charAt(methodEnd - 1))) {
			methodEnd--;
		}
		int methodStart = methodEnd;
		while (methodStart > 0 && isVarIdentChar(text.charAt(methodStart - 1))) {
			methodStart--;
		}
		if (methodStart == methodEnd) return null;
		if (!"delete".contentEquals(text.subSequence(methodStart, methodEnd))) return null;

		int dotOffset = methodStart - 1;
		if (dotOffset < 0 || text.charAt(dotOffset) != '.') return null;

		int caretOffset = findReceiverCaret(text, dotOffset);
		if (caretOffset < 0) return null;

		String receiverChain = text.subSequence(caretOffset + 1, dotOffset).toString().trim();
		if (receiverChain.isEmpty()) return null;
		if (receiverChain.contains("IntellijIdeaRulezzz")) return null;

		String prefix = extractHashDeleteKeyPrefix(text, openOffset + 1, safeOffset);
		if (prefix == null) return null;

		return new HashDeleteKeyContext(receiverChain, prefix, caretOffset);
	}

	public static boolean isHashDeleteKeyContext(@NotNull CharSequence text, int offset) {
		return detectHashDeleteKeyContext(text, offset) != null;
	}

	/**
	 * Проверяет, что пользователь вручную набирает точку после Parser3-переменной.
	 * В этом месте нужно открыть следующий popup с ключами/методами сразу после вставки точки.
	 */
	public static boolean shouldAutoPopupVariableDot(@NotNull CharSequence text, int offset, char typedChar) {
		if (typedChar != '.') return false;
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset == 0) return false;
		int receiverEnd = safeOffset;
		if (safeOffset > 0 && text.charAt(safeOffset - 1) == '.') {
			receiverEnd = safeOffset - 1;
		}
		if (receiverEnd == 0) return false;

		int start = findDollarVariableStartBeforeDot(text, receiverEnd);
		if (start < 0 || start >= receiverEnd) return false;
		if (start > 0 && text.charAt(start - 1) == '^') return false;

		String receiver = text.subSequence(start + 1, receiverEnd).toString();
		// $. начинает inline hash: тот же триггер нужен до ввода первого символа ключа.
		if (receiver.isEmpty()) return true;
		if (receiver.contains("IntellijIdeaRulezzz")) return false;
		if (receiver.endsWith(".")) return false;

		if (receiver.startsWith("{")) {
			receiver = receiver.substring(1);
		}
		if (receiver.isEmpty()) return false;

		return isValidDollarVariableReceiver(receiver);
	}

	/**
	 * Проверяет, что пользователь печатает имя Parser3-переменной после $.
	 * Нужно для повторного запуска auto-popup при быстром вводе, когда popup после $ ещё не успел открыться.
	 */
	public static boolean shouldAutoPopupDollarVariablePrefix(@NotNull CharSequence text, int offset, char typedChar) {
		if (!isVarIdentChar(typedChar)) return false;
		return isDollarVariablePrefixCompletionContext(text, offset);
	}

	/**
	 * Проверяет, что completion вызван внутри префикса Parser3-переменной:
	 * $admin, $self.admin, $MAIN:admin, ${admin.
	 * В этом контексте пользовательские шаблоны добавлять нельзя, иначе они смешиваются
	 * с реальными переменными и могут ранжироваться выше нужного варианта.
	 */
	public static boolean isDollarVariablePrefixCompletionContext(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset == 0) return false;
		int searchStart = Math.max(0, safeOffset - 80);
		for (int i = safeOffset - 1; i >= searchStart; i--) {
			char ch = text.charAt(i);
			if (isVarIdentChar(ch) || ch == '.' || ch == ':') {
				continue;
			}
			if (ch == '$') {
				if (i > 0 && text.charAt(i - 1) == '^') return false;
				if (isBuiltinStaticPropertyPrefixTail(text, i + 1, safeOffset)) return false;
				return isValidDollarVariablePrefixTail(text, i + 1, safeOffset);
			}
			if (ch == '{' && i > 0 && text.charAt(i - 1) == '$') {
				if (i > 1 && text.charAt(i - 2) == '^') return false;
				if (isBuiltinStaticPropertyPrefixTail(text, i + 1, safeOffset)) return false;
				return isValidDollarVariablePrefixTail(text, i + 1, safeOffset);
			}
			return false;
		}
		return false;
	}

	private static boolean isBuiltinStaticPropertyPrefixTail(@NotNull CharSequence text, int from, int to) {
		int colon = -1;
		for (int i = from; i < to; i++) {
			if (text.charAt(i) == ':') {
				colon = i;
				break;
			}
		}
		if (colon <= from) return false;
		String className = text.subSequence(from, colon).toString();
		return ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(className)
				&& ru.artlebedev.parser3.lang.Parser3BuiltinMethods.supportsStaticPropertyAccess(className);
	}

	/**
	 * Проверяет статический receiver перед вставкой двоеточия.
	 * Для `$Class` достаточно синтаксического контекста; `^Class` остаётся ограничен встроенными свойствами,
	 * потому что пользовательские методы обрабатывает отдельный method completion.
	 */
	public static boolean shouldScheduleStaticPropertyAutoPopupBeforeInsert(
			@NotNull CharSequence text,
			int offset,
			char typedChar
	) {
		if (typedChar != ':') return false;
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int classStart = safeOffset;
		while (classStart > 0 && isVarIdentChar(text.charAt(classStart - 1))) {
			classStart--;
		}
		if (isDollarStaticPropertyReceiver(text, classStart, safeOffset)) {
			return true;
		}
		return isBuiltinStaticPropertyReceiver(text, classStart, safeOffset);
	}

	public static boolean isDollarStaticPropertyPrefixCompletionContext(
			@NotNull CharSequence text,
			int offset
	) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int propertyStart = safeOffset;
		while (propertyStart > 0 && isVarIdentChar(text.charAt(propertyStart - 1))) {
			propertyStart--;
		}
		if (propertyStart <= 0 || text.charAt(propertyStart - 1) != ':') return false;

		int classEnd = propertyStart - 1;
		int classStart = classEnd;
		while (classStart > 0 && isVarIdentChar(text.charAt(classStart - 1))) {
			classStart--;
		}
		return isDollarStaticPropertyReceiver(text, classStart, classEnd);
	}

	private static boolean isDollarStaticPropertyReceiver(
			@NotNull CharSequence text,
			int classStart,
			int classEnd
	) {
		if (classStart >= classEnd || classStart <= 0) return false;
		int receiverStart = classStart - 1;
		char receiverChar = text.charAt(receiverStart);
		return receiverChar == '$'
				|| receiverChar == '{'
				&& receiverStart > 0
				&& text.charAt(receiverStart - 1) == '$';
	}

	/**
	 * Проверяет префикс свойства встроенного класса после вставки двоеточия.
	 */
	public static boolean isBuiltinStaticPropertyPrefixCompletionContext(
			@NotNull CharSequence text,
			int offset
	) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int propertyStart = safeOffset;
		while (propertyStart > 0 && isVarIdentChar(text.charAt(propertyStart - 1))) {
			propertyStart--;
		}
		if (propertyStart <= 0 || text.charAt(propertyStart - 1) != ':') {
			return false;
		}

		int classEnd = propertyStart - 1;
		int classStart = classEnd;
		while (classStart > 0 && isVarIdentChar(text.charAt(classStart - 1))) {
			classStart--;
		}
		return isBuiltinStaticPropertyReceiver(text, classStart, classEnd);
	}

	private static boolean isBuiltinStaticPropertyReceiver(
			@NotNull CharSequence text,
			int classStart,
			int classEnd
	) {
		if (classStart >= classEnd || classStart <= 0) return false;
		int receiverStart = classStart - 1;
		char receiverChar = text.charAt(receiverStart);
		boolean validReceiver = receiverChar == '$' || receiverChar == '^';
		if (!validReceiver && receiverChar == '{' && receiverStart > 0) {
			validReceiver = text.charAt(receiverStart - 1) == '$';
		}
		if (!validReceiver) return false;

		String className = text.subSequence(classStart, classEnd).toString();
		return ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(className)
				&& ru.artlebedev.parser3.lang.Parser3BuiltinMethods.supportsStaticPropertyAccess(className);
	}

	/**
	 * Проверяет тот же контекст до вставки символа.
	 * Используется только для безопасного планирования штатного auto-popup, без прямого запуска completion.
	 */
	public static boolean shouldScheduleDollarVariablePrefixAutoPopupBeforeInsert(@NotNull CharSequence text, int offset, char typedChar) {
		if (!isVarIdentChar(typedChar)) return false;
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset == 0) return false;

		int searchStart = Math.max(0, safeOffset - 80);
		for (int i = safeOffset - 1; i >= searchStart; i--) {
			char ch = text.charAt(i);
			if (isVarIdentChar(ch) || ch == '.' || ch == ':') {
				continue;
			}
			if (ch == '$') {
				return i <= 0 || text.charAt(i - 1) != '^';
			}
			if (ch == '{' && i > 0 && text.charAt(i - 1) == '$') {
				return i <= 1 || text.charAt(i - 2) != '^';
			}
			return false;
		}
		return false;
	}

	/**
	 * Проверяет быстрый набор имени метода после ^ до или сразу после вставки typedChar.
	 * Нужен как fallback к CompletionContributor.invokeAutoPopup(): на больших файлах popup после ^
	 * может быть отменён до следующей буквы, и тогда обычный набор должен сам запланировать completion.
	 */
	public static boolean shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert(@NotNull CharSequence text, int offset, char typedChar) {
		if (!isVarIdentChar(typedChar)) return false;
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset == 0) return false;

		int searchStart = Math.max(0, safeOffset - 100);
		for (int i = safeOffset - 1; i >= searchStart; i--) {
			char ch = text.charAt(i);
			if (isVarIdentChar(ch) || ch == '.' || ch == ':') {
				continue;
			}
			if (ch == '^') {
				if (isEscapedByCaret(text, i)) {
					return false;
				}
				return true;
			}
			if (ch == '\n' || ch == '\r') {
				return false;
			}
			return false;
		}
		return false;
	}

	private static boolean isValidDollarVariablePrefixTail(@NotNull CharSequence text, int from, int to) {
		if (from >= to) return false;
		boolean hasIdentifierChar = false;
		for (int i = from; i < to; i++) {
			char ch = text.charAt(i);
			if (isVarIdentChar(ch)) {
				hasIdentifierChar = true;
				continue;
			}
			if (ch == '.' || ch == ':') {
				continue;
			}
			return false;
		}
		return hasIdentifierChar;
	}

	/**
	 * Проверяет, что completion стоит после точки в цепочке Parser3-переменной:
	 * $data., $data.key.<prefix>, ${data.key.<prefix>}.
	 * В этом контексте нужны поля/ключи receiver-а, а не пользовательские шаблоны.
	 */
	public static boolean isDollarVariableDotCompletionContext(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset == 0) return false;

		int prefixStart = safeOffset;
		while (prefixStart > 0 && isVarIdentChar(text.charAt(prefixStart - 1))) {
			prefixStart--;
		}

		int dotOffset;
		if (prefixStart > 0 && text.charAt(prefixStart - 1) == '.') {
			dotOffset = prefixStart - 1;
		} else if (safeOffset > 0 && text.charAt(safeOffset - 1) == '.') {
			dotOffset = safeOffset - 1;
		} else {
			return hasDollarVariableDotOnCurrentLine(text, safeOffset);
		}

		int start = findDollarVariableStartBeforeDot(text, dotOffset);
		if (start < 0 || start >= dotOffset) return hasDollarVariableDotOnCurrentLine(text, safeOffset);
		if (start > 0 && text.charAt(start - 1) == '^') return false;

		String receiver = text.subSequence(start + 1, dotOffset).toString();
		if (receiver.startsWith("{")) {
			receiver = receiver.substring(1);
		}
		if (receiver.isEmpty()) return true;
		if (receiver.contains("IntellijIdeaRulezzz")) return false;
		return isValidDollarVariableReceiver(receiver);
	}

	private static boolean hasDollarVariableDotOnCurrentLine(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int lineStart = safeOffset;
		while (lineStart > 0) {
			char ch = text.charAt(lineStart - 1);
			if (ch == '\n' || ch == '\r') break;
			lineStart--;
		}

		int dotOffset = -1;
		for (int i = safeOffset - 1; i >= lineStart; i--) {
			if (text.charAt(i) == '.') {
				dotOffset = i;
				break;
			}
		}
		if (dotOffset < 0) return false;
		if (!hasOnlyCompletionPrefixAfterDot(text, dotOffset + 1, safeOffset)) return false;

		int start = findDollarVariableStartBeforeDot(text, dotOffset);
		if (start < lineStart || start >= dotOffset) return false;
		if (start > 0 && text.charAt(start - 1) == '^') return false;

		String receiver = text.subSequence(start + 1, dotOffset).toString();
		if (receiver.startsWith("{")) {
			receiver = receiver.substring(1);
		}
		if (receiver.isEmpty()) return false;
		return isValidDollarVariableReceiver(receiver);
	}

	private static boolean hasOnlyCompletionPrefixAfterDot(@NotNull CharSequence text, int from, int to) {
		int start = Math.max(0, from);
		int end = Math.min(text.length(), to);
		for (int i = start; i < end; i++) {
			if (!isVarIdentChar(text.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private static int findDollarVariableStartBeforeDot(@NotNull CharSequence text, int offset) {
		int i = offset - 1;
		while (i >= 0) {
			char ch = text.charAt(i);
			if (isVarIdentChar(ch) || ch == '.' || ch == ':') {
				i--;
				continue;
			}
			if (ch == '$') {
				return i;
			}
			if (ch == '{' && i > 0 && text.charAt(i - 1) == '$') {
				return i - 1;
			}
			if (ch == '\n' || ch == '\r' || Character.isWhitespace(ch)) {
				return -1;
			}
			return -1;
		}
		return -1;
	}

	private static boolean isValidDollarVariableReceiver(@NotNull String receiver) {
		String normalized = receiver;
		if (normalized.startsWith("self.")) {
			normalized = normalized.substring(5);
		} else if (normalized.startsWith("MAIN:") || normalized.startsWith("BASE:")) {
			normalized = normalized.substring(5);
		}
		if (normalized.isEmpty()) return false;
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(normalized);
		if (expression.hasStaticReceiver()
				&& !isValidStaticReceiverName(expression.staticReceiverName)) {
			return false;
		}
		for (int index = 0; index < expression.segments.size(); index++) {
			String segment = expression.segments.get(index);
			if (index == 0 && expression.hasStaticReceiver()) {
				int colonOffset = segment.indexOf(':');
				if (colonOffset <= 0 || colonOffset >= segment.length() - 1) {
					return false;
				}
				segment = segment.substring(colonOffset + 1);
			}
			P3SegmentAccessKind kind = expression.segmentAccessKinds.get(index);
			if (segment.isEmpty() || "*".equals(segment) || kind == P3SegmentAccessKind.DYNAMIC_KEY) {
				return false;
			}
			for (int i = 0; i < segment.length(); i++) {
				if (!isVarIdentChar(segment.charAt(i))) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean isValidStaticReceiverName(@Nullable String className) {
		if (className == null || className.isEmpty()
				|| !Parser3IdentifierUtils.isIdentifierStart(className.charAt(0))) {
			return false;
		}
		for (int i = 1; i < className.length(); i++) {
			if (!Parser3IdentifierUtils.isIdentifierChar(className.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private static int findCurrentArgumentOpeningBracket(@NotNull CharSequence text, int offset) {
		int depth = 0;
		for (int i = offset - 1; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '\n' || ch == '\r') {
				return -1;
			}
			if (isClosingBracket(ch)) {
				depth++;
				continue;
			}
			if (isOpeningBracket(ch)) {
				if (depth == 0) {
					return i;
				}
				depth--;
			}
		}
		return -1;
	}

	private static int findReceiverCaret(@NotNull CharSequence text, int receiverEnd) {
		int depth = 0;
		for (int i = receiverEnd - 1; i >= 0; i--) {
			char ch = text.charAt(i);
			if (isClosingBracket(ch)) {
				depth++;
				continue;
			}
			if (isOpeningBracket(ch)) {
				depth--;
				if (depth < 0) return -1;
				continue;
			}
			if (depth == 0 && ch == '^') {
				return i;
			}
			if (depth == 0 && (ch == '\n' || ch == '\r' || isMethodPrefixStopChar(ch))) {
				return -1;
			}
		}
		return -1;
	}

	private static @Nullable String extractHashDeleteKeyPrefix(@NotNull CharSequence text, int argumentStart, int offset) {
		int depth = 0;
		for (int i = argumentStart; i < offset; i++) {
			char ch = text.charAt(i);
			if (isOpeningBracket(ch)) {
				depth++;
			} else if (isClosingBracket(ch)) {
				if (depth == 0) return null;
				depth--;
			} else if ((ch == ';' || ch == '.') && depth == 0) {
				return null;
			}
		}

		int prefixStart = offset;
		while (prefixStart > argumentStart && isVarIdentChar(text.charAt(prefixStart - 1))) {
			prefixStart--;
		}
		if (prefixStart > argumentStart && text.charAt(prefixStart - 1) == '$') {
			return null;
		}
		return text.subSequence(prefixStart, offset).toString();
	}

	private static boolean isOpeningBracket(char ch) {
		return ch == '[' || ch == '(' || ch == '{';
	}

	private static boolean isClosingBracket(char ch) {
		return ch == ']' || ch == ')' || ch == '}';
	}

	/**
	 * Проверяет, что курсор стоит внутри аргументов Parser3-вызова на текущей строке:
	 * ^if(def<caret>, ^method[arg<caret>] и похожие места.
	 */
	public static boolean isParser3CaretCallArgumentContext(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset <= 0) {
			return false;
		}

		int lineStart = safeOffset;
		while (lineStart > 0) {
			char ch = text.charAt(lineStart - 1);
			if (ch == '\n' || ch == '\r') {
				break;
			}
			lineStart--;
		}

		int caretOffset = -1;
		for (int i = safeOffset - 1; i >= lineStart; i--) {
			if (text.charAt(i) == '^' && !isEscapedByCaret(text, i)) {
				caretOffset = i;
				break;
			}
		}
		if (caretOffset < 0) {
			return false;
		}
		int openingOffset = findFirstOpeningBracketAfterCaret(text, caretOffset + 1, safeOffset);
		if (openingOffset < 0 || isSqlInjectionCallPrefix(text, caretOffset, openingOffset)) {
			return false;
		}

		int depth = 0;
		boolean hasOpening = false;
		for (int i = caretOffset + 1; i < safeOffset; i++) {
			if (isEscapedByCaret(text, i)) {
				continue;
			}
			char ch = text.charAt(i);
			if (isOpeningBracket(ch)) {
				depth++;
				hasOpening = true;
				continue;
			}
			if (isClosingBracket(ch)) {
				if (depth <= 0) {
					return false;
				}
				depth--;
			}
		}
		return hasOpening && depth > 0;
	}

	/**
	 * Проверяет вложенный Parser3-вызов внутри SQL-инъекции, не считая внешний SQL-конструктор.
	 */
	public static boolean isEmbeddedParser3CallInsideSql(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset <= 0) {
			return false;
		}

		int lineStart = safeOffset;
		while (lineStart > 0) {
			char ch = text.charAt(lineStart - 1);
			if (ch == '\n' || ch == '\r') {
				break;
			}
			lineStart--;
		}

		for (int caretOffset = safeOffset - 1; caretOffset >= lineStart; caretOffset--) {
			if (text.charAt(caretOffset) != '^' || isEscapedByCaret(text, caretOffset)) {
				continue;
			}
			int openingOffset = findFirstOpeningBracketAfterCaret(text, caretOffset + 1, safeOffset);
			if (openingOffset < 0 || !isBracketOpenAtOffset(text, openingOffset, safeOffset)) {
				continue;
			}
			if (isSqlInjectionCallPrefix(text, caretOffset, openingOffset)) {
				return false;
			}
			return true;
		}
		return false;
	}

	public static boolean isInsideSqlInjectionCallBody(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (safeOffset <= 0) {
			return false;
		}

		int lineStart = safeOffset;
		while (lineStart > 0) {
			char ch = text.charAt(lineStart - 1);
			if (ch == '\n' || ch == '\r') {
				break;
			}
			lineStart--;
		}

		for (int caretOffset = safeOffset - 1; caretOffset >= lineStart; caretOffset--) {
			if (text.charAt(caretOffset) != '^' || isEscapedByCaret(text, caretOffset)) {
				continue;
			}
			int openingOffset = findFirstOpeningBracketAfterCaret(text, caretOffset + 1, safeOffset);
			if (openingOffset < 0 || !isBracketOpenAtOffset(text, openingOffset, safeOffset)) {
				continue;
			}
			return isSqlInjectionCallPrefix(text, caretOffset, openingOffset);
		}
		return false;
	}

	public static boolean isInsideParser3PrefixInSql(@NotNull CharSequence text, int offset) {
		int i = Math.max(0, Math.min(offset, text.length())) - 1;
		while (i >= 0) {
			char ch = text.charAt(i);
			if (ch == '$' || ch == '^') {
				return true;
			}
			if (Character.isWhitespace(ch)
					|| ch == '(' || ch == ')' || ch == '[' || ch == ']' || ch == '{' || ch == '}'
					|| ch == ',' || ch == ';' || ch == '\'' || ch == '"' || ch == '`') {
				return false;
			}
			i--;
		}
		return false;
	}

	private static int findFirstOpeningBracketAfterCaret(@NotNull CharSequence text, int start, int end) {
		for (int i = start; i < end; i++) {
			char ch = text.charAt(i);
			if (Character.isWhitespace(ch)) {
				continue;
			}
			if (isOpeningBracket(ch)) {
				return i;
			}
			if (!isVarIdentChar(ch) && ch != ':' && ch != '.') {
				return -1;
			}
		}
		return -1;
	}

	private static boolean isBracketOpenAtOffset(@NotNull CharSequence text, int openingOffset, int offset) {
		int depth = 0;
		for (int i = openingOffset; i < offset; i++) {
			if (isEscapedByCaret(text, i)) {
				continue;
			}
			char ch = text.charAt(i);
			if (isOpeningBracket(ch)) {
				depth++;
				continue;
			}
			if (isClosingBracket(ch)) {
				if (depth <= 0) {
					return false;
				}
				depth--;
				if (depth == 0 && i < offset - 1) {
					return false;
				}
			}
		}
		return depth > 0;
	}

	private static boolean isSqlInjectionCallPrefix(@NotNull CharSequence text, int caretOffset, int openingOffset) {
		String callPrefix = text.subSequence(caretOffset, openingOffset).toString().trim();
		if (callPrefix.endsWith(":sql") || callPrefix.endsWith("::sql")) {
			return true;
		}
		for (String prefix : Parser3LexerCore.getUserSqlInjectionPrefixes()) {
			if (prefix == null) {
				continue;
			}
			String normalizedPrefix = prefix.trim();
			if (!normalizedPrefix.isEmpty()
					&& (callPrefix.equals(normalizedPrefix) || callPrefix.endsWith(normalizedPrefix))) {
				return true;
			}
		}
		return false;
	}

	private static boolean isEscapedByCaret(@NotNull CharSequence text, int pos) {
		int count = 0;
		for (int i = pos - 1; i >= 0 && text.charAt(i) == '^'; i--) {
			count++;
		}
		return (count % 2) == 1;
	}

	/**
	 * Проверяет, что текущий префикс относится к Parser3 completion-контексту:
	 * после ^, $, точки, ${...}, @ в начале строки или []-аргумента.
	 */
	public static boolean isParser3AutoPopupPrefixContext(@NotNull CharSequence text, int offset) {
		if (isDirectiveDeclarationPrefixContext(text, offset)) {
			return true;
		}
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int i = safeOffset - 1;
		while (i >= 0) {
			char c = text.charAt(i);
			if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == ':') {
				i--;
				continue;
			}

			if (c == '^' || c == '.' || c == '$') {
				return true;
			}
			if (c == '{' && i > 0 && text.charAt(i - 1) == '$') {
				return true;
			}
			if (c == '@') {
				return i == 0 || text.charAt(i - 1) == '\n' || text.charAt(i - 1) == '\r';
			}
			if (c == '[') {
				return i > 0 && text.charAt(i - 1) == ']';
			}
			return false;
		}
		return false;
	}

	public static boolean isDirectiveDeclarationPrefixContext(@NotNull CharSequence text, int offset) {
		int i = Math.max(0, Math.min(offset, text.length())) - 1;
		while (i >= 0 && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(i))) {
			i--;
		}
		if (i < 0 || text.charAt(i) != '@') {
			return false;
		}
		return i == 0 || text.charAt(i - 1) == '\n' || text.charAt(i - 1) == '\r';
	}

	public static boolean shouldScheduleDirectiveDeclarationAutoPopupBeforeInsert(
			@NotNull CharSequence text,
			int offset,
			char typedChar
	) {
		if (Character.isLetter(typedChar)
				|| (!Character.isDigit(typedChar) && typedChar != '_' && typedChar != '-')) {
			return false;
		}
		return isDirectiveDeclarationPrefixContext(text, offset);
	}

	/**
	 * Добавляет литералы true/false внутри Parser3-выражений в круглых скобках.
	 */
	public static boolean addBooleanLiteralCompletionsIfNeeded(
			@NotNull CharSequence text,
			int offset,
			@NotNull CompletionResultSet result
	) {
		if (!isBooleanLiteralContext(text, offset)) {
			return false;
		}

		CompletionResultSet boolResult = result.withPrefixMatcher(extractIdentifierPrefix(text, offset));
		boolResult.addElement(LookupElementBuilder.create("true").withTypeText("boolean", true));
		boolResult.addElement(LookupElementBuilder.create("false").withTypeText("boolean", true));
		return true;
	}

	public static boolean isBooleanLiteralContext(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		if (!hasOpeningParenBeforeBooleanPrefix(text, safeOffset)) {
			return false;
		}

		int openParen = findExpressionOpenParen(text, safeOffset);
		if (openParen < 0) {
			return false;
		}

		return isBooleanExpressionReceiver(text, openParen);
	}

	private static boolean hasOpeningParenBeforeBooleanPrefix(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int prefixStart = safeOffset;
		while (prefixStart > 0 && isVarIdentChar(text.charAt(prefixStart - 1))) {
			prefixStart--;
		}
		return prefixStart > 0 && text.charAt(prefixStart - 1) == '(';
	}

	private static boolean isBooleanExpressionReceiver(@NotNull CharSequence text, int openParen) {
		int receiverStart = findBooleanExpressionReceiverStart(text, openParen);
		if (receiverStart < 0) {
			return false;
		}

		char prefix = text.charAt(receiverStart);
		if (prefix == '^') {
			String name = text.subSequence(receiverStart + 1, openParen).toString();
			return "if".equals(name) || "while".equals(name);
		}
		if (prefix == '$') {
			return receiverStart == 0 || text.charAt(receiverStart - 1) != '^';
		}
		return false;
	}

	private static int findBooleanExpressionReceiverStart(@NotNull CharSequence text, int openParen) {
		int squareDepth = 0;
		int roundDepth = 0;
		int braceDepth = 0;
		for (int i = openParen - 1; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '\n' || ch == '\r') {
				return -1;
			}

			if (ch == ']' && roundDepth == 0 && braceDepth == 0) {
				squareDepth++;
				continue;
			}
			if (ch == ')' && squareDepth == 0 && braceDepth == 0) {
				roundDepth++;
				continue;
			}
			if (ch == '}' && squareDepth == 0 && roundDepth == 0) {
				braceDepth++;
				continue;
			}
			if (ch == '[' && roundDepth == 0 && braceDepth == 0) {
				if (squareDepth == 0) {
					return -1;
				}
				squareDepth--;
				continue;
			}
			if (ch == '(' && squareDepth == 0 && braceDepth == 0) {
				if (roundDepth == 0) {
					return -1;
				}
				roundDepth--;
				continue;
			}
			if (ch == '{' && squareDepth == 0 && roundDepth == 0) {
				if (braceDepth == 0) {
					return -1;
				}
				braceDepth--;
				continue;
			}

			if (squareDepth > 0 || roundDepth > 0 || braceDepth > 0) {
				continue;
			}
			if (ch == '$' || ch == '^') {
				return i;
			}
			if (isVarIdentChar(ch) || ch == '.' || ch == ':') {
				continue;
			}
			return -1;
		}
		return -1;
	}

	public static boolean shouldAutoPopupBooleanLiteral(@NotNull CharSequence text, int offset, char typedChar) {
		if (typedChar != 't' && typedChar != 'T' && typedChar != 'f' && typedChar != 'F') {
			return false;
		}
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		return isBooleanLiteralContext(text, safeOffset);
	}

	private static int findExpressionOpenParen(@NotNull CharSequence text, int offset) {
		int roundDepth = 0;
		int squareDepth = 0;
		int braceDepth = 0;
		for (int i = offset - 1; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '\n' || ch == '\r') {
				return -1;
			}
			if (ch == ')' && squareDepth == 0 && braceDepth == 0) {
				roundDepth++;
				continue;
			}
			if (ch == ']' && roundDepth == 0 && braceDepth == 0) {
				squareDepth++;
				continue;
			}
			if (ch == '}' && roundDepth == 0 && squareDepth == 0) {
				braceDepth++;
				continue;
			}
			if (ch == '(' && squareDepth == 0 && braceDepth == 0) {
				if (roundDepth == 0) {
					return i;
				}
				roundDepth--;
				continue;
			}
			if (ch == '[' && roundDepth == 0 && braceDepth == 0) {
				squareDepth--;
				continue;
			}
			if (ch == '{' && roundDepth == 0 && squareDepth == 0) {
				if (braceDepth == 0) {
					return -1;
				}
				braceDepth--;
			}
		}
		return -1;
	}

	public static @NotNull String extractIdentifierPrefix(@NotNull CharSequence text, int offset) {
		int safeOffset = Math.max(0, Math.min(offset, text.length()));
		int start = safeOffset;
		while (start > 0 && isVarIdentChar(text.charAt(start - 1))) {
			start--;
		}
		return text.subSequence(start, safeOffset).toString();
	}

	public static @NotNull LookupElement createReceiverCompletion(
			@NotNull String insertText,
			@NotNull String lookupText,
			@Nullable String typeText
	) {
		return LookupElementBuilder.create(insertText)
				.withLookupString(lookupText)
				.withTypeText(typeText, true)
				.withPresentableText(insertText)
				.withInsertHandler((context, item) -> {
					Document doc = context.getDocument();
					int tailOff = context.getTailOffset();
					CharSequence txt = doc.getCharsSequence();
					int endOff = skipIdentifierChars(txt, tailOff, txt.length());
					if (endOff > tailOff) {
						doc.deleteString(tailOff, endOff);
					}
					int newTail = context.getTailOffset();
					CharSequence newTxt = doc.getCharsSequence();
					char suffix = insertText.charAt(insertText.length() - 1);
					if (newTail > 0 && newTail < newTxt.length()
							&& newTxt.charAt(newTail - 1) == suffix && newTxt.charAt(newTail) == suffix) {
						doc.deleteString(newTail, newTail + 1);
					}
					AutoPopupController.getInstance(context.getProject()).scheduleAutoPopup(context.getEditor());
				});
	}

	/**
	 * Возвращает видимость для классов в completion/resolve.
	 * Если из файла виден @autouse — считаем, что доступны все классы проекта.
	 */
	public static @NotNull java.util.List<VirtualFile> getVisibleFilesForClasses(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return P3VariableIndex.getInstance(project)
				.getScopeContextForCompletion(currentFile, cursorOffset)
				.getClassSearchFiles();
	}

	public static @NotNull java.util.List<VirtualFile> getVisibleFilesForMethods(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return P3VariableIndex.getInstance(project)
				.getScopeContextForCompletion(currentFile, cursorOffset)
				.getMethodSearchFiles();
	}
}
