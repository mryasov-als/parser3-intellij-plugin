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
	private final int resolutionOffset;
	private final @NotNull Map<String, String> iteratorValueReceivers = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> iteratorValueIds = new LinkedHashMap<>();
	private final @NotNull Map<String, List<IteratorBinding>> iteratorBindingsByContext = new LinkedHashMap<>();
	private final @NotNull Map<AliasBindingKey, AliasBinding> aliasBindings =
			new LinkedHashMap<>();
	private final @NotNull Map<String, List<OwnerContext>> rootWriteContextsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<String, CopySource> copySourceByTarget = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> valueIdsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, ValueShape> shapesByValueId = new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, P3ResolvedShape> resolvedShapesByValueId =
			new LinkedHashMap<>();

	private P3ValueGraph(int resolutionOffset) {
		this.resolutionOffset = resolutionOffset;
	}

	public static @NotNull P3ValueGraph fromOperations(@NotNull List<P3ParserOperation> operations) {
		P3ValueGraph graph = new P3ValueGraph(Integer.MAX_VALUE);
		for (P3ParserOperation operation : operations) {
			graph.apply(operation);
		}
		return graph;
	}

	public static @NotNull P3ValueGraph fromOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences
	) {
		return fromOperations(operations, occurrences, Integer.MAX_VALUE);
	}

	public static @NotNull P3ValueGraph fromOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences,
			int resolutionOffset
	) {
		P3ValueGraph graph = new P3ValueGraph(resolutionOffset);
		for (P3ParserOperation operation : operations) {
			graph.apply(operation);
		}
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

	public @NotNull P3ResolvedShape valueResolvedShape(@NotNull String expression) {
		return resolvedShape(valueId(expression));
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

	public @NotNull P3ResolvedShape iteratorResolvedShape(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName
	) {
		P3ValueId valueId = selectedIteratorValueId(
				iteratorContextKey(ownerClass, ownerMethod, valueName));
		return valueId != null
				? resolvedShape(valueId)
				: unknownResolvedShape();
	}

	public @NotNull P3ResolvedShape iteratorResolvedShape(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String valueName,
			int bindingOffset
	) {
		P3ValueId valueId = selectedIteratorValueId(
				iteratorContextKey(ownerClass, ownerMethod, valueName),
				bindingOffset);
		return valueId != null
				? resolvedShape(valueId)
				: unknownResolvedShape();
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
		String receiver = canonicalReceiverExpression(
				expression,
				ownerClass,
				ownerMethodHasLocals);
		P3ValueId aliasValueId = exactAliasValueId(receiver, ownerClass, ownerMethod);
		if (aliasValueId != null) return aliasValueId;
		P3ValueId directValueId = valueIdsByExpression.get(receiver);
		if (directValueId != null) return directValueId;
		String canonical = canonicalAliasExpression(
				receiver,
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
				occurrence.bindingOffset);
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
		String rootSegment = occurrence.segments.get(0);
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(occurrence.ownerClass, occurrence.ownerMethod, rootSegment),
				occurrence.bindingOffset);
		if (iteratorValueId != null) {
			mergeResolvedShape(iteratorValueId, occurrence.shape);
			if (occurrence.shape.hashKeys == null
					|| occurrence.shape.hashKeys.isEmpty()) {
				return;
			}
			shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
					.mergeHashKeys(occurrence.shape.hashKeys);
			return;
		}
		if (occurrence.shape.hashKeys == null || occurrence.shape.hashKeys.isEmpty()) {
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
		P3ValueId sourceId = sourceValueId(
				operation.sourceExpression,
				source,
				operation.ownerClass,
				operation.ownerMethod,
				operation.startOffset);
		Map<String, P3ValueId> sourceDescendants =
				snapshotDescendantValueIds(source);
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				target);
		AliasBinding binding = new AliasBinding(
				operation.ownerClass,
				operation.ownerMethod,
				target,
				source,
				sourceId);
		aliasBindings.put(AliasBindingKey.from(binding), binding);
		valueIdsByExpression.put(target, sourceId);
		aliasNestedExpressions(
				target,
				source,
				sourceId,
				sourceDescendants);
		rebindActiveBinding(operation, sourceId);
	}

	private void registerCopy(@NotNull P3CopyOperation operation) {
		String target = canonicalReceiverExpression(operation.expression, operation.ownerClass, false);
		String source = operation.sourceExpression != null && !operation.sourceExpression.isEmpty()
				? canonicalAliasExpression(
						canonicalReceiverExpression(operation.sourceExpression, operation.ownerClass, false),
						operation.ownerClass,
						operation.ownerMethod)
				: "";
		P3ValueId sourceId = source.isEmpty()
				? null
				: sourceValueId(
						operation.sourceExpression,
						source,
						operation.ownerClass,
						operation.ownerMethod,
						operation.startOffset);
		Map<String, P3ValueId> sourceDescendants =
				snapshotDescendantValueIds(source);
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				target);
		P3ValueId targetId = newCopyValueId(target, operation.startOffset);
		valueIdsByExpression.put(target, targetId);
		rebindActiveBinding(operation, targetId);
		if (sourceId == null) return;

		copySourceByTarget.put(target, new CopySource(source, operation.startOffset));
		copyShape(sourceId, targetId);
		copyElementShape(sourceId, targetId);
		for (Map.Entry<String, P3ValueId> entry : sourceDescendants.entrySet()) {
			String expression = entry.getKey();
			String targetExpression = target + expression.substring(source.length());
			P3ValueId targetExpressionId = newCopyValueId(targetExpression, operation.startOffset);
			valueIdsByExpression.put(targetExpression, targetExpressionId);
			copyShape(entry.getValue(), targetExpressionId);
			copyElementShape(entry.getValue(), targetExpressionId);
		}
	}

	private @NotNull P3ValueId sourceValueId(
			@NotNull String sourceExpression,
			@NotNull String canonicalSource,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int sourceOffset
	) {
		String receiver = canonicalReceiverExpression(sourceExpression, ownerClass, false);
		String bindingRoot = plainBindingRoot(sourceExpression);
		if (bindingRoot != null) {
			P3ValueId bindingValueId = selectedIteratorValueId(
					iteratorContextKey(ownerClass, ownerMethod, bindingRoot),
					sourceOffset);
			if (bindingValueId != null) return bindingValueId;
		}
		P3ValueId aliasValueId = exactAliasValueId(receiver, ownerClass, ownerMethod);
		if (aliasValueId != null) return aliasValueId;
		return valueIdsByExpression.computeIfAbsent(
				canonicalSource,
				P3ValueGraph::newExpressionValueId);
	}

	private static @Nullable String plainBindingRoot(@NotNull String sourceExpression) {
		String source = sourceExpression.trim();
		if (!source.startsWith("$") || source.length() <= 1) return null;
		P3VariableAccessExpression expression =
				P3VariableAccessExpression.parse(source.substring(1));
		if (expression.segments.size() != 1) return null;
		String root = expression.root;
		if (root.isEmpty()
				|| root.indexOf(':') >= 0
				|| root.startsWith("self.")) {
			return null;
		}
		return root;
	}

	private void registerIteratorBinding(@NotNull P3IteratorBindingOperation operation) {
		String receiverExpression = "";
		P3ValueId receiverValueId = null;
		if (operation.bindingKind == P3BindingKind.COLLECTION_ITERATOR
				&& !operation.receiverSegments.isEmpty()) {
			receiverExpression = canonicalReceiverExpression(
					operation.receiverExpression,
					operation.ownerClass,
					operation.ownerMethodHasLocals);
			receiverValueId = valueId(
					receiverExpression,
					operation.ownerClass,
					operation.ownerMethod,
					operation.ownerMethodHasLocals);
		}

		registerBindingParameter(
				operation,
				operation.keyParameterName,
				receiverExpression,
				bindingParameterValueId(operation, operation.keyParameterName, true));
		registerBindingParameter(
				operation,
				operation.valueParameterName,
				receiverExpression,
				receiverValueId != null
						? elementValueId(receiverValueId)
						: bindingParameterValueId(
								operation,
								operation.valueParameterName,
								false));
	}

	private void registerBindingParameter(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable String parameterName,
			@NotNull String receiverExpression,
			@NotNull P3ValueId valueId
	) {
		if (parameterName == null || parameterName.isEmpty()) return;
		String contextKey = iteratorContextKey(
				operation.ownerClass,
				operation.ownerMethod,
				parameterName);
		if (!receiverExpression.isEmpty()) {
			iteratorValueReceivers.put(contextKey, receiverExpression);
		}
		iteratorValueIds.put(contextKey, valueId);
		iteratorBindingsByContext.computeIfAbsent(
						contextKey,
						ignored -> new java.util.ArrayList<>())
				.add(new IteratorBinding(
						receiverExpression,
						valueId,
						operation.bindingStartOffset,
						operation.bindingEndOffset));
		P3ResolvedShape intrinsicShape =
				P3ImplicitBindingShapes.valueShape(operation.bindingKind);
		if (intrinsicShape != null && parameterName.equals(
				operation.valueParameterName)) {
			mergeResolvedShape(valueId, intrinsicShape);
			if (intrinsicShape.hashKeys != null) {
				shapesByValueId.computeIfAbsent(
								valueId,
								ignored -> new ValueShape())
						.mergeHashKeys(intrinsicShape.hashKeys);
			}
		}
	}

	private static @NotNull P3ValueId bindingParameterValueId(
			@NotNull P3IteratorBindingOperation operation,
			@Nullable String parameterName,
			boolean keyParameter
	) {
		String name = parameterName != null ? parameterName : "";
		return P3ValueId.of(
				"binding:"
						+ operation.bindingKind.name().toLowerCase(java.util.Locale.ROOT)
						+ ":"
						+ (keyParameter ? "key:" : "value:")
						+ name
						+ "@"
						+ operation.bindingStartOffset);
	}

	private void applyNestedWrite(@NotNull P3ParserOperation operation) {
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.root),
				operation.startOffset);
		if (iteratorValueId == null) {
			iteratorValueId = exactAliasValueId(
					canonicalReceiverExpression("$" + operation.root, operation.ownerClass, false),
					operation.ownerClass,
					operation.ownerMethod);
		}
		if (iteratorValueId == null) {
			applyDirectNestedWrite(operation);
			return;
		}

		String targetExpression = canonicalAliasExpression(
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						false),
				operation.ownerClass,
				operation.ownerMethod);
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				targetExpression);
		P3ValueId assignedValueId = resetAssignedExpressionValue(operation);
		shapesByValueId.computeIfAbsent(iteratorValueId, ignored -> new ValueShape())
				.replaceRealPath(
						operation.segments.subList(1, operation.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						operationValueShape(operation));
		if (assignedValueId != null) {
			synchronizeSharedAliasPath(
					operation,
					iteratorValueId,
					assignedValueId);
		}
	}

	private void applyRootWrite(@NotNull P3ParserOperation operation) {
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						false));
		P3ValueId valueId = resetAssignedExpressionValue(operation);
		if (valueId != null) {
			rebindActiveBinding(operation, valueId);
		}
	}

	private void prepareTargetRebinding(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String target
	) {
		aliasBindings.entrySet().removeIf(entry -> {
			AliasBinding binding = entry.getValue();
			return Objects.equals(ownerClass, binding.ownerClass)
					&& Objects.equals(ownerMethod, binding.ownerMethod)
					&& (binding.target.equals(target)
							|| binding.target.startsWith(target + "."));
		});
		detachCopyTarget(target);
		valueIdsByExpression.keySet().removeIf(
				expression -> expression.startsWith(target + "."));
	}

	private void detachCopyTarget(@NotNull String target) {
		java.util.Iterator<Map.Entry<String, CopySource>> iterator =
				copySourceByTarget.entrySet().iterator();
		while (iterator.hasNext()) {
			Map.Entry<String, CopySource> entry = iterator.next();
			String copyTarget = entry.getKey();
			if (copyTarget.equals(target)
					|| copyTarget.startsWith(target + ".")) {
				iterator.remove();
				continue;
			}
			if (target.startsWith(copyTarget + ".")) {
				entry.getValue().addResetPrefix(
						target.substring(copyTarget.length()));
			}
		}
	}

	private void synchronizeSharedAliasPath(
			@NotNull P3ParserOperation operation,
			@NotNull P3ValueId rootValueId,
			@NotNull P3ValueId assignedValueId
	) {
		String rawRoot = canonicalReceiverExpression(
				"$" + operation.root,
				operation.ownerClass,
				false);
		String rawTarget = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				false);
		if (!rawTarget.startsWith(rawRoot + ".")) {
			return;
		}
		String suffix = rawTarget.substring(rawRoot.length());
		List<AliasBinding> sharedAliases = new java.util.ArrayList<>();
		for (AliasBinding binding : aliasBindings.values()) {
			if (binding.sourceValueId.equals(rootValueId)) {
				sharedAliases.add(binding);
			}
		}
		for (AliasBinding binding : sharedAliases) {
			String aliasPath = binding.target + suffix;
			prepareTargetRebinding(
					binding.ownerClass,
					binding.ownerMethod,
					aliasPath);
			valueIdsByExpression.put(aliasPath, assignedValueId);
		}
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
		String targetExpression = canonicalAliasExpression(
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						false),
				operation.ownerClass,
				operation.ownerMethod);
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				targetExpression);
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

	private @Nullable P3ValueId resetAssignedExpressionValue(
			@NotNull P3ParserOperation operation
	) {
		if (!(operation instanceof P3AssignmentOperation)) return null;
		String operationExpression = canonicalAliasExpression(
				canonicalReceiverExpression(operation.expression, operation.ownerClass, false),
				operation.ownerClass,
				operation.ownerMethod);
		P3ValueId resetValueId = newResetValueId(operationExpression, operation.startOffset);
		valueIdsByExpression.put(operationExpression, resetValueId);
		shapesByValueId.put(resetValueId, new ValueShape());
		return resetValueId;
	}

	private void rebindActiveBinding(
			@NotNull P3ParserOperation operation,
			@NotNull P3ValueId valueId
	) {
		if (operation.segments.size() != 1) return;
		String contextKey = iteratorContextKey(
				operation.ownerClass,
				operation.ownerMethod,
				operation.root);
		IteratorBinding active = selectedIteratorBinding(
				contextKey,
				operation.startOffset);
		if (active == null) return;
		IteratorBinding rebound = new IteratorBinding(
				"",
				valueId,
				operation.endOffset,
				active.bindingEndOffset);
		iteratorBindingsByContext.computeIfAbsent(
						contextKey,
						ignored -> new java.util.ArrayList<>())
				.add(rebound);
		iteratorValueIds.put(contextKey, valueId);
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
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.root),
				operation.startOffset);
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
			@NotNull P3ValueId sourceId,
			@NotNull Map<String, P3ValueId> sourceDescendants
	) {
		valueIdsByExpression.put(target, sourceId);
		for (Map.Entry<String, P3ValueId> entry : sourceDescendants.entrySet()) {
			String expression = entry.getKey();
			String targetExpression = target + expression.substring(source.length());
			valueIdsByExpression.put(targetExpression, entry.getValue());
		}
	}

	private @NotNull Map<String, P3ValueId> snapshotDescendantValueIds(
			@NotNull String source
	) {
		if (source.isEmpty()) {
			return Map.of();
		}
		Map<String, P3ValueId> result = new LinkedHashMap<>();
		for (Map.Entry<String, P3ValueId> entry
				: valueIdsByExpression.entrySet()) {
			if (entry.getKey().startsWith(source + ".")) {
				result.put(entry.getKey(), entry.getValue());
			}
		}
		return result;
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
		for (AliasBinding binding : aliasBindings.values()) {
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

	private @Nullable P3ValueId exactAliasValueId(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		AliasBinding exact = aliasBindings.get(new AliasBindingKey(
				ownerClass,
				ownerMethod,
				expression));
		if (exact != null) return exact.sourceValueId;
		if (ownerMethod != null) return null;
		P3ValueId unique = null;
		for (AliasBinding binding : aliasBindings.values()) {
			if (!Objects.equals(ownerClass, binding.ownerClass)
					|| !expression.equals(binding.target)) {
				continue;
			}
			if (unique != null && !unique.equals(binding.sourceValueId)) {
				return null;
			}
			unique = binding.sourceValueId;
		}
		return unique;
	}

	private @Nullable AliasBinding uniqueOwnerMethodAliasBinding(
			@NotNull String expression,
			@Nullable String ownerClass
	) {
		String bestTarget = null;
		AliasBinding bestBinding = null;
		boolean ambiguous = false;
		for (AliasBinding binding : aliasBindings.values()) {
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
		P3ResolvedShape resolvedShape = resolvedShapesByValueId.get(sourceValueId);
		if (resolvedShape != null) {
			resolvedShapesByValueId.put(targetValueId, resolvedShape);
		}
	}

	private @NotNull P3ResolvedShape resolvedShape(@NotNull P3ValueId valueId) {
		P3ResolvedShape base = resolvedShapesByValueId.getOrDefault(
				valueId,
				unknownResolvedShape());
		ValueShape valueShape = shapesByValueId.get(valueId);
		Map<String, P3HashEntry> graphKeys =
				valueShape != null ? valueShape.toHashKeys(null) : null;
		if (graphKeys == null || graphKeys.isEmpty()) {
			return base;
		}
		return new P3ResolvedShape(
				base.className,
				base.columns,
				base.columnShape,
				P3VariableEffectiveShape.mergeHashEntryMaps(
						base.hashKeys,
						graphKeys),
				base.sourceVarKey,
				base.hashSourceVars,
				base.methodName,
				base.targetClassName,
				base.receiverVarKey,
				base.dynamicAccess);
	}

	private void mergeResolvedShape(
			@NotNull P3ValueId valueId,
			@NotNull P3ResolvedShape shape
	) {
		P3ResolvedShape existing = resolvedShapesByValueId.get(valueId);
		resolvedShapesByValueId.put(
				valueId,
				existing != null
						? P3ResolvedShape.mergeGuardStub(existing, shape)
						: shape);
	}

	private static @NotNull P3ResolvedShape unknownResolvedShape() {
		return new P3ResolvedShape(
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null);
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
		return binding != null ? binding.valueId : null;
	}

	private @Nullable IteratorBinding selectedIteratorBinding(@NotNull String contextKey) {
		return selectedIteratorBinding(contextKey, resolutionOffset);
	}

	private @Nullable IteratorBinding selectedIteratorBinding(@NotNull String contextKey, int bindingOffset) {
		List<IteratorBinding> bindings = iteratorBindingsByContext.get(contextKey);
		if (bindings == null || bindings.isEmpty()) return null;
		IteratorBinding best = null;
		for (IteratorBinding binding : bindings) {
			if (!binding.isActiveAt(bindingOffset)) continue;
			if (best == null || binding.receiverResolveOffset >= best.receiverResolveOffset) {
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
		private final int bindingEndOffset;

		private IteratorBinding(
				@NotNull String receiverExpression,
				@NotNull P3ValueId valueId,
				int receiverResolveOffset,
				int bindingEndOffset
		) {
			this.receiverExpression = receiverExpression;
			this.valueId = valueId;
			this.receiverResolveOffset = receiverResolveOffset;
			this.bindingEndOffset = bindingEndOffset;
		}

		private boolean isActiveAt(int offset) {
			return receiverResolveOffset <= offset
					&& (bindingEndOffset < 0 || offset <= bindingEndOffset);
		}
	}

	private static final class AliasBinding {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;
		private final @NotNull String target;
		private final @NotNull String source;
		private final @NotNull P3ValueId sourceValueId;

		private AliasBinding(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String target,
				@NotNull String source,
				@NotNull P3ValueId sourceValueId
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.target = target;
			this.source = source;
			this.sourceValueId = sourceValueId;
		}
	}

	private static final class AliasBindingKey {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;
		private final @NotNull String target;

		private AliasBindingKey(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String target
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.target = target;
		}

		private static @NotNull AliasBindingKey from(
				@NotNull AliasBinding binding
		) {
			return new AliasBindingKey(
					binding.ownerClass,
					binding.ownerMethod,
					binding.target);
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof AliasBindingKey key)) return false;
			return Objects.equals(ownerClass, key.ownerClass)
					&& Objects.equals(ownerMethod, key.ownerMethod)
					&& target.equals(key.target);
		}

		@Override
		public int hashCode() {
			return Objects.hash(ownerClass, ownerMethod, target);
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
