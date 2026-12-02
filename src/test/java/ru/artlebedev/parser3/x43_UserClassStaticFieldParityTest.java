package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.TestModeFlags;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3AccessOperation;
import ru.artlebedev.parser3.index.P3ParserOperation;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет общий source полей пользовательского класса для object и static receiver-ов.
 */
public final class x43_UserClassStaticFieldParityTest extends Parser3TestCase {
	private static final int UNRELATED_CLASS_COUNT = 1000;
	private static final long HOT_STATIC_COMPLETION_LIMIT_MS = 250;
	private static final String CLASS_PATH = "/classes/sampleService.p";
	private static final String CLASS_CONTENT =
			"@CLASS\n"
					+ "sampleService\n"
					+ "\n"
					+ "@auto[]\n"
					+ "$item-options[\n"
					+ "\t$.title[Default]\n"
					+ "\t$.status[active]\n"
					+ "]\n"
					+ "$item-state[active]\n"
					+ "\n"
					+ "@GET_runtimeOptions[]\n"
					+ "$result[\n"
					+ "\t$.enabled[true]\n"
					+ "]\n"
					+ "\n"
					+ "@static:format[]\n"
					+ "$result[ok]\n";

	private VirtualFile classFile;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		classFile = createParser3FileInDir("www" + CLASS_PATH, CLASS_CONTENT);
		commitAndWait();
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

	public void testParserIndexesHyphenatedClassFieldWithoutSwallowingArithmeticMinus() {
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(CLASS_CONTENT);
		List<P3VariableFileIndex.VariableRecord> records = variables.get("item-options");

		assertNotNull("Дефисное поле класса должно индексироваться целиком: " + variables.keySet(), records);
		P3VariableFileIndex.VariableRecord field = records.get(records.size() - 1);
		assertEquals("Поле должно принадлежать пользовательскому классу", "sampleService", field.ownerClass);
		assertNotNull("Hash shape поля должен сохраниться", field.hashKeys);
		assertEquals(List.of("title", "status"), List.copyOf(field.hashKeys.keySet()));

		String arithmetic = "@main[]\n$value(2)\n$result($value-1)\n";
		int readOffset = arithmetic.lastIndexOf("$value");
		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(arithmetic);
		assertTrue("Минус в выражении не должен становиться частью имени переменной: " + operations,
				operations.stream()
						.filter(P3AccessOperation.class::isInstance)
						.anyMatch(operation -> operation.startOffset == readOffset
								&& "value".equals(operation.root)
								&& "$value".equals(operation.expression)));
	}

	public void testParserKeepsClassObjectShapeOnlyForClassPropertyAlias() {
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(
						"$classAlias[$sampleService:CLASS]\n"
								+ "$invalidAlias[$MAIN:sampleService]\n"
				);
		P3VariableFileIndex.VariableRecord classAlias = variables.get("classAlias").get(0);
		P3VariableFileIndex.VariableRecord invalidAlias = variables.get("invalidAlias").get(0);

		assertEquals("Alias $Class:CLASS должен хранить тип исходного класса",
				"sampleService", classAlias.className);
		assertEquals("Alias должен сохранить общий source для дальнейшего chain-resolve",
				"sampleService:CLASS", classAlias.sourceVarKey);
		assertEquals("Поле MAIN не является объектом одноимённого класса",
				P3VariableFileIndex.UNKNOWN_TYPE, invalidAlias.className);
		assertEquals("Невалидный alias всё равно должен сохранить фактический source",
				"MAIN:sampleService", invalidAlias.sourceVarKey);
	}

