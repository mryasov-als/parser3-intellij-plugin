package ru.artlebedev.parser3.navigation;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3HashEntry;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3MethodCallIndex;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.references.P3VariableUsageService;
import ru.artlebedev.parser3.utils.Parser3ChainUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.P3MethodCallResolver;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import ru.artlebedev.parser3.Parser3TokenTypes;

/**
 * Handles Ctrl+Click navigation for Parser3 methods and classes.
 *
 * Scenarios:
 * - ^User::create[] - click on User or create → navigate to method create in User class
 * - ^User:method[] - same with single colon
 * - ^methodName[] - navigate to method declaration
 * - ^ClassName[] - navigate to class (if no method with this name found, treat as class)
 */
public final class P3GotoDeclarationHandler implements GotoDeclarationHandler {

	private static boolean DEBUG = false;
	private static final boolean DEBUG_CLASS_NAV = false;

	@Override
	public PsiElement @Nullable [] getGotoDeclarationTargets(
			@Nullable PsiElement sourceElement,
			int offset,
			Editor editor
	) {

		if (sourceElement == null) {
			return null;
		}
		sourceElement = adjustSourceElementToRequestedOffset(sourceElement, offset);

		IElementType elementType = sourceElement.getNode() != null
				? sourceElement.getNode().getElementType()
				: null;


		// Проверяем что это релевантный токен
		if (elementType == null) {
			return null;
		}

		PsiFile declarationFile = PsiDocumentManager
				.getInstance(sourceElement.getProject())
				.getPsiFile(editor.getDocument());
		if (declarationFile != null
				&& isLiteralDotBracketKeyOffset(
						declarationFile.getText(),
						offset
				)) {
			PsiElement declarationElement = declarationFile.findElementAt(offset);
			PsiElement[] usageDeclarationResult =
					handleVariableUsageDeclarationNavigation(
							declarationElement != null
									? declarationElement
									: sourceElement,
							offset
					);
			if (usageDeclarationResult != null) {
				return usageDeclarationResult;
			}
		}

		if (!isPotentialNavigationElementType(elementType)) {
			return PsiElement.EMPTY_ARRAY;
		}

		if (DEBUG) System.out.println("[GotoDecl] elementType=" + elementType + " text='" + sourceElement.getText() + "' offset=" + offset);

		// Обработка USE_PATH токенов (пути в @USE и ^use[])
		if (elementType == Parser3TokenTypes.USE_PATH) {
			return P3UseNavigationHandler.handleUsePathNavigation(sourceElement);
		}

		// Обработка STRING токенов внутри ^use[...], @USE или $CLASS_PATH[...]
		if (elementType == Parser3TokenTypes.STRING) {
			// Сначала проверяем CLASS_PATH контекст — там пути к директориям
			PsiFile containingFile = sourceElement.getContainingFile();
			if (containingFile != null) {
				String fullText = containingFile.getText();
				if (P3UseNavigationHandler.isInClassPathContext(sourceElement, fullText)) {
					return P3UseNavigationHandler.handleClassPathDirectoryNavigation(sourceElement);
				}
			}
			// Потом пробуем как ^use[path]
			PsiElement[] useResult = P3UseNavigationHandler.handleUseNavigation(sourceElement);
			if (useResult != null) {
				return useResult;
			}
			// Если не ^use[...], проверяем @USE контекст
			if (P3UseNavigationHandler.isInAtUseContext(sourceElement)) {
				return P3UseNavigationHandler.handleAtUseNavigationForString(sourceElement);
			}
			PsiElement[] bracketHashKeyResult = handleBracketLiteralHashKeyNavigation(sourceElement);
			if (bracketHashKeyResult != null) {
				return bracketHashKeyResult;
			}
			return null;
		}

		// Обработка TEMPLATE_DATA - может быть путь в @USE или директория в CLASS_PATH
		if (elementType == Parser3TokenTypes.TEMPLATE_DATA) {
			// Сначала проверяем CLASS_PATH контекст
			PsiElement[] classPathResult = P3UseNavigationHandler.handleClassPathDirectoryNavigation(sourceElement);
			if (classPathResult != null) {
				return classPathResult;
			}
			// Иначе пробуем как @USE путь
			return P3UseNavigationHandler.handleAtUseNavigation(sourceElement);
		}

		// Обработка VARIABLE после @BASE или @CLASS — навигация к классу
		if (elementType == Parser3TokenTypes.VARIABLE) {
			if (P3UseNavigationHandler.isAfterBaseDirective(sourceElement)) {
				PsiFile file2 = sourceElement.getContainingFile();
				if (file2 != null && file2.getVirtualFile() != null) {
					List<VirtualFile> classFiles = getVisibleFilesForClasses(
							sourceElement.getProject(), file2.getVirtualFile(), sourceElement.getTextOffset());
					return P3UseNavigationHandler.handleBaseClassNavigation(sourceElement, classFiles);
				}
				return null;
			}
			if (P3UseNavigationHandler.isAfterClassDirective(sourceElement)) {
				PsiFile file2 = sourceElement.getContainingFile();
				if (file2 != null && file2.getVirtualFile() != null) {
					long classNavStart = DEBUG_CLASS_NAV ? System.currentTimeMillis() : 0;
					if (DEBUG_CLASS_NAV) {
						System.out.println("[P3ClassNav.PERF] @CLASS click START"
								+ " class=" + sourceElement.getText().trim()
								+ " file=" + file2.getVirtualFile().getPath()
								+ " offset=" + sourceElement.getTextOffset());
					}
					List<VirtualFile> declFiles = getVisibleFilesForClassDeclaration(
							sourceElement.getProject(),
							file2.getVirtualFile(),
							sourceElement.getText().trim());
					long resolveStart = DEBUG_CLASS_NAV ? System.currentTimeMillis() : 0;
					PsiElement[] targets = P3UseNavigationHandler.handleClassDeclarationNavigation(sourceElement, declFiles, this);
					if (DEBUG_CLASS_NAV) {
						System.out.println("[P3ClassNav.PERF] @CLASS click TOTAL: "
								+ (System.currentTimeMillis() - classNavStart) + "ms"
								+ " handleClassDeclarationNavigation=" + (System.currentTimeMillis() - resolveStart) + "ms"
								+ " class=" + sourceElement.getText().trim()
								+ " reverseFiles=" + declFiles.size()
								+ " targets=" + (targets != null ? targets.length : "null"));
					}
					return targets;
				}
				return null;
			}
			PsiElement[] usageDeclarationResult =
					handleVariableUsageDeclarationNavigation(sourceElement);
			if (usageDeclarationResult != null) {
				return usageDeclarationResult;
			}
			// Клик на var после $ — навигация к определению переменной
			PsiElement[] dollarVarResult = handleDollarVariableNavigation(sourceElement);
			if (dollarVarResult != null) {
				return dollarVarResult;
			}
			PsiElement[] hashKeyResult = handleHashKeyNavigation(sourceElement);
			if (hashKeyResult != null) {
				return hashKeyResult;
			}
			PsiElement[] textHashKeyResult = handleTextHashKeyNavigation(sourceElement);
			if (textHashKeyResult != null) {
				return textHashKeyResult;
			}
			PsiElement[] bracketHashKeyResult = handleBracketLiteralHashKeyNavigation(sourceElement);
			if (bracketHashKeyResult != null) {
				return bracketHashKeyResult;
			}
			return null;
		}

		// Обработка DOLLAR_VARIABLE ($) — навигация к определению переменной
		if (elementType == Parser3TokenTypes.DOLLAR_VARIABLE) {
			PsiElement[] dollarVarResult = handleDollarVariableNavigation(sourceElement);
			if (dollarVarResult != null) {
				return dollarVarResult;
			}
			return PsiElement.EMPTY_ARRAY;
		}

		// Обработка IMPORTANT_VARIABLE ($self., $MAIN:, $result) — навигация к определению переменной
		if (elementType == Parser3TokenTypes.IMPORTANT_VARIABLE) {
			PsiElement[] dollarVarResult = handleDollarVariableNavigation(sourceElement);
			if (dollarVarResult != null) {
				return dollarVarResult;
			}
			return PsiElement.EMPTY_ARRAY;
		}

		// Обработка DEFINE_METHOD (@method[]) — навигация к вызовам этого метода
		if (elementType == Parser3TokenTypes.DEFINE_METHOD) {
			return handleMethodDefinitionNavigation(sourceElement);
		}

		// Обработка SPECIAL_METHOD (@GET_xxx) — навигация к вызовам ^xxx[]
		if (elementType == Parser3TokenTypes.SPECIAL_METHOD) {
			String text = sourceElement.getText();
			if (text != null && text.startsWith("@GET_") && !text.startsWith("@GET_DEFAULT")) {
				return handleMethodDefinitionNavigation(sourceElement);
			}
		}

		// Клик на ^self, ^MAIN, ^BASE — не навигируем (навигация только по имени метода)
		if (elementType == Parser3TokenTypes.IMPORTANT_METHOD) {
			String text = sourceElement.getText();
			if (text != null && (text.equals("^self") || text.equals("^MAIN") || text.equals("^BASE"))) {
				return PsiElement.EMPTY_ARRAY;
			}
		}

		if (elementType == Parser3TokenTypes.METHOD || elementType == Parser3TokenTypes.CONSTRUCTOR) {
			PsiElement[] objectChainPropertyResult = handleObjectChainPropertyNavigation(sourceElement);
			if (objectChainPropertyResult != null) {
				return objectChainPropertyResult;
			}
		}

		// Используем единую функцию парсинга вызова метода из P3PsiExtractor
		P3PsiExtractor.MethodCallInfo callInfo = P3PsiExtractor.parseMethodCall(sourceElement);


		if (!callInfo.isValid()) {
			// Проверяем: может это клик на ^var в ^var.method[] — навигация к определению переменной
			if (elementType == Parser3TokenTypes.METHOD) {
				PsiElement[] varResult = handleVariableNavigation(sourceElement);
				if (varResult != null) {
					return varResult;
				}
				PsiElement[] objectChainMethodResult = handleObjectChainMethodNavigation(sourceElement);
				if (objectChainMethodResult != null) {
					return objectChainMethodResult;
				}
			}
			return PsiElement.EMPTY_ARRAY;
		}

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();

		// Вызов метода объекта (^var.method[]) — определяем тип переменной
		if (callInfo.isObjectMethodCall()) {
			// Сначала проверяем: может это hash key (^var.key.), а не метод класса
			// ^config.name. — name может быть ключом хеша, а не методом
			PsiElement[] hashKeyResult = handleHashKeyNavigation(sourceElement);
			if (hashKeyResult != null) return hashKeyResult;
			return handleObjectMethodCall(
					sourceElement,
					callInfo.getVariableName(),
					callInfo.getMethodName(),
					project
			);
		}

		// Вызов метода класса (^ClassName::method[])
		if (callInfo.isClassMethod()) {
			List<VirtualFile> classVisibleFiles = getVisibleFilesForClass(
					project, file.getVirtualFile(), sourceElement.getTextOffset(), callInfo.getClassName());
			return handleClassMethodCall(sourceElement, callInfo.getClassName(),
					callInfo.getMethodName(), project, classVisibleFiles);
		}

		// Получаем видимые файлы для BASE/self/MAIN и простого вызова.
		List<VirtualFile> visibleFiles = getVisibleFiles(
				project,
				file.getVirtualFile(),
				sourceElement.getTextOffset()
		);

		// Вызов через BASE: — ищем в базовом классе
		if (callInfo.isBaseCall()) {
			return handleBaseMethodCall(sourceElement, callInfo.getMethodName(), project, visibleFiles);
		}

		// Вызов через self: — ищем только в текущем классе и его @BASE цепочке
		if (callInfo.isSelfCall()) {
			return handleSelfMethodCall(sourceElement, callInfo.getMethodName(), project, visibleFiles);
		}

		// Вызов через MAIN: — ищем только в MAIN классах
		if (callInfo.isMainCall()) {
			return handleMainMethodCall(sourceElement, callInfo.getMethodName(), project, visibleFiles);
		}

		// Обычный метод (^method[])
		return handleSimpleCall(sourceElement, callInfo.getMethodName(), project, visibleFiles);
	}

