package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;

/**
 * Проверяет parity вложенных объектных цепочек с обычным, self и MAIN receiver-ом.
 */
public final class x31_MainObjectChainParityTest extends Parser3TestCase {
	private static final String AUTO_CONTENT =
			"@USE\n"
					+ "/classes/site.p\n"
					+ "/classes/SqlService.p\n"
					+ "/classes/SyntheticSite.p\n"
					+ "\n"
					+ "@auto[]\n"
					+ "$site[^site::create[]]\n"
					+ "$syntheticSite[^SyntheticSite::create[]]\n";

	private static final String SITE_CONTENT =
			"@CLASS\n"
					+ "site\n"
					+ "\n"
					+ "@auto[]\n"
					+ "$self.ready(true)\n"
					+ "\n"
					+ "@create[setting][locals]\n"
					+ "^use[/classes/SqlService.p]\n"
					+ "^if($self.oSQL.synthetic){$seen(true)}\n"
					+ "^if($self.oSql.synthetic){$seen(true)}\n"
					+ "$self.oSQL[^SqlService::create[$MAIN:SQL_CONNECT;\n"
					+ "\t$.debug(1)\n"
					+ "]]\n"
					+ "$self.oSql[$self.oSQL]\n"
					+ "$result[$self]\n"
					+ "\n"
					+ "@GET_profile[]\n"
					+ "$result[$.id[1] $.name[test_item]]\n";

	private static final String SQL_CONTENT =
			"@CLASS\n"
					+ "SqlService\n"
					+ "\n"
					+ "@create[][locals]\n"
					+ "$result[$self]\n"
					+ "\n"
					+ "@table[query]\n"
					+ "$result[^table::sql{$query}]\n";

	private static final String SYNTHETIC_SITE_CONTENT =
			"@CLASS\n"
					+ "SyntheticSite\n"
					+ "\n"
					+ "@create[][locals]\n"
					+ "^if($self.fallback.child){$result[found]}\n"
					+ "$result[$self]\n";

	private static final String CLASS_PROBE_CONTENT =
			"@CLASS\n"
					+ "PageData\n"
					+ "\n"
					+ "@OPTIONS\n"
					+ "locals\n"
					+ "\n"
					+ "@create[]\n"
					+ "$self.oSql[$MAIN:site.oSql]\n"
					+ "\n"
					+ "@run[][locals]\n"
					+ "^MAIN:site.oSQL.\n"
					+ "^MAIN:site.oSql.\n"
					+ "^MAIN:syntheticSite.fallback.\n";

	private VirtualFile siteFile;
	private VirtualFile sqlFile;
	private VirtualFile mainProbeFile;
	private VirtualFile classProbeFile;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		createParser3FileInDir("www/auto.p", AUTO_CONTENT);
		setMainAuto("www/auto.p");
		siteFile = createParser3FileInDir("www/classes/site.p", SITE_CONTENT);
		sqlFile = createParser3FileInDir("www/classes/SqlService.p", SQL_CONTENT);
		createParser3FileInDir("www/classes/SyntheticSite.p", SYNTHETIC_SITE_CONTENT);
		mainProbeFile = createParser3FileInDir(
				"www/main_probe.p",
				"@main[]\n^MAIN:site.oSQL.table[]\n");
		classProbeFile = createParser3FileInDir(
				"www/class_probe.p",
				CLASS_PROBE_CONTENT);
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

	public void testResolverKeepsTypeAndCaseSensitiveRealSourcesForAllRootForms() {
		for (String chain : List.of("site.oSQL", "self.site.oSQL", "MAIN:site.oSQL")) {
			assertResolvedObjectProperty(
					chain,
					"oSQL",
					SITE_CONTENT.indexOf("$self.oSQL[^SqlService")
			);
		}

		for (String chain : List.of("site.oSql", "self.site.oSql", "MAIN:site.oSql")) {
			assertResolvedObjectProperty(
					chain,
					"oSql",
					SITE_CONTENT.indexOf("$self.oSql[$self.oSQL]")
			);
		}
	}

	public void testCompletionKeepsTableAndFirstSelectionForAllRootForms() {
		List<String> receivers = List.of(
				"site.oSQL",
				"site.oSql",
				"self.site.oSQL",
				"self.site.oSql",
				"MAIN:site.oSQL",
				"MAIN:site.oSql"
		);

		for (int i = 0; i < receivers.size(); i++) {
			assertTableCompletion(receivers.get(i), i);
		}
	}

