package ru.artlebedev.parser3.visibility;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Преобразует offset между структурным снимком файла и актуальным документом.
 */
final class P3ScopeOffsetTracker {

	private final @NotNull List<Edit> edits = new ArrayList<>();
	private long revision;

	synchronized long getRevision() {
		return revision;
	}

	synchronized int getEditCount() {
		return edits.size();
	}

	synchronized void recordEdit(int offset, int oldLength, int newLength) {
		revision++;
		edits.add(new Edit(revision, offset, oldLength, newLength));
	}

	synchronized int toCurrentOffset(int offset, long fromRevision) {
		return toCurrentOffsetLocked(offset, fromRevision);
	}

	synchronized <K> @NotNull OffsetMapSnapshot<K> translateOffsets(
			@NotNull Map<K, Integer> offsets,
			long fromRevision
	) {
		Map<K, Integer> translated = new LinkedHashMap<>(offsets.size());
		for (Map.Entry<K, Integer> entry : offsets.entrySet()) {
			translated.put(entry.getKey(), toCurrentOffsetLocked(entry.getValue(), fromRevision));
		}
		return new OffsetMapSnapshot<>(
				Collections.unmodifiableMap(translated), revision);
	}

	synchronized @NotNull RebasedOffsets rebaseOffsets(
			int @NotNull [] offsets,
			int @NotNull [][] ranges
	) {
		int[] rebasedOffsets = new int[offsets.length];
		for (int i = 0; i < offsets.length; i++) {
			rebasedOffsets[i] = toCurrentOffsetLocked(offsets[i], 0L);
		}
		int[][] rebasedRanges = new int[ranges.length][2];
		for (int i = 0; i < ranges.length; i++) {
			rebasedRanges[i][0] = toCurrentOffsetLocked(ranges[i][0], 0L);
			rebasedRanges[i][1] = toCurrentOffsetLocked(ranges[i][1], 0L);
		}
		return new RebasedOffsets(rebasedOffsets, rebasedRanges, revision);
	}

	private int toCurrentOffsetLocked(int offset, long fromRevision) {
		if (isSentinel(offset) || fromRevision >= revision) return offset;
		int result = offset;
		for (Edit edit : edits) {
			if (edit.revision <= fromRevision) continue;
			int oldEnd = edit.offset + edit.oldLength;
			if (result >= oldEnd) {
				result += edit.newLength - edit.oldLength;
			} else if (result > edit.offset) {
				result = edit.offset + edit.newLength;
			}
		}
		return result;
	}

	synchronized int toStructuralOffset(int currentOffset) {
		int result = currentOffset;
		for (int i = edits.size() - 1; i >= 0; i--) {
			Edit edit = edits.get(i);
			int newEnd = edit.offset + edit.newLength;
			if (result >= newEnd) {
				result -= edit.newLength - edit.oldLength;
			} else if (result > edit.offset) {
				result = edit.offset;
			}
		}
		return result;
	}

	private static boolean isSentinel(int offset) {
		return offset < 0 || offset == Integer.MAX_VALUE;
	}

	private static final class Edit {
		private final long revision;
		private final int offset;
		private final int oldLength;
		private final int newLength;

		private Edit(long revision, int offset, int oldLength, int newLength) {
			this.revision = revision;
			this.offset = offset;
			this.oldLength = oldLength;
			this.newLength = newLength;
		}
	}

	static final class OffsetMapSnapshot<K> {
		final @NotNull Map<K, Integer> offsets;
		final long revision;

		private OffsetMapSnapshot(@NotNull Map<K, Integer> offsets, long revision) {
			this.offsets = offsets;
			this.revision = revision;
		}
	}

	static final class RebasedOffsets {
		final int @NotNull [] offsets;
		final int @NotNull [][] ranges;
		final long revision;

		private RebasedOffsets(
				int @NotNull [] offsets,
				int @NotNull [][] ranges,
				long revision
		) {
			this.offsets = offsets;
			this.ranges = ranges;
			this.revision = revision;
		}
	}
}
