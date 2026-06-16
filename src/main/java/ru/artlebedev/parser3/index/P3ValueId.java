package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Логический идентификатор runtime-значения.
 * Строится из нормализованного source/provenance и owner-контекста, чтобы разные runtime-значения не смешивали shape.
 */
public final class P3ValueId {
	public final @NotNull String key;

	public P3ValueId(@NotNull String key) {
		this.key = key;
	}

	public static @NotNull P3ValueId of(@NotNull String key) {
		return new P3ValueId(key);
	}

	public static @NotNull P3ValueId variable(
			@NotNull String varKey,
			@Nullable VirtualFile file,
			int offset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		return new P3ValueId("var:" + varKey + "@" + sourceKey(file, offset)
				+ "#" + nullToEmpty(ownerClass) + "#" + nullToEmpty(ownerMethod));
	}

	public static @NotNull P3ValueId fromProvenance(
			@NotNull String expression,
			@NotNull P3Provenance provenance
	) {
		return new P3ValueId("expr:" + expression + "@" + sourceKey(provenance.file, provenance.offset)
				+ "#" + provenance.kind.name() + "#" + provenance.synthetic);
	}

	public @NotNull P3ValueId child(
			@NotNull String segment,
			@NotNull P3Provenance provenance
	) {
		return new P3ValueId(key + "." + segment + "@" + sourceKey(provenance.file, provenance.offset)
				+ "#" + provenance.kind.name() + "#" + provenance.synthetic);
	}

	public @NotNull P3ValueId wildcardChild(@NotNull P3Provenance provenance) {
		return child("*", provenance);
	}

	private static @NotNull String sourceKey(@Nullable VirtualFile file, int offset) {
		return (file != null ? file.getPath() : "") + ":" + offset;
	}

	private static @NotNull String nullToEmpty(@Nullable String value) {
		return value != null ? value : "";
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof P3ValueId)) return false;
		P3ValueId valueId = (P3ValueId) o;
		return Objects.equals(key, valueId.key);
	}

	@Override
	public int hashCode() {
		return Objects.hash(key);
	}

	@Override
	public String toString() {
		return key;
	}
}
