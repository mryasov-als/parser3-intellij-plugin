package ru.artlebedev.parser3.references;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3LookupMode;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3OperationUsageFileIndex;
import ru.artlebedev.parser3.index.P3ResolveResult;
import ru.artlebedev.parser3.index.P3ResolvedElement;
import ru.artlebedev.parser3.index.P3ResolvedSegment;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3SegmentAccessKind;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.index.P3VariableAccessExpression;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.utils.Parser3FileUtils;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Индексный поиск использований одной semantic identity переменной.
 */
@Service(Service.Level.PROJECT)
public final class P3VariableUsageService {
	private static final int CACHE_LIMIT = 256;

	private final @NotNull Project project;
	private final @NotNull Object cacheLock = new Object();
	private final @NotNull LinkedHashMap<CacheKey, List<VariableUsage>> cache =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<CacheKey, List<VariableUsage>> eldest) {
					return size() > CACHE_LIMIT;
				}
			};

	public P3VariableUsageService(@NotNull Project project) {
		this.project = project;
	}

	public static @NotNull P3VariableUsageService getInstance(@NotNull Project project) {
		return project.getService(P3VariableUsageService.class);
	}

	public @Nullable P3VariableSymbol resolveSymbol(
			@NotNull VirtualFile file,
			@NotNull String varKey,
			int offset,
			@NotNull P3LookupMode lookupMode
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		return variableIndex.withSharedResolveCache(() -> {
			P3ScopeContext scopeContext = new P3ScopeContext(project, file, offset);
			variableIndex.cacheScopeContextForRequest(scopeContext, offset);
			return variableIndex.resolveVariableSymbol(
					varKey,
					new P3ResolverContext(
							project,
							file,
							offset,
							scopeContext.getVariableSearchFiles(),
							P3ResolverContext.Mode.NAVIGATION,
							toResolverLookupMode(lookupMode),
							false
					)
			);
		});
	}

	public @Nullable DeclarationTarget resolveDeclarationTarget(
			@NotNull VirtualFile file,
			int offset
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		return variableIndex.withSharedResolveCache(() -> {
			P3VariableIndex.UsageDeclaration declaration =
					variableIndex.resolveUsageDeclarationAt(file, offset);
			if (declaration == null) {
				return null;
			}

			if (declaration.kind != P3VariableIndex.UsageDeclaration.Kind.HASH_KEY) {
				P3VariableSymbol symbol = resolveDeclarationSymbol(
						variableIndex,
						file,
						declaration,
						declaration.expression
				);
				return symbol != null
						? DeclarationTarget.variable(declaration, symbol, file)
						: null;
			}

			if (!declaration.hashLiteralKey) {
				P3ResolvedSegment existingSource = resolveHashDeclarationSource(
						variableIndex,
						file,
						declaration
				);
				if (existingSource != null
						&& existingSource.hasNavigationTarget
						&& (!file.equals(existingSource.navigationFile)
								|| declaration.startOffset
								!= existingSource.navigationOffset)) {
					return null;
				}
			}

			P3VariableSymbol rootSymbol = resolveDeclarationSymbol(
					variableIndex,
					file,
					declaration,
					declaration.root
			);
			if (rootSymbol == null) {
				return null;
			}
			return DeclarationTarget.hashKey(
					declaration,
					new HashKeySymbol(
							declaration.name,
							rootSymbol,
							hashKeyContainerChain(declaration),
							file,
							declaration.startOffset
					),
					file
			);
		});
	}

	private @Nullable P3ResolvedSegment resolveHashDeclarationSource(
			@NotNull P3VariableIndex variableIndex,
			@NotNull VirtualFile file,
			@NotNull P3VariableIndex.UsageDeclaration declaration
	) {
		int lookupOffset = Math.max(0, declaration.operationStartOffset - 1);
		P3ResolverContext localContext = new P3ResolverContext(
				project,
				file,
				lookupOffset,
				List.of(file),
				P3ResolverContext.Mode.NAVIGATION,
				P3ResolverContext.LookupMode.READ,
				false
		);
		P3ResolvedSegment localSegment = lastResolvedMemberSegment(
				variableIndex.resolveChainResult(
						declaration.expression,
						localContext,
						List.of(file),
						false
				),
				declaration.name
		);
		if (hasConcreteNavigationSource(localSegment)) {
			return localSegment;
		}

		P3ScopeContext scopeContext =
				new P3ScopeContext(project, file, lookupOffset);
		variableIndex.cacheScopeContextForRequest(scopeContext, lookupOffset);
		P3ResolvedSegment fullSegment = lastResolvedMemberSegment(
				variableIndex.resolveChainResult(
						declaration.expression,
						new P3ResolverContext(
								project,
								file,
								lookupOffset,
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.NAVIGATION,
								P3ResolverContext.LookupMode.READ,
								false
						)
				),
				declaration.name
		);
		return hasConcreteNavigationSource(fullSegment)
				? fullSegment
				: null;
	}

	private static boolean hasConcreteNavigationSource(
			@Nullable P3ResolvedSegment segment
	) {
		return segment != null
				&& segment.hasNavigationTarget
				&& !segment.provenance.synthetic
				&& (segment.hashEntry == null
						|| !segment.hashEntry.syntheticReadChain);
	}

	private static @Nullable P3ResolvedSegment lastResolvedMemberSegment(
			@Nullable P3ResolveResult result,
			@NotNull String expectedName
	) {
		if (result == null || result.resolvedSegments.isEmpty()) {
			return null;
		}
		P3ResolvedSegment segment =
				result.resolvedSegments.get(result.resolvedSegments.size() - 1);
		return expectedName.equals(segment.lookupName)
				? segment
				: null;
	}

	private @Nullable P3VariableSymbol resolveDeclarationSymbol(
			@NotNull P3VariableIndex variableIndex,
			@NotNull VirtualFile file,
			@NotNull P3VariableIndex.UsageDeclaration declaration,
			@NotNull String expression
	) {
		P3VariableSymbol sourceSymbol =
				variableIndex.resolveUsageDeclarationSymbol(file, declaration);
		if (sourceSymbol != null) {
			return sourceSymbol;
		}

		P3ResolverContext.LookupMode lookupMode =
				declaration.kind == P3VariableIndex.UsageDeclaration.Kind.HASH_KEY
						? P3ResolverContext.LookupMode.READ
						: P3ResolverContext.LookupMode.WRITE;
		P3VariableSymbol localSymbol = variableIndex.resolveVariableSymbol(
				expression,
				new P3ResolverContext(
						project,
						file,
						declaration.resolveOffset,
						List.of(file),
						P3ResolverContext.Mode.NAVIGATION,
						lookupMode,
						false
				)
		);
		if (localSymbol != null) {
			return localSymbol;
		}

		P3ScopeContext scopeContext =
				new P3ScopeContext(project, file, declaration.resolveOffset);
		variableIndex.cacheScopeContextForRequest(
				scopeContext,
				declaration.resolveOffset
		);
		return variableIndex.resolveVariableSymbol(
				expression,
				new P3ResolverContext(
						project,
						file,
						declaration.resolveOffset,
						scopeContext.getVariableSearchFiles(),
						P3ResolverContext.Mode.NAVIGATION,
						lookupMode,
						false
				)
		);
	}

	public @NotNull List<VariableUsage> findUsages(
			@NotNull DeclarationTarget target,
			@NotNull GlobalSearchScope searchScope
	) {
		if (target.variableSymbol != null) {
			return findUsages(target.variableSymbol, searchScope);
		}
		if (target.hashKeySymbol != null) {
			return findHashKeyUsages(target.hashKeySymbol, searchScope);
		}
		return List.of();
	}

	public @Nullable DeclarationUsageResult findDeclarationUsages(
			@NotNull VirtualFile file,
			int offset,
			@NotNull GlobalSearchScope searchScope
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		return variableIndex.withSharedResolveCache(() -> {
			DeclarationTarget target = resolveDeclarationTarget(file, offset);
			if (target == null) {
				return null;
			}
			return new DeclarationUsageResult(
					target,
					findUsages(target, searchScope)
			);
		});
	}

	public @NotNull List<VariableUsage> findUsages(
			@NotNull P3VariableSymbol target,
			@NotNull GlobalSearchScope searchScope
	) {
		UnsavedState unsavedState = captureUnsavedState(searchScope);
		CacheKey cacheKey = buildCacheKey(target, searchScope, unsavedState.revision);
		synchronized (cacheLock) {
			List<VariableUsage> cached = cache.get(cacheKey);
			if (cached != null) {
				return cached;
			}
		}

		List<VariableUsage> computed = P3VariableIndex.getInstance(project).withSharedResolveCache(
				() -> findUsagesUncached(target, searchScope, unsavedState)
		);
		if (!unsavedState.isCurrent()) {
			return findUsages(target, searchScope);
		}
		List<VariableUsage> immutable = List.copyOf(computed);
		synchronized (cacheLock) {
			List<VariableUsage> existing = cache.putIfAbsent(cacheKey, immutable);
			return existing != null ? existing : immutable;
		}
	}

	private @NotNull List<VariableUsage> findHashKeyUsages(
			@NotNull HashKeySymbol target,
			@NotNull GlobalSearchScope searchScope
	) {
		UnsavedState unsavedState = captureUnsavedState(searchScope);
		CacheKey cacheKey = buildCacheKey(
				target,
				target.sourceFile,
				searchScope,
				unsavedState.revision
		);
		synchronized (cacheLock) {
			List<VariableUsage> cached = cache.get(cacheKey);
			if (cached != null) {
				return cached;
			}
		}

		List<VariableUsage> computed = P3VariableIndex.getInstance(project).withSharedResolveCache(
				() -> findHashKeyUsagesUncached(target, searchScope, unsavedState)
		);
		if (!unsavedState.isCurrent()) {
			return findHashKeyUsages(target, searchScope);
		}
		List<VariableUsage> immutable = List.copyOf(computed);
		synchronized (cacheLock) {
			List<VariableUsage> existing = cache.putIfAbsent(cacheKey, immutable);
			return existing != null ? existing : immutable;
		}
	}

	private @NotNull List<VariableUsage> findHashKeyUsagesUncached(
			@NotNull HashKeySymbol target,
			@NotNull GlobalSearchScope searchScope,
			@NotNull UnsavedState unsavedState
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		ClassOwnerMatcher classOwnerMatcher =
				new ClassOwnerMatcher(project, target.rootSymbol);
		UnsavedOperationIndexes unsavedOperationIndexes =
				buildUnsavedOperationIndexes(unsavedState.documents);
		Map<CandidateScopeKey, List<VirtualFile>> candidateSearchFiles = new HashMap<>();
		HashKeyCandidateRoots candidateRoots = collectHashKeyCandidateRoots(
				target,
				searchScope,
				unsavedState.files,
				unsavedOperationIndexes,
				classOwnerMatcher
		);
		Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> candidates =
				collectIndexedHashKeyCandidates(
						target,
						searchScope,
						candidateRoots,
						unsavedState.files,
						classOwnerMatcher
				);
		addUnsavedHashKeyCandidates(
				target,
				candidates,
				candidateRoots,
				unsavedOperationIndexes,
				classOwnerMatcher
		);
		Set<VirtualFile> visibleCandidateFiles =
				filterHashCandidateFilesByVisibility(
						target,
						candidates.keySet(),
						!candidateRoots.externalRoots.isEmpty()
				);

		Map<UsageRange, VariableUsage> result = new LinkedHashMap<>();
		for (Map.Entry<VirtualFile, List<P3OperationFileIndex.OperationInfo>> entry :
				candidates.entrySet()) {
			ProgressManager.checkCanceled();
			VirtualFile file = entry.getKey();
			if (!visibleCandidateFiles.contains(file)) continue;
			for (P3OperationFileIndex.OperationInfo operation : entry.getValue()) {
				ProgressManager.checkCanceled();
				if (!isVariableRootOperation(operation)
						|| !passesHashCandidateMetadataFilter(
								target,
								file,
								operation,
								classOwnerMatcher,
								candidateRoots.externalRoots
						)) {
					continue;
				}

				int lookupOffset = operation.lookupMode == P3LookupMode.WRITE
						? operation.endOffset
						: Math.max(0, operation.startOffset);

				int segmentCount = Math.min(
						operation.segments.size(),
						Math.min(
								operation.segmentOffsets.size(),
								operation.segmentEndOffsets.size()
						)
				);
				for (int segmentIndex = 1; segmentIndex < segmentCount; segmentIndex++) {
					if (!target.lookupName.equals(operation.segments.get(segmentIndex))) {
						continue;
					}
					int segmentStart = operation.segmentOffsets.get(segmentIndex);
					int segmentEnd = operation.segmentEndOffsets.get(segmentIndex);
					if (segmentStart < 0 || segmentEnd <= segmentStart) {
						continue;
					}
					if (file.equals(target.sourceFile)
							&& segmentStart == target.sourceOffset) {
						continue;
					}

					String chain = P3VariableAccessExpression.buildChain(
							operation.segments,
							operation.segmentAccessKinds,
							segmentIndex + 1
					);
					P3ResolveResult resolveResult = resolveHashKeyCandidate(
							variableIndex,
							target,
							file,
							lookupOffset,
							operation.lookupMode,
							chain,
							candidateSearchFiles
					);
					if (!resolvesToHashKeySource(resolveResult, target)) {
						continue;
					}

					UsageRange range = new UsageRange(file, segmentStart, segmentEnd);
					result.putIfAbsent(
							range,
							new VariableUsage(
									file,
									segmentStart,
									segmentEnd,
									operation.kind,
									operation.lookupMode
							)
					);
				}
			}
		}

		List<VariableUsage> usages = new ArrayList<>(result.values());
		usages.sort(Comparator
				.comparing((VariableUsage usage) -> usage.file.getPath())
				.thenComparingInt(usage -> usage.startOffset)
				.thenComparingInt(usage -> usage.endOffset));
		return usages;
	}

	private @Nullable P3ResolveResult resolveHashKeyCandidate(
			@NotNull P3VariableIndex variableIndex,
			@NotNull HashKeySymbol target,
			@NotNull VirtualFile file,
			int lookupOffset,
			@NotNull P3LookupMode lookupMode,
			@NotNull String chain,
			@NotNull Map<CandidateScopeKey, List<VirtualFile>> candidateSearchFiles
	) {
		P3ResolverContext.LookupMode resolverLookupMode =
				toResolverLookupMode(lookupMode);
		P3ResolveResult localResult = variableIndex.resolveChainResult(
				chain,
				new P3ResolverContext(
						project,
						file,
						lookupOffset,
						List.of(file),
						P3ResolverContext.Mode.NAVIGATION,
						resolverLookupMode,
						false
				),
				List.of(file),
				false
		);
		if (resolvesToHashKeySource(localResult, target)) {
			return localResult;
		}
		P3ResolvedSegment localSegment =
				lastResolvedMemberSegment(localResult, target.lookupName);
		if (localSegment != null
				&& localSegment.hasNavigationTarget
				&& !localSegment.provenance.synthetic
				&& (localSegment.hashEntry == null
						|| !localSegment.hashEntry.syntheticReadChain)) {
			return localResult;
		}

		CandidateScopeKey scopeKey = new CandidateScopeKey(file, lookupOffset);
		List<VirtualFile> searchFiles = candidateSearchFiles.computeIfAbsent(
				scopeKey,
				key -> new P3ScopeContext(
						project,
						key.file,
						key.offset
				).getVariableSearchFiles()
		);
		if (searchFiles.size() == 1 && file.equals(searchFiles.get(0))) {
			return localResult;
		}
		return variableIndex.resolveChainResult(
				chain,
				new P3ResolverContext(
						project,
						file,
						lookupOffset,
						searchFiles,
						P3ResolverContext.Mode.NAVIGATION,
						resolverLookupMode,
						false
				)
		);
	}

	private static boolean resolvesToHashKeySource(
			@Nullable P3ResolveResult resolveResult,
			@NotNull HashKeySymbol target
	) {
		if (resolveResult == null || resolveResult.resolvedSegments.isEmpty()) {
			return false;
		}
		P3ResolvedSegment segment =
				resolveResult.resolvedSegments.get(resolveResult.resolvedSegments.size() - 1);
		return segment.kind == P3ResolvedElement.Kind.HASH_KEY
				&& target.lookupName.equals(segment.lookupName)
				&& segment.hasNavigationTarget
				&& target.sourceFile.equals(segment.navigationFile)
				&& target.sourceOffset == segment.navigationOffset;
	}

	private @NotNull List<VariableUsage> findUsagesUncached(
			@NotNull P3VariableSymbol target,
			@NotNull GlobalSearchScope searchScope,
			@NotNull UnsavedState unsavedState
	) {
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(project);
		Set<String> rootKeys = rootKeys(target);
		ClassOwnerMatcher classOwnerMatcher =
				new ClassOwnerMatcher(project, target);
		Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> candidates =
				collectIndexedCandidates(
						target,
						searchScope,
						rootKeys,
						unsavedState.files,
						classOwnerMatcher
				);
		addUnsavedCandidates(
				target,
				candidates,
				rootKeys,
				unsavedState.documents,
				classOwnerMatcher
		);
		Set<VirtualFile> visibleCandidateFiles =
				filterCandidateFilesByVisibility(target, candidates.keySet());

		Map<UsageRange, VariableUsage> result = new LinkedHashMap<>();
		for (Map.Entry<VirtualFile, List<P3OperationFileIndex.OperationInfo>> entry : candidates.entrySet()) {
			ProgressManager.checkCanceled();
			VirtualFile file = entry.getKey();
			if (!visibleCandidateFiles.contains(file)) continue;
			for (P3OperationFileIndex.OperationInfo operation : entry.getValue()) {
				ProgressManager.checkCanceled();
				if (!isVariableRootOperation(operation)
						|| !passesMetadataFilter(
								target,
								file,
								operation,
								classOwnerMatcher
						)
						|| operation.segmentOffsets.isEmpty()
						|| operation.segmentEndOffsets.isEmpty()) {
					continue;
				}

				int rootStart = normalizeRootStart(operation);
				int rootEnd = operation.segmentEndOffsets.get(0);
				if (rootStart < 0 || rootEnd <= rootStart) continue;

				P3ScopeContext scopeContext = new P3ScopeContext(project, file, rootStart);
				if (!canSeeTargetSource(scopeContext, target)) continue;
				variableIndex.cacheScopeContextForRequest(scopeContext, rootStart);
				P3VariableSymbol candidateSymbol = variableIndex.resolveVariableSymbol(
						operation.root,
						new P3ResolverContext(
								project,
								file,
								rootStart,
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.NAVIGATION,
								toResolverLookupMode(operation.lookupMode),
								false
						)
				);
				if (!target.equals(candidateSymbol)) continue;

				UsageRange range = new UsageRange(file, rootStart, rootEnd);
				result.putIfAbsent(
						range,
						new VariableUsage(
								file,
								rootStart,
								rootEnd,
								operation.kind,
								operation.lookupMode,
								operation.expression.startsWith("^") ? operation.expression : operation.root
						)
				);
			}
		}

		List<VariableUsage> usages = new ArrayList<>(result.values());
		usages.sort(Comparator
				.comparing((VariableUsage usage) -> usage.file.getPath())
				.thenComparingInt(usage -> usage.startOffset)
				.thenComparingInt(usage -> usage.endOffset));
		return usages;
	}

	public static boolean isSelectedAssignment(
			@NotNull VariableUsage usage,
			@NotNull VirtualFile selectedFile,
			int selectedStartOffset
	) {
		if (!selectedFile.equals(usage.file)
				|| usage.startOffset != selectedStartOffset) {
			return false;
		}
		return switch (usage.operationKind) {
			case ASSIGNMENT, ALIAS, COPY -> true;
			default -> false;
		};
	}

	private static int normalizeRootStart(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		int rootStart = operation.segmentOffsets.get(0);
		if (operation.expression.startsWith("$")) {
			return rootStart + 1;
		}
		return rootStart;
	}

	private @NotNull Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> collectIndexedCandidates(
			@NotNull P3VariableSymbol target,
			@NotNull GlobalSearchScope searchScope,
			@NotNull Set<String> rootKeys,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> result = new LinkedHashMap<>();
		GlobalSearchScope parserScope = P3IndexMaintenance.getParser3IndexScope(project)
				.intersectWith(searchScope);
		GlobalSearchScope queryScope = target.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
				&& target.getOwnerFile() != null
				? GlobalSearchScope.fileScope(project, target.getOwnerFile()).intersectWith(parserScope)
				: parserScope;
		FileBasedIndex index = FileBasedIndex.getInstance();

		for (String rootKey : rootKeys) {
			ProgressManager.checkCanceled();
			index.processValues(
					P3OperationFileIndex.NAME,
					rootKey,
					null,
					(file, operations) -> {
						ProgressManager.checkCanceled();
						if (!unsavedFiles.contains(file) && searchScope.contains(file)) {
							for (P3OperationFileIndex.OperationInfo operation : operations) {
								if (isVariableRootOperation(operation)
										&& passesMetadataFilter(
												target,
												file,
												operation,
												classOwnerMatcher
										)) {
									result.computeIfAbsent(file, ignored -> new ArrayList<>())
											.add(operation);
								}
							}
						}
						return true;
					},
					queryScope
			);
		}
		return result;
	}

	private @NotNull HashKeyCandidateRoots collectHashKeyCandidateRoots(
			@NotNull HashKeySymbol target,
			@NotNull GlobalSearchScope searchScope,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull UnsavedOperationIndexes unsavedOperationIndexes,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		LinkedHashSet<String> result = new LinkedHashSet<>(
				hashKeyContainerRoots(target)
		);
		LinkedHashSet<String> externalRoots = new LinkedHashSet<>();
		Map<String, LinkedHashSet<VirtualFile>> constrainedFiles =
				new LinkedHashMap<>();
		List<String> queue = new ArrayList<>(result);
		addGetterPropertyRoots(target, result, queue);
		GlobalSearchScope parserScope = P3IndexMaintenance.getParser3IndexScope(project)
				.intersectWith(searchScope);
		GlobalSearchScope localScope =
				target.rootSymbol.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
						&& !isGetterResultTarget(target)
						&& target.rootSymbol.getOwnerFile() != null
						? GlobalSearchScope.fileScope(
								project,
								target.rootSymbol.getOwnerFile()
						).intersectWith(parserScope)
						: parserScope;

		for (int queueIndex = 0; queueIndex < queue.size(); queueIndex++) {
			ProgressManager.checkCanceled();
			String sourceRoot = queue.get(queueIndex);
			if (isMethodResultSourceRoot(target, sourceRoot)) {
				addMethodResultDestinationRoots(
						target,
						sourceRoot,
						searchScope,
						parserScope,
						unsavedFiles,
						unsavedOperationIndexes,
						result,
						externalRoots,
						constrainedFiles,
						queue
				);
			}

			boolean sourceIsExternal = externalRoots.contains(sourceRoot);
			GlobalSearchScope queryScope = candidateRootScope(
					sourceRoot,
					sourceIsExternal,
					parserScope,
					localScope,
					constrainedFiles
			);
			addIteratorValueDestinationRoots(
					target,
					sourceRoot,
					queryScope,
					searchScope,
					unsavedFiles,
					unsavedOperationIndexes,
					classOwnerMatcher,
					sourceIsExternal,
					result,
					externalRoots,
					constrainedFiles,
					queue
			);
			Map<VirtualFile, LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
					referencesByFile = collectOperationUsageReferences(
					P3OperationUsageFileIndex.aliasSourceChainIndexKey(sourceRoot),
					queryScope,
					searchScope,
					unsavedFiles,
					unsavedOperationIndexes
			);

			Set<VirtualFile> visibleAliasFiles =
					filterHashCandidateFilesByVisibility(
							target,
							referencesByFile.keySet(),
							sourceIsExternal
					);
			for (Map.Entry<
					VirtualFile,
					LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
					entry : referencesByFile.entrySet()) {
				VirtualFile file = entry.getKey();
				if (!visibleAliasFiles.contains(file)) {
					continue;
				}
				List<P3OperationFileIndex.OperationInfo> operations =
						hydrateOperationReferences(
								file,
								entry.getValue(),
								unsavedOperationIndexes.operationsByFile.get(file)
						);
				addAliasDestinationRoots(
						target,
						file,
						operations,
						classOwnerMatcher,
						sourceIsExternal,
						result,
						externalRoots,
						constrainedFiles,
						queue
				);
			}
		}
		Map<String, Set<VirtualFile>> immutableConstraints = new LinkedHashMap<>();
		for (Map.Entry<String, LinkedHashSet<VirtualFile>> entry :
				constrainedFiles.entrySet()) {
			immutableConstraints.put(entry.getKey(), Set.copyOf(entry.getValue()));
		}
		return new HashKeyCandidateRoots(
				Set.copyOf(result),
				Set.copyOf(externalRoots),
				Map.copyOf(immutableConstraints)
		);
	}

	private void addIteratorValueDestinationRoots(
			@NotNull HashKeySymbol target,
			@NotNull String sourceRoot,
			@NotNull GlobalSearchScope queryScope,
			@NotNull GlobalSearchScope searchScope,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull UnsavedOperationIndexes unsavedOperationIndexes,
			@NotNull ClassOwnerMatcher classOwnerMatcher,
			boolean sourceIsExternal,
			@NotNull Set<String> roots,
			@NotNull Set<String> externalRoots,
			@NotNull Map<String, LinkedHashSet<VirtualFile>> constrainedFiles,
			@NotNull List<String> queue
	) {
		P3VariableAccessExpression sourceAccess =
				P3VariableAccessExpression.parse(sourceRoot);
		for (int receiverSegmentCount = 1;
				receiverSegmentCount <= sourceAccess.segments.size();
				receiverSegmentCount++) {
			String receiverChain = P3VariableAccessExpression.buildChain(
					sourceAccess.segments,
					sourceAccess.segmentAccessKinds,
					receiverSegmentCount
			);
			Map<VirtualFile, LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
					referencesByFile = collectOperationUsageReferences(
					P3OperationUsageFileIndex.iteratorSourceChainIndexKey(receiverChain),
					queryScope,
					searchScope,
					unsavedFiles,
					unsavedOperationIndexes
			);
			Set<VirtualFile> visibleIteratorFiles =
					filterHashCandidateFilesByVisibility(
							target,
							referencesByFile.keySet(),
							sourceIsExternal
					);
			for (Map.Entry<
					VirtualFile,
					LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
					entry : referencesByFile.entrySet()) {
				VirtualFile file = entry.getKey();
				if (!visibleIteratorFiles.contains(file)) {
					continue;
				}
				List<P3OperationFileIndex.OperationInfo> operations =
						hydrateOperationReferences(
								file,
								entry.getValue(),
								unsavedOperationIndexes.operationsByFile.get(file)
						);
				for (P3OperationFileIndex.OperationInfo operation : operations) {
					if (operation.kind
									!= P3OperationFileIndex.OperationKind.ITERATOR_BINDING
							|| operation.iteratorValueParameterName == null
							|| operation.iteratorValueParameterName.isEmpty()
							|| !P3VariableIndex.getInstance(project)
									.supportsImplicitBinding(file, operation)
							|| (!passesMetadataFilter(
											target.rootSymbol,
											file,
											operation,
											classOwnerMatcher
									)
									&& !sourceIsExternal)) {
						continue;
					}
					String candidateRoot = iteratorValueCandidateRoot(
							sourceAccess,
							receiverSegmentCount,
							operation.iteratorValueParameterName
					);
					boolean existed = roots.contains(candidateRoot);
					boolean wasConstrained =
							constrainedFiles.containsKey(candidateRoot);
					addCandidateRoot(
							candidateRoot,
							false,
							roots,
							externalRoots,
							queue
					);
					updateCandidateRootConstraint(
							candidateRoot,
							file,
							existed,
							wasConstrained,
							constrainedFiles
					);
				}
			}
		}
	}

	private static @NotNull String iteratorValueCandidateRoot(
			@NotNull P3VariableAccessExpression sourceAccess,
			int receiverSegmentCount,
			@NotNull String valueParameterName
	) {
		int suffixStart = Math.min(
				sourceAccess.segments.size(),
				receiverSegmentCount + 1
		);
		List<String> segments = new ArrayList<>();
		List<P3SegmentAccessKind> accessKinds = new ArrayList<>();
		segments.add(valueParameterName);
		accessKinds.add(P3SegmentAccessKind.ROOT);
		for (int segmentIndex = suffixStart;
				segmentIndex < sourceAccess.segments.size();
				segmentIndex++) {
			segments.add(sourceAccess.segments.get(segmentIndex));
			accessKinds.add(sourceAccess.segmentAccessKinds.get(segmentIndex));
		}
		return P3VariableAccessExpression.buildChain(
				segments,
				accessKinds,
				segments.size()
		);
	}

	private static void addGetterPropertyRoots(
			@NotNull HashKeySymbol target,
			@NotNull Set<String> roots,
			@NotNull List<String> queue
	) {
		String propertyName = getterPropertyName(target);
		if (propertyName == null) {
			return;
		}
		for (String root : replaceChainRoot(
				target.containerChain,
				List.of(
						propertyName,
						"self." + propertyName,
						"BASE:" + propertyName
				))) {
			if (roots.add(root)) {
				queue.add(root);
			}
		}
	}

	private static boolean isMethodResultSourceRoot(
			@NotNull HashKeySymbol target,
			@NotNull String sourceRoot
	) {
		return target.rootSymbol.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
				&& target.rootSymbol.getOwnerMethod() != null
				&& !isGetterResultTarget(target)
				&& "result".equals(P3VariableIndex.extractPureVarName(
						P3VariableAccessExpression.parse(sourceRoot).root
				));
	}

	private void addMethodResultDestinationRoots(
			@NotNull HashKeySymbol target,
			@NotNull String sourceRoot,
			@NotNull GlobalSearchScope searchScope,
			@NotNull GlobalSearchScope parserScope,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull UnsavedOperationIndexes unsavedOperationIndexes,
			@NotNull Set<String> roots,
			@NotNull Set<String> externalRoots,
			@NotNull Map<String, LinkedHashSet<VirtualFile>> constrainedFiles,
			@NotNull List<String> queue
	) {
		String ownerMethod = target.rootSymbol.getOwnerMethod();
		VirtualFile ownerFile = target.rootSymbol.getOwnerFile();
		if (ownerMethod == null || ownerFile == null) {
			return;
		}

		Map<VirtualFile, LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
				referencesByFile = collectOperationUsageReferences(
				P3OperationUsageFileIndex.methodResultIndexKey(ownerMethod),
				parserScope,
				searchScope,
				unsavedFiles,
				unsavedOperationIndexes
		);
		for (Map.Entry<
				VirtualFile,
				LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
				entry : referencesByFile.entrySet()) {
			ProgressManager.checkCanceled();
			VirtualFile file = entry.getKey();
			List<P3OperationFileIndex.OperationInfo> operations =
					hydrateOperationReferences(
							file,
							entry.getValue(),
							unsavedOperationIndexes.operationsByFile.get(file)
			);
			for (P3OperationFileIndex.OperationInfo operation : operations) {
				if (operation.kind != P3OperationFileIndex.OperationKind.ASSIGNMENT) {
					continue;
				}
				for (String destinationRoot :
						operationDestinationRoots(target.rootSymbol, operation)) {
					for (String root : replaceChainRoot(
							sourceRoot,
							List.of(destinationRoot)
					)) {
						boolean existed = roots.contains(root);
						boolean wasConstrained = constrainedFiles.containsKey(root);
						addCandidateRoot(
								root,
								true,
								roots,
								externalRoots,
								queue
						);
						updateCandidateRootConstraint(
								root,
								isExplicitMethodLocalDestination(operation)
										? file
										: null,
								existed,
								wasConstrained,
								constrainedFiles
						);
					}
				}
			}
		}
	}

	private @NotNull Map<
			VirtualFile,
			LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
	collectOperationUsageReferences(
			@NotNull String indexKey,
			@NotNull GlobalSearchScope queryScope,
			@NotNull GlobalSearchScope searchScope,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull UnsavedOperationIndexes unsavedOperationIndexes
	) {
		Map<VirtualFile, LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
				result = new LinkedHashMap<>();
		FileBasedIndex.getInstance().processValues(
				P3OperationUsageFileIndex.NAME,
				indexKey,
				null,
				(file, references) -> {
					ProgressManager.checkCanceled();
					if (!unsavedFiles.contains(file) && searchScope.contains(file)) {
						result.computeIfAbsent(file, ignored -> new LinkedHashSet<>())
								.addAll(references);
					}
					return true;
				},
				queryScope
		);

		for (Map.Entry<
				VirtualFile,
				Map<String, List<P3OperationUsageFileIndex.OperationReference>>>
				entry : unsavedOperationIndexes.usagesByFile.entrySet()) {
			VirtualFile file = entry.getKey();
			if (!searchScope.contains(file) || !queryScope.contains(file)) {
				continue;
			}
			List<P3OperationUsageFileIndex.OperationReference> references =
					entry.getValue().get(indexKey);
			if (references != null) {
				result.computeIfAbsent(file, ignored -> new LinkedHashSet<>())
						.addAll(references);
			}
		}
		return result;
	}

	private static void addCandidateRoot(
			@NotNull String root,
			boolean external,
			@NotNull Set<String> roots,
			@NotNull Set<String> externalRoots,
			@NotNull List<String> queue
	) {
		boolean added = roots.add(root);
		boolean becameExternal = external && externalRoots.add(root);
		if (added || becameExternal) {
			queue.add(root);
		}
	}

	private void addAliasDestinationRoots(
			@NotNull HashKeySymbol target,
			@NotNull VirtualFile file,
			@NotNull List<P3OperationFileIndex.OperationInfo> operations,
			@NotNull ClassOwnerMatcher classOwnerMatcher,
			boolean sourceIsExternal,
			@NotNull Set<String> roots,
			@NotNull Set<String> externalRoots,
			@NotNull Map<String, LinkedHashSet<VirtualFile>> constrainedFiles,
			@NotNull List<String> queue
	) {
		for (P3OperationFileIndex.OperationInfo operation : operations) {
			if ((operation.kind != P3OperationFileIndex.OperationKind.ALIAS
					&& operation.kind != P3OperationFileIndex.OperationKind.COPY)
					|| (!passesMetadataFilter(
									target.rootSymbol,
									file,
									operation,
									classOwnerMatcher
							)
							&& !sourceIsExternal)
					) {
				continue;
			}
			for (String root :
					operationDestinationRoots(target.rootSymbol, operation)) {
				boolean existed = roots.contains(root);
				boolean wasConstrained = constrainedFiles.containsKey(root);
				addCandidateRoot(
						root,
						sourceIsExternal,
						roots,
						externalRoots,
						queue
				);
				updateCandidateRootConstraint(
						root,
						isExplicitMethodLocalDestination(operation) ? file : null,
						existed,
						wasConstrained,
						constrainedFiles
				);
			}
		}
	}

	private static void updateCandidateRootConstraint(
			@NotNull String root,
			@Nullable VirtualFile constrainedFile,
			boolean existed,
			boolean wasConstrained,
			@NotNull Map<String, LinkedHashSet<VirtualFile>> constrainedFiles
	) {
		if (constrainedFile == null) {
			constrainedFiles.remove(root);
			return;
		}
		if (existed && !wasConstrained) {
			return;
		}
		constrainedFiles
				.computeIfAbsent(root, ignored -> new LinkedHashSet<>())
				.add(constrainedFile);
	}

	private static boolean isExplicitMethodLocalDestination(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		return operation.ownerMethodHasLocals
				&& P3VariableIndex.extractVarPrefix(operation.root) == null;
	}

	private @NotNull GlobalSearchScope candidateRootScope(
			@NotNull String root,
			boolean external,
			@NotNull GlobalSearchScope parserScope,
			@NotNull GlobalSearchScope localScope,
			@NotNull Map<String, ? extends Set<VirtualFile>> constrainedFiles
	) {
		Set<VirtualFile> files = constrainedFiles.get(root);
		if (files != null && !files.isEmpty()) {
			return GlobalSearchScope.filesScope(project, files)
					.intersectWith(parserScope);
		}
		return external ? parserScope : localScope;
	}

	private static @NotNull Set<String> rootVariants(
			@NotNull P3VariableSymbol target,
			@NotNull String root
	) {
		String cleanName = P3VariableIndex.extractPureVarName(root);
		LinkedHashSet<String> result = new LinkedHashSet<>();
		result.add(root);
		result.add(cleanName);
		if (target.getKind() == P3VariableSymbol.Kind.CLASS_PROPERTY) {
			result.add("self." + cleanName);
			result.add("BASE:" + cleanName);
		} else if (target.getKind() == P3VariableSymbol.Kind.MAIN_GLOBAL) {
			result.add("self." + cleanName);
			result.add("MAIN:" + cleanName);
		}
		return result;
	}

	private static @NotNull UnsavedOperationIndexes buildUnsavedOperationIndexes(
			@NotNull List<UnsavedDocument> documents
	) {
		Map<VirtualFile, Map<String, List<P3OperationFileIndex.OperationInfo>>>
				operationsByFile = new LinkedHashMap<>();
		Map<
				VirtualFile,
				Map<String, List<P3OperationUsageFileIndex.OperationReference>>>
				usagesByFile = new LinkedHashMap<>();
		for (UnsavedDocument unsaved : documents) {
			ProgressManager.checkCanceled();
			Map<String, List<P3OperationFileIndex.OperationInfo>> operationData =
					P3OperationFileIndex.buildOperationDataFromText(
							unsaved.document.getText()
					);
			operationsByFile.put(unsaved.file, operationData);
			usagesByFile.put(
					unsaved.file,
					P3OperationUsageFileIndex.buildUsageData(operationData)
			);
		}
		return new UnsavedOperationIndexes(operationsByFile, usagesByFile);
	}

	private @NotNull Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>>
	collectIndexedHashKeyCandidates(
			@NotNull HashKeySymbol target,
			@NotNull GlobalSearchScope searchScope,
			@NotNull HashKeyCandidateRoots candidateRoots,
			@NotNull Set<VirtualFile> unsavedFiles,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		Map<
				VirtualFile,
				LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
				referencesByFile =
				new LinkedHashMap<>();
		GlobalSearchScope parserScope = P3IndexMaintenance.getParser3IndexScope(project)
				.intersectWith(searchScope);
		GlobalSearchScope localScope =
				target.rootSymbol.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
						&& !isGetterResultTarget(target)
						&& target.rootSymbol.getOwnerFile() != null
						? GlobalSearchScope.fileScope(
								project,
								target.rootSymbol.getOwnerFile()
						).intersectWith(parserScope)
						: parserScope;

		FileBasedIndex index = FileBasedIndex.getInstance();
		for (String candidateRoot : candidateRoots.roots) {
			ProgressManager.checkCanceled();
			GlobalSearchScope queryScope = candidateRootScope(
					candidateRoot,
					candidateRoots.externalRoots.contains(candidateRoot),
					parserScope,
					localScope,
					candidateRoots.constrainedFiles
			);
			index.processValues(
					P3OperationUsageFileIndex.NAME,
					P3OperationUsageFileIndex.rootMemberIndexKey(
							candidateRoot,
							target.lookupName
					),
					null,
					(file, references) -> {
						ProgressManager.checkCanceled();
						if (unsavedFiles.contains(file) || !searchScope.contains(file)) {
							return true;
						}
						referencesByFile
								.computeIfAbsent(file, ignored -> new LinkedHashSet<>())
								.addAll(references);
						return true;
					},
					queryScope
			);
		}

		Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> result =
				new LinkedHashMap<>();
		for (Map.Entry<
				VirtualFile,
				LinkedHashSet<P3OperationUsageFileIndex.OperationReference>>
				entry : referencesByFile.entrySet()) {
			List<P3OperationFileIndex.OperationInfo> operations =
					hydrateOperationReferences(entry.getKey(), entry.getValue(), null);
			for (P3OperationFileIndex.OperationInfo operation : operations) {
				if (isVariableRootOperation(operation)
						&& passesHashCandidateMetadataFilter(
								target,
								entry.getKey(),
								operation,
								classOwnerMatcher,
								candidateRoots.externalRoots
						)) {
					result.computeIfAbsent(
									entry.getKey(),
									ignored -> new ArrayList<>()
							)
							.add(operation);
				}
			}
		}
		return result;
	}

	private void addUnsavedHashKeyCandidates(
			@NotNull HashKeySymbol target,
			@NotNull Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> candidates,
			@NotNull HashKeyCandidateRoots candidateRoots,
			@NotNull UnsavedOperationIndexes unsavedOperationIndexes,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		for (Map.Entry<
				VirtualFile,
				Map<String, List<P3OperationUsageFileIndex.OperationReference>>>
				unsavedEntry : unsavedOperationIndexes.usagesByFile.entrySet()) {
			ProgressManager.checkCanceled();
			LinkedHashSet<P3OperationUsageFileIndex.OperationReference> fileReferences =
					new LinkedHashSet<>();
			for (String candidateRoot : candidateRoots.roots) {
				Set<VirtualFile> constrainedFiles =
						candidateRoots.constrainedFiles.get(candidateRoot);
				if (constrainedFiles != null
						&& !constrainedFiles.contains(unsavedEntry.getKey())) {
					continue;
				}
				if (target.rootSymbol.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
						&& !isGetterResultTarget(target)
						&& target.rootSymbol.getOwnerFile() != null
						&& !target.rootSymbol.getOwnerFile().equals(unsavedEntry.getKey())
						&& !candidateRoots.externalRoots.contains(candidateRoot)) {
					continue;
				}
				List<P3OperationUsageFileIndex.OperationReference> references =
						unsavedEntry.getValue().get(
								P3OperationUsageFileIndex.rootMemberIndexKey(
										candidateRoot,
										target.lookupName
								)
						);
				if (references != null) {
					fileReferences.addAll(references);
				}
			}
			List<P3OperationFileIndex.OperationInfo> fileOperations =
					hydrateOperationReferences(
							unsavedEntry.getKey(),
							fileReferences,
							unsavedOperationIndexes.operationsByFile.get(
									unsavedEntry.getKey()
							)
					);
			fileOperations.removeIf(operation ->
					!isVariableRootOperation(operation)
							|| !passesHashCandidateMetadataFilter(
									target,
									unsavedEntry.getKey(),
									operation,
									classOwnerMatcher,
									candidateRoots.externalRoots
							));
			if (!fileOperations.isEmpty()) {
				candidates.put(unsavedEntry.getKey(), fileOperations);
			}
		}
	}

	private static void addUnsavedCandidates(
			@NotNull P3VariableSymbol target,
			@NotNull Map<VirtualFile, List<P3OperationFileIndex.OperationInfo>> candidates,
			@NotNull Set<String> rootKeys,
			@NotNull List<UnsavedDocument> documents,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		for (UnsavedDocument unsaved : documents) {
			ProgressManager.checkCanceled();
			Map<String, List<P3OperationFileIndex.OperationInfo>> operationsByRoot =
					P3OperationFileIndex.buildOperationDataFromText(unsaved.document.getText());
			List<P3OperationFileIndex.OperationInfo> fileOperations = new ArrayList<>();
			for (String rootKey : rootKeys) {
				List<P3OperationFileIndex.OperationInfo> operations = operationsByRoot.get(rootKey);
				if (operations != null) {
					for (P3OperationFileIndex.OperationInfo operation : operations) {
						if (isVariableRootOperation(operation)
								&& passesMetadataFilter(
										target,
										unsaved.file,
										operation,
										classOwnerMatcher
								)) {
							fileOperations.add(operation);
						}
					}
				}
			}
			if (!fileOperations.isEmpty()) {
				candidates.put(unsaved.file, fileOperations);
			}
		}
	}

	private @NotNull Set<VirtualFile> filterCandidateFilesByVisibility(
			@NotNull P3VariableSymbol target,
			@NotNull Collection<VirtualFile> candidateFiles
	) {
		if (target.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
				|| target.getSourceFile() == null) {
			return new HashSet<>(candidateFiles);
		}
		Set<VirtualFile> result = new HashSet<>();
		List<VirtualFile> externalFiles = new ArrayList<>();
		for (VirtualFile candidateFile : candidateFiles) {
			if (target.getSourceFile().equals(candidateFile)) {
				result.add(candidateFile);
			} else {
				externalFiles.add(candidateFile);
			}
		}
		result.addAll(P3ScopeContext.filterFilesThatCanSeeVariable(
				project,
				target.getSourceFile(),
				target.getOwnerClass(),
				externalFiles
		));
		return result;
	}

	private @NotNull Set<VirtualFile> filterHashCandidateFilesByVisibility(
			@NotNull HashKeySymbol target,
			@NotNull Collection<VirtualFile> candidateFiles,
			boolean hasMethodResultRoots
	) {
		if (!isGetterResultTarget(target) && !hasMethodResultRoots) {
			return filterCandidateFilesByVisibility(
					target.rootSymbol,
					candidateFiles
			);
		}
		if (target.rootSymbol.getSourceFile() == null) {
			return new HashSet<>(candidateFiles);
		}
		Set<VirtualFile> result = new HashSet<>();
		List<VirtualFile> externalFiles = new ArrayList<>();
		for (VirtualFile candidateFile : candidateFiles) {
			if (target.rootSymbol.getSourceFile().equals(candidateFile)) {
				result.add(candidateFile);
			} else {
				externalFiles.add(candidateFile);
			}
		}
		if (hasMethodResultRoots && !isGetterResultTarget(target)) {
			result.addAll(P3ScopeContext.filterFilesThatCanSeeMethod(
					project,
					target.rootSymbol.getSourceFile(),
					target.rootSymbol.getOwnerClass(),
					externalFiles
			));
			return result;
		}
		result.addAll(P3ScopeContext.filterFilesThatCanSeeVariable(
				project,
				target.rootSymbol.getSourceFile(),
				target.rootSymbol.getOwnerClass(),
				externalFiles
		));
		return result;
	}

	private @NotNull List<P3OperationFileIndex.OperationInfo>
	hydrateOperationReferences(
			@NotNull VirtualFile file,
			@NotNull Collection<P3OperationUsageFileIndex.OperationReference> references,
			@Nullable Map<String, List<P3OperationFileIndex.OperationInfo>>
					unsavedOperationData
	) {
		if (references.isEmpty()) {
			return new ArrayList<>();
		}
		Map<String, List<P3OperationFileIndex.OperationInfo>> operationData =
				unsavedOperationData != null
						? unsavedOperationData
						: FileBasedIndex.getInstance().getFileData(
								P3OperationFileIndex.NAME,
								file,
								project
						);
		Map<OperationHydrationKey, P3OperationFileIndex.OperationInfo>
				operationsByReference = new HashMap<>();
		Set<String> referencedRoots = new HashSet<>();
		for (P3OperationUsageFileIndex.OperationReference reference : references) {
			referencedRoots.add(reference.root);
		}
		for (String root : referencedRoots) {
			ProgressManager.checkCanceled();
			List<P3OperationFileIndex.OperationInfo> rootOperations =
					operationData.get(root);
			if (rootOperations == null) {
				continue;
			}
			for (P3OperationFileIndex.OperationInfo operation : rootOperations) {
				operationsByReference.putIfAbsent(
						OperationHydrationKey.from(operation),
						operation);
			}
		}
		LinkedHashSet<P3OperationFileIndex.OperationInfo> result =
				new LinkedHashSet<>();
		for (P3OperationUsageFileIndex.OperationReference reference : references) {
			ProgressManager.checkCanceled();
			P3OperationFileIndex.OperationInfo operation =
					operationsByReference.get(OperationHydrationKey.from(reference));
			if (operation != null) {
				result.add(operation);
			}
		}
		return new ArrayList<>(result);
	}

	private record OperationHydrationKey(
			@NotNull String root,
			int startOffset,
			int endOffset,
			@NotNull P3OperationFileIndex.OperationKind kind
	) {
		private static @NotNull OperationHydrationKey from(
				@NotNull P3OperationFileIndex.OperationInfo operation
		) {
			return new OperationHydrationKey(
					operation.root,
					operation.startOffset,
					operation.endOffset,
					operation.kind);
		}

		private static @NotNull OperationHydrationKey from(
				@NotNull P3OperationUsageFileIndex.OperationReference reference
		) {
			return new OperationHydrationKey(
					reference.root,
					reference.startOffset,
					reference.endOffset,
					reference.kind);
		}
	}

	private static boolean passesHashCandidateMetadataFilter(
			@NotNull HashKeySymbol target,
			@NotNull VirtualFile file,
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull ClassOwnerMatcher classOwnerMatcher,
			@NotNull Set<String> externalRoots
	) {
		if (passesMetadataFilter(
				target.rootSymbol,
				file,
				operation,
				classOwnerMatcher
		)) {
			return true;
		}
		if (containsOperationRoot(externalRoots, operation.root)) {
			return true;
		}
		String getterPropertyName = getterPropertyName(target);
		return getterPropertyName != null
				&& getterPropertyName.equals(
						P3VariableIndex.extractPureVarName(operation.root)
				)
				&& !"MAIN:".equals(
						P3VariableIndex.extractVarPrefix(operation.root)
				)
				&& classOwnerMatcher.matches(operation);
	}

	private static boolean isGetterResultTarget(@NotNull HashKeySymbol target) {
		return getterPropertyName(target) != null;
	}

	private static @Nullable String getterPropertyName(
			@NotNull HashKeySymbol target
	) {
		String ownerMethod = target.rootSymbol.getOwnerMethod();
		if (target.rootSymbol.getKind() != P3VariableSymbol.Kind.METHOD_LOCAL
				|| ownerMethod == null
				|| !ownerMethod.startsWith("GET_")
				|| ownerMethod.length() == "GET_".length()) {
			return null;
		}
		return ownerMethod.substring("GET_".length());
	}

	private static boolean canSeeTargetSource(
			@NotNull P3ScopeContext scopeContext,
			@NotNull P3VariableSymbol target
	) {
		if (target.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL
				|| target.getSourceFile() == null) {
			return true;
		}
		return scopeContext.canSeeVariableSourceFile(
				target.getSourceFile(),
				target.getOwnerClass()
		);
	}

	private static boolean passesMetadataFilter(
			@NotNull P3VariableSymbol target,
			@NotNull VirtualFile file,
			@NotNull P3OperationFileIndex.OperationInfo operation,
			@NotNull ClassOwnerMatcher classOwnerMatcher
	) {
		String prefix = P3VariableIndex.extractVarPrefix(operation.root);
		if (target.getKind() == P3VariableSymbol.Kind.METHOD_LOCAL) {
			return file.equals(target.getOwnerFile())
					&& prefix == null
					&& Objects.equals(operation.ownerClass, target.getOwnerClass())
					&& Objects.equals(operation.ownerMethod, target.getOwnerMethod());
		}
		if (target.getKind() == P3VariableSymbol.Kind.MAIN_GLOBAL) {
			return "MAIN:".equals(prefix) || operation.ownerClass == null;
		}
		return !"MAIN:".equals(prefix)
				&& operation.ownerClass != null
				&& classOwnerMatcher.matches(operation);
	}

	/**
	 * Отсекает только доказанно чужие классы по operation metadata
	 * до дорогого resolver-а.
	 */
	private static final class ClassOwnerMatcher {
		private final @Nullable String targetOwnerClass;
		private final @NotNull P3ClassIndex classIndex;
		private final @NotNull Map<String, Boolean> descendantCache = new HashMap<>();

		private ClassOwnerMatcher(
				@NotNull Project project,
				@NotNull P3VariableSymbol target
		) {
			this.targetOwnerClass = target.getOwnerClass();
			this.classIndex = P3ClassIndex.getInstance(project);
		}

		private boolean matches(
				@NotNull P3OperationFileIndex.OperationInfo operation
		) {
			if (targetOwnerClass == null || operation.ownerClass == null) {
				return false;
			}
			if (targetOwnerClass.equals(operation.ownerClass)) {
				return true;
			}
			if (operation.ownerClassPartial) {
				return isTargetOrDescendant(operation.ownerClass);
			}
			if (operation.ownerBaseClass == null) {
				return false;
			}
			return isTargetOrDescendant(operation.ownerBaseClass);
		}

		private boolean isTargetOrDescendant(@NotNull String className) {
			if (targetOwnerClass != null && targetOwnerClass.equals(className)) {
				return true;
			}
			Boolean cached = descendantCache.get(className);
			if (cached != null) {
				return cached;
			}

			Set<String> visited = new HashSet<>();
			String current = className;
			boolean result = false;
			while (current != null && visited.add(current)) {
				if (targetOwnerClass != null && targetOwnerClass.equals(current)) {
					result = true;
					break;
				}
				List<P3ClassDeclaration> declarations =
						classIndex.findByName(current);
				if (declarations.isEmpty()) {
					// Индекс может ещё не видеть несохранённое определение.
					result = true;
					break;
				}
				String nextBaseClass = declarations.get(0).getBaseClassName();
				boolean ambiguous = false;
				for (int i = 1; i < declarations.size(); i++) {
					if (!Objects.equals(
							nextBaseClass,
							declarations.get(i).getBaseClassName()
					)) {
						ambiguous = true;
						break;
					}
				}
				if (ambiguous) {
					// Видимость выберет точный вариант в общем resolver-е.
					// Prefilter не имеет права дать false negative.
					result = true;
					break;
				}
				current = nextBaseClass;
			}
			for (String visitedClass : visited) {
				descendantCache.putIfAbsent(visitedClass, result);
			}
			return result;
		}
	}

	private static boolean isVariableRootOperation(
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		if (operation.kind == P3OperationFileIndex.OperationKind.CONSTRUCTOR_CALL) {
			return false;
		}
		if (operation.kind
						== P3OperationFileIndex.OperationKind.ITERATOR_BINDING
				&& operation.iteratorReceiverSegments.isEmpty()) {
			return false;
		}
		if (!operation.expression.startsWith("^") || operation.root.indexOf(':') >= 0) {
			return true;
		}
		int separatorOffset = 1 + operation.root.length();
		return separatorOffset >= operation.expression.length()
				|| operation.expression.charAt(separatorOffset) != ':';
	}

	private static @NotNull P3ResolverContext.LookupMode toResolverLookupMode(
			@NotNull P3LookupMode lookupMode
	) {
		return switch (lookupMode) {
			case READ -> P3ResolverContext.LookupMode.READ;
			case WRITE -> P3ResolverContext.LookupMode.WRITE;
			case CALL -> P3ResolverContext.LookupMode.CALL;
		};
	}

	public static boolean isSelectedDeclaration(
			@NotNull VariableUsage usage,
			@NotNull DeclarationTarget target
	) {
		return target.selectedFile.equals(usage.file)
				&& target.startOffset == usage.startOffset;
	}

	private static @NotNull Set<String> rootKeys(@NotNull P3VariableSymbol target) {
		String cleanName = target.getCleanName();
		LinkedHashSet<String> result = new LinkedHashSet<>();
		result.add(cleanName);
		if (target.getKind() == P3VariableSymbol.Kind.CLASS_PROPERTY) {
			result.add("self." + cleanName);
			result.add("BASE:" + cleanName);
		} else if (target.getKind() == P3VariableSymbol.Kind.MAIN_GLOBAL) {
			result.add("self." + cleanName);
			result.add("MAIN:" + cleanName);
		}
		return result;
	}

	private static @NotNull String hashKeyContainerChain(
			@NotNull P3VariableIndex.UsageDeclaration declaration
	) {
		P3VariableAccessExpression expression =
				P3VariableAccessExpression.parse(declaration.expression);
		if (expression.segments.size() <= 1) {
			return declaration.root;
		}
		return P3VariableAccessExpression.buildChain(
				expression.segments,
				expression.segmentAccessKinds,
				expression.segments.size() - 1
		);
	}

	private static @NotNull Set<String> hashKeyContainerRoots(
			@NotNull HashKeySymbol target
	) {
		return new LinkedHashSet<>(replaceChainRoot(
				target.containerChain,
				rootKeys(target.rootSymbol)
		));
	}

	private static @NotNull Set<String> operationDestinationRoots(
			@NotNull P3VariableSymbol target,
			@NotNull P3OperationFileIndex.OperationInfo operation
	) {
		String destinationChain = P3VariableAccessExpression.buildChain(
				operation.segments,
				operation.segmentAccessKinds,
				operation.segments.size()
		);
		return new LinkedHashSet<>(replaceChainRoot(
				destinationChain,
				rootVariants(target, operation.root)
		));
	}

	private static @NotNull List<String> replaceChainRoot(
			@NotNull String chain,
			@NotNull Collection<String> roots
	) {
		P3VariableAccessExpression expression =
				P3VariableAccessExpression.parse(chain);
		if (expression.segments.isEmpty()) {
			return List.copyOf(roots);
		}
		List<String> result = new ArrayList<>(roots.size());
		for (String root : roots) {
			ArrayList<String> segments = new ArrayList<>(expression.segments);
			segments.set(0, root);
			result.add(P3VariableAccessExpression.buildChain(
					segments,
					expression.segmentAccessKinds,
					segments.size()
			));
		}
		return result;
	}

	private static boolean containsOperationRoot(
			@NotNull Set<String> chains,
			@NotNull String operationRoot
	) {
		for (String chain : chains) {
			if (operationRoot.equals(P3VariableAccessExpression.parse(chain).root)) {
				return true;
			}
		}
		return false;
	}

	private @NotNull UnsavedState captureUnsavedState(@NotNull GlobalSearchScope searchScope) {
		FileDocumentManager documentManager = FileDocumentManager.getInstance();
		List<UnsavedDocument> documents = new ArrayList<>();
		long revision = 1469598103934665603L;
		for (Document document : documentManager.getUnsavedDocuments()) {
			VirtualFile file = documentManager.getFile(document);
			if (file == null
					|| !file.isValid()
					|| !searchScope.contains(file)
					|| !Parser3FileUtils.isParser3File(file)) {
				continue;
			}
			UnsavedDocument unsaved =
					new UnsavedDocument(file, document, document.getModificationStamp());
			documents.add(unsaved);
		}
		documents.sort(Comparator.comparing(unsaved -> unsaved.file.getPath()));
		Set<VirtualFile> files = new HashSet<>();
		for (UnsavedDocument unsaved : documents) {
			files.add(unsaved.file);
			revision = 1099511628211L * revision + unsaved.file.getPath().hashCode();
			revision = 1099511628211L * revision + Long.hashCode(unsaved.modificationStamp);
		}
		return new UnsavedState(List.copyOf(documents), Set.copyOf(files), revision);
	}

	private @NotNull CacheKey buildCacheKey(
			@NotNull P3VariableSymbol target,
			@NotNull GlobalSearchScope searchScope,
			long unsavedRevision
	) {
		return buildCacheKey(
				target,
				target.getSourceFile(),
				searchScope,
				unsavedRevision
		);
	}

	private @NotNull CacheKey buildCacheKey(
			@NotNull Object target,
			@Nullable VirtualFile sourceFile,
			@NotNull GlobalSearchScope searchScope,
			long unsavedRevision
	) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		Parser3ProjectSettings settings =
				Parser3ProjectSettings.getInstance(project);
		return new CacheKey(
				target,
				sourceFile,
				searchScope,
				settings.getMethodCompletionMode(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				index.getIndexModificationStamp(P3OperationFileIndex.NAME, project),
				index.getIndexModificationStamp(P3OperationUsageFileIndex.NAME, project),
				index.getIndexModificationStamp(P3VariableFileIndex.NAME, project),
				index.getIndexModificationStamp(P3UseFileIndex.NAME, project),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				PsiModificationTracker.getInstance(project).getModificationCount(),
				unsavedRevision
		);
	}

	public static final class DeclarationTarget {
		private final @Nullable P3VariableSymbol variableSymbol;
		private final @Nullable HashKeySymbol hashKeySymbol;
		private final @NotNull VirtualFile selectedFile;
		private final int startOffset;
		private final int endOffset;

		private DeclarationTarget(
				@Nullable P3VariableSymbol variableSymbol,
				@Nullable HashKeySymbol hashKeySymbol,
				@NotNull VirtualFile selectedFile,
				int startOffset,
				int endOffset
		) {
			this.variableSymbol = variableSymbol;
			this.hashKeySymbol = hashKeySymbol;
			this.selectedFile = selectedFile;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
		}

		private static @NotNull DeclarationTarget variable(
				@NotNull P3VariableIndex.UsageDeclaration declaration,
				@NotNull P3VariableSymbol symbol,
				@NotNull VirtualFile selectedFile
		) {
			return new DeclarationTarget(
					symbol,
					null,
					selectedFile,
					declaration.startOffset,
					declaration.endOffset
			);
		}

		private static @NotNull DeclarationTarget hashKey(
				@NotNull P3VariableIndex.UsageDeclaration declaration,
				@NotNull HashKeySymbol symbol,
				@NotNull VirtualFile selectedFile
		) {
			return new DeclarationTarget(
					null,
					symbol,
					selectedFile,
					declaration.startOffset,
					declaration.endOffset
			);
		}

		public @NotNull VirtualFile getSelectedFile() {
			return selectedFile;
		}

		public int getStartOffset() {
			return startOffset;
		}

		public int getEndOffset() {
			return endOffset;
		}
	}

	public record DeclarationUsageResult(
			@NotNull DeclarationTarget target,
			@NotNull List<VariableUsage> usages
	) {
	}

	public static final class VariableUsage {
		private final @NotNull VirtualFile file;
		private final int startOffset;
		private final int endOffset;
		private final @NotNull P3OperationFileIndex.OperationKind operationKind;
		private final @NotNull P3LookupMode lookupMode;
		private final @Nullable String rootUsageText;

		public VariableUsage(
				@NotNull VirtualFile file,
				int startOffset,
				int endOffset,
				@NotNull P3OperationFileIndex.OperationKind operationKind,
				@NotNull P3LookupMode lookupMode
		) {
			this(file, startOffset, endOffset, operationKind, lookupMode, null);
		}

		private VariableUsage(
				@NotNull VirtualFile file,
				int startOffset,
				int endOffset,
				@NotNull P3OperationFileIndex.OperationKind operationKind,
				@NotNull P3LookupMode lookupMode,
				@Nullable String rootUsageText
		) {
			this.file = file;
			this.startOffset = startOffset;
			this.endOffset = endOffset;
			this.operationKind = operationKind;
			this.lookupMode = lookupMode;
			this.rootUsageText = rootUsageText;
		}

		public @NotNull VirtualFile getFile() {
			return file;
		}

		public int getStartOffset() {
			return startOffset;
		}

		public int getEndOffset() {
			return endOffset;
		}

		public @NotNull P3OperationFileIndex.OperationKind getOperationKind() {
			return operationKind;
		}

		public @NotNull P3LookupMode getLookupMode() {
			return lookupMode;
		}

		/**
		 * Имя корневой переменной или полное имя вызова через неё. Для ключей хеша не задано.
		 */
		public @Nullable String getRootUsageText() {
			return rootUsageText;
		}
	}

	private record UsageRange(@NotNull VirtualFile file, int startOffset, int endOffset) {
	}

	private record CandidateScopeKey(@NotNull VirtualFile file, int offset) {
	}

	private record HashKeyCandidateRoots(
			@NotNull Set<String> roots,
			@NotNull Set<String> externalRoots,
			@NotNull Map<String, Set<VirtualFile>> constrainedFiles
	) {
	}

	private record HashKeySymbol(
			@NotNull String lookupName,
			@NotNull P3VariableSymbol rootSymbol,
			@NotNull String containerChain,
			@NotNull VirtualFile sourceFile,
			int sourceOffset
	) {
	}

	private record CacheKey(
			@NotNull Object target,
			@Nullable VirtualFile sourceFile,
			@NotNull GlobalSearchScope searchScope,
			@NotNull Parser3ProjectSettings.MethodCompletionMode mode,
			@NotNull String documentRootPath,
			@NotNull String mainAutoPath,
			long operationIndexStamp,
			long operationUsageIndexStamp,
			long variableIndexStamp,
			long useIndexStamp,
			long projectRootStamp,
			long psiStamp,
			long unsavedRevision
	) {
	}

	private static final class UnsavedOperationIndexes {
		final @NotNull Map<
				VirtualFile,
				Map<String, List<P3OperationFileIndex.OperationInfo>>>
				operationsByFile;
		final @NotNull Map<
				VirtualFile,
				Map<String, List<P3OperationUsageFileIndex.OperationReference>>>
				usagesByFile;

		private UnsavedOperationIndexes(
				@NotNull Map<
						VirtualFile,
						Map<String, List<P3OperationFileIndex.OperationInfo>>>
						operationsByFile,
				@NotNull Map<
						VirtualFile,
						Map<String, List<P3OperationUsageFileIndex.OperationReference>>>
						usagesByFile
		) {
			this.operationsByFile = operationsByFile;
			this.usagesByFile = usagesByFile;
		}
	}

	private static final class UnsavedDocument {
		final @NotNull VirtualFile file;
		final @NotNull Document document;
		final long modificationStamp;

		UnsavedDocument(
				@NotNull VirtualFile file,
				@NotNull Document document,
				long modificationStamp
		) {
			this.file = file;
			this.document = document;
			this.modificationStamp = modificationStamp;
		}

		boolean isCurrent() {
			return document.getModificationStamp() == modificationStamp;
		}
	}

	private static final class UnsavedState {
		final @NotNull List<UnsavedDocument> documents;
		final @NotNull Set<VirtualFile> files;
		final long revision;

		UnsavedState(
				@NotNull List<UnsavedDocument> documents,
				@NotNull Set<VirtualFile> files,
				long revision
		) {
			this.documents = documents;
			this.files = files;
			this.revision = revision;
		}

		boolean isCurrent() {
			for (UnsavedDocument document : documents) {
				if (!document.isCurrent()) return false;
			}
			return true;
		}
	}
}
