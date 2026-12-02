package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class P3AliasOperation extends P3ParserOperation {
	public final @Nullable String sourceExpression;

	public P3AliasOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String sourceExpression
	) {
		this(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, sourceExpression, P3OperationEffect.REFERENCE_EXISTING_VALUE);
	}

	P3AliasOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String sourceExpression,
			@NotNull P3OperationEffect effect
	) {
		super(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, effect);
		this.sourceExpression = sourceExpression;
	}
}
