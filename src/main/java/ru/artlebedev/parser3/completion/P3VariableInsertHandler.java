package ru.artlebedev.parser3.completion;

import com.intellij.codeInsight.completion.InsertHandler;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.completion.CompletionInitializationContext;
import com.intellij.codeInsight.completion.CodeCompletionHandlerBase;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupFocusDegree;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.lookup.impl.LookupImpl;
import com.intellij.injected.editor.DocumentWindow;
import com.intellij.injected.editor.EditorWindow;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.Parser3PsiUtils;
import ru.artlebedev.parser3.utils.Parser3VariableTailUtils;
import com.intellij.util.Alarm;

/**
 * InsertHandler для переменных Parser3.
 * Удаляет остаток старого имени переменной после курсора.
 *
 * Удаляет ТОЛЬКО символы идентификатора: буквы, цифры, '_', '-'.
 * Любой другой символ — стоп (не удаляется).
 *
 * Примеры:
 * - $self.v|ar + выбор var → $self.var (удаляет "ar")
 * - $v|ar&field + выбор var → $var&field (НЕ удаляет "&field")
 * - $s[field=$v|&field2=15] + выбор var → $s[field=$var&field2=15]
 */
public final class P3VariableInsertHandler implements InsertHandler<LookupElement> {

	public static final P3VariableInsertHandler INSTANCE = new P3VariableInsertHandler();
	private static final boolean DEBUG_POPUP = false;
	private static final Key<Boolean> SUPPRESS_EXPLICIT_USER_TEMPLATES_ONCE =
			Key.create("Parser3.variable.dot.auto.popup.suppress.explicit.user.templates.once");

	@Override
	public void handleInsert(@NotNull InsertionContext context, @NotNull LookupElement item) {
		suppressDuplicateCompletionDot(context, item);
		Document doc = context.getDocument();
		int tailOffset = context.getTailOffset();
		CharSequence text = doc.getCharsSequence();
		int textLength = text.length();

		// Удаляем только символы идентификатора (остаток старого имени)
		int endOffset = skipIdentifierChars(text, tailOffset, textLength);

		// Удаляем остаток старого имени
		if (endOffset > tailOffset) {
			doc.deleteString(tailOffset, endOffset);
		}
	}

