package ru.artlebedev.parser3.index;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Позиционный контекст resolver-а.
 * Все IDE-сценарии должны создавать такой контекст вместо набора разрозненных параметров.
 */
public final class P3ResolverContext {
	public enum Mode {
		COMPLETION,
		NAVIGATION,
		TYPE_INFERENCE,
		DOCUMENTATION
	}

	public enum LookupMode {
		READ,
		WRITE,
		CALL
	}

	public final @NotNull Project project;
	public final @NotNull VirtualFile currentFile;
	public final int offset;
	public final @NotNull List<VirtualFile> visibleFiles;
	public final @NotNull Mode mode;
	public final @NotNull LookupMode lookupMode;
	public final boolean completionItemsRequired;
	public final boolean rootCompletionShapeFastPath;
	public final boolean finalReadSegmentShapeRequired;
	public final boolean classOnly;
	public final @NotNull String completionPrefix;
	final @NotNull Map<String, P3ResolveResult> resolveCache;
	final @NotNull Set<String> unresolvedCache;
	final @NotNull Map<String, P3VariableIndex.VisibleVariable> knownRootVariables;
	private final @NotNull KnownRootHashCache knownRootHashCache;
	final @NotNull Set<String> visitedValues;
	final @NotNull Set<String> resolvingVarKeys;

