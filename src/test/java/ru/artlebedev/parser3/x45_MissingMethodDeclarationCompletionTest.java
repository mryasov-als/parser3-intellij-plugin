package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.TestModeFlags;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3UseTypedHandler;
import ru.artlebedev.parser3.index.P3MissingMethodDeclarationCache;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет completion объявлений ещё не созданных методов текущего файла.
 */
public final class x45_MissingMethodDeclarationCompletionTest extends Parser3TestCase {
	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			LookupManager.getInstance(getProject()).hideActiveLookup();
		} finally {
			super.tearDown();
		}
	}

	public void testMainCallsOfferDeclarationsWithRootVariableParameters() {
		LookupElement[] elements = complete(
				"main_calls.p",
				"@main[]\n"
						+ "$x[]\n"
						+ "$y[]\n"
						+ "$z[\n"
						+ "\t$.x[\n"
						+ "\t\t$.y[]\n"
						+ "\t]\n"
						+ "]\n"
						+ "^new_method[$x;$y]\n"
						+ "^new_method_2[$x;$y;$z.x.y]\n"
						+ "\n"
						+ "@new_<caret>"
		);

		List<String> names = lookupStrings(elements);
		assertTrue("Должно предлагаться объявление первого метода: " + names,
				names.contains("new_method[x;y]"));
		assertTrue("Корень dot-chain должен стать параметром z: " + names,
				names.contains("new_method_2[x;y;z]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testJunctionArgumentKeepsMissingDeclarationParameters() {
		LookupElement[] elements = complete("junction_arguments.p",
				"@main[]\n^missing[$data]{$body}\n@mi<caret>\n");
		assertTrue("Имя параметра должно сохраняться и для блока кода: " + lookupStrings(elements),
				lookupStrings(elements).contains("missing[data;body]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testExpressionArgumentKeepsMissingDeclarationParameters() {
		LookupElement[] elements = complete("expression_arguments.p",
				"@main[]\n^expression($value)\n@ex<caret>\n");
		assertTrue("Имя параметра должно сохраняться для выражения: " + lookupStrings(elements),
				lookupStrings(elements).contains("expression[value]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testClassCallsOfferOnlyDeclarationsForCurrentClass() {
		LookupElement[] elements = complete(
				"class_calls.p",
				"@main[]\n"
						+ "^MAIN:main_target[$mainValue]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Demo\n"
						+ "\n"
						+ "@auto[]\n"
						+ "^self.new_method[$x;$y.value]\n"
						+ "^new_method_2[$z]\n"
						+ "\n"
						+ "@new_<caret>"
		);

		List<String> names = lookupStrings(elements);
		assertTrue("^self.method должен предлагать метод текущего класса: " + names,
				names.contains("new_method[x;y]"));
		assertTrue("Простой вызов внутри класса должен предлагать метод класса: " + names,
				names.contains("new_method_2[z]"));
		assertFalse("^MAIN:method не должен предлагаться внутри класса: " + names,
				names.contains("main_target[mainValue]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testExplicitMainCallFromClassOffersDeclarationInMain() {
		LookupElement[] elements = complete(
				"explicit_main_call.p",
				"@main[]\n"
						+ "@main_<caret>\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Demo\n"
						+ "\n"
						+ "@auto[]\n"
						+ "^MAIN:main_target[]\n"
						+ "^self.class_target[$value]\n"
		);

		List<String> names = lookupStrings(elements);
		assertTrue("Явный ^MAIN:method должен предлагаться в MAIN: " + names,
				names.contains("main_target[]"));
		assertFalse("Метод класса не должен предлагаться в MAIN: " + names,
				names.contains("class_target[value]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testNearestPreviousCallDeterminesParameters() {
		LookupElement[] elements = complete(
				"nearest_call.p",
				"@main[]\n"
						+ "^new_method[$first]\n"
						+ "^new_method[$second;$extra]\n"
						+ "@new_<caret>\n"
						+ "^new_method[$future]\n"
		);

		List<String> names = lookupStrings(elements);
		assertTrue("Параметры должны браться из ближайшего предыдущего вызова: " + names,
				names.contains("new_method[second;extra]"));
		assertFalse("Более ранняя сигнатура не должна выигрывать: " + names,
				names.contains("new_method[first]"));
		assertFalse("Будущий вызов не должен выигрывать при наличии предыдущего: " + names,
				names.contains("new_method[future]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testDeclarationInSameScopeSuppressesSuggestion() {
		LookupElement[] elements = complete(
				"declared_in_class.p",
				"@CLASS\n"
						+ "Demo\n"
						+ "\n"
						+ "@auto[]\n"
						+ "^self.new_method[$value]\n"
						+ "\n"
						+ "@new_method[other]\n"
						+ "$result[$other]\n"
						+ "\n"
						+ "@new_<caret>"
		);

		assertFalse("Уже объявленный в том же классе метод предлагаться не должен: "
						+ lookupStrings(elements),
				lookupStrings(elements).contains("new_method[value]"));
	}

	public void testDeclarationInMainDoesNotSuppressSameNameForClass() {
		LookupElement[] elements = complete(
				"same_name_different_scope.p",
				"@main[]\n"
						+ "@shared[value]\n"
						+ "$result[$value]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Demo\n"
						+ "\n"
						+ "@auto[]\n"
						+ "^self.shared[$classValue]\n"
						+ "\n"
						+ "@sha<caret>"
		);

		assertTrue("Метод MAIN не должен скрывать отсутствующий метод класса: "
						+ lookupStrings(elements),
				lookupStrings(elements).contains("shared[classValue]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testAllValidDeclarationFormsSuppressSuggestions() {
		LookupElement[] elements = complete(
				"valid_declarations.p",
				"@main[]\n"
						+ "^user-foreach[$value]\n"
						+ "^1method[]\n"
						+ "^BUG[]\n"
						+ "@user-foreach[value]\n"
						+ "@1method[]\n"
						+ "@BUG\n"
						+ "@<caret>"
		);

		List<String> names = lookupStrings(elements);
		assertFalse("Объявленный метод с дефисом не должен предлагаться повторно: " + names,
				names.contains("user-foreach[value]"));
		assertFalse("Объявленный метод с начальной цифрой не должен предлагаться повторно: " + names,
				names.contains("1method[]"));
		assertFalse("Объявленный без скобок метод не должен предлагаться повторно: " + names,
				names.contains("BUG[]"));
	}

	public void testClassDirectiveInsideCommentDoesNotChangeMainScope() {
		LookupElement[] elements = complete(
				"commented_class.p",
				"@main[]\n"
						+ "^main_target[$value]\n"
						+ "^rem{\n"
						+ "@CLASS\n"
						+ "Ignored\n"
						+ "}\n"
						+ "@main_<caret>"
		);

		List<String> names = lookupStrings(elements);
		assertTrue("@CLASS внутри комментария не должен менять область MAIN: " + names,
				names.contains("main_target[value]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testCallsFromAnotherFileAreIgnored() {
		createParser3FileInDir(
				"www/neighbor.p",
				"@main[]\n^foreign_method[$value]\n"
		);
		LookupElement[] elements = complete(
				"current_file_only.p",
				"@main[]\n@foreign<caret>"
		);

		assertFalse("Вызов из соседнего файла не должен попадать в completion: "
						+ lookupStrings(elements),
				lookupStrings(elements).contains("foreign_method[value]"));
	}

	public void testSelectingSuggestionInsertsDeclarationAndInvalidatesCandidates() {
		configure(
				"insert_and_invalidate.p",
				"@main[]\n"
						+ "^new_method[$x;$y]\n"
						+ "@new_<caret>"
		);
		myFixture.complete(CompletionType.BASIC);
		selectCompletion("new_method[x;y]");

		assertEquals("Выбор должен вставить полное объявление и новую строку",
				"@main[]\n^new_method[$x;$y]\n@new_method[x;y]\n",
				myFixture.getEditor().getDocument().getText());

		myFixture.type("@new_");
		LookupElement[] second = myFixture.complete(CompletionType.BASIC);
		assertFalse("После создания метод не должен предлагаться повторно: "
						+ lookupStrings(second),
				lookupStrings(second).contains("new_method[x;y]"));
	}

	public void testDigitInPartialNameKeepsAutomaticPopup() {
		configure(
				"digit_autopopup.p",
				"@main[]\n"
						+ "^new_method_2[$value]\n"
						+ "@new_method_<caret>"
		);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(
				CompletionAutoPopupHandler.ourTestingAutopopup,
				Boolean.TRUE,
				() -> {
					myFixture.type("2");
					com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
					try {
						AutoPopupController.getInstance(getProject())
								.waitForDelayedActions(5, TimeUnit.SECONDS);
					} catch (java.util.concurrent.TimeoutException e) {
						throw new AssertionError("Не дождались popup после цифры в имени метода", e);
					}
					com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
					lookupHolder[0] = waitForActiveLookupWithItems();
				}
		);

		Lookup lookup = lookupHolder[0];
		assertNotNull("После цифры должен быть открыт popup", lookup);
		LookupElement[] elements = lookup.getItems().toArray(LookupElement.EMPTY_ARRAY);
		assertTrue("Popup должен содержать полное объявление: " + lookupStrings(elements),
				lookupStrings(elements).contains("new_method_2[value]"));
		assertCurrentItemIsFirst(elements);
	}

	public void testNonTailPrefixEditInvalidatesOffsetMapping() {
		String filler = "x".repeat(160);
		configure(
				"non_tail_edit.p",
				"@main[]\n"
						+ "^target[$first]\n"
						+ filler + "\n"
						+ "^target[$second]\n"
						+ "@ab<caret>"
		);

		VirtualFile file = myFixture.getFile().getVirtualFile();
		Document document = myFixture.getEditor().getDocument();
		int originalCaret = myFixture.getCaretOffset();
		P3MissingMethodDeclarationCache cache =
				P3MissingMethodDeclarationCache.getInstance(getProject());
		assertCandidateParameters(
				cache.getCandidates(file, document.getCharsSequence(), originalCaret),
				"target",
				List.of("second")
		);

		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.insertString(originalCaret, "x".repeat(96)));
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.insertString(originalCaret, "y"));

		assertCandidateParameters(
				cache.getCandidates(file, document.getCharsSequence(), originalCaret + 1),
				"target",
				List.of("second")
		);
	}

	public void testDigitAutoPopupWithOpenLookupDoesNotCommitUnrelatedDocument() {
		configure(
				"local_commit.p",
				"@main[]\n"
						+ "^new_method_2[$value]\n"
						+ "@new_method_<caret>"
		);
		LookupElement[] initialElements = myFixture.complete(CompletionType.BASIC);
		assertTrue("Исходный popup должен содержать варианты", initialElements != null
				&& initialElements.length > 0);
		assertNotNull("Исходный popup должен быть открыт",
				LookupManager.getActiveLookup(myFixture.getEditor()));

		VirtualFile unrelatedFile = createParser3FileInDir(
				"www/unrelated_document.p",
				"@main[]\n"
		);
		Document unrelatedDocument =
				FileDocumentManager.getInstance().getDocument(unrelatedFile);
		assertNotNull("Должен быть доступен соседний документ", unrelatedDocument);
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				unrelatedDocument.insertString(unrelatedDocument.getTextLength(), "$value[]\n"));
		PsiDocumentManager psiDocuments = PsiDocumentManager.getInstance(getProject());
		assertTrue("Соседний документ должен оставаться неподтверждённым до auto-popup",
				psiDocuments.isUncommited(unrelatedDocument));

		P3UseTypedHandler handler = new P3UseTypedHandler();
		handler.beforeCharTyped(
				'2',
				getProject(),
				myFixture.getEditor(),
				myFixture.getFile(),
				myFixture.getFile().getFileType()
		);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		assertTrue("Открытый popup не должен запускать лишнее подтверждение документов проекта",
				psiDocuments.isUncommited(unrelatedDocument));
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
			try {
				Thread.sleep(30);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание popup объявления метода", exception);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return LookupManager.getActiveLookup(myFixture.getEditor());
	}

	private LookupElement @NotNull [] complete(
			@NotNull String fileName,
			@NotNull String content
	) {
		configure(fileName, content);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		return elements != null ? elements : LookupElement.EMPTY_ARRAY;
	}

	private void configure(@NotNull String fileName, @NotNull String content) {
		VirtualFile file = createParser3FileInDir("www/" + fileName, content);
		myFixture.configureFromExistingVirtualFile(file);
	}

	private void selectCompletion(@NotNull String lookupString) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(element -> lookupString.equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Нет lookup item " + lookupString + ": " + lookupStrings(elements), target);
		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
	}

	private static @NotNull List<String> lookupStrings(LookupElement @NotNull [] elements) {
		return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
	}

	private static void assertCandidateParameters(
			@NotNull List<P3MissingMethodDeclarationCache.Candidate> candidates,
			@NotNull String methodName,
			@NotNull List<String> expected
	) {
		P3MissingMethodDeclarationCache.Candidate candidate = candidates.stream()
				.filter(item -> methodName.equals(item.methodName))
				.findFirst()
				.orElse(null);
		assertNotNull("Нет кандидата объявления " + methodName, candidate);
		assertEquals("Неверные параметры объявления " + methodName, expected, candidate.parameters);
	}

	private void assertCurrentItemIsFirst(LookupElement @NotNull [] elements) {
		assertTrue("Completion должен вернуть хотя бы один пункт", elements.length > 0);
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup должен быть открыт", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item", elements[0], lookup.getCurrentItem());
	}
}
