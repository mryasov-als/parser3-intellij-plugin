package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.testFramework.TestModeFlags;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Тесты автокомплита свойств встроенных классов Parser3:
 * $form:fields, $env:REMOTE_ADDR, ^form:fields., и т.д.
 */
public class x11_BuiltinPropertiesCompletionTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	// ==================== HELPERS ====================

	private List<String> getCompletions(String content) {
		createParser3File("test.p", content);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.flatMap(element -> {
					String lookup = element.getLookupString();
					String suffix = lookup;
					if (lookup.contains("::")) {
						suffix = lookup.substring(lookup.indexOf("::") + 2);
					} else if (lookup.contains(":")) {
						suffix = lookup.substring(lookup.indexOf(':') + 1);
					}
					if (lookup.equals(suffix)) {
						return java.util.stream.Stream.of(lookup);
					}
					return java.util.stream.Stream.of(lookup, suffix);
				})
				.collect(Collectors.toList());
	}

	private List<String> getPresentableTexts(String content) {
		createParser3File("test.p", content);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.map(e -> e.getLookupString())
				.collect(Collectors.toList());
	}

	private void assertContains(List<String> list, String item, String message) {
		assertTrue(message + ", есть: " + list, list.contains(item));
	}

	private void assertBuiltinPropertyNotDuplicated(String message, String content, String propertyName) {
		List<String> completions = getCompletions(content);
		assertContains(completions, propertyName, message);
		assertEquals(message + " не должен дублироваться из read-chain: " + completions,
				1, Collections.frequency(completions, propertyName));
	}

	private void assertContainsAny(List<String> list, String substring, String message) {
		assertTrue(message + ", есть: " + list,
				list.stream().anyMatch(s -> s.contains(substring)));
	}

	private void assertNotContainsAny(List<String> list, String substring, String message) {
		assertFalse(message + ", есть: " + list,
				list.stream().anyMatch(s -> s.contains(substring)));
	}

	private LookupElement findLookupElement(String content, String lookupString) {
		createParser3File("test.p", content);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		for (LookupElement element : elements) {
			if (lookupString.equals(element.getLookupString())) {
				return element;
			}
		}
		fail("Не найден элемент '" + lookupString + "'");
		return null;
	}

	private LookupElementPresentation findLookupElementPresentation(String content, String lookupString) {
		return LookupElementPresentation.renderElement(findLookupElement(content, lookupString));
	}

	private String parser274RealDateBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/274.html\n" +
				"$now[^date::now[]]\n" +
				"$date[^date::today[]]\n" +
				"$d2[^date::create(2000;02;29;01;23;45)]\n" +
				"^d2.sql-string[]\n" +
				completionLine;
	}

	private String parser202RealDateCalendarBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/202.html\n" +
				"$d[^date::create[2008-05-09T00:00:00+3:00]]\n" +
				"$calendar[^date:calendar[rus](2008;2;29)]\n" +
				"$last[^date:last-day(2008;02)]\n" +
				completionLine;
	}

	private String parser152RealFileBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/152.html\n" +
				"$file[^file::load[text;152.html]]\n" +
				"$stat[^file::stat[152.html]]\n" +
				completionLine;
	}

	private String parser223RealCurlFileBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/223-curl.html\n" +
				"$file[^curl:load[\n" +
				"\t$.url[http://www.parser.ru/_/tests/223.pl]\n" +
				"\t$.timeout(5)\n" +
				"]]\n" +
				completionLine;
	}

	private String parser270RealFileFindBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/270.html\n" +
				"$path[^file:find[$sFileSpec]{$hParams.0}]\n" +
				completionLine;
	}

	private String parser152RealXdocBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/152.html\n" +
				"$xDoc[^xdoc::create{<?xml version=\"1.0\"?><root><t/><t/><t/></root>}]\n" +
				"$h[^xDoc.select[/root/t]]\n" +
				"$xNode[$xDoc]\n" +
				completionLine;
	}

	private String parser097RealHttpGlobalsBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/097.html\n" +
				"$response:charset[UTF-8]\n" +
				"$request:charset[UTF-8]\n" +
				"$file[^file::load[binary;http://www.parser.ru/_/tests/none/;\n" +
				"\t$.headers[\n" +
				"\t\t$.USER-AGENT[paf]\n" +
				"\t]\n" +
				"\t$.timeout(10)\n" +
				"\t$.any-status(1)\n" +
				"]]\n" +
				completionLine;
	}

	private String parser102RealFormBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/102.html\n" +
				"$form:fields.foo[bar]\n" +
				"$form:foo[bar]\n" +
				completionLine;
	}

	private String parser005RealCookieBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/005.html\n" +
				"$cookie:name[\n" +
				"\t$.value[value]\n" +
				"\t$.expires[^date::create(2000;01;01)]\n" +
				"]\n" +
				completionLine;
	}

	private String parser075RealResponseBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/075.html\n" +
				"$response:xxxx[^date::create(2023;3;4)]\n" +
				"$response:yyy[\n" +
				"\t$.value[^date::create(2022;2;28)]\n" +
				"\t$.aaaa[^date::create(2025;7;1)]\n" +
				"]\n" +
				"$response:zzz[value]\n" +
				completionLine;
	}

	private String parser208RealStatusBase(String completionLine) {
		return "@main[]\n" +
				"# на основе parser3/tests/208.html\n" +
				"$r0[$status:rusage]\n" +
				"$m0[$status:memory]\n" +
				completionLine;
	}

	public void testDateConstructorCompletion_showsPdfConstructors() {
		List<String> completions = getCompletions(parser274RealDateBase("^date::<caret>"));
		assertContains(completions, "create", "^date:: должен содержать create");
		assertContains(completions, "now", "^date:: должен содержать now");
		assertContains(completions, "today", "^date:: должен содержать today");
		assertContains(completions, "unix-timestamp", "^date:: должен содержать unix-timestamp");
		assertFalse("^date:: не должен показывать обычный метод double: " + completions, completions.contains("double"));
		assertFalse("^date:: не должен показывать обычный метод int: " + completions, completions.contains("int"));
		assertFalse("^date:: не должен показывать обычный метод iso-string: " + completions, completions.contains("iso-string"));
		assertFalse("^date:: не должен показывать статический метод calendar: " + completions, completions.contains("calendar"));
		assertFalse("^date:: не должен показывать статический метод last-day: " + completions, completions.contains("last-day"));
	}

	public void testHashConstructorCompletion_showsOnlyConstructors() {
		List<String> completions = getCompletions("@main[]\n$h[^hash::<caret>]\n");
		assertContains(completions, "create", "^hash:: должен содержать create");
		assertContains(completions, "sql", "^hash:: должен содержать sql");
		assertFalse("^hash:: не должен показывать обычный метод add: " + completions, completions.contains("add"));
		assertFalse("^hash:: не должен показывать обычный метод foreach: " + completions, completions.contains("foreach"));
		assertFalse("^hash:: не должен показывать обычный метод contains: " + completions, completions.contains("contains"));
		assertFalse("^hash:: не должен показывать обычный метод keys: " + completions, completions.contains("keys"));
	}

	public void testDateStaticMethodCompletion_showsPdfStaticMethods() {
		List<String> completions = getCompletions(parser202RealDateCalendarBase("^date:<caret>"));
		assertContains(completions, "calendar", "^date: должен содержать calendar");
		assertContains(completions, "last-day", "^date: должен содержать last-day");
		assertContains(completions, "roll", "^date: должен содержать roll");
	}

	public void testDateVariableDollarDot_showsDateFields() {
		List<String> completions = getCompletions(
				parser274RealDateBase("$date.<caret>")
		);

		assertContains(completions, "year", "$date. должен содержать year");
		assertContains(completions, "month", "$date. должен содержать month");
		assertContains(completions, "day", "$date. должен содержать day");
		assertContains(completions, "weekday", "$date. должен содержать weekday");
		assertContains(completions, "weekyear", "$date. должен содержать weekyear");
		assertContains(completions, "daylightsaving", "$date. должен содержать daylightsaving");
		assertContains(completions, "TZ", "$date. должен содержать TZ");
	}

	public void testDateVariableDollarDotAfterDotExpressionShowsDateFields() {
		createParser3File("test.p",
				"@main[]\n" +
						"$now[^date::now[]]\n" +
						"${now.day}.$now.<caret>\n"
		);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion для $now. после точки перед $", elements);
		List<String> completions = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertContains(completions, "year", "$now. после точки перед $ должен содержать year");
		assertContains(completions, "day", "$now. после точки перед $ должен содержать day");
		assertContains(completions, "yearday", "$now. после точки перед $ должен содержать yearday");
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Первый lookup item должен совпадать с первым элементом списка",
				elements[0].getLookupString(), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	public void testDateVariableDollarDotShowsFieldDescriptionInLookup() {
		LookupElementPresentation yearday = findLookupElementPresentation(
				parser274RealDateBase("$now.<caret>"),
				"yearday"
		);
		assertEquals("yearday должен показывать описание поля date прямо в popup",
				" день года (0 - 1 января, 1 - 2 января, …)", yearday.getTailText());
	}

	public void testDateVariableDollarDotAfterDotExpressionAutoPopupShowsDateFields() {
		createParser3File("test.p",
				"@main[]\n" +
						"$now[^date::now[]]\n" +
						"${now.day}.$now<caret>\n"
		);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("Auto-popup должен открыть completion для $now. после точки перед $", lookup);
		List<LookupElement> elements = lookup.getItems();
		List<String> completions = elements.stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertContains(completions, "year", "Auto-popup для $now. после точки перед $ должен содержать year");
		assertContains(completions, "day", "Auto-popup для $now. после точки перед $ должен содержать day");
		assertContains(completions, "yearday", "Auto-popup для $now. после точки перед $ должен содержать yearday");
		assertNotNull("Первый lookup item в auto-popup должен быть выбран", lookup.getCurrentItem());
		assertEquals("Первый lookup item в auto-popup должен совпадать с первым элементом списка",
				elements.get(0).getLookupString(), lookup.getCurrentItem().getLookupString());
	}

	private Lookup waitForActiveLookupWithItems() {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			Lookup lookup = myFixture.getLookup();
			if (lookup != null && !lookup.getItems().isEmpty()) {
				return lookup;
			}
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(1, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException ignored) {
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			lookup = myFixture.getLookup();
			if (lookup != null && !lookup.getItems().isEmpty()) {
				return lookup;
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание auto-popup для $now.", e);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return myFixture.getLookup();
	}

	public void testDateVariableDollarDot_deduplicatesBuiltinFieldAndReadChain() {
		assertBuiltinPropertyNotDuplicated("$dt.mo должен содержать date.month",
				"@main[]\n" +
						"$dt[^date::now[]]\n" +
						"$month[$dt.month]\n" +
						"^if($dt.month < 10){\n" +
						"\t$month[0$dt.month]\n" +
						"}\n" +
						"$dt.mo<caret>\n",
				"month");
	}

	public void testBuiltinVariableDollarDot_deduplicatesOtherBuiltinFieldsAndReadChain() {
		assertBuiltinPropertyNotDuplicated("$file.na должен содержать file.name",
				parser152RealFileBase(
						"$fileName[$file.name]\n" +
								"$file.na<caret>"),
				"name");
		assertBuiltinPropertyNotDuplicated("$stat.md должен содержать file-local.mdate",
				parser152RealFileBase(
						"$statDate[$stat.mdate]\n" +
								"$stat.md<caret>"),
				"mdate");
		assertBuiltinPropertyNotDuplicated("$file.st должен содержать file-http.status",
				parser223RealCurlFileBase(
						"$status[$file.status]\n" +
								"$file.st<caret>"),
				"status");
		assertBuiltinPropertyNotDuplicated("$xNode.node должен содержать xnode.nodeName",
				parser152RealXdocBase(
						"$nodeName[$xNode.nodeName]\n" +
								"$xNode.node<caret>"),
				"nodeName");
	}

	public void testDateVariableCompletion_insertsDotAfterVariableName() {
		createParser3File(
				"test_date_insert_dot.p",
				parser274RealDateBase("$no<caret>")
		);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);

		LookupElement nowElement = null;
		for (LookupElement element : elements) {
			if ("now.".equals(element.getLookupString())) {
				nowElement = element;
				break;
			}
		}
		assertNotNull("Должен быть вариант now. для переменной date", nowElement);

		myFixture.getLookup().setCurrentItem(nowElement);
		myFixture.finishLookup('\n');

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Переменная date должна вставляться с точкой: " + text, text.contains("$now."));
	}

	public void testDateVariableCaretDot_showsDateMethods() {
		List<String> completions = getCompletions(
				parser274RealDateBase("^date.<caret>")
		);

		assertContains(completions, "iso-string", "^date. должен содержать iso-string");
		assertContains(completions, "sql-string", "^date. должен содержать sql-string");
		assertContains(completions, "roll", "^date. должен содержать roll");
		assertContains(completions, "last-day", "^date. должен содержать last-day");
		assertContains(completions, "unix-timestamp", "^date. должен содержать unix-timestamp");
		assertContains(completions, "int", "^date. должен содержать int");
		assertContains(completions, "double", "^date. должен содержать double");
		assertContains(completions, "gmt-string", "^date. должен содержать gmt-string");
	}

	public void testDateDoesNotExposeColonProperties() {
		List<String> dollarCompletions = getCompletions(parser274RealDateBase("$date:<caret>"));
		assertFalse("$date: не должен показывать instance fields: " + dollarCompletions,
				dollarCompletions.contains("year"));

		List<String> caretCompletions = getCompletions(parser274RealDateBase("^date:<caret>"));
		assertFalse("^date: не должен показывать instance fields: " + caretCompletions,
				caretCompletions.contains("year"));
	}

	public void testDateDoesNotAppearAsBuiltinClassAfterDollar() {
		List<String> completions = getPresentableTexts(parser274RealDateBase("$date<caret>"));
		assertFalse("$date не должен предлагать builtin-class date:: " + completions,
				completions.contains("date:"));
	}

	public void testDateDoesNotAppearAsBuiltinClassAfterCaret() {
		List<String> completions = getPresentableTexts(parser274RealDateBase("^date<caret>"));
		assertFalse("^date не должен предлагать отдельный builtin-class receiver date: " + completions,
				completions.contains("date:"));

		List<String> lookupStrings = getCompletions(parser274RealDateBase("^date<caret>"));
		assertContains(lookupStrings, "now", "^date должен продолжать показывать constructor/static methods");
	}

	public void testDateStaticCalendarResultInferredAsTable() {
		List<String> completions = getCompletions(
				parser202RealDateCalendarBase("^calendar.<caret>")
		);

		assertContains(completions, "count", "^calendar. должен видеть table-методы");
		assertContains(completions, "menu", "^calendar. должен видеть table-методы");
	}

	public void testDateStaticLastDayResultInferredAsInt() {
		List<String> completions = getCompletions(
				parser202RealDateCalendarBase("^last.<caret>")
		);

		assertContains(completions, "format", "^last. должен видеть int-методы");
		assertContains(completions, "inc", "^last. должен видеть int-методы");
	}

	public void testFileConstructorCompletion_showsPdfConstructors() {
		List<String> completions = getCompletions(parser152RealFileBase("^file::<caret>"));
		assertContains(completions, "base64", "^file:: должен содержать base64");
		assertContains(completions, "cgi", "^file:: должен содержать cgi");
		assertContains(completions, "exec", "^file:: должен содержать exec");
		assertContains(completions, "create", "^file:: должен содержать create");
		assertContains(completions, "load", "^file:: должен содержать load");
		assertContains(completions, "sql", "^file:: должен содержать sql");
		assertContains(completions, "stat", "^file:: должен содержать stat");
	}

	public void testCaretFileDoesNotShowBuiltinClassReceiver() {
		List<String> completions = getCompletions(parser152RealFileBase("^file<caret>"));
		assertFalse("^file не должен содержать отдельный file: receiver: " + completions,
				completions.contains("file:"));

		List<String> colonCompletions = getCompletions(parser152RealFileBase("^file:<caret>"));
		assertContains(colonCompletions, "find", "^file: должен продолжать показывать методы класса");
		assertFalse("^file: не должен показывать instance fields: " + colonCompletions,
				colonCompletions.contains("name"));
	}

	public void testFileVariableDot_showsDocumentedFields() {
		List<String> completions = getCompletions(
				parser152RealFileBase("$file.<caret>")
		);

		assertContains(completions, "name", "$file. должен содержать поле name");
		assertContains(completions, "size", "$file. должен содержать поле size");
		assertContains(completions, "text", "$file. должен содержать поле text");
		assertContains(completions, "mode", "$file. должен содержать поле mode");
		assertContains(completions, "content-type", "$file. должен содержать поле content-type");
		assertFalse("$file. после обычного file::load не должен содержать поле adate: " + completions, completions.contains("adate"));
		assertFalse("$file. после обычного file::load не должен содержать поле stderr: " + completions, completions.contains("stderr"));
		assertFalse("$file. после обычного file::load не должен содержать поле status: " + completions, completions.contains("status"));
		assertFalse("$file. после обычного file::load не должен содержать поле cookies: " + completions, completions.contains("cookies"));
	}

	public void testFileVariableCaretDot_showsDocumentedMethods() {
		List<String> completions = getCompletions(
				parser152RealFileBase("^file.<caret>")
		);

		assertContains(completions, "base64", "^file. должен содержать метод base64");
		assertContains(completions, "crc32", "^file. должен содержать метод crc32");
		assertContains(completions, "md5", "^file. должен содержать метод md5");
		assertContains(completions, "save", "^file. должен содержать метод save");
		assertContains(completions, "sql-string", "^file. должен содержать метод sql-string");
	}

	public void testFileDoesNotExposeColonProperties() {
		List<String> dollarCompletions = getCompletions(parser152RealFileBase("$file:<caret>"));
		assertFalse("$file: не должен показывать instance fields: " + dollarCompletions,
				dollarCompletions.contains("name"));

		List<String> caretCompletions = getCompletions(parser152RealFileBase("^file:<caret>"));
		assertFalse("^file: не должен показывать instance fields: " + caretCompletions,
				caretCompletions.contains("name"));
	}

	public void testInternalFileSubtypesDoNotAppearAsBuiltinClassAfterCaret() {
		List<String> completions = getPresentableTexts(parser152RealFileBase("^file-<caret>"));
		assertFalse("^file- не должен показывать внутренний subtype file-exec: " + completions,
				completions.contains("file-exec:"));
		assertFalse("^file- не должен показывать внутренний subtype file-http: " + completions,
				completions.contains("file-http:"));
		assertFalse("^file- не должен показывать внутренний subtype file-local: " + completions,
				completions.contains("file-local:"));
		assertFalse("^file- не должен показывать внутренний subtype file-sql: " + completions,
				completions.contains("file-sql:"));
	}

	public void testFileVariableTypeInferredFromExec() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"# на основе parser3/tests/264.html\n" +
						"$file[^file::exec[script.pl]]\n" +
						"$file.<caret>"
		);

		assertContains(completions, "stderr", "$file. после file::exec должен содержать stderr");
		assertContains(completions, "status", "$file. после file::exec должен содержать status");
		assertFalse("$file. после file::exec не должен содержать adate: " + completions, completions.contains("adate"));
	}

	public void testFileVariableTypeInferredFromSqlConstructor() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"# на основе parser3/tests/388-sql.html\n" +
						"$file[^file::sql{select bytes, name, content_type from files}]\n" +
						"$file.<caret>"
		);

		assertContains(completions, "name", "$file. после file::sql должен содержать базовые поля file");
		assertContains(completions, "content-type", "$file. после file::sql должен содержать базовые поля file");
		assertFalse("$file. после file::sql не должен содержать stderr: " + completions, completions.contains("stderr"));
		assertFalse("$file. после file::sql не должен содержать adate: " + completions, completions.contains("adate"));
	}

	public void testFileVariableTypeInferredFromCurlLoad() {
		List<String> completions = getCompletions(
				parser223RealCurlFileBase("$file.<caret>")
		);

		assertContains(completions, "status", "$file. после curl:load должен содержать поля file");
		assertContains(completions, "cookies", "$file. после curl:load должен содержать cookies");
		assertContains(completions, "tables", "$file. после curl:load должен содержать tables");
		assertFalse("$file. после curl:load не должен содержать adate: " + completions, completions.contains("adate"));
		assertFalse("$file. после curl:load не должен содержать stderr: " + completions, completions.contains("stderr"));
	}

	public void testFileVariableTypeInferredFromStat() {
		List<String> completions = getCompletions(
				parser152RealFileBase("$stat.<caret>")
		);

		assertContains(completions, "cdate", "$file. после file::stat должен содержать cdate");
		assertContains(completions, "mdate", "$file. после file::stat должен содержать mdate");
		assertContains(completions, "adate", "$file. после file::stat должен содержать adate");
		assertFalse("$file. после file::stat не должен содержать stderr: " + completions, completions.contains("stderr"));
		assertFalse("$file. после file::stat не должен содержать cookies: " + completions, completions.contains("cookies"));
	}

	public void testFileFindResultInferredAsString() {
		List<String> completions = getCompletions(
				parser270RealFileFindBase("^path.<caret>")
		);

		assertContains(completions, "split", "^path. после file:find должен видеть string-методы");
		assertContains(completions, "match", "^path. после file:find должен видеть string-методы");
		assertFalse("^path. после file:find не должен видеть методы file: " + completions,
				completions.contains("sql-string"));
	}

	public void testXdocConstructorCompletion_showsCreate() {
		List<String> completions = getCompletions(parser152RealXdocBase("^xdoc::<caret>"));
		assertContains(completions, "create", "^xdoc:: должен содержать create");
	}

	public void testXdocVariableTypeInferredFromEmptyCreate() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("^xDoc.<caret>")
		);

		assertContains(completions, "string", "^doc. должен видеть методы xdoc");
		assertContains(completions, "file", "^doc. должен видеть методы xdoc");
		assertContains(completions, "transform", "^doc. должен видеть методы xdoc");
	}

	public void testXdocVariableTypeInferredFromFileCreate() {
		List<String> completions = getCompletions(
				parser097RealHttpGlobalsBase("$doc[^xdoc::create[$file]]\n^doc.<caret>")
		);

		assertContains(completions, "string", "^doc. после xdoc::create[file] должен видеть методы xdoc");
		assertContains(completions, "save", "^doc. после xdoc::create[file] должен видеть методы xdoc");
	}

	public void testXdocVariableDot_showsSearchNamespacesProperty() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("$xDoc.<caret>")
		);

		assertContains(completions, "search-namespaces", "$doc. должен содержать поле search-namespaces");
	}

	public void testXdocCaretDot_showsXnodeInheritedMethods() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("^xDoc.<caret>")
		);

		assertContains(completions, "select", "^doc. должен видеть унаследованный метод xnode select");
		assertContains(completions, "selectString", "^doc. должен видеть унаследованный метод xnode selectString");
		assertContains(completions, "selectSingle", "^doc. должен видеть унаследованный метод xnode selectSingle");
	}

	public void testXdocCaretDot_showsDocumentDomMethods() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("^xDoc.<caret>")
		);

		assertContains(completions, "createElement", "^doc. должен видеть DOM-метод createElement");
		assertContains(completions, "createDocumentFragment", "^doc. должен видеть DOM-метод createDocumentFragment");
		assertContains(completions, "createTextNode", "^doc. должен видеть DOM-метод createTextNode");
		assertContains(completions, "importNode", "^doc. должен видеть DOM-метод importNode");
		assertContains(completions, "getElementById", "^doc. должен видеть DOM-метод getElementById");
	}

	public void testXnodeVariableDot_showsDomFields() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("$xNode.<caret>")
		);

		assertContains(completions, "nodeName", "$node. должен содержать nodeName");
		assertContains(completions, "nodeType", "$node. должен содержать nodeType");
		assertContains(completions, "childNodes", "$node. должен содержать childNodes");
		assertContains(completions, "ownerDocument", "$node. должен содержать ownerDocument");
	}

	public void testXnodeCaretDot_showsDomMethods() {
		List<String> completions = getCompletions(
				parser152RealXdocBase("^xNode.<caret>")
		);

		assertContains(completions, "appendChild", "^node. должен содержать appendChild");
		assertContains(completions, "cloneNode", "^node. должен содержать cloneNode");
		assertContains(completions, "getAttribute", "^node. должен содержать getAttribute");
		assertContains(completions, "hasAttributes", "^node. должен содержать hasAttributes");
	}

	public void testXnodeColon_showsDomConstants() {
		List<String> completions = getCompletions(parser152RealXdocBase("$xnode:<caret>"));
		assertContains(completions, "ELEMENT_NODE", "$xnode: должен содержать ELEMENT_NODE");
		assertContains(completions, "DOCUMENT_NODE", "$xnode: должен содержать DOCUMENT_NODE");
	}

	public void testXdocColon_showsDomConstants() {
		List<String> completions = getCompletions(parser152RealXdocBase("$xdoc:<caret>"));
		assertContains(completions, "ELEMENT_NODE", "$xdoc: должен содержать ELEMENT_NODE");
		assertContains(completions, "DOCUMENT_NODE", "$xdoc: должен содержать DOCUMENT_NODE");
	}

	// =============================================================================
	// РАЗДЕЛ 1: $builtinClass: — автокомплит свойств встроенных классов
	// =============================================================================

	/**
	 * $form:<caret> — показывает свойства form: fields, tables, files, imap
	 */
	public void testDollarFormColon_showsProperties() {
		List<String> completions = getCompletions(parser102RealFormBase("$form:<caret>"));
		assertContains(completions, "fields", "$form: должен содержать fields");
		assertContains(completions, "tables", "$form: должен содержать tables");
		assertContains(completions, "files", "$form: должен содержать files");
		assertContains(completions, "imap", "$form: должен содержать imap");
	}

	public void testDollarFormColon_addsLocalPropertiesFromCurrentFile() {
		List<String> completions = getCompletions(
				parser102RealFormBase("$str[$form:custom_login]\n" +
						"^if(^form:custom_flag.bool(false)){}\n" +
						"$form:cu<caret>")
		);
		assertContains(completions, "custom_login", "$form: должен содержать локальное поле custom_login");
		assertContains(completions, "custom_flag", "$form: должен содержать локальное поле custom_flag из ^form:");
	}

	public void testDollarFormColon_addsHtmlControlNamesFromWholeCurrentFile() {
		String content =
				"@main[]\n" +
						"$form:<caret>\n" +
						"<input name=\"user_name\">\n" +
						"<select name=\"role\"></select>\n" +
						"<textarea name=\"comment\"></textarea>\n" +
						"<button name=\"save\">Save</button>\n" +
						"<input name=\"action.x\">\n";
		List<String> completions = getCompletions(content);

		assertContains(completions, "user_name", "$form: должен видеть input ниже caret");
		assertContains(completions, "role", "$form: должен видеть select ниже caret");
		assertContains(completions, "comment", "$form: должен видеть textarea ниже caret");
		assertContains(completions, "save", "$form: должен видеть button ниже caret");
		assertContains(completions, "[action.x]", "$form: должен вставлять сложное имя в bracket-форме");

		LookupElement userName = findLookupElement(content, "user_name");
		assertEquals("HTML-поле формы должно показывать тип string",
				"string", LookupElementPresentation.renderElement(userName).getTypeText());
	}

	public void testDollarFormColon_deduplicatesHtmlAndUsedProperty() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"$value[$form:user_name]\n" +
						"$form:<caret>\n" +
						"<input name=\"user_name\">\n"
		);

		assertEquals("HTML name и уже использованное свойство должны дать один item: " + completions,
				1, Collections.frequency(completions, "user_name"));
	}

	public void testDollarFormColon_htmlNamesAutoPopupSelectsFirstItem() {
		createParser3File(
				"test.p",
				"@main[]\n" +
						"$form<caret>\n" +
						"<input name=\"user_name\">\n"
		);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(":");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("После обычного ввода $form: должен открыться auto-popup", lookup);
		assertTrue("Auto-popup должен содержать HTML name",
				lookup.getItems().stream()
						.anyMatch(item -> "user_name".equals(item.getLookupString())));
		assertNotNull("Первый lookup item должен быть выбран автоматически", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым элементом списка",
				lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testCaretFormColon_htmlNamesAutoPopupSelectsFirstItem() {
		createParser3File(
				"test.p",
				"@main[]\n" +
						"^form<caret>\n" +
						"<input name=\"user_name\">\n"
		);

		Lookup[] lookupHolder = new Lookup[1];
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(":");
			lookupHolder[0] = waitForActiveLookupWithItems();
		});

		Lookup lookup = lookupHolder[0];
		assertNotNull("После обычного ввода ^form: должен открыться auto-popup", lookup);
		List<String> lookupStrings = lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Auto-popup должен содержать HTML name: " + lookupStrings,
				lookupStrings.contains("user_name."));
		assertNotNull("Первый lookup item должен быть выбран автоматически", lookup.getCurrentItem());
		assertEquals("Выбранный item должен совпадать с первым элементом списка",
				lookup.getItems().get(0), lookup.getCurrentItem());
	}

	public void testCaretFormColon_doesNotBuildProjectScope() {
		ru.artlebedev.parser3.completion.P3CompletionPerfLog.setTestMetricsEnabled(true);
		try {
			List<String> completions = getCompletions(
					"@main[]\n" +
							"^form:<caret>\n" +
							"<input name=\"user_name\">\n"
			);
			assertContainsAny(completions, "user_name", "^form: должен содержать HTML-поле");

			java.util.Map<String, Long> metrics =
					ru.artlebedev.parser3.completion.P3CompletionPerfLog.snapshotMetrics();
			assertEquals(
					"Встроенные свойства не должны строить общий project scope: " + metrics,
					0L,
					metrics.getOrDefault(
							"stage.P3MethodCompletionStage.scopeContext.calls",
							0L
					).longValue()
			);
			assertEquals(
					"Встроенные свойства не должны строить cold project scope: " + metrics,
					0L,
					metrics.getOrDefault(
							"files.scanned.symbolCatalogColdScope",
							0L
					).longValue()
			);
		} finally {
			ru.artlebedev.parser3.completion.P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testCaretFormColon_preservesVisibleUserClassMethods() {
		List<String> completions = getCompletions(
				"@CLASS\n" +
						"form\n\n" +
						"@custom_method[]\n" +
						"$result[]\n\n" +
						"@main[]\n" +
						"^form:<caret>\n"
		);

		assertContainsAny(
				completions,
				"custom_method",
				"Пользовательский @CLASS form не должен подавляться builtin fast path"
		);
	}

	public void testDollarFormTablesDot_addsHtmlFieldTables() {
		String content =
				"@main[]\n" +
						"$form:tables.<caret>\n" +
						"<input name=\"user_name\">\n" +
						"<select name=\"role\"></select>\n" +
						"<textarea name=\"comment\"></textarea>\n" +
						"<button name=\"save\">Save</button>\n" +
						"<input name=\"action.x\">\n";
		createParser3File("test.p", content);
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("form:tables должен получить HTML-поля", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertContainsAny(names, "user_name", "form:tables должен содержать input");
		assertContainsAny(names, "role", "form:tables должен содержать select");
		assertContainsAny(names, "comment", "form:tables должен содержать textarea");
		assertContainsAny(names, "save", "form:tables должен содержать button");
		assertContainsAny(names, "[action.x]", "form:tables должен использовать bracket-доступ");

		LookupElement userName = Arrays.stream(elements)
				.filter(item -> item.getLookupString().startsWith("user_name"))
				.findFirst()
				.orElse(null);
		assertNotNull("Не найден table-item user_name: " + names, userName);
		assertEquals("Значение form:tables.user_name должно показывать тип table",
				"table", LookupElementPresentation.renderElement(userName).getTypeText());
		assertNotNull("Первый lookup item form:tables должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Выбранный item form:tables должен совпадать с первым",
				elements[0], myFixture.getLookup().getCurrentItem());
	}

	public void testDollarFormTableFieldDot_showsFieldColumn() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"$form:tables.user_name.<caret>\n" +
						"<input name=\"user_name\">\n"
		);

		assertContains(completions, "field",
				"form:tables.user_name должен содержать колонку field");
	}

	public void testDollarFormColon_localPropertyHasStringTypeText() {
		LookupElement customLogin = findLookupElement(
				parser102RealFormBase("$str[$form:custom_login]\n" +
						"$form:cu<caret>"),
				"custom_login"
		);
		LookupElementPresentation presentation = LookupElementPresentation.renderElement(customLogin);
		assertEquals("string", presentation.getTypeText());
	}

	public void testDollarFormColon_doesNotLeakCurrentIncompleteProperty() {
		List<String> completions = getCompletions(
				"@update_before_start[]\n" +
						"# на основе parser3/tests/102.html\n" +
						"^if(def $form:da<caret>)\n"
		);
		assertFalse("Текущий недописанный $form:da не должен попадать в автокомплит сам на себя: " + completions,
				completions.contains("da"));
	}

	public void testDollarFormColon_addsLocalBracketPropertyFromCurrentFile() {
		List<String> completions = getCompletions(
				parser102RealFormBase("$str[$form:[action.x]]\n" +
						"$form:<caret>")
		);
		assertContains(completions, "[action.x]", "$form: должен содержать локальный bracket-ключ");
	}

	/**
	 * $env:<caret> — показывает свойства env
	 */
	public void testDollarEnvColon_showsProperties() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$env:<caret>"));
		assertContainsAny(completions, "PARSER_VERSION", "$env: должен содержать PARSER_VERSION");
		assertContainsAny(completions, "REMOTE_ADDR", "$env: должен содержать REMOTE_ADDR");
	}

	/**
	 * $request:<caret> — показывает свойства request
	 */
	public void testDollarRequestColon_showsProperties() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$request:<caret>"));
		assertContains(completions, "uri", "$request: должен содержать uri");
		assertContains(completions, "query", "$request: должен содержать query");
		assertContains(completions, "body", "$request: должен содержать body");
		assertContains(completions, "charset", "$request: должен содержать charset");
		assertContains(completions, "document-root", "$request: должен содержать document-root");
	}

	public void testDollarRequestDocumentRootCompletionSelectsFirstItem() {
		createParser3File("test.p", parser097RealHttpGlobalsBase("$request:doc<caret>"));
		myFixture.complete(CompletionType.BASIC);

		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion для $request:doc", elements);
		assertTrue("$request:doc должен предлагать document-root: " +
						Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList()),
				Arrays.stream(elements).anyMatch(e -> "document-root".equals(e.getLookupString())));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Первый lookup item должен совпадать с первым элементом списка",
				elements[0].getLookupString(), myFixture.getLookup().getCurrentItem().getLookupString());
	}

	/**
	 * $response:<caret> — показывает свойства response, включая присваиваемые
	 */
	public void testDollarResponseColon_showsProperties() {
		List<String> completions = getCompletions(parser075RealResponseBase("$response:<caret>"));
		assertContainsAny(completions, "body", "$response: должен содержать body");
		assertContainsAny(completions, "headers", "$response: должен содержать headers");
		assertContainsAny(completions, "charset", "$response: должен содержать charset");
		assertContainsAny(completions, "status", "$response: должен содержать status");
	}

	public void testDollarRootCompletion_hidesBuiltinStaticPropertiesUnderReceiver() {
		List<String> completions = getPresentableTexts(parser075RealResponseBase("$respon<caret>"));

		assertTrue("$respon должен предлагать сам receiver response, а не его поля: " + completions,
				completions.stream().anyMatch(s -> s.equals("response") || s.equals("response:") || s.equals("response.")));
		assertFalse("$respon не должен показывать response:charset на root-уровне: " + completions,
				completions.contains("response:charset"));
		assertFalse("$respon не должен показывать response:content-type на root-уровне: " + completions,
				completions.contains("response:content-type"));
		assertFalse("$respon не должен показывать response:status на root-уровне: " + completions,
				completions.contains("response:status"));

		List<String> nestedCompletions = getCompletions(parser075RealResponseBase("$response:<caret>"));
		assertContains(nestedCompletions, "charset", "$response: должен продолжать показывать charset");
		assertContains(nestedCompletions, "content-type", "$response: должен продолжать показывать content-type");
		assertContains(nestedCompletions, "status", "$response: должен продолжать показывать status");
	}

	/**
	 * $status:<caret> — показывает свойства status
	 */
	public void testDollarStatusColon_showsProperties() {
		List<String> completions = getCompletions(parser208RealStatusBase("$status:<caret>"));
		assertContains(completions, "memory", "$status: должен содержать memory");
		assertContains(completions, "log-filename", "$status: должен содержать log-filename");
		assertContains(completions, "mode", "$status: должен содержать mode");
		assertContains(completions, "pid", "$status: должен содержать pid");
		assertContains(completions, "rusage", "$status: должен содержать rusage");
		assertContains(completions, "tid", "$status: должен содержать tid");
	}

	public void testCaretStatusColon_showsProperties() {
		List<String> completions = getCompletions(parser208RealStatusBase("^status:<caret>"));
		assertContains(completions, "memory", "^status: должен содержать memory");
		assertContains(completions, "log-filename", "^status: должен содержать log-filename");
		assertContains(completions, "mode", "^status: должен содержать mode");
		assertContains(completions, "pid", "^status: должен содержать pid");
		assertContains(completions, "rusage", "^status: должен содержать rusage");
		assertContains(completions, "tid", "^status: должен содержать tid");
	}

	public void testStatusPropertyTypesDriveDotCompletion() {
		List<String> memoryCompletions = getCompletions(parser208RealStatusBase("^status:memory.<caret>"));
		assertContainsAny(memoryCompletions, "contains", "^status:memory. должен видеть hash-методы");
		assertNotContainsAny(memoryCompletions, "trim", "^status:memory. не должен видеть string-методы");

		List<String> modeCompletions = getCompletions(parser208RealStatusBase("^status:mode.<caret>"));
		assertContainsAny(modeCompletions, "trim", "^status:mode. должен видеть string-методы");
		assertNotContainsAny(modeCompletions, "contains", "^status:mode. не должен видеть hash-методы");
	}

	public void testStatusMemoryDotShowsDocumentedFields() {
		List<String> completions = getCompletions(parser208RealStatusBase("^status:memory.<caret>"));
		assertContains(completions, "used.", "^status:memory. должен содержать used");
		assertContains(completions, "free.", "^status:memory. должен содержать free");
		assertContains(completions, "ever_allocated_since_compact.", "^status:memory. должен содержать ever_allocated_since_compact");
		assertContains(completions, "ever_allocated_since_start.", "^status:memory. должен содержать ever_allocated_since_start");
	}

	public void testStatusRusageDotShowsDocumentedFields() {
		List<String> completions = getCompletions(parser208RealStatusBase("^status:rusage.<caret>"));
		assertContains(completions, "utime.", "^status:rusage. должен содержать utime");
		assertContains(completions, "stime.", "^status:rusage. должен содержать stime");
		assertContains(completions, "maxrss.", "^status:rusage. должен содержать maxrss");
		assertContains(completions, "tv_sec.", "^status:rusage. должен содержать tv_sec");
		assertContains(completions, "tv_usec.", "^status:rusage. должен содержать tv_usec");
		assertContains(completions, "ReadOperationCount.", "^status:rusage. должен содержать ReadOperationCount");
		assertContains(completions, "ReadTransferCount.", "^status:rusage. должен содержать ReadTransferCount");
		assertContains(completions, "WriteOperationCount.", "^status:rusage. должен содержать WriteOperationCount");
		assertContains(completions, "WriteTransferCount.", "^status:rusage. должен содержать WriteTransferCount");
		assertContains(completions, "OtherOperationCount.", "^status:rusage. должен содержать OtherOperationCount");
		assertContains(completions, "OtherTransferCount.", "^status:rusage. должен содержать OtherTransferCount");
		assertContains(completions, "PeakPagefileUsage.", "^status:rusage. должен содержать PeakPagefileUsage");
		assertContains(completions, "QuotaPeakNonPagedPoolUsage.", "^status:rusage. должен содержать QuotaPeakNonPagedPoolUsage");
		assertContains(completions, "QuotaPeakPagedPoolUsage.", "^status:rusage. должен содержать QuotaPeakPagedPoolUsage");
	}

	public void testDollarStatusHashFieldsMatchCaretStatusHashFields() {
		List<String> memoryCompletions = getCompletions(parser208RealStatusBase("$status:memory.<caret>"));
		assertContains(memoryCompletions, "used", "$status:memory. должен содержать used");
		assertContains(memoryCompletions, "free", "$status:memory. должен содержать free");

		List<String> rusageCompletions = getCompletions(parser208RealStatusBase("$status:rusage.<caret>"));
		assertContains(rusageCompletions, "utime", "$status:rusage. должен содержать utime");
		assertContains(rusageCompletions, "tv_usec", "$status:rusage. должен содержать tv_usec");
		assertContains(rusageCompletions, "ReadOperationCount", "$status:rusage. должен содержать ReadOperationCount");
	}

	public void testStatusHashFieldsShowDocumentedDescriptions() {
		LookupElementPresentation maxrss = findLookupElementPresentation(
				parser208RealStatusBase("$status:rusage.<caret>"),
				"maxrss"
		);
		assertEquals("maxrss должен показывать описание из документации",
				" Память, занимаемая процессом", maxrss.getTailText());

		LookupElementPresentation used = findLookupElementPresentation(
				parser208RealStatusBase("$status:memory.<caret>"),
				"used"
		);
		assertEquals("used должен показывать описание из документации",
				" Объем занятой памяти", used.getTailText());
	}

	public void testStatusHashFieldAliasKeepsNestedShape() {
		List<String> rusageCompletions = getCompletions(parser208RealStatusBase(
				"$stat[$status:rusage]\n" +
				"$stat.<caret>"
		));
		assertContains(rusageCompletions, "maxrss", "$stat[$status:rusage] должен сохранить поля rusage");
		assertContains(rusageCompletions, "ReadOperationCount", "$stat[$status:rusage] должен сохранить поля rusage");

		List<String> memoryCompletions = getCompletions(parser208RealStatusBase(
				"$mem[$status:memory]\n" +
				"$mem.<caret>"
		));
		assertContains(memoryCompletions, "used", "$mem[$status:memory] должен сохранить поля memory");
		assertContains(memoryCompletions, "ever_allocated_since_start", "$mem[$status:memory] должен сохранить поля memory");
	}

	/**
	 * $cookie:<caret> — показывает свойства cookie
	 */
	public void testDollarCookieColon_showsProperties() {
		List<String> completions = getCompletions(parser005RealCookieBase("$cookie:<caret>"));
		assertContains(completions, "fields", "$cookie: должен содержать fields");
	}

	// =============================================================================
	// РАЗДЕЛ 2: $fo — встроенные классы в normal контексте
	// =============================================================================

	/**
	 * $fo<caret> — предлагает form:fields, form:tables и т.д.
	 */
	public void testDollarFo_showsFormProperties() {
		List<String> completions = getCompletions(parser102RealFormBase("$fo<caret>"));
		assertContainsAny(completions, "form:", "$fo должен содержать form:");
	}

	/**
	 * $en<caret> — предлагает env:*
	 */
	public void testDollarEn_showsEnvProperties() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$en<caret>"));
		assertContainsAny(completions, "env:", "$en должен содержать env:");
	}

	// =============================================================================
	// РАЗДЕЛ 3: Case-insensitive автокомплит
	// =============================================================================

	/**
	 * $env:remote<caret> — регистронезависимый, показывает REMOTE_ADDR, REMOTE_PORT
	 */
	public void testCaseInsensitive_envRemote() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$env:remote<caret>"));
		assertContainsAny(completions, "REMOTE_ADDR",
				"$env:remote должен показать REMOTE_ADDR (case-insensitive)");
	}

	/**
	 * $env:parser<caret> — регистронезависимый, показывает PARSER_VERSION
	 */
	public void testCaseInsensitive_envParser() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$env:parser<caret>"));
		assertContainsAny(completions, "PARSER_VERSION",
				"$env:parser должен показать PARSER_VERSION (case-insensitive)");
	}

	// =============================================================================
	// РАЗДЕЛ 4: ^builtinClass: — автокомплит свойств в методном контексте
	// =============================================================================

	/**
	 * ^form:<caret> — показывает свойства form с точкой
	 */
	public void testCaretFormColon_showsProperties() {
		List<String> completions = getCompletions(parser102RealFormBase("^form:<caret>"));
		assertContainsAny(completions, "fields", "^form: должен содержать fields");
		assertContainsAny(completions, "tables", "^form: должен содержать tables");
	}

	public void testCaretFormColon_addsLocalPropertiesFromCurrentFile() {
		List<String> completions = getCompletions(
				parser102RealFormBase("$str[$form:custom_login]\n" +
						"^if(^form:custom_flag.bool(false)){}\n" +
						"^form:cu<caret>")
		);
		assertContainsAny(completions, "custom_login", "^form: должен содержать локальное поле custom_login");
		assertContainsAny(completions, "custom_flag", "^form: должен содержать локальное поле custom_flag");
	}

	public void testCaretFormColon_addsHtmlControlNamesFromWholeCurrentFile() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"^form:<caret>\n" +
						"<input name=\"user_name\">\n" +
						"<select name=\"role\"></select>\n" +
						"<textarea name=\"comment\"></textarea>\n" +
						"<button name=\"save\">Save</button>\n"
		);

		assertContainsAny(completions, "user_name", "^form: должен видеть input ниже caret");
		assertContainsAny(completions, "role", "^form: должен видеть select ниже caret");
		assertContainsAny(completions, "comment", "^form: должен видеть textarea ниже caret");
		assertContainsAny(completions, "save", "^form: должен видеть button ниже caret");
	}

	public void testCaretFormTablesFieldDot_showsFieldColumn() {
		List<String> completions = getCompletions(
				"@main[]\n" +
						"^form:tables.user_name.<caret>\n" +
						"<input name=\"user_name\">\n"
		);

		assertContainsAny(completions, "field",
				"^form:tables.user_name должен содержать колонку field");
	}

	public void testCaretFormLocalPropertyDot_usesStringMethodsOnly() {
		List<String> completions = getCompletions(
				parser102RealFormBase("$str[$form:custom_login]\n" +
						"^form:custom_login.<caret>")
		);
		assertContainsAny(completions, "split", "^form:custom_login. должен содержать string-методы");
		assertNotContainsAny(completions, "menu", "^form:custom_login. не должен содержать table-метод menu");
	}

	/**
	 * ^fo<caret> — предлагает form: как receiver для ^form:fields.
	 */
	public void testCaretFo_showsFormClassReceiver() {
		List<String> completions = getCompletions(parser102RealFormBase("^fo<caret>"));
		assertTrue("^fo должен содержать form: receiver: " + completions,
				completions.contains("form:"));
	}

	public void testCaretEnvPrefixDoesNotShowUsedStaticPropertyReceiver() {
		List<String> completions = getPresentableTexts(parser097RealHttpGlobalsBase(
				"@is_developer[]\n" +
						"$result(def $env:REMOTE_ADDR && ^env:REMOTE_ADDR.match[test_value])\n" +
						"^en<caret>"
		));

		assertTrue("^en должен предлагать env: receiver: " + completions,
				completions.contains("env:"));
		assertFalse("^en не должен предлагать использованное свойство env как отдельный receiver: " + completions,
				completions.contains("env:REMOTE_ADDR."));
		assertFalse("^en не должен предлагать REMOTE_ADDR. вне контекста ^env:: " + completions,
				completions.contains("REMOTE_ADDR."));
		Lookup lookup = com.intellij.codeInsight.lookup.LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup автокомплита должен быть активен", lookup);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("^en должен получить lookup-элементы", elements);
		assertEquals("Первый lookup должен быть выбран автоматически", elements[0], lookup.getCurrentItem());
	}

	// =============================================================================
	// РАЗДЕЛ 5: ^form:fields. — автокомплит методов по типу свойства
	// =============================================================================

	/**
	 * ^form:fields.<caret> — fields это hash, показываем методы хеша
	 */
	public void testCaretFormFieldsDot_showsHashMethods() {
		List<String> completions = getCompletions(parser102RealFormBase("^form:fields.<caret>"));
		// hash должен иметь встроенные методы
		assertFalse("^form:fields. должен показать методы хеша", completions.isEmpty());
	}

	public void testCaretFormIdsDot_showsStringMethods() {
		List<String> completions = getCompletions(parser102RealFormBase("^form:ids.<caret>"));
		assertContainsAny(completions, "split", "^form:ids. должен содержать split");
	}

	public void testCaretEnvParserVersionDot_showsStringMethods() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("^env:PARSER_VERSION.<caret>"));
		assertContainsAny(completions, "split", "^env:PARSER_VERSION. должен содержать string-метод split");
		assertContainsAny(completions, "trim", "^env:PARSER_VERSION. должен содержать string-метод trim");
	}

	public void testCaretEnvUnknownPropertyDot_showsUnknownTypeMethods() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("^env:UNKNOWN_PROPERTY.<caret>"));
		assertContainsAny(completions, "split", "^env:UNKNOWN_PROPERTY. должен содержать методы неизвестного типа");
		assertContainsAny(completions, "append", "^env:UNKNOWN_PROPERTY. должен содержать методы разных встроенных типов");
	}

	public void testEnvParserVersion_hasStringType() {
		LookupElement element = findLookupElement(parser097RealHttpGlobalsBase("$env:parser<caret>"), "PARSER_VERSION");
		LookupElementPresentation presentation = LookupElementPresentation.renderElement(element);
		assertEquals("$env:PARSER_VERSION должен иметь тип string", "string", presentation.getTypeText());
	}

	/**
	 * $form:fields.<caret> — в $ контексте не показываем методы hash,
	 * но явный Ctrl+Space всё равно показывает пользовательские шаблоны.
	 */
	public void testDollarFormFieldsDot_noCompletions() {
		List<String> completions = getCompletions(parser102RealFormBase("$form:fields.<caret>"));
		assertContains(completions, "curl:load[]",
				"Ctrl+Space должен показывать пользовательские шаблоны");
		assertNotContainsAny(completions, "contains",
				"$form:fields. не должен показывать методы");
	}

	public void testMethodResultInference_resultDateMethods() {
		List<String> completions = getCompletions(
				parser274RealDateBase("@makeDate[]\n" +
						"$result[^date::now[]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/274.html: минимальный кейс результата метода\n" +
						"$res[^makeDate[]]\n" +
						"^res.<caret>")
		);

		assertContains(completions, "iso-string", "^res. должен видеть методы date из $result");
		assertContains(completions, "sql-string", "^res. должен видеть sql-string из date");
	}

	public void testMethodResultInference_returnAliasDateMethods() {
		List<String> completions = getCompletions(
				parser274RealDateBase("@makeDate[]\n" +
						"$tmp[^date::today[]]\n" +
						"^return[$tmp]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/274.html: минимальный кейс ^return[$tmp]\n" +
						"$res[^makeDate[]]\n" +
						"^res.<caret>")
		);

		assertContains(completions, "iso-string", "^return[$tmp] должен сохранять тип date");
		assertContains(completions, "last-day", "^return[$tmp] должен отдавать методы date");
	}

	public void testMethodResultInference_bodyOverridesDocType() {
		List<String> completions = getCompletions(
				parser274RealDateBase("####################\n" +
						"# $result(table)\n" +
						"####################\n" +
						"@makeValue[]\n" +
						"^return[^date::now[]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/274.html: минимальный кейс приоритета inferred-типа\n" +
						"$res[^makeValue[]]\n" +
						"^res.<caret>")
		);

		assertContains(completions, "sql-string", "inferred type из тела должен быть важнее doc-type");
		assertFalse("table-метод не должен побеждать inferred date: " + completions, completions.contains("menu"));
	}

	// =============================================================================
	// РАЗДЕЛ 6: assignSuffix — вставка скобок
	// =============================================================================

	// assignSuffix тесты пока пропущены — нужна доработка lookup для body

	/**
	 * $response:headers выбор из автокомплита НЕ вставляет скобки (только чтение)
	 */
	public void testNoAssignSuffix_responseHeaders() {
		createParser3File("test_no_assign.p", parser075RealResponseBase("$response:<caret>"));
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты", elements);

		LookupElement headersElement = null;
		for (LookupElement e : elements) {
			if (e.getLookupString().equals("headers")) {
				headersElement = e;
				break;
			}
		}
		assertNotNull("Должен быть элемент headers", headersElement);

		myFixture.getLookup().setCurrentItem(headersElement);
		myFixture.finishLookup('\n');

		String text = myFixture.getEditor().getDocument().getText();
		// headers без скобок
		assertFalse("headers НЕ должен иметь скобок: " + text, text.contains("headers["));
	}

	// =============================================================================
	// РАЗДЕЛ 7: Негативные тесты
	// =============================================================================

	/**
	 * $form:fields. — после точки НЕ показывать свойства form (fields, tables...)
	 * а показывать методы/свойства hash
	 */
	public void testDollarFormFieldsDot_noFormProps() {
		List<String> completions = getCompletions(parser102RealFormBase("$form:fields.<caret>"));
		assertNotContainsAny(completions, "tables",
				"$form:fields. НЕ должен содержать tables (это свойства form, а не hash)");
		assertNotContainsAny(completions, "imap",
				"$form:fields. НЕ должен содержать imap");
	}

	/**
	 * $nonexistent:<caret> — несуществующий класс, нет свойств встроенных классов
	 */
	public void testDollarNonexistentColon_noBuiltinProps() {
		List<String> completions = getCompletions(parser097RealHttpGlobalsBase("$nonexistent:<caret>"));
		assertNotContainsAny(completions, "fields",
				"$nonexistent: не должен показывать fields");
		assertNotContainsAny(completions, "PARSER_VERSION",
				"$nonexistent: не должен показывать PARSER_VERSION");
	}
}
