package ru.artlebedev.parser3.structure;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.Sorter;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.lang.LanguageStructureViewBuilder;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.DumbModeTestUtils;
import com.intellij.testFramework.PlatformTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class P3StructureViewTest extends Parser3TestCase {

	public void testMainAndClassMethodsAreShownInSourceOrderWithParameters() {
		StructureContext context = openStructure("""
				@main[]
				@load[first;second][temporary]
				@auto[]
				@conf[]
				@USE
				lib/test.p

				@CLASS
				First
				@BASE
				Base
				@GET_title[]
				@static:build[value]

				@CLASS
				First
				@OPTIONS
				locals
				@SET_title[value]
				@dynamic:render[data]
				""");

		TreeElement[] rootChildren = context.model.getRoot().getChildren();
		assertEquals(
				List.of(
						"@main[]",
						"@load[first; second]",
						"@auto[]",
						"@conf[]",
						"@CLASS First",
						"@CLASS First"),
				presentations(rootChildren));
		assertEquals(
				List.of("@GET_title[]", "@static:build[value]"),
				presentations(rootChildren[4].getChildren()));
		assertEquals(
				List.of("@SET_title[value]", "@dynamic:render[data]"),
				presentations(rootChildren[5].getChildren()));
		assertDoesntContain(
				flattenPresentations(rootChildren),
				"@USE",
				"@BASE",
				"@OPTIONS");
		assertTrue(
				Arrays.asList(context.model.getSorters())
						.contains(Sorter.ALPHA_SORTER));
	}

	public void testFactoryIsNotRegisteredForPlainText() {
		PsiFile file = myFixture.configureByText(
				PlainTextFileType.INSTANCE,
				"@main[]");

		assertNull(
				LanguageStructureViewBuilder.getInstance()
						.getStructureViewBuilder(file));
	}

	public void testRepeatedMethodsAndClassSectionsRemainSeparate() {
		StructureContext context = openStructure("""
				@same[first]
				@same[second]

				@CLASS
				Item
				@same[class_first]

				@CLASS
				Item
				@same[class_second]
				""");

		TreeElement[] rootChildren = context.model.getRoot().getChildren();
		assertEquals(
				List.of("@same[first]", "@same[second]", "@CLASS Item", "@CLASS Item"),
				presentations(rootChildren));
		assertEquals(
				List.of("@same[class_first]"),
				presentations(rootChildren[2].getChildren()));
		assertEquals(
				List.of("@same[class_second]"),
				presentations(rootChildren[3].getChildren()));
	}

	public void testMethodNavigationUsesExactLfOffset() {
		String source = """
				@first[]
				$result[first]

				@target[value]
				$result[$value]
				""";
		StructureContext context = openStructure(source);
		TreeElement target = findByPresentation(
				context.model.getRoot().getChildren(),
				"@target[value]");

		assertNotNull(target);
		navigate(target);
		assertEquals(
				myFixture.getEditor().getDocument().getText().indexOf("@target"),
				myFixture.getCaretOffset());
	}

	public void testMethodAndClassNavigationUseExactCrlfOffsets() {
		String source = "@main[]\r\n"
				+ "$result[main]\r\n"
				+ "\r\n"
				+ "@CLASS\r\n"
				+ "Item\r\n"
				+ "@target[value]\r\n"
				+ "$result[$value]\r\n";
		StructureContext context = openStructure(source);
		TreeElement[] rootChildren = context.model.getRoot().getChildren();

		navigate(rootChildren[1]);
		assertEquals(
				myFixture.getEditor().getDocument().getText().indexOf("@CLASS"),
				myFixture.getCaretOffset());

		TreeElement target = findByPresentation(rootChildren, "@target[value]");
		assertNotNull(target);
		navigate(target);
		assertEquals(
				myFixture.getEditor().getDocument().getText().indexOf("@target"),
				myFixture.getCaretOffset());
	}

	public void testCaretInsideMethodSelectsThatMethod() {
		StructureContext context = openStructure("""
				@first[]
				$result[first]

				@target[value]
				$result[$value]

				@last[]
				$result[last]
				""");
		Document document = myFixture.getEditor().getDocument();
		int bodyOffset = document.getText().indexOf("$result[$value]") + 3;
		myFixture.getEditor().getCaretModel().moveToOffset(bodyOffset);

		TreeElement target = findByPresentation(
				context.model.getRoot().getChildren(),
				"@target[value]");
		assertNotNull(target);
		assertEquals(
				((StructureViewTreeElement) target).getValue(),
				context.model.getCurrentEditorElement());
	}

	public void testCaretOnClassHeaderSelectsThatClass() {
		StructureContext context = openStructure("""
				@main[]
				$result[main]

				@CLASS
				Item
				@target[]
				$result[target]
				""");
		Document document = myFixture.getEditor().getDocument();
		int classNameOffset = document.getText().indexOf("Item") + 1;
		myFixture.getEditor().getCaretModel().moveToOffset(classNameOffset);

		TreeElement target = findByPresentation(
				context.model.getRoot().getChildren(),
				"@CLASS Item");
		assertNotNull(target);
		assertEquals(
				((StructureViewTreeElement) target).getValue(),
				context.model.getCurrentEditorElement());
	}

	public void testExistingRootReflectsUnsavedAddRenameAndDelete() {
		StructureContext context = openStructure("""
				@first[]
				$result[first]
				""");
		StructureViewTreeElement root = context.model.getRoot();
		assertEquals(List.of("@first[]"), presentations(root.getChildren()));

		replaceDocument("""
				@first[]
				$result[first]

				@second[value]
				$result[$value]
				""");
		assertEquals(
				List.of("@first[]", "@second[value]"),
				presentations(root.getChildren()));

		replaceDocument("""
				@first_renamed[]
				$result[first]

				@second[value]
				$result[$value]
				""");
		assertEquals(
				List.of("@first_renamed[]", "@second[value]"),
				presentations(root.getChildren()));

		replaceDocument("""
				@first_renamed[]
				$result[first]
				""");
		assertEquals(List.of("@first_renamed[]"), presentations(root.getChildren()));
	}

	public void testExistingRootReflectsUnsavedClassMethodChanges() {
		StructureContext context = openStructure("""
				@CLASS
				Item
				@first[]
				$result[first]
				""");
		StructureViewTreeElement root = context.model.getRoot();
		assertEquals(
				List.of("@first[]"),
				classMethodPresentations(root, "@CLASS Item"));

		replaceDocument("""
				@CLASS
				Item
				@first[]
				$result[first]

				@second[value]
				$result[$value]
				""");
		assertEquals(
				List.of("@first[]", "@second[value]"),
				classMethodPresentations(root, "@CLASS Item"));

		replaceDocument("""
				@CLASS
				Item
				@first_renamed[]
				$result[first]
				""");
		assertEquals(
				List.of("@first_renamed[]"),
				classMethodPresentations(root, "@CLASS Item"));
	}

	public void testIncompleteMethodDoesNotHideExistingStructure() {
		StructureContext context = openStructure("""
				@first[]
				$result[first]

				@second[value]
				$result[$value]
				""");
		StructureViewTreeElement root = context.model.getRoot();

		replaceDocument("""
				@first[]
				$result[first]

				@second[value]
				$result[$value]

				@unfinished[
				""");

		assertContainsElements(
				presentations(root.getChildren()),
				"@first[]",
				"@second[value]");
	}

	public void testStructureIsAvailableInDumbModeWithoutIndexes() {
		PsiFile file = createParser3File(
				"structure.p",
				"@main[]\n$result[value]\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
			StructureViewModel model = createModel(file);
			assertEquals(
					List.of("@main[]"),
					presentations(model.getRoot().getChildren()));
		});
	}

	private @NotNull StructureContext openStructure(@NotNull String source) {
		PsiFile file = createParser3File("structure.p", source);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		return new StructureContext(file, createModel(file));
	}

	private @NotNull StructureViewModel createModel(@NotNull PsiFile file) {
		StructureViewBuilder builder = LanguageStructureViewBuilder.getInstance()
				.getStructureViewBuilder(file);
		assertNotNull("Для Parser3 должен быть зарегистрирован Structure View", builder);
		assertTrue(builder instanceof TreeBasedStructureViewBuilder);
		StructureViewModel model = ((TreeBasedStructureViewBuilder) builder)
				.createStructureViewModel(myFixture.getEditor());
		Disposer.register(getTestRootDisposable(), model);
		return model;
	}

	private void replaceDocument(@NotNull String source) {
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.setText(source));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
	}

	private void navigate(@NotNull TreeElement element) {
		assertTrue(element instanceof StructureViewTreeElement);
		((StructureViewTreeElement) element).navigate(true);
		PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
	}

	private static TreeElement findByPresentation(
			TreeElement @NotNull [] elements,
			@NotNull String presentation
	) {
		for (TreeElement element : elements) {
			if (presentation.equals(element.getPresentation().getPresentableText())) {
				return element;
			}
			TreeElement nested = findByPresentation(
					element.getChildren(),
					presentation);
			if (nested != null) {
				return nested;
			}
		}
		return null;
	}

	private static @NotNull List<String> presentations(
			TreeElement @NotNull [] elements
	) {
		return Arrays.stream(elements)
				.map(element -> element.getPresentation().getPresentableText())
				.toList();
	}

	private static @NotNull List<String> classMethodPresentations(
			@NotNull StructureViewTreeElement root,
			@NotNull String classPresentation
	) {
		TreeElement classElement = findByPresentation(
				root.getChildren(),
				classPresentation);
		assertNotNull(classElement);
		return presentations(classElement.getChildren());
	}

	private static @NotNull List<String> flattenPresentations(
			TreeElement @NotNull [] elements
	) {
		List<String> result = new ArrayList<>();
		for (TreeElement element : elements) {
			result.add(element.getPresentation().getPresentableText());
			result.addAll(flattenPresentations(element.getChildren()));
		}
		return result;
	}

	private record StructureContext(
			@NotNull PsiFile file,
			@NotNull StructureViewModel model
	) {
	}
}
