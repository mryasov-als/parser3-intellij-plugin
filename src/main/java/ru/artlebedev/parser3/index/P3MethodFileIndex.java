package ru.artlebedev.parser3.index;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.util.indexing.DataIndexer;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.util.indexing.FileBasedIndexExtension;
import com.intellij.util.indexing.FileContent;
import com.intellij.util.indexing.ID;
import com.intellij.util.io.DataExternalizer;
import com.intellij.util.io.EnumeratorStringDescriptor;
import com.intellij.util.io.KeyDescriptor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.model.P3MethodCallType;
import ru.artlebedev.parser3.model.P3MethodDoc;
import ru.artlebedev.parser3.model.P3MethodParameter;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;
import ru.artlebedev.parser3.utils.Parser3IdentifierUtils;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FileBasedIndex для объявлений методов в Parser3.
 */
public final class P3MethodFileIndex extends FileBasedIndexExtension<String, List<P3MethodFileIndex.MethodInfo>> {

	public static final ID<String, List<MethodInfo>> NAME = ID.create("parser3.methods");

	private static final Pattern METHOD_PATTERN = Pattern.compile(
			"(?:^|(?<=\\{))\\^?@(?:(static|dynamic):)?(" + Parser3IdentifierUtils.METHOD_NAME_REGEX + ")(?:\\s*\\[([^\\]]*?)\\]|\\s*$|\\s+)",
			Pattern.MULTILINE
	);

	private static final java.util.Set<String> RESERVED_DIRECTIVES = java.util.Set.of(
			"CLASS", "BASE", "OPTIONS", "USE", "static", "dynamic", "locals", "partial"
	);

	public static final class MethodInfo {
		public final int offset;
		public final @Nullable String ownerClass;
		public final @NotNull List<String> parameterNames;
		public final @Nullable String docText;
		public final @NotNull List<DocParam> docParams;
		public final @Nullable DocParam docResult;
		public final @Nullable P3ResolvedValue inferredResult;
		public final boolean isGetter;
		public final @NotNull P3MethodCallType callType;

		public MethodInfo(int offset, @Nullable String ownerClass) {
			this(offset, ownerClass, List.of(), null, List.of(), null, null, false, P3MethodCallType.ANY);
		}

		public MethodInfo(
				int offset,
				@Nullable String ownerClass,
				@NotNull List<String> parameterNames,
				@Nullable String docText,
				@NotNull List<DocParam> docParams,
				@Nullable DocParam docResult
		) {
			this(offset, ownerClass, parameterNames, docText, docParams, docResult, null, false, P3MethodCallType.ANY);
		}

		public MethodInfo(
				int offset,
				@Nullable String ownerClass,
				@NotNull List<String> parameterNames,
				@Nullable String docText,
				@NotNull List<DocParam> docParams,
				@Nullable DocParam docResult,
				@Nullable P3ResolvedValue inferredResult,
				boolean isGetter,
				@NotNull P3MethodCallType callType
		) {
			this.offset = offset;
			this.ownerClass = ownerClass;
			this.parameterNames = parameterNames;
			this.docText = docText;
			this.docParams = docParams;
			this.docResult = docResult;
			this.inferredResult = inferredResult;
			this.isGetter = isGetter;
			this.callType = callType;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;
			MethodInfo that = (MethodInfo) o;
			return offset == that.offset
					&& isGetter == that.isGetter
					&& Objects.equals(ownerClass, that.ownerClass)
					&& Objects.equals(parameterNames, that.parameterNames)
					&& Objects.equals(docText, that.docText)
					&& Objects.equals(docParams, that.docParams)
					&& Objects.equals(docResult, that.docResult)
					&& Objects.equals(inferredResult, that.inferredResult)
					&& callType == that.callType;
		}

		@Override
		public int hashCode() {
			return Objects.hash(offset, ownerClass, parameterNames, docText, docParams, docResult,
					inferredResult, isGetter, callType);
		}
	}

	public record WriteRange(int startOffset, int endOffset) {
		public WriteRange {
			if (startOffset < 0 || endOffset < startOffset) {
				throw new IllegalArgumentException("Некорректный диапазон WRITE-операции");
			}
		}
	}

	static record CompletionAnalysis(
			@NotNull Map<String, List<MethodInfo>> methods,
			@NotNull List<WriteRange> semanticWriteRanges,
			@NotNull Set<String> variableKeys
	) {}

