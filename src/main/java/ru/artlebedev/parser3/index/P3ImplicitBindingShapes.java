package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Документированные формы временных переменных runtime Parser3.
 */
public final class P3ImplicitBindingShapes {
	public static final @NotNull Map<String, P3HashEntry> EXCEPTION_KEYS =
			createExceptionKeys();
	public static final @NotNull List<String> MATCH_COLUMNS =
			List.of("prematch", "match", "postmatch", "1");

	private P3ImplicitBindingShapes() {
	}

	public static @Nullable P3ResolvedShape valueShape(
			@NotNull P3BindingKind bindingKind
	) {
		return switch (bindingKind) {
			case SYSTEM_FOR ->
					new P3ResolvedShape("int", null, null, null);
			case TRY_EXCEPTION, CACHE_EXCEPTION ->
					new P3ResolvedShape("hash", null, null, EXCEPTION_KEYS);
			case STRING_MATCH ->
					new P3ResolvedShape(
							"table",
							MATCH_COLUMNS,
							null,
							null);
			case COLLECTION_ITERATOR -> null;
		};
	}

	private static @NotNull Map<String, P3HashEntry> createExceptionKeys() {
		Map<String, P3HashEntry> keys = new LinkedHashMap<>();
		keys.put("type", unknownEntry());
		keys.put("source", unknownEntry());
		keys.put("comment", unknownEntry());
		keys.put("file", unknownEntry());
		keys.put("lineno", unknownEntry());
		keys.put("colno", unknownEntry());
		keys.put("handled", unknownEntry());
		return Collections.unmodifiableMap(new LinkedHashMap<>(keys));
	}

	private static @NotNull P3HashEntry unknownEntry() {
		return new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, -1);
	}
}
