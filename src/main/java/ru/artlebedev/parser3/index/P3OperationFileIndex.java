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
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Индекс Parser3-compatible operations.
 * Хранит независимый operation-слой для внешних файлов, не меняя legacy variable index.
 */
public final class P3OperationFileIndex extends FileBasedIndexExtension<String, List<P3OperationFileIndex.OperationInfo>> {
	public static final ID<String, List<OperationInfo>> NAME = ID.create("parser3.operations");

	public enum OperationKind {
		ACCESS,
		CALL,
		CONSTRUCTOR_CALL,
		ASSIGNMENT,
		MUTATION,
		ITERATOR_BINDING,
		ALIAS,
		COPY
	}

	public static final class OperationInfo {
		public final @NotNull OperationKind kind;
		public final @NotNull String expression;
		public final @NotNull String root;
		public final @NotNull List<String> segments;
		public final @NotNull List<Integer> segmentOffsets;
		public final @NotNull List<Integer> segmentEndOffsets;
		public final @NotNull List<P3SegmentAccessKind> segmentAccessKinds;
		public final int startOffset;
		public final int endOffset;
		public final @Nullable String ownerClass;
		public final @Nullable String ownerMethod;
		public final @NotNull P3LookupMode lookupMode;
		public final @NotNull P3OperationEffect effect;
		public final @Nullable String sourceExpression;
		public final @Nullable String rightHandExpression;
		public final @Nullable P3OperationValueShape valueShape;
		public final @Nullable String iteratorKeyParameterName;
		public final int iteratorKeyParameterOffset;
		public final @Nullable String iteratorValueParameterName;
		public final int iteratorValueParameterOffset;
		public final @Nullable String iteratorReceiverExpression;
		public final @NotNull List<String> iteratorReceiverSegments;
		public final boolean iteratorOwnerMethodHasLocals;

		public OperationInfo(
				@NotNull OperationKind kind,
				@NotNull String expression,
				@NotNull String root,
				@NotNull List<String> segments,
				@NotNull List<Integer> segmentOffsets,
				@NotNull List<Integer> segmentEndOffsets,
				@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
				int startOffset,
				int endOffset,
				@Nullable String ownerClass,
				@Nullable String ownerMethod,
				@NotNull P3LookupMode lookupMode,
				@NotNull P3OperationEffect effect,
				@Nullable String sourceExpression,
				@Nullable String rightHandExpression,
				@Nullable P3OperationValueShape valueShape,
				@Nullable String iteratorKeyParameterName,
				int iteratorKeyParameterOffset,
				@Nullable String iteratorValueParameterName,
				int iteratorValueParameterOffset,
				@Nullable String iteratorReceiverExpression,
				@NotNull List<String> iteratorReceiverSegments,
				boolean iteratorOwnerMethodHasLocals
		) {
			this.kind = kind;
			this.expression = expression;
			this.root = root;
			this.segments = List.copyOf(segments);
			this.segmentOffsets = List.copyOf(segmentOffsets);
			this.segmentEndOffsets = P3SegmentAccessKind.normalizeEndOffsets(segments, segmentOffsets, segmentEndOffsets);
			this.segmentAccessKinds = P3SegmentAccessKind.normalize(segments, segmentAccessKinds);
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.ownerClass = ownerClass;
			this.ownerMethod = ownerMethod;
			this.lookupMode = lookupMode;
			this.effect = effect;
			this.sourceExpression = sourceExpression;
			this.rightHandExpression = rightHandExpression;
			this.valueShape = valueShape;
			this.iteratorKeyParameterName = iteratorKeyParameterName;
			this.iteratorKeyParameterOffset = iteratorKeyParameterOffset;
			this.iteratorValueParameterName = iteratorValueParameterName;
			this.iteratorValueParameterOffset = iteratorValueParameterOffset;
			this.iteratorReceiverExpression = iteratorReceiverExpression;
			this.iteratorReceiverSegments = List.copyOf(iteratorReceiverSegments);
			this.iteratorOwnerMethodHasLocals = iteratorOwnerMethodHasLocals;
		}

