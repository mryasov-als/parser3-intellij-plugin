package ru.artlebedev.parser3;

import com.intellij.find.actions.ResolverKt;
import com.intellij.find.actions.TargetVariant;
import com.intellij.find.actions.UsageVariantHandler;
import com.intellij.find.findUsages.FindUsagesHandler;
import com.intellij.find.findUsages.FindUsagesManager;
import com.intellij.find.findUsages.FindUsagesOptions;
import com.intellij.find.usages.api.SearchTarget;
import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.usageView.UsageInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.psi.P3PsiExtractor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет Alt+F7 в сохранённом CRLF-файле через реальный action target.
 */
public final class x36_CrlfVariableFindUsagesParityTest extends Parser3TestCase {
	private static final String CONTENT =
			"@main[]\n"
					+ "$var[\n"
					+ "\t$.xxx[asdf]\n"
					+ "]\n"
					+ "----------\n"
					+ "$var.xxx\n"
					+ "\n"
					+ "\n"
					+ "$data[^hash::create[]]\n"
					+ "\n"
					+ "^list.foreach[;data]{\n"
					+ "\t$data\n"
					+ "}\n"
					+ "$data\n"
					+ "^method[]\n"
					+ "\n"
					+ "@method[data]\n"
					+ "$data\n";

	public void testSavedCrlfAltF7FindsRootVariableUsage() throws Exception {
		VirtualFile file = configureSavedCrlfFile();
		Document document = myFixture.getEditor().getDocument();

		int assignmentOffset = document.getText().indexOf("$var[") + 1;
		int usageOffset = document.getText().indexOf("$var.xxx") + 1;
		assertTrue("Fixture должен содержать присваивание $var", assignmentOffset > 0);
		assertTrue("Fixture должен содержать чтение $var.xxx", usageOffset > 0);

		myFixture.getEditor().getCaretModel().moveToOffset(assignmentOffset);
		DataContext dataContext = DataManager.getInstance().getDataContext(
				myFixture.getEditor().getContentComponent()
		);
		PsiElement target = findVariableTarget(
				ResolverKt.allTargets(dataContext),
				"var"
		);
		assertNotNull("FindUsagesAction должен получить target для $var", target);

		List<UsageInfo> usages = findUsagesInBackground(target);

		assertEquals(
				List.of(usageOffset),
				usageOffsets(usages, file)
		);
		assertFalse("Само присваивание не должно входить в usages",
				usageOffsets(usages, file).contains(assignmentOffset));
	}

	public void testSavedCrlfAltF7FindsDeclarationUsages() throws Exception {
		VirtualFile file = configureSavedCrlfFile();
		String text = myFixture.getEditor().getDocument().getText();

		int hashKeyOffset = text.indexOf("$.xxx") + "$.".length();
		int hashKeyUsageOffset = text.indexOf("$var.xxx") + "$var.".length();
		assertDeclarationUsages(
				file,
				hashKeyOffset,
				List.of(hashKeyUsageOffset)
		);

		int iteratorParameterOffset =
				text.indexOf("^list.foreach[;data]") + "^list.foreach[;".length();
		int iteratorBodyUsageOffset =
				text.indexOf("$data", iteratorParameterOffset) + 1;
		int iteratorTrailingUsageOffset =
				text.indexOf("$data", iteratorBodyUsageOffset + 1) + 1;
		assertDeclarationUsages(
				file,
				iteratorParameterOffset,
				List.of(iteratorBodyUsageOffset, iteratorTrailingUsageOffset)
		);

		int methodParameterOffset =
				text.indexOf("@method[data]") + "@method[".length();
		int methodUsageOffset = text.indexOf("$data", methodParameterOffset) + 1;
		assertDeclarationUsages(
				file,
				methodParameterOffset,
				List.of(methodUsageOffset)
		);
	}

	private @NotNull VirtualFile configureSavedCrlfFile() throws Exception {
		setDocumentRoot("www");
		VirtualFile file = createSavedCrlfFile();
		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		rewriteStoredContentWithCrlf(file, document);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		String storedText = new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
		assertTrue("Fixture на диске должен сохранять CRLF", storedText.contains("\r\n"));
		assertFalse("Document IntelliJ не должен содержать CR",
				document.getText().contains("\r"));
		return file;
	}