	public void testNavigationKeepsExactPropertyAliasAndMethodTargets() {
		List<String> caretExpressions = List.of(
				"^site.oSQL.table[]",
				"^site.oSql.table[]",
				"^self.site.oSQL.table[]",
				"^self.site.oSql.table[]",
				"^MAIN:site.oSQL.table[]",
				"^MAIN:site.oSql.table[]"
		);
		List<String> dollarExpressions = List.of(
				"$site.oSQL",
				"$site.oSql",
				"$self.site.oSQL",
				"$self.site.oSql",
				"$MAIN:site.oSQL",
				"$MAIN:site.oSql"
		);
		for (int i = 0; i < caretExpressions.size(); i++) {
			String expression = caretExpressions.get(i);
			NavigationFixture fixture = createNavigationFixture(expression, "caret_" + i);
			String propertyName = expression.contains("oSQL") ? "oSQL" : "oSql";
			assertNavigationTarget(
					fixture.file,
					offsetInExpression(fixture.content, expression, propertyName),
					siteFile,
					propertyOffset(propertyName)
			);
			assertNavigationNamedTarget(
					fixture.file,
					offsetInExpression(fixture.content, expression, "table"),
					sqlFile,
					"table"
			);
		}

		for (int i = 0; i < dollarExpressions.size(); i++) {
			String expression = dollarExpressions.get(i);
			NavigationFixture fixture = createNavigationFixture(expression, "dollar_" + i);
			String propertyName = expression.contains("oSQL") ? "oSQL" : "oSql";
			assertNavigationTarget(
					fixture.file,
					offsetInExpression(fixture.content, expression, propertyName),
					siteFile,
					propertyOffset(propertyName)
			);
		}

		String wrongCase = "^MAIN:site.osql.table[]";
		NavigationFixture wrongCaseFixture = createNavigationFixture(wrongCase, "wrong_case");
		assertNoNavigationTarget(
				wrongCaseFixture.file,
				offsetInExpression(wrongCaseFixture.content, wrongCase, "osql")
		);
		assertNoNavigationTarget(
				wrongCaseFixture.file,
				offsetInExpression(wrongCaseFixture.content, wrongCase, "table")
		);
	}

