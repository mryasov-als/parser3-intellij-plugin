package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Единая таблица runtime-методов, которые создают неявные переменные.
 */
public final class P3ImplicitBindingSemantics {
	public static final class ScopeIndex {
		private final @NotNull Map<BindingVariableKey, List<P3IteratorBindingOperation>>
				bindingsByVariable;

		private ScopeIndex(@NotNull List<P3ParserOperation> operations) {
			Map<BindingVariableKey, List<P3IteratorBindingOperation>> bindings =
					new HashMap<>();
			for (P3ParserOperation operation : operations) {
				if (!(operation instanceof P3IteratorBindingOperation binding)) {
					continue;
				}
				addBindingVariable(bindings, binding, binding.keyParameterName);
				addBindingVariable(bindings, binding, binding.valueParameterName);
			}
			Map<BindingVariableKey, List<P3IteratorBindingOperation>> immutable =
					new HashMap<>();
			for (Map.Entry<BindingVariableKey, List<P3IteratorBindingOperation>> entry
					: bindings.entrySet()) {
				immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
			}
			this.bindingsByVariable = Map.copyOf(immutable);
		}

		public @Nullable P3IteratorBindingOperation find(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String variableName,
				int offset
		) {
			List<P3IteratorBindingOperation> bindings = bindingsByVariable.get(
					new BindingVariableKey(ownerClass, ownerMethod, variableName));
			if (bindings == null) {
				return null;
			}
			for (int index = bindings.size() - 1; index >= 0; index--) {
				P3IteratorBindingOperation binding = bindings.get(index);
				if (isDeclarationOffset(binding, variableName, offset)
						|| offset >= binding.bindingStartOffset
						&& (binding.bindingEndOffset < 0
								|| offset <= binding.bindingEndOffset)) {
					return binding;
				}
			}
			return null;
		}

		private static void addBindingVariable(
				@NotNull Map<
						BindingVariableKey,
						List<P3IteratorBindingOperation>> bindings,
				@NotNull P3IteratorBindingOperation binding,
				@Nullable String variableName
		) {
			if (variableName == null || variableName.isEmpty()) {
				return;
			}
			bindings.computeIfAbsent(
							new BindingVariableKey(
									binding.ownerClass,
									binding.ownerMethod,
									variableName),
							ignored -> new ArrayList<>())
					.add(binding);
		}

		private static boolean isDeclarationOffset(
				@NotNull P3IteratorBindingOperation binding,
				@NotNull String variableName,
				int offset
		) {
			return variableName.equals(binding.keyParameterName)
							&& offset == binding.keyParameterOffset
					|| variableName.equals(binding.valueParameterName)
							&& offset == binding.valueParameterOffset;
		}
	}

	private P3ImplicitBindingSemantics() {
	}

	public static @NotNull ScopeIndex scopeIndex(
			@NotNull List<P3ParserOperation> operations
	) {
		return new ScopeIndex(operations);
	}

	public static boolean isBindingMethodLocal(
			@NotNull P3IteratorBindingOperation binding
	) {
		return binding.ownerMethod != null || binding.bindingKind.isTemporary();
	}

	public static boolean supports(
			@NotNull P3BindingKind bindingKind,
			@Nullable String receiverClass,
			@Nullable String methodName
	) {
		if (bindingKind == P3BindingKind.SYSTEM_FOR
				|| bindingKind == P3BindingKind.TRY_EXCEPTION
				|| bindingKind == P3BindingKind.CACHE_EXCEPTION) {
			return true;
		}
		if (!isKnownClass(receiverClass)) {
			// Неизвестный динамический receiver нельзя отвергать без доказательства.
			return true;
		}
		if (bindingKind == P3BindingKind.STRING_MATCH) {
			return "string".equalsIgnoreCase(receiverClass);
		}
		if (bindingKind != P3BindingKind.COLLECTION_ITERATOR
				|| methodName == null) {
			return false;
		}
		if ("array".equalsIgnoreCase(receiverClass)) {
			return "for".equals(methodName)
					|| "foreach".equals(methodName)
					|| "select".equals(methodName)
					|| "sort".equals(methodName);
		}
		if ("hash".equalsIgnoreCase(receiverClass)) {
			// Сохраняем совместимость проектов и старых тестов плагина с hash.for.
			return "for".equals(methodName)
					|| "foreach".equals(methodName)
					|| "select".equals(methodName)
					|| "sort".equals(methodName);
		}
		if ("table".equalsIgnoreCase(receiverClass)) {
			return "foreach".equals(methodName);
		}
		return "hashfile".equalsIgnoreCase(receiverClass)
				&& "foreach".equals(methodName);
	}

	public static boolean isKnownClass(@Nullable String className) {
		return className != null
				&& !className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(
						className
				);
	}

