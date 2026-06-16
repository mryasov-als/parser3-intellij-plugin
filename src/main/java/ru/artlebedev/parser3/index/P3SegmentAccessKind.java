package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Тип синтаксического доступа к segment-у Parser3 expression.
 */
public enum P3SegmentAccessKind {
	ROOT,
	PROPERTY,
	STATIC_KEY,
	DYNAMIC_KEY;

	public static @NotNull List<P3SegmentAccessKind> defaultKindsFor(@NotNull List<String> segments) {
		ArrayList<P3SegmentAccessKind> result = new ArrayList<>(segments.size());
		for (int i = 0; i < segments.size(); i++) {
			result.add(i == 0 ? ROOT : PROPERTY);
		}
		return result;
	}

	public static @NotNull List<P3SegmentAccessKind> normalize(
			@NotNull List<String> segments,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds
	) {
		if (segments.size() == segmentAccessKinds.size()) {
			return List.copyOf(segmentAccessKinds);
		}
		return defaultKindsFor(segments);
	}

	public static @NotNull List<Integer> defaultEndOffsets(
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets
	) {
		ArrayList<Integer> result = new ArrayList<>(segments.size());
		for (int i = 0; i < segments.size(); i++) {
			int offset = i < segmentOffsets.size() ? segmentOffsets.get(i) : 0;
			result.add(offset + segments.get(i).length());
		}
		return result;
	}

	public static @NotNull List<Integer> normalizeEndOffsets(
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets
	) {
		if (segments.size() == segmentEndOffsets.size()) {
			return List.copyOf(segmentEndOffsets);
		}
		return defaultEndOffsets(segments, segmentOffsets);
	}
}
