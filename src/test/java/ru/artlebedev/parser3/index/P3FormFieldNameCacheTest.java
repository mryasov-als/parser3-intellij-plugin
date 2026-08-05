package ru.artlebedev.parser3.index;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.LightVirtualFile;
import ru.artlebedev.parser3.Parser3FileType;
import ru.artlebedev.parser3.Parser3TestCase;

import java.util.List;
import java.util.Set;

public final class P3FormFieldNameCacheTest extends Parser3TestCase {

	private P3FormFieldNameCache cache;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		cache = P3FormFieldNameCache.getInstance(getProject());
		cache.clearForTests();
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			cache.clearForTests();
		} finally {
			super.tearDown();
		}
	}

	public void testTypedFormPrefixReusesCachedNames() {
		PsiFile psiFile = createParser3File(
				"form_cache_prefix.p",
				"@main[]\n"
						+ "$form:\n"
						+ "<input name=\"user_name\">\n"
		);
		VirtualFile file = psiFile.getVirtualFile();
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);

		assertEquals(
				Set.of("user_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		assertEquals(1L, cache.getBuildCountForTests());

		int prefixEnd = document.getText().indexOf("$form:") + "$form:".length();
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.insertString(prefixEnd, "u")
		);

		assertEquals(
				Set.of("user_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		assertEquals("Набор typed prefix не должен повторно сканировать файл",
				1L, cache.getBuildCountForTests());
	}

	public void testLargeFileWarmReadReusesColdSnapshot() {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 2500; i++) {
			text.append("<input name=\"field_").append(i).append("\">\n");
		}
		LightVirtualFile file = new LightVirtualFile(
				"form_cache_large.p",
				Parser3FileType.INSTANCE,
				text
		);

		Set<String> coldNames = cache.getNames(file, text);
		Set<String> warmNames = cache.getNames(file, text);

		assertEquals(2500, coldNames.size());
		assertSame("Warm read должен возвращать готовый снимок", coldNames, warmNames);
		assertEquals("Большой файл должен сканироваться только один раз",
				1L, cache.getBuildCountForTests());
	}

	public void testEditInsideHtmlTagInvalidatesCachedNames() {
		PsiFile psiFile = createParser3File(
				"form_cache_invalidation.p",
				"@main[]\n<input name=\"first_name\">\n"
		);
		VirtualFile file = psiFile.getVirtualFile();
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);

		assertEquals(
				Set.of("first_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		int nameStart = document.getText().indexOf("first_name");
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.replaceString(
						nameStart,
						nameStart + "first_name".length(),
						"second_name")
		);

		assertEquals(
				Set.of("second_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		assertEquals(2L, cache.getBuildCountForTests());
	}

	public void testCommentingHtmlControlInvalidatesCachedNames() {
		PsiFile psiFile = createParser3File(
				"form_cache_comment_invalidation.p",
				"@main[]\n<input name=\"user_name\">\n"
		);
		VirtualFile file = psiFile.getVirtualFile();
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);

		assertEquals(
				Set.of("user_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		int tagStart = document.getText().indexOf("<input");
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.insertString(tagStart, "# ")
		);

		assertEquals(
				Set.of(),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		assertEquals("Изменение Parser3-комментария должно инвалидировать cache",
				2L, cache.getBuildCountForTests());
	}

	public void testChangingRemDirectiveInvalidatesCachedNames() {
		PsiFile psiFile = createParser3File(
				"form_cache_rem_invalidation.p",
				"@main[]\n^rem{<input name=\"user_name\">}\n"
		);
		VirtualFile file = psiFile.getVirtualFile();
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);

		assertEquals(
				Set.of(),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		int remStart = document.getText().indexOf("rem");
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.replaceString(remStart, remStart + 3, "if(true)")
		);

		assertEquals(
				Set.of("user_name"),
				cache.getNames(file, document.getImmutableCharSequence())
		);
		assertEquals("Изменение директивы ^rem должно инвалидировать cache",
				2L, cache.getBuildCountForTests());
	}

	public void testCacheHasHardFileBoundAndDoesNotRetainRawText() {
		for (int i = 0; i < 140; i++) {
			String text = "<input name=\"field_" + i + "\">\n";
			LightVirtualFile file = new LightVirtualFile(
					"form_cache_" + i + ".p",
					Parser3FileType.INSTANCE,
					text
			);
			assertEquals(
					Set.of("field_" + i),
					cache.getNames(file, text)
			);
		}

		assertTrue("Cache должен иметь hard limit", cache.getSizeForTests() <= 128);
		assertEquals("Cache не должен удерживать raw text",
				0L, cache.getCachedCharacterCountForTests());
	}

	public void testCachePreservesSourceOrder() {
		PsiFile psiFile = createParser3File(
				"form_cache_order.p",
				"<input name=\"first\">\n"
						+ "<input name=\"second\">\n"
						+ "<input name=\"third\">\n"
		);
		VirtualFile file = psiFile.getVirtualFile();
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);

		assertEquals(
				List.of("first", "second", "third"),
				List.copyOf(cache.getNames(file, document.getImmutableCharSequence()))
		);
	}
}
