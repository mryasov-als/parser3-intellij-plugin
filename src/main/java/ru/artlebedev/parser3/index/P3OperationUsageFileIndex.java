package ru.artlebedev.parser3.index;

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
import ru.artlebedev.parser3.utils.Parser3FileUtils;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Компактный индекс кандидатов для обратной навигации по ключам hash.
 * Полные operation-записи остаются только в основном operation-index.
 */
public final class P3OperationUsageFileIndex
		extends FileBasedIndexExtension<
				String,
				List<P3OperationUsageFileIndex.OperationReference>> {
	public static final ID<String, List<OperationReference>> NAME =
			ID.create("parser3.operationUsages");
	private static final String ROOT_MEMBER_KEY_PREFIX = "root-member:";
	private static final String ALIAS_SOURCE_KEY_PREFIX = "alias-source:";
	private static final String ALIAS_SOURCE_CHAIN_KEY_PREFIX = "alias-source-chain:";
	private static final String ITERATOR_SOURCE_CHAIN_KEY_PREFIX = "iterator-source-chain:";
	private static final String METHOD_RESULT_KEY_PREFIX = "method-result:";
	private static final char KEY_PART_SEPARATOR = '\u0002';

	public static final class OperationReference {
		public final @NotNull String root;
		public final int startOffset;
		public final int endOffset;
		public final @NotNull P3OperationFileIndex.OperationKind kind;

		private OperationReference(
				@NotNull String root,
				int startOffset,
				int endOffset,
				@NotNull P3OperationFileIndex.OperationKind kind
		) {
			this.root = root;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.kind = kind;
		}

		private static @NotNull OperationReference fromOperation(
				@NotNull P3OperationFileIndex.OperationInfo operation
		) {
			return new OperationReference(
					operation.root,
					operation.startOffset,
					operation.endOffset,
					operation.kind
			);
		}

		public boolean matches(@NotNull P3OperationFileIndex.OperationInfo operation) {
			return root.equals(operation.root)
					&& startOffset == operation.startOffset
					&& endOffset == operation.endOffset
					&& kind == operation.kind;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) return true;
			if (!(object instanceof OperationReference that)) return false;
			return startOffset == that.startOffset
					&& endOffset == that.endOffset
					&& root.equals(that.root)
					&& kind == that.kind;
		}

		@Override
		public int hashCode() {
			return Objects.hash(root, startOffset, endOffset, kind);
		}
	}

	public static @NotNull Map<String, List<OperationReference>> buildUsageDataFromText(
			@NotNull String text
	) {
		Map<String, List<P3OperationFileIndex.OperationInfo>> operationData =
				P3OperationFileIndex.buildOperationDataFromText(text);
		return buildUsageData(operationData);
	}

	public static @NotNull Map<String, List<OperationReference>> buildUsageData(
			@NotNull Map<String, List<P3OperationFileIndex.OperationInfo>> operationData
	) {
		Map<String, List<OperationReference>> result = new HashMap<>();
		for (List<P3OperationFileIndex.OperationInfo> operations : operationData.values()) {
			for (P3OperationFileIndex.OperationInfo operation : operations) {
				OperationReference reference = OperationReference.fromOperation(operation);
				Set<String> indexedMembers = new LinkedHashSet<>();
				for (int segmentIndex = 1;
						segmentIndex < operation.segments.size();
						segmentIndex++) {
					String parentChain = P3VariableAccessExpression.buildChain(
							operation.segments,
							operation.segmentAccessKinds,
							segmentIndex
					);
					String memberName = operation.segments.get(segmentIndex);
					String memberKey = rootMemberIndexKey(parentChain, memberName);
					if (!indexedMembers.add(memberKey)) {
						continue;
					}
					result.computeIfAbsent(
									memberKey,
									ignored -> new ArrayList<>()
							)
							.add(reference);
				}

				String aliasSourceRoot = aliasSourceRoot(operation);
				if (aliasSourceRoot != null) {
					result.computeIfAbsent(
									aliasSourceIndexKey(aliasSourceRoot),
									ignored -> new ArrayList<>()
							)
							.add(reference);
				}
				String aliasSourceChain = aliasSourceChain(operation);
				if (aliasSourceChain != null) {
					result.computeIfAbsent(
									aliasSourceChainIndexKey(aliasSourceChain),
									ignored -> new ArrayList<>()
							)
							.add(reference);
				}
				String iteratorSourceChain = iteratorSourceChain(operation);
				if (iteratorSourceChain != null) {
					result.computeIfAbsent(
									iteratorSourceChainIndexKey(iteratorSourceChain),
									ignored -> new ArrayList<>()
							)
							.add(reference);
				}
				String methodResultName = methodResultName(operation);
				if (methodResultName != null) {
					result.computeIfAbsent(
									methodResultIndexKey(methodResultName),
									ignored -> new ArrayList<>()
							)
							.add(reference);
				}
			}
		}
		return result;
	}

	public static @NotNull String rootMemberIndexKey(
			@NotNull String root,
			@NotNull String memberName
	) {
		return ROOT_MEMBER_KEY_PREFIX + root + KEY_PART_SEPARATOR + memberName;
	}

	public static @NotNull String aliasSourceIndexKey(@NotNull String sourceRoot) {
		return ALIAS_SOURCE_KEY_PREFIX + sourceRoot;
	}

	public static @NotNull String aliasSourceChainIndexKey(
			@NotNull String sourceChain
	) {
		return ALIAS_SOURCE_CHAIN_KEY_PREFIX + sourceChain;
	}

	public static @NotNull String iteratorSourceChainIndexKey(
			@NotNull String sourceChain
	) {
		return ITERATOR_SOURCE_CHAIN_KEY_PREFIX + sourceChain;
	}

	public static @NotNull String methodResultIndexKey(@NotNull String methodName) {
		return METHOD_RESULT_KEY_PREFIX + methodName;
	}

	private static @Nullable String aliasSourceRoot(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		String sourceChain = aliasSourceChain(operation);
		return sourceChain != null
				? P3VariableAccessExpression.parse(sourceChain).root
				: null;
	}

	private static @Nullable String aliasSourceChain(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		if ((operation.kind != P3OperationFileIndex.OperationKind.ALIAS
				&& operation.kind != P3OperationFileIndex.OperationKind.COPY)
				|| operation.sourceExpression == null
				|| operation.sourceExpression.isBlank()) {
			return null;
		}
		String sourceExpression = operation.sourceExpression.trim();
		if (sourceExpression.startsWith("$")) {
			sourceExpression = sourceExpression.substring(1);
		}
		if (sourceExpression.isEmpty()) {
			return null;
		}
		P3VariableAccessExpression access =
				P3VariableAccessExpression.parse(sourceExpression);
		return P3VariableAccessExpression.buildChain(
				access.segments,
				access.segmentAccessKinds,
				access.segments.size()
		);
	}

	private static @Nullable String iteratorSourceChain(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		if (operation.kind != P3OperationFileIndex.OperationKind.ITERATOR_BINDING
				|| operation.bindingKind != P3BindingKind.COLLECTION_ITERATOR
				|| operation.iteratorReceiverSegments.isEmpty()
				|| operation.iteratorValueParameterName == null
				|| operation.iteratorValueParameterName.isEmpty()) {
			return null;
		}
		return P3VariableAccessExpression.buildChain(
				operation.iteratorReceiverSegments,
				operation.segmentAccessKinds,
				operation.iteratorReceiverSegments.size()
		);
	}

	private static @Nullable String methodResultName(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		String callHead = methodResultCallHead(operation);
		if (callHead == null) {
			return null;
		}
		String name = callHead.substring(1);
		int separator = Math.max(
				name.lastIndexOf(':'),
				name.lastIndexOf('.')
		);
		String methodName = separator >= 0 ? name.substring(separator + 1) : name;
		return methodName.isEmpty() ? null : methodName;
	}

	public static @Nullable String methodResultCallHead(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		if (operation.kind != P3OperationFileIndex.OperationKind.ASSIGNMENT
				|| operation.rightHandExpression == null) {
			return null;
		}
		String expression = operation.rightHandExpression.trim();
		if (!expression.startsWith("^") || expression.length() == 1) {
			return null;
		}
		int end = 1;
		while (end < expression.length()) {
			char ch = expression.charAt(end);
			if (ch == '['
					|| ch == '('
					|| ch == '{'
					|| Character.isWhitespace(ch)) {
				break;
			}
			end++;
		}
		if (end <= 1) {
			return null;
		}
		return expression.substring(0, end);
	}

	@Override
	public @NotNull ID<String, List<OperationReference>> getName() {
		return NAME;
	}

	@Override
	public @NotNull DataIndexer<String, List<OperationReference>, FileContent> getIndexer() {
		return inputData ->
				buildUsageData(P3OperationFileIndex.buildOperationData(inputData));
	}

	@Override
	public @NotNull KeyDescriptor<String> getKeyDescriptor() {
		return EnumeratorStringDescriptor.INSTANCE;
	}

	@Override
	public @NotNull DataExternalizer<List<OperationReference>> getValueExternalizer() {
		return new DataExternalizer<>() {
			@Override
			public void save(
					@NotNull DataOutput out,
					@NotNull List<OperationReference> value
			) throws IOException {
				out.writeInt(value.size());
				for (OperationReference reference : value) {
					writeString(out, reference.root);
					out.writeInt(reference.startOffset);
					out.writeInt(reference.endOffset);
					out.writeUTF(reference.kind.name());
				}
			}

			@Override
			public @NotNull List<OperationReference> read(
					@NotNull DataInput in
			) throws IOException {
				int size = in.readInt();
				List<OperationReference> result = new ArrayList<>(size);
				for (int i = 0; i < size; i++) {
					result.add(new OperationReference(
							readString(in),
							in.readInt(),
							in.readInt(),
							P3OperationFileIndex.OperationKind.valueOf(in.readUTF())
					));
				}
				return result;
			}
		};
	}

	@Override
	public int getVersion() {
		return 4; // v4: индексируется связь iterator value с receiver
	}

	@Override
	public FileBasedIndex.@NotNull InputFilter getInputFilter() {
		return Parser3FileUtils::isParser3File;
	}

	@Override
	public boolean dependsOnFileContent() {
		return true;
	}

	private static void writeString(
			@NotNull DataOutput out,
			@NotNull String value
	) throws IOException {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		out.writeInt(bytes.length);
		out.write(bytes);
	}

	private static @NotNull String readString(@NotNull DataInput in) throws IOException {
		int length = in.readInt();
		byte[] bytes = new byte[length];
		in.readFully(bytes);
		return new String(bytes, StandardCharsets.UTF_8);
	}
}
