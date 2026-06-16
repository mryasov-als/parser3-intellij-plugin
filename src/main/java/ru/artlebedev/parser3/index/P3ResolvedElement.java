package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Единый элемент resolver-а для completion/navigation/type inference.
 */
public final class P3ResolvedElement {
	public enum Kind {
		VARIABLE,
		HASH_KEY,
		TABLE_COLUMN,
		CLASS_PROPERTY,
		GETTER,
		METHOD,
		BUILTIN_PROPERTY,
		BUILTIN_METHOD,
		UNKNOWN
	}

	public final @NotNull String lookupName;
	public final @NotNull Kind kind;
	public final int priority;
	public final @NotNull P3ResolvedShape shape;
	public final @NotNull P3ValueId valueId;
	public final @NotNull P3Provenance provenance;
	public final boolean hasNavigationTarget;
	public final @Nullable VirtualFile navigationFile;
	public final int navigationOffset;
	public final @Nullable P3HashEntry hashEntry;
	public final @Nullable String builtinOwnerClass;

	public P3ResolvedElement(
			@NotNull String lookupName,
			@NotNull Kind kind,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3HashEntry hashEntry
	) {
		this(lookupName, kind, shape, valueId, provenance, hashEntry, null);
	}

	private P3ResolvedElement(
			@NotNull String lookupName,
			@NotNull Kind kind,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId valueId,
			@NotNull P3Provenance provenance,
			@Nullable P3HashEntry hashEntry,
			@Nullable String builtinOwnerClass
	) {
		this.lookupName = lookupName;
		this.kind = kind;
		this.priority = priorityOf(kind);
		this.shape = shape;
		this.valueId = valueId;
		this.provenance = provenance;
		this.hashEntry = hashEntry;
		this.builtinOwnerClass = builtinOwnerClass;
		boolean useHashEntryTarget = hashEntry != null
				&& hashEntry.file != null
				&& hashEntry.offset >= 0;
		boolean useProvenanceTarget = provenance.hasNavigationTarget();
		this.navigationFile = useHashEntryTarget ? hashEntry.file : useProvenanceTarget ? provenance.file : null;
		this.navigationOffset = useHashEntryTarget ? hashEntry.offset : useProvenanceTarget ? provenance.offset : -1;
		this.hasNavigationTarget = useHashEntryTarget || useProvenanceTarget;
	}

	static int priorityOf(@NotNull Kind kind) {
		if (kind == Kind.GETTER
				|| kind == Kind.METHOD
				|| kind == Kind.BUILTIN_PROPERTY
				|| kind == Kind.BUILTIN_METHOD) {
			return 400;
		}
		if (kind == Kind.TABLE_COLUMN) {
			return 300;
		}
		if (kind == Kind.CLASS_PROPERTY) {
			return 250;
		}
		if (kind == Kind.HASH_KEY) {
			return 200;
		}
		if (kind == Kind.VARIABLE) {
			return 100;
		}
		return 0;
	}

	public static @NotNull P3ResolvedElement hashKey(
			@NotNull String parentChain,
			@NotNull P3ValueId parentValueId,
			@NotNull String lookupName,
			@NotNull P3HashEntry entry,
			@Nullable com.intellij.openapi.vfs.VirtualFile fallbackFile
	) {
		String sourceExpression = parentChain + "." + lookupName;
		P3Provenance provenance = P3Provenance.fromHashEntry(entry, fallbackFile, sourceExpression);
		return new P3ResolvedElement(
				lookupName,
				Kind.HASH_KEY,
				P3ResolvedShape.fromHashEntry(entry),
				parentValueId.child(lookupName, provenance),
				provenance,
				entry
		);
	}

	public static @NotNull P3ResolvedElement tableColumn(
			@NotNull String parentChain,
			@NotNull P3ValueId parentValueId,
			@NotNull String lookupName,
			@Nullable String columnShape,
			@NotNull P3Provenance receiverProvenance,
			@Nullable com.intellij.openapi.vfs.VirtualFile sourceFile,
			int sourceOffset
	) {
		String sourceExpression = parentChain + "." + lookupName;
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.TABLE_COLUMN,
				sourceFile,
				sourceOffset,
				sourceExpression,
				receiverProvenance.synthetic
		);
		return new P3ResolvedElement(
				lookupName,
				Kind.TABLE_COLUMN,
				new P3ResolvedShape(P3VariableFileIndex.UNKNOWN_TYPE, null, columnShape, null),
				parentValueId.child(lookupName, provenance),
				provenance,
				null
		);
	}

	public static @NotNull P3ResolvedElement sourceBacked(
			@NotNull String lookupName,
			@NotNull Kind kind,
			@NotNull String className,
			@Nullable java.util.List<String> columns,
			@Nullable String columnShape,
			@Nullable java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull P3ValueId parentValueId,
			@NotNull P3Provenance.Kind provenanceKind,
			@Nullable com.intellij.openapi.vfs.VirtualFile file,
			int offset,
			@NotNull String sourceExpression
	) {
		return sourceBacked(
				lookupName,
				kind,
				new P3ResolvedShape(className, columns, columnShape, hashKeys),
				parentValueId,
				provenanceKind,
				file,
				offset,
				sourceExpression
		);
	}

	public static @NotNull P3ResolvedElement sourceBacked(
			@NotNull String lookupName,
			@NotNull Kind kind,
			@NotNull P3ResolvedShape shape,
			@NotNull P3ValueId parentValueId,
			@NotNull P3Provenance.Kind provenanceKind,
			@Nullable com.intellij.openapi.vfs.VirtualFile file,
			int offset,
			@NotNull String sourceExpression
	) {
		P3Provenance provenance = new P3Provenance(
				provenanceKind,
				file,
				offset,
				sourceExpression,
				false
		);
		return new P3ResolvedElement(
				lookupName,
				kind,
				shape,
				parentValueId.child(lookupName, provenance),
				provenance,
				null
		);
	}

	public static @NotNull P3ResolvedElement builtin(
			@NotNull String lookupName,
			@NotNull Kind kind,
			@NotNull String className,
			@NotNull String sourceExpression
	) {
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.BUILTIN,
				null,
				-1,
				sourceExpression,
				false
		);
		return new P3ResolvedElement(
				lookupName,
				kind,
				new P3ResolvedShape(className, null, null, null),
				P3ValueId.of("builtin:" + sourceExpression),
				provenance,
				null
		);
	}

	public static @NotNull P3ResolvedElement builtinProperty(
			@NotNull String lookupName,
			@NotNull String ownerClassName,
			@NotNull String resultClassName,
			@NotNull String sourceExpression
	) {
		P3Provenance provenance = new P3Provenance(
				P3Provenance.Kind.BUILTIN,
				null,
				-1,
				sourceExpression,
				false
		);
		return new P3ResolvedElement(
				lookupName,
				Kind.BUILTIN_PROPERTY,
				new P3ResolvedShape(resultClassName, null, null, null),
				P3ValueId.of("builtin:" + sourceExpression),
				provenance,
				null,
				ownerClassName
		);
	}
}
