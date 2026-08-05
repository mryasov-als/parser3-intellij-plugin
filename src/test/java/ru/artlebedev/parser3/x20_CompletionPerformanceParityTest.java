package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Небольшой blocking parity guard для маршрутов из performance-плана.
 */
public final class x20_CompletionPerformanceParityTest extends Parser3TestCase {

	public void testRequiredCompletionRoutesKeepCandidatesAndFirstItem() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"@create[]\n" +
						"$self.oSql[^MySql::create[]]\n" +
						"$result[$self]\n");
		createParser3FileInDir("www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"@create[]\n" +
						"$self.dsn[test_db]\n" +
						"$result[$self]\n" +
						"@table[query]\n" +
						"$result[^table::sql{$query}]\n");
		createParser3FileInDir("www/lib/common.p", "@dstop[value]\n$result[$value]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/classes/Site.p\n" +
						"/classes/MySql.p\n" +
						"/lib/common.p\n" +
						"@auto[]\n" +
						"$site[^Site::create[]]\n" +
						"$work[$.id[1] $.name[test_item]]\n" +
						"$rows[^hash::sql{SELECT id, type, field FROM items}]\n");
		setMainAuto("www/auto.p");

		createParser3FileInDir("www/pages/method.p", "@main[]\n^dsto<caret>[$work]\n");
		createParser3FileInDir("www/pages/root.p", "@main[]\n$wo<caret>\n");
		createParser3FileInDir("www/pages/work.p", "@main[]\n$work.<caret>\n");
		createParser3FileInDir("www/pages/caret_chain.p", "@main[]\n^site.oSql.ta<caret>\n");
		createParser3FileInDir("www/pages/dollar_chain.p", "@main[]\n$site.oSql.<caret>\n");
		createParser3FileInDir("www/pages/numeric.p", "@main[]\n$rows.0.<caret>\n");
		createParser3FileInDir("www/pages/dynamic.p", "@main[]\n$index[0]\n$rows.[$index].<caret>\n");
		createParser3FileInDir("www/pages/sql.p",
				"@main[]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT id, name\n" +
						"\tFROM items\n" +
						"\tWHE<caret>\n" +
						"}]\n");

		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		assertCompletionContains("www/pages/method.p", "dstop", false);
		assertCompletionContains("www/pages/root.p", "work", false);
		assertCompletionContains("www/pages/work.p", "name", false);
		assertCompletionContains("www/pages/caret_chain.p", "table", true);
		assertCompletionContains("www/pages/dollar_chain.p", "dsn", false);
		assertCompletionContains("www/pages/numeric.p", "type", false);
		assertCompletionContains("www/pages/dynamic.p", "type", false);
		assertCompletionContains("www/pages/sql.p", "WHERE", false);
	}

	private void assertCompletionContains(
			@NotNull String path,
			@NotNull String expected,
			boolean assertFirstSelected
	) {
		VirtualFile file = myFixture.findFileInTempDir(path);
		assertNotNull("Не найден parity-файл " + path, file);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть lookup для " + path, elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		String normalizedExpected = normalize(expected);
		assertTrue("Completion " + path + " должен содержать " + expected + ": " + names,
				names.stream().map(x20_CompletionPerformanceParityTest::normalize)
						.anyMatch(normalizedExpected::equals));
		if (assertFirstSelected) {
			assertNotNull("Lookup должен быть открыт для проверки первого item", myFixture.getLookup());
			assertNotNull("Первый item должен быть выбран для " + path,
					myFixture.getLookup().getCurrentItem());
			assertEquals("Текущий item должен совпадать с первым для " + path,
					elements[0], myFixture.getLookup().getCurrentItem());
		}
		LookupManager.getInstance(getProject()).hideActiveLookup();
	}

	private static @NotNull String normalize(@NotNull String value) {
		String normalized = value.endsWith(".") ? value.substring(0, value.length() - 1) : value;
		return normalized.toLowerCase(Locale.ROOT);
	}
}
