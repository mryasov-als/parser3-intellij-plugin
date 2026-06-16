package ru.artlebedev.parser3.index;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.*;

/**
 * Информация об одном ключе хеша.
 * Хранит тип значения, колонки (для table) и вложенные ключи (для hash of hash).
 *
 * Используется в VariableRecord.hashKeys для поддержки автокомплита по ключам хеша:
 * $data[$.key[$.subkey[^table::create{name	value}]]]
 * $data.key.subkey. → колонки таблицы "name", "value"
 */
public final class P3HashEntry {

	/** Тип значения по ключу (hash, table, UNKNOWN_TYPE, и т.д.) */
	public final @NotNull String className;

	/** Колонки таблицы — если className = "table" */
	public final @Nullable List<String> columns;

	/** Источник фиксированных колонок — если он известен, например file:list. */
	public final @Nullable String columnShape;

	/** Документированное описание ключа, если ключ пришёл из встроенного shape. */
	public final @Nullable String description;

	/** Вложенные ключи — если className = "hash" */
	public final @Nullable Map<String, P3HashEntry> nestedKeys;

	/** Позиция ключа в тексте файла (-1 если неизвестна) */
	public final int offset;

	/** Файл, которому принадлежит offset. Заполняется во время чтения индекса. */
	public final @Nullable VirtualFile file;

	/** Имя метода для ленивого резолва значения ключа, если className = METHOD_CALL_MARKER. */
	public final @Nullable String methodName;

	/** Класс статического метода для ленивого резолва значения ключа. */
	public final @Nullable String targetClassName;

	/** Получатель object-method вызова для ленивого резолва значения ключа. */
	public final @Nullable String receiverVarKey;

	/** Ключ переменной-источника для ленивого резолва значения ключа. */
	public final @Nullable String sourceVarKey;

	/** Ключ получен из read-chain без явного присваивания, поэтому не должен перетирать реальное определение. */
	public final boolean syntheticReadChain;

	public P3HashEntry(@NotNull String className) {
		this(className, null, null, -1);
	}

	public P3HashEntry(@NotNull String className, @Nullable List<String> columns) {
		this(className, columns, null, -1);
	}

	public P3HashEntry(@NotNull String className, @Nullable List<String> columns,
						 @Nullable Map<String, P3HashEntry> nestedKeys) {
		this(className, columns, nestedKeys, -1);
	}

	public P3HashEntry(@NotNull String className, @Nullable List<String> columns,
						 @Nullable Map<String, P3HashEntry> nestedKeys, int offset) {
		this(className, columns, nestedKeys, offset, (VirtualFile) null);
	}

