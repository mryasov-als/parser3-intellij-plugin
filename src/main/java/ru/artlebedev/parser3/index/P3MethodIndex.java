package ru.artlebedev.parser3.index;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.model.P3MethodParameter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * Сервис для поиска объявлений методов в Parser3 файлах.
 */
@Service(Service.Level.PROJECT)
public final class P3MethodIndex {

	private final Project project;
	@SuppressWarnings("unused")
	private final PsiManager psiManager;

	public P3MethodIndex(@NotNull Project project) {
		this.project = project;
		this.psiManager = PsiManager.getInstance(project);
	}

	public static P3MethodIndex getInstance(@NotNull Project project) {
		return project.getService(P3MethodIndex.class);
	}

	public @NotNull List<P3MethodDeclaration> findByName(@NotNull String name) {
		List<P3MethodDeclaration> result = new ArrayList<>();
		FileBasedIndex index = FileBasedIndex.getInstance();
		GlobalSearchScope scope = P3IndexMaintenance.getParser3IndexScope(project);

		P3CompletionPerfLog.recordIndexAccess("getContainingFiles", "parser3.methods");
		Collection<VirtualFile> files = index.getContainingFiles(P3MethodFileIndex.NAME, name, scope);
		for (VirtualFile file : files) {
			P3CompletionPerfLog.recordFilesScanned("methodFindByName", 1);
			if (!file.isValid()) continue;
			result.addAll(findInFileByName(file, name));
		}

		return result;
	}

	public @NotNull List<P3MethodDeclaration> findInFile(@NotNull VirtualFile file) {
		P3CompletionSymbolCache symbolCache =
				project.getServiceIfCreated(P3CompletionSymbolCache.class);
		List<P3CompletionSymbolCache.MethodDescriptor> cached = symbolCache == null
				? null
				: symbolCache.getReadyFileMethods(file);
		if (cached != null) {
			ArrayList<P3MethodDeclaration> result = new ArrayList<>(cached.size());
			for (P3CompletionSymbolCache.MethodDescriptor descriptor : cached) {
				result.add(createDeclaration(descriptor));
			}
			return List.copyOf(result);
		}
		P3CompletionPerfLog.recordFilesScanned("classMethodFindInFile", 1);
		List<P3MethodDeclaration> result = new ArrayList<>();
		FileBasedIndex index = FileBasedIndex.getInstance();
		P3CompletionPerfLog.recordIndexAccess("getFileData", "parser3.methods");
		var fileData = index.getFileData(P3MethodFileIndex.NAME, file, project);

		for (var entry : fileData.entrySet()) {
			String methodName = entry.getKey();
			for (P3MethodFileIndex.MethodInfo info : entry.getValue()) {
				result.add(createDeclaration(methodName, file, info));
			}
		}

		return result;
	}

	@NotNull List<P3MethodDeclaration> findInFileByName(@NotNull VirtualFile file, @NotNull String name) {
		List<P3MethodDeclaration> result = new ArrayList<>();
		FileBasedIndex index = FileBasedIndex.getInstance();
		P3CompletionPerfLog.recordIndexAccess("getFileData", "parser3.methods");
		List<P3MethodFileIndex.MethodInfo> infos = index.getFileData(P3MethodFileIndex.NAME, file, project).get(name);

		if (infos != null) {
			for (P3MethodFileIndex.MethodInfo info : infos) {
				result.add(createDeclaration(name, file, info));
			}
		}

		return result;
	}

	@NotNull P3MethodDeclaration createDeclaration(
			@NotNull String name,
			@NotNull VirtualFile file,
			@NotNull P3MethodFileIndex.MethodInfo info
	) {
		List<P3MethodParameter> docParams = new ArrayList<>();
		for (P3MethodFileIndex.DocParam param : info.docParams) {
			docParams.add(new P3MethodParameter(param.name, param.type, param.description, false));
		}

		P3MethodParameter docResult = null;
		if (info.docResult != null) {
			docResult = new P3MethodParameter(
					info.docResult.name,
					info.docResult.type,
					info.docResult.description,
					true
			);
		}

		return new P3MethodDeclaration(
				name,
				file,
				info.offset,
				null,
				info.ownerClass,
				info.parameterNames,
				info.docText,
				docParams,
				docResult,
				info.inferredResult,
				info.isGetter,
				info.callType
		);
	}

	@NotNull P3MethodDeclaration createDeclaration(
			@NotNull P3CompletionSymbolCache.MethodDescriptor descriptor
	) {
		int effectiveOffset = P3CompletionSymbolCache.getInstance(project)
				.getEffectiveMethodOffset(descriptor);
		P3MethodDeclaration declaration = createDeclaration(
				descriptor.name, descriptor.file, descriptor.info);
		if (declaration.getOffset() == effectiveOffset) {
			return declaration;
		}
		return new P3MethodDeclaration(
				declaration.getName(),
				declaration.getFile(),
				effectiveOffset,
				null,
				declaration.getOwnerClass(),
				declaration.getParameterNames(),
				declaration.getDocText(),
				declaration.getDocParameters(),
				declaration.getDocResult(),
				declaration.getInferredResult(),
				declaration.isGetter(),
				declaration.getCallType());
	}

