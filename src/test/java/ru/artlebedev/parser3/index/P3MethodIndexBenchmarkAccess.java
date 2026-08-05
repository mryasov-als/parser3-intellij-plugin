package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.model.P3MethodDoc;
import ru.artlebedev.parser3.model.P3MethodParameter;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;
import ru.artlebedev.parser3.utils.Parser3OptionsUtils;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Сохраняет baseline pipeline method index только для отдельного benchmark-набора.
 */
public final class P3MethodIndexBenchmarkAccess {

	private static final Pattern METHOD_PATTERN = Pattern.compile(
			"(?:^|(?<=\\{))\\^?@(?:(static|dynamic):)?(" + Parser3IdentifierUtils.METHOD_NAME_REGEX + ")(?:\\s*\\[([^\\]]*?)\\]|\\s*$|\\s+)",
			Pattern.MULTILINE
	);
	private static final java.util.Set<String> RESERVED_DIRECTIVES = java.util.Set.of(
			"CLASS", "BASE", "OPTIONS", "USE", "static", "dynamic", "locals", "partial"
	);

	private P3MethodIndexBenchmarkAccess() {
	}

	public static @NotNull IndexRun runLegacy(@NotNull String text) {
		Map<String, List<P3MethodFileIndex.MethodInfo>> result = new HashMap<>();
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		List<Parser3ClassUtils.MethodBoundary> methods = Parser3ClassUtils.findMethodBoundaries(text, classes);
		Map<String, List<P3VariableFileIndex.VariableRecord>> parsedVariables =
				P3VariableFileIndex.parseVariablesFromText(text);
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(text, classes, methods);
		Matcher matcher = METHOD_PATTERN.matcher(text);
		while (matcher.find()) {
			P3MethodCallType explicitCallType = P3MethodCallType.fromDirective(matcher.group(1));
			String methodName = matcher.group(2);
			String boundaryMethodName = methodName;
			if (RESERVED_DIRECTIVES.contains(methodName)) continue;
			if (methodName.equals("GET") || methodName.equals("SET") || methodName.startsWith("SET_")) continue;
			if (methodName.equals("GET_DEFAULT")) continue;

			boolean isGetter = false;
			if (methodName.startsWith("GET_")) {
				methodName = methodName.substring(4);
				isGetter = true;
			}

			int offset = text.charAt(matcher.start()) == '^' ? matcher.start() + 1 : matcher.start();
			List<String> parameterNames = Parser3ClassUtils.parseParameterNames(matcher.group(3));
			String ownerClass = Parser3ClassUtils.findOwnerClass(offset, classes);
			P3MethodCallType callType = explicitCallType != P3MethodCallType.ANY
					? explicitCallType
					: findDefaultCallType(text, offset, ownerClass, classes);
			P3MethodDoc doc = P3MethodDoc.parseFromText(text, offset);
			Parser3ClassUtils.MethodBoundary boundary =
					findMethodBoundary(boundaryMethodName, offset, ownerClass, methods);
			P3MethodResultEffect resultEffect = boundary != null
					? P3MethodResultResolver.inferResultEffectFromOperations(
							text, operations, boundary, () -> parsedVariables)
					: null;
			P3ResolvedValue compatibilityResult = boundary != null
					? P3MethodResultResolver.inferCompatibilityResult(text, boundary, () -> parsedVariables)
					: null;
			P3ResolvedValue operationResult = resultEffect != null
					? resultEffect.valueRef.shape.toResolvedValue()
					: null;
			P3ResolvedValue inferredResult = P3MethodResultResolver.combineResultEffectWithCompatibility(
					resultEffect, operationResult, compatibilityResult);
			if (boundary != null) {
				inferredResult = P3MethodResultResolver.resolveSameFileNestedHashEntryMethodResults(
						inferredResult, text, operations, boundary, () -> parsedVariables);
			}
			P3MethodFileIndex.MethodInfo info = createMethodInfo(
					offset, ownerClass, parameterNames, doc, inferredResult, isGetter, callType);
			result.computeIfAbsent(methodName, ignored -> new ArrayList<>()).add(info);
		}
		return new IndexRun(result, operations.size());
	}

