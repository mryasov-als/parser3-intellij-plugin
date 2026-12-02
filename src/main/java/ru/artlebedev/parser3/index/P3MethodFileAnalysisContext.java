package ru.artlebedev.parser3.index;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.util.Key;
import com.intellij.util.indexing.FileContent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.Parser3OptionsUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Одноразовый контекст анализа method index для одного Parser3-файла.
 */
public final class P3MethodFileAnalysisContext {
	private static final Key<P3MethodFileAnalysisContext> FILE_CONTENT_ANALYSIS =
			Key.create("parser3.methodAndVariableFileAnalysis");

	private final @NotNull String text;
	private final @NotNull List<Parser3ClassUtils.ClassBoundary> classes;
	private final @NotNull List<Parser3ClassUtils.MethodBoundary> methods;
	private final @NotNull Map<Integer, Parser3ClassUtils.MethodBoundary> methodsByStart;
	private final @NotNull Map<MethodLookupKey, Parser3ClassUtils.MethodBoundary> methodsByOwnerAndName;
	private final @NotNull Set<String> methodNames;
	private final @NotNull Map<Integer, P3ResolvedValue> indexedResultCache = new HashMap<>();
	private final @NotNull Set<Integer> indexedResultComputed = new HashSet<>();
	private final @NotNull Set<Integer> indexedResultInProgress = new HashSet<>();
	private final @NotNull Map<Integer, P3MethodCallType> defaultCallTypeByScopeStart = new HashMap<>();
	private final @NotNull Map<String, P3ResolvedValue> sameFileMethodResultCache = new HashMap<>();
	private final @NotNull Set<String> sameFileMethodResultInProgress = new HashSet<>();
	private @Nullable List<P3ParserOperation> operations;
	private @Nullable Map<Integer, List<P3ParserOperation>> operationsByMethodStart;
	private @Nullable Set<Integer> cycleAffectedMethodStarts;
	private @Nullable Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables;
	private @Nullable Parser3ClassUtils.CommentOffsetIndex commentOffsets;

	private P3MethodFileAnalysisContext(
			@NotNull String text,
			@NotNull List<Parser3ClassUtils.ClassBoundary> classes,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methods
	) {
		this.text = text;
		this.classes = List.copyOf(classes);
		this.methods = List.copyOf(methods);
		this.methodsByStart = new HashMap<>(Math.max(16, methods.size() * 2));
		this.methodsByOwnerAndName = new HashMap<>(Math.max(16, methods.size() * 2));
		this.methodNames = new HashSet<>(Math.max(16, methods.size() * 2));
		for (int i = 0; i < methods.size(); i++) {
			checkCanceled(i);
			Parser3ClassUtils.MethodBoundary method = methods.get(i);
			methodsByStart.put(method.start, method);
			methodsByOwnerAndName.putIfAbsent(
					new MethodLookupKey(method.ownerClass, method.name),
					method
			);
			methodNames.add(method.name);
		}
	}

	public static @NotNull P3MethodFileAnalysisContext create(@NotNull String text) {
		long classesStart = P3CompletionPerfLog.now();
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		P3CompletionPerfLog.recordStage("P3MethodFileAnalysis", "stage=classBoundaries",
				P3CompletionPerfLog.now() - classesStart);
		long methodsStart = P3CompletionPerfLog.now();
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(text, classes);
		P3CompletionPerfLog.recordStage("P3MethodFileAnalysis", "stage=methodBoundaries",
				P3CompletionPerfLog.now() - methodsStart);
		return new P3MethodFileAnalysisContext(text, classes, methods);
	}

	static @NotNull P3MethodFileAnalysisContext forFileContent(@NotNull FileContent content) {
		synchronized (content) {
			P3MethodFileAnalysisContext analysis = content.getUserData(FILE_CONTENT_ANALYSIS);
			if (analysis == null) {
				analysis = create(content.getContentAsText().toString());
				content.putUserData(FILE_CONTENT_ANALYSIS, analysis);
			}
			return analysis;
		}
	}

	@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variablesForIndexing() {
		return parsedVariables();
	}

