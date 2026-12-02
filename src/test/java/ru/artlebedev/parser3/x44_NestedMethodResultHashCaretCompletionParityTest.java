package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.Arrays;
import java.util.List;

/**
 * Проверяет тип вложенного hash-ключа результата пользовательского метода в caret-chain.
 */
public final class x44_NestedMethodResultHashCaretCompletionParityTest extends Parser3TestCase {
	private static final String SOURCE_TEMPLATE =
			"@main[]\n"
					+ "$mainData[^get_page_data[]]\n"
					+ "^mainData.years.contains[test]\n"
					+ "%EXPRESSION%\n"
					+ "\n"
					+ "@get_page_data[][locals]\n"
					+ "$years[^hash::create[]]\n"
					+ "$result[\n"
					+ "\t$.years[$years]\n"
					+ "\t$.months[^hash::create[]]\n"
					+ "\t$.url[https://test.com]\n"
					+ "]\n";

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

	public void testNestedMethodResultHashUsesOnlyHashMethodsForAllMainAliases() {
		for (String expression : List.of(
				"^mainData.years.<caret>",
				"^MAIN:mainData.years.<caret>",
				"^self.mainData.years.<caret>"
		)) {
			LookupElement[] elements = complete("caret_" + expression.hashCode(), expression);
			assertHashMethodsOnly(expression, elements);
			assertCurrentItemIsFirst(elements);
		}
	}

	public void testResolverKeepsNestedHashShapeAfterEarlierMethodCall() {
		String expression = "^mainData.years.";
		String content = SOURCE_TEMPLATE.replace("%EXPRESSION%", expression);
		int offset = content.indexOf(expression) + expression.length();
		VirtualFile file = createParser3FileInDir("www/nested_method_result_hash_resolver.p", content);
		commitAndWait();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());

		P3ResolveResult readResult = variableIndex.resolveChainResult(
				"mainData.years",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				).withCompletionItemsRequired(true).withRootCompletionShapeFastPath(true),
				scope.getClassSearchFiles(),
				scope.hasAutouse()
		);
		P3ResolveResult callResult = variableIndex.resolveChainResult(
				"mainData.years",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.CALL
				).withCompletionItemsRequired(true).withRootCompletionShapeFastPath(true),
				scope.getClassSearchFiles(),
				scope.hasAutouse()
		);
		P3ResolveResult callWithoutFastPathResult = variableIndex.resolveChainResult(
				"mainData.years",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.CALL
				).withCompletionItemsRequired(true).withRootCompletionShapeFastPath(false),
				scope.getClassSearchFiles(),
				scope.hasAutouse()
		);

		assertNotNull("READ resolver должен найти mainData.years", readResult);
		assertEquals("READ resolver должен сохранить hash", "hash", readResult.currentShape.className);
		assertNotNull("CALL resolver без fast-path должен найти mainData.years", callWithoutFastPathResult);
		assertEquals("Обычный CALL resolver должен сохранить hash", "hash",
				callWithoutFastPathResult.currentShape.className);
		assertNotNull("CALL resolver должен найти mainData.years", callResult);
		assertEquals("CALL resolver не должен терять hash после предыдущего contains, segments="
					+ describeSegments(callResult),
				"hash", callResult.currentShape.className);
	}

	public void testNestedMethodResultHashTypeMatchesDollarCompletion() {
		LookupElement[] elements = complete("dollar_shape", "$mainData.<caret>");
		LookupElement years = Arrays.stream(elements)
				.filter(element -> "years".equals(element.getLookupString()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Нет hash-ключа years: " + lookupStrings(elements)));

		assertEquals("Пустой вложенный ключ результата должен иметь тип hash без точки",
				"hash", LookupElementPresentation.renderElement(years).getTypeText());
		assertCurrentItemIsFirst(elements);
	}

	private LookupElement @NotNull [] complete(@NotNull String suffix, @NotNull String expression) {
		LookupManager.getInstance(getProject()).hideActiveLookup();
		VirtualFile file = createFile(suffix, expression);
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
		return elements != null ? elements : LookupElement.EMPTY_ARRAY;
	}

	private @NotNull VirtualFile createFile(@NotNull String suffix, @NotNull String expression) {
		VirtualFile file = createParser3FileInDir(
				"www/nested_method_result_hash_" + suffix.replace('-', 'x') + ".p",
				SOURCE_TEMPLATE.replace("%EXPRESSION%", expression)
		);
		commitAndWait();
		return file;
	}

	private void commitAndWait() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private void assertHashMethodsOnly(
			@NotNull String expression,
			LookupElement @NotNull [] elements
	) {
		List<String> names = lookupStrings(elements);
		assertTrue(expression + " должен содержать hash.contains: " + names, names.contains("contains"));
		assertTrue(expression + " должен содержать hash._count: " + names, names.contains("_count"));
		assertTrue(expression + " должен содержать hash.foreach: " + names, names.contains("foreach"));
		assertFalse(expression + " не должен содержать array.for: " + names, names.contains("for"));
		assertFalse(expression + " не должен содержать image.html: " + names, names.contains("html"));
		assertFalse(expression + " не должен содержать xnode.appendChild: " + names,
				names.contains("appendChild"));
	}

	private static @NotNull List<String> lookupStrings(LookupElement @NotNull [] elements) {
		return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
	}

	private static @NotNull String describeSegments(@NotNull P3ResolveResult result) {
		return result.resolvedSegments.stream().map(x44_NestedMethodResultHashCaretCompletionParityTest::describeSegment).toList().toString();
	}

	private static @NotNull String describeSegment(@NotNull P3ResolvedSegment segment) {
		return segment.lookupName
				+ "{kind=" + segment.kind
				+ ", class=" + segment.shape.className
				+ ", entryClass=" + (segment.hashEntry != null ? segment.hashEntry.className : "null")
				+ ", synthetic=" + (segment.hashEntry != null && segment.hashEntry.syntheticReadChain)
				+ ", source=" + (segment.hashEntry != null ? segment.hashEntry.sourceVarKey : "null")
				+ ", method=" + (segment.hashEntry != null ? segment.hashEntry.methodName : "null")
				+ ", offset=" + (segment.hashEntry != null ? segment.hashEntry.offset : -1)
				+ "}";
	}

	private void assertCurrentItemIsFirst(LookupElement @NotNull [] elements) {
		assertTrue("Completion должен вернуть хотя бы один пункт", elements.length > 0);
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Lookup должен быть открыт", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранным должен быть первый lookup item", elements[0], lookup.getCurrentItem());
	}

}
