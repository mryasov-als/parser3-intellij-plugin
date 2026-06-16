package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Источник конкретного resolved-элемента.
 * Completion и navigation должны использовать один и тот же provenance.
 */
public final class P3Provenance {
	public enum Kind {
		VARIABLE,
		HASH_KEY,
		TABLE_COLUMN,
		CLASS_PROPERTY,
		GETTER,
		METHOD,
		BUILTIN,
		SYNTHETIC_READ_CHAIN,
		UNKNOWN
	}

	public final @NotNull Kind kind;
	public final @Nullable VirtualFile file;
	public final int offset;
	public final @Nullable String sourceExpression;
	public final boolean synthetic;

	public P3Provenance(
			@NotNull Kind kind,
			@Nullable VirtualFile file,
			int offset,
			@Nullable String sourceExpression,
			boolean synthetic
	) {
		this.kind = kind;
		this.file = file;
		this.offset = offset;
		this.sourceExpression = sourceExpression;
		this.synthetic = synthetic;
	}

	public static @NotNull P3Provenance fromHashEntry(
			@NotNull P3HashEntry entry,
			@Nullable VirtualFile fallbackFile,
			@NotNull String sourceExpression
	) {
		Kind kind = entry.syntheticReadChain ? Kind.SYNTHETIC_READ_CHAIN : Kind.HASH_KEY;
		VirtualFile file = entry.file != null ? entry.file : fallbackFile;
		return new P3Provenance(kind, file, entry.offset, sourceExpression, entry.syntheticReadChain);
	}

	public boolean hasNavigationTarget() {
		return file != null && offset >= 0 && !synthetic;
	}
}
