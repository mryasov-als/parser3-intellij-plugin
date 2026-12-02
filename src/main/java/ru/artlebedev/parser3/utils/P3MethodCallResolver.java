package ru.artlebedev.parser3.utils;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3MethodCallFileIndex;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Общий resolver объявлений методов для вызовов Parser3.
 */
public final class P3MethodCallResolver {

	private P3MethodCallResolver() {
	}

	public static boolean hasKnownBuiltinReceiver(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull P3MethodCallFileIndex.MethodCallInfo callInfo
	) {
		if (callInfo.callType != P3MethodCallFileIndex.CallType.OBJECT
				|| callInfo.receiverVarKey == null
				|| P3VariableAccessExpression.parse(callInfo.receiverVarKey).isNested()) return false;
		P3ResolveResult receiver = P3VariableIndex.getInstance(project).resolveChainResult(
				callInfo.receiverVarKey,
				new P3ResolverContext(project, currentFile, callInfo.offset, List.of(currentFile),
						P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false)
						.withClassOnly(true));
		return receiver != null && Parser3BuiltinMethods.isBuiltinClass(receiver.currentShape.className);
	}

	public static @NotNull List<P3MethodDeclaration> resolveDeclarations(
			@NotNull P3PsiExtractor.MethodCallInfo callInfo,
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull List<VirtualFile> methodSearchFiles,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		if (!callInfo.isValid() || callInfo.getMethodName() == null || callInfo.getMethodName().isEmpty()) {
			return Collections.emptyList();
		}

		if (callInfo.isObjectMethodCall()) {
			return resolveObjectMethodDeclarations(
					project,
					currentFile,
					offset,
					callInfo.getVariableName(),
					callInfo.getMethodName()
			);
		}

		if (callInfo.isClassMethod() && callInfo.getClassName() != null) {
			return resolveClassMethodDeclarations(
					project,
					callInfo.getClassName(),
					callInfo.getMethodName(),
					classSearchFiles
			);
		}

		if (callInfo.isBaseCall()) {
			return resolveBaseMethodDeclarations(
					project,
					currentFile,
					offset,
					callInfo.getMethodName(),
					classSearchFiles
			);
		}

		if (callInfo.isSelfCall()) {
			return resolveSelfMethodDeclarations(
					project,
					currentFile,
					offset,
					callInfo.getMethodName(),
					methodSearchFiles,
					classSearchFiles
			);
		}

		if (callInfo.isMainCall()) {
			return resolveMainMethodDeclarations(project, callInfo.getMethodName(), methodSearchFiles);
		}

		return resolveSimpleMethodDeclarations(
				project,
				currentFile,
				offset,
				callInfo.getMethodName(),
				methodSearchFiles,
				classSearchFiles
		);
	}

