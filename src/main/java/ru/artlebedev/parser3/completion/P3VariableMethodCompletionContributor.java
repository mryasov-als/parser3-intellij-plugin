package ru.artlebedev.parser3.completion;

import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.InsertHandler;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.icons.Parser3Icons;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3HashEntry;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3MethodDocTypeResolver;
import ru.artlebedev.parser3.index.P3Provenance;
import ru.artlebedev.parser3.index.P3ResolvedMethodResult;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedShape;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ValueId;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.lang.P3UserMethodLookupObject;
import ru.artlebedev.parser3.lang.Parser3BuiltinMethods;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.utils.Parser3ChainUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Утилиты для автокомплита методов классов после ^var.
 * Добавление элементов вызывается из Parser3CompletionContributor.
 *
 * Поддерживает:
 * - Пользовательские классы (с большой буквы)
 * - Встроенные классы Parser3 (table, hash, date, file, etc.)
 */
public final class P3VariableMethodCompletionContributor {

	private static final boolean DEBUG = false;
	private static final boolean DEBUG_PERF = false;
	public static final Key<P3ResolvedElement> RESOLVED_ELEMENT_KEY =
			Key.create("parser3.resolved.element");
	private static final java.util.Map<String, ExceptionFieldMeta> EXCEPTION_FIELD_META = createExceptionFieldMeta();

	private P3VariableMethodCompletionContributor() {}

	private static final class ExceptionFieldMeta {
		final @NotNull String typeText;
		final @NotNull String description;

		ExceptionFieldMeta(@NotNull String typeText, @NotNull String description) {
			this.typeText = typeText;
			this.description = description;
		}
	}

	/**
	 * ЕДИНАЯ ТОЧКА ВХОДА для автокомплита после точки (^var. и $var.).
	 *
	 * Режимы:
	 * - caretDot = true:  ^var.  → методы + переменные класса (с точкой для цепочки) + колонки
	 * - caretDot = false: $var.  → только свойства (переменные + @GET_ геттеры) + колонки
	 *
	 * @param project     текущий проект
	 * @param varKey      ключ переменной: "var", "self.var", "MAIN:var", "var.prop" (цепочка)
	 * @param currentFile текущий файл
	 * @param cursorOffset смещение курсора
	 * @param result      куда добавлять результаты
	 * @param caretDot    true = ^var. (методы), false = $var. (свойства)
	 */
	public static void completeVariableDot(
			@NotNull Project project,
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			boolean caretDot
	) {
		completeVariableDot(project, varKey, currentFile, cursorOffset, result, caretDot, null, null);
	}

	/**
	 * Оборачивает InsertHandler, добавляя суффикс после вставки.
	 * Используется для ${...} — добавляет } после выбранного ключа/колонки.
	 */
	public static com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement>
	wrapInsertHandlerWithSuffix(
			@NotNull com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement> base,
			@NotNull String suffix
	) {
		return (context, item) -> {
			base.handleInsert(context, item);
			com.intellij.openapi.editor.Document doc = context.getDocument();
			int tail = context.getTailOffset();
			doc.insertString(tail, suffix);
			context.getEditor().getCaretModel().moveToOffset(tail + suffix.length());
		};
	}

	/**
	 * @param closingSuffix если не null — добавляется в InsertHandler ключей хеша и колонок таблицы.
	 *                      Используется для ${data.ke → при выборе ключа добавляет }.
	 */
	public static void completeVariableDot(
			@NotNull Project project,
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@Nullable String closingSuffix
	) {
		completeVariableDot(project, varKey, currentFile, cursorOffset, result, caretDot, closingSuffix, null);
	}

	public static void completeVariableDot(
			@NotNull Project project,
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@Nullable String closingSuffix,
			@Nullable String currentFileText
	) {
		String typedPrefix = result.getPrefixMatcher().getPrefix();
		int resolveOffset = typedPrefix.isEmpty()
				? cursorOffset
				: Math.max(0, cursorOffset - typedPrefix.length());
		completeVariableDot(project, varKey, currentFile, cursorOffset, result, caretDot, closingSuffix, currentFileText, resolveOffset);
	}

	public static void completeVariableDot(
			@NotNull Project project,
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@Nullable String closingSuffix,
			@Nullable String currentFileText,
			int resolveOffset
	) {
		P3VariableIndex varIndex = P3VariableIndex.getInstance(project);
		int finalResolveOffset = Math.max(0, resolveOffset);
		varIndex.withSharedResolveCache(() -> {
			completeVariableDotWithCache(
					project,
					varIndex,
					varKey,
					currentFile,
					cursorOffset,
					result,
					caretDot,
					closingSuffix,
					currentFileText,
					finalResolveOffset
			);
			return null;
		});
	}

