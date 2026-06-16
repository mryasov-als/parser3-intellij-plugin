package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Описание эффектов встроенных Parser3-методов для operation/value-слоя.
 * Реальные shape-выводы пока остаются в parser helpers, но список эффектов хранится в одном месте.
 */
public final class P3BuiltinEffectRegistry {
	public enum ValueEffect {
		SELF_MUTATION,
		NEW_VALUE,
		COPY,
		REFERENCE,
		UNKNOWN_DYNAMIC
	}

	public static final class BuiltinEffect {
		public final @NotNull String className;
		public final @NotNull String methodName;
		public final @NotNull ValueEffect effect;
		public final boolean preservesProvenance;
		public final boolean parserMutationOperation;

		private BuiltinEffect(
				@NotNull String className,
				@NotNull String methodName,
				@NotNull ValueEffect effect,
				boolean preservesProvenance,
				boolean parserMutationOperation
		) {
			this.className = className;
			this.methodName = methodName;
			this.effect = effect;
			this.preservesProvenance = preservesProvenance;
			this.parserMutationOperation = parserMutationOperation;
		}
	}

	private static final Map<String, BuiltinEffect> EFFECTS = buildEffects();

	private P3BuiltinEffectRegistry() {
	}

	public static @Nullable BuiltinEffect find(@NotNull String className, @NotNull String methodName) {
		return EFFECTS.get(key(className, methodName));
	}

	public static @NotNull BuiltinEffect effectOrUnknown(@NotNull String className, @NotNull String methodName) {
		BuiltinEffect known = find(className, methodName);
		if (known != null) {
			return known;
		}
		return new BuiltinEffect(className, methodName, ValueEffect.UNKNOWN_DYNAMIC, false, false);
	}

	public static @NotNull List<BuiltinEffect> all() {
		return Collections.unmodifiableList(new ArrayList<>(EFFECTS.values()));
	}

	public static boolean isParserMutationMethodName(@NotNull String methodName) {
		for (BuiltinEffect effect : EFFECTS.values()) {
			if (effect.parserMutationOperation && effect.methodName.equals(methodName)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull Map<String, BuiltinEffect> buildEffects() {
		LinkedHashMap<String, BuiltinEffect> result = new LinkedHashMap<>();

		registerHash(result);
		registerArray(result);
		registerTable(result);

		return result;
	}

	private static void registerHash(@NotNull Map<String, BuiltinEffect> result) {
		effect(result, "hash", "create", ValueEffect.COPY, true, false);
		effect(result, "hash", "add", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "hash", "sub", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "hash", "delete", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "hash", "set", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "hash", "rename", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "hash", "union", ValueEffect.NEW_VALUE, true, false);
		effect(result, "hash", "intersection", ValueEffect.NEW_VALUE, true, false);
		effect(result, "hash", "select", ValueEffect.NEW_VALUE, true, false);
		effect(result, "hash", "reverse", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "hash", "array", ValueEffect.NEW_VALUE, true, false);
		effect(result, "hash", "sql", ValueEffect.NEW_VALUE, true, true);
	}

	private static void registerArray(@NotNull Map<String, BuiltinEffect> result) {
		effect(result, "array", "copy", ValueEffect.COPY, true, false);
		effect(result, "array", "add", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "join", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "create", ValueEffect.NEW_VALUE, true, false);
		effect(result, "array", "append", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "push", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "insert", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "delete", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "array", "remove", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "array", "pop", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "array", "set", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "array", "compact", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "left", ValueEffect.NEW_VALUE, true, false);
		effect(result, "array", "right", ValueEffect.NEW_VALUE, true, false);
		effect(result, "array", "mid", ValueEffect.NEW_VALUE, true, false);
		effect(result, "array", "select", ValueEffect.NEW_VALUE, true, false);
		effect(result, "array", "reverse", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "array", "sql", ValueEffect.NEW_VALUE, true, true);
	}

	private static void registerTable(@NotNull Map<String, BuiltinEffect> result) {
		effect(result, "table", "create", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "set", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "table", "load", ValueEffect.NEW_VALUE, false, false);
		effect(result, "table", "append", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "table", "insert", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "table", "delete", ValueEffect.SELF_MUTATION, false, true);
		effect(result, "table", "join", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "table", "sql", ValueEffect.NEW_VALUE, true, true);
		effect(result, "table", "rename", ValueEffect.SELF_MUTATION, true, true);
		effect(result, "table", "hash", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "array", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "cells", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "sort", ValueEffect.SELF_MUTATION, true, false);
		effect(result, "table", "select", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "columns", ValueEffect.NEW_VALUE, true, false);
		effect(result, "table", "flip", ValueEffect.NEW_VALUE, true, false);
	}

	private static void effect(
			@NotNull Map<String, BuiltinEffect> result,
			@NotNull String className,
			@NotNull String methodName,
			@NotNull ValueEffect effect,
			boolean preservesProvenance,
			boolean parserMutationOperation
	) {
		result.put(key(className, methodName),
				new BuiltinEffect(className, methodName, effect, preservesProvenance, parserMutationOperation));
	}

	private static @NotNull String key(@NotNull String className, @NotNull String methodName) {
		return className + "::" + methodName;
	}
}
