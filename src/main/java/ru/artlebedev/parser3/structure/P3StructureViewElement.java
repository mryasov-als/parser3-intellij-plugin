package ru.artlebedev.parser3.structure;

import com.intellij.ide.projectView.PresentationData;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.util.treeView.smartTree.SortableTreeElement;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.icons.Parser3Icons;
import ru.artlebedev.parser3.psi.Parser3PsiFile;

import javax.swing.Icon;
import java.util.List;

final class P3StructureViewElement
		implements StructureViewTreeElement, SortableTreeElement {

	private final @NotNull SmartPsiElementPointer<Parser3PsiFile> filePointer;
	private final @NotNull P3StructureNode node;

	P3StructureViewElement(
			@NotNull Parser3PsiFile file,
			@NotNull P3StructureNode node
	) {
		this(SmartPointerManager.createPointer(file), node);
	}

	private P3StructureViewElement(
			@NotNull SmartPsiElementPointer<Parser3PsiFile> filePointer,
			@NotNull P3StructureNode node
	) {
		this.filePointer = filePointer;
		this.node = node;
	}

	@Override
	public @NotNull Object getValue() {
		return node;
	}

	@Override
	public void navigate(boolean requestFocus) {
		Parser3PsiFile file = filePointer.getElement();
		if (file == null || file.getVirtualFile() == null) {
			return;
		}
		new OpenFileDescriptor(
				file.getProject(),
				file.getVirtualFile(),
				Math.min(node.startOffset(), file.getTextLength()))
				.navigate(requestFocus);
	}

	@Override
	public boolean canNavigate() {
		Parser3PsiFile file = filePointer.getElement();
		return node.kind() != P3StructureNode.Kind.FILE
				&& file != null
				&& file.getVirtualFile() != null;
	}

	@Override
	public boolean canNavigateToSource() {
		return canNavigate();
	}

	@Override
	public @NotNull ItemPresentation getPresentation() {
		return new PresentationData(
				node.presentation(),
				null,
				iconFor(node.kind()),
				null);
	}

	@Override
	public TreeElement @NotNull [] getChildren() {
		Parser3PsiFile file = filePointer.getElement();
		if (file == null) {
			return EMPTY_ARRAY;
		}

		List<P3StructureNode> children = node.kind() == P3StructureNode.Kind.FILE
				? P3StructureExtractor.extract(file).children()
				: node.children();
		return children.stream()
				.map(child -> new P3StructureViewElement(filePointer, child))
				.toArray(TreeElement[]::new);
	}

	@Override
	public @NotNull String getAlphaSortKey() {
		return node.name();
	}

	private static @Nullable Icon iconFor(@NotNull P3StructureNode.Kind kind) {
		return switch (kind) {
			case FILE -> Parser3Icons.File;
			case CLASS -> Parser3Icons.FileClass;
			case METHOD -> Parser3Icons.FileMethod;
		};
	}
}
