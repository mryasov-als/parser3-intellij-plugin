package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.lexer.Parser3LexerUtils;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

/**
 * Выводит тип результата метода по телу: $result[...] и ^return[...].
 * Для типизации ^return[...] считается полным синонимом $result[...].
 */
public final class P3MethodResultResolver {

	private P3MethodResultResolver() {
	}

	public static @Nullable P3ResolvedValue inferResult(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		return inferResult(text, methodBoundary, null);
	}

	public static @Nullable P3ResolvedShape inferShape(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		P3ResolvedValueRef ref = inferResultRef(text, methodBoundary, null);
		return ref != null ? ref.shape : null;
	}

	public static @Nullable P3ResolvedShape inferShape(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier
	) {
		P3ResolvedValueRef ref = inferResultRef(text, methodBoundary, parsedVariablesSupplier);
		return ref != null ? ref.shape : null;
	}

	public static @Nullable P3ResolvedValueRef inferResultRef(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		return inferResultRef(text, methodBoundary, null);
	}

	public static @Nullable P3ResolvedValueRef inferResultRef(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier
	) {
		P3ResolvedValue value = inferResult(text, methodBoundary, parsedVariablesSupplier);
		if (value == null) return null;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.METHOD,
				null,
				methodBoundary.start,
				"@" + methodBoundary.name,
				false
		);
		return new P3ResolvedValueRef(
				"@" + methodBoundary.name,
				P3ResolvedShape.fromValue(value),
				P3ValueId.fromProvenance("@" + methodBoundary.name, provenance),
				provenance,
				null
		);
	}

	public static @Nullable P3MethodResultEffect inferResultEffectFromOperations(
			@NotNull java.util.List<P3ParserOperation> operations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		return inferResultEffectFromOperations(null, operations, methodBoundary);
	}

	public static @Nullable P3MethodResultEffect inferResultEffectFromOperations(
			@Nullable String text,
			@NotNull java.util.List<P3ParserOperation> operations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		java.util.List<P3ParserOperation> methodOperations = methodOperations(operations, methodBoundary);
		P3ResolvedValue value = null;
		P3ResolvedValue mutationOverlayValue = null;
		int resultOffset = -1;
		boolean strongRootReset = false;

		for (P3ParserOperation operation : methodOperations) {
			if (!isResultOperationForMethod(operation, methodBoundary)) continue;
			if (operation.segments.size() == 1) {
				P3ResolvedValue rootValue = valueFromResultRootOperation(text, operation, methodOperations, methodBoundary);
				RootRelativeSourceValue rootRelativeValue = resolveRootRelativeSourceValue(
						rootValue,
						"result",
						value);
				if (rootRelativeValue != null) {
					rootValue = rootRelativeValue.value;
				}
				if (rootValue != null) {
					if (value == null || !isWeakResult(rootValue) || isWeakResult(value)) {
						value = rootValue;
						strongRootReset = rootRelativeValue == null && isStrongRootResetValue(rootValue);
						if (strongRootReset) {
							mutationOverlayValue = null;
						}
					}
					resultOffset = operation.startOffset;
				}
			} else {
				java.util.Map<String, P3HashEntry> nestedKeys = mutationResultHashKeys(text, operation);
				boolean mutationOverlay = nestedKeys != null;
				if (nestedKeys == null) {
					nestedKeys = new java.util.LinkedHashMap<>();
					if (operation instanceof P3IteratorBindingOperation iteratorOperation) {
						nestedKeys = addIteratorReceiverHashKey(nestedKeys, iteratorOperation);
					} else if (operation instanceof P3MutationOperation) {
						continue;
					} else {
						addResultHashKey(text, nestedKeys, operation, methodOperations, methodBoundary);
					}
				}
				if (nestedKeys.isEmpty()) continue;
				P3ResolvedValue nestedValue = P3ResolvedValue.of(
						"hash",
						null,
						null,
						nestedKeys,
						null,
						null,
						null
				);
				value = value != null ? mergeResolvedValues(value, nestedValue) : nestedValue;
				if (mutationOverlay) {
					mutationOverlayValue = mutationOverlayValue != null
							? mergeResolvedValues(mutationOverlayValue, nestedValue)
							: nestedValue;
				}
				resultOffset = operation.startOffset;
				strongRootReset = false;
			}
		}

		value = enrichSourceValueWithGraphItems(value, "result", methodOperations, methodBoundary);
		if (value == null) return null;

		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.METHOD,
				null,
				methodBoundary.start,
				"@" + methodBoundary.name,
				false
		);
		return new P3MethodResultEffect(
				methodBoundary.name,
				methodBoundary.ownerClass,
				methodBoundary.start,
				resultOffset,
				value,
				mutationOverlayValue,
				strongRootReset,
				provenance
		);
	}

	public static @Nullable P3ResolvedValue combineResultEffectWithCompatibility(
			@Nullable P3MethodResultEffect resultEffect,
			@Nullable P3ResolvedValue compatibilityResult
	) {
		P3ResolvedValue operationResult = resultEffect != null
				? resultEffect.valueRef.shape.toResolvedValue()
				: null;
		return combineResultEffectWithCompatibility(resultEffect, operationResult, compatibilityResult);
	}

	public static @Nullable P3ResolvedValue combineResultEffectWithCompatibility(
			@Nullable P3MethodResultEffect resultEffect,
			@Nullable P3ResolvedValue operationResult,
			@Nullable P3ResolvedValue compatibilityResult
	) {
		if (resultEffect == null) return compatibilityResult;
		P3ResolvedValue effectValue = operationResult != null ? operationResult : resultEffect.value;
		if (compatibilityResult == null) return effectValue;
		if (resultEffect.strongRootReset) return mergeStrongRootResetResult(effectValue, compatibilityResult);
		if (isWeakResult(effectValue)) return chooseRicherResult(compatibilityResult, effectValue);
		P3ResolvedValue base = compatibilityResult;
		if (resultEffect.mutationOverlayValue != null) {
			base = mergeResolvedValues(base, resultEffect.mutationOverlayValue);
		}
		return mergeResolvedValues(base, effectValue);
	}

	private static @NotNull P3ResolvedValue mergeStrongRootResetResult(
			@NotNull P3ResolvedValue effectValue,
			@NotNull P3ResolvedValue compatibilityResult
	) {
		if (effectValue.hashKeys == null || effectValue.hashKeys.isEmpty()
				|| compatibilityResult.hashKeys == null || compatibilityResult.hashKeys.isEmpty()) {
			return chooseRicherResult(effectValue, compatibilityResult);
		}
		java.util.Map<String, P3HashEntry> mergedKeys = new java.util.LinkedHashMap<>();
		for (java.util.Map.Entry<String, P3HashEntry> entry : effectValue.hashKeys.entrySet()) {
			P3HashEntry compatibilityEntry = compatibilityResult.hashKeys.get(entry.getKey());
			mergedKeys.put(entry.getKey(), mergeHashEntry(compatibilityEntry, entry.getValue()));
		}
		return new P3ResolvedValue(
				chooseRicherClassName(effectValue.className, compatibilityResult.className),
				effectValue.columns != null ? effectValue.columns : compatibilityResult.columns,
				effectValue.columnShape != null ? effectValue.columnShape : compatibilityResult.columnShape,
				effectValue.sourceVarKey != null ? effectValue.sourceVarKey : compatibilityResult.sourceVarKey,
				mergedKeys,
				effectValue.hashSourceVars != null ? effectValue.hashSourceVars : compatibilityResult.hashSourceVars,
				effectValue.methodName != null ? effectValue.methodName : compatibilityResult.methodName,
				effectValue.targetClassName != null ? effectValue.targetClassName : compatibilityResult.targetClassName,
				effectValue.receiverVarKey != null ? effectValue.receiverVarKey : compatibilityResult.receiverVarKey,
				effectValue.dynamicAccess || compatibilityResult.dynamicAccess
		);
	}

	private static boolean isStrongRootResetValue(@NotNull P3ResolvedValue value) {
		if (isWeakResult(value)) return false;
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className)) return false;
		if (value.methodName != null || value.targetClassName != null || value.receiverVarKey != null) return false;
		return hasHashKeys(value) || hasColumns(value) || hasHashSourceVars(value) || value.sourceVarKey != null;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> mutationResultHashKeys(
			@Nullable String text,
			@NotNull P3ParserOperation operation
	) {
		if (text == null || !(operation instanceof P3MutationOperation) || operation.segments.size() < 3) {
			return null;
		}
		String methodName = operation.segments.get(operation.segments.size() - 1);
		java.util.Map<String, P3HashEntry> leafKeys = switch (methodName) {
			case "rename" -> extractRenameMutationKeys(text, operation);
			case "sub" -> extractSubMutationKeys(text, operation);
			default -> null;
		};
		if (leafKeys == null || leafKeys.isEmpty()) return null;
		java.util.List<String> receiverPath = operation.segments.subList(1, operation.segments.size() - 1);
		return wrapResultMutationKeys(receiverPath, operation.segmentOffsets, leafKeys, operation.startOffset);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> extractRenameMutationKeys(
			@NotNull String text,
			@NotNull P3ParserOperation operation
	) {
		int openPos = findOperationArgumentOpen(text, operation);
		if (openPos < 0) return null;
		int closePos = Parser3LexerUtils.findMatchingBracket(text, openPos, operation.endOffset, '[', ']');
		if (closePos <= openPos) return null;
		String content = text.substring(openPos + 1, closePos).trim();
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		if (content.startsWith("$.")) {
			String oldKey = readIdentifier(content, 2);
			if (oldKey.isEmpty()) return null;
			int valueOpen = content.indexOf('[', 2 + oldKey.length());
			if (valueOpen < 0) valueOpen = content.indexOf('(', 2 + oldKey.length());
			if (valueOpen < 0) valueOpen = content.indexOf('{', 2 + oldKey.length());
			if (valueOpen < 0) return null;
			int valueClose = Parser3LexerUtils.findMatchingBracket(
					content,
					valueOpen,
					content.length(),
					content.charAt(valueOpen),
					matchingCloseBracket(content.charAt(valueOpen)));
			if (valueClose <= valueOpen) return null;
			String newKey = content.substring(valueOpen + 1, valueClose).trim();
			if (newKey.indexOf('$') >= 0 || newKey.indexOf('^') >= 0 || newKey.indexOf(';') >= 0) return null;
			if (newKey.isEmpty()) {
				result.put(oldKey, new P3HashEntry("__deleted__"));
			} else {
				result.put(newKey, new P3HashEntry("__rename__:" + oldKey));
				result.put(oldKey, new P3HashEntry("__deleted__"));
			}
			return result;
		}
		String[] parts = content.split(";", -1);
		if (parts.length < 2) return null;
		String oldKey = parts[0].trim();
		String newKey = parts[1].trim();
		if (oldKey.isEmpty()) return null;
		if (newKey.isEmpty()) {
			result.put(oldKey, new P3HashEntry("__deleted__"));
		} else {
			result.put(newKey, new P3HashEntry("__rename__:" + oldKey));
			result.put(oldKey, new P3HashEntry("__deleted__"));
		}
		return result;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> extractSubMutationKeys(
			@NotNull String text,
			@NotNull P3ParserOperation operation
	) {
		int openPos = findOperationArgumentOpen(text, operation);
		if (openPos < 0) return null;
		int closePos = Parser3LexerUtils.findMatchingBracket(text, openPos, operation.endOffset, '[', ']');
		if (closePos <= openPos) return null;
		String content = text.substring(openPos + 1, closePos);
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		int pos = 0;
		while (pos < content.length()) {
			int keyStart = content.indexOf("$.", pos);
			if (keyStart < 0) break;
			String key = readIdentifier(content, keyStart + 2);
			if (!key.isEmpty()) {
				result.put(key, new P3HashEntry("__deleted__"));
			}
			pos = keyStart + 2 + Math.max(key.length(), 1);
		}
		return result.isEmpty() ? null : result;
	}

	private static int findOperationArgumentOpen(
			@NotNull String text,
			@NotNull P3ParserOperation operation
	) {
		int from = operation.segmentEndOffsets.get(operation.segmentEndOffsets.size() - 1);
		int to = Math.min(operation.endOffset, text.length());
		for (int i = from; i < to; i++) {
			char ch = text.charAt(i);
			if (ch == '[') return i;
			if (!Character.isWhitespace(ch)) return -1;
		}
		return -1;
	}

	private static @NotNull String readIdentifier(@NotNull String text, int from) {
		int pos = from;
		while (pos < text.length()) {
			char ch = text.charAt(pos);
			if (!(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-' || ch == ':')) break;
			pos++;
		}
		return text.substring(from, pos);
	}

	private static char matchingCloseBracket(char open) {
		return open == '[' ? ']' : open == '(' ? ')' : '}';
	}

	private static @NotNull java.util.Map<String, P3HashEntry> wrapResultMutationKeys(
			@NotNull java.util.List<String> receiverPath,
			@NotNull java.util.List<Integer> segmentOffsets,
			@NotNull java.util.Map<String, P3HashEntry> leafKeys,
			int fallbackOffset
	) {
		P3HashEntry leafInfo = new P3HashEntry(
				"hash",
				null,
				leafKeys,
				receiverPath.isEmpty() ? fallbackOffset : segmentOffsets.get(receiverPath.size()));
		for (int i = receiverPath.size() - 1; i >= 0; i--) {
			java.util.Map<String, P3HashEntry> wrapper = new java.util.LinkedHashMap<>();
			wrapper.put(receiverPath.get(i), leafInfo);
			leafInfo = new P3HashEntry(
					"hash",
					null,
					wrapper,
					i + 1 < segmentOffsets.size() ? segmentOffsets.get(i + 1) : fallbackOffset);
		}
		return leafInfo.nestedKeys != null ? leafInfo.nestedKeys : java.util.Map.of();
	}

	private static boolean isResultOperationForMethod(
			@NotNull P3ParserOperation operation,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		return "result".equals(operation.root)
				&& java.util.Objects.equals(operation.ownerClass, methodBoundary.ownerClass)
				&& java.util.Objects.equals(operation.ownerMethod, methodBoundary.name)
				&& operation.lookupMode == P3LookupMode.WRITE;
	}

	private static @NotNull java.util.List<P3ParserOperation> methodOperations(
			@NotNull java.util.List<P3ParserOperation> operations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		java.util.List<P3ParserOperation> result = new java.util.ArrayList<>();
		for (P3ParserOperation operation : operations) {
			if (operation.startOffset < methodBoundary.start || operation.startOffset >= methodBoundary.end) continue;
			if (!java.util.Objects.equals(operation.ownerClass, methodBoundary.ownerClass)) continue;
			if (!java.util.Objects.equals(operation.ownerMethod, methodBoundary.name)) continue;
			result.add(operation);
		}
		return result;
	}

	private static @Nullable P3ResolvedValue valueFromResultRootOperation(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		P3ResolvedValue sourceValue = null;
		if (operation instanceof P3AliasOperation aliasOperation) {
			sourceValue = valueFromSourceExpression(
					text,
					aliasOperation.sourceExpression,
					methodOperations,
					methodBoundary,
					operation.startOffset);
		} else if (operation instanceof P3CopyOperation copyOperation) {
			sourceValue = valueFromSourceExpression(
					text,
					copyOperation.sourceExpression,
					methodOperations,
					methodBoundary,
					operation.startOffset);
		}

		P3ResolvedValue ownValue = valueFromOperationWithLocalSources(text, operation, methodOperations, methodBoundary);
		if (sourceValue != null && ownValue != null) return mergeResolvedValues(sourceValue, ownValue);
		return sourceValue != null ? sourceValue : ownValue;
	}

	private static @Nullable P3ResolvedValue valueFromSourceExpression(
			@Nullable String text,
			@Nullable String sourceExpression,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int beforeOffset
	) {
		java.util.List<String> sourceSegments = sourceExpressionSegments(sourceExpression);
		if (sourceSegments.isEmpty()) return null;

		P3ResolvedValue rootValue = valueFromSourceRootOperation(
				text,
				sourceSegments.get(0),
				methodOperations,
				methodBoundary,
				beforeOffset);
		if (rootValue == null) return null;
		if (sourceSegments.size() == 1) return rootValue;

		P3ResolvedValue current = rootValue;
		for (int i = 1; i < sourceSegments.size(); i++) {
			if (current.hashKeys == null) return null;
			P3HashEntry entry = current.hashKeys.get(sourceSegments.get(i));
			if (entry == null) return null;
			current = P3VariableParser.hashEntryToResolvedValue(entry);
		}
		return current;
	}

	private static @Nullable P3ResolvedValue valueFromSourceRootOperation(
			@Nullable String text,
			@NotNull String sourceRoot,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int beforeOffset
	) {
		P3ResolvedValue explicitValue = null;
		java.util.Map<String, P3HashEntry> nestedKeys = new java.util.LinkedHashMap<>();
		java.util.List<P3ParserOperation> beforeOperations = new java.util.ArrayList<>();

		for (P3ParserOperation operation : methodOperations) {
			if (operation.startOffset >= beforeOffset) break;
			beforeOperations.add(operation);
			if (!sourceRoot.equals(operation.root) || operation.lookupMode != P3LookupMode.WRITE) continue;
			if (operation.segments.size() == 1) {
				P3ResolvedValue value = valueFromDirectRootOperation(text, operation);
				RootRelativeSourceValue rootRelativeValue = resolveRootRelativeSourceValue(
						value,
						sourceRoot,
						mergeValueWithNestedKeys(explicitValue, nestedKeys));
				if (rootRelativeValue != null) {
					value = rootRelativeValue.value;
				}
				if (value != null) {
					explicitValue = rootRelativeValue != null && rootRelativeValue.replacesRoot
							? value
							: chooseRicherResult(explicitValue, value);
				}
			} else if (operation instanceof P3IteratorBindingOperation iteratorOperation) {
				nestedKeys = addIteratorReceiverHashKey(nestedKeys, iteratorOperation);
			} else if (operation instanceof P3MutationOperation) {
				if (isKnownNonArrayMutationReceiver(operation, mergeValueWithNestedKeys(explicitValue, nestedKeys))) {
					continue;
				}
				P3ResolvedValue mutationValue = valueFromArrayMutationOperation(
						text,
						operation,
						methodOperations,
						methodBoundary);
				if (mutationValue != null) {
					explicitValue = explicitValue != null
							? mergeResolvedValues(explicitValue, mutationValue)
							: mutationValue;
				}
			} else {
				addResultHashKey(text, nestedKeys, operation, methodOperations, methodBoundary);
			}
		}

		P3ResolvedValue value = explicitValue;
		if (!nestedKeys.isEmpty()) {
			P3ResolvedValue nestedValue = P3ResolvedValue.of(
					"hash",
					null,
					null,
					nestedKeys,
					null,
					null,
					null
			);
			value = value != null ? mergeResolvedValues(value, nestedValue) : nestedValue;
		}
		value = enrichSourceValueWithGraphItems(value, sourceRoot, beforeOperations, methodBoundary);
		return value;
	}

	private static boolean isKnownNonArrayMutationReceiver(
			@NotNull P3ParserOperation operation,
			@Nullable P3ResolvedValue receiverValue
	) {
		if (receiverValue == null || "array".equals(receiverValue.className)) return false;
		String methodName = operation.segments.get(operation.segments.size() - 1);
		return isArrayValueMutationMethod(methodName) || "join".equals(methodName);
	}

	private static @NotNull java.util.Map<String, P3HashEntry> addIteratorReceiverHashKey(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull P3IteratorBindingOperation operation
	) {
		if (operation.receiverSegments.size() <= 1) return hashKeys;
		java.util.List<String> receiverPath = operation.receiverSegments.subList(1, operation.receiverSegments.size());
		int offset = operation.segmentOffsets.size() >= operation.receiverSegments.size()
				? operation.segmentOffsets.get(operation.receiverSegments.size() - 1)
				: operation.startOffset;
		java.util.Map<String, P3HashEntry> elementKeys = new java.util.LinkedHashMap<>();
		elementKeys.put("*", new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, offset));
		return addHashEntryAtPath(hashKeys, receiverPath, new P3HashEntry(
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				elementKeys,
				offset,
				null,
				null,
				null,
				null
		));
	}

	private static @Nullable P3ResolvedValue mergeValueWithNestedKeys(
			@Nullable P3ResolvedValue value,
			@NotNull java.util.Map<String, P3HashEntry> nestedKeys
	) {
		if (nestedKeys.isEmpty()) return value;
		P3ResolvedValue nestedValue = P3ResolvedValue.of(
				"hash",
				null,
				null,
				nestedKeys,
				null,
				null,
				null
		);
		return value != null ? mergeResolvedValues(value, nestedValue) : nestedValue;
	}

	private static @Nullable RootRelativeSourceValue resolveRootRelativeSourceValue(
			@Nullable P3ResolvedValue value,
			@NotNull String sourceRoot,
			@Nullable P3ResolvedValue currentValue
	) {
		if (value == null || value.sourceVarKey == null || currentValue == null) return null;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(value.sourceVarKey);
		String sourceExpression = sourceRef.expressionOrLegacy();
		if (sourceExpression.equals(sourceRoot)) {
			return new RootRelativeSourceValue(currentValue, false);
		}
		String prefix = sourceRoot + ".";
		if (!sourceExpression.startsWith(prefix)) return null;
		String fieldPath = sourceExpression.substring(prefix.length());
		if (fieldPath.isEmpty()) return null;
		P3HashEntry entry = P3VariableParser.resolveHashPathEntry(currentValue, fieldPath);
		if (entry == null) return null;
		return new RootRelativeSourceValue(P3VariableParser.hashEntryToResolvedValue(entry), true);
	}

	private static @Nullable P3ResolvedValue valueFromDirectRootOperation(
			@Nullable String text,
			@NotNull P3ParserOperation operation
	) {
		return valueFromOperation(text, operation);
	}

	private static @Nullable P3ResolvedValue valueFromOperation(@NotNull P3ParserOperation operation) {
		return valueFromOperation(null, operation);
	}

	private static @Nullable P3ResolvedValue valueFromOperation(
			@Nullable String text,
			@NotNull P3ParserOperation operation
	) {
		P3ResolvedValue value = null;
		if (operation.valueShape != null) {
			value = operation.valueShape.toResolvedShape().toResolvedValue();
		}
		if (operation instanceof P3AssignmentOperation assignmentOperation
				&& assignmentOperation.rightHandExpression != null
				&& !assignmentOperation.rightHandExpression.isBlank()) {
			P3ResolvedValue parsedValue = P3VariableParser.parseResolvedValueContent(
					"[" + assignmentOperation.rightHandExpression + "]",
					0,
					assignmentOperation.rightHandExpression.length() + 2
			);
			parsedValue = normalizeOperationValueOffsets(text, operation, assignmentOperation.rightHandExpression, parsedValue);
			value = value != null && parsedValue != null ? mergeResolvedValues(value, parsedValue)
					: value != null ? value : parsedValue;
		}
		return value;
	}

	private static @Nullable P3ResolvedValue normalizeOperationValueOffsets(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			@NotNull String rightHandExpression,
			@Nullable P3ResolvedValue value
	) {
		if (text == null || value == null || value.hashKeys == null || value.hashKeys.isEmpty()) return value;
		int valueOpen = findOperationValueOpen(text, operation);
		if (valueOpen < 0) return value;
		int contentStart = valueOpen + 1;
		int valueEnd = Math.min(operation.endOffset - 1, text.length());
		while (contentStart < valueEnd && Character.isWhitespace(text.charAt(contentStart))) {
			contentStart++;
		}
		java.util.Map<String, P3HashEntry> hashKeys =
				normalizeOperationValueOffsets(value.hashKeys, contentStart - 1, rightHandExpression.length() + 1);
		if (hashKeys == value.hashKeys) return value;
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> normalizeOperationValueOffsets(
			@Nullable java.util.Map<String, P3HashEntry> hashKeys,
			int valueOffsetBase,
			int maxRelativeOffset
	) {
		if (hashKeys == null || hashKeys.isEmpty() || valueOffsetBase <= 0) return hashKeys;
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry normalized = normalizeOperationValueOffsets(entry.getValue(), valueOffsetBase, maxRelativeOffset);
			if (normalized != entry.getValue()) {
				if (result == null) {
					result = new java.util.LinkedHashMap<>(hashKeys);
				}
				result.put(entry.getKey(), normalized);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry normalizeOperationValueOffsets(
			@NotNull P3HashEntry entry,
			int valueOffsetBase,
			int maxRelativeOffset
	) {
		java.util.Map<String, P3HashEntry> nestedKeys =
				normalizeOperationValueOffsets(entry.nestedKeys, valueOffsetBase, maxRelativeOffset);
		int offset = entry.offset > 0 && entry.offset <= maxRelativeOffset
				? valueOffsetBase + entry.offset
				: entry.offset;
		if (nestedKeys == entry.nestedKeys && offset == entry.offset) {
			return entry;
		}
		return new P3HashEntry(
				entry.className,
				entry.columns,
				entry.columnShape,
				nestedKeys,
				offset,
				entry.file,
				entry.sourceVarKey,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey,
				entry.syntheticReadChain
		);
	}

	private static int findOperationValueOpen(
			@NotNull String text,
			@NotNull P3ParserOperation operation
	) {
		int expectedClose = operation.endOffset - 1;
		for (int pos = operation.startOffset; pos < operation.endOffset && pos < text.length(); pos++) {
			char ch = text.charAt(pos);
			if (!isParser3ValueBracket(ch)) continue;
			int close = Parser3LexerUtils.findMatchingBracket(
					text,
					pos,
					text.length(),
					ch,
					matchingCloseBracket(ch));
			if (close == expectedClose) return pos;
		}
		return -1;
	}

	private static @Nullable P3ResolvedValue valueFromArrayMutationOperation(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		if (text == null || !(operation instanceof P3MutationOperation) || operation.segments.size() < 2) return null;
		String methodName = operation.segments.get(operation.segments.size() - 1);
		if (!isArrayValueMutationMethod(methodName) && !isArrayMergeMutationMethod(methodName)) return null;

		int valueOpen = findArrayMutationValueOpen(text, operation, methodName);
		if (valueOpen < 0) return null;
		P3ResolvedValue value = P3VariableParser.parseResolvedValueContent(text, valueOpen, text.length());
		if (value == null) return null;
		if (hasLocalReferences(value)) {
			value = resolveArrayMutationLocalRefs(value, text, methodOperations, methodBoundary, operation.startOffset);
		}

		java.util.Map<String, P3HashEntry> hashKeys = "set".equals(methodName)
				? arraySetMutationKeys(text, operation, valueOpen, value)
				: isArrayMergeMutationMethod(methodName)
						? arrayMergeMutationKeys(value, operation.startOffset)
						: arrayValueMutationKeys(value, operation.startOffset);
		if (hashKeys == null || hashKeys.isEmpty()) return null;
		return P3ResolvedValue.of("array", null, null, hashKeys, null, null, null);
	}

	private static @NotNull P3ResolvedValue resolveArrayMutationLocalRefs(
			@NotNull P3ResolvedValue value,
			@NotNull String text,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int beforeOffset
	) {
		P3ResolvedValue current = value;
		if (current.sourceVarKey != null) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(current.sourceVarKey);
			P3ResolvedValue source = valueFromSourceExpression(
					text,
					sourceRef.expressionOrLegacy(),
					methodOperations,
					methodBoundary,
					sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0 ? sourceRef.lookupOffset : beforeOffset);
			if (source != null) {
				current = mergeResolvedValues(source, current);
			}
		}
		if (current.hashSourceVars == null || current.hashSourceVars.isEmpty()) return current;

		java.util.Map<String, P3HashEntry> merged = null;
		for (String rawSource : current.hashSourceVars) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(rawSource);
			if (sourceRef.isHashOperation()) continue;
			P3ResolvedValue source = valueFromSourceExpression(
					text,
					sourceRef.expressionOrLegacy(),
					methodOperations,
					methodBoundary,
					sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0 ? sourceRef.lookupOffset : beforeOffset);
			if (source != null && source.hashKeys != null) {
				merged = P3VariableEffectiveShape.mergeHashEntryMaps(merged, source.hashKeys);
			}
		}
		merged = P3VariableEffectiveShape.mergeHashEntryMaps(merged, current.hashKeys);
		return new P3ResolvedValue(
				current.className,
				current.columns,
				current.columnShape,
				current.sourceVarKey,
				merged,
				null,
				current.methodName,
				current.targetClassName,
				current.receiverVarKey,
				current.dynamicAccess
		);
	}

	private static int findArrayMutationValueOpen(
			@NotNull String text,
			@NotNull P3ParserOperation operation,
			@NotNull String methodName
	) {
		int pos = operation.segmentEndOffsets.get(operation.segmentEndOffsets.size() - 1);
		while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= text.length() || !isParser3ValueBracket(text.charAt(pos))) return -1;
		if (!"insert".equals(methodName) && !"set".equals(methodName)) return pos;

		int close = findMatchingBracket(text, pos, text.length(), text.charAt(pos));
		if (close <= pos) return -1;
		int valueOpen = close + 1;
		while (valueOpen < text.length() && Character.isWhitespace(text.charAt(valueOpen))) valueOpen++;
		if (valueOpen < text.length() && isParser3ValueBracket(text.charAt(valueOpen))) return valueOpen;
		return "set".equals(methodName) && text.charAt(pos) == '[' ? pos : -1;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> arrayValueMutationKeys(
			@NotNull P3ResolvedValue value,
			int offset
	) {
		P3HashEntry elementInfo = arrayElementInfo(value, offset);
		if (elementInfo == null) return null;
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		result.put("*", elementInfo);
		return result;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> arrayMergeMutationKeys(
			@NotNull P3ResolvedValue value,
			int offset
	) {
		if (value.hashKeys != null && !value.hashKeys.isEmpty()) {
			java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>(value.hashKeys);
			P3HashEntry elementInfo = arrayElementInfo(value, offset);
			if (elementInfo != null) {
				result.put("*", elementInfo);
			}
			return result;
		}
		if (value.sourceVarKey == null || value.sourceVarKey.isEmpty()) return null;
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		result.put("*", new P3HashEntry(
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				offset,
				value.sourceVarKey + ".*",
				value.methodName,
				value.targetClassName,
				value.receiverVarKey));
		return result;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> arraySetMutationKeys(
			@NotNull String text,
			@NotNull P3ParserOperation operation,
			int valueOpen,
			@NotNull P3ResolvedValue value
	) {
		int keyOpen = operation.segmentEndOffsets.get(operation.segmentEndOffsets.size() - 1);
		while (keyOpen < operation.endOffset && Character.isWhitespace(text.charAt(keyOpen))) keyOpen++;
		String key = extractPlainFirstParameter(text, keyOpen, operation.endOffset);
		if (key == null) return arrayValueMutationKeys(value, operation.startOffset);
		P3HashEntry keyInfo = valueOpen != keyOpen
				? hashEntryFromValue(value, operation.startOffset)
				: new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, operation.startOffset);
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>();
		result.put(key, keyInfo);
		java.util.Map<String, P3HashEntry> valueKeys = valueOpen != keyOpen
				? arrayValueMutationKeys(value, operation.startOffset)
				: null;
		return P3VariableEffectiveShape.mergeHashEntryMaps(result, valueKeys);
	}

	private static @Nullable P3HashEntry arrayElementInfo(
			@NotNull P3ResolvedValue value,
			int offset
	) {
		if ("array".equals(value.className) && value.hashKeys != null && !value.hashKeys.isEmpty()) {
			java.util.Map<String, P3HashEntry> elementKeys =
					P3VariableEffectiveShape.collectForeachElementKeys(value.hashKeys);
			if (elementKeys == null || elementKeys.isEmpty()) return null;
			return new P3HashEntry("hash", null, elementKeys, offset);
		}
		if (value.hashKeys != null && !value.hashKeys.isEmpty()) {
			return new P3HashEntry("hash", null, value.hashKeys, offset);
		}
		if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			return new P3HashEntry(
					P3VariableFileIndex.UNKNOWN_TYPE,
					null,
					null,
					offset,
					value.sourceVarKey,
					value.methodName,
					value.targetClassName,
					value.receiverVarKey);
		}
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className)
				|| value.columns != null
				|| value.methodName != null
				|| value.targetClassName != null
				|| value.receiverVarKey != null) {
			return hashEntryFromValue(value, offset);
		}
		return null;
	}

	private static @NotNull P3HashEntry hashEntryFromValue(
			@NotNull P3ResolvedValue value,
			int offset
	) {
		return new P3HashEntry(
				value.className,
				value.columns,
				value.columnShape,
				value.hashKeys,
				offset,
				value.sourceVarKey,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey);
	}

	private static @Nullable String extractPlainFirstParameter(
			@NotNull String text,
			int openPos,
			int limit
	) {
		if (openPos < 0 || openPos >= limit || !isParser3ValueBracket(text.charAt(openPos))) return null;
		int close = findMatchingBracket(text, openPos, limit, text.charAt(openPos));
		if (close <= openPos) return null;
		String content = text.substring(openPos + 1, close).trim();
		if (content.isEmpty() || content.indexOf('$') >= 0 || content.indexOf('^') >= 0) return null;
		int semicolon = content.indexOf(';');
		if (semicolon >= 0) content = content.substring(0, semicolon).trim();
		return content.isEmpty() ? null : content;
	}

	private static boolean isArrayValueMutationMethod(@NotNull String methodName) {
		return "append".equals(methodName)
				|| "insert".equals(methodName)
				|| "push".equals(methodName)
				|| "set".equals(methodName);
	}

	private static boolean isArrayMergeMutationMethod(@NotNull String methodName) {
		return "add".equals(methodName) || "join".equals(methodName);
	}

	private static boolean isParser3ValueBracket(char ch) {
		return ch == '[' || ch == '(' || ch == '{';
	}

	private static @Nullable P3ResolvedValue enrichSourceValueWithGraphItems(
			@Nullable P3ResolvedValue value,
			@NotNull String sourceRoot,
			@NotNull java.util.List<P3ParserOperation> beforeOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		P3ValueGraph graph = P3ValueGraph.fromOperations(beforeOperations);
		java.util.Map<String, P3HashEntry> hashKeys = value != null && value.hashKeys != null
				? new java.util.LinkedHashMap<>(value.hashKeys)
				: new java.util.LinkedHashMap<>();
		for (P3ParserOperation operation : beforeOperations) {
			if (!(operation instanceof P3IteratorBindingOperation iteratorOperation)) continue;
			java.util.List<String> receiverSegments = sourceExpressionSegments(iteratorOperation.receiverExpression);
			if (receiverSegments.isEmpty() || !sourceRoot.equals(receiverSegments.get(0))) continue;
			P3ValueGraph.ValueShape itemShape = graph.elementShape(
					methodBoundary.ownerClass,
					iteratorOperation.receiverExpression);
			java.util.Map<String, P3HashEntry> itemKeys = itemShape.toHashKeys(null);
			if (itemKeys == null || itemKeys.isEmpty()) continue;
			java.util.List<String> itemPath = new java.util.ArrayList<>(receiverSegments.subList(1, receiverSegments.size()));
			itemPath.add("*");
			hashKeys = addHashEntryAtPath(hashKeys, itemPath, new P3HashEntry(
					"hash",
					null,
					null,
					itemKeys,
					iteratorOperation.segmentOffsets.isEmpty() ? iteratorOperation.startOffset : iteratorOperation.segmentOffsets.get(iteratorOperation.segmentOffsets.size() - 1),
					null,
					null,
					null,
					null
			));
		}
		if (hashKeys.isEmpty()) return value;
		P3ResolvedValue graphValue = P3ResolvedValue.of(
				"hash",
				null,
				null,
				hashKeys,
				null,
				null,
				null
		);
		return value != null ? mergeResolvedValues(value, graphValue) : graphValue;
	}

	private static @NotNull java.util.Map<String, P3HashEntry> addHashEntryAtPath(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull java.util.List<String> path,
			@NotNull P3HashEntry value
	) {
		if (path.isEmpty()) return hashKeys;
		java.util.Map<String, P3HashEntry> result = new java.util.LinkedHashMap<>(hashKeys);
		String key = path.get(0);
		P3HashEntry existing = result.get(key);
		if (path.size() == 1) {
			result.put(key, mergeHashEntry(existing, value));
			return result;
		}
		java.util.Map<String, P3HashEntry> nested = existing != null && existing.nestedKeys != null
				? existing.nestedKeys
				: java.util.Map.of();
		P3HashEntry nestedValue = new P3HashEntry(
				existing != null ? existing.className : "hash",
				existing != null ? existing.columns : null,
				existing != null ? existing.columnShape : null,
				addHashEntryAtPath(nested, path.subList(1, path.size()), value),
				existing != null ? existing.offset : value.offset,
				existing != null ? existing.sourceVarKey : null,
				existing != null ? existing.methodName : null,
				existing != null ? existing.targetClassName : null,
				existing != null ? existing.receiverVarKey : null
		);
		result.put(key, nestedValue);
		return result;
	}

	private static @NotNull P3HashEntry mergeHashEntry(
			@Nullable P3HashEntry existing,
			@NotNull P3HashEntry value
	) {
		if (existing == null) return value;
		return new P3HashEntry(
				chooseRicherClassName(existing.className, value.className),
				value.columns != null ? value.columns : existing.columns,
				value.columnShape != null ? value.columnShape : existing.columnShape,
				P3VariableEffectiveShape.mergeHashEntryMaps(existing.nestedKeys, value.nestedKeys),
				value.offset >= 0 ? value.offset : existing.offset,
				value.sourceVarKey != null ? value.sourceVarKey : existing.sourceVarKey,
				value.methodName != null ? value.methodName : existing.methodName,
				value.targetClassName != null ? value.targetClassName : existing.targetClassName,
				value.receiverVarKey != null ? value.receiverVarKey : existing.receiverVarKey
		);
	}

	private static @NotNull java.util.List<String> sourceExpressionSegments(@Nullable String sourceExpression) {
		if (sourceExpression == null || sourceExpression.isBlank()) return java.util.List.of();
		String normalized = sourceExpression.trim();
		if (normalized.startsWith("$")) normalized = normalized.substring(1);
		if (normalized.isEmpty() || normalized.contains("[") || normalized.contains("]")) return java.util.List.of();
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(normalized);
		if (!normalized.equals(String.join(".", expression.segments))) return java.util.List.of();
		return expression.segments;
	}

	private static void addResultHashKey(
			@Nullable String text,
			@NotNull java.util.Map<String, P3HashEntry> rootKeys,
			@NotNull P3ParserOperation operation,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		if (operation.segments.size() < 2) return;
		String key = operation.segments.get(1);
		rootKeys.put(key, buildResultHashEntry(text, operation, 1, rootKeys.get(key), methodOperations, methodBoundary));
	}

	private static @NotNull P3HashEntry buildResultHashEntry(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			int segmentIndex,
			@Nullable P3HashEntry existing,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		boolean leaf = segmentIndex == operation.segments.size() - 1;
		if (leaf) {
			return hashEntryFromOperation(text, operation, segmentIndex, existing, methodOperations, methodBoundary);
		}

		java.util.Map<String, P3HashEntry> nested = existing != null && existing.nestedKeys != null
				? new java.util.LinkedHashMap<>(existing.nestedKeys)
				: new java.util.LinkedHashMap<>();
		String childKey = operation.segments.get(segmentIndex + 1);
		nested.put(childKey, buildResultHashEntry(
				text,
				operation,
				segmentIndex + 1,
				nested.get(childKey),
				methodOperations,
				methodBoundary));
		return new P3HashEntry(
				"hash",
				existing != null ? existing.columns : null,
				nested,
				operation.segmentOffsets.get(segmentIndex)
		);
	}

	private static @NotNull P3HashEntry hashEntryFromOperation(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			int segmentIndex,
			@Nullable P3HashEntry existing,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		P3ResolvedValue rawValue = valueFromOperation(text, operation);
		P3ResolvedValue value = valueFromOperationWithLocalSources(text, operation, methodOperations, methodBoundary);
		int offset = sourceNavigationOffset(operation, rawValue, methodOperations);
		P3HashEntry entry = new P3HashEntry(
				value != null ? value.className : P3VariableFileIndex.UNKNOWN_TYPE,
				value != null ? value.columns : null,
				value != null ? value.columnShape : null,
				value != null ? value.hashKeys : null,
				offset >= 0 ? offset : operation.segmentOffsets.get(segmentIndex),
				value != null ? value.sourceVarKey : null,
				value != null ? value.methodName : null,
				value != null ? value.targetClassName : null,
				value != null ? value.receiverVarKey : null
		);
		return existing != null ? mergeHashEntry(existing, entry) : entry;
	}

	private static int sourceNavigationOffset(
			@NotNull P3ParserOperation operation,
			@Nullable P3ResolvedValue rawValue,
			@NotNull java.util.List<P3ParserOperation> methodOperations
	) {
		String sourceExpression = null;
		if (operation instanceof P3AliasOperation aliasOperation) {
			sourceExpression = aliasOperation.sourceExpression;
		} else if (operation instanceof P3CopyOperation copyOperation) {
			sourceExpression = copyOperation.sourceExpression;
		}
		if ((sourceExpression == null || sourceExpression.isEmpty())
				&& rawValue != null
				&& rawValue.sourceVarKey != null) {
			sourceExpression = P3SourceRef.fromLegacy(rawValue.sourceVarKey).expressionOrLegacy();
		}
		java.util.List<String> sourceSegments = sourceExpressionSegments(sourceExpression);
		if (sourceSegments.isEmpty()) return -1;
		int result = -1;
		for (P3ParserOperation candidate : methodOperations) {
			if (candidate.startOffset >= operation.startOffset) break;
			if (candidate.lookupMode != P3LookupMode.WRITE) continue;
			if (candidate.segments.size() != sourceSegments.size()) continue;
			if (!candidate.segments.equals(sourceSegments)) continue;
			result = candidate.segmentOffsets.get(candidate.segmentOffsets.size() - 1);
		}
		return result;
	}

	private static @Nullable P3ResolvedValue valueFromOperationWithLocalSources(
			@Nullable String text,
			@NotNull P3ParserOperation operation,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		P3ResolvedValue value = valueFromOperation(text, operation);
		if (value == null || value.sourceVarKey == null) return value;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(value.sourceVarKey);
		if (sourceRef.isHashOperation()) return value;
		int lookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
				? sourceRef.lookupOffset
				: operation.startOffset;
		P3ResolvedValue sourceValue = valueFromSourceExpression(
				text,
				sourceRef.expressionOrLegacy(),
				methodOperations,
				methodBoundary,
				lookupOffset);
		if (sourceValue == null) {
			sourceValue = valueFromIteratorSourceExpression(
					sourceRef.expressionOrLegacy(),
					methodOperations,
					methodBoundary,
					lookupOffset);
		}
		if (sourceValue == null) return value;
		return withoutSourceVarKey(mergeResolvedValues(sourceValue, value));
	}

	private static @Nullable P3ResolvedValue valueFromIteratorSourceExpression(
			@NotNull String sourceExpression,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int beforeOffset
	) {
		java.util.List<String> sourceSegments = sourceExpressionSegments(sourceExpression);
		if (sourceSegments.isEmpty()) return null;
		java.util.List<P3ParserOperation> beforeOperations = new java.util.ArrayList<>();
		for (P3ParserOperation operation : methodOperations) {
			if (operation.startOffset >= beforeOffset) break;
			beforeOperations.add(operation);
		}
		P3ValueGraph.ValueShape shape = P3ValueGraph.fromOperations(beforeOperations).iteratorValueShape(
				methodBoundary.ownerClass,
				methodBoundary.name,
				sourceSegments.get(0));
		java.util.Map<String, P3HashEntry> hashKeys = shape.toHashKeys(null);
		if (hashKeys == null || hashKeys.isEmpty()) {
			hashKeys = iteratorValueKeysFromOperations(
					sourceSegments.get(0),
					beforeOperations,
					methodOperations,
					methodBoundary);
		}
		if (hashKeys == null || hashKeys.isEmpty()) return null;
		P3ResolvedValue current = P3ResolvedValue.of(
				"hash",
				null,
				null,
				hashKeys,
				null,
				null,
				null
		);
		for (int i = 1; i < sourceSegments.size(); i++) {
			P3HashEntry entry = P3VariableParser.resolveHashPathEntry(current, sourceSegments.get(i));
			if (entry == null) return null;
			current = P3VariableParser.hashEntryToResolvedValue(entry);
		}
		return current;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> iteratorValueKeysFromOperations(
			@NotNull String valueName,
			@NotNull java.util.List<P3ParserOperation> beforeOperations,
			@NotNull java.util.List<P3ParserOperation> methodOperations,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary
	) {
		for (int i = beforeOperations.size() - 1; i >= 0; i--) {
			P3ParserOperation operation = beforeOperations.get(i);
			if (!(operation instanceof P3IteratorBindingOperation iteratorOperation)) continue;
			if (!valueName.equals(iteratorOperation.valueParameterName)) continue;
			if (!java.util.Objects.equals(methodBoundary.ownerClass, iteratorOperation.ownerClass)) continue;
			if (!java.util.Objects.equals(methodBoundary.name, iteratorOperation.ownerMethod)) continue;
			P3ResolvedValue receiver = valueFromSourceExpression(
					null,
					iteratorOperation.receiverExpression,
					methodOperations,
					methodBoundary,
					iteratorOperation.startOffset);
			if (receiver == null) return null;
			if ("table".equals(receiver.className)) {
				return P3VariableEffectiveShape.hashKeysFromColumns(receiver.columns);
			}
			return P3VariableEffectiveShape.collectForeachElementKeys(receiver.hashKeys);
		}
		return null;
	}

	private static @NotNull P3ResolvedValue withoutSourceVarKey(@NotNull P3ResolvedValue value) {
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				null,
				value.hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	public static @Nullable P3ResolvedValue inferResult(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier
	) {
		P3ResolvedValue compatibilityResult = inferCompatibilityResult(text, methodBoundary, parsedVariablesSupplier);
		java.util.List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		java.util.List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(text, classes);
		P3MethodResultEffect resultEffect = inferResultEffectFromOperations(
				text,
				P3VariableParser.parseOperations(text, classes, methods),
				methodBoundary);
		return combineResultEffectWithCompatibility(resultEffect, compatibilityResult);
	}

	public static @Nullable P3ResolvedValue inferCompatibilityResult(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier
	) {
		return inferResultInternal(text, methodBoundary, parsedVariablesSupplier, new java.util.HashSet<>());
	}

	private static @Nullable P3ResolvedValue inferResultInternal(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		P3ResolvedValue lastNonEmpty = null;
		int lastNonEmptyOffset = -1;
		P3ResolvedValue richest = null;
		java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables = null;
		int from = methodBoundary.start;
		int to = Math.min(methodBoundary.end, text.length());

		for (int i = from; i < to; i++) {
			char ch = text.charAt(i);

			if (ch == '$' && matchesWord(text, i + 1, to, "result")) {
				P3ResolvedValue value = parseAssignmentValue(text, i + 7, to);
				if (value != null && hasLocalReferences(value)) {
					if (parsedVariables == null) {
						parsedVariables = getParsedVariables(text, parsedVariablesSupplier);
					}
					value = resolveLocalRefs(value, text, parsedVariables, methodBoundary, i, resolvingLocalMethods);
				}
				if (value != null) {
					lastNonEmpty = value;
					lastNonEmptyOffset = i;
					richest = chooseRicherResult(richest, value);
				}
				continue;
			}

			if (ch == '^' && matchesWord(text, i + 1, to, "return")) {
				P3ResolvedValue value = parseAssignmentValue(text, i + 7, to);
				if (value != null && hasLocalReferences(value)) {
					if (parsedVariables == null) {
						parsedVariables = getParsedVariables(text, parsedVariablesSupplier);
					}
					value = resolveLocalRefs(value, text, parsedVariables, methodBoundary, i, resolvingLocalMethods);
				}
				if (value != null) {
					lastNonEmpty = value;
					lastNonEmptyOffset = i;
					richest = chooseRicherResult(richest, value);
				}
			}
		}

		if (parsedVariables == null) {
			parsedVariables = getParsedVariables(text, parsedVariablesSupplier);
		}
		P3VariableParser.PreviousLocalValue resultVariable = P3VariableParser.resolvePreviousLocalValueRef(
				"result",
				parsedVariables,
				methodBoundary.ownerClass,
				methodBoundary.name,
				to,
				new java.util.HashSet<>()
		);
		if (resultVariable != null && resultVariable.lastVisibleOffset >= lastNonEmptyOffset) {
			P3ResolvedValue resultValue = hasLocalReferences(resultVariable.value)
					? resolveLocalRefs(resultVariable.value, text, parsedVariables, methodBoundary, resultVariable.lastVisibleOffset, resolvingLocalMethods)
					: resultVariable.value;
			return chooseRicherResult(richest, resultValue);
		}

		return richest != null ? richest : lastNonEmpty;
	}

	private static @NotNull P3ResolvedValue chooseRicherResult(
			@Nullable P3ResolvedValue current,
			@NotNull P3ResolvedValue candidate
	) {
		if (current == null) return candidate;
		if (isWeakResult(candidate) && !isWeakResult(current)) return current;
		if (isMethodCallResult(current) && hasConcreteClassName(candidate)) return candidate;
		if (isMethodCallResult(candidate) && hasConcreteClassName(current)) return current;
		int currentScore = richnessScore(current);
		int candidateScore = richnessScore(candidate);
		if (isSamePrimaryStructure(current, candidate)) {
			if (candidateScore >= currentScore) return candidate;
			return current;
		}
		if (candidateScore >= currentScore) return candidate;
		return current;
	}

	public static @Nullable P3ResolvedValue chooseRicherResultValue(
			@Nullable P3ResolvedValue current,
			@Nullable P3ResolvedValue candidate
	) {
		if (candidate == null) return current;
		return chooseRicherResult(current, candidate);
	}

	private static boolean isSamePrimaryStructure(
			@NotNull P3ResolvedValue current,
			@NotNull P3ResolvedValue candidate
	) {
		if (isMethodCallResult(current) || isMethodCallResult(candidate)) return true;
		if (hasHashKeys(current) && hasHashKeys(candidate)) return true;
		if (hasColumns(current) && hasColumns(candidate)) return true;
		if (hasHashSourceVars(current) && hasHashSourceVars(candidate)) return true;
		if (current.sourceVarKey != null && candidate.sourceVarKey != null) return true;
		return false;
	}

	private static boolean isMethodCallResult(@NotNull P3ResolvedValue value) {
		return P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className)
				&& value.methodName != null
				&& !value.methodName.isEmpty();
	}

	private static boolean hasConcreteClassName(@NotNull P3ResolvedValue value) {
		return value.className != null
				&& !value.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className);
	}

	private static boolean isWeakResult(@NotNull P3ResolvedValue value) {
		return !hasHashKeys(value)
				&& !hasColumns(value)
				&& !hasHashSourceVars(value)
				&& value.sourceVarKey == null
				&& value.receiverVarKey == null
				&& (value.methodName == null || value.methodName.isEmpty())
				&& (value.targetClassName == null || value.targetClassName.isEmpty())
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className)
				&& (value.className.isEmpty() || P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className));
	}

	private static boolean hasHashKeys(@NotNull P3ResolvedValue value) {
		return value.hashKeys != null && !value.hashKeys.isEmpty();
	}

	private static boolean hasColumns(@NotNull P3ResolvedValue value) {
		return value.columns != null && !value.columns.isEmpty();
	}

	private static boolean hasHashSourceVars(@NotNull P3ResolvedValue value) {
		return value.hashSourceVars != null && !value.hashSourceVars.isEmpty();
	}

	private static int richnessScore(@NotNull P3ResolvedValue value) {
		int score = 0;
		if (hasHashKeys(value)) {
			score += 1000 + hashKeyRichness(value.hashKeys);
		}
		if (hasColumns(value)) {
			score += 800 + value.columns.size();
		}
		if (hasHashSourceVars(value)) {
			score += 300 + value.hashSourceVars.size();
		}
		if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			score += 200;
		}
		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className)) {
			score += 500;
		} else if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className) && !value.className.isEmpty()) {
			score += 100;
		}
		if (value.methodName != null && !value.methodName.isEmpty()) {
			score += 50;
		}
		if (value.targetClassName != null && !value.targetClassName.isEmpty()) {
			score += 20;
		}
		if (value.receiverVarKey != null && !value.receiverVarKey.isEmpty()) {
			score += 20;
		}
		return score;
	}

	private static int hashKeyRichness(@NotNull java.util.Map<String, P3HashEntry> hashKeys) {
		int score = hashKeys.size();
		for (P3HashEntry info : hashKeys.values()) {
			if (info.nestedKeys != null && !info.nestedKeys.isEmpty()) {
				score += hashKeyRichness(info.nestedKeys);
			}
			if (info.columns != null && !info.columns.isEmpty()) {
				score += info.columns.size();
			}
			if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className) && !info.className.isEmpty()) {
				score += 1;
			}
		}
		return score;
	}

	private static boolean hasLocalReferences(@NotNull P3ResolvedValue value) {
		return value.sourceVarKey != null
				|| value.receiverVarKey != null
				|| (value.hashSourceVars != null && !value.hashSourceVars.isEmpty())
				|| hasLocalHashEntryReferences(value.hashKeys, new java.util.HashSet<>());
	}

	private static boolean hasLocalHashEntryReferences(
			@Nullable java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull java.util.Set<Integer> visitedMaps
	) {
		if (hashKeys == null || hashKeys.isEmpty()) return false;
		if (!visitedMaps.add(System.identityHashCode(hashKeys))) return false;
		for (P3HashEntry info : hashKeys.values()) {
			if (info.sourceVarKey != null
					|| info.receiverVarKey != null
					|| hasLocalHashEntryReferences(info.nestedKeys, visitedMaps)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> getParsedVariables(
			@NotNull String text,
			@Nullable java.util.function.Supplier<java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>>> parsedVariablesSupplier
	) {
		if (parsedVariablesSupplier != null) {
			return parsedVariablesSupplier.get();
		}
		return parseVariables(text);
	}

	private static boolean matchesWord(@NotNull String text, int start, int limit, @NotNull String word) {
		int end = start + word.length();
		if (end > limit || end > text.length()) return false;
		if (!text.regionMatches(start, word, 0, word.length())) return false;
		return end >= text.length() || !P3VariableParser.isIdentChar(text.charAt(end));
	}

	private static @Nullable P3ResolvedValue parseAssignmentValue(@NotNull String text, int pos, int limit) {
		while (pos < limit && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= limit) return null;

		char bracket = text.charAt(pos);
		if (bracket != '[' && bracket != '(' && bracket != '{') return null;

		int close = findMatchingBracket(text, pos, limit, bracket);
		if (close < 0) return null;
		if (Parser3ClassUtils.isOffsetInComment(text, pos)) return null;

		if (isEmptyBody(text, pos + 1, close)) {
			return null;
		}

		if (bracket == '{') {
			return P3ResolvedValue.unknown();
		}

		return P3VariableParser.parseResolvedValueContent(text, pos, limit);
	}

	private static boolean isEmptyBody(@NotNull String text, int from, int to) {
		for (int i = from; i < to; i++) {
			if (!Character.isWhitespace(text.charAt(i))) return false;
		}
		return true;
	}

	private static int findMatchingBracket(@NotNull String text, int openPos, int limit, char openCh) {
		char closeCh = openCh == '[' ? ']' : (openCh == '(' ? ')' : '}');
		return Parser3LexerUtils.findMatchingBracket(text, openPos, limit, openCh, closeCh);
	}

	private static @NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parseVariables(
			@NotNull String text
	) {
		java.util.List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		java.util.List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(text, classes);
		return P3VariableParser.parse(text, classes, methods);
	}

	private static @NotNull P3ResolvedValue resolveLocalRefs(
			@NotNull P3ResolvedValue value,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		P3ResolvedValue current = value;
		if (current.receiverVarKey != null && current.targetClassName == null) {
			P3ResolvedValue receiver = resolveLocalVarValue(
					current.receiverVarKey,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					new java.util.HashSet<>(),
					resolvingLocalMethods
			);
			if (receiver != null && !receiver.className.isEmpty()
					&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(receiver.className)) {
				current = P3ResolvedValue.of(
						current.className,
						current.columns,
						current.sourceVarKey,
						current.hashKeys,
						current.hashSourceVars,
						current.methodName,
						receiver.className,
						current.receiverVarKey
				);
			}
		}
		current = resolveLocalHashEntryRefs(
				current,
				text,
				parsedVariables,
				methodBoundary,
				assignmentOffset,
				new java.util.HashSet<>(),
				resolvingLocalMethods
		);
		if (current.sourceVarKey == null) {
			return resolveLocalHashSourceVars(current, text, parsedVariables, methodBoundary, assignmentOffset,
					new java.util.HashSet<>(), resolvingLocalMethods);
		}

		String sourceVarKey = P3VariableEffectiveShape.decodeHashSourceVarKey(current.sourceVarKey);
		int sourceLookupOffset = P3VariableEffectiveShape.decodeHashSourceLookupOffset(current.sourceVarKey, assignmentOffset);
		P3ResolvedValue resolvedSource = resolveLocalVarValue(
				sourceVarKey,
				text,
				parsedVariables,
				methodBoundary,
				sourceLookupOffset,
				new java.util.HashSet<>(),
				resolvingLocalMethods
		);
		current = resolvedSource != null ? mergeResolvedValues(resolvedSource, current) : current;
		return resolveLocalHashSourceVars(current, text, parsedVariables, methodBoundary, assignmentOffset,
				new java.util.HashSet<>(), resolvingLocalMethods);
	}

	private static @NotNull P3ResolvedValue resolveLocalHashEntryRefs(
			@NotNull P3ResolvedValue value,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		if (value.hashKeys == null || value.hashKeys.isEmpty()) return value;
		java.util.Map<String, P3HashEntry> hashKeys =
				resolveLocalHashEntryRefs(value.hashKeys, text, parsedVariables, methodBoundary, assignmentOffset,
						visited, resolvingLocalMethods);
		if (hashKeys == value.hashKeys) return value;
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private static @NotNull java.util.Map<String, P3HashEntry> resolveLocalHashEntryRefs(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = resolveLocalHashEntryRef(
					oldInfo,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					new java.util.HashSet<>(visited),
					resolvingLocalMethods
			);
			if (newInfo != oldInfo) {
				if (result == null) result = new java.util.LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry resolveLocalHashEntryRef(
			@NotNull P3HashEntry info,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		String visitKey = "hash_entry\n"
				+ info.offset + "\n"
				+ info.file + "\n"
				+ info.sourceVarKey + "\n"
				+ info.methodName + "\n"
				+ info.targetClassName + "\n"
				+ info.receiverVarKey + "\n"
				+ System.identityHashCode(info.nestedKeys);
		if (!visited.add(visitKey)) return info;

		String className = info.className;
		java.util.List<String> columns = info.columns;
		String sourceVarKey = info.sourceVarKey;
		String methodName = info.methodName;
		String targetClassName = info.targetClassName;
		String receiverVarKey = info.receiverVarKey;
		java.util.Map<String, P3HashEntry> nestedKeys = info.nestedKeys;
		int offset = info.offset;

		if (sourceVarKey != null && !sourceVarKey.isEmpty()) {
			LocalHashEntrySourceValue source = resolveLocalHashEntrySourceRef(
					sourceVarKey,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					new java.util.HashSet<>(visited),
					resolvingLocalMethods
			);
			if (source != null) {
				P3ResolvedValue sourceValue = normalizeLocalSourceHashOffsets(source.value, source.offset);
				className = chooseRicherClassName(className, sourceValue.className);
				columns = sourceValue.columns != null ? sourceValue.columns : columns;
				nestedKeys = P3VariableEffectiveShape.mergeHashEntryMaps(sourceValue.hashKeys, nestedKeys);
				sourceVarKey = sourceValue.sourceVarKey;
				methodName = sourceValue.methodName != null ? sourceValue.methodName : methodName;
				targetClassName = sourceValue.targetClassName != null ? sourceValue.targetClassName : targetClassName;
				receiverVarKey = sourceValue.receiverVarKey != null ? sourceValue.receiverVarKey : receiverVarKey;
				if (source.offset >= 0 && isNavigationSourceValue(sourceValue)) {
					offset = source.offset;
				}
			}
		}

		if (receiverVarKey != null && targetClassName == null) {
			P3ResolvedValue receiver = resolveLocalVarValue(
					receiverVarKey,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					new java.util.HashSet<>(visited),
					resolvingLocalMethods
			);
			if (receiver != null && !receiver.className.isEmpty()
					&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(receiver.className)) {
				targetClassName = receiver.className;
			}
		}

		if (nestedKeys != null && !nestedKeys.isEmpty()) {
			nestedKeys = resolveLocalHashEntryRefs(
					nestedKeys,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					new java.util.HashSet<>(visited),
					resolvingLocalMethods
			);
		}
		if (java.util.Objects.equals(className, info.className)
				&& java.util.Objects.equals(columns, info.columns)
				&& java.util.Objects.equals(sourceVarKey, info.sourceVarKey)
				&& java.util.Objects.equals(methodName, info.methodName)
				&& java.util.Objects.equals(targetClassName, info.targetClassName)
				&& java.util.Objects.equals(receiverVarKey, info.receiverVarKey)
				&& offset == info.offset
				&& nestedKeys == info.nestedKeys) return info;
		return new P3HashEntry(
				className,
				columns,
				nestedKeys,
				offset,
				info.file,
				sourceVarKey,
				methodName,
				targetClassName,
				receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static @NotNull P3ResolvedValue normalizeLocalSourceHashOffsets(
			@NotNull P3ResolvedValue value,
			int sourceOffset
	) {
		java.util.Map<String, P3HashEntry> hashKeys = normalizeLocalSourceHashOffsets(value.hashKeys, sourceOffset);
		if (hashKeys == value.hashKeys) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private static @Nullable java.util.Map<String, P3HashEntry> normalizeLocalSourceHashOffsets(
			@Nullable java.util.Map<String, P3HashEntry> hashKeys,
			int sourceOffset
	) {
		if (hashKeys == null || hashKeys.isEmpty() || sourceOffset <= 0) {
			return hashKeys;
		}
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry normalized = normalizeLocalSourceHashOffsets(entry.getValue(), sourceOffset);
			if (normalized != entry.getValue()) {
				if (result == null) {
					result = new java.util.LinkedHashMap<>(hashKeys);
				}
				result.put(entry.getKey(), normalized);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry normalizeLocalSourceHashOffsets(
			@NotNull P3HashEntry entry,
			int sourceOffset
	) {
		java.util.Map<String, P3HashEntry> nestedKeys = normalizeLocalSourceHashOffsets(entry.nestedKeys, sourceOffset);
		int offset = entry.offset >= 0 && entry.offset < sourceOffset
				? sourceOffset + entry.offset
				: entry.offset;
		if (nestedKeys == entry.nestedKeys && offset == entry.offset) {
			return entry;
		}
		return new P3HashEntry(
				entry.className,
				entry.columns,
				entry.columnShape,
				nestedKeys,
				offset,
				entry.file,
				entry.sourceVarKey,
				entry.methodName,
				entry.targetClassName,
				entry.receiverVarKey,
				entry.syntheticReadChain
		);
	}

	private static boolean isNavigationSourceValue(@NotNull P3ResolvedValue value) {
		return value.hashKeys != null
				|| value.columns != null
				|| value.sourceVarKey != null
				|| value.methodName != null
				|| value.targetClassName != null
				|| value.receiverVarKey != null
				|| (!value.className.isEmpty() && !P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className));
	}

	private static @Nullable LocalHashEntrySourceValue resolveLocalHashEntrySourceRef(
			@NotNull String rawSourceVarKey,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		String sourceVarKey = P3VariableEffectiveShape.decodeHashSourceVarKey(rawSourceVarKey);
		int sourceLookupOffset = Math.min(
				P3VariableEffectiveShape.decodeHashSourceLookupOffset(rawSourceVarKey, assignmentOffset),
				assignmentOffset
		);
		P3VariableParser.PreviousLocalValue source = P3VariableParser.resolvePreviousLocalValueRef(
				sourceVarKey,
				parsedVariables,
				methodBoundary.ownerClass,
				methodBoundary.name,
				sourceLookupOffset,
				visited,
				value -> resolveSameFileMethodCallValue(
						value,
						text,
						parsedVariables,
						methodBoundary,
						resolvingLocalMethods
				)
		);
		if (source != null) {
			return new LocalHashEntrySourceValue(source.value, source.offset);
		}
		return null;
	}

	private static @Nullable LocalHashEntrySourceValue resolveLocalVarSourceValue(
			@NotNull String sourceVarKey,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		P3VariableParser.PreviousLocalValue local = P3VariableParser.resolvePreviousLocalValueRef(
				sourceVarKey,
				parsedVariables,
				methodBoundary.ownerClass,
				methodBoundary.name,
				assignmentOffset,
				new java.util.HashSet<>(visited)
		);
		P3ResolvedValue value = resolveLocalVarValue(
				sourceVarKey,
				text,
				parsedVariables,
				methodBoundary,
				assignmentOffset,
				visited,
				resolvingLocalMethods
		);
		return value != null ? new LocalHashEntrySourceValue(value, local != null ? local.offset : -1) : null;
	}

	private static @Nullable P3ResolvedValue resolveLocalVarValue(
			@NotNull String sourceVarKey,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		String decodedSourceVarKey = P3VariableEffectiveShape.decodeHashSourceVarKey(sourceVarKey);
		int sourceLookupOffset = P3VariableEffectiveShape.decodeHashSourceLookupOffset(sourceVarKey, assignmentOffset);
		if (!visited.add(decodedSourceVarKey + "@" + sourceLookupOffset)) return null;

		P3VariableParser.PreviousLocalValue local = P3VariableParser.resolvePreviousLocalValueRef(
				decodedSourceVarKey,
				parsedVariables,
				methodBoundary.ownerClass,
				methodBoundary.name,
				sourceLookupOffset,
				new java.util.HashSet<>(visited),
				value -> resolveSameFileMethodCallValue(
						value,
						text,
						parsedVariables,
						methodBoundary,
						resolvingLocalMethods
				)
		);
		if (local == null) return null;
		P3ResolvedValue current = local.value;

		if (current.receiverVarKey != null && current.targetClassName == null) {
			P3ResolvedValue receiver = resolveLocalVarValue(
					current.receiverVarKey,
					text,
					parsedVariables,
					methodBoundary,
					assignmentOffset,
					visited,
					resolvingLocalMethods
			);
			if (receiver != null && !receiver.className.isEmpty()
					&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(receiver.className)) {
				current = P3ResolvedValue.of(
						current.className,
						current.columns,
						current.sourceVarKey,
						current.hashKeys,
						current.hashSourceVars,
						current.methodName,
						receiver.className,
						current.receiverVarKey
				);
			}
		}

		if (current.sourceVarKey != null) {
			String nestedSourceVarKey = P3VariableEffectiveShape.decodeHashSourceVarKey(current.sourceVarKey);
			int nestedSourceLookupOffset = P3VariableEffectiveShape.decodeHashSourceLookupOffset(current.sourceVarKey, assignmentOffset);
			P3ResolvedValue nested = resolveLocalVarValue(
					nestedSourceVarKey,
					text,
					parsedVariables,
					methodBoundary,
					nestedSourceLookupOffset,
					visited,
					resolvingLocalMethods
			);
			if (nested != null) {
				return mergeResolvedValues(nested, current);
			}
		}

		return resolveLocalHashSourceVars(current, text, parsedVariables, methodBoundary, assignmentOffset,
				visited, resolvingLocalMethods);
	}

	private static @NotNull P3ResolvedValue resolveLocalHashSourceVars(
			@NotNull P3ResolvedValue value,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary methodBoundary,
			int assignmentOffset,
			@NotNull java.util.Set<String> visited,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		if (value.hashSourceVars == null || value.hashSourceVars.isEmpty()) return value;

		java.util.Map<String, P3HashEntry> merged = null;
		for (String rawSourceVarKey : value.hashSourceVars) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(rawSourceVarKey);
			String sourceVarKey = sourceRef.expressionOrLegacy();
			if (sourceRef.isHashOperation()) {
				continue;
			}
			int sourceLookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
					? sourceRef.lookupOffset
					: assignmentOffset;
			P3ResolvedValue sourceValue = resolveLocalVarValue(
					sourceVarKey,
					text,
					parsedVariables,
					methodBoundary,
					sourceLookupOffset,
					visited,
					resolvingLocalMethods
			);
			if (sourceValue != null && sourceValue.hashKeys != null && !sourceValue.hashKeys.isEmpty()) {
				merged = P3VariableEffectiveShape.mergeHashEntryMaps(merged, sourceValue.hashKeys);
			}
		}
		merged = P3VariableEffectiveShape.mergeHashEntryMaps(merged, value.hashKeys);
		if (merged == value.hashKeys) return value;
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				merged,
				null,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private static @Nullable P3ResolvedValue resolveSameFileMethodCallValue(
			@Nullable P3ResolvedValue value,
			@NotNull String text,
			@NotNull java.util.Map<String, java.util.List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@NotNull Parser3ClassUtils.MethodBoundary callerBoundary,
			@NotNull java.util.Set<String> resolvingLocalMethods
	) {
		P3ResolvedValue current = value;
		int depth = 0;
		while (current != null
				&& P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(current.className)
				&& current.methodName != null
				&& depth < 5) {
			depth++;
			String targetOwnerClass = current.targetClassName;
			if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
					&& "self".equals(current.receiverVarKey)
					&& callerBoundary.ownerClass != null && !callerBoundary.ownerClass.isEmpty()) {
				targetOwnerClass = callerBoundary.ownerClass;
			}
			if (current.receiverVarKey != null
					&& !"self".equals(current.receiverVarKey)
					&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
				return current;
			}

			String visitKey = current.methodName + "|" + targetOwnerClass;
			if (!resolvingLocalMethods.add(visitKey)) return current;
			try {
				Parser3ClassUtils.MethodBoundary targetBoundary =
						findSameFileMethodBoundary(text, current.methodName, targetOwnerClass);
				if (targetBoundary == null) return current;
				P3ResolvedValue next = inferResultInternal(
						text,
						targetBoundary,
						() -> parsedVariables,
						resolvingLocalMethods
				);
				if (next == null || next.equals(current)) return current;
				current = next;
			} finally {
				resolvingLocalMethods.remove(visitKey);
			}
		}
		return current;
	}

	private static @Nullable Parser3ClassUtils.MethodBoundary findSameFileMethodBoundary(
			@NotNull String text,
			@NotNull String methodName,
			@Nullable String ownerClass
	) {
		java.util.List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		java.util.List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(text, classes);
		for (Parser3ClassUtils.MethodBoundary method : methods) {
			if (!methodName.equals(method.name)) continue;
			if (!java.util.Objects.equals(ownerClass, method.ownerClass)) continue;
			return method;
		}
		return null;
	}

	private static @NotNull P3ResolvedValue mergeResolvedValues(
			@NotNull P3ResolvedValue base,
			@NotNull P3ResolvedValue overlay
	) {
		return new P3ResolvedValue(
				chooseRicherClassName(base.className, overlay.className),
				overlay.columns != null ? overlay.columns : base.columns,
				overlay.columnShape != null ? overlay.columnShape : base.columnShape,
				overlay.sourceVarKey != null ? overlay.sourceVarKey : base.sourceVarKey,
				P3VariableEffectiveShape.mergeHashEntryMaps(base.hashKeys, overlay.hashKeys),
				mergeStringLists(base.hashSourceVars, overlay.hashSourceVars),
				overlay.methodName != null ? overlay.methodName : base.methodName,
				overlay.targetClassName != null ? overlay.targetClassName : base.targetClassName,
				overlay.receiverVarKey != null ? overlay.receiverVarKey : base.receiverVarKey,
				base.dynamicAccess || overlay.dynamicAccess
		);
	}

	private static @NotNull String chooseRicherClassName(
			@NotNull String baseClassName,
			@NotNull String overlayClassName
	) {
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(overlayClassName) && !overlayClassName.isEmpty()) {
			return overlayClassName;
		}
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(baseClassName) && !baseClassName.isEmpty()) {
			return baseClassName;
		}
		return overlayClassName;
	}

	private static @Nullable java.util.List<String> mergeStringLists(
			@Nullable java.util.List<String> base,
			@Nullable java.util.List<String> overlay
	) {
		if (base == null || base.isEmpty()) return overlay;
		if (overlay == null || overlay.isEmpty()) return base;
		java.util.List<String> merged = new java.util.ArrayList<>(base);
		for (String value : overlay) {
			if (!merged.contains(value)) merged.add(value);
		}
		return merged;
	}

	private static final class LocalHashEntrySourceValue {
		private final @NotNull P3ResolvedValue value;
		private final int offset;

		private LocalHashEntrySourceValue(@NotNull P3ResolvedValue value, int offset) {
			this.value = value;
			this.offset = offset;
		}
	}

	private static final class RootRelativeSourceValue {
		private final @NotNull P3ResolvedValue value;
		private final boolean replacesRoot;

		private RootRelativeSourceValue(
				@NotNull P3ResolvedValue value,
				boolean replacesRoot
		) {
			this.value = value;
			this.replacesRoot = replacesRoot;
		}
	}
}
