package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.TestModeFlags;
import com.intellij.util.ui.UIUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.completion.P3PseudoHashCompletionRegistry;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.settings.Parser3PseudoHashCompletionService;

import java.util.List;
import java.util.concurrent.TimeUnit;

public final class x48_InlineArgumentKeyCompletionTest extends Parser3TestCase {
	private static final String RENDER_METHOD = "\n@renderItem[item_id;start;end;setting][locals]\n"
			+ "^if(!($setting is 'hash')){$setting[^hash::create[]]}\n"
			+ "^if(!$setting.noHeader){$result[value]}\n"
			+ "$setting.detail\n$result[$setting.layout.title]\n";

	public void testFourthInlineArgumentUsesCalleeKeysAfterConditionalReset() {
		complete("@main[]\n$xxx[^self.renderItem[1;2;3;\n\t$.no<caret>\n]]\n" + RENDER_METHOD);
		assertItem("noHeader");
	}

	public void testMainCallAliasesUseSameParameterContract() {
		for (String call : List.of("renderItem", "self.renderItem", "MAIN:renderItem")) {
			complete("@main[]\n$xxx[^" + call + "[1;2;3;$.no<caret>]]\n" + RENDER_METHOD);
			assertItem("noHeader");
		}
	}

	public void testObjectAndStaticCallsKeepTargetClassIsolated() {
		for (String call : List.of("worker.render", "TestWorker:render")) {
			complete("@main[]\n$worker[^TestWorker::create[]]\n"
					+ "^" + call + "[$.re<caret>]\n"
					+ "\n@CLASS\nTestWorker\n@create[]\n@render[setting]\n$setting.required_key\n"
					+ "\n@CLASS\nOtherWorker\n@render[setting]\n$result[$setting.rejected_key]\n");
			assertItem("required_key");
			assertFalse(items().contains("rejected_key"));
		}
	}

	public void testParameterOrdinalDoesNotMergeOtherArguments() {
		complete("@main[]\n^render[1;$.ri<caret>;3]\n"
				+ "\n@render[first;second;third]\n$first.wrong_key\n$second.right_key\n$result[$third.wrong_key]\n");
		assertItem("right_key");
		assertFalse(items().contains("wrong_key"));
	}

	public void testConsecutiveGroupsFlattenSemicolonsForParameterOrdinal() {
		complete("@main[]\n^render[1;2][3;$.ri<caret>]\n"
				+ "\n@render[first;second;third;fourth]\n$third.wrong_key\n$result[$fourth.right_key]\n");
		assertItem("right_key");
	}

	public void testFifthArgumentIsNotLimitedByBuiltinConfigPositions() {
		complete("@main[]\n^render[1;2;3;4;$.ri<caret>]\n"
				+ "\n@render[first;second;third;fourth;fifth]\n$result[$fifth.right_key]\n");
		assertItem("right_key");
	}

	public void testNestedInlineHashUsesOnlyRequestedParameterPath() {
		complete("@main[]\n^renderItem[1;2;3;$.layout[$.ti<caret>]]\n" + RENDER_METHOD);
		assertItem("title");
		assertFalse(items().contains("noHeader"));
	}

