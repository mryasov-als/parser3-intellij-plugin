package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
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
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.index.P3MethodFileIndex;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет общую структуру и источник хеш-геттера для автодополнения и навигации.
 */
public final class x32_GetterHashRootParityTest extends Parser3TestCase {
	private static final String CONTENT =
			"@CLASS\n"
					+ "TestPage\n"
					+ "\n"
					+ "@OPTIONS\n"
					+ "locals\n"
					+ "\n"
					+ "@create[]\n"
					+ "$self._storage[^hash::create[]]\n"
					+ "$result[$self]\n"
					+ "\n"
					+ "@prepare[]\n"
					+ "^if($self.work.is_store && $self.work.isMainPage){\n"
					+ "\t$result[$self.work.name]\n"
					+ "}\n"
					+ "\n"
					+ "@render[]\n"
					+ "^if($self.work.isMainPage){$result[$self.work.href]}\n"
					+ "\n"
					+ "@print[]\n"
					+ "<div class=\"wrapper\">\n"
					+ "\t^if($self.visible){\n"
					+ "\t\t<div class=\"content\">\n"
					+ "\t\t\t$self.wo\n"
					+ "\t\t\t$self.ti\n"
					+ "\t\t\t$self.typedTi\n"
					+ "\t\t\t$self.typed\n"
					+ "\t\t\t$self.work.isMainPage\n"
					+ "\t\t</div>\n"
					+ "\t}\n"
					+ "</div>\n"
					+ "\n"
					+ "@GET_work[]\n"
					+ "^if(!^self._storage.contains[work]){\n"
					+ "\t$itemId(1)\n"
					+ "\t$work[^hash::create[]]\n"
					+ "\t$work[$.tags[^hash::create[]]]\n"
					+ "\t^if($itemId){\n"
					+ "\t\t$work[^hash::sql{\n"
					+ "\t\t\tSELECT id, name FROM items WHERE id = $itemId\n"
					+ "\t\t}]\n"
					+ "\t\t$work[$work.[$itemId]]\n"
					+ "\t\t$work.name[^taint[as-is][$work.name]]\n"
					+ "\t\t$work.mainDir[/items/$work.name]\n"
					+ "\t}{\n"
					+ "\t\t$work.mainDir[/items/default]\n"
					+ "\t}\n"
					+ "\t$work.href[^work.mainDir.match[^^\\/items][i]{}]\n"
					+ "\t$work.isMainPage($MAIN:site.uri eq '$work.href/')\n"
					+ "\t$self._storage.work[$work]\n"
					+ "}\n"
					+ "$result[$self._storage.work]\n"
					+ "\n"
					+ "@GET_title[]\n"
					+ "$result[Test title]\n"
					+ "\n"
					+ "########################################\n"
					+ "# $result(string)\n"
					+ "########################################\n"
					+ "@GET_typedTitle[]\n"
					+ "Test typed title\n"
					+ "\n"
					+ "########################################\n"
					+ "# $result(int)\n"
					+ "########################################\n"
					+ "@GET_typedCount[]\n"
					+ "1\n"
					+ "\n"
					+ "########################################\n"
					+ "# $result(double)\n"
					+ "########################################\n"
					+ "@GET_typedRatio[]\n"
					+ "1.5\n"
					+ "\n"
					+ "########################################\n"
					+ "# $result(bool)\n"
					+ "########################################\n"
					+ "@GET_typedFlag[]\n"
					+ "1\n"
					+ "\n"
					+ "########################################\n"
					+ "# $result(void)\n"
					+ "########################################\n"
					+ "@GET_typedVoid[]\n";

