package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3VariableScopeContext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Проверяет функциональный паритет точного cold-path для префиксов методов и классов.
 */
public final class x30_ColdMethodFastPathParityTest extends Parser3TestCase {
	private final List<Path> externalRoots = new ArrayList<>();

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		Parser3ProjectSettings.getInstance(getProject()).setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			P3CompletionSymbolCache.getInstance(getProject()).setRefreshPausedForTests(false);
			P3CompletionPerfLog.setTestMetricsEnabled(false);
			P3CompletionPerfLog.resetMetrics();
			Parser3ProjectSettings.getInstance(getProject()).setMethodCompletionMode(
					Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
			for (Path root : externalRoots) {
				com.intellij.openapi.util.io.FileUtil.delete(root.toFile());
			}
			externalRoots.clear();
		} finally {
			super.tearDown();
		}
	}

	public void testExactMethodPrefixKeepsMethodParameterReceiver() {
		createParser3FileInDir(
				"www/lib/methods.p",
				"@dstop[]\n$result[]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/parameter.p",
				"# $dstore(hash) тестовый параметр\n"
						+ "@render[dstore][locals]\n"
						+ "^dsto<caret>\n");
		commitAndWait();

		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertContains(elements, "dstore.");
		assertCurrentItemIsFirst(elements);
	}

	public void testColdUnsavedClassPrefixIsNotSuppressed() {
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		VirtualFile classFile = createParser3FileInDir(
				"www/classes/DraftType.p",
				"@CLASS\nOldDraftType\n\n@render[]\n$result[]\n");
		VirtualFile callFile = createParser3FileInDir(
				"www/pages/unsaved_class.p",
				"@main[]\n^FreshDraftTy<caret>\n");
		commitAndWait();

		Document document = FileDocumentManager.getInstance().getDocument(classFile);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			int start = document.getText().indexOf("OldDraftType");
			document.replaceString(start, start + "OldDraftType".length(), "FreshDraftType");
		});
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document));
		cache.clearStateForTests();

		myFixture.configureFromExistingVirtualFile(callFile);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertContains(elements, "FreshDraftType");
		assertCurrentItemIsFirst(elements);
	}

	public void testExactMethodPrefixKeepsBaseClassMethod() {
		createParser3FileInDir(
				"www/classes/ParentType.p",
				"@CLASS\nParentType\n\n@base_prefix[]\n$result[]\n");
		VirtualFile file = createParser3FileInDir(
				"www/classes/ChildType.p",
				"@CLASS\nChildType\n\n@BASE\nParentType\n\n"
						+ "@render[]\n^base_pre<caret>\n");
		commitAndWait();

		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertContains(elements, "base_prefix");
		assertCurrentItemIsFirst(elements);
	}

	public void testExactMainPrefixKeepsMainMethod() {
		createParser3FileInDir(
				"www/lib/main_methods.p",
				"@dstop[]\n$result[]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/main_method.p",
				"@main[]\n^MAIN:dsto<caret>\n");
		commitAndWait();

		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertContains(elements, "dstop");
		assertCurrentItemIsFirst(elements);
	}

	public void testBoundedWarmCatalogKeepsExternalIndexedMethod() throws Exception {
		VirtualFile externalMethod = createExternalLibraryFile(
				"external_methods.p",
				"@external_method[]\n$result[test]\n");
		VirtualFile exactCall = createParser3FileInDir(
				"www/pages/external_call.p",
				"@main[]\n^external_met<caret>\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();

		List<P3CompletionSymbolCache.MethodDescriptor> boundedCatalog =
				cache.getMainMethods(List.of(), true);
		assertTrue("Bounded all-project catalog должен включать indexed external method",
				boundedCatalog.stream()
						.anyMatch(descriptor -> "external_method".equals(descriptor.name)));
		P3CompletionPerfLog.resetMetrics();

		myFixture.configureFromExistingVirtualFile(exactCall);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		LookupElement method = find(elements, "external_method");
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertEquals(externalMethod, resolvedSource(method).navigationFile);
		assertTrue("Exact external method должен читаться из готового полного catalog: " + metrics,
				metrics.getOrDefault("cache.symbolCatalogState.hit", 0L) >= 1L);
		assertEquals("Warm exact method не должен переходить в cold candidate query: " + metrics,
				0L, (long) metrics.getOrDefault("cache.coldMethodPrefix.miss", 0L));
		assertCurrentItemIsFirst(elements);
	}

	public void testColdAndWarmDuplicateMethodKeepProjectWinner() throws Exception {
		PsiTestUtil.addContentRoot(getModule(), getProject().getBaseDir());
		VirtualFile projectMethod = createProjectBaseParser3File(
				"www/lib/project_method.p",
				"@duplicate_method[]\n$result[project]\n");
		VirtualFile externalMethod = createExternalLibraryFile(
				"external_duplicate.p",
				"@duplicate_method[]\n$result[external]\n");
		VirtualFile call = createParser3FileInDir(
				"www/pages/duplicate_call.p",
				"@main[]\n^duplicate_met<caret>\n");
		commitAndWait();
		List<VirtualFile> canonicalOrder = P3IndexMaintenance.orderIndexedParser3Files(
				getProject(), List.of(externalMethod, projectMethod));
		assertEquals("Project method должен иметь приоритет в canonical order"
					+ " base=" + getProject().getBaseDir()
					+ " project=" + projectMethod
					+ " external=" + externalMethod,
				projectMethod, canonicalOrder.get(0));
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();

		myFixture.configureFromExistingVirtualFile(call);
		LookupElement cold = find(myFixture.complete(CompletionType.BASIC), "duplicate_method");
		assertEquals("Cold winner должен совпадать с полным каталогом",
				projectMethod, resolvedSource(cold).navigationFile);
		LookupManager.getInstance(getProject()).hideActiveLookup();

		assertTrue(cache.refreshNow());
		cache.clearScopeCacheForTests();
		myFixture.configureFromExistingVirtualFile(call);
		LookupElement warm = find(myFixture.complete(CompletionType.BASIC), "duplicate_method");
		assertEquals(projectMethod, resolvedSource(warm).navigationFile);
	}

	public void testColdAndWarmDuplicateMainMethodPreferCurrentFileStyle() {
		VirtualFile currentFile = createParser3FileInDir(
				"www/z_current_method.p",
				"@main[]\n^ren<caret>\n\n"
						+ "@render[]\n$result[^format{text}]\n");
		createParser3FileInDir(
				"www/a_old_method.p",
				"@render[]\n$result[^format[text]]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		cache.setRefreshPausedForTests(true);
		cache.clearStateForTests();
		List<P3CompletionSymbolCache.MethodDescriptor> directCold =
				cache.getMainMethodsForCompletion(
						List.of(currentFile),
						true,
						"ren",
						name -> name.startsWith("ren"));
		assertEquals("Cold catalog API должен учитывать priority текущего файла",
				currentFile,
				directCold.stream()
						.filter(method -> "render".equals(method.name))
						.findFirst()
						.orElseThrow()
						.file);

		myFixture.configureFromExistingVirtualFile(currentFile);
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] coldElements = myFixture.complete(CompletionType.BASIC);
		List<LookupElement> coldRenderElements = Arrays.stream(coldElements)
				.filter(element -> "render".equals(element.getLookupString()))
				.toList();
		Map<String, Long> coldMetrics = P3CompletionPerfLog.snapshotMetrics();
		String coldSources = coldRenderElements.stream()
				.map(element -> {
					P3ResolvedElement source = element.getUserData(
							P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
					return source != null && source.navigationFile != null
							? source.navigationFile.getPath()
							: "no-source";
				})
				.toList()
				.toString();
		assertEquals("Popup должен дедуплицировать render, sources=" + coldSources
					+ " metrics=" + coldMetrics,
				1, coldRenderElements.size());
		LookupElement cold = coldRenderElements.get(0);
		assertEquals("Cold exact-prefix должен предпочитать одноимённый метод текущего файла, sources="
					+ coldSources + " metrics=" + coldMetrics,
				currentFile, resolvedSource(cold).navigationFile);
		assertCurrentItemIsFirst(coldElements);
		LookupManager.getInstance(getProject()).hideActiveLookup();

		assertTrue(cache.refreshNow());
		cache.clearScopeCacheForTests();
		myFixture.configureFromExistingVirtualFile(currentFile);
		LookupElement[] warmElements = myFixture.complete(CompletionType.BASIC);
		LookupElement warm = find(warmElements, "render");
		assertEquals("Warm catalog должен сохранять тот же current-file winner",
				currentFile, resolvedSource(warm).navigationFile);
		assertCurrentItemIsFirst(warmElements);
		myFixture.getLookup().setCurrentItem(warm);
		myFixture.finishLookup('\n');

		String text = myFixture.getFile().getText();
		assertTrue("Winner текущего файла должен сохранить фигурный стиль: " + text,
				text.contains("^render{}"));
		assertFalse("Стиль одноимённого метода другого файла не должен выигрывать: " + text,
				text.contains("^render[]"));
	}

	public void testIndexedProjectFileOrderingClassifiesEachCandidateOnce() {
		createParser3FileInDir(
				"www/lib/ordered_first.p",
				"@ordered_first[]\n$result[]\n");
		createParser3FileInDir(
				"www/lib/ordered_second.p",
				"@ordered_second[]\n$result[]\n");
		commitAndWait();
		P3CompletionPerfLog.resetMetrics();

		List<VirtualFile> files = P3IndexMaintenance.getIndexedParser3Files(getProject());
		long classifications = P3CompletionPerfLog.snapshotMetrics().getOrDefault(
				"indexMaintenance.projectClassification.calls", 0L);

		assertTrue("Полный список не должен повторно классифицировать уже разделённые файлы: "
				+ classifications + " > " + files.size(), classifications <= files.size());
		assertEquals("Полный список Parser3-файлов должен оставаться дедуплицированным",
				files.size(), new java.util.LinkedHashSet<>(files).size());
	}

	public void testFullCatalogPrewarmsVariableFileDataForSharedResolver() {
		P3CompletionSymbolCache.getInstance(getProject()).setRefreshPausedForTests(true);
		createParser3FileInDir(
				"www/lib/shared_variables.p",
				"@main[]\n$shared_root[^hash::create[]]\n");
		createParser3FileInDir(
				"www/lib/methods_only.p",
				"@helper[]\n# без переменных\n");
		createParser3FileInDir(
				"www/lib/local_variables.p",
				"@helper[][locals]\n$local_value[test]\n");
		VirtualFile currentFile = createParser3FileInDir(
				"www/pages/shared_variable_call.p",
				"@main[]\n$current_root[test]\n$<caret>\n");
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(currentFile);
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		cache.setRefreshPausedForTests(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			assertTrue(cache.refreshNow());
			Map<String, Long> prewarmMetrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Многофайловый variable-root prewarm не должен перечислять глобальные index keys: "
						+ prewarmMetrics,
					0L, cache.getGlobalVariableRootBuildCountForTests());
			assertEquals("Full prewarm должен читать variable index только внешних файлов: "
						+ prewarmMetrics,
					3L, (long) prewarmMetrics.getOrDefault(
							"index.getFileData.parser3.variables.calls", 0L));
			assertEquals("Method-only и выбранный current file не требуют inherited scope prewarm: "
						+ prewarmMetrics,
					1L, (long) prewarmMetrics.getOrDefault(
							"scope.effectiveScope.rebuild", 0L));
			assertTrue("Лёгкий current-file parser должен сохранить root в общем снимке",
					cache.hasVariableRootNamePrefix("current_root"));

			P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
			P3ScopeContext scopeContext = variableIndex.getScopeContextForCompletion(
					currentFile, (int) currentFile.getLength());
			P3CompletionPerfLog.resetMetrics();
			List<P3VariableIndex.VisibleVariable> variables = variableIndex.withSharedResolveCache(
					() -> variableIndex.getVisibleVariablesForRootCompletion(
							new P3VariableScopeContext(scopeContext)));
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

			assertTrue("Общий resolver должен сохранить внешнюю переменную: " + metrics,
					variables.stream().anyMatch(variable -> "shared_root".equals(variable.cleanName)));
			assertEquals("После prewarm popup не должен повторно читать variable index по файлам: " + metrics,
					0L, (long) metrics.getOrDefault(
							"index.getFileData.parser3.variables.calls", 0L));
			assertTrue("После prewarm popup не должен пересобирать inherited MAIN locals внешних файлов: "
						+ metrics,
					metrics.getOrDefault("cache.inheritedMainLocals.miss", 0L) <= 1L);
			assertTrue("Общий resolver должен переиспользовать per-file variable data: " + metrics,
					metrics.getOrDefault("cache.externalVariableFileData.hit", 0L) >= 1L);
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testMethodParameterCollisionRunsRootPrefixPreflightOnce() {
		createParser3FileInDir(
				"www/lib/methods.p",
				"@dstop[]\n$result[]\n");
		StringBuilder text = new StringBuilder("# $dstore(hash) тестовый параметр\n")
				.append("@render[dstore][locals]\n");
		for (int i = 0; i < 2_000; i++) {
			text.append("# нейтральная строка ").append(i).append('\n');
		}
		text.append("^dsto<caret>\n");
		int sourceLength = text.length() - "<caret>".length();
		VirtualFile file = createParser3FileInDir(
				"www/pages/parameter_collision.p",
				text.toString());
		commitAndWait();
		P3CompletionPerfLog.resetMetrics();

		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertContains(elements, "dstore.");
		assertEquals("Root-prefix preflight не должен повторяться в одном method request: " + metrics,
				1L, (long) metrics.getOrDefault("methodCompletion.rootPrefixPreflight.calls", 0L));
		assertEquals("Неизменённый текущий файл должен разбираться на class/method boundaries один раз: "
					+ metrics,
				sourceLength,
				(long) metrics.getOrDefault("chars.parsed.currentFileStructure", 0L));
		assertCurrentItemIsFirst(elements);
	}

	public void testCurrentMethodStructureCacheInvalidatesAfterSameLengthParameterEdit() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/parameter_edit.p",
				"@render[first][locals]\n^noop[]<caret>\n");
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);

		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		int cursorOffset = myFixture.getCaretOffset();
		assertEquals(Set.of("first"), variableIndex.getMethodParamsAtOffset(file, cursorOffset));
		assertTrue(variableIndex.hasLocalsAtOffset(file, cursorOffset));

		Document document = myFixture.getEditor().getDocument();
		int parameterOffset = document.getText().indexOf("first");
		assertTrue(parameterOffset >= 0);
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.replaceString(parameterOffset, parameterOffset + "first".length(), "other"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		P3CompletionPerfLog.resetMetrics();

		assertEquals(Set.of("other"), variableIndex.getMethodParamsAtOffset(file, cursorOffset));
		assertTrue(variableIndex.hasLocalsAtOffset(file, cursorOffset));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("После semantic edit структура должна пересобраться ровно один раз: " + metrics,
				document.getTextLength(),
				(long) metrics.getOrDefault("chars.parsed.currentFileStructure", 0L));
		assertTrue("hasLocals должен использовать опубликованный snapshot: " + metrics,
				metrics.getOrDefault("cache.currentFileStructure.hit", 0L) >= 1L);
	}

	public void testExternalVariableCompletionUsesUnsavedDocumentAfterSameLengthEdit() {
		VirtualFile sourceFile = createParser3FileInDir(
				"www/lib/unsaved_source.p",
				"@source[]\n$shared.name[old]\n");
		VirtualFile targetFile = createParser3FileInDir(
				"www/pages/unsaved_target.p",
				"@main[]\n$shared.<caret>\n");
		commitAndWait();

		myFixture.configureFromExistingVirtualFile(sourceFile);
		Document sourceDocument = myFixture.getEditor().getDocument();
		int keyOffset = sourceDocument.getText().indexOf("name");
		assertTrue(keyOffset >= 0);
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				sourceDocument.replaceString(keyOffset, keyOffset + "name".length(), "user"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(sourceDocument);
		assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(sourceDocument));

		myFixture.configureFromExistingVirtualFile(targetFile);
		P3CompletionPerfLog.resetMetrics();
		assertTrue(P3CompletionSymbolCache.getInstance(getProject()).refreshNow());
		Map<String, Long> prewarmMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Background prewarm не должен разбирать несохранённые внешние документы: "
					+ prewarmMetrics,
				0L,
				(long) prewarmMetrics.getOrDefault(
						"chars.parsed.externalVariableFileDataUnsaved", 0L));
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> completionMetrics = P3CompletionPerfLog.snapshotMetrics();

		assertContains(elements, "user");
		assertFalse("Stale index key не должен оставаться после несохранённой правки",
				Arrays.stream(elements).anyMatch(element -> "name".equals(element.getLookupString())));
		assertTrue("Demand resolver должен разобрать актуальный несохранённый Document: "
					+ completionMetrics,
				completionMetrics.getOrDefault(
						"chars.parsed.externalVariableFileDataUnsaved", 0L) > 0L);
		assertCurrentItemIsFirst(elements);
	}

	public void testDollarDotCompletionBuildsExternalScopeHashOncePerRequest() {
		createParser3FileInDir(
				"www/auto.p",
				"@auto[]\n$work[\n\t$.name[test_item]\n]\n");
		VirtualFile file = createParser3FileInDir(
				"www/pages/scope_hash.p",
				"@main[]\n$work.<caret>\n");
		commitAndWait();
		P3CompletionPerfLog.resetMetrics();

		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertContains(elements, "name");
		assertEquals("Stable external scope должен строить hash один раз на popup: "
					+ metrics,
				1L,
				(long) metrics.getOrDefault(
						"externalVisibleVariables.stableScopeHashBuild", 0L));
		assertTrue("Разные resolver scope не должны повторно строиться внутри своих запросов: "
					+ metrics,
				metrics.getOrDefault("externalVisibleVariables.scopeHashBuild", 0L) <= 3L);
		assertCurrentItemIsFirst(elements);
	}

	public void testDirtyFileRefreshDoesNotRebuildWholeCatalog() {
		createParser3FileInDir(
				"www/lib/unchanged_catalog.p",
				"@unchanged_method[]\n$result[stable]\n");
		VirtualFile firstChangedFile = createParser3FileInDir(
				"www/lib/changed_catalog_a.p",
				"@changed_method_a[]\n$result[before_a]\n");
		VirtualFile secondChangedFile = createParser3FileInDir(
				"www/lib/changed_catalog_b.p",
				"@changed_method_b[]\n$result[before_b]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		assertTrue(cache.refreshNow());
		cache.setRefreshPausedForTests(true);
		P3CompletionPerfLog.resetMetrics();

		Document firstDocument = FileDocumentManager.getInstance().getDocument(firstChangedFile);
		Document secondDocument = FileDocumentManager.getInstance().getDocument(secondChangedFile);
		assertNotNull(firstDocument);
		assertNotNull(secondDocument);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			int firstOffset = firstDocument.getText().indexOf("changed_method_a");
			firstDocument.replaceString(
					firstOffset, firstOffset + "changed_method_a".length(), "updated_method_a");
			int secondOffset = secondDocument.getText().indexOf("changed_method_b");
			secondDocument.replaceString(
					secondOffset, secondOffset + "changed_method_b".length(), "updated_method_b");
		});
		PsiDocumentManager.getInstance(getProject()).commitDocument(firstDocument);
		PsiDocumentManager.getInstance(getProject()).commitDocument(secondDocument);
		cache.setRefreshPausedForTests(false);
		awaitMetric("symbolCatalog.fileRefreshBatches", 1L);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertEquals("Dirty-file refresh не должен пересобирать весь каталог: " + metrics,
				0L, (long) metrics.getOrDefault("symbolCatalog.fullStateMerge", 0L));
		assertEquals("Один dirty-file batch должен переупорядочивать каталог один раз: " + metrics,
				1L, (long) metrics.getOrDefault("symbolCatalog.projectReorder", 0L));
		assertTrue(cache.getFileMethods(firstChangedFile).stream()
				.anyMatch(method -> "updated_method_a".equals(method.name)));
		assertTrue(cache.getFileMethods(secondChangedFile).stream()
				.anyMatch(method -> "updated_method_b".equals(method.name)));
		assertFalse(cache.getFileMethods(firstChangedFile).stream()
				.anyMatch(method -> "changed_method_a".equals(method.name)));
		assertFalse(cache.getFileMethods(secondChangedFile).stream()
				.anyMatch(method -> "changed_method_b".equals(method.name)));
	}


	public void testColdVariableRootPrefixReusesIndexBeforeBackgroundPrewarm() throws Exception {
		createParser3FileInDir(
				"www/lib/root_only.p",
				"@main[]\n$work[task]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		try {
			P3CompletionPerfLog.resetMetrics();
			assertTrue(cache.hasVariableRootNamePrefix("work"));
			assertTrue(cache.hasVariableRootNamePrefix("work"));
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

			assertEquals("Точный root-prefix не должен строить полный variable-root каталог: " + metrics,
					0L, (long) metrics.getOrDefault(
							"stage.P3CompletionSymbolCache.variableRootBuild.calls", 0L));
			assertTrue("Точный root-prefix должен сохранить background root prewarm",
					(Boolean) readField(cache, "variableRootRefreshRequested"));
			assertFalse("Точный root-prefix не должен ставить full catalog refresh",
					(Boolean) readField(cache, "fullRefreshRequested"));
			assertEquals("Повторный root-prefix должен переиспользовать один prefix-index query: " + metrics,
					1L, (long) metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L));
			assertEquals("Точный root-prefix не должен сканировать method/class catalog: " + metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.symbolCatalogBuild", 0L));
		} finally {
			com.intellij.openapi.util.Disposer.dispose(cache);
		}
	}

	public void testRepeatedFileOpenPrewarmIsDebounced() throws Exception {
		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		try {
			java.lang.reflect.Method request = P3CompletionSymbolCache.class
					.getDeclaredMethod("requestFullRefreshAfterFileActivity");
			request.setAccessible(true);
			request.invoke(cache);
			java.util.concurrent.ScheduledFuture<?> first =
					(java.util.concurrent.ScheduledFuture<?>) readField(cache, "scheduledRefresh");
			long firstDeadline = (Long) readField(cache, "scheduledRefreshDeadlineNanos");
			Thread.sleep(10L);
			request.invoke(cache);
			java.util.concurrent.ScheduledFuture<?> second =
					(java.util.concurrent.ScheduledFuture<?>) readField(cache, "scheduledRefresh");
			long secondDeadline = (Long) readField(cache, "scheduledRefreshDeadlineNanos");
			long remainingMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
					secondDeadline - System.nanoTime());

			assertNotSame("Повторное file-open событие должно перенести queued prewarm",
					first, second);
			assertTrue("Старый file-open prewarm должен быть отменён", first.isCancelled());
			assertTrue("Новый deadline должен стать позже прежнего",
					secondDeadline > firstDeadline);
			assertTrue("File-open prewarm должен ждать паузу в активности: "
					+ remainingMs + "ms", remainingMs >= 4_500L);
		} finally {
			Disposer.dispose(cache);
		}
	}

	public void testWarmPositiveAutouseUsesCatalogWithoutScopedQuery() {
		VirtualFile file = createParser3FileInDir(
				"www/lib/autouse.p",
				"@autouse[]\n$result[]\n");
		commitAndWait();
		P3CompletionSymbolCache cache = P3CompletionSymbolCache.getInstance(getProject());
		assertTrue(cache.refreshNow());
		P3CompletionPerfLog.resetMetrics();

		assertTrue(P3MethodIndex.getInstance(getProject())
				.hasTopLevelMethodInFiles("autouse", List.of(file)));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Готовый positive @autouse не должен повторять scoped query: " + metrics,
				0L, (long) metrics.getOrDefault(
						"index.processValuesAutouse.parser3.methods.calls", 0L));
	}

	public void testColdExactMethodAndClassPrefixesDoNotRequestFullCatalog() {
		createParser3FileInDir(
				"www/lib/exact_method.p",
				"@dstop[]\n$result[]\n");
		createParser3FileInDir(
				"www/classes/Widget.p",
				"@CLASS\nWidget\n\n@render[]\n$result[]\n");
		commitAndWait();

		P3CompletionSymbolCache methodCache = new P3CompletionSymbolCache(getProject());
		methodCache.setRefreshPausedForTests(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			assertTrue(methodCache.getMainMethodsForCompletion(
					List.of(), true, "dsto", name -> name.startsWith("dsto")).stream()
					.anyMatch(method -> "dstop".equals(method.name)));
			assertFalse("Exact method prefix не должен требовать full catalog",
					(Boolean) readField(methodCache, "fullRefreshRequested"));
		} catch (Exception exception) {
			throw new RuntimeException(exception);
		} finally {
			Disposer.dispose(methodCache);
		}

		P3CompletionSymbolCache classCache = new P3CompletionSymbolCache(getProject());
		classCache.setRefreshPausedForTests(true);
		try {
			P3CompletionPerfLog.resetMetrics();
			assertTrue(classCache.hasClassNamePrefix("Widg"));
			assertTrue(classCache.getClassesForCompletion(
					List.of(), true, "Widg", name -> name.startsWith("Widg")).stream()
					.anyMatch(descriptor -> "Widget".equals(descriptor.name)));
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertFalse("Exact class prefix не должен требовать full catalog",
					(Boolean) readField(classCache, "fullRefreshRequested"));
			assertEquals("Exact class prefix не должен получать все файлы проекта: " + metrics,
					0L, (long) metrics.getOrDefault("cache.allProjectFiles.miss", 0L));
			assertEquals("Exact class prefix не должен строить scoped/full catalog: " + metrics,
					0L, (long) metrics.getOrDefault(
							"files.scanned.symbolCatalogColdScope", 0L));
			assertTrue("Exact class prefix должен использовать candidate index: " + metrics,
					metrics.getOrDefault(
							"index.getContainingFilesColdPrefix.parser3.files.calls", 0L) >= 1L);
		} catch (Exception exception) {
			throw new RuntimeException(exception);
		} finally {
			Disposer.dispose(classCache);
		}
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private void awaitMetric(@NotNull String name, long minimum) {
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			if (P3CompletionPerfLog.snapshotMetrics().getOrDefault(name, 0L) >= minimum) return;
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				Thread.sleep(10L);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				fail("Ожидание метрики прервано: " + name);
			}
		}
		fail("Не дождались метрики " + name + ": " + P3CompletionPerfLog.snapshotMetrics());
	}

	private void awaitRefreshIdle(@NotNull P3CompletionSymbolCache cache) throws Exception {
		java.lang.reflect.Field scheduledField = P3CompletionSymbolCache.class
				.getDeclaredField("refreshScheduled");
		scheduledField.setAccessible(true);
		java.util.concurrent.atomic.AtomicBoolean scheduled =
				(java.util.concurrent.atomic.AtomicBoolean) scheduledField.get(cache);
		long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			if (!scheduled.get()) return;
			Thread.sleep(10L);
		}
		fail("Не дождались завершения refresh worker: "
				+ P3CompletionPerfLog.snapshotMetrics());
	}

	private @NotNull Object readField(
			@NotNull P3CompletionSymbolCache cache,
			@NotNull String name
	) throws Exception {
		java.lang.reflect.Field field = P3CompletionSymbolCache.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(cache);
	}

	private void assertContains(LookupElement[] elements, String lookupString) {
		assertNotNull(elements);
		assertTrue("Нет completion item " + lookupString + ": "
				+ Arrays.stream(elements).map(LookupElement::getLookupString).toList(),
				Arrays.stream(elements)
						.anyMatch(element -> lookupString.equals(element.getLookupString())));
	}

	private @NotNull LookupElement find(LookupElement[] elements, String lookupString) {
		assertNotNull(elements);
		return Arrays.stream(elements)
				.filter(element -> lookupString.equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Нет completion item " + lookupString));
	}

	private @NotNull P3ResolvedElement resolvedSource(@NotNull LookupElement element) {
		P3ResolvedElement source = element.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull(source);
		return source;
	}

	private @NotNull VirtualFile createExternalLibraryFile(
			@NotNull String fileName,
			@NotNull String text
	) throws IOException {
		Path root = Files.createTempDirectory("parser3-external-methods-");
		externalRoots.add(root);
		Path file = root.resolve(fileName);
		Files.writeString(file, text, StandardCharsets.UTF_8);
		VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
		assertNotNull(virtualFile);
		Path parent = root.getParent();
		assertNotNull(parent);
		PsiTestUtil.addLibrary(
				getTestRootDisposable(),
				getModule(),
				"external-methods-" + externalRoots.size(),
				parent.toString(),
				root.getFileName().toString());
		return virtualFile;
	}

	private @NotNull VirtualFile createProjectBaseParser3File(
			@NotNull String path,
			@NotNull String text
	) {
		VirtualFile baseDir = getProject().getBaseDir();
		assertNotNull(baseDir);
		AtomicReference<VirtualFile> result = new AtomicReference<>();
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
				result.set(file);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		assertNotNull(result.get());
		P3IndexMaintenance.requestParser3FileReindex(
				getProject(), List.of(result.get()), "test project-base method");
		return result.get();
	}

	private void assertCurrentItemIsFirst(LookupElement[] elements) {
		assertNotNull(myFixture.getLookup());
		assertTrue(elements.length > 0);
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
	}
}
