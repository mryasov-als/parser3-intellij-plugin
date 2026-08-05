package ru.artlebedev.parser3.visibility;

import junit.framework.TestCase;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.LinkedHashMap;
import java.util.Map;

public final class P3ScopeOffsetRevisionTest extends TestCase {

	public void testStableComputationRetriesAfterConcurrentOffsetEdit() throws Exception {
		P3ScopeOffsetTracker tracker = new P3ScopeOffsetTracker();
		AtomicInteger attempts = new AtomicInteger();
		CountDownLatch firstAttemptStarted = new CountDownLatch(1);
		CountDownLatch releaseFirstAttempt = new CountDownLatch(1);

		CompletableFuture<Long> result = CompletableFuture.supplyAsync(() ->
				P3ScopeContext.computeAtStableOffsetRevision(tracker, revision -> {
					if (attempts.incrementAndGet() == 1) {
						firstAttemptStarted.countDown();
						try {
							if (!releaseFirstAttempt.await(10, TimeUnit.SECONDS)) {
								throw new AssertionError("Не дождались продолжения первого вычисления");
							}
						} catch (InterruptedException exception) {
							Thread.currentThread().interrupt();
							throw new AssertionError("Вычисление прервано", exception);
						}
					}
					return revision;
				}));

		assertTrue(firstAttemptStarted.await(10, TimeUnit.SECONDS));
		tracker.recordEdit(0, 0, 1);
		releaseFirstAttempt.countDown();

		assertEquals("Результат должен соответствовать актуальной offset revision",
				1L, result.get(10, TimeUnit.SECONDS).longValue());
		assertEquals("Конкурентная правка должна повторить вычисление ровно один раз",
				2, attempts.get());
	}

	public void testOffsetMapTranslationUsesOneAtomicTargetRevision() throws Exception {
		P3ScopeOffsetTracker tracker = new P3ScopeOffsetTracker();
		Map<Integer, Integer> offsets = new LinkedHashMap<>();
		for (int i = 0; i < 10_000; i++) offsets.put(i, 100 + i);
		CountDownLatch start = new CountDownLatch(1);
		CompletableFuture<P3ScopeOffsetTracker.OffsetMapSnapshot<Integer>> translated =
				CompletableFuture.supplyAsync(() -> {
					start.countDown();
					return tracker.translateOffsets(offsets, 0L);
				});

		assertTrue(start.await(10, TimeUnit.SECONDS));
		tracker.recordEdit(0, 0, 7);
		P3ScopeOffsetTracker.OffsetMapSnapshot<Integer> snapshot =
				translated.get(10, TimeUnit.SECONDS);
		int expectedShift = snapshot.revision == 0L ? 0 : 7;
		assertTrue(snapshot.revision == 0L || snapshot.revision == 1L);
		for (Map.Entry<Integer, Integer> entry : offsets.entrySet()) {
			assertEquals(Integer.valueOf(entry.getValue() + expectedShift),
					snapshot.offsets.get(entry.getKey()));
		}
	}
}