	private VirtualFile file;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		file = createParser3FileInDir("www/classes/TestPage.p", CONTENT);
		commitAndWait();
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			LookupManager.getInstance(getProject()).hideActiveLookup();
		} finally {
			super.tearDown();
		}
	}

	public void testSelfRootCompletionAppendsDotForHashGetterAndSelectsFirstItem() {
		myFixture.configureFromExistingVirtualFile(file);
		int completionOffset = CONTENT.indexOf("\t\t\t$self.wo") + "\t\t\t$self.wo".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion $self.wo должен вернуть getter work", elements);
		List<LookupElement> workItems = Arrays.stream(elements)
				.filter(element -> "work".equals(element.getLookupString())
						|| "work.".equals(element.getLookupString()))
				.toList();
		assertEquals("Getter work должен встречаться один раз", 1, workItems.size());
		assertEquals("Внутренний lookup-id getter-а должен оставаться стабильным",
				"work", workItems.get(0).getLookupString());
		assertEquals("Hash-getter должен отображаться с точкой",
				"work.", LookupElementPresentation.renderElement(workItems.get(0)).getItemText());
		assertNotNull("Lookup должен быть открыт", myFixture.getLookup());
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testSelfRootHashGetterInsertionAppendsDot() {
		String insertionContent = CONTENT
				.replace("TestPage\n", "TestPageInsertion\n")
				.replace("@print[]\n", "@complete[]\n$self.wo\n\n@print[]\n")
				.replace("\t\t\t$self.wo\n", "\t\t\t$self.work\n");
		VirtualFile insertionFile = createParser3FileInDir(
				"www/classes/TestPageInsertion.p",
				insertionContent
		);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(insertionFile);
		int completionOffset = insertionContent.indexOf("$self.wo\n") + "$self.wo".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion $self.wo должен вернуть getter work", elements);
		assertTrue("Completion должен вернуть хотя бы один пункт", elements.length > 0);
		LookupElement workItem = Arrays.stream(elements)
				.filter(element -> "work".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion должен содержать getter work", workItem);
		assertEquals("Hash-getter должен отображаться с точкой",
				"work.", LookupElementPresentation.renderElement(workItem).getItemText());
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());

		myFixture.getLookup().setCurrentItem(workItem);
		myFixture.finishLookup('.');
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		String resultText = myFixture.getEditor().getDocument().getText();
		assertTrue("Выбор hash-getter-а должен вставить точку для следующего уровня: " + resultText,
				resultText.contains("@complete[]\n$self.work.\n"));
		assertFalse("Принятие hash-getter-а точкой не должно вставить две точки: " + resultText,
				resultText.contains("@complete[]\n$self.work..\n"));
	}

	public void testSelfRootHashGetterInsertionMovesCaretAfterExistingDot() {
		String insertionContent = CONTENT
				.replace("TestPage\n", "TestPageExistingDot\n")
				.replace("@print[]\n", "@complete[]\n$self.wo.\n\n@print[]\n")
				.replace("\t\t\t$self.wo\n", "\t\t\t$self.work\n");
		VirtualFile insertionFile = createParser3FileInDir(
				"www/classes/TestPageExistingDot.p",
				insertionContent
		);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(insertionFile);
		int completionOffset = insertionContent.indexOf("$self.wo.") + "$self.wo".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion перед существующей точкой должен вернуть getter work", elements);
		LookupElement workItem = Arrays.stream(elements)
				.filter(element -> "work".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion должен содержать getter work", workItem);
		myFixture.getLookup().setCurrentItem(workItem);
		myFixture.finishLookup('\n');
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		String resultText = myFixture.getEditor().getDocument().getText();
		String completedPrefix = "@complete[]\n$self.work.";
		assertTrue("Существующая точка должна сохраниться без дублирования",
				resultText.contains(completedPrefix + "\n"));
		assertFalse("После getter-а не должно появляться две точки",
				resultText.contains("@complete[]\n$self.work..\n"));
		assertEquals("Каретка должна оказаться после существующей точки",
				resultText.indexOf(completedPrefix) + completedPrefix.length(),
				myFixture.getCaretOffset());
	}

	public void testSelfRootHashGetterInsertionInsideHtmlOpensNestedPopup() {
		myFixture.configureFromExistingVirtualFile(file);
		int completionOffset = CONTENT.indexOf("\t\t\t$self.wo") + "\t\t\t$self.wo".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion внутри HTML должен вернуть getter work", elements);
		LookupElement workItem = Arrays.stream(elements)
				.filter(element -> "work".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion внутри HTML должен содержать getter work", workItem);
		myFixture.getLookup().setCurrentItem(workItem);
		myFixture.finishLookup('\n');
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		assertTrue("Выбор hash-getter-а внутри HTML должен восстановить строку с точкой",
				myFixture.getEditor().getDocument().getText().contains("\t\t\t$self.work.\n"));
		Lookup nestedLookup = waitForActiveLookupWithItems();
		assertNotNull("После work. внутри HTML должен открыться вложенный popup", nestedLookup);
		List<String> nestedItems = nestedLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.toList();
		assertTrue("Вложенный popup должен содержать href: " + nestedItems,
				nestedItems.contains("href"));
		assertTrue("Вложенный popup должен содержать isMainPage: " + nestedItems,
				nestedItems.contains("isMainPage"));
		assertNotNull("Первый элемент вложенного popup должен быть выбран", nestedLookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый элемент вложенного popup",
				nestedLookup.getItems().get(0), nestedLookup.getCurrentItem());
	}

	public void testSelfGetterHashKeyNavigationUsesExactRealAssignmentSource() {
		int usageOffset = CONTENT.indexOf("$self.work.isMainPage")
				+ "$self.work.".length()
				+ 1;
		int expectedOffset = CONTENT.indexOf("$work.isMainPage($MAIN:site.uri") + "$work.".length();
		int adjacentOffset = CONTENT.indexOf("$work.href[") + "$work.".length();

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, usageOffset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"self.work.isMainPage",
				new P3ResolverContext(
						getProject(),
						file,
						usageOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть self.work.isMainPage", result);
		assertFalse("Resolver должен вернуть segment isMainPage", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Последним должен быть segment isMainPage", "isMainPage", segment.lookupName);
		assertEquals("Segment должен вести в файл реального присваивания", file, segment.navigationFile);
		assertEquals("Segment должен вести на isMainPage, а не на соседний href",
				expectedOffset, segment.navigationOffset);
		assertFalse("Synthetic/read-chain не должен выигрывать у реального isMainPage",
				segment.navigationOffset == adjacentOffset);

		PsiElement[] targets = findNavigationTargets(usageOffset);
		assertTrue("Ctrl+Click должен вернуть navigation target", targets.length > 0);
		assertEquals("Ctrl+Click должен вести в файл реального присваивания",
				file, targets[0].getContainingFile().getVirtualFile());
		assertEquals("Ctrl+Click должен вести на точный ключ isMainPage",
				expectedOffset, targets[0].getTextOffset());
	}

	public void testSelfRootCompletionKeepsUntypedGetterWithoutDot() {
		myFixture.configureFromExistingVirtualFile(file);
		int completionOffset = CONTENT.indexOf("\t\t\t$self.ti") + "\t\t\t$self.ti".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion $self.ti должен вернуть getter title", elements);
		List<String> titleItems = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.filter(name -> "title".equals(name) || "title.".equals(name))
				.toList();
		assertEquals("Getter без доказанного типа должен встречаться один раз без точки",
				List.of("title"), titleItems);
		LookupElement titleItem = Arrays.stream(elements)
				.filter(element -> "title".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion должен содержать getter title", titleItem);
		assertEquals("Getter без доказанного структурного типа должен отображаться без точки",
				"title", LookupElementPresentation.renderElement(titleItem).getItemText());
		assertNotNull("Lookup scalar getter-а должен быть открыт", myFixture.getLookup());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testSelfRootCompletionKeepsTypedScalarGetterWithoutDot() {
		myFixture.configureFromExistingVirtualFile(file);
		int completionOffset = CONTENT.indexOf("\t\t\t$self.typedTi")
				+ "\t\t\t$self.typedTi".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion должен вернуть typed scalar getter", elements);
		LookupElement titleItem = Arrays.stream(elements)
				.filter(element -> "typedTitle".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Completion должен содержать getter typedTitle", titleItem);
		assertEquals("Completion должен сохранить документированный тип scalar getter-а",
				"string", LookupElementPresentation.renderElement(titleItem).getTypeText());
		assertEquals("Typed scalar getter должен отображаться без точки",
				"typedTitle", LookupElementPresentation.renderElement(titleItem).getItemText());
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());

		myFixture.getLookup().setCurrentItem(titleItem);
		myFixture.finishLookup('\n');
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		String resultText = myFixture.getEditor().getDocument().getText();
		assertTrue("Typed scalar getter должен вставляться без точки: " + resultText,
				resultText.contains("\t\t\t$self.typedTitle\n"));
		assertFalse("Typed scalar getter не должен открывать dot-chain: " + resultText,
				resultText.contains("\t\t\t$self.typedTitle.\n"));
	}

	public void testSelfRootCompletionKeepsEveryBuiltinScalarGetterWithoutDot() {
		myFixture.configureFromExistingVirtualFile(file);
		int completionOffset = CONTENT.indexOf("\t\t\t$self.typed\n")
				+ "\t\t\t$self.typed".length();
		myFixture.getEditor().getCaretModel().moveToOffset(completionOffset);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion должен вернуть типизированные scalar getter-ы", elements);
		java.util.Map<String, String> expectedTypes = java.util.Map.of(
				"typedTitle", "string",
				"typedCount", "int",
				"typedRatio", "double",
				"typedFlag", "bool",
				"typedVoid", "void"
		);
		for (java.util.Map.Entry<String, String> expected : expectedTypes.entrySet()) {
			LookupElement item = Arrays.stream(elements)
					.filter(element -> expected.getKey().equals(element.getLookupString()))
					.findFirst()
					.orElse(null);
			assertNotNull("Completion должен содержать getter " + expected.getKey(), item);
			LookupElementPresentation presentation = LookupElementPresentation.renderElement(item);
			assertEquals("Scalar getter должен сохранить документированный тип",
					expected.getValue(), presentation.getTypeText());
			assertEquals("Scalar getter должен отображаться без точки",
					expected.getKey(), presentation.getItemText());
		}
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testCancellationFixInvalidatesAllParserDependentIndexes() {
		assertTrue("Индекс variables должен быть новее версии до исправления отмены",
				new P3VariableFileIndex().getVersion() > 57);
		assertTrue("Индекс operations должен быть новее версии до исправления отмены",
				new P3OperationFileIndex().getVersion() > 10);
		assertTrue("Индекс methods должен быть новее версии до исправления отмены",
				new P3MethodFileIndex().getVersion() > 43);
	}

	private PsiElement @NotNull [] findNavigationTargets(int clickOffset) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);
		return targets != null ? targets : PsiElement.EMPTY_ARRAY;
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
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
				throw new AssertionError("Прервали ожидание вложенного popup getter-а", exception);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return LookupManager.getActiveLookup(myFixture.getEditor());
	}
}
