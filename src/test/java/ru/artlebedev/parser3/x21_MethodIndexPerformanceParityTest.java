package ru.artlebedev.parser3;

import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3HashEntry;
import ru.artlebedev.parser3.index.P3MethodFileAnalysisContext;
import ru.artlebedev.parser3.index.P3MethodFileIndex;
import ru.artlebedev.parser3.index.P3MethodIndexBenchmarkAccess;
import ru.artlebedev.parser3.index.P3MethodResultResolver;
import ru.artlebedev.parser3.index.P3ResolvedValue;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableParser;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Фиксирует полные данные method index перед оптимизацией индексатора.
 */
public final class x21_MethodIndexPerformanceParityTest extends Parser3TestCase {

	private static final String EXPECTED_SERIALIZED_METHOD_INFO =
			"AAAAAQAAALwBAAdDYXRhbG9nAAAAAQAEaXRlbQEAadCX0LDQs9GA0YPQttCw0LXRgiDQtNCw0L3QvdGL0LUKJGl0ZW0oc3RyaW5nKSDQuNC00LXQvdGC0LjRhNC40LrQsNGC0L7RgAokcmVzdWx0KGhhc2gpINGA0LXQt9GD0LvRjNGC0LDRggAAAAEABGl0ZW0BAAZzdHJpbmcBABrQuNC00LXQvdGC0LjRhNC40LrQsNGC0L7RgAEABnJlc3VsdAEABGhhc2gBABLRgNC10LfRg9C70YzRgtCw0YIBAARoYXNoAAAAAAAAAAAAAAAAAwACaWQAAAAAAPoAAAAAAAAAE2hhc2hzcmNfYXQKMjQ5Cml0ZW0AAAAAAAAAAAAAAAAAAAVpdGVtcwAFdGFibGUAAAEHAAAAAAAAAAAAAAAAAAAAAAIAB2l0ZW1faWQABXRpdGxlAAAAAAAHZGV0YWlscwAEaGFzaAAAANYABnNvdXJjZQAAAARzZWxmAAAAAAAAAAAAAAAAAAABAARjb2RlAAAAAAA1AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAEABlNUQVRJQw==";

