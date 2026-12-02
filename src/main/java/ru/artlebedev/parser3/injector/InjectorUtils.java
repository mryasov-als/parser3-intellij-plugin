package ru.artlebedev.parser3.injector;

import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.Parser3TokenTypes;
import ru.artlebedev.parser3.psi.Parser3CssBlock;
import ru.artlebedev.parser3.psi.Parser3HtmlBlock;
import ru.artlebedev.parser3.psi.Parser3JsBlock;
import ru.artlebedev.parser3.utils.P3MethodDeclarationUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Единственный источник истины для сбора частей инжекции из PSI-дерева.
 *
 * Используется во ВСЕХ инжекторах: HTML, CSS, JS, SQL.
 *
 * Логика очистки Parser3 конструкций:
 * - Токены целевого языка сохраняются как есть
 * - WHITE_SPACE сохраняется как есть
 * - Parser3 конструкции заменяются на ОДИН пробел (группа подряд идущих → один пробел)
 *
 * !!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!
 * ВАЖНО: Эта функция работает на уровне PSI (после парсинга).
 * Аналогичная логика для ТОКЕНОВ находится в Parser3LexerCore.restoreSqlBlockType().
 * При изменении правил определения Parser3-конструкций нужно менять ОБЕ функции!
 *
 * Parser3-конструкции (вырезаются из целевого языка):
 * - Всё внутри круглых скобок — выражения ^if(...), ^eval(...)
 * - Всё внутри квадратных скобок — параметры ^method[...]
 * - Всё внутри фигурных скобок — тела ^if(...){...}
 * - $переменные, ^методы, @определения
 * !!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!
 */
public final class InjectorUtils {
	private static final int MAX_FOCUSED_CONTEXT_LENGTH = 4096;
	private static final int MAX_FOCUSED_CONTEXT_ELEMENTS = 4096;
	private static final int MAX_SYNTHETIC_CSS_CLOSING_BRACES = 16;

	// Обычные PSI-копии сохраняют first-host fast-path; исключение нужно только host-у с completion dummy.
	public static boolean isCompletionCopyHost(@NotNull PsiLanguageInjectionHost host) {
		PsiFile file = host.getContainingFile();
		return file != null
				&& file.getOriginalFile() != file
				&& host.getText().contains(CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED);
	}

	private InjectorUtils() {
		// Утилитный класс
	}

	/**
	 * Часть инжекции — один хост-элемент с префиксом.
	 */
	public static final class InjectionPart<T extends PsiLanguageInjectionHost> {
		public final T host;
		public final String prefix;
		public final String suffix;

		public InjectionPart(@NotNull T host, @NotNull String prefix, @NotNull String suffix) {
			this.host = host;
			this.prefix = prefix;
			this.suffix = suffix;
		}
	}

	// ==================== ОСНОВНАЯ ФУНКЦИЯ ОЧИСТКИ ====================

	/**
	 * Собирает все части инжекции между двумя элементами-границами.
	 *
	 * Это ЕДИНСТВЕННАЯ функция очистки Parser3 конструкций!
	 * Все инжекторы должны использовать её.
	 *
	 * @param hostClass класс хост-элементов
	 * @param startBoundary начальная граница (не включается)
	 * @param endBoundary конечная граница (не включается), может быть null
	 * @return список частей инжекции
	 */
	@NotNull
	public static <T extends PsiLanguageInjectionHost> List<InjectionPart<T>> collectParts(
			@NotNull Class<T> hostClass,
			@NotNull PsiElement startBoundary,
			@Nullable PsiElement endBoundary
	) {
		return collectPartsInternal(hostClass, startBoundary, endBoundary, -1, -1, false);
	}

	/**
	 * Собирает части инжекции для HTML — с фильтрацией по offset и обработкой style/script.
	 *
	 * @param file файл
	 * @param startOffset начальный offset (включительно)
	 * @param endOffset конечный offset (исключительно)
	 * @return список частей инжекции
	 */
	@NotNull
	public static List<InjectionPart<Parser3HtmlBlock>> collectPartsForHtml(
			@NotNull PsiFile file,
			int startOffset,
			int endOffset
	) {
		return collectPartsInternal(Parser3HtmlBlock.class, file, null, startOffset, endOffset, true);
	}

