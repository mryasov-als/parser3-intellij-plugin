package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shape значения после резолва: тип, колонки таблицы и hash-ключи.
 */
public final class P3ResolvedShape {
	public final @NotNull String className;
	public final @Nullable List<String> columns;
	public final @Nullable String columnShape;
	public final @Nullable Map<String, P3HashEntry> hashKeys;
	public final @Nullable String sourceVarKey;
	public final @NotNull P3SourceRef sourceRef;
	public final @Nullable List<String> hashSourceVars;
	public final @Nullable String methodName;
	public final @Nullable String targetClassName;
	public final @Nullable String receiverVarKey;
	public final boolean dynamicAccess;

	public P3ResolvedShape(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String columnShape,
			@Nullable Map<String, P3HashEntry> hashKeys
	) {
		this(className, columns, columnShape, hashKeys, null, null, null, null, null);
	}

	public P3ResolvedShape(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String columnShape,
			@Nullable Map<String, P3HashEntry> hashKeys,
			@Nullable String sourceVarKey,
			@Nullable List<String> hashSourceVars,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey
	) {
		this(className, columns, columnShape, hashKeys, sourceVarKey, hashSourceVars, methodName, targetClassName, receiverVarKey, false);
	}

	public P3ResolvedShape(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String columnShape,
			@Nullable Map<String, P3HashEntry> hashKeys,
			@Nullable String sourceVarKey,
			@Nullable List<String> hashSourceVars,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey,
			boolean dynamicAccess
	) {
		this.className = className;
		this.columns = columns;
		this.columnShape = columnShape;
		this.hashKeys = hashKeys != null && hashKeys.isEmpty() ? null : hashKeys;
		this.sourceVarKey = sourceVarKey;
		this.sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		this.hashSourceVars = hashSourceVars != null && hashSourceVars.isEmpty() ? null : hashSourceVars;
		this.methodName = methodName;
		this.targetClassName = targetClassName;
		this.receiverVarKey = receiverVarKey;
		this.dynamicAccess = dynamicAccess;
	}

	public static @NotNull P3ResolvedShape fromHashEntry(@NotNull P3HashEntry entry) {
		return new P3ResolvedShape(entry.className, entry.columns, entry.columnShape,
				normalizeArrayLikeNestedKeys(entry),
				entry.sourceVarKey,
				null,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey,
				false);
	}

	private static @Nullable Map<String, P3HashEntry> normalizeArrayLikeNestedKeys(@NotNull P3HashEntry entry) {
		Map<String, P3HashEntry> keys = entry.nestedKeys;
		if (keys == null || keys.isEmpty() || !keys.containsKey("*") || !hasNumericKey(keys)) {
			return keys;
		}
		P3HashEntry wildcard = keys.get("*");
		Map<String, P3HashEntry> wildcardNested = wildcard != null ? wildcard.nestedKeys : null;
		LinkedHashMap<String, P3HashEntry> result = new LinkedHashMap<>();
		boolean changed = false;
		for (Map.Entry<String, P3HashEntry> keyEntry : keys.entrySet()) {
			String key = keyEntry.getKey();
			P3HashEntry info = keyEntry.getValue();
			if (!"*".equals(key)
					&& !isNumericKey(key)
					&& wildcardNested != null
					&& wildcardNested.containsKey(key)) {
				changed = true;
				continue;
			}
			if (!"*".equals(key)
					&& !isNumericKey(key)
					&& entry.offset >= 0
					&& info != null
					&& info.offset >= 0
					&& info.offset < entry.offset) {
				changed = true;
				continue;
			}
			result.put(key, info);
		}
		return changed ? result : keys;
	}

	private static boolean hasNumericKey(@NotNull Map<String, P3HashEntry> keys) {
		for (String key : keys.keySet()) {
			if (isNumericKey(key)) return true;
		}
		return false;
	}

	private static boolean isNumericKey(@NotNull String key) {
		if (key.isEmpty()) return false;
		for (int i = 0; i < key.length(); i++) {
			if (!Character.isDigit(key.charAt(i))) return false;
		}
		return true;
	}

	public static @NotNull P3ResolvedShape fromValue(@NotNull P3ResolvedValue value) {
		return new P3ResolvedShape(
				value.className,
				value.columns,
				value.columnShape,
				value.hashKeys,
				value.sourceVarKey,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	public static @NotNull P3ResolvedShape fromChain(@NotNull P3VariableIndex.ChainResolveInfo info) {
		String className = info.className != null ? info.className : P3VariableFileIndex.UNKNOWN_TYPE;
		return new P3ResolvedShape(className, info.columns, info.columnShape, info.hashKeys);
	}

	/**
	 * Сливает shape реального значения и guard/stub-формы без потери более точной структуры.
	 * Левая сторона сохраняет приоритет для concrete-типа, правая добавляет недостающие ключи и колонки.
	 */
	public static @NotNull P3ResolvedShape mergeGuardStub(
			@NotNull P3ResolvedShape primary,
			@NotNull P3ResolvedShape guardStub
	) {
		String className = isConcreteClassName(primary.className) || !isConcreteClassName(guardStub.className)
				? primary.className
				: guardStub.className;
		return new P3ResolvedShape(
				className,
				primary.columns != null ? primary.columns : guardStub.columns,
				primary.columnShape != null ? primary.columnShape : guardStub.columnShape,
				P3VariableEffectiveShape.mergeHashEntryMaps(primary.hashKeys, guardStub.hashKeys),
				primary.sourceVarKey != null ? primary.sourceVarKey : guardStub.sourceVarKey,
				primary.hashSourceVars != null ? primary.hashSourceVars : guardStub.hashSourceVars,
				primary.methodName != null ? primary.methodName : guardStub.methodName,
				primary.targetClassName != null ? primary.targetClassName : guardStub.targetClassName,
				primary.receiverVarKey != null ? primary.receiverVarKey : guardStub.receiverVarKey,
				primary.dynamicAccess || guardStub.dynamicAccess
		);
	}

	public @NotNull P3ResolvedShape withDynamicAccess() {
		if (dynamicAccess) return this;
		return new P3ResolvedShape(
				className,
				columns,
				columnShape,
				hashKeys,
				sourceVarKey,
				hashSourceVars,
				methodName,
				targetClassName,
				receiverVarKey,
				true
		);
	}

	/**
	 * Объект класса отличается от обычного экземпляра точным source $Class:CLASS.
	 */
	public boolean isClassObject() {
		String sourceClassName = sourceRef.classObjectName();
		return sourceClassName != null && sourceClassName.equals(className);
	}

	private static boolean isConcreteClassName(@Nullable String className) {
		return className != null
				&& !className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
	}

	public @NotNull P3ResolvedValue toResolvedValue() {
		return new P3ResolvedValue(
				className,
				columns,
				columnShape,
				sourceVarKey,
				hashKeys,
				hashSourceVars,
				methodName,
				targetClassName,
				receiverVarKey,
				dynamicAccess
		);
	}
}