	public void testMethodIndexKeepsCompleteMethodInfoAndSerializedBytes() throws Exception {
		String content =
				"@CLASS\n" +
						"Catalog\n" +
						"@OPTIONS\n" +
						"static\n" +
						"@source[]\n" +
						"$result[\n" +
						"\t$.code[test_code]\n" +
						"]\n" +
						"####################\n" +
						"# Загружает данные\n" +
						"# $item(string) идентификатор\n" +
						"# $result(hash) результат\n" +
						"####################\n" +
						"@static:GET_profile[item]\n" +
						"$source[^self.source[]]\n" +
						"$result[\n" +
						"\t$.id[$item]\n" +
						"\t$.items[^table::sql{SELECT item_id, title FROM items}]\n" +
						"\t$.details[$source]\n" +
						"]\n";
		VirtualFile file = createParser3FileInDir("www/classes/Catalog.p", content);
		DumbService.getInstance(getProject()).waitForSmartMode();

		P3MethodFileIndex.MethodInfo info = findMethodInfo(file, "profile");
		assertEquals("MethodInfo должен сохранить offset объявления",
				content.indexOf("@static:GET_profile"), info.offset);
		assertEquals("MethodInfo должен сохранить owner class", "Catalog", info.ownerClass);
		assertEquals("MethodInfo должен сохранить параметры", List.of("item"), info.parameterNames);
		assertEquals("MethodInfo должен сохранить полный doc text",
				"Загружает данные\n$item(string) идентификатор\n$result(hash) результат",
				info.docText);
		assertEquals("MethodInfo должен сохранить один doc parameter", 1, info.docParams.size());
		assertDocParam(info.docParams.get(0), "item", "string", "идентификатор");
		assertNotNull("MethodInfo должен сохранить doc result", info.docResult);
		assertDocParam(info.docResult, "result", "hash", "результат");
		assertTrue("GET_ объявление должно индексироваться как getter", info.isGetter);
		assertEquals("Явный static call type должен сохраниться", P3MethodCallType.STATIC, info.callType);

		P3ResolvedValue inferred = info.inferredResult;
		assertNotNull("MethodInfo должен сохранить inferredResult", inferred);
		assertEquals("Результат getter-а должен оставаться hash", "hash", inferred.className);
		assertNotNull("Результат getter-а должен сохранить hash keys", inferred.hashKeys);
		assertTrue("Результат getter-а должен сохранить id", inferred.hashKeys.containsKey("id"));
		P3HashEntry items = inferred.hashKeys.get("items");
		assertNotNull("Результат getter-а должен сохранить table entry", items);
		assertEquals("Table entry должен сохранить тип", "table", items.className);
		assertEquals("Table entry должен сохранить колонки",
				List.of("item_id", "title"), items.columns);
		P3HashEntry details = inferred.hashKeys.get("details");
		assertNotNull("Результат getter-а должен сохранить source entry", details);
		assertNotNull("Source entry должен сохранить nested keys", details.nestedKeys);
		assertTrue("Source entry должен сохранить nested code", details.nestedKeys.containsKey("code"));

		P3MethodFileIndex index = new P3MethodFileIndex();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			index.getValueExternalizer().save(out, List.of(info));
		}
		String serialized = Base64.getEncoder().encodeToString(bytes.toByteArray());
		assertEquals("Serialized MethodInfo изменился; actual=" + serialized,
				EXPECTED_SERIALIZED_METHOD_INFO, serialized);
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			assertEquals("MethodInfo должен проходить точный serialization round-trip",
					List.of(info), index.getValueExternalizer().read(in));
		}
	}

	public void testMethodFileAnalysisKeepsMutationMethodCallCycles() {
		String content =
				"@CLASS\n" +
						"Catalog\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"@first[]\n" +
						"$result[^array::create[]]\n" +
						"^result.push[^self.second[]]\n" +
						"^result.push[$.first_code[first]]\n" +
						"@second[]\n" +
						"$result[^array::create[]]\n" +
						"^result.push[^self.first[]]\n" +
						"^result.push[$.second_code[second]]\n" +
						"@entry[]\n" +
						"$result[^array::create[]]\n" +
						"^result.push[^self.first[]]\n";
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, classes);
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableParser.parse(content, classes, methods);
		P3MethodFileAnalysisContext analysisContext = P3MethodFileAnalysisContext.create(content);

		assertEquals("Fixture и file analysis должны видеть одинаковые методы",
				methods.size(), analysisContext.methods().size());
		for (int i = 0; i < methods.size(); i++) {
			Parser3ClassUtils.MethodBoundary method = methods.get(i);
			P3ResolvedValue legacy = P3MethodResultResolver.inferResult(content, method, () -> variables);
			P3ResolvedValue optimized = analysisContext.inferResult(analysisContext.methods().get(i));
			assertEquals("Mutation method-call cycle изменил inferred result для " + method.name,
					legacy, optimized);
		}
	}

	public void testMethodBoundariesStayExactAcrossMainAndPartialClasses() {
		String content =
				"@main_one[]\n" +
						"$result[first]\n" +
						"@main_two[][local_value]\n" +
						"$result[second]\n" +
						"@CLASS\n" +
						"Catalog\n" +
						"@part_one[]\n" +
						"$result[one]\n" +
						"@part_two[]\n" +
						"$result[two]\n" +
						"@CLASS\n" +
						"Other\n" +
						"@other[]\n" +
						"$result[other]\n" +
						"@CLASS\n" +
						"Catalog\n" +
						"@part_three[]\n" +
						"$result[three]\n";
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, classes);

		assertEquals("Fixture должен содержать все методы", 6, methods.size());
		assertBoundary(methods.get(0), "main_one", content.indexOf("@main_one"),
				content.indexOf("@main_two"), null, false);
		assertBoundary(methods.get(1), "main_two", content.indexOf("@main_two"),
				content.indexOf("@CLASS"), null, false);
		assertBoundary(methods.get(2), "part_one", content.indexOf("@part_one"),
				content.indexOf("@part_two"), "Catalog", false);
		assertBoundary(methods.get(3), "part_two", content.indexOf("@part_two"),
				content.indexOf("@CLASS", content.indexOf("@CLASS") + 1), "Catalog", false);
		assertBoundary(methods.get(4), "other", content.indexOf("@other"),
				content.lastIndexOf("@CLASS"), "Other", false);
		assertBoundary(methods.get(5), "part_three", content.indexOf("@part_three"),
				content.length() + 1, "Catalog", false);
		assertEquals("Конкретный список locals должен сохраняться",
				java.util.Set.of("local_value"), methods.get(1).localVarNames);
		assertEquals("Owner method внутри MAIN должен сохраняться", "main_one",
				Parser3ClassUtils.findOwnerMethod(content.indexOf("$result[first]"), methods).name);
		assertEquals("Owner method внутри partial class должен сохраняться", "part_three",
				Parser3ClassUtils.findOwnerMethod(content.indexOf("$result[three]"), methods).name);
		assertNull("Между @CLASS и первым методом owner method отсутствует",
				Parser3ClassUtils.findOwnerMethod(content.lastIndexOf("@CLASS") + "@CLASS\n".length(), methods));
	}

	public void testVariableParserKeepsCommentAndGuardedFallbackSemantics() {
		String content =
				"@CLASS\n" +
						"Catalog\n" +
						"@commented[]\n" +
						"^rem{$result[$.hidden_rem[no]]}\n" +
						"# $result[$.hidden_line[no]]\n" +
						"$result[$.visible[yes]]\n" +
						"@guarded[]\n" +
						"^if(!$result){\n" +
						"\t$result[$.fallback[yes]]\n" +
						"}\n" +
						"@unclosed[]\n" +
						"^rem{$result[$.hidden_unclosed[no]]\n";
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, classes);
		List<P3VariableFileIndex.VariableRecord> results =
				P3VariableParser.parse(content, classes, methods).get("result");

		assertNotNull("Fixture должен содержать реальные присваивания result", results);
		assertTrue("Обычное присваивание после комментариев должно сохраниться",
				results.stream().anyMatch(record -> record.offset == content.indexOf("$result[$.visible")));
		P3VariableFileIndex.VariableRecord fallback = results.stream()
				.filter(record -> record.offset == content.indexOf("$result[$.fallback"))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Fallback-присваивание должно сохраниться"));
		assertTrue("Присваивание внутри ^if(!$result) должно сохранить fallback-маркер",
				fallback.isAdditive);
		assertFalse("Закрытый ^rem не должен создавать result",
				results.stream().anyMatch(record -> record.offset == content.indexOf("$result[$.hidden_rem")));
		assertFalse("Строчный комментарий не должен создавать result",
				results.stream().anyMatch(record -> record.offset == content.indexOf("$result[$.hidden_line")));
		assertFalse("Незакрытый ^rem должен скрывать остаток файла",
				results.stream().anyMatch(record -> record.offset == content.indexOf("$result[$.hidden_unclosed")));
	}

	public void testFileWideMethodMemoDoesNotReuseCallerFallbackShape() {
		String content =
				"@empty[]\n" +
						"@first[]\n" +
						"$value[^empty[]]\n" +
						"$value.first_code[one]\n" +
						"$result[$value]\n" +
						"@second[]\n" +
						"$value[^empty[]]\n" +
						"$value.second_code[two]\n" +
						"$result[$value]\n";
		P3MethodIndexBenchmarkAccess.IndexRun legacy = P3MethodIndexBenchmarkAccess.runLegacy(content);
		P3MethodIndexBenchmarkAccess.IndexRun optimized = P3MethodIndexBenchmarkAccess.runOptimized(content);

		assertEquals("File-wide memo не должен менять MethodInfo разных callers",
				legacy.methods(), optimized.methods());
		P3ResolvedValue first = optimized.methods().get("first").get(0).inferredResult;
		P3ResolvedValue second = optimized.methods().get("second").get(0).inferredResult;
		assertNotNull("Первый caller должен сохранить result", first);
		assertNotNull("Второй caller должен сохранить result", second);
		assertNotNull("Первый caller должен сохранить собственные hash keys", first.hashKeys);
		assertNotNull("Второй caller должен сохранить собственные hash keys", second.hashKeys);
		assertTrue("Первый caller должен сохранить first_code", first.hashKeys.containsKey("first_code"));
		assertFalse("Первый caller не должен получить second_code", first.hashKeys.containsKey("second_code"));
		assertTrue("Второй caller должен сохранить second_code", second.hashKeys.containsKey("second_code"));
		assertFalse("Второй caller не должен получить first_code", second.hashKeys.containsKey("first_code"));
	}

	public void testMethodIndexReusesParsedVariablesForArrayMutationSources() {
		StringBuilder content = new StringBuilder(
				"@make_item[value]\n"
						+ "$result[\n"
						+ "\t$.value[$value]\n"
						+ "\t$.kind[item]\n"
						+ "]\n"
						+ "@build[]\n"
						+ "$items[^array::create[]]\n");
		for (int i = 0; i < 24; i++) {
			content.append("$item_").append(i)
					.append("[^make_item[value_").append(i).append("]]\n")
					.append("^items.push[$item_").append(i).append("]\n");
		}
		content.append("$res[\n\t$.items[$items]\n]\n$result[$res]\n");

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			P3MethodIndexBenchmarkAccess.IndexRun run =
					P3MethodIndexBenchmarkAccess.runOptimized(content.toString());
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

			assertTrue("Один file-analysis не должен заново разбирать переменные для каждой mutation: "
						+ metrics,
					metrics.getOrDefault("stage.P3VariableParser.parseLegacyVariables.calls", 0L) <= 1L);
			assertTrue("Один file-analysis не должен заново строить операции для каждой mutation: "
						+ metrics,
					metrics.getOrDefault("stage.P3VariableParser.parseOperations.calls", 0L) <= 1L);

			P3ResolvedValue result = run.methods().get("build").get(0).inferredResult;
			assertNotNull("Большой result должен сохраниться", result);
			assertNotNull("Большой result должен сохранить hash keys", result.hashKeys);
			P3HashEntry items = result.hashKeys.get("items");
			assertNotNull("Result должен сохранить items", items);
			assertEquals("items должен остаться array", "array", items.className);
			assertNotNull("Array должен сохранить форму элемента", items.nestedKeys);
			P3HashEntry element = items.nestedKeys.get("*");
			assertNotNull("Array должен сохранить динамический элемент", element);
			assertNotNull("Элемент array должен сохранить вложенные ключи", element.nestedKeys);
			assertTrue("Элемент array должен сохранить value", element.nestedKeys.containsKey("value"));
			assertTrue("Элемент array должен сохранить kind", element.nestedKeys.containsKey("kind"));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testMethodIndexDoesNotReevaluatePreviousResultForEveryReturnAlias() {
		String content = buildSequentialResultReturnBranches(245);

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			long started = System.nanoTime();
			P3MethodIndexBenchmarkAccess.IndexRun run =
					P3MethodIndexBenchmarkAccess.runOptimized(content);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

			P3ResolvedValue result = run.methods().get("lookup").get(0).inferredResult;
			assertNotNull("Последовательные return-ветки должны сохранить result", result);
			assertEquals("Result должен остаться table", "table", result.className);
			assertEquals("Result должен сохранить колонки всех одинаковых table-веток",
					List.of("id", "title"), result.columns);
			System.out.println("[P3Benchmark] sequentialResultBranches=245 elapsedMs="
					+ elapsedMs + " telemetry=" + metrics);
			assertTrue("Self-alias ^return[$result] не должен рекурсивно переоценивать предыдущие ветки: "
						+ elapsedMs + "ms telemetry=" + metrics, elapsedMs < 500L);
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testCommentOffsetIndexMatchesLegacyPredicateAtEveryOffset() {
		List<String> samples = List.of(
				"# comment",
				"# first\n$active[value]\n",
				"^rem{$hidden[value]}$active[value]",
				"^rem[$hidden[value]",
				"# ^rem{$hidden[value]}\n$active[value]",
				"^rem{outer ^rem[inner] end}$active[value]"
		);
		for (String sample : samples) {
			Parser3ClassUtils.CommentOffsetIndex index =
					Parser3ClassUtils.buildCommentOffsetIndex(sample);
			for (int offset = 0; offset <= sample.length(); offset++) {
				assertEquals("Comment index изменил legacy predicate для offset=" + offset
						+ " text=" + sample,
						Parser3ClassUtils.isOffsetInComment(sample, offset),
						index.contains(offset));
			}
		}
	}

	public void testGuardedFallbackIndexMatchesLegacyMatrix() throws Exception {
		assertGuardParity(
				"@case[]\n^if(!def $result){$result[$.key[value]]}\n",
				"result", "$result", "$result[$.key");
		assertGuardParity(
				"@CLASS\nGuard\n@case[]\n^if(!$self.value){$self.value[$.key[value]]}\n",
				"self.value", "$self.value", "$self.value[$.key");
		assertGuardParity(
				"@case[]\n^if(!$MAIN:value){$MAIN:value[$.key[value]]}\n",
				"MAIN:value", "$MAIN:value", "$MAIN:value[$.key");
		assertGuardParity(
				"@case[]\n^if(!$result){^if(!$result){$result[$.key[value]]}}\n",
				"result", "$result", "$result[$.key");
		assertGuardParity(
				"@case[]\n^if(!$result){$result[$.before[value]]}\n"
						+ "^if(!$result\n$result[$.after[value]]\n",
				"result", "$result", "$result[$.after");
		assertGuardParity(
				"@case[]\n^if(!$result){^if(!$result) invalid $result[$.key[value]]}\n",
				"result", "$result", "$result[$.key");
	}

	private @NotNull P3MethodFileIndex.MethodInfo findMethodInfo(
			@NotNull VirtualFile file,
			@NotNull String methodName
	) {
		List<List<P3MethodFileIndex.MethodInfo>> values = FileBasedIndex.getInstance().getValues(
				P3MethodFileIndex.NAME,
				methodName,
				GlobalSearchScope.fileScope(getProject(), file)
		);
		assertFalse("Method index должен содержать " + methodName, values.isEmpty());
		return values.stream()
				.flatMap(List::stream)
				.filter(info -> "Catalog".equals(info.ownerClass))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найден MethodInfo Catalog." + methodName));
	}

	private static void assertDocParam(
			@NotNull P3MethodFileIndex.DocParam actual,
			@NotNull String name,
			@NotNull String type,
			@NotNull String description
	) {
		assertEquals("Doc parameter name должен сохраниться", name, actual.name);
		assertEquals("Doc parameter type должен сохраниться", type, actual.type);
		assertEquals("Doc parameter description должен сохраниться", description, actual.description);
	}

	private static void assertBoundary(
			@NotNull Parser3ClassUtils.MethodBoundary actual,
			@NotNull String name,
			int start,
			int end,
			String ownerClass,
			boolean hasLocals
	) {
		assertEquals("Method boundary name должен сохраниться", name, actual.name);
		assertEquals("Method boundary start должен сохраниться для " + name, start, actual.start);
		assertEquals("Method boundary end должен сохраниться для " + name, end, actual.end);
		assertEquals("Method boundary owner должен сохраниться для " + name, ownerClass, actual.ownerClass);
		assertEquals("Method boundary locals flag должен сохраниться для " + name, hasLocals, actual.hasLocals);
	}

	private static void assertGuardParity(
			@NotNull String content,
			@NotNull String varKey,
			@NotNull String variableText,
			@NotNull String assignmentMarker
	) throws Exception {
		int assignmentOffset = content.indexOf(assignmentMarker);
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, classes);
		List<P3VariableFileIndex.VariableRecord> records =
				P3VariableParser.parse(content, classes, methods).get(varKey);
		assertNotNull("Fixture должен создать запись " + varKey, records);
		P3VariableFileIndex.VariableRecord actual = records.stream()
				.filter(record -> record.offset == assignmentOffset)
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найдена запись " + varKey + " at " + assignmentOffset));

		java.lang.reflect.Method legacyMethod = P3VariableParser.class.getDeclaredMethod(
				"isInsideNegatedVariableIfBody", String.class, int.class, String.class);
		legacyMethod.setAccessible(true);
		boolean expected = (boolean) legacyMethod.invoke(null, content, assignmentOffset, variableText);
		assertEquals("Guarded fallback изменил legacy predicate для " + variableText
				+ " at " + assignmentOffset, expected, actual.isAdditive);
	}

	private static @NotNull String buildSequentialResultReturnBranches(int branchCount) {
		StringBuilder content = new StringBuilder(
				"@lookup[code]\n"
						+ "$result[^table::create{id\ttitle\n}]\n");
		for (int i = 0; i < branchCount; i++) {
			content.append("^if($code eq 'code_").append(i).append("'){\n")
					.append("\t$result[^table::create{id\ttitle\n")
					.append(i).append("\titem_").append(i).append("\n}]\n")
					.append("\t^return[$result]\n")
					.append("}\n");
		}
		return content.toString();
	}
}
