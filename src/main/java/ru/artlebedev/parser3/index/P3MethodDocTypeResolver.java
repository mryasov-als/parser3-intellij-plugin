package ru.artlebedev.parser3.index;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.artlebedev.parser3.model.P3ClassDeclaration;
import ru.artlebedev.parser3.model.P3MethodDeclaration;
import ru.artlebedev.parser3.settings.Parser3SqlInjectionsService;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Совместимый фасад для резолва типов методов.
 * Сначала использует inferred result из тела метода, затем тип из документации метода.
 */
@Service(Service.Level.PROJECT)
public final class P3MethodDocTypeResolver implements Disposable {

	private final Project project;
	private static final boolean DEBUG_PERF = false;
	private static final int MAX_NESTED_METHOD_RESULT_DEPTH = 5;
	private static final int METHOD_RESULT_CACHE_LIMIT = 512;
	private final Object methodResultCacheLock = new Object();
	private final LinkedHashMap<MethodResultKey, P3ResolvedMethodResult> methodResultCache =
			new LinkedHashMap<>(128, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(Map.Entry<MethodResultKey, P3ResolvedMethodResult> eldest) {
					return size() > METHOD_RESULT_CACHE_LIMIT;
				}
			};

	public P3MethodDocTypeResolver(@NotNull Project project) {
		this.project = project;
	}

	public static P3MethodDocTypeResolver getInstance(@NotNull Project project) {
		return project.getService(P3MethodDocTypeResolver.class);
	}

	@Override
	public void dispose() {
		synchronized (methodResultCacheLock) {
			methodResultCache.clear();
		}
	}

	private @Nullable P3ResolvedMethodResult getCachedMethodResult(@NotNull MethodResultKey key) {
		synchronized (methodResultCacheLock) {
			return methodResultCache.get(key);
		}
	}

	private void putCachedMethodResult(
			@NotNull MethodResultKey key,
			@NotNull P3ResolvedMethodResult result
	) {
		synchronized (methodResultCacheLock) {
			methodResultCache.put(key, result);
		}
	}

	private @NotNull MethodResultKey buildMethodResultKey(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		return new MethodResultKey(
				methodName,
				Objects.toString(ownerClass, ""),
				ProjectRootModificationTracker.getInstance(project).getModificationCount(),
				currentSqlInjectionsHash(),
				hashVisibleFiles(visibleFiles)
		);
	}

	private static long currentSqlInjectionsHash() {
		Parser3SqlInjectionsService service =
				ApplicationManager.getApplication().getService(Parser3SqlInjectionsService.class);
		return service != null
				? hashStrings(service.getNormalizedPrefixesCopy())
				: 0L;
	}

