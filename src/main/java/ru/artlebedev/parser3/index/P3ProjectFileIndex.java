package ru.artlebedev.parser3.index;

import com.intellij.util.indexing.DataIndexer;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.util.indexing.FileBasedIndexExtension;
import com.intellij.util.indexing.FileContent;
import com.intellij.util.indexing.ID;
import com.intellij.util.io.DataExternalizer;
import com.intellij.util.io.EnumeratorStringDescriptor;
import com.intellij.util.io.KeyDescriptor;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Лёгкий индекс кандидатов автокомплита. Постоянный ключ хранит множество
 * Parser3-файлов, а prefix-buckets позволяют cold completion не перечислять
 * все ключи тяжёлых method/class/variable индексов.
 */
public final class P3ProjectFileIndex extends FileBasedIndexExtension<String, Byte> {

	public static final ID<String, Byte> NAME = ID.create("parser3.files");
	public static final String ALL_FILES_KEY = "all";
	private static final String METHOD_PREFIX = "m:";
	private static final String CLASS_PREFIX = "c:";
	private static final String GETTER_PREFIX = "g:";
	private static final String VARIABLE_PREFIX = "v:";
	private static final int[] PREFIX_BUCKET_LENGTHS = {1, 2, 4, 8, 16, 32, 64};
	private static final byte BINARY_FILE = 0;
	private static final byte TEXT_FILE = 1;

	@Override
	public @NotNull ID<String, Byte> getName() {
		return NAME;
	}

	@Override
	public @NotNull DataIndexer<String, Byte, FileContent> getIndexer() {
		return inputData -> indexText(inputData.getContentAsText().toString());
	}

	static @NotNull Map<String, Byte> indexText(@NotNull String text) {
		boolean binary = P3VariableFileIndex.isBinaryContent(text);
		LinkedHashMap<String, Byte> result = new LinkedHashMap<>();
		result.put(ALL_FILES_KEY, binary ? BINARY_FILE : TEXT_FILE);
		if (binary) return result;

		for (P3MethodFileIndex.CompletionName method
				: P3MethodFileIndex.collectCompletionNames(text)) {
			addPrefixes(result, METHOD_PREFIX, method.name());
			if (method.getter()) addPrefixes(result, GETTER_PREFIX, method.name());
		}
		for (String className : P3ClassFileIndex.collectCompletionNames(text)) {
			addPrefixes(result, CLASS_PREFIX, className);
		}
		for (String variableRoot : collectVariableRootNames(text)) {
			addPrefixes(result, VARIABLE_PREFIX, variableRoot);
		}
		return result;
	}

	static @NotNull String methodPrefixKey(@NotNull String prefix) {
		String normalized = normalizePrefix(prefix);
		if (normalized.isEmpty()) return METHOD_PREFIX;
		for (int i = 1; i < prefix.length(); i++) {
			if (Character.isUpperCase(prefix.charAt(i))) {
				return METHOD_PREFIX + normalized.substring(0, 1);
			}
		}
		return METHOD_PREFIX + normalized;
	}

	static @NotNull String classPrefixKey(@NotNull String prefix) {
		return CLASS_PREFIX + normalizePrefix(prefix);
	}

	static @NotNull String getterPrefixKey(@NotNull String prefix) {
		return GETTER_PREFIX + normalizePrefix(prefix);
	}

	static @NotNull String variablePrefixKey(@NotNull String prefix) {
		return VARIABLE_PREFIX + normalizePrefix(prefix);
	}

	static boolean isTextFileValue(byte value) {
		return value == TEXT_FILE;
	}

	private static void addPrefixes(
			@NotNull Map<String, Byte> result,
			@NotNull String kind,
			@NotNull String name
	) {
		String normalized = name.toLowerCase(Locale.ROOT);
		for (int bucketLength : PREFIX_BUCKET_LENGTHS) {
			if (bucketLength > normalized.length()) break;
			result.put(kind + normalized.substring(0, bucketLength), TEXT_FILE);
		}
	}

