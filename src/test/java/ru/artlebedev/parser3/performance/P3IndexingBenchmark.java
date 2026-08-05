package ru.artlebedev.parser3.performance;

import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3MethodIndexBenchmarkAccess;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Изолированно измеряет file-local часть вывода результатов методов.
 */
public final class P3IndexingBenchmark extends Parser3TestCase {

	public void testMethodFileAnalysisIsAtLeastFourTimesFaster() {
		int methodCount = 600;
		String text = buildMethodFile(methodCount);
		String warmupText = buildMethodFile(16);
		runLegacy(warmupText);
		runOptimized(warmupText);

		long legacyStart = System.nanoTime();
		P3MethodIndexBenchmarkAccess.IndexRun legacy = runLegacy(text);
		long legacyNanos = System.nanoTime() - legacyStart;
		P3CompletionPerfLog.resetMetrics();

		long optimizedStart = System.nanoTime();
		P3MethodIndexBenchmarkAccess.IndexRun optimized = runOptimized(text);
		long optimizedNanos = System.nanoTime() - optimizedStart;
		long optimizedMs = TimeUnit.NANOSECONDS.toMillis(optimizedNanos);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertEquals("Полный method index должен сохранить все MethodInfo", legacy.methods(), optimized.methods());
		assertTrue("Serialized method index должен совпасть побайтно",
				Arrays.equals(
						P3MethodIndexBenchmarkAccess.serialize(legacy.methods()),
						P3MethodIndexBenchmarkAccess.serialize(optimized.methods())));
		int optimizedMethodCount = optimized.methods().values().stream().mapToInt(List::size).sum();
		assertEquals("Должны быть найдены все generated methods", methodCount, optimizedMethodCount);
		assertTrue("Один generated файл не должен индексироваться дольше 5 секунд: " + optimizedMs + "ms",
				optimizedMs < 5000L);
		assertTrue("Новый file analysis должен быть минимум в 4x быстрее: legacy="
					+ TimeUnit.NANOSECONDS.toMillis(legacyNanos) + "ms optimized=" + optimizedMs + "ms",
				legacyNanos >= optimizedNanos * 4L);
		assertTrue("Operations должны обрабатываться линейно, без полного списка на каждый метод: " + metrics,
				metrics.getOrDefault("operations.scanned", 0L) <= legacy.operationsCount() * 3L);
		assertTrue("Текст файла не должен повторно считаться обработанным на каждый метод: " + metrics,
				metrics.getOrDefault("chars.parsed", 0L) <= (long) text.length() * 4L);
		assertEquals("Должны быть распознаны оба цикла и все transitive dependants",
				8L, metrics.getOrDefault("methodResult.cycleAffected", 0L).longValue());

		double speedup = (double) legacyNanos / Math.max(1L, optimizedNanos);
		System.out.println("[P3Benchmark] indexing methodCount=" + methodCount
				+ " textLength=" + text.length()
				+ " operations=" + legacy.operationsCount()
				+ " legacyMs=" + TimeUnit.NANOSECONDS.toMillis(legacyNanos)
				+ " optimizedMs=" + optimizedMs
				+ " speedup=" + String.format(java.util.Locale.ROOT, "%.2f", speedup)
				+ " telemetry=" + metrics);
	}

	public void testMultiClassMethodIndexScalesLinearlyAndStaysUnderFiveSeconds() {
		String warmupText = buildMultiClassFile(32);
		runOptimized(warmupText);
		String smallText = buildMultiClassFile(4000);
		String largeText = buildMultiClassFile(16000);

		TimedIndexRun smallMeasurement = medianOptimizedRun(smallText);
		TimedIndexRun largeMeasurement = medianOptimizedRun(largeText);
		P3MethodIndexBenchmarkAccess.IndexRun small = smallMeasurement.run();
		P3MethodIndexBenchmarkAccess.IndexRun large = largeMeasurement.run();
		long smallNanos = smallMeasurement.nanos();
		long largeNanos = largeMeasurement.nanos();
		long largeMs = TimeUnit.NANOSECONDS.toMillis(largeNanos);
		Map<String, Long> metrics = largeMeasurement.metrics();
		System.out.println("[P3Benchmark] multiClass smallCount=4000 smallMs="
				+ TimeUnit.NANOSECONDS.toMillis(smallNanos)
				+ " largeCount=16000 largeMs=" + largeMs
				+ " ratio=" + String.format(java.util.Locale.ROOT, "%.2f",
				(double) largeNanos / Math.max(1L, smallNanos))
				+ " telemetry=" + metrics);

		assertEquals("Small multi-class fixture должен индексировать все методы",
				4000, small.methods().values().stream().mapToInt(List::size).sum());
		assertEquals("Large multi-class fixture должен индексировать все методы",
				16000, large.methods().values().stream().mapToInt(List::size).sum());
		assertTrue("Multi-class файл не должен индексироваться дольше 5 секунд: " + largeMs + "ms",
				largeMs < 5000L);
		assertTrue("Рост 4x multi-class файла не должен давать квадратичное время: small="
					+ TimeUnit.NANOSECONDS.toMillis(smallNanos) + "ms large=" + largeMs + "ms",
				largeNanos <= smallNanos * 8L);
	}

