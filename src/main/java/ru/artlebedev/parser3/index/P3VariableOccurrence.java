package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Нормализованное occurrence переменной.
 * Отделяет факт чтения/записи/мутации от итогового shape и несёт provenance для общего resolver-а.
 */
public final class P3VariableOccurrence {
	public enum Kind {
		WRITE,
		MUTATION,
		READ_CHAIN,
		METHOD_RESULT,
		CONSTRUCTOR_CALL,
		ITERATOR_BINDING,
		UNKNOWN
	}

	public final @NotNull String varKey;
	public final @NotNull List<String> segments;
	public final @NotNull List<Integer> segmentOffsets;
	public final @NotNull List<Integer> segmentEndOffsets;
	public final @NotNull List<P3SegmentAccessKind> segmentAccessKinds;
	public final int offset;
	public final @Nullable String ownerClass;
	public final @Nullable String ownerMethod;
	public final boolean local;
	public final @NotNull Kind kind;
	public final @NotNull P3LookupMode lookupMode;
	public final @NotNull P3ResolvedShape shape;
	public final @Nullable String sourceVarKey;
	public final @NotNull P3SourceRef sourceRef;
	public final @Nullable String methodName;
	public final @Nullable String targetClassName;
	public final @Nullable String receiverVarKey;
	public final @Nullable String rightHandExpression;
	public final @Nullable P3ValueEdge valueEdge;
	public final @NotNull P3ValueId valueId;
	public final @NotNull P3Provenance provenance;
	public final int bindingOffset;
	public final int bindingEndOffset;

	public P3VariableOccurrence(
			@NotNull String varKey,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int offset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean local,
			@NotNull Kind kind,
			@NotNull P3LookupMode lookupMode,
			@NotNull P3ResolvedShape shape,
			@Nullable String sourceVarKey,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey,
			@Nullable String rightHandExpression,
			@Nullable P3ValueEdge valueEdge,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance
	) {
		this(
				varKey,
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				offset,
				ownerClass,
				ownerMethod,
				local,
				kind,
				lookupMode,
				shape,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				rightHandExpression,
				valueEdge,
				valueId,
				provenance,
				offset,
				-1
		);
	}

	public P3VariableOccurrence(
			@NotNull String varKey,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int offset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean local,
			@NotNull Kind kind,
			@NotNull P3LookupMode lookupMode,
			@NotNull P3ResolvedShape shape,
			@Nullable String sourceVarKey,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey,
			@Nullable String rightHandExpression,
			@Nullable P3ValueEdge valueEdge,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			int bindingEndOffset
	) {
		this(
				varKey,
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				offset,
				ownerClass,
				ownerMethod,
				local,
				kind,
				lookupMode,
				shape,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				rightHandExpression,
				valueEdge,
				valueId,
				provenance,
				offset,
				bindingEndOffset
		);
	}

	public P3VariableOccurrence(
			@NotNull String varKey,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			int offset,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean local,
			@NotNull Kind kind,
			@NotNull P3LookupMode lookupMode,
			@NotNull P3ResolvedShape shape,
			@Nullable String sourceVarKey,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey,
			@Nullable String rightHandExpression,
			@Nullable P3ValueEdge valueEdge,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			int bindingOffset,
			int bindingEndOffset
	) {
		this.varKey = varKey;
		this.segments = segments;
		this.segmentOffsets = List.copyOf(segmentOffsets);
		this.segmentEndOffsets = P3SegmentAccessKind.normalizeEndOffsets(segments, segmentOffsets, segmentEndOffsets);
		this.segmentAccessKinds = P3SegmentAccessKind.normalize(segments, segmentAccessKinds);
		this.offset = offset;
		this.ownerClass = ownerClass;
		this.ownerMethod = ownerMethod;
		this.local = local;
		this.kind = kind;
		this.lookupMode = lookupMode;
		this.shape = shape;
		this.sourceVarKey = sourceVarKey;
		this.sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		this.methodName = methodName;
		this.targetClassName = targetClassName;
		this.receiverVarKey = receiverVarKey;
		this.rightHandExpression = rightHandExpression;
		this.valueEdge = valueEdge;
		this.valueId = valueId;
		this.provenance = provenance;
		this.bindingOffset = bindingOffset;
		this.bindingEndOffset = bindingEndOffset;
	}