	/**
	 * Обрабатывает вызов метода объекта: ^var.method[]
	 * Определяет тип переменной через P3VariableIndex и ищет метод в этом классе.
	 */
	private PsiElement @Nullable [] handleObjectMethodCall(
			@NotNull PsiElement sourceElement,
			@NotNull String variableName,
			@NotNull String methodName,
			@NotNull Project project
	) {
		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return PsiElement.EMPTY_ARRAY;
		}
		List<P3MethodDeclaration> declarations =
				P3MethodCallResolver.resolveObjectMethodDeclarations(
						project,
						file.getVirtualFile(),
						sourceElement.getTextOffset(),
						variableName,
						methodName
				);
		if (declarations.isEmpty()) {
			return PsiElement.EMPTY_ARRAY;
		}
		return createMethodTargets(
				project,
				declarations,
				methodName
		);
	}

	private PsiElement @Nullable [] handleObjectChainPropertyNavigation(@NotNull PsiElement sourceElement) {
		PsiElement searchFrom = getSearchElement(sourceElement);
		PsiElement next = searchFrom.getNextSibling();
		if (!hasSiblingToken(next, Parser3TokenTypes.DOT)) {
			if (hasSiblingToken(next, Parser3TokenTypes.LBRACKET)) {
				return null;
			}
		}
		if (!hasSiblingToken(searchFrom.getPrevSibling(), Parser3TokenTypes.DOT)) {
			return null;
		}

		P3PsiExtractor.ObjectChainInfo chainContext = P3PsiExtractor.parseObjectChain(sourceElement);
		if (chainContext == null || chainContext.getClickedIndex() <= 0) {
			return null;
		}

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();
		VirtualFile currentVFile = file.getVirtualFile();
		List<String> segments = chainContext.getSegments();
		int clickedIndex = chainContext.getClickedIndex();
		String propertyChain = joinSegments(segments, 0, clickedIndex + 1);

		P3VariableIndex varIndex = P3VariableIndex.getInstance(project);
		P3ResolveResult resolvedResult = resolveChainAtOffset(
				project,
				varIndex,
				propertyChain,
				currentVFile,
				sourceElement.getTextOffset()
		);
		String clickedName = segments.get(clickedIndex);
		P3ResolvedSegment resolvedSegment = findResolvedSegmentByLookupName(resolvedResult, clickedName);
		if (!hasResolvedNavigationSource(resolvedSegment)) {
			return null;
		}

		return createNavigationTargetFromResolvedSegment(
				project,
				file,
				sourceElement.getTextOffset(),
				clickedName,
				resolvedSegment,
				false
		);
	}

	private PsiElement @Nullable [] handleObjectChainMethodNavigation(@NotNull PsiElement sourceElement) {
		PsiElement searchFrom = getSearchElement(sourceElement);
		if (hasSiblingToken(searchFrom.getNextSibling(), Parser3TokenTypes.DOT)) {
			return null;
		}
		if (!hasSiblingToken(searchFrom.getPrevSibling(), Parser3TokenTypes.DOT)) {
			return null;
		}

		P3PsiExtractor.ObjectChainInfo chainContext = P3PsiExtractor.parseObjectChain(sourceElement);
		if (chainContext == null || chainContext.getSegments().size() < 2
				|| !chainContext.isClickedLastSegment()) {
			return null;
		}

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();
		P3VariableAccessExpression expression = chainContext.getExpression();
		if (expression.parentChain == null) {
			return null;
		}
		String variableName = expression.parentChain;
		String methodName = expression.lookupName;
		return handleObjectMethodCall(
				sourceElement,
				variableName,
				methodName,
				project
		);
	}

	private @NotNull PsiElement getSearchElement(@NotNull PsiElement sourceElement) {
		PsiElement parent = sourceElement.getParent();
		if (parent != null && sourceElement.getNextSibling() == null && sourceElement.getPrevSibling() == null) {
			return parent;
		}
		return sourceElement;
	}

	private @NotNull PsiElement adjustSourceElementToRequestedOffset(
			@NotNull PsiElement sourceElement,
			int offset
	) {
		if (offset <= 0) {
			return sourceElement;
		}
		PsiFile file = sourceElement.getContainingFile();
		if (file == null) {
			return sourceElement;
		}
		PsiElement current = file.findElementAt(offset);
		PsiElement afterDot = navigationTokenAfterDot(current);
		if (afterDot != null) {
			if (isDotInsideDollarChain(current)) {
				return afterDot;
			}
			PsiElement beforeDot = unwrapSingleChild(current.getPrevSibling());
			if (beforeDot != null && beforeDot.getNode() != null && isNavigationToken(beforeDot)) {
				return beforeDot;
			}
		}
		PsiElement previous = file.findElementAt(offset - 1);
		if (previous != null && previous.getNode() != null
				&& !isNavigationTokenStartingAtOffset(sourceElement, offset)
				&& previous.getNode().getElementType() == Parser3TokenTypes.DOT) {
			PsiElement currentToken = unwrapSingleChild(current);
			if (isDotInsideDollarChain(previous)
					&& currentToken != null && currentToken.getNode() != null && isNavigationToken(currentToken)) {
				return currentToken;
			}
			PsiElement beforeDot = previous.getPrevSibling();
			if (beforeDot != null && beforeDot.getNode() != null) {
				return beforeDot;
			}
		}
		if (sourceElement.getTextOffset() <= offset) {
			return sourceElement;
		}
		return previous != null ? previous : sourceElement;
	}

	private static @Nullable PsiElement navigationTokenAfterDot(@Nullable PsiElement element) {
		if (element == null || element.getNode() == null
				|| element.getNode().getElementType() != Parser3TokenTypes.DOT) {
			return null;
		}
		PsiElement next = unwrapSingleChild(element.getNextSibling());
		if (next == null || next.getNode() == null || !isNavigationToken(next)) {
			return null;
		}
		return next;
	}

	private static boolean isDotInsideDollarChain(@Nullable PsiElement dotElement) {
		if (dotElement == null || dotElement.getNode() == null
				|| dotElement.getNode().getElementType() != Parser3TokenTypes.DOT) {
			return false;
		}
		PsiFile file = dotElement.getContainingFile();
		if (file == null) {
			return false;
		}
		return findAdjacentDollarChainBefore(file.getText(), dotElement.getTextOffset()) >= 0;
	}

	private static int findAdjacentDollarChainBefore(@NotNull String text, int fromOffset) {
		for (int i = fromOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '$') return i;
			if (ch == ']' || ch == ')' || ch == '}') {
				i = findMatchingOpenBracketBefore(text, i, ch);
				if (i < 0) return -1;
				continue;
			}
			if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == ':' || ch == '{') {
				continue;
			}
			return -1;
		}
		return -1;
	}

	private static int findMatchingOpenBracketBefore(@NotNull String text, int closeOffset, char closeChar) {
		char openChar = switch (closeChar) {
			case ']' -> '[';
			case ')' -> '(';
			case '}' -> '{';
			default -> 0;
		};
		if (openChar == 0) return -1;
		int depth = 0;
		for (int i = closeOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == closeChar) {
				depth++;
				continue;
			}
			if (ch == openChar) {
				depth--;
				if (depth == 0) return i;
			}
			if ((ch == '\n' || ch == '\r' || ch == ';') && depth <= 1) {
				return -1;
			}
		}
		return -1;
	}

	private static @Nullable PsiElement unwrapSingleChild(@Nullable PsiElement element) {
		if (element == null) {
			return null;
		}
		if (element.getFirstChild() != null && element.getFirstChild() == element.getLastChild()) {
			return element.getFirstChild();
		}
		return element;
	}

	private static boolean isNavigationTokenStartingAtOffset(@NotNull PsiElement sourceElement, int offset) {
		if (sourceElement.getTextOffset() != offset || sourceElement.getNode() == null) {
			return false;
		}
		return isNavigationToken(sourceElement);
	}

	private static boolean isNavigationToken(@NotNull PsiElement sourceElement) {
		if (sourceElement.getNode() == null) {
			return false;
		}
		IElementType elementType = sourceElement.getNode().getElementType();
		return elementType == Parser3TokenTypes.VARIABLE
				|| elementType == Parser3TokenTypes.METHOD
				|| elementType == Parser3TokenTypes.CONSTRUCTOR
				|| elementType == Parser3TokenTypes.NUMBER
				|| elementType == Parser3TokenTypes.IMPORTANT_VARIABLE
				|| elementType == Parser3TokenTypes.DOLLAR_VARIABLE
				|| elementType == Parser3TokenTypes.STRING
				|| elementType == Parser3TokenTypes.USE_PATH
				|| elementType == Parser3TokenTypes.TEMPLATE_DATA;
	}

	private static boolean isPotentialNavigationElementType(@NotNull IElementType elementType) {
		return elementType == Parser3TokenTypes.USE_PATH
				|| elementType == Parser3TokenTypes.STRING
				|| elementType == Parser3TokenTypes.TEMPLATE_DATA
				|| elementType == Parser3TokenTypes.VARIABLE
				|| elementType == Parser3TokenTypes.DOLLAR_VARIABLE
				|| elementType == Parser3TokenTypes.IMPORTANT_VARIABLE
				|| elementType == Parser3TokenTypes.DEFINE_METHOD
				|| elementType == Parser3TokenTypes.SPECIAL_METHOD
				|| elementType == Parser3TokenTypes.IMPORTANT_METHOD
				|| elementType == Parser3TokenTypes.METHOD
				|| elementType == Parser3TokenTypes.CONSTRUCTOR
				|| elementType == Parser3TokenTypes.NUMBER;
	}

	private static boolean hasSiblingToken(@Nullable PsiElement element, @NotNull IElementType tokenType) {
		return element != null && element.getNode() != null && element.getNode().getElementType() == tokenType;
	}

	private static @NotNull String joinSegments(
			@NotNull List<String> segments,
			int fromInclusive,
			int toExclusive
	) {
		return String.join(".", segments.subList(fromInclusive, toExclusive));
	}

	private PsiElement @Nullable [] createVariableNavigationTarget(
			@NotNull Project project,
			@NotNull VirtualFile targetVFile,
			int targetOffset
	) {
		PsiManager psiManager = PsiManager.getInstance(project);
		PsiFile targetFile = psiManager.findFile(targetVFile);
		if (targetFile == null) {
			return null;
		}

		PsiElement targetElement = targetFile.findElementAt(targetOffset);
		if (targetElement == null) {
			return null;
		}
		return new PsiElement[]{P3NavigationTargets.createVariableTarget(targetElement, targetVFile, targetOffset)};
	}

	/**
	 * Обрабатывает клик на переменную для навигации к определению $var[...].
	 *
	 * Поддерживаемые случаи:
	 * - ^var.method[] — клик на ^var → переход к $var[...]
	 * - ^MAIN:user.method[] — клик на user → переход к $user[...]
	 * - ^self.user.method[] — клик на user → переход к $user[...]
	 *
	 * Ищет определение через P3VariableIndex во всех видимых файлах.
	 */
	private PsiElement @Nullable [] handleVariableNavigation(@NotNull PsiElement sourceElement) {
		String text = sourceElement.getText();
		if (text == null) {
			return null;
		}

		PsiElement searchFrom = sourceElement;
		PsiElement parent = sourceElement.getParent();
		if (parent != null && sourceElement.getNextSibling() == null && sourceElement.getPrevSibling() == null) {
			searchFrom = parent;
		}

		// Проверяем что после токена стоит DOT (значит это var.xxx)
		PsiElement next = searchFrom.getNextSibling();
		if (next == null || next.getNode() == null
				|| next.getNode().getElementType() != Parser3TokenTypes.DOT) {
			return null;
		}

		String varName;

		if (text.startsWith("^")) {
			// ^var.method[] — клик на ^var
			varName = text.substring(1);
		} else {
			// user.method — проверяем что перед элементом стоит DOT + ^self или COLON + ^MAIN
			PsiElement prev = searchFrom.getPrevSibling();
			if (prev == null || prev.getNode() == null) {
				return null;
			}
			IElementType prevType = prev.getNode().getElementType();

			if (prevType == Parser3TokenTypes.DOT) {
				// .user.method — перед DOT должен быть ^self
				PsiElement beforeDot = prev.getPrevSibling();
				if (beforeDot == null) {
					return null;
				}
				String bdText = beforeDot.getText();
				if (!"^self".equals(bdText) && !"self".equals(bdText)) {
					return null;
				}
				varName = "self." + text;
			} else if (prevType == Parser3TokenTypes.COLON) {
				// :user.method — перед COLON должен быть ^MAIN
				PsiElement beforeColon = prev.getPrevSibling();
				if (beforeColon == null) {
					return null;
				}
				String bcText = beforeColon.getText();
				if (!"^MAIN".equals(bcText) && !"MAIN".equals(bcText)) {
					return null;
				}
				varName = "MAIN:" + text;
			} else {
				return null;
			}
		}

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();
		VirtualFile currentVFile = file.getVirtualFile();
		P3ScopeContext scopeContext = new P3ScopeContext(project, currentVFile, sourceElement.getTextOffset());

		ru.artlebedev.parser3.index.P3VariableIndex varTypeIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(project);

		return createRootVariableNavigationTarget(
				project,
				varTypeIndex,
				varName,
				scopeContext,
				sourceElement.getTextOffset(),
				-1
		);
	}

	/**
	 * Обрабатывает навигацию по $var, $self.var, $MAIN:var — переход к определению переменной.
	 * Переиспользует общий резолвер, чтобы навигация по корневой переменной
	 * совпадала с источником элемента автодополнения.
	 *
	 * Поддерживает:
	 * - Клик на VARIABLE после DOLLAR_VARIABLE: $|var| → ищем определение var
	 * - Клик на DOLLAR_VARIABLE: |$|var → ищем определение var (следующий токен)
	 * - Клик на IMPORTANT_VARIABLE: |$self|.var → ищем определение self.var
	 * - Клик на VARIABLE после DOT после IMPORTANT_VARIABLE: $self.|var| → self.var
	 */
	private PsiElement @Nullable [] handleDollarVariableNavigation(@NotNull PsiElement sourceElement) {
		IElementType elementType = sourceElement.getNode().getElementType();
		String varKey = null;
		P3PsiExtractor.VariableChainInfo parsedChain =
				P3PsiExtractor.parseDollarVariableChain(sourceElement);
		if (parsedChain != null && parsedChain.isStaticAccessSegmentClicked()) {
			return handleResolvedDollarChainNavigation(sourceElement, parsedChain);
		}
		P3PsiExtractor.VariableRootInfo parsedRoot =
				P3PsiExtractor.parseVariableRoot(sourceElement);

		PsiElement searchFrom = sourceElement;
		PsiElement parent = sourceElement.getParent();

		if (DEBUG) System.out.println("[handleDollarVar] ENTER: elementType=" + elementType
				+ " text='" + sourceElement.getText() + "'"
				+ " parentType=" + (parent != null && parent.getNode() != null ? parent.getNode().getElementType() : "null")
				+ " hasPrev=" + (sourceElement.getPrevSibling() != null)
				+ " hasNext=" + (sourceElement.getNextSibling() != null));

		if (parent != null && sourceElement.getNextSibling() == null && sourceElement.getPrevSibling() == null) {
			searchFrom = parent;
			if (DEBUG) System.out.println("[handleDollarVar] searchFrom switched to parent: " + parent.getNode().getElementType()
					+ " text='" + parent.getText() + "'");
		}

		if (elementType == Parser3TokenTypes.VARIABLE) {
			PsiElement prev = searchFrom.getPrevSibling();
			if (DEBUG) System.out.println("[handleDollarVar] VARIABLE branch: prev="
					+ (prev != null && prev.getNode() != null ? prev.getNode().getElementType() + " '" + prev.getText() + "'" : "null"));
			if (prev != null && prev.getNode() != null) {
				IElementType prevType = prev.getNode().getElementType();
				if (prevType == Parser3TokenTypes.DOT) {
					PsiElement beforeDot = prev.getPrevSibling();
					if (DEBUG) System.out.println("[handleDollarVar] DOT found, beforeDot="
							+ (beforeDot != null && beforeDot.getNode() != null ? beforeDot.getNode().getElementType() + " '" + beforeDot.getText() + "'" : "null"));
				}
			}
		}
		if (elementType == Parser3TokenTypes.IMPORTANT_VARIABLE) {
			PsiElement next = searchFrom.getNextSibling();
			if (DEBUG) System.out.println("[handleDollarVar] IMPORTANT_VARIABLE branch: next="
					+ (next != null && next.getNode() != null ? next.getNode().getElementType() + " '" + next.getText() + "'" : "null"));
		}

		if (elementType == Parser3TokenTypes.DOLLAR_VARIABLE) {
			// Клик на $ использует тот же root extractor, что Find Usages.
			if (parsedRoot != null) {
				varKey = parsedRoot.getVarKey();
			}
		} else if (elementType == Parser3TokenTypes.NUMBER) {
			// Клик на числовой индекс: $arr.0 → навигация по hash key chain
			PsiElement prev = searchFrom.getPrevSibling();
			if (DEBUG) System.out.println("[GotoDecl] NUMBER branch: text='" + sourceElement.getText() + "' prev=" + (prev != null && prev.getNode() != null ? prev.getNode().getElementType() : "null"));
			if (prev != null && prev.getNode() != null
					&& prev.getNode().getElementType() == Parser3TokenTypes.DOT) {
				PsiElement[] hashKeyResult = handleHashKeyNavigation(sourceElement);
				if (DEBUG) System.out.println("[GotoDecl] NUMBER hashKeyResult=" + (hashKeyResult != null ? hashKeyResult.length : "null"));
				if (hashKeyResult != null) return hashKeyResult;
			}
		} else if (elementType == Parser3TokenTypes.VARIABLE) {
			// Клик на var — проверяем что перед ним $ или $self. или $MAIN:
			PsiElement prev = searchFrom.getPrevSibling();
			if (prev == null || prev.getNode() == null) return null;
			IElementType prevType = prev.getNode().getElementType();

			if (prevType == Parser3TokenTypes.DOLLAR_VARIABLE) {
				// $var
				varKey = sourceElement.getText();
			} else if (prevType == Parser3TokenTypes.LBRACE) {
				// ${var — перед { должен стоять $
				PsiElement beforeLbrace = prev.getPrevSibling();
				if (beforeLbrace != null && beforeLbrace.getNode() != null
						&& beforeLbrace.getNode().getElementType() == Parser3TokenTypes.DOLLAR_VARIABLE) {
					varKey = sourceElement.getText();
				}
			} else if (prevType == Parser3TokenTypes.DOT) {
				// .var — проверяем что перед DOT стоит IMPORTANT_VARIABLE (self)
				PsiElement beforeDot = prev.getPrevSibling();
				if (beforeDot != null && beforeDot.getNode() != null
						&& beforeDot.getNode().getElementType() == Parser3TokenTypes.IMPORTANT_VARIABLE) {
					String impText = beforeDot.getText();
					if ("self".equals(impText) || "$self".equals(impText)) {
						varKey = "self." + sourceElement.getText();
					}
				}
				// Навигация по hash key chain: $value.key4.list → клик на key4/list
				if (varKey == null) {
					PsiElement[] hashKeyResult = handleHashKeyNavigation(sourceElement);
					if (hashKeyResult != null) return hashKeyResult;
				}
			} else if (prevType == Parser3TokenTypes.COLON) {
				// :var — проверяем что перед COLON стоит IMPORTANT_VARIABLE (MAIN или BASE)
				PsiElement beforeColon = prev.getPrevSibling();
				if (DEBUG) System.out.println("[handleDollarVar] COLON found, beforeColon="
						+ (beforeColon != null && beforeColon.getNode() != null
						? beforeColon.getNode().getElementType() + " '" + beforeColon.getText() + "'" : "null"));
				if (beforeColon != null && beforeColon.getNode() != null
						&& beforeColon.getNode().getElementType() == Parser3TokenTypes.IMPORTANT_VARIABLE) {
					String impText = beforeColon.getText();
					if (DEBUG) System.out.println("[handleDollarVar] IMPORTANT_VARIABLE before COLON: '" + impText + "'");
					if ("MAIN".equals(impText) || "$MAIN".equals(impText)) {
						varKey = "MAIN:" + sourceElement.getText();
					} else if ("BASE".equals(impText) || "$BASE".equals(impText)) {
						varKey = "BASE:" + sourceElement.getText();
					}
				}
			} else {
				return null;
			}
		} else if (elementType == Parser3TokenTypes.IMPORTANT_VARIABLE) {
			String text = sourceElement.getText();
			if (text == null) return null;

			PsiElement next = searchFrom.getNextSibling();

			if (next != null && next.getNode() != null) {
				// $MAIN:var — берём следующий COLON + VARIABLE
				if (("MAIN".equals(text) || "$MAIN".equals(text)) && next.getNode().getElementType() == Parser3TokenTypes.COLON) {
					PsiElement varEl = next.getNextSibling();
					if (varEl != null && varEl.getNode() != null
							&& varEl.getNode().getElementType() == Parser3TokenTypes.VARIABLE) {
						varKey = "MAIN:" + varEl.getText();
					}
				}
				// $self.var — не обрабатываем тут (обрабатывается в VARIABLE + DOT)
				// $BASE:var — не обрабатываем тут (обрабатывается в VARIABLE + COLON)
			}

			// $result — обычная переменная (IMPORTANT_VARIABLE без следующего : или .)
			if (varKey == null) {
				String cleanName = text.startsWith("$") ? text.substring(1) : text;
				if ("result".equals(cleanName)) {
					varKey = cleanName;
				}
			}
		}

		if (varKey == null) return null;

		if (DEBUG) System.out.println("[GotoDecl.handleDollarVar] varKey=" + varKey
				+ " elementType=" + elementType + " text=" + sourceElement.getText()
				+ " offset=" + sourceElement.getTextOffset());

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) return null;

		Project project = sourceElement.getProject();
		VirtualFile currentVFile = file.getVirtualFile();
		P3PsiExtractor.VariableRootInfo root = parsedRoot;
		if (root != null
				&& root.getLookupMode() == P3LookupMode.WRITE
				&& varKey.equals(root.getVarKey())) {
			return createVariableUsageNavigationTargets(project, currentVFile, root);
		}

		// Вычисляем offset начала $ — индекс хранит offset $, а sourceElement может быть на имени.
		// Передаём dollarOffset в findVariable, чтобы текущее присваивание не попало в результат
		// (фильтр info.offset < maxOffset отсечёт его).
		int dollarOffset = computeDollarOffset(sourceElement, searchFrom, elementType);
		P3ScopeContext scopeContext = new P3ScopeContext(project, currentVFile, sourceElement.getTextOffset());

		if (DEBUG) System.out.println("[GotoDecl.handleDollarVar] dollarOffset=" + dollarOffset);

		ru.artlebedev.parser3.index.P3VariableIndex varIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(project);

		PsiElement[] target = createRootVariableNavigationTarget(
				project,
				varIndex,
				varKey,
				scopeContext,
				dollarOffset,
				dollarOffset
		);
		if (isSameRootNavigationTarget(target, currentVFile, dollarOffset)) {
			return PsiElement.EMPTY_ARRAY;
		}

		return target;
	}

	private PsiElement @Nullable [] handleResolvedDollarChainNavigation(
			@NotNull PsiElement sourceElement,
			@NotNull P3PsiExtractor.VariableChainInfo chainInfo
	) {
		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}
		P3VariableAccessExpression expression = chainInfo.getExpression();
		String requestedChain = P3VariableAccessExpression.buildChain(
				expression.segments,
				expression.segmentAccessKinds,
				chainInfo.getClickedIndex() + 1
		);
		if (requestedChain.isEmpty()) {
			return null;
		}

		Project project = sourceElement.getProject();
		VirtualFile currentFile = file.getVirtualFile();
		int lookupOffset = Math.max(0, expression.segmentOffsets.get(0) - 1);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		P3ScopeContext scopeContext = new P3ScopeContext(
				project,
				currentFile,
				sourceElement.getTextOffset()
		);
		PsiElement[] target = createRootVariableNavigationTarget(
				project,
				variableIndex,
				requestedChain,
				scopeContext,
				lookupOffset,
				sourceElement.getTextOffset()
		);
		return isSameRootNavigationTarget(target, currentFile, sourceElement.getTextOffset())
				? PsiElement.EMPTY_ARRAY
				: target;
	}

	private PsiElement @Nullable [] handleVariableUsageDeclarationNavigation(
			@NotNull PsiElement sourceElement
	) {
		return handleVariableUsageDeclarationNavigation(
				sourceElement,
				sourceElement.getTextOffset()
		);
	}

	private PsiElement @Nullable [] handleVariableUsageDeclarationNavigation(
			@NotNull PsiElement sourceElement,
			int declarationOffset
	) {
		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();
		P3VariableUsageService usageService =
				P3VariableUsageService.getInstance(project);
		P3VariableUsageService.DeclarationUsageResult declarationUsageResult =
				usageService.findDeclarationUsages(
						file.getVirtualFile(),
						declarationOffset,
						GlobalSearchScope.projectScope(project)
				);
		if (declarationUsageResult == null) {
			return null;
		}

		PsiElement[] targets = createVariableUsageNavigationTargets(
				project,
				declarationUsageResult.usages(),
				usage -> P3VariableUsageService.isSelectedDeclaration(
						usage,
						declarationUsageResult.target()
				)
		);
		return targets.length > 0 ? targets : null;
	}

	private PsiElement @NotNull [] createVariableUsageNavigationTargets(
			@NotNull Project project,
			@NotNull VirtualFile selectedFile,
			@NotNull P3PsiExtractor.VariableRootInfo root
	) {
		P3VariableUsageService usageService =
				P3VariableUsageService.getInstance(project);
		P3VariableSymbol symbol = usageService.resolveSymbol(
				selectedFile,
				root.getVarKey(),
				root.getStartOffset(),
				root.getLookupMode()
		);
		if (symbol == null) {
			return PsiElement.EMPTY_ARRAY;
		}

		List<P3VariableUsageService.VariableUsage> usages = usageService.findUsages(
				symbol,
				GlobalSearchScope.projectScope(project)
		);
		return createVariableUsageNavigationTargets(
				project,
				usages,
				usage -> P3VariableUsageService.isSelectedAssignment(
						usage,
						selectedFile,
						root.getStartOffset()
				)
		);
	}

	private PsiElement @NotNull [] createVariableUsageNavigationTargets(
			@NotNull Project project,
			@NotNull List<P3VariableUsageService.VariableUsage> usages,
			@NotNull Predicate<P3VariableUsageService.VariableUsage> excludedUsage
	) {
		List<PsiElement> targets = new ArrayList<>(usages.size());
		PsiManager psiManager = PsiManager.getInstance(project);
		for (P3VariableUsageService.VariableUsage usage : usages) {
			if (excludedUsage.test(usage)) {
				continue;
			}
			PsiFile usageFile = psiManager.findFile(usage.getFile());
			if (usageFile == null
					|| usage.getStartOffset() < 0
					|| usage.getStartOffset() >= usageFile.getTextLength()) {
				continue;
			}
			PsiElement targetElement = usageFile.findElementAt(usage.getStartOffset());
			if (targetElement != null) {
				targets.add(P3NavigationTargets.createVariableUsageTarget(targetElement, usage));
			}
		}
		return targets.isEmpty()
				? PsiElement.EMPTY_ARRAY
				: targets.toArray(new PsiElement[0]);
	}

	/**
	 * Создаёт navigation target для переменной или её цепочки прямо из общего resolver-а.
	 */
	private PsiElement @Nullable [] createRootVariableNavigationTarget(
			@NotNull Project project,
			@NotNull P3VariableIndex varIndex,
			@NotNull String varKey,
			@NotNull P3ScopeContext scopeContext,
			int lookupOffset,
			int sameTargetOffset
	) {
		P3ResolveResult result = varIndex.withSharedResolveCache(() -> {
			varIndex.cacheScopeContextForRequest(scopeContext, lookupOffset);
			return varIndex.resolveChainResult(
					varKey,
					new P3ResolverContext(
							project,
							scopeContext.getCurrentFile(),
							lookupOffset,
							scopeContext.getVariableSearchFiles(),
							P3ResolverContext.Mode.NAVIGATION,
							P3ResolverContext.LookupMode.READ
					)
			);
		});
		if (result == null || !result.hasNavigationTarget || result.navigationFile == null) {
			if (DEBUG) {
				System.out.println("[GotoDecl.rootNav] noTarget"
						+ " varKey=" + varKey
						+ " lookupOffset=" + lookupOffset
						+ " currentFile=" + scopeContext.getCurrentFile().getPath()
						+ " result=" + result);
			}
			return null;
		}
		if (DEBUG) {
			System.out.println("[GotoDecl.rootNav] target"
					+ " varKey=" + varKey
					+ " lookupOffset=" + lookupOffset
					+ " targetFile=" + result.navigationFile.getPath()
					+ " targetOffset=" + result.navigationOffset
					+ " kind=" + result.provenance.kind
					+ " sourceFile=" + (result.provenance.file != null ? result.provenance.file.getPath() : "null")
					+ " sourceOffset=" + result.provenance.offset
					+ " class=" + result.currentShape.className
					+ " hashKeys=" + (result.currentShape.hashKeys != null ? result.currentShape.hashKeys.keySet() : null));
		}
		if (sameTargetOffset >= 0
				&& result.navigationFile.equals(scopeContext.getCurrentFile())
				&& result.navigationOffset == sameTargetOffset) {
			return PsiElement.EMPTY_ARRAY;
		}
		PsiElement[] methodTarget = createMethodTargetsFromResolvedElements(
				project,
				List.of(new P3ResolvedElement(
						varKey,
						resolvedElementKindFromProvenance(result.provenance.kind),
						result.currentShape,
						result.currentValue.valueId,
						result.provenance,
						null
				)),
				extractNavigationLookupName(varKey)
		);
		if (methodTarget != null) {
			return methodTarget;
		}
		return createVariableNavigationTarget(project, result.navigationFile, result.navigationOffset);
	}

	private static boolean isSameRootNavigationTarget(
			PsiElement @Nullable [] target,
			@NotNull VirtualFile currentFile,
			int dollarOffset
	) {
		if (target == null || target.length == 0 || target[0] == null) return false;
		PsiFile targetFile = target[0].getContainingFile();
		return targetFile != null
				&& currentFile.equals(targetFile.getVirtualFile())
				&& target[0].getTextOffset() == dollarOffset;
	}

	private static @NotNull P3ResolvedElement.Kind resolvedElementKindFromProvenance(
			@NotNull ru.artlebedev.parser3.index.P3Provenance.Kind kind
	) {
		return switch (kind) {
			case HASH_KEY -> P3ResolvedElement.Kind.HASH_KEY;
			case TABLE_COLUMN -> P3ResolvedElement.Kind.TABLE_COLUMN;
			case CLASS_PROPERTY -> P3ResolvedElement.Kind.CLASS_PROPERTY;
			case GETTER -> P3ResolvedElement.Kind.GETTER;
			case METHOD -> P3ResolvedElement.Kind.METHOD;
			case BUILTIN -> P3ResolvedElement.Kind.BUILTIN_PROPERTY;
			case SYNTHETIC_READ_CHAIN, VARIABLE, UNKNOWN -> P3ResolvedElement.Kind.VARIABLE;
		};
	}

	private static @NotNull String extractNavigationLookupName(@NotNull String varKey) {
		return P3VariableAccessExpression.parse(varKey).lookupName;
	}

	/**
	 * Вычисляет offset символа $ для переменной из PSI элемента.
	 * Индекс хранит offset именно $, а sourceElement может быть на любом токене
	 * ($, self, MAIN, var). Нужно пройти назад по цепочке токенов до $.
	 *
	 * Примеры: $var → offset($), $self.var → offset($), $MAIN:var → offset($)
	 */
	private static int computeDollarOffset(
			@NotNull PsiElement sourceElement,
			@NotNull PsiElement searchFrom,
			@NotNull IElementType elementType
	) {
		// Если сам элемент — $ (DOLLAR_VARIABLE), возвращаем его offset
		if (elementType == Parser3TokenTypes.DOLLAR_VARIABLE) {
			return sourceElement.getTextOffset();
		}

		// Если IMPORTANT_VARIABLE ($result, $self, $MAIN) — ищём $ перед ним
		if (elementType == Parser3TokenTypes.IMPORTANT_VARIABLE) {
			PsiElement prevDollar = searchFrom.getPrevSibling();
			if (prevDollar != null && prevDollar.getNode() != null
					&& prevDollar.getNode().getElementType() == Parser3TokenTypes.DOLLAR_VARIABLE) {
				return prevDollar.getTextOffset();
			}
			return sourceElement.getTextOffset();
		}

		// VARIABLE — идём назад по цепочке
		int result = sourceElement.getTextOffset();
		PsiElement prev = sourceElement.getPrevSibling();
		if (prev == null && sourceElement.getParent() != null) {
			prev = sourceElement.getParent().getPrevSibling();
		}
		if (prev == null || prev.getNode() == null) return result;

		IElementType pt = prev.getNode().getElementType();

		if (pt == Parser3TokenTypes.DOLLAR_VARIABLE) {
			// $var — prev = $
			return prev.getTextOffset();
		}

		if (pt == Parser3TokenTypes.IMPORTANT_VARIABLE) {
			// $self (prev = "self") или $MAIN (prev = "MAIN") — ищём $ перед ним
			return findDollarBefore(prev);
		}

		if (pt == Parser3TokenTypes.DOT || pt == Parser3TokenTypes.COLON) {
			// .var или :var — ищём ещё назад
			PsiElement pp = prev.getPrevSibling();
			if (pp != null && pp.getNode() != null) {
				IElementType ppt = pp.getNode().getElementType();
				if (ppt == Parser3TokenTypes.IMPORTANT_VARIABLE) {
					// $self.var или $MAIN:var — pp = "self"/"MAIN", ищём $ перед ним
					return findDollarBefore(pp);
				}
				if (ppt == Parser3TokenTypes.DOLLAR_VARIABLE) {
					return pp.getTextOffset();
				}
			}
		}

		return result;
	}

	/**
	 * Ищет DOLLAR_VARIABLE ($) перед заданным элементом (обычно IMPORTANT_VARIABLE).
	 */
	private static int findDollarBefore(@NotNull PsiElement element) {
		PsiElement before = element.getPrevSibling();
		if (before != null && before.getNode() != null
				&& before.getNode().getElementType() == Parser3TokenTypes.DOLLAR_VARIABLE) {
			return before.getTextOffset();
		}
		return element.getTextOffset();
	}

	/**
	 * Обрабатывает вызов метода через BASE: — ищет метод в базовом классе текущего класса.
	 */
	private PsiElement @Nullable [] handleBaseMethodCall(
			@NotNull PsiElement sourceElement,
			@NotNull String methodName,
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles
	) {
		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		List<P3MethodDeclaration> baseMethods = P3MethodCallResolver.resolveBaseMethodDeclarations(
				project,
				file.getVirtualFile(),
				sourceElement.getTextOffset(),
				methodName,
				visibleFiles
		);

		if (baseMethods.isEmpty()) {
			return null;
		}
		return createMethodTargets(project, baseMethods, methodName);
	}

	/**
	 * Обрабатывает вызов метода через self: — ищет метод только в текущем классе и его @BASE цепочке.
	 * ^self.method[] — вызов метода текущего объекта.
	 */
	private PsiElement @Nullable [] handleSelfMethodCall(
			@NotNull PsiElement sourceElement,
			@NotNull String methodName,
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles
	) {
		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		// Находим текущий класс
		int offset = sourceElement.getTextOffset();
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3ClassDeclaration currentClass = classIndex.findClassAtOffset(file.getVirtualFile(), offset);

		// Ищем все методы с этим именем
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> allMethods = methodIndex.findInFiles(methodName, visibleFiles);

		if (currentClass != null && !"MAIN".equals(currentClass.getName())) {
			// Есть именованный класс (не MAIN) — ищем по иерархии с приоритетом текущему классу
			// Идём по иерархии: текущий класс -> @BASE -> @BASE @BASE -> ...
			// Возвращаем метод из ПЕРВОГО класса в иерархии где он найден

			P3ClassDeclaration current = currentClass;
			Set<String> visited = new HashSet<>();

			while (current != null && visited.add(current.getName())) {
				// Ищем метод в текущем классе иерархии
				for (P3MethodDeclaration method : allMethods) {
					if (isMethodDirectlyInClass(method, current)) {
						// Нашли метод в этом классе — возвращаем только его
						return createMethodTargets(project, Collections.singletonList(method), methodName);
					}
				}

				// Идём к базовому классу
				String baseName = current.getBaseClassName();
				if (baseName == null || baseName.isEmpty()) {
					break;
				}
				current = classIndex.findLastInFiles(baseName, visibleFiles);
			}

			return null;
		} else {
			// Мы в MAIN классе — ^self.method[] работает как ^MAIN:method[]
			// Ищем методы MAIN во всех видимых файлах
			List<P3MethodDeclaration> mainMethods = new ArrayList<>();
			for (P3MethodDeclaration method : allMethods) {
				String methodClassName = findClassNameForMethod(method, project);
				if ("MAIN".equals(methodClassName)) {
					mainMethods.add(method);
				}
			}

			if (mainMethods.isEmpty()) {
				return null;
			}

			Collections.reverse(mainMethods);
			return createMethodTargets(project, mainMethods, methodName);
		}
	}

	/**
	 * Проверяет, определён ли метод непосредственно в указанном классе (по offset).
	 */
	private boolean isMethodDirectlyInClass(
			@NotNull P3MethodDeclaration method,
			@NotNull P3ClassDeclaration classDecl
	) {
		if (!method.getFile().equals(classDecl.getFile())) {
			return false;
		}
		int methodOffset = method.getOffset();
		int classStart = classDecl.getStartOffset();
		int classEnd = classDecl.getEndOffset();
		return methodOffset >= classStart && methodOffset < classEnd;
	}

	/**
	 * Обрабатывает вызов метода через MAIN: — ищет метод только в MAIN классах.
	 * ^MAIN:method[] — вызов глобального метода.
	 */
	private PsiElement @Nullable [] handleMainMethodCall(
			@NotNull PsiElement sourceElement,
			@NotNull String methodName,
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles
	) {
		// Ищем все методы с этим именем
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> allMethods = methodIndex.findInFiles(methodName, visibleFiles);

		// Фильтруем — оставляем только методы из MAIN классов
		List<P3MethodDeclaration> mainMethods = new ArrayList<>();
		for (P3MethodDeclaration method : allMethods) {
			String methodClassName = findClassNameForMethod(method, project);
			if ("MAIN".equals(methodClassName)) {
				mainMethods.add(method);
			}
		}

		if (mainMethods.isEmpty()) {
			return null;
		}

		Collections.reverse(mainMethods);
		return createMethodTargets(project, mainMethods, methodName);
	}

	/**
	 * Обрабатывает клик на объявлении метода (@method[]) — навигация к вызовам этого метода.
	 * Ищет все вызовы в видимых файлах с учётом класса-владельца.
	 *
	 * ОПТИМИЗАЦИЯ: Сначала получаем ВСЕ вызовы метода из индекса (быстро),
	 * потом фильтруем по видимости только файлы с вызовами (а не все файлы проекта).
	 */
	private PsiElement @Nullable [] handleMethodDefinitionNavigation(@NotNull PsiElement sourceElement) {
		String text = sourceElement.getText();
		if (text == null || !text.startsWith("@")) {
			return null;
		}

		// Извлекаем имя метода из @methodName или @methodName[params]
		String methodName = extractMethodNameFromDefinition(text);
		if (methodName == null || methodName.isEmpty()) {
			return null;
		}

		PsiFile file = sourceElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		Project project = sourceElement.getProject();
		VirtualFile currentFile = file.getVirtualFile();

		// Обратный Ctrl-клик сохраняет прежний быстрый индексный путь.
		int offset = sourceElement.getTextOffset();
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3ClassDeclaration ownerClass =
				classIndex.findClassAtOffset(currentFile, offset);
		String ownerClassName =
				ownerClass != null ? ownerClass.getName() : null;
		List<P3MethodCallIndex.MethodCallResult> calls =
				findMethodCallsOptimized(
						project,
						currentFile,
						methodName,
						ownerClassName
				);

		if (calls.isEmpty()) {
			return PsiElement.EMPTY_ARRAY;
		}

		// Создаём navigation targets
		return createMethodCallTargets(project, calls, methodName);
	}

	/**
	 * Быстрый поиск вызовов для обратного Ctrl-клика по объявлению.
	 */
	private @NotNull List<P3MethodCallIndex.MethodCallResult>
			findMethodCallsOptimized(
					@NotNull Project project,
					@NotNull VirtualFile currentFile,
					@NotNull String methodName,
					@Nullable String ownerClassName
			) {
		P3MethodCallIndex callIndex =
				P3MethodCallIndex.getInstance(project);
		List<P3MethodCallIndex.MethodCallResult> allCalls =
				callIndex.findByName(methodName);
		if (allCalls.isEmpty()) {
			return Collections.emptyList();
		}

		Set<VirtualFile> filesWithCalls = new HashSet<>();
		for (P3MethodCallIndex.MethodCallResult call : allCalls) {
			filesWithCalls.add(call.file);
		}
		List<VirtualFile> visibleFilesWithCalls =
				P3ScopeContext.filterFilesThatCanSeeMethod(
						project,
						currentFile,
						ownerClassName,
						new ArrayList<>(filesWithCalls)
				);
		if (visibleFilesWithCalls.isEmpty()) {
			return Collections.emptyList();
		}
		return callIndex.filterCallsForMethod(
				ownerClassName,
				visibleFilesWithCalls,
				allCalls
		);
	}

	/**
	 * Извлекает имя метода из строки определения (@methodName или @methodName[params]).
	 */
	private @Nullable String extractMethodNameFromDefinition(@NotNull String text) {
		if (!text.startsWith("@")) {
			return null;
		}

		// Убираем @
		String withoutAt = text.substring(1);

		// Ищем [ или конец строки
		int bracketPos = withoutAt.indexOf('[');
		String methodName;
		if (bracketPos > 0) {
			methodName = withoutAt.substring(0, bracketPos).trim();
		} else {
			methodName = withoutAt.trim();
		}

		// @GET_xxx → xxx (для навигации к вызовам ^xxx[])
		if (methodName.startsWith("GET_") && !methodName.equals("GET_DEFAULT")) {
			methodName = methodName.substring(4);
		}

		return methodName;
	}

	/**
	 * Создаёт navigation targets для вызовов методов.
	 */
	private PsiElement @Nullable [] createMethodCallTargets(
			@NotNull Project project,
			@NotNull List<P3MethodCallIndex.MethodCallResult> calls,
			@NotNull String methodName
	) {
		List<PsiElement> targets = new ArrayList<>();
		List<PsiElement> commentTargets = new ArrayList<>(); // Вызовы в комментариях - отдельно
		PsiManager psiManager = PsiManager.getInstance(project);

		for (P3MethodCallIndex.MethodCallResult call : calls) {
			PsiFile callFile = psiManager.findFile(call.file);
			if (callFile != null) {
				PsiElement target = callFile.findElementAt(call.callInfo.offset);
				if (target != null) {
					P3NavigationTargets.MethodCallTarget navTarget = new P3NavigationTargets.MethodCallTarget(target, call, methodName);
					// Комментарии в отдельный список
					if (call.callInfo.isInComment) {
						commentTargets.add(navTarget);
					} else {
						targets.add(navTarget);
					}
				}
			}
		}

		// Добавляем комментарии в конец
		targets.addAll(commentTargets);

		return targets.isEmpty() ? PsiElement.EMPTY_ARRAY : targets.toArray(new PsiElement[0]);
	}

	/**
	 * Проверяет принадлежит ли метод классу или его иерархии наследования.
	 */
	boolean isMethodInClassHierarchy(
			@NotNull P3MethodDeclaration method,
			@NotNull P3ClassDeclaration targetClass,
			@NotNull P3ClassIndex classIndex,
			@NotNull List<VirtualFile> visibleFiles
	) {
		// Проверяем по файлу и offset — метод должен быть внутри класса
		VirtualFile methodFile = method.getFile();
		int methodOffset = method.getOffset();

		// Проходим по иерархии классов
		P3ClassDeclaration current = targetClass;
		Set<String> visited = new HashSet<>();

		while (current != null && visited.add(current.getName())) {
			// Проверяем что метод внутри этого класса
			if (methodFile.equals(current.getFile())) {
				int classStart = current.getStartOffset();
				int classEnd = current.getEndOffset();
				if (methodOffset >= classStart && methodOffset < classEnd) {
					return true;
				}
			}

			// Идём к базовому классу
			String baseName = current.getBaseClassName();
			if (baseName == null || baseName.isEmpty()) {
				break;
			}
			current = classIndex.findLastInFiles(baseName, visibleFiles);
		}

		return false;
	}

	/**
	 * Проверяет, определён ли метод непосредственно в указанном классе (не в иерархии).
	 */
	boolean isMethodDefinedInClass(
			@NotNull String methodName,
			@NotNull String className,
			@NotNull P3ClassIndex classIndex,
			@NotNull P3MethodIndex methodIndex,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ClassDeclaration classDecl = classIndex.findLastInFiles(className, visibleFiles);
		if (classDecl == null) {
			return false;
		}

		List<P3MethodDeclaration> methods = methodIndex.findInFiles(methodName, visibleFiles);
		for (P3MethodDeclaration method : methods) {
			// Проверяем что метод определён именно в этом классе
			if (method.getFile().equals(classDecl.getFile())) {
				int methodOffset = method.getOffset();
				int classStart = classDecl.getStartOffset();
				int classEnd = classDecl.getEndOffset();
				if (methodOffset >= classStart && methodOffset < classEnd) {
					return true;
				}
			}
		}

		return false;
	}

	/**
	 * Ищет только @GET_ свойство в указанном классе и его @BASE.
	 * Обычный метод с таким же именем не считается свойством.
	 */
	private PsiElement @Nullable [] handleGetterClassPropertyCall(
			@NotNull Project project,
			@NotNull String className,
			@NotNull String propertyName,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		List<P3ClassDeclaration> allClassDecls = classIndex.findByName(className);

		List<P3ClassDeclaration> visibleClassDecls = new ArrayList<>();
		for (P3ClassDeclaration decl : allClassDecls) {
			if (visibleFiles.contains(decl.getFile())) {
				visibleClassDecls.add(decl);
			}
		}
		if (visibleClassDecls.isEmpty()) {
			return PsiElement.EMPTY_ARRAY;
		}

		List<VirtualFile> classFiles = new ArrayList<>();
		for (P3ClassDeclaration decl : visibleClassDecls) {
			if (!classFiles.contains(decl.getFile())) {
				classFiles.add(decl.getFile());
			}
		}

		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> methodDeclarations = methodIndex.findInFiles(propertyName, classFiles);
		List<P3MethodDeclaration> filteredMethods = new ArrayList<>();
		for (P3MethodDeclaration method : methodDeclarations) {
			if (!method.isGetter()) continue;

			String methodClassName = findClassNameForMethod(method, project);
			if (methodClassName.equals(className)) {
				filteredMethods.add(method);
			}
		}

		if (!filteredMethods.isEmpty()) {
			return createMethodTargets(project, filteredMethods, propertyName);
		}

		P3ClassDeclaration lastDecl = visibleClassDecls.get(visibleClassDecls.size() - 1);
		String baseClassName = lastDecl.getBaseClassName();
		if (baseClassName != null && !baseClassName.isEmpty()) {
			return handleGetterClassPropertyCall(project, baseClassName, propertyName, visibleFiles);
		}
		return PsiElement.EMPTY_ARRAY;
	}

	/**
	 * Обрабатывает вызов метода класса: ^User::create[] или ^User:method[]
	 * Валидность уже проверена в P3PsiExtractor.parseMethodCall()
	 */
	private PsiElement @Nullable [] handleClassMethodCall(
			@NotNull PsiElement sourceElement,
			@NotNull String className,
			@NotNull String methodName,
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles
	) {

		// Ищем класс
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);

		// Для partial-классов ищем все объявления класса
		List<P3ClassDeclaration> allClassDecls = classIndex.findByName(className);

		// Фильтруем по видимым файлам
		List<P3ClassDeclaration> visibleClassDecls = new ArrayList<>();
		for (P3ClassDeclaration decl : allClassDecls) {
			if (visibleFiles.contains(decl.getFile())) {
				visibleClassDecls.add(decl);
			}
		}


		if (visibleClassDecls.isEmpty()) {
			return PsiElement.EMPTY_ARRAY;
		}

		// Если нет имени метода - переходим к последнему классу
		if (methodName.isEmpty()) {
			return navigateToClass(project, visibleClassDecls.get(visibleClassDecls.size() - 1));
		}

		// Собираем все файлы, в которых определён класс (для partial)
		List<VirtualFile> classFiles = new ArrayList<>();
		for (P3ClassDeclaration decl : visibleClassDecls) {
			if (!classFiles.contains(decl.getFile())) {
				classFiles.add(decl.getFile());
			}
		}

		// Ищем метод во всех файлах класса
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> methodDeclarations = methodIndex.findInFiles(methodName, classFiles);


		if (methodDeclarations.isEmpty()) {
			// Метод не найден в самом классе — ищем в @BASE
			String baseClassName = null;
			P3ClassDeclaration lastDecl = visibleClassDecls.get(visibleClassDecls.size() - 1);
			baseClassName = lastDecl.getBaseClassName();

			if (baseClassName != null && !baseClassName.isEmpty()) {
				return handleClassMethodCall(sourceElement, baseClassName, methodName, project, visibleFiles);
			}
			return PsiElement.EMPTY_ARRAY;
		}

		// Фильтруем методы — оставляем только те, что принадлежат указанному классу
		List<P3MethodDeclaration> filteredMethods = new ArrayList<>();
		for (P3MethodDeclaration method : methodDeclarations) {
			String methodClassName = findClassNameForMethod(method, project);
			if (methodClassName.equals(className)) {
				filteredMethods.add(method);
			}
		}

		if (filteredMethods.isEmpty()) {
			// Не найден в указанном классе — ищем в @BASE
			String baseClassName = null;
			P3ClassDeclaration lastDecl = visibleClassDecls.get(visibleClassDecls.size() - 1);
			baseClassName = lastDecl.getBaseClassName();

			if (baseClassName != null && !baseClassName.isEmpty()) {
				return handleClassMethodCall(sourceElement, baseClassName, methodName, project, visibleFiles);
			}
			return PsiElement.EMPTY_ARRAY;
		}

		// Создаём targets для найденных методов
		return createMethodTargets(project, filteredMethods, methodName);
	}

	/**
	 * Обрабатывает простой вызов: ^methodName[] или ^ClassName[]
	 */
	private PsiElement @Nullable [] handleSimpleCall(
			@NotNull PsiElement sourceElement,
			@NotNull String name,
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles
	) {
		PsiFile currentFile = sourceElement.getContainingFile();
		VirtualFile currentVirtualFile = currentFile != null ? currentFile.getVirtualFile() : null;

		// Определяем в каком классе находится вызов
		int offset = sourceElement.getTextOffset();
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3ClassDeclaration currentClass = currentVirtualFile != null
				? classIndex.findClassAtOffset(currentVirtualFile, offset)
				: null;
		String currentClassName = currentClass != null ? currentClass.getName() : "MAIN";

		// Сначала ищем метод
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> allMethodDeclarations = methodIndex.findInFiles(name, visibleFiles);

		// Если мы внутри именованного класса (не MAIN) — ищем метод по иерархии как ^self.method[]
		if (currentClass != null && !"MAIN".equals(currentClassName)) {
			// Идём по иерархии: текущий класс -> @BASE -> ...
			P3ClassDeclaration current = currentClass;
			Set<String> visited = new HashSet<>();

			while (current != null && visited.add(current.getName())) {
				// Ищем метод в текущем классе иерархии
				for (P3MethodDeclaration method : allMethodDeclarations) {
					if (isMethodDirectlyInClass(method, current)) {
						// Нашли метод в этом классе — возвращаем только его
						return createMethodTargets(project, Collections.singletonList(method), name);
					}
				}

				// Идём к базовому классу
				String baseName = current.getBaseClassName();
				if (baseName == null || baseName.isEmpty()) {
					break;
				}
				current = classIndex.findLastInFiles(baseName, visibleFiles);
			}

			// Не нашли в иерархии — пробуем MAIN методы
		}

		// Фильтруем методы — только MAIN
		List<P3MethodDeclaration> filteredMethods = new ArrayList<>();

		for (P3MethodDeclaration decl : allMethodDeclarations) {
			String declClassName = findClassNameForMethod(decl, project);
			if ("MAIN".equals(declClassName)) {
				filteredMethods.add(decl);
			}
		}

		if (!filteredMethods.isEmpty()) {
			// Сортируем по приоритету видимости: текущий файл первым, затем по порядку в visibleFiles
			VirtualFile finalCurrentVirtualFile = currentVirtualFile;
			filteredMethods.sort((a, b) -> {
				// Текущий файл всегда первый
				boolean aIsCurrent = a.getFile().equals(finalCurrentVirtualFile);
				boolean bIsCurrent = b.getFile().equals(finalCurrentVirtualFile);
				if (aIsCurrent && !bIsCurrent) return -1;
				if (!aIsCurrent && bIsCurrent) return 1;

				// Затем по порядку в visibleFiles (чем раньше — тем ближе по видимости)
				int aIndex = visibleFiles.indexOf(a.getFile());
				int bIndex = visibleFiles.indexOf(b.getFile());

				// Если файл не найден в списке — он в конце
				if (aIndex == -1) aIndex = Integer.MAX_VALUE;
				if (bIndex == -1) bIndex = Integer.MAX_VALUE;

				return Integer.compare(aIndex, bIndex);
			});

			return createMethodTargets(project, filteredMethods, name);
		}

		// Методы не найдены - пробуем как класс
		P3ClassDeclaration classDecl = classIndex.findLastInFiles(name, visibleFiles);

		if (classDecl != null) {
			return navigateToClass(project, classDecl);
		}

		return null;
	}

	/**
	 * Определяет имя класса, в котором находится элемент.
	 * Возвращает "MAIN" если элемент не внутри именованного класса.
	 */
	private @NotNull String findContainingClassName(@NotNull PsiElement element) {
		PsiFile file = element.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return "MAIN";
		}

		P3ClassIndex classIndex = P3ClassIndex.getInstance(element.getProject());
		P3ClassDeclaration classDecl = classIndex.findClassAtOffset(file.getVirtualFile(), element.getTextOffset());

		return classDecl != null ? classDecl.getName() : "MAIN";
	}

	/**
	 * Определяет имя класса, которому принадлежит метод.
	 */
	private @NotNull String findClassNameForMethod(@NotNull P3MethodDeclaration method, @NotNull Project project) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3ClassDeclaration classDecl = classIndex.findClassAtOffset(method.getFile(), method.getOffset());

		return classDecl != null ? classDecl.getName() : "MAIN";
	}

	/**
	 * Навигация по hash key chain: $value.key4.list → клик на "key4" или "list".
	 * Ходит назад по DOT/VARIABLE до $root, строит цепочку, ищет P3HashEntry с offset.
	 */
	private PsiElement @Nullable [] handleHashKeyNavigation(@NotNull PsiElement clickedElement) {
		String clickedName = clickedElement.getText();
		if (clickedName == null || clickedName.isEmpty()) return null;
		if (DEBUG) System.out.println("[handleHashKeyNav] clickedName=" + clickedName + " type=" + clickedElement.getNode().getElementType());

		PsiElement searchFrom = clickedElement;
		PsiElement parent = clickedElement.getParent();
		if (parent != null && clickedElement.getNextSibling() == null && clickedElement.getPrevSibling() == null) {
			searchFrom = parent;
		}
		if (DEBUG) System.out.println("[handleHashKeyNav] searchFrom=" + searchFrom.getText() + " type=" + searchFrom.getNode().getElementType());

		// Собираем цепочку сегментов назад: list → key4 → value → $
		java.util.List<String> segments = new java.util.ArrayList<>();
		segments.add(clickedName);

		String prefix = null; // self. или MAIN:
		PsiElement cur = searchFrom;
		int chainLookupOffset = -1;

		while (true) {
			PsiElement prev = cur.getPrevSibling();
			if (prev == null || prev.getNode() == null) { if (DEBUG) System.out.println("[handleHashKeyNav] prev=null, return null"); return null; }

			IElementType prevType = prev.getNode().getElementType();
			if (DEBUG) System.out.println("[handleHashKeyNav] prevType=" + prevType + " prev='" + prev.getText() + "'");
			if (prevType != Parser3TokenTypes.DOT) { if (DEBUG) System.out.println("[handleHashKeyNav] not DOT, return null"); return null; }

			PsiElement beforeDot = prev.getPrevSibling();
			if (beforeDot == null || beforeDot.getNode() == null) { if (DEBUG) System.out.println("[handleHashKeyNav] beforeDot=null, return null"); return null; }

			// Разворачиваем wrapper (VARIABLE внутри COMPOSITE)
			PsiElement unwrapped = beforeDot;
			if (unwrapped.getFirstChild() != null && unwrapped.getFirstChild() == unwrapped.getLastChild()) {
				unwrapped = unwrapped.getFirstChild();
			}

			IElementType bdType = unwrapped.getNode().getElementType();
			if (DEBUG) System.out.println("[handleHashKeyNav] bdType=" + bdType + " unwrapped='" + unwrapped.getText() + "'");

			if (bdType == Parser3TokenTypes.VARIABLE || bdType == Parser3TokenTypes.NUMBER) {
				segments.add(unwrapped.getText());
				cur = beforeDot;
				// Проверяем: что стоит перед этим VARIABLE/NUMBER?
				PsiElement beforeVar = beforeDot.getPrevSibling();
				if (beforeVar != null && beforeVar.getNode() != null) {
					IElementType beforeVarType = beforeVar.getNode().getElementType();
					if (beforeVarType == Parser3TokenTypes.DOLLAR_VARIABLE) {
						// Нашли корень: $root
						chainLookupOffset = beforeVar.getTextOffset();
						break;
					}
					// ${root.key} — перед root стоит LBRACE, перед LBRACE стоит $
					if (beforeVarType == Parser3TokenTypes.LBRACE) {
						PsiElement beforeLbrace = beforeVar.getPrevSibling();
						if (beforeLbrace != null && beforeLbrace.getNode() != null
								&& beforeLbrace.getNode().getElementType() == Parser3TokenTypes.DOLLAR_VARIABLE) {
							chainLookupOffset = beforeLbrace.getTextOffset();
							break;
						}
					}
					// ^MAIN:root.key или $MAIN:root.key — перед root стоит COLON
					if (beforeVarType == Parser3TokenTypes.COLON) {
						PsiElement beforeColon = beforeVar.getPrevSibling();
						if (beforeColon != null && beforeColon.getNode() != null) {
							IElementType bct = beforeColon.getNode().getElementType();
							if (bct == Parser3TokenTypes.IMPORTANT_METHOD || bct == Parser3TokenTypes.METHOD
									|| bct == Parser3TokenTypes.IMPORTANT_VARIABLE) {
								String bcText = beforeColon.getText();
								if (bcText.contains("MAIN")) prefix = "MAIN:";
								else if (bcText.contains("BASE")) prefix = "BASE:";
								break;
							}
						}
					}
					// ^root.key — перед root стоит METHOD токен (^root)
					if (beforeVarType == Parser3TokenTypes.METHOD || beforeVarType == Parser3TokenTypes.IMPORTANT_METHOD) {
						// Это цепочка вида ^root.key — root уже в segments, останавливаемся
						break;
					}
				}
				// Может быть ещё DOT → продолжаем
				continue;
			} else if (bdType == Parser3TokenTypes.IMPORTANT_VARIABLE) {
				String impText = unwrapped.getText();
				if ("self".equals(impText) || "$self".equals(impText)) {
					prefix = "self.";
					// Проверяем $ перед self
					PsiElement beforeSelf = beforeDot.getPrevSibling();
					if (beforeSelf != null && beforeSelf.getNode() != null
							&& beforeSelf.getNode().getElementType() == Parser3TokenTypes.DOLLAR_VARIABLE) {
						break;
					}
					break;
				} else if ("MAIN".equals(impText) || "$MAIN".equals(impText)) {
					prefix = "MAIN:";
					break;
				}
				return null;
			} else if (bdType == Parser3TokenTypes.METHOD) {
				// ^root.key — ^root это METHOD токен, текст начинается с ^
				String methodText = unwrapped.getText();
				if (methodText != null && methodText.startsWith("^")) {
					segments.add(methodText.substring(1)); // без ^
				} else {
					segments.add(methodText != null ? methodText : "");
				}
				break; // METHOD — это всегда корень
			} else {
				return null;
			}
		}

		// Переворачиваем: [list, key4, value] → [value, key4, list]
		java.util.Collections.reverse(segments);
		if (DEBUG) System.out.println("[handleHashKeyNav] segments=" + segments);
		if (segments.size() < 2) { if (DEBUG) System.out.println("[handleHashKeyNav] segments<2, return null"); return null; }

		// Строим varKey: "value.key4.list" (цепочка до кликнутого сегмента включительно)
		String rootVarName = (prefix != null ? prefix : "") + segments.get(0);
		StringBuilder chainBuilder = new StringBuilder(rootVarName);
		for (int i = 1; i < segments.size(); i++) {
			chainBuilder.append('.').append(segments.get(i));
		}
		String fullChain = chainBuilder.toString();

		if (DEBUG) System.out.println("[handleHashKeyNav] chain=" + fullChain + " clicked=" + clickedName);

		PsiFile file = clickedElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) return null;

		Project project = clickedElement.getProject();
		VirtualFile currentVFile = file.getVirtualFile();

		ru.artlebedev.parser3.index.P3VariableIndex varIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(project);

		// Ищем P3HashEntry для кликнутого сегмента через единый chain-resolve.
		// Сначала смотрим состояние до текущей записи: оно должно выигрывать у self-target.
		int previousLookupOffset = chainLookupOffset >= 0
				? Math.max(0, chainLookupOffset - 1)
				: clickedElement.getTextOffset();
		List<P3ResolvedSegment> resolvedSegments = resolveHashNavigationSegments(
				project,
				varIndex,
				fullChain,
				clickedName,
				currentVFile,
				previousLookupOffset
		);
		boolean allowSameClickedTarget = false;
		if (resolvedSegments.isEmpty()
				&& chainLookupOffset >= 0
				&& isFullHashBracketChainAssignmentAt(file.getText(), chainLookupOffset, fullChain)) {
			resolvedSegments = resolveHashNavigationSegments(
					project,
					varIndex,
					fullChain,
					clickedName,
					currentVFile,
					clickedElement.getTextOffset() + clickedElement.getTextLength()
			);
			allowSameClickedTarget = true;
		}
		if (DEBUG) System.out.println("[handleHashKeyNav] segment chain=" + fullChain + " segment=" + resolvedSegments);
		for (P3ResolvedSegment resolvedSegment : resolvedSegments) {
			PsiElement[] target = createNavigationTargetFromResolvedSegment(
					project,
					file,
					clickedElement.getTextOffset(),
					clickedName,
					resolvedSegment,
					allowSameClickedTarget
			);
			if (DEBUG) System.out.println("[handleHashKeyNav] resolved target=" + (target != null ? target.length : "null"));
			if (target != null) return target;
		}
		return null;
	}

	private PsiElement @Nullable [] createNavigationTargetFromResolvedSegment(
			@NotNull Project project,
			@NotNull PsiFile clickedFile,
			int clickedOffset,
			@NotNull String clickedName,
			@NotNull P3ResolvedSegment resolvedSegment,
			boolean allowSameClickedTarget
	) {
		VirtualFile targetVFile = resolvedSegment.navigationFile;
		int targetOffset = resolvedSegment.navigationOffset;
		if (!resolvedSegment.hasNavigationTarget || targetVFile == null) {
			return null;
		}

		PsiElement targetElement = findHashEntryTargetElement(
				project,
				targetVFile,
				targetOffset
		);
		if (targetElement == null || (!allowSameClickedTarget && isSameClickedTarget(targetElement, clickedFile, clickedOffset))) {
			return null;
		}

		PsiFile targetPsiFile = targetElement.getContainingFile();
		VirtualFile actualTargetFile = targetPsiFile != null && targetPsiFile.getVirtualFile() != null
				? targetPsiFile.getVirtualFile()
				: targetVFile;
		return new PsiElement[]{P3NavigationTargets.createVariableTarget(
				targetElement,
				actualTargetFile,
				targetOffset
		)};
	}

	private PsiElement @Nullable [] handleBracketLiteralHashKeyNavigation(@NotNull PsiElement clickedElement) {
		PsiFile file = clickedElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) return null;

		String text = file.getText();
		int clickOffset = clickedElement.getTextOffset();
		BracketHashChainInfo chainInfo = buildBracketLiteralHashChain(text, clickOffset);
		if (chainInfo == null) return null;
		if (DEBUG) System.out.println("[handleBracketHashKeyNav] chain=" + chainInfo.fullChain + " clicked=" + chainInfo.clickedName);

		return resolveTextHashKeyNavigation(clickedElement, chainInfo.fullChain, chainInfo.clickedName, clickOffset);
	}

	private PsiElement @Nullable [] handleTextHashKeyNavigation(@NotNull PsiElement clickedElement) {
		IElementType elementType = clickedElement.getNode() != null ? clickedElement.getNode().getElementType() : null;
		if (elementType != Parser3TokenTypes.VARIABLE && elementType != Parser3TokenTypes.NUMBER) return null;

		PsiFile file = clickedElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) return null;

		String text = file.getText();
		int segmentStart = clickedElement.getTextOffset();
		int segmentEnd = segmentStart + clickedElement.getTextLength();
		if (segmentStart < 0 || segmentEnd > text.length() || segmentStart >= segmentEnd) return null;

		int beforeSegment = segmentStart - 1;
		while (beforeSegment >= 0 && Character.isWhitespace(text.charAt(beforeSegment))) beforeSegment--;
		if (beforeSegment < 0 || text.charAt(beforeSegment) != '.') return null;

		int dollarPos = findChainDollarBefore(text, beforeSegment);
		if (dollarPos < 0) return null;

		String clickedName = clickedElement.getText();
		String fullChain = parseDollarChainToSegmentStart(text, dollarPos, segmentStart, clickedName);
		if (fullChain == null) return null;

		int lookupOffset = Math.max(0, dollarPos - 1);
		return resolveTextHashKeyNavigation(clickedElement, fullChain, clickedName, lookupOffset);
	}

	private PsiElement @Nullable [] resolveTextHashKeyNavigation(
			@NotNull PsiElement clickedElement,
			@NotNull String fullChain,
			@NotNull String clickedName,
			int lookupOffset
	) {
		PsiFile file = clickedElement.getContainingFile();
		if (file == null || file.getVirtualFile() == null) return null;

		Project project = clickedElement.getProject();
		VirtualFile currentVFile = file.getVirtualFile();
		ru.artlebedev.parser3.index.P3VariableIndex varIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(project);

		P3ScopeContext scopeContext = new P3ScopeContext(project, currentVFile, lookupOffset);
		java.util.List<VirtualFile> visibleFiles = preferFile(scopeContext.getVariableSearchFiles(), currentVFile);
		String parentChain = parentChainOf(fullChain);
		if (parentChain == null) return null;
		List<P3ResolvedSegment> resolvedSegments = resolveHashNavigationSegments(
				project,
				varIndex,
				fullChain,
				clickedName,
				currentVFile,
				lookupOffset
		);
		if (DEBUG) System.out.println("[handleTextHashKeyNav] chain=" + fullChain + " parent=" + parentChain
				+ " resolvedSegment=" + resolvedSegments);
		for (P3ResolvedSegment resolvedSegment : resolvedSegments) {
			PsiElement[] target = createNavigationTargetFromResolvedSegment(
					project,
					file,
					clickedElement.getTextOffset(),
					clickedName,
					resolvedSegment,
					false
			);
			if (target != null) return target;
		}
		return null;
	}

	private @NotNull List<P3ResolvedSegment> resolveHashNavigationSegments(
			@NotNull Project project,
			@NotNull P3VariableIndex varIndex,
			@NotNull String fullChain,
			@NotNull String clickedName,
			@NotNull VirtualFile currentVFile,
			int lookupOffset
	) {
		String parentChain = parentChainOf(fullChain);
		if (parentChain == null) return java.util.Collections.emptyList();
		ArrayList<P3ResolvedSegment> result = new ArrayList<>();
		P3ResolveResult resolvedFullChain = resolveChainAtOffset(
				project,
				varIndex,
				fullChain,
				currentVFile,
				lookupOffset
		);
		P3ResolvedSegment exactSegment = findResolvedSegmentByLookupName(resolvedFullChain, clickedName);
		if (hasResolvedNavigationSource(exactSegment)) {
			addDistinctNavigationSegment(result, exactSegment);
		}
		return result;
	}

	private static void addDistinctNavigationSegment(
			@NotNull List<P3ResolvedSegment> result,
			@Nullable P3ResolvedSegment candidate
	) {
		if (!hasResolvedNavigationSource(candidate)) return;
		for (P3ResolvedSegment existing : result) {
			if (sameNavigationSource(existing, candidate)) {
				return;
			}
		}
		result.add(candidate);
	}

	private static boolean sameNavigationSource(
			@NotNull P3ResolvedSegment left,
			@NotNull P3ResolvedSegment right
	) {
		return left.navigationOffset == right.navigationOffset
				&& java.util.Objects.equals(left.navigationFile, right.navigationFile);
	}

	private static boolean hasResolvedNavigationSource(@Nullable P3ResolvedSegment segment) {
		return segment != null && segment.hasNavigationTarget;
	}

	private static @Nullable String parentChainOf(@NotNull String fullChain) {
		return P3VariableAccessExpression.parse(fullChain).parentChain;
	}

	private static @Nullable BracketHashChainInfo buildBracketLiteralHashChain(@NotNull String text, int clickOffset) {
		int textLen = text.length();
		if (clickOffset < 0 || clickOffset >= textLen) return null;

		int openBracket = -1;
		for (int i = clickOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '[') {
				openBracket = i;
				break;
			}
			if (ch == '\n' || ch == '\r') return null;
		}
		if (openBracket < 0) return null;

		int closeBracket = Parser3ChainUtils.findMatchingBracket(text, openBracket, textLen, '[');
		if (closeBracket < 0 || clickOffset > closeBracket) return null;

		String bracketText = text.substring(openBracket, closeBracket + 1);
		String literalKey = Parser3ChainUtils.tryExtractLiteralBracketKey(bracketText);
		if (literalKey == null) return null;

		int keyStart = openBracket + 1;
		int keyEnd = closeBracket;
		while (keyStart < keyEnd && Character.isWhitespace(text.charAt(keyStart))) keyStart++;
		while (keyEnd > keyStart && Character.isWhitespace(text.charAt(keyEnd - 1))) keyEnd--;
		if (clickOffset < keyStart || clickOffset >= keyEnd) return null;

		int beforeBracket = openBracket - 1;
		while (beforeBracket >= 0 && Character.isWhitespace(text.charAt(beforeBracket))) beforeBracket--;
		if (beforeBracket < 0 || text.charAt(beforeBracket) != '.') return null;

		int dollarPos = findChainDollarBefore(text, beforeBracket);
		if (dollarPos < 0) return null;

		String fullChain = parseDollarChainToBracketSegment(text, dollarPos, openBracket, literalKey);
		return fullChain != null ? new BracketHashChainInfo(fullChain, literalKey) : null;
	}

	private static boolean isLiteralDotBracketKeyOffset(
			@NotNull String text,
			int clickOffset
	) {
		int textLen = text.length();
		if (clickOffset < 0 || clickOffset >= textLen) {
			return false;
		}
		int openBracket = -1;
		for (int i = clickOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '[') {
				openBracket = i;
				break;
			}
			if (ch == '\n' || ch == '\r') {
				return false;
			}
		}
		if (openBracket < 0) {
			return false;
		}
		int closeBracket =
				Parser3ChainUtils.findMatchingBracket(text, openBracket, textLen, '[');
		if (closeBracket < 0 || clickOffset > closeBracket) {
			return false;
		}
		String bracketText = text.substring(openBracket, closeBracket + 1);
		if (Parser3ChainUtils.tryExtractLiteralBracketKey(bracketText) == null) {
			return false;
		}
		int beforeBracket = openBracket - 1;
		while (beforeBracket >= 0
				&& Character.isWhitespace(text.charAt(beforeBracket))) {
			beforeBracket--;
		}
		return beforeBracket >= 0 && text.charAt(beforeBracket) == '.';
	}

	private static int findChainDollarBefore(@NotNull String text, int fromOffset) {
		for (int i = fromOffset; i >= 0; i--) {
			char ch = text.charAt(i);
			if (ch == '$') return i;
			if (ch == ']' || ch == ')' || ch == '}') {
				i = findMatchingOpenBracketBefore(text, i, ch);
				if (i < 0) return -1;
				continue;
			}
			if (ch == '\n' || ch == '\r' || ch == ';' || ch == '{' || ch == '}') break;
		}
		return -1;
	}

	private static @Nullable String parseDollarChainToBracketSegment(
			@NotNull String text,
			int dollarPos,
			int targetOpenBracket,
			@NotNull String targetKey
	) {
		int textLen = text.length();
		int pos = dollarPos + 1;
		if (pos >= textLen) return null;

		String prefix = "";
		if (startsWithAt(text, pos, "self.")) {
			prefix = "self.";
			pos += 5;
		} else if (startsWithAt(text, pos, "MAIN:")) {
			prefix = "MAIN:";
			pos += 5;
		} else if (startsWithAt(text, pos, "BASE:")) {
			prefix = "BASE:";
			pos += 5;
		}

		if (pos >= textLen || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) return null;
		int rootStart = pos;
		pos++;
		while (pos < textLen && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) pos++;

		StringBuilder chain = new StringBuilder(prefix).append(text, rootStart, pos);
		while (pos < textLen && pos <= targetOpenBracket) {
			while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= textLen || text.charAt(pos) != '.') return null;
			pos++;
			while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= textLen) return null;

			if (pos == targetOpenBracket) {
				chain.append(".[").append(targetKey).append(']');
				return chain.toString();
			}

			String segment = parseIntermediateChainSegment(text, pos);
			if (segment == null) return null;
			chain.append('.').append(segment);
			pos = skipIntermediateChainSegment(text, pos);
			if (pos < 0) return null;
		}
		return null;
	}

	private static @Nullable String parseDollarChainToSegmentStart(
			@NotNull String text,
			int dollarPos,
			int targetSegmentStart,
			@NotNull String targetKey
	) {
		int textLen = text.length();
		int pos = dollarPos + 1;
		if (pos >= textLen) return null;

		String prefix = "";
		if (startsWithAt(text, pos, "self.")) {
			prefix = "self.";
			pos += 5;
		} else if (startsWithAt(text, pos, "MAIN:")) {
			prefix = "MAIN:";
			pos += 5;
		} else if (startsWithAt(text, pos, "BASE:")) {
			prefix = "BASE:";
			pos += 5;
		}

		if (pos >= textLen || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) return null;
		int rootStart = pos;
		pos++;
		while (pos < textLen && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) pos++;

		StringBuilder chain = new StringBuilder(prefix).append(text, rootStart, pos);
		while (pos < textLen && pos <= targetSegmentStart) {
			while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= textLen || text.charAt(pos) != '.') return null;
			pos++;
			while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= textLen) return null;

			if (pos == targetSegmentStart) {
				chain.append('.').append(targetKey);
				return chain.toString();
			}

			String segment = parseIntermediateChainSegment(text, pos);
			if (segment == null) return null;
			chain.append('.').append(segment);
			pos = skipIntermediateChainSegment(text, pos);
			if (pos < 0) return null;
		}
		return null;
	}

	private static @Nullable String parseIntermediateChainSegment(@NotNull String text, int segmentStart) {
		int textLen = text.length();
		char ch = text.charAt(segmentStart);
		if (ch == '[') {
			int close = Parser3ChainUtils.findMatchingBracket(text, segmentStart, textLen, '[');
			if (close < 0) return null;
			String literal = Parser3ChainUtils.tryExtractLiteralBracketKey(text.substring(segmentStart, close + 1));
			return literal != null ? text.substring(segmentStart, close + 1) : "*";
		}
		if (ch == '(' || ch == '{') {
			int close = Parser3ChainUtils.findMatchingBracket(text, segmentStart, textLen, ch);
			return close >= 0 ? "*" : null;
		}
		if (!Parser3IdentifierUtils.isIdentifierStart(ch)) return null;
		int pos = segmentStart + 1;
		while (pos < textLen && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) pos++;
		return text.substring(segmentStart, pos);
	}

	private static int skipIntermediateChainSegment(@NotNull String text, int segmentStart) {
		int textLen = text.length();
		char ch = text.charAt(segmentStart);
		if (ch == '[' || ch == '(' || ch == '{') {
			int close = Parser3ChainUtils.findMatchingBracket(text, segmentStart, textLen, ch);
			return close >= 0 ? close + 1 : -1;
		}
		if (!Parser3IdentifierUtils.isIdentifierStart(ch)) return -1;
		int pos = segmentStart + 1;
		while (pos < textLen && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) pos++;
		return pos;
	}

	private static boolean startsWithAt(@NotNull String text, int offset, @NotNull String prefix) {
		return offset >= 0 && offset + prefix.length() <= text.length()
				&& text.regionMatches(offset, prefix, 0, prefix.length());
	}

	private static final class BracketHashChainInfo {
		final @NotNull String fullChain;
		final @NotNull String clickedName;

		BracketHashChainInfo(@NotNull String fullChain, @NotNull String clickedName) {
			this.fullChain = fullChain;
			this.clickedName = clickedName;
		}
	}

	private boolean isHashKeyAssignmentDefinition(@NotNull PsiElement clickedElement) {
		PsiElement next = clickedElement.getNextSibling();
		while (next != null && next.getText() != null && next.getText().trim().isEmpty()) {
			next = next.getNextSibling();
		}
		return next != null
				&& next.getNode() != null
				&& next.getNode().getElementType() == Parser3TokenTypes.LBRACKET;
	}

	private static boolean isFullHashChainAssignmentAt(
			@NotNull String text,
			int rootOffset,
			@NotNull String fullChain
	) {
		return fullHashChainAssignmentOpenerAt(text, rootOffset, fullChain) != null;
	}

	private static boolean isFullHashBracketChainAssignmentAt(
			@NotNull String text,
			int rootOffset,
			@NotNull String fullChain
	) {
		Character opener = fullHashChainAssignmentOpenerAt(text, rootOffset, fullChain);
		return opener != null && opener == '[';
	}

	private static @Nullable Character fullHashChainAssignmentOpenerAt(
			@NotNull String text,
			int rootOffset,
			@NotNull String fullChain
	) {
		String pattern = "$" + fullChain;
		if (rootOffset < 0 || rootOffset + pattern.length() > text.length()) return null;
		if (!text.regionMatches(rootOffset, pattern, 0, pattern.length())) return null;
		int pos = rootOffset + pattern.length();
		while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
			pos++;
		}
		if (pos >= text.length()) return null;
		char nextChar = text.charAt(pos);
		if (nextChar == '[' || nextChar == '(' || nextChar == '{') {
			return nextChar;
		}
		while (pos < text.length() && text.charAt(pos) == '.') {
			pos++;
			if (pos >= text.length() || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) {
				return null;
			}
			pos++;
			while (pos < text.length() && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) {
				pos++;
			}
			while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
				pos++;
			}
			if (pos < text.length()) {
				nextChar = text.charAt(pos);
				if (nextChar == '[' || nextChar == '(' || nextChar == '{') {
					return nextChar;
				}
			}
		}
		return null;
	}

	private static @NotNull List<VirtualFile> preferFile(
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull VirtualFile preferredFile
	) {
		if (visibleFiles.isEmpty() || preferredFile.equals(visibleFiles.get(0)) || !visibleFiles.contains(preferredFile)) {
			return visibleFiles;
		}
		ArrayList<VirtualFile> result = new ArrayList<>(visibleFiles.size());
		result.add(preferredFile);
		for (VirtualFile file : visibleFiles) {
			if (!file.equals(preferredFile)) result.add(file);
		}
		return result;
	}

	private boolean isSameClickedTarget(
			@NotNull PsiElement target,
			@NotNull PsiFile currentPsiFile,
			int clickedOffset
	) {
		PsiFile targetFile = target.getContainingFile();
		if (targetFile == null || targetFile.getVirtualFile() == null
				|| currentPsiFile.getVirtualFile() == null
				|| !targetFile.getVirtualFile().equals(currentPsiFile.getVirtualFile())) {
			return false;
		}
		int start = target.getTextOffset();
		int end = start + target.getTextLength();
		return start <= clickedOffset && clickedOffset < end;
	}

	private static @NotNull String extractRootVarKey(@NotNull String fullChain) {
		return P3VariableAccessExpression.parse(fullChain).root;
	}

	private @Nullable P3ResolveResult resolveChainAtOffset(
			@NotNull Project project,
			@NotNull P3VariableIndex varIndex,
			@NotNull String fullChain,
			@NotNull VirtualFile currentVFile,
			int lookupOffset
	) {
		P3ScopeContext scopeContext = new P3ScopeContext(project, currentVFile, lookupOffset);
		List<VirtualFile> visibleFiles = preferFile(scopeContext.getVariableSearchFiles(), currentVFile);
		return varIndex.resolveChainResult(
				fullChain,
				new P3ResolverContext(
						project,
						currentVFile,
						lookupOffset,
						visibleFiles,
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
	}

	private static @Nullable P3ResolvedSegment findResolvedSegmentByLookupName(
			@Nullable P3ResolveResult result,
			@NotNull String lookupName
	) {
		if (result == null) return null;
		for (int i = result.resolvedSegments.size() - 1; i >= 0; i--) {
			P3ResolvedSegment segment = result.resolvedSegments.get(i);
			if (!lookupName.equals(segment.lookupName)) {
				continue;
			}
			if (segment.hashEntry != null && "__deleted__".equals(segment.hashEntry.className)) {
				continue;
			}
			return segment;
		}
		return null;
	}

	private @Nullable PsiElement findHashEntryTargetElement(
			@NotNull Project project,
			@Nullable VirtualFile preferredFile,
			int offset
	) {
		if (preferredFile == null) {
			return null;
		}
		PsiManager psiManager = PsiManager.getInstance(project);
		PsiFile candidatePsiFile = psiManager.findFile(preferredFile);
		if (candidatePsiFile == null || offset < 0 || offset >= candidatePsiFile.getTextLength()) {
			return null;
		}
		return candidatePsiFile.findElementAt(offset);
	}

	/**
	 * Получает список видимых файлов в зависимости от настройки проекта.
	 */
	private @NotNull List<VirtualFile> getVisibleFiles(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return new P3ScopeContext(project, currentFile, cursorOffset).getMethodSearchFiles();
	}

	/**
	 * Получает список видимых файлов для поиска классов.
	 * Если @autouse виден из текущего файла — все классы видны.
	 */
	private @NotNull List<VirtualFile> getVisibleFilesForClasses(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return new P3ScopeContext(project, currentFile, cursorOffset).getClassSearchFiles();
	}

	/**
	 * Получает список видимых файлов для конкретного класса.
	 */
	private @NotNull List<VirtualFile> getVisibleFilesForClass(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull String className
	) {
		return new P3ScopeContext(project, currentFile, cursorOffset).getClassSearchFilesForClass(className);
	}

	/**
	 * Получает список файлов для поиска ИСПОЛЬЗОВАНИЙ класса (обратная видимость).
	 *
	 * При клике на @CLASS Logger нужно найти все файлы, которые ВИДЯТ Logger.p:
	 * 1. Файлы с @autouse — видят ВСЕ классы проекта
	 * 2. Файлы без @autouse — видят классы только через @USE или CLASS_PATH
	 *
	 * @param project проект
	 * @param currentFile файл с объявлением класса
	 * @return список файлов, из которых виден класс
	 */
	private @NotNull List<VirtualFile> getVisibleFilesForClassDeclaration(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull String className
	) {
		return P3ScopeContext.getReverseClassNavigationFiles(project, currentFile, className);
	}

	/**
	 * Создаёт navigation targets для методов
	 */
	private PsiElement @Nullable [] createMethodTargetsFromResolvedElements(
			@NotNull Project project,
			@NotNull List<P3ResolvedElement> elements,
			@NotNull String methodName
	) {
		List<PsiElement> targets = new ArrayList<>();
		PsiManager psiManager = PsiManager.getInstance(project);
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);

		for (P3ResolvedElement element : elements) {
			if (!element.hasNavigationTarget || element.navigationFile == null) {
				continue;
			}
			PsiFile psiFile = psiManager.findFile(element.navigationFile);
			if (psiFile == null) {
				continue;
			}
			PsiElement target = psiFile.findElementAt(element.navigationOffset);
			if (target == null) {
				continue;
			}
			P3MethodDeclaration declaration = findMethodDeclarationByResolvedElement(
					methodIndex,
					element.navigationFile,
					element.navigationOffset,
					methodName
			);
			if (declaration != null) {
				targets.add(new P3NavigationTargets.MethodTarget(target, declaration, methodName));
			} else {
				targets.add(P3NavigationTargets.createVariableTarget(
						target,
						element.navigationFile,
						element.navigationOffset
				));
			}
		}

		return targets.isEmpty() ? null : targets.toArray(new PsiElement[0]);
	}

	private @Nullable P3MethodDeclaration findMethodDeclarationByResolvedElement(
			@NotNull P3MethodIndex methodIndex,
			@NotNull VirtualFile file,
			int offset,
			@NotNull String methodName
	) {
		for (P3MethodDeclaration declaration : methodIndex.findInFile(file)) {
			if (methodName.equals(declaration.getName()) && declaration.getOffset() == offset) {
				return declaration;
			}
		}
		return null;
	}

	private PsiElement @Nullable [] createMethodTargets(
			@NotNull Project project,
			@NotNull List<P3MethodDeclaration> declarations,
			@NotNull String methodName
	) {
		List<PsiElement> targets = new ArrayList<>();
		PsiManager psiManager = PsiManager.getInstance(project);

		for (P3MethodDeclaration decl : declarations) {
			PsiFile declFile = psiManager.findFile(decl.getFile());

			if (declFile != null) {
				PsiElement target = declFile.findElementAt(decl.getOffset());

				if (target != null) {
					targets.add(new P3NavigationTargets.MethodTarget(target, decl, methodName));
				}
			}
		}

		if (targets.isEmpty()) {
			return null;
		}

		return targets.toArray(new PsiElement[0]);
	}

	/**
	 * Создаёт navigation target для класса
	 */
	private PsiElement @Nullable [] navigateToClass(
			@NotNull Project project,
			@NotNull P3ClassDeclaration classDecl
	) {
		PsiManager psiManager = PsiManager.getInstance(project);
		PsiFile classFile = psiManager.findFile(classDecl.getFile());

		if (classFile == null) {
			return null;
		}

		// Если есть PSI element для @CLASS - используем его offset
		// Иначе используем startOffset класса
		int targetOffset = classDecl.getStartOffset();
		PsiElement target = classFile.findElementAt(targetOffset);

		if (target != null) {
			return new PsiElement[]{new P3NavigationTargets.ClassTarget(target, classDecl)};
		}

		// Fallback - возвращаем весь файл
		return new PsiElement[]{classFile};
	}
}
