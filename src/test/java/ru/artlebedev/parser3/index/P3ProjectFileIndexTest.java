package ru.artlebedev.parser3.index;

import junit.framework.TestCase;

import java.util.Map;

public final class P3ProjectFileIndexTest extends TestCase {

	public void testIndexesExactCompletionCandidateKinds() {
		Map<String, Byte> data = P3ProjectFileIndex.indexText(
				"@CLASS\nZetaLookupType\n\n"
						+ "@dstop[value]\n$result[$value]\n\n"
						+ "@GET_work[]\n$result[test]\n\n"
						+ "$self.options[\n\t$.enabled(true)\n]\n");

		assertTrue(data.containsKey(P3ProjectFileIndex.ALL_FILES_KEY));
		assertTrue(data.containsKey(P3ProjectFileIndex.methodPrefixKey("dsto")));
		assertTrue(data.containsKey(P3ProjectFileIndex.classPrefixKey("ZetaLookup")));
		assertTrue(data.containsKey(P3ProjectFileIndex.getterPrefixKey("wo")));
		assertTrue(data.containsKey(P3ProjectFileIndex.variablePrefixKey("opti")));
		assertFalse(data.containsKey(P3ProjectFileIndex.getterPrefixKey("GET_wo")));
	}

	public void testCamelMethodPrefixUsesFirstCharacterBucketWithoutFalseNegative() {
		Map<String, Byte> data = P3ProjectFileIndex.indexText(
				"@doSomething[]\n$result[value]\n");

		assertEquals("m:d", P3ProjectFileIndex.methodPrefixKey("dS"));
		assertTrue(data.containsKey(P3ProjectFileIndex.methodPrefixKey("dS")));
	}

	public void testBinaryFileKeepsOnlyFileMarker() {
		Map<String, Byte> data = P3ProjectFileIndex.indexText("\0@hidden[]\n$value[test]\n");

		assertEquals(1, data.size());
		assertFalse(P3ProjectFileIndex.isTextFileValue(
				data.get(P3ProjectFileIndex.ALL_FILES_KEY)));
	}

	public void testVariableCandidatesIncludeCaretReceiverRoots() {
		Map<String, Byte> data = P3ProjectFileIndex.indexText(
				"@main[]\n"
						+ "^items.add[$source]\n"
						+ "^MAIN:options.add[$source]\n"
						+ "^self.storage.add[$source]\n");

		assertTrue(data.containsKey(P3ProjectFileIndex.variablePrefixKey("item")));
		assertTrue(data.containsKey(P3ProjectFileIndex.variablePrefixKey("opti")));
		assertTrue(data.containsKey(P3ProjectFileIndex.variablePrefixKey("stor")));
	}
}