	/**
	 * Внутренняя функция сбора частей — единая логика для всех инжекторов.
	 *
	 * @param hostClass класс хост-элементов
	 * @param start начальный элемент (для обычного режима — startBoundary, для HTML — file)
	 * @param end конечный элемент-граница (может быть null)
	 * @param startOffset фильтр по начальному offset (-1 = не фильтровать)
	 * @param endOffset фильтр по конечному offset (-1 = не фильтровать)
	 * @param handleStyleScript обрабатывать style/script теги (true для HTML)
	 */
	@NotNull
	private static <T extends PsiLanguageInjectionHost> List<InjectionPart<T>> collectPartsInternal(
			@NotNull Class<T> hostClass,
			@NotNull PsiElement start,
			@Nullable PsiElement end,
			int startOffset,
			int endOffset,
			boolean handleStyleScript
	) {
		List<InjectionPart<T>> result = new ArrayList<>();
		StringBuilder pending = new StringBuilder();
		boolean lastWasParser3 = false;

		// Состояние для style/script (только если handleStyleScript=true)
		boolean insideStyle = false;
		boolean insideScript = false;
		PsiElement styleOpenTag = null;
		PsiElement scriptOpenTag = null;

		// Счётчик вложенности круглых скобок Parser3 конструкций
		// Внутри () — условия/выражения ^if(...), внутри них точно нет HTML/CSS
		int parenDepth = 0;
		// Фигурные скобки только у $var{...} полностью вырезаются из целевого языка.
		int variableBraceDepth = 0;
		// Нужен как контекст: внутри [] legacy ведет себя мягче и не схлопывает вложенные $var{...} так же, как снаружи.
		int squareDepth = 0;
		IElementType lastSignificantType = null;

		// Определяем начало итерации
		PsiElement e;
		if (start instanceof PsiFile) {
			e = ((PsiFile) start).getFirstChild();
		} else {
			e = start.getNextSibling();
		}

		while (e != null && e != end) {
			// Фильтрация по offset (если задан)
			if (startOffset >= 0 && endOffset >= 0) {
				int childStart = e.getTextOffset();
				int childEnd = childStart + e.getTextLength();

				if (childEnd <= startOffset) {
					e = e.getNextSibling();
					continue;
				}
				if (childStart >= endOffset) {
					break;
				}
			}

			IElementType type = e.getNode() != null ? e.getNode().getElementType() : null;

			// Обработка style/script (только для HTML)
			if (handleStyleScript && (insideStyle || insideScript)) {
				if (e instanceof Parser3HtmlBlock) {
					Parser3HtmlBlock htmlBlock = (Parser3HtmlBlock) e;
					String text = htmlBlock.getText();
					String lower = text != null ? text.toLowerCase() : "";

					// Закрывающий </style>
					if (insideStyle && lower.startsWith("</style")) {
						String cssContent = buildVirtualTextBetween(styleOpenTag, htmlBlock, Parser3CssBlock.class);
						// Заменяем на пробелы, сохраняя переводы строк
						String spacedContent = cssContent.replaceAll("[^\n\r]", " ");
						pending.append(spacedContent);

						@SuppressWarnings("unchecked")
						T host = (T) htmlBlock;
						result.add(new InjectionPart<>(host, pending.toString(), ""));
						pending.setLength(0);
						insideStyle = false;
						styleOpenTag = null;
						lastWasParser3 = false;
						e = e.getNextSibling();
						continue;
					}

					// Закрывающий </script>
					if (insideScript && lower.startsWith("</script")) {
						List<InjectionPart<Parser3JsBlock>> jsParts = collectParts(Parser3JsBlock.class, scriptOpenTag, htmlBlock);
						pending.append(buildVirtualDocument(jsParts));

						@SuppressWarnings("unchecked")
						T host = (T) htmlBlock;
						result.add(new InjectionPart<>(host, pending.toString(), ""));
						pending.setLength(0);
						insideScript = false;
						scriptOpenTag = null;
						lastWasParser3 = false;
						e = e.getNextSibling();
						continue;
					}
				}
				// Внутри style/script пропускаем
				e = e.getNextSibling();
				continue;
			}

			// Отслеживаем подавляемые Parser3-области, внутри которых не должно оставаться целевого языка.
			if (type == Parser3TokenTypes.LPAREN) {
				parenDepth++;
			} else if (type == Parser3TokenTypes.RPAREN) {
				parenDepth = Math.max(0, parenDepth - 1);
			} else if (type == Parser3TokenTypes.LBRACKET) {
				if (squareDepth > 0 || lastSignificantType == Parser3TokenTypes.METHOD || lastSignificantType == Parser3TokenTypes.VARIABLE) {
					squareDepth++;
				}
			} else if (type == Parser3TokenTypes.RBRACKET) {
				if (squareDepth > 0) {
					squareDepth--;
				}
			} else if (type == Parser3TokenTypes.LBRACE) {
				if (variableBraceDepth > 0 || (squareDepth == 0 && lastSignificantType == Parser3TokenTypes.VARIABLE)) {
					variableBraceDepth++;
				}
			} else if (type == Parser3TokenTypes.RBRACE) {
				if (variableBraceDepth > 0) {
					variableBraceDepth--;
				}
			}

			// Проверяем, находимся ли мы внутри Parser3-области, полностью вырезаемой из целевого языка.
			boolean insideParser3Brackets = parenDepth > 0;
			if (insideParser3Brackets && hostClass.isInstance(e) && ")".equals(e.getText())) {
				parenDepth = Math.max(0, parenDepth - 1);
				lastWasParser3 = true;
				lastSignificantType = type;
				e = e.getNextSibling();
				continue;
			}

			PsiElement collapsedEnd = tryCollapseSimpleMethodBracketCall(e, hostClass);
			if (!insideParser3Brackets && collapsedEnd != null) {
				if (!lastWasParser3) {
					pending.append(" ");
					lastWasParser3 = true;
				}
				lastSignificantType = type;
				e = collapsedEnd.getNextSibling();
				continue;
			}

			collapsedEnd = tryCollapseSimpleVariableBracketAccess(e, hostClass);
			if (!insideParser3Brackets && collapsedEnd != null) {
				if (!lastWasParser3) {
					pending.append(" ");
					lastWasParser3 = true;
				}
				lastSignificantType = type;
				e = collapsedEnd.getNextSibling();
				continue;
			}

			// Хост-элемент целевого языка — добавляем в результат
			// НО только если мы не внутри Parser3 скобок
			if (hostClass.isInstance(e) && !insideParser3Brackets) {
				@SuppressWarnings("unchecked")
				T host = (T) e;

				// Проверка на открывающие теги style/script (только для HTML)
				if (handleStyleScript && e instanceof Parser3HtmlBlock) {
					String text = host.getText();
					String lower = text != null ? text.toLowerCase() : "";

					if (lower.startsWith("<style")) {
						if (containsClosingTagInSameBlock(lower, "</style")) {
							result.add(new InjectionPart<>(host, pending.toString(), ""));
							pending.setLength(0);
							lastWasParser3 = false;
							lastSignificantType = type;
							e = e.getNextSibling();
							continue;
						}
						result.add(new InjectionPart<>(host, pending.toString(), ""));
						pending.setLength(0);
						insideStyle = true;
						styleOpenTag = e;
						lastWasParser3 = false;
						lastSignificantType = type;
						e = e.getNextSibling();
						continue;
					}

					if (lower.startsWith("<script") && !lower.contains("src=")) {
						if (containsClosingTagInSameBlock(lower, "</script")) {
							result.add(new InjectionPart<>(host, pending.toString(), ""));
							pending.setLength(0);
							lastWasParser3 = false;
							lastSignificantType = type;
							e = e.getNextSibling();
							continue;
						}
						result.add(new InjectionPart<>(host, pending.toString(), ""));
						pending.setLength(0);
						insideScript = true;
						scriptOpenTag = e;
						lastWasParser3 = false;
						lastSignificantType = type;
						e = e.getNextSibling();
						continue;
					}
				}

				result.add(new InjectionPart<>(host, pending.toString(), ""));
				pending.setLength(0);
				lastWasParser3 = false;
				lastSignificantType = type;
				e = e.getNextSibling();
				continue;
			}

			String t = e.getText();
			if (t == null || t.isEmpty()) {
				e = e.getNextSibling();
				continue;
			}

			// WHITE_SPACE — сохраняем как есть, НО только если не внутри Parser3 скобок
			if (isWhiteSpace(e, type) && !insideParser3Brackets) {
				if (lastWasParser3 && (squareDepth > 0 || variableBraceDepth > 0) && !containsLineBreak(t)) {
					e = e.getNextSibling();
					continue;
				}
				pending.append(t);
				lastWasParser3 = false;
				e = e.getNextSibling();
				continue;
			}

			if (handleStyleScript && !insideParser3Brackets && type == Parser3TokenTypes.COLON) {
				pending.append(t);
				lastWasParser3 = false;
				lastSignificantType = type;
				e = e.getNextSibling();
				continue;
			}

			// Parser3 конструкции (или WHITE_SPACE внутри скобок) — заменяем группу на ОДИН пробел
			if (!lastWasParser3) {
				pending.append(" ");
				lastWasParser3 = true;
			}

			if (!isWhiteSpace(e, type)) {
				lastSignificantType = type;
			}

			e = e.getNextSibling();
		}

		return result;
	}

