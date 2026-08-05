package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.model.P3MethodDeclaration;

/**
 * Результат резолва значения, возвращаемого Parser3-методом.
 * Единственный источник shape/provenance — valueRef.
 */
public final class P3ResolvedMethodResult {
	public final @NotNull String methodName;
	public final @Nullable String ownerClass;
	public final @NotNull P3ResolvedValueRef valueRef;

	public P3ResolvedMethodResult(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull P3ResolvedValueRef valueRef
	) {
		this.methodName = methodName;
		this.ownerClass = ownerClass;
		this.valueRef = valueRef;
	}

	public static @NotNull P3ResolvedMethodResult fromMethod(
			@NotNull P3MethodDeclaration method,
			@NotNull P3ResolvedValue value
	) {
		P3ResolvedValue normalizedValue = normalizeMethodRelativeOffsets(value, method.getOffset());
		String methodName = method.getName();
		String ownerClass = method.getOwnerClass();
		String sourceExpression = "@" + methodName;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.METHOD,
				method.getFile(),
				method.getOffset(),
				sourceExpression,
				false
		);
		P3ResolvedValueRef valueRef = new P3ResolvedValueRef(
				sourceExpression,
				P3ResolvedShape.fromValue(normalizedValue),
				P3ValueId.fromProvenance(sourceExpression, provenance),
				provenance,
				null
		);
		return new P3ResolvedMethodResult(methodName, ownerClass, valueRef);
	}

	public static @NotNull P3ResolvedMethodResult fromIndexedMethod(
			@NotNull String methodName,
			@NotNull P3MethodFileIndex.MethodInfo methodInfo,
			@NotNull com.intellij.openapi.vfs.VirtualFile file,
			@NotNull P3ResolvedValue value
	) {
		P3ResolvedValue normalizedValue = normalizeMethodRelativeOffsets(value, methodInfo.offset);
		String sourceExpression = "@" + methodName;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.METHOD,
				file,
				methodInfo.offset,
				sourceExpression,
				false
		);
		P3ResolvedValueRef valueRef = new P3ResolvedValueRef(
				sourceExpression,
				P3ResolvedShape.fromValue(normalizedValue),
				P3ValueId.fromProvenance(sourceExpression, provenance),
				provenance,
				null
		);
		return new P3ResolvedMethodResult(methodName, methodInfo.ownerClass, valueRef);
	}

	private static @NotNull P3ResolvedValue normalizeMethodRelativeOffsets(
			@NotNull P3ResolvedValue value,
			int methodOffset
	) {
		java.util.Map<String, P3HashEntry> normalizedHashKeys = normalizeMethodRelativeOffsets(value.hashKeys, methodOffset);
		if (normalizedHashKeys == value.hashKeys) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				normalizedHashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> normalizeMethodRelativeOffsets(
			@Nullable java.util.Map<String, P3HashEntry> hashKeys,
			int methodOffset
	) {
		if (hashKeys == null || hashKeys.isEmpty() || methodOffset <= 0) {
			return hashKeys;
		}
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry normalized = normalizeMethodRelativeOffsets(entry.getValue(), methodOffset);
			if (normalized != entry.getValue()) {
				if (result == null) {
					result = new java.util.LinkedHashMap<>(hashKeys);
				}
				result.put(entry.getKey(), normalized);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry normalizeMethodRelativeOffsets(
			@NotNull P3HashEntry entry,
			int methodOffset
	) {
		java.util.Map<String, P3HashEntry> normalizedNested = normalizeMethodRelativeOffsets(entry.nestedKeys, methodOffset);
		// Смещение с привязанным файлом уже абсолютное. Его нельзя повторно сдвигать
		// относительно метода: ключ может прийти из более раннего метода-источника.
		int normalizedOffset = entry.file == null && entry.offset >= 0 && entry.offset < methodOffset
				? methodOffset + entry.offset
				: entry.offset;
		if (normalizedNested == entry.nestedKeys && normalizedOffset == entry.offset) {
			return entry;
		}
		return new P3HashEntry(
				entry.className,
				entry.columns,
				entry.columnShape,
				normalizedNested,
				normalizedOffset,
				entry.file,
				entry.sourceVarKey,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey,
				entry.syntheticReadChain
		);
	}
}
