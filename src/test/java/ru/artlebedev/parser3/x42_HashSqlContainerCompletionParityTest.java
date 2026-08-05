package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Проверяет одинаковую семантику контейнера hash::sql для root и nested completion.
 */
public final class x42_HashSqlContainerCompletionParityTest extends Parser3TestCase {

	public void testDollarCompletionDoesNotExposeSqlRowFieldsOnDirectOrNestedContainer() {
		CompletionSnapshot direct = complete(
				"hash_sql_direct_container.p",
				"@main[]\n" +
						"$related[^hash::sql{\n" +
						"\tSELECT id, id, title FROM items\n" +
						"}]\n" +
						"$related.<caret>\n"
		);
		assertNoSqlRowFields("$related.", direct);

		CompletionSnapshot nested = complete(
				"hash_sql_nested_container.p",
				nestedFixture("$row.related.<caret>")
		);
		assertNoSqlRowFields("$row.related.", nested);
	}

	public void testCaretCompletionKeepsHashMethodsWithoutSqlRowFields() {
		CompletionSnapshot completion = complete(
				"hash_sql_nested_container_methods.p",
				nestedFixture("^row.related.<caret>")
		);

		assertTrue("^row.related. должен показывать метод hash.foreach: " + completion.lookupStrings,
				completion.lookupStrings.contains("foreach"));
		assertTrue("^row.related. должен показывать метод hash.contains: " + completion.lookupStrings,
				completion.lookupStrings.contains("contains"));
		assertNoSqlRowFields("^row.related.", completion);
	}

	public void testSqlRowFieldsAppearOnceAfterStaticOrDynamicRowKey() {
		CompletionSnapshot staticKey = complete(
				"hash_sql_nested_static_row.p",
				nestedFixture("$row.related.123.<caret>")
		);
		assertSqlRowFields("$row.related.123.", staticKey);

		CompletionSnapshot dynamicKey = complete(
				"hash_sql_nested_dynamic_row.p",
				nestedFixture("$key[123]\n\t$row.related.[$key].<caret>")
		);
		assertSqlRowFields("$row.related.[$key].", dynamicKey);

		CompletionSnapshot selectedRow = complete(
				"hash_sql_selected_row_alias.p",
				"@main[]\n" +
						"$related[^hash::sql{\n" +
						"\tSELECT id, id, title FROM items\n" +
						"}]\n" +
						"$key[123]\n" +
						"$selected[$related.[$key]]\n" +
						"$selected.<caret>\n"
		);
		assertSqlRowFields("$selected.", selectedRow);
	}

	private @NotNull CompletionSnapshot complete(
			@NotNull String fileName,
			@NotNull String content
	) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		createParser3File(fileName, content);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		assertNotNull("Completion должен вернуть popup для " + fileName, elements);
		assertTrue("Completion должен вернуть хотя бы один пункт для " + fileName, elements.length > 0);

		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup должен быть открыт для " + fileName, lookup);
		assertNotNull("Первый пункт должен быть выбран для " + fileName, lookup.getCurrentItem());
		assertEquals("Выбранный пункт должен совпадать с первым для " + fileName,
				elements[0], lookup.getCurrentItem());

		return new CompletionSnapshot(
				Arrays.stream(elements)
						.map(LookupElement::getLookupString)
						.toList(),
				Arrays.stream(elements)
						.map(element -> LookupElementPresentation.renderElement(element).getItemText())
						.toList()
		);
	}

	private static @NotNull String nestedFixture(@NotNull String completionLine) {
		return "@main[]\n" +
				"$rows[^hash::sql{\n" +
				"\tSELECT id, id AS item_id FROM items\n" +
				"}]\n" +
				"^rows.foreach[key;row]{\n" +
				"\t$row.related[^hash::sql{\n" +
				"\t\tSELECT id, id, title FROM items\n" +
				"\t}]\n" +
				"\t" + completionLine + "\n" +
				"}\n";
	}

	private void assertNoSqlRowFields(
			@NotNull String expression,
			@NotNull CompletionSnapshot completion
	) {
		assertFalse(expression + " не должен предлагать поле SQL-строки id: " + completion,
				completion.lookupStrings.contains("id")
						|| completion.lookupStrings.contains("id.")
						|| completion.presentableTexts.contains("id")
						|| completion.presentableTexts.contains("id."));
		assertFalse(expression + " не должен предлагать поле SQL-строки title: " + completion,
				completion.lookupStrings.contains("title")
						|| completion.lookupStrings.contains("title.")
						|| completion.presentableTexts.contains("title")
						|| completion.presentableTexts.contains("title."));
	}

	private void assertSqlRowFields(
			@NotNull String expression,
			@NotNull CompletionSnapshot completion
	) {
		assertTrue(expression + " должен предлагать SQL-поле id: " + completion,
				completion.lookupStrings.contains("id"));
		assertTrue(expression + " должен предлагать SQL-поле title: " + completion,
				completion.lookupStrings.contains("title"));
		assertEquals(expression + " не должен дублировать id: " + completion,
				1, Collections.frequency(completion.lookupStrings, "id"));
		assertEquals(expression + " не должен дублировать title: " + completion,
				1, Collections.frequency(completion.lookupStrings, "title"));
		assertFalse(expression + " должен считать id строковым полем без продолжения: " + completion,
				completion.lookupStrings.contains("id."));
		assertFalse(expression + " должен считать title строковым полем без продолжения: " + completion,
				completion.lookupStrings.contains("title."));
	}

	private static final class CompletionSnapshot {
		final @NotNull List<String> lookupStrings;
		final @NotNull List<String> presentableTexts;

		private CompletionSnapshot(
				@NotNull List<String> lookupStrings,
				@NotNull List<String> presentableTexts
		) {
			this.lookupStrings = lookupStrings;
			this.presentableTexts = presentableTexts;
		}

		@Override
		public String toString() {
			return "lookup=" + lookupStrings + ", presentable=" + presentableTexts;
		}
	}
}
