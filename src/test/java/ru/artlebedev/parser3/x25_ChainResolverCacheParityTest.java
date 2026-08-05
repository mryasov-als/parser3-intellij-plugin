package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class x25_ChainResolverCacheParityTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/classes/MySql.p",
				"@CLASS\n"
						+ "MySql\n\n"
						+ "@create[]\n"
						+ "$self.dsn[test_db]\n"
						+ "$self.timeout(30)\n"
						+ "$result[$self]\n\n"
						+ "@table[query]\n"
						+ "$result[^table::sql{$query}]\n");
		createParser3FileInDir(
				"www/classes/Site.p",
				"@CLASS\n"
						+ "Site\n\n"
						+ "@create[]\n"
						+ "$self.oSql[^MySql::create[]]\n"
						+ "$result[$self]\n");
		createParser3FileInDir(
				"www/auto.p",
				"@USE\n"
						+ "/classes/MySql.p\n"
						+ "/classes/Site.p\n\n"
						+ "@auto[]\n"
						+ "$site[^Site::create[]]\n"
						+ "$rows[^hash::sql{SELECT id, type, field FROM items}]\n");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testDollarReceiverTypedPrefixReusesExactCrossRequestResult() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/dollar_receiver.p",
				"@main[]\n$site.oSql.<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);

		LookupElement[] emptyPrefix = completeCurrent();
		assertNotNull(find(emptyPrefix, "dsn"));

		type("ds");
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] typedPrefix = completeCurrent();
		assertNotNull(find(typedPrefix, "dsn"));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Typed suffix должен переиспользовать exact receiver result: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Typed suffix не должен запускать deep resolve: " + metrics,
				0L,
				(long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testCaretReceiverTypedPrefixReusesExactCrossRequestResult() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/caret_receiver.p",
				"@main[]\n^site.oSql.<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);

		LookupElement[] emptyPrefix = completeCurrent();
		assertNotNull(find(emptyPrefix, "table"));

		type("ta");
		P3CompletionPerfLog.resetMetrics();
		LookupElement[] typedPrefix = completeCurrent();
		assertNotNull(find(typedPrefix, "table"));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Caret suffix должен переиспользовать exact receiver result: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Caret suffix не должен запускать deep resolve: " + metrics,
				0L,
				(long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testNumericAndDynamicReceiverTypedPrefixesReuseExactResult() {
		assertTypedReceiverCache(
				"www/pages/numeric_receiver.p",
				"@main[]\n$rows.0.<caret>\n",
				"ty",
				"type");
		assertTypedReceiverCache(
				"www/pages/dynamic_receiver.p",
				"@main[]\n$index[0]\n$rows.[$index].<caret>\n",
				"ty",
				"type");
	}

	public void testTypedFirstResultDoesNotPoisonEmptyPrefixCache() {
		VirtualFile file = createParser3FileInDir(
				"www/pages/typed_first_receiver.p",
				"@main[]\n$site.oSql.ds<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] typedFirst = completeCurrent();
		assertNotNull(find(typedFirst, "dsn"));

		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.deleteString(offset - 2, offset));
		myFixture.getEditor().getCaretModel().moveToOffset(offset - 2);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3CompletionPerfLog.resetMetrics();
		LookupElement[] emptyAfterTyped = completeCurrent();
		assertNotNull(find(emptyAfterTyped, "dsn"));
		assertNotNull("Prefix-независимый cache должен вернуть и timeout после Backspace",
				find(emptyAfterTyped, "timeout"));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Backspace должен переиспользовать exact receiver cache: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Backspace не должен запускать deep resolve: " + metrics,
				0L,
				(long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testLargeClassCacheKeepsFullListAndEnrichesEachTypedProperty() {
		StringBuilder classContent = new StringBuilder(
				"@CLASS\n"
						+ "LargeData\n\n"
						+ "@create[]\n"
						+ "$self.details[^self._details[]]\n"
						+ "$self.options[^self._options[]]\n");
		for (int i = 0; i < 40; i++) {
			classContent.append("$self.field").append(i).append("[value]\n");
		}
		classContent.append(
				"$result[$self]\n\n"
						+ "@_details[]\n"
						+ "$result[\n"
						+ "\t$.title[value]\n"
						+ "]\n\n"
						+ "@_options[]\n"
						+ "$result[\n"
						+ "\t$.mode[value]\n"
						+ "]\n");
		createParser3FileInDir("www/classes/LargeData.p", classContent.toString());
		String pageContent =
				"@USE\n"
						+ "/classes/LargeData.p\n\n"
						+ "@main[]\n"
						+ "$large[^LargeData::create[]]\n"
						+ "$large.det\n";
		VirtualFile file = createParser3FileInDir("www/pages/large_class_receiver.p", pageContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ResolveResult detailsResult = resolveWithPrefix(
				file,
				pageContent.length(),
				"large",
				"det");
		assertNotNull(detailsResult);
		assertTrue("Typed result должен содержать полный набор свойств: " + lookupNames(detailsResult),
				lookupNames(detailsResult).contains("options")
						&& lookupNames(detailsResult).contains("field39"));
		P3ResolvedElement details = findResolved(detailsResult, "details");
		assertNotNull(details);
		assertNotNull("Совпавшее свойство должно получить точный hash shape", details.shape.hashKeys);
		assertTrue(details.shape.hashKeys.containsKey("title"));

		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult optionsResult = resolveWithPrefix(
				file,
				pageContent.length(),
				"large",
				"opt");
		assertNotNull(optionsResult);
		P3ResolvedElement options = findResolved(optionsResult, "options");
		assertNotNull("Второй prefix не должен получить неполный cached result", options);
		assertNotNull("Второй prefix должен отдельно получить точный hash shape", options.shape.hashKeys);
		assertTrue(options.shape.hashKeys.containsKey("mode"));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Второй prefix должен переиспользовать receiver cache: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Второй prefix не должен повторять deep receiver resolve: " + metrics,
				0L,
				(long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	public void testNegativeResultIsReusedAndInvalidatedBySemanticEdit() {
		String content =
				"@main[]\n"
						+ "$unusedReceiver_[\n"
						+ "\t$.name[value]\n"
						+ "]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/negative_receiver.p",
				content);

		assertNull(resolve(file, content.length(), "missingReceiver"));
		P3CompletionPerfLog.resetMetrics();
		assertNull(resolve(file, content.length(), "missingReceiver"));
		Map<String, Long> cachedMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Negative result должен переиспользоваться между request-ами: " + cachedMetrics,
				cachedMetrics.getOrDefault("cache.resolveChain.crossRequestNullHit", 0L) >= 1L);
		assertEquals("Negative cache hit не должен повторять resolver: " + cachedMetrics,
				0L,
				(long) cachedMetrics.getOrDefault("cache.resolveChain.miss", 0L));

		replaceText(file, "$unusedReceiver_", "$missingReceiver");
		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult resolved = resolve(file, content.length(), "missingReceiver");
		assertNotNull("Семантическое присваивание должно инвалидировать negative result", resolved);
		assertTrue("После edit должен появиться реальный hash key name: " + lookupNames(resolved),
				lookupNames(resolved).contains("name"));
		Map<String, Long> invalidatedMetrics = P3CompletionPerfLog.snapshotMetrics();
		assertEquals("После semantic edit нельзя возвращать stale negative result: " + invalidatedMetrics,
				0L,
				(long) invalidatedMetrics.getOrDefault("cache.resolveChain.crossRequestNullHit", 0L));
	}

	public void testSuccessfulResultIsInvalidatedBySameLengthSemanticEdit() {
		String content =
				"@main[]\n"
						+ "$shape[\n"
						+ "\t$.old[value]\n"
						+ "]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/success_invalidation.p",
				content);

		P3ResolveResult before = resolve(file, content.length(), "shape");
		assertNotNull(before);
		assertTrue(lookupNames(before).contains("old"));

		replaceText(file, "$.old", "$.new");
		P3ResolveResult after = resolve(file, content.length(), "shape");
		assertNotNull(after);
		assertTrue("После edit result должен содержать новый key: " + lookupNames(after),
				lookupNames(after).contains("new"));
		assertFalse("После edit result не должен содержать stale key: " + lookupNames(after),
				lookupNames(after).contains("old"));
	}

	public void testSameReceiverIsIsolatedByMethodScopeAndOffset() {
		String content =
				"@first[]\n"
						+ "$data[\n"
						+ "\t$.first[value]\n"
						+ "]\n"
						+ "$data.\n\n"
						+ "@second[]\n"
						+ "$data[\n"
						+ "\t$.second[value]\n"
						+ "]\n"
						+ "$data.\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/scope_isolation.p",
				content);
		int firstOffset = content.indexOf("$data.") + "$data.".length();
		int secondOffset = content.lastIndexOf("$data.") + "$data.".length();

		P3ResolveResult first = resolve(file, firstOffset, "data");
		P3ResolveResult second = resolve(file, secondOffset, "data");
		assertNotNull(first);
		assertNotNull(second);
		assertTrue("Первый method scope должен видеть first: " + lookupNames(first),
				lookupNames(first).contains("first"));
		assertFalse("Первый method scope не должен видеть second: " + lookupNames(first),
				lookupNames(first).contains("second"));
		assertTrue("Второй method scope должен видеть second: " + lookupNames(second),
				lookupNames(second).contains("second"));
		assertFalse("Второй method scope не должен видеть first: " + lookupNames(second),
				lookupNames(second).contains("first"));
	}

	public void testCompletionAndNavigationModesDoNotShareIncompatibleResult() {
		String content =
				"@main[]\n"
						+ "$data[\n"
						+ "\t$.name[value]\n"
						+ "]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/mode_isolation.p",
				content);
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, content.length());
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());

		P3ResolveResult completion = index.resolveChainResult(
				"data",
				context(
						file,
						content.length(),
						scope,
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true));
		P3ResolveResult navigation = index.resolveChainResult(
				"data",
				context(
						file,
						content.length(),
						scope,
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ,
						false));

		assertNotNull(completion);
		assertNotNull(navigation);
		assertTrue("Completion result должен содержать hash key name: " + lookupNames(completion),
				lookupNames(completion).contains("name"));
		assertTrue("Navigation result без completion-items не должен получить чужой список: "
						+ lookupNames(navigation), navigation.completionItems.isEmpty());
	}

	public void testResolverShapeFlagsDoNotShareIncompatibleResult() {
		String content =
				"@main[]\n"
						+ "$data[\n"
						+ "\t$.name[value]\n"
						+ "]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/flag_isolation.p",
				content);
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, content.length());
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolverContext base = context(
				file,
				content.length(),
				scope,
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ,
				false);

		assertNotNull(index.resolveChainResult("data", base));
		P3CompletionPerfLog.resetMetrics();
		assertNotNull(index.resolveChainResult(
				"data",
				base.withRootCompletionShapeFastPath(true)));
		assertTrue("rootCompletionShapeFastPath должен иметь отдельный cache key: "
						+ P3CompletionPerfLog.snapshotMetrics(),
				P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.miss", 0L) >= 1L);

		assertNotNull(index.resolveChainResult("data.name", base));
		P3CompletionPerfLog.resetMetrics();
		assertNotNull(index.resolveChainResult(
				"data.name",
				base.withFinalReadSegmentShapeRequired(true)));
		assertTrue("finalReadSegmentShapeRequired должен иметь отдельный cache key: "
						+ P3CompletionPerfLog.snapshotMetrics(),
				P3CompletionPerfLog.snapshotMetrics()
						.getOrDefault("cache.resolveChain.miss", 0L) >= 1L);
	}

	public void testRootAliasesAndHashTableObjectShapesKeepParityWithCache() {
		String content =
				"@main[]\n"
						+ "$record[\n"
						+ "\t$.name[value]\n"
						+ "]\n"
						+ "$list[^table::create{id\tname}]\n"
						+ "$object[^Site::create[]]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/shape_parity.p",
				content);

		P3ResolveResult plainAlias = resolve(file, content.length(), "site.oSql");
		P3ResolveResult mainAlias = resolve(file, content.length(), "MAIN:site.oSql");
		assertNotNull(plainAlias);
		assertNotNull(mainAlias);
		assertEquals("MySql", plainAlias.currentShape.className);
		assertEquals(plainAlias.currentShape.className, mainAlias.currentShape.className);
		assertTrue(lookupNames(plainAlias).contains("dsn"));
		assertTrue(lookupNames(mainAlias).contains("dsn"));

		assertResolveItemsAndCrossHit(file, content.length(), "record", "name");
		assertResolveItemsAndCrossHit(file, content.length(), "list", "id");
		assertResolveItemsAndCrossHit(file, content.length(), "object", "oSql");
	}

	public void testResolveResultDefensivelyCopiesCachedLists() {
		String content =
				"@main[]\n"
						+ "$data[\n"
						+ "\t$.name[value]\n"
						+ "]\n";
		VirtualFile file = createParser3FileInDir(
				"www/pages/immutable_result.p",
				content);
		P3ResolveResult source = resolve(file, content.length(), "data");
		assertNotNull(source);
		assertFalse("Fixture должен дать completion item для проверки defensive copy",
				source.completionItems.isEmpty());
		ArrayList<ru.artlebedev.parser3.index.P3ResolvedSegment> segments =
				new ArrayList<>(source.resolvedSegments);
		ArrayList<P3ResolvedElement> items = new ArrayList<>(source.completionItems);
		ArrayList<ru.artlebedev.parser3.index.P3ResolverDiagnostic> diagnostics =
				new ArrayList<>(source.diagnostics);
		P3ResolveResult snapshot = new P3ResolveResult(
				source.chain,
				source.currentShape,
				source.currentValue.valueId,
				source.provenance,
				source.receiverValue,
				source.currentOccurrence,
				segments,
				items,
				diagnostics);

		segments.clear();
		items.clear();
		diagnostics.clear();
		assertFalse("Cached result должен владеть собственной копией completion items",
				snapshot.completionItems.isEmpty());
	}

	private LookupElement @NotNull [] completeCurrent() {
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion popup должен содержать элементы", elements);
		if (elements.length > 0 && myFixture.getLookup() != null) {
			assertNotNull("Первый item должен быть выбран", myFixture.getLookup().getCurrentItem());
			assertSame(elements[0], myFixture.getLookup().getCurrentItem());
		}
		LookupManager.getInstance(getProject()).hideActiveLookup();
		return elements;
	}

	private void assertTypedReceiverCache(
			@NotNull String path,
			@NotNull String content,
			@NotNull String prefix,
			@NotNull String expectedLookup
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(file);
		assertNotNull(find(completeCurrent(), expectedLookup));
		type(prefix);
		P3CompletionPerfLog.resetMetrics();
		assertNotNull(find(completeCurrent(), expectedLookup));
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue("Nested receiver должен попасть в cross-request cache: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
		assertEquals("Nested typed suffix не должен запускать deep resolve: " + metrics,
				0L,
				(long) metrics.getOrDefault("cache.resolveChain.miss", 0L));
	}

	private void assertResolveItemsAndCrossHit(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String chain,
			@NotNull String expectedLookup
	) {
		P3ResolveResult first = resolve(file, offset, chain);
		assertNotNull(first);
		assertTrue(chain + " должен содержать " + expectedLookup + ": " + lookupNames(first),
				lookupNames(first).contains(expectedLookup));
		P3CompletionPerfLog.resetMetrics();
		P3ResolveResult second = resolve(file, offset, chain);
		assertNotNull(second);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		assertTrue(chain + " должен переиспользовать cached result: " + metrics,
				metrics.getOrDefault("cache.resolveChain.crossRequestHit", 0L) >= 1L);
	}

	private void type(@NotNull String text) {
		Document document = myFixture.getEditor().getDocument();
		int offset = myFixture.getCaretOffset();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(offset, text));
		myFixture.getEditor().getCaretModel().moveToOffset(offset + text.length());
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	private void replaceText(
			@NotNull VirtualFile file,
			@NotNull String oldText,
			@NotNull String newText
	) {
		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		int startOffset = document.getText().indexOf(oldText);
		assertTrue("Fixture должен содержать заменяемый текст " + oldText, startOffset >= 0);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(startOffset, startOffset + oldText.length(), newText));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	private P3ResolveResult resolve(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String chain
	) {
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		return P3VariableIndex.getInstance(getProject()).resolveChainResult(
				chain,
				context(
						file,
						offset,
						scope,
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true));
	}

	private P3ResolveResult resolveWithPrefix(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String chain,
			@NotNull String prefix
	) {
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		return P3VariableIndex.getInstance(getProject()).resolveChainResult(
				chain,
				context(
						file,
						offset,
						scope,
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true
				).withCompletionPrefix(prefix),
				scope.getClassSearchFiles(),
				scope.hasAutouse());
	}

	private P3ResolverContext context(
			@NotNull VirtualFile file,
			int offset,
			@NotNull P3ScopeContext scope,
			@NotNull P3ResolverContext.Mode mode,
			@NotNull P3ResolverContext.LookupMode lookupMode,
			boolean completionItemsRequired
	) {
		return new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				mode,
				lookupMode,
				completionItemsRequired);
	}

	private static @NotNull List<String> lookupNames(@NotNull P3ResolveResult result) {
		return result.completionItems.stream()
				.map(element -> element.lookupName)
				.toList();
	}

	private static P3ResolvedElement findResolved(
			@NotNull P3ResolveResult result,
			@NotNull String lookup
	) {
		return result.completionItems.stream()
				.filter(element -> lookup.equals(element.lookupName))
				.findFirst()
				.orElse(null);
	}

	private static LookupElement find(
			LookupElement @NotNull [] elements,
			@NotNull String lookup
	) {
		return Arrays.stream(elements)
				.filter(element -> lookup.equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
	}
}
