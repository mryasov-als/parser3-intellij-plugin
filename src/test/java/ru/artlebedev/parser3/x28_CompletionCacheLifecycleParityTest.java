package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.DumbModeTestUtils;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3FileType;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3PseudoHashCompletionRegistry;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3MethodDocTypeResolver;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3PseudoHashCompletionService;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3EffectiveScopeService;
import ru.artlebedev.parser3.visibility.P3ScopeSnapshotCache;
import ru.artlebedev.parser3.visibility.P3VisibilityService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class x28_CompletionCacheLifecycleParityTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("www");
		Parser3ProjectSettings.getInstance(getProject()).setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		P3CompletionSymbolCache.getInstance(getProject()).setColdScopeFileLimitForTests(2);
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			P3CompletionSymbolCache.getInstance(getProject()).setColdScopeFileLimitForTests(64);
			P3CompletionSymbolCache.getInstance(getProject()).setRefreshPausedForTests(false);
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testUnrelatedSemanticEditKeepsExactChainCache() {
		VirtualFile changed = createParser3FileInDir(
				"www/pages/changed.p",
				"@main[]\n$data[\n\t$.before[value]\n]\n");
		VirtualFile stable = createParser3FileInDir(
				"www/pages/stable.p",
				"@main[]\n$data[\n\t$.stable[value]\n]\n");
		commitAndWait();

		P3ResolveResult first = resolve(stable, "data");
		assertNotNull(first);
		assertTrue(lookupNames(first).contains("stable"));

		replaceText(changed, "$.before", "$.after_");
		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult second = resolve(stable, "data");
		assertNotNull(second);
		assertTrue(lookupNames(second).contains("stable"));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Edit независимого файла должен сохранить exact-chain hit: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Edit независимого файла не должен запускать deep resolve: " + metrics,
				0L, (long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testVisibleDependencyEditInvalidatesOnlyDependentChain() {
		VirtualFile shared = createParser3FileInDir(
				"www/lib/shared.p",
				"@main[]\n$sharedData[\n\t$.before[value]\n]\n");
		VirtualFile dependent = createParser3FileInDir(
				"www/pages/dependent.p",
				"^use[/lib/shared.p]\n@main[]\n");
		VirtualFile unrelated = createParser3FileInDir(
				"www/pages/unrelated.p",
				"@main[]\n$localData[\n\t$.stable[value]\n]\n");
		commitAndWait();

		assertTrue(lookupNames(resolveRequired(dependent, "sharedData")).contains("before"));
		assertTrue(lookupNames(resolveRequired(unrelated, "localData")).contains("stable"));
		replaceText(shared, "$.before", "$.after_");

		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult changed = resolveRequired(dependent, "sharedData");
		assertTrue("Зависимый chain должен получить новое поле: " + lookupNames(changed),
				lookupNames(changed).contains("after_"));
		assertFalse("Зависимый chain не должен содержать stale поле: " + lookupNames(changed),
				lookupNames(changed).contains("before"));
		assertTrue("Зависимый chain должен быть пересчитан после edit: "
				+ P3CompletionPerfLog.snapshotMetrics(),
				P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.miss", 0L) >= 1L);

		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult stable = resolveRequired(unrelated, "localData");
		assertTrue(lookupNames(stable).contains("stable"));
		Map<String, Long> stableMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Независимый chain должен остаться в кеше: " + stableMetrics,
				stableMetrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Независимый chain не должен пересчитываться: " + stableMetrics,
				0L, (long) stableMetrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testClassDependencyEditInvalidatesDependentChain() {
		VirtualFile classFile = createParser3FileInDir(
				"www/classes/ItemService.p",
				"@CLASS\n"
						+ "ItemService\n\n"
						+ "@create[]\n"
						+ "$self.before[value]\n"
						+ "$result[$self]\n");
		VirtualFile page = createParser3FileInDir(
				"www/pages/class_dependency.p",
				"@USE\n"
						+ "/classes/ItemService.p\n\n"
						+ "@main[]\n"
						+ "$service[^ItemService::create[]]\n");
		commitAndWait();

		P3ResolveResult before = resolveRequired(page, "service");
		assertTrue(lookupNames(before).contains("before"));

		replaceText(classFile, "$self.before", "$self.after_");
		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult after = resolveRequired(page, "service");
		assertTrue("После edit class-файла должно появиться новое свойство: " + lookupNames(after),
				lookupNames(after).contains("after_"));
		assertFalse("После edit class-файла не должно остаться stale-свойство: " + lookupNames(after),
				lookupNames(after).contains("before"));
		assertTrue("Class dependency должна инвалидировать exact chain: "
						+ P3CompletionPerfLog.snapshotMetrics(),
				P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.miss", 0L) >= 1L);
	}

	public void testParser3FileRenameInvalidatesDependentChain() {
		VirtualFile shared = createParser3FileInDir(
				"www/lib/rename_source.p",
				"@main[]\n$renamedData[\n\t$.before[value]\n]\n");
		VirtualFile dependent = createParser3FileInDir(
				"www/pages/rename_dependent.p",
				"^use[/lib/rename_source.p]\n@main[]\n");
		commitAndWait();

		assertTrue(lookupNames(resolveRequired(dependent, "renamedData")).contains("before"));
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			try {
				shared.rename(this, "rename_source.txt");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		commitAndWait();

		P3CompletionPerfLog.resetMetrics();
		assertNull("После rename из Parser3-типа старый ^use chain не должен оставаться в кеше",
				resolve(dependent, "renamedData"));
		assertEquals("Topology edit не должен вернуть stale exact-chain hit: "
						+ P3CompletionPerfLog.snapshotMetrics(),
				0L,
				(long) P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.crossRequestHit", 0L));
	}

	public void testDocumentRootChangeInvalidatesWarmedChain() throws Exception {
		createParser3FileInDir(
				"www/auto.p",
				"@auto[]\n$rootData[\n\t$.outside[value]\n]\n");
		VirtualFile page = createParser3FileInDir(
				"www/site/pages/root_change.p",
				"@main[]\n");
		commitAndWait();

		assertTrue(lookupNames(resolveRequired(page, "rootData")).contains("outside"));
		setDocumentRoot("www/site");
		P3CompletionPerfLog.resetMetrics();
		assertNull("После сужения document_root внешний auto.p не должен оставаться видимым",
				resolve(page, "rootData"));
		assertEquals("Settings change не должен вернуть stale chain: "
						+ P3CompletionPerfLog.snapshotMetrics(),
				0L,
				(long) P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.crossRequestHit", 0L));
	}

	public void testActiveCompletionFileStateHasHardBound() throws Exception {
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		for (int i = 0; i < 320; i++) {
			LightVirtualFile file = new LightVirtualFile(
					"active_" + i + ".p",
					Parser3FileType.INSTANCE,
					"@main[]\n$value\n");
			index.registerChainCompletionPrefix(file, 8, 13);
		}

		assertTrue("Semantic generations должны быть ограничены",
				readPrivateMap(index, "currentFileSemanticGenerations").size() <= 256);
		assertTrue("Chain prefixes должны выселяться вместе с file state",
				readPrivateMap(index, "activeChainCompletionPrefixes").size() <= 256);
		assertTrue("Root prefixes не должны переживать file-state eviction",
				readPrivateMap(index, "activeRootCompletionPrefixes").size() <= 256);
		assertTrue("Root snapshots не должны переживать file-state eviction",
				readPrivateMap(index, "activeRootCompletionSnapshots").size() <= 256);
	}

	public void testExactChainCacheAndDependencyIndexHaveHardBound() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/chain_bound.p",
				"@main[]\n");
		commitAndWait();
		for (int i = 0; i < 540; i++) {
			assertNull(resolve(file, "missing_" + i));
		}

		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		Map<?, ?> cache = readPrivateMap(index, "chainResolveResultCache");
		Map<?, ?> reverse = readPrivateMap(index, "chainResolveResultsByDependency");
		assertTrue("Exact-chain cache должен соблюдать hard limit", cache.size() <= 512);
		Set<Object> reverseKeys = new HashSet<>();
		for (Object value : reverse.values()) {
			Set<?> keys = (Set<?>) value;
			assertFalse("Reverse dependency bucket не должен быть пустым", keys.isEmpty());
			assertTrue("Reverse dependency bucket не может быть больше основного cache",
					keys.size() <= cache.size());
			reverseKeys.addAll(keys);
		}
		assertEquals("Reverse dependency index не должен удерживать evicted keys",
				cache.keySet(), reverseKeys);
	}

	public void testMutationDuringResolveDoesNotPublishStaleChainCache() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/concurrent_publish.p",
				"@main[]\n$data[\n\t$.name[value]\n]\n");
		commitAndWait();
		P3VariableIndex index = new P3VariableIndex(getProject());
		AtomicBoolean mutationInjected = new AtomicBoolean();
		try {
			setPrivateField(index, "beforeChainResolveCachePublishForTests", (Runnable) () -> {
				if (!mutationInjected.compareAndSet(false, true)) return;
				try {
					AtomicLong generation = (AtomicLong) readPrivateField(
							index, "chainContentMutationGeneration");
					generation.incrementAndGet();
				} catch (Exception exception) {
					throw new RuntimeException(exception);
				}
			});
			P3ScopeContext scope = new P3ScopeContext(
					getProject(), file, (int) file.getLength());
			P3ResolveResult result = index.resolveChainResult(
					"data",
					new P3ResolverContext(
							getProject(),
							file,
							(int) file.getLength(),
							scope.getVariableSearchFiles(),
							P3ResolverContext.Mode.COMPLETION,
							P3ResolverContext.LookupMode.READ,
							true));
			assertNotNull(result);
			assertTrue(mutationInjected.get());
			assertTrue("Result, вычисленный до mutation, не должен публиковаться в cross-request cache",
					readPrivateMap(index, "chainResolveResultCache").isEmpty());
		} finally {
			Disposer.dispose(index);
			assertNull("Dispose не должен удерживать chain publish hook",
					readPrivateField(index, "beforeChainResolveCachePublishForTests"));
		}
	}

	public void testBroadScopeChainCacheKeepsWeightedDependencyBound() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/broad_scope.p",
				"@main[]\n");
		commitAndWait();
		ArrayList<VirtualFile> visibleFiles = new ArrayList<>();
		visibleFiles.add(file);
		for (int i = 0; i < 300; i++) {
			visibleFiles.add(new LightVirtualFile(
					"dependency_" + i + ".p",
					Parser3FileType.INSTANCE,
					"@main[]\n"));
		}
		P3VariableIndex index = new P3VariableIndex(getProject());
		try {
			assertNull(index.resolveChainResult(
					"missing_in_broad_scope",
					new P3ResolverContext(
							getProject(),
							file,
							(int) file.getLength(),
							visibleFiles,
							P3ResolverContext.Mode.COMPLETION,
							P3ResolverContext.LookupMode.READ,
							true)));
			Map<?, ?> reverse = readPrivateMap(index, "chainResolveResultsByDependency");
			int edgeCount = reverse.values().stream()
					.mapToInt(value -> ((Set<?>) value).size())
					.sum();
			assertTrue("Broad scope не должен создавать сотни reverse edges: " + edgeCount,
					edgeCount <= 128);
		} finally {
			Disposer.dispose(index);
		}
	}

	public void testProjectCachesClearOnDispose() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/dispose.p",
				"@main[]\n$data[\n\t$.name[value]\n]\n"
						+ "@typed[]\n$result[^hash::create[]]\n");
		commitAndWait();

		P3VariableIndex variableIndex = new P3VariableIndex(getProject());
		P3ScopeSnapshotCache scopeCache = new P3ScopeSnapshotCache(getProject());
		P3VisibilityService visibility = new P3VisibilityService(getProject());
		P3EffectiveScopeService effectiveScope = new P3EffectiveScopeService(getProject());
		P3MethodDocTypeResolver methodResolver = new P3MethodDocTypeResolver(getProject());
		try {
			List<VirtualFile> visibleFiles = visibility.getVisibleFiles(file);
			scopeCache.getSegmentToken(file, (int) file.getLength());
			P3ScopeContext scope = new P3ScopeContext(
					getProject(), file, (int) file.getLength());
			assertNotNull(variableIndex.resolveChainResult(
					"data",
					new P3ResolverContext(
							getProject(),
							file,
							(int) file.getLength(),
							scope.getVariableSearchFiles(),
							P3ResolverContext.Mode.COMPLETION,
							P3ResolverContext.LookupMode.READ,
							true)));
			effectiveScope.hasOwnMainLocals(file);
			assertNotNull(methodResolver.getMethodResolveResult(
					"typed", null, visibleFiles));

			assertFalse(readPrivateMap(variableIndex, "chainResolveResultCache").isEmpty());
			assertFalse(readPrivateMap(scopeCache, "structures").isEmpty());
			assertFalse(readPrivateMap(visibility, "visibleFilesCache").isEmpty());
			assertFalse(readPrivateMap(effectiveScope, "ownMainLocalsCache").isEmpty());
			assertFalse(readPrivateMap(methodResolver, "methodResultCache").isEmpty());
			assertTrue("P3VariableIndex должен быть Disposable",
					variableIndex instanceof Disposable);
			assertTrue("P3EffectiveScopeService должен быть Disposable",
					effectiveScope instanceof Disposable);
			assertTrue("P3MethodDocTypeResolver должен быть Disposable",
					methodResolver instanceof Disposable);
		} finally {
			Disposer.dispose(variableIndex);
			Disposer.dispose(scopeCache);
			Disposer.dispose(visibility);
			Disposer.dispose(effectiveScope);
			Disposer.dispose(methodResolver);
		}

		assertTrue(readPrivateMap(variableIndex, "chainResolveResultCache").isEmpty());
		assertTrue(readPrivateMap(variableIndex, "chainResolveResultsByDependency").isEmpty());
		assertTrue(readPrivateMap(scopeCache, "structures").isEmpty());
		assertTrue(readPrivateMap(scopeCache, "stableCache").isEmpty());
		assertTrue(readPrivateMap(scopeCache, "cursorCache").isEmpty());
		assertTrue(readPrivateMap(visibility, "visibleFilesCache").isEmpty());
		assertTrue(readPrivateMap(visibility, "dependencyRoots").isEmpty());
		assertTrue(readPrivateMap(effectiveScope, "ownMainLocalsCache").isEmpty());
		assertTrue(readPrivateMap(effectiveScope, "inheritedMainLocalsCache").isEmpty());
		assertTrue(readPrivateMap(methodResolver, "methodResultCache").isEmpty());
	}

	public void testScheduledPrewarmIsCancelledOnDispose() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		setPrivateBoolean(cache, "testRefreshPaused", false);
		java.lang.reflect.Method schedule = cache.getClass()
				.getDeclaredMethod("scheduleRefresh", long.class);
		schedule.setAccessible(true);
		schedule.invoke(cache, TimeUnit.MINUTES.toMillis(1L));

		AtomicBoolean scheduled = (AtomicBoolean) readPrivateField(cache, "refreshScheduled");
		assertTrue(scheduled.get());
		Object scheduledFuture = readPrivateFieldIfExists(cache, "scheduledRefresh");
		assertNotNull("Prewarm должен хранить cancellable future", scheduledFuture);
		schedule.invoke(cache, TimeUnit.SECONDS.toMillis(30L));
		Object earlierFuture = readPrivateField(cache, "scheduledRefresh");
		assertNotSame("Более ранний deadline должен заменить отложенную queued task",
				scheduledFuture, earlierFuture);
		assertTrue("Заменённая queued task должна быть отменена",
				((Future<?>) scheduledFuture).isCancelled());

		Disposer.dispose(cache);
		assertFalse("Dispose должен сбрасывать coalescing-флаг", scheduled.get());
		assertTrue("Dispose должен отменять queued prewarm",
				((Future<?>) earlierFuture).isCancelled());
		cache.requestFullRefresh();
		assertFalse("Disposed cache не должен планировать новый prewarm", scheduled.get());
	}

	public void testRunningPrewarmIsInterruptedOnDispose() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CountDownLatch interrupted = new CountDownLatch(1);
		setPrivateField(cache, "beforeRefreshWorkForTests", (Runnable) () -> {
			entered.countDown();
			try {
				release.await();
			} catch (InterruptedException exception) {
				interrupted.countDown();
				Thread.currentThread().interrupt();
			}
		});
		try {
			cache.requestFullRefresh();
			assertTrue("Background worker должен стартовать",
					entered.await(5L, TimeUnit.SECONDS));
			Future<?> running = (Future<?>) readPrivateField(cache, "scheduledRefresh");
			assertNotNull(running);

			Disposer.dispose(cache);
			assertTrue("Running future должен быть отменён", running.isCancelled());
			assertTrue("Dispose должен прервать running prewarm",
					interrupted.await(5L, TimeUnit.SECONDS));
			assertNull("Dispose не должен удерживать refresh hook",
					readPrivateField(cache, "beforeRefreshWorkForTests"));
		} finally {
			release.countDown();
			if (!Disposer.isDisposed(cache)) Disposer.dispose(cache);
		}
	}

	public void testBackgroundRefreshReadActionYieldsToEditorWrites() throws Exception {
		Path source = Path.of(
				"src", "main", "java", "ru", "artlebedev", "parser3", "index",
				"P3CompletionSymbolCache.java");
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int workerStart = text.indexOf("private void runRefreshWorker(long taskId)");
		int workerEnd = text.indexOf("private void checkRefreshWorkerCanceled()", workerStart);
		assertTrue("Должен найтись background refresh worker", workerStart >= 0 && workerEnd > workerStart);
		String worker = text.substring(workerStart, workerEnd);

		assertFalse("Background worker не должен удерживать обычный smart-mode read-lock",
				worker.contains("runReadActionInSmartMode"));
		assertTrue("Все тяжёлые вычисления worker-а должны идти через общий write-priority helper",
				worker.contains("runBackgroundReadAction"));
		int fullRead = worker.indexOf("FullRefreshState computed = runBackgroundReadAction");
		int firstPublicationLock = worker.indexOf("synchronized (fullRefreshLock)");
		assertTrue("Full refresh lock должен браться только после тяжёлого read-action",
				fullRead >= 0 && firstPublicationLock > fullRead);
		assertFalse("File refresh lock не должен охватывать тяжёлый read-action",
				worker.contains("synchronized (fullRefreshLock) {\n"
						+ "\t\t\t\t\t\t\tMap<VirtualFile, FileRefresh> computed"));

		int helperStart = text.indexOf("private <T> @Nullable T runBackgroundReadAction(");
		int helperEnd = text.indexOf("private void checkRefreshWorkerCanceled()", helperStart);
		assertTrue("Должен найтись общий background read helper", helperStart >= 0 && helperEnd > helperStart);
		String helper = text.substring(helperStart, helperEnd);
		assertTrue("Background read helper должен уступать write-action редактора",
				helper.contains("ReadAction.nonBlocking"));
		assertTrue("Background read helper должен ждать smart mode без блокировки UI",
				helper.contains(".inSmartMode(project)"));
		assertTrue("Background read helper должен выполняться синхронно внутри worker-а",
				helper.contains(".executeSynchronously()"));
		assertTrue("Background read helper не должен пережидать dumb mode",
				helper.contains(".expireWhen("));
	}

	public void testBackgroundRefreshDefersAcrossDumbModeTransition() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		java.lang.reflect.Method worker = cache.getClass()
				.getDeclaredMethod("runRefreshWorker", long.class);
		worker.setAccessible(true);
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		setPrivateField(cache, "beforeRefreshWorkForTests", (Runnable) () -> {
			entered.countDown();
			try {
				release.await();
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			}
		});
		setPrivateBoolean(cache, "fullRefreshRequested", true);
		setPrivateField(cache, "scheduledRefreshTaskId", 1L);
		((AtomicBoolean) readPrivateField(cache, "refreshScheduled")).set(true);

		Future<?> running = AppExecutorUtil.getAppExecutorService().submit(() -> {
			try {
				worker.invoke(cache, 1L);
			} catch (ReflectiveOperationException exception) {
				throw new RuntimeException(exception);
			}
		});
		try {
			assertTrue("Background worker должен дойти до начала refresh",
					entered.await(5L, TimeUnit.SECONDS));
			DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
				release.countDown();
				try {
					running.get(1L, TimeUnit.SECONDS);
				} catch (Exception exception) {
					throw new AssertionError(
							"Background worker не должен ждать окончания dumb mode", exception);
				}
				try {
					assertTrue("Отложенный full refresh не должен терять demand",
							(Boolean) readPrivateField(cache, "fullRefreshRequested"));
				} catch (Exception exception) {
					throw new RuntimeException(exception);
				}
			});
		} finally {
			release.countDown();
			Disposer.dispose(cache);
		}
	}

	public void testFullRefreshDemandDoesNotInvalidateReadyVariableRoots() throws Exception {
		createParser3FileInDir(
				"www/pages/prewarm_demand.p",
				"@main[]\n$value[test]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		try {
			assertTrue(cache.refreshNow());
			cache.setRefreshPausedForTests(true);
			long generationBefore = (Long) readPrivateField(cache, "variableRootGeneration");
			assertFalse((Boolean) readPrivateField(cache, "variableRootStateUncertain"));

			for (int i = 0; i < 16; i++) {
				cache.requestFullRefresh();
			}

			assertEquals("Повторный demand не является data invalidation",
					generationBefore,
					(long) (Long) readPrivateField(cache, "variableRootGeneration"));
			assertFalse("Готовый variable-root snapshot не должен становиться uncertain от demand",
					(Boolean) readPrivateField(cache, "variableRootStateUncertain"));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testRefreshNowConsumesCoveredFullRefreshDemand() throws Exception {
		createParser3FileInDir(
				"www/pages/synchronous_refresh.p",
				"@main[]\n$result[value]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			cache.requestFullRefresh();
			assertTrue((Boolean) readPrivateField(cache, "fullRefreshRequested"));

			assertTrue(cache.refreshNow());

			assertFalse("Опубликованный полный снимок должен поглотить старый demand",
					(Boolean) readPrivateField(cache, "fullRefreshRequested"));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testScopedColdResultDefersBackgroundFullPrewarm() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/deferred_prewarm.p",
				"@work[]\n$result[value]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		CountDownLatch release = new CountDownLatch(1);
		setPrivateField(cache, "beforeRefreshWorkForTests", (Runnable) () -> {
			try {
				release.await();
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			}
		});
		try {
			assertFalse(cache.getMainMethods(List.of(file), false).isEmpty());
			long deadlineNanos = (Long) readPrivateField(
					cache, "scheduledRefreshDeadlineNanos");
			long remainingMs = TimeUnit.NANOSECONDS.toMillis(
					deadlineNanos - System.nanoTime());
			assertTrue("Уже обслуженный малый cold scope не должен немедленно запускать "
					+ "full-project prewarm: " + remainingMs + "ms",
					remainingMs >= 100L);
		} finally {
			release.countDown();
			Disposer.dispose(cache);
		}
	}

	public void testTwoPhasePrewarmReusesReadyVariableRoots() throws Exception {
		createParser3FileInDir(
				"www/pages/two_phase_prewarm.p",
				"@work[]\n$value[test]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		java.lang.reflect.Method worker = java.util.Arrays.stream(
				cache.getClass().getDeclaredMethods())
				.filter(method -> "runRefreshWorker".equals(method.getName()))
				.filter(method -> method.getParameterCount() == 1)
				.findFirst()
				.orElse(null);
		assertNotNull(worker);
		worker.setAccessible(true);
		try {
			setPrivateBoolean(cache, "fullRefreshRequested", true);
			setPrivateBoolean(cache, "variableRootRefreshRequested", true);
			setPrivateField(cache, "scheduledRefreshTaskId", 1L);
			((AtomicBoolean) readPrivateField(cache, "refreshScheduled")).set(true);
			P3CompletionPerfLog.resetMetrics();

			worker.invoke(cache, 1L);
			assertNotNull("Первая фаза должна опубликовать variable roots",
					readPrivateField(cache, "variableRootState"));
			assertNull("Method/class каталог строится второй фазой",
					readPrivateField(cache, "state"));
			Object readyVariableRoots = readPrivateField(cache, "variableRootState");
			long variableRootGeneration = (Long) readPrivateField(
					cache, "variableRootGeneration");
			setPrivateBoolean(cache, "variableRootRefreshRequested", true);
			java.lang.reflect.Method installVariableRoots = cache.getClass().getDeclaredMethod(
					"installVariableRootState",
					readyVariableRoots.getClass(),
					long.class);
			installVariableRoots.setAccessible(true);
			assertTrue((Boolean) installVariableRoots.invoke(
					cache, readyVariableRoots, variableRootGeneration));
			assertFalse("Успешная публикация должна поглотить повторный demand той же generation",
					(Boolean) readPrivateField(cache, "variableRootRefreshRequested"));

			setPrivateField(cache, "scheduledRefreshTaskId", 2L);
			((AtomicBoolean) readPrivateField(cache, "refreshScheduled")).set(true);
			worker.invoke(cache, 2L);

			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertNotNull(readPrivateField(cache, "state"));
			assertEquals("Две фазы не должны дважды перечислять variable-index keys: "
					+ metrics,
					1L,
					(long) metrics.getOrDefault(
							"index.processAllKeysBackground.parser3.variables.calls", 0L));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testCaretReceiverEditMarksVariableRootSnapshotPending() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/caret_receiver_edit.p",
				"@main[]\n# placeholder\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			assertTrue(cache.refreshNow());

			replaceText(file, "# placeholder", "^items.add[]");

			assertTrue("Caret receiver edit должен пометить variable-root snapshot pending",
					readPrivateSet(cache, "pendingVariableRootFiles").contains(file));
			assertTrue("Unsaved overlay должен сразу видеть новый caret receiver root",
					cache.hasVariableRootNamePrefix("item"));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testRealVariableRootInvalidationAdvancesGenerationDespiteDemand() throws Exception {
		createParser3FileInDir(
				"www/pages/root_invalidation_generation.p",
				"@main[]\n$value[test]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			assertTrue(cache.refreshNow());
			long generationBefore = (Long) readPrivateField(cache, "variableRootGeneration");
			setPrivateBoolean(cache, "variableRootRefreshRequested", true);
			java.lang.reflect.Method invalidate = cache.getClass().getDeclaredMethod(
					"markVariableRootStateUncertain", String.class, long.class);
			invalidate.setAccessible(true);

			invalidate.invoke(cache, "testMutation", 0L);

			assertEquals("Data invalidation должна иметь собственную generation",
					generationBefore + 1L,
					(long) (Long) readPrivateField(cache, "variableRootGeneration"));
			assertTrue((Boolean) readPrivateField(cache, "variableRootStateUncertain"));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testStaleRefreshWorkerCannotClearReplacementSchedule() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		try {
			java.lang.reflect.Method worker = java.util.Arrays.stream(
					cache.getClass().getDeclaredMethods())
					.filter(method -> "runRefreshWorker".equals(method.getName()))
					.filter(method -> method.getParameterCount() == 1)
					.findFirst()
					.orElse(null);
			assertNotNull("Scheduler должен передавать worker-у identity задачи", worker);
			worker.setAccessible(true);
			AtomicBoolean scheduled =
					(AtomicBoolean) readPrivateField(cache, "refreshScheduled");
			scheduled.set(true);
			setPrivateField(cache, "scheduledRefreshTaskId", 2L);

			worker.invoke(cache, 1L);

			assertTrue("Устаревший callback не должен сбрасывать новую schedule", scheduled.get());
			assertEquals(2L, (long) (Long) readPrivateField(cache, "scheduledRefreshTaskId"));
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testDisposedCatalogRejectsLateWorkerInstall() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/late_install.p",
				"@late_method[]\n$result[value]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		assertTrue(cache.refreshNow());
		Object computedState = readPrivateField(cache, "state");
		long dirtyGeneration = (Long) readPrivateField(cache, "dirtyGeneration");
		long offsetGeneration = (Long) readPrivateField(cache, "offsetGeneration");
		java.lang.reflect.Method install = cache.getClass().getDeclaredMethod(
				"installFullState", computedState.getClass(), long.class, long.class);
		install.setAccessible(true);

		Disposer.dispose(cache);
		boolean installed = (Boolean) install.invoke(
				cache, computedState, dirtyGeneration, offsetGeneration);
		assertFalse("Поздний worker не должен публиковать state после dispose", installed);
		assertNull("Disposed catalog должен остаться пустым", readPrivateField(cache, "state"));
	}

	public void testOpeningParser3FileRequestsBackgroundPrewarm() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/pages/open_prewarm.p",
				"@main[]\n$result[value]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			assertFalse((Boolean) readPrivateField(cache, "fullRefreshRequested"));

			myFixture.configureFromExistingVirtualFile(file);
			com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

			assertTrue("Открытие Parser3-файла должно запросить background prewarm",
					(Boolean) readPrivateField(cache, "fullRefreshRequested"));
			assertFalse("Paused prewarm не должен выполняться синхронно при открытии файла",
					((AtomicBoolean) readPrivateField(cache, "refreshScheduled")).get());
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testPseudoHashRegistryKeepsOnlyCurrentUserConfig() throws Exception {
		Parser3PseudoHashCompletionService service = Parser3PseudoHashCompletionService.getInstance();
		String previousJson = service.getConfigJson();
		java.lang.reflect.Method getRegistryData = P3PseudoHashCompletionRegistry.class
				.getDeclaredMethod("getRegistryData", com.intellij.openapi.project.Project.class);
		getRegistryData.setAccessible(true);
		try {
			P3PseudoHashCompletionRegistry.clearCaches();
			for (int i = 0; i < 12; i++) {
				service.setConfigJson("["
						+ "{\"targets\":[{\"operator\":\"test-op-" + i
						+ "\",\"type\":\"params\"}],"
						+ "\"params\":[{\"name\":\"option_" + i
						+ "\",\"brackets\":\"[]\"}]}]");
				getRegistryData.invoke(null, getProject());
			}
			assertTrue("Registry не должен хранить историю пользовательских JSON",
					readPrivateStaticMap(P3PseudoHashCompletionRegistry.class, "userDataCache")
							.size() <= 1);
		} finally {
			service.setConfigJson(previousJson);
			P3PseudoHashCompletionRegistry.clearCaches();
		}
	}

	public void testOversizedSqlIsNotRetainedAsCacheKey() throws Exception {
		Map<?, ?> cache = readPrivateStaticMap(P3VariableFileIndex.class, "SQL_COLUMNS_CACHE");
		cache.clear();
		String sql = "SELECT id FROM items #" + "x".repeat(128 * 1024);
		try {
			assertEquals(List.of("id"), P3VariableFileIndex.parseSqlSelectColumns(sql));
			assertFalse("Большой SQL не должен удерживаться статическим cache key",
					cache.containsKey(sql));
		} finally {
			cache.clear();
		}
	}

	public void testColdCatalogDefersWithoutWaitingForPrewarm() {
		ArrayList<VirtualFile> files = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			files.add(createParser3FileInDir(
					"www/generated/Method" + i + ".p",
					"@method_" + i + "[]\n$result[value]\n"));
		}
		commitAndWait();

		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		P3CompletionPerfLog.resetMetrics();
		long started = System.nanoTime();
		try {
			cache.getMainMethods(files, false);
			fail("Cold catalog без готового prewarm должен отложить completion");
		} catch (ProcessCanceledException expected) {
			// Фоновый снимок будет опубликован отдельным запросом.
		}
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		assertTrue("Completion thread не должен ждать prewarm: " + elapsedMs + "ms",
				elapsedMs < 50L);
		cache.setRefreshPausedForTests(false);
		assertTrue("После отложенного cold request каталог должен строиться без corruption",
				cache.refreshNow());
	}

	public void testColdMethodPrefixCompletesWithoutFullCatalogBuild() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		VirtualFile target = createParser3FileInDir(
				"www/lib/cold_target.p",
				"@dstop[value]\n$result[$value]\n");
		for (int i = 0; i < 3; i++) {
			createParser3FileInDir(
					"www/generated/ColdMethod" + i + ".p",
					"@cold_method_" + i + "[]\n$result[value]\n");
		}
		VirtualFile file = createParser3FileInDir(
				"www/pages/cold_prefix.p",
				"@main[]\n^dsto<caret>\n");
		commitAndWait();

		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();
		try {
			LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
			assertNotNull("Cold prefix должен вернуть popup без ожидания полного каталога",
					elements);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			List<String> names = java.util.Arrays.stream(elements)
					.map(LookupElement::getLookupString)
					.toList();
			assertTrue("Cold prefix должен найти точный MAIN-метод: names=" + names
					+ " metrics=" + metrics,
					java.util.Arrays.stream(elements)
							.anyMatch(element -> "dstop".equals(element.getLookupString())));
			assertNotNull(myFixture.getLookup());
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
			assertEquals("Cold prefix не должен перечислять все method keys: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processAllKeysColdCompletion.parser3.methods.calls", 0L));
			assertTrue("Cold prefix должен использовать точный candidate-index query: " + metrics,
					metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);
			assertEquals("Cold prefix не должен строить полный каталог: " + metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.symbolCatalogBuild", 0L));
			assertTrue("Cold method completion должен укладываться в 100ms: " + metrics,
					metrics.getOrDefault(
							"stage.P3MethodCompletion.total.elapsedMs", Long.MAX_VALUE) <= 100L);

			LookupManager.getInstance(getProject()).hideActiveLookup();
			myFixture.configureFromExistingVirtualFile(file);
			P3CompletionPerfLog.resetMetrics();
			LookupElement[] repeated = myFixture.complete(CompletionType.BASIC);
			assertNotNull(repeated);
			assertTrue(java.util.Arrays.stream(repeated)
					.anyMatch(element -> "dstop".equals(element.getLookupString())));
			Map<String, Long> repeatedMetrics = P3CompletionPerfLog.snapshotMetrics();
			assertTrue("Повторный cold method prefix должен попасть в bounded cache: "
					+ repeatedMetrics,
					repeatedMetrics.getOrDefault("cache.coldMethodPrefix.hit", 0L) >= 1L);
			assertEquals("Повторный cold method prefix не должен снова обходить index keys: "
					+ repeatedMetrics,
					0L, (long) repeatedMetrics.getOrDefault(
							"index.processAllKeysColdCompletion.parser3.methods.calls", 0L));

			replaceText(target, "@dstop", "@dstore");
			LookupManager.getInstance(getProject()).hideActiveLookup();
			myFixture.configureFromExistingVirtualFile(file);
			P3CompletionPerfLog.resetMetrics();
			LookupElement[] afterEdit = myFixture.complete(CompletionType.BASIC);
			assertNotNull(afterEdit);
			List<String> afterEditNames = java.util.Arrays.stream(afterEdit)
					.map(LookupElement::getLookupString)
					.toList();
			assertTrue("Declaration edit должен сразу показать новый метод: "
					+ afterEditNames, afterEditNames.contains("dstore"));
			assertFalse("Declaration edit не должен вернуть stale cold-cache item: "
					+ afterEditNames, afterEditNames.contains("dstop"));
			assertTrue("Declaration edit должен инвалидировать cold prefix cache: "
					+ P3CompletionPerfLog.snapshotMetrics(),
					P3CompletionPerfLog.snapshotMetrics()
							.getOrDefault("cache.coldMethodPrefix.miss", 0L) >= 1L);

			P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
					.getScopeContextForCompletion(file, (int) file.getLength());
			String newMethodPrefix = "late_unique_method";
			assertTrue(cache.getMainMethodsForCompletion(
					scope.getMethodSearchFiles(),
					scope.isAllMethodsMode(),
					newMethodPrefix,
					name -> name.startsWith(newMethodPrefix)).isEmpty());
			Document targetDocument = FileDocumentManager.getInstance().getDocument(target);
			assertNotNull(targetDocument);
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					targetDocument.insertString(
							targetDocument.getTextLength(),
							"\n@late_unique_method[]\n$result[value]\n"));
			List<P3CompletionSymbolCache.MethodDescriptor> afterNewDeclaration =
					cache.getMainMethodsForCompletion(
							scope.getMethodSearchFiles(),
							scope.isAllMethodsMode(),
							newMethodPrefix,
							name -> name.startsWith(newMethodPrefix));
			assertTrue("Новое несохранённое declaration должно заменить negative cold cache",
					afterNewDeclaration.stream()
							.anyMatch(descriptor -> newMethodPrefix.equals(descriptor.name)));
		} finally {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			cache.setRefreshPausedForTests(false);
			settings.setMethodCompletionMode(
					Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		}
	}

	public void testColdClassPrefixCompletesWithoutFullCatalogBuild() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		VirtualFile target = createParser3FileInDir(
				"www/classes/ZetaLookupType987.p",
				"@CLASS\nZetaLookupType987\n\n@render[value]\n$result[$value]\n");
		for (int i = 0; i < 3; i++) {
			createParser3FileInDir(
					"www/generated/ColdClass" + i + ".p",
					"@CLASS\nColdClass" + i + "\n\n@render[]\n$result[value]\n");
		}
		VirtualFile file = createParser3FileInDir(
				"www/pages/cold_class_prefix.p",
				"@main[]\n^ZetaLookupType98<caret>\n");
		VirtualFile unrelated = createParser3FileInDir(
				"www/pages/unsaved_unrelated.p",
				"@main[]\n$other[value]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		Document unrelatedDocument = FileDocumentManager.getInstance().getDocument(unrelated);
		assertNotNull(unrelatedDocument);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				unrelatedDocument.insertString(
						unrelatedDocument.getTextLength(), "$unsaved_other[next]\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(unrelatedDocument);
		assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(unrelatedDocument));

		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();
		try {
			LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
			assertNotNull("Cold class prefix должен вернуть popup", elements);
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			List<String> names = java.util.Arrays.stream(elements)
					.map(LookupElement::getLookupString)
					.toList();
			assertTrue("Cold class prefix должен найти точный класс: names=" + names
					+ " metrics=" + metrics,
					names.contains("ZetaLookupType987"));
			assertNotNull(myFixture.getLookup());
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
			assertEquals("Cold class prefix не должен перечислять все class keys: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processAllKeysColdCompletion.parser3.classes.calls", 0L));
			assertTrue("Cold class prefix должен использовать точный candidate-index query: "
						+ metrics,
					metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);
			assertEquals("Cold class prefix не должен строить полный каталог: " + metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.symbolCatalogBuild", 0L));
			assertEquals("Class prefix без совпадающей переменной не должен читать variable scope: "
					+ metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.externalVisibleVariables", 0L));
			assertTrue("Cold class-name completion должен укладываться в 100ms: " + metrics,
					metrics.getOrDefault(
							"stage.P3MethodCompletion.total.elapsedMs", Long.MAX_VALUE) <= 100L);

			LookupManager.getInstance(getProject()).hideActiveLookup();
			myFixture.configureFromExistingVirtualFile(file);
			P3CompletionPerfLog.resetMetrics();
			LookupElement[] repeated = myFixture.complete(CompletionType.BASIC);
			assertNotNull(repeated);
			assertTrue(java.util.Arrays.stream(repeated)
					.anyMatch(element ->
							"ZetaLookupType987".equals(element.getLookupString())));
			Map<String, Long> repeatedMetrics = P3CompletionPerfLog.snapshotMetrics();
			assertTrue("Повторный cold class prefix должен попасть в bounded cache: "
					+ repeatedMetrics,
					repeatedMetrics.getOrDefault("cache.coldClassPrefix.hit", 0L) >= 1L);
			assertEquals("Повторный cold class prefix не должен снова обходить index keys: "
					+ repeatedMetrics,
					0L, (long) repeatedMetrics.getOrDefault(
							"index.processAllKeysColdCompletion.parser3.classes.calls", 0L));

			replaceText(target, "ZetaLookupType987", "ZetaLookupType988");
			LookupManager.getInstance(getProject()).hideActiveLookup();
			myFixture.configureFromExistingVirtualFile(file);
			P3CompletionPerfLog.resetMetrics();
			LookupElement[] afterEdit = myFixture.complete(CompletionType.BASIC);
			assertNotNull(afterEdit);
			List<String> afterEditNames = java.util.Arrays.stream(afterEdit)
					.map(LookupElement::getLookupString)
					.toList();
			assertTrue("Class declaration edit должен сразу показать новый класс: "
					+ afterEditNames, afterEditNames.contains("ZetaLookupType988"));
			assertFalse("Class declaration edit не должен вернуть stale cold-cache item: "
					+ afterEditNames, afterEditNames.contains("ZetaLookupType987"));
			assertTrue("Class declaration edit должен инвалидировать cold prefix cache: "
					+ P3CompletionPerfLog.snapshotMetrics(),
					P3CompletionPerfLog.snapshotMetrics()
							.getOrDefault("cache.coldClassPrefix.miss", 0L) >= 1L);

			P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
					.getScopeContextForCompletion(file, (int) file.getLength());
			String newClassPrefix = "OmegaNewClassUnique";
			assertTrue(cache.getClassesForCompletion(
					scope.getClassSearchFiles(),
					true,
					newClassPrefix,
					name -> name.startsWith(newClassPrefix)).isEmpty());
			Document targetDocument = FileDocumentManager.getInstance().getDocument(target);
			assertNotNull(targetDocument);
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					targetDocument.insertString(
							targetDocument.getTextLength(),
							"\n@CLASS\nOmegaNewClassUnique\n\n@render[]\n$result[value]\n"));
			List<P3CompletionSymbolCache.ClassDescriptor> afterNewDeclaration =
					cache.getClassesForCompletion(
							scope.getClassSearchFiles(),
							true,
							newClassPrefix,
							name -> name.startsWith(newClassPrefix));
			assertTrue("Новый несохранённый класс должен заменить negative cold cache",
					afterNewDeclaration.stream()
							.anyMatch(descriptor -> newClassPrefix.equals(descriptor.name)));
		} finally {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			cache.setRefreshPausedForTests(false);
			settings.setMethodCompletionMode(
					Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		}
	}

	public void testColdProjectFileSetUsesSingleDedicatedIndexQuery() {
		VirtualFile empty = createParser3FileInDir(
				"www/generated/empty.p", "# пустой Parser3-файл\n");
		for (int i = 0; i < 5; i++) {
			createParser3FileInDir(
					"www/generated/FileSet" + i + ".p",
					"@method_" + i + "[]\n$result[value]\n");
		}
		commitAndWait();

		P3CompletionPerfLog.resetMetrics();
		long started = System.nanoTime();
		List<VirtualFile> files = P3VisibilityService.getInstance(getProject())
				.getAllProjectFiles();
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("File-set index должен включать файл без методов и классов",
				files.contains(empty));
		assertTrue("Cold file-set должен читаться одним dedicated index query: " + metrics,
				metrics.getOrDefault(
						"index.processValuesProjectFileSet.parser3.files.calls", 0L) == 1L);
		assertTrue("Cold file-set не должен превышать 100ms: " + elapsedMs
				+ "ms metrics=" + metrics, elapsedMs <= 100L);
	}

	public void testAllProjectFilesSnapshotRebuildsAfterDumbToSmartTransition() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/dumb_snapshot.p",
				"@main[]\n$result[value]\n");
		commitAndWait();
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		DumbModeTestUtils.runInDumbModeSynchronously(
				getProject(), visibility::getAllProjectFiles);

		P3CompletionPerfLog.resetMetrics();
		assertTrue(visibility.getAllProjectFiles().contains(file));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Smart mode не должен переиспользовать dumb snapshot: " + metrics,
				metrics.getOrDefault(
						"index.processValuesProjectFileSet.parser3.files.calls", 0L) >= 1L);
	}

	public void testAllMethodsScopeChecksAutouseWithSingleScopedIndexQuery() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		for (int i = 0; i < 5; i++) {
			createParser3FileInDir(
					"www/generated/AutouseScope" + i + ".p",
					"@method_" + i + "[]\n$result[value]\n");
		}
		VirtualFile file = createParser3FileInDir(
				"www/pages/autouse_scope.p",
				"@main[]\n$result[value]\n");
		commitAndWait();

		try {
			P3CompletionPerfLog.resetMetrics();
			P3ScopeContext scope = new P3ScopeContext(
					getProject(), file, (int) file.getLength());
			assertFalse(scope.hasAutouse());
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Готовые заголовки должны проверять @autouse без повторного index query: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processValuesAutouse.parser3.methods.calls", 0L));
			P3CompletionPerfLog.resetMetrics();
			assertFalse(ru.artlebedev.parser3.index.P3MethodIndex.getInstance(getProject())
					.hasTopLevelMethodInFiles("autouse", scope.getMethodSearchFiles()));
			Map<String, Long> headerMetrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Повторная проверка заголовка не должна вычислять результаты методов: " + headerMetrics,
					0L, (long) headerMetrics.getOrDefault("methodResult.calls", 0L));
		} finally {
			settings.setMethodCompletionMode(
					Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		}
	}

	public void testColdVariablePrefixUsesExactCandidateIndexWithoutStartingDeepResolver() {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			assertFalse("Cold variable-prefix должен проверить index и доказать no-match",
					cache.hasVariableRootNamePrefix("missing_prefix"));
			assertTrue("Cold prefix должен запросить фоновый variable-root snapshot",
					(Boolean) readPrivateField(cache, "variableRootRefreshRequested"));
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Cold variable-prefix не должен перечислять все variable keys: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processAllKeysColdPrefix.parser3.variables.calls", 0L));
			assertTrue("Cold prefix должен читать точный candidate-index key: " + metrics,
					metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);
			assertEquals("Cold prefix не должен сканировать Parser3-файлы: " + metrics,
					0L, (long) metrics.getOrDefault("files.scanned", 0L));
		} catch (Exception exception) {
			throw new RuntimeException(exception);
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testColdGetterPrefixUsesExactCandidateIndexWithoutAllKeys() {
		createParser3FileInDir(
				"www/classes/GetterFixture.p",
				"@CLASS\nGetterFixture\n\n@GET_work[]\n$result[test]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			assertTrue(cache.hasGetterNamePrefix("wo"));
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Cold getter-prefix не должен перечислять все method keys: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processAllKeysColdPrefix.parser3.methods.calls", 0L));
			assertTrue("Cold getter-prefix должен читать точный candidate-index key: " + metrics,
					metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testColdExternalGetterRootCompletionUsesPropertyPrefix() {
		createParser3FileInDir(
				"www/classes/GetterOwner.p",
				"@CLASS\nGetterOwner\n\n@GET_work[]\n$result[test]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/getter_root.p",
				"^use[/classes/GetterOwner.p]\n"
						+ "@CLASS\nGetterOwner\n\n@main[]\n$wo<caret>\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		myFixture.configureFromExistingVirtualFile(file);
		try {
			LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
			assertNotNull(elements);
			assertTrue("Внешний @GET_work должен участвовать в cold $wo completion",
					java.util.Arrays.stream(elements)
							.anyMatch(element -> "work".equals(element.getLookupString())));
			assertNotNull(myFixture.getLookup());
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
		} finally {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			cache.setRefreshPausedForTests(false);
		}
	}

	public void testColdPrefixScopeCacheHasWeightedBound() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			ArrayList<VirtualFile> broadScope = new ArrayList<>();
			for (int i = 0; i < 500; i++) {
				broadScope.add(new LightVirtualFile(
						"scope_" + i + ".p", Parser3FileType.INSTANCE, "@main[]\n"));
			}
			for (int i = 0; i < 100; i++) {
				String prefix = "missing_weighted_" + i;
				cache.getMainMethodsForCompletion(
						broadScope, false, prefix, name -> name.startsWith(prefix));
			}

			long retainedDependencyFiles = 0L;
			for (Object symbols : readPrivateMap(cache, "scopeCache").values()) {
				retainedDependencyFiles += ((Set<?>) readPrivateField(symbols, "files")).size();
			}
			assertTrue("Scope cache должен иметь весовой предел, retained="
						+ retainedDependencyFiles,
					retainedDependencyFiles <= 32_768L);
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testDumbModeColdCatalogCancelsWithoutIndexAccessAndRecovers() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/dumb_mode.p",
				"@safe_method[]\n$result[value]\n");
		commitAndWait();

		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		P3CompletionPerfLog.resetMetrics();
		DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
			try {
				cache.getFileMethods(file);
				fail("Cold catalog в dumb mode должен отложить completion");
			} catch (ProcessCanceledException expected) {
				// Индексный запрос в dumb mode не выполняется.
			}
		});
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Dumb mode не должен обращаться к FileBasedIndex: " + metrics,
				0L, (long) metrics.getOrDefault("index.getFileData.calls", 0L));
		assertEquals("Dumb mode не должен запускать project scan: " + metrics,
				0L, (long) metrics.getOrDefault("files.scanned.symbolCatalogBuild", 0L));

		cache.setRefreshPausedForTests(false);
		assertTrue("После dumb mode каталог должен восстановиться", cache.refreshNow());
		assertTrue(cache.getFileMethods(file).stream()
				.anyMatch(method -> "safe_method".equals(method.name)));
	}

	public void testAllMethodsCompletionCancelsBeforeProjectFileFallbackInDumbMode() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		settings.setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		createParser3FileInDir(
				"www/lib/dumb_all_methods.p",
				"@safe_method[]\n$result[value]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/dumb_all_methods_completion.p",
				"@main[]\n^safe_<caret>\n");
		commitAndWait();

		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();
		try {
			DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
				try {
					myFixture.complete(CompletionType.BASIC);
				} catch (ProcessCanceledException expected) {
					// ALL_METHODS completion откладывается до окончания индексации.
				}
			});
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Dumb ALL_METHODS не должен строить список проекта: " + metrics,
					0L, (long) metrics.getOrDefault("cache.allProjectFiles.miss", 0L));
			assertEquals("Dumb ALL_METHODS не должен обращаться к file-set index: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.processValuesProjectFileSet.parser3.files.calls", 0L));
			assertEquals("Dumb ALL_METHODS не должен запускать symbol catalog scan: " + metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.symbolCatalogBuild", 0L));
		} finally {
			cache.setRefreshPausedForTests(false);
			settings.setMethodCompletionMode(
					Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		}
	}

	public void testCompletionContributorStaysSafeInDumbModeAndRecovers() {
		createParser3FileInDir(
				"www/lib/dumb_methods.p",
				"@dstop[value]\n$result[$value]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/dumb_completion.p",
				"@USE\n/lib/dumb_methods.p\n\n@main[]\n^dsto<caret>\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();

		DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
			try {
				myFixture.complete(CompletionType.BASIC);
			} catch (ProcessCanceledException expected) {
				// Cold completion откладывается до окончания индексации.
			}
		});
		Map<String, Long> dumbMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Contributor в dumb mode не должен читать Parser3 indexes: " + dumbMetrics,
				0L, (long) dumbMetrics.getOrDefault("index.getFileData.calls", 0L));
		assertEquals("Contributor в dumb mode не должен сканировать проект: " + dumbMetrics,
				0L, (long) dumbMetrics.getOrDefault("files.scanned.symbolCatalogBuild", 0L));

		cache.setRefreshPausedForTests(false);
		assertTrue(cache.refreshNow());
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		assertNotNull(elements);
		assertTrue(java.util.Arrays.stream(elements)
				.anyMatch(element -> "dstop".equals(element.getLookupString())));
		assertNotNull(myFixture.getLookup());
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
		LookupManager.getInstance(getProject()).hideActiveLookup();
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private void replaceText(VirtualFile file, String oldText, String newText) {
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);
		int offset = document.getText().indexOf(oldText);
		assertTrue("Fixture должен содержать " + oldText, offset >= 0);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(offset, offset + oldText.length(), newText));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	private P3ResolveResult resolveRequired(VirtualFile file, String chain) {
		P3ResolveResult result = resolve(file, chain);
		assertNotNull("Должен разрешиться chain " + chain, result);
		return result;
	}

	private P3ResolveResult resolve(VirtualFile file, String chain) {
		int offset = (int) file.getLength();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		return P3VariableIndex.getInstance(getProject()).resolveChainResult(
				chain,
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true));
	}

	private static @NotNull List<String> lookupNames(@NotNull P3ResolveResult result) {
		return result.completionItems.stream()
				.map(element -> element.lookupName)
				.toList();
	}

	private static @NotNull Map<?, ?> readPrivateMap(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return (Map<?, ?>) field.get(target);
	}

	private static @NotNull Set<?> readPrivateSet(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return (Set<?>) field.get(target);
	}

	private static @NotNull Object readPrivateField(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(target);
	}

	private static Object readPrivateFieldIfExists(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		try {
			return readPrivateField(target, fieldName);
		} catch (NoSuchFieldException ignored) {
			return null;
		}
	}

	private static void setPrivateBoolean(
			@NotNull Object target,
			@NotNull String fieldName,
			boolean value
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		field.setBoolean(target, value);
	}

	private static void setPrivateField(
			@NotNull Object target,
			@NotNull String fieldName,
			Object value
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static @NotNull Map<?, ?> readPrivateStaticMap(
			@NotNull Class<?> owner,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = owner.getDeclaredField(fieldName);
		field.setAccessible(true);
		return (Map<?, ?>) field.get(null);
	}
}
