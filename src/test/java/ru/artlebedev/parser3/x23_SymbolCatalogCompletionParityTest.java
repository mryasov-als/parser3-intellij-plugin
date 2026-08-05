package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.LightVirtualFile;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.icons.Parser3Icons;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.lang.P3UserMethodLookupObject;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.utils.Parser3PathFormatter;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class x23_SymbolCatalogCompletionParityTest extends Parser3TestCase {

	private VirtualFile methodFile;
	private VirtualFile classFile;

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("symbol-catalog/www");
		methodFile = createParser3FileInDir(
				"symbol-catalog/www/lib/common.p",
				"@dstop[value]\n$result[$value]\n\n@helper[]\n$result[test_value]\n");
		classFile = createParser3FileInDir(
				"symbol-catalog/www/classes/Widget.p",
				"@CLASS\nWidget\n\n@create[]\n$result[$self]\n\n"
						+ "@render[value]\n$result[$value]\n");
		createParser3FileInDir(
				"symbol-catalog/www/auto.p",
				"@USE\n/lib/common.p\n/classes/Widget.p\n\n@auto[]\n");
		setMainAuto("symbol-catalog/www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertTrue("Completion-каталог должен построиться после готовности индексов",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testMethodClassAndClassMethodLookupContractStaysExact() {
		LookupElement method = completeAndFind(
				"symbol-catalog/www/pages/method.p", "@main[]\n^dsto<caret>", "dstop");
		LookupElementPresentation methodPresentation = LookupElementPresentation.renderElement(method);
		assertSame(Parser3Icons.FileMethod, methodPresentation.getIcon());
		assertNotNull(methodPresentation.getTypeText());
		assertTrue(methodPresentation.getTypeText().replace('\\', '/').endsWith("lib/common.p"));
		assertNotNull(methodPresentation.getTailText());
		assertTrue(methodPresentation.getTailText().contains("[value]"));
		assertTrue(method.getObject() instanceof P3UserMethodLookupObject);
		P3UserMethodLookupObject methodObject = (P3UserMethodLookupObject) method.getObject();
		assertNotNull(methodObject.declaration);
		assertEquals(methodFile, methodObject.declaration.getFile());
		P3ResolvedElement methodSource = method.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull(methodSource);
		assertEquals(P3ResolvedElement.Kind.METHOD, methodSource.kind);
		assertEquals(methodFile, methodSource.navigationFile);
		LookupManager.getInstance(getProject()).hideActiveLookup();

		LookupElement className = completeAndFind(
				"symbol-catalog/www/pages/class.p", "@main[]\n^Wid<caret>", "Widget");
		LookupElementPresentation classPresentation = LookupElementPresentation.renderElement(className);
		assertSame(Parser3Icons.FileMethod, classPresentation.getIcon());
		assertNotNull(classPresentation.getTypeText());
		assertTrue(classPresentation.getTypeText().replace('\\', '/').endsWith("classes/Widget.p"));
		assertNotNull(classPresentation.getTailText());
		assertTrue(classPresentation.getTailText().contains("create"));
		assertTrue(classPresentation.getTailText().contains("render"));
		LookupManager.getInstance(getProject()).hideActiveLookup();

		LookupElement classMethod = completeAndFind(
				"symbol-catalog/www/pages/class_method.p",
				"@main[]\n^Widget:ren<caret>", "render");
		LookupElementPresentation classMethodPresentation =
				LookupElementPresentation.renderElement(classMethod);
		assertSame(Parser3Icons.FileMethod, classMethodPresentation.getIcon());
		assertEquals("Widget", classMethodPresentation.getTypeText());
		assertNotNull(classMethodPresentation.getTailText());
		assertTrue(classMethodPresentation.getTailText().contains("[value]"));
		P3ResolvedElement classMethodSource = classMethod.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull(classMethodSource);
		assertEquals(P3ResolvedElement.Kind.METHOD, classMethodSource.kind);
		assertEquals(classFile, classMethodSource.navigationFile);
	}

	public void testClassMethodPopupDoesNotScanVisibleFiles() {
		P3CompletionPerfLog.resetMetrics();
		LookupElement method = completeAndFind(
				"symbol-catalog/www/pages/class_method_catalog.p",
				"@main[]\n^Widget:ren<caret>", "render");
		assertNotNull(method);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Class method popup не должен выполнять findInFiles: " + metrics,
				0L, metrics.getOrDefault("files.scanned.classFindInFiles", 0L).longValue());
		assertEquals("Class method popup не должен читать method index каждого class-файла: " + metrics,
				0L, metrics.getOrDefault("files.scanned.classMethodFindInFile", 0L).longValue());
	}

	public void testCaretCompletionKeepsImplicitExceptionReceiver() {
		LookupElement exception = completeAfterStableGlobalRootsAndFind(
				"symbol-catalog/www/pages/implicit_exception.p",
				"@main[]\n^try{\n\t^broken[]\n}{\n\t^exc<caret>\n}\n",
				"exception.");
		assertNotNull(exception);
	}

	public void testCaretCompletionKeepsImplicitStringMatchReceiver() {
		LookupElement match = completeAfterStableGlobalRootsAndFind(
				"symbol-catalog/www/pages/implicit_match.p",
				"@main[]\n$s[test]\n^s.match[(t)][g]{\n\t^mat<caret>\n}\n",
				"match.");
		assertNotNull(match);
	}

	public void testBareCaretKeepsBothContributorsDeduplicatedAndFirstSelected() {
		LookupElement[] elements = complete(
				"symbol-catalog/www/pages/empty.p", "@main[]\n^<caret>");
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertEquals(1, Collections.frequency(names, "dstop"));
		assertEquals(1, Collections.frequency(names, "Widget"));
		assertTrue("MAIN method должен сохранять текущий порядок относительно класса: " + names,
				names.indexOf("dstop") < names.indexOf("Widget"));
		assertNotNull(myFixture.getLookup());
		assertNotNull(myFixture.getLookup().getCurrentItem());
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testMethodAndClassInsertionStaysUnchanged() {
		complete("symbol-catalog/www/pages/insert_method.p", "@main[]\n^dsto<caret>");
		select("dstop");
		myFixture.checkResult("@main[]\n^dstop[<caret>]");

		complete("symbol-catalog/www/pages/insert_class.p", "@main[]\n^Wid<caret>");
		select("Widget");
		myFixture.checkResult("@main[]\n^Widget:<caret>");

		complete("symbol-catalog/www/pages/insert_class_method.p",
				"@main[]\n^Widget:ren<caret>");
		select("render");
		myFixture.checkResult("@main[]\n^Widget:render[<caret>]");
	}

	public void testOrdinaryEditShiftsCachedNavigationWithoutReindexingProject() {
		VirtualFile completionFile = createParser3FileInDir(
				"symbol-catalog/www/pages/shifted.p", "@main[]\n^dsto");
		Document document = FileDocumentManager.getInstance().getDocument(methodFile);
		assertNotNull(document);
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		awaitSymbolCatalog(completionFile);
		awaitSymbolCatalog(methodFile);
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(
						completionFile,
						completionFile.getLength() > 0 ? (int) completionFile.getLength() : 0);
		List<P3CompletionSymbolCache.MethodDescriptor> beforeEdit = P3MethodIndex.getInstance(getProject())
				.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertNotNull(beforeEdit);

		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, "test_value\n"));
		List<P3CompletionSymbolCache.MethodDescriptor> afterEdit = P3MethodIndex.getInstance(getProject())
				.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertSame("Обычный edit не должен пересобирать готовый scope-каталог", beforeEdit, afterEdit);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		LookupElement method = completeAndFind(
				"symbol-catalog/www/pages/shifted_completion.p", "@main[]\n^dsto<caret>", "dstop");
		P3ResolvedElement source = method.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull(source);
		assertEquals(document.getText().indexOf("@dstop"), source.navigationOffset);
	}

	public void testStableScopeReusesSameMergedMethodCatalog() {
		VirtualFile file = createParser3FileInDir(
				"symbol-catalog/www/pages/stable_scope.p", "@main[]\n^dsto");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(file, file.getLength() > 0 ? (int) file.getLength() : 0);
		List<P3CompletionSymbolCache.MethodDescriptor> first = P3MethodIndex.getInstance(getProject())
				.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		List<P3CompletionSymbolCache.MethodDescriptor> second = P3MethodIndex.getInstance(getProject())
				.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertNotNull(first);
		assertSame("Один stable scope должен возвращать тот же immutable merge", first, second);
	}

	public void testColdMethodPopupDoesNotUseLegacyProjectScan() {
		VirtualFile file = createParser3FileInDir(
				"symbol-catalog/www/pages/cold_method.p", "@main[]\n^dsto<caret>");
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		cache.clearScopeCacheForTests();
		P3CompletionPerfLog.resetMetrics();

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull(elements);
		LookupElement method = Arrays.stream(elements)
				.filter(element -> "dstop".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найден dstop; metrics="
						+ P3CompletionPerfLog.snapshotMetrics()));
		assertNotNull(method);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Cold popup не должен вызывать getAllKeys method index: " + metrics,
				0L, metrics.getOrDefault("index.getAllKeys.parser3.methods.calls", 0L).longValue());
		assertEquals("Cold popup не должен обходить все method keys ради getter-prefix: " + metrics,
				0L, metrics.getOrDefault("index.processAllKeys.parser3.methods.calls", 0L).longValue());
		assertEquals("Cold popup не должен обходить все variable keys ради receiver-prefix: " + metrics,
				0L, metrics.getOrDefault("index.processAllKeys.parser3.variables.calls", 0L).longValue());
		assertEquals("Cold popup не должен обходить scope-файлы legacy catalog path: " + metrics,
				0L, metrics.getOrDefault("files.scanned.methodCatalog", 0L).longValue());
		assertTrue("Cold popup должен читать готовый symbol catalog state: " + metrics,
				metrics.getOrDefault("cache.symbolCatalogState.hit", 0L) >= 1L);
		assertEquals("Cold popup не должен дожидаться catalog дольше лимита: " + metrics,
				0L, metrics.getOrDefault("symbolCatalog.initializationTimeout", 0L).longValue());
	}

	public void testImmediateCompletionInNewFileDoesNotCancelCatalogRequest() {
		for (int i = 0; i < 8; i++) {
			VirtualFile file = createParser3FileInDir(
					"symbol-catalog/www/pages/immediate_" + i + ".p",
					"# $item(hash) тестовый параметр\n"
							+ "@render[item][locals]\n"
							+ "^it<caret>\n");
			myFixture.configureFromExistingVirtualFile(file);
			myFixture.complete(CompletionType.BASIC);
			LookupElement[] elements = myFixture.getLookupElements();
			assertNotNull("Synchronous completion не должен отменяться для файла " + i, elements);
			assertTrue("Не найден параметр item для файла " + i,
					Arrays.stream(elements)
							.anyMatch(element -> "item.".equals(element.getLookupString())));
			LookupManager.getInstance(getProject()).hideActiveLookup();
		}
	}

	public void testColdAndWarmPopupKeepExactOrderAndSelection() {
		VirtualFile file = createParser3FileInDir(
				"symbol-catalog/www/pages/cold_warm_order.p", "@main[]\n^<caret>");
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		cache.clearScopeCacheForTests();
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] coldElements = myFixture.getLookupElements();
		assertNotNull(coldElements);
		List<String> coldNames = Arrays.stream(coldElements)
				.map(LookupElement::getLookupString)
				.toList();
		assertNotNull(myFixture.getLookup());
		assertEquals(coldElements[0], myFixture.getLookup().getCurrentItem());
		LookupManager.getInstance(getProject()).hideActiveLookup();

		assertTrue(cache.refreshNow());
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] warmElements = myFixture.getLookupElements();
		assertNotNull(warmElements);
		List<String> warmNames = Arrays.stream(warmElements)
				.map(LookupElement::getLookupString)
				.toList();
		assertEquals("Cold и warm popup должны иметь одинаковый полный порядок",
				coldNames, warmNames);
		assertNotNull(myFixture.getLookup());
		assertEquals(warmElements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testPathPresentationFallsBackWhenDocumentRootIsOutsideProject() {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(getProject());
		String previousPath = settings.getDocumentRootPath();
		try {
			settings.setDocumentRoot(new LightVirtualFile("external-document-root"));
			assertEquals(methodFile.getName(),
					Parser3PathFormatter.formatFilePathForUI(methodFile, getProject()));
		} finally {
			settings.setDocumentRootPath(previousPath);
		}
	}

	public void testMethodResultEditDoesNotExposeStaleCatalogDescriptor() {
		VirtualFile resultFile = createParser3FileInDir(
				"symbol-catalog/www/pages/result_edit.p",
				"@typed_value[]\n$result[^hash::create[]]\n");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(resultFile, (int) resultFile.getLength());
		assertNotNull(P3MethodIndex.getInstance(getProject())
				.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode()));

		Document document = FileDocumentManager.getInstance().getDocument(resultFile);
		assertNotNull(document);
		int valueOffset = document.getText().indexOf("hash::create");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(valueOffset, valueOffset + "hash::create".length(), "date::now"));

		List<P3CompletionSymbolCache.MethodDescriptor> refreshed = awaitMainMethods(scope);
		assertNotNull("Изменённый файл должен обновляться без полного fallback", refreshed);
		P3CompletionSymbolCache.MethodDescriptor typedValue = refreshed.stream()
				.filter(descriptor -> "typed_value".equals(descriptor.name))
				.findFirst()
				.orElseThrow();
		assertNotNull(typedValue.info.inferredResult);
		assertEquals("date", typedValue.info.inferredResult.className);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	public void testIndirectMethodResultDependencyRefreshesOnlyChangedFile() {
		VirtualFile resultFile = createParser3FileInDir(
				"symbol-catalog/www/pages/indirect_result_edit.p",
				"@indirect_value[]\n$value[^hash::create[]]\n$result[$value]\n");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(resultFile, (int) resultFile.getLength());
		List<P3CompletionSymbolCache.MethodDescriptor> before =
				P3MethodIndex.getInstance(getProject())
						.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertNotNull(before);
		P3CompletionSymbolCache.MethodDescriptor previous = before.stream()
				.filter(descriptor -> "indirect_value".equals(descriptor.name))
				.findFirst()
				.orElseThrow();
		assertNotNull(previous.info.inferredResult);
		assertEquals("hash", previous.info.inferredResult.className);

		Document document = FileDocumentManager.getInstance().getDocument(resultFile);
		assertNotNull(document);
		int valueOffset = document.getText().indexOf("hash::create");
		P3CompletionPerfLog.resetMetrics();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(valueOffset, valueOffset + "hash::create".length(), "date::now"));

		List<P3CompletionSymbolCache.MethodDescriptor> refreshed = awaitMainMethods(scope);
		Map<String, Long> immediateMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertNotNull("Косвенная result-зависимость должна обновиться без полного fallback: "
				+ immediateMetrics, refreshed);
		P3CompletionSymbolCache.MethodDescriptor current = refreshed.stream()
				.filter(descriptor -> "indirect_value".equals(descriptor.name))
				.findFirst()
				.orElseThrow();
		assertNotSame("После семантической правки нужен новый source-backed descriptor", previous, current);
		assertNotNull(current.info.inferredResult);
		assertEquals("date", current.info.inferredResult.className);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Косвенная зависимость не должна запускать getAllKeys",
				0L, metrics.getOrDefault("index.getAllKeys.parser3.methods.calls", 0L).longValue());
		assertEquals("Косвенная зависимость не должна обходить method candidates проекта",
				0L, metrics.getOrDefault("files.scanned.methodIndexCandidates", 0L).longValue());
		assertEquals("Косвенная зависимость не должна запускать полную сборку каталога",
				0L, metrics.getOrDefault("files.scanned.symbolCatalogBuild", 0L).longValue());
		assertEquals("Result-edit не должен переупорядочивать весь каталог проекта",
				0L, metrics.getOrDefault("symbolCatalog.projectReorder", 0L).longValue());
		assertTrue("Test-only телеметрия должна видеть обработанный document edit: " + metrics,
				metrics.getOrDefault("symbolCatalog.offsetShift", 0L) >= 1L);
		assertTrue("Инкрементальная пересборка не должна затрагивать больше одного файла: " + metrics,
				metrics.getOrDefault("files.scanned.symbolCatalogFileRefresh", 0L) <= 1L);
		assertEquals("Semantic edit не должен разбирать файл в completion-потоке: " + metrics,
				0L, metrics.getOrDefault(
						"stage.P3CompletionSymbolCache.blockingFileRefresh.calls", 0L).longValue());
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	public void testMultilineMethodResultDependencyDoesNotKeepStaleType() {
		VirtualFile resultFile = createParser3FileInDir(
				"symbol-catalog/www/pages/multiline_result_edit.p",
				"@multiline_value[]\n$value[\n\t^hash::create[]\n]\n$result[$value]\n");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(resultFile, (int) resultFile.getLength());
		List<P3CompletionSymbolCache.MethodDescriptor> before =
				P3MethodIndex.getInstance(getProject())
						.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertNotNull(before);
		P3CompletionSymbolCache.MethodDescriptor previous = before.stream()
				.filter(descriptor -> "multiline_value".equals(descriptor.name))
				.findFirst()
				.orElseThrow();
		assertNotNull(previous.info.inferredResult);
		assertEquals("hash", previous.info.inferredResult.className);

		Document document = FileDocumentManager.getInstance().getDocument(resultFile);
		assertNotNull(document);
		int valueOffset = document.getText().indexOf("hash::create");
		P3CompletionPerfLog.resetMetrics();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(valueOffset, valueOffset + "hash::create".length(), "date::now"));

		List<P3CompletionSymbolCache.MethodDescriptor> refreshed = awaitMainMethods(scope);
		assertNotNull("Multiline result-зависимость должна обновиться без legacy fallback", refreshed);
		P3CompletionSymbolCache.MethodDescriptor current = refreshed.stream()
				.filter(descriptor -> "multiline_value".equals(descriptor.name))
				.findFirst()
				.orElseThrow();
		assertNotSame(previous, current);
		assertNotNull(current.info.inferredResult);
		assertEquals("date", current.info.inferredResult.className);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals(0L,
				metrics.getOrDefault("index.getAllKeys.parser3.methods.calls", 0L).longValue());
		assertEquals(0L,
				metrics.getOrDefault("files.scanned.methodIndexCandidates", 0L).longValue());
		assertEquals("Multiline semantic edit не должен разбирать файл в completion-потоке: " + metrics,
				0L, metrics.getOrDefault(
						"stage.P3CompletionSymbolCache.blockingFileRefresh.calls", 0L).longValue());
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	public void testVfsReplacementDoesNotKeepDeletedMethodSource() throws Exception {
		VirtualFile deletedFile = createParser3FileInDir(
				"symbol-catalog/www/pages/deleted_server.p",
				"@server[commands]\n$result[^connect[test][$commands]]\n");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			try {
				deletedFile.delete(this);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});

		VirtualFile replacement = createParser3FileInDir(
				"symbol-catalog/www/pages/current_server.p",
				"@server[commands]\n$result[^connect[test]{$commands}]\n\n@main[]\n^serv");
		myFixture.configureFromExistingVirtualFile(replacement);
		awaitSymbolCatalog(replacement);
		myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getEditor().getDocument().getTextLength());
		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("VFS replacement не должен возвращаться к getAllKeys",
				0L, metrics.getOrDefault("index.getAllKeys.parser3.methods.calls", 0L).longValue());
		assertEquals("VFS replacement не должен обходить method candidates проекта",
				0L, metrics.getOrDefault("files.scanned.methodIndexCandidates", 0L).longValue());
		select("server");
		assertTrue("Lookup должен использовать новый @server с фигурными скобками: "
					+ myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("^server{}"));
	}

	public void testIncrementalFileRefreshKeepsFullBuildMethodOrder() {
		VirtualFile firstFile = createParser3FileInDir(
				"symbol-catalog/www/pages/order_a.p", "@first_method[]\n");
		VirtualFile secondFile = createParser3FileInDir(
				"symbol-catalog/www/pages/order_b.p", "@second_method[]\n");
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		awaitSymbolCatalog(firstFile);
		awaitSymbolCatalog(secondFile);
		P3ScopeContext scope = P3VariableIndex.getInstance(getProject())
				.getScopeContextForCompletion(secondFile, (int) secondFile.getLength());

		Document document = FileDocumentManager.getInstance().getDocument(firstFile);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(document.getTextLength(), "@added_method[]\n"));

		List<P3CompletionSymbolCache.MethodDescriptor> methods = awaitMainMethods(scope);
		assertNotNull(methods);
		List<String> incrementalNames = methods.stream().map(descriptor -> descriptor.name).toList();
		assertTrue("Инкрементальный refresh должен сохранить file order: " + incrementalNames,
				Math.abs(incrementalNames.indexOf("added_method")
						- incrementalNames.indexOf("first_method")) == 1);

		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		List<P3CompletionSymbolCache.MethodDescriptor> fullBuildMethods =
				P3MethodIndex.getInstance(getProject())
						.getCachedMainMethods(scope.getMethodSearchFiles(), scope.isAllMethodsMode());
		assertNotNull(fullBuildMethods);
		List<String> fullBuildNames = fullBuildMethods.stream()
				.map(descriptor -> descriptor.name)
				.toList();
		assertEquals("Инкрементальный и полный catalog должны иметь одинаковый порядок",
				fullBuildNames, incrementalNames);
	}

	private @NotNull LookupElement completeAndFind(
			@NotNull String path,
			@NotNull String content,
			@NotNull String lookup
	) {
		return Arrays.stream(complete(path, content))
				.filter(element -> lookup.equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найден " + lookup
						+ "; metrics=" + P3CompletionPerfLog.snapshotMetrics()));
	}

	private @NotNull LookupElement completeAfterStableGlobalRootsAndFind(
			@NotNull String path,
			@NotNull String content,
			@NotNull String lookup
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		assertTrue("Глобальные variable roots должны стабилизироваться перед запросом",
				P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion popup должен содержать элементы", elements);
		return Arrays.stream(elements)
				.filter(element -> lookup.equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найден " + lookup
						+ "; metrics=" + P3CompletionPerfLog.snapshotMetrics()));
	}

	private @NotNull List<P3CompletionSymbolCache.MethodDescriptor> awaitMainMethods(
			@NotNull P3ScopeContext scope
	) {
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3L);
		while (true) {
			try {
				List<P3CompletionSymbolCache.MethodDescriptor> methods =
						P3MethodIndex.getInstance(getProject())
								.getCachedMainMethods(
										scope.getMethodSearchFiles(), scope.isAllMethodsMode());
				if (methods != null) return methods;
			} catch (ProcessCanceledException ignored) {
				// Фоновый снимок ещё строится.
			}
			if (System.nanoTime() >= deadline) {
				throw new AssertionError("Completion-каталог не обновился за 3 секунды");
			}
			com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
			com.intellij.util.TimeoutUtil.sleep(10L);
		}
	}

	private LookupElement @NotNull [] complete(
			@NotNull String path,
			@NotNull String content
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(file);
		awaitSymbolCatalog(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion popup должен содержать элементы", elements);
		return elements;
	}

	private void awaitSymbolCatalog(@NotNull VirtualFile file) {
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3L);
		while (true) {
			try {
				P3CompletionSymbolCache.getInstance(getProject()).getFileMethods(file);
				return;
			} catch (ProcessCanceledException ignored) {
				// Инкрементальный снимок нового fixture ещё строится.
			}
			if (System.nanoTime() >= deadline) {
				throw new AssertionError("Completion-каталог fixture не обновился за 3 секунды");
			}
			com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
			com.intellij.util.TimeoutUtil.sleep(10L);
		}
	}

	private void select(@NotNull String lookup) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull(elements);
		LookupElement target = Arrays.stream(elements)
				.filter(element -> lookup.equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Не найден " + lookup));
		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
	}
}
