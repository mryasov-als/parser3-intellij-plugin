package ru.artlebedev.parser3.structure;

import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewModelBase;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.util.treeView.smartTree.Sorter;
import com.intellij.openapi.editor.Editor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.psi.Parser3PsiFile;

final class P3StructureViewModel extends StructureViewModelBase
		implements StructureViewModel.ElementInfoProvider {

	private final @NotNull Parser3PsiFile file;

	P3StructureViewModel(
			@NotNull Parser3PsiFile file,
			@Nullable Editor editor
	) {
		super(
				file,
				editor,
				new P3StructureViewElement(
						file,
						P3StructureExtractor.createFileNode(file)));
		this.file = file;
	}

	@Override
	public @NotNull Object getCurrentEditorElement() {
		Editor editor = getEditor();
		if (editor == null) {
			return getRoot().getValue();
		}
		return P3StructureExtractor.findAtOffset(
				file,
				editor.getCaretModel().getOffset());
	}

	@Override
	public Sorter @NotNull [] getSorters() {
		return new Sorter[]{Sorter.ALPHA_SORTER};
	}

	@Override
	public boolean isAlwaysShowsPlus(@NotNull StructureViewTreeElement element) {
		return false;
	}

	@Override
	public boolean isAlwaysLeaf(@NotNull StructureViewTreeElement element) {
		return element.getValue() instanceof P3StructureNode node
				&& node.kind() == P3StructureNode.Kind.METHOD;
	}
}