	private static void completeVariableDotWithCache(
			@NotNull Project project,
			@NotNull P3VariableIndex varIndex,
			@NotNull String varKey,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@Nullable String closingSuffix,
			@Nullable String currentFileText,
			int resolveOffset
	) {
		long slowStart = P3CompletionPerfLog.now();
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		String normalizedVarKey = Parser3ChainUtils.normalizeChainKeyForResolve(varKey);
		String typedPrefix = result.getPrefixMatcher().getPrefix();
		String delayedTypedPrefix = typedPrefix.isEmpty()
				? extractDelayedDollarDotPrefix(currentFileText, cursorOffset)
				: "";
		if (!delayedTypedPrefix.isEmpty()) {
			typedPrefix = delayedTypedPrefix;
			result = result.withPrefixMatcher(delayedTypedPrefix);
		}
		varIndex.registerChainCompletionPrefix(currentFile, resolveOffset, cursorOffset);

		String className = null;
		java.util.List<String> cols = null;
		String columnShape = null;
		java.util.List<VirtualFile> visibleFiles = null;
		P3ScopeContext scopeContext = null;
		String chainPart = normalizedVarKey;
		if (chainPart.startsWith("self.")) chainPart = chainPart.substring(5);
		else if (chainPart.startsWith("MAIN:")) chainPart = chainPart.substring(5);

		long t1 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		ru.artlebedev.parser3.index.P3ResolverContext.LookupMode lookupMode = caretDot
				? ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.CALL
				: ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.READ;
		long fastPathStart = P3CompletionPerfLog.now();
		P3ResolveResult initialResolveResult = resolveBuiltinVariableDotFastPath(
				project,
				varIndex,
				normalizedVarKey,
				currentFile,
				resolveOffset,
				lookupMode
		);
		P3CompletionPerfLog.logSlow("P3VariableDotStage", fastPathStart,
				"stage=fastPath varKey=" + varKey
						+ " hit=" + (initialResolveResult != null)
						+ " class=" + (initialResolveResult != null ? initialResolveResult.currentShape.className : "null")
						+ " items=" + (initialResolveResult != null ? initialResolveResult.completionItems.size() : 0)
						+ " file=" + currentFile.getName()
						+ " offset=" + resolveOffset);
		if (initialResolveResult != null) {
			visibleFiles = java.util.Collections.singletonList(currentFile);
		} else {
			long visibleFilesStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
			long slowVisibleFilesStart = P3CompletionPerfLog.now();
			scopeContext = varIndex.getScopeContextForCompletion(currentFile, resolveOffset);
			visibleFiles = scopeContext.getVariableSearchFiles();
			P3CompletionPerfLog.logSlow("P3VariableDotStage", slowVisibleFilesStart,
					"stage=visibleFiles varKey=" + varKey
							+ " count=" + visibleFiles.size()
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] completeVariableDot visibleFiles: "
						+ (System.currentTimeMillis() - visibleFilesStart) + "ms"
						+ " count=" + visibleFiles.size()
						+ " varKey=" + varKey
						+ " file=" + currentFile.getName()
						+ " offset=" + resolveOffset);
			}
			long resolveStart = P3CompletionPerfLog.now();
			initialResolveResult =
					varIndex.resolveChainResult(
							normalizedVarKey,
							new ru.artlebedev.parser3.index.P3ResolverContext(
									project,
									currentFile,
									resolveOffset,
									visibleFiles,
									ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
									lookupMode
							)
									.withCompletionPrefix(typedPrefix)
									.withRootCompletionShapeFastPath(true),
							scopeContext.getClassSearchFiles(),
							scopeContext.hasAutouse()
					);
			P3CompletionPerfLog.logSlow("P3VariableDotStage", resolveStart,
					"stage=resolveChain varKey=" + varKey
							+ " class=" + (initialResolveResult != null ? initialResolveResult.currentShape.className : "null")
							+ " items=" + (initialResolveResult != null ? initialResolveResult.completionItems.size() : 0)
							+ " visibleFiles=" + visibleFiles.size()
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);
		}
		if (initialResolveResult != null) {
			className = initialResolveResult.currentShape.className;
			cols = initialResolveResult.currentShape.columns;
			columnShape = initialResolveResult.currentShape.columnShape;
		}

		if (DEBUG_PERF) System.out.println("[VarMethodCompl.PERF] completeVariableDot resolveChainResult: "
				+ (System.currentTimeMillis() - t1) + "ms, varKey=" + varKey + " → " + className);

		if (DEBUG) System.out.println("[completeVariableDot] varKey=" + varKey + " caretDot=" + caretDot
				+ " className=" + className + " file=" + currentFile.getName() + " offset=" + cursorOffset
				+ " resolveOffset=" + resolveOffset);

		if (!isUnknownReceiverClassName(className)) {
			boolean userClassName = isUserClassName(className);
			if (userClassName && scopeContext == null) {
				long userClassVisibleFilesStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
				long slowUserClassVisibleFilesStart = P3CompletionPerfLog.now();
				scopeContext = varIndex.getScopeContextForCompletion(currentFile, resolveOffset);
				visibleFiles = scopeContext.getVariableSearchFiles();
				P3CompletionPerfLog.logSlow("P3VariableDotStage", slowUserClassVisibleFilesStart,
						"stage=userClassVisibleFiles varKey=" + varKey
								+ " class=" + className
								+ " count=" + visibleFiles.size()
								+ " file=" + currentFile.getName()
								+ " offset=" + resolveOffset);
				if (DEBUG_PERF) {
					System.out.println("[VarMethodCompl.PERF] completeVariableDot visibleFilesForUserClass: "
							+ (System.currentTimeMillis() - userClassVisibleFilesStart) + "ms"
							+ " count=" + visibleFiles.size()
							+ " varKey=" + varKey
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);
				}
			}
			long memberSearchStart = P3CompletionPerfLog.now();
			java.util.List<VirtualFile> memberSearchFiles = userClassName
					? buildMemberSearchFiles(project, className, scopeContext, null)
					: java.util.Collections.emptyList();
			P3CompletionPerfLog.logSlow("P3VariableDotStage", memberSearchStart,
					"stage=memberSearchFiles varKey=" + varKey
							+ " class=" + className
							+ " count=" + memberSearchFiles.size()
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);
			// Дополнительные ключи собираем до свойств класса, чтобы одинаковое поле не показывалось дважды:
			// $obj.user из класса и $obj.user.x[...] как additive-цепочка должны дать один вариант user.
			long splitElementsStart = P3CompletionPerfLog.now();
			java.util.List<P3ResolvedElement> resolvedElements =
					initialResolveResult != null
							? initialResolveResult.completionItems
							: java.util.Collections.emptyList();
			java.util.List<P3ResolvedElement> hashElements =
					filterResolvedElementsByKind(resolvedElements, P3ResolvedElement.Kind.HASH_KEY);
			java.util.List<P3ResolvedElement> tableColumnElements =
					filterResolvedElementsByKind(resolvedElements, P3ResolvedElement.Kind.TABLE_COLUMN);
			java.util.List<P3ResolvedElement> classMemberElements =
					filterResolvedClassMemberElements(resolvedElements, caretDot);
			java.util.Set<String> hashElementNames = collectResolvedElementNames(hashElements);
			java.util.Set<String> getterPropertyNames = userClassName
					? collectResolvedElementNames(filterResolvedElementsByKind(classMemberElements, P3ResolvedElement.Kind.GETTER))
					: java.util.Collections.emptySet();
			if (!hashElementNames.isEmpty() && !getterPropertyNames.isEmpty()) {
				hashElements = filterResolvedElements(hashElements, getterPropertyNames);
				hashElementNames = collectResolvedElementNames(hashElements);
			}
			java.util.Set<String> builtinPropertyNames = !userClassName && Parser3BuiltinMethods.isBuiltinClass(className)
					? collectBuiltinPropertyNames(className)
					: java.util.Collections.emptySet();
			if (!hashElementNames.isEmpty() && !builtinPropertyNames.isEmpty()) {
				hashElements = filterResolvedElements(hashElements, builtinPropertyNames);
				hashElementNames = collectResolvedElementNames(hashElements);
			}
			java.util.Set<String> additivePropertyNames = new java.util.HashSet<>();
			if (!hashElementNames.isEmpty()) {
				for (String keyName : hashElementNames) {
					if (!"*".equals(keyName)) additivePropertyNames.add(keyName);
				}
			}
			P3CompletionPerfLog.logSlow("P3VariableDotStage", splitElementsStart,
					"stage=splitResolvedElements varKey=" + varKey
							+ " class=" + className
							+ " resolved=" + resolvedElements.size()
							+ " hash=" + hashElements.size()
							+ " columns=" + tableColumnElements.size()
							+ " classMembers=" + classMemberElements.size()
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);

			long classMembersStart = P3CompletionPerfLog.now();
			if (caretDot) {
				// ^var. — методы + переменные класса из общего resolver result.
				addResolvedClassMemberElements(project, className, memberSearchFiles,
						classMemberElements, result, true, java.util.Collections.emptySet());
			} else {
				// $var. — только свойства (переменные + @GET_ геттеры) из общего resolver result.
				addResolvedClassMemberElements(project, className, memberSearchFiles,
						classMemberElements, result, false, additivePropertyNames);
			}
			P3CompletionPerfLog.logSlow("P3VariableDotStage", classMembersStart,
					"stage=addClassMembers varKey=" + varKey
							+ " class=" + className
							+ " caretDot=" + caretDot
							+ " members=" + classMemberElements.size()
							+ " memberSearchFiles=" + memberSearchFiles.size()
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);

			if ("table".equals(className)) {
				if (DEBUG) System.out.println("[completeVariableDot] table columns for varKey=" + varKey + ": " + cols);
				if (!tableColumnElements.isEmpty()) {
					long tableColumnsStart = P3CompletionPerfLog.now();
					addResolvedTableColumns(tableColumnElements, columnShape, result, caretDot, closingSuffix);
					P3CompletionPerfLog.logSlow("P3VariableDotStage", tableColumnsStart,
							"stage=addTableColumns varKey=" + varKey
									+ " columns=" + tableColumnElements.size()
									+ " file=" + currentFile.getName()
									+ " offset=" + resolveOffset);
				}
			}

			if (!hashElements.isEmpty()) {
				if (DEBUG) System.out.println("[completeVariableDot] hash/additive keys for varKey=" + varKey + ": " + hashElementNames);
				long hashElementsStart = P3CompletionPerfLog.now();
				addResolvedElements(hashElements, result, caretDot, className, closingSuffix,
						normalizedVarKey, currentFileText, cursorOffset, currentFile);
				P3CompletionPerfLog.logSlow("P3VariableDotStage", hashElementsStart,
						"stage=addHashElements varKey=" + varKey
								+ " class=" + className
								+ " hash=" + hashElements.size()
								+ " file=" + currentFile.getName()
								+ " offset=" + resolveOffset);
			}
		}

		// Для цепочек с неизвестным типом берём hash keys только из общего resolver result.
		// Например, тип из ^some_method[] неизвестен, но есть foreach с additive ключами.
		if (isUnknownReceiverClassName(className)) {
			java.util.List<P3ResolvedElement> hashElements =
					initialResolveResult != null
							? filterResolvedElementsByKind(initialResolveResult.completionItems, P3ResolvedElement.Kind.HASH_KEY)
							: java.util.Collections.emptyList();
			if (!hashElements.isEmpty()) {
				if (DEBUG) System.out.println("[completeVariableDot] resolved hash keys for unknown type varKey=" + varKey + ": "
						+ collectResolvedElementNames(hashElements));
				long unknownHashStart = P3CompletionPerfLog.now();
				addResolvedElements(hashElements, result, caretDot, "hash", closingSuffix,
						normalizedVarKey, currentFileText, cursorOffset, currentFile);
				P3CompletionPerfLog.logSlow("P3VariableDotStage", unknownHashStart,
						"stage=addUnknownHashElements varKey=" + varKey
								+ " hash=" + hashElements.size()
								+ " file=" + currentFile.getName()
								+ " offset=" + resolveOffset);
			}
		}
		if (isUnknownReceiverClassName(className)) {
			java.util.List<P3ResolvedElement> classMemberElements =
					initialResolveResult != null
							? filterResolvedClassMemberElements(initialResolveResult.completionItems, caretDot)
							: java.util.Collections.emptyList();
			if (!classMemberElements.isEmpty()) {
				long unknownMembersStart = P3CompletionPerfLog.now();
				addResolvedClassMemberElements(project, "", java.util.Collections.emptyList(),
						classMemberElements, result, caretDot, java.util.Collections.emptySet());
				P3CompletionPerfLog.logSlow("P3VariableDotStage", unknownMembersStart,
						"stage=addUnknownClassMembers varKey=" + varKey
								+ " members=" + classMemberElements.size()
								+ " file=" + currentFile.getName()
								+ " offset=" + resolveOffset);
			}
			if (caretDot) {
				long builtinObjectStart = P3CompletionPerfLog.now();
				addAllBuiltinCallablesForUnknownReceiver(result);
				P3CompletionPerfLog.logSlow("P3VariableDotStage", builtinObjectStart,
						"stage=addUnknownReceiverBuiltinMethods varKey=" + varKey
								+ " file=" + currentFile.getName()
								+ " offset=" + resolveOffset);
			}
		}
		// $var. неизвестного типа — ничего не добавляем

		// Пользовательские dot-шаблоны нужны и для ^var., и для пустого $var.
		// Когда после $var. уже набран ключ, не сбрасываем префикс: на медленных popup
		// шаблоны иначе успевают пролезть выше/вместо реальных ключей хеша.
		if (caretDot || typedPrefix.isEmpty()) {
			long userTemplatesStart = P3CompletionPerfLog.now();
			CompletionResultSet userTemplateResult = caretDot ? result : result.withPrefixMatcher("");
			ru.artlebedev.parser3.lang.Parser3CompletionContributor.fillUserTemplates(userTemplateResult, ".");
			P3CompletionPerfLog.logSlow("P3VariableDotStage", userTemplatesStart,
					"stage=userTemplates varKey=" + varKey
							+ " caretDot=" + caretDot
							+ " prefix='" + typedPrefix + "'"
							+ " file=" + currentFile.getName()
							+ " offset=" + resolveOffset);
		}
		if (DEBUG_PERF) System.out.println("[VarMethodCompl.PERF] completeVariableDot TOTAL: " + (System.currentTimeMillis() - t0) + "ms"
				+ " visibleFiles=" + (visibleFiles != null ? visibleFiles.size() : 0));
		P3CompletionPerfLog.logSlow("P3VariableDotCompletion", slowStart,
				"varKey=" + varKey
						+ " class=" + className
						+ " caretDot=" + caretDot
						+ " prefix='" + typedPrefix + "'"
						+ " visibleFiles=" + (visibleFiles != null ? visibleFiles.size() : 0)
						+ " file=" + currentFile.getName()
						+ " offset=" + cursorOffset
						+ " resolveOffset=" + resolveOffset);
	}

	private static boolean isUnknownReceiverClassName(@Nullable String className) {
		return className == null
				|| className.isEmpty()
				|| P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
	}

	private static @Nullable P3ResolveResult resolveBuiltinVariableDotFastPath(
			@NotNull Project project,
			@NotNull P3VariableIndex varIndex,
			@NotNull String normalizedVarKey,
			@NotNull VirtualFile currentFile,
			int resolveOffset,
			@NotNull ru.artlebedev.parser3.index.P3ResolverContext.LookupMode lookupMode
	) {
		long fastStart = DEBUG_PERF ? System.currentTimeMillis() : 0;
		ru.artlebedev.parser3.index.P3ResolverContext fastContext =
				new ru.artlebedev.parser3.index.P3ResolverContext(
						project,
						currentFile,
						resolveOffset,
						java.util.Collections.singletonList(currentFile),
						ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
						lookupMode,
						false
				).withRootCompletionShapeFastPath(true);
		P3ResolveResult shapeResult = varIndex.resolveChainResult(normalizedVarKey, fastContext);
		if (!canTryBuiltinVariableDotFastPath(shapeResult)) {
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] completeVariableDot builtinFastPath skip: "
						+ (System.currentTimeMillis() - fastStart) + "ms"
						+ " varKey=" + normalizedVarKey
						+ " class=" + (shapeResult != null ? shapeResult.currentShape.className : "null"));
			}
			return null;
		}
		P3ResolveResult result = varIndex.resolveChainResult(
				normalizedVarKey,
				fastContext.withCompletionItemsRequired(true)
		);
		if (!canUseBuiltinVariableDotFastPath(result)) {
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] completeVariableDot builtinFastPath miss: "
						+ (System.currentTimeMillis() - fastStart) + "ms"
						+ " varKey=" + normalizedVarKey
						+ " class=" + (result != null ? result.currentShape.className : "null"));
			}
			return null;
		}
		if (DEBUG_PERF) {
			System.out.println("[VarMethodCompl.PERF] completeVariableDot builtinFastPath hit: "
					+ (System.currentTimeMillis() - fastStart) + "ms"
					+ " varKey=" + normalizedVarKey
					+ " class=" + result.currentShape.className
					+ " items=" + result.completionItems.size());
		}
		return result;
	}

	private static boolean canTryBuiltinVariableDotFastPath(@Nullable P3ResolveResult result) {
		if (result == null) return false;
		if (canTryResolvedTerminalHashPathFastPath(result)) return true;
		String className = result.currentShape.className;
		if (className == null || !Parser3BuiltinMethods.isBuiltinClass(className)) return false;
		if (result.currentOccurrence != null && result.currentOccurrence.isAdditiveShape()) return false;
		if (!"hash".equals(className) && !"array".equals(className) && !"table".equals(className)
				&& !"string".equals(className) && !"date".equals(className)) {
			return false;
		}
		return !hasSyntheticReadChainCompletionSource(result);
	}

	private static boolean canUseBuiltinVariableDotFastPath(@Nullable P3ResolveResult result) {
		if (result == null) return false;
		if (canUseResolvedTerminalHashPathFastPath(result)) return true;
		String className = result.currentShape.className;
		if (className == null || !Parser3BuiltinMethods.isBuiltinClass(className)) return false;
		if (result.currentOccurrence != null && result.currentOccurrence.isAdditiveShape()) return false;
		if (!"hash".equals(className) && !"array".equals(className) && !"table".equals(className)
				&& !"string".equals(className) && !"date".equals(className)) {
			return false;
		}
		if (hasSyntheticReadChainCompletionSource(result)) return false;
		return !result.completionItems.isEmpty()
				|| result.currentShape.hashKeys != null && !result.currentShape.hashKeys.isEmpty()
				|| result.currentShape.columns != null && !result.currentShape.columns.isEmpty();
	}

	private static boolean canTryResolvedTerminalHashPathFastPath(@NotNull P3ResolveResult result) {
		String className = result.currentShape.className;
		if (className != null && !className.isEmpty()) return false;
		if (result.resolvedSegments.isEmpty()) return false;
		P3ResolvedSegment finalSegment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		return finalSegment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& finalSegment.hashEntry != null
				&& !"__deleted__".equals(finalSegment.hashEntry.className);
	}

	private static boolean canUseResolvedTerminalHashPathFastPath(@NotNull P3ResolveResult result) {
		String className = result.currentShape.className;
		if (className != null && !className.isEmpty()) return false;
		if (result.resolvedSegments.isEmpty()) return false;
		P3ResolvedSegment finalSegment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		return finalSegment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& finalSegment.hashEntry != null
				&& !"__deleted__".equals(finalSegment.hashEntry.className)
				&& !result.completionItems.isEmpty();
	}

	private static boolean hasSyntheticReadChainCompletionSource(@NotNull P3ResolveResult result) {
		for (P3ResolvedElement element : result.completionItems) {
			if (element.provenance.synthetic) return true;
			if (element.hashEntry != null && element.hashEntry.syntheticReadChain) return true;
		}
		java.util.Map<String, P3HashEntry> hashKeys = result.currentShape.hashKeys;
		if (hashKeys == null || hashKeys.isEmpty()) return false;
		for (P3HashEntry entry : hashKeys.values()) {
			if (entry != null && entry.syntheticReadChain) return true;
		}
		return false;
	}

	private static @NotNull String extractDelayedDollarDotPrefix(@Nullable String currentFileText, int cursorOffset) {
		if (currentFileText == null || currentFileText.isEmpty()) {
			return "";
		}
		int safeOffset = Math.max(0, Math.min(cursorOffset, currentFileText.length()));
		if (!P3CompletionUtils.isDollarVariableDotCompletionContext(currentFileText, safeOffset)) {
			return "";
		}

		int prefixStart = safeOffset;
		while (prefixStart > 0 && P3CompletionUtils.isVarIdentChar(currentFileText.charAt(prefixStart - 1))) {
			prefixStart--;
		}
		if (prefixStart == safeOffset) {
			return "";
		}
		if (prefixStart <= 0 || currentFileText.charAt(prefixStart - 1) != '.') {
			return "";
		}
		return currentFileText.substring(prefixStart, safeOffset);
	}

	private static @NotNull String extractRootVarKey(@NotNull String fullChain) {
		return P3VariableAccessExpression.parse(fullChain).root;
	}

	private static boolean isUserClassName(@Nullable String className) {
		return className != null
				&& !className.isEmpty()
				&& !Parser3BuiltinMethods.isBuiltinClass(className)
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className);
	}

	private static boolean hashKeysNeedClassSearch(@Nullable java.util.Map<String, P3HashEntry> hashKeys) {
		if (hashKeys == null || hashKeys.isEmpty()) {
			return false;
		}
		for (P3HashEntry entry : hashKeys.values()) {
			if (entry == null) continue;
			if (entry.methodName != null || entry.targetClassName != null || entry.receiverVarKey != null) {
				return true;
			}
			if (hashKeysNeedClassSearch(entry.nestedKeys)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull java.util.List<VirtualFile> buildMemberSearchFiles(
			@NotNull Project project,
			@NotNull String className,
			@NotNull P3ScopeContext scopeContext,
			@Nullable java.util.List<VirtualFile> classSearchFiles
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		boolean allowIndexFallback = classSearchFiles == null
				&& (scopeContext.isAllMethodsMode() || scopeContext.hasAutouse());
		java.util.List<VirtualFile> searchFiles = classSearchFiles != null
				? classSearchFiles
				: scopeContext.getMethodSearchFiles();
		MemberSearchFiles visibleResult = collectMemberSearchFiles(project, className, searchFiles, true);
		if (!visibleResult.files.isEmpty()) {
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] buildMemberSearchFiles('" + className + "'): "
						+ (System.currentTimeMillis() - t0) + "ms"
						+ " route=visible"
						+ " searchFiles=" + searchFiles.size()
						+ " memberFiles=" + visibleResult.files.size()
						+ " classes=" + visibleResult.classCount);
			}
			return visibleResult.files;
		}
		if (!allowIndexFallback) {
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] buildMemberSearchFiles('" + className + "'): "
						+ (System.currentTimeMillis() - t0) + "ms"
						+ " route=fallback"
						+ " searchFiles=" + searchFiles.size());
			}
			return searchFiles;
		}
		if (scopeContext.hasAutouse()) {
			MemberSearchFiles autouseResult = collectAutouseMemberSearchFiles(project, className, scopeContext);
			if (!autouseResult.files.isEmpty()) {
				if (DEBUG_PERF) {
					System.out.println("[VarMethodCompl.PERF] buildMemberSearchFiles('" + className + "'): "
							+ (System.currentTimeMillis() - t0) + "ms"
							+ " route=autouse"
							+ " searchFiles=" + searchFiles.size()
							+ " memberFiles=" + autouseResult.files.size()
							+ " classes=" + autouseResult.classCount);
				}
				return autouseResult.files;
			}
		}
		if (scopeContext.isAllMethodsMode()) {
			MemberSearchFiles indexResult = collectMemberSearchFiles(
					project, className, java.util.Collections.emptyList(), false);
			if (DEBUG_PERF) {
				System.out.println("[VarMethodCompl.PERF] buildMemberSearchFiles('" + className + "'): "
						+ (System.currentTimeMillis() - t0) + "ms"
						+ " route=indexFallback"
						+ " searchFiles=" + searchFiles.size()
						+ " memberFiles=" + indexResult.files.size()
						+ " classes=" + indexResult.classCount);
			}
			return indexResult.files;
		}
		if (DEBUG_PERF) {
			System.out.println("[VarMethodCompl.PERF] buildMemberSearchFiles('" + className + "'): "
					+ (System.currentTimeMillis() - t0) + "ms"
					+ " route=noAutouseTarget"
					+ " searchFiles=" + searchFiles.size());
		}
		return java.util.Collections.emptyList();
	}

	private static @NotNull MemberSearchFiles collectMemberSearchFiles(
			@NotNull Project project,
			@NotNull String className,
			@NotNull java.util.List<VirtualFile> searchFiles,
			boolean filterBySearchFiles
	) {
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		java.util.Set<VirtualFile> searchSet = filterBySearchFiles
				? new java.util.HashSet<>(searchFiles)
				: java.util.Collections.emptySet();
		java.util.Map<VirtualFile, Integer> searchOrder = new java.util.HashMap<>();
		for (int i = 0; i < searchFiles.size(); i++) {
			searchOrder.put(searchFiles.get(i), i);
		}
		java.util.LinkedHashSet<VirtualFile> result = new java.util.LinkedHashSet<>();
		java.util.Set<String> visitedClasses = new java.util.HashSet<>();
		String currentClassName = className;

		while (currentClassName != null && !currentClassName.isEmpty() && !visitedClasses.contains(currentClassName)) {
			com.intellij.openapi.progress.ProgressManager.checkCanceled();
			visitedClasses.add(currentClassName);

			java.util.List<P3ClassDeclaration> classes = classIndex.findByName(currentClassName);
			P3ClassDeclaration lastVisible = null;
			int lastVisibleOrder = -1;
			for (P3ClassDeclaration cls : classes) {
				VirtualFile file = cls.getFile();
				if (file == null || !file.isValid()) {
					continue;
				}
				if (filterBySearchFiles && !searchSet.contains(file)) {
					continue;
				}
				result.add(file);
				int order = filterBySearchFiles ? searchOrder.getOrDefault(file, -1) : lastVisibleOrder + 1;
				if (order >= lastVisibleOrder) {
					lastVisibleOrder = order;
					lastVisible = cls;
				}
			}

			currentClassName = lastVisible != null ? lastVisible.getBaseClassName() : null;
		}

		java.util.List<VirtualFile> narrowed = new java.util.ArrayList<>(result.size());
		if (filterBySearchFiles) {
			for (VirtualFile file : searchFiles) {
				if (result.contains(file)) {
					narrowed.add(file);
				}
			}
		} else {
			narrowed.addAll(result);
		}
		return new MemberSearchFiles(narrowed, visitedClasses.size());
	}

	private static @NotNull MemberSearchFiles collectAutouseMemberSearchFiles(
			@NotNull Project project,
			@NotNull String className,
			@NotNull P3ScopeContext scopeContext
	) {
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		ru.artlebedev.parser3.use.P3UseResolver useResolver =
				ru.artlebedev.parser3.use.P3UseResolver.getInstance(project);
		ru.artlebedev.parser3.visibility.P3VisibilityService visibilityService =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(project);
		java.util.LinkedHashSet<VirtualFile> autouseSearchFiles = new java.util.LinkedHashSet<>();
		boolean hasVisibleAutouse = false;

		for (VirtualFile file : scopeContext.getMethodSearchFiles()) {
			java.util.List<P3MethodDeclaration> methods = methodIndex.findInFiles(
					"autouse", java.util.Collections.singletonList(file));
			for (P3MethodDeclaration method : methods) {
				P3ClassDeclaration clazz = classIndex.findClassAtOffset(method.getFile(), method.getOffset());
				if (clazz != null && !clazz.isMainClass() && !"MAIN".equals(clazz.getName())) {
					continue;
				}
				hasVisibleAutouse = true;
				for (String usePath : extractAutouseUsePaths(method, className)) {
					VirtualFile resolved = useResolver.resolve(usePath, method.getFile());
					if (resolved == null || !resolved.isValid()) {
						continue;
					}
					autouseSearchFiles.add(resolved);
					autouseSearchFiles.addAll(visibilityService.getVisibleFiles(resolved));
				}
			}
		}

		if (autouseSearchFiles.isEmpty() && hasVisibleAutouse) {
			for (P3ClassDeclaration declaration : classIndex.findByName(className)) {
				VirtualFile classFile = declaration.getFile();
				if (classFile == null || !classFile.isValid()) {
					continue;
				}
				autouseSearchFiles.add(classFile);
				autouseSearchFiles.addAll(visibilityService.getVisibleFiles(classFile));
			}
		}

		if (autouseSearchFiles.isEmpty()) {
			return new MemberSearchFiles(java.util.Collections.emptyList(), 0);
		}
		return collectMemberSearchFiles(project, className, new java.util.ArrayList<>(autouseSearchFiles), true);
	}

	private static @NotNull java.util.List<String> extractAutouseUsePaths(
			@NotNull P3MethodDeclaration method,
			@NotNull String className
	) {
		String text = readFileText(method.getFile());
		if (text == null || method.getOffset() < 0 || method.getOffset() >= text.length()) {
			return java.util.Collections.emptyList();
		}
		int end = findNextMethodOffset(text, method.getOffset() + 1);
		String body = text.substring(method.getOffset(), end);
		java.util.List<String> result = new java.util.ArrayList<>();
		int pos = 0;
		while (pos < body.length()) {
			int start = body.indexOf("^use[", pos);
			if (start < 0) {
				break;
			}
			int pathStart = start + "^use[".length();
			int pathEnd = body.indexOf(']', pathStart);
			if (pathEnd < 0) {
				break;
			}
			String path = body.substring(pathStart, pathEnd).trim();
			String resolvedPath = substituteAutouseClassName(path, method.getParameterNames(), className);
			if (!resolvedPath.isEmpty() && resolvedPath.indexOf('$') < 0) {
				result.add(resolvedPath);
			}
			pos = pathEnd + 1;
		}
		return result;
	}

	private static @Nullable String readFileText(@NotNull VirtualFile file) {
		com.intellij.openapi.editor.Document document =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(file);
		if (document != null) {
			return document.getText();
		}
		try {
			return new String(file.contentsToByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException ignored) {
			return null;
		}
	}

	private static int findNextMethodOffset(@NotNull String text, int startOffset) {
		int pos = startOffset;
		while (pos < text.length()) {
			int lineStart = text.indexOf('\n', pos);
			if (lineStart < 0 || lineStart + 1 >= text.length()) {
				return text.length();
			}
			int candidate = lineStart + 1;
			if (text.charAt(candidate) == '@'
					&& candidate + 1 < text.length()
					&& (Character.isLetter(text.charAt(candidate + 1)) || text.charAt(candidate + 1) == '_')) {
				return candidate;
			}
			pos = candidate;
		}
		return text.length();
	}

	private static @NotNull String substituteAutouseClassName(
			@NotNull String path,
			@NotNull java.util.List<String> parameterNames,
			@NotNull String className
	) {
		String result = stripQuotes(path);
		for (String parameterName : parameterNames) {
			result = result.replace("${" + parameterName + "}", className);
			result = result.replace("$" + parameterName, className);
		}
		return result;
	}

	private static @NotNull String stripQuotes(@NotNull String value) {
		if (value.length() >= 2) {
			char first = value.charAt(0);
			char last = value.charAt(value.length() - 1);
			if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
				return value.substring(1, value.length() - 1);
			}
		}
		return value;
	}

	private static final class MemberSearchFiles {
		private final @NotNull java.util.List<VirtualFile> files;
		private final int classCount;

		private MemberSearchFiles(@NotNull java.util.List<VirtualFile> files, int classCount) {
			this.files = files;
			this.classCount = classCount;
		}
	}

	/**
	 * Автокомплит для известного типа — без резолвинга переменной.
	 * Используется для ^form:fields. где тип fields=hash уже известен из справочника.
	 */
	public static void completeForKnownType(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result
	) {
		if (DEBUG) System.out.println("[completeForKnownType] className=" + className);

		// Методы класса (^var.method[])
		addClassMethods(project, className, currentFile, cursorOffset, result);
		// Свойства встроенного класса
		addBuiltinClassProperties(className, result);
		// Пользовательские шаблоны с "."
		ru.artlebedev.parser3.lang.Parser3CompletionContributor.fillUserTemplates(result, ".");
	}

	/**
	 * Добавляет свойства (поля) встроенного класса в автокомплит.
	 * Например: $form:fields, $date:year, $env:PARSER_VERSION
	 */
	private static void addBuiltinClassProperties(
			@NotNull String className,
			@NotNull CompletionResultSet result
	) {
		java.util.List<Parser3BuiltinMethods.BuiltinCallable> properties =
				Parser3BuiltinMethods.getPropertiesForClass(className);

		for (Parser3BuiltinMethods.BuiltinCallable prop : properties) {
			ru.artlebedev.parser3.lang.Parser3DocLookupObject docObject =
					new ru.artlebedev.parser3.lang.Parser3DocLookupObject(
							className + "." + prop.name, prop.url, prop.description);

			String typeText = prop.returnType != null ? prop.returnType : className;

			LookupElementBuilder element = LookupElementBuilder
					.create(docObject, prop.name)
					.withIcon(Parser3Icons.FileVariable)
					.withTypeText(typeText, true)
					.withTailText(prop.description != null ? " " + prop.description : null, true)
					.withInsertHandler(P3VariableInsertHandler.INSTANCE);
			element.putUserData(RESOLVED_ELEMENT_KEY,
					P3ResolvedElement.builtin(prop.name, P3ResolvedElement.Kind.BUILTIN_PROPERTY,
							typeText, className + "." + prop.name));

			result.addElement(PrioritizedLookupElement.withPriority(element, 95));
		}
	}

	/**
	 * Добавляет только свойства класса (переменные + @GET_ геттеры) в автокомплит.
	 * Используется для контекста $var. — где доступны только свойства, не методы.
	 */
	public static void addClassProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			@NotNull java.util.Set<String> hiddenPropertyNames
	) {
		addResolvedClassProperties(
				project,
				className,
				currentFile,
				cursorOffset,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset),
				result,
				hiddenPropertyNames);
	}

	public static void addClassProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			@NotNull java.util.Set<String> hiddenPropertyNames,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		addResolvedClassProperties(
				project,
				className,
				currentFile,
				cursorOffset,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset),
				result,
				hiddenPropertyNames,
				insertHandlerFactory);
	}

	public static void addClassProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			@NotNull java.util.Set<String> hiddenPropertyNames
	) {
		if (visibleFiles.isEmpty()) {
			return;
		}
		addResolvedClassProperties(
				project,
				className,
				visibleFiles.get(0),
				0,
				visibleFiles,
				result,
				hiddenPropertyNames);
	}

	private static void addResolvedClassProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			@NotNull java.util.Set<String> hiddenPropertyNames,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3VariableIndex varIndex = P3VariableIndex.getInstance(project);
		java.util.List<P3ResolvedElement> elements = varIndex.resolveClassCompletionElements(
				className,
				P3ValueId.of("class:" + className),
				new ru.artlebedev.parser3.index.P3ResolverContext(
						project,
						currentFile,
						cursorOffset,
						visibleFiles,
						ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
						ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.READ
				),
				visibleFiles
		);
		addResolvedClassMemberElements(
				project,
				className,
				visibleFiles,
				filterResolvedClassMemberElements(elements, false),
				result,
				false,
				hiddenPropertyNames,
				insertHandlerFactory
		);
		if (DEBUG_PERF) System.out.println("[VarMethodCompl.PERF] addClassProperties('" + className + "'): " + (System.currentTimeMillis() - t0) + "ms");
	}

	private static void addResolvedClassProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			@NotNull java.util.Set<String> hiddenPropertyNames
	) {
		addResolvedClassProperties(
				project,
				className,
				currentFile,
				cursorOffset,
				visibleFiles,
				result,
				hiddenPropertyNames,
				null);
	}

	/**
	 * Добавляет только @GET_ свойства класса (без переменных).
	 * Используется в $self. и $var контексте, где переменные уже добавлены отдельно.
	 */
	public static void addGetterProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result
	) {
		addGetterProperties(
				project,
				className,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset),
				result);
	}

	public static void addGetterProperties(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		List<P3MethodDeclaration> methods = collectGetterMethods(project, className, visibleFiles);
		addGetterPropertiesFromMethods(project, className, methods, visibleFiles, result, true);
		if (DEBUG_PERF) System.out.println("[VarMethodCompl.PERF] addGetterProperties('" + className + "'): " + (System.currentTimeMillis() - t0) + "ms"
				+ " getters=" + methods.size());
	}

	public static void addGetterPropertiesFromMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<P3MethodDeclaration> methods,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			boolean appendDotForStructured
	) {
		addGetterPropertiesFromMethods(project, className, methods, visibleFiles, result, appendDotForStructured,
				java.util.Collections.emptySet());
	}

	public static void addGetterPropertiesFromMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<P3MethodDeclaration> methods,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			boolean appendDotForStructured,
			@NotNull java.util.Set<String> shadowedNames
	) {
		addGetterPropertiesFromMethods(project, className, methods, visibleFiles, result,
				appendDotForStructured, shadowedNames, null);
	}

	public static void addGetterPropertiesFromMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<P3MethodDeclaration> methods,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			boolean appendDotForStructured,
			@NotNull java.util.Set<String> shadowedNames,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		for (P3MethodDeclaration method : methods) {
			String propName = method.getName();
			if (shadowedNames.contains(propName)) {
				continue;
			}
			String tailText = "";
			if (method.getDocText() != null) {
				String firstLine = getFirstDocLine(method.getDocText());
				if (firstLine != null && !firstLine.isEmpty()) {
					tailText = " " + firstLine;
				}
			}

			P3ResolvedShape methodShape = resolveMethodCompletionShape(project, method, visibleFiles, className);
			String typeText = methodShape.className;

			P3ResolvedElement resolvedElement = P3ResolvedElement.sourceBacked(
					propName,
					P3ResolvedElement.Kind.GETTER,
					methodShape,
					P3ValueId.of("class:" + className),
					P3Provenance.Kind.GETTER,
					method.getFile(),
					method.getOffset(),
					"@GET_" + propName
			);
			addGetterPropertyLookup(propName, typeText, className, tailText, resolvedElement, result,
					appendDotForStructured, insertHandlerFactory);
		}
	}

	private static @NotNull P3ResolvedShape resolveMethodCompletionShape(
			@NotNull Project project,
			@NotNull P3MethodDeclaration method,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull String fallbackClassName
	) {
		P3ResolvedMethodResult resolvedResult = P3MethodDocTypeResolver.getInstance(project)
				.getMethodResolveResult(method.getName(), method.getOwnerClass(), visibleFiles);
		if (resolvedResult != null) {
			return resolvedResult.valueRef.shape;
		}
		return new P3ResolvedShape(
				method.getResultType() != null ? method.getResultType() : fallbackClassName,
				null,
				null,
				null
		);
	}

	private static void addGetterPropertyLookup(
			@NotNull String propName,
			@Nullable String typeText,
			@NotNull String fallbackClassName,
			@NotNull String tailText,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result
	) {
		addGetterPropertyLookup(propName, typeText, fallbackClassName, tailText, resolvedElement, result, true);
	}

	private static void addGetterPropertyLookup(
			@NotNull String propName,
			@Nullable String typeText,
			@NotNull String fallbackClassName,
			@NotNull String tailText,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result,
			boolean appendDotForStructured
	) {
		addGetterPropertyLookup(propName, typeText, fallbackClassName, tailText, resolvedElement, result,
				appendDotForStructured, null);
	}

	private static void addGetterPropertyLookup(
			@NotNull String propName,
			@Nullable String typeText,
			@NotNull String fallbackClassName,
			@NotNull String tailText,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result,
			boolean appendDotForStructured,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		boolean opensDotChain = appendDotForStructured
				? shouldAppendDotForPropertyType(typeText)
				: shouldOpenRootGetterChain(typeText);
		boolean needsDot = appendDotForStructured && opensDotChain;
		String insertText = needsDot ? propName + "." : propName;
		InsertHandler<LookupElement> handler = insertHandlerFactory != null
				? insertHandlerFactory.apply(opensDotChain)
				: opensDotChain ? createDotInsertHandler(needsDot) : P3VariableInsertHandler.INSTANCE;

		LookupElementBuilder element = LookupElementBuilder
				.create(insertText)
				.withIcon(Parser3Icons.FileVariable)
				.withTypeText(typeText != null ? typeText : fallbackClassName, true)
				.withTailText(tailText.isEmpty() ? null : tailText, true)
				.withPresentableText(opensDotChain ? propName + "." : propName)
				.withInsertHandler(handler);
		if (opensDotChain && !needsDot) {
			element = element.withLookupString(propName + ".");
		}
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		result.addElement(PrioritizedLookupElement.withPriority(element, 95));
	}

	/**
	 * Собирает имена свойств, которые Parser3 отдаёт через @GET_.
	 * Нужен вызывающим контрибьюторам, чтобы синтетическая read-chain не дублировала getter.
	 */
	public static @NotNull java.util.Set<String> collectGetterPropertyNames(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset
	) {
		return collectGetterPropertyNames(
				project,
				className,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset));
	}

	public static @NotNull java.util.Set<String> collectGetterPropertyNames(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles
	) {
		return collectGetterPropertyNames(collectGetterMethods(project, className, visibleFiles));
	}

	public static @NotNull java.util.Set<String> collectGetterPropertyNames(
			@NotNull List<P3MethodDeclaration> methods
	) {
		java.util.Set<String> result = new java.util.LinkedHashSet<>();
		for (P3MethodDeclaration method : methods) {
			result.add(method.getName());
		}
		return result;
	}

	public static @NotNull List<P3MethodDeclaration> collectGetterMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles
	) {
		if (Parser3BuiltinMethods.isBuiltinClass(className)) {
			return java.util.Collections.emptyList();
		}

		return P3MethodIndex.getInstance(project)
				.getCachedClassGetterMethods(className, visibleFiles);
	}

	private static @NotNull java.util.Set<String> collectBuiltinPropertyNames(@NotNull String className) {
		java.util.Set<String> result = new java.util.HashSet<>();
		for (Parser3BuiltinMethods.BuiltinCallable property : Parser3BuiltinMethods.getPropertiesForClass(className)) {
			result.add(property.name);
		}
		return result;
	}

	/**
	 * Добавляет методы класса в автокомплит.
	 * Определяет тип класса (встроенный или пользовательский) и вызывает соответствующий метод.
	 */
	public static void addClassMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result
	) {
		addClassMethods(
				project,
				className,
				currentFile,
				cursorOffset,
				result,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset));
	}

	private static void addClassMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3VariableIndex varIndex = P3VariableIndex.getInstance(project);
		java.util.List<P3ResolvedElement> elements = varIndex.resolveClassCompletionElements(
				className,
				P3ValueId.of("class:" + className),
				new ru.artlebedev.parser3.index.P3ResolverContext(
						project,
						currentFile,
						cursorOffset,
						visibleFiles,
						ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
						ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.CALL
				),
				visibleFiles
		);
		addResolvedClassMemberElements(
				project,
				className,
				visibleFiles,
				filterResolvedClassMemberElements(elements, true),
				result,
				true,
				java.util.Collections.emptySet()
		);
	}

	/**
	 * Добавляет методы встроенного класса Parser3 в автокомплит.
	 */
	private static void addBuiltinClassMethods(
			@NotNull String className,
			@NotNull CompletionResultSet result
	) {
		List<Parser3BuiltinMethods.BuiltinCallable> methods = Parser3BuiltinMethods.getMethodsForClass(className);

		for (Parser3BuiltinMethods.BuiltinCallable method : methods) {
			String methodName = method.name;
			String suffix = method.suffix != null ? method.suffix : "[]";

			// Формируем tailText с описанием
			String tailText = suffix;
			if (method.description != null && !method.description.isEmpty()) {
				tailText += " " + method.description;
			}

			LookupElementBuilder element = LookupElementBuilder
					.create(methodName)
					.withIcon(Parser3Icons.FileMethod)
					.withTypeText(className, true)
					.withTailText(tailText.isEmpty() ? null : " " + tailText, true)
					.withInsertHandler(P3MethodInsertHandler.withSuffix(suffix));
			element.putUserData(RESOLVED_ELEMENT_KEY,
					P3ResolvedElement.builtin(methodName, P3ResolvedElement.Kind.BUILTIN_METHOD,
							className, className + "." + methodName));

			// Высокий приоритет для встроенных методов
			result.addElement(PrioritizedLookupElement.withPriority(element, 100));
		}

		// Свойства встроенного класса — также видны через ^obj.field
		addBuiltinClassProperties(className, result);
	}

	private static void addAllBuiltinCallablesForUnknownReceiver(@NotNull CompletionResultSet result) {
		java.util.LinkedHashMap<String, Parser3BuiltinMethods.CaretConstructor> uniqueMethods = new java.util.LinkedHashMap<>();
		for (Parser3BuiltinMethods.CaretConstructor method : Parser3BuiltinMethods.getAllMethodsMeta()) {
			uniqueMethods.putIfAbsent(method.callable.name, method);
		}
		for (Parser3BuiltinMethods.CaretConstructor method : uniqueMethods.values()) {
			String methodName = method.callable.name;
			String suffix = method.callable.suffix != null ? method.callable.suffix : "[]";
			String tailText = suffix;
			if (method.callable.description != null && !method.callable.description.isEmpty()) {
				tailText += " " + method.callable.description;
			}

			LookupElementBuilder element = LookupElementBuilder
					.create(methodName)
					.withIcon(Parser3Icons.FileMethod)
					.withTypeText(method.className, true)
					.withTailText(tailText.isEmpty() ? null : " " + tailText, true)
					.withInsertHandler(P3MethodInsertHandler.withSuffix(suffix));
			element.putUserData(RESOLVED_ELEMENT_KEY,
					P3ResolvedElement.builtin(methodName, P3ResolvedElement.Kind.BUILTIN_METHOD,
							method.className, method.className + "." + methodName));

			result.addElement(PrioritizedLookupElement.withPriority(element, 100));
		}
	}

	/**
	 * Добавляет методы пользовательского класса в автокомплит.
	 */
	private static void addUserClassMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result
	) {
		addUserClassMethods(
				project,
				className,
				currentFile,
				cursorOffset,
				result,
				P3CompletionUtils.getVisibleFilesForClasses(project, currentFile, cursorOffset));
	}

	private static void addUserClassMethods(
			@NotNull Project project,
			@NotNull String className,
			@NotNull VirtualFile currentFile,
			int cursorOffset,
			@NotNull CompletionResultSet result,
			@NotNull List<VirtualFile> visibleFiles
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);

		// Ищем класс
		List<P3ClassDeclaration> classes = classIndex.findInFiles(className, visibleFiles);
		if (classes.isEmpty()) {
			return;
		}

		// Берём последний класс (может быть несколько partial)
		P3ClassDeclaration classDecl = classes.get(classes.size() - 1);

		// Собираем методы класса и его базовых классов
		List<P3MethodDeclaration> methods = new ArrayList<>();
		collectClassMethods(classDecl.getName(), methodIndex, classIndex, visibleFiles, methods, new ArrayList<>());

		// Добавляем методы в результат
		for (P3MethodDeclaration method : methods) {
			if (!method.getCallType().allowsDynamicCall()) {
				continue;
			}
			String methodName = method.getName();

			// Формируем tailText с параметрами и описанием
			String tailText = "";
			if (!method.getParameterNames().isEmpty()) {
				tailText = "[" + String.join(";", method.getParameterNames()) + "]";
			}
			if (method.getDocText() != null) {
				String firstLine = getFirstDocLine(method.getDocText());
				if (firstLine != null && !firstLine.isEmpty()) {
					tailText += " " + firstLine;
				}
			}

			// Создаём LookupElement с документацией
			LookupElementBuilder element = LookupElementBuilder
					.create(new P3UserMethodLookupObject(methodName, method), methodName)
					.withIcon(Parser3Icons.FileMethod)
					.withTypeText(className, true)
					.withTailText(tailText.isEmpty() ? null : " " + tailText, true)
					.withInsertHandler(P3MethodCallBracketStyle.insertHandlerFor(method));
			P3ResolvedElement resolvedElement = P3ResolvedElement.sourceBacked(
					methodName,
					method.isGetter() ? P3ResolvedElement.Kind.GETTER : P3ResolvedElement.Kind.METHOD,
					method.getResultType() != null ? method.getResultType() : className,
					null,
					null,
					null,
					P3ValueId.of("class:" + className),
					method.isGetter() ? P3Provenance.Kind.GETTER : P3Provenance.Kind.METHOD,
					method.getFile(),
					method.getOffset(),
					"@" + method.getName()
			);
			element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

			// Добавляем с высоким приоритетом
			result.addElement(com.intellij.codeInsight.completion.PrioritizedLookupElement.withPriority(element, 100));
		}

		// Добавляем переменные класса с типами (varName.)
		// Переменные класса ($self.var[^Type::...]) доступны как ^obj.varName.
		addClassVariables(project, className, classIndex, visibleFiles, result, methods, true, java.util.Collections.emptySet());
		if (DEBUG_PERF) System.out.println("[VarMethodCompl.PERF] addUserClassMethods('" + className + "'): " + (System.currentTimeMillis() - t0) + "ms");
	}

	/**
	 * Получает первую строку из текста документации.
	 */
	private static @Nullable String getFirstDocLine(@Nullable String docText) {
		if (docText == null || docText.isEmpty()) {
			return null;
		}
		int newlinePos = docText.indexOf('\n');
		if (newlinePos >= 0) {
			return docText.substring(0, newlinePos).trim();
		}
		return docText.trim();
	}

	/**
	 * Добавляет глобальные переменные класса (и его @BASE иерархии) с типами в автокомплит.
	 *
	 * @param appendDot true — добавляет "varName." (для ^var. контекста), false — "varName" (для $var. контекста)
	 */
	private static void addClassVariables(
			@NotNull Project project,
			@NotNull String className,
			@NotNull P3ClassIndex classIndex,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull CompletionResultSet result,
			@NotNull List<P3MethodDeclaration> existingMethods,
			boolean appendDot,
			@NotNull java.util.Set<String> hiddenVariableNames
	) {
		P3VariableIndex varTypeIndex = P3VariableIndex.getInstance(project);

		// Собираем имена методов — не добавляем переменные с такими же именами
		java.util.Set<String> methodNames = new java.util.HashSet<>();
		for (P3MethodDeclaration m : existingMethods) {
			methodNames.add(m.getName());
		}

		// Добавляем переменные в результат. Source/provenance приходит из P3VariableIndex,
		// чтобы completion и navigation работали от одного resolved element.
		for (P3ResolvedElement resolvedElement : varTypeIndex.getClassVariableCompletionElements(className, visibleFiles, !appendDot)) {
			String varName = resolvedElement.lookupName;
			String typeName = resolvedElement.shape.className;

			if (hiddenVariableNames.contains(varName)) continue;
			// Пропускаем если есть метод с таким именем
			if (methodNames.contains(varName)) continue;

			boolean needsDot = appendDot || shouldAppendDotForPropertyType(typeName);
			String insertText = needsDot ? varName + "." : varName;

			LookupElementBuilder element = LookupElementBuilder
					.create(insertText)
					.withIcon(Parser3Icons.FileVariable)
					.withTypeText(typeName != null && !typeName.isEmpty() ? typeName : null, true)
					.withPresentableText(insertText);

			if (needsDot) {
				element = element.withInsertHandler(createDotInsertHandler());
			} else {
				element = element.withInsertHandler(P3VariableInsertHandler.INSTANCE);
			}
			element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

			result.addElement(PrioritizedLookupElement.withPriority(element, 90));
		}
	}

	private static boolean shouldAppendDotForPropertyType(@Nullable String typeName) {
		if (typeName == null || typeName.isEmpty()) return false;
		if ("hash".equals(typeName) || "array".equals(typeName) || "table".equals(typeName) || "date".equals(typeName)) {
			return true;
		}
		return Parser3BuiltinMethods.isBuiltinClass(typeName);
	}

	private static boolean shouldOpenRootGetterChain(@Nullable String typeName) {
		if ("string".equals(typeName) || "int".equals(typeName) || "double".equals(typeName)
				|| "bool".equals(typeName) || "void".equals(typeName)) {
			return false;
		}
		return shouldAppendDotForPropertyType(typeName);
	}

	private static com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement> createDotInsertHandler() {
		return createDotInsertHandler(true);
	}

	private static com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement> createDotInsertHandler(
			boolean lookupContainsDot
	) {
		return (context, item) -> {
			// Удаляем остаток старого имени после вставки (только символы идентификатора).
			Document doc = context.getDocument();
			int tailOff = context.getTailOffset();
			CharSequence txt = doc.getCharsSequence();
			int endOff = P3VariableInsertHandler.skipIdentifierChars(txt, tailOff, txt.length());
			if (endOff > tailOff) {
				doc.deleteString(tailOff, endOff);
			}
			int newTail = context.getTailOffset();
			CharSequence newTxt = doc.getCharsSequence();
			if (lookupContainsDot) {
				// Удаляем дублирующую точку: lookup string "var." + существующая ".".
				if (newTail > 0 && newTail < newTxt.length()
						&& newTxt.charAt(newTail - 1) == '.' && newTxt.charAt(newTail) == '.') {
					doc.deleteString(newTail, newTail + 1);
				}
			} else {
				// Корневой getter сохраняет стабильный lookup-id без точки, но вставляет доступ к структуре.
				if (newTail >= newTxt.length() || newTxt.charAt(newTail) != '.') {
					doc.insertString(newTail, ".");
				}
				context.setTailOffset(newTail + 1);
				context.getEditor().getCaretModel().moveToOffset(newTail + 1);
			}
			// После вставки автоматически открываем popup с полями следующего уровня.
			com.intellij.codeInsight.AutoPopupController.getInstance(context.getProject())
					.scheduleAutoPopup(context.getEditor());
		};
	}

	/**
	 * Рекурсивно собирает методы класса и его базовых классов
	 */
	private static void collectClassMethods(
			@NotNull String className,
			@NotNull P3MethodIndex methodIndex,
			@NotNull P3ClassIndex classIndex,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull List<P3MethodDeclaration> result,
			@NotNull List<String> visitedClasses
	) {
		collectClassMethods(
				className,
				methodIndex,
				classIndex,
				visibleFiles,
				result,
				visitedClasses,
				new java.util.HashMap<>()
		);
	}

	private static void collectClassMethods(
			@NotNull String className,
			@NotNull P3MethodIndex methodIndex,
			@NotNull P3ClassIndex classIndex,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull List<P3MethodDeclaration> result,
			@NotNull List<String> visitedClasses,
			@NotNull java.util.Map<VirtualFile, List<P3MethodDeclaration>> fileMethodsCache
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		int scannedFiles = 0;
		int scannedMethods = 0;
		int addedMethods = 0;
		// Защита от циклических зависимостей
		if (visitedClasses.contains(className)) {
			return;
		}
		visitedClasses.add(className);

		// Находим все методы класса в видимых файлах
		for (VirtualFile file : visibleFiles) {
			com.intellij.openapi.progress.ProgressManager.checkCanceled();
			if (!file.isValid()) continue;
			scannedFiles++;

			List<P3MethodDeclaration> fileMethods = fileMethodsCache.computeIfAbsent(file, methodIndex::findInFile);
			scannedMethods += fileMethods.size();
			for (P3MethodDeclaration method : fileMethods) {
				// Проверяем что метод принадлежит нужному классу
				String ownerClass = getMethodOwnerClass(method, file, classIndex);
				if (className.equals(ownerClass)) {
					if (method.getCallType().allowsDynamicCall()) {
						result.add(method);
						addedMethods++;
					}
				}
			}
		}

		// Находим базовый класс
		List<P3ClassDeclaration> classes = classIndex.findInFiles(className, visibleFiles);
		if (!classes.isEmpty()) {
			P3ClassDeclaration classDecl = classes.get(classes.size() - 1);
			String baseClassName = classDecl.getBaseClassName();

			if (baseClassName != null) {
				// Рекурсивно собираем методы базового класса
				collectClassMethods(baseClassName, methodIndex, classIndex, visibleFiles, result, visitedClasses, fileMethodsCache);
			}
		}
		if (DEBUG_PERF) {
			System.out.println("[VarMethodCompl.PERF] collectClassMethods('" + className + "'): "
					+ (System.currentTimeMillis() - t0) + "ms"
					+ " visibleFiles=" + visibleFiles.size()
					+ " scannedFiles=" + scannedFiles
					+ " scannedMethods=" + scannedMethods
					+ " added=" + addedMethods
					+ " cacheFiles=" + fileMethodsCache.size());
		}
	}

	/**
	 * Определяет класс-владельца метода
	 */
	private static @Nullable String getMethodOwnerClass(
			@NotNull P3MethodDeclaration method,
			@NotNull VirtualFile file,
			@NotNull P3ClassIndex classIndex
	) {
		if (method.getOwnerClass() != null) {
			return method.getOwnerClass();
		}
		// Ищем класс на позиции метода
		P3ClassDeclaration classDecl = classIndex.findClassAtOffset(file, method.getOffset());
		return classDecl != null ? classDecl.getName() : null;
	}

	private static @NotNull java.util.Set<String> collectResolvedElementNames(
			@NotNull java.util.List<P3ResolvedElement> elements
	) {
		if (elements.isEmpty()) return java.util.Collections.emptySet();
		java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
		for (P3ResolvedElement element : elements) {
			result.add(element.lookupName);
		}
		return result;
	}

	private static @NotNull java.util.List<P3ResolvedElement> filterResolvedElements(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull java.util.Set<String> hiddenNames
	) {
		if (hiddenNames.isEmpty() || elements.isEmpty()) return elements;
		java.util.ArrayList<P3ResolvedElement> result = new java.util.ArrayList<>(elements.size());
		for (P3ResolvedElement element : elements) {
			if (!hiddenNames.contains(element.lookupName)) {
				result.add(element);
			}
		}
		return result;
	}

	private static @NotNull java.util.List<P3ResolvedElement> filterResolvedElementsByKind(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull P3ResolvedElement.Kind kind
	) {
		if (elements.isEmpty()) return elements;
		java.util.ArrayList<P3ResolvedElement> result = new java.util.ArrayList<>();
		for (P3ResolvedElement element : elements) {
			if (element.kind == kind) {
				result.add(element);
			}
		}
		return result;
	}

	public static @NotNull java.util.List<P3ResolvedElement> filterResolvedClassMemberElements(
			@NotNull java.util.List<P3ResolvedElement> elements,
			boolean caretDot
	) {
		if (elements.isEmpty()) return elements;
		java.util.ArrayList<P3ResolvedElement> result = new java.util.ArrayList<>();
		for (P3ResolvedElement element : elements) {
			if (element.kind == P3ResolvedElement.Kind.CLASS_PROPERTY
					|| element.kind == P3ResolvedElement.Kind.GETTER
					|| element.kind == P3ResolvedElement.Kind.BUILTIN_PROPERTY
					|| (caretDot && (element.kind == P3ResolvedElement.Kind.METHOD
					|| element.kind == P3ResolvedElement.Kind.BUILTIN_METHOD))) {
				result.add(element);
			}
		}
		return result;
	}

	public static void addResolvedClassMemberElements(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@NotNull java.util.Set<String> hiddenPropertyNames
	) {
		addResolvedClassMemberElements(
				project,
				className,
				visibleFiles,
				elements,
				result,
				caretDot,
				hiddenPropertyNames,
				null);
	}

	public static void addResolvedClassMemberElements(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result,
			boolean caretDot,
			@NotNull java.util.Set<String> hiddenPropertyNames,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		long allocationStart = P3CompletionPerfLog.now();
		int allocatedCount = 0;
		for (P3ResolvedElement element : elements) {
			if (!result.getPrefixMatcher().prefixMatches(element.lookupName)) {
				continue;
			}
			if (element.kind == P3ResolvedElement.Kind.CLASS_PROPERTY) {
				if (hiddenPropertyNames.contains(element.lookupName)) continue;
				addResolvedClassPropertyElement(element, result, caretDot, insertHandlerFactory);
				allocatedCount++;
			} else if (element.kind == P3ResolvedElement.Kind.GETTER) {
				addResolvedGetterElement(project, className, visibleFiles, element, result, insertHandlerFactory);
				allocatedCount++;
			} else if (element.kind == P3ResolvedElement.Kind.METHOD && caretDot) {
				addResolvedUserMethodElement(project, className, visibleFiles, element, result);
				allocatedCount++;
			} else if (element.kind == P3ResolvedElement.Kind.BUILTIN_PROPERTY) {
				String ownerClassName = element.builtinOwnerClass != null
						? element.builtinOwnerClass
						: element.shape.className;
				addResolvedBuiltinPropertyElement(ownerClassName, element, result);
				allocatedCount++;
			} else if (element.kind == P3ResolvedElement.Kind.BUILTIN_METHOD && caretDot) {
				addResolvedBuiltinMethodElement(element.shape.className, element, result);
				allocatedCount++;
			}
		}
		P3CompletionPerfLog.recordLookupAllocation("resolvedClassMembers", allocatedCount,
				allocationStart > 0 ? System.currentTimeMillis() - allocationStart : 0);
	}

	private static void addResolvedClassPropertyElement(
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		String varName = resolvedElement.lookupName;
		String typeName = resolvedElement.shape.className;
		boolean needsDot = appendDot || shouldAppendDotForPropertyType(typeName);
		String insertText = needsDot ? varName + "." : varName;
		InsertHandler<LookupElement> handler = insertHandlerFactory != null
				? insertHandlerFactory.apply(needsDot)
				: needsDot ? createDotInsertHandler() : P3VariableInsertHandler.INSTANCE;

		LookupElementBuilder element = LookupElementBuilder
				.create(insertText)
				.withIcon(Parser3Icons.FileVariable)
				.withTypeText(typeName != null && !typeName.isEmpty() ? typeName : null, true)
				.withPresentableText(insertText)
				.withInsertHandler(handler);
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		result.addElement(PrioritizedLookupElement.withPriority(element, 90));
	}

	private static void addResolvedGetterElement(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result,
			@Nullable Function<Boolean, InsertHandler<LookupElement>> insertHandlerFactory
	) {
		P3MethodDeclaration method = findResolvedMethodDeclaration(project, visibleFiles, resolvedElement);
		String tailText = "";
		if (method != null && method.getDocText() != null) {
			String firstLine = getFirstDocLine(method.getDocText());
			if (firstLine != null && !firstLine.isEmpty()) {
				tailText = " " + firstLine;
			}
		}
		String typeText = resolvedElement.shape.className;
		addGetterPropertyLookup(resolvedElement.lookupName, typeText, className, tailText, resolvedElement, result,
				true, insertHandlerFactory);
	}

	private static void addResolvedUserMethodElement(
			@NotNull Project project,
			@NotNull String className,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result
	) {
		String methodName = resolvedElement.lookupName;
		P3MethodDeclaration method = findResolvedMethodDeclaration(project, visibleFiles, resolvedElement);
		String tailText = "";
		if (method != null) {
			if (!method.getParameterNames().isEmpty()) {
				tailText = "[" + String.join(";", method.getParameterNames()) + "]";
			}
			if (method.getDocText() != null) {
				String firstLine = getFirstDocLine(method.getDocText());
				if (firstLine != null && !firstLine.isEmpty()) {
					tailText += " " + firstLine;
				}
			}
		}

		Object lookupObject = method != null ? new P3UserMethodLookupObject(methodName, method) : methodName;
		LookupElementBuilder element = LookupElementBuilder
				.create(lookupObject, methodName)
				.withIcon(Parser3Icons.FileMethod)
				.withTypeText(className, true)
				.withTailText(tailText.isEmpty() ? null : " " + tailText, true)
				.withInsertHandler(P3MethodCallBracketStyle.insertHandlerFor(method, resolvedElement));
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		result.addElement(PrioritizedLookupElement.withPriority(element, 100));
	}

	static @Nullable P3MethodDeclaration findResolvedMethodDeclaration(
			@NotNull Project project,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull P3ResolvedElement resolvedElement
	) {
		if (!resolvedElement.hasNavigationTarget
				|| resolvedElement.navigationFile == null) {
			return null;
		}
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> navigationFileMethods =
				methodIndex.findInFile(resolvedElement.navigationFile);
		P3MethodDeclaration nearestSameName = null;
		int nearestDistance = Integer.MAX_VALUE;
		for (P3MethodDeclaration declaration : navigationFileMethods) {
			if (resolvedElement.lookupName.equals(declaration.getName())
					&& declaration.getOffset() == resolvedElement.navigationOffset) {
				return declaration;
			}
			if (resolvedElement.lookupName.equals(declaration.getName())) {
				int distance = Math.abs(declaration.getOffset() - resolvedElement.navigationOffset);
				if (distance < nearestDistance) {
					nearestSameName = declaration;
					nearestDistance = distance;
				}
			}
		}
		if (nearestSameName != null) {
			return nearestSameName;
		}
		for (VirtualFile file : visibleFiles) {
			if (!file.equals(resolvedElement.navigationFile)) continue;
			for (P3MethodDeclaration declaration : navigationFileMethods) {
				if (resolvedElement.lookupName.equals(declaration.getName())
						&& declaration.getOffset() == resolvedElement.navigationOffset) {
					return declaration;
				}
			}
		}
		return null;
	}

	private static void addResolvedBuiltinPropertyElement(
			@NotNull String className,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result
	) {
		Parser3BuiltinMethods.BuiltinCallable property = findBuiltinCallable(
				Parser3BuiltinMethods.getPropertiesForClass(className),
				resolvedElement.lookupName
		);
		String typeText = property != null && property.returnType != null ? property.returnType : resolvedElement.shape.className;
		ru.artlebedev.parser3.lang.Parser3DocLookupObject docObject =
				new ru.artlebedev.parser3.lang.Parser3DocLookupObject(
						className + "." + resolvedElement.lookupName,
						property != null ? property.url : null,
						property != null ? property.description : null);

		LookupElementBuilder element = LookupElementBuilder
				.create(docObject, resolvedElement.lookupName)
				.withIcon(Parser3Icons.FileVariable)
				.withTypeText(typeText, true)
				.withTailText(property != null && property.description != null ? " " + property.description : null, true)
				.withInsertHandler(P3VariableInsertHandler.INSTANCE);
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		result.addElement(PrioritizedLookupElement.withPriority(element, 95));
	}

	private static void addResolvedBuiltinMethodElement(
			@NotNull String className,
			@NotNull P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result
	) {
		Parser3BuiltinMethods.BuiltinCallable method = findBuiltinCallable(
				Parser3BuiltinMethods.getMethodsForClass(className),
				resolvedElement.lookupName
		);
		String suffix = method != null && method.suffix != null ? method.suffix : "[]";
		String tailText = suffix;
		if (method != null && method.description != null && !method.description.isEmpty()) {
			tailText += " " + method.description;
		}

		LookupElementBuilder element = LookupElementBuilder
				.create(resolvedElement.lookupName)
				.withIcon(Parser3Icons.FileMethod)
				.withTypeText(className, true)
				.withTailText(tailText.isEmpty() ? null : " " + tailText, true)
				.withInsertHandler(P3MethodInsertHandler.withSuffix(suffix));
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		result.addElement(PrioritizedLookupElement.withPriority(element, 100));
	}

	private static @Nullable Parser3BuiltinMethods.BuiltinCallable findBuiltinCallable(
			@NotNull List<Parser3BuiltinMethods.BuiltinCallable> callables,
			@NotNull String name
	) {
		for (Parser3BuiltinMethods.BuiltinCallable callable : callables) {
			if (name.equals(callable.name)) {
				return callable;
			}
		}
		return null;
	}

	public static void addResolvedElements(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable String parentClassName,
			@Nullable String closingSuffix,
			@Nullable String normalizedVarKey,
			@Nullable String currentFileText,
			int cursorOffset,
			@Nullable VirtualFile currentFile
	) {
		addResolvedHashElements(elements, result, appendDot, parentClassName, closingSuffix,
				normalizedVarKey, currentFileText, cursorOffset, currentFile);
	}

	private static void addResolvedHashElements(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable String parentClassName,
			@Nullable String closingSuffix,
			@Nullable String normalizedVarKey,
			@Nullable String currentFileText,
			int cursorOffset,
			@Nullable VirtualFile currentFile
	) {
		long allocationStart = P3CompletionPerfLog.now();
		String tailLabel = "array".equals(parentClassName) ? " array element" : " hash key";
		java.util.List<P3ResolvedElement> completionElements = new java.util.ArrayList<>(elements);
		java.util.Set<String> completionNames = new java.util.LinkedHashSet<>();
		for (P3ResolvedElement element : elements) {
			completionNames.add(element.lookupName);
		}
		int allocatedCount = 0;
		for (P3ResolvedElement resolvedElement : completionElements) {
			String keyName = resolvedElement.lookupName;
			// Пропускаем wildcard ключ "*" — он служебный (для hash::sql, array::sql)
			if ("*".equals(keyName)) continue;
			boolean needsBrackets = !isSimpleDotKey(keyName);
			if (!result.getPrefixMatcher().prefixMatches(keyName)
					&& (!needsBrackets
					|| !result.getPrefixMatcher().prefixMatches("[" + keyName + "]"))) {
				continue;
			}
			ru.artlebedev.parser3.index.P3HashEntry info = resolvedElement.hashEntry;
			if (info == null) continue;
			if (isHiddenHashMutationEntry(info)) continue;

			// Определяем, нужна ли точка после ключа.
			// В контексте ^var. (appendDot=true) — всегда точка (у значения всегда есть методы).
			// В контексте $var. (appendDot=false) — только если есть доказанная вложенная структура или известный тип.
			boolean scalarMethodResult = isScalarMethodResultHashEntry(info);
			boolean needsDot = appendDot || (!scalarMethodResult && (hasNestedCompletionKeysForDot(info)
					|| "table".equals(info.className)
					|| (!"hash".equals(info.className)
					&& !ru.artlebedev.parser3.index.P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className)
					&& ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(info.className))));
			if (DEBUG) System.out.println("[addHashKeys] key=" + keyName + " needsDot=" + needsDot + " className=" + info.className + " nestedKeys=" + (info.nestedKeys != null ? info.nestedKeys.keySet() : "null") + " hasNestedKeys=" + info.hasNestedKeys());
			String displayType = ru.artlebedev.parser3.index.P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className)
					? null : info.className;
			ExceptionFieldMeta exceptionMeta = getExceptionFieldMeta(completionNames, keyName);
			if (exceptionMeta != null) {
				displayType = exceptionMeta.typeText;
			}
			String displayTailText = exceptionMeta != null
					? " " + exceptionMeta.description
					: info.description != null ? " " + info.description : tailLabel;

			String insertText;
			String displayText;
			if (needsBrackets) {
				// Для table: скобки уже добавляются в addTableColumns, для hash — добавляем здесь
				insertText = needsDot ? "[" + keyName + "]." : "[" + keyName + "]";
				displayText = "[" + keyName + "]" + (needsDot ? "." : "");
			} else {
				insertText = needsDot ? keyName + "." : keyName;
				displayText = insertText;
			}

			LookupElementBuilder element = LookupElementBuilder
					.create(insertText)
					.withIcon(Parser3Icons.FileVariable)
					.withTypeText(displayType, true)
					.withPresentableText(displayText)
					.withTailText(displayTailText, true);
			element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);
			if (needsBrackets) {
				element = element.withLookupString(keyName);
			}

			com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement> handler;
			if (needsBrackets) {
				// Ключ с пробелами: [key name] или [key name].
				final boolean finalNeedsDot = needsDot;
				handler = (context, item) -> {
					Document doc = context.getDocument();
					int tailOff = context.getTailOffset();
					CharSequence txt = doc.getCharsSequence();
					// Удаляем остаток старого идентификатора
					int endOff = P3VariableInsertHandler.skipIdentifierChars(txt, tailOff, txt.length());
					if (endOff > tailOff) {
						doc.deleteString(tailOff, endOff);
					}
					if (finalNeedsDot) {
						// Удаляем дублирующую точку
						int newTail = context.getTailOffset();
						CharSequence newTxt = doc.getCharsSequence();
						if (newTail > 0 && newTail < newTxt.length()
								&& newTxt.charAt(newTail - 1) == '.' && newTxt.charAt(newTail) == '.') {
							doc.deleteString(newTail, newTail + 1);
						}
						com.intellij.codeInsight.AutoPopupController.getInstance(context.getProject())
								.scheduleAutoPopup(context.getEditor());
					}
				};
			} else if (needsDot) {
				handler = (context, item) -> {
					// Удаляем остаток старого имени
					Document doc = context.getDocument();
					int tailOff = context.getTailOffset();
					CharSequence txt = doc.getCharsSequence();
					int endOff = P3VariableInsertHandler.skipIdentifierChars(txt, tailOff, txt.length());
					if (endOff > tailOff) {
						doc.deleteString(tailOff, endOff);
					}
					// Удаляем дублирующую точку
					int newTail = context.getTailOffset();
					CharSequence newTxt = doc.getCharsSequence();
					if (newTail > 0 && newTail < newTxt.length()
							&& newTxt.charAt(newTail - 1) == '.' && newTxt.charAt(newTail) == '.') {
						doc.deleteString(newTail, newTail + 1);
					}
					// Автоматически открываем popup с подключами/методами
					com.intellij.codeInsight.AutoPopupController.getInstance(context.getProject())
							.scheduleAutoPopup(context.getEditor());
				};
			} else {
				handler = P3VariableInsertHandler.INSTANCE;
			}

			if (closingSuffix != null) {
				handler = wrapInsertHandlerWithSuffix(handler, closingSuffix);
			}
			element = element.withInsertHandler(handler);

			// Хеш-ключи — выше методов (110 > 100), т.к. это конкретные данные объекта
			result.addElement(PrioritizedLookupElement.withPriority(element, 110));
			allocatedCount++;
		}
		P3CompletionPerfLog.recordLookupAllocation("resolvedHashElements", allocatedCount,
				allocationStart > 0 ? System.currentTimeMillis() - allocationStart : 0);
	}

	/**
	 * Добавляет ключи хеша как значения аргумента ^хеш.delete[ключ].
	 * В отличие от dotpath completion здесь нельзя дописывать точку после вложенных ключей.
	 */
	public static void addHashDeleteKeys(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result
	) {
		addResolvedHashDeleteKeys(elements, result);
	}

	private static void addResolvedHashDeleteKeys(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@NotNull CompletionResultSet result
	) {
		for (P3ResolvedElement resolvedElement : elements) {
			if (resolvedElement.kind != P3ResolvedElement.Kind.HASH_KEY || resolvedElement.hashEntry == null) continue;
			String keyName = resolvedElement.lookupName;
			if ("*".equals(keyName)) continue;

			ru.artlebedev.parser3.index.P3HashEntry info = resolvedElement.hashEntry;
			if (isHiddenHashMutationEntry(info)) continue;
			String displayType = info != null
					&& info.className != null
					&& !ru.artlebedev.parser3.index.P3VariableFileIndex.UNKNOWN_TYPE.equals(info.className)
					? info.className : null;

			LookupElementBuilder element = LookupElementBuilder
					.create(keyName)
					.withIcon(Parser3Icons.FileVariable)
					.withTypeText(displayType, true)
					.withPresentableText(keyName)
					.withTailText(" hash key", true)
					.withInsertHandler(P3VariableInsertHandler.INSTANCE);
			element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

			result.addElement(PrioritizedLookupElement.withPriority(element, 110));
		}
	}

	private static boolean isHiddenHashMutationEntry(@Nullable ru.artlebedev.parser3.index.P3HashEntry info) {
		return info != null && "__deleted__".equals(info.className);
	}

	private static boolean isScalarMethodResultHashEntry(@NotNull ru.artlebedev.parser3.index.P3HashEntry info) {
		if (info.nestedKeys != null && !info.nestedKeys.isEmpty()) return false;
		if (info.methodName != null && !info.methodName.isEmpty()) return true;
		return "int".equals(info.className)
				|| "double".equals(info.className)
				|| "bool".equals(info.className)
				|| "string".equals(info.className);
	}

	private static boolean hasNestedCompletionKeysForDot(@NotNull ru.artlebedev.parser3.index.P3HashEntry info) {
		return hasNestedCompletionKeysForDot(info.nestedKeys, info.syntheticReadChain);
	}

	private static boolean hasNestedCompletionKeysForDot(
			@Nullable java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> nestedKeys,
			boolean parentSyntheticReadChain
	) {
		if (nestedKeys == null || nestedKeys.isEmpty()) return false;
		for (java.util.Map.Entry<String, ru.artlebedev.parser3.index.P3HashEntry> entry : nestedKeys.entrySet()) {
			if (entry.getValue() == null || isHiddenHashMutationEntry(entry.getValue())) {
				continue;
			}
			if (!"*".equals(entry.getKey())) {
				return true;
			}
			if (parentSyntheticReadChain && nestedKeys.size() == 1 && entry.getValue().syntheticReadChain) {
				return true;
			}
			if (isStructuredWildcardEntryForDot(entry.getValue())) {
				return true;
			}
		}
		return false;
	}

	private static boolean isStructuredWildcardEntryForDot(@NotNull ru.artlebedev.parser3.index.P3HashEntry entry) {
		if (entry.columns != null && !entry.columns.isEmpty()) return true;
		if (entry.columnShape != null && !entry.columnShape.isEmpty()) return true;
		if (hasNestedCompletionKeysForDot(entry.nestedKeys, entry.syntheticReadChain)) return true;
		if ("table".equals(entry.className)) return true;
		return !"hash".equals(entry.className)
				&& !ru.artlebedev.parser3.index.P3VariableFileIndex.UNKNOWN_TYPE.equals(entry.className)
				&& ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(entry.className);
	}

	/**
	 * Добавляет колонки таблицы в автокомплит.
	 * Колонки показываются как свойства с типом string.
	 *
	 * @param columns список колонок таблицы
	 * @param result результат автокомплита
	 * @param appendDot true для ^var. контекста (добавляет точку), false для $var.
	 */
	public static void addTableColumns(
			@Nullable java.util.List<String> columns,
			@NotNull CompletionResultSet result,
			boolean appendDot
	) {
		addTableColumns(columns, null, result, appendDot, null);
	}

	public static void addTableColumns(
			@Nullable java.util.List<String> columns,
			@Nullable String columnShape,
			@NotNull CompletionResultSet result,
			boolean appendDot
	) {
		addTableColumns(columns, columnShape, result, appendDot, null);
	}

	public static void addTableColumns(
			@Nullable java.util.List<String> columns,
			@Nullable String columnShape,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable String closingSuffix
	) {
		if (columns == null || columns.isEmpty()) return;
		String effectiveColumnShape = columnShape != null
				? columnShape
				: P3VariableFileIndex.inferDocumentedColumnShape(columns);

		for (String colName : columns) {
			addTableColumnLookup(colName, effectiveColumnShape, null, result, appendDot, closingSuffix);
		}
	}

	private static void addResolvedTableColumns(
			@NotNull java.util.List<P3ResolvedElement> elements,
			@Nullable String fallbackColumnShape,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable String closingSuffix
	) {
		String inferredColumnShape = fallbackColumnShape != null
				? fallbackColumnShape
				: inferColumnShapeFromResolvedElements(elements);
		for (P3ResolvedElement element : elements) {
			String columnShape = element.shape.columnShape != null
					? element.shape.columnShape
					: inferredColumnShape;
			addTableColumnLookup(
					element.lookupName,
					columnShape,
					element,
					result,
					appendDot,
					closingSuffix
			);
		}
	}

	private static @Nullable String inferColumnShapeFromResolvedElements(
			@NotNull java.util.List<P3ResolvedElement> elements
	) {
		if (elements.isEmpty()) return null;
		java.util.ArrayList<String> columns = new java.util.ArrayList<>(elements.size());
		for (P3ResolvedElement element : elements) {
			columns.add(element.lookupName);
		}
		return P3VariableFileIndex.inferDocumentedColumnShape(columns);
	}

	private static void addTableColumnLookup(
			@NotNull String colName,
			@Nullable String columnShape,
			@Nullable P3ResolvedElement resolvedElement,
			@NotNull CompletionResultSet result,
			boolean appendDot,
			@Nullable String closingSuffix
	) {
		boolean hasSpace = colName.contains(" ") || colName.contains("(") || colName.contains(")") || colName.contains("*");

		// Для колонок с пробелами/спецсимволами: вставляем [col name].
		// Для обычных: вставляем colName или colName. при completion методов.
		String displayText;
		String insertText;
		if (hasSpace) {
			displayText = "[" + colName + "]";
			insertText = appendDot ? "[" + colName + "]." : "[" + colName + "]";
		} else {
			displayText = appendDot ? colName + "." : colName;
			insertText = displayText;
		}

		String description = P3VariableFileIndex.getColumnDescription(columnShape, colName);
		String tailText = description != null ? " " + description : " column";
		LookupElementBuilder element = LookupElementBuilder
				.create(insertText)
				.withIcon(Parser3Icons.FileVariable)
				.withTypeText("string", true)
				.withPresentableText(displayText)
				.withTailText(tailText, true);
		if (resolvedElement == null) {
			return;
		}
		element.putUserData(RESOLVED_ELEMENT_KEY, resolvedElement);

		com.intellij.codeInsight.completion.InsertHandler<com.intellij.codeInsight.lookup.LookupElement> handler;
		if (hasSpace) {
			// Для [col name] — специальный InsertHandler.
			handler = (context, item) -> {
				Document doc = context.getDocument();
				int tailOff = context.getTailOffset();
				CharSequence txt = doc.getCharsSequence();
				// Удаляем остаток старого имени.
				int endOff = P3VariableInsertHandler.skipIdentifierChars(txt, tailOff, txt.length());
				if (endOff > tailOff) {
					doc.deleteString(tailOff, endOff);
				}
			};
		} else if (appendDot) {
			handler = (context, item) -> {
				Document doc = context.getDocument();
				int tailOff = context.getTailOffset();
				CharSequence txt = doc.getCharsSequence();
				int endOff = P3VariableInsertHandler.skipIdentifierChars(txt, tailOff, txt.length());
				if (endOff > tailOff) {
					doc.deleteString(tailOff, endOff);
				}
				int newTail = context.getTailOffset();
				CharSequence newTxt = doc.getCharsSequence();
				if (newTail > 0 && newTail < newTxt.length()
						&& newTxt.charAt(newTail - 1) == '.' && newTxt.charAt(newTail) == '.') {
					doc.deleteString(newTail, newTail + 1);
				}
				com.intellij.codeInsight.AutoPopupController.getInstance(context.getProject())
						.scheduleAutoPopup(context.getEditor());
			};
		} else {
			handler = P3VariableInsertHandler.INSTANCE;
		}

		if (closingSuffix != null) {
			handler = wrapInsertHandlerWithSuffix(handler, closingSuffix);
		}
		element = element.withInsertHandler(handler);

		result.addElement(PrioritizedLookupElement.withPriority(element, 95));
	}

	private static @Nullable ExceptionFieldMeta getExceptionFieldMeta(
			@NotNull java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> hashKeys,
			@NotNull String keyName
	) {
		return getExceptionFieldMeta(hashKeys.keySet(), keyName);
	}

	private static @Nullable ExceptionFieldMeta getExceptionFieldMeta(
			@NotNull java.util.Set<String> hashKeys,
			@NotNull String keyName
	) {
		if (!EXCEPTION_FIELD_META.containsKey(keyName)) return null;
		if (!hashKeys.containsAll(EXCEPTION_FIELD_META.keySet())) return null;
		return EXCEPTION_FIELD_META.get(keyName);
	}

	private static @NotNull java.util.Map<String, ExceptionFieldMeta> createExceptionFieldMeta() {
		java.util.Map<String, ExceptionFieldMeta> result = new java.util.LinkedHashMap<>();
		result.put("type", new ExceptionFieldMeta("string", "тип ошибки"));
		result.put("source", new ExceptionFieldMeta("string", "источник ошибки"));
		result.put("comment", new ExceptionFieldMeta("string", "текст ошибки"));
		result.put("file", new ExceptionFieldMeta("string", "файл, где произошла ошибка"));
		result.put("lineno", new ExceptionFieldMeta("int", "номер строки, где произошла ошибка"));
		result.put("colno", new ExceptionFieldMeta("int", "номер колонки, где произошла ошибка"));
		result.put("handled", new ExceptionFieldMeta("bool", "флаг, что ошибка обработана"));
		return java.util.Collections.unmodifiableMap(result);
	}

	private static boolean isSimpleDotKey(@NotNull String keyName) {
		if (keyName.isEmpty()) return false;
		if (!Parser3IdentifierUtils.isIdentifierStart(keyName.charAt(0))) return false;
		for (int i = 1; i < keyName.length(); i++) {
			if (!Parser3IdentifierUtils.isVariableIdentifierChar(keyName.charAt(i))) {
				return false;
			}
		}
		return true;
	}
}
