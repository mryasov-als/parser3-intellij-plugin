package ru.artlebedev.parser3;

import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.impl.FakePsiElement;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.references.P3MethodFindUsagesHandlerFactory;
import ru.artlebedev.parser3.references.P3VariableFindUsagesHandlerFactory;

/**
 * Проверяет изоляцию глобальных фабрик Find Usages от PSI других языков.
 */
public final class x40_FindUsagesLanguageIsolationTest
		extends Parser3TestCase {

	public void testGlobalFactoriesIgnoreForeignPsiWithoutText() {
		PsiFile foreignFile = myFixture.configureByText(
				PlainTextFileType.INSTANCE,
				"const value = 1;"
		);
		PsiElement foreignElement = nullTextElement(foreignFile);

		P3VariableFindUsagesHandlerFactory variableFactory =
				new P3VariableFindUsagesHandlerFactory();
		assertFalse(variableFactory.canFindUsages(foreignElement));
		assertNull(variableFactory.createFindUsagesHandler(
				foreignElement,
				false
		));

		P3MethodFindUsagesHandlerFactory methodFactory =
				new P3MethodFindUsagesHandlerFactory();
		assertFalse(methodFactory.canFindUsages(foreignElement));
		assertNull(methodFactory.createFindUsagesHandler(
				foreignElement,
				false
		));
	}

	public void testVariableExtractorRejectsParserPsiWithoutText() {
		PsiFile parserFile = createParser3File(
				"null_text_find_usages.p",
				"@main[]\n"
		);

		assertNull(P3PsiExtractor.parseVariableRoot(
				nullTextElement(parserFile)
		));
	}

	private static PsiElement nullTextElement(PsiFile file) {
		return new FakePsiElement() {
			@Override
			public PsiElement getParent() {
				return file;
			}

			@Override
			public PsiFile getContainingFile() {
				return file;
			}

			@Override
			public String getText() {
				return null;
			}

			@Override
			public int getTextOffset() {
				return 0;
			}
		};
	}
}
