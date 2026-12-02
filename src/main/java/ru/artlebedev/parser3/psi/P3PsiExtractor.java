package ru.artlebedev.parser3.psi;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.Parser3TokenTypes;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.model.P3MethodDeclaration;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utility for extracting Parser3 constructs from PSI.
 */
public final class P3PsiExtractor {

	private static final Pattern USE_DIRECTIVE_PATTERN = Pattern.compile(
			"\\^use\\s*\\[\\s*([^\\]]+)\\s*\\]"
	);

	private static final Pattern AT_USE_PATTERN = Pattern.compile(
			"@USE\\s+([^\\s\\r\\n]+)"
	);

	private P3PsiExtractor() {
	}

	// ========== РЕЗУЛЬТАТ ПАРСИНГА ВЫЗОВА МЕТОДА ==========

	/**
	 * Результат парсинга вызова метода.
	 * Содержит всю информацию о вызове: имя класса, имя метода, валидность.
	 */
	public static class MethodCallInfo {
		private final String fullCallName;      // Полное имя: "User::create" или "method" или "self.method"
		private final String className;         // Имя класса или null для простых вызовов
		private final String methodName;        // Имя метода
		private final boolean isValid;          // Валидный ли вызов для резолвинга
		private final boolean isClassMethod;    // Это вызов метода класса (User::create)
		private final boolean isSelfCall;       // Это ^self.method[]
		private final boolean isMainCall;       // Это ^MAIN:method[]
		private final boolean isBaseCall;       // Это ^BASE:method[]
		private final boolean isObjectMethodCall; // Это ^var.method[] (вызов метода объекта)
		private final String variableName;      // Имя переменной для ^var.method[]

		private MethodCallInfo(String fullCallName, String className, String methodName,
							   boolean isValid, boolean isClassMethod, boolean isSelfCall,
							   boolean isMainCall, boolean isBaseCall,
							   boolean isObjectMethodCall, String variableName) {
			this.fullCallName = fullCallName;
			this.className = className;
			this.methodName = methodName;
			this.isValid = isValid;
			this.isClassMethod = isClassMethod;
			this.isSelfCall = isSelfCall;
			this.isMainCall = isMainCall;
			this.isBaseCall = isBaseCall;
			this.isObjectMethodCall = isObjectMethodCall;
			this.variableName = variableName;
		}

		public String getFullCallName() { return fullCallName; }
		public String getClassName() { return className; }
		public String getMethodName() { return methodName; }
		public boolean isValid() { return isValid; }
		public boolean isClassMethod() { return isClassMethod; }
		public boolean isSelfCall() { return isSelfCall; }
		public boolean isMainCall() { return isMainCall; }
		public boolean isBaseCall() { return isBaseCall; }
		public boolean isObjectMethodCall() { return isObjectMethodCall; }
		public String getVariableName() { return variableName; }

		// Создаёт невалидный результат
		public static MethodCallInfo invalid() {
			return new MethodCallInfo(null, null, null, false, false, false, false, false, false, null);
		}
	}

	/**
	 * Канонический PSI-контекст объектной цепочки с точным выбранным сегментом.
	 */
	public static final class ObjectChainInfo {
		private final @NotNull P3VariableAccessExpression expression;
		private final int clickedIndex;

		private ObjectChainInfo(
				@NotNull P3VariableAccessExpression expression,
				int clickedIndex
		) {
			this.expression = expression;
			this.clickedIndex = clickedIndex;
		}

		public @NotNull P3VariableAccessExpression getExpression() {
			return expression;
		}

		public @NotNull String getChain() {
			return expression.text;
		}

		public @NotNull List<String> getSegments() {
			return expression.segments;
		}

		public int getClickedIndex() {
			return clickedIndex;
		}

		public boolean isClickedLastSegment() {
			return clickedIndex == expression.segments.size() - 1;
		}
	}

	/**
	 * Корневая переменная, выбранная в PSI-цепочке.
	 */
	public static final class VariableRootInfo {
		private final @NotNull String varKey;
		private final int startOffset;
		private final int endOffset;
		private final @NotNull P3LookupMode lookupMode;

		private VariableRootInfo(
				@NotNull String varKey,
				int startOffset,
				int endOffset,
				@NotNull P3LookupMode lookupMode
		) {
			this.varKey = varKey;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.lookupMode = lookupMode;
		}

