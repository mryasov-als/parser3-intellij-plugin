package ru.artlebedev.parser3.index;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.TestOnly;
import ru.artlebedev.parser3.utils.Parser3FormFieldNameExtractor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Ограниченный кеш статических HTML-имён полей формы в текущих Parser3-файлах.
 */
@Service(Service.Level.PROJECT)
public final class P3FormFieldNameCache implements Disposable {

	private static final int FILE_LIMIT = 128;
	private static final int MAX_TAG_LOOKBEHIND = 16_384;

	private final Object lock = new Object();
	private final LinkedHashMap<VirtualFile, CacheEntry> entries =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<VirtualFile, CacheEntry> eldest) {
					return size() > FILE_LIMIT;
				}
			};
	private final AtomicLong buildCount = new AtomicLong();

	public P3FormFieldNameCache(@NotNull Project project) {
		EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
				new DocumentListener() {
					@Override
					public void documentChanged(@NotNull DocumentEvent event) {
						handleDocumentChange(event);
					}
				},
				this
		);
	}

	public static @NotNull P3FormFieldNameCache getInstance(@NotNull Project project) {
		return project.getService(P3FormFieldNameCache.class);
	}

	public @NotNull Set<String> getNames(
			@NotNull VirtualFile file,
			@NotNull CharSequence text
	) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		Document document = documentManager.getCachedDocument(file);
		long documentStamp = document != null ? document.getModificationStamp() : -1L;
		long fileStamp = file.getModificationStamp();

		synchronized (lock) {
			CacheEntry cached = entries.get(file);
			if (cached != null && cached.matches(documentStamp, fileStamp)) {
				return cached.names;
			}
		}

		Set<String> names = Collections.unmodifiableSet(
				new LinkedHashSet<>(Parser3FormFieldNameExtractor.collect(text))
		);
		buildCount.incrementAndGet();

		boolean revisionStable = file.getModificationStamp() == fileStamp
				&& (document == null || document.getModificationStamp() == documentStamp);
		if (revisionStable) {
			synchronized (lock) {
				entries.put(file, new CacheEntry(documentStamp, fileStamp, names));
			}
		}
		return names;
	}

	private void handleDocumentChange(@NotNull DocumentEvent event) {
		VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
		if (file == null) {
			return;
		}
		synchronized (lock) {
			CacheEntry cached = entries.get(file);
			if (cached == null) {
				return;
			}
			if (mayAffectHtmlTag(event)) {
				entries.remove(file);
				return;
			}
			entries.put(
					file,
					new CacheEntry(
							event.getDocument().getModificationStamp(),
							file.getModificationStamp(),
							cached.names)
			);
		}
	}

	private static boolean mayAffectHtmlTag(@NotNull DocumentEvent event) {
		if (containsTagBoundary(event.getOldFragment())
				|| containsTagBoundary(event.getNewFragment())
				|| containsParserCommentBoundary(event.getOldFragment())
				|| containsParserCommentBoundary(event.getNewFragment())
				|| touchesRemDirective(event)) {
			return true;
		}

		CharSequence text = event.getDocument().getCharsSequence();
		int offset = Math.min(
				text.length(),
				Math.max(0, event.getOffset() + event.getNewLength())
		);
		int minOffset = Math.max(0, offset - MAX_TAG_LOOKBEHIND);
		for (int i = offset - 1; i >= minOffset; i--) {
			char ch = text.charAt(i);
			if (ch == '>') {
				return false;
			}
			if (ch == '<') {
				return true;
			}
		}
		return false;
	}

	private static boolean touchesRemDirective(@NotNull DocumentEvent event) {
		CharSequence currentText = event.getDocument().getCharsSequence();
		int offset = Math.max(0, Math.min(event.getOffset(), currentText.length()));
		int currentEnd = Math.max(
				offset,
				Math.min(currentText.length(), offset + event.getNewLength())
		);
		int from = Math.max(0, offset - 16);
		int to = Math.min(currentText.length(), currentEnd + 16);
		if (containsSequence(currentText, from, to, "^rem{")) {
			return true;
		}

		StringBuilder oldWindow = new StringBuilder(
				to - from - event.getNewLength() + event.getOldLength()
		);
		oldWindow.append(currentText, from, offset);
		oldWindow.append(event.getOldFragment());
		oldWindow.append(currentText, currentEnd, to);
		return containsSequence(oldWindow, 0, oldWindow.length(), "^rem{");
	}

	private static boolean containsSequence(
			@NotNull CharSequence text,
			int from,
			int to,
			@NotNull String expected
	) {
		int lastStart = to - expected.length();
		for (int offset = from; offset <= lastStart; offset++) {
			boolean matches = true;
			for (int i = 0; i < expected.length(); i++) {
				if (text.charAt(offset + i) != expected.charAt(i)) {
					matches = false;
					break;
				}
			}
			if (matches) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsParserCommentBoundary(@NotNull CharSequence text) {
		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			if (ch == '#' || ch == '{' || ch == '}') {
				return true;
			}
		}
		return false;
	}

	private static boolean containsTagBoundary(@NotNull CharSequence text) {
		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			if (ch == '<' || ch == '>') {
				return true;
			}
		}
		return false;
	}

	@Override
	public void dispose() {
		synchronized (lock) {
			entries.clear();
		}
	}

	@TestOnly
	public void clearForTests() {
		synchronized (lock) {
			entries.clear();
		}
		buildCount.set(0L);
	}

	@TestOnly
	public long getBuildCountForTests() {
		return buildCount.get();
	}

	@TestOnly
	public int getSizeForTests() {
		synchronized (lock) {
			return entries.size();
		}
	}

	@TestOnly
	public long getCachedCharacterCountForTests() {
		return 0L;
	}

	private static final class CacheEntry {
		private final long documentStamp;
		private final long fileStamp;
		private final @NotNull Set<String> names;

		private CacheEntry(
				long documentStamp,
				long fileStamp,
				@NotNull Set<String> names
		) {
			this.documentStamp = documentStamp;
			this.fileStamp = fileStamp;
			this.names = names;
		}

		private boolean matches(long currentDocumentStamp, long currentFileStamp) {
			return documentStamp == currentDocumentStamp && fileStamp == currentFileStamp;
		}
	}
}