	public static @NotNull InsertHandler<LookupElement> createNormalContextHandler(
			@NotNull String originalText,
			int caretOffset,
			@Nullable String suffix,
			boolean openPopupAfterInsert
	) {
		int safeCaretOffset = Math.max(0, Math.min(caretOffset, originalText.length()));
		int lineStart = safeCaretOffset;
		while (lineStart > 0 && originalText.charAt(lineStart - 1) != '\n' && originalText.charAt(lineStart - 1) != '\r') {
			lineStart--;
		}

		int lineEnd = safeCaretOffset;
		while (lineEnd < originalText.length() && originalText.charAt(lineEnd) != '\n' && originalText.charAt(lineEnd) != '\r') {
			lineEnd++;
		}

		int dollarPos = safeCaretOffset - 1;
		while (dollarPos >= lineStart) {
			if (originalText.charAt(dollarPos) == '$') {
				break;
			}
			dollarPos--;
		}
		if (dollarPos < lineStart) {
			return (context, item) -> {
				suppressDuplicateCompletionDot(context, item);
				INSTANCE.handleInsert(context, item);
				if (suffix != null && !suffix.isEmpty()) {
					Document doc = context.getDocument();
					int tail = context.getTailOffset();
					doc.insertString(tail, suffix);
					context.getEditor().getCaretModel().moveToOffset(tail + suffix.length());
				}
				if (openPopupAfterInsert) {
					showBasicCompletionLater(context.getProject(), context.getEditor());
				}
			};
		}

		int varEnd = skipIdentifierChars(originalText, safeCaretOffset, originalText.length());
		final int restoreLineStart = lineStart;
		int prefixEnd = computeVariableInsertPrefixEnd(originalText, dollarPos, safeCaretOffset);
		String linePrefix = originalText.substring(lineStart, prefixEnd);
		String lineSuffix = originalText.substring(varEnd, lineEnd);
		String insertSuffix = suffix != null ? suffix : "";
		final boolean needsDeferredRestore = linePrefix.indexOf('<') != -1 || lineSuffix.indexOf('>') != -1;

		return (context, item) -> {
			suppressDuplicateCompletionDot(context, item);
			if (context.getCompletionChar() == '.' && insertSuffix.endsWith(".")) {
				context.setAddCompletionChar(false);
			}
			Document doc = resolveHostDocument(context);
			Editor editor = resolveCompletionEditor(context, doc);
			String insertedText = item.getLookupString() + insertSuffix;
			String effectiveLineSuffix = insertedText.endsWith(".") && lineSuffix.startsWith(".")
					? lineSuffix.substring(1)
					: lineSuffix;
			String expectedLine = linePrefix + insertedText + effectiveLineSuffix;
			boolean hasInjectedDocument = doc != context.getDocument();
			int caretTarget = Math.min(doc.getTextLength(),
					restoreLineStart + linePrefix.length() + insertedText.length());
			Runnable finishCaretAndPopup = () -> {
				moveCaretToHostOffset(editor, doc, caretTarget);
				if (openPopupAfterInsert && !needsDeferredRestore) {
					Editor popupEditor = resolveHostCompletionEditor(context.getProject(), editor, doc);
					moveCaretToHostOffset(popupEditor, doc, caretTarget);
					showBasicCompletionLater(context.getProject(), popupEditor);
				}
			};
			Runnable restoreHostLine = () -> {
				replaceCurrentLine(doc, restoreLineStart, expectedLine);
				context.commitDocument();
				context.setTailOffset(caretTarget);
				context.getOffsetMap().addOffset(InsertionContext.TAIL_OFFSET, caretTarget);
				context.getOffsetMap().addOffset(CompletionInitializationContext.SELECTION_END_OFFSET, caretTarget);
				context.getOffsetMap().addOffset(CompletionInitializationContext.IDENTIFIER_END_OFFSET, caretTarget);
				finishCaretAndPopup.run();
			};
			Runnable restoreHostLineWithoutContext = () -> {
				replaceCurrentLine(doc, restoreLineStart, expectedLine);
				PsiDocumentManager.getInstance(context.getProject()).commitDocument(doc);
				finishCaretAndPopup.run();
			};
			Runnable restoreHostLineFinally = () -> {
				replaceCurrentLine(doc, restoreLineStart, expectedLine);
				moveCaretToHostOffset(editor, doc, caretTarget);
			};

			if (hasInjectedDocument) {
				boolean[] restored = {false};
				Runnable restoreHostLineWithContextOnce = () -> {
					if (restored[0]) {
						return;
					}
					restored[0] = true;
					restoreHostLine.run();
				};
				Runnable restoreHostLineWithoutContextOnce = () -> {
					if (restored[0]) {
						return;
					}
					restored[0] = true;
					restoreHostLineWithoutContext.run();
				};
				Runnable previous = context.getLaterRunnable();
				context.setLaterRunnable(() -> {
					if (previous != null) {
						previous.run();
					}
					restoreHostLineWithContextOnce.run();
				});
				ApplicationManager.getApplication().invokeLater(() -> {
					if (context.getProject().isDisposed() || restored[0]) {
						return;
					}
					CommandProcessor.getInstance().executeCommand(context.getProject(), () ->
									CommandProcessor.getInstance().runUndoTransparentAction(() ->
											ApplicationManager.getApplication().runWriteAction(restoreHostLineWithoutContextOnce)),
							"Parser3 Restore Injected Variable Completion",
							null);
				});
			} else {
				restoreHostLine.run();
			}

			if (needsDeferredRestore) {
				ApplicationManager.getApplication().invokeLater(() -> {
					if (context.getProject().isDisposed()) {
						return;
					}
					CommandProcessor.getInstance().executeCommand(context.getProject(), () ->
							CommandProcessor.getInstance().runUndoTransparentAction(() ->
									ApplicationManager.getApplication().runWriteAction(restoreHostLineFinally)),
							"Parser3 Restore HTML Variable Completion",
							null);
					PsiDocumentManager.getInstance(context.getProject()).commitDocument(doc);
					moveCaretToHostOffset(editor, doc, caretTarget);
					if (openPopupAfterInsert) {
						ApplicationManager.getApplication().invokeLater(() -> {
							if (context.getProject().isDisposed()) {
								return;
							}
							Editor popupEditor = resolveHostCompletionEditor(context.getProject(), editor, doc);
							moveCaretToHostOffset(popupEditor, doc, Math.min(caretTarget, doc.getTextLength()));
							showBasicCompletion(context.getProject(), popupEditor);
						});
					}
				});
			}
		};
	}