	private static @NotNull String normalizePrefix(@NotNull String prefix) {
		String normalized = prefix.toLowerCase(Locale.ROOT);
		if (normalized.isEmpty()) return normalized;
		int selectedLength = 1;
		for (int bucketLength : PREFIX_BUCKET_LENGTHS) {
			if (bucketLength > normalized.length()) break;
			selectedLength = bucketLength;
		}
		return normalized.substring(0, selectedLength);
	}

	static @NotNull Set<String> collectVariableRootNames(@NotNull String text) {
		LinkedHashSet<String> result = new LinkedHashSet<>();
		for (int i = 0; i < text.length(); i++) {
			if ((i & 4095) == 0) com.intellij.openapi.progress.ProgressManager.checkCanceled();
			char marker = text.charAt(i);
			if (marker != '$' && marker != '^') continue;
			VariableRootRange range = findVariableRootRange(
					text, i, text.length(), marker == '^');
			if (range == null) continue;
			result.add(text.substring(range.start, range.end).toLowerCase(Locale.ROOT));
			i = range.end - 1;
		}
		return result.isEmpty() ? Set.of() : Set.copyOf(result);
	}

	static boolean containsCaretReceiverRoot(
			@NotNull CharSequence text,
			int from,
			int to
	) {
		int safeFrom = Math.max(0, from);
		int safeTo = Math.max(safeFrom, Math.min(to, text.length()));
		for (int i = safeFrom; i < safeTo; i++) {
			if (text.charAt(i) == '^'
					&& findVariableRootRange(text, i, safeTo, true) != null) {
				return true;
			}
		}
		return false;
	}

	static boolean containsCaretRootToken(
			@NotNull CharSequence text,
			int from,
			int to
	) {
		int safeFrom = Math.max(0, from);
		int safeTo = Math.max(safeFrom, Math.min(to, text.length()));
		for (int i = safeFrom; i < safeTo; i++) {
			if (text.charAt(i) == '^'
					&& findVariableRootRange(text, i, safeTo, false) != null) {
				return true;
			}
		}
		return false;
	}

	private static @org.jetbrains.annotations.Nullable VariableRootRange findVariableRootRange(
			@NotNull CharSequence text,
			int markerOffset,
			int limit,
			boolean requireDot
	) {
		int nameStart = markerOffset + 1;
		if (startsWith(text, nameStart, limit, "self.")) {
			nameStart += 5;
		} else if (startsWith(text, nameStart, limit, "MAIN:")) {
			nameStart += 5;
		} else if (startsWith(text, nameStart, limit, "BASE:")) {
			nameStart += 5;
		}
		if (nameStart >= limit
				|| !Parser3IdentifierUtils.isIdentifierStart(text.charAt(nameStart))) {
			return null;
		}
		int nameEnd = nameStart + 1;
		while (nameEnd < limit
				&& Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(nameEnd))) {
			nameEnd++;
		}
		if (requireDot && (nameEnd >= limit || text.charAt(nameEnd) != '.')) {
			return null;
		}
		return new VariableRootRange(nameStart, nameEnd);
	}

	private static boolean startsWith(
			@NotNull CharSequence text,
			int offset,
			int limit,
			@NotNull String token
	) {
		if (offset < 0 || offset + token.length() > limit) return false;
		for (int i = 0; i < token.length(); i++) {
			if (text.charAt(offset + i) != token.charAt(i)) return false;
		}
		return true;
	}

	private record VariableRootRange(int start, int end) {
	}

	@Override
	public @NotNull KeyDescriptor<String> getKeyDescriptor() {
		return EnumeratorStringDescriptor.INSTANCE;
	}

	@Override
	public @NotNull DataExternalizer<Byte> getValueExternalizer() {
		return new DataExternalizer<>() {
			@Override
			public void save(@NotNull DataOutput out, Byte value) throws IOException {
				out.writeByte(value);
			}

			@Override
			public Byte read(@NotNull DataInput in) throws IOException {
				return in.readByte();
			}
		};
	}

	@Override
	public int getVersion() {
		return 2;
	}

	@Override
	public FileBasedIndex.@NotNull InputFilter getInputFilter() {
		return Parser3FileUtils::isParser3File;
	}

	@Override
	public boolean dependsOnFileContent() {
		return true;
	}
}