	static record CompletionName(@NotNull String name, boolean getter) {}

	public static final class DocParam {
		public final @NotNull String name;
		public final @Nullable String type;
		public final @Nullable String description;

		public DocParam(@NotNull String name, @Nullable String type, @Nullable String description) {
			this.name = name;
			this.type = type;
			this.description = description;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;
			DocParam docParam = (DocParam) o;
			return Objects.equals(name, docParam.name)
					&& Objects.equals(type, docParam.type)
					&& Objects.equals(description, docParam.description);
		}

		@Override
		public int hashCode() {
			return Objects.hash(name, type, description);
		}
	}

	private static final com.intellij.openapi.diagnostic.Logger LOG =
			com.intellij.openapi.diagnostic.Logger.getInstance(P3MethodFileIndex.class);

	@Override
	public @NotNull ID<String, List<MethodInfo>> getName() {
		return NAME;
	}

	@Override
	public @NotNull DataIndexer<String, List<MethodInfo>, FileContent> getIndexer() {
		return inputData -> {
			Map<String, List<MethodInfo>> result = new HashMap<>();
			try {
				P3MethodFileAnalysisContext analysis = P3MethodFileAnalysisContext.forFileContent(inputData);
				indexText(analysis.text(), result, null, null, analysis);
			} catch (Exception e) {
				P3IndexExceptionUtil.rethrowIfControlFlow(e);
				LOG.error("[Parser3Index] Error indexing methods in file: " + inputData.getFileName(), e);
			}

			return result;
		};
	}

	static @NotNull Map<String, List<MethodInfo>> indexText(@NotNull String text) {
		Map<String, List<MethodInfo>> result = new HashMap<>();
		indexText(text, result, null, null);
		return result;
	}

	static @NotNull CompletionAnalysis indexTextForCompletion(@NotNull String text) {
		Map<String, List<MethodInfo>> result = new HashMap<>();
		ArrayList<WriteRange> semanticWriteRanges = new ArrayList<>();
		LinkedHashSet<String> variableKeys = new LinkedHashSet<>();
		indexText(text, result, semanticWriteRanges, variableKeys);
		return new CompletionAnalysis(
				result, List.copyOf(semanticWriteRanges), Set.copyOf(variableKeys));
	}

	static @NotNull List<CompletionName> collectCompletionNames(@NotNull String text) {
		if (P3VariableFileIndex.isBinaryContent(text)) return List.of();
		LinkedHashSet<CompletionName> result = new LinkedHashSet<>();
		Matcher matcher = METHOD_PATTERN.matcher(text);
		int declarationIndex = 0;
		while (matcher.find()) {
			if ((declarationIndex++ & 127) == 0) ProgressManager.checkCanceled();
			String methodName = matcher.group(2);
			if (!isIndexableMethodName(methodName)) continue;
			boolean getter = methodName.startsWith("GET_");
			if (getter) methodName = methodName.substring(4);
			if (!methodName.isEmpty()) result.add(new CompletionName(methodName, getter));
		}
		return result.isEmpty() ? List.of() : List.copyOf(result);
	}

	/** Возвращает имена MAIN-методов тем же разбором заголовков, без вывода результатов. */
	public static @NotNull Set<String> collectTopLevelMethodNames(@NotNull String text) {
		if (P3VariableFileIndex.isBinaryContent(text)) return Set.of();
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		Set<String> result = new LinkedHashSet<>();
		Matcher matcher = METHOD_PATTERN.matcher(text);
		int declarationIndex = 0;
		while (matcher.find()) {
			if ((declarationIndex++ & 127) == 0) ProgressManager.checkCanceled();
			String name = matcher.group(2);
			if (!isIndexableMethodName(name)) continue;
			int offset = text.charAt(matcher.start()) == '^' ? matcher.start() + 1 : matcher.start();
			String owner = Parser3ClassUtils.findOwnerClass(offset, classes);
			if (owner != null && !"MAIN".equals(owner)) continue;
			result.add(name.startsWith("GET_") ? name.substring(4) : name);
		}
		return Set.copyOf(result);
	}