	public void testVisibleVariableKeepsClassObjectAliasSourceAndShape() {
		String content = caller(
				"$classAlias[$sampleService:CLASS]\n"
						+ "$classAlias\n"
		);
		VirtualFile file = createParser3FileInDir("www/class_object_visible_shape.p", content);
		commitAndWait();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, content.length());
		P3VariableIndex.VisibleVariable classAlias = P3VariableIndex.getInstance(getProject())
				.getVisibleVariables(scopeContext.getVariableSearchFiles(), file, content.length())
				.stream()
				.filter(variable -> "classAlias".equals(variable.cleanName))
				.findFirst()
				.orElseThrow(() -> new AssertionError("classAlias отсутствует в общей visible-модели"));

		assertEquals("Visible shape class-object alias должен сохранять тип класса",
				"sampleService", classAlias.className);
		assertEquals("Visible shape class-object alias должен сохранять semantic source",
				"sampleService:CLASS", classAlias.sourceRef.expressionOrLegacy());
	}

	public void testObjectAndStaticCompletionKeepSameHyphenatedHashField() {
		for (String expression : List.of(
				"$service.<caret>",
				"$service.item<caret>",
				"$sampleService:<caret>",
				"$sampleService:item<caret>"
		)) {
			LookupElement[] elements = complete("field_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertTrue(expression + " должен содержать hash-поле с точкой: " + names,
					names.contains("item-options."));
			assertTrue(expression + " должен содержать соседнее поле: " + names,
					names.contains("item-state"));
			assertFalse(expression + " не должен отдавать hash-поле без точки: " + names,
					names.contains("item-options"));
			assertEquals("hash", presentation(elements, "item-options.").getTypeText());
			assertCurrentItemIsFirst(elements);
		}
	}

	public void testStaticPartialCompletionInsertionKeepsClassReceiver() {
		assertStaticFieldInsertion(
				"$sampleService:item<caret>",
				"$sampleService:item-options."
		);
		assertStaticFieldInsertion(
				"${sampleService:item<caret>",
				"${sampleService:item-options.}"
		);
	}

	public void testUserClassRootCompletionInsertsStaticReceiverAndOpensFieldPopup() {
		LookupElement[] elements = complete("class_receiver", "$sample<caret>");
		LookupElement classItem = Arrays.stream(elements)
				.filter(element -> "sampleService:".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Нет класса sampleService после частичного $sample: " + lookupStrings(elements)));
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup класса должен быть открыт", lookup);
		myFixture.getLookup().setCurrentItem(classItem);

		Lookup[] fieldLookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
			fieldLookupHolder[0] = waitForActiveLookupWithItems();
		});

		assertTrue("Выбор класса должен сохранить $ и вставить двоеточие",
				myFixture.getEditor().getDocument().getText().contains("$sampleService:"));
		Lookup fieldLookup = fieldLookupHolder[0];
		assertNotNull("После $sampleService: должен открыться popup полей", fieldLookup);
		List<String> names = fieldLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Popup класса должен содержать item-options.: " + names,
				names.contains("item-options."));
		assertNotNull("Первое поле класса должно быть выбрано", fieldLookup.getCurrentItem());
		assertEquals("Выбранным должно быть первое поле класса",
				fieldLookup.getItems().get(0), fieldLookup.getCurrentItem());
	}

	public void testUserClassRootCompletionOpensAutomaticallyForPartialPrefix() {
		VirtualFile file = createParser3FileInDir(
				"www/class_receiver_autopopup.p",
				caller("$<caret>\n"));
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("sample");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("Частичный $sample должен автоматически открыть popup", lookup);
		List<String> names = lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Автоматический popup должен содержать sampleService: " + names,
				names.contains("sampleService:"));
		assertNotNull("Первый класс должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый пункт popup",
				lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testUserClassRootCompletionPreservesRealVariableWithSameName() {
		LookupElement[] elements = complete(
				"class_receiver_variable",
				"$sampleService[\n\t$.value[test]\n]\n$sample<caret>");
		List<String> names = lookupStrings(elements);

		assertTrue("Класс должен оставаться отдельным static receiver-ом: " + names,
				names.contains("sampleService:"));
		assertTrue("Настоящая hash-переменная с тем же именем не должна исчезать: " + names,
				names.contains("sampleService."));
	}

	public void testMainClassObjectAliasesCompleteByPartialPrefix() {
		for (String expression : List.of(
				"$MAIN:samp<caret>",
				"$self.samp<caret>"
		)) {
			LookupElement[] elements = complete("main_class_object_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertFalse(expression + " не должен подменять MAIN/self объектом класса: " + names,
					names.contains("sampleService."));
			assertFalse(expression + " не должен синтезировать имя класса без точки: " + names,
					names.contains("sampleService"));
		}
	}

	public void testMainClassObjectAliasSelectionDoesNotOfferInvalidReceiver() {
		assertInvalidClassObjectAliasNotOffered("$MAIN:samp<caret>");
		assertInvalidClassObjectAliasNotOffered("$self.samp<caret>");
	}

	public void testMainClassObjectAliasesOpenAutomaticallyForPartialPrefix() {
		for (String expression : List.of(
				"$MAIN:<caret>",
				"$self.<caret>"
		)) {
			LookupManager.getInstance(getProject()).hideActiveLookup();
			VirtualFile file = createParser3FileInDir(
					"www/main_class_autopopup_" + expression.hashCode() + ".p",
					caller(expression + "\n"));
			commitAndWait();
			myFixture.configureFromExistingVirtualFile(file);

			TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
				myFixture.type("sample");
				try {
					AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
				} catch (java.util.concurrent.TimeoutException ignored) {
					// Отсутствие popup допустимо: синтетического class object здесь быть не должно.
				}
				com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			});

			Lookup lookup = myFixture.getLookup();
			List<String> names = lookup != null
					? lookup.getItems().stream().map(LookupElement::getLookupString).toList()
					: List.of();
			assertFalse(expression + " не должен автоматически предлагать class object: " + names,
					names.contains("sampleService."));
		}
	}

	public void testMainClassObjectAliasesKeepStaticFieldShape() {
		for (String expression : List.of(
				"$MAIN:sampleService.item<caret>",
				"$self.sampleService.item<caret>"
		)) {
			LookupElement[] elements = complete("main_class_field_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertFalse(expression + " не должен получать поле чужого класса: " + names,
					names.contains("item-options."));
			assertFalse(expression + " не должен получать соседнее поле чужого класса: " + names,
					names.contains("item-state"));
		}

		for (String expression : List.of(
				"$MAIN:sampleService.item-options.<caret>",
				"$self.sampleService.item-options.<caret>"
		)) {
			LookupElement[] elements = complete("main_class_nested_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertFalse(expression + " не должен содержать вложенный ключ title: " + names,
					names.contains("title"));
			assertFalse(expression + " не должен содержать вложенный ключ status: " + names,
					names.contains("status"));
		}
	}

	public void testMainClassObjectAliasesNavigateThroughCommonSource() {
		String content = caller(
				"$MAIN:sampleService.item-options\n"
						+ "$self.sampleService.item-options\n");
		VirtualFile file = createParser3FileInDir("www/main_class_navigation.p", content);
		commitAndWait();
		int mainReceiverOffset = content.indexOf("$MAIN:sampleService");
		int selfReceiverOffset = content.indexOf("$self.sampleService");
		assertNoNavigationTargetInClassFile(file, mainReceiverOffset + "$MAIN:".length());
		assertNoNavigationTargetInClassFile(file, selfReceiverOffset + "$self.".length());
		assertNoNavigationTargetInClassFile(
				file,
				mainReceiverOffset + "$MAIN:sampleService.".length()
		);
		assertNoNavigationTargetInClassFile(
				file,
				selfReceiverOffset + "$self.sampleService.".length()
		);
	}

	public void testNamedClassSelfDoesNotReceiveMainClassObjectAlias() {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile file = createParser3FileInDir(
				"www/named_class_receiver.p",
				"@USE\n"
						+ CLASS_PATH + "\n\n"
						+ "@CLASS\nconsumer\n\n"
						+ "@method[]\n"
						+ "$self.samp<caret>\n");
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		List<String> names = lookupStrings(elements != null ? elements : LookupElement.EMPTY_ARRAY);

		assertFalse("$self внутри именованного класса не должен получать MAIN class object: " + names,
				names.contains("sampleService."));
	}

	public void testRealMainVariableWinsOverClassObjectAlias() {
		for (String expression : List.of(
				"$MAIN:samp<caret>",
				"$self.samp<caret>"
		)) {
			LookupElement[] elements = complete(
					"real_main_class_name_" + expression.hashCode(),
					"$sampleService[\n\t$.value[test]\n]\n" + expression);
			List<String> names = lookupStrings(elements);

			assertEquals(expression + " должен содержать один точный lookup item: " + names,
					1, java.util.Collections.frequency(names, "sampleService."));
			assertEquals("Реальная MAIN-переменная должна сохранить собственный hash shape",
					"hash", presentation(elements, "sampleService.").getTypeText());
		}
	}

	public void testClassObjectAliasThroughClassPropertyGetsDotByPartialPrefix() {
		LookupElement[] elements = complete(
				"class_object_alias_partial",
				"$classAlias[$sampleService:CLASS]\n$classA<caret>"
		);
		List<String> names = lookupStrings(elements);

		assertTrue("Alias $Class:CLASS должен сохранять class shape и точку: " + names,
				names.contains("classAlias."));
		assertFalse("Class-object alias не должен отдаваться без точки: " + names,
				names.contains("classAlias"));
		assertEquals("sampleService", presentation(elements, "classAlias.").getTypeText());
		assertCurrentItemIsFirst(elements);
	}

	public void testClassObjectAliasOpensAutomaticallyForPartialPrefix() {
		VirtualFile file = createParser3FileInDir(
				"www/class_object_alias_autopopup.p",
				caller("$classAlias[$sampleService:CLASS]\n$<caret>\n"));
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("classA");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("Частичный class-object alias должен автоматически открыть popup", lookup);
		List<String> names = lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Автоматический popup должен содержать classAlias. с точкой: " + names,
				names.contains("classAlias."));
		assertFalse("Автоматический popup не должен содержать classAlias без точки: " + names,
				names.contains("classAlias"));
		assertNotNull("Первый class-object alias должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый пункт popup",
				lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testClassObjectAliasSelectionOpensFieldPopup() {
		assertClassObjectAliasInsertionAndPopup(
				"$classAlias[$sampleService:CLASS]\n$classA<caret>",
				"$classAlias."
		);
	}

	public void testClassObjectAliasKeepsStaticFieldShapeAndNavigation() {
		for (String expression : List.of(
				"$classAlias[$sampleService:CLASS]\n$classAlias.item<caret>",
				"$classAlias[$sampleService:CLASS]\n$classAlias.item-options.<caret>"
		)) {
			LookupElement[] elements = complete("class_object_alias_shape_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);
			if (expression.contains("item-options.<caret>")) {
				assertTrue(expression + " должен содержать title: " + names, names.contains("title"));
				assertTrue(expression + " должен содержать status: " + names, names.contains("status"));
			} else {
				assertTrue(expression + " должен содержать hash-поле с точкой: " + names,
						names.contains("item-options."));
				assertTrue(expression + " должен содержать соседнее поле: " + names,
						names.contains("item-state"));
				assertEquals("hash", presentation(elements, "item-options.").getTypeText());
			}
			assertCurrentItemIsFirst(elements);
		}

		String content = caller(
				"$classAlias[$sampleService:CLASS]\n"
						+ "$classAlias.item-options\n");
		VirtualFile file = createParser3FileInDir("www/class_object_alias_navigation.p", content);
		commitAndWait();
		assertNavigationTarget(
				file,
				content.lastIndexOf("item-options"),
				CLASS_CONTENT.indexOf("$item-options")
		);
	}

	public void testInvalidMainFieldAliasDoesNotBecomeClassObject() {
		LookupElement[] elements = complete(
				"invalid_main_field_alias",
				"$classAlias[$MAIN:sampleService]\n$classA<caret>"
		);
		List<String> names = lookupStrings(elements);

		assertFalse("Несуществующее поле MAIN не должно превращать alias в объект класса: " + names,
				names.contains("classAlias."));
	}

	public void testStaticHashFieldSelectionOpensNestedPopup() {
		LookupElement[] elements = complete("static_nested_popup", "$sampleService:item<caret>");
		LookupElement item = Arrays.stream(elements)
				.filter(element -> "item-options.".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Нет item-options.: " + lookupStrings(elements)));
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup static-поля должен быть открыт", lookup);
		myFixture.getLookup().setCurrentItem(item);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);

		assertTrue("Выбор hash-поля должен сохранить всю static-цепочку",
				myFixture.getEditor().getDocument().getText()
						.contains("$sampleService:item-options."));
		Lookup nestedLookup = waitForActiveLookupWithItems();
		assertNotNull("После static hash-поля должен открыться вложенный popup", nestedLookup);
		List<String> names = nestedLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Вложенный popup должен содержать title: " + names, names.contains("title"));
		assertTrue("Вложенный popup должен содержать status: " + names, names.contains("status"));
		assertNotNull("Первый ключ hash должен быть выбран", nestedLookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый ключ hash",
				nestedLookup.getItems().get(0), nestedLookup.getCurrentItem());
	}

	public void testObjectAndStaticNestedCompletionKeepSameHashShape() {
		for (String expression : List.of(
				"$service.item-options.<caret>",
				"$sampleService:item-options.<caret>"
		)) {
			LookupElement[] elements = complete("nested_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertTrue(expression + " должен содержать title: " + names, names.contains("title"));
			assertTrue(expression + " должен содержать status: " + names, names.contains("status"));
			assertCurrentItemIsFirst(elements);
		}
	}

	public void testObjectAndStaticGetterKeepSameCompletionShapeAndNavigation() {
		for (String expression : List.of(
				"$service.runtime<caret>",
				"$sampleService:runtime<caret>"
		)) {
			LookupElement[] elements = complete("getter_root_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertTrue(expression + " должен содержать getter с hash-точкой: " + names,
					names.contains("runtimeOptions."));
			assertEquals("hash", presentation(elements, "runtimeOptions.").getTypeText());
			assertCurrentItemIsFirst(elements);
		}

		for (String expression : List.of(
				"$service.runtimeOptions.<caret>",
				"$sampleService:runtimeOptions.<caret>"
		)) {
			LookupElement[] elements = complete("getter_nested_" + expression.hashCode(), expression);
			List<String> names = lookupStrings(elements);

			assertTrue(expression + " должен содержать ключ getter-а enabled: " + names,
					names.contains("enabled"));
			assertCurrentItemIsFirst(elements);
		}

		String content = caller(
				"$service.runtimeOptions\n"
						+ "$sampleService:runtimeOptions\n");
		VirtualFile file = createParser3FileInDir("www/getter_navigation.p", content);
		commitAndWait();
		int expectedOffset = CLASS_CONTENT.indexOf("@GET_runtimeOptions");

		int offset = content.indexOf("runtimeOptions");
		while (offset >= 0) {
			assertNavigationTarget(file, offset, expectedOffset);
			offset = content.indexOf("runtimeOptions", offset + 1);
		}
	}

	public void testObjectAndStaticFieldNavigationUseSameDefinition() {
		String content = caller(
				"$service.item-options\n"
						+ "$sampleService:item-options\n");
		VirtualFile file = createParser3FileInDir("www/navigation.p", content);
		commitAndWait();
		int expectedOffset = CLASS_CONTENT.indexOf("$item-options");

		assertNavigationTarget(file, content.indexOf("item-options"), expectedOffset);
		assertNavigationTarget(file, content.lastIndexOf("item-options"), expectedOffset);
	}

	public void testStaticFieldColonOpensAutoPopupAndSelectsFirstItem() {
		VirtualFile file = createParser3FileInDir(
				"www/static_autopopup.p",
				caller("$sampleService<caret>\n"));
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(":");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("Обычный ввод $sampleService: должен открыть auto-popup", lookup);
		List<String> names = lookup.getItems().stream().map(LookupElement::getLookupString).toList();
		assertTrue("Auto-popup должен содержать поле класса: " + names, names.contains("item-options."));
		assertNotNull("Первый item в auto-popup должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым", lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testStaticFieldCompletionDoesNotReplaceMethodOrBuiltinSemantics() {
		List<String> classMethods = lookupStrings(complete("static_method", "^sampleService:fo<caret>"));
		assertTrue("^sampleService: должен сохранить completion статических методов: " + classMethods,
				classMethods.contains("format"));
		List<String> staticFields = lookupStrings(complete("static_fields", "$sampleService:<caret>"));
		assertFalse("$sampleService: не должен подмешивать методы ^sampleService:: " + staticFields,
				staticFields.contains("format"));

		List<String> unknown = lookupStrings(complete("unknown_class", "$missingClass:item<caret>"));
		assertFalse("Неизвестный класс не должен получать чужие поля: " + unknown,
				unknown.contains("item-options."));

		List<String> builtin = lookupStrings(complete("builtin", "$request:doc<caret>"));
		assertTrue("Встроенный static receiver должен сохранить собственный completion: " + builtin,
				builtin.contains("document-root"));
	}

	public void testStaticPartialCompletionDoesNotScanThousandUnrelatedClasses() {
		for (int i = 0; i < UNRELATED_CLASS_COUNT; i++) {
			String className = String.format("UnusedService%04d", i);
			createParser3FileInDir(
					"www/unrelated/" + className + ".p",
					"@CLASS\n" + className + "\n\n@auto[]\n$unused-field[test_value]\n"
			);
		}
		VirtualFile file = createParser3FileInDir(
				"www/static_performance.p",
				caller("$sampleService:item<caret>\n")
		);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);

		LookupElement[] warmup = myFixture.complete(CompletionType.BASIC);
		assertNotNull("Прогрев static completion должен вернуть поля", warmup);
		assertTrue("Прогрев должен содержать item-options.: " + lookupStrings(warmup),
				lookupStrings(warmup).contains("item-options."));
		LookupManager.getInstance(getProject()).hideActiveLookup();

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		long start = System.nanoTime();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertNotNull("Горячий static completion должен вернуть поля", elements);
		assertTrue("Горячий partial completion должен сохранить item-options.: " + lookupStrings(elements),
				lookupStrings(elements).contains("item-options."));
		assertTrue("Static completion не должен обходить " + UNRELATED_CLASS_COUNT
						+ " нерелевантных классов: " + metrics,
				metrics.getOrDefault("files.scanned", 0L) <= 20);
		assertTrue("Горячий static completion должен укладываться в "
						+ HOT_STATIC_COMPLETION_LIMIT_MS + "ms, elapsed=" + elapsedMs + "ms",
				elapsedMs <= HOT_STATIC_COMPLETION_LIMIT_MS);

		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile receiverFile = createParser3FileInDir(
				"www/static_receiver_performance.p",
				caller("$sample<caret>\n")
		);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(receiverFile);
		LookupElement[] receiverWarmup = myFixture.complete(CompletionType.BASIC);
		assertNotNull("Прогрев completion receiver-а должен вернуть классы", receiverWarmup);
		assertTrue("Прогрев должен содержать sampleService: " + lookupStrings(receiverWarmup),
				lookupStrings(receiverWarmup).contains("sampleService:"));
		LookupManager.getInstance(getProject()).hideActiveLookup();

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		long receiverStart = System.nanoTime();
		LookupElement[] receivers = myFixture.complete(CompletionType.BASIC);
		long receiverElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - receiverStart);
		Map<String, Long> receiverMetrics = P3CompletionPerfLog.snapshotMetrics();

		assertNotNull("Горячий completion receiver-а должен вернуть классы", receivers);
		assertTrue("Горячий completion должен содержать sampleService: " + lookupStrings(receivers),
				lookupStrings(receivers).contains("sampleService:"));
		assertTrue("Completion receiver-а не должен обходить " + UNRELATED_CLASS_COUNT
						+ " нерелевантных классов: " + receiverMetrics,
				receiverMetrics.getOrDefault("files.scanned", 0L) <= 20);
		assertTrue("Горячий completion receiver-а должен укладываться в "
					+ HOT_STATIC_COMPLETION_LIMIT_MS + "ms, elapsed=" + receiverElapsedMs + "ms",
				receiverElapsedMs <= HOT_STATIC_COMPLETION_LIMIT_MS);

		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile mainReceiverFile = createParser3FileInDir(
				"www/main_class_receiver_performance.p",
				caller("$MAIN:samp<caret>\n")
		);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(mainReceiverFile);
		LookupElement[] mainReceiverWarmup = myFixture.complete(CompletionType.BASIC);
		List<String> mainWarmupNames = lookupStrings(
				mainReceiverWarmup != null ? mainReceiverWarmup : LookupElement.EMPTY_ARRAY);
		assertFalse("MAIN не должен синтезировать class object при прогреве: " + mainWarmupNames,
				mainWarmupNames.contains("sampleService."));
		LookupManager.getInstance(getProject()).hideActiveLookup();

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		long mainReceiverStart = System.nanoTime();
		LookupElement[] mainReceivers = myFixture.complete(CompletionType.BASIC);
		long mainReceiverElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - mainReceiverStart);
		Map<String, Long> mainReceiverMetrics = P3CompletionPerfLog.snapshotMetrics();

		List<String> mainReceiverNames = lookupStrings(
				mainReceivers != null ? mainReceivers : LookupElement.EMPTY_ARRAY);
		assertFalse("Горячий MAIN completion не должен синтезировать sampleService.: " + mainReceiverNames,
				mainReceiverNames.contains("sampleService."));
		assertTrue("MAIN completion без реальной переменной не должен обходить " + UNRELATED_CLASS_COUNT
						+ " нерелевантных классов: " + mainReceiverMetrics,
				mainReceiverMetrics.getOrDefault("files.scanned", 0L) <= 20);
		assertTrue("Горячий MAIN completion должен укладываться в "
						+ HOT_STATIC_COMPLETION_LIMIT_MS + "ms, elapsed=" + mainReceiverElapsedMs + "ms",
				mainReceiverElapsedMs <= HOT_STATIC_COMPLETION_LIMIT_MS);
	}

	private LookupElement @NotNull [] complete(@NotNull String fileSuffix, @NotNull String expression) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile file = createParser3FileInDir(
				"www/" + fileSuffix.replace('-', 'x') + ".p",
				caller(expression + "\n"));
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		return elements != null ? elements : LookupElement.EMPTY_ARRAY;
	}

	private static @NotNull String caller(@NotNull String expression) {
		return "@main[]\n"
				+ "^use[" + CLASS_PATH + "]\n"
				+ "$service[^sampleService::create[]]\n"
				+ expression;
	}

	private static @NotNull List<String> lookupStrings(LookupElement @NotNull [] elements) {
		return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
	}

	private static @NotNull LookupElementPresentation presentation(
			LookupElement @NotNull [] elements,
			@NotNull String lookupString
	) {
		return Arrays.stream(elements)
				.filter(element -> lookupString.equals(element.getLookupString()))
				.findFirst()
				.map(LookupElementPresentation::renderElement)
				.orElseThrow(() -> new AssertionError("Нет lookup item " + lookupString));
	}

	private void assertStaticFieldInsertion(
			@NotNull String expression,
			@NotNull String expectedExpression
	) {
		LookupElement[] elements = complete("static_insert_" + expression.hashCode(), expression);
		LookupElement item = Arrays.stream(elements)
				.filter(element -> "item-options.".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Нет item-options. для " + expression + ": " + lookupStrings(elements)));
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup должен быть открыт для " + expression, lookup);
		myFixture.getLookup().setCurrentItem(item);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Вставка должна сохранить receiver класса: " + text,
				text.contains(expectedExpression));
	}

	private void assertInvalidClassObjectAliasNotOffered(@NotNull String expression) {
		LookupElement[] elements = complete("invalid_class_object_" + expression.hashCode(), expression);
		List<String> names = lookupStrings(elements);
		assertFalse("Неверный scoped receiver не должен предлагать sampleService.: " + names,
				names.contains("sampleService."));
	}

	private void assertClassObjectAliasInsertionAndPopup(
			@NotNull String expression,
			@NotNull String expectedExpression
	) {
		LookupElement[] elements = complete("class_object_insert_" + expression.hashCode(), expression);
		LookupElement item = Arrays.stream(elements)
				.filter(element -> "classAlias.".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Нет classAlias. для " + expression + ": " + lookupStrings(elements)));
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup class-object alias должен быть открыт для " + expression, lookup);
		myFixture.getLookup().setCurrentItem(item);

		Lookup[] fieldLookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
			fieldLookupHolder[0] = waitForActiveLookupWithItems();
		});

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Вставка должна сохранить class-object alias с точкой: " + text,
				text.contains(expectedExpression));
		Lookup fieldLookup = fieldLookupHolder[0];
		assertNotNull("После class-object alias должен открыться popup полей", fieldLookup);
		List<String> names = fieldLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Popup class object должен содержать item-options.: " + names,
				names.contains("item-options."));
		assertNotNull("Первое поле class object должно быть выбрано", fieldLookup.getCurrentItem());
		assertEquals("Выбранным должно быть первое поле class object",
				fieldLookup.getItems().get(0), fieldLookup.getCurrentItem());
	}

	private void assertNavigationTarget(
			@NotNull VirtualFile file,
			int clickOffset,
			int expectedOffset
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);
		assertNotNull("Navigation должна вернуть target", targets);
		assertTrue("Navigation target не должен быть пустым", targets.length > 0);
		assertEquals("Navigation должна вести в файл определения", classFile,
				targets[0].getContainingFile().getVirtualFile());
		assertEquals("Navigation должна вести к общему source поля", expectedOffset, targets[0].getTextOffset());
	}

	private void assertNoNavigationTargetInClassFile(
			@NotNull VirtualFile file,
			int clickOffset
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);
		if (targets == null) return;
		for (PsiElement target : targets) {
			VirtualFile targetFile = target.getContainingFile() != null
					? target.getContainingFile().getVirtualFile()
					: null;
			assertFalse("Неверный MAIN/self receiver не должен вести в файл класса: "
						+ "target=" + target
						+ ", file=" + (targetFile != null ? targetFile.getPath() : "null")
						+ ", offset=" + target.getTextOffset(),
					classFile.equals(targetFile));
		}
	}

	private void assertCurrentItemIsFirst(LookupElement @NotNull [] elements) {
		assertTrue("Completion должен вернуть хотя бы один item", elements.length > 0);
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup должен быть открыт", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item", elements[0], lookup.getCurrentItem());
	}

	private Lookup waitForActiveLookupWithItems() {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			Lookup lookup = myFixture.getLookup();
			if (lookup != null && !lookup.getItems().isEmpty()) return lookup;
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(1, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException ignored) {
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервано ожидание auto-popup", e);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return myFixture.getLookup();
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}
}
