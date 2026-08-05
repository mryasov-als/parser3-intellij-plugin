package ru.artlebedev.parser3.performance;

import org.junit.runner.RunWith;
import org.junit.runners.Suite;

/**
 * Явная suite для opt-in benchmark-задачи; обычная test-задача исключает весь package.
 */
@RunWith(Suite.class)
@Suite.SuiteClasses({
		P3CompletionBenchmark.class,
		P3IndexingBenchmark.class
})
public final class P3BenchmarkSuite {
}