	// ==================== ВСПОМОГАТЕЛЬНЫЕ МЕТОДЫ ====================

	/**
	 * Собирает все части инжекции для CSS/JS — от открывающего до закрывающего HTML тега.
	 */
	@NotNull
	public static <T extends PsiLanguageInjectionHost> List<InjectionPart<T>> collectPartsForHtmlTag(
			@NotNull Class<T> hostClass,
			@NotNull T current,
			@NotNull String openTagPrefix,
			@NotNull String closeTagPrefix
	) {
		PsiElement openTag = findHtmlTag(current, openTagPrefix, true);
		if (openTag == null) {
			return new ArrayList<>();
		}

		PsiElement closeTag = findHtmlTag(openTag, closeTagPrefix, false);
		return collectParts(hostClass, openTag, closeTag);
	}

	/**
	 * Ищет HTML тег (HTML_DATA элемент с указанным префиксом).
	 */
	@Nullable
	private static PsiElement findHtmlTag(
			@NotNull PsiElement start,
			@NotNull String tagPrefix,
			boolean searchBackward
	) {
		PsiElement e = start;
		while (e != null) {
			IElementType type = e.getNode() != null ? e.getNode().getElementType() : null;
			if (type == Parser3TokenTypes.HTML_DATA) {
				String text = e.getText();
				if (text != null && text.toLowerCase().startsWith(tagPrefix.toLowerCase())) {
					return e;
				}
			}
			e = searchBackward ? e.getPrevSibling() : e.getNextSibling();
		}
		return null;
	}

