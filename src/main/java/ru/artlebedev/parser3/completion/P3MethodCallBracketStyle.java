package ru.artlebedev.parser3.completion;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.model.P3MethodDeclaration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;

/**
 * Выбирает скобки для вставки пользовательского метода по реальному стилю его результата.
 */
public final class P3MethodCallBracketStyle {

	private static final int MAX_CACHED_FILES = 128;
	private static final int MAX_CACHED_METHODS = 32_768;
	private static final Object FILE_STYLE_CACHE_LOCK = new Object();
	private static final LinkedHashMap<VirtualFile, CachedFileStyles> FILE_STYLE_CACHE =
			new LinkedHashMap<>(32, 0.75f, true);
	private static int cachedMethodCount;

	private P3MethodCallBracketStyle() {
	}

	@TestOnly
	static void clearFileTextCacheForTests() {
		clearCachesOnProjectDispose();
	}

	@TestOnly
	static int getCachedFileCountForTests() {
		synchronized (FILE_STYLE_CACHE_LOCK) {
			return FILE_STYLE_CACHE.size();
		}
	}

	@TestOnly
	static long getCachedCharacterCountForTests() {
		return 0L;
	}

	@TestOnly
	static int getCachedMethodCountForTests() {
		synchronized (FILE_STYLE_CACHE_LOCK) {
			return cachedMethodCount;
		}
	}

	public static void clearCachesOnProjectDispose() {
		synchronized (FILE_STYLE_CACHE_LOCK) {
			FILE_STYLE_CACHE.clear();
			cachedMethodCount = 0;
		}
	}

	static @NotNull P3MethodInsertHandler insertHandlerFor(@Nullable P3MethodDeclaration method) {
		return P3MethodInsertHandler.withSuffix(suffixFor(method));
	}

	static @NotNull P3MethodInsertHandler insertHandlerFor(
			@Nullable P3MethodDeclaration method,
			@Nullable P3ResolvedElement resolvedElement
	) {
		return P3MethodInsertHandler.withSuffix(suffixFor(method, resolvedElement));
	}

	static @NotNull String suffixFor(
			@Nullable P3MethodDeclaration method,
			@Nullable P3ResolvedElement resolvedElement
	) {
		String methodSuffix = suffixFor(method);
		if ("{}".equals(methodSuffix)) {
			return methodSuffix;
		}
		return suffixFor(resolvedElement);
	}

	private static @NotNull String suffixFor(@Nullable P3MethodDeclaration method) {
		if (method == null) {
			return "[]";
		}
		return suffixForSource(method.getFile(), method.getOffset(), method.getName());
	}

	private static @NotNull String suffixFor(@Nullable P3ResolvedElement resolvedElement) {
		if (resolvedElement == null
				|| !resolvedElement.hasNavigationTarget
				|| resolvedElement.navigationFile == null
				|| resolvedElement.navigationOffset < 0) {
			return "[]";
		}
		return suffixForSource(
				resolvedElement.navigationFile,
				resolvedElement.navigationOffset,
				resolvedElement.lookupName
		);
	}

	private static @NotNull String suffixForSource(
			@NotNull VirtualFile file,
			int offset,
			@Nullable String methodName
	) {
		CachedFileStyles cached = loadFileStyles(file);
		if (cached == null) {
			return "[]";
		}
		int methodOffset = normalizeMethodOffset(cached, offset, methodName);
		MethodStyle style = cached.stylesByOffset.get(methodOffset);
		if (style == null) {
			style = findContainingMethodStyle(cached, offset);
		}
		boolean curly = style != null && style.curly;
		return curly ? "{}" : "[]";
	}

	private static int normalizeMethodOffset(
			@NotNull CachedFileStyles cached,
			int offset,
			@Nullable String methodName
	) {
		if (methodName == null || methodName.isEmpty()) {
			return offset;
		}
		MethodStyle exact = cached.stylesByOffset.get(offset);
		if (exact != null && methodName.equals(exact.name)) {
			return offset;
		}
		MethodStyle afterCaret = cached.stylesByOffset.get(offset + 1);
		if (afterCaret != null && methodName.equals(afterCaret.name)) {
			return offset + 1;
		}

		int nearest = findNearestMethodHeader(cached, methodName, offset);
		if (nearest >= 0) {
			return nearest;
		}

		return offset;
	}