	static @NotNull List<WriteRange> parseSemanticWriteRanges(@NotNull String text) {
		if (P3VariableFileIndex.isBinaryContent(text)) return List.of();
		List<Parser3ClassUtils.ClassBoundary> classes = Parser3ClassUtils.findClassBoundaries(text);
		List<Parser3ClassUtils.MethodBoundary> methods =
				Parser3ClassUtils.findMethodBoundaries(text, classes);
		List<P3ParserOperation> operations = P3VariableParser.parseOperations(text, classes, methods);
		ArrayList<WriteRange> ranges = new ArrayList<>();
		for (int i = 0; i < operations.size(); i++) {
			if ((i & 127) == 0) ProgressManager.checkCanceled();
			P3ParserOperation operation = operations.get(i);
			if (operation.lookupMode == P3LookupMode.WRITE) {
				ranges.add(new WriteRange(operation.startOffset, operation.endOffset));
			}
		}
		P3CompletionPerfLog.recordParsedChars("methodSemanticWriteRanges", text.length());
		return ranges.isEmpty() ? List.of() : List.copyOf(ranges);
	}

	private static void indexText(
			@NotNull String text,
			@NotNull Map<String, List<MethodInfo>> result,
			@Nullable List<WriteRange> semanticWriteRanges,
			@Nullable Set<String> variableKeys
	) {
		indexText(text, result, semanticWriteRanges, variableKeys, null);
	}

	private static void indexText(
			@NotNull String text,
			@NotNull Map<String, List<MethodInfo>> result,
			@Nullable List<WriteRange> semanticWriteRanges,
			@Nullable Set<String> variableKeys,
			@Nullable P3MethodFileAnalysisContext sharedAnalysis
	) {
		if (P3VariableFileIndex.isBinaryContent(text)) return;
		Matcher matcher = METHOD_PATTERN.matcher(text);
		int declarationIndex = 0;
		boolean hasIndexableMethod = false;
		while (matcher.find()) {
			if ((declarationIndex++ & 127) == 0) ProgressManager.checkCanceled();
			if (isIndexableMethodName(matcher.group(2))) {
				hasIndexableMethod = true;
				break;
			}
		}
		if (!hasIndexableMethod) {
			if (variableKeys != null) {
				variableKeys.addAll(P3VariableFileIndex.parseVariablesFromText(text).keySet());
			}
			return;
		}
		matcher.reset();

		long analysisStart = P3CompletionPerfLog.now();
		P3MethodFileAnalysisContext analysisContext = sharedAnalysis != null
				? sharedAnalysis : P3MethodFileAnalysisContext.create(text);
		P3CompletionPerfLog.recordStage("P3MethodFileIndex", "stage=createAnalysis",
				P3CompletionPerfLog.now() - analysisStart);
		List<Parser3ClassUtils.ClassBoundary> classes = analysisContext.classes();
		List<Parser3ClassUtils.MethodBoundary> methods = analysisContext.methods();

		long methodLoopStart = P3CompletionPerfLog.now();
		P3MethodResultResolver.withFileAnalysisContext(analysisContext, () -> {
			int methodIndex = 0;
			while (matcher.find()) {
				if ((methodIndex++ & 127) == 0) ProgressManager.checkCanceled();
				P3MethodCallType explicitCallType = P3MethodCallType.fromDirective(matcher.group(1));
				String methodName = matcher.group(2);
				String boundaryMethodName = methodName;

				if (!isIndexableMethodName(methodName)) continue;

				boolean isGetter = false;
				if (methodName.startsWith("GET_")) {
					methodName = methodName.substring(4);
					isGetter = true;
				}

				int offset = text.charAt(matcher.start()) == '^' ? matcher.start() + 1 : matcher.start();
				String paramsStr = matcher.group(3);
				List<String> parameterNames = parseParameterNames(paramsStr);
				String ownerClass = Parser3ClassUtils.findOwnerClass(offset, classes);
				P3MethodCallType callType = explicitCallType != P3MethodCallType.ANY
						? explicitCallType
						: analysisContext.defaultCallType(offset, ownerClass);
				P3MethodDoc doc = P3MethodDoc.parseFromText(text, offset);
				Parser3ClassUtils.MethodBoundary boundary =
						analysisContext.findMethodBoundary(boundaryMethodName, offset, ownerClass);
				if (boundary == null) {
					boundary = findMethodBoundary(boundaryMethodName, offset, ownerClass, methods);
				}
				P3ResolvedValue inferredResult = boundary != null
						? analysisContext.inferResult(boundary)
						: null;
				if (semanticWriteRanges != null && boundary != null && inferredResult != null) {
					semanticWriteRanges.addAll(analysisContext.semanticWriteRanges(boundary));
				}

				MethodInfo methodInfo = createMethodInfo(
						offset,
						ownerClass,
						parameterNames,
						doc,
						inferredResult,
						isGetter,
						callType
				);
				result.computeIfAbsent(methodName, k -> new ArrayList<>()).add(methodInfo);
			}
			return null;
		});
		P3CompletionPerfLog.recordStage("P3MethodFileIndex", "stage=methodLoop",
				P3CompletionPerfLog.now() - methodLoopStart);
		if (variableKeys != null) variableKeys.addAll(analysisContext.parsedVariableKeys());
	}

