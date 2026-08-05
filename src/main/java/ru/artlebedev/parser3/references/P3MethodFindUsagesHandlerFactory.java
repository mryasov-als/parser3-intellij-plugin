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
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.utils.Parser3PsiUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Подключает индексный поиск вызовов методов к стандартному Find Usages.
 */
public final class P3MethodFindUsagesHandlerFactory
		extends FindUsagesHandlerFactory {

	@Override
	public boolean canFindUsages(@NotNull PsiElement element) {
		return resolveDeclaration(element) != null;
	}

	@Override
	public @Nullable FindUsagesHandler createFindUsagesHandler(
			@NotNull PsiElement element,
			boolean forHighlightUsages
	) {
		P3MethodDeclaration declaration = resolveDeclaration(element);
		return declaration != null
				? new MethodFindUsagesHandler(element, declaration)
				: null;
	}

	private static final class MethodFindUsagesHandler
			extends FindUsagesHandler {
		private final @NotNull P3MethodDeclaration declaration;

		private MethodFindUsagesHandler(
				@NotNull PsiElement element,
				@NotNull P3MethodDeclaration declaration
		) {
			super(element);
			this.declaration = declaration;
		}

		@Override
		public boolean processElementUsages(
				@NotNull PsiElement element,
				@NotNull Processor<? super UsageInfo> processor,
				@NotNull FindUsagesOptions options
		) {
			List<UsageInfo> usages = ReadAction.nonBlocking(
					() -> collectUsages(element, options)
			)
					.inSmartMode(element.getProject())
					.executeSynchronously();
			for (UsageInfo usage : usages) {
				if (!processor.process(usage)) {
					return false;
				}
			}
			return true;
		}

		private @NotNull List<UsageInfo> collectUsages(
				@NotNull PsiElement element,
				@NotNull FindUsagesOptions options
		) {
			SearchScope requestedScope = options.searchScope;
			GlobalSearchScope indexScope = toIndexScope(
					element.getProject(),
					requestedScope
			);
			List<P3MethodUsageService.MethodUsage> usages =
					P3MethodUsageService.getInstance(element.getProject())
							.findUsages(declaration, indexScope);
			PsiManager psiManager =
					PsiManager.getInstance(element.getProject());
			List<UsageInfo> result = new ArrayList<>(usages.size());
			for (P3MethodUsageService.MethodUsage usage : usages) {
				PsiFile usageFile = psiManager.findFile(usage.getFile());
				TextRange range = usage.getRange();
				if (usageFile == null
						|| range.getStartOffset() < 0
						|| range.getEndOffset() > usageFile.getTextLength()
						|| !isInRequestedScope(
								requestedScope,
								usageFile,
								range
						)) {
					continue;
				}
				result.add(new UsageInfo(
						usageFile,
						range.getStartOffset(),
						range.getEndOffset()
				));
			}
			return result;
		}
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

	private static @Nullable P3MethodDeclaration resolveDeclaration(
			@NotNull PsiElement element
	) {
		if (!Parser3PsiUtils.isParser3ContextElement(element)) {
			return null;
		}
		return P3MethodUsageService.getInstance(element.getProject())
				.resolveDeclaration(element);
	}
}
