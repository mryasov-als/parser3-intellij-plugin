package ru.artlebedev.parser3.lang;

import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Parser3DocumentationProvider extends AbstractDocumentationProvider {




	private static final boolean DEBUG = false;
	private static final Key<Integer> P3DOC_HOVER_LOCAL_OFFSET_KEY = Key.create("P3DOC_HOVER_LOCAL_OFFSET");
	private static final ThreadLocal<Integer> P3DOC_HOVER_LOCAL_OFFSET = new ThreadLocal<>();
	private static final Pattern SYSTEM_PATTERN = Pattern.compile("\\^(?<name>[A-Za-z_][A-Za-z0-9_-]*)(?=\\(|\\[|\\{)");
	private static final Pattern CTOR_PATTERN = Pattern.compile("\\^([A-Za-z_][A-Za-z0-9_-]*)\\s*(::|:)\\s*(?<name>[A-Za-z_][A-Za-z0-9_-]*)");
	// Матчим каждое .name в цепочке отдельно (например ^data.menu.foreach — найдёт .menu и .foreach)
	// Lookbehind гарантирует что перед точкой есть идентификатор
	// n — имя метода после точки, var — NOT captured (для цепочек не нужен из этого паттерна)
	private static final Pattern DOT_CALL_PATTERN = Pattern.compile("(?<=[A-Za-z0-9_-])\\.([A-Za-z_][A-Za-z0-9_-]*)");
	// Паттерн для $class:field — доступ к свойствам встроенных классов
	private static final Pattern DOLLAR_PROP_PATTERN = Pattern.compile("\\$([A-Za-z_][A-Za-z0-9_]*)\\s*:\\s*([A-Za-z_][A-Za-z0-9_-]*)");
	// Паттерн для $obj.field — доступ к свойствам через объект
	private static final Pattern DOLLAR_DOT_PATTERN = Pattern.compile("\\$([A-Za-z_][A-Za-z0-9_]*)\\s*\\.\\s*([A-Za-z_][A-Za-z0-9_-]*)");

	@Override
	public @Nullable PsiElement getCustomDocumentationElement(
			@NotNull Editor editor,
			@NotNull PsiFile file,
			@Nullable PsiElement contextElement,
			int targetOffset
	) {
		if (contextElement == null) {
			return null;
		}
		try {
			CharSequence text = editor.getDocument().getCharsSequence();
			if (targetOffset < 0 || targetOffset > text.length()) {
				return contextElement;
			}
			int line = editor.getDocument().getLineNumber(targetOffset);
			int lineStart = editor.getDocument().getLineStartOffset(line);
			int lineEnd = editor.getDocument().getLineEndOffset(line);
			int localOffset = targetOffset - lineStart;
			String lineText = text.subSequence(lineStart, lineEnd).toString();
			boolean hotspot = isInDocHotspot(lineText, localOffset);
			if (hotspot) {
				contextElement.putUserData(P3DOC_HOVER_LOCAL_OFFSET_KEY, Integer.valueOf(localOffset));
			}
			return hotspot ? contextElement : null;
		} catch (Throwable t) {
			t.printStackTrace();
			return contextElement;
		}
	}

	private static boolean isInDocHotspot(@NotNull String lineText, int localOffset) {
		try {
			Matcher m = SYSTEM_PATTERN.matcher(lineText);
			while (m.find()) {
				int nameStart = m.start(1);
				int nameEnd = m.end(1);
				boolean afterBracket = hasBracketAfter(lineText, nameEnd);
				if (afterBracket && localOffset >= nameStart && localOffset <= nameEnd) {
					return true;
				}
			}

			Matcher ctorMatcher = CTOR_PATTERN.matcher(lineText);
			while (ctorMatcher.find()) {
				int classStart = ctorMatcher.start(1);
				int nameEnd = ctorMatcher.end(3);
				boolean afterBracket = hasBracketAfter(lineText, nameEnd);
				if (afterBracket && localOffset >= classStart && localOffset <= nameEnd) {
					return true;
				}
			}

			Matcher dotMatcher = DOT_CALL_PATTERN.matcher(lineText);
			while (dotMatcher.find()) {
				int nameStart = dotMatcher.start(1);
				int nameEnd = dotMatcher.end(1);
				boolean afterBracket = hasBracketAfter(lineText, nameEnd);
				if (afterBracket && localOffset >= nameStart && localOffset <= nameEnd) {
					return true;
				}
			}

			// $class:field — свойства встроенных классов (не требуют скобок)
			Matcher dollarPropMatcher = DOLLAR_PROP_PATTERN.matcher(lineText);
			while (dollarPropMatcher.find()) {
				String className = dollarPropMatcher.group(1);
				String fieldName = dollarPropMatcher.group(2);
				// Проверяем что это встроенный класс с таким свойством
				if (findBuiltinProperty(className, fieldName) != null) {
					int start = dollarPropMatcher.start(1);
					int end = dollarPropMatcher.end(2);
					if (localOffset >= start && localOffset <= end) {
						return true;
					}
				}
			}

			// $obj.field — свойства через объект (не требуют скобок)
			Matcher dollarDotMatcher = DOLLAR_DOT_PATTERN.matcher(lineText);
			while (dollarDotMatcher.find()) {
				int start = dollarDotMatcher.start(1);
				int end = dollarDotMatcher.end(2);
				if (localOffset >= start && localOffset <= end) {
					return true;
				}
			}

			return false;
		} catch (Throwable t) {
			t.printStackTrace();
			return true;
		}
	}

	/**
	 * Извлекает имя переменной непосредственно перед точкой.
	 * Для "^data.menu.foreach" и dotStart указывающим на точку перед foreach — вернёт "menu".
	 */
	private static @Nullable String extractVarBeforeDot(@NotNull String text, int dotPos) {
		// dotPos указывает на точку (lookbehind уже проверил что перед ней идентификатор)
		if (dotPos <= 0) return null;
		int end = dotPos; // точка
		int i = end - 1;
		while (i >= 0 && isIdentChar(text.charAt(i))) {
			i--;
		}
		if (i + 1 >= end) return null;
		return text.substring(i + 1, end);
	}

	/**
	 * Извлекает всю цепочку-получатель перед методом.
	 * Для "^data.rows.save[]" и точки перед save возвращает "data.rows",
	 * чтобы документация использовала тот же резолвер цепочки, что автодополнение и навигация.
	 */
	private static @Nullable String extractReceiverChainBeforeDot(@NotNull String text, int dotPos) {
		if (dotPos <= 0) return null;
		int end = dotPos;
		int i = end - 1;
		while (i >= 0) {
			char ch = text.charAt(i);
			if (isIdentChar(ch) || ch == '.') {
				i--;
				continue;
			}
			break;
		}
		int start = i + 1;
		if (i >= 0 && text.charAt(i) == '^') {
			start = i + 1;
		}
		if (start >= end) return null;
		String receiver = text.substring(start, end);
		if (receiver.startsWith(".") || receiver.endsWith(".") || receiver.contains("..")) {
			return extractVarBeforeDot(text, dotPos);
		}
		return receiver;
	}

	private static boolean isIdentChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '-';
	}

	private static boolean hasBracketAfter(@NotNull String lineText, int index) {
		int i = index;
		while (i < lineText.length()) {
			char ch = lineText.charAt(i);
			if (!Character.isWhitespace(ch)) {
				boolean result = ch == '(' || ch == '[' || ch == '{';
				return result;
			}
			i++;
		}
		return false;
	}

	@Override
	public @Nullable String generateDoc(@NotNull PsiElement element, @Nullable PsiElement originalElement) {

		PsiElement target = originalElement != null ? originalElement : element;
		Integer __p3docLocalOffset = null;
		if (target != null) {
			__p3docLocalOffset = target.getUserData(P3DOC_HOVER_LOCAL_OFFSET_KEY);
		}
		if (__p3docLocalOffset == null) {
			__p3docLocalOffset = P3DOC_HOVER_LOCAL_OFFSET.get();
			P3DOC_HOVER_LOCAL_OFFSET.remove();
		}
		CallSignature signature = (__p3docLocalOffset != null ? findCallSignature(target, __p3docLocalOffset.intValue()) : findCallSignature(target));

		// Документация для встроенных методов из локальных HTML файлов
		if (element instanceof Parser3DocPsiElement) {
			String file = ((Parser3DocPsiElement) element).getFileName();
			String html = Parser3DocHtmlLoader.loadLocalHtmlByFileName(file);
			return html;
		}

		// Документация для пользовательских методов
		if (element instanceof Parser3UserMethodDocPsiElement) {
			ru.artlebedev.parser3.model.P3MethodDeclaration decl =
					((Parser3UserMethodDocPsiElement) element).getDeclaration();
			String html = decl.generateDocHtml();
			return html;
		}

		// Документация для свойств встроенных классов ($class:field, $obj.field)
		if (signature != null && "property".equals(signature.type)) {
			CallSignature propertySignature = enrichBuiltinObjectPropertySignature(target, signature);
			Parser3BuiltinMethods.BuiltinCallable prop = findBuiltinProperty(propertySignature.className, propertySignature.name);
			if (prop != null) {
				String localHtml = Parser3DocHtmlLoader.loadLocalHtml(prop.url);
				if (localHtml != null) {
					return localHtml;
				}
				// Fallback: генерируем простую документацию
				StringBuilder sb = new StringBuilder();
				sb.append("<b>");
				if (".".equals(propertySignature.separator)
						&& propertySignature.variableName != null
						&& !propertySignature.variableName.isEmpty()) {
					sb.append("$").append(StringUtil.escapeXmlEntities(propertySignature.variableName))
							.append(".").append(StringUtil.escapeXmlEntities(prop.name));
				} else {
					sb.append("$").append(StringUtil.escapeXmlEntities(propertySignature.className))
							.append(":").append(StringUtil.escapeXmlEntities(prop.name));
				}
				sb.append("</b>");
				if (prop.description != null && !prop.description.isEmpty()) {
					sb.append("<br/>").append(StringUtil.escapeXmlEntities(prop.description));
				}
				if (prop.url != null && !prop.url.isEmpty()) {
					sb.append("<br/><br/><a href=\"")
							.append(StringUtil.escapeXmlEntities(prop.url))
							.append("\">Открыть документацию на parser.ru</a>");
				}
				return sb.toString();
			}
		}

		if (signature == null) {
			return null;
		}

		P3MethodDeclaration userMethod = findUserMethodBySignature(target, signature);
		if (userMethod != null) {
			return userMethod.generateDocHtml();
		}
		CallSignature builtinSignature = enrichBuiltinObjectSignature(target, signature);
		Parser3BuiltinMethods.BuiltinCallable callable = findBuiltinCallable(builtinSignature);
		if (callable == null) {
			// Не встроенный метод — пробуем найти пользовательский
			return null;
		}

		StringBuilder sb = new StringBuilder();


		String localHtml = Parser3DocHtmlLoader.loadLocalHtml(callable.url);
		if (localHtml != null) {
			return localHtml;
		}

		// доки не нашлись
		String suffix = callable.suffix != null ? callable.suffix : "";
		String title;
		if ("::".equals(builtinSignature.separator) || ":".equals(builtinSignature.separator)) {
			title = "^" + builtinSignature.className + builtinSignature.separator + callable.name + suffix;
		} else if (".".equals(builtinSignature.separator)) {
			title = "." + callable.name + suffix;
		} else {
			title = callable.name + suffix;
		}

		sb.append("<b>").append(StringUtil.escapeXmlEntities(title)).append("</b>");

		if (callable.description != null && !callable.description.isEmpty()) {
			sb.append("<br/>").append(StringUtil.escapeXmlEntities(callable.description));
		}

		if (callable.url != null && !callable.url.isEmpty()) {
			sb.append("<br/><br/><a href=\"")
					.append(StringUtil.escapeXmlEntities(callable.url))
					.append("\">")
					.append("Открыть документацию на parser.ru")
					.append("</a>");
		}

		return sb.toString();
	}

	public PsiElement getDocumentationElementForLink(
			@org.jetbrains.annotations.NotNull com.intellij.psi.PsiManager psiManager,
			@org.jetbrains.annotations.NotNull String link,
			com.intellij.psi.PsiElement context
	) {
		if (!link.startsWith("p3doc/")) return null;
		String file = link.substring("p3doc/".length());
		return new Parser3DocPsiElement(psiManager, file);
	}

	/**
	 * Возвращает элемент для показа документации в списке автокомплита (Ctrl+Q).
	 *
	 * Работает для:
	 * - Встроенных методов Parser3 (^if, ^for, ^hash::create и т.п.)
	 * - Пользовательских методов (P3UserMethodLookupObject)
	 * - Если LookupElement содержит Parser3DocLookupObject
	 */
	@Override
	public @Nullable PsiElement getDocumentationElementForLookupItem(
			@NotNull PsiManager psiManager,
			@NotNull Object object,
			@Nullable PsiElement element
	) {
		// Если это пользовательский метод — всегда показываем документацию
		// (хотя бы имя метода и параметры)
		if (object instanceof P3UserMethodLookupObject) {
			P3UserMethodLookupObject userMethod = (P3UserMethodLookupObject) object;
			if (userMethod.declaration != null) {
				return new Parser3UserMethodDocPsiElement(psiManager, userMethod.declaration);
			}
			return null;
		}

		// Если это наш специальный объект с документацией для встроенных методов/свойств
		if (object instanceof Parser3DocLookupObject) {
			Parser3DocLookupObject docObject = (Parser3DocLookupObject) object;
			if (docObject.url != null) {
				// Извлекаем имя файла из URL
				int slash = docObject.url.lastIndexOf('/');
				if (slash >= 0 && slash < docObject.url.length() - 1) {
					String fileName = docObject.url.substring(slash + 1);
					return new Parser3DocPsiElement(psiManager, fileName);
				}
			}
		}

		// Попробуем извлечь информацию из строки (для обычных LookupElement)
		if (object instanceof String) {
			String lookupString = (String) object;

			// Сначала проверяем встроенные методы
			Parser3BuiltinMethods.BuiltinCallable callable = findCallableByLookupString(lookupString);
			if (callable != null && callable.url != null) {
				int slash = callable.url.lastIndexOf('/');
				if (slash >= 0 && slash < callable.url.length() - 1) {
					String fileName = callable.url.substring(slash + 1);
					return new Parser3DocPsiElement(psiManager, fileName);
				}
			}

			// Пробуем найти пользовательский метод по строке формата ClassName:methodName или ClassName::methodName
			P3MethodDeclaration userDecl = findUserMethodByLookupString(psiManager.getProject(), lookupString);
			if (userDecl != null) {
				return new Parser3UserMethodDocPsiElement(psiManager, userDecl);
			}
		}

		return null;
	}

	/**
	 * Ищет пользовательский метод по строке формата ClassName:methodName или ClassName::methodName.
	 */
	private static @Nullable P3MethodDeclaration findUserMethodByLookupString(
			@NotNull com.intellij.openapi.project.Project project,
			@NotNull String lookupString
	) {
		// Убираем возможный ^ в начале
		if (lookupString.startsWith("^")) {
			lookupString = lookupString.substring(1);
		}

		String className;
		String methodName;

		// Формат: ClassName::methodName или ClassName:methodName
		if (lookupString.contains("::")) {
			String[] parts = lookupString.split("::", 2);
			if (parts.length != 2) return null;
			className = parts[0];
			methodName = parts[1];
		} else if (lookupString.contains(":")) {
			String[] parts = lookupString.split(":", 2);
			if (parts.length != 2) return null;
			className = parts[0];
			methodName = parts[1];
		} else {
			return null; // Не формат класс:метод
		}

		if (className.isEmpty() || methodName.isEmpty()) {
			return null;
		}

		// Ищем класс и метод через индекс
		ru.artlebedev.parser3.index.P3ClassIndex classIndex =
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(project);

		// Получаем все определения класса
		java.util.List<ru.artlebedev.parser3.model.P3ClassDeclaration> classDecls = classIndex.findByName(className);
		if (classDecls.isEmpty()) {
			return null;
		}

		// Ищем метод в определениях класса
		for (ru.artlebedev.parser3.model.P3ClassDeclaration classDecl : classDecls) {
			for (P3MethodDeclaration method : classDecl.getMethods()) {
				String cleanName = ru.artlebedev.parser3.utils.Parser3ClassUtils.getCleanMethodName(method);
				if (cleanName.equals(methodName)) {
					return method;
				}
			}
		}

		return null;
	}

	private static @NotNull List<com.intellij.openapi.vfs.VirtualFile> getVisibleFilesForMethods(
			@NotNull com.intellij.openapi.project.Project project,
			@NotNull com.intellij.openapi.vfs.VirtualFile currentFile,
			int cursorOffset
	) {
		return new P3ScopeContext(project, currentFile, cursorOffset).getMethodSearchFiles();
	}

	private static @Nullable P3MethodDeclaration findUserMethodBySignature(
			@NotNull PsiElement element,
			@NotNull CallSignature signature
	) {
		com.intellij.openapi.project.Project project = element.getProject();
		com.intellij.openapi.vfs.VirtualFile currentFile = element.getContainingFile().getVirtualFile();
		if (currentFile == null) {
			return null;
		}

		String methodName = signature.name;
		String className = signature.className;
		String separator = signature.separator;
		String variableName = signature.variableName;

		ru.artlebedev.parser3.index.P3ClassIndex classIndex =
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(project);

		// Определяем текущий класс (где находится курсор)
		ru.artlebedev.parser3.model.P3ClassDeclaration currentClass =
				classIndex.findClassAtOffset(currentFile, element.getTextOffset());
		String currentClassName = currentClass != null ? currentClass.getName() : null;

		// Обработка self.method
		if (".".equals(separator) && "self".equalsIgnoreCase(className)) {
			if (currentClassName != null && !"MAIN".equals(currentClassName)) {
				return findMethodInClassHierarchy(project, currentClassName, methodName, classIndex);
			}
			return findUserMethodInMainOrVisibleFiles(element, methodName);
		}

		// Обработка ^var.method[] — определяем тип переменной
		if (".".equals(separator) && "self".equalsIgnoreCase(variableName)) {
			if (currentClassName != null && !"MAIN".equals(currentClassName)) {
				return findMethodInClassHierarchy(project, currentClassName, methodName, classIndex);
			}
			return findUserMethodInMainOrVisibleFiles(element, methodName);
		}

		if (".".equals(separator) && variableName != null && !variableName.isEmpty()) {
			java.util.List<com.intellij.openapi.vfs.VirtualFile> visibleFiles =
					getVisibleFilesForMethods(project, currentFile, element.getTextOffset());

			P3MethodDeclaration method = findObjectMethodByResolvedCallResult(
					project,
					currentFile,
					element.getTextOffset(),
					visibleFiles,
					variableName,
					methodName
			);
			if (method != null) {
				return method;
			}

			// Для вызова вида ^var.method[] не повторяем fallback navigation в MAIN/current class:
			// если тип переменной не резолвится, пользовательский метод здесь не найден.
			return null;
		}

		// Обработка BASE:method
		if ("BASE".equals(className)) {
			if (currentClass != null && currentClass.getBaseClassName() != null) {
				return findMethodInClassHierarchy(project, currentClass.getBaseClassName(), methodName, classIndex);
			}
			return null;
		}

		// Если есть конкретное имя класса (User:method, User::method)
		if (className != null && !className.isEmpty()) {
			return findMethodInClassHierarchy(project, className, methodName, classIndex);
		}

		// Если нет класса (^methodName) — ищем в текущем классе, потом в MAIN
		// Сначала в текущем классе
		if (currentClassName != null && !"MAIN".equals(currentClassName)) {
			P3MethodDeclaration method = findMethodInClassHierarchy(project, currentClassName, methodName, classIndex);
			if (method != null) {
				return method;
			}
		}

		// Потом в MAIN и видимых файлах
		return findUserMethodInMainOrVisibleFiles(element, methodName);
	}

	private static @Nullable P3MethodDeclaration findObjectMethodByResolvedCallResult(
			@NotNull com.intellij.openapi.project.Project project,
			@NotNull com.intellij.openapi.vfs.VirtualFile currentFile,
			int offset,
			@NotNull List<com.intellij.openapi.vfs.VirtualFile> visibleFiles,
			@NotNull String variableName,
			@NotNull String methodName
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		P3ResolveResult result = variableIndex.resolveChainResult(
				variableName + "." + methodName,
				new P3ResolverContext(
						project,
						currentFile,
						offset,
						visibleFiles,
						P3ResolverContext.Mode.DOCUMENTATION,
						P3ResolverContext.LookupMode.CALL
				)
		);
		if (result == null || result.resolvedSegments.isEmpty()) {
			return null;
		}
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		return findMethodDeclarationFromResolvedSource(
				project,
				segment.kind,
				segment.navigationFile,
				segment.navigationOffset,
				methodName
		);
	}

	private static @Nullable P3MethodDeclaration findMethodDeclarationFromResolvedSource(
			@NotNull com.intellij.openapi.project.Project project,
			@NotNull P3ResolvedElement.Kind kind,
			@Nullable com.intellij.openapi.vfs.VirtualFile file,
			int offset,
			@NotNull String methodName
	) {
		if (kind != P3ResolvedElement.Kind.METHOD
				&& kind != P3ResolvedElement.Kind.GETTER) {
			return null;
		}
		if (file == null || offset < 0) {
			return null;
		}
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		for (P3MethodDeclaration method : methodIndex.findInFile(file)) {
			if (method.getOffset() == offset
					&& methodName.equals(method.getName())) {
				return method;
			}
		}
		return null;
	}

	/**
	 * Ищет метод в классе и его иерархии наследования (через @BASE).
	 */
	private static @Nullable P3MethodDeclaration findMethodInClassHierarchy(
			@NotNull com.intellij.openapi.project.Project project,
			@NotNull String className,
			@NotNull String methodName,
			@NotNull ru.artlebedev.parser3.index.P3ClassIndex classIndex
	) {
		java.util.Set<String> visited = new java.util.HashSet<>();
		String currentClassName = className;

		while (currentClassName != null && !visited.contains(currentClassName)) {
			visited.add(currentClassName);

			// Получаем все определения класса
			java.util.List<ru.artlebedev.parser3.model.P3ClassDeclaration> classDecls =
					classIndex.findByName(currentClassName);

			// Ищем метод в определениях класса
			for (ru.artlebedev.parser3.model.P3ClassDeclaration classDecl : classDecls) {
				for (P3MethodDeclaration method : classDecl.getMethods()) {
					String cleanName = ru.artlebedev.parser3.utils.Parser3ClassUtils.getCleanMethodName(method);
					if (cleanName.equals(methodName)) {
						return method;
					}
				}
			}

			// Переходим к базовому классу
			if (!classDecls.isEmpty()) {
				currentClassName = classDecls.get(0).getBaseClassName();
			} else {
				break;
			}
		}

		return null;
	}

	/**
	 * Ищет пользовательский метод в MAIN классе или видимых файлах.
	 */
	private static @Nullable P3MethodDeclaration findUserMethodInMainOrVisibleFiles(
			@NotNull PsiElement element,
			@NotNull String methodName
	) {
		com.intellij.openapi.project.Project project = element.getProject();
		com.intellij.openapi.vfs.VirtualFile currentFile = element.getContainingFile().getVirtualFile();

		if (currentFile == null) {
			return null;
		}

		com.intellij.util.indexing.FileBasedIndex index = com.intellij.util.indexing.FileBasedIndex.getInstance();

		// Сначала ищем в текущем файле (MAIN методы)
		java.util.Map<String, java.util.List<ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo>> fileData =
				index.getFileData(ru.artlebedev.parser3.index.P3MethodFileIndex.NAME, currentFile, project);

		java.util.List<ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo> infos = fileData.get(methodName);
		if (infos != null && !infos.isEmpty()) {
			// Предпочитаем методы из MAIN (ownerClass == null)
			for (ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo info : infos) {
				if (info.ownerClass == null) {
					return createMethodDeclaration(methodName, currentFile, info);
				}
			}
		}

		// Если не нашли в текущем файле, ищем в видимых файлах
		java.util.List<com.intellij.openapi.vfs.VirtualFile> visibleFiles =
				getVisibleFilesForMethods(project, currentFile, element.getTextOffset());

		for (com.intellij.openapi.vfs.VirtualFile file : visibleFiles) {
			if (file.equals(currentFile)) continue;

			java.util.Map<String, java.util.List<ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo>> data =
					index.getFileData(ru.artlebedev.parser3.index.P3MethodFileIndex.NAME, file, project);

			java.util.List<ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo> methodInfos = data.get(methodName);
			if (methodInfos != null) {
				for (ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo info : methodInfos) {
					if (info.ownerClass == null) {
						return createMethodDeclaration(methodName, file, info);
					}
				}
			}
		}

		return null;
	}

	/**
	 * Создаёт P3MethodDeclaration из MethodInfo.
	 */
	private static @NotNull P3MethodDeclaration createMethodDeclaration(
			@NotNull String methodName,
			@NotNull com.intellij.openapi.vfs.VirtualFile file,
			@NotNull ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo info
	) {
		// Конвертируем DocParam в P3MethodParameter
		java.util.List<ru.artlebedev.parser3.model.P3MethodParameter> docParams = new java.util.ArrayList<>();
		for (ru.artlebedev.parser3.index.P3MethodFileIndex.DocParam dp : info.docParams) {
			docParams.add(new ru.artlebedev.parser3.model.P3MethodParameter(
					dp.name, dp.type, dp.description, false));
		}

		ru.artlebedev.parser3.model.P3MethodParameter docResult = null;
		if (info.docResult != null) {
			docResult = new ru.artlebedev.parser3.model.P3MethodParameter(
					info.docResult.name,
					info.docResult.type,
					info.docResult.description,
					true);
		}

		return new P3MethodDeclaration(
				methodName,
				file,
				info.offset,
				null,
				info.parameterNames,
				info.docText,
				docParams,
				docResult,
				info.inferredResult,
				info.isGetter,
				info.callType
		);
	}

	/**
	 * Ищет свойство встроенного класса по имени класса и имени свойства.
	 */
	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findBuiltinProperty(
			@NotNull String className, @NotNull String fieldName) {
		List<Parser3BuiltinMethods.BuiltinCallable> props =
				Parser3BuiltinMethods.getPropertiesForClass(className);
		for (Parser3BuiltinMethods.BuiltinCallable prop : props) {
			if (fieldName.equals(prop.name)) {
				return prop;
			}
		}
		return null;
	}

	/**
	 * Ищет BuiltinCallable по строке из LookupElement.
	 * Поддерживает форматы: "hash::create", "file:list", "if", ".count" и т.п.
	 */
	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findCallableByLookupString(@NotNull String lookupString) {
		// Убираем возможный ^ в начале
		if (lookupString.startsWith("^")) {
			lookupString = lookupString.substring(1);
		}

		// Формат: ClassName::methodName (конструктор)
		if (lookupString.contains("::")) {
			String[] parts = lookupString.split("::", 2);
			if (parts.length == 2) {
				String className = parts[0];
				String methodName = parts[1];
				for (Parser3BuiltinMethods.CaretConstructor item : Parser3BuiltinMethods.getAllConstructorsMeta()) {
					if (className.equals(item.className) && methodName.equals(item.callable.name)) {
						return item.callable;
					}
				}
			}
		}
		// Формат: ClassName:methodName (статический метод)
		else if (lookupString.contains(":")) {
			String[] parts = lookupString.split(":", 2);
			if (parts.length == 2) {
				String className = parts[0];
				String methodName = parts[1];
				for (Parser3BuiltinMethods.CaretConstructor item : Parser3BuiltinMethods.getAllStaticMethodsMeta()) {
					if (className.equals(item.className) && methodName.equals(item.callable.name)) {
						return item.callable;
					}
				}
			}
		}
		// Формат: .methodName (метод объекта)
		else if (lookupString.startsWith(".")) {
			String methodName = lookupString.substring(1);
			for (Parser3BuiltinMethods.CaretConstructor item : Parser3BuiltinMethods.getAllMethodsMeta()) {
				if (methodName.equals(item.callable.name)) {
					return item.callable;
				}
			}
		}
		// Формат: methodName (системный метод)
		else {
			for (Parser3BuiltinMethods.CaretConstructor item : Parser3BuiltinMethods.getAllSystemMethodsMeta()) {
				if (lookupString.equals(item.callable.name)) {
					return item.callable;
				}
			}
		}

		return null;
	}


	@Override
	public @Nullable String generateHoverDoc(@NotNull PsiElement element, @Nullable PsiElement originalElement) {
		return generateDoc(element, originalElement);
	}


	private static @Nullable CallSignature findCallSignature(@NotNull PsiElement element, int localOffset) {
		// Получаем текст всей строки из файла, а не из элемента
		PsiFile psiFile = element.getContainingFile();
		if (psiFile == null) {
			return findCallSignature(element);
		}
		String fileText = psiFile.getText();
		if (fileText == null || fileText.isEmpty()) {
			return findCallSignature(element);
		}

		int elementOffset = element.getTextOffset();
		// Находим начало и конец строки
		int lineStart = elementOffset;
		while (lineStart > 0 && fileText.charAt(lineStart - 1) != '\n' && fileText.charAt(lineStart - 1) != '\r') {
			lineStart--;
		}
		int lineEnd = elementOffset;
		while (lineEnd < fileText.length() && fileText.charAt(lineEnd) != '\n' && fileText.charAt(lineEnd) != '\r') {
			lineEnd++;
		}

		String line = fileText.substring(lineStart, lineEnd);

		Matcher systemCtorMatcher = SYSTEM_PATTERN.matcher(line);
		while (systemCtorMatcher.find()) {
			String name = systemCtorMatcher.group(1);
			if (name == null) {
				continue;
			}
			int nameStart = systemCtorMatcher.start(1);
			int nameEnd = systemCtorMatcher.end(1);
			boolean afterBracket = hasBracketAfter(line, nameEnd);
			if (!afterBracket) {
				continue;
			}
			if (localOffset >= nameStart && localOffset < nameEnd) {
				return new CallSignature("", "", name, "system_method");
			}
		}

		// Добавляем обработку конструкторов и статических методов
		Matcher ctorMatcher = CTOR_PATTERN.matcher(line);
		while (ctorMatcher.find()) {
			String className = ctorMatcher.group(1);
			String separator = ctorMatcher.group(2);
			String name = ctorMatcher.group(3);
			if (className == null || name == null || separator == null) {
				continue;
			}
			int classStart = ctorMatcher.start(1);
			int nameEnd = ctorMatcher.end(3);
			boolean afterBracket = hasBracketAfter(line, nameEnd);
			if (!afterBracket) {
				continue;
			}
			if (localOffset >= classStart && localOffset <= nameEnd) {
				return new CallSignature(className, separator, name, "constructor_or_static");
			}
		}

		Matcher dotMatcher = DOT_CALL_PATTERN.matcher(line);
		while (dotMatcher.find()) {
			String name = dotMatcher.group(1);
			// Документация должна передавать в резолвер тот же полный получатель,
			// что автодополнение и навигация используют для цепочки доступа.
			String varName = extractReceiverChainBeforeDot(line, dotMatcher.start());
			if (name == null) {
				continue;
			}
			int nameStart = dotMatcher.start(1);
			int nameEnd = dotMatcher.end(1);
			boolean afterBracket = hasBracketAfter(line, nameEnd);
			if (!afterBracket) {
				continue;
			}
			if (localOffset >= nameStart && localOffset < nameEnd) {
				return new CallSignature("", ".", name, "method", varName);
			}
		}

		// $class:field — свойства встроенных классов
		Matcher dollarPropMatcher = DOLLAR_PROP_PATTERN.matcher(line);
		while (dollarPropMatcher.find()) {
			String className = dollarPropMatcher.group(1);
			String fieldName = dollarPropMatcher.group(2);
			if (findBuiltinProperty(className, fieldName) != null) {
				int start = dollarPropMatcher.start(1);
				int end = dollarPropMatcher.end(2);
				if (localOffset >= start && localOffset <= end) {
					return new CallSignature(className, ":", fieldName, "property");
				}
			}
		}

		// $obj.field — свойства встроенного объекта по фактическому типу переменной
		Matcher dollarDotMatcher = DOLLAR_DOT_PATTERN.matcher(line);
		while (dollarDotMatcher.find()) {
			String variableName = dollarDotMatcher.group(1);
			String fieldName = dollarDotMatcher.group(2);
			int start = dollarDotMatcher.start(1);
			int end = dollarDotMatcher.end(2);
			if (localOffset >= start && localOffset <= end) {
				return new CallSignature("", ".", fieldName, "property", variableName);
			}
		}

		return null;
	}

	private static @Nullable CallSignature findCallSignature(@NotNull PsiElement element) {
		PsiFile file = element.getContainingFile();
		if (file == null) {
			return null;
		}

		String text = file.getText();
		if (text == null || text.isEmpty()) {
			return null;
		}

		int offset = element.getTextOffset();
		if (offset < 0 || offset >= text.length()) {
			return null;
		}

		int lineStart = offset;
		while (lineStart > 0) {
			char c = text.charAt(lineStart - 1);
			if (c == '\n' || c == '\r') {
				break;
			}
			lineStart--;
		}

		int lineEnd = offset;
		int length = text.length();
		while (lineEnd < length) {
			char c = text.charAt(lineEnd);
			if (c == '\n' || c == '\r') {
				break;
			}
			lineEnd++;
		}

		if (lineStart >= lineEnd) {
			return null;
		}

		String line = text.substring(lineStart, lineEnd);
		int localOffset = offset - lineStart;


		// ^if, ^eval, ^return
		Matcher systemCtorMatcher = SYSTEM_PATTERN.matcher(line);
		while (systemCtorMatcher.find()) {
			int start = systemCtorMatcher.start();
			int end = systemCtorMatcher.end();
			if (false && (localOffset < start || localOffset > end)) {
				continue;
			}
			String name = systemCtorMatcher.group(1);
			if (name == null) {
				continue;
			}
			return new CallSignature("", "", name, "system_method");
		}
		// 1. Конструкторы и статические методы: ^hash::sql{}, ^file:list[] и т.п.
		Matcher ctorMatcher = CTOR_PATTERN.matcher(line);
		while (ctorMatcher.find()) {
			int start = ctorMatcher.start();
			int end = ctorMatcher.end();
			if (false && (localOffset < start || localOffset > end)) {
				continue;
			}
			String className = ctorMatcher.group(1);
			String separator = ctorMatcher.group(2);
			String name = ctorMatcher.group(3);
			if (className == null || name == null || separator == null) {
				continue;
			}
			return new CallSignature(className, separator, name, "constructor_or_static");
		}

		// 2. Методы с точкой: .count[], .foreach[], в том числе в цепочках ^data.xxx.count[]
		Matcher dotMatcher = DOT_CALL_PATTERN.matcher(line);
		String lastName = null;
		String lastVarName = null;
		while (dotMatcher.find()) {
			String name = dotMatcher.group(1);
			if (name == null) continue;
			int nameEnd = dotMatcher.end(1);
			// Без скобок после имени — это не вызов метода (например file.p)
			if (!hasBracketAfter(line, nameEnd)) continue;
			lastName = name;
			lastVarName = extractReceiverChainBeforeDot(line, dotMatcher.start());
		}
		if (lastName != null) {
			return new CallSignature("", ".", lastName, "method", lastVarName);
		}

		// $class:field — свойства встроенных классов
		Matcher dollarPropMatcher = DOLLAR_PROP_PATTERN.matcher(line);
		while (dollarPropMatcher.find()) {
			String className = dollarPropMatcher.group(1);
			String fieldName = dollarPropMatcher.group(2);
			if (findBuiltinProperty(className, fieldName) != null) {
				return new CallSignature(className, ":", fieldName, "property");
			}
		}

		// $obj.field — свойства встроенного объекта по фактическому типу переменной
		Matcher dollarDotMatcher = DOLLAR_DOT_PATTERN.matcher(line);
		while (dollarDotMatcher.find()) {
			String variableName = dollarDotMatcher.group(1);
			String fieldName = dollarDotMatcher.group(2);
			return new CallSignature("", ".", fieldName, "property", variableName);
		}

		return null;
	}

	/**
	 * Для ^var.method[] уточняет класс встроенного объекта по типу переменной.
	 */
	private static @NotNull CallSignature enrichBuiltinObjectSignature(
			@NotNull PsiElement element,
			@NotNull CallSignature signature
	) {
		if (!".".equals(signature.separator)
				|| signature.className != null && !signature.className.isEmpty()
				|| signature.variableName == null
				|| signature.variableName.isEmpty()) {
			return signature;
		}

		PsiFile file = element.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return signature;
		}

		String className = resolveBuiltinReceiverClassName(
				element,
				signature.variableName,
				P3ResolverContext.LookupMode.CALL
		);
		if (className == null || className.isEmpty() || !Parser3BuiltinMethods.isBuiltinClass(className)) {
			if (DEBUG) System.out.println("[Parser3DocumentationProvider] Не удалось уточнить тип для ^"
					+ signature.variableName + "." + signature.name + " → " + className);
			return signature;
		}

		if (DEBUG) System.out.println("[Parser3DocumentationProvider] Уточнён тип для ^"
				+ signature.variableName + "." + signature.name + " → " + className);
		return new CallSignature(className, signature.separator, signature.name, signature.type, signature.variableName);
	}

	/**
	 * Для $var.field уточняет класс встроенного объекта по типу переменной.
	 */
	private static @NotNull CallSignature enrichBuiltinObjectPropertySignature(
			@NotNull PsiElement element,
			@NotNull CallSignature signature
	) {
		if (!"property".equals(signature.type)
				|| !".".equals(signature.separator)
				|| signature.className != null && !signature.className.isEmpty()
				|| signature.variableName == null
				|| signature.variableName.isEmpty()) {
			return signature;
		}

		String className = resolveBuiltinReceiverClassName(
				element,
				signature.variableName,
				P3ResolverContext.LookupMode.READ
		);
		if (className == null || className.isEmpty() || !Parser3BuiltinMethods.isBuiltinClass(className)) {
			if (DEBUG) System.out.println("[Parser3DocumentationProvider] Не удалось уточнить тип для $"
					+ signature.variableName + "." + signature.name + " → " + className);
			return signature;
		}

		if (DEBUG) System.out.println("[Parser3DocumentationProvider] Уточнён тип для $"
				+ signature.variableName + "." + signature.name + " → " + className);
		return new CallSignature(className, signature.separator, signature.name, signature.type, signature.variableName);
	}

	private static @Nullable String resolveBuiltinReceiverClassName(
			@NotNull PsiElement element,
			@NotNull String variableName,
			@NotNull P3ResolverContext.LookupMode lookupMode
	) {
		PsiFile file = element.getContainingFile();
		if (file == null || file.getVirtualFile() == null) {
			return null;
		}

		com.intellij.openapi.vfs.VirtualFile currentFile = file.getVirtualFile();
		com.intellij.openapi.project.Project project = element.getProject();
		java.util.List<com.intellij.openapi.vfs.VirtualFile> visibleFiles =
				getVisibleFilesForMethods(project, currentFile, element.getTextOffset());
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		P3ResolveResult resolveResult = variableIndex.resolveChainResult(
				variableName,
				new P3ResolverContext(
						project,
						currentFile,
						element.getTextOffset(),
						visibleFiles,
						P3ResolverContext.Mode.DOCUMENTATION,
						lookupMode
				)
		);
		return resolveResult != null ? resolveResult.currentShape.className : null;
	}

	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findBuiltinCallable(@NotNull CallSignature signature) {
		List<Parser3BuiltinMethods.CaretConstructor> meta;

		if ("::".equals(signature.separator)) {
			meta = Parser3BuiltinMethods.getAllConstructorsMeta();
		} else if (":".equals(signature.separator)) {
			meta = Parser3BuiltinMethods.getAllStaticMethodsMeta();
		} else if (".".equals(signature.separator)) {
			meta = Parser3BuiltinMethods.getAllMethodsMeta();
		} else if ("system_method".equals(signature.type)) {
			meta = Parser3BuiltinMethods.getAllSystemMethodsMeta();
		} else {
			return null;
		}

		for (Parser3BuiltinMethods.CaretConstructor item : meta) {
			Parser3BuiltinMethods.BuiltinCallable callable = item.callable;
			if (!signature.name.equals(callable.name)) {
				continue;
			}
			// Для методов объектов без класса — возвращаем первый найденный
			if (".".equals(signature.separator) && (signature.className == null || signature.className.isEmpty())) {
				return callable;
			}
			// Точное совпадение класса
			if (signature.className.equals(item.className)) {
				return callable;
			}
		}

		return null;
	}

	private static final class CallSignature {

		private final @NotNull String className;
		private final @NotNull String separator;
		private final @NotNull String name;
		private final @NotNull String type;
		private final @Nullable String variableName;  // Имя переменной для ^var.method[]

		private CallSignature(@NotNull String className, @NotNull String separator, @NotNull String name, @NotNull String type) {
			this(className, separator, name, type, null);
		}

		private CallSignature(@NotNull String className, @NotNull String separator, @NotNull String name, @NotNull String type, @Nullable String variableName) {
			this.className = className;
			this.separator = separator;
			this.name = name;
			this.type = type;
			this.variableName = variableName;
		}
	}

	// === Методы для тестирования ===

	/**
	 * Результат парсинга сигнатуры вызова для тестов.
	 */
	public static final class SignatureInfo {
		public final String className;
		public final String separator;
		public final String methodName;
		public final String type;

		SignatureInfo(String className, String separator, String methodName, String type) {
			this.className = className;
			this.separator = separator;
			this.methodName = methodName;
			this.type = type;
		}
	}

	/**
	 * Парсит сигнатуру вызова из строки по указанному offset.
	 * Публичный метод для тестирования.
	 *
	 * @param lineText текст строки
	 * @param localOffset позиция курсора в строке
	 * @return информация о сигнатуре или null
	 */
	public static SignatureInfo parseSignatureFromLine(String lineText, int localOffset) {
		// Проверяем системные методы: ^if, ^eval, ^return
		Matcher systemMatcher = SYSTEM_PATTERN.matcher(lineText);
		while (systemMatcher.find()) {
			String name = systemMatcher.group(1);
			if (name == null) continue;
			int nameStart = systemMatcher.start(1);
			int nameEnd = systemMatcher.end(1);
			if (!hasBracketAfter(lineText, nameEnd)) continue;
			if (localOffset >= nameStart && localOffset <= nameEnd) {
				return new SignatureInfo("", "", name, "system_method");
			}
		}

		// Проверяем конструкторы и статические методы: ^hash::create, ^file:list
		Matcher ctorMatcher = CTOR_PATTERN.matcher(lineText);
		while (ctorMatcher.find()) {
			String className = ctorMatcher.group(1);
			String separator = ctorMatcher.group(2);
			String name = ctorMatcher.group(3);
			if (className == null || name == null || separator == null) continue;
			int classStart = ctorMatcher.start(1);
			int nameEnd = ctorMatcher.end(3);
			if (!hasBracketAfter(lineText, nameEnd)) continue;
			if (localOffset >= classStart && localOffset <= nameEnd) {
				return new SignatureInfo(className, separator, name, "constructor_or_static");
			}
		}

		// Проверяем методы объектов: .count[], .foreach[]
		Matcher dotMatcher = DOT_CALL_PATTERN.matcher(lineText);
		while (dotMatcher.find()) {
			String name = dotMatcher.group(1);
			if (name == null) continue;
			int nameStart = dotMatcher.start(1);
			int nameEnd = dotMatcher.end(1);
			if (!hasBracketAfter(lineText, nameEnd)) continue;
			if (localOffset >= nameStart && localOffset <= nameEnd) {
				return new SignatureInfo("", ".", name, "method");
			}
		}

		return null;
	}
}
