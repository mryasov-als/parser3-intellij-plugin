package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Три задержки автокомплита в полном обезличенном проекте с исходными цепочками вызовов.
 * Исходники и данные окружения пользователя во время теста не используются.
 */
public final class x50_FullScopeProjectCompletionPerformanceTest extends Parser3TestCase {

	private static final String PROJECT = "performance/full-scope-project";
	private static final String FOCUS = "www/app/auto.p";
	private String focusSource;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		// Время измеряется в обычном режиме плагина; счётчики проверяются в целевых тестах resolver-а.
		P3CompletionPerfLog.setTestMetricsEnabled(false);
		// Первый запуск инфраструктуры completion не входит в замер пользовательского кейса.
		myFixture.configureByText(Parser3FileType.INSTANCE, "@main[]\n$text[value]\n$te<caret>\n");
		myFixture.complete(CompletionType.BASIC);
		LookupManager.getInstance(getProject()).hideActiveLookup();

		myFixture.copyDirectoryToProject(PROJECT, "");
		setDocumentRoot("www");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		focusSource = Files.readString(Path.of(getTestDataPath(), PROJECT, FOCUS), StandardCharsets.UTF_8);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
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

	public void testRootPrefixInFullProject() {
		assertCompletion("# Проверка корневого списка", "$it", "item.");
	}

	public void testHashKeysInFullProject() {
		assertCompletion("# Проверка ключей хеша", "$item.", "items.");
	}

	public void testObjectPropertiesInFullProject() {
		assertCompletion("# Проверка свойств объекта", "$TestReport.", "definitions.");
	}

	public void testRootPrefixImmediatelyAfterTypingInFullProject() {
		assertCompletion("# Проверка корневого списка", "$i", "item.", false);
		assertCompletionAfterTyping("t", "$it", "item.");
	}

	public void testHashKeysImmediatelyAfterTypingInFullProject() {
		assertCompletion("# Проверка ключей хеша", "$ite", "item.", false);
		assertCompletionAfterTyping("m.", "$item.", "items.");
	}

	public void testObjectPropertiesImmediatelyAfterTypingInFullProject() {
		assertCompletion("# Проверка свойств объекта", "$TestRepo", "TestReport", false);
		var variable = myFixture.getLookup().getItems().stream()
				.filter(element -> element.getLookupString().equals("TestReport"))
				.map(element -> element.getUserData(
						ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY))
				.filter(java.util.Objects::nonNull).findFirst().orElseThrow();
		assertEquals("Частичный префикс должен сохранять тип объекта", "TestReport", variable.shape.className);
		assertCompletionAfterTyping("rt.", "$TestReport.", "definitions.");
	}

	private void assertCompletionAfterTyping(String typed, String probe, String expected) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			int offset = myFixture.getCaretOffset();
			myFixture.getEditor().getDocument().insertString(offset, typed);
			myFixture.getEditor().getCaretModel().moveToOffset(offset + typed.length());
		});
		// Проверяем живую правку без ожидания фонового обновления индексов.
		assertMeasuredCompletion(probe + " typed", expected);
	}

	private void assertCompletion(String marker, String probe, String expected) {
		assertCompletion(marker, probe, expected, true);
	}

	private void assertCompletion(String marker, String probe, String expected, boolean measure) {
		assertEquals("В полном кейсе должен остаться исходный набор из 39 объявлений", 39,
				focusSource.lines().filter(line -> line.matches("^@[\\w-]+(?:\\[.*|$)")).count());
		assertEquals("Место проверки должно быть однозначным", 1,
				focusSource.split(java.util.regex.Pattern.quote(marker), -1).length - 1);
		VirtualFile file = replaceParser3FileInDir(FOCUS,
				focusSource.replace(marker, marker + "\n" + probe + "<caret>"));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		// Fixture удаляет <caret> при открытии; индексация маркера не относится к пользовательскому кейсу.
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
						.saveDocument(myFixture.getEditor().getDocument()));
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertMeasuredCompletion(probe + (measure ? "" : " warmup"), expected, measure);
	}

	private void assertMeasuredCompletion(String probe, String expected) {
		assertMeasuredCompletion(probe, expected, true);
	}

	private void assertMeasuredCompletion(String probe, String expected, boolean measure) {
		P3CompletionPerfLog.resetMetrics();

		long startedWall = System.currentTimeMillis();
		long started = System.nanoTime();
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		long elapsedMs = (System.nanoTime() - started) / 1_000_000;
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		System.out.println("[P3FullScope.DEBUG] probe=" + probe + " elapsed=" + elapsedMs
				+ "ms started=" + startedWall + " finished=" + System.currentTimeMillis()
				+ "ms completion=" + metrics.getOrDefault("stage.P3VarCompletion.total.elapsedMs", 0L)
				+ "ms models=" + metrics.getOrDefault("currentFile.semanticModel.build", 0L)
				+ " foreignReceivers=" + metrics.getOrDefault("currentFile.foreignBindingReceiver.resolve", 0L)
				+ " resolves=" + metrics.getOrDefault("resolve.calls", 0L)
				+ " parameterShapes=" + metrics.getOrDefault("methodParamCallSiteShape.compute", 0L));
		assertNotNull("Должен открыться список подсказок", elements);
		var names = Arrays.stream(elements).map(LookupElement::getLookupString).toList();
		assertTrue("Должен сохраниться полный вариант " + expected + ": " + names, names.contains(expected));
		assertNotNull("Первый вариант должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals(elements[0], myFixture.getLookup().getCurrentItem());
		if (measure) {
			assertTrue("Автокомплит небольшого проекта должен укладываться в 200 мс, получено " + elapsedMs + " мс",
					elapsedMs <= 200L);
		}
	}
}
