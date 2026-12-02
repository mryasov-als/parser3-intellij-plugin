package ru.artlebedev.parser3.index;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Хранит локальный снимок ещё не объявленных методов текущих Parser3-файлов.
 */
@Service(Service.Level.PROJECT)
public final class P3MissingMethodDeclarationCache implements Disposable {
	private static final int CACHE_LIMIT = 32;
	private static final String MAIN_SCOPE = "";

	private final @NotNull Object cacheLock = new Object();
	private final @NotNull LinkedHashMap<VirtualFile, CacheEntry> cache =
			new LinkedHashMap<>(16, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<VirtualFile, CacheEntry> eldest) {
					return size() > CACHE_LIMIT;
				}
			};

	public P3MissingMethodDeclarationCache(@NotNull Project project) {
		EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
				new DocumentListener() {
					@Override
					public void documentChanged(@NotNull DocumentEvent event) {
						VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
						if (file == null || !Parser3FileUtils.isParser3File(file)) return;
						handleDocumentChange(file, event);
					}
				},
				this);
	}

	public static @NotNull P3MissingMethodDeclarationCache getInstance(@NotNull Project project) {
		return project.getService(P3MissingMethodDeclarationCache.class);
	}

	public @NotNull List<Candidate> getCandidates(
			@NotNull VirtualFile file,
			@NotNull CharSequence currentText,
			int caretOffset
	) {
		int safeOffset = Math.max(0, Math.min(caretOffset, currentText.length()));
		long fileStamp = file.getModificationStamp();
		CacheEntry entry;
		synchronized (cacheLock) {
			entry = cache.get(file);
			if (entry != null && entry.fileStamp != fileStamp) {
				cache.remove(file);
				entry = null;
			}
		}

		if (entry == null) {
			String text = currentText.toString();
			int completionLineStart = findLineStart(text, safeOffset);
			Snapshot snapshot = buildSnapshot(text, completionLineStart);
			entry = new CacheEntry(
					snapshot,
					fileStamp,
					completionLineStart,
					-1,
					0);
			synchronized (cacheLock) {
				cache.put(file, entry);
			}
		}

		int snapshotOffset = entry.toSnapshotOffset(safeOffset);
		return entry.snapshot.getCandidates(snapshotOffset);
	}

	@Override
	public void dispose() {
		synchronized (cacheLock) {
			cache.clear();
		}
	}

	private void handleDocumentChange(
			@NotNull VirtualFile file,
			@NotNull DocumentEvent event
	) {
		if (isCompletionSyntheticChange(event)) return;
		synchronized (cacheLock) {
			CacheEntry entry = cache.get(file);
			if (entry == null) return;
			if (entry.acceptsIncompleteDirectiveEdit(event)) {
				cache.put(file, entry.withIgnoredEdit(event));
			} else {
				cache.remove(file);
			}
		}
	}

	private static boolean isCompletionSyntheticChange(@NotNull DocumentEvent event) {
		return event.getOldFragment().toString().contains("IntellijIdeaRulezzz")
				|| event.getNewFragment().toString().contains("IntellijIdeaRulezzz");
	}

	private static @NotNull Snapshot buildSnapshot(
			@NotNull String text,
			int completionLineStart
	) {
		Parser3ClassUtils.CommentOffsetIndex comments =
				Parser3ClassUtils.buildCommentOffsetIndex(text);
		List<Parser3ClassUtils.ClassBoundary> classBoundaries = filterCommentedClasses(
				Parser3ClassUtils.findClassBoundaries(text),
				comments,
				text.length());
		List<Parser3ClassUtils.MethodBoundary> methodBoundaries =
				Parser3ClassUtils.findMethodBoundaries(text, classBoundaries);

		Map<String, Set<String>> declaredByScope = new HashMap<>();
		for (Parser3ClassUtils.MethodBoundary method : methodBoundaries) {
			if (comments.contains(method.start)
					|| method.start == completionLineStart && !hasStartedSignature(text, method)) {
				continue;
			}
			declaredByScope
					.computeIfAbsent(scopeKey(method.ownerClass), ignored -> new HashSet<>())
					.add(method.name);
		}

		Map<String, Map<String, List<CallFact>>> callsByScope = new HashMap<>();
		Map<String, List<P3MethodCallFileIndex.MethodCallInfo>> calls =
				P3MethodCallFileIndex.parseCallsFromText(text);
		for (Map.Entry<String, List<P3MethodCallFileIndex.MethodCallInfo>> callEntry : calls.entrySet()) {
			String methodName = callEntry.getKey();
			for (P3MethodCallFileIndex.MethodCallInfo call : callEntry.getValue()) {
				ProgressManager.checkCanceled();
				if (call.isInComment) continue;
				String targetScope = targetScope(call, classBoundaries);
				if (targetScope == null) continue;
				if (declaredByScope.getOrDefault(targetScope, Set.of()).contains(methodName)) {
					continue;
				}
				List<String> parameters = extractParameterNames(text, call);
				if (parameters == null) continue;
				callsByScope
						.computeIfAbsent(targetScope, ignored -> new HashMap<>())
						.computeIfAbsent(methodName, ignored -> new ArrayList<>())
						.add(new CallFact(methodName, parameters, call.offset));
			}
		}

		return new Snapshot(classBoundaries, freezeCalls(callsByScope));
	}

	private static @NotNull List<Parser3ClassUtils.ClassBoundary> filterCommentedClasses(
			@NotNull List<Parser3ClassUtils.ClassBoundary> boundaries,
			@NotNull Parser3ClassUtils.CommentOffsetIndex comments,
			int textLength
	) {
		List<Parser3ClassUtils.ClassBoundary> visible = boundaries.stream()
				.filter(boundary -> !comments.contains(boundary.start))
				.toList();
		if (visible.isEmpty()) return List.of();

		List<Parser3ClassUtils.ClassBoundary> result = new ArrayList<>(visible.size());
		for (int i = 0; i < visible.size(); i++) {
			Parser3ClassUtils.ClassBoundary current = visible.get(i);
			int end = i + 1 < visible.size()
					? visible.get(i + 1).start
					: textLength + 1;
			result.add(new Parser3ClassUtils.ClassBoundary(current.name, current.start, end));
		}
		return List.copyOf(result);
	}

	private static boolean hasStartedSignature(
			@NotNull String text,
			@NotNull Parser3ClassUtils.MethodBoundary method
	) {
		int offset = Math.max(0, method.start + 1);
		if (text.startsWith("static:", offset)) {
			offset += "static:".length();
		} else if (text.startsWith("dynamic:", offset)) {
			offset += "dynamic:".length();
		}
		if (!text.startsWith(method.name, offset)) return false;
		offset += method.name.length();
		while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) {
			offset++;
		}
		return offset < text.length() && text.charAt(offset) == '[';
	}

	private static @NotNull Map<String, Map<String, List<CallFact>>> freezeCalls(
			@NotNull Map<String, Map<String, List<CallFact>>> source
	) {
		Map<String, Map<String, List<CallFact>>> scopes = new HashMap<>();
		for (Map.Entry<String, Map<String, List<CallFact>>> scopeEntry : source.entrySet()) {
			Map<String, List<CallFact>> methods = new HashMap<>();
			for (Map.Entry<String, List<CallFact>> methodEntry : scopeEntry.getValue().entrySet()) {
				methods.put(methodEntry.getKey(), List.copyOf(methodEntry.getValue()));
			}
			scopes.put(scopeEntry.getKey(), Map.copyOf(methods));
		}
		return Map.copyOf(scopes);
	}

	private static @Nullable List<String> extractParameterNames(
			@NotNull String text,
			@NotNull P3MethodCallFileIndex.MethodCallInfo call
	) {
		int openBracket = P3MethodCallArgumentSupport.findOpenBracket(text, call);
		if (openBracket < 0) return null;
		List<P3MethodCallArgumentSupport.ArgumentRange> ranges =
				P3MethodCallArgumentSupport.findConsecutiveArgumentRanges(text, openBracket);
		if (ranges.isEmpty()) return List.of();

		List<String> parameters = new ArrayList<>(ranges.size());
		for (P3MethodCallArgumentSupport.ArgumentRange range : ranges) {
			// Для шаблона объявления нужны имена из текста аргументов, включая блоки кода и выражения.
			P3ResolvedValue value = P3VariableParser.parseArgumentResolvedValueContent(
					text, range.start, range.end, text.length());
			if (value.sourceVarKey == null || value.sourceVarKey.isEmpty()) return null;
			String parameter = rootParameterName(value.sourceVarKey);
			if (parameter.isEmpty()) return null;
			parameters.add(parameter);
		}
		return List.copyOf(parameters);
	}

	private static @NotNull String rootParameterName(@NotNull String sourceVarKey) {
		String root = P3VariableAccessExpression.parse(sourceVarKey).root;
		if (root.startsWith("self.") && root.length() > 5) {
			return root.substring(5);
		}
		int colon = root.indexOf(':');
		if (colon >= 0 && colon < root.length() - 1) {
			return root.substring(colon + 1);
		}
		return root;
	}

	private static @Nullable String targetScope(
			@NotNull P3MethodCallFileIndex.MethodCallInfo call,
			@NotNull List<Parser3ClassUtils.ClassBoundary> classBoundaries
	) {
		return switch (call.callType) {
			case MAIN -> MAIN_SCOPE;
			case SIMPLE, SELF -> scopeKey(
					Parser3ClassUtils.findOwnerClass(call.offset, classBoundaries));
			case BASE, OBJECT, CLASS_STATIC, CLASS_CONSTRUCTOR -> null;
		};
	}

	private static @NotNull String scopeKey(@Nullable String ownerClass) {
		return ownerClass != null ? ownerClass : MAIN_SCOPE;
	}

	private static int findLineStart(@NotNull CharSequence text, int offset) {
		int result = Math.max(0, Math.min(offset, text.length()));
		while (result > 0) {
			char previous = text.charAt(result - 1);
			if (previous == '\n' || previous == '\r') break;
			result--;
		}
		return result;
	}

	private static final class Snapshot {
		private final @NotNull List<Parser3ClassUtils.ClassBoundary> classBoundaries;
		private final @NotNull Map<String, Map<String, List<CallFact>>> callsByScope;

		private Snapshot(
				@NotNull List<Parser3ClassUtils.ClassBoundary> classBoundaries,
				@NotNull Map<String, Map<String, List<CallFact>>> callsByScope
		) {
			this.classBoundaries = List.copyOf(classBoundaries);
			this.callsByScope = callsByScope;
		}

		private @NotNull List<Candidate> getCandidates(int caretOffset) {
			String ownerClass = Parser3ClassUtils.findOwnerClass(caretOffset, classBoundaries);
			Map<String, List<CallFact>> methods = callsByScope.get(scopeKey(ownerClass));
			if (methods == null || methods.isEmpty()) return List.of();

			List<Candidate> result = new ArrayList<>(methods.size());
			for (List<CallFact> methodCalls : methods.values()) {
				CallFact nearest = methodCalls.stream()
						.min(Comparator
								.comparingInt((CallFact call) -> call.offset <= caretOffset ? 0 : 1)
								.thenComparingInt(call -> Math.abs(caretOffset - call.offset)))
						.orElse(null);
				if (nearest != null) {
					result.add(new Candidate(
							nearest.methodName,
							nearest.parameters,
							nearest.offset));
				}
			}
			result.sort(Comparator
					.comparingInt((Candidate candidate) -> candidate.callOffset <= caretOffset ? 0 : 1)
					.thenComparingInt(candidate -> Math.abs(caretOffset - candidate.callOffset)));
			return List.copyOf(result);
		}
	}

	private static final class CacheEntry {
		private final @NotNull Snapshot snapshot;
		private final long fileStamp;
		private final int completionLineStart;
		private final int ignoredFromOffset;
		private final int ignoredLengthDelta;

		private CacheEntry(
				@NotNull Snapshot snapshot,
				long fileStamp,
				int completionLineStart,
				int ignoredFromOffset,
				int ignoredLengthDelta
		) {
			this.snapshot = snapshot;
			this.fileStamp = fileStamp;
			this.completionLineStart = completionLineStart;
			this.ignoredFromOffset = ignoredFromOffset;
			this.ignoredLengthDelta = ignoredLengthDelta;
		}

		private boolean acceptsIncompleteDirectiveEdit(@NotNull DocumentEvent event) {
			if (!isDirectivePrefixFragment(event.getOldFragment())
					|| !isDirectivePrefixFragment(event.getNewFragment())) {
				return false;
			}
			Document document = event.getDocument();
			CharSequence text = document.getCharsSequence();
			int offset = Math.max(0, Math.min(event.getOffset(), text.length()));
			int lineStart = findLineStart(text, offset);
			if (lineStart != completionLineStart || lineStart >= text.length()
					|| text.charAt(lineStart) != '@') {
				return false;
			}
			int prefixEnd = lineStart + 1;
			while (prefixEnd < text.length()
					&& Parser3IdentifierUtils.isVariableIdentifierChar(text.charAt(prefixEnd))) {
				prefixEnd++;
			}
			if (event.getOffset() + event.getNewLength() != prefixEnd) {
				return false;
			}
			for (int lineOffset = prefixEnd; lineOffset < text.length(); lineOffset++) {
				char ch = text.charAt(lineOffset);
				if (ch == '\n' || ch == '\r') break;
				if (ch == '[' || ch == '(' || ch == '{') return false;
				if (!Character.isWhitespace(ch)) return false;
			}
			return true;
		}

		private @NotNull CacheEntry withIgnoredEdit(@NotNull DocumentEvent event) {
			int from = ignoredFromOffset >= 0
					? Math.min(ignoredFromOffset, event.getOffset())
					: event.getOffset();
			int delta = ignoredLengthDelta + event.getNewLength() - event.getOldLength();
			return new CacheEntry(snapshot, fileStamp, completionLineStart, from, delta);
		}

		private int toSnapshotOffset(int currentOffset) {
			if (ignoredFromOffset < 0 || currentOffset < ignoredFromOffset) return currentOffset;
			return Math.max(0, currentOffset - ignoredLengthDelta);
		}

		private static boolean isDirectivePrefixFragment(@NotNull CharSequence fragment) {
			for (int i = 0; i < fragment.length(); i++) {
				char ch = fragment.charAt(i);
				if (ch != '@' && ch != '_' && ch != '-'
						&& !Character.isLetterOrDigit(ch)) {
					return false;
				}
			}
			return true;
		}
	}

	private static final class CallFact {
		private final @NotNull String methodName;
		private final @NotNull List<String> parameters;
		private final int offset;

		private CallFact(
				@NotNull String methodName,
				@NotNull List<String> parameters,
				int offset
		) {
			this.methodName = methodName;
			this.parameters = List.copyOf(parameters);
			this.offset = offset;
		}
	}

	public static final class Candidate {
		public final @NotNull String methodName;
		public final @NotNull List<String> parameters;
		public final int callOffset;

		private Candidate(
				@NotNull String methodName,
				@NotNull List<String> parameters,
				int callOffset
		) {
			this.methodName = methodName;
			this.parameters = List.copyOf(parameters);
			this.callOffset = callOffset;
		}

		public @NotNull String lookupString() {
			return methodName + "[" + String.join(";", parameters) + "]";
		}
	}
}
