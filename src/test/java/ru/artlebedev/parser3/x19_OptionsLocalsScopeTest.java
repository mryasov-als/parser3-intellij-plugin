package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.index.P3HashEntry;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Regression-тесты для Parser3-семантики @OPTIONS locals в MAIN-файлах.
 */
public class x19_OptionsLocalsScopeTest extends Parser3TestCase {

	public void testMainOptionsLocalsHidesLaterUseBareAssignmentsFromResolverCompletionAndNavigation() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String autoContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@load_items[id]\n" +
						"$items_data\n" +
						"$items_data.<caret>\n";
		String functionsContent =
				"@build_items[source;target;list]\n" +
						"$items_data[\n" +
						"\t$.local_key[test_value]\n" +
						"]\n";
		VirtualFile autoFile = createParser3FileInDir("www/app/auto.p", autoContent);
		VirtualFile functionsFile = createParser3FileInDir("www/app/functions.p", functionsContent);
		commitAndWait();

		int bareDollarOffset = autoContent.indexOf("$items_data\n");
		int dotUsageOffset = autoContent.indexOf("$items_data.") + 1;
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), autoFile, dotUsageOffset);
		assertTrue("Regression должен реально видеть functions.p через variableSearchFiles",
				scopeContext.getVariableSearchFiles().contains(functionsFile));
		assertTrue("@OPTIONS locals текущего MAIN должен наследоваться later ^use[] файлом",
				scopeContext.hasInheritedMainLocalsForSourceFile(functionsFile));

		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3VariableIndex.VisibleVariable variable =
				variableIndex.findVariable("items_data", scopeContext.getVariableSearchFiles(), autoFile, dotUsageOffset);
		assertFalse("@OPTIONS locals должен делать bare $items_data из later ^use[] локальным, а не global; source="
						+ (variable != null ? variable.file : null),
				variable != null && functionsFile.equals(variable.file));

		P3VariableIndex.VariableDefinitionLocation location =
				variableIndex.findVariableDefinitionLocation("items_data", scopeContext, bareDollarOffset);
		assertNull("Navigation resolver не должен вести $items_data в локальное присваивание functions.p; target="
				+ (location != null ? location.file + ":" + location.offset : "null"), location);

		Map<String, P3HashEntry> hashKeys =
				variableIndex.resolveCompletionHashKeys("items_data", scopeContext.getVariableSearchFiles(), autoFile, dotUsageOffset);
		assertTrue("$items_data. не должен получать hashKeys из локального присваивания functions.p: " + hashKeys,
				hashKeys == null || !hashKeys.containsKey("local_key"));

		List<String> names = getCompletionsFromExistingFile("www/app/auto.p");
		assertFalse("Completion $items_data. не должен показывать local_key из functions.p: " + names,
				names.contains("local_key"));

		assertNoNavigationTarget(autoFile, bareDollarOffset + 1);
	}

	public void testMainOptionsLocalsKeepsPlainReadFallbackToSelfGlobal() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String autoContent =
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.items_data[\n" +
						"\t$.global_key[test_value]\n" +
						"]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@load_items[id]\n" +
						"$items_data\n" +
						"$items_data.<caret>\n";
		String functionsContent =
				"@build_items[source;target;list]\n" +
						"$items_data[\n" +
						"\t$.local_key[test_value]\n" +
						"]\n";
		VirtualFile autoFile = createParser3FileInDir("www/app-fallback/auto.p", autoContent);
		createParser3FileInDir("www/app-fallback/functions.p", functionsContent);
		commitAndWait();

		List<String> names = getCompletionsFromExistingFile("www/app-fallback/auto.p");
		assertTrue("$items_data. должен сохранять Parser3 read fallback на $self.items_data: " + names,
				names.contains("global_key"));
		assertFalse("$items_data. не должен подмешивать local_key из локального functions.p: " + names,
				names.contains("local_key"));

		int bareDollarOffset = autoContent.indexOf("$items_data\n");
		int expectedGlobalOffset = autoContent.indexOf("$self.items_data");
		PsiElement[] targets = findNavigationTargets(autoFile, bareDollarOffset + 1);
		assertNotNull("$items_data должен навигировать к $self.items_data", targets);
		assertTrue("$items_data должен иметь navigation target", targets.length > 0);
		assertEquals("$items_data должен вести в auto.p с реальным $self.items_data",
				autoFile, targets[0].getContainingFile().getVirtualFile());
		assertEquals("$items_data должен вести к offset реального $self.items_data",
				expectedGlobalOffset, targets[0].getTextOffset());
	}

	public void testMainOptionsLocalsDoesNotAffectUseBeforeDirective() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String autoContent =
				"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@load_items[id]\n" +
						"$items_data\n" +
						"$items_data.<caret>\n";
		String functionsContent =
				"@build_items[source;target;list]\n" +
						"$items_data[\n" +
						"\t$.visible_key[test_value]\n" +
						"]\n";
		VirtualFile autoFile = createParser3FileInDir("www/app-before-options/auto.p", autoContent);
		VirtualFile functionsFile = createParser3FileInDir("www/app-before-options/functions.p", functionsContent);
		commitAndWait();

		int dotUsageOffset = autoContent.indexOf("$items_data.") + 1;
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), autoFile, dotUsageOffset);
		assertTrue("Regression должен реально видеть functions.p через variableSearchFiles",
				scopeContext.getVariableSearchFiles().contains(functionsFile));
		assertFalse("@OPTIONS locals после ^use[] не должен менять локальность уже подключённого файла",
				scopeContext.hasInheritedMainLocalsForSourceFile(functionsFile));

		List<String> names = getCompletionsFromExistingFile("www/app-before-options/auto.p");
		assertTrue("Completion $items_data. должен видеть global из functions.p, подключённого до @OPTIONS locals: " + names,
				names.contains("visible_key"));

		int bareDollarOffset = autoContent.indexOf("$items_data\n");
		int expectedFunctionsOffset = functionsContent.indexOf("$items_data");
		PsiElement[] targets = findNavigationTargets(autoFile, bareDollarOffset + 1);
		assertNotNull("$items_data должен навигировать в functions.p", targets);
		assertTrue("$items_data должен иметь navigation target", targets.length > 0);
		assertEquals("$items_data должен вести в functions.p, подключённый до @OPTIONS locals",
				functionsFile, targets[0].getContainingFile().getVirtualFile());
		assertEquals("$items_data должен вести к offset $items_data в functions.p",
				expectedFunctionsOffset, targets[0].getTextOffset());
	}

	private void commitAndWait() {
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	private @NotNull List<String> getCompletionsFromExistingFile(@NotNull String path) {
		VirtualFile file = myFixture.findFileInTempDir(path);
		assertNotNull("Файл не найден: " + path, file);
		myFixture.configureFromExistingVirtualFile(file);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private void assertNoNavigationTarget(@NotNull VirtualFile file, int clickOffset) {
		PsiElement[] targets = findNavigationTargets(file, clickOffset);
		assertTrue("Navigation target должен быть пустым, targets=" + Arrays.toString(targets),
				targets == null || targets.length == 0);
	}

	private PsiElement @NotNull [] findNavigationTargets(@NotNull VirtualFile file, int clickOffset) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(), myFixture.getEditor(), clickOffset);
		return targets != null ? targets : PsiElement.EMPTY_ARRAY;
	}
}
