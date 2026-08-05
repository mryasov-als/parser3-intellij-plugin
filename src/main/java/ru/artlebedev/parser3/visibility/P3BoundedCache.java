package ru.artlebedev.parser3.visibility;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Небольшой потокобезопасный LRU для memo-значений внутри scope snapshot.
 */
final class P3BoundedCache<K, V> {

	private final int maxSize;
	private final @NotNull LinkedHashMap<K, V> values =
			new LinkedHashMap<>(16, 0.75f, true);

	P3BoundedCache(int maxSize) {
		if (maxSize <= 0) throw new IllegalArgumentException("maxSize должен быть положительным");
		this.maxSize = maxSize;
	}

	synchronized @Nullable V get(@NotNull K key) {
		return values.get(key);
	}

	synchronized @NotNull V putIfAbsent(@NotNull K key, @NotNull V value) {
		V existing = values.get(key);
		if (existing != null) return existing;
		values.put(key, value);
		if (values.size() > maxSize) {
			Map.Entry<K, V> eldest = values.entrySet().iterator().next();
			values.remove(eldest.getKey());
		}
		return value;
	}

	synchronized int size() {
		return values.size();
	}
}
