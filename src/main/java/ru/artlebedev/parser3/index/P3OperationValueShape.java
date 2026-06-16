package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Shape значения, который вычислен уже на operation-слое.
 */
public final class P3OperationValueShape {
	public final @NotNull String className;
	public final @Nullable List<String> columns;
	public final @Nullable String columnShape;
	public final @Nullable String sourceVarKey;
	public final @Nullable String methodName;
	public final @Nullable String targetClassName;
	public final @Nullable String receiverVarKey;

	public P3OperationValueShape(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String columnShape
	) {
		this(className, columns, columnShape, null, null, null, null);
	}

	public P3OperationValueShape(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable String columnShape,
			@Nullable String sourceVarKey,
			@Nullable String methodName,
			@Nullable String targetClassName,
			@Nullable String receiverVarKey
	) {
		this.className = className;
		this.columns = columns != null ? List.copyOf(columns) : null;
		this.columnShape = columnShape;
		this.sourceVarKey = sourceVarKey;
		this.methodName = methodName;
		this.targetClassName = targetClassName;
		this.receiverVarKey = receiverVarKey;
	}

	public @NotNull P3ResolvedShape toResolvedShape() {
		return new P3ResolvedShape(className, columns, columnShape, null,
				sourceVarKey, null, methodName, targetClassName, receiverVarKey);
	}

	@Override
	public boolean equals(Object object) {
		if (this == object) return true;
		if (!(object instanceof P3OperationValueShape that)) return false;
		return className.equals(that.className)
				&& Objects.equals(columns, that.columns)
				&& Objects.equals(columnShape, that.columnShape)
				&& Objects.equals(sourceVarKey, that.sourceVarKey)
				&& Objects.equals(methodName, that.methodName)
				&& Objects.equals(targetClassName, that.targetClassName)
				&& Objects.equals(receiverVarKey, that.receiverVarKey);
	}

	@Override
	public int hashCode() {
		return Objects.hash(className, columns, columnShape, sourceVarKey, methodName, targetClassName, receiverVarKey);
	}
}
