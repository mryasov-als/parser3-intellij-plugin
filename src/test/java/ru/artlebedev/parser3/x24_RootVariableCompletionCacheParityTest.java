package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.TestModeFlags;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionsService;
import ru.artlebedev.parser3.visibility.P3EffectiveScopeService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class x24_RootVariableCompletionCacheParityTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/auto.p",
				"@auto[]\n$work[^hash::create[]]\n");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			setSqlInjections();
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testRootSyntaxesKeepTypeSourceAndSelectionParity() {
		LookupElement plain = completeAndFind(
				"www/plain_root.p", "@main[]\n$wo<caret>\n", "work");
		assertRootHashItem(plain);

		LookupElement self = completeAndFind(
				"www/self_root.p",
				"@CLASS\nRootFixture\n\n@main[]\n"
						+ "$self.work[^hash::create[]]\n"
						+ "$self.wo<caret>\n",
				"work");
		assertRootHashItem(self);

		LookupElement main = completeAndFind(
				"www/main_root.p", "@main[]\n$MAIN:wo<caret>\n", "work");
		assertRootHashItem(main);

		LookupElement caret = completeAndFind(
				"www/caret_root.p", "@main[]\n^wo<caret>\n", "work.");
		assertRootHashItem(caret);
	}

	public void testRootCompletionUsesCrossRequestScopeAndSharedResolverArchitecture() throws Exception {
		Path sourceRoot = Path.of(
				System.getProperty("user.dir"),
				"src", "main", "java", "ru", "artlebedev", "parser3");
		String variableCompletion = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableCompletionContributor.java"),
				StandardCharsets.UTF_8);
		String variableIndex = Files.readString(
				sourceRoot.resolve("index").resolve("P3VariableIndex.java"),
				StandardCharsets.UTF_8);
		String resolverContext = Files.readString(
				sourceRoot.resolve("index").resolve("P3ResolverContext.java"),
				StandardCharsets.UTF_8);

		int rootBlockStart = variableCompletion.indexOf(
				"CompletionResultSet varResult = result.withPrefixMatcher(varCtx.typedPrefix);");
		int rootBlockEnd = variableCompletion.indexOf(
				"private static boolean shouldUseLazyRootVariableCompletionInfo(", rootBlockStart);
		assertTrue(rootBlockStart >= 0 && rootBlockEnd > rootBlockStart);
		String rootBlock = variableCompletion.substring(rootBlockStart, rootBlockEnd);
		int noMatch = rootBlock.indexOf("shouldSkipRootVariableCompletionByGlobalPrefix(");
		int scope = rootBlock.indexOf(
				"varTypeIndex.getScopeContextForCompletion(virtualFile, cursorOffset)");
		int requestCache = rootBlock.indexOf("varTypeIndex.cacheScopeContextForRequest(scopeContext)");
		int visible = rootBlock.indexOf(
				"varTypeIndex.getVisibleVariablesForRootCompletion(new P3VariableScopeContext(scopeContext))");
		int resolver = rootBlock.indexOf("P3ResolverContext rootCompletionContext");
		int candidates = rootBlock.indexOf(
				"for (Map.Entry<String, P3VariableIndex.VisibleVariable> entry : filtered.entrySet())");

		assertTrue("No-match gate должен идти до получения scope", noMatch >= 0 && noMatch < scope);
		assertTrue("Scope должен приходить из cross-request cache helper", scope >= 0);
		assertFalse("Root completion не должен обходить cross-request cache прямым конструктором",
				rootBlock.contains("new P3ScopeContext(project, virtualFile, cursorOffset)"));
		assertTrue("Request cache должен заполняться до visible variables",
				requestCache > scope && requestCache < visible);
		assertTrue("Один resolver context должен создаваться до цикла candidates",
				resolver > visible && resolver < candidates);
		assertTrue(rootBlock.contains(
				"varTypeIndex.analyzeVariableCompletion(v, rootCompletionContext)"));
		assertTrue(variableIndex.contains("cache.scopeContextCrossRequest")
				|| variableIndex.contains("recordCache(\"scopeContextCrossRequest\""));
		assertTrue(resolverContext.contains("final @NotNull Set<String> unresolvedCache"));
		assertTrue(resolverContext.contains(
				"final @NotNull Map<String, P3VariableIndex.VisibleVariable> knownRootVariables"));
	}

	public void testTypedRootPrefixReusesExactVisibleVariableSnapshot() {
		VirtualFile file = createParser3FileInDir(
				"www/root_prefix_cache.p",
				"@main[]\n$local[^hash::create[]]\n$<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();

		P3CompletionPerfLog.resetMetrics();
		completeCurrent();
		for (String character : List.of("l", "o", "c")) {
			int insertOffset = offset;
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			myFixture.getEditor().getCaretModel().moveToOffset(offset);
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);
			assertNotNull(find(completeCurrent(), "local"));
		}

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Prefix edits должны переиспользовать root snapshot: " + metrics,
				metrics.getOrDefault("cache.rootVisibleVariablesCrossRequest.hit", 0L) >= 3L);
		assertTrue("Prefix edits должны переиспользовать общий scope context: " + metrics,
				metrics.getOrDefault("cache.scopeContextCrossRequest.hit", 0L) >= 3L);
		assertTrue("Stable scope не должен строить O(project) request-key: " + metrics,
				metrics.getOrDefault("visibleVariables.stableScopeRequestKeyBypass", 0L) >= 1L);
		assertTrue("Текущий файл нельзя разбирать на каждый символ: " + metrics,
				metrics.getOrDefault("chars.parsed.currentFileVariables", 0L)
						<= document.getTextLength() * 2L);
	}

	public void testTypedRootPrefixReusesGetterCatalog() {
		VirtualFile file = createParser3FileInDir(
				"www/root_getter_catalog.p",
				"@CLASS\nGetterCatalogFixture\n\n"
						+ "@GET_work[]\n"
						+ "$result[^hash::create[]]\n\n"
						+ "@run[]\n"
						+ "$<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		assertTrue("Каталог символов должен быть готов до замера getter-ов",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());

		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();
		P3CompletionPerfLog.resetMetrics();
		assertNotNull(find(completeCurrent(), "work"));
		for (String character : List.of("w", "o", "r")) {
			int insertOffset = offset;
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			myFixture.getEditor().getCaretModel().moveToOffset(offset);
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);
			assertNotNull(find(completeCurrent(), "work"));
		}

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Getter-каталог должен строиться один раз: " + metrics,
				1L, metrics.getOrDefault("cache.classGetterCatalog.miss", 0L).longValue());
		assertTrue("Prefix edits должны переиспользовать getter-каталог: " + metrics,
				metrics.getOrDefault("cache.classGetterCatalog.hit", 0L) >= 3L);
	}

	public void testVariableScopeCacheDoesNotBuildLazyClassSearchForDisabledDiagnostics() throws Exception {
		VirtualFile file = createParser3FileInDir(
				"www/root_scope_without_class_search.p",
				"@main[]\n$work[^hash::create[]]\n$wo<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		P3CompletionPerfLog.setTestMetricsEnabled(false);
		try {
			P3ScopeContext scopeContext = P3VariableIndex.getInstance(getProject())
					.getScopeContextForCompletion(file, myFixture.getCaretOffset());
			java.lang.reflect.Field field = P3ScopeContext.class.getDeclaredField("classSearchFiles");
			field.setAccessible(true);
			assertNull("Variable scope не должен вычислять lazy class-search ради выключенной диагностики",
					field.get(scopeContext));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(true);
		}
	}

	public void testInheritedMainLocalsCacheKeyDoesNotParseExternalFileStructure() {
		String sourceText = "@source[]\n"
				+ "# " + "x".repeat(120_000) + "\n"
				+ "$externalValue[test_value]\n";
		VirtualFile source = createParser3FileInDir(
				"www/large_external_scope_source.p", sourceText);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		boolean inherited = P3EffectiveScopeService.getInstance(getProject())
				.hasInheritedMainLocals(source, sourceText.length());
		assertFalse(inherited);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Ключ effective-scope cache не должен разбирать весь внешний файл: " + metrics,
				0L, metrics.getOrDefault("chars.parsed.scopeStructure", 0L).longValue());
	}

	public void testMethodResultRootPrefixReusesExactResolvedShape() {
		createParser3FileInDir(
				"www/MySql.p",
				"@CLASS\nMySql\n\n"
						+ "@create[]\n$result[$self]\n\n"
						+ "@root_table[]\n"
						+ "$result[^table::sql{SELECT id, name FROM items}]\n");
		VirtualFile file = createParser3FileInDir(
				"www/root_method_result_prefix.p",
				"@USE\n/MySql.p\n\n"
						+ "@CLASS\nRootFixture\n\n"
						+ "@OPTIONS\nlocals\n\n"
						+ "@run[]\n"
						+ "$self.oSql[^MySql::create[]]\n"
						+ "$work[^self.oSql.root_table[]]\n"
						+ "$<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();
		P3CompletionPerfLog.resetMetrics();
		for (String character : List.of("w", "o", "r", "k")) {
			int insertOffset = offset;
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(insertOffset, character));
			offset++;
			myFixture.getEditor().getCaretModel().moveToOffset(offset);
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);
			LookupElement work = find(completeCurrent(), "work.");
			assertNotNull("Method-result root должен сохранять точку: "
					+ Arrays.toString(myFixture.getLookupElements()), work);
			assertEquals("table", LookupElementPresentation.renderElement(work).getTypeText());
			assertNotNull("Method-result root должен сохранять source",
					work.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY));
		}

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Typed suffix не должен повторно резолвить method-result root: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 3L);
		assertTrue("Ключ chain-cache должен переиспользовать exact root facts: " + metrics,
				metrics.getOrDefault("resolveChain.rootSnapshotFacts", 0L) >= 3L);
		assertTrue("Вложенные lookup-offset должны переиспользовать root parse: " + metrics,
				metrics.getOrDefault("cache.currentFileParse.rootSnapshotHit", 0L) >= 1L);
		assertTrue("Typed suffix не должен заново разбирать текущий файл: " + metrics,
				metrics.getOrDefault("chars.parsed.currentFileVariables", 0L)
						<= document.getTextLength() * 2L);
	}

	public void testNestedMethodReceiverReusesSegmentFactsWithoutUsingLaterAssignment() {
		createParser3FileInDir(
				"www/SegmentMySql.p",
				"@CLASS\nSegmentMySql\n\n"
						+ "@create[]\n$result[$self]\n\n"
						+ "@root_table[]\n"
						+ "$result[^table::sql{SELECT id, name FROM items}]\n");
		VirtualFile file = createParser3FileInDir(
				"www/root_segment_receiver.p",
				"@USE\n/SegmentMySql.p\n\n"
						+ "@CLASS\nSegmentRootFixture\n\n"
						+ "@OPTIONS\nlocals\n\n"
						+ "@run[]\n"
						+ "$self.oSql[^SegmentMySql::create[]]\n"
						+ "$work[^self.oSql.root_table[]]\n"
						+ "$self.oSql[changed later]\n"
						+ "$wo<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		LookupElement work = find(completeCurrent(), "work.");
		assertNotNull("Method-result root должен остаться доступен", work);
		assertEquals("Исторический receiver должен сохранить исходный тип",
				"table", LookupElementPresentation.renderElement(work).getTypeText());

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Resolver должен переиспользовать cursor facts того же segment: " + metrics,
				metrics.getOrDefault("cache.cursorContext.segmentHit", 0L) >= 1L);
		assertTrue("Getter lookup должен брать готовую иерархию из cursor facts: " + metrics,
				metrics.getOrDefault("getterDefinition.ownerCandidates.cursorFacts", 0L) >= 1L);
	}

	public void testNestedReceiverReusesExactExternalVisibleSnapshot() {
		createParser3FileInDir(
				"www/ExternalMySql.p",
				"@CLASS\nExternalMySql\n\n"
						+ "@create[]\n$result[$self]\n\n"
						+ "@root_table[]\n"
						+ "$result[^table::sql{SELECT id, name FROM items}]\n");
		createParser3FileInDir(
				"www/ExternalSite.p",
				"@USE\n/ExternalMySql.p\n\n"
						+ "@CLASS\nExternalSite\n\n"
						+ "@create[]\n"
						+ "$self.oSql[^ExternalMySql::create[]]\n"
						+ "$result[$self]\n");
		createParser3FileInDir(
				"www/external_globals.p",
				"@USE\n/ExternalMySql.p\n/ExternalSite.p\n\n"
						+ "$site[^ExternalSite::create[]]\n");
		VirtualFile file = createParser3FileInDir(
				"www/root_external_receiver.p",
				"@USE\n/ExternalMySql.p\n/ExternalSite.p\n/external_globals.p\n\n"
						+ "@CLASS\nExternalRootFixture\n\n"
						+ "@OPTIONS\nlocals\n\n"
						+ "@run[]\n"
						+ "$self.oSql[$MAIN:site.oSql]\n"
						+ "$work[^self.oSql.root_table[]]\n"
						+ "$wo<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertTrue("Каталог должен быть готов до completion",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());

		P3CompletionPerfLog.resetMetrics();
		LookupElement work = find(completeCurrent(), "work.");
		assertNotNull("Внешний receiver должен сохранить method-result root", work);
		assertEquals("table", LookupElementPresentation.renderElement(work).getTypeText());

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Точный external snapshot должен переиспользоваться вложенным resolver-ом: " + metrics,
				metrics.getOrDefault("cache.externalVariableQuery.rootSnapshotHit", 0L) >= 1L);
	}

	public void testUnsavedAssignmentInvalidatesRootSnapshotImmediately() {
		VirtualFile file = createParser3FileInDir(
				"www/root_unsaved_assignment.p",
				"@main[]\n$wo<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		completeCurrent();

		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			int queryOffset = document.getText().indexOf("$wo");
			document.replaceString(queryOffset + 1, queryOffset + 3, "fr");
			int assignmentOffset = document.getText().indexOf('\n') + 1;
			document.insertString(assignmentOffset, "$fresh[^hash::create[]]\n");
			int caretOffset = document.getText().lastIndexOf("$fr") + 3;
			myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
		});
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3CompletionPerfLog.resetMetrics();
		LookupElement fresh = find(completeCurrent(), "fresh");
		assertNotNull("Несохранённое присваивание должно появиться немедленно", fresh);
		assertRootHashItem(fresh);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Semantic edit должен дать новый root snapshot: " + metrics,
				metrics.getOrDefault("cache.rootVisibleVariablesCrossRequest.miss", 0L) >= 1L);
	}

	public void testExternalVariableEditInvalidatesStableRootSnapshot() throws Exception {
		VirtualFile page = createParser3FileInDir(
				"www/root_external_edit.p",
				"@main[]\n$<caret>\n");
		myFixture.configureFromExistingVirtualFile(page);
		assertRootHashItem(find(completeCurrent(), "work"));

		VirtualFile auto = myFixture.findFileInTempDir("www/auto.p");
		assertNotNull(auto);
		Document autoDocument = FileDocumentManager.getInstance().getDocument(auto);
		assertNotNull(autoDocument);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				autoDocument.setText("@auto[]\n$work[^table::create{id}]\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(autoDocument);
		FileDocumentManager.getInstance().saveDocument(autoDocument);
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		Map<String, List<ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord>> parsed =
				ru.artlebedev.parser3.index.P3VariableFileIndex.parseVariablesFromText(autoDocument.getText());
		assertTrue("Изменённый auto.p должен парсить work: " + parsed.keySet(),
				parsed.containsKey("work"));
		Map<String, List<ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord>> indexed =
				com.intellij.util.indexing.FileBasedIndex.getInstance().getFileData(
						ru.artlebedev.parser3.index.P3VariableFileIndex.NAME, auto, getProject());
		assertTrue("Индекс изменённого auto.p должен содержать work: " + indexed.keySet(),
				indexed.containsKey("work"));
		ru.artlebedev.parser3.visibility.P3ScopeContext scopeContext =
				new ru.artlebedev.parser3.visibility.P3ScopeContext(
						getProject(), page, myFixture.getCaretOffset());
		assertTrue("После external edit auto.p должен остаться в variable scope",
				scopeContext.getVariableSearchFiles().contains(auto));
		List<ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable> visible =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject())
						.getVisibleVariablesForRootCompletion(
								new ru.artlebedev.parser3.visibility.P3VariableScopeContext(scopeContext));
		assertTrue("Общий root snapshot должен содержать work: "
						+ visible.stream().map(variable -> variable.cleanName).toList(),
				visible.stream().anyMatch(variable -> "work".equals(variable.cleanName)));
		LookupElement work = find(completeCurrent(), "work.");
		assertNotNull("После external edit переменная work должна остаться видимой", work);
		assertEquals("table", LookupElementPresentation.renderElement(work).getTypeText());
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("External edit должен сбросить root snapshot: " + metrics,
				metrics.getOrDefault("cache.rootVisibleVariablesCrossRequest.miss", 0L) >= 1L);
		assertTrue("External edit должен сбросить external snapshot: " + metrics,
				metrics.getOrDefault("cache.externalVisibleVariables.miss", 0L) >= 1L);
	}

	public void testRootVariableAutoPopupKeepsFirstItemSelected() {
		createParser3FileInDir(
				"www/root_autopopup.p",
				"@main[]\n$work[^hash::create[]]\n<caret>\n");
		VirtualFile file = myFixture.findFileInTempDir("www/root_autopopup.p");
		myFixture.configureFromExistingVirtualFile(file);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$wo");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("После обычного набора $wo должен открыться popup", lookup);
		List<? extends LookupElement> items = lookup.getItems();
		assertTrue("Popup должен содержать work: "
					+ items.stream().map(LookupElement::getLookupString).toList(),
				items.stream().anyMatch(item -> "work".equals(item.getLookupString())));
		assertNotNull("Первый item должен быть выбран", lookup.getCurrentItem());
		assertEquals(items.get(0), lookup.getCurrentItem());
	}

	public void testMethodResultRootAutoPopupKeepsResolvedTableTypeAndDot() {
		setSqlInjections("^self.oSql.table");
		createParser3FileInDir(
				"www/AutoPopupSql.p",
				"@CLASS\nAutoPopupSql\n\n"
						+ "@create[]\n$result[$self]\n\n"
						+ "@table[query]\n$result[^table::sql{$query}]\n");
		createParser3FileInDir(
				"www/root_method_result_autopopup.p",
				"@USE\n/AutoPopupSql.p\n\n"
						+ "@CLASS\nAutoPopupFixture\n\n"
						+ "@OPTIONS\nlocals\n\n"
						+ "@run[]\n"
						+ "$self.oSql[^AutoPopupSql::create[]]\n"
						+ "$work[^self.oSql.table{SELECT id, name FROM items}]\n"
						+ "<caret>\n");
		VirtualFile file = myFixture.findFileInTempDir("www/root_method_result_autopopup.p");
		myFixture.configureFromExistingVirtualFile(file);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$wo");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("После обычного набора $wo должен открыться popup", lookup);
		LookupElement work = lookup.getItems().stream()
				.filter(item -> "work.".equals(item.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Method-result root должен сохранить точку в auto-popup: "
				+ lookup.getItems().stream()
				.map(item -> item.getLookupString() + ":"
						+ LookupElementPresentation.renderElement(item).getTypeText())
				.toList()
				+ " metrics=" + P3CompletionPerfLog.snapshotMetrics(), work);
		assertEquals("table", LookupElementPresentation.renderElement(work).getTypeText());
		assertNotNull("Первый item должен быть выбран", lookup.getCurrentItem());
		assertEquals(lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testRootPrefixEditKeepsMethodCatalogReady() {
		VirtualFile file = createParser3FileInDir(
				"www/root_prefix_catalog.p",
				"@CLASS\nRootCatalogFixture\n\n"
						+ "@run[]\n"
						+ "$result[\n\t$.error(true)\n]\n"
						+ "$work[^hash::create[]]\n"
						+ "^if($<caret>){\n}\n");
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		P3CompletionSymbolCache symbolCache = P3CompletionSymbolCache.getInstance(getProject());
		assertTrue("Каталог должен подготовиться до prefix-edit", symbolCache.refreshNow());
		assertNotNull("Готовый файл должен читаться из каталога",
				symbolCache.getReadyFileMethods(file));

		Document document = myFixture.getEditor().getDocument();
		int insertOffset = myFixture.getCaretOffset();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, "w"));
		myFixture.getEditor().getCaretModel().moveToOffset(insertOffset + 1);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		assertNotNull("Identifier-only root-prefix не должен инвалидировать method catalog",
				symbolCache.getReadyFileMethods(file));
	}

	private Lookup waitForActiveLookupWithItems() {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
			if (lookup != null && !lookup.getItems().isEmpty()) {
				return lookup;
			}
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(1, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException ignored) {
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			lookup = LookupManager.getActiveLookup(myFixture.getEditor());
			if (lookup != null && !lookup.getItems().isEmpty()) {
				return lookup;
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание root-variable auto-popup", exception);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return LookupManager.getActiveLookup(myFixture.getEditor());
	}

	private @NotNull LookupElement completeAndFind(
			@NotNull String path,
			@NotNull String content,
			@NotNull String lookup
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = completeCurrent();
		assertEquals("Lookup не должен дублироваться: " + Arrays.toString(elements),
				1L, Arrays.stream(elements)
						.filter(element -> lookup.equals(element.getLookupString()))
						.count());
		LookupElement result = find(elements, lookup);
		assertNotNull("Не найден " + lookup + ": " + Arrays.toString(elements), result);
		return result;
	}

	private LookupElement @NotNull [] completeCurrent() {
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion popup должен содержать элементы", elements);
		if (elements.length > 0 && myFixture.getLookup() != null) {
			assertNotNull("Первый item должен быть выбран", myFixture.getLookup().getCurrentItem());
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
		}
		LookupManager.getInstance(getProject()).hideActiveLookup();
		return elements;
	}

	private static LookupElement find(
			LookupElement @NotNull [] elements,
			@NotNull String lookup
	) {
		return Arrays.stream(elements)
				.filter(element -> lookup.equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
	}

	private void assertRootHashItem(@NotNull LookupElement element) {
		LookupElementPresentation presentation = LookupElementPresentation.renderElement(element);
		assertEquals("hash", presentation.getTypeText());
		P3ResolvedElement source = element.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull("Root item должен сохранять resolved source", source);
		assertNotNull("Root item должен сохранять navigation file", source.navigationFile);
		assertTrue("Navigation source должен быть Parser3-файлом",
				source.navigationFile.getName().endsWith(".p"));
	}

	private void setSqlInjections(String... prefixes) {
		Parser3SqlInjectionsService service = ApplicationManager.getApplication()
				.getService(Parser3SqlInjectionsService.class);
		assertNotNull(service);
		service.getPrefixes().clear();
		service.getPrefixes().addAll(Arrays.asList(prefixes));
	}
}
