package ru.artlebedev.parser3;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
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
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.usageView.UsageInfo;
import com.intellij.usages.UsageTarget;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3MethodCallIndex;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3MethodCallElement;
import ru.artlebedev.parser3.references.P3MethodUsageService;
import ru.artlebedev.parser3.references.P3VariableUsageTargetProvider;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет Find Usages методов через реальный action-path Alt+F7.
 */
public final class x39_MethodFindUsagesParityTest extends Parser3TestCase {

	public void testCallAndDeclarationExposeTheSameMainMethodUsages() throws Exception {
		String content =
				"@main[]\n"
						+ "^method[]\n"
						+ "\n"
						+ "@method[data]\n"
						+ "$data\n";
		VirtualFile file = createIndexedFile(
				"www/errors/method_find_usages.p",
				content
		);
		int callOffset = content.indexOf("^method[]") + 1;
		int declarationOffset = content.indexOf("@method[data]");

		assertMethodUsages(
				file,
				callOffset,
				declarationOffset,
				List.of(callOffset)
		);
		assertMethodUsages(
				file,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset)
		);
	}

	public void testRepeatedMethodUsageSearchReusesExactCachedResult() {
		String content =
				"@main[]\n"
						+ "^method[]\n"
						+ "\n"
						+ "@method[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/method_find_usages_cache.p",
				content
		);
		int declarationOffset = content.indexOf("@method[]");
		P3MethodUsageService usageService =
				P3MethodUsageService.getInstance(getProject());
		List<P3MethodDeclaration> declarations =
				usageService.resolveDeclarationsAt(
						myFixture.getFile(),
						declarationOffset + 1
				);
		assertEquals(1, declarations.size());

		List<P3MethodCallIndex.MethodCallResult> first =
				usageService.findCalls(declarations.get(0));
		List<P3MethodCallIndex.MethodCallResult> second =
				usageService.findCalls(declarations.get(0));

		assertSame(
				"Повторный поиск при неизменённых индексах должен брать готовый exact-result",
				first,
				second
		);
		assertEquals(1, first.size());
		assertEquals(file, first.get(0).file);

		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.insertString(
						document.getTextLength(),
						"\n# cache revision"
				)
		);
		List<P3MethodCallIndex.MethodCallResult> afterUnsavedChange =
				usageService.findCalls(declarations.get(0));
		assertNotSame(
				"Unsaved Parser3-document должен инвалидировать exact-result",
				second,
				afterUnsavedChange
		);
		assertEquals(1, afterUnsavedChange.size());

		createParser3FileInDir(
				"www/errors/method_find_usages_cache_caller.p",
				"@main[]\n^method[]\n"
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject())
				.waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		List<P3MethodCallIndex.MethodCallResult> afterIndexChange =
				usageService.findCalls(declarations.get(0));
		assertNotSame(
				"Изменение индекса вызовов должно инвалидировать exact-result",
				afterUnsavedChange,
				afterIndexChange
		);
		assertEquals(2, afterIndexChange.size());
	}

	public void testMainAndClassMethodsWithTheSameNameKeepSeparateUsages()
			throws Exception {
		String content =
				"@main[]\n"
						+ "^method[]\n"
						+ "\n"
						+ "@method[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Sample\n"
						+ "\n"
						+ "@method[]\n"
						+ "^method[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/method_find_usages_identity.p",
				content
		);
		int mainCallOffset = content.indexOf("^method[]") + 1;
		int mainDeclarationOffset = content.indexOf("@method[]");
		int classDeclarationOffset = content.lastIndexOf("@method[]");
		int classCallOffset = content.lastIndexOf("^method[]") + 1;

		assertMethodUsages(
				file,
				mainDeclarationOffset + 1,
				mainDeclarationOffset,
				List.of(mainCallOffset)
		);
		assertMethodUsages(
				file,
				classDeclarationOffset + 1,
				classDeclarationOffset,
				List.of(classCallOffset)
		);
	}

	public void testUnsavedDocumentKeepsCurrentMethodUsageOffsets()
			throws Exception {
		String content =
				"@main[]\n"
						+ "^method[]\n"
						+ "\n"
						+ "@method[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/unsaved_method_find_usages.p",
				content
		);
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.insertString(
						content.indexOf("^method[]"),
						"# test\n"
				)
		);
		PsiDocumentManager.getInstance(getProject())
				.commitDocument(document);

		String currentText = document.getText();
		int callOffset = currentText.indexOf("^method[]") + 1;
		int declarationOffset = currentText.indexOf("@method[]");
		assertMethodUsages(
				file,
				callOffset,
				declarationOffset,
				List.of(callOffset)
		);
		assertMethodUsages(
				file,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset)
		);
	}

	public void testUseVisibilityIsCheckedAtEachCallOffset()
			throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.USE_ONLY
		);
		String declarationContent =
				"@shared[]\n"
						+ "$result[ok]\n";
		VirtualFile declarationFile = createParser3FileInDir(
				"www/lib/shared.p",
				declarationContent
		);
		String callerContent =
				"@main[]\n"
						+ "^shared[]\n"
						+ "^use[/lib/shared.p]\n"
						+ "^shared[]\n";
		VirtualFile callerFile = createParser3FileInDir(
				"www/caller.p",
				callerContent
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject())
				.waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(declarationFile);

		int declarationOffset =
				declarationContent.indexOf("@shared[]");
		int visibleCallOffset =
				callerContent.lastIndexOf("^shared[]") + 1;
		assertMethodUsages(
				callerFile,
				declarationOffset + 1,
				declarationOffset,
				List.of(visibleCallOffset)
		);
	}

	public void testReverseNavigationKeepsInvisibleSameNameCallExcluded()
			throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(
				Parser3ProjectSettings.MethodCompletionMode.USE_ONLY
		);
		String declarationContent =
				"@shared[]\n"
						+ "$result[ok]\n";
		VirtualFile declarationFile = createParser3FileInDir(
				"www/lib/shared.p",
				declarationContent
		);
		VirtualFile visibleFile = createParser3FileInDir(
				"www/visible.p",
				"@main[]\n"
						+ "^use[/lib/shared.p]\n"
						+ "^shared[]\n"
		);
		VirtualFile invisibleFile = createParser3FileInDir(
				"www/invisible.p",
				"@main[]\n"
						+ "^shared[]\n"
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject())
				.waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(declarationFile);

		int declarationOffset =
				declarationContent.indexOf("@shared[]") + 1;
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				declarationOffset
		);
		assertNotNull(targets);
		List<VirtualFile> targetFiles = new ArrayList<>();
		for (PsiElement target : targets) {
			if (target.getContainingFile() != null
					&& target.getContainingFile().getVirtualFile() != null) {
				targetFiles.add(
						target.getContainingFile().getVirtualFile()
				);
			}
		}
		assertEquals(List.of(visibleFile), targetFiles);
		assertFalse(targetFiles.contains(invisibleFile));
	}

	public void testObjectMethodCallExposesResolvedClassMethodUsages()
			throws Exception {
		String content =
				"@main[]\n"
						+ "$service[^Service::create[]]\n"
						+ "^service.run[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Service\n"
						+ "\n"
						+ "@create[]\n"
						+ "$result[^Service::new[]]\n"
						+ "\n"
						+ "@run[]\n"
						+ "$result[ok]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/object_method_find_usages.p",
				content
		);
		PsiElement methodCall = myFixture.getFile().findElementAt(
				content.indexOf("^service.run[]") + 1
		);
		while (methodCall != null
				&& !(methodCall instanceof P3MethodCallElement)) {
			methodCall = methodCall.getParent();
		}
		assertNotNull("PSI object-вызова должен существовать", methodCall);
		assertNull(
				"Object-вызов должен оставлять receiver-навигацию общему Goto handler-у",
				methodCall.getReference()
		);
		int callOffset = content.indexOf("^service.run[]")
				+ "^service.".length();
		int declarationOffset = content.indexOf("@run[]");

		assertMethodUsages(
				file,
				callOffset,
				declarationOffset,
				List.of(callOffset)
		);
		assertMethodUsages(
				file,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset)
		);
	}

	public void testNestedObjectReceiversAndReservedNamesKeepExactUsages()
			throws Exception {
		String content =
				"@main[]\n"
						+ "$site[^Site::create[]]\n"
						+ "^site.oSql.table[]\n"
						+ "^MAIN:site.oSql.table[]\n"
						+ "^site.oSql.process[]\n"
						+ "^SqlService:process[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Site\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.oSql[^SqlService::create[]]\n"
						+ "$result[$self]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "SqlService\n"
						+ "\n"
						+ "@create[]\n"
						+ "$result[$self]\n"
						+ "\n"
						+ "@table[]\n"
						+ "$result[ok]\n"
						+ "\n"
						+ "@process[]\n"
						+ "$result[ok]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Page\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.site[$MAIN:site]\n"
						+ "$result[$self]\n"
						+ "\n"
						+ "@run[]\n"
						+ "^self.site.oSql.table[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/nested_method_find_usages.p",
				content
		);

		int tableDeclaration = content.indexOf("@table[]");
		List<Integer> tableCalls = List.of(
				content.indexOf("^site.oSql.table[]")
						+ "^site.oSql.".length(),
				content.indexOf("^MAIN:site.oSql.table[]")
						+ "^MAIN:site.oSql.".length(),
				content.indexOf("^self.site.oSql.table[]")
						+ "^self.site.oSql.".length()
		);
		for (int callOffset : tableCalls) {
			assertMethodUsages(
					file,
					callOffset,
					tableDeclaration,
					tableCalls
			);
		}
		assertMethodUsages(
				file,
				tableDeclaration + 1,
				tableDeclaration,
				tableCalls
		);

		int processDeclaration = content.indexOf("@process[]");
		List<Integer> processCalls = List.of(
				content.indexOf("^site.oSql.process[]")
						+ "^site.oSql.".length(),
				content.indexOf("^SqlService:process[]")
						+ "^SqlService:".length()
		);
		for (int callOffset : processCalls) {
			assertMethodUsages(
					file,
					callOffset,
					processDeclaration,
					processCalls
			);
		}
	}

	public void testHyphenObjectReceiverKeepsExactUsages()
			throws Exception {
		String content =
				"@main[]\n"
						+ "$services[\n"
						+ "\t$.sql-client[^SqlService::create[]]\n"
						+ "]\n"
						+ "^services.sql-client.run[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "SqlService\n"
						+ "\n"
						+ "@create[]\n"
						+ "$result[$self]\n"
						+ "\n"
						+ "@run[]\n"
						+ "$result[ok]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/complex_receiver_method_find_usages.p",
				content
		);
		int declarationOffset = content.indexOf("@run[]");
		int callOffset = content.indexOf("^services.sql-client.run[]")
				+ "^services.sql-client.".length();
		List<String> indexedReceivers = new ArrayList<>();
		for (P3MethodCallIndex.MethodCallResult call :
			P3MethodCallIndex.getInstance(getProject()).findByName("run")) {
			if (file.equals(call.file) && call.callInfo.receiverVarKey != null) {
				indexedReceivers.add(call.callInfo.receiverVarKey);
			}
		}
		assertEquals(
				List.of("services.sql-client"),
				indexedReceivers
		);
		assertMethodUsages(
				file,
				callOffset,
				declarationOffset,
				List.of(callOffset)
		);
		assertMethodUsages(
				file,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset)
		);
	}

	public void testEscapedAndCommentedCallsAreNotMethodUsages()
			throws Exception {
		String content =
				"@main[]\n"
						+ "^method[]\n"
						+ "^^method[]\n"
						+ "^^^method[]\n"
						+ "#^method[]\n"
						+ "^rem{^method[]}\n"
						+ "\n"
						+ "@method[]\n"
						+ "$result[ok]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/method_find_usages_non_code.p",
				content
		);
		int callOffset = content.indexOf("^method[]") + 1;
		int callAfterLiteralCaretOffset =
				content.indexOf("^^^method[]") + 3;
		int declarationOffset = content.indexOf("@method[]");

		assertMethodUsages(
				file,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset, callAfterLiteralCaretOffset)
		);
	}

	public void testMainFallbackInheritanceAndOverrideKeepExactIdentity()
			throws Exception {
		String content =
				"@main[]\n"
						+ "^mainOnly[]\n"
						+ "^Child:method[]\n"
						+ "^OverrideChild:method[]\n"
						+ "\n"
						+ "@mainOnly[]\n"
						+ "$result[main]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Runner\n"
						+ "\n"
						+ "@run[]\n"
						+ "^mainOnly[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Base\n"
						+ "\n"
						+ "@method[]\n"
						+ "$result[base]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Child\n"
						+ "\n"
						+ "@BASE\n"
						+ "Base\n"
						+ "\n"
						+ "@CLASS\n"
						+ "OverrideChild\n"
						+ "\n"
						+ "@BASE\n"
						+ "Base\n"
						+ "\n"
						+ "@method[]\n"
						+ "$result[override]\n"
						+ "\n"
						+ "@run[]\n"
						+ "^method[]\n"
						+ "^BASE:method[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/method_identity_find_usages.p",
				content
		);

		int mainDeclaration = content.indexOf("@mainOnly[]");
		List<Integer> mainCalls = List.of(
				content.indexOf("^mainOnly[]") + 1,
				content.lastIndexOf("^mainOnly[]") + 1
		);
		assertMethodUsages(
				file,
				mainDeclaration + 1,
				mainDeclaration,
				mainCalls
		);

		int baseDeclaration = content.indexOf("@method[]");
		List<Integer> baseCalls = List.of(
				content.indexOf("^Child:method[]")
						+ "^Child:".length(),
				content.indexOf("^BASE:method[]")
						+ "^BASE:".length()
		);
		assertMethodUsages(
				file,
				baseDeclaration + 1,
				baseDeclaration,
				baseCalls
		);

		int overrideDeclaration = content.lastIndexOf("@method[]");
		List<Integer> overrideCalls = List.of(
				content.indexOf("^OverrideChild:method[]")
						+ "^OverrideChild:".length(),
				content.indexOf("^method[]",
						content.indexOf("@run[]",
								overrideDeclaration)) + 1
		);
		assertMethodUsages(
				file,
				overrideDeclaration + 1,
				overrideDeclaration,
				overrideCalls
		);
	}

	public void testInheritedStaticCallAcrossFilesKeepsBaseIdentity()
			throws Exception {
		setDocumentRoot("www");
		String baseContent =
				"@CLASS\n"
						+ "Base\n"
						+ "\n"
						+ "@method[]\n"
						+ "$result[base]\n";
		VirtualFile baseFile = createParser3FileInDir(
				"www/classes/Base.p",
				baseContent
		);
		createParser3FileInDir(
				"www/classes/Child.p",
				"@CLASS\n"
						+ "Child\n"
						+ "\n"
						+ "@USE\n"
						+ "Base.p\n"
						+ "\n"
						+ "@BASE\n"
						+ "Base\n"
		);
		String callerContent =
				"@main[]\n"
						+ "^use[/classes/Base.p]\n"
						+ "^use[/classes/Child.p]\n"
						+ "^Child:method[]\n";
		VirtualFile callerFile = createParser3FileInDir(
				"www/caller.p",
				callerContent
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject())
				.waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(baseFile);

		int declarationOffset = baseContent.indexOf("@method[]");
		int callOffset = callerContent.indexOf("^Child:method[]")
				+ "^Child:".length();
		assertMethodUsages(
				callerFile,
				declarationOffset + 1,
				declarationOffset,
				List.of(callOffset)
		);
	}

	public void testPrefixedInheritedAndGetterCallsKeepFindUsagesParity()
			throws Exception {
		String content =
				"@main[]\n"
						+ "^plain[]\n"
						+ "^MAIN:plain[]\n"
						+ "$service[^Service::create[]]\n"
						+ "^service.run[]\n"
						+ "^Service:run[]\n"
						+ "\n"
						+ "@plain[]\n"
						+ "$result[ok]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Service\n"
						+ "\n"
						+ "@create[]\n"
						+ "$result[^Service::new[]]\n"
						+ "\n"
						+ "@run[]\n"
						+ "^self.run[]\n"
						+ "\n"
						+ "@GET_name[]\n"
						+ "$result[test]\n"
						+ "\n"
						+ "@show[]\n"
						+ "^self.name[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Child\n"
						+ "\n"
						+ "@BASE\n"
						+ "Service\n"
						+ "\n"
						+ "@show[]\n"
						+ "^BASE:run[]\n";
		VirtualFile file = createIndexedFile(
				"www/errors/prefixed_method_find_usages.p",
				content
		);

		int plainDeclaration = content.indexOf("@plain[]");
		List<Integer> plainCalls = List.of(
				content.indexOf("^plain[]") + 1,
				content.indexOf("^MAIN:plain[]") + "^MAIN:".length()
		);
		for (int callOffset : plainCalls) {
			assertMethodUsages(
					file,
					callOffset,
					plainDeclaration,
					plainCalls
			);
		}

		int createCall = content.indexOf("^Service::create[]")
				+ "^Service::".length();
		int createDeclaration = content.indexOf("@create[]");
		assertMethodUsages(
				file,
				createCall,
				createDeclaration,
				List.of(createCall)
		);
		myFixture.getEditor().getCaretModel().moveToOffset(
				content.indexOf("^Service::create[]") + 1
		);
		UsageTarget[] classPrefixTargets =
				new P3VariableUsageTargetProvider().getTargets(
						myFixture.getEditor(),
						myFixture.getFile()
				);
		assertNull(
				"Имя класса в constructor-вызове не должно становиться method-target",
				classPrefixTargets
		);

		int runDeclaration = content.indexOf("@run[]");
		List<Integer> runCalls = List.of(
				content.indexOf("^service.run[]") + "^service.".length(),
				content.indexOf("^Service:run[]") + "^Service:".length(),
				content.indexOf("^self.run[]") + "^self.".length(),
				content.indexOf("^BASE:run[]") + "^BASE:".length()
		);
		for (int callOffset : runCalls) {
			assertMethodUsages(
					file,
					callOffset,
					runDeclaration,
					runCalls
			);
		}
		assertMethodUsages(
				file,
				runDeclaration + 1,
				runDeclaration,
				runCalls
		);

		int getterCall = content.indexOf("^self.name[]")
				+ "^self.".length();
		int getterDeclaration = content.indexOf("@GET_name[]");
		assertMethodUsages(
				file,
				getterCall,
				getterDeclaration,
				List.of(getterCall)
		);
		assertMethodUsages(
				file,
				getterDeclaration + 1,
				getterDeclaration,
				List.of(getterCall)
		);
	}

	private @NotNull VirtualFile createIndexedFile(
			@NotNull String path,
			@NotNull String content
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject())
				.waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		return file;
	}

	private void assertMethodUsages(
			@NotNull VirtualFile file,
			int caretOffset,
			int expectedDeclarationOffset,
			@NotNull List<Integer> expectedUsageOffsets
	) throws Exception {
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
		DataContext dataContext = DataManager.getInstance().getDataContext(
				myFixture.getEditor().getContentComponent()
		);
		PsiElement target = findFirstPsiTarget(ResolverKt.allTargets(dataContext));
		assertNotNull(
				"FindUsagesAction должен получить method-target для offset="
						+ caretOffset,
				target
		);
		assertEquals(expectedDeclarationOffset, target.getTextOffset());

		FindUsagesHandler handler =
				new FindUsagesManager(getProject()).getFindUsagesHandler(
						target,
						false
				);
		assertNotNull(
				"Зарегистрированный FindUsagesHandler метода должен быть создан",
				handler
		);

		List<UsageInfo> usages = Collections.synchronizedList(new ArrayList<>());
		Future<Boolean> search = ApplicationManager.getApplication()
				.executeOnPooledThread(() -> handler.processElementUsages(
						target,
						usages::add,
						new FindUsagesOptions(
								GlobalSearchScope.projectScope(getProject())
						)
				));
		assertTrue(
				"Find Usages метода должен работать в фоновом search-потоке",
				search.get(30, TimeUnit.SECONDS)
		);
		List<Integer> actualOffsets = usageOffsets(usages, file);
		assertEquals(expectedUsageOffsets, actualOffsets);
		assertFalse(
				"Само объявление метода не должно входить в usages",
				actualOffsets.contains(expectedDeclarationOffset)
		);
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
