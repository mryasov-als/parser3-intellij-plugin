package ru.artlebedev.parser3.references;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.Parser3Language;
import ru.artlebedev.parser3.index.P3ClassFileIndex;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3MethodCallFileIndex;
import ru.artlebedev.parser3.index.P3MethodCallIndex;
import ru.artlebedev.parser3.index.P3MethodFileIndex;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3OperationFileIndex;
import ru.artlebedev.parser3.index.P3ProjectFileIndex;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.index.P3VariableFileIndex;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.psi.P3PsiExtractor;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;
import ru.artlebedev.parser3.utils.P3MethodCallResolver;
import ru.artlebedev.parser3.utils.P3MethodDeclarationUtils;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Общий индексный поиск идентичности и использований методов Parser3.
 */
@Service(Service.Level.PROJECT)
public final class P3MethodUsageService {

	private static final int MAX_CALL_HEADER_LENGTH = 4096;
	private static final int CALL_CACHE_LIMIT = 256;

	private final @NotNull Project project;
	private final @NotNull Object callCacheLock = new Object();
	private final @NotNull LinkedHashMap<
			CallCacheKey,
			List<P3MethodCallIndex.MethodCallResult>> callCache =
			new LinkedHashMap<>(32, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(
						Map.Entry<
								CallCacheKey,
								List<P3MethodCallIndex.MethodCallResult>>
								eldest
				) {
					return size() > CALL_CACHE_LIMIT;
				}
			};

	public P3MethodUsageService(
			@NotNull Project project
	) {
		this.project = project;
	}

	public static @NotNull P3MethodUsageService getInstance(
			@NotNull Project project
	) {
		return project.getService(P3MethodUsageService.class);
	}

	/**
	 * Точное объявление, представленное PSI-target под Find Usages.
	 */
	public @Nullable P3MethodDeclaration resolveDeclaration(
			@NotNull PsiElement element
	) {
		if (element.getNode() != null
				&& !P3MethodDeclarationUtils.isMethodDeclarationToken(
						element.getNode().getElementType()
				)) {
			return null;
		}
		if (element.getNode() == null) {
			String text = element.getText();
			if (text == null || !text.startsWith("@")) {
				return null;
			}
		}
		PsiFile file = element.getContainingFile();
		VirtualFile virtualFile = file != null ? file.getVirtualFile() : null;
		if (virtualFile == null) {
			return null;
		}
		int targetOffset = element.getTextOffset();
		for (P3MethodDeclaration declaration :
				P3MethodIndex.getInstance(project).findInFile(virtualFile)) {
			if (declaration.getOffset() == targetOffset) {
				return declaration;
			}
		}
		return null;
	}

	/**
	 * Резолвит объявление или вызов метода строго под указанной позицией.
	 */
	public @NotNull List<P3MethodDeclaration> resolveDeclarationsAt(
			@NotNull PsiFile file,
			int offset
	) {
		if (offset < 0 || offset >= file.getTextLength()
				|| file.getVirtualFile() == null) {
			return List.of();
		}
		PsiElement element = file.findElementAt(offset);
		if (element == null) {
			return List.of();
		}
		P3MethodDeclaration declaration = resolveDeclaration(element);
		if (declaration != null) {
			return List.of(declaration);
		}

		P3PsiExtractor.MethodCallInfo callInfo =
				P3PsiExtractor.parseMethodCall(element);
		if (!callInfo.isValid()
				|| callInfo.getMethodName() == null
				|| !isMethodNameOffset(
						file.getViewProvider().getContents(),
						offset,
						callInfo.getMethodName()
				)) {
			return List.of();
		}
		if (callInfo.isObjectMethodCall()) {
			return P3MethodCallResolver.resolveObjectMethodDeclarations(
					project,
					file.getVirtualFile(),
					offset,
					callInfo.getVariableName(),
					callInfo.getMethodName()
			);
		}
		P3ScopeContext scopeContext =
				new P3ScopeContext(project, file.getVirtualFile(), offset);
		return P3MethodCallResolver.resolveDeclarations(
				callInfo,
				project,
				file.getVirtualFile(),
				offset,
				scopeContext.getMethodSearchFiles(),
				scopeContext.getClassSearchFiles()
		);
	}

	/**
	 * Ищет вызовы объявления в полной Parser3-области проекта.
	 */
	public @NotNull List<P3MethodCallIndex.MethodCallResult> findCalls(
			@NotNull P3MethodDeclaration declaration
	) {
		return findCalls(
				declaration,
				P3IndexMaintenance.getParser3IndexScope(project)
		);
	}

	/**
	 * Ищет вызовы объявления только через индекс конкретного имени.
	 */
	public @NotNull List<P3MethodCallIndex.MethodCallResult> findCalls(
			@NotNull P3MethodDeclaration declaration,
			@NotNull GlobalSearchScope scope
	) {
		CallCacheKey cacheKey = buildCallCacheKey(declaration, scope);
		synchronized (callCacheLock) {
			List<P3MethodCallIndex.MethodCallResult> cached =
					callCache.get(cacheKey);
			if (cached != null) {
				return cached;
			}
		}

		List<P3MethodCallIndex.MethodCallResult> computed =
				findCallsUncached(declaration, scope);
		List<P3MethodCallIndex.MethodCallResult> immutable =
				List.copyOf(computed);
		synchronized (callCacheLock) {
			List<P3MethodCallIndex.MethodCallResult> existing =
					callCache.putIfAbsent(cacheKey, immutable);
			return existing != null ? existing : immutable;
		}
	}

