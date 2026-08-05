package ru.artlebedev.parser3.index;

/**
 * Вид неявного присваивания, которое выполняет runtime Parser3.
 */
public enum P3BindingKind {
	COLLECTION_ITERATOR,
	SYSTEM_FOR,
	TRY_EXCEPTION,
	CACHE_EXCEPTION,
	STRING_MATCH;

	public boolean isTemporary() {
		return this == TRY_EXCEPTION
				|| this == CACHE_EXCEPTION
				|| this == STRING_MATCH;
	}
}