	public void testVisibleUseMethodUsesSameContract() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/helpers.p", RENDER_METHOD);
		createParser3FileWithCaret("www/page.p", "@main[]\n^use[helpers.p]\n"
				+ "^renderItem[1;2;3;$.no<caret>]\n");
		myFixture.complete(CompletionType.BASIC);
		assertItem("noHeader");
	}

	public void testUnknownMethodDoesNotUseOtherMethodParameterKeys() {
		complete("@main[]\n^unknown[1;2;3;$.no<caret>]\n" + RENDER_METHOD);
		assertFalse(items().contains("noHeader"));
	}

	public void testDynamicParameterKeyIsNotSuggestedAsLiteralWildcard() {
		complete("@main[]\n^render[$.<caret>;key]\n"
				+ "\n@render[options;key]\n$result[$options.[$key] $options.title]\n");
		assertItem("title");
		assertFalse("Неизвестное динамическое имя нельзя предлагать как буквальный ключ", items().contains("*"));
	}

	public void testPlainHashAssignmentDoesNotUseNearbyCallContract() {
		complete("@main[]\n^renderItem[1;2;3]\n$data[$.no<caret>]\n" + RENDER_METHOD);
		assertFalse(items().contains("noHeader"));
	}

	public void testConstructorUsesItsOwnParameterContract() {
		complete("@main[]\n$worker[^TestWorker::create[$.re<caret>]]\n"
				+ "\n@CLASS\nTestWorker\n@create[setting]\n$result[$setting.required_key]\n");
		assertItem("required_key");
	}

	public void testClassSelfAndBaseKeepEffectiveMethodSelection() {
		String classes = "\n@render[setting]\n$result[$setting.rejected_key]\n"
				+ "\n@CLASS\nTestBase\n@render[setting]\n$result[$setting.required_key]\n"
				+ "\n@CLASS\nTestChild\n@BASE\nTestBase\n@run[]\n";
		for (String call : List.of("self.render", "BASE:render", "render")) {
			complete("@main[]\n" + classes + "^" + call + "[$.re<caret>]\n");
			assertItem("required_key");
			assertFalse(items().contains("rejected_key"));
		}
	}

	public void testTransitiveContractIsSharedWithVariableArguments() {
		complete("@main[]\n^relay[$.re<caret>]\n"
				+ "\n@relay[options]\n^render[$options]\n"
				+ "\n@render[data]\n$result[$data.required_key]\n");
		assertItem("required_key");
	}

	public void testUseOnlyModeDoesNotUseHiddenMethod() {
		Parser3ProjectSettings.getInstance(getProject()).setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("hidden.p", RENDER_METHOD);
		complete("@main[]\n^renderItem[1;2;3;$.no<caret>]\n");
		assertFalse(items().contains("noHeader"));
	}

	public void testEscapedAndNestedSemicolonsDoNotChangeParameterOrdinal() {
		complete("@main[]\n^render[text^;text;^helper[a;b];$.ri<caret>]\n"
				+ "\n@render[first;second;third]\n$result[$third.right_key]\n");
		assertItem("right_key");
	}

	public void testWarmCompletionReusesCalleeContract() {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			complete("@main[]\n^renderItem[1;2;3;$.no<caret>]\n" + RENDER_METHOD);
			assertItem("noHeader");
			long computations = P3CompletionPerfLog.snapshotMetrics().getOrDefault("calleeParamReadContract.compute", 0L);
			assertTrue("Холодный запрос должен построить контракт", computations > 0);
			LookupManager.getInstance(getProject()).hideActiveLookup();
			myFixture.complete(CompletionType.BASIC);
			assertItem("noHeader");
			assertEquals("Повторный popup не должен пересчитывать контракт", computations,
					(long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("calleeParamReadContract.compute", 0L));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testCalleeEditInvalidatesParameterContract() {
		complete("@main[]\n^renderItem[1;2;3;$.no<caret>]\n" + RENDER_METHOD);
		assertItem("noHeader");
		LookupManager.getInstance(getProject()).hideActiveLookup();
		WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			int offset = myFixture.getEditor().getDocument().getText().indexOf("$setting.noHeader");
			myFixture.getEditor().getDocument().replaceString(offset + "$setting.".length(),
					offset + "$setting.noHeader".length(), "noTitle");
		});
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		myFixture.complete(CompletionType.BASIC);
		assertItem("noTitle");
		assertFalse(items().contains("noHeader"));
	}

	public void testExplicitUserConfigurationKeepsPriority() {
		Parser3PseudoHashCompletionService service = Parser3PseudoHashCompletionService.getInstance();
		String previous = service.getConfigJson();
		try {
			service.setConfigJson("[{\"targets\":[{\"operator\":\"renderItem\",\"type\":\"colon3\"}],"
					+ "\"params\":[{\"name\":\"noCustom\",\"brackets\":\"()\"}]}]");
			P3PseudoHashCompletionRegistry.clearCaches();
			complete("@main[]\n^renderItem[1;2;3;$.no<caret>]\n" + RENDER_METHOD);
			assertItem("noCustom");
			assertFalse(items().contains("noHeader"));
		} finally {
			service.setConfigJson(previous);
			P3PseudoHashCompletionRegistry.clearCaches();
		}
	}

	public void testInsertPreservesCallAndAddsValueBrackets() {
		String source = "@main[]\n$xxx[^self.renderItem[1;2;3;\n\t$.no<caret>\n]]\n" + RENDER_METHOD;
		complete(source);
		LookupElement item = assertItem("noHeader");
		LookupElementPresentation presentation = new LookupElementPresentation();
		item.renderElement(presentation);
		assertEquals("$.noHeader[]", presentation.getItemText());
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
		myFixture.checkResult(source.replace("$.no<caret>", "$.noHeader[<caret>]"));
	}

	public void testAutoPopupOnDotAndPartialPrefixSelectsFirstItem() {
		createParser3FileWithCaret("inline_auto.p", "@main[]\n"
				+ "^renderItem[1;2;3;$<caret>]\n" + RENDER_METHOD);
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			assertSelectedFirst(waitForLookup("noHeader"));
			myFixture.type("n");
			Lookup lookup = waitForLookup("noHeader");
			assertSelectedFirst(lookup);
			assertEquals(List.of("noHeader"), lookup.getItems().stream().map(LookupElement::getLookupString).toList());
			LookupElementPresentation presentation = new LookupElementPresentation();
			lookup.getCurrentItem().renderElement(presentation);
			assertEquals("$.noHeader[]", presentation.getItemText());
		});
	}

	private void complete(String content) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		createParser3File("inline.p", content);
		myFixture.complete(CompletionType.BASIC);
	}

	private List<String> items() {
		Lookup lookup = myFixture.getLookup();
		return lookup != null ? lookup.getItems().stream().map(LookupElement::getLookupString).toList() : List.of();
	}

	private LookupElement assertItem(String name) {
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Должен открыться lookup с " + name, lookup);
		assertEquals("Ключ должен быть единственным: " + items(), 1L,
				lookup.getItems().stream().filter(item -> name.equals(item.getLookupString())).count());
		assertSelectedFirst(lookup);
		return lookup.getItems().stream().filter(item -> name.equals(item.getLookupString())).findFirst().orElseThrow();
	}

	private void assertSelectedFirst(Lookup lookup) {
		assertNotNull("Должен открыться popup", lookup);
		assertFalse("Popup не должен быть пустым", lookup.getItems().isEmpty());
		assertNotNull("Первый пункт должен быть выбран", lookup.getCurrentItem());
		assertEquals(lookup.getItems().get(0), lookup.getCurrentItem());
	}

	private Lookup waitForLookup(String name) {
		for (int attempt = 0; attempt < 30; attempt++) {
			UIUtil.dispatchAllInvocationEvents();
			Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
			if (lookup != null && lookup.getItems().stream().anyMatch(item -> name.equals(item.getLookupString()))) return lookup;
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(100, TimeUnit.MILLISECONDS);
			} catch (java.util.concurrent.TimeoutException ignored) {
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервано ожидание inline hash popup", exception);
			}
		}
		UIUtil.dispatchAllInvocationEvents();
		return LookupManager.getActiveLookup(myFixture.getEditor());
	}
}