	public P3ResolverContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Mode mode,
			@NotNull LookupMode lookupMode
	) {
		this(project, currentFile, offset, visibleFiles, mode, lookupMode, mode == Mode.COMPLETION);
	}

	public P3ResolverContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Mode mode,
			@NotNull LookupMode lookupMode,
			boolean completionItemsRequired
	) {
		this(
				project,
				currentFile,
				offset,
				visibleFiles,
				mode,
				lookupMode,
				completionItemsRequired,
				false,
				false,
				"",
				new ConcurrentHashMap<>(),
				ConcurrentHashMap.newKeySet(),
				new ConcurrentHashMap<>(),
				new KnownRootHashCache(),
				ConcurrentHashMap.newKeySet(),
				ConcurrentHashMap.newKeySet(),
				false
		);
	}

	private P3ResolverContext(
			@NotNull Project project,
			@NotNull VirtualFile currentFile,
			int offset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Mode mode,
			@NotNull LookupMode lookupMode,
			boolean completionItemsRequired,
			boolean rootCompletionShapeFastPath,
			boolean finalReadSegmentShapeRequired,
			@NotNull String completionPrefix,
			@NotNull Map<String, P3ResolveResult> resolveCache,
			@NotNull Set<String> unresolvedCache,
			@NotNull Map<String, P3VariableIndex.VisibleVariable> knownRootVariables,
			@NotNull KnownRootHashCache knownRootHashCache,
			@NotNull Set<String> visitedValues,
			@NotNull Set<String> resolvingVarKeys,
			boolean classOnly
	) {
		this.project = project;
		this.currentFile = currentFile;
		this.offset = offset;
		this.visibleFiles = visibleFiles;
		this.mode = mode;
		this.lookupMode = lookupMode;
		this.completionItemsRequired = completionItemsRequired;
		this.rootCompletionShapeFastPath = rootCompletionShapeFastPath;
		this.finalReadSegmentShapeRequired = finalReadSegmentShapeRequired;
		this.classOnly = classOnly;
		this.completionPrefix = completionPrefix;
		this.resolveCache = resolveCache;
		this.unresolvedCache = unresolvedCache;
		this.knownRootVariables = knownRootVariables;
		this.knownRootHashCache = knownRootHashCache;
		this.visitedValues = visitedValues;
		this.resolvingVarKeys = resolvingVarKeys;
	}

	public @NotNull P3ResolverContext withCompletionItemsRequired(boolean required) {
		if (completionItemsRequired == required) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, required, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withLookupMode(@NotNull LookupMode mode) {
		if (lookupMode == mode) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, this.mode, mode, completionItemsRequired, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withOffset(int offset) {
		if (this.offset == offset) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withRootCompletionShapeFastPath(boolean enabled) {
		if (rootCompletionShapeFastPath == enabled) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, enabled, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withFinalReadSegmentShapeRequired(boolean required) {
		if (finalReadSegmentShapeRequired == required) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, rootCompletionShapeFastPath, required, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withCompletionPrefix(@NotNull String prefix) {
		if (completionPrefix.equals(prefix)) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, prefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	public @NotNull P3ResolverContext withClassOnly(boolean required) {
		if (classOnly == required) return this;
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, required);
	}

	@NotNull P3ResolverContext withResolutionState(
			@NotNull Set<String> visitedValues,
			@NotNull Set<String> resolvingVarKeys
	) {
		if (this.visitedValues == visitedValues && this.resolvingVarKeys == resolvingVarKeys) {
			return this;
		}
		return new P3ResolverContext(project, currentFile, offset, visibleFiles, mode, lookupMode, completionItemsRequired, rootCompletionShapeFastPath, finalReadSegmentShapeRequired, completionPrefix, resolveCache, unresolvedCache, knownRootVariables, knownRootHashCache, visitedValues, resolvingVarKeys, classOnly);
	}

	void rememberKnownRootVariable(@NotNull P3VariableIndex.VisibleVariable variable) {
		putKnownRootVariable(variable.varKey, variable);
		putKnownRootVariable(variable.cleanName, variable);
		if (variable.ownerClass == null) {
			putKnownRootVariable("MAIN:" + variable.cleanName, variable);
		} else {
			putKnownRootVariable("self." + variable.cleanName, variable);
		}
	}

	public void rememberExactKnownRootVariables(
			@NotNull Iterable<P3VariableIndex.VisibleVariable> variables
	) {
		for (P3VariableIndex.VisibleVariable variable : variables) {
			putKnownRootVariable(variable.varKey, variable);
		}
	}

	public void rememberExactKnownRootVariables(
			@NotNull Iterable<P3VariableIndex.VisibleVariable> variables,
			@NotNull Object identityToken
	) {
		rememberExactKnownRootVariables(variables);
		knownRootHashCache.identityToken = identityToken;
		knownRootHashCache.identityRevision = 0L;
	}

	private void putKnownRootVariable(
			@NotNull String key,
			@NotNull P3VariableIndex.VisibleVariable variable
	) {
		P3VariableIndex.VisibleVariable previous = knownRootVariables.put(key, variable);
		if (previous != variable) {
			knownRootHashCache.valid = false;
			if (knownRootHashCache.identityToken != null) {
				knownRootHashCache.identityRevision++;
			}
		}
	}

	Object knownRootVariablesIdentityToken() {
		return knownRootHashCache.identityToken;
	}

	long knownRootVariablesIdentityRevision() {
		return knownRootHashCache.identityRevision;
	}

	long knownRootVariablesHash() {
		if (knownRootHashCache.valid) {
			return knownRootHashCache.hash;
		}
		synchronized (knownRootHashCache) {
			if (knownRootHashCache.valid) {
				return knownRootHashCache.hash;
			}
			long hash = computeKnownRootVariablesHash();
			knownRootHashCache.hash = hash;
			knownRootHashCache.valid = true;
			return hash;
		}
	}

	private long computeKnownRootVariablesHash() {
		if (knownRootVariables.isEmpty()) return 0L;
		long hash = 1469598103934665603L;
		java.util.ArrayList<String> keys = new java.util.ArrayList<>(knownRootVariables.keySet());
		java.util.Collections.sort(keys);
		for (String key : keys) {
			P3VariableIndex.VisibleVariable variable = knownRootVariables.get(key);
			hash = appendHash(hash, key);
			if (variable == null) continue;
			hash = appendHash(hash, variable.varKey);
			hash = appendHash(hash, variable.cleanName);
			hash = appendHash(hash, variable.className);
			hash = appendHash(hash, variable.ownerClass);
			hash = appendHash(hash, variable.file.getPath());
			hash = appendHash(hash, variable.offset);
			hash = appendHash(hash, variable.sourceVarKey);
			hash = appendHash(hash, variable.methodName);
			hash = appendHash(hash, variable.targetClassName);
			hash = appendHash(hash, variable.receiverVarKey);
			hash = appendHash(hash, variable.isAdditive ? 1 : 0);
			hash = appendHash(hash, variable.syntheticReadChainOnly ? 1 : 0);
			hash = appendHash(hash, hashKeysHash(variable.hashKeys));
			hash = appendHash(hash, stringListHash(variable.hashSourceVars));
			hash = appendHash(hash, stringListHash(variable.columns));
		}
		return hash;
	}

	private static final class KnownRootHashCache {
		volatile boolean valid;
		volatile long hash;
		volatile Object identityToken;
		volatile long identityRevision;
	}

	private static long hashKeysHash(java.util.Map<String, P3HashEntry> hashKeys) {
		if (hashKeys == null || hashKeys.isEmpty()) {
			return 0L;
		}
		long hash = 1469598103934665603L;
		java.util.ArrayList<String> keys = new java.util.ArrayList<>(hashKeys.keySet());
		java.util.Collections.sort(keys);
		for (String key : keys) {
			P3HashEntry entry = hashKeys.get(key);
			hash = appendHash(hash, key);
			if (entry == null) continue;
			hash = appendHash(hash, entry.className);
			hash = appendHash(hash, entry.offset);
			hash = appendHash(hash, entry.sourceVarKey);
			hash = appendHash(hash, entry.methodName);
			hash = appendHash(hash, entry.targetClassName);
			hash = appendHash(hash, entry.receiverVarKey);
			hash = appendHash(hash, entry.syntheticReadChain ? 1 : 0);
			hash = appendHash(hash, stringListHash(entry.columns));
			hash = appendHash(hash, hashKeysHash(entry.nestedKeys));
		}
		return hash;
	}

	private static long stringListHash(java.util.List<String> values) {
		if (values == null || values.isEmpty()) {
			return 0L;
		}
		long hash = 1469598103934665603L;
		for (String value : values) {
			hash = appendHash(hash, value);
		}
		return hash;
	}

	private static long appendHash(long hash, String value) {
		return 1099511628211L * hash + (value != null ? value.hashCode() : 0);
	}

	private static long appendHash(long hash, int value) {
		return 1099511628211L * hash + value;
	}

	private static long appendHash(long hash, long value) {
		return 1099511628211L * hash + Long.hashCode(value);
	}

	@NotNull String cacheKey(@NotNull String chain) {
		return chain + "\n" + mode.name() + "\n" + lookupMode.name() + "\n" + completionItemsRequired
				+ "\noffset:" + offset
				+ "\nrootCompletionShapeFastPath:" + rootCompletionShapeFastPath
				+ "\nfinalReadSegmentShapeRequired:" + finalReadSegmentShapeRequired
				+ "\nclassOnly:" + classOnly
				+ "\ncompletionPrefix:" + completionPrefix
				+ "\nknownRootVariables:" + knownRootVariablesHash()
				+ "\nvisibleFiles:" + visibleFiles.size() + ":" + System.identityHashCode(visibleFiles);
	}
}
