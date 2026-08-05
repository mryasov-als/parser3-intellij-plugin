package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;

import java.util.Arrays;
import java.util.Map;

public final class x26_CompletionPopupAssemblyParityTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		super.setUp();
		setDocumentRoot("www");
	}

	@Override
	protected void tearDown() throws Exception {
		try {
			super.tearDown();
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testTypedMethodPrefixAllocatesOnlyMatchingCurrentClassMethods() {
		StringBuilder content = new StringBuilder(
				"@CLASS\n"
						+ "LargeWorker\n\n");
		for (int i = 0; i < 48; i++) {
			content.append("@method").append(i).append("[]\n");
			content.append("$result[value]\n\n");
		}
		content.append(
				"@targetMethod[item]\n"
						+ "$result[$item]\n\n"
						+ "@probe[]\n"
						+ "^target<caret>\n");
		VirtualFile file = createParser3FileInDir("www/classes/LargeWorker.p", content.toString());
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть targetMethod", elements);
		assertNotNull("targetMethod должен остаться в popup",
				Arrays.stream(elements)
						.filter(element -> "targetMethod".equals(element.getLookupString()))
						.findFirst()
						.orElse(null));
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup());
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertSame(elements[0], myFixture.getLookup().getCurrentItem());

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		long allocatedMethods = metrics.getOrDefault("lookup.allocated.method", 0L);
		assertTrue("Typed prefix не должен создавать lookup для всех методов класса: " + metrics,
				allocatedMethods > 0 && allocatedMethods <= 2);
		assertTrue("Fixture должен пройти через builtin candidate catalog: " + metrics,
				metrics.getOrDefault("lookup.candidate.builtinCaret", 0L) > 0L);
		assertEquals("Несовпавший пользовательский prefix не должен создавать builtin lookup: " + metrics,
				0L,
				(long) metrics.getOrDefault("lookup.allocated.builtinCaret", 0L));
		assertEquals("Один completion invocation должен построить semantic scope только один раз: " + metrics,
				1L,
				(long) metrics.getOrDefault("stage.P3ScopeContext.total.calls", 0L));
		assertEquals(1L, (long) metrics.getOrDefault("stage.P3CoreCompletion.total.calls", 0L));
		assertEquals(1L, (long) metrics.getOrDefault("stage.P3MethodCompletion.total.calls", 0L));
		assertEquals(1L, (long) metrics.getOrDefault("stage.P3ClassCompletion.total.calls", 0L));
	}

	public void testTypedPropertyPrefixAllocatesOnlyMatchingClassMembers() {
		StringBuilder content = new StringBuilder(
				"@CLASS\n"
						+ "LargeRecord\n\n"
						+ "@create[]\n");
		for (int i = 0; i < 48; i++) {
			content.append("$self.field").append(i).append("[value]\n");
		}
		content.append(
				"$self.target[value]\n"
						+ "$result[$self]\n\n"
						+ "@probe[]\n"
						+ "$record[^LargeRecord::create[]]\n"
						+ "$record.tar<caret>\n");
		VirtualFile file = createParser3FileInDir("www/classes/LargeRecord.p", content.toString());
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть target", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(element -> "target.".equals(element.getLookupString())
						|| "target".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("target должен остаться в popup", target);
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup());
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertSame(elements[0], myFixture.getLookup().getCurrentItem());

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		long allocatedMembers = metrics.getOrDefault("lookup.allocated.resolvedClassMembers", 0L);
		assertTrue("Typed prefix не должен создавать lookup для всех свойств класса: " + metrics,
				allocatedMembers > 0 && allocatedMembers <= 2);
	}

	public void testTypedHashPrefixAllocatesOnlyMatchingKeys() {
		StringBuilder content = new StringBuilder(
				"@main[]\n"
						+ "$data[\n");
		for (int i = 0; i < 48; i++) {
			content.append("\t$.field").append(i).append("[value]\n");
		}
		content.append(
				"\t$.target[value]\n"
						+ "]\n"
						+ "$data.tar<caret>\n");
		VirtualFile file = createParser3FileInDir("www/pages/large_hash.p", content.toString());
		myFixture.configureFromExistingVirtualFile(file);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3CompletionPerfLog.resetMetrics();
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть target", elements);
		assertNotNull("target должен остаться в popup",
				Arrays.stream(elements)
						.filter(element -> "target".equals(element.getLookupString()))
						.findFirst()
						.orElse(null));
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup());
		assertNotNull("Первый item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertSame(elements[0], myFixture.getLookup().getCurrentItem());

		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
		long allocatedKeys = metrics.getOrDefault("lookup.allocated.resolvedHashElements", 0L);
		assertTrue("Typed prefix не должен создавать lookup для всех ключей hash: " + metrics,
				allocatedKeys > 0 && allocatedKeys <= 2);
	}
}
