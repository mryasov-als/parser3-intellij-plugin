package ru.artlebedev.parser3.completion;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.TestOnly;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Диагностический slow-log для автокомплита.
 */
public final class P3CompletionPerfLog {
	private static final boolean ENABLED = false;
	private static final boolean TRACE_ENABLED = false;
	private static final boolean METRICS_ENABLED = Boolean.getBoolean("p3.completion.metrics");
	private static volatile boolean testMetricsEnabled;
	private static final long SLOW_MS = 10;
	private static final AtomicLong REQUEST_SEQ = new AtomicLong();
	private static final Map<String, LongAdder> METRICS = new ConcurrentHashMap<>();

	private P3CompletionPerfLog() {
	}

	public static boolean enabled() {
		return ENABLED;
	}

	public static boolean metricsEnabled() {
		return METRICS_ENABLED || testMetricsEnabled;
	}

	@TestOnly
	public static void setTestMetricsEnabled(boolean enabled) {
		testMetricsEnabled = enabled;
		resetMetrics();
	}

	public static long now() {
		return ENABLED || metricsEnabled() ? System.currentTimeMillis() : 0;
	}

	public static long nextRequestId() {
		return ENABLED || metricsEnabled() ? REQUEST_SEQ.incrementAndGet() : 0;
	}

	public static void resetMetrics() {
		METRICS.clear();
	}

	public static @NotNull Map<String, Long> snapshotMetrics() {
		Map<String, Long> result = new TreeMap<>();
		METRICS.forEach((key, value) -> result.put(key, value.sum()));
		return Collections.unmodifiableMap(result);
	}

	public static void recordCounter(@NotNull String name) {
		recordCounter(name, 1);
	}

	public static void recordCounter(@NotNull String name, long delta) {
		if (!metricsEnabled()) {
			return;
		}
		METRICS.computeIfAbsent(name, ignored -> new LongAdder()).add(delta);
	}

	public static void recordCache(@NotNull String cache, @NotNull String result) {
		if (!metricsEnabled()) {
			return;
		}
		recordCounter("cache." + cache + "." + result);
	}

	public static void recordIndexAccess(@NotNull String operation, @NotNull String indexName) {
		if (!metricsEnabled()) {
			return;
		}
		recordCounter("index." + operation + ".calls");
		recordCounter("index." + operation + "." + sanitize(indexName) + ".calls");
	}

	public static void recordFilesScanned(@NotNull String source, long count) {
		if (!metricsEnabled() || count <= 0) {
			return;
		}
		recordCounter("files.scanned", count);
		recordCounter("files.scanned." + sanitize(source), count);
	}

	public static void recordParsedChars(@NotNull String source, long count) {
		if (!metricsEnabled() || count <= 0) {
			return;
		}
		recordCounter("chars.parsed", count);
		recordCounter("chars.parsed." + sanitize(source), count);
	}

	public static void recordLookupAllocation(@NotNull String kind, long count, long elapsedMs) {
		if (!metricsEnabled()) {
			return;
		}
		recordCounter("lookup.allocated", count);
		recordCounter("lookup.allocated." + sanitize(kind), count);
		recordStage("P3LookupAllocation", "stage=" + kind, elapsedMs);
	}

	public static void logTrace(
			@NotNull String tag,
			long requestId,
			@NotNull String message
	) {
		if (!ENABLED || !TRACE_ENABLED) {
			return;
		}
		System.out.println("[P3Completion.TRACE] " + tag + " request=" + requestId + " " + message);
	}

	public static void logSlow(
			@NotNull String tag,
			long startMs,
			@NotNull String message
	) {
		if ((!ENABLED && !metricsEnabled()) || startMs <= 0) {
			return;
		}
		long elapsed = System.currentTimeMillis() - startMs;
		if (metricsEnabled()) {
			recordStage(tag, message, elapsed);
		}
		if (!ENABLED || elapsed < SLOW_MS) {
			return;
		}
		System.out.println("[P3Completion.SLOW] " + tag + " " + elapsed + "ms " + message);
	}

	public static void logSlowStage(
			@NotNull String tag,
			long requestId,
			long startMs,
			@NotNull String message
	) {
		logSlow(tag, startMs, "request=" + requestId + " " + message);
	}

	public static void recordStage(@NotNull String tag, @NotNull String message, long elapsedMs) {
		if (!metricsEnabled()) {
			return;
		}
		String stage = extractToken(message, "stage=");
		String key = "stage." + sanitize(tag) + "." + sanitize(stage != null ? stage : "total");
		recordCounter(key + ".calls");
		recordCounter(key + ".elapsedMs", elapsedMs);
	}

	private static String extractToken(@NotNull String message, @NotNull String marker) {
		int start = message.indexOf(marker);
		if (start < 0) return null;
		start += marker.length();
		int end = start;
		while (end < message.length() && !Character.isWhitespace(message.charAt(end))) end++;
		return start < end ? message.substring(start, end) : null;
	}

	private static @NotNull String sanitize(@NotNull String value) {
		StringBuilder result = null;
		for (int i = 0; i < value.length(); i++) {
			char ch = value.charAt(i);
			boolean allowed = ch >= 'A' && ch <= 'Z'
					|| ch >= 'a' && ch <= 'z'
					|| ch >= '0' && ch <= '9'
					|| ch == '_'
					|| ch == '.'
					|| ch == '-';
			if (allowed) {
				if (result != null) result.append(ch);
			} else {
				if (result == null) {
					result = new StringBuilder(value.length());
					result.append(value, 0, i);
				}
				result.append('_');
			}
		}
		return result != null ? result.toString() : value;
	}
}