	private @NotNull List<P3MethodCallIndex.MethodCallResult> findCallsUncached(
			@NotNull P3MethodDeclaration declaration,
			@NotNull GlobalSearchScope scope
	) {
		P3MethodCallIndex callIndex = P3MethodCallIndex.getInstance(project);
		List<P3MethodCallIndex.MethodCallResult> allCalls =
				callIndex.findByName(declaration.getName(), scope);
		if (allCalls.isEmpty()) {
			return List.of();
		}

		LinkedHashSet<VirtualFile> candidateFiles = new LinkedHashSet<>();
		for (P3MethodCallIndex.MethodCallResult call : allCalls) {
			ProgressManager.checkCanceled();
			candidateFiles.add(call.file);
		}
		List<VirtualFile> visibleFiles =
				P3ScopeContext.filterFilesThatCanSeeMethod(
						project,
						declaration.getFile(),
						declaration.getOwnerClass(),
						new ArrayList<>(candidateFiles)
				);
		if (visibleFiles.isEmpty()) {
			return List.of();
		}

		Set<VirtualFile> visibleFileSet = Set.copyOf(visibleFiles);
		List<P3MethodCallIndex.MethodCallResult> visibleCalls =
				new ArrayList<>();
		for (P3MethodCallIndex.MethodCallResult call : allCalls) {
			ProgressManager.checkCanceled();
			if (visibleFileSet.contains(call.file)) {
				visibleCalls.add(call);
			}
		}
		List<P3MethodCallIndex.MethodCallResult> resolutionCandidates =
				callIndex.filterResolutionCandidates(
						declaration.getOwnerClass(),
						visibleCalls
				);
		if (resolutionCandidates.isEmpty()) {
			return List.of();
		}
		P3VariableIndex variableIndex =
				P3VariableIndex.getInstance(project);
		List<P3MethodCallIndex.MethodCallResult> matchingCalls =
				variableIndex.withSharedResolveCache(() ->
						resolveExactCalls(
								declaration,
								resolutionCandidates,
								variableIndex
						)
				);
		Map<VirtualFile, Integer> fileOrder =
				new HashMap<>(visibleFiles.size());
		for (int i = 0; i < visibleFiles.size(); i++) {
			fileOrder.putIfAbsent(visibleFiles.get(i), i);
		}
		matchingCalls.sort((left, right) -> {
			int fileCompare = Integer.compare(
					fileOrder.getOrDefault(
							left.file,
							Integer.MAX_VALUE
					),
					fileOrder.getOrDefault(
							right.file,
							Integer.MAX_VALUE
					)
			);
			return fileCompare != 0
					? fileCompare
					: Integer.compare(
							left.callInfo.offset,
							right.callInfo.offset
					);
		});
		return matchingCalls;
	}

	private @NotNull CallCacheKey buildCallCacheKey(
			@NotNull P3MethodDeclaration declaration,
			@NotNull GlobalSearchScope scope
	) {
		FileBasedIndex index = FileBasedIndex.getInstance();
		Parser3ProjectSettings settings =
				Parser3ProjectSettings.getInstance(project);
		return new CallCacheKey(
				declaration.getName(),
				declaration.getFile(),
				declaration.getOffset(),
				declaration.getOwnerClass(),
				scope,
				settings.getMethodCompletionMode(),
				Objects.toString(settings.getDocumentRootPath(), ""),
				Objects.toString(settings.getMainAutoPath(), ""),
				index.getIndexModificationStamp(
						P3ProjectFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3MethodFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3MethodCallFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3ClassFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3UseFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3VariableFileIndex.NAME,
						project
				),
				index.getIndexModificationStamp(
						P3OperationFileIndex.NAME,
						project
				),
				PsiModificationTracker.getInstance(project)
						.forLanguage(Parser3Language.INSTANCE)
						.getModificationCount(),
				ProjectRootModificationTracker.getInstance(project)
						.getModificationCount()
		);
	}

	private @NotNull List<P3MethodCallIndex.MethodCallResult> resolveExactCalls(
			@NotNull P3MethodDeclaration declaration,
			@NotNull List<P3MethodCallIndex.MethodCallResult> candidates,
			@NotNull P3VariableIndex variableIndex
	) {
		List<P3MethodCallIndex.MethodCallResult> result = new ArrayList<>();
		for (P3MethodCallIndex.MethodCallResult candidate : candidates) {
			ProgressManager.checkCanceled();
			P3ScopeContext scopeContext = new P3ScopeContext(
					project,
					candidate.file,
					candidate.callInfo.offset
			);
			variableIndex.cacheScopeContextForRequest(scopeContext);
			List<P3MethodDeclaration> resolvedDeclarations =
					P3MethodCallResolver.resolveIndexedDeclarations(
							project,
							candidate.file,
							declaration.getName(),
							candidate.callInfo,
							scopeContext
					);
			for (P3MethodDeclaration resolved : resolvedDeclarations) {
				if (isSameDeclaration(declaration, resolved)) {
					result.add(candidate);
					break;
				}
			}
		}
		return result;
	}

