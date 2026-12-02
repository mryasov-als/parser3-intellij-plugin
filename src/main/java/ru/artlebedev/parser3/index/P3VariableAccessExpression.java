package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.utils.Parser3ChainUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Нормализованное выражение доступа к переменной.
 * Это общий view поверх dot-chain, чтобы resolver, occurrence и navigation
 * не разбирали root/segments разными способами.
 */
public final class P3VariableAccessExpression {
	public final @NotNull String text;
	public final @NotNull String syntacticSource;
	public final @NotNull P3LookupMode mode;
	public final @NotNull List<String> segments;
	public final @NotNull List<Integer> segmentOffsets;
	public final @NotNull List<Integer> segmentEndOffsets;
	public final @NotNull List<P3SegmentAccessKind> segmentAccessKinds;
	public final @NotNull List<String> segmentSources;
	public final @NotNull String root;
	public final @NotNull String leaf;
	public final @NotNull String lookupName;
	public final @Nullable String parentChain;
	public final @Nullable String staticReceiverName;
	public final int lookupStartOffset;
	public final int lookupEndOffset;

	private P3VariableAccessExpression(
			@NotNull String text,
			@NotNull String syntacticSource,
			@NotNull P3LookupMode mode,
			@NotNull List<String> segments,
			@NotNull List<Integer> segmentOffsets,
			@NotNull List<Integer> segmentEndOffsets,
			@NotNull List<P3SegmentAccessKind> segmentAccessKinds,
			@NotNull List<String> segmentSources,
			@NotNull String root,
			@NotNull String leaf,
			@NotNull String lookupName,
			@Nullable String parentChain,
			@Nullable String staticReceiverName,
			int lookupStartOffset,
			int lookupEndOffset
	) {
		this.text = text;
		this.syntacticSource = syntacticSource;
		this.mode = mode;
		this.segments = List.copyOf(segments);
		this.segmentOffsets = List.copyOf(segmentOffsets);
		this.segmentEndOffsets = List.copyOf(segmentEndOffsets);
		this.segmentAccessKinds = List.copyOf(segmentAccessKinds);
		this.segmentSources = List.copyOf(segmentSources);
		this.root = root;
		this.leaf = leaf;
		this.lookupName = lookupName;
		this.parentChain = parentChain;
		this.staticReceiverName = staticReceiverName;
		this.lookupStartOffset = lookupStartOffset;
		this.lookupEndOffset = lookupEndOffset;
	}

	public static @NotNull P3VariableAccessExpression parse(@NotNull String chain) {
		return parse(chain, P3LookupMode.READ, 0);
	}

	public static @NotNull P3VariableAccessExpression parse(
			@NotNull String chain,
			@NotNull P3LookupMode mode,
			int baseOffset
	) {
		List<ParsedSegment> rawSegments = parseRawSegments(chain, baseOffset);
		ParsedSegments normalized = normalizeRootSegments(chain, rawSegments);
		List<String> segments = normalized.segments;
		String root = segments.isEmpty() ? chain : segments.get(0);
		String leaf = segments.isEmpty() ? chain : segments.get(segments.size() - 1);
		String lookupName = lookupName(leaf);
		int lastDot = Parser3ChainUtils.findLastTopLevelDot(chain);
		String parentChain = lastDot > 0 ? chain.substring(0, lastDot) : null;
		StaticRoot staticRoot = staticRoot(root, normalized.offsets, normalized.endOffsets);
		int lookupStartOffset = staticRoot != null
				? staticRoot.propertyStartOffset
				: normalized.offsets.get(normalized.offsets.size() - 1);
		int lookupEndOffset = staticRoot != null
				? staticRoot.propertyEndOffset
				: normalized.endOffsets.get(normalized.endOffsets.size() - 1);
		return new P3VariableAccessExpression(
				chain,
				chain,
				mode,
				segments,
				normalized.offsets,
				normalized.endOffsets,
				normalized.kinds,
				normalized.sources,
				root,
				leaf,
				lookupName,
				parentChain,
				staticRoot != null ? staticRoot.receiverName : null,
				lookupStartOffset,
				lookupEndOffset
		);
	}