	static @NotNull P3MethodFileAnalysisContext create(
			@NotNull String text,
			@NotNull List<Parser3ClassUtils.ClassBoundary> classes,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methods
	) {
		return new P3MethodFileAnalysisContext(text, classes, methods);
	}

	public @NotNull List<Parser3ClassUtils.MethodBoundary> methods() {
		return methods;
	}

	public @NotNull List<P3ParserOperation> operations() {
		ensureOperations();
		return operations;
	}

	public @Nullable P3ResolvedValue inferResult(@NotNull Parser3ClassUtils.MethodBoundary method) {
		int key = method.start;
		if (indexedResultComputed.contains(key)) {
			return indexedResultCache.get(key);
		}
		if (!indexedResultInProgress.add(key)) {
			return null;
		}

		try {
			ProgressManager.checkCanceled();
			boolean isolatedCycle = isCycleAffected(method);
			P3ResolvedValue result = isolatedCycle
					? P3MethodResultResolver.withIsolatedFileAnalysisContext(
							this,
							() -> P3MethodResultResolver.inferResultForIndexing(this, method))
					: P3MethodResultResolver.withFileAnalysisContext(
							this,
							() -> P3MethodResultResolver.inferResultForIndexing(this, method));
			if (result != null) {
				indexedResultCache.put(key, result);
			}
			indexedResultComputed.add(key);
			return result;
		} finally {
			indexedResultInProgress.remove(key);
		}
	}

	@NotNull String text() {
		return text;
	}

	@NotNull List<Parser3ClassUtils.ClassBoundary> classes() {
		return classes;
	}

	@NotNull P3MethodCallType defaultCallType(int offset, @Nullable String ownerClass) {
		int scopeStart = -1;
		int start = 0;
		int end = classes.isEmpty() ? text.length() : classes.get(0).start;
		if (ownerClass != null) {
			Parser3ClassUtils.ClassBoundary boundary =
					Parser3ClassUtils.findOwnerClassBoundary(offset, classes);
			if (boundary == null || !ownerClass.equals(boundary.name)) {
				scopeStart = -2;
				end = text.length();
			} else {
				scopeStart = boundary.start;
				start = boundary.start;
				end = Math.min(text.length(), boundary.end);
			}
		}
		P3MethodCallType cached = defaultCallTypeByScopeStart.get(scopeStart);
		if (cached != null) return cached;
		P3MethodCallType result = P3MethodCallType.ANY;
		for (String option : Parser3OptionsUtils.findOptions(text.substring(start, end))) {
			if ("static".equals(option)) {
				result = P3MethodCallType.STATIC;
				break;
			}
			if ("dynamic".equals(option)) {
				result = P3MethodCallType.DYNAMIC;
				break;
			}
		}
		defaultCallTypeByScopeStart.put(scopeStart, result);
		return result;
	}

	@Nullable Parser3ClassUtils.MethodBoundary findMethodBoundary(
			@NotNull String methodName,
			int offset,
			@Nullable String ownerClass
	) {
		Parser3ClassUtils.MethodBoundary boundary = methodsByStart.get(offset);
		if (boundary == null
				|| !methodName.equals(boundary.name)
				|| !Objects.equals(ownerClass, boundary.ownerClass)) {
			return null;
		}
		return boundary;
	}

	@NotNull List<P3ParserOperation> methodOperations(@NotNull Parser3ClassUtils.MethodBoundary method) {
		ensureOperations();
		return operationsByMethodStart.getOrDefault(method.start, List.of());
	}

	@NotNull List<P3MethodFileIndex.WriteRange> semanticWriteRanges(
			@NotNull Parser3ClassUtils.MethodBoundary method
	) {
		ArrayList<P3MethodFileIndex.WriteRange> result = new ArrayList<>();
		for (P3ParserOperation operation : methodOperations(method)) {
			if (operation.lookupMode != P3LookupMode.WRITE) continue;
			result.add(new P3MethodFileIndex.WriteRange(
					operation.startOffset, operation.endOffset));
		}
		return result.isEmpty() ? List.of() : List.copyOf(result);
	}

