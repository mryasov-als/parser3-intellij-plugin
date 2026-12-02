package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Обезличенное воспроизведение трёх задержек: корень, ключи хеша и свойства объекта.
 * Сохранены цепочки параметр → вложенная коллекция → iterator → конструктор → свойство.
 */
public final class x49_NestedSourceCompletionPerformanceTest extends Parser3TestCase {

	private static final String REPORT = """
			@CLASS
			TestReport
			@OPTIONS
			locals
			@auto[]
			$self.sections[$.title[$.required(true) $.name[value]]]
			@create[data]
			$self.storage[$.json[^hash::create[]]]
			^if(def $data){$self.json[$data]}
			@SET_json[data]
			$res[$data]
			^if($data is 'string'){
				$f[^file::load[text;$data]]
				$res[^json:parse[^taint[as-is][$f.text]]]
			}
			$self.storage.json[$res]
			@GET_json[]
			$result[$self.storage.json]
			@GET_hasSections[]
			$result($self.json.report && $self.json.report.sections)
			@GET_formattedSections[]
			$result[$self.json.report.sections]
			""";

	private static final String METHODS = """
			@USE
			/classes/TestReport.p

			@enrich_item[item][locals]
			$result[$item]
			^if(!$item){^return[$result]}
			$item.description[^item_text[$item]]
			$item.hasText(0)
			$item.canEdit(false)
			^item.delete[sections]
			^if(def $item.description && $item.description ne ''){
				$checked_text[^item.description.trim[]]
				$item.hasText(1)
				^if($checked_text eq 'none' || $checked_text eq 'NONE'){$item.hasText(0)}
				^if($checked_text eq 'empty' || $checked_text eq 'EMPTY'){$item.hasText(0)}
			}
			$first[$item.items.0]
			^if($item.hasText && $first.files){
				^first.files.foreach[k;v]{
					^if(def $v.sourcePath && -f $v.sourcePath){
						$report[^TestReport::create[$v.sourcePath]]
						$item.sourcePath[$v.sourcePath]
						^if($report.hasSections){
							$item.sections[$report.formattedSections]
							$item.canEdit($MAIN:can_edit)
							^if(!$item.canEdit){
								$owner[^item.members.select[;member]($member.is_owner)]
								$owner[^owner.at[first]]
								$item.canEdit(def $MAIN:test_user && $owner.user_id eq $MAIN:test_user)
							}
						}
					}
				}
			}

			@item_text[item][locals]
			$result[]
			$first[$item.items.0]
			^if(!$first){^return[$result]}
			^first.files.foreach[;f]{
				^if(!def $result && $f.hasText){$result[^read_text[$f.textPath]]}
				^if((!def $result || $result eq '') && $f.hasSource){$result[^read_text[$f.sourcePath]]}
			}

			@read_text[path]
			$result[value]

			@get_item[]
			$result[
				$.item_id(1)
				$.items[$.0[$.files[$.0[$.sourcePath[test.json] $.hasText(true) $.hasSource(true) $.textPath[test.txt]]]]
				$.members[$.0[$.user_id(1) $.is_owner(true)]]
			]

			@save_item[]
			$item[^get_item[]]
			^enrich_item[$item]
			^save_sections[$item;$.title[value]]

			@save_sections[item;json][locals]
			%s
			$report[^TestReport::create[$item.sourcePath]]
			%s
			""";

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		createParser3FileInDir("www/classes/TestReport.p", REPORT);
		// Инициализация тестовой IDE не входит в замер нового семантического кейса.
		myFixture.configureByText(Parser3FileType.INSTANCE, "@main[]\n$text[value]\n$te<caret>\n");
		myFixture.complete(CompletionType.BASIC);
		LookupManager.getInstance(getProject()).hideActiveLookup();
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

	public void testRootPrefixKeepsCompleteItemWithoutExpandingUnrelatedSources() {
		Map<String, Long> metrics = assertCompletion("$it<caret>", "", "item.");
		assertBoundedSourceResolution(metrics);
	}

	public void testHashKeysDoNotExpandEveryParentSibling() {
		Map<String, Long> metrics = assertCompletion("$item.<caret>", "", "items.");
		assertBoundedSourceResolution(metrics);
	}