	private static int computeVariableInsertPrefixEnd(
			@NotNull String originalText,
			int dollarPos,
			int safeCaretOffset
	) {
		int prefixEnd = dollarPos + 1 < safeCaretOffset && originalText.charAt(dollarPos + 1) == '{'
				? dollarPos + 2
				: dollarPos + 1;
		String[] scopedPrefixes = {"self.", "MAIN:", "BASE:"};
		for (String scopedPrefix : scopedPrefixes) {
			int scopedEnd = prefixEnd + scopedPrefix.length();
			if (scopedEnd <= safeCaretOffset
					&& scopedEnd <= originalText.length()
					&& originalText.startsWith(scopedPrefix, prefixEnd)) {
				return scopedEnd;
			}
		}

		if (prefixEnd < safeCaretOffset
				&& Parser3IdentifierUtils.isIdentifierStart(originalText.charAt(prefixEnd))) {
			int classEnd = prefixEnd + 1;
			while (classEnd < safeCaretOffset
					&& Parser3IdentifierUtils.isIdentifierChar(originalText.charAt(classEnd))) {
				classEnd++;
			}
			if (classEnd < safeCaretOffset && originalText.charAt(classEnd) == ':') {
				return classEnd + 1;
			}
		}
		return prefixEnd;
	}

	static void suppressDuplicateCompletionDot(@NotNull InsertionContext context, @NotNull LookupElement item) {
		if (context.getCompletionChar() == '.' && item.getLookupString().endsWith(".")) {
			context.setAddCompletionChar(false);
		}
	}

	private static void showBasicCompletionLater(@NotNull Project project, @NotNull Editor editor) {
		ApplicationManager.getApplication().invokeLater(() -> {
			if (project.isDisposed() || editor instanceof EditorEx && ((EditorEx) editor).isDisposed()) {
				return;
			}
			if (!isCurrentDollarVariableDot(editor)) {
				if (DEBUG_POPUP) {
					System.out.println("[P3VariableInsertHandler] skip dot popup: editor=" + editor
							+ " offset=" + editor.getCaretModel().getOffset()
							+ " text=" + debugAroundCaret(editor));
				}
				return;
			}
			if (DEBUG_POPUP) {
				System.out.println("[P3VariableInsertHandler] show dot popup: editor=" + editor
						+ " offset=" + editor.getCaretModel().getOffset()
						+ " text=" + debugAroundCaret(editor));
			}
			showBasicCompletion(project, editor);
		});
	}

	private static boolean isCurrentDollarVariableDot(@NotNull Editor editor) {
		CharSequence text = editor.getDocument().getCharsSequence();
		int offset = Math.max(0, Math.min(editor.getCaretModel().getOffset(), text.length()));
		return P3CompletionUtils.isDollarVariableDotCompletionContext(text, offset);
	}

	private static @NotNull String debugAroundCaret(@NotNull Editor editor) {
		CharSequence text = editor.getDocument().getCharsSequence();
		int offset = Math.max(0, Math.min(editor.getCaretModel().getOffset(), text.length()));
		int from = Math.max(0, offset - 40);
		int to = Math.min(text.length(), offset + 40);
		return text.subSequence(from, to).toString().replace("\n", "\\n");
	}

