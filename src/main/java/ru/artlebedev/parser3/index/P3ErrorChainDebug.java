package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Узкая диагностика для разбора цепочек вида $add.errors.*.
 */
final class P3ErrorChainDebug {
	static final boolean ENABLED = false;
	private static final int KEY_LIMIT = 8;

	private P3ErrorChainDebug() {
	}

	static boolean matchesChain(@Nullable String chain, @Nullable VirtualFile file) {
		if (!ENABLED) return false;
		String normalized = normalize(chain);
		return normalized.contains("add") || normalized.contains("errors");
	}

	static boolean matchesMethod(@Nullable String methodName, @Nullable String ownerClass) {
		if (!ENABLED) return false;
		String method = normalize(methodName);
		String owner = normalize(ownerClass);
		return "savedata".equals(method)
				|| "checkvalid".equals(method)
				|| "getfielderror".equals(method)
				|| "clients".equals(owner)
				|| "data".equals(owner);
	}

	static boolean matchesEntry(@Nullable String entryKey, @Nullable P3HashEntry entry) {
		if (!ENABLED) return false;
		String key = normalize(entryKey);
		return "errors".equals(key)
				|| entryHasInterestingMethod(entry)
				|| containsNestedErrors(entry != null ? entry.nestedKeys : null);
	}

	static boolean matchesShape(@Nullable P3ResolvedShape shape) {
		if (!ENABLED || shape == null) return false;
		return matchesMethod(shape.methodName, shape.targetClassName)
				|| containsNestedErrors(shape.hashKeys);
	}

	static boolean matchesValue(@Nullable P3ResolvedValue value) {
		if (!ENABLED || value == null) return false;
		return matchesMethod(value.methodName, value.targetClassName)
				|| containsNestedErrors(value.hashKeys);
	}

	static boolean containsInterestingKey(@Nullable Map<String, P3HashEntry> keys) {
		if (!ENABLED || keys == null || keys.isEmpty()) return false;
		return keys.containsKey("errors")
				|| keys.containsKey("type")
				|| keys.containsKey("0")
				|| keys.containsKey("*");
	}

	private static boolean containsNestedErrors(@Nullable Map<String, P3HashEntry> keys) {
		return keys != null && keys.containsKey("errors");
	}

	static void log(@NotNull String place, @NotNull String message) {
		if (!ENABLED) return;
		System.out.println("[P3_ERROR_CHAIN] " + place + " " + message);
	}

	static @NotNull String shape(@Nullable P3ResolvedShape shape) {
		if (shape == null) return "shape=null";
		return "shape{class=" + shape.className
				+ ", keys=" + keys(shape.hashKeys)
				+ ", source=" + nullToDash(shape.sourceVarKey)
				+ ", method=" + nullToDash(shape.methodName)
				+ ", target=" + nullToDash(shape.targetClassName)
				+ ", receiver=" + nullToDash(shape.receiverVarKey)
				+ ", dynamic=" + shape.dynamicAccess
				+ "}";
	}

	static @NotNull String value(@Nullable P3ResolvedValue value) {
		if (value == null) return "value=null";
		return "value{class=" + value.className
				+ ", keys=" + keys(value.hashKeys)
				+ ", source=" + nullToDash(value.sourceVarKey)
				+ ", method=" + nullToDash(value.methodName)
				+ ", target=" + nullToDash(value.targetClassName)
				+ ", receiver=" + nullToDash(value.receiverVarKey)
				+ ", dynamic=" + value.dynamicAccess
				+ "}";
	}

	static @NotNull String entry(@Nullable P3HashEntry entry) {
		if (entry == null) return "entry=null";
		return "entry{class=" + entry.className
				+ ", keys=" + keys(entry.nestedKeys)
				+ ", offset=" + entry.offset
				+ ", file=" + (entry.file != null ? entry.file.getName() : "-")
				+ ", source=" + nullToDash(entry.sourceVarKey)
				+ ", method=" + nullToDash(entry.methodName)
				+ ", target=" + nullToDash(entry.targetClassName)
				+ ", receiver=" + nullToDash(entry.receiverVarKey)
				+ ", synthetic=" + entry.syntheticReadChain
				+ "}";
	}

	static @NotNull String keys(@Nullable Map<String, P3HashEntry> keys) {
		if (keys == null || keys.isEmpty()) return "[]";
		StringBuilder result = new StringBuilder("[");
		int count = 0;
		for (Map.Entry<String, P3HashEntry> key : keys.entrySet()) {
			if (count > 0) result.append(", ");
			if (count >= KEY_LIMIT) {
				result.append("...+").append(keys.size() - KEY_LIMIT);
				break;
			}
			result.append(key.getKey());
			P3HashEntry entry = key.getValue();
			if (entry != null) {
				result.append(":").append(entry.className);
				if (entry.nestedKeys != null && !entry.nestedKeys.isEmpty()) {
					result.append("{").append(entry.nestedKeys.size()).append("}");
				}
				if (entry.methodName != null) {
					result.append("#").append(entry.methodName);
				}
			}
			count++;
		}
		return result.append("]").toString();
	}

	private static boolean entryHasInterestingMethod(@Nullable P3HashEntry entry) {
		return entry != null && matchesMethod(entry.methodName, entry.targetClassName);
	}

	private static @NotNull String normalize(@Nullable String value) {
		return value != null ? value.toLowerCase() : "";
	}

	private static @NotNull String nullToDash(@Nullable String value) {
		return value != null && !value.isEmpty() ? value : "-";
	}
}