	/**
	 * Собирает полный виртуальный документ из частей.
	 */
	@NotNull
	public static <T extends PsiLanguageInjectionHost> String buildVirtualDocument(
			@NotNull List<InjectionPart<T>> parts
	) {
		StringBuilder sb = new StringBuilder();
		for (InjectionPart<T> part : parts) {
			sb.append(part.prefix);
			sb.append(part.host.getText());
			sb.append(part.suffix);
		}
		return sb.toString();
	}

	/**
	 * Создаёт короткую HTML-инъекцию для host-а, который не владеет полным multi-host документом.
	 * Контекст ограничен текущим незакрытым тегом, поэтому подсветка не пересобирает весь метод для каждой строки.
	 */
	@NotNull
	public static InjectionPart<Parser3HtmlBlock> createFocusedHtmlPart(@NotNull Parser3HtmlBlock host) {
		String before = collectFocusedContextBefore(host, Parser3HtmlBlock.class, false);
		return new InjectionPart<>(host, extractUnclosedHtmlTag(before), "");
	}

	/**
	 * Создаёт короткую CSS-инъекцию с контекстом текущего правила или at-rule.
	 * В prefix остаются заголовок незакрытого блока и только хвост текущей декларации.
	 */
	@NotNull
	public static InjectionPart<Parser3CssBlock> createFocusedCssPart(@NotNull Parser3CssBlock host) {
		String before = collectFocusedContextBefore(host, Parser3CssBlock.class, true);
		String prefix = extractCurrentCssBlockContext(before);
		int unclosedBraces = countUnclosedCssBraces(prefix + host.getText());
		String suffix = unclosedBraces > 0
				? "}".repeat(Math.min(unclosedBraces, MAX_SYNTHETIC_CSS_CLOSING_BRACES))
				: "";
		return new InjectionPart<>(host, prefix, suffix);
	}