	public void testMethodlessFileDoesNotBuildMethodAnalysisContext() {
		String text =
				"@CLASS\n" +
						"Config\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"@GET[]\n" +
						"@GET_DEFAULT[]\n" +
						"@SET_value[value]\n" +
						"$self.value[$value]\n";
		P3CompletionPerfLog.resetMetrics();
		P3MethodIndexBenchmarkAccess.IndexRun run = runOptimized(text);
		Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();

		assertTrue("Файл без индексируемых методов не должен создавать MethodInfo",
				run.methods().isEmpty());
		assertEquals("Файл без индексируемых методов не должен искать class boundaries: " + metrics,
				0L, metrics.getOrDefault(
						"stage.P3MethodFileAnalysis.classBoundaries.calls", 0L).longValue());
		assertEquals("Файл без индексируемых методов не должен искать method boundaries: " + metrics,
				0L, metrics.getOrDefault(
						"stage.P3MethodFileAnalysis.methodBoundaries.calls", 0L).longValue());
	}

	private static @NotNull TimedIndexRun medianOptimizedRun(@NotNull String text) {
		List<TimedIndexRun> measurements = new java.util.ArrayList<>(3);
		for (int i = 0; i < 3; i++) {
			P3CompletionPerfLog.resetMetrics();
			long start = System.nanoTime();
			P3MethodIndexBenchmarkAccess.IndexRun run = runOptimized(text);
			long nanos = System.nanoTime() - start;
			measurements.add(new TimedIndexRun(
					run, nanos, P3CompletionPerfLog.snapshotMetrics()));
		}
		measurements.sort((left, right) -> Long.compare(left.nanos(), right.nanos()));
		return measurements.get(1);
	}

	private static @NotNull P3MethodIndexBenchmarkAccess.IndexRun runLegacy(@NotNull String text) {
		return P3MethodIndexBenchmarkAccess.runLegacy(text);
	}

	private static @NotNull P3MethodIndexBenchmarkAccess.IndexRun runOptimized(@NotNull String text) {
		return P3MethodIndexBenchmarkAccess.runOptimized(text);
	}

	private static @NotNull String buildMethodFile(int methodCount) {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < methodCount; i++) {
			text.append("@method_").append(i).append("[]\n");
			text.append("$result[\n");
			text.append("\t$.payload[\n");
			text.append("\t\t$.id[").append(i).append("]\n");
			text.append("\t\t$.name[test_item_").append(i).append("]\n");
			text.append("\t\t$.items[^table::sql{SELECT item_id, title FROM items}]\n");
			text.append("\t]\n");
			if (i >= 5 && i <= 7) {
				text.append("\t$.cycle_items[^array::create[]]\n");
			}
			if (i >= 2 && i <= 4) {
				text.append("\t$.previous[^method_").append(i - 1).append("[]]\n");
			}
			if (i >= 8 && i < 12) {
				text.append("\t$.shared[^method_").append(i + 1).append("[]]\n");
			} else if (i >= 13) {
				text.append("\t$.shared[^method_8[]]\n");
			}
			if (i == 0 && methodCount > 1) {
				text.append("\t$.cycle[^method_1[]]\n");
			} else if (i == 1) {
				text.append("\t$.cycle[^method_0[]]\n");
			}
			text.append("]\n\n");
			if (i >= 5 && i <= 7) {
				int target = i == 5 ? 6 : 5;
				text.append("^result.cycle_items.push[^method_").append(target).append("[]]\n\n");
			}
		}
		return text.toString();
	}

	private static @NotNull String buildMultiClassFile(int classCount) {
		StringBuilder text = new StringBuilder(classCount * 64);
		text.append("^if(1){}\n");
		text.append("^rem{benchmark comment}\n");
		for (int i = 0; i < classCount; i++) {
			text.append("@CLASS\nTestClass_").append(i).append("\n");
			text.append("@method_").append(i).append("[]\n");
			text.append("$result[$.id[").append(i).append("]]\n");
		}
		return text.toString();
	}

	private record TimedIndexRun(
			@NotNull P3MethodIndexBenchmarkAccess.IndexRun run,
			long nanos,
			@NotNull Map<String, Long> metrics
	) {
	}
}
