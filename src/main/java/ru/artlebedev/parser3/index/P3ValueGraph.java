package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Граф runtime-значений Parser3, построенный из operation model.
 */
public final class P3ValueGraph {
	private static final char LOCAL_SCOPE_START = '\u0002';
	private static final char LOCAL_SCOPE_END = '\u0003';
	private final int resolutionOffset;
	private final boolean scopeLocalExpressions;
	private final boolean includeReadChainOccurrenceShapes;
	private boolean conservativeIteratorIdentities;
	private final @NotNull Map<String, String> iteratorValueReceivers = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> iteratorValueIds = new LinkedHashMap<>();
	private final @NotNull Map<String, List<IteratorBinding>> iteratorBindingsByContext = new LinkedHashMap<>();
	private final @NotNull Map<AliasBindingKey, AliasBinding> aliasBindings =
			new LinkedHashMap<>();
	private final @NotNull Map<String, List<OwnerContext>> rootWriteContextsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<String, CopySource> copySourceByTarget = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> valueIdsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<String, P3ValueId> initialValueIdsByExpression = new LinkedHashMap<>();
	private final @NotNull Map<String, List<TimedValueId>> valueIdTimelineByExpression = new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, ValueShape> shapesByValueId = new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, P3ResolvedShape> resolvedShapesByValueId =
			new LinkedHashMap<>();
	private final @NotNull Map<P3ValueId, Set<P3ValueId>> conditionalNeighborsByValueId =
			new LinkedHashMap<>();
	private final @NotNull Set<LocalRootKey> localRoots;
	private @Nullable Map<P3ValueId, Integer> componentByValueId;
	private @Nullable Map<Integer, List<String>> expressionsByComponent;
	private @Nullable Set<Integer> nonLocalRuntimeComponents;

	private P3ValueGraph(
			int resolutionOffset,
			@NotNull Set<LocalRootKey> localRoots,
			boolean scopeLocalExpressions,
			boolean includeReadChainOccurrenceShapes
	) {
		this.resolutionOffset = resolutionOffset;
		this.localRoots = localRoots;
		this.scopeLocalExpressions = scopeLocalExpressions;
		this.includeReadChainOccurrenceShapes = includeReadChainOccurrenceShapes;
		for (LocalRootKey localRoot : localRoots) {
			String expression = localizeExpression(
					"$" + localRoot.root,
					localRoot.ownerClass,
					localRoot.ownerMethod,
					localRoot.root);
			P3ValueId valueId = newExpressionValueId(expression);
			initialValueIdsByExpression.put(expression, valueId);
			valueIdsByExpression.put(expression, valueId);
		}
	}

	public static @NotNull P3ValueGraph fromOperations(@NotNull List<P3ParserOperation> operations) {
		P3ValueGraph graph = new P3ValueGraph(Integer.MAX_VALUE, Set.of(), false, false);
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
		return buildGraph(operations, occurrences, resolutionOffset, Set.of(), false, false);
	}