	public static @NotNull List<P3MethodDeclaration> resolveObjectMethodDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull String variableName,
			@NotNull String methodName
	) {
		P3ScopeContext scopeContext =
				new P3ScopeContext(project, currentFile, offset);
		return resolveObjectMethodDeclarations(
				project,
				currentFile,
				offset,
				variableName,
				methodName,
				scopeContext
		);
	}

	/**
	 * Резолвит индексный вызов через те же ветки, что и PSI-навигация.
	 */
	public static @NotNull List<P3MethodDeclaration> resolveIndexedDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull String methodName,
			@NotNull P3MethodCallFileIndex.MethodCallInfo callInfo,
			@NotNull P3ScopeContext scopeContext
	) {
		return switch (callInfo.callType) {
			case OBJECT -> callInfo.receiverVarKey != null
					? resolveObjectMethodDeclarations(
							project,
							currentFile,
							callInfo.offset,
							callInfo.receiverVarKey,
							methodName,
							scopeContext
					)
					: Collections.emptyList();
			case CLASS_STATIC, CLASS_CONSTRUCTOR ->
					callInfo.targetClassName != null
							? resolveClassMethodDeclarations(
									project,
									callInfo.targetClassName,
									methodName,
									scopeContext.getClassSearchFilesForClass(
											callInfo.targetClassName
									)
							)
							: Collections.emptyList();
			case BASE -> resolveBaseMethodDeclarations(
					project,
					currentFile,
					callInfo.offset,
					methodName,
					scopeContext.getClassSearchFiles()
			);
			case SELF -> resolveSelfMethodDeclarations(
					project,
					currentFile,
					callInfo.offset,
					methodName,
					scopeContext.getMethodSearchFiles(),
					scopeContext.getClassSearchFiles()
			);
			case MAIN -> resolveMainMethodDeclarations(
					project,
					methodName,
					scopeContext.getMethodSearchFiles()
			);
			case SIMPLE -> resolveSimpleMethodDeclarations(
					project,
					currentFile,
					callInfo.offset,
					methodName,
					scopeContext.getMethodSearchFiles(),
					scopeContext.getClassSearchFiles()
			);
		};
	}

	/**
	 * Возвращает декларацию, которая реально выигрывает для вызова.
	 * Polyvariant-список остаётся доступен навигации отдельно.
	 */
	public static @Nullable P3MethodDeclaration resolveEffectiveIndexedDeclaration(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull String methodName,
			@NotNull P3MethodCallFileIndex.MethodCallInfo callInfo,
			@NotNull P3ScopeContext scopeContext
	) {
		List<P3MethodDeclaration> declarations = resolveIndexedDeclarations(
				project,
				currentFile,
				methodName,
				callInfo,
				scopeContext);
		if (declarations.isEmpty()) return null;
		if (declarations.size() == 1 || declarations.get(0).getOwnerClass() != null) {
			return declarations.get(0);
		}
		return resolveEffectiveMainDeclaration(currentFile, declarations, scopeContext);
	}

	private static @NotNull P3MethodDeclaration resolveEffectiveMainDeclaration(
			@NotNull VirtualFile currentFile,
			@NotNull List<P3MethodDeclaration> declarations,
			@NotNull P3ScopeContext scopeContext
	) {
		Map<VirtualFile, P3MethodDeclaration> latestByFile = new HashMap<>();
		for (P3MethodDeclaration declaration : declarations) {
			P3MethodDeclaration previous = latestByFile.get(declaration.getFile());
			if (previous == null || declaration.getOffset() > previous.getOffset()) {
				latestByFile.put(declaration.getFile(), declaration);
			}
		}

		P3MethodDeclaration currentFileDeclaration = latestByFile.get(currentFile);
		if (currentFileDeclaration != null) return currentFileDeclaration;

		List<VirtualFile> positionallyVisibleFiles = scopeContext.getPositionallyVisibleFiles();
		for (int i = positionallyVisibleFiles.size() - 1; i >= 0; i--) {
			P3MethodDeclaration declaration = latestByFile.get(positionallyVisibleFiles.get(i));
			if (declaration != null) return declaration;
		}

		if (scopeContext.isAllMethodsMode()) {
			for (VirtualFile file : scopeContext.getMethodSearchFiles()) {
				P3MethodDeclaration declaration = latestByFile.get(file);
				if (declaration != null) return declaration;
			}
		}

		return declarations.get(0);
	}

	private static @NotNull List<P3MethodDeclaration> resolveObjectMethodDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull String variableName,
			@NotNull String methodName,
			@NotNull P3ScopeContext scopeContext
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		P3ResolveResult resolvedCall =
				variableIndex.withSharedResolveCache(() -> {
					variableIndex.cacheScopeContextForRequest(scopeContext);
					return variableIndex.resolveChainResult(
							variableName + "." + methodName,
							new P3ResolverContext(
									project,
									currentFile,
									offset,
									scopeContext.getVariableSearchFiles(),
									P3ResolverContext.Mode.NAVIGATION,
									P3ResolverContext.LookupMode.CALL
							)
					);
				});
		P3ResolvedSegment resolvedSegment =
				resolvedCall != null && !resolvedCall.resolvedSegments.isEmpty()
						? resolvedCall.resolvedSegments.get(
								resolvedCall.resolvedSegments.size() - 1
						)
						: null;
		if (resolvedSegment == null
				|| (resolvedSegment.kind != P3ResolvedElement.Kind.METHOD
				&& resolvedSegment.kind != P3ResolvedElement.Kind.GETTER)
				|| !resolvedSegment.hasNavigationTarget
				|| resolvedSegment.navigationFile == null) {
			return Collections.emptyList();
		}

		for (P3MethodDeclaration declaration :
				P3MethodIndex.getInstance(project)
						.findInFile(resolvedSegment.navigationFile)) {
			if (methodName.equals(declaration.getName())
					&& declaration.getOffset()
							== resolvedSegment.navigationOffset) {
				return List.of(declaration);
			}
		}
		return Collections.emptyList();
	}

	public static @NotNull List<P3MethodDeclaration> resolveBaseMethodDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull String methodName,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		P3ClassDeclaration currentClass = P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, offset);
		if (currentClass == null || currentClass.isMainClass()) {
			return Collections.emptyList();
		}

		String baseClassName = currentClass.getBaseClassName();
		if (baseClassName == null || baseClassName.isEmpty()) {
			return Collections.emptyList();
		}

		return resolveClassMethodDeclarations(project, baseClassName, methodName, classSearchFiles);
	}

	private static @NotNull List<P3MethodDeclaration> resolveSelfMethodDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull String methodName,
			@NotNull List<VirtualFile> methodSearchFiles,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		P3ClassDeclaration currentClass = P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, offset);
		if (currentClass == null || currentClass.isMainClass()) {
			return resolveMainMethodDeclarations(project, methodName, methodSearchFiles);
		}

		return resolveClassMethodDeclarations(project, currentClass.getName(), methodName, classSearchFiles);
	}

	private static @NotNull List<P3MethodDeclaration> resolveSimpleMethodDeclarations(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull String methodName,
			@NotNull List<VirtualFile> methodSearchFiles,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		P3ClassDeclaration currentClass = P3ClassIndex.getInstance(project).findClassAtOffset(currentFile, offset);
		if (currentClass != null && !currentClass.isMainClass()) {
			List<P3MethodDeclaration> classMethods = resolveClassMethodDeclarations(
					project,
					currentClass.getName(),
					methodName,
					classSearchFiles
			);
			if (!classMethods.isEmpty()) {
				return classMethods;
			}
		}

		return resolveMainMethodDeclarations(project, methodName, methodSearchFiles);
	}

	private static @NotNull List<P3MethodDeclaration> resolveMainMethodDeclarations(
			@NotNull Project project,
			@NotNull String methodName,
			@NotNull List<VirtualFile> methodSearchFiles
	) {
		List<P3MethodDeclaration> result = new ArrayList<>();
		for (P3MethodDeclaration method : P3MethodIndex.getInstance(project).findInFiles(methodName, methodSearchFiles)) {
			if (method.getOwnerClass() == null) {
				result.add(method);
			}
		}
		Collections.reverse(result);
		return result;
	}

	private static @NotNull List<P3MethodDeclaration> resolveClassMethodDeclarations(
			@NotNull Project project,
			@NotNull String className,
			@NotNull String methodName,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		List<P3MethodDeclaration> result = new ArrayList<>();
		for (P3MethodDeclaration method : Parser3ClassUtils.getAllMethodsByClassName(className, classSearchFiles, project)) {
			if (methodName.equals(Parser3ClassUtils.getCleanMethodName(method))) {
				result.add(method);
			}
		}
		return result;
	}
}
