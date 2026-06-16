package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Базовая Parser3-compatible operation.
 * Это слой между текстовым парсером Parser3 и occurrence/value graph.
 */
public abstract class P3ParserOperation {
	public final @NotNull String expression;
	public final @NotNull String root;
	public final @NotNull List<String> segments;
	public final @NotNull List<Integer> segmentOffsets;
	public final @NotNull List<Integer> segmentEndOffsets;
	public final @NotNull List<P3SegmentAccessKind> segmentAccessKinds;
	public final int startOffset;
	public final int endOffset;
	public final @Nullable String ownerClass;
	public final @Nullable String ownerMethod;
	public final @NotNull P3LookupMode lookupMode;
	public final @NotNull P3OperationEffect effect;
	public final @Nullable P3OperationValueShape valueShape;

	protected P3ParserOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull P3LookupMode lookupMode,
			@NotNull P3OperationEffect effect
	) {
		this(
				expression,
				root,
				segments,
				segmentOffsets,
				P3SegmentAccessKind.defaultEndOffsets(segments, segmentOffsets),
				P3SegmentAccessKind.defaultKindsFor(segments),
				startOffset,
				endOffset,
				ownerClass,
				ownerMethod,
				lookupMode,
				effect,
				null
		);
	}

	protected P3ParserOperation(
			@NotNull String expression,
			@NotNull String root,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			int startOffset,
			int endOffset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull P3LookupMode lookupMode,
			@NotNull P3OperationEffect effect,
			@Nullable P3OperationValueShape valueShape
	) {
		this(
				expression,
				root,
				segments,
				segmentOffsets,
				P3SegmentAccessKind.defaultEndOffsets(segments, segmentOffsets),
				P3SegmentAccessKind.defaultKindsFor(segments),
				startOffset,
				endOffset,
				ownerClass,
				ownerMethod,
				lookupMode,
				effect,
				valueShape
		);
	}

	protected P3ParserOperation(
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
			@NotNull P3LookupMode lookupMode,
			@NotNull P3OperationEffect effect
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
				lookupMode,
				effect,
				null
		);
	}

	protected P3ParserOperation(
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
			@NotNull P3LookupMode lookupMode,
			@NotNull P3OperationEffect effect,
			@Nullable P3OperationValueShape valueShape
	) {
		this.expression = expression;
		this.root = root;
		this.segments = List.copyOf(segments);
		this.segmentOffsets = List.copyOf(segmentOffsets);
		this.segmentEndOffsets = P3SegmentAccessKind.normalizeEndOffsets(segments, segmentOffsets, segmentEndOffsets);
		this.segmentAccessKinds = P3SegmentAccessKind.normalize(segments, segmentAccessKinds);
		this.startOffset = startOffset;
		this.endOffset = endOffset;
		this.ownerClass = ownerClass;
		this.ownerMethod = ownerMethod;
		this.lookupMode = lookupMode;
		this.effect = effect;
		this.valueShape = valueShape;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + "{" +
				"expression='" + expression + '\'' +
				", root='" + root + '\'' +
				", segments=" + segments +
				", mode=" + lookupMode +
				", effect=" + effect +
				'}';
	}

}
