package ru.artlebedev.parser3.structure;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TokenTypes;
import ru.artlebedev.parser3.psi.Parser3PsiFile;
import ru.artlebedev.parser3.utils.Parser3ClassUtils;

import java.util.ArrayList;
import java.util.List;

final class P3StructureExtractor {

	private static final int CANCELLATION_CHECK_MASK = 255;

	private P3StructureExtractor() {
	}

	static @NotNull P3StructureNode createFileNode(
			@NotNull Parser3PsiFile file
	) {
		return new P3StructureNode(
				P3StructureNode.Kind.FILE,
				file.getName(),
				file.getName(),
				0,
				file.getTextLength(),
				List.of());
	}

	static @NotNull P3StructureNode extract(@NotNull Parser3PsiFile file) {
		CharSequence text = file.getViewProvider().getContents();
		int fileLength = text.length();
		List<MutableNode> rootChildren = new ArrayList<>();
		MutableNode currentClass = null;
		MutableNode currentMethod = null;
		int visitedNodes = 0;

		ASTNode root = file.getNode();
		for (ASTNode node = root.getFirstChildNode();
				node != null;
				node = node.getTreeNext()) {
			if ((visitedNodes++ & CANCELLATION_CHECK_MASK) == 0) {
				ProgressManager.checkCanceled();
			}

			IElementType type = node.getElementType();
			if (!isDeclaration(type)) {
				continue;
			}

			int declarationOffset = node.getStartOffset();
			if (currentMethod != null) {
				currentMethod.endOffset = declarationOffset;
				currentMethod = null;
			}

			String declaration = node.getText();
			if ("@CLASS".equals(declaration)) {
				if (currentClass != null) {
					currentClass.endOffset = declarationOffset;
				}
				String className = findClassName(node, text);
				String presentation = className.isEmpty()
						? "@CLASS"
						: "@CLASS " + className;
				currentClass = new MutableNode(
						P3StructureNode.Kind.CLASS,
						className,
						presentation,
						declarationOffset,
						fileLength);
				rootChildren.add(currentClass);
				continue;
			}

			if (isHiddenDirective(declaration)) {
				continue;
			}

			currentMethod = new MutableNode(
					P3StructureNode.Kind.METHOD,
					declaration,
					buildMethodPresentation(node, declaration, text),
					declarationOffset,
					fileLength);
			if (currentClass == null) {
				rootChildren.add(currentMethod);
			} else {
				currentClass.children.add(currentMethod);
			}
		}

		if (currentClass != null) {
			currentClass.endOffset = fileLength;
		}
		if (currentMethod != null) {
			currentMethod.endOffset = fileLength;
		}

		List<P3StructureNode> children = rootChildren.stream()
				.map(MutableNode::freeze)
				.toList();
		return new P3StructureNode(
				P3StructureNode.Kind.FILE,
				file.getName(),
				file.getName(),
				0,
				fileLength,
				children);
	}

	static @NotNull P3StructureNode findAtOffset(
			@NotNull Parser3PsiFile file,
			int offset
	) {
		P3StructureNode root = extract(file);
		int boundedOffset = Math.max(0, Math.min(offset, root.endOffset()));
		return findDeepest(root, boundedOffset, root.endOffset());
	}

	private static @NotNull P3StructureNode findDeepest(
			@NotNull P3StructureNode node,
			int offset,
			int fileLength
	) {
		for (P3StructureNode child : node.children()) {
			if (!containsOffset(child, offset, fileLength)) {
				continue;
			}
			return findDeepest(child, offset, fileLength);
		}
		return node;
	}

	private static boolean containsOffset(
			@NotNull P3StructureNode node,
			int offset,
			int fileLength
	) {
		if (offset < node.startOffset()) {
			return false;
		}
		if (offset < node.endOffset()) {
			return true;
		}
		return offset == fileLength && node.endOffset() == fileLength;
	}

	private static boolean isDeclaration(@NotNull IElementType type) {
		return type == Parser3TokenTypes.DEFINE_METHOD
				|| type == Parser3TokenTypes.SPECIAL_METHOD;
	}