	/**
	 * Возвращает true только для статического поля пользовательского или встроенного класса.
	 * Специальные области MAIN/BASE остаются обычными Parser3 root-переменными.
	 */
	public boolean hasStaticReceiver() {
		return staticReceiverName != null;
	}

	public boolean isStaticPropertyOffset(int absoluteOffset) {
		return hasStaticReceiver()
				&& absoluteOffset >= lookupStartOffset
				&& absoluteOffset < lookupEndOffset;
	}

	private static @Nullable StaticRoot staticRoot(
			@NotNull String root,
			@NotNull List<Integer> offsets,
			@NotNull List<Integer> endOffsets
	) {
		if (offsets.isEmpty() || endOffsets.isEmpty()
				|| root.startsWith("MAIN:") || root.startsWith("BASE:")) {
			return null;
		}
		int colon = root.indexOf(':');
		if (colon <= 0 || colon >= root.length() - 1
				|| root.charAt(colon + 1) == ':') {
			return null;
		}
		int rootOffset = offsets.get(0);
		return new StaticRoot(
				root.substring(0, colon),
				rootOffset + colon + 1,
				endOffsets.get(0)
		);
	}

	private static @NotNull ParsedSegments normalizeRootSegments(
			@NotNull String chain,
			@NotNull List<ParsedSegment> rawSegments
	) {
		if (!chain.startsWith("self.") || rawSegments.size() < 2) {
			return ParsedSegments.from(rawSegments);
		}
		ArrayList<ParsedSegment> result = new ArrayList<>(rawSegments.size() - 1);
		ParsedSegment self = rawSegments.get(0);
		ParsedSegment property = rawSegments.get(1);
		result.add(new ParsedSegment(
				"self." + property.segment,
				self.offset,
				property.endOffset,
				P3SegmentAccessKind.ROOT,
				self.source + "." + property.source
		));
		for (int i = 2; i < rawSegments.size(); i++) {
			result.add(rawSegments.get(i));
		}
		return ParsedSegments.from(result);
	}

	private static @NotNull String lookupName(@NotNull String segment) {
		if (segment.startsWith("self.") && segment.length() > 5) {
			return segment.substring(5);
		}
		int colon = segment.indexOf(':');
		return colon >= 0 && colon < segment.length() - 1 ? segment.substring(colon + 1) : segment;
	}

	public boolean isNested() {
		return parentChain != null;
	}

	public static @NotNull String buildChain(
			@NotNull List<String> segments,
			@NotNull List<P3SegmentAccessKind> accessKinds,
			int segmentCount
	) {
		int count = Math.min(
				Math.max(0, segmentCount),
				Math.min(segments.size(), accessKinds.size())
		);
		if (count == 0) {
			return "";
		}
		StringBuilder result = new StringBuilder(segments.get(0));
		for (int i = 1; i < count; i++) {
			result.append('.');
			if (accessKinds.get(i) == P3SegmentAccessKind.STATIC_KEY) {
				result.append('[').append(segments.get(i)).append(']');
			} else {
				result.append(segments.get(i));
			}
		}
		return result.toString();
	}

	private static @NotNull List<ParsedSegment> parseRawSegments(@NotNull String chain, int baseOffset) {
		ArrayList<ParsedSegment> result = new ArrayList<>();
		int segmentStart = 0;

		for (int i = 0; i <= chain.length(); i++) {
			boolean isBoundary = i == chain.length();
			if (!isBoundary) {
				char ch = chain.charAt(i);
				if (ch == '[' || ch == '(' || ch == '{') {
					int closePos = Parser3ChainUtils.findMatchingBracket(chain, i, chain.length(), ch);
					if (closePos < 0) {
						break;
					}
					i = closePos;
					continue;
				}
				isBoundary = ch == '.';
			}

			if (!isBoundary) {
				continue;
			}

			String source = chain.substring(segmentStart, i);
			result.add(parseSegment(source, baseOffset + segmentStart));
			segmentStart = i + 1;
		}

		if (result.isEmpty()) {
			result.add(new ParsedSegment(chain, baseOffset, baseOffset + chain.length(), P3SegmentAccessKind.ROOT, chain));
		}
		ParsedSegment root = result.get(0);
		if (root.kind != P3SegmentAccessKind.ROOT) {
			result.set(0, root.withKind(P3SegmentAccessKind.ROOT));
		}
		return result;
	}

