package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3PseudoHashCompletionRegistry;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ValueGraph;
import ru.artlebedev.parser3.index.P3ValueId;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableParser;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

import java.util.Arrays;
import java.util.Map;
import java.util.List;

public final class x47_CurrentMethodBindingIsolationPerformanceTest extends Parser3TestCase {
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
		} finally {
			super.tearDown();
		}
	}

	public void testLocalHashMethodCompletionDoesNotResolveOtherMethodsBindings() {
		configureReport("^res.fo<caret>\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertNoUnrelatedParameterInference(metrics);
	}

	public void testCurrentIteratorValueCompletionDoesNotResolveOtherMethodsBindings() {
		configureReport("^res.foreach[;v]{\n\t$v.ti<caret>\n}\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "title");
		assertNoUnrelatedParameterInference(metrics);
	}

	public void testKnownSharedReceiverTypesDoNotRecursivelyBuildOtherMethodsModels() {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@previous[]\n"
				+ "$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;oldRow]{\n\t$oldRow.extra[value]\n}\n\n"
				+ "@another[]\n"
				+ "$MAIN:tasks[$.one[$.title[value]]]\n"
				+ "^MAIN:tasks.foreach[;oldRow]{\n\t$oldRow.other[value]\n}\n\n"
				+ "@current[]\n$res[$.one[$.title[value]]]\n^res.fo<caret>\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertTrue("Проверка известных типов не должна строить модели предыдущих методов: " + metrics,
				metrics.getOrDefault("currentFile.semanticModel.build", 0L) <= 1L);
	}

	public void testUnknownSharedReceiverTypesDoNotRecursivelyBuildOtherMethodsModels() {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@previous[]\n^MAIN:items.foreach[;oldRow]{\n\t$oldRow.extra[value]\n}\n\n"
				+ "@another[]\n^MAIN:tasks.foreach[;oldRow]{\n\t$oldRow.other[value]\n}\n\n"
				+ "@current[]\n$res[$.one[$.title[value]]]\n^res.fo<caret>\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertTrue("Неизвестный тип общей коллекции не требует структуры чужих методов: " + metrics,
				metrics.getOrDefault("currentFile.semanticModel.build", 0L) <= 1L);
	}

	public void testFreshLocalHashDoesNotResolveUnrelatedSharedReceivers() {
		assertFreshLocalValueSkipsSharedReceivers("^res.fo<caret>\n", "foreach");
	}

	public void testFreshLocalIteratorRowDoesNotResolveUnrelatedSharedReceivers() {
		assertFreshLocalValueSkipsSharedReceivers("^res.foreach[;row]{$row.ti<caret>}\n", "title");
	}

	public void testReusedIteratorValueDoesNotBuildContractsForOtherArguments() {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@previous[]\n$MAIN:tasks[$.one[$.title[value]]]\n"
				+ "^MAIN:tasks.foreach[;oldRow]{$oldRow.extra[value]}\n\n"
				+ "@render[user_id;day;other_day]\n$result[value]\n\n"
				+ "@current[]\n$day[^date::today[]]\n$items[$.one[$.user_id(1)]]\n$res[^hash::create[]]\n"
				+ "^items.foreach[;v]{\n$html[^render[$v.user_id;$day;$day]]\n"
				+ "^if(def $html){$res.[$v.user_id][$.item_id($v.user_id)$.html[$html]]}\n}\n"
				+ "^res.foreach[id;]{$id}[,]\n^res.foreach[;v]{$v.it<caret>}\n");
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertCompletion(elements, "item_id");
		assertEquals("Другая привязка v и аргумент day не относятся к текущей строке: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	private void assertFreshLocalValueSkipsSharedReceivers(String completion, String expected) {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@previous[]\n$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;oldRow]{$oldRow.extra[value]}\n\n"
				+ "@current[]\n$res[$.one[$.title[value]]]\n" + completion);
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertCompletion(elements, expected);
		assertEquals("Независимое локальное значение не требует типов чужих общих коллекций: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testFreshContainerWithSharedChildKeepsEarlierIteratorMutation() {
		assertSharedMutationCompletionAndNavigation("@prepare[][locals]\n"
				+ "$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;v]{$v.extra[value]}\n\n"
				+ "@main[][locals]\n^prepare[]\n$data[$.child[$MAIN:items]]\n"
				+ "^data.child.foreach[;row]{$row.ex<caret>}\n");
	}

	public void testFreshContainerWithMethodReturnedSharedChildKeepsMutation() {
		assertSharedMutationCompletionAndNavigation("@shared[]\n$result[$MAIN:items]\n\n"
				+ "@prepare[][locals]\n$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;v]{$v.extra[value]}\n\n"
				+ "@main[][locals]\n^prepare[]\n$child[^shared[]]\n$data[$.child[$child]]\n"
				+ "^data.child.foreach[;row]{$row.ex<caret>}\n");
	}

	public void testCustomForeachGetterStillEnrichesArgument() {
		configureContent("@CLASS\nTestVisitor\n\n@foreach[key;data]\n$data.extra\n\n"
				+ "@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@GET_worker[]\n$result[^TestVisitor::create[]]\n\n"
				+ "@current[]\n$data[^hash::create[]]\n"
				+ "^self.worker.foreach[unused;$data]\n$data.ex<caret>\n");
		assertCompletion(myFixture.complete(CompletionType.BASIC), "extra");
	}

	public void testParameterContractIdentityDoesNotResolveForeignBindings() {
		assertCallerIdentitySkipsForeignBindings("@current[data][locals]\n");
	}

	public void testOpaqueLocalContractIdentityDoesNotResolveForeignBindings() {
		assertCallerIdentitySkipsForeignBindings("@current[][locals]\n$data[^build_data[]]\n");
	}

	public void testParameterContractSkipsUnrelatedCurrentIteratorTypes() {
		assertCallerIdentitySkipsForeignBindings("@current[data][locals]\n"
				+ "^MAIN:tasks.foreach[;row]{$row.title}\n");
		assertEquals("Связи независимого аргумента не требуют общей типизированной модели файла",
				0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.semanticModel.build", 0L));
	}

	public void testCustomForeachPreservesEarlierNestedArgumentAlias() {
		configureContent("@CLASS\nTestVisitor\n@foreach[key;value;body][locals]\n^body[]\n"
				+ "@CLASS\nTestReport\n@consume[value][locals]\n$value.extra\n"
				+ "@current[][locals]\n$worker[^TestVisitor::create[]]\n"
				+ "$box[$.child[$.title[value]]]\n$data[$box.child]\n"
				+ "^worker.foreach[;box]{^consume[$box.child]}\n$data.ex<caret>\n");
		assertCompletion(myFixture.complete(CompletionType.BASIC), "extra");
	}

	public void testOpaqueLocalResultGraphDoesNotResolveForeignBindings() {
		configureContent("@previous[][locals]\n$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;row]{$row.previous[value]}\n"
				+ "@build_data[][locals]\n$result[$.child[$.title[value]]]\n"
				+ "@current[][locals]\n$data[^build_data[]]\n$data.child.ti<caret>\n");
		P3CompletionPerfLog.resetMetrics();
		assertCompletion(myFixture.complete(CompletionType.BASIC), "title");
		assertEquals("Символический результат локального вызова не связан с чужими итераторами",
				0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testRootContractChecksCandidatePathBeforeUnrelatedIteratorRebind() {
		VirtualFile file = configureContent("@consume[arg][locals]\n$arg.extra\n"
				+ "@main[][locals]\n$data[$.child[$.foo[$.base[value]]]]\n"
				+ "^consume[$data.child.foo]\n$row[$data.child]\n"
				+ "$items[$.one[$.value[value]]]\n^items.foreach[;row]{$row.foo[$.other[value]]}\n$da<caret>\n");
		P3ResolverContext context = new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(),
				List.of(file), P3ResolverContext.Mode.COMPLETION, P3ResolverContext.LookupMode.READ, false)
				.withRootCompletionShapeFastPath(true);
		var result = P3VariableIndex.getInstance(getProject()).resolveChainResult("data", context);
		assertNotNull(result);
		assertNotNull(result.currentShape.hashKeys);
		var child = result.currentShape.hashKeys.get("child");
		assertNotNull(child);
		assertNotNull(child.nestedKeys);
		var field = child.nestedKeys.get("foo");
		assertNotNull(field);
		assertNotNull(field.nestedKeys);
		assertTrue("Контракт вызова сохраняется после перепривязки row: " + field.nestedKeys.keySet(),
				field.nestedKeys.containsKey("extra"));
	}

	public void testLocalSemanticModelReuseKeepsWritesAtEachOffset() {
		String content = "@main[][locals]\n$data[$.child[$.before[value]]]\n$marker\n"
				+ "$data.child.after[value]\n$end<caret>\n";
		VirtualFile file = configureContent(content);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3CompletionPerfLog.resetMetrics();
		index.withSharedResolveCache(() -> {
			P3ResolverContext beforeContext = new P3ResolverContext(getProject(), file, content.indexOf("$marker"),
					List.of(file), P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
			var before = index.resolveChainResult("data.child", beforeContext);
			assertNotNull(before);
			assertTrue(before.currentShape.hashKeys.containsKey("before"));
			assertFalse(before.currentShape.hashKeys.containsKey("after"));
			P3ResolverContext afterContext = new P3ResolverContext(getProject(), file, content.indexOf("$end"),
					List.of(file), P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
			var after = index.resolveChainResult("data.child", afterContext);
			assertNotNull(after);
			assertTrue(after.currentShape.hashKeys.containsKey("after"));
			assertTrue(after.currentShape.hashKeys.containsKey("before"));
			P3ResolverContext endContext = new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(),
					List.of(file), P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
			var end = index.resolveChainResult("data.child", endContext);
			assertNotNull(end);
			assertTrue(end.currentShape.hashKeys.containsKey("after"));
			return null;
		});
		assertTrue("Локальная модель без новых iterator-привязок переиспользуется между offset-ами: "
				+ P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.semanticModel.build", 0L),
				P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.semanticModel.build", 0L) <= 1L);
		assertTrue("Смена offset не должна заново хешировать и искать тот же полный текст файла",
				P3CompletionPerfLog.snapshotMetrics().getOrDefault("cache.currentFileParse.crossRequestHit", 0L) <= 1L);
	}

	public void testParameterDocumentationTypeDoesNotInferAllMethodResults() {
		configureContent("@previous[]\n$result[$.title[value]]\n"
				+ "####################\n# $data(hash) Тестовый параметр\n####################\n"
				+ "@current[data][locals]\n^data.fo<caret>\n");
		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () ->
				myFixture.getEditor().getDocument().insertString(myFixture.getCaretOffset() - "^data.fo".length(), "$other[1]\n"));
		P3CompletionPerfLog.resetMetrics();
		var variables = P3VariableIndex.getInstance(getProject()).getVisibleVariablesForRootCompletion(
				ru.artlebedev.parser3.visibility.P3VariableScopeContext.forCurrentFileOnly(
						getProject(), myFixture.getFile().getVirtualFile(), myFixture.getCaretOffset()));
		var parameter = variables.stream().filter(variable -> variable.cleanName.equals("data")).findFirst().orElseThrow();
		assertTrue(parameter.isMethodParam);
		assertEquals("hash", parameter.className);
		assertEquals("Тип параметра из документации не требует результатов остальных методов",
				0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("methodResult.calls", 0L));
		assertCompletion(myFixture.complete(CompletionType.BASIC), "foreach");
	}

	public void testCodeJunctionArgumentDoesNotAliasItsOutputVariable() {
		VirtualFile file = configureContent("@consume[arg][locals]\n$arg.extra\n"
				+ "@main[][locals]\n$data[$.title[value]]\n^consume{$data}\n$da<caret>\n");
		P3ResolverContext context = new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(), List.of(file),
				P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
		var result = P3VariableIndex.getInstance(getProject()).resolveChainResult("data", context);
		assertNotNull(result);
		assertNotNull(result.currentShape.hashKeys);
		assertTrue(result.currentShape.hashKeys.containsKey("title"));
		assertFalse("Тело junction не является переданным по ссылке хешем",
				result.currentShape.hashKeys.containsKey("extra"));
	}

	private void assertCallerIdentitySkipsForeignBindings(String currentDeclaration) {
		configureContent("@previous[][locals]\n$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;row]{$row.previous[value]}\n\n"
				+ "@consume[value][locals]\n$value.extra\n\n"
				+ "@build_data[][locals]\n$result[^hash::create[]]\n\n"
				+ currentDeclaration + "^consume[$data]\n$data.ex<caret>\n");
		P3CompletionPerfLog.resetMetrics();
		assertCompletion(myFixture.complete(CompletionType.BASIC), "extra");
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("Сравнение identity аргумента не требует типов итераторов другого метода: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testCustomForeachKeepsExplicitAliasedShape() {
		configureContent("@CLASS\nTestVisitor\n\n@foreach[key;value;body][locals]\n^body[]\n\n"
				+ "@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@consume[data]\n$data.extra\n\n"
				+ "@current[]\n$worker[^TestVisitor::create[]]\n$res[$.extra[value]]\n$v[$res]\n"
				+ "^worker.foreach[;v]{^consume[$v]}\n$res.ex<caret>\n");
		P3CompletionPerfLog.resetMetrics();
		assertCompletion(myFixture.complete(CompletionType.BASIC), "extra");
	}

	public void testClassOnlyCacheKeepsFullGlobalShapeForAllAliases() {
		String content = "@main[]\n$MAIN:data[$.title[value]]\n$alias[$MAIN:data]\n"
				+ "$alias.extra[value]\n$data.ex<caret>\n";
		VirtualFile file = configureContent(content);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolverContext context = new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(),
				List.of(file), P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
		for (String root : List.of("data", "MAIN:data", "self.data")) {
			var partial = index.resolveChainResult(root, context.withClassOnly(true));
			assertNotNull("Тип должен определяться: " + root, partial);
			assertEquals("hash", partial.currentShape.className);
			var full = index.resolveChainResult(root, context.withClassOnly(false));
			assertNotNull("Полный shape не должен теряться: " + root, full);
			assertNotNull("Полный запрос не должен получать сокращённый результат без occurrence: " + root,
					full.currentOccurrence);
			var navigation = index.resolveChainResult(root + ".title", new P3ResolverContext(getProject(), file,
					myFixture.getCaretOffset(), List.of(file), P3ResolverContext.Mode.NAVIGATION, P3ResolverContext.LookupMode.READ, false));
			assertNotNull("Вложенный ключ должен резолвиться: " + root, navigation);
			assertEquals("Навигация должна сохранять источник: " + root,
					content.indexOf("$.title") + "$.".length(), navigation.navigationOffset);
		}
	}

	public void testUnusedParameterDoesNotPreventLocalTreeProof() {
		assertLocalTreeProof("@current[unused][locals]\n$res[$.title[value]]\n", true);
	}

	public void testParameterChildIsNotAnIndependentLocalTree() {
		assertLocalTreeProof("@current[items][locals]\n$res[$.child[$items]]\n", false);
	}

	public void testUnresolvedChildIsNotAnIndependentLocalTree() {
		assertLocalTreeProof("@current[][locals]\n$res[$.child[$missing]]\n", false);
	}

	private void assertLocalTreeProof(String content, boolean expected) {
		var classes = Parser3ClassUtils.findClassBoundaries(content);
		var methods = Parser3ClassUtils.findMethodBoundaries(content, classes);
		var parsed = P3VariableParser.parseWithOperations(content, classes, methods);
		P3ValueGraph graph = P3ValueGraph.fromOperations(parsed.operations,
				P3VariableFileIndex.buildOccurrencesFromOperations(parsed.operations, parsed.variables, null), content.length(), methods);
		P3ValueId value = graph.knownValueIdAt("$res", null, "current", true, content.length());
		assertNotNull(value);
		assertEquals("Доказательство должно учитывать весь источник дочерних значений", expected,
				graph.hasOnlyLocalValueTree(value, null, "current", content.length(), methods.get(0).parameterNames));
	}

	public void testBuiltinArgumentsDoNotBuildCallerContractValueGraph() {
		assertScalarCompletionWithoutSemanticModel("@previous[]\n"
				+ "$MAIN:items[$.one[$.title[value]]]\n"
				+ "^MAIN:items.foreach[;oldRow]{$oldRow.extra[value]}\n\n"
				+ "@current[]\n$text[value]\n"
				+ "$parsed[^json:parse[$text]]\n^return[$text]\n^text.tr<caret>\n");
	}

	public void testOtherMethodArgumentsDoNotBuildCallerContractValueGraph() {
		assertScalarCompletionWithoutSemanticModel("@consume[data]\n$data.title\n\n"
				+ "@previous[]\n$data[$.title[value]]\n^consume[$data]\n\n"
				+ "@current[]\n$text[value]\n^text.tr<caret>\n");
	}

	public void testEndedIteratorArgumentsDoNotBuildCallerContractValueGraph() {
		assertScalarCompletionWithoutSemanticModel("@consume[data]\n$data.title\n\n"
				+ "@current[]\n$items[$.one[$.title[value]]]\n"
				+ "^items.foreach[;row]{^consume[$row]}\n"
				+ "$text[value]\n^text.tr<caret>\n");
	}

	private void assertScalarCompletionWithoutSemanticModel(String methods) {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n" + methods);
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "trim");
		assertEquals("Неприменимые аргументы не должны требовать граф значений: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.semanticModel.build", 0L));
	}

	public void testNestedLocalReceiverDoesNotResolveOtherMethodsParameters() {
		configureReport("^res.fo<caret>\n", "data.children");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertNoUnrelatedParameterInference(metrics);
		assertEquals("Независимый вложенный receiver другого метода не должен резолвиться: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testNestedParsedDataReceiverDoesNotResolveOtherMethodsBindings() {
		configureContent("@CLASS\nTestReport\n\n@OPTIONS\nlocals\n\n"
				+ "@previous[]\n"
				+ "$data[^file::load[text;items.json]]\n"
				+ "$data[^json:parse[$data.text]]\n"
				+ "^data.list.foreach[;oldRow]{\n\t$oldRow.extra[value]\n}\n\n"
				+ "@current[]\n$res[^hash::create[]]\n^res.fo<caret>\n");
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertEquals("Локальные данные из другого метода не должны резолвиться: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testExplicitLocalsNestedReceiverDoesNotResolveOtherMethodsBindings() {
		configureReport("^res.fo<caret>\n", "data.children", true);
		P3CompletionPerfLog.resetMetrics();

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertCompletion(elements, "foreach");
		assertEquals("Явный locals не должен вызывать повторный резолв чужого receiver-а: " + metrics,
				0L, (long) metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L));
	}

	public void testUnconfiguredArgumentContextDoesNotResolveReceiver() {
		VirtualFile file = configureReport("^res.foreach[;va<caret>]{}\n");
		P3CompletionPerfLog.resetMetrics();

		boolean context = P3PseudoHashCompletionRegistry.isParamTextContext(
				getProject(), file, myFixture.getEditor().getDocument().getText(), myFixture.getCaretOffset());
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertFalse("У foreach нет настроенных текстовых значений аргументов", context);
		assertEquals("Проверка незарегистрированного контекста не должна запрашивать переменные: " + metrics,
				0L, (long) metrics.getOrDefault("cache.visibleVariables.miss", 0L));
	}

	public void testEarlierMethodSharedIteratorMutationKeepsCompletionAndNavigation() {
		assertSharedIteratorMutation("", "MAIN:items");
	}

	public void testEarlierMethodSharedAliasIteratorMutationKeepsCompletionAndNavigation() {
		assertSharedIteratorMutation("$collection[$MAIN:items]\n", "collection");
	}

	public void testEarlierMethodReassignedSharedAliasKeepsMutation() {
		assertSharedIteratorMutation("$collection[$MAIN:items]\n", "collection",
				"$collection[^hash::create[]]\n");
	}

	public void testEarlierMethodGetterAliasMutationKeepsCompletionAndNavigation() {
		assertSharedMutationCompletionAndNavigation("@CLASS\nTestSharedReport\n\n"
				+ "@OPTIONS\nlocals\n\n"
				+ "@GET_items[]\n$result[$self.storage]\n\n"
				+ "@prepare[]\n"
				+ "$self.storage[$.one[$.title[value]]]\n"
				+ "$collection[$self.items]\n"
				+ "^collection.foreach[;v]{\n\t$v.extra[value]\n}\n\n"
				+ "@current[]\n^self.prepare[]\n"
				+ "^self.items.foreach[;row]{\n\t$row.ex<caret>\n}\n");
	}

	public void testEarlierMethodNestedSharedAliasMutationKeepsCompletionAndNavigation() {
		assertSharedMutationCompletionAndNavigation("@make[]\n"
				+ "$result[$.children[$.one[$.title[value]]]]\n\n"
				+ "@prepare[][locals]\n$MAIN:items[^make[]]\n"
				+ "$collection[$MAIN:items]\n"
				+ "^collection.children.foreach[;v]{\n\t$v.extra[value]\n}\n\n"
				+ "@main[]\n^prepare[]\n"
				+ "^MAIN:items.children.foreach[;row]{\n\t$row.ex<caret>\n}\n");
	}

	public void testEarlierMethodParameterAliasMutationKeepsCompletionAndNavigation() {
		assertSharedMutationCompletionAndNavigation("@prepare[items][locals]\n"
				+ "$collection[$items]\n"
				+ "^collection.foreach[;v]{\n\t$v.extra[value]\n}\n\n"
				+ "@main[]\n$MAIN:items[$.one[$.title[value]]]\n"
				+ "^prepare[$MAIN:items]\n"
				+ "^MAIN:items.foreach[;row]{\n\t$row.ex<caret>\n}\n");
	}

	public void testEarlierMethodNestedAliasReassignedAfterMutationKeepsSource() {
		assertSharedMutationCompletionAndNavigation("@make[]\n"
				+ "$result[$.children[$.one[$.title[value]]]]\n\n"
				+ "@prepare[][locals]\n$MAIN:items[^make[]]\n"
				+ "$collection[$MAIN:items]\n"
				+ "^collection.children.foreach[;v]{\n\t$v.extra[value]\n}\n"
				+ "$collection[^hash::create[]]\n\n"
				+ "@main[]\n^prepare[]\n"
				+ "^MAIN:items.children.foreach[;row]{\n\t$row.ex<caret>\n}\n");
	}

	public void testLocalContainerWithSharedChildIsNotConsideredIndependent() {
		assertSharedChildIsNotIndependent("children");
	}

	public void testLocalContainerWithBracketSharedChildIsNotConsideredIndependent() {
		assertSharedChildIsNotIndependent("[children]");
	}

	private void assertSharedChildIsNotIndependent(String assignmentKey) {
		String content = "@prepare[][locals]\n"
				+ "$MAIN:items[$.one[$.title[value]]]\n"
				+ "$collection[^hash::create[]]\n"
				+ "$collection." + assignmentKey + "[$MAIN:items]\n"
				+ "^collection.children.foreach[;v]{\n\t$v.extra[value]\n}\n\n"
				+ "@main[]\n^prepare[]\n"
				+ "^MAIN:items.foreach[;row]{\n\t$row.extra\n}\n";
		var classBoundaries = Parser3ClassUtils.findClassBoundaries(content);
		var methodBoundaries = Parser3ClassUtils.findMethodBoundaries(content, classBoundaries);
		var parsed = P3VariableParser.parseWithOperations(content, classBoundaries, methodBoundaries);
		P3ValueGraph graph = P3ValueGraph.fromOperations(parsed.operations,
				P3VariableFileIndex.buildOccurrencesFromOperations(parsed.operations, parsed.variables, null),
				content.length(), methodBoundaries);
		P3ValueId receiver = graph.knownValueIdAt("$collection.children", null, "prepare", true,
				content.indexOf("^collection.children"));
		assertNotNull("Вложенная ссылка должна иметь известное значение", receiver);
		assertFalse("Локальный контейнер не делает общий дочерний hash независимым",
				graph.hasOnlyLocalRuntimeAliases(receiver));
	}

	private void assertSharedIteratorMutation(String alias, String receiver) {
		assertSharedIteratorMutation(alias, receiver, "");
	}

	private void assertSharedIteratorMutation(String alias, String receiver, String afterBinding) {
		String content = "@prepare[][locals]\n"
				+ "$MAIN:items[$.one[$.title[value]]]\n"
				+ alias
				+ "^" + receiver + ".foreach[;v]{\n\t$v.extra[value]\n}\n"
				+ afterBinding + "\n"
				+ "@main[]\n"
				+ "^prepare[]\n"
				+ "^MAIN:items.foreach[;row]{\n\t$row.ex<caret>\n}\n";
		assertSharedMutationCompletionAndNavigation(content);
	}

	private void assertSharedMutationCompletionAndNavigation(String content) {
		configureContent(content);

		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		assertCompletion(elements, "extra");
		LookupElement item = Arrays.stream(elements)
				.filter(element -> element.getLookupString().equals("extra"))
				.findFirst().orElseThrow();
		P3ResolvedElement resolved = item.getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull("Lookup должен хранить общий результат resolver-а", resolved);
		assertTrue("Добавленное поле должно иметь источник навигации", resolved.hasNavigationTarget);
		assertEquals("Поле должно вести к мутации в prepare",
				content.indexOf("$v.extra") + "$v.".length(), resolved.navigationOffset);
	}

	private VirtualFile configureReport(String completionLine) {
		return configureReport(completionLine, "data");
	}

	private VirtualFile configureReport(String completionLine, String previousReceiver) {
		return configureReport(completionLine, previousReceiver, false);
	}

	private VirtualFile configureReport(String completionLine, String previousReceiver, boolean explicitLocals) {
		String content = "@CLASS\nTestReport\n\n"
				+ "@OPTIONS\nlocals\n\n"
				+ "@previous[data]" + (explicitLocals ? "[locals]" : "") + "\n"
				+ "^" + previousReceiver + ".foreach[;oldRow]{\n\t$oldRow.unrelated[value]\n}\n\n"
				+ "@current[]\n"
				+ "$items[$.0[$.user_id(1)]]\n"
				+ "$res[^hash::create[]]\n"
				+ "^items.foreach[;v]{\n"
				+ "\t$res.[$v.user_id][$.user_id[$v.user_id]$.title[value]]\n"
				+ "}\n"
				+ completionLine;
		return configureContent(content);
	}

	private VirtualFile configureContent(String content) {
		int caretOffset = content.indexOf("<caret>");
		VirtualFile file = createParser3FileInDir("www/report.p", content.replace("<caret>", ""));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
		return file;
	}

	private void assertNoUnrelatedParameterInference(Map<String, Long> metrics) {
		assertEquals("Локальное значение не должно вычислять параметр data другого метода: " + metrics,
				0L, (long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
	}

	private void assertCompletion(LookupElement[] elements, String prefix) {
		assertNotNull("Popup должен содержать варианты", elements);
		assertTrue("Ожидается вариант " + prefix + ": " + Arrays.toString(elements),
				Arrays.stream(elements).anyMatch(item -> item.getLookupString().startsWith(prefix)));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup должен быть открыт", lookup);
		assertNotNull("Первый пункт должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбран должен быть первый пункт списка", elements[0], lookup.getCurrentItem());
	}
}