	private static int findNearestMethodHeader(
			@NotNull CachedFileStyles cached,
			@NotNull String methodName,
			int offset
	) {
		List<Integer> offsets = getMethodHeaderOffsets(cached, methodName);
		if (offsets.isEmpty()) {
			return -1;
		}

		int nearest = -1;
		int nearestDistance = Integer.MAX_VALUE;
		for (int at : offsets) {
			int distance = Math.abs(at - offset);
			if (distance < nearestDistance) {
				nearest = at;
				nearestDistance = distance;
			}
		}
		return nearest;
	}

	private static @NotNull List<Integer> getMethodHeaderOffsets(
			@NotNull CachedFileStyles cached,
			@NotNull String methodName
	) {
		return cached.methodHeaderOffsetsByName.getOrDefault(
				methodName, Collections.emptyList());
	}

	private static @NotNull Map<String, List<Integer>> collectMethodHeaderOffsetsByName(@NotNull String text) {
		Map<String, List<Integer>> result = new HashMap<>();
		int searchFrom = 0;
		while (searchFrom < text.length()) {
			if ((searchFrom & 4095) == 0) ProgressManager.checkCanceled();
			int at = text.indexOf('@', searchFrom);
			if (at < 0) {
				break;
			}
			String name = methodDeclarationNameAt(text, at);
			if (name != null) {
				result.computeIfAbsent(name, key -> new ArrayList<>()).add(at);
			}
			searchFrom = at + 1;
		}
		if (result.isEmpty()) {
			return Collections.emptyMap();
		}
		return result;
	}

	private static @Nullable String methodDeclarationNameAt(@NotNull String text, int at) {
		if (at < 0 || at >= text.length() || text.charAt(at) != '@') {
			return null;
		}
		int prefixStart = at;
		if (at > 0 && text.charAt(at - 1) == '^') {
			prefixStart = at - 1;
		}
		if (!isMethodDeclarationPrefix(text, prefixStart)) {
			return null;
		}

		int nameStart = methodNameStart(text, at);
		if (nameStart >= text.length()) {
			return null;
		}
		int nameEnd = nameStart;
		while (nameEnd < text.length() && !isMethodNameTerminator(text.charAt(nameEnd))) {
			nameEnd++;
		}
		if (nameEnd == nameStart) {
			return null;
		}
		return text.substring(nameStart, nameEnd);
	}

	private static int methodNameStart(@NotNull String text, int at) {
		int nameStart = at + 1;
		if (startsWith(text, nameStart, "static:")) {
			nameStart += "static:".length();
		} else if (startsWith(text, nameStart, "dynamic:")) {
			nameStart += "dynamic:".length();
		}
		return nameStart;
	}

	private static boolean isMethodDeclarationPrefix(@NotNull String text, int prefixStart) {
		if (prefixStart > 0 && text.charAt(prefixStart - 1) == '{') {
			return true;
		}
		return isLinePrefixWhitespace(text, prefixStart);
	}

	private static boolean startsWith(@NotNull String text, int offset, @NotNull String prefix) {
		return offset >= 0
				&& offset + prefix.length() <= text.length()
				&& text.regionMatches(offset, prefix, 0, prefix.length());
	}

	private static boolean isMethodNameTerminator(char ch) {
		return ch == '[' || ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n';
	}

	private static @Nullable CachedFileStyles loadFileStyles(@NotNull VirtualFile file) {
		if (!file.isValid()) {
			return null;
		}

		long stamp = file.getModificationStamp();
		Document document = FileDocumentManager.getInstance().getCachedDocument(file);
		if (document != null) {
			stamp = document.getModificationStamp();
		}
		synchronized (FILE_STYLE_CACHE_LOCK) {
			CachedFileStyles cached = FILE_STYLE_CACHE.get(file);
			if (cached != null && cached.modificationStamp == stamp) {
				return cached;
			}
		}

		try {
			String text = document != null
					? document.getCharsSequence().toString()
					: new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
			CachedFileStyles newCached = buildFileStyles(stamp, text);
			synchronized (FILE_STYLE_CACHE_LOCK) {
				CachedFileStyles current = FILE_STYLE_CACHE.get(file);
				if (current != null && current.modificationStamp == stamp) {
					return current;
				}
				CachedFileStyles previous = FILE_STYLE_CACHE.put(file, newCached);
				if (previous != null) {
					cachedMethodCount -= previous.weight;
				}
				cachedMethodCount += newCached.weight;
				trimFileStyleCacheLocked();
			}
			return newCached;
		} catch (IOException ignored) {
			return null;
		}
	}

