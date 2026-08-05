package ru.artlebedev.parser3.utils;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Общий разбор блоков @OPTIONS.
 */
public final class Parser3OptionsUtils {
	private static final Pattern OPTIONS_PATTERN = Pattern.compile(
			"@OPTIONS\\s*\\R+(.*?)(?=\\R\\s*@|\\z)",
			Pattern.DOTALL
	);

	private Parser3OptionsUtils() {
	}

	public static @NotNull List<String> findOptions(@NotNull String text) {
		List<String> options = new ArrayList<>();
		Matcher matcher = OPTIONS_PATTERN.matcher(text);
		while (matcher.find()) {
			addOptions(options, matcher.group(1));
		}
		return options;
	}

	public static boolean hasOption(@NotNull String text, @NotNull String optionName) {
		for (String option : findOptions(text)) {
			if (optionName.equals(option)) {
				return true;
			}
		}
		return false;
	}

	private static void addOptions(@NotNull List<String> options, @NotNull String optionsText) {
		for (String line : optionsText.split("\\R")) {
			String trimmedLine = line.trim();
			if (trimmedLine.isEmpty() || trimmedLine.startsWith("#")) {
				continue;
			}

			for (String part : trimmedLine.split("\\s+")) {
				String option = part.trim();
				if (!option.isEmpty() && !option.startsWith("#")) {
					options.add(option);
				}
			}
		}
	}
}
