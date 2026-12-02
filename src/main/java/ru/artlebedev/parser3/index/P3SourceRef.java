package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Typed-представление legacy sourceVarKey.
 * Старое строковое поле остаётся compatibility-форматом для индексов и старых API,
 * но новая логика должна читать семантику источника через этот класс.
 */
public final class P3SourceRef {
	public enum Kind {
		NONE,
		CHAIN,
		SNAPSHOT_CHAIN,
		FOREACH_VALUE,
		FOREACH_FIELD,
		HASH_OPERATION,
		TABLE_OPERATION,
		UNKNOWN_MARKER
	}

	private static final String SNAPSHOT_PREFIX = "hashsrc_at\n";
	private static final String FOREACH_PREFIX = "foreach:";
	private static final String FOREACH_FIELD_PREFIX = "foreach_field:";
	private static final String HASH_OPERATION_PREFIX = "hashop\n";
	private static final String TABLE_OPERATION_PREFIX = "tableop\n";

	public static final @NotNull P3SourceRef NONE = new P3SourceRef(
			Kind.NONE,
			null,
			null,
			-1
	);

	public final @NotNull Kind kind;
	public final @Nullable String legacyValue;
	public final @Nullable String expression;
	public final int lookupOffset;

	private P3SourceRef(
			@NotNull Kind kind,
			@Nullable String legacyValue,
			@Nullable String expression,
			int lookupOffset
	) {
		this.kind = kind;
		this.legacyValue = legacyValue;
		this.expression = expression;
		this.lookupOffset = lookupOffset;
	}

	public static @NotNull P3SourceRef fromLegacy(@Nullable String sourceVarKey) {
		if (sourceVarKey == null || sourceVarKey.isEmpty()) {
			return NONE;
		}
		if (sourceVarKey.startsWith(SNAPSHOT_PREFIX)) {
			SnapshotParts snapshot = parseSnapshot(sourceVarKey);
			return new P3SourceRef(
					Kind.SNAPSHOT_CHAIN,
					sourceVarKey,
					snapshot.expression,
					snapshot.lookupOffset
			);
		}
		return new P3SourceRef(
				kindOfExpression(sourceVarKey),
				sourceVarKey,
				sourceVarKey,
				-1
		);
	}

	public static @NotNull P3SourceRef snapshot(@NotNull String expression, int offset) {
		if (offset < 0) {
			return fromLegacy(expression);
		}
		return fromLegacy(SNAPSHOT_PREFIX + offset + "\n" + expression);
	}

	public @Nullable String toLegacyValue() {
		return legacyValue;
	}

	public @NotNull String expressionOrLegacy() {
		return expression != null ? expression : legacyValue != null ? legacyValue : "";
	}

	public boolean isPresent() {
		return kind != Kind.NONE;
	}

	public boolean isSnapshot() {
		return kind == Kind.SNAPSHOT_CHAIN;
	}

	public boolean isForeachScoped() {
		String source = expressionOrLegacy();
		return source.startsWith(FOREACH_PREFIX) || source.startsWith(FOREACH_FIELD_PREFIX);
	}

	public boolean isHashOperation() {
		return expressionOrLegacy().startsWith(HASH_OPERATION_PREFIX);
	}

	public boolean isTableOperation() {
		return expressionOrLegacy().startsWith(TABLE_OPERATION_PREFIX);
	}

	public boolean isOperationMarker() {
		return isHashOperation() || isTableOperation();
	}

	public boolean isWildcardChain() {
		return expressionOrLegacy().endsWith(".*");
	}

	public boolean isPlainChain() {
		return isPresent()
				&& !isForeachScoped()
				&& !isOperationMarker();
	}

	/**
	 * Возвращает имя класса только для точного объекта класса вида $Class:CLASS.
	 */
	public @Nullable String classObjectName() {
		String source = expressionOrLegacy();
		String normalizedExpression = !source.isEmpty() && source.charAt(0) == '$'
				? source.substring(1)
				: source;
		if (normalizedExpression.isEmpty()) return null;
		P3VariableAccessExpression expression =
				P3VariableAccessExpression.parse(normalizedExpression);
		if (expression.segments.size() != 1
				|| !expression.hasStaticReceiver()
				|| !"CLASS".equals(expression.lookupName)) {
			return null;
		}
		return expression.staticReceiverName;
	}

	public @NotNull P3SourceRef withSnapshotOffset(int offset) {
		if (!isPresent() || isSnapshot() || offset < 0) {
			return this;
		}
		return snapshot(expressionOrLegacy(), offset);
	}

	private static @NotNull Kind kindOfExpression(@NotNull String expression) {
		if (expression.startsWith(FOREACH_PREFIX)) {
			return Kind.FOREACH_VALUE;
		}
		if (expression.startsWith(FOREACH_FIELD_PREFIX)) {
			return Kind.FOREACH_FIELD;
		}
		if (expression.startsWith(HASH_OPERATION_PREFIX)) {
			return Kind.HASH_OPERATION;
		}
		if (expression.startsWith(TABLE_OPERATION_PREFIX)) {
			return Kind.TABLE_OPERATION;
		}
		return Kind.CHAIN;
	}

	private static @NotNull SnapshotParts parseSnapshot(@NotNull String sourceVarKey) {
		int firstNewLine = sourceVarKey.indexOf('\n');
		if (firstNewLine < 0) {
			return new SnapshotParts(sourceVarKey, -1);
		}
		int secondNewLine = sourceVarKey.indexOf('\n', firstNewLine + 1);
		if (secondNewLine < 0) {
			return new SnapshotParts(sourceVarKey, -1);
		}
		String expression = sourceVarKey.substring(secondNewLine + 1);
		int lookupOffset = -1;
		try {
			lookupOffset = Math.max(0, Integer.parseInt(sourceVarKey.substring(firstNewLine + 1, secondNewLine)) - 1);
		} catch (NumberFormatException ignored) {
			lookupOffset = -1;
		}
		return new SnapshotParts(expression, lookupOffset);
	}

	private static final class SnapshotParts {
		final @NotNull String expression;
		final int lookupOffset;

		SnapshotParts(@NotNull String expression, int lookupOffset) {
			this.expression = expression;
			this.lookupOffset = lookupOffset;
		}
	}
}