	private static @NotNull CachedFileStyles buildFileStyles(long stamp, @NotNull String text) {
		Map<String, List<Integer>> offsetsByName = collectMethodHeaderOffsetsByName(text);
		ArrayList<MethodStyle> orderedStyles = new ArrayList<>();
		for (Map.Entry<String, List<Integer>> entry : offsetsByName.entrySet()) {
			for (int offset : entry.getValue()) {
				ProgressManager.checkCanceled();
				orderedStyles.add(new MethodStyle(
						entry.getKey(),
						offset,
						findMethodEnd(text, offset),
						resultUsesCurlyCall(text, offset)));
			}
		}
		orderedStyles.sort(Comparator.comparingInt(style -> style.startOffset));
		LinkedHashMap<Integer, MethodStyle> stylesByOffset = new LinkedHashMap<>();
		for (MethodStyle style : orderedStyles) {
			stylesByOffset.put(style.startOffset, style);
		}
		return new CachedFileStyles(
				stamp,
				copyOffsetLists(offsetsByName),
				Map.copyOf(stylesByOffset),
				List.copyOf(orderedStyles));
	}

	private static @NotNull Map<String, List<Integer>> copyOffsetLists(
			@NotNull Map<String, List<Integer>> source
	) {
		if (source.isEmpty()) return Map.of();
		LinkedHashMap<String, List<Integer>> result = new LinkedHashMap<>();
		for (Map.Entry<String, List<Integer>> entry : source.entrySet()) {
			result.put(entry.getKey(), List.copyOf(entry.getValue()));
		}
		return Map.copyOf(result);
	}

	private static @Nullable MethodStyle findContainingMethodStyle(
			@NotNull CachedFileStyles cached,
			int offset
	) {
		MethodStyle nearest = null;
		for (MethodStyle style : cached.orderedStyles) {
			if (style.startOffset > offset) break;
			nearest = style;
		}
		return nearest != null && offset < nearest.endOffset ? nearest : null;
	}

	private static void trimFileStyleCacheLocked() {
		while (FILE_STYLE_CACHE.size() > MAX_CACHED_FILES
				|| cachedMethodCount > MAX_CACHED_METHODS) {
			Map.Entry<VirtualFile, CachedFileStyles> eldest =
					FILE_STYLE_CACHE.entrySet().iterator().next();
			FILE_STYLE_CACHE.remove(eldest.getKey());
			cachedMethodCount -= eldest.getValue().weight;
		}
	}

	private static boolean resultUsesCurlyCall(@NotNull String text, int methodOffset) {
		if (methodOffset < 0 || methodOffset >= text.length()) {
			return false;
		}

		int methodEnd = findMethodEnd(text, methodOffset);
		int searchFrom = methodOffset;
		while (searchFrom < methodEnd) {
			int resultPos = text.indexOf("$result", searchFrom);
			if (resultPos < 0 || resultPos >= methodEnd) {
				return false;
			}

			int openBracket = skipWhitespaces(text, resultPos + "$result".length(), methodEnd);
			if (openBracket >= methodEnd || text.charAt(openBracket) != '[') {
				searchFrom = resultPos + "$result".length();
				continue;
			}

			int closeBracket = findMatchingSquareBracket(text, openBracket, methodEnd);
			if (closeBracket < 0) {
				closeBracket = methodEnd;
			}

			if (resultAssignmentUsesCurlyCall(text, openBracket + 1, closeBracket)) {
				return true;
			}
			searchFrom = closeBracket + 1;
		}
		return false;
	}