	private static void replaceCurrentLine(@NotNull Document doc, int lineAnchorOffset, @NotNull String expectedLine) {
		int safeAnchor = Math.max(0, Math.min(lineAnchorOffset, doc.getTextLength()));
		int currentLine = doc.getLineNumber(safeAnchor);
		int currentLineStart = doc.getLineStartOffset(currentLine);
		int currentLineEnd = doc.getLineEndOffset(currentLine);
		doc.replaceString(currentLineStart, currentLineEnd, expectedLine);
	}

	static @NotNull Document resolveHostDocument(@NotNull InsertionContext context) {
		PsiFile currentFile = context.getFile();
		if (currentFile == null) {
			return context.getDocument();
		}

		PsiFile topLevelFile = InjectedLanguageManager.getInstance(context.getProject()).getTopLevelFile(currentFile);
		if (topLevelFile != null && topLevelFile != currentFile && Parser3PsiUtils.isParser3File(topLevelFile)) {
			Document topLevelDocument = PsiDocumentManager.getInstance(context.getProject()).getDocument(topLevelFile);
			if (topLevelDocument != null) {
				return topLevelDocument;
			}
		}

		return context.getDocument();
	}

	static @NotNull Editor resolveCompletionEditor(@NotNull InsertionContext context, @NotNull Document hostDocument) {
		Editor currentEditor = context.getEditor();
		Document currentDocument = currentEditor.getDocument();
		if (currentDocument == hostDocument) {
			return currentEditor;
		}
		if (currentDocument instanceof DocumentWindow
				&& ((DocumentWindow) currentDocument).getDelegate() == hostDocument) {
			return currentEditor;
		}

		Editor[] editors = EditorFactory.getInstance().getEditors(hostDocument, context.getProject());
		if (editors.length > 0) {
			return editors[0];
		}

		return currentEditor;
	}

	static @NotNull Editor resolveHostCompletionEditor(
			@NotNull Project project,
			@NotNull Editor editor,
			@NotNull Document hostDocument
	) {
		if (editor instanceof EditorWindow) {
			Editor delegate = ((EditorWindow) editor).getDelegate();
			if (delegate.getDocument() == hostDocument) {
				return delegate;
			}
		}
		if (editor.getDocument() == hostDocument) {
			return editor;
		}

		Editor[] editors = EditorFactory.getInstance().getEditors(hostDocument, project);
		if (editors.length > 0) {
			return editors[0];
		}

		return editor;
	}

	static void moveCaretToHostOffset(
			@NotNull Editor editor,
			@NotNull Document hostDocument,
			int hostOffset
	) {
		int safeHostOffset = Math.max(0, Math.min(hostOffset, hostDocument.getTextLength()));
		Document editorDocument = editor.getDocument();
		if (editorDocument instanceof DocumentWindow
				&& ((DocumentWindow) editorDocument).getDelegate() == hostDocument) {
			int injectedOffset = ((DocumentWindow) editorDocument).hostToInjected(safeHostOffset);
			if (injectedOffset >= 0) {
				editor.getCaretModel().moveToOffset(injectedOffset);
			}
			return;
		}
		editor.getCaretModel().moveToOffset(safeHostOffset);
	}

	static void showBasicCompletion(@NotNull Project project, @NotNull Editor editor) {
		markVariableDotAutoPopup(editor);
		PsiDocumentManager.getInstance(project).commitAllDocuments();
		invokeBasicCompletion(project, editor);
	}

	static void showBasicCompletionWithoutEagerCommit(
			@NotNull Project project,
			@NotNull Editor editor
	) {
		markVariableDotAutoPopup(editor);
		invokeBasicCompletion(project, editor);
	}

	private static void invokeBasicCompletion(@NotNull Project project, @NotNull Editor editor) {
		new CodeCompletionHandlerBase(CompletionType.BASIC, false, true, false)
				.invokeCompletion(project, editor);
		selectFirstItemInAsyncLookup(project, editor);
	}

	static void scheduleBasicAutoPopup(@NotNull Project project, @NotNull Editor editor) {
		markVariableDotAutoPopup(editor);
		AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
		showBasicCompletionIfAutoPopupDidNotStart(project, editor);
	}

