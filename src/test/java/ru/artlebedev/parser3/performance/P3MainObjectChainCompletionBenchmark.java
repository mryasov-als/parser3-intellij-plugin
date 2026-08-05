package ru.artlebedev.parser3.performance;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.support.CompletionBenchmarkProject;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет latency вложенной MAIN alias-цепочки на большом обезличенном проекте.
 */
public final class P3MainObjectChainCompletionBenchmark extends Parser3TestCase {
	private static final String MAIN_SITE_CONTENT =
			"@CLASS\n"
					+ "MainSite\n"
					+ "\n"
					+ "@create[][locals]\n"
					+ "^if($self.oSQL.synthetic){$seen(true)}\n"
					+ "^if($self.oSql.synthetic){$seen(true)}\n"
					+ "$self.oSQL[^MainSqlService::create[]]\n"
					+ "$self.oSql[$self.oSQL]\n"
					+ "$result[$self]\n";

	private static final String SQL_SERVICE_CONTENT =
			"@CLASS\n"
					+ "MainSqlService\n"
					+ "\n"
					+ "@create[][locals]\n"
					+ "$result[$self]\n"
					+ "\n"
					+ "@table[query]\n"
					+ "$result[^table::sql{$query}]\n";

	private static final String PAGE_CONTENT =
			"@CLASS\n"
					+ "MainChainPage\n"
					+ "\n"
					+ "@OPTIONS\n"
					+ "locals\n"
					+ "\n"
					+ "@create[]\n"
					+ "$self.oSql[$MAIN:mainSite.oSql]\n"
					+ "^MAIN:mainSite.oSql.ta<caret>\n";

	public void testMainObjectAliasCompletionStaysUnderOneHundredMilliseconds() throws Exception {
		CompletionBenchmarkProject.create(
				(path, content) -> createParser3FileInDir(path, augmentAuto(path, content)),
				CompletionBenchmarkProject.DEFAULT_CLASS_COUNT,
				CompletionBenchmarkProject.DEFAULT_VISIBLE_HELPER_COUNT
		);
		createParser3FileInDir("www/classes/MainSite.p", MAIN_SITE_CONTENT);
		createParser3FileInDir("www/classes/MainSqlService.p", SQL_SERVICE_CONTENT);
		createParser3FileInDir("www/pages/main_object_chain.p", PAGE_CONTENT);
		setDocumentRoot("www");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertTrue("Completion-каталог должен быть прогрет до измерения",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());

		BenchmarkRun cold = complete();
		List<BenchmarkRun> warm = java.util.stream.IntStream.range(0, 5)
				.mapToObj(ignored -> complete())
				.toList();
		long warmMaxPluginMs = warm.stream()
				.mapToLong(run -> run.pluginElapsedMs)
				.max()
				.orElse(0L);

		assertTrue("Cold MAIN alias completion должен укладываться в 100ms: " + cold,
				cold.pluginElapsedMs <= 100L);
		assertTrue("Warm MAIN alias completion должен укладываться в 100ms: " + warm,
				warmMaxPluginMs <= 100L);
		assertEquals("MAIN alias completion не должен вызывать getAllKeys",
				0L, totalMetric(cold, warm, "index.getAllKeys.calls"));
		assertEquals("MAIN alias completion не должен вызывать processAllKeys",
				0L, totalMetric(cold, warm, "index.processAllKeys.calls"));
		System.out.println("[P3Benchmark] main-object-chain cold=" + cold + " warm=" + warm);
	}

	private static @NotNull String augmentAuto(@NotNull String path, @NotNull String content) {
		if (!"www/auto.p".equals(path)) {
			return content;
		}
		return content.replace(
				"@USE\n",
				"@USE\n/classes/MainSite.p\n/classes/MainSqlService.p\n"
		) + "$mainSite[^MainSite::create[]]\n";
	}

	private @NotNull BenchmarkRun complete() {
		VirtualFile file = myFixture.findFileInTempDir("www/pages/main_object_chain.p");
		assertNotNull("Не найден benchmark-файл MAIN object chain", file);
		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();
		long start = System.nanoTime();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		long wallElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertNotNull("MAIN object chain completion должен вернуть варианты", elements);
		assertEquals("table должен встречаться один раз: "
					+ Arrays.stream(elements).map(LookupElement::getLookupString).toList(),
				1L,
				Arrays.stream(elements)
						.filter(element -> "table".equals(element.getLookupString()))
						.count());
		assertNotNull("Первый benchmark item должен быть выбран", myFixture.getLookup());
		assertNotNull("Benchmark lookup должен иметь текущий item",
				myFixture.getLookup().getCurrentItem());
		assertEquals("Текущий benchmark item должен быть первым",
				elements[0], myFixture.getLookup().getCurrentItem());
		LookupManager.getInstance(getProject()).hideActiveLookup();
		return new BenchmarkRun(wallElapsedMs, pluginCompletionElapsed(metrics), metrics);
	}

	private static long pluginCompletionElapsed(@NotNull Map<String, Long> metrics) {
		return java.util.stream.Stream.of(
				"stage.P3MethodCompletion.total.elapsedMs",
				"stage.P3VarCompletion.total.elapsedMs",
				"stage.P3ClassCompletion.total.elapsedMs",
				"stage.P3CoreCompletion.total.elapsedMs")
				.mapToLong(metric -> metrics.getOrDefault(metric, 0L))
				.max()
				.orElse(0L);
	}

	private static long totalMetric(
			@NotNull BenchmarkRun cold,
			@NotNull List<BenchmarkRun> warm,
			@NotNull String metric
	) {
		return cold.metrics.getOrDefault(metric, 0L)
				+ warm.stream()
				.mapToLong(run -> run.metrics.getOrDefault(metric, 0L))
				.sum();
	}

	private record BenchmarkRun(
			long wallElapsedMs,
			long pluginElapsedMs,
			@NotNull Map<String, Long> metrics
	) {
		@Override
		public @NotNull String toString() {
			return "{wallMs=" + wallElapsedMs + ", pluginMs=" + pluginElapsedMs + "}";
		}
	}
}
