package ru.artlebedev.parser3.support;

import org.jetbrains.annotations.NotNull;

/**
 * Генерирует один обезличенный проект для отдельных completion benchmark-тестов.
 */
public final class CompletionBenchmarkProject {

	public static final int DEFAULT_CLASS_COUNT = 300;
	public static final int DEFAULT_VISIBLE_HELPER_COUNT = 120;
	private static final int FIXED_FILE_COUNT = 22;

	private CompletionBenchmarkProject() {
	}

	public static int expectedFileCount(int classCount, int visibleHelperCount) {
		return classCount + visibleHelperCount + FIXED_FILE_COUNT;
	}

	@FunctionalInterface
	public interface FileWriter {
		void write(@NotNull String path, @NotNull String content);
	}

	public static void create(
			@NotNull FileWriter writer,
			int classCount,
			int visibleHelperCount
	) {
		writer.write("www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSql[^MySql::create[]]\n" +
						"$result[$self]\n");
		writer.write("www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"\n" +
						"@create[]\n" +
						"$self.dsn[test_db]\n" +
						"$result[$self]\n" +
						"\n" +
						"@table[query]\n" +
						"$result[^table::sql{$query}]\n" +
						"\n" +
						"@root_table[]\n" +
						"$result[^table::sql{SELECT id, name, created_at FROM items}]\n");
		writer.write("www/lib/common.p",
				"@dstop[value]\n" +
						"$result[$value]\n");

		StringBuilder auto = new StringBuilder();
		auto.append("@USE\n");
		auto.append("/classes/Site.p\n");
		auto.append("/classes/MySql.p\n");
		auto.append("/lib/common.p\n");
		for (int i = 0; i < visibleHelperCount; i++) {
			String fileName = String.format("helper_%04d.p", i);
			auto.append("/lib/").append(fileName).append('\n');
			writer.write("www/lib/" + fileName,
					"@helper_" + i + "[value]\n" +
							"$result[$value]\n");
		}
		auto.append("\n@auto[]\n");
		auto.append("$site[^Site::create[]]\n");
		auto.append("$work[\n");
		auto.append("\t$.id[1]\n");
		auto.append("\t$.name[test_item]\n");
		auto.append("\t$.created_at[2026-01-01]\n");
		auto.append("]\n");
		auto.append("$rows[^hash::sql{SELECT id, type, field, created_at FROM items}]\n");
		writer.write("www/auto.p", auto.toString());

		for (int i = 0; i < classCount; i++) {
			String className = String.format("BenchmarkClass%04d", i);
			writer.write("www/generated/" + className + ".p",
					"@CLASS\n" +
							className + "\n" +
							"\n" +
							"@create[]\n" +
							"$self.value[test_value]\n" +
							"$result[$self]\n" +
							"\n" +
							"@method_" + i + "[]\n" +
							"$result[$self.value]\n");
		}

		writer.write("www/pages/method.p", "@main[]\n^dsto<caret>[$work]\n");
		writer.write("www/pages/class_name.p", "@main[]\n^BenchmarkClass029<caret>\n");
		writer.write("www/pages/class_method.p", "@main[]\n^BenchmarkClass0299:met<caret>\n");
		writer.write("www/pages/empty_symbol.p", "@main[]\n^<caret>\n");
		writer.write("www/pages/root_variable.p", "@main[]\n$wo<caret>\n");
		writer.write("www/pages/root_variable_self.p",
				"@CLASS\nRootFixture\n\n@main[]\n"
						+ "$self.work[^hash::create[]]\n"
						+ "$self.wo<caret>\n");
		writer.write("www/pages/root_variable_main.p", "@main[]\n$MAIN:wo<caret>\n");
		writer.write("www/pages/root_variable_caret.p", "@main[]\n^wo<caret>\n");
		writer.write("www/pages/dollar_dot.p", "@main[]\n$work.<caret>\n");
		writer.write("www/pages/caret_chain.p", "@main[]\n^site.oSql.ta<caret>\n");
		writer.write("www/pages/dollar_chain.p", "@main[]\n$site.oSql.<caret>\n");
		writer.write("www/pages/prefix_edit.p", "@main[]\n^site.oSql.<caret>\n");
		writer.write("www/pages/semantic_edit.p",
				"@main[]\n" +
						"$local[\n" +
						"\t$.before[1]\n" +
						"]\n" +
						"$local.<caret>\n");
		writer.write("www/pages/nested_numeric.p", "@main[]\n$rows.0.<caret>\n");
		writer.write("www/pages/nested_dynamic.p", "@main[]\n$index[0]\n$rows.[$index].<caret>\n");
		writer.write("www/pages/sql.p",
				"@main[]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT id, name\n" +
						"\tFROM items\n" +
						"\tWHE<caret>\n" +
						"}]\n");

		StringBuilder scopePrefix = new StringBuilder();
		scopePrefix.append("^use[/lib/common.p]\n");
		scopePrefix.append("@main[]\n");
		for (int i = 0; i < 4000; i++) {
			scopePrefix.append("# neutral scope benchmark padding ")
					.append(i)
					.append(" abcdefghijklmnopqrstuvwxyz\n");
		}
		scopePrefix.append("^site.oSql.<caret>\n");
		writer.write("www/pages/scope_prefix.p", scopePrefix.toString());

		StringBuilder rootPrefix = new StringBuilder();
		rootPrefix.append("@CLASS\nRootPrefixFixture\n\n");
		rootPrefix.append("@OPTIONS\nlocals\n\n");
		rootPrefix.append("@run[]\n");
		rootPrefix.append("$self.oSql[$MAIN:site.oSql]\n");
		rootPrefix.append("$work[^self.oSql.root_table[]]\n");
		for (int i = 0; i < 4000; i++) {
			rootPrefix.append("# neutral root benchmark padding ")
					.append(i)
					.append(" abcdefghijklmnopqrstuvwxyz\n");
		}
		rootPrefix.append("$<caret>\n");
		writer.write("www/pages/root_prefix.p", rootPrefix.toString());
	}
}
