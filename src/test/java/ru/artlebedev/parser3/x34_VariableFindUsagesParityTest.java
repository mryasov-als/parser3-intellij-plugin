package ru.artlebedev.parser3;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.find.findUsages.FindUsagesHandler;
import com.intellij.find.findUsages.FindUsagesOptions;
import com.intellij.find.actions.ResolverKt;
import com.intellij.find.actions.TargetVariant;
import com.intellij.ide.DataManager;
import com.intellij.ide.util.DefaultPsiElementCellRenderer;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.usageView.UsageInfo;
import com.intellij.usages.PsiElementUsageTarget;
import com.intellij.usages.UsageTarget;
import com.intellij.usages.UsageTargetUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.references.P3VariableFindUsagesHandlerFactory;
import ru.artlebedev.parser3.references.P3VariableFindUsagesProvider;
import ru.artlebedev.parser3.references.P3VariableUsageService;
import ru.artlebedev.parser3.references.P3VariableUsageTargetProvider;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Проверяет semantic identity корневых переменных до подключения Find Usages.
 */
public final class x34_VariableFindUsagesParityTest extends Parser3TestCase {

	public void testMainPlainSelfAndExplicitMainHaveOneIdentity() {
		String content =
				"@main[]\n"
						+ "$items[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$plain[$items]\n"
						+ "$self_form[$self.items]\n"
						+ "$main_form[$MAIN:items]\n";
		VirtualFile file = createParser3FileInDir("www/main_identity.p", content);

		P3VariableSymbol plain = resolveSymbol(file, content.indexOf("$items]", content.indexOf("$plain")) + 1, "items");
		P3VariableSymbol self = resolveSymbol(file, content.indexOf("$self.items") + 1, "self.items");
		P3VariableSymbol main = resolveSymbol(file, content.indexOf("$MAIN:items") + 1, "MAIN:items");

		assertEquals(P3VariableSymbol.Kind.MAIN_GLOBAL, plain.getKind());
		assertEquals("items", plain.getCleanName());
		assertEquals(plain, self);
		assertEquals(plain, main);
	}