	/**
	 * Убирает ложные binding-и, когда тип receiver-а уже однозначно известен
	 * из предшествующих операций того же метода. Неизвестные типы остаются
	 * кандидатами для project-aware resolver-а.
	 */
	public static @NotNull List<P3ParserOperation> normalizeStaticallyKnownBindings(
			@NotNull List<P3ParserOperation> operations
	) {
		if (operations.isEmpty()) {
			return operations;
		}
		Map<LocalValueKey, String> knownClasses = new HashMap<>();
		List<P3ParserOperation> result = new ArrayList<>(operations.size());
		for (P3ParserOperation operation : operations) {
			if (operation instanceof P3IteratorBindingOperation binding
					&& !supports(
							binding.bindingKind,
							knownReceiverClass(binding, knownClasses),
							bindingMethodName(binding))) {
				if (binding.bindingKind == P3BindingKind.COLLECTION_ITERATOR) {
					result.add(asOrdinaryCall(binding));
				}
				continue;
			}
			result.add(operation);
			updateKnownClass(operation, knownClasses);
		}
		return List.copyOf(result);
	}

	public static @NotNull P3CallOperation asOrdinaryCall(
			@NotNull P3IteratorBindingOperation binding
	) {
		return new P3CallOperation(
				binding.expression,
				binding.root,
				binding.segments,
				binding.segmentOffsets,
				binding.segmentEndOffsets,
				binding.segmentAccessKinds,
				binding.startOffset,
				binding.endOffset,
				binding.ownerClass,
				binding.ownerMethod
		);
	}

	private static @Nullable String knownReceiverClass(
			@NotNull P3IteratorBindingOperation binding,
			@NotNull Map<LocalValueKey, String> knownClasses
	) {
		String staticReceiverClass = staticReceiverClass(binding);
		if (staticReceiverClass != null) {
			return staticReceiverClass;
		}
		if (binding.receiverExpression.isEmpty()) {
			return null;
		}
		return knownClasses.get(new LocalValueKey(
				binding.ownerClass,
				binding.ownerMethod,
				normalizeExpression(binding.receiverExpression)));
	}

	private static @Nullable String staticReceiverClass(
			@NotNull P3IteratorBindingOperation binding
	) {
		if (binding.segments.size() < 2 || binding.expression.isEmpty()) {
			return null;
		}
		String receiver = binding.segments.get(0);
		int separatorOffset = 1 + receiver.length();
		if (binding.expression.charAt(0) != '^'
				|| separatorOffset >= binding.expression.length()
				|| binding.expression.charAt(separatorOffset) != ':') {
			return null;
		}
		return receiver;
	}

	private static @Nullable String bindingMethodName(
			@NotNull P3IteratorBindingOperation binding
	) {
		return binding.segments.isEmpty()
				? null
				: binding.segments.get(binding.segments.size() - 1);
	}

	private static void updateKnownClass(
			@NotNull P3ParserOperation operation,
			@NotNull Map<LocalValueKey, String> knownClasses
	) {
		if (operation.valueShape != null) {
			LocalValueKey target = localValueKey(operation, operation.expression);
			String className = operation.valueShape.className;
			if (isKnownClass(className)) {
				knownClasses.put(target, className);
			} else {
				knownClasses.remove(target);
			}
			return;
		}
		if (operation instanceof P3AssignmentOperation) {
			knownClasses.remove(localValueKey(operation, operation.expression));
			return;
		}
		if (operation instanceof P3AliasOperation alias
				&& alias.sourceExpression != null) {
			copyKnownClass(
					operation,
					alias.sourceExpression,
					knownClasses);
			return;
		}
		if (operation instanceof P3CopyOperation copy
				&& copy.sourceExpression != null) {
			copyKnownClass(
					operation,
					copy.sourceExpression,
					knownClasses);
		}
	}

	private static void copyKnownClass(
			@NotNull P3ParserOperation operation,
			@NotNull String sourceExpression,
			@NotNull Map<LocalValueKey, String> knownClasses
	) {
		LocalValueKey target = localValueKey(operation, operation.expression);
		String sourceClass = knownClasses.get(
				localValueKey(operation, sourceExpression));
		if (sourceClass != null) {
			knownClasses.put(target, sourceClass);
		} else {
			knownClasses.remove(target);
		}
	}

	private static @NotNull LocalValueKey localValueKey(
			@NotNull P3ParserOperation operation,
			@NotNull String expression
	) {
		return new LocalValueKey(
				operation.ownerClass,
				operation.ownerMethod,
				normalizeExpression(expression));
	}

	private static @NotNull String normalizeExpression(
			@NotNull String expression
	) {
		String normalized = expression.trim();
		return normalized.startsWith("$")
				? normalized
				: "$" + normalized;
	}

	private static final class LocalValueKey {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;
		private final @NotNull String expression;

		private LocalValueKey(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String expression
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.expression = expression;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof LocalValueKey key)) return false;
			return Objects.equals(ownerClass, key.ownerClass)
					&& Objects.equals(ownerMethod, key.ownerMethod)
					&& expression.equals(key.expression);
		}

		@Override
		public int hashCode() {
			return Objects.hash(ownerClass, ownerMethod, expression);
		}
	}

	private static final class BindingVariableKey {
		private final @Nullable String ownerClass;
		private final @Nullable String ownerMethod;
		private final @NotNull String variableName;

		private BindingVariableKey(
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull String variableName
		) {
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.variableName = variableName;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof BindingVariableKey key)) return false;
			return Objects.equals(ownerClass, key.ownerClass)
					&& Objects.equals(ownerMethod, key.ownerMethod)
					&& variableName.equals(key.variableName);
		}

		@Override
		public int hashCode() {
			return Objects.hash(ownerClass, ownerMethod, variableName);
		}
	}
}
