package ru.artlebedev.parser3;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3CopyOperation;
import ru.artlebedev.parser3.index.P3IteratorBindingOperation;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3MethodResultEffect;
import ru.artlebedev.parser3.index.P3MethodResultResolver;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3ParserOperation;
import ru.artlebedev.parser3.index.P3ResolvedValue;
import ru.artlebedev.parser3.index.P3ValueGraph;
import ru.artlebedev.parser3.index.P3ValueId;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableOccurrence;
import ru.artlebedev.parser3.index.P3VariableParser;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.references.P3VariableUsageService;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Проверяет semantic identity переменных, которые создаются не обычным присваиванием.
 */
public final class x38_VariableBindingIdentityAuditParityTest extends Parser3TestCase {
	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
	}

	public void testBuiltinIteratorMethodsBindBothParameters() {
		String content =
				"@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.0[$.title[first]]\n"
						+ "\t$.1[$.title[second]]\n"
						+ "]\n"
						+ "$items[^array::copy[$source]]\n"
						+ "\n"
						+ "^items.foreach[keyEach;valueEach]{\n"
						+ "\t$keyEach\n"
						+ "\t$valueEach.title\n"
						+ "}\n"
						+ "$keyEach\n"
						+ "$valueEach.title\n"
						+ "\n"
						+ "^items.for[keyFor;valueFor]{\n"
						+ "\t$keyFor\n"
						+ "\t$valueFor.title\n"
						+ "}\n"
						+ "$keyFor\n"
						+ "$valueFor.title\n"
						+ "\n"
						+ "$selected[^items.select[keySelect;valueSelect](def $valueSelect.title)]\n"
						+ "$keySelect\n"
						+ "$valueSelect.title\n"
						+ "\n"
						+ "$sorted[^items.sort[keySort;valueSort]{$keySort}]\n"
						+ "$keySort\n"
						+ "$valueSort.title\n";
		VirtualFile file = configureFile(
				"www/bindings/builtin_iterator_methods.p",
				content
		);

		assertDeclarationUsages(
				file,
				content.indexOf("keyEach;valueEach"),
				dollarRootOffsets(content, "keyEach")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("valueEach]"),
				dollarRootOffsets(content, "valueEach")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("keyFor;valueFor"),
				dollarRootOffsets(content, "keyFor")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("valueFor]"),
				dollarRootOffsets(content, "valueFor")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("keySelect;valueSelect"),
				dollarRootOffsets(content, "keySelect")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("valueSelect]"),
				dollarRootOffsets(content, "valueSelect")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("keySort;valueSort"),
				dollarRootOffsets(content, "keySort")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("valueSort]"),
				dollarRootOffsets(content, "valueSort")
		);
	}

	public void testSameIteratorKeyAndValueNameUsesValueAssignedLast() {
		String content =
				"@main[][locals]\n"
						+ "$items[$.0[$.inside_key[value]]]\n"
						+ "^items.foreach[item;item]{\n"
						+ "\t$copy[$item]\n"
						+ "}\n";
		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(content);
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				parsed.operations,
				P3VariableFileIndex.buildOccurrencesFromOperations(
						parsed.operations,
						parsed.variables,
						null));
		P3ValueId expectedValueId =
				P3ValueId.of(graph.valueId("$items").key + ".*");

		assertEquals(
				"Runtime сначала присваивает key, затем value",
				expectedValueId,
				graph.iteratorValueId(null, "main", "item"));
		assertEquals(
				"Alias должен получить iterator value, а не iterator key",
				expectedValueId,
				graph.valueId("$copy"));
	}

	public void testSequentialIteratorBindingsWithSameNameRemainSeparate() {
		String content =
				"@main[][locals]\n"
						+ "$first[$.0[$.firstKey[value]]]\n"
						+ "$second[$.0[$.secondKey[value]]]\n"
						+ "^first.foreach[;item]{\n"
						+ "\t$item.firstKey\n"
						+ "}\n"
						+ "$item.firstKey\n"
						+ "^second.foreach[;item]{\n"
						+ "\t$item.secondKey\n"
						+ "}\n"
						+ "$item.secondKey\n";
		VirtualFile file = configureFile(
				"www/bindings/sequential_iterators.p",
				content
		);

		int firstDeclaration =
				content.indexOf("^first.foreach[;item]")
						+ "^first.foreach[;".length();
		int secondDeclaration =
				content.indexOf("^second.foreach[;item]")
						+ "^second.foreach[;".length();
		List<Integer> itemOffsets = dollarRootOffsets(content, "item");

		assertDeclarationUsages(
				file,
				firstDeclaration,
				itemOffsets.subList(0, 2)
		);
		assertDeclarationUsages(
				file,
				secondDeclaration,
				itemOffsets.subList(2, 4)
		);
	}

	public void testNestedIteratorLeavesInnerBindingAfterInnerCall() {
		String content =
				"@main[][locals]\n"
						+ "$outer[$.0[$.outerKey[value]]]\n"
						+ "$inner[$.0[$.innerKey[value]]]\n"
						+ "^outer.foreach[;item]{\n"
						+ "\t$item.outerKey\n"
						+ "\t^inner.foreach[;item]{\n"
						+ "\t\t$item.innerKey\n"
						+ "\t}\n"
						+ "\t$item.innerKey\n"
						+ "}\n"
						+ "$item.innerKey\n";
		VirtualFile file = configureFile(
				"www/bindings/nested_iterators.p",
				content
		);

		int outerDeclaration =
				content.indexOf("^outer.foreach[;item]")
						+ "^outer.foreach[;".length();
		int innerDeclaration =
				content.indexOf("^inner.foreach[;item]")
						+ "^inner.foreach[;".length();
		List<Integer> itemOffsets = dollarRootOffsets(content, "item");

		assertDeclarationUsages(
				file,
				outerDeclaration,
				List.of(itemOffsets.get(0))
		);
		assertDeclarationUsages(
				file,
				innerDeclaration,
				itemOffsets.subList(1, 4)
		);
	}

	public void testSystemForCounterIsOwnBinding() {
		String content =
				"@main[][locals]\n"
						+ "$counter[before]\n"
						+ "^for[counter](1;2){\n"
						+ "\t$counter\n"
						+ "}\n"
						+ "$counter\n";
		VirtualFile file = configureFile(
				"www/bindings/system_for_counter.p",
				content
		);
		int previousAssignment = content.indexOf("$counter[") + 1;
		int declaration =
				content.indexOf("^for[counter]") + "^for[".length();
		List<Integer> counterOffsets = dollarRootOffsets(content, "counter");

		assertDeclarationUsages(
				file,
				declaration,
				counterOffsets.subList(1, 3)
		);
		P3VariableSymbol previous = resolveSymbol(
				file,
				"counter",
				previousAssignment,
				P3LookupMode.WRITE
		);
		P3VariableSymbol loop = resolveSymbol(
				file,
				"counter",
				counterOffsets.get(1),
				P3LookupMode.READ
		);
		assertNotNull(previous);
		assertNotNull(loop);
		assertFalse(
				"Системный ^for должен перезаписывать counter новой binding identity",
				previous.equals(loop)
		);
		assertEquals(
				counterOffsets.subList(1, 3),
				gotoOffsets(declaration)
		);
	}

	public void testUserMethodNamedForeachDoesNotCreateIteratorBinding() {
		createParser3FileInDir(
				"www/classes/Worker.p",
				"@CLASS\n"
						+ "Worker\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.ready(1)\n"
						+ "\n"
						+ "@foreach[value;code]\n"
						+ "$result[$value $code]\n"
		);
		String content =
				"@main[][locals]\n"
						+ "$worker[^Worker::create[]]\n"
						+ "$key[outer]\n"
						+ "$data[outer]\n"
						+ "^worker.foreach[key;data]{body}\n"
						+ "$result[$key $data]\n";
		VirtualFile file = configureFile(
				"www/bindings/user_foreach.p",
				content
		);
		int keyAssignment = content.indexOf("$key[");
		int assignment = content.indexOf("$data[");
		int keyArgument =
				content.indexOf("^worker.foreach[key;data]")
						+ "^worker.foreach[".length();
		int argument = keyArgument + "key;".length();
		int keyRead = content.indexOf("$key", argument) + 1;
		int read = content.indexOf("$data", argument) + 1;

		assertNull(
				"Аргумент пользовательского @foreach не является объявлением переменной",
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, argument)
		);
		assertNull(
				"Первый аргумент пользовательского @foreach не является объявлением переменной",
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, keyArgument)
		);
		assertEquals(List.of(), gotoOffsets(keyArgument));
		assertEquals(List.of(), gotoOffsets(argument));
		assertEquals(List.of(keyAssignment), gotoOffsets(keyRead));
		assertEquals(List.of(assignment), gotoOffsets(read));
		assertEquals(
				resolveSymbol(file, "key", keyAssignment + 1, P3LookupMode.WRITE),
				resolveSymbol(file, "key", keyRead, P3LookupMode.READ)
		);
		assertEquals(
				resolveSymbol(file, "data", assignment + 1, P3LookupMode.WRITE),
				resolveSymbol(file, "data", read, P3LookupMode.READ)
		);
	}

	public void testKnownNonCollectionBuiltinDoesNotCreateIteratorBinding() {
		String content =
				"@main[][locals]\n"
						+ "$date[^date::now[]]\n"
						+ "$key[outer]\n"
						+ "$data[outer]\n"
						+ "^date.foreach[key;data]{body}\n"
						+ "$result[$key $data]\n";
		VirtualFile file = configureFile(
				"www/bindings/builtin_non_iterator.p",
				content
		);
		int keyAssignment = content.indexOf("$key[");
		int assignment = content.indexOf("$data[");
		int keyArgument =
				content.indexOf("^date.foreach[key;data]")
						+ "^date.foreach[".length();
		int argument = keyArgument + "key;".length();
		int keyRead = content.indexOf("$key", argument) + 1;
		int read = content.indexOf("$data", argument) + 1;

		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, keyArgument)
		);
		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, argument)
		);
		assertEquals(List.of(), gotoOffsets(keyArgument));
		assertEquals(List.of(), gotoOffsets(argument));
		assertEquals(List.of(keyAssignment), gotoOffsets(keyRead));
		assertEquals(List.of(assignment), gotoOffsets(read));
	}

	public void testTableSelectAndSortCodeDoNotCreateBindings() {
		String content =
				"@main[][locals]\n"
						+ "$items[^table::create{value\n"
						+ "first\n"
						+ "}]\n"
						+ "$condition[outer]\n"
						+ "$order[outer]\n"
						+ "$selected[^items.select{condition}]\n"
						+ "$condition\n"
						+ "$sorted[^items.sort{order}]\n"
						+ "$order\n";
		VirtualFile file = configureFile(
				"www/bindings/table_non_binding_methods.p",
				content
		);
		int conditionAssignment = content.indexOf("$condition[");
		int conditionCode =
				content.indexOf("^items.select{condition}")
						+ "^items.select{".length();
		int conditionRead = content.indexOf("$condition", conditionCode) + 1;
		int orderAssignment = content.indexOf("$order[");
		int orderCode =
				content.indexOf("^items.sort{order}")
						+ "^items.sort{".length();
		int orderRead = content.indexOf("$order", orderCode) + 1;

		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, conditionCode)
		);
		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, orderCode)
		);
		assertEquals(List.of(conditionAssignment), gotoOffsets(conditionRead));
		assertEquals(List.of(orderAssignment), gotoOffsets(orderRead));
	}

	public void testTryExceptionIdentityIsLimitedToOwnCatchBlock() {
		String content =
				"@main[][locals]\n"
						+ "$exception[$.outside[value]]\n"
						+ "$before[$exception.outside]\n"
						+ "^try{\n"
						+ "\t^throw[test;first]\n"
						+ "}{\n"
						+ "\t$first[$exception.type]\n"
						+ "\t$exception.marker[first]\n"
						+ "}\n"
						+ "$after[$exception.outside]\n"
						+ "^try{\n"
						+ "\t^throw[test;second]\n"
						+ "}{\n"
						+ "\t$second[$exception.type]\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/try_exception_scope.p",
				content
		);
		List<Integer> exceptionOffsets = dollarRootOffsets(content, "exception");
		P3VariableSymbol firstCatch = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(2),
				P3LookupMode.READ
		);
		P3VariableSymbol outer = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol secondCatch = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(5),
				P3LookupMode.READ
		);

		assertNotNull(firstCatch);
		assertNotNull(outer);
		assertNotNull(secondCatch);
		assertFalse(firstCatch.equals(outer));
		assertFalse(firstCatch.equals(secondCatch));
		assertEquals(
				exceptionOffsets.subList(2, 4),
				usageOffsets(findUsages(firstCatch), file)
		);
	}

	public void testNestedTryRestoresOuterExceptionBinding() {
		String content =
				"@main[][locals]\n"
						+ "^try{\n"
						+ "\t^throw[test;outer]\n"
						+ "}{\n"
						+ "\t$before[$exception.type]\n"
						+ "\t^try{\n"
						+ "\t\t^throw[test;inner]\n"
						+ "\t}{\n"
						+ "\t\t$inside[$exception.type]\n"
						+ "\t}\n"
						+ "\t$after[$exception.type]\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/nested_try_exception_scope.p",
				content
		);
		List<Integer> exceptionOffsets = dollarRootOffsets(content, "exception");
		P3VariableSymbol outerBefore = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(0),
				P3LookupMode.READ
		);
		P3VariableSymbol inner = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol outerAfter = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(2),
				P3LookupMode.READ
		);

		assertNotNull(outerBefore);
		assertNotNull(inner);
		assertNotNull(outerAfter);
		assertEquals(outerBefore, outerAfter);
		assertFalse(outerBefore.equals(inner));
		assertEquals(
				List.of(exceptionOffsets.get(0), exceptionOffsets.get(2)),
				usageOffsets(findUsages(outerBefore), file)
		);
	}

	public void testStringMatchIdentityIsLimitedToOwnReplacementBlock() {
		String content =
				"@main[][locals]\n"
						+ "$match[outer]\n"
						+ "$before[$match]\n"
						+ "$text[first 123]\n"
						+ "^text.match[(\\w+)][g]{\n"
						+ "\t$word[$match.1]\n"
						+ "}\n"
						+ "$after[$match]\n"
						+ "^text.match[(\\d+)][g]{\n"
						+ "\t$number[$match.1]\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/string_match_scope.p",
				content
		);
		List<Integer> matchOffsets = dollarRootOffsets(content, "match");
		P3VariableSymbol firstReplacement = resolveSymbol(
				file,
				"match",
				matchOffsets.get(2),
				P3LookupMode.READ
		);
		P3VariableSymbol outer = resolveSymbol(
				file,
				"match",
				matchOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol secondReplacement = resolveSymbol(
				file,
				"match",
				matchOffsets.get(4),
				P3LookupMode.READ
		);

		assertNotNull(firstReplacement);
		assertNotNull(outer);
		assertNotNull(secondReplacement);
		assertFalse(firstReplacement.equals(outer));
		assertFalse(firstReplacement.equals(secondReplacement));
		assertEquals(
				List.of(matchOffsets.get(2)),
				usageOffsets(findUsages(firstReplacement), file)
		);
	}

	public void testIteratorValueHashKeysKeepExactReceiverSource() {
		String content =
				"@main[][locals]\n"
						+ "$first[$.0[$.firstKey[value]]]\n"
						+ "$second[$.0[$.secondKey[value]]]\n"
						+ "^first.foreach[;item]{\n"
						+ "\t$item.firstKey\n"
						+ "}\n"
						+ "^second.foreach[;item]{\n"
						+ "\t$item.secondKey\n"
						+ "}\n";
		configureFile(
				"www/bindings/iterator_hash_key_source.p",
				content
		);
		int firstDefinition =
				content.indexOf("$.firstKey") + "$.".length();
		int secondDefinition =
				content.indexOf("$.secondKey") + "$.".length();
		int firstRead =
				content.indexOf("$item.firstKey") + "$item.".length();
		int secondRead =
				content.indexOf("$item.secondKey") + "$item.".length();

		assertEquals(List.of(firstDefinition), gotoOffsets(firstRead));
		assertEquals(List.of(secondDefinition), gotoOffsets(secondRead));
		assertEquals(List.of(firstRead), gotoOffsets(firstDefinition));
		assertEquals(List.of(secondRead), gotoOffsets(secondDefinition));
	}

	public void testUserIteratorMethodsDoNotBindPlainSelfAndMainArgumentsAcrossMethods() {
		createParser3FileInDir(
				"www/classes/Worker.p",
				"@CLASS\n"
						+ "Worker\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.ready(1)\n"
						+ "\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$key $value $code]\n"
		);
		String content =
				"@CLASS\n"
						+ "Controller\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.worker[^Worker::create[]]\n"
						+ "$MAIN:worker[^Worker::create[]]\n"
						+ "\n"
						+ "@plain[]\n"
						+ "$plainKey[outer]\n"
						+ "$plainData[outer]\n"
						+ "^worker.foreach[plainKey;plainData]{body}\n"
						+ "$result[$plainKey $plainData]\n"
						+ "\n"
						+ "@explicit[][locals]\n"
						+ "$selfKey[outer]\n"
						+ "$selfData[outer]\n"
						+ "^self.worker.foreach[selfKey;selfData]{body}\n"
						+ "$result[$selfKey $selfData]\n"
						+ "$mainKey[outer]\n"
						+ "$mainData[outer]\n"
						+ "^MAIN:worker.foreach[mainKey;mainData]{body}\n"
						+ "$result[$mainKey $mainData]\n";
		VirtualFile file = configureFile(
				"www/bindings/user_iterator_aliases.p",
				content
		);

		assertUserCallArgumentsKeepPreviousBindings(
				file,
				content,
				"^worker.foreach[plainKey;plainData]",
				"plainKey",
				"plainData"
		);
		assertUserCallArgumentsKeepPreviousBindings(
				file,
				content,
				"^self.worker.foreach[selfKey;selfData]",
				"selfKey",
				"selfData"
		);
		assertUserCallArgumentsKeepPreviousBindings(
				file,
				content,
				"^MAIN:worker.foreach[mainKey;mainData]",
				"mainKey",
				"mainData"
		);
	}

	public void testUserMatchMethodDoesNotCreateTemporaryMatchBinding() {
		createParser3FileInDir(
				"www/classes/Matcher.p",
				"@CLASS\n"
						+ "Matcher\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.ready(1)\n"
						+ "\n"
						+ "@match[pattern;code]\n"
						+ "$result[$pattern $code]\n"
		);
		String content =
				"@main[][locals]\n"
						+ "$matcher[^Matcher::create[]]\n"
						+ "$match[outer]\n"
						+ "^matcher.match[test]{\n"
						+ "\t$inside[$match]\n"
						+ "}\n"
						+ "$after[$match]\n";
		VirtualFile file = configureFile(
				"www/bindings/user_match.p",
				content
		);
		List<Integer> matchOffsets = dollarRootOffsets(content, "match");
		P3VariableSymbol assignment = resolveSymbol(
				file,
				"match",
				matchOffsets.get(0),
				P3LookupMode.WRITE
		);
		P3VariableSymbol inside = resolveSymbol(
				file,
				"match",
				matchOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol after = resolveSymbol(
				file,
				"match",
				matchOffsets.get(2),
				P3LookupMode.READ
		);

		assertEquals(assignment, inside);
		assertEquals(assignment, after);
		assertEquals(List.of(matchOffsets.get(0) - 1), gotoOffsets(matchOffsets.get(1)));
		assertEquals(List.of(matchOffsets.get(0) - 1), gotoOffsets(matchOffsets.get(2)));
	}

	public void testStaticUserMatchMethodDoesNotCreateTemporaryMatchBinding() {
		createParser3FileInDir(
				"www/classes/StaticMatcher.p",
				"@CLASS\n"
						+ "StaticMatcher\n"
						+ "\n"
						+ "@match[pattern;code]\n"
						+ "$result[$pattern $code]\n"
		);
		String content =
				"@USE\n"
						+ "/classes/StaticMatcher.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$match[\n"
						+ "\t$.outside_key[value]\n"
						+ "]\n"
						+ "^StaticMatcher:match[test]{\n"
						+ "\t$inside[$match]\n"
						+ "\t$match.<caret>\n"
						+ "}\n"
						+ "$after[$match]\n";
		Set<String> names = completionNames(
				"www/bindings/static_user_match.p",
				content
		);

		assertTrue(
				"Статический пользовательский match должен видеть внешний $match: "
						+ names,
				names.contains("outside_key"));
		assertFalse(
				"Статический пользовательский match не должен создавать runtime-колонки: "
						+ names,
				names.contains("prematch"));
		String configuredContent = content.replace("<caret>", "");
		VirtualFile file = myFixture.getFile().getVirtualFile();
		List<Integer> matchOffsets =
				dollarRootOffsets(configuredContent, "match");
		P3VariableSymbol assignment = resolveSymbol(
				file,
				"match",
				matchOffsets.get(0),
				P3LookupMode.WRITE
		);
		P3VariableSymbol inside = resolveSymbol(
				file,
				"match",
				matchOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol completion = resolveSymbol(
				file,
				"match",
				matchOffsets.get(2),
				P3LookupMode.READ
		);
		P3VariableSymbol after = resolveSymbol(
				file,
				"match",
				matchOffsets.get(3),
				P3LookupMode.READ
		);

		assertEquals(assignment, inside);
		assertEquals(assignment, completion);
		assertEquals(assignment, after);
		assertEquals(
				List.of(matchOffsets.get(0) - 1),
				gotoOffsets(matchOffsets.get(1))
		);
		assertEquals(
				List.of(matchOffsets.get(0) - 1),
				gotoOffsets(matchOffsets.get(3))
		);
		assertEquals(
				matchOffsets,
				usageOffsets(findUsages(assignment), file)
		);
	}

	public void testSystemForCounterStartsAfterRangeArguments() {
		String content =
				"@main[][locals]\n"
						+ "$counter[before]\n"
						+ "^for[counter](0;$counter){\n"
						+ "\t$inside[$counter]\n"
						+ "}\n"
						+ "$after[$counter]\n";
		VirtualFile file = configureFile(
				"www/bindings/system_for_activation.p",
				content
		);
		int parameterOffset =
				content.indexOf("^for[counter]") + "^for[".length();
		List<Integer> counterOffsets = dollarRootOffsets(content, "counter");
		P3VariableSymbol assignment = resolveSymbol(
				file,
				"counter",
				counterOffsets.get(0),
				P3LookupMode.WRITE
		);
		P3VariableSymbol range = resolveSymbol(
				file,
				"counter",
				counterOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol body = resolveSymbol(
				file,
				"counter",
				counterOffsets.get(2),
				P3LookupMode.READ
		);
		P3VariableSymbol after = resolveSymbol(
				file,
				"counter",
				counterOffsets.get(3),
				P3LookupMode.READ
		);

		assertEquals(assignment, range);
		assertFalse(assignment.equals(body));
		assertEquals(body, after);
		assertEquals(List.of(counterOffsets.get(0) - 1), gotoOffsets(counterOffsets.get(1)));
		assertEquals(List.of(parameterOffset), gotoOffsets(counterOffsets.get(2)));
		assertEquals(List.of(parameterOffset), gotoOffsets(counterOffsets.get(3)));
	}

	public void testHashAndTableRuntimeIteratorMethodsCreateBindings() {
		String content =
				"@main[][locals]\n"
						+ "$hashItems[$.first[$.title[value]]]\n"
						+ "^hashItems.foreach[hashKey;hashValue]{\n"
						+ "\t$hashKey\n"
						+ "\t$hashValue.title\n"
						+ "}\n"
						+ "$selected[^hashItems.select[selectKey;selectValue](def $selectValue.title)]\n"
						+ "$selectKey\n"
						+ "$selectValue.title\n"
						+ "$sorted[^hashItems.sort[sortKey;sortValue]{$sortKey}]\n"
						+ "$sortKey\n"
						+ "$sortValue.title\n"
						+ "$tableItems[^table::create{title\n"
						+ "value\n"
						+ "}]\n"
						+ "^tableItems.foreach[rowKey;rowValue]{\n"
						+ "\t$rowKey\n"
						+ "\t$rowValue.title\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/hash_table_iterators.p",
				content
		);

		assertDeclarationUsages(
				file,
				content.indexOf("hashKey;hashValue"),
				dollarRootOffsets(content, "hashKey")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("hashValue]"),
				dollarRootOffsets(content, "hashValue")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("selectKey;selectValue"),
				dollarRootOffsets(content, "selectKey")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("selectValue]"),
				dollarRootOffsets(content, "selectValue")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("sortKey;sortValue"),
				dollarRootOffsets(content, "sortKey")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("sortValue]"),
				dollarRootOffsets(content, "sortValue")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("rowKey;rowValue"),
				dollarRootOffsets(content, "rowKey")
		);
		assertDeclarationUsages(
				file,
				content.indexOf("rowValue]"),
				dollarRootOffsets(content, "rowValue")
		);
	}

	public void testHashfileForeachBindsButSelectDoesNot() {
		String content =
				"@main[][locals]\n"
						+ "$store[^hashfile::open[test_data]]\n"
						+ "^store.foreach[fileKey;fileValue]{\n"
						+ "\t$fileKey\n"
						+ "\t$fileValue\n"
						+ "}\n"
						+ "$selectKey[outer]\n"
						+ "$selectValue[outer]\n"
						+ "$selected[^store.select[selectKey;selectValue](1)]\n"
						+ "$result[$selectKey $selectValue]\n";
		VirtualFile file = configureFile(
				"www/bindings/hashfile_iterators.p",
				content
		);
		int fileKeyDeclaration = content.indexOf("fileKey;fileValue");
		int fileValueDeclaration = content.indexOf("fileValue]");
		int selectKeyDeclaration = content.indexOf("selectKey;selectValue");
		int selectValueDeclaration = content.indexOf("selectValue]");

		assertDeclarationUsages(
				file,
				fileKeyDeclaration,
				dollarRootOffsets(content, "fileKey")
		);
		assertDeclarationUsages(
				file,
				fileValueDeclaration,
				dollarRootOffsets(content, "fileValue")
		);
		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, selectKeyDeclaration)
		);
		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, selectValueDeclaration)
		);
	}

	public void testCacheExceptionIdentityIsLimitedToCatchBlock() {
		String content =
				"@main[][locals]\n"
						+ "$exception[outer]\n"
						+ "^cache[test.cache](0){\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$caught[$exception.type]\n"
						+ "\t$exception.handled(1)\n"
						+ "}\n"
						+ "$after[$exception]\n";
		VirtualFile file = configureFile(
				"www/bindings/cache_exception_scope.p",
				content
		);
		List<Integer> exceptionOffsets = dollarRootOffsets(content, "exception");
		P3VariableSymbol outer = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(0),
				P3LookupMode.WRITE
		);
		P3VariableSymbol catchSymbol = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol after = resolveSymbol(
				file,
				"exception",
				exceptionOffsets.get(3),
				P3LookupMode.READ
		);

		assertFalse(outer.equals(catchSymbol));
		assertEquals(outer, after);
		assertEquals(
				exceptionOffsets.subList(1, 3),
				usageOffsets(findUsages(catchSymbol), file)
		);
	}

	public void testNestedStringMatchRestoresOuterBinding() {
		String content =
				"@main[][locals]\n"
						+ "$text[first 123]\n"
						+ "^text.match[(\\w+)][g]{\n"
						+ "\t$before[$match.1]\n"
						+ "\t^text.match[(\\d+)][g]{\n"
						+ "\t\t$inside[$match.1]\n"
						+ "\t}\n"
						+ "\t$after[$match.1]\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/nested_match_scope.p",
				content
		);
		List<Integer> matchOffsets = dollarRootOffsets(content, "match");
		P3VariableSymbol outerBefore = resolveSymbol(
				file,
				"match",
				matchOffsets.get(0),
				P3LookupMode.READ
		);
		P3VariableSymbol inner = resolveSymbol(
				file,
				"match",
				matchOffsets.get(1),
				P3LookupMode.READ
		);
		P3VariableSymbol outerAfter = resolveSymbol(
				file,
				"match",
				matchOffsets.get(2),
				P3LookupMode.READ
		);

		assertEquals(outerBefore, outerAfter);
		assertFalse(outerBefore.equals(inner));
		assertEquals(
				List.of(matchOffsets.get(0), matchOffsets.get(2)),
				usageOffsets(findUsages(outerBefore), file)
		);
	}

	public void testTemporaryPrefixCheckDoesNotResolveUnrelatedIterators() {
		createParser3FileInDir(
				"www/classes/PrefixWorker.p",
				"@CLASS\n"
						+ "PrefixWorker\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$key $value $code]\n"
		);
		createParser3FileInDir(
				"www/classes/PrefixProvider.p",
				"@CLASS\n"
						+ "PrefixProvider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@GET_worker[]\n"
						+ "$result[^PrefixWorker::create[]]\n"
		);
		String content =
				"@USE\n"
						+ "/classes/PrefixWorker.p\n"
						+ "/classes/PrefixProvider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^PrefixProvider::create[]]\n"
						+ "^provider.worker.foreach[;item]{\n"
						+ "\t$item\n"
						+ "}\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$exception.type\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/temporary_prefix_fast_path.p",
				content
		);
		int exceptionOffset = content.indexOf("$exception") + 3;

		P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			assertTrue(
					P3VariableIndex.getInstance(getProject())
							.hasImplicitTemporaryVariablePrefix(
									file,
									exceptionOffset,
									"exc"));
			Map<String, Long> metrics =
					P3CompletionPerfLog.snapshotMetrics();
			assertEquals(
					"Проверка временного prefix не должна читать проектные индексы: "
							+ metrics,
					0L,
					metrics.getOrDefault("index.getFileData.calls", 0L)
							.longValue());
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testIteratorReverseKeyNavigationDoesNotMixContainerAndElementKeys() {
		String content =
				"@main[][locals]\n"
						+ "$items[\n"
						+ "\t$.title[container]\n"
						+ "\t$.0[$.title[element]]\n"
						+ "]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$item.title\n"
						+ "}\n";
		configureFile(
				"www/bindings/iterator_hash_key_levels.p",
				content
		);
		int containerDefinition =
				content.indexOf("$.title") + "$.".length();
		int elementDefinition =
				content.indexOf("$.title", containerDefinition) + "$.".length();
		int elementRead =
				content.indexOf("$item.title") + "$item.".length();

		assertEquals(List.of(elementDefinition), gotoOffsets(elementRead));
		assertEquals(List.of(elementRead), gotoOffsets(elementDefinition));
		assertEquals(List.of(), gotoOffsets(containerDefinition));
	}

	public void testStableOperationModelRejectsKnownUserIteratorMethods() {
		String content =
				"@main[][locals]\n"
						+ "$worker[^Worker::create[]]\n"
						+ "$key[outer]\n"
						+ "$data[outer]\n"
						+ "^worker.foreach[key;data]{body}\n"
						+ "$result[$key $data]\n";

		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(content);
		P3ParserOperation call = parsed.operations.stream()
				.filter(operation -> operation.startOffset
						== content.indexOf("^worker.foreach"))
				.findFirst()
				.orElseThrow();

		assertFalse(
				"Известный пользовательский Worker.foreach не должен индексироваться как binding",
				call instanceof P3IteratorBindingOperation
		);
		int keyArgumentOffset =
				content.indexOf("key;data", content.indexOf("^worker.foreach"));
		int dataArgumentOffset = keyArgumentOffset + "key;".length();
		assertFalse(
				"Аргумент key пользовательского метода не должен становиться declaration",
				parsed.variables.getOrDefault("key", List.of()).stream()
						.anyMatch(record -> record.offset == keyArgumentOffset)
		);
		assertFalse(
				"Аргумент data пользовательского метода не должен становиться declaration",
				parsed.variables.getOrDefault("data", List.of()).stream()
						.anyMatch(record -> record.offset == dataArgumentOffset)
		);
	}

	public void testStableOperationModelKeepsOnlySupportedKnownBuiltinBindings() {
		String content =
				"@main[][locals]\n"
						+ "$array[^array::create[]]\n"
						+ "$table[^table::create{value\nfirst\n}]\n"
						+ "^array.foreach[;arrayValue]{body}\n"
						+ "^table.foreach[;tableValue]{body}\n"
						+ "^table.select[condition;selectedValue]{body}\n";

		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(content);

		assertTrue(isBindingAt(parsed.operations, content.indexOf("^array.foreach")));
		assertTrue(isBindingAt(parsed.operations, content.indexOf("^table.foreach")));
		assertFalse(
				"table.select не создаёт iterator-параметры",
				isBindingAt(parsed.operations, content.indexOf("^table.select"))
		);
		assertTrue(parsed.variables.containsKey("arrayValue"));
		assertTrue(parsed.variables.containsKey("tableValue"));
		assertFalse(parsed.variables.containsKey("selectedValue"));
	}

	public void testIteratorOperationReadsReceiverAndWritesBindingParameters() {
		String content =
				"@main[][locals]\n"
						+ "$items[$.0[value]]\n"
						+ "^items.foreach[key;value]{\n"
						+ "\t$value\n"
						+ "}\n";
		P3IteratorBindingOperation binding =
				P3VariableFileIndex.parseOperationsFromText(content)
						.stream()
						.filter(P3IteratorBindingOperation.class::isInstance)
						.map(P3IteratorBindingOperation.class::cast)
						.findFirst()
						.orElseThrow();
		P3VariableOccurrence valueBinding =
				P3VariableOccurrence.fromIteratorValueBinding(binding, null);
		P3VariableOccurrence receiver =
				P3VariableOccurrence.fromOperation(binding, binding.root, null, null);

		assertEquals(
				"Receiver iterator-операции должен индексироваться как чтение",
				P3LookupMode.READ,
				receiver.lookupMode);
		assertEquals(
				"Сама binding-операция сохраняет совместимый режим записи",
				P3LookupMode.WRITE,
				binding.lookupMode);
		assertNotNull(valueBinding);
		assertEquals(
				"Параметр iterator-binding должен оставаться записью",
				P3LookupMode.WRITE,
				valueBinding.lookupMode);
		assertEquals(binding.valueParameterOffset, valueBinding.offset);
		assertEquals(binding.bindingStartOffset, valueBinding.bindingOffset);
	}

	public void testStableIndexKeepsMethodBindingRecordsLocalWithoutLocals() {
		String content =
				"@main[]\n"
						+ "$items[^array::create[]]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$item.inside[value]\n"
						+ "}\n"
						+ "$item.after\n";
		int declarationOffset =
				content.indexOf("^items.foreach[;item]")
						+ "^items.foreach[;".length();
		int insideOffset = content.indexOf("$item.inside");
		int afterOffset = content.indexOf("$item.after");

		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(content);
		List<P3VariableFileIndex.VariableRecord> records =
				parsed.variables.getOrDefault("item", List.of());
		assertTrue(
				"Iterator declaration должен быть method-local даже без locals",
				records.stream().anyMatch(record ->
						record.offset == declarationOffset && record.isLocal)
		);
		assertTrue(
				"Запись через iterator identity должна оставаться method-local",
				records.stream().anyMatch(record ->
						record.offset == insideOffset && record.isLocal)
		);
		List<P3VariableOccurrence> occurrences =
				P3VariableFileIndex.buildOccurrencesFromOperations(
						P3VariableFileIndex.parseCompletedOperationsFromText(content),
						parsed.variables,
						null);
		assertTrue(
				"Occurrence iterator declaration должен иметь local=true",
				occurrences.stream().anyMatch(occurrence ->
						occurrence.kind == P3VariableOccurrence.Kind.ITERATOR_BINDING
								&& occurrence.provenance.offset == declarationOffset
								&& occurrence.local)
		);
		assertTrue(
				"Последующее чтение той же iterator identity должно оставаться method-local",
				occurrences.stream().anyMatch(occurrence ->
						occurrence.offset == afterOffset
								&& occurrence.varKey.equals("item")
								&& occurrence.local)
		);
	}

	public void testProjectAwareModelRejectsIndexedUserIteratorThroughGetter() {
		createParser3FileInDir(
				"www/classes/Worker.p",
				"@CLASS\n"
						+ "Worker\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@foreach[key;value]\n"
						+ "$result[$key $value]\n"
		);
		createParser3FileInDir(
				"www/classes/Provider.p",
				"@CLASS\n"
						+ "Provider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@GET_worker[]\n"
						+ "$result[^Worker::create[]]\n"
		);
		String content =
				"@USE\n"
						+ "/classes/Worker.p\n"
						+ "/classes/Provider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^Provider::create[]]\n"
						+ "^provider.worker.foreach[;item]{\n"
						+ "\t$item\n"
						+ "}\n";
		VirtualFile file = configureFile(
				"www/bindings/indexed_user_iterator.p",
				content
		);
		P3OperationFileIndex.OperationInfo binding =
				P3OperationFileIndex.buildOperationDataFromText(content)
						.values()
						.stream()
						.flatMap(List::stream)
						.filter(operation ->
								operation.kind
										== P3OperationFileIndex.OperationKind.ITERATOR_BINDING)
						.findFirst()
						.orElseThrow();

		assertFalse(
				"Getter с типом Worker должен исключить пользовательский foreach",
				P3VariableIndex.getInstance(getProject())
						.supportsImplicitBinding(file, binding)
		);
	}

	public void testRejectedProjectAwareIteratorDoesNotRelocalizePlainVariable() {
		createParser3FileInDir(
				"www/classes/WorkerForScope.p",
				"@CLASS\n"
						+ "WorkerForScope\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@foreach[key;value]\n"
						+ "$result[$key $value]\n"
		);
		createParser3FileInDir(
				"www/classes/ProviderForScope.p",
				"@CLASS\n"
						+ "ProviderForScope\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@GET_worker[]\n"
						+ "$result[^WorkerForScope::create[]]\n"
		);
		String content =
				"@USE\n"
						+ "/classes/WorkerForScope.p\n"
						+ "/classes/ProviderForScope.p\n"
						+ "\n"
						+ "@main[]\n"
						+ "$item[\n"
						+ "\t$.global_key[value]\n"
						+ "]\n"
						+ "$provider[^ProviderForScope::create[]]\n"
						+ "^provider.worker.foreach[;item]{\n"
						+ "\t$item.global_key\n"
						+ "}\n"
						+ "$item.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/rejected_user_iterator_scope.p",
				content
		);

		assertTrue(
				"Отклонённый пользовательский foreach не должен превращать $item в local: "
						+ names,
				names.contains("global_key"));
		String configuredContent = content.replace("<caret>", "");
		assertEquals(
				"Навигация после отклонённого foreach должна вести к обычному присваиванию",
				List.of(configuredContent.indexOf("$item[")),
				gotoOffsets(configuredContent.lastIndexOf("$item.") + 1)
		);
	}

	public void testMethodBindingDoesNotLeakThroughUseWithoutLocals() {
		createParser3FileInDir(
				"www/bindings/binding_provider.p",
				"@provide[]\n"
						+ "$items[^array::create[]]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$item.scoped[value]\n"
						+ "}\n"
		);
		String content =
				"@main[][locals]\n"
						+ "^use[binding_provider.p]\n"
						+ "$item.scoped\n";
		configureFile(
				"www/bindings/binding_consumer.p",
				content
		);

		assertEquals(
				"Iterator identity из другого метода не должна быть глобальной",
				List.of(),
				gotoOffsets(content.indexOf("$item.scoped") + 1)
		);
	}

	public void testMethodResultCopiesExceptionBindingShape() {
		Set<String> names = completionNames(
				"www/bindings/exception_method_result.p",
				"@build[]\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$result[$exception]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(names.toString(), names.contains("type"));
		assertTrue(names.toString(), names.contains("handled"));
	}

	public void testMethodResultCopiesMatchBindingShape() {
		Set<String> names = completionNames(
				"www/bindings/match_method_result.p",
				"@build[][locals]\n"
						+ "$text[test]\n"
						+ "^text.match[(t)][g]{\n"
						+ "\t$result[$match]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(names.toString(), names.contains("1"));
		assertTrue(names.toString(), names.contains("match"));
		assertTrue(names.toString(), names.contains("postmatch"));
	}

	public void testMethodResultDoesNotUseExpiredExceptionBinding() {
		Set<String> names = completionNames(
				"www/bindings/expired_exception_method_result.p",
				"@build[][locals]\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$inside[$exception.type]\n"
						+ "}\n"
						+ "$result[$exception]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n"
		);

		assertFalse(
				"Завершившийся catch не должен задавать форму result за пределами scope: "
						+ names,
				names.contains("handled"));
	}

	public void testValueGraphAliasUsesActiveExceptionBindingIdentity() {
		String content =
				"@main[]\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$copy[$exception]\n"
						+ "\t$copy.extra[value]\n"
						+ "\t$copy.type\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));
		P3ValueId exceptionId = graph.iteratorValueId(null, "main", "exception");
		P3ValueId copyId = graph.valueId("$copy");

		assertEquals(
				"Reference-alias временного binding должен сохранять тот же ValueId",
				exceptionId,
				copyId);
		assertTrue(
				"Reference-alias должен сохранять intrinsic shape exception",
				graph.valueShape("$copy").hasKey("type"));
		assertTrue(
				"Запись через reference-alias должна менять binding value",
				graph.iteratorValueShape(null, "main", "exception").hasKey("extra"));
	}

	public void testActiveIteratorBindingWinsOverEarlierAliasWithSameName() {
		String content =
				"@main[][locals]\n"
						+ "$outside[$.outside_key[value]]\n"
						+ "$item[$outside]\n"
						+ "$items[$.0[$.inside_key[value]]]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$copy[$item]\n"
						+ "\t$copy.extra_key[value]\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));
		P3ValueId iteratorId = graph.iteratorValueId(null, "main", "item");
		P3ValueId copyId = graph.valueId("$copy");

		assertEquals(
				"Активный iterator-binding должен выигрывать у старого alias того же имени",
				iteratorId,
				copyId);
		assertTrue(
				"Запись через alias должна менять текущее значение iterator-binding",
				graph.iteratorValueShape(null, "main", "item")
						.hasKey("extra_key"));
		assertFalse(
				"Старое значение не должно получать ключ из активного iterator-binding",
				graph.valueShape("$outside").hasKey("extra_key"));
	}

	public void testNestedIteratorValueAliasKeepsNestedShape() {
		Set<String> names = completionNames(
				"www/bindings/nested_iterator_value_alias.p",
				"@main[][locals]\n"
						+ "$items[\n"
						+ "\t$.0[\n"
						+ "\t\t$.details[\n"
						+ "\t\t\t$.title[value]\n"
						+ "\t\t]\n"
						+ "\t]\n"
						+ "]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$copy[$item.details]\n"
						+ "\t$copy.<caret>\n"
						+ "}\n"
		);

		assertTrue(
				"Alias вложенного значения iterator-а должен сохранять его форму: "
						+ names,
				names.contains("title"));
	}

	public void testAliasTargetResetDoesNotOverwriteSourceIdentity() {
		String content =
				"@main[][locals]\n"
						+ "$source.name[one]\n"
						+ "$alias[$source]\n"
						+ "$alias[^hash::create[]]\n"
						+ "$alias.new_key[two]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertTrue(
				"Исходное значение должно сохранить собственный ключ",
				graph.valueShape("$source").hasKey("name"));
		assertFalse(
				"Переприсвоение alias не должно менять исходное значение",
				graph.valueShape("$source").hasKey("new_key"));
		assertTrue(
				"После корневого переприсвоения alias должен получить новую identity",
				graph.valueShape("$alias").hasKey("new_key"));
		assertFalse(
				"Новая identity alias не должна наследовать старую форму source",
				graph.valueShape("$alias").hasKey("name"));
	}

	public void testAliasTargetResetClearsOldNestedExpressionIdentity() {
		String content =
				"@main[][locals]\n"
						+ "$source.child.old_key[one]\n"
						+ "$alias[$source]\n"
						+ "$alias[^hash::create[]]\n"
						+ "$alias.child.new_key[two]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertTrue(
				"Исходное вложенное значение должно сохранить старый ключ",
				graph.valueShape("$source.child").hasKey("old_key"));
		assertFalse(
				"Сброшенный alias не должен сохранять старую nested identity",
				graph.valueShape("$alias.child").hasKey("old_key"));
		assertTrue(
				"Новое вложенное значение alias должно получить свой ключ",
				graph.valueShape("$alias.child").hasKey("new_key"));
		assertFalse(
				"Запись через сброшенный alias не должна менять source",
				graph.valueShape("$source.child").hasKey("new_key"));
	}

	public void testCopyTargetResetDetachesNestedSharingFromSource() {
		String content =
				"@main[][locals]\n"
						+ "$source.child.old_key[one]\n"
						+ "$copy[^hash::create[$source]]\n"
						+ "$copy[^hash::create[]]\n"
						+ "$source.child.later_key[two]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertFalse(
				"Новый copy не должен сохранять nested identity предыдущего значения",
				graph.valueShape("$copy.child").hasKey("old_key"));
		assertFalse(
				"Изменения source после сброса copy не должны попадать в новый copy",
				graph.valueShape("$copy.child").hasKey("later_key"));
		assertTrue(
				"Source должен сохранить собственную последующую мутацию",
				graph.valueShape("$source.child").hasKey("later_key"));
	}

	public void testNestedCopyTargetResetDetachesOnlyReplacedPath() {
		String content =
				"@main[][locals]\n"
						+ "$source.child.old_key[one]\n"
						+ "$source.sibling.keep_key[one]\n"
						+ "$copy[^hash::create[$source]]\n"
						+ "$copy.child[text]\n"
						+ "$source.child.later_key[two]\n"
						+ "$source.sibling.later_key[two]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertFalse(
				"Заменённый nested path copy не должен сохранять старую форму",
				graph.valueShape("$copy.child").hasKey("old_key"));
		assertFalse(
				"Заменённый nested path copy должен отсоединиться от source",
				graph.valueShape("$copy.child").hasKey("later_key"));
		assertTrue(
				"Незаменённый соседний path должен сохранить известную форму",
				graph.valueShape("$copy.sibling").hasKey("keep_key"));
		assertTrue(
				"Незаменённый соседний path должен сохранить shallow sharing",
				graph.valueShape("$copy.sibling").hasKey("later_key"));
	}

	public void testNestedWriteThroughAliasReplacesSourcePathShape() {
		String content =
				"@main[][locals]\n"
						+ "$source.child.old_key[one]\n"
						+ "$alias[$source]\n"
						+ "$alias.child[text]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertFalse(
				"Присваивание через alias должно заменить nested shape source",
				graph.valueShape("$source.child").hasKey("old_key"));
		assertFalse(
				"Alias должен видеть заменённое значение без старых ключей",
				graph.valueShape("$alias.child").hasKey("old_key"));
	}

	public void testNestedIteratorWriteReplacesElementPathShape() {
		String content =
				"@main[][locals]\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$item.child.old_key[one]\n"
						+ "\t$item.child[text]\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));
		Map<String, ru.artlebedev.parser3.index.P3HashEntry> elementKeys =
				graph.elementShape("$items").toHashKeys(null);

		assertNotNull(elementKeys);
		assertNotNull(elementKeys.get("child"));
		assertTrue(
				"Заменённый child должен остаться известным ключом элемента",
				elementKeys.containsKey("child"));
		assertTrue(
				"После замены child не должен сохранять старые nested keys",
				elementKeys.get("child").nestedKeys == null
						|| !elementKeys.get("child").nestedKeys.containsKey("old_key"));
	}

	public void testAliasSelfCopyReadsOldValueBeforeRebindingTarget() {
		String content =
				"@main[][locals]\n"
						+ "$source.name[one]\n"
						+ "$alias[$source]\n"
						+ "$alias[^hash::create[$alias]]\n"
						+ "$alias.own_key[two]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertTrue(
				"Self-copy должен получить форму старого значения alias",
				graph.valueShape("$alias").hasKey("name"));
		assertTrue(
				"После self-copy alias должен иметь собственную новую форму",
				graph.valueShape("$alias").hasKey("own_key"));
		assertFalse(
				"Мутация нового copy не должна менять старый source",
				graph.valueShape("$source").hasKey("own_key"));
	}

	public void testIteratorRootAssignmentRebindsVariableWithoutMutatingElement() {
		String content =
				"@main[][locals]\n"
						+ "^items.foreach[;source]{\n"
						+ "\t$source.old_key[one]\n"
						+ "}\n"
						+ "^items.foreach[;item]{\n"
						+ "\t$item[^hash::create[]]\n"
						+ "\t$item.new_key[two]\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));
		P3ValueGraph.ValueShape itemShape =
				graph.iteratorValueShape(null, "main", "item");
		P3ValueGraph.ValueShape elementShape = graph.elementShape("$items");

		assertTrue(
				"После корневого присваивания binding должен иметь новую форму",
				itemShape.hasKey("new_key"));
		assertFalse(
				"Новая форма binding не должна наследовать старый элемент",
				itemShape.hasKey("old_key"));
		assertTrue(
				"Исходный элемент должен сохранить старую форму",
				elementShape.hasKey("old_key"));
		assertFalse(
				"Запись через перепривязанный item не должна менять элемент коллекции",
				elementShape.hasKey("new_key"));
	}

	public void testValueGraphDoesNotLeakTemporaryBindingIntoAliasAfterScope() {
		String content =
				"@main[]\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$exception.type\n"
						+ "}\n"
						+ "$copy[$exception]\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));
		P3ValueId exceptionId = graph.iteratorValueId(null, "main", "exception");
		P3ValueId copyId = graph.valueId("$copy");

		assertFalse(
				"Alias после завершения scope не должен получать временный ValueId",
				exceptionId.equals(copyId));
		assertFalse(
				"Alias после завершения scope не должен получать intrinsic shape exception",
				graph.valueShape("$copy").hasKey("type"));
	}

	public void testValueGraphCopySnapshotsActiveMatchBindingShape() {
		String content =
				"@main[][locals]\n"
						+ "$text[test]\n"
						+ "^text.match[(t)][g]{\n"
						+ "\t$copy[^table::create[$match]]\n"
						+ "\t$copy.match\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertTrue(
				"Copy временного binding должен сохранять intrinsic shape match",
				graph.valueResolvedShape("$copy").columns != null
						&& graph.valueResolvedShape("$copy").columns.contains("match"));
	}

	public void testMethodResultKeepsExceptionBindingShapeThroughAlias() {
		Set<String> names = completionNames(
				"www/bindings/exception_method_result_alias.p",
				"@build[]\n"
						+ "^try{\n"
						+ "\t^throw[test;failure]\n"
						+ "}{\n"
						+ "\t$copy[$exception]\n"
						+ "\t$result[$copy]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(names.toString(), names.contains("type"));
		assertTrue(names.toString(), names.contains("handled"));
	}

	public void testMethodResultKeepsMatchBindingShapeThroughTableCopy() {
		Set<String> names = completionNames(
				"www/bindings/match_method_result_copy.p",
				"@build[][locals]\n"
						+ "$text[test]\n"
						+ "^text.match[(t)][g]{\n"
						+ "\t$copy[^table::create[$match]]\n"
						+ "\t$result[$copy]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(names.toString(), names.contains("1"));
		assertTrue(names.toString(), names.contains("match"));
		assertTrue(names.toString(), names.contains("postmatch"));
	}

	public void testMethodResultGuardedEmptyHashFallbackKeepsPreviousShape() {
		String content =
				"@build[]\n"
						+ "$result[\n"
						+ "\t$.id[1]\n"
						+ "\t$.title[test]\n"
						+ "]\n"
						+ "^if(!$result){\n"
						+ "\t$result[^hash::create[]]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/guarded_empty_hash_result.p",
				content
		);

		assertTrue(names.toString(), names.contains("id"));
		assertTrue(names.toString(), names.contains("title"));
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);
		assertTrue(effectKeys.toString(), effectKeys.contains("id"));
		assertTrue(effectKeys.toString(), effectKeys.contains("title"));
	}

	public void testMethodResultAssignmentInsideUnrelatedIfKeepsPreviousAndNewShape() {
		String content =
				"@build[flag]\n"
						+ "$result[\n"
						+ "\t$.old_key[old]\n"
						+ "]\n"
						+ "^if($flag){\n"
						+ "\t$result[^hash::create[\n"
						+ "\t\t$.new_key[new]\n"
						+ "\t]]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[1]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/unrelated_if_result_assignment.p",
				content
		);

		assertTrue(names.toString(), names.contains("old_key"));
		assertTrue(names.toString(), names.contains("new_key"));
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);
		assertTrue(effectKeys.toString(), effectKeys.contains("old_key"));
		assertTrue(effectKeys.toString(), effectKeys.contains("new_key"));
	}

	public void testMethodResultAssignmentsInsideBothIfBranchesKeepPreviousShape() {
		String content =
				"@build[flag]\n"
						+ "$result[$.old_key[old]]\n"
						+ "^if($flag){\n"
						+ "\t$result[$.true_key[true]]\n"
						+ "}{\n"
						+ "\t$result[$.false_key[false]]\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[1]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/both_if_branches_result_assignment.p",
				content
		);

		assertTrue(names.toString(), names.contains("old_key"));
		assertTrue(names.toString(), names.contains("true_key"));
		assertTrue(names.toString(), names.contains("false_key"));
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);
		assertTrue(effectKeys.toString(), effectKeys.contains("old_key"));
		assertTrue(effectKeys.toString(), effectKeys.contains("true_key"));
		assertTrue(effectKeys.toString(), effectKeys.contains("false_key"));
	}

	public void testMethodParameterKeepsCallSiteShapeAfterAssignmentInsideAnyIf() {
		Set<String> names = completionNames(
				"www/bindings/parameter_shape_after_any_if.p",
				"@use_setting[setting;flag]\n"
						+ "^if($flag){\n"
						+ "\t$setting[^hash::create[]]\n"
						+ "}\n"
						+ "$setting.<caret>\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$source[\n"
						+ "\t$.update[1]\n"
						+ "\t$.delete[1]\n"
						+ "]\n"
						+ "^use_setting[$source;1]\n"
		);

		assertTrue(names.toString(), names.contains("update"));
		assertTrue(names.toString(), names.contains("delete"));
	}

	public void testExternalMethodConditionalResultKeepsPreviousAndBranchShape() {
		createParser3FileInDir(
				"www/classes/ConditionalProvider.p",
				"@CLASS\n"
						+ "ConditionalProvider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@build[flag]\n"
						+ "$result[$.old_key[old]]\n"
						+ "^if($flag){\n"
						+ "\t$result[^hash::create[$.new_key[new]]]\n"
						+ "}\n"
		);
		Set<String> names = completionNames(
				"www/bindings/external_conditional_result.p",
				"@USE\n"
						+ "/classes/ConditionalProvider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^ConditionalProvider::create[]]\n"
						+ "$value[^provider.build[1]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(names.toString(), names.contains("old_key"));
		assertTrue(names.toString(), names.contains("new_key"));
	}

	public void testExternalMethodConditionalHashKeepsPreviousTableColumns() {
		String providerContent =
				"@CLASS\n"
						+ "ConditionalTableProvider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@build[flag]\n"
						+ "$result[^table::create{id\tname}]\n"
						+ "^if($flag){\n"
						+ "\t$result[$.branch_key[value]]\n"
						+ "}\n";
		VirtualFile providerFile = createParser3FileInDir(
				"www/classes/ConditionalTableProvider.p",
				providerContent
		);
		P3ResolvedValue operationResult = operationMethodResultValue(providerContent, "build");
		assertNotNull(operationResult.columns);
		assertTrue(operationResult.columns.toString(), operationResult.columns.contains("id"));
		assertTrue(operationResult.columns.toString(), operationResult.columns.contains("name"));
		assertNotNull(operationResult.hashKeys);
		assertTrue(operationResult.hashKeys.toString(), operationResult.hashKeys.containsKey("branch_key"));
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3MethodDeclaration indexedMethod = P3MethodIndex.getInstance(getProject())
				.findInFile(providerFile)
				.stream()
				.filter(method -> "build".equals(method.getName()))
				.findFirst()
				.orElseThrow();
		assertNotNull(indexedMethod.getInferredResult());
		assertNotNull(indexedMethod.getInferredResult().columns);
		assertTrue(indexedMethod.getInferredResult().columns.toString(),
				indexedMethod.getInferredResult().columns.contains("id"));
		assertTrue(indexedMethod.getInferredResult().columns.toString(),
				indexedMethod.getInferredResult().columns.contains("name"));
		String callContent =
				"@USE\n"
						+ "/classes/ConditionalTableProvider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^ConditionalTableProvider::create[]]\n"
						+ "$value[^provider.build[1]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/external_conditional_table_result.p",
				callContent
		);

		assertTrue(names.toString(), names.contains("id"));
		assertTrue(names.toString(), names.contains("name"));
		assertTrue(names.toString(), names.contains("branch_key"));
	}

	public void testConditionalAssignmentKeepsMergedShapeAndRemainsNavigationTarget() {
		String content =
				"@main[flag]\n"
						+ "$value[$.old_key[old]]\n"
						+ "^if($flag){\n"
						+ "\t$value[$.new_key[new]]\n"
						+ "}\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/conditional_assignment_navigation.p",
				content
		);
		assertTrue(names.toString(), names.contains("old_key"));
		assertTrue(names.toString(), names.contains("new_key"));

		String configuredContent = content.replace("<caret>", "");
		VirtualFile file = myFixture.getFile().getVirtualFile();
		List<Integer> offsets = dollarRootOffsets(configuredContent, "value");
		assertEquals(3, offsets.size());
		assertEquals(
				List.of(offsets.get(1) - 1),
				gotoOffsets(offsets.get(2))
		);
		P3VariableSymbol conditionalDefinition = resolveSymbol(
				file,
				"value",
				offsets.get(1),
				P3LookupMode.WRITE
		);
		P3VariableSymbol read = resolveSymbol(
				file,
				"value",
				offsets.get(2),
				P3LookupMode.READ
		);
		assertEquals(conditionalDefinition, read);
	}

	public void testNestedIfAndConditionalScalarKeepPreviousShape() {
		String content =
				"@build[first;second]\n"
						+ "$result[$.old_key[old]]\n"
						+ "^if($first){\n"
						+ "\t^if($second){\n"
						+ "\t\t$result[text]\n"
						+ "\t}\n"
						+ "}\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[1;1]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/nested_if_scalar_result_assignment.p",
				content
		);
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);

		assertTrue(names.toString(), names.contains("old_key"));
		assertTrue(effectKeys.toString(), effectKeys.contains("old_key"));
	}

	public void testCommentedIfDoesNotMakeFollowingAssignmentConditional() {
		String content =
				"@build[flag]\n"
						+ "$result[$.old_key[old]]\n"
						+ "#^if($flag){$result[$.comment_key[value]]}\n"
						+ "$result[^hash::create[]]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[1]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/commented_if_before_reset.p",
				content
		);

		assertFalse(names.toString(), names.contains("old_key"));
		assertFalse(names.toString(), names.contains("comment_key"));
	}

	public void testConditionalAliasMergesTargetWithoutMutatingSourceIdentity() {
		String content =
				"@main[flag][locals]\n"
						+ "$source[$.source_key[value]]\n"
						+ "$target[$.old_key[value]]\n"
						+ "^if($flag){\n"
						+ "\t$target[$source]\n"
						+ "\t$target.branch_key[value]\n"
						+ "}\n";
		P3ValueGraph graph = P3ValueGraph.fromOperations(
				P3VariableFileIndex.parseOperationsFromText(content));

		assertTrue(graph.valueShape("$target").hasKey("old_key"));
		assertTrue(graph.valueShape("$target").hasKey("source_key"));
		assertTrue(graph.valueShape("$target").hasKey("branch_key"));
		assertTrue(graph.valueShape("$source").hasKey("source_key"));
		assertFalse(graph.valueShape("$source").hasKey("old_key"));
		assertFalse(graph.valueShape("$source").hasKey("branch_key"));
	}

	public void testMethodResultUnconditionalEmptyHashDropsPreviousShape() {
		String content =
				"@build[]\n"
						+ "$result[\n"
						+ "\t$.id[1]\n"
						+ "\t$.title[test]\n"
						+ "]\n"
						+ "$result[^hash::create[]]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/unconditional_empty_hash_result.p",
				content
		);

		assertFalse(names.toString(), names.contains("id"));
		assertFalse(names.toString(), names.contains("title"));
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);
		assertFalse(effectKeys.toString(), effectKeys.contains("id"));
		assertFalse(effectKeys.toString(), effectKeys.contains("title"));
	}

	public void testMethodResultNonEmptyHashResetKeepsOnlyNewShape() {
		String content =
				"@build[]\n"
						+ "$result[\n"
						+ "\t$.old_key[old]\n"
						+ "]\n"
						+ "$result[^hash::create[\n"
						+ "\t$.new_key[new]\n"
						+ "]]\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$value[^build[]]\n"
						+ "$value.<caret>\n";
		Set<String> names = completionNames(
				"www/bindings/non_empty_hash_result_reset.p",
				content
		);

		assertTrue(names.toString(), names.contains("new_key"));
		assertFalse(names.toString(), names.contains("old_key"));
		Set<String> effectKeys = operationMethodResultKeys(
				content.replace("<caret>", ""),
				"build"
		);
		assertTrue(effectKeys.toString(), effectKeys.contains("new_key"));
		assertFalse(effectKeys.toString(), effectKeys.contains("old_key"));
	}

	public void testHashLiteralPseudoKeyIsNotCopySource() {
		List<P3ParserOperation> literalOperations =
				P3VariableFileIndex.parseOperationsFromText(
						"@main[]\n"
								+ "$value[^hash::create[\n"
								+ "\t$.new_key[new]\n"
								+ "]]\n"
				);
		P3CopyOperation literalCopy = literalOperations.stream()
				.filter(P3CopyOperation.class::isInstance)
				.map(P3CopyOperation.class::cast)
				.findFirst()
				.orElseThrow();
		assertNull(literalCopy.sourceExpression);

		List<P3ParserOperation> sourceOperations =
				P3VariableFileIndex.parseOperationsFromText(
						"@main[]\n"
								+ "$source[$.id[1]]\n"
								+ "$value[^hash::create[$source]]\n"
				);
		P3CopyOperation sourceCopy = sourceOperations.stream()
				.filter(P3CopyOperation.class::isInstance)
				.map(P3CopyOperation.class::cast)
				.filter(operation -> "value".equals(operation.root))
				.findFirst()
				.orElseThrow();
		assertEquals("$source", sourceCopy.sourceExpression);
	}

	public void testExternalUserForeachThroughGetterDoesNotReplaceResultSource() {
		createParser3FileInDir(
				"www/classes/ExternalWorker.p",
				"@CLASS\n"
						+ "ExternalWorker\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@foreach[key;value;code]\n"
						+ "$result[$key $value $code]\n"
		);
		createParser3FileInDir(
				"www/classes/ExternalProvider.p",
				"@CLASS\n"
						+ "ExternalProvider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@GET_worker[]\n"
						+ "$result[^ExternalWorker::create[]]\n"
						+ "\n"
						+ "@build[][locals]\n"
						+ "$item[\n"
						+ "\t$.outside_key[value]\n"
						+ "]\n"
						+ "^self.worker.foreach[;item]{body}\n"
						+ "$result[$item]\n"
		);

		Set<String> names = completionNames(
				"www/bindings/external_user_foreach_result.p",
				"@USE\n"
						+ "/classes/ExternalWorker.p\n"
						+ "/classes/ExternalProvider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^ExternalProvider::create[]]\n"
						+ "$value[^provider.build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(
				"Пользовательский foreach во внешнем методе не должен менять $item: "
						+ names,
				names.contains("outside_key"));
	}

	public void testExternalUserMatchThroughGetterDoesNotReplaceResultSource() {
		createParser3FileInDir(
				"www/classes/ExternalMatcher.p",
				"@CLASS\n"
						+ "ExternalMatcher\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@match[pattern;code]\n"
						+ "$result[$pattern $code]\n"
		);
		createParser3FileInDir(
				"www/classes/ExternalMatchProvider.p",
				"@CLASS\n"
						+ "ExternalMatchProvider\n"
						+ "\n"
						+ "@create[]\n"
						+ "\n"
						+ "@GET_matcher[]\n"
						+ "$result[^ExternalMatcher::create[]]\n"
						+ "\n"
						+ "@build[][locals]\n"
						+ "$match[\n"
						+ "\t$.outside_key[value]\n"
						+ "]\n"
						+ "^self.matcher.match[test]{body}\n"
						+ "$result[$match]\n"
		);

		Set<String> names = completionNames(
				"www/bindings/external_user_match_result.p",
				"@USE\n"
						+ "/classes/ExternalMatcher.p\n"
						+ "/classes/ExternalMatchProvider.p\n"
						+ "\n"
						+ "@main[][locals]\n"
						+ "$provider[^ExternalMatchProvider::create[]]\n"
						+ "$value[^provider.build[]]\n"
						+ "$value.<caret>\n"
		);

		assertTrue(
				"Пользовательский match во внешнем методе не должен подменять $match: "
						+ names,
				names.contains("outside_key"));
		assertFalse(
				"Пользовательский match не должен создавать runtime-колонки: "
						+ names,
				names.contains("prematch"));
	}

	private @NotNull Set<String> completionNames(
			@NotNull String path,
			@NotNull String content
	) {
		VirtualFile file = createParser3FileInDir(
				path,
				content.replace("<caret>", ""));
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(
				content.indexOf("<caret>"));
		LookupElement[] elements =
				myFixture.complete(CompletionType.BASIC);
		Set<String> result = new LinkedHashSet<>();
		if (elements != null) {
			for (LookupElement element : elements) {
				result.add(element.getLookupString());
			}
		}
		return result;
	}

	private @NotNull Set<String> operationMethodResultKeys(
			@NotNull String content,
			@NotNull String methodName
	) {
		P3ResolvedValue value = operationMethodResultValue(content, methodName);
		return value.hashKeys != null
				? new LinkedHashSet<>(value.hashKeys.keySet())
				: Set.of();
	}

	private @NotNull P3ResolvedValue operationMethodResultValue(
			@NotNull String content,
			@NotNull String methodName
	) {
		List<Parser3ClassUtils.ClassBoundary> classes =
				Parser3ClassUtils.findClassBoundaries(content);
		List<Parser3ClassUtils.MethodBoundary> methods =
				Parser3ClassUtils.findMethodBoundaries(content, classes);
		Parser3ClassUtils.MethodBoundary method = methods.stream()
				.filter(boundary -> methodName.equals(boundary.name))
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Fixture должен содержать @" + methodName));
		List<P3ParserOperation> operations =
				P3VariableParser.parseOperations(content, classes, methods);
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableParser.parse(content, classes, methods);
		P3MethodResultEffect effect =
				P3MethodResultResolver.inferResultEffectFromOperations(
						content,
						operations,
						method,
						() -> variables
				);
		assertNotNull("Method result effect должен быть построен", effect);
		return effect.value;
	}

	private void assertUserCallArgumentsKeepPreviousBindings(
			@NotNull VirtualFile file,
			@NotNull String content,
			@NotNull String call,
			@NotNull String keyName,
			@NotNull String valueName
	) {
		int callOffset = content.indexOf(call);
		assertTrue(callOffset >= 0);
		int argumentsOffset = callOffset + call.indexOf('[') + 1;
		int keyArgument = argumentsOffset;
		int valueArgument = argumentsOffset + keyName.length() + 1;
		int keyAssignment = content.lastIndexOf("$" + keyName + "[", callOffset);
		int valueAssignment = content.lastIndexOf("$" + valueName + "[", callOffset);
		int keyRead = content.indexOf("$" + keyName, valueArgument) + 1;
		int valueRead = content.indexOf("$" + valueName, keyRead) + 1;

		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, keyArgument)
		);
		assertNull(
				P3VariableIndex.getInstance(getProject())
						.resolveUsageDeclarationAt(file, valueArgument)
		);
		assertEquals(List.of(keyAssignment), gotoOffsets(keyRead));
		assertEquals(List.of(valueAssignment), gotoOffsets(valueRead));
	}

	private @NotNull VirtualFile configureFile(
			@NotNull String path,
			@NotNull String content
	) {
		VirtualFile file = createParser3FileInDir(path, content);
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		myFixture.configureFromExistingVirtualFile(file);
		return file;
	}

	private static boolean isBindingAt(
			@NotNull List<P3ParserOperation> operations,
			int offset
	) {
		return operations.stream().anyMatch(operation ->
				operation.startOffset == offset
						&& operation instanceof P3IteratorBindingOperation);
	}

	private void assertDeclarationUsages(
			@NotNull VirtualFile file,
			int declarationOffset,
			@NotNull List<Integer> expectedOffsets
	) {
		P3VariableUsageService.DeclarationUsageResult result =
				P3VariableUsageService.getInstance(getProject())
						.findDeclarationUsages(
								file,
								declarationOffset,
								GlobalSearchScope.projectScope(getProject())
						);
		assertNotNull(
				"В позиции " + declarationOffset
						+ " должна быть variable declaration",
				result
		);
		assertEquals(expectedOffsets, usageOffsets(result.usages(), file));
	}

	private @NotNull P3VariableSymbol resolveSymbol(
			@NotNull VirtualFile file,
			@NotNull String name,
			int offset,
			@NotNull P3LookupMode lookupMode
	) {
		P3VariableSymbol symbol =
				P3VariableUsageService.getInstance(getProject())
						.resolveSymbol(file, name, offset, lookupMode);
		assertNotNull("Не удалось определить symbol для " + name + "@" + offset, symbol);
		return symbol;
	}

	private @NotNull List<P3VariableUsageService.VariableUsage> findUsages(
			@NotNull P3VariableSymbol symbol
	) {
		return P3VariableUsageService.getInstance(getProject())
				.findUsages(
						symbol,
						GlobalSearchScope.projectScope(getProject())
				);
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

	private static @NotNull List<Integer> dollarRootOffsets(
			@NotNull String content,
			@NotNull String name
	) {
		List<Integer> result = new ArrayList<>();
		String needle = "$" + name;
		int offset = 0;
		while ((offset = content.indexOf(needle, offset)) >= 0) {
			int end = offset + needle.length();
			if (end >= content.length()
					|| !Character.isLetterOrDigit(content.charAt(end))
							&& content.charAt(end) != '_'
							&& content.charAt(end) != '-') {
				result.add(offset + 1);
			}
			offset = end;
		}
		return result;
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
}