	public P3HashEntry(@NotNull String className, @Nullable List<String> columns,
						 @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
						 @Nullable String description) {
		this(className, columns, null, description, nestedKeys, offset, null, null, null, null, null, false);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file) {
		this(className, columns, nestedKeys, offset, file, null, null, null, null);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable String methodName, @Nullable String targetClassName,
				  @Nullable String receiverVarKey) {
		this(className, columns, nestedKeys, offset, null, null, methodName, targetClassName, receiverVarKey);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable String sourceVarKey, @Nullable String methodName,
				  @Nullable String targetClassName, @Nullable String receiverVarKey) {
		this(className, columns, nestedKeys, offset, null, sourceVarKey, methodName, targetClassName, receiverVarKey);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file, @Nullable String methodName,
				  @Nullable String targetClassName, @Nullable String receiverVarKey) {
		this(className, columns, nestedKeys, offset, file, null, methodName, targetClassName, receiverVarKey);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file, @Nullable String sourceVarKey,
				  @Nullable String methodName, @Nullable String targetClassName,
				  @Nullable String receiverVarKey) {
		this(className, columns, null, nestedKeys, offset, file, sourceVarKey, methodName, targetClassName, receiverVarKey, false);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file, @Nullable String sourceVarKey,
				  @Nullable String methodName, @Nullable String targetClassName,
				  @Nullable String receiverVarKey, boolean syntheticReadChain) {
		this(className, columns, null, nestedKeys, offset, file, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable String columnShape,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable String sourceVarKey, @Nullable String methodName,
				  @Nullable String targetClassName, @Nullable String receiverVarKey) {
		this(className, columns, columnShape, null, nestedKeys, offset, null, sourceVarKey, methodName, targetClassName, receiverVarKey, false);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable String columnShape,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file, @Nullable String sourceVarKey,
				  @Nullable String methodName, @Nullable String targetClassName,
				  @Nullable String receiverVarKey, boolean syntheticReadChain) {
		this(className, columns, columnShape, null, nestedKeys, offset, file, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	P3HashEntry(@NotNull String className, @Nullable List<String> columns,
				  @Nullable String columnShape, @Nullable String description,
				  @Nullable Map<String, P3HashEntry> nestedKeys, int offset,
				  @Nullable VirtualFile file, @Nullable String sourceVarKey,
				  @Nullable String methodName, @Nullable String targetClassName,
				  @Nullable String receiverVarKey, boolean syntheticReadChain) {
		this.className = className;
		this.columns = (columns != null && columns.isEmpty()) ? null : columns;
		this.columnShape = normalizeEmptyToNull(columnShape);
		this.description = normalizeEmptyToNull(description);
		this.nestedKeys = (nestedKeys != null && nestedKeys.isEmpty()) ? null : nestedKeys;
		this.offset = offset;
		this.file = file;
		this.sourceVarKey = normalizeEmptyToNull(sourceVarKey);
		this.methodName = normalizeEmptyToNull(methodName);
		this.targetClassName = normalizeEmptyToNull(targetClassName);
		this.receiverVarKey = normalizeEmptyToNull(receiverVarKey);
		this.syntheticReadChain = syntheticReadChain;
	}

	private static @Nullable String normalizeEmptyToNull(@Nullable String value) {
		return value == null || value.isEmpty() ? null : value;
	}

	static @NotNull P3HashEntry syntheticReadChain(
			@NotNull String className,
			@Nullable List<String> columns,
			@Nullable Map<String, P3HashEntry> nestedKeys,
			int offset
	) {
		return new P3HashEntry(className, columns, null, nestedKeys, offset,
				null, null, null, null, null, true);
	}

	/**
	 * Проверяет, есть ли вложенные ключи
	 */
	public boolean hasNestedKeys() {
		return nestedKeys != null && !nestedKeys.isEmpty();
	}

	// === Сериализация ===

	/**
	 * Записывает P3HashEntry в поток (рекурсивно для вложенных)
	 */
	public static void write(@NotNull DataOutput out, @NotNull P3HashEntry entry) throws IOException {
		out.writeUTF(entry.className);
		out.writeInt(entry.offset);
		out.writeUTF(entry.methodName != null ? entry.methodName : "");
		out.writeUTF(entry.targetClassName != null ? entry.targetClassName : "");
		out.writeUTF(entry.receiverVarKey != null ? entry.receiverVarKey : "");
		out.writeUTF(entry.sourceVarKey != null ? entry.sourceVarKey : "");
		out.writeUTF(entry.columnShape != null ? entry.columnShape : "");
		out.writeUTF(entry.description != null ? entry.description : "");
		out.writeBoolean(entry.syntheticReadChain);

		// Колонки таблицы
		if (entry.columns != null && !entry.columns.isEmpty()) {
			out.writeInt(entry.columns.size());
			for (String col : entry.columns) {
				out.writeUTF(col);
			}
		} else {
			out.writeInt(0);
		}

		// Вложенные ключи (рекурсивно)
		if (entry.nestedKeys != null && !entry.nestedKeys.isEmpty()) {
			out.writeInt(entry.nestedKeys.size());
			for (Map.Entry<String, P3HashEntry> e : entry.nestedKeys.entrySet()) {
				out.writeUTF(e.getKey());
				write(out, e.getValue());
			}
		} else {
			out.writeInt(0);
		}
	}

	/**
	 * Читает P3HashEntry из потока (рекурсивно для вложенных)
	 */
	public static @NotNull P3HashEntry read(@NotNull DataInput in) throws IOException {
		String className = in.readUTF();
		int offset = in.readInt();
		String methodName = in.readUTF();
		String targetClassName = in.readUTF();
		String receiverVarKey = in.readUTF();
		String sourceVarKey = in.readUTF();
		String columnShape = in.readUTF();
		String description = in.readUTF();
		boolean syntheticReadChain = in.readBoolean();

		// Колонки
		int colCount = in.readInt();
		List<String> columns = null;
		if (colCount > 0) {
			columns = new ArrayList<>(colCount);
			for (int i = 0; i < colCount; i++) {
				columns.add(in.readUTF());
			}
		}

		// Вложенные ключи
		int nestedCount = in.readInt();
		Map<String, P3HashEntry> nestedKeys = null;
		if (nestedCount > 0) {
			nestedKeys = new LinkedHashMap<>(nestedCount);
			for (int i = 0; i < nestedCount; i++) {
				String key = in.readUTF();
				P3HashEntry nested = read(in);
				nestedKeys.put(key, nested);
			}
		}

		return new P3HashEntry(
				className,
				columns,
				columnShape.isEmpty() ? null : columnShape,
				description.isEmpty() ? null : description,
				nestedKeys,
				offset,
				null,
				sourceVarKey.isEmpty() ? null : sourceVarKey,
				methodName.isEmpty() ? null : methodName,
				targetClassName.isEmpty() ? null : targetClassName,
				receiverVarKey.isEmpty() ? null : receiverVarKey,
				syntheticReadChain
		);
	}

	/**
	 * Записывает Map<String, P3HashEntry> в поток
	 */
	public static void writeMap(@NotNull DataOutput out, @Nullable Map<String, P3HashEntry> map) throws IOException {
		if (map != null && !map.isEmpty()) {
			out.writeInt(map.size());
			for (Map.Entry<String, P3HashEntry> e : map.entrySet()) {
				out.writeUTF(e.getKey());
				write(out, e.getValue());
			}
		} else {
			out.writeInt(0);
		}
	}

	/**
	 * Читает Map<String, P3HashEntry> из потока
	 */
	public static @Nullable Map<String, P3HashEntry> readMap(@NotNull DataInput in) throws IOException {
		int count = in.readInt();
		if (count == 0) return null;
		Map<String, P3HashEntry> map = new LinkedHashMap<>(count);
		for (int i = 0; i < count; i++) {
			String key = in.readUTF();
			P3HashEntry entry = read(in);
			map.put(key, entry);
		}
		return map;
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;
		P3HashEntry that = (P3HashEntry) o;
		return offset == that.offset &&
				className.equals(that.className) &&
				Objects.equals(columns, that.columns) &&
				Objects.equals(columnShape, that.columnShape) &&
				Objects.equals(description, that.description) &&
				Objects.equals(nestedKeys, that.nestedKeys) &&
				Objects.equals(sourceVarKey, that.sourceVarKey) &&
				Objects.equals(methodName, that.methodName) &&
				Objects.equals(targetClassName, that.targetClassName) &&
				Objects.equals(receiverVarKey, that.receiverVarKey) &&
				syntheticReadChain == that.syntheticReadChain;
	}

	@Override
	public int hashCode() {
		return Objects.hash(className, columns, columnShape, description, nestedKeys, offset, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	/**
	 * Возвращает копию с указанным offset (для элементов массива).
	 */
	public P3HashEntry withOffset(int newOffset) {
		return new P3HashEntry(className, columns, columnShape, description, nestedKeys, newOffset, file, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	/**
	 * Возвращает копию с обогащёнными nestedKeys (для алиасов).
	 */
	public P3HashEntry withNestedKeys(@NotNull java.util.Map<String, P3HashEntry> newNestedKeys) {
		return new P3HashEntry(className, columns, columnShape, description, newNestedKeys, offset, file, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	/**
	 * Возвращает копию, где offset привязан к конкретному файлу.
	 */
	public P3HashEntry withFile(@NotNull VirtualFile newFile) {
		Map<String, P3HashEntry> nestedWithFile = null;
		if (nestedKeys != null && !nestedKeys.isEmpty()) {
			nestedWithFile = new LinkedHashMap<>(nestedKeys.size());
			for (Map.Entry<String, P3HashEntry> entry : nestedKeys.entrySet()) {
				nestedWithFile.put(entry.getKey(), entry.getValue().withFile(newFile));
			}
		}
		return new P3HashEntry(className, columns, columnShape, description, nestedWithFile, offset, newFile, sourceVarKey, methodName, targetClassName, receiverVarKey, syntheticReadChain);
	}

	@Override
	public String toString() {
		StringBuilder sb = new StringBuilder("P3HashEntry{type=").append(className);
		if (offset >= 0) sb.append(", offset=").append(offset);
		if (file != null) sb.append(", file=").append(file.getName());
		if (columns != null) sb.append(", cols=").append(columns);
		if (columnShape != null) sb.append(", columnShape=").append(columnShape);
		if (description != null) sb.append(", description=").append(description);
		if (nestedKeys != null) sb.append(", keys=").append(nestedKeys.keySet());
		if (sourceVarKey != null) sb.append(", source=").append(sourceVarKey);
		if (methodName != null) sb.append(", method=").append(methodName);
		if (targetClassName != null) sb.append(", target=").append(targetClassName);
		if (receiverVarKey != null) sb.append(", receiver=").append(receiverVarKey);
		if (syntheticReadChain) sb.append(", syntheticReadChain");
		return sb.append('}').toString();
	}
}
