package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionsService;
import ru.artlebedev.parser3.visibility.P3VisibilityService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Нагрузочные regression-тесты completion на синтетическом обезличенном проекте.
 */
public class x17_PerformanceCompletionTest extends Parser3TestCase {

	private static final int PROJECT_CLASS_COUNT = 1000;
	private static final int VISIBLE_HELPER_COUNT = 600;
	private static final long HOT_COMPLETION_LIMIT_MS = 250;
	private static final long ALIAS_COMPLETION_LIMIT_MS = 450;
	private static final long HOT_NAVIGATION_LIMIT_MS = 350;

	@Override
	protected void tearDown() throws Exception {
		try {
			setSqlInjections();
		} finally {
			super.tearDown();
		}
	}

	public void testObjectDotCompletionInAutouseProjectWithThousandFilesIsFast() {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createHeavyAutouseProject();

		VirtualFile page = createParser3FileInDir("pages/page.p",
				"@main[]\n" +
						"# обезличенный нагрузочный кейс: autouse + много файлов + hash-chain completion\n" +
						"$person[\n" +
						"\t$.profile[\n" +
						"\t\t$.members[\n" +
						"\t\t\t$.name[test_user]\n" +
						"\t\t\t$.items[\n" +
						"\t\t\t\t$.title[test_item]\n" +
						"\t\t\t]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"]\n" +
						"$target[$person.profile.members]\n" +
						"$target.<caret>\n");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> warmup = complete(page);
		assertTrue("Нагрузочный completion должен видеть hash key name: " + warmup, warmup.contains("name"));
		assertTrue("Нагрузочный completion должен видеть hash key items.: " + warmup, warmup.contains("items."));

		long worstMs = 0;
		for (int i = 0; i < 3; i++) {
			long start = System.nanoTime();
			List<String> completions = complete(page);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			worstMs = Math.max(worstMs, elapsedMs);
			assertTrue("Completion должен сохранять hash key name: " + completions, completions.contains("name"));
			assertTrue("Completion должен сохранять hash key items.: " + completions, completions.contains("items."));
		}

