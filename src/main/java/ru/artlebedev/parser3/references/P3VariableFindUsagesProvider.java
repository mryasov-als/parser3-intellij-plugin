package ru.artlebedev.parser3.references;

import com.intellij.lang.findUsages.FindUsagesProvider;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3PsiExtractor;

/**
 * Имена переменных и методов Parser3 для интерфейса Find Usages.
 */
public final class P3VariableFindUsagesProvider implements FindUsagesProvider {

	@Override
	public boolean canFindUsagesFor(@NotNull PsiElement element) {
		return P3PsiExtractor.parseVariableRoot(element) != null
				|| resolveMethod(element) != null;
	}

	@Override
	public @NotNull String getHelpId(@NotNull PsiElement element) {
		return "find.variable.usages";
	}

	@Override
	public @NotNull String getType(@NotNull PsiElement element) {
		return P3PsiExtractor.parseVariableRoot(element) != null
				? "переменная Parser3"
				: "метод Parser3";
	}

	@Override
	public @NotNull String getDescriptiveName(@NotNull PsiElement element) {
		P3PsiExtractor.VariableRootInfo root =
				P3PsiExtractor.parseVariableRoot(element);
		if (root != null) {
			return root.getVarKey();
		}
		P3MethodDeclaration method = resolveMethod(element);
		if (method == null) {
			return element.getText();
		}
		return method.isGetter()
				? "GET_" + method.getName()
				: method.getName();
	}

	@Override
	public @NotNull String getNodeText(
			@NotNull PsiElement element,
			boolean useFullName
	) {
		return getDescriptiveName(element);
	}

	private static P3MethodDeclaration resolveMethod(
			@NotNull PsiElement element
	) {
		return P3MethodUsageService.getInstance(element.getProject())
				.resolveDeclaration(element);
	}
}
