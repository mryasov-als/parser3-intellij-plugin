package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Внешний effect результата метода, построенный из operation model.
 * Он отделяет локальные записи в $result от shape, который видят вызовы метода снаружи.
 */
public final class P3MethodResultEffect {
	public final @NotNull String methodName;
	public final @Nullable String ownerClass;
	public final int methodOffset;
	public final int resultOffset;
	public final @NotNull P3ResolvedValue value;
	public final @Nullable P3ResolvedValue mutationOverlayValue;
	public final boolean strongRootReset;
	public final @NotNull P3Provenance provenance;
	public final @NotNull P3ResolvedValueRef valueRef;

	public P3MethodResultEffect(
			@NotNull String methodName,
			@Nullable String ownerClass,
			int methodOffset,
			int resultOffset,
			@NotNull P3ResolvedValue value,
			@NotNull P3Provenance provenance
	) {
		this(methodName, ownerClass, methodOffset, resultOffset, value, null, false, provenance);
	}

	public P3MethodResultEffect(
			@NotNull String methodName,
			@Nullable String ownerClass,
			int methodOffset,
			int resultOffset,
			@NotNull P3ResolvedValue value,
			@Nullable P3ResolvedValue mutationOverlayValue,
			boolean strongRootReset,
			@NotNull P3Provenance provenance
	) {
		this.methodName = methodName;
		this.ownerClass = ownerClass;
		this.methodOffset = methodOffset;
		this.resultOffset = resultOffset;
		this.value = value;
		this.mutationOverlayValue = mutationOverlayValue;
		this.strongRootReset = strongRootReset;
		this.provenance = provenance;
		this.valueRef = createValueRef(methodName, value, provenance);
	}

	public @NotNull P3ResolvedValueRef toValueRef() {
		return valueRef;
	}

	private static @NotNull P3ResolvedValueRef createValueRef(
			@NotNull String methodName,
			@NotNull P3ResolvedValue value,
			@NotNull P3Provenance provenance
	) {
		return new P3ResolvedValueRef(
				"@" + methodName,
				P3ResolvedShape.fromValue(value),
				P3ValueId.fromProvenance("@" + methodName, provenance),
				provenance,
				null
		);
	}
}
