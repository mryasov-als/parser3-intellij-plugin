package ru.artlebedev.parser3;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.index.P3IteratorBindingOperation;
import ru.artlebedev.parser3.index.P3ParserOperation;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableParser;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

/**
 * Проверяет единый источник навигации по локальному значению iterator-а
 * внутри смешанного Parser3/HTML-тела.
 */
public final class x33_IteratorMixedBodyNavigationParityTest extends Parser3TestCase {
	private static final String CONTENT =
			"@main[][locals]\n"
					+ "$items[^array::create[]]\n"
					+ "$settings[\n"
					+ "\t$.notifications[\n"
					+ "\t\t$.0[\n"
					+ "\t\t\t$.callback[$self.prepare]\n"
					+ "\t\t]\n"
					+ "\t]\n"
					+ "]\n"
					+ "^if($settings.notifications){\n"
					+ "\t^settings.notifications.foreach[;options]{\n"
					+ "\t\t<section class=\"items\">\n"
					+ "\t\t\t^items.foreach[;data]{\n"
					+ "\t\t\t\t^if(!$data.owner && $data.company.owner){\n"
					+ "\t\t\t\t\t$target[$data.company.owner.email]\n"
					+ "\t\t\t\t}{\n"
					+ "\t\t\t\t\t$target[$data.owner.email]\n"
					+ "\t\t\t\t}\n"
					+ "\t\t\t\t^if(^options.contains[callback]){\n"
					+ "\t\t\t\t\t$payload[^options.callback[$data]]\n"
					+ "\t\t\t\t}\n"
					+ "\t\t\t}\n"
					+ "\t\t</section>\n"
					+ "\t}\n"
					+ "}\n"
					+ "\n"
					+ "@prepare[data][locals]\n"
					+ "$result[$data]\n";

	private VirtualFile file;
	private int iteratorParameterOffset;
	private int argumentOffset;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		setDocumentRoot("www");
		createParser3FileInDir(
				"cgi/auto.p",
				"@auto[]\n"
						+ "$data[\n"
						+ "\t$.external_id[]\n"
						+ "]\n"
		);
		setMainAuto("cgi/auto.p");
		file = createParser3FileInDir("www/iterator_mixed_body_navigation.p", CONTENT);
		iteratorParameterOffset = CONTENT.indexOf("^items.foreach[;data]")
				+ "^items.foreach[;".length();
		argumentOffset = CONTENT.indexOf("$data]]", iteratorParameterOffset);
		assertTrue("Fixture должен содержать параметр iterator-а", iteratorParameterOffset >= 0);
		assertTrue("Fixture должен содержать использование $data в аргументе", argumentOffset >= 0);
	}

	public void testParserKeepsIteratorBindingInMixedBody() {
		P3VariableParser.ParseResult parsed =
				P3VariableFileIndex.parseVariablesAndOperationsFromText(CONTENT);
		P3IteratorBindingOperation binding = findIteratorBinding(parsed.operations, "data");

		assertNotNull("Парсер должен сохранить iterator-binding data", binding);
		assertEquals("Iterator-binding должен указывать на имя параметра data",
				iteratorParameterOffset, binding.valueParameterOffset);
	}

	public void testResolverUsesIteratorBindingBeforeEarlierReadChains() {
		P3ResolveResult result = resolveDataAtArgument();

		assertNotNull("Общий resolver должен найти локальное значение iterator-а", result);
		assertTrue("Общий resolver должен вернуть navigation target", result.hasNavigationTarget);
		assertEquals("Navigation target общего resolver-а должен вести на параметр foreach",
				iteratorParameterOffset, result.navigationOffset);
	}

	public void testGotoDeclarationUsesSameIteratorBindingForDollarAndName() {
		assertNavigationTarget(argumentOffset, iteratorParameterOffset);
		assertNavigationTarget(argumentOffset + 1, iteratorParameterOffset);
	}

	private @NotNull P3ResolveResult resolveDataAtArgument() {
		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				file,
				argumentOffset
		);
		P3ResolveResult result = P3VariableIndex.getInstance(getProject()).resolveChainResult(
				"data",
				new P3ResolverContext(
						getProject(),
						file,
						argumentOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						P3ResolverContext.LookupMode.READ
				)
		);
		assertNotNull("Resolver должен вернуть результат", result);
		return result;
	}

	private void assertNavigationTarget(int clickOffset, int expectedOffset) {
		myFixture.configureFromExistingVirtualFile(file);
		myFixture.getEditor().getCaretModel().moveToOffset(clickOffset);
		PsiElement[] targets = GotoDeclarationAction.findAllTargetElements(
				getProject(),
				myFixture.getEditor(),
				clickOffset
		);

		assertNotNull("Goto Declaration должен вернуть target", targets);
		assertTrue("Goto Declaration должен вернуть хотя бы один target", targets.length > 0);
		assertEquals("Goto Declaration должен вести на параметр foreach",
				expectedOffset, targets[0].getTextOffset());
	}

	private static P3IteratorBindingOperation findIteratorBinding(
			@NotNull java.util.List<P3ParserOperation> operations,
			@NotNull String valueName
	) {
		for (P3ParserOperation operation : operations) {
			if (operation instanceof P3IteratorBindingOperation binding
					&& valueName.equals(binding.valueParameterName)) {
				return binding;
			}
		}
		return null;
	}

}