	public static @NotNull IndexRun runOptimized(@NotNull String text) {
		return new IndexRun(P3MethodFileIndex.indexText(text), -1);
	}

	public static byte @NotNull [] serialize(@NotNull Map<String, List<P3MethodFileIndex.MethodInfo>> values) {
		P3MethodFileIndex index = new P3MethodFileIndex();
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (DataOutputStream out = new DataOutputStream(bytes)) {
				List<String> keys = new ArrayList<>(values.keySet());
				keys.sort(String::compareTo);
				out.writeInt(keys.size());
				for (String key : keys) {
					out.writeUTF(key);
					index.getValueExternalizer().save(out, values.get(key));
				}
			}
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new AssertionError("Не удалось сериализовать benchmark MethodInfo", e);
		}
	}

	private static @Nullable Parser3ClassUtils.MethodBoundary findMethodBoundary(
			@NotNull String methodName,
			int offset,
			@Nullable String ownerClass,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methods
	) {
		for (Parser3ClassUtils.MethodBoundary boundary : methods) {
			if (boundary.start == offset
					&& methodName.equals(boundary.name)
					&& Objects.equals(ownerClass, boundary.ownerClass)) {
				return boundary;
			}
		}
		return null;
	}

	private static @NotNull P3MethodFileIndex.MethodInfo createMethodInfo(
			int offset,
			@Nullable String ownerClass,
			@NotNull List<String> parameterNames,
			@Nullable P3MethodDoc doc,
			@Nullable P3ResolvedValue inferredResult,
			boolean isGetter,
			@NotNull P3MethodCallType callType
	) {
		if (doc == null) {
			return new P3MethodFileIndex.MethodInfo(
					offset, ownerClass, parameterNames, null, List.of(), null, inferredResult, isGetter, callType);
		}
		List<P3MethodFileIndex.DocParam> docParams = new ArrayList<>();
		for (P3MethodParameter param : doc.getParameters()) {
			docParams.add(new P3MethodFileIndex.DocParam(param.getName(), param.getType(), param.getDescription()));
		}
		P3MethodFileIndex.DocParam docResult = doc.getResult() != null
				? new P3MethodFileIndex.DocParam(
						doc.getResult().getName(), doc.getResult().getType(), doc.getResult().getDescription())
				: null;
		return new P3MethodFileIndex.MethodInfo(
				offset, ownerClass, parameterNames, doc.getRawText(), docParams, docResult,
				inferredResult, isGetter, callType);
	}

	private static @NotNull P3MethodCallType findDefaultCallType(
			@NotNull String text,
			int offset,
			@Nullable String ownerClass,
			@NotNull List<Parser3ClassUtils.ClassBoundary> classes
	) {
		int start = 0;
		int end = text.length();
		if (ownerClass == null) {
			if (!classes.isEmpty()) end = Math.min(end, classes.get(0).start);
		} else {
			for (Parser3ClassUtils.ClassBoundary cls : classes) {
				if (cls.name.equals(ownerClass) && offset >= cls.start && offset < cls.end) {
					start = cls.start;
					end = Math.min(text.length(), cls.end);
					break;
				}
			}
		}
		String scopeText = text.substring(start, end);
		for (String option : Parser3OptionsUtils.findOptions(scopeText)) {
			if ("static".equals(option)) return P3MethodCallType.STATIC;
			if ("dynamic".equals(option)) return P3MethodCallType.DYNAMIC;
		}
		return P3MethodCallType.ANY;
	}

	public record IndexRun(
			@NotNull Map<String, List<P3MethodFileIndex.MethodInfo>> methods,
			int operationsCount
	) {
	}
}