		static @NotNull OperationInfo fromOperation(@NotNull P3ParserOperation operation) {
			String sourceExpression = null;
			String rightHandExpression = null;
			String iteratorKeyParameterName = null;
			int iteratorKeyParameterOffset = -1;
			String iteratorValueParameterName = null;
			int iteratorValueParameterOffset = -1;
			String iteratorReceiverExpression = null;
			List<String> iteratorReceiverSegments = List.of();
			boolean iteratorOwnerMethodHasLocals = false;
			if (operation instanceof P3AliasOperation aliasOperation) {
				sourceExpression = aliasOperation.sourceExpression;
			} else if (operation instanceof P3CopyOperation copyOperation) {
				sourceExpression = copyOperation.sourceExpression;
			} else if (operation instanceof P3AssignmentOperation assignmentOperation) {
				rightHandExpression = assignmentOperation.rightHandExpression;
			} else if (operation instanceof P3IteratorBindingOperation iteratorOperation) {
				iteratorKeyParameterName = iteratorOperation.keyParameterName;
				iteratorKeyParameterOffset = iteratorOperation.keyParameterOffset;
				iteratorValueParameterName = iteratorOperation.valueParameterName;
				iteratorValueParameterOffset = iteratorOperation.valueParameterOffset;
				iteratorReceiverExpression = iteratorOperation.receiverExpression;
				iteratorReceiverSegments = iteratorOperation.receiverSegments;
				iteratorOwnerMethodHasLocals = iteratorOperation.ownerMethodHasLocals;
			}
			return new OperationInfo(
					kindOf(operation),
					operation.expression,
					operation.root,
					operation.segments,
					operation.segmentOffsets,
					operation.segmentEndOffsets,
					operation.segmentAccessKinds,
					operation.startOffset,
					operation.endOffset,
					operation.ownerClass,
					operation.ownerMethod,
					operation.lookupMode,
					operation.effect,
					sourceExpression,
					rightHandExpression,
					operation.valueShape,
					iteratorKeyParameterName,
					iteratorKeyParameterOffset,
					iteratorValueParameterName,
					iteratorValueParameterOffset,
					iteratorReceiverExpression,
					iteratorReceiverSegments,
					iteratorOwnerMethodHasLocals
			);
		}

		private static @NotNull OperationKind kindOf(@NotNull P3ParserOperation operation) {
			if (operation instanceof P3AccessOperation) return OperationKind.ACCESS;
			if (operation instanceof P3ConstructorCallOperation) return OperationKind.CONSTRUCTOR_CALL;
			if (operation instanceof P3CallOperation) return OperationKind.CALL;
			if (operation instanceof P3AssignmentOperation) return OperationKind.ASSIGNMENT;
			if (operation instanceof P3MutationOperation) return OperationKind.MUTATION;
			if (operation instanceof P3IteratorBindingOperation) return OperationKind.ITERATOR_BINDING;
			if (operation instanceof P3AliasOperation) return OperationKind.ALIAS;
			if (operation instanceof P3CopyOperation) return OperationKind.COPY;
			return OperationKind.ACCESS;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) return true;
			if (!(object instanceof OperationInfo that)) return false;
			return startOffset == that.startOffset
					&& endOffset == that.endOffset
					&& kind == that.kind
					&& expression.equals(that.expression)
					&& root.equals(that.root)
					&& segments.equals(that.segments)
					&& segmentOffsets.equals(that.segmentOffsets)
					&& segmentEndOffsets.equals(that.segmentEndOffsets)
					&& segmentAccessKinds.equals(that.segmentAccessKinds)
					&& Objects.equals(ownerClass, that.ownerClass)
					&& Objects.equals(ownerMethod, that.ownerMethod)
					&& lookupMode == that.lookupMode
					&& effect == that.effect
					&& Objects.equals(sourceExpression, that.sourceExpression)
					&& Objects.equals(rightHandExpression, that.rightHandExpression)
					&& Objects.equals(valueShape, that.valueShape)
					&& Objects.equals(iteratorKeyParameterName, that.iteratorKeyParameterName)
					&& iteratorKeyParameterOffset == that.iteratorKeyParameterOffset
					&& Objects.equals(iteratorValueParameterName, that.iteratorValueParameterName)
					&& iteratorValueParameterOffset == that.iteratorValueParameterOffset
					&& Objects.equals(iteratorReceiverExpression, that.iteratorReceiverExpression)
					&& iteratorReceiverSegments.equals(that.iteratorReceiverSegments)
					&& iteratorOwnerMethodHasLocals == that.iteratorOwnerMethodHasLocals;
		}