	private static boolean isIndexableMethodName(@NotNull String methodName) {
		if (RESERVED_DIRECTIVES.contains(methodName)) return false;
		if (methodName.equals("GET") || methodName.equals("SET") || methodName.startsWith("SET_")) return false;
		return !methodName.equals("GET_DEFAULT");
	}

	private static @Nullable Parser3ClassUtils.MethodBoundary findMethodBoundary(
			@NotNull String methodName,
			int offset,
			@Nullable String ownerClass,
			@NotNull List<Parser3ClassUtils.MethodBoundary> methods
	) {
		for (Parser3ClassUtils.MethodBoundary boundary : methods) {
			if (boundary.start != offset) continue;
			if (!methodName.equals(boundary.name)) continue;
			if (!Objects.equals(ownerClass, boundary.ownerClass)) continue;
			return boundary;
		}
		return null;
	}

	private static @NotNull List<String> parseParameterNames(@Nullable String paramsStr) {
		return Parser3ClassUtils.parseParameterNames(paramsStr);
	}

	private static @NotNull MethodInfo createMethodInfo(
			int offset,
			@Nullable String ownerClass,
			@NotNull List<String> parameterNames,
			@Nullable P3MethodDoc doc,
			@Nullable P3ResolvedValue inferredResult,
			boolean isGetter,
			@NotNull P3MethodCallType callType
	) {
		if (doc == null) {
			return new MethodInfo(offset, ownerClass, parameterNames, null, List.of(), null,
					inferredResult, isGetter, callType);
		}

		List<DocParam> docParams = new ArrayList<>();
		for (P3MethodParameter param : doc.getParameters()) {
			docParams.add(new DocParam(param.getName(), param.getType(), param.getDescription()));
		}

		DocParam docResult = null;
		if (doc.getResult() != null) {
			P3MethodParameter result = doc.getResult();
			docResult = new DocParam(result.getName(), result.getType(), result.getDescription());
		}

		return new MethodInfo(offset, ownerClass, parameterNames, doc.getRawText(), docParams,
				docResult, inferredResult, isGetter, callType);
	}

	@Override
	public @NotNull KeyDescriptor<String> getKeyDescriptor() {
		return EnumeratorStringDescriptor.INSTANCE;
	}