	@NotNull
	private static <T extends PsiLanguageInjectionHost> String collectFocusedContextBefore(
			@NotNull T host,
			@NotNull Class<T> hostClass,
			boolean stopAtStyleTag
	) {
		Deque<String> chunks = new ArrayDeque<>();
		int resultLength = 0;
		int scannedSourceLength = 0;
		int scannedElements = 0;
		boolean previousWasPlaceholder = false;

		for (PsiElement element = host.getPrevSibling();
			 element != null
					 && scannedSourceLength < MAX_FOCUSED_CONTEXT_LENGTH
					 && scannedElements < MAX_FOCUSED_CONTEXT_ELEMENTS;
			 element = element.getPrevSibling()) {
			scannedElements++;
			IElementType type = element.getNode() != null ? element.getNode().getElementType() : null;
			if (P3MethodDeclarationUtils.isMethodDeclarationToken(type)) {
				break;
			}

			String text = element.getText();
			if (stopAtStyleTag && element instanceof Parser3HtmlBlock && text != null
					&& text.toLowerCase(java.util.Locale.ROOT).startsWith("<style")) {
				break;
			}

			// Parser3-узлы схлопываются в пробел, поэтому предел считаем по исходному диапазону, а не по prefix.
			int sourceRemaining = MAX_FOCUSED_CONTEXT_LENGTH - scannedSourceLength;
			int includedSourceLength = Math.min(Math.max(1, element.getTextLength()), sourceRemaining);
			scannedSourceLength += includedSourceLength;

			boolean preserve = hostClass.isInstance(element) || isWhiteSpace(element, type);
			String chunk;
			if (preserve) {
				chunk = text != null ? text : "";
				if (chunk.length() > includedSourceLength) {
					chunk = chunk.substring(chunk.length() - includedSourceLength);
				}
				previousWasPlaceholder = false;
			} else {
				if (previousWasPlaceholder) {
					continue;
				}
				chunk = " ";
				previousWasPlaceholder = true;
			}

			chunks.addFirst(chunk);
			resultLength += chunk.length();
		}

		StringBuilder result = new StringBuilder(resultLength);
		for (String chunk : chunks) {
			result.append(chunk);
		}
		return result.toString();
	}

