package ru.artlebedev.parser3.completion;

import com.intellij.testFramework.LightVirtualFile;
import com.intellij.openapi.util.Disposer;
import ru.artlebedev.parser3.Parser3FileType;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.model.P3MethodDeclaration;

public final class P3MethodCallBracketStyleCacheTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		P3MethodCallBracketStyle.clearFileTextCacheForTests();
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			P3MethodCallBracketStyle.clearFileTextCacheForTests();
		} finally {
			super.tearDown();
		}
	}

	public void testDerivedStyleCacheHasFileBoundWithoutRawText() {
		String padding = "x".repeat(2 * 1024 * 1024);
		for (int i = 0; i < 3; i++) {
			String content = "@method_" + i + "[]\n$result[value]\n#" + padding;
			LightVirtualFile file = new LightVirtualFile(
					"method_" + i + ".p",
					Parser3FileType.INSTANCE,
					content);
			P3MethodDeclaration method = new P3MethodDeclaration(
					"method_" + i,
					file,
					0,
					null);
			assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		}

		assertEquals("Derived cache не должен удерживать исходники методов",
				0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
		assertTrue("Bounded cache должен сохранять хотя бы один набор фактов",
				P3MethodCallBracketStyle.getCachedFileCountForTests() > 0);
	}

	public void testOversizedMethodSourceRetainsOnlyDerivedFacts() {
		String content = "@large_method[]\n$result[value]\n#" + "x".repeat(5 * 1024 * 1024);
		LightVirtualFile file = new LightVirtualFile(
				"large_method.p",
				Parser3FileType.INSTANCE,
				content);
		P3MethodDeclaration method = new P3MethodDeclaration(
				"large_method",
				file,
				0,
				null);

		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		assertEquals("Oversized source должен оставить компактные derived facts",
				1, P3MethodCallBracketStyle.getCachedFileCountForTests());
		assertEquals(0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
	}

	public void testSourceGrowthReplacesDerivedFactsWithoutRawText() throws Exception {
		LightVirtualFile file = new LightVirtualFile(
				"growing_method.p",
				Parser3FileType.INSTANCE,
				"@growing_method[]\n$result[value]\n");
		P3MethodDeclaration method = new P3MethodDeclaration(
				"growing_method",
				file,
				0,
				null);
		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		assertEquals(1, P3MethodCallBracketStyle.getCachedFileCountForTests());

		file.setContent(
				this,
				"@growing_method[]\n"
						+ "$result[^table::sql{select id from items}]\n#"
						+ "x".repeat(5 * 1024 * 1024),
				false);
		assertEquals("{}", P3MethodCallBracketStyle.suffixFor(method, null));
		assertEquals("Изменённый oversized source должен заменить derived facts",
				1, P3MethodCallBracketStyle.getCachedFileCountForTests());
		assertEquals(0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
	}

	public void testOversizedSourceCachesDerivedStylesWithoutRetainingText() {
		String firstMethod = "@first_method[]\n"
				+ "$result[^table::sql{select id from items}]\n";
		String secondMethod = "@second_method[]\n$result[value]\n";
		String content = firstMethod + secondMethod + "#" + "x".repeat(5 * 1024 * 1024);
		LightVirtualFile file = new LightVirtualFile(
				"oversized_methods.p",
				Parser3FileType.INSTANCE,
				content);
		P3MethodDeclaration first = new P3MethodDeclaration(
				"first_method", file, 0, null);
		P3MethodDeclaration second = new P3MethodDeclaration(
				"second_method", file, firstMethod.length(), null);

		assertEquals("{}", P3MethodCallBracketStyle.suffixFor(first, null));
		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(second, null));
		assertEquals("Derived facts должны переиспользоваться даже для oversized source",
				1, P3MethodCallBracketStyle.getCachedFileCountForTests());
		assertEquals("Кеш не должен удерживать raw source text",
				0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
	}

	public void testSmallSourceCacheDoesNotRetainRawText() {
		LightVirtualFile file = new LightVirtualFile(
				"compact_method.p",
				Parser3FileType.INSTANCE,
				"@compact_method[]\n$result[value]\n");
		P3MethodDeclaration method = new P3MethodDeclaration(
				"compact_method", file, 0, null);

		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		assertEquals(1, P3MethodCallBracketStyle.getCachedFileCountForTests());
		assertEquals("Даже малый source не должен жить в cross-request cache",
				0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
	}

	public void testDerivedStyleCacheHasHardFileAndMethodBounds() {
		for (int i = 0; i < 140; i++) {
			LightVirtualFile file = new LightVirtualFile(
					"bounded_method_" + i + ".p",
					Parser3FileType.INSTANCE,
					"@bounded_method_" + i + "[]\n$result[value]\n");
			P3MethodDeclaration method = new P3MethodDeclaration(
					"bounded_method_" + i, file, 0, null);
			assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		}

		assertTrue(P3MethodCallBracketStyle.getCachedFileCountForTests() <= 128);
		assertTrue(P3MethodCallBracketStyle.getCachedMethodCountForTests() <= 32_768);
		assertEquals(0L, P3MethodCallBracketStyle.getCachedCharacterCountForTests());
	}

	public void testProjectDisposeClearsDerivedStyleCache() {
		LightVirtualFile file = new LightVirtualFile(
				"disposed_method.p",
				Parser3FileType.INSTANCE,
				"@disposed_method[]\n$result[value]\n");
		P3MethodDeclaration method = new P3MethodDeclaration(
				"disposed_method", file, 0, null);
		assertEquals("[]", P3MethodCallBracketStyle.suffixFor(method, null));
		assertEquals(1, P3MethodCallBracketStyle.getCachedFileCountForTests());

		P3CompletionSymbolCache cache = new P3CompletionSymbolCache(getProject());
		Disposer.dispose(cache);

		assertEquals(0, P3MethodCallBracketStyle.getCachedFileCountForTests());
		assertEquals(0, P3MethodCallBracketStyle.getCachedMethodCountForTests());
	}
}