	@Override
	public @NotNull DataExternalizer<List<MethodInfo>> getValueExternalizer() {
		return new DataExternalizer<>() {
			@Override
			public void save(@NotNull DataOutput out, List<MethodInfo> value) throws IOException {
				out.writeInt(value.size());
				for (MethodInfo info : value) {
					out.writeInt(info.offset);
					writeNullableString(out, info.ownerClass);

					out.writeInt(info.parameterNames.size());
					for (String param : info.parameterNames) {
						out.writeUTF(param);
					}

					writeNullableString(out, info.docText);

					out.writeInt(info.docParams.size());
					for (DocParam param : info.docParams) {
						out.writeUTF(param.name);
						writeNullableString(out, param.type);
						writeNullableString(out, param.description);
					}

					out.writeBoolean(info.docResult != null);
					if (info.docResult != null) {
						out.writeUTF(info.docResult.name);
						writeNullableString(out, info.docResult.type);
						writeNullableString(out, info.docResult.description);
					}

					out.writeBoolean(info.inferredResult != null);
					if (info.inferredResult != null) {
						writeResolvedValue(out, info.inferredResult);
					}

					out.writeBoolean(info.isGetter);
					out.writeUTF(info.callType.name());
				}
			}

			@Override
			public List<MethodInfo> read(@NotNull DataInput in) throws IOException {
				int size = in.readInt();
				List<MethodInfo> result = new ArrayList<>(size);
				for (int i = 0; i < size; i++) {
					int offset = in.readInt();
					String ownerClass = readNullableString(in);

					int paramCount = in.readInt();
					List<String> parameterNames = new ArrayList<>(paramCount);
					for (int j = 0; j < paramCount; j++) {
						parameterNames.add(in.readUTF());
					}

					String docText = readNullableString(in);

					int docParamCount = in.readInt();
					List<DocParam> docParams = new ArrayList<>(docParamCount);
					for (int j = 0; j < docParamCount; j++) {
						String name = in.readUTF();
						String type = readNullableString(in);
						String description = readNullableString(in);
						docParams.add(new DocParam(name, type, description));
					}

					DocParam docResult = null;
					if (in.readBoolean()) {
						docResult = new DocParam(in.readUTF(), readNullableString(in), readNullableString(in));
					}

					P3ResolvedValue inferredResult = null;
					if (in.readBoolean()) {
						inferredResult = readResolvedValue(in);
					}

					boolean isGetter = in.readBoolean();
					P3MethodCallType callType = P3MethodCallType.valueOf(in.readUTF());
					result.add(new MethodInfo(offset, ownerClass, parameterNames, docText,
							docParams, docResult, inferredResult, isGetter, callType));
				}
				return result;
			}
		};
	}

	private static void writeResolvedValue(@NotNull DataOutput out, @NotNull P3ResolvedValue value) throws IOException {
		out.writeUTF(value.className);
		writeNullableString(out, value.sourceVarKey);
		writeNullableString(out, value.methodName);
		writeNullableString(out, value.targetClassName);
		writeNullableString(out, value.receiverVarKey);

		if (value.columns != null) {
			out.writeInt(value.columns.size());
			for (String column : value.columns) {
				out.writeUTF(column);
			}
		} else {
			out.writeInt(0);
		}
		writeNullableString(out, value.columnShape);

		P3HashEntry.writeMap(out, value.hashKeys);

		if (value.hashSourceVars != null) {
			out.writeInt(value.hashSourceVars.size());
			for (String sourceVar : value.hashSourceVars) {
				out.writeUTF(sourceVar);
			}
		} else {
			out.writeInt(0);
		}
	}

	private static @NotNull P3ResolvedValue readResolvedValue(@NotNull DataInput in) throws IOException {
		String className = in.readUTF();
		String sourceVarKey = readNullableString(in);
		String methodName = readNullableString(in);
		String targetClassName = readNullableString(in);
		String receiverVarKey = readNullableString(in);

		int columnsCount = in.readInt();
		List<String> columns = null;
		if (columnsCount > 0) {
			columns = new ArrayList<>(columnsCount);
			for (int i = 0; i < columnsCount; i++) {
				columns.add(in.readUTF());
			}
		}
		String columnShape = readNullableString(in);

		Map<String, P3HashEntry> hashKeys = P3HashEntry.readMap(in);

		int sourceVarsCount = in.readInt();
		List<String> hashSourceVars = null;
		if (sourceVarsCount > 0) {
			hashSourceVars = new ArrayList<>(sourceVarsCount);
			for (int i = 0; i < sourceVarsCount; i++) {
				hashSourceVars.add(in.readUTF());
			}
		}

		return P3ResolvedValue.of(className, columns, columnShape, sourceVarKey, hashKeys, hashSourceVars, methodName, targetClassName, receiverVarKey);
	}

	private static void writeNullableString(@NotNull DataOutput out, @Nullable String value) throws IOException {
		out.writeBoolean(value != null);
		if (value != null) {
			out.writeUTF(value);
		}
	}

	private static @Nullable String readNullableString(@NotNull DataInput in) throws IOException {
		return in.readBoolean() ? in.readUTF() : null;
	}

	@Override
	public int getVersion() {
		return 47; // v47: результат с HTML и вложенным ; сохраняет корректную форму значения
	}

	@Override
	public FileBasedIndex.@NotNull InputFilter getInputFilter() {
		return Parser3FileUtils::isParser3File;
	}

	@Override
	public boolean dependsOnFileContent() {
		return true;
	}
}