	private static boolean isSameDeclaration(
			@NotNull P3MethodDeclaration expected,
			@NotNull P3MethodDeclaration actual
	) {
		return expected.getFile().equals(actual.getFile())
				&& expected.getOffset() == actual.getOffset();
	}

	/**
	 * Возвращает точные диапазоны имён вызванного метода.
	 */
	public @NotNull List<MethodUsage> findUsages(
			@NotNull P3MethodDeclaration declaration,
			@NotNull GlobalSearchScope scope
	) {
		List<P3MethodCallIndex.MethodCallResult> calls = findCalls(
				declaration,
				scope
		);
		if (calls.isEmpty()) {
			return List.of();
		}

		Map<VirtualFile, String> fileTexts = new HashMap<>();
		List<MethodUsage> result = new ArrayList<>(calls.size());
		for (P3MethodCallIndex.MethodCallResult call : calls) {
			ProgressManager.checkCanceled();
			if (call.callInfo.isInComment) {
				continue;
			}
			String text = fileTexts.computeIfAbsent(
					call.file,
					Parser3FileTextUtils::readTextForEditorOffsets
			);
			if (text == null) {
				continue;
			}
			TextRange range = findMethodNameRange(
					text,
					call.callInfo.offset,
					declaration.getName()
			);
			if (range != null) {
				result.add(new MethodUsage(call.file, range));
			}
		}
		return result;
	}

	private static @Nullable TextRange findMethodNameRange(
			@NotNull CharSequence text,
			int callOffset,
			@NotNull String methodName
	) {
		if (callOffset < 0 || callOffset >= text.length()) {
			return null;
		}
		int bracketOffset = callOffset;
		int searchEnd = Math.min(
				text.length(),
				callOffset + MAX_CALL_HEADER_LENGTH
		);
		while (bracketOffset < searchEnd) {
			char ch = text.charAt(bracketOffset);
			if (ch == '[' || ch == '(' || ch == '{') {
				break;
			}
			bracketOffset++;
		}
		if (bracketOffset >= searchEnd) {
			return null;
		}
		int nameOffset = findLastNameOffset(
				text,
				methodName,
				callOffset,
				bracketOffset
		);
		if (nameOffset < callOffset
				|| nameOffset + methodName.length() > bracketOffset) {
			return null;
		}
		return TextRange.from(nameOffset, methodName.length());
	}

	private static int findLastNameOffset(
			@NotNull CharSequence text,
			@NotNull String methodName,
			int startOffset,
			int endOffset
	) {
		for (int candidate = endOffset - methodName.length();
				candidate >= startOffset;
				candidate--) {
			boolean matches = true;
			for (int i = 0; i < methodName.length(); i++) {
				if (text.charAt(candidate + i) != methodName.charAt(i)) {
					matches = false;
					break;
				}
			}
			if (matches) {
				return candidate;
			}
		}
		return -1;
	}

	private static boolean isMethodNameOffset(
			@NotNull CharSequence text,
			int offset,
			@NotNull String methodName
	) {
		int callOffset = offset;
		while (callOffset >= 0) {
			char ch = text.charAt(callOffset);
			if (ch == '^') {
				break;
			}
			if (ch == '\n' || ch == '\r' || ch == ';') {
				return false;
			}
			callOffset--;
		}
		if (callOffset < 0) {
			return false;
		}
		TextRange range = findMethodNameRange(
				text,
				callOffset,
				methodName
		);
		return range != null
				&& offset >= range.getStartOffset()
				&& offset < range.getEndOffset();
	}

	public static final class MethodUsage {
		private final @NotNull VirtualFile file;
		private final @NotNull TextRange range;

		private MethodUsage(
				@NotNull VirtualFile file,
				@NotNull TextRange range
		) {
			this.file = file;
			this.range = range;
		}

		public @NotNull VirtualFile getFile() {
			return file;
		}

		public @NotNull TextRange getRange() {
			return range;
		}
	}

	private record CallCacheKey(
			@NotNull String methodName,
			@NotNull VirtualFile declarationFile,
			int declarationOffset,
			@Nullable String ownerClass,
			@NotNull GlobalSearchScope scope,
			@NotNull Parser3ProjectSettings.MethodCompletionMode mode,
			@NotNull String documentRootPath,
			@NotNull String mainAutoPath,
			long projectFileIndexStamp,
			long methodIndexStamp,
			long methodCallIndexStamp,
			long classIndexStamp,
			long useIndexStamp,
			long variableIndexStamp,
			long operationIndexStamp,
			long parser3PsiStamp,
			long projectRootStamp
	) {
	}
}
