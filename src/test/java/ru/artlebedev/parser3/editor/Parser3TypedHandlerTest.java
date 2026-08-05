package ru.artlebedev.parser3.editor;

import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.injected.editor.DocumentWindow;
import com.intellij.openapi.editor.CaretModel;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiFile;
import ru.artlebedev.parser3.Parser3TestCase;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;

public class Parser3TypedHandlerTest extends Parser3TestCase {
	public void testSqlInjectedClosingBracketDoesNotInvalidateInjectedEditor() {
		PsiFile file = createParser3File("typed_handler_host.p", "@main[]\n");
		AtomicBoolean injectedDocumentTouched = new AtomicBoolean(false);
		Document document = createInjectedDocumentWindow(injectedDocumentTouched);
		Editor editor = createInjectedEditor(document);

		TypedHandlerDelegate.Result result = new Parser3TypedHandler().charTyped(']', getProject(), editor, file);

		assertEquals("В injected editor закрывающая скобка должна пропускаться без destructive форматирования",
				TypedHandlerDelegate.Result.CONTINUE, result);
		assertFalse("TypedHandler не должен даже читать DocumentWindow для автоформатирования закрывающих скобок",
				injectedDocumentTouched.get());
	}

	private static Document createInjectedDocumentWindow(AtomicBoolean touched) {
		return (Document) Proxy.newProxyInstance(
				Parser3TypedHandlerTest.class.getClassLoader(),
				new Class[]{DocumentWindow.class},
				(proxy, method, args) -> {
					if ("toString".equals(method.getName())) {
						return "TestDocumentWindow";
					}
					touched.set(true);
					throw new AssertionError("DocumentWindow не должен использоваться для автоформатирования");
				});
	}

	private static Editor createInjectedEditor(Document document) {
		CaretModel caretModel = (CaretModel) Proxy.newProxyInstance(
				Parser3TypedHandlerTest.class.getClassLoader(),
				new Class[]{CaretModel.class},
				(proxy, method, args) -> {
					if ("getOffset".equals(method.getName())) {
						return 1;
					}
					if ("toString".equals(method.getName())) {
						return "TestCaretModel";
					}
					throw new AssertionError("CaretModel." + method.getName() + " не должен использоваться в тесте");
				});
		return (Editor) Proxy.newProxyInstance(
				Parser3TypedHandlerTest.class.getClassLoader(),
				new Class[]{Editor.class},
				(proxy, method, args) -> {
					if ("getDocument".equals(method.getName())) {
						return document;
					}
					if ("getCaretModel".equals(method.getName())) {
						return caretModel;
					}
					if ("toString".equals(method.getName())) {
						return "TestInjectedEditor";
					}
					throw new AssertionError("Editor." + method.getName() + " не должен использоваться в тесте");
				});
	}
}
