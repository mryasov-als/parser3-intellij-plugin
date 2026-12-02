package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Собирает эффективную форму переменной из последовательности присваиваний.
 * Безусловные полные присваивания сбрасывают структуру, additive-записи и записи
 * внутри веток ^if дополняют её.
 */
final class P3VariableEffectiveShape {
	private final @NotNull String sourceVarKey;
	private final boolean ignoreForeachScopedSource;

	private @Nullable P3VariableFileIndex.VariableRecord lastVisible;
	private @Nullable P3VariableFileIndex.VariableRecord lastNonAdditiveVisible;
	private @Nullable P3VariableFileIndex.VariableRecord lastNonSyntheticVisible;
	private @Nullable Map<String, P3HashEntry> allHashKeys;
	private @Nullable List<String> allHashSourceVars;
	private @Nullable List<String> allColumns;
	private @Nullable String bestColumnShape;
	private @Nullable String bestSourceVarKey;
	private @Nullable String bestClassName;
	private boolean bestClassNameFromWeakMerge;

	P3VariableEffectiveShape(@NotNull String sourceVarKey, boolean ignoreForeachScopedSource) {
		this.sourceVarKey = sourceVarKey;
		this.ignoreForeachScopedSource = ignoreForeachScopedSource;
	}

	void add(@NotNull P3VariableFileIndex.VariableRecord info) {
		boolean syntheticReadChain = isSyntheticReadChainAdditive(info);
		if (syntheticReadChain
				&& lastNonAdditiveVisible != null
				&& lastNonAdditiveVisible.offset < info.offset
				&& hasExplicitSourceShape(lastNonAdditiveVisible)) {
			return;
		}
		if (isRootOnlySyntheticReadChain(info)
				&& lastVisible != null
				&& isRootOnlySyntheticReadChain(lastVisible)) {
			return;
		}
		if (lastVisible == null || info.offset > lastVisible.offset) {
			lastVisible = info;
		}
		if (!info.isAdditive && (lastNonAdditiveVisible == null || info.offset > lastNonAdditiveVisible.offset)) {
			lastNonAdditiveVisible = info;
		}
		if (!syntheticReadChain
				&& (lastNonSyntheticVisible == null || info.offset > lastNonSyntheticVisible.offset)) {
			lastNonSyntheticVisible = info;
		}
		if (shouldApplyWholeValueOverride(info)) {
			applyWholeValueOverride();
		}
		if (info.sourceVarKey != null && !info.sourceVarKey.isEmpty()) {
			if (!info.isAdditive || info.isConditional || bestSourceVarKey == null) {
				bestSourceVarKey = shouldSnapshotSourceVarKey(info)
						? encodeHashSourceAtOffset(info.sourceVarKey, info.offset)
						: info.sourceVarKey;
			}
		}
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className) && !info.className.isEmpty()
				&& (!isWeakShapeWrite(info) || bestClassName == null)) {
			bestClassName = info.className;
			bestClassNameFromWeakMerge = isWeakShapeWrite(info);
		}
		allColumns = mergeStringLists(allColumns, info.columns);
		if (info.columnShape != null && !info.columnShape.isEmpty()) {
			bestColumnShape = info.columnShape;
		}
		allHashKeys = mergeHashEntryMaps(allHashKeys, info.hashKeys);
		if (info.hashSourceVars != null && !info.hashSourceVars.isEmpty()) {
			if (allHashSourceVars == null) allHashSourceVars = new ArrayList<>();
			for (String sv : info.hashSourceVars) {
				String sourceAtOffset = encodeHashSourceAtOffset(sv, info.offset);
				if (!allHashSourceVars.contains(sourceAtOffset)) allHashSourceVars.add(sourceAtOffset);
			}
		}
	}

	boolean hasVisible() {
		return lastVisible != null;
	}

	int lastVisibleOffset() {
		return lastVisible != null ? lastVisible.offset : -1;
	}

	boolean lastVisibleConditional() {
		return lastVisible != null && lastVisible.isConditional;
	}

	int navigationVisibleOffset() {
		if (lastVisible == null) return -1;
		P3VariableFileIndex.VariableRecord navigationVisible = lastVisible;
		if (isSyntheticReadChainAdditive(lastVisible) && lastNonSyntheticVisible != null) {
			navigationVisible = lastNonSyntheticVisible;
		}
		if (navigationVisible.isAdditive
				&& lastNonAdditiveVisible != null
				&& (isExternalShapeMutation(navigationVisible) || isHashKeyShapeMutation(navigationVisible))) {
			P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
			return structuralVisible != null ? structuralVisible.offset : navigationVisible.offset;
		}
		return navigationVisible.offset;
	}

	private static boolean isHashKeyShapeMutation(@NotNull P3VariableFileIndex.VariableRecord info) {
		return info.hashKeys != null && !info.hashKeys.isEmpty();
	}

	private static boolean isExternalShapeMutation(@NotNull P3VariableFileIndex.VariableRecord info) {
		return info.sourceVarKey != null
				|| info.methodName != null
				|| info.targetClassName != null
				|| info.receiverVarKey != null
				|| (info.hashSourceVars != null && !info.hashSourceVars.isEmpty());
	}

	@Nullable P3VariableFileIndex.VariableRecord structuralVisible() {
		if (lastVisible == null) return null;
		if (lastVisible.isAdditive && lastNonAdditiveVisible != null) return lastNonAdditiveVisible;
		if (lastVisible.isAdditive
				&& isSyntheticReadChainAdditive(lastVisible)
				&& lastNonSyntheticVisible != null) {
			return lastNonSyntheticVisible;
		}
		return lastVisible;
	}

	@NotNull String className() {
		P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
		if (structuralVisible == null) return P3VariableFileIndex.UNKNOWN_TYPE;

		String className = structuralVisible.className;
		if (structuralVisible.isConditional
				&& structuralVisible.sourceVarKey != null
				&& !structuralVisible.sourceVarKey.isEmpty()) {
			return className;
		}
		if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& structuralVisible.sourceVarKey != null
				&& bestClassNameFromWeakMerge
				&& "hash".equals(bestClassName)) {
			return P3VariableFileIndex.UNKNOWN_TYPE;
		} else if (P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& bestClassName != null
				&& canInheritBestStructure(structuralVisible)) {
			className = bestClassName;
		}
		return className;
	}

	@Nullable Map<String, P3HashEntry> hashKeys() {
		return allHashKeys != null ? allHashKeys : (lastVisible != null ? lastVisible.hashKeys : null);
	}

	@Nullable List<String> columns() {
		P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
		if (structuralVisible == null) return null;
		return applyColumnHashMutations(
				allColumns != null ? allColumns : structuralVisible.columns,
				hashKeys());
	}

	@Nullable String columnShape() {
		P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
		if (structuralVisible == null) return null;
		return bestColumnShape != null ? bestColumnShape : structuralVisible.columnShape;
	}

	@Nullable List<String> hashSourceVars() {
		return allHashSourceVars != null ? allHashSourceVars : (lastVisible != null ? lastVisible.hashSourceVars : null);
	}

	@Nullable String effectiveSourceVarKey() {
		P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
		if (structuralVisible == null) return null;
		if (lastVisible != null && lastVisible.isConditional
				&& lastVisible.sourceVarKey != null
				&& !lastVisible.sourceVarKey.isEmpty()) {
			return bestSourceVarKey;
		}
		return canInheritBestStructure(structuralVisible) && bestSourceVarKey != null
				? bestSourceVarKey : structuralVisible.sourceVarKey;
	}

	@Nullable P3ResolvedValue toResolvedValue() {
		P3VariableFileIndex.VariableRecord structuralVisible = structuralVisible();
		if (structuralVisible == null) return null;
		return P3ResolvedValue.of(
				className(),
				columns(),
				columnShape(),
				effectiveSourceVarKey(),
				hashKeys(),
				hashSourceVars(),
				structuralVisible.methodName,
				structuralVisible.targetClassName,
				structuralVisible.receiverVarKey
		);
	}

	static boolean isSyntheticReadChainAdditive(@NotNull P3VariableFileIndex.VariableRecord info) {
		return info.isAdditive
				&& info.columns == null
				&& info.sourceVarKey == null
				&& (info.hashSourceVars == null || info.hashSourceVars.isEmpty())
				&& info.methodName == null
				&& info.targetClassName == null
				&& info.receiverVarKey == null
				&& (info.hashKeys == null || containsOnlySyntheticReadChainKeys(info.hashKeys));
	}

	static boolean isRootOnlySyntheticReadChain(@NotNull P3VariableFileIndex.VariableRecord info) {
		return isSyntheticReadChainAdditive(info)
				&& (info.hashKeys == null || info.hashKeys.isEmpty());
	}

	private static boolean hasExplicitSourceShape(@NotNull P3VariableFileIndex.VariableRecord info) {
		return (info.hashSourceVars != null && !info.hashSourceVars.isEmpty())
				|| (info.columns != null && !info.columns.isEmpty());
	}

	static boolean hasSourceBackedShape(@NotNull P3VariableFileIndex.VariableRecord info) {
		return hasExplicitSourceShape(info);
	}

	private boolean shouldApplyWholeValueOverride(@NotNull P3VariableFileIndex.VariableRecord info) {
		return !isWeakShapeWrite(info) && !isSelfReference(info);
	}

	private static boolean isWeakShapeWrite(@NotNull P3VariableFileIndex.VariableRecord info) {
		return info.isAdditive || info.isConditional;
	}

	private boolean isSelfReference(@NotNull P3VariableFileIndex.VariableRecord info) {
		return sourceVarKey.equals(info.sourceVarKey)
				|| (info.hashSourceVars != null && info.hashSourceVars.contains(sourceVarKey));
	}

	private void applyWholeValueOverride() {
		allHashKeys = null;
		allHashSourceVars = null;
		allColumns = null;
		bestColumnShape = null;
		bestSourceVarKey = null;
		bestClassName = null;
	}

	private static @Nullable List<String> mergeStringLists(
			@Nullable List<String> oldValues,
			@Nullable List<String> newValues
	) {
		if (oldValues == null || oldValues.isEmpty()) return newValues;
		if (newValues == null || newValues.isEmpty()) return oldValues;
		List<String> merged = new ArrayList<>(oldValues);
		for (String value : newValues) {
			if (!merged.contains(value)) merged.add(value);
		}
		return merged;
	}

	private static boolean isWildcardValueSource(@Nullable String sourceVarKey) {
		return P3SourceRef.fromLegacy(sourceVarKey).isWildcardChain();
	}

	private static boolean containsOnlySyntheticReadChainKeys(@Nullable Map<String, P3HashEntry> hashKeys) {
		if (hashKeys == null || hashKeys.isEmpty()) return false;
		for (P3HashEntry entry : hashKeys.values()) {
			if (!isSyntheticReadChainEntry(entry)) return false;
		}
		return true;
	}

	private static boolean isSyntheticReadChainEntry(@NotNull P3HashEntry entry) {
		if (!entry.syntheticReadChain
				|| entry.columns != null
				|| entry.sourceVarKey != null
				|| entry.methodName != null
				|| entry.targetClassName != null
				|| entry.receiverVarKey != null) {
			return false;
		}
		if (entry.nestedKeys == null || entry.nestedKeys.isEmpty()) return true;
		return containsOnlySyntheticReadChainKeys(entry.nestedKeys);
	}

	private boolean canInheritBestStructure(@NotNull P3VariableFileIndex.VariableRecord structuralVisible) {
		boolean isForeachScopedSource =
				ignoreForeachScopedSource
						&& structuralVisible.sourceVarKey != null
						&& P3SourceRef.fromLegacy(structuralVisible.sourceVarKey).isForeachScoped();
		return (structuralVisible.sourceVarKey != null && !isForeachScopedSource)
				|| structuralVisible.columns != null
				|| structuralVisible.hashKeys != null
				|| structuralVisible.hashSourceVars != null
				|| (allHashKeys != null && !allHashKeys.isEmpty())
				|| (allHashSourceVars != null && !allHashSourceVars.isEmpty());
	}

	static @Nullable Map<String, P3HashEntry> mergeHashEntryMaps(
			@Nullable Map<String, P3HashEntry> oldMap,
			@Nullable Map<String, P3HashEntry> newMap
	) {
		if (oldMap == null || oldMap.isEmpty()) return newMap;
		if (newMap == null || newMap.isEmpty()) return oldMap;

		if (containsOnlyMutationMarkers(oldMap) && containsOnlyMutationMarkers(newMap)) {
			Map<String, P3HashEntry> mergedMarkers = new LinkedHashMap<>(oldMap);
			mergedMarkers.putAll(newMap);
			return mergedMarkers;
		}

		Map<String, P3HashEntry> merged = new LinkedHashMap<>(oldMap);
		Map<String, P3HashEntry> renamedEntries = new LinkedHashMap<>();
		for (Map.Entry<String, P3HashEntry> entry : newMap.entrySet()) {
			P3HashEntry newEntry = entry.getValue();
			if (P3VariableParser.isDeletedHashEntry(newEntry)) {
				merged.remove(entry.getKey());
			} else if (P3VariableParser.isRenamedHashEntry(newEntry)) {
				String oldKey = P3VariableParser.getRenamedHashSource(newEntry);
				P3HashEntry renamedEntry = oldKey != null ? oldMap.get(oldKey) : null;
				if (oldKey != null) {
					merged.remove(oldKey);
				}
				merged.remove(entry.getKey());
				if (renamedEntry != null) {
					renamedEntries.put(entry.getKey(), renamedEntry);
				}
			}
		}
		for (Map.Entry<String, P3HashEntry> entry : newMap.entrySet()) {
			P3HashEntry newEntry = entry.getValue();
			if (P3VariableParser.isDeletedHashEntry(newEntry) || P3VariableParser.isRenamedHashEntry(newEntry)) {
				continue;
			}
			P3HashEntry oldEntry = merged.get(entry.getKey());
			if (oldEntry != null && newEntry != null) {
				merged.put(entry.getKey(), mergeP3HashEntry(oldEntry, newEntry));
			} else {
				merged.put(entry.getKey(), newEntry);
			}
		}
		merged.putAll(renamedEntries);
		return merged;
	}

	private static boolean containsOnlyMutationMarkers(@NotNull Map<String, P3HashEntry> map) {
		if (map.isEmpty()) return false;
		for (P3HashEntry info : map.values()) {
			if (!P3VariableParser.isDeletedHashEntry(info) && !P3VariableParser.isRenamedHashEntry(info)) {
				return false;
			}
		}
		return true;
	}

	static boolean isHashSourceAtOffset(@NotNull String sourceVarKey) {
		return P3SourceRef.fromLegacy(sourceVarKey).isSnapshot();
	}

	static @NotNull String encodeHashSourceAtOffset(@NotNull String sourceVarKey, int offset) {
		String encoded = P3SourceRef.fromLegacy(sourceVarKey).withSnapshotOffset(offset).toLegacyValue();
		return encoded != null ? encoded : sourceVarKey;
	}

	static @NotNull String decodeHashSourceVarKey(@NotNull String sourceVarKey) {
		return P3SourceRef.fromLegacy(sourceVarKey).expressionOrLegacy();
	}

	static int decodeHashSourceLookupOffset(@NotNull String sourceVarKey, int fallbackOffset) {
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		return sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0 ? sourceRef.lookupOffset : fallbackOffset;
	}

	private boolean shouldSnapshotSourceVarKey(@NotNull P3VariableFileIndex.VariableRecord info) {
		if (info.sourceVarKey == null || info.sourceVarKey.isEmpty()) return false;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(info.sourceVarKey);
		String decodedSourceVarKey = sourceRef.expressionOrLegacy();
		if (sourceRef.isForeachScoped()) return false;
		if (sourceRef.isHashOperation()) return true;
		if (decodedSourceVarKey.equals(sourceVarKey) || decodedSourceVarKey.startsWith(sourceVarKey + ".")) return true;
		return !P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className);
	}

	static @Nullable List<String> applyColumnHashMutations(
			@Nullable List<String> columns,
			@Nullable Map<String, P3HashEntry> hashKeys
	) {
		if (columns == null || columns.isEmpty() || hashKeys == null || hashKeys.isEmpty()) return columns;

		Map<String, String> renameByOldKey = new LinkedHashMap<>();
		Set<String> deletedKeys = new HashSet<>();
		for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry info = entry.getValue();
			if (P3VariableParser.isDeletedHashEntry(info)) {
				deletedKeys.add(entry.getKey());
			} else if (P3VariableParser.isRenamedHashEntry(info)) {
				String oldKey = P3VariableParser.getRenamedHashSource(info);
				if (oldKey != null && !oldKey.isEmpty()) {
					renameByOldKey.put(oldKey, entry.getKey());
					deletedKeys.add(oldKey);
				}
			}
		}
		if (renameByOldKey.isEmpty() && deletedKeys.isEmpty()) return columns;

		List<String> result = new ArrayList<>(columns.size());
		for (String column : columns) {
			String renamedColumn = renameByOldKey.get(column);
			if (renamedColumn != null) {
				if (!renamedColumn.isEmpty()) result.add(renamedColumn);
			} else if (!deletedKeys.contains(column)) {
				result.add(column);
			}
		}
		return result.isEmpty() ? null : result;
	}

	static @NotNull P3HashEntry mergeP3HashEntry(
			@NotNull P3HashEntry oldInfo,
			@NotNull P3HashEntry newInfo
	) {
		if (isBuiltinSystemFieldReadChain(oldInfo, newInfo)) {
			return oldInfo;
		}
		if (!newInfo.syntheticReadChain && isMethodResultEntry(oldInfo) && !isMethodResultEntry(newInfo) && newInfo.offset >= 0) {
			return newInfo;
		}
		boolean keepOldMethodResult = newInfo.syntheticReadChain && isMethodResultEntry(oldInfo) && !isMethodResultEntry(newInfo);
		String mergedClassName = keepOldMethodResult
				? oldInfo.className
				: chooseRicherClassName(oldInfo.className, newInfo.className);
		List<String> mergedColumns = newInfo.columns != null ? newInfo.columns : oldInfo.columns;
		Map<String, P3HashEntry> mergedNested = shouldResetNestedShape(oldInfo, newInfo)
				? null
				: mergeHashEntryMaps(oldInfo.nestedKeys, newInfo.nestedKeys);
		boolean keepOldRealTarget = newInfo.syntheticReadChain && !oldInfo.syntheticReadChain && oldInfo.offset >= 0;
		int mergedOffset = !keepOldRealTarget && newInfo.offset >= 0 ? newInfo.offset : oldInfo.offset;
		com.intellij.openapi.vfs.VirtualFile mergedFile =
				!keepOldRealTarget && newInfo.offset >= 0 && newInfo.file != null ? newInfo.file : oldInfo.file;
		boolean useNewMethodMeta = newInfo.methodName != null
				|| newInfo.targetClassName != null
				|| newInfo.receiverVarKey != null;
		String mergedSourceVarKey = newInfo.sourceVarKey != null ? newInfo.sourceVarKey : oldInfo.sourceVarKey;
		String mergedDescription = newInfo.description != null ? newInfo.description : oldInfo.description;
		boolean mergedSyntheticReadChain = oldInfo.syntheticReadChain && newInfo.syntheticReadChain;
		return new P3HashEntry(
				mergedClassName,
				mergedColumns,
				oldInfo.columnShape != null ? oldInfo.columnShape : newInfo.columnShape,
				mergedDescription,
				mergedNested,
				mergedOffset,
				mergedFile,
				mergedSourceVarKey,
				useNewMethodMeta ? newInfo.methodName : oldInfo.methodName,
				useNewMethodMeta ? newInfo.targetClassName : oldInfo.targetClassName,
				useNewMethodMeta ? newInfo.receiverVarKey : oldInfo.receiverVarKey,
				mergedSyntheticReadChain
		);
	}

	private static boolean isMethodResultEntry(@NotNull P3HashEntry info) {
		return P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				|| info.methodName != null
				|| info.targetClassName != null
				|| info.receiverVarKey != null;
	}

	private static boolean shouldResetNestedShape(
			@NotNull P3HashEntry oldInfo,
			@NotNull P3HashEntry newInfo
	) {
		if (newInfo.syntheticReadChain || newInfo.offset < 0 || newInfo.nestedKeys != null) {
			return false;
		}
		if (P3VariableParser.isDeletedHashEntry(newInfo) || P3VariableParser.isRenamedHashEntry(newInfo)) {
			return false;
		}
		if (isMethodResultEntry(oldInfo) && !isMethodResultEntry(newInfo)) {
			return true;
		}
		return oldInfo.nestedKeys != null && !oldInfo.nestedKeys.isEmpty();
	}

	static @Nullable P3HashEntry resolveHashEntry(
			@NotNull Map<String, P3HashEntry> currentKeys,
			@NotNull String key
	) {
		if ("*".equals(key)) {
			return resolveDynamicHashEntry(currentKeys);
		}
		P3HashEntry entry = currentKeys.get(key);
		P3HashEntry wildcard = resolveWildcardEntry(currentKeys);
		if (entry == null) return wildcard;
		if (wildcard == null || P3VariableParser.isDeletedHashEntry(entry)
				|| P3VariableParser.isRenamedHashEntry(entry)) {
			return entry;
		}
		P3HashEntry directWildcard = currentKeys.get("*");
		if (shouldMergeDirectWildcardIntoExactEntry(entry, directWildcard)) {
			return mergeP3HashEntry(directWildcard, entry);
		}
		if (hasOwnExactHashEntryShape(entry)) {
			return entry;
		}
		P3HashEntry merged = mergeP3HashEntry(wildcard, entry);
		if (shouldUseExactReadChainNavigationOverWildcard(entry, wildcard)) {
			return withNavigationTarget(merged, entry);
		}
		return merged;
	}

	private static boolean shouldMergeDirectWildcardIntoExactEntry(
			@NotNull P3HashEntry entry,
			@Nullable P3HashEntry wildcard
	) {
		return wildcard != null
				&& !wildcard.syntheticReadChain
				&& entry.nestedKeys != null
				&& !entry.nestedKeys.isEmpty()
				&& wildcard.nestedKeys != null
				&& !wildcard.nestedKeys.isEmpty()
				&& entry.offset >= 0
				&& wildcard.offset >= entry.offset;
	}

	private static boolean shouldUseExactReadChainNavigationOverWildcard(
			@NotNull P3HashEntry entry,
			@NotNull P3HashEntry wildcard
	) {
		return entry.syntheticReadChain
				&& entry.offset >= 0
				&& wildcard.offset >= 0;
	}

	private static @NotNull P3HashEntry withNavigationTarget(
			@NotNull P3HashEntry value,
			@NotNull P3HashEntry navigationTarget
	) {
		return new P3HashEntry(
				value.className,
				value.columns,
				value.columnShape,
				value.description,
				value.nestedKeys,
				navigationTarget.offset,
				navigationTarget.file != null ? navigationTarget.file : value.file,
				value.sourceVarKey,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.syntheticReadChain
		);
	}

	private static boolean hasOwnExactHashEntryShape(@NotNull P3HashEntry entry) {
		if (entry.columns != null || entry.columnShape != null) {
			return true;
		}
		if (entry.nestedKeys != null && !entry.nestedKeys.isEmpty()) {
			return true;
		}
		return entry.className != null
				&& !entry.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(entry.className)
				&& !"hash".equals(entry.className)
				&& !"array".equals(entry.className)
				&& !"string".equals(entry.className);
	}

	/**
	 * При fallback на wildcard '*' мержит nestedKeys из '*' + nestedKeys всех явных ключей.
	 * Пример: $data[$.key1[$.xxx[]] $.key2[$.yyy[]]] + ^data.add[^hash::sql{...}]
	 * → $data.x. → {xxx, yyy} (от key1, key2) + {name, value} (от *)
	 */
	static @Nullable P3HashEntry resolveWildcardEntry(
			@NotNull Map<String, P3HashEntry> currentKeys
	) {
		P3HashEntry wildcard = currentKeys.get("*");
		if (wildcard == null) return null;

		Map<String, P3HashEntry> merged = new LinkedHashMap<>();
		for (Map.Entry<String, P3HashEntry> entry : currentKeys.entrySet()) {
			if (!"*".equals(entry.getKey()) && entry.getValue().nestedKeys != null) {
				merged = mergeHashEntryMaps(merged, entry.getValue().nestedKeys);
			}
		}
		if (wildcard.nestedKeys != null) {
			merged = mergeHashEntryMaps(merged, wildcard.nestedKeys);
		}

		if (merged.isEmpty()) return wildcard;
		return new P3HashEntry(
				wildcard.className,
				null,
				merged,
				wildcard.offset,
				wildcard.file,
				wildcard.sourceVarKey,
				wildcard.methodName,
				wildcard.targetClassName,
				wildcard.receiverVarKey
		);
	}

	/**
	 * Динамический сегмент .[$key] нормализуется в "*".
	 * Если явного wildcard нет, берём объединённую форму всех известных значений.
	 */
	static @Nullable P3HashEntry resolveDynamicHashEntry(
			@NotNull Map<String, P3HashEntry> currentKeys
	) {
		P3HashEntry wildcard = resolveWildcardEntry(currentKeys);
		if (wildcard != null) return wildcard;

		P3HashEntry merged = null;
		for (Map.Entry<String, P3HashEntry> currentEntry : currentKeys.entrySet()) {
			if ("*".equals(currentEntry.getKey())) continue;
			P3HashEntry valueInfo = currentEntry.getValue();
			if (valueInfo == null
					|| P3VariableParser.isDeletedHashEntry(valueInfo)
					|| P3VariableParser.isRenamedHashEntry(valueInfo)) {
				continue;
			}
			merged = merged == null ? valueInfo : mergeP3HashEntry(merged, valueInfo);
		}
		return merged;
	}

	static @Nullable Map<String, P3HashEntry> hashKeysFromColumns(
			@Nullable List<String> columns
	) {
		if (columns == null || columns.isEmpty()) return null;
		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		for (String column : columns) {
			result.put(column, new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE));
		}
		return result;
	}

	static @Nullable Map<String, P3HashEntry> collectForeachElementKeys(
			@Nullable Map<String, P3HashEntry> collectionKeys
	) {
		if (collectionKeys == null || collectionKeys.isEmpty()) return null;

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		for (Map.Entry<String, P3HashEntry> entry : collectionKeys.entrySet()) {
			P3HashEntry valueInfo = entry.getValue();
			if (valueInfo != null && valueInfo.nestedKeys != null && !valueInfo.nestedKeys.isEmpty()) {
				result = mergeHashEntryMaps(result, unwrapWildcardOnlyKeys(valueInfo.nestedKeys));
			}
		}

		return result.isEmpty() ? null : result;
	}

	static @Nullable P3HashEntry mergeArrayElementInfos(@Nullable Map<String, P3HashEntry> arrayKeys) {
		if (arrayKeys == null || arrayKeys.isEmpty()) return null;
		P3HashEntry merged = null;
		for (Map.Entry<String, P3HashEntry> entry : arrayKeys.entrySet()) {
			String key = entry.getKey();
			if ("count".equals(key)) continue;
			P3HashEntry value = entry.getValue();
			P3HashEntry candidate = "*".equals(key) ? value : arrayElementInfoFromExplicitIndex(value);
			if (candidate == null) continue;
			merged = merged == null ? candidate : mergeP3HashEntry(merged, candidate);
		}
		return merged;
	}

	private static @Nullable P3HashEntry arrayElementInfoFromExplicitIndex(@NotNull P3HashEntry value) {
		if (value.nestedKeys != null && !value.nestedKeys.isEmpty()) {
			return new P3HashEntry("hash", value.columns, value.nestedKeys, value.offset,
					value.sourceVarKey, value.methodName, value.targetClassName, value.receiverVarKey);
		}
		if (value.sourceVarKey != null || value.methodName != null || value.receiverVarKey != null
				|| value.targetClassName != null || value.columns != null
				|| !P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className)) {
			return value;
		}
		return null;
	}

	static @NotNull Map<String, P3HashEntry> unwrapWildcardOnlyKeys(
			@NotNull Map<String, P3HashEntry> keys
	) {
		Map<String, P3HashEntry> current = keys;
		while (current.size() == 1 && current.containsKey("*")) {
			P3HashEntry wildcard = current.get("*");
			if (wildcard == null || wildcard.nestedKeys == null || wildcard.nestedKeys.isEmpty()) {
				break;
			}
			current = wildcard.nestedKeys;
		}
		return current;
	}

	static @NotNull Map<String, P3HashEntry> completionHashKeys(
			@NotNull Map<String, P3HashEntry> keys
	) {
		return completionHashKeys(keys, true);
	}

	static @NotNull Map<String, P3HashEntry> completionHashKeys(
			@NotNull Map<String, P3HashEntry> keys,
			boolean selectedElement
	) {
		if (!keys.containsKey("*")) {
			return keys;
		}
		if (!selectedElement) {
			Map<String, P3HashEntry> result = new LinkedHashMap<>(keys);
			result.remove("*");
			return result;
		}
		P3HashEntry wildcard = keys.get("*");
		Map<String, P3HashEntry> result;
		if (hasOwnTopLevelKeysBesideWildcard(keys)
				&& wildcard != null
				&& wildcard.nestedKeys != null
				&& !wildcard.nestedKeys.isEmpty()) {
			result = mergeHashEntryMaps(wildcard.nestedKeys, keys);
		} else if (!hasOwnTopLevelKeysBesideWildcard(keys)
				&& wildcard != null
				&& wildcard.nestedKeys != null
				&& !wildcard.nestedKeys.isEmpty()) {
			result = new LinkedHashMap<>(wildcard.nestedKeys);
		} else {
			result = new LinkedHashMap<>(keys);
		}
		result.remove("*");
		return result;
	}

	static boolean hasOwnTopLevelKeysBesideWildcard(@NotNull Map<String, P3HashEntry> keys) {
		for (String key : keys.keySet()) {
			if (!"*".equals(key)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isBuiltinSystemFieldReadChain(
			@NotNull P3HashEntry oldInfo,
			@NotNull P3HashEntry newInfo
	) {
		if (!Parser3BuiltinMethods.isBuiltinClass(oldInfo.className)) return false;
		if (!"hash".equals(newInfo.className)) return false;
		if (newInfo.nestedKeys == null || newInfo.nestedKeys.isEmpty()) return false;

		for (String key : newInfo.nestedKeys.keySet()) {
			if (findBuiltinInstanceProperty(oldInfo.className, key) == null) {
				return false;
			}
		}
		return true;
	}

	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findBuiltinInstanceProperty(
			@NotNull String className,
			@NotNull String propertyName
	) {
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getPropertiesForClass(className)) {
			if (property.name.equals(propertyName)) {
				return property;
			}
		}
		return null;
	}

	private static @NotNull String chooseRicherClassName(
			@NotNull String oldClassName,
			@NotNull String newClassName
	) {
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(newClassName) && !newClassName.isEmpty()) return newClassName;
		if (!P3VariableFileIndex.UNKNOWN_TYPE.equals(oldClassName) && !oldClassName.isEmpty()) return oldClassName;
		return newClassName;
	}
}