		assertTrue("Горячий object-dot completion на " + PROJECT_CLASS_COUNT
						+ " Parser3-файлах должен укладываться в " + HOT_COMPLETION_LIMIT_MS
						+ "ms, худший прогретый прогон=" + worstMs + "ms",
				worstMs <= HOT_COMPLETION_LIMIT_MS);
	}

	public void testMainHashCompletionIgnoresDisconnectedClassFiles() throws Exception {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createDisconnectedClassProject();

		String pageText =
				"@main[]\n" +
						"# обезличенный кейс: MAIN видит только несколько файлов, классы лежат отдельно\n" +
						"$person[\n" +
						"\t$.name[test_user]\n" +
						"\t$.items[\n" +
						"\t\t$.title[test_item]\n" +
						"\t]\n" +
						"]\n" +
						"$person.<caret>\n";
		VirtualFile page = createParser3FileInDir("pages/disconnected_classes_page.p", pageText);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), page, pageText.indexOf("<caret>"));
		scopeContext.getVariableSearchFiles();
		assertNull("Контекст переменных не должен заранее строить classSearchFiles",
				readLazyClassSearchFiles(scopeContext));

		List<String> warmup = complete(page);
		assertTrue("Completion должен видеть локальный hash key name: " + warmup, warmup.contains("name"));
		assertTrue("Completion должен видеть локальный hash key items.: " + warmup, warmup.contains("items."));

		long worstMs = 0;
		for (int i = 0; i < 3; i++) {
			long start = System.nanoTime();
			List<String> completions = complete(page);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			worstMs = Math.max(worstMs, elapsedMs);
			assertTrue("Completion должен сохранять hash key name: " + completions, completions.contains("name"));
			assertTrue("Completion должен сохранять hash key items.: " + completions, completions.contains("items."));
		}

		assertTrue("Hash completion не должен зависеть от " + PROJECT_CLASS_COUNT
						+ " неподключённых классов, худший прогретый прогон=" + worstMs + "ms",
				worstMs <= HOT_COMPLETION_LIMIT_MS);
	}

	public void testSelfRootCompletionSkipsResolverForGlobalNoMatchPrefix() {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createHeavyAutouseProject();

		VirtualFile page = createParser3FileInDir("pages/self_no_match_prefix.p",
				"@main[]\n" +
						"# обезличенный кейс: случайный хвост не должен запускать тяжёлый resolver\n" +
						"$self.workю<caret>\n");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> warmup = complete(page);
		assertTrue("No-match prefix не должен давать переменные: " + warmup, warmup.isEmpty());

		long start = System.nanoTime();
		List<String> completions = complete(page);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

		assertTrue("No-match prefix не должен давать переменные: " + completions, completions.isEmpty());
		assertTrue("No-match root completion не должен строить тяжёлый resolver, elapsed=" + elapsedMs + "ms",
				elapsedMs <= HOT_COMPLETION_LIMIT_MS);
	}

	public void testWildcardSourceDotCompletionSkipsEagerSourceResolveWhenShapeUnknown() throws Exception {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setDocumentRoot("www");
		VirtualFile page = createParser3FileInDir("www/pages/wildcard_source_dot_fast.p",
				"@main[]\n" +
						"$list[^load_unknown_items[]]\n" +
						"$work[$list.*]\n" +
						"$work.<caret>\n");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		complete(page);

		long start = System.nanoTime();
		List<String> completions = complete(page);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

		assertNotNull("Dot completion должен вернуть результат без падения", completions);
		assertTrue("Недоказанный wildcard-source dot completion не должен eager-resolve-ить source chain, elapsed="
						+ elapsedMs + "ms",
				elapsedMs <= HOT_COMPLETION_LIMIT_MS);
	}

	public void testCaretMethodCompletionForForeachValueUsesKnownRootShapeBeforeSourceResolve() throws Exception {
		VirtualFile page = createCaretMethodForeachValuePage("^v.sta<caret>");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Method completion для ^v.sta должен использовать готовую root-структуру без медленного source/value graph");
		assertTrue("Method completion должен видеть ключ stages_history: " + completions,
				completions.contains("stages_history") || completions.contains("stages_history."));
	}

	public void testNestedCaretMethodCompletionForForeachValueUsesKnownRootKeyBeforeSourceResolve() throws Exception {
		VirtualFile page = createCaretMethodForeachValuePage("^v.stages_history.<caret>", "$v.stages_history[]", true);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Nested method completion для ^v.stages_history. должен проверять известный root key до source/value graph");
		assertNotNull("Nested method completion должен вернуть результат без зависания", completions);
	}

	public void testNestedCaretMethodCompletionForSyntheticForeachKeySkipsVisibleFilesResolve() throws Exception {
		VirtualFile page = createCaretMethodForeachValuePage("^v.stages_history.<caret>", "$unused[$v.stages_history]", true);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Nested method completion для synthetic ^v.stages_history. должен обходиться без повторного обхода visibleFiles");
		assertNotNull("Nested method completion для synthetic foreach-key должен вернуть результат без повторного обхода visibleFiles", completions);
	}

	public void testNestedCaretMethodCompletionForSyntheticForeachKeyUsesCurrentFileRootBeforeExternalSnapshot() throws Exception {
		VirtualFile page = createAutoPCaretMethodForeachValuePage("^v.stages_history.<caret>", "$unused[$v.stages_history]");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Nested method completion для synthetic ^v.stages_history. должен брать root из текущего файла до внешнего snapshot");
		assertNotNull("Nested method completion для synthetic foreach-key должен вернуть результат без обхода внешних переменных", completions);
	}

	public void testNestedCaretMethodCompletionForForeachFieldAliasDoesNotResolveChildShapeEagerly() throws Exception {
		VirtualFile page = createAutoPCaretMethodForeachValuePage(
				"^v2.dt.<caret>",
				"$all_stages_dt[$v.stages_history]\n" +
						"\t$v2[$all_stages_dt]\n" +
						"\t$v2.uid[$v.uid]\n" +
						"\t$v2.title[$v.title]\n" +
						"\t$v2.statusData[$v.statusData]\n" +
						"\t$v2.edm_system[$v.edm_system]\n" +
						"\t$v2.hasBrief[$v.hasBrief]\n" +
						"\t$v2.status[$v.status]\n" +
						"\t$v2.dt_start[$v.stages_history.dt_start]\n" +
						"\t$v2.dt[$v.stages_history.dt]"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Nested method completion для ^v2.dt. должен использовать быстрый hash-path route");
		assertNotNull("Nested method completion для ^v2.dt. должен вернуть результат без зависания", completions);
		assertTrue("Completion для scalar/hash-key ^v2.dt. должен сохранить стандартные методы, есть: " + completions,
				completions.contains("trim") || completions.contains("sql-string") || completions.contains("format"));
	}

	public void testCaretMethodCompletionForForeachFieldAliasRootDoesNotResolveChildShapeEagerly() throws Exception {
		VirtualFile page = createAutoPCaretMethodForeachValuePage(
				"^v2.<caret>",
				"$all_stages_dt[$v.stages_history]\n" +
						"\t$v2[$all_stages_dt]\n" +
						"\t$v2.uid[$v.uid]\n" +
						"\t$v2.title[$v.title]\n" +
						"\t$v2.statusData[$v.statusData]\n" +
						"\t$v2.edm_system[$v.edm_system]\n" +
						"\t$v2.hasBrief[$v.hasBrief]\n" +
						"\t$v2.status[$v.status]\n" +
						"\t$v2.dt_start[$v.stages_history.dt_start]\n" +
						"\t$v2.dt[$v.stages_history.dt]"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> completions = completeHot(page,
				"Root method completion для ^v2. должен использовать готовую rootCompletionShape");
		assertNotNull("Root method completion для ^v2. должен вернуть результат без зависания", completions);
		assertTrue("Completion для ^v2. должен сохранить hash-key dt, есть: " + completions,
				completions.contains("dt.") || completions.contains("dt"));
		assertTrue("Completion для ^v2. должен сохранить стандартные hash-методы, есть: " + completions,
				completions.contains("foreach") || completions.contains("keys") || completions.contains("count"));
	}

	public void testLocalAliasHashCompletionDoesNotScanEveryVisibleFilePerColumn() throws Exception {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setDocumentRoot("www");
		createManyVisibleHelperFiles();
		createParser3FileInDir("www/lib/data_provider.p",
				"@get_table_list[][locals]\n" +
						"$rows[^table::create{id\tname\tlogin\ttitle\tcode\tstatus\tcreated_at\tupdated_at\tfilename\tweb_name\trubric_id\timage_id\tthumb\tdate\tpriority\tscore\n" +
						"1\ttest_name\ttest_user\ttest_title\ttest_code\tactive\t2026-01-01\t2026-01-02\ttest.txt\ttest-item\t10\t20\ttest.jpg\t2026-01-03\t1\t5\n" +
						"}]\n" +
						"$result[$rows]\n");
		setMainAuto("www/auto.p");

		String content =
				"@main[][locals]\n" +
						"^use[../lib/data_provider.p]\n" +
						"$list[^get_table_list[]]\n" +
						"$list[^list.hash[id]]\n" +
						"$work[$list.[$item_id]]\n" +
						"$work.<caret>\n";
		VirtualFile page = createParser3FileInDir("www/pages/local_alias_hash_completion.p", content);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> warmup = complete(page);
		assertTrue("Локальный alias completion должен видеть колонку name: " + warmup, warmup.contains("name"));
		assertTrue("Локальный alias completion должен видеть колонку filename: " + warmup, warmup.contains("filename"));

		long worstMs = 0;
		List<Long> runs = new java.util.ArrayList<>();
		for (int i = 0; i < 3; i++) {
			long start = System.nanoTime();
			List<String> completions = complete(page);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			runs.add(elapsedMs);
			worstMs = Math.max(worstMs, elapsedMs);
			assertTrue("Completion должен сохранить колонку name: " + completions, completions.contains("name"));
			assertTrue("Completion должен сохранить колонку filename: " + completions, completions.contains("filename"));
		}
		System.out.println("[P3Perf] localAliasHashCompletion visibleFiles=" + VISIBLE_HELPER_COUNT
				+ " runsMs=" + runs
				+ " worstMs=" + worstMs);

		assertTrue("Local alias completion не должен заново обходить " + VISIBLE_HELPER_COUNT
						+ " видимых файлов на каждую колонку, худший прогретый прогон=" + worstMs + "ms",
				worstMs <= ALIAS_COMPLETION_LIMIT_MS);
	}

	public void testHashKeyNavigationInAutouseProjectWithThousandFilesIsFast() {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createHeavyAutouseProject();

		String pageText =
				"@main[]\n" +
						"# обезличенный нагрузочный кейс: navigation не должна пересканировать весь проект\n" +
						"$person[\n" +
						"\t$.profile[\n" +
						"\t\t$.members[\n" +
						"\t\t\t$.name[test_user]\n" +
						"\t\t\t$.items[\n" +
						"\t\t\t\t$.title[test_item]\n" +
						"\t\t\t]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"]\n" +
						"$target[$person.profile.members]\n" +
						"$value[$target.name]\n";
		VirtualFile page = createParser3FileInDir("pages/navigation_page.p", pageText);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		myFixture.configureFromExistingVirtualFile(page);

		int clickOffset = pageText.indexOf("$target.name") + "$target.".length();
		PsiElement[] warmupTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(), myFixture.getEditor(), clickOffset);
		assertNotNull("Прогрев navigation должен вернуть target", warmupTargets);
		assertEquals("Navigation должна вести к одному source key", 1, warmupTargets.length);
		assertEquals("Navigation должна вести к source key name",
				pageText.indexOf("name", pageText.indexOf("$.name")),
				warmupTargets[0].getTextOffset());

		long worstMs = 0;
		for (int i = 0; i < 3; i++) {
			long start = System.nanoTime();
			PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
					getProject(), myFixture.getEditor(), clickOffset);
			long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			worstMs = Math.max(worstMs, elapsedMs);
			assertNotNull("Горячая navigation должна вернуть target", targets);
			assertEquals("Горячая navigation должна сохранить один target", 1, targets.length);
		}

		assertTrue("Горячая hash-key navigation на " + PROJECT_CLASS_COUNT
						+ " Parser3-файлах должна укладываться в " + HOT_NAVIGATION_LIMIT_MS
						+ "ms, худший прогретый прогон=" + worstMs + "ms",
				worstMs <= HOT_NAVIGATION_LIMIT_MS);
	}

	public void testRealSqlHashKeyNavigationDoesNotBuildParentCompletionItems() throws Exception {
		setDocumentRoot("www");
		setSqlInjections("^self.oSql.hash");
		createParser3FileInDir("www/modules/site/v2/site.p",
				"@CLASS\n" +
						"TestSite\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSQL[^hash::create[]]\n" +
						"$result[$self]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/modules/site/v2/site.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^TestSite::create[]]\n" +
						"\n" +
						"@autouse[className]\n" +
						"$result[]\n" +
						"^switch[$className]{\n" +
						"\t^case[DemoPage]{^use[/features/DemoPage.p]}\n" +
						"}\n");
		setMainAuto("www/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@CLASS\n" +
						"DemoPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.oSql[$MAIN:site.oSQL]\n" +
						"\n" +
						"@create[]\n" +
						"$self._storage[^hash::create[]]\n" +
						"\n" +
						"@tst[test]\n" +
						"$self.work.is_store\n" +
						"\n" +
						"@GET_work[]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"\t$itemId(1)\n" +
						"\t$work[^hash::create[]]\n" +
						"\t$work[^self.oSql.hash{\n" +
						"\t\tSELECT\n" +
						"\t\t\tw.id, w.web_name, w_t.name,\n" +
						"\t\t\tw.is_store, w_t.store_price_rur, w_t.store_is_available\n" +
						"\t\tFROM\n" +
						"\t\t\titems AS w,\n" +
						"\t\t\titem_text AS w_t\n" +
						"\t\tWHERE\n" +
						"\t\t\tw.id = $itemId\n" +
						"\t}]\n" +
						"\t$work[$work.[$itemId]]\n" +
						"\t$work.href[/items/$work.web_name/]\n" +
						"\t$self._storage.work[$work]\n" +
						"}\n" +
						"$result[$self._storage.work]\n";
		VirtualFile file = createParser3FileInDir("www/features/DemoPage.p", content);
		int clickOffset = content.indexOf("$self.work.is_store") + "$self.work.".length() + 1;
		int sqlKeyOffset = content.indexOf("is_store, w_t.store_price_rur");
		assertTrue("SQL-key is_store должен быть в fixture", sqlKeyOffset >= 0);

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, clickOffset);
		P3ResolverContext resolverContext = new P3ResolverContext(
				getProject(),
				file,
				clickOffset,
				scopeContext.getVariableSearchFiles(),
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ
		);

		P3ResolveResult result;
		result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"self.work.is_store",
				resolverContext
		);

		assertNotNull("Resolver должен вернуть self.work.is_store", result);
		assertFalse("Resolver должен вернуть segment is_store", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Resolver segment должен быть is_store", "is_store", segment.lookupName);
		assertEquals("Resolver segment должен вести к SQL-key", sqlKeyOffset, segment.navigationOffset);
		assertFalse("Navigation context не должен запрашивать completion items",
				resolverContext.completionItemsRequired);
		assertTrue("Navigation по уже найденному real hash-key не должна строить completion items родителя: "
						+ result.completionItems,
				result.completionItems.isEmpty());
	}

	public void testVisibleFilesCacheSurvivesPlainTypingWithoutUseChanges() {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("lib/common.p",
				"@helper[]\n" +
						"$helperValue[test_helper]\n");
		VirtualFile page = createParser3FileInDir("pages/plain_typing_page.p",
				"@main[]\n" +
						"^use[../lib/common.p]\n" +
						"$news_uri[^request:uri.split[?;lh]]\n" +
						"$news_uri[^news_uri.0.trim[both;/]]\n" +
						"$start_uri[^news_uri.split[/;lh]]\n" +
						"$start_uri[$start_uri.0]\n" +
						"$sta<caret>");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		P3VisibilityService visibilityService = P3VisibilityService.getInstance(getProject());
		List<VirtualFile> before = visibilityService.getVisibleFiles(page);

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page,
						"@main[]\n" +
								"^use[../lib/common.p]\n" +
								"$news_uri[^request:uri.split[?;lh]]\n" +
								"$news_uri[^news_uri.0.trim[both;/]]\n" +
								"$start_uri[^news_uri.split[/;lh]]\n" +
								"$start_uri[$start_uri.0]\n" +
								"$star<caret>");
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> after = visibilityService.getVisibleFiles(page);
		assertSame("Обычный набор переменной не должен сбрасывать кеш видимых файлов, если use-граф не менялся",
				before, after);
		assertTrue("Видимость должна сохранить подключённый файл: " + after,
				after.stream().anyMatch(file -> "common.p".equals(file.getName())));
	}

	public void testPerformanceArchitectureKeepsCancellationAndDumbModeContracts() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);
		String methodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3MethodCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableMethodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableMethodCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String classIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3ClassIndex.java"),
				StandardCharsets.UTF_8);
		String indexMaintenance = Files.readString(
				sourceRoot.resolve("index").resolve("P3IndexMaintenance.java"),
				StandardCharsets.UTF_8);
		String normalizedIndexMaintenance = indexMaintenance.replace("\r\n", "\n");

		assertTrue("Resolver должен иметь cancellation checkpoint в обходах видимых файлов",
				variableIndex.contains("ProgressManager.checkCanceled()"));
		assertTrue("Method completion должен проверять cancellation в тяжёлых обходах",
				methodCompletion.contains("ProgressManager.checkCanceled()"));
		assertTrue("Object method completion должен проверять cancellation в тяжёлых обходах",
				variableMethodCompletion.contains("ProgressManager.checkCanceled()"));
		assertTrue("Class index должен иметь dumb-mode guard перед обращением к индексам",
				classIndex.contains("DumbService.getInstance(project)")
						&& classIndex.contains(".isDumb()"));
		assertTrue("Index maintenance должен иметь dumb-mode guard",
				indexMaintenance.contains("DumbService.getInstance(project).isDumb()"));
		assertTrue("ensureParser3IndexesUpToDate в dumb mode должен возвращаться без тяжёлой работы",
				normalizedIndexMaintenance.contains("public static void ensureParser3IndexesUpToDate(@NotNull Project project)")
						&& normalizedIndexMaintenance.contains("if (DumbService.getInstance(project).isDumb()) {\n\t\t\treturn;"));
		assertTrue("getIndexedParser3Files в dumb mode должен использовать файловый fallback вместо FileBasedIndex",
				indexMaintenance.contains("return new ArrayList<>(result);"));
	}

	public void testMethodCallIndexUsesSingleScopedQueryForVisibleFiles() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String methodCallIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3MethodCallIndex.java"),
				StandardCharsets.UTF_8);

		int methodStart = methodCallIndex.indexOf("public @NotNull List<MethodCallResult> findInFiles");
		assertTrue("P3MethodCallIndex.findInFiles должен существовать", methodStart >= 0);
		int nextMethodStart = methodCallIndex.indexOf("\n\t/**", methodStart + 1);
		assertTrue("Тело P3MethodCallIndex.findInFiles должно быть ограничено следующим методом", nextMethodStart > methodStart);
		String methodBody = methodCallIndex.substring(methodStart, nextMethodStart);

		assertTrue("findInFiles должен делать один scoped FileBasedIndex.processValues по набору видимых файлов",
				methodBody.contains("index.processValues(")
						&& methodBody.contains("GlobalSearchScope.filesScope(project, files)"));
		assertFalse("findInFiles не должен делать отдельный индекс-запрос на каждый visible file",
				methodBody.contains("GlobalSearchScope.fileScope(project, file)"));
		assertTrue("После scoped index query нужно восстановить порядок visibleFiles для стабильной семантики merge-а",
				methodBody.contains("fileOrder")
						&& methodBody.contains("results.sort("));
	}

	/* Временно отключено: проверяет старое размещение вызовов внутри P3MethodFileIndex, см. ledger performance-плана.
	public void testMethodFileIndexerReusesParsedOperationsForNestedMethodResults() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String methodFileIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3MethodFileIndex.java"),
				StandardCharsets.UTF_8);
		String methodResultResolver = Files.readString(
				sourceRoot.resolve("index").resolve("P3MethodResultResolver.java"),
				StandardCharsets.UTF_8);

		int nestedCallStart = methodFileIndex.indexOf("P3MethodResultResolver.resolveSameFileNestedHashEntryMethodResults(");
		assertTrue("P3MethodFileIndex должен дообогащать вложенные method-result entries", nestedCallStart >= 0);
		int nestedCallEnd = methodFileIndex.indexOf(");", nestedCallStart);
		assertTrue("Вызов resolveSameFileNestedHashEntryMethodResults должен быть завершён", nestedCallEnd > nestedCallStart);
		String nestedCall = methodFileIndex.substring(nestedCallStart, nestedCallEnd);

		assertTrue("P3MethodFileIndex не должен заново парсить operations на каждый метод при nested method-result enrichment",
				nestedCall.contains("operationsSupplier.get()"));
		assertTrue("P3MethodResultResolver должен иметь overload с готовым списком operations для indexer fast path",
				methodResultResolver.contains("@NotNull java.util.List<P3ParserOperation> operations,")
						&& methodResultResolver.contains("methodOperations(operations, ownerBoundary)"));
	}
	*/

	/*
	public void testRootVariableCompletionReusesResolverContextForAllCandidates() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String resolverContext = Files.readString(
				sourceRoot.resolve("index").resolve("P3ResolverContext.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);
		String variableMethodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableMethodCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String scopeContext = Files.readString(
				sourceRoot.resolve("visibility").resolve("P3ScopeContext.java"),
				StandardCharsets.UTF_8);

		int contextStart = variableCompletion.indexOf("P3ResolverContext rootCompletionContext");
		int loopStart = variableCompletion.indexOf("for (Map.Entry<String, P3VariableIndex.VisibleVariable> entry : filtered.entrySet())");
		assertTrue("Root completion должен создавать общий P3ResolverContext до обхода candidates", contextStart >= 0);
		assertTrue("Root completion должен иметь общий цикл candidates", loopStart >= 0);
		assertTrue("Root completion должен создавать context один раз перед циклом candidates", contextStart < loopStart);
		assertTrue("Root completion должен передавать общий context в resolver-backed analyzeVariableCompletion",
				variableCompletion.contains("varTypeIndex.analyzeVariableCompletion(v, rootCompletionContext)"));
		int rootBlockStart = variableCompletion.indexOf("CompletionResultSet varResult = result.withPrefixMatcher(varCtx.typedPrefix);");
		assertTrue("Root completion block должен существовать", rootBlockStart >= 0);
		int rootCacheStart = variableCompletion.indexOf("varTypeIndex.withSharedResolveCache(() -> {", rootBlockStart);
		int scopeStart = variableCompletion.indexOf("P3ScopeContext scopeContext = new P3ScopeContext(project, virtualFile, cursorOffset)", rootBlockStart);
		int visibleStart = variableCompletion.indexOf("varTypeIndex.getVisibleVariablesForRootCompletion(new P3VariableScopeContext(scopeContext))", rootBlockStart);
		int scopeCacheStart = variableCompletion.indexOf("varTypeIndex.cacheScopeContextForRequest(scopeContext)", rootBlockStart);
		assertTrue("Root completion должен включать request-cache до построения P3ScopeContext", rootCacheStart >= 0 && scopeStart > rootCacheStart);
		int noMatchSkipStart = variableCompletion.indexOf(
				"shouldSkipRootVariableCompletionByGlobalPrefix(project, virtualFile, originalEditorText, cursorOffset, varCtx)",
				rootBlockStart);
		assertTrue("No-match prefix check должен идти до построения P3ScopeContext",
				noMatchSkipStart > rootCacheStart && noMatchSkipStart < scopeStart);
		assertTrue("No-match prefix check должен логировать быстрый выход, пока включены perf-логи",
				variableCompletion.contains("rootPrefixNoGlobalCandidateCheck")
						&& variableCompletion.contains("rootPrefixNoGlobalCandidate"));
		assertTrue("Root completion должен класть P3ScopeContext в request-cache до getVisibleVariables", scopeCacheStart > scopeStart && scopeCacheStart < visibleStart);
		assertTrue("P3ResolverContext должен иметь общий negative-cache для unresolved chains",
				resolverContext.contains("final @NotNull Set<String> unresolvedCache"));
		assertTrue("P3ResolverContext должен принимать уже выбранные root variables из completion",
				resolverContext.contains("final @NotNull Map<String, P3VariableIndex.VisibleVariable> knownRootVariables"));
		assertTrue("P3ResolverContext должен иметь явный opt-in для root shape fast-path",
				resolverContext.contains("public final boolean rootCompletionShapeFastPath")
						&& resolverContext.contains("withRootCompletionShapeFastPath(boolean enabled)")
						&& resolverContext.contains("rootCompletionShapeFastPath:"));
		assertTrue("Root completion должен регистрировать candidate в resolver context до resolveChainResult",
				variableIndex.contains("context.rememberKnownRootVariable(variable);"));
		assertTrue("getVisibleVariables должен иметь request-cache для повторных resolver проходов внутри одного popup",
				variableIndex.contains("final @NotNull Map<VisibleVariablesRequestKey, List<VisibleVariable>> visibleVariables")
						&& variableIndex.contains("[P3VarIndex.CACHE] visibleVariables request HIT"));
		assertTrue("getVisibleVariables должен иметь быстрый request-cache без пересчёта дорогих scope hash",
				variableIndex.contains("final @NotNull Map<VisibleVariablesFastRequestKey, List<VisibleVariable>> visibleVariablesFast")
						&& variableIndex.contains("[P3VarIndex.CACHE] visibleVariables request FAST HIT"));
		assertTrue("Точечный index query должен пропускаться, когда visible snapshot уже доказал отсутствие внешнего кандидата",
				variableIndex.contains("hasExternalCandidateInCachedVisibleVariables(")
						&& variableIndex.contains("findVariableByIndexQuery skipped by visible snapshot"));
		int indexQueryStart = variableIndex.indexOf("private @Nullable VisibleVariable findVariableByIndexQuery(");
		assertTrue("findVariableByIndexQuery должен существовать", indexQueryStart >= 0);
		int indexQueryEnd = variableIndex.indexOf("private boolean hasExternalCandidateInCachedVisibleVariables(", indexQueryStart);
		assertTrue("После findVariableByIndexQuery должен идти visible snapshot helper", indexQueryEnd > indexQueryStart);
		String indexQueryBody = variableIndex.substring(indexQueryStart, indexQueryEnd);
		assertTrue("Negative index lookup должен отсекаться до построения дорогого external cache key",
				indexQueryBody.indexOf("hasExternalCandidateInCachedVisibleVariables(pureName, scopeContext, currentFile)")
						< indexQueryBody.indexOf("buildExternalVariableQueryKey("));
		assertTrue("Current-file parse cache должен зависеть от текста, а не от transient Document modification stamp",
				variableIndex.contains("hashTextForCurrentFileParseCache(ctx.text)")
						&& variableIndex.contains("private static long hashTextForCurrentFileParseCache(@NotNull String text)"));
		assertTrue("P3ScopeContext должен иметь request-cache для повторных resolver проходов внутри одного popup",
				variableIndex.contains("final @NotNull Map<ScopeFilesKey, P3ScopeContext> scopeContexts")
						&& variableIndex.contains("private @NotNull P3ScopeContext getScopeContextForRequest(")
						&& variableIndex.contains("[P3VarIndex.CACHE] scopeContext request HIT"));
		assertFalse("Resolver не должен строить P3ScopeContext напрямую в горячих context.currentFile/context.offset ветках",
				variableIndex.contains("new P3ScopeContext(project, context.currentFile, context.offset)"));
		int scopeFilesStart = variableIndex.indexOf("private @NotNull CachedScopeFiles getScopeFiles(");
		assertTrue("getScopeFiles должен существовать", scopeFilesStart >= 0);
		int scopeFilesEnd = variableIndex.indexOf("private @NotNull P3ScopeContext getScopeContextForRequest(", scopeFilesStart);
		assertTrue("После getScopeFiles должен идти request-cache helper P3ScopeContext", scopeFilesEnd > scopeFilesStart);
		String scopeFilesBody = variableIndex.substring(scopeFilesStart, scopeFilesEnd);
		assertTrue("getScopeFiles должен получать P3ScopeContext через request-cache",
				scopeFilesBody.contains("P3ScopeContext scopeContext = getScopeContextForRequest(currentFile, cursorOffset);"));
		assertTrue("resolveChainResultCached должен читать negative-cache до тяжёлого resolver-а",
				variableIndex.contains("if (context.unresolvedCache.contains(cacheKey))"));
		assertTrue("resolveChainResultCached должен кешировать null результат в общем context",
				variableIndex.contains("context.unresolvedCache.add(cacheKey)"));
		int occurrenceStart = variableIndex.indexOf("private @Nullable P3ResolveResult resolveOccurrenceChainResult(");
		assertTrue("resolveOccurrenceChainResult должен существовать", occurrenceStart >= 0);
		int occurrenceEnd = variableIndex.indexOf("private @Nullable Map<String, P3HashEntry> resolveCurrentFileIteratorValueHashKeys(", occurrenceStart);
		assertTrue("После resolveOccurrenceChainResult должен идти iterator helper", occurrenceEnd > occurrenceStart);
		String occurrenceBody = variableIndex.substring(occurrenceStart, occurrenceEnd);
		assertTrue("Root completion должен иметь быстрый resolver result для уже выбранного VisibleVariable",
				occurrenceBody.contains("resolveKnownRootInfo(expression.root, context)"));
		assertTrue("Single-root completion должен уметь вернуть shape-backed result до occurrence/value graph",
				occurrenceBody.contains("shouldUseRootCompletionShapeResult(expression, context, rootInfo)")
						&& occurrenceBody.contains("rootCompletionShapeFastResult"));
		assertTrue("Root-shape fast-path должен принимать уже посчитанный getter method-result без повторного source-resolve",
				variableIndex.contains("rootCompletionShapeFastPath && hasConcreteRootCompletionShape(resolved)")
						&& variableIndex.contains("getterRootShapeFastResult"));
		assertTrue("Root completion должен возвращать P3ResolveResult до тяжёлого occurrence/value graph",
				occurrenceBody.indexOf("buildKnownRootResolveResult(chain, rootInfo)")
						< occurrenceBody.indexOf("findOccurrenceForVariable(context, rootInfo.variable)"));
		assertTrue("Root completion fast path не должен строить value graph для каждого candidate",
				occurrenceBody.indexOf("buildKnownRootResolveResult(chain, rootInfo)")
						< occurrenceBody.indexOf("resolveRootValueForOccurrence(rootInfo.variable, context)"));
		int classElementsStart = variableIndex.indexOf("private @NotNull List<P3ResolvedElement> buildClassCompletionElements(");
		assertTrue("buildClassCompletionElements должен существовать", classElementsStart >= 0);
		int classElementsEnd = variableIndex.indexOf("private @Nullable String resolveBuiltinStaticPropertyType(", classElementsStart);
		assertTrue("После buildClassCompletionElements должен идти resolveBuiltinStaticPropertyType", classElementsEnd > classElementsStart);
		String classElementsBody = variableIndex.substring(classElementsStart, classElementsEnd);
		int builtinFastPath = classElementsBody.indexOf("Parser3BuiltinMethods.isBuiltinClass(className) && methodCallType == null");
		int classSearchFilesStart = classElementsBody.indexOf("List<VirtualFile> classSearchFiles = explicitClassFiles != null");
		assertTrue("Resolver не должен расширять class-search через autouse для обычных builtin hash/table completion",
				builtinFastPath >= 0 && builtinFastPath < classSearchFilesStart);
		int dotFastPathStart = variableMethodCompletion.indexOf("resolveBuiltinVariableDotFastPath(");
		assertTrue("Dot-completion должен иметь общий resolver fast-path для builtin receiver",
				dotFastPathStart >= 0);
		int dotScopeStart = variableMethodCompletion.indexOf("scopeContext = varIndex.getScopeContextForCompletion(currentFile, resolveOffset);");
		assertTrue("Dot-completion должен пробовать builtin resolver fast-path до построения полного P3ScopeContext",
				dotFastPathStart >= 0 && dotFastPathStart < dotScopeStart);
		assertTrue("Dot-completion fast-path должен принимать только builtin result из общего resolveChainResult",
				variableMethodCompletion.contains("canUseBuiltinVariableDotFastPath(result)")
						&& variableMethodCompletion.contains("Parser3BuiltinMethods.isBuiltinClass(className)")
						&& variableMethodCompletion.contains("varIndex.resolveChainResult(")
						&& variableMethodCompletion.contains(".withRootCompletionShapeFastPath(true)")
						&& variableMethodCompletion.contains("hasSyntheticReadChainCompletionSource(result)")
						&& variableMethodCompletion.contains("completeVariableDot builtinFastPath hit"));
		int fastPathMethodStart = variableMethodCompletion.indexOf("private static @Nullable P3ResolveResult resolveBuiltinVariableDotFastPath(");
		assertTrue("resolveBuiltinVariableDotFastPath должен существовать", fastPathMethodStart >= 0);
		int fastPathMethodEnd = variableMethodCompletion.indexOf("private static boolean canUseBuiltinVariableDotFastPath(", fastPathMethodStart);
		assertTrue("После resolveBuiltinVariableDotFastPath должен идти canUseBuiltinVariableDotFastPath", fastPathMethodEnd > fastPathMethodStart);
		String fastPathMethodBody = variableMethodCompletion.substring(fastPathMethodStart, fastPathMethodEnd);
		int shapeProbeGuard = fastPathMethodBody.indexOf("canTryBuiltinVariableDotFastPath(shapeResult)");
		int heavyCompletionResolve = fastPathMethodBody.indexOf("withCompletionItemsRequired(true)");
		assertTrue("Dot fast-path должен сначала дешево проверить shape и не строить user-class completion items",
				shapeProbeGuard >= 0 && heavyCompletionResolve > shapeProbeGuard);
		int autouseRetryStart = variableIndex.indexOf("private @Nullable P3ResolveResult resolveAutouseClassAwareChainResult(");
		assertTrue("resolveAutouseClassAwareChainResult должен существовать", autouseRetryStart >= 0);
		int autouseRetryEnd = variableIndex.indexOf("private static boolean isBetterResolveResult(", autouseRetryStart);
		assertTrue("После resolveAutouseClassAwareChainResult должен идти isBetterResolveResult", autouseRetryEnd > autouseRetryStart);
		String autouseRetryBody = variableIndex.substring(autouseRetryStart, autouseRetryEnd);
		assertTrue("Autouse class-aware retry не должен резолвить root для уже найденного builtin hash/table результата",
				autouseRetryBody.contains("Parser3BuiltinMethods.isBuiltinClass(directResult.currentShape.className)")
						&& autouseRetryBody.indexOf("Parser3BuiltinMethods.isBuiltinClass(directResult.currentShape.className)")
						< autouseRetryBody.indexOf("P3VariableAccessExpression expression = P3VariableAccessExpression.parse(chain)"));
		assertTrue("P3ScopeContext должен кешировать getClassSearchFilesForClass по className внутри request",
				scopeContext.contains("classSearchFilesForClass")
						&& scopeContext.contains("[P3ScopeContext.PERF] getClassSearchFilesForClass cacheHit"));
	}
	*/

	public void testRootVariableCompletionUsesFastVisibleVariablesWithoutParameterCallsiteShape() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		int rootBlockStart = variableCompletion.indexOf("CompletionResultSet varResult = result.withPrefixMatcher(varCtx.typedPrefix);");
		assertTrue("Root completion block должен существовать", rootBlockStart >= 0);
		int visibleStart = variableCompletion.indexOf("varTypeIndex.getVisibleVariablesForRootCompletion(new P3VariableScopeContext(scopeContext))", rootBlockStart);
		assertTrue("Root completion должен использовать быстрый getVisibleVariables без call-site shape параметров", visibleStart > rootBlockStart);

		assertTrue("P3VariableIndex должен иметь быстрый root-visible метод",
				variableIndex.contains("public @NotNull List<VisibleVariable> getVisibleVariablesForRootCompletion("));
		assertTrue("Общий getVisibleVariables должен уметь отключать call-site shape параметров",
				variableIndex.contains("inferMethodParamCallSiteShape"));
		assertTrue("Request-cache visible variables должен учитывать режим call-site shape",
				variableIndex.contains("final boolean inferMethodParamCallSiteShape"));
	}

	public void testMethodParameterCallsiteShapeEnrichmentStaysTargetedAndLazy() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3VariableIndex.java");
		String variableIndex = Files.readString(source, StandardCharsets.UTF_8);
		int helperStart = variableIndex.indexOf("private @NotNull VisibleVariable enrichMethodParamCallSiteShape(");
		assertTrue("Targeted helper формы параметра должен существовать", helperStart >= 0);
		int helperEnd = variableIndex.indexOf(
				"private static @NotNull VisibleVariable mergeMethodParamWithSyntheticReadChain(", helperStart);
		assertTrue("После targeted helper должен идти merge параметра", helperEnd > helperStart);
		String helperBody = variableIndex.substring(helperStart, helperEnd);
		int concreteGuard = helperBody.indexOf("hasConcreteMethodParamShape(parameter)");
		int externalGuard = helperBody.indexOf("hasExternalSearchFile(visibleFiles, currentFile)");
		int callSiteResolve = helperBody.indexOf("inferMethodParamCallSiteShape(");

		assertTrue("Известная локальная форма должна отсекать внешний call-site resolve",
				concreteGuard >= 0 && concreteGuard < callSiteResolve);
		assertTrue("Без внешних файлов call-site resolve запускаться не должен",
				externalGuard >= 0 && externalGuard < callSiteResolve);
		assertFalse("Targeted helper не должен собирать полный snapshot видимых переменных",
				helperBody.contains("getVisibleVariables("));
		assertFalse("Targeted helper не должен запускать общий поиск переменной",
				helperBody.contains("findVariable("));
		assertTrue("Shape параметра должен запрашиваться только для цепочки или popup с элементами",
				variableIndex.contains("context.finalReadSegmentShapeRequired\n"
						+ "\t\t\t\t\t\t\t|| expression.isNested()\n"
						+ "\t\t\t\t\t\t\t|| (context.mode == P3ResolverContext.Mode.COMPLETION\n"
						+ "\t\t\t\t\t\t\t&& context.completionItemsRequired)"));
	}

	public void testMethodParameterRootShapeEnrichmentRequiresExactTypedPrefix() throws Exception {
		Path sourceRoot = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3");
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		assertTrue("Root completion должен передавать общий typed prefix resolver-у",
				variableCompletion.contains(".withCompletionPrefix(varCtx.typedPrefix)"));
		int knownRootStart = variableIndex.indexOf("private @Nullable VariableCompletionInfo resolveKnownRootInfo(");
		assertTrue("resolveKnownRootInfo должен существовать", knownRootStart >= 0);
		int knownRootEnd = variableIndex.indexOf("private @Nullable VariableCompletionInfo resolveKnownRootHashPathInfo(", knownRootStart);
		assertTrue("После resolveKnownRootInfo должен идти hash-path resolver", knownRootEnd > knownRootStart);
		String knownRootBody = variableIndex.substring(knownRootStart, knownRootEnd);
		int parameterGuard = knownRootBody.indexOf("knownVariable.isMethodParam");
		int exactPrefixGuard = knownRootBody.indexOf("root.equals(context.completionPrefix)");
		int callSiteShapeResolve = knownRootBody.indexOf("enrichMethodParamCallSiteShape(");

		assertTrue("Call-site shape должен вычисляться только для параметра метода",
				parameterGuard >= 0 && parameterGuard < callSiteShapeResolve);
		assertTrue("Root popup должен вычислять shape только после полного совпадения имени",
				exactPrefixGuard >= 0 && exactPrefixGuard < callSiteShapeResolve);
		assertTrue("Popup с вложенными элементами должен использовать отдельный bounded путь",
				knownRootBody.indexOf("!context.completionItemsRequired") < callSiteShapeResolve);
		assertFalse("Exact-prefix ветка не должна собирать все видимые переменные",
				knownRootBody.contains("getVisibleVariables("));

		int sourceShapeStart = variableIndex.indexOf(
				"private @Nullable P3ResolveResult resolveSourceChainResultForHashKeys(");
		int sourceShapeEnd = variableIndex.indexOf(
				"private static @NotNull String extractRootVarKey(", sourceShapeStart);
		assertTrue("Shape-only source resolver должен существовать", sourceShapeEnd > sourceShapeStart);
		String sourceShapeBody = variableIndex.substring(sourceShapeStart, sourceShapeEnd);
		assertTrue("Разворачивание source chain должно явно требовать финальную форму",
				sourceShapeBody.contains(".withFinalReadSegmentShapeRequired(true)"));
	}

	public void testMethodReceiverCompletionSkipsVariableScanWhenPrefixHasNoRootCandidate() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String methodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3MethodCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);

		int methodStart = methodCompletion.indexOf("private void addVariablesWithTypes(");
		assertTrue("addVariablesWithTypes должен существовать", methodStart >= 0);
		int methodEnd = methodCompletion.indexOf("private static boolean matchesMethodReceiverPrefix(", methodStart);
		assertTrue("После addVariablesWithTypes должен идти matchesMethodReceiverPrefix", methodEnd > methodStart);
		String methodBody = methodCompletion.substring(methodStart, methodEnd);
		int fastVisibleStart = methodBody.indexOf("variableTypeIndex.getVisibleVariablesForRootCompletion(new P3VariableScopeContext(scopeContext))");
		int visiblePrefixStart = methodBody.indexOf("hasVisibleVariableCandidateForMethodReceiverPrefix(");
		int visibleStart = methodCompletion.indexOf("variableTypeIndex.getVisibleVariables(visibleFiles, virtualFile, cursorOffset)", methodStart);
		assertTrue("Receiver completion должен сначала брать быстрый visible snapshot без method call-site inference",
				fastVisibleStart >= 0);
		assertTrue("Receiver completion должен проверять реальные видимые имена по prefix до полного getVisibleVariables",
				visiblePrefixStart > fastVisibleStart && methodStart + visiblePrefixStart < visibleStart);
		assertFalse("Receiver completion не должен опираться на глобальный index prefix skip: он даёт ложные совпадения из невидимых файлов",
				methodBody.contains("shouldSkipRootVariableCompletionByGlobalPrefix("));

		assertTrue("Prefix skip helper должен быть переиспользуемым между $ и ^ completion",
				variableCompletion.contains("static boolean shouldSkipRootVariableCompletionByGlobalPrefix("));
		assertTrue("Prefix skip helper должен учитывать параметры текущего метода",
				variableCompletion.contains("hasCurrentMethodParamPrefix("));
		assertTrue("Prefix skip helper не должен отрезать встроенные scope/builtin receivers",
				variableCompletion.contains("hasBuiltinRootPrefix("));
	}

	public void testClassNameCompletionChecksPrefixBeforeBuildingScopeContext() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String classCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3ClassCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String methodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3MethodCompletionContributor.java"),
				StandardCharsets.UTF_8);

		int addClassNamesStart = classCompletion.indexOf("private void addClassNames(");
		assertTrue("addClassNames должен существовать", addClassNamesStart >= 0);
		int addClassNamesEnd = classCompletion.indexOf("/**\n\t * Добавляет только имена классов из индекса", addClassNamesStart);
		assertTrue("После addClassNames должен идти addAllClassNamesOnly", addClassNamesEnd > addClassNamesStart);
		String addClassNamesBody = classCompletion.substring(addClassNamesStart, addClassNamesEnd);

		int typedTextStart = addClassNamesBody.indexOf("String typedText =");
		int prefixGuardStart = addClassNamesBody.indexOf("hasAnyClassNamePrefix(project, typedText)");
		int scopeStart = addClassNamesBody.indexOf("P3ScopeContext scopeContext");
		assertTrue("Class completion должен сначала извлечь typedText",
				typedTextStart >= 0);
		assertTrue("Class completion должен проверять наличие class-prefix до P3ScopeContext",
				prefixGuardStart > typedTextStart && prefixGuardStart < scopeStart);
		assertTrue("Class completion prefix guard должен переиспользовать общий class index и существующий matcher",
				classCompletion.contains("private boolean hasAnyClassNamePrefix(")
						&& classCompletion.contains("P3ClassIndex.getInstance(project).getAllClassNames()")
						&& classCompletion.contains("shouldAddClassNameForPrefix(className, typedText)"));

		int methodStart = methodCompletion.indexOf("private void addUserDefinedMethods(");
		assertTrue("addUserDefinedMethods должен существовать", methodStart >= 0);
		int methodScopeStart = methodCompletion.indexOf("P3ScopeContext scopeContext", methodStart);
		assertTrue("Method completion должен строить scopeContext", methodScopeStart > methodStart);
		String methodScopeSnippet = methodCompletion.substring(methodScopeStart, Math.min(methodCompletion.length(), methodScopeStart + 260));
		assertTrue("Method completion должен брать P3ScopeContext через общий completion-cache",
				methodScopeSnippet.contains("getScopeContextForCompletion(virtualFile, cursorOffset)"));
		assertFalse("Method completion не должен строить новый P3ScopeContext в горячем пути",
				methodScopeSnippet.contains("new P3ScopeContext(file.getProject(), virtualFile, cursorOffset)"));
	}

	public void testCompletionDiagnosticLogsAreDisabledByDefault() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String completionPerfLog = Files.readString(
				sourceRoot.resolve("completion").resolve("P3CompletionPerfLog.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		assertTrue("Completion trace/slow-log не должен писать в System.out по умолчанию",
				completionPerfLog.contains("private static final boolean ENABLED = false;")
						&& completionPerfLog.contains("private static final boolean TRACE_ENABLED = false;"));
		assertTrue("Variable index slow-log не должен писать в System.out по умолчанию",
				variableIndex.contains("private static final boolean DEBUG_SLOW = false;"));
	}

	public void testRootVariableCompletionUsesLazyInfoBeforeDeepAnalyzeOnlyForAutoPopup() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		int rootBlockStart = variableCompletion.indexOf("CompletionResultSet varResult = result.withPrefixMatcher(varCtx.typedPrefix);");
		assertTrue("Root completion block должен существовать", rootBlockStart >= 0);
		int loopStart = variableCompletion.indexOf("for (Map.Entry<String, P3VariableIndex.VisibleVariable> entry : filtered.entrySet())", rootBlockStart);
		assertTrue("Root completion должен иметь общий цикл candidates", loopStart > rootBlockStart);
		int lazyFlagStart = variableCompletion.indexOf("boolean useLazyRootInfo = shouldUseLazyRootVariableCompletionInfo(parameters, varCtx);", rootBlockStart);
		int completionInfoStart = variableCompletion.indexOf("P3VariableIndex.VariableCompletionInfo completionInfo =", loopStart);
		int fastInfoStart = variableCompletion.indexOf("varTypeIndex.fastRootCompletionInfoForKnownVariable(v)", completionInfoStart);
		int deepAnalyzeStart = variableCompletion.indexOf("varTypeIndex.analyzeVariableCompletion(v, rootCompletionContext)", completionInfoStart);
		assertTrue("Root completion должен вычислять lazy-флаг до обхода candidates",
				lazyFlagStart > rootBlockStart && lazyFlagStart < loopStart);
		assertTrue("Auto-popup root completion должен иметь дешёвый VariableCompletionInfo путь до deep analyze",
				fastInfoStart > completionInfoStart && fastInfoStart < deepAnalyzeStart);
		assertTrue("Lazy root completion должен включаться явным helper-ом по параметрам completion",
				variableCompletion.contains("private static boolean shouldUseLazyRootVariableCompletionInfo(")
						&& variableCompletion.contains("parameters.isAutoPopup()"));
		int helperStart = variableCompletion.indexOf("private static boolean shouldUseLazyRootVariableCompletionInfo(");
		assertTrue("Lazy root completion helper должен существовать", helperStart >= 0);
		int helperEnd = variableCompletion.indexOf("private static boolean isRootVariableContext(", helperStart);
		assertTrue("После lazy root helper должен идти isRootVariableContext", helperEnd > helperStart);
		String helperBody = variableCompletion.substring(helperStart, helperEnd);
		assertFalse("Ручной Ctrl+Space с уже набранным prefix не должен идти по lazy root path: он теряет точку для method-result/hash/table переменных",
				helperBody.contains("!varCtx.typedPrefix.isEmpty()"));
		assertTrue("P3VariableIndex должен отдавать fastRootCompletionInfo как общий публичный adapter, а не дублировать shape в contributor",
				variableIndex.contains("public @NotNull VariableCompletionInfo fastRootCompletionInfoForKnownVariable(")
						&& variableIndex.contains("return fastRootCompletionInfoFromKnownVariable(variable);"));
	}

	public void testDollarClassPropertyCompletionDoesNotDeepResolveLargeClassWithoutPrefix() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableMethodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableMethodCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String resolverContext = Files.readString(
				sourceRoot.resolve("index").resolve("P3ResolverContext.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		assertTrue("$var. должен передавать набранный prefix в общий resolver context",
				resolverContext.contains("completionPrefix")
						&& resolverContext.contains("withCompletionPrefix(")
						&& variableMethodCompletion.contains(".withCompletionPrefix(typedPrefix)"));
		assertTrue("Bulk class variables должны фильтроваться по completionPrefix до expensive shape resolve",
				variableIndex.contains("matchesCompletionPrefix(cleanName, completionPrefix)")
						&& variableIndex.indexOf("matchesCompletionPrefix(cleanName, completionPrefix)")
						< variableIndex.indexOf("shouldResolveClassVariableShapeForCompletion(raw)"));
		assertTrue("Пустой prefix в большом классе не должен deep-resolve все свойства для $Class.",
				variableIndex.contains("MAX_BULK_STRUCTURED_CLASS_VARIABLE_RESOLVE")
						&& variableIndex.contains("countClassVariableCompletionCandidates(")
						&& variableIndex.contains("allowStructuredShapes = structuredShapeCandidateCount <= MAX_BULK_STRUCTURED_CLASS_VARIABLE_RESOLVE"));
	}

	public void testHashKeyCompletionDoesNotEagerResolveEveryChildCandidate() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		int enrichStart = variableIndex.indexOf("private @NotNull P3HashEntry enrichHashEntryFromResolvedChildResult(");
		assertTrue("Resolver должен иметь единый helper обогащения hash-key completion items", enrichStart >= 0);
		int enrichEnd = variableIndex.indexOf("private static boolean needsResolvedChildCompletionShape(", enrichStart);
		assertTrue("После enrichHashEntryFromResolvedChildResult должен идти helper needsResolvedChildCompletionShape", enrichEnd > enrichStart);
		String enrichBody = variableIndex.substring(enrichStart, enrichEnd);

		assertTrue("Hash-key completion должен иметь общий defer для дорогих child-chain shapes",
				variableIndex.contains("private static boolean shouldDeferChildCompletionShapes(")
						&& variableIndex.contains("private static boolean shouldDeferChildCompletionShape("));
		assertTrue("Defer должен включаться для построения completion items в completion и navigation",
				variableIndex.contains("context.mode == P3ResolverContext.Mode.NAVIGATION && context.completionItemsRequired")
						&& variableIndex.contains("context.mode == P3ResolverContext.Mode.COMPLETION")
						&& variableIndex.contains("|| context.mode == P3ResolverContext.Mode.NAVIGATION")
						&& variableIndex.contains("&& context.completionItemsRequired")
						&& variableIndex.contains("if (expensiveChildShapes > 4)")
						&& variableIndex.contains("(!needsResolvedChildCompletionShape(entry) && entry.file == null && entry.offset < 0)")
						&& variableIndex.contains("&& !hasConcreteCompletionShape(entry)"));
		assertTrue("Hash-key completion должен возвращать уже найденный P3HashEntry до child resolve",
				enrichBody.indexOf("shouldDeferChildCompletionShape(entry, context)")
						< enrichBody.indexOf("resolveChainResult("));
		assertTrue("Hash-key completion должен логировать deferred child-chain, пока включены perf-логи",
				variableIndex.contains("[P3VarIndex.PERF] deferChildCompletionShape child="));
	}

	public void testSyntheticReadChainRootDotCompletionUsesRootShapeFastPath() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		int fastInfoStart = variableIndex.indexOf("private boolean shouldUseFastRootCompletionInfo(");
		assertTrue("shouldUseFastRootCompletionInfo должен существовать", fastInfoStart >= 0);
		int fastInfoEnd = variableIndex.indexOf("private static boolean canUseKnownRootCompletionShapeFastPath(", fastInfoStart);
		assertTrue("После shouldUseFastRootCompletionInfo должен идти canUseKnownRootCompletionShapeFastPath", fastInfoEnd > fastInfoStart);
		String fastInfoBody = variableIndex.substring(fastInfoStart, fastInfoEnd);

		assertTrue("Synthetic read-chain с уже известными hashKeys должен идти через root fast-path",
				fastInfoBody.contains("if (canUseKnownRootCompletionShapeFastPath(variable))")
						&& fastInfoBody.contains("VariableCompletionInfo fastInfo = fastRootCompletionInfoFromKnownVariable(variable)")
						&& fastInfoBody.contains("P3ResolvedShape fastShape = fastInfo.resolvedElement != null ? fastInfo.resolvedElement.shape : null")
						&& fastInfoBody.contains("fastInfo.appendDot || hasConcreteRootCompletionShape(fastShape)"));

		int rootShapeStart = variableIndex.indexOf("private boolean shouldUseRootCompletionShapeResult(");
		assertTrue("shouldUseRootCompletionShapeResult должен существовать", rootShapeStart >= 0);
		int rootShapeEnd = variableIndex.indexOf("private static boolean hasCompletionColumns(", rootShapeStart);
		assertTrue("После shouldUseRootCompletionShapeResult должен идти hasCompletionColumns", rootShapeEnd > rootShapeStart);
		String rootShapeBody = variableIndex.substring(rootShapeStart, rootShapeEnd);

		assertTrue("Root-shape fast-path не должен отбрасывать synthetic read-chain только из-за isAdditive",
				rootShapeBody.contains("rootInfo.variable.isAdditive && !isSyntheticReadChainOnly(rootInfo.variable)"));
		assertTrue("Synthetic read-chain root-shape fast-path должен возвращать готовую структуру до current-file guard",
				rootShapeBody.contains("if (isSyntheticReadChainOnly(rootInfo.variable)")
						&& rootShapeBody.indexOf("if (isSyntheticReadChainOnly(rootInfo.variable)")
						< rootShapeBody.indexOf("rootInfo.variable.file.equals(context.currentFile)"));
		assertTrue("Synthetic read-chain root-shape fast-path должен срабатывать до current-file guard",
				rootShapeBody.indexOf("rootInfo.variable.isAdditive && !isSyntheticReadChainOnly(rootInfo.variable)")
						< rootShapeBody.indexOf("rootInfo.variable.file.equals(context.currentFile)"));
	}

	public void testKnownRootShapeWithSourceVarKeyUsesRootShapeFastPath() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);

		int fastInfoStart = variableIndex.indexOf("private boolean shouldUseFastRootCompletionInfo(");
		assertTrue("shouldUseFastRootCompletionInfo должен существовать", fastInfoStart >= 0);
		int fastInfoEnd = variableIndex.indexOf("private static boolean canUseKnownRootCompletionShapeFastPath(", fastInfoStart);
		assertTrue("После shouldUseFastRootCompletionInfo должен идти canUseKnownRootCompletionShapeFastPath", fastInfoEnd > fastInfoStart);
		String fastInfoBody = variableIndex.substring(fastInfoStart, fastInfoEnd);

		assertTrue("Root completion с уже известной структурой не должен резолвить sourceVarKey до popup",
				fastInfoBody.contains("if (canUseKnownRootCompletionShapeFastPath(variable))")
						&& fastInfoBody.contains("VariableCompletionInfo fastInfo = fastRootCompletionInfoFromKnownVariable(variable)")
						&& fastInfoBody.contains("fastInfo.appendDot || hasConcreteRootCompletionShape(fastShape)"));
		assertFalse("Fast-path для готовой root-структуры не должен быть завязан только на synthetic read-chain",
				fastInfoBody.contains("if (isSyntheticReadChainOnly(variable))"));

		int helperStart = variableIndex.indexOf("private static boolean canUseKnownRootCompletionShapeFastPath(");
		assertTrue("canUseKnownRootCompletionShapeFastPath должен существовать", helperStart >= 0);
		int helperEnd = variableIndex.indexOf("private static boolean isSnapshotWildcardSource(", helperStart);
		assertTrue("После canUseKnownRootCompletionShapeFastPath должен идти isSnapshotWildcardSource", helperEnd > helperStart);
		String helperBody = variableIndex.substring(helperStart, helperEnd);
		assertTrue("Fast-path не должен обходить method-call type resolve",
				helperBody.contains("variable.needsTypeResolve()"));
		assertTrue("Fast-path не должен обходить hash/table operation sources и source-copy без dotpath",
				helperBody.contains("variable.sourceRef.isPlainChain()")
						&& helperBody.contains("!variable.sourceRef.isSnapshot()")
						&& helperBody.contains("variable.sourceRef.expressionOrLegacy().contains(\".\")")
						&& helperBody.contains("hasConcreteKnownRootHashKeys(variable)"));
		assertTrue("hashSourceVars не должен блокировать root fast-path, если готовые hashKeys уже есть",
				helperBody.contains("hasConcreteKnownRootHashKeys(variable)")
						&& helperBody.indexOf("hasConcreteKnownRootHashKeys(variable)")
						< helperBody.indexOf("variable.hashSourceVars != null"));
		assertTrue("Fast-path для root hashKeys не должен обходить delete/source/method/receiver payload entry",
				variableIndex.contains("P3VariableParser.isDeletedHashEntry(entry)")
						&& variableIndex.contains("entry.sourceVarKey != null")
						&& variableIndex.contains("entry.methodName != null")
						&& variableIndex.contains("entry.targetClassName != null")
						&& variableIndex.contains("entry.receiverVarKey != null"));

		int rootShapeStart = variableIndex.indexOf("private boolean shouldUseRootCompletionShapeResult(");
		assertTrue("shouldUseRootCompletionShapeResult должен существовать", rootShapeStart >= 0);
		int rootShapeEnd = variableIndex.indexOf("private static boolean hasCompletionColumns(", rootShapeStart);
		assertTrue("После shouldUseRootCompletionShapeResult должен идти hasCompletionColumns", rootShapeEnd > rootShapeStart);
		String rootShapeBody = variableIndex.substring(rootShapeStart, rootShapeEnd);
		assertTrue("Готовая root-структура должна давать completion items до current-file guard",
				rootShapeBody.contains("if (canUseKnownRootCompletionShapeFastPath(rootInfo.variable)")
						&& rootShapeBody.indexOf("if (canUseKnownRootCompletionShapeFastPath(rootInfo.variable)")
						< rootShapeBody.indexOf("rootInfo.variable.file.equals(context.currentFile)"));
	}

	public void testCaretMethodReceiverCompletionFiltersPrefixBeforeResolvingCandidateTypes() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String methodCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3MethodCompletionContributor.java"),
				StandardCharsets.UTF_8);

		int methodStart = methodCompletion.indexOf("private void addVariablesWithTypes(");
		assertTrue("addVariablesWithTypes должен существовать", methodStart >= 0);
		int methodEnd = methodCompletion.indexOf("private static boolean matchesMethodReceiverPrefix(", methodStart);
		assertTrue("После addVariablesWithTypes должен идти prefix helper", methodEnd > methodStart);
		String block = methodCompletion.substring(methodStart, methodEnd);

		int cacheStart = block.indexOf("variableTypeIndex.withSharedResolveCache(() -> {");
		int scopeCacheStart = block.indexOf("variableTypeIndex.cacheScopeContextForRequest(scopeContext)");
		int contextStart = block.indexOf("P3ResolverContext receiverCompletionContext");
		int prefixCheckStart = block.indexOf("if (!matchesMethodReceiverPrefix(result, varName))");
		int analyzeStart = block.indexOf("variableTypeIndex.analyzeVariableCompletion(v, receiverCompletionContext)");
		assertTrue("Receiver completion после ^ должен открывать общий request-cache", cacheStart >= 0);
		assertTrue("Receiver completion должен класть P3ScopeContext в request-cache", scopeCacheStart > cacheStart);
		assertTrue("Receiver completion должен создать общий P3ResolverContext до обхода candidates", contextStart > scopeCacheStart);
		assertTrue("Receiver completion должен фильтровать varName по prefix до дорогого analyzeVariableCompletion",
				prefixCheckStart > contextStart && prefixCheckStart < analyzeStart);
		assertFalse("Receiver completion не должен открывать отдельный request-cache на каждый candidate",
				block.contains("analyzeVariableCompletion(v, visibleFiles, virtualFile, cursorOffset)"));
	}

	public void testCalleeParameterContractCacheKeyDoesNotHashVisibleFileLists() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3VariableIndex.java");
		String variableIndex = Files.readString(source, StandardCharsets.UTF_8);
		int methodStart = variableIndex.indexOf(
				"private @Nullable Map<String, P3HashEntry> resolveCalleeParamReadContract(");
		assertTrue("resolveCalleeParamReadContract должен существовать", methodStart >= 0);
		int methodEnd = variableIndex.indexOf(
				"private boolean isCalleeParamReadContractCacheValid(", methodStart);
		assertTrue("После resolveCalleeParamReadContract должен идти cache validation helper", methodEnd > methodStart);
		String methodBody = variableIndex.substring(methodStart, methodEnd);

		assertFalse("Горячий cache lookup контракта не должен обходить списки scope-файлов",
				methodBody.contains("hashFilesForCrossRequestCacheCached("));
		assertTrue("Cache key должен инвалидироваться O(1) generation token видимости",
				methodBody.contains("getGenerationToken(declaration.getFile())"));
		assertTrue("Cache key должен использовать O(1) modification stamps индексов",
				methodBody.contains("getIndexModificationStamp("));
	}

	public void testCallerArgumentBindingAnalysisIsCachedWithinResolveRequest() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3VariableIndex.java");
		String variableIndex = Files.readString(source, StandardCharsets.UTF_8);

		assertTrue("Request-cache должен хранить результат поиска применимых caller bindings",
				variableIndex.contains("applicableCallerArgumentBindings = new HashMap<>()"));
		int methodStart = variableIndex.indexOf(
				"private @NotNull List<ApplicableMethodArgumentBinding> findApplicableCallerArgumentBindings(");
		assertTrue("findApplicableCallerArgumentBindings должен существовать", methodStart >= 0);
		int methodEnd = variableIndex.indexOf(
				"private @NotNull List<ApplicableMethodArgumentBinding> computeApplicableCallerArgumentBindings(",
				methodStart);
		assertTrue("Поиск должен иметь отдельную вычисляющую часть после request-cache wrapper",
				methodEnd > methodStart);
		String cacheWrapper = variableIndex.substring(methodStart, methodEnd);
		assertTrue("Повторный проход внутри одного completion-запроса должен читать request-cache",
				cacheWrapper.contains("requestCache.applicableCallerArgumentBindings.get(key)"));
		assertTrue("Вычисленный список, включая пустой, должен сохраняться в request-cache",
				cacheWrapper.contains("requestCache.applicableCallerArgumentBindings.put(key, result)"));
	}

	public void testCalleeParameterContractHotCacheValidationIsConstantTime() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3VariableIndex.java");
		String variableIndex = Files.readString(source, StandardCharsets.UTF_8);
		int methodStart = variableIndex.indexOf(
				"private boolean isCalleeParamReadContractCacheValid(");
		assertTrue("Cache validation helper должен существовать", methodStart >= 0);
		int methodEnd = variableIndex.indexOf(
				"private @Nullable Map<String, P3HashEntry> computeCalleeParamReadContract(",
				methodStart);
		assertTrue("После cache validation должен идти compute helper", methodEnd > methodStart);
		String methodBody = variableIndex.substring(methodStart, methodEnd);

		assertFalse("Горячий cache hit не должен обходить dependency stamps",
				methodBody.contains("for (") || methodBody.contains("dependencyStamps"));
		assertTrue("Cache validation должна использовать O(1) generation текущего Parser3-содержимого",
				methodBody.contains("chainContentMutationGeneration.get()"));
	}

	public void testCalleeParameterContractColdTraversalHasHardBudget() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3VariableIndex.java");
		String variableIndex = Files.readString(source, StandardCharsets.UTF_8);

		assertTrue("Холодный обход должен иметь лимит методов",
				variableIndex.contains("CALLEE_PARAM_READ_CONTRACT_METHOD_LIMIT"));
		assertTrue("Холодный обход должен иметь лимит файлов",
				variableIndex.contains("CALLEE_PARAM_READ_CONTRACT_FILE_LIMIT"));
		assertTrue("Перед вычислением cold miss должен расходовать общий traversal budget",
				variableIndex.contains("if (!traversalBudget.tryEnter(key))"));
	}

	public void testValueGraphRuntimeSharingUsesPrecomputedComponents() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3ValueGraph.java");
		String valueGraph = Files.readString(source, StandardCharsets.UTF_8);
		int sharingStart = valueGraph.indexOf("public boolean mayShareRuntimeValue(");
		int expressionsStart = valueGraph.indexOf(
				"public @NotNull List<String> expressionsThatMayShareRuntimeValue(",
				sharingStart);
		int expressionsEnd = valueGraph.indexOf("private void apply(", expressionsStart);
		assertTrue("Оба runtime-sharing helper должны существовать",
				sharingStart >= 0 && expressionsStart > sharingStart && expressionsEnd > expressionsStart);
		String sharingBody = valueGraph.substring(sharingStart, expressionsStart);
		String expressionsBody = valueGraph.substring(expressionsStart, expressionsEnd);

		assertTrue("mayShareRuntimeValue должен читать готовые компоненты",
				sharingBody.contains("ensureRuntimeComponents()"));
		assertFalse("mayShareRuntimeValue не должен копировать predecessor sets",
				sharingBody.contains("for (") || sharingBody.contains("addAll("));
		assertTrue("Reverse expression lookup должен читать component index",
				expressionsBody.contains("expressionsByComponent.getOrDefault"));
		assertFalse("Reverse expression lookup не должен сканировать все expression",
				expressionsBody.contains("valueIdsByExpression.entrySet()"));
	}

	public void testValueGraphIteratorElementLookupUsesDirectMapAccess() throws Exception {
		Path source = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3", "index", "P3ValueGraph.java");
		String valueGraph = Files.readString(source, StandardCharsets.UTF_8);
		int methodStart = valueGraph.indexOf("private @Nullable P3ValueId wildcardElementValueId(");
		int methodEnd = valueGraph.indexOf("public @NotNull P3ValueId initialValueId(", methodStart);
		assertTrue("O(1) wildcard element helper должен находиться рядом с valueId",
				methodStart >= 0 && methodEnd > methodStart);
		String methodBody = valueGraph.substring(methodStart, methodEnd);

		assertTrue("Iterator element lookup должен читать valueIdsByExpression напрямую",
				methodBody.contains("valueIdsByExpression.get("));
		assertFalse("Iterator element lookup не должен сканировать expression map",
				methodBody.contains("for (") || methodBody.contains("entrySet()"));
	}

	public void testClassAtOffsetDoesNotBuildEveryClassDeclarationInFile() throws Exception {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String classIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3ClassIndex.java"),
				StandardCharsets.UTF_8);

		int methodStart = classIndex.indexOf("public @Nullable P3ClassDeclaration findClassAtOffset(");
		assertTrue("findClassAtOffset должен существовать", methodStart >= 0);
		int methodEnd = classIndex.indexOf("/**\n\t * Возвращает все имена классов в проекте.", methodStart);
		assertTrue("После findClassAtOffset должен идти getAllClassNames", methodEnd > methodStart);
		String methodBody = classIndex.substring(methodStart, methodEnd);

		assertFalse("findClassAtOffset не должен строить все P3ClassDeclaration файла через findInFile",
				methodBody.contains("findInFile(file)"));
		assertTrue("findClassAtOffset должен проверять offset по данным class index до создания declaration",
				methodBody.contains("offset >= info.startOffset && offset <= info.endOffset"));
		assertTrue("findClassAtOffset должен создавать только найденный класс",
				methodBody.contains("return createClassDeclaration(file, className, info);"));
	}

	private void createHeavyAutouseProject() {
		createParser3FileInDir("auto.p",
				"@autouse[name]\n" +
						"^use[classes/$name.p]\n");

		for (int i = 0; i < PROJECT_CLASS_COUNT; i++) {
			String className = String.format("TestClass%04d", i);
			createParser3FileInDir("classes/" + className + ".p",
					"@CLASS\n" +
							className + "\n" +
							"\n" +
							"@create[]\n" +
							"$self.item[\n" +
							"\t$.id[test_id]\n" +
							"\t$.created_at[2026-01-01]\n" +
							"]\n" +
							"\n" +
							"@GET_name[]\n" +
							"$result[test_name]\n");
		}
	}

	private void createDisconnectedClassProject() {
		createParser3FileInDir("auto.p",
				"@autouse[]\n" +
						"$autoValue[test_auto]\n");
		createParser3FileInDir("lib/helpers.p",
				"@helper[]\n" +
						"$helperValue[test_helper]\n");
		createParser3FileInDir("pages/auto.p",
				"@local_auto[]\n" +
						"$localValue[test_local]\n");

		for (int i = 0; i < PROJECT_CLASS_COUNT; i++) {
			String className = String.format("UnusedClass%04d", i);
			createParser3FileInDir("unused_classes/" + className + ".p",
					"@CLASS\n" +
							className + "\n" +
							"\n" +
							"@create[]\n" +
							"$self.item[\n" +
							"\t$.id[test_id]\n" +
							"\t$.updated_at[2026-01-01]\n" +
							"]\n");
		}
	}

	private void createManyVisibleHelperFiles() {
		createManyVisibleHelperFiles(false);
	}

	private void createManyVisibleHelperFiles(boolean includeAutouse) {
		StringBuilder auto = new StringBuilder("@USE\n");
		for (int i = 0; i < VISIBLE_HELPER_COUNT; i++) {
			String fileName = String.format("helper_%04d.p", i);
			auto.append("/lib/").append(fileName).append('\n');
			createParser3FileInDir("www/lib/" + fileName,
					"@helper_" + i + "[][locals]\n" +
							"$value[test_value_" + i + "]\n");
		}
		if (includeAutouse) {
			auto.append("\n@autouse[name]\n");
			auto.append("^use[/classes/$name.p]\n");
		}
		createParser3FileInDir("www/auto.p", auto.toString());
	}

	private Object readLazyClassSearchFiles(@NotNull P3ScopeContext scopeContext) throws Exception {
		java.lang.reflect.Field field = P3ScopeContext.class.getDeclaredField("classSearchFiles");
		field.setAccessible(true);
		return field.get(scopeContext);
	}

	private void setSqlInjections(String... prefixes) {
		Parser3SqlInjectionsService service = ApplicationManager.getApplication().getService(Parser3SqlInjectionsService.class);
		assertNotNull(service);
		service.getPrefixes().clear();
		service.getPrefixes().addAll(Arrays.asList(prefixes));
	}

	private @NotNull List<String> complete(@NotNull VirtualFile file) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) {
			return List.of();
		}
		return Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private @NotNull VirtualFile createCaretMethodForeachValuePage(@NotNull String caretLine) throws Exception {
		return createCaretMethodForeachValuePage(caretLine, "$v.stages_history[test_history]");
	}

	private @NotNull VirtualFile createCaretMethodForeachValuePage(
			@NotNull String caretLine,
			@NotNull String stagesHistoryAssignment
	) throws Exception {
		return createCaretMethodForeachValuePage(caretLine, stagesHistoryAssignment, false);
	}

	private @NotNull VirtualFile createCaretMethodForeachValuePage(
			@NotNull String caretLine,
			@NotNull String stagesHistoryAssignment,
			boolean includeAutouse
	) throws Exception {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setDocumentRoot("www");
		createManyVisibleHelperFiles(includeAutouse);
		createParser3FileInDir("www/lib/data_provider.p",
				"@CLASS\n" +
						"TradeApi\n" +
						"\n" +
						"@load_person_data[]\n" +
						"$result[\n" +
						"\t$.deals[\n" +
						"\t\t$.list[\n" +
						"\t\t\t$.uid[test_uid]\n" +
						"\t\t\t$.stages_history[test_history]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"]\n");
		setMainAuto("www/auto.p");

		StringBuilder content = new StringBuilder();
		content.append("@get_data[][locals]\n");
		content.append("^use[../lib/data_provider.p]\n");
		for (int i = 0; i < 160; i++) {
			content.append("$noise").append(i).append("[test_value]\n");
		}
		content.append("$personData[^TradeApi:load_person_data[]]\n");
		content.append("$deals[$personData.deals.list]\n");
		content.append("^deals.foreach[k;v]{\n");
		content.append("\t$v.uid[test_uid]\n");
		content.append("\t$v.title[test_title]\n");
		content.append("\t$v.statusData[test_status_data]\n");
		content.append("\t$v.edm_system[test_system]\n");
		content.append("\t$v.hasBrief[1]\n");
		content.append("\t$v.status[test_status]\n");
		content.append("\t").append(stagesHistoryAssignment).append("\n");
		content.append("\t").append(caretLine).append("\n");
		content.append("}\n");
		return createParser3FileInDir("www/pages/caret_method_foreach_value.p", content.toString());
	}

	private @NotNull VirtualFile createAutoPCaretMethodForeachValuePage(
			@NotNull String caretLine,
			@NotNull String stagesHistoryAssignment
	) throws Exception {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setDocumentRoot("www");
		StringBuilder content = new StringBuilder("@USE\n");
		for (int i = 0; i < VISIBLE_HELPER_COUNT; i++) {
			String fileName = String.format("helper_%04d.p", i);
			content.append("/lib/").append(fileName).append('\n');
			createParser3FileInDir("www/lib/" + fileName,
					"@helper_" + i + "[][locals]\n" +
							"$value[test_value_" + i + "]\n");
			createParser3FileInDir("www/pages/caller_" + i + ".p",
					"@USE\n" +
							"/auto.p\n" +
							"\n" +
							"@main[]\n" +
							"$caller_" + i + "[test_value]\n");
		}
		content.append("\n@get_data[][locals]\n");
		for (int i = 0; i < 160; i++) {
			content.append("$noise").append(i).append("[test_value]\n");
		}
		content.append("$personData[\n");
		content.append("\t$.deals[\n");
		content.append("\t\t$.list[\n");
		content.append("\t\t\t$.uid[test_uid]\n");
		content.append("\t\t\t$.stages_history[test_history]\n");
		content.append("\t\t]\n");
		content.append("\t]\n");
		content.append("]\n");
		content.append("$deals[$personData.deals.list]\n");
		content.append("^deals.foreach[k;v]{\n");
		content.append("\t$v.uid[test_uid]\n");
		content.append("\t$v.title[test_title]\n");
		content.append("\t$v.statusData[test_status_data]\n");
		content.append("\t$v.edm_system[test_system]\n");
		content.append("\t$v.hasBrief[1]\n");
		content.append("\t$v.status[test_status]\n");
		content.append("\t").append(stagesHistoryAssignment).append("\n");
		content.append("\t").append(caretLine).append("\n");
		content.append("}\n");
		VirtualFile autoFile = createParser3FileInDir("www/auto.p", content.toString());
		setMainAuto("www/auto.p");
		return autoFile;
	}

	private @NotNull List<String> completeHot(@NotNull VirtualFile page, @NotNull String message) {
		complete(page);
		long start = System.nanoTime();
		List<String> completions = complete(page);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		assertTrue(message + ", elapsed=" + elapsedMs + "ms, limit=" + ALIAS_COMPLETION_LIMIT_MS + "ms",
				elapsedMs <= ALIAS_COMPLETION_LIMIT_MS);
		return completions;
	}
}
