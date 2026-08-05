package ru.artlebedev.parser3.index;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.utils.Parser3BuiltinStaticPropertyUsageUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Единый источник динамических свойств встроенных классов текущего файла.
 */
public final class P3BuiltinDynamicPropertySource {

	private P3BuiltinDynamicPropertySource() {
	}

	public static @NotNull Set<String> collectPropertyNames(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull CharSequence text,
			@NotNull String className,
			int cursorOffset
	) {
		LinkedHashSet<String> result = new LinkedHashSet<>(
				Parser3BuiltinStaticPropertyUsageUtils.collectPropertyNames(
						text,
						className,
						cursorOffset
				)
		);
		if ("form".equals(className)) {
			result.addAll(P3FormFieldNameCache.getInstance(project).getNames(currentFile, text));
		}
		return Collections.unmodifiableSet(result);
	}

	public static @NotNull String getLocalPropertyTypeText(@NotNull String className) {
		return Parser3BuiltinStaticPropertyUsageUtils.getLocalPropertyTypeText(className);
	}

	public static @Nullable P3ResolvedShape resolveRegisteredPropertyShape(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull CharSequence text,
			@NotNull String className,
			@NotNull String propertyName
	) {
		if (!"form".equals(className) || !"tables".equals(propertyName)) {
			return null;
		}
		return new P3ResolvedShape(
				"hash",
				null,
				null,
				buildFormTableEntries(project, currentFile, text)
		);
	}

	public static @Nullable P3ResolvedShape resolveUnregisteredPropertyShape(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull CharSequence text,
			@NotNull String className,
			@NotNull String propertyName,
			int cursorOffset
	) {
		if (!collectPropertyNames(
				project,
				currentFile,
				text,
				className,
				cursorOffset
		).contains(propertyName)) {
			return null;
		}
		return new P3ResolvedShape(
				getLocalPropertyTypeText(className),
				null,
				null,
				null
		);
	}

	private static @Nullable Map<String, P3HashEntry> buildFormTableEntries(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			@NotNull CharSequence text
	) {
		Set<String> fieldNames = P3FormFieldNameCache.getInstance(project)
				.getNames(currentFile, text);
		if (fieldNames.isEmpty()) {
			return null;
		}
		LinkedHashMap<String, P3HashEntry> result = new LinkedHashMap<>();
		for (String lookupName : fieldNames) {
			String keyName = unwrapBracketLookupName(lookupName);
			result.put(keyName, new P3HashEntry("table", List.of("field")));
		}
		return Collections.unmodifiableMap(result);
	}

	private static @NotNull String unwrapBracketLookupName(@NotNull String lookupName) {
		if (lookupName.length() >= 2
				&& lookupName.charAt(0) == '['
				&& lookupName.charAt(lookupName.length() - 1) == ']') {
			return lookupName.substring(1, lookupName.length() - 1);
		}
		return lookupName;
	}
}