	public boolean isAdditiveShape() {
		if (kind == Kind.READ_CHAIN) return true;
		if (valueEdge != null) return valueEdge.kind == P3ValueEdge.Kind.MUTATION;
		return kind == Kind.MUTATION;
	}

	public @NotNull P3VariableOccurrence withLocal(boolean local) {
		if (this.local == local) {
			return this;
		}
		return new P3VariableOccurrence(
				varKey,
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				offset,
				ownerClass,
				ownerMethod,
				local,
				kind,
				lookupMode,
				shape,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				rightHandExpression,
				valueEdge,
				valueId,
				provenance,
				bindingOffset,
				bindingEndOffset
		);
	}

	public static @NotNull P3VariableOccurrence fromVariableRecord(
			@NotNull String varKey,
			@NotNull P3VariableFileIndex.VariableRecord info
	) {
		return fromVariableRecord(varKey, info, null);
	}

	public static @NotNull P3VariableOccurrence fromVariableRecord(
			@NotNull String varKey,
			@NotNull P3VariableFileIndex.VariableRecord info,
			@Nullable VirtualFile file
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(varKey);
		P3Provenance provenance = new P3Provenance(P3Provenance.Kind.VARIABLE, file, info.offset, varKey, false);
		return new P3VariableOccurrence(
				varKey,
				expression.segments,
				defaultSegmentOffsets(expression.segments, info.offset),
				P3SegmentAccessKind.defaultEndOffsets(expression.segments, defaultSegmentOffsets(expression.segments, info.offset)),
				P3SegmentAccessKind.defaultKindsFor(expression.segments),
				info.offset,
				info.ownerClass,
				info.ownerMethod,
				info.isLocal,
				kindOf(info),
				lookupModeOf(info),
				new P3ResolvedShape(info.className, info.columns, info.columnShape, info.hashKeys),
				info.sourceVarKey,
				info.methodName,
				info.targetClassName,
				info.receiverVarKey,
				null,
				null,
				P3ValueId.variable(varKey, file, info.offset, info.ownerClass, info.ownerMethod),
				provenance
		);
	}