	private void assertDeclarationUsages(
			@NotNull VirtualFile file,
			int declarationOffset,
			@NotNull List<Integer> expectedOffsets
	) throws Exception {
		myFixture.getEditor().getCaretModel().moveToOffset(declarationOffset);
		DataContext dataContext = DataManager.getInstance().getDataContext(
				myFixture.getEditor().getContentComponent()
		);
		PsiElement target = findFirstPsiTarget(ResolverKt.allTargets(dataContext));
		assertNotNull(
				"FindUsagesAction должен получить declaration-target для offset="
						+ declarationOffset,
				target
		);

		List<UsageInfo> usages = findUsagesInBackground(target);
		List<Integer> actualOffsets = usageOffsets(usages, file);
		assertEquals(expectedOffsets, actualOffsets);
		assertFalse("Само объявление не должно входить в usages",
				actualOffsets.contains(declarationOffset));
	}

	private @NotNull List<UsageInfo> findUsagesInBackground(
			@NotNull PsiElement target
	) throws Exception {
		FindUsagesHandler handler =
				new FindUsagesManager(getProject()).getFindUsagesHandler(
						target,
						false
				);
		assertNotNull("Зарегистрированный FindUsagesHandler должен быть создан", handler);

		List<UsageInfo> usages = Collections.synchronizedList(new ArrayList<>());
		Future<Boolean> search = ApplicationManager.getApplication()
				.executeOnPooledThread(() -> handler.processElementUsages(
						target,
						usages::add,
						new FindUsagesOptions(
								GlobalSearchScope.projectScope(getProject())
						)
				));
		assertTrue("Find Usages должен работать из фонового search-потока",
				search.get(30, TimeUnit.SECONDS));
		return usages;
	}

	private @NotNull VirtualFile createSavedCrlfFile() throws IOException {
		VirtualFile directory = createDirectory("www");
		byte[] bytes = CONTENT.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
		VirtualFile[] created = new VirtualFile[1];
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				created[0] = directory.createChildData(
						this,
						"crlf_variable_find_usages.p"
				);
				created[0].setBinaryContent(bytes);
				created[0].setDetectedLineSeparator("\r\n");
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		return created[0];
	}

	private void rewriteStoredContentWithCrlf(
			@NotNull VirtualFile file,
			@NotNull Document document
	) {
		byte[] bytes = document.getText()
				.replace("\n", "\r\n")
				.getBytes(StandardCharsets.UTF_8);
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				file.setBinaryContent(bytes);
				file.setDetectedLineSeparator("\r\n");
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		});
		FileDocumentManager.getInstance().reloadFiles(file);
	}

	private static @Nullable PsiElement findVariableTarget(
			@NotNull List<TargetVariant> variants,
			@NotNull String varKey
	) {
		for (TargetVariant variant : variants) {
			PsiElement[] resolved = new PsiElement[1];
			resolveTargetVariant(variant, resolved);
			P3PsiExtractor.VariableRootInfo root = resolved[0] != null
					? P3PsiExtractor.parseVariableRoot(resolved[0])
					: null;
			if (root != null && varKey.equals(root.getVarKey())) {
				return resolved[0];
			}
		}
		return null;
	}

	private static @Nullable PsiElement findFirstPsiTarget(
			@NotNull List<TargetVariant> variants
	) {
		for (TargetVariant variant : variants) {
			PsiElement[] resolved = new PsiElement[1];
			resolveTargetVariant(variant, resolved);
			if (resolved[0] != null) {
				return resolved[0];
			}
		}
		return null;
	}

	private static void resolveTargetVariant(
			@NotNull TargetVariant variant,
			PsiElement @NotNull [] resolved
	) {
		variant.handle(new UsageVariantHandler() {
			@Override
			public void handleTarget(@NotNull SearchTarget target) {
			}

			@Override
			public void handlePsi(@NotNull PsiElement element) {
				resolved[0] = element;
			}
		});
	}

	private static @NotNull List<Integer> usageOffsets(
			@NotNull List<UsageInfo> usages,
			@NotNull VirtualFile file
	) {
		List<Integer> result = new ArrayList<>();
		for (UsageInfo usage : usages) {
			if (file.equals(usage.getVirtualFile())) {
				result.add(usage.getNavigationOffset());
			}
		}
		Collections.sort(result);
		return result;
	}
}
