package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class P3IteratorBindingOperation extends P3ParserOperation {
	public final @Nullable String keyParameterName;
	public final int keyParameterOffset;
	public final @Nullable String valueParameterName;
	public final int valueParameterOffset;
	public final @NotNull String receiverExpression;
	public final @NotNull List<String> receiverSegments;
	public final boolean ownerMethodHasLocals;
	public final @NotNull P3BindingKind bindingKind;
	public final int bindingStartOffset;
	public final int bindingEndOffset;

	public P3IteratorBindingOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		super(expression, root, segments, segmentOffsets, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.BIND_ITERATOR_VALUE);
		this.keyParameterName = null;
		this.keyParameterOffset = -1;
		this.valueParameterName = null;
		this.valueParameterOffset = -1;
		this.ownerMethodHasLocals = false;
		this.receiverSegments = receiverSegmentsFromIteratorSegments(segments);
		this.receiverExpression = receiverExpressionFromSegments(
				receiverSegments,
				segmentAccessKinds
		);
		this.bindingKind = P3BindingKind.COLLECTION_ITERATOR;
		this.bindingStartOffset = endOffset;
		this.bindingEndOffset = -1;
	}

	public P3IteratorBindingOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		this(
				expression,
				root,
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				startOffset,
				endOffset,
				ownerClass,
				ownerMethod,
				null,
				-1,
				null,
				-1,
				false,
				P3BindingKind.COLLECTION_ITERATOR,
				endOffset,
				-1);
	}

	public P3IteratorBindingOperation(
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
			@Nullable String keyParameterName,
			int keyParameterOffset,
			@Nullable String valueParameterName,
			int valueParameterOffset,
			boolean ownerMethodHasLocals
	) {
		this(
				expression,
				root,
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				startOffset,
				endOffset,
				ownerClass,
				ownerMethod,
				keyParameterName,
				keyParameterOffset,
				valueParameterName,
				valueParameterOffset,
				ownerMethodHasLocals,
				P3BindingKind.COLLECTION_ITERATOR,
				endOffset,
				-1
		);
	}

	public P3IteratorBindingOperation(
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
			@Nullable String keyParameterName,
			int keyParameterOffset,
			@Nullable String valueParameterName,
			int valueParameterOffset,
			boolean ownerMethodHasLocals,
			@NotNull P3BindingKind bindingKind,
			int bindingStartOffset,
			int bindingEndOffset
	) {
		super(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.BIND_ITERATOR_VALUE);
		this.keyParameterName = keyParameterName;
		this.keyParameterOffset = keyParameterOffset;
		this.valueParameterName = valueParameterName;
		this.valueParameterOffset = valueParameterOffset;
		this.ownerMethodHasLocals = ownerMethodHasLocals;
		this.receiverSegments = receiverSegmentsFromIteratorSegments(segments);
		this.receiverExpression = receiverExpressionFromSegments(
				receiverSegments,
				segmentAccessKinds
		);
		this.bindingKind = bindingKind;
		this.bindingStartOffset = bindingStartOffset;
		this.bindingEndOffset = bindingEndOffset;
	}

	public P3IteratorBindingOperation(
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
			@Nullable String keyParameterName,
			int keyParameterOffset,
			@Nullable String valueParameterName,
			int valueParameterOffset
	) {
		this(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
				startOffset, endOffset, ownerClass, ownerMethod,
				keyParameterName, keyParameterOffset, valueParameterName, valueParameterOffset, false);
	}

	private static @NotNull List<String> receiverSegmentsFromIteratorSegments(@NotNull List<String> segments) {
		if (segments.size() <= 1) return List.of();
		return List.copyOf(segments.subList(0, segments.size() - 1));
	}

	private static @NotNull String receiverExpressionFromSegments(
			@NotNull List<String> receiverSegments,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds
	) {
		if (receiverSegments.isEmpty()) return "";
		return "$" + P3VariableAccessExpression.buildChain(
				receiverSegments,
				segmentAccessKinds,
				receiverSegments.size()
		);
	}
}
