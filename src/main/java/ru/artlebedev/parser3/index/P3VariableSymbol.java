package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Семантическая identity корневой переменной Parser3.
 * Обычный source хранится как provenance и не участвует в сравнении переприсваиваний.
 * Offset scoped-binding разделяет iterator-параметры и временные системные переменные.
 */
public final class P3VariableSymbol {
	public enum Kind {
		METHOD_LOCAL,
		CLASS_PROPERTY,
		MAIN_GLOBAL
	}

	private final @NotNull Kind kind;
	private final @NotNull String cleanName;
	private final @Nullable VirtualFile ownerFile;
	private final @Nullable String ownerClass;
	private final @Nullable String ownerMethod;
	private final int ownerMethodOffset;
	private final int bindingOffset;
	private final @Nullable VirtualFile sourceFile;

	private P3VariableSymbol(
			@NotNull Kind kind,
			@NotNull String cleanName,
			@Nullable VirtualFile ownerFile,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int ownerMethodOffset,
			int bindingOffset,
			@Nullable VirtualFile sourceFile
	) {
		this.kind = kind;
		this.cleanName = cleanName;
		this.ownerFile = ownerFile;
		this.ownerClass = ownerClass;
		this.ownerMethod = ownerMethod;
		this.ownerMethodOffset = ownerMethodOffset;
		this.bindingOffset = bindingOffset;
		this.sourceFile = sourceFile;
	}

	public static @NotNull P3VariableSymbol methodLocal(
			@NotNull String cleanName,
			@NotNull VirtualFile ownerFile,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int ownerMethodOffset,
			@Nullable VirtualFile sourceFile
	) {
		return new P3VariableSymbol(
				Kind.METHOD_LOCAL,
				cleanName,
				ownerFile,
				ownerClass,
				ownerMethod,
				ownerMethodOffset,
				-1,
				sourceFile
		);
	}

	public static @NotNull P3VariableSymbol iteratorBinding(
			@NotNull String cleanName,
			@NotNull VirtualFile ownerFile,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int ownerMethodOffset,
			int bindingOffset,
			@Nullable VirtualFile sourceFile
	) {
		return scopedBinding(
				cleanName,
				ownerFile,
				ownerClass,
				ownerMethod,
				ownerMethodOffset,
				bindingOffset,
				sourceFile
		);
	}

	public static @NotNull P3VariableSymbol scopedBinding(
			@NotNull String cleanName,
			@NotNull VirtualFile ownerFile,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int ownerMethodOffset,
			int bindingOffset,
			@Nullable VirtualFile sourceFile
	) {
		return new P3VariableSymbol(
				Kind.METHOD_LOCAL,
				cleanName,
				ownerFile,
				ownerClass,
				ownerMethod,
				ownerMethodOffset,
				bindingOffset,
				sourceFile
		);
	}

	public static @NotNull P3VariableSymbol implicitBinding(
			@NotNull String cleanName,
			boolean local,
			@NotNull VirtualFile ownerFile,
			@Nullable String ownerClass,
			@Nullable String ownerMethod,
			int ownerMethodOffset,
			int bindingOffset,
			@Nullable VirtualFile sourceFile
	) {
		Kind kind = local
				? Kind.METHOD_LOCAL
				: ownerClass == null ? Kind.MAIN_GLOBAL : Kind.CLASS_PROPERTY;
		return new P3VariableSymbol(
				kind,
				cleanName,
				ownerFile,
				ownerClass,
				ownerMethod,
				ownerMethodOffset,
				bindingOffset,
				sourceFile
		);
	}

	public static @NotNull P3VariableSymbol classProperty(
			@NotNull String cleanName,
			@NotNull String ownerClass,
			@Nullable VirtualFile sourceFile
	) {
		return new P3VariableSymbol(
				Kind.CLASS_PROPERTY,
				cleanName,
				null,
				ownerClass,
				null,
				-1,
				-1,
				sourceFile
		);
	}

	public static @NotNull P3VariableSymbol mainGlobal(
			@NotNull String cleanName,
			@Nullable VirtualFile sourceFile
	) {
		return new P3VariableSymbol(
				Kind.MAIN_GLOBAL,
				cleanName,
				null,
				null,
				null,
				-1,
				-1,
				sourceFile
		);
	}

	public @NotNull Kind getKind() {
		return kind;
	}

	public @NotNull String getCleanName() {
		return cleanName;
	}

	public @Nullable VirtualFile getOwnerFile() {
		return ownerFile;
	}

	public @Nullable String getOwnerClass() {
		return ownerClass;
	}

	public @Nullable String getOwnerMethod() {
		return ownerMethod;
	}

	public int getOwnerMethodOffset() {
		return ownerMethodOffset;
	}

	public int getBindingOffset() {
		return bindingOffset;
	}

	public boolean isScopedBinding() {
		return bindingOffset >= 0;
	}

	public @Nullable VirtualFile getSourceFile() {
		return sourceFile;
	}

	@Override
	public boolean equals(Object object) {
		if (this == object) return true;
		if (!(object instanceof P3VariableSymbol symbol)) return false;
		return ownerMethodOffset == symbol.ownerMethodOffset
				&& bindingOffset == symbol.bindingOffset
				&& kind == symbol.kind
				&& cleanName.equals(symbol.cleanName)
				&& Objects.equals(ownerFile, symbol.ownerFile)
				&& Objects.equals(ownerClass, symbol.ownerClass)
				&& Objects.equals(ownerMethod, symbol.ownerMethod);
	}

	@Override
	public int hashCode() {
		return Objects.hash(
				kind,
				cleanName,
				ownerFile,
				ownerClass,
				ownerMethod,
				ownerMethodOffset,
				bindingOffset
		);
	}

	@Override
	public @NotNull String toString() {
		return "P3VariableSymbol{"
				+ "kind=" + kind
				+ ", cleanName='" + cleanName + '\''
				+ ", ownerFile=" + (ownerFile != null ? ownerFile.getPath() : null)
				+ ", ownerClass='" + ownerClass + '\''
				+ ", ownerMethod='" + ownerMethod + '\''
				+ ", ownerMethodOffset=" + ownerMethodOffset
				+ ", bindingOffset=" + bindingOffset
				+ '}';
	}
}
