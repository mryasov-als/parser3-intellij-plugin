package ru.artlebedev.parser3.visibility;

import junit.framework.TestCase;

public final class P3BoundedCacheTest extends TestCase {

	public void testCacheKeepsHardLimitAndRecentlyUsedEntry() {
		P3BoundedCache<String, Integer> cache = new P3BoundedCache<>(3);
		cache.putIfAbsent("first", 1);
		cache.putIfAbsent("second", 2);
		cache.putIfAbsent("third", 3);
		assertEquals(Integer.valueOf(1), cache.get("first"));

		cache.putIfAbsent("fourth", 4);

		assertEquals(3, cache.size());
		assertNull("Самый старый неиспользованный элемент должен быть вытеснен",
				cache.get("second"));
		assertEquals("Недавно использованный элемент должен остаться",
				Integer.valueOf(1), cache.get("first"));
	}
}