	/**
	 * Возвращает готовый каталог MAIN-методов без чтения индекса в completion request.
	 * До готовности точного снимка текущий completion request отменяется и перезапускается.
	 */
	public @NotNull List<P3CompletionSymbolCache.MethodDescriptor> getCachedMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject
	) {
		return P3CompletionSymbolCache.getInstance(project)
				.getMainMethods(methodSearchFiles, allProject);
	}

	public @NotNull List<P3CompletionSymbolCache.MethodDescriptor> getCachedMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		return getCachedMainMethods(
				methodSearchFiles, allProject, null, prefix, nameMatcher);
	}

	public @NotNull List<P3CompletionSymbolCache.MethodDescriptor> getCachedMainMethods(
			@NotNull List<VirtualFile> methodSearchFiles,
			boolean allProject,
			@Nullable VirtualFile priorityFile,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		return P3CompletionSymbolCache.getInstance(project)
				.getMainMethodsForCompletion(
						methodSearchFiles, allProject, priorityFile, prefix, nameMatcher);
	}

	public boolean hasCachedGetterNamePrefix(@NotNull String prefix) {
		return P3CompletionSymbolCache.getInstance(project).hasGetterNamePrefix(prefix);
	}

	public @NotNull List<P3MethodDeclaration> getCachedClassGetterMethods(
			@NotNull String className,
			@NotNull List<VirtualFile> classSearchFiles
	) {
		List<P3CompletionSymbolCache.MethodDescriptor> cached =
				P3CompletionSymbolCache.getInstance(project)
						.getClassGetterMethods(className, classSearchFiles);
		ArrayList<P3MethodDeclaration> result = new ArrayList<>(cached.size());
		for (P3CompletionSymbolCache.MethodDescriptor descriptor : cached) {
			result.add(createDeclaration(descriptor));
		}
		return List.copyOf(result);
	}

	public @Nullable P3MethodDeclaration findLastInFiles(
			@NotNull String name,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3MethodDeclaration last = null;
		for (VirtualFile file : visibleFiles) {
			if (!file.isValid()) continue;
			List<P3MethodDeclaration> fileDecls = findInFileByName(file, name);
			for (P3MethodDeclaration decl : fileDecls) {
				last = decl;
			}
		}
		return last;
	}

	public @NotNull List<P3MethodDeclaration> findInFiles(
			@NotNull String name,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3CompletionSymbolCache symbolCache =
				project.getServiceIfCreated(P3CompletionSymbolCache.class);
		List<P3CompletionSymbolCache.MethodDescriptor> cached = symbolCache == null
				? null
				: symbolCache.getReadyMethodDeclarations(name, visibleFiles);
		if (cached != null) {
			ArrayList<P3MethodDeclaration> result = new ArrayList<>(cached.size());
			for (P3CompletionSymbolCache.MethodDescriptor descriptor : cached) {
				result.add(createDeclaration(descriptor));
			}
			return List.copyOf(result);
		}
		List<P3MethodDeclaration> result = new ArrayList<>();
		for (VirtualFile file : visibleFiles) {
			if (!file.isValid()) continue;
			result.addAll(findInFileByName(file, name));
		}
		return result;
	}

	/**
	 * Проверяет наличие MAIN-метода одним scoped index query. Это сохраняет
	 * точную область файлов и не запускает getFileData отдельно для каждого файла.
	 */
	public boolean hasTopLevelMethodInFiles(
			@NotNull String name,
			@NotNull List<VirtualFile> visibleFiles
	) {
		if (visibleFiles.isEmpty()) return false;
		P3CompletionSymbolCache symbolCache =
				project.getServiceIfCreated(P3CompletionSymbolCache.class);
		List<P3CompletionSymbolCache.MethodDescriptor> cached = symbolCache == null
				? null
				: symbolCache.getReadyMethodDeclarations(name, visibleFiles);
		if (cached != null) {
			for (P3CompletionSymbolCache.MethodDescriptor descriptor : cached) {
				if (isTopLevelMethod(descriptor.info)) return true;
			}
		}
		AtomicBoolean found = new AtomicBoolean();
		P3CompletionPerfLog.recordIndexAccess(
				"processValuesAutouse", "parser3.methods");
		FileBasedIndex.getInstance().processValues(
				P3MethodFileIndex.NAME,
				name,
				null,
				(file, infos) -> {
					for (P3MethodFileIndex.MethodInfo info : infos) {
						if (isTopLevelMethod(info)) {
							found.set(true);
							return false;
						}
					}
					return true;
				},
				GlobalSearchScope.filesScope(project, visibleFiles));
		return found.get();
	}

	private static boolean isTopLevelMethod(
			@NotNull P3MethodFileIndex.MethodInfo info
	) {
		return info.ownerClass == null || "MAIN".equals(info.ownerClass);
	}

	public @NotNull Collection<String> getAllMethodNames() {
		List<String> names = new ArrayList<>();
		P3CompletionPerfLog.recordIndexAccess("processAllKeys", "parser3.methods");
		FileBasedIndex.getInstance().processAllKeys(
				P3MethodFileIndex.NAME,
				name -> {
					names.add(name);
					return true;
				},
				project
		);
		return names;
	}

	public @NotNull Collection<String> getMethodNamesInFiles(@NotNull List<VirtualFile> files) {
		List<String> names = new ArrayList<>();
		FileBasedIndex index = FileBasedIndex.getInstance();

		for (VirtualFile file : files) {
			P3CompletionPerfLog.recordFilesScanned("methodNamesInFiles", 1);
			if (!file.isValid()) continue;
			P3CompletionPerfLog.recordIndexAccess("getFileData", "parser3.methods");
			var fileData = index.getFileData(P3MethodFileIndex.NAME, file, project);
			names.addAll(fileData.keySet());
		}

		return names;
	}
}
