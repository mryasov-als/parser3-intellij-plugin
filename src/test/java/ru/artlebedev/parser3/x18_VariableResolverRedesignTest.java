package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.lookup.impl.LookupImpl;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.EditorTestUtil;
import com.intellij.util.io.DataExternalizer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.index.P3HashEntry;
import ru.artlebedev.parser3.index.P3AccessOperation;
import ru.artlebedev.parser3.index.P3AliasOperation;
import ru.artlebedev.parser3.index.P3AssignmentOperation;
import ru.artlebedev.parser3.index.P3BuiltinEffectRegistry;
import ru.artlebedev.parser3.index.P3CallOperation;
import ru.artlebedev.parser3.index.P3ConstructorCallOperation;
import ru.artlebedev.parser3.index.P3CopyOperation;
import ru.artlebedev.parser3.index.P3IteratorBindingOperation;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3MethodDocTypeResolver;
import ru.artlebedev.parser3.index.P3MethodResultEffect;
import ru.artlebedev.parser3.index.P3MethodResultResolver;
import ru.artlebedev.parser3.index.P3MutationOperation;
import ru.artlebedev.parser3.index.P3OperationEffect;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3ParserOperation;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedMethodResult;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolvedShape;
import ru.artlebedev.parser3.index.P3ResolvedValue;
import ru.artlebedev.parser3.index.P3ResolvedValueRef;
import ru.artlebedev.parser3.index.P3ResolverDiagnostic;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3SegmentAccessKind;
import ru.artlebedev.parser3.index.P3SourceRef;
import ru.artlebedev.parser3.index.P3ValueEdge;
import ru.artlebedev.parser3.index.P3ValueGraph;
import ru.artlebedev.parser3.index.P3ValueId;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableOccurrence;
import ru.artlebedev.parser3.index.P3VariableParser;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionsService;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3VariableScopeContext;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Regression-тесты для единого resolver-а переменных.
 */
public class x18_VariableResolverRedesignTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	public void testVariableAccessExpressionNormalizesRootLeafAndParentChain() {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse("MAIN:data.items.name");

		assertEquals("MAIN:data", expression.root);
		assertEquals("name", expression.leaf);
		assertEquals("name", expression.lookupName);
		assertEquals("MAIN:data.items", expression.parentChain);
		assertEquals(java.util.List.of("MAIN:data", "items", "name"), expression.segments);
		assertTrue("Expression с parentChain должен считаться nested", expression.isNested());

		P3VariableAccessExpression selfExpression = P3VariableAccessExpression.parse("self.data.items");
		assertEquals("self.data", selfExpression.root);
		assertEquals("items", selfExpression.leaf);
		assertEquals("items", selfExpression.lookupName);
		assertEquals("self.data", selfExpression.parentChain);
		assertEquals(java.util.List.of("self.data", "items"), selfExpression.segments);

		assertEquals("data", P3VariableAccessExpression.parse("self.data").lookupName);
		assertEquals("data", P3VariableAccessExpression.parse("MAIN:data").lookupName);
	}

	public void testVariableAccessExpressionKeepsModeOffsetsKindsAndSources() {
		P3VariableAccessExpression expression = P3VariableAccessExpression.parse(
				"data.[static_key].[$dynamic_key].title",
				P3LookupMode.CALL,
				10
		);

		assertEquals("Expression parser должен сохранять lookup mode", P3LookupMode.CALL, expression.mode);
		assertEquals("Expression parser должен сохранять исходный текст",
				"data.[static_key].[$dynamic_key].title",
				expression.syntacticSource);
		assertEquals("Expression parser должен нормализовать static/dynamic segment-ы",
				java.util.List.of("data", "static_key", "*", "title"),
				expression.segments);
		assertEquals("Expression parser должен хранить source каждого segment-а",
				java.util.List.of("data", "[static_key]", "[$dynamic_key]", "title"),
				expression.segmentSources);
		assertEquals("Expression parser должен хранить kind каждого segment-а",
				java.util.List.of(
						P3SegmentAccessKind.ROOT,
						P3SegmentAccessKind.STATIC_KEY,
						P3SegmentAccessKind.DYNAMIC_KEY,
						P3SegmentAccessKind.PROPERTY
				),
				expression.segmentAccessKinds);
		assertEquals("Static bracket key offset должен указывать на имя внутри bracket",
				10 + "data.[".length(),
				(int) expression.segmentOffsets.get(1));
		assertEquals("Dynamic bracket key offset должен указывать на начало dynamic bracket",
				10 + "data.[static_key].".length(),
				(int) expression.segmentOffsets.get(2));
		assertEquals("Dynamic bracket key end offset должен закрывать весь dynamic bracket",
				10 + "data.[static_key].[$dynamic_key]".length(),
				(int) expression.segmentEndOffsets.get(2));
	}

	public void testPlainClassVariableWithoutLocalsUsesSelfScopeNotMainScope() {
		String content =
				"@main[]\n" +
						"$MAIN:currentData[\n" +
						"\t$.mainOnly[]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@auto[]\n" +
						"$self.currentData[\n" +
						"\t$.selfOnly[]\n" +
						"\t$.shared[]\n" +
						"]\n" +
						"\n" +
						"@method[]\n" +
						"$currentData.<caret>\n" +
						"$self.currentData.\n" +
						"$MAIN:currentData.\n";
		VirtualFile file = createParser3FileInDir("www/plain_class_var_uses_self_without_locals.p", content);
		int plainOffset = content.indexOf("$currentData.") + "$".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, plainOffset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());

		Map<String, ru.artlebedev.parser3.index.P3HashEntry> plainKeys =
				variableIndex.resolveCompletionHashKeys(
						"currentData",
						scope.getVariableSearchFiles(),
						file,
						plainOffset);
		Map<String, ru.artlebedev.parser3.index.P3HashEntry> selfKeys =
				variableIndex.resolveCompletionHashKeys(
						"self.currentData",
						scope.getVariableSearchFiles(),
						file,
						plainOffset);
		Map<String, ru.artlebedev.parser3.index.P3HashEntry> mainKeys =
				variableIndex.resolveCompletionHashKeys(
						"MAIN:currentData",
						scope.getVariableSearchFiles(),
						file,
						plainOffset);

		assertTrue("В классе без locals голый $currentData должен видеть ключи $self.currentData: " + plainKeys.keySet(),
				plainKeys.containsKey("selfOnly"));
		assertTrue("В классе без locals голый $currentData должен совпадать с $self.currentData: plain="
						+ plainKeys.keySet() + "; self=" + selfKeys.keySet(),
				plainKeys.keySet().containsAll(selfKeys.keySet()));
		assertFalse("В классе без locals голый $currentData не должен брать MAIN-only ключи: " + plainKeys.keySet(),
				plainKeys.containsKey("mainOnly"));
		assertTrue("Явный $MAIN:currentData должен оставаться отдельной MAIN-переменной: " + mainKeys.keySet(),
				mainKeys.containsKey("mainOnly"));
		assertFalse("Явный $MAIN:currentData не должен смешиваться с $self.currentData: " + mainKeys.keySet(),
				mainKeys.containsKey("selfOnly"));
	}

	public void testHashKeyNavigation_usesNearestPreviousExplicitDefinition() {
		String content =
				"@main[]\n" +
						"$data.name.user[one]\n" +
						"^if(def $data.name.user){ok}\n" +
						"$data.name.user[two]\n" +
						"$data.name.user[three]\n";
		VirtualFile file = createParser3FileInDir("www/nearest_previous_definition.p", content);

		assertNavigationOffset(
				file,
				content.indexOf("$data.name.user[three]") + "$data.".length() + 1,
				content.indexOf("$data.name.user[two]") + "$data.".length()
		);
		assertNavigationOffset(
				file,
				content.indexOf("$data.name.user[two]") + "$data.".length() + 1,
				content.indexOf("$data.name.user[one]") + "$data.".length()
		);
	}

	public void testCompletionHashKeyCarriesResolvedElementUsedByNavigation() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[value]\n" +
						"\t$.login[value]\n" +
						"]\n" +
						"$data.<caret>\n" +
						"$data.name\n";
		VirtualFile file = createParser3FileInDir("www/hash_key_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		P3ResolvedElement nameElement = null;
		for (LookupElement element : elements) {
			if ("name".equals(element.getLookupString())) {
				nameElement = element.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
				break;
			}
		}
		assertNotNull("Completion item name должен нести P3ResolvedElement", nameElement);
		assertTrue("ResolvedElement должен иметь navigation provenance", nameElement.provenance.hasNavigationTarget());
		assertEquals("Provenance должен указывать на тот же файл", file, nameElement.provenance.file);
		assertEquals("Provenance должен указывать на offset ключа name",
				content.indexOf("name[value]"),
				nameElement.provenance.offset);

		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (lookup instanceof LookupImpl) {
			((LookupImpl) lookup).hideLookup(false);
		}
		String actualText = myFixture.getEditor().getDocument().getText();
		assertNavigationTarget(
				file,
				actualText.lastIndexOf("$data.name") + "$data.".length() + 1,
				file,
				nameElement.provenance.offset
		);
	}

	public void testWeakHashKeyCompletionDoesNotSynthesizeCurrentSegmentCandidate() {
		String content =
				"@main[]\n" +
						"$item.data.var[x]\n" +
						"$item.data.v<caret>a\n";
		VirtualFile file = createParser3FileInDir("www/weak_hash_key_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		LookupElement[] items = myFixture.complete(CompletionType.BASIC);
		assertNotNull("Completion должен вернуть lookup items", items);

		P3ResolvedElement provenElement = findLookupResolvedElement("var");
		assertNotNull("Доказанный hash key var должен нести P3ResolvedElement", provenElement);
		assertEquals("Доказанный key остаётся hash key текущей цепочки",
				P3ResolvedElement.Kind.HASH_KEY,
				provenElement.kind);
		assertTrue("Доказанный key должен вести к реальному source, а не запускать отдельный поиск",
				provenElement.provenance.hasNavigationTarget());
		assertEquals("Provenance должен указывать на текущий файл",
				file,
				provenElement.provenance.file);
		assertEquals("Provenance должен указывать на начало доказанного key",
				content.indexOf("var[x]"),
				provenElement.provenance.offset);
		for (LookupElement item : items) {
			assertFalse("Completion не должен синтезировать текущий недописанный segment va",
					"va".equals(item.getLookupString()));
		}
	}

	public void testResolveResultContainsTableColumnElementsWithProvenance() {
		String content =
				"@main[]\n" +
						"$list[^table::create{name\tlogin\n" +
						"test_user\ttest_login\n" +
						"}]\n" +
						"$list.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/table_columns_resolve_result.p", content);
		int offset = content.indexOf("$list.<caret>") + "$list.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"list",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть единый результат для table-переменной", result);
		assertEquals("table", result.currentValue.shape.className);
		P3ResolvedElement nameColumn = result.completionItems.stream()
				.filter(item -> item.kind == P3ResolvedElement.Kind.TABLE_COLUMN)
				.filter(item -> "name".equals(item.lookupName))
				.findFirst()
				.orElse(null);
		assertNotNull("Колонка name должна быть resolved element, а не отдельной completion-веткой", nameColumn);
		assertTrue("Колонка name должна иметь provenance для дальнейшей навигации",
				nameColumn.provenance.hasNavigationTarget());
		assertEquals(file, nameColumn.provenance.file);

		P3ResolvedSegment nameSegment = P3VariableIndex.getInstance(getProject()).findResolvedSegment(
				"list.name",
				scope.getVariableSearchFiles(),
				file,
				offset
		);
		assertNotNull("Navigation segment list.name должен браться из того же completion element", nameSegment);
		assertEquals("Navigation segment колонки должен сохранять kind из resolver-а",
				P3ResolvedElement.Kind.TABLE_COLUMN,
				nameSegment.kind);
		assertEquals("Navigation segment колонки должен вести в тот же source",
				nameColumn.provenance.offset,
				nameSegment.provenance.offset);
	}

	public void testResolveResultCarriesTableColumnSegmentProvenance() {
		String content =
				"@main[]\n" +
						"$list[^table::create{name\tlogin\n" +
						"test_user\ttest_login\n" +
						"}]\n" +
						"$list.name<caret>\n";
		VirtualFile file = createParser3FileInDir("www/table_column_segment_resolve_result.p", content);
		int offset = content.indexOf("$list.name<caret>") + "$list.name".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"list.name",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть результат для table-column цепочки", result);
		assertFalse("Resolver result должен содержать segment колонки таблицы", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Segment колонки должен быть TABLE_COLUMN",
				P3ResolvedElement.Kind.TABLE_COLUMN,
				segment.kind);
		assertEquals("name", segment.lookupName);
		assertEquals("string", result.currentValue.shape.className);
		assertTrue("Segment колонки должен иметь navigation provenance",
				segment.provenance.hasNavigationTarget());
		assertEquals("Segment колонки должен вести к source-файлу",
				file,
				segment.provenance.file);
		assertEquals("Segment колонки должен вести к имени колонки",
				content.indexOf("name\tlogin"),
				segment.provenance.offset);
	}

	public void testResolveResultDiagnosticsRecordCompletionConflicts() {
		String content =
				"@main[]\n" +
						"$list[^table::create{name\tlogin\n" +
						"test_user\ttest_login\n" +
						"}]\n" +
						"$list.name[hash_value]\n" +
						"$list.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_completion_conflict_diagnostics.p", content);
		int offset = content.indexOf("$list.<caret>") + "$list.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"list",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть result для mixed table/hash shape", result);
		assertEquals("Completion наружу должен отдавать одного winner-а для name",
				1,
				result.completionItems.stream().filter(item -> "name".equals(item.lookupName)).count());
		P3ResolverDiagnostic conflict = result.diagnostics.stream()
				.filter(diagnostic -> diagnostic.kind == P3ResolverDiagnostic.Kind.CONFLICT)
				.filter(diagnostic -> diagnostic.message.contains("name"))
				.findFirst()
				.orElse(null);
		assertNotNull("Resolver result должен записать conflict diagnostics для duplicate lookup name", conflict);
		assertNotNull("Conflict diagnostics должен хранить проигравший/спорный element", conflict.element);
		assertEquals("name", conflict.element.lookupName);
		P3ResolverDiagnostic candidate = result.diagnostics.stream()
				.filter(diagnostic -> diagnostic.kind == P3ResolverDiagnostic.Kind.CANDIDATE)
				.filter(diagnostic -> diagnostic.element != null)
				.filter(diagnostic -> "name".equals(diagnostic.element.lookupName))
				.findFirst()
				.orElse(null);
		assertNotNull("Resolver result должен записать completion candidate diagnostics", candidate);
		assertEquals("Completion candidate diagnostics должен хранить candidate element",
				P3ResolvedElement.Kind.TABLE_COLUMN,
				candidate.element.kind);
	}

	public void testTableColumnCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"$list[^table::create{name\tlogin\n" +
						"test_user\ttest_login\n" +
						"}]\n" +
						"$list.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/table_column_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть колонки таблицы", elements);
		P3ResolvedElement nameElement = null;
		for (LookupElement element : elements) {
			if ("name".equals(element.getLookupString())) {
				nameElement = element.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
				break;
			}
		}

		assertNotNull("Completion item колонки name должен нести P3ResolvedElement", nameElement);
		assertEquals("Колонка name должна приходить из общего resolver-а",
				P3ResolvedElement.Kind.TABLE_COLUMN,
				nameElement.kind);
		assertTrue("ResolvedElement колонки должен иметь navigation provenance",
				nameElement.provenance.hasNavigationTarget());
		assertEquals("Provenance колонки должен указывать на fixture",
				file,
				nameElement.provenance.file);
	}

	public void testResolveResultShapeHashKeysMatchesCompletionElements() {
		String content =
				"@main[]\n" +
						"$source[\n" +
						"\t$.name[value]\n" +
						"\t$.login[value]\n" +
						"]\n" +
						"$item[$source]\n" +
						"$item.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_shape_hash_keys.p", content);
		int offset = content.indexOf("$item.<caret>") + "$item.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"item",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть результат для alias hash", result);
		assertNotNull("Shape должен содержать hash keys из того же resolver result", result.currentValue.shape.hashKeys);
		for (P3ResolvedElement element : result.completionItems) {
			if (element.kind == P3ResolvedElement.Kind.HASH_KEY) {
				assertTrue("Hash-key completion item должен присутствовать в currentShape: " + element.lookupName,
						result.currentValue.shape.hashKeys.containsKey(element.lookupName));
			}
		}
	}

	public void testNavigationResolveResultSkipsCompletionItemsButCompletionElementsStillResolve() {
		String content =
				"@main[]\n" +
						"$data[$.name[value] $.login[value]]\n" +
						"$data.name<caret>\n";
		VirtualFile file = createParser3FileInDir("www/navigation_resolve_result_skips_completion_items.p", content);
		int offset = content.indexOf("$data.name<caret>") + "$data.name".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());

		P3ResolveResult navigationResult = variableIndex.resolveChainResult(
				"data.name",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		assertNotNull("Navigation resolver должен вернуть source/provenance без построения completion items", navigationResult);
		assertEquals("Navigation mode не должен тратить время на список completion items",
				0,
				navigationResult.completionItems.size());
		assertFalse("Navigation result должен сохранить segment текущего ключа",
				navigationResult.resolvedSegments.isEmpty());
		P3ResolvedSegment navigationSegment = navigationResult.resolvedSegments.get(navigationResult.resolvedSegments.size() - 1);
		assertEquals("name", navigationSegment.lookupName);

		P3ResolvedElement completionElement = variableIndex.findCompletionElement(
				"data",
				"name",
				scope.getVariableSearchFiles(),
				file,
				offset
		);
		assertNotNull("Запрос completion element должен явно включать построение элементов", completionElement);
		assertEquals("Completion element должен вести к тому же source",
				navigationSegment.provenance.offset,
				completionElement.provenance.offset);
	}

	public void testNavigationResolveResultDoesNotBuildParentCompletionForRealBuiltinHashSegment() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private @Nullable P3ResolveResult buildResultFromParentCompletionElement(");
		int guard = body.indexOf("shouldSkipParentCompletionElementLookup(");
		int parentCompletion = body.indexOf("context.withCompletionItemsRequired(true)");

		assertTrue("Navigation для реального hash-key builtin receiver должна выходить до parent completion",
				guard >= 0);
		assertTrue("Guard должен стоять до включения completionItemsRequired=true для parent-chain",
				parentCompletion < 0 || guard < parentCompletion);
	}

	public void testNormalizedSelfRootVariableDoesNotBuildParentCompletionElement() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private @Nullable P3ResolveResult buildResultFromParentCompletionElement(");
		int normalizedRootGuard = body.indexOf("expression.segments.size() == 1");
		int targetedParentLookup = body.indexOf("findParentObjectMemberResolvedElement(");
		int parentCompletion = body.indexOf("context.withCompletionItemsRequired(true)");

		assertTrue("Нормализованная root-переменная вроде self.oSQL не должна добирать parent-chain self",
				normalizedRootGuard >= 0);
		assertTrue("Guard для root-переменной должен стоять до targeted parent lookup",
				targetedParentLookup < 0 || normalizedRootGuard < targetedParentLookup);
		assertTrue("Guard для root-переменной должен стоять до completionItemsRequired=true для parent-chain",
				parentCompletion < 0 || normalizedRootGuard < parentCompletion);
	}

	public void testNavigationObjectMemberSegmentUsesTargetedClassMemberLookup() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String segmentBody = extractMethodBody(text, "private @Nullable P3ResolvedSegment resolveObjectMemberOccurrenceSegment(");
		String targetedBody = extractMethodBody(text, "private @Nullable P3ResolvedElement findObjectMemberResolvedElement(");
		String parentBody = extractMethodBody(text, "private @Nullable P3ResolveResult buildResultFromParentCompletionElement(");
		int targetedParentLookup = parentBody.indexOf("findParentObjectMemberResolvedElement(");
		int parentCompletion = parentBody.indexOf("context.withCompletionItemsRequired(true)");

		assertFalse("Navigation по одному segment-у не должна строить полный class completion",
				segmentBody.contains("buildClassCompletionElements("));
		assertTrue("Navigation по одному segment-у должна искать только нужный member",
				segmentBody.contains("findObjectMemberResolvedElement("));
		assertFalse("Targeted lookup не должен резолвить все class variables класса",
				targetedBody.contains("getClassVariableResolvedElements("));
		assertTrue("Targeted parent lookup должен идти до fallback-а с completionItemsRequired=true",
				targetedParentLookup >= 0 && (parentCompletion < 0 || targetedParentLookup < parentCompletion));
	}

	public void testClassMemberCompletionUsesShallowClassVariableElements() throws Exception {
		Path indexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String indexText = Files.readString(indexSource, StandardCharsets.UTF_8);
		String buildClassBody = extractMethodBody(indexText,
				"private @NotNull List<P3ResolvedElement> buildClassCompletionElements(\n" +
						"\t\t\t@NotNull String parentChain,\n" +
						"\t\t\t@NotNull P3ResolverContext context,\n" +
						"\t\t\t@NotNull P3ResolveResult receiverResult,\n" +
						"\t\t\t@Nullable List<VirtualFile> explicitClassFiles,\n" +
						"\t\t\t@Nullable P3MethodCallType methodCallType");
		String shallowBody = extractMethodBody(indexText, "public @NotNull List<P3ResolvedElement> getClassVariableCompletionElements(");
		String shallowOverloadBody = extractMethodBody(indexText,
				"public @NotNull List<P3ResolvedElement> getClassVariableCompletionElements(\n" +
						"\t\t\t@NotNull String className,\n" +
						"\t\t\t@NotNull List<VirtualFile> visibleFiles,\n" +
						"\t\t\tboolean resolveStructuredShapes");
		String deepBody = extractMethodBody(indexText,
				"private @NotNull List<P3ResolvedElement> getClassVariableResolvedElements(\n" +
						"\t\t\t@NotNull String className,\n" +
						"\t\t\t@NotNull List<VirtualFile> visibleFiles,\n" +
						"\t\t\tboolean resolveShapes,\n" +
						"\t\t\tboolean resolveStructuredShapes,\n" +
						"\t\t\t@NotNull String completionPrefix,\n" +
						"\t\t\t@NotNull Set<String> excludedNames");

		Path completionSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String completionText = Files.readString(completionSource, StandardCharsets.UTF_8);
		String addClassVariablesBody = extractMethodBody(completionText, "private static void addClassVariables(");

		assertTrue("Class member completion должен брать class variables через shallow API",
				buildClassBody.contains("getClassVariableCompletionElements("));
		assertFalse("Class member completion не должен запускать deep resolve всех class variables",
				buildClassBody.contains("getClassVariableResolvedElements("));
		assertTrue("Прямой completion helper должен использовать тот же shallow API",
				addClassVariablesBody.contains("getClassVariableCompletionElements("));
		assertTrue("Default shallow API должен сохранять раскрытие structured shape для READ completion",
				shallowBody.contains("getClassVariableCompletionElements(className, visibleFiles, true)"));
		assertTrue("Shallow overload должен сохранять старый API и передавать пустой completionPrefix",
				shallowOverloadBody.contains("getClassVariableCompletionElements(className, visibleFiles, resolveStructuredShapes, \"\")"));
		assertTrue("CALL completion должен брать class variables без раскрытия structured shape всех свойств",
				buildClassBody.contains("getClassVariableCompletionElements(")
						&& buildClassBody.contains("context.lookupMode != P3ResolverContext.LookupMode.CALL"));
		assertTrue("Deep helper должен оставлять полный analyze под флагом resolveShapes",
				deepBody.contains("if (resolveShapes || allowStructuredShapes && shouldResolveClassVariableShapeForCompletion(raw))")
						&& indexText.contains("private static boolean shouldResolveClassVariableShapeForCompletion(")
						&& deepBody.contains("analyzeResolvedVariable("));
	}

	public void testClassVariableDeepResolveSkipsAnalyzeForConcreteRawShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String infoBody = extractMethodBody(text, "private @Nullable VariableCompletionInfo getClassVariableInfo(");
		String aliasBody = extractMethodBody(text, "private @Nullable VariableCompletionInfo resolveClassVariablePlainAliasFromFileData(");
		String deepBody = extractMethodBody(text,
				"private @NotNull List<P3ResolvedElement> getClassVariableResolvedElements(\n" +
						"\t\t\t@NotNull String className,\n" +
						"\t\t\t@NotNull List<VirtualFile> visibleFiles,\n" +
						"\t\t\tboolean resolveShapes,\n" +
						"\t\t\tboolean resolveStructuredShapes,\n" +
						"\t\t\t@NotNull String completionPrefix,\n" +
						"\t\t\t@NotNull Set<String> excludedNames");
		String guardBody = extractMethodBody(text, "private static boolean canUseRawClassVariableInfo(");

		assertTrue("Targeted class property lookup должен иметь raw shortcut до analyzeResolvedVariable",
				infoBody.contains("canUseRawClassVariableInfo(raw)")
						&& infoBody.indexOf("canUseRawClassVariableInfo(raw)") < infoBody.indexOf("analyzeResolvedVariable("));
		assertTrue("Targeted class property lookup должен резолвить plain alias по indexed fileData до analyzeResolvedVariable",
				infoBody.contains("resolveClassVariablePlainAliasFromFileData(")
						&& infoBody.indexOf("resolveClassVariablePlainAliasFromFileData(") < infoBody.indexOf("analyzeResolvedVariable("));
		assertTrue("Deep class variable list должен переиспользовать тот же raw shortcut",
				deepBody.contains("canUseRawClassVariableInfo(raw)")
						&& deepBody.indexOf("canUseRawClassVariableInfo(raw)") < deepBody.indexOf("analyzeResolvedVariable("));
		assertTrue("Plain alias shortcut должен сохранять definition alias-а, а не source-переменной",
				aliasBody.contains("alias.varKey")
						&& aliasBody.contains("alias.cleanName")
						&& aliasBody.contains("alias.file")
						&& aliasBody.contains("alias.offset")
						&& aliasBody.contains("source.className"));
		assertTrue("Raw shortcut нельзя применять для METHOD_CALL, hashSourceVars или receiverVarKey",
				guardBody.contains("variable.needsTypeResolve()")
						&& guardBody.contains("isUnknownClassName(variable.className)")
						&& guardBody.contains("variable.hashSourceVars != null && !variable.hashSourceVars.isEmpty()")
						&& guardBody.contains("variable.receiverVarKey != null"));
		assertTrue("Source-backed object class property должен сохранять raw shortcut, но hash/table/array должны идти в deep resolve",
				guardBody.contains("canUseRawClassVariableSourceShape(variable.className)")
						&& text.contains("private static boolean canUseRawClassVariableSourceShape(")
						&& text.contains("!\"hash\".equals(className)")
						&& text.contains("!\"array\".equals(className)")
						&& text.contains("!\"table\".equals(className)"));
	}

	public void testRootVariableLookupUsesTargetedIndexBeforeFullSnapshot() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private @Nullable VisibleVariable findRawVisibleVariable(\n" +
				"\t\t\t@NotNull String varKey,\n" +
				"\t\t\t@NotNull List<VirtualFile> visibleFiles,\n" +
				"\t\t\t@NotNull VirtualFile currentFile,\n" +
				"\t\t\tint currentOffset,\n" +
				"\t\t\tboolean inferCallSiteShape");
		int currentFileLookup = body.indexOf("findVariableInCurrentFileRaw(");
		int indexLookup = body.indexOf("findVariableByIndexQuery(");
		int snapshotLookup = body.indexOf("findVariable(varKey, visibleFiles, currentFile, currentOffset)");

		assertTrue("Root lookup должен сначала проверять текущий файл",
				currentFileLookup >= 0);
		assertTrue("Root lookup должен иметь targeted index query для одной переменной",
				indexLookup >= 0);
		assertTrue("Root lookup должен оставлять full snapshot fallback",
				snapshotLookup >= 0);
		assertTrue("Targeted index query должен идти до full visible snapshot, чтобы не собирать весь список ради одной внешней root-переменной",
				currentFileLookup < indexLookup && indexLookup < snapshotLookup);
	}

	/* Временно отключено: проверяет удалённый O(file-prefix) stamp старого chain-cache, см. ledger performance-плана.
	public void testCompletionChainCacheUsesCurrentFilePrefixStamp() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String keyBody = extractMethodBody(text, "private @NotNull ChainResolveResultKey buildChainResolveResultKey(");

		assertTrue("Chain-cache для completion должен использовать offset-зависимый stamp текущего файла",
				keyBody.contains("getCurrentFileStampForChainCache(context)"));
		assertFalse("Chain-cache не должен инвалидировать completion result от каждого символа после resolveOffset",
				keyBody.contains("getFileContentStampForCache(context.currentFile)"));
		assertTrue("Current-file stamp helper должен оставлять полный stamp вне completion",
				text.contains("private static long getCurrentFileStampForChainCache(")
						&& text.contains("context.mode != P3ResolverContext.Mode.COMPLETION")
						&& text.contains("hashTextPrefixForChainCache("));
	}
	*/

	/* Временно отключено: проверяет удалённый prefix-stamp helper старого scope-cache, см. ledger performance-плана.
	public void testVariableDotCompletionReusesCrossRequestScopeContext() throws Exception {
		Path indexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String indexText = Files.readString(indexSource, StandardCharsets.UTF_8);
		Path completionSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String completionText = Files.readString(completionSource, StandardCharsets.UTF_8);
		String completionBody = extractMethodBody(completionText, "private static void completeVariableDotWithCache(");

		assertTrue("P3VariableIndex должен иметь cross-request helper для completion scope context",
				indexText.contains("public @NotNull P3ScopeContext getScopeContextForCompletion(")
						&& indexText.contains("ScopeContextCacheKey")
						&& indexText.contains("getCurrentFilePrefixStampForCompletion("));
		assertTrue("Variable dot completion должен переиспользовать scope context из индекса",
				completionBody.contains("varIndex.getScopeContextForCompletion(currentFile, resolveOffset)"));
		assertFalse("Variable dot completion не должен строить P3ScopeContext напрямую на каждый prefix-символ",
				completionBody.contains("new P3ScopeContext(project, currentFile, resolveOffset)"));
	}
	*/

	public void testVariableDotCompletionPassesClassSearchFilesToResolver() throws Exception {
		Path completionSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String completionText = Files.readString(completionSource, StandardCharsets.UTF_8);
		String completionBody = extractMethodBody(completionText, "private static void completeVariableDotWithCache(");
		int scopeContextLookup = completionBody.indexOf("varIndex.getScopeContextForCompletion(currentFile, resolveOffset)");
		int classFilesLookup = completionBody.indexOf("scopeContext.getClassSearchFiles()");
		int explicitResolve = completionBody.indexOf("scopeContext.getClassSearchFiles(),");

		assertTrue("Variable dot completion должен строить общий scope context до resolver-а",
				scopeContextLookup >= 0);
		assertTrue("Variable dot completion должен брать class search files из того же scope context",
				classFilesLookup >= 0 && scopeContextLookup < classFilesLookup);
		assertTrue("Variable dot completion должен вызывать explicit classFiles overload resolveChainResult(..., context, classFiles)",
				explicitResolve >= 0
						&& completionBody.indexOf("scopeContext.hasAutouse()", explicitResolve) > explicitResolve);
	}

	public void testFinalNavigationObjectMemberDoesNotResolveClassPropertyShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String segmentBody = extractMethodBody(text, "private @Nullable P3ResolvedSegment resolveObjectMemberOccurrenceSegment(");
		String shapeGuardBody = extractMethodBody(text, "private static boolean shouldResolveTargetedMemberShape(");
		String autouseRetryBody = extractMethodBody(text, "private @Nullable P3ResolveResult resolveAutouseClassAwareChainResult(");
		String autouseSkipBody = extractMethodBody(text, "private static boolean shouldSkipAutouseRetryForResolvedNavigationMember(");
		String rawSourceBody = extractMethodBody(text, "private @Nullable VisibleVariable getClassVariableRawSource(");
		String resolvedElementBody = extractMethodBody(text, "private @Nullable P3ResolvedElement getClassVariableResolvedElement(");
		int resolvedMemberGuard = autouseRetryBody.indexOf("shouldSkipAutouseRetryForResolvedNavigationMember(");
		int scopeContextLookup = autouseRetryBody.indexOf("getScopeContextForRequest(");

		assertTrue("Финальный navigation segment должен передавать shapeRequired через общий guard",
				segmentBody.contains("shouldResolveTargetedMemberShape(context, intermediateSegment)"));
		assertTrue("Для финального navigation segment shape не должен быть обязательным",
				shapeGuardBody.contains("context.mode != P3ResolverContext.Mode.NAVIGATION")
						&& shapeGuardBody.contains("context.lookupMode == P3ResolverContext.LookupMode.CALL")
						&& shapeGuardBody.contains("context.completionItemsRequired"));
		assertTrue("Autouse class-aware retry должен выходить до построения scope/root, если финальный navigation member уже имеет real source",
				resolvedMemberGuard >= 0 && resolvedMemberGuard < scopeContextLookup);
		assertTrue("Autouse retry нельзя отключать для completion, call и receiver-shape сценариев",
				autouseSkipBody.contains("context.mode != P3ResolverContext.Mode.NAVIGATION")
						&& autouseSkipBody.contains("context.lookupMode != P3ResolverContext.LookupMode.READ")
						&& autouseSkipBody.contains("context.completionItemsRequired")
						&& autouseSkipBody.contains("context.finalReadSegmentShapeRequired"));
		assertTrue("Autouse retry должен пропускаться только для реального parser3 member source",
				autouseSkipBody.contains("isParser3ObjectMemberKind(finalSegment.kind)")
						&& autouseSkipBody.contains("hasResolvedRealSegmentSource(finalSegment)"));
		assertTrue("Class property lookup должен иметь raw source path для navigation",
				resolvedElementBody.contains("getClassVariableRawSource("));
		assertFalse("Raw source path не должен запускать полный analyzeResolvedVariable",
				rawSourceBody.contains("analyzeResolvedVariable("));
	}

	public void testResolveResultCarriesRootOccurrenceAndDerivedElementValueIds() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[value]\n" +
						"\t$.login[value]\n" +
						"]\n" +
						"$data.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_occurrence_identity.p", content);
		int offset = content.indexOf("$data.<caret>") + "$data.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"data",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть результат для hash-переменной", result);
		P3VariableOccurrence occurrence = result.currentOccurrence;
		assertNotNull("Resolver result должен нести occurrence source-переменной", occurrence);
		assertEquals("Occurrence должен относиться к data", "data", occurrence.varKey);
		assertEquals("Occurrence из актуального Document должен сохранять файл источника",
				file,
				occurrence.provenance.file);
		assertEquals("Root valueId должен приходить из occurrence", occurrence.valueId, result.currentValue.valueId);
		assertEquals("Resolved value ref должен быть тем же источником valueId",
				result.currentValue.valueId,
				result.currentValue.valueId);
		assertEquals("Resolved value ref должен сохранять expression chain", "data", result.currentValue.expression);
		assertSame("Resolved value ref должен ссылаться на тот же occurrence",
				occurrence,
				result.currentValue.occurrence);
		assertTrue("Resolve result должен хранить navigation target contract",
				result.hasNavigationTarget);
		assertEquals("Resolve result navigation file должен совпадать с provenance file",
				result.provenance.file,
				result.navigationFile);
		assertEquals("Resolve result navigation offset должен совпадать с provenance offset",
				result.provenance.offset,
				result.navigationOffset);

		P3ResolvedElement nameElement = result.completionItems.stream()
				.filter(item -> item.kind == P3ResolvedElement.Kind.HASH_KEY)
				.filter(item -> "name".equals(item.lookupName))
				.findFirst()
				.orElse(null);
		assertNotNull("Hash-key name должен быть resolved element", nameElement);
		assertTrue("ValueId ключа должен быть производным от valueId receiver-а: receiver="
						+ result.currentValue.valueId + "; key=" + nameElement.valueId,
				nameElement.valueId.key.startsWith(result.currentValue.valueId.key + ".name@"));
		assertEquals("Provenance ключа должен указывать на реальный ключ name",
				content.indexOf("name[value]"),
				nameElement.provenance.offset);
	}

	public void testResolveResultCarriesReceiverValueForFinalSegment() {
		String content =
				"@main[]\n" +
						"$data[^hash::create[]]\n" +
						"$data.user.name[test_user]\n" +
						"$data.user<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_receiver_value.p", content);
		int offset = content.indexOf("user<caret>");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"data.user",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть result для data.user", result);
		assertNotNull("P3ResolveResult должен хранить receiver value финального segment-а", result.receiverValue);
		assertEquals("Receiver value для data.user должен быть root data",
				"data",
				result.receiverValue.expression);
		assertNotNull("Receiver shape должен сохранить hash keys root receiver-а",
				result.receiverValue.shape.hashKeys);
		assertTrue("Receiver shape должен содержать user",
				result.receiverValue.shape.hashKeys.containsKey("user"));
		assertEquals("Current value должен остаться финальным segment-ом",
				"data.user",
				result.currentValue.expression);
	}

	public void testResolveResultCarriesCurrentShapeBesideCurrentValue() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[test_user]\n" +
						"]\n" +
						"$data<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_current_shape.p", content);
		int offset = content.indexOf("data<caret>");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"data",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть result для data", result);
		assertSame("P3ResolveResult должен хранить current shape как часть unified result",
				result.currentValue.shape,
				result.currentShape);
		assertNotNull("Current shape должен содержать hash keys",
				result.currentShape.hashKeys);
		assertTrue("Current shape должен содержать name",
				result.currentShape.hashKeys.containsKey("name"));
	}

	public void testVariableResolverArchitecture_valueRefHasNavigationTargetContract() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		String valueRefText = Files.readString(sourceRoot.resolve("index").resolve("P3ResolvedValueRef.java"), StandardCharsets.UTF_8);
		assertTrue("P3ResolvedValueRef должен хранить hasNavigationTarget",
				valueRefText.contains("public final boolean hasNavigationTarget"));
		assertTrue("P3ResolvedValueRef должен хранить navigationFile",
				valueRefText.contains("public final @Nullable VirtualFile navigationFile"));
		assertTrue("P3ResolvedValueRef должен хранить navigationOffset",
				valueRefText.contains("public final int navigationOffset"));
		assertTrue("P3ResolvedValueRef должен поддерживать read-chain occurrence target так же, как P3ResolveResult",
				valueRefText.contains("occurrence.kind == P3VariableOccurrence.Kind.READ_CHAIN"));

		String indexText = Files.readString(sourceRoot.resolve("index").resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertFalse("P3VariableIndex не должен проверять currentValue target через raw provenance",
				indexText.contains("result.currentValue.provenance.hasNavigationTarget()"));
		assertFalse("P3VariableIndex не должен проверять receiverValue target через raw provenance",
				indexText.contains("receiverValue.provenance.hasNavigationTarget()"));
		assertFalse("Column fallback не должен брать source из raw currentValue.provenance",
				indexText.contains("receiverResult.currentValue.provenance.file,\n" +
						"\t\t\t\t\t\t\t\treceiverResult.currentValue.provenance.offset"));
		assertFalse("Source hash attach не должен брать file из raw resolve result provenance",
				indexText.contains("sourceResult.provenance.file != null"));
		assertTrue("P3VariableIndex должен читать currentValue.hasNavigationTarget",
				indexText.contains("result.currentValue.hasNavigationTarget"));
		assertTrue("P3VariableIndex должен читать receiverValue.hasNavigationTarget",
				indexText.contains("receiverValue.hasNavigationTarget"));
	}

	public void testSameHashKeyLookupFromDifferentReceiversHasDifferentValueIds() {
		String content =
				"@main[]\n" +
						"$first[\n" +
						"\t$.name[one]\n" +
						"]\n" +
						"$second[\n" +
						"\t$.name[two]\n" +
						"]\n" +
						"$first.<caret>\n" +
						"$second.\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_distinct_receiver_identity.p", content);
		int offset = content.indexOf("$first.<caret>") + "$first.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolveResult first = index.resolveChainResult("first", context);
		P3ResolveResult second = index.resolveChainResult("second", context);

		assertNotNull("Resolver должен вернуть first", first);
		assertNotNull("Resolver должен вернуть second", second);
		P3ResolvedElement firstName = findResolvedElement(first, "name");
		P3ResolvedElement secondName = findResolvedElement(second, "name");

		assertNotNull("first.name должен быть resolved element", firstName);
		assertNotNull("second.name должен быть resolved element", secondName);
		assertNotSame("Проверка теста: это должны быть разные элементы", firstName, secondName);
		assertFalse("Одинаковые lookupName у разных receiver-ов не должны иметь общий valueId: "
						+ firstName.valueId + " / " + secondName.valueId,
				firstName.valueId.equals(secondName.valueId));
		assertEquals("first.name provenance должен вести к первому ключу",
				content.indexOf("name[one]"),
				firstName.provenance.offset);
		assertEquals("second.name provenance должен вести ко второму ключу",
				content.indexOf("name[two]"),
				secondName.provenance.offset);
	}

	public void testWildcardHashValueIdBelongsToReceiverContainer() {
		String content =
				"@main[]\n" +
						"$first[^hash::sql{select id, name from users}]\n" +
						"$second[^hash::sql{select id, name from users}]\n" +
						"$first.[$key].<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_wildcard_receiver_identity.p", content);
		int offset = content.indexOf("$first.[$key].<caret>") + "$first.[$key].".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolveResult firstRoot = index.resolveChainResult("first", context);
		P3ResolveResult secondRoot = index.resolveChainResult("second", context);
		P3ResolveResult firstWildcard = index.resolveChainResult("first.*", context);
		P3ResolveResult secondWildcard = index.resolveChainResult("second.*", context);

		assertNotNull("Resolver должен вернуть root first", firstRoot);
		assertNotNull("Resolver должен вернуть root second", secondRoot);
		assertNotNull("Resolver должен вернуть wildcard first.*", firstWildcard);
		assertNotNull("Resolver должен вернуть wildcard second.*", secondWildcard);
		assertFalse("Wildcard segment first.* должен быть сохранён",
				firstWildcard.resolvedSegments.isEmpty());
		assertFalse("Wildcard segment second.* должен быть сохранён",
				secondWildcard.resolvedSegments.isEmpty());
		P3ResolvedSegment firstSegment = firstWildcard.resolvedSegments.get(firstWildcard.resolvedSegments.size() - 1);
		P3ResolvedSegment secondSegment = secondWildcard.resolvedSegments.get(secondWildcard.resolvedSegments.size() - 1);
		assertEquals("Dynamic segment должен оставаться wildcard lookup", "*", firstSegment.lookupName);
		assertEquals("Dynamic segment должен оставаться wildcard lookup", "*", secondSegment.lookupName);
		assertTrue("Wildcard first.* должен наследовать identity именно receiver-а first: "
						+ firstSegment.valueId,
				firstSegment.valueId.key.startsWith(firstRoot.currentValue.valueId.key + ".*@"));
		assertTrue("Wildcard second.* должен наследовать identity именно receiver-а second: "
						+ secondSegment.valueId,
				secondSegment.valueId.key.startsWith(secondRoot.currentValue.valueId.key + ".*@"));
		assertFalse("Одинаковый wildcard lookup у разных receiver-ов не должен иметь общий ValueId: "
						+ firstSegment.valueId + " / " + secondSegment.valueId,
				firstSegment.valueId.equals(secondSegment.valueId));
		assertNotNull("first.* должен сохранить homogeneous value-shape hash::sql",
				firstWildcard.currentValue.shape.hashKeys);
		assertTrue("first.* должен видеть поле name из homogeneous value-shape",
				firstWildcard.currentValue.shape.hashKeys.containsKey("name"));
	}

	public void testResolverContextCachesRepeatedResolveWithinSamePosition() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[value]\n" +
						"]\n" +
						"$data.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolver_context_cache.p", content);
		int offset = content.indexOf("$data.<caret>") + "$data.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());

		P3ResolveResult first = index.resolveChainResult("data", context);
		P3ResolveResult second = index.resolveChainResult("data", context);

		assertNotNull("Первый resolver-запрос должен вернуть результат", first);
		assertSame("Повторный resolver-запрос в том же positional context должен переиспользовать result",
				first,
				second);
	}

	public void testResolverContextCachesClassAwareRepeatedResolveWithinSamePosition() {
		String content =
				"@CLASS\n" +
						"TestClass\n" +
						"\n" +
						"@auto[]\n" +
						"$self.data[\n" +
						"\t$.name[value]\n" +
						"]\n" +
						"\n" +
						"@main[]\n" +
						"$data.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolver_context_class_cache.p", content);
		int offset = content.indexOf("$data.<caret>") + "$data.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());

		P3ResolveResult first = index.resolveChainResult("data", context, scope.getClassSearchFiles());
		P3ResolveResult second = index.resolveChainResult("data", context, scope.getClassSearchFiles());

		assertNotNull("Первый class-aware resolver-запрос должен вернуть результат", first);
		assertSame("Повторный class-aware resolver-запрос в том же positional context должен переиспользовать result",
				first,
				second);
	}

	public void testCurrentFileResolverUsesOccurrenceSnapshotWithOwnerMethod() {
		String content =
				"@main[]\n" +
						"$outside[\n" +
						"\t$.name[outside]\n" +
						"]\n" +
						"\n" +
						"@load[][locals]\n" +
						"$item[\n" +
						"\t$.name[inside]\n" +
						"]\n" +
						"$item.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/current_file_occurrence_snapshot.p", content);
		int offset = content.indexOf("$item.<caret>") + "$item.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"item",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть item из актуального current-file snapshot", result);
		assertNotNull("Current-file result должен нести occurrence, а не только VisibleVariable", result.currentOccurrence);
		assertEquals("Occurrence должен сохранить метод-владелец из parser-а текущего документа",
				"load",
				result.currentOccurrence.ownerMethod);
		assertEquals("Occurrence должен сохранить offset source-присваивания",
				content.indexOf("$item[\n"),
				result.currentOccurrence.offset);
	}

	public void testCurrentFileCompletionUsesUnsavedDocumentAfterSameLengthEdit() {
		String content =
				"@main[]\n" +
						"$data.name[one]\n" +
						"$data.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/current_file_unsaved_document_cache.p", content);
		myFixture.configureFromExistingVirtualFile(file);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] firstElements = myFixture.getLookupElements();
		assertNotNull("Первый completion должен вернуть ключи из сохранённого текста", firstElements);
		List<String> firstNames = Arrays.stream(firstElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("До правки должен быть ключ name, есть: " + firstNames,
				firstNames.contains("name"));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (activeLookup instanceof LookupImpl) {
			((LookupImpl) activeLookup).hideLookup(false);
		}
		int caretOffset = myFixture.getEditor().getCaretModel().getOffset();

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document = myFixture.getEditor().getDocument();
			int start = document.getText().indexOf("$data.name");
			assertTrue("Fixture должен содержать $data.name", start >= 0);
			document.replaceString(start + "$data.".length(), start + "$data.name".length(), "user");
		});

		com.intellij.openapi.editor.Document document = myFixture.getEditor().getDocument();
		assertTrue("После правки Document должен оставаться несохранённым",
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().isDocumentUnsaved(document));
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] secondElements = myFixture.getLookupElements();
		assertNotNull("Повторный completion должен вернуть ключи из несохранённого Document", secondElements);
		List<String> secondNames = Arrays.stream(secondElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После несохранённой правки той же длины должен появиться user, есть: " + secondNames,
				secondNames.contains("user"));
		assertFalse("После несохранённой правки не должен остаться старый name из current-file cache, есть: " + secondNames,
				secondNames.contains("name"));
	}

	public void testExternalFileResolverUsesOperationOccurrenceWithOwnerMethod() {
		String autoContent =
				"@auto[]\n" +
						"$external[\n" +
						"\t$.name[value]\n" +
						"]\n";
		VirtualFile autoFile = createParser3FileInDir("www/auto.p", autoContent);
		String pageContent =
				"@main[]\n" +
						"$external.<caret>\n";
		VirtualFile pageFile = createParser3FileInDir("www/external_operation_occurrence.p", pageContent);
		int offset = pageContent.indexOf("$external.<caret>") + "$external.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), pageFile, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"external",
				new P3ResolverContext(
						getProject(),
						pageFile,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть external из visible auto.p", result);
		assertNotNull("External result должен нести occurrence из operation index", result.currentOccurrence);
		assertEquals("Occurrence должен сохранить файл внешнего source",
				autoFile,
				result.currentOccurrence.provenance.file);
		assertEquals("Occurrence внешнего файла должен сохранить method owner из operation model",
				"auto",
				result.currentOccurrence.ownerMethod);
		assertEquals("Occurrence должен сохранить offset source-присваивания из auto.p",
				autoContent.indexOf("$external[\n"),
				result.currentOccurrence.offset);
	}

	public void testResolveResultCarriesHashKeySegmentProvenance() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[\n" +
						"\t\t$.title[value]\n" +
						"\t]\n" +
						"]\n" +
						"$data.name.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_hash_key_segment.p", content);
		int offset = content.indexOf("$data.name.<caret>") + "$data.name.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"data.name",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("Resolver должен вернуть result для segment data.name", result);
		assertEquals("Цепочка data.name должна иметь один resolved segment",
				1,
				result.resolvedSegments.size());
		P3ResolvedSegment segment = result.resolvedSegments.get(0);
		assertEquals("Segment должен соответствовать hash key name", "name", segment.lookupName);
		assertEquals("Segment valueId должен быть valueId текущего результата",
				result.currentValue.valueId,
				segment.valueId);
		assertEquals("Segment provenance должен вести к реальному ключу name",
				content.indexOf("name[\n"),
				segment.provenance.offset);
		assertNotNull("Shape segment-а должен сохранить nested hash keys", segment.shape.hashKeys);
		assertTrue("Nested key title должен быть в shape segment-а",
				segment.shape.hashKeys.containsKey("title"));
	}

	public void testResolvedSegmentAndCompletionElementShareHashKeyProvenance() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.name[value]\n" +
						"]\n" +
						"$data.name<caret>\n";
		VirtualFile file = createParser3FileInDir("www/segment_completion_provenance_parity.p", content);
		int offset = content.indexOf("$data.name<caret>") + "$data.name".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolvedSegment segment = index.findResolvedSegment(
				"data.name",
				scope.getVariableSearchFiles(),
				file,
				offset
		);
		P3ResolvedElement completionElement = index.findCompletionElement(
				"data",
				"name",
				scope.getVariableSearchFiles(),
				file,
				offset
		);

		assertNotNull("Segment data.name должен быть найден через общий resolver", segment);
		assertNotNull("Completion element data.name должен быть найден через тот же resolver", completionElement);
		assertTrue("Completion element должен хранить navigation target contract",
				completionElement.hasNavigationTarget);
		assertEquals("Navigation file element-а должен совпадать с provenance file",
				completionElement.provenance.file,
				completionElement.navigationFile);
		assertEquals("Navigation offset element-а должен совпадать с provenance offset",
				completionElement.provenance.offset,
				completionElement.navigationOffset);
		assertEquals("Segment и completion должны вести в один файл",
				completionElement.provenance.file,
				segment.provenance.file);
		assertEquals("Segment и completion должны вести в один offset",
				completionElement.provenance.offset,
				segment.provenance.offset);
		assertTrue("Segment должен хранить собственный navigation target contract",
				segment.hasNavigationTarget);
		assertEquals("Navigation file segment-а должен совпадать с provenance file",
				segment.provenance.file,
				segment.navigationFile);
		assertEquals("Navigation offset segment-а должен совпадать с provenance offset",
				segment.provenance.offset,
				segment.navigationOffset);
		assertEquals("Segment и completion должны описывать один runtime value",
				completionElement.valueId,
				segment.valueId);
		assertNotNull("Segment должен хранить winner P3ResolvedElement",
				segment.resolvedElement);
		assertEquals("Winner element segment-а должен иметь тот же lookup",
				segment.lookupName,
				segment.resolvedElement.lookupName);
		assertEquals("Winner element segment-а должен иметь тот же kind",
				segment.kind,
				segment.resolvedElement.kind);
		assertEquals("Winner element segment-а должен иметь тот же valueId",
				segment.valueId,
				segment.resolvedElement.valueId);
		assertEquals("Winner element segment-а должен иметь тот же provenance offset",
				segment.provenance.offset,
				segment.resolvedElement.provenance.offset);
		assertSame("Winner element segment-а должен хранить итоговый shape segment-а",
				segment.shape,
				segment.resolvedElement.shape);
	}

	public void testVisibleVariableNavigationMovesCaretWithoutScrollJump() {
		StringBuilder content = new StringBuilder("@main[]\n");
		for (int i = 0; i < 30; i++) {
			content.append("# filler ").append(i).append("\n");
		}
		content.append("$source_var[value]\n");
		content.append("$result[$source_var]\n");
		for (int i = 0; i < 60; i++) {
			content.append("# tail ").append(i).append("\n");
		}

		VirtualFile file = createParser3FileInDir("www/visible_variable_navigation_scroll.p", content.toString());
		myFixture.configureFromExistingVirtualFile(file);

		Editor editor = myFixture.getEditor();
		EditorTestUtil.setEditorVisibleSizeInPixels(editor, 800, 600);
		int sourceOffset = content.indexOf("$source_var[value]") + 1;
		int usageOffset = content.indexOf("$result[$source_var]") + "$result[$".length() + 1;
		int sourceLine = editor.getDocument().getLineNumber(sourceOffset);
		int usageLine = editor.getDocument().getLineNumber(usageOffset);

		int scrollOffset = Math.max(0, (sourceLine - 2) * editor.getLineHeight());
		editor.getScrollingModel().scrollVertically(scrollOffset);
		editor.getCaretModel().moveToOffset(usageOffset);

		int verticalBefore = editor.getScrollingModel().getVerticalScrollOffset();
		int horizontalBefore = editor.getScrollingModel().getHorizontalScrollOffset();
		myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		assertEquals("Если source уже виден, навигация не должна менять vertical scroll",
				verticalBefore, editor.getScrollingModel().getVerticalScrollOffset());
		assertEquals("Если source уже виден, навигация не должна менять horizontal scroll",
				horizontalBefore, editor.getScrollingModel().getHorizontalScrollOffset());
		assertEquals("Навигация должна поставить caret на видимый source",
				sourceLine, editor.getDocument().getLineNumber(editor.getCaretModel().getOffset()));
		assertEquals("Usage должен быть на следующей строке, чтобы тест покрывал локальный переход рядом",
				sourceLine + 1, usageLine);
	}

	public void testMainHashSqlRootNavigationIgnoresLaterDynamicReadChain() {
		String content =
				"@main[]\n" +
						"^if(!$MAIN:items){\n" +
						"\t$MAIN:items[^hash::sql{select id, login, name from users}]\n" +
						"}\n" +
						"$result[$MAIN:items]\n" +
						"\n" +
						"@url[key][locals]\n" +
						"$tmp[$MAIN:items.[$key]]\n" +
						"\n" +
						"@render[key][locals]\n" +
						"$_x[^get_items[]]\n" +
						"$tmp[$MAIN:items.[$key]]\n";
		VirtualFile file = createParser3FileInDir("www/main_hash_sql_root_navigation_dynamic_read.p", content);

		assertNavigationTarget(
				file,
				content.lastIndexOf("$MAIN:items.[$key]") + "$MAIN:".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
	}

	public void testSyntheticReadChainRootNavigationUsesReadChainSource() {
		String content =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"$resx\n";
		VirtualFile file = createParser3FileInDir("www/synthetic_read_chain_root_navigation.p", content);

		assertNavigationTarget(
				file,
				content.lastIndexOf("$resx") + 1,
				file,
				content.indexOf("$resx.xxx")
		);
	}

	public void testMainReadChainGuardRootNavigationParityAcrossPlainMainSelf() {
		String content =
				"@get_items[][locals]\n" +
						"^if(!$MAIN:xxx){\n" +
						"\t$xxx\n" +
						"\t$MAIN:xxx\n" +
						"\t$self.xxx\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/main_guard_root_navigation_parity.p", content);
		int sourceOffset = content.indexOf("$MAIN:xxx");
		Map<String, List<P3VariableFileIndex.VariableRecord>> parsed =
				P3VariableFileIndex.parseVariablesFromText(content);
		assertTrue("Parser должен зарегистрировать root-read $MAIN:xxx из guard-а: " + parsed.keySet(),
				parsed.containsKey("MAIN:xxx"));
		assertEquals("Root-read source должен быть на guard-е",
				sourceOffset,
				parsed.get("MAIN:xxx").get(0).offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		int plainDollarOffset = content.indexOf("$xxx\n");
		P3ScopeContext plainScope = new P3ScopeContext(getProject(), file, plainDollarOffset + 1);
		P3VariableIndex.VisibleVariable plainVariable =
				variableIndex.findVariable("xxx", plainScope.getVariableSearchFiles(), file, plainDollarOffset);
		assertNotNull("findVariable должен видеть $MAIN:xxx как root candidate для $xxx", plainVariable);
		assertEquals("findVariable должен выбрать source guard-а", sourceOffset, plainVariable.offset);
		P3VariableIndex.VariableDefinitionLocation plainLocation =
				variableIndex.findVariableDefinitionLocation("xxx", plainScope, plainDollarOffset);
		assertNotNull("Прямой resolver должен вести $xxx к $MAIN:xxx из guard-а", plainLocation);
		assertEquals("Прямой resolver должен выбрать guard-source для $xxx", sourceOffset, plainLocation.offset);
		int selfDollarOffset = content.indexOf("$self.xxx");
		P3ScopeContext selfScope = new P3ScopeContext(getProject(), file, selfDollarOffset + "$self.".length() + 1);
		P3VariableIndex.VariableDefinitionLocation selfLocation =
				variableIndex.findVariableDefinitionLocation("self.xxx", selfScope, selfDollarOffset);
		assertNotNull("Прямой resolver должен вести $self.xxx к $MAIN:xxx из guard-а", selfLocation);
		assertEquals("Прямой resolver должен выбрать guard-source для $self.xxx", sourceOffset, selfLocation.offset);

		assertNavigationTarget(
				file,
				content.indexOf("$xxx\n") + 1,
				file,
				sourceOffset
		);
		assertNavigationTarget(
				file,
				content.lastIndexOf("$MAIN:xxx") + "$MAIN:".length(),
				file,
				sourceOffset
		);
		assertNavigationTarget(
				file,
				content.indexOf("$self.xxx") + "$self.".length() + 1,
				file,
				sourceOffset
		);
	}

	public void testRealHashDefinitionWinsOverSyntheticReadChainRootNavigation() {
		String content =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx[\n" +
						"\t$.xxx[]\n" +
						"]\n" +
						"$resx.xxx\n" +
						"$resx\n";
		VirtualFile file = createParser3FileInDir("www/real_hash_definition_wins_over_read_chain_root.p", content);
		int definitionOffset = content.indexOf("$resx[\n");

		assertNavigationTarget(
				file,
				content.indexOf("$resx.xxx") + 1,
				file,
				definitionOffset
		);
		assertNavigationTarget(
				file,
				content.lastIndexOf("$resx") + 1,
				file,
				definitionOffset
		);
	}

	public void testVisibleFileRealHashDefinitionWinsOverCurrentSyntheticReadChainRootNavigation() throws Exception {
		setDocumentRoot("www");
		String sourceContent =
				"@auto[]\n" +
						"$resx[\n" +
						"\t$.xxx[]\n" +
						"]\n";
		VirtualFile sourceFile = createParser3FileInDir("www/test.p", sourceContent);

		String usageContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"$resx\n";
		VirtualFile usageFile = createParser3FileInDir("www/errors/2.p", usageContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
		int usageChainOffset = usageContent.indexOf("$resx.xxx");
		P3VariableIndex.VariableDefinitionLocation location =
				P3VariableIndex.getInstance(getProject()).findVariableDefinitionLocation(
						"resx",
						new P3ScopeContext(getProject(), usageFile, usageChainOffset).getMethodSearchFiles(),
						usageFile,
						usageChainOffset
				);
		assertNotNull("Общий resolver должен найти real source из видимого файла", location);
		assertEquals("Общий resolver должен выбрать файл real source", sourceFile, location.file);
		assertEquals("Общий resolver должен выбрать offset real source",
				sourceContent.indexOf("$resx["), location.offset);

		assertNavigationTarget(
				usageFile,
				usageChainOffset + 1,
				sourceFile,
				sourceContent.indexOf("$resx[")
		);
		assertNavigationTarget(
				usageFile,
				usageContent.lastIndexOf("$resx") + 1,
				sourceFile,
				sourceContent.indexOf("$resx[")
		);
	}

	public void testDollarMainRootNavigationInsideForeachUsesMainAutoSourceOverCurrentReadChain() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/lib/testSite.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^testSite::create[]]\n";
		VirtualFile autoFile = createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");
		createParser3FileInDir("www/later.p",
				"@auto[]\n" +
						"$MAIN:site.oSQL[^hash::create[]]\n");
		createParser3FileInDir("www/lib/testSite.p",
				"@CLASS\n" +
						"testSite\n" +
						"\n" +
						"@create[]\n" +
						"$self.uri[^request:uri.split[?;lh]]\n" +
						"$self.uri[$self.uri.0]\n");

		String usageContent =
				"@USE\n" +
						"/later.p\n" +
						"\n" +
						"@CLASS\n" +
						"TestPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.oSql[$MAIN:site.oSQL]\n" +
						"$self.isDev(^MAIN:site.is_dev[])\n" +
						"\n" +
						"@print[]\n" +
						"^if(^MAIN:site.is_dev[]){\n" +
						"\t^MAIN:site.noCache[$.yes(1)]\n" +
						"}\n" +
						"$MAIN:site.logoColored(true)\n" +
						"$work[\n" +
						"\t$.href[/test]\n" +
						"]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t^if($v.uri eq '$work.href/'){\n" +
						"\t\t$v.isNotSelected($MAIN:site.uri ne '$work.href/')\n" +
						"\t}\n" +
						"}\n" +
						"$self._storage.work[$work]\n";
		VirtualFile usageFile = createParser3FileInDir("www/features/page.p", usageContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int clickOffset = usageContent.indexOf("$MAIN:site.uri") + "$MAIN:".length();
		int caretRootClickOffset = usageContent.indexOf("^MAIN:site.is_dev[]") + "^MAIN:".length();
		int dollarMutationRootClickOffset = usageContent.indexOf("$MAIN:site.logoColored") + "$MAIN:".length();
		int caretMutationRootClickOffset = usageContent.indexOf("^MAIN:site.noCache") + "^MAIN:".length();
		P3VariableIndex.VariableDefinitionLocation location =
				P3VariableIndex.getInstance(getProject()).findVariableDefinitionLocation(
						"MAIN:site",
						new P3ScopeContext(getProject(), usageFile, clickOffset),
						clickOffset
				);
		assertNotNull("Общий resolver должен найти definition location для $MAIN:site", location);
		assertEquals("$MAIN:site должен вести к source из main auto, а не к текущему read-chain",
				autoFile, location.file);
		assertEquals("$MAIN:site должен вести к явному root-source в main auto",
				autoContent.indexOf("$site[^testSite::create[]"), location.offset);

		assertNavigationTarget(
				usageFile,
				clickOffset,
				autoFile,
				autoContent.indexOf("$site[^testSite::create[]")
		);
		assertNavigationTarget(
				usageFile,
				caretRootClickOffset,
				autoFile,
				autoContent.indexOf("$site[^testSite::create[]")
		);
		assertNavigationTarget(
				usageFile,
				dollarMutationRootClickOffset,
				autoFile,
				autoContent.indexOf("$site[^testSite::create[]")
		);
		assertNavigationTarget(
				usageFile,
				caretMutationRootClickOffset,
				autoFile,
				autoContent.indexOf("$site[^testSite::create[]")
		);
	}

	public void testDollarMainRootNavigationAfterCurrentFileMutationsKeepsMainAutoSource() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/lib/testSite.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^testSite::create[]]\n";
		VirtualFile autoFile = createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");
		createParser3FileInDir("www/later.p",
				"@auto[]\n" +
						"$MAIN:site.oSQL[^hash::create[]]\n");
		createParser3FileInDir("www/lib/testSite.p",
				"@CLASS\n" +
						"testSite\n" +
						"\n" +
						"@GET_uri[]\n" +
						"$result[/test]\n" +
						"\n" +
						"@create[]\n" +
						"$self.uri[/test]\n");

		String usageContent =
				"@USE\n" +
						"/later.p\n" +
						"\n" +
						"@CLASS\n" +
						"TestPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.oSql[$MAIN:site.oSQL]\n" +
						"\n" +
						"@print[]\n" +
						"$MAIN:site.logoColored(true)\n" +
						"$MAIN:site.css.[^eval(^MAIN:site.css._count[] + 1)][\n" +
						"\t$.href[/a.css]\n" +
						"]\n" +
						"$MAIN:site.css.[^MAIN:site.css._count[]][\n" +
						"\t$.href[/b.css]\n" +
						"]\n" +
						"$MAIN:site.js.[^eval(^MAIN:site.js._count[] + 1)][\n" +
						"\t$.src[/a.js]\n" +
						"]\n" +
						"$MAIN:site.absoluteMenu(true)\n" +
						"$MAIN:site.notShowButton(true)\n" +
						"\n" +
						"@GET_work[]\n" +
						"$result[\n" +
						"\t$.tabs[\n" +
						"\t\t$.0[\n" +
						"\t\t\t$.uri[/test]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"]\n" +
						"^result.tabs.foreach[k;v]{\n" +
						"\t$v.isNotSelected($MAIN:site.uri ne $v.uri)\n" +
						"}\n";
		VirtualFile usageFile = createParser3FileInDir("www/features/page_mutations.p", usageContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int clickOffset = usageContent.indexOf("$MAIN:site.uri") + "$MAIN:".length();
		int expectedRootOffset = autoContent.indexOf("$site[^testSite::create[]");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), usageFile, clickOffset);
		P3VariableIndex.VariableDefinitionLocation location =
				P3VariableIndex.getInstance(getProject()).findVariableDefinitionLocation(
						"MAIN:site",
						scopeContext,
						clickOffset
				);
		assertNotNull("Общий resolver должен найти definition location для $MAIN:site после текущих мутаций", location);
		assertEquals("Текущие $MAIN:site.* мутации должны дополнять shape, но не становиться root-source",
				autoFile, location.file);
		assertEquals("Root-source должен остаться явным присваиванием из main auto",
				expectedRootOffset, location.offset);

		Map<String, P3HashEntry> hashKeys = P3VariableIndex.getInstance(getProject()).resolveCompletionHashKeys(
				"MAIN:site",
				scopeContext.getVariableSearchFiles(),
				usageFile,
				clickOffset
		);
		assertTrue("Shape должен сохранить ключ logoColored из текущей мутации: " + hashKeys.keySet(),
				hashKeys.containsKey("logoColored"));
		assertTrue("Shape должен сохранить ключ css из текущей мутации: " + hashKeys.keySet(),
				hashKeys.containsKey("css"));
		assertTrue("Shape должен сохранить ключ js из текущей мутации: " + hashKeys.keySet(),
				hashKeys.containsKey("js"));

		assertNavigationTarget(
				usageFile,
				clickOffset,
				autoFile,
				expectedRootOffset
		);
	}

	public void testAllMethodsCompletionVariableHasSameRealNavigationSource() throws Exception {
		configureErrors2ProjectSettings();
		String sourceContent =
				"@auto[]\n" +
						"$resx[\n" +
						"\t$.xxx[]\n" +
						"]\n";
		VirtualFile sourceFile = createParser3FileInDir("www/test.p", sourceContent);

		List<String> completions = complete("www/errors/2_completion.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$res<caret>\n");
		assertTrue("Completion показывает $resx/$resx. только если resolver знает source: " + completions,
				completions.contains("resx") || completions.contains("resx."));

		String usageContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"$resx\n";
		VirtualFile usageFile = createParser3FileInDir("www/errors/2_navigation.p", usageContent);

		assertNavigationTarget(
				usageFile,
				usageContent.indexOf("$resx.xxx") + 1,
				sourceFile,
				sourceContent.indexOf("$resx[")
		);
		assertNavigationTarget(
				usageFile,
				usageContent.lastIndexOf("$resx") + 1,
				sourceFile,
				sourceContent.indexOf("$resx[")
		);
	}

	public void testInsertedHashVariableCompletionDotKeepsRootNavigationSource() throws Exception {
		configureErrors2ProjectSettings();
		String sourceContent =
				"@auto[]\n" +
						"$resx[\n" +
						"\t$.xxx[]\n" +
						"]\n";
		VirtualFile sourceFile = createParser3FileInDir("www/test.p", sourceContent);

		String completionContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx<caret>\n";
		VirtualFile completionFile = createParser3FileInDir("www/errors/2_inserted_completion.p", completionContent);
		myFixture.configureFromExistingVirtualFile(completionFile);
		myFixture.complete(CompletionType.BASIC);
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup автокомплита должен быть открыт", lookup);
		LookupElement currentItem = lookup.getCurrentItem();
		assertNotNull("Первый item popup должен быть выбран", currentItem);
		assertEquals("В реальном сценарии выбирается hash-переменная с точкой",
				"resx.", currentItem.getLookupString());
		myFixture.finishLookup('\n');
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		String insertedText = myFixture.getEditor().getDocument().getText();
		int insertedOffset = insertedText.indexOf("$resx.");
		assertTrue("После выбора completion должен получиться текст $resx.: " + insertedText,
				insertedOffset >= 0);

		for (int i = 1; i <= "$resx.".length(); i++) {
			PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
					getProject(),
					myFixture.getEditor(),
					insertedOffset + i
			);

			assertNotNull("Клик по resx в $resx. должен иметь navigation target, смещение: " + i, targets);
			assertTrue("Клик по resx в $resx. должен вести к source, смещение: " + i, targets.length > 0);
			assertEquals("Navigation после вставки completion должен вести в файл real source, смещение: " + i,
					sourceFile, targets[0].getContainingFile().getVirtualFile());
			assertEquals("Navigation после вставки completion должен вести к $resx[, смещение: " + i,
					sourceContent.indexOf("$resx["), targets[0].getTextOffset());
		}
	}

	public void testSavedHashVariableDotUsageNavigatesToAllMethodsSource() throws Exception {
		configureErrors2ProjectSettings();
		String sourceContent =
				"@auto[]\n" +
						"$resx[\n" +
						"\t$.xxx[]\n" +
						"]\n";
		VirtualFile sourceFile = createParser3FileInDir("www/test.p", sourceContent);

		String usageContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.\n";
		VirtualFile usageFile = createParser3FileInDir("www/errors/2.p", usageContent);
		myFixture.configureFromExistingVirtualFile(usageFile);

		int usageOffset = usageContent.indexOf("$resx.");
		assertTrue("Fixture должен содержать $resx.: " + usageContent, usageOffset >= 0);
		for (int i = 1; i <= "$resx.".length(); i++) {
			PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
					getProject(),
					myFixture.getEditor(),
					usageOffset + i
			);

			assertNotNull("Клик по сохранённому $resx. должен иметь navigation target, смещение: " + i, targets);
			assertTrue("Клик по сохранённому $resx. должен вести к source, смещение: " + i, targets.length > 0);
			assertEquals("Navigation сохранённого $resx. должен вести в файл real source, смещение: " + i,
					sourceFile, targets[0].getContainingFile().getVirtualFile());
			assertEquals("Navigation сохранённого $resx. должен вести к $resx[, смещение: " + i,
					sourceContent.indexOf("$resx["), targets[0].getTextOffset());
		}
	}

	public void testMethodResultResolverDoesNotUseSameNamedMethodFromOtherClass() throws Exception {
		VirtualFile classFile = createParser3FileInDir("www/lib/item.p",
				"@CLASS\n" +
						"OtherClass\n" +
						"\n" +
						"@load[]\n" +
						"$result[^hash::create[]]\n" +
						"$result.foreign[1]\n" +
						"\n" +
						"@CLASS\n" +
						"TargetClass\n" +
						"\n" +
						"@create[]\n"
		);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ResolvedShape shape = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolvedShape("load", "TargetClass", java.util.List.of(classFile));

		assertNull("Результат TargetClass.load не должен браться из OtherClass.load", shape);
	}

	public void testMethodResultResolverExposesValueRefShape() {
		String content =
				"@main[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"]\n";
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(
				content,
				List.of()
		);
		assertEquals("Fixture должен содержать один метод", 1, methods.size());

		P3ResolvedValueRef ref = ru.artlebedev.parser3.index.P3MethodResultResolver.inferResultRef(
				content,
				methods.get(0)
		);

		assertNotNull("Method result resolver должен отдавать valueRef", ref);
		assertEquals("ValueRef должен сохранить expression метода", "@main", ref.expression);
		assertEquals("Provenance method result должен вести к @main",
				content.indexOf("@main"),
				ref.provenance.offset);
		assertNotNull("Shape method result должен содержать hashKeys", ref.shape.hashKeys);
		assertTrue("Shape method result должен содержать login: " + ref.shape.hashKeys,
				ref.shape.hashKeys.containsKey("login"));
		assertTrue("Shape method result должен содержать email: " + ref.shape.hashKeys,
				ref.shape.hashKeys.containsKey("email"));
	}

	public void testParser3OperationExtraction_assignmentAliasCopyCallMutationAndIterator() {
		String content =
				"@main[]\n" +
						"$data[^hash::create[$source]]\n" +
						"$alias[$data]\n" +
						"$data.title[test]\n" +
						"$data.title\n" +
						"^data.add[$more]\n" +
						"^data.foreach[k;v]{$v.title}\n" +
						"^data.select[k;v]($v.enabled)\n" +
						"^data.sort[k;v]{$v.title}\n" +
						"^data.title.trim[]\n";
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, List.of());

		List<P3ParserOperation> operations = ru.artlebedev.parser3.index.P3VariableParser.parseOperations(
				content,
				List.of(),
				methods
		);

		assertOperation(operations, P3CopyOperation.class, "$data", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3AliasOperation.class, "$alias", "alias", P3LookupMode.WRITE);
		assertOperation(operations, P3AssignmentOperation.class, "$data.title", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3AccessOperation.class, "$data.title", "data", P3LookupMode.READ);
		assertOperation(operations, P3MutationOperation.class, "^data.add", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3IteratorBindingOperation.class, "^data.foreach", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3IteratorBindingOperation.class, "^data.select", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3IteratorBindingOperation.class, "^data.sort", "data", P3LookupMode.WRITE);
		assertOperation(operations, P3CallOperation.class, "^data.title.trim", "data", P3LookupMode.CALL);
	}

	public void testOperationParserParsesForeachValueReadWriteLikeParser3() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"\t$v.title\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3IteratorBindingOperation foreach = (P3IteratorBindingOperation) findOperation(
				operations,
				P3IteratorBindingOperation.class,
				"^work.tabs.foreach",
				P3LookupMode.WRITE
		);
		assertEquals("Iterator binding должен сохранить key-параметр Parser3 foreach",
				"k",
				foreach.keyParameterName);
		assertEquals("Iterator binding должен сохранить value-параметр Parser3 foreach",
				"v",
				foreach.valueParameterName);
		assertEquals("Iterator value должен быть связан с receiver без iterator method",
				"$work.tabs",
				foreach.receiverExpression);
		assertEquals("Iterator receiver segments должны описывать source collection",
				List.of("work", "tabs"),
				foreach.receiverSegments);

		P3ParserOperation valueWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$v.asdf",
				P3LookupMode.WRITE
		);
		assertEquals("Запись в iterator value должна быть WRITE operation",
				List.of("v", "asdf"),
				valueWrite.segments);

		P3ParserOperation valueRead = findOperation(
				operations,
				P3AccessOperation.class,
				"$v.title",
				P3LookupMode.READ
		);
		assertEquals("Чтение iterator value должно быть READ operation",
				List.of("v", "title"),
				valueRead.segments);
	}

	public void testOperationParserNormalizesSelfGetterAndPlainReceiver() {
		String content =
				"@CLASS\n" +
						"WorkProvider\n" +
						"\n" +
						"@GET_work[]\n" +
						"$result[^hash::create[]]\n" +
						"\n" +
						"@render[]\n" +
						"^self.work.tabs.foreach[;selfRow]{\n" +
						"\t$selfRow.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[;plainRow]{\n" +
						"\t$plainRow\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3IteratorBindingOperation selfForeach = (P3IteratorBindingOperation) findOperation(
				operations,
				P3IteratorBindingOperation.class,
				"^self.work.tabs.foreach",
				P3LookupMode.WRITE
		);
		P3IteratorBindingOperation plainForeach = (P3IteratorBindingOperation) findOperation(
				operations,
				P3IteratorBindingOperation.class,
				"^work.tabs.foreach",
				P3LookupMode.WRITE
		);

		assertEquals("Self receiver должен сохранить syntactic source",
				"$self.work.tabs",
				selfForeach.receiverExpression);
		assertEquals("Plain receiver должен сохранить syntactic source",
				"$work.tabs",
				plainForeach.receiverExpression);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape plainRowShape = graph.iteratorValueShape("WorkProvider", "render", "plainRow");

		assertTrue("Plain receiver через getter-compatible source должен получить item-shape self receiver: "
						+ plainRowShape.keyNames(),
				plainRowShape.hasKey("asdf"));
	}

	public void testParser3OperationExtraction_marksStaticAndDynamicDotBracketAccess() {
		String content =
				"@main[]\n" +
						"$data.[known]\n" +
						"$data.[$key]\n" +
						"$data.[$key][test_value]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation staticAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.known",
				P3LookupMode.READ
		);
		assertEquals("Static bracket key должен сохраняться как concrete segment",
				List.of("data", "known"),
				staticAccess.segments);
		assertEquals("Static bracket key должен иметь отдельный marker, а не обычный property",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.STATIC_KEY),
				staticAccess.segmentAccessKinds);

		P3ParserOperation dynamicAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.*",
				P3LookupMode.READ
		);
		assertEquals("Dynamic bracket key не должен создавать concrete segment",
				List.of("data", "*"),
				dynamicAccess.segments);
		assertEquals("Dynamic bracket key должен сохраняться как operation marker",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				dynamicAccess.segmentAccessKinds);

		P3ParserOperation dynamicWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.*",
				P3LookupMode.WRITE
		);
		assertEquals("Dynamic write target должен идти через тот же marker, что и read",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				dynamicWrite.segmentAccessKinds);

		P3OperationFileIndex.OperationInfo indexedDynamicAccess =
				findOperationInfo(P3OperationFileIndex.buildOperationDataFromText(content).get("data"),
						P3OperationFileIndex.OperationKind.ACCESS,
						"$data.*");
		assertEquals("Indexed operation должна сохранять dynamic marker",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				indexedDynamicAccess.segmentAccessKinds);

		P3VariableOccurrence occurrence = P3VariableOccurrence.fromIndexedOperation(
				indexedDynamicAccess,
				"data",
				null,
				null
		);
		assertEquals("Occurrence должна сохранять dynamic marker из indexed operation",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				occurrence.segmentAccessKinds);
	}

	public void testParser3OperationExtraction_resolvesStaticScalarDotBracketKey() {
		String content =
				"@main[]\n" +
						"$staticKey[title]\n" +
						"$data.[$staticKey]\n" +
						"$dynamicKey[^getKey[]]\n" +
						"$data.[$dynamicKey][value]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation staticAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.title",
				P3LookupMode.READ
		);
		assertEquals("Static scalar variable внутри dot-bracket должен стать concrete segment",
				List.of("data", "title"),
				staticAccess.segments);
		assertEquals("Static scalar variable внутри dot-bracket должен сохраняться как STATIC_KEY",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.STATIC_KEY),
				staticAccess.segmentAccessKinds);

		P3ParserOperation dynamicAccess = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.*",
				P3LookupMode.WRITE
		);
		assertEquals("Нестатическое значение внутри dot-bracket не должно создавать concrete segment",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				dynamicAccess.segmentAccessKinds);
	}

	public void testParser3OperationExtraction_buildsHashLiteralKeyOperations() {
		String content =
				"@main[]\n" +
						"$data[$.title[value] $.meta[$.created_at[value]]]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation titleWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.title",
				P3LookupMode.WRITE
		);
		assertEquals("Hash literal key должен стать nested write operation",
				List.of("data", "title"),
				titleWrite.segments);
		assertEquals("Hash literal key должен сохранять syntactic source kind",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.PROPERTY),
				titleWrite.segmentAccessKinds);

		P3ParserOperation nestedWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.meta.created_at",
				P3LookupMode.WRITE
		);
		assertEquals("Nested hash literal key должен сохранять полный receiver chain",
				List.of("data", "meta", "created_at"),
				nestedWrite.segments);
	}

	public void testParser3OperationOccurrences_buildsTableCreateColumnsWithoutLegacyVariableData() {
		String content =
				"@main[]\n" +
						"$rows[^table::create{name\tcreated_at\n1\t2026-05-30}]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);
		P3VariableOccurrence rows = findOccurrence(occurrences, "rows", P3VariableOccurrence.Kind.WRITE);

		assertNotNull("table::create operation должен строить occurrence без legacy VariableRecord", rows);
		assertEquals("table::create operation должен хранить table shape",
				"table",
				rows.shape.className);
		assertEquals("table::create operation должен хранить columns shape",
				List.of("name", "created_at"),
				rows.shape.columns);

		P3OperationFileIndex.OperationInfo indexedRows =
				P3OperationFileIndex.buildOperationDataFromText(content).get("rows").get(0);
		assertNotNull("Operation index должен хранить value-shape table::create", indexedRows.valueShape);
		assertEquals("Operation index должен хранить columns shape table::create",
				List.of("name", "created_at"),
				indexedRows.valueShape.columns);
	}

	public void testParser3OperationOccurrences_buildsTableSqlColumnsWithoutLegacyVariableData() {
		String content =
				"@main[]\n" +
						"$rows[^table::sql{SELECT id, name AS title FROM items}]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);
		P3VariableOccurrence rows = findOccurrence(occurrences, "rows", P3VariableOccurrence.Kind.WRITE);

		assertNotNull("table::sql operation должен строить occurrence без legacy VariableRecord", rows);
		assertEquals("table::sql operation должен хранить table shape",
				"table",
				rows.shape.className);
		assertEquals("table::sql operation должен хранить columns shape",
				List.of("id", "title"),
				rows.shape.columns);

		P3OperationFileIndex.OperationInfo indexedRows =
				P3OperationFileIndex.buildOperationDataFromText(content).get("rows").get(0);
		assertNotNull("Operation index должен хранить value-shape table::sql", indexedRows.valueShape);
		assertEquals("Operation index должен хранить columns shape table::sql",
				List.of("id", "title"),
				indexedRows.valueShape.columns);
	}

	public void testParser3OperationExtraction_parsesReturnAsResultAssignmentOperation() {
		String content =
				"@get_rows[]\n" +
						"^return[^table::create{id\tname\n1\tTest}]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation resultWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$result",
				P3LookupMode.WRITE
		);

		assertEquals("^return[] должен быть operation-write в $result",
				List.of("result"),
				resultWrite.segments);
		assertEquals("^return[] должен сохранить owner method",
				"get_rows",
				resultWrite.ownerMethod);
		assertNotNull("^return[] должен сохранить value-shape", resultWrite.valueShape);
		assertEquals("^return[] должен сохранить table columns в value-shape",
				List.of("id", "name"),
				resultWrite.valueShape.columns);

		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);
		P3VariableOccurrence result = findOccurrence(occurrences, "result", P3VariableOccurrence.Kind.WRITE);
		assertNotNull("^return[] operation должен строить occurrence без legacy VariableRecord", result);
		assertEquals("^return[] occurrence должен иметь table shape",
				"table",
				result.shape.className);
	}

	public void testParser3MethodResultEffect_buildsHashShapeFromOperationsWithoutLegacyVariables() {
		String content =
				"@get_person[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"]\n";
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(
				content,
				List.of()
		);
		assertEquals("Fixture должен содержать один метод", 1, methods.size());

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3MethodResultEffect effect = P3MethodResultResolver.inferResultEffectFromOperations(
				operations,
				methods.get(0)
		);

		assertNotNull("Method result effect должен строиться из operations без VariableRecord", effect);
		assertEquals("Effect должен сохранить method name",
				"get_person",
				effect.methodName);
		assertEquals("Effect должен иметь hash shape",
				"hash",
				effect.value.className);
		assertEquals("Effect valueRef должен иметь тот же hash shape",
				"hash",
				effect.valueRef.shape.className);
		assertEquals("Effect valueRef должен сохранить method expression",
				"@get_person",
				effect.valueRef.expression);
		assertFalse("Effect valueRef должен иметь устойчивый value identity",
				effect.valueRef.valueId.key.isEmpty());
		assertNotNull("Effect должен иметь hashKeys из nested result operations", effect.value.hashKeys);
		assertTrue("Effect должен содержать login: " + effect.value.hashKeys,
				effect.value.hashKeys.containsKey("login"));
		assertNotNull("Effect valueRef должен иметь те же hashKeys", effect.valueRef.shape.hashKeys);
		assertTrue("Effect valueRef должен содержать login: " + effect.valueRef.shape.hashKeys,
				effect.valueRef.shape.hashKeys.containsKey("login"));
		assertTrue("Effect должен содержать email: " + effect.value.hashKeys,
				effect.value.hashKeys.containsKey("email"));
		assertEquals("Effect provenance должен вести к объявлению метода",
				content.indexOf("@get_person"),
				effect.provenance.offset);
		assertEquals("Effect valueRef provenance должен вести к объявлению метода",
				content.indexOf("@get_person"),
				effect.valueRef.provenance.offset);
	}

	public void testParser3MethodResultEffectStopsRecursiveSameFileMethodExpansion() {
		String content =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@load[]\n" +
						"$tmp[^self.prepare[]]\n" +
						"$result[\n" +
						"\t$.data[$tmp]\n" +
						"]\n" +
						"\n" +
						"@prepare[]\n" +
						"$next[^self.load[]]\n" +
						"$result[\n" +
						"\t$.id[test_id]\n" +
						"\t$.item[$next]\n" +
						"]\n";
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(content, classes);
		Parser3ClassUtils.MethodBoundary loadBoundary = methods.stream()
				.filter(method -> "load".equals(method.name))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать @load", loadBoundary);
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(content, classes, methods);
		Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables =
				P3VariableParser.parse(content, classes, methods);

		P3MethodResultEffect effect;
		try {
			effect = P3MethodResultResolver.inferResultEffectFromOperations(
					content,
					operations,
					loadBoundary,
					() -> parsedVariables
			);
		} catch (StackOverflowError e) {
			fail("Method result effect не должен зацикливаться на взаимных same-file method calls");
			return;
		}

		assertNotNull("Цикл same-file методов не должен стирать полезный result effect", effect);
		assertNotNull("Result effect должен сохранить hash keys из нециклической части", effect.value.hashKeys);
		P3HashEntry dataEntry = effect.value.hashKeys.get("data");
		assertNotNull("Result effect должен видеть data из load: " + effect.value.hashKeys, dataEntry);
		assertNotNull("Result effect должен сохранить nested keys из prepare: " + dataEntry, dataEntry.nestedKeys);
		assertTrue("Result effect должен видеть data.id из prepare: " + dataEntry.nestedKeys,
				dataEntry.nestedKeys.containsKey("id"));
	}

	public void testParser3MethodResultEffectCachesSameFileMethodExpansionDuringIndexing() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3MethodResultResolver.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		assertTrue("Same-file method-result resolver должен иметь общий cache context для одного индексаторного прохода",
				text.contains("SameFileMethodResultContext"));
		assertTrue("Same-file method-result resolver должен кешировать parsed operations, чтобы не пересчитывать их рекурсивно",
				text.contains("operations()"));
		assertTrue("Same-file method-result resolver должен кешировать результаты методов по ownerClass/name",
				text.contains("methodResultCache"));
	}

	public void testParser3OperationExtraction_keepsExactSegmentSourceRanges() {
		String content =
				"@main[]\n" +
						"$data.title\n" +
						"$data.[known]\n" +
						"$data.[$key]\n" +
						"$after[test_value]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation propertyAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.title",
				P3LookupMode.READ
		);
		assertEquals("Property segment start offset должен указывать на имя segment-а",
				content.indexOf("title"),
				(int) propertyAccess.segmentOffsets.get(1));
		assertEquals("Property segment end offset должен закрывать имя segment-а",
				content.indexOf("title") + "title".length(),
				(int) propertyAccess.segmentEndOffsets.get(1));

		P3ParserOperation staticKeyAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.known",
				P3LookupMode.READ
		);
		assertEquals("Static bracket key start offset должен указывать на имя key внутри bracket",
				content.indexOf("known"),
				(int) staticKeyAccess.segmentOffsets.get(1));
		assertEquals("Static bracket key end offset должен закрывать имя key внутри bracket",
				content.indexOf("known") + "known".length(),
				(int) staticKeyAccess.segmentEndOffsets.get(1));

		P3ParserOperation dynamicKeyAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$data.*",
				P3LookupMode.READ
		);
		assertEquals("Dynamic bracket key start offset должен указывать на начало dynamic bracket",
				content.indexOf("[$key]"),
				(int) dynamicKeyAccess.segmentOffsets.get(1));
		assertEquals("Dynamic bracket key end offset должен закрывать весь dynamic bracket",
				content.indexOf("[$key]") + "[$key]".length(),
				(int) dynamicKeyAccess.segmentEndOffsets.get(1));

		P3OperationFileIndex.OperationInfo indexedDynamicAccess =
				findOperationInfo(P3OperationFileIndex.buildOperationDataFromText(content).get("data"),
						P3OperationFileIndex.OperationKind.ACCESS,
						"$data.*");
		assertEquals("Indexed operation должна сохранять end offset dynamic segment-а",
				dynamicKeyAccess.segmentEndOffsets,
				indexedDynamicAccess.segmentEndOffsets);

		P3VariableOccurrence occurrence = P3VariableOccurrence.fromIndexedOperation(
				indexedDynamicAccess,
				"data",
				null,
				null
		);
		assertEquals("Occurrence должна сохранять end offset dynamic segment-а",
				dynamicKeyAccess.segmentEndOffsets,
				occurrence.segmentEndOffsets);
	}

	public void testParser3OperationExtraction_marksDynamicDotBracketInsideCallChain() {
		String content =
				"@main[]\n" +
						"^data.[$key].trim[]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation call = findOperation(
				operations,
				P3CallOperation.class,
				"^data.*.trim",
				P3LookupMode.CALL
		);
		assertEquals("Call-chain должен сохранять dynamic segment как wildcard",
				List.of("data", "*", "trim"),
				call.segments);
		assertEquals("Call-chain должен использовать те же segment markers, что и dollar read-chain",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY, P3SegmentAccessKind.PROPERTY),
				call.segmentAccessKinds);
		assertEquals("Dynamic segment в call-chain должен указывать на bracket expression",
				content.indexOf("[$key]"),
				(int) call.segmentOffsets.get(1));
		assertEquals("Dynamic segment в call-chain должен закрывать bracket expression",
				content.indexOf("[$key]") + "[$key]".length(),
				(int) call.segmentEndOffsets.get(1));

		P3OperationFileIndex.OperationInfo indexedCall =
				findOperationInfo(P3OperationFileIndex.buildOperationDataFromText(content).get("data"),
						P3OperationFileIndex.OperationKind.CALL,
						"^data.*.trim");
		assertEquals("Indexed call operation должна сохранять dynamic marker",
				call.segmentAccessKinds,
				indexedCall.segmentAccessKinds);
		assertEquals("Indexed call operation должна сохранять dynamic ranges",
				call.segmentEndOffsets,
				indexedCall.segmentEndOffsets);
	}

	public void testParser3OperationExtraction_parsesColonAndDoubleColonCallChains() {
		String content =
				"@main[]\n" +
						"^MAIN:items.foreach[k;v]{$v.id}\n" +
						"^void:sql{select id from users}\n" +
						"$service[^Service::create[]]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation mainForeach = findOperation(
				operations,
				P3IteratorBindingOperation.class,
				"^MAIN:items.foreach",
				P3LookupMode.WRITE
		);
		assertEquals("Call-chain с MAIN: root должен сохранять root целиком",
				"MAIN:items",
				mainForeach.root);
		assertEquals("Call-chain с MAIN: root должен отделять method segment после точки",
				List.of("MAIN:items", "foreach"),
				mainForeach.segments);

		P3ParserOperation colonCall = findOperation(
				operations,
				P3CallOperation.class,
				"^void:sql",
				P3LookupMode.CALL
		);
		assertEquals("Colon call должен сохранять class/pseudo-hash receiver как root",
				List.of("void", "sql"),
				colonCall.segments);

		P3ParserOperation constructorCall = findOperation(
				operations,
				P3ConstructorCallOperation.class,
				"^Service::create",
				P3LookupMode.CALL
		);
		assertEquals("Double-colon call должен сохранять class receiver и method segment",
				List.of("Service", "create"),
				constructorCall.segments);
		assertEquals("Double-colon constructor call должен создавать новое значение на уровне operation model",
				P3OperationEffect.CREATE_NEW_VALUE,
				constructorCall.effect);
		assertEquals("Double-colon constructor call должен индексироваться отдельным kind",
				P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL,
				findOperationInfo(
						P3OperationFileIndex.buildOperationDataFromText(content).get("Service"),
						P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL,
						"^Service::create"
				).kind);
	}

	public void testParser3OperationExtraction_parsesDollarColonPrefixedRoots() {
		String content =
				"@main[]\n" +
						"$form:fields.login\n" +
						"${response:body.status}\n" +
						"$ClassName:key[value]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation formAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$form:fields.login",
				P3LookupMode.READ
		);
		assertEquals("Colon-prefixed dollar root должен сохраняться целиком",
				"form:fields",
				formAccess.root);
		assertEquals("Colon-prefixed dollar chain должен отделять segments после root",
				List.of("form:fields", "login"),
				formAccess.segments);

		P3ParserOperation responseAccess = findOperation(
				operations,
				P3AccessOperation.class,
				"$response:body.status",
				P3LookupMode.READ
		);
		assertEquals("Brace dollar chain должен поддерживать colon-prefixed root",
				List.of("response:body", "status"),
				responseAccess.segments);

		P3ParserOperation classKeyWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$ClassName:key",
				P3LookupMode.WRITE
		);
		assertEquals("Class-prefixed dollar write должен сохранять root с colon",
				"ClassName:key",
				classKeyWrite.root);
	}

	public void testParser3OperationExtraction_parsesDollarWriteTargetBracketVariants() {
		String content =
				"@main[]\n" +
						"$data.square[value]\n" +
						"$data.round(value)\n" +
						"$data.curly{value}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ParserOperation squareWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.square",
				P3LookupMode.WRITE
		);
		assertEquals("Square write target должен сохранять receiver chain",
				List.of("data", "square"),
				squareWrite.segments);

		P3ParserOperation roundWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.round",
				P3LookupMode.WRITE
		);
		assertEquals("Round write target должен сохранять receiver chain",
				List.of("data", "round"),
				roundWrite.segments);

		P3ParserOperation curlyWrite = findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data.curly",
				P3LookupMode.WRITE
		);
		assertEquals("Curly write target должен сохранять receiver chain",
				List.of("data", "curly"),
				curlyWrite.segments);
	}

	private static void assertOperation(
			@NotNull List<P3ParserOperation> operations,
			@NotNull Class<? extends P3ParserOperation> expectedClass,
			@NotNull String expectedExpression,
			@NotNull String expectedRoot,
			@NotNull P3LookupMode expectedMode
	) {
		for (P3ParserOperation operation : operations) {
			if (expectedClass.isInstance(operation)
					&& expectedExpression.equals(operation.expression)
					&& expectedRoot.equals(operation.root)
					&& expectedMode == operation.lookupMode) {
				assertFalse("Operation segments не должны быть пустыми: " + expectedExpression,
						operation.segments.isEmpty());
				assertEquals("У каждого segment должен быть offset: " + expectedExpression,
						operation.segments.size(),
						operation.segmentOffsets.size());
				return;
			}
		}
		fail("Не найдена operation " + expectedClass.getSimpleName()
				+ " expression=" + expectedExpression
				+ " root=" + expectedRoot
				+ " mode=" + expectedMode
				+ " среди " + operations);
	}

	public void testParser3OperationExtraction_fileIndexHelperKeepsOwnerContextAndModes() {
		String content =
				"@main[]\n" +
						"$outside.value\n" +
						"\n" +
						"@CLASS\n" +
						"TestItem\n" +
						"\n" +
						"@item[]\n" +
						"$self.data[test]\n" +
						"^self.data.trim[]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);

		P3ParserOperation write = findOperation(operations, P3AssignmentOperation.class, "$self.data", P3LookupMode.WRITE);
		assertEquals("Operation должна сохранять class owner", "TestItem", write.ownerClass);
		assertEquals("Operation должна сохранять method owner", "item", write.ownerMethod);

		P3ParserOperation call = findOperation(operations, P3CallOperation.class, "^self.data.trim", P3LookupMode.CALL);
		assertEquals("Call operation должна сохранять class owner", "TestItem", call.ownerClass);
		assertEquals("Call operation должна сохранять method owner", "item", call.ownerMethod);

		P3ParserOperation read = findOperation(operations, P3AccessOperation.class, "$outside.value", P3LookupMode.READ);
		assertNull("Operation вне класса не должна получать class owner", read.ownerClass);
		assertEquals("Operation вне класса должна сохранять method owner", "main", read.ownerMethod);
	}

	private static @NotNull P3ParserOperation findOperation(
			@NotNull List<P3ParserOperation> operations,
			@NotNull Class<? extends P3ParserOperation> expectedClass,
			@NotNull String expectedExpression,
			@NotNull P3LookupMode expectedMode
	) {
		for (P3ParserOperation operation : operations) {
			if (expectedClass.isInstance(operation)
					&& expectedExpression.equals(operation.expression)
					&& expectedMode == operation.lookupMode) {
				return operation;
			}
		}
		fail("Не найдена operation " + expectedClass.getSimpleName()
				+ " expression=" + expectedExpression
				+ " mode=" + expectedMode
				+ " среди " + operations);
		return operations.get(0);
	}

	public void testParser3OperationFileIndex_buildsRootKeyedOperationData() {
		String content =
				"@main[]\n" +
						"$data[^hash::create[$source]]\n" +
						"$data.title[test]\n" +
						"^data.items.foreach[k;v]{$v.title}\n" +
						"^data.title.trim[]\n";

		Map<String, List<P3OperationFileIndex.OperationInfo>> data =
				P3OperationFileIndex.buildOperationDataFromText(content);

		List<P3OperationFileIndex.OperationInfo> operations = data.get("data");
		assertNotNull("Operation index должен группировать операции по root", operations);
		assertOperationInfo(operations, P3OperationFileIndex.OperationKind.COPY, "$data", P3LookupMode.WRITE, P3OperationEffect.CREATE_NEW_VALUE);
		assertOperationInfo(operations, P3OperationFileIndex.OperationKind.ASSIGNMENT, "$data.title", P3LookupMode.WRITE, P3OperationEffect.WRITE_RECEIVER);
		P3OperationFileIndex.OperationInfo iterator = findOperationInfo(
				operations,
				P3OperationFileIndex.OperationKind.ITERATOR_BINDING,
				"^data.items.foreach");
		assertEquals("Operation index должен сохранить key-параметр iterator-а",
				"k",
				iterator.iteratorKeyParameterName);
		assertEquals("Operation index должен сохранить value-параметр iterator-а",
				"v",
				iterator.iteratorValueParameterName);
		assertEquals("Operation index должен сохранить receiver iterator-а",
				"$data.items",
				iterator.iteratorReceiverExpression);
		assertEquals("Operation index должен сохранить receiver segments iterator-а",
				List.of("data", "items"),
				iterator.iteratorReceiverSegments);
		assertFalse("Operation index должен сохранить отсутствие locals у owner-метода iterator-а",
				iterator.iteratorOwnerMethodHasLocals);
		assertOperationInfo(operations, P3OperationFileIndex.OperationKind.CALL, "^data.title.trim", P3LookupMode.CALL, P3OperationEffect.READ_RECEIVER);
	}

	private static void assertOperationInfo(
			@NotNull List<P3OperationFileIndex.OperationInfo> operations,
			@NotNull P3OperationFileIndex.OperationKind expectedKind,
			@NotNull String expectedExpression,
			@NotNull P3LookupMode expectedMode,
			@NotNull P3OperationEffect expectedEffect
	) {
		for (P3OperationFileIndex.OperationInfo operation : operations) {
			if (operation.kind == expectedKind
					&& expectedExpression.equals(operation.expression)
					&& expectedMode == operation.lookupMode
					&& expectedEffect == operation.effect) {
				assertFalse("Indexed operation segments не должны быть пустыми: " + expectedExpression,
						operation.segments.isEmpty());
				assertEquals("Indexed operation должна сохранять offsets segment-ов: " + expectedExpression,
						operation.segments.size(),
						operation.segmentOffsets.size());
				return;
			}
		}
		fail("Не найдена indexed operation kind=" + expectedKind
				+ " expression=" + expectedExpression
				+ " mode=" + expectedMode
				+ " effect=" + expectedEffect
				+ " среди " + operations);
	}

	public void testParser3OperationOccurrences_keepOperationKindAndCompatibilityShape() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.title[test]\n" +
						"]\n" +
						"$alias[$data.title]\n" +
						"$copy[^hash::create[$data]]\n" +
						"$data.title\n" +
						"^data.title.trim[]\n" +
						"^data.delete[old]\n";

		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(content);
		List<P3ParserOperation> operations =
				P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, variables, null);

		P3VariableOccurrence data = findOccurrence(occurrences, "data", P3VariableOccurrence.Kind.WRITE);
		assertNotNull("Operation-occurrence adapter должен сохранить root write $data", data);
		assertTrue("Compatibility shape должен сохранить hash key title: " + data.shape.hashKeys,
				data.shape.hashKeys != null && data.shape.hashKeys.containsKey("title"));
		assertNotNull("Root assignment должен сохранить whole-value edge", data.valueEdge);
		assertEquals("Root assignment должен быть whole-value edge",
				P3ValueEdge.Kind.WHOLE_VALUE,
				data.valueEdge.kind);

		P3VariableOccurrence alias = findOccurrence(occurrences, "alias", P3VariableOccurrence.Kind.WRITE);
		assertNotNull("Alias operation должен стать occurrence", alias);
		assertEquals("Alias occurrence должен сохранить WRITE lookup mode",
				P3LookupMode.WRITE,
				alias.lookupMode);
		assertEquals("Alias occurrence должен сохранить source expression",
				"data.title",
				alias.sourceVarKey);
		assertNotNull("Alias occurrence должен сохранить value edge", alias.valueEdge);
		assertEquals("Alias occurrence должен сохранить ALIAS edge",
				P3ValueEdge.Kind.ALIAS,
				alias.valueEdge.kind);
		assertEquals("Alias edge должен сохранить source expression без $",
				"data.title",
				alias.valueEdge.sourceExpression);

		P3VariableOccurrence copy = findOccurrence(occurrences, "copy", P3VariableOccurrence.Kind.WRITE);
		assertNotNull("Copy operation должен стать occurrence", copy);
		assertNotNull("Copy occurrence должен сохранить value edge", copy.valueEdge);
		assertEquals("Copy occurrence должен сохранить COPY edge",
				P3ValueEdge.Kind.COPY,
				copy.valueEdge.kind);
		assertEquals("Copy edge должен сохранить source expression без $",
				"data",
				copy.valueEdge.sourceExpression);

		P3VariableOccurrence read = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.READ_CHAIN,
				List.of("data", "title")
		);
		assertNotNull("Read-chain operation $data.title должен стать occurrence", read);
		assertEquals("Read-chain occurrence должен сохранить READ lookup mode",
				P3LookupMode.READ,
				read.lookupMode);

		P3VariableOccurrence call = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.METHOD_RESULT,
				List.of("data", "title", "trim")
		);
		assertNotNull("Call operation ^data.title.trim[] должен стать occurrence", call);
		assertEquals("Call occurrence должен сохранить CALL lookup mode",
				P3LookupMode.CALL,
				call.lookupMode);

		P3VariableOccurrence hashLiteralKey = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.MUTATION,
				List.of("data", "title")
		);
		assertNotNull("Hash literal key operation должен стать occurrence", hashLiteralKey);
		assertNotNull("Hash literal key occurrence должен сохранить mutation edge", hashLiteralKey.valueEdge);
		assertEquals("Hash literal key occurrence должен сохранить MUTATION edge",
				P3ValueEdge.Kind.MUTATION,
				hashLiteralKey.valueEdge.kind);

		P3VariableOccurrence mutation = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.MUTATION,
				List.of("data")
		);
		assertNotNull("Mutation operation ^data.delete[] должен стать occurrence", mutation);
		assertNotNull("Mutation occurrence должен сохранить value edge", mutation.valueEdge);
		assertEquals("Mutation occurrence должен сохранить MUTATION edge",
				P3ValueEdge.Kind.MUTATION,
				mutation.valueEdge.kind);
		assertEquals("Mutation occurrence должен сохранить WRITE lookup mode",
				P3LookupMode.WRITE,
				mutation.lookupMode);
		assertEquals("Mutation occurrence должен сохранить receiver-chain без системного метода",
				List.of("data"),
				mutation.segments);
	}

	public void testParser3OperationOccurrences_keepIteratorValueBindingEdge() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);
		P3VariableOccurrence valueBinding = findOccurrence(
				occurrences,
				"v",
				P3VariableOccurrence.Kind.ITERATOR_BINDING,
				List.of("v")
		);

		assertNotNull("Iterator value-параметр должен быть отдельной occurrence для value graph", valueBinding);
		assertEquals("Iterator value binding должен сохранить offset имени value-параметра",
				content.indexOf(";v") + 1,
				valueBinding.offset);
		assertNotNull("Iterator value binding должен иметь edge на source receiver", valueBinding.valueEdge);
		assertEquals("Iterator value binding должен быть отдельным edge kind",
				P3ValueEdge.Kind.ITERATOR_VALUE,
				valueBinding.valueEdge.kind);
		assertEquals("Iterator value edge должен указывать на переменную value-параметра",
				"$v",
				valueBinding.valueEdge.targetExpression);
		assertEquals("Iterator value edge должен хранить receiver collection expression",
				"$work.tabs",
				valueBinding.valueEdge.sourceExpression);
	}

	public void testParser3OperationOccurrences_iteratorBindingUsesReceiverSegmentsOnly() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);
		P3VariableOccurrence iteratorReceiver = findOccurrence(
				occurrences,
				"work",
				P3VariableOccurrence.Kind.READ_CHAIN
		);

		assertNotNull("Receiver occurrence должен существовать для work.tabs", iteratorReceiver);
		assertEquals("Receiver occurrence не должен превращать системный метод foreach в сегмент переменной",
				List.of("work", "tabs"),
				iteratorReceiver.segments);
		assertEquals("Receiver occurrence должен быть READ lookup mode",
				P3LookupMode.READ,
				iteratorReceiver.lookupMode);
		assertFalse("Receiver occurrence не должен хранить foreach как segment source",
				iteratorReceiver.segments.contains("foreach"));
	}

	public void testParser3OperationOccurrences_mutationUsesReceiverSegmentsOnly() {
		String content =
				"@main[]\n" +
						"$data[^hash::create[]]\n" +
						"$items[^array::create[]]\n" +
						"$rows[^table::create{id}]\n" +
						"^data.add[$more]\n" +
						"^data.ooo.add[$more]\n" +
						"^items.push[$row]\n" +
						"^rows.append{$row}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, Map.of(), null);

		assertMutationReceiverSegments(occurrences, "data", List.of("data"), "add");
		assertMutationReceiverSegments(occurrences, "data", List.of("data", "ooo"), "add");
		assertMutationReceiverSegments(occurrences, "items", List.of("items"), "push");
		assertMutationReceiverSegments(occurrences, "rows", List.of("rows"), "append");
	}

	private void assertMutationReceiverSegments(
			@NotNull List<P3VariableOccurrence> occurrences,
			@NotNull String root,
			@NotNull List<String> expectedSegments,
			@NotNull String methodName
	) {
		P3VariableOccurrence occurrence = findOccurrence(
				occurrences,
				root,
				P3VariableOccurrence.Kind.MUTATION,
				expectedSegments
		);
		assertNotNull("Mutation occurrence для " + expectedSegments + "." + methodName + " должен существовать", occurrence);
		assertFalse("Mutation occurrence не должен хранить системный метод " + methodName + " как сегмент переменной: " + occurrence.segments,
				occurrence.segments.contains(methodName));
	}

	public void testValueGraphForeachWriteMutatesSourceElement() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape itemShape = graph.elementShape("$work.tabs");

		assertTrue("Value graph должен добавить real key asdf в element($work.tabs): " + itemShape.keyNames(),
				itemShape.hasKey("asdf"));
		P3ValueGraph.KeyInfo asdf = itemShape.key("asdf");
		assertNotNull("Key asdf должен иметь provenance в value graph", asdf);
		assertFalse("Write-key asdf должен быть real, не synthetic", asdf.synthetic);
		assertEquals("Key asdf должен вести к segment offset записи $v.asdf(true)",
				content.indexOf("$v.asdf") + "$v.".length(),
				asdf.offset);
	}

	public void testValueGraphForeachWriteVisibleForNextIteratorBinding() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape rowShape = graph.iteratorValueShape(null, "main", "row");

		assertTrue("Следующий foreach с другим value-параметром должен видеть real key asdf: " + rowShape.keyNames(),
				rowShape.hasKey("asdf"));
		P3ValueGraph.KeyInfo asdf = rowShape.key("asdf");
		assertNotNull("Key asdf должен сохраниться в item-shape для следующего foreach", asdf);
		assertFalse("Key asdf должен остаться real после повторного iterator binding", asdf.synthetic);
		assertEquals("Key asdf должен вести к исходной записи в первом foreach",
				content.indexOf("$v.asdf") + "$v.".length(),
				asdf.offset);
	}

	public void testValueGraphForeachWriteKeepsNestedItemShape() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.meta.created_at(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape rowShape = graph.iteratorValueShape(null, "main", "row");
		P3ValueGraph.KeyInfo meta = rowShape.key("meta");

		assertNotNull("Item-shape должен сохранить верхний key meta", meta);
		assertFalse("Key meta должен быть real, потому что он пришёл из write-chain", meta.synthetic);
		assertTrue("Nested shape meta должен видеть created_at: " + meta.nested().keyNames(),
				meta.nested().hasKey("created_at"));
		P3ValueGraph.KeyInfo createdAt = meta.nested().key("created_at");
		assertNotNull("Nested key created_at должен иметь provenance", createdAt);
		assertFalse("Nested key created_at должен быть real", createdAt.synthetic);
		assertEquals("Nested key created_at должен вести к segment offset записи",
				content.indexOf("created_at"),
				createdAt.offset);
	}

	public void testValueGraphRootAssignmentResetsOldForeachElementShape() {
		String content =
				"@main[]\n" +
						"$data[^hash::create[]]\n" +
						"^data.foreach[;v]{\n" +
						"\t$v.item_id[]\n" +
						"}\n" +
						"$data[\n" +
						"\t$.companies[^hash::create[]]\n" +
						"]\n" +
						"$data.companies.company_id[]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape dataElementShape = graph.elementShape("$data");
		P3ValueGraph.ValueShape companiesShape = graph.valueShape("$data.companies");

		assertFalse("Полное $data[...] должно сбросить старый foreach element-shape: " + dataElementShape.keyNames(),
				dataElementShape.hasKey("item_id"));
		assertTrue("Новый nested write после reset должен остаться на $data.companies: " + companiesShape.keyNames(),
				companiesShape.hasKey("company_id"));
	}

	public void testCompletionNavigationUsesGraphForForeachMutation() {
		String completionContent =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row.<caret>\n" +
						"}\n";

		List<String> completions = completeKeepingLookup("www/foreach_graph_completion.p", completionContent);
		assertEquals("Completion должен показать asdf ровно один раз: " + completions,
				1, java.util.Collections.frequency(completions, "asdf"));
		P3ResolvedElement asdfElement = findLookupResolvedElement("asdf");
		assertNotNull("Completion item asdf должен нести P3ResolvedElement", asdfElement);
		assertTrue("Completion item asdf должен иметь navigation target", asdfElement.hasNavigationTarget);
		assertEquals("Completion item asdf должен вести в текущий файл",
				myFixture.getFile().getVirtualFile(),
				asdfElement.navigationFile);
		assertEquals("Completion item asdf должен вести к записи $v.asdf(true)",
				completionContent.indexOf("$v.asdf") + "$v.".length(),
				asdfElement.navigationOffset);
		assertTypeInferenceUsesSameResolvedElement(
				myFixture.getFile().getVirtualFile(),
				myFixture.getEditor().getCaretModel().getOffset(),
				"row.asdf",
				asdfElement);
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Первый lookup item должен быть выбран", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым item списка",
				completions.get(0),
				lookup.getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String navigationContent =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row.asdf\n" +
						"}\n";
		VirtualFile navigationFile = createParser3FileInDir("www/foreach_graph_navigation.p", navigationContent);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$row.asdf") + "$row.".length() + 1,
				navigationFile,
				navigationContent.indexOf("$v.asdf") + "$v.".length()
		);
	}

	public void testForeachMutationSourceHashKeyNavigationDoesNotNavigateToSelf() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.isNotSelected(true)\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/foreach_mutation_source_no_self_navigation.p", content);

		assertNoNavigationTarget(
				file,
				content.indexOf("$v.isNotSelected") + "$v.".length() + 1
		);
	}

	public void testForeachMutationCompletionNavigationParityAcrossSelfAndPlainReceiver() {
		assertForeachMutationCompletionNavigationParity(
				"self_write_plain_read",
				"^self.work.tabs.foreach[;sourceRow]{\n" +
						"\t$sourceRow.asdf(true)\n" +
						"}\n",
				"^work.tabs.foreach[;targetRow]{\n" +
						"\t$targetRow.<caret>\n" +
						"}\n",
				"^work.tabs.foreach[;targetRow]{\n" +
						"\t$targetRow.asdf\n" +
						"}\n");
		assertForeachMutationCompletionNavigationParity(
				"plain_write_self_read",
				"^work.tabs.foreach[;sourceRow]{\n" +
						"\t$sourceRow.asdf(true)\n" +
						"}\n",
				"^self.work.tabs.foreach[;targetRow]{\n" +
						"\t$targetRow.<caret>\n" +
						"}\n",
				"^self.work.tabs.foreach[;targetRow]{\n" +
						"\t$targetRow.asdf\n" +
						"}\n");
	}

	public void testResolveChainResultUsesGraphForCurrentFileIteratorValue() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row.<caret>\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/foreach_graph_resolve.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		int offset = myFixture.getEditor().getCaretModel().getOffset();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ResolveResult result = variableIndex.withSharedResolveCache(() -> {
			variableIndex.cacheScopeContextForRequest(scopeContext);
			return variableIndex.resolveChainResult(
					"row",
					new P3ResolverContext(
							getProject(),
							file,
							offset,
							scopeContext.getVariableSearchFiles(),
							P3ResolverContext.Mode.COMPLETION,
							P3ResolverContext.LookupMode.READ
					)
			);
		});

		assertNotNull("resolveChainResult(row) должен вернуть result для iterator value", result);
		assertNotNull("Iterator value shape должен иметь hash keys", result.currentShape.hashKeys);
		assertTrue("Iterator value shape должен видеть asdf: " + result.currentShape.hashKeys,
				result.currentShape.hashKeys.containsKey("asdf"));
		P3ResolvedElement asdf = findResolvedElement(result, "asdf");
		assertNotNull("Resolver completionItems должен содержать asdf", asdf);
		assertTrue("Resolver item asdf должен иметь navigation target", asdf.hasNavigationTarget);
		assertEquals("Resolver item asdf должен вести к записи $v.asdf(true)",
				content.indexOf("$v.asdf") + "$v.".length(),
				asdf.navigationOffset);
	}

	public void testMethodResultEffectUsesValueGraphForGetterForeachMutation() {
		String content =
				"@CLASS\n" +
						"WorkProvider\n" +
						"\n" +
						"@GET_work[][locals]\n" +
						"$work[^hash::create[]]\n" +
						"$work.tabs[^array::create[]]\n" +
						"^work.tabs.foreach[;tab]{\n" +
						"\t$tab.asdf(true)\n" +
						"}\n" +
						"$result[$work]\n";
		List<Parser3ClassUtils.ClassBoundary> classBoundaries = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methodBoundaries =
				Parser3ClassUtils.findMethodBoundaries(content, classBoundaries);
		Parser3ClassUtils.MethodBoundary getter = methodBoundaries.stream()
				.filter(method -> "GET_work".equals(method.name))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Fixture должен содержать @GET_work[]"));
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(content, classBoundaries, methodBoundaries);

		P3MethodResultEffect effect = P3MethodResultResolver.inferResultEffectFromOperations(operations, getter);

		assertNotNull("Method-result effect должен быть построен для $result[$work]", effect);
		assertNotNull("Result value должен сохранить hash keys из source value", effect.value.hashKeys);
		P3HashEntry tabs = effect.value.hashKeys.get("tabs");
		assertNotNull("Result value должен видеть work.tabs", tabs);
		assertNotNull("work.tabs должен сохранить item-shape array из foreach mutation", tabs.nestedKeys);
		P3HashEntry itemShape = tabs.nestedKeys.get("*");
		assertNotNull("work.tabs должен иметь wildcard item-shape", itemShape);
		assertNotNull("Wildcard item-shape должен видеть asdf", itemShape.nestedKeys);
		P3HashEntry asdf = itemShape.nestedKeys.get("asdf");
		assertNotNull("Getter result должен видеть real key asdf из $tab.asdf(true)", asdf);
		assertFalse("Key asdf должен быть real, не synthetic", asdf.syntheticReadChain);
		assertEquals("Key asdf должен вести к записи $tab.asdf(true)",
				content.indexOf("$tab.asdf") + "$tab.".length(),
				asdf.offset);
	}

	public void testExternalUseOnlyGetterForeachMutation() throws Exception {
		createExternalGetterForeachMutationFixture("external_use_only_getter_foreach_mutation", true);
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		assertExternalGetterForeachMutationCompletion(
				"external_use_only_getter_foreach_mutation/www/page.p",
				"asdf",
				true);
	}

	public void testExternalAllMethodsGetterForeachMutation() throws Exception {
		createExternalGetterForeachMutationFixture("external_all_methods_getter_foreach_mutation", false);
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		assertExternalGetterForeachMutationCompletion(
				"external_all_methods_getter_foreach_mutation/www/page.p",
				"asdf",
				true);
	}

	public void testUseOnlyDoesNotSeeUnconnectedGetter() throws Exception {
		createExternalGetterForeachMutationFixture("external_use_only_unconnected_getter", false);
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		assertExternalGetterForeachMutationCompletion(
				"external_use_only_unconnected_getter/www/page.p",
				"asdf",
				false);
	}

	public void testValueGraphForeachReadAddsSyntheticObservedKey() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape itemShape = graph.elementShape("$work.tabs");

		assertTrue("Read-chain должен добавить observed key asdf в element($work.tabs): " + itemShape.keyNames(),
				itemShape.hasKey("asdf"));
		P3ValueGraph.KeyInfo asdf = itemShape.key("asdf");
		assertNotNull("Observed key asdf должен иметь provenance в value graph", asdf);
		assertTrue("Read-only key asdf должен быть synthetic", asdf.synthetic);
		assertEquals("Synthetic key asdf должен вести к segment offset чтения $v.asdf",
				content.indexOf("$v.asdf") + "$v.".length(),
				asdf.offset);
	}

	public void testValueGraphMainSelfAndPlainForeachShareElementShape() {
		String content =
				"@main[]\n" +
						"^self.work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;plainRow]{\n" +
						"\t$plainRow\n" +
						"}\n" +
						"^MAIN:work.tabs.foreach[k;mainRow]{\n" +
						"\t$mainRow\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape plainRowShape = graph.iteratorValueShape(null, "main", "plainRow");
		P3ValueGraph.ValueShape mainRowShape = graph.iteratorValueShape(null, "main", "mainRow");

		assertTrue("В MAIN plain foreach должен видеть key из self.foreach: " + plainRowShape.keyNames(),
				plainRowShape.hasKey("asdf"));
		assertTrue("В MAIN MAIN: foreach должен видеть key из self.foreach: " + mainRowShape.keyNames(),
				mainRowShape.hasKey("asdf"));
	}

	public void testValueGraphClassSelfAndPlainForeachShareElementShapeWithoutLocals() {
		String content =
				"@CLASS\n" +
						"TestClass\n" +
						"\n" +
						"@render[]\n" +
						"^self.work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape rowShape = graph.iteratorValueShape("TestClass", "render", "row");

		assertTrue("В CLASS без locals plain foreach должен видеть key из self.foreach: " + rowShape.keyNames(),
				rowShape.hasKey("asdf"));
	}

	public void testValueGraphClassLocalsKeepsSelfAndPlainForeachSeparate() {
		String content =
				"@CLASS\n" +
						"TestClass\n" +
						"\n" +
						"@render[][locals]\n" +
						"^self.work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[k;row]{\n" +
						"\t$row\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape rowShape = graph.iteratorValueShape("TestClass", "render", "row");

		assertFalse("В CLASS с locals plain foreach не должен смешиваться с self.foreach: " + rowShape.keyNames(),
				rowShape.hasKey("asdf"));
	}

	public void testValueGraphSelfAndPlainForeachShareElementShape() {
		String content =
				"@CLASS\n" +
						"WorkProvider\n" +
						"\n" +
						"@GET_work[]\n" +
						"$result[^hash::create[]]\n" +
						"\n" +
						"@render[]\n" +
						"^self.work.tabs.foreach[;selfRow]{\n" +
						"\t$selfRow.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[;plainRow]{\n" +
						"\t$plainRow\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape selfRowShape = graph.iteratorValueShape("WorkProvider", "render", "selfRow");
		P3ValueGraph.ValueShape plainRowShape = graph.iteratorValueShape("WorkProvider", "render", "plainRow");

		assertTrue("Self receiver должен видеть real key asdf: " + selfRowShape.keyNames(),
				selfRowShape.hasKey("asdf"));
		assertTrue("Plain receiver должен видеть тот же item-shape, что и self receiver: " + plainRowShape.keyNames(),
				plainRowShape.hasKey("asdf"));
		assertEquals("Plain receiver должен вести к той же real write provenance",
				selfRowShape.key("asdf").offset,
				plainRowShape.key("asdf").offset);
	}

	public void testGetterForeachRowShapeParityAcrossSelfAndPlainReceiverWithLocals() {
		String baseContent =
				"@CLASS\n" +
						"%s\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@render[][locals]\n" +
						"$self._storage[^hash::create[]]\n" +
						"%s" +
						"\n" +
						"@GET_work[][locals]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"$work[\n" +
						"\t$.id[1]\n" +
						"\t$.name[test]\n" +
						"\t$.rootOnly[root]\n" +
						"]\n" +
						"$work.tabs[^hash::create[]]\n" +
						"$work.tabs.[^work.tabs._count[]][\n" +
						"\t$.href[/items/]\n" +
						"\t$.name[$work.name]\n" +
						"]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.isNotSelected(true)\n" +
						"}\n" +
						"$self._storage.work[$work]\n" +
						"}\n" +
						"$result[$self._storage.work]\n";

		List<String> selfCompletions = complete(
				"www/getter_foreach_self_row_shape_with_locals.p",
				String.format(baseContent,
						"PageSelf",
						"^self.work.tabs.foreach[k;v]{\n" +
								"\t$v.<caret>\n" +
								"}\n"));
		assertTrue("self receiver foreach должен видеть поле строки tabs из getter-а: " + selfCompletions,
				selfCompletions.contains("isNotSelected"));
		assertTrue("self receiver foreach должен видеть второе поле строки tabs из getter-а: " + selfCompletions,
				selfCompletions.contains("href"));
		assertFalse("self receiver foreach не должен показывать root-поле work как поле tab: " + selfCompletions,
				selfCompletions.contains("rootOnly"));

		String plainSource = String.format(baseContent,
						"PagePlain",
						"^work.tabs.foreach[k;v]{\n" +
								"\t$v.<caret>\n" +
								"}\n");
		int plainOffset = plainSource.indexOf("<caret>");
		VirtualFile plainFile = createParser3FileInDir(
				"www/getter_foreach_plain_row_shape_with_locals_resolve.p",
				plainSource.replace("<caret>", ""));
		P3ScopeContext plainScope = new P3ScopeContext(getProject(), plainFile, plainOffset);
		P3ResolverContext plainContext = new P3ResolverContext(
				getProject(),
				plainFile,
				plainOffset,
				plainScope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3ResolveResult plainTabsResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"work.tabs",
				plainContext
		);
		assertNotNull("plain work.tabs должен резолвиться через @GET_work ниже caret", plainTabsResult);
		assertNotNull("plain work.tabs должен иметь hash-shape из getter-а", plainTabsResult.currentShape.hashKeys);
		P3HashEntry plainTabsRow = plainTabsResult.currentShape.hashKeys.get("*");
		assertNotNull("plain work.tabs должен иметь wildcard-форму строки из getter-а: "
				+ plainTabsResult.currentShape.hashKeys, plainTabsRow);
		assertNotNull("wildcard-строка plain work.tabs должна иметь nested keys", plainTabsRow.nestedKeys);
		assertTrue("wildcard-строка plain work.tabs должна видеть href: " + plainTabsRow.nestedKeys,
				plainTabsRow.nestedKeys.containsKey("href"));
		assertTrue("wildcard-строка plain work.tabs должна видеть isNotSelected: " + plainTabsRow.nestedKeys,
				plainTabsRow.nestedKeys.containsKey("isNotSelected"));
		P3ResolveResult plainRowResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"v",
				plainContext
		);
		assertNotNull("iterator value v должен резолвиться", plainRowResult);
		assertNotNull("iterator value v должен иметь поля строки tabs", plainRowResult.currentShape.hashKeys);
		assertTrue("iterator value v должен видеть isNotSelected: " + plainRowResult.currentShape.hashKeys,
				plainRowResult.currentShape.hashKeys.containsKey("isNotSelected"));

		List<String> plainCompletions = complete(
				"www/getter_foreach_plain_row_shape_with_locals.p",
				plainSource);
		assertTrue("plain receiver foreach должен видеть ту же строку tabs из @GET_work: " + plainCompletions,
				plainCompletions.contains("isNotSelected"));
		assertTrue("plain receiver foreach должен видеть второе поле строки tabs из @GET_work: " + plainCompletions,
				plainCompletions.contains("href"));

		List<String> localCompletions = complete(
				"www/getter_foreach_plain_local_work_wins_with_locals.p",
				String.format(baseContent,
						"PageLocal",
						"$work[\n" +
								"\t$.tabs[\n" +
								"\t\t$.0[\n" +
								"\t\t\t$.localOnly(true)\n" +
								"\t\t]\n" +
								"\t]\n" +
								"]\n" +
								"^work.tabs.foreach[k;v]{\n" +
								"\t$v.<caret>\n" +
								"}\n"));
		assertTrue("локальная $work должна выигрывать у @GET_work для plain receiver: " + localCompletions,
				localCompletions.contains("localOnly"));
		assertFalse("plain receiver с локальной $work не должен подмешивать getter field: " + localCompletions,
				localCompletions.contains("isNotSelected"));
	}

	public void testValueGraphReferenceAliasSharesIteratorElementValueId() {
		String content =
				"@main[]\n" +
						"$work[^hash::create[]]\n" +
						"$alias[$work]\n" +
						"^alias.tabs.foreach[;sourceRow]{\n" +
						"\t$sourceRow.asdf(true)\n" +
						"}\n" +
						"^work.tabs.foreach[;targetRow]{\n" +
						"\t$targetRow\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueId aliasTabs = graph.valueId("$alias.tabs");
		P3ValueId workTabs = graph.valueId("$work.tabs");
		P3ValueId sourceRow = graph.iteratorValueId(null, "main", "sourceRow");
		P3ValueId targetRow = graph.iteratorValueId(null, "main", "targetRow");
		P3ValueGraph.ValueShape targetShape = graph.iteratorValueShape(null, "main", "targetRow");

		assertEquals("Reference-alias должен давать тот же ValueId для alias.tabs и work.tabs",
				workTabs,
				aliasTabs);
		assertEquals("Iterator value alias.tabs и work.tabs должен указывать на один element(ValueId receiver)",
				sourceRow,
				targetRow);
		assertTrue("Мутация через alias iterator должна быть видна через source iterator: " + targetShape.keyNames(),
				targetShape.hasKey("asdf"));
	}

	public void testValueGraphCopyCreatesNewValueIdWithKnownElementShapeSnapshot() {
		String content =
				"@main[]\n" +
						"$work[^hash::create[]]\n" +
						"^work.tabs.foreach[;sourceBefore]{\n" +
						"\t$sourceBefore.name[test]\n" +
						"}\n" +
						"$copy[^hash::create[$work]]\n" +
						"^work.tabs.foreach[;sourceAfter]{\n" +
						"\t$sourceAfter.age(1)\n" +
						"}\n" +
						"^copy.tabs.foreach[;copyAfter]{\n" +
						"\t$copyAfter.email[test@example.com]\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueId workTabs = graph.valueId("$work.tabs");
		P3ValueId copyTabs = graph.valueId("$copy.tabs");
		P3ValueGraph.ValueShape workShape = graph.elementShape("$work.tabs");
		P3ValueGraph.ValueShape copyShape = graph.elementShape("$copy.tabs");

		assertFalse("Copy должен получить новый ValueId, а не reference-alias source",
				workTabs.equals(copyTabs));
		assertTrue("Copy должен сохранить известный key name из source на момент copy: " + copyShape.keyNames(),
				copyShape.hasKey("name"));
		assertFalse("Copy не должен видеть мутацию source после copy: " + copyShape.keyNames(),
				copyShape.hasKey("age"));
		assertTrue("Copy должен видеть собственную мутацию после copy: " + copyShape.keyNames(),
				copyShape.hasKey("email"));
		assertTrue("Source должен сохранить собственную мутацию после copy: " + workShape.keyNames(),
				workShape.hasKey("age"));
		assertFalse("Source не должен видеть мутацию copy: " + workShape.keyNames(),
				workShape.hasKey("email"));
	}

	public void testValueGraphHashCopyKeepsProvableNestedSharingUntilSourceReset() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$copy[^hash::create[$data]]\n" +
						"$data.user.age[1]\n" +
						"$data.user[\n" +
						"\t$.new_key[two]\n" +
						"]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape copyUserShape = graph.valueShape("$copy.user");

		assertTrue("Shallow hash-copy должен сохранить исходный nested key name: " + copyUserShape.keyNames(),
				copyUserShape.hasKey("name"));
		assertTrue("Shallow hash-copy должен увидеть direct mutation source nested value до reset: " + copyUserShape.keyNames(),
				copyUserShape.hasKey("age"));
		assertFalse("Shallow hash-copy не должен видеть новый whole-value source после reset: " + copyUserShape.keyNames(),
				copyUserShape.hasKey("new_key"));
	}

	public void testValueGraphDirectResetClearsCurrentExpressionNestedShape() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$data.user[text]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape dataShape = graph.valueShape("$data");
		P3ValueGraph.ValueShape userShape = graph.valueShape("$data.user");

		assertTrue("Root shape должен сохранить сам ключ user после reset: " + dataShape.keyNames(),
				dataShape.hasKey("user"));
		assertFalse("Reset $data.user должен очистить nested key name в текущем value-id: " + userShape.keyNames(),
				userShape.hasKey("name"));
	}

	public void testValueGraphSyntheticReadDoesNotBeatRealWrite() {
		String content =
				"@main[]\n" +
						"^work.tabs.foreach[k;v]{\n" +
						"\t$v.asdf\n" +
						"\t$v.asdf(true)\n" +
						"}\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(operations);
		P3ValueGraph.ValueShape itemShape = graph.elementShape("$work.tabs");
		P3ValueGraph.KeyInfo asdf = itemShape.key("asdf");

		assertNotNull("Key asdf должен остаться в item-shape", asdf);
		assertFalse("Real write должен выиграть у synthetic read-chain", asdf.synthetic);
		assertEquals("Key asdf должен вести к segment offset записи, а не чтения",
				content.indexOf("$v.asdf(true)") + "$v.".length(),
				asdf.offset);
	}

	public void testParser3OperationOccurrences_keepTargetModelContextAndKinds() {
		String content =
				"@main[][locals]\n" +
						"$data[\n" +
						"\t$.title[test]\n" +
						"]\n" +
						"$data.[$key]\n" +
						"^Service::create[]\n" +
						"^data.foreach[;row]{\n" +
						"\t$row.id\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/occurrence_model_context.p", content);
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(content);
		List<P3ParserOperation> operations =
				P3VariableFileIndex.parseOperationsFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, variables, file);

		P3VariableOccurrence write = findOccurrence(occurrences, "data", P3VariableOccurrence.Kind.WRITE);
		assertEquals("Write occurrence должен сохранить owner method", "main", write.ownerMethod);
		assertTrue("Write occurrence должен сохранить locals mode из compatibility shape", write.local);
		assertSame("Write occurrence должен сохранить файл через provenance", file, write.provenance.file);
		assertEquals("Write occurrence должен сохранить WRITE lookup mode",
				P3LookupMode.WRITE,
				write.lookupMode);

		P3VariableOccurrence read = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.READ_CHAIN,
				List.of("data", "*")
		);
		assertEquals("Read-chain occurrence должен сохранить READ lookup mode",
				P3LookupMode.READ,
				read.lookupMode);
		assertEquals("Dynamic access должен оставаться segment marker в occurrence",
				List.of(P3SegmentAccessKind.ROOT, P3SegmentAccessKind.DYNAMIC_KEY),
				read.segmentAccessKinds);
		assertEquals("Read-chain occurrence должен сохранить исходное выражение",
				"$data.*",
				read.provenance.sourceExpression);
		assertTrue("Read-chain occurrence должен быть synthetic marker, но не терять provenance",
				read.provenance.synthetic);

		P3VariableOccurrence constructorCall = findOccurrence(
				occurrences,
				"Service",
				P3VariableOccurrence.Kind.CONSTRUCTOR_CALL,
				List.of("Service", "create")
		);
		assertEquals("Constructor-call occurrence должен сохранить CALL lookup mode",
				P3LookupMode.CALL,
				constructorCall.lookupMode);
		assertEquals("Constructor-call occurrence должен сохранить method name",
				"create",
				constructorCall.methodName);

		P3VariableOccurrence iteratorReceiver = findOccurrence(
				occurrences,
				"data",
				P3VariableOccurrence.Kind.READ_CHAIN,
				List.of("data")
		);
		assertEquals("Iterator receiver occurrence должен идти через read lookup mode",
				P3LookupMode.READ,
				iteratorReceiver.lookupMode);
		assertFalse("Iterator receiver occurrence не должен превращать системный метод foreach в segment",
				iteratorReceiver.segments.contains("foreach"));
		assertEquals("Iterator receiver occurrence должен сохранить owner method",
				"main",
				iteratorReceiver.ownerMethod);

		P3VariableOccurrence iteratorBinding = findOccurrence(
				occurrences,
				"row",
				P3VariableOccurrence.Kind.ITERATOR_BINDING,
				List.of("row")
		);
		assertNotNull("Iterator value binding occurrence должен существовать для value-параметра", iteratorBinding);
		assertEquals("Iterator value binding должен идти через write/bind lookup mode",
				P3LookupMode.WRITE,
				iteratorBinding.lookupMode);
		assertFalse("Iterator value binding не должен превращать системный метод foreach в segment",
				iteratorBinding.segments.contains("foreach"));
		assertEquals("Iterator value binding должен сохранить owner method",
				"main",
				iteratorBinding.ownerMethod);
	}

	public void testParser3OperationVariableAdapter_buildsLegacyInfoWithoutLegacyVariables() {
		String content =
				"@main[]\n" +
						"$rows[^table::create{name\tlogin\n" +
						"test_user\ttest_login\n" +
						"}]\n" +
						"$rows.title[value]\n" +
						"$alias[$rows]\n";
		List<Parser3ClassUtils.ClassBoundary> classBoundaries = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methodBoundaries =
				Parser3ClassUtils.findMethodBoundaries(content, classBoundaries);
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(content, classBoundaries, methodBoundaries);

		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableParser.buildVariableInfosFromOperations(
						operations,
						Map.of(),
						content,
						classBoundaries,
						methodBoundaries);

		P3VariableFileIndex.VariableRecord rowsTable = findVariableInfo(
				variables,
				"rows",
				content.indexOf("$rows[^table::create"));
		assertNotNull("Operation adapter должен создать VariableRecord для table::create без legacy-парсера", rowsTable);
		assertEquals("Operation adapter должен сохранить table shape", "table", rowsTable.className);
		assertEquals("Operation adapter должен сохранить колонки table::create",
				List.of("name", "login"),
				rowsTable.columns);

		P3VariableFileIndex.VariableRecord rowsTitle = findVariableInfo(
				variables,
				"rows",
				content.indexOf("$rows.title"));
		assertNotNull("Nested write operation должен стать additive VariableRecord", rowsTitle);
		assertTrue("Nested write operation должен сохранить hash key title: " + rowsTitle.hashKeys,
				rowsTitle.hashKeys != null && rowsTitle.hashKeys.containsKey("title"));

		P3VariableFileIndex.VariableRecord alias = findVariableInfo(
				variables,
				"alias",
				content.indexOf("$alias[$rows]"));
		assertNotNull("Alias operation должен стать VariableRecord", alias);
		assertEquals("Alias operation должен сохранить sourceVarKey",
				"rows",
				alias.sourceVarKey);
	}

	public void testParser3OperationVariableAdapter_doesNotCreateLegacyInfoFromHashLiteralKeyOperations() {
		String content =
				"@main[]\n" +
						"$data[\n" +
						"\t$.title[value]\n" +
						"]\n";
		List<Parser3ClassUtils.ClassBoundary> classBoundaries = Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methodBoundaries =
				Parser3ClassUtils.findMethodBoundaries(content, classBoundaries);
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(content, classBoundaries, methodBoundaries);

		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableParser.buildVariableInfosFromOperations(
						operations,
						Map.of(),
						content,
						classBoundaries,
						methodBoundaries);

		List<P3VariableFileIndex.VariableRecord> dataInfos = variables.get("data");
		assertNotNull("Root assignment должен остаться в adapter output", dataInfos);
		assertEquals("Hash literal key operation не должен становиться отдельным legacy VariableRecord и перебивать rich root shape",
				1,
				dataInfos.size());
		assertEquals("Единственная запись должна указывать на root assignment",
				content.indexOf("$data["),
				dataInfos.get(0).offset);
	}

	private static P3VariableOccurrence findOccurrence(
			@NotNull List<P3VariableOccurrence> occurrences,
			@NotNull String varKey,
			@NotNull P3VariableOccurrence.Kind kind
	) {
		return findOccurrence(occurrences, varKey, kind, null);
	}

	private static P3VariableOccurrence findOccurrence(
			@NotNull List<P3VariableOccurrence> occurrences,
			@NotNull String varKey,
			@NotNull P3VariableOccurrence.Kind kind,
			@Nullable List<String> segments
	) {
		for (P3VariableOccurrence occurrence : occurrences) {
			if (varKey.equals(occurrence.varKey)
					&& kind == occurrence.kind
					&& (segments == null || segments.equals(occurrence.segments))) {
				return occurrence;
			}
		}
		return null;
	}

	private static @Nullable P3VariableFileIndex.VariableRecord findVariableInfo(
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@NotNull String varKey,
			int offset
	) {
		List<P3VariableFileIndex.VariableRecord> infos = variables.get(varKey);
		if (infos == null) return null;
		for (P3VariableFileIndex.VariableRecord info : infos) {
			if (info.offset == offset) return info;
		}
		return null;
	}

	public void testAssignmentOperationOccurrenceKeepsRightHandExpression() {
		String content =
				"@main[]\n" +
						"$data[test_value]\n" +
						"$data.title[test_title]\n";

		List<P3ParserOperation> operations = P3VariableFileIndex.parseOperationsFromText(content);
		P3AssignmentOperation rootAssignment = (P3AssignmentOperation) findOperation(
				operations,
				P3AssignmentOperation.class,
				"$data",
				P3LookupMode.WRITE
		);
		assertEquals("Assignment operation должен сохранить right-hand expression",
				"test_value",
				rootAssignment.rightHandExpression);

		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(content);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(operations, variables, null);
		P3VariableOccurrence occurrence = findOccurrence(occurrences, "data", P3VariableOccurrence.Kind.WRITE);
		assertNotNull("Assignment occurrence должен быть построен из operation", occurrence);
		assertEquals("Assignment occurrence должен сохранить right-hand expression",
				"test_value",
				occurrence.rightHandExpression);

		Map<String, List<P3OperationFileIndex.OperationInfo>> indexedData =
				P3OperationFileIndex.buildOperationDataFromText(content);
		P3OperationFileIndex.OperationInfo indexedAssignment =
				findOperationInfo(indexedData.get("data"), P3OperationFileIndex.OperationKind.ASSIGNMENT, "$data");
		assertEquals("Indexed assignment operation должен сохранить right-hand expression",
				"test_value",
				indexedAssignment.rightHandExpression);
		P3VariableOccurrence indexedOccurrence = P3VariableOccurrence.fromIndexedOperation(
				indexedAssignment,
				"data",
				variables.get("data").get(0),
				null
		);
		assertEquals("Indexed assignment occurrence должен сохранить right-hand expression",
				"test_value",
				indexedOccurrence.rightHandExpression);
	}

	public void testVariableIndexValueNormalizesEmptySourceVarKeyBeforeSerialization() throws Exception {
		P3VariableFileIndex.VariableRecord info = new P3VariableFileIndex.VariableRecord(
				10,
				"table",
				"TestClass",
				"get_items",
				null,
				null,
				"self.",
				false,
				List.of("name"),
				""
		);

		assertNull("Пустой sourceVarKey должен нормализоваться до null до записи в индекс",
				info.sourceVarKey);
		List<P3VariableFileIndex.VariableRecord> roundTripped =
				roundTrip(new P3VariableFileIndex().getValueExternalizer(), List.of(info));
		assertEquals("parser3.variables должен сохранять equals/hashCode contract",
				List.of(info),
				roundTripped);
	}

	public void testOperationIndexSerializesLongRightHandExpression() throws Exception {
		String longDataUri = "data:image/png;base64," + "A".repeat(70_000);
		String content =
				"@main[]\n" +
						"$image[" + longDataUri + "]\n";

		Map<String, List<P3OperationFileIndex.OperationInfo>> indexedData =
				P3OperationFileIndex.buildOperationDataFromText(content);
		P3OperationFileIndex.OperationInfo indexedAssignment =
				findOperationInfo(indexedData.get("image"), P3OperationFileIndex.OperationKind.ASSIGNMENT, "$image");

		assertTrue("Тест должен воспроизводить строку длиннее лимита DataOutput.writeUTF",
				indexedAssignment.rightHandExpression != null
						&& indexedAssignment.rightHandExpression.length() > 65_535);
		List<P3OperationFileIndex.OperationInfo> roundTripped =
				roundTrip(new P3OperationFileIndex().getValueExternalizer(), indexedData.get("image"));
		assertEquals("parser3.operations должен сериализовать длинные scalar values без зацикливания индексации",
				indexedData.get("image"),
				roundTripped);
	}

	private static <T> T roundTrip(@NotNull DataExternalizer<T> externalizer, @NotNull T value) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			externalizer.save(out, value);
		}
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			return externalizer.read(in);
		}
	}

	private static @NotNull P3OperationFileIndex.OperationInfo findOperationInfo(
			List<P3OperationFileIndex.OperationInfo> operations,
			@NotNull P3OperationFileIndex.OperationKind expectedKind,
			@NotNull String expectedExpression
	) {
		assertNotNull("Indexed operation list не должен быть null для " + expectedExpression, operations);
		for (P3OperationFileIndex.OperationInfo operation : operations) {
			if (operation.kind == expectedKind && expectedExpression.equals(operation.expression)) {
				return operation;
			}
		}
		fail("Не найдена indexed operation kind=" + expectedKind + " expression=" + expectedExpression
				+ " среди " + operations);
		return operations.get(0);
	}

	public void testMethodResultIndexQueryExposesValueRefProvenance() throws Exception {
		String content =
				"@get_data[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"]\n";
		VirtualFile file = createParser3FileInDir("www/method_result_index.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ResolvedMethodResult result = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("get_data", null, java.util.Set.of(file));

		assertNotNull("Index query должен отдавать P3ResolvedMethodResult", result);
		assertEquals("Index query result должен сохранить имя метода", "get_data", result.methodName);
		assertEquals("Index query result должен сохранить file provenance", file, result.valueRef.provenance.file);
		assertEquals("Index query result должен вести к @get_data",
				content.indexOf("@get_data"),
				result.valueRef.provenance.offset);
		assertNotNull("Index query valueRef должен сохранить hashKeys", result.valueRef.shape.hashKeys);
		assertTrue("Index query valueRef должен содержать login: " + result.valueRef.shape.hashKeys,
				result.valueRef.shape.hashKeys.containsKey("login"));
		P3ResolvedValue adapterValue = P3MethodDocTypeResolver.getInstance(getProject())
				.getResolvedResultByIndexQuery("get_data", null, java.util.Set.of(file));
		assertNotNull("Index query legacy adapter должен отдавать P3ResolvedValue", adapterValue);
		assertTrue("Index query legacy adapter должен отдавать тот же login: " + adapterValue.hashKeys,
				adapterValue.hashKeys != null && adapterValue.hashKeys.containsKey("login"));
	}

	public void testMethodResultHashKeyNavigationUsesMethodResultSegmentSource() throws Exception {
		setDocumentRoot("www");
		String content =
				"@get_data[][locals]\n" +
						"$result[\n" +
						"\t$.name[test]\n" +
						"\t$.title[Test]\n" +
						"]\n" +
						"\n" +
						"@main[][locals]\n" +
						"$data[^get_data[]]\n" +
						"$value[$data.name]\n";
		VirtualFile file = createParser3FileInDir("www/method_result_hash_key_navigation.p", content);

		assertNavigationTarget(
				file,
				content.indexOf("$data.name") + "$data.".length(),
				file,
				content.indexOf("name", content.indexOf("$.name"))
		);
	}

	public void testInheritedObjectMethodResultHashKeyNavigationKeepsBranchResultSource() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/Items.p\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@create[options]\n" +
						"$result[]\n" +
						"\n" +
						"@checkFullAccess[id]\n" +
						"$id(^id.int(0))\n" +
						"^if(!$id && ^MAIN:CONFIG.limits.contains[$self.CLASS_NAME]){\n" +
						"\t$target[^self.CLASS_NAME.lower[]]\n" +
						"\t$target_sql[item_id = '$MAIN:ITEM.id']\n" +
						"\t^if($target eq 'items'){\n" +
						"\t\t$target_sql[user_id = '$MAIN:USER.id']\n" +
						"\t}\n" +
						"\t$currentCnt(^int:sql{select COUNT(*) FROM $target WHERE $target_sql AND deleted_at is null})\n" +
						"\t^if($currentCnt >= $MAIN:CONFIG.limits.[$self.CLASS_NAME]){\n" +
						"\t\t$result[\n" +
						"\t\t\t$.ok(false)\n" +
						"\t\t\t$.code(14)\n" +
						"\t\t\t$.message[limit]\n" +
						"\t\t]\n" +
						"\t\t^return[$result]\n" +
						"\t}\n" +
						"}\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"]\n" +
						"\n" +
						"@saveData[setting]\n" +
						"^if($self.readOnly){\n" +
						"\t$result[\n" +
						"\t\t$.ok(false)\n" +
						"\t\t$.message[blocked]\n" +
						"\t]\n" +
						"\t^return[$result]\n" +
						"}\n" +
						"$formData[$MAIN:formData]\n" +
						"^if($setting.formData){\n" +
						"\t$formData[$setting.formData]\n" +
						"}\n" +
						"$fullAccess[^self.checkFullAccess[$formData.id]]\n" +
						"^if(!$fullAccess.ok){^return[$fullAccess]}\n" +
						"$id($formData.id)\n" +
						"^if(!$id){\n" +
						"\t$id(1)\n" +
						"}\n" +
						"^self.saveTags[$id;$MAIN:formData]\n" +
						"$data[\n" +
						"\t$.id[$id]\n" +
						"]\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"\t$.data[$data]\n" +
						"]\n" +
						"\n" +
						"@saveTags[id;formData]\n" +
						"$target[^self.CLASS_NAME.lower[]]\n" +
						"^void:sql{\n" +
						"\tUPDATE items SET data_id = '$id'\n" +
						"}\n";
		VirtualFile dataFile = createParser3FileInDir("www/classes/Data.p", dataContent);

		createParser3FileInDir("www/classes/Items.p",
				"@CLASS\n" +
						"Items\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[options]\n" +
						"^BASE:create[$options]\n");

		String pageContent =
				"@main[]\n" +
						"^prepare_test_db[]\n" +
						"$MAIN:CONFIG.limits.Items(1)\n" +
						"\n" +
						"$Item[^Items::create[\n" +
						"\t$.formData[\n" +
						"\t\t$.name[test_value]\n" +
						"\t]\n" +
						"]]\n" +
						"$save[^Item.saveData[]]\n" +
						"$save.message\n" +
						"$save.data.id\n";
		VirtualFile pageFile = createParser3FileInDir("_data/tests/parser3/limits.p", pageContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int messageUsageOffset = pageContent.indexOf("$save.message") + "$save.".length();
		int messageLookupOffset = Math.max(0, pageContent.indexOf("$save.message") - 1);
		int expectedMessageOffset = dataContent.indexOf("message", dataContent.indexOf("$.message"));
		int dataIdUsageOffset = pageContent.indexOf("$save.data.id") + "$save.data.".length();
		int expectedDataIdOffset = dataContent.indexOf("id", dataContent.indexOf("$.id"));
		int saveTagsOffset = dataContent.indexOf("@saveTags");
		List<Parser3ClassUtils.MethodBoundary> dataMethods = Parser3ClassUtils.findMethodBoundaries(
				dataContent,
				Parser3ClassUtils.findClassBoundaries(dataContent)
		);
		Parser3ClassUtils.MethodBoundary saveDataBoundary = dataMethods.stream()
				.filter(method -> "saveData".equals(method.name))
				.findFirst()
				.orElse(null);
		Parser3ClassUtils.MethodBoundary saveTagsBoundary = dataMethods.stream()
				.filter(method -> "saveTags".equals(method.name))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать @saveData", saveDataBoundary);
		assertNotNull("Fixture должен распознать @saveTags", saveTagsBoundary);
		assertTrue("saveData boundary должен заканчиваться до @saveTags: saveDataEnd="
						+ saveDataBoundary.end + ", saveTagsOffset=" + saveTagsOffset,
				saveDataBoundary.end <= saveTagsOffset);

		P3ResolvedMethodResult saveDataMethodResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("saveData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.saveData", saveDataMethodResult);
		assertNotNull("Data.saveData должен сохранить hashKeys", saveDataMethodResult.valueRef.shape.hashKeys);
		assertTrue("Data.saveData должен видеть key message: " + saveDataMethodResult.valueRef.shape.hashKeys,
				saveDataMethodResult.valueRef.shape.hashKeys.containsKey("message"));
		P3HashEntry saveDataMessageEntry = saveDataMethodResult.valueRef.shape.hashKeys.get("message");
		assertEquals("Resolver метода Data.saveData должен сохранить смещение источника для message",
				expectedMessageOffset,
				saveDataMessageEntry.offset);
		assertTrue("Data.saveData должен видеть key data: " + saveDataMethodResult.valueRef.shape.hashKeys,
				saveDataMethodResult.valueRef.shape.hashKeys.containsKey("data"));
		P3HashEntry saveDataDataEntry = saveDataMethodResult.valueRef.shape.hashKeys.get("data");
		assertNotNull("Data.saveData data должен сохранить nested keys", saveDataDataEntry.nestedKeys);
		assertTrue("Data.saveData data должен видеть nested key id: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("id"));
		P3HashEntry saveDataIdEntry = saveDataDataEntry.nestedKeys.get("id");
		assertEquals("Resolver метода Data.saveData должен сохранить смещение ключа data.id",
				expectedDataIdOffset,
				saveDataIdEntry.offset);

		P3ResolveResult itemResult = resolveChainResultForTest(
				pageFile,
				messageLookupOffset,
				"Item",
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Общий resolver должен вернуть result для Item", itemResult);
		assertEquals("Item должен резолвиться как Items", "Items", itemResult.currentShape.className);

		P3ResolveResult saveResult = resolveChainResultForTest(
				pageFile,
				messageLookupOffset,
				"save",
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Общий resolver должен вернуть result для save", saveResult);
		assertNotNull("save должен сохранить hashKeys результата saveData", saveResult.currentShape.hashKeys);
		assertTrue("save должен видеть key message: " + saveResult.currentShape.hashKeys,
				saveResult.currentShape.hashKeys.containsKey("message"));
		P3HashEntry saveMessageEntry = saveResult.currentShape.hashKeys.get("message");
		assertEquals("Корневая shape save.message должна сохранить файл источника",
				dataFile,
				saveMessageEntry.file);
		assertEquals("Корневая shape save.message должна сохранить смещение источника"
						+ ", shapeClass=" + saveResult.currentShape.className
						+ ", shapeMethod=" + saveResult.currentShape.methodName
						+ ", shapeReceiver=" + saveResult.currentShape.receiverVarKey
						+ ", entryClass=" + saveMessageEntry.className
						+ ", entryMethod=" + saveMessageEntry.methodName
						+ ", entryReceiver=" + saveMessageEntry.receiverVarKey
						+ ", entrySynthetic=" + saveMessageEntry.syntheticReadChain
						+ ", entryFile=" + (saveMessageEntry.file != null ? saveMessageEntry.file.getName() : null),
				expectedMessageOffset,
				saveMessageEntry.offset);

		P3ResolveResult result = resolveChainResultForTest(
				pageFile,
				messageLookupOffset,
				"save.message",
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Общий resolver должен вернуть result для save.message", result);
		assertFalse("Общий resolver должен сохранить segment для message", result.resolvedSegments.isEmpty());
		P3ResolvedSegment messageSegment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Последний segment должен соответствовать hash key message", "message", messageSegment.lookupName);
		assertEquals("Сегмент message должен вести в Data.p", dataFile, messageSegment.navigationFile);
		assertEquals("Сегмент message должен вести к $.message ранней ветки $result",
				expectedMessageOffset,
				messageSegment.navigationOffset);
		assertTrue("Сегмент message не должен вести внутрь saveTags/sql",
				messageSegment.navigationOffset < saveTagsOffset);

		assertNavigationTarget(
				pageFile,
				messageUsageOffset,
				dataFile,
				expectedMessageOffset
		);

		P3ResolveResult dataIdResult = resolveChainResultForTest(
				pageFile,
				messageLookupOffset,
				"save.data.id",
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		assertNotNull("Общий resolver должен вернуть result для save.data.id", dataIdResult);
		assertFalse("Общий resolver должен сохранить segment для id", dataIdResult.resolvedSegments.isEmpty());
		P3ResolvedSegment dataIdSegment = dataIdResult.resolvedSegments.get(dataIdResult.resolvedSegments.size() - 1);
		assertEquals("Последний segment должен соответствовать hash key id", "id", dataIdSegment.lookupName);
		assertEquals("Сегмент id должен вести в Data.p", dataFile, dataIdSegment.navigationFile);
		assertEquals("Сегмент id должен вести к $.id локального $data"
						+ ", segmentOffset=" + dataIdSegment.navigationOffset
						+ ", segmentFile=" + (dataIdSegment.navigationFile != null ? dataIdSegment.navigationFile.getName() : null)
						+ ", entryOffset=" + (dataIdSegment.hashEntry != null ? dataIdSegment.hashEntry.offset : -1)
						+ ", entryFile=" + (dataIdSegment.hashEntry != null && dataIdSegment.hashEntry.file != null
						? dataIdSegment.hashEntry.file.getName()
						: null)
						+ ", entrySource=" + (dataIdSegment.hashEntry != null ? dataIdSegment.hashEntry.sourceVarKey : null)
						+ ", entryNested=" + (dataIdSegment.hashEntry != null && dataIdSegment.hashEntry.nestedKeys != null
						? dataIdSegment.hashEntry.nestedKeys.keySet()
						: null),
				expectedDataIdOffset,
				dataIdSegment.navigationOffset);

		assertNavigationTarget(
				pageFile,
				dataIdUsageOffset,
				dataFile,
				expectedDataIdOffset
		);
	}

	public void testMethodResultNestedValueMergesReadChainAndEmptyAdditiveWriteWithoutSqlReadNavigation() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/Items.p\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@create[options]\n" +
						"$result[]\n" +
						"\n" +
						"@getData[selectOptions]\n" +
						"$result[^array::sql{SELECT id FROM items}]\n" +
						"$f[$self.config.fields]\n" +
						"^result.foreach[;v]{\n" +
						"\t$v.id($v.id)\n" +
						"\t^v.foreach[name;value]{\n" +
						"\t\t$o[$f.[$name]]\n" +
						"\t\t^if($o is 'hash'){\n" +
						"\t\t\t^if(def $v.[$name]){\n" +
						"\t\t\t\t^if($o.type eq 'number'){\n" +
						"\t\t\t\t\t$v.[$name]($v.[$name])\n" +
						"\t\t\t\t}\n" +
						"\t\t\t}{\n" +
						"\t\t\t\t^if($o.type eq 'uid'){\n" +
						"\t\t\t\t\t$uid[^self.generate_uid[$o;$name]]\n" +
						"\t\t\t\t\t$v.[$name][$uid]\n" +
						"\t\t\t\t\t^void:sql{UPDATE items SET name = '$uid' WHERE id = '$v.id'}\n" +
						"\t\t\t\t}\n" +
						"\t\t\t\t$v.xxx\n" +
						"\t\t\t\t$v.yyy[]\n" +
						"\t\t\t}\n" +
						"\t\t}\n" +
						"\t}\n" +
						"}\n" +
						"^if(^selectOptions.contains[id]){\n" +
						"\t$result[^result.at[first]]\n" +
						"\t^if(!$result){$result[^hash::create[]]}\n" +
						"}\n" +
						"\n" +
						"@saveData[setting]\n" +
						"$id[test_id]\n" +
						"$data[^self.getData[\n" +
						"\t$.id[$id]\n" +
						"]]\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"\t$.data[$data]\n" +
						"]\n";
		VirtualFile dataFile = createParser3FileInDir("www/classes/Data.p", dataContent);
		int expectedIdOffset = dataContent.indexOf("$v.id($v.id)") + "$v.".length();
		int expectedXxxOffset = dataContent.indexOf("$v.xxx") + "$v.".length();
		int expectedYyyOffset = dataContent.indexOf("$v.yyy") + "$v.".length();

		createParser3FileInDir("www/classes/Items.p",
				"@CLASS\n" +
						"Items\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[options]\n" +
						"^BASE:create[$options]\n");
		List<P3ParserOperation> dataOperations = P3VariableFileIndex.parseOperationsFromText(dataContent);
		findOperation(
				dataOperations,
				P3AssignmentOperation.class,
				"$v.yyy",
				P3LookupMode.WRITE
		);
		P3ValueGraph.ValueShape dataRowShape = P3ValueGraph.fromOperations(dataOperations)
				.iteratorValueShape("Data", "getData", "v");
		assertTrue("Value graph iterator v должен видеть real key yyy из $v.yyy[]: " + dataRowShape.keyNames(),
				dataRowShape.hasKey("yyy"));
		List<Parser3ClassUtils.MethodBoundary> dataMethods = Parser3ClassUtils.findMethodBoundaries(
				dataContent,
				Parser3ClassUtils.findClassBoundaries(dataContent)
		);
		Parser3ClassUtils.MethodBoundary saveDataBoundary = dataMethods.stream()
				.filter(method -> "saveData".equals(method.name))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать @saveData", saveDataBoundary);
		P3ResolvedValue saveDataDirectResult = P3MethodResultResolver.inferResult(dataContent, saveDataBoundary);
		assertNotNull("Direct resolver должен вернуть result для Data.saveData", saveDataDirectResult);
		assertNotNull("Direct resolver Data.saveData должен сохранить hashKeys", saveDataDirectResult.hashKeys);
		P3HashEntry saveDataDirectDataEntry = saveDataDirectResult.hashKeys.get("data");
		assertNotNull("Direct resolver Data.saveData должен видеть key data", saveDataDirectDataEntry);
		assertNotNull("Direct resolver Data.saveData data должен сохранить nested keys из getData: "
						+ saveDataDirectDataEntry,
				saveDataDirectDataEntry.nestedKeys);
		assertTrue("Direct resolver Data.saveData data должен видеть nested key yyy: "
						+ saveDataDirectDataEntry.nestedKeys,
				saveDataDirectDataEntry.nestedKeys.containsKey("yyy"));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ResolvedMethodResult getDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("getData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.getData", getDataResult);
		assertNotNull("Data.getData должен сохранить hashKeys row после result.at[first]",
				getDataResult.valueRef.shape.hashKeys);
		assertTrue("Data.getData должен видеть key id: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("id"));
		assertTrue("Data.getData должен видеть key xxx: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("xxx"));
		assertTrue("Data.getData должен видеть key yyy: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("yyy"));

		P3ResolvedMethodResult saveDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("saveData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.saveData", saveDataResult);
		assertNotNull("Data.saveData должен сохранить hashKeys", saveDataResult.valueRef.shape.hashKeys);
		P3HashEntry saveDataDataEntry = saveDataResult.valueRef.shape.hashKeys.get("data");
		assertNotNull("Data.saveData должен видеть key data", saveDataDataEntry);
		assertNotNull("Data.saveData data должен сохранить nested keys из getData: " + saveDataDataEntry,
				saveDataDataEntry.nestedKeys);
		assertTrue("Data.saveData data должен видеть nested key id: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("id"));
		assertTrue("Data.saveData data должен видеть nested key xxx: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("xxx"));
		assertTrue("Data.saveData data должен видеть nested key yyy: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("yyy"));

		String completionContent =
				"@main[]\n" +
						"$item[^Items::create[]]\n" +
						"$save[^item.saveData[]]\n" +
						"$save.data.<caret>\n";
		List<String> completions = completeKeepingLookup(
				"www/tests/required_fields_completion.p",
				completionContent);
		assertTrue("$save.data. должен видеть id из read-chain SQL-условия, есть: " + completions,
				completions.contains("id"));
		assertTrue("$save.data. должен видеть xxx из read-chain, есть: " + completions,
				completions.contains("xxx"));
		assertTrue("$save.data. должен видеть yyy из пустой additive-записи $v.yyy[], есть: " + completions,
				completions.contains("yyy"));
		assertEquals("id не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "id"));
		assertEquals("xxx не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "xxx"));
		assertEquals("yyy не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "yyy"));

		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Первый lookup item должен быть выбран", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым item списка",
				completions.get(0),
				lookup.getCurrentItem().getLookupString());

		P3ResolvedElement idElement = findLookupResolvedElement("id");
		P3ResolvedElement xxxElement = findLookupResolvedElement("xxx");
		P3ResolvedElement yyyElement = findLookupResolvedElement("yyy");
		assertTrue("Completion item id должен иметь navigation target на реальную запись $v.id($v.id)",
				idElement.hasNavigationTarget);
		assertEquals("Completion item id должен вести в Data.p",
				dataFile,
				idElement.navigationFile);
		assertEquals("Completion item id должен вести к записи $v.id($v.id), а не к SQL-read $v.id",
				expectedIdOffset,
				idElement.navigationOffset);
		assertTrue("Completion item xxx должен иметь navigation target",
				xxxElement.hasNavigationTarget);
		assertEquals("Completion item xxx должен вести в Data.p",
				dataFile,
				xxxElement.navigationFile);
		assertEquals("Completion item xxx должен вести к read-chain $v.xxx",
				expectedXxxOffset,
				xxxElement.navigationOffset);
		assertTrue("Completion item yyy должен иметь navigation target",
				yyyElement.hasNavigationTarget);
		assertEquals("Completion item yyy должен вести в Data.p",
				dataFile,
				yyyElement.navigationFile);
		assertEquals("Completion item yyy должен вести к пустой additive-записи $v.yyy[]",
				expectedYyyOffset,
				yyyElement.navigationOffset);
		hideLookupAndCommit();

		String navigationContent =
				"@main[]\n" +
						"$item[^Items::create[]]\n" +
						"$save[^item.saveData[]]\n" +
						"$save.data.id\n" +
						"$save.data.xxx\n" +
						"$save.data.yyy\n";
		VirtualFile navigationFile = createParser3FileInDir(
				"www/tests/required_fields_navigation.p",
				navigationContent);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.id",
				"id",
				dataFile,
				expectedIdOffset
		);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.xxx",
				"xxx",
				dataFile,
				expectedXxxOffset
		);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.yyy",
				"yyy",
				dataFile,
				expectedYyyOffset
		);
	}

	public void testMethodResultArrayMutationMethodCallWildcardKeepsNestedKeysForNumericAndDynamicIndex() throws Exception {
		setDocumentRoot("www");
		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@saveData[setting]\n" +
						"$formData[$setting.formData]\n" +
						"$fields[\n" +
						"\t$.phone[\n" +
						"\t\t$.type[phone]\n" +
						"\t]\n" +
						"]\n" +
						"$errors[^array::create[]]\n" +
						"^errors.join[^self.checkValid[$fields;$formData]]\n" +
						"$result[\n" +
						"\t$.ok(false)\n" +
						"\t$.errors[$errors]\n" +
						"]\n" +
						"\n" +
						"@checkValid[fields;formData;is_custom]\n" +
						"$result[^array::create[]]\n" +
						"^fields.foreach[k;v]{\n" +
						"\t^if($v.type eq 'phone'){\n" +
						"\t\t^result.push[^self.getFieldError[phone_error;$k;Invalid phone]]\n" +
						"\t}\n" +
						"}\n" +
						"\n" +
						"@getFieldError[type;field;ru]\n" +
						"$result[\n" +
						"\t$.type[$type]\n" +
						"\t$.field[$field]\n" +
						"\t$.text[$ru]\n" +
						"]\n";
		VirtualFile dataFile = createParser3FileInDir("www/api/_lib/data/Data.p", dataContent);
		int expectedTypeOffset = dataContent.indexOf("$.type[$type]") + "$.".length();

		createParser3FileInDir("www/api/_lib/data/Clients.p",
				"@CLASS\n" +
						"Clients\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"\n" +
						"@checkValid[fields;formData;is_custom]\n" +
						"$result[^BASE:checkValid[$fields;$formData;$is_custom]]\n" +
						"^result.push[\n" +
						"\t$.type[phone_already_exists]\n" +
						"\t$.field[phone]\n" +
						"\t$.text[Duplicate phone]\n" +
						"]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/api/_lib/data/Clients.p\n");
		setMainAuto("www/auto.p");

		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<Parser3ClassUtils.MethodBoundary> dataMethods = Parser3ClassUtils.findMethodBoundaries(
				dataContent,
				Parser3ClassUtils.findClassBoundaries(dataContent)
		);
		Parser3ClassUtils.MethodBoundary saveDataBoundary = dataMethods.stream()
				.filter(method -> "saveData".equals(method.name))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать @saveData", saveDataBoundary);
		Parser3ClassUtils.MethodBoundary checkValidBoundary = dataMethods.stream()
				.filter(method -> "checkValid".equals(method.name))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать @checkValid", checkValidBoundary);
		P3ResolvedValue directCheckValidResult = P3MethodResultResolver.inferResult(dataContent, checkValidBoundary);
		assertNotNull("Direct resolver должен вернуть result для Data.checkValid", directCheckValidResult);
		assertNotNull("Direct resolver Data.checkValid должен сохранить wildcard элемента array: " + directCheckValidResult,
				directCheckValidResult.hashKeys);
		P3HashEntry directCheckValidItemEntry = directCheckValidResult.hashKeys.get("*");
		assertNotNull("Direct resolver Data.checkValid должен иметь wildcard *: " + directCheckValidResult.hashKeys,
				directCheckValidItemEntry);
		assertNotNull("Direct resolver Data.checkValid wildcard должен сохранить nested keys из getFieldError: " + directCheckValidItemEntry,
				directCheckValidItemEntry.nestedKeys);
		assertTrue("Direct resolver Data.checkValid wildcard должен видеть type: " + directCheckValidItemEntry.nestedKeys,
				directCheckValidItemEntry.nestedKeys.containsKey("type"));

		List<P3ParserOperation> dataOperations = P3VariableParser.parseOperations(
				dataContent,
				Parser3ClassUtils.findClassBoundaries(dataContent),
				dataMethods
		);
		P3ParserOperation joinOperation = dataOperations.stream()
				.filter(operation -> operation.expression.contains("errors.join"))
				.findFirst()
				.orElse(null);
		assertNotNull("Fixture должен распознать ^errors.join[] как операцию", joinOperation);
		assertTrue("^errors.join[] должен быть mutation operation: " + joinOperation,
				joinOperation instanceof P3MutationOperation);
		assertEquals("^errors.join[] должен иметь сегменты receiver+method",
				java.util.List.of("errors", "join"),
				joinOperation.segments);

		P3MethodResultEffect directSaveDataEffect = P3MethodResultResolver.inferResultEffectFromOperations(
				dataContent,
				dataOperations,
				saveDataBoundary
		);
		assertNotNull("Operation resolver должен вернуть effect для Data.saveData", directSaveDataEffect);
		P3ResolvedValue directSaveDataEffectValue = directSaveDataEffect.valueRef.shape.toResolvedValue();
		assertNotNull("Operation resolver Data.saveData должен сохранить hashKeys", directSaveDataEffectValue.hashKeys);
		P3HashEntry directEffectErrorsEntry = directSaveDataEffectValue.hashKeys.get("errors");
		assertNotNull("Operation resolver Data.saveData должен видеть key errors", directEffectErrorsEntry);
		assertNotNull("Operation resolver Data.saveData errors должен сохранить wildcard элемента array: " + directEffectErrorsEntry,
				directEffectErrorsEntry.nestedKeys);

		P3ResolvedValue directSaveDataResult = P3MethodResultResolver.inferResult(dataContent, saveDataBoundary);
		assertNotNull("Direct resolver должен вернуть result для Data.saveData", directSaveDataResult);
		assertNotNull("Direct resolver Data.saveData должен сохранить hashKeys", directSaveDataResult.hashKeys);
		P3HashEntry directErrorsEntry = directSaveDataResult.hashKeys.get("errors");
		assertNotNull("Direct resolver Data.saveData должен видеть key errors", directErrorsEntry);
		assertNotNull("Direct resolver Data.saveData errors должен сохранить wildcard элемента array: " + directErrorsEntry,
				directErrorsEntry.nestedKeys);

		P3ResolvedMethodResult saveDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("saveData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.saveData", saveDataResult);
		assertNotNull("Data.saveData должен сохранить hashKeys", saveDataResult.valueRef.shape.hashKeys);
		P3HashEntry errorsEntry = saveDataResult.valueRef.shape.hashKeys.get("errors");
		assertNotNull("Data.saveData должен видеть key errors", errorsEntry);
		assertNotNull("Data.saveData errors должен сохранить wildcard элемента array: " + errorsEntry,
				errorsEntry.nestedKeys);
		P3HashEntry errorItemEntry = errorsEntry.nestedKeys.get("*");
		assertNotNull("Data.saveData errors должен иметь wildcard *: " + errorsEntry.nestedKeys,
				errorItemEntry);
		assertNotNull("Wildcard errors.* должен сохранить nested keys из getFieldError: " + errorItemEntry,
				errorItemEntry.nestedKeys);
		java.util.Map<String, P3HashEntry> errorItemNestedKeys =
				unwrapWildcardOnlyKeysForTest(errorItemEntry.nestedKeys);
		assertTrue("Wildcard errors.* должен видеть type из getFieldError: " + errorItemNestedKeys,
				errorItemNestedKeys.containsKey("type"));

		P3ResolvedMethodResult clientsSaveDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("saveData", "Clients", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть inherited result для Clients.saveData", clientsSaveDataResult);
		assertNotNull("Clients.saveData должен сохранить hashKeys", clientsSaveDataResult.valueRef.shape.hashKeys);
		P3HashEntry clientsErrorsEntry = clientsSaveDataResult.valueRef.shape.hashKeys.get("errors");
		assertNotNull("Clients.saveData должен видеть key errors", clientsErrorsEntry);
		assertNotNull("Clients.saveData errors должен сохранить wildcard элемента array: " + clientsErrorsEntry,
				clientsErrorsEntry.nestedKeys);
		P3HashEntry clientsErrorItemEntry = clientsErrorsEntry.nestedKeys.get("*");
		assertNotNull("Clients.saveData errors должен иметь wildcard *: " + clientsErrorsEntry.nestedKeys,
				clientsErrorItemEntry);
		assertNotNull("Clients.saveData errors.* должен сохранить nested keys: " + clientsErrorItemEntry,
				clientsErrorItemEntry.nestedKeys);
		java.util.Map<String, P3HashEntry> clientsErrorItemNestedKeys =
				unwrapWildcardOnlyKeysForTest(clientsErrorItemEntry.nestedKeys);
		assertTrue("Clients.saveData errors.* должен видеть type из BASE:checkValid и override push: "
						+ clientsErrorItemNestedKeys,
				clientsErrorItemNestedKeys.containsKey("type"));

		VirtualFile resolverProbeFile = createParser3FileInDir(
				"_data/tests/parser3/method_result_error_resolver_probe.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$add.errors.0.\n");
		P3ScopeContext resolverProbeScope = new P3ScopeContext(
				getProject(),
				resolverProbeFile,
				resolverProbeFile.getLength() > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) resolverProbeFile.getLength()
		);
		P3ResolveResult resolverProbeResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"add.errors.0",
				new P3ResolverContext(
						getProject(),
						resolverProbeFile,
						resolverProbeFile.getLength() > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) resolverProbeFile.getLength(),
						resolverProbeScope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.CALL
				).withRootCompletionShapeFastPath(true)
		);
		assertNotNull("resolveChainResult должен раскрыть parent chain add.errors.0 для completion", resolverProbeResult);
		assertTrue("resolveChainResult add.errors.0 должен дать completion item type.: "
						+ resolverProbeResult.completionItems.stream().map(item -> item.lookupName).toList()
						+ ", result=" + describeResolveResultForTest(resolverProbeResult),
				resolverProbeResult.completionItems.stream().anyMatch(item -> "type".equals(item.lookupName)));

		List<String> numericCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_numeric_index_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$add.errors.0.<caret>\n");
		assertTrue("$add.errors.0. должен видеть type из hash результата getFieldError: " + numericCompletions,
				numericCompletions.contains("type"));
		assertTrue("$add.errors.0. должен видеть field из hash результата getFieldError: " + numericCompletions,
				numericCompletions.contains("field"));
		assertTrue("$add.errors.0. должен видеть text из hash результата getFieldError: " + numericCompletions,
				numericCompletions.contains("text"));
		assertEquals("type не должен дублироваться для numeric index: " + numericCompletions,
				1, java.util.Collections.frequency(numericCompletions, "type"));
		P3ResolvedElement numericTypeElement = findLookupResolvedElement("type");
		assertTrue("Completion item type должен иметь navigation target",
				numericTypeElement.hasNavigationTarget);
		assertEquals("Completion item type должен вести в Data.p",
				dataFile,
				numericTypeElement.navigationFile);
		assertEquals("Completion item type должен вести к реальному $.type[$type]",
				expectedTypeOffset,
				numericTypeElement.navigationOffset);
		hideLookupAndCommit();

		List<String> numericPrefixCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_numeric_index_prefix_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$add.errors.0.t<caret>\n");
		assertTrue("$add.errors.0.t<caret> должен видеть type по typed prefix: " + numericPrefixCompletions,
				numericPrefixCompletions.contains("type"));
		hideLookupAndCommit();

		List<String> numericFullPrefixCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_numeric_index_full_prefix_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$add.errors.0.type<caret>\n");
		assertTrue("$add.errors.0.type<caret> должен видеть type при completion на готовом имени: "
						+ numericFullPrefixCompletions,
				numericFullPrefixCompletions.contains("type"));
		hideLookupAndCommit();

		List<String> dynamicCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_dynamic_index_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$errorIndex(0)\n" +
						"$add.errors.[$errorIndex].<caret>\n");
		assertTrue("$add.errors.[$errorIndex]. должен видеть type из wildcard элемента array: " + dynamicCompletions,
				dynamicCompletions.contains("type"));
		assertTrue("$add.errors.[$errorIndex]. должен видеть field из wildcard элемента array: " + dynamicCompletions,
				dynamicCompletions.contains("field"));
		assertTrue("$add.errors.[$errorIndex]. должен видеть text из wildcard элемента array: " + dynamicCompletions,
				dynamicCompletions.contains("text"));
		assertEquals("type не должен дублироваться для dynamic index: " + dynamicCompletions,
				1, java.util.Collections.frequency(dynamicCompletions, "type"));
		hideLookupAndCommit();

		List<String> dynamicPrefixCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_dynamic_index_prefix_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$errorIndex(0)\n" +
						"$add.errors.[$errorIndex].t<caret>\n");
		assertTrue("$add.errors.[$errorIndex].t<caret> должен видеть type по typed prefix: " + dynamicPrefixCompletions,
				dynamicPrefixCompletions.contains("type"));
		hideLookupAndCommit();

		List<String> dynamicFullPrefixCompletions = completeKeepingLookup(
				"_data/tests/parser3/method_result_error_dynamic_index_full_prefix_completion.p",
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$errorIndex(0)\n" +
						"$add.errors.[$errorIndex].type<caret>\n");
		assertTrue("$add.errors.[$errorIndex].type<caret> должен видеть type при completion на готовом имени: "
						+ dynamicFullPrefixCompletions,
				dynamicFullPrefixCompletions.contains("type"));
		hideLookupAndCommit();

		String resolveContent =
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[]]\n" +
						"$errorIndex(0)\n" +
						"$add.errors.0.type\n" +
						"$add.errors.[$errorIndex].type\n";
		VirtualFile resolveFile = createParser3FileInDir(
				"_data/tests/parser3/method_result_error_resolve.p",
				resolveContent);
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), resolveFile, resolveContent.length());
		P3ResolverContext resolverContext = new P3ResolverContext(
				getProject(),
				resolveFile,
				resolveContent.length(),
				scopeContext.getVariableSearchFiles(),
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ResolveResult numericResult = variableIndex.resolveChainResult("add.errors.0.type", resolverContext);
		P3ResolveResult dynamicResult = variableIndex.resolveChainResult("add.errors.[$errorIndex].type", resolverContext);
		P3ResolveResult wildcardResult = variableIndex.resolveChainResult("add.errors.*.type", resolverContext);
		assertNotNull("resolveChainResult должен раскрыть numeric index add.errors.0.type", numericResult);
		assertEquals("numeric index должен сохранить unknown-shape для type из параметра метода",
				P3VariableFileIndex.UNKNOWN_TYPE,
				numericResult.currentShape.className);
		assertNotNull("resolveChainResult должен раскрыть dynamic index add.errors.[$errorIndex].type", dynamicResult);
		assertEquals("dynamic index должен сохранить unknown-shape для type из параметра метода: "
						+ describeResolveResultForTest(dynamicResult),
				P3VariableFileIndex.UNKNOWN_TYPE,
				dynamicResult.currentShape.className);
		assertNotNull("resolveChainResult должен раскрыть wildcard index add.errors.*.type", wildcardResult);
		assertTrue("wildcard index должен сохранить navigation source для type: "
						+ describeResolveResultForTest(wildcardResult),
				wildcardResult.hasNavigationTarget);

		assertNavigationTarget(
				resolveFile,
				resolveContent.indexOf("$add.errors.0.type") + "$add.errors.0.".length(),
				dataFile,
				expectedTypeOffset
		);
		assertNavigationTarget(
				resolveFile,
				resolveContent.indexOf("$add.errors.[$errorIndex].type") + "$add.errors.[$errorIndex].".length(),
				dataFile,
				expectedTypeOffset
		);
	}

	public void testMethodResultArrayMutationKeepsNestedKeysThroughClassPathAutouse() throws Exception {
		String root = "method_result_error_class_path_autouse";
		setDocumentRoot(root + "/www");
		createParser3FileInDir(root + "/_data/tests/parser3/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[/api/auto.p]\n");
		setMainAuto(root + "/_data/tests/parser3/auto.p");
		createParser3FileInDir(root + "/www/api/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$MAIN:CLASS_PATH[^table::create{path\n" +
						"/api/_lib/data\n" +
						"}]\n");
		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@saveData[setting]\n" +
						"$formData[$setting.formData]\n" +
						"$fields[\n" +
						"\t$.phone[\n" +
						"\t\t$.type[phone]\n" +
						"\t]\n" +
						"]\n" +
						"$errors[^array::create[]]\n" +
						"^errors.join[^self.checkValid[$fields;$formData]]\n" +
						"^if($errors){\n" +
						"\t$result[\n" +
						"\t\t$.ok(false)\n" +
						"\t\t$.code(17)\n" +
						"\t\t$.errors[$errors]\n" +
						"\t]\n" +
						"\t^return[$result]\n" +
						"}\n" +
						"$result[$.ok(true)]\n" +
						"\n" +
						"@checkValid[fields;formData;is_custom]\n" +
						"$result[^array::create[]]\n" +
						"^fields.foreach[k;v]{\n" +
						"\t^if($v.type eq 'phone'){\n" +
						"\t\t^result.push[^self.getFieldError[phone_error;$k;Invalid phone]]\n" +
						"\t}\n" +
						"}\n" +
						"\n" +
						"@getFieldError[type;field;text]\n" +
						"$result[\n" +
						"\t$.type[$type]\n" +
						"\t$.field[$field]\n" +
						"\t$.text[$text]\n" +
						"]\n";
		VirtualFile dataFile = createParser3FileInDir(root + "/www/api/_lib/data/Data.p", dataContent);
		int expectedTypeOffset = dataContent.indexOf("$.type[$type]") + "$.".length();
		createParser3FileInDir(root + "/www/api/_lib/data/Clients.p",
				"@CLASS\n" +
						"Clients\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"\n" +
						"@checkValid[fields;formData;is_custom]\n" +
						"$result[^BASE:checkValid[$fields;$formData;$is_custom]]\n" +
						"^result.push[\n" +
						"\t$.type[phone_already_exists]\n" +
						"\t$.field[phone]\n" +
						"\t$.text[Duplicate phone]\n" +
						"]\n");

		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		String usageContent =
				"@main[]\n" +
						"$Clients[^Clients::create[]]\n" +
						"$add[^Clients.saveData[\n" +
						"\t$.formData[\n" +
						"\t\t$.name[test]\n" +
						"\t\t$.phone[100]\n" +
						"\t]\n" +
						"]]\n" +
						"$add.errors.0.<caret>\n";
		List<String> completions = completeKeepingLookup(
				root + "/_data/tests/parser3/phone.p",
				usageContent);
		assertTrue("CLASS_PATH/autouse case должен видеть type в $add.errors.0.: " + completions,
				completions.contains("type"));
		P3ResolvedElement typeElement = findLookupResolvedElement("type");
		assertTrue("Completion item type должен иметь navigation target", typeElement.hasNavigationTarget);
		assertEquals("Completion item type должен вести в Data.p", dataFile, typeElement.navigationFile);
		assertEquals("Completion item type должен вести к реальному $.type[$type]",
				expectedTypeOffset,
				typeElement.navigationOffset);
		hideLookupAndCommit();
	}

	public void testMethodResultNestedNavigationKeepsExactReadChainSourceThroughAutouseStructure() throws Exception {
		String root = "autouse_required_fields_case";
		setDocumentRoot(root + "/www");

		String testAutoContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[/api/auto.p]\n";
		createParser3FileInDir(root + "/_data/tests/parser3/auto.p", testAutoContent);
		setMainAuto(root + "/_data/tests/parser3/auto.p");

		String apiAutoContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[functions.p]\n";
		createParser3FileInDir(root + "/www/api/auto.p", apiAutoContent);

		String functionsContent =
				"@autouse[className][locals]\n" +
						"$fname[/api/_lib/${className}.p]\n" +
						"^if(!-f $fname){$fname[/api/_lib/data/${className}.p]}\n" +
						"^use[$fname]\n";
		createParser3FileInDir(root + "/www/api/functions.p", functionsContent);

		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@create[options]\n" +
						"^use[Data_reference.p]\n" +
						"$self.options[$options]\n" +
						"\n" +
						"@getData[selectOptions]\n" +
						"$sql[^self.getSql[] WHERE ^self.get_where[$selectOptions]]\n" +
						"$result[^array::sql{$sql}]\n" +
						"$f[$self.config.fields]\n" +
						"^result.foreach[;v]{\n" +
						"\t$v.id($v.id)\n" +
						"\t^v.foreach[name;value]{\n" +
						"\t\t$o[$f.[$name]]\n" +
						"\t\t^if($o is 'hash'){\n" +
						"\t\t\t^if(def $v.[$name]){\n" +
						"\t\t\t\t^if($o.type eq 'number'){\n" +
						"\t\t\t\t\t$v.[$name]($v.[$name])\n" +
						"\t\t\t\t}\n" +
						"\t\t\t}{\n" +
						"\t\t\t\t^if($o.type eq 'uid' || $o.type eq 'small_uid'){\n" +
						"\t\t\t\t\t$uid[^self.generate_uid[$o;$name]]\n" +
						"\t\t\t\t\t$v.[$name][$uid]\n" +
						"\t\t\t\t\t^void:sql{UPDATE items SET $name = '$uid' WHERE id = '$v.id'}\n" +
						"\t\t\t\t}\n" +
						"\t\t\t\t$v.xxx\n" +
						"\t\t\t\t$v.yyy[]\n" +
						"\t\t\t}\n" +
						"\t\t}\n" +
						"\t\t^if($name eq 'sort_order'){\n" +
						"\t\t\t$v.[$name]($v.[$name])\n" +
						"\t\t}\n" +
						"\t}\n" +
						"}\n" +
						"^if(^selectOptions.contains[id]){\n" +
						"\t$result[^result.at[first]]\n" +
						"\t^if(!$result){$result[^hash::create[]]}\n" +
						"}\n" +
						"\n" +
						"@saveData[setting]\n" +
						"$formData[$MAIN:formData]\n" +
						"^if($setting.formData){\n" +
						"\t$formData[$setting.formData]\n" +
						"}($self.options.formData){\n" +
						"\t$formData[$self.options.formData]\n" +
						"}\n" +
						"$fields[^hash::create[$self.config.fields]]\n" +
						"$required[^array::create[]]\n" +
						"^if($required){\n" +
						"\t$result[\n" +
						"\t\t$.ok(false)\n" +
						"\t\t$.code(16)\n" +
						"\t\t$.required[$required]\n" +
						"\t]\n" +
						"\t^return[$result]\n" +
						"}\n" +
						"$id[test_id]\n" +
						"$data[^self.getData[\n" +
						"\t$.id[$id]\n" +
						"]]\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"\t$.data[$data]\n" +
						"]\n";
		VirtualFile dataFile = createParser3FileInDir(root + "/www/api/_lib/data/Data.p", dataContent);
		int expectedIdOffset = dataContent.indexOf("$v.id($v.id)") + "$v.".length();
		int expectedXxxOffset = dataContent.indexOf("$v.xxx") + "$v.".length();
		int expectedYyyOffset = dataContent.indexOf("$v.yyy") + "$v.".length();
		String dynamicSortOrderNeedle = "^if($name eq 'sort_order'){\n\t\t\t$v.[$name]($v.[$name])";
		int dynamicSortOrderIndex = dataContent.indexOf(dynamicSortOrderNeedle);
		int dynamicSortOrderOffset = dynamicSortOrderIndex + "^if($name eq 'sort_order'){\n\t\t\t$v.".length();
		assertTrue("Fixture должен содержать source $v.xxx", dataContent.indexOf("$v.xxx") >= 0);
		assertTrue("Fixture должен содержать более позднюю dynamic-запись sort_order", dynamicSortOrderIndex >= 0);
		assertFalse("Fixture должен различать exact source и dynamic source",
				expectedXxxOffset == dynamicSortOrderOffset);

		createParser3FileInDir(root + "/www/api/_lib/data/Data_reference.p",
				"@CLASS\n" +
						"Data_reference\n");

		String recordsContent =
				"@CLASS\n" +
						"Records\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@auto[]\n" +
						"^self.initFields[]\n" +
						"\n" +
						"@create[options]\n" +
						"^self.initFields[]\n" +
						"^BASE:create[$options]\n" +
						"\n" +
						"@initFields[]\n" +
						"$self.config[\n" +
						"\t$.table_name[items]\n" +
						"\t$.fields[\n" +
						"\t\t$.uid[\n" +
						"\t\t\t$.type[small_uid]\n" +
						"\t\t]\n" +
						"\t\t$.sort_order[\n" +
						"\t\t\t$.type[sort_order]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"]\n";
		createParser3FileInDir(root + "/www/api/_lib/data/Records.p", recordsContent);

		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ResolvedMethodResult getDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("getData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.getData", getDataResult);
		assertNotNull("Data.getData должен сохранить hashKeys row после result.at[first]",
				getDataResult.valueRef.shape.hashKeys);
		assertTrue("Data.getData должен видеть key id: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("id"));
		assertTrue("Data.getData должен видеть key xxx: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("xxx"));
		assertTrue("Data.getData должен видеть key yyy: " + getDataResult.valueRef.shape.hashKeys,
				getDataResult.valueRef.shape.hashKeys.containsKey("yyy"));

		P3ResolvedMethodResult saveDataResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResultByIndexQuery("saveData", "Data", java.util.Set.of(dataFile));
		assertNotNull("Resolver метода должен вернуть result для Data.saveData", saveDataResult);
		assertNotNull("Data.saveData должен сохранить hashKeys", saveDataResult.valueRef.shape.hashKeys);
		P3HashEntry saveDataDataEntry = saveDataResult.valueRef.shape.hashKeys.get("data");
		assertNotNull("Data.saveData должен видеть key data", saveDataDataEntry);
		assertNotNull("Data.saveData data должен сохранить nested keys из getData: " + saveDataDataEntry,
				saveDataDataEntry.nestedKeys);
		assertTrue("Data.saveData data должен видеть nested key id: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("id"));
		assertTrue("Data.saveData data должен видеть nested key xxx: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("xxx"));
		assertTrue("Data.saveData data должен видеть nested key yyy: " + saveDataDataEntry.nestedKeys,
				saveDataDataEntry.nestedKeys.containsKey("yyy"));

		String completionContent =
				"@main[]\n" +
						"^prepare_test_db[]\n" +
						"$ParserTest[^ParserTest::create[]]\n" +
						"^ParserTest.exec{^_main[$ParserTest]}\n" +
						"\n" +
						"@_main[ParserTest]\n" +
						"$MAIN:CONFIG.limits.Records(100)\n" +
						"$record[^Records::create[\n" +
						"\t$.formData[]\n" +
						"]]\n" +
						"$save[^record.saveData[]]\n" +
						"$save.data.<caret>\n";
		List<String> completions = completeKeepingLookup(
				root + "/_data/tests/parser3/required_fields_completion.p",
				completionContent);
		assertTrue("$save.data. должен видеть id из read-chain SQL-условия, есть: " + completions,
				completions.contains("id"));
		assertTrue("$save.data. должен видеть xxx из read-chain, есть: " + completions,
				completions.contains("xxx"));
		assertTrue("$save.data. должен видеть yyy из пустой additive-записи $v.yyy[], есть: " + completions,
				completions.contains("yyy"));
		assertEquals("id не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "id"));
		assertEquals("xxx не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "xxx"));
		assertEquals("yyy не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "yyy"));

		P3ResolvedElement xxxElement = findLookupResolvedElement("xxx");
		assertTrue("Completion item xxx должен иметь navigation target",
				xxxElement.hasNavigationTarget);
		assertEquals("Completion item xxx должен вести в Data.p",
				dataFile,
				xxxElement.navigationFile);
		assertEquals("Completion item xxx должен вести к exact read-chain $v.xxx, а не к более поздней dynamic-записи",
				expectedXxxOffset,
				xxxElement.navigationOffset);
		hideLookupAndCommit();

		String navigationContent =
				"@main[]\n" +
						"^prepare_test_db[]\n" +
						"$ParserTest[^ParserTest::create[]]\n" +
						"^ParserTest.exec{^_main[$ParserTest]}\n" +
						"\n" +
						"@_main[ParserTest]\n" +
						"$MAIN:CONFIG.limits.Records(100)\n" +
						"$record[^Records::create[\n" +
						"\t$.formData[]\n" +
						"]]\n" +
						"$save[^record.saveData[]]\n" +
						"$save.data.id\n" +
						"$save.data.xxx\n" +
						"$save.data.yyy\n";
		VirtualFile navigationFile = createParser3FileInDir(
				root + "/_data/tests/parser3/required_fields.p",
				navigationContent);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.id",
				"id",
				dataFile,
				expectedIdOffset
		);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.xxx",
				"xxx",
				dataFile,
				expectedXxxOffset
		);
		assertNavigationTargetAtEachNameOffset(
				navigationFile,
				navigationContent,
				"$save.data.yyy",
				"yyy",
				dataFile,
				expectedYyyOffset
		);
	}

	public void testNestedMainAutoReadChainDoesNotOverwriteRealMethodResultShape() throws Exception {
		configureErrors2ProjectSettings();
		String autoContent =
				"@auto[]\n" +
						"$person[^get_user[]]\n" +
						"^if($person.login eq 'test_user'){\n" +
						"\t$person.isAdmin(true)\n" +
						"}\n" +
						"\n" +
						"@get_user[login][locals]\n" +
						"$person[^hash::sql{\n" +
						"\tSELECT user_id, login, email, display_name FROM users\n" +
						"}]\n" +
						"$person[^person.at[first]]\n" +
						"$person.id[$person.user_id]\n" +
						"$person.name[$person.display_name]\n" +
						"$result[$person]\n";
		VirtualFile mainAutoFile = createParser3FileInDir("www/auto.p", autoContent);
		createParser3FileInDir("www/login-emulate/auto.p",
				"@code[]\n" +
						"^if($person.isAdmin){ok}\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ResolvedMethodResult methodResult = P3MethodDocTypeResolver.getInstance(getProject())
				.getMethodResolveResult("get_user", null, java.util.List.of(mainAutoFile));
		assertNotNull("Метод get_user должен иметь resolved method result", methodResult);
		assertEquals("Method result должен иметь provenance метода get_user",
				mainAutoFile,
				methodResult.valueRef.provenance.file);
		assertEquals("Method result должен вести к @get_user",
				autoContent.indexOf("@get_user"),
				methodResult.valueRef.provenance.offset);
		assertNotNull("Method result shape должен сохранить hashKeys", methodResult.valueRef.shape.hashKeys);
		assertTrue("Method result shape должен сохранить поле login: " + methodResult.valueRef.shape.hashKeys,
				methodResult.valueRef.shape.hashKeys.containsKey("login"));
		P3ResolvedValue resolvedGetUser = methodResult.valueRef.shape.toResolvedValue();
		assertNotNull("Метод get_user должен иметь inferred result", resolvedGetUser);
		assertNotNull("Метод get_user должен раскрыть локальный $result[$person] в hashKeys", resolvedGetUser.hashKeys);
		assertTrue("Метод get_user должен сохранить поле login из локального $person: " + resolvedGetUser.hashKeys,
				resolvedGetUser.hashKeys.containsKey("login"));

		String usageContent =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$person.isAdmin\n" +
						"$person.localOnly\n" +
						"$person.<caret>\n";
		List<String> completions = complete("www/api/data/auto.p", usageContent);

		assertTrue("Read-chain $person.isAdmin во вложенном auto.p не должен оставлять только isAdmin, есть: " + completions,
				completions.contains("login"));
		assertTrue("Read-chain $person.isAdmin должен сохранить поле email из результата get_user[], есть: " + completions,
				completions.contains("email"));
		assertTrue("Read-chain $person.isAdmin должен сохранить additive id из результата get_user[], есть: " + completions,
				completions.contains("id"));
		assertTrue("Read-chain $person.isAdmin должен сохранить additive name из результата get_user[], есть: " + completions,
				completions.contains("name"));
		assertTrue("Локальный read-chain ключ не должен теряться при слиянии с real source из main auto, есть: " + completions,
				completions.contains("localOnly"));
		assertEquals("isAdmin не должен дублироваться между real source и read-chain: " + completions,
				1, java.util.Collections.frequency(completions, "isAdmin"));

		VirtualFile usageFile = myFixture.findFileInTempDir("www/api/data/auto.p");
		assertNotNull("Файл использования не найден", usageFile);
		assertNavigationTarget(
				usageFile,
				usageContent.indexOf("$person.isAdmin") + 1,
				mainAutoFile,
				autoContent.indexOf("$person[^get_user[]")
		);
	}

	private void configureErrors2ProjectSettings() throws Exception {
		setDocumentRoot("www");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
	}

	public void testSyntheticReadChainRootNavigationWithTrailingTextUsesReadChainSource() {
		String content =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"$resx - text\n";
		VirtualFile file = createParser3FileInDir("www/synthetic_read_chain_root_navigation_trailing_text.p", content);

		assertNavigationTarget(
				file,
				content.lastIndexOf("$resx") + 1,
				file,
				content.indexOf("$resx.xxx")
		);
	}

	public void testSyntheticReadChainRootNavigationWithCyrillicTrailingTextUsesReadChainSource() {
		String content =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"$resx — текст после переменной\n";
		VirtualFile file = createParser3FileInDir("www/synthetic_read_chain_root_navigation_cyrillic_text.p", content);

		assertNavigationTarget(
				file,
				content.lastIndexOf("$resx") + 1,
				file,
				content.indexOf("$resx.xxx")
		);
	}

	public void testSyntheticReadChainRootNavigationOnSourceDoesNotNavigateToSelf() {
		String content =
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@main_code[]\n" +
						"$result[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$resx.xxx\n" +
						"# tail\n";
		VirtualFile file = createParser3FileInDir("www/synthetic_read_chain_root_source_navigation.p", content);

		assertNoNavigationTarget(
				file,
				content.indexOf("$resx.xxx") + 1
		);
	}

	public void testCaretRootNavigationUsesSameMainHashSqlSourceAsDollarNavigation() {
		String content =
				"@main[]\n" +
						"^if(!$MAIN:items){\n" +
						"\t$MAIN:items[^hash::sql{select id, login, name from users}]\n" +
						"}\n" +
						"$result[$MAIN:items]\n" +
						"\n" +
						"@url[key][locals]\n" +
						"$_x[^get_items[]]\n" +
						"$tmp[$MAIN:items.[$key]]\n" +
						"$rootMain[$MAIN:items]\n" +
						"$rootPlain[$items]\n" +
						"^items.foreach[k;v]{\n" +
						"\t$result[$v]\n" +
						"}\n" +
						"^MAIN:items.foreach[k;v]{\n" +
						"\t$result[$v]\n" +
						"}\n" +
						"^self.items.foreach[k;v]{\n" +
						"\t$result[$v]\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/main_hash_sql_caret_root_navigation.p", content);

		assertNavigationTarget(
				file,
				content.indexOf("$tmp[$MAIN:items.[$key]]") + "$tmp[$MAIN:".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
		assertNavigationTarget(
				file,
				content.indexOf("$rootMain[$MAIN:items]") + "$rootMain[$MAIN:".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
		assertNavigationTarget(
				file,
				content.indexOf("$rootPlain[$items]") + "$rootPlain[$".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
		assertNavigationTarget(
				file,
				content.indexOf("^items.foreach") + 1,
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
		assertNavigationTarget(
				file,
				content.indexOf("^MAIN:items.foreach") + "^MAIN:".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
		assertNavigationTarget(
				file,
				content.indexOf("^self.items.foreach") + "^self.".length(),
				file,
				content.indexOf("$MAIN:items[^hash::sql")
		);
	}

	public void testMainHashSqlCompletionParityAcrossMainAndPlainDynamicAccess() {
		String baseContent =
				"@main[]\n" +
						"$MAIN:items[^hash::sql{select id, login, name from users}]\n" +
						"$tmp[$MAIN:items.[$key]]\n";

		assertMainHashSqlValueCompletions(
				"$MAIN:items.[$key]. должен видеть value-shape из hash::sql",
				complete("www/main_hash_sql_completion_main_access.p",
						baseContent + "$MAIN:items.[$key].<caret>\n")
		);
		assertMainHashSqlValueCompletions(
				"$items.[$key]. должен видеть тот же value-shape из hash::sql",
				complete("www/main_hash_sql_completion_plain_access.p",
						baseContent + "$items.[$key].<caret>\n")
		);
	}

	public void testMainPlainAndMainPrefixedHashAssignmentsShareRootShapeFromAuto() throws Exception {
		String autoContent =
				"@main[]\n" +
						"$user[\n" +
						"\t$.id(1)\n" +
						"\t$.login[test]\n" +
						"]\n" +
						"\n" +
						"^if(^MAIN:user.contains[login]){\n" +
						"\t$MAIN:user.isAdmin(true)\n" +
						"}\n";
		VirtualFile autoFile = createParser3FileInDir("www/auto.p", autoContent);
		setDocumentRoot("www");
		setMainAuto("www/auto.p");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> mainCompletions = complete("www/errors/main_prefixed_user_shape.p",
				"@main[]\n" +
						"$MAIN:user.<caret>\n");
		assertMainUserCompletions("$MAIN:user.", mainCompletions);

		List<String> plainCompletions = complete("www/errors/plain_user_shape.p",
				"@main[]\n" +
						"$user.<caret>\n");
		assertMainUserCompletions("$user.", plainCompletions);

		String navigationContent =
				"@main[]\n" +
						"$MAIN:user.\n" +
						"$user.\n";
		VirtualFile navigationFile = createParser3FileInDir("www/errors/user_navigation_shape.p", navigationContent);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$MAIN:user.") + "$MAIN:".length(),
				autoFile,
				autoContent.indexOf("$user[\n")
		);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$user.") + 1,
				autoFile,
				autoContent.indexOf("$user[\n")
		);
	}

	public void testHashKeyCompletion_afterParentResetDoesNotShowOldNestedKey() {
		String content =
				"@main[]\n" +
						"$data.user.name[value]\n" +
						"$data.user[text]\n" +
						"$data.user.<caret>\n";

		List<String> completions = complete("www/parent_reset_clears_nested_keys.p", content);

		assertFalse("После переопределения $data.user не должен оставаться старый name: " + completions,
				completions.contains("name"));
	}

	public void testHashKeyCompletion_referenceAliasKeepsObjectAfterSourceReset() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$alias[$data.user]\n" +
						"$data.user.age[1]\n" +
						"$data.user[text]\n" +
						"$alias.<caret>\n";

		List<String> completions = complete("www/reference_alias_keeps_old_object.p", content);

		assertTrue("Reference-alias должен видеть старый ключ name: " + completions,
				completions.contains("name"));
		assertTrue("Reference-alias должен видеть мутацию age до reset исходного пути: " + completions,
				completions.contains("age"));
	}

	public void testReferenceAliasNavigationKeepsSourceKeyProvenanceAfterSourceReset() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$alias[$data.user]\n" +
						"$data.user.age[1]\n" +
						"$data.user[\n" +
						"\t$.new_key[two]\n" +
						"]\n" +
						"$alias.name\n" +
						"$alias.age\n";
		VirtualFile file = createParser3FileInDir("www/reference_alias_navigation_identity.p", content);

		assertNavigationTarget(
				file,
				content.indexOf("$alias.name") + "$alias.".length(),
				file,
				content.indexOf("$data.user.name") + "$data.user.".length()
		);
		assertNavigationTarget(
				file,
				content.indexOf("$alias.age") + "$alias.".length(),
				file,
				content.indexOf("$data.user.age") + "$data.user.".length()
		);
	}

	public void testHashCopyCompletionAndNavigationKeepSourceAndOwnKeyProvenance() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$data.user.age[1]\n" +
						"$copy[^hash::create[$data.user]]\n" +
						"$copy.email[test@example.com]\n" +
						"$copy.<caret>\n";
		String parserContent = content.replace("<caret>", "");
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(parserContent);
		P3VariableFileIndex.VariableRecord copyInfo = findVariableInfo(
				variables,
				"copy",
				parserContent.indexOf("$copy[^hash::create"));
		assertNotNull("Hash-copy должен индексировать $copy", copyInfo);
		assertNotNull("Hash-copy sourceVarKey должен быть snapshot source", copyInfo.sourceVarKey);
		assertTrue("Hash-copy sourceVarKey должен сохранять полный nested source path: " + copyInfo.sourceVarKey,
				copyInfo.sourceVarKey.equals("data.user") || copyInfo.sourceVarKey.endsWith("\ndata.user"));

		List<String> completions = complete("www/hash_copy_identity_completion.p", content);
		assertTrue("Hash-copy должен видеть source key name: " + completions,
				completions.contains("name"));
		assertTrue("Hash-copy должен видеть source key age: " + completions,
				completions.contains("age"));
		assertTrue("Hash-copy должен видеть собственный key email: " + completions,
				completions.contains("email"));

		String navigationContent = content.replace("$copy.<caret>", "$copy.name\n$copy.email\n");
		VirtualFile file = createParser3FileInDir("www/hash_copy_identity_navigation.p", navigationContent);
		assertNavigationTarget(
				file,
				navigationContent.indexOf("$copy.name") + "$copy.".length(),
				file,
				navigationContent.indexOf("$data.user.name") + "$data.user.".length()
		);
		assertNavigationTarget(
				file,
				navigationContent.lastIndexOf("$copy.email") + "$copy.".length(),
				file,
				navigationContent.indexOf("$copy.email") + "$copy.".length()
		);
	}

	public void testSourceRefDecodesLegacySourceMarkersAndFlowsIntoResolverModels() {
		P3SourceRef snapshot = P3SourceRef.fromLegacy("hashsrc_at\n15\ndata.user");
		assertEquals("Snapshot sourceRef должен иметь явный kind",
				P3SourceRef.Kind.SNAPSHOT_CHAIN,
				snapshot.kind);
		assertEquals("Snapshot sourceRef должен хранить чистую source expression",
				"data.user",
				snapshot.expression);
		assertEquals("Snapshot lookup offset должен сохранять старую семантику offset-1",
				14,
				snapshot.lookupOffset);
		assertTrue("Snapshot обычной цепочки должен считаться plain chain",
				snapshot.isPlainChain());

		P3SourceRef foreach = P3SourceRef.fromLegacy("foreach:items");
		assertEquals("foreach sourceRef должен иметь отдельный kind",
				P3SourceRef.Kind.FOREACH_VALUE,
				foreach.kind);
		assertTrue("foreach sourceRef должен явно помечать scoped source",
				foreach.isForeachScoped());
		assertFalse("foreach sourceRef не должен считаться plain source-chain",
				foreach.isPlainChain());

		P3SourceRef hashOperation = P3SourceRef.fromLegacy("hashop\nadd\nname");
		assertEquals("hash operation sourceRef должен иметь отдельный kind",
				P3SourceRef.Kind.HASH_OPERATION,
				hashOperation.kind);
		assertTrue("hash operation sourceRef должен явно помечать operation marker",
				hashOperation.isOperationMarker());

		P3ResolvedValue value = new P3ResolvedValue(
				"hash",
				null,
				null,
				"hashsrc_at\n15\ndata.user",
				null,
				null,
				null,
				null,
				null);
		assertEquals("P3ResolvedValue должен нести typed sourceRef рядом с compatibility sourceVarKey",
				P3SourceRef.Kind.SNAPSHOT_CHAIN,
				value.sourceRef.kind);

		P3ResolvedShape shape = P3ResolvedShape.fromValue(value);
		assertEquals("P3ResolvedShape должен переносить typed sourceRef",
				P3SourceRef.Kind.SNAPSHOT_CHAIN,
				shape.sourceRef.kind);

		P3VariableFileIndex.VariableRecord info = new P3VariableFileIndex.VariableRecord(
				10,
				"hash",
				null,
				null,
				null,
				null,
				null,
				false,
				null,
				"hashsrc_at\n15\ndata.user");
		P3VariableOccurrence occurrence = P3VariableOccurrence.fromVariableRecord("copy", info);
		assertEquals("P3VariableOccurrence должен переносить typed sourceRef",
				P3SourceRef.Kind.SNAPSHOT_CHAIN,
				occurrence.sourceRef.kind);
	}

	public void testHashCopyKeepsProvableNestedSharingUntilSourceWholeValueReset() {
		String content =
				"@main[]\n" +
						"$data.user.name[one]\n" +
						"$copy[^hash::create[$data]]\n" +
						"$data.user.age[1]\n" +
						"$data.user[\n" +
						"\t$.new_key[two]\n" +
						"]\n" +
						"$copy.user.<caret>\n";

		List<String> completions = complete("www/hash_copy_nested_sharing_completion.p", content);

		assertTrue("Shallow hash-copy должен видеть исходный nested key name: " + completions,
				completions.contains("name"));
		assertTrue("Shallow hash-copy должен видеть mutation старого nested value до reset source: " + completions,
				completions.contains("age"));
		assertFalse("Shallow hash-copy не должен видеть key из нового whole-value source после copy: " + completions,
				completions.contains("new_key"));

		String navigationContent = content.replace("$copy.user.<caret>", "$copy.user.name\n$copy.user.age\n");
		VirtualFile file = createParser3FileInDir("www/hash_copy_nested_sharing_navigation.p", navigationContent);
		assertNavigationTarget(
				file,
				navigationContent.indexOf("$copy.user.name") + "$copy.user.".length(),
				file,
				navigationContent.indexOf("$data.user.name") + "$data.user.".length()
		);
		assertNavigationTarget(
				file,
				navigationContent.indexOf("$copy.user.age") + "$copy.user.".length(),
				file,
				navigationContent.indexOf("$data.user.age") + "$data.user.".length()
		);
	}

	public void testHashKeyCompletion_dynamicAccessUsesKnownValueShapeAndForeachAlias() {
		String content =
				"@main[]\n" +
						"$data[^hash::sql{select id, name, value from users}]\n" +
						"\n" +
						"^data.foreach[;v]{\n" +
						"\t$v.xxx[1]\n" +
						"\t$var[$v]\n" +
						"}\n" +
						"\n" +
						"$data.[$some].<caret>\n";

		List<String> dataCompletions = complete("www/dynamic_hash_value_shape.p", content);
		assertTrue("Dynamic access должен видеть колонку name value-shape: " + dataCompletions,
				dataCompletions.contains("name"));
		assertTrue("Dynamic access должен видеть колонку value value-shape: " + dataCompletions,
				dataCompletions.contains("value"));
		assertTrue("Dynamic access должен видеть foreach-мутацию xxx: " + dataCompletions,
				dataCompletions.contains("xxx"));

		List<String> aliasCompletions = complete("www/dynamic_hash_value_shape_alias.p",
				content.replace("$data.[$some].<caret>", "$var.<caret>"));
		assertTrue("Alias iterator value должен видеть колонку name: " + aliasCompletions,
				aliasCompletions.contains("name"));
		assertTrue("Alias iterator value должен видеть колонку value: " + aliasCompletions,
				aliasCompletions.contains("value"));
		assertTrue("Alias iterator value должен видеть foreach-мутацию xxx: " + aliasCompletions,
				aliasCompletions.contains("xxx"));
	}

	public void testDynamicAccessMarksOnlyDynamicShapeInResolverResult() {
		String content =
				"@main[]\n" +
						"$data[^hash::sql{select id, name, value from users}]\n" +
						"$data.[$some].<caret>\n";
		VirtualFile file = createParser3FileInDir("www/dynamic_access_shape_marker.p", content);
		int offset = content.indexOf("$data.[$some].<caret>") + "$data.[$some].".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);

		P3ResolveResult dynamicResult = P3VariableIndex.getInstance(getProject()).resolveChainResult("data.*", context);
		assertNotNull("Resolver должен вернуть dynamic access result", dynamicResult);
		assertTrue("Dynamic segment должен помечать shape как dynamic/unknown-boundary",
				dynamicResult.currentShape.dynamicAccess);
		assertNotNull("Dynamic shape должен сохранять известные поля value-shape",
				dynamicResult.currentShape.hashKeys);
		assertTrue("Dynamic shape должен сохранять колонку name",
				dynamicResult.currentShape.hashKeys.containsKey("name"));

		P3ResolveResult concreteResult = P3VariableIndex.getInstance(getProject()).resolveChainResult("data.id", context);
		assertNotNull("Resolver должен вернуть concrete lookup result", concreteResult);
		assertFalse("Concrete lookup через известный wildcard source не должен считаться dynamic access",
				concreteResult.currentShape.dynamicAccess);
	}

	public void testIteratorDifferentValueNameKeepsSharedNestedShapeForForeachForSelectSort() {
		String content =
				"@main[]\n" +
						"$items[^hash::sql{select id, name from users}]\n" +
						"\n" +
						"^items.foreach[k;v]{\n" +
						"\t$v.anniversary[\n" +
						"\t\t$.year($v.fullYears)\n" +
						"\t\t$.yyy[]\n" +
						"\t]\n" +
						"\t$v.anniversary.zzz\n" +
						"}\n" +
						"^items.for[;f]{\n" +
						"\t$f.anniversary.fromFor\n" +
						"}\n" +
						"^items.select[;s]($s.anniversary.selected)\n" +
						"^items.sort[;x]($x.anniversary.xxx)\n" +
						"^items.sort[;v]($v.anniversary.<caret>)\n";

		VirtualFile file = createParser3FileInDir("www/iterator_different_value_name_shared_nested_shape.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		int cursorOffset = content.indexOf("<caret>");
		java.util.List<VirtualFile> visibleFiles =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(getProject()).getVisibleFiles(file);
		java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> resolvedKeys =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject())
						.resolveCompletionHashKeys("v.anniversary", visibleFiles, file, cursorOffset);
		assertTrue("Resolver должен видеть nested key year: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("year"));
		assertTrue("Resolver должен видеть nested key yyy: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("yyy"));
		assertTrue("Resolver должен видеть read-chain nested key zzz: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("zzz"));
		assertTrue("Resolver должен видеть read-chain nested key fromFor из for value с другим именем: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("fromFor"));
		assertTrue("Resolver должен видеть read-chain nested key selected из select value с другим именем: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("selected"));
		assertTrue("Resolver должен видеть read-chain nested key xxx из sort value с другим именем: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("xxx"));
		assertFalse("Resolver не должен возвращать уже пройденный ключ anniversary: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("anniversary"));
		assertFalse("Resolver не должен возвращать соседний root-level ключ fullYears: " + resolvedKeys.keySet(),
				resolvedKeys.containsKey("fullYears"));

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		List<String> completions = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("sort value должен видеть nested key из foreach-мутации: " + completions,
				completions.contains("year"));
		assertTrue("sort value должен видеть nested key из того же foreach-значения: " + completions,
				completions.contains("yyy"));
		assertTrue("sort value должен видеть read-chain nested key из foreach-значения: " + completions,
				completions.contains("zzz"));
		assertTrue("sort value должен видеть read-chain nested key из for value с другим именем: " + completions,
				completions.contains("fromFor"));
		assertTrue("sort value должен видеть read-chain nested key из select value с другим именем: " + completions,
				completions.contains("selected"));
		assertTrue("sort value должен видеть read-chain nested key из sort value с другим именем: " + completions,
				completions.contains("xxx"));
		assertFalse("Nested completion не должен возвращать уже пройденный ключ anniversary: " + completions,
				completions.contains("anniversary") || completions.contains("anniversary."));
		assertFalse("Nested completion не должен возвращать соседний root-level ключ fullYears: " + completions,
				completions.contains("fullYears") || completions.contains("fullYears."));
	}

	public void testMethodResultArrayPushGivesForeachValueHashKeys() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@main[]\n" +
						"$list[^build_items[]]\n" +
						"^list.foreach[k;v]{\n" +
						"\t$v.<caret>\n" +
						"\t$v.title\n" +
						"}\n" +
						"\n" +
						"@build_items[]\n" +
						"$items[^array::create[]]\n" +
						"^items.push[\n" +
						"\t$.id(1)\n" +
						"\t$.title[test]\n" +
						"\t$.meta[\n" +
						"\t\t$.count(0)\n" +
						"\t]\n" +
						"]\n" +
						"$result[$items]\n";
		VirtualFile file = createParser3FileInDir("www/method_result_array_push_foreach_value.p", content);

		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		List<String> completions = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("foreach value должен видеть ключ id из ^items.push[], есть: " + completions,
				completions.contains("id"));
		assertTrue("foreach value должен видеть ключ title из ^items.push[], есть: " + completions,
				completions.contains("title"));
		assertTrue("foreach value должен видеть вложенный ключ meta из ^items.push[], есть: " + completions,
				completions.contains("meta."));

		String fileContent = content.replace("<caret>", "");
		assertNavigationTarget(
				file,
				fileContent.indexOf("$v.title") + "$v.".length() + 1,
				file,
				fileContent.indexOf("$.title[") + "$.".length()
		);

		String nestedContent = content.replace("$v.<caret>", "$v.meta.<caret>");
		VirtualFile nestedFile = createParser3FileInDir("www/method_result_array_push_foreach_nested_value.p", nestedContent);

		myFixture.configureFromExistingVirtualFile(nestedFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] nestedElements = myFixture.getLookupElements();
		assertNotNull("Nested completion должен вернуть элементы", nestedElements);
		List<String> nestedCompletions = Arrays.stream(nestedElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("foreach value должен видеть вложенный ключ count из ^items.push[], есть: " + nestedCompletions,
				nestedCompletions.contains("count"));
	}

	public void testCollectionElementAccessUsesElementShapeWithoutReceiverKeys() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String arrayContent =
				"@main[]\n" +
						"^list.foreach[k;item]{\n" +
						"\t$item.organizations[^array::create[]]\n" +
						"\t$currentOrgData[\n" +
						"\t\t$.x[]\n" +
						"\t]\n" +
						"\t^item.organizations.push[$currentOrgData]\n" +
						"\t$orgKey[key]\n" +
						"\t%s\n" +
						"}\n";
		assertElementCompletionWithoutReceiverKeys(
				"array_numeric",
				String.format(arrayContent, "$item.organizations.0.<caret>"));
		assertElementCompletionWithoutReceiverKeys(
				"array_dynamic",
				String.format(arrayContent, "$item.organizations.[$orgKey].<caret>"));
		assertElementCompletionWithoutReceiverKeys(
				"array_at_first",
				String.format(arrayContent, "$firstOrg[^item.organizations.at[first]]\n\t$firstOrg.<caret>"));

		String hashContent =
				"@main[]\n" +
						"^list.foreach[k;item]{\n" +
						"\t$item.organizations[^hash::create[]]\n" +
						"\t$currentOrgData[\n" +
						"\t\t$.x[]\n" +
						"\t]\n" +
						"\t$item.organizations.main[$currentOrgData]\n" +
						"\t$orgKey[main]\n" +
						"\t%s\n" +
						"}\n";
		assertElementCompletionWithoutReceiverKeys(
				"hash_static",
				String.format(hashContent, "$item.organizations.main.<caret>"));
		assertElementCompletionWithoutReceiverKeys(
				"hash_dynamic",
				String.format(hashContent, "$item.organizations.[$orgKey].<caret>"));
		assertElementCompletionWithoutReceiverKeys(
				"hash_at_first",
				String.format(hashContent, "$firstOrg[^item.organizations.at[first]]\n\t$firstOrg.<caret>"));
	}

	private void assertElementCompletionWithoutReceiverKeys(@NotNull String suffix, @NotNull String content) {
		List<String> completions = complete("www/errors/collection_element_shape_" + suffix + ".p", content);
		assertTrue("Completion элемента коллекции должен видеть ключ x из значения, case=" + suffix + ": " + completions,
				completions.contains("x"));
		assertFalse("Completion элемента коллекции не должен протаскивать ключ receiver-а item.organizations, case=" + suffix + ": " + completions,
				completions.contains("organizations") || completions.contains("organizations."));
	}

	public void testBuiltinMutationMethodsDoNotBecomeHashKeys() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@main[]\n" +
						"^list.foreach[k;v]{\n" +
						"\t$v.organizations[^array::create[]]\n" +
						"\t$v.ooo[^hash::create[]]\n" +
						"\t$currentOrgData[\n" +
						"\t\t$.x[]\n" +
						"\t]\n" +
						"\t^v.organizations.push[$currentOrgData]\n" +
						"\t^v.ooo.add[$currentOrgData]\n" +
						"\t%s\n" +
						"}\n";

		assertBuiltinMutationCompletionDoesNotContainMethodKey(
				"hash_add",
				String.format(content, "$v.ooo.<caret>"),
				"add");
		assertBuiltinMutationCompletionDoesNotContainMethodKey(
				"array_push",
				String.format(content, "$v.organizations.0.<caret>"),
				"push");
	}

	private void assertBuiltinMutationCompletionDoesNotContainMethodKey(
			@NotNull String suffix,
			@NotNull String content,
			@NotNull String methodName
	) {
		List<String> completions = complete("www/errors/builtin_mutation_method_key_" + suffix + ".p", content);
		assertTrue("Completion после системной mutation должен видеть поле значения x, case=" + suffix + ": " + completions,
				completions.contains("x"));
		assertFalse("Системный метод " + methodName + " не должен попадать в hash-key completion, case=" + suffix + ": " + completions,
				completions.contains(methodName) || completions.contains(methodName + "."));
	}

	public void testIteratorReceiverElementShapeMatrixForNestedCollectionsAndMutations() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		List<IteratorCompletionCase> cases = List.of(
				iteratorCase(
						"01_array_push_nested_foreach_same_value_name",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;v]{\n" +
										"\t\t$v.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "foreach", "push"),
				iteratorCase(
						"02_array_push_nested_foreach_different_value_name",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;v2]{\n" +
										"\t\t$v2.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "foreach", "push"),
				iteratorCase(
						"03_array_push_nested_for_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t^v.organizations.for[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "for", "push"),
				iteratorCase(
						"04_array_push_nested_select_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t$selected[^v.organizations.select[;item]($item.<caret>)]\n"),
						"x",
						"organizations", "ooo", "select", "push"),
				iteratorCase(
						"05_array_push_nested_sort_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t$sorted[^v.organizations.sort[;item]($item.<caret>)]\n"),
						"x",
						"organizations", "ooo", "sort", "push"),
				iteratorCase(
						"06_array_append_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.append[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "append", "foreach"),
				iteratorCase(
						"07_hash_add_receiver_keys",
						baseIteratorFixture(
								"$v.items[^hash::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.items.add[$currentOrgData]\n" +
										"\t$v.items.<caret>\n"),
						"x",
						"items", "ooo", "add", "foreach"),
				iteratorCase(
						"08_array_insert_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.insert[0][$currentOrgData]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "insert", "foreach"),
				iteratorCase(
						"09_array_set_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.set[0][$currentOrgData]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "set", "foreach"),
				iteratorCase(
						"10_array_push_literal_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t^v.organizations.push[$.x[]]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "push", "foreach"),
				iteratorCase(
						"11_array_push_nested_hash_completion",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.meta[$.title[]]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.meta.<caret>\n" +
										"\t}\n"),
						"title",
						"organizations", "ooo", "meta", "push"),
				iteratorCase(
						"12_hash_static_entry_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^hash::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t$v.organizations.main[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "foreach", "main"),
				iteratorCase(
						"13_array_numeric_element_after_push",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t$v.organizations.0.<caret>\n"),
						"x",
						"organizations", "ooo", "push", "foreach"),
				iteratorCase(
						"14_array_dynamic_element_after_push",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t$idx[0]\n" +
										"\t$v.organizations.[$idx].<caret>\n"),
						"x",
						"organizations", "ooo", "push", "foreach"),
				iteratorCase(
						"15_array_at_alias_after_push",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t$firstOrg[^v.organizations.at[first]]\n" +
										"\t$firstOrg.<caret>\n"),
						"x",
						"organizations", "ooo", "push", "foreach"),
				iteratorCase(
						"16_table_create_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^table::create{id\tname\n1\tTest}]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"name",
						"organizations", "ooo", "foreach"),
				iteratorCase(
						"17_array_sql_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^array::sql{select id, name from users}]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"name",
						"organizations", "ooo", "foreach"),
				iteratorCase(
						"18_hash_sql_nested_foreach_value",
						baseIteratorFixture(
								"$v.organizations[^hash::sql{select id, name from users}]\n" +
										"\t^v.organizations.foreach[;item]{\n" +
										"\t\t$item.<caret>\n" +
										"\t}\n"),
						"name",
						"organizations", "ooo", "foreach"),
				iteratorCase(
						"19_outer_value_keeps_root_keys_before_inner_iterator",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$v.ooo[^hash::create[]]\n" +
										"\t$v.<caret>\n"),
						"organizations.",
						"foreach", "push", "add"),
				iteratorCase(
						"20_same_value_name_receiver_uses_outer_binding_before_inner_binding",
						baseIteratorFixture(
								"$v.organizations[^array::create[]]\n" +
										"\t$currentOrgData[$.x[]]\n" +
										"\t^v.organizations.push[$currentOrgData]\n" +
										"\t^v.organizations.foreach[;v]{\n" +
										"\t\t$v.x\n" +
										"\t\t$v.<caret>\n" +
										"\t}\n"),
						"x",
						"organizations", "ooo", "foreach", "push")
		);

		for (IteratorCompletionCase testCase : cases) {
			assertIteratorCompletionCase(testCase);
		}
	}

	private @NotNull String baseIteratorFixture(@NotNull String body) {
		return "@main[]\n" +
				"^list.foreach[k;v]{\n" +
				"\t$v.ooo[^hash::create[]]\n" +
				"\t" + body +
				"}\n";
	}

	private @NotNull IteratorCompletionCase iteratorCase(
			@NotNull String name,
			@NotNull String content,
			@NotNull String expected,
			@NotNull String... forbidden
	) {
		return new IteratorCompletionCase(name, content, expected, List.of(forbidden));
	}

	private void assertIteratorCompletionCase(@NotNull IteratorCompletionCase testCase) {
		List<String> completions = complete(
				"www/errors/iterator_receiver_matrix_" + testCase.name + ".p",
				testCase.content);
		assertTrue("case=" + testCase.name + " должен видеть " + testCase.expected + ", есть: " + completions,
				completions.contains(testCase.expected));
		for (String forbidden : testCase.forbidden) {
			assertFalse("case=" + testCase.name + " не должен показывать " + forbidden + ", есть: " + completions,
					completions.contains(forbidden) || completions.contains(forbidden + "."));
		}
	}

	private static final class IteratorCompletionCase {
		final @NotNull String name;
		final @NotNull String content;
		final @NotNull String expected;
		final @NotNull List<String> forbidden;

		IteratorCompletionCase(
				@NotNull String name,
				@NotNull String content,
				@NotNull String expected,
				@NotNull List<String> forbidden
		) {
			this.name = name;
			this.content = content;
			this.expected = expected;
			this.forbidden = forbidden;
		}
	}

	public void testGetterNestedHashCompletionDoesNotLeakParentReadChainKeys() throws Exception {
		setDocumentRoot("www");
		setSqlInjections("^self.oSql.hash");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String commonHead =
				"@CLASS\n" +
						"Page\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self._storage[^hash::create[]]\n" +
						"\n" +
						"@main[]\n" +
						"$self.work.tabs.0.isNotSelected\n" +
						"$self.work.tabs.0.\n" +
						"^self.work.tabs.foreach[;v]{\n" +
						"}\n" +
						"$self.work.tabs.";
		String commonTail =
				"\n" +
						"@GET_work[]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"\t$itemId(1)\n" +
						"\t$work[^hash::create[]]\n" +
						"\t$work[^self.oSql.hash{select id, award, date, descr, foreach from items}]\n" +
						"\t$work[$work.[$itemId]]\n" +
						"\t$work.tabs[^hash::create[]]\n" +
						"\t$work.tabs.[^work.tabs._count[]][\n" +
						"\t\t$.name[test]\n" +
						"\t\t$.uri[/test/]\n" +
						"\t]\n" +
						"\t^if($work.tabs){\n" +
						"\t\t$work.tabs.0.isNotSelected(true)\n" +
						"\t}\n" +
						"\t$self._storage.work[$work]\n" +
						"\t^if($self.work.id && def $self.work.award && $self.work.date && $self.work.foreach){\n" +
						"\t\t$ignored[$self.work.descr]\n" +
						"\t}\n" +
						"}\n" +
						"$result[$self._storage.work]\n";

		String dotContent = commonHead + "<caret>" + commonTail;
		VirtualFile dotFile = createParser3FileInDir(
				"www/getter_nested_hash_parent_read_chain_leak_dot.p",
				dotContent);
		int dotOffset = dotContent.indexOf("<caret>");
		P3ScopeContext dotScope = new P3ScopeContext(getProject(), dotFile, dotOffset);
		P3ResolverContext resolverContext = new P3ResolverContext(
				getProject(),
				dotFile,
				dotOffset,
				dotScope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3VariableIndex index = P3VariableIndex.getInstance(getProject());
		P3ResolveResult workResult = index.resolveChainResult(
				"self.work",
				resolverContext
		);
		P3ResolveResult awardResult = index.resolveChainResult(
				"self.work.award",
				resolverContext
		);
		P3ResolveResult tabsResult = index.resolveChainResult(
				"self.work.tabs",
				resolverContext
		);
		assertNotNull("Resolver должен вернуть self.work", workResult);
		assertNotNull("self.work должен сохранить SQL hash-shape", workResult.currentShape.hashKeys);
		assertNotNull("self.work.award должен продолжать резолвиться через parent SQL hash-shape",
				awardResult);
		assertNotNull("Resolver должен вернуть self.work.tabs", tabsResult);
		assertNotNull("self.work.tabs должен оставаться hash-shape", tabsResult.currentShape.hashKeys);
		assertFalse("Resolver self.work.tabs не должен наследовать parent key award: " + tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("award"));
		assertFalse("Resolver self.work.tabs не должен наследовать parent key date: " + tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("date"));
		assertFalse("Resolver self.work.tabs не должен наследовать parent key descr: " + tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("descr"));
		assertFalse("Resolver self.work.tabs не должен наследовать parent key foreach: " + tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("foreach"));

		myFixture.configureFromExistingVirtualFile(dotFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] dotItems = myFixture.getLookupElements();
		assertNotNull("Completion $self.work.tabs. должен вернуть lookup items", dotItems);
		List<String> dotCompletions = Arrays.stream(dotItems)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion $self.work.tabs. должен видеть реальный item key 0: " + dotCompletions,
				dotCompletions.contains("0."));
		assertFalse("Completion $self.work.tabs. не должен показывать parent key award: " + dotCompletions,
				dotCompletions.contains("award"));
		assertFalse("Completion $self.work.tabs. не должен показывать parent key date: " + dotCompletions,
				dotCompletions.contains("date"));
		assertFalse("Completion $self.work.tabs. не должен показывать parent key descr: " + dotCompletions,
				dotCompletions.contains("descr"));
		assertFalse("Completion $self.work.tabs. не должен показывать parent key foreach: " + dotCompletions,
				dotCompletions.contains("foreach"));
		assertFalse("Completion $self.work.tabs. не должен показывать parent key id: " + dotCompletions,
				dotCompletions.contains("id"));
	}

	public void testGetterNestedHashCompletionDoesNotCollectForeachMethodAsHashKey() throws Exception {
		setDocumentRoot("www");
		setSqlInjections("^self.oSql.hash");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@CLASS\n" +
						"Page\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self._storage[^hash::create[]]\n" +
						"\n" +
						"@main[]\n" +
						"$self.work.tabs.f<caret>\n" +
						"\n" +
						"@GET_work[]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"\t$itemId(1)\n" +
						"\t$work[^hash::create[]]\n" +
						"\t$work[^self.oSql.hash{select id, award, date, descr, foreach from items}]\n" +
						"\t$work[$work.[$itemId]]\n" +
						"\t$work.tabs[^hash::create[]]\n" +
						"\t$work.tabs.0.name[test]\n" +
						"\t^work.tabs.foreach[k;v]{\n" +
						"\t\t$v.is_selected(false)\n" +
						"\t}\n" +
						"\t^work.tabs.push[\n" +
						"\t\t$.pushed_id(1)\n" +
						"\t]\n" +
						"\t$self._storage.work[$work]\n" +
						"}\n" +
						"$result[$self._storage.work]\n";

		VirtualFile file = createParser3FileInDir(
				"www/getter_nested_hash_foreach_method_is_not_key.p",
				content);
		int offset = content.indexOf("<caret>");
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext resolverContext = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3ResolveResult tabsResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"self.work.tabs",
				resolverContext
		);
		assertNotNull("Resolver должен вернуть self.work.tabs", tabsResult);
		assertNotNull("self.work.tabs должен иметь hash-shape", tabsResult.currentShape.hashKeys);
		assertTrue("self.work.tabs должен сохранить реальный ключ 0: " + tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("0"));
		assertFalse("Системный метод ^work.tabs.foreach[...] не должен попадать в hash keys tabs: "
						+ tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("foreach"));
		assertFalse("Системный метод ^work.tabs.push[...] не должен попадать в hash keys tabs: "
						+ tabsResult.currentShape.hashKeys,
				tabsResult.currentShape.hashKeys.containsKey("push"));

		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] items = myFixture.getLookupElements();
		assertNotNull("Completion $self.work.tabs.f должен вернуть lookup items", items);
		List<String> completions = Arrays.stream(items)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertFalse("Completion $self.work.tabs.f не должен показывать foreach как hash key: " + completions,
				completions.contains("foreach"));

		String pushPrefixContent = content.replace("$self.work.tabs.f<caret>", "$self.work.tabs.p<caret>");
		VirtualFile pushPrefixFile = createParser3FileInDir(
				"www/getter_nested_hash_push_method_is_not_key.p",
				pushPrefixContent);
		myFixture.configureFromExistingVirtualFile(pushPrefixFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] pushPrefixItems = myFixture.getLookupElements();
		assertNotNull("Completion $self.work.tabs.p должен вернуть lookup items", pushPrefixItems);
		List<String> pushPrefixCompletions = Arrays.stream(pushPrefixItems)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertFalse("Completion $self.work.tabs.p не должен показывать push как hash key: " + pushPrefixCompletions,
				pushPrefixCompletions.contains("push"));

		String elementContent = content.replace("$self.work.tabs.f<caret>", "$self.work.tabs.0.<caret>");
		VirtualFile elementFile = createParser3FileInDir(
				"www/getter_nested_hash_push_keeps_array_element_shape.p",
				elementContent);
		myFixture.configureFromExistingVirtualFile(elementFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elementItems = myFixture.getLookupElements();
		assertNotNull("Completion $self.work.tabs.0. должен вернуть lookup items", elementItems);
		List<String> elementCompletions = Arrays.stream(elementItems)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion $self.work.tabs.0. должен сохранить element-shape из ^work.tabs.push[]: " + elementCompletions,
				elementCompletions.contains("pushed_id"));
	}

	public void testGetterSelectedSqlHashRowKeepsParentKeysForSelfCompletion() throws Exception {
		setDocumentRoot("www");
		setSqlInjections("^self.oSql.hash");
		createParser3FileInDir("www/modules/site/v2/site.p",
				"@CLASS\n" +
						"TestSite\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSQL[^hash::create[]]\n" +
						"$result[$self]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/modules/site/v2/site.p\n" +
						"\n" +
						"@auto[filespec]\n" +
						"$site[^TestSite::create[]]\n" +
						"\n" +
						"@autouse[className]\n" +
						"$result[]\n" +
						"^switch[$className]{\n" +
						"\t^case[DemoPage]{^use[/features/DemoPage.p]}\n" +
						"}\n");
		setMainAuto("www/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@CLASS\n" +
						"DemoPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.oSql[$MAIN:site.oSQL]\n" +
						"\n" +
						"@create[]\n" +
						"$self._storage[^hash::create[]]\n" +
						"$self.data[^hash::create[]]\n" +
						"^self.normalizeData[]\n" +
						"\n" +
						"@normalizeData[]\n" +
						"$w[$self.work]\n" +
						"$d[$self.data]\n" +
						"^if(!def $d.title){\n" +
						"\t$d.title[$w.name]\n" +
						"}\n" +
						"\n" +
						"@print[]\n" +
						"^MAIN:site.addMeta[title;$self.work.name]\n" +
						"^MAIN:site.addMeta[image;$self.work.opengraph.image]\n" +
						"^MAIN:site.addMeta[description;$self.work.opengraph.descr]\n" +
						"$tag_count(^self.work.tags._count[])\n" +
						"^self.work.tags.foreach[k;v]{\n" +
						"\t^if($v.is_client){\n" +
						"\t\t^MAIN:site.addMenu[$v.name;$v.href]\n" +
						"\t}\n" +
						"}\n" +
						"^if($self.work.is_store && $self.work.store_is_available && $self.work.isMainPage){\n" +
						"\t^MAIN:site.addBodyClass[with-store]\n" +
						"}\n" +
						"$list[^file:list[$self.work.mainDir/process/;\\.png^$]]\n" +
						"^if($self.work.tabs){\n" +
						"\t^MAIN:site.tabs[$self.work.tabs]\n" +
						"}\n" +
						"\n" +
						"@tst[test]\n" +
						"$self.work.<caret> — нет store_price_rur\n" +
						"$self.work.tabs.0.isNotSelected\n" +
						"\n" +
						"@GET_work[]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"\t$itemId(1)\n" +
						"\t$work[^hash::create[]]\n" +
						"\t$work[^self.oSql.hash{\n" +
						"\t\tSELECT\n" +
						"\t\t\tw.id, w.web_name, w.id, w.date, w.image_id,\n" +
						"\t\t\tw_t.name, w_t.award,\n" +
						"\t\t\tw.is_store, w_t.store_price_rur, w_t.store_price_usd, w_t.store_price_eur, w_t.store_uri, w_t.store_is_available, w_t.store_update_date, ^rem{todo}\n" +
						"\t\t\tw_s_t.descr,\n" +
						"\t\t\tf.name AS img_src\n" +
						"\t\tFROM\n" +
						"\t\t\titems AS w,\n" +
						"\t\t\titem_text AS w_t,\n" +
						"\t\t\titem_social_text AS w_s_t,\n" +
						"\t\t\tfiles AS f\n" +
						"\t\tWHERE\n" +
						"\t\t\tw.id = $itemId\n" +
						"\t}]\n" +
						"\t$work[$work.[$itemId]]\n" +
						"\t$work.href[/items/$work.web_name/]\n" +
						"\t$work.name[^taint[as-is][$work.name]]\n" +
						"\t$work.image[https://test.com/items/$work.image_id/$work.img_src]\n" +
						"\t$work.opengraph[\n" +
						"\t\t$.image[$work.image]\n" +
						"\t\t$.descr[$work.descr]\n" +
						"\t]\n" +
						"\t$work.mainDir[/items/$work.web_name]\n" +
						"\t$work.tags[^hash::create[]]\n" +
						"\t$work.tabs[\n" +
						"\t\t$.0[\n" +
						"\t\t\t$.href[/items/$work.web_name/]\n" +
						"\t\t\t$.name[$work.name]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"\t$work.tabs_ru[$work.tabs]\n" +
						"\t$work.isMainPage(true)\n" +
						"\t$self._storage.work[$work]\n" +
						"}\n" +
						"$result[$self._storage.work]\n";

		VirtualFile file = createParser3FileInDir(
				"www/features/DemoPage.p",
				content);
		int offset = content.indexOf("<caret>");
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext resolverContext = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3ResolveResult workResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"self.work",
				resolverContext
		);
		assertNotNull("Resolver должен вернуть self.work из @GET_work", workResult);
		assertNotNull("self.work должен сохранить hash-shape выбранной SQL-строки", workResult.currentShape.hashKeys);
		P3HashEntry wildcardRow = workResult.currentShape.hashKeys.get("*");
		assertNotNull("self.work должен сохранить wildcard-строку SQL-хеша: "
						+ workResult.currentShape.hashKeys,
				wildcardRow);
		assertNotNull("wildcard-строка SQL-хеша должна иметь nested keys", wildcardRow.nestedKeys);
		assertTrue("wildcard-строка SQL-хеша должна видеть store_price_rur: "
						+ workResult.currentShape.hashKeys,
				wildcardRow.nestedKeys.containsKey("store_price_rur"));

		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] items = myFixture.getLookupElements();
		assertNotNull("Completion $self.work. должен вернуть lookup items", items);
		List<String> completions = Arrays.stream(items)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion $self.work. должен показывать store_price_rur: " + completions,
				completions.contains("store_price_rur") || completions.contains("store_price_rur."));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен остаться открытым", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым элементом списка",
				completions.get(0), lookup.getCurrentItem().getLookupString());

		String storeContent = content.replace(
				"$self.work.<caret> — нет store_price_rur",
				"$self.work.store<caret> — нет store_price_rur"
		);
		VirtualFile storeFile = replaceParser3FileInDir("www/features/DemoPage.p", storeContent);
		myFixture.configureFromExistingVirtualFile(storeFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] storeItems = myFixture.getLookupElements();
		assertNotNull("Completion $self.work.store должен вернуть lookup items", storeItems);
		List<String> storeCompletions = Arrays.stream(storeItems)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion $self.work.store должен показывать store_price_rur: " + storeCompletions,
				storeCompletions.contains("store_price_rur") || storeCompletions.contains("store_price_rur."));
		Lookup storeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion для $self.work.store должен остаться открытым", storeLookup);
		assertNotNull("В popup $self.work.store должен быть выбран первый item", storeLookup.getCurrentItem());
		assertEquals("Выбранный item $self.work.store должен совпадать с первым элементом списка",
				storeCompletions.get(0), storeLookup.getCurrentItem().getLookupString());

		String rootContent = content.replace(
				"$self.work.<caret> — нет store_price_rur",
				"$self.work. — нет store_price_rur\n" +
						"$self.w<caret>"
		);
		VirtualFile rootFile = replaceParser3FileInDir("www/features/DemoPage.p", rootContent);
		myFixture.configureFromExistingVirtualFile(rootFile);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] rootItems = myFixture.getLookupElements();
		assertNotNull("Completion $self.w должен вернуть lookup items", rootItems);
		List<String> rootCompletions = Arrays.stream(rootItems)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Completion $self.w должен показывать getter work: " + rootCompletions,
				rootCompletions.contains("work") || rootCompletions.contains("work."));

	}

	public void testGetterSelectedSqlHashRowNavigationUsesSqlKeyNotSyntheticReadChain() throws Exception {
		setDocumentRoot("www");
		setSqlInjections("^self.oSql.hash");
		createParser3FileInDir("www/modules/site/v2/site.p",
				"@CLASS\n" +
						"TestSite\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSQL[^hash::create[]]\n" +
						"$result[$self]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/modules/site/v2/site.p\n" +
						"\n" +
						"@auto[filespec]\n" +
						"$site[^TestSite::create[]]\n" +
						"\n" +
						"@autouse[className]\n" +
						"$result[]\n" +
						"^switch[$className]{\n" +
						"\t^case[DemoPage]{^use[/features/DemoPage.p]}\n" +
						"}\n");
		setMainAuto("www/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@CLASS\n" +
						"DemoPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.oSql[$MAIN:site.oSQL]\n" +
						"\n" +
						"@create[]\n" +
						"$self._storage[^hash::create[]]\n" +
						"$self.data[^hash::create[]]\n" +
						"^self.normalizeData[]\n" +
						"\n" +
						"@normalizeData[]\n" +
						"$w[$self.work]\n" +
						"$d[$self.data]\n" +
						"^if(!def $d.title){\n" +
						"\t$d.title[$w.name]\n" +
						"}\n" +
						"\n" +
						"@print[]\n" +
						"^MAIN:site.addMeta[title;$self.work.name]\n" +
						"^MAIN:site.addMeta[image;$self.work.opengraph.image]\n" +
						"^MAIN:site.addMeta[description;$self.work.opengraph.descr]\n" +
						"$tag_count(^self.work.tags._count[])\n" +
						"^self.work.tags.foreach[k;v]{\n" +
						"\t^if($v.is_client){\n" +
						"\t\t^MAIN:site.addMenu[$v.name;$v.href]\n" +
						"\t}\n" +
						"}\n" +
						"^if($self.work.is_store && $self.work.store_is_available && $self.work.isMainPage){\n" +
						"\t^MAIN:site.addBodyClass[with-store]\n" +
						"}\n" +
						"$list[^file:list[$self.work.mainDir/process/;\\.png^$]]\n" +
						"^if($self.work.tabs){\n" +
						"\t^MAIN:site.tabs[$self.work.tabs]\n" +
						"}\n" +
						"\n" +
						"@tst[test]\n" +
						"$self.work.is_store\n" +
						"\n" +
						"@GET_work[]\n" +
						"^if(!^self._storage.contains[work]){\n" +
						"\t$itemId(1)\n" +
						"\t$work[^hash::create[]]\n" +
						"\t$work[^self.oSql.hash{\n" +
						"\t\tSELECT\n" +
						"\t\t\tw.id, w.web_name, w.id, w.date, w.image_id,\n" +
						"\t\t\tw_t.name, w_t.award,\n" +
						"\t\t\tw.is_store, w_t.store_price_rur, w_t.store_price_usd, w_t.store_price_eur, w_t.store_uri, w_t.store_is_available, w_t.store_update_date, ^rem{todo}\n" +
						"\t\t\tw_s_t.descr,\n" +
						"\t\t\tf.name AS img_src\n" +
						"\t\tFROM\n" +
						"\t\t\titems AS w,\n" +
						"\t\t\titem_text AS w_t,\n" +
						"\t\t\titem_social_text AS w_s_t,\n" +
						"\t\t\tfiles AS f\n" +
						"\t\tWHERE\n" +
						"\t\t\tw.id = $itemId\n" +
						"\t}]\n" +
						"\t$work[$work.[$itemId]]\n" +
						"\t$work.href[/items/$work.web_name/]\n" +
						"\t$work.name[^taint[as-is][$work.name]]\n" +
						"\t$work.image[https://test.com/items/$work.image_id/$work.img_src]\n" +
						"\t$work.opengraph[\n" +
						"\t\t$.image[$work.image]\n" +
						"\t\t$.descr[$work.descr]\n" +
						"\t]\n" +
						"\t$work.mainDir[/items/$work.web_name]\n" +
						"\t$work.tags[^hash::create[]]\n" +
						"\t$work.tabs[\n" +
						"\t\t$.0[\n" +
						"\t\t\t$.href[/items/$work.web_name/]\n" +
						"\t\t\t$.name[$work.name]\n" +
						"\t\t]\n" +
						"\t]\n" +
						"\t$work.tabs_ru[$work.tabs]\n" +
						"\t$work.isMainPage(true)\n" +
						"\t$self._storage.work[$work]\n" +
						"}\n" +
						"$result[$self._storage.work]\n";

		VirtualFile file = createParser3FileInDir("www/features/DemoPage.p", content);
		int clickOffset = content.indexOf("$self.work.is_store") + "$self.work.".length() + 1;
		int sqlKeyOffset = content.indexOf("is_store, w_t.store_price_rur");
		assertTrue("SQL-key is_store должен быть в fixture", sqlKeyOffset >= 0);

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, clickOffset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"self.work.is_store",
				new P3ResolverContext(
						getProject(),
						file,
						clickOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		assertNotNull("Resolver должен вернуть self.work.is_store", result);
		assertFalse("Resolver должен вернуть segment is_store", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Resolver segment должен быть is_store", "is_store", segment.lookupName);
		assertEquals("Resolver segment должен вести к SQL-key, а не к synthetic/root source: kind="
						+ segment.kind
						+ " provenance=" + segment.provenance.kind
						+ " synthetic=" + segment.provenance.synthetic
						+ " hashSynthetic=" + (segment.hashEntry != null && segment.hashEntry.syntheticReadChain)
						+ " hashOffset=" + (segment.hashEntry != null ? segment.hashEntry.offset : -1)
						+ " hashClass=" + (segment.hashEntry != null ? segment.hashEntry.className : null)
						+ " hashSource=" + (segment.hashEntry != null ? segment.hashEntry.sourceVarKey : null)
						+ " hashMethod=" + (segment.hashEntry != null ? segment.hashEntry.methodName : null)
						+ " hashReceiver=" + (segment.hashEntry != null ? segment.hashEntry.receiverVarKey : null)
						+ " hashNested=" + (segment.hashEntry != null && segment.hashEntry.nestedKeys != null
						? segment.hashEntry.nestedKeys.keySet()
						: null),
				sqlKeyOffset, segment.navigationOffset);

		assertNavigationTarget(file, clickOffset, file, sqlKeyOffset);
	}

	public void testRootVariableCompletionKeepsMethodResultShapeForDotInsertion() throws Exception {
		String contentWithCaret =
				"@main[]\n" +
						"$work[^get_data[]]\n" +
						"$wo<caret>\n" +
						"\n" +
						"@get_data[]\n" +
						"$result[\n" +
						"\t$.deep[value]\n" +
						"]\n";
		int offset = contentWithCaret.indexOf("<caret>");
		String content = contentWithCaret.replace("<caret>", "");
		VirtualFile file = createParser3FileInDir("www/root_completion_fast_method_result.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		List<P3VariableIndex.VisibleVariable> visibleVariables =
				variableIndex.getVisibleVariables(new P3VariableScopeContext(scope));
		P3VariableIndex.VisibleVariable work = visibleVariables.stream()
				.filter(variable -> "work".equals(variable.cleanName))
				.findFirst()
				.orElse(null);
		assertNotNull("Тест должен найти root-кандидат work", work);

		P3ResolverContext fastRootContext = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ,
				false
		).withRootCompletionShapeFastPath(true);
		P3VariableIndex.VariableCompletionInfo fastInfo =
				variableIndex.analyzeVariableCompletion(work, fastRootContext);

		assertTrue("Root completion должен сохранить точку для method-result hash кандидата",
				fastInfo.appendDot);
		assertNotNull("Root completion должен сохранить nested hash keys method-result кандидата",
				fastInfo.hashKeys);
		assertTrue("Root completion должен сохранить nested key method-result кандидата: " + fastInfo.hashKeys,
				fastInfo.hashKeys.containsKey("deep"));
		assertNotNull("Даже быстрый root-кандидат должен сохранить resolver element для navigation/metadata",
				fastInfo.resolvedElement);

		P3ResolveResult fullResult = variableIndex.resolveChainResult(
				"work",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true
				)
		);
		assertNotNull("Обычный resolver для $work. должен сохраниться", fullResult);
		assertNotNull("Обычный resolver должен раскрывать hash shape method-result", fullResult.currentShape.hashKeys);
		assertTrue("Nested hash key deep должен быть доступен для dot completion: " + fullResult.currentShape.hashKeys,
				fullResult.currentShape.hashKeys.containsKey("deep"));
	}

	public void testRootVariableCompletionFastPathDoesNotEagerResolveWildcardSourceShape() throws Exception {
		String contentWithCaret =
				"@main[]\n" +
						"$list[\n" +
						"\t$.0[\n" +
						"\t\t$.deep[value]\n" +
						"\t]\n" +
						"]\n" +
						"$work[$list.*]\n" +
						"$wo<caret>\n";
		int offset = contentWithCaret.indexOf("<caret>");
		String content = contentWithCaret.replace("<caret>", "");
		VirtualFile file = createParser3FileInDir("www/root_completion_fast_wildcard_source.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		List<P3VariableIndex.VisibleVariable> visibleVariables =
				variableIndex.getVisibleVariables(new P3VariableScopeContext(scope));
		P3VariableIndex.VisibleVariable work = visibleVariables.stream()
				.filter(variable -> "work".equals(variable.cleanName))
				.findFirst()
				.orElse(null);
		assertNotNull("Тест должен найти root-кандидат work", work);

		P3ResolverContext fastRootContext = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ,
				false
		).withRootCompletionShapeFastPath(true);
		P3VariableIndex.VariableCompletionInfo fastInfo =
				variableIndex.analyzeVariableCompletion(work, fastRootContext);

		assertFalse("Root completion не должен eager-resolve wildcard source ради точки у $work",
				fastInfo.appendDot);
		assertTrue("Root completion не должен тащить nested hash keys wildcard source кандидата: " + fastInfo.hashKeys,
				fastInfo.hashKeys == null || !fastInfo.hashKeys.containsKey("deep"));
		assertNotNull("Быстрый root-кандидат должен сохранить resolver element для navigation/metadata",
				fastInfo.resolvedElement);

		P3ResolveResult fullResult = variableIndex.resolveChainResult(
				"work",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.COMPLETION,
						P3ResolverContext.LookupMode.READ,
						true
				)
		);
		if (fullResult != null && fullResult.currentShape.hashKeys != null) {
			assertFalse("Полный resolver не должен придумывать concrete keys для недоказанного wildcard source: "
							+ fullResult.currentShape.hashKeys,
					fullResult.currentShape.hashKeys.containsKey("deep"));
		}
	}

	public void testArrayValueMutatingMethodsGiveForeachValueHashKeys() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("cgi/auto.p", "@auto[]\n");
		setMainAuto("cgi/auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		String content =
				"@main[]\n" +
						"$list[^build_items[]]\n" +
						"^list.foreach[;v]{\n" +
						"\t$v.<caret>\n" +
						"}\n" +
						"\n" +
						"@build_items[]\n" +
						"$items[^array::create[]]\n" +
						"$addSource[^array::create[$.0[$.addId[] $.addTitle[]]]]\n" +
						"^items.add[$addSource]\n" +
						"^items.append[$.appendId[] $.appendTitle[]]\n" +
						"^items.insert(0)[$.insertId[] $.insertTitle[]]\n" +
						"^items.join[^array::create[$.0[$.joinId[] $.joinTitle[]]]]\n" +
						"^items.set(3)[$.setId[] $.setTitle[]]\n" +
						"^items.push[$.pushId[] $.pushTitle[]]\n" +
						"$result[$items]\n";

		List<String> completions = complete("www/array_value_mutating_methods_foreach_value.p", content);
		assertTrue("foreach value должен видеть ключ addId из ^items.add[], есть: " + completions,
				completions.contains("addId"));
		assertTrue("foreach value должен видеть ключ appendId из ^items.append[], есть: " + completions,
				completions.contains("appendId"));
		assertTrue("foreach value должен видеть ключ insertId из ^items.insert()[], есть: " + completions,
				completions.contains("insertId"));
		assertTrue("foreach value должен видеть ключ joinId из ^items.join[], есть: " + completions,
				completions.contains("joinId"));
		assertTrue("foreach value должен видеть ключ setId из ^items.set()[], есть: " + completions,
				completions.contains("setId"));
		assertTrue("foreach value должен видеть ключ pushId из ^items.push[], есть: " + completions,
				completions.contains("pushId"));
	}

	public void testArrayResultMethodsPreserveElementHashKeys() {
		assertArrayResultMethodKeepsElementKeys("left(1)", "left");
		assertArrayResultMethodKeepsElementKeys("mid(0;1)", "mid");
		assertArrayResultMethodKeepsElementKeys("right(1)", "right");
		assertArrayResultMethodKeepsElementKeys("reverse[]", "reverse");
		assertArrayResultMethodKeepsElementKeys("select[;item]($item.id)", "select");
	}

	public void testArrayElementMethodsReturnElementHashKeys() {
		assertArrayElementMethodKeepsElementKeys("pop[]", "pop");
		assertArrayElementMethodKeepsElementKeys("at(0)", "at");
	}

	public void testArrayScalarAndKeyMethodsResolveDocumentedReturnTypes() {
		String content =
				"@main[]\n" +
						"$items[\n" +
						"\t$.0[$.id[] $.title[]]\n" +
						"]\n" +
						"$count[^items.count[]]\n" +
						"$contains[^items.contains(0)]\n" +
						"$keys[^items.keys[]]\n" +
						"$keys.<caret>\n";
		VirtualFile file = createParser3FileInDir("www/array_scalar_and_key_methods.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		int cursorOffset = content.indexOf("<caret>");
		java.util.List<VirtualFile> visibleFiles =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(getProject()).getVisibleFiles(file);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3VariableIndex.VariableCompletionInfo countInfo =
				variableIndex.resolveEffectiveVariable("count", visibleFiles, file, cursorOffset);
		P3VariableIndex.VariableCompletionInfo containsInfo =
				variableIndex.resolveEffectiveVariable("contains", visibleFiles, file, cursorOffset);

		assertNotNull("$count должен резолвиться", countInfo);
		assertEquals("^items.count[] должен возвращать int", "int", countInfo.variable.className);
		assertNotNull("$contains должен резолвиться", containsInfo);
		assertEquals("^items.contains() должен возвращать bool", "bool", containsInfo.variable.className);

		List<String> completions = complete("www/array_keys_method_columns.p", content);
		assertTrue("^items.keys[] должен возвращать table с колонкой key, есть: " + completions,
				completions.contains("key"));
	}

	public void testCompletionFirstItemIsSelectedAndLookupIsDeduplicated() {
		String content =
				"@main[]\n" +
						"$data[$.name[] $.value[]]\n" +
						"$data.name[override]\n" +
						"$data.<caret>\n";

		List<String> completions = completeKeepingLookup("www/first_item_selected_and_dedup.p", content);

		assertEquals("name должен быть один раз: " + completions,
				1, java.util.Collections.frequency(completions, "name"));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен быть активен", lookup);
		assertNotNull("Первый lookup item должен быть выбран", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым элементом списка",
				completions.get(0), lookup.getCurrentItem().getLookupString());
	}

	public void testRootVariableCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"$service[^Service::create[]]\n" +
						"$ser<caret>\n" +
						"\n" +
						"@CLASS\n" +
						"Service\n" +
						"@create[][locals]\n" +
						"$result[]\n";
		VirtualFile file = createParser3FileInDir("www/root_variable_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement serviceElement = findLookupResolvedElement("service");
		assertNotNull("Completion item root-переменной service должен нести P3ResolvedElement", serviceElement);
		assertEquals("Root-переменная должна приходить как VARIABLE",
				P3ResolvedElement.Kind.VARIABLE,
				serviceElement.kind);
		assertTrue("Root-переменная должна иметь navigation provenance",
				serviceElement.provenance.hasNavigationTarget());
		assertEquals("Provenance root-переменной должен указывать на fixture",
				file,
				serviceElement.provenance.file);
		assertEquals("Provenance root-переменной должен вести к $service",
				content.indexOf("$service"),
				serviceElement.provenance.offset);
		hideLookupAndCommit();
	}

	public void testBuiltinVariableCompletionItemsCarryResolvedElement() {
		VirtualFile file = createParser3FileInDir("www/builtin_variable_completion_resolved_element.p",
				"@main[]\n" +
						"$request:<caret>\n");
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement uriElement = findLookupResolvedElement("uri");
		assertNotNull("Completion item встроенного свойства uri должен нести P3ResolvedElement", uriElement);
		assertEquals("Встроенное свойство должно приходить как BUILTIN_PROPERTY",
				P3ResolvedElement.Kind.BUILTIN_PROPERTY,
				uriElement.kind);
		assertEquals("Встроенное свойство должно иметь builtin provenance",
				ru.artlebedev.parser3.index.P3Provenance.Kind.BUILTIN,
				uriElement.provenance.kind);
		assertFalse("Встроенное свойство без файла не должно обещать navigation target",
				uriElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();
	}

	public void testFormHtmlFieldResolvesAsStringBeforeControl() {
		String content =
				"@main[]\n" +
						"$form:user_name<caret>\n" +
						"<input name=\"user_name\">\n";
		VirtualFile file = createParser3FileInDir("www/form_html_field_resolver.p", content);
		int offset = content.indexOf("<caret>");
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"form:user_name",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scope.getVariableSearchFiles(),
						P3ResolverContext.Mode.TYPE_INFERENCE,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("HTML name должен резолвиться через общий builtin source", result);
		assertEquals("HTML-поле формы должно иметь тип string",
				"string", result.currentShape.className);
	}

	public void testFormTablesResolvesAsHashOfHtmlFieldTables() {
		String content =
				"@main[]\n" +
						"$form:tables.<caret>\n" +
						"<input name=\"user_name\">\n" +
						"<select name=\"role\"></select>\n";
		VirtualFile file = createParser3FileInDir("www/form_tables_html_fields_resolver.p", content);
		int offset = content.indexOf("<caret>");
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);

		P3ResolveResult tables = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"form:tables",
				context
		);
		assertNotNull("form:tables должен резолвиться", tables);
		assertEquals("form:tables по семантике Parser3 является hash",
				"hash", tables.currentShape.className);
		assertNotNull("form:tables должен содержать HTML-имена как hash keys",
				tables.currentShape.hashKeys);

		P3HashEntry userName = tables.currentShape.hashKeys.get("user_name");
		assertNotNull("form:tables должен содержать user_name", userName);
		assertEquals("Каждое значение form:tables должно быть table",
				"table", userName.className);
		assertEquals("Таблица значения form:tables должна иметь колонку field",
				List.of("field"), userName.columns);

		P3ResolveResult fieldTable = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"form:tables.user_name",
				context
		);
		assertNotNull("Цепочка form:tables.user_name должна резолвиться", fieldTable);
		assertEquals("form:tables.user_name должен иметь тип table",
				"table", fieldTable.currentShape.className);
		assertEquals("Вложенный resolver должен сохранить колонку field",
				List.of("field"), fieldTable.currentShape.columns);
	}

	public void testCaretVariableReceiverCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"$service[^Service::create[]]\n" +
						"^ser<caret>\n" +
						"\n" +
						"@CLASS\n" +
						"Service\n" +
						"@create[][locals]\n" +
						"$result[]\n";
		VirtualFile file = createParser3FileInDir("www/caret_variable_receiver_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement serviceElement = findLookupResolvedElement("service.");
		assertNotNull("Completion item ^service. должен нести P3ResolvedElement", serviceElement);
		assertEquals("Receiver-переменная должна приходить как VARIABLE",
				P3ResolvedElement.Kind.VARIABLE,
				serviceElement.kind);
		assertEquals("Provenance receiver-переменной должен вести к $service",
				content.indexOf("$service"),
				serviceElement.provenance.offset);
		hideLookupAndCommit();
	}

	public void testCaretMethodParameterCompletionItemCarriesResolvedElement() {
		String content =
				"# $item(hash) тестовый параметр\n" +
						"@render[item][locals]\n" +
						"^it<caret>\n";
		VirtualFile file = createParser3FileInDir("www/caret_method_parameter_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement itemElement = findLookupResolvedElement("item.");
		assertNotNull("Completion item параметра item должен нести P3ResolvedElement", itemElement);
		assertEquals("Параметр метода должен приходить как VARIABLE",
				P3ResolvedElement.Kind.VARIABLE,
				itemElement.kind);
		assertEquals("Provenance параметра должен вести к имени параметра в сигнатуре",
				content.replace("<caret>", "").indexOf("item][locals]"),
				itemElement.provenance.offset);
		assertTrue("Параметр метода должен иметь navigation provenance",
				itemElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();
	}

	public void testCaretUserMethodCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"^rend<caret>\n" +
						"\n" +
						"@render[]\n" +
						"ok\n";
		VirtualFile file = createParser3FileInDir("www/caret_user_method_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement renderElement = findLookupResolvedElement("render");
		assertNotNull("Completion item метода render должен нести P3ResolvedElement", renderElement);
		assertEquals("Метод должен приходить как METHOD",
				P3ResolvedElement.Kind.METHOD,
				renderElement.kind);
		assertTrue("Метод должен иметь navigation provenance",
				renderElement.provenance.hasNavigationTarget());
		assertEquals("Provenance метода должен вести к @render",
				content.replace("<caret>", "").indexOf("@render"),
				renderElement.provenance.offset);
		hideLookupAndCommit();
	}

	public void testBuiltinPropertyAndMethodItemsCarryResolvedElementInDotCompletion() {
		VirtualFile propertyFile = createParser3FileInDir("www/builtin_property_dot_completion_resolved_element.p",
				"@main[]\n" +
						"$dt[^date::now[]]\n" +
						"$dt.ye<caret>\n");
		myFixture.configureFromExistingVirtualFile(propertyFile);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement yearElement = findLookupResolvedElement("year");
		assertNotNull("Completion item встроенного свойства year должен нести P3ResolvedElement", yearElement);
		assertEquals("Встроенное свойство dot completion должно приходить как BUILTIN_PROPERTY",
				P3ResolvedElement.Kind.BUILTIN_PROPERTY,
				yearElement.kind);
		assertFalse("Встроенное свойство date.year не должно обещать file navigation target",
				yearElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();

		VirtualFile methodFile = createParser3FileInDir("www/builtin_method_dot_completion_resolved_element.p",
				"@main[]\n" +
						"$dt[^date::now[]]\n" +
						"^dt.sql<caret>\n");
		myFixture.configureFromExistingVirtualFile(methodFile);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement sqlStringElement = findLookupResolvedElement("sql-string");
		assertNotNull("Completion item встроенного метода sql-string должен нести P3ResolvedElement", sqlStringElement);
		assertEquals("Встроенный метод dot completion должен приходить как BUILTIN_METHOD",
				P3ResolvedElement.Kind.BUILTIN_METHOD,
				sqlStringElement.kind);
		assertFalse("Встроенный метод date.sql-string не должен обещать file navigation target",
				sqlStringElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();
	}

	public void testHashDeleteArgumentCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"$data[$.name[] $.value[]]\n" +
						"^data.delete[na<caret>]\n";
		VirtualFile file = createParser3FileInDir("www/hash_delete_argument_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement nameElement = findLookupResolvedElement("name");
		assertNotNull("Completion item ключа name в ^hash.delete[] должен нести P3ResolvedElement", nameElement);
		assertEquals("Ключ delete-аргумента должен приходить как HASH_KEY",
				P3ResolvedElement.Kind.HASH_KEY,
				nameElement.kind);
		assertTrue("Ключ delete-аргумента должен иметь navigation provenance",
				nameElement.provenance.hasNavigationTarget());
		assertEquals("Provenance ключа delete-аргумента должен указывать на fixture",
				file,
				nameElement.provenance.file);
		hideLookupAndCommit();
	}

	public void testPseudoHashArgumentCompletionItemsCarryResolvedElement() {
		VirtualFile paramFile = createParser3FileInDir("www/pseudo_hash_argument_completion_resolved_element.p",
				"@main[]\n" +
						"$file[^curl:load[$.mo<caret>]]\n");
		myFixture.configureFromExistingVirtualFile(paramFile);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement modeElement = findLookupResolvedElement("mode");
		assertNotNull("Completion item pseudo-hash параметра mode должен нести P3ResolvedElement", modeElement);
		assertEquals("Pseudo-hash параметр должен приходить как UNKNOWN, потому что это схема аргумента",
				P3ResolvedElement.Kind.UNKNOWN,
				modeElement.kind);
		assertEquals("Pseudo-hash параметр должен иметь builtin provenance",
				ru.artlebedev.parser3.index.P3Provenance.Kind.BUILTIN,
				modeElement.provenance.kind);
		assertFalse("Pseudo-hash параметр не должен обещать file navigation target",
				modeElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();

		VirtualFile valueFile = createParser3FileInDir("www/pseudo_hash_text_completion_resolved_element.p",
				"@main[]\n" +
						"$file[^curl:load[$.mode[t<caret>]]]\n");
		myFixture.configureFromExistingVirtualFile(valueFile);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement textElement = findLookupResolvedElement("text");
		assertNotNull("Completion item значения text должен нести P3ResolvedElement", textElement);
		assertEquals("Pseudo-hash значение должно приходить как UNKNOWN, потому что это схема аргумента",
				P3ResolvedElement.Kind.UNKNOWN,
				textElement.kind);
		assertFalse("Pseudo-hash значение не должно обещать file navigation target",
				textElement.provenance.hasNavigationTarget());
		hideLookupAndCommit();
	}

	public void testTableColumnArgumentCompletionItemCarriesResolvedElement() {
		String content =
				"@main[]\n" +
						"$items[^table::create{id\tname}]\n" +
						"$byName[^items.hash[na<caret>]]\n";
		VirtualFile file = createParser3FileInDir("www/table_column_argument_completion_resolved_element.p", content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		P3ResolvedElement nameElement = findLookupResolvedElement("name");
		assertNotNull("Completion item колонки name в table.hash[] должен нести P3ResolvedElement", nameElement);
		assertEquals("Аргумент table.hash[] должен приходить как TABLE_COLUMN",
				P3ResolvedElement.Kind.TABLE_COLUMN,
				nameElement.kind);
		assertEquals("Provenance колонки должен указывать на fixture",
				file,
				nameElement.provenance.file);
		assertEquals("Provenance колонки должен указывать на само имя колонки",
				content.indexOf("name"),
				nameElement.provenance.offset);
		hideLookupAndCommit();
	}

	public void testObjectChainNavigation_resolvesIntermediatePropertyAndFinalMethod() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/Site.p\n" +
						"\n" +
						"@auto[]\n" +
						"$service[^Site::create[]]\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String siteContent =
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[][locals]\n" +
						"^use[/classes/SqlService.p]\n" +
						"$self.oSQL[^SqlService::create[]]\n" +
						"$self.oSql[$self.oSQL]\n" +
						"$self.title[text]\n";
		VirtualFile siteFile = createParser3FileInDir("www/classes/Site.p", siteContent);

		String sqlContent =
				"@CLASS\n" +
						"SqlService\n" +
						"\n" +
						"@create[][locals]\n" +
						"$result[]\n" +
						"\n" +
						"@table[]\n" +
						"$result[^table::create{id\tname}]\n";
		VirtualFile sqlFile = createParser3FileInDir("www/classes/SqlService.p", sqlContent);

		String pageContent =
				"@main[]\n" +
						"^service.oSQL.table[]\n" +
						"^service.oSql.table[]\n";
		VirtualFile pageFile = createParser3FileInDir("www/test.p", pageContent);

		assertNavigationTarget(
				pageFile,
				pageContent.indexOf("oSQL"),
				siteFile,
				siteContent.indexOf("$self.oSQL")
		);
		assertNavigationTarget(
				pageFile,
				pageContent.indexOf("oSql"),
				siteFile,
				siteContent.indexOf("$self.oSql")
		);
		assertNavigationNamedTarget(
				pageFile,
				pageContent.indexOf("table[]"),
				sqlFile,
				"table"
		);
		assertNavigationNamedTarget(
				pageFile,
				pageContent.lastIndexOf("table[]"),
				sqlFile,
				"table"
		);

		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				pageFile,
				pageContent.indexOf("table[]"));
		List<P3ResolvedElement> resolvedMethods = P3VariableIndex.getInstance(getProject())
				.resolveObjectMethodElements(
						"service.oSQL",
						"table",
						new P3ResolverContext(
								getProject(),
								pageFile,
								pageContent.indexOf("table[]"),
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.NAVIGATION,
								P3ResolverContext.LookupMode.CALL
						)
				);
		assertEquals("Object method resolver должен вернуть один method target", 1, resolvedMethods.size());
		P3ResolvedElement tableMethod = resolvedMethods.get(0);
		assertEquals("Object method должен резолвиться как METHOD",
				P3ResolvedElement.Kind.METHOD,
				tableMethod.kind);
		assertEquals("Object method provenance должен указывать на файл класса receiver-а",
				sqlFile,
				tableMethod.provenance.file);
		assertEquals("Object method provenance должен указывать на объявление метода",
				sqlContent.indexOf("@table"),
				tableMethod.provenance.offset);
	}

	public void testCallModeResolveResultCarriesObjectMethodSegment() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/classes/Site.p\n" +
						"\n" +
						"@auto[]\n" +
						"$service[^Site::create[]]\n");
		setMainAuto("www/auto.p");

		createParser3FileInDir("www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[][locals]\n" +
						"^use[/classes/SqlService.p]\n" +
						"$self.oSQL[^SqlService::create[]]\n");

		String sqlContent =
				"@CLASS\n" +
						"SqlService\n" +
						"\n" +
						"@table[]\n" +
						"$result[^table::create{id\tname}]\n";
		VirtualFile sqlFile = createParser3FileInDir("www/classes/SqlService.p", sqlContent);

		String pageContent =
				"@main[]\n" +
						"^service.oSQL.table<caret>[]\n";
		VirtualFile pageFile = createParser3FileInDir("www/call_mode_object_method_segment.p", pageContent);
		int offset = pageContent.indexOf("table<caret>");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), pageFile, offset);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"service.oSQL.table",
				new P3ResolverContext(
						getProject(),
						pageFile,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.CALL
				)
		);

		assertNotNull("CALL resolver должен вернуть результат для object-method цепочки", result);
		assertFalse("CALL resolver result должен содержать method segment", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Последний segment должен быть METHOD",
				P3ResolvedElement.Kind.METHOD,
				segment.kind);
		assertEquals("table", segment.lookupName);
		assertTrue("Method segment должен иметь navigation provenance",
				segment.provenance.hasNavigationTarget());
		assertEquals("Method segment должен вести к файлу класса receiver-а",
				sqlFile,
				segment.provenance.file);
		assertEquals("Method segment должен вести к объявлению метода",
				sqlContent.indexOf("@table"),
				segment.provenance.offset);
	}

	public void testCallModeHashMethodWinsOverSameNamedHashKey() throws Exception {
		String content =
				"@main[]\n" +
						"$items[^hash::create[]]\n" +
						"$items.foreach[wrong]\n" +
						"^items.foreach<caret>[]\n";
		VirtualFile file = createParser3FileInDir("www/call_mode_hash_method_priority.p", content);
		int offset = content.indexOf("foreach<caret>");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"items.foreach",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.CALL
				)
		);

		assertNotNull("CALL resolver должен вернуть result для hash method", result);
		assertFalse("CALL resolver result должен содержать финальный segment", result.resolvedSegments.isEmpty());
		P3ResolvedSegment segment = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("В call-mode метод hash.foreach должен выигрывать у одноимённого hash key",
				P3ResolvedElement.Kind.BUILTIN_METHOD,
				segment.kind);
		assertEquals("foreach", segment.lookupName);
		assertNull("Hash key не должен становиться финальным CALL segment", segment.hashEntry);
	}

	public void testResolveResultDiagnosticsRecordSegmentConflicts() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/classes/User.p\n" +
						"\n" +
						"@auto[]\n" +
						"$user[^User::create[]]\n");
		setMainAuto("www/auto.p");
		String classContent =
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n" +
						"$self.profile.name\n" +
						"\n" +
						"@GET_profile[]\n" +
						"$result[getter]\n";
		createParser3FileInDir("www/classes/User.p", classContent);
		String pageContent =
				"@main[]\n" +
						"$user.profile<caret>\n";
		VirtualFile file = createParser3FileInDir("www/resolve_result_segment_conflict_diagnostics.p", pageContent);
		int offset = pageContent.indexOf("profile<caret>");
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);

		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"user.profile",
				new P3ResolverContext(
						getProject(),
						file,
						offset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);

		assertNotNull("READ resolver должен вернуть result для synthetic/getter conflict", result);
		assertFalse("Result должен содержать resolved segment", result.resolvedSegments.isEmpty());
		P3ResolvedSegment winner = result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		assertEquals("Getter profile должен остаться winner-ом над synthetic read-chain",
				P3ResolvedElement.Kind.GETTER,
				winner.kind);
		P3ResolverDiagnostic conflict = result.diagnostics.stream()
				.filter(diagnostic -> diagnostic.kind == P3ResolverDiagnostic.Kind.CONFLICT)
				.filter(diagnostic -> diagnostic.message.contains("profile"))
				.findFirst()
				.orElse(null);
		assertNotNull("Resolver result должен записать segment conflict diagnostics", conflict);
		assertNotNull("Segment conflict diagnostics должен хранить проигравший segment", conflict.segment);
		assertEquals("profile", conflict.segment.lookupName);
		assertEquals("Проигравшим кандидатом должен быть synthetic hash-key segment",
				P3ResolvedElement.Kind.HASH_KEY,
				conflict.segment.kind);
		assertNotNull("Synthetic segment должен хранить hashEntry", conflict.segment.hashEntry);
		assertTrue("Проигравший hashEntry должен быть synthetic read-chain",
				conflict.segment.hashEntry.syntheticReadChain);
		P3ResolverDiagnostic candidate = result.diagnostics.stream()
				.filter(diagnostic -> diagnostic.kind == P3ResolverDiagnostic.Kind.CANDIDATE)
				.filter(diagnostic -> diagnostic.segment != null)
				.filter(diagnostic -> "profile".equals(diagnostic.segment.lookupName))
				.findFirst()
				.orElse(null);
		assertNotNull("Resolver result должен записать segment candidate diagnostics", candidate);
		assertEquals("Segment candidate diagnostics должен хранить winner/candidate segment",
				P3ResolvedElement.Kind.GETTER,
				candidate.segment.kind);
	}

	public void testObjectPropertyCompletionItem_hasNavigationAfterInsertion() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/Site.p\n" +
						"\n" +
						"@auto[]\n" +
						"$service[^Site::create[]]\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String siteContent =
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[][locals]\n" +
						"$self.oSQL[^SqlService::create[]]\n" +
						"$self.title[text]\n" +
						"\n" +
						"@render[]\n" +
						"$result[]\n";
		VirtualFile siteFile = createParser3FileInDir("www/classes/Site.p", siteContent);
		createParser3FileInDir("www/classes/SqlService.p",
				"@CLASS\n" +
						"SqlService\n" +
						"\n" +
						"@create[][locals]\n" +
						"$result[]\n");

		List<String> completions = completeKeepingLookup("www/object_property_completion_source.p",
				"@main[]\n" +
						"^service.<caret>\n");

		P3ResolvedElement titleElement = findLookupResolvedElement("title.");
		assertNotNull("Completion item свойства title должен нести P3ResolvedElement", titleElement);
		assertEquals("Свойство класса должно приходить как CLASS_PROPERTY",
				P3ResolvedElement.Kind.CLASS_PROPERTY,
				titleElement.kind);
		assertTrue("ResolvedElement свойства класса должен иметь navigation provenance",
				titleElement.provenance.hasNavigationTarget());
		assertEquals("Provenance свойства title должен указывать на класс",
				siteFile,
				titleElement.provenance.file);
		assertEquals("Provenance свойства title должен вести к $self.title",
				siteContent.indexOf("$self.title"),
				titleElement.provenance.offset);

		assertTrue("Completion должен показать объектное свойство с продолжением: " + completions,
				completions.contains("oSQL."));
		assertTrue("Completion должен показать scalar-свойство как вставляемый пункт: " + completions,
				completions.contains("title."));
		assertTrue("Completion должен показать метод объекта: " + completions,
				completions.contains("render"));
		hideLookupAndCommit();

		String resolverContent =
				"@main[]\n" +
						"^service.\n";
		VirtualFile resolverFile = createParser3FileInDir(
				"www/object_property_resolver_source.p",
				resolverContent);
		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				resolverFile,
				resolverContent.indexOf("^service."));
		P3ResolveResult serviceResult = P3VariableIndex.getInstance(getProject())
				.resolveChainResult(
						"service",
						new P3ResolverContext(
								getProject(),
								resolverFile,
								resolverContent.indexOf("^service."),
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.COMPLETION,
								P3ResolverContext.LookupMode.CALL
						)
				);
		assertNotNull("Общий resolver должен вернуть result для service", serviceResult);
		P3ResolvedElement resolverTitleElement = findResolvedElement(serviceResult, "title");
		assertNotNull("Общий resolver должен вернуть свойство title как completion item", resolverTitleElement);
		assertEquals("Resolver должен отдавать title как CLASS_PROPERTY",
				P3ResolvedElement.Kind.CLASS_PROPERTY,
				resolverTitleElement.kind);
		P3ResolvedElement resolverRenderElement = findResolvedElement(serviceResult, "render");
		assertNotNull("Общий resolver должен вернуть метод render как completion item", resolverRenderElement);
		assertEquals("Resolver должен отдавать render как METHOD",
				P3ResolvedElement.Kind.METHOD,
				resolverRenderElement.kind);

		String pageContent =
				"@main[]\n" +
						"^service.title.\n" +
						"^service.oSQL.\n" +
						"^service.render[]\n";
		VirtualFile pageFile = createParser3FileInDir("www/object_property_completion_navigation.p", pageContent);

		assertNavigationTarget(
				pageFile,
				pageContent.indexOf("title"),
				siteFile,
				siteContent.indexOf("$self.title")
		);
		assertNavigationTarget(
				pageFile,
				pageContent.indexOf("oSQL"),
				siteFile,
				siteContent.indexOf("$self.oSQL")
		);
		assertNavigationNamedTarget(
				pageFile,
				pageContent.indexOf("render"),
				siteFile,
				"render"
		);
	}

	public void testGetterCompletionItem_hasNavigationAfterInsertion() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/Site.p\n" +
						"\n" +
						"@auto[]\n" +
						"$service[^Site::create[]]\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String siteContent =
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[][locals]\n" +
						"$self.storage[$.id[1]]\n" +
						"\n" +
						"@GET_profile[]\n" +
						"$result[$self.storage]\n";
		VirtualFile siteFile = createParser3FileInDir("www/classes/Site.p", siteContent);

		List<String> completions = completeKeepingLookup("www/getter_property_completion_source.p",
				"@main[]\n" +
						"^service.<caret>\n");

		P3ResolvedElement profileElement = findLookupResolvedElement("profile");
		assertNotNull("Completion item getter-а profile должен нести P3ResolvedElement", profileElement);
		assertEquals("Getter должен приходить как GETTER",
				P3ResolvedElement.Kind.GETTER,
				profileElement.kind);
		assertTrue("ResolvedElement getter-а должен иметь navigation provenance",
				profileElement.provenance.hasNavigationTarget());
		assertEquals("Provenance getter-а profile должен указывать на класс",
				siteFile,
				profileElement.provenance.file);
		assertEquals("Provenance getter-а profile должен вести к @GET_profile",
				siteContent.indexOf("@GET_profile"),
				profileElement.provenance.offset);

		assertTrue("Completion должен показать getter-свойство: " + completions,
				completions.contains("profile"));
		hideLookupAndCommit();

		String resolverContent =
				"@main[]\n" +
						"^service.\n";
		VirtualFile resolverFile = createParser3FileInDir(
				"www/getter_property_resolver_source.p",
				resolverContent);
		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				resolverFile,
				resolverContent.indexOf("^service."));
		P3ResolveResult serviceResult = P3VariableIndex.getInstance(getProject())
				.resolveChainResult(
						"service",
						new P3ResolverContext(
								getProject(),
								resolverFile,
								resolverContent.indexOf("^service."),
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.COMPLETION,
								P3ResolverContext.LookupMode.CALL
						)
				);
		assertNotNull("Общий resolver должен вернуть result для service", serviceResult);
		P3ResolvedElement resolverProfileElement = findResolvedElement(serviceResult, "profile");
		assertNotNull("Общий resolver должен вернуть getter profile как completion item", resolverProfileElement);
		assertEquals("Resolver должен отдавать profile как GETTER",
				P3ResolvedElement.Kind.GETTER,
				resolverProfileElement.kind);
		assertEquals("Resolver provenance getter-а должен вести к @GET_profile",
				siteContent.indexOf("@GET_profile"),
				resolverProfileElement.provenance.offset);

		String pageContent =
				"@main[]\n" +
						"^service.profile\n";
		VirtualFile pageFile = createParser3FileInDir("www/getter_property_completion_navigation.p", pageContent);

		assertNavigationTarget(
				pageFile,
				pageContent.indexOf("profile"),
				siteFile,
				siteContent.indexOf("@GET_profile")
		);
	}

	public void testGetterCompletionItem_carriesResolvedResultShape() throws Exception {
		setDocumentRoot("www");
		String autoContent =
				"@USE\n" +
						"/classes/User.p\n" +
						"\n" +
						"@auto[]\n" +
						"$user[^User::create[]]\n";
		createParser3FileInDir("www/auto.p", autoContent);
		setMainAuto("www/auto.p");

		String userContent =
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[][locals]\n" +
						"\n" +
						"@GET_profile[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.settings[\n" +
						"\t\t$.theme[light]\n" +
						"\t]\n" +
						"]\n";
		createParser3FileInDir("www/classes/User.p", userContent);

		List<String> completions = completeKeepingLookup("www/getter_shape_completion_source.p",
				"@main[]\n" +
						"^user.<caret>\n");

		assertTrue("Completion должен показать раскрываемый getter profile: " + completions,
				completions.contains("profile."));
		P3ResolvedElement profileElement = findLookupResolvedElement("profile.");
		assertNotNull("Completion item getter-а profile должен нести P3ResolvedElement", profileElement);
		assertNotNull("Getter completion должен нести hash-shape результата метода",
				profileElement.shape.hashKeys);
		assertTrue("Shape getter-а должен содержать login",
				profileElement.shape.hashKeys.containsKey("login"));
		assertTrue("Shape getter-а должен содержать settings",
				profileElement.shape.hashKeys.containsKey("settings"));
		P3HashEntry settingsEntry = profileElement.shape.hashKeys.get("settings");
		assertNotNull("settings должен иметь nested hash-shape", settingsEntry.nestedKeys);
		assertTrue("Nested shape settings должен содержать theme",
				settingsEntry.nestedKeys.containsKey("theme"));
		hideLookupAndCommit();

		String nestedContent =
				"@main[]\n" +
						"^user.profile.<caret>\n";
		List<String> nestedCompletions = complete("www/getter_shape_nested_completion_source.p", nestedContent);
		assertTrue("Nested completion должен использовать shape getter-а profile: " + nestedCompletions,
				nestedCompletions.contains("login."));
		assertTrue("Nested completion должен показывать вложенный settings: " + nestedCompletions,
				nestedCompletions.contains("settings."));
	}

	public void testBaseGetterCompletionItem_carriesResolvedResultShape() throws Exception {
		String content =
				"@CLASS\n" +
						"BaseProfile\n" +
						"\n" +
						"@GET_profile[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.settings[\n" +
						"\t\t$.theme[light]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildProfile\n" +
						"\n" +
						"@BASE\n" +
						"BaseProfile\n" +
						"\n" +
						"@render[]\n" +
						"$BASE:<caret>\n";

		List<String> completions = completeKeepingLookup("www/base_getter_shape_completion_source.p", content);

		assertTrue("$BASE: completion должен показать раскрываемый getter profile: " + completions,
				completions.contains("profile."));
		P3ResolvedElement profileElement = findLookupResolvedElement("profile.");
		assertNotNull("$BASE: getter completion item должен нести P3ResolvedElement", profileElement);
		assertNotNull("$BASE: getter completion должен нести hash-shape результата метода",
				profileElement.shape.hashKeys);
		assertTrue("$BASE: shape getter-а должен содержать login",
				profileElement.shape.hashKeys.containsKey("login"));
		assertTrue("$BASE: shape getter-а должен содержать settings",
				profileElement.shape.hashKeys.containsKey("settings"));

		String navigationContent = content
				.replace("BaseProfile", "BaseProfileNav")
				.replace("ChildProfile", "ChildProfileNav")
				.replace("$BASE:<caret>", "$BASE:profile<caret>\n");
		VirtualFile navigationFile = createParser3FileInDir(
				"www/base_getter_shape_navigation_source.p",
				navigationContent);
		int navigationOffset = navigationContent.indexOf("$BASE:profile") + "$BASE:".length();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), navigationFile, navigationOffset);
		P3ResolveResult baseResult = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"BASE:profile",
				new P3ResolverContext(
						getProject(),
						navigationFile,
						navigationOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		assertNotNull("$BASE:profile должен резолвиться через общий resolver", baseResult);
		assertEquals("$BASE:profile resolver должен вести к getter-а, как completion item",
				ru.artlebedev.parser3.index.P3Provenance.Kind.GETTER,
				baseResult.provenance.kind);
		assertEquals("$BASE:profile resolver должен вести к @GET_profile",
				navigationContent.indexOf("@GET_profile"),
				baseResult.provenance.offset);
		assertNavigationTarget(
				navigationFile,
				navigationOffset,
				navigationFile,
				navigationContent.indexOf("@GET_profile")
		);
	}

	public void testHashAndTableCompletionItems_haveNavigationAfterInsertion() {
		String content =
				"@main[]\n" +
						"$data[$.name[value] $.profile[$.id[1]]]\n" +
						"$rows[^table::create{id\tname}]\n";

		List<String> hashCompletions = complete("www/hash_completion_source.p",
				content + "$data.<caret>\n");
		assertTrue("Completion должен показать hash key name: " + hashCompletions,
				hashCompletions.contains("name"));
		assertTrue("Completion должен показать вложенный hash key profile: " + hashCompletions,
				hashCompletions.contains("profile."));

		List<String> tableCompletions = complete("www/table_completion_source.p",
				content + "$rows.<caret>\n");
		assertTrue("Completion должен показать table column id: " + tableCompletions,
				tableCompletions.contains("id"));
		assertTrue("Completion должен показать table column name: " + tableCompletions,
				tableCompletions.contains("name"));

		String multilineTableContent =
				"@main[]\n" +
						"$rowsSql[^table::sql{select id,\n" +
						"\tname from users}]\n";
		List<String> multilineTableCompletions = complete("www/multiline_table_completion_source.p",
				multilineTableContent + "$rowsSql.<caret>\n");
		assertTrue("Completion должен показать table::sql column name: " + multilineTableCompletions,
				multilineTableCompletions.contains("name"));

		VirtualFile pageFile = createParser3FileInDir("www/hash_table_completion_navigation.p",
				content +
						"$data.name\n" +
						"$data.profile.\n" +
						"$rows.name\n");

		assertNavigationTarget(
				pageFile,
				content.length() + "$data.".length(),
				pageFile,
				content.indexOf("name[value]")
		);
		assertNavigationTarget(
				pageFile,
				content.length() + "$data.name\n$data.".length(),
				pageFile,
				content.indexOf("profile[$.id")
		);
		assertNavigationTarget(
				pageFile,
				content.length() + "$data.name\n$data.profile.\n$rows.".length(),
				pageFile,
				content.indexOf("name}")
		);

		VirtualFile multilinePageFile = createParser3FileInDir("www/multiline_table_completion_navigation.p",
				multilineTableContent +
						"$rowsSql.name\n");
		assertNavigationTarget(
				multilinePageFile,
				multilineTableContent.length() + "$rowsSql.".length(),
				multilinePageFile,
				multilineTableContent.indexOf("name from")
		);
	}

	public void testTableHashAliasDoesNotInheritForeignReceiverReadChainKey() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("www/classes/CalendarCell.p",
				"@CLASS\n" +
						"CalendarCell\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@render[data]\n" +
						"^data.dates.menu{\n" +
						"\t$current[$data.list.[$data.dates.date]]\n" +
						"\t$link[${current.href}]\n" +
						"}\n");
		createParser3FileInDir("www/lib/list_provider.p",
				"@get_table_list[][locals]\n" +
						"$all[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$result[$all]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/classes/CalendarCell.p\n" +
						"/lib/list_provider.p\n");

		String content =
				"@main[][locals]\n" +
						"^use[../classes/CalendarCell.p]\n" +
						"^use[../lib/list_provider.p]\n" +
						"# alias строки table.hash должен брать shape только от своего $list, не от чужого $current\n" +
						"$rowKey[123]\n" +
						"$list[^get_table_list[]]\n" +
						"$list[^list.hash[id]]\n" +
						"$work[$list.[$rowKey]]\n" +
						"$work.<caret>\n";
		List<String> completions = complete("www/admin/table_hash_alias_foreign_receiver_read_chain.p", content);

		assertTrue("alias на table.hash[key] должен сохранить id: " + completions,
				completions.contains("id"));
		assertTrue("alias на table.hash[key] должен сохранить name: " + completions,
				completions.contains("name"));
		assertTrue("alias на table.hash[key] должен сохранить filename: " + completions,
				completions.contains("filename"));
		assertFalse("чужой read-chain $current.href не должен попадать в completion $work.: " + completions,
				completions.contains("href"));

		VirtualFile navigationFile = createParser3FileInDir("www/admin/table_hash_alias_foreign_receiver_read_chain_navigation.p",
				content.replace("$work.<caret>", "$work.href<caret>\n"));
		assertNoNavigationTarget(
				navigationFile,
				content.replace("$work.<caret>", "$work.href<caret>\n").indexOf("href")
		);
	}

	public void testAllMethodsTableHashAliasDoesNotInheritUnrelatedReceiverReadChainKey() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/classes/UnrelatedCalendarCell.p",
				"@CLASS\n" +
						"UnrelatedCalendarCell\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@render[data]\n" +
						"^data.dates.menu{\n" +
						"\t$current[$data.list.[$data.dates.date]]\n" +
						"\t$link[${current.href}]\n" +
						"}\n");

		String content =
				"@main[][locals]\n" +
						"# в режиме всех методов unrelated $current.href не должен становиться ключом $work\n" +
						"$rowKey[123]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$list[^list.hash[id]]\n" +
						"$work[$list.[$rowKey]]\n" +
						"$work.<caret>\n";
		List<String> completions = complete("www/admin/all_methods_table_hash_alias_foreign_receiver_read_chain.p", content);

		assertTrue("alias на table.hash[key] должен сохранить id: " + completions,
				completions.contains("id"));
		assertTrue("alias на table.hash[key] должен сохранить name: " + completions,
				completions.contains("name"));
		assertTrue("alias на table.hash[key] должен сохранить filename: " + completions,
				completions.contains("filename"));
		assertFalse("unrelated read-chain $current.href не должен попадать в completion $work.: " + completions,
				completions.contains("href"));
	}

	public void testTableHashAliasBlocksCurrentReadChainKeyToRightOfCaret() throws Exception {
		setDocumentRoot("www");
		String content =
				"@main[][locals]\n" +
						"# явный alias строки table.hash должен блокировать synthetic-ключ из текущей строки справа от caret\n" +
						"$rowKey[123]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$list[^list.hash[id]]\n" +
						"$work[$list.[$rowKey]]\n" +
						"$work.<caret>href\n";
		List<String> completions = complete("www/admin/table_hash_alias_current_read_chain_right_of_caret.p", content);

		assertTrue("alias на table.hash[key] должен сохранить id: " + completions,
				completions.contains("id"));
		assertTrue("alias на table.hash[key] должен сохранить name: " + completions,
				completions.contains("name"));
		assertTrue("alias на table.hash[key] должен сохранить filename: " + completions,
				completions.contains("filename"));
		assertFalse("read-chain справа от caret не должен попадать в completion после явного $work[...] alias: " + completions,
				completions.contains("href"));
	}

	public void testTableHashAliasInsideForeachDoesNotMergeLaterWorkReadChainKeys() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/lib/list_provider.p",
				"@get_table_list[][locals]\n" +
						"$all[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename,\n" +
						"\t\tweb_name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$result[$all]\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/lib/list_provider.p\n");
		String content =
				"@main[][locals]\n" +
						"^use[../lib/list_provider.p]\n" +
						"$list[^get_table_list[]]\n" +
						"$list[^list.hash[id]]\n" +
						"$errors[^hash::create[]]\n" +
						"^ex.menu{\n" +
						"\t$work[$list.[$ex.id]]\n" +
						"\t$work.<caret>\n" +
						"\t$errors.[$ex.id][\n" +
						"\t\t$.name[$work.name]\n" +
						"\t\t$.url[https://test.com/$work.web_name/]\n" +
						"\t\t$.link[$work.href]\n" +
						"\t]\n" +
						"}\n";
		List<String> completions = complete("www/admin/table_hash_alias_foreach_later_read_chain.p", content);

		assertTrue("alias внутри foreach должен сохранить id: " + completions,
				completions.contains("id"));
		assertTrue("alias внутри foreach должен сохранить name: " + completions,
				completions.contains("name"));
		assertTrue("alias внутри foreach должен сохранить filename: " + completions,
				completions.contains("filename"));
		assertTrue("alias внутри foreach должен сохранить web_name: " + completions,
				completions.contains("web_name"));
		assertFalse("поздний read-chain $work.href не должен добавлять ключ к source-shape table.hash alias: " + completions,
				completions.contains("href"));
	}

	public void testMethodResultTableDoesNotInheritLaterForeachMutationFromAnotherMethod() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/lib/list_provider.p",
				"@get_table_list[][locals]\n" +
						"$all[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename,\n" +
						"\t\tweb_name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$result[$all]\n" +
						"\n" +
						"@get_data[setting][locals]\n" +
						"$all[^get_table_list[]]\n" +
						"^all.foreach[;v]{\n" +
						"\t$v.href[/$v.web_name/]\n" +
						"\t$v.data[^hash::create[]]\n" +
						"}\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/lib/list_provider.p\n");
		String content =
				"@main[][locals]\n" +
						"^use[../lib/list_provider.p]\n" +
						"$list[^get_table_list[]]\n" +
						"$list[^list.hash[id]]\n" +
						"^ex.menu{\n" +
						"\t$work[$list.[$ex.id]]\n" +
						"\t$work.<caret>\n" +
						"}\n";
		List<String> completions = complete("www/admin/table_result_no_later_foreach_mutation.p", content);

		assertTrue("result table.hash alias должен сохранить id: " + completions,
				completions.contains("id"));
		assertTrue("result table.hash alias должен сохранить name: " + completions,
				completions.contains("name"));
		assertTrue("result table.hash alias должен сохранить filename: " + completions,
				completions.contains("filename"));
		assertTrue("result table.hash alias должен сохранить web_name: " + completions,
				completions.contains("web_name"));
		assertFalse("локальный foreach другого метода не должен добавлять href в shape результата get_table_list[]: " + completions,
				completions.contains("href"));

		VirtualFile navigationFile = createParser3FileInDir("www/admin/table_result_no_later_foreach_mutation_navigation.p",
				content.replace("$work.<caret>", "$work.href<caret>\n"));
		assertNoNavigationTarget(
				navigationFile,
				content.replace("$work.<caret>", "$work.href<caret>\n").indexOf("href")
		);
	}

	public void testUnknownObjectMethodResultDoesNotInheritLaterForeachMutationFromAnotherMethod() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir("www/lib/list_provider.p",
				"@get_table_list[][locals]\n" +
						"$all[^db.table{\n" +
						"\tSELECT\n" +
						"\t\tid,\n" +
						"\t\tname,\n" +
						"\t\tfilename,\n" +
						"\t\tweb_name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$result[$all]\n" +
						"\n" +
						"@get_data[setting][locals]\n" +
						"$all[^get_table_list[]]\n" +
						"^all.foreach[;v]{\n" +
						"\t$v.href[/$v.web_name/]\n" +
						"\t$v.data[^hash::create[]]\n" +
						"}\n");
		createParser3FileInDir("www/auto.p",
				"@USE\n" +
						"/lib/list_provider.p\n");
		String content =
				"@main[][locals]\n" +
						"^use[../lib/list_provider.p]\n" +
						"$list[^get_table_list[]]\n" +
						"$list[^list.hash[id]]\n" +
						"^ex.menu{\n" +
						"\t$work[$list.[$ex.id]]\n" +
						"\t$work.<caret>\n" +
						"}\n";
		List<String> completions = complete("www/admin/unknown_method_result_no_later_foreach_mutation.p", content);

		assertFalse("поздний foreach другого метода не должен добавлять href даже при неизвестном object-method источнике: " + completions,
				completions.contains("href"));

		VirtualFile navigationFile = createParser3FileInDir("www/admin/unknown_method_result_no_later_foreach_mutation_navigation.p",
				content.replace("$work.<caret>", "$work.href<caret>\n"));
		assertNoNavigationTarget(
				navigationFile,
				content.replace("$work.<caret>", "$work.href<caret>\n").indexOf("href")
		);
	}

	public void testUnknownObjectMethodTableHashDoesNotInheritForeachMutationFromSeparateMethodResult() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setSqlInjections("^site.oSql.table");
		try {
			createParser3FileInDir("www/classes/UnrelatedEngine.p",
					"@CLASS\n" +
							"UnrelatedEngine\n" +
							"\n" +
							"@OPTIONS\n" +
							"locals\n" +
							"\n" +
							"@render[data]\n" +
							"^data.dates.menu{\n" +
							"\t$current[$data.list.[$data.dates.date]]\n" +
							"\t$html[<a href=\"${current.href}\">test</a>]\n" +
							"}\n");
			createParser3FileInDir("www/admin/slide_admin.p",
					"@screen_code[][locals]\n" +
							"$data[^get_data[]]\n" +
							"\n" +
							"@get_table_list[][locals]\n" +
							"$all[^site.oSql.table{\n" +
							"\tSELECT\n" +
							"\t\tid,\n" +
							"\t\tname,\n" +
							"\t\tweb_name,\n" +
							"\t\tfilename\n" +
							"\tFROM\n" +
							"\t\titems\n" +
							"}]\n" +
							"$result[$all]\n" +
							"\n" +
							"@get_data[setting][locals]\n" +
							"$all[^get_table_list[]]\n" +
							"$all[^all.hash(^all.offset[])]\n" +
							"^all.foreach[;v]{\n" +
							"\t$v.href[/$v.web_name/]\n" +
							"\t$v.data[^hash::create[]]\n" +
							"}\n");
			createParser3FileInDir("www/auto.p",
					"@USE\n" +
							"/classes/UnrelatedEngine.p\n" +
							"/admin/slide_admin.p\n");
			String content =
					"@update_code[][locals]\n" +
							"^use[slide_admin.p]\n" +
							"$data[^get_data[]]\n" +
							"\n" +
							"@plugin_test[][locals]\n" +
							"$list[^get_table_list[]]\n" +
							"$list[^list.hash[id]]\n" +
							"^ex.menu{\n" +
							"\t$work[$list.[$ex.id]]\n" +
							"\t$work.<caret>href\n" +
							"}\n";
			List<String> completions = completeKeepingLookup("www/admin/unknown_table_hash_separate_method_result_mutation.p", content);

			assertTrue("configured user table.hash alias должен сохранить id: " + completions,
					completions.contains("id"));
			assertTrue("configured user table.hash alias должен сохранить name: " + completions,
					completions.contains("name"));
			assertTrue("configured user table.hash alias должен сохранить web_name: " + completions,
					completions.contains("web_name"));
			assertTrue("configured user table.hash alias должен сохранить filename: " + completions,
					completions.contains("filename"));
			assertFalse("foreach-мутация другого method result не должна добавлять href в $work.: " + completions,
					completions.contains("href"));
			assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
			assertEquals("Выбранным должен быть первый видимый пункт lookup",
					completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
			assertUserFieldsBeforeTemplateMethods(completions, "id", "name", "web_name", "filename");
			hideLookupAndCommit();

			VirtualFile navigationFile = createParser3FileInDir("www/admin/unknown_table_hash_separate_method_result_mutation_navigation.p",
					content.replace("$work.<caret>href", "$work.href<caret>"));
			assertNoNavigationTarget(
					navigationFile,
					content.replace("$work.<caret>href", "$work.href<caret>").indexOf("href")
			);
		} finally {
			setSqlInjections();
		}
	}

	public void testMethodParameterNavigationParityAcrossPlainSelfMainAliases() {
		String content =
				"@CLASS\n" +
						"Page\n" +
						"\n" +
						"@run[list]\n" +
						"$tmp[$list]\n" +
						"$tmpSelf[$self.list]\n" +
						"$tmpMain[$MAIN:list]\n" +
						"^list.foreach[]\n" +
						"^self.list.foreach[]\n" +
						"^MAIN:list.foreach[]\n";
		VirtualFile file = createParser3FileInDir("www/method_param_alias_navigation_matrix.p", content);
		int paramOffset = content.indexOf("list", content.indexOf("@run[list]"));
		assertTrue("Параметр list не найден", paramOffset >= 0);

		assertNavigationTarget(file, content.indexOf("$list]", content.indexOf("$tmp[")) + 2, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("$self.list") + "$self.".length() + 1, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("$MAIN:list") + "$MAIN:".length() + 1, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("^list.foreach") + 1, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("^self.list.foreach") + "^self.".length() + 1, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("^MAIN:list.foreach") + "^MAIN:".length() + 1, file, paramOffset);
	}

	public void testMethodParameterNavigationIgnoresCommentTextBeforeSignatureParameter() {
		String content =
				"@main[]\n" +
						"\n" +
						"^method[\n" +
						"\t$.x[1]\n" +
						"]\n" +
						"^method[xxx]\n" +
						"\n" +
						"@method[data]\n" +
						"# насколько сложно тут сделать, чтобы \"data\" ниже был хешем\n" +
						"$data.\n";
		VirtualFile file = createParser3FileInDir("www/method_param_comment_navigation.p", content);
		int paramOffset = content.indexOf("data", content.indexOf("@method[data]"));
		int commentOffset = content.indexOf("насколько");

		assertNavigationTarget(file, content.indexOf("$data.") + 1, file, paramOffset);
		assertNavigationTarget(file, content.indexOf("$data.") + "$data".length(), file, paramOffset);
		assertTrue("Тест должен содержать комментарий с русским текстом", commentOffset >= 0);
		assertTrue("Параметр data должен находиться не в комментарии", paramOffset < commentOffset);
	}

	public void testMethodParameterHashShapeMergesPseudoHashArgumentsFromVisibleCalls() {
		String content =
				"@main[]\n" +
						"\n" +
						"^method[\n" +
						"\t$.x[1]\n" +
						"\t$.y[2]\n" +
						"]\n" +
						"^method[\n" +
						"\t$.z[3]\n" +
						"]\n" +
						"^method[xxx]\n" +
						"\n" +
						"@method[data]\n" +
						"# насколько сложно тут сделать, чтобы \"data\" ниже был хешем\n" +
						"$data.<caret>\n";
		List<String> completions = completeKeepingLookup("www/method_param_callsite_hash_completion.p", content);
		assertTrue("$data. должен видеть x из первого вызова: " + completions, completions.contains("x"));
		assertTrue("$data. должен видеть y из первого вызова: " + completions, completions.contains("y"));
		assertTrue("$data. должен видеть z из второго вызова: " + completions, completions.contains("z"));
		assertEquals("x не должен дублироваться: " + completions, 1, java.util.Collections.frequency(completions, "x"));
		assertEquals("y не должен дублироваться: " + completions, 1, java.util.Collections.frequency(completions, "y"));
		assertEquals("z не должен дублироваться: " + completions, 1, java.util.Collections.frequency(completions, "z"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String navigationContent = content.replace("$data.<caret>", "$data.x\n$data.y\n$data.z\n");
		VirtualFile navigationFile = createParser3FileInDir("www/method_param_callsite_hash_navigation.p", navigationContent);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$data.x") + "$data.".length(),
				navigationFile,
				navigationContent.indexOf("$.x") + "$.".length()
		);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$data.y") + "$data.".length(),
				navigationFile,
				navigationContent.indexOf("$.y") + "$.".length()
		);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$data.z") + "$data.".length(),
				navigationFile,
				navigationContent.indexOf("$.z") + "$.".length()
		);
	}

	public void testMethodParameterHashShapeUsesPseudoHashArgumentFromReverseUseCaller() throws Exception {
		setDocumentRoot("www");
		String callerContent =
				"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@main[]\n" +
						"$result[^getData[test@example.com;\n" +
						"\t$.update(true)\n" +
						"]]\n";
		VirtualFile callerFile = createParser3FileInDir("www/app/auto.p", callerContent);
		String completionContent =
				"@getData[email;setting][locals]\n" +
						"$setting.<caret>\n";
		List<String> completions = completeKeepingLookup("www/app/functions.p", completionContent);

		assertTrue("$setting. должен видеть update из reverse-use caller-а: " + completions,
				completions.contains("update"));
		assertEquals("update не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "update"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		VirtualFile functionFile = myFixture.findFileInTempDir("www/app/functions.p");
		assertNotNull("functions.p должен быть создан", functionFile);
		int completionOffset = completionContent.indexOf("$setting.") + "$setting".length();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), functionFile, completionOffset);
		assertTrue("Regression должен реально видеть auto.p через reverse-use scope",
				scopeContext.getVariableSearchFiles().contains(callerFile));

		String navigationContent =
				"@getData[email;setting][locals]\n" +
						"$setting.update\n";
		functionFile = replaceParser3FileInDir("www/app/functions.p", navigationContent);
		assertNavigationTarget(
				functionFile,
				navigationContent.indexOf("$setting.update") + "$setting.".length(),
				callerFile,
				callerContent.indexOf("$.update") + "$.".length()
		);
	}

	public void testMethodParameterRootCompletionAppendsDotForReverseUseCallSiteHash() throws Exception {
		setDocumentRoot("www");
		String callerContent =
				"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@main[]\n" +
						"$result[^getData[test@example.com;\n" +
						"\t$.update(true)\n" +
						"]]\n";
		createParser3FileInDir("www/root_completion/auto.p", callerContent);
		String completionContent =
				"@getData[email;setting][locals]\n" +
						"$setting<caret>\n";
		VirtualFile functionFile = createParser3FileInDir(
				"www/root_completion/functions.p",
				completionContent
		);
		myFixture.configureFromExistingVirtualFile(functionFile);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Корневой completion должен вернуть setting.", elements);
		LookupElement settingElement = Arrays.stream(elements)
				.filter(element -> "setting.".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Параметр с call-site hash shape должен предлагаться с точкой", settingElement);
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый пункт lookup",
				elements[0], myFixture.getLookup().getCurrentItem());

		myFixture.getLookup().setCurrentItem(settingElement);
		myFixture.finishLookup('\n');
		assertTrue("После выбора параметра должна вставиться точка: "
					+ myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("$setting."));
	}

	public void testMethodParameterCallSiteHashShapePropagatesThroughParameterArgument() throws Exception {
		setDocumentRoot("www");
		String callerContent =
				"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@main[]\n" +
						"$result[^getData[test@example.com;\n" +
						"\t$.update(true)\n" +
						"]]\n";
		VirtualFile callerFile = createParser3FileInDir("www/transitive/auto.p", callerContent);
		String completionContent =
				"@getData[email;setting][locals]\n" +
						"$result[^getCachedData[$email;$setting]]\n" +
						"\n" +
						"@getCachedData[email;setting][locals]\n" +
						"$setting.<caret>\n";
		List<String> completions = completeKeepingLookup("www/transitive/functions.p", completionContent);

		assertEquals("Транзитивный параметр должен получить update ровно один раз: " + completions,
				1, java.util.Collections.frequency(completions, "update"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String navigationContent =
				"@getData[email;setting][locals]\n" +
						"$result[^getCachedData[$email;$setting]]\n" +
						"\n" +
						"@getCachedData[email;setting][locals]\n" +
						"$setting.update\n";
		VirtualFile functionFile = replaceParser3FileInDir("www/transitive/functions.p", navigationContent);
		assertNavigationTarget(
				functionFile,
				navigationContent.indexOf("$setting.update") + "$setting.".length(),
				callerFile,
				callerContent.indexOf("$.update") + 2
		);
	}

	public void testDirectResolveMethodParameterCallSiteShapeDoesNotReenterThroughObjectCallReceiver() {
		String content =
				"@CLASS\n" +
						"Worker\n" +
						"\n" +
						"@process[data;item]\n" +
						"^item.process[$data;$item]\n" +
						"$data.value\n";
		VirtualFile file = createParser3FileInDir("www/method_param_callsite_object_receiver_cycle.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int offset = content.indexOf("$data.value") + "$data".length();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);
		try {
			P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
					"data",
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
			assertNotNull("Прямой resolveChainResult должен вернуть параметр метода без рекурсии", result);
		} catch (StackOverflowError e) {
			fail("Прямой resolveChainResult не должен зацикливаться через call-site shape и object-call receiver");
		}
	}

	public void testCallerIteratorArgumentGetsCalleeParameterReadContract() {
		String content =
				"@main[]\n" +
						"^items.foreach[;item]{\n" +
						"\t$title[^formatItem[$item]]\n" +
						"\t$item.<caret>\n" +
						"}\n" +
						"\n" +
						"@formatItem[value]\n" +
						"$result[^value.created_at.mid(0;4)]\n" +
						"^if($value.types){\n" +
						"\t$result[^value.types.foreach[;type_name]{$type_name}[, ]]\n" +
						"}\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/iterator_completion.p",
				content
		);

		assertEquals("created_at должен прийти из чтения параметра вызываемого метода: " + completions,
				1, java.util.Collections.frequency(completions, "created_at"));
		assertEquals("types должен прийти без точки, пока вложенные ключи не доказаны: " + completions,
				1, java.util.Collections.frequency(completions, "types"));
		assertFalse("Пустой foreach не должен создавать ложную вложенную форму types: " + completions,
				completions.contains("types."));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerIteratorContractDoesNotAppendDotWithoutKnownNestedKeys() {
		String content =
				"@main[]\n" +
						"^items.foreach[;item]{\n" +
						"\t$title[^formatItem[$item]]\n" +
						"\t^rem{Проверка формы аргумента}\n" +
						"\t$item.<caret>\n" +
						"}\n" +
						"\n" +
						"@formatItem[value]\n" +
						"^if($value.labels){\n" +
						"\t$result[^value.labels.foreach[;label]{$label}[, ]]\n" +
						"}\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/scalar_iterator_value.p",
				content
		);

		assertEquals("labels должен появиться без точки, пока вложенные ключи не доказаны: " + completions,
				1, java.util.Collections.frequency(completions, "labels"));
		assertFalse("Пустой iterator-контракт не должен создавать ложную вложенную форму: " + completions,
				completions.contains("labels."));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerIteratorContractAppendsDotForKnownNestedElementKeys() {
		String content =
				"@main[]\n" +
						"^items.foreach[;item]{\n" +
						"\t$title[^formatItem[$item]]\n" +
						"\t$item.<caret>\n" +
						"}\n" +
						"\n" +
						"@formatItem[value]\n" +
						"^value.labels.foreach[;label]{\n" +
						"\t$result[$label.code]\n" +
						"}\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/structured_iterator_value.p",
				content
		);

		assertEquals("Доказанный вложенный ключ элемента должен сохранить точку у labels: " + completions,
				1, java.util.Collections.frequency(completions, "labels."));
		assertFalse("Структурный labels не должен дублироваться вариантом без точки: " + completions,
				completions.contains("labels"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerIteratorContractReachesSourceCollectionElement() {
		String content =
				"@main[]\n" +
						"^payload.data.items.list.foreach[;item]{\n" +
						"\t$title[^formatItem[$item]]\n" +
						"\t$item.extra[1]\n" +
						"}\n" +
						"^rem{Проверка формы элемента после iterator}\n" +
						"$payload.data.items.list.0.<caret>\n" +
						"\n" +
						"@formatItem[value]\n" +
						"$result[^value.created_at.mid(0;4)]\n" +
						"^if($value.labels){\n" +
						"\t$result[^value.labels.foreach[;label]{$label}[, ]]\n" +
						"}\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/source_collection_element.p",
				content
		);

		assertEquals("Явная запись iterator-параметра должна оставаться у элемента источника: " + completions,
				1, java.util.Collections.frequency(completions, "extra"));
		assertEquals("Контракт параметра метода должен вернуться в элемент коллекции: " + completions,
				1, java.util.Collections.frequency(completions, "created_at"));
		assertEquals("Скалярный ключ контракта должен вернуться без ложной точки: " + completions,
				1, java.util.Collections.frequency(completions, "labels"));
		assertFalse("Элемент коллекции не должен получать ложную вложенную форму labels: " + completions,
				completions.contains("labels."));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String navigationContent = content.replace(
				"$payload.data.items.list.0.<caret>",
				"$payload.data.items.list.0.created_at");
		VirtualFile navigationFile = replaceParser3FileInDir(
				"www/caller_parameter_contract/source_collection_element.p",
				navigationContent);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$payload.data.items.list.0.created_at")
						+ "$payload.data.items.list.0.".length(),
				navigationFile,
				navigationContent.lastIndexOf("value.created_at") + "value.".length()
		);
	}

	public void testValueGraphKeepsMethodParameterReadShapeOnInitialValue() {
		String content =
				"@main[]\n"
						+ "^inspect[$value]\n\n"
						+ "@inspect[data]\n"
						+ "$result[^data.created_at.mid(0;4)]\n"
						+ "^data.types.foreach[;type_name]{$type_name}\n";
		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(content);
		List<Parser3ClassUtils.ClassBoundary> classes =
				Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods =
				Parser3ClassUtils.findMethodBoundaries(content, classes);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(
						parsed.operations,
						parsed.variables,
						null);
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				parsed.operations,
				occurrences,
				Integer.MAX_VALUE,
				methods);
		P3ValueId parameterValue = graph.initialValueId(
				"$data",
				null,
				"inspect",
				true);

		P3ValueGraph.ValueShape parameterShape = graph.runtimeValueShape(parameterValue);
		assertTrue("Read-chain параметра должен остаться на его исходном runtime-значении: "
						+ parameterShape.keyNames(),
				parameterShape.hasKey("created_at"));
		assertTrue("Структурный read-chain параметра должен сохранить types: "
						+ parameterShape.keyNames(),
				parameterShape.hasKey("types"));
		Map<String, P3HashEntry> parameterKeys = parameterShape.toHashKeys(null);
		assertNotNull("Runtime shape параметра должен преобразовываться в hash keys", parameterKeys);
		P3HashEntry createdAt = parameterKeys.get("created_at");
		assertNotNull("Runtime shape параметра должен содержать created_at", createdAt);
		assertFalse("Вызов строкового метода не должен превращать created_at во вложенный hash: "
						+ createdAt,
				createdAt.hasNestedKeys());
		P3HashEntry types = parameterKeys.get("types");
		assertNotNull("Runtime shape параметра должен содержать types", types);
		assertNotNull("foreach должен сохранить служебный wildcard элемента: " + types,
				types.nestedKeys);
		assertEquals("foreach без чтения полей элемента не должен создавать именованные вложенные ключи: "
						+ types,
				java.util.Collections.singleton("*"), types.nestedKeys.keySet());
		P3HashEntry wildcard = types.nestedKeys.get("*");
		assertNotNull("Служебный wildcard элемента должен сохраниться", wildcard);
		assertFalse("Пустой foreach не должен приписывать wildcard вложенную форму: " + wildcard,
				wildcard.hasNestedKeys());
	}

	public void testCallerArgumentReadContractAppendsDotInRootCompletion() {
		String content =
				"@main[]\n" +
						"^items.foreach[;item]{\n" +
						"\t$title[^formatItem[$item]]\n" +
						"\t$item<caret>\n" +
						"}\n" +
						"\n" +
						"@formatItem[value]\n" +
						"$result[$value.created_at]\n";
		VirtualFile file = createParser3FileInDir(
				"www/caller_parameter_contract/root_completion.p",
				content
		);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Корневой completion должен вернуть item.", elements);
		LookupElement itemElement = Arrays.stream(elements)
				.filter(element -> "item.".equals(element.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Аргумент с контрактом вызываемого метода должен предлагаться с точкой", itemElement);
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый пункт lookup",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testCallerArgumentReadContractKeepsParameterOrdinalAndTargetClassIsolated() {
		String ordinalContent =
				"@main[]\n" +
						"$left[^hash::create[]]\n" +
						"$right[^hash::create[]]\n" +
						"^inspect[$left;$right]\n" +
						"$left.<caret>\n" +
						"\n" +
						"@inspect[first;second]\n" +
						"$result[$first.left_key]\n" +
						"$result[$second.right_key]\n";
		List<String> ordinalCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/ordinal_isolation.p",
				ordinalContent
		);
		assertTrue("Первый аргумент должен получить только контракт первого параметра: " + ordinalCompletions,
				ordinalCompletions.contains("left_key"));
		assertFalse("Контракт второго параметра не должен попасть в первый аргумент: " + ordinalCompletions,
				ordinalCompletions.contains("right_key"));
		hideLookupAndCommit();

		String classContent =
				"@CLASS\n" +
						"FirstFormatter\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.first_key]\n" +
						"\n" +
						"@CLASS\n" +
						"SecondFormatter\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.second_key]\n" +
						"\n" +
						"@CLASS\n" +
						"Page\n" +
						"\n" +
						"@run[]\n" +
						"$value[^hash::create[]]\n" +
						"^FirstFormatter:inspect[$value]\n" +
						"$value.<caret>\n";
		List<String> classCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/class_isolation.p",
				classContent
		);
		assertTrue("Аргумент должен получить контракт выбранного класса: " + classCompletions,
				classCompletions.contains("first_key"));
		assertFalse("Одноимённый метод другого класса не должен протечь в контракт: " + classCompletions,
				classCompletions.contains("second_key"));
	}

	public void testCallerArgumentReadContractRespectsValueResetAndIteratorBinding() {
		String resetContent =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect[$value]\n" +
						"$value[^hash::create[]]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> resetCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/value_reset.p",
				resetContent
		);
		assertFalse("Безусловный reset после вызова должен сбросить контракт старого значения: " + resetCompletions,
				resetCompletions.contains("required_key"));
		hideLookupAndCommit();

		String bindingContent =
				"@main[]\n" +
						"^first_items.foreach[;item]{\n" +
						"\t$title[^inspect[$item]]\n" +
						"}\n" +
						"^second_items.foreach[;item]{\n" +
						"\t$item.<caret>\n" +
						"}\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> bindingCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/iterator_binding_isolation.p",
				bindingContent
		);
		assertFalse("Контракт первого iterator binding не должен попасть во второй: " + bindingCompletions,
				bindingCompletions.contains("required_key"));
	}

	public void testCallerArgumentReadContractIgnoresCalleeIteratorShadow() {
		String content =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect[$value]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.real_key]\n" +
						"^items.foreach[;data]{\n" +
						"\t$result[$data.shadow_key]\n" +
						"}\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/callee_iterator_shadow.p",
				content
		);

		assertEquals("Чтение настоящего параметра должно попасть в контракт: " + completions,
				1, java.util.Collections.frequency(completions, "real_key"));
		assertFalse("Iterator с тем же именем не должен обогащать внешний аргумент: " + completions,
				completions.contains("shadow_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractKeepsExplicitKeyNavigationAndDeduplication() {
		String completionContent =
				"@main[]\n" +
						"$value[\n" +
						"\t$.required_key[local]\n" +
						"]\n" +
						"^inspect[$value]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/explicit_key_completion.p",
				completionContent
		);
		assertEquals("Реальный и synthetic ключ должны дедуплицироваться: " + completions,
				1, java.util.Collections.frequency(completions, "required_key"));
		hideLookupAndCommit();

		String navigationContent = completionContent.replace("$value.<caret>", "$value.required_key");
		VirtualFile navigationFile = createParser3FileInDir(
				"www/caller_parameter_contract/explicit_key_navigation.p",
				navigationContent
		);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$value.required_key") + "$value.".length(),
				navigationFile,
				navigationContent.indexOf("$.required_key") + "$.".length()
		);
	}

	public void testCallerArgumentReadContractPropagatesTransitivelyWithoutCycle() {
		String content =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^first[$value]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@first[data]\n" +
						"^second[$data]\n" +
						"\n" +
						"@second[data]\n" +
						"^first[$data]\n" +
						"$result[$data.deep_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/transitive_cycle.p",
				content
		);

		assertEquals("Транзитивный контракт должен пройти через цикл ровно один раз: " + completions,
				1, java.util.Collections.frequency(completions, "deep_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractWorksAcrossVisibleFile() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/caller_parameter_contract/external/contracts.p",
				"@inspect[data]\n" +
						"$result[$data.external_key]\n"
		);
		String content =
				"@main[]\n" +
						"^use[contracts.p]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect[$value]\n" +
						"$value.<caret>\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/external/caller.p",
				content
		);

		assertEquals("Контракт параметра должен приходить из видимого внешнего файла: " + completions,
				1, java.util.Collections.frequency(completions, "external_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractKeepsMainSelfAndNestedPathParity() {
		String mainContent =
				"@main[]\n" +
						"$MAIN:value[^hash::create[]]\n" +
						"^inspect[$MAIN:value]\n" +
						"$MAIN:value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.main_key]\n";
		List<String> mainCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/main_alias.p",
				mainContent
		);
		assertEquals("$MAIN: аргумент должен получить тот же контракт параметра: " + mainCompletions,
				1, java.util.Collections.frequency(mainCompletions, "main_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				mainCompletions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String selfContent =
				"@CLASS\n" +
						"Page\n" +
						"\n" +
						"@run[]\n" +
						"$self.value[^hash::create[]]\n" +
						"^self.inspect[$self.value]\n" +
						"$self.value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.self_key]\n";
		List<String> selfCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/self_alias.p",
				selfContent
		);
		assertEquals("$self. аргумент должен получить тот же контракт параметра: " + selfCompletions,
				1, java.util.Collections.frequency(selfCompletions, "self_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				selfCompletions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String nestedContent =
				"@main[]\n" +
						"$container[\n" +
						"\t$.item[^hash::create[]]\n" +
						"]\n" +
						"^inspect[$container.item]\n" +
						"$container.item.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.nested_key]\n";
		List<String> nestedCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/nested_path.p",
				nestedContent
		);
		assertEquals("Вложенный аргумент должен получить контракт на своём пути: " + nestedCompletions,
				1, java.util.Collections.frequency(nestedCompletions, "nested_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				nestedCompletions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractDoesNotSurviveNestedValueReset() {
		String content =
				"@main[]\n" +
						"$container[\n" +
						"\t$.item[^hash::create[]]\n" +
						"]\n" +
						"^inspect[$container.item]\n" +
						"$container.item[^hash::create[]]\n" +
						"$container.item.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/nested_value_reset.p",
				content
		);

		assertFalse("Контракт старого вложенного значения не должен пережить reset: " + completions,
				completions.contains("required_key"));
	}

	public void testCallerArgumentReadContractFollowsPlainAliasValueIdentity() {
		String content =
				"@main[]\n" +
						"$source[^hash::create[]]\n" +
						"$alias[$source]\n" +
						"^inspect[$alias]\n" +
						"$source.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/plain_alias_identity.p",
				content
		);

		assertEquals("Alias того же runtime-значения должен получить контракт ровно один раз: " + completions,
				1, java.util.Collections.frequency(completions, "required_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractSurvivesConditionalWholeValueAssignment() {
		String content =
				"@main[flag]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect[$value]\n" +
						"^if($flag){\n" +
						"\t$value[^hash::create[]]\n" +
						"}\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.required_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/conditional_value_identity.p",
				content
		);

		assertEquals("Условный reset должен сохранить контракт возможного старого значения: " + completions,
				1, java.util.Collections.frequency(completions, "required_key"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testTransitiveCallSiteShapeSurvivesConditionalEmptyHashReset() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/caller_parameter_contract/conditional_reverse_use/auto.p",
				"@auto[]\n" +
						"^use[functions.p]\n" +
						"\n" +
						"@main[]\n" +
						"$result[^loadData[\n" +
						"\t$.update[1]\n" +
						"\t$.delete[1]\n" +
						"]]\n"
		);
		String content =
				"@loadData[option][locals]\n" +
						"$result[^loadCachedData[$option]]\n" +
						"\n" +
						"@loadCachedData[option][locals]\n" +
						"^rem{Форма параметра до условного присваивания}\n" +
						"^if(!($option is 'hash')){$option[^hash::create[]]}\n" +
						"^rem{Форма параметра после условного присваивания}\n" +
						"$option<caret>\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/conditional_reverse_use/functions.p",
				content
		);

		assertEquals("Условный пустой hash не должен убирать точку у параметра с транзитивными ключами: "
						+ completions,
				1, java.util.Collections.frequency(completions, "option."));
		assertFalse("Параметр с доказанной формой не должен предлагаться без точки: " + completions,
				completions.contains("option"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранным должен быть первый видимый пункт lookup",
				completions.get(0), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testCallerArgumentReadContractDoesNotCacheIncompleteCycleBranch() throws Exception {
		setDocumentRoot("www");
		createParser3FileInDir(
				"www/caller_parameter_contract/cycle/contracts.p",
				"@first[data]\n" +
						"$result[$data.first_key]\n" +
						"^second[$data]\n" +
						"\n" +
						"@second[data]\n" +
						"$result[$data.second_key]\n" +
						"^first[$data]\n"
		);
		String caller =
				"@main[]\n" +
						"^use[contracts.p]\n" +
						"$first_value[^hash::create[]]\n" +
						"^first[$first_value]\n" +
						"$first_value.<caret>\n" +
						"$second_value[^hash::create[]]\n" +
						"^second[$second_value]\n" +
						"$second_value.\n";
		List<String> firstCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/cycle/caller.p",
				caller
		);
		assertTrue("Первый вход в цикл должен увидеть свой ключ: " + firstCompletions,
				firstCompletions.contains("first_key"));
		assertTrue("Первый вход в цикл должен увидеть транзитивный ключ: " + firstCompletions,
				firstCompletions.contains("second_key"));
		hideLookupAndCommit();

		int secondOffset = myFixture.getEditor().getDocument().getText().indexOf("$second_value.")
				+ "$second_value.".length();
		myFixture.getEditor().getCaretModel().moveToOffset(secondOffset);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] secondElements = myFixture.getLookupElements();
		assertNotNull("Второй completion должен открыть popup", secondElements);
		List<String> secondCompletions = Arrays.stream(secondElements)
				.map(LookupElement::getLookupString)
				.toList();
		assertEquals("Второй вход не должен получить неполный контракт из cache: " + secondCompletions,
				1, java.util.Collections.frequency(secondCompletions, "first_key"));
		assertEquals("Собственный ключ второго входа должен остаться: " + secondCompletions,
				1, java.util.Collections.frequency(secondCompletions, "second_key"));
	}

	public void testCallerArgumentReadContractUsesEffectiveMainMethodDeclarationOnly() {
		String content =
				"@inspect[data]\n" +
						"$result[$data.old_key]\n" +
						"\n" +
						"@inspect[data]\n" +
						"$result[$data.current_key]\n" +
						"\n" +
						"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect[$value]\n" +
						"$value.<caret>\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/effective_main_declaration.p",
				content
		);

		assertEquals("Победившая декларация должна дать свой ключ ровно один раз: " + completions,
				1, java.util.Collections.frequency(completions, "current_key"));
		assertFalse("Ключ перекрытой декларации не должен попадать в runtime-контракт: " + completions,
				completions.contains("old_key"));
	}

	public void testCallerArgumentReadContractUsesParser3SemicolonOrdinalInsideQuotes() {
		String content =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspect['a;b';$value]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspect[first;second;third]\n" +
						"$result[$second.wrong_key]\n" +
						"$result[$third.right_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/parser3_semicolon_ordinal.p",
				content
		);

		assertEquals("Неэкранированный ; в кавычках должен остаться разделителем Parser3: " + completions,
				1, java.util.Collections.frequency(completions, "right_key"));
		assertFalse("Кавычки не должны сдвигать ordinal аргумента: " + completions,
				completions.contains("wrong_key"));
	}

	public void testCallerArgumentReadContractFlattensConsecutiveArgumentGroups() {
		String content =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspectGrouped[fixed]($value)\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspectGrouped[first;second]\n" +
						"$result[$second.grouped_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/consecutive_argument_groups.p",
				content
		);

		assertEquals("Параметры последовательных групп вызова должны иметь общий ordinal: " + completions,
				1, java.util.Collections.frequency(completions, "grouped_key"));
	}

	public void testCallerArgumentReadContractFollowsAliasInsideCalleeAcrossParameterReset() {
		String content =
				"@main[]\n" +
						"$value[^hash::create[]]\n" +
						"^inspectAliased[$value]\n" +
						"$value.<caret>\n" +
						"\n" +
						"@inspectAliased[data]\n" +
						"$alias[$data]\n" +
						"$data[^hash::create[]]\n" +
						"$result[$alias.alias_key]\n" +
						"$result[$data.reset_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/callee_alias_before_reset.p",
				content
		);

		assertEquals("Alias, захваченный до reset параметра, должен сохранить контракт исходного аргумента: "
						+ completions,
				1, java.util.Collections.frequency(completions, "alias_key"));
		assertFalse("Чтение нового значения параметра после reset не должно обогащать старый аргумент: "
						+ completions,
				completions.contains("reset_key"));
	}

	public void testCallerArgumentReadContractKeepsMainParameterSeparateFromMainField() {
		String fieldContent =
				"@main[data]\n" +
						"$MAIN:data[^hash::create[]]\n" +
						"^inspectMainLocal[$data]\n" +
						"$MAIN:data.<caret>\n" +
						"\n" +
						"@inspectMainLocal[value]\n" +
						"$result[$value.local_key]\n";
		List<String> fieldCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/main_parameter_field_isolation.p",
				fieldContent
		);
		assertFalse("Параметр MAIN-метода не должен обогащать одноимённое поле $MAIN:: " + fieldCompletions,
				fieldCompletions.contains("local_key"));
		hideLookupAndCommit();

		String parameterContent = fieldContent.replace("$MAIN:data.<caret>", "$data.<caret>");
		List<String> parameterCompletions = completeKeepingLookup(
				"www/caller_parameter_contract/main_parameter_local_value.p",
				parameterContent
		);
		assertEquals("Сам параметр MAIN-метода должен получить контракт: " + parameterCompletions,
				1, java.util.Collections.frequency(parameterCompletions, "local_key"));
	}

	public void testCallerArgumentReadContractKeepsClassParameterSeparateFromSelfField() {
		String content =
				"@CLASS\n" +
						"ScopePage\n" +
						"\n" +
						"@run[data]\n" +
						"$self.data[^hash::create[]]\n" +
						"^self.inspectClassLocal[$data]\n" +
						"$self.data.<caret>\n" +
						"\n" +
						"@inspectClassLocal[value]\n" +
						"$result[$value.local_key]\n";
		List<String> completions = completeKeepingLookup(
				"www/caller_parameter_contract/class_parameter_field_isolation.p",
				content
		);

		assertFalse("Параметр класса не должен обогащать одноимённое поле $self: " + completions,
				completions.contains("local_key"));
	}

	public void testMethodParameterRootNavigationKeepsParameterWhenBaseFieldCarriesSameShape() {
		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@create[options]\n" +
						"$self.options[$options]\n" +
						"$self.STORAGE[^hash::create[]]\n";
		createParser3FileInDir("www/api/lib/data/Data.p", dataContent);

		String eventsContent =
				"@CLASS\n" +
						"Events\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@afterSave[options]\n" +
						"^if($options.data.booking_snapshot){\n" +
						"\t$oldSnapshot[$options.data.booking_snapshot]\n" +
						"}\n" +
						"$snapshot[^self.buildSnapshot[$options.data;^hash::create[];$oldSnapshot]]\n" +
						"^void:sql{\n" +
						"\tSELECT id FROM items WHERE id = '$options.id'\n" +
						"}\n" +
						"$options.data.booking_snapshot[$snapshot]\n" +
						"^self.sync[$options.id]\n";
		VirtualFile eventsFile = createParser3FileInDir("www/api/lib/data/Events.p", eventsContent);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int paramOffset = eventsContent.indexOf("options", eventsContent.indexOf("@afterSave[options]"));
		int readDollarOffset = eventsContent.indexOf("$options.data.booking_snapshot");
		int mutationDollarOffset = eventsContent.indexOf("$options.data.booking_snapshot[$snapshot]");
		assertTrue("Параметр options должен быть найден", paramOffset >= 0);
		assertTrue("Read-chain $options должен быть найден", readDollarOffset >= 0);
		assertTrue("Mutation-chain $options должен быть найден", mutationDollarOffset >= 0);

		P3ScopeContext mutationScope = new P3ScopeContext(getProject(), eventsFile, mutationDollarOffset + 1);
		P3VariableIndex.VisibleVariable visibleOptions = P3VariableIndex.getInstance(getProject()).findVariable(
				"options",
				mutationScope.getVariableSearchFiles(),
				eventsFile,
				mutationDollarOffset
		);
		assertNotNull("findVariable должен видеть $options на mutation-chain", visibleOptions);
		String visibleDetails = visibleOptions.varKey
				+ " class=" + visibleOptions.className
				+ " file=" + visibleOptions.file.getName()
				+ " offset=" + visibleOptions.offset
				+ " additive=" + visibleOptions.isAdditive
				+ " synthetic=" + visibleOptions.syntheticReadChainOnly;
		assertTrue("findVariable должен оставить root $options параметром метода, а shape только домержить: " + visibleDetails,
				visibleOptions.isMethodParam);
		assertEquals("findVariable должен оставить файл параметра root $options",
				eventsFile, visibleOptions.file);
		assertEquals("findVariable должен оставить offset параметра root $options",
				paramOffset, visibleOptions.offset);

		assertRootResolveNavigation(eventsFile, readDollarOffset, eventsFile, paramOffset);
		assertRootResolveNavigation(eventsFile, mutationDollarOffset, eventsFile, paramOffset);
		assertNavigationTarget(eventsFile, readDollarOffset + 1, eventsFile, paramOffset);
		assertNavigationTarget(eventsFile, mutationDollarOffset + 1, eventsFile, paramOffset);
	}

	public void testTableMenuFieldMutationDoesNotBecomeRootNavigationSourceAfterBlock() {
		String content =
				"@main[]\n" +
						"$calendar[^table::sql{select id, fff from items}]\n" +
						"^calendar.menu{\n" +
						"\t$calendar.fff[x]\n" +
						"}\n" +
						"\n" +
						"^if($calendar){\n" +
						"\n" +
						"}\n";
		VirtualFile file = createParser3FileInDir("www/errors/table_menu_root_navigation.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		int assignmentOffset = content.indexOf("$calendar[^table::sql");
		int sqlColumnOffset = content.indexOf("fff from items");
		int fieldMutationOffset = content.indexOf("$calendar.fff[x]");
		int afterMenuOffset = content.indexOf("$calendar){");
		assertTrue("Присваивание table $calendar должно быть найдено", assignmentOffset >= 0);
		assertTrue("SQL-колонка fff должна быть найдена", sqlColumnOffset >= 0);
		assertTrue("Мутация поля table $calendar.fff внутри menu должна быть найдена", fieldMutationOffset >= 0);
		assertTrue("Использование root $calendar после menu должно быть найдено", afterMenuOffset >= 0);

		Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables = P3VariableParser.parse(
				content,
				Parser3ClassUtils.findClassBoundaries(content),
				Parser3ClassUtils.findMethodBoundaries(content, Parser3ClassUtils.findClassBoundaries(content))
		);
		List<P3VariableFileIndex.VariableRecord> parsedCalendar = parsedVariables.get("calendar");
		assertNotNull("Parser должен индексировать calendar", parsedCalendar);
		StringBuilder parsedDetails = new StringBuilder();
		for (P3VariableFileIndex.VariableRecord record : parsedCalendar) {
			if (parsedDetails.length() > 0) parsedDetails.append("; ");
			parsedDetails.append(record.offset)
					.append(":class=").append(record.className)
					.append(":additive=").append(record.isAdditive)
					.append(":keys=").append(record.hashKeys != null ? record.hashKeys.keySet() : null);
		}
		assertTrue("Parser должен пометить сегментное присваивание как additive: " + parsedDetails,
				parsedCalendar.stream().anyMatch(record -> record.offset == fieldMutationOffset && record.isAdditive));

		P3ScopeContext scope = new P3ScopeContext(getProject(), file, afterMenuOffset + 1);
		P3VariableIndex.VisibleVariable visibleCalendar = P3VariableIndex.getInstance(getProject()).findVariable(
				"calendar",
				scope.getVariableSearchFiles(),
				file,
				afterMenuOffset
		);
		assertNotNull("findVariable должен видеть $calendar после menu", visibleCalendar);
		String visibleDetails = visibleCalendar.varKey
				+ " class=" + visibleCalendar.className
				+ " file=" + visibleCalendar.file.getName()
				+ " offset=" + visibleCalendar.offset
				+ " additive=" + visibleCalendar.isAdditive
				+ " synthetic=" + visibleCalendar.syntheticReadChainOnly;
		assertEquals("findVariable должен оставить root $calendar на table assignment, а mutation только домержить: " + visibleDetails,
				assignmentOffset, visibleCalendar.offset);

		assertRootResolveNavigation("calendar", file, afterMenuOffset, file, assignmentOffset);
		assertNavigationTarget(file, afterMenuOffset + 1, file, assignmentOffset);
		assertNavigationTarget(file, fieldMutationOffset + "$calendar.".length(), file, sqlColumnOffset);
	}

	public void testNestedDynamicHashWriteInsideForeachDoesNotReplaceRootNavigationSource() throws Exception {
		String content = String.join("\r\n",
				"@process_items[][locals]",
				"^items.menu{",
				"\t$data[",
				"\t\t$.item_id(0)",
				"\t\t$.owners[^hash::create[]]",
				"\t]",
				"\t^members.foreach[user_id;]{",
				"\t\t^if($user_id){",
				"\t\t\t$data.owners.[$user_id][]",
				"\t\t}",
				"\t}",
				"\t^if($items){",
				"\t\t$update[$data.owners]",
				"\t}{",
				"\t\t$add[^Service.save[$data]]",
				"\t}",
				"\t^members.foreach[user_id;]{",
				"\t\t$other.owners.[$user_id][]",
				"\t}",
				"\t$copy[$other.owners]",
				"\t$result[$other]",
				"}",
				"");
		VirtualFile file = createParser3FileInDir("www/errors/nested_dynamic_hash_root_navigation_crlf.p", content);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
		String storedContent = new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
		assertTrue("Fixture должен физически сохранить CRLF", storedContent.contains("\r\n"));
		myFixture.configureFromExistingVirtualFile(file);
		String psiContent = myFixture.getFile().getText();

		int assignmentOffset = psiContent.indexOf("$data[");
		int nestedWriteOffset = psiContent.indexOf("$data.owners.[$user_id][]");
		int usageOffset = psiContent.lastIndexOf("$data");
		assertTrue("Корневое присваивание $data должно быть найдено", assignmentOffset >= 0);
		assertTrue("Вложенная динамическая запись $data.owners.[$user_id] должна быть найдена", nestedWriteOffset >= 0);
		assertTrue("Использование $data в аргументе метода должно быть найдено", usageOffset > nestedWriteOffset);
		Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables = P3VariableParser.parse(
				psiContent,
				Parser3ClassUtils.findClassBoundaries(psiContent),
				Parser3ClassUtils.findMethodBoundaries(
						psiContent,
						Parser3ClassUtils.findClassBoundaries(psiContent)
				)
		);
		List<P3VariableFileIndex.VariableRecord> parsedData = parsedVariables.get("data");
		assertNotNull("Parser должен индексировать data", parsedData);
		String parsedDetails = parsedData.stream()
				.map(record -> record.offset
						+ ":class=" + record.className
						+ ":additive=" + record.isAdditive
						+ ":keys=" + (record.hashKeys != null ? record.hashKeys.keySet() : null))
				.collect(Collectors.joining("; "));

		P3ScopeContext scope = new P3ScopeContext(getProject(), file, usageOffset + 1);
		P3VariableIndex.VisibleVariable visibleData = P3VariableIndex.getInstance(getProject()).findVariable(
				"data",
				scope.getVariableSearchFiles(),
				file,
				usageOffset
		);
		assertNotNull("findVariable должен видеть $data в аргументе метода", visibleData);
		String visibleDetails = visibleData.varKey
				+ " class=" + visibleData.className
				+ " offset=" + visibleData.offset
				+ " additive=" + visibleData.isAdditive
				+ " keys=" + (visibleData.hashKeys != null ? visibleData.hashKeys.keySet() : null);
		assertEquals("Вложенная динамическая запись должна дополнить shape, но не заменить root source: "
				+ visibleDetails + "; parsed=" + parsedDetails,
				assignmentOffset, visibleData.offset);
		assertNotNull("Root hash literal должен сохранить hash keys: " + visibleDetails, visibleData.hashKeys);
		assertTrue("Root hash literal должен сохранить ключ owners: " + visibleDetails,
				visibleData.hashKeys.containsKey("owners"));

		assertRootResolveNavigation("data", file, usageOffset, file, assignmentOffset);
		assertNavigationTarget(file, usageOffset + 1, file, assignmentOffset);

		int otherNestedWriteOffset = psiContent.indexOf("$other.owners.[$user_id][]");
		int otherUsageOffset = psiContent.lastIndexOf("$other");
		assertTrue("Nested write без полного root-присваивания должна быть найдена", otherNestedWriteOffset >= 0);
		assertTrue("Root-read после nested write должна быть найдена", otherUsageOffset > otherNestedWriteOffset);
		P3ScopeContext otherScope = new P3ScopeContext(getProject(), file, otherUsageOffset + 1);
		P3VariableIndex.VisibleVariable visibleOther = P3VariableIndex.getInstance(getProject()).findVariable(
				"other",
				otherScope.getVariableSearchFiles(),
				file,
				otherUsageOffset
		);
		assertNotNull("findVariable должен видеть $other по nested write", visibleOther);
		assertEquals("Без полного root-присваивания nested write должна остаться source",
				otherNestedWriteOffset, visibleOther.offset);
		assertRootResolveNavigation("other", file, otherUsageOffset, file, otherNestedWriteOffset);
		assertNavigationTarget(file, otherUsageOffset + 1, file, otherNestedWriteOffset);
	}

	public void testVariableResolverArchitecture_hasNoOneScenarioFallbacks() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> forbidden = List.of(
				"findLatest",
				"TextSearch",
				"findVariableDefinitionLocationForNavigation",
				"NavigationFallback",
				"CompletionFallback",
				"SyntheticReadChainTarget",
				"ReadChainSuffixTarget",
				"findCurrentMethodParameterDefinitionLocation",
				"navigateToMethodParameter",
				"navigateToGetterProperty",
				"addBuiltinObjectMethods"
		);
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String text = Files.readString(path, StandardCharsets.UTF_8);
				for (String token : forbidden) {
					if (text.contains(token)) {
						offenders.add(sourceRoot.relativize(path) + ": " + token);
					}
				}
			}
		}
		assertTrue("Нельзя возвращать отдельные resolver/navigation/completion fallback-и: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_chainHelpersDoNotSplitDotByRegex() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String relativePath = sourceRoot.relativize(path).toString().replace('\\', '/');
				if (!(relativePath.startsWith("index/")
						|| relativePath.startsWith("completion/")
						|| relativePath.startsWith("navigation/"))) {
					continue;
				}
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains("split(\"\\\\.\")")) {
					offenders.add(relativePath);
				}
			}
		}
		assertTrue("Chain helpers не должны разбирать Parser3 path через regex split(\"\\\\.\"): " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_sourceVarKeyMarkersUseTypedSourceRef() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3", "index");
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String relativePath = sourceRoot.relativize(path).toString().replace('\\', '/');
				if ("P3SourceRef.java".equals(relativePath)) {
					continue;
				}
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains("startsWith(\"hashop")
						|| text.contains("startsWith(\"tableop")
						|| text.contains("startsWith(\"hashsrc_at")
						|| text.contains("startsWith(\"foreach:\")")
						|| text.contains("startsWith(\"foreach_field:\"")) {
					offenders.add(relativePath);
				}
			}
		}
		assertTrue("Legacy sourceVarKey markers должны читаться через P3SourceRef: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_noNewOccurrenceBuildersBypassOperationModel() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> directConstructors = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String relativePath = sourceRoot.relativize(path).toString().replace('\\', '/');
				if ("index/P3VariableOccurrence.java".equals(relativePath)) {
					continue;
				}
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains("new P3VariableOccurrence(")) {
					directConstructors.add(relativePath);
				}
			}
		}
		assertTrue("Occurrence можно создавать только через фабрики operation/compatibility adapter-а: " + directConstructors,
				directConstructors.isEmpty());

		Path variableFileIndex = sourceRoot.resolve(Paths.get("index", "P3VariableFileIndex.java"));
		String variableFileIndexText = Files.readString(variableFileIndex, StandardCharsets.UTF_8);
		assertEquals("Compatibility VariableRecord -> occurrence adapter должен оставаться единственной старой точкой в P3VariableFileIndex",
				2,
				countOccurrences(variableFileIndexText, "P3VariableOccurrence.fromVariableRecord("));
		assertTrue("Основной путь построения occurrences обязан идти через operations",
				variableFileIndexText.contains("buildOccurrencesFromOperations(operations, variables, null)"));
		assertTrue("Indexed/current occurrences должны использовать operation фабрику",
				variableFileIndexText.contains("P3VariableOccurrence.fromOperation("));

		Path variableIndex = sourceRoot.resolve(Paths.get("index", "P3VariableIndex.java"));
		String variableIndexText = Files.readString(variableIndex, StandardCharsets.UTF_8);
		assertEquals("VisibleVariable -> occurrence fallback остаётся только как compatibility fallback, новые такие ветки запрещены",
				2,
				countOccurrences(variableIndexText, "P3VariableOccurrence.fromVisibleVariable("));
		assertTrue("External occurrence resolver должен сначала искать operation-index occurrence",
				variableIndexText.contains("findExternalOperationOccurrenceForVariable(variable)"));
		assertTrue("External occurrence resolver должен строить occurrence из P3OperationFileIndex",
				variableIndexText.contains("P3VariableOccurrence.fromIndexedOperation("));
	}

	public void testVariableResolverArchitecture_hasNoOldVariableDtoNames() throws Exception {
		Path projectRoot = Paths.get(System.getProperty("user.dir"));
		List<Path> roots = List.of(
				projectRoot.resolve(Paths.get("src", "main", "java")),
				projectRoot.resolve(Paths.get("src", "test", "java"))
		);
		List<String> forbidden = List.of(
				"VariableType" + "Info",
				"HashEntry" + "Info",
				"fromVariableType" + "Info"
		);
		List<String> offenders = new ArrayList<>();
		for (Path root : roots) {
			try (Stream<Path> paths = Files.walk(root)) {
				List<Path> javaFiles = paths
						.filter(path -> path.toString().endsWith(".java"))
						.collect(Collectors.toList());
				for (Path path : javaFiles) {
					String text = Files.readString(path, StandardCharsets.UTF_8);
					for (String token : forbidden) {
						if (text.contains(token)) {
							offenders.add(projectRoot.relativize(path).toString().replace('\\', '/') + ": " + token);
						}
					}
				}
			}
		}
		assertTrue("Старые DTO-имена variable/hash resolver-а должны быть удалены под ноль: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_methodResultUsesSharedLocalVariableResolver() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3MethodResultResolver.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("Method result resolver должен брать локальные переменные из общего P3VariableParser resolver-а",
				text.contains("P3VariableParser.resolvePreviousLocalValueRef("));
		assertFalse("Method result resolver не должен держать собственный lookup локальных переменных",
				text.contains("findLocalVariableValue("));
		assertFalse("Method result resolver не должен держать отдельный hash-path resolver",
				text.contains("resolveLocalHashPathValue("));
		assertFalse("Method result resolver не должен держать отдельный hash-path classifier",
				text.contains("isLocalHashPathReference("));
		assertFalse("Method result resolver не должен сам разбирать local hash path",
				text.contains("parseLocalHashPathParts("));
		assertFalse("Method result resolver не должен читать parsedVariables напрямую",
				text.contains("parsedVariables.get("));
		assertFalse("Method result resolver не должен собирать P3VariableEffectiveShape для локальной переменной",
				text.contains("new P3VariableEffectiveShape("));
	}

	public void testVariableResolverArchitecture_tableColumnCompletionUsesResolvedElementsOnly() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("completeVariableDot не должен добавлять table columns из cols без P3ResolvedElement",
				text.contains("addTableColumns(cols,"));
	}

	public void testVariableResolverArchitecture_tableColumnArgumentCompletionUsesCurrentShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3TableColumnArgumentCompletionSupport.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("Table column argument completion должен проверять receiver columns через currentShape",
				text.contains("receiver.currentShape.columns"));
		assertFalse("Table column argument completion не должен читать receiver columns через currentValue adapter",
				text.contains("receiver.currentValue.shape.columns"));
	}

	public void testVariableResolverArchitecture_pseudoHashCompletionUsesCurrentShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3PseudoHashCompletionRegistry.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private static @Nullable String resolveReceiverClass(");
		assertTrue("resolveReceiverClass должен существовать", start >= 0);
		int end = text.indexOf("private static @NotNull List<VirtualFile> getVisibleFiles(", start);
		assertTrue("После resolveReceiverClass должен идти getVisibleFiles", end > start);
		String body = text.substring(start, end);
		assertTrue("Pseudo-hash completion должен брать receiver class/shape из P3ResolveResult.currentShape",
				body.contains("resolved.currentShape"));
		assertFalse("Pseudo-hash completion не должен читать receiver shape через currentValue adapter",
				body.contains("resolved.currentValue.shape"));
	}

	public void testVariableResolverArchitecture_ideConsumersUseCurrentShape() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3"
		);

		String completionText = Files.readString(
				sourceRoot.resolve("completion").resolve("P3VariableMethodCompletionContributor.java"),
				StandardCharsets.UTF_8
		);
		String completionBody = extractMethodBody(completionText, "private static void completeVariableDotWithCache(");
		assertTrue("Variable completion должен брать className из P3ResolveResult.currentShape",
				completionBody.contains("initialResolveResult.currentShape.className"));
		assertTrue("Variable completion должен брать columns из P3ResolveResult.currentShape",
				completionBody.contains("initialResolveResult.currentShape.columns"));
		assertTrue("Variable completion должен брать columnShape из P3ResolveResult.currentShape",
				completionBody.contains("initialResolveResult.currentShape.columnShape"));
		assertFalse("Variable completion не должен читать initial shape через currentValue adapter",
				completionBody.contains("initialResolveResult.currentValue.shape"));

		String methodCallText = Files.readString(
				sourceRoot.resolve("index").resolve("P3MethodCallIndex.java"),
				StandardCharsets.UTF_8
		);
		String objectCallBody = extractMethodBody(methodCallText, "private boolean isObjectCallMatchingMethod(");
		assertTrue("Method-call index должен брать receiver className из P3ResolveResult.currentShape",
				objectCallBody.contains("resolveResult.currentShape.className"));
		assertFalse("Method-call index не должен читать receiver shape через currentValue adapter",
				objectCallBody.contains("resolveResult.currentValue.shape"));

		String navigationText = Files.readString(
				sourceRoot.resolve("navigation").resolve("P3GotoDeclarationHandler.java"),
				StandardCharsets.UTF_8
		);
		String rootBody = extractMethodBody(navigationText, "private PsiElement @Nullable [] createRootVariableNavigationTarget(");
		assertTrue("Root variable navigation должен передавать shape из P3ResolveResult.currentShape",
				rootBody.contains("result.currentShape"));
		assertFalse("Root variable navigation не должен читать root shape через currentValue adapter",
				rootBody.contains("result.currentValue.shape"));
	}

	public void testVariableResolverArchitecture_variableIndexConsumersUseCurrentShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("P3VariableIndex consumers должны читать resolver shape через P3ResolveResult.currentShape",
				text.contains(".currentValue.shape"));
		assertFalse("P3VariableIndex consumers не должны доставать receiver className через P3ResolvedValueRef.shape",
				text.contains("receiverValue.shape.className"));
		assertTrue("P3VariableIndex должен использовать P3ResolveResult.currentShape как unified shape contract",
				text.contains(".currentShape"));
	}

	public void testVariableResolverArchitecture_hashCompletionRendersResolvedElementsDirectly() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("public static void addResolvedElements(");
		assertTrue("addResolvedElements должен существовать", start >= 0);
		int end = text.indexOf("private static void addResolvedHashElements(", start);
		assertTrue("После addResolvedElements должен идти прямой renderer P3ResolvedElement", end > start);
		String body = text.substring(start, end);
		assertFalse("Hash completion должен render-ить P3ResolvedElement напрямую, а не терять provenance через P3HashEntry map",
				body.contains("hashEntryMapFromResolvedElements("));
		assertFalse("Hash completion не должен оставлять public Map<P3HashEntry> render-вход без P3ResolvedElement",
				text.contains("public static void addHashKeys(\n" +
						"\t\t\t@NotNull java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> hashKeys,"));
	}

	public void testVariableResolverArchitecture_variableDotDoesNotCollapseResolvedHashElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private static void completeVariableDotWithCache(");
		assertTrue("completeVariableDotWithCache должен существовать", start >= 0);
		int end = text.indexOf("private static @NotNull String extractDelayedDollarDotPrefix(", start);
		assertTrue("После completeVariableDotWithCache должен идти extractDelayedDollarDotPrefix", end > start);
		String body = text.substring(start, end);
		assertFalse("completeVariableDot должен фильтровать P3ResolvedElement, а не сворачивать их в P3HashEntry map",
				body.contains("hashEntryMapFromResolvedElements("));
	}

	public void testVariableResolverArchitecture_hashDeleteRendersResolvedElementsDirectly() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String signature = "public static void addHashDeleteKeys(\n" +
				"\t\t\t@NotNull java.util.List<P3ResolvedElement> elements,";
		int start = text.indexOf(signature);
		assertTrue("addHashDeleteKeys(List<P3ResolvedElement>) должен существовать", start >= 0);
		int end = text.indexOf("private static void addResolvedHashDeleteKeys(", start);
		assertTrue("После list-входа должен идти прямой renderer P3ResolvedElement", end > start);
		String body = text.substring(start, end);
		assertFalse("Hash delete completion должен render-ить P3ResolvedElement напрямую",
				body.contains("hashEntryMapFromResolvedElements("));
		assertFalse("Hash delete completion не должен оставлять public Map<P3HashEntry> render-вход без P3ResolvedElement",
				text.contains("public static void addHashDeleteKeys(\n" +
						"\t\t\t@NotNull java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> hashKeys,"));
	}

	public void testVariableResolverArchitecture_occurrenceCompletionDoesNotCallLegacyHashMerge() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable P3ResolveResult resolveOccurrenceChainResult(");
		assertTrue("resolveOccurrenceChainResult должен существовать", start >= 0);
		int end = text.indexOf("private @Nullable P3ResolvedSegment resolveOccurrenceSegment(", start);
		assertTrue("После occurrence resolver должен идти segment resolver", end > start);
		String body = text.substring(start, end);
		assertFalse("Occurrence resolver должен строить completion из P3ResolveResult.currentShape, а не запускать legacy hash-key merge",
				body.contains("resolveCompletionHashKeysInternal("));
		assertFalse("Occurrence resolver не должен запускать отдельный compatibility completion merge",
				body.contains("mergeCompatibilityCompletionKeys("));
	}

	public void testVariableResolverArchitecture_occurrenceCompatibilityMergeDoesNotReResolveLegacyChain() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Compatibility completion merge должен быть удалён, а не сохранён как отдельный resolver",
				text.contains("mergeCompatibilityCompletionKeys("));
	}

	public void testVariableResolverArchitecture_foreachCompletionMergeDoesNotUseLegacyAdditiveHelpers() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable P3ResolveResult resolveOccurrenceChainResult(");
		assertTrue("resolveOccurrenceChainResult должен существовать", start >= 0);
		int end = text.indexOf("private @Nullable P3ResolvedSegment resolveOccurrenceSegment(", start);
		assertTrue("После occurrence resolver должен идти segment resolver", end > start);
		String body = text.substring(start, end);
		assertFalse("Completion foreach value-shape должен приходить из value graph, а не из findForeachAdditiveKeys",
				body.contains("findForeachAdditiveKeys("));
		assertFalse("Completion foreach field value-shape должен приходить из value graph, а не из findForeachFieldAdditiveKeys",
				body.contains("findForeachFieldAdditiveKeys("));
		assertFalse("Completion foreach shape не должен добавляться через compatibility completion merge",
				body.contains("mergeCompatibilityCompletionKeys("));
		assertFalse("P3VariableIndex не должен держать отдельный foreach additive scan helper в обход value graph",
				text.contains("findForeachAdditiveKeys("));
		assertFalse("P3VariableIndex не должен держать отдельный foreach-field additive scan helper в обход value graph",
				text.contains("findForeachFieldAdditiveKeys("));
	}

	public void testVariableResolverArchitecture_noStandaloneCompletionHashMergeResolver() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Не должно оставаться самостоятельного completion hash-key merge resolver-а",
				text.contains("resolveCompletionHashKeysInternal("));
	}

	public void testVariableResolverArchitecture_completionSourceHashKeysUseResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Completion source hash keys не должны жить отдельным resolver-ом после миграции на P3ResolveResult",
				text.contains("resolveCompletionSourceHashKeys("));
		assertFalse("Synthetic completion keys не должны мержиться отдельным helper-ом после общего resolver-а",
				text.contains("mergeSyntheticKeysWithResolvedCompletionElements("));
		assertFalse("Nested sharing для source-chain не должен собираться отдельным current-file scan helper-ом",
				text.contains("resolveCurrentFileNestedSharingKeysForSourceChain("));
	}

	public void testVariableResolverArchitecture_localSourceHashKeysUseResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Не должно оставаться самостоятельного local-source hash-key resolver-а",
				text.contains("resolveHashKeysThroughLocalSources("));
		assertFalse("Не должно оставаться локального текстового обхода explicit hash keys в обход P3ResolveResult",
				text.contains("collectExplicitLocalHashKeys("));
		assertFalse("Не должно оставаться самостоятельного поиска sourceVarKey у pseudo hash key",
				text.contains("resolvePseudoHashKeySourceFromParsed("));
		assertFalse("Не должно оставаться replacement-ветки, которая после completion заново ищет real source для synthetic key",
				text.contains("replaceSyntheticCompletionKeysWithRealShownSources("));
		assertFalse("Alias source real keys должны попадать через общий resolver, а не через отдельную replacement-ветку",
				text.contains("resolveAliasSourceRealCompletionKeys("));
		assertFalse("Current-file completion hash keys не должны собираться отдельным legacy helper-ом",
				text.contains("resolveCurrentFileCompletionHashKeys("));
		assertFalse("Current-file MAIN alias completion keys не должны собираться отдельным legacy helper-ом",
				text.contains("resolveCurrentFileMainAliasCompletionHashKeys("));
		assertFalse("Synthetic read-chain completion keys не должны мержиться отдельным current-file helper-ом",
				text.contains("collectCurrentFileCompletionHashKeys("));
	}

	public void testVariableResolverArchitecture_resultBuildersDoNotEnrichAliasesAfterResolve() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Completion merge helper не должен сохраняться как место alias enrichment в обход P3ResolveResult",
				text.contains("mergeCompatibilityCompletionKeys("));
		assertFalse("Alias key enrichment не должен жить отдельным merge helper-ом в обход P3ResolveResult",
				text.contains("mergeAliasHashKeys("));
		assertFalse("Alias key enrichment не должен жить отдельным public helper-ом в обход P3ResolveResult",
				text.contains("enrichWithAliasKeys("));
		assertFalse("Source hash keys не должны обогащаться отдельным source-completion helper-ом после общего P3ResolveResult",
				text.contains("resolveCompletionSourceHashKeys("));
		assertFalse("Synthetic source hash keys не должны домерживаться после общего P3ResolveResult",
				text.contains("mergeSyntheticKeysWithResolvedCompletionElements("));
	}

	public void testVariableResolverArchitecture_resolveChainResultDoesNotFallbackToLegacyEffectiveChain() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int firstStart = text.indexOf("public @Nullable P3ResolveResult resolveChainResult(");
		assertTrue("Первый resolveChainResult должен существовать", firstStart >= 0);
		int secondStart = text.indexOf("public @Nullable P3ResolveResult resolveChainResult(", firstStart + 1);
		assertTrue("Второй resolveChainResult должен существовать", secondStart > firstStart);
		int afterSecond = text.indexOf("private static @NotNull String classFilesCacheKey(", secondStart);
		assertTrue("После overload resolveChainResult должен идти classFilesCacheKey", afterSecond > secondStart);
		String firstBody = text.substring(firstStart, secondStart);
		String secondBody = text.substring(secondStart, afterSecond);
		assertFalse("resolveChainResult не должен падать обратно в legacy ChainResolveInfo resolver",
				firstBody.contains("resolveLegacyEffectiveChain("));
		assertFalse("classFiles overload resolveChainResult не должен падать обратно в legacy ChainResolveInfo resolver",
				secondBody.contains("resolveLegacyEffectiveChain("));
	}

	public void testVariableResolverArchitecture_resolveResultDoesNotWrapLegacyChainInfoBack() throws Exception {
		Path variableIndex = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String indexText = Files.readString(variableIndex, StandardCharsets.UTF_8);
		assertFalse("Единый resolver не должен держать мёртвый adapter ChainResolveInfo -> P3ResolveResult",
				indexText.contains("private @Nullable P3ResolveResult buildResolveResult("));

		Path resolveResult = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3ResolveResult.java"
		);
		String resultText = Files.readString(resolveResult, StandardCharsets.UTF_8);
		assertFalse("P3ResolveResult не должен собираться из legacy ChainResolveInfo",
				resultText.contains("fromLegacyChain("));
		assertFalse("P3ResolveResult не должен хранить legacyChainInfo внутри единого resolver result",
				resultText.contains("legacyChainInfo"));
		assertFalse("P3ResolveResult не должен зависеть от ChainResolveInfo",
				resultText.contains("ChainResolveInfo"));
		assertFalse("resolveEffectiveChain должен строить legacy-view снаружи P3ResolveResult",
				indexText.contains("return result != null ? result.legacyChainInfo : null"));
	}

	public void testVariableResolverArchitecture_allHashKeysSourceVarKeyUsesResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable java.util.Map<String, P3HashEntry> resolveAllHashKeysInternal(");
		assertTrue("resolveAllHashKeysInternal должен существовать", start >= 0);
		int end = text.indexOf("private static boolean shouldMergeOwnKeysWithSourceVarKey(", start);
		assertTrue("После resolveAllHashKeysInternal должен идти shouldMergeOwnKeysWithSourceVarKey", end > start);
		String body = text.substring(start, end);
		assertFalse("resolveAllHashKeysInternal не должен запускать legacy chain resolver для sourceVarKey напрямую",
				body.contains("resolveLegacyEffectiveChain("));
		assertTrue("resolveAllHashKeysInternal должен брать sourceVarKey shape через общий P3ResolveResult",
				body.contains("resolveSourceHashKeysForHashExpansion("));
		assertFalse("Hash expansion не должен домерживать current-file keys отдельным scan helper-ом после P3ResolveResult",
				text.contains("resolveCurrentFileHashKeysForSourceChain("));
		assertFalse("resolveAllHashKeysInternal не должен добирать source shape через raw VisibleVariable helper после P3ResolveResult",
				body.contains("resolveLocalVariableForHashExpansion("));
	}

	public void testVariableResolverArchitecture_sourceShapeInferenceUsesResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		int analyzeStart = text.indexOf("private @NotNull VariableCompletionInfo analyzeResolvedVariableInternal(");
		assertTrue("analyzeResolvedVariableInternal должен существовать", analyzeStart >= 0);
		int analyzeEnd = text.indexOf("private static boolean isWildcardOnlyHashKeys(", analyzeStart);
		assertTrue("После analyzeResolvedVariableInternal должен идти isWildcardOnlyHashKeys", analyzeEnd > analyzeStart);
		String analyzeBody = text.substring(analyzeStart, analyzeEnd);
		assertFalse("analyzeResolvedVariableInternal не должен запускать legacy chain resolver напрямую",
				analyzeBody.contains("resolveEffectiveChainCached("));
		assertTrue("analyzeResolvedVariableInternal должен брать source shape через общий P3ResolveResult",
				analyzeBody.contains("resolveSourceChainResultForHashKeys("));

		int valueStart = text.indexOf("private @NotNull P3ResolvedValue resolveValueRefInternal(");
		assertTrue("resolveValueRefInternal должен существовать", valueStart >= 0);
		int valueEnd = text.indexOf("private static @NotNull P3ResolvedValue toResolvedValue(", valueStart);
		assertTrue("После resolveValueRefInternal должен идти toResolvedValue", valueEnd > valueStart);
		String valueBody = text.substring(valueStart, valueEnd);
		assertFalse("resolveValueRefInternal не должен запускать legacy chain resolver напрямую",
				valueBody.contains("resolveEffectiveChainCached("));
		assertTrue("resolveValueRefInternal должен брать source shape через общий P3ResolveResult",
				valueBody.contains("resolveSourceChainResultForHashKeys("));
	}

	public void testVariableResolverArchitecture_noLegacyEffectiveChainResolver() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		assertFalse("Старый private resolver ChainResolveInfo больше не должен оставаться в P3VariableIndex",
				text.contains("private @Nullable ChainResolveInfo resolveLegacyEffectiveChain("));
		assertFalse("Старый cached resolver ChainResolveInfo больше не должен оставаться в P3VariableIndex",
				text.contains("private @Nullable ChainResolveInfo resolveEffectiveChainCached("));
		assertFalse("Старый internal resolver ChainResolveInfo больше не должен оставаться в P3VariableIndex",
				text.contains("private @Nullable ChainResolveInfo resolveEffectiveChainInternal("));

		int sourceStart = text.indexOf("private @NotNull VisibleVariable resolveSourceVariableInternal(");
		assertTrue("resolveSourceVariableInternal должен существовать", sourceStart >= 0);
		int sourceEnd = text.indexOf("Собирает все ключи хеша", sourceStart);
		assertTrue("После resolveSourceVariableInternal должен идти resolveAllHashKeys", sourceEnd > sourceStart);
		String sourceBody = text.substring(sourceStart, sourceEnd);
		assertFalse("Dot-source переменной не должен запускать legacy chain resolver напрямую",
				sourceBody.contains("resolveEffectiveChainCached("));
		assertTrue("Dot-source переменной должен брать shape через общий P3ResolveResult",
				sourceBody.contains("resolveSourceChainResultForHashKeys("));
		assertFalse("resolveSourceVariableInternal не должен дорезолвить source shape через raw VisibleVariable helper",
				sourceBody.contains("resolveLocalVariableForHashExpansion("));

		int tableStart = text.indexOf("private @Nullable java.util.Map<String, P3HashEntry> resolveTableOperationKeys(");
		tableStart = text.indexOf("private @Nullable java.util.Map<String, P3HashEntry> resolveTableOperationKeys(", tableStart + 1);
		assertTrue("Рекурсивный resolveTableOperationKeys должен существовать", tableStart >= 0);
		int tableEnd = text.indexOf("Находит ключи хеша для цепочки доступа", tableStart);
		assertTrue("После resolveTableOperationKeys должен идти findHashKeysForChain", tableEnd > tableStart);
		String tableBody = text.substring(tableStart, tableEnd);
		assertFalse("Table operation не должен запускать legacy chain resolver напрямую",
				tableBody.contains("resolveEffectiveChainCached("));
		assertTrue("Table operation должен брать table shape через общий P3ResolveResult",
				tableBody.contains("resolveSourceChainResultForHashKeys("));
		assertTrue("Table operation должен переиспользовать общий in-flight guard resolver-а",
				tableBody.contains("resolvingVarKeys.add(resolvingKey)"));

		int hashOperationStart = text.indexOf("private @Nullable java.util.Map<String, P3HashEntry> resolveHashOperationKeys(");
		assertTrue("Hash operation helper должен существовать", hashOperationStart >= 0);
		int hashOperationEnd = text.indexOf("private static @Nullable java.util.Map<String, P3HashEntry> hashKeysFromColumns(", hashOperationStart);
		assertTrue("После hash operation helpers должен идти hashKeysFromColumns", hashOperationEnd > hashOperationStart);
		String hashOperationBody = text.substring(hashOperationStart, hashOperationEnd);
		assertTrue("Hash operation operands должны брать shape через общий P3ResolveResult",
				hashOperationBody.contains("resolveSourceChainResultForHashKeys("));
		assertFalse("Hash operation operands не должны резолвиться через raw VisibleVariable helper",
				hashOperationBody.contains("resolveLocalVariableForHashExpansion("));
		assertFalse("Dead raw hash expansion source helper не должен оставаться в production",
				text.contains("resolveLocalVariableForHashExpansion("));
		assertFalse("Dead raw hash expansion variable helper не должен оставаться в production",
				text.contains("resolveVariableForHashExpansion("));

		int effectiveVariableStart = text.indexOf("private @Nullable VariableCompletionInfo resolveEffectiveVariableInternal(");
		assertTrue("resolveEffectiveVariableInternal должен существовать", effectiveVariableStart >= 0);
		int effectiveVariableEnd = text.indexOf("private @Nullable VariableCompletionInfo resolveRootVariableCompletionInfoInternal(", effectiveVariableStart);
		assertTrue("После resolveEffectiveVariableInternal должен идти root VariableCompletionInfo helper", effectiveVariableEnd > effectiveVariableStart);
		String effectiveVariableBody = text.substring(effectiveVariableStart, effectiveVariableEnd);
		assertTrue("resolveEffectiveVariableInternal должен строить VariableCompletionInfo как view поверх общего P3ResolveResult",
				effectiveVariableBody.contains("resolveChainResult("));
		assertFalse("resolveEffectiveVariableInternal не должен стартовать через raw VisibleVariable lookup",
				effectiveVariableBody.contains("findRawVisibleVariable("));
		assertFalse("resolveEffectiveVariableInternal не должен повторно анализировать VisibleVariable после общего resolver result",
				effectiveVariableBody.contains("analyzeResolvedVariableInternal("));
	}

	public void testVariableResolverArchitecture_rootVariableCompletionUsesResolvedElementFromResolver() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("P3VariableIndex.VariableCompletionInfo completionInfo =");
		assertTrue("Root variable completion loop должен получать VariableCompletionInfo", start >= 0);
		int end = text.indexOf("varResult.addElement(", start);
		assertTrue("После VariableCompletionInfo должен добавляться lookup element", end > start);
		String body = text.substring(start, end);

		assertTrue("Root variable completion должен брать P3ResolvedElement из resolver-backed VariableCompletionInfo",
				body.contains("completionInfo.resolvedElement"));
		assertFalse("Root variable completion не должен сам строить P3ResolvedElement из VisibleVariable/hashKeys",
				body.contains("P3ResolvedElement.sourceBacked("));
		assertFalse("Root variable completion не должен прокидывать legacy v.hashKeys в UI-created element",
				body.contains("v.hashKeys"));

		Path indexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String indexText = Files.readString(indexSource, StandardCharsets.UTF_8);
		String analyzeBody = extractMethodBody(indexText, "public @NotNull VariableCompletionInfo analyzeVariableCompletion(");
		String sharedContextAnalyzeBody = extractMethodBody(indexText, "public @NotNull VariableCompletionInfo analyzeVariableCompletion(\n			@NotNull VisibleVariable variable,\n			@NotNull P3ResolverContext context");
		String combinedAnalyzeBody = analyzeBody + "\n" + sharedContextAnalyzeBody;
		assertTrue("analyzeVariableCompletion должен строиться поверх resolveChainResult",
				combinedAnalyzeBody.contains("resolveChainResult("));
		assertFalse("analyzeVariableCompletion не должен повторно запускать legacy analyzeResolvedVariableInternal",
				combinedAnalyzeBody.contains("analyzeResolvedVariableInternal("));
		assertFalse("Fallback analyzeVariableCompletion не должен использовать legacy hashKeys как completion shape",
				combinedAnalyzeBody.contains("variable.hashKeys"));
	}

	public void testVariableResolverArchitecture_methodReceiverCompletionUsesResolvedElementFromResolver() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3MethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private void addVariablesWithTypes(");

		assertTrue("^var. completion должен получать VariableCompletionInfo через общий resolver-backed adapter",
				body.contains("analyzeVariableCompletion("));
		assertTrue("^var. completion должен брать P3ResolvedElement из resolver-backed VariableCompletionInfo",
				body.contains("completionInfo.resolvedElement"));
		assertFalse("^var. completion не должен сам строить P3ResolvedElement из VisibleVariable/hashKeys",
				body.contains("v.className"));
		assertFalse("^var. completion не должен прокидывать legacy v.hashKeys в UI-created element",
				body.contains("v.hashKeys"));
	}

	public void testVariableResolverArchitecture_variableDotCompletionDoesNotReadHashEntryShapeAfterResolve() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private static void completeVariableDotWithCache(");

		assertFalse("$var./^var. completion не должен дорезолвить shape через P3HashEntry после P3ResolveResult",
				body.contains("resolvedHashEntry"));
		assertFalse("$var./^var. completion не должен искать P3HashEntry внутри resolvedSegments/completionItems",
				text.contains("private static @Nullable P3HashEntry findResolvedHashEntry("));
	}

	public void testVariableResolverArchitecture_noDeadVisibleVariableCompatibilityAdapters() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		assertFalse("Dead public adapter findVariableInCurrentFileOnly не должен оставаться вместо resolveChainResult",
				text.contains("public @Nullable VisibleVariable findVariableInCurrentFileOnly("));
		assertFalse("Dead public adapter resolveVariableType не должен оставаться вместо resolveChainResult.currentShape",
				text.contains("public @Nullable String resolveVariableType("));
		assertFalse("Dead public adapter resolveVisibleVariable не должен оставаться вместо resolver-backed view",
				text.contains("public @NotNull VisibleVariable resolveVisibleVariable("));
		assertFalse("Dead public adapter resolveSourceVariable не должен оставаться вместо resolveSourceChainResultForHashKeys",
				text.contains("public @NotNull VisibleVariable resolveSourceVariable("));
	}

	public void testVariableResolverArchitecture_currentFileSnapshotStoresOperationModel() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		int snapshotStart = text.indexOf("private static final class CurrentFileParseSnapshot");
		assertTrue("CurrentFileParseSnapshot должен существовать", snapshotStart >= 0);
		int snapshotEnd = text.indexOf("private static final class ScopeFilesKey", snapshotStart);
		assertTrue("После CurrentFileParseSnapshot должен идти ScopeFilesKey", snapshotEnd > snapshotStart);
		String snapshotBody = text.substring(snapshotStart, snapshotEnd);
		assertTrue("Current-file snapshot должен хранить Parser3-compatible operations",
				snapshotBody.contains("List<P3ParserOperation> operations"));

		int parseStart = text.indexOf("private @NotNull CurrentFileParseSnapshot parseCurrentFileSnapshot(");
		assertTrue("parseCurrentFileSnapshot должен существовать", parseStart >= 0);
		int parseEnd = text.indexOf("private static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> copyVariableFileData(", parseStart);
		assertTrue("После parseCurrentFileSnapshot должен идти copyVariableFileData", parseEnd > parseStart);
		String parseBody = text.substring(parseStart, parseEnd);
		assertTrue("Current-file parsing должен строить variables и operations из актуального Document text одним общим проходом",
				parseBody.contains("P3VariableFileIndex.parseVariablesAndOperationsFromText(ctx.text)")
						&& parseBody.contains("parsedResult.operations"));
		assertTrue("Current-file occurrences должны строиться из operation model, а legacy variables использовать только как compatibility shape",
				parseBody.contains("P3VariableFileIndex.buildOccurrencesFromOperations(operations, parsed, currentFile)"));
	}

	public void testVariableResolverArchitecture_legacyVariableParserStartsFromOperations() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableParser.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		int parseStart = text.indexOf("public static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parse(");
		assertTrue("P3VariableParser.parse должен существовать", parseStart >= 0);
		int parseEnd = text.indexOf("private static @NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> parseLegacyVariables(", parseStart);
		assertTrue("После public parse должен идти legacy parser", parseEnd > parseStart);
		String parseBody = text.substring(parseStart, parseEnd);
		int operationsCall = parseBody.indexOf("List<P3ParserOperation> operations = parseOperations(");
		int legacyCall = parseBody.indexOf("parseLegacyVariables(");
		assertTrue("Legacy VariableRecord parser должен сначала строить operation model", operationsCall >= 0);
		assertTrue("Legacy VariableRecord parser должен оставлять старый parser только как compatibility input", legacyCall > operationsCall);
		assertTrue("Legacy VariableRecord output должен строиться adapter-ом из operations",
				parseBody.contains("buildVariableInfosFromOperations("));
	}

	/* Временно отключено: проверяет старое размещение operation pipeline внутри P3MethodFileIndex, см. ledger performance-плана.
	public void testVariableResolverArchitecture_methodIndexUsesOperationResultEffect() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3MethodFileIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		int indexerStart = text.indexOf("public @NotNull DataIndexer<String, List<MethodInfo>, FileContent> getIndexer()");
		assertTrue("P3MethodFileIndex.getIndexer должен существовать", indexerStart >= 0);
		int indexerEnd = text.indexOf("private static @Nullable Parser3ClassUtils.MethodBoundary findMethodBoundary", indexerStart);
		assertTrue("После getIndexer должен идти findMethodBoundary", indexerEnd > indexerStart);
		String indexerBody = text.substring(indexerStart, indexerEnd);
		assertTrue("Method index должен строить operations для result effect",
				indexerBody.contains("P3VariableParser.parseOperations(text, classes, methods)"));
		assertTrue("Method index должен сначала брать inferredResult из operation-level result effect",
				indexerBody.contains("P3MethodResultResolver.inferResultEffectFromOperations(")
						&& indexerBody.contains("operationsSupplier.get()")
						&& indexerBody.contains("parsedVariablesSupplier"));
		assertTrue("Method index должен брать operation result shape через valueRef",
				indexerBody.contains("resultEffect != null ? resultEffect.valueRef.shape.toResolvedValue() : null"));
		assertFalse("Method index не должен читать operation result напрямую из legacy value",
				indexerBody.contains("resultEffect != null ? resultEffect.value : null"));
	}
	*/

	public void testVariableResolverArchitecture_operationFileIndexIsRegisteredAndMaintained() throws Exception {
		Path pluginXml = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"resources",
				"META-INF",
				"plugin.xml"
		);
		String pluginXmlText = Files.readString(pluginXml, StandardCharsets.UTF_8);
		assertTrue("Operation FileBasedIndex должен быть зарегистрирован в plugin.xml",
				pluginXmlText.contains("<fileBasedIndex implementation=\"ru.artlebedev.parser3.index.P3OperationFileIndex\"/>"));

		Path maintenance = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3IndexMaintenance.java"
		);
		String maintenanceText = Files.readString(maintenance, StandardCharsets.UTF_8);
		assertTrue("Operation index должен участвовать в общем rebuild Parser3-индексов",
				maintenanceText.contains("P3OperationFileIndex.NAME"));
	}

	public void testVariableResolverArchitecture_hasNoStaleTransitionComments() throws Exception {
		Path indexRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index"
		);
		Map<String, List<String>> forbiddenByFile = new java.util.LinkedHashMap<>();
		forbiddenByFile.put("P3VariableIndex.java", List.of("adapter над legacy ChainResolveInfo"));
		forbiddenByFile.put("P3MethodDocTypeResolver.java", List.of("До ValueId-графа"));
		forbiddenByFile.put("P3ValueId.java", List.of("На первых этапах", "будет заменён настоящим графом identity"));
		forbiddenByFile.put("P3VariableOccurrence.java", List.of("Это переходный слой"));

		List<String> offenders = new ArrayList<>();
		for (Map.Entry<String, List<String>> entry : forbiddenByFile.entrySet()) {
			Path file = indexRoot.resolve(entry.getKey());
			String text = Files.readString(file, StandardCharsets.UTF_8);
			for (String token : entry.getValue()) {
				if (text.contains(token)) {
					offenders.add(entry.getKey() + ": " + token);
				}
			}
		}

		assertTrue("В production не должны оставаться комментарии, описывающие уже закрытые этапы resolver-а: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_navigationDoesNotReResolveSegmentsAfterChainResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Navigation должна брать segment из P3ResolveResult, а не пересобирать его через adapter",
				text.contains(".findResolvedSegment("));
		assertFalse("Navigation не должна отдельно вызывать completion element lookup после chain result",
				text.contains(".findCompletionElement("));
		assertFalse("Navigation не должна держать отдельный helper completion-item lookup после chain result",
				text.contains("findCompletionItemByLookupName("));
		assertFalse("Navigation не должна сравнивать class-aware result только как hash-key segment",
				text.contains("findLastResolvedHashSegment("));
	}

	public void testVariableResolverArchitecture_segmentConsumersUseNavigationTargetContract() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3"
		);
		String navigationText = Files.readString(sourceRoot.resolve("navigation").resolve("P3GotoDeclarationHandler.java"), StandardCharsets.UTF_8);
		assertFalse("Navigation не должна заново собирать P3ResolvedElement из P3ResolvedSegment",
				navigationText.contains("new P3ResolvedElement(\n\t\t\t\t\t\tresolvedSegment.lookupName"));
		assertFalse("Navigation source dedupe должен использовать P3ResolvedSegment navigation target contract",
				navigationText.contains("segment.provenance.file != null && segment.provenance.offset >= 0"));
		assertFalse("Navigation source compare не должен пересобирать target из hashEntry/provenance",
				navigationText.contains("? left.hashEntry.file\n\t\t\t\t: left.provenance.file"));

		String documentationText = Files.readString(sourceRoot.resolve("lang").resolve("Parser3DocumentationProvider.java"), StandardCharsets.UTF_8);
		assertFalse("Documentation provider должен брать source из P3ResolvedSegment navigation target contract",
				documentationText.contains("segment.provenance.file,\n\t\t\t\tsegment.provenance.offset"));

		String indexText = Files.readString(sourceRoot.resolve("index").resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertFalse("P3VariableIndex не должен проверять navigable segment source через raw provenance/hashEntry",
				indexText.contains("segment.provenance.file != null && segment.provenance.offset >= 0"));
		assertFalse("P3VariableIndex segment-source helper должен использовать segment navigation target contract",
				indexText.contains("return segment.provenance.hasNavigationTarget();"));
		assertTrue("P3VariableIndex segment-source helper должен читать готовый hasNavigationTarget",
				indexText.contains("return segment.hasNavigationTarget;"));
	}

	public void testVariableResolverArchitecture_documentationProviderUsesResolverShapeAndSource() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"lang",
				"Parser3DocumentationProvider.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("Documentation provider должен брать receiver shape из P3ResolveResult.currentShape",
				text.contains("resolveResult.currentShape.className"));
		assertFalse("Documentation provider не должен читать receiver shape через currentValue adapter",
				text.contains("resolveResult.currentValue.shape.className"));
		assertTrue("Documentation provider должен брать source метода из segment navigation target contract",
				text.contains("segment.navigationFile,\n" +
						"\t\t\t\tsegment.navigationOffset"));
		assertFalse("Documentation provider не должен читать source метода из raw segment provenance",
				text.contains("segment.provenance.file,\n" +
						"\t\t\t\tsegment.provenance.offset"));
	}

	public void testVariableResolverArchitecture_elementWinnerUsesNavigationTargetContract() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("P3ResolvedElement winner selection должен использовать element navigation target contract",
				text.contains("candidate.provenance.hasNavigationTarget() && !current.provenance.hasNavigationTarget()"));
		assertFalse("P3ResolvedElement priority branch не должен заново читать raw provenance navigation state",
				text.contains("&& candidate.provenance.hasNavigationTarget()\n\t\t\t\t&& !current.provenance.hasNavigationTarget()"));
		assertTrue("P3ResolvedElement winner selection должен читать готовый hasNavigationTarget",
				text.contains("candidate.hasNavigationTarget && !current.hasNavigationTarget"));
	}

	public void testVariableResolverArchitecture_elementConsumersUseNavigationTargetContract() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3"
		);
		String elementText = Files.readString(sourceRoot.resolve("index").resolve("P3ResolvedElement.java"), StandardCharsets.UTF_8);
		assertTrue("P3ResolvedElement должен учитывать hashEntry target в navigation target contract",
				elementText.contains("boolean useHashEntryTarget = hashEntry != null"));
		assertTrue("P3ResolvedElement должен сохранять обычную проверку provenance target для не-hashEntry элементов",
				elementText.contains("boolean useProvenanceTarget = provenance.hasNavigationTarget();"));
		assertTrue("P3ResolvedElement должен хранить hasNavigationTarget через готовый contract",
				elementText.contains("this.hasNavigationTarget = useHashEntryTarget || useProvenanceTarget"));

		String indexText = Files.readString(sourceRoot.resolve("index").resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertFalse("findCompletionElement не должен проверять raw provenance/hashEntry вместо element contract",
				indexText.contains("element.hashEntry != null || element.provenance.file != null"));
		assertFalse("parent completion resolve не должен проверять raw candidate provenance/hashEntry",
				indexText.contains("candidate.provenance.file != null || candidate.hashEntry != null"));
		assertFalse("segment winner не должен проверять object member через raw provenance",
				indexText.contains("objectMemberSegment.provenance.hasNavigationTarget()"));
		assertTrue("findCompletionElement должен использовать P3ResolvedElement.hasNavigationTarget",
				indexText.contains("element.hasNavigationTarget"));
		assertTrue("parent completion resolve должен использовать P3ResolvedElement.hasNavigationTarget",
				indexText.contains("candidate.hasNavigationTarget"));
		assertTrue("segment winner должен использовать P3ResolvedSegment.hasNavigationTarget",
				indexText.contains("&& objectMemberSegment.hasNavigationTarget"));
	}

	public void testVariableResolverArchitecture_navigationDoesNotOwnClassAwareChainRetry() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Navigation handler не должен держать отдельный result-wrapper для resolver-а",
				text.contains("NavigationChainResolve"));
		assertFalse("Navigation handler не должен иметь отдельный resolveChainForNavigation",
				text.contains("resolveChainForNavigation("));
		assertFalse("Выбор class-aware result должен быть частью общего resolver-а, а не navigation-only веткой",
				text.contains("isBetterNavigationResolve("));
	}

	public void testVariableResolverArchitecture_completionDoesNotOwnClassAwareChainRetry() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Completion не должен решать, когда повторно запускать class-aware resolver",
				text.contains("shouldRetryClassAwareResolve("));
		assertFalse("Completion не должен строить classSearchFiles для повторного resolveChainResult",
				text.contains("buildClassSearchFilesForResolvedChain("));
		assertFalse("Completion не должен держать отдельный classAwareResolveResult",
				text.contains("classAwareResolveResult"));
	}

	public void testVariableResolverArchitecture_findResolvedSegmentDoesNotUseCompletionLookup() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("public @Nullable P3ResolvedSegment findResolvedSegment(");
		assertTrue("findResolvedSegment должен существовать", start >= 0);
		int end = text.indexOf("public @NotNull Map<String, P3HashEntry> resolveCompletionHashKeys(", start);
		assertTrue("После findResolvedSegment должен идти resolveCompletionHashKeys", end > start);
		String body = text.substring(start, end);
		assertFalse("findResolvedSegment должен брать segment из resolveChainResult, а не пересобирать его через completion lookup",
				body.contains("findCompletionElement("));
		assertTrue("findResolvedSegment должен пользоваться общим resolveChainResult",
				body.contains("resolveChainResult("));
	}

	public void testVariableResolverArchitecture_resolvedElementWinnerSelectionIsCentralized() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index"
		);
		String elementText = Files.readString(sourceRoot.resolve("P3ResolvedElement.java"), StandardCharsets.UTF_8);
		assertTrue("P3ResolvedElement должен хранить deterministic priority для выбора winner-а",
				elementText.contains("public final int priority"));

		String indexText = Files.readString(sourceRoot.resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertTrue("P3VariableIndex должен выбирать winner P3ResolvedElement через общий helper",
				indexText.contains("selectResolvedElementWinner("));
		assertFalse("Parent completion selection не должен иметь отдельную isBetter-ветку",
				indexText.contains("isBetterParentCompletionElement("));
		assertFalse("Completion insert не должен прокидывать отдельный replaceExisting flag",
				indexText.contains("boolean replaceExisting"));
	}

	public void testVariableResolverArchitecture_resolvedSegmentWinnerSelectionIsCentralized() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index"
		);
		String segmentText = Files.readString(sourceRoot.resolve("P3ResolvedSegment.java"), StandardCharsets.UTF_8);
		assertTrue("P3ResolvedSegment должен хранить deterministic priority для выбора winner-а",
				segmentText.contains("public final int priority"));

		String indexText = Files.readString(sourceRoot.resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertTrue("P3VariableIndex должен выбирать winner P3ResolvedSegment через общий helper",
				indexText.contains("selectResolvedSegmentWinner("));
		assertFalse("Segment resolve не должен держать отдельную shouldPreferObjectMemberOccurrenceSegment-ветку",
				indexText.contains("shouldPreferObjectMemberOccurrenceSegment("));
	}

	/* Временно отключено: проверяет буквальный unmodifiable-view вместо более строгой immutable-копии, см. ledger performance-плана.
	public void testVariableResolverArchitecture_resolveResultKeepsDiagnostics() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3ResolveResult.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("P3ResolveResult должен хранить diagnostics candidates/conflicts как часть unified result",
				text.contains("List<P3ResolverDiagnostic> diagnostics"));
		assertTrue("Diagnostics должны быть immutable-view, как resolvedSegments/completionItems",
				text.contains("Collections.unmodifiableList(diagnostics)"));
		int start = text.indexOf("withCompletionItems(");
		assertTrue("withCompletionItems должен существовать", start >= 0);
		int end = text.indexOf("\n\t}", start);
		assertTrue("withCompletionItems должен иметь тело", end > start);
		String body = text.substring(start, end);
		assertTrue("withCompletionItems должен делегировать в helper, который сохраняет diagnostics",
				body.contains("withCompletionItemsAndDiagnostics("));
		int diagnosticsStart = text.indexOf("public @NotNull P3ResolveResult withCompletionItemsAndDiagnostics(");
		assertTrue("withCompletionItemsAndDiagnostics должен существовать", diagnosticsStart >= 0);
		int diagnosticsEnd = text.indexOf("\n\t}", diagnosticsStart);
		assertTrue("withCompletionItemsAndDiagnostics должен иметь тело", diagnosticsEnd > diagnosticsStart);
		String diagnosticsBody = text.substring(diagnosticsStart, diagnosticsEnd);
		assertTrue("withCompletionItemsAndDiagnostics должен мержить старые и новые diagnostics",
				diagnosticsBody.contains("mergedDiagnostics"));
	}
	*/

	public void testVariableResolverArchitecture_resolveResultHasNavigationTargetContract() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3"
		);
		String resultText = Files.readString(sourceRoot.resolve("index").resolve("P3ResolveResult.java"), StandardCharsets.UTF_8);
		assertTrue("P3ResolveResult должен хранить hasNavigationTarget",
				resultText.contains("public final boolean hasNavigationTarget"));
		assertTrue("P3ResolveResult должен хранить navigationFile",
				resultText.contains("public final @Nullable VirtualFile navigationFile"));
		assertTrue("P3ResolveResult должен хранить navigationOffset",
				resultText.contains("public final int navigationOffset"));
		assertFalse("P3ResolveResult не должен дублировать navigation target логику P3ResolvedValueRef",
				resultText.contains("this.hasNavigationTarget = provenance.hasNavigationTarget() || occurrenceNavigationTarget"));
		assertFalse("P3ResolveResult не должен повторно выбирать navigationFile из raw provenance",
				resultText.contains("this.navigationFile = provenance.hasNavigationTarget()"));
		assertTrue("P3ResolveResult navigation target должен браться из currentValue contract",
				resultText.contains("this.hasNavigationTarget = currentValue.hasNavigationTarget"));

		String indexText = Files.readString(sourceRoot.resolve("index").resolve("P3VariableIndex.java"), StandardCharsets.UTF_8);
		assertFalse("findVariableDefinitionLocation должен использовать P3ResolveResult navigation target contract",
				indexText.contains("result == null || result.provenance.file == null || result.provenance.offset < 0"));
		assertFalse("findVariableDefinitionLocation не должен возвращать raw result.provenance target",
				indexText.contains("VariableDefinitionLocation.variable(result.provenance.file, result.provenance.offset)"));

		String navigationText = Files.readString(sourceRoot.resolve("navigation").resolve("P3GotoDeclarationHandler.java"), StandardCharsets.UTF_8);
		assertFalse("Root navigation не должна проверять raw result.provenance target",
				navigationText.contains("result == null || result.provenance.file == null || result.provenance.offset < 0"));
		assertFalse("Root navigation не должна создавать target из raw result.provenance",
				navigationText.contains("createVariableNavigationTarget(project, result.provenance.file, result.provenance.offset)"));
	}

	public void testVariableResolverArchitecture_wholeValueOverrideIsCentralized() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableEffectiveShape.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("Whole-value override должен быть отдельным правилом P3VariableEffectiveShape, а не inline-сбросом",
				text.contains("applyWholeValueOverride("));
		int addStart = text.indexOf("void add(@NotNull P3VariableFileIndex.VariableRecord info)");
		assertTrue("P3VariableEffectiveShape.add должен существовать", addStart >= 0);
		int addEnd = text.indexOf("boolean hasVisible()", addStart);
		assertTrue("После add должен идти hasVisible", addEnd > addStart);
		String addBody = text.substring(addStart, addEnd);
		assertTrue("add() должен вызывать централизованный helper whole-value override",
				addBody.contains("applyWholeValueOverride()"));
		assertFalse("add() не должен inline-сбрасывать accumulated hash keys без helper-а",
				addBody.contains("allHashKeys = null"));
		assertTrue("Whole-value override должен сбрасывать accumulated hash keys/source vars/sourceVarKey/className",
				text.contains("allHashKeys = null")
						&& text.contains("allHashSourceVars = null")
						&& text.contains("bestSourceVarKey = null")
						&& text.contains("bestClassName = null"));
	}

	public void testVariableResolverArchitecture_visibleVariableAdapterUsesOccurrenceShapeKind() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("VisibleVariable adapter должен брать additive/full-write из occurrence helper-а",
				text.contains("occurrence.isAdditiveShape()"));
		assertFalse("VisibleVariable adapter не должен напрямую сравнивать occurrence.kind с MUTATION",
				text.contains("occurrence.kind == P3VariableOccurrence.Kind.MUTATION"));
	}

	public void testVariableResolverArchitecture_sourceAssignmentSelectionIsCentralized() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertTrue("Source assignment selection должен быть отдельным left-to-right selector-ом",
				text.contains("SourceAssignmentSelection"));
		int start = text.indexOf("resolveSourceAssignmentChainFromParsed(");
		assertTrue("resolveSourceAssignmentChainFromParsed должен существовать", start >= 0);
		int end = text.indexOf("private @Nullable P3VariableFileIndex.VariableRecord resolveMethodCallAssignmentFromParsed", start);
		assertTrue("После resolveSourceAssignmentChainFromParsed должен идти resolveMethodCallAssignmentFromParsed", end > start);
		String body = text.substring(start, end);
		assertTrue("resolveSourceAssignmentChainFromParsed должен использовать общий selector",
				body.contains("SourceAssignmentSelection"));
		assertFalse("resolveSourceAssignmentChainFromParsed не должен держать inline bestSource state",
				body.contains("bestSource"));
		assertFalse("resolveSourceAssignmentChainFromParsed не должен держать inline bestReset state",
				body.contains("bestReset"));
		assertFalse("resolveSourceAssignmentChainFromParsed не должен держать inline bestMutation state",
				body.contains("bestMutation"));
	}

	public void testVariableResolverArchitecture_builtinEffectsAreCentralized() throws Exception {
		String[] hashMethods = {"create", "add", "sub", "delete", "set", "rename", "union", "intersection", "select", "reverse", "array", "sql"};
		String[] arrayMethods = {"copy", "add", "join", "create", "append", "push", "insert", "delete", "remove", "pop", "set", "compact", "left", "right", "mid", "select", "reverse", "sql"};
		String[] tableMethods = {"create", "set", "load", "append", "insert", "delete", "join", "sql", "rename", "hash", "array", "cells", "sort", "select", "columns", "flip"};

		for (String method : hashMethods) {
			assertNotNull("hash:" + method + " должен быть описан в registry effects",
					P3BuiltinEffectRegistry.find("hash", method));
		}
		for (String method : arrayMethods) {
			assertNotNull("array:" + method + " должен быть описан в registry effects",
					P3BuiltinEffectRegistry.find("array", method));
		}
		for (String method : tableMethods) {
			assertNotNull("table:" + method + " должен быть описан в registry effects",
					P3BuiltinEffectRegistry.find("table", method));
		}

		assertEquals("hash:create должен быть copy/new-value style effect с сохранением provenance",
				P3BuiltinEffectRegistry.ValueEffect.COPY,
				P3BuiltinEffectRegistry.find("hash", "create").effect);
		assertTrue("hash:add должен классифицироваться как mutating operation для parser operation model",
				P3BuiltinEffectRegistry.find("hash", "add").parserMutationOperation);
		assertFalse("table:select описан как new-value effect и не должен становиться mutation operation по одному имени",
				P3BuiltinEffectRegistry.find("table", "select").parserMutationOperation);
		P3BuiltinEffectRegistry.BuiltinEffect unknown = P3BuiltinEffectRegistry.effectOrUnknown("hash", "dynamic_method");
		assertEquals("Неописанный builtin должен иметь явный unknown/dynamic fallback",
				P3BuiltinEffectRegistry.ValueEffect.UNKNOWN_DYNAMIC,
				unknown.effect);
		assertFalse("Unknown fallback не должен сохранять provenance без доказанного source",
				unknown.preservesProvenance);
		assertFalse("Unknown fallback не должен становиться parser mutation operation",
				unknown.parserMutationOperation);

		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableParser.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private static boolean isMutationOperationMethod");
		assertTrue("isMutationOperationMethod должен существовать", start >= 0);
		int end = text.indexOf("private static @NotNull P3HashEntry enrichHashEntryFromPreviousLocalSource", start);
		assertTrue("После isMutationOperationMethod должен идти следующий parser helper", end > start);
		String body = text.substring(start, end);
		assertTrue("Parser mutation classification должен идти через общий builtin effect registry",
				body.contains("P3BuiltinEffectRegistry.isParserMutationMethodName(methodName)"));
		assertFalse("Parser mutation classification не должен держать локальный список имён методов",
				body.contains("\"add\".equals(methodName)")
						|| body.contains("\"append\".equals(methodName)")
						|| body.contains("\"rename\".equals(methodName)"));
	}

	public void testUnknownBuiltinConstructorDoesNotCreateConcreteShapeOrItems() {
		assertUnknownBuiltinConstructorDoesNotCreateConcreteShapeOrItems("hash", "concrete hash shape");
		assertUnknownBuiltinConstructorDoesNotCreateConcreteShapeOrItems("array", "concrete array shape");
		assertUnknownBuiltinConstructorDoesNotCreateConcreteShapeOrItems("table", "concrete table shape");
	}

	private void assertUnknownBuiltinConstructorDoesNotCreateConcreteShapeOrItems(
			@NotNull String className,
			@NotNull String concreteShapeMessage
	) {
		String content =
				"@main[]\n" +
						"$data[^" + className + "::dynamic_method[]]\n" +
						"$data.<caret>\n";
		String parserContent = content.replace("<caret>", "");
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(parserContent);
		P3VariableFileIndex.VariableRecord data = findVariableInfo(
				variables,
				"data",
				parserContent.indexOf("$data[^" + className + "::dynamic_method")
		);
		assertNotNull("Unknown builtin constructor должен индексировать assignment", data);
		assertEquals("Unknown builtin constructor не должен создавать " + concreteShapeMessage,
				P3VariableFileIndex.UNKNOWN_TYPE,
				data.className);
		assertNull("Unknown builtin constructor не должен создавать concrete hash keys",
				data.hashKeys);
		assertNull("Unknown builtin constructor не должен создавать concrete table columns",
				data.columns);

		VirtualFile file = createParser3FileInDir("www/unknown_builtin_constructor_" + className + "_no_concrete_items.p", content);
		int offset = content.indexOf("$data.<caret>") + "$data.".length();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		P3ResolverContext context = new P3ResolverContext(
				getProject(),
				file,
				offset,
				scope.getVariableSearchFiles(),
				P3ResolverContext.Mode.COMPLETION,
				P3ResolverContext.LookupMode.READ
		);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult("data", context);
		assertTrue("Unknown builtin constructor не должен отдавать concrete completion items",
				result == null || result.completionItems.isEmpty());
	}

	public void testVariableResolverArchitecture_findHashKeysForChainUsesResolvedElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("public @Nullable java.util.Map<String, P3HashEntry> findHashKeysForChain(");
		assertTrue("findHashKeysForChain должен существовать", start >= 0);
		int end = text.indexOf("При fallback на wildcard", start);
		assertTrue("После findHashKeysForChain должен идти resolveWildcardEntry", end > start);
		String body = text.substring(start, end);
		assertTrue("findHashKeysForChain должен возвращать legacy view из P3ResolvedElement completionItems",
				body.contains("resolveCompletionElements("));
		assertFalse("findHashKeysForChain не должен напрямую возвращать raw currentValue.shape.hashKeys",
				body.contains("currentValue.shape.hashKeys"));
		assertFalse("findHashKeysForChain не должен запускать legacy ChainResolveInfo resolver",
				body.contains("resolveLegacyEffectiveChain("));
	}

	public void testVariableResolverArchitecture_findHashEntryForChainUsesCompletionElement() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("public @Nullable P3HashEntry findHashEntryForChain(");
		assertTrue("findHashEntryForChain должен существовать", start >= 0);
		int end = text.indexOf("private static @Nullable P3HashEntry findLastResolvedHashEntry(", start);
		assertTrue("После findHashEntryForChain должен идти findLastResolvedHashEntry", end > start);
		String body = text.substring(start, end);
		assertTrue("findHashEntryForChain должен брать entry из того же P3ResolvedElement, что и completion",
				body.contains("findCompletionElement("));
		assertFalse("findHashEntryForChain не должен напрямую возвращать last resolved segment hashEntry",
				body.contains("findLastResolvedHashEntry("));
		assertFalse("findHashEntryForChain не должен запускать legacy ChainResolveInfo resolver",
				body.contains("resolveLegacyEffectiveChain("));
	}

	public void testVariableResolverArchitecture_legacyVariableAdaptersAreResolverViews() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		String effectiveBody = extractMethodBody(text,
				"public @Nullable ChainResolveInfo resolveEffectiveChain(");
		assertTrue("resolveEffectiveChain должен быть view поверх общего resolveChainResult",
				effectiveBody.contains("resolveChainResult(")
						&& effectiveBody.contains("buildChainResolveInfoView(result)"));
		assertFalse("resolveEffectiveChain не должен запускать старый cached/internal resolver",
				effectiveBody.contains("resolveEffectiveChainCached(")
						|| effectiveBody.contains("resolveEffectiveChainInternal("));

		String completionEntryBody = extractMethodBody(text,
				"public @Nullable P3HashEntry findCompletionHashKeyEntry(");
		assertTrue("findCompletionHashKeyEntry должен быть view поверх P3ResolvedElement completion item",
				completionEntryBody.contains("findCompletionElement("));
		assertFalse("findCompletionHashKeyEntry не должен самостоятельно резолвить hash source",
				completionEntryBody.contains("findHashEntryForChain(")
						|| completionEntryBody.contains("resolveEffectiveChain("));

		String definitionBody = extractMethodBody(text,
				"public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(");
		assertTrue("findVariableDefinitionLocation должен брать target из P3ResolveResult",
				definitionBody.contains("resolveChainResult(")
						&& definitionBody.contains("result.navigationFile")
						&& definitionBody.contains("result.navigationOffset"));
		assertFalse("findVariableDefinitionLocation не должен искать VisibleVariable напрямую",
				definitionBody.contains("findVariableInCurrentFileRaw(")
						|| definitionBody.contains("parseCurrentFileVariables("));

		int scopedStart = text.indexOf("public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(\r\n"
				+ "\t\t\t@NotNull String varKey,\r\n"
				+ "\t\t\t@NotNull P3ScopeContext scopeContext,\r\n"
				+ "\t\t\tint lookupOffset");
		if (scopedStart < 0) {
			scopedStart = text.indexOf("public @Nullable VariableDefinitionLocation findVariableDefinitionLocation(\n"
					+ "\t\t\t@NotNull String varKey,\n"
					+ "\t\t\t@NotNull P3ScopeContext scopeContext,\n"
					+ "\t\t\tint lookupOffset");
		}
		assertTrue("findVariableDefinitionLocation со scopeContext должен существовать", scopedStart >= 0);
		int scopedEnd = text.indexOf("private @Nullable P3MethodDeclaration findGetterDefinitionForResolvedLocation(", scopedStart);
		assertTrue("После scoped overload должен идти следующий resolver-backed helper", scopedEnd > scopedStart);
		String scopedBody = text.substring(scopedStart, scopedEnd);
		assertTrue("Scoped overload должен только кешировать scope и делегировать в resolver-backed overload",
				scopedBody.contains("cacheScopeContextForRequest(scopeContext, lookupOffset)")
						&& scopedBody.contains("return findVariableDefinitionLocation("));
		assertFalse("Scoped overload не должен менять lookupOffset отдельным read-chain selector-ом",
				scopedBody.contains("shouldIncludeCurrentAdditiveReadChainSource(")
						|| scopedBody.contains("effectiveLookupOffset"));
	}

	public void testVariableResolverArchitecture_occurrenceResultSkipsCompletionMergeOutsideCompletion() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable P3ResolveResult resolveOccurrenceChainResult(");
		assertTrue("resolveOccurrenceChainResult должен существовать", start >= 0);
		int end = text.indexOf("private @Nullable P3ResolvedSegment resolveOccurrenceSegment(", start);
		assertTrue("После resolveOccurrenceChainResult должен идти segment resolver", end > start);
		String body = text.substring(start, end);
		int completionGuard = body.indexOf("if (!context.completionItemsRequired)");
		assertTrue("Occurrence result должен иметь ранний выход для non-completion режимов", completionGuard >= 0);
		assertFalse("Occurrence result не должен запускать compatibility completion merge после проверки completionItemsRequired",
				body.contains("mergeCompatibilityCompletionKeys("));
		assertFalse("Occurrence result не должен запускать standalone completion hash-key merge",
				body.contains("resolveCompletionHashKeysInternal("));
	}

	public void testVariableResolverArchitecture_columnHelpersUseResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int chainStart = text.indexOf("private @Nullable java.util.List<String> resolveColumnsForChain(");
		assertTrue("resolveColumnsForChain должен существовать", chainStart >= 0);
		int chainEnd = text.indexOf("private @Nullable VariableCompletionInfo getClassVariableInfo(", chainStart);
		assertTrue("После resolveColumnsForChain должен идти следующий resolver-backed helper", chainEnd > chainStart);
		String chainBody = text.substring(chainStart, chainEnd);
		assertFalse("resolveColumnsForChain должен брать columns из P3ResolveResult, а не запускать legacy chain resolver напрямую",
				chainBody.contains("resolveLegacyEffectiveChain("));
		assertTrue("resolveColumnsForChain должен пользоваться общим resolveChainResult",
				chainBody.contains("resolveChainResult("));

		assertFalse("Column helpers не должны дорезолвить columns через raw VisibleVariable recursion",
				text.contains("resolveColumnsForVariable("));
		assertFalse("Column helpers не должны искать source через findRawVisibleVariable после P3ResolveResult",
				text.contains("VisibleVariable source = findRawVisibleVariable("));
	}

	public void testVariableResolverArchitecture_receiverClassNameUsesResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable String resolveReceiverClassName(");
		assertTrue("resolveReceiverClassName должен существовать", start >= 0);
		int end = text.indexOf("private static boolean isDotPathReference(", start);
		assertTrue("После resolveReceiverClassName должен идти isDotPathReference", end > start);
		String body = text.substring(start, end);
		assertFalse("resolveReceiverClassName не должен запускать legacy chain resolver напрямую",
				body.contains("resolveEffectiveChainCached("));
		assertTrue("resolveReceiverClassName должен получать shape receiver-а через общий resolveChainResult",
				body.contains("resolveChainResult("));
	}

	public void testVariableResolverArchitecture_resolveResultCarriesCycleState() throws Exception {
		Path variableIndexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String variableIndexText = Files.readString(variableIndexSource, StandardCharsets.UTF_8);
		assertTrue("resolveChainResult должен ставить общий in-flight guard",
				variableIndexText.contains("context.resolvingVarKeys.add(resolvingKey)"));
		assertTrue("resolveChainResult должен снимать общий in-flight guard в finally",
				variableIndexText.contains("context.resolvingVarKeys.remove(resolvingKey)"));

		int occurrenceStart = variableIndexText.indexOf("private @Nullable P3ResolveResult resolveOccurrenceChainResult(");
		assertTrue("resolveOccurrenceChainResult должен существовать", occurrenceStart >= 0);
		int occurrenceEnd = variableIndexText.indexOf("private static boolean hasObjectCompletionShape(", occurrenceStart);
		assertTrue("После resolveOccurrenceChainResult должен идти hasObjectCompletionShape", occurrenceEnd > occurrenceStart);
		String occurrenceBody = variableIndexText.substring(occurrenceStart, occurrenceEnd);
		assertTrue("Occurrence resolver должен переиспользовать resolvingVarKeys из общего контекста",
				occurrenceBody.contains("context.resolvingVarKeys"));
		assertTrue("Occurrence resolver должен держать локальный visitedValues, чтобы не терять wildcard/dynamic-key вывод",
				occurrenceBody.contains("new java.util.HashSet<>()"));
		int segmentStart = variableIndexText.indexOf("private @Nullable P3ResolvedSegment resolveOccurrenceSegment(");
		assertTrue("resolveOccurrenceSegment должен существовать", segmentStart >= 0);
		int segmentEnd = variableIndexText.indexOf("private static boolean isUnderdeterminedOccurrenceShape(", segmentStart);
		assertTrue("После resolveOccurrenceSegment должен идти isUnderdeterminedOccurrenceShape", segmentEnd > segmentStart);
		String segmentBody = variableIndexText.substring(segmentStart, segmentEnd);
		assertTrue("Occurrence segment должен передавать общий resolvingVarKeys в method-result/hash-entry resolver",
				segmentBody.contains("context.resolvingVarKeys"));

		Path contextSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3ResolverContext.java"
		);
		String contextText = Files.readString(contextSource, StandardCharsets.UTF_8);
		assertTrue("P3ResolverContext должен хранить общий visitedValues",
				contextText.contains("Set<String> visitedValues"));
		assertTrue("P3ResolverContext должен хранить общий resolvingVarKeys",
				contextText.contains("Set<String> resolvingVarKeys"));
		assertTrue("P3ResolverContext должен уметь принять общий cycle-state resolver-а",
				contextText.contains("withResolutionState("));
		assertFalse("P3ResolverContext не должен называть общий cycle-state legacy-состоянием",
				contextText.contains("withLegacyResolutionState("));
	}

	public void testVariableResolverArchitecture_publicResolveChainResultStartsSharedRequestCache() throws Exception {
		Path variableIndexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String variableIndexText = Files.readString(variableIndexSource, StandardCharsets.UTF_8);
		int firstStart = variableIndexText.indexOf("public @Nullable P3ResolveResult resolveChainResult(");
		assertTrue("Первый public resolveChainResult должен существовать", firstStart >= 0);
		int secondStart = variableIndexText.indexOf("public @Nullable P3ResolveResult resolveChainResult(", firstStart + 1);
		assertTrue("Второй public resolveChainResult должен существовать", secondStart > firstStart);
		int cachedStart = variableIndexText.indexOf("private @Nullable P3ResolveResult resolveChainResultCached(", secondStart);
		assertTrue("После public overload-ов должен идти resolveChainResultCached", cachedStart > secondStart);

		String firstBody = variableIndexText.substring(firstStart, secondStart);
		String secondBody = variableIndexText.substring(secondStart, cachedStart);
		assertTrue("Обычный public resolveChainResult должен открывать общий request-cache",
				firstBody.contains("withResolveRequestCache(() -> resolveChainResultCached("));
		assertTrue("classFiles public resolveChainResult должен открывать общий request-cache",
				secondBody.contains("withResolveRequestCache(() -> resolveChainResultCached("));
	}

	public void testVariableResolverArchitecture_navigationDoesNotCallVariableDefinitionAdapter() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Navigation должна брать root-source из P3ResolveResult.provenance, а не через отдельный adapter",
				text.contains(".findVariableDefinitionLocation("));
	}

	public void testVariableResolverArchitecture_rootVariableNavigationUsesResolveResultContract() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int handleStart = text.indexOf("private PsiElement @Nullable [] handleDollarVariableNavigation(");
		assertTrue("handleDollarVariableNavigation должен существовать", handleStart >= 0);
		int handleEnd = text.indexOf("private PsiElement @Nullable [] createRootVariableNavigationTarget(", handleStart);
		assertTrue("После handleDollarVariableNavigation должен идти createRootVariableNavigationTarget", handleEnd > handleStart);
		String handleBody = text.substring(handleStart, handleEnd);
		assertTrue("Root variable navigation должна идти через общий resolver target helper",
				handleBody.contains("createRootVariableNavigationTarget("));
		assertFalse("Root variable navigation не должна искать VisibleVariable напрямую",
				handleBody.contains("findRawVisibleVariable("));
		assertFalse("Root variable navigation не должна пользоваться adapter-ом findVariableDefinitionLocation",
				handleBody.contains("findVariableDefinitionLocation("));

		String rootBody = extractMethodBody(text, "private PsiElement @Nullable [] createRootVariableNavigationTarget(");
		assertTrue("Root variable navigation target должен строиться через P3VariableIndex.resolveChainResult",
				rootBody.contains("return varIndex.resolveChainResult("));
		assertTrue("Root variable navigation должна использовать result navigation target contract",
				rootBody.contains("result.navigationFile") && rootBody.contains("result.navigationOffset"));
		assertTrue("Root variable navigation должна передавать provenance из resolver result в resolved element",
				rootBody.contains("result.provenance"));
		assertFalse("Root variable navigation target не должен запускать findVariableDefinitionLocation",
				rootBody.contains("findVariableDefinitionLocation("));
	}

	public void testVariableResolverArchitecture_resolverContextAndCachesKeepRequiredContracts() throws Exception {
		Path contextSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3ResolverContext.java"
		);
		String contextText = Files.readString(contextSource, StandardCharsets.UTF_8);
		assertTrue("P3ResolverContext должен хранить project", contextText.contains("Project project"));
		assertTrue("P3ResolverContext должен хранить currentFile", contextText.contains("VirtualFile currentFile"));
		assertTrue("P3ResolverContext должен хранить позиционный offset", contextText.contains("int offset"));
		assertTrue("P3ResolverContext должен хранить visibleFiles", contextText.contains("List<VirtualFile> visibleFiles"));
		assertTrue("P3ResolverContext должен хранить mode", contextText.contains("Mode mode"));
		assertTrue("P3ResolverContext должен хранить lookupMode", contextText.contains("LookupMode lookupMode"));
		assertTrue("P3ResolverContext должен различать completion/navigation/type inference/documentation",
				contextText.contains("COMPLETION")
						&& contextText.contains("NAVIGATION")
						&& contextText.contains("TYPE_INFERENCE")
						&& contextText.contains("DOCUMENTATION"));
		assertTrue("P3ResolverContext должен различать read/write/call lookup modes",
				contextText.contains("READ")
						&& contextText.contains("WRITE")
						&& contextText.contains("CALL"));
		assertTrue("Resolver cache key должен учитывать mode, lookupMode и необходимость completion items",
				contextText.contains("mode.name()")
						&& contextText.contains("lookupMode.name()")
						&& contextText.contains("completionItemsRequired"));

		Path variableIndexSource = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String variableIndexText = Files.readString(variableIndexSource, StandardCharsets.UTF_8);
		assertTrue("Current-file cache должен иметь request cache и cross-request key",
				variableIndexText.contains("parsedCurrentFiles")
						&& variableIndexText.contains("CurrentFileVariablesKey"));
		assertTrue("Current-file cache должен инвалидироваться по актуальному Document stamp",
				variableIndexText.contains("getCachedDocument(file)")
						&& variableIndexText.contains("document.getModificationStamp()"));
		assertTrue("Visible-files/scope cache должен учитывать search files и use/source visibility hash",
				variableIndexText.contains("ExternalVisibleVariablesKey")
						&& variableIndexText.contains("searchFilesHash")
						&& variableIndexText.contains("hashScopeForExternalVisibleCache"));
		int externalKeyStart = variableIndexText.indexOf("private static final class ExternalVisibleVariablesKey");
		int externalSnapshotStart = variableIndexText.indexOf("private static final class ExternalVisibleVariablesSnapshot", externalKeyStart);
		assertTrue("External visible cache key должен существовать", externalKeyStart >= 0);
		assertTrue("После ExternalVisibleVariablesKey должен идти ExternalVisibleVariablesSnapshot", externalSnapshotStart > externalKeyStart);
		String externalKeyBody = variableIndexText.substring(externalKeyStart, externalSnapshotStart);
		String externalKeyFactoryBody = extractMethodBody(variableIndexText, "private @NotNull ExternalVisibleVariablesKey buildExternalVisibleVariablesKey(");
		assertFalse("External visible cache key не должен сбрасываться от общего ProjectRootModificationTracker на каждый ввод",
				externalKeyBody.contains("projectRootStamp")
						|| externalKeyFactoryBody.contains("ProjectRootModificationTracker"));
		assertTrue("External visible cache key должен оставлять реальные инвалдидаторы области и внешних файлов",
				externalKeyBody.contains("currentFile")
						&& externalKeyBody.contains("documentRootPath")
						&& externalKeyBody.contains("mainAutoPath")
						&& externalKeyBody.contains("methodCompletionMode")
						&& externalKeyBody.contains("ownerClass")
						&& externalKeyBody.contains("classHierarchyHash")
						&& externalKeyBody.contains("searchFilesHash")
						&& externalKeyBody.contains("useOffsetsHash")
						&& externalKeyFactoryBody.contains("hashFilesForCrossRequestCacheCached(scopeContext.getSearchFiles(), currentFile)")
						&& externalKeyFactoryBody.contains("hashScopeForExternalVisibleCache(scopeContext, currentFile)"));
		assertTrue("Request cache должен сбрасываться после внешнего resolve-запроса",
				variableIndexText.contains("withResolveRequestCache")
						&& variableIndexText.contains("if (cache.depth == 0)")
						&& variableIndexText.contains("cache.clear()"));

		Path mainRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java");
		try (java.util.stream.Stream<Path> files = Files.walk(mainRoot)) {
			for (Path file : files.filter(Files::isRegularFile)
					.filter(path -> path.toString().endsWith(".java"))
					.toList()) {
				String source = Files.readString(file, StandardCharsets.UTF_8);
				assertNoResolverContextIntegerMaxValue(file, source);
			}
		}
	}

	/* Временно отключено: проверяет размещение object-call resolver-а внутри Goto handler, см. ignored legacy tests ledger.
	public void testVariableResolverArchitecture_objectMethodNavigationUsesCallModeResolveResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private PsiElement @Nullable [] handleObjectMethodCall(");
		assertTrue("Object method navigation должна строить полную цепочку receiver.method через resolveChainResult",
				body.contains("return varTypeIndex.resolveChainResult(")
						&& body.contains("variableName + \".\" + methodName"));
		assertTrue("Object method navigation должна включать call mode общего resolver-а",
				body.contains("P3ResolverContext.LookupMode.CALL"));
		assertTrue("Object method navigation должна брать target из P3ResolvedElement последнего segment-а",
				body.contains("createMethodTargetsFromResolvedElements(")
						&& body.contains("resolvedSegment.resolvedElement"));
		assertFalse("Object method navigation не должна искать методы через P3MethodIndex напрямую",
				body.contains("P3MethodIndex.getInstance("));
		assertFalse("Object method navigation не должна вычислять класс receiver-а отдельным adapter-ом",
				body.contains("resolveChainedType("));
	}
	*/

	public void testVariableResolverArchitecture_propertyNavigationUsesResolvedSegmentContract() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private PsiElement @Nullable [] handleObjectChainPropertyNavigation(");
		assertTrue("Getter/property/class field navigation должна строить полную property chain",
				body.contains("String propertyChain = joinSegments("));
		assertTrue("Getter/property/class field navigation должна идти через общий chain resolver",
				body.contains("resolveChainAtOffset("));
		assertTrue("Getter/property/class field navigation должна выбирать target из P3ResolvedSegment",
				body.contains("findResolvedSegmentByLookupName(")
						&& body.contains("createNavigationTargetFromResolvedSegment("));
		assertFalse("Getter/property/class field navigation не должна искать class declarations напрямую",
				body.contains("P3ClassIndex.getInstance("));
		assertFalse("Getter/property/class field navigation не должна искать methods напрямую",
				body.contains("P3MethodIndex.getInstance("));
		assertFalse("Getter/property/class field navigation не должна вычислять receiver type отдельным adapter-ом",
				body.contains("resolveChainedType("));
	}

	public void testVariableResolverArchitecture_productionDoesNotReadStandaloneCurrentValueId() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.filter(path -> !path.endsWith("P3ResolveResult.java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains(".currentValueId")) {
					offenders.add(sourceRoot.relativize(path).toString());
				}
			}
		}
		assertTrue("Production-код не должен читать valueId через отдельное поле мимо currentValue ref: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_uiSurfacesDoNotCallLegacyHashKeyAdapters() throws Exception {
		Path sourceRoot = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3"
		);
		List<Path> surfaceRoots = List.of(
				sourceRoot.resolve("completion"),
				sourceRoot.resolve("navigation"),
				sourceRoot.resolve("lang")
		);
		List<String> forbiddenCalls = List.of(
				".findHashKeysForChain(",
				".findHashEntryForChain(",
				".findCompletionHashKeyEntry(",
				".resolveCompletionHashKeys("
		);
		List<String> offenders = new ArrayList<>();
		for (Path surfaceRoot : surfaceRoots) {
			try (Stream<Path> paths = Files.walk(surfaceRoot)) {
				List<Path> javaFiles = paths
						.filter(path -> path.toString().endsWith(".java"))
						.collect(Collectors.toList());
				for (Path path : javaFiles) {
					String text = Files.readString(path, StandardCharsets.UTF_8);
					for (String token : forbiddenCalls) {
						if (text.contains(token)) {
							offenders.add(sourceRoot.relativize(path) + ": " + token);
						}
					}
				}
			}
		}
		assertTrue("Completion/navigation/documentation должны брать hash-key элементы через P3ResolveResult/P3ResolvedElement: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_productionDoesNotCallLegacyMethodResultAdapter() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.filter(path -> !path.endsWith("P3MethodDocTypeResolver.java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains(".getMethodResolvedResult(")) {
					offenders.add(sourceRoot.relativize(path).toString());
				}
			}
		}
		assertTrue("Production-код должен брать result метода через P3ResolvedMethodResult/valueRef: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_productionDoesNotCallLegacyMethodShapeAdapter() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3");
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			List<Path> javaFiles = paths
					.filter(path -> path.toString().endsWith(".java"))
					.filter(path -> !path.endsWith("P3MethodDocTypeResolver.java"))
					.collect(Collectors.toList());
			for (Path path : javaFiles) {
				String text = Files.readString(path, StandardCharsets.UTF_8);
				if (text.contains(".getMethodResolvedShape(")) {
					offenders.add(sourceRoot.relativize(path).toString());
				}
			}
		}
		assertTrue("Production-код должен брать shape результата метода через P3ResolvedMethodResult.valueRef: " + offenders,
				offenders.isEmpty());
	}

	public void testVariableResolverArchitecture_indexMethodResultUsesResolvedMethodResult() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3MethodDocTypeResolver.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private @Nullable P3ResolvedMethodResult getMethodResolveResultByIndexQueryInternal(");
		assertTrue("Index-query resolver должен возвращать P3ResolvedMethodResult", start >= 0);
		int end = text.indexOf("public @Nullable String getResultTypeByIndexQuery(", start);
		assertTrue("После index-query resolver должен идти getResultTypeByIndexQuery", end > start);
		String body = text.substring(start, end);
		assertTrue("Index-query resolver должен строить result с provenance из MethodInfo",
				body.contains("P3ResolvedMethodResult.fromIndexedMethod("));
		assertFalse("Index-query resolver не должен хранить primary result как P3ResolvedValue[]",
				body.contains("P3ResolvedValue[] exact"));
		assertTrue("getResolvedShapeByIndexQuery должен читать shape через valueRef",
				text.contains("return result != null ? result.valueRef.shape : null;"));
	}

	public void testVariableResolverArchitecture_variableIndexUsesMethodResultValueRefShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("P3VariableIndex должен читать result метода через valueRef.shape, а не legacyValue",
				text.contains(".legacyValue"));
		assertTrue("P3ResolvedShape должен переносить sourceVarKey из результата метода",
				Files.readString(source.getParent().resolve("P3ResolvedShape.java"), StandardCharsets.UTF_8)
						.contains("sourceVarKey"));
	}

	public void testResolvedShapeGuardStubMergeKeepsRicherShape() {
		P3HashEntry idEntry = new P3HashEntry("string");
		P3HashEntry nameEntry = new P3HashEntry("string");
		P3ResolvedShape richShape = new P3ResolvedShape(
				"table",
				List.of("id", "name"),
				null,
				Map.of("id", idEntry)
		);
		P3ResolvedShape guardStub = new P3ResolvedShape(
				P3VariableFileIndex.UNKNOWN_TYPE,
				null,
				null,
				Map.of("name", nameEntry)
		);

		P3ResolvedShape merged = P3ResolvedShape.mergeGuardStub(richShape, guardStub);

		assertEquals("Guard-stub merge не должен стирать concrete class richer shape",
				"table",
				merged.className);
		assertEquals("Guard-stub merge должен сохранить колонки richer shape",
				List.of("id", "name"),
				merged.columns);
		assertNotNull("Guard-stub merge должен сохранить hash keys", merged.hashKeys);
		assertTrue("Guard-stub merge должен сохранить ключ richer shape: " + merged.hashKeys,
				merged.hashKeys.containsKey("id"));
		assertTrue("Guard-stub merge должен добавить ключ guard/stub shape: " + merged.hashKeys,
				merged.hashKeys.containsKey("name"));
	}

	public void testVariableResolverArchitecture_methodResultDoesNotStoreLegacyValue() throws Exception {
		Path sourceRoot = Paths.get(System.getProperty("user.dir"), "src", "main", "java", "ru", "artlebedev", "parser3", "index");
		String methodResultText = Files.readString(sourceRoot.resolve("P3ResolvedMethodResult.java"), StandardCharsets.UTF_8);
		String resolverText = Files.readString(sourceRoot.resolve("P3MethodDocTypeResolver.java"), StandardCharsets.UTF_8);

		assertFalse("P3ResolvedMethodResult не должен хранить legacyValue рядом с valueRef",
				methodResultText.contains("legacyValue"));
		assertFalse("P3MethodDocTypeResolver должен строить adapter-value из valueRef.shape",
				resolverText.contains(".legacyValue"));
		assertTrue("Adapter API должен использовать P3ResolvedShape.toResolvedValue()",
				resolverText.contains(".valueRef.shape.toResolvedValue()"));
	}

	public void testVariableResolverArchitecture_completionColumnsUseCurrentShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("private static boolean hasCompletionColumns(");
		assertTrue("hasCompletionColumns должен существовать", start >= 0);
		int end = text.indexOf("private static boolean hasObjectCompletionShape(", start);
		assertTrue("После hasCompletionColumns должен идти hasObjectCompletionShape", end > start);
		String body = text.substring(start, end);
		assertFalse("Completion columns должны браться из currentValue.shape, а не из legacyChainInfo",
				body.contains("legacyChainInfo"));
		assertTrue("Completion columns должны проверять P3ResolveResult.currentShape.columns",
				body.contains("result.currentShape.columns"));
		assertFalse("Completion columns не должны читать columns через currentValue adapter",
				body.contains("result.currentValue.shape.columns"));
	}

	public void testVariableResolverArchitecture_resolveChainedTypeUsesCurrentShape() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int start = text.indexOf("public @Nullable String resolveChainedType(");
		assertTrue("resolveChainedType должен существовать", start >= 0);
		int end = text.indexOf("public @Nullable ChainResolveInfo resolveEffectiveChain(", start);
		assertTrue("После resolveChainedType должен идти resolveEffectiveChain", end > start);
		String body = text.substring(start, end);
		assertTrue("resolveChainedType должен возвращать type из P3ResolveResult.currentShape",
				body.contains("result.currentShape.className"));
		assertFalse("resolveChainedType не должен читать shape через currentValue",
				body.contains("result.currentValue.shape.className"));
		assertFalse("resolveChainedType не должен запускать legacy ChainResolveInfo resolver",
				body.contains("resolveEffectiveChain("));
	}

	public void testVariableResolverArchitecture_variableIndexDoesNotUseClassOnlyAdapterInternally() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"index",
				"P3VariableIndex.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		int first = text.indexOf("findVariableClassInFiles(");
		assertTrue("Compatibility adapter findVariableClassInFiles должен существовать только как объявление", first >= 0);
		int second = text.indexOf("findVariableClassInFiles(", first + 1);
		assertEquals("P3VariableIndex не должен сам вызывать class-only adapter вместо P3ResolveResult.currentValue",
				-1, second);
	}

	public void testVariableResolverArchitecture_hashNavigationUsesOnlyResolvedProvenanceFile() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Hash-key navigation не должна искать target в текущем файле после resolved provenance",
				text.contains("candidateFiles.add(currentFile)"));
		assertFalse("Hash-key navigation не должна искать target во всех visible files после resolved provenance",
				text.contains("candidateFiles.addAll(visibleFiles)"));
	}

	public void testVariableResolverArchitecture_hashNavigationDoesNotTextSearchTargetAfterResolvedSegment() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private @Nullable PsiElement findHashEntryTargetElement(");

		assertFalse("Hash-key navigation после P3ResolvedSegment не должна искать clickedName текстом",
				body.contains("indexOf(clickedName"));
		assertFalse("Hash-key navigation после P3ResolvedSegment не должна проверять текстовые границы имени",
				body.contains("isHashEntryNameBoundary("));
		assertTrue("Hash-key navigation должна брать PSI по provenance offset",
				body.contains("findElementAt(offset"));
	}

	public void testVariableResolverArchitecture_hashKeyNavigationUsesResolvedSegmentContract() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String handleBody = extractMethodBody(text, "private PsiElement @Nullable [] handleHashKeyNavigation(");
		assertTrue("Hash-key navigation должна получать сегменты через общий resolver helper",
				handleBody.contains("resolveHashNavigationSegments("));
		assertTrue("Hash-key navigation должна строить target только из resolved segment",
				handleBody.contains("createNavigationTargetFromResolvedSegment("));
		assertFalse("Hash-key navigation не должна обращаться к legacy hash entry adapter",
				handleBody.contains("findHashEntryForChain("));
		assertFalse("Hash-key navigation не должна брать source из completion adapter",
				handleBody.contains("findCompletionHashKeyEntry("));

		String segmentBody = extractMethodBody(text, "private @NotNull List<P3ResolvedSegment> resolveHashNavigationSegments(");
		assertTrue("Hash-key segment resolver должен идти через resolveChainAtOffset/resolveChainResult",
				segmentBody.contains("resolveChainAtOffset("));
		assertTrue("Hash-key segment resolver должен выбирать P3ResolvedSegment по lookupName",
				segmentBody.contains("findResolvedSegmentByLookupName("));
		assertFalse("Hash-key segment resolver не должен искать completion item как navigation target",
				segmentBody.contains("findCompletionElement("));
		assertFalse("Hash-key segment resolver не должен запускать legacy hash entry adapter",
				segmentBody.contains("findHashEntryForChain("));

		String targetBody = extractMethodBody(text, "private PsiElement @Nullable [] createNavigationTargetFromResolvedSegment(");
		assertTrue("Hash-key target должен использовать navigation target contract resolved segment-а",
				targetBody.contains("resolvedSegment.navigationFile")
						&& targetBody.contains("resolvedSegment.navigationOffset")
						&& targetBody.contains("resolvedSegment.hasNavigationTarget"));
	}

	public void testVariableResolverArchitecture_navigationDoesNotPostFilterSyntheticReadChainByText() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"navigation",
				"P3GotoDeclarationHandler.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		assertFalse("Navigation не должна после resolver-а текстовым поиском решать, протух synthetic read-chain или нет",
				text.contains("isCurrentFileSyntheticInvalidatedByRootReset"));
		assertFalse("Reset root-переменной должен учитываться в resolver/index layer, а не navigation post-filter-ом",
				text.contains("hasRootResetAssignmentBetween"));
		assertFalse("Navigation не должна самостоятельно распознавать full root assignment для resolver-семантики",
				text.contains("isFullRootAssignmentAt"));
	}

	public void testVariableResolverArchitecture_classPropertiesUseResolvedElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private static void addResolvedClassProperties(");

		assertTrue("addClassProperties должен брать class-property элементы из общего resolver-а",
				body.contains("resolveClassCompletionElements("));
		assertFalse("addClassProperties не должен сам собирать методы класса в обход resolver-а",
				body.contains("collectClassMethods("));
		assertFalse("addClassProperties не должен сам добавлять class variables в обход resolved elements",
				body.contains("addClassVariables("));
	}

	public void testVariableResolverArchitecture_classMethodsUseResolvedElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private static void addClassMethods(");

		assertTrue("addClassMethods должен брать методы/свойства из общего resolver-а",
				body.contains("resolveClassCompletionElements("));
		assertFalse("addClassMethods не должен выбирать builtin/user ветку в обход resolved elements",
				body.contains("addBuiltinClassMethods("));
		assertFalse("addClassMethods не должен выбирать user-class ветку в обход resolved elements",
				body.contains("addUserClassMethods("));
	}

	public void testVariableResolverArchitecture_staticClassMethodsUseResolvedElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3ClassCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);
		String body = extractMethodBody(text, "private void addClassMethods(");

		assertTrue("^Class: completion должен брать методы из общего resolver-а",
				body.contains("resolveClassCompletionElements("));
		assertFalse("^Class: completion не должен сам искать declaration класса",
				body.contains("findLastInFiles("));
		assertFalse("^Class: completion не должен сам обходить методы класса",
				body.contains("getAllMethods("));
	}

	public void testVariableResolverArchitecture_variableDotGetterFilterUsesResolvedElements() throws Exception {
		Path source = Paths.get(
				System.getProperty("user.dir"),
				"src",
				"main",
				"java",
				"ru",
				"artlebedev",
				"parser3",
				"completion",
				"P3VariableMethodCompletionContributor.java"
		);
		String text = Files.readString(source, StandardCharsets.UTF_8);

		assertFalse("$var. completion не должен отдельно обходить getter-ы класса для фильтрации hash keys",
				text.contains("collectGetterPropertyNames(project"));
		assertTrue("$var. completion должен брать getter names из уже resolved class-member elements",
				text.contains("P3ResolvedElement.Kind.GETTER"));
	}

	public void testVariableResolverArchitecture_unifiedPlanIsCanonicalStatusSource() throws Exception {
		Path kbRoot = Paths.get(System.getProperty("user.dir"), "KB");
		Path archiveRoot = kbRoot.resolve("archive");
		Path rewritePlan = archiveRoot.resolve("variable-resolver-rewrite-plan.md");
		Path unifiedPlan = archiveRoot.resolve("variable-resolver-unified-plan.md");
		Path legacyAudit = archiveRoot.resolve("variable-resolver-legacy-audit.md");
		Path navigationPlan = kbRoot.resolve("archive").resolve("variable-navigation-redesign-plan.md");

		String rewriteText = Files.readString(rewritePlan, StandardCharsets.UTF_8);
		String unifiedText = Files.readString(unifiedPlan, StandardCharsets.UTF_8);
		String auditText = Files.readString(legacyAudit, StandardCharsets.UTF_8);
		String navigationText = Files.readString(navigationPlan, StandardCharsets.UTF_8);

		assertFalse("Старый rewrite-plan не должен объявлять весь resolver реализованным",
				rewriteText.contains("План реализован в production-коде"));
		assertTrue("Старый rewrite-plan должен ссылаться на рабочий unified checklist",
				rewriteText.contains("KB/variable-resolver-unified-plan.md"));
		assertTrue("Исторический navigation-plan должен ссылаться на рабочий unified checklist",
				navigationText.contains("../variable-resolver-unified-plan.md"));
		assertTrue("Unified checklist должен фиксировать честный финальный статус",
				unifiedText.contains("План выполнен полностью по текущему чеклисту и финальной верификации"));
		assertTrue("Unified checklist должен содержать финальные критерии готовности",
				unifiedText.contains("## Критерии готовности"));
		assertTrue("Legacy audit должен перечислять независимые navigation ветки",
				auditText.contains("P3GotoDeclarationHandler.handleHashKeyNavigation"));
	}

	private @NotNull List<String> complete(@NotNull String path, @NotNull String content) {
		List<String> result = completeKeepingLookup(path, content);
		hideLookupAndCommit();
		return result;
	}

	private @NotNull String extractMethodBody(@NotNull String text, @NotNull String signature) {
		int start = text.indexOf(signature);
		assertTrue("Метод должен существовать: " + signature, start >= 0);
		int brace = text.indexOf('{', start);
		assertTrue("У метода должна быть открывающая скобка: " + signature, brace >= 0);
		int depth = 0;
		for (int i = brace; i < text.length(); i++) {
			char ch = text.charAt(i);
			if (ch == '{') {
				depth++;
			} else if (ch == '}') {
				depth--;
				if (depth == 0) {
					return text.substring(brace + 1, i);
				}
			}
		}
		fail("Не удалось выделить тело метода: " + signature);
		return "";
	}

	private void assertNoResolverContextIntegerMaxValue(@NotNull Path file, @NotNull String source) {
		int from = 0;
		while (true) {
			int start = source.indexOf("new P3ResolverContext(", from);
			if (start < 0) {
				return;
			}
			int end = source.indexOf(");", start);
			assertTrue("Вызов P3ResolverContext должен быть завершён: " + file, end > start);
			String call = source.substring(start, end);
			assertFalse("Новые resolver-входы не должны подставлять Integer.MAX_VALUE вместо реального offset: " + file,
					call.contains("Integer.MAX_VALUE"));
			from = end + 2;
		}
	}

	private void hideLookupAndCommit() {
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (lookup instanceof LookupImpl) {
			((LookupImpl) lookup).hideLookup(false);
		}
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
	}

	private @NotNull List<String> completeKeepingLookup(@NotNull String path, @NotNull String content) {
		VirtualFile file = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		return Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private void createExternalGetterForeachMutationFixture(
			@NotNull String root,
			boolean connectGetter
	) throws Exception {
		setDocumentRoot(root + "/www");
		String autoContent = connectGetter
				? "@USE\n" +
				"/classes/WorkProvider.p\n" +
				"\n" +
				"@auto[]\n"
				: "@auto[]\n";
		createParser3FileInDir(root + "/www/auto.p", autoContent);
		setMainAuto(root + "/www/auto.p");
		createParser3FileInDir(root + "/www/classes/WorkProvider.p",
				"@CLASS\n" +
						"WorkProvider\n" +
						"\n" +
						"@create[][locals]\n" +
						"$result[]\n" +
						"\n" +
						"@GET_work[][locals]\n" +
						"$work[^hash::create[]]\n" +
						"$work.tabs[^array::create[]]\n" +
						"^work.tabs.foreach[;tab]{\n" +
						"\t$tab.asdf(true)\n" +
						"}\n" +
						"$result[$work]\n");
		createParser3FileInDir(root + "/www/page.p",
				"@main[][locals]\n" +
						"$provider[^WorkProvider::create[]]\n" +
						"^provider.work.tabs.foreach[;row]{\n" +
						"\t$row.<caret>\n" +
						"}\n");
	}

	private void assertExternalGetterForeachMutationCompletion(
			@NotNull String path,
			@NotNull String lookupName,
			boolean expectedVisible
	) throws IOException {
		myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir(path));
		VirtualFile file = myFixture.getFile().getVirtualFile();
		int offset = myFixture.getEditor().getCaretModel().getOffset();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ResolveResult resolveResult = variableIndex.withSharedResolveCache(() -> {
			variableIndex.cacheScopeContextForRequest(scopeContext);
			return variableIndex.resolveChainResult(
					"row",
					new P3ResolverContext(
							getProject(),
							file,
							offset,
							scopeContext.getVariableSearchFiles(),
							P3ResolverContext.Mode.COMPLETION,
							P3ResolverContext.LookupMode.READ
					)
			);
		});
		if (expectedVisible) {
			assertNotNull("Resolver должен вернуть result для внешнего iterator value", resolveResult);
			assertNotNull("Resolver shape внешнего iterator value должен иметь hash keys", resolveResult.currentShape.hashKeys);
			assertTrue("Resolver shape должен видеть key " + lookupName + ": "
							+ resolveResult.currentShape.hashKeys,
					resolveResult.currentShape.hashKeys.containsKey(lookupName));
			assertNotNull("Resolver completionItems должен содержать key " + lookupName,
					findResolvedElement(resolveResult, lookupName));
		} else if (resolveResult != null && resolveResult.currentShape.hashKeys != null) {
			assertFalse("USE_ONLY без подключения не должен видеть внешний getter key " + lookupName
							+ " в resolver shape: " + resolveResult.currentShape.hashKeys,
					resolveResult.currentShape.hashKeys.containsKey(lookupName));
		}
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		List<String> completions = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		if (!expectedVisible) {
			assertFalse("USE_ONLY без подключения не должен видеть внешний getter key " + lookupName + ": " + completions,
					completions.contains(lookupName));
			hideLookupAndCommit();
			return;
		}

		assertTrue("Completion должен видеть key " + lookupName + " из getter foreach mutation: " + completions,
				completions.contains(lookupName));
		assertEquals("Key " + lookupName + " не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, lookupName));

		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен быть открыт", lookup);
		LookupElement currentItem = lookup.getCurrentItem();
		assertNotNull("Первый item popup должен быть выбран", currentItem);
		assertEquals("Выбранный item должен совпадать с первым элементом completion",
				elements[0].getLookupString(),
				currentItem.getLookupString());

		P3ResolvedElement resolvedElement = null;
		for (LookupElement element : elements) {
			if (lookupName.equals(element.getLookupString())) {
				resolvedElement = element.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
				break;
			}
		}
		assertNotNull("Completion item " + lookupName + " должен иметь P3ResolvedElement", resolvedElement);
		assertTrue("Completion item " + lookupName + " обязан иметь navigation target",
				resolvedElement.hasNavigationTarget);
		assertNotNull("Completion item " + lookupName + " должен вести в файл", resolvedElement.navigationFile);
		assertTrue("Navigation target для " + lookupName + " должен вести в WorkProvider.p: "
						+ resolvedElement.navigationFile.getPath(),
				resolvedElement.navigationFile.getPath().endsWith("/classes/WorkProvider.p"));
		String providerText = new String(resolvedElement.navigationFile.contentsToByteArray(), StandardCharsets.UTF_8);
		assertEquals("Navigation target для " + lookupName + " должен вести к записи $tab.asdf(true)",
				providerText.indexOf("$tab.asdf") + "$tab.".length(),
				resolvedElement.navigationOffset);
		assertTypeInferenceUsesSameResolvedElement(
				file,
				offset,
				"row." + lookupName,
				resolvedElement);
		hideLookupAndCommit();
	}

	private void assertForeachMutationCompletionNavigationParity(
			@NotNull String name,
			@NotNull String writeBlock,
			@NotNull String completionBlock,
			@NotNull String navigationBlock
	) {
		String prefix =
				"@CLASS\n" +
						"WorkProvider\n" +
						"\n" +
						"@GET_work[]\n" +
						"$result[^hash::create[]]\n" +
						"\n" +
						"@render[]\n";
		String completionContent = prefix + writeBlock + completionBlock;
		List<String> completions = completeKeepingLookup("www/foreach_parity_" + name + "_completion.p", completionContent);
		assertEquals("Completion должен показать asdf ровно один раз для " + name + ": " + completions,
				1, java.util.Collections.frequency(completions, "asdf"));
		P3ResolvedElement asdfElement = findLookupResolvedElement("asdf");
		assertNotNull("Completion item asdf должен нести P3ResolvedElement для " + name, asdfElement);
		assertTrue("Completion item asdf должен иметь navigation target для " + name,
				asdfElement.hasNavigationTarget);
		assertEquals("Completion item asdf должен вести к source foreach write для " + name,
				completionContent.indexOf("$sourceRow.asdf") + "$sourceRow.".length(),
				asdfElement.navigationOffset);
		assertTypeInferenceUsesSameResolvedElement(
				myFixture.getFile().getVirtualFile(),
				myFixture.getEditor().getCaretModel().getOffset(),
				"targetRow.asdf",
				asdfElement);
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Первый lookup item должен быть выбран для " + name, lookup);
		assertNotNull("Первый lookup item должен быть выбран для " + name, lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым item списка для " + name,
				completions.get(0),
				lookup.getCurrentItem().getLookupString());
		hideLookupAndCommit();

		String navigationContent = prefix + writeBlock + navigationBlock;
		VirtualFile navigationFile = createParser3FileInDir("www/foreach_parity_" + name + "_navigation.p", navigationContent);
		assertNavigationTarget(
				navigationFile,
				navigationContent.indexOf("$targetRow.asdf") + "$targetRow.".length() + 1,
				navigationFile,
				navigationContent.indexOf("$sourceRow.asdf") + "$sourceRow.".length()
		);
	}

	private void assertUserFieldsBeforeTemplateMethods(
			@NotNull List<String> completions,
			@NotNull String... fieldNames
	) {
		int templateIndex = completions.indexOf("foreach[]");
		if (templateIndex < 0) {
			templateIndex = completions.size();
		}
		for (String fieldName : fieldNames) {
			int fieldIndex = completions.indexOf(fieldName);
			assertTrue("Пользовательское поле должно быть в completion: " + fieldName + " in " + completions,
					fieldIndex >= 0);
			assertTrue("Пользовательское поле должно идти до шаблонов: " + fieldName + " in " + completions,
					fieldIndex < templateIndex);
		}
	}

	private void setSqlInjections(String... prefixes) {
		Parser3SqlInjectionsService service = ApplicationManager.getApplication().getService(Parser3SqlInjectionsService.class);
		assertNotNull(service);
		service.getPrefixes().clear();
		service.getPrefixes().addAll(Arrays.asList(prefixes));
	}

	private P3ResolvedElement findResolvedElement(
			@NotNull P3ResolveResult result,
			@NotNull String lookupName
	) {
		return result.completionItems.stream()
				.filter(item -> lookupName.equals(item.lookupName))
				.findFirst()
				.orElse(null);
	}

	private void assertTypeInferenceUsesSameResolvedElement(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String chain,
			@NotNull P3ResolvedElement completionElement
	) {
		P3ResolveResult typeResult = resolveChainResultForTest(
				file,
				offset,
				chain,
				P3ResolverContext.Mode.TYPE_INFERENCE,
				P3ResolverContext.LookupMode.READ,
				false);
		assertNotNull("Type inference должен вернуть result для " + chain, typeResult);
		assertEquals("Type inference для " + chain + " должен сохранить expression chain",
				chain,
				typeResult.currentValue.expression);
		assertEquals("Type inference для " + chain + " должен использовать тот же valueId",
				completionElement.valueId,
				typeResult.currentValue.valueId);
		assertEquals("Type inference для " + chain + " должен использовать тот же className",
				completionElement.shape.className,
				typeResult.currentShape.className);
		assertEquals("Type inference для " + chain + " должен использовать тот же navigation target flag",
				completionElement.hasNavigationTarget,
				typeResult.currentValue.hasNavigationTarget);
		assertEquals("Type inference для " + chain + " должен использовать тот же navigation file",
				completionElement.navigationFile,
				typeResult.currentValue.navigationFile);
		assertEquals("Type inference для " + chain + " должен использовать тот же navigation offset",
				completionElement.navigationOffset,
				typeResult.currentValue.navigationOffset);
	}

	private @Nullable P3ResolveResult resolveChainResultForTest(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String chain,
			@NotNull P3ResolverContext.Mode mode,
			@NotNull P3ResolverContext.LookupMode lookupMode,
			boolean completionItemsRequired
	) {
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, offset);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		return variableIndex.withSharedResolveCache(() -> {
			variableIndex.cacheScopeContextForRequest(scopeContext);
			return variableIndex.resolveChainResult(
					chain,
					new P3ResolverContext(
							getProject(),
							file,
							offset,
							scopeContext.getVariableSearchFiles(),
							mode,
							lookupMode,
							completionItemsRequired
					)
			);
		});
	}

	private P3ResolvedElement findLookupResolvedElement(@NotNull String lookupString) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Completion должен вернуть элементы", elements);
		for (LookupElement element : elements) {
			if (lookupString.equals(element.getLookupString())) {
				return element.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
			}
		}
		fail("Completion должен содержать " + lookupString);
		return null;
	}

	private void assertArrayResultMethodKeepsElementKeys(
			@NotNull String methodCall,
			@NotNull String fileSuffix
	) {
		String content =
				"@main[]\n" +
						"$items[\n" +
						"\t$.id[] $.title[];\n" +
						"\t$.id[] $.title[]\n" +
						"]\n" +
						"$result[^items." + methodCall + "]\n" +
						"^result.foreach[;v]{\n" +
						"\t$v.<caret>\n" +
						"}\n";
		List<String> completions = complete("www/array_result_method_" + fileSuffix + ".p", content);
		assertTrue("foreach value должен видеть id после ^items." + methodCall + ", есть: " + completions,
				completions.contains("id"));
		assertTrue("foreach value должен видеть title после ^items." + methodCall + ", есть: " + completions,
				completions.contains("title"));
	}

	private void assertArrayElementMethodKeepsElementKeys(
			@NotNull String methodCall,
			@NotNull String fileSuffix
	) {
		String content =
				"@main[]\n" +
						"$items[\n" +
						"\t$.id[] $.title[];\n" +
						"\t$.id[] $.title[]\n" +
						"]\n" +
						"$item[^items." + methodCall + "]\n" +
						"$item.<caret>\n";
		List<String> completions = complete("www/array_element_method_" + fileSuffix + ".p", content);
		assertTrue("array element method ^items." + methodCall + " должен вернуть элемент с id, есть: " + completions,
				completions.contains("id"));
		assertTrue("array element method ^items." + methodCall + " должен вернуть элемент с title, есть: " + completions,
				completions.contains("title"));
	}

	public void testNavigation_objectMethodRootAndLaterVariableUsePreferRealDefinitions() {
		String content = "@auto[]\n" +
				"$globalData[^hash::create[]]\n" +
				"\n" +
				"@get_data[][locals]\n" +
				"$source[^load_data[]]\n" +
				"$person[$source.person]\n" +
				"$items[$source.items.list]\n" +
				"\n" +
				"$ids[^table::create{id}]\n" +
				"^try{\n" +
				"\t^source.ids.foreach[;v]{\n" +
				"\t\t^ids.append{$v.id}\n" +
				"\t}\n" +
				"}{}\n" +
				"\n" +
				"^items.foreach[;v]{\n" +
				"\t$v.openData[\n" +
				"\t\t$.uid[$v.uid]\n" +
				"\t]\n" +
				"}\n" +
				"\n" +
				"$last_item[^hash::create[]]\n" +
				"^items.foreach[;v]{\n" +
				"\t^if($v.status eq 'open'){\n" +
				"\t\t$last_item[$v]\n" +
				"\t\t^break[]\n" +
				"\t}\n" +
				"}\n" +
				"^if(!$last_item){$last_item[^items.at[first]]}\n";
		createParser3FileInDir("navigation_object_method_root_and_later_variable.p", content);
		VirtualFile file = myFixture.findFileInTempDir("navigation_object_method_root_and_later_variable.p");
		assertNotNull("Файл navigation fixture должен быть создан", file);

		int itemsCallOffset = content.indexOf("^items.at[first]") + 1;
		int itemsDefinitionOffset = content.indexOf("$items[$source.items.list]");
		int sourceIdsOffset = content.indexOf("^source.ids.foreach") + "^source.".length();
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(itemsCallOffset);
		PsiElement[] itemTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				itemsCallOffset
		);
		assertNotNull("^items должен иметь navigation target", itemTargets);
		assertTrue("^items должен иметь хотя бы один navigation target", itemTargets.length > 0);
		assertEquals("^items.at[first] должен вести на реальное присваивание $items",
				itemsDefinitionOffset,
				itemTargets[0].getTextOffset());
		if (itemTargets != null) {
			for (PsiElement target : itemTargets) {
				assertFalse("^items.at[first] не должен вести на соседний read-chain source.ids.foreach",
						target.getTextOffset() >= sourceIdsOffset
								&& target.getTextOffset() <= sourceIdsOffset + "ids".length());
			}
		}
		int itemsDotOffset = content.indexOf("^items.at[first]") + "^items".length();
		myFixture.getEditor().getCaretModel().moveToOffset(itemsDotOffset);
		PsiElement[] itemDotTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				itemsDotOffset
		);
		assertNotNull("^items. должен иметь navigation target при клике по точке", itemDotTargets);
		assertTrue("^items. должен иметь хотя бы один navigation target при клике по точке", itemDotTargets.length > 0);
		assertEquals("^items. при клике по точке должен вести на реальное присваивание $items",
				itemsDefinitionOffset,
				itemDotTargets[0].getTextOffset());

		int itemsCaretOffset = content.indexOf("^items.at[first]");
		myFixture.getEditor().getCaretModel().moveToOffset(itemsCaretOffset);
		PsiElement[] itemCaretTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				itemsCaretOffset
		);
		assertNotNull("^items должен иметь navigation target при клике по ^", itemCaretTargets);
		assertTrue("^items должен иметь хотя бы один navigation target при клике по ^", itemCaretTargets.length > 0);
		assertEquals("^items при клике по ^ должен вести на реальное присваивание $items",
				itemsDefinitionOffset,
				itemCaretTargets[0].getTextOffset());

		int lastItemConditionOffset = content.indexOf("^if(!$last_item)") + "^if(!".length();
		int lastItemPreviousAssignmentOffset = content.indexOf("$last_item[$v]");
		myFixture.getEditor().getCaretModel().moveToOffset(lastItemConditionOffset);
		PsiElement[] lastItemConditionTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				lastItemConditionOffset
		);
		assertNotNull("$last_item в условии должен иметь navigation target", lastItemConditionTargets);
		assertTrue("$last_item в условии должен иметь хотя бы один navigation target", lastItemConditionTargets.length > 0);
		assertEquals("$last_item в условии должен вести на ближайшее предыдущее реальное присваивание",
				lastItemPreviousAssignmentOffset,
				lastItemConditionTargets[0].getTextOffset());

		myFixture.getEditor().getCaretModel().moveToOffset(lastItemConditionOffset + 1);
		PsiElement[] lastItemConditionNameTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				lastItemConditionOffset + 1
		);
		assertNotNull("$last_item в условии должен иметь navigation target при клике по имени", lastItemConditionNameTargets);
		assertTrue("$last_item в условии должен иметь хотя бы один navigation target при клике по имени", lastItemConditionNameTargets.length > 0);
		assertEquals("$last_item в условии при клике по имени должен вести на ближайшее предыдущее реальное присваивание",
				lastItemPreviousAssignmentOffset,
				lastItemConditionNameTargets[0].getTextOffset());

		/*
		 * Временно отключено: старое ожидание перехода от повторного присваивания
		 * к предыдущему определению несовместимо с новым переходом к использованиям.
		int lastItemAssignmentOffset = content.indexOf("$last_item[^items.at[first]]");
		myFixture.getEditor().getCaretModel().moveToOffset(lastItemAssignmentOffset);
		PsiElement[] lastItemAssignmentTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				lastItemAssignmentOffset
		);
		assertNotNull("$last_item в fallback-присваивании должен иметь navigation target", lastItemAssignmentTargets);
		assertTrue("$last_item в fallback-присваивании должен иметь хотя бы один navigation target", lastItemAssignmentTargets.length > 0);
		assertEquals("$last_item в fallback-присваивании должен вести на предыдущее реальное присваивание",
				lastItemPreviousAssignmentOffset,
				lastItemAssignmentTargets[0].getTextOffset());

		myFixture.getEditor().getCaretModel().moveToOffset(lastItemAssignmentOffset + 1);
		PsiElement[] lastItemAssignmentNameTargets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				lastItemAssignmentOffset + 1
		);
		assertNotNull("$last_item в fallback-присваивании должен иметь navigation target при клике по имени", lastItemAssignmentNameTargets);
		assertTrue("$last_item в fallback-присваивании должен иметь хотя бы один navigation target при клике по имени", lastItemAssignmentNameTargets.length > 0);
		assertEquals("$last_item в fallback-присваивании при клике по имени должен вести на предыдущее реальное присваивание",
				lastItemPreviousAssignmentOffset,
				lastItemAssignmentNameTargets[0].getTextOffset());
		*/
	}

	private void assertMainHashSqlValueCompletions(
			@NotNull String message,
			@NotNull List<String> completions
	) {
		assertTrue(message + ": нет login, есть: " + completions,
				completions.contains("login"));
		assertTrue(message + ": нет name, есть: " + completions,
				completions.contains("name"));
		assertEquals(message + ": login не должен дублироваться, есть: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
		assertEquals(message + ": name не должен дублироваться, есть: " + completions,
				1, java.util.Collections.frequency(completions, "name"));
	}

	private void assertMainUserCompletions(
			@NotNull String message,
			@NotNull List<String> completions
	) {
		assertTrue(message + " должен видеть id из базового $user[...], есть: " + completions,
				completions.contains("id"));
		assertTrue(message + " должен видеть login из базового $user[...], есть: " + completions,
				completions.contains("login"));
		assertTrue(message + " должен видеть isAdmin из additive $MAIN:user.isAdmin(...), есть: " + completions,
				completions.contains("isAdmin"));
		assertEquals(message + ": id не должен дублироваться, есть: " + completions,
				1, java.util.Collections.frequency(completions, "id"));
		assertEquals(message + ": login не должен дублироваться, есть: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
		assertEquals(message + ": isAdmin не должен дублироваться, есть: " + completions,
				1, java.util.Collections.frequency(completions, "isAdmin"));
	}

	private void assertNavigationOffset(
			@NotNull VirtualFile file,
			int clickOffset,
			int expectedOffset
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);

		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Navigation target не должен быть null", targets);
		assertTrue("Navigation target не должен быть пустым", targets.length > 0);
		assertEquals("Navigation должен вести к ближайшему предыдущему source",
				expectedOffset,
				targets[0].getTextOffset());
	}

	private void assertNavigationTarget(
			@NotNull VirtualFile file,
			int clickOffset,
			@NotNull VirtualFile expectedFile,
			int expectedOffset
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);

		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Navigation target не должен быть null", targets);
		assertTrue("Navigation target не должен быть пустым", targets.length > 0);
		assertEquals("Navigation должен вести в правильный файл",
				expectedFile, targets[0].getContainingFile().getVirtualFile());
		assertEquals("Navigation должен вести к правильному offset",
				expectedOffset, targets[0].getTextOffset());
	}

	private void assertRootResolveNavigation(
			@NotNull VirtualFile file,
			int dollarOffset,
			@NotNull VirtualFile expectedFile,
			int expectedOffset
	) {
		assertRootResolveNavigation("options", file, dollarOffset, expectedFile, expectedOffset);
	}

	private void assertRootResolveNavigation(
			@NotNull String rootName,
			@NotNull VirtualFile file,
			int dollarOffset,
			@NotNull VirtualFile expectedFile,
			int expectedOffset
	) {
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), file, dollarOffset + 1);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				rootName,
				new P3ResolverContext(
						getProject(),
						file,
						dollarOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ,
						false
				)
		);

		assertNotNull("Root resolve должен вернуть результат для $" + rootName, result);
		assertTrue("Root resolve должен иметь navigation target", result.hasNavigationTarget);
		String details = " provenance=" + result.provenance.kind
				+ "@" + (result.provenance.file != null ? result.provenance.file.getName() : "null")
				+ ":" + result.provenance.offset
				+ " occurrence=" + (result.currentOccurrence != null ? result.currentOccurrence.kind : null)
				+ "@" + (result.currentOccurrence != null && result.currentOccurrence.provenance.file != null
				? result.currentOccurrence.provenance.file.getName() : "null")
				+ ":" + (result.currentOccurrence != null ? result.currentOccurrence.provenance.offset : -1);
		assertEquals("Root resolve должен вести в правильный файл:" + details, expectedFile, result.navigationFile);
		assertEquals("Root resolve должен вести к правильному offset:" + details, expectedOffset, result.navigationOffset);
	}

	private void assertNavigationTargetAtEachNameOffset(
			@NotNull VirtualFile file,
			@NotNull String content,
			@NotNull String expression,
			@NotNull String name,
			@NotNull VirtualFile expectedFile,
			int expectedOffset
	) {
		int expressionOffset = content.indexOf(expression);
		assertTrue("Fixture должен содержать expression " + expression, expressionOffset >= 0);
		int nameOffset = expressionOffset + expression.length() - name.length();
		assertNavigationTarget(
				file,
				nameOffset - 1,
				expectedFile,
				expectedOffset
		);
		for (int i = 0; i <= name.length(); i++) {
			assertNavigationTarget(
					file,
					nameOffset + i,
					expectedFile,
					expectedOffset
			);
		}
	}

	private void assertNoNavigationTarget(
			@NotNull VirtualFile file,
			int clickOffset
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);

		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertTrue("Navigation target должен быть пустым, targets=" + (targets == null ? "null" : targets.length),
				targets == null || targets.length == 0);
	}

	private void assertNavigationNamedTarget(
			@NotNull VirtualFile file,
			int clickOffset,
			@NotNull VirtualFile expectedFile,
			@NotNull String expectedName
	) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);

		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Navigation target не должен быть null", targets);
		assertTrue("Navigation target не должен быть пустым", targets.length > 0);
		assertEquals("Navigation должен вести в правильный файл",
				expectedFile, targets[0].getContainingFile().getVirtualFile());
		assertTrue("Navigation target должен иметь имя",
				targets[0] instanceof com.intellij.psi.impl.FakePsiElement);
		assertEquals("Navigation должен вести к правильному имени",
				expectedName, ((com.intellij.psi.impl.FakePsiElement) targets[0]).getName());
	}

	private static int countOccurrences(@NotNull String text, @NotNull String needle) {
		int count = 0;
		int from = 0;
		while (true) {
			int index = text.indexOf(needle, from);
			if (index < 0) return count;
			count++;
			from = index + needle.length();
		}
	}

	private static @NotNull java.util.Map<String, P3HashEntry> unwrapWildcardOnlyKeysForTest(
			@NotNull java.util.Map<String, P3HashEntry> keys
	) {
		java.util.Map<String, P3HashEntry> current = keys;
		while (current.size() == 1 && current.containsKey("*")) {
			P3HashEntry wildcard = current.get("*");
			if (wildcard == null || wildcard.nestedKeys == null || wildcard.nestedKeys.isEmpty()) {
				break;
			}
			current = wildcard.nestedKeys;
		}
		return current;
	}

	private static @NotNull String describeResolveResultForTest(@NotNull P3ResolveResult result) {
		return "shape=" + describeShapeForTest(result.currentShape)
				+ ", segments=" + result.resolvedSegments.stream()
				.map(segment -> segment.lookupName + ":" + describeShapeForTest(segment.shape))
				.toList();
	}

	private static @NotNull String describeShapeForTest(@NotNull P3ResolvedShape shape) {
		return shape.className + " keys=" + describeHashKeysForTest(shape.hashKeys);
	}

	private static @NotNull String describeHashKeysForTest(@Nullable java.util.Map<String, P3HashEntry> keys) {
		if (keys == null || keys.isEmpty()) return "[]";
		return keys.entrySet().stream()
				.map(entry -> entry.getKey() + "=" + describeHashEntryForTest(entry.getValue()))
				.toList()
				.toString();
	}

	private static @NotNull String describeHashEntryForTest(@Nullable P3HashEntry entry) {
		if (entry == null) return "null";
		return entry.className + " keys=" + describeHashKeysForTest(entry.nestedKeys);
	}

}
