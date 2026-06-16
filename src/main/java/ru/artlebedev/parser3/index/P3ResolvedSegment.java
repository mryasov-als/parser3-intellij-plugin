package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Результат резолва одного segment-а цепочки.
 * Navigation по segment-у должна брать provenance отсюда, а не искать target заново.
 */
public final class P3ResolvedSegment {
	public final @NotNull String lookupName;
	public final @NotNull P3ResolvedElement.Kind kind;
	public final int priority;
	public final @NotNull P3ResolvedShape shape;
	public final @NotNull P3ValueId valueId;
	public final @NotNull P3Provenance provenance;
	public final @Nullable P3HashEntry hashEntry;
	public final @NotNull P3ResolvedElement resolvedElement;
	public final boolean hasNavigationTarget;
	public final @Nullable VirtualFile navigationFile;
	public final int navigationOffset;

	public P3ResolvedSegment(
			@NotNull String lookupName,
			@NotNull P3ResolvedElement.Kind kind,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3HashEntry hashEntry
	) {
		this.lookupName = lookupName;
		this.kind = kind;
		this.priority = P3ResolvedElement.priorityOf(kind);
		this.shape = shape;
		this.valueId = valueId;
		this.provenance = provenance;
		this.hashEntry = hashEntry;
		this.resolvedElement = new P3ResolvedElement(
				lookupName,
				kind,
				shape,
				valueId,
				provenance,
				hashEntry
		);
		// Segment-navigation сохраняет прежний приоритет: точный hashEntry target важнее общего provenance.
		boolean useHashEntryTarget = hashEntry != null
				&& hashEntry.file != null
				&& hashEntry.offset >= 0;
		this.navigationFile = useHashEntryTarget ? hashEntry.file : provenance.file;
		this.navigationOffset = useHashEntryTarget ? hashEntry.offset : provenance.offset;
		this.hasNavigationTarget = navigationFile != null && navigationOffset >= 0;
	}
}