	private static @NotNull ParsedSegment parseSegment(
			@NotNull String source,
			int sourceOffset
	) {
		if (source.isEmpty()) {
			return new ParsedSegment("", sourceOffset, sourceOffset, P3SegmentAccessKind.PROPERTY, source);
		}
		char first = source.charAt(0);
		if (first == '[') {
			String literalKey = Parser3ChainUtils.tryExtractLiteralBracketKey(source);
			if (literalKey != null) {
				int keyStart = source.indexOf(literalKey);
				return new ParsedSegment(
						literalKey,
						sourceOffset + keyStart,
						sourceOffset + keyStart + literalKey.length(),
						P3SegmentAccessKind.STATIC_KEY,
						source
				);
			}
			return new ParsedSegment(
					"*",
					sourceOffset,
					sourceOffset + source.length(),
					P3SegmentAccessKind.DYNAMIC_KEY,
					source
			);
		}
		if (first == '$' || first == '(') {
			return new ParsedSegment(
					"*",
					sourceOffset,
					sourceOffset + source.length(),
					P3SegmentAccessKind.DYNAMIC_KEY,
					source
			);
		}
		return new ParsedSegment(
				source,
				sourceOffset,
				sourceOffset + source.length(),
				P3SegmentAccessKind.PROPERTY,
				source
		);
	}

	private static final class ParsedSegment {
		final @NotNull String segment;
		final int offset;
		final int endOffset;
		final @NotNull P3SegmentAccessKind kind;
		final @NotNull String source;

		ParsedSegment(
				@NotNull String segment,
				int offset,
				int endOffset,
				@NotNull P3SegmentAccessKind kind,
				@NotNull String source
		) {
			this.segment = segment;
			this.offset = offset;
			this.endOffset = endOffset;
			this.kind = kind;
			this.source = source;
		}

		@NotNull ParsedSegment withKind(@NotNull P3SegmentAccessKind newKind) {
			return new ParsedSegment(segment, offset, endOffset, newKind, source);
		}
	}

	private record StaticRoot(
			@NotNull String receiverName,
			int propertyStartOffset,
			int propertyEndOffset
	) {
	}

	private static final class ParsedSegments {
		final @NotNull List<String> segments;
		final @NotNull List<Integer> offsets;
		final @NotNull List<Integer> endOffsets;
		final @NotNull List<P3SegmentAccessKind> kinds;
		final @NotNull List<String> sources;

		private ParsedSegments(
				@NotNull List<String> segments,
				@NotNull List<Integer> offsets,
				@NotNull List<Integer> endOffsets,
				@NotNull List<P3SegmentAccessKind> kinds,
				@NotNull List<String> sources
		) {
			this.segments = segments;
			this.offsets = offsets;
			this.endOffsets = endOffsets;
			this.kinds = kinds;
			this.sources = sources;
		}

		static @NotNull ParsedSegments from(@NotNull List<ParsedSegment> rawSegments) {
			ArrayList<String> segments = new ArrayList<>(rawSegments.size());
			ArrayList<Integer> offsets = new ArrayList<>(rawSegments.size());
			ArrayList<Integer> endOffsets = new ArrayList<>(rawSegments.size());
			ArrayList<P3SegmentAccessKind> kinds = new ArrayList<>(rawSegments.size());
			ArrayList<String> sources = new ArrayList<>(rawSegments.size());
			for (ParsedSegment segment : rawSegments) {
				segments.add(segment.segment);
				offsets.add(segment.offset);
				endOffsets.add(segment.endOffset);
				kinds.add(segment.kind);
				sources.add(segment.source);
			}
			return new ParsedSegments(segments, offsets, endOffsets, kinds, sources);
		}
	}
}