	public void testGetterRemainsAvailableBesideExplicitClassProperties() {
		VirtualFile completionFile = createParser3FileInDir(
				"www/getter_completion.p",
				classUsageContent("GetterPage", "^MAIN:site.<caret>"));
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(completionFile);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		assertNotNull("Completion должен вернуть свойства и getter", elements);
		List<LookupElement> profileItems = Arrays.stream(elements)
				.filter(element -> "profile".equals(element.getLookupString())
						|| "profile.".equals(element.getLookupString()))
				.toList();
		assertEquals("Getter profile должен встречаться один раз", 1, profileItems.size());
		P3ResolvedElement profile = profileItems.get(0).getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull("Getter completion должен нести общий resolved element", profile);
		assertEquals(siteFile, profile.navigationFile);
		assertEquals(SITE_CONTENT.indexOf("@GET_profile"), profile.navigationOffset);
		assertCurrentItemIsFirst(elements);
		LookupManager.getInstance(getProject()).hideActiveLookup();

		String navigationContent = classUsageContent("GetterNavigationPage", "^MAIN:site.profile");
		VirtualFile navigationFile = createParser3FileInDir(
				"www/getter_navigation.p",
				navigationContent);
		commitAndWait();
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("profile"),
				siteFile,
				SITE_CONTENT.indexOf("@GET_profile")
		);
	}

	public void testSyntheticOnlyReadChainStillProvidesNestedShape() {
		P3ResolveResult result = resolve(
				"MAIN:syntheticSite.fallback",
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ,
				true
		);

		assertNotNull("Synthetic-only read-chain должен продолжать разрешаться", result);
		assertNotNull("Synthetic-only read-chain должен иметь hash shape", result.currentShape.hashKeys);
		assertTrue("Synthetic-only shape должен содержать child: " + result.currentShape.hashKeys,
				result.currentShape.hashKeys.containsKey("child"));
	}

	private void assertResolvedObjectProperty(
			@NotNull String chain,
			@NotNull String expectedName,
			int expectedOffset
	) {
		P3ResolveResult typeResult = resolve(
				chain,
				P3ResolverContext.Mode.TYPE_INFERENCE,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Type resolver должен разрешить " + chain, typeResult);
		assertEquals("Receiver должен иметь тип SqlService для " + chain,
				"SqlService", typeResult.currentShape.className);

		P3ResolveResult navigationResult = resolve(
				chain,
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Navigation resolver должен разрешить " + chain, navigationResult);
		P3ResolvedSegment segment = lastSegment(navigationResult);
		assertEquals(expectedName, segment.lookupName);
		assertEquals("Segment должен сохранить реальный source file для " + chain,
				siteFile, segment.navigationFile);
		assertEquals("Segment должен сохранить точный case-sensitive source для " + chain,
				expectedOffset, segment.navigationOffset);

		if (chain.startsWith("MAIN:")) {
			P3ResolveResult completionWithoutFastPath = resolveForCompletion(chain, false);
			assertEquals("Completion resolver без root fast-path должен сохранить тип SqlService для " + chain,
					"SqlService", completionWithoutFastPath.currentShape.className);

			P3ResolveResult completionResult = resolveForCompletion(chain, true);
			assertEquals("Completion resolver должен сохранить тип SqlService для " + chain
					+ ": " + describeResult(completionResult),
					"SqlService", completionResult.currentShape.className);
			assertEquals("Completion resolver должен вернуть table один раз для " + chain
						+ ": " + completionResult.completionItems.stream()
						.map(element -> element.lookupName).toList(),
					1,
					completionResult.completionItems.stream()
							.filter(element -> "table".equals(element.lookupName))
							.count());
		}
	}

	private void assertTableCompletion(@NotNull String receiver, int index) {
		String usage = "^" + receiver + ".<caret>";
		String content = receiver.startsWith("MAIN:")
				? classUsageContent("CompletionPage" + index, usage)
				: "@main[]\n" + usage + "\n";
		VirtualFile file = createParser3FileInDir(
				"www/completion_" + index + ".p",
				content);
		commitAndWait();
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);

		assertNotNull("Completion должен вернуть table для " + receiver, elements);
		List<LookupElement> tableItems = Arrays.stream(elements)
				.filter(element -> "table".equals(element.getLookupString()))
				.toList();
		assertEquals("table должен встречаться один раз для " + receiver
					+ ": " + Arrays.stream(elements).map(LookupElement::getLookupString).toList(),
				1, tableItems.size());
		assertCurrentItemIsFirst(elements);
		P3ResolvedElement table = tableItems.get(0).getUserData(
				P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
		assertNotNull("table completion должен нести общий resolved element для " + receiver, table);
		assertEquals(sqlFile, table.navigationFile);
		assertEquals(SQL_CONTENT.indexOf("@table"), table.navigationOffset);
		LookupManager.getInstance(getProject()).hideActiveLookup();
	}

	private @NotNull P3ResolveResult resolve(
			@NotNull String chain,
			@NotNull P3ResolverContext.Mode mode,
			@NotNull P3ResolverContext.LookupMode lookupMode,
			boolean completionItemsRequired
	) {
		VirtualFile contextFile = chain.startsWith("MAIN:") ? classProbeFile : mainProbeFile;
		int offset = Math.toIntExact(contextFile.getLength());
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), contextFile, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				chain,
				new P3ResolverContext(
						getProject(),
						contextFile,
						offset,
						scopeContext.getVariableSearchFiles(),
						mode,
						lookupMode,
						completionItemsRequired
				)
		);
		assertNotNull("Resolver должен вернуть результат для " + chain, result);
		return result;
	}

	private @NotNull P3ResolveResult resolveForCompletion(@NotNull String chain, boolean rootFastPath) {
		VirtualFile contextFile = chain.startsWith("MAIN:") ? classProbeFile : mainProbeFile;
		String marker = "^" + chain + ".";
		int markerOffset = CLASS_PROBE_CONTENT.indexOf(marker);
		assertTrue("Class probe должен содержать " + marker, markerOffset >= 0);
		int offset = markerOffset + marker.length();
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		variableIndex.registerChainCompletionPrefix(contextFile, offset, offset);
		P3ScopeContext scopeContext = variableIndex.getScopeContextForCompletion(contextFile, offset);
		P3ResolveResult result = variableIndex.resolveChainResult(
				chain,
				new P3ResolverContext(
						getProject(),
						contextFile,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.CALL
				)
						.withCompletionPrefix("")
						.withRootCompletionShapeFastPath(rootFastPath),
				scopeContext.getClassSearchFiles(),
				scopeContext.hasAutouse()
		);
		assertNotNull("Completion resolver должен вернуть результат для " + chain, result);
		return result;
	}

	private static @NotNull P3ResolvedSegment lastSegment(@NotNull P3ResolveResult result) {
		if (result.resolvedSegments.isEmpty()) {
			throw new AssertionError("Resolver result не содержит сегментов для " + result.chain);
		}
		return result.resolvedSegments.get(result.resolvedSegments.size() - 1);
	}

	private static @NotNull String describeResult(@NotNull P3ResolveResult result) {
		return "shape=" + result.currentShape.className
				+ ", receiver=" + (result.receiverValue != null ? result.receiverValue.shape.className : "null")
				+ ", segments=" + result.resolvedSegments.stream()
				.map(segment -> segment.lookupName + ":" + segment.kind + ":" + segment.shape.className
						+ ":" + (segment.navigationFile != null ? segment.navigationFile.getName() : "null")
						+ ":" + segment.navigationOffset)
				.toList()
				+ ", items=" + result.completionItems.stream()
				.map(element -> element.lookupName + ":" + element.kind + ":" + element.shape.className)
				.toList();
	}

	private int propertyOffset(@NotNull String propertyName) {
		return "oSQL".equals(propertyName)
				? SITE_CONTENT.indexOf("$self.oSQL[^SqlService")
				: SITE_CONTENT.indexOf("$self.oSql[$self.oSQL]");
	}

	private NavigationFixture createNavigationFixture(
			@NotNull String expression,
			@NotNull String suffix
	) {
		String content = expression.contains("MAIN:")
				? classUsageContent("NavigationPage" + suffix.replace('_', 'x'), expression)
				: "@main[]\n" + expression + "\n";
		VirtualFile file = createParser3FileInDir(
				"www/navigation_" + suffix + ".p",
				content);
		commitAndWait();
		return new NavigationFixture(file, content);
	}

	private static @NotNull String classUsageContent(
			@NotNull String className,
			@NotNull String expression
	) {
		return "@CLASS\n"
				+ className + "\n"
				+ "\n"
				+ "@OPTIONS\n"
				+ "locals\n"
				+ "\n"
				+ "@create[]\n"
				+ "$self.oSql[$MAIN:site.oSql]\n"
				+ "\n"
				+ "@run[][locals]\n"
				+ expression + "\n";
	}

	private static int offsetInExpression(
			@NotNull String content,
			@NotNull String expression,
			@NotNull String name
	) {
		int expressionOffset = content.indexOf(expression);
		if (expressionOffset < 0) throw new AssertionError("Нет expression " + expression);
		int nameOffset = expression.indexOf(name);
		if (nameOffset < 0) throw new AssertionError("Нет " + name + " в " + expression);
		return expressionOffset + nameOffset;
	}

	private void assertNavigationTarget(
			@NotNull VirtualFile file,
			int clickOffset,
			@NotNull VirtualFile expectedFile,
			int expectedOffset
	) {
		PsiElement[] targets = findNavigationTargets(file, clickOffset);
		assertTrue("Navigation target не должен быть пустым для "
				+ file.getName() + ":" + clickOffset, targets.length > 0);
		assertEquals("Navigation должна вести в правильный файл",
				expectedFile, targets[0].getContainingFile().getVirtualFile());
		assertEquals("Navigation должна вести к правильному offset",
				expectedOffset, targets[0].getTextOffset());
	}

	private void assertNavigationNamedTarget(
			@NotNull VirtualFile file,
			int clickOffset,
			@NotNull VirtualFile expectedFile,
			@NotNull String expectedName
	) {
		PsiElement[] targets = findNavigationTargets(file, clickOffset);
		assertTrue("Navigation target метода не должен быть пустым", targets.length > 0);
		assertEquals(expectedFile, targets[0].getContainingFile().getVirtualFile());
		assertTrue("Navigation target метода должен иметь имя",
				targets[0] instanceof com.intellij.psi.impl.FakePsiElement);
		assertEquals(expectedName,
				((com.intellij.psi.impl.FakePsiElement) targets[0]).getName());
	}

	private void assertNoNavigationTarget(@NotNull VirtualFile file, int clickOffset) {
		PsiElement[] targets = findNavigationTargets(file, clickOffset);
		assertEquals("Неверный регистр не должен иметь navigation target",
				0, targets.length);
	}

	private PsiElement @NotNull [] findNavigationTargets(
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
		return targets != null ? targets : PsiElement.EMPTY_ARRAY;
	}

	private void assertCurrentItemIsFirst(LookupElement @NotNull [] elements) {
		assertTrue("Completion должен вернуть хотя бы один item", elements.length > 0);
		assertNotNull("Lookup должен быть открыт", myFixture.getLookup());
		assertNotNull("Первый lookup item должен быть выбран",
				myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private static final class NavigationFixture {
		final @NotNull VirtualFile file;
		final @NotNull String content;

		NavigationFixture(@NotNull VirtualFile file, @NotNull String content) {
			this.file = file;
			this.content = content;
		}
	}
}