	@NotNull Supplier<Map<String, List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier() {
		return this::parsedVariables;
	}

	@NotNull Set<String> parsedVariableKeys() {
		return Set.copyOf(parsedVariables().keySet());
	}

	@NotNull Parser3ClassUtils.CommentOffsetIndex commentOffsets() {
		if (commentOffsets == null) {
			commentOffsets = Parser3ClassUtils.buildCommentOffsetIndex(text);
		}
		return commentOffsets;
	}

	@NotNull Map<String, P3ResolvedValue> sameFileMethodResultCache() {
		return sameFileMethodResultCache;
	}

	@NotNull Set<String> sameFileMethodResultInProgress() {
		return sameFileMethodResultInProgress;
	}

	private @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables() {
		ensureOperations();
		return parsedVariables;
	}

	private synchronized void ensureOperations() {
		if (operations != null) return;
		ProgressManager.checkCanceled();
		long parseStart = P3CompletionPerfLog.now();
		P3VariableParser.ParseResult parsedData = P3VariableParser.parseWithOperations(
				text, classes, methods, commentOffsets());
		P3CompletionPerfLog.recordStage("P3MethodFileAnalysis", "stage=parseWithOperations",
				P3CompletionPerfLog.now() - parseStart);
		List<P3ParserOperation> parsed = parsedData.operations;
		long groupingStart = P3CompletionPerfLog.now();
		Map<Integer, List<P3ParserOperation>> grouped = new HashMap<>(Math.max(16, methods.size() * 2));
		for (int i = 0; i < parsed.size(); i++) {
			checkCanceled(i);
			P3ParserOperation operation = parsed.get(i);
			Parser3ClassUtils.MethodBoundary method = findMethodAtOffset(operation.startOffset);
			if (method == null) continue;
			if (!Objects.equals(operation.ownerClass, method.ownerClass)) continue;
			if (!Objects.equals(operation.ownerMethod, method.name)) continue;
			grouped.computeIfAbsent(method.start, ignored -> new ArrayList<>()).add(operation);
		}
		for (Map.Entry<Integer, List<P3ParserOperation>> entry : grouped.entrySet()) {
			entry.setValue(List.copyOf(entry.getValue()));
		}
		Map<String, List<P3VariableFileIndex.VariableRecord>> scopedVariables = ScopedVariableMap.create(parsedData.variables);
		P3CompletionPerfLog.recordStage("P3MethodFileAnalysis", "stage=groupOperations",
				P3CompletionPerfLog.now() - groupingStart);
		long cyclesStart = P3CompletionPerfLog.now();
		Set<Integer> cycleAffected = findCycleAffectedMethods(grouped);
		P3CompletionPerfLog.recordStage("P3MethodFileAnalysis", "stage=cycleGraph",
				P3CompletionPerfLog.now() - cyclesStart);
		P3CompletionPerfLog.recordParsedChars("methodFileAnalysis", text.length());
		P3CompletionPerfLog.recordCounter("operations.grouped", parsed.size());
		P3CompletionPerfLog.recordCounter("methodResult.cycleAffected", cycleAffected.size());
		parsedVariables = scopedVariables;
		operationsByMethodStart = grouped;
		cycleAffectedMethodStarts = cycleAffected;
		// Готовность публикуется только после всех отменяемых этапов общего разбора.
		operations = List.copyOf(parsed);
	}

	private boolean isCycleAffected(@NotNull Parser3ClassUtils.MethodBoundary method) {
		ensureOperations();
		return cycleAffectedMethodStarts.contains(method.start);
	}

