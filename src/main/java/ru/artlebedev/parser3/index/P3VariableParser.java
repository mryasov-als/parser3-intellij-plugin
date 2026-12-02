package ru.artlebedev.parser3.index;

import com.intellij.openapi.progress.ProgressManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionSupport;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.Parser3VariableTailUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Посимвольный парсер переменных Parser3.
 * Единственный источник истины для парсинга присваиваний переменных.
 *
 * Заменяет 6 regex-паттернов в P3VariableFileIndex одним проходом по тексту.
 *
 * Распознаёт:
 * 1. $var[^UserClass::method]      → className = UserClass
 * 2. $var[^builtinClass::method]   → className = builtinClass, + колонки для table
 * 3. $var[^builtinClass:method]    → className = returnType(class, method), + колонки для table
 * 4. $var[^userMethod[]]           → className = METHOD_CALL_MARKER, methodName
 * 5. $var[^UserClass:method[]]     → className = METHOD_CALL_MARKER, methodName, targetClassName
 * 6. $var[$.key[...]]              → className = hash, hashKeys (рекурсивный парсинг)
 * 7. $var[...] (остальное)         → className = UNKNOWN_TYPE
 *
 * Все формы с prefix: $self.var, $MAIN:var
 */
public final class P3VariableParser {

	private static final boolean DEBUG = false;
	private static final Set<String> BUILTIN_OBJECT_METHOD_NAMES = buildBuiltinObjectMethodNames();

	private P3VariableParser() {}

	// === Результат парсинга содержимого скобок ===

	/**
	 * Результат парсинга содержимого [...] или (...).
	 * Единая структура — используется и для $var[...], и для $.key[...].
	 */
	static final class ParsedValue {
		final @NotNull String className;
		final @Nullable List<String> columns;       // колонки таблицы
		final @Nullable String columnShape;         // источник фиксированных колонок, например file:list
		final @Nullable String sourceVarKey;         // ключ переменной-источника
		final @Nullable Map<String, P3HashEntry> hashKeys; // ключи хеша
		final @Nullable List<String> hashSourceVars; // переменные-источники для мержа ключей ($data2[$data $.key[...]])
		final @Nullable String methodName;           // имя метода (для METHOD_CALL_MARKER)
		final @Nullable String targetClassName;      // класс метода (для METHOD_CALL_MARKER)

		final @Nullable String receiverVarKey;

		ParsedValue(@NotNull String className) {
			this(className, null, null, null, null, null, null, null);
		}

		ParsedValue(@NotNull String className, @Nullable List<String> columns, @Nullable String sourceVarKey) {
			this(className, columns, sourceVarKey, null, null, null, null, null);
		}

		ParsedValue(@NotNull String className, @Nullable List<String> columns,
					@Nullable String columnShape, @Nullable String sourceVarKey) {
			this(className, columns, columnShape, sourceVarKey, null, null, null, null, null);
		}

		ParsedValue(@NotNull String className, @Nullable List<String> columns, @Nullable String sourceVarKey,
					@Nullable Map<String, P3HashEntry> hashKeys, @Nullable List<String> hashSourceVars,
					@Nullable String methodName, @Nullable String targetClassName,
					@Nullable String receiverVarKey) {
			this(className, columns, null, sourceVarKey, hashKeys, hashSourceVars, methodName, targetClassName, receiverVarKey);
		}

		ParsedValue(@NotNull String className, @Nullable List<String> columns,
					@Nullable String columnShape, @Nullable String sourceVarKey,
					@Nullable Map<String, P3HashEntry> hashKeys, @Nullable List<String> hashSourceVars,
					@Nullable String methodName, @Nullable String targetClassName,
					@Nullable String receiverVarKey) {
			this.className = className;
			this.columns = columns;
			this.columnShape = columnShape;
			this.sourceVarKey = sourceVarKey;
			this.hashKeys = hashKeys;
			this.hashSourceVars = hashSourceVars;
			this.methodName = methodName;
			this.targetClassName = targetClassName;
			this.receiverVarKey = receiverVarKey;
		}

		/** Хеш-литерал */
		static ParsedValue hash(@NotNull Map<String, P3HashEntry> hashKeys, @Nullable List<String> sourceVars) {
			return new ParsedValue("hash", null, null, hashKeys, sourceVars, null, null, null);
		}

		/** Вызов метода (ленивый резолв типа) */
		static ParsedValue methodCall(@NotNull String methodName, @Nullable String targetClassName) {
			return new ParsedValue(P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER, null, null, null, null, methodName, targetClassName, null);
		}

		static ParsedValue objectMethodCall(@NotNull String methodName, @NotNull String receiverVarKey) {
			return new ParsedValue(P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER, null, null, null, null, methodName, null, receiverVarKey);
		}

		/** Неизвестный тип */
		static ParsedValue unknown() {
			return new ParsedValue(P3VariableFileIndex.UNKNOWN_TYPE);
		}
	}

	private static final class ReadChainHeadInfo {
		final @Nullable String prefix;
		final @NotNull String varName;
		final int afterVarPos;
		final int chainLimit;
		final int terminatorLimit;

		ReadChainHeadInfo(
				@Nullable String prefix,
				@NotNull String varName,
				int afterVarPos,
				int chainLimit,
				int terminatorLimit
		) {
			this.prefix = prefix;
			this.varName = varName;
			this.afterVarPos = afterVarPos;
			this.chainLimit = chainLimit;
			this.terminatorLimit = terminatorLimit;
		}
	}

	private static final class DotChainSegmentInfo {
		final @NotNull String keyName;
		final int keyOffset;
		final int keyEndOffset;
		final int nextPos;
		final @NotNull P3SegmentAccessKind accessKind;

		DotChainSegmentInfo(
				@NotNull String keyName,
				int keyOffset,
				int keyEndOffset,
				int nextPos,
				@NotNull P3SegmentAccessKind accessKind
		) {
			this.keyName = keyName;
			this.keyOffset = keyOffset;
			this.keyEndOffset = keyEndOffset;
			this.nextPos = nextPos;
			this.accessKind = accessKind;
		}
	}

	static @NotNull P3ResolvedValue parseResolvedValueContent(
			@NotNull String text,
			int openBracketPos,
			int textLen
	) {
		return toResolvedValue(parseValueContent(text, openBracketPos, textLen));
	}

	static @NotNull P3ResolvedValue toResolvedValue(@NotNull ParsedValue pv) {
		return P3ResolvedValue.of(
				pv.className,
				pv.columns,
				pv.columnShape,
				pv.sourceVarKey,
				pv.hashKeys,
				pv.hashSourceVars,
				pv.methodName,
				pv.targetClassName,
				pv.receiverVarKey
		);
	}

	// === Главная функция парсинга ===

	public static final class ParseResult {
		public final @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables;
		public final @NotNull List<P3ParserOperation> operations;

		public ParseResult(
				@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
				@NotNull List<P3ParserOperation> operations
		) {
			this.variables = variables;
			this.operations = operations;
		}
	}

	interface ScopedVariableRecordLookup {
		@Nullable List<P3VariableFileIndex.VariableRecord> recordsFor(
				@NotNull String varKey,
				@Nullable String ownerClass,
				@Nullable String ownerMethod
		);
	}

	/**
	 * Парсит все присваивания переменных из текста файла.
	 * Один проход по тексту — без regex.
	 *
	 * @return Map: indexKey → List<VariableRecord>
	 */
	public static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parse(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		return parseWithOperations(text, classBoundaries, methodBoundaries).variables;
	}