	private static void showBasicCompletionIfAutoPopupDidNotStart(@NotNull Project project, @NotNull Editor editor) {
		ApplicationManager.getApplication().invokeLater(() -> {
			if (project.isDisposed() || editor instanceof EditorEx && ((EditorEx) editor).isDisposed()) {
				return;
			}
			if (LookupManager.getActiveLookup(editor) != null || !isCurrentDollarVariableDot(editor)) {
				return;
			}
			showBasicCompletion(project, editor);
		});
	}

	public static boolean consumeVariableDotAutoPopupUserTemplateSuppression(@NotNull Editor editor) {
		boolean suppress = Boolean.TRUE.equals(editor.getUserData(SUPPRESS_EXPLICIT_USER_TEMPLATES_ONCE));
		if (suppress) {
			editor.putUserData(SUPPRESS_EXPLICIT_USER_TEMPLATES_ONCE, null);
		}
		return suppress;
	}

	private static void markVariableDotAutoPopup(@NotNull Editor editor) {
		editor.putUserData(SUPPRESS_EXPLICIT_USER_TEMPLATES_ONCE, Boolean.TRUE);
	}

	private static void selectFirstItemInAsyncLookup(@NotNull Project project, @NotNull Editor editor) {
		Alarm alarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, project);
		int[] attemptsLeft = {20};
		Runnable trySelect = new Runnable() {
			@Override
			public void run() {
				if (project.isDisposed()) {
					alarm.cancelAllRequests();
					return;
				}
				Lookup activeLookup = LookupManager.getActiveLookup(editor);
				if (ensureFirstLookupItemSelected(activeLookup)) {
					alarm.cancelAllRequests();
					return;
				}
				attemptsLeft[0]--;
				if (attemptsLeft[0] > 0) {
					alarm.addRequest(this, 20);
				}
			}
		};
		alarm.addRequest(trySelect, 0);
	}

	public static boolean ensureFirstLookupItemSelected(@Nullable Lookup lookup) {
		if (!(lookup instanceof LookupImpl)) {
			return false;
		}
		LookupImpl lookupImpl = (LookupImpl) lookup;
		if (lookupImpl.isLookupDisposed()) {
			return false;
		}
		java.util.List<LookupElement> items = lookupImpl.getItems();
		if (items.isEmpty()) {
			return false;
		}
		if (lookupImpl.getCurrentItem() == null || lookupImpl.getSelectedIndex() < 0) {
			lookupImpl.setCurrentItem(items.get(0));
		}
		if (lookupImpl.getLookupFocusDegree() != LookupFocusDegree.FOCUSED) {
			lookupImpl.setLookupFocusDegree(LookupFocusDegree.FOCUSED);
		}
		lookupImpl.ensureSelectionVisible(false);
		lookupImpl.getList().repaint();
		lookupImpl.getComponent().repaint();
		return true;
	}

	static int findCaretAfterInsertedVariable(@NotNull Document doc, int preferredOffset, @NotNull String lookupString) {
		CharSequence text = doc.getCharsSequence();
		String fullText = text.toString();
		int safePreferredOffset = Math.max(0, Math.min(preferredOffset, text.length()));
		int insertedStart = safePreferredOffset - lookupString.length();
		if (insertedStart >= 0
				&& lookupString.contentEquals(text.subSequence(insertedStart, safePreferredOffset))) {
			return safePreferredOffset;
		}

		String needle = "$" + lookupString;
		int bestOffset = -1;
		int bestDistance = Integer.MAX_VALUE;
		int index = fullText.indexOf(needle);
		while (index >= 0) {
			int candidate = index + needle.length();
			int distance = Math.abs(candidate - safePreferredOffset);
			if (distance < bestDistance) {
				bestDistance = distance;
				bestOffset = candidate;
			}
			index = fullText.indexOf(needle, index + 1);
		}
		if (bestOffset >= 0) {
			return bestOffset;
		}
		return safePreferredOffset;
	}

	/**
	 * Пропускает символы идентификатора: буквы, цифры, '_', '-'.
	 * Используется для определения конца старого имени переменной.
	 */
	static int skipIdentifierChars(@NotNull CharSequence text, int from, int limit) {
		return Parser3VariableTailUtils.skipIdentifierChars(text, from, limit);
	}
}
