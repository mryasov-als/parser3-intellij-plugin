package ru.artlebedev.parser3.references;

import com.intellij.find.findUsages.PsiElement2UsageTargetAdapter;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.usages.UsageTarget;
import com.intellij.usages.UsageTargetProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.utils.Parser3PsiUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Передаёт переменную, hash-ключ, параметр или объявление метода под кареткой
 * в реальный Alt+F7 action-path.
 */
public final class P3VariableUsageTargetProvider implements UsageTargetProvider {

	@Override
	public UsageTarget @Nullable [] getTargets(
			@NotNull Editor editor,
			@NotNull PsiFile file
	) {
		if (!Parser3PsiUtils.isParser3File(file)) {
			return null;
		}
		List<PsiElement> methodTargets = findMethodTargetsAtCaret(
				file,
				editor.getCaretModel().getOffset()
		);
		if (!methodTargets.isEmpty()) {
			UsageTarget[] result = new UsageTarget[methodTargets.size()];
			for (int i = 0; i < methodTargets.size(); i++) {
				result[i] = new PsiElement2UsageTargetAdapter(
						methodTargets.get(i),
						false
				);
			}
			return result;
		}
		PsiElement target = findTargetAtCaret(
				file,
				editor.getCaretModel().getOffset()
		);
		return target != null
				? new UsageTarget[]{
						new PsiElement2UsageTargetAdapter(target, false)
				}
				: null;
	}

	private static @Nullable PsiElement findTargetAtCaret(
			@NotNull PsiFile file,
			int caretOffset
	) {
		int textLength = file.getTextLength();
		if (caretOffset >= 0 && caretOffset < textLength) {
			PsiElement target = findTargetAtOffset(file, caretOffset);
			if (target != null) {
				return target;
			}
		}
		if (caretOffset > 0 && caretOffset - 1 < textLength) {
			PsiElement target = findTargetAtOffset(file, caretOffset - 1);
			if (target != null) {
				return target;
			}
		}
		return null;
	}

	private static @Nullable PsiElement findTargetAtOffset(
			@NotNull PsiFile file,
			int offset
	) {
		PsiElement element = file.findElementAt(offset);
		if (isVariableRoot(element)) {
			return element;
		}
		if (file.getVirtualFile() == null) {
			return null;
		}
		P3VariableUsageService.DeclarationTarget declarationTarget =
				P3VariableUsageService.getInstance(file.getProject())
						.resolveDeclarationTarget(file.getVirtualFile(), offset);
		if (declarationTarget != null) {
			return file.findElementAt(declarationTarget.getStartOffset());
		}
		return null;
	}

	private static boolean isVariableRoot(@Nullable PsiElement element) {
		return element != null
				&& P3PsiExtractor.parseVariableRoot(element) != null;
	}

	private static @NotNull List<PsiElement> findMethodTargetsAtCaret(
			@NotNull PsiFile file,
			int caretOffset
	) {
		List<P3MethodDeclaration> declarations =
				resolveMethodDeclarationsAt(file, caretOffset);
		if (declarations.isEmpty() && caretOffset > 0) {
			declarations = resolveMethodDeclarationsAt(file, caretOffset - 1);
		}
		if (declarations.isEmpty()) {
			return List.of();
		}

		PsiManager psiManager = PsiManager.getInstance(file.getProject());
		List<PsiElement> result = new ArrayList<>(declarations.size());
		Set<String> seen = new LinkedHashSet<>();
		for (P3MethodDeclaration declaration : declarations) {
			String identity = declaration.getFile().getPath()
					+ ":"
					+ declaration.getOffset();
			if (!seen.add(identity)) {
				continue;
			}
			PsiFile declarationFile =
					psiManager.findFile(declaration.getFile());
			PsiElement target = declarationFile != null
					? declarationFile.findElementAt(declaration.getOffset())
					: null;
			if (target != null) {
				result.add(target);
			}
		}
		return result;
	}

	private static @NotNull List<P3MethodDeclaration> resolveMethodDeclarationsAt(
			@NotNull PsiFile file,
			int offset
	) {
		return P3MethodUsageService.getInstance(file.getProject())
				.resolveDeclarationsAt(file, offset);
	}
}