	private static boolean isHiddenDirective(@NotNull String declaration) {
		return "@USE".equals(declaration)
				|| "@BASE".equals(declaration)
				|| "@OPTIONS".equals(declaration);
	}

	private static @NotNull String findClassName(
			@NotNull ASTNode classNode,
			@NotNull CharSequence text
	) {
		int nextLineStart = skipLineBreak(text, findLineEnd(text, classNode.getStartOffset()));
		int nameLineEnd = findNextNonEmptyLineEnd(text, nextLineStart);
		if (nameLineEnd < 0) {
			return "";
		}

		for (ASTNode node = classNode.getTreeNext();
				node != null && node.getStartOffset() < nameLineEnd;
				node = node.getTreeNext()) {
			if (node.getElementType() == Parser3TokenTypes.VARIABLE) {
				return node.getText().trim();
			}
			if (isDeclaration(node.getElementType())) {
				break;
			}
		}
		return "";
	}

	private static int findNextNonEmptyLineEnd(
			@NotNull CharSequence text,
			int offset
	) {
		int length = text.length();
		int cursor = offset;
		while (cursor < length) {
			int lineEnd = findLineEnd(text, cursor);
			for (int i = cursor; i < lineEnd; i++) {
				char c = text.charAt(i);
				if (c != ' ' && c != '\t') {
					return lineEnd;
				}
			}
			cursor = skipLineBreak(text, lineEnd);
		}
		return -1;
	}

	private static @NotNull String buildMethodPresentation(
			@NotNull ASTNode node,
			@NotNull String declaration,
			@NotNull CharSequence text
	) {
		int lineEnd = findLineEnd(text, node.getStartOffset());
		int cursor = node.getStartOffset() + node.getTextLength();
		while (cursor < lineEnd) {
			char c = text.charAt(cursor);
			if (c != ' ' && c != '\t') {
				break;
			}
			cursor++;
		}
		if (cursor >= lineEnd || text.charAt(cursor) != '[') {
			return declaration;
		}

		int closeOffset = indexOf(text, ']', cursor + 1, lineEnd);
		if (closeOffset < 0) {
			return declaration;
		}

		String rawParameters = text.subSequence(cursor + 1, closeOffset).toString();
		List<String> parameters = Parser3ClassUtils.parseParameterNames(rawParameters);
		return declaration + "[" + String.join("; ", parameters) + "]";
	}

	private static int findLineEnd(@NotNull CharSequence text, int offset) {
		int length = text.length();
		int cursor = Math.max(0, Math.min(offset, length));
		while (cursor < length) {
			char c = text.charAt(cursor);
			if (c == '\r' || c == '\n') {
				break;
			}
			cursor++;
		}
		return cursor;
	}

	private static int skipLineBreak(@NotNull CharSequence text, int offset) {
		int length = text.length();
		int cursor = offset;
		if (cursor < length && text.charAt(cursor) == '\r') {
			cursor++;
		}
		if (cursor < length && text.charAt(cursor) == '\n') {
			cursor++;
		}
		return cursor;
	}

	private static int indexOf(
			@NotNull CharSequence text,
			char expected,
			int startOffset,
			int endOffset
	) {
		for (int i = startOffset; i < endOffset; i++) {
			if (text.charAt(i) == expected) {
				return i;
			}
		}
		return -1;
	}

	private static final class MutableNode {
		private final @NotNull P3StructureNode.Kind kind;
		private final @NotNull String name;
		private final @NotNull String presentation;
		private final int startOffset;
		private int endOffset;
		private final @NotNull List<MutableNode> children = new ArrayList<>();

		private MutableNode(
				@NotNull P3StructureNode.Kind kind,
				@NotNull String name,
				@NotNull String presentation,
				int startOffset,
				int endOffset
		) {
			this.kind = kind;
			this.name = name;
			this.presentation = presentation;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
		}

		private @NotNull P3StructureNode freeze() {
			return new P3StructureNode(
					kind,
					name,
					presentation,
					startOffset,
					endOffset,
					children.stream().map(MutableNode::freeze).toList());
		}
	}
}
