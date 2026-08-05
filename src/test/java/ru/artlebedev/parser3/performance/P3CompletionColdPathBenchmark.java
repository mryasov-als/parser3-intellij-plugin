package ru.artlebedev.parser3.performance;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.support.CompletionBenchmarkProject;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Отдельно проверяет настоящий cold path на тысячах method keys.
 */
public final class P3CompletionColdPathBenchmark extends Parser3TestCase {
	private static final int PROJECT_FILE_COUNT = 80;
	private static final int METHOD_KEY_COUNT = 6_000;
	private static final long MAX_RETAINED_BYTES = 256L * 1024L * 1024L;

	public void testColdTypedMethodPrefixDoesNotBuildVariableScope() throws Exception {
		CompletionBenchmarkProject.create(this::createParser3FileInDir, 20, 120);
		setDocumentRoot("www");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertTrue(P3IndexMaintenance.getIndexedParser3Files(getProject()).size() >= 162);
		VirtualFile file = myFixture.findFileInTempDir("www/pages/method.p");
		assertNotNull(file);
		myFixture.configureFromExistingVirtualFile(file);

		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			cache.clearStateForTests();
			P3CompletionPerfLog.resetMetrics();
			LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

			assertNotNull(elements);
			assertTrue(Arrays.stream(elements)
					.anyMatch(element -> "dstop".equals(element.getLookupString())));
			assertNotNull(myFixture.getLookup());
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
			assertEquals("Typed method cold path не должен строить variable scope: " + metrics,
					0L,
					(long) metrics.getOrDefault(
							"stage.P3ScopeContext.buildVariableSearchFiles.calls", 0L));
			assertTrue("Typed method cold path должен укладываться в 100ms: " + metrics,
					metrics.getOrDefault(
							"stage.P3MethodCompletion.total.elapsedMs", Long.MAX_VALUE) <= 100L);
		} finally {
			cache.setRefreshPausedForTests(false);
		}
	}

	public void testColdPrefixAndRetainedHeapBounds() throws Exception {
		StringBuilder methods = new StringBuilder(METHOD_KEY_COUNT * 48);
		methods.append("@dstop[value]\n$result[$value]\n");
		for (int i = 0; i < METHOD_KEY_COUNT; i++) {
			methods.append("@alpha_method_").append(i).append("[]\n")
					.append("$result[value]\n");
		}
		createParser3FileInDir("www/lib/method_catalog.p", methods.toString());
		for (int i = 1; i < PROJECT_FILE_COUNT; i++) {
			createParser3FileInDir(
					"www/generated/helper_" + i + ".p",
					"@helper_" + i + "[]\n$result[value]\n");
		}
		setDocumentRoot("www");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		List<VirtualFile> files = P3IndexMaintenance.getIndexedParser3Files(getProject());
		assertTrue(files.size() >= PROJECT_FILE_COUNT);

		long heapBefore = usedHeapAfterGc();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			cache.clearStateForTests();
			P3CompletionPerfLog.resetMetrics();
			long started = System.nanoTime();
			List<P3CompletionSymbolCache.MethodDescriptor> result =
					cache.getMainMethodsForCompletion(
							files,
							false,
							"dsto",
							name -> name.startsWith("dsto"));
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertTrue(result.stream().anyMatch(method -> "dstop".equals(method.name)));
			assertTrue("Cold prefix должен укладываться в 100ms: " + elapsedMs
					+ "ms metrics=" + metrics, elapsedMs <= 100L);
			assertEquals("Cold path не должен перечислять method keys: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processAllKeysColdCompletion.parser3.methods.calls", 0L));
			assertTrue(metrics.getOrDefault(
					"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);

			assertTrue(cache.refreshNow());
			long heapAfter = usedHeapAfterGc();
			long retainedDelta = Math.max(0L, heapAfter - heapBefore);
			System.out.println("[P3Benchmark] coldPrefix files=" + files.size()
					+ " methodKeys=" + METHOD_KEY_COUNT
					+ " elapsedMs=" + elapsedMs
					+ " retainedHeapBytes=" + retainedDelta
					+ " metrics=" + metrics);
			assertTrue("Completion-кеши не должны удерживать больше 256 MiB: "
					+ retainedDelta, retainedDelta <= MAX_RETAINED_BYTES);
		} finally {
			cache.setRefreshPausedForTests(false);
		}
	}

	private static long usedHeapAfterGc() throws InterruptedException {
		for (int i = 0; i < 3; i++) {
			System.gc();
			Thread.sleep(50L);
		}
		Runtime runtime = Runtime.getRuntime();
		return runtime.totalMemory() - runtime.freeMemory();
	}
}
