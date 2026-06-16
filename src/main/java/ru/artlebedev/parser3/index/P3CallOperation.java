package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class P3CallOperation extends P3ParserOperation {
	public P3CallOperation(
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
				ownerClass, ownerMethod, P3LookupMode.CALL, P3OperationEffect.READ_RECEIVER);
	}

	public P3CallOperation(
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
				ownerClass, ownerMethod, P3LookupMode.CALL, P3OperationEffect.READ_RECEIVER);
	}
}