	public static @NotNull P3ValueGraph fromOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences,
			int resolutionOffset,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		return buildGraph(
				operations,
				occurrences,
				resolutionOffset,
				buildLocalRoots(operations, occurrences, methodBoundaries),
				true,
				true);
	}

	/** Сохраняет обе возможные связи параметра до определения builtin/custom foreach. */
	public static @NotNull P3ValueGraph forBindingDependencies(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences,
			int resolutionOffset,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		P3ValueGraph graph = new P3ValueGraph(resolutionOffset,
				buildLocalRoots(operations, occurrences, methodBoundaries), true, true);
		graph.conservativeIteratorIdentities = true;
		for (P3ParserOperation operation : operations) graph.apply(operation);
		for (P3VariableOccurrence occurrence : occurrences) graph.applyOccurrenceShape(occurrence);
		return graph;
	}

	/** Учитывает также прежние вложенные алиасы, которые builtin-привязка могла скрыть. */
	public boolean bindingMayAffectIdentities(
			@NotNull P3IteratorBindingOperation binding,
			@NotNull List<P3ValueId> values
	) {
		for (String parameter : new String[]{binding.keyParameterName, binding.valueParameterName}) {
			if (parameter == null || parameter.isEmpty()) continue;
			for (boolean local : new boolean[]{false, true}) {
				String expression = canonicalReceiverExpression("$" + parameter,
						binding.ownerClass, binding.ownerMethod, local);
				String prefix = expression + ".";
				for (Map.Entry<String, P3ValueId> entry : initialValueIdsByExpression.entrySet()) {
					if (!entry.getKey().equals(expression) && !entry.getKey().startsWith(prefix)) continue;
					for (P3ValueId value : values) if (mayShareRuntimeValue(value, entry.getValue())) return true;
				}
				for (Map.Entry<String, List<TimedValueId>> entry : valueIdTimelineByExpression.entrySet()) {
					if (!entry.getKey().equals(expression) && !entry.getKey().startsWith(prefix)) continue;
					for (TimedValueId timed : entry.getValue()) {
						for (P3ValueId value : values) if (mayShareRuntimeValue(value, timed.valueId)) return true;
					}
				}
			}
		}
		return false;
	}

	private static @NotNull P3ValueGraph buildGraph(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences,
			int resolutionOffset,
			@NotNull Set<LocalRootKey> localRoots,
			boolean scopeLocalExpressions,
			boolean includeReadChainOccurrenceShapes
	) {
		P3ValueGraph graph = new P3ValueGraph(
				resolutionOffset,
				localRoots,
				scopeLocalExpressions,
				includeReadChainOccurrenceShapes);
		for (P3ParserOperation operation : operations) {
			graph.apply(operation);
		}
		for (P3VariableOccurrence occurrence : occurrences) {
			graph.applyOccurrenceShape(occurrence);
		}
		return graph;
	}

	private static @NotNull Set<LocalRootKey> buildLocalRoots(
			@NotNull List<P3ParserOperation> operations,
			@NotNull List<P3VariableOccurrence> occurrences,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		Set<LocalRootKey> result = new LinkedHashSet<>();
		for (P3VariableOccurrence occurrence : occurrences) {
			if (!occurrence.local || occurrence.ownerMethod == null || occurrence.segments.isEmpty()) continue;
			String root = bareRootName(occurrence.segments.get(0));
			if (root == null) continue;
			result.add(new LocalRootKey(
					occurrence.ownerClass,
					occurrence.ownerMethod,
					root));
		}
		if (!methodBoundaries.isEmpty()) {
			for (P3ParserOperation operation : operations) {
				if (operation.ownerMethod == null) continue;
				String root = bareRootName(operation.root);
				if (root == null) continue;
				Parser3ClassUtils.MethodBoundary boundary = findMethodBoundary(
						methodBoundaries,
						operation.ownerClass,
						operation.ownerMethod,
						operation.startOffset);
				if (boundary != null && boundary.isVariableLocal(root)) {
					result.add(new LocalRootKey(
							operation.ownerClass,
							operation.ownerMethod,
							root));
				}
			}
		}
		return result.isEmpty() ? Set.of() : Set.copyOf(result);
	}

	private static @Nullable Parser3ClassUtils.MethodBoundary findMethodBoundary(
			@NotNull List<Parser3ClassUtils.MethodBoundary> boundaries,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int offset
	) {
		Parser3ClassUtils.MethodBoundary boundary = Parser3ClassUtils.findOwnerMethod(offset, boundaries);
		return boundary != null && boundary.name.equals(ownerMethod)
				&& Objects.equals(boundary.ownerClass, ownerClass) ? boundary : null;
	}

	private static @Nullable String bareRootName(@NotNull String root) {
		if (root.isEmpty() || root.indexOf(':') >= 0 || root.startsWith("self.")) return null;
		int dot = root.indexOf('.');
		return dot >= 0 ? root.substring(0, dot) : root;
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

	public @NotNull P3ValueId valueId(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals
	) {
		String receiver = canonicalReceiverExpression(
				expression,
				ownerClass,
				ownerMethod,
				ownerMethodHasLocals);
		P3ValueId aliasValueId = exactAliasValueId(receiver, ownerClass, ownerMethod);
		if (aliasValueId != null) return aliasValueId;
		P3ValueId directValueId = valueIdsByExpression.get(receiver);
		if (directValueId != null) return directValueId;
		String canonical = canonicalAliasExpression(
				receiver,
				ownerClass,
				ownerMethod);
		P3ValueId wildcardValueId = wildcardElementValueId(canonical);
		if (wildcardValueId != null) return wildcardValueId;
		return valueIdIfAbsent(canonical);
	}

	private @Nullable P3ValueId wildcardElementValueId(@NotNull String expression) {
		int separator = expression.lastIndexOf('.');
		if (separator <= 0 || separator >= expression.length() - 1) return null;
		return valueIdsByExpression.get(expression.substring(0, separator) + ".*");
	}

	public @NotNull P3ValueId initialValueId(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals
	) {
		String receiver = canonicalReceiverExpression(
				expression,
				ownerClass,
				ownerMethod,
				ownerMethodHasLocals);
		P3ValueId initial = initialValueIdsByExpression.get(receiver);
		if (initial != null) return initial;
		return valueIdIfAbsent(receiver);
	}

	public @NotNull P3ValueId valueIdAt(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals,
			int offset
	) {
		String receiver = canonicalReceiverExpression(
				expression,
				ownerClass,
				ownerMethod,
				ownerMethodHasLocals);
		P3ValueId known = knownValueIdAt(receiver, offset);
		return known != null ? known : valueIdIfAbsent(receiver);
	}

	public @Nullable P3ValueId knownValueIdAt(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals,
			int offset
	) {
		return knownValueIdAt(canonicalReceiverExpression(
				expression, ownerClass, ownerMethod, ownerMethodHasLocals), offset);
	}

	private @Nullable P3ValueId knownValueIdAt(@NotNull String receiver, int offset) {
		List<TimedValueId> timeline = valueIdTimelineByExpression.get(receiver);
		if (timeline != null) {
			P3ValueId best = null;
			for (TimedValueId item : timeline) {
				if (item.offset > offset) break;
				best = item.valueId;
			}
			if (best != null) return best;
		}
		return initialValueIdsByExpression.get(receiver);
	}

	public @NotNull ValueShape runtimeValueShape(@NotNull P3ValueId valueId) {
		ValueShape result = new ValueShape();
		ensureRuntimeComponents();
		Integer component = componentByValueId != null
				? componentByValueId.get(valueId)
				: null;
		if (component == null) {
			ValueShape shape = shapesByValueId.get(valueId);
			return shape != null ? shape.copy() : result;
		}
		for (Map.Entry<P3ValueId, Integer> entry : componentByValueId.entrySet()) {
			if (!component.equals(entry.getValue())) continue;
			ValueShape shape = shapesByValueId.get(entry.getKey());
			if (shape != null) result.mergeHashKeys(shape.toHashKeys(null));
		}
		return result;
	}

	/** Проверяет также вложенные ссылки и snapshot-источники; неизвестность не доказывает независимость. */
	public boolean hasOnlyLocalValueTree(
			@NotNull P3ValueId valueId,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int offset,
			@NotNull List<String> parameterNames
	) {
		return hasOnlyLocalValueTree(valueId, ownerClass, ownerMethod, offset, parameterNames, false);
	}

	/** Проверяет замкнутость символических связей без вычисления типа непрозрачных значений. */
	public boolean hasOnlyLocalIdentityTree(
			@NotNull P3ValueId valueId,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int offset
	) {
		return hasOnlyLocalValueTree(valueId, ownerClass, ownerMethod, offset, List.of(), true);
	}

	private boolean hasOnlyLocalValueTree(
			@NotNull P3ValueId valueId,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int offset,
			@NotNull List<String> parameterNames,
			boolean identityOnly
	) {
		ensureRuntimeComponents();
		Map<Integer, List<P3ValueId>> members = new LinkedHashMap<>();
		for (Map.Entry<P3ValueId, Integer> entry : componentByValueId.entrySet()) {
			members.computeIfAbsent(entry.getValue(), ignored -> new ArrayList<>()).add(entry.getKey());
		}
		Map<P3ValueId, Set<P3ValueId>> children = new LinkedHashMap<>();
		Set<Integer> globalComponents = new LinkedHashSet<>();
		for (Map.Entry<String, P3ValueId> entry : valueIdsByExpression.entrySet()) {
			if (entry.getKey().indexOf(LOCAL_SCOPE_START) < 0) globalComponents.add(componentByValueId.get(entry.getValue()));
			String parent = entry.getKey();
			for (int dot = parent.lastIndexOf('.'); dot >= 0; dot = parent.lastIndexOf('.')) {
				parent = parent.substring(0, dot);
				P3ValueId parentValue = valueIdsByExpression.get(parent);
				if (parentValue == null) continue;
				children.computeIfAbsent(parentValue, ignored -> new LinkedHashSet<>()).add(entry.getValue());
				break;
			}
		}
		Set<Integer> parameterComponents = new LinkedHashSet<>();
		for (String parameter : parameterNames) {
			P3ValueId initial = initialValueIdsByExpression.get(
					canonicalReceiverExpression("$" + parameter, ownerClass, ownerMethod, true));
			if (initial == null) continue;
			Integer component = componentByValueId.get(initial);
			if (component != null) parameterComponents.add(component);
		}
		Set<Integer> visited = new LinkedHashSet<>();
		ArrayDeque<P3ValueId> pending = new ArrayDeque<>();
		pending.add(valueId);
		while (!pending.isEmpty()) {
			P3ValueId current = pending.removeFirst();
			Integer component = componentByValueId.get(current);
			if (component == null || parameterComponents.contains(component) || globalComponents.contains(component)) return false;
			if (!visited.add(component)) continue;
			for (P3ValueId member : members.getOrDefault(component, List.of())) {
				pending.addAll(children.getOrDefault(member, Set.of()));
				P3ResolvedShape shape = resolvedShape(member);
				if (!collectLocalTreeSource(shape.sourceVarKey, ownerClass, ownerMethod, offset, pending, identityOnly)) return false;
				if (shape.hashSourceVars != null) {
					for (String source : shape.hashSourceVars) {
						if (!collectLocalTreeSource(source, ownerClass, ownerMethod, offset, pending, identityOnly)) return false;
					}
				}
				if (!collectLocalTreeSources(shape.hashKeys, ownerClass, ownerMethod, offset, pending, identityOnly)) return false;
			}
		}
		return true;
	}

	private boolean collectLocalTreeSources(
			@Nullable Map<String, P3HashEntry> keys,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int offset,
			@NotNull ArrayDeque<P3ValueId> pending,
			boolean identityOnly
	) {
		if (keys == null) return true;
		for (P3HashEntry entry : keys.values()) {
			if (!collectLocalTreeSource(entry.sourceVarKey, ownerClass, ownerMethod, offset, pending, identityOnly)) return false;
			if (!collectLocalTreeSources(entry.nestedKeys, ownerClass, ownerMethod, offset, pending, identityOnly)) return false;
		}
		return true;
	}

	private boolean collectLocalTreeSource(@Nullable String key, @Nullable String ownerClass,
			@Nullable String ownerMethod, int offset, @NotNull ArrayDeque<P3ValueId> pending, boolean identityOnly) {
		P3SourceRef source = P3SourceRef.fromLegacy(key);
		if (!source.isPresent()) return true;
		if (!source.isPlainChain() || source.expression == null) return false;
		String expression = canonicalReceiverExpression("$" + source.expression, ownerClass, ownerMethod, true);
		if (!valueIdTimelineByExpression.containsKey(expression)
				&& !(identityOnly && initialValueIdsByExpression.containsKey(expression))) return false;
		P3ValueId value = knownValueIdAt("$" + source.expression, ownerClass, ownerMethod, true,
				source.lookupOffset >= 0 ? source.lookupOffset : offset);
		if (value == null) return false;
		pending.add(value);
		return true;
	}

	public boolean mayShareRuntimeValue(
			@NotNull P3ValueId first,
			@NotNull P3ValueId second
	) {
		if (first.equals(second)) return true;
		ensureRuntimeComponents();
		Integer firstComponent = componentByValueId != null
				? componentByValueId.get(first)
				: null;
		Integer secondComponent = componentByValueId != null
				? componentByValueId.get(second)
				: null;
		return firstComponent != null && firstComponent.equals(secondComponent);
	}

	public @NotNull List<String> expressionsThatMayShareRuntimeValue(
			@NotNull P3ValueId valueId
	) {
		ensureRuntimeComponents();
		Integer component = componentByValueId != null
				? componentByValueId.get(valueId)
				: null;
		if (component == null || expressionsByComponent == null) return List.of();
		return expressionsByComponent.getOrDefault(component, List.of());
	}

	public boolean hasOnlyLocalRuntimeAliases(@NotNull P3ValueId valueId) {
		ensureRuntimeComponents();
		Integer component = componentByValueId.get(valueId);
		return component != null
				&& expressionsByComponent.containsKey(component)
				&& !nonLocalRuntimeComponents.contains(component);
	}

	private void apply(@NotNull P3ParserOperation operation) {
		if (operation.effect == P3OperationEffect.MUTATE_CURRENT_VALUE
				&& operation.lookupMode == P3LookupMode.WRITE
				&& operation.segments.size() == 1
				&& (operation instanceof P3AssignmentOperation
						|| operation instanceof P3AliasOperation
						|| operation instanceof P3CopyOperation)) {
			registerRootWriteContext(operation);
			applyConditionalRootWrite(operation);
			return;
		}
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
		if (occurrence.lookupMode != P3LookupMode.WRITE
				&& (!includeReadChainOccurrenceShapes
						|| occurrence.kind != P3VariableOccurrence.Kind.READ_CHAIN)) {
			return;
		}
		if (occurrence.segments.size() == 1) {
			applyRootOccurrenceShape(occurrence);
			return;
		}
		if (occurrence.kind == P3VariableOccurrence.Kind.READ_CHAIN
				&& occurrence.shape.hashKeys != null
				&& !occurrence.shape.hashKeys.isEmpty()) {
			mergeRootOccurrenceHashKeys(occurrence);
			return;
		}
		P3ResolvedShape pathShape = resolvedShapeForOccurrencePath(occurrence);
		if (!hasResolvedShapeDetails(pathShape)
				&& occurrence.kind != P3VariableOccurrence.Kind.READ_CHAIN) {
			return;
		}
		if (occurrence.lookupMode == P3LookupMode.WRITE && pathShape.sourceVarKey != null) {
			P3ValueId pathValue = knownValueIdAt(
					"$" + String.join(".", occurrence.segments),
					occurrence.ownerClass, occurrence.ownerMethod, occurrence.local, occurrence.offset);
			if (pathValue != null) mergeResolvedShape(pathValue, pathShape);
		}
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

		P3ValueId rootValueId = valueIdAt(
				"$" + rootSegment,
				occurrence.ownerClass,
				occurrence.ownerMethod,
				occurrence.local,
				occurrence.offset);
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

		P3ValueId rootValueId = valueIdAt(
				"$" + rootSegment,
				occurrence.ownerClass,
				occurrence.ownerMethod,
				occurrence.local,
				occurrence.offset);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.mergeHashKeys(occurrence.shape.hashKeys);
	}

	private void mergeRootOccurrenceHashKeys(@NotNull P3VariableOccurrence occurrence) {
		String rootSegment = occurrence.segments.get(0);
		P3ValueId iteratorValueId = selectedIteratorValueId(
				iteratorContextKey(occurrence.ownerClass, occurrence.ownerMethod, rootSegment),
				occurrence.bindingOffset);
		P3ValueId rootValueId = iteratorValueId != null
				? iteratorValueId
				: valueIdAt(
						"$" + rootSegment,
						occurrence.ownerClass,
						occurrence.ownerMethod,
						occurrence.local,
						occurrence.offset);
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
		String target = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				operation.ownerMethod,
				false);
		String source = canonicalAliasExpression(
				canonicalReceiverExpression(
						operation.sourceExpression,
						operation.ownerClass,
						operation.ownerMethod,
						false),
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
		bindValue(target, sourceId, operation.startOffset);
		aliasNestedExpressions(
				target,
				source,
				sourceId,
				sourceDescendants,
				operation.startOffset);
		rebindActiveBinding(operation, sourceId);
	}

	private void registerCopy(@NotNull P3CopyOperation operation) {
		String target = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				operation.ownerMethod,
				false);
		String source = operation.sourceExpression != null && !operation.sourceExpression.isEmpty()
				? canonicalAliasExpression(
						canonicalReceiverExpression(
								operation.sourceExpression,
								operation.ownerClass,
								operation.ownerMethod,
								false),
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
		bindValue(target, targetId, operation.startOffset);
		rebindActiveBinding(operation, targetId);
		if (sourceId == null) return;

		copySourceByTarget.put(target, new CopySource(source, operation.startOffset));
		copyShape(sourceId, targetId);
		copyElementShape(sourceId, targetId);
		for (Map.Entry<String, P3ValueId> entry : sourceDescendants.entrySet()) {
			String expression = entry.getKey();
			String targetExpression = target + expression.substring(source.length());
			P3ValueId targetExpressionId = newCopyValueId(targetExpression, operation.startOffset);
			bindValue(targetExpression, targetExpressionId, operation.startOffset);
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
		String receiver = canonicalReceiverExpression(
				sourceExpression,
				ownerClass,
				ownerMethod,
				false);
		String bindingRoot = plainBindingRoot(sourceExpression);
		if (bindingRoot != null) {
			P3ValueId bindingValueId = selectedIteratorValueId(
					iteratorContextKey(ownerClass, ownerMethod, bindingRoot),
					sourceOffset);
			if (bindingValueId != null) return bindingValueId;
		}
		P3ValueId aliasValueId = exactAliasValueId(receiver, ownerClass, ownerMethod);
		if (aliasValueId != null) return aliasValueId;
		return valueIdIfAbsent(canonicalSource);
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
					operation.ownerMethod,
					operation.ownerMethodHasLocals);
			receiverValueId = valueId(
					operation.receiverExpression,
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
		P3ValueId previousIdentity = conservativeIteratorIdentities
				? valueId("$" + parameterName, operation.ownerClass, operation.ownerMethod, operation.ownerMethodHasLocals)
				: null;
		String parameterExpression = canonicalReceiverExpression("$" + parameterName,
				operation.ownerClass, operation.ownerMethod, scopeLocalExpressions);
		prepareTargetRebinding(operation.ownerClass, operation.ownerMethod, parameterExpression);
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
		if (scopeLocalExpressions && operation.ownerMethod != null) {
			bindValue(parameterExpression, valueId, operation.bindingStartOffset);
			if (previousIdentity != null) registerConditionalPredecessor(valueId, previousIdentity);
			if (!receiverExpression.isEmpty()
					&& parameterName.equals(operation.valueParameterName)) {
				bindValue(receiverExpression + ".*", valueId, operation.bindingStartOffset);
			}
		}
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
					canonicalReceiverExpression(
							"$" + operation.root,
							operation.ownerClass,
							operation.ownerMethod,
							false),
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
						operation.ownerMethod,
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
						operation.ownerMethod,
						false));
		P3ValueId valueId = resetAssignedExpressionValue(operation);
		if (valueId != null) {
			rebindActiveBinding(operation, valueId);
		}
	}

	private void applyConditionalRootWrite(@NotNull P3ParserOperation operation) {
		String target = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				operation.ownerMethod,
				false);
		P3ValueId previousId = selectedIteratorValueId(
				iteratorContextKey(operation.ownerClass, operation.ownerMethod, operation.root),
				operation.startOffset);
		if (previousId == null) {
			previousId = valueIdsByExpression.get(target);
		}
		Map<String, P3ValueId> previousDescendants = snapshotDescendantValueIds(target);

		prepareTargetRebinding(operation.ownerClass, operation.ownerMethod, target);
		P3ValueId mergedId = newConditionalValueId(target, operation.startOffset);
		bindValue(target, mergedId, operation.startOffset);
		if (previousId != null) {
			registerConditionalPredecessor(mergedId, previousId);
			copyShape(previousId, mergedId);
			copyElementShape(previousId, mergedId);
		}
		for (Map.Entry<String, P3ValueId> entry : previousDescendants.entrySet()) {
			P3ValueId descendantId = newConditionalValueId(entry.getKey(), operation.startOffset);
			bindValue(entry.getKey(), descendantId, operation.startOffset);
			registerConditionalPredecessor(descendantId, entry.getValue());
			copyShape(entry.getValue(), descendantId);
			copyElementShape(entry.getValue(), descendantId);
		}

		P3OperationValueShape valueShape = operationValueShape(operation);
		if (valueShape != null) {
			mergeResolvedShape(mergedId, resolvedShape(valueShape));
		}
		String sourceExpression = conditionalSourceExpression(operation);
		if (sourceExpression != null && !sourceExpression.isEmpty()) {
			String source = canonicalAliasExpression(
					canonicalReceiverExpression(
							sourceExpression,
							operation.ownerClass,
							operation.ownerMethod,
							false),
					operation.ownerClass,
					operation.ownerMethod);
			P3ValueId sourceId = sourceValueId(
					sourceExpression,
					source,
					operation.ownerClass,
					operation.ownerMethod,
					operation.startOffset);
			registerConditionalPredecessor(mergedId, sourceId);
			mergeShape(sourceId, mergedId);
			mergeElementShape(sourceId, mergedId);
		}
		rebindActiveBinding(operation, mergedId);
	}

	private void registerConditionalPredecessor(
			@NotNull P3ValueId valueId,
			@NotNull P3ValueId predecessor
	) {
		conditionalNeighborsByValueId.computeIfAbsent(
				valueId,
				ignored -> new LinkedHashSet<>()).add(predecessor);
		conditionalNeighborsByValueId.computeIfAbsent(
				predecessor,
				ignored -> new LinkedHashSet<>()).add(valueId);
		invalidateRuntimeComponents();
	}

	private static @Nullable String conditionalSourceExpression(
			@NotNull P3ParserOperation operation
	) {
		if (operation instanceof P3AliasOperation alias) return alias.sourceExpression;
		if (operation instanceof P3CopyOperation copy) return copy.sourceExpression;
		return null;
	}

	private static @NotNull P3ResolvedShape resolvedShape(
			@NotNull P3OperationValueShape shape
	) {
		return new P3ResolvedShape(
				shape.className,
				shape.columns,
				shape.columnShape,
				null,
				shape.sourceVarKey,
				null,
				shape.methodName,
				shape.targetClassName,
				shape.receiverVarKey);
	}

	private void prepareTargetRebinding(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String target
	) {
		String targetPrefix = target + ".";
		aliasBindings.entrySet().removeIf(entry -> {
			AliasBinding binding = entry.getValue();
			return Objects.equals(ownerClass, binding.ownerClass)
					&& Objects.equals(ownerMethod, binding.ownerMethod)
					&& (binding.target.equals(target)
							|| binding.target.startsWith(targetPrefix));
		});
		detachCopyTarget(target);
		valueIdsByExpression.keySet().removeIf(
				expression -> expression.startsWith(targetPrefix));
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
				operation.ownerMethod,
				false);
		String rawTarget = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				operation.ownerMethod,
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
			bindValue(aliasPath, assignedValueId, operation.startOffset);
		}
	}

	private void registerRootWriteContext(@NotNull P3ParserOperation operation) {
		String expression = canonicalReceiverExpression(
				operation.expression,
				operation.ownerClass,
				operation.ownerMethod,
				false);
		rootWriteContextsByExpression.computeIfAbsent(expression, ignored -> new java.util.ArrayList<>())
				.add(new OwnerContext(operation.ownerClass, operation.ownerMethod));
	}

	private void applyDirectNestedWrite(@NotNull P3ParserOperation operation) {
		if (operation.segments.size() <= 1) return;
		String rootExpression = canonicalAliasExpression(
				canonicalReceiverExpression(
						"$" + operation.root,
						operation.ownerClass,
						operation.ownerMethod,
						false),
				operation.ownerClass,
				operation.ownerMethod);
		String targetExpression = canonicalAliasExpression(
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						operation.ownerMethod,
						false),
				operation.ownerClass,
				operation.ownerMethod);
		prepareTargetRebinding(
				operation.ownerClass,
				operation.ownerMethod,
				targetExpression);
		resetAssignedExpressionValue(operation);
		P3ValueId rootValueId = valueIdIfAbsent(rootExpression);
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
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						operation.ownerMethod,
						false),
				operation.ownerClass,
				operation.ownerMethod);
		P3ValueId resetValueId = newResetValueId(operationExpression, operation.startOffset);
		bindValue(operationExpression, resetValueId, operation.startOffset);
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
			P3ValueId valueId = valueIdIfAbsent(currentExpression);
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
				canonicalReceiverExpression(
						operation.expression,
						operation.ownerClass,
						operation.ownerMethod,
						false),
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
		P3ValueId rootValueId = valueIdIfAbsent("$" + expression.root);
		shapesByValueId.computeIfAbsent(rootValueId, ignored -> new ValueShape())
				.addRealPath(
						expression.segments.subList(1, expression.segments.size()),
						operation.segmentOffsets.subList(1, operation.segmentOffsets.size()),
						operation.startOffset,
						operationValueShape(operation));
		StringBuilder current = new StringBuilder("$").append(expression.root);
		for (int i = 1; i < expression.segments.size(); i++) {
			current.append('.').append(expression.segments.get(i));
			P3ValueId valueId = valueIdIfAbsent(current.toString());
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
			@NotNull Map<String, P3ValueId> sourceDescendants,
			int offset
	) {
		bindValue(target, sourceId, offset);
		for (Map.Entry<String, P3ValueId> entry : sourceDescendants.entrySet()) {
			String expression = entry.getKey();
			String targetExpression = target + expression.substring(source.length());
			bindValue(targetExpression, entry.getValue(), offset);
		}
	}

	private @NotNull Map<String, P3ValueId> snapshotDescendantValueIds(
			@NotNull String source
	) {
		if (source.isEmpty()) {
			return Map.of();
		}
		Map<String, P3ValueId> result = new LinkedHashMap<>();
		String sourcePrefix = source + ".";
		for (Map.Entry<String, P3ValueId> entry
				: valueIdsByExpression.entrySet()) {
			if (entry.getKey().startsWith(sourcePrefix)) {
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

	private @NotNull P3ValueId valueIdIfAbsent(@NotNull String expression) {
		P3ValueId existing = valueIdsByExpression.get(expression);
		if (existing != null) return existing;
		P3ValueId created = newExpressionValueId(expression);
		initialValueIdsByExpression.putIfAbsent(expression, created);
		valueIdsByExpression.put(expression, created);
		invalidateRuntimeComponents();
		return created;
	}

	private void bindValue(
			@NotNull String expression,
			@NotNull P3ValueId valueId,
			int offset
	) {
		P3ValueId previous = valueIdsByExpression.get(expression);
		if (previous == null) {
			initialValueIdsByExpression.putIfAbsent(expression, valueId);
		}
		valueIdsByExpression.put(expression, valueId);
		List<TimedValueId> timeline = valueIdTimelineByExpression.computeIfAbsent(
				expression,
				ignored -> new ArrayList<>());
		if (timeline.isEmpty()
				|| timeline.get(timeline.size() - 1).offset != offset
				|| !timeline.get(timeline.size() - 1).valueId.equals(valueId)) {
			timeline.add(new TimedValueId(offset, valueId));
		}
		invalidateRuntimeComponents();
	}

	private void invalidateRuntimeComponents() {
		componentByValueId = null;
		expressionsByComponent = null;
		nonLocalRuntimeComponents = null;
	}

	private void ensureRuntimeComponents() {
		if (componentByValueId != null && expressionsByComponent != null
				&& nonLocalRuntimeComponents != null) return;
		Map<P3ValueId, Integer> components = new LinkedHashMap<>();
		Set<P3ValueId> values = new LinkedHashSet<>(valueIdsByExpression.values());
		values.addAll(conditionalNeighborsByValueId.keySet());
		for (Set<P3ValueId> neighbors : conditionalNeighborsByValueId.values()) {
			values.addAll(neighbors);
		}
		int component = 0;
		ArrayDeque<P3ValueId> queue = new ArrayDeque<>();
		for (P3ValueId value : values) {
			if (components.containsKey(value)) continue;
			components.put(value, component);
			queue.add(value);
			while (!queue.isEmpty()) {
				P3ValueId current = queue.removeFirst();
				Set<P3ValueId> neighbors = conditionalNeighborsByValueId.get(current);
				if (neighbors == null) continue;
				for (P3ValueId neighbor : neighbors) {
					if (components.putIfAbsent(neighbor, component) == null) {
						queue.addLast(neighbor);
					}
				}
			}
			component++;
		}
		Map<Integer, List<String>> expressions = new LinkedHashMap<>();
		Set<Integer> nonLocalComponents = new LinkedHashSet<>();
		for (Map.Entry<String, P3ValueId> entry : valueIdsByExpression.entrySet()) {
			Integer valueComponent = components.get(entry.getValue());
			if (valueComponent == null) continue;
			if (entry.getKey().indexOf(LOCAL_SCOPE_START) < 0) nonLocalComponents.add(valueComponent);
			P3ResolvedShape shape = resolvedShapesByValueId.get(entry.getValue());
			// Неразрешённая ссылка на источник ещё не доказывает локальность значения.
			if (shape != null && shape.sourceVarKey != null && !shape.sourceVarKey.isEmpty()) {
				nonLocalComponents.add(valueComponent);
			}
			expressions.computeIfAbsent(valueComponent, ignored -> new ArrayList<>())
					.add(displayExpression(entry.getKey()));
		}
		Map<Integer, List<String>> immutableExpressions = new LinkedHashMap<>();
		for (Map.Entry<Integer, List<String>> entry : expressions.entrySet()) {
			immutableExpressions.put(entry.getKey(), List.copyOf(new LinkedHashSet<>(entry.getValue())));
		}
		componentByValueId = components;
		expressionsByComponent = immutableExpressions;
		nonLocalRuntimeComponents = Set.copyOf(nonLocalComponents);
	}

	private static @NotNull P3ValueId newExpressionValueId(@NotNull String expression) {
		return P3ValueId.of("graph:" + expression);
	}

	private static @NotNull P3ValueId newCopyValueId(@NotNull String expression, int offset) {
		return P3ValueId.of("copy:" + expression + "@" + offset);
	}

	private static @NotNull P3ValueId newConditionalValueId(@NotNull String expression, int offset) {
		return P3ValueId.of("conditional:" + expression + "@" + offset);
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

	private void mergeElementShape(@NotNull P3ValueId sourceValueId, @NotNull P3ValueId targetValueId) {
		mergeShape(elementValueId(sourceValueId), elementValueId(targetValueId));
	}

	private void mergeShape(@NotNull P3ValueId sourceValueId, @NotNull P3ValueId targetValueId) {
		ValueShape sourceShape = shapesByValueId.get(sourceValueId);
		if (sourceShape != null) {
			shapesByValueId.computeIfAbsent(targetValueId, ignored -> new ValueShape())
					.mergeHashKeys(sourceShape.toHashKeys(null));
		}
		P3ResolvedShape sourceResolvedShape = resolvedShapesByValueId.get(sourceValueId);
		if (sourceResolvedShape != null) {
			mergeResolvedShape(targetValueId, sourceResolvedShape);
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

	private @NotNull String canonicalReceiverExpression(
			@NotNull String expression,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			boolean ownerMethodHasLocals
	) {
		String normalized = normalizeReceiverExpression(expression);
		if (ownerClass == null) {
			if (normalized.startsWith("$self.")) {
				String suffix = normalized.substring("$self.".length());
				if (isScopedLocalRoot(
						ownerClass,
						ownerMethod,
						expressionRoot("$" + suffix),
						ownerMethodHasLocals)) {
					return "$MAIN:" + suffix;
				}
				return "$" + suffix;
			}
			if (normalized.startsWith("$MAIN:")) {
				String suffix = normalized.substring("$MAIN:".length());
				if (isScopedLocalRoot(
						ownerClass,
						ownerMethod,
						expressionRoot("$" + suffix),
						ownerMethodHasLocals)) {
					return normalized;
				}
				return "$" + suffix;
			}
		}
		if (ownerClass != null
				&& normalized.startsWith("$self.")
				&& !ownerMethodHasLocals) {
			return "$" + normalized.substring("$self.".length());
		}
		if (normalized.startsWith("$MAIN:") || normalized.startsWith("$BASE:")) {
			return normalized;
		}
		String root = expressionRoot(normalized);
		boolean local = isScopedLocalRoot(
				ownerClass,
				ownerMethod,
				root,
				ownerMethodHasLocals);
		if (local) {
			return localizeExpression(normalized, ownerClass, ownerMethod, root);
		}
		return normalized;
	}

	private boolean isScopedLocalRoot(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String root,
			boolean localHint
	) {
		return scopeLocalExpressions
				&& ownerMethod != null
				&& (localHint
						|| localRoots.contains(new LocalRootKey(ownerClass, ownerMethod, root)));
	}

	private static @NotNull String expressionRoot(@NotNull String expression) {
		int start = expression.startsWith("$") ? 1 : 0;
		int dot = expression.indexOf('.', start);
		int end = dot >= 0 ? dot : expression.length();
		return expression.substring(start, end);
	}

	private static @NotNull String localizeExpression(
			@NotNull String expression,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			@NotNull String root
	) {
		int suffixStart = 1 + root.length();
		return "$"
				+ root
				+ LOCAL_SCOPE_START
				+ Objects.toString(ownerClass, "")
				+ '\u0001'
				+ ownerMethod
				+ LOCAL_SCOPE_END
				+ expression.substring(suffixStart);
	}

	private static @NotNull String displayExpression(@NotNull String expression) {
		int start = expression.indexOf(LOCAL_SCOPE_START);
		if (start < 0) return expression;
		int end = expression.indexOf(LOCAL_SCOPE_END, start + 1);
		if (end < 0) return expression;
		return expression.substring(0, start) + expression.substring(end + 1);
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

	private static final class LocalRootKey {
		private final @Nullable String ownerClass;
		private final @NotNull String ownerMethod;
		private final @NotNull String root;

		private LocalRootKey(
				@Nullable String ownerClass,
				@NotNull String ownerMethod,
				@NotNull String root
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.root = root;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof LocalRootKey key)) return false;
			return Objects.equals(ownerClass, key.ownerClass)
					&& ownerMethod.equals(key.ownerMethod)
					&& root.equals(key.root);
		}

		@Override
		public int hashCode() {
			return Objects.hash(ownerClass, ownerMethod, root);
		}
	}

	private static final class TimedValueId {
		private final int offset;
		private final @NotNull P3ValueId valueId;

		private TimedValueId(int offset, @NotNull P3ValueId valueId) {
			this.offset = offset;
			this.valueId = valueId;
		}
	}
}
