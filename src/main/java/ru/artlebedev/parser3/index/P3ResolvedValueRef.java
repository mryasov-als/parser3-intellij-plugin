package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Ссылка на вычисленное runtime-значение в общем resolver-е.
 * Completion, navigation, документация и type inference должны читать один и тот же ref,
 * чтобы не восстанавливать shape/provenance разными путями.
 */
public final class P3ResolvedValueRef {
	public final @NotNull String expression;
	public final @NotNull P3ResolvedShape shape;
	public final @NotNull P3ValueId valueId;
	public final @NotNull P3Provenance provenance;
	public final @Nullable P3VariableOccurrence occurrence;
	public final boolean hasNavigationTarget;
	public final @Nullable VirtualFile navigationFile;
	public final int navigationOffset;

	public P3ResolvedValueRef(
			@NotNull String expression,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3VariableOccurrence occurrence
	) {
		this.expression = expression;
		this.shape = shape;
		this.valueId = valueId;
		this.provenance = provenance;
		this.occurrence = occurrence;
		boolean provenanceNavigationTarget = provenance.hasNavigationTarget();
		boolean occurrenceNavigationTarget = occurrence != null
				&& occurrence.kind == P3VariableOccurrence.Kind.READ_CHAIN
				&& occurrence.provenance.file != null
				&& occurrence.provenance.offset >= 0;
		this.hasNavigationTarget = provenanceNavigationTarget || occurrenceNavigationTarget;
		this.navigationFile = provenanceNavigationTarget
				? provenance.file
				: occurrenceNavigationTarget ? occurrence.provenance.file : null;
		this.navigationOffset = provenanceNavigationTarget
				? provenance.offset
				: occurrenceNavigationTarget ? occurrence.provenance.offset : -1;
	}
}
