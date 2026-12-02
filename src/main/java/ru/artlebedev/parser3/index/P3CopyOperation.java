package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class P3CopyOperation extends P3ParserOperation {
	public final @Nullable String sourceExpression;

	public P3CopyOperation(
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
		super(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.CREATE_NEW_VALUE);
		this.sourceExpression = sourceExpression;
	}

	public P3CopyOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String sourceExpression,
			@Nullable P3OperationValueShape valueShape
	) {
		this(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, sourceExpression, valueShape, P3OperationEffect.CREATE_NEW_VALUE);
	}

	P3CopyOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String sourceExpression,
			@Nullable P3OperationValueShape valueShape,
			@NotNull P3OperationEffect effect
	) {
		super(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, effect, valueShape);
		this.sourceExpression = sourceExpression;
	}
}
