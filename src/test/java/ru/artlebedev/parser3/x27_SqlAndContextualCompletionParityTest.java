package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class x27_SqlAndContextualCompletionParityTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("www");
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testMultilineSqlKeepsKeywordsOnEveryClauseAndSelectsFirstItem() {
		assertSqlCompletion("select", "^void:sql{\n\tSEL<caret>\n}", "SELECT");
		assertSqlCompletion("from", "^void:sql{\n\tSELECT item_id\n\tFRO<caret>\n}", "FROM");
		assertSqlCompletion("where", "^void:sql{\n\tSELECT item_id\n\tFROM items\n\tWHE<caret>\n}", "WHERE");
		assertSqlCompletion("and", "^void:sql{\n\tSELECT item_id\n\tFROM items\n\tWHERE item_id = 1\n\tAN<caret>\n}", "AND");
	}

	public void testMultilineSqlKeepsSelectedFieldsAndAliases() {
		List<String> aliases = complete(
				"www/sql/alias_completion.p",
				"@main[]\n"
						+ "^void:sql{\n"
						+ "\tSELECT item_id AS record_id, item_name\n"
						+ "\tFROM items\n"
						+ "\tORDER BY rec<caret>\n"
						+ "}\n");
		assertContainsIgnoreCase("SQL completion должен сохранить alias на поздней строке", aliases, "record_id");

		List<String> fields = complete(
				"www/sql/field_completion.p",
				"@main[]\n"
						+ "^void:sql{\n"
						+ "\tSELECT item_id, item_name\n"
						+ "\tFROM items\n"
						+ "\tORDER BY item_<caret>\n"
						+ "}\n");
		assertContainsIgnoreCase("SQL completion должен сохранить поле на поздней строке", fields, "item_id");
		assertContainsIgnoreCase("SQL completion должен сохранить поле на поздней строке", fields, "item_name");
	}

	public void testParser3VariableAndMethodCompletionSurvivesMultilineSqlInjection() {
		List<String> variableKeys = complete(
				"www/sql/parser3_variable_completion.p",
				"@main[]\n"
						+ "$filter[\n"
						+ "\t$.item_id[]\n"
						+ "\t$.status[]\n"
						+ "]\n"
						+ "^void:sql{\n"
						+ "\tSELECT item_id\n"
						+ "\tFROM items\n"
						+ "\tWHERE status = '$filter.sta<caret>'\n"
						+ "}\n");
		assertTrue("Внутри SQL должен остаться completion $var.", variableKeys.contains("status"));

		List<String> variableMethods = complete(
				"www/sql/parser3_variable_method_completion.p",
				"@main[]\n"
						+ "$filter[\n"
						+ "\t$.item_id[]\n"
						+ "]\n"
						+ "^void:sql{\n"
						+ "\tSELECT item_id\n"
						+ "\tFROM items\n"
						+ "\tWHERE ^filter.for<caret>\n"
						+ "}\n");
		assertTrue("Внутри SQL должен остаться completion ^var.", variableMethods.contains("foreach"));

		List<String> methods = complete(
				"www/sql/parser3_method_completion.p",
				"@helper[value]\n"
						+ "$result[$value]\n"
						+ "@main[]\n"
						+ "^void:sql{\n"
						+ "\tSELECT item_id\n"
						+ "\tFROM items\n"
						+ "\tWHERE ^hel<caret>\n"
						+ "}\n");
		assertTrue("Внутри SQL должен остаться completion ^method", methods.contains("helper"));
	}

	public void testTypedTableColumnArgumentAllocatesOnlyMatchingColumns() {
		StringBuilder header = new StringBuilder();
		for (int i = 0; i < 48; i++) {
			if (i > 0) header.append('\t');
			header.append("field_").append(i);
		}
		header.append('\t').append("target_column");

		VirtualFile file = createParser3FileInDir(
				"www/context/large_table_argument.p",
				"@main[]\n"
						+ "$rows[^table::create{" + header + "}]\n"
						+ "^rows.locate[target_<caret>]\n");
		configureAndWait(file);

		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = assertCompletionAndSelectedFirst("target_column");
		assertNotNull(elements);

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Должны быть измерены все кандидаты колонок: " + metrics,
				metrics.getOrDefault("lookup.candidate.tableColumnArgument", 0L) >= 49L);
		long allocated = metrics.getOrDefault("lookup.allocated.tableColumnArgument", 0L);
		assertTrue("Typed prefix не должен создавать lookup для всех колонок: " + metrics,
				allocated > 0L && allocated <= 2L);
	}

	public void testTypedBuiltinStaticPropertyAllocatesOnlyMatchingItemsForDollarAndCaret() {
		assertBuiltinStaticPropertyAllocation(
				"www/context/dollar_builtin_property.p",
				"@main[]\n$env:pars<caret>\n",
				"PARSER_VERSION",
				"builtinStaticPropertyDollar");
		assertBuiltinStaticPropertyAllocation(
				"www/context/caret_builtin_property.p",
				"@main[]\n^env:pars<caret>\n",
				"PARSER_VERSION",
				"builtinStaticPropertyCaret");
	}

	private void assertSqlCompletion(String name, String sqlBody, String expected) {
		List<String> names = complete(
				"www/sql/keyword_" + name + ".p",
				"@main[]\n" + sqlBody + "\n");
		assertContainsIgnoreCase("SQL completion должен работать для " + expected, names, expected);
	}

	private void assertBuiltinStaticPropertyAllocation(
			String path,
			String content,
			String expectedLookup,
			String metricKind
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		configureAndWait(file);

		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		assertCompletionAndSelectedFirst(expectedLookup);

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Должны быть измерены кандидаты builtin properties: " + metrics,
				metrics.getOrDefault("lookup.candidate." + metricKind, 0L) > 0L);
		long allocated = metrics.getOrDefault("lookup.allocated." + metricKind, 0L);
		assertTrue("Typed prefix не должен создавать lookup для всех builtin properties: " + metrics,
				allocated > 0L && allocated <= 2L);
	}

	private List<String> complete(String path, String content) {
		VirtualFile file = createParser3FileInDir(path, content);
		configureAndWait(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion не должен быть пустым для " + path, elements);
		assertNotNull("Первый пункт должен быть выбран для " + path, myFixture.getLookup());
		assertNotNull("Первый пункт должен быть выбран для " + path, myFixture.getLookup().getCurrentItem());
		assertSame(elements[0], myFixture.getLookup().getCurrentItem());
		return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
	}

	private LookupElement[] assertCompletionAndSelectedFirst(String expectedLookup) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть " + expectedLookup, elements);
		assertTrue("Completion должен содержать " + expectedLookup + ": "
				+ Arrays.toString(elements),
				Arrays.stream(elements).anyMatch(element -> expectedLookup.equals(element.getLookupString())));
		assertNotNull("Первый пункт должен быть выбран", myFixture.getLookup());
		assertNotNull("Первый пункт должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertSame(elements[0], myFixture.getLookup().getCurrentItem());
		return elements;
	}

	private void configureAndWait(VirtualFile file) {
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private void assertContainsIgnoreCase(String message, List<String> names, String expected) {
		String normalizedExpected = expected.toLowerCase(Locale.ROOT);
		assertTrue(message + ": " + names,
				names.stream()
						.map(name -> name.toLowerCase(Locale.ROOT))
						.anyMatch(normalizedExpected::equals));
	}
}