	private static boolean resultAssignmentUsesCurlyCall(@NotNull String text, int from, int to) {
		int caret = skipWhitespaces(text, from, to);
		if (caret >= to || text.charAt(caret) != '^') {
			return false;
		}

		int afterCaret = skipWhitespaces(text, caret + 1, to);
		int afterCallableName = skipCallableName(text, afterCaret, to);
		return callUsesCurlyBody(text, afterCallableName, to);
	}

	private static boolean callUsesCurlyBody(@NotNull String text, int from, int to) {
		int bracketPos = skipWhitespaces(text, from, to);
		while (bracketPos < to) {
			char bracket = text.charAt(bracketPos);
			if (bracket == '{') {
				return true;
			}

			char closeBracket;
			if (bracket == '[') {
				closeBracket = ']';
			} else if (bracket == '(') {
				closeBracket = ')';
			} else {
				return false;
			}

			int closePos = findMatchingBracket(text, bracketPos, to, bracket, closeBracket);
			if (closePos < 0) {
				return false;
			}
			bracketPos = skipWhitespaces(text, closePos + 1, to);
		}
		return false;
	}

	private static int findMethodEnd(@NotNull String text, int methodOffset) {
		int length = text.length();
		for (int i = methodOffset + 1; i < length; i++) {
			char ch = text.charAt(i);
			boolean directiveStart = ch == '@' || (ch == '^' && i + 1 < length && text.charAt(i + 1) == '@');
			if (!directiveStart || !isLinePrefixWhitespace(text, i)) {
				continue;
			}
			return i;
		}
		return length;
	}

	private static boolean isLinePrefixWhitespace(@NotNull String text, int pos) {
		int lineStart = pos;
		while (lineStart > 0) {
			char prev = text.charAt(lineStart - 1);
			if (prev == '\n' || prev == '\r') {
				break;
			}
			lineStart--;
		}
		for (int i = lineStart; i < pos; i++) {
			char ch = text.charAt(i);
			if (ch != ' ' && ch != '\t') {
				return false;
			}
		}
		return true;
	}

	private static int findMatchingSquareBracket(@NotNull String text, int openPos, int limit) {
		return findMatchingBracket(text, openPos, limit, '[', ']');
	}

	private static int findMatchingBracket(@NotNull String text, int openPos, int limit, char open, char close) {
		int depth = 0;
		for (int i = openPos; i < limit; i++) {
			char ch = text.charAt(i);
			if (ch == open) {
				depth++;
			} else if (ch == close) {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

	private static int skipWhitespaces(@NotNull String text, int from, int to) {
		int i = from;
		while (i < to) {
			char ch = text.charAt(i);
			if (ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n') {
				break;
			}
			i++;
		}
		return i;
	}

	private static int skipCallableName(@NotNull String text, int from, int to) {
		int i = from;
		while (i < to) {
			char ch = text.charAt(i);
			if (!Character.isLetterOrDigit(ch) && ch != '_' && ch != '-' && ch != ':' && ch != '.') {
				break;
			}
			i++;
		}
		return i;
	}

	private static final class CachedFileStyles {
		private final long modificationStamp;
		private final @NotNull Map<String, List<Integer>> methodHeaderOffsetsByName;
		private final @NotNull Map<Integer, MethodStyle> stylesByOffset;
		private final @NotNull List<MethodStyle> orderedStyles;
		private final int weight;

		private CachedFileStyles(
				long modificationStamp,
				@NotNull Map<String, List<Integer>> methodHeaderOffsetsByName,
				@NotNull Map<Integer, MethodStyle> stylesByOffset,
				@NotNull List<MethodStyle> orderedStyles
		) {
			this.modificationStamp = modificationStamp;
			this.methodHeaderOffsetsByName = methodHeaderOffsetsByName;
			this.stylesByOffset = stylesByOffset;
			this.orderedStyles = orderedStyles;
			this.weight = Math.max(1, orderedStyles.size());
		}
	}

	private static final class MethodStyle {
		private final @NotNull String name;
		private final int startOffset;
		private final int endOffset;
		private final boolean curly;

		private MethodStyle(
				@NotNull String name,
				int startOffset,
				int endOffset,
				boolean curly
		) {
			this.name = name;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.curly = curly;
		}
	}
}