		public @NotNull String getVarKey() {
			return varKey;
		}

		public int getStartOffset() {
			return startOffset;
		}

		public int getEndOffset() {
			return endOffset;
		}

		public @NotNull P3LookupMode getLookupMode() {
			return lookupMode;
		}
	}

	/**
	 * Канонический PSI-контекст доступа через $, включая пользовательский $Class:field.
	 */
	public static final class VariableChainInfo {
		private final @NotNull P3VariableAccessExpression expression;
		private final int clickedIndex;
		private final int clickedOffset;

		private VariableChainInfo(
				@NotNull P3VariableAccessExpression expression,
				int clickedIndex,
				int clickedOffset
		) {
			this.expression = expression;
			this.clickedIndex = clickedIndex;
			this.clickedOffset = clickedOffset;
		}

		public @NotNull P3VariableAccessExpression getExpression() {
			return expression;
		}

		public int getClickedIndex() {
			return clickedIndex;
		}

		public boolean isStaticAccessSegmentClicked() {
			return expression.hasStaticReceiver()
					&& (clickedIndex > 0 || expression.isStaticPropertyOffset(clickedOffset));
		}
	}

	/**
	 * Извлекает только корень доступа к переменной под выбранным PSI-элементом.
	 * Вложенные ключи и вызываемый метод не считаются корневой переменной.
	 */
	public static @Nullable VariableRootInfo parseVariableRoot(@NotNull PsiElement element) {
		ObjectChainInfo callChain = parseObjectChain(element);
		if (callChain != null && callChain.getClickedIndex() == 0) {
			P3VariableAccessExpression expression = callChain.getExpression();
			return variableRootInfo(expression, P3LookupMode.CALL);
		}
		return parseDollarVariableRoot(element);
	}

	private static @Nullable VariableRootInfo parseDollarVariableRoot(@NotNull PsiElement element) {
		VariableChainInfo chainInfo = parseDollarVariableChain(element);
		if (chainInfo == null || chainInfo.getClickedIndex() != 0) {
			return null;
		}
		P3VariableAccessExpression expression = chainInfo.getExpression();
		if (expression.segments.isEmpty() || expression.hasStaticReceiver()) {
			return null;
		}
		return new VariableRootInfo(
				expression.root,
				expression.segmentOffsets.get(0),
				expression.segmentEndOffsets.get(0),
				expression.mode
		);
	}

	/**
	 * Извлекает полную $-цепочку без повторного текстового разбора в navigation/usage слоях.
	 */
	public static @Nullable VariableChainInfo parseDollarVariableChain(@NotNull PsiElement element) {
		if (element.getNode() == null) {
			return null;
		}
		IElementType elementType = element.getNode().getElementType();
		if (elementType != Parser3TokenTypes.DOLLAR_VARIABLE
				&& elementType != Parser3TokenTypes.VARIABLE
				&& elementType != Parser3TokenTypes.IMPORTANT_VARIABLE) {
			return null;
		}

		PsiElement searchFrom = element;
		PsiElement parent = element.getParent();
		if (parent != null && element.getNextSibling() == null && element.getPrevSibling() == null) {
			searchFrom = parent;
		}

		PsiElement dollar = findDollarStart(searchFrom);
		if (dollar == null) {
			return null;
		}
		PsiElement firstIdentifier = dollar.getNextSibling();
		boolean bracedRoot = isToken(firstIdentifier, Parser3TokenTypes.LBRACE);
		if (bracedRoot) {
			firstIdentifier = firstIdentifier.getNextSibling();
		}
		if (!isVariableIdentifier(firstIdentifier)) {
			return null;
		}

		StringBuilder chain = new StringBuilder(firstIdentifier.getText());
		PsiElement current = firstIdentifier;
		while (true) {
			PsiElement separator = current.getNextSibling();
			if (!isVariableSeparator(separator)) {
				break;
			}
			PsiElement identifier = separator.getNextSibling();
			if (!isVariableIdentifier(identifier)) {
				break;
			}
			chain.append(separator.getText()).append(identifier.getText());
			current = identifier;
		}

		P3VariableAccessExpression readExpression = P3VariableAccessExpression.parse(
				chain.toString(),
				P3LookupMode.READ,
				firstIdentifier.getTextOffset()
		);
		if (readExpression.segments.isEmpty()) {
			return null;
		}
		P3LookupMode lookupMode = readExpression.segments.size() == 1
				? lookupModeAfterVariableChain(current, bracedRoot)
				: P3LookupMode.READ;
		P3VariableAccessExpression expression = lookupMode == P3LookupMode.READ
				? readExpression
				: P3VariableAccessExpression.parse(
						chain.toString(),
						lookupMode,
						firstIdentifier.getTextOffset()
				);
		boolean dollarClicked = elementType == Parser3TokenTypes.DOLLAR_VARIABLE;
		int clickedOffset = element.getTextOffset();
		int clickedIndex = dollarClicked ? 0 : findClickedSegment(expression, clickedOffset);
		if (clickedIndex < 0) {
			return null;
		}
		return new VariableChainInfo(expression, clickedIndex, clickedOffset);
	}

