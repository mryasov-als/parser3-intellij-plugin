package ru.artlebedev.parser3.completion;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.index.P3Provenance;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ValueId;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.model.P3MethodDeclaration;

import java.util.List;

public class P3VariableMethodCompletionContributorTest extends Parser3TestCase {

	public void testFindResolvedMethodDeclarationFallsBackToNearestSameNameWhenOffsetIsStale() {
		String content = "@CLASS\n" +
				"Sql\n" +
				"\n" +
				"@create[]\n" +
				"$result[$self]\n" +
				"\n" +
				"@table[jQuery;hSqlOption;hCacheOption][hOption]\n" +
				"$hOption[$.sQuery[$jQuery]]\n" +
				"^self._sql[$hOption]{^self._measure[$hOption]{$result[^table::sql{$hOption.sQuery}[$hSqlOption]]}}\n";
		VirtualFile file = createParser3FileInDir("method_stale_offset/classes/Sql.p", content);
		int staleOffsetInsideMethod = content.indexOf("$hOption[");
		assertTrue("Тестовый stale offset должен попадать внутрь @table", staleOffsetInsideMethod > 0);

		P3ResolvedElement resolvedElement = P3ResolvedElement.sourceBacked(
				"table",
				P3ResolvedElement.Kind.METHOD,
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null,
				P3ValueId.of("class:Sql"),
				P3Provenance.Kind.METHOD,
				file,
				staleOffsetInsideMethod,
				"@table"
		);

		P3MethodDeclaration declaration = P3VariableMethodCompletionContributor.findResolvedMethodDeclaration(
				getProject(),
				List.of(file),
				resolvedElement
		);

		assertNotNull("Declaration должен восстановиться по одноимённому @table в том же файле", declaration);
		assertEquals("table", declaration.getName());
		assertEquals(file, declaration.getFile());
	}

	public void testMethodCallBracketStyleUsesResolvedSourceWhenDeclarationIsMissing() {
		String content = "@CLASS\n" +
				"Sql\n" +
				"\n" +
				"@table[jQuery;hSqlOption;hCacheOption][hOption]\n" +
				"$hOption[^self._getOptions{$jQuery}[table;$hSqlOption;$hCacheOption]]\n" +
				"^self._sql[$hOption]{^self._measure[$hOption]{$result[^table::sql{$hOption.sQuery}[$hSqlOption]]}}\n" +
				"#end @table[]\n";
		VirtualFile file = createParser3FileInDir("method_resolved_source_braces/classes/Sql.p", content);
		int methodOffset = content.indexOf("@table");
		assertTrue("Тестовый @table должен существовать", methodOffset >= 0);

		P3ResolvedElement resolvedElement = P3ResolvedElement.sourceBacked(
				"table",
				P3ResolvedElement.Kind.METHOD,
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null,
				P3ValueId.of("class:Sql"),
				P3Provenance.Kind.METHOD,
				file,
				methodOffset,
				"@table"
		);

		assertEquals("{}", P3MethodCallBracketStyle.suffixFor(null, resolvedElement));
	}

	public void testMethodCallBracketStyleUsesCurrentMethodHeaderWhenIndexedOffsetIsStaleBeforeHeader() {
		String content = "@CLASS\n" +
				"Sql\n" +
				"\n" +
				"@string[source]\n" +
				"#}{\n" +
				"#\t$exception.handled(1)\n" +
				"#\t^throw[$option.query]\n" +
				"#}\n" +
				"#end @string[]\n" +
				"\n" +
				"@table[query;sqlOptions;cacheOptions][options]\n" +
				"$options[^self._getOptions{$query}[table;$sqlOptions;$cacheOptions]]\n" +
				"^self._sql[$options]{^self._measure[$options]{$result[^table::sql{$options.query}[$sqlOptions]]}}\n" +
				"#end @table[]\n";
		VirtualFile file = createParser3FileInDir("method_stale_offset_before_header/classes/Sql.p", content);
		int staleOffsetBeforeHeader = content.indexOf("#\t^throw[$option.query]");
		assertTrue("Тестовый stale offset должен попасть в предыдущий метод до @table", staleOffsetBeforeHeader > 0);
		assertTrue("Stale offset должен быть раньше реального @table",
				staleOffsetBeforeHeader < content.indexOf("@table"));

		P3MethodDeclaration method = new P3MethodDeclaration(
				"table",
				file,
				staleOffsetBeforeHeader,
				null
		);
		P3ResolvedElement resolvedElement = P3ResolvedElement.sourceBacked(
				"table",
				P3ResolvedElement.Kind.METHOD,
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				null,
				P3ValueId.of("class:Sql"),
				P3Provenance.Kind.METHOD,
				file,
				staleOffsetBeforeHeader,
				"@table"
		);

		assertEquals("{}", P3MethodCallBracketStyle.suffixFor(method, resolvedElement));
	}

	public void testMethodCallBracketStyleKeepsSquareBracketsWhenResultHashContainsNestedCurlySqlCall() {
		String content = "@mod_code_tags[]\n" +
				"$result[\n" +
				"\t$.ok(true)\n" +
				"\t$.data[\n" +
				"\t\t$.items[^array::sql{SELECT id, name FROM items ORDER BY id}]\n" +
				"\t]\n" +
				"]\n";
		VirtualFile file = createParser3FileInDir("method_nested_curly_result_hash/www/api/mod.p", content);
		int methodOffset = content.indexOf("@mod_code_tags");
		assertTrue("Тестовый @mod_code_tags должен существовать", methodOffset >= 0);

		P3MethodDeclaration method = new P3MethodDeclaration(
				"mod_code_tags",
				file,
				methodOffset,
				null
		);

		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
	}
}