	private @NotNull Set<Integer> findCycleAffectedMethods(
			@NotNull Map<Integer, List<P3ParserOperation>> grouped
	) {
		Map<Integer, Set<Integer>> dependencies = new HashMap<>();
		for (int methodIndex = 0; methodIndex < methods.size(); methodIndex++) {
			checkCanceled(methodIndex);
			Parser3ClassUtils.MethodBoundary method = methods.get(methodIndex);
			List<P3ParserOperation> methodOperations = grouped.getOrDefault(method.start, List.of());
			for (int operationIndex = 0; operationIndex < methodOperations.size(); operationIndex++) {
				checkCanceled(operationIndex);
				P3ParserOperation operation = methodOperations.get(operationIndex);
				if (!mayReferenceSameFileMethod(operation)) continue;
				P3ResolvedValue value = P3MethodResultResolver.valueFromOperationForFileAnalysis(text, operation);
				collectSameFileTargets(method, value,
						dependencies.computeIfAbsent(method.start, ignored -> new HashSet<>()));
			}
		}

		Map<Integer, Set<Integer>> reverseDependencies = new HashMap<>();
		java.util.ArrayDeque<Integer> acyclicQueue = new java.util.ArrayDeque<>();
		Set<Integer> affected = new HashSet<>();
		for (int methodIndex = 0; methodIndex < methods.size(); methodIndex++) {
			checkCanceled(methodIndex);
			Parser3ClassUtils.MethodBoundary method = methods.get(methodIndex);
			affected.add(method.start);
			Set<Integer> methodDependencies = dependencies.getOrDefault(method.start, Set.of());
			if (methodDependencies.isEmpty()) acyclicQueue.add(method.start);
			int dependencyIndex = 0;
			for (Integer dependency : methodDependencies) {
				checkCanceled(dependencyIndex++);
				reverseDependencies.computeIfAbsent(dependency, ignored -> new HashSet<>()).add(method.start);
			}
		}

		int removedCount = 0;
		while (!acyclicQueue.isEmpty()) {
			checkCanceled(removedCount++);
			Integer acyclicMethod = acyclicQueue.removeFirst();
			if (!affected.remove(acyclicMethod)) continue;
			int dependantIndex = 0;
			for (Integer dependant : reverseDependencies.getOrDefault(acyclicMethod, Set.of())) {
				checkCanceled(dependantIndex++);
				Set<Integer> dependantEdges = dependencies.get(dependant);
				if (dependantEdges != null && dependantEdges.remove(acyclicMethod) && dependantEdges.isEmpty()) {
					acyclicQueue.addLast(dependant);
				}
			}
		}
		return affected;
	}