	public static @NotNull P3VariableOccurrence fromOperation(
			@NotNull P3ParserOperation operation,
			@NotNull String varKey,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo,
			@Nullable VirtualFile file
	) {
		List<String> occurrenceSegments = occurrenceSegments(operation);
		P3ResolvedShape shape = operationShape(operation.valueShape, compatibilityInfo, operation.startOffset);
		String sourceVarKey = compatibilityInfo != null
				? compatibilityInfo.sourceVarKey
				: operationSourceVarKey(operation);
		String methodName = compatibilityInfo != null ? compatibilityInfo.methodName : operationMethodName(operation);
		String targetClassName = compatibilityInfo != null ? compatibilityInfo.targetClassName : null;
		String receiverVarKey = compatibilityInfo != null ? compatibilityInfo.receiverVarKey : null;
		boolean local = compatibilityInfo != null && compatibilityInfo.isLocal;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				file,
				operation.startOffset,
				operation.expression,
				operation instanceof P3AccessOperation
		);
		return new P3VariableOccurrence(
				varKey,
				occurrenceSegments,
				occurrenceSegmentOffsets(operation, occurrenceSegments),
				occurrenceSegmentEndOffsets(operation, occurrenceSegments),
				occurrenceSegmentAccessKinds(operation, occurrenceSegments),
				operation.startOffset,
				operation.ownerClass,
				operation.ownerMethod,
				local,
				kindOf(operation, compatibilityInfo),
				lookupModeOf(operation, compatibilityInfo),
				shape,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				operationRightHandExpression(operation),
				valueEdgeOf(operation),
				P3ValueId.variable(varKey, file, operation.startOffset, operation.ownerClass, operation.ownerMethod),
				provenance
		);
	}

	public static @NotNull P3VariableOccurrence fromIndexedOperation(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull String varKey,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo,
			@Nullable VirtualFile file
	) {
		List<String> occurrenceSegments = occurrenceSegments(operation);
		P3ResolvedShape shape = operationShape(operation.valueShape, compatibilityInfo, operation.startOffset);
		String sourceVarKey = compatibilityInfo != null
				? compatibilityInfo.sourceVarKey
				: operationSourceVarKey(operation);
		String methodName = compatibilityInfo != null ? compatibilityInfo.methodName : operationMethodName(operation);
		String targetClassName = compatibilityInfo != null ? compatibilityInfo.targetClassName : null;
		String receiverVarKey = compatibilityInfo != null ? compatibilityInfo.receiverVarKey : null;
		boolean local = compatibilityInfo != null && compatibilityInfo.isLocal;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				file,
				operation.startOffset,
				operation.expression,
				operation.kind == P3OperationFileIndex.OperationKind.ACCESS
		);
		return new P3VariableOccurrence(
				varKey,
				occurrenceSegments,
				occurrenceSegmentOffsets(operation, occurrenceSegments),
				occurrenceSegmentEndOffsets(operation, occurrenceSegments),
				occurrenceSegmentAccessKinds(operation, occurrenceSegments),
				operation.startOffset,
				operation.ownerClass,
				operation.ownerMethod,
				local,
				kindOf(operation, compatibilityInfo),
				lookupModeOf(operation, compatibilityInfo),
				shape,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				operation.rightHandExpression,
				valueEdgeOf(operation),
				P3ValueId.variable(varKey, file, operation.startOffset, operation.ownerClass, operation.ownerMethod),
				provenance
		);
	}

	private static @NotNull List<String> occurrenceSegments(@NotNull P3ParserOperation operation) {
		if (operation instanceof P3IteratorBindingOperation iteratorOperation
				&& !iteratorOperation.receiverSegments.isEmpty()) {
			return iteratorOperation.receiverSegments;
		}
		if (operation instanceof P3MutationOperation mutationOperation
				&& !mutationOperation.receiverSegments.isEmpty()) {
			return mutationOperation.receiverSegments;
		}
		return operation.segments;
	}

	private static @NotNull List<Integer> occurrenceSegmentOffsets(
			@NotNull P3ParserOperation operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentOffsets.subList(0, occurrenceSegments.size());
	}

	private static @NotNull List<Integer> occurrenceSegmentEndOffsets(
			@NotNull P3ParserOperation operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentEndOffsets.subList(0, occurrenceSegments.size());
	}

	private static @NotNull List<P3SegmentAccessKind> occurrenceSegmentAccessKinds(
			@NotNull P3ParserOperation operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentAccessKinds.subList(0, occurrenceSegments.size());
	}

	private static @NotNull List<String> occurrenceSegments(@NotNull P3OperationFileIndex.OperationInfo operation) {
		if (operation.kind == P3OperationFileIndex.OperationKind.ITERATOR_BINDING
				&& !operation.iteratorReceiverSegments.isEmpty()) {
			return operation.iteratorReceiverSegments;
		}
		if (operation.kind == P3OperationFileIndex.OperationKind.MUTATION
				&& operation.segments.size() > 1) {
			return operation.segments.subList(0, operation.segments.size() - 1);
		}
		return operation.segments;
	}

	private static @NotNull List<Integer> occurrenceSegmentOffsets(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentOffsets.subList(0, occurrenceSegments.size());
	}

	private static @NotNull List<Integer> occurrenceSegmentEndOffsets(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentEndOffsets.subList(0, occurrenceSegments.size());
	}

	private static @NotNull List<P3SegmentAccessKind> occurrenceSegmentAccessKinds(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull List<String> occurrenceSegments
	) {
		return operation.segmentAccessKinds.subList(0, occurrenceSegments.size());
	}

	private static @NotNull P3ResolvedShape operationShape(
			@Nullable P3OperationValueShape valueShape,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo,
			int sourceLookupOffset
	) {
		if (valueShape != null) {
			return new P3ResolvedShape(
					valueShape.className,
					valueShape.columns,
					valueShape.columnShape,
					compatibilityInfo != null ? compatibilityInfo.hashKeys : null,
					valueShape.sourceVarKey != null ? snapshotOperationSource(valueShape.sourceVarKey, sourceLookupOffset) : compatibilityInfo != null ? compatibilityInfo.sourceVarKey : null,
					compatibilityInfo != null ? compatibilityInfo.hashSourceVars : null,
					valueShape.methodName != null ? valueShape.methodName : compatibilityInfo != null ? compatibilityInfo.methodName : null,
					valueShape.targetClassName != null ? valueShape.targetClassName : compatibilityInfo != null ? compatibilityInfo.targetClassName : null,
					valueShape.receiverVarKey != null ? valueShape.receiverVarKey : compatibilityInfo != null ? compatibilityInfo.receiverVarKey : null
			);
		}
		if (compatibilityInfo != null) {
			return new P3ResolvedShape(
					compatibilityInfo.className,
					compatibilityInfo.columns,
					compatibilityInfo.columnShape,
					compatibilityInfo.hashKeys,
					compatibilityInfo.sourceVarKey,
					compatibilityInfo.hashSourceVars,
					compatibilityInfo.methodName,
					compatibilityInfo.targetClassName,
					compatibilityInfo.receiverVarKey
			);
		}
		return new P3ResolvedShape(P3VariableFileIndex.UNKNOWN_TYPE, null, null, null);
	}

	private static @Nullable String snapshotOperationSource(@Nullable String sourceVarKey, int sourceLookupOffset) {
		if (sourceVarKey == null || sourceVarKey.isEmpty()) return sourceVarKey;
		if (P3SourceRef.fromLegacy(sourceVarKey).isSnapshot()) return sourceVarKey;
		return P3VariableEffectiveShape.encodeHashSourceAtOffset(sourceVarKey, sourceLookupOffset);
	}

	public static @Nullable P3VariableOccurrence fromIteratorValueBinding(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable VirtualFile file
	) {
		return fromIteratorValueBinding(
				operation,
				file,
				operation.bindingKind.isTemporary()
						|| operation.ownerMethod != null
		);
	}

	public static @Nullable P3VariableOccurrence fromIteratorValueBinding(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable VirtualFile file,
			boolean local
	) {
		if (operation.valueParameterName == null
				|| operation.valueParameterName.isEmpty()) {
			return null;
		}
		int sourceOffset = operation.valueParameterOffset >= 0
				? operation.valueParameterOffset
				: operation.bindingStartOffset;
		int bindingOffset = operation.bindingStartOffset >= 0
				? operation.bindingStartOffset
				: sourceOffset;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				file,
				sourceOffset,
				"$" + operation.valueParameterName,
				false
		);
		P3ResolvedShape intrinsicShape =
				P3ImplicitBindingShapes.valueShape(operation.bindingKind);
		P3ResolvedShape shape = intrinsicShape != null
				? intrinsicShape
				: new P3ResolvedShape(
						P3VariableFileIndex.UNKNOWN_TYPE,
						null,
						null,
						null);
		return new P3VariableOccurrence(
				operation.valueParameterName,
				List.of(operation.valueParameterName),
				List.of(sourceOffset),
				List.of(sourceOffset + operation.valueParameterName.length()),
				List.of(P3SegmentAccessKind.ROOT),
				sourceOffset,
				operation.ownerClass,
				operation.ownerMethod,
				local,
				Kind.ITERATOR_BINDING,
				P3LookupMode.WRITE,
				shape,
				operation.bindingKind == P3BindingKind.COLLECTION_ITERATOR
						? iteratorSourceVarKey(operation.receiverExpression)
						: null,
				null,
				null,
				null,
				null,
				operation.bindingKind != P3BindingKind.COLLECTION_ITERATOR
						? null
						: new P3ValueEdge(
								P3ValueEdge.Kind.ITERATOR_VALUE,
								"$" + operation.valueParameterName,
								operation.receiverExpression,
								bindingOffset),
				P3ValueId.of(
						(operation.bindingKind.name().toLowerCase(java.util.Locale.ROOT)
								+ ":"
								+ operation.receiverExpression
								+ "->")
								+ operation.valueParameterName
								+ "@"
								+ bindingOffset
				),
				provenance,
				bindingOffset,
				operation.bindingEndOffset
		);
	}

	public static @Nullable P3VariableOccurrence fromIteratorKeyBinding(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable VirtualFile file
	) {
		return fromIteratorKeyBinding(
				operation,
				file,
				operation.ownerMethod != null
		);
	}

	public static @Nullable P3VariableOccurrence fromIteratorKeyBinding(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable VirtualFile file,
			boolean local
	) {
		if (operation.keyParameterName == null || operation.keyParameterName.isEmpty()
				|| operation.keyParameterOffset < 0) {
			return null;
		}
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				file,
				operation.keyParameterOffset,
				"$" + operation.keyParameterName,
				false
		);
		int bindingOffset = operation.bindingStartOffset >= 0
				? operation.bindingStartOffset
				: operation.keyParameterOffset;
		return new P3VariableOccurrence(
				operation.keyParameterName,
				List.of(operation.keyParameterName),
				List.of(operation.keyParameterOffset),
				List.of(operation.keyParameterOffset + operation.keyParameterName.length()),
				List.of(P3SegmentAccessKind.ROOT),
				operation.keyParameterOffset,
				operation.ownerClass,
				operation.ownerMethod,
				local,
				Kind.ITERATOR_BINDING,
				P3LookupMode.WRITE,
				new P3ResolvedShape(P3VariableFileIndex.UNKNOWN_TYPE, null, null, null),
				null,
				null,
				null,
				null,
				null,
				new P3ValueEdge(
								P3ValueEdge.Kind.ITERATOR_KEY,
								"$" + operation.keyParameterName,
								operation.receiverExpression,
								bindingOffset),
				P3ValueId.of("iterator-key:" + operation.receiverExpression + "->" + operation.keyParameterName
						+ "@" + bindingOffset),
				provenance,
				bindingOffset,
				operation.bindingEndOffset
		);
	}

	private static @NotNull String iteratorSourceVarKey(@NotNull String receiverExpression) {
		String receiver = receiverExpression.startsWith("$")
				? receiverExpression.substring(1)
				: receiverExpression;
		int dot = receiver.indexOf('.');
		if (dot < 0) {
			return "foreach:" + receiver;
		}
		return "foreach_field:" + receiver.substring(0, dot) + ":" + receiver.substring(dot + 1);
	}

	public static @NotNull P3VariableOccurrence fromVisibleVariable(
			@NotNull P3VariableIndex.VisibleVariable variable
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(variable.varKey);
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.VARIABLE,
				variable.file,
				variable.offset,
				variable.varKey,
				false
		);
		return new P3VariableOccurrence(
				variable.varKey,
				expression.segments,
				defaultSegmentOffsets(expression.segments, variable.offset),
				P3SegmentAccessKind.defaultEndOffsets(expression.segments, defaultSegmentOffsets(expression.segments, variable.offset)),
				P3SegmentAccessKind.defaultKindsFor(expression.segments),
				variable.offset,
				variable.ownerClass,
				null,
				variable.isLocal,
				kindOf(variable),
				lookupModeOf(variable),
				new P3ResolvedShape(variable.className, variable.columns, variable.columnShape, variable.hashKeys),
				variable.sourceVarKey,
				variable.methodName,
				variable.targetClassName,
				variable.receiverVarKey,
				null,
				null,
				P3ValueId.variable(variable.varKey, variable.file, variable.offset, variable.ownerClass, null),
				provenance
		);
	}

	private static @NotNull Kind kindOf(@NotNull P3VariableFileIndex.VariableRecord info) {
		if (P3VariableEffectiveShape.isSyntheticReadChainAdditive(info)) return Kind.READ_CHAIN;
		if (P3SourceRef.fromLegacy(info.sourceVarKey).isForeachScoped()) {
			return Kind.ITERATOR_BINDING;
		}
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				|| info.methodName != null
				|| info.targetClassName != null
				|| info.receiverVarKey != null) {
			return Kind.METHOD_RESULT;
		}
		return info.isAdditive ? Kind.MUTATION : Kind.WRITE;
	}

	private static @NotNull P3LookupMode lookupModeOf(@NotNull P3VariableFileIndex.VariableRecord info) {
		if (P3VariableEffectiveShape.isSyntheticReadChainAdditive(info)) return P3LookupMode.READ;
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				|| info.methodName != null
				|| info.targetClassName != null
				|| info.receiverVarKey != null) {
			return P3LookupMode.CALL;
		}
		return P3LookupMode.WRITE;
	}

	private static @NotNull Kind kindOf(@NotNull P3VariableIndex.VisibleVariable variable) {
		if (P3SourceRef.fromLegacy(variable.sourceVarKey).isForeachScoped()) {
			return Kind.ITERATOR_BINDING;
		}
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(variable.className)
				|| variable.methodName != null
				|| variable.targetClassName != null
				|| variable.receiverVarKey != null) {
			return Kind.METHOD_RESULT;
		}
		return variable.isAdditive ? Kind.MUTATION : Kind.WRITE;
	}

	private static @NotNull P3LookupMode lookupModeOf(@NotNull P3VariableIndex.VisibleVariable variable) {
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(variable.className)
				|| variable.methodName != null
				|| variable.targetClassName != null
				|| variable.receiverVarKey != null) {
			return P3LookupMode.CALL;
		}
		return P3LookupMode.WRITE;
	}

	private static @NotNull Kind kindOf(
			@NotNull P3ParserOperation operation,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		if (operation instanceof P3AccessOperation || operation instanceof P3IteratorBindingOperation) {
			return Kind.READ_CHAIN;
		}
		if (compatibilityInfo != null) {
			return kindOf(compatibilityInfo);
		}
		if (operation instanceof P3MutationOperation) return Kind.MUTATION;
		if (operation instanceof P3ConstructorCallOperation) return Kind.CONSTRUCTOR_CALL;
		if (operation instanceof P3CallOperation) return Kind.METHOD_RESULT;
		if (operation instanceof P3AssignmentOperation && operation.segments.size() > 1) return Kind.MUTATION;
		return Kind.WRITE;
	}

	private static @NotNull P3LookupMode lookupModeOf(
			@NotNull P3ParserOperation operation,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		if (operation instanceof P3AccessOperation || operation instanceof P3IteratorBindingOperation) {
			return P3LookupMode.READ;
		}
		if (compatibilityInfo != null) {
			return lookupModeOf(compatibilityInfo);
		}
		return operation.lookupMode;
	}

	private static @Nullable String operationSourceVarKey(@NotNull P3ParserOperation operation) {
		String sourceExpression = null;
		if (operation instanceof P3AliasOperation aliasOperation) {
			sourceExpression = aliasOperation.sourceExpression;
		} else if (operation instanceof P3CopyOperation copyOperation) {
			sourceExpression = copyOperation.sourceExpression;
		}
		if (sourceExpression == null || sourceExpression.isEmpty()) {
			return null;
		}
		return sourceExpression.startsWith("$") ? sourceExpression.substring(1) : sourceExpression;
	}

	private static @Nullable String operationMethodName(@NotNull P3ParserOperation operation) {
		if (!(operation instanceof P3CallOperation)
				&& !(operation instanceof P3ConstructorCallOperation)
				&& !(operation instanceof P3MutationOperation)) {
			return null;
		}
		if (operation.segments.isEmpty()) {
			return null;
		}
		return operation.segments.get(operation.segments.size() - 1);
	}

	private static @Nullable String operationRightHandExpression(@NotNull P3ParserOperation operation) {
		if (operation instanceof P3AssignmentOperation assignmentOperation) {
			return assignmentOperation.rightHandExpression;
		}
		return null;
	}

	private static @Nullable P3ValueEdge valueEdgeOf(@NotNull P3ParserOperation operation) {
		if (operation instanceof P3AliasOperation aliasOperation) {
			return new P3ValueEdge(P3ValueEdge.Kind.ALIAS, operation.expression, stripDollar(aliasOperation.sourceExpression), operation.startOffset);
		}
		if (operation instanceof P3CopyOperation copyOperation) {
			return new P3ValueEdge(P3ValueEdge.Kind.COPY, operation.expression, stripDollar(copyOperation.sourceExpression), operation.startOffset);
		}
		if (operation instanceof P3MutationOperation
				|| operation instanceof P3AssignmentOperation && operation.segments.size() > 1) {
			return new P3ValueEdge(P3ValueEdge.Kind.MUTATION, operation.expression, null, operation.startOffset);
		}
		if (operation instanceof P3AssignmentOperation) {
			return new P3ValueEdge(P3ValueEdge.Kind.WHOLE_VALUE, operation.expression, null, operation.startOffset);
		}
		return null;
	}

	private static @NotNull Kind kindOf(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		if (operation.kind == P3OperationFileIndex.OperationKind.ACCESS
				|| operation.kind == P3OperationFileIndex.OperationKind.ITERATOR_BINDING) {
			return Kind.READ_CHAIN;
		}
		if (compatibilityInfo != null) {
			return kindOf(compatibilityInfo);
		}
		if (operation.kind == P3OperationFileIndex.OperationKind.MUTATION) return Kind.MUTATION;
		if (operation.kind == P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL) return Kind.CONSTRUCTOR_CALL;
		if (operation.kind == P3OperationFileIndex.OperationKind.CALL) return Kind.METHOD_RESULT;
		if (operation.kind == P3OperationFileIndex.OperationKind.ASSIGNMENT && operation.segments.size() > 1) return Kind.MUTATION;
		return Kind.WRITE;
	}

	private static @NotNull P3LookupMode lookupModeOf(
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		if (operation.kind == P3OperationFileIndex.OperationKind.ACCESS
				|| operation.kind == P3OperationFileIndex.OperationKind.ITERATOR_BINDING) {
			return P3LookupMode.READ;
		}
		if (compatibilityInfo != null) {
			return lookupModeOf(compatibilityInfo);
		}
		return operation.lookupMode;
	}

	private static @Nullable String operationSourceVarKey(@NotNull P3OperationFileIndex.OperationInfo operation) {
		String sourceExpression = operation.sourceExpression;
		if (sourceExpression == null || sourceExpression.isEmpty()) {
			return null;
		}
		return sourceExpression.startsWith("$") ? sourceExpression.substring(1) : sourceExpression;
	}

	private static @Nullable P3ValueEdge valueEdgeOf(@NotNull P3OperationFileIndex.OperationInfo operation) {
		if (operation.kind == P3OperationFileIndex.OperationKind.ALIAS) {
			return new P3ValueEdge(P3ValueEdge.Kind.ALIAS, operation.expression, stripDollar(operation.sourceExpression), operation.startOffset);
		}
		if (operation.kind == P3OperationFileIndex.OperationKind.COPY) {
			return new P3ValueEdge(P3ValueEdge.Kind.COPY, operation.expression, stripDollar(operation.sourceExpression), operation.startOffset);
		}
		if (operation.kind == P3OperationFileIndex.OperationKind.MUTATION
				|| operation.kind == P3OperationFileIndex.OperationKind.ASSIGNMENT && operation.segments.size() > 1) {
			return new P3ValueEdge(P3ValueEdge.Kind.MUTATION, operation.expression, null, operation.startOffset);
		}
		if (operation.kind == P3OperationFileIndex.OperationKind.ASSIGNMENT) {
			return new P3ValueEdge(P3ValueEdge.Kind.WHOLE_VALUE, operation.expression, null, operation.startOffset);
		}
		return null;
	}

	private static @Nullable String operationMethodName(@NotNull P3OperationFileIndex.OperationInfo operation) {
		if (operation.kind != P3OperationFileIndex.OperationKind.CALL
				&& operation.kind != P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL
				&& operation.kind != P3OperationFileIndex.OperationKind.MUTATION) {
			return null;
		}
		if (operation.segments.isEmpty()) {
			return null;
		}
		return operation.segments.get(operation.segments.size() - 1);
	}

	private static @Nullable String stripDollar(@Nullable String expression) {
		if (expression == null || expression.isEmpty()) {
			return null;
		}
		return expression.startsWith("$") ? expression.substring(1) : expression;
	}

	private static @NotNull List<Integer> defaultSegmentOffsets(@NotNull List<String> segments, int offset) {
		java.util.ArrayList<Integer> result = new java.util.ArrayList<>(segments.size());
		for (int i = 0; i < segments.size(); i++) {
			result.add(offset);
		}
		return result;
	}

}