	public static @NotNull ParseResult parseWithOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		return parseWithOperations(
				text,
				classBoundaries,
				methodBoundaries,
				ru.artlebedev.parser3.utils.Parser3ClassUtils.buildCommentOffsetIndex(text));
	}

	static @NotNull ParseResult parseWithOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets
	) {
		ConditionalBranchIndex conditionalBranchIndex =
				ConditionalBranchIndex.create(text, commentOffsets);
		long operationsStart = P3CompletionPerfLog.now();
		List<P3ParserOperation> operations = parseOperations(
				text,
				classBoundaries,
				methodBoundaries,
				commentOffsets,
				false,
				conditionalBranchIndex);
		P3CompletionPerfLog.recordStage("P3VariableParser", "stage=parseOperations",
				P3CompletionPerfLog.now() - operationsStart);
		long legacyStart = P3CompletionPerfLog.now();
		Set<Integer> iteratorBindingParameterOffsets =
				iteratorBindingParameterOffsets(operations);
		Map<String, List<P3VariableFileIndex.VariableRecord>> compatibilityVariables =
				parseLegacyVariables(
						text,
						classBoundaries,
						methodBoundaries,
						commentOffsets,
						iteratorBindingParameterOffsets,
						conditionalBranchIndex
				);
		P3CompletionPerfLog.recordStage("P3VariableParser", "stage=parseLegacyVariables",
				P3CompletionPerfLog.now() - legacyStart);
		long mergeStart = P3CompletionPerfLog.now();
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables = buildVariableInfosFromOperations(
				operations,
				compatibilityVariables,
				text,
				classBoundaries,
				methodBoundaries);
		P3CompletionPerfLog.recordStage("P3VariableParser", "stage=mergeOperations",
				P3CompletionPerfLog.now() - mergeStart);
		return new ParseResult(variables, operations);
	}

	private static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parseLegacyVariables(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets,
			@NotNull Set<Integer> iteratorBindingParameterOffsets,
			@NotNull ConditionalBranchIndex conditionalBranchIndex
	) {
		Map<String, List<P3VariableFileIndex.VariableRecord>> result = new HashMap<>();
		int len = text.length();

		for (int i = 0; i < len; i++) {
			if ((i & 255) == 0) ProgressManager.checkCanceled();
			char ch = text.charAt(i);

			// Пропускаем комментарии: # в колонке 0
			if (ch == '#' && isColumnZero(text, i)) {
				// Пропускаем до конца строки
				while (i < len && text.charAt(i) != '\n') {
					if ((i & 255) == 0) ProgressManager.checkCanceled();
					i++;
				}
				continue;
			}

			// Пропускаем ^rem{...} / ^rem[...] / ^rem(...)
			if (ch == '^' && i + 3 < len && text.charAt(i + 1) == 'r' && text.charAt(i + 2) == 'e' && text.charAt(i + 3) == 'm') {
				int afterRem = i + 4;
				if (afterRem < len) {
					char remBracket = text.charAt(afterRem);
					if (remBracket == '{' || remBracket == '[' || remBracket == '(') {
						int end = findMatchingBracket(text, afterRem, len, remBracket);
						if (end != -1) {
							i = end; // перепрыгиваем на закрывающую скобку
							continue;
						}
					}
				}
			}

			// === ^varName.add[...] — мерж ключей хеша ===
			// Документация: ^hash.add[хеш-выражение] — добавляет все ключи из хеш-выражения
			if (ch == '^' && i + 1 < len && Parser3IdentifierUtils.isIdentifierStart(text.charAt(i + 1))) {
				int caretPos = i;
				int cp = i + 1;

				if (matchesCaretWord(text, cp, len, "return")) {
					int returnValuePos = skipWhitespace(text, cp + "return".length());
					if (returnValuePos < len) {
						char returnBracket = text.charAt(returnValuePos);
						if (returnBracket == '[' || returnBracket == '(' || returnBracket == '{') {
							ParsedValue returnValue = parseValueContent(text, returnValuePos, len);
							P3VariableFileIndex.VariableRecord returnInfo = makeInfoFromParsedValue(
									caretPos, null, "result", returnValue, classBoundaries, methodBoundaries,
									text, conditionalBranchIndex);
							result.computeIfAbsent("result", k -> new ArrayList<>()).add(returnInfo);
						}
					}
					continue;
				}

				// Пропускаем prefix: self. или MAIN:
				String caretPrefix = null;
				if (cp + 5 <= len && text.substring(cp, cp + 5).equals("self.")) {
					caretPrefix = "self.";
					cp += 5;
				} else if (cp + 5 <= len && text.substring(cp, cp + 5).equals("MAIN:")) {
					caretPrefix = "MAIN:";
					cp += 5;
				}

				// Парсим имя переменной
				int vnStart = cp;
				if (cp < len && Parser3IdentifierUtils.isIdentifierStart(text.charAt(cp))) {
					cp++;
					while (cp < len && isIdentChar(text.charAt(cp))) cp++;
					String caretVarName = text.substring(vnStart, cp);

					// Ожидаем мутирующий метод хеша или массива.
					if (cp < len && text.charAt(cp) == '.') {
						int methodStart = cp + 1;
						int methodEnd = methodStart;
						while (methodEnd < len && isIdentChar(text.charAt(methodEnd))) methodEnd++;
						String mutatingMethod = methodEnd > methodStart ? text.substring(methodStart, methodEnd) : "";
						while (methodEnd < len && Character.isWhitespace(text.charAt(methodEnd))) methodEnd++;
						if ((isRootHashMutatingMethod(mutatingMethod) || isArrayMutatingMethod(mutatingMethod))
								&& methodEnd < len
								&& (text.charAt(methodEnd) == '[' || text.charAt(methodEnd) == '(')) {
							String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
							ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
									ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
							String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
							boolean isLocal = P3VariableFileIndex.computeIsLocal(caretPrefix, caretVarName, ownerClass, ownerMethodBoundary, text, classBoundaries);
							String indexKey = P3VariableFileIndex.buildIndexKey(caretPrefix, caretVarName);
							P3ResolvedValue receiverValue = resolvePreviousLocalValue(
									indexKey, result, ownerClass, ownerMethod, caretPos, new HashSet<>());
							boolean knownArrayReceiver = receiverValue != null && "array".equals(receiverValue.className);
							boolean isArrayValueMutation = isArrayValueMutatingMethod(mutatingMethod)
									|| (knownArrayReceiver && isArrayMergeMutatingMethod(mutatingMethod));
							boolean isHashMutation = isRootHashMutatingMethod(mutatingMethod)
									&& (!knownArrayReceiver || !isArrayMergeMutatingMethod(mutatingMethod))
									&& !isArrayValueMutatingMethod(mutatingMethod);
							if (isArrayValueMutation || isHashMutation) {
								int addBracketPos = isArrayValueMutation
										? findArrayValueMutationBracket(text, methodEnd, len, mutatingMethod)
										: methodEnd;
								if (addBracketPos < 0 || addBracketPos >= len) {
									// Метод может быть sort/select/foreach-подобным ниже, поэтому не выходим из разбора строки.
								} else {

									// Парсим содержимое [...] — определяем хеш-выражение
									ParsedValue addPv = parseValueContentWithPreviousLocalSources(
											text, addBracketPos, len, result, ownerClass, ownerMethod, caretPos);

									// Собираем sourceVars и/или hashKeys из содержимого
									List<String> sourceVars = new ArrayList<>();
									Map<String, P3HashEntry> addedKeys = null;

									if (isArrayValueMutation) {
										if (isArrayMergeMutatingMethod(mutatingMethod)) {
											addPv = resolveArrayMergeSourceValue(
													addPv, result, ownerClass, ownerMethod, caretPos);
										}
										if ("set".equals(mutatingMethod)) {
											addedKeys = extractArraySetMutationKeys(text, methodEnd, len, addPv, caretPos);
										} else {
											addedKeys = isArrayMergeMutatingMethod(mutatingMethod)
													? extractArrayMergeMutationKeys(addPv, caretPos)
													: extractArrayValueMutationKeys(addPv, caretPos);
										}
									} else if ("rename".equals(mutatingMethod)) {
										addedKeys = extractHashRenameMutationKeys(text, addBracketPos, len);
									} else if ("sub".equals(mutatingMethod)) {
										addedKeys = extractHashDeleteMutationKeys(text, addBracketPos, len);
										if (addedKeys == null && addPv.hashKeys != null && !addPv.hashKeys.isEmpty()) {
											addedKeys = deletedHashEntriesForKeys(addPv.hashKeys);
										}
										if (addedKeys == null && addPv.sourceVarKey != null && !addPv.sourceVarKey.isEmpty()) {
											sourceVars.add(buildHashOperationSource("sub_mutation", caretVarName, addPv.sourceVarKey));
										}
									} else if ("delete".equals(mutatingMethod) || "remove".equals(mutatingMethod)) {
										addedKeys = extractSingleDeleteMutationKey(text, addBracketPos, len);
									} else if ("set".equals(mutatingMethod)) {
										addedKeys = extractSingleSetMutationKey(text, addBracketPos, len);
									} else {
										// Если содержимое = хеш-литерал с ключами
										if (addPv.hashKeys != null && !addPv.hashKeys.isEmpty()) {
											addedKeys = addPv.hashKeys;
										}
										if (addPv.hashSourceVars != null) {
											sourceVars.addAll(addPv.hashSourceVars);
										}
										// Если содержимое = $varName — добавляем как sourceVar
										if (addPv.sourceVarKey != null && !addPv.sourceVarKey.isEmpty()) {
											sourceVars.add(addPv.sourceVarKey);
										}
									}

									if (!sourceVars.isEmpty() || (addedKeys != null && !addedKeys.isEmpty())) {
										P3VariableFileIndex.VariableRecord addInfo = new P3VariableFileIndex.VariableRecord(
												caretPos, isArrayValueMutation ? "array" : "hash", ownerClass, ownerMethod,
												null, null, caretPrefix, isLocal,
												null, null,
												addedKeys != null ? addedKeys : new LinkedHashMap<>(),
												sourceVars.isEmpty() ? null : sourceVars, true);

										if (DEBUG) System.out.println("[P3VarParser] ^" + indexKey + "." + mutatingMethod + " → hash"
												+ (addedKeys != null ? " addedKeys=" + addedKeys.keySet() : "")
												+ (!sourceVars.isEmpty() ? " sourceVars=" + sourceVars : ""));

										result.computeIfAbsent(indexKey, k -> new ArrayList<>()).add(addInfo);
									}
								}
							}
						}
						// Не меняем i — пусть продолжит парсить дальше
					}

					// === ^varName.foreach[key;value]{...} / ^varName.for[key;value]{...} ===
					// Документация: https://www.parser.ru/docs/lang/arrayforeach.htm
					// key = имя переменной ключа (UNKNOWN), value = переменная со значением
					// value получает тип = мерж всех значений hashKeys источника
					if (cp < len && text.charAt(cp) == '.') {
						String methodAfterDot = null;
						int dotPos = cp;
						int mp = cp + 1;
						// Парсим имя метода
						int mStart = mp;
						while (mp < len && isIdentChar(text.charAt(mp))) mp++;
						if (mp > mStart) {
							methodAfterDot = text.substring(mStart, mp);
						}
						// === Общий случай: ^varName.f1.f2...method[...] ===
						// Если цепочка точек >= 2 — все элементы кроме последнего (метода) это поля хеша.
						// ^hash.meets.foreach[;v] → поле "meets" у "hash"
						// ^hash.meets.pos[5]      → поле "meets" у "hash"
						if (mp < len && text.charAt(mp) == '.') {
							// Уже распарсили первый элемент (methodAfterDot), парсим остальные
							List<String> chain = new ArrayList<>();
							List<Integer> chainOffsets = new ArrayList<>();
							if (methodAfterDot != null) {
								chain.add(methodAfterDot);
								chainOffsets.add(mStart);
							}
							int chainCp = mp;
							while (chainCp < len && text.charAt(chainCp) == '.') {
								chainCp++; // после .
								int segStart = chainCp;
								while (chainCp < len && isIdentChar(text.charAt(chainCp))) chainCp++;
								if (chainCp == segStart) break;
								chain.add(text.substring(segStart, chainCp));
								chainOffsets.add(segStart);
							}
							// После цепочки ожидаем скобку — только тогда последний элемент является методом
							while (chainCp < len && Character.isWhitespace(text.charAt(chainCp))) chainCp++;
							if (chain.size() >= 2 && chainCp < len
									&& (text.charAt(chainCp) == '[' || text.charAt(chainCp) == '('
									|| text.charAt(chainCp) == '{')) {
								// chain.get(last) — метод, chain.get(0..last-1) — поля
								int lastIdx = chain.size() - 1;
								String lastMethod = chain.get(lastIdx);
								if (isReceiverOnlyValueMethod(lastMethod)) {
									continue;
								}
								if (isArrayMutatingMethod(lastMethod)
										&& chainCp < len
										&& (text.charAt(chainCp) == '[' || text.charAt(chainCp) == '(')) {
									int addBracketPos = findArrayValueMutationBracket(text, chainCp, len, lastMethod);
									if (addBracketPos >= 0 && addBracketPos < len) {
										String mutationIndexKey = P3VariableFileIndex.buildIndexKey(caretPrefix, caretVarName);
										String mutationOwnerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
										ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary mutationOwnerMethodBoundary =
												ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
										String mutationOwnerMethod = mutationOwnerMethodBoundary != null ? mutationOwnerMethodBoundary.name : null;
										boolean mutationIsLocal = P3VariableFileIndex.computeIsLocal(caretPrefix, caretVarName, mutationOwnerClass, mutationOwnerMethodBoundary, text, classBoundaries);
										ParsedValue addPv = parseValueContentWithPreviousLocalSources(
												text, addBracketPos, len, result, mutationOwnerClass, mutationOwnerMethod, caretPos);
										if (isArrayMergeMutatingMethod(lastMethod)) {
											addPv = resolveArrayMergeSourceValue(
													addPv, result, mutationOwnerClass, mutationOwnerMethod, caretPos);
										}
										Map<String, P3HashEntry> leafKeys = "set".equals(lastMethod)
												? extractArraySetMutationKeys(text, chainCp, len, addPv, caretPos)
												: (isArrayMergeMutatingMethod(lastMethod)
												? extractArrayMergeMutationKeys(addPv, caretPos)
												: extractArrayValueMutationKeys(addPv, caretPos));
										Map<String, P3HashEntry> mutationKeys = leafKeys != null
												? wrapNestedMutationKeys(chain, chainOffsets, lastIdx, leafKeys, "array")
												: null;
										if (mutationKeys != null && !mutationKeys.isEmpty()) {
											P3VariableFileIndex.VariableRecord mutationInfo = new P3VariableFileIndex.VariableRecord(
													caretPos, "hash", mutationOwnerClass, mutationOwnerMethod,
													null, null, caretPrefix, mutationIsLocal,
													null, null, mutationKeys, null, true);

											if (DEBUG) System.out.println("[P3VarParser] ^" + mutationIndexKey
													+ ".nestedArrayMutation=" + chain + " → hash keys=" + mutationKeys.keySet());

											result.computeIfAbsent(mutationIndexKey, k -> new ArrayList<>()).add(mutationInfo);
										}
									}
									continue;
								}
								if (isHashMutatingMethod(lastMethod) && chainCp < len && text.charAt(chainCp) == '[') {
									Map<String, P3HashEntry> mutationKeys = extractNestedHashMutationKeys(
											text, chainCp, len, lastMethod, chain, chainOffsets);
									if (mutationKeys != null && !mutationKeys.isEmpty()) {
										String mutationIndexKey = P3VariableFileIndex.buildIndexKey(caretPrefix, caretVarName);
										String mutationOwnerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
										ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary mutationOwnerMethodBoundary =
												ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
										String mutationOwnerMethod = mutationOwnerMethodBoundary != null ? mutationOwnerMethodBoundary.name : null;
										boolean mutationIsLocal = P3VariableFileIndex.computeIsLocal(caretPrefix, caretVarName, mutationOwnerClass, mutationOwnerMethodBoundary, text, classBoundaries);

										P3VariableFileIndex.VariableRecord mutationInfo = new P3VariableFileIndex.VariableRecord(
												caretPos, "hash", mutationOwnerClass, mutationOwnerMethod,
												null, null, caretPrefix, mutationIsLocal,
												null, null, mutationKeys, null, true);

										if (DEBUG) System.out.println("[P3VarParser] ^" + mutationIndexKey
												+ ".nestedMutation=" + chain + " → hash keys=" + mutationKeys.keySet());

										result.computeIfAbsent(mutationIndexKey, k -> new ArrayList<>()).add(mutationInfo);
									}
									continue;
								}
								boolean iteratorMethodWithParams = hasIteratorMethodParameters(text, chainCp, len, lastMethod);
								// Если метод foreach/for с параметрами — у поля будут ключи через foreach_field,
								// ставим wildcard * чтобы hasNestedKeys() вернул true → точка добавится.
								boolean isForeachMethod = iteratorMethodWithParams
										&& ("foreach".equals(lastMethod) || "for".equals(lastMethod));
								if (!iteratorMethodWithParams && isDotChainObjectMethodRead(chain)) {
									registerSyntheticReadChain(
											result,
											chain.subList(0, lastIdx),
											chainOffsets.subList(0, lastIdx),
											caretPrefix,
											caretVarName,
											caretPos,
											classBoundaries,
											methodBoundaries,
											text);
									continue;
								}
								Map<String, P3HashEntry> leafNestedKeys = null;
								if (isForeachMethod) {
									leafNestedKeys = new java.util.LinkedHashMap<>();
									leafNestedKeys.put("*", P3HashEntry.syntheticReadChain(
											P3VariableFileIndex.UNKNOWN_TYPE, null, null, chainOffsets.get(lastIdx)));
								}
								// Строим вложенную структуру снизу вверх (как для $var.f1.f2[...])
								P3HashEntry leafInfo = P3HashEntry.syntheticReadChain(
										P3VariableFileIndex.UNKNOWN_TYPE, null, leafNestedKeys, chainOffsets.get(lastIdx - 1));
								for (int ci = lastIdx - 1; ci >= 1; ci--) {
									Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
									wrapper.put(chain.get(ci), leafInfo);
									leafInfo = P3HashEntry.syntheticReadChain(
											"hash", null, wrapper, chainOffsets.get(ci - 1));
								}
								Map<String, P3HashEntry> addedKeys = new LinkedHashMap<>();
								addedKeys.put(chain.get(0), leafInfo);

								String chainIndexKey = P3VariableFileIndex.buildIndexKey(caretPrefix, caretVarName);
								String chainOwnerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
								ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary chainOwnerMethodBoundary =
										ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
								String chainOwnerMethod = chainOwnerMethodBoundary != null ? chainOwnerMethodBoundary.name : null;
								boolean chainIsLocal = P3VariableFileIndex.computeIsLocal(caretPrefix, caretVarName, chainOwnerClass, chainOwnerMethodBoundary, text, classBoundaries);

								P3VariableFileIndex.VariableRecord chainInfo = new P3VariableFileIndex.VariableRecord(
										caretPos, "hash", chainOwnerClass, chainOwnerMethod,
										null, null, caretPrefix, chainIsLocal,
										null, null, addedKeys, null, true);

								if (DEBUG) System.out.println("[P3VarParser] ^" + chainIndexKey + ".chain=" + chain
										+ " → hash addedKeys=" + addedKeys.keySet());

								result.computeIfAbsent(chainIndexKey, k -> new ArrayList<>()).add(chainInfo);

								// === Итераторный метод в конце цепочки: ^hash.meets.foreach[;v] ===
								// chain.last == "foreach" → v получает sourceVarKey="foreach_field:hash:meets"
								String lastInChain = chain.get(lastIdx);
								if (hasIteratorMethodParameters(text, chainCp, len, lastInChain)) {
									int fParamOpen = chainCp;
									int fParamClose = findMatchingBracket(text, fParamOpen, len, '[');
									if (fParamClose > fParamOpen) {
										// Поле = chain[0..lastIdx-1], соединяем через .
										StringBuilder fieldPath = new StringBuilder();
										for (int fi = 0; fi < lastIdx; fi++) {
											if (fi > 0) fieldPath.append('.');
											fieldPath.append(chain.get(fi));
										}
										String fSourceVarKey = "foreach_field:" + chainIndexKey + ":" + fieldPath;
										registerIteratorParams(result, text, classBoundaries, methodBoundaries,
												fParamOpen, fParamClose, caretPos, fSourceVarKey,
												"^" + chainIndexKey + "." + fieldPath + "." + lastInChain,
												iteratorBindingParameterOffsets);
									}
								}
							}
						}

						if (hasIteratorMethodParameters(text, mp, len, methodAfterDot)) {
							// Парсим [key;value]
							int paramOpen = mp;
							int paramClose = findMatchingBracket(text, paramOpen, len, '[');
							if (paramClose > paramOpen) {
								String sourceIndexKey = P3VariableFileIndex.buildIndexKey(caretPrefix, caretVarName);
								registerIteratorParams(result, text, classBoundaries, methodBoundaries,
										paramOpen, paramClose, caretPos, "foreach:" + sourceIndexKey,
										"^" + sourceIndexKey + "." + methodAfterDot,
										iteratorBindingParameterOffsets);
							}
						}
					}
				}
			}

			// Ищем $ — начало переменной
			if (ch != '$') continue;

			// Проверяем экранирование: ^$
			if (ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, i)) continue;

			int dollarPos = i;

			// Проверяем комментарий (^rem и #-comment)
			if (commentOffsets.contains(dollarPos)) continue;

			ReadChainHeadInfo readChainHead = parseReadChainHead(text, dollarPos, len);
			if (readChainHead == null) continue;

			int pos = readChainHead.afterVarPos;
			String prefix = readChainHead.prefix;
			String varName = readChainHead.varName;
			int chainLimit = readChainHead.chainLimit;
			int terminatorLimit = readChainHead.terminatorLimit;

			// === Пропускаем пробелы ===
			while (pos < chainLimit && Character.isWhitespace(text.charAt(pos))) pos++;

			// === Проверяем цепочку точек: $data.key1.key2[...] — добавление ключей в хеш ===
			if (pos < chainLimit && text.charAt(pos) == '.') {
				// Парсим цепочку: .key1.key2...keyN[...]
				List<String> dotChain = new ArrayList<>();
				List<Integer> dotChainOffsets = new ArrayList<>(); // позиции ключей в тексте
				int chainPos = pos;
				while (chainPos < chainLimit && text.charAt(chainPos) == '.') {
					chainPos++; // после .
					DotChainSegmentInfo segmentInfo = parseDotChainSegment(text, chainPos, chainLimit, len);
					if (segmentInfo == null) break;
					chainPos = segmentInfo.nextPos;
					dotChain.add(segmentInfo.keyName);
					dotChainOffsets.add(segmentInfo.keyOffset);
				}
				// После цепочки ожидаем скобку [...]
				if (!dotChain.isEmpty()) {
					// Проверяем стоп-символ ДО пропуска пробелов — именно здесь заканчивается переменная.
					// Точка тоже не является стоп-символом — цепочка продолжается.
					boolean hasStopChar = chainPos >= chainLimit
							|| (!isIdentChar(text.charAt(chainPos)) && text.charAt(chainPos) != '.');
					int lookaheadPos = chainPos;
					// Пробельный lookahead нужен только для проверки терминатора/скобки.
					// Основной курсор сканирования ниже не сдвигаем, иначе можно перепрыгнуть
					// через следующий $ на новой строке и вообще не распарсить следующую переменную.
					while (lookaheadPos < chainLimit && Character.isWhitespace(text.charAt(lookaheadPos))) lookaheadPos++;
					if (lookaheadPos < chainLimit && (text.charAt(lookaheadPos) == '[' || text.charAt(lookaheadPos) == '(' || text.charAt(lookaheadPos) == '{')) {
						if (isDotChainObjectMethodRead(dotChain)) {
							List<String> sourceChain = dotChain.subList(0, dotChain.size() - 1);
							registerSyntheticReadChain(
									result, sourceChain, dotChainOffsets,
									prefix, varName, dollarPos, classBoundaries, methodBoundaries, text);
							i = chainPos;
							continue;
						}

						// Парсим содержимое скобок — определяем тип значения
						ParsedValue valuePv = parseValueContent(text, lookaheadPos, len);

						String indexKey = P3VariableFileIndex.buildIndexKey(prefix, varName);
						String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(dollarPos, classBoundaries);
						ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
								ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(dollarPos, methodBoundaries);
						String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
						boolean isLocal = P3VariableFileIndex.computeIsLocal(prefix, varName, ownerClass, ownerMethodBoundary, text, classBoundaries);

						// Строим вложенную структуру hashKeys снизу вверх
						// $data.key1.key2.key3[$.inner[]] → data → {key1 → hash{key2 → hash{key3 → hash{inner}}}}
						int lastIdx = dotChain.size() - 1;
						P3HashEntry leafInfo = parsedValueToHashEntry(valuePv, dotChainOffsets.get(lastIdx), ownerClass, dollarPos);
						leafInfo = enrichHashEntryFromPreviousLocalSource(
								leafInfo, valuePv, result, ownerClass, ownerMethod, dollarPos);
						for (int ci = lastIdx; ci >= 1; ci--) {
							Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
							wrapper.put(dotChain.get(ci), leafInfo);
							leafInfo = new P3HashEntry("hash", null, wrapper, dotChainOffsets.get(ci - 1));
						}

						// Добавляем первый ключ цепочки к переменной
						String firstKey = dotChain.get(0);
						Map<String, P3HashEntry> addedKeys = new LinkedHashMap<>();
						addedKeys.put(firstKey, leafInfo);

						P3VariableFileIndex.VariableRecord addInfo = new P3VariableFileIndex.VariableRecord(
								dollarPos, "hash", ownerClass, ownerMethod,
								null, null, prefix, isLocal,
								null, null, addedKeys, null, true);

						if (DEBUG) System.out.println("[P3VarParser] " + indexKey + ".chain=" + dotChain
								+ " → hash addedKeys=" + addedKeys.keySet());

						result.computeIfAbsent(indexKey, k -> new ArrayList<>()).add(addInfo);
						propagateSyntheticReadChainToIteratorSource(
								result,
								indexKey,
								dotChain,
								dotChainOffsets,
								dollarPos,
								ownerClass,
								ownerMethod,
								classBoundaries,
								methodBoundaries,
								text);
						i = chainPos; // перемещаем указатель только до конца сегмента, не через lookahead
						continue;
					}
					if (hasStopChar && Parser3VariableTailUtils.hasCompletedReadChainTerminator(text, chainPos, terminatorLimit, dotChain.size())) {
						registerSyntheticReadChain(
								result, dotChain, dotChainOffsets,
								prefix, varName, dollarPos, classBoundaries, methodBoundaries, text);
					}
					i = chainPos;
					continue;
				}
			}

			// === Ожидаем скобку: [ ( { ===
			if (pos >= len) continue;
			char bracket = text.charAt(pos);
			if (bracket != '[' && bracket != '(' && bracket != '{') continue;

			int bracketPos = pos;

			// Нашли присваивание: $prefix?varName[...]
			int offset = dollarPos;

			// === ЕДИНАЯ ФУНКЦИЯ парсинга содержимого скобок ===
			ParsedValue pv = parseValueContent(text, bracketPos, len);

			// Создаём VariableRecord из ParsedValue
			P3VariableFileIndex.VariableRecord info = makeInfoFromParsedValue(
					offset, prefix, varName, pv, classBoundaries, methodBoundaries,
					text, conditionalBranchIndex);

			String indexKey = P3VariableFileIndex.buildIndexKey(prefix, varName);

			if (DEBUG) System.out.println("[P3VarParser] " + indexKey + " → " + info.className
					+ (info.methodName != null ? " method=" + info.methodName : "")
					+ (info.targetClassName != null ? " target=" + info.targetClassName : "")
					+ (info.columns != null ? " columns=" + info.columns : "")
					+ (info.sourceVarKey != null ? " source=" + info.sourceVarKey : "")
					+ (info.hashKeys != null ? " hashKeys=" + info.hashKeys.keySet() : ""));

			result.computeIfAbsent(indexKey, k -> new ArrayList<>()).add(info);

			// Не сдвигаем i — следующая итерация начнётся с i+1
		}

		return result;
	}

	public static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> buildVariableInfosFromOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> compatibilityVariables,
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		Map<String, List<P3VariableFileIndex.VariableRecord>> result = new HashMap<>();
		Set<VariableInfoKey> usedCompatibilityInfos = new HashSet<>();
		Map<Integer, List<CompatibilityInfo>> compatibilityByOffset =
				indexCompatibilityInfosByOffset(compatibilityVariables);

		for (int operationIndex = 0; operationIndex < operations.size(); operationIndex++) {
			if ((operationIndex & 127) == 0) ProgressManager.checkCanceled();
			P3ParserOperation operation = operations.get(operationIndex);
			if (operation.lookupMode != P3LookupMode.WRITE) {
				P3VariableFileIndex.VariableRecord readRootInfo = rootReadOperationToVariableRecord(
						operation,
						text,
						classBoundaries,
						methodBoundaries);
				if (readRootInfo != null) {
					result.computeIfAbsent(operation.root, k -> new ArrayList<>()).add(readRootInfo);
				}
				continue;
			}
			CompatibilityInfo compatibilityInfo = findCompatibilityInfoForOperation(
					operation,
					compatibilityByOffset.get(operation.startOffset)
			);
			if (compatibilityInfo == null && isHashLiteralKeyOperation(text, operation)) {
				continue;
			}
			P3VariableFileIndex.VariableRecord info = operationToVariableRecord(
					operation,
					compatibilityInfo != null ? compatibilityInfo.info : null,
					text,
					classBoundaries,
					methodBoundaries);
			if (info == null) {
				continue;
			}
			String varKey = compatibilityInfo != null ? compatibilityInfo.varKey : operation.root;
			if (compatibilityInfo != null) {
				usedCompatibilityInfos.add(new VariableInfoKey(compatibilityInfo.varKey, compatibilityInfo.info.offset));
			}
			result.computeIfAbsent(varKey, k -> new ArrayList<>()).add(info);
		}

		int compatibilityEntryIndex = 0;
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : compatibilityVariables.entrySet()) {
			if ((compatibilityEntryIndex++ & 127) == 0) ProgressManager.checkCanceled();
			List<P3VariableFileIndex.VariableRecord> entryInfos = entry.getValue();
			for (int infoIndex = 0; infoIndex < entryInfos.size(); infoIndex++) {
				if ((infoIndex & 127) == 0) ProgressManager.checkCanceled();
				P3VariableFileIndex.VariableRecord info = entryInfos.get(infoIndex);
				VariableInfoKey key = new VariableInfoKey(entry.getKey(), info.offset);
				if (usedCompatibilityInfos.contains(key)) {
					continue;
				}
				result.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(info);
			}
		}

		for (List<P3VariableFileIndex.VariableRecord> infos : result.values()) {
			infos.sort(java.util.Comparator.comparingInt(info -> info.offset));
		}
		markImplicitBindingRecordsLocal(
				result,
				P3ImplicitBindingSemantics.scopeIndex(operations));
		return result;
	}

	private static void markImplicitBindingRecordsLocal(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@NotNull P3ImplicitBindingSemantics.ScopeIndex scopeIndex
	) {
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry
				: variables.entrySet()) {
			List<P3VariableFileIndex.VariableRecord> records = entry.getValue();
			for (int index = 0; index < records.size(); index++) {
				P3VariableFileIndex.VariableRecord record = records.get(index);
				P3IteratorBindingOperation binding = scopeIndex.find(
						record.ownerClass,
						record.ownerMethod,
						entry.getKey(),
						record.offset);
				if (binding != null
						&& P3ImplicitBindingSemantics.isBindingMethodLocal(binding)) {
					records.set(index, record.withLocal(true));
				}
			}
		}
	}

	private static @NotNull Map<Integer, List<CompatibilityInfo>> indexCompatibilityInfosByOffset(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables
	) {
		Map<Integer, List<CompatibilityInfo>> result = new HashMap<>();
		int entryIndex = 0;
		for (Map.Entry<String, List<P3VariableFileIndex.VariableRecord>> entry : variables.entrySet()) {
			if ((entryIndex++ & 127) == 0) ProgressManager.checkCanceled();
			List<P3VariableFileIndex.VariableRecord> entryInfos = entry.getValue();
			for (int infoIndex = 0; infoIndex < entryInfos.size(); infoIndex++) {
				if ((infoIndex & 127) == 0) ProgressManager.checkCanceled();
				P3VariableFileIndex.VariableRecord info = entryInfos.get(infoIndex);
				result.computeIfAbsent(info.offset, ignored -> new ArrayList<>())
						.add(new CompatibilityInfo(entry.getKey(), info));
			}
		}
		return result;
	}

	private static @Nullable P3VariableFileIndex.VariableRecord rootReadOperationToVariableRecord(
			@NotNull P3ParserOperation operation,
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		if (!(operation instanceof P3AccessOperation) || operation.segments.size() != 1) {
			return null;
		}
		VariableRootParts rootParts = splitVariableRoot(operation.root);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(operation.startOffset, methodBoundaries);
		if (ownerMethodBoundary != null && ownerMethodBoundary.parameterNames.contains(rootParts.varName)) {
			return null;
		}
		boolean isLocal = P3VariableFileIndex.computeIsLocal(
				rootParts.prefix,
				rootParts.varName,
				operation.ownerClass,
				ownerMethodBoundary,
				text,
				classBoundaries);
		return new P3VariableFileIndex.VariableRecord(
				operation.startOffset,
				P3VariableFileIndex.UNKNOWN_TYPE,
				operation.ownerClass,
				operation.ownerMethod,
				null,
				null,
				rootParts.prefix,
				isLocal,
				null,
				null,
				null,
				null,
				true);
	}

	private static boolean isHashLiteralKeyOperation(
			@NotNull String text,
			@NotNull P3ParserOperation operation
	) {
		return operation instanceof P3AssignmentOperation
				&& operation.segments.size() > 1
				&& operation.startOffset + 1 < text.length()
				&& text.charAt(operation.startOffset) == '$'
				&& text.charAt(operation.startOffset + 1) == '.';
	}

	private static @Nullable P3VariableFileIndex.VariableRecord operationToVariableRecord(
			@NotNull P3ParserOperation operation,
			@Nullable P3VariableFileIndex.VariableRecord compatibilityInfo,
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		if (compatibilityInfo != null && shouldKeepCompatibilityInfo(operation, compatibilityInfo)) {
			return enrichClassObjectAliasInfo(
					operation,
					enrichCompatibilityInfoFromOperation(operation, compatibilityInfo)
			);
		}
		VariableRootParts rootParts = splitVariableRoot(operation.root);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(operation.startOffset, methodBoundaries);
		boolean isLocal = P3VariableFileIndex.computeIsLocal(
				rootParts.prefix,
				rootParts.varName,
				operation.ownerClass,
				ownerMethodBoundary,
				text,
				classBoundaries);
		boolean isAdditive = operation.segments.size() > 1;
		boolean isConditional = operation.segments.size() == 1
				&& operation.effect == P3OperationEffect.MUTATE_CURRENT_VALUE;
		if (operation.valueShape != null) {
			return new P3VariableFileIndex.VariableRecord(
					operation.startOffset,
					operation.valueShape.className,
					operation.ownerClass,
					operation.ownerMethod,
					null,
					null,
					rootParts.prefix,
					isLocal,
					operation.valueShape.columns,
					operation.valueShape.columnShape,
					sourceVarKeyFromOperation(operation),
					null,
					null,
					isAdditive,
					isConditional,
					null);
		}
		if (compatibilityInfo != null) {
			return compatibilityInfo;
		}
		if (operation instanceof P3AliasOperation aliasOperation) {
			String classObjectName = classObjectAliasClassName(aliasOperation.sourceExpression);
			return new P3VariableFileIndex.VariableRecord(
					operation.startOffset,
					classObjectName != null ? classObjectName : P3VariableFileIndex.UNKNOWN_TYPE,
					operation.ownerClass,
					operation.ownerMethod,
					null,
					null,
					rootParts.prefix,
					isLocal,
					null,
					null,
					sourceExpressionToVarKey(aliasOperation.sourceExpression),
					null,
					null,
					isAdditive,
					isConditional,
					null);
		}
		if (operation instanceof P3CopyOperation copyOperation) {
			return new P3VariableFileIndex.VariableRecord(
					operation.startOffset,
					P3VariableFileIndex.UNKNOWN_TYPE,
					operation.ownerClass,
					operation.ownerMethod,
					null,
					null,
					rootParts.prefix,
					isLocal,
					null,
					null,
					sourceExpressionToVarKey(copyOperation.sourceExpression),
					null,
					null,
					isAdditive,
					isConditional,
					null);
		}
		if (operation instanceof P3AssignmentOperation) {
			return new P3VariableFileIndex.VariableRecord(
					operation.startOffset,
					operation.segments.size() > 1 ? "hash" : P3VariableFileIndex.UNKNOWN_TYPE,
					operation.ownerClass,
					operation.ownerMethod,
					null,
					null,
					rootParts.prefix,
					isLocal,
					null,
					null,
					null,
					operation.segments.size() > 1 ? hashKeysFromNestedWriteOperation(operation) : null,
					null,
					isAdditive,
					isConditional,
					null);
		}
		return null;
	}

	private static @NotNull P3VariableFileIndex.VariableRecord enrichClassObjectAliasInfo(
			@NotNull P3ParserOperation operation,
			@NotNull P3VariableFileIndex.VariableRecord info
	) {
		if (!(operation instanceof P3AliasOperation aliasOperation)) {
			return info;
		}
		String classObjectName = classObjectAliasClassName(aliasOperation.sourceExpression);
		if (classObjectName == null || classObjectName.equals(info.className)) {
			return info;
		}
		return new P3VariableFileIndex.VariableRecord(
				info.offset,
				classObjectName,
				info.ownerClass,
				info.ownerMethod,
				info.methodName,
				info.targetClassName,
				info.varPrefix,
				info.isLocal,
				info.columns,
				info.columnShape,
				info.sourceVarKey,
				info.hashKeys,
				info.hashSourceVars,
				info.isAdditive,
				info.isConditional,
				info.receiverVarKey
		);
	}

	static @Nullable String classObjectAliasClassName(@Nullable String sourceExpression) {
		if (sourceExpression == null || sourceExpression.isEmpty()) {
			return null;
		}
		return P3SourceRef.fromLegacy(sourceExpression).classObjectName();
	}

	private static @NotNull P3VariableFileIndex.VariableRecord enrichCompatibilityInfoFromOperation(
			@NotNull P3ParserOperation operation,
			@NotNull P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		String operationSourceVarKey = sourceVarKeyFromOperation(operation);
		if (compatibilityInfo.sourceVarKey != null || operationSourceVarKey == null || operationSourceVarKey.isEmpty()) {
			return compatibilityInfo;
		}
		String effectiveSourceVarKey = operation instanceof P3CopyOperation
				? P3VariableEffectiveShape.encodeHashSourceAtOffset(operationSourceVarKey, operation.startOffset)
				: operationSourceVarKey;
		return new P3VariableFileIndex.VariableRecord(
				compatibilityInfo.offset,
				compatibilityInfo.className,
				compatibilityInfo.ownerClass,
				compatibilityInfo.ownerMethod,
				compatibilityInfo.methodName,
				compatibilityInfo.targetClassName,
				compatibilityInfo.varPrefix,
				compatibilityInfo.isLocal,
				compatibilityInfo.columns,
				compatibilityInfo.columnShape,
				effectiveSourceVarKey,
				compatibilityInfo.hashKeys,
				compatibilityInfo.hashSourceVars,
				compatibilityInfo.isAdditive,
				compatibilityInfo.isConditional,
				compatibilityInfo.receiverVarKey);
	}

	private static boolean shouldKeepCompatibilityInfo(
			@NotNull P3ParserOperation operation,
			@NotNull P3VariableFileIndex.VariableRecord compatibilityInfo
	) {
		// Additive/условная root-запись уже распознана общим индексом и должна
		// сохранить семантику после объединения с типизированной operation-моделью.
		if (operation.segments.size() == 1
				&& (compatibilityInfo.isAdditive || compatibilityInfo.isConditional)) {
			return true;
		}
		// Простая запись в сегмент дополняет форму root-переменной, но не является новым root definition.
		if (operation instanceof P3AssignmentOperation && operation.segments.size() > 1 && operation.valueShape == null) {
			return false;
		}
		if (operation.valueShape == null && operation.segments.size() == 1) {
			return true;
		}
		if (compatibilityInfo.hashKeys != null || compatibilityInfo.hashSourceVars != null) {
			return true;
		}
		if (compatibilityInfo.sourceVarKey != null
				|| compatibilityInfo.methodName != null
				|| compatibilityInfo.targetClassName != null
				|| compatibilityInfo.receiverVarKey != null) {
			return true;
		}
		if (operation.valueShape != null
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(compatibilityInfo.className)
				&& !compatibilityInfo.className.isEmpty()
				&& !compatibilityInfo.className.equals(operation.valueShape.className)) {
			return true;
		}
		return compatibilityInfo.columns != null
				&& (operation.valueShape == null || operation.valueShape.columns == null);
	}

	private static @Nullable String sourceVarKeyFromOperation(@NotNull P3ParserOperation operation) {
		if (operation instanceof P3AliasOperation aliasOperation) {
			return sourceExpressionToVarKey(aliasOperation.sourceExpression);
		}
		if (operation instanceof P3CopyOperation copyOperation) {
			return sourceExpressionToVarKey(copyOperation.sourceExpression);
		}
		return null;
	}

	private static @Nullable String sourceExpressionToVarKey(@Nullable String sourceExpression) {
		if (sourceExpression == null || sourceExpression.isEmpty()) return null;
		return sourceExpression.startsWith("$") ? sourceExpression.substring(1) : sourceExpression;
	}

	private static @Nullable Map<String, P3HashEntry> hashKeysFromNestedWriteOperation(
			@NotNull P3ParserOperation operation
	) {
		if (operation.segments.size() <= 1) return null;
		P3HashEntry leafInfo = new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null,
				operation.segmentOffsets.get(operation.segments.size() - 1));
		for (int i = operation.segments.size() - 1; i >= 2; i--) {
			Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
			wrapper.put(operation.segments.get(i), leafInfo);
			leafInfo = new P3HashEntry("hash", null, wrapper, operation.segmentOffsets.get(i - 1));
		}
		Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
		hashKeys.put(operation.segments.get(1), leafInfo);
		return hashKeys;
	}

	private static @Nullable CompatibilityInfo findCompatibilityInfoForOperation(
			@NotNull P3ParserOperation operation,
			@Nullable List<CompatibilityInfo> candidates
	) {
		if (candidates == null || candidates.isEmpty()) return null;
		CompatibilityInfo best = null;
		for (int candidateIndex = 0; candidateIndex < candidates.size(); candidateIndex++) {
			if ((candidateIndex & 127) == 0) ProgressManager.checkCanceled();
			CompatibilityInfo candidate = candidates.get(candidateIndex);
			if (best == null || isBetterCompatibilityInfo(operation, candidate, best)) {
				best = candidate;
			}
		}
		return best;
	}

	private static boolean isBetterCompatibilityInfo(
			@NotNull P3ParserOperation operation,
			@NotNull CompatibilityInfo candidate,
			@NotNull CompatibilityInfo current
	) {
		if (operation.root.equals(candidate.varKey) && !operation.root.equals(current.varKey)) {
			return true;
		}
		if (operation.root.equals(current.varKey) && !operation.root.equals(candidate.varKey)) {
			return false;
		}
		if (candidate.varKey.equals(operation.root)
				&& candidate.info.hashKeys != null
				&& current.info.hashKeys == null) {
			return true;
		}
		return candidate.varKey.length() > current.varKey.length();
	}

	private static @NotNull VariableRootParts splitVariableRoot(@NotNull String root) {
		if (root.startsWith("self.") && root.length() > "self.".length()) {
			return new VariableRootParts("self.", root.substring("self.".length()));
		}
		if (root.startsWith("MAIN:") && root.length() > "MAIN:".length()) {
			return new VariableRootParts("MAIN:", root.substring("MAIN:".length()));
		}
		return new VariableRootParts(null, root);
	}

	private static final class VariableRootParts {
		final @Nullable String prefix;
		final @NotNull String varName;

		VariableRootParts(
				@Nullable String prefix,
				@NotNull String varName
		) {
			this.prefix = prefix;
			this.varName = varName;
		}
	}

	private static final class CompatibilityInfo {
		final @NotNull String varKey;
		final @NotNull P3VariableFileIndex.VariableRecord info;

		CompatibilityInfo(
				@NotNull String varKey,
				@NotNull P3VariableFileIndex.VariableRecord info
		) {
			this.varKey = varKey;
			this.info = info;
		}
	}

	private static final class VariableInfoKey {
		final @NotNull String varKey;
		final int offset;

		VariableInfoKey(
				@NotNull String varKey,
				int offset
		) {
			this.varKey = varKey;
			this.offset = offset;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) return true;
			if (!(object instanceof VariableInfoKey that)) return false;
			return offset == that.offset && varKey.equals(that.varKey);
		}

		@Override
		public int hashCode() {
			return Objects.hash(varKey, offset);
		}
	}

	/**
	 * Извлекает Parser3-compatible operations без построения legacy shape.
	 * Это новый слой между текстом Parser3 и occurrence/value graph.
	 */
	public static @NotNull List<P3ParserOperation> parseOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		return parseOperations(
				text,
				classBoundaries,
				methodBoundaries,
				ru.artlebedev.parser3.utils.Parser3ClassUtils.buildCommentOffsetIndex(text));
	}

	public static @NotNull List<P3ParserOperation> parseCompletedOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		return parseOperations(
				text,
				classBoundaries,
				methodBoundaries,
				ru.artlebedev.parser3.utils.Parser3ClassUtils.buildCommentOffsetIndex(text),
				true
		);
	}

	private static @NotNull List<P3ParserOperation> parseOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets
	) {
		return parseOperations(
				text,
				classBoundaries,
				methodBoundaries,
				commentOffsets,
				false,
				ConditionalBranchIndex.create(text, commentOffsets)
		);
	}

	private static @NotNull List<P3ParserOperation> parseOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets,
			boolean acceptFinalLineBreak
	) {
		return parseOperations(
				text,
				classBoundaries,
				methodBoundaries,
				commentOffsets,
				acceptFinalLineBreak,
				ConditionalBranchIndex.create(text, commentOffsets)
		);
	}

	private static @NotNull List<P3ParserOperation> parseOperations(
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets,
			boolean acceptFinalLineBreak,
			@NotNull ConditionalBranchIndex conditionalBranchIndex
	) {
		List<P3ParserOperation> operations = new ArrayList<>();
		Map<String, String> staticScalarValues = new HashMap<>();
		int len = text.length();

		for (int i = 0; i < len; i++) {
			if ((i & 255) == 0) ProgressManager.checkCanceled();
			char ch = text.charAt(i);
			if (ch == '#' && isColumnZero(text, i)) {
				while (i < len && text.charAt(i) != '\n') {
					if ((i & 255) == 0) ProgressManager.checkCanceled();
					i++;
				}
				continue;
			}
			int remCommentEnd = ch == '^' ? skipRemComment(text, i, len) : i;
			if (remCommentEnd > i) {
				i = remCommentEnd;
				continue;
			}
			if (ch == '$') {
				if (ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, i)) continue;
				if (commentOffsets.contains(i)) continue;
				P3ParserOperation operation = parseDollarOperation(
						text,
						i,
						len,
						classBoundaries,
						methodBoundaries,
						staticScalarValues,
						acceptFinalLineBreak
				);
				if (operation != null) {
					operation = markConditionalRootWrite(operation, conditionalBranchIndex);
					operations.add(operation);
					updateStaticScalarValues(staticScalarValues, operation);
					if (operation instanceof P3AssignmentOperation assignmentOperation) {
						addHashLiteralKeyOperations(operations, assignmentOperation, text, len, staticScalarValues);
					}
				}
			} else if (ch == '^') {
				if (ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, i)) continue;
				if (commentOffsets.contains(i)) continue;
				P3ParserOperation operation = parseReturnOperation(text, i, len, classBoundaries, methodBoundaries);
				if (operation == null) {
					operation = parseCaretOperation(text, i, len, classBoundaries, methodBoundaries);
				}
				if (operation != null) {
					operation = markConditionalRootWrite(operation, conditionalBranchIndex);
					operations.add(operation);
				}
				P3IteratorBindingOperation scopedBinding =
						parseScopedBindingOperation(
								text,
								i,
								len,
								operation,
								classBoundaries,
								methodBoundaries
						);
				if (scopedBinding != null) {
					operations.add(scopedBinding);
				}
			}
		}

		return P3ImplicitBindingSemantics.normalizeStaticallyKnownBindings(
				operations);
	}

	private static @NotNull P3ParserOperation markConditionalRootWrite(
			@NotNull P3ParserOperation operation,
			@NotNull ConditionalBranchIndex conditionalBranchIndex
	) {
		if (operation.lookupMode != P3LookupMode.WRITE
				|| operation.segments.size() != 1
				|| !conditionalBranchIndex.contains(operation.startOffset)) {
			return operation;
		}
		if (operation instanceof P3AssignmentOperation assignment) {
			return new P3AssignmentOperation(
					assignment.expression,
					assignment.root,
					assignment.segments,
					assignment.segmentOffsets,
					assignment.segmentEndOffsets,
					assignment.segmentAccessKinds,
					assignment.startOffset,
					assignment.endOffset,
					assignment.ownerClass,
					assignment.ownerMethod,
					assignment.rightHandExpression,
					assignment.valueShape,
					P3OperationEffect.MUTATE_CURRENT_VALUE
			);
		}
		if (operation instanceof P3AliasOperation alias) {
			return new P3AliasOperation(
					alias.expression,
					alias.root,
					alias.segments,
					alias.segmentOffsets,
					alias.startOffset,
					alias.endOffset,
					alias.ownerClass,
					alias.ownerMethod,
					alias.sourceExpression,
					P3OperationEffect.MUTATE_CURRENT_VALUE
			);
		}
		if (operation instanceof P3CopyOperation copy) {
			return new P3CopyOperation(
					copy.expression,
					copy.root,
					copy.segments,
					copy.segmentOffsets,
					copy.startOffset,
					copy.endOffset,
					copy.ownerClass,
					copy.ownerMethod,
					copy.sourceExpression,
					copy.valueShape,
					P3OperationEffect.MUTATE_CURRENT_VALUE
			);
		}
		return operation;
	}

	private static @NotNull Set<Integer> iteratorBindingParameterOffsets(
			@NotNull List<P3ParserOperation> operations
	) {
		Set<Integer> result = new HashSet<>();
		for (P3ParserOperation operation : operations) {
			if (!(operation instanceof P3IteratorBindingOperation iteratorOperation)) {
				continue;
			}
			if (iteratorOperation.keyParameterOffset >= 0) {
				result.add(iteratorOperation.keyParameterOffset);
			}
			if (iteratorOperation.valueParameterOffset >= 0) {
				result.add(iteratorOperation.valueParameterOffset);
			}
		}
		return result;
	}

	private static void updateStaticScalarValues(
			@NotNull Map<String, String> staticScalarValues,
			@NotNull P3ParserOperation operation
	) {
		if (operation.lookupMode != P3LookupMode.WRITE || operation.segments.size() != 1) return;

		String key = staticScalarContextKey(operation.ownerClass, operation.ownerMethod, operation.root);
		if (operation.effect == P3OperationEffect.MUTATE_CURRENT_VALUE) {
			staticScalarValues.remove(key);
			return;
		}
		if (operation instanceof P3AssignmentOperation assignmentOperation) {
			String staticValue = tryExtractStaticScalarValue(assignmentOperation.rightHandExpression);
			if (staticValue != null) {
				staticScalarValues.put(key, staticValue);
				return;
			}
		}
		staticScalarValues.remove(key);
	}

	private static void addHashLiteralKeyOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull P3AssignmentOperation assignmentOperation,
			@NotNull String text,
			int textLen,
			@NotNull Map<String, String> staticScalarValues
	) {
		int valueOpen = findOperationValueOpen(text, assignmentOperation);
		if (valueOpen < 0) return;

		int valueClose = findMatchingBracket(text, valueOpen, textLen, text.charAt(valueOpen));
		if (valueClose < 0) return;
		int from = valueOpen + 1;
		if (containsTopLevelSemicolon(text, from, valueClose) || !containsHashKey(text, from, valueClose)) return;

		addHashLiteralKeyOperations(
				operations,
				text,
				from,
				valueClose,
				textLen,
				assignmentOperation.root,
				assignmentOperation.segments,
				assignmentOperation.segmentOffsets,
				assignmentOperation.segmentEndOffsets,
				assignmentOperation.segmentAccessKinds,
				assignmentOperation.ownerClass,
				assignmentOperation.ownerMethod,
				staticScalarValues
		);
	}

	private static int findOperationValueOpen(@NotNull String text, @NotNull P3ParserOperation operation) {
		int expectedClose = operation.endOffset - 1;
		for (int pos = operation.startOffset; pos < operation.endOffset && pos < text.length(); pos++) {
			char ch = text.charAt(pos);
			if (!isParser3ValueBracket(ch)) continue;
			int close = findMatchingBracket(text, pos, text.length(), ch);
			if (close == expectedClose) return pos;
		}
		return -1;
	}

	private static void addHashLiteralKeyOperations(
			@NotNull List<P3ParserOperation> operations,
			@NotNull String text,
			int from,
			int to,
			int textLen,
			@NotNull String root,
			@NotNull List<String> parentSegments,
			@NotNull List<Integer> parentSegmentOffsets,
			@NotNull List<Integer> parentSegmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> parentSegmentAccessKinds,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull Map<String, String> staticScalarValues
	) {
		int pos = from;
		while (pos < to) {
			pos = skipHashLiteralTrivia(text, pos, to, textLen);
			if (pos >= to) break;

			if (text.charAt(pos) != '$' || pos + 1 >= to || text.charAt(pos + 1) != '.') {
				pos++;
				continue;
			}

			int keyDollarOffset = pos;
			pos += 2;
			DotChainSegmentInfo keySegment = parseDotChainSegment(
					text,
					pos,
					to,
					textLen,
					staticScalarValues,
					ownerClass,
					ownerMethod
			);
			if (keySegment == null) {
				pos++;
				continue;
			}
			pos = keySegment.nextPos;
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= to || !isParser3ValueBracket(text.charAt(pos))) continue;

			int valueClose = findMatchingBracket(text, pos, textLen, text.charAt(pos));
			if (valueClose < 0 || valueClose > to) break;

			List<String> segments = new ArrayList<>(parentSegments);
			List<Integer> segmentOffsets = new ArrayList<>(parentSegmentOffsets);
			List<Integer> segmentEndOffsets = new ArrayList<>(parentSegmentEndOffsets);
			List<P3SegmentAccessKind> segmentAccessKinds = new ArrayList<>(parentSegmentAccessKinds);
			segments.add(keySegment.keyName);
			segmentOffsets.add(keySegment.keyOffset);
			segmentEndOffsets.add(keySegment.keyEndOffset);
			segmentAccessKinds.add(keySegment.accessKind);

			String expression = buildDollarOperationExpression(root, segments);
			String valueContent = text.substring(pos + 1, valueClose).trim();
			P3AssignmentOperation keyOperation = new P3AssignmentOperation(
					expression,
					root,
					segments,
					segmentOffsets,
					segmentEndOffsets,
					segmentAccessKinds,
					keyDollarOffset,
					valueClose + 1,
					ownerClass,
					ownerMethod,
					valueContent
			);
			operations.add(keyOperation);

			int nestedFrom = pos + 1;
			if (!containsTopLevelSemicolon(text, nestedFrom, valueClose) && containsHashKey(text, nestedFrom, valueClose)) {
				addHashLiteralKeyOperations(
						operations,
						text,
						nestedFrom,
						valueClose,
						textLen,
						root,
						segments,
						segmentOffsets,
						segmentEndOffsets,
						segmentAccessKinds,
						ownerClass,
						ownerMethod,
						staticScalarValues
				);
			}
			pos = valueClose + 1;
		}
	}

	private static int skipHashLiteralTrivia(@NotNull String text, int pos, int to, int textLen) {
		while (pos < to) {
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos < to && text.charAt(pos) == '#') {
				while (pos < to && text.charAt(pos) != '\n') pos++;
				continue;
			}
			if (pos + 4 <= to && text.charAt(pos) == '^'
					&& text.charAt(pos + 1) == 'r'
					&& text.charAt(pos + 2) == 'e'
					&& text.charAt(pos + 3) == 'm') {
				int afterRem = pos + 4;
				if (afterRem < to && isParser3ValueBracket(text.charAt(afterRem))) {
					int remEnd = findMatchingBracket(text, afterRem, textLen, text.charAt(afterRem));
					if (remEnd >= 0) {
						pos = remEnd + 1;
						continue;
					}
				}
			}
			return pos;
		}
		return pos;
	}

	private static int skipRemComment(@NotNull String text, int offset, int len) {
		if (offset + 4 >= len
				|| text.charAt(offset) != '^'
				|| text.charAt(offset + 1) != 'r'
				|| text.charAt(offset + 2) != 'e'
				|| text.charAt(offset + 3) != 'm') {
			return offset;
		}
		int afterRem = offset + 4;
		char remBracket = text.charAt(afterRem);
		if (remBracket != '{' && remBracket != '[' && remBracket != '(') return offset;
		int end = findMatchingBracket(text, afterRem, len, remBracket);
		return end >= 0 ? end : offset;
	}

	private static @Nullable P3ParserOperation parseDollarOperation(
			@NotNull String text,
			int dollarPos,
			int len,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull Map<String, String> staticScalarValues,
			boolean acceptFinalLineBreak
	) {
		ReadChainHeadInfo readChainHead = parseReadChainHead(text, dollarPos, len);
		if (readChainHead == null) return null;

		int pos = readChainHead.afterVarPos;
		while (pos < readChainHead.chainLimit && Character.isWhitespace(text.charAt(pos))) pos++;
		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(dollarPos, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(dollarPos, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;

		List<String> segments = new ArrayList<>();
		List<Integer> segmentOffsets = new ArrayList<>();
		List<Integer> segmentEndOffsets = new ArrayList<>();
		List<P3SegmentAccessKind> segmentAccessKinds = new ArrayList<>();
		String root = P3VariableFileIndex.buildIndexKey(readChainHead.prefix, readChainHead.varName);
		segments.add(root);
		segmentOffsets.add(dollarPos);
		segmentEndOffsets.add(readChainHead.afterVarPos);
		segmentAccessKinds.add(P3SegmentAccessKind.ROOT);

		int chainPos = pos;
		if (chainPos < readChainHead.chainLimit && text.charAt(chainPos) == '.') {
			while (chainPos < readChainHead.chainLimit && text.charAt(chainPos) == '.') {
				chainPos++;
				DotChainSegmentInfo segmentInfo = parseDotChainSegment(
						text,
						chainPos,
						readChainHead.chainLimit,
						len,
						staticScalarValues,
						ownerClass,
						ownerMethod
				);
				if (segmentInfo == null) break;
				segments.add(segmentInfo.keyName);
				segmentOffsets.add(segmentInfo.keyOffset);
				segmentEndOffsets.add(segmentInfo.keyEndOffset);
				segmentAccessKinds.add(segmentInfo.accessKind);
				chainPos = segmentInfo.nextPos;
			}
		}

		int lookaheadPos = chainPos;
		while (lookaheadPos < readChainHead.chainLimit && Character.isWhitespace(text.charAt(lookaheadPos))) lookaheadPos++;
		String expression = buildDollarOperationExpression(root, segments);

		if (lookaheadPos < len && isParser3ValueBracket(text.charAt(lookaheadPos))) {
			int end = findMatchingBracket(text, lookaheadPos, len, text.charAt(lookaheadPos));
			if (end < 0) return null;
			String valueContent = text.substring(lookaheadPos + 1, end).trim();
			P3OperationValueShape valueShape = extractOperationValueShape(valueContent);
			if (segments.size() == 1 && isCopyOperationValue(valueContent)) {
				return new P3CopyOperation(expression, root, segments, segmentOffsets,
						dollarPos, end + 1, ownerClass, ownerMethod, extractFirstSourceExpression(valueContent), valueShape);
			}
			if (segments.size() == 1 && isAliasOperationValue(valueContent)) {
				return new P3AliasOperation(expression, root, segments, segmentOffsets,
						dollarPos, end + 1, ownerClass, ownerMethod, valueContent);
			}
			return new P3AssignmentOperation(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
					dollarPos, end + 1, ownerClass, ownerMethod, valueContent, valueShape);
		}

		int terminatorPos = acceptFinalLineBreak && segments.size() == 1
				? readChainHead.afterVarPos
				: chainPos;
		if (Parser3VariableTailUtils.hasCompletedReadChainTerminator(
				text,
				terminatorPos,
				readChainHead.terminatorLimit,
				segments.size() - 1,
				acceptFinalLineBreak
		)) {
			return new P3AccessOperation(expression, root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
					dollarPos, terminatorPos, ownerClass, ownerMethod);
		}
		return null;
	}

	private static @NotNull String buildDollarOperationExpression(
			@NotNull String root,
			@NotNull List<String> segments
	) {
		StringBuilder expression = new StringBuilder("$").append(root);
		for (int i = 1; i < segments.size(); i++) {
			expression.append('.').append(segments.get(i));
		}
		return expression.toString();
	}

	private static boolean isParser3ValueBracket(char ch) {
		return ch == '[' || ch == '(' || ch == '{';
	}

	private static boolean isCopyOperationValue(@NotNull String valueContent) {
		return valueContent.startsWith("^hash::create")
				|| valueContent.startsWith("^array::copy")
				|| valueContent.startsWith("^table::create");
	}

	private static @Nullable P3OperationValueShape extractOperationValueShape(@NotNull String valueContent) {
		if (!valueContent.startsWith("^")) return null;
		int len = valueContent.length();
		int classStart = 1;
		int pos = classStart;
		if (pos >= len || !Parser3IdentifierUtils.isIdentifierStart(valueContent.charAt(pos))) return null;
		while (pos < len && isIdentChar(valueContent.charAt(pos))) pos++;
		String className = valueContent.substring(classStart, pos);
		if (pos >= len || valueContent.charAt(pos) != ':') return null;
		pos++;
		boolean staticCall = pos < len && valueContent.charAt(pos) == ':';
		if (staticCall) pos++;
		if (pos >= len || !Parser3IdentifierUtils.isIdentifierStart(valueContent.charAt(pos))) return null;
		int methodStart = pos;
		while (pos < len && isIdentChar(valueContent.charAt(pos))) pos++;
		String methodName = valueContent.substring(methodStart, pos);

		String returnType = P3VariableFileIndex.getStaticMethodReturnType(className, methodName);
		if (returnType == null
				&& "table".equalsIgnoreCase(className)
				&& ("create".equals(methodName) || "sql".equals(methodName))) {
			returnType = "table";
		}
		if (returnType == null && staticCall) {
			String builtinReturnType =
					P3VariableFileIndex.getBuiltinConstructorReturnType(
							className,
							methodName
					);
			if (builtinReturnType != null) {
				returnType = builtinReturnType;
			} else if (isKnownBuiltinConstructor(className, methodName)
					|| !Parser3BuiltinMethods.isBuiltinClass(className)) {
				returnType = className;
			}
		}
		if (returnType == null) return null;

		List<String> columns = null;
		String columnShape = null;
		if ("table".equals(returnType)) {
			columns = P3VariableFileIndex.getStaticMethodReturnColumns(className, methodName);
			columnShape = P3VariableFileIndex.getStaticMethodReturnColumnShape(className, methodName);
			if ("table".equalsIgnoreCase(className)) {
				P3VariableFileIndex.ColumnsResult columnsResult =
						P3VariableFileIndex.extractColumnsResult(valueContent, classStart, "table");
				if (columnsResult.columns != null) {
					columns = columnsResult.columns;
				}
			}
		}
		return new P3OperationValueShape(returnType, columns, columnShape);
	}

	private static boolean isAliasOperationValue(@NotNull String valueContent) {
		if (!valueContent.startsWith("$")) return false;
		if (valueContent.startsWith("$.")) return false;
		return P3VariableAccessExpression.parse(valueContent.substring(1)).root != null;
	}

	private static @Nullable String extractFirstSourceExpression(@NotNull String valueContent) {
		int searchOffset = 0;
		while (searchOffset < valueContent.length()) {
			int dollar = valueContent.indexOf('$', searchOffset);
			if (dollar < 0) return null;
			if (dollar + 1 < valueContent.length()
					&& valueContent.charAt(dollar + 1) == '.') {
				int keyEnd = dollar + 2;
				while (keyEnd < valueContent.length()
						&& isIdentChar(valueContent.charAt(keyEnd))) {
					keyEnd++;
				}
				while (keyEnd < valueContent.length()
						&& Character.isWhitespace(valueContent.charAt(keyEnd))) {
					keyEnd++;
				}
				if (keyEnd < valueContent.length()
						&& isParser3ValueBracket(valueContent.charAt(keyEnd))) {
					int entryEnd = findMatchingBracket(
							valueContent,
							keyEnd,
							valueContent.length(),
							valueContent.charAt(keyEnd)
					);
					if (entryEnd >= 0) {
						searchOffset = entryEnd + 1;
						continue;
					}
				}
				searchOffset = keyEnd;
				continue;
			}
			int end = dollar + 1;
			while (end < valueContent.length()) {
				char ch = valueContent.charAt(end);
				if (!isIdentChar(ch) && ch != '.' && ch != ':') break;
				end++;
			}
			if (end > dollar + 1) {
				return valueContent.substring(dollar, end);
			}
			searchOffset = dollar + 1;
		}
		return null;
	}

	private static @Nullable P3ParserOperation parseCaretOperation(
			@NotNull String text,
			int caretPos,
			int len,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		int pos = caretPos + 1;
		if (pos >= len || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) return null;

		List<String> segments = new ArrayList<>();
		List<Integer> segmentOffsets = new ArrayList<>();
		List<Integer> segmentEndOffsets = new ArrayList<>();
		List<P3SegmentAccessKind> segmentAccessKinds = new ArrayList<>();
		int rootStart = pos;
		while (pos < len && isIdentChar(text.charAt(pos))) pos++;
		String firstName = text.substring(rootStart, pos);
		String root = firstName;
		StringBuilder expression = new StringBuilder("^");
		boolean colonMethodCall = false;
		segments.add(root);
		segmentOffsets.add(rootStart);
		segmentEndOffsets.add(pos);
		segmentAccessKinds.add(P3SegmentAccessKind.ROOT);

		if (pos < len && text.charAt(pos) == ':') {
			boolean doubleColon = pos + 1 < len && text.charAt(pos + 1) == ':';
			int nameStart = pos + (doubleColon ? 2 : 1);
			if (nameStart >= len || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(nameStart))) return null;
			int nameEnd = nameStart + 1;
			while (nameEnd < len && isIdentChar(text.charAt(nameEnd))) nameEnd++;
			String colonName = text.substring(nameStart, nameEnd);
			if (!doubleColon && nameEnd < len && text.charAt(nameEnd) == '.') {
				root = firstName + ":" + colonName;
				segments.set(0, root);
				segmentEndOffsets.set(0, nameEnd);
				pos = nameEnd;
			} else {
				segments.add(colonName);
				segmentOffsets.add(nameStart);
				segmentEndOffsets.add(nameEnd);
				segmentAccessKinds.add(P3SegmentAccessKind.PROPERTY);
				expression.append(root).append(doubleColon ? "::" : ":").append(colonName);
				pos = nameEnd;
				colonMethodCall = true;
			}
		}
		if (!colonMethodCall) {
			expression.append(root);
		}

		while (pos < len && text.charAt(pos) == '.') {
			pos++;
			DotChainSegmentInfo segmentInfo = parseDotChainSegment(text, pos, len, len);
			if (segmentInfo == null) break;
			segments.add(segmentInfo.keyName);
			segmentOffsets.add(segmentInfo.keyOffset);
			segmentEndOffsets.add(segmentInfo.keyEndOffset);
			segmentAccessKinds.add(segmentInfo.accessKind);
			expression.append('.').append(segmentInfo.keyName);
			pos = segmentInfo.nextPos;
		}

		if (!colonMethodCall
				&& segments.size() == 1
				&& "for".equals(firstName)) {
			return parseSystemForOperation(
					text,
					caretPos,
					pos,
					len,
					segments,
					segmentOffsets,
					segmentEndOffsets,
					segmentAccessKinds,
					classBoundaries,
					methodBoundaries
			);
		}
		if (segments.size() < 2) return null;
		int lookaheadPos = pos;
		while (lookaheadPos < len && Character.isWhitespace(text.charAt(lookaheadPos))) lookaheadPos++;
		if (lookaheadPos >= len || !isParser3ValueBracket(text.charAt(lookaheadPos))) return null;
		int end = findMatchingBracket(text, lookaheadPos, len, text.charAt(lookaheadPos));
		if (end < 0) return null;

		String methodName = segments.get(segments.size() - 1);
		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
		if (!colonMethodCall && isIteratorOperationMethod(methodName)) {
			IteratorParameterInfo iteratorParameters = parseIteratorParameters(text, lookaheadPos + 1, end);
			return new P3IteratorBindingOperation(expression.toString(), root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
					caretPos, end + 1, ownerClass, ownerMethod,
					iteratorParameters.keyParameterName,
					iteratorParameters.keyParameterOffset,
					iteratorParameters.valueParameterName,
					iteratorParameters.valueParameterOffset,
					ownerMethodBoundary != null && ownerMethodBoundary.hasLocals);
		}
		if (!colonMethodCall && isMutationOperationMethod(methodName)) {
			return new P3MutationOperation(expression.toString(), root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
					caretPos, end + 1, ownerClass, ownerMethod);
		}
		if (colonMethodCall && segments.size() >= 2 && text.startsWith("::", segmentEndOffsets.get(0))) {
			return new P3ConstructorCallOperation(expression.toString(), root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
					caretPos, end + 1, ownerClass, ownerMethod);
		}
		return new P3CallOperation(expression.toString(), root, segments, segmentOffsets, segmentEndOffsets, segmentAccessKinds,
				caretPos, end + 1, ownerClass, ownerMethod);
	}

	private static @Nullable P3IteratorBindingOperation parseScopedBindingOperation(
			@NotNull String text,
			int caretPos,
			int len,
			@Nullable P3ParserOperation parsedCaretOperation,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		P3BindingKind exceptionKind = null;
		String operatorName = null;
		if (startsWithCaretOperator(text, caretPos, "try")) {
			exceptionKind = P3BindingKind.TRY_EXCEPTION;
			operatorName = "try";
		} else if (startsWithCaretOperator(text, caretPos, "cache")) {
			exceptionKind = P3BindingKind.CACHE_EXCEPTION;
			operatorName = "cache";
		}
		if (exceptionKind != null && operatorName != null) {
			int bodyOpen = skipWhitespace(text, caretPos + 1 + operatorName.length());
			if (exceptionKind == P3BindingKind.CACHE_EXCEPTION) {
				while (bodyOpen < len) {
					char ch = text.charAt(bodyOpen);
					if (ch != '[' && ch != '(') break;
					int end = findMatchingBracket(text, bodyOpen, len, ch);
					if (end < 0) return null;
					bodyOpen = skipWhitespace(text, end + 1);
				}
			}
			if (bodyOpen >= len || text.charAt(bodyOpen) != '{') return null;
			int bodyEnd = findMatchingBracket(text, bodyOpen, len, '{');
			if (bodyEnd < 0) return null;
			int catchOpen = skipWhitespace(text, bodyEnd + 1);
			if (catchOpen >= len || text.charAt(catchOpen) != '{') return null;
			int catchEnd = findMatchingBracket(text, catchOpen, len, '{');
			if (catchEnd < 0) return null;
			return createScopedBindingOperation(
					text,
					caretPos,
					operatorName,
					exceptionKind,
					"exception",
					catchOpen + 1,
					catchEnd,
					List.of(operatorName),
					List.of(caretPos + 1),
					List.of(caretPos + 1 + operatorName.length()),
					List.of(P3SegmentAccessKind.ROOT),
					classBoundaries,
					methodBoundaries
			);
		}

		if (!(parsedCaretOperation instanceof P3CallOperation)
				|| parsedCaretOperation.segments.size() < 2
				|| !"match".equals(
						parsedCaretOperation.segments.get(
								parsedCaretOperation.segments.size() - 1
						)
				)) {
			return null;
		}
		int replacementOpen = skipWhitespace(text, parsedCaretOperation.endOffset);
		while (replacementOpen < len) {
			char ch = text.charAt(replacementOpen);
			if (ch != '[' && ch != '(') break;
			int end = findMatchingBracket(text, replacementOpen, len, ch);
			if (end < 0) return null;
			replacementOpen = skipWhitespace(text, end + 1);
		}
		if (replacementOpen >= len || text.charAt(replacementOpen) != '{') {
			return null;
		}
		int replacementEnd = findMatchingBracket(text, replacementOpen, len, '{');
		if (replacementEnd < 0) return null;
		return createScopedBindingOperation(
				text,
				caretPos,
				parsedCaretOperation.expression.substring(1),
				P3BindingKind.STRING_MATCH,
				"match",
				replacementOpen + 1,
				replacementEnd,
				parsedCaretOperation.segments,
				parsedCaretOperation.segmentOffsets,
				parsedCaretOperation.segmentEndOffsets,
				parsedCaretOperation.segmentAccessKinds,
				classBoundaries,
				methodBoundaries
		);
	}

	private static @NotNull P3IteratorBindingOperation createScopedBindingOperation(
			@NotNull String text,
			int caretPos,
			@NotNull String expression,
			@NotNull P3BindingKind bindingKind,
			@NotNull String variableName,
			int bindingStartOffset,
			int bindingEndOffset,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		String ownerClass =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(
						caretPos,
						classBoundaries
				);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(
						caretPos,
						methodBoundaries
				);
		String ownerMethod =
				ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
		return new P3IteratorBindingOperation(
				"^" + expression,
				segments.get(0),
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				caretPos,
				bindingEndOffset + 1,
				ownerClass,
				ownerMethod,
				null,
				-1,
				variableName,
				-1,
				ownerMethodBoundary != null && ownerMethodBoundary.hasLocals,
				bindingKind,
				bindingStartOffset,
				bindingEndOffset
		);
	}

	private static boolean startsWithCaretOperator(
			@NotNull String text,
			int caretPos,
			@NotNull String operatorName
	) {
		int nameStart = caretPos + 1;
		if (!text.startsWith(operatorName, nameStart)) return false;
		int nameEnd = nameStart + operatorName.length();
		return nameEnd >= text.length() || !isIdentChar(text.charAt(nameEnd));
	}

	private static @Nullable P3ParserOperation parseSystemForOperation(
			@NotNull String text,
			int caretPos,
			int afterName,
			int len,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		int parameterOpen = afterName;
		while (parameterOpen < len && Character.isWhitespace(text.charAt(parameterOpen))) parameterOpen++;
		if (parameterOpen >= len || text.charAt(parameterOpen) != '[') return null;
		int parameterClose = findMatchingBracket(text, parameterOpen, len, '[');
		if (parameterClose < 0) return null;
		ParameterNameInfo counter =
				parseIteratorParameterName(text, parameterOpen + 1, parameterClose);
		if (counter == null) return null;

		int rangeOpen = parameterClose + 1;
		while (rangeOpen < len && Character.isWhitespace(text.charAt(rangeOpen))) rangeOpen++;
		if (rangeOpen >= len || text.charAt(rangeOpen) != '(') return null;
		int rangeClose = findMatchingBracket(text, rangeOpen, len, '(');
		if (rangeClose < 0) return null;

		String ownerClass =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
		return new P3IteratorBindingOperation(
				"^for",
				"for",
				segments,
				segmentOffsets,
				segmentEndOffsets,
				segmentAccessKinds,
				caretPos,
				rangeClose + 1,
				ownerClass,
				ownerMethod,
				null,
				-1,
				counter.name,
				counter.offset,
				ownerMethodBoundary != null && ownerMethodBoundary.hasLocals,
				P3BindingKind.SYSTEM_FOR,
				rangeClose + 1,
				-1
		);
	}

	private static @NotNull IteratorParameterInfo parseIteratorParameters(
			@NotNull String text,
			int from,
			int to
	) {
		int semicolon = findTopLevelSemicolon(text, from, to);
		if (semicolon >= 0) {
			ParameterNameInfo key = parseIteratorParameterName(text, from, semicolon);
			ParameterNameInfo value = parseIteratorParameterName(text, semicolon + 1, to);
			return new IteratorParameterInfo(
					key != null ? key.name : null,
					key != null ? key.offset : -1,
					value != null ? value.name : null,
					value != null ? value.offset : -1);
		}

		return new IteratorParameterInfo(null, -1, null, -1);
	}

	private static int findTopLevelSemicolon(@NotNull String text, int from, int to) {
		int pos = from;
		while (pos < to) {
			char ch = text.charAt(pos);
			if (ch == ';') return pos;
			if (isParser3ValueBracket(ch)) {
				int end = findMatchingBracket(text, pos, text.length(), ch);
				if (end >= 0 && end < to) {
					pos = end + 1;
					continue;
				}
			}
			pos++;
		}
		return -1;
	}

	private static @Nullable ParameterNameInfo parseIteratorParameterName(
			@NotNull String text,
			int from,
			int to
	) {
		int pos = from;
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= to || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) return null;
		int nameStart = pos;
		pos++;
		while (pos < to && isIdentChar(text.charAt(pos))) pos++;
		String name = text.substring(nameStart, pos);
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos < to) return null;
		return new ParameterNameInfo(name, nameStart);
	}

	private static boolean isIteratorOperationMethod(@NotNull String methodName) {
		return "foreach".equals(methodName)
				|| "for".equals(methodName)
				|| "select".equals(methodName)
				|| "sort".equals(methodName);
	}

	private static boolean isMutationOperationMethod(@NotNull String methodName) {
		return P3BuiltinEffectRegistry.isParserMutationMethodName(methodName);
	}

	private static final class IteratorParameterInfo {
		final @Nullable String keyParameterName;
		final int keyParameterOffset;
		final @Nullable String valueParameterName;
		final int valueParameterOffset;

		IteratorParameterInfo(
				@Nullable String keyParameterName,
				int keyParameterOffset,
				@Nullable String valueParameterName,
				int valueParameterOffset
		) {
			this.keyParameterName = keyParameterName;
			this.keyParameterOffset = keyParameterOffset;
			this.valueParameterName = valueParameterName;
			this.valueParameterOffset = valueParameterOffset;
		}
	}

	private static final class ParameterNameInfo {
		final @NotNull String name;
		final int offset;

		ParameterNameInfo(@NotNull String name, int offset) {
			this.name = name;
			this.offset = offset;
		}
	}

	private static @NotNull P3HashEntry enrichHashEntryFromPreviousLocalSource(
			@NotNull P3HashEntry fallback,
			@NotNull ParsedValue value,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset
	) {
		if (value.sourceVarKey == null || value.sourceVarKey.isEmpty()) return fallback;

		P3ResolvedValue resolved = resolvePreviousLocalValue(
				value.sourceVarKey, parsedVariables, ownerClass, ownerMethod, assignmentOffset, new HashSet<>());
		if (resolved == null) return fallback;

		return new P3HashEntry(
				chooseRicherClassName(fallback.className, resolved.className),
				resolved.columns != null ? resolved.columns : fallback.columns,
				P3VariableEffectiveShape.mergeHashEntryMaps(fallback.nestedKeys, resolved.hashKeys),
				fallback.offset,
				null,
				resolved.sourceVarKey != null ? resolved.sourceVarKey : fallback.sourceVarKey,
				resolved.methodName != null ? resolved.methodName : fallback.methodName,
				resolved.targetClassName != null ? resolved.targetClassName : fallback.targetClassName,
				resolved.receiverVarKey != null ? resolved.receiverVarKey : fallback.receiverVarKey
		);
	}

	private static @Nullable P3ResolvedValue resolvePreviousLocalValue(
			@NotNull String sourceVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset,
			@NotNull Set<String> visited
	) {
		PreviousLocalValue resolved = resolvePreviousLocalValueRef(
				sourceVarKey,
				parsedVariables,
				ownerClass,
				ownerMethod,
				assignmentOffset,
				visited
		);
		return resolved != null ? resolved.value : null;
	}

	static @Nullable PreviousLocalValue resolvePreviousLocalValueRef(
			@NotNull String sourceVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset,
			@NotNull Set<String> visited
	) {
		return resolvePreviousLocalValueRef(
				sourceVarKey,
				parsedVariables,
				ownerClass,
				ownerMethod,
				assignmentOffset,
				visited,
				value -> value
		);
	}

	static @Nullable PreviousLocalValue resolvePreviousLocalValueRef(
			@NotNull String sourceVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset,
			@NotNull Set<String> visited,
			@NotNull java.util.function.Function<P3ResolvedValue, P3ResolvedValue> valueExpander
	) {
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		String decodedSourceVarKey = sourceRef.expressionOrLegacy();
		int sourceLookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
				? sourceRef.lookupOffset
				: assignmentOffset;
		String visitKey = decodedSourceVarKey + "\n" + sourceLookupOffset + "\n" + ownerClass + "\n" + ownerMethod;
		if (!visited.add(visitKey)) return null;

		if (sourceRef.kind == P3SourceRef.Kind.FOREACH_VALUE) {
			String rootVarKey = decodedSourceVarKey.substring(8);
			P3ResolvedValue value = resolvePreviousLocalForeachValue(
					rootVarKey, parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited);
			return value != null ? new PreviousLocalValue(value, -1, -1) : null;
		}

		if (sourceRef.kind == P3SourceRef.Kind.FOREACH_FIELD) {
			ForeachFieldSourceParts foreachField = parseForeachFieldSourceParts(decodedSourceVarKey);
			if (foreachField != null) {
				P3ResolvedValue value = resolvePreviousLocalForeachFieldValue(
						foreachField.rootVarKey, foreachField.fieldPath,
						parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited);
				return value != null ? new PreviousLocalValue(value, -1, -1) : null;
			}
		}

		LocalHashPathParts pathParts = parseLocalHashPathParts(decodedSourceVarKey);
		if (pathParts != null) {
			PreviousLocalValue root = resolvePreviousLocalValueRef(
					pathParts.rootVarKey, parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited,
					valueExpander);
			if (root == null) return null;
			P3ResolvedValue rootValue = expandResolvedValue(root.value, valueExpander);
			P3HashEntry entry = resolveHashPathEntry(rootValue, pathParts.fieldPath);
			if (entry == null) {
				if (pathParts.fieldPath.indexOf('.') < 0 && isResolvedObjectValue(rootValue)) {
					return new PreviousLocalValue(
							P3ResolvedValue.of(
									P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER,
									null,
									null,
									null,
									null,
									pathParts.fieldPath,
									rootValue.className,
									null
							),
							-1,
							-1
					);
				}
				return null;
			}
			return new PreviousLocalValue(hashEntryToResolvedValue(entry), entry.offset, entry.offset);
		}

		List<P3VariableFileIndex.VariableRecord> infos =
				parsedVariables instanceof ScopedVariableRecordLookup scopedLookup
						? scopedLookup.recordsFor(decodedSourceVarKey, ownerClass, ownerMethod)
						: parsedVariables.get(decodedSourceVarKey);
		if (infos == null || infos.isEmpty()) return null;

		P3VariableEffectiveShape shape = new P3VariableEffectiveShape(decodedSourceVarKey, false);
		for (P3VariableFileIndex.VariableRecord info : infos) {
			if (info.offset >= sourceLookupOffset) continue;
			if (!Objects.equals(info.ownerClass, ownerClass)) continue;
			if (!Objects.equals(info.ownerMethod, ownerMethod)) continue;
			shape.add(info);
		}

		P3ResolvedValue value = shape.toResolvedValue();
		if (value == null) return null;
		if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			PreviousLocalValue source = resolvePreviousLocalValueRef(
					value.sourceVarKey, parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited,
					valueExpander);
			if (source != null) {
				value = mergeResolvedValues(source.value, value);
			}
		}
		P3ResolvedValue resolved = resolvePreviousLocalHashSourceVars(value, parsedVariables, ownerClass, ownerMethod,
				sourceLookupOffset, visited);
		resolved = expandResolvedValue(resolved, valueExpander);
		return new PreviousLocalValue(
				resolved,
				shape.structuralVisible() != null ? shape.structuralVisible().offset : -1,
				shape.lastVisibleOffset()
		);
	}

	private static @Nullable P3ResolvedValue resolvePreviousLocalForeachValue(
			@NotNull String rootVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int sourceLookupOffset,
			@NotNull Set<String> visited
	) {
		P3ResolvedValue root = resolvePreviousLocalValue(
				rootVarKey, parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited);
		if (root == null) return null;

		Map<String, P3HashEntry> elementKeys = "table".equals(root.className)
				? P3VariableEffectiveShape.hashKeysFromColumns(root.columns)
				: P3VariableEffectiveShape.collectForeachElementKeys(root.hashKeys);
		if (elementKeys == null || elementKeys.isEmpty()) return null;

		return P3ResolvedValue.of(
				"hash",
				null,
				null,
				elementKeys,
				null,
				null,
				null,
				null
		);
	}

	private static @Nullable P3ResolvedValue resolvePreviousLocalForeachFieldValue(
			@NotNull String rootVarKey,
			@NotNull String fieldPath,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int sourceLookupOffset,
			@NotNull Set<String> visited
	) {
		P3ResolvedValue root = resolvePreviousLocalValue(
				rootVarKey, parsedVariables, ownerClass, ownerMethod, sourceLookupOffset, visited);
		if (root == null) return null;

		P3ResolvedValue field = resolveHashPathValue(root, fieldPath);
		if (field == null) return null;

		Map<String, P3HashEntry> elementKeys = P3VariableEffectiveShape.collectForeachElementKeys(field.hashKeys);
		if (elementKeys == null || elementKeys.isEmpty()) return null;

		return P3ResolvedValue.of(
				"hash",
				null,
				null,
				elementKeys,
				null,
				null,
				null,
				null
		);
	}

	private static @NotNull P3ResolvedValue resolvePreviousLocalHashSourceVars(
			@NotNull P3ResolvedValue value,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset,
			@NotNull Set<String> visited
	) {
		if (value.hashSourceVars == null || value.hashSourceVars.isEmpty()) return value;

		Map<String, P3HashEntry> merged = null;
		for (String hashSourceVar : value.hashSourceVars) {
			P3SourceRef sourceRef = P3SourceRef.fromLegacy(hashSourceVar);
			if (sourceRef.isHashOperation()) continue;
			int lookupOffset = sourceRef.isSnapshot() && sourceRef.lookupOffset >= 0
					? sourceRef.lookupOffset
					: assignmentOffset;
			P3ResolvedValue source = resolvePreviousLocalValue(
					hashSourceVar, parsedVariables, ownerClass, ownerMethod, lookupOffset, visited);
			if (source != null && source.hashKeys != null && !source.hashKeys.isEmpty()) {
				merged = P3VariableEffectiveShape.mergeHashEntryMaps(merged, source.hashKeys);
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

	private static @Nullable P3ResolvedValue resolveHashPathValue(
			@NotNull P3ResolvedValue root,
			@NotNull String fieldPath
	) {
		P3HashEntry currentEntry = resolveHashPathEntry(root, fieldPath);
		return currentEntry != null ? hashEntryToResolvedValue(currentEntry) : null;
	}

	static @Nullable P3HashEntry resolveHashPathEntry(
			@NotNull P3ResolvedValue root,
			@NotNull String fieldPath
	) {
		if (root.hashKeys == null || root.hashKeys.isEmpty()) return null;
		List<String> parts = P3VariableAccessExpression.parse(fieldPath).segments;
		Map<String, P3HashEntry> currentKeys = root.hashKeys;
		P3HashEntry currentEntry = null;
		for (int i = 0; i < parts.size(); i++) {
			String segment = parts.get(i);
			if (segment.isEmpty()) return null;
			currentEntry = P3VariableEffectiveShape.resolveHashEntry(currentKeys, segment);
			if (currentEntry == null) return null;
			if (i < parts.size() - 1) {
				currentKeys = currentEntry.nestedKeys;
				if (currentKeys == null || currentKeys.isEmpty()) return null;
			}
		}
		return currentEntry;
	}

	static @NotNull P3ResolvedValue hashEntryToResolvedValue(@NotNull P3HashEntry currentEntry) {
		String sourceVarKey = currentEntry.nestedKeys != null && !currentEntry.nestedKeys.isEmpty()
				? null
				: currentEntry.sourceVarKey;
		return P3ResolvedValue.of(
				currentEntry.className,
				currentEntry.columns,
				currentEntry.columnShape,
				sourceVarKey,
				currentEntry.nestedKeys,
				null,
				currentEntry.methodName,
				currentEntry.targetClassName,
				currentEntry.receiverVarKey
		);
	}

	private static boolean isResolvedObjectValue(@NotNull P3ResolvedValue value) {
		return !value.className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(value.className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(value.className);
	}

	private static @NotNull P3ResolvedValue expandResolvedValue(
			@NotNull P3ResolvedValue value,
			@NotNull java.util.function.Function<P3ResolvedValue, P3ResolvedValue> valueExpander
	) {
		P3ResolvedValue expanded = valueExpander.apply(value);
		return expanded != null ? expanded : value;
	}

	static final class PreviousLocalValue {
		final @NotNull P3ResolvedValue value;
		final int offset;
		final int lastVisibleOffset;

		private PreviousLocalValue(@NotNull P3ResolvedValue value, int offset, int lastVisibleOffset) {
			this.value = value;
			this.offset = offset;
			this.lastVisibleOffset = lastVisibleOffset;
		}
	}

	private static @NotNull P3ResolvedValue mergeResolvedValues(
			@NotNull P3ResolvedValue base,
			@NotNull P3ResolvedValue overlay
	) {
		return P3ResolvedValue.of(
				chooseRicherClassName(base.className, overlay.className),
				overlay.columns != null ? overlay.columns : base.columns,
				null,
				P3VariableEffectiveShape.mergeHashEntryMaps(base.hashKeys, overlay.hashKeys),
				mergeStringLists(base.hashSourceVars, overlay.hashSourceVars),
				overlay.methodName != null ? overlay.methodName : base.methodName,
				overlay.targetClassName != null ? overlay.targetClassName : base.targetClassName,
				overlay.receiverVarKey != null ? overlay.receiverVarKey : base.receiverVarKey
		);
	}

	private static @Nullable List<String> mergeStringLists(
			@Nullable List<String> base,
			@Nullable List<String> overlay
	) {
		if (base == null || base.isEmpty()) return overlay;
		if (overlay == null || overlay.isEmpty()) return base;
		List<String> result = new ArrayList<>(base);
		for (String value : overlay) {
			if (!result.contains(value)) result.add(value);
		}
		return result;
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

	static @Nullable LocalHashPathParts parseLocalHashPathParts(@NotNull String sourceVarKey) {
		if (P3SourceRef.fromLegacy(sourceVarKey).isForeachScoped()) return null;

		int rootEnd;
		if (sourceVarKey.startsWith("self.")) {
			rootEnd = findDotAfterIdentifier(sourceVarKey, 5);
		} else if (sourceVarKey.startsWith("MAIN:")) {
			rootEnd = findDotAfterIdentifier(sourceVarKey, 5);
		} else {
			rootEnd = findDotAfterIdentifier(sourceVarKey, 0);
		}
		if (rootEnd < 0 || rootEnd >= sourceVarKey.length() - 1) return null;

		return new LocalHashPathParts(sourceVarKey.substring(0, rootEnd), sourceVarKey.substring(rootEnd + 1));
	}

	private static @Nullable ForeachFieldSourceParts parseForeachFieldSourceParts(@NotNull String sourceVarKey) {
		String rest = sourceVarKey.substring("foreach_field:".length());
		int colonIdx;
		if (rest.startsWith("MAIN:")) {
			colonIdx = rest.indexOf(':', "MAIN:".length());
		} else {
			colonIdx = rest.indexOf(':');
		}
		if (colonIdx <= 0 || colonIdx >= rest.length() - 1) return null;
		return new ForeachFieldSourceParts(rest.substring(0, colonIdx), rest.substring(colonIdx + 1));
	}

	private static int findDotAfterIdentifier(@NotNull String text, int start) {
		if (start >= text.length()) return -1;
		int pos = start;
		while (pos < text.length() && isIdentChar(text.charAt(pos))) pos++;
		return pos < text.length() && text.charAt(pos) == '.' ? pos : -1;
	}

	static final class LocalHashPathParts {
		final @NotNull String rootVarKey;
		final @NotNull String fieldPath;

		private LocalHashPathParts(@NotNull String rootVarKey, @NotNull String fieldPath) {
			this.rootVarKey = rootVarKey;
			this.fieldPath = fieldPath;
		}
	}

	private static final class ForeachFieldSourceParts {
		final @NotNull String rootVarKey;
		final @NotNull String fieldPath;

		private ForeachFieldSourceParts(@NotNull String rootVarKey, @NotNull String fieldPath) {
			this.rootVarKey = rootVarKey;
			this.fieldPath = fieldPath;
		}
	}

	private static @NotNull Set<String> buildBuiltinObjectMethodNames() {
		Set<String> result = new HashSet<>();
		for (Parser3BuiltinMethods.CaretConstructor method : Parser3BuiltinMethods.getAllMethodsMeta()) {
			result.add(method.callable.name);
		}
		for (P3BuiltinEffectRegistry.BuiltinEffect effect : P3BuiltinEffectRegistry.all()) {
			result.add(effect.methodName);
		}
		return result;
	}

	private static boolean isDotChainObjectMethodRead(@NotNull List<String> dotChain) {
		return dotChain.size() > 1
				&& BUILTIN_OBJECT_METHOD_NAMES.contains(dotChain.get(dotChain.size() - 1));
	}

	private static @Nullable Map<String, P3HashEntry> wrapNestedMutationKeys(
			@NotNull List<String> chain,
			@NotNull List<Integer> chainOffsets,
			int lastIdx,
			@NotNull Map<String, P3HashEntry> leafKeys,
			@NotNull String leafClassName
	) {
		if (lastIdx <= 0 || leafKeys.isEmpty()) return null;
		P3HashEntry leafInfo = new P3HashEntry(leafClassName, null, leafKeys, chainOffsets.get(lastIdx - 1));
		for (int ci = lastIdx - 1; ci >= 1; ci--) {
			Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
			wrapper.put(chain.get(ci), leafInfo);
			leafInfo = new P3HashEntry("hash", null, wrapper, chainOffsets.get(ci - 1));
		}
		Map<String, P3HashEntry> addedKeys = new LinkedHashMap<>();
		addedKeys.put(chain.get(0), leafInfo);
		return addedKeys;
	}

	private static void registerSyntheticReadChain(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> result,
			@NotNull List<String> dotChain,
			@NotNull List<Integer> dotChainOffsets,
			@Nullable String prefix,
			@NotNull String varName,
			int dollarPos,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull String text
	) {
		if (dotChain.isEmpty()) return;

		Map<String, P3HashEntry> addedKeys = buildSyntheticReadChainKeys(dotChain, dotChainOffsets);
		String indexKey = P3VariableFileIndex.buildIndexKey(prefix, varName);
		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(dollarPos, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(dollarPos, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
		boolean isLocal = P3VariableFileIndex.computeIsLocal(prefix, varName, ownerClass, ownerMethodBoundary, text, classBoundaries);
		P3VariableFileIndex.VariableRecord addInfo = new P3VariableFileIndex.VariableRecord(
				dollarPos, "hash", ownerClass, ownerMethod,
				null, null, prefix, isLocal,
				null, null, addedKeys, null, true);

		if (DEBUG) System.out.println("[P3VarParser] " + indexKey + ".readChain=" + dotChain
				+ " → hash addedKeys=" + addedKeys.keySet());

		result.computeIfAbsent(indexKey, k -> new ArrayList<>()).add(addInfo);
		propagateSyntheticReadChainToIteratorSource(
				result,
				indexKey,
				dotChain,
				dotChainOffsets,
				dollarPos,
				ownerClass,
				ownerMethod,
				classBoundaries,
				methodBoundaries,
				text);
	}

	private static void propagateSyntheticReadChainToIteratorSource(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> result,
			@NotNull String iteratorVarKey,
			@NotNull List<String> dotChain,
			@NotNull List<Integer> dotChainOffsets,
			int dollarPos,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull String text
	) {
		P3VariableFileIndex.VariableRecord iterator = findPreviousIteratorBinding(
				result.get(iteratorVarKey), ownerClass, ownerMethod, dollarPos);
		if (iterator == null || iterator.sourceVarKey == null || iterator.sourceVarKey.isEmpty()) return;

		P3SourceRef sourceRef = P3SourceRef.fromLegacy(iterator.sourceVarKey);
		String sourceExpression = sourceRef.expressionOrLegacy();
		if (sourceRef.kind == P3SourceRef.Kind.FOREACH_VALUE) {
			String sourceRoot = sourceExpression.substring("foreach:".length());
			if (sourceRoot.equals(iteratorVarKey)) return;
			addIteratorElementReadChainToSource(
					result, sourceRoot, dotChain, dotChainOffsets, null, dollarPos,
					ownerClass, ownerMethod, classBoundaries, methodBoundaries, text);
			return;
		}
		if (sourceRef.kind == P3SourceRef.Kind.FOREACH_FIELD) {
			ForeachFieldSourceParts sourceParts = parseForeachFieldSourceParts(sourceExpression);
			if (sourceParts == null) return;
			if (sourceParts.rootVarKey.equals(iteratorVarKey)) return;
			addIteratorElementReadChainToSource(
					result, sourceParts.rootVarKey, dotChain, dotChainOffsets, sourceParts.fieldPath, dollarPos,
					ownerClass, ownerMethod, classBoundaries, methodBoundaries, text);
		}
	}

	private static @Nullable P3VariableFileIndex.VariableRecord findPreviousIteratorBinding(
			@Nullable List<P3VariableFileIndex.VariableRecord> records,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int dollarPos
	) {
		if (records == null || records.isEmpty()) return null;
		P3VariableFileIndex.VariableRecord result = null;
		for (P3VariableFileIndex.VariableRecord record : records) {
			if (record.offset >= dollarPos) continue;
			if (!Objects.equals(record.ownerClass, ownerClass)) continue;
			if (!Objects.equals(record.ownerMethod, ownerMethod)) continue;
			if (record.sourceVarKey == null || !P3SourceRef.fromLegacy(record.sourceVarKey).isForeachScoped()) continue;
			if (result == null || record.offset > result.offset) {
				result = record;
			}
		}
		return result;
	}

	private static void addIteratorElementReadChainToSource(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> result,
			@NotNull String sourceRoot,
			@NotNull List<String> dotChain,
			@NotNull List<Integer> dotChainOffsets,
			@Nullable String fieldPath,
			int dollarPos,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull String text
	) {
		Map<String, P3HashEntry> addedKeys = buildIteratorElementReadChainKeys(dotChain, dotChainOffsets, fieldPath, dollarPos);
		if (addedKeys.isEmpty()) return;

		VariableRootParts rootParts = splitVariableRoot(sourceRoot);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(dollarPos, methodBoundaries);
		boolean isLocal = P3VariableFileIndex.computeIsLocal(
				rootParts.prefix,
				rootParts.varName,
				ownerClass,
				ownerMethodBoundary,
				text,
				classBoundaries);

		P3VariableFileIndex.VariableRecord sourceInfo = new P3VariableFileIndex.VariableRecord(
				dollarPos,
				"hash",
				ownerClass,
				ownerMethod,
				null,
				null,
				rootParts.prefix,
				isLocal,
				null,
				null,
				addedKeys,
				null,
				true);
		result.computeIfAbsent(sourceRoot, k -> new ArrayList<>()).add(sourceInfo);

		if (DEBUG) System.out.println("[P3VarParser] foreach source " + sourceRoot
				+ (fieldPath != null ? "." + fieldPath : "")
				+ " element readChain=" + dotChain + " → keys=" + addedKeys.keySet());
	}

	private static @NotNull Map<String, P3HashEntry> buildIteratorElementReadChainKeys(
			@NotNull List<String> dotChain,
			@NotNull List<Integer> dotChainOffsets,
			@Nullable String fieldPath,
			int fallbackOffset
	) {
		Map<String, P3HashEntry> elementKeys = buildSyntheticReadChainKeys(dotChain, dotChainOffsets);
		Map<String, P3HashEntry> collectionKeys = new LinkedHashMap<>();
		collectionKeys.put("*", P3HashEntry.syntheticReadChain("hash", null, elementKeys, fallbackOffset));
		if (fieldPath == null || fieldPath.isEmpty()) {
			return collectionKeys;
		}
		return wrapFieldPathKeys(fieldPath, collectionKeys, fallbackOffset);
	}

	private static @NotNull Map<String, P3HashEntry> buildSyntheticReadChainKeys(
			@NotNull List<String> dotChain,
			@NotNull List<Integer> dotChainOffsets
	) {
		if (dotChain.isEmpty()) return new LinkedHashMap<>();
		int lastIdx = dotChain.size() - 1;
		P3HashEntry leafInfo = P3HashEntry.syntheticReadChain(
				P3VariableFileIndex.UNKNOWN_TYPE, null, null, dotChainOffsets.get(lastIdx));
		for (int ci = lastIdx; ci >= 1; ci--) {
			Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
			wrapper.put(dotChain.get(ci), leafInfo);
			leafInfo = P3HashEntry.syntheticReadChain(
					"hash", null, wrapper, dotChainOffsets.get(ci - 1));
		}
		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put(dotChain.get(0), leafInfo);
		return result;
	}

	private static @NotNull Map<String, P3HashEntry> wrapFieldPathKeys(
			@NotNull String fieldPath,
			@NotNull Map<String, P3HashEntry> leafKeys,
			int fallbackOffset
	) {
		P3HashEntry value = P3HashEntry.syntheticReadChain("hash", null, leafKeys, fallbackOffset);
		List<String> parts = splitSimpleDotPath(fieldPath);
		for (int i = parts.size() - 1; i >= 0; i--) {
			String part = parts.get(i);
			if (part.isEmpty()) continue;
			Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
			wrapper.put(part, value);
			value = P3HashEntry.syntheticReadChain("hash", null, wrapper, fallbackOffset);
		}
		return value.nestedKeys != null ? value.nestedKeys : new LinkedHashMap<>();
	}

	private static @NotNull List<String> splitSimpleDotPath(@NotNull String path) {
		List<String> result = new ArrayList<>();
		int start = 0;
		for (int pos = 0; pos <= path.length(); pos++) {
			if (pos == path.length() || path.charAt(pos) == '.') {
				result.add(path.substring(start, pos));
				start = pos + 1;
			}
		}
		return result;
	}

	private static @Nullable ReadChainHeadInfo parseReadChainHead(@NotNull String text, int dollarPos, int textLen) {
		int pos = dollarPos + 1;
		int chainLimit = textLen;
		int terminatorLimit = textLen;

		if (pos < textLen && text.charAt(pos) == '{') {
			int closeBrace = findMatchingBracket(text, pos, textLen, '{');
			if (closeBrace < 0) return null;
			pos++;
			chainLimit = closeBrace;
			terminatorLimit = closeBrace + 1;
		}

		String prefix = null;
		if (pos + 5 <= chainLimit && text.substring(pos, pos + 5).equals("self.")) {
			prefix = "self.";
			pos += 5;
		} else if (pos + 5 <= chainLimit && text.substring(pos, pos + 5).equals("MAIN:")) {
			prefix = "MAIN:";
			pos += 5;
		}

		int nameStart = pos;
		if (pos >= chainLimit) return null;
		char firstChar = text.charAt(pos);
		if (!Parser3IdentifierUtils.isIdentifierStart(firstChar)) return null;
		pos++;
		while (pos < chainLimit && isIdentChar(text.charAt(pos))) pos++;
		pos = extendRootNameThroughHyphensForAssignment(text, pos, chainLimit);
		String varName = text.substring(nameStart, pos);

		if (prefix == null && pos < chainLimit && text.charAt(pos) == ':') {
			int colonNameStart = pos + 1;
			if (colonNameStart < chainLimit && Parser3IdentifierUtils.isIdentifierStart(text.charAt(colonNameStart))) {
				int colonNameEnd = colonNameStart + 1;
				while (colonNameEnd < chainLimit && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(colonNameEnd))) colonNameEnd++;
				prefix = varName + ":";
				varName = text.substring(colonNameStart, colonNameEnd);
				pos = colonNameEnd;
			}
		}

		return new ReadChainHeadInfo(
				prefix,
				varName,
				pos,
				chainLimit,
				terminatorLimit
		);
	}

	private static int extendRootNameThroughHyphensForAssignment(
			@NotNull String text,
			int simpleNameEnd,
			int chainLimit
	) {
		if (simpleNameEnd >= chainLimit || text.charAt(simpleNameEnd) != '-') return simpleNameEnd;

		int extendedNameEnd = simpleNameEnd;
		while (extendedNameEnd < chainLimit
				&& Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(extendedNameEnd))) {
			extendedNameEnd++;
		}
		if (extendedNameEnd == simpleNameEnd || extendedNameEnd >= chainLimit) return simpleNameEnd;

		int next = extendedNameEnd;
		while (next < chainLimit && Character.isWhitespace(text.charAt(next))) next++;
		return next < chainLimit && isParser3ValueBracket(text.charAt(next))
				? extendedNameEnd
				: simpleNameEnd;
	}

	private static @Nullable DotChainSegmentInfo parseDotChainSegment(
			@NotNull String text,
			int segmentStart,
			int chainLimit,
			int textLen
	) {
		return parseDotChainSegment(text, segmentStart, chainLimit, textLen, null, null, null);
	}

	private static @Nullable DotChainSegmentInfo parseDotChainSegment(
			@NotNull String text,
			int segmentStart,
			int chainLimit,
			int textLen,
			@Nullable Map<String, String> staticScalarValues,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		if (segmentStart >= chainLimit) return null;

		char ch = text.charAt(segmentStart);
		if (ch == '[') {
			int closeBracket = findMatchingBracket(text, segmentStart, textLen, '[');
			if (closeBracket < 0 || closeBracket > chainLimit) return null;
			String literalKey = tryExtractLiteralBracketKey(text, segmentStart + 1, closeBracket);
			if (literalKey != null) {
				return new DotChainSegmentInfo(literalKey, segmentStart + 1, closeBracket, closeBracket + 1, P3SegmentAccessKind.STATIC_KEY);
			}
			String staticVariableKey = tryResolveStaticBracketVariableKey(
					text,
					segmentStart + 1,
					closeBracket,
					staticScalarValues,
					ownerClass,
					ownerMethod
			);
			if (staticVariableKey != null) {
				return new DotChainSegmentInfo(staticVariableKey, segmentStart + 1, closeBracket, closeBracket + 1, P3SegmentAccessKind.STATIC_KEY);
			}
			if (DEBUG) System.out.println("[P3VarParser] dot-chain dynamic key → wildcard *");
			return new DotChainSegmentInfo("*", segmentStart, closeBracket + 1, closeBracket + 1, P3SegmentAccessKind.DYNAMIC_KEY);
		}

		if (ch == '(' || ch == '{') {
			int dynClose = findMatchingBracket(text, segmentStart, textLen, ch);
			if (dynClose < 0 || dynClose > chainLimit) return null;
			if (DEBUG) System.out.println("[P3VarParser] dot-chain dynamic key → wildcard *");
			return new DotChainSegmentInfo("*", segmentStart, dynClose + 1, dynClose + 1, P3SegmentAccessKind.DYNAMIC_KEY);
		}

		if (!Parser3IdentifierUtils.isIdentifierStart(ch)) return null;
		int pos = segmentStart + 1;
		while (pos < chainLimit && Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(pos))) pos++;
		return new DotChainSegmentInfo(text.substring(segmentStart, pos), segmentStart, pos, pos, P3SegmentAccessKind.PROPERTY);
	}

	private static @Nullable String tryExtractLiteralBracketKey(@NotNull String text, int from, int to) {
		String key = text.substring(from, to).trim();
		if (key.isEmpty()) return null;

		for (int i = 0; i < key.length(); i++) {
			char ch = key.charAt(i);
			if (ch == '$' || ch == '^'
					|| ch == '[' || ch == ']'
					|| ch == '(' || ch == ')'
					|| ch == '{' || ch == '}'
					|| ch == ';'
					|| ch == '\n' || ch == '\r') {
				return null;
			}
		}

		return key;
	}

	private static @Nullable String tryResolveStaticBracketVariableKey(
			@NotNull String text,
			int from,
			int to,
			@Nullable Map<String, String> staticScalarValues,
			@Nullable String ownerClass,
			@Nullable String ownerMethod
	) {
		if (staticScalarValues == null) return null;

		String expression = text.substring(from, to).trim();
		if (!expression.startsWith("$")) return null;

		ReadChainHeadInfo readChainHead = parseReadChainHead(expression, 0, expression.length());
		if (readChainHead == null) return null;

		int pos = readChainHead.afterVarPos;
		while (pos < readChainHead.chainLimit && Character.isWhitespace(expression.charAt(pos))) pos++;
		if (pos != readChainHead.chainLimit) return null;

		String root = P3VariableFileIndex.buildIndexKey(readChainHead.prefix, readChainHead.varName);
		return staticScalarValues.get(staticScalarContextKey(ownerClass, ownerMethod, root));
	}

	private static @Nullable String tryExtractStaticScalarValue(@Nullable String valueContent) {
		if (valueContent == null) return null;
		String value = valueContent.trim();
		if (value.isEmpty()) return null;

		for (int i = 0; i < value.length(); i++) {
			char ch = value.charAt(i);
			if (ch == '$' || ch == '^'
					|| ch == '[' || ch == ']'
					|| ch == '(' || ch == ')'
					|| ch == '{' || ch == '}'
					|| ch == ';'
					|| ch == '\n' || ch == '\r') {
				return null;
			}
		}

		return value;
	}

	private static @NotNull String staticScalarContextKey(
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			@NotNull String root
	) {
		return Objects.toString(ownerClass, "") + '\u0001'
				+ Objects.toString(ownerMethod, "") + '\u0001'
				+ root;
	}

	private static boolean hasIteratorMethodParameters(
			@NotNull String text,
			int paramOpen,
			int len,
			@Nullable String methodName
	) {
		if (methodName == null || !isIteratorOperationMethod(methodName)) return false;
		if (paramOpen < 0 || paramOpen >= len || text.charAt(paramOpen) != '[') return false;
		int paramClose = findMatchingBracket(text, paramOpen, len, '[');
		if (paramClose <= paramOpen) return false;
		IteratorParameterInfo parameters = parseIteratorParameters(text, paramOpen + 1, paramClose);
		return parameters.keyParameterName != null || parameters.valueParameterName != null;
	}

	private static void registerIteratorParams(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> result,
			@NotNull String text,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			int paramOpen,
			int paramClose,
			int ownerOffset,
			@NotNull String valueSourceVarKey,
			@NotNull String debugContext,
			@NotNull Set<Integer> iteratorBindingParameterOffsets
	) {
		String paramContent = text.substring(paramOpen + 1, paramClose).trim();
		String[] params = paramContent.split(";", -1);
		if (params.length < 2) return;

		String keyParam = params[0].trim();
		String valueParam = params[1].trim();

		int keyOffset = paramOpen + 1;
		while (keyOffset < paramClose && Character.isWhitespace(text.charAt(keyOffset))) keyOffset++;
		int semicolonPos = text.indexOf(';', paramOpen + 1);
		if (semicolonPos < 0 || semicolonPos >= paramClose) return;
		int valueOffset = semicolonPos + 1;
		while (valueOffset < paramClose && Character.isWhitespace(text.charAt(valueOffset))) valueOffset++;

		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(ownerOffset, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(ownerOffset, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;

		if (!keyParam.isEmpty()
				&& iteratorBindingParameterOffsets.contains(keyOffset)) {
			boolean isLocalKey = P3VariableFileIndex.computeIsLocal(null, keyParam, ownerClass, ownerMethodBoundary, text, classBoundaries);
			P3VariableFileIndex.VariableRecord keyInfo = new P3VariableFileIndex.VariableRecord(
					keyOffset, P3VariableFileIndex.UNKNOWN_TYPE, ownerClass, ownerMethod,
					null, null, null, isLocalKey, null, null, null, null);
			result.computeIfAbsent(P3VariableFileIndex.buildIndexKey(null, keyParam), k -> new ArrayList<>()).add(keyInfo);
		}

		if (!valueParam.isEmpty()
				&& iteratorBindingParameterOffsets.contains(valueOffset)) {
			boolean isLocalVal = P3VariableFileIndex.computeIsLocal(null, valueParam, ownerClass, ownerMethodBoundary, text, classBoundaries);
			P3VariableFileIndex.VariableRecord valInfo = new P3VariableFileIndex.VariableRecord(
					valueOffset, P3VariableFileIndex.UNKNOWN_TYPE, ownerClass, ownerMethod,
					null, null, null, isLocalVal, null, valueSourceVarKey, null, null);
			String valIndexKey = P3VariableFileIndex.buildIndexKey(null, valueParam);
			result.computeIfAbsent(valIndexKey, k -> new ArrayList<>()).add(valInfo);

			if (DEBUG) System.out.println("[P3VarParser] " + debugContext
					+ " → key=" + keyParam + "(off=" + keyOffset + ")"
					+ " value=" + valIndexKey + "(off=" + valueOffset + ")"
					+ " source=" + valueSourceVarKey);
		}
	}

	// === Единая функция парсинга содержимого скобок ===

	/**
	 * ЕДИНСТВЕННЫЙ ИСТОЧНИК ИСТИНЫ для парсинга содержимого скобок.
	 *
	 * Вызывается для:
	 * - $var[...] — определение типа переменной
	 * - $.key[...] — определение типа значения ключа хеша (рекурсивно)
	 *
	 * Документация Parser3 (стр.41, Конструкции языка):
	 * $имя[$.ключ1[значение] $.ключ2[значение] ... $.ключN[значение]] — хеш-литерал
	 * $имя[^класс::конструктор[...]] — конструктор класса
	 *
	 * @param text полный текст файла
	 * @param openBracketPos позиция открывающей скобки [ или (
	 * @param textLen длина текста
	 * @return результат парсинга
	 */
	static @NotNull ParsedValue parseValueContent(
			@NotNull String text, int openBracketPos, int textLen) {

		char bracket = text.charAt(openBracketPos);
		if (bracket != '[' && bracket != '(' && bracket != '{') {
			return ParsedValue.unknown();
		}

		// Находим парную закрывающую скобку
		int closeBracket = findMatchingBracket(text, openBracketPos, textLen, bracket);
		if (closeBracket < 0) {
			return ParsedValue.unknown();
		}

		int from = openBracketPos + 1;
		int to = closeBracket;
		return parseValueContentRange(text, from, to, textLen, bracket, openBracketPos);
	}

	static @NotNull P3ResolvedValue parseArgumentResolvedValueContent(
			@NotNull String text,
			int from,
			int to,
			int textLen
	) {
		return toResolvedValue(parseArgumentValueContent(text, from, to, textLen));
	}

	static @NotNull P3ResolvedValue parseArgumentResolvedValueContent(
			@NotNull String text,
			@NotNull P3MethodCallArgumentSupport.ArgumentRange range
	) {
		if (range.openingBracket == '{') return P3ResolvedValue.of("junction", null, null, null, null, null, null);
		return parseArgumentResolvedValueContent(text, range.start, range.end, text.length());
	}

	static @NotNull ParsedValue parseArgumentValueContent(
			@NotNull String text,
			int from,
			int to,
			int textLen
	) {
		return parseValueContentRange(text, from, to, textLen, '[', from);
	}

	private static @NotNull ParsedValue parseValueContentRange(
			@NotNull String text,
			int from,
			int to,
			int textLen,
			char bracket,
			int sourceOffset
	) {
		// Пропускаем пробелы
		int pos = from;
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

		if (pos >= to) {
			return ParsedValue.unknown();
		}

		// === Проверяем массив-литерал: ; на верхнем уровне ===
		// Документация Parser3 (стр.42): $имя[значение1;значение2;...;значениеN]
		// Точка с запятой на верхнем уровне (вне вложенных скобок) → array
		// Проверяем ДО хеша, т.к. $arr[val;$.key[v]] — это массив, не хеш
		if (containsTopLevelSemicolon(text, from, to)) {
			// Парсим каждый элемент массива — определяем тип
			// Ключи hashKeys = "0", "1", "2"... → переиспользуем инфраструктуру хешей
			Map<String, P3HashEntry> elementTypes = parseArrayElements(text, from, to, textLen);
			if (DEBUG) System.out.println("[P3VarParser.parseValueContent] array literal"
					+ (elementTypes != null ? " elements=" + elementTypes.keySet() : ""));
					return new ParsedValue("array", null, null, elementTypes, null, null, null, null);
		}

		// === Проверяем хеш-литерал: наличие $.key где-нибудь в содержимом ===
		// Содержимое может начинаться с $varName или ^hash::create[...], а потом $.key[...]
		if (containsHashKey(text, from, to)) {
			HashParseResult hpr = parseHashKeys(text, from, to, textLen);
			if ((hpr.keys != null && !hpr.keys.isEmpty()) || (hpr.sourceVars != null && !hpr.sourceVars.isEmpty())) {
				Map<String, P3HashEntry> keys = hpr.keys != null ? hpr.keys : new LinkedHashMap<>();
				if (DEBUG) System.out.println("[P3VarParser.parseValueContent] hash literal, keys=" + keys.keySet()
						+ (hpr.sourceVars != null ? " sourceVars=" + hpr.sourceVars : ""));
				return ParsedValue.hash(keys, hpr.sourceVars);
			}
		}

		// === Проверяем вызов: ^ ===
		if (text.charAt(pos) == '^' && bracket == '[') {
			return parseCaretContent(text, pos, to, textLen, findAssignmentOffsetForValue(text, sourceOffset));
		}

		// === Проверяем ссылку на переменную: $varName как единственное содержимое ===
		// $copy[$original] / {$original} → тип copy = тип original (ленивый резолв через sourceVarKey).
		// В круглых скобках это скалярное выражение, оно не должно переносить hash-форму источника.
		if (text.charAt(pos) == '$') {
			String refVar = extractSoleVarReference(text, pos, to);
			if (refVar != null && bracket != '(') {
				if (DEBUG) System.out.println("[P3VarParser.parseValueContent] var reference → sourceVarKey=" + refVar);
				return new ParsedValue(P3VariableFileIndex.UNKNOWN_TYPE, null, refVar);
			}
		}

		if (bracket == '[' && (text.charAt(pos) == '<' || containsTemplateExpression(text, pos, to))) {
			// HTML или шаблон с Parser3-выражением без hash/array/call/reference-формы даёт строковое значение.
			return new ParsedValue("string");
		}

		return ParsedValue.unknown();
	}

	private static @NotNull ParsedValue parseValueContentWithPreviousLocalSources(
			@NotNull String text,
			int openBracketPos,
			int textLen,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset
	) {
		char bracket = text.charAt(openBracketPos);
		if (bracket != '[' && bracket != '(' && bracket != '{') {
			return ParsedValue.unknown();
		}

		int closeBracket = findMatchingBracket(text, openBracketPos, textLen, bracket);
		if (closeBracket < 0) {
			return ParsedValue.unknown();
		}

		int from = openBracketPos + 1;
		int to = closeBracket;
		if (!containsTopLevelSemicolon(text, from, to) && containsHashKey(text, from, to)) {
			HashParseResult hpr = parseHashKeys(
					text, from, to, textLen, parsedVariables, ownerClass, ownerMethod, assignmentOffset);
			if ((hpr.keys != null && !hpr.keys.isEmpty()) || (hpr.sourceVars != null && !hpr.sourceVars.isEmpty())) {
				Map<String, P3HashEntry> keys = hpr.keys != null ? hpr.keys : new LinkedHashMap<>();
				return ParsedValue.hash(keys, hpr.sourceVars);
			}
		}

		return parseValueContent(text, openBracketPos, textLen);
	}

	/**
	 * Парсит содержимое после ^ внутри скобок.
	 * Определяет тип: конструктор, статический метод, вызов метода, вызов метода объекта.
	 *
	 * @param text полный текст
	 * @param caretPos позиция символа ^
	 * @param to конец содержимого (позиция закрывающей скобки)
	 * @param textLen длина текста
	 */
	private static @NotNull ParsedValue parseCaretContent(
			@NotNull String text, int caretPos, int to, int textLen, int sourceSnapshotOffset) {

		int pos = caretPos + 1; // после ^
		// Пропускаем пробелы
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

		// Парсим имя после ^
		int callNameStart = pos;
		while (pos < to && isIdentChar(text.charAt(pos))) pos++;
		if (pos == callNameStart) {
			return ParsedValue.unknown();
		}
		String callName = text.substring(callNameStart, pos);

		// Пропускаем пробелы
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

		if (pos >= to) {
			return ParsedValue.unknown();
		}

		if (text.charAt(pos) == ':') {
			// :: или :
			pos++;
			boolean isDoubleColon = (pos < to && text.charAt(pos) == ':');
			if (isDoubleColon) pos++;

			if (isDoubleColon) {
				// ^ClassName:: — конструктор
				return parseConstructor(text, callName, callNameStart, pos, to, textLen);
			} else {
				// ^name:method — статический вызов (одно двоеточие)
				return parseStaticMethod(
						text, callName, callNameStart, pos, to, textLen, sourceSnapshotOffset);
			}
		} else if (text.charAt(pos) == '[' || text.charAt(pos) == '(' || text.charAt(pos) == '{') {
			// ^callName[ / ^callName( / ^callName{ — вызов метода
			boolean isBuiltin = ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(callName);
			boolean isSystemOp = P3VariableFileIndex.isSystemOperator(callName);

			if ("if".equals(callName)) {
				return parseIfResult(text, pos, to, textLen);
			}

			if (!isBuiltin && !isSystemOp) {
				// ^userMethod[...] — тип из документации
				return ParsedValue.methodCall(callName, null);
			}
		} else if (text.charAt(pos) == '.') {
			// ^varName.method[/(/{ — вызов метода объекта
			return parseChainedDotMethodCall(text, callName, pos, to, textLen, sourceSnapshotOffset);
		}

		return ParsedValue.unknown();
	}

	private static int findAssignmentOffsetForValue(@NotNull String text, int openBracketPos) {
		for (int pos = openBracketPos - 1; pos >= 0; pos--) {
			char ch = text.charAt(pos);
			if (ch == '$') return pos;
			if (ch == '\n' || ch == '\r' || ch == ';' || ch == '{' || ch == '}') break;
		}
		return openBracketPos;
	}

	/**
	 * Parser3-оператор ^if может сам быть значением: $a[^if(1){$.k[y]}{$.k[n]}].
	 * Для completion важно сохранить самую богатую hash-структуру из веток.
	 */
	private static @NotNull ParsedValue parseIfResult(
			@NotNull String text, int firstBracketPos, int to, int textLen) {
		int pos = firstBracketPos;
		Map<String, P3HashEntry> mergedKeys = new LinkedHashMap<>();
		List<String> mergedSourceVars = new ArrayList<>();
		boolean hasHashShape = false;

		while (pos < to) {
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= to) break;

			char ch = text.charAt(pos);
			if (ch == '(' || ch == '[') {
				int close = findMatchingBracket(text, pos, textLen, ch);
				if (close <= pos) break;
				pos = close + 1;
				continue;
			}

			if (ch != '{') break;

			ParsedValue branch = parseIfBranchValue(text, pos, textLen);
			if (branch.hashKeys != null || branch.sourceVarKey != null
					|| (branch.hashSourceVars != null && !branch.hashSourceVars.isEmpty())) {
				hasHashShape = true;
				if (branch.hashKeys != null) {
					mergedKeys = P3VariableEffectiveShape.mergeHashEntryMaps(mergedKeys, branch.hashKeys);
				}
				if (branch.sourceVarKey != null && !mergedSourceVars.contains(branch.sourceVarKey)) {
					mergedSourceVars.add(branch.sourceVarKey);
				}
				if (branch.hashSourceVars != null) {
					for (String sourceVar : branch.hashSourceVars) {
						if (!mergedSourceVars.contains(sourceVar)) {
							mergedSourceVars.add(sourceVar);
						}
					}
				}
			}

			int close = findMatchingBracket(text, pos, textLen, '{');
			if (close <= pos) break;
			pos = close + 1;
		}

		if (hasHashShape) {
			return ParsedValue.hash(mergedKeys, mergedSourceVars.isEmpty() ? null : mergedSourceVars);
		}
		return ParsedValue.unknown();
	}

	private static @NotNull ParsedValue parseIfBranchValue(
			@NotNull String text, int openBracePos, int textLen) {
		int closeBrace = findMatchingBracket(text, openBracePos, textLen, '{');
		if (closeBrace <= openBracePos) {
			return ParsedValue.unknown();
		}

		if (containsHashKey(text, openBracePos + 1, closeBrace)) {
			HashParseResult hpr = parseHashKeys(text, openBracePos + 1, closeBrace, textLen);
			if ((hpr.keys != null && !hpr.keys.isEmpty()) || (hpr.sourceVars != null && !hpr.sourceVars.isEmpty())) {
				Map<String, P3HashEntry> keys = hpr.keys != null ? hpr.keys : new LinkedHashMap<>();
				return ParsedValue.hash(keys, hpr.sourceVars);
			}
		}

		return parseValueContent(text, openBracePos, textLen);
	}

	/**
	 * Парсит конструктор: ^ClassName::create[...] / ^ClassName::sql{...}
	 */
	private static @NotNull ParsedValue parseConstructor(
			@NotNull String text, @NotNull String className, int classNameStart,
			int afterDoubleColon, int to, int textLen) {

		// Пропускаем пробелы
		int pos = afterDoubleColon;
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

		// Парсим имя метода конструктора (create, sql, etc.)
		int ctorStart = pos;
		while (pos < to && isIdentChar(text.charAt(pos))) pos++;
		String ctorName = text.substring(ctorStart, pos);

		// Для hash::create/sql — проверяем содержимое
		if ("hash".equals(className)) {
			if (!isKnownBuiltinConstructor(className, ctorName)) {
				return ParsedValue.unknown();
			}
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

			// ^hash::sql{select id, name, value} — первая колонка = ключ, остальные = поля значения
			// Документация: https://www.parser.ru/docs/lang/hashsql.htm
			if ("sql".equals(ctorName) && pos < to && text.charAt(pos) == '{') {
				int closeBrace = findMatchingBracket(text, pos, textLen, '{');
				if (closeBrace > pos) {
					String sqlContent = text.substring(pos + 1, closeBrace);
					List<String> columns = P3VariableFileIndex.parseSqlSelectColumns(sqlContent);
					if (columns != null && columns.size() >= 2) {
						// Первая колонка — ключ хеша, остальные — поля значения (вложенный хеш)
						Map<String, P3HashEntry> nestedKeys = new LinkedHashMap<>();
						for (int ci = 1; ci < columns.size(); ci++) {
							nestedKeys.put(columns.get(ci), sqlColumnHashEntry(sqlContent, pos + 1, columns.get(ci)));
						}
						// Wildcard ключ "*" — для любого ключа хеша
						Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
						hashKeys.put("*", new P3HashEntry("hash", null, nestedKeys));
						if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^hash::sql → wildcard keys, nested=" + nestedKeys.keySet());
						return ParsedValue.hash(hashKeys, null);
					}
				}
				return new ParsedValue("hash");
			}

			if (pos < to && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
				// ^hash::create[...] — рекурсивно парсим содержимое
				ParsedValue inner = parseValueContent(text, pos, textLen);
				if (inner.hashKeys != null || (inner.hashSourceVars != null && !inner.hashSourceVars.isEmpty())) {
					if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^hash::create → hash"
							+ (inner.hashKeys != null ? " keys=" + inner.hashKeys.keySet() : "")
							+ (inner.hashSourceVars != null ? " sourceVars=" + inner.hashSourceVars : ""));
					Map<String, P3HashEntry> keys = inner.hashKeys != null ? inner.hashKeys : new LinkedHashMap<>();
					return ParsedValue.hash(keys, inner.hashSourceVars);
				}
				if (inner.sourceVarKey != null && !inner.sourceVarKey.isEmpty()) {
					if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^hash::create[$var] sourceVar=" + inner.sourceVarKey);
					return ParsedValue.hash(new LinkedHashMap<>(), List.of(inner.sourceVarKey));
				}
				// Fallback: содержимое = $varName (копирование хеша)
				// Документация: ^hash::create[$существующий_хеш] — копия
				int innerOpen = pos;
				int innerClose = findMatchingBracket(text, innerOpen, textLen, text.charAt(innerOpen));
				if (innerClose > innerOpen) {
					List<String> sourceVars = extractVarReferences(text, innerOpen + 1, innerClose);
					if (sourceVars != null && !sourceVars.isEmpty()) {
						if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^hash::create[$var] sourceVars=" + sourceVars);
						return ParsedValue.hash(new LinkedHashMap<>(), sourceVars);
					}
				}
			}
			// ^hash::create[] — пустой хеш (без ключей)
			return new ParsedValue("hash");
		}

		// Для array::create, array::copy, array::sql
		// Документация: ^array::create[эл1;эл2;...], ^array::copy[$существующий_массив]
		// https://www.parser.ru/docs/lang/arraysql.htm — ^array::sql{select id, name, value}
		if ("array".equals(className)) {
			if (!isKnownBuiltinConstructor(className, ctorName)) {
				return ParsedValue.unknown();
			}
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

			// ^array::sql{select id, name, value} — все колонки = поля каждого элемента
			if ("sql".equals(ctorName) && pos < to && text.charAt(pos) == '{') {
				int closeBrace = findMatchingBracket(text, pos, textLen, '{');
				if (closeBrace > pos) {
					String sqlContent = text.substring(pos + 1, closeBrace);
					List<String> columns = P3VariableFileIndex.parseSqlSelectColumns(sqlContent);
					if (columns != null && !columns.isEmpty()) {
						// Все колонки — поля каждого элемента массива (вложенный хеш)
						Map<String, P3HashEntry> nestedKeys = new LinkedHashMap<>();
						for (String col : columns) {
							nestedKeys.put(col, sqlColumnHashEntry(sqlContent, pos + 1, col));
						}
						// Wildcard ключ "*" — для любого индекса массива
						Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
						hashKeys.put("*", new P3HashEntry("hash", null, nestedKeys));
						if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^array::sql → wildcard keys, nested=" + nestedKeys.keySet());
						return new ParsedValue("array", null, null, hashKeys, null, null, null, null);
					}
				}
				return new ParsedValue("array");
			}

			if (pos < to && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
				// Рекурсивно парсим содержимое — может быть массив-литерал или $varName
				ParsedValue inner = parseValueContent(text, pos, textLen);
				if ("array".equals(inner.className)) {
					// ^array::create[val1;val2] — элементы уже распарсены
					return inner;
				}
				if (inner.hashKeys != null || (inner.hashSourceVars != null && !inner.hashSourceVars.isEmpty())) {
					// ^array::copy[ $.1[a] $.2[b] ] — hash-литерал задаёт ключи массива.
					return new ParsedValue("array", null, null,
							inner.hashKeys != null ? inner.hashKeys : new LinkedHashMap<>(),
							inner.hashSourceVars, null, null, null);
				}
				if (inner.sourceVarKey != null) {
					// ^array::copy[$arr] → sourceVarKey для ленивого резолва
					if (DEBUG) System.out.println("[P3VarParser.parseConstructor] ^array::copy → sourceVarKey=" + inner.sourceVarKey);
					return new ParsedValue("array", null, inner.sourceVarKey);
				}
			}
			return new ParsedValue("array");
		}

		// Парсим колонки для table
		List<String> columns = null;
		String sourceVarKey = null;
		if ("table".equals(className)) {
			if (!isKnownBuiltinConstructor(className, ctorName)) {
				return ParsedValue.unknown();
			}
			P3VariableFileIndex.ColumnsResult cr =
					P3VariableFileIndex.extractTableColumnsResult(text, classNameStart);
			columns = cr.columns;
			sourceVarKey = cr.sourceVarKey;
		}

		String builtinReturnType = P3VariableFileIndex.getBuiltinConstructorReturnType(className, ctorName);
		if (builtinReturnType != null) {
			return new ParsedValue(builtinReturnType, columns, sourceVarKey);
		}
		if (Parser3BuiltinMethods.isBuiltinClass(className) && !isKnownBuiltinConstructor(className, ctorName)) {
			return ParsedValue.unknown();
		}

		return new ParsedValue(className, columns, sourceVarKey);
	}

	private static boolean isKnownBuiltinConstructor(@NotNull String className, @NotNull String constructorName) {
		if (!Parser3BuiltinMethods.isBuiltinClass(className)) return false;
		for (Parser3BuiltinMethods.BuiltinCallable constructor : Parser3BuiltinMethods.getConstructorsForClass(className)) {
			if (constructor.name.equals(constructorName)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull P3HashEntry sqlColumnHashEntry(
			@NotNull String sqlContent,
			int sqlContentOffset,
			@NotNull String columnName
	) {
		int columnOffset = findSqlColumnOffset(sqlContent, columnName);
		return new P3HashEntry(
				"string",
				null,
				null,
				columnOffset >= 0 ? sqlContentOffset + columnOffset : -1);
	}

	private static int findSqlColumnOffset(@NotNull String sqlContent, @NotNull String columnName) {
		if (columnName.isEmpty()) return -1;
		int from = 0;
		while (from < sqlContent.length()) {
			int occurrence = sqlContent.indexOf(columnName, from);
			if (occurrence < 0) return -1;
			int end = occurrence + columnName.length();
			if (isSqlColumnNameBoundary(sqlContent, occurrence - 1)
					&& isSqlColumnNameBoundary(sqlContent, end)) {
				return occurrence;
			}
			from = occurrence + 1;
		}
		return -1;
	}

	private static boolean isSqlColumnNameBoundary(@NotNull String text, int offset) {
		if (offset < 0 || offset >= text.length()) return true;
		char ch = text.charAt(offset);
		return !(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-');
	}

	/**
	 * Парсит статический метод: ^ClassName:method[...]
	 */
	private static @NotNull ParsedValue parseStaticMethod(
			@NotNull String text, @NotNull String callName, int callNameStart,
			int afterColon, int to, int textLen, int sourceSnapshotOffset) {

		// Пропускаем пробелы
		int pos = afterColon;
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

		// Парсим имя метода
		int methodStart = pos;
		while (pos < to && (isIdentChar(text.charAt(pos)) || text.charAt(pos) == '-')) pos++;
		String methodName = (pos > methodStart) ? text.substring(methodStart, pos) : null;

		if (methodName == null) {
			return ParsedValue.unknown();
		}

		int afterMethod = pos;
		while (afterMethod < to && Character.isWhitespace(text.charAt(afterMethod))) afterMethod++;
		if (afterMethod < to && text.charAt(afterMethod) == '.') {
			// ^Class:field.method[]: Class:field является receiver-ом, а не вызовом field.
			return parseChainedDotMethodCall(
					text,
					callName + ":" + methodName,
					afterMethod,
					to,
					textLen,
					sourceSnapshotOffset);
		}

		boolean isBuiltin = ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(callName);

		if (isBuiltin) {
			// ^builtinClass:method — статический метод встроенного класса
			String returnType = P3VariableFileIndex.getStaticMethodReturnType(callName, methodName);
			if (returnType != null) {
				List<String> columns = null;
				String columnShape = null;
				String sourceVarKey = null;
				if ("table".equals(returnType)) {
					// Тот же порядок, что и в файловом индексе:
					// сначала фиксированные документированные колонки builtin-метода,
					// затем разбор аргументов только для table:* вызовов.
					columns = P3VariableFileIndex.getStaticMethodReturnColumns(callName, methodName);
					columnShape = P3VariableFileIndex.getStaticMethodReturnColumnShape(callName, methodName);
					if (columns == null && "table".equalsIgnoreCase(callName)) {
						P3VariableFileIndex.ColumnsResult cr =
								P3VariableFileIndex.extractTableColumnsResult(text, callNameStart);
						columns = cr.columns;
						sourceVarKey = cr.sourceVarKey;
					}
				}
				return new ParsedValue(returnType, columns, columnShape, sourceVarKey);
			}
			// returnType == null — не знаем тип
		} else {
			// ^UserClass:method — статический вызов пользовательского класса.
			// Имя класса в Parser3 может быть и в нижнем регистре, поэтому не
			// ограничиваемся эвристикой "с заглавной буквы".
			return ParsedValue.methodCall(methodName, callName);
		}

		return ParsedValue.unknown();
	}

	/**
	 * Парсит вызов метода объекта: ^varName.method[...]
	 * Обрабатывает select/sort (сохранение типа table) и split (новая table).
	 */
	private static @NotNull ParsedValue parseDotMethodCall(
			@NotNull String text, @NotNull String varName,
			int dotPos, int to, int textLen, int sourceSnapshotOffset) {

		int pos = dotPos + 1; // после .
		int dotMethodStart = pos;
		while (pos < to && isIdentChar(text.charAt(pos))) pos++;
		if (pos == dotMethodStart) {
			return ParsedValue.unknown();
		}

		String dotMethod = text.substring(dotMethodStart, pos);

		// Пропускаем пробелы
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= to || (text.charAt(pos) != '[' && text.charAt(pos) != '(' && text.charAt(pos) != '{')) {
			return ParsedValue.unknown();
		}

		if ("hash".equals(dotMethod) && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
			String valueMode = extractTableHashValueMode(text, pos, textLen);
			Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
			return new ParsedValue("hash", null, null, hashKeys,
					java.util.Collections.singletonList(buildTableOperationSource("hash", varName, valueMode)),
					null, null, null);
		} else if ("array".equals(dotMethod) && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
			String valueMode = extractTableArrayValueMode(text, pos, textLen);
			Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
			return new ParsedValue("array", null, null, hashKeys,
					java.util.Collections.singletonList(buildTableOperationSource("array", varName, valueMode)),
					null, null, null);
		} else if ("left".equals(dotMethod) || "mid".equals(dotMethod)
				|| "right".equals(dotMethod) || "reverse".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → array, sourceVarKey=" + varName);
			return new ParsedValue("array", null,
					P3VariableEffectiveShape.encodeHashSourceAtOffset(varName, sourceSnapshotOffset));
		} else if ("select".equals(dotMethod) || "sort".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → source-preserving, sourceVarKey=" + varName);
			return new ParsedValue(P3VariableFileIndex.UNKNOWN_TYPE, null,
					P3VariableEffectiveShape.encodeHashSourceAtOffset(varName, sourceSnapshotOffset));
		} else if ("compact".equals(dotMethod) || "delete".equals(dotMethod)
				|| "remove".equals(dotMethod) || "add".equals(dotMethod)
				|| "append".equals(dotMethod) || "insert".equals(dotMethod)
				|| "join".equals(dotMethod) || "set".equals(dotMethod)
				|| "push".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → array mutation result, sourceVarKey=" + varName);
			return new ParsedValue("array", null,
					P3VariableEffectiveShape.encodeHashSourceAtOffset(varName, sourceSnapshotOffset));
		} else if ("pop".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".pop → value, sourceVarKey=" + varName + ".*");
			return new ParsedValue(P3VariableFileIndex.UNKNOWN_TYPE, null,
					P3VariableEffectiveShape.encodeHashSourceAtOffset(varName + ".*", sourceSnapshotOffset));
		} else if ("count".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".count → int");
			return new ParsedValue("int");
		} else if ("contains".equals(dotMethod)) {
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".contains → bool");
			return new ParsedValue("bool");
		} else if ("keys".equals(dotMethod) || "_keys".equals(dotMethod)) {
			String columnName = extractFirstTextParameter(text, pos, textLen, "key");
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → table, columns=" + columnName);
			return new ParsedValue("table", java.util.Collections.singletonList(columnName), null);
		} else if ("union".equals(dotMethod) || "intersection".equals(dotMethod)) {
			String argVar = extractFirstVarParameter(text, pos, textLen);
			if (argVar != null) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → hashop arg=" + argVar);
				return new ParsedValue("hash", null, buildHashOperationSource(dotMethod, varName, argVar));
			}
			return new ParsedValue("hash", null, buildHashOperationSource("copy", varName, null));
		} else if ("at".equals(dotMethod)) {
			String returnMode = extractHashAtReturnMode(text, pos, textLen);
			if ("key".equals(returnMode)) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".at → string key");
				return new ParsedValue("string");
			}
			if ("hash".equals(returnMode)) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".at → hash, sourceVarKey=" + varName);
				return new ParsedValue("hash", null,
						P3VariableEffectiveShape.encodeHashSourceAtOffset(varName, sourceSnapshotOffset));
			}
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".at → value, sourceVarKey=" + varName + ".*");
			return new ParsedValue(P3VariableFileIndex.UNKNOWN_TYPE, null,
					P3VariableEffectiveShape.encodeHashSourceAtOffset(varName + ".*", sourceSnapshotOffset));
		} else if ("split".equals(dotMethod)) {
			// ^str.split[разделитель;опции;имя_столбца] → table (или array при опции "a")
			// Опции: h = первый элемент — заголовок (колонки неизвестны), a = вернуть array
			String options = null;
			String columnName = "piece";
			boolean columnsKnown = true;
			if (text.charAt(pos) == '[') {
				int closePos = findMatchingBracket(text, pos, textLen, '[');
				if (closePos > pos) {
					String content = text.substring(pos + 1, closePos);
					String[] splitParams = splitSemicolonsTopLevel(content);
					if (splitParams.length >= 2) {
						options = splitParams[1].trim();
					}
					if (splitParams.length >= 3) {
						String customName = splitParams[2].trim();
						if (!customName.isEmpty()) {
							String resolvedName = resolveSimpleTextParameter(text, customName, sourceSnapshotOffset);
							if (resolvedName != null && !resolvedName.isEmpty()) {
								columnName = resolvedName;
							} else {
								columnsKnown = false;
							}
						}
					}
				}
			}
			// Опция "a" → array
			if (options != null && options.contains("a")) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".split → array (option a)");
				return new ParsedValue("array");
			}
			// Опция "h" → колонки неизвестны (заголовок из данных)
			if (options != null && options.contains("h")) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".split → table, no columns (option h)");
				return new ParsedValue("table", null, null);
			}
			if (!columnsKnown) {
				if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".split → table, dynamic column");
				return new ParsedValue("table", null, null);
			}
			List<String> columns = java.util.Collections.singletonList(columnName);
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".split → table, columns=" + columns);
			return new ParsedValue("table", columns, null);
		} else if ("columns".equals(dotMethod)) {
			// ^list.columns[] → table с колонкой "column"
			// ^list.columns[xxx] → table с колонкой "xxx"
			String colName = "column";
			if (text.charAt(pos) == '[') {
				int closePos = findMatchingBracket(text, pos, textLen, '[');
				if (closePos > pos) {
					String content = text.substring(pos + 1, closePos).trim();
					if (!content.isEmpty()) {
						colName = content;
					}
				}
			}
			List<String> cols = java.util.Collections.singletonList(colName);
			if (DEBUG) System.out.println("[P3VarParser] ^" + varName + ".columns → table, columns=" + cols);
			return new ParsedValue("table", cols, null);
		}

		// === Пользовательские шаблоны SQL: ^oSql.hash{SQL}, ^oSql.array{SQL}, ^oSql.table{SQL} ===
		// Обрабатываем их только если префикс явно разрешён в настройках SQL injection.
		if (text.charAt(pos) == '{' && isConfiguredUserSqlInjection(varName, dotMethod)) {
			int closeBrace = findMatchingBracket(text, pos, textLen, '{');
			if (closeBrace > pos) {
				String sqlContent = text.substring(pos + 1, closeBrace);
				List<String> sqlColumns = P3VariableFileIndex.parseSqlSelectColumns(sqlContent);

				if (dotMethod.contains("hash")) {
					// ^oSql.hash{SELECT id, name, value} — как ^hash::sql{}
					if (sqlColumns != null && sqlColumns.size() >= 2) {
						Map<String, P3HashEntry> nestedKeys = new LinkedHashMap<>();
						for (int ci = 1; ci < sqlColumns.size(); ci++) {
							nestedKeys.put(sqlColumns.get(ci), sqlColumnHashEntry(sqlContent, pos + 1, sqlColumns.get(ci)));
						}
						Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
						hashKeys.put("*", new P3HashEntry("hash", null, nestedKeys));
						if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → hash wildcard, nested=" + nestedKeys.keySet());
						return ParsedValue.hash(hashKeys, null);
					}
					return new ParsedValue("hash");
				} else if (dotMethod.contains("array")) {
					// ^oSql.array{SELECT id, name, value} — как ^array::sql{}
					if (sqlColumns != null && !sqlColumns.isEmpty()) {
						Map<String, P3HashEntry> nestedKeys = new LinkedHashMap<>();
						for (String col : sqlColumns) {
							nestedKeys.put(col, sqlColumnHashEntry(sqlContent, pos + 1, col));
						}
						Map<String, P3HashEntry> hashKeys = new LinkedHashMap<>();
						hashKeys.put("*", new P3HashEntry("hash", null, nestedKeys));
						if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → array wildcard, nested=" + nestedKeys.keySet());
						return new ParsedValue("array", null, null, hashKeys, null, null, null, null);
					}
					return new ParsedValue("array");
				} else if (dotMethod.contains("table")) {
					// ^oSql.table{SELECT name, value} — как ^table::sql{}
					if (DEBUG) System.out.println("[P3VarParser] ^" + varName + "." + dotMethod + " → table, columns=" + sqlColumns);
					return new ParsedValue("table", sqlColumns, null);
				}
			}
		}

		return ParsedValue.objectMethodCall(dotMethod, varName);
	}

	private static @NotNull String extractHashAtReturnMode(@NotNull String text, int openPos, int textLen) {
		if (openPos < 0 || openPos >= textLen) return "value";
		char open = text.charAt(openPos);
		if (open != '[' && open != '(') return "value";

		int closePos = findMatchingBracket(text, openPos, textLen, open);
		if (closePos <= openPos) return "value";

		String content = text.substring(openPos + 1, closePos);
		String[] params = splitSemicolonsTopLevel(content);
		if (params.length < 2) return "value";

		String mode = params[1].trim().toLowerCase(java.util.Locale.ROOT);
		if ("key".equals(mode) || "hash".equals(mode)) {
			return mode;
		}
		return "value";
	}

	private static @NotNull String buildHashOperationSource(
			@NotNull String operation,
			@NotNull String selfVar,
			@Nullable String argVar
	) {
		return "hashop\n" + operation + "\n" + selfVar + "\n" + (argVar != null ? argVar : "");
	}

	private static @NotNull String buildTableOperationSource(
			@NotNull String operation,
			@NotNull String tableVar,
			@NotNull String valueMode
	) {
		return "tableop\n" + operation + "\n" + tableVar + "\n" + valueMode;
	}

	private static @NotNull String extractTableHashValueMode(
			@NotNull String text,
			int firstOpenPos,
			int textLen
	) {
		int firstClose = findMatchingBracket(text, firstOpenPos, textLen, text.charAt(firstOpenPos));
		if (firstClose <= firstOpenPos) return "row";
		int pos = firstClose + 1;
		while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos < textLen && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
			String valueColumn = extractFirstTextParameter(text, pos, textLen, "");
			if (!valueColumn.isEmpty() && valueColumn.indexOf('$') < 0 && valueColumn.indexOf('^') < 0) {
				return "scalar";
			}
		}
		return "row";
	}

	private static @NotNull String extractTableArrayValueMode(
			@NotNull String text,
			int openPos,
			int textLen
	) {
		String valueColumn = extractFirstTextParameter(text, openPos, textLen, "");
		if (!valueColumn.isEmpty() && valueColumn.indexOf('$') < 0 && valueColumn.indexOf('^') < 0) {
			return "scalar";
		}
		return "row";
	}

	private static @Nullable String extractFirstVarParameter(@NotNull String text, int openPos, int textLen) {
		if (openPos < 0 || openPos >= textLen) return null;
		char open = text.charAt(openPos);
		if (open != '[' && open != '(' && open != '{') return null;
		int closePos = findMatchingBracket(text, openPos, textLen, open);
		if (closePos <= openPos) return null;

		String content = text.substring(openPos + 1, closePos);
		String[] params = splitSemicolonsTopLevel(content);
		if (params.length == 0) return null;

		String first = params[0].trim();
		if (!first.startsWith("$") || first.length() < 2) return null;
		String varRef = first.substring(1);
		for (int i = 0; i < varRef.length(); i++) {
			char ch = varRef.charAt(i);
			if (!Character.isLetterOrDigit(ch) && ch != '_' && ch != '.' && ch != ':') {
				return null;
			}
		}
		return varRef;
	}

	private static @NotNull String extractFirstTextParameter(
			@NotNull String text,
			int openPos,
			int textLen,
			@NotNull String defaultValue
	) {
		if (openPos < 0 || openPos >= textLen) return defaultValue;
		char open = text.charAt(openPos);
		if (open != '[' && open != '(' && open != '{') return defaultValue;
		int closePos = findMatchingBracket(text, openPos, textLen, open);
		if (closePos <= openPos) return defaultValue;

		String content = text.substring(openPos + 1, closePos);
		String[] params = splitSemicolonsTopLevel(content);
		if (params.length == 0) return defaultValue;
		String first = params[0].trim();
		return first.isEmpty() ? defaultValue : first;
	}

	private static @Nullable String resolveSimpleTextParameter(
			@NotNull String text,
			@NotNull String raw,
			int beforeOffset
	) {
		String trimmed = raw.trim();
		if (trimmed.isEmpty()) return null;
		if (!trimmed.startsWith("$")) {
			return isSimpleColumnName(trimmed) ? trimmed : null;
		}

		String varName = extractSoleVarReference(trimmed, 0, trimmed.length());
		if (varName == null || varName.contains(".") || varName.contains(":")) {
			return null;
		}
		return resolveSimpleStringAssignmentBefore(text, varName, beforeOffset);
	}

	private static @Nullable String resolveSimpleStringAssignmentBefore(
			@NotNull String text,
			@NotNull String varName,
			int beforeOffset
	) {
		String needle = "$" + varName + "[";
		int searchFrom = Math.min(Math.max(beforeOffset, 0), text.length());
		while (searchFrom > 0) {
			int start = text.lastIndexOf(needle, searchFrom - 1);
			if (start < 0) return null;
			int openPos = start + 1 + varName.length();
			int closePos = findMatchingBracket(text, openPos, searchFrom, '[');
			if (closePos > openPos) {
				String value = text.substring(openPos + 1, closePos).trim();
				return isSimpleColumnName(value) ? value : null;
			}
			searchFrom = start;
		}
		return null;
	}

	private static @Nullable P3ParserOperation parseReturnOperation(
			@NotNull String text,
			int caretPos,
			int len,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries
	) {
		int wordStart = caretPos + 1;
		if (!matchesCaretWord(text, wordStart, len, "return")) return null;
		int valueOpen = skipWhitespace(text, wordStart + "return".length());
		if (valueOpen >= len || !isParser3ValueBracket(text.charAt(valueOpen))) return null;
		int valueClose = findMatchingBracket(text, valueOpen, len, text.charAt(valueOpen));
		if (valueClose < 0) return null;

		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(caretPos, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(caretPos, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;
		String valueContent = text.substring(valueOpen + 1, valueClose).trim();

		return new P3AssignmentOperation(
				"$result",
				"result",
				List.of("result"),
				List.of(caretPos),
				List.of(caretPos + "^return".length()),
				List.of(P3SegmentAccessKind.ROOT),
				caretPos,
				valueClose + 1,
				ownerClass,
				ownerMethod,
				valueContent,
				extractOperationValueShape(valueContent)
		);
	}

	private static boolean isSimpleColumnName(@NotNull String value) {
		if (value.isEmpty()) return false;
		if (!Parser3IdentifierUtils.isIdentifierStart(value.charAt(0))) return false;
		for (int i = 1; i < value.length(); i++) {
			if (!isIdentChar(value.charAt(i))) return false;
		}
		return true;
	}

	private static @Nullable Map<String, P3HashEntry> extractHashRenameMutationKeys(
			@NotNull String text,
			int openPos,
			int textLen
	) {
		if (openPos < 0 || openPos >= textLen || text.charAt(openPos) != '[') return null;
		int closePos = findMatchingBracket(text, openPos, textLen, '[');
		if (closePos <= openPos) return null;
		String content = text.substring(openPos + 1, closePos);

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		if (containsHashKey(text, openPos + 1, closePos)) {
			HashParseResult hpr = parseHashKeys(text, openPos + 1, closePos, textLen);
			if (hpr.keys != null) {
				java.util.Set<String> producedTargets = new java.util.HashSet<>();
				for (Map.Entry<String, P3HashEntry> entry : hpr.keys.entrySet()) {
					String oldKey = entry.getKey();
					if (producedTargets.contains(oldKey)) {
						continue;
					}
					String newKey = extractLiteralValueFromHashEntry(content, oldKey);
					if (newKey != null && newKey.isEmpty()) {
						result.put(oldKey, deletedHashEntry());
					} else if (newKey != null) {
						result.put(newKey, renamedHashEntry(oldKey));
						result.put(oldKey, deletedHashEntry());
						producedTargets.add(newKey);
					}
				}
			}
		} else {
			String[] params = splitSemicolonsTopLevel(content);
			if (params.length >= 2) {
				String oldKey = params[0].trim();
				String newKey = params[1].trim();
				if (!oldKey.isEmpty() && newKey.isEmpty()) {
					result.put(oldKey, deletedHashEntry());
				} else if (!oldKey.isEmpty()) {
					result.put(newKey, renamedHashEntry(oldKey));
					result.put(oldKey, deletedHashEntry());
				}
			}
		}

		return result.isEmpty() ? null : result;
	}

	private static boolean isHashMutatingMethod(@NotNull String methodName) {
		return "add".equals(methodName) || "rename".equals(methodName) || "sub".equals(methodName);
	}

	private static boolean isReceiverOnlyValueMethod(@NotNull String methodName) {
		return "trim".equals(methodName);
	}

	private static boolean containsTemplateExpression(@NotNull String text, int from, int to) {
		for (int i = from; i < to; i++) {
			char ch = text.charAt(i);
			if (ch == '^' || ch == '$') return true;
		}
		return false;
	}

	private static boolean isRootHashMutatingMethod(@NotNull String methodName) {
		return isHashMutatingMethod(methodName)
				|| "join".equals(methodName)
				|| "create".equals(methodName)
				|| "copy".equals(methodName)
				|| "delete".equals(methodName)
				|| "remove".equals(methodName)
				|| "set".equals(methodName);
	}

	private static boolean isArrayMutatingMethod(@NotNull String methodName) {
		return isArrayValueMutatingMethod(methodName)
				|| isArrayMergeMutatingMethod(methodName)
				|| "compact".equals(methodName)
				|| "delete".equals(methodName)
				|| "remove".equals(methodName)
				|| "sort".equals(methodName);
	}

	private static boolean isArrayValueMutatingMethod(@NotNull String methodName) {
		return "append".equals(methodName)
				|| "insert".equals(methodName)
				|| "push".equals(methodName)
				|| "set".equals(methodName);
	}

	private static boolean isArrayMergeMutatingMethod(@NotNull String methodName) {
		return "add".equals(methodName) || "join".equals(methodName);
	}

	private static int findArrayValueMutationBracket(
			@NotNull String text,
			int methodBracketPos,
			int textLen,
			@NotNull String methodName
	) {
		if ("insert".equals(methodName) || "set".equals(methodName)) {
			int closePos = findMatchingBracket(text, methodBracketPos, textLen, text.charAt(methodBracketPos));
			if (closePos <= methodBracketPos) return -1;
			int pos = closePos + 1;
			while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos < textLen && (text.charAt(pos) == '[' || text.charAt(pos) == '(')) {
				return pos;
			}
			if ("set".equals(methodName) && text.charAt(methodBracketPos) == '[') {
				return methodBracketPos;
			}
			return -1;
		}
		return methodBracketPos;
	}

	private static @NotNull ParsedValue resolveArrayMergeSourceValue(
			@NotNull ParsedValue value,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset
	) {
		if (value.sourceVarKey == null || value.sourceVarKey.isEmpty()) return value;
		P3ResolvedValue resolved = resolvePreviousLocalValue(
				value.sourceVarKey, parsedVariables, ownerClass, ownerMethod, assignmentOffset, new HashSet<>());
		if (resolved == null) return value;
		return new ParsedValue(
				resolved.className,
				resolved.columns,
				resolved.sourceVarKey != null ? resolved.sourceVarKey : value.sourceVarKey,
				resolved.hashKeys,
				resolved.hashSourceVars,
				resolved.methodName,
				resolved.targetClassName,
				resolved.receiverVarKey
		);
	}

	private static @Nullable Map<String, P3HashEntry> extractArrayValueMutationKeys(
			@NotNull ParsedValue value,
			int offset
	) {
		P3HashEntry elementInfo = null;
		if ("array".equals(value.className) && value.hashKeys != null && !value.hashKeys.isEmpty()) {
			elementInfo = mergeArrayElementInfos(value.hashKeys);
		} else if (value.hashKeys != null && !value.hashKeys.isEmpty()) {
			elementInfo = new P3HashEntry("hash", null, value.hashKeys, offset);
		} else if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			elementInfo = new P3HashEntry(
					P3VariableFileIndex.UNKNOWN_TYPE, null, null, offset,
					value.sourceVarKey, null, null, null);
		}
		if (elementInfo == null) return null;

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put("*", elementInfo);
		return result;
	}

	private static @Nullable Map<String, P3HashEntry> extractArrayMergeMutationKeys(
			@NotNull ParsedValue value,
			int offset
	) {
		if (value.hashKeys != null && !value.hashKeys.isEmpty()) {
			Map<String, P3HashEntry> result = new LinkedHashMap<>(value.hashKeys);
			P3HashEntry elementInfo = mergeArrayElementInfos(value.hashKeys);
			if (elementInfo != null) {
				result.put("*", elementInfo);
			}
			return result;
		} else if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			P3HashEntry elementInfo = new P3HashEntry(
					P3VariableFileIndex.UNKNOWN_TYPE, null, null, offset,
					value.sourceVarKey + ".*", null, null, null);
			Map<String, P3HashEntry> result = new LinkedHashMap<>();
			result.put("*", elementInfo);
			return result;
		}
		return null;
	}

	private static @Nullable Map<String, P3HashEntry> extractArraySetMutationKeys(
			@NotNull String text,
			int keyOpenPos,
			int textLen,
			@NotNull ParsedValue value,
			int offset
	) {
		String key = extractFirstTextParameter(text, keyOpenPos, textLen, "");
		if (key.isEmpty() || key.indexOf('$') >= 0 || key.indexOf('^') >= 0) return null;

		boolean hasSeparateValue = hasFollowingValueBracket(text, keyOpenPos, textLen);
		P3HashEntry keyInfo = hasSeparateValue
				? toP3HashEntry(value, offset)
				: new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, offset);
		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put(key, keyInfo);
		Map<String, P3HashEntry> valueKeys = hasSeparateValue ? extractArrayValueMutationKeys(value, offset) : null;
		if (valueKeys != null) {
			result = P3VariableEffectiveShape.mergeHashEntryMaps(result, valueKeys);
		}
		return result;
	}

	private static boolean hasFollowingValueBracket(@NotNull String text, int keyOpenPos, int textLen) {
		int closePos = findMatchingBracket(text, keyOpenPos, textLen, text.charAt(keyOpenPos));
		if (closePos <= keyOpenPos) return false;
		int pos = closePos + 1;
		while (pos < textLen && Character.isWhitespace(text.charAt(pos))) pos++;
		return pos < textLen && (text.charAt(pos) == '[' || text.charAt(pos) == '(');
	}

	private static @NotNull P3HashEntry toP3HashEntry(@NotNull ParsedValue value, int offset) {
		if (value.hashKeys != null && !value.hashKeys.isEmpty()) {
			return new P3HashEntry("hash", null, value.hashKeys, offset);
		}
		if (value.sourceVarKey != null && !value.sourceVarKey.isEmpty()) {
			return new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, offset,
					value.sourceVarKey, value.methodName, value.targetClassName, value.receiverVarKey);
		}
		return new P3HashEntry(value.className, value.columns, null, offset,
				value.methodName, value.targetClassName, value.receiverVarKey);
	}

	private static @Nullable P3HashEntry mergeArrayElementInfos(@NotNull Map<String, P3HashEntry> arrayKeys) {
		P3HashEntry merged = null;
		for (Map.Entry<String, P3HashEntry> entry : arrayKeys.entrySet()) {
			String key = entry.getKey();
			if ("count".equals(key)) continue;
			P3HashEntry value = entry.getValue();
			P3HashEntry candidate = "*".equals(key) ? value : arrayElementInfoFromExplicitIndex(value);
			if (candidate == null) continue;
			merged = merged == null ? candidate : P3VariableEffectiveShape.mergeP3HashEntry(merged, candidate);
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

	private static @Nullable Map<String, P3HashEntry> extractSingleDeleteMutationKey(
			@NotNull String text,
			int openPos,
			int textLen
	) {
		String key = extractFirstTextParameter(text, openPos, textLen, "");
		if (key.isEmpty() || key.indexOf('$') >= 0 || key.indexOf('^') >= 0 || key.indexOf(';') >= 0) return null;

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put(key, deletedHashEntry());
		return result;
	}

	private static @Nullable Map<String, P3HashEntry> extractSingleSetMutationKey(
			@NotNull String text,
			int openPos,
			int textLen
	) {
		String key = extractFirstTextParameter(text, openPos, textLen, "");
		if (key.isEmpty() || key.indexOf('$') >= 0 || key.indexOf('^') >= 0 || key.indexOf(';') >= 0) return null;

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put(key, new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE));
		return result;
	}

	private static @Nullable Map<String, P3HashEntry> extractNestedHashMutationKeys(
			@NotNull String text,
			int openPos,
			int textLen,
			@NotNull String methodName,
			@NotNull List<String> chain,
			@NotNull List<Integer> chainOffsets
	) {
		int lastIdx = chain.size() - 1;
		if (lastIdx < 1) return null;

		Map<String, P3HashEntry> leafKeys;
		if ("rename".equals(methodName)) {
			leafKeys = extractHashRenameMutationKeys(text, openPos, textLen);
		} else if ("sub".equals(methodName)) {
			leafKeys = extractHashDeleteMutationKeys(text, openPos, textLen);
		} else {
			ParsedValue addPv = parseValueContent(text, openPos, textLen);
			leafKeys = addPv.hashKeys;
		}
		if (leafKeys == null || leafKeys.isEmpty()) return null;

		P3HashEntry leafInfo = new P3HashEntry("hash", null, leafKeys, chainOffsets.get(lastIdx - 1));
		for (int ci = lastIdx - 1; ci >= 1; ci--) {
			Map<String, P3HashEntry> wrapper = new LinkedHashMap<>();
			wrapper.put(chain.get(ci), leafInfo);
			leafInfo = new P3HashEntry("hash", null, wrapper, chainOffsets.get(ci - 1));
		}

		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		result.put(chain.get(0), leafInfo);
		return result;
	}

	private static @Nullable Map<String, P3HashEntry> extractHashDeleteMutationKeys(
			@NotNull String text,
			int openPos,
			int textLen
	) {
		ParsedValue pv = parseValueContent(text, openPos, textLen);
		if (pv.hashKeys == null || pv.hashKeys.isEmpty()) return null;
		return deletedHashEntriesForKeys(pv.hashKeys);
	}

	private static @NotNull Map<String, P3HashEntry> deletedHashEntriesForKeys(
			@NotNull Map<String, P3HashEntry> keys
	) {
		Map<String, P3HashEntry> result = new LinkedHashMap<>();
		for (String key : keys.keySet()) {
			result.put(key, deletedHashEntry());
		}
		return result;
	}

	private static @Nullable String extractLiteralValueFromHashEntry(@NotNull String content, @NotNull String key) {
		String needle = "$." + key;
		int idx = content.indexOf(needle);
		if (idx < 0) return null;
		int pos = idx + needle.length();
		while (pos < content.length() && Character.isWhitespace(content.charAt(pos))) pos++;
		if (pos >= content.length()) return null;
		char open = content.charAt(pos);
		if (open != '[' && open != '(' && open != '{') return null;
		int close = findMatchingBracket(content, pos, content.length(), open);
		if (close <= pos) return null;
		String value = content.substring(pos + 1, close).trim();
		if (value.indexOf('$') >= 0 || value.indexOf('^') >= 0 || value.indexOf(';') >= 0) return null;
		return value;
	}

	static boolean isDeletedHashEntry(@Nullable P3HashEntry entry) {
		return entry != null && "__deleted__".equals(entry.className);
	}

	static boolean isRenamedHashEntry(@Nullable P3HashEntry entry) {
		return entry != null && entry.className.startsWith("__rename__:");
	}

	static @Nullable String getRenamedHashSource(@NotNull P3HashEntry entry) {
		return isRenamedHashEntry(entry) ? entry.className.substring("__rename__:".length()) : null;
	}

	private static @NotNull P3HashEntry deletedHashEntry() {
		return new P3HashEntry("__deleted__");
	}

	private static @NotNull P3HashEntry renamedHashEntry(@NotNull String oldKey) {
		return new P3HashEntry("__rename__:" + oldKey);
	}

	private static boolean isConfiguredUserSqlInjection(@NotNull String varName, @NotNull String dotMethod) {
		return Parser3SqlInjectionSupport.matchesConfiguredPrefix("^" + varName + "." + dotMethod);
	}

	/**
	 * Результат парсинга хеш-литерала: ключи + переменные-источники.
	 */
	private static @NotNull ParsedValue parseChainedDotMethodCall(
			@NotNull String text,
			@NotNull String rootVarName,
			int firstDotPos,
			int to,
			int textLen,
			int sourceSnapshotOffset
	) {
		String sourceVarName = rootVarName;
		int methodDotPos = firstDotPos;
		int pos = firstDotPos;

		while (pos < to && text.charAt(pos) == '.') {
			int segStart = pos + 1;
			int segEnd;
			boolean dynamicSegment = false;
			if (segStart < to && (text.charAt(segStart) == '['
					|| text.charAt(segStart) == '('
					|| text.charAt(segStart) == '{')) {
				char open = text.charAt(segStart);
				int close = findMatchingBracket(text, segStart, to, open);
				if (close < 0) return ParsedValue.unknown();
				segEnd = close + 1;
				dynamicSegment = true;
			} else {
				segEnd = segStart;
				while (segEnd < to && isIdentChar(text.charAt(segEnd))) segEnd++;
				if (segEnd == segStart) return ParsedValue.unknown();
			}

			int afterSegment = segEnd;
			while (afterSegment < to && Character.isWhitespace(text.charAt(afterSegment))) afterSegment++;

			if (afterSegment < to && text.charAt(afterSegment) == '.') {
				sourceVarName = sourceVarName + "." + text.substring(segStart, segEnd);
				methodDotPos = afterSegment;
				pos = afterSegment;
				continue;
			}

			if (!dynamicSegment && afterSegment < to
					&& (text.charAt(afterSegment) == '['
					|| text.charAt(afterSegment) == '('
					|| text.charAt(afterSegment) == '{')) {
				return parseDotMethodCall(text, sourceVarName, methodDotPos, to, textLen, sourceSnapshotOffset);
			}

			return ParsedValue.unknown();
		}

		return ParsedValue.unknown();
	}

	private static final class HashParseResult {
		final @Nullable Map<String, P3HashEntry> keys;
		final @Nullable List<String> sourceVars;
		HashParseResult(@Nullable Map<String, P3HashEntry> keys, @Nullable List<String> sourceVars) {
			this.keys = keys;
			this.sourceVars = sourceVars;
		}
	}

	/**
	 * Проверяет что содержимое скобок — единственная ссылка на переменную: $varName.
	 * Возвращает имя переменной (с учётом prefix self./MAIN:), или null если не подходит.
	 * Не матчит: $. (хеш-ключ), несколько переменных, текст с пробелами между.
	 */
	private static @Nullable String extractSoleVarReference(@NotNull String text, int from, int to) {
		int pos = from;
		// Пропускаем пробелы
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= to || text.charAt(pos) != '$') return null;
		pos++; // после $
		if (pos >= to) return null;

		// Пропускаем prefix: self. или MAIN:
		String prefix = "";
		if (pos + 5 <= to && text.substring(pos, pos + 5).equals("self.")) {
			prefix = "self.";
			pos += 5;
		} else if (pos + 5 <= to && text.substring(pos, pos + 5).equals("MAIN:")) {
			prefix = "MAIN:";
			pos += 5;
		}

		// $.key — это хеш, не ссылка
		if (pos < to && text.charAt(pos) == '.') return null;

		// Парсим имя (и опциональную цепочку точек: $data.key1, $data.[key], $data.[$key])
		if (pos >= to || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(pos))) return null;
		int nameStart = pos;
		while (pos < to && isIdentChar(text.charAt(pos))) pos++;
		StringBuilder varName = new StringBuilder(text.substring(nameStart, pos));

		// $Class:field и $status:rusage — такая же ссылка-источник, как $data.key.
		if (pos < to && text.charAt(pos) == ':') {
			int colonNameStart = pos + 1;
			if (colonNameStart >= to || !Parser3IdentifierUtils.isIdentifierStart(text.charAt(colonNameStart))) {
				return null;
			}
			int colonNameEnd = colonNameStart + 1;
			while (colonNameEnd < to
					&& Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(colonNameEnd))) {
				colonNameEnd++;
			}
			varName.append(':').append(text, colonNameStart, colonNameEnd);
			pos = colonNameEnd;
		}

		// Разрешаем цепочку точек: $data.key1, $arr.0, $data.[literal], $data.[$dynamic]
		while (pos < to && text.charAt(pos) == '.') {
			pos++; // пропускаем точку
			DotChainSegmentInfo segment = parseDotChainSegment(text, pos, to, text.length());
			if (segment == null) return null;
			varName.append('.').append(segment.keyName);
			pos = segment.nextPos;
		}

		// После имени — только пробелы до конца
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos != to) return null; // есть ещё что-то — не чистая ссылка

		return prefix + varName;
	}

	/**
	 * Извлекает ссылки на переменные ($varName) из диапазона текста.
	 * Пропускает $.key (хеш-ключи) — ищем только $varName без точки.
	 */
	private static @Nullable List<String> extractVarReferences(@NotNull String text, int from, int to) {
		List<String> refs = null;
		int pos = from;
		while (pos < to) {
			while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
			if (pos >= to) break;
			if (text.charAt(pos) == '$' && pos + 1 < to && text.charAt(pos + 1) != '.' && isIdentChar(text.charAt(pos + 1))) {
				VariableReferenceRead reference = readSourceVarKeyAtDollar(text, pos, to);
				pos = reference.nextPos;
				if (!reference.varKey.isEmpty()) {
					if (refs == null) refs = new ArrayList<>();
					refs.add(reference.varKey);
				}
			} else {
				pos++;
			}
		}
		return refs;
	}

	/**
	 * Быстрая проверка: содержит ли диапазон текста хеш-ключ ($.key[).
	 * Нужна чтобы не вызывать parseHashKeys для обычных присваиваний.
	 */
	private static boolean containsHashKey(@NotNull String text, int from, int to) {
		int depth = 0;
		for (int i = from; i < to - 1; i++) {
			char c = text.charAt(i);
			if (c == '[' || c == '(' || c == '{') {
				depth++;
			} else if (c == ']' || c == ')' || c == '}') {
				depth--;
			} else if (c == '$' && depth == 0 && text.charAt(i + 1) == '.') {
				return true;
			}
		}
		return false;
	}

	/**
	 * Проверяет наличие ; на верхнем уровне (вне вложенных скобок).
	 * Документация Parser3: $имя[значение1;значение2;...;значениеN] — массив.
	 */
	private static boolean containsTopLevelSemicolon(@NotNull String text, int from, int to) {
		return findTopLevelValueSemicolon(text, from, to) >= 0;
	}

	private static int findTopLevelValueSemicolon(@NotNull String text, int from, int to) {
		int squareDepth = 0;
		int roundDepth = 0;
		int curlyDepth = 0;
		for (int i = from; i < to; i++) {
			char c = text.charAt(i);
			if (isEscapedByCaret(text, i)) continue;
			if (c == '[') {
				squareDepth++;
			} else if (c == ']') {
				if (squareDepth > 0) squareDepth--;
			} else if (c == '(') {
				roundDepth++;
			} else if (c == ')') {
				if (roundDepth > 0) roundDepth--;
			} else if (c == '{') {
				curlyDepth++;
			} else if (c == '}') {
				if (curlyDepth > 0) curlyDepth--;
			} else if (c == ';' && squareDepth == 0 && roundDepth == 0 && curlyDepth == 0) {
				return i;
			}
		}
		return -1;
	}

	// === Парсинг массив-литералов ===

	/**
	 * Парсит элементы массив-литерала, определяя тип каждого элемента.
	 * Документация Parser3 (стр.42): $имя[значение1;значение2;...;значениеN]
	 *
	 * Разбивает по ; на верхнем уровне (вне вложенных скобок).
	 * Для каждого элемента определяет тип через анализ содержимого.
	 * Возвращает Map с ключами "0", "1", "2"... — переиспользуем инфраструктуру hashKeys.
	 *
	 * @return Map индекс → P3HashEntry, или null если нет типизированных элементов
	 */
	private static @Nullable Map<String, P3HashEntry> parseArrayElements(
			@NotNull String text, int from, int to, int textLen) {
		Map<String, P3HashEntry> elements = new LinkedHashMap<>();
		int elementIndex = 0;
		int elementStart = from;
		int separator;
		while ((separator = findTopLevelValueSemicolon(text, elementStart, to)) >= 0) {
			P3HashEntry info = analyzeArrayElement(text, elementStart, separator, textLen);
			if (info.offset < 0) info = info.withOffset(elementStart);
			elements.put(String.valueOf(elementIndex), info);
			elementIndex++;
			elementStart = separator + 1;
		}

		P3HashEntry info = analyzeArrayElement(text, elementStart, to, textLen);
		if (info.offset < 0) info = info.withOffset(elementStart);
		elements.put(String.valueOf(elementIndex), info);

		return elements.isEmpty() ? null : elements;
	}

	/**
	 * Анализирует один элемент массива и определяет его тип.
	 * Переиспользует parseValueContent через создание "виртуальных скобок".
	 */
	private static @NotNull P3HashEntry analyzeArrayElement(
			@NotNull String text, int from, int to, int textLen) {
		// Пропускаем пробелы
		int pos = from;
		while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
		if (pos >= to) {
			return new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE);
		}

		// Проверяем хеш-литерал: $.key[...]
		if (text.charAt(pos) == '$' && pos + 1 < to && text.charAt(pos + 1) == '.') {
			HashParseResult hpr = parseHashKeys(text, from, to, textLen);
			if (hpr.keys != null && !hpr.keys.isEmpty()) {
				return new P3HashEntry("hash", null, hpr.keys);
			}
		}

		// Проверяем вызов: ^class::constructor или ^method
		if (text.charAt(pos) == '^') {
			ParsedValue pv = parseCaretContent(text, pos, to, textLen, from);
			return parsedValueToHashEntry(pv);
		}

		return new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE);
	}

	// === Парсинг хеш-литералов ===

	/**
	 * Парсит ключи хеш-литерала.
	 * Вход: содержимое между [ и ] хеша, т.е. "$.key1[val1] $.key2[val2]"
	 * РЕКУРСИВНО вызывает parseValueContent() для значений ключей.
	 *
	 * Документация Parser3 (стр.41, Конструкции языка, Хеш):
	 * $имя[$.ключ1[значение] $.ключ2[значение] ... $.ключN[значение]]
	 * Хеш позволяет создавать многомерные структуры (hash of hash).
	 *
	 * @param text полный текст файла
	 * @param from начало содержимого (после открывающей [)
	 * @param to конец содержимого (перед закрывающей ])
	 * @param textLen полная длина текста
	 * @return Map ключ → P3HashEntry, или null если не удалось распарсить
	 */
	private static @NotNull HashParseResult parseHashKeys(
			@NotNull String text, int from, int to, int textLen) {
		return parseHashKeys(text, from, to, textLen, null, null, null, -1);
	}

	private static @NotNull HashParseResult parseHashKeys(
			@NotNull String text,
			int from,
			int to,
			int textLen,
			@Nullable Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int assignmentOffset
	) {
		Map<String, P3HashEntry> keys = new LinkedHashMap<>();
		List<String> sourceVars = null;
		int pos = from;

		while (pos < to) {
			// Пропускаем пробелы, комментарии (# до конца строки) и ^rem{...}
			while (pos < to) {
				while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
				if (pos < to && text.charAt(pos) == '#') {
					// Комментарий — пропускаем до конца строки
					while (pos < to && text.charAt(pos) != '\n') pos++;
				} else if (pos + 4 <= to && text.charAt(pos) == '^'
						&& text.charAt(pos + 1) == 'r' && text.charAt(pos + 2) == 'e' && text.charAt(pos + 3) == 'm') {
					// ^rem{...} / ^rem[...] / ^rem(...)
					int afterRem = pos + 4;
					if (afterRem < to) {
						char remBracket = text.charAt(afterRem);
						if (remBracket == '{' || remBracket == '[' || remBracket == '(') {
							int end = findMatchingBracket(text, afterRem, textLen, remBracket);
							if (end != -1) {
								pos = end + 1;
								continue;
							}
						}
					}
					break;
				} else {
					break;
				}
			}
			if (pos >= to) break;

			if (text.charAt(pos) == '$' && pos + 1 < to) {
				if (text.charAt(pos + 1) == '.') {
					// $.key[ — ключ хеша
					pos += 2; // после $.

					// Парсим имя ключа
					DotChainSegmentInfo keySegment = parseDotChainSegment(text, pos, to, textLen);
					if (keySegment == null) {
						pos++;
						continue;
					}
					String keyName = keySegment.keyName;
					int keyStart = keySegment.keyOffset;
					pos = keySegment.nextPos;

					// Ожидаем [ или (
					while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;
					if (pos >= to) {
						keys.put(keyName, new P3HashEntry(P3VariableFileIndex.UNKNOWN_TYPE, null, null, keyStart));
						break;
					}

					char keyBracket = text.charAt(pos);
					if (keyBracket == '[' || keyBracket == '(' || keyBracket == '{') {
						// ЕДИНАЯ ФУНКЦИЯ — парсим содержимое скобок
						ParsedValue pv = parsedVariables != null
								? parseValueContentWithPreviousLocalSources(
										text, pos, textLen, parsedVariables, ownerClass, ownerMethod, assignmentOffset)
								: parseValueContent(text, pos, textLen);
						P3HashEntry entryInfo = parsedValueToHashEntry(
								pv,
								keyStart,
								ownerClass,
								assignmentOffset >= 0 ? assignmentOffset : keyStart);
						if (parsedVariables != null) {
							entryInfo = enrichHashEntryFromPreviousLocalSource(
									entryInfo, pv, parsedVariables, ownerClass, ownerMethod, assignmentOffset);
						}

						if (DEBUG) System.out.println("[P3VarParser.parseHashKeys] key=" + keyName + " → " + entryInfo);
						keys.put(keyName, entryInfo);

						int closePos = findMatchingBracket(text, pos, textLen, keyBracket);
						if (closePos < 0) break;
						pos = closePos + 1;
					} else {
						break;
					}
				} else if (isIdentChar(text.charAt(pos + 1))) {
					// $varName / $var.key — ссылка на другой хеш (наследование ключей)
					// Документация: ^hash::create[$существующий_хеш] — копирование
					VariableReferenceRead reference = readSourceVarKeyAtDollar(text, pos, to);
					String refVarName = reference.varKey;
					pos = reference.nextPos;
					if (sourceVars == null) sourceVars = new ArrayList<>();
					sourceVars.add(refVarName);
					if (DEBUG) System.out.println("[P3VarParser.parseHashKeys] sourceVar=" + refVarName);
				} else {
					pos++;
				}
			} else if (text.charAt(pos) == '^') {
				// ^hash::create[$var] — извлекаем $var как sourceVar
				// Другие вызовы — просто пропускаем
				int caretPos = pos;
				pos++; // после ^
				int nameStart = pos;
				while (pos < to && isIdentChar(text.charAt(pos))) pos++;
				String caretName = (pos > nameStart) ? text.substring(nameStart, pos) : "";

				// Пропускаем ::methodName или :methodName
				while (pos < to && (text.charAt(pos) == ':' || isIdentChar(text.charAt(pos)))) pos++;
				while (pos < to && Character.isWhitespace(text.charAt(pos))) pos++;

				if (pos < to && (text.charAt(pos) == '[' || text.charAt(pos) == '(' || text.charAt(pos) == '{')) {
					char callBracket = text.charAt(pos);
					int closePos = findMatchingBracket(text, pos, textLen, callBracket);
					if (closePos > 0) {
						// Если это ^hash::create[...] — ищем $varName внутри
						if ("hash".equals(caretName) && callBracket == '[') {
							int inner = pos + 1;
							while (inner < closePos && Character.isWhitespace(text.charAt(inner))) inner++;
							// Ищем $varName (не $.) внутри
							while (inner < closePos) {
								if (text.charAt(inner) == '$' && inner + 1 < closePos
										&& text.charAt(inner + 1) != '.' && isIdentChar(text.charAt(inner + 1))) {
									VariableReferenceRead reference = readSourceVarKeyAtDollar(text, inner, closePos);
									String refName = reference.varKey;
									inner = reference.nextPos;
									if (sourceVars == null) sourceVars = new ArrayList<>();
									sourceVars.add(refName);
									if (DEBUG) System.out.println("[P3VarParser.parseHashKeys] ^hash::create sourceVar=" + refName);
								} else {
									inner++;
								}
							}
						}
						pos = closePos + 1;
					} else {
						pos++;
					}
				}
			} else {
				pos++;
			}
		}

		return new HashParseResult(keys.isEmpty() ? null : keys, sourceVars);
	}

	private static @NotNull VariableReferenceRead readSourceVarKeyAtDollar(
			@NotNull String text,
			int dollarPos,
			int limit
	) {
		int pos = dollarPos + 1;
		int start = pos;
		while (pos < limit) {
			char ch = text.charAt(pos);
			if (!isIdentChar(ch) && ch != '.' && ch != ':') break;
			pos++;
		}
		int end = pos;
		while (end > start && (text.charAt(end - 1) == '.' || text.charAt(end - 1) == ':')) {
			end--;
		}
		String varKey = text.substring(start, end);
		return new VariableReferenceRead(varKey, pos);
	}

	private static final class VariableReferenceRead {
		final @NotNull String varKey;
		final int nextPos;

		private VariableReferenceRead(@NotNull String varKey, int nextPos) {
			this.varKey = varKey;
			this.nextPos = nextPos;
		}
	}

	/**
	 * Преобразует ParsedValue → P3HashEntry.
	 * Единая точка конвертации результата парсинга в запись хеша.
	 */
	private static @NotNull P3HashEntry parsedValueToHashEntry(@NotNull ParsedValue pv) {
		return parsedValueToHashEntry(pv, -1, null);
	}

	/**
	 * Преобразует ParsedValue → P3HashEntry с известной позицией ключа.
	 */
	private static @NotNull P3HashEntry parsedValueToHashEntry(@NotNull ParsedValue pv, int offset) {
		return parsedValueToHashEntry(pv, offset, null);
	}

	private static @NotNull P3HashEntry parsedValueToHashEntry(
			@NotNull ParsedValue pv,
			int offset,
			@Nullable String ownerClass
	) {
		return parsedValueToHashEntry(pv, offset, ownerClass, offset);
	}

	private static @NotNull P3HashEntry parsedValueToHashEntry(
			@NotNull ParsedValue pv,
			int offset,
			@Nullable String ownerClass,
			int sourceLookupOffset
	) {
		return new P3HashEntry(
				pv.className,
				pv.columns,
				pv.columnShape,
				pv.hashKeys,
				offset,
				hashEntrySourceVarKey(pv, sourceLookupOffset),
				pv.methodName,
				hashEntryTargetClassName(pv, ownerClass),
				pv.receiverVarKey
		);
	}

	private static @Nullable String hashEntrySourceVarKey(@NotNull ParsedValue pv, int offset) {
		String sourceVarKey = pv.sourceVarKey;
		if ((sourceVarKey == null || sourceVarKey.isEmpty())
				&& pv.hashSourceVars != null
				&& pv.hashSourceVars.size() == 1) {
			sourceVarKey = pv.hashSourceVars.get(0);
		}
		if (sourceVarKey == null || sourceVarKey.isEmpty()) return null;
		return offset >= 0 ? P3VariableEffectiveShape.encodeHashSourceAtOffset(sourceVarKey, offset) : sourceVarKey;
	}

	private static @Nullable String hashEntryTargetClassName(
			@NotNull ParsedValue pv,
			@Nullable String ownerClass
	) {
		String targetClassName = pv.targetClassName;
		if ((targetClassName == null || targetClassName.isEmpty())
				&& "self".equals(pv.receiverVarKey)
				&& ownerClass != null && !ownerClass.isEmpty()) {
			targetClassName = ownerClass;
		}
		return targetClassName;
	}

	// === Создание VariableRecord ===

	/**
	 * Создаёт VariableRecord из ParsedValue.
	 * Единая точка создания — используется для всех типов переменных.
	 */
	private static P3VariableFileIndex.VariableRecord makeInfoFromParsedValue(
			int offset,
			@Nullable String prefix,
			@NotNull String varName,
			@NotNull ParsedValue pv,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.ClassBoundary> classBoundaries,
			@NotNull List<ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary> methodBoundaries,
			@NotNull String text,
			@NotNull ConditionalBranchIndex conditionalBranchIndex
	) {
		String ownerClass = ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerClass(offset, classBoundaries);
		ru.artlebedev.parser3.utils.Parser3ClassUtils.MethodBoundary ownerMethodBoundary =
				ru.artlebedev.parser3.utils.Parser3ClassUtils.findOwnerMethod(offset, methodBoundaries);
		String ownerMethod = ownerMethodBoundary != null ? ownerMethodBoundary.name : null;

		boolean isLocal = P3VariableFileIndex.computeIsLocal(prefix, varName, ownerClass, ownerMethodBoundary, text, classBoundaries);
		String targetClassName = pv.targetClassName;
		if ((targetClassName == null || targetClassName.isEmpty())
				&& "self".equals(pv.receiverVarKey)
				&& ownerClass != null && !ownerClass.isEmpty()) {
			targetClassName = ownerClass;
		}

		return new P3VariableFileIndex.VariableRecord(
				offset, pv.className, ownerClass, ownerMethod,
				pv.methodName, targetClassName, prefix, isLocal,
				pv.columns, pv.columnShape, pv.sourceVarKey, pv.hashKeys, pv.hashSourceVars,
				isGuardedFallbackHashAssignment(
						conditionalBranchIndex,
						offset,
						prefix,
						varName,
						pv),
				conditionalBranchIndex.contains(offset),
				pv.receiverVarKey);
	}

	// === Вспомогательные методы ===

	private static boolean isGuardedFallbackHashAssignment(
			@NotNull ConditionalBranchIndex conditionalBranchIndex,
			int offset,
			@Nullable String prefix,
			@NotNull String varName,
			@NotNull ParsedValue pv
	) {
		if (!"hash".equals(pv.className)) return false;
		String variableText = "$" + (prefix != null ? prefix : "") + varName;
		return conditionalBranchIndex.containsGuardedFallback(offset, variableText);
	}

	private static final class ConditionalBranchIndex {
		private static final ConditionalBranchIndex EMPTY =
				new ConditionalBranchIndex(GuardIntervals.create(List.of()), Map.of(), new int[0]);

		private final @NotNull GuardIntervals intervals;
		private final @NotNull Map<String, GuardIntervals> guardedIntervalsByVariable;
		private final int @NotNull [] blockingIfOffsets;

		private ConditionalBranchIndex(
				@NotNull GuardIntervals intervals,
				@NotNull Map<String, GuardIntervals> guardedIntervalsByVariable,
				int @NotNull [] blockingIfOffsets
		) {
			this.intervals = intervals;
			this.guardedIntervalsByVariable = guardedIntervalsByVariable;
			this.blockingIfOffsets = blockingIfOffsets;
		}

		static @NotNull ConditionalBranchIndex create(
				@NotNull String text,
				@NotNull ru.artlebedev.parser3.utils.Parser3ClassUtils.CommentOffsetIndex commentOffsets
		) {
			int firstIf = text.indexOf("^if");
			if (firstIf < 0) return EMPTY;

			List<GuardInterval> mutableIntervals = new ArrayList<>();
			Map<String, List<GuardInterval>> mutableGuardedIntervals = new HashMap<>();
			List<Integer> blockers = new ArrayList<>();
			int searchStart = firstIf;
			while (searchStart < text.length()) {
				ProgressManager.checkCanceled();
				int ifPos = text.indexOf("^if", searchStart);
				if (ifPos < 0) break;
				searchStart = ifPos + 1;
				if (commentOffsets.contains(ifPos)
						|| ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, ifPos)) {
					continue;
				}

				int conditionOpen = skipWhitespace(text, ifPos + 3);
				if (conditionOpen >= text.length()) {
					blockers.add(ifPos);
					continue;
				}
				char conditionBracket = text.charAt(conditionOpen);
				if (!isBranchBracket(conditionBracket)) continue;
				int conditionClose = findMatchingBracket(
						text, conditionOpen, text.length(), conditionBracket);
				if (conditionClose < 0) {
					blockers.add(ifPos);
					continue;
				}

				int trueBodyOpen = skipWhitespace(text, conditionClose + 1);
				if (trueBodyOpen >= text.length()) {
					blockers.add(ifPos);
					continue;
				}
				char trueBodyBracket = text.charAt(trueBodyOpen);
				if (!isBranchBracket(trueBodyBracket)) continue;
				int trueBodyClose = findMatchingBracket(
						text, trueBodyOpen, text.length(), trueBodyBracket);
				if (trueBodyClose < 0) {
					blockers.add(ifPos);
					continue;
				}
				GuardInterval trueInterval = new GuardInterval(ifPos, trueBodyOpen, trueBodyClose);
				mutableIntervals.add(trueInterval);
				String guardedVariable = extractNegatedVariableText(
						text, conditionOpen + 1, conditionClose);
				if (guardedVariable != null) {
					mutableGuardedIntervals.computeIfAbsent(
							guardedVariable,
							ignored -> new ArrayList<>()).add(trueInterval);
				}

				int falseBodyOpen = skipWhitespace(text, trueBodyClose + 1);
				int falseBodyClose = matchingBracketEnd(text, falseBodyOpen);
				if (falseBodyClose >= 0) {
					mutableIntervals.add(new GuardInterval(ifPos, falseBodyOpen, falseBodyClose));
				}
			}

			if (mutableIntervals.isEmpty() && blockers.isEmpty()) return EMPTY;
			Map<String, GuardIntervals> guardedIntervals = new HashMap<>(mutableGuardedIntervals.size());
			for (Map.Entry<String, List<GuardInterval>> entry : mutableGuardedIntervals.entrySet()) {
				guardedIntervals.put(entry.getKey(), GuardIntervals.create(entry.getValue()));
			}
			int[] blockingOffsets = new int[blockers.size()];
			for (int index = 0; index < blockers.size(); index++) {
				blockingOffsets[index] = blockers.get(index);
			}
			return new ConditionalBranchIndex(
					GuardIntervals.create(mutableIntervals),
					guardedIntervals,
					blockingOffsets);
		}

		boolean contains(int offset) {
			return intervals.contains(offset);
		}

		boolean containsGuardedFallback(int offset, @NotNull String variableText) {
			GuardIntervals guardedIntervals = guardedIntervalsByVariable.get(variableText);
			if (guardedIntervals == null) return false;
			int blocker = latestBlockingIfBefore(offset);
			return blocker < 0
					? guardedIntervals.contains(offset)
					: guardedIntervals.containsAfterBlocker(offset, blocker);
		}

		private int latestBlockingIfBefore(int offset) {
			int low = 0;
			int high = blockingIfOffsets.length - 1;
			while (low <= high) {
				int middle = (low + high) >>> 1;
				if (blockingIfOffsets[middle] < offset) {
					low = middle + 1;
				} else {
					high = middle - 1;
				}
			}
			return high >= 0 ? blockingIfOffsets[high] : -1;
		}

		private static int matchingBracketEnd(@NotNull String text, int openOffset) {
			if (openOffset < 0 || openOffset >= text.length()) return -1;
			char bracket = text.charAt(openOffset);
			if (!isBranchBracket(bracket)) return -1;
			return findMatchingBracket(text, openOffset, text.length(), bracket);
		}

		private static boolean isBranchBracket(char bracket) {
			return bracket == '(' || bracket == '[' || bracket == '{';
		}
	}

	private static final class GuardInterval {
		final int ifOffset;
		final int bodyOpen;
		final int bodyClose;

		GuardInterval(int ifOffset, int bodyOpen, int bodyClose) {
			this.ifOffset = ifOffset;
			this.bodyOpen = bodyOpen;
			this.bodyClose = bodyClose;
		}
	}

	private static final class GuardIntervals {
		private final @NotNull List<GuardInterval> byIfOffset;
		private final int @NotNull [] bodyStarts;
		private final int @NotNull [] prefixMaxBodyEnds;

		private GuardIntervals(
				@NotNull List<GuardInterval> byIfOffset,
				int @NotNull [] bodyStarts,
				int @NotNull [] prefixMaxBodyEnds
		) {
			this.byIfOffset = byIfOffset;
			this.bodyStarts = bodyStarts;
			this.prefixMaxBodyEnds = prefixMaxBodyEnds;
		}

		static @NotNull GuardIntervals create(@NotNull List<GuardInterval> source) {
			List<GuardInterval> byIfOffset = new ArrayList<>(source);
			byIfOffset.sort((left, right) -> Integer.compare(left.ifOffset, right.ifOffset));
			List<GuardInterval> byBodyStart = new ArrayList<>(source);
			byBodyStart.sort((left, right) -> Integer.compare(left.bodyOpen, right.bodyOpen));
			int[] bodyStarts = new int[byBodyStart.size()];
			int[] prefixMaxBodyEnds = new int[byBodyStart.size()];
			int maxBodyEnd = -1;
			for (int i = 0; i < byBodyStart.size(); i++) {
				GuardInterval interval = byBodyStart.get(i);
				bodyStarts[i] = interval.bodyOpen;
				maxBodyEnd = Math.max(maxBodyEnd, interval.bodyClose);
				prefixMaxBodyEnds[i] = maxBodyEnd;
			}
			return new GuardIntervals(byIfOffset, bodyStarts, prefixMaxBodyEnds);
		}

		boolean contains(int offset) {
			int low = 0;
			int high = bodyStarts.length - 1;
			while (low <= high) {
				int middle = (low + high) >>> 1;
				if (bodyStarts[middle] < offset) {
					low = middle + 1;
				} else {
					high = middle - 1;
				}
			}
			return high >= 0 && prefixMaxBodyEnds[high] > offset;
		}

		boolean containsAfterBlocker(int offset, int blocker) {
			for (int index = byIfOffset.size() - 1; index >= 0; index--) {
				GuardInterval interval = byIfOffset.get(index);
				if (interval.ifOffset >= offset) continue;
				if (interval.ifOffset <= blocker) return false;
				if (interval.bodyOpen < offset && interval.bodyClose > offset) return true;
			}
			return false;
		}
	}

	private static @Nullable String extractNegatedVariableText(
			@NotNull String text,
			int from,
			int to
	) {
		int pos = skipWhitespace(text, from, to);
		if (pos >= to || text.charAt(pos) != '!') return null;
		pos = skipWhitespace(text, pos + 1, to);
		if (startsWithWord(text, pos, to, "def")) {
			pos = skipWhitespace(text, pos + 3, to);
		}
		if (pos >= to || text.charAt(pos) != '$') return null;
		ReadChainHeadInfo variable = parseReadChainHead(text, pos, to);
		if (variable == null) return null;
		String variableText = "$" + (variable.prefix != null ? variable.prefix : "") + variable.varName;
		return startsWithVariable(text, pos, to, variableText) ? variableText : null;
	}

	private static int skipWhitespace(@NotNull String text, int pos, int limit) {
		int result = pos;
		while (result < limit && Character.isWhitespace(text.charAt(result))) {
			result++;
		}
		return result;
	}

	private static boolean startsWithWord(
			@NotNull String text,
			int pos,
			int limit,
			@NotNull String word
	) {
		int end = pos + word.length();
		if (end > limit || !text.regionMatches(pos, word, 0, word.length())) return false;
		return end >= limit || !isIdentChar(text.charAt(end));
	}

	private static boolean startsWithVariable(
			@NotNull String text,
			int pos,
			int limit,
			@NotNull String variableText
	) {
		int end = pos + variableText.length();
		if (end > limit || !text.regionMatches(pos, variableText, 0, variableText.length())) return false;
		if (end >= limit) return true;
		char next = text.charAt(end);
		return !isIdentChar(next) && next != '.' && next != ':';
	}

	@SuppressWarnings("unused")
	private static boolean isInsideNegatedVariableIfBody(
			@NotNull String text,
			int offset,
			@NotNull String variableText
	) {
		int ifPos = text.lastIndexOf("^if", Math.min(offset, text.length()));
		while (ifPos >= 0) {
			int conditionOpen = skipWhitespace(text, ifPos + 3);
			if (conditionOpen >= text.length()) return false;
			char conditionBracket = text.charAt(conditionOpen);
			if (conditionBracket != '(' && conditionBracket != '[' && conditionBracket != '{') {
				ifPos = text.lastIndexOf("^if", ifPos - 1);
				continue;
			}
			int conditionClose = findMatchingBracket(
					text, conditionOpen, text.length(), conditionBracket);
			if (conditionClose < 0) return false;
			int bodyOpen = skipWhitespace(text, conditionClose + 1);
			if (bodyOpen >= text.length()) return false;
			char bodyBracket = text.charAt(bodyOpen);
			if (bodyBracket != '(' && bodyBracket != '[' && bodyBracket != '{') {
				ifPos = text.lastIndexOf("^if", ifPos - 1);
				continue;
			}
			int bodyClose = findMatchingBracket(text, bodyOpen, text.length(), bodyBracket);
			if (bodyClose < 0) return false;
			if (offset > bodyOpen && offset < bodyClose
					&& isNegatedVariableCondition(
							text.substring(conditionOpen + 1, conditionClose),
							variableText)) {
				return true;
			}
			ifPos = text.lastIndexOf("^if", ifPos - 1);
		}
		return false;
	}

	private static boolean isNegatedVariableCondition(
			@NotNull String condition,
			@NotNull String variableText
	) {
		int pos = skipWhitespace(condition, 0);
		if (pos >= condition.length() || condition.charAt(pos) != '!') return false;
		pos = skipWhitespace(condition, pos + 1);
		if (startsWithWord(condition, pos, "def")) {
			pos = skipWhitespace(condition, pos + 3);
		}
		return startsWithVariable(condition, pos, variableText);
	}

	private static boolean startsWithWord(@NotNull String text, int pos, @NotNull String word) {
		if (!text.startsWith(word, pos)) return false;
		int end = pos + word.length();
		return end >= text.length() || !isIdentChar(text.charAt(end));
	}

	private static boolean startsWithVariable(
			@NotNull String text,
			int pos,
			@NotNull String variableText
	) {
		if (!text.startsWith(variableText, pos)) return false;
		int end = pos + variableText.length();
		if (end >= text.length()) return true;
		char next = text.charAt(end);
		return !isIdentChar(next) && next != '.' && next != ':';
	}

	private static int skipWhitespace(@NotNull String text, int pos) {
		int result = pos;
		while (result < text.length() && Character.isWhitespace(text.charAt(result))) {
			result++;
		}
		return result;
	}

	private static boolean matchesCaretWord(
			@NotNull String text,
			int start,
			int limit,
			@NotNull String word
	) {
		int end = start + word.length();
		return end <= limit
				&& text.regionMatches(start, word, 0, word.length())
				&& (end >= text.length() || !isIdentChar(text.charAt(end)));
	}

	/**
	 * Проверяет что позиция — в колонке 0 (первый символ строки).
	 */
	private static boolean isColumnZero(@NotNull String text, int pos) {
		return pos == 0 || (pos > 0 && text.charAt(pos - 1) == '\n');
	}

	/**
	 * Символ может быть частью идентификатора.
	 */
	static boolean isIdentChar(char ch) {
		return Character.isLetterOrDigit(ch) || ch == '_';
	}

	/**
	 * Разбивает строку по `;` на верхнем уровне (не внутри скобок).
	 * Используется для парсинга параметров split и других методов.
	 */
	private static @NotNull String[] splitSemicolonsTopLevel(@NotNull String content) {
		java.util.List<String> parts = new java.util.ArrayList<>();
		int depth = 0;
		int start = 0;

		for (int i = 0; i < content.length(); i++) {
			char c = content.charAt(i);
			if (isEscapedByCaret(content, i)) continue;
			if (c == '[' || c == '(' || c == '{') {
				depth++;
			} else if (c == ']' || c == ')' || c == '}') {
				depth--;
			} else if (c == ';' && depth == 0) {
				parts.add(content.substring(start, i));
				start = i + 1;
			}
		}
		parts.add(content.substring(start));
		return parts.toArray(new String[0]);
	}

	private static boolean isEscapedByCaret(@NotNull CharSequence text, int pos) {
		return ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, pos);
	}

	/**
	 * Находит парную закрывающую скобку с учётом вложенности и экранирования.
	 */
	static int findMatchingBracket(@NotNull String text, int openPos, int limit, char openCh) {
		char closeCh;
		switch (openCh) {
			case '{': closeCh = '}'; break;
			case '[': closeCh = ']'; break;
			case '(': closeCh = ')'; break;
			default: return -1;
		}
		return findMatchingBracketForVariableParser(text, openPos, limit, openCh, closeCh);
	}

	private static int findMatchingBracketForVariableParser(
			@NotNull String text,
			int openPos,
			int limit,
			char openCh,
			char closeCh
	) {
		int length = text.length();
		if (openPos < 0 || openPos >= length) return -1;

		int depth = 0;
		boolean inSingleQuote = false;
		boolean inDoubleQuote = false;
		for (int i = openPos; i < limit && i < length; i++) {
			if (((i - openPos) & 255) == 0) ProgressManager.checkCanceled();
			char c = text.charAt(i);
			if (ru.artlebedev.parser3.lexer.Parser3LexerUtils.isEscapedByCaret(text, i)) continue;

			if (c == '\'' && !inDoubleQuote) {
				inSingleQuote = !inSingleQuote;
				continue;
			}
			if (c == '"' && !inSingleQuote) {
				// Пока строка не открыта, $.encloser["] задаёт сам символ кавычки.
				if (!inDoubleQuote
						&& i + 1 < limit
						&& i + 1 < length
						&& text.charAt(i + 1) == closeCh) {
					continue;
				}
				inDoubleQuote = !inDoubleQuote;
				continue;
			}
			if (inSingleQuote || inDoubleQuote) continue;

			if (c == openCh) {
				depth++;
			} else if (c == closeCh) {
				depth--;
				if (depth == 0) return i;
			}
		}
		return -1;
	}
}
