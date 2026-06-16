package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Граф runtime-значений Parser3, построенный из operation model.
 */
public final class P3ValueGraph {
	private final @NotNull Map<String, String> iteratorValueReceivers = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> iteratorValueIds = new LinkedHashMap<>();
	private final @NotNull Map<String, List<IteratorBinding>> iteratorBindingsByContext = new LinkedHashMap<>();
	private final @NotNull List<AliasBinding> aliasBindings = new java.util.ArrayList<>();
	private final @NotNull Map<String, List<OwnerContext>> rootWriteContextsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<String, CopySource> copySourceByTarget = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> valueIdsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, ValueShape> shapesByValueId = new LinkedHashMap<>();

	private P3ValueGraph() {
	}

	public static @NotNull P3ValueGraph fromOperations(@NotNull List<P3ParserOperation> operations) {
		P3ValueGraph graph = new P3ValueGraph();
		for (P3ParserOperation operation : operations) {
			graph.apply(operation);
		}
		return graph;
	}

	public static @NotNull P3ValueGraph fromOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences
	) {
		P3ValueGraph graph = fromOperations(operations);
		for (P3VariableOccurrence occurrence : occurrences) {
			graph.applyOccurrenceShape(occurrence);
		}
		return graph;
	}

	public @NotNull ValueShape elementShape(@NotNull String receiverExpression) {
		P3ValueId receiverValueId = valueId(receiverExpression);
		P3ValueId elementValueId = elementValueId(receiverValueId);
		return shapesByValueId.getOrDefault(elementValueId, ValueShape.empty());
	}

	public @NotNull ValueShape valueShape(@NotNull String expression) {
		return shapesByValueId.getOrDefault(valueId(expression), ValueShape.empty());
	}

	public @NotNull ValueShape elementShape(
			@Nullable String ownerClass,
			@NotNull String receiverExpression
	) {
		return shapesByValueId.getOrDefault(
				elementValueId(valueId(receiverExpression, ownerClass, false)),
				ValueShape.empty());
	}

	public @NotNull ValueShape iteratorValueShape(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		P3ValueId valueId = selectedIteratorValueId(iteratorContextKey(ownerClass, ownerMethod, valueName));
		if (valueId == null) return ValueShape.empty();
		return shapesByValueId.getOrDefault(valueId, ValueShape.empty());
	}

	public @NotNull ValueShape iteratorValueShape(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName,
			int bindingOffset
	) {
		P3ValueId valueId = selectedIteratorValueId(iteratorContextKey(ownerClass, ownerMethod, valueName), bindingOffset);
		if (valueId == null) return ValueShape.empty();
		return shapesByValueId.getOrDefault(valueId, ValueShape.empty());
	}

	public @Nullable String iteratorReceiverExpression(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		IteratorBinding binding = selectedIteratorBinding(iteratorContextKey(ownerClass, ownerMethod, valueName));
		if (binding != null) return binding.receiverExpression;
		return iteratorValueReceivers.get(iteratorContextKey(ownerClass, ownerMethod, valueName));
	}

	public @Nullable String iteratorReceiverExpression(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName,
			int bindingOffset
	) {
		IteratorBinding binding = selectedIteratorBinding(iteratorContextKey(ownerClass, ownerMethod, valueName), bindingOffset);
		if (binding != null) return binding.receiverExpression;
		return iteratorReceiverExpression(ownerClass, ownerMethod, valueName);
	}

	public int iteratorReceiverResolveOffset(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		IteratorBinding binding = selectedIteratorBinding(iteratorContextKey(ownerClass, ownerMethod, valueName));
		return binding != null ? binding.receiverResolveOffset : -1;
	}

	public int iteratorReceiverResolveOffset(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName,
			int bindingOffset
	) {
		IteratorBinding binding = selectedIteratorBinding(iteratorContextKey(ownerClass, ownerMethod, valueName), bindingOffset);
		return binding != null ? binding.receiverResolveOffset : iteratorReceiverResolveOffset(ownerClass, ownerMethod, valueName);
	}

	public @NotNull P3ValueId iteratorValueId(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		P3ValueId valueId = selectedIteratorValueId(iteratorContextKey(ownerClass, ownerMethod, valueName));
		if (valueId != null) return valueId;
		return P3ValueId.of("missing-iterator:" + valueName);
	}

	public @NotNull P3ValueId valueId(@NotNull String expression) {
		return valueId(expression, null, false);
	}

	public @NotNull P3ValueId valueId(
			@NotNull String expression,
			@Nullable String ownerClass,
			boolean ownerMethodHasLocals
	) {
		return valueId(expression, ownerClass, null, ownerMethodHasLocals);
	}

	private @NotNull P3ValueId valueId(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals
	) {
		String canonical = canonicalAliasExpression(
				canonicalReceiverExpression(expression, ownerClass, ownerMethodHasLocals),
				ownerClass,
				ownerMethod);
		return valueIdsByExpression.computeIfAbsent(canonical, P3ValueGraph::newExpressionValueId);
	}

	private void apply(@NotNull P3ParserOperation operation) {
		if (operation instanceof P3AliasOperation aliasOperation) {
			registerAlias(aliasOperation);
			return;
		}
		if (operation instanceof P3CopyOperation copyOperation) {
			registerCopy(copyOperation);
			return;
		}
		if (operation instanceof P3IteratorBindingOperation iteratorOperation) {
			registerIteratorBinding(iteratorOperation);
			return;
		}
		if (operation instanceof P3AssignmentOperation && operation.segments.size() == 1) {
			registerRootWriteContext(operation);
			applyRootWrite(operation);
			return;
		}
		if (operation instanceof P3AssignmentOperation && operation.segments.size() > 1) {
			applyNestedWrite(operation);
			return;
		}
		if (operation instanceof P3AccessOperation && operation.segments.size() > 1) {
			applyNestedRead(operation);
		}
	}

	private void applyOccurrenceShape(@NotNull P3VariableOccurrence occurrence) {
		if (occurrence.lookupMode != P3LookupMode.WRITE) return;
		if (occurrence.segments.size() == 1) {
			applyRootOccurrenceShape(occurrence);
			return;
		}
		P3ResolvedShape pathShape = resolvedShapeForOccurrencePath(occurrence);
		if (!hasResolvedShapeDetails(pathShape)) return;
		String rootSegment = occurrence.segments.get(0);
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(occurrence.ownerClass, occurrence.ownerMethod, rootSegment),
				occurrence.offset);
		if (iteratorValueId != null) {
			shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
					.addResolvedPath(
							occurrence.segments.subList(1, occurrence.segments.size()),
							occurrence.segmentOffsets.subList(1, occurrence.segmentOffsets.size()),
							occurrence.offset,
							false,
							pathShape);
			return;
		}

		String rootExpression = canonicalAliasExpression(
				canonicalReceiverExpression("$" + rootSegment, occurrence.ownerClass, false),
				occurrence.ownerClass,
				occurrence.ownerMethod);
		P3ValueId rootValueId = valueIdsByExpression.computeIfAbsent(rootExpression, P3ValueGraph::newExpressionValueId);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.addResolvedPath(
						occurrence.segments.subList(1, occurrence.segments.size()),
						occurrence.segmentOffsets.subList(1, occurrence.segmentOffsets.size()),
						occurrence.offset,
						occurrence.kind == P3VariableOccurrence.Kind.READ_CHAIN,
						pathShape);
	}

	private void applyRootOccurrenceShape(@NotNull P3VariableOccurrence occurrence) {
		if (occurrence.shape.hashKeys == null || occurrence.shape.hashKeys.isEmpty()) {
			return;
		}
		String rootSegment = occurrence.segments.get(0);
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(occurrence.ownerClass, occurrence.ownerMethod, rootSegment),
				occurrence.offset);
		if (iteratorValueId != null) {
			shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
					.mergeHashKeys(occurrence.shape.hashKeys);
			return;
		}

		String rootExpression = canonicalAliasExpression(
				canonicalReceiverExpression("$" + rootSegment, occurrence.ownerClass, false),
				occurrence.ownerClass,
				occurrence.ownerMethod);
		P3ValueId rootValueId = valueIdsByExpression.computeIfAbsent(rootExpression, P3ValueGraph::newExpressionValueId);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.mergeHashKeys(occurrence.shape.hashKeys);
	}

	private static @NotNull P3ResolvedShape resolvedShapeForOccurrencePath(@NotNull P3VariableOccurrence occurrence) {
		if (occurrence.shape.hashKeys == null || occurrence.shape.hashKeys.isEmpty()) {
			return occurrence.shape;
		}
		Map<String, P3HashEntry> currentKeys = occurrence.shape.hashKeys;
		P3HashEntry currentEntry = null;
		for (int i = 1; i < occurrence.segments.size(); i++) {
			currentEntry = currentKeys.get(occurrence.segments.get(i));
			if (currentEntry == null) {
				return occurrence.shape;
			}
			currentKeys = currentEntry.nestedKeys;
			if (currentKeys == null && i < occurrence.segments.size() - 1) {
				return occurrence.shape;
			}
		}
		return currentEntry != null ? P3ResolvedShape.fromHashEntry(currentEntry) : occurrence.shape;
	}

	private static boolean hasResolvedShapeDetails(@NotNull P3ResolvedShape shape) {
		if (shape.hashKeys != null && !shape.hashKeys.isEmpty()) return true;
		if (shape.columns != null && !shape.columns.isEmpty()) return true;
		if (shape.sourceVarKey != null && !shape.sourceVarKey.isEmpty()) return true;
		if (shape.methodName != null && !shape.methodName.isEmpty()) return true;
		if (shape.targetClassName != null && !shape.targetClassName.isEmpty()) return true;
		if (shape.receiverVarKey != null && !shape.receiverVarKey.isEmpty()) return true;
		String className = shape.className;
		return className != null
				&& !className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
	}

	private void registerAlias(@NotNull P3AliasOperation operation) {
		if (operation.sourceExpression == null || operation.sourceExpression.isEmpty()) return;
		String target = canonicalReceiverExpression(operation.expression, operation.ownerClass, false);
		String source = canonicalAliasExpression(
				canonicalReceiverExpression(operation.sourceExpression, operation.ownerClass, false),
				operation.ownerClass,
				operation.ownerMethod);
		P3ValueId sourceId = valueIdsByExpression.computeIfAbsent(source, P3ValueGraph::newExpressionValueId);
		aliasBindings.add(new AliasBinding(operation.ownerClass, operation.ownerMethod, target, source));
		valueIdsByExpression.put(target, sourceId);
		aliasNestedExpressions(target, source, sourceId);
	}

	private void registerCopy(@NotNull P3CopyOperation operation) {
		String target = canonicalReceiverExpression(operation.expression, operation.ownerClass, false);
		String source = operation.sourceExpression != null && !operation.sourceExpression.isEmpty()
				? canonicalAliasExpression(
						canonicalReceiverExpression(operation.sourceExpression, operation.ownerClass, false),
						operation.ownerClass,
						operation.ownerMethod)
				: "";
		P3ValueId targetId = newCopyValueId(target, operation.startOffset);
		valueIdsByExpression.put(target, targetId);
		if (source.isEmpty()) return;

		copySourceByTarget.put(target, new CopySource(source, operation.startOffset));
		P3ValueId sourceId = valueIdsByExpression.computeIfAbsent(source, P3ValueGraph::newExpressionValueId);
		copyShape(sourceId, targetId);
		copyElementShape(sourceId, targetId);
		Map<String, P3ValueId> snapshot = new LinkedHashMap<>(valueIdsByExpression);
		for (Map.Entry<String, P3ValueId> entry : snapshot.entrySet()) {
			String expression = entry.getKey();
			if (!expression.startsWith(source + ".")) continue;
			String targetExpression = target + expression.substring(source.length());
			P3ValueId targetExpressionId = newCopyValueId(targetExpression, operation.startOffset);
			valueIdsByExpression.put(targetExpression, targetExpressionId);
			copyShape(entry.getValue(), targetExpressionId);
			copyElementShape(entry.getValue(), targetExpressionId);
		}
	}

	private void registerIteratorBinding(@NotNull P3IteratorBindingOperation operation) {
		if (operation.valueParameterName == null || operation.valueParameterName.isEmpty()) return;
		String receiverExpression = canonicalReceiverExpression(
				operation.receiverExpression,
				operation.ownerClass,
				operation.ownerMethodHasLocals);
		P3ValueId receiverValueId = valueId(
				receiverExpression,
				operation.ownerClass,
				operation.ownerMethod,
				operation.ownerMethodHasLocals);
		P3ValueId iteratorValueId = elementValueId(receiverValueId);
		String contextKey = iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.valueParameterName);
		iteratorValueReceivers.put(contextKey, receiverExpression);
		iteratorValueIds.put(contextKey, iteratorValueId);
		iteratorBindingsByContext.computeIfAbsent(contextKey, ignored -> new java.util.ArrayList<>())
				.add(new IteratorBinding(receiverExpression, iteratorValueId, operation.startOffset));
	}

	private void applyNestedWrite(@NotNull P3ParserOperation operation) {
		P3ValueId iteratorValueId = iteratorValueIds.get(
				iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.root));
		if (iteratorValueId == null) {
			applyDirectNestedWrite(operation);
			return;
		}

		shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
				.addRealPath(
						operation.segments.subList(1, operation.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						operationValueShape(operation));
	}

	private void applyRootWrite(@NotNull P3ParserOperation operation) {
		resetAssignedExpressionValue(operation);
	}

	private void registerRootWriteContext(@NotNull P3ParserOperation operation) {
		String expression = canonicalReceiverExpression(operation.expression, operation.ownerClass, false);
		rootWriteContextsByExpression.computeIfAbsent(expression, ignored -> new java.util.ArrayList<>())
				.add(new OwnerContext(operation.ownerClass, operation.ownerMethod));
	}

	private void applyDirectNestedWrite(@NotNull P3ParserOperation operation) {
		if (operation.segments.size() <= 1) return;
		String rootExpression = canonicalAliasExpression(
				canonicalReceiverExpression("$" + operation.root, operation.ownerClass, false),
				operation.ownerClass,
				operation.ownerMethod);
		resetAssignedExpressionValue(operation);
		P3ValueId rootValueId = valueIdsByExpression.computeIfAbsent(rootExpression, P3ValueGraph::newExpressionValueId);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.replaceRealPath(
						operation.segments.subList(1, operation.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						operationValueShape(operation));
		applyDirectNestedExpressionShapes(operation, rootExpression);
		propagateDirectWriteToCopies(operation, rootExpression);
	}

	private void resetAssignedExpressionValue(@NotNull P3ParserOperation operation) {
		if (!(operation instanceof P3AssignmentOperation)) return;
		String operationExpression = canonicalAliasExpression(
				canonicalReceiverExpression(operation.expression, operation.ownerClass, false),
				operation.ownerClass,
				operation.ownerMethod);
		P3ValueId resetValueId = newResetValueId(operationExpression, operation.startOffset);
		valueIdsByExpression.put(operationExpression, resetValueId);
		shapesByValueId.put(resetValueId, new ValueShape());
	}

	private void applyDirectNestedExpressionShapes(
			@NotNull P3ParserOperation operation,
			@NotNull String rootExpression
	) {
		StringBuilder expression = new StringBuilder(rootExpression);
		for (int i = 1; i < operation.segments.size(); i++) {
			expression.append('.').append(operation.segments.get(i));
			String currentExpression = canonicalAliasExpression(
					expression.toString(),
					operation.ownerClass,
					operation.ownerMethod);
			P3ValueId valueId = valueIdsByExpression.computeIfAbsent(currentExpression, P3ValueGraph::newExpressionValueId);
			if (i < operation.segments.size() - 1) {
				shapesByValueId.computeIfAbsent(valueId, ignored -> new ValueShape())
						.addRealPath(
								operation.segments.subList(i + 1, operation.segments.size()),
								operation.segmentOffsets.subList(i + 1, operation.segmentOffsets.size()),
								operation.startOffset,
								operationValueShape(operation));
			}
		}
	}

	private void propagateDirectWriteToCopies(
			@NotNull P3ParserOperation operation,
			@NotNull String rootExpression
	) {
		String operationExpression = canonicalAliasExpression(
				canonicalReceiverExpression(operation.expression, operation.ownerClass, false),
				operation.ownerClass,
				operation.ownerMethod);
		for (Map.Entry<String, CopySource> entry : copySourceByTarget.entrySet()) {
			CopySource copySource = entry.getValue();
			if (operation.startOffset <= copySource.offset) continue;
			if (!operationExpression.startsWith(copySource.source + ".")) continue;
			String suffix = operationExpression.substring(copySource.source.length());
			if (copySource.isResetPrefix(suffix)) continue;
			if (isWholeValueReset(operation)) {
				copySource.addResetPrefix(suffix);
				continue;
			}
			String targetExpression = entry.getKey() + suffix;
			applyCopiedNestedWrite(operation, targetExpression);
		}
	}

	private void applyCopiedNestedWrite(
			@NotNull P3ParserOperation operation,
			@NotNull String targetExpression
	) {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(
				targetExpression.startsWith("$") ? targetExpression.substring(1) : targetExpression);
		if (expression.segments.size() <= 1) return;
		P3ValueId rootValueId = valueIdsByExpression.computeIfAbsent("$" + expression.root, P3ValueGraph::newExpressionValueId);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.addRealPath(
						expression.segments.subList(1, expression.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						operationValueShape(operation));
		StringBuilder current = new StringBuilder("$").append(expression.root);
		for (int i = 1; i < expression.segments.size(); i++) {
			current.append('.').append(expression.segments.get(i));
			P3ValueId valueId = valueIdsByExpression.computeIfAbsent(current.toString(), P3ValueGraph::newExpressionValueId);
			if (i < expression.segments.size() - 1) {
				shapesByValueId.computeIfAbsent(valueId, ignored -> new ValueShape())
						.addRealPath(
								expression.segments.subList(i + 1, expression.segments.size()),
								operation.segmentOffsets.subList(i + 1, operation.segmentOffsets.size()),
								operation.startOffset,
								operationValueShape(operation));
			}
		}
	}

	private static boolean isWholeValueReset(@NotNull P3ParserOperation operation) {
		if (!(operation instanceof P3AssignmentOperation) || operation.segments.size() <= 1) {
			return false;
		}
		if (operation.segments.size() == 2) return true;
		if (operation.valueShape == null) return false;
		return "hash".equals(operation.valueShape.className)
				|| "array".equals(operation.valueShape.className)
				|| "table".equals(operation.valueShape.className);
	}

	private static @Nullable P3OperationValueShape operationValueShape(@NotNull P3ParserOperation operation) {
		if (operation.valueShape == null) return null;
		String sourceVarKey = operation.valueShape.sourceVarKey;
		if (sourceVarKey != null
				&& !sourceVarKey.isEmpty()
				&& !P3SourceRef.fromLegacy(sourceVarKey).isSnapshot()) {
			sourceVarKey = P3VariableEffectiveShape.encodeHashSourceAtOffset(sourceVarKey, operation.startOffset);
		}
		if (Objects.equals(sourceVarKey, operation.valueShape.sourceVarKey)) {
			return operation.valueShape;
		}
		return new P3OperationValueShape(
				operation.valueShape.className,
				operation.valueShape.columns,
				operation.valueShape.columnShape,
				sourceVarKey,
				operation.valueShape.methodName,
				operation.valueShape.targetClassName,
				operation.valueShape.receiverVarKey);
	}

	private void applyNestedRead(@NotNull P3ParserOperation operation) {
		P3ValueId iteratorValueId = iteratorValueIds.get(
				iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.root));
		if (iteratorValueId == null) return;

		shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
				.addSyntheticPath(
						operation.segments.subList(1, operation.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						null);
	}

	private void aliasNestedExpressions(
			@NotNull String target,
			@NotNull String source,
			@NotNull P3ValueId sourceId
	) {
		valueIdsByExpression.put(target, sourceId);
		Map<String, P3ValueId> snapshot = new LinkedHashMap<>(valueIdsByExpression);
		for (Map.Entry<String, P3ValueId> entry : snapshot.entrySet()) {
			String expression = entry.getKey();
			if (!expression.startsWith(source + ".")) continue;
			String targetExpression = target + expression.substring(source.length());
			valueIdsByExpression.put(targetExpression, entry.getValue());
		}
	}

	private @NotNull String canonicalAliasExpression(@NotNull String expression) {
		return canonicalAliasExpression(expression, null, null);
	}

	private @NotNull String canonicalAliasExpression(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		String bestTarget = null;
		String bestSource = null;
		for (AliasBinding binding : aliasBindings) {
			if (!Objects.equals(ownerClass, binding.ownerClass)
					|| !Objects.equals(ownerMethod, binding.ownerMethod)) {
				continue;
			}
			String target = binding.target;
			if (expression.equals(target) || expression.startsWith(target + ".")) {
				if (bestTarget == null || target.length() > bestTarget.length()) {
					bestTarget = target;
					bestSource = binding.source;
				}
			}
		}
		if ((bestTarget == null || bestSource == null) && ownerMethod == null) {
			AliasBinding binding = uniqueOwnerMethodAliasBinding(expression, ownerClass);
			if (binding != null) {
				bestTarget = binding.target;
				bestSource = binding.source;
			}
		}
		if (bestTarget == null || bestSource == null) return expression;
		return bestSource + expression.substring(bestTarget.length());
	}

	private @Nullable AliasBinding uniqueOwnerMethodAliasBinding(
			@NotNull String expression,
			@Nullable String ownerClass
	) {
		String bestTarget = null;
		AliasBinding bestBinding = null;
		boolean ambiguous = false;
		for (AliasBinding binding : aliasBindings) {
			if (!Objects.equals(ownerClass, binding.ownerClass)) {
				continue;
			}
			String target = binding.target;
			if (!expression.equals(target) && !expression.startsWith(target + ".")) {
				continue;
			}
			if (hasDifferentMethodRootWrite(target, binding)) {
				continue;
			}
			if (bestTarget == null || target.length() > bestTarget.length()) {
				bestTarget = target;
				bestBinding = binding;
				ambiguous = false;
				continue;
			}
			if (target.length() == bestTarget.length()
					&& (!Objects.equals(bestBinding.source, binding.source)
					|| !Objects.equals(bestBinding.ownerMethod, binding.ownerMethod))) {
				ambiguous = true;
			}
		}
		return ambiguous ? null : bestBinding;
	}

	private boolean hasDifferentMethodRootWrite(
			@NotNull String target,
			@NotNull AliasBinding binding
	) {
		List<OwnerContext> writeContexts = rootWriteContextsByExpression.get(target);
		if (writeContexts == null || writeContexts.isEmpty()) return false;
		for (OwnerContext writeContext : writeContexts) {
			if (!Objects.equals(writeContext.ownerClass, binding.ownerClass)
					|| !Objects.equals(writeContext.ownerMethod, binding.ownerMethod)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull P3ValueId newExpressionValueId(@NotNull String expression) {
		return P3ValueId.of("graph:" + expression);
	}

	private static @NotNull P3ValueId newCopyValueId(@NotNull String expression, int offset) {
		return P3ValueId.of("copy:" + expression + "@" + offset);
	}

	private static @NotNull P3ValueId newResetValueId(@NotNull String expression, int offset) {
		return P3ValueId.of("reset:" + expression + "@" + offset);
	}

	private static @NotNull P3ValueId elementValueId(@NotNull P3ValueId receiverValueId) {
		return P3ValueId.of(receiverValueId.key + ".*");
	}

	private void copyElementShape(@NotNull P3ValueId sourceValueId, @NotNull P3ValueId targetValueId) {
		ValueShape sourceShape = shapesByValueId.get(elementValueId(sourceValueId));
		if (sourceShape != null) {
			shapesByValueId.put(elementValueId(targetValueId), sourceShape.copy());
		}
	}

	private void copyShape(@NotNull P3ValueId sourceValueId, @NotNull P3ValueId targetValueId) {
		ValueShape sourceShape = shapesByValueId.get(sourceValueId);
		if (sourceShape != null) {
			shapesByValueId.put(targetValueId, sourceShape.copy());
		}
	}

	private static @NotNull String iteratorContextKey(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		return Objects.toString(ownerClass, "") + '\u0001'
				+ Objects.toString(ownerMethod, "") + '\u0001'
				+ valueName;
	}

	private @Nullable P3ValueId selectedIteratorValueId(@NotNull String contextKey) {
		IteratorBinding binding = selectedIteratorBinding(contextKey);
		if (binding != null) return binding.valueId;
		return iteratorValueIds.get(contextKey);
	}

	private @Nullable P3ValueId selectedIteratorValueId(@NotNull String contextKey, int bindingOffset) {
		IteratorBinding binding = selectedIteratorBinding(contextKey, bindingOffset);
		if (binding != null) return binding.valueId;
		return selectedIteratorValueId(contextKey);
	}

	private @Nullable IteratorBinding selectedIteratorBinding(@NotNull String contextKey) {
		List<IteratorBinding> bindings = iteratorBindingsByContext.get(contextKey);
		if (bindings == null || bindings.isEmpty()) return null;
		return bindings.get(bindings.size() - 1);
	}

	private @Nullable IteratorBinding selectedIteratorBinding(@NotNull String contextKey, int bindingOffset) {
		List<IteratorBinding> bindings = iteratorBindingsByContext.get(contextKey);
		if (bindings == null || bindings.isEmpty()) return null;
		IteratorBinding best = null;
		for (IteratorBinding binding : bindings) {
			if (binding.receiverResolveOffset > bindingOffset) continue;
			if (best == null || binding.receiverResolveOffset > best.receiverResolveOffset) {
				best = binding;
			}
		}
		return best;
	}

	private static @Nullable P3OperationValueShape valueShapeFromResolvedShape(@NotNull P3ResolvedShape shape) {
		if (!hasResolvedShapeDetails(shape)) return null;
		return new P3OperationValueShape(
				shape.className != null && !shape.className.isEmpty()
						? shape.className
						: P3VariableFileIndex.UNKNOWN_TYPE,
				shape.columns,
				shape.columnShape,
				shape.sourceVarKey,
				shape.methodName,
				shape.targetClassName,
				shape.receiverVarKey);
	}

	private static @Nullable P3OperationValueShape valueShapeFromHashEntry(@NotNull P3HashEntry entry) {
		if (P3VariableFileIndex.UNKNOWN_TYPE.equals(entry.className)
				&& (entry.columns == null || entry.columns.isEmpty())
				&& entry.columnShape == null
				&& entry.sourceVarKey == null
				&& entry.methodName == null
				&& entry.targetClassName == null
				&& entry.receiverVarKey == null) {
			return null;
		}
		return new P3OperationValueShape(
				entry.className,
				entry.columns,
				entry.columnShape,
				entry.sourceVarKey,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey);
	}

	private static @NotNull String canonicalReceiverExpression(
			@NotNull String expression,
			@Nullable String ownerClass,
			boolean ownerMethodHasLocals
	) {
		String normalized = normalizeReceiverExpression(expression);
		if (ownerClass == null) {
			if (normalized.startsWith("$self.")) {
				return "$" + normalized.substring("$self.".length());
			}
			if (normalized.startsWith("$MAIN:")) {
				return "$" + normalized.substring("$MAIN:".length());
			}
		}
		if (ownerClass != null && !ownerMethodHasLocals && normalized.startsWith("$self.")) {
			return "$" + normalized.substring("$self.".length());
		}
		return normalized;
	}

	private static @NotNull String normalizeReceiverExpression(@NotNull String expression) {
		return expression.startsWith("$") ? expression : "$" + expression;
	}

	public static final class ValueShape {
		private final @NotNull Map<String, KeyInfo> keys = new LinkedHashMap<>();

		private static @NotNull ValueShape empty() {
			return new ValueShape();
		}

		private @NotNull ValueShape copy() {
			ValueShape copy = new ValueShape();
			for (Map.Entry<String, KeyInfo> entry : keys.entrySet()) {
				copy.keys.put(entry.getKey(), entry.getValue().copy());
			}
			return copy;
		}

		private void addRealKey(@NotNull String key, int offset) {
			ensureKey(key, offset, false);
		}

		private void addSyntheticKey(@NotNull String key, int offset) {
			ensureKey(key, offset, true);
		}

		private void addRealPath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				@Nullable P3OperationValueShape valueShape
		) {
			addPath(path, offsets, fallbackOffset, false, valueShape);
		}

		private void replaceRealPath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				@Nullable P3OperationValueShape valueShape
		) {
			replacePath(path, offsets, fallbackOffset, false, valueShape);
		}

		private void addSyntheticPath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				@Nullable P3OperationValueShape valueShape
		) {
			addPath(path, offsets, fallbackOffset, true, valueShape);
		}

		private void addResolvedPath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				boolean synthetic,
				@NotNull P3ResolvedShape shape
		) {
			if (path.isEmpty()) return;
			String key = path.get(0);
			if (key == null || key.isEmpty()) return;
			int offset = !offsets.isEmpty() ? offsets.get(0) : fallbackOffset;
			if (path.size() == 1) {
				KeyInfo info = ensureKey(key, offset, synthetic, valueShapeFromResolvedShape(shape));
				info.nested.mergeHashKeys(shape.hashKeys);
				return;
			}
			KeyInfo info = ensureKey(key, offset, synthetic, null);
			info.nested.addResolvedPath(
					path.subList(1, path.size()),
					offsets.size() > 1 ? offsets.subList(1, offsets.size()) : List.of(),
					fallbackOffset,
					synthetic,
					shape);
		}

		private void mergeHashKeys(@Nullable Map<String, P3HashEntry> hashKeys) {
			if (hashKeys == null || hashKeys.isEmpty()) return;
			for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
				P3HashEntry hashEntry = entry.getValue();
				if (hashEntry == null) continue;
				KeyInfo info = ensureKey(
						entry.getKey(),
						hashEntry.offset,
						hashEntry.syntheticReadChain,
						valueShapeFromHashEntry(hashEntry));
				info.nested.mergeHashKeys(hashEntry.nestedKeys);
			}
		}

		private void addPath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				boolean synthetic,
				@Nullable P3OperationValueShape valueShape
		) {
			if (path.isEmpty()) return;
			String key = path.get(0);
			if (key == null || key.isEmpty()) return;
			int offset = !offsets.isEmpty() ? offsets.get(0) : fallbackOffset;
			KeyInfo info = ensureKey(key, offset, synthetic, path.size() == 1 ? valueShape : null);
			if (path.size() > 1) {
				info.nested.addPath(
						path.subList(1, path.size()),
						offsets.size() > 1 ? offsets.subList(1, offsets.size()) : List.of(),
						fallbackOffset,
						synthetic,
						valueShape);
			}
		}

		private void replacePath(
				@NotNull List<String> path,
				@NotNull List<Integer> offsets,
				int fallbackOffset,
				boolean synthetic,
				@Nullable P3OperationValueShape valueShape
		) {
			if (path.isEmpty()) return;
			String key = path.get(0);
			if (key == null || key.isEmpty()) return;
			int offset = !offsets.isEmpty() ? offsets.get(0) : fallbackOffset;
			if (path.size() == 1) {
				keys.put(key, new KeyInfo(key, offset, synthetic, valueShape, new ValueShape()));
				return;
			}
			KeyInfo info = ensureKey(key, offset, synthetic, null);
			info.nested.replacePath(
					path.subList(1, path.size()),
					offsets.size() > 1 ? offsets.subList(1, offsets.size()) : List.of(),
					fallbackOffset,
					synthetic,
					valueShape);
		}

		private @NotNull KeyInfo ensureKey(@NotNull String key, int offset, boolean synthetic) {
			return ensureKey(key, offset, synthetic, null);
		}

		private @NotNull KeyInfo ensureKey(
				@NotNull String key,
				int offset,
				boolean synthetic,
				@Nullable P3OperationValueShape valueShape
		) {
			KeyInfo existing = keys.get(key);
			if (existing == null) {
				KeyInfo created = new KeyInfo(key, offset, synthetic, valueShape, new ValueShape());
				keys.put(key, created);
				return created;
			}
			if (!synthetic) {
				KeyInfo updated = new KeyInfo(
						key,
						offset,
						false,
						valueShape != null ? valueShape : existing.valueShape,
						existing.nested);
				keys.put(key, updated);
				return updated;
			}
			return existing;
		}

		public boolean hasKey(@NotNull String key) {
			return keys.containsKey(key);
		}

		public @Nullable KeyInfo key(@NotNull String key) {
			return keys.get(key);
		}

		public @NotNull java.util.Set<String> keyNames() {
			return keys.keySet();
		}

		public boolean isEmpty() {
			return keys.isEmpty();
		}

		public @Nullable Map<String, P3HashEntry> toHashKeys(@Nullable VirtualFile file) {
			if (keys.isEmpty()) return null;
			Map<String, P3HashEntry> result = new LinkedHashMap<>(keys.size());
			for (Map.Entry<String, KeyInfo> entry : keys.entrySet()) {
				result.put(entry.getKey(), entry.getValue().toHashEntry(file));
			}
			return result;
		}
	}

	public static final class KeyInfo {
		public final @NotNull String name;
		public final int offset;
		public final boolean synthetic;
		private final @Nullable P3OperationValueShape valueShape;
		private final @NotNull ValueShape nested;

		private KeyInfo(
				@NotNull String name,
				int offset,
				boolean synthetic,
				@Nullable P3OperationValueShape valueShape,
				@NotNull ValueShape nested
		) {
			this.name = name;
			this.offset = offset;
			this.synthetic = synthetic;
			this.valueShape = valueShape;
			this.nested = nested;
		}

		public @NotNull ValueShape nested() {
			return nested;
		}

		private @NotNull KeyInfo copy() {
			return new KeyInfo(name, offset, synthetic, valueShape, nested.copy());
		}

		private @NotNull P3HashEntry toHashEntry(@Nullable VirtualFile file) {
			Map<String, P3HashEntry> nestedKeys = nested.toHashKeys(file);
			String className = valueShape != null
					? valueShape.className
					: (nestedKeys != null && !nestedKeys.isEmpty()
							? "hash"
							: P3VariableFileIndex.UNKNOWN_TYPE);
			return new P3HashEntry(
					className,
					valueShape != null ? valueShape.columns : null,
					valueShape != null ? valueShape.columnShape : null,
					nestedKeys,
					offset,
					file,
					valueShape != null ? valueShape.sourceVarKey : null,
					valueShape != null ? valueShape.methodName : null,
					valueShape != null ? valueShape.targetClassName : null,
					valueShape != null ? valueShape.receiverVarKey : null,
					synthetic);
		}
	}

	private static final class CopySource {
		private final @NotNull String source;
		private final int offset;
		private final @NotNull java.util.List<String> resetPrefixes = new java.util.ArrayList<>();

		private CopySource(@NotNull String source, int offset) {
			this.source = source;
			this.offset = offset;
		}

		private boolean isResetPrefix(@NotNull String suffix) {
			for (String resetPrefix : resetPrefixes) {
				if (suffix.equals(resetPrefix) || suffix.startsWith(resetPrefix + ".")) {
					return true;
				}
			}
			return false;
		}

		private void addResetPrefix(@NotNull String suffix) {
			if (!suffix.isEmpty() && !resetPrefixes.contains(suffix)) {
				resetPrefixes.add(suffix);
			}
		}
	}

	private static final class IteratorBinding {
		private final @NotNull String receiverExpression;
		private final @NotNull P3ValueId valueId;
		private final int receiverResolveOffset;

		private IteratorBinding(
				@NotNull String receiverExpression,
				@NotNull P3ValueId valueId,
				int receiverResolveOffset
		) {
			this.receiverExpression = receiverExpression;
			this.valueId = valueId;
			this.receiverResolveOffset = receiverResolveOffset;
		}
	}

	private static final class AliasBinding {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;
		private final @NotNull String target;
		private final @NotNull String source;

		private AliasBinding(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String target,
				@NotNull String source
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.target = target;
			this.source = source;
		}
	}

	private static final class OwnerContext {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;

		private OwnerContext(
				@Nullable String ownerClass,
				@Nullable String ownerMethod
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
		}
	}
}
