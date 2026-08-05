package ru.artlebedev.parser3.references;

import com.intellij.find.findUsages.FindUsagesHandler;
import com.intellij.find.findUsages.FindUsagesHandlerFactory;
import com.intellij.find.findUsages.FindUsagesOptions;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.LocalSearchScope;
import com.intellij.psi.search.SearchScope;
import com.intellij.usageView.UsageInfo;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.utils.Parser3PsiUtils;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * Подключает точный индексный поиск переменной к стандартному Find Usages IntelliJ.
 */
public final class P3VariableFindUsagesHandlerFactory extends FindUsagesHandlerFactory {

	@Override
	public boolean canFindUsages(@NotNull PsiElement element) {
		if (!Parser3PsiUtils.isParser3ContextElement(element)
				|| getVirtualFile(element) == null) {
			return false;
		}
		return P3PsiExtractor.parseVariableRoot(element) != null
				|| resolveDeclarationTarget(element) != null;
	}

	@Override
	public @Nullable FindUsagesHandler createFindUsagesHandler(
			@NotNull PsiElement element,
			boolean forHighlightUsages
	) {
		if (!Parser3PsiUtils.isParser3ContextElement(element)
				|| getVirtualFile(element) == null) {
			return null;
		}
		P3PsiExtractor.VariableRootInfo root =
				P3PsiExtractor.parseVariableRoot(element);
		if (root != null) {
			return new VariableFindUsagesHandler(element, root);
		}
		P3VariableUsageService.DeclarationTarget declarationTarget =
				resolveDeclarationTarget(element);
		return declarationTarget != null
				? new DeclarationFindUsagesHandler(element, declarationTarget)
				: null;
	}

	private abstract static class ReadActionFindUsagesHandler
			extends FindUsagesHandler {

		private ReadActionFindUsagesHandler(@NotNull PsiElement element) {
			super(element);
		}

		@Override
		public final boolean processElementUsages(
				@NotNull PsiElement element,
				@NotNull Processor<? super UsageInfo> processor,
				@NotNull FindUsagesOptions options
		) {
			return ReadAction.compute(() -> processElementUsagesInReadAction(
					element,
					processor,
					options
			));
		}

		protected abstract boolean processElementUsagesInReadAction(
				@NotNull PsiElement element,
				@NotNull Processor<? super UsageInfo> processor,
				@NotNull FindUsagesOptions options
		);
	}

	private static final class VariableFindUsagesHandler
			extends ReadActionFindUsagesHandler {
		private final @NotNull P3PsiExtractor.VariableRootInfo root;

		private VariableFindUsagesHandler(
				@NotNull PsiElement element,
				@NotNull P3PsiExtractor.VariableRootInfo root
		) {
			super(element);
			this.root = root;
		}

		@Override
		protected boolean processElementUsagesInReadAction(
				@NotNull PsiElement element,
				@NotNull Processor<? super UsageInfo> processor,
				@NotNull FindUsagesOptions options
		) {
			VirtualFile targetFile = getVirtualFile(element);
			if (targetFile == null) {
				return true;
			}
			P3VariableUsageService usageService =
					P3VariableUsageService.getInstance(element.getProject());
			P3VariableSymbol symbol = usageService.resolveSymbol(
					targetFile,
					root.getVarKey(),
					root.getStartOffset(),
					root.getLookupMode()
			);
			if (symbol == null) {
				return true;
			}

			SearchScope requestedScope = options.searchScope;
			GlobalSearchScope indexScope = toIndexScope(
					element.getProject(),
					requestedScope
			);
			List<P3VariableUsageService.VariableUsage> usages =
					usageService.findUsages(symbol, indexScope);
			return processUsages(
					element,
					processor,
					requestedScope,
					usages,
					usage -> P3VariableUsageService.isSelectedAssignment(
							usage,
							targetFile,
							root.getStartOffset()
					)
			);
		}
	}

	private static final class DeclarationFindUsagesHandler
			extends ReadActionFindUsagesHandler {
		private final @NotNull P3VariableUsageService.DeclarationTarget target;

		private DeclarationFindUsagesHandler(
				@NotNull PsiElement element,
				@NotNull P3VariableUsageService.DeclarationTarget target
		) {
			super(element);
			this.target = target;
		}

		@Override
		protected boolean processElementUsagesInReadAction(
				@NotNull PsiElement element,
				@NotNull Processor<? super UsageInfo> processor,
				@NotNull FindUsagesOptions options
		) {
			SearchScope requestedScope = options.searchScope;
			GlobalSearchScope indexScope = toIndexScope(
					element.getProject(),
					requestedScope
			);
			List<P3VariableUsageService.VariableUsage> usages =
					P3VariableUsageService.getInstance(element.getProject())
							.findUsages(target, indexScope);
			return processUsages(
					element,
					processor,
					requestedScope,
					usages,
					usage -> P3VariableUsageService.isSelectedDeclaration(
							usage,
							target
					)
			);
		}
	}

	private static boolean processUsages(
			@NotNull PsiElement element,
			@NotNull Processor<? super UsageInfo> processor,
			@Nullable SearchScope requestedScope,
			@NotNull List<P3VariableUsageService.VariableUsage> usages,
			@NotNull Predicate<P3VariableUsageService.VariableUsage> excludedUsage
	) {
		PsiManager psiManager = PsiManager.getInstance(element.getProject());
		for (P3VariableUsageService.VariableUsage usage : usages) {
			if (excludedUsage.test(usage)) {
				continue;
			}
			PsiFile usageFile = psiManager.findFile(usage.getFile());
			if (usageFile == null
					|| usage.getStartOffset() < 0
					|| usage.getEndOffset() > usageFile.getTextLength()) {
				continue;
			}
			TextRange range = new TextRange(
					usage.getStartOffset(),
					usage.getEndOffset()
			);
			if (!isInRequestedScope(requestedScope, usageFile, range)) {
				continue;
			}
			if (!processor.process(new UsageInfo(
					usageFile,
					range.getStartOffset(),
					range.getEndOffset()
			))) {
				return false;
			}
		}
		return true;
	}

	private static @NotNull GlobalSearchScope toIndexScope(
			@NotNull Project project,
			@Nullable SearchScope requestedScope
	) {
		if (requestedScope instanceof GlobalSearchScope globalScope) {
			return globalScope;
		}
		if (requestedScope instanceof LocalSearchScope localScope) {
			return GlobalSearchScope.filesScope(
					project,
					Arrays.asList(localScope.getVirtualFiles())
			);
		}
		return GlobalSearchScope.projectScope(project);
	}

	private static boolean isInRequestedScope(
			@Nullable SearchScope requestedScope,
			@NotNull PsiFile file,
			@NotNull TextRange range
	) {
		if (requestedScope == null) {
			return true;
		}
		VirtualFile virtualFile = file.getVirtualFile();
		if (virtualFile == null || !requestedScope.contains(virtualFile)) {
			return false;
		}
		return !(requestedScope instanceof LocalSearchScope localScope)
				|| localScope.containsRange(file, range);
	}

	private static @Nullable VirtualFile getVirtualFile(@NotNull PsiElement element) {
		PsiFile file = element.getContainingFile();
		return file != null ? file.getVirtualFile() : null;
	}

	private static @Nullable P3VariableUsageService.DeclarationTarget resolveDeclarationTarget(
			@NotNull PsiElement element
	) {
		VirtualFile file = getVirtualFile(element);
		if (file == null) {
			return null;
		}
		return P3VariableUsageService.getInstance(element.getProject())
				.resolveDeclarationTarget(file, element.getTextOffset());
	}
}