	private static long hashStrings(@NotNull List<String> values) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + values.size();
		for (String value : values) {
			hash = 1099511628211L * hash + value.hashCode();
		}
		return hash;
	}

	private static long hashVisibleFiles(@NotNull List<VirtualFile> visibleFiles) {
		long hash = 1469598103934665603L;
		hash = 1099511628211L * hash + visibleFiles.size();
		for (VirtualFile file : visibleFiles) {
			hash = 1099511628211L * hash + file.getPath().hashCode();
			hash = 1099511628211L * hash + getFileContentStampForCache(file);
		}
		return hash;
	}

	private static long getFileContentStampForCache(@NotNull VirtualFile file) {
		com.intellij.openapi.fileEditor.FileDocumentManager documentManager =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance();
		com.intellij.openapi.editor.Document document = documentManager.getCachedDocument(file);
		if (document != null && documentManager.isDocumentUnsaved(document)) {
			return document.getModificationStamp();
		}
		long stamp = file.getModificationStamp();
		stamp = 31 * stamp + file.getTimeStamp();
		stamp = 31 * stamp + file.getLength();
		return stamp;
	}

	private static final class MethodResultKey {
		final @NotNull String methodName;
		final @NotNull String ownerClass;
		final long projectRootStamp;
		final long sqlInjectionsHash;
		final long visibleFilesHash;

		MethodResultKey(
				@NotNull String methodName,
				@NotNull String ownerClass,
				long projectRootStamp,
				long sqlInjectionsHash,
				long visibleFilesHash
		) {
			this.methodName = methodName;
			this.ownerClass = ownerClass;
			this.projectRootStamp = projectRootStamp;
			this.sqlInjectionsHash = sqlInjectionsHash;
			this.visibleFilesHash = visibleFilesHash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof MethodResultKey)) return false;
			MethodResultKey key = (MethodResultKey) other;
			return projectRootStamp == key.projectRootStamp
					&& sqlInjectionsHash == key.sqlInjectionsHash
					&& visibleFilesHash == key.visibleFilesHash
					&& methodName.equals(key.methodName)
					&& ownerClass.equals(key.ownerClass);
		}

		@Override
		public int hashCode() {
			int result = methodName.hashCode();
			result = 31 * result + ownerClass.hashCode();
			result = 31 * result + Long.hashCode(projectRootStamp);
			result = 31 * result + Long.hashCode(sqlInjectionsHash);
			result = 31 * result + Long.hashCode(visibleFilesHash);
			return result;
		}
	}

	public @Nullable P3ResolvedValue getResolvedResultByIndexQuery(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull java.util.Set<VirtualFile> visibleFiles
	) {
		P3ResolvedMethodResult result = getMethodResolveResultByIndexQuery(methodName, ownerClass, visibleFiles);
		return result != null ? result.valueRef.shape.toResolvedValue() : null;
	}

	public @Nullable P3ResolvedMethodResult getMethodResolveResultByIndexQuery(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull java.util.Set<VirtualFile> visibleFiles
	) {
		return getMethodResolveResultByIndexQueryInternal(methodName, ownerClass, visibleFiles, new HashSet<>());
	}

	public @Nullable P3ResolvedShape getResolvedShapeByIndexQuery(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull java.util.Set<VirtualFile> visibleFiles
	) {
		P3ResolvedMethodResult result = getMethodResolveResultByIndexQuery(methodName, ownerClass, visibleFiles);
		return result != null ? result.valueRef.shape : null;
	}

	private @Nullable P3ResolvedMethodResult getMethodResolveResultByIndexQueryInternal(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull java.util.Set<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		boolean debugErrorChain = P3ErrorChainDebug.matchesMethod(methodName, ownerClass);
		if (debugErrorChain) {
			P3ErrorChainDebug.log("methodIndex start",
					"method=" + methodName
							+ " owner=" + (ownerClass != null ? ownerClass : "-")
							+ " visibleFiles=" + visibleFiles.size()
							+ " visited=" + visited.size());
		}
		com.intellij.util.indexing.FileBasedIndex index = com.intellij.util.indexing.FileBasedIndex.getInstance();
		com.intellij.psi.search.GlobalSearchScope scope =
				P3IndexMaintenance.getParser3IndexScope(project);

		final P3ResolvedMethodResult[] exact = {null};
		final P3ResolvedMethodResult[] compatibleCandidate = {null};
		List<VirtualFile> visibleFileList = new java.util.ArrayList<>(visibleFiles);
		Map<VirtualFile, Map<String, List<P3VariableFileIndex.VariableRecord>>> parsedVariablesByFile =
				new java.util.HashMap<>();
		index.processValues(P3MethodFileIndex.NAME, methodName, null, (file, infos) -> {
			if (!visibleFiles.contains(file)) return true;
			if (debugErrorChain) {
				P3ErrorChainDebug.log("methodIndex file",
						"method=" + methodName
								+ " file=" + file.getPath()
								+ " infos=" + infos.size());
			}

			for (P3MethodFileIndex.MethodInfo info : infos) {
				P3ResolvedValue resolved = resolveMethodInfo(info);
				if (debugErrorChain) {
					P3ErrorChainDebug.log("methodIndex candidate",
							"method=" + methodName
									+ " requestedOwner=" + (ownerClass != null ? ownerClass : "-")
									+ " infoOwner=" + (info.ownerClass != null ? info.ownerClass : "-")
									+ " file=" + file.getName()
									+ " result=" + P3ErrorChainDebug.value(resolved));
				}
				resolved = bindSelfHashEntryMethodTargets(resolved, info.ownerClass);
				resolved = resolveMethodLocalSourceRefs(
						resolved,
						info,
						methodName,
						file,
						visibleFileList,
						visited,
						parsedVariablesByFile
				);
				resolved = attachHashEntryFiles(resolved, file);
				resolved = resolveNestedMethodResultByIndex(resolved, info.ownerClass, visibleFiles, visited);
				resolved = resolveNestedHashEntryMethodResultsByIndex(
						resolved,
						info.ownerClass,
						visibleFiles,
						visited,
						MAX_NESTED_METHOD_RESULT_DEPTH
				);
				resolved = stripMethodLocalSourceRefs(resolved);
				if (resolved == null) continue;
				if (debugErrorChain) {
					P3ErrorChainDebug.log("methodIndex resolved",
							"method=" + methodName
									+ " infoOwner=" + (info.ownerClass != null ? info.ownerClass : "-")
									+ " file=" + file.getName()
									+ " " + P3ErrorChainDebug.value(resolved));
				}
				P3ResolvedMethodResult methodResult =
						P3ResolvedMethodResult.fromIndexedMethod(methodName, info, file, resolved);

				if (ownerClass == null) {
					if (info.ownerClass == null) {
						if (debugErrorChain) {
							P3ErrorChainDebug.log("methodIndex exact",
									"method=" + methodName + " owner=- file=" + file.getPath());
						}
						exact[0] = methodResult;
						return false;
					}
				} else if (ownerClass.equals(info.ownerClass)) {
					if (debugErrorChain) {
						P3ErrorChainDebug.log("methodIndex exact",
								"method=" + methodName
										+ " owner=" + ownerClass
										+ " file=" + file.getPath());
					}
					exact[0] = methodResult;
					return false;
				}
				if (compatibleCandidate[0] == null
						&& isCompatibleMethodOwnerCandidate(ownerClass, info.ownerClass, visibleFiles)) {
					if (debugErrorChain) {
						P3ErrorChainDebug.log("methodIndex compatible",
								"method=" + methodName
										+ " requestedOwner=" + (ownerClass != null ? ownerClass : "-")
										+ " infoOwner=" + (info.ownerClass != null ? info.ownerClass : "-")
										+ " file=" + file.getPath());
					}
					compatibleCandidate[0] = methodResult;
				}
			}
			return true;
		}, scope);

		P3ResolvedMethodResult result = exact[0] != null ? exact[0] : compatibleCandidate[0];
		if (debugErrorChain) {
			P3ErrorChainDebug.log("methodIndex end",
					"method=" + methodName
							+ " owner=" + (ownerClass != null ? ownerClass : "-")
							+ " exact=" + (exact[0] != null)
							+ " compatible=" + (compatibleCandidate[0] != null)
							+ " result=" + (result != null ? P3ErrorChainDebug.shape(result.valueRef.shape) : "null"));
		}

		if (DEBUG_PERF) {
			long elapsed = System.currentTimeMillis() - t0;
			if (elapsed > 2) {
				System.out.println("[DocTypeResolver.PERF] getResolvedResultByIndexQuery('" + methodName + "'): "
						+ elapsed + "ms, result=" + (result != null ? result.valueRef.shape.className : "null"));
			}
		}

		return result;
	}

	public @Nullable String getResultTypeByIndexQuery(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull java.util.Set<VirtualFile> visibleFiles
	) {
		P3ResolvedShape shape = getResolvedShapeByIndexQuery(methodName, ownerClass, visibleFiles);
		return shape != null ? shape.className : null;
	}

	public @Nullable P3ResolvedValue getMethodResolvedResult(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ResolvedMethodResult result = getMethodResolveResult(methodName, ownerClass, visibleFiles);
		return result != null ? result.valueRef.shape.toResolvedValue() : null;
	}

	public @Nullable P3ResolvedMethodResult getMethodResolveResult(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		MethodResultKey key = buildMethodResultKey(methodName, ownerClass, visibleFiles);
		P3ResolvedMethodResult cached = getCachedMethodResult(key);
		if (cached != null) {
			return cached;
		}
		P3ResolvedMethodResult result = getMethodResolveResultInternal(methodName, ownerClass, visibleFiles, new HashSet<>());
		if (result != null) {
			putCachedMethodResult(key, result);
		}
		return result;
	}

	public @Nullable P3ResolvedShape getMethodResolvedShape(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ResolvedMethodResult result = getMethodResolveResult(methodName, ownerClass, visibleFiles);
		return result != null ? result.valueRef.shape : null;
	}

	private @Nullable P3ResolvedValue getMethodResolvedResultInternal(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		P3ResolvedMethodResult result = getMethodResolveResultInternal(methodName, ownerClass, visibleFiles, visited);
		return result != null ? result.valueRef.shape.toResolvedValue() : null;
	}

	private @Nullable P3ResolvedMethodResult getMethodResolveResultInternal(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		long t0 = DEBUG_PERF ? System.currentTimeMillis() : 0;
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);

		List<P3MethodDeclaration> methods = methodIndex.findInFiles(methodName, visibleFiles);
		if (methods.isEmpty()) {
			return getMethodResolveResultByIndexQueryInternal(
					methodName,
					ownerClass,
					new java.util.LinkedHashSet<>(visibleFiles),
					visited
			);
		}

		P3MethodDeclaration targetMethod = null;
		P3MethodDeclaration compatibleCandidate = null;
		for (P3MethodDeclaration method : methods) {
			String methodOwner = method.getOwnerClass();
			if (ownerClass == null) {
				if (methodOwner == null) {
					targetMethod = method;
					break;
				}
			} else if (ownerClass.equals(methodOwner)) {
				targetMethod = method;
				break;
			}
			if (compatibleCandidate == null
					&& isCompatibleMethodOwnerCandidate(ownerClass, methodOwner, visibleFiles)) {
				compatibleCandidate = method;
			}
		}

		if (targetMethod == null) {
			targetMethod = compatibleCandidate;
		}
		if (targetMethod == null) {
			return null;
		}

		P3ResolvedValue result = targetMethod.getInferredResult();
		if (result == null) {
			String docType = targetMethod.getDocResultType();
			if (docType != null) {
				result = P3ResolvedValue.of(docType, null, null, null, null, null, null);
			}
		}
		result = bindSelfHashEntryMethodTargets(result, targetMethod.getOwnerClass());
		result = bindMethodLocalReceiverTargets(result, targetMethod);
		result = resolveMethodLocalSourceRefs(result, targetMethod, visibleFiles, visited);
		result = attachHashEntryFiles(result, targetMethod.getFile());
		result = resolveNestedMethodResult(result, targetMethod.getOwnerClass(), visibleFiles, visited);
		result = resolveNestedHashEntryMethodResults(
				result,
				targetMethod.getOwnerClass(),
				visibleFiles,
				visited,
				MAX_NESTED_METHOD_RESULT_DEPTH
		);
		result = stripMethodLocalSourceRefs(result);

		if (DEBUG_PERF) {
			long elapsed = System.currentTimeMillis() - t0;
			if (elapsed > 5) {
				System.out.println("[DocTypeResolver.PERF] getMethodResolvedResult('" + methodName + "'): "
						+ elapsed + "ms");
			}
		}

		return result != null ? P3ResolvedMethodResult.fromMethod(targetMethod, result) : null;
	}

	private @Nullable P3ResolvedValue bindMethodLocalReceiverTargets(
			@Nullable P3ResolvedValue value,
			@NotNull P3MethodDeclaration method
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty()
				|| !hasUnboundMethodLocalReceiver(value.hashKeys)) {
			return value;
		}
		String text = readFileText(method.getFile());
		if (text == null || text.isEmpty()) {
			return value;
		}
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(text);
		Map<String, P3HashEntry> hashKeys = bindMethodLocalReceiverTargets(
				value.hashKeys,
				variables,
				method.getOwnerClass(),
				method.getName()
		);
		if (hashKeys == value.hashKeys) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private static boolean hasUnboundMethodLocalReceiver(@NotNull Map<String, P3HashEntry> hashKeys) {
		for (P3HashEntry info : hashKeys.values()) {
			if (info == null) continue;
			if (isUnboundMethodLocalReceiver(info)) {
				return true;
			}
			if (info.nestedKeys != null && hasUnboundMethodLocalReceiver(info.nestedKeys)) {
				return true;
			}
		}
		return false;
	}

	private static @NotNull Map<String, P3HashEntry> bindMethodLocalReceiverTargets(
			@NotNull Map<String, P3HashEntry> hashKeys,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod
	) {
		Map<String, P3HashEntry> result = null;
		for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = bindMethodLocalReceiverTarget(oldInfo, variables, ownerClass, ownerMethod);
			if (newInfo != oldInfo) {
				if (result == null) result = new LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry bindMethodLocalReceiverTarget(
			@NotNull P3HashEntry info,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod
	) {
		Map<String, P3HashEntry> nestedKeys = info.nestedKeys;
		if (nestedKeys != null && !nestedKeys.isEmpty()) {
			nestedKeys = bindMethodLocalReceiverTargets(nestedKeys, variables, ownerClass, ownerMethod);
		}
		String targetClassName = info.targetClassName;
		if (isUnboundMethodLocalReceiver(info)) {
			String receiverClass = findMethodLocalReceiverClass(
					info.receiverVarKey,
					variables,
					ownerClass,
					ownerMethod,
					info.offset
			);
			if (receiverClass != null) {
				targetClassName = receiverClass;
			}
		}
		if (nestedKeys == info.nestedKeys && Objects.equals(targetClassName, info.targetClassName)) {
			return info;
		}
		return new P3HashEntry(
				info.className,
				info.columns,
				info.columnShape,
				nestedKeys,
				info.offset,
				info.file,
				info.sourceVarKey,
				info.methodName,
				targetClassName,
				info.receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static boolean isUnboundMethodLocalReceiver(@NotNull P3HashEntry info) {
		return P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				&& info.methodName != null
				&& info.receiverVarKey != null
				&& !"self".equals(info.receiverVarKey)
				&& (info.targetClassName == null || info.targetClassName.isEmpty());
	}

	private static @Nullable String findMethodLocalReceiverClass(
			@Nullable String receiverVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int beforeOffset
	) {
		if (receiverVarKey == null || receiverVarKey.isEmpty()) {
			return null;
		}
		List<P3VariableFileIndex.VariableRecord> records = variables.get(receiverVarKey);
		if (records == null || records.isEmpty()) {
			return null;
		}
		P3VariableFileIndex.VariableRecord best = null;
		for (P3VariableFileIndex.VariableRecord record : records) {
			if (!Objects.equals(ownerClass, record.ownerClass)
					|| !ownerMethod.equals(record.ownerMethod)
					|| record.offset >= beforeOffset
					|| !isConcreteMethodReceiverClass(record.className)) {
				continue;
			}
			if (best == null || record.offset > best.offset) {
				best = record;
			}
		}
		return best != null ? best.className : null;
	}

	private @Nullable P3ResolvedValue resolveMethodLocalSourceRefs(
			@Nullable P3ResolvedValue value,
			@NotNull P3MethodFileIndex.MethodInfo methodInfo,
			@NotNull String methodName,
			@NotNull VirtualFile file,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			@NotNull Map<VirtualFile, Map<String, List<P3VariableFileIndex.VariableRecord>>> parsedVariablesByFile
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty()
				|| !hasMethodLocalSourceRef(value.hashKeys)) {
			return value;
		}
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables = parsedVariablesByFile.get(file);
		if (variables == null) {
			String text = readFileText(file);
			if (text == null || text.isEmpty()) {
				return value;
			}
			variables = P3VariableFileIndex.parseVariablesFromText(text);
			parsedVariablesByFile.put(file, variables);
		}
		Map<String, P3HashEntry> hashKeys = resolveMethodLocalSourceRefs(
				value.hashKeys,
				variables,
				methodInfo.ownerClass,
				methodName,
				visibleFiles,
				visited
		);
		if (hashKeys == value.hashKeys) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private @Nullable P3ResolvedValue resolveMethodLocalSourceRefs(
			@Nullable P3ResolvedValue value,
			@NotNull P3MethodDeclaration method,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty()
				|| !hasMethodLocalSourceRef(value.hashKeys)) {
			return value;
		}
		String text = readFileText(method.getFile());
		if (text == null || text.isEmpty()) {
			return value;
		}
		Map<String, List<P3VariableFileIndex.VariableRecord>> variables =
				P3VariableFileIndex.parseVariablesFromText(text);
		Map<String, P3HashEntry> hashKeys = resolveMethodLocalSourceRefs(
				value.hashKeys,
				variables,
				method.getOwnerClass(),
				method.getName(),
				visibleFiles,
				visited
		);
		if (hashKeys == value.hashKeys) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey,
				value.dynamicAccess
		);
	}

	private static boolean hasMethodLocalSourceRef(@NotNull Map<String, P3HashEntry> hashKeys) {
		for (P3HashEntry info : hashKeys.values()) {
			if (info == null) continue;
			if (isMethodLocalSourceRef(info.sourceVarKey)) {
				return true;
			}
			if (info.nestedKeys != null && hasMethodLocalSourceRef(info.nestedKeys)) {
				return true;
			}
		}
		return false;
	}

	private @NotNull Map<String, P3HashEntry> resolveMethodLocalSourceRefs(
			@NotNull Map<String, P3HashEntry> hashKeys,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		Map<String, P3HashEntry> result = null;
		for (Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = resolveMethodLocalSourceRef(
					oldInfo,
					variables,
					ownerClass,
					ownerMethod,
					visibleFiles,
					visited
			);
			if (newInfo != oldInfo) {
				if (result == null) result = new LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private @NotNull P3HashEntry resolveMethodLocalSourceRef(
			@NotNull P3HashEntry info,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		Map<String, P3HashEntry> nestedKeys = info.nestedKeys;
		if (nestedKeys != null && !nestedKeys.isEmpty()) {
			nestedKeys = resolveMethodLocalSourceRefs(
					nestedKeys,
					variables,
					ownerClass,
					ownerMethod,
					visibleFiles,
					visited
			);
		}
		P3ResolvedValue resolved = resolveMethodLocalSourceRefValue(
				info.sourceVarKey,
				variables,
				ownerClass,
				ownerMethod,
				info.offset,
				visibleFiles,
				visited
		);
		if (resolved == null && nestedKeys == info.nestedKeys) {
			return info;
		}
		return new P3HashEntry(
				resolved != null ? chooseRicherClassName(info.className, resolved.className) : info.className,
				resolved != null && resolved.columns != null ? resolved.columns : info.columns,
				resolved != null && resolved.columnShape != null ? resolved.columnShape : info.columnShape,
				resolved != null
						? P3VariableEffectiveShape.mergeHashEntryMaps(resolved.hashKeys, nestedKeys)
						: nestedKeys,
				info.offset,
				info.file,
				resolved != null ? exportedResolvedSourceVarKey(resolved.sourceVarKey) : info.sourceVarKey,
				resolved != null && resolved.methodName != null ? resolved.methodName : info.methodName,
				resolved != null && resolved.targetClassName != null ? resolved.targetClassName : info.targetClassName,
				resolved != null && resolved.receiverVarKey != null ? resolved.receiverVarKey : info.receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static @Nullable String exportedResolvedSourceVarKey(@Nullable String sourceVarKey) {
		return !isMethodLocalSourceRef(sourceVarKey) ? sourceVarKey : null;
	}

	private @Nullable P3ResolvedValue resolveMethodLocalSourceRefValue(
			@Nullable String sourceVarKey,
			@NotNull Map<String, List<P3VariableFileIndex.VariableRecord>> variables,
			@Nullable String ownerClass,
			@NotNull String ownerMethod,
			int beforeOffset,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		if (!isMethodLocalSourceRef(sourceVarKey)) {
			return null;
		}
		String expression = P3SourceRef.fromLegacy(sourceVarKey).expressionOrLegacy();
		if (expression == null || expression.isEmpty()) {
			return null;
		}
		P3VariableAccessExpression parsed = P3VariableAccessExpression.parse(expression);
		if (parsed.root.isEmpty()) {
			return null;
		}
		if (parsed.segments.size() == 1) {
			String visitKey = "method-local-source-var|" + ownerClass + "|" + ownerMethod
					+ "|" + parsed.root + "|" + beforeOffset;
			if (!visited.add(visitKey)) {
				return null;
			}
			P3VariableParser.PreviousLocalValue local = P3VariableParser.resolvePreviousLocalValueRef(
					parsed.root,
					variables,
					ownerClass,
					ownerMethod,
					beforeOffset,
					new HashSet<>(),
					value -> {
						P3ResolvedValue resolved = resolveNestedMethodResult(value, ownerClass, visibleFiles, visited);
						return resolved != null ? resolved : value;
					}
			);
			return local != null ? local.value : null;
		}
		String receiverClass = findMethodLocalReceiverClass(
				parsed.root,
				variables,
				ownerClass,
				ownerMethod,
				beforeOffset
		);
		if (receiverClass == null) {
			return null;
		}
		P3ResolvedValue current = null;
		String currentOwnerClass = receiverClass;
		for (int i = 1; i < parsed.segments.size(); i++) {
			String segment = parsed.segments.get(i);
			String visitKey = "method-local-source|" + currentOwnerClass + "|" + segment;
			if (!visited.add(visitKey)) {
				return current;
			}
			P3ResolvedMethodResult methodResult = getMethodResolveResultInternal(
					segment,
					currentOwnerClass,
					visibleFiles,
					visited
			);
			if (methodResult != null) {
				current = methodResult.valueRef.shape.toResolvedValue();
				currentOwnerClass = current.className;
				continue;
			}
			if (current == null || current.hashKeys == null || current.hashKeys.isEmpty()) {
				return current;
			}
			P3HashEntry entry = current.hashKeys.get(segment);
			if (entry == null) {
				return current;
			}
			current = P3ResolvedShape.fromHashEntry(entry).toResolvedValue();
			currentOwnerClass = current.className;
		}
		return current;
	}

	private static boolean isConcreteMethodReceiverClass(@Nullable String className) {
		return className != null
				&& !className.isEmpty()
				&& !P3VariableFileIndex.UNKNOWN_TYPE.equals(className)
				&& !P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(className)
				&& !ru.artlebedev.parser3.lang.Parser3BuiltinMethods.isBuiltinClass(className);
	}

	private static @NotNull String chooseRicherClassName(
			@Nullable String base,
			@Nullable String overlay
	) {
		if (overlay == null || overlay.isEmpty() || P3VariableFileIndex.UNKNOWN_TYPE.equals(overlay)) {
			return base != null ? base : P3VariableFileIndex.UNKNOWN_TYPE;
		}
		if (base == null || base.isEmpty() || P3VariableFileIndex.UNKNOWN_TYPE.equals(base)
				|| P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(base)) {
			return overlay;
		}
		return base;
	}

	private static @Nullable String readFileText(@NotNull VirtualFile file) {
		com.intellij.openapi.fileEditor.FileDocumentManager documentManager =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance();
		com.intellij.openapi.editor.Document document = documentManager.getCachedDocument(file);
		if (document != null) {
			return document.getText();
		}
		try {
			return new String(file.contentsToByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException ignored) {
			return null;
		}
	}

	private static @Nullable P3ResolvedValue stripMethodLocalSourceRefs(
			@Nullable P3ResolvedValue value
	) {
		if (value == null) return null;
		java.util.Map<String, P3HashEntry> hashKeys = stripMethodLocalSourceRefs(value.hashKeys);
		java.util.List<String> hashSourceVars = filterExportedHashSourceVars(value.hashSourceVars);
		String sourceVarKey = isMethodLocalSourceRef(value.sourceVarKey) ? null : value.sourceVarKey;
		String receiverVarKey = isMethodLocalSourceRef(value.receiverVarKey) ? null : value.receiverVarKey;
		if (hashKeys == value.hashKeys
				&& hashSourceVars == value.hashSourceVars
				&& java.util.Objects.equals(sourceVarKey, value.sourceVarKey)
				&& java.util.Objects.equals(receiverVarKey, value.receiverVarKey)) {
			return value;
		}
		return new P3ResolvedValue(
				value.className,
				value.columns,
				value.columnShape,
				sourceVarKey,
				hashKeys,
				hashSourceVars,
				value.methodName,
				value.targetClassName,
				receiverVarKey,
				value.dynamicAccess
		);
	}

	private static @Nullable java.util.List<String> filterExportedHashSourceVars(
			@Nullable java.util.List<String> hashSourceVars
	) {
		if (hashSourceVars == null || hashSourceVars.isEmpty()) return hashSourceVars;
		java.util.ArrayList<String> filtered = null;
		for (int i = 0; i < hashSourceVars.size(); i++) {
			String source = hashSourceVars.get(i);
			if (!isMethodLocalSourceRef(source)) {
				if (filtered != null) filtered.add(source);
			} else if (filtered == null) {
				filtered = new java.util.ArrayList<>();
				for (int j = 0; j < i; j++) {
					filtered.add(hashSourceVars.get(j));
				}
			}
		}
		return filtered != null ? filtered : hashSourceVars;
	}

	private static @Nullable java.util.Map<String, P3HashEntry> stripMethodLocalSourceRefs(
			@Nullable java.util.Map<String, P3HashEntry> hashKeys
	) {
		if (hashKeys == null || hashKeys.isEmpty()) return hashKeys;
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = stripMethodLocalSourceRefs(oldInfo);
			if (newInfo != oldInfo) {
				if (result == null) result = new java.util.LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry stripMethodLocalSourceRefs(@NotNull P3HashEntry info) {
		java.util.Map<String, P3HashEntry> nestedKeys = stripMethodLocalSourceRefs(info.nestedKeys);
		String sourceVarKey = isMethodLocalSourceRef(info.sourceVarKey) ? null : info.sourceVarKey;
		String receiverVarKey = isMethodLocalSourceRef(info.receiverVarKey) ? null : info.receiverVarKey;
		if (nestedKeys == info.nestedKeys
				&& java.util.Objects.equals(sourceVarKey, info.sourceVarKey)
				&& java.util.Objects.equals(receiverVarKey, info.receiverVarKey)) {
			return info;
		}
		return new P3HashEntry(
				info.className,
				info.columns,
				info.columnShape,
				nestedKeys,
				info.offset,
				info.file,
				sourceVarKey,
				info.methodName,
				info.targetClassName,
				receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static boolean isMethodLocalSourceRef(@Nullable String sourceVarKey) {
		if (sourceVarKey == null || sourceVarKey.isEmpty()) return false;
		P3SourceRef sourceRef = P3SourceRef.fromLegacy(sourceVarKey);
		String expression = sourceRef.expressionOrLegacy();
		if (expression == null || expression.isEmpty()) return false;
		if (expression.startsWith("MAIN:") || expression.startsWith("self.") || expression.startsWith("BASE:")) {
			return false;
		}
		if (expression.indexOf('\n') >= 0) {
			return true;
		}
		P3VariableAccessExpression parsed = P3VariableAccessExpression.parse(expression);
		String root = parsed.root;
		if (root == null || root.isEmpty()) return false;
		return !root.startsWith("MAIN:")
				&& !root.startsWith("self.")
				&& !root.startsWith("BASE:");
	}

	public @Nullable String getMethodResultType(
			@NotNull String methodName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3ResolvedShape shape = getMethodResolvedShape(methodName, ownerClass, visibleFiles);
		return shape != null ? shape.className : null;
	}

	public @Nullable String getMethodParamType(
			@NotNull String methodName,
			@NotNull String paramName,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles
	) {
		P3MethodIndex methodIndex = P3MethodIndex.getInstance(project);
		List<P3MethodDeclaration> methods = methodIndex.findInFiles(methodName, visibleFiles);
		if (methods.isEmpty()) {
			return null;
		}

		P3MethodDeclaration targetMethod = null;
		P3MethodDeclaration compatibleCandidate = null;
		for (P3MethodDeclaration method : methods) {
			String methodOwner = method.getOwnerClass();
			if (ownerClass == null) {
				if (methodOwner == null) {
					targetMethod = method;
					break;
				}
			} else if (ownerClass.equals(methodOwner)) {
				targetMethod = method;
				break;
			}
			if (compatibleCandidate == null
					&& isCompatibleMethodOwnerCandidate(ownerClass, methodOwner, visibleFiles)) {
				compatibleCandidate = method;
			}
		}

		if (targetMethod == null) {
			targetMethod = compatibleCandidate;
		}
		return targetMethod != null ? targetMethod.getParamType(paramName) : null;
	}

	private boolean isCompatibleMethodOwnerCandidate(
			@Nullable String requestedOwnerClass,
			@Nullable String candidateOwnerClass,
			@NotNull java.util.Collection<VirtualFile> visibleFiles
	) {
		if (requestedOwnerClass == null || requestedOwnerClass.isEmpty()) {
			return false;
		}
		if (candidateOwnerClass == null || candidateOwnerClass.isEmpty()) {
			return true;
		}
		if (requestedOwnerClass.equals(candidateOwnerClass)) {
			return true;
		}

		List<VirtualFile> files = visibleFiles instanceof List
				? (List<VirtualFile>) visibleFiles
				: new java.util.ArrayList<>(visibleFiles);
		P3ClassIndex classIndex = P3ClassIndex.getInstance(project);
		P3ClassDeclaration requestedClass = classIndex.findLastInFiles(requestedOwnerClass, files);
		P3ClassDeclaration candidateClass = classIndex.findLastInFiles(candidateOwnerClass, files);

		// Если requestedOwnerClass не является реальным классом, это может быть class-style
		// вызов через переменную; общий resolver уже проверяет receiver и owner цепочки.
		if (requestedClass == null || candidateClass == null) {
			return true;
		}

		String baseClassName = requestedClass.getBaseClassName();
		java.util.HashSet<String> visited = new java.util.HashSet<>();
		while (baseClassName != null && !baseClassName.isEmpty() && visited.add(baseClassName)) {
			if (candidateOwnerClass.equals(baseClassName)) {
				return true;
			}
			P3ClassDeclaration baseClass = classIndex.findLastInFiles(baseClassName, files);
			baseClassName = baseClass != null ? baseClass.getBaseClassName() : null;
		}
		return false;
	}

	private static @Nullable P3ResolvedValue resolveMethodInfo(@NotNull P3MethodFileIndex.MethodInfo info) {
		if (info.inferredResult != null) {
			return info.inferredResult;
		}
		if (info.docResult != null && info.docResult.type != null) {
			return P3ResolvedValue.of(info.docResult.type, null, null, null, null, null, null);
		}
		return null;
	}

	private static @Nullable P3ResolvedValue attachHashEntryFiles(
			@Nullable P3ResolvedValue value,
			@NotNull VirtualFile file
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty()) return value;

		java.util.Map<String, P3HashEntry> hashKeys = new java.util.LinkedHashMap<>(value.hashKeys.size());
		for (java.util.Map.Entry<String, P3HashEntry> entry : value.hashKeys.entrySet()) {
			hashKeys.put(entry.getKey(), entry.getValue().withFile(file));
		}
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private @Nullable P3ResolvedValue resolveNestedMethodResult(
			@Nullable P3ResolvedValue value,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		P3ResolvedValue current = value;
		int depth = 0;
		while (current != null
				&& P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(current.className)
				&& current.methodName != null
				&& depth < MAX_NESTED_METHOD_RESULT_DEPTH) {
			depth++;
			String targetOwnerClass = current.targetClassName;
			if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
					&& "self".equals(current.receiverVarKey)
					&& ownerClass != null && !ownerClass.isEmpty()) {
				targetOwnerClass = ownerClass;
			}
			if (current.receiverVarKey != null
					&& !"self".equals(current.receiverVarKey)
					&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
				return current;
			}
			String visitKey = current.methodName + "|" + targetOwnerClass + "|" + current.receiverVarKey;
			if (!visited.add(visitKey)) {
				return current;
			}

			P3ResolvedValue next = getMethodResolvedResultInternal(current.methodName, targetOwnerClass, visibleFiles, visited);
			if (next == null || next.equals(current)) {
				return current;
			}
			current = next;
			ownerClass = targetOwnerClass;
		}
		return current;
	}

	private @Nullable P3ResolvedValue resolveNestedMethodResultByIndex(
			@Nullable P3ResolvedValue value,
			@Nullable String ownerClass,
			@NotNull Set<VirtualFile> visibleFiles,
			@NotNull Set<String> visited
	) {
		P3ResolvedValue current = value;
		int depth = 0;
		while (current != null
				&& P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(current.className)
				&& current.methodName != null
				&& depth < MAX_NESTED_METHOD_RESULT_DEPTH) {
			depth++;
			String targetOwnerClass = current.targetClassName;
			if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
					&& "self".equals(current.receiverVarKey)
					&& ownerClass != null && !ownerClass.isEmpty()) {
				targetOwnerClass = ownerClass;
			}
			if (current.receiverVarKey != null
					&& !"self".equals(current.receiverVarKey)
					&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
				return current;
			}
			String visitKey = current.methodName + "|" + targetOwnerClass + "|" + current.receiverVarKey;
			if (!visited.add(visitKey)) {
				return current;
			}

			P3ResolvedMethodResult next = getMethodResolveResultByIndexQueryInternal(
					current.methodName,
					targetOwnerClass,
					visibleFiles,
					visited
			);
			P3ResolvedValue nextValue = next != null ? next.valueRef.shape.toResolvedValue() : null;
			if (nextValue == null || nextValue.equals(current)) {
				return current;
			}
			current = nextValue;
			ownerClass = targetOwnerClass;
		}
		return current;
	}

	private @Nullable P3ResolvedValue resolveNestedHashEntryMethodResults(
			@Nullable P3ResolvedValue value,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty() || maxDepth <= 0) {
			return value;
		}
		java.util.Map<String, P3HashEntry> hashKeys =
				resolveNestedHashEntryMethodResults(value.hashKeys, ownerClass, visibleFiles, visited, maxDepth);
		if (hashKeys == value.hashKeys) return value;
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private @Nullable P3ResolvedValue resolveNestedHashEntryMethodResultsByIndex(
			@Nullable P3ResolvedValue value,
			@Nullable String ownerClass,
			@NotNull Set<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		if (value == null || value.hashKeys == null || value.hashKeys.isEmpty() || maxDepth <= 0) {
			return value;
		}
		java.util.Map<String, P3HashEntry> hashKeys =
				resolveNestedHashEntryMethodResultsByIndex(value.hashKeys, ownerClass, visibleFiles, visited, maxDepth);
		if (hashKeys == value.hashKeys) return value;
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private @NotNull java.util.Map<String, P3HashEntry> resolveNestedHashEntryMethodResultsByIndex(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@Nullable String ownerClass,
			@NotNull Set<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = resolveNestedHashEntryMethodResultByIndex(
					entry.getKey(),
					oldInfo,
					ownerClass,
					visibleFiles,
					visited,
					maxDepth
			);
			if (newInfo != oldInfo) {
				if (result == null) result = new java.util.LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private @NotNull P3HashEntry resolveNestedHashEntryMethodResultByIndex(
			@NotNull String entryKey,
			@NotNull P3HashEntry info,
			@Nullable String ownerClass,
			@NotNull Set<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		if (maxDepth <= 0) return info;
		boolean debugErrorChain = P3ErrorChainDebug.matchesEntry(entryKey, info)
				|| P3ErrorChainDebug.matchesMethod(info.methodName, info.targetClassName);
		if (debugErrorChain) {
			P3ErrorChainDebug.log("methodIndex nested start",
					"entryKey=" + entryKey
							+ " owner=" + (ownerClass != null ? ownerClass : "-")
							+ " depth=" + maxDepth
							+ " info=" + P3ErrorChainDebug.entry(info));
		}

		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				&& info.methodName != null
				&& !info.methodName.isEmpty()) {
			String targetOwnerClass = info.targetClassName;
			if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
					&& "self".equals(info.receiverVarKey)
					&& ownerClass != null && !ownerClass.isEmpty()) {
				targetOwnerClass = ownerClass;
			}
			if (info.receiverVarKey != null
					&& !"self".equals(info.receiverVarKey)
					&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
				if (debugErrorChain) {
					P3ErrorChainDebug.log("methodIndex nested stop externalReceiver",
							"entryKey=" + entryKey
									+ " receiver=" + info.receiverVarKey
									+ " method=" + info.methodName);
				}
				return info;
			}

			String visitKey = "hash-entry-index|" + info.methodName + "|" + targetOwnerClass + "|" + info.receiverVarKey;
			if (!visited.add(visitKey)) {
				if (debugErrorChain) {
					P3ErrorChainDebug.log("methodIndex nested stop visited", "visitKey=" + visitKey);
				}
				return info;
			}

			P3ResolvedMethodResult methodResult = getMethodResolveResultByIndexQueryInternal(
					info.methodName,
					targetOwnerClass,
					visibleFiles,
					visited
			);
			P3ResolvedValue resolved = methodResult != null ? methodResult.valueRef.shape.toResolvedValue() : null;
			resolved = bindSelfHashEntryMethodTargets(resolved, targetOwnerClass);
			resolved = resolveNestedHashEntryMethodResultsByIndex(
					resolved,
					targetOwnerClass,
					visibleFiles,
					visited,
					maxDepth - 1
			);
			if (debugErrorChain) {
				P3ErrorChainDebug.log("methodIndex nested resolved",
						"entryKey=" + entryKey
								+ " method=" + info.methodName
								+ " owner=" + (targetOwnerClass != null ? targetOwnerClass : "-")
								+ " " + P3ErrorChainDebug.value(resolved));
			}
			if (resolved == null || resolved.isUnknown()) return info;
			resolved = arrayElementValueForWildcardMethodEntry(entryKey, resolved);

			P3HashEntry result = new P3HashEntry(
					resolved.className,
					resolved.columns != null ? resolved.columns : info.columns,
					P3VariableEffectiveShape.mergeHashEntryMaps(resolved.hashKeys, info.nestedKeys),
					info.offset,
					info.file,
					resolved.sourceVarKey != null ? resolved.sourceVarKey : info.sourceVarKey,
					resolved.methodName != null ? resolved.methodName : info.methodName,
					resolved.targetClassName != null ? resolved.targetClassName : info.targetClassName,
					resolved.receiverVarKey != null ? resolved.receiverVarKey : info.receiverVarKey,
					info.syntheticReadChain
			);
			if (debugErrorChain) {
				P3ErrorChainDebug.log("methodIndex nested end",
						"entryKey=" + entryKey + " result=" + P3ErrorChainDebug.entry(result));
			}
			return result;
		}

		if (info.nestedKeys == null || info.nestedKeys.isEmpty()) return info;
		java.util.Map<String, P3HashEntry> nestedKeys =
				resolveNestedHashEntryMethodResultsByIndex(info.nestedKeys, ownerClass, visibleFiles, visited, maxDepth);
		if (nestedKeys == info.nestedKeys) return info;
		P3HashEntry result = new P3HashEntry(
				info.className,
				info.columns,
				nestedKeys,
				info.offset,
				info.file,
				info.sourceVarKey,
				info.methodName,
				info.targetClassName,
				info.receiverVarKey,
				info.syntheticReadChain
		);
		if (debugErrorChain) {
			P3ErrorChainDebug.log("methodIndex nested keys end",
					"entryKey=" + entryKey + " result=" + P3ErrorChainDebug.entry(result));
		}
		return result;
	}

	private static @NotNull P3ResolvedValue arrayElementValueForWildcardMethodEntry(
			@NotNull String entryKey,
			@NotNull P3ResolvedValue resolved
	) {
		if (!"*".equals(entryKey) || !"array".equals(resolved.className)) return resolved;
		P3HashEntry elementInfo = P3VariableEffectiveShape.mergeArrayElementInfos(resolved.hashKeys);
		return elementInfo != null ? P3VariableParser.hashEntryToResolvedValue(elementInfo) : resolved;
	}

	private @NotNull java.util.Map<String, P3HashEntry> resolveNestedHashEntryMethodResults(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = resolveNestedHashEntryMethodResult(
					entry.getKey(),
					oldInfo,
					ownerClass,
					visibleFiles,
					visited,
					maxDepth
			);
			if (newInfo != oldInfo) {
				if (result == null) result = new java.util.LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private @NotNull P3HashEntry resolveNestedHashEntryMethodResult(
			@NotNull String entryKey,
			@NotNull P3HashEntry info,
			@Nullable String ownerClass,
			@NotNull List<VirtualFile> visibleFiles,
			@NotNull Set<String> visited,
			int maxDepth
	) {
		if (maxDepth <= 0) return info;

		if (P3VariableFileIndex.VariableRecord.METHOD_CALL_MARKER.equals(info.className)
				&& info.methodName != null
				&& !info.methodName.isEmpty()) {
			String targetOwnerClass = info.targetClassName;
			if ((targetOwnerClass == null || targetOwnerClass.isEmpty())
					&& "self".equals(info.receiverVarKey)
					&& ownerClass != null && !ownerClass.isEmpty()) {
				targetOwnerClass = ownerClass;
			}
			if (info.receiverVarKey != null
					&& !"self".equals(info.receiverVarKey)
					&& (targetOwnerClass == null || targetOwnerClass.isEmpty())) {
				return info;
			}

			String visitKey = "hash-entry|" + info.methodName + "|" + targetOwnerClass + "|" + info.receiverVarKey;
			if (!visited.add(visitKey)) return info;

			P3ResolvedValue resolved = getMethodResolvedResultInternal(
					info.methodName,
					targetOwnerClass,
					preferEntryFile(visibleFiles, info.file),
					visited
			);
			resolved = bindSelfHashEntryMethodTargets(resolved, targetOwnerClass);
			resolved = resolveNestedHashEntryMethodResults(
					resolved,
					targetOwnerClass,
					visibleFiles,
					visited,
					maxDepth - 1
			);
			if (resolved == null || resolved.isUnknown()) return info;
			resolved = arrayElementValueForWildcardMethodEntry(entryKey, resolved);

			return new P3HashEntry(
					resolved.className,
					resolved.columns != null ? resolved.columns : info.columns,
					P3VariableEffectiveShape.mergeHashEntryMaps(resolved.hashKeys, info.nestedKeys),
					info.offset,
					info.file,
					resolved.sourceVarKey != null ? resolved.sourceVarKey : info.sourceVarKey,
					resolved.methodName != null ? resolved.methodName : info.methodName,
					resolved.targetClassName != null ? resolved.targetClassName : info.targetClassName,
					resolved.receiverVarKey != null ? resolved.receiverVarKey : info.receiverVarKey,
					info.syntheticReadChain
			);
		}

		if (info.nestedKeys == null || info.nestedKeys.isEmpty()) return info;
		java.util.Map<String, P3HashEntry> nestedKeys =
				resolveNestedHashEntryMethodResults(info.nestedKeys, ownerClass, visibleFiles, visited, maxDepth);
		if (nestedKeys == info.nestedKeys) return info;
		return new P3HashEntry(
				info.className,
				info.columns,
				nestedKeys,
				info.offset,
				info.file,
				info.sourceVarKey,
				info.methodName,
				info.targetClassName,
				info.receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static @Nullable P3ResolvedValue bindSelfHashEntryMethodTargets(
			@Nullable P3ResolvedValue value,
			@Nullable String ownerClass
	) {
		if (value == null || ownerClass == null || ownerClass.isEmpty()
				|| value.hashKeys == null || value.hashKeys.isEmpty()) {
			return value;
		}
		java.util.Map<String, P3HashEntry> hashKeys = bindSelfHashEntryMethodTargets(value.hashKeys, ownerClass);
		if (hashKeys == value.hashKeys) return value;
		return P3ResolvedValue.of(
				value.className,
				value.columns,
				value.sourceVarKey,
				hashKeys,
				value.hashSourceVars,
				value.methodName,
				value.targetClassName,
				value.receiverVarKey
		);
	}

	private static @NotNull java.util.Map<String, P3HashEntry> bindSelfHashEntryMethodTargets(
			@NotNull java.util.Map<String, P3HashEntry> hashKeys,
			@NotNull String ownerClass
	) {
		java.util.Map<String, P3HashEntry> result = null;
		for (java.util.Map.Entry<String, P3HashEntry> entry : hashKeys.entrySet()) {
			P3HashEntry oldInfo = entry.getValue();
			P3HashEntry newInfo = bindSelfHashEntryMethodTarget(oldInfo, ownerClass);
			if (newInfo != oldInfo) {
				if (result == null) result = new java.util.LinkedHashMap<>(hashKeys);
				result.put(entry.getKey(), newInfo);
			}
		}
		return result != null ? result : hashKeys;
	}

	private static @NotNull P3HashEntry bindSelfHashEntryMethodTarget(
			@NotNull P3HashEntry info,
			@NotNull String ownerClass
	) {
		java.util.Map<String, P3HashEntry> nestedKeys = info.nestedKeys;
		if (nestedKeys != null && !nestedKeys.isEmpty()) {
			nestedKeys = bindSelfHashEntryMethodTargets(nestedKeys, ownerClass);
		}
		boolean bindSelfTarget = "self".equals(info.receiverVarKey)
				&& (info.targetClassName == null || info.targetClassName.isEmpty());
		if (!bindSelfTarget && nestedKeys == info.nestedKeys) {
			return info;
		}
		return new P3HashEntry(
				info.className,
				info.columns,
				nestedKeys,
				info.offset,
				info.file,
				info.sourceVarKey,
				info.methodName,
				bindSelfTarget ? ownerClass : info.targetClassName,
				info.receiverVarKey,
				info.syntheticReadChain
		);
	}

	private static @NotNull List<VirtualFile> preferEntryFile(
			@NotNull List<VirtualFile> visibleFiles,
			@Nullable VirtualFile entryFile
	) {
		if (entryFile == null || !visibleFiles.contains(entryFile)) return visibleFiles;
		java.util.ArrayList<VirtualFile> result = new java.util.ArrayList<>(visibleFiles.size());
		result.add(entryFile);
		for (VirtualFile file : visibleFiles) {
			if (!file.equals(entryFile)) result.add(file);
		}
		return result;
	}
}
