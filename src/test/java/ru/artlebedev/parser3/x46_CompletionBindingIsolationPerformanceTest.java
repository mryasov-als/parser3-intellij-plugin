package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Проверяет, что completion одной переменной не разворачивает семантику
 * не связанных с ней iterator-binding-ов текущего файла.
 */
public final class x46_CompletionBindingIsolationPerformanceTest extends Parser3TestCase {
	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		P3CompletionPerfLog.setTestMetricsEnabled(true);
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			P3CompletionPerfLog.setTestMetricsEnabled(false);
			P3CompletionPerfLog.resetMetrics();
		} finally {
			super.tearDown();
		}
	}

	public void testMainChainCompletionDoesNotResolveUnrelatedIteratorParameterShape() {
		VirtualFile file = configureFixture(
				"^MAIN:site.db.ta<caret>\n"
		);
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertContainsPrefix(elements, "table");
		assertEquals("Независимая MAIN-chain не должна вычислять shape параметра data: " + metrics,
				0L, (long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
		assertNotNull(file);
	}

	public void testPartialMainRootCompletionDoesNotResolveUnrelatedIteratorParameterShape() {
		configureFixture("^MAIN:si<caret>\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertContainsPrefix(elements, "site.");
		assertEquals("Частичный MAIN-prefix не должен вычислять shape параметра data: " + metrics,
				0L, (long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
	}

	public void testTargetedVariableLookupDoesNotResolveSiblingMethodParameterShape() {
		String content = "@main[]\n"
				+ "^add[$.from_call[value];$.unrelated[value]]\n\n"
				+ "@add[data;setting][locals]\n"
				+ "$data.local[value]\n"
				+ "$data\n";
		VirtualFile file = createParser3FileInDir("www/targeted_variable_lookup.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		int usageOffset = content.lastIndexOf("$data") + "$data".length();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, usageOffset);
		P3CompletionPerfLog.resetMetrics();

		P3VariableIndex.VisibleVariable data = P3VariableIndex.getInstance(getProject()).findVariable(
				"data",
				scopeContext.getVariableSearchFiles(),
				file,
				usageOffset
		);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertNotNull("Параметр data должен разрешиться", data);
		assertNotNull("Параметр data должен сохранить hash shape", data.hashKeys);
		assertTrue("Должен сохраниться локальный additive-ключ: " + data.hashKeys,
				data.hashKeys.containsKey("local"));
		assertEquals("Поиск data не должен вычислять shape соседнего setting: " + metrics,
				0L, (long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
	}

	public void testMethodParamShapeSkipsObjectCallsWithoutRequestedArgument() {
		createParser3FileInDir(
				"www/call_site_missing/classes/TestTarget.p",
				"@CLASS\n"
						+ "TestTarget\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@add[data;setting][locals]\n"
						+ "^if(!($setting is 'hash')){$setting[^hash::create[]]}\n"
						+ "$set\n"
		);
		createParser3FileInDir(
				"www/call_site_missing/classes/TestCaller.p",
				"@USE\n"
						+ "/call_site_missing/classes/TestTarget.p\n\n"
						+ "@CLASS\n"
						+ "TestCaller\n\n"
						+ "@run[target][locals]\n"
						+ "^target.add[$.value[^format[test;compact]]]\n"
		);
		createParser3FileInDir(
				"www/call_site_missing/page.p",
				"@USE\n"
						+ "/call_site_missing/classes/TestTarget.p\n"
						+ "/call_site_missing/classes/TestCaller.p\n\n"
						+ "@main[]\n"
						+ "^TestCaller:run[^TestTarget::create[]]\n"
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		VirtualFile targetFile = myFixture.findFileInTempDir(
				"www/call_site_missing/classes/TestTarget.p");
		myFixture.configureFromExistingVirtualFile(targetFile);
		myFixture.getEditor().getCaretModel().moveToOffset(
				myFixture.getEditor().getDocument().getText().lastIndexOf("$set") + 4);
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertContainsPrefix(elements, "setting");
		assertEquals(
				"Вызов без второго аргумента не должен резолвить object receiver: " + metrics,
				1L,
				(long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L)
		);
	}

	public void testMethodParamShapeKeepsObjectCallWithRequestedArgument() {
		createParser3FileInDir(
				"www/call_site_present/classes/TestTarget.p",
				"@CLASS\n"
						+ "TestTarget\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@add[data;setting][locals]\n"
						+ "$setting\n"
		);
		createParser3FileInDir(
				"www/call_site_present/classes/TestCaller.p",
				"@USE\n"
						+ "/call_site_present/classes/TestTarget.p\n\n"
						+ "@CLASS\n"
						+ "TestCaller\n\n"
						+ "@run[][locals]\n"
						+ "$target[^TestTarget::create[]]\n"
						+ "^target.add[\n"
						+ "\t$.value[^format[test;compact]]\n"
						+ ";\n"
						+ "\t$.enabled(true)\n"
						+ "]\n"
		);
		createParser3FileInDir(
				"www/call_site_present/page.p",
				"@USE\n"
						+ "/call_site_present/classes/TestTarget.p\n"
						+ "/call_site_present/classes/TestCaller.p\n\n"
						+ "@main[]\n"
						+ "^TestCaller:run[]\n"
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		VirtualFile targetFile = myFixture.findFileInTempDir(
				"www/call_site_present/classes/TestTarget.p");
		myFixture.configureFromExistingVirtualFile(targetFile);
		int usageOffset = myFixture.getEditor().getDocument().getText().lastIndexOf("$setting")
				+ "$setting".length();
		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				targetFile,
				usageOffset
		);

		P3VariableIndex.VisibleVariable setting =
				P3VariableIndex.getInstance(getProject()).findVariable(
						"setting",
						scopeContext.getVariableSearchFiles(),
						targetFile,
						usageOffset
				);

		assertNotNull("Параметр setting должен разрешиться", setting);
		assertNotNull("Shape второго аргумента должен сохраниться", setting.hashKeys);
		assertTrue(
				"Object-вызов со вторым аргументом должен передать ключ enabled: "
						+ setting.hashKeys,
				setting.hashKeys.containsKey("enabled")
		);
	}

	public void testMatchingBuiltinIteratorBindingRemainsInPartialRootCompletion() {
		LookupElement[] elements = completeInFile(
				"www/builtin_iterator_prefix.p",
				"@main[][locals]\n"
						+ "$source[$.0[$.title[value]]]\n"
						+ "$items[^array::copy[$source]]\n"
						+ "$itemBackup[$.backup[value]]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$it<caret>\n"
						+ "}\n"
		);

		assertContainsPrefix(elements, "item.");
	}

	public void testRejectedUserForeachBindingKeepsOrdinaryVariableShape() {
		createParser3FileInDir(
				"www/classes/TestWorker.p",
				"@CLASS\n"
						+ "TestWorker\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$value $code]\n"
		);
		LookupElement[] elements = completeInFile(
				"www/user_foreach_prefix.p",
				"@USE\n"
						+ "/classes/TestWorker.p\n\n"
						+ "@main[][locals]\n"
						+ "$item[$.outside_key[value]]\n"
						+ "$itemBackup[$.backup[value]]\n"
						+ "$worker[^TestWorker::create[]]\n"
						+ "^worker.foreach[;item]{\n"
						+ "\t$it<caret>\n"
						+ "}\n"
		);

		assertContainsPrefix(elements, "item.");
	}

	public void testRejectedUserForeachBindingKeepsOrdinaryVariableShapeForEmptyPrefix() {
		createParser3FileInDir(
				"www/classes/TestWorker.p",
				"@CLASS\n"
						+ "TestWorker\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$value $code]\n"
		);
		LookupElement[] elements = completeInFile(
				"www/user_foreach_empty_prefix.p",
				"@USE\n"
						+ "/classes/TestWorker.p\n\n"
						+ "@main[][locals]\n"
						+ "$item[$.outside_key[value]]\n"
						+ "$worker[^TestWorker::create[]]\n"
						+ "^worker.foreach[;item]{\n"
						+ "\t$<caret>\n"
						+ "}\n"
		);

		assertContainsPrefix(elements, "item.");
	}

	public void testRejectedUserForeachDoesNotExposeBindingsForEmptyPrefix() {
		createParser3FileInDir(
				"www/classes/TestWorker.p",
				"@CLASS\n"
						+ "TestWorker\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$value $code]\n"
		);
		LookupElement[] elements = completeInFile(
				"www/user_foreach_empty_prefix_negative.p",
				"@USE\n"
						+ "/classes/TestWorker.p\n\n"
						+ "@main[][locals]\n"
						+ "$worker[^TestWorker::create[]]\n"
						+ "^worker.foreach[;item]{\n"
						+ "\t$<caret>\n"
						+ "}\n"
		);

		assertNotContains(elements, "item");
		assertNotContains(elements, "item.");
	}

	public void testDeletingPartialPrefixRestoresCompleteRootSnapshot() {
		LookupElement[] partial = completeInFile(
				"www/root_prefix_backspace.p",
				"@main[]\n"
						+ "$item[$.inside[value]]\n"
						+ "$work[$.outside[value]]\n"
						+ "$i<caret>\n"
		);
		assertContainsPrefix(partial, "item.");

		LookupManager.getInstance(getProject()).hideActiveLookup();
		Document document = myFixture.getEditor().getDocument();
		int caretOffset = myFixture.getCaretOffset();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.deleteString(caretOffset - 1, caretOffset));
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset - 1);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		LookupElement[] broadened = myFixture.complete(CompletionType.BASIC);
		assertContainsPrefix(broadened, "work.");
	}

	private VirtualFile configureFixture(String completionLine) {
		createParser3FileInDir(
				"www/classes/TestDb.p",
				"@CLASS\n"
						+ "TestDb\n\n"
						+ "@create[]\n"
						+ "$result[$self]\n\n"
						+ "@table[]\n"
						+ "$result[^table::create{id}]\n"
		);
		createParser3FileInDir(
				"www/classes/TestSite.p",
				"@USE\n"
						+ "/classes/TestDb.p\n\n"
						+ "@CLASS\n"
						+ "TestSite\n\n"
						+ "@create[]\n"
						+ "$self.db[^TestDb::create[]]\n"
						+ "$result[$self]\n"
		);
		createParser3FileInDir(
				"www/auto.p",
				"@auto[]\n"
						+ "^use[functions.p]\n\n"
						+ "@main[]\n"
						+ "^consume[$.id[1]]\n"
		);
		setMainAuto("www/auto.p");
		VirtualFile file = createParser3FileInDir(
				"www/functions.p",
				"@USE\n"
						+ "/classes/TestSite.p\n\n"
						+ "@consume[data][locals]\n"
						+ "^data.foreach[;site]{\n"
						+ "\t$result[$site]\n"
						+ "}\n\n"
						+ "@main[]\n"
						+ "$MAIN:site[^TestSite::create[]]\n"
						+ completionLine
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		return file;
	}

	private LookupElement[] completeInFile(String path, String content) {
		int caretOffset = content.indexOf("<caret>");
		VirtualFile file = createParser3FileInDir(path, content.replace("<caret>", ""));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
		return myFixture.complete(CompletionType.BASIC);
	}

	private void assertContainsPrefix(LookupElement[] elements, String prefix) {
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertTrue("Completion должен содержать " + prefix + ": " + names,
				names.stream().anyMatch(name -> name.startsWith(prefix)));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен быть открыт", lookup);
		LookupElement currentItem = lookup.getCurrentItem();
		assertNotNull("Первый пункт popup должен быть выбран", currentItem);
		assertEquals("Выбран должен быть первый пункт списка",
				elements[0].getLookupString(), currentItem.getLookupString());
	}

	private void assertNotContains(LookupElement[] elements, String lookupString) {
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertFalse("Completion не должен содержать " + lookupString + ": " + names,
				names.contains(lookupString));
	}
}