	private boolean mayReferenceSameFileMethod(@NotNull P3ParserOperation operation) {
		if (operation.valueShape != null && operation.valueShape.methodName != null) {
			return methodNames.contains(operation.valueShape.methodName);
		}
		int from = Math.max(0, Math.min(operation.startOffset, text.length()));
		int to = Math.max(from, Math.min(operation.endOffset, text.length()));
		int methodMarker = text.indexOf('^', from);
		if (methodMarker < 0 || methodMarker >= to) return false;
		for (int i = from; i < to; ) {
			if (((i - from) & 255) == 0) ProgressManager.checkCanceled();
			if (!Parser3IdentifierUtils.isIdentifierStart(text.charAt(i))) {
				i++;
				continue;
			}
			int start = i++;
			while (i < to
					&& Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(i))) {
				i++;
			}
			if (methodNames.contains(text.substring(start, i))) return true;
		}
		return false;
	}

	private void collectSameFileTargets(
			@NotNull Parser3ClassUtils.MethodBoundary caller,
			@Nullable P3ResolvedValue value,
			@NotNull Set<Integer> targets
	) {
		if (value == null) return;
		Parser3ClassUtils.MethodBoundary target = findSameFileTarget(
				caller,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
		if (target != null) targets.add(target.start);
		collectSameFileTargets(caller, value.hashKeys, targets);
	}

	private void collectSameFileTargets(
			@NotNull Parser3ClassUtils.MethodBoundary caller,
			@Nullable Map<String, P3HashEntry> entries,
			@NotNull Set<Integer> targets
	) {
		if (entries == null || entries.isEmpty()) return;
		int entryIndex = 0;
		for (P3HashEntry entry : entries.values()) {
			checkCanceled(entryIndex++);
			Parser3ClassUtils.MethodBoundary target = findSameFileTarget(
					caller,
					entry.methodName,
					entry.targetClassName,
					entry.receiverVarKey
			);
			if (target != null) targets.add(target.start);
			collectSameFileTargets(caller, entry.nestedKeys, targets);
		}
	}

	private @Nullable Parser3ClassUtils.MethodBoundary findSameFileTarget(
			@NotNull Parser3ClassUtils.MethodBoundary caller,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey
	) {
		if (methodName == null) return null;
		String targetOwnerClass = targetClassName;
		if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
				&& "self".equals(receiverVarKey)
				&& caller.ownerClass != null && !caller.ownerClass.isEmpty()) {
			targetOwnerClass = caller.ownerClass;
		}
		if (receiverVarKey != null
				&& !"self".equals(receiverVarKey)
				&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
			return null;
		}
		return methodsByOwnerAndName.get(new MethodLookupKey(targetOwnerClass, methodName));
	}

	private @Nullable Parser3ClassUtils.MethodBoundary findMethodAtOffset(int offset) {
		int low = 0;
		int high = methods.size() - 1;
		while (low <= high) {
			int middle = (low + high) >>> 1;
			Parser3ClassUtils.MethodBoundary method = methods.get(middle);
			if (offset < method.start) {
				high = middle - 1;
			} else if (offset >= method.end) {
				low = middle + 1;
			} else {
				return method;
			}
		}
		return null;
	}

	private static void checkCanceled(int index) {
		if ((index & 127) == 0) {
			ProgressManager.checkCanceled();
		}
	}

	private static final class ScopedVariableMap
			extends java.util.AbstractMap<String, List<P3VariableFileIndex.VariableRecord>>
			implements P3VariableParser.ScopedVariableRecordLookup {

		private final @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> delegate;
		private final @NotNull Map<String, Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>>>
				recordsByOwner;

		private ScopedVariableMap(
				@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> delegate,
				@NotNull Map<String, Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>>>
						recordsByOwner
		) {
			this.delegate = delegate;
			this.recordsByOwner = recordsByOwner;
		}

		static @NotNull ScopedVariableMap create(
				@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> source
		) {
			Map<String, Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>>> grouped =
					new HashMap<>(Math.max(16, source.size() * 2));
			int recordIndex = 0;
			for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : source.entrySet()) {
				Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>> byOwner =
						grouped.computeIfAbsent(entry.getKey(), ignored -> new HashMap<>());
				for (P3VariableFileIndex.VariableRecord record : entry.getValue()) {
					checkCanceled(recordIndex++);
					VariableOwnerKey ownerKey = new VariableOwnerKey(record.ownerClass, record.ownerMethod);
					byOwner.computeIfAbsent(ownerKey, ignored -> new ArrayList<>()).add(record);
				}
			}
			for (Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>> byOwner : grouped.values()) {
				for (Map.Entry<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>> entry : byOwner.entrySet()) {
					entry.setValue(List.copyOf(entry.getValue()));
				}
			}
			return new ScopedVariableMap(source, grouped);
		}

		@Override
		public @Nullable List<P3VariableFileIndex.VariableRecord> recordsFor(
				@NotNull String varKey,
				@Nullable String ownerClass,
				@Nullable String ownerMethod
		) {
			Map<VariableOwnerKey, List<P3VariableFileIndex.VariableRecord>> byOwner = recordsByOwner.get(varKey);
			return byOwner != null ? byOwner.get(new VariableOwnerKey(ownerClass, ownerMethod)) : null;
		}

		@Override
		public @Nullable List<P3VariableFileIndex.VariableRecord> get(Object key) {
			return delegate.get(key);
		}

		@Override
		public boolean containsKey(Object key) {
			return delegate.containsKey(key);
		}

		@Override
		public int size() {
			return delegate.size();
		}

		@Override
		public @NotNull Set<Entry<String, List<P3VariableFileIndex.VariableRecord>>> entrySet() {
			return delegate.entrySet();
		}
	}

	private record VariableOwnerKey(
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
	}

	private record MethodLookupKey(
			@Nullable String ownerClass,
			@NotNull String methodName
	) {
	}
}