	private void assertBoundedSourceResolution(Map<String, Long> metrics) {
		assertTrue("Для выбранной цепочки не нужны повторные запросы всех соседних полей: "
						+ metrics.getOrDefault("resolve.calls", 0L),
				metrics.getOrDefault("resolve.calls", 0L) <= 110L);
	}

	public void testClassPropertiesDoNotExpandEveryConstructorArgumentSibling() {
		Map<String, Long> metrics = assertCompletion("", "$report.<caret>", "sections.");
		assertEquals("Свойство с getter-ом не требует анализа аргумента перекрытого присваивания",
				0L, (long) metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
	}

	public void testKnownRootTypeDoesNotBuildPreviousMethodModelsAndKeepsFullShape() {
		String content = "@previous[items][locals]\n"
				+ "$first[$items.children.0]\n^first.files.foreach[;row]{$row.extra[value]}\n\n"
				+ "@main[]\n$MAIN:data[$.title[value] $.nested[$.title[value]]]\n$MAIN:data.extra[value]\n$data\n";
		VirtualFile file = createParser3FileInDir("www/known_type.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolverContext context = new P3ResolverContext(getProject(), file, content.length(), List.of(file),
				P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ, false);
		for (String root : List.of("data", "MAIN:data", "self.data")) {
			P3CompletionPerfLog.resetMetrics();
			var probe = index.resolveChainResult(root, context.withClassOnly(true));
			assertNotNull("Должен определиться тип " + root, probe);
			assertEquals("hash", probe.currentShape.className);
			assertEquals("Известный тип корня не требует семантики предыдущих методов: " + root,
					0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.semanticModel.build", 0L));
			P3CompletionPerfLog.resetMetrics();
			var nestedProbe = index.resolveChainResult(root + ".nested", context.withClassOnly(true));
			assertNotNull(nestedProbe);
			assertEquals("hash", nestedProbe.currentShape.className);
			assertEquals("Известный тип вложенного ключа не требует моделей предыдущих методов: " + root,
					0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("currentFile.semanticModel.build", 0L));
			var full = index.resolveChainResult(root, context.withClassOnly(false));
			assertNotNull("Полный shape должен определиться после короткого запроса: " + root, full);
			assertNotNull(full.currentShape.hashKeys);
			assertTrue(full.currentShape.hashKeys.containsKey("title"));
			assertTrue(full.currentShape.hashKeys.containsKey("extra"));
		}
	}

	public void testHashSourceParityForMainSelfAndCaretForms() {
		for (boolean explicitValue : List.of(false, true)) {
			for (String receiver : List.of("$data.", "$MAIN:data.", "$self.data.",
					"^data.", "^MAIN:data.", "^self.data.")) {
				LookupManager.getInstance(getProject()).hideActiveLookup();
				String content = "@main[]\n$data.nested.title\n"
						+ (explicitValue ? "$data[$.nested[$.title[value]]]\n" : "")
						+ receiver + "<caret>\n";
				VirtualFile file = replaceParser3FileInDir("www/parity.p", content);
				PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
				IndexingTestUtil.waitUntilIndexesAreReady(getProject());
				myFixture.configureFromExistingVirtualFile(file);
				LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
				assertNotNull("Read-chain должен помогать completion: " + receiver, elements);
				List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
				assertEquals("Ключ не должен дублироваться: " + names, 1, Collections.frequency(names, "nested."));
				assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
				if (!explicitValue) continue;
				P3VariableIndex index = P3VariableIndex.getInstance(getProject());
				for (String root : List.of("data", "MAIN:data", "self.data")) {
					var navigation = index.resolveChainResult(root + ".nested.title", new P3ResolverContext(getProject(),
							file, myFixture.getCaretOffset(), List.of(file), P3ResolverContext.Mode.NAVIGATION,
							P3ResolverContext.LookupMode.READ, false));
					assertNotNull("Источник ключа должен сохраниться: " + root, navigation);
					assertEquals("Синтетическое чтение не должно вытеснять реальный ключ: " + root,
							myFixture.getFile().getText().indexOf("$.title") + 2, navigation.navigationOffset);
				}
			}
		}
	}

	public void testGetterStillWinsOverAssignedFieldWithoutDuplicates() {
		assertCompletion("", "$report.<caret>", "sections.");
		List<String> names = Arrays.stream(myFixture.getLookupElements()).map(LookupElement::getLookupString).toList();
		assertEquals("Getter должен остаться одним элементом", 1,
				Collections.frequency(names, "json") + Collections.frequency(names, "json."));
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		var result = index.resolveChainResult("report.json", new P3ResolverContext(getProject(),
				myFixture.getFile().getVirtualFile(), myFixture.getCaretOffset(),
				List.of(myFixture.getFile().getVirtualFile()), P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ, false));
		assertNotNull("Getter должен оставаться источником навигации", result);
		assertEquals("TestReport.p", result.navigationFile.getName());
		assertTrue("Навигация должна вести к getter-у, а не к присваиванию параметра",
				result.navigationOffset >= REPORT.indexOf("@GET_json")
						&& result.navigationOffset < REPORT.indexOf("@GET_hasSections"));
	}

	public void testEmptyClassPopupKeepsCompleteItemsAfterFirstPrefixCharacter() {
		assertCompletion("", "$report.<caret>", "sections.");
		myFixture.type('s');
		com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После первого символа popup должен остаться открыт", elements);
		assertTrue("Частичный prefix должен сохранять полную форму свойства",
				Arrays.stream(elements).anyMatch(element -> "sections.".equals(element.getLookupString())));
		assertNotNull("Первый элемент должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testThreeRoutesOnThousandFilesStayWithinHalfSecond() {
		ApplicationManager.getApplication().runWriteAction(() -> {
			for (int i = 0; i < 1000; i++) {
				createParser3FileInDir("www/classes/TestExtra" + i + ".p",
						"@CLASS\nTestExtra" + i + "\n@create[]\n$self.title[value]\n");
			}
			createParser3FileInDir("www/auto.p", "@autouse[name]\n^use[/classes/$name.p]\n");
		});
		assertCompletion("$it<caret>", "", "item.");
		assertCompletion("$item.<caret>", "", "items.");
		assertCompletion("", "$report.<caret>", "sections.");
	}

	public void testPartialParameterKeyDoesNotResolveUnrelatedArgumentFields() {
		for (String source : List.of("$.title[value]", "$knownHash", "^build_child[]")) {
			for (String receiver : List.of("$data.ch<caret>", "^data.ch<caret>")) {
				configureParameterChildCompletion(source, receiver);
				P3CompletionPerfLog.resetMetrics();
				LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
				Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
				assertNotNull(elements);
				assertTrue("Структура ключа должна быть полной уже по частичному имени: " + source + " " + receiver
								+ Arrays.stream(elements).map(LookupElement::getLookupString).toList(),
						Arrays.stream(elements).anyMatch(element -> "child.".equals(element.getLookupString())));
				assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
				assertTrue("Подсказка одного ключа не должна разрешать 12 соседних источников: " + source + " " + receiver + " " + metrics,
						metrics.getOrDefault("resolve.calls", 0L) <= 8L);
			}
		}
	}

	public void testEmptyParameterPopupResolvesHashSourceAfterFirstPrefixCharacter() {
		for (String source : List.of("$knownHash", "^build_child[]")) {
			for (String receiver : List.of("$data.<caret>", "^data.<caret>")) {
				configureParameterChildCompletion(source, receiver);
				LookupElement[] initial = myFixture.complete(CompletionType.BASIC);
				assertNotNull(initial);
				assertEquals(initial[0], myFixture.getLookup().getCurrentItem());
				myFixture.type('c');
				com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
				LookupElement[] elements = myFixture.getLookupElements();
				assertNotNull("После первого символа popup должен остаться открыт", elements);
				assertTrue("Первый символ должен дать полную структуру child: " + source + " " + receiver,
						Arrays.stream(elements).anyMatch(element -> "child.".equals(element.getLookupString())));
				assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
			}
		}
	}

	public void testNestedParameterCompletionKeepsOverlappingCallSources() {
		for (boolean wrapped : List.of(false, true)) {
			for (String sigil : List.of("$", "^")) {
				LookupManager.getInstance(getProject()).hideActiveLookup();
				String first = "$.client[$one]";
				String second = "$.client[$two]";
				String chain = wrapped ? "data.wrapper.client" : "data.client";
				String content = "@main[]\n$one.fake.value\n$one[$.first[$.name[value]]]\n"
						+ "$two[$.second[$.item_id[1]]]\n"
						+ "^consume[" + (wrapped ? "$.wrapper[" + first + "]" : first) + "]\n"
						+ "^consume[" + (wrapped ? "$.wrapper[" + second + "]" : second) + "]\n"
						+ "@consume[data][locals]\n" + sigil + chain + ".<caret>\n";
				VirtualFile file = replaceParser3FileInDir("www/overlapping_parameter_sources.p", content);
				PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
				IndexingTestUtil.waitUntilIndexesAreReady(getProject());
				myFixture.configureFromExistingVirtualFile(file);
				LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
				assertNotNull(elements);
				List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
				assertEquals("Первый источник должен сохраняться: " + names, 1, Collections.frequency(names, "first."));
				assertEquals("Второй источник должен сохраняться: " + names, 1, Collections.frequency(names, "second."));
				assertFalse("Реальное значение не должно заменяться synthetic read-chain: " + names, names.contains("fake."));
				assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
				var navigation = P3VariableIndex.getInstance(getProject()).resolveChainResult(chain + ".first",
						new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(), List.of(file),
								P3ResolverContext.Mode.NAVIGATION, P3ResolverContext.LookupMode.READ));
				assertNotNull(navigation);
				assertEquals(file, navigation.navigationFile);
				assertTrue("Навигация должна сохранять определение первого источника",
						navigation.navigationOffset >= content.indexOf("$.first")
								&& navigation.navigationOffset < content.indexOf("$two"));
			}
		}
	}

	public void testParameterAliasKeepsOverlappingCallSources() {
		assertParameterSourceUnion("$.client[$one]", "$.client[$two]",
				"$alias[$data]\n$alias.client.<caret>");
	}

	public void testParameterDemandKeepsCurrentMethodCallSources() {
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		VirtualFile unrelated = createParser3FileInDir("www/unrelated_parameter_method.p",
				"@main[]\n^consume[$.client[$.first[$.name[value]] $.wrong[$.name[value]]]]\n@consume[data][locals]\n");
		for (String sigil : List.of("$", "^")) {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			String content = "@main[]\n^consume[$.client[$.first[$.name[value]]]]\n"
					+ "^consume[$.client[$.second[$.item_id[1]]]]\n@consume[data][locals]\n"
					+ sigil + "data.client.<caret>\n";
			VirtualFile file = replaceParser3FileInDir("www/current_parameter_method.p", content);
			PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
			IndexingTestUtil.waitUntilIndexesAreReady(getProject());
			myFixture.configureFromExistingVirtualFile(file);
			LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
			assertNotNull(elements);
			List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
			assertEquals(1, Collections.frequency(names, "first."));
			assertEquals(1, Collections.frequency(names, "second."));
			assertFalse("Одноимённый метод другого файла не должен подменять входной shape: " + names, names.contains("wrong."));
			assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
			var navigation = P3VariableIndex.getInstance(getProject()).resolveChainResult("data.client.first",
					new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(), List.of(file, unrelated),
							P3ResolverContext.Mode.NAVIGATION, P3ResolverContext.LookupMode.READ));
			assertNotNull(navigation);
			assertEquals(file, navigation.navigationFile);
			assertEquals(content.indexOf("$.first") + 2, navigation.navigationOffset);
		}
	}

	public void testConditionalParameterShapeWinsAfterTypedCallSiteEnrichment() throws Exception {
		for (int calls : List.of(1, 2)) {
			String content = "@main[]\n^consume[$.client[value];1]\n"
					+ (calls == 2 ? "^consume[$.client[value];0]\n" : "")
					+ "@consume[data;flag]\n^if($flag){$data[$.client[$.name[value]]]}\n<caret>\n";
			VirtualFile file = replaceParser3FileInDir("www/conditional_parameter_shape.p", content);
			PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
			IndexingTestUtil.waitUntilIndexesAreReady(getProject());
			myFixture.configureFromExistingVirtualFile(file);
			P3VariableIndex index = P3VariableIndex.getInstance(getProject());
			var parameter = index.getVisibleVariables(List.of(file), file, myFixture.getCaretOffset()).stream()
					.filter(variable -> "data".equals(variable.cleanName)).findFirst().orElseThrow();
			assertTrue("Исходный параметр должен сохранять признак условной записи", parameter.isConditional);
			var enrich = P3VariableIndex.class.getDeclaredMethod("enrichMethodParamCallSiteShape",
					P3VariableIndex.VisibleVariable.class, List.class, VirtualFile.class, int.class, boolean.class);
			enrich.setAccessible(true);
			var enriched = (P3VariableIndex.VisibleVariable) enrich.invoke(index, parameter,
					List.of(file), file, myFixture.getCaretOffset(), true);
			assertTrue("Обогащение типа не должно терять признак условной записи", enriched.isConditional);
			var context = new P3ResolverContext(getProject(), file, myFixture.getCaretOffset(), List.of(file),
					P3ResolverContext.Mode.TYPE_INFERENCE, P3ResolverContext.LookupMode.READ)
					.withCompletionItemsRequired(false).withClassOnly(true);
			var result = index.resolveChainResult("data.client", context);
			assertNotNull(result);
			assertEquals("Локальный conditional shape должен сохранять приоритет после входного: " + calls,
					"hash", result.currentShape.className);
		}
	}

	public void testParameterDynamicAndForeachKeepDisjointCallSources() {
		assertParameterSourceUnion("$.one[$one]", "$.two[$two]", "$key[value]\n$data.[$key].<caret>");
		assertParameterSourceUnion("$.one[$one]", "$.two[$two]", "^data.foreach[;row]{$row.<caret>}");
	}

	private void assertParameterSourceUnion(String firstArgument, String secondArgument, String body) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		String content = "@main[]\n$one[$.first[$.name[value]]]\n$two[$.second[$.item_id[1]]]\n"
				+ "^consume[" + firstArgument + "]\n^consume[" + secondArgument + "]\n"
				+ "@consume[data][locals]\n" + body + "\n";
		VirtualFile file = replaceParser3FileInDir("www/parameter_source_union.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		assertNotNull(elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertEquals("Первый источник должен сохраняться: " + body + " " + names, 1, Collections.frequency(names, "first."));
		assertEquals("Второй источник должен сохраняться: " + body + " " + names, 1, Collections.frequency(names, "second."));
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
	}

	private void configureParameterChildCompletion(String source, String completion) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		StringBuilder argument = new StringBuilder("$.child[" + source + "]");
		for (int i = 0; i < 12; i++) {
			argument.append(" $.unused").append(i).append("[$missing").append(i).append("]");
		}
		String content = "@build_child[]\n$result[$.title[value]]\n\n"
				+ "@main[]\n$knownHash.old.value\n$knownHash[$.title[value]]\n^consume[" + argument + "]\n\n"
				+ "@consume[data][locals]\n" + completion + "\n";
		VirtualFile file = replaceParser3FileInDir("www/parameter_fields.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
	}

	private Map<String, Long> assertCompletion(String mainCompletion, String classCompletion, String expected) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile file = replaceParser3FileInDir("www/page.p", METHODS.formatted(mainCompletion, classCompletion));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		P3CompletionPerfLog.resetMetrics();

		long started = System.nanoTime();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		long elapsedMs = (System.nanoTime() - started) / 1_000_000;
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		System.out.println("[P3NestedSource.DEBUG] expected=" + expected + " elapsed=" + elapsedMs
				+ "ms completion=" + metrics.getOrDefault("stage.P3VarCompletion.total.elapsedMs", 0L)
				+ "ms models=" + metrics.getOrDefault("currentFile.semanticModel.build", 0L)
				+ " resolves=" + metrics.getOrDefault("resolve.calls", 0L)
				+ " parentLookups=" + metrics.getOrDefault("stage.P3VarIndex.resolveOccurrenceStage.parentCompletionElement.calls", 0L));
		assertNotNull("Должен открыться список подсказок", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertTrue("Должен сохраниться полный вариант " + expected + ": " + names, names.contains(expected));
		assertNotNull("Первый вариант должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
		assertTrue("Автокомплит должен укладываться в 500 мс, получено " + elapsedMs + " мс", elapsedMs <= 500L);
		assertTrue("В одном запросе не нужны десятки семантических моделей: " + metrics,
				metrics.getOrDefault("currentFile.semanticModel.build", 0L) <= 10L);
		return metrics;
	}
}
