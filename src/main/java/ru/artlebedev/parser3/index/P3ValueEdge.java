package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Ребро между runtime-значениями, полученное из Parser3 operation model.
 */
public final class P3ValueEdge {
	public enum Kind {
		WHOLE_VALUE,
		ALIAS,
		COPY,
		ITERATOR_KEY,
		ITERATOR_VALUE,
		MUTATION
	}

	public final @NotNull Kind kind;
	public final @NotNull String targetExpression;
	public final @Nullable String sourceExpression;
	public final int offset;

	public P3ValueEdge(
			@NotNull Kind kind,
			@NotNull String targetExpression,
			@Nullable String sourceExpression,
			int offset
	) {
		this.kind = kind;
		this.targetExpression = targetExpression;
		this.sourceExpression = sourceExpression;
		this.offset = offset;
	}
}
