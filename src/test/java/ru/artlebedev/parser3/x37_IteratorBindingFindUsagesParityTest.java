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
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.references.P3VariableUsageService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет identity iterator-binding при унаследованном @OPTIONS locals.
 */
public final class x37_IteratorBindingFindUsagesParityTest extends Parser3TestCase {
	private static final String CONTENT =
			"@main[]\n"
					+ "$data[^hash::create[]]\n"
					+ "\n"
					+ "^list.foreach[;data]{\n"
					+ "\t$data\n"
					+ "}\n"
					+ "$data\n";

	public void testInheritedLocalsKeepsIteratorBindingSeparateFromPreviousValue()
			throws Exception {
		VirtualFile file = configureSavedCrlfFile();
		String text = myFixture.getEditor().getDocument().getText();

		int previousAssignmentOffset = text.indexOf("$data[") + 1;
		int iteratorParameterOffset =
				text.indexOf("^list.foreach[;data]") + "^list.foreach[;".length();
		int bodyUsageOffset = text.indexOf("$data", iteratorParameterOffset) + 1;
		int trailingUsageOffset = text.indexOf("$data", bodyUsageOffset + 1) + 1;

		P3VariableUsageService usageService =
				P3VariableUsageService.getInstance(getProject());
		P3VariableSymbol previousSymbol = usageService.resolveSymbol(
				file,
				"data",
				previousAssignmentOffset,
				P3LookupMode.WRITE
		);
		P3VariableSymbol bodySymbol = usageService.resolveSymbol(
				file,
				"data",
				bodyUsageOffset,
				P3LookupMode.READ
		);
		P3VariableSymbol trailingSymbol = usageService.resolveSymbol(
				file,
				"data",
				trailingUsageOffset,
				P3LookupMode.READ
		);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3VariableIndex.UsageDeclaration declaration =
				variableIndex.resolveUsageDeclarationAt(
						file,
						iteratorParameterOffset
				);
		assertNotNull(declaration);
		P3VariableSymbol declarationSymbol =
				variableIndex.resolveUsageDeclarationSymbol(file, declaration);
		P3VariableUsageService.DeclarationUsageResult declarationResult =
				usageService.findDeclarationUsages(
						file,
						iteratorParameterOffset,
						GlobalSearchScope.projectScope(getProject())
				);

		assertNotNull(previousSymbol);
		assertNotNull(bodySymbol);
		assertNotNull(trailingSymbol);
		assertNotNull(declarationSymbol);
		assertNotNull(declarationResult);
		assertFalse(
				"Предыдущее значение $data не должно иметь identity iterator-binding",
				previousSymbol.equals(bodySymbol)
		);
		assertFalse(
				"Предыдущее присваивание не должно входить в usages iterator-binding",
				variableUsageOffsets(declarationResult.usages(), file)
						.contains(previousAssignmentOffset)
		);
		assertEquals(declarationSymbol, bodySymbol);
		assertEquals(bodySymbol, trailingSymbol);
		assertEquals(
				List.of(bodyUsageOffset, trailingUsageOffset),
				variableUsageOffsets(declarationResult.usages(), file)
		);

		assertEquals(
				List.of(bodyUsageOffset, trailingUsageOffset),
				gotoOffsets(iteratorParameterOffset)
		);
		assertEquals(
				List.of(bodyUsageOffset, trailingUsageOffset),
				altF7Offsets(file, iteratorParameterOffset)
		);
	}

	private @NotNull VirtualFile configureSavedCrlfFile() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/errors/auto.p",
				"@OPTIONS\nlocals\n\n@auto[]\n"
		);
		VirtualFile file = createSavedCrlfFile();
		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		rewriteStoredContentWithCrlf(file, document);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		String storedText = new String(
				file.contentsToByteArray(),
				StandardCharsets.UTF_8
		);
		assertTrue("Fixture на диске должен сохранять CRLF",
				storedText.contains("\r\n"));
		assertFalse("Document IntelliJ не должен содержать CR",
				document.getText().contains("\r"));
		return file;
	}

	private @NotNull VirtualFile createSavedCrlfFile() throws IOException {
		VirtualFile directory = createDirectory("www/errors");
		byte[] bytes = CONTENT.replace("\n", "\r\n")
				.getBytes(StandardCharsets.UTF_8);
		VirtualFile[] created = new VirtualFile[1];
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				created[0] = directory.createChildData(this, "14.p");
				created[0].setBinaryContent(bytes);
				created[0].setDetectedLineSeparator("\r\n");
			} catch (IOException exception) {
				throw new RuntimeException(exception);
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
			} catch (IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		FileDocumentManager.getInstance().reloadFiles(file);
	}

	private @NotNull List<Integer> gotoOffsets(int clickOffset) {
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
						.findAllTargetElements(
								getProject(),
								myFixture.getEditor(),
								clickOffset
						);
		assertNotNull(targets);
		List<Integer> result = new ArrayList<>();
		for (PsiElement target : targets) {
			result.add(target.getTextOffset());
		}
		Collections.sort(result);
		return result;
	}

	private @NotNull List<Integer> altF7Offsets(
			@NotNull VirtualFile file,
			int declarationOffset
	) throws Exception {
		myFixture.getEditor().getCaretModel().moveToOffset(declarationOffset);
		DataContext dataContext = DataManager.getInstance().getDataContext(
				myFixture.getEditor().getContentComponent()
		);
		PsiElement target = findFirstPsiTarget(ResolverKt.allTargets(dataContext));
		assertNotNull(target);

		FindUsagesHandler handler =
				new FindUsagesManager(getProject()).getFindUsagesHandler(
						target,
						false
				);
		assertNotNull(handler);
		List<UsageInfo> usages = Collections.synchronizedList(new ArrayList<>());
		Future<Boolean> search = ApplicationManager.getApplication()
				.executeOnPooledThread(() -> handler.processElementUsages(
						target,
						usages::add,
						new FindUsagesOptions(
								GlobalSearchScope.projectScope(getProject())
						)
				));
		assertTrue(search.get(30, TimeUnit.SECONDS));
		return usageInfoOffsets(usages, file);
	}

	private static @Nullable PsiElement findFirstPsiTarget(
			@NotNull List<TargetVariant> variants
	) {
		for (TargetVariant variant : variants) {
			PsiElement[] resolved = new PsiElement[1];
			variant.handle(new UsageVariantHandler() {
				@Override
				public void handleTarget(@NotNull SearchTarget target) {
				}

				@Override
				public void handlePsi(@NotNull PsiElement element) {
					resolved[0] = element;
				}
			});
			if (resolved[0] != null) {
				return resolved[0];
			}
		}
		return null;
	}

	private static @NotNull List<Integer> variableUsageOffsets(
			@NotNull List<P3VariableUsageService.VariableUsage> usages,
			@NotNull VirtualFile file
	) {
		List<Integer> result = new ArrayList<>();
		for (P3VariableUsageService.VariableUsage usage : usages) {
			if (file.equals(usage.getFile())) {
				result.add(usage.getStartOffset());
			}
		}
		Collections.sort(result);
		return result;
	}

	private static @NotNull List<Integer> usageInfoOffsets(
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
