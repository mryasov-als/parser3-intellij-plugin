package ru.artlebedev.parser3.structure;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

final class P3StructureNode {

	enum Kind {
		FILE,
		CLASS,
		METHOD
	}

	private final @NotNull Kind kind;
	private final @NotNull String name;
	private final @NotNull String presentation;
	private final int startOffset;
	private final int endOffset;
	private final @NotNull List<P3StructureNode> children;

	P3StructureNode(
			@NotNull Kind kind,
			@NotNull String name,
			@NotNull String presentation,
			int startOffset,
			int endOffset,
			@NotNull List<P3StructureNode> children
	) {
		this.kind = kind;
		this.name = name;
		this.presentation = presentation;
		this.startOffset = startOffset;
		this.endOffset = endOffset;
		this.children = List.copyOf(children);
	}

	@NotNull Kind kind() {
		return kind;
	}

	@NotNull String name() {
		return name;
	}

	@NotNull String presentation() {
		return presentation;
	}

	int startOffset() {
		return startOffset;
	}

	int endOffset() {
		return endOffset;
	}

	@NotNull List<P3StructureNode> children() {
		return children;
	}

	@Override
	public boolean equals(Object object) {
		if (this == object) return true;
		if (!(object instanceof P3StructureNode node)) return false;
		return startOffset == node.startOffset
				&& kind == node.kind
				&& name.equals(node.name);
	}

	@Override
	public int hashCode() {
		return Objects.hash(kind, name, startOffset);
	}
}
