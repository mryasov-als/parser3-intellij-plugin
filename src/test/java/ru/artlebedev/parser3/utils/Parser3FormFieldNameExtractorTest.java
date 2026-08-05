package ru.artlebedev.parser3.utils;

import junit.framework.TestCase;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Parser3FormFieldNameExtractorTest extends TestCase {

	public void testCollectsStaticNamesFromSupportedFormControls() {
		String text = "@main[]\n"
				+ "<input name=\"name\" />\n"
				+ "<select NAME='multi'></select>\n"
				+ "<textarea\n"
				+ "\tname=f_text></textarea>\n"
				+ "<button type=\"submit\" name=\"send\">Send</button>\n";

		assertEquals(
				names("name", "multi", "f_text", "send"),
				Parser3FormFieldNameExtractor.collect(text)
		);
	}

	public void testKeepsFirstOccurrenceOrderAndDeduplicatesNames() {
		String text = "<input name=\"first\">\n"
				+ "<textarea name=\"second\"></textarea>\n"
				+ "<select name=\"first\"></select>\n";

		assertEquals(
				names("first", "second"),
				Parser3FormFieldNameExtractor.collect(text)
		);
	}

	public void testWrapsNamesThatRequireBracketAccess() {
		String text = "<input name=\"action.x\">\n"
				+ "<input name=\"items[]\">\n"
				+ "<input name=\"with-dash\">\n";

		assertEquals(
				names("[action.x]", "[items[]]", "with-dash"),
				Parser3FormFieldNameExtractor.collect(text)
		);
	}

	public void testIgnoresUnsupportedTagsCommentsAndDynamicNames() {
		String text = "@main[]\n"
				+ "# <input name=\"line_comment\">\n"
				+ "^rem{<textarea name=\"rem_comment\"></textarea>}\n"
				+ "<!-- <select name=\"html_comment\"></select> -->\n"
				+ "<meta name=\"meta_name\">\n"
				+ "<form name=\"form_name\">\n"
				+ "\t<div name=\"div_name\"></div>\n"
				+ "\t<input data-name=\"data_name\">\n"
				+ "\t<input name=\"$dynamic_name\">\n"
				+ "\t<textarea name=\"^dynamic_name[]\"></textarea>\n"
				+ "\t<input name=\"\">\n"
				+ "</form>\n";

		assertEquals(
				Set.of(),
				Parser3FormFieldNameExtractor.collect(text)
		);
	}

	private static Set<String> names(String... values) {
		return new LinkedHashSet<>(List.of(values));
	}
}
