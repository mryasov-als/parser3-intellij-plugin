package ru.artlebedev.parser3.index;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Диагностическая запись resolver-а: конфликт, отброшенный кандидат или причина недостоверной формы.
 */
public final class P3ResolverDiagnostic {
	public enum Kind {
		CANDIDATE,
		CONFLICT,
		UNKNOWN_SOURCE
	}

	public final @NotNull Kind kind;
	public final @NotNull String message;
	public final @Nullable P3ResolvedElement element;
	public final @Nullable P3ResolvedSegment segment;

	public P3ResolverDiagnostic(
			@NotNull Kind kind,
			@NotNull String message,
			@Nullable P3ResolvedElement element,
			@Nullable P3ResolvedSegment segment
	) {
		this.kind = kind;
		this.message = message;
		this.element = element;
		this.segment = segment;
	}
}
