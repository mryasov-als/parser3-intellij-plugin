package ru.artlebedev.parser3;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.TimeoutUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.settings.P3SettingsAutoDetectionActivity;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class x29_SettingsStartupThreadingTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		P3CompletionPerfLog.setTestMetricsEnabled(true);
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			P3SettingsAutoDetectionActivity.setIndexProbeThreadObserverForTests(null);
			P3CompletionPerfLog.setTestMetricsEnabled(false);
			P3CompletionPerfLog.resetMetrics();
		} finally {
			super.tearDown();
		}
	}

	public void testStartupIndexProbeDoesNotRunOnEdt() {
		createParser3FileInDir("www/pages/startup.p", "@main[]\n$result[test]\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		Parser3ProjectSettings.getInstance(getProject()).setSettingsAutoDetected(true);
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		P3CompletionPerfLog.resetMetrics();
		AtomicReference<Boolean> probeOnEdt = new AtomicReference<>();
		P3SettingsAutoDetectionActivity.setIndexProbeThreadObserverForTests(probeOnEdt::set);

		new P3SettingsAutoDetectionActivity().runActivity(getProject());

		waitFor(() -> P3CompletionPerfLog.snapshotMetrics()
				.getOrDefault("symbolCatalog.variableRootRefresh.full", 0L) > 0L);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertTrue("Startup должен запросить prewarm после фоновой проверки индекса: " + metrics,
				metrics.getOrDefault("symbolCatalog.variableRootRefresh.full", 0L) > 0L);
		assertEquals("Index probe не должен выполняться на EDT", Boolean.FALSE, probeOnEdt.get());
	}

	public void testStartupWithoutAutoMarksDetectionCompleted() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setSettingsAutoDetected(false);

		new P3SettingsAutoDetectionActivity().runActivity(getProject());
		waitFor(settings::isSettingsAutoDetected);

		assertTrue(settings.isSettingsAutoDetected());
	}

	public void testStartupDetectionPreservesDetectedPaths() {
		createProjectBaseFile("www/auto.p", "@main[]\n");
		createProjectBaseFile("cgi/auto.p", "@main[]\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setSettingsAutoDetected(false);
		settings.setDocumentRootPath(null);
		settings.setMainAutoPath(null);
		AtomicReference<Boolean> probeOnEdt = new AtomicReference<>();
		P3SettingsAutoDetectionActivity.setIndexProbeThreadObserverForTests(probeOnEdt::set);

		new P3SettingsAutoDetectionActivity().runActivity(getProject());
		waitFor(settings::isSettingsAutoDetected);

		assertEquals("www", settings.getDocumentRootPath());
		assertEquals("cgi/auto.p", settings.getMainAutoPath());
		assertEquals("Detector scan не должен выполняться на EDT", Boolean.FALSE, probeOnEdt.get());
	}

	private void createProjectBaseFile(String path, String text) {
		VirtualFile baseDir = getProject().getBaseDir();
		assertNotNull(baseDir);
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				int separator = path.lastIndexOf('/');
				String parentPath = separator < 0 ? "" : path.substring(0, separator);
				String fileName = separator < 0 ? path : path.substring(separator + 1);
				VirtualFile parent = parentPath.isEmpty()
						? baseDir
						: VfsUtil.createDirectoryIfMissing(baseDir, parentPath);
				if (parent == null) throw new IOException("Не удалось создать " + parentPath);
				VirtualFile file = parent.findChild(fileName);
				if (file == null) file = parent.createChildData(this, fileName);
				VfsUtil.saveText(file, text);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
	}

	private void waitFor(BooleanSupplier condition) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
		do {
			PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
			if (condition.getAsBoolean()) return;
			TimeoutUtil.sleep(10L);
		} while (System.nanoTime() < deadline);
		fail("Startup background task не завершилась за 5 секунд");
	}
}