		@Override
		public int hashCode() {
			return Objects.hash(
					kind,
					expression,
					root,
					segments,
					segmentOffsets,
					segmentEndOffsets,
					segmentAccessKinds,
					startOffset,
					endOffset,
					ownerClass,
					ownerMethod,
					lookupMode,
					effect,
					sourceExpression,
					rightHandExpression,
					valueShape,
					iteratorKeyParameterName,
					iteratorKeyParameterOffset,
					iteratorValueParameterName,
					iteratorValueParameterOffset,
					iteratorReceiverExpression,
					iteratorReceiverSegments,
					iteratorOwnerMethodHasLocals
			);
		}
	}

	public static @NotNull Map<String, List<OperationInfo>> buildOperationDataFromText(@NotNull String text) {
		Map<String, List<OperationInfo>> result = new HashMap<>();
		if (P3VariableFileIndex.isBinaryContent(text)) return result;
		for (P3ParserOperation operation : P3VariableFileIndex.parseOperationsFromText(text)) {
			result.computeIfAbsent(operation.root, ignored -> new ArrayList<>())
					.add(OperationInfo.fromOperation(operation));
		}
		return result;
	}

	@Override
	public @NotNull ID<String, List<OperationInfo>> getName() {
		return NAME;
	}

	@Override
	public @NotNull DataIndexer<String, List<OperationInfo>, FileContent> getIndexer() {
		return inputData -> buildOperationDataFromText(inputData.getContentAsText().toString());
	}

	@Override
	public @NotNull KeyDescriptor<String> getKeyDescriptor() {
		return EnumeratorStringDescriptor.INSTANCE;
	}

	@Override
	public @NotNull DataExternalizer<List<OperationInfo>> getValueExternalizer() {
		return new DataExternalizer<>() {
			@Override
			public void save(@NotNull DataOutput out, @NotNull List<OperationInfo> value) throws IOException {
				out.writeInt(value.size());
				for (OperationInfo info : value) {
					out.writeUTF(info.kind.name());
					writeString(out, info.expression);
					writeString(out, info.root);
					writeStringList(out, info.segments);
					writeIntegerList(out, info.segmentOffsets);
					writeIntegerList(out, info.segmentEndOffsets);
					writeSegmentAccessKindList(out, info.segmentAccessKinds);
					out.writeInt(info.startOffset);
					out.writeInt(info.endOffset);
					writeNullableString(out, info.ownerClass);
					writeNullableString(out, info.ownerMethod);
					out.writeUTF(info.lookupMode.name());
					out.writeUTF(info.effect.name());
					writeNullableString(out, info.sourceExpression);
					writeNullableString(out, info.rightHandExpression);
					writeNullableValueShape(out, info.valueShape);
					writeNullableString(out, info.iteratorKeyParameterName);
					out.writeInt(info.iteratorKeyParameterOffset);
					writeNullableString(out, info.iteratorValueParameterName);
					out.writeInt(info.iteratorValueParameterOffset);
					writeNullableString(out, info.iteratorReceiverExpression);
					writeStringList(out, info.iteratorReceiverSegments);
					out.writeBoolean(info.iteratorOwnerMethodHasLocals);
				}
			}

			@Override
			public @NotNull List<OperationInfo> read(@NotNull DataInput in) throws IOException {
				int size = in.readInt();
				List<OperationInfo> result = new ArrayList<>(size);
				for (int i = 0; i < size; i++) {
					result.add(new OperationInfo(
							OperationKind.valueOf(in.readUTF()),
							readString(in),
							readString(in),
							readStringList(in),
							readIntegerList(in),
							readIntegerList(in),
							readSegmentAccessKindList(in),
							in.readInt(),
							in.readInt(),
							readNullableString(in),
							readNullableString(in),
							P3LookupMode.valueOf(in.readUTF()),
							P3OperationEffect.valueOf(in.readUTF()),
							readNullableString(in),
							readNullableString(in),
							readNullableValueShape(in),
							readNullableString(in),
							in.readInt(),
							readNullableString(in),
							in.readInt(),
							readNullableString(in),
							readStringList(in),
							in.readBoolean()
					));
				}
				return result;
			}
		};
	}

	@Override
	public int getVersion() {
		return 10; // v10: valueShape хранит provenance для method/source/receiver shape
	}

	@Override
	public FileBasedIndex.@NotNull InputFilter getInputFilter() {
		return Parser3FileUtils::isParser3File;
	}

	@Override
	public boolean dependsOnFileContent() {
		return true;
	}

	private static void writeNullableString(@NotNull DataOutput out, @Nullable String value) throws IOException {
		out.writeBoolean(value != null);
		if (value != null) {
			writeString(out, value);
		}
	}

	private static void writeNullableValueShape(
			@NotNull DataOutput out,
			@Nullable P3OperationValueShape valueShape
	) throws IOException {
		out.writeBoolean(valueShape != null);
		if (valueShape == null) return;
		writeString(out, valueShape.className);
		writeNullableStringList(out, valueShape.columns);
		writeNullableString(out, valueShape.columnShape);
		writeNullableString(out, valueShape.sourceVarKey);
		writeNullableString(out, valueShape.methodName);
		writeNullableString(out, valueShape.targetClassName);
		writeNullableString(out, valueShape.receiverVarKey);
	}

	private static @Nullable String readNullableString(@NotNull DataInput in) throws IOException {
		return in.readBoolean() ? readString(in) : null;
	}

	private static @Nullable P3OperationValueShape readNullableValueShape(@NotNull DataInput in) throws IOException {
		if (!in.readBoolean()) return null;
		return new P3OperationValueShape(
				readString(in),
				readNullableStringList(in),
				readNullableString(in),
				readNullableString(in),
				readNullableString(in),
				readNullableString(in),
				readNullableString(in)
		);
	}

	private static void writeNullableStringList(@NotNull DataOutput out, @Nullable List<String> values) throws IOException {
		out.writeBoolean(values != null);
		if (values != null) {
			writeStringList(out, values);
		}
	}

	private static @Nullable List<String> readNullableStringList(@NotNull DataInput in) throws IOException {
		return in.readBoolean() ? readStringList(in) : null;
	}

	private static void writeStringList(@NotNull DataOutput out, @NotNull List<String> values) throws IOException {
		out.writeInt(values.size());
		for (String value : values) {
			writeString(out, value);
		}
	}

	private static @NotNull List<String> readStringList(@NotNull DataInput in) throws IOException {
		int size = in.readInt();
		List<String> result = new ArrayList<>(size);
		for (int i = 0; i < size; i++) {
			result.add(readString(in));
		}
		return result;
	}

	private static void writeString(@NotNull DataOutput out, @NotNull String value) throws IOException {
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

	private static void writeIntegerList(@NotNull DataOutput out, @NotNull List<Integer> values) throws IOException {
		out.writeInt(values.size());
		for (Integer value : values) {
			out.writeInt(value);
		}
	}

	private static @NotNull List<Integer> readIntegerList(@NotNull DataInput in) throws IOException {
		int size = in.readInt();
		List<Integer> result = new ArrayList<>(size);
		for (int i = 0; i < size; i++) {
			result.add(in.readInt());
		}
		return result;
	}

	private static void writeSegmentAccessKindList(
			@NotNull DataOutput out,
			@NotNull List<P3SegmentAccessKind> values
	) throws IOException {
		out.writeInt(values.size());
		for (P3SegmentAccessKind value : values) {
			out.writeUTF(value.name());
		}
	}

	private static @NotNull List<P3SegmentAccessKind> readSegmentAccessKindList(@NotNull DataInput in) throws IOException {
		int size = in.readInt();
		List<P3SegmentAccessKind> result = new ArrayList<>(size);
		for (int i = 0; i < size; i++) {
			result.add(P3SegmentAccessKind.valueOf(in.readUTF()));
		}
		return result;
	}

}
