package ru.artlebedev.parser3.performance;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.support.CompletionBenchmarkProject;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Отдельный opt-in benchmark. Обычная задача test этот класс не запускает.
 */
public final class P3CompletionBenchmark extends Parser3TestCase {

	public void testCompletionLatencyMatrix() throws Exception {
		int classCount = Integer.getInteger(
				"p3.benchmark.classCount",
				CompletionBenchmarkProject.DEFAULT_CLASS_COUNT);
		int helperCount = Integer.getInteger(
				"p3.benchmark.visibleHelperCount",
				CompletionBenchmarkProject.DEFAULT_VISIBLE_HELPER_COUNT);
		int iterations = Math.max(1, Integer.getInteger("p3.benchmark.iterations", 5));

		CompletionBenchmarkProject.create(this::createParser3FileInDir, classCount, helperCount);
		setDocumentRoot("www");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertTrue("Completion-каталог должен быть прогрет вне измеряемого request",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());

		Map<String, Scenario> scenarios = new LinkedHashMap<>();
		scenarios.put("method", new Scenario("www/pages/method.p", "dstop"));
		scenarios.put("class-name", new Scenario(
				"www/pages/class_name.p", "BenchmarkClass0299"));
		scenarios.put("class-method", new Scenario(
				"www/pages/class_method.p", "method_299"));
		scenarios.put("empty-symbol", new Scenario(
				"www/pages/empty_symbol.p", List.of("dstop", "BenchmarkClass0299")));
		scenarios.put("root-variable", new Scenario("www/pages/root_variable.p", "work"));
		scenarios.put("root-variable-self", new Scenario(
				"www/pages/root_variable_self.p", "work"));
		scenarios.put("root-variable-main", new Scenario(
				"www/pages/root_variable_main.p", "work"));
		scenarios.put("root-variable-caret", new Scenario(
				"www/pages/root_variable_caret.p", "work."));
		scenarios.put("dollar-dot", new Scenario("www/pages/dollar_dot.p", "name"));
		scenarios.put("caret-chain", new Scenario("www/pages/caret_chain.p", "table"));
		scenarios.put("dollar-chain", new Scenario("www/pages/dollar_chain.p", "dsn"));
		scenarios.put("nested-numeric", new Scenario("www/pages/nested_numeric.p", "type"));
		scenarios.put("nested-dynamic", new Scenario("www/pages/nested_dynamic.p", "type"));
		scenarios.put("multiline-sql", new Scenario("www/pages/sql.p", "WHERE"));

		System.out.println("[P3Benchmark] completion projectFiles="
				+ CompletionBenchmarkProject.expectedFileCount(classCount, helperCount)
				+ " iterations=" + iterations);
		boolean collectedCacheMetrics = false;
		Map<String, Long> aggregateMetrics = new LinkedHashMap<>();
		List<String> symbolCatalogFailures = new ArrayList<>();
		List<String> completionLatencyFailures = new ArrayList<>();
		for (Map.Entry<String, Scenario> entry : scenarios.entrySet()) {
			P3CompletionPerfLog.resetMetrics();
			BenchmarkResult cold = complete(entry.getValue());
			assertContainsAll(entry.getKey(), entry.getValue().requiredLookups, cold.lookupStrings);
			Map<String, Long> coldMetrics = P3CompletionPerfLog.snapshotMetrics();

			P3CompletionPerfLog.resetMetrics();
			List<Long> warmRuns = new ArrayList<>();
			for (int i = 0; i < iterations; i++) {
				BenchmarkResult warm = complete(entry.getValue());
				assertContainsAll(entry.getKey(), entry.getValue().requiredLookups, warm.lookupStrings);
				warmRuns.add(warm.elapsedMs);
			}
			Map<String, Long> warmMetrics = P3CompletionPerfLog.snapshotMetrics();
			mergeInto(aggregateMetrics, coldMetrics);
			mergeInto(aggregateMetrics, warmMetrics);
			assertFalse("Benchmark должен собрать stage counters для " + entry.getKey(),
					stageMetrics(coldMetrics, warmMetrics).isEmpty());
			collectedCacheMetrics |= !cacheMetrics(coldMetrics, warmMetrics).isEmpty();
			printStats(entry.getKey(), cold.elapsedMs, warmRuns, coldMetrics, warmMetrics);
			long coldPluginElapsed = pluginCompletionElapsed(coldMetrics);
			if (coldPluginElapsed > 100L) {
				completionLatencyFailures.add(
						entry.getKey() + " coldPlugin=" + coldPluginElapsed);
			}
			if (entry.getValue().symbolCatalogScenario) {
				long coldRoute = symbolCatalogRouteElapsed(entry.getKey(), coldMetrics);
				if (coldRoute > 100L) {
					symbolCatalogFailures.add(entry.getKey() + " coldRoute=" + coldRoute);
				}
				long warmMax = warmRuns.stream().mapToLong(Long::longValue).max().orElse(0L);
				if (warmMax > 100L) {
					symbolCatalogFailures.add(entry.getKey() + " warm=" + warmRuns);
				}
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"index.getAllKeys.parser3.methods.calls", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"index.processAllKeys.parser3.methods.calls", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"index.processAllKeys.parser3.classes.calls", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"index.processAllKeys.parser3.variables.calls", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"files.scanned.classFindInFiles", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), coldMetrics, warmMetrics,
						"files.scanned.classMethodFindInFile", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), Map.of(), warmMetrics,
						"files.scanned.methodIndexCandidates", symbolCatalogFailures);
				collectForbiddenCatalogMetric(
						entry.getKey(), Map.of(), warmMetrics,
						"files.scanned.allClasses", symbolCatalogFailures);
			}
		}
		assertTrue("Completion plugin path превышает 100ms: " + completionLatencyFailures,
				completionLatencyFailures.isEmpty());
		assertTrue("Symbol catalog completion всё ещё делает запрещённые обходы: "
				+ symbolCatalogFailures, symbolCatalogFailures.isEmpty());
		assertEquals("Служебная смена index stamp не должна повторно сканировать variable keys: "
				+ aggregateMetrics.entrySet().stream()
						.filter(entry -> entry.getKey().startsWith("symbolCatalog.variableRootRefresh."))
						.toList(),
				0L, aggregateMetrics.getOrDefault(
						"index.processAllKeysBackground.parser3.variables.calls", 0L).longValue());
		assertTrue("Benchmark должен собрать cache hits/misses для Parser3 completion",
				collectedCacheMetrics);
		mergeInto(aggregateMetrics, runPrefixEditScenario(
				"prefix-edit-caret",
				"www/pages/prefix_edit.p",
				"ta",
				"table"));
		mergeInto(aggregateMetrics, runPrefixEditScenario(
				"prefix-edit-dollar",
				"www/pages/dollar_chain.p",
				"ds",
				"dsn"));
		mergeInto(aggregateMetrics, runRootPrefixTypingScenario());
		mergeInto(aggregateMetrics, runSemanticEditScenario());
		mergeInto(aggregateMetrics, runScopePrefixScenario());
		assertEquals("Completion request не должен вызывать getAllKeys",
				0L, aggregateMetrics.getOrDefault("index.getAllKeys.calls", 0L).longValue());
		assertMetric(aggregateMetrics, "index.getFileData.calls");
		assertEquals("Completion request не должен вызывать processAllKeys",
				0L, aggregateMetrics.getOrDefault("index.processAllKeys.calls", 0L).longValue());
		assertMetric(aggregateMetrics, "index.processValues.calls");
		assertEquals("Scope cache-hit не должен валидировать visible files",
				0L, aggregateMetrics.getOrDefault("scope.cacheKey.filesValidated", 0L).longValue());
		assertMetric(aggregateMetrics, "files.scanned");
		assertMetric(aggregateMetrics, "chars.parsed");
		assertMetric(aggregateMetrics, "resolve.calls");
		assertMetric(aggregateMetrics, "lookup.allocated");
		assertMetric(aggregateMetrics, "lookup.returned");
		assertTrue("Inherited MAIN locals не должны перестраивать scope для каждого шага resolver-а",
				aggregateMetrics.getOrDefault("scope.effectiveScope.rebuild", 0L) <= 512L);
		System.out.println("[P3Benchmark] completion aggregateStages=" + topStages(aggregateMetrics));
		System.out.println("[P3Benchmark] completion diagnosticStages="
				+ diagnosticStages(aggregateMetrics));
		System.out.println("[P3Benchmark] completion aggregateCounters="
				+ diagnosticCounters(aggregateMetrics));
	}

	private static long symbolCatalogRouteElapsed(
			@NotNull String scenario,
			@NotNull Map<String, Long> metrics
	) {
		String metric = "method".equals(scenario) || "empty-symbol".equals(scenario)
				? "stage.P3MethodCompletion.total.elapsedMs"
				: "stage.P3ClassCompletion.total.elapsedMs";
		return metrics.getOrDefault(metric, 0L);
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

	private @NotNull BenchmarkResult complete(@NotNull Scenario scenario) {
		VirtualFile file = myFixture.findFileInTempDir(scenario.path);
		assertNotNull("Не найден benchmark-файл " + scenario.path, file);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		long start = System.nanoTime();
		myFixture.complete(CompletionType.BASIC);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		P3CompletionPerfLog.recordCounter("stage.benchmark.complete.calls");
		P3CompletionPerfLog.recordCounter("stage.benchmark.complete.elapsedMs", elapsedMs);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		P3CompletionPerfLog.recordCounter("lookup.returned", names.size());
		if (elements != null && elements.length > 0 && myFixture.getLookup() != null) {
			assertNotNull("Первый benchmark item должен быть выбран для " + scenario.path,
					myFixture.getLookup().getCurrentItem());
			assertEquals("Текущий benchmark item должен быть первым для " + scenario.path,
					elements[0], myFixture.getLookup().getCurrentItem());
		}
		LookupManager.getInstance(getProject()).hideActiveLookup();
		return new BenchmarkResult(elapsedMs, names);
	}

	private @NotNull Map<String, Long> runPrefixEditScenario(
			@NotNull String scenarioName,
			@NotNull String path,
			@NotNull String typedPrefix,
			@NotNull String expectedLookup
	) {
		VirtualFile file = myFixture.findFileInTempDir(path);
		assertNotNull("Не найден benchmark-файл " + path, file);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);

		P3CompletionPerfLog.resetMetrics();
		BenchmarkResult receiver = completeConfigured(scenarioName + "-empty");
		assertContains(scenarioName + "-empty", expectedLookup, receiver.lookupStrings);
		Map<String, Long> receiverMetrics = P3CompletionPerfLog.snapshotMetrics();

		int insertOffset = myFixture.getCaretOffset();
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, typedPrefix));
		myFixture.getEditor().getCaretModel().moveToOffset(insertOffset + typedPrefix.length());
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3CompletionPerfLog.resetMetrics();
		BenchmarkResult prefix = completeConfigured(scenarioName + "-typed");
		assertContains(scenarioName + "-typed", expectedLookup, prefix.lookupStrings);
		Map<String, Long> prefixMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Typed receiver suffix должен попасть в cross-request cache: " + prefixMetrics,
				prefixMetrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Typed receiver suffix не должен запускать deep resolve: " + prefixMetrics,
				0L,
				(long) prefixMetrics.getOrDefault("cache.resolveChain.miss", 0L));
		printMutationStats(scenarioName, receiver, prefix, receiverMetrics, prefixMetrics);

		Map<String, Long> result = new LinkedHashMap<>();
		mergeInto(result, receiverMetrics);
		mergeInto(result, prefixMetrics);
		return result;
	}

	private @NotNull Map<String, Long> runRootPrefixTypingScenario() {
		VirtualFile file = myFixture.findFileInTempDir("www/pages/root_prefix.p");
		assertNotNull("Не найден benchmark-файл root_prefix.p", file);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);

		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();
		String typedText = "work";
		Map<String, Long> aggregate = new LinkedHashMap<>();
		List<Long> pluginRuns = new ArrayList<>();
		for (int i = 0; i < typedText.length(); i++) {
			int insertOffset = offset;
			String character = typedText.substring(i, i + 1);
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			myFixture.getEditor().getCaretModel().moveToOffset(offset);
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);

			P3CompletionPerfLog.resetMetrics();
			BenchmarkResult run = completeConfigured("root-prefix-" + typedText.substring(0, i + 1));
			assertContains("root-prefix", "work.", run.lookupStrings);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			mergeInto(aggregate, metrics);
			pluginRuns.add(metrics.getOrDefault("stage.P3VarCompletion.total.elapsedMs", 0L));
		}

		long parsedChars = aggregate.getOrDefault("chars.parsed.currentFileVariables", 0L);
		long rootHits = aggregate.getOrDefault("cache.rootVisibleVariablesCrossRequest.hit", 0L);
		assertTrue("Root completion не должен заново разбирать большой файл на каждый символ: "
					+ aggregate,
				parsedChars <= document.getTextLength() * 2L);
		assertTrue("После первого символа root completion должен переиспользовать exact snapshot: "
					+ aggregate,
				rootHits >= typedText.length() - 1L);
		assertEquals("Stable root completion не должен хешировать legacy search files: " + aggregate,
				0L, aggregate.getOrDefault(
						"externalVisibleVariables.legacyScopeHash", 0L).longValue());
		long cold = pluginRuns.isEmpty() ? 0L : pluginRuns.get(0);
		List<Long> sorted = pluginRuns.stream().sorted().toList();
		List<Long> sortedWarm = pluginRuns.stream().skip(1).sorted().toList();
		long p95 = percentile(sortedWarm, 0.95);
		long max = sorted.isEmpty() ? 0L : sorted.get(sorted.size() - 1);
		assertTrue("Root completion typing warm p95 должен быть <=50ms: " + pluginRuns
				+ " metrics=" + aggregate, p95 <= 50L);
		assertTrue("Root completion typing cold/max должен быть <=100ms: " + pluginRuns
				+ " metrics=" + aggregate, max <= 100L);
		System.out.println("[P3Benchmark] root-prefix-typing pluginRunsMs=" + pluginRuns
				+ " coldMs=" + cold
				+ " p95Ms=" + p95
				+ " maxMs=" + max
				+ " parsedChars=" + parsedChars
				+ " cache=" + cacheMetrics(aggregate, Map.of()));
		return aggregate;
	}

	private @NotNull Map<String, Long> runSemanticEditScenario() {
		VirtualFile file = myFixture.findFileInTempDir("www/pages/semantic_edit.p");
		assertNotNull("Не найден benchmark-файл semantic_edit.p", file);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);

		P3CompletionPerfLog.resetMetrics();
		BenchmarkResult before = completeConfigured("semantic-edit-before");
		assertContains("semantic-edit-before", "before", before.lookupStrings);
		Map<String, Long> beforeMetrics = P3CompletionPerfLog.snapshotMetrics();

		String marker = "$local[\n";
		Document document = myFixture.getEditor().getDocument();
		int insertOffset = document.getText().indexOf(marker) + marker.length();
		assertTrue("Не найдена позиция semantic edit", insertOffset >= marker.length());
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, "\t$.after[2]\n"));
		int caretOffset = document.getText().lastIndexOf("$local.") + "$local.".length();
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		awaitSymbolCatalog(file);

		P3CompletionPerfLog.resetMetrics();
		BenchmarkResult after = completeConfigured("semantic-edit-after");
		assertContains("semantic-edit-after", "after", after.lookupStrings);
		Map<String, Long> afterMetrics = P3CompletionPerfLog.snapshotMetrics();
		printMutationStats("semantic-edit", before, after, beforeMetrics, afterMetrics);

		Map<String, Long> result = new LinkedHashMap<>();
		mergeInto(result, beforeMetrics);
		mergeInto(result, afterMetrics);
		return result;
	}

	private @NotNull Map<String, Long> runScopePrefixScenario() throws InterruptedException {
		VirtualFile file = myFixture.findFileInTempDir("www/pages/scope_prefix.p");
		assertNotNull("Не найден benchmark-файл scope_prefix.p", file);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		Document document = myFixture.getEditor().getDocument();
		int originalCaretOffset = myFixture.getCaretOffset();
		StringBuilder segmentMarkers = new StringBuilder();
		for (int i = 0; i < 100; i++) {
			segmentMarkers.append("^use[/lib/common.p]\n");
		}
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, segmentMarkers));
		int offset = originalCaretOffset + segmentMarkers.length();
		myFixture.getEditor().getCaretModel().moveToOffset(offset);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext initial = variableIndex.getScopeContextForCompletion(file, offset);
		List<VirtualFile> expectedFiles = initial.getVariableSearchFiles();
		String initialText = myFixture.getEditor().getDocument().getText();
		int segmentOffset = 0;
		int warmedSegments = 0;
		while ((segmentOffset = initialText.indexOf("^use[/lib/common.p]", segmentOffset)) >= 0) {
			variableIndex.getScopeContextForCompletion(
					file, segmentOffset + "^use[/lib/common.p]".length());
			segmentOffset += "^use[/lib/common.p]".length();
			warmedSegments++;
		}
		assertTrue("Benchmark должен прогреть много cursor segments", warmedSegments >= 100);
		variableIndex.getScopeContextForCompletion(file, offset);

		P3CompletionPerfLog.resetMetrics();
		List<Long> runs = new ArrayList<>();
		String typedPrefix = "tableprefix".repeat(30);
		for (int i = 0; i < typedPrefix.length(); i++) {
			int insertOffset = offset;
			String character = typedPrefix.substring(i, i + 1);
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			myFixture.getEditor().getCaretModel().moveToOffset(offset);
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);

			long start = System.nanoTime();
			P3ScopeContext scope = variableIndex.getScopeContextForCompletion(file, offset);
			runs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
			assertEquals("Typed prefix не должен менять variable search files",
					expectedFiles, scope.getVariableSearchFiles());
		}
		Thread.sleep(500L);
		Map<String, Long> metrics = new LinkedHashMap<>(P3CompletionPerfLog.snapshotMetrics());
		long scopeHits = metrics.getOrDefault("cache.scopeSnapshot.hit", 0L);
		long crossRequestScopeHits = metrics.getOrDefault(
				"cache.scopeContextCrossRequest.hit", 0L);
		assertTrue("Каждый typed-prefix offset должен переиспользовать stable scope snapshot: " + metrics,
				scopeHits + crossRequestScopeHits >= typedPrefix.length() - 1L);
		assertTrue("Внешний scope cache должен переиспользовать structural segment между символами: "
					+ metrics,
				crossRequestScopeHits >= typedPrefix.length() - 1L);
		assertEquals("Warm scope-hit не должен перечитывать текущий файл для use fingerprint",
				0L, metrics.getOrDefault("chars.parsed.scopeUseFingerprint", 0L).longValue());
		assertEquals("Warm scope-hit не должен проходить stamps visible files",
				0L, metrics.getOrDefault("scope.cacheKey.filesValidated", 0L).longValue());
		assertEquals("Обычный typed prefix не должен обходить и сдвигать cached scope entries",
				0L, metrics.getOrDefault("scope.structure.offsetShift", 0L).longValue());
		assertEquals("Компактизация offset history не должна повторно разбирать большой файл",
				0L, metrics.getOrDefault("chars.parsed.scopeStructure", 0L).longValue());
		assertEquals("Компактизация offset history не должна иметь отдельный full-parse путь",
				0L, metrics.getOrDefault("chars.parsed.scopeOffsetRebase", 0L).longValue());
		assertEquals("Обычный prefix edit не должен перечитывать symbol catalog из индекса",
				0L, metrics.getOrDefault("files.scanned.symbolCatalogFileRefresh", 0L).longValue());
		assertTrue("FileBasedIndex может один раз переиндексировать изменённый файл, но не повторять полный разбор: "
					+ metrics,
				metrics.getOrDefault("chars.parsed.methodFileAnalysis", 0L)
						<= document.getTextLength() * 2L);
		assertTrue("Benchmark должен пересечь границу компактизации offset history: " + metrics,
				metrics.getOrDefault("scope.structure.offsetRebase", 0L) >= 1L);

		List<Long> sorted = runs.stream().sorted().toList();
		long p50 = percentile(sorted, 0.50);
		long p95 = percentile(sorted, 0.95);
		long max = sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1);
		assertTrue("Scope cache-hit p50 должен быть <5ms, runs=" + runs, p50 < 5);
		assertTrue("Scope cache-hit p95 должен быть <5ms, runs=" + runs, p95 < 5);
		assertTrue("Scope cache-hit max должен быть <=100ms, runs=" + runs, max <= 100);
		System.out.println("[P3Benchmark] scope-prefix runsMs=" + runs
				+ " p50Ms=" + p50
				+ " p95Ms=" + p95
				+ " maxMs=" + max
				+ " cache=" + cacheMetrics(metrics, Map.of())
				+ " metrics=" + diagnosticCounters(metrics));

		P3CompletionPerfLog.resetMetrics();
		List<Long> methodRuns = new ArrayList<>();
		String methodText = "^dstop[$work]";
		for (int i = 0; i < methodText.length(); i++) {
			String character = methodText.substring(i, i + 1);
			int insertOffset = offset;
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);

			long start = System.nanoTime();
			P3ScopeContext scope = variableIndex.getScopeContextForCompletion(file, offset);
			methodRuns.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
			assertEquals("Набор обычного метода не должен менять variable search files",
					expectedFiles, scope.getVariableSearchFiles());
		}
		Thread.sleep(500L);
		Map<String, Long> methodMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Набор ^dstop не должен запускать полный structural parse большого файла",
				0L, methodMetrics.getOrDefault("chars.parsed.scopeStructuralEdit", 0L).longValue());
		assertEquals("Набор ^dstop не должен сдвигать все cached cursor snapshots",
				0L, methodMetrics.getOrDefault("scope.structure.offsetShift", 0L).longValue());
		assertEquals("Набор ^dstop не должен перечитывать symbol catalog из индекса",
				0L, methodMetrics.getOrDefault("files.scanned.symbolCatalogFileRefresh", 0L).longValue());
		assertTrue("FileBasedIndex не должен повторно разбирать большой файл на каждый символ ^dstop: "
					+ methodMetrics,
				methodMetrics.getOrDefault("chars.parsed.methodFileAnalysis", 0L)
						<= document.getTextLength() * 2L);
		long rangeProbes = methodMetrics.getOrDefault("scope.structure.rangeProbe", 0L);
		assertTrue("DocumentListener не должен линейно обходить structural ranges на каждый символ: "
					+ methodMetrics,
				rangeProbes <= methodText.length() * 4L);
		long rangeSearchSteps = methodMetrics.getOrDefault("scope.structure.rangeSearchStep", 0L);
		assertTrue("Поиск structural range должен оставаться логарифмическим: " + methodMetrics,
				rangeSearchSteps <= methodText.length() * 16L);
		List<Long> sortedMethodRuns = methodRuns.stream().sorted().toList();
		long methodP50 = percentile(sortedMethodRuns, 0.50);
		long methodP95 = percentile(sortedMethodRuns, 0.95);
		long methodMax = sortedMethodRuns.isEmpty()
				? 0
				: sortedMethodRuns.get(sortedMethodRuns.size() - 1);
		assertTrue("Scope при наборе ^dstop должен иметь p50 <5ms, runs=" + methodRuns,
				methodP50 < 5);
		assertTrue("Scope при наборе ^dstop должен иметь p95 <5ms, runs=" + methodRuns,
				methodP95 < 5);
		assertTrue("Scope при наборе ^dstop должен иметь max <=100ms, runs=" + methodRuns,
				methodMax <= 100);
		System.out.println("[P3Benchmark] scope-method-typing runsMs=" + methodRuns
				+ " p50Ms=" + methodP50
				+ " p95Ms=" + methodP95
				+ " maxMs=" + methodMax
				+ " cache=" + cacheMetrics(methodMetrics, Map.of())
				+ " metrics=" + diagnosticCounters(methodMetrics));
		mergeInto(metrics, methodMetrics);
		return metrics;
	}

	private void awaitSymbolCatalog(@NotNull VirtualFile file) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
		while (true) {
			try {
				P3CompletionSymbolCache.getInstance(getProject()).getFileMethods(file);
				return;
			} catch (ProcessCanceledException ignored) {
				// Инкрементальный снимок benchmark-файла ещё строится.
			}
			if (System.nanoTime() >= deadline) {
				throw new AssertionError("Completion-каталог benchmark-файла не готов за 5 секунд");
			}
			com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
			com.intellij.util.TimeoutUtil.sleep(10L);
		}
	}

	private @NotNull BenchmarkResult completeConfigured(@NotNull String scenario) {
		long start = System.nanoTime();
		myFixture.complete(CompletionType.BASIC);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		P3CompletionPerfLog.recordCounter("stage.benchmark.complete.calls");
		P3CompletionPerfLog.recordCounter("stage.benchmark.complete.elapsedMs", elapsedMs);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		P3CompletionPerfLog.recordCounter("lookup.returned", names.size());
		if (elements != null && elements.length > 0 && myFixture.getLookup() != null) {
			assertNotNull("Первый benchmark item должен быть выбран для " + scenario,
					myFixture.getLookup().getCurrentItem());
			assertEquals("Текущий benchmark item должен быть первым для " + scenario,
					elements[0], myFixture.getLookup().getCurrentItem());
		}
		LookupManager.getInstance(getProject()).hideActiveLookup();
		return new BenchmarkResult(elapsedMs, names);
	}

	private static void printMutationStats(
			@NotNull String scenario,
			@NotNull BenchmarkResult before,
			@NotNull BenchmarkResult after,
			@NotNull Map<String, Long> beforeMetrics,
			@NotNull Map<String, Long> afterMetrics
	) {
		System.out.println("[P3Benchmark] completion mutation=" + scenario
				+ " beforeMs=" + before.elapsedMs
				+ " afterMs=" + after.elapsedMs
				+ " beforeStages=" + topStages(beforeMetrics)
				+ " afterStages=" + topStages(afterMetrics)
				+ " beforeCache=" + cacheMetrics(beforeMetrics, Map.of())
				+ " afterCache=" + cacheMetrics(afterMetrics, Map.of()));
	}

	private static void assertMetric(@NotNull Map<String, Long> metrics, @NotNull String key) {
		assertTrue("Benchmark telemetry не содержит " + key + ": " + metrics.keySet(),
				metrics.getOrDefault(key, 0L) > 0);
	}

	private static void mergeInto(@NotNull Map<String, Long> target, @NotNull Map<String, Long> source) {
		source.forEach((key, value) -> target.merge(key, value, Long::sum));
	}

	private static void collectForbiddenCatalogMetric(
			@NotNull String scenario,
			@NotNull Map<String, Long> coldMetrics,
			@NotNull Map<String, Long> warmMetrics,
			@NotNull String metric,
			@NotNull List<String> failures
	) {
		long value = coldMetrics.getOrDefault(metric, 0L)
				+ warmMetrics.getOrDefault(metric, 0L);
		if (value > 0L) failures.add(scenario + " " + metric + "=" + value);
	}

	private static void assertContains(
			@NotNull String scenario,
			@NotNull String required,
			@NotNull List<String> names
	) {
		String expected = normalize(required);
		boolean found = names.stream().map(P3CompletionBenchmark::normalize).anyMatch(expected::equals);
		if (!found) {
			throw new AssertionError("Benchmark " + scenario + " не содержит " + required + ": " + names);
		}
	}

	private static void assertContainsAll(
			@NotNull String scenario,
			@NotNull List<String> required,
			@NotNull List<String> names
	) {
		for (String lookup : required) assertContains(scenario, lookup, names);
	}

	private static @NotNull String normalize(@NotNull String value) {
		String normalized = value.endsWith(".") ? value.substring(0, value.length() - 1) : value;
		return normalized.toLowerCase(Locale.ROOT);
	}

	private static void printStats(
			@NotNull String name,
			long coldMs,
			@NotNull List<Long> runs,
			@NotNull Map<String, Long> coldMetrics,
			@NotNull Map<String, Long> warmMetrics
	) {
		List<Long> sorted = runs.stream().sorted(Comparator.naturalOrder()).toList();
		long p50 = percentile(sorted, 0.50);
		long p95 = percentile(sorted, 0.95);
		long max = sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1);
		System.out.println("[P3Benchmark] completion scenario=" + name
				+ " coldMs=" + coldMs
				+ " warmRunsMs=" + runs
				+ " p50Ms=" + p50
				+ " p95Ms=" + p95
				+ " maxMs=" + max);
		System.out.println("[P3Benchmark] completion telemetry scenario=" + name
				+ " coldStages=" + topStages(coldMetrics)
				+ " warmStages=" + topStages(warmMetrics)
				+ " coldCache=" + cacheMetrics(coldMetrics, Map.of())
				+ " warmCache=" + cacheMetrics(warmMetrics, Map.of()));
	}

	private static @NotNull List<String> topStages(@NotNull Map<String, Long> metrics) {
		return metrics.entrySet().stream()
				.filter(entry -> entry.getKey().startsWith("stage."))
				.filter(entry -> entry.getKey().endsWith(".elapsedMs"))
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
				.limit(10)
				.map(entry -> {
					String base = entry.getKey().substring(0,
							entry.getKey().length() - ".elapsedMs".length());
					return base + "{calls=" + metrics.getOrDefault(base + ".calls", 0L)
							+ ",elapsedMs=" + entry.getValue() + "}";
				})
				.toList();
	}

	private static @NotNull Map<String, Long> diagnosticCounters(@NotNull Map<String, Long> metrics) {
		Map<String, Long> result = new java.util.TreeMap<>();
		metrics.forEach((key, value) -> {
			if (key.startsWith("index.")
					|| key.startsWith("files.scanned")
					|| key.startsWith("chars.parsed")
					|| key.startsWith("resolve.")
					|| key.startsWith("lookup.")
					|| key.startsWith("scope.")) {
				result.put(key, value);
			}
		});
		return result;
	}

	private static @NotNull Map<String, Long> diagnosticStages(@NotNull Map<String, Long> metrics) {
		Map<String, Long> result = new java.util.TreeMap<>();
		metrics.forEach((key, value) -> {
			if (key.startsWith("stage.P3LookupAllocation")
					|| key.startsWith("stage.P3ScopeContext")
					|| key.startsWith("stage.P3Visibility")
					|| key.startsWith("stage.P3VarIndex.findRawVisibleVariableStage.indexQuery")
					|| key.startsWith("stage.P3VarIndex.buildClassCompletion")
					|| key.startsWith("stage.P3VarIndex.getVisibleVariablesStage.parseCurrentFileVariables")
					|| key.startsWith("stage.P3VarIndex.externalVisibleVariables")) {
				result.put(key, value);
			}
		});
		return result;
	}

	private static @NotNull Map<String, Long> stageMetrics(
			@NotNull Map<String, Long> first,
			@NotNull Map<String, Long> second
	) {
		return mergeMetrics(first, second, "stage.");
	}

	private static @NotNull Map<String, Long> cacheMetrics(
			@NotNull Map<String, Long> first,
			@NotNull Map<String, Long> second
	) {
		return mergeMetrics(first, second, "cache.");
	}

	private static @NotNull Map<String, Long> mergeMetrics(
			@NotNull Map<String, Long> first,
			@NotNull Map<String, Long> second,
			@NotNull String prefix
	) {
		Map<String, Long> result = new LinkedHashMap<>();
		first.forEach((key, value) -> {
			if (key.startsWith(prefix)) result.merge(key, value, Long::sum);
		});
		second.forEach((key, value) -> {
			if (key.startsWith(prefix)) result.merge(key, value, Long::sum);
		});
		return result;
	}

	private static long percentile(@NotNull List<Long> sorted, double percentile) {
		if (sorted.isEmpty()) return 0;
		int index = (int) Math.ceil(percentile * sorted.size()) - 1;
		return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
	}

	private record Scenario(
			@NotNull String path,
			@NotNull List<String> requiredLookups,
			boolean symbolCatalogScenario
	) {
		private Scenario(@NotNull String path, @NotNull String requiredLookup) {
			this(path, List.of(requiredLookup), isSymbolCatalogPath(path));
		}

		private Scenario(@NotNull String path, @NotNull List<String> requiredLookups) {
			this(path, requiredLookups, isSymbolCatalogPath(path));
		}

		private static boolean isSymbolCatalogPath(@NotNull String path) {
			return path.endsWith("/method.p")
					|| path.endsWith("/class_name.p")
					|| path.endsWith("/class_method.p")
					|| path.endsWith("/empty_symbol.p");
		}
	}

	private record BenchmarkResult(long elapsedMs, @NotNull List<String> lookupStrings) {
	}
}
