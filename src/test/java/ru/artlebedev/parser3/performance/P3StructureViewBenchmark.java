package ru.artlebedev.parser3.performance;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.lang.LanguageStructureViewBuilder;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет стоимость Structure View только для PSI текущего файла.
 */
public final class P3StructureViewBenchmark extends Parser3TestCase {

	private static final int SMALL_FILE_SIZE = 100 * 1024;
	private static final int LARGE_FILE_SIZE = 1024 * 1024;
	private static final int WARM_RUNS = 20;
	private static final long SMALL_P95_LIMIT_NS =
			TimeUnit.MILLISECONDS.toNanos(10);
	private static final long LARGE_COLD_LIMIT_NS =
			TimeUnit.MILLISECONDS.toNanos(25);
	private static final long CARET_P95_LIMIT_NS =
			TimeUnit.MILLISECONDS.toNanos(10);

	public void testStructureViewStaysWithinLatencyBudget() {
		SyntheticFile small = createSyntheticFile(
				"structure-small.p",
				SMALL_FILE_SIZE,
				768);
		StructureViewModel smallModel = createModel(small.file());
		assertEquals(
				small.methodCount(),
				smallModel.getRoot().getChildren().length);

		long[] warmRuns = new long[WARM_RUNS];
		for (int i = 0; i < WARM_RUNS; i++) {
			long started = System.nanoTime();
			TreeElement[] children = smallModel.getRoot().getChildren();
			warmRuns[i] = System.nanoTime() - started;
			assertEquals(small.methodCount(), children.length);
		}
		long[] sortedWarmRuns = warmRuns.clone();
		Arrays.sort(sortedWarmRuns);
		long p95 = sortedWarmRuns[(int) Math.ceil(WARM_RUNS * 0.95) - 1];

		SyntheticFile large = createSyntheticFile(
				"structure-large.p",
				LARGE_FILE_SIZE,
				2048);
		StructureViewModel largeModel = createModel(large.file());
		long coldStarted = System.nanoTime();
		TreeElement[] largeChildren = largeModel.getRoot().getChildren();
		long largeCold = System.nanoTime() - coldStarted;
		assertEquals(large.methodCount(), largeChildren.length);

		myFixture.getEditor().getCaretModel().moveToOffset(
				large.file().getTextLength() - 1);
		assertNotNull(largeModel.getCurrentEditorElement());
		long[] caretRuns = new long[WARM_RUNS];
		for (int i = 0; i < WARM_RUNS; i++) {
			long started = System.nanoTime();
			assertNotNull(largeModel.getCurrentEditorElement());
			caretRuns[i] = System.nanoTime() - started;
		}
		long[] sortedCaretRuns = caretRuns.clone();
		Arrays.sort(sortedCaretRuns);
		long caretP95 =
				sortedCaretRuns[(int) Math.ceil(WARM_RUNS * 0.95) - 1];

		System.out.println("[P3Benchmark] structure-view smallBytes="
				+ small.file().getTextLength()
				+ " smallNodes=" + small.methodCount()
				+ " p95Ms=" + toMilliseconds(p95)
				+ " warmRunsMs=" + Arrays.stream(warmRuns)
						.mapToObj(P3StructureViewBenchmark::toMilliseconds)
						.toList()
				+ " largeBytes=" + large.file().getTextLength()
				+ " largeNodes=" + large.methodCount()
				+ " coldMs=" + toMilliseconds(largeCold)
				+ " caretP95Ms=" + toMilliseconds(caretP95));

		assertTrue(
				"Structure View 100KB p95 должен укладываться в 10ms: "
						+ toMilliseconds(p95) + "ms",
				p95 <= SMALL_P95_LIMIT_NS);
		assertTrue(
				"Structure View 1MB cold должен укладываться в 25ms: "
						+ toMilliseconds(largeCold) + "ms",
				largeCold <= LARGE_COLD_LIMIT_NS);
		assertTrue(
				"Structure View 1MB caret p95 должен укладываться в 10ms: "
						+ toMilliseconds(caretP95) + "ms",
				caretP95 <= CARET_P95_LIMIT_NS);
	}

	private @NotNull SyntheticFile createSyntheticFile(
			@NotNull String fileName,
			int targetSize,
			int bodySize
	) {
		StringBuilder source = new StringBuilder(targetSize + bodySize);
		int methodCount = 0;
		while (source.length() < targetSize) {
			source.append("@method_")
					.append(methodCount)
					.append("[value]\n");
			int bodyEnd = Math.min(targetSize, source.length() + bodySize);
			while (source.length() < bodyEnd) {
				source.append('x');
			}
			source.append('\n');
			methodCount++;
		}

		PsiFile file = createParser3File(fileName, source.toString());
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		return new SyntheticFile(file, methodCount);
	}

	private @NotNull StructureViewModel createModel(@NotNull PsiFile file) {
		StructureViewBuilder builder = LanguageStructureViewBuilder.getInstance()
				.getStructureViewBuilder(file);
		assertNotNull(builder);
		assertTrue(builder instanceof TreeBasedStructureViewBuilder);
		StructureViewModel model = ((TreeBasedStructureViewBuilder) builder)
				.createStructureViewModel(myFixture.getEditor());
		Disposer.register(getTestRootDisposable(), model);
		return model;
	}

	private static double toMilliseconds(long nanoseconds) {
		return Math.round(nanoseconds / 10_000.0) / 100.0;
	}

	private record SyntheticFile(
			@NotNull PsiFile file,
			int methodCount
	) {
	}
}