	public void testClassPropertyPlainAndSelfHaveOneIdentityWithoutLocals() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work]\n"
						+ "$copy_self[$self.work]\n";
		VirtualFile file = createParser3FileInDir("classes/catalog.p", content);

		P3VariableSymbol plain = resolveSymbol(file, content.indexOf("$work]", content.indexOf("$copy")) + 1, "work");
		P3VariableSymbol self = resolveSymbol(
				file,
				content.indexOf("$self.work", content.indexOf("$copy_self")) + 1,
				"self.work"
		);

		assertEquals(P3VariableSymbol.Kind.CLASS_PROPERTY, plain.getKind());
		assertEquals("Catalog", plain.getOwnerClass());
		assertEquals(plain, self);
	}

	public void testMethodLocalsAreSeparatedByMethodBoundary() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "\n"
						+ "@first[arg][local_item]\n"
						+ "$local_item[$arg]\n"
						+ "$first_copy[$local_item]\n"
						+ "$result[$first_copy]\n"
						+ "\n"
						+ "@second[arg][local_item]\n"
						+ "$local_item[$arg]\n"
						+ "$second_copy[$local_item]\n"
						+ "$result[$second_copy]\n";
		VirtualFile file = createParser3FileInDir("classes/local_boundaries.p", content);

		P3VariableSymbol firstLocal = resolveSymbol(
				file,
				content.indexOf("$local_item]", content.indexOf("$first_copy")) + 1,
				"local_item"
		);
		P3VariableSymbol secondLocal = resolveSymbol(
				file,
				content.indexOf("$local_item]", content.indexOf("$second_copy")) + 1,
				"local_item"
		);
		P3VariableSymbol firstArgument = resolveSymbol(
				file,
				content.indexOf("$arg]", content.indexOf("@first")) + 1,
				"arg"
		);
		P3VariableSymbol firstResult = resolveSymbol(
				file,
				content.indexOf("$result", content.indexOf("@first")) + 1,
				"result"
		);
		P3VariableSymbol secondResult = resolveSymbol(
				file,
				content.indexOf("$result", content.indexOf("@second")) + 1,
				"result"
		);

		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, firstLocal.getKind());
		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, firstArgument.getKind());
		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, firstResult.getKind());
		assertEquals("first", firstLocal.getOwnerMethod());
		assertEquals("second", secondLocal.getOwnerMethod());
		assertNotSame(firstLocal, secondLocal);
		assertFalse(firstLocal.equals(secondLocal));
		assertFalse(firstResult.equals(secondResult));
	}

	public void testLocalsOptionKeepsPlainVariableSeparateFromSelfProperty() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "locals\n"
						+ "\n"
						+ "@load[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$work[text]\n"
						+ "$plain_copy[$work]\n"
						+ "$property_copy[$self.work]\n";
		VirtualFile file = createParser3FileInDir("classes/options_locals.p", content);

		P3VariableSymbol plain = resolveSymbol(
				file,
				content.indexOf("$work]", content.indexOf("$plain_copy")) + 1,
				"work"
		);
		P3VariableSymbol self = resolveSymbol(
				file,
				content.indexOf("$self.work", content.indexOf("$property_copy")) + 1,
				"self.work"
		);

		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, plain.getKind());
		assertEquals(P3VariableSymbol.Kind.CLASS_PROPERTY, self.getKind());
		assertFalse(plain.equals(self));
	}

	public void testIteratorBindingIsLocalWithoutMethodLocals() {
		String content =
				"@main[]\n"
						+ "$items[^array::create[]]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$value[$item.id]\n"
						+ "}\n";
		VirtualFile file = createParser3FileInDir("www/iterator_identity.p", content);

		P3VariableSymbol item = resolveSymbol(file, content.indexOf("$item.id") + 1, "item");
		P3VariableSymbol items = resolveSymbol(file, content.indexOf("^items.foreach") + 1, "items");

		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, item.getKind());
		assertEquals("main", item.getOwnerMethod());
		assertEquals(P3VariableSymbol.Kind.MAIN_GLOBAL, items.getKind());
	}

	public void testAliasHasIndependentIdentity() {
		String content =
				"@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$alias[$source]\n"
						+ "$source_copy[$source]\n"
						+ "$alias_copy[$alias]\n";
		VirtualFile file = createParser3FileInDir("www/alias_identity.p", content);

		P3VariableSymbol source = resolveSymbol(
				file,
				content.indexOf("$source]", content.indexOf("$source_copy")) + 1,
				"source"
		);
		P3VariableSymbol alias = resolveSymbol(
				file,
				content.indexOf("$alias]", content.indexOf("$alias_copy")) + 1,
				"alias"
		);

		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, source.getKind());
		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, alias.getKind());
		assertFalse(source.equals(alias));
	}

	public void testUsageServiceKeepsSameNameLocalInsideOneMethod() {
		String content =
				"@first[][locals]\n"
						+ "$work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work.id]\n"
						+ "^work.foreach[;item]{$copy[$item]}\n"
						+ "$work.name[text]\n"
						+ "\n"
						+ "@second[][locals]\n"
						+ "$work[\n"
						+ "\t$.id[2]\n"
						+ "]\n"
						+ "$copy[$work.id]\n";
		VirtualFile file = createParser3FileInDir("www/local_usages.p", content);
		waitForIndexes();

		int targetOffset = content.indexOf("$work.id") + 1;
		P3VariableSymbol target = resolveSymbol(file, targetOffset, "work");
		List<P3VariableUsageService.VariableUsage> usages = findUsages(target);

		assertEquals(
				List.of(
						content.indexOf("$work[") + 1,
						targetOffset,
						content.indexOf("^work.foreach") + 1,
						content.indexOf("$work.name") + 1
				),
				usageOffsets(usages, file)
		);
	}

	public void testUsageServiceUnifiesPlainAndSelfClassPropertyRoots() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work.id]\n"
						+ "$self.work.name[text]\n"
						+ "^work.foreach[;item]{$copy[$item]}\n";
		VirtualFile file = createParser3FileInDir("classes/property_usages.p", content);
		waitForIndexes();

		int targetOffset = content.indexOf("$work.id") + 1;
		P3VariableSymbol target = resolveSymbol(file, targetOffset, "work");
		List<P3VariableUsageService.VariableUsage> usages = findUsages(target);

		assertEquals(
				List.of(
						content.indexOf("$self.work[") + 1,
						targetOffset,
						content.indexOf("$self.work.name") + 1,
						content.indexOf("^work.foreach") + 1
				),
				usageOffsets(usages, file)
		);
	}

	public void testUsageServiceRespectsUseOnlyAndAllMethodsModes() throws Exception {
		setDocumentRoot("www");
		String sourceContent =
				"@main[]\n"
						+ "$shared[\n"
						+ "\t$.id[1]\n"
						+ "]\n";
		String visibleContent =
				"@main[]\n"
						+ "^use[shared.p]\n"
						+ "$visible[$shared.id]\n";
		String futureContent =
				"@main[]\n"
						+ "$future[$shared.id]\n"
						+ "^use[shared.p]\n";
		String unrelatedContent =
				"@main[]\n"
						+ "$unrelated[$shared.id]\n";
		VirtualFile sourceFile = createParser3FileInDir("www/shared.p", sourceContent);
		VirtualFile visibleFile = createParser3FileInDir("www/visible.p", visibleContent);
		VirtualFile futureFile = createParser3FileInDir("www/future.p", futureContent);
		VirtualFile unrelatedFile = createParser3FileInDir("www/unrelated.p", unrelatedContent);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				sourceFile,
				sourceContent.indexOf("$shared") + 1,
				"shared"
		);

		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		Set<VirtualFile> useOnlyFiles = usageFiles(findUsages(target));
		assertEquals(Set.of(sourceFile, visibleFile), useOnlyFiles);

		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		Set<VirtualFile> allMethodsFiles = usageFiles(findUsages(target));
		assertEquals(
				Set.of(sourceFile, visibleFile, futureFile, unrelatedFile),
				allMethodsFiles
		);
	}

	public void testUsageServiceSeparatesPlainLocalFromSelfProperty() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "locals\n"
						+ "\n"
						+ "@load[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$work[text]\n"
						+ "$plain_copy[$work]\n"
						+ "$property_copy[$self.work]\n";
		VirtualFile file = createParser3FileInDir("classes/local_property_usages.p", content);
		waitForIndexes();

		P3VariableSymbol property = resolveSymbol(
				file,
				content.indexOf("$self.work", content.indexOf("$property_copy")) + 1,
				"self.work"
		);
		P3VariableSymbol local = resolveSymbol(
				file,
				content.indexOf("$work]", content.indexOf("$plain_copy")) + 1,
				"work"
		);

		assertEquals(
				List.of(
						content.indexOf("$self.work[") + 1,
						content.indexOf("$self.work", content.indexOf("$property_copy")) + 1
				),
				usageOffsets(findUsages(property), file)
		);
		assertEquals(
				List.of(
						content.indexOf("$work[text]") + 1,
						content.indexOf("$work]", content.indexOf("$plain_copy")) + 1
				),
				usageOffsets(findUsages(local), file)
		);
	}

	public void testUsageServiceKeepsAliasAndSourceUsagesSeparate() {
		String content =
				"@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$alias[$source]\n"
						+ "$source_copy[$source]\n"
						+ "$alias_copy[$alias]\n";
		VirtualFile file = createParser3FileInDir("www/alias_usages.p", content);
		waitForIndexes();

		P3VariableSymbol source = resolveSymbol(
				file,
				content.indexOf("$source]", content.indexOf("$source_copy")) + 1,
				"source"
		);
		P3VariableSymbol alias = resolveSymbol(
				file,
				content.indexOf("$alias]", content.indexOf("$alias_copy")) + 1,
				"alias"
		);

		assertEquals(
				List.of(
						content.indexOf("$source[") + 1,
						content.indexOf("$source]", content.indexOf("$alias")) + 1,
						content.indexOf("$source]", content.indexOf("$source_copy")) + 1
				),
				usageOffsets(findUsages(source), file)
		);
		assertEquals(
				List.of(
						content.indexOf("$alias[") + 1,
						content.indexOf("$alias]", content.indexOf("$alias_copy")) + 1
				),
				usageOffsets(findUsages(alias), file)
		);
	}

	public void testUsageServiceResolvesInheritedPropertyToBaseIdentity() {
		String baseContent =
				"@CLASS\n"
						+ "BaseCatalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work]\n";
		String childContent =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@BASE\n"
						+ "BaseCatalog\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work]\n"
						+ "\n"
						+ "@update[]\n"
						+ "$self.work.name[text]\n";
		VirtualFile baseFile = createParser3FileInDir("classes/base_catalog.p", baseContent);
		VirtualFile childFile = createParser3FileInDir("classes/catalog_child.p", childContent);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				baseFile,
				baseContent.indexOf("$self.work", baseContent.indexOf("@read")) + 1,
				"self.work"
		);

		assertEquals(
				Set.of(baseFile, childFile),
				usageFiles(findUsages(target))
		);
	}

	public void testUsageServiceResolvesTransitiveInheritedPropertyToBaseIdentity() {
		String baseContent =
				"@CLASS\n"
						+ "BaseCatalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n";
		String middleContent =
				"@CLASS\n"
						+ "MiddleCatalog\n"
						+ "@BASE\n"
						+ "BaseCatalog\n";
		String childContent =
				"@CLASS\n"
						+ "ChildCatalog\n"
						+ "@BASE\n"
						+ "MiddleCatalog\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work]\n";
		VirtualFile baseFile = createParser3FileInDir("classes/base_transitive.p", baseContent);
		createParser3FileInDir("classes/middle_transitive.p", middleContent);
		VirtualFile childFile = createParser3FileInDir("classes/child_transitive.p", childContent);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				baseFile,
				baseContent.indexOf("$self.work") + 1,
				"self.work"
		);

		assertEquals(
				Set.of(baseFile, childFile),
				usageFiles(findUsages(target))
		);
	}

	public void testUsageServiceKeepsSamePropertyAcrossPartialClassFiles() {
		String firstContent =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n";
		String secondContent =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work]\n";
		VirtualFile firstFile = createParser3FileInDir("classes/catalog_part_one.p", firstContent);
		VirtualFile secondFile = createParser3FileInDir("classes/catalog_part_two.p", secondContent);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				firstFile,
				firstContent.indexOf("$self.work") + 1,
				"self.work"
		);

		assertEquals(
				Set.of(firstFile, secondFile),
				usageFiles(findUsages(target))
		);
	}

	public void testHashKeyNavigationKeepsBaseFromEarlierPartialDeclaration() {
		String content =
				"@CLASS\n"
						+ "BaseCatalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Catalog\n"
						+ "@BASE\n"
						+ "BaseCatalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@first[]\n"
						+ "\n"
						+ "@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_partial_base_in_earlier_part.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset = content.indexOf("$.x") + "$.".length();
		int readOffset =
				content.indexOf("$self.work.x") + "$self.work.".length();

		assertGotoDeclarationOffsets(readOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(definitionOffset, List.of(readOffset));
	}

	public void testHashKeyNavigationIgnoresInvisibleDuplicateBaseClass()
			throws Exception {
		setDocumentRoot("www");
		String baseContent =
				"@CLASS\n"
						+ "BaseStore\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[value]\n"
						+ "]\n";
		String visibleMiddleContent =
				"@CLASS\n"
						+ "MiddleStore\n"
						+ "@BASE\n"
						+ "BaseStore\n";
		String childContent =
				"@CLASS\n"
						+ "StorePage\n"
						+ "@BASE\n"
						+ "MiddleStore\n"
						+ "\n"
						+ "@read[]\n"
						+ "$result[$self.work.id]\n";
		String invisibleMiddleContent =
				"@CLASS\n"
						+ "MiddleStore\n"
						+ "@BASE\n"
						+ "OtherStore\n";
		VirtualFile baseFile = createParser3FileInDir(
				"www/classes/base_store.p",
				baseContent
		);
		createParser3FileInDir(
				"www/zzz/visible_middle_store.p",
				visibleMiddleContent
		);
		VirtualFile childFile = createParser3FileInDir(
				"www/classes/store_page.p",
				childContent
		);
		createParser3FileInDir(
				"www/auto.p",
				"@USE\n"
						+ "/classes/base_store.p\n"
						+ "/zzz/visible_middle_store.p\n"
						+ "/classes/store_page.p\n"
		);
		setMainAuto("www/auto.p");
		createParser3FileInDir(
				"www/aaa/invisible_middle_store.p",
				invisibleMiddleContent
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(baseFile);

		int definitionOffset =
				baseContent.indexOf("$.id") + "$.".length();
		int readOffset =
				childContent.indexOf("$self.work.id") + "$self.work.".length();

		assertGotoDeclarationTargets(
				definitionOffset,
				List.of(new ExpectedTarget(childFile, readOffset))
		);
	}

	public void testOperationMetadataCarriesBaseAndPartialFacts() {
		String content =
				"@CLASS\n"
						+ "CatalogPart\n"
						+ "@BASE\n"
						+ "BaseCatalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[value]\n";
		List<P3OperationFileIndex.OperationInfo> operations =
				P3OperationFileIndex.buildOperationDataFromText(content).get("self.work");
		assertNotNull(operations);
		P3OperationFileIndex.OperationInfo operation = operations.get(0);

		assertEquals("CatalogPart", operation.ownerClass);
		assertEquals("BaseCatalog", operation.ownerBaseClass);
		assertTrue(operation.ownerClassPartial);
	}

	public void testUsageServiceCachesAndInvalidatesUnsavedOverlay() {
		String content =
				"@main[][locals]\n"
						+ "$work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work.id]\n";
		VirtualFile file = createParser3FileInDir("www/unsaved_usages.p", content);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				file,
				content.indexOf("$work.id") + 1,
				"work"
		);
		GlobalSearchScope searchScope = GlobalSearchScope.projectScope(getProject());
		P3VariableUsageService service = P3VariableUsageService.getInstance(getProject());
		List<P3VariableUsageService.VariableUsage> first =
				service.findUsages(target, searchScope);
		List<P3VariableUsageService.VariableUsage> cached =
				service.findUsages(target, searchScope);
		assertSame("Повторный поиск без изменений должен вернуть кешированный снимок", first, cached);

		myFixture.configureFromExistingVirtualFile(file);
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(
				getProject(),
				() -> document.insertString(document.getTextLength(), "$next[$work.name]\n")
		);
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		assertTrue(
				"Изменённый документ должен оставаться несохранённым для overlay",
				FileDocumentManager.getInstance().isDocumentUnsaved(document)
		);

		List<P3VariableUsageService.VariableUsage> updated =
				service.findUsages(target, searchScope);
		assertNotSame("Изменение документа должно инвалидировать usage cache", first, updated);
		assertEquals(
				List.of(
						document.getText().indexOf("$work[") + 1,
						document.getText().indexOf("$work.id") + 1,
						document.getText().lastIndexOf("$work.name") + 1
				),
				usageOffsets(updated, file)
		);
	}

	public void testUsageServiceInvalidatesCacheAfterProjectPathChanges() {
		String content =
				"@main[]\n"
						+ "$work[value]\n"
						+ "$result[$work]\n";
		VirtualFile file = createParser3FileInDir(
				"www/usage_cache_settings.p",
				content
		);
		waitForIndexes();

		P3VariableSymbol target = resolveSymbol(
				file,
				content.indexOf("$work]", content.indexOf("$result")) + 1,
				"work"
		);
		P3VariableUsageService service =
				P3VariableUsageService.getInstance(getProject());
		GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());
		List<P3VariableUsageService.VariableUsage> initial =
				service.findUsages(target, scope);

		Parser3ProjectSettings settings =
				Parser3ProjectSettings.getInstance(getProject());
		settings.setDocumentRootPath("temp://usage-cache/root");
		List<P3VariableUsageService.VariableUsage> afterDocumentRoot =
				service.findUsages(target, scope);
		assertNotSame(
				"Смена DOCUMENT_ROOT должна инвалидировать usage cache",
				initial,
				afterDocumentRoot
		);

		settings.setMainAutoPath("temp://usage-cache/main-auto.p");
		List<P3VariableUsageService.VariableUsage> afterMainAuto =
				service.findUsages(target, scope);
		assertNotSame(
				"Смена MAIN:auto должна инвалидировать usage cache",
				afterDocumentRoot,
				afterMainAuto
		);
	}

	public void testPsiExtractorSelectsOnlyVariableRootAcrossDollarAndCallForms() {
		String content =
				"@main[][locals]\n"
						+ "$work.name[value]\n"
						+ "$self.work.name[value]\n"
						+ "$MAIN:work.name[value]\n"
						+ "$result[value]\n"
						+ "^work.trim[]\n"
						+ "^self.work.trim[]\n"
						+ "^MAIN:work.trim[]\n";
		PsiFile file = createParser3File("variable_root_info.p", content);

		assertVariableRoot(file, content, "$work.name", 1, "work", 1, 5);
		assertVariableRoot(file, content, "$self.work.name", 1, "self.work", 1, 10);
		assertVariableRoot(file, content, "$self.work.name", 7, "self.work", 1, 10);
		assertVariableRoot(file, content, "$MAIN:work.name", 1, "MAIN:work", 1, 10);
		assertVariableRoot(file, content, "$MAIN:work.name", 6, "MAIN:work", 1, 10);
		assertVariableRoot(file, content, "$result[value]", 1, "result", 1, 7);
		assertVariableRoot(file, content, "^work.trim", 1, "work", 1, 5);
		assertVariableRoot(file, content, "^self.work.trim", 1, "self.work", 1, 10);
		assertVariableRoot(file, content, "^self.work.trim", 6, "self.work", 1, 10);
		assertVariableRoot(file, content, "^MAIN:work.trim", 1, "MAIN:work", 1, 10);
		assertVariableRoot(file, content, "^MAIN:work.trim", 6, "MAIN:work", 1, 10);

		assertNull(variableRootAt(file, content.indexOf("$work.name") + "$work.".length()));
		assertNull(variableRootAt(file, content.indexOf("^work.trim") + "^work.".length()));
	}

	public void testNativeHandlerReturnsSameRangesAsUsageService() {
		String content =
				"@main[][locals]\n"
						+ "$work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work.id]\n"
						+ "^work.foreach[;item]{$copy[$item]}\n"
						+ "$work.name[text]\n";
		VirtualFile virtualFile = createParser3FileInDir("www/native_find_usages.p", content);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);
		PsiFile file = myFixture.getFile();
		int targetOffset = content.indexOf("$work.id") + 1;
		PsiElement target = file.findElementAt(targetOffset);
		assertNotNull(target);

		P3VariableFindUsagesHandlerFactory factory =
				new P3VariableFindUsagesHandlerFactory();
		assertTrue(factory.canFindUsages(target));
		assertTrue(new P3VariableFindUsagesProvider().canFindUsagesFor(target));
		FindUsagesHandler handler = factory.createFindUsagesHandler(target, false);
		assertNotNull(handler);

		FindUsagesOptions options = new FindUsagesOptions(
				GlobalSearchScope.projectScope(getProject())
		);
		List<UsageInfo> usageInfos = new ArrayList<>();
		assertTrue(handler.processElementUsages(target, usageInfos::add, options));

		P3VariableSymbol symbol = resolveSymbol(virtualFile, targetOffset, "work");
		assertEquals(
				usageOffsets(findUsages(symbol), virtualFile),
				usageNavigationOffsets(usageInfos, virtualFile)
		);
	}

	public void testNativeHandlerStartsFromAssignmentWithoutReturningThatAssignment() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "\n"
						+ "$var\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/variable_find_usages_from_assignment.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);
		PsiFile file = myFixture.getFile();
		int assignmentOffset = content.indexOf("$var[xxx]") + 1;
		PsiElement target = file.findElementAt(assignmentOffset);
		assertNotNull(target);

		P3VariableFindUsagesHandlerFactory factory =
				new P3VariableFindUsagesHandlerFactory();
		assertTrue(factory.canFindUsages(target));
		FindUsagesHandler handler = factory.createFindUsagesHandler(target, false);
		assertNotNull(handler);

		FindUsagesOptions options = new FindUsagesOptions(
				GlobalSearchScope.projectScope(getProject())
		);
		List<UsageInfo> usageInfos = new ArrayList<>();
		assertTrue(handler.processElementUsages(target, usageInfos::add, options));

		assertEquals(
				List.of(content.lastIndexOf("$var") + 1),
				usageNavigationOffsets(usageInfos, virtualFile)
		);
	}

	public void testOperationIndexKeepsStandaloneReadBeforeFinalLineBreak() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "\n"
						+ "$var\n";
		List<P3OperationFileIndex.OperationInfo> operations =
				P3OperationFileIndex.buildOperationDataFromText(content).get("var");

		assertNotNull(operations);
		assertEquals(2, operations.size());
		assertEquals(P3LookupMode.WRITE, operations.get(0).lookupMode);
		assertEquals(P3LookupMode.READ, operations.get(1).lookupMode);
		assertEquals(content.lastIndexOf("$var"), operations.get(1).startOffset);
	}

	public void testOperationIndexKeepsStandaloneReadBeforeTemplateText() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "$var\n"
						+ "фыва\n";
		List<P3OperationFileIndex.OperationInfo> operations =
				P3OperationFileIndex.buildOperationDataFromText(content).get("var");

		assertNotNull(operations);
		assertEquals(2, operations.size());
		assertEquals(P3LookupMode.WRITE, operations.get(0).lookupMode);
		assertEquals(P3LookupMode.READ, operations.get(1).lookupMode);
		assertEquals(content.indexOf("$var\n"), operations.get(1).startOffset);
	}

	public void testOperationIndexProvidesExactRootMemberAndAliasSourceLookup() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$alias[$var]\n"
						+ "$var.x\n"
						+ "$alias.x\n"
						+ "$other.y\n";
		var indexedData = P3OperationFileIndex.buildOperationDataFromText(content);
		var usageData =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.buildUsageDataFromText(content);
		String rootMemberKey =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.rootMemberIndexKey("var", "x");
		String aliasSourceKey =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.aliasSourceIndexKey("var");
		List<ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference>
				memberOperations = usageData.get(rootMemberKey);
		List<ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference>
				aliasOperations = usageData.get(aliasSourceKey);

		assertEquals(
				"Основной operation-index не должен хранить usage-копии",
				Set.of("var", "alias", "other"),
				indexedData.keySet()
		);
		assertNotNull(memberOperations);
		assertEquals(2, memberOperations.size());
		for (ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference operation :
				memberOperations) {
			List<P3OperationFileIndex.OperationInfo> rootOperations =
					indexedData.get(operation.root);
			assertNotNull(rootOperations);
			P3OperationFileIndex.OperationInfo sourceOperation =
					rootOperations.stream()
							.filter(candidate ->
									candidate.startOffset == operation.startOffset)
							.findFirst()
							.orElse(null);
			assertNotNull(sourceOperation);
			assertTrue(sourceOperation.segments.contains("x"));
			assertFalse(sourceOperation.segments.contains("y"));
			assertEquals("var", sourceOperation.root);
		}
		assertNotNull(aliasOperations);
		assertEquals(1, aliasOperations.size());
		P3OperationFileIndex.OperationInfo aliasOperation =
				indexedData.get(aliasOperations.get(0).root).stream()
						.filter(candidate ->
								candidate.startOffset == aliasOperations.get(0).startOffset)
						.findFirst()
						.orElse(null);
		assertNotNull(aliasOperation);
		assertEquals(P3OperationFileIndex.OperationKind.ALIAS, aliasOperation.kind);
		assertEquals("alias", aliasOperation.root);
	}

	public void testOperationIndexesShareOneParseForSameFileContent() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$var.x\n";
		VirtualFile file = createParser3FileInDir(
				"www/operation_index_shared_parse.p",
				content
		);
		P3OperationFileIndex operationIndex = new P3OperationFileIndex();
		ru.artlebedev.parser3.index.P3OperationUsageFileIndex usageIndex =
				new ru.artlebedev.parser3.index.P3OperationUsageFileIndex();

		CountingFileContent operationFirst =
				new CountingFileContent(file, content);
		assertFalse(operationIndex.getIndexer().map(operationFirst).isEmpty());
		assertFalse(usageIndex.getIndexer().map(operationFirst).isEmpty());
		assertEquals(
				"Operation-index и usage-index должны делить один разбор файла",
				1,
				operationFirst.textReadCount
		);

		CountingFileContent usageFirst =
				new CountingFileContent(file, content);
		assertFalse(usageIndex.getIndexer().map(usageFirst).isEmpty());
		assertFalse(operationIndex.getIndexer().map(usageFirst).isEmpty());
		assertEquals(
				"Общий разбор не должен зависеть от порядка индексов",
				1,
				usageFirst.textReadCount
		);
	}

	public void testVariableAndMethodIndexesShareOneParseInEitherOrder() {
		String content = "@build[][locals]\n$result[$.child[$.title[value]]]\n"
				+ "@main[][locals]\n$data[^build[]]\n$data.child.title\n";
		VirtualFile file = createParser3FileInDir("www/shared_analysis.p", content);
		var variables = new ru.artlebedev.parser3.index.P3VariableFileIndex();
		var methods = new ru.artlebedev.parser3.index.P3MethodFileIndex();
		ru.artlebedev.parser3.completion.P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			for (boolean methodsFirst : new boolean[]{false, true}) {
				CountingFileContent input = new CountingFileContent(file, content);
				ru.artlebedev.parser3.completion.P3CompletionPerfLog.resetMetrics();
				java.util.Map<String, java.util.List<ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord>> variableData;
				java.util.Map<String, java.util.List<ru.artlebedev.parser3.index.P3MethodFileIndex.MethodInfo>> methodData;
				if (methodsFirst) {
					methodData = methods.getIndexer().map(input);
					variableData = variables.getIndexer().map(input);
				} else {
					variableData = variables.getIndexer().map(input);
					methodData = methods.getIndexer().map(input);
				}
				assertTrue(variableData.containsKey("data"));
				assertNotNull(methodData.get("build").get(0).inferredResult);
				assertTrue(methodData.get("build").get(0).inferredResult.hashKeys.containsKey("child"));
				assertEquals("Индексы переменных и методов должны разбирать операции один раз",
						1L, (long) ru.artlebedev.parser3.completion.P3CompletionPerfLog.snapshotMetrics()
								.getOrDefault("stage.P3VariableParser.parseOperations.calls", 0L));
			}
		} finally {
			ru.artlebedev.parser3.completion.P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testOperationIndexMarksAssignmentsInsideExplicitLocalsMethod() {
		String content =
				"@local[][locals]\n"
						+ "$data[value]\n"
						+ "\n"
						+ "@shared[]\n"
						+ "$other[value]\n";
		var indexedData = P3OperationFileIndex.buildOperationDataFromText(content);

		assertTrue(indexedData.get("data").get(0).ownerMethodHasLocals);
		assertFalse(indexedData.get("other").get(0).ownerMethodHasLocals);
	}

	public void testUsageIndexKeepsNestedAliasSourceRoot() {
		String content =
				"@main[][locals]\n"
						+ "$source[$.part[$.x[value]]]\n"
						+ "$alias[$source.part]\n";
		var usageData =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.buildUsageDataFromText(content);
		String aliasSourceKey =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.aliasSourceIndexKey("source");
		List<ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference>
				aliasOperations = usageData.get(aliasSourceKey);

		assertNotNull(aliasOperations);
		assertEquals(1, aliasOperations.size());
		assertEquals("alias", aliasOperations.get(0).root);
	}

	public void testUsageIndexSeparatesExactAliasChainFromCopiedMember() {
		String content =
				"@main[][locals]\n"
						+ "$source[$.part[$.x[value]]]\n"
						+ "$alias[$source.part]\n"
						+ "$copy[$source.part.x]\n";
		var usageData =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.buildUsageDataFromText(content);
		String exactSourceKey =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.aliasSourceChainIndexKey("source.part");
		List<ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference>
				aliasOperations = usageData.get(exactSourceKey);

		assertNotNull(aliasOperations);
		assertEquals(1, aliasOperations.size());
		assertEquals("alias", aliasOperations.get(0).root);
	}

	public void testUsageIndexProvidesMethodResultDestinationLookup() {
		String content =
				"@build[][locals]\n"
						+ "$result[$.x[value]]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$data[^build[]]\n";
		var usageData =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.buildUsageDataFromText(content);
		String methodResultKey =
				ru.artlebedev.parser3.index.P3OperationUsageFileIndex
						.methodResultIndexKey("build");
		List<ru.artlebedev.parser3.index.P3OperationUsageFileIndex.OperationReference>
				methodResultOperations = usageData.get(methodResultKey);

		assertNotNull(methodResultOperations);
		assertEquals(1, methodResultOperations.size());
		assertEquals("data", methodResultOperations.get(0).root);
	}

	public void testUsageTargetProviderExposesAssignmentUnderCaretToAltF7() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "\n"
						+ "$var\n";
		myFixture.configureByText("variable_usage_target.p", content);
		int assignmentOffset = content.indexOf("$var[xxx]") + 1;
		myFixture.getEditor().getCaretModel().moveToOffset(assignmentOffset);

		UsageTarget[] targets = new P3VariableUsageTargetProvider().getTargets(
				myFixture.getEditor(),
				myFixture.getFile()
		);

		assertNotNull(targets);
		assertEquals(1, targets.length);
		assertTrue(targets[0] instanceof PsiElementUsageTarget);
		PsiElement target = ((PsiElementUsageTarget) targets[0]).getElement();
		assertNotNull(target);
		P3PsiExtractor.VariableRootInfo root =
				P3PsiExtractor.parseVariableRoot(target);
		assertNotNull(root);
		assertEquals("var", root.getVarKey());
	}

	public void testRegisteredAltF7FindsBothVariablesInMixedTextFile() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "$xxx[asdf]\n"
						+ "\n"
						+ "фыва\n"
						+ "$var\n"
						+ "$xxx\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/variable_find_usages_mixed_text.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		for (String variable : List.of("var", "xxx")) {
			int assignmentOffset = content.indexOf("$" + variable + "[") + 1;
			myFixture.getEditor().getCaretModel().moveToOffset(assignmentOffset);
			DataContext dataContext = DataManager.getInstance().getDataContext(
					myFixture.getEditor().getContentComponent()
			);
			List<TargetVariant> actionTargets = ResolverKt.allTargets(dataContext);
			assertFalse(
					"FindUsagesAction не получил target для $" + variable,
					actionTargets.isEmpty()
			);
			UsageTarget[] targets = UsageTargetUtil.findUsageTargets(
					myFixture.getEditor(),
					myFixture.getFile()
			);
			assertNotNull("Alt+F7 не получил target для $" + variable, targets);

			PsiElement target = null;
			for (UsageTarget usageTarget : targets) {
				if (!(usageTarget instanceof PsiElementUsageTarget psiTarget)) {
					continue;
				}
				PsiElement candidate = psiTarget.getElement();
				P3PsiExtractor.VariableRootInfo root =
						P3PsiExtractor.parseVariableRoot(candidate);
				if (root != null && variable.equals(root.getVarKey())) {
					target = candidate;
					break;
				}
			}
			assertNotNull("Alt+F7 не выбрал $" + variable, target);

			P3VariableFindUsagesHandlerFactory factory =
					new P3VariableFindUsagesHandlerFactory();
			FindUsagesHandler handler =
					factory.createFindUsagesHandler(target, false);
			assertNotNull(handler);
			List<UsageInfo> usageInfos = new ArrayList<>();
			assertTrue(handler.processElementUsages(
					target,
					usageInfos::add,
					new FindUsagesOptions(GlobalSearchScope.projectScope(getProject()))
			));
			assertEquals(
					List.of(content.lastIndexOf("$" + variable) + 1),
					usageNavigationOffsets(usageInfos, virtualFile)
			);
		}
	}

	public void testAltF7FindsHashKeyAndParameterUsages() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$var.x\n"
						+ "\n"
						+ "$static[\n"
						+ "\t$.[a.b][value]\n"
						+ "]\n"
						+ "$result[$static.[a.b]]\n"
						+ "\n"
						+ "$data[^hash::create[]]\n"
						+ "^list.foreach[;data]{\n"
						+ "\t$data\n"
						+ "}\n"
						+ "$data\n"
						+ "\n"
						+ "@method[data]\n"
						+ "$data\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/declaration_find_usages.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int keyReadOffset = content.indexOf("$var.x") + "$var.".length();
		int staticKeyDefinitionOffset = content.indexOf("a.b");
		int staticKeyReadOffset = content.lastIndexOf("a.b");
		int iteratorParameterOffset =
				content.indexOf("^list.foreach[;data]") + "^list.foreach[;".length();
		int iteratorReadOffset = content.indexOf("$data", iteratorParameterOffset) + 1;
		int iteratorTrailingReadOffset =
				content.indexOf("$data", iteratorReadOffset + 1) + 1;
		int methodParameterOffset =
				content.indexOf("@method[data]") + "@method[".length();
		int methodReadOffset = content.indexOf("$data", methodParameterOffset) + 1;

		assertAltF7DeclarationUsages(
				virtualFile,
				keyDefinitionOffset,
				List.of(keyReadOffset)
		);
		assertAltF7DeclarationUsages(
				virtualFile,
				staticKeyDefinitionOffset,
				List.of(staticKeyReadOffset)
		);
		assertAltF7DeclarationUsages(
				virtualFile,
				iteratorParameterOffset,
				List.of(iteratorReadOffset, iteratorTrailingReadOffset)
		);
		assertAltF7DeclarationUsages(
				virtualFile,
				methodParameterOffset,
				List.of(methodReadOffset)
		);
	}

	public void testCtrlClickOnAssignmentsNavigatesToVariableReads() {
		String content =
				"@main[]\n"
						+ "$var[xxx]\n"
						+ "$xxx[asdf]\n"
						+ "\n"
						+ "$yyy[xxx]\n"
						+ "$yyy\n"
						+ "фыва\n"
						+ "$var\n"
						+ "$xxx\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/variable_ctrl_click_from_assignment.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		assertAssignmentCtrlClickTarget(content, virtualFile, "$var[", "$var\n");
		assertAssignmentCtrlClickTarget(content, virtualFile, "$xxx[", "$xxx\n");
		assertAssignmentCtrlClickTarget(content, virtualFile, "$yyy[", "$yyy\n");
	}

	public void testCtrlClickOnHashKeyDefinitionNavigatesToExactKeyReads() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[asdf]\n"
						+ "]\n"
						+ "$other[\n"
						+ "\t$.x[other]\n"
						+ "]\n"
						+ "$var.x\n"
						+ "$other.x\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_ctrl_click_from_definition.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int varKeyDefinitionOffset = content.indexOf("$.x[asdf]") + "$.".length();
		int varKeyReadOffset = content.indexOf("$var.x") + "$var.".length();
		int otherKeyDefinitionOffset = content.indexOf("$.x[other]") + "$.".length();
		int otherKeyReadOffset = content.indexOf("$other.x") + "$other.".length();

		assertGotoDeclarationOffsets(varKeyReadOffset, List.of(varKeyDefinitionOffset));
		assertGotoDeclarationOffsets(varKeyDefinitionOffset, List.of(varKeyReadOffset));
		assertGotoDeclarationOffsets(otherKeyDefinitionOffset, List.of(otherKeyReadOffset));
	}

	public void testCtrlClickOnHashKeyDefinitionKeepsAliasProvenance() {
		String content =
				"@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$alias[$source]\n"
						+ "$source.x\n"
						+ "$alias.x\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_ctrl_click_alias_provenance.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int sourceReadOffset = content.indexOf("$source.x") + "$source.".length();
		int aliasReadOffset = content.indexOf("$alias.x") + "$alias.".length();

		assertGotoDeclarationOffsets(sourceReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(aliasReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(
				keyDefinitionOffset,
				List.of(sourceReadOffset, aliasReadOffset)
		);
	}

	public void testCtrlClickOnUnusedHashKeyDefinitionDoesNotNavigateToItself() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[value]\n"
						+ "]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/unused_hash_key_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		assertGotoDeclarationOffsets(keyDefinitionOffset, List.of());
	}

	public void testCtrlClickOnHashKeyDefinitionKeepsClassPropertyAliases() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "\n"
						+ "@load[]\n"
						+ "$self.data[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$self_copy[$self.data.x]\n"
						+ "$plain_copy[$data.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_ctrl_click_class_property_aliases.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int selfReadOffset = content.indexOf("$self.data.x") + "$self.data.".length();
		int plainReadOffset = content.indexOf("$data.x") + "$data.".length();

		assertGotoDeclarationOffsets(selfReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(plainReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(
				keyDefinitionOffset,
				List.of(selfReadOffset, plainReadOffset)
		);
	}

	public void testHashKeyReverseNavigationKeepsPartialOverrideSeparate()
			throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/auto.p",
				"@USE\n"
						+ "/classes/hash_key_part_one.p\n"
						+ "/classes/hash_key_part_two.p\n"
		);
		setMainAuto("www/auto.p");
		String firstContent =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[first]\n"
						+ "]\n";
		String secondContent =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "partial\n"
						+ "\n"
						+ "@update[]\n"
						+ "$self.work.id[second]\n"
						+ "$result[$self.work.id]\n";
		VirtualFile firstFile = createParser3FileInDir(
				"www/classes/hash_key_part_one.p",
				firstContent
		);
		VirtualFile secondFile = createParser3FileInDir(
				"www/classes/hash_key_part_two.p",
				secondContent
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(firstFile);

		int keyDefinitionOffset =
				firstContent.indexOf("$.id") + "$.".length();
		int mutationOffset =
				secondContent.indexOf("$self.work.id") + "$self.work.".length();
		int readOffset =
				secondContent.lastIndexOf("$self.work.id") + "$self.work.".length();

		myFixture.configureFromExistingVirtualFile(secondFile);
		assertGotoDeclarationTargets(
				readOffset,
				List.of(new ExpectedTarget(secondFile, mutationOffset))
		);
		myFixture.configureFromExistingVirtualFile(firstFile);
		assertGotoDeclarationTargets(
				keyDefinitionOffset,
				List.of()
		);
	}

	public void testCtrlClickOnHashKeyDefinitionKeepsMainAliases() {
		String content =
				"@main[]\n"
						+ "$MAIN:data[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$plain_copy[$data.x]\n"
						+ "$main_copy[$MAIN:data.x]\n"
						+ "$self_copy[$self.data.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_ctrl_click_main_aliases.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int plainReadOffset = content.indexOf("$data.x") + "$data.".length();
		int mainReadOffset = content.indexOf("$MAIN:data.x") + "$MAIN:data.".length();
		int selfReadOffset = content.indexOf("$self.data.x") + "$self.data.".length();

		assertGotoDeclarationOffsets(plainReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(mainReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(selfReadOffset, List.of(keyDefinitionOffset));
		assertGotoDeclarationOffsets(
				keyDefinitionOffset,
				List.of(plainReadOffset, mainReadOffset, selfReadOffset)
		);
	}

	public void testCtrlClickOnRepeatedHashKeyDefinitionsKeepsExactSource() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[first]\n"
						+ "]\n"
						+ "$before[$var.x]\n"
						+ "$var.x[second]\n"
						+ "$after[$var.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_ctrl_click_repeated_definitions.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int firstDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int firstReadOffset = content.indexOf("$var.x", content.indexOf("$before"))
				+ "$var.".length();
		int secondDefinitionOffset = content.indexOf("$var.x[second]")
				+ "$var.".length();
		int secondReadOffset = content.indexOf("$var.x", content.indexOf("$after"))
				+ "$var.".length();

		assertGotoDeclarationOffsets(firstReadOffset, List.of(firstDefinitionOffset));
		assertGotoDeclarationOffsets(secondDefinitionOffset, List.of(firstDefinitionOffset));
		assertGotoDeclarationOffsets(secondReadOffset, List.of(firstDefinitionOffset));
		assertGotoDeclarationOffsets(
				firstDefinitionOffset,
				List.of(firstReadOffset, secondDefinitionOffset, secondReadOffset)
		);
	}

	public void testDirectHashWriteWinsSyntheticReadChainForReverseNavigation() {
		String content =
				"@main[][locals]\n"
						+ "$var.x\n"
						+ "$var.x[value]\n"
						+ "$var.x\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_real_write_after_synthetic_read.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset =
				content.indexOf("$var.x[value]") + "$var.".length();
		int trailingReadOffset =
				content.lastIndexOf("$var.x") + "$var.".length();

		assertGotoDeclarationOffsets(
				trailingReadOffset,
				List.of(definitionOffset)
		);
		assertGotoDeclarationOffsets(
				definitionOffset,
				List.of(trailingReadOffset)
		);
	}

	public void testCtrlClickOnMethodParameterNavigatesOnlyToOwnMethodReads() {
		String content =
				"@first[data]\n"
						+ "$data\n"
						+ "\n"
						+ "@second[data]\n"
						+ "$data\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/method_parameter_ctrl_click_to_reads.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int firstParameterOffset = content.indexOf("@first[data]") + "@first[".length();
		int firstReadOffset = content.indexOf("$data", firstParameterOffset) + 1;
		int secondParameterOffset = content.indexOf("@second[data]") + "@second[".length();
		int secondReadOffset = content.indexOf("$data", secondParameterOffset) + 1;

		assertGotoDeclarationOffsets(firstParameterOffset, List.of(firstReadOffset));
		assertGotoDeclarationOffsets(secondParameterOffset, List.of(secondReadOffset));
	}

	public void testCtrlClickOnAutouseParameterShowsNamesOfBracedUsages() throws Exception {
		setDocumentRoot("www");
		String content = """
				@autouse[className][locals]
				$dir[../lib]
				^if(-f '$dir/site/${className}.p'){
					^use[$dir/site/${className}.p]
				}(-f '$dir/${className}.p'){
					^use[$dir/${className}.p]
				}(-f '$dir/shared/${className}.p'){
					^use[$dir/shared/${className}.p]
				}
				""";
		VirtualFile file = createParser3FileInDir("www/auto.p", content);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(file);

		assertCtrlClickPopupRows(
				content.indexOf("className") + 5,
				"className (auto.p:3)",
				"className (auto.p:4)",
				"className (auto.p:5)",
				"className (auto.p:6)",
				"className (auto.p:7)",
				"className (auto.p:8)"
		);
	}

	public void testCtrlClickOnIteratorParameterNavigatesToBoundVariableReads() {
		String content =
				"@main[]\n"
						+ "$data[^hash::create[]]\n"
						+ "^list.foreach[;data]{\n"
						+ "\t$data\n"
						+ "}\n"
						+ "$data\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/iterator_parameter_ctrl_click_to_reads.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int iteratorParameterOffset =
				content.indexOf("^list.foreach[;data]") + "^list.foreach[;".length();
		int iteratorReadOffset = content.indexOf("$data", iteratorParameterOffset) + 1;
		int trailingReadOffset = content.lastIndexOf("$data") + 1;

		assertGotoDeclarationOffsets(
				iteratorParameterOffset,
				List.of(iteratorReadOffset, trailingReadOffset)
		);
	}

	public void testCtrlClickMatchesErrors14RealCaseExactly() {
		String content =
				"@main[]\n"
						+ "$var[\n"
						+ "\t$.x[asdf]\n"
						+ "]\n"
						+ "----------\n"
						+ "$var.x\n"
						+ "\n"
						+ "\n"
						+ "$data[^hash::create[]]\n"
						+ "^list.foreach[;data]{\n"
						+ "\t$data\n"
						+ "}\n"
						+ "$data\n"
						+ "\n"
						+ "@method[data]\n"
						+ "$data\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/14.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int varAssignmentOffset = content.indexOf("$var[");
		int keyDefinitionOffset = content.indexOf("$.x") + "$.".length();
		int keyReadOffset = content.indexOf("$var.x") + "$var.".length();
		int iteratorParameterOffset =
				content.indexOf("^list.foreach[;data]") + "^list.foreach[;".length();
		int iteratorReadOffset = content.indexOf("$data", iteratorParameterOffset) + 1;
		int iteratorTrailingReadOffset =
				content.indexOf("$data", iteratorReadOffset + 1) + 1;
		int methodParameterOffset =
				content.indexOf("@method[data]") + "@method[".length();
		int methodReadOffset = content.indexOf("$data", methodParameterOffset) + 1;

		assertGotoDeclarationOffsets(varAssignmentOffset, List.of(keyReadOffset - "var.".length()));
		assertGotoDeclarationOffsets(varAssignmentOffset + 1, List.of(keyReadOffset - "var.".length()));
		assertGotoDeclarationOffsets(keyDefinitionOffset, List.of(keyReadOffset));
		assertGotoDeclarationOffsets(
				iteratorParameterOffset,
				List.of(iteratorReadOffset, iteratorTrailingReadOffset)
		);
		assertGotoDeclarationOffsets(methodParameterOffset, List.of(methodReadOffset));
	}

	public void testCtrlClickOnStaticBracketHashKeyPreservesDotInsideKey() {
		String content =
				"@main[][locals]\n"
						+ "$data[\n"
						+ "\t$.[a.b][value]\n"
						+ "]\n"
						+ "$result[$data.[a.b]]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_static_bracket_dot_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset = content.indexOf("a.b");
		int readOffset = content.lastIndexOf("a.b");

		P3VariableUsageService usageService =
				P3VariableUsageService.getInstance(getProject());
		P3VariableUsageService.DeclarationTarget declarationTarget =
				usageService.resolveDeclarationTarget(virtualFile, definitionOffset);
		assertNotNull("Static bracket key должен распознаваться как declaration", declarationTarget);
		assertEquals(
				List.of(readOffset),
				usageOffsets(
						usageService.findUsages(
								declarationTarget,
								GlobalSearchScope.projectScope(getProject())
						),
						virtualFile
				)
		);
		assertGotoDeclarationOffsets(readOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(definitionOffset, List.of(readOffset));
	}

	public void testCtrlClickOnNestedHashKeyDefinitionKeepsNestedAlias() {
		String content =
				"@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.part[\n"
						+ "\t\t$.x[value]\n"
						+ "\t]\n"
						+ "]\n"
						+ "$alias[$source.part]\n"
						+ "$source.part.x\n"
						+ "$alias.x\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/hash_key_nested_alias_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset = content.indexOf("$.x") + "$.".length();
		int sourceReadOffset =
				content.indexOf("$source.part.x") + "$source.part.".length();
		int aliasReadOffset = content.indexOf("$alias.x") + "$alias.".length();

		assertGotoDeclarationOffsets(sourceReadOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(aliasReadOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(
				definitionOffset,
				List.of(sourceReadOffset, aliasReadOffset)
		);
	}

	public void testCtrlClickOnGetterResultHashKeyFindsPropertyRead() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "locals\n"
						+ "\n"
						+ "@GET_work[]\n"
						+ "$work[\n"
						+ "\t$.isMainPage[value]\n"
						+ "]\n"
						+ "$result[$work]\n"
						+ "\n"
						+ "@render[]\n"
						+ "$result[$self.work.isMainPage]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/getter_result_hash_key_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset =
				content.indexOf("$.isMainPage") + "$.".length();
		int readOffset =
				content.indexOf("$self.work.isMainPage") + "$self.work.".length();

		assertGotoDeclarationOffsets(readOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(definitionOffset, List.of(readOffset));
	}

	public void testCtrlClickOnMethodResultHashKeyFindsAssignedVariableRead() {
		String content =
				"@build[][locals]\n"
						+ "$work[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$result[$work]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$data[^build[]]\n"
						+ "$result[$data.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/method_result_hash_key_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset = content.indexOf("$.x") + "$.".length();
		int readOffset = content.indexOf("$data.x") + "$data.".length();

		assertGotoDeclarationOffsets(readOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(definitionOffset, List.of(readOffset));
	}

	public void testStaticClassMethodResultHashKeyKeepsExactClassProvenance()
			throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		String targetContent =
				"@CLASS\n"
						+ "TargetProvider\n"
						+ "\n"
						+ "@build[][locals]\n"
						+ "$work[$.x[target]]\n"
						+ "$result[$work]\n";
		String decoyContent =
				"@CLASS\n"
						+ "DecoyProvider\n"
						+ "\n"
						+ "@build[][locals]\n"
						+ "$work[$.x[decoy]]\n"
						+ "$result[$work]\n";
		String consumerContent =
				"@main[][locals]\n"
						+ "$data[^TargetProvider:build[]]\n"
						+ "$result[$data.x]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"www/classes/TargetProvider.p",
				targetContent
		);
		VirtualFile decoyFile = createParser3FileInDir(
				"www/classes/DecoyProvider.p",
				decoyContent
		);
		VirtualFile consumerFile = createParser3FileInDir(
				"www/static_method_result_consumer.p",
				consumerContent
		);
		waitForIndexes();

		int targetDefinitionOffset =
				targetContent.indexOf("$.x") + "$.".length();
		int decoyDefinitionOffset =
				decoyContent.indexOf("$.x") + "$.".length();
		int readOffset =
				consumerContent.indexOf("$data.x") + "$data.".length();

		myFixture.configureFromExistingVirtualFile(consumerFile);
		assertGotoDeclarationTargets(
				readOffset,
				List.of(new ExpectedTarget(targetFile, targetDefinitionOffset))
		);
		myFixture.configureFromExistingVirtualFile(targetFile);
		assertGotoDeclarationTargets(
				targetDefinitionOffset,
				List.of(new ExpectedTarget(consumerFile, readOffset))
		);
		myFixture.configureFromExistingVirtualFile(decoyFile);
		assertGotoDeclarationTargets(decoyDefinitionOffset, List.of());
	}

	public void testObjectMethodResultHashKeyKeepsReceiverClassProvenance() {
		String content =
				"@CLASS\n"
						+ "Provider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@build[][locals]\n"
						+ "$work[$.x[value]]\n"
						+ "$result[$work]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^Provider::create[]]\n"
						+ "$data[^provider.build[]]\n"
						+ "$result[$data.x]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/object_method_result_hash_key_ctrl_click.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int definitionOffset = content.indexOf("$.x") + "$.".length();
		int readOffset = content.indexOf("$data.x") + "$data.".length();

		assertGotoDeclarationOffsets(readOffset, List.of(definitionOffset));
		assertGotoDeclarationOffsets(definitionOffset, List.of(readOffset));
	}

	public void testMethodResultHashKeyReverseNavigationRespectsCompletionMode()
			throws Exception {
		setDocumentRoot("www");
		String sourceContent =
				"@build[][locals]\n"
						+ "$work[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$result[$work]\n";
		String visibleContent =
				"@main[][locals]\n"
						+ "^use[provider.p]\n"
						+ "$data[^build[]]\n"
						+ "$result[$data.x]\n";
		String futureContent =
				"@main[][locals]\n"
						+ "$data[^build[]]\n"
						+ "$result[$data.x]\n"
						+ "^use[provider.p]\n";
		String unrelatedContent =
				"@main[][locals]\n"
						+ "$data[^build[]]\n"
						+ "$result[$data.x]\n";
		VirtualFile sourceFile = createParser3FileInDir(
				"www/provider.p",
				sourceContent
		);
		VirtualFile visibleFile = createParser3FileInDir(
				"www/visible_method_result.p",
				visibleContent
		);
		VirtualFile futureFile = createParser3FileInDir(
				"www/future_method_result.p",
				futureContent
		);
		VirtualFile unrelatedFile = createParser3FileInDir(
				"www/unrelated_method_result.p",
				unrelatedContent
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(sourceFile);

		int definitionOffset = sourceContent.indexOf("$.x") + "$.".length();
		int visibleReadOffset =
				visibleContent.indexOf("$data.x") + "$data.".length();
		int futureReadOffset =
				futureContent.indexOf("$data.x") + "$data.".length();
		int unrelatedReadOffset =
				unrelatedContent.indexOf("$data.x") + "$data.".length();

		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		assertGotoDeclarationTargets(
				definitionOffset,
				List.of(new ExpectedTarget(visibleFile, visibleReadOffset))
		);

		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		assertGotoDeclarationTargets(
				definitionOffset,
				List.of(
						new ExpectedTarget(visibleFile, visibleReadOffset),
						new ExpectedTarget(futureFile, futureReadOffset),
						new ExpectedTarget(unrelatedFile, unrelatedReadOffset)
				)
		);
	}

	public void testMethodResultHashKeyRejectsSameNameMethodFromAnotherSource()
			throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		String targetContent =
				"@build[][locals]\n"
						+ "$work[$.x[target]]\n"
						+ "$result[$work]\n";
		String decoyContent =
				"@build[][locals]\n"
						+ "$work[$.x[decoy]]\n"
						+ "$result[$work]\n";
		String consumerContent =
				"@main[][locals]\n"
						+ "^use[decoy.p]\n"
						+ "$data[^build[]]\n"
						+ "$result[$data.x]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"www/target.p",
				targetContent
		);
		VirtualFile decoyFile = createParser3FileInDir(
				"www/decoy.p",
				decoyContent
		);
		VirtualFile consumerFile = createParser3FileInDir(
				"www/consumer.p",
				consumerContent
		);
		waitForIndexes();

		int targetDefinitionOffset =
				targetContent.indexOf("$.x") + "$.".length();
		int decoyDefinitionOffset =
				decoyContent.indexOf("$.x") + "$.".length();
		int readOffset =
				consumerContent.indexOf("$data.x") + "$data.".length();

		myFixture.configureFromExistingVirtualFile(consumerFile);
		assertGotoDeclarationTargets(
				readOffset,
				List.of(new ExpectedTarget(decoyFile, decoyDefinitionOffset))
		);
		myFixture.configureFromExistingVirtualFile(targetFile);
		assertGotoDeclarationTargets(targetDefinitionOffset, List.of());
	}

	public void testDynamicHashKeyDoesNotInterceptVariableNavigation() {
		String content =
				"@main[][locals]\n"
						+ "$key[name]\n"
						+ "$var.[$key][value]\n"
						+ "$key\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/dynamic_hash_key_variable_navigation.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int keyDefinitionOffset = content.indexOf("$key[name]");
		int dynamicKeyOffset = content.indexOf("$key", keyDefinitionOffset + 1) + 1;

		P3VariableIndex.UsageDeclaration declaration =
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(virtualFile, dynamicKeyOffset);
		assertNull(
				declaration == null
						? null
						: "Динамический ключ ошибочно распознан как declaration:"
								+ " kind=" + declaration.kind
								+ " name=" + declaration.name
								+ " expression=" + declaration.expression
								+ " root=" + declaration.root
								+ " range=" + declaration.startOffset
								+ ".." + declaration.endOffset
								+ " operationStart=" + declaration.operationStartOffset,
				declaration
		);
		assertGotoDeclarationOffsets(dynamicKeyOffset, List.of(keyDefinitionOffset));
	}

	public void testHashKeyDeclarationRespectsInheritedMainLocals() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		String autoContent =
				"@OPTIONS\n"
						+ "locals\n"
						+ "\n"
						+ "@auto[]\n"
						+ "^use[functions.p]\n";
		String functionsContent =
				"@build[]\n"
						+ "$data[\n"
						+ "\t$.x[value]\n"
						+ "]\n"
						+ "$data.x\n"
						+ "\n"
						+ "@other[]\n"
						+ "$data.x\n";
		createParser3FileInDir("www/inherited-locals/auto.p", autoContent);
		VirtualFile functionsFile = createParser3FileInDir(
				"www/inherited-locals/functions.p",
				functionsContent
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(functionsFile);

		int keyDefinitionOffset =
				functionsContent.indexOf("$.x") + "$.".length();
		int ownMethodReadOffset =
				functionsContent.indexOf("$data.x") + "$data.".length();

		assertTrue(
				"Fixture должен наследовать @OPTIONS locals из auto.p",
				new P3ScopeContext(
						getProject(),
						functionsFile,
						keyDefinitionOffset
				).hasInheritedMainLocalsForSourceFile(functionsFile)
		);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3VariableIndex.UsageDeclaration declaration =
				variableIndex.resolveUsageDeclarationAt(
						functionsFile,
						keyDefinitionOffset
				);
		assertNotNull(declaration);
		P3VariableSymbol symbol =
				variableIndex.resolveUsageDeclarationSymbol(
						functionsFile,
						declaration
				);
		assertNotNull(symbol);
		assertEquals(P3VariableSymbol.Kind.METHOD_LOCAL, symbol.getKind());
		assertGotoDeclarationOffsets(
				keyDefinitionOffset,
				List.of(ownMethodReadOffset)
		);
	}

	public void testCtrlClickOnResultAssignmentNavigatesToRead() {
		String content =
				"@main[]\n"
						+ "$result[^table::create{name\tvalue}]\n"
						+ "$result.name\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/result_ctrl_click_from_assignment.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		int assignmentOffset = content.indexOf("$result[");
		int readOffset = content.indexOf("$result.name");
		P3PsiExtractor.VariableRootInfo assignmentRoot =
				variableRootAt(myFixture.getFile(), assignmentOffset + 1);
		assertNotNull(assignmentRoot);
		assertEquals(P3LookupMode.WRITE, assignmentRoot.getLookupMode());
		P3VariableUsageService usageService =
				P3VariableUsageService.getInstance(getProject());
		P3VariableSymbol assignmentSymbol = usageService.resolveSymbol(
				virtualFile,
				assignmentRoot.getVarKey(),
				assignmentRoot.getStartOffset(),
				assignmentRoot.getLookupMode()
		);
		assertNotNull("WRITE resolver должен определить identity $result", assignmentSymbol);
		P3VariableSymbol readSymbol = resolveSymbol(virtualFile, readOffset + 1, "result");
		assertEquals("WRITE и READ $result должны иметь одну identity", readSymbol, assignmentSymbol);
		List<P3VariableUsageService.VariableUsage> resultUsages =
				usageService.findUsages(
						assignmentSymbol,
						GlobalSearchScope.projectScope(getProject())
				);
		assertEquals(
				List.of(assignmentOffset + 1, readOffset + 1),
				usageOffsets(resultUsages, virtualFile)
		);
		assertTrue(
				"Выбранное присваивание $result должно распознаваться по общему диапазону:"
						+ " root=" + assignmentRoot.getStartOffset()
						+ ".." + assignmentRoot.getEndOffset()
						+ " usage=" + resultUsages.get(0).getStartOffset()
						+ ".." + resultUsages.get(0).getEndOffset()
						+ " kind=" + resultUsages.get(0).getOperationKind(),
				P3VariableUsageService.isSelectedAssignment(
						resultUsages.get(0),
						virtualFile,
						assignmentRoot.getStartOffset()
				)
		);

		assertAssignmentCtrlClickTarget(
				content,
				virtualFile,
				"$result[",
				"$result.name"
		);
	}

	public void testCtrlClickOnRepeatedAssignmentReturnsOtherSemanticUsages() {
		String content =
				"@main[]\n"
						+ "$var[first]\n"
						+ "$copy[$var]\n"
						+ "$var[second]\n"
						+ "$result[$var]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/repeated_variable_ctrl_click_from_assignment.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		assertAssignmentCtrlClickOffsets(
				content,
				"$var[second]",
				List.of(
						content.indexOf("$var[first]") + 1,
						content.indexOf("$var]", content.indexOf("$copy")) + 1,
						content.indexOf("$var]", content.indexOf("$result")) + 1
				)
		);
	}

	public void testPsiExtractorDistinguishesVariableAssignmentsFromReads() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "\n"
						+ "@main[]\n"
						+ "$work[value]\n"
						+ "$MAIN:shared[value]\n"
						+ "$self.property[value]\n"
						+ "$work.field[value]\n"
						+ "$MAIN:shared.field[value]\n"
						+ "$self.property.field[value]\n"
						+ "$copy[$work]\n"
						+ "$main_copy[$MAIN:shared]\n"
						+ "$property_copy[$self.property]\n";
		PsiFile file = createParser3File("variable_root_lookup_modes.p", content);

		assertVariableRootLookupMode(file, content, "$work[value]", P3LookupMode.WRITE);
		assertVariableRootLookupMode(file, content, "$MAIN:shared[value]", P3LookupMode.WRITE);
		assertVariableRootLookupMode(file, content, "$self.property[value]", P3LookupMode.WRITE);
		assertVariableRootLookupMode(file, content, "$work]", P3LookupMode.READ);
		assertVariableRootLookupMode(file, content, "$MAIN:shared]", P3LookupMode.READ);
		assertVariableRootLookupMode(file, content, "$self.property]", P3LookupMode.READ);
		assertVariableRootLookupMode(file, content, "$work.field[value]", P3LookupMode.READ);
		assertVariableRootLookupMode(file, content, "$MAIN:shared.field[value]", P3LookupMode.READ);
		assertVariableRootLookupMode(file, content, "$self.property.field[value]", P3LookupMode.READ);
	}

	public void testCtrlClickOnAssignmentReturnsAllSemanticReads() {
		String content =
				"@main[]\n"
						+ "$var[value]\n"
						+ "$copy[$var]\n"
						+ "$var\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/variable_ctrl_click_multiple_reads.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		assertAssignmentCtrlClickOffsets(
				content,
				"$var[value]",
				List.of(
						content.indexOf("$var]", content.indexOf("$copy")) + 1,
						content.lastIndexOf("$var") + 1
				)
		);
	}

	public void testCtrlClickOnAssignmentShowsFileAndLineForUsages() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		String assignment = "@main[]\n$shared[value]\n";
		VirtualFile file = createParser3FileInDir("www/auto.p",
				assignment + "$first[$shared]\n$shared\n");
		createParser3FileInDir("www/pages/view.p", "@main[]\n^use[/auto.p]\n$copy[$shared]\n");
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(file);

		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(assignment.length(), "\n\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document));

		int offset = assignment.indexOf("$shared") + 1;
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(getProject(), myFixture.getEditor(), offset);
		assertNotNull(targets);
		assertEquals(3, targets.length);
		DefaultPsiElementCellRenderer renderer = new DefaultPsiElementCellRenderer();
		List<String> locations = new ArrayList<>(targets.length);
		for (PsiElement target : targets) {
			locations.add(renderer.getContainerText(target, renderer.getElementText(target)));
		}
		assertSameElements(locations, "auto.p:5", "auto.p:6", "pages/view.p:3");
	}

	public void testCtrlClickOnObjectAssignmentShowsMethodNamesAndLocations() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("www/lib/catalog.p", """
				@CLASS
				Catalog

				@create[]

				@getTitle[id][locals]
				$result[title]

				@getDetails[id][locals]
				$result[details]
				""");
		String content = """
				@USE
				/lib/catalog.p

				@main[]
				$catalog[^Catalog::create[]]
				^catalog.getTitle[1]
				""";
		VirtualFile file = createParser3FileInDir("www/auto.p", content);
		createParser3FileInDir("www/pages/view.p", """
				@main[]
				^use[/auto.p]
				^catalog.getDetails[2]
				""");
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(file);

		assertCtrlClickPopupRows(
				content.indexOf("$catalog[") + 1,
				"catalog.getTitle (auto.p:6)",
				"catalog.getDetails (pages/view.p:3)"
		);
	}

	private void assertCtrlClickPopupRows(int offset, String... expectedRows) {
		myFixture.getEditor().getCaretModel().moveToOffset(offset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(), myFixture.getEditor(), offset);
		assertNotNull(targets);
		assertEquals(expectedRows.length, targets.length);
		DefaultPsiElementCellRenderer renderer = new DefaultPsiElementCellRenderer();
		List<String> actualRows = new ArrayList<>(targets.length);
		for (PsiElement target : targets) {
			String name = renderer.getElementText(target);
			actualRows.add(name + " (" + renderer.getContainerText(target, name) + ")");
		}
		assertSameElements(actualRows, expectedRows);
	}

	public void testCtrlClickOnAssignmentKeepsMainAliasIdentity() {
		String content =
				"@main[]\n"
						+ "$MAIN:shared[value]\n"
						+ "$plain_copy[$shared]\n"
						+ "$main_copy[$MAIN:shared]\n"
						+ "$self_copy[$self.shared]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"www/errors/variable_ctrl_click_main_aliases.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		assertAssignmentCtrlClickOffsets(
				content,
				"$MAIN:shared[value]",
				"$MAIN:".length(),
				List.of(
						content.indexOf("$shared]", content.indexOf("$plain_copy")) + 1,
						content.indexOf("$MAIN:shared", content.indexOf("$main_copy")) + 1,
						content.indexOf("$self.shared") + 1
				)
		);
	}

	public void testCtrlClickOnAssignmentsSeparatesLocalAndSelfProperty() {
		String content =
				"@CLASS\n"
						+ "Catalog\n"
						+ "@OPTIONS\n"
						+ "locals\n"
						+ "\n"
						+ "@load[]\n"
						+ "$work[local_value]\n"
						+ "$self.work[property_value]\n"
						+ "$local_copy[$work]\n"
						+ "$property_copy[$self.work]\n";
		VirtualFile virtualFile = createParser3FileInDir(
				"classes/variable_ctrl_click_local_property.p",
				content
		);
		waitForIndexes();
		myFixture.configureFromExistingVirtualFile(virtualFile);

		assertAssignmentCtrlClickOffsets(
				content,
				"$work[local_value]",
				List.of(content.indexOf("$work]", content.indexOf("$local_copy")) + 1)
		);
		assertAssignmentCtrlClickOffsets(
				content,
				"$self.work[property_value]",
				"$self.".length(),
				List.of(content.indexOf("$self.work]", content.indexOf("$property_copy")) + 1)
		);
	}

	private void assertAssignmentCtrlClickTarget(
			@NotNull String content,
			@NotNull VirtualFile expectedFile,
			@NotNull String assignment,
			@NotNull String usage
	) {
		int assignmentOffset = content.indexOf(assignment);
		int usageOffset = content.lastIndexOf(usage);
		assertTrue("Не найдено присваивание " + assignment, assignmentOffset >= 0);
		assertTrue("Не найдено чтение " + usage, usageOffset >= 0);

		for (int clickOffset : List.of(assignmentOffset, assignmentOffset + 1)) {
			myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
			PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
					getProject(),
					myFixture.getEditor(),
					clickOffset
			);

			assertNotNull("Ctrl+Click не вернул targets для " + assignment, targets);
			List<Integer> targetOffsets = new ArrayList<>();
			for (PsiElement target : targets) {
				targetOffsets.add(target.getTextOffset());
			}
			assertEquals(
					"Ctrl+Click должен вернуть только чтение " + usage
							+ ", offsets=" + targetOffsets,
					1,
					targets.length
			);
			assertNotNull(targets[0].getContainingFile());
			assertEquals(expectedFile, targets[0].getContainingFile().getVirtualFile());
			assertEquals(usageOffset + 1, targets[0].getTextOffset());
		}
	}

	private void assertAssignmentCtrlClickOffsets(
			@NotNull String content,
			@NotNull String assignment,
			@NotNull List<Integer> expectedOffsets
	) {
		assertAssignmentCtrlClickOffsets(content, assignment, 1, expectedOffsets);
	}

	private void assertAssignmentCtrlClickOffsets(
			@NotNull String content,
			@NotNull String assignment,
			int clickRelativeOffset,
			@NotNull List<Integer> expectedOffsets
	) {
		int assignmentOffset = content.indexOf(assignment);
		assertTrue("Не найдено присваивание " + assignment, assignmentOffset >= 0);
		int clickOffset = assignmentOffset + clickRelativeOffset;
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Ctrl+Click не вернул targets для " + assignment, targets);
		List<Integer> actualOffsets = new ArrayList<>();
		for (PsiElement target : targets) {
			actualOffsets.add(target.getTextOffset());
		}
		Collections.sort(actualOffsets);
		List<Integer> sortedExpectedOffsets = new ArrayList<>(expectedOffsets);
		Collections.sort(sortedExpectedOffsets);
		assertEquals(sortedExpectedOffsets, actualOffsets);
		assertFalse(
				"Выбранное присваивание не должно входить в targets",
				actualOffsets.contains(assignmentOffset + 1)
		);
	}

	private void assertGotoDeclarationOffsets(
			int clickOffset,
			@NotNull List<Integer> expectedOffsets
	) {
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Ctrl+Click не вернул targets для offset=" + clickOffset, targets);
		List<Integer> actualOffsets = new ArrayList<>();
		for (PsiElement target : targets) {
			actualOffsets.add(target.getTextOffset());
		}
		Collections.sort(actualOffsets);
		List<Integer> sortedExpectedOffsets = new ArrayList<>(expectedOffsets);
		Collections.sort(sortedExpectedOffsets);
		assertEquals(
				"Неверные targets Ctrl+Click для offset=" + clickOffset,
				sortedExpectedOffsets,
				actualOffsets
		);
	}

	private void assertGotoDeclarationTargets(
			int clickOffset,
			@NotNull List<ExpectedTarget> expectedTargets
	) {
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Ctrl+Click не вернул targets для offset=" + clickOffset, targets);
		List<ExpectedTarget> actualTargets = new ArrayList<>();
		for (PsiElement target : targets) {
			assertNotNull(target.getContainingFile());
			actualTargets.add(new ExpectedTarget(
					target.getContainingFile().getVirtualFile(),
					target.getTextOffset()
			));
		}
		java.util.Comparator<ExpectedTarget> comparator = java.util.Comparator
				.comparing((ExpectedTarget target) -> target.file.getPath())
				.thenComparingInt(target -> target.offset);
		actualTargets.sort(comparator);
		List<ExpectedTarget> sortedExpectedTargets =
				new ArrayList<>(expectedTargets);
		sortedExpectedTargets.sort(comparator);
		assertEquals(
				"Неверные targets Ctrl+Click для offset=" + clickOffset,
				sortedExpectedTargets,
				actualTargets
		);
	}

	private record ExpectedTarget(@NotNull VirtualFile file, int offset) {
	}

	private static void assertVariableRootLookupMode(
			@NotNull PsiFile file,
			@NotNull String content,
			@NotNull String occurrence,
			@NotNull P3LookupMode expectedMode
	) {
		int occurrenceOffset = content.indexOf(occurrence);
		assertTrue("Не найдено в fixture: " + occurrence, occurrenceOffset >= 0);
		P3PsiExtractor.VariableRootInfo root =
				variableRootAt(file, occurrenceOffset + 1);
		assertNotNull("Не распознан root для " + occurrence, root);
		assertEquals(expectedMode, root.getLookupMode());
	}

	private void assertVariableRoot(
			@NotNull PsiFile file,
			@NotNull String content,
			@NotNull String occurrence,
			int clickedRelativeOffset,
			@NotNull String expectedVarKey,
			int expectedStartRelativeOffset,
			int expectedEndRelativeOffset
	) {
		int occurrenceOffset = content.indexOf(occurrence);
		assertTrue("Не найдено в fixture: " + occurrence, occurrenceOffset >= 0);
		P3PsiExtractor.VariableRootInfo root =
				variableRootAt(file, occurrenceOffset + clickedRelativeOffset);
		assertNotNull("Не распознан root для " + occurrence, root);
		assertEquals(expectedVarKey, root.getVarKey());
		assertEquals(occurrenceOffset + expectedStartRelativeOffset, root.getStartOffset());
		assertEquals(occurrenceOffset + expectedEndRelativeOffset, root.getEndOffset());
	}

	private static P3PsiExtractor.VariableRootInfo variableRootAt(
			@NotNull PsiFile file,
			int offset
	) {
		PsiElement element = file.findElementAt(offset);
		assertNotNull("Нет PSI элемента в offset " + offset, element);
		return P3PsiExtractor.parseVariableRoot(element);
	}

	private @NotNull P3VariableSymbol resolveSymbol(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String varKey
	) {
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);
		P3VariableSymbol symbol = P3VariableIndex.getInstance(getProject()).resolveVariableSymbol(
				varKey,
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ,
						false
				)
		);
		assertNotNull("Resolver должен определить identity для " + varKey, symbol);
		return symbol;
	}

	private @NotNull List<P3VariableUsageService.VariableUsage> findUsages(
			@NotNull P3VariableSymbol symbol
	) {
		return P3VariableUsageService.getInstance(getProject()).findUsages(
				symbol,
				GlobalSearchScope.projectScope(getProject())
		);
	}

	private static @NotNull List<Integer> usageOffsets(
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

	private static @NotNull Set<VirtualFile> usageFiles(
			@NotNull List<P3VariableUsageService.VariableUsage> usages
	) {
		Set<VirtualFile> result = new LinkedHashSet<>();
		for (P3VariableUsageService.VariableUsage usage : usages) {
			result.add(usage.getFile());
		}
		return result;
	}

	private static @NotNull List<Integer> usageNavigationOffsets(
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

	private void assertAltF7DeclarationUsages(
			@NotNull VirtualFile expectedFile,
			int declarationOffset,
			@NotNull List<Integer> expectedOffsets
	) {
		myFixture.getEditor().getCaretModel().moveToOffset(declarationOffset);
		UsageTarget[] targets = new P3VariableUsageTargetProvider().getTargets(
				myFixture.getEditor(),
				myFixture.getFile()
		);
		assertNotNull(
				"Alt+F7 не получил declaration-target для offset="
						+ declarationOffset,
				targets
		);
		assertEquals(1, targets.length);
		assertTrue(targets[0] instanceof PsiElementUsageTarget);
		PsiElement target = ((PsiElementUsageTarget) targets[0]).getElement();
		assertNotNull(target);

		P3VariableFindUsagesHandlerFactory factory =
				new P3VariableFindUsagesHandlerFactory();
		FindUsagesHandler handler =
				factory.createFindUsagesHandler(target, false);
		assertNotNull(
				"Не создан FindUsagesHandler для declaration-target offset="
						+ declarationOffset,
				handler
		);
		List<UsageInfo> usageInfos = new ArrayList<>();
		assertTrue(handler.processElementUsages(
				target,
				usageInfos::add,
				new FindUsagesOptions(
						GlobalSearchScope.projectScope(getProject())
				)
		));
		List<Integer> actualOffsets =
				usageNavigationOffsets(usageInfos, expectedFile);
		assertEquals(expectedOffsets, actualOffsets);
		assertFalse(
				"Само объявление не должно входить в usages",
				actualOffsets.contains(declarationOffset)
		);
	}

	private final class CountingFileContent
			extends com.intellij.openapi.util.UserDataHolderBase
			implements com.intellij.util.indexing.FileContent {
		private final @NotNull VirtualFile file;
		private final @NotNull String text;
		private int textReadCount;

		private CountingFileContent(
				@NotNull VirtualFile file,
				@NotNull String text
		) {
			this.file = file;
			this.text = text;
		}

		@Override
		public byte @NotNull [] getContent() {
			return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		}

		@Override
		public @NotNull CharSequence getContentAsText() {
			textReadCount++;
			return text;
		}

		@Override
		public @NotNull PsiFile getPsiFile() {
			PsiFile psiFile = com.intellij.psi.PsiManager.getInstance(getProject())
					.findFile(file);
			assertNotNull(psiFile);
			return psiFile;
		}

		@Override
		public @NotNull com.intellij.openapi.fileTypes.FileType getFileType() {
			return file.getFileType();
		}

		@Override
		public @NotNull VirtualFile getFile() {
			return file;
		}

		@Override
		public @NotNull String getFileName() {
			return file.getName();
		}

		@Override
		public @NotNull com.intellij.openapi.project.Project getProject() {
			return x34_VariableFindUsagesParityTest.this.getProject();
		}
	}

	private void waitForIndexes() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}
}