	@NotNull
	private static String extractUnclosedHtmlTag(@NotNull String text) {
		int tagStart = -1;
		char quote = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (tagStart < 0) {
				if (c == '<') {
					tagStart = i;
				}
				continue;
			}

			if (quote != 0) {
				if (c == quote && (i == 0 || text.charAt(i - 1) != '\\')) {
					quote = 0;
				}
				continue;
			}
			if (c == '\'' || c == '"') {
				quote = c;
			} else if (c == '>') {
				tagStart = -1;
			} else if (c == '<') {
				tagStart = i;
			}
		}
		return tagStart >= 0 ? text.substring(tagStart) : "";
	}

	@NotNull
	private static String extractCurrentCssBlockContext(@NotNull String text) {
		Deque<CssBlockContext> blocks = new ArrayDeque<>();
		List<Integer> lastBoundaries = new ArrayList<>();
		lastBoundaries.add(-1);
		char quote = 0;
		boolean lineComment = false;
		boolean blockComment = false;

		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
			if (lineComment) {
				if (c == '\n' || c == '\r') {
					lineComment = false;
				}
				continue;
			}
			if (blockComment) {
				if (c == '*' && next == '/') {
					blockComment = false;
					i++;
				}
				continue;
			}
			if (quote != 0) {
				if (c == quote && (i == 0 || text.charAt(i - 1) != '\\')) {
					quote = 0;
				}
				continue;
			}
			if (c == '/' && next == '*') {
				blockComment = true;
				i++;
				continue;
			}
			if (c == '/' && next == '/') {
				lineComment = true;
				i++;
				continue;
			}
			if (c == '\'' || c == '"') {
				quote = c;
				continue;
			}

			int depth = blocks.size();
			ensureBoundaryDepth(lastBoundaries, depth);
			if (c == '{') {
				int selectorStart = lastBoundaries.get(depth) + 1;
				blocks.push(new CssBlockContext(i, selectorStart));
				ensureBoundaryDepth(lastBoundaries, depth + 1);
				lastBoundaries.set(depth + 1, i);
			} else if (c == '}' && !blocks.isEmpty()) {
				blocks.pop();
				int parentDepth = blocks.size();
				ensureBoundaryDepth(lastBoundaries, parentDepth);
				lastBoundaries.set(parentDepth, i);
			} else if (c == ';') {
				lastBoundaries.set(depth, i);
			}
		}

		if (blocks.isEmpty()) {
			return "";
		}

		CssBlockContext current = blocks.peek();
		int depth = blocks.size();
		ensureBoundaryDepth(lastBoundaries, depth);
		int tailStart = Math.max(current.openBraceOffset + 1, lastBoundaries.get(depth) + 1);
		String header = text.substring(current.selectorStartOffset, current.openBraceOffset + 1);
		String tail = text.substring(Math.min(tailStart, text.length()));
		return header + tail;
	}

	private static void ensureBoundaryDepth(@NotNull List<Integer> boundaries, int depth) {
		while (boundaries.size() <= depth) {
			boundaries.add(-1);
		}
	}

	private static int countUnclosedCssBraces(@NotNull String text) {
		int depth = 0;
		char quote = 0;
		boolean blockComment = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
			if (blockComment) {
				if (c == '*' && next == '/') {
					blockComment = false;
					i++;
				}
				continue;
			}
			if (quote != 0) {
				if (c == quote && (i == 0 || text.charAt(i - 1) != '\\')) {
					quote = 0;
				}
				continue;
			}
			if (c == '/' && next == '*') {
				blockComment = true;
				i++;
			} else if (c == '\'' || c == '"') {
				quote = c;
			} else if (c == '{') {
				depth++;
			} else if (c == '}' && depth > 0) {
				depth--;
			}
		}
		return depth;
	}

	private static final class CssBlockContext {
		private final int openBraceOffset;
		private final int selectorStartOffset;

		private CssBlockContext(int openBraceOffset, int selectorStartOffset) {
			this.openBraceOffset = openBraceOffset;
			this.selectorStartOffset = selectorStartOffset;
		}
	}

	/**
	 * MultiHostInjector вызывается для каждого host-элемента отдельно.
	 * Один составной виртуальный документ должен регистрироваться только на первом host-е группы,
	 * иначе IntelliJ создаёт одинаковые injected PSI для каждой части и подсветка растёт квадратично.
	 */
	public static <T extends PsiLanguageInjectionHost> boolean isFirstInjectionHost(
			@NotNull List<InjectionPart<T>> parts,
			@NotNull T host
	) {
		return !parts.isEmpty() && parts.get(0).host == host;
	}

	/**
	 * Проверяет, что текущий context действительно участвует в собираемой multi-host injection.
	 * IntelliJ запрещает регистрировать через context части только от других PSI-host-ов.
	 */
	public static <T extends PsiLanguageInjectionHost> boolean containsInjectionHost(
			@NotNull List<InjectionPart<T>> parts,
			@NotNull T host
	) {
		for (InjectionPart<T> part : parts) {
			if (part.host == host) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Быстрая проверка владельца multi-host injection до полной сборки виртуального документа.
	 * Нужна, чтобы не пересобирать все части группы при вызове инжектора на каждом host-е.
	 */
	public static <T extends PsiLanguageInjectionHost> boolean isFirstHostInRange(
			@NotNull Class<T> hostClass,
			@NotNull PsiElement start,
			@Nullable PsiElement end,
			int startOffset,
			int endOffset,
			@NotNull T host
	) {
		PsiElement e = start instanceof PsiFile ? ((PsiFile) start).getFirstChild() : start.getNextSibling();
		while (e != null && e != end) {
			if (startOffset >= 0 && endOffset >= 0) {
				int childStart = e.getTextOffset();
				int childEnd = childStart + e.getTextLength();
				if (childEnd <= startOffset) {
					e = e.getNextSibling();
					continue;
				}
				if (childStart >= endOffset) {
					return false;
				}
			}
			if (hostClass.isInstance(e)) {
				return e == host;
			}
			e = e.getNextSibling();
		}
		return false;
	}

	/**
	 * Быстрая проверка первого CSS/JS host-а внутри HTML-тега до collectPartsForHtmlTag().
	 */
	public static <T extends PsiLanguageInjectionHost> boolean isFirstHostInHtmlTag(
			@NotNull Class<T> hostClass,
			@NotNull T current,
			@NotNull String openTagPrefix,
			@NotNull String closeTagPrefix
	) {
		PsiElement openTag = findHtmlTag(current, openTagPrefix, true);
		if (openTag == null) {
			return false;
		}
		PsiElement closeTag = findHtmlTag(openTag, closeTagPrefix, false);
		return isFirstHostInRange(hostClass, openTag, closeTag, -1, -1, current);
	}

	/**
	 * Собирает виртуальный текст между двумя элементами-границами.
	 */
	@NotNull
	public static <T extends PsiLanguageInjectionHost> String buildVirtualTextBetween(
			@NotNull PsiElement startBoundary,
			@Nullable PsiElement endBoundary,
			@NotNull Class<T> hostClass
	) {
		List<InjectionPart<T>> parts = collectParts(hostClass, startBoundary, endBoundary);
		return buildVirtualDocument(parts);
	}

	/**
	 * Проверяет, является ли элемент пробельным.
	 */
	private static boolean isWhiteSpace(@NotNull PsiElement e, @Nullable IElementType type) {
		return type == Parser3TokenTypes.WHITE_SPACE || e instanceof com.intellij.psi.PsiWhiteSpace;
	}

	private static boolean containsLineBreak(@NotNull String text) {
		return text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
	}

	private static boolean containsClosingTagInSameBlock(@NotNull String lowerText, @NotNull String closingTag) {
		int openEnd = lowerText.indexOf('>');
		return openEnd >= 0 && lowerText.indexOf(closingTag, openEnd + 1) >= 0;
	}

	@Nullable
	private static <T extends PsiLanguageInjectionHost> PsiElement tryCollapseSimpleMethodBracketCall(
			@NotNull PsiElement start,
			@NotNull Class<T> hostClass
	) {
		IElementType startType = start.getNode() != null ? start.getNode().getElementType() : null;
		if (startType != Parser3TokenTypes.METHOD) {
			return null;
		}

		PsiElement open = start.getNextSibling();
		if (open == null || open.getNode() == null || open.getNode().getElementType() != Parser3TokenTypes.LBRACKET) {
			return null;
		}

		PsiElement e = open.getNextSibling();
		while (e != null) {
			IElementType type = e.getNode() != null ? e.getNode().getElementType() : null;
			if (type == Parser3TokenTypes.RBRACKET) {
				return e;
			}
			if (hostClass.isInstance(e)) {
				return null;
			}
			if (!isWhiteSpace(e, type) && type != Parser3TokenTypes.STRING) {
				return null;
			}
			e = e.getNextSibling();
		}

		return null;
	}

	@Nullable
	private static <T extends PsiLanguageInjectionHost> PsiElement tryCollapseSimpleVariableBracketAccess(
			@NotNull PsiElement start,
			@NotNull Class<T> hostClass
	) {
		IElementType startType = start.getNode() != null ? start.getNode().getElementType() : null;
		if (startType != Parser3TokenTypes.DOLLAR_VARIABLE) {
			return null;
		}

		PsiElement variable = start.getNextSibling();
		if (variable == null || variable.getNode() == null || variable.getNode().getElementType() != Parser3TokenTypes.VARIABLE) {
			return null;
		}

		PsiElement open = variable.getNextSibling();
		if (open == null || open.getNode() == null || open.getNode().getElementType() != Parser3TokenTypes.LBRACKET) {
			return null;
		}

		PsiElement e = open.getNextSibling();
		while (e != null) {
			IElementType type = e.getNode() != null ? e.getNode().getElementType() : null;
			if (type == Parser3TokenTypes.RBRACKET) {
				return e;
			}
			if (hostClass.isInstance(e)) {
				return null;
			}
			if (!isWhiteSpace(e, type) && type != Parser3TokenTypes.STRING) {
				return null;
			}
			e = e.getNextSibling();
		}

		return null;
	}

}
