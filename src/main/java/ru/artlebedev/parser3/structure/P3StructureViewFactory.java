package ru.artlebedev.parser3.structure;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.lang.PsiStructureViewFactory;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.psi.Parser3PsiFile;

public final class P3StructureViewFactory
		implements PsiStructureViewFactory, DumbAware {

	@Override
	public @Nullable StructureViewBuilder getStructureViewBuilder(
			@NotNull PsiFile psiFile
	) {
		if (!(psiFile instanceof Parser3PsiFile file)) {
			return null;
		}
		return new TreeBasedStructureViewBuilder() {
			@Override
			public @NotNull StructureViewModel createStructureViewModel(
					@Nullable Editor editor
			) {
				return new P3StructureViewModel(file, editor);
			}
		};
	}
}