	private static @NotNull P3LookupMode lookupModeAfterVariableChain(
			@NotNull PsiElement lastIdentifier,
			boolean bracedRoot
	) {
		PsiFile file = lastIdentifier.getContainingFile();
		if (file == null) {
			return P3LookupMode.READ;
		}
		CharSequence text = file.getViewProvider().getContents();
		int offset = lastIdentifier.getTextRange().getEndOffset();
		if (bracedRoot && offset < text.length() && text.charAt(offset) == '}') {
			offset++;
		}
		while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) {
			offset++;
		}
		if (offset >= text.length()) {
			return P3LookupMode.READ;
		}
		char tail = text.charAt(offset);
		return tail == '[' || tail == '(' || tail == '{'
				? P3LookupMode.WRITE
				: P3LookupMode.READ;
	}

	private static @Nullable VariableRootInfo variableRootInfo(
			@NotNull P3VariableAccessExpression expression,
			@NotNull P3LookupMode lookupMode
	) {
		if (expression.segments.isEmpty()) {
			return null;
		}
		return new VariableRootInfo(
				expression.root,
				expression.segmentOffsets.get(0),
				expression.segmentEndOffsets.get(0),
				lookupMode
		);
	}

	private static @Nullable PsiElement findDollarStart(@NotNull PsiElement searchFrom) {
		PsiElement current = searchFrom;
		while (current != null) {
			if (isToken(current, Parser3TokenTypes.DOLLAR_VARIABLE)) {
				return current;
			}
			PsiElement previous = current.getPrevSibling();
			if (isToken(previous, Parser3TokenTypes.DOLLAR_VARIABLE)) {
				return previous;
			}
			if (isToken(previous, Parser3TokenTypes.LBRACE)
					&& isToken(previous.getPrevSibling(), Parser3TokenTypes.DOLLAR_VARIABLE)) {
				return previous.getPrevSibling();
			}
			if (!isVariableSeparator(previous)) {
				return null;
			}
			PsiElement identifier = previous.getPrevSibling();
			if (!isVariableIdentifier(identifier)) {
				return null;
			}
			current = identifier;
		}
		return null;
	}

	private static boolean isVariableIdentifier(@Nullable PsiElement element) {
		if (element == null || element.getNode() == null) {
			return false;
		}
		IElementType type = element.getNode().getElementType();
		return type == Parser3TokenTypes.VARIABLE
				|| type == Parser3TokenTypes.IMPORTANT_VARIABLE;
	}

	private static boolean isVariableSeparator(@Nullable PsiElement element) {
		if (element == null) {
			return false;
		}
		String text = element.getText();
		return ".".equals(text) || ":".equals(text);
	}

	private static boolean isToken(
			@Nullable PsiElement element,
			@NotNull IElementType expectedType
	) {
		return element != null
				&& element.getNode() != null
				&& element.getNode().getElementType() == expectedType;
	}

	// ========== ГЛАВНАЯ ФУНКЦИЯ: ПАРСИНГ ВЫЗОВА МЕТОДА ИЗ PSI ==========

	/**
	 * Парсит вызов метода из PSI элемента.
	 * Это ЕДИНСТВЕННАЯ функция для определения валидности и извлечения информации о вызове.
	 *
	 * Валидные форматы:
	 * - ^method[] → method
	 * - ^self.method[] → method (self. — единственный допустимый префикс с точкой)
	 * - ^MAIN:method[] → method
	 * - ^BASE:method[] или ^BASE::method[] → method
	 * - ^ClassName:method[] или ^ClassName::method[] → ClassName + method
	 *
	 * НЕвалидные форматы (не резолвим):
	 * - ^method.something[] — вызов метода объекта из переменной
	 * - ^ClassName::method.something[] — точка после имени метода
	 * - Клик на элемент после точки (например на "something" в ^method.something[])
	 *
	 * @param element PSI элемент (METHOD, CONSTRUCTOR, или IMPORTANT_METHOD токен)
	 * @return MethodCallInfo с информацией о вызове
	 */
	public static @NotNull MethodCallInfo parseMethodCall(@NotNull PsiElement element) {
		// Проверяем тип токена
		if (element.getNode() == null) {
			return MethodCallInfo.invalid();
		}

		IElementType elementType = element.getNode().getElementType();
		boolean isNavigableToken = elementType == Parser3TokenTypes.CONSTRUCTOR
				|| elementType == Parser3TokenTypes.METHOD
				|| elementType == Parser3TokenTypes.IMPORTANT_METHOD;

		if (!isNavigableToken) {
			return MethodCallInfo.invalid();
		}

		// Определяем откуда искать siblings
		// Если у элемента нет siblings — ищем через родителя
		PsiElement searchFrom = element;
		PsiElement parent = element.getParent();
		if (parent != null && element.getNextSibling() == null && element.getPrevSibling() == null) {
			searchFrom = parent;
		}

		ObjectChainInfo objectChain = parseObjectChain(element, searchFrom);
		if (objectChain != null) {
			if (!objectChain.isClickedLastSegment()) {
				return MethodCallInfo.invalid();
			}
			P3VariableAccessExpression expression = objectChain.getExpression();
			if (expression.parentChain == null || expression.lookupName.isEmpty()) {
				return MethodCallInfo.invalid();
			}
			return new MethodCallInfo(
					"^" + expression.text,
					null,
					expression.lookupName,
					true,
					false,
					false,
					false,
					false,
					true,
					expression.parentChain
			);
		}

		// Собираем полное имя вызова
		String fullCallName = extractFullCallNameFromPsi(element, searchFrom);
		if (fullCallName == null || fullCallName.isEmpty()) {
			return MethodCallInfo.invalid();
		}

		// Парсим полное имя и проверяем валидность
		return parseFullCallName(fullCallName);
	}

	/**
	 * Разбирает объектную цепочку из PSI один раз для completion/navigation/call semantics.
	 */
	public static @Nullable ObjectChainInfo parseObjectChain(@NotNull PsiElement element) {
		PsiElement searchFrom = element;
		PsiElement parent = element.getParent();
		if (parent != null && element.getNextSibling() == null && element.getPrevSibling() == null) {
			searchFrom = parent;
		}
		return parseObjectChain(element, searchFrom);
	}

	private static @Nullable ObjectChainInfo parseObjectChain(
			@NotNull PsiElement element,
			@NotNull PsiElement searchFrom
	) {
		String fullCallName = extractFullCallNameFromPsi(element, searchFrom);
		if (fullCallName == null || !fullCallName.startsWith("^") || fullCallName.length() < 2) {
			return null;
		}
		PsiElement rootElement = findCallRootElement(searchFrom);
		if (rootElement == null) {
			return null;
		}

		String chain = fullCallName.substring(1);
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(
				chain,
				P3LookupMode.CALL,
				rootElement.getTextOffset() + 1
		);
		if (expression.segments.size() < 2 || isStaticMethodRoot(expression.root)) {
			return null;
		}

		int clickedOffset = element.getTextOffset();
		String clickedText = element.getText();
		if (clickedText != null && clickedText.startsWith("^")) {
			clickedOffset++;
		}
		int clickedIndex = findClickedSegment(expression, clickedOffset);
		return clickedIndex >= 0 ? new ObjectChainInfo(expression, clickedIndex) : null;
	}

	private static boolean isStaticMethodRoot(@NotNull String root) {
		if (root.contains("::")) {
			return true;
		}
		int colon = root.indexOf(':');
		return colon >= 0 && !root.startsWith("MAIN:") && !root.startsWith("BASE:");
	}

	private static int findClickedSegment(
			@NotNull P3VariableAccessExpression expression,
			int clickedOffset
	) {
		for (int i = 0; i < expression.segments.size(); i++) {
			if (clickedOffset >= expression.segmentOffsets.get(i)
					&& clickedOffset < expression.segmentEndOffsets.get(i)) {
				return i;
			}
		}
		return -1;
	}

	private static @Nullable PsiElement findCallRootElement(@NotNull PsiElement searchFrom) {
		PsiElement current = searchFrom;
		while (current != null) {
			String text = current.getText();
			if (text == null || text.isEmpty()) {
				return null;
			}
			if (text.startsWith("^")) {
				return current;
			}
			PsiElement separator = current.getPrevSibling();
			if (separator == null || separator.getNode() == null) {
				return null;
			}
			IElementType separatorType = separator.getNode().getElementType();
			if (separatorType != Parser3TokenTypes.DOT && separatorType != Parser3TokenTypes.COLON) {
				return null;
			}
			current = separator.getPrevSibling();
		}
		return null;
	}

	/**
	 * Собирает полное имя вызова из PSI структуры.
	 * Идёт назад до ^ и вперёд до конца вызова.
	 */
	private static @Nullable String extractFullCallNameFromPsi(@NotNull PsiElement element, @NotNull PsiElement searchFrom) {
		String text = element.getText();
		if (text == null || text.isEmpty()) {
			return null;
		}

		// Если токен начинается с ^ — идём только вперёд
		if (text.startsWith("^")) {
			StringBuilder fullName = new StringBuilder(text);
			PsiElement next = searchFrom.getNextSibling();

			while (next != null) {
				IElementType nextType = next.getNode() != null ? next.getNode().getElementType() : null;
				String nextText = next.getText();

				if (nextType == Parser3TokenTypes.COLON) {
					fullName.append(":");
					next = next.getNextSibling();
					continue;
				}

				if (nextType == Parser3TokenTypes.DOT) {
					fullName.append(".");
					next = next.getNextSibling();
					continue;
				}

				if (nextType == Parser3TokenTypes.CONSTRUCTOR || nextType == Parser3TokenTypes.METHOD) {
					fullName.append(nextText);
					next = next.getNextSibling();
					continue;
				}

				// Любой другой токен — конец
				break;
			}

			return fullName.toString();
		}

		// Токен без ^ — идём в обе стороны
		StringBuilder fullName = new StringBuilder(text);

		// Сначала идём ВПЕРЁД — собираем .asdf если есть
		PsiElement next = searchFrom.getNextSibling();
		while (next != null) {
			IElementType nextType = next.getNode() != null ? next.getNode().getElementType() : null;
			String nextText = next.getText();

			if (nextType == Parser3TokenTypes.DOT) {
				fullName.append(".");
				next = next.getNextSibling();
				continue;
			}

			if (nextType == Parser3TokenTypes.CONSTRUCTOR || nextType == Parser3TokenTypes.METHOD) {
				fullName.append(nextText);
				next = next.getNextSibling();
				continue;
			}

			break;
		}

		// Теперь идём НАЗАД — собираем ^User::
		PsiElement prev = searchFrom.getPrevSibling();
		while (prev != null) {
			IElementType prevType = prev.getNode() != null ? prev.getNode().getElementType() : null;
			String prevText = prev.getText();

			if (prevType == Parser3TokenTypes.COLON) {
				fullName.insert(0, ":");
				prev = prev.getPrevSibling();
				continue;
			}

			if (prevType == Parser3TokenTypes.DOT) {
				fullName.insert(0, ".");
				prev = prev.getPrevSibling();
				continue;
			}

			if (prevType == Parser3TokenTypes.CONSTRUCTOR
					|| prevType == Parser3TokenTypes.METHOD
					|| prevType == Parser3TokenTypes.IMPORTANT_METHOD) {
				fullName.insert(0, prevText);

				if (prevText.startsWith("^")) {
					// Нашли начало
					return fullName.toString();
				}

				prev = prev.getPrevSibling();
				continue;
			}

			break;
		}

		// Не нашли ^ — возможно это начальный токен
		if (fullName.toString().startsWith("^")) {
			return fullName.toString();
		}

		return null;
	}

	/**
	 * Парсит полное имя вызова и возвращает MethodCallInfo.
	 * Проверяет валидность синтаксиса.
	 */
	private static @NotNull MethodCallInfo parseFullCallName(@NotNull String fullCallName) {
		// Убираем ^ в начале
		String name = fullCallName.startsWith("^") ? fullCallName.substring(1) : fullCallName;

		// ^self.method[]
		if (name.startsWith("self.")) {
			String afterSelf = name.substring(5);
			// После self. не должно быть точек или двоеточий
			if (afterSelf.contains(".") || afterSelf.contains(":")) {
				return MethodCallInfo.invalid();
			}
			return new MethodCallInfo(fullCallName, null, afterSelf, true, false, true, false, false, false, null);
		}

		// ^MAIN:method[]
		if (name.startsWith("MAIN:")) {
			String afterMain = name.substring(5);
			// После MAIN: не должно быть точек или ещё двоеточий
			if (afterMain.contains(".") || afterMain.contains(":")) {
				return MethodCallInfo.invalid();
			}
			return new MethodCallInfo(fullCallName, null, afterMain, true, false, false, true, false, false, null);
		}

		// ^BASE:method[] или ^BASE::method[]
		if (name.startsWith("BASE:")) {
			String afterBase = name.substring(5);
			if (afterBase.startsWith(":")) {
				afterBase = afterBase.substring(1);
			}
			// После BASE: не должно быть точек или ещё двоеточий
			if (afterBase.contains(".") || afterBase.contains(":")) {
				return MethodCallInfo.invalid();
			}
			return new MethodCallInfo(fullCallName, null, afterBase, true, false, false, false, true, false, null);
		}

		// ^ClassName:method[] или ^ClassName::method[]
		if (name.contains(":")) {
			int colonPos = name.indexOf(':');
			String className = name.substring(0, colonPos);
			String afterColon = name.substring(colonPos + 1);
			// Убираем второе двоеточие если есть
			if (afterColon.startsWith(":")) {
				afterColon = afterColon.substring(1);
			}
			// После имени метода не должно быть точек или ещё двоеточий
			if (afterColon.contains(".") || afterColon.contains(":")) {
				return MethodCallInfo.invalid();
			}
			return new MethodCallInfo(fullCallName, className, afterColon, true, true, false, false, false, false, null);
		}

		// Простой вызов ^method[]
		// Не должно быть точек — это был бы вызов метода объекта
		if (name.contains(".")) {
			return MethodCallInfo.invalid();
		}

		return new MethodCallInfo(fullCallName, null, name, true, false, false, false, false, false, null);
	}

	/**
	 * Extracts all method declarations from a file.
	 * Uses DEFINE_METHOD tokens from lexer.
	 */
	public static @NotNull List<P3MethodDeclaration> extractMethodDeclarations(@NotNull PsiFile file) {
		List<P3MethodDeclaration> declarations = new ArrayList<>();

		// Находим все элементы с типом DEFINE_METHOD
		PsiElement[] elements = PsiTreeUtil.collectElements(file, e -> {
			if (e.getNode() == null) return false;
			return e.getNode().getElementType() == Parser3TokenTypes.DEFINE_METHOD;
		});

		for (PsiElement element : elements) {
			String text = element.getText();
			String name = extractMethodName(text);
			P3MethodCallType callType = extractMethodCallType(text);

			if (name != null) {
				declarations.add(new P3MethodDeclaration(
						name,
						file.getVirtualFile(),
						element.getTextOffset(),
						element,
						List.of(),
						null,
						List.of(),
						null,
						null,
						false,
						callType
				));
			}
		}

		return declarations;
	}

	/**
	 * Извлекает имя метода из токена DEFINE_METHOD.
	 * @test_method[] -> test_method
	 */
	private static @Nullable String extractMethodName(@NotNull String text) {
		if (!text.startsWith("@")) {
			return null;
		}

		text = text.substring(1); // убрать @
		int bracketPos = text.indexOf('[');
		if (bracketPos > 0) {
			text = text.substring(0, bracketPos);
		}

		if (text.startsWith("static:")) {
			text = text.substring("static:".length());
		} else if (text.startsWith("dynamic:")) {
			text = text.substring("dynamic:".length());
		}

		return text.trim();
	}

	private static @NotNull P3MethodCallType extractMethodCallType(@NotNull String text) {
		text = text.trim();
		if (text.startsWith("^")) {
			text = text.substring(1);
		}
		if (text.startsWith("@")) {
			text = text.substring(1);
		}

		if (text.startsWith("static:")) {
			return P3MethodCallType.STATIC;
		}
		if (text.startsWith("dynamic:")) {
			return P3MethodCallType.DYNAMIC;
		}
		return P3MethodCallType.ANY;
	}

	/**
	 * Extracts all ^use[...] directives from a file.
	 */
	public static @NotNull List<String> extractUseDirectives(@NotNull PsiFile file) {
		List<String> uses = new ArrayList<>();
		String text = file.getText();

		Matcher useMatcher = USE_DIRECTIVE_PATTERN.matcher(text);
		while (useMatcher.find()) {
			String path = useMatcher.group(1).trim();
			path = removeQuotes(path);
			uses.add(path);
		}

		Matcher atUseMatcher = AT_USE_PATTERN.matcher(text);
		while (atUseMatcher.find()) {
			String path = atUseMatcher.group(1).trim();
			uses.add(path);
		}

		return uses;
	}

	private static String removeQuotes(String str) {
		if (str.length() >= 2) {
			char first = str.charAt(0);
			char last = str.charAt(str.length() - 1);
			if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
				return str.substring(1, str.length() - 1);
			}
		}
		return str;
	}
	/**
	 * Extracts all class declarations from a file.
	 * If file has no @CLASS - creates implicit MAIN class.
	 * Returns classes with their methods and offset ranges.
	 */
	public static @NotNull List<ru.artlebedev.parser3.model.P3ClassDeclaration> extractClassDeclarations(@NotNull PsiFile file) {
		List<ru.artlebedev.parser3.model.P3ClassDeclaration> classes = new ArrayList<>();

		// Collect all SPECIAL_METHOD tokens (@CLASS, @BASE, @OPTIONS)
		PsiElement[] specialElements = PsiTreeUtil.collectElements(file, e -> {
			if (e.getNode() == null) return false;
			IElementType type = e.getNode().getElementType();
			return type == Parser3TokenTypes.SPECIAL_METHOD;
		});

		// Find all @CLASS positions
		List<ClassInfo> classInfos = new ArrayList<>();
		for (PsiElement element : specialElements) {
			String text = element.getText();
			if (text.startsWith("@CLASS")) {
				// Extract class name from next line
				String className = extractNextLineContent(file.getText(), element.getTextOffset() + text.length());
				if (className != null && !className.isEmpty()) {
					ClassInfo info = new ClassInfo();
					info.name = className;
					info.startOffset = element.getTextOffset();
					info.element = element;
					classInfos.add(info);
				}
			}
		}

		// If no @CLASS found - create implicit MAIN class
		if (classInfos.isEmpty()) {
			List<P3MethodDeclaration> allMethods = extractMethodDeclarations(file);
			ru.artlebedev.parser3.model.P3ClassDeclaration mainClass = new ru.artlebedev.parser3.model.P3ClassDeclaration(
					"MAIN",
					file.getVirtualFile(),
					0,
					file.getTextLength(),
					null, // no base class
					new ArrayList<>(), // no options
					allMethods,
					true, // isMainClass
					null
			);
			classes.add(mainClass);
			return classes;
		}

		// Process each class
		for (int i = 0; i < classInfos.size(); i++) {
			ClassInfo info = classInfos.get(i);

			// Determine end offset (next @CLASS or EOF)
			int endOffset = (i + 1 < classInfos.size())
					? classInfos.get(i + 1).startOffset
					: file.getTextLength();

			info.endOffset = endOffset;

			// Extract @BASE and @OPTIONS for this class
			extractClassDirectives(file, specialElements, info);

			// Extract methods for this class
			info.methods = extractMethodsInRange(file, info.startOffset, info.endOffset);

			// Create class declaration
			ru.artlebedev.parser3.model.P3ClassDeclaration classDecl = new ru.artlebedev.parser3.model.P3ClassDeclaration(
					info.name,
					file.getVirtualFile(),
					info.startOffset,
					info.endOffset,
					info.baseClassName,
					info.options,
					info.methods,
					false, // not MAIN
					info.element
			);

			classes.add(classDecl);
		}

		return classes;
	}

	/**
	 * Helper class to collect class information during parsing
	 */
	private static class ClassInfo {
		String name;
		int startOffset;
		int endOffset;
		String baseClassName;
		List<String> options = new ArrayList<>();
		List<P3MethodDeclaration> methods = new ArrayList<>();
		PsiElement element;
	}

	/**
	 * Extract content from next non-empty line after given offset
	 */
	private static @Nullable String extractNextLineContent(String text, int startOffset) {
		int length = text.length();
		int i = startOffset;

		// Skip current line
		while (i < length && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
			i++;
		}

		// Skip line breaks
		while (i < length && (text.charAt(i) == '\n' || text.charAt(i) == '\r')) {
			i++;
		}

		// Read next line
		int lineStart = i;
		while (i < length && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
			i++;
		}

		if (i > lineStart) {
			return text.substring(lineStart, i).trim();
		}

		return null;
	}

	/**
	 * Extract @BASE and @OPTIONS directives for a class
	 */
	private static void extractClassDirectives(PsiFile file, PsiElement[] specialElements, ClassInfo info) {
		String text = file.getText();

		for (PsiElement element : specialElements) {
			int offset = element.getTextOffset();

			// Only process directives within this class range
			if (offset < info.startOffset || offset >= info.endOffset) {
				continue;
			}

			String elementText = element.getText();

			if (elementText.startsWith("@BASE")) {
				String baseName = extractNextLineContent(text, offset + elementText.length());
				if (baseName != null && !baseName.isEmpty()) {
					info.baseClassName = baseName;
				}
			} else if (elementText.startsWith("@OPTIONS")) {
				// Extract options from following lines until next directive
				List<String> opts = extractOptionsContent(text, offset + elementText.length(), info.endOffset);
				info.options.addAll(opts);
			}
		}
	}

	/**
	 * Extract @OPTIONS content (can be multiple lines)
	 */
	private static List<String> extractOptionsContent(String text, int startOffset, int endOffset) {
		List<String> options = new ArrayList<>();
		int length = Math.min(text.length(), endOffset);
		int i = startOffset;

		// Skip to next line
		while (i < length && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
			i++;
		}
		while (i < length && (text.charAt(i) == '\n' || text.charAt(i) == '\r')) {
			i++;
		}

		// Read lines until we hit @ or end
		while (i < length) {
			int lineStart = i;

			// Read line
			while (i < length && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
				i++;
			}

			String line = text.substring(lineStart, i).trim();

			// Stop if we hit a directive
			if (line.startsWith("@")) {
				break;
			}

			// Add non-empty options
			if (!line.isEmpty() && !line.startsWith("#")) {
				// Split by whitespace and add each option
				String[] parts = line.split("\\s+");
				for (String part : parts) {
					if (!part.isEmpty()) {
						options.add(part);
					}
				}
			}

			// Skip line breaks
			while (i < length && (text.charAt(i) == '\n' || text.charAt(i) == '\r')) {
				i++;
			}
		}

		return options;
	}

	/**
	 * Extract methods in given offset range
	 */
	private static List<P3MethodDeclaration> extractMethodsInRange(PsiFile file, int startOffset, int endOffset) {
		List<P3MethodDeclaration> result = new ArrayList<>();

		PsiElement[] elements = PsiTreeUtil.collectElements(file, e -> {
			if (e.getNode() == null) return false;
			if (e.getNode().getElementType() != Parser3TokenTypes.DEFINE_METHOD) return false;

			int offset = e.getTextOffset();
			return offset >= startOffset && offset < endOffset;
		});

		for (PsiElement element : elements) {
			String text = element.getText();
			String name = extractMethodName(text);
			P3MethodCallType callType = extractMethodCallType(text);

			if (name != null) {
				result.add(new P3MethodDeclaration(
						name,
						file.getVirtualFile(),
						element.getTextOffset(),
						element,
						List.of(),
						null,
						List.of(),
						null,
						null,
						false,
						callType
				));
			}
		}

		return result;
	}
}
