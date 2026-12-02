package ru.artlebedev.parser3.completion;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.injected.editor.EditorWindow;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.utils.Parser3PsiUtils;

/**
 * TypedHandlerDelegate для автоматического вызова автокомплита
 * в файловых path-контекстах Parser3.
 */
public class P3UseTypedHandler extends TypedHandlerDelegate {

	private static final boolean DEBUG_PARAM_TEXT = false;

	@Override
	public @NotNull Result beforeCharTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file, @NotNull FileType fileType) {
		if (!isParser3Context(project, file)) {
			return Result.CONTINUE;
		}

		int offset = editor.getCaretModel().getOffset();
		CharSequence text = editor.getDocument().getCharsSequence();
		offset = P3PathCompletionSupport.clampOffset(text, offset);
		if (P3CompletionUtils.shouldScheduleDirectiveDeclarationAutoPopupBeforeInsert(text, offset, c)) {
			showDirectiveDeclarationCompletionAfterInsert(project, editor);
		}
		if (P3CompletionUtils.shouldAutoPopupBooleanLiteral(text, offset, c)) {
			logTyped("beforeCharTyped.booleanLiteral", c, file, offset);
			ApplicationManager.getApplication().invokeLater(
					() -> AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
			);
		}
		boolean staticPropertySeparator =
				P3CompletionUtils.shouldScheduleStaticPropertyAutoPopupBeforeInsert(text, offset, c);
		if (staticPropertySeparator) {
			logTyped("beforeCharTyped.staticPropertySeparator", c, file, offset);
			showBasicCompletionWhenCommitted(project, editor, false, "beforeCharTyped.staticPropertySeparator");
		} else if (P3ClassCompletionContributor.shouldAutoPopupBeforeClassMethodSeparator(text, offset, c)) {
			logTyped("beforeCharTyped.classMethodSeparator", c, file, offset);
			ApplicationManager.getApplication().invokeLater(
					() -> AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
			);
		}
		if (!isInjectedHtmlContext(editor, file)
				&& P3CompletionUtils.shouldScheduleDollarVariablePrefixAutoPopupBeforeInsert(text, offset, c)) {
			logTyped("beforeCharTyped.dollarVariablePrefix", c, file, offset);
			showBasicCompletionWhenCommitted(project, editor, false, "beforeCharTyped.dollarVariablePrefix");
		}
		if (P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert(text, offset, c)) {
			logTyped("beforeCharTyped.caretMethodPrefix", c, file, offset);
			showCaretMethodCompletionWhenCommitted(project, editor, "beforeCharTyped.caretMethodPrefix");
		}
		return Result.CONTINUE;
	}

	@Override
	public @NotNull Result checkAutoPopup(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
		if (!isParser3Context(project, file)) {
			return Result.CONTINUE;
		}

		int offset = editor.getCaretModel().getOffset();
		CharSequence text = editor.getDocument().getCharsSequence();
		offset = P3PathCompletionSupport.clampOffset(text, offset);
		if (DEBUG_PARAM_TEXT) {
			int from = Math.max(0, offset - 40);
			int to = Math.min(text.length(), offset + 20);
			System.out.println("[P3UseTypedHandler] char='" + c + "' offset=" + offset
					+ " text='" + text.subSequence(from, to).toString().replace("\n", "\\n").replace("\r", "\\r") + "'");
		}

		if (file.getVirtualFile() != null) {
			boolean shouldPopup = P3PseudoHashCompletionRegistry.shouldAutoPopupParamText(
					project,
					file.getVirtualFile(),
					text.toString(),
					offset,
					c
			);
			if (DEBUG_PARAM_TEXT) {
				System.out.println("[P3UseTypedHandler] shouldAutoPopupParamText=" + shouldPopup);
			}
			if (shouldPopup) {
				logTyped("checkAutoPopup.paramText", c, file, offset);
				AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
				if (DEBUG_PARAM_TEXT) {
					System.out.println("[P3UseTypedHandler] scheduleAutoPopup for paramText");
				}
				return Result.STOP;
			}

			if (P3TableColumnArgumentCompletionSupport.shouldAutoPopupOnTypedChar(
					project,
					file.getVirtualFile(),
					text.toString(),
					offset,
					c
			)) {
				logTyped("checkAutoPopup.tableColumnArgument", c, file, offset);
				AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
				return Result.STOP;
			}
		}

		if (c == ':') {
			if (P3ClassCompletionContributor.shouldAutoPopupAfterClassMethodSeparator(text, offset, c)) {
				logTyped("checkAutoPopup.classMethodSeparator", c, file, offset);
				AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
				return Result.STOP;
			}
			return Result.CONTINUE;
		}

		if (P3CompletionUtils.shouldAutoPopupVariableDot(text, offset, c)) {
			logTyped("checkAutoPopup.variableDot", c, file, offset);
			showBasicCompletionWhenCommitted(project, editor, true, "checkAutoPopup.variableDot");
			return Result.STOP;
		}

		if (P3CompletionUtils.shouldAutoPopupDollarVariablePrefix(text, offset, c)) {
			if (isInjectedHtmlContext(editor, file)) {
				logTyped("checkAutoPopup.dollarVariablePrefixInjectedHtmlStop", c, file, offset);
				return Result.STOP;
			}
			logTyped("checkAutoPopup.dollarVariablePrefix", c, file, offset);
			showBasicCompletionWhenCommitted(project, editor, false, "checkAutoPopup.dollarVariablePrefix");
			return Result.STOP;
		}

		if (c != '/' && c != '.' && c != '[' && c != '{' && c != ';') {
			return Result.CONTINUE;
		}

		if (P3PathCompletionSupport.shouldAutoPopupOnTypedChar(text, offset, c)) {
			logTyped("checkAutoPopup.path", c, file, offset);
			AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
			return Result.STOP;
		}

		return Result.CONTINUE;
	}

	private static boolean isParser3Context(@NotNull Project project, @NotNull PsiFile file) {
		if (Parser3PsiUtils.isParser3File(file)) {
			return true;
		}
		PsiFile topLevelFile = InjectedLanguageManager.getInstance(project).getTopLevelFile(file);
		return topLevelFile != file && Parser3PsiUtils.isParser3File(topLevelFile);
	}

	private static boolean isInjectedHtmlContext(@NotNull Editor editor, @NotNull PsiFile file) {
		return editor instanceof EditorWindow && "HTML".equalsIgnoreCase(file.getLanguage().getID());
	}

	private static void showBasicCompletionWhenCommitted(
			@NotNull Project project,
			@NotNull Editor editor,
			boolean variableDot,
			@NotNull String route
	) {
		Editor completionEditor = editor instanceof EditorWindow
				? ((EditorWindow) editor).getDelegate()
				: editor;
		ApplicationManager.getApplication().invokeLater(() -> {
			if (project.isDisposed()) {
				return;
			}
			if (completionEditor instanceof EditorEx && ((EditorEx) completionEditor).isDisposed()) {
				return;
			}
			PsiDocumentManager.getInstance(project).commitAllDocuments();
			if (variableDot) {
				if (!isCurrentDollarVariableDot(completionEditor)) {
					return;
				}
				if (LookupManager.getActiveLookup(completionEditor) != null) {
					logCompletionInvoke(route, variableDot, "invokeBasicExistingLookup", completionEditor);
					P3VariableInsertHandler.showBasicCompletion(project, completionEditor);
					return;
				}
				logCompletionInvoke(route, variableDot, "scheduleBasicAutoPopup", completionEditor);
				P3VariableInsertHandler.scheduleBasicAutoPopup(project, completionEditor);
				return;
			}
			if (LookupManager.getActiveLookup(completionEditor) != null) {
				return;
			}
			if (!isCurrentRootCompletionPrefix(completionEditor)) {
				return;
			}
			logCompletionInvoke(route, variableDot, "invokeBasic", completionEditor);
			P3VariableInsertHandler.showBasicCompletion(project, completionEditor);
		});
	}

	private static void showCaretMethodCompletionWhenCommitted(
			@NotNull Project project,
			@NotNull Editor editor,
			@NotNull String route
	) {
		Editor completionEditor = editor instanceof EditorWindow
				? ((EditorWindow) editor).getDelegate()
				: editor;
		ApplicationManager.getApplication().invokeLater(() -> {
			if (project.isDisposed()) {
				return;
			}
			if (completionEditor instanceof EditorEx && ((EditorEx) completionEditor).isDisposed()) {
				return;
			}
			PsiDocumentManager.getInstance(project).commitAllDocuments();
			if (LookupManager.getActiveLookup(completionEditor) != null) {
				return;
			}
			if (!isCurrentCaretMethodPrefix(completionEditor)) {
				return;
			}
			logCompletionInvoke(route, false, "invokeBasicCaretMethod", completionEditor);
			P3VariableInsertHandler.showBasicCompletion(project, completionEditor);
		});
	}

	private static void showDirectiveDeclarationCompletionAfterInsert(
			@NotNull Project project,
			@NotNull Editor editor
	) {
		Editor completionEditor = editor instanceof EditorWindow
				? ((EditorWindow) editor).getDelegate()
				: editor;
		ApplicationManager.getApplication().invokeLater(() -> {
			if (project.isDisposed()) {
				return;
			}
			if (completionEditor instanceof EditorEx && ((EditorEx) completionEditor).isDisposed()) {
				return;
			}
			if (LookupManager.getActiveLookup(completionEditor) != null) {
				return;
			}
			CharSequence text = completionEditor.getDocument().getCharsSequence();
			int offset = P3PathCompletionSupport.clampOffset(
					text,
					completionEditor.getCaretModel().getOffset()
			);
			if (!P3CompletionUtils.isDirectiveDeclarationPrefixContext(text, offset)) {
				return;
			}
			P3VariableInsertHandler.showBasicCompletionWithoutEagerCommit(
					project,
					completionEditor);
		});
	}

	private static void logCompletionInvoke(
			@NotNull String route,
			boolean variableDot,
			@NotNull String action,
			@NotNull Editor completionEditor
	) {
		long requestId = P3CompletionPerfLog.nextRequestId();
		P3CompletionPerfLog.logTrace("P3TypedCompletion", requestId,
				action + " route=" + route
						+ " variableDot=" + variableDot
						+ " offset=" + completionEditor.getCaretModel().getOffset());
	}

	private static void logTyped(
			@NotNull String route,
			char c,
			@NotNull PsiFile file,
			int offset
	) {
		long requestId = P3CompletionPerfLog.nextRequestId();
		P3CompletionPerfLog.logTrace("P3TypedCompletion", requestId,
				"route=" + route
						+ " char='" + c + "'"
						+ " file=" + file.getName()
						+ " offset=" + offset);
	}

	private static boolean isCurrentRootCompletionPrefix(@NotNull Editor editor) {
		int offset = editor.getCaretModel().getOffset();
		CharSequence text = editor.getDocument().getCharsSequence();
		offset = P3PathCompletionSupport.clampOffset(text, offset);
		if (offset <= 0) {
			return false;
		}
		if (P3CompletionUtils.isDollarVariableDotCompletionContext(text, offset)) {
			return false;
		}
		return P3CompletionUtils.shouldAutoPopupDollarVariablePrefix(text, offset, text.charAt(offset - 1))
				|| P3CompletionUtils.isBuiltinStaticPropertyPrefixCompletionContext(text, offset)
				|| P3CompletionUtils.isDollarStaticPropertyPrefixCompletionContext(text, offset);
	}

	private static boolean isCurrentDollarVariableDot(@NotNull Editor editor) {
		int offset = editor.getCaretModel().getOffset();
		CharSequence text = editor.getDocument().getCharsSequence();
		offset = P3PathCompletionSupport.clampOffset(text, offset);
		return P3CompletionUtils.isDollarVariableDotCompletionContext(text, offset);
	}

	private static boolean isCurrentCaretMethodPrefix(@NotNull Editor editor) {
		int offset = editor.getCaretModel().getOffset();
		CharSequence text = editor.getDocument().getCharsSequence();
		offset = P3PathCompletionSupport.clampOffset(text, offset);
		if (offset <= 0) {
			return false;
		}
		return P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert(text, offset, text.charAt(offset - 1));
	}
}
