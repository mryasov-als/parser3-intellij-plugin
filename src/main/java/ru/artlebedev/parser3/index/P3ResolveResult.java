package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Единый результат resolver-а для переменной или цепочки доступа.
 * Старые API должны быть adapter-ами над этим объектом, а не отдельными resolver-ами.
 */
public final class P3ResolveResult {
	public final @NotNull String chain;
	public final @NotNull P3Provenance provenance;
	public final boolean hasNavigationTarget;
	public final @Nullable VirtualFile navigationFile;
	public final int navigationOffset;
	public final @Nullable P3ResolvedValueRef receiverValue;
	public final @NotNull P3ResolvedShape currentShape;
	public final @NotNull P3ResolvedValueRef currentValue;
	public final @Nullable P3VariableOccurrence currentOccurrence;
	public final @NotNull List<P3ResolvedSegment> resolvedSegments;
	public final @NotNull List<P3ResolvedElement> completionItems;
	public final @NotNull List<P3ResolverDiagnostic> diagnostics;

	public P3ResolveResult(
			@NotNull String chain,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3VariableOccurrence currentOccurrence,
			@NotNull List<P3ResolvedSegment> resolvedSegments,
			@NotNull List<P3ResolvedElement> completionItems
	) {
		this(
				chain,
				shape,
				valueId,
				provenance,
				null,
				currentOccurrence,
				resolvedSegments,
				completionItems,
				Collections.emptyList()
		);
	}

	public P3ResolveResult(
			@NotNull String chain,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3VariableOccurrence currentOccurrence,
			@NotNull List<P3ResolvedSegment> resolvedSegments,
			@NotNull List<P3ResolvedElement> completionItems,
			@NotNull List<P3ResolverDiagnostic> diagnostics
	) {
		this(
				chain,
				shape,
				valueId,
				provenance,
				null,
				currentOccurrence,
				resolvedSegments,
				completionItems,
				diagnostics
		);
	}

	public P3ResolveResult(
			@NotNull String chain,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3ResolvedValueRef receiverValue,
			@Nullable P3VariableOccurrence currentOccurrence,
			@NotNull List<P3ResolvedSegment> resolvedSegments,
			@NotNull List<P3ResolvedElement> completionItems,
			@NotNull List<P3ResolverDiagnostic> diagnostics
	) {
		this.chain = chain;
		this.provenance = provenance;
		this.receiverValue = receiverValue;
		this.currentShape = shape;
		this.currentValue = new P3ResolvedValueRef(chain, shape, valueId, provenance, currentOccurrence);
		this.hasNavigationTarget = currentValue.hasNavigationTarget;
		this.navigationFile = currentValue.navigationFile;
		this.navigationOffset = currentValue.navigationOffset;
		this.currentOccurrence = currentOccurrence;
		this.resolvedSegments = Collections.unmodifiableList(resolvedSegments);
		this.completionItems = Collections.unmodifiableList(completionItems);
		this.diagnostics = Collections.unmodifiableList(diagnostics);
	}

	public @NotNull P3ResolveResult withCompletionItems(@NotNull List<P3ResolvedElement> completionItems) {
		return withCompletionItemsAndDiagnostics(completionItems, Collections.emptyList());
	}

	public @NotNull P3ResolveResult withCompletionItemsAndDiagnostics(
			@NotNull List<P3ResolvedElement> completionItems,
			@NotNull List<P3ResolverDiagnostic> completionDiagnostics
	) {
		ArrayList<P3ResolverDiagnostic> mergedDiagnostics = new ArrayList<>(diagnostics);
		mergedDiagnostics.addAll(completionDiagnostics);
		return new P3ResolveResult(
				chain,
				currentValue.shape,
				currentValue.valueId,
				provenance,
				receiverValue,
				currentOccurrence,
				resolvedSegments,
				completionItems,
				mergedDiagnostics
		);
	}

}
