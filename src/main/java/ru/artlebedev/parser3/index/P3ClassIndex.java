package ru.artlebedev.parser3.index;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.indexing.FileBasedIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.utils.Parser3FileTextUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Сервис для поиска объявлений классов в Parser3 файлах.
 *
 * Использует FileBasedIndex для быстрого поиска.
 * Индекс автоматически обновляется при изменении файлов.
 */
@Service(Service.Level.PROJECT)
public final class P3ClassIndex {

	private static final Logger LOG = Logger.getInstance(P3ClassIndex.class);

	private final Project project;
	private final PsiManager psiManager;
	private final ThreadLocal<Map<String, List<P3ClassDeclaration>>> requestClassDeclarations = new ThreadLocal<>();
	private final Map<VirtualFile, ClassFileSnapshot> classFileSnapshots = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<VirtualFile, ClassFileSnapshot> entry) {
			return size() > 1024;
		}
	};

	private record ClassFileRevision(long fileStamp, long documentStamp, boolean unsaved) {
	}

	private record ClassFileSnapshot(ClassFileRevision revision, Map<String, List<P3ClassFileIndex.ClassInfo>> data) {
	}

	private static @NotNull ClassFileRevision classFileRevision(@NotNull VirtualFile file) {
		FileDocumentManager manager = FileDocumentManager.getInstance();
		Document document = manager.getCachedDocument(file);
		return new ClassFileRevision(file.getModificationStamp(),
				document != null ? document.getModificationStamp() : -1L,
				document != null && manager.isDocumentUnsaved(document));
	}

	public P3ClassIndex(@NotNull Project project) {
		this.project = project;
		this.psiManager = PsiManager.getInstance(project);
	}

	public static P3ClassIndex getInstance(@NotNull Project project) {
		return project.getService(P3ClassIndex.class);
	}

	/** Объединяет повторные запросы классов внутри одного неизменного запроса resolver-а. */
	<T> T withRequestClassCache(@NotNull Supplier<T> supplier) {
		if (requestClassDeclarations.get() != null) return supplier.get();
		requestClassDeclarations.set(new java.util.HashMap<>());
		try {
			return supplier.get();
		} finally {
			requestClassDeclarations.remove();
		}
	}

	/**
	 * Находит все объявления класса по имени.
	 */
	public @NotNull List<P3ClassDeclaration> findByName(@NotNull String name) {
		Map<String, List<P3ClassDeclaration>> requestCache = requestClassDeclarations.get();
		List<P3ClassDeclaration> cached = requestCache != null ? requestCache.get(name) : null;
		if (cached != null) {
			P3CompletionPerfLog.recordCache("classNameQuery", "requestHit");
			return new ArrayList<>(cached);
		}
		List<P3ClassDeclaration> result = new ArrayList<>();
		GlobalSearchScope scope = P3IndexMaintenance.getParser3IndexScope(project);

		// Получаем все файлы, содержащие этот класс
		Collection<VirtualFile> files = safeGetContainingFiles(name, scope);

		for (VirtualFile file : files) {
			P3CompletionPerfLog.recordFilesScanned("classFindByName", 1);
			if (!file.isValid()) continue;
			result.addAll(findInFileByName(file, name));
		}

		if (requestCache != null) requestCache.put(name, List.copyOf(result));
		return result;
	}

	/**
	 * Возвращает все классы в проекте.
	 * ОПТИМИЗИРОВАНО: один проход по файлам, кеширование методов.
	 */
	public @NotNull List<P3ClassDeclaration> getAllClasses() {
		List<P3ClassDeclaration> result = new ArrayList<>();

		// Проверяем что не в dumb mode
		com.intellij.openapi.project.DumbService dumbService = com.intellij.openapi.project.DumbService.getInstance(project);
		if (dumbService.isDumb()) {
			return result;
		}

		// Получаем все файлы проекта
		List<VirtualFile> allFiles = P3ScopeContext.getAllProjectFiles(project);

		// Один проход по файлам
		for (VirtualFile file : allFiles) {
			P3CompletionPerfLog.recordFilesScanned("allClasses", 1);
			if (!file.isValid()) continue;

			// Получаем данные классов для файла
			java.util.Map<String, List<P3ClassFileIndex.ClassInfo>> classData =
					safeGetClassFileData(file);

			if (classData.isEmpty()) continue;

			// Получаем данные методов для файла ОДИН РАЗ (кеш для этого файла)
			java.util.Map<String, List<P3MethodFileIndex.MethodInfo>> methodData =
					safeGetMethodFileData(file);

			// Создаём классы с методами
			for (java.util.Map.Entry<String, List<P3ClassFileIndex.ClassInfo>> entry : classData.entrySet()) {
				String className = entry.getKey();
				for (P3ClassFileIndex.ClassInfo info : entry.getValue()) {
					// Собираем методы в диапазоне класса из уже загруженных данных
					List<P3MethodDeclaration> methods = extractMethodsInRange(
							file, methodData, info.startOffset, info.endOffset);

					result.add(new P3ClassDeclaration(
							className,
							file,
							info.startOffset,
							info.endOffset,
							info.baseClassName,
							info.options,
							methods,
							"MAIN".equals(className),
							null  // Не загружаем PsiElement — это дорого и не нужно для автокомплита
					));
				}
			}
		}

		return result;
	}

	/**
	 * Возвращает лёгкие объявления классов из общего completion-каталога.
	 * До готовности точного снимка текущий completion request отменяется и перезапускается.
	 */
	public @NotNull List<P3CompletionSymbolCache.ClassDescriptor> getCachedCompletionClasses(
			@NotNull List<VirtualFile> classSearchFiles,
			boolean allProject
	) {
		return P3CompletionSymbolCache.getInstance(project)
				.getClasses(classSearchFiles, allProject);
	}

	public @NotNull List<P3CompletionSymbolCache.ClassDescriptor> getCachedCompletionClasses(
			@NotNull List<VirtualFile> classSearchFiles,
			boolean allProject,
			@NotNull String prefix,
			@NotNull Predicate<String> nameMatcher
	) {
		return P3CompletionSymbolCache.getInstance(project)
				.getClassesForCompletion(
						classSearchFiles, allProject, prefix, nameMatcher);
	}

	public boolean hasCachedCompletionClassNamePrefix(@NotNull String prefix) {
		return P3CompletionSymbolCache.getInstance(project).hasClassNamePrefix(prefix);
	}

	/**
	 * Консервативно проверяет, может ли в проекте существовать пользовательский класс
	 * с точным именем. Готовый каталог даёт точный ответ, холодное состояние использует
	 * лёгкий индекс префиксов и допускает только ложноположительный результат.
	 */
	public boolean mayHaveCompletionClassName(@NotNull String className) {
		P3CompletionSymbolCache symbolCache = P3CompletionSymbolCache.getInstance(project);
		Collection<String> readyNames = symbolCache.getAllClassNames();
		if (!readyNames.isEmpty()) {
			return readyNames.contains(className);
		}
		return symbolCache.hasClassNamePrefix(className);
	}

	public @NotNull P3ClassDeclaration createDeclaration(
			@NotNull P3CompletionSymbolCache.ClassDescriptor descriptor
	) {
		P3CompletionSymbolCache.ClassRange range = P3CompletionSymbolCache.getInstance(project)
				.getEffectiveClassRange(descriptor);
		ArrayList<P3MethodDeclaration> methods = new ArrayList<>(descriptor.methods.size());
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		for (P3CompletionSymbolCache.MethodDescriptor method : descriptor.methods) {
			methods.add(methodIndex.createDeclaration(method));
		}
		return new P3ClassDeclaration(
				descriptor.name,
				descriptor.file,
				range.startOffset,
				range.endOffset,
				descriptor.info.baseClassName,
				descriptor.info.options,
				methods,
				"MAIN".equals(descriptor.name),
				null);
	}

	/**
	 * Извлекает методы в диапазоне из уже загруженных данных индекса.
	 * Не делает дополнительных запросов к индексу.
	 */
	private @NotNull List<P3MethodDeclaration> extractMethodsInRange(
			@NotNull VirtualFile file,
			@NotNull java.util.Map<String, List<P3MethodFileIndex.MethodInfo>> methodData,
			int startOffset,
			int endOffset
	) {
		List<P3MethodDeclaration> result = new ArrayList<>();

		for (java.util.Map.Entry<String, List<P3MethodFileIndex.MethodInfo>> entry : methodData.entrySet()) {
			String methodName = entry.getKey();
			for (P3MethodFileIndex.MethodInfo info : entry.getValue()) {
				if (info.offset >= startOffset && info.offset < endOffset) {
					// Конвертируем DocParam в P3MethodParameter
					List<ru.artlebedev.parser3.model.P3MethodParameter> docParams = new ArrayList<>();
					for (P3MethodFileIndex.DocParam dp : info.docParams) {
						docParams.add(new ru.artlebedev.parser3.model.P3MethodParameter(
								dp.name, dp.type, dp.description, false));
					}

					ru.artlebedev.parser3.model.P3MethodParameter docResult = null;
					if (info.docResult != null) {
						docResult = new ru.artlebedev.parser3.model.P3MethodParameter(
								info.docResult.name,
								info.docResult.type,
								info.docResult.description,
								true);
					}

					result.add(new P3MethodDeclaration(
							methodName,
							file,
							info.offset,
							null,  // Не загружаем PsiElement
							info.parameterNames,
							info.docText,
							docParams,
							docResult,
							info.inferredResult,
							info.isGetter,
							info.callType
					));
				}
			}
		}

		return result;
	}

	/**
	 * Находит все объявления классов в конкретном файле.
	 */
	public @NotNull List<P3ClassDeclaration> findInFile(@NotNull VirtualFile file) {
		List<P3ClassDeclaration> result = new ArrayList<>();

		// Получаем все данные для этого файла напрямую
		java.util.Map<String, List<P3ClassFileIndex.ClassInfo>> fileData =
				safeGetClassFileData(file);

		for (java.util.Map.Entry<String, List<P3ClassFileIndex.ClassInfo>> entry : fileData.entrySet()) {
			String className = entry.getKey();
			for (P3ClassFileIndex.ClassInfo info : entry.getValue()) {
				result.add(createClassDeclaration(file, className, info));
			}
		}

		return result;
	}

	/**
	 * Находит объявления конкретного класса в файле.
	 */
	private @NotNull List<P3ClassDeclaration> findInFileByName(@NotNull VirtualFile file, @NotNull String name) {
		List<P3ClassDeclaration> result = new ArrayList<>();

		List<P3ClassFileIndex.ClassInfo> infos = safeGetClassFileData(file).get(name);

		if (infos != null) {
			for (P3ClassFileIndex.ClassInfo info : infos) {
				result.add(createClassDeclaration(file, name, info));
			}
		}

		return result;
	}

	/**
	 * Создаёт P3ClassDeclaration из данных индекса.
	 * PSI element НЕ загружается — он нужен только для навигации и будет загружен лениво.
	 */
	private @NotNull P3ClassDeclaration createClassDeclaration(
			@NotNull VirtualFile file,
			@NotNull String className,
			@NotNull P3ClassFileIndex.ClassInfo info
	) {
		return P3ClassDeclaration.withLazyMethods(
				className,
				file,
				info.startOffset,
				info.endOffset,
				info.baseClassName,
				info.options,
				() -> getMethodsInRange(file, info.startOffset, info.endOffset),
				"MAIN".equals(className)
		);
	}

	/**
	 * Получает методы в заданном диапазоне offset.
	 * PSI element НЕ загружается — передаётся null, будет загружен лениво при навигации.
	 */
	private @Nullable List<P3MethodDeclaration> getMethodsInRange(
			@NotNull VirtualFile file,
			int startOffset,
			int endOffset
	) {
		List<P3MethodDeclaration> result = new ArrayList<>();

		// Убеждаемся что индекс актуален
		com.intellij.openapi.project.DumbService dumbService = com.intellij.openapi.project.DumbService.getInstance(project);
		if (dumbService.isDumb()) {
			return null;
		}

		// Получаем все данные для этого файла напрямую
		java.util.Map<String, List<P3MethodFileIndex.MethodInfo>> fileData =
				safeGetMethodFileData(file);


		for (java.util.Map.Entry<String, List<P3MethodFileIndex.MethodInfo>> entry : fileData.entrySet()) {
			String methodName = entry.getKey();
			for (P3MethodFileIndex.MethodInfo info : entry.getValue()) {
				if (info.offset >= startOffset && info.offset < endOffset) {
					// Конвертируем DocParam в P3MethodParameter
					List<ru.artlebedev.parser3.model.P3MethodParameter> docParams = new ArrayList<>();
					for (P3MethodFileIndex.DocParam dp : info.docParams) {
						docParams.add(new ru.artlebedev.parser3.model.P3MethodParameter(
								dp.name, dp.type, dp.description, false));
					}

					ru.artlebedev.parser3.model.P3MethodParameter docResult = null;
					if (info.docResult != null) {
						docResult = new ru.artlebedev.parser3.model.P3MethodParameter(
								info.docResult.name,
								info.docResult.type,
								info.docResult.description,
								true);
					}

					result.add(new P3MethodDeclaration(
							methodName,
							file,
							info.offset,
							null, // PSI загружается лениво при навигации
							info.parameterNames,
							info.docText,
							docParams,
							docResult,
							info.inferredResult,
							info.isGetter,
							info.callType
					));
				}
			}
		}

		return result;
	}

	/**
	 * Находит ПОСЛЕДНЕЕ (актуальное) объявление класса в видимых файлах.
	 * В Parser3 классы переопределяются - берётся последний по порядку видимости.
	 *
	 * @param name имя класса
	 * @param visibleFiles список видимых файлов В ПОРЯДКЕ ПРИОРИТЕТА
	 * @return последнее объявление или null
	 */
	public @Nullable P3ClassDeclaration findLastInFiles(
			@NotNull String name,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ClassDeclaration last = null;

		// Идём по файлам в порядке приоритета
		// Последний файл с этим классом "выигрывает"
		for (VirtualFile file : visibleFiles) {
			if (!file.isValid()) continue;

			List<P3ClassDeclaration> fileDecls = findInFileByName(file, name);
			for (P3ClassDeclaration decl : fileDecls) {
				last = decl; // Перезаписываем - последний выигрывает
			}
		}

		return last;
	}

	/**
	 * Находит ВСЕ объявления в видимых файлах.
	 */
	public @NotNull List<P3ClassDeclaration> findInFiles(
			@NotNull String name,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3CompletionSymbolCache symbolCache =
				project.getServiceIfCreated(P3CompletionSymbolCache.class);
		List<P3CompletionSymbolCache.ClassDescriptor> cached = symbolCache == null
				? null
				: symbolCache.getReadyClassDeclarations(name, visibleFiles);
		if (cached != null) {
			ArrayList<P3ClassDeclaration> result = new ArrayList<>(cached.size());
			for (P3CompletionSymbolCache.ClassDescriptor descriptor : cached) {
				result.add(createDeclaration(descriptor));
			}
			return List.copyOf(result);
		}
		List<P3ClassDeclaration> result = new ArrayList<>();

		for (VirtualFile file : visibleFiles) {
			P3CompletionPerfLog.recordFilesScanned("classFindInFiles", 1);
			if (!file.isValid()) continue;
			result.addAll(findInFileByName(file, name));
		}

		return result;
	}

	/**
	 * Находит класс, содержащий данный offset в файле.
	 * Используется для определения контекста (в каком классе находится курсор).
	 *
	 * @param file файл
	 * @param offset позиция в файле
	 * @return класс или null если offset вне всех классов
	 */
	public @Nullable P3ClassDeclaration findClassAtOffset(@NotNull VirtualFile file, int offset) {
		java.util.Map<String, List<P3ClassFileIndex.ClassInfo>> fileData = safeGetClassFileData(file);
		for (java.util.Map.Entry<String, List<P3ClassFileIndex.ClassInfo>> entry : fileData.entrySet()) {
			String className = entry.getKey();
			for (P3ClassFileIndex.ClassInfo info : entry.getValue()) {
				if (offset >= info.startOffset && offset <= info.endOffset) {
					return createClassDeclaration(file, className, info);
				}
			}
		}

		return null;
	}

	/**
	 * Возвращает все имена классов в проекте.
	 * Полезно для автодополнения. Имена берутся из готового immutable-каталога,
	 * поэтому метод не запускает processAllKeys в горячем пути.
	 */
	public @NotNull Collection<String> getAllClassNames() {
		return P3CompletionSymbolCache.getInstance(project).getAllClassNames();
	}

	private @NotNull Collection<VirtualFile> safeGetContainingFiles(
			@NotNull String className,
			@NotNull GlobalSearchScope scope
	) {
		try {
			P3CompletionSymbolCache symbolCache = project.getServiceIfCreated(P3CompletionSymbolCache.class);
			List<P3CompletionSymbolCache.ClassDescriptor> ready = symbolCache != null
					? symbolCache.getReadyClassDeclarations(className) : null;
			if (ready != null) {
				java.util.LinkedHashSet<VirtualFile> files = new java.util.LinkedHashSet<>();
				for (P3CompletionSymbolCache.ClassDescriptor descriptor : ready) {
					if (descriptor.file.isValid() && scope.contains(descriptor.file)) files.add(descriptor.file);
				}
				P3CompletionPerfLog.recordCache("classNameQuery", "catalogHit");
				return files;
			}
			P3CompletionPerfLog.recordIndexAccess("getContainingFiles", "parser3.classes");
			return FileBasedIndex.getInstance().getContainingFiles(P3ClassFileIndex.NAME, className, scope);
		} catch (RuntimeException e) {
			if (e instanceof com.intellij.openapi.progress.ProcessCanceledException) {
				throw e;
			}
			if (e instanceof com.intellij.ide.startup.ServiceNotReadyException) {
				return java.util.Collections.emptyList();
			}
			logIndexAccessFailure("getContainingFiles(" + className + ")", e);
			return java.util.Collections.emptyList();
		}
	}

	private @NotNull java.util.Map<String, List<P3ClassFileIndex.ClassInfo>> safeGetClassFileData(
			@NotNull VirtualFile file
	) {
		try {
			if (!file.isValid() || !ru.artlebedev.parser3.utils.Parser3FileUtils.isParser3File(file)) return Map.of();
			ClassFileRevision revision = classFileRevision(file);
			synchronized (classFileSnapshots) {
				ClassFileSnapshot cached = classFileSnapshots.get(file);
				if (cached != null && cached.revision.equals(revision)) {
					P3CompletionPerfLog.recordCache("classFileFacts", "hit");
					return cached.data;
				}
			}
			String text = Parser3FileTextUtils.readTextForEditorOffsets(file);
			if (text == null) return Map.of();
			Map<String, List<P3ClassFileIndex.ClassInfo>> data = P3ClassFileIndex.indexText(text);
			if (!classFileRevision(file).equals(revision)) throw new com.intellij.openapi.progress.ProcessCanceledException();
			synchronized (classFileSnapshots) {
				classFileSnapshots.put(file, new ClassFileSnapshot(revision, data));
			}
			P3CompletionPerfLog.recordCache("classFileFacts", "miss");
			return data;
		} catch (RuntimeException e) {
			if (e instanceof com.intellij.openapi.progress.ProcessCanceledException) {
				throw e;
			}
			if (e instanceof com.intellij.ide.startup.ServiceNotReadyException) {
				return java.util.Collections.emptyMap();
			}
			logIndexAccessFailure("getFileData(parser3.classes, " + file.getPath() + ")", e);
			return java.util.Collections.emptyMap();
		}
	}

	private @NotNull java.util.Map<String, List<P3MethodFileIndex.MethodInfo>> safeGetMethodFileData(
			@NotNull VirtualFile file
	) {
		try {
			P3CompletionPerfLog.recordIndexAccess("getFileData", "parser3.methods");
			return FileBasedIndex.getInstance().getFileData(P3MethodFileIndex.NAME, file, project);
		} catch (RuntimeException e) {
			if (e instanceof com.intellij.openapi.progress.ProcessCanceledException) {
				throw e;
			}
			if (e instanceof com.intellij.ide.startup.ServiceNotReadyException) {
				return java.util.Collections.emptyMap();
			}
			logIndexAccessFailure("getFileData(parser3.methods, " + file.getPath() + ")", e);
			return java.util.Collections.emptyMap();
		}
	}

	private static void logIndexAccessFailure(@NotNull String operation, @NotNull RuntimeException e) {
		LOG.warn("[Parser3ClassIndex] " + operation + " failed, returning empty result", e);
	}

	/**
	 * Проверяет виден ли @autouse[] из указанного файла.
	 * Если @autouse виден — все классы проекта доступны для автодополнения в этом файле.
	 *
	 * @autouse считается видимым если он находится в MAIN классе одного из:
	 * - цепочки auto.p (от document_root до директории файла)
	 * - файлов, подключённых через @USE / ^use[]
	 * - самого файла
	 *
	 * @param file файл, из которого проверяем видимость
	 * @param cursorOffset позиция, для которой учитываются позиционные ^use[]
	 * @return true если @autouse виден из этого файла
	 */
	public boolean hasAutouseVisibleFrom(@NotNull VirtualFile file, int cursorOffset) {
		return new P3ScopeContext(project, file, cursorOffset).hasAutouse();
	}

	/**
	 * Находит все классы-наследники указанного класса.
	 * Ищет классы, у которых @BASE равен указанному имени.
	 *
	 * @param className имя базового класса
	 * @param visibleFiles файлы для поиска (null = весь проект)
	 * @return список классов-наследников
	 */
	public @NotNull List<P3ClassDeclaration> findChildClasses(
			@NotNull String className,
			@Nullable List<VirtualFile> visibleFiles
	) {
		List<P3ClassDeclaration> result = new ArrayList<>();
		List<P3ClassDeclaration> allClasses;

		if (visibleFiles != null) {
			// Ищем только в указанных файлах
			allClasses = new ArrayList<>();
			for (VirtualFile file : visibleFiles) {
				allClasses.addAll(findInFile(file));
			}
		} else {
			// Ищем во всём проекте
			allClasses = getAllClasses();
		}

		for (P3ClassDeclaration cls : allClasses) {
			if (className.equals(cls.getBaseClassName())) {
				result.add(cls);
			}
		}

		return result;
	}

	/**
	 * Быстро находит файлы с прямыми наследниками класса без загрузки методов.
	 */
	public @NotNull List<VirtualFile> findChildClassFiles(@NotNull String className) {
		java.util.LinkedHashSet<VirtualFile> result = new java.util.LinkedHashSet<>();
		List<VirtualFile> allFiles = P3ScopeContext.getAllProjectFiles(project);

		for (VirtualFile file : allFiles) {
			if (!file.isValid()) continue;
			java.util.Map<String, List<P3ClassFileIndex.ClassInfo>> classData = safeGetClassFileData(file);
			for (List<P3ClassFileIndex.ClassInfo> infos : classData.values()) {
				for (P3ClassFileIndex.ClassInfo info : infos) {
					if (className.equals(info.baseClassName)) {
						result.add(file);
						break;
					}
				}
			}
		}

		return new ArrayList<>(result);
	}
}
