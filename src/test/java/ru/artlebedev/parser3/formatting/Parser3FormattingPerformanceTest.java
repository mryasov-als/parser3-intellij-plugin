package ru.artlebedev.parser3.formatting;

import com.intellij.formatting.Block;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.StandardProgressIndicator;
import com.intellij.openapi.progress.impl.CoreProgressManager;
import com.intellij.openapi.progress.util.AbstractProgressIndicatorBase;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.codeStyle.CodeStyleSettings;
import com.intellij.psi.codeStyle.CodeStyleSettingsManager;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import ru.artlebedev.parser3.Parser3Language;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.utils.P3MethodBoundaryFinder;

import java.util.ArrayList;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class Parser3FormattingPerformanceTest extends Parser3TestCase {

	public void testIndentDetectionModelOnLargeClosedFileIsFast() {
		createRoot("@main[]\n$value[1]\n", true).getSubBlocks();
		StringBuilder text = new StringBuilder("@main[]\n^if(true){\n");
		for (int i = 0; i < 3000; i++) {
			text.append("$item_").append(i).append("[^hash::create[$.id(")
					.append(i).append(") $.name[value]]]\n");
		}
		text.append("}\n");
		Parser3Block root = createRoot(text.toString(), true);
		long started = System.nanoTime();
		List<Block> blocks = root.getSubBlocks();
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		System.out.println("[FormatPerformance] closedFile lines=3000 elapsed=" + elapsedMs + "ms");
		assertTrue("Модель должна содержать токены всего закрытого файла", blocks.size() > 30000);
		assertTrue("Модель отступов закрытого файла должна строиться за 500 мс, получено " + elapsedMs,
				elapsedMs < 500);
	}

	public void testLineAnalysisPropagatesCancellation() {
		List<Parser3Block.LineInfo> lines = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			Parser3Block.LineInfo line = new Parser3Block.LineInfo();
			line.text = "$value[1]";
			line.textWithoutComment = line.text;
			lines.add(line);
		}
		assertCancellationPropagates(() -> Parser3Block.LineInfo.setLevels(lines));
	}

	public void testCancellationDuringLineAnalysisStopsBeforeNextBatch() {
		EmptyProgressIndicator indicator = new EmptyProgressIndicator();
		int[] visited = {0};
		List<Parser3Block.LineInfo> lines = new AbstractList<>() {
			@Override
			public Parser3Block.LineInfo get(int index) {
				if (++visited[0] == 8) {
					indicator.cancel();
				}
				Parser3Block.LineInfo line = new Parser3Block.LineInfo();
				line.text = "$value[1]";
				line.textWithoutComment = line.text;
				return line;
			}

			@Override
			public int size() {
				return 10000;
			}
		};
		try {
			ProgressManager.getInstance().runProcess(() -> Parser3Block.LineInfo.setLevels(lines), indicator);
			fail("Отмена в середине анализа должна прервать форматтер");
		} catch (ProcessCanceledException expected) {
			// Проверяем запрос отмены в середине работы, а не только перед входом в форматтер.
		}
		assertEquals("Форматтер не должен продолжать читать строки после отмены", 8, visited[0]);
	}

	public void testCancelledModelCanBeRebuiltWithoutPartialCachedBlocks() {
		String text = "@main[]\n^if(true){\n" + "$value[1]\n".repeat(300) + "}\n";
		Parser3Block root = createRoot(text, true);
		CancelAfterChecksIndicator indicator = new CancelAfterChecksIndicator(256);
		try {
			whileCheckingCancellation(() -> ProgressManager.getInstance().runProcess(root::getSubBlocks, indicator));
			fail("Построение должно прерываться после начала анализа строк");
		} catch (ProcessCanceledException expected) {
			// Отмена наступает внутри построения модели, после множества успешных проверок.
		}
		assertEquals("Проверяется отмена во время работы, а не на входе", 256, indicator.checkpoints);
		List<Block> rebuilt = root.getSubBlocks();
		List<Block> clean = createRoot(text, true).getSubBlocks();
		assertEquals("После отмены модель должна содержать все блоки", clean.size(), rebuilt.size());
		for (int i = 0; i < clean.size(); i++) {
			assertEquals(clean.get(i).getTextRange(), rebuilt.get(i).getTextRange());
			assertEquals(clean.get(i).getIndent().toString(), rebuilt.get(i).getIndent().toString());
		}
	}

	public void testCancellationInsideLongLineStopsAtCharacterCheckpoint() {
		List<Parser3Block.LineInfo> lines = lines(new String[]{" ".repeat(100000) + "$value[1]"}, new int[]{0});
		CancelAfterChecksIndicator indicator = new CancelAfterChecksIndicator(5);
		try {
			whileCheckingCancellation(() -> ProgressManager.getInstance().runProcess(
					() -> Parser3Block.LineInfo.setLevels(lines), indicator));
			fail("Одна длинная строка тоже должна поддерживать отмену");
		} catch (ProcessCanceledException expected) {
			// Между проверками обрабатывается ограниченная порция символов, а не вся строка.
		}
		assertEquals(5, indicator.checkpoints);
	}

	public void testMethodBoundaryScansPropagateCancellation() {
		String text = "@main[]\n" + "$value[1]\n".repeat(10000) + "@next[]\n";
		assertCancellationPropagates(() -> P3MethodBoundaryFinder.findMethodStartAbove(text, text.length() - 9));
		assertCancellationPropagates(() -> P3MethodBoundaryFinder.findMethodStartBelow(text, 0));
	}

	public void testRemBoundaryScanCancelsWhenMarkersSkipCharacterCheckpoints() {
		// Маркеры на позициях 1020, 2044, ... перескакивают все следующие кратные 1024 позиции.
		String source = "@main[]\n" + "x".repeat(1012) + ("^rem{" + "x".repeat(1019)).repeat(32)
				+ "}".repeat(32) + "\n@next[]\n";
		EmptyProgressIndicator indicator = new EmptyProgressIndicator();
		boolean[] cancelledInsideScan = {false};
		int[] readsAfterCancellation = {0};
		CharSequence text = new CharSequence() {
			@Override
			public int length() {
				return source.length();
			}

			@Override
			public char charAt(int index) {
				if (index == 100 && !cancelledInsideScan[0]) {
					cancelledInsideScan[0] = true;
					indicator.cancel();
				}
				if (cancelledInsideScan[0]) {
					assertTrue("После отмены нельзя дочитывать весь длинный rem-блок",
							++readsAfterCancellation[0] < 2048);
				}
				return source.charAt(index);
			}

			@Override
			public CharSequence subSequence(int start, int end) {
				return source.subSequence(start, end);
			}
		};
		try {
			ProgressManager.getInstance().runProcess(
					() -> P3MethodBoundaryFinder.findMethodStartAbove(text, text.length()), indicator);
			fail("Пропуск позиции в тексте не должен пропускать проверку отмены");
		} catch (ProcessCanceledException expected) {
			// Отмена должна происходить во время rem-scan, до возврата во внешний цикл поиска строк.
		}
		assertTrue("Отмена запрашивается внутри прохода по rem-блоку", cancelledInsideScan[0]);
	}

	public void testEscapedBracketsKeepTheirExistingIndentEffect() {
		for (int caretCount = 1; caretCount <= 6; caretCount++) {
			List<Parser3Block.LineInfo> lines = lines(new String[]{
					"^".repeat(caretCount) + "{", "$value[1]"
			}, new int[]{0, 0});
			Parser3Block.LineInfo.setLevels(lines);
			assertEquals("Чётность экранирования: " + caretCount, caretCount % 2 == 0 ? 1 : 0, lines.get(1).level);
		}
	}

	public void testLongEscapeSequenceAnalysisIsFast() {
		Parser3Block.LineInfo line = new Parser3Block.LineInfo();
		line.text = "^".repeat(100000) + "$value[1]";
		line.textWithoutComment = line.text;
		long started = System.nanoTime();
		Parser3Block.LineInfo.setLevels(List.of(line));
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		System.out.println("[FormatPerformance] escapeSequence elapsed=" + elapsedMs + "ms");
		assertTrue("Проверка экранирования должна быть линейной, получено " + elapsedMs + " мс", elapsedMs < 500);
	}

	public void testFullRangeKeepsTableBodyAndEscapedClosingBraceAtColumnZero() {
		List<Parser3Block.LineInfo> lines = lines(new String[]{
				"^if(true){", "$value[^table::create{field", "one", "^}two", "", "}]", "$next[1]", "}"
		}, new int[]{0, 1, 2, 2, 2, 1, 1, 0});
		assertIndents(lines, new TextRange(0, lines.get(7).endOffset), true, 0, 4, 0, 0, 0, 0, 4, 0);
	}

	public void testPartialSelectionPreservesHeaderAndOutsideIndent() {
		List<Parser3Block.LineInfo> tabs = lines(new String[]{
				"\t^if(true){", "\t\t$value[1]", "\t}"
		}, new int[]{0, 1, 0});
		assertIndents(tabs, new TextRange(6, tabs.get(1).endOffset), true, 4, 8, 4);
		List<Parser3Block.LineInfo> spaces = lines(new String[]{
				"    ^if(true){", "        $value[1]", "    }"
		}, new int[]{0, 1, 0});
		assertIndents(spaces, new TextRange(9, spaces.get(1).endOffset), false, 4, 8, 4);
	}

	public void testPasteInsideLeadingIndentKeepsAnchorForWholeRange() {
		List<Parser3Block.LineInfo> lines = lines(new String[]{
				"\t\t^if(true){", "\t\t\t$value[1]", "\t\t}"
		}, new int[]{0, 1, 0});
		assertIndents(lines, new TextRange(1, lines.get(2).endOffset), true, 8, 12, 8);
	}

	public void testEscapedAndInlineTableOpenersDoNotConsumeFollowingLines() {
		List<Parser3Block.LineInfo> lines = lines(new String[]{
				"^if(true){", "^^table::create{field", "value", "}", "^table::create{field}", "$next[1]"
		}, new int[]{0, 1, 1, 0, 1, 1});
		assertIndents(lines, null, true, 0, 4, 4, 0, 4, 4);
	}

	public void testLiteralMethodAndCommentMarkersKeepProtectiveSpace() {
		List<Parser3Block.LineInfo> lines = lines(new String[]{" @literal", " #literal", "#comment"}, new int[]{0, 0, 0});
		lines.get(2).hashComment = true;
		assertIndents(lines, null, true, 1, 1, 0);
	}

	private List<Parser3Block.LineInfo> lines(String[] texts, int[] levels) {
		List<Parser3Block.LineInfo> result = new ArrayList<>();
		int offset = 0;
		for (int i = 0; i < texts.length; i++) {
			Parser3Block.LineInfo line = new Parser3Block.LineInfo();
			line.lineIndex = i;
			line.text = texts[i];
			line.textWithoutComment = line.text;
			line.level = levels[i];
			line.startOffset = offset;
			line.endOffset = offset + line.text.length();
			while (line.originalLevel < line.text.length()
					&& Character.isWhitespace(line.text.charAt(line.originalLevel))) {
				line.originalLevel++;
			}
			offset = line.endOffset + 1;
			result.add(line);
		}
		return result;
	}

	private void assertIndents(List<Parser3Block.LineInfo> lines, TextRange range, boolean useTabs, int... expected) {
		assertEquals(expected.length, lines.size());
		Parser3Block.IndentContext context = new Parser3Block.IndentContext(lines, 4, useTabs, range);
		for (int i = 0; i < expected.length; i++) {
			assertEquals("Отступ строки " + i, expected[i],
					context.getIndentColumns(i));
		}
	}

	private Parser3Block createRoot(String text, boolean fullRange) {
		PsiFile file = PsiFileFactory.getInstance(getProject()).createFileFromText(
				"closed.p", Parser3Language.INSTANCE, text);
		CodeStyleSettings settings = CodeStyleSettingsManager.getSettings(getProject());
		CommonCodeStyleSettings.IndentOptions options = settings.getCommonSettings(
				Parser3Language.INSTANCE).getIndentOptions();
		assertNotNull(options);
		return new Parser3Block(file.getNode(), Parser3SpacingBuilder.create(settings), options,
				true, 0, false, false, false, fullRange ? new TextRange(0, text.length()) : null);
	}

	private void assertCancellationPropagates(Runnable operation) {
		EmptyProgressIndicator indicator = new EmptyProgressIndicator();
		boolean[] entered = {false};
		try {
			ProgressManager.getInstance().runProcess(() -> {
				entered[0] = true;
				indicator.cancel();
				operation.run();
			}, indicator);
			fail("Форматтер должен пробрасывать отмену и освобождать блокировку чтения");
		} catch (ProcessCanceledException expected) {
			// Частичный результат отменённого расчёта не должен становиться моделью форматирования.
		}
		assertTrue("Отменяется уже запущенный расчёт форматтера", entered[0]);
	}

	private void whileCheckingCancellation(Runnable operation) {
		// Без тестового режима платформа пропускает обращения к индикатору до первой отмены.
		CoreProgressManager manager = (CoreProgressManager) ProgressManager.getInstance();
		try {
			CoreProgressManager.__testWhileAlwaysCheckingCanceled(() -> {
				manager.updateShouldCheckCanceled();
				operation.run();
			});
		} finally {
			manager.updateShouldCheckCanceled();
		}
	}

	private static final class CancelAfterChecksIndicator extends AbstractProgressIndicatorBase
			implements StandardProgressIndicator {
		private final int cancelAfter;
		private int checkpoints;

		private CancelAfterChecksIndicator(int cancelAfter) {
			this.cancelAfter = cancelAfter;
		}

		@Override
		public void checkCanceled() {
			if (++checkpoints == cancelAfter) {
				cancel();
			}
			super.checkCanceled();
		}
	}
}
