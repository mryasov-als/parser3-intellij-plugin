package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class P3AssignmentOperation extends P3ParserOperation {
	public final @Nullable String rightHandExpression;

	public P3AssignmentOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String rightHandExpression
	) {
		super(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.WRITE_RECEIVER);
		this.rightHandExpression = rightHandExpression;
	}

	public P3AssignmentOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String rightHandExpression
	) {
		this(expression, root, segments, segmentOffsets,
				P3SegmentAccessKind.defaultEndOffsets(segments, segmentOffsets),
				segmentAccessKinds, startOffset, endOffset, ownerClass, ownerMethod, rightHandExpression);
	}

	public P3AssignmentOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String rightHandExpression
	) {
		super(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.WRITE_RECEIVER);
		this.rightHandExpression = rightHandExpression;
	}

	public P3AssignmentOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String rightHandExpression,
			@Nullable P3OperationValueShape valueShape
	) {
		this(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
				startOffset, endOffset, ownerClass, ownerMethod, rightHandExpression, valueShape,
				P3OperationEffect.WRITE_RECEIVER);
	}

	P3AssignmentOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@Nullable String rightHandExpression,
			@Nullable P3OperationValueShape valueShape,
			@NotNull P3OperationEffect effect
	) {
		super(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, effect, valueShape);
		this.rightHandExpression = rightHandExpression;
	}
}
