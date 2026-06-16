package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class P3MutationOperation extends P3ParserOperation {
	public final @NotNull String receiverExpression;
	public final @NotNull List<String> receiverSegments;

	public P3MutationOperation(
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
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.MUTATE_CURRENT_VALUE);
		this.receiverSegments = receiverSegmentsFromMutationSegments(segments);
		this.receiverExpression = receiverExpressionFromSegments(receiverSegments);
	}

	public P3MutationOperation(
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
		super(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds, startOffset, endOffset,
				ownerClass, ownerMethod, P3LookupMode.WRITE, P3OperationEffect.MUTATE_CURRENT_VALUE);
		this.receiverSegments = receiverSegmentsFromMutationSegments(segments);
		this.receiverExpression = receiverExpressionFromSegments(receiverSegments);
	}

	private static @NotNull List<String> receiverSegmentsFromMutationSegments(@NotNull List<String> segments) {
		if (segments.size() <= 1) return List.of();
		return List.copyOf(segments.subList(0, segments.size() - 1));
	}

	private static @NotNull String receiverExpressionFromSegments(@NotNull List<String> receiverSegments) {
		if (receiverSegments.isEmpty()) return "";
		StringBuilder expression = new StringBuilder("$").append(receiverSegments.get(0));
		for (int i = 1; i < receiverSegments.size(); i++) {
			expression.append('.').append(receiverSegments.get(i));
		}
		return expression.toString();
	}
}
