package ru.artlebedev.parser3;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.LightVirtualFile;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3CompletionPerfLog;
import ru.artlebedev.parser3.index.P3ClassIndex;
import ru.artlebedev.parser3.index.P3MethodIndex;
import ru.artlebedev.parser3.index.P3UseFileIndex;
import ru.artlebedev.parser3.index.P3IndexMaintenance;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3EffectiveScopeService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3ScopeSnapshotCache;
import ru.artlebedev.parser3.visibility.P3VisibilityService;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Фиксирует пользовательскую семантику scope до введения стабильного snapshot cache.
 */
public final class x22_ScopeSnapshotCacheParityTest extends Parser3TestCase {

	public void testGlobalClassNameLookupReusesCompleteReadyCatalog() throws Exception {
		VirtualFile first = createParser3FileInDir("www/FirstItem.p", "@CLASS\nTestItem\n@OPTIONS\npartial\n@first[]\n");
		VirtualFile second = createParser3FileInDir("www/SecondItem.p", "@CLASS\nTestItem\n@OPTIONS\npartial\n@second[]\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		var symbols = ru.artlebedev.parser3.index.P3CompletionSymbolCache.getInstance(getProject());
		assertTrue(symbols.refreshNow());
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		P3CompletionPerfLog.resetMetrics();
		try {
			assertEquals(Set.of(first, second), P3ClassIndex.getInstance(getProject()).findByName("TestItem").stream()
					.map(ru.artlebedev.parser3.model.P3ClassDeclaration::getFile).collect(java.util.stream.Collectors.toSet()));
			assertTrue(P3ClassIndex.getInstance(getProject()).findByName("MissingItem").isEmpty());
			assertEquals("Готовый полный каталог должен исключать синхронное обновление индекса классов",
					0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("index.getContainingFiles.parser3.classes.calls", 0L));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testSavedNonParserFileDoesNotSupplyIndexedScopeFacts() throws Exception {
		String text = "@CLASS\nTestItem\n@autouse[name]\n^use[/lib/items.p]\n$result[$name]\n";
		VirtualFile file = createParser3FileInDir("www/notes.txt", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		FileDocumentManager.getInstance().saveAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertFalse(ru.artlebedev.parser3.utils.Parser3FileUtils.isParser3File(file));
		assertNull("Файл вне Parser3 InputFilter не должен объявлять классы",
				P3ClassIndex.getInstance(getProject()).findClassAtOffset(file, text.indexOf("$result")));
		assertFalse("Файл вне Parser3 InputFilter не должен объявлять @autouse",
				P3MethodIndex.getInstance(getProject()).hasTopLevelMethodInFiles("autouse", List.of(file)));
		assertTrue("Сохранённый текстовый файл не должен добавлять индексированные USE",
				P3UseFileIndex.getUseInfosSmart(file, getProject(), true).isEmpty());
		assertTrue(P3UseFileIndex.getUseInfosSmart(file, getProject(), false).isEmpty());
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "# тест\n"));
		assertEquals("Существующая обработка несохранённого документа должна сохраняться",
				P3UseFileIndex.parseUseInfosFromText(document.getText(), true),
				P3UseFileIndex.getUseInfosSmart(file, getProject(), true));
	}

	public void testCachedNonParserClassCallsFollowUnsavedRename() throws Exception {
		String text = "^TestFirst::create[]\n";
		VirtualFile file = createParser3FileInDir("www/notes.txt", text);
		assertFalse(ru.artlebedev.parser3.utils.Parser3FileUtils.isParser3File(file));
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		java.lang.reflect.Method method = P3ScopeSnapshotCache.class.getDeclaredMethod(
				"getClassMethodCalls", VirtualFile.class);
		method.setAccessible(true);
		assertTrue(method.invoke(cache, file).toString().contains("className=TestFirst"));
		Document document = FileDocumentManager.getInstance().getDocument(file);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(1, 10, "TestOther"));
		String calls = method.invoke(cache, file).toString();
		assertTrue("Кеш вызовов должен видеть несохранённое переименование: " + calls,
				calls.contains("className=TestOther"));
		assertFalse(calls.contains("className=TestFirst"));
	}

	public void testShallowDependencyMultilineUseOptionInvalidatesCachedRoot() throws Exception {
		setDocumentRoot("scope-shallow-main/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile root = createParser3FileInDir("scope-shallow-main/www/root.p",
				"@main[]\n^use[/lib/dependency.p]\n");
		String text = "@main[]\n^use[/nested/target.p;\n\t$.main(true)\n]\n";
		VirtualFile dependency = createParser3FileInDir("scope-shallow-main/www/lib/dependency.p", text);
		VirtualFile target = createParser3FileInDir("scope-shallow-main/www/nested/target.p", "@main[]\n");
		VirtualFile nestedAuto = createParser3FileInDir("scope-shallow-main/www/nested/auto.p",
				"@main[]\n$auto_marker[1]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		var before = visibility.getVisibleFiles(root);
		assertTrue(before.contains(target));
		assertTrue(before.contains(nestedAuto));
		assertSame(before, visibility.getVisibleFiles(root));
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		assertFalse(readPrivateMap(cache, "structures").containsKey(dependency));
		assertTrue(readPrivateMap(cache, "useInfosSnapshots").containsKey(dependency));
		Document document = FileDocumentManager.getInstance().getDocument(dependency);
		assertNotNull(document);
		int offset = text.indexOf("true");
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(offset, offset + 4, "false"));
		var after = visibility.getVisibleFiles(root);
		assertTrue(after.contains(target));
		assertFalse("main(false) должен сразу убирать auto-цепочку подключённого файла", after.contains(nestedAuto));
	}

	public void testCachedClosedNonParserClassCallsFollowStoredRename() throws Exception {
		VirtualFile file = myFixture.getTempDirFixture().createFile("www/notes.txt", "^TestFirst::create[]\n");
		assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		java.lang.reflect.Method method = P3ScopeSnapshotCache.class.getDeclaredMethod("getClassMethodCalls", VirtualFile.class);
		method.setAccessible(true);
		assertTrue(method.invoke(cache, file).toString().contains("className=TestFirst"));
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(file, "^TestOther::create[]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		String calls = method.invoke(cache, file).toString();
		assertTrue("Кеш закрытого текстового файла должен видеть сохранённую правку: " + calls,
				calls.contains("className=TestOther"));
		assertFalse(calls.contains("className=TestFirst"));
	}

	public void testUseFactsKeepOffsetsFlagsAndUnsavedPathChanges() throws Exception {
		String text = "@main[]\n$value[1]\n^use[/lib/first.p;$.replace(true)$.main(true)]\n"
				+ "# ^use[/lib/ignored.p]\n^use[/lib/second.p]\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		assertEquals(P3UseFileIndex.parseUseInfosFromText(text, true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(text.indexOf("$value"), "test "));
		assertEquals(P3UseFileIndex.parseUseInfosFromText(document.getText(), true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
		int path = document.getText().indexOf("second.p");
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(path, path + 8, "third.p"));
		assertEquals(P3UseFileIndex.parseUseInfosFromText(document.getText(), true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
		assertEquals(P3UseFileIndex.parseUseInfosFromText(document.getText(), false),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), false));
	}

	public void testTopLevelMethodPresenceDoesNotInferMethodResultsAfterBodyEdit() throws Exception {
		String text = "@autouse[name]\n$result[$name]\n@main[]\n$value[1]\n"
				+ "@CLASS\nTestItem\n@inside[]\n$result[value]\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3MethodIndex index = P3MethodIndex.getInstance(getProject());
		assertTrue(index.hasTopLevelMethodInFiles("autouse", List.of(page)));
		assertFalse(index.hasTopLevelMethodInFiles("inside", List.of(page)));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(text.indexOf("$value"), "$other[2]\n"));
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		P3CompletionPerfLog.resetMetrics();
		try {
			assertTrue(index.hasTopLevelMethodInFiles("autouse", List.of(page)));
			assertEquals("Проверка наличия метода не должна вычислять результаты всех методов файла",
					0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("methodResult.calls", 0L));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(1, 8, "prepare"));
		assertFalse("Переименование метода должно обновить структурные факты",
				index.hasTopLevelMethodInFiles("autouse", List.of(page)));
		assertTrue(index.hasTopLevelMethodInFiles("prepare", List.of(page)));
	}

	public void testInlineMethodPresenceFollowsUnsavedAndSavedRename() throws Exception {
		String text = "@main[]\n^process{^@autouse[name]\n$result[$name]\n}\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3MethodIndex index = P3MethodIndex.getInstance(getProject());
		assertTrue(index.hasTopLevelMethodInFiles("autouse", List.of(page)));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		int nameOffset = text.indexOf("autouse");
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.replaceString(nameOffset, nameOffset + 7, "prepare"));
		assertFalse(index.hasTopLevelMethodInFiles("autouse", List.of(page)));
		assertTrue(index.hasTopLevelMethodInFiles("prepare", List.of(page)));
		WriteCommandAction.runWriteCommandAction(getProject(), () -> FileDocumentManager.getInstance().saveDocument(document));
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, text);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		assertTrue(index.hasTopLevelMethodInFiles("autouse", List.of(page)));
		assertFalse(index.hasTopLevelMethodInFiles("prepare", List.of(page)));
	}

	public void testMultilineUseOptionsFollowUnsavedEdits() throws Exception {
		String text = "@main[]\n^use[/lib/items.p;\n\t$.main(true)\n\t$.replace(true)\n]\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		assertEquals(P3UseFileIndex.parseUseInfosFromText(text, true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		int mainValue = text.indexOf("true");
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.replaceString(mainValue, mainValue + 4, "false"));
		assertEquals(P3UseFileIndex.parseUseInfosFromText(document.getText(), true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
		int replaceValue = document.getText().indexOf("true");
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.replaceString(replaceValue, replaceValue + 4, "false"));
		assertEquals(P3UseFileIndex.parseUseInfosFromText(document.getText(), true),
				P3UseFileIndex.getUseInfosSmart(page, getProject(), true));
	}

	public void testClassFactsAfterBodyEditDoNotInferMethodResults() throws Exception {
		String text = "@CLASS\nTestItem\n@BASE\nTestBase\n@OPTIONS\npartial\n@main[]\n$result[value]\n";
		VirtualFile page = createParser3FileInDir("www/TestItem.p", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3ClassIndex index = P3ClassIndex.getInstance(getProject());
		assertEquals("TestItem", index.findClassAtOffset(page, text.indexOf("$result")).getName());
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(text.indexOf("$result"), "$other[1]\n"));
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		P3CompletionPerfLog.resetMetrics();
		try {
			var declaration = index.findClassAtOffset(page, document.getTextLength());
			assertNotNull(declaration);
			assertEquals("TestItem", declaration.getName());
			assertEquals("TestBase", declaration.getBaseClassName());
			assertTrue(declaration.getOptions().contains("partial"));
			assertEquals("Определение текущего класса не требует вывода результатов методов",
					0L, (long) P3CompletionPerfLog.snapshotMetrics().getOrDefault("methodResult.calls", 0L));
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
		int name = document.getText().indexOf("TestItem");
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(name, name + 8, "TestOther"));
		var changed = index.findClassAtOffset(page, document.getTextLength());
		assertEquals("TestOther", changed.getName());
		assertTrue("Отложенная загрузка должна сохранять полный список методов",
				changed.getMethods().stream().anyMatch(method -> method.getName().equals("main")));
	}

	public void testClassPathOperationsReuseUnchangedFileAndInvalidateOwnEdit() throws Exception {
		String text = "# $CLASS_PATH[/ignored]\n@main[]\n$CLASS_PATH[/lib]\n^CLASS_PATH.append{/classes}\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		var psi = com.intellij.psi.PsiManager.getInstance(getProject()).findFile(page);
		assertNotNull(psi);
		var first = ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi);
		assertEquals(2, first.size());
		assertEquals(List.of("/lib"), first.get(0).getPaths());
		assertEquals(List.of("/classes"), first.get(1).getPaths());
		createParser3FileInDir("www/other.p", "@main[]\n$value[1]\n");
		assertSame("Чужой контекст не должен повторно обходить PSI неизменённого auto-файла", first,
				ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		int path = text.indexOf("/lib");
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(path, path + 4, "/tests"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		var changed = ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi);
		assertEquals(List.of("/tests"), changed.get(0).getPaths());
		assertEquals(List.of("/classes"), changed.get(1).getPaths());
	}

	public void testEvictedDependencyInlineAutouseRenameInvalidatesScope() throws Exception {
		setDocumentRoot("www");
		String text = "@main[]\n^process{^@autouse[name]\n$result[$name]\n}\n";
		VirtualFile dependency = createParser3FileInDir("www/lib/items.p", text);
		VirtualFile page = createParser3FileInDir("www/page.p", "@USE /lib/items.p\n@main[]\n");
		P3ScopeContext before = new P3ScopeContext(getProject(), page, (int) page.getLength());
		assertTrue(before.hasAutouse());
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		readPrivateMap(cache, "structures").remove(dependency);
		Document document = FileDocumentManager.getInstance().getDocument(dependency);
		assertNotNull(document);
		int name = text.indexOf("autouse");
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(name, name + 7, "prepare"));
		P3ScopeContext after = new P3ScopeContext(getProject(), page, (int) page.getLength());
		assertFalse("Переименование в вытесненном dependency должно изменить видимость autouse", after.hasAutouse());
	}

	public void testAbsentClassPathDoesNotLoadSyntaxTree() {
		VirtualFile page = createParser3FileInDir("www/page.p", "@main[]\n$value[$.title[value]]\n");
		var psi = com.intellij.psi.PsiManager.getInstance(getProject()).findFile(page);
		assertNotNull(psi);
		var source = (com.intellij.psi.impl.source.PsiFileImpl) psi;
		assertFalse(source.isContentsLoaded());
		assertTrue(ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi).isEmpty());
		assertFalse("Отсутствующий CLASS_PATH не требует построения PSI всего файла", source.isContentsLoaded());
	}

	public void testLazyClassMethodsRecoverAfterDumbMode() {
		VirtualFile page = createParser3FileInDir("www/TestItem.p", "@CLASS\nTestItem\n@main[]\n$result[value]\n");
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		var declaration = P3ClassIndex.getInstance(getProject()).findClassAtOffset(page, (int) page.getLength());
		assertNotNull(declaration);
		com.intellij.testFramework.DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () ->
				assertTrue(declaration.getMethods().isEmpty()));
		assertTrue("Временная недоступность индекса не должна запоминаться как отсутствие методов",
				declaration.getMethods().stream().anyMatch(method -> method.getName().equals("main")));
	}

	public void testClassPathGuardKeepsCommentSeparatedNonAssignment() {
		VirtualFile page = createParser3FileInDir("www/page.p", "@main[]\n$CLASS_^rem{Комментарий}PATH[/lib]\n");
		var psi = com.intellij.psi.PsiManager.getInstance(getProject()).findFile(page);
		assertNotNull(psi);
		var operations = ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi);
		assertTrue(operations.isEmpty());
	}

	public void testScatteredClassPathLettersDoNotLoadSyntaxTree() {
		VirtualFile page = createParser3FileInDir("www/page.p", "@CLASS\nTestItem\n@main[]\n$test_value[PATH]\n");
		var psi = com.intellij.psi.PsiManager.getInstance(getProject()).findFile(page);
		assertNotNull(psi);
		var source = (com.intellij.psi.impl.source.PsiFileImpl) psi;
		assertFalse(source.isContentsLoaded());
		assertTrue(ru.artlebedev.parser3.classpath.P3ClassPathExtractor.extractOperations(psi).isEmpty());
		assertFalse("Разбросанные буквы имени не требуют обхода PSI", source.isContentsLoaded());
	}

	public void testSharedResolveReusesClassNameQueriesIncludingMissingNames() throws Exception {
		VirtualFile first = createParser3FileInDir("www/FirstItem.p", "@CLASS\nTestItem\n@OPTIONS\npartial\n@first[]\n");
		VirtualFile second = createParser3FileInDir("www/SecondItem.p", "@CLASS\nTestItem\n@OPTIONS\npartial\n@second[]\n");
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3CompletionPerfLog.setTestMetricsEnabled(true);
		P3CompletionPerfLog.resetMetrics();
		try {
			P3ClassIndex classes = P3ClassIndex.getInstance(getProject());
			P3VariableIndex.getInstance(getProject()).withSharedResolveCache(() -> {
				for (int i = 0; i < 3; i++) {
					assertEquals(Set.of(first, second), classes.findByName("TestItem").stream()
							.map(ru.artlebedev.parser3.model.P3ClassDeclaration::getFile).collect(java.util.stream.Collectors.toSet()));
					assertTrue(classes.findByName("MissingItem").isEmpty());
				}
				return null;
			});
			Map<String, Long> metrics = P3CompletionPerfLog.snapshotMetrics();
			assertEquals("Один resolve должен запрашивать каждый класс только один раз через индекс или готовый каталог",
					2L, metrics.getOrDefault("index.getContainingFiles.parser3.classes.calls", 0L)
							+ metrics.getOrDefault("cache.classNameQuery.catalogHit", 0L));
			assertEquals("Повторные запросы, включая отсутствующий класс, должны использовать кеш запроса",
					4L, (long) metrics.getOrDefault("cache.classNameQuery.requestHit", 0L));
			Document document = FileDocumentManager.getInstance().getDocument(first);
			assertNotNull(document);
			int offset = document.getText().indexOf("TestItem");
			WriteCommandAction.runWriteCommandAction(getProject(), () -> document.replaceString(offset, offset + 8, "OtherItem"));
			PsiDocumentManager.getInstance(getProject()).commitDocument(document);
			P3VariableIndex.getInstance(getProject()).withSharedResolveCache(() -> {
				assertEquals(List.of(second), classes.findByName("TestItem").stream()
						.map(ru.artlebedev.parser3.model.P3ClassDeclaration::getFile).toList());
				assertEquals(List.of(first), classes.findByName("OtherItem").stream()
						.map(ru.artlebedev.parser3.model.P3ClassDeclaration::getFile).toList());
				return null;
			});
		} finally {
			P3CompletionPerfLog.setTestMetricsEnabled(false);
		}
	}

	public void testAutouseClassLoadOffsetsFollowBodyEditsAndClassReplacement() throws Exception {
		setDocumentRoot("www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("www/auto.p", "@autouse[name]\n^use[/classes/$name.p]\n");
		VirtualFile item = createParser3FileInDir("www/classes/TestItem.p", "@CLASS\nTestItem\n@create[]\n");
		VirtualFile other = createParser3FileInDir("www/classes/TestOther.p", "@CLASS\nTestOther\n@create[]\n");
		VirtualFile ignored = createParser3FileInDir("www/classes/TestIgnored.p", "@CLASS\nTestIgnored\n@create[]\n");
		String text = "@main[]\n$value[1]\n# Комментарий ^TestIgnored::create[]\n^TestItem::create[]\n$value\n";
		VirtualFile page = createParser3FileInDir("www/page.p", text);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3ScopeContext before = new P3ScopeContext(getProject(), page, text.length());
		assertEquals(text.indexOf("^TestItem"), before.getVariableUseOffset(item));
		assertFalse("Вызов в комментарии не должен загружать класс", before.getVariableSearchFiles().contains(ignored));
		Document document = FileDocumentManager.getInstance().getDocument(page);
		assertNotNull(document);
		WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(text.indexOf("$value"), "test "));
		P3ScopeContext shifted = new P3ScopeContext(getProject(), page, document.getTextLength());
		assertEquals("Правка тела должна сдвигать позицию загрузки класса", text.indexOf("^TestItem") + 5,
				shifted.getVariableUseOffset(item));
		int classStart = document.getText().indexOf("TestItem::");
		WriteCommandAction.runWriteCommandAction(getProject(), () ->
				document.replaceString(classStart, classStart + "TestItem".length(), "TestOther"));
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3ScopeContext replaced = new P3ScopeContext(getProject(), page, document.getTextLength());
		assertTrue(replaced.getVariableSearchFiles().contains(other));
		assertFalse("Старый вызов не должен оставаться в кеше", replaced.getVariableSearchFiles().contains(item));
	}

	public void testScopeParityKeepsOrderedMainAutoAutoChainAndPositionalUses() throws Exception {
		setDocumentRoot("scope-cache/www");
		createParser3FileInDir("scope-cache/main_auto.p",
				"@USE\n" +
						"/lib/main_used.p\n");
		createParser3FileInDir("scope-cache/www/auto.p",
				"@USE\n" +
						"/lib/root_auto_used.p\n");
		createParser3FileInDir("scope-cache/www/pages/auto.p",
				"^use[/lib/nested_auto_used.p]\n");
		createLibraryFiles(
				"main_used.p",
				"root_auto_used.p",
				"nested_auto_used.p",
				"directive_used.p",
				"before.p",
				"future.p");
		setMainAuto("scope-cache/main_auto.p");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		String text =
				"@USE /lib/directive_used.p\n" +
						"^use[/lib/before.p]\n" +
						"@main[]\n" +
						"$before[1]\n" +
						"$before_marker\n" +
						"^use[/lib/future.p]\n" +
						"$after_marker\n";
		VirtualFile page = createParser3FileInDir("scope-cache/www/pages/page.p", text);
		int beforeOffset = text.indexOf("$before_marker");
		int afterOffset = text.indexOf("$after_marker");

		P3ScopeContext before = new P3ScopeContext(getProject(), page, beforeOffset);
		assertEquals(List.of(
				"scope-cache/main_auto.p",
				"scope-cache/www/lib/main_used.p",
				"scope-cache/www/auto.p",
				"scope-cache/www/lib/root_auto_used.p",
				"scope-cache/www/pages/auto.p",
				"scope-cache/www/lib/nested_auto_used.p",
				"scope-cache/www/lib/directive_used.p",
				"scope-cache/www/lib/before.p",
				"scope-cache/www/pages/page.p"),
				relativePaths(before.getPositionallyVisibleFiles()));
		assertFalse("^use[] ниже курсора не должен быть позиционно видим",
				before.getPositionallyVisibleFiles().contains(file("scope-cache/www/lib/future.p")));

		P3ScopeContext after = new P3ScopeContext(getProject(), page, afterOffset);
		assertEquals(List.of(
				"scope-cache/main_auto.p",
				"scope-cache/www/lib/main_used.p",
				"scope-cache/www/auto.p",
				"scope-cache/www/lib/root_auto_used.p",
				"scope-cache/www/pages/auto.p",
				"scope-cache/www/lib/nested_auto_used.p",
				"scope-cache/www/lib/directive_used.p",
				"scope-cache/www/lib/before.p",
				"scope-cache/www/lib/future.p",
				"scope-cache/www/pages/page.p"),
				relativePaths(after.getPositionallyVisibleFiles()));
		assertEquals("Offset прямого ^use[] должен совпадать с индексом",
				text.indexOf("/lib/future.p"),
				after.getUseOffset(file("scope-cache/www/lib/future.p")));

		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		P3ScopeContext allMethods = new P3ScopeContext(getProject(), page, beforeOffset);
		assertEquals("ALL_METHODS должен использовать общий упорядоченный список project files",
				P3ScopeContext.getAllProjectFiles(getProject()),
				allMethods.getMethodSearchFiles());
		assertFalse("ALL_METHODS не должен менять позиционный visible prefix",
				allMethods.getPositionallyVisibleFiles().contains(file("scope-cache/www/lib/future.p")));
	}

	public void testScopeParityKeepsReplaceAutouseAndPartialClassRules() throws Exception {
		setDocumentRoot("scope-rules/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-rules/www/classes/LazyItem.p",
				"@CLASS\n" +
						"LazyItem\n" +
						"@create[]\n" +
						"$result[$self]\n");
		createParser3FileInDir("scope-rules/www/lib/autoload.p",
				"@autouse[name]\n" +
						"^use[/classes/$name.p]\n");
		createParser3FileInDir("scope-rules/www/lib/WidgetFirst.p",
				"@CLASS\n" +
						"Widget\n" +
						"@first[]\n");
		createParser3FileInDir("scope-rules/www/lib/WidgetReplacement.p",
				"@CLASS\n" +
						"Widget\n" +
						"@replacement[]\n");

		String autouseText =
				"^use[/lib/autoload.p]\n" +
						"@CLASS\n" +
						"Widget\n" +
						"@before[]\n" +
						"$autouse_marker\n";
		VirtualFile autousePage = createParser3FileInDir("scope-rules/www/autouse_page.p", autouseText);
		P3ScopeContext autouseScope = new P3ScopeContext(
				getProject(), autousePage, autouseText.indexOf("$autouse_marker"));
		assertTrue("Видимый @autouse должен расширять class search",
				autouseScope.hasAutouse());
		assertTrue("@autouse должен разрешать конкретный class file",
				autouseScope.getClassSearchFilesForClass("LazyItem")
						.contains(file("scope-rules/www/classes/LazyItem.p")));
		assertNotNull("Partial class в текущем файле должен определяться по offset",
				autouseScope.getCurrentClass());
		assertEquals("Widget", autouseScope.getCurrentClass().getName());

		String replaceText =
				"^use[/lib/WidgetFirst.p]\n" +
						"@CLASS\n" +
						"Widget\n" +
						"@before[]\n" +
						"$before_marker\n" +
						"^use[/lib/WidgetReplacement.p;$.replace(true)]\n" +
						"$after_marker\n";
		VirtualFile page = createParser3FileInDir("scope-rules/www/replace_page.p", replaceText);
		P3ScopeContext before = new P3ScopeContext(
				getProject(), page, replaceText.indexOf("$before_marker"));
		assertFalse("Replace fixture не должен зависеть от @autouse",
				before.hasAutouse());
		assertNotNull("Partial class в текущем файле должен определяться по offset",
				before.getCurrentClass());
		assertEquals("Widget", before.getCurrentClass().getName());

		P3ScopeContext after = new P3ScopeContext(
				getProject(), page, replaceText.indexOf("$after_marker"));
		List<VirtualFile> widgetFiles = after.getClassSearchFilesForClass("Widget");
		assertFalse("replace-use должен убрать прежнюю часть класса из class search",
				widgetFiles.contains(file("scope-rules/www/lib/WidgetFirst.p")));
		assertTrue("replace-use должен оставить replacement class file",
				widgetFiles.contains(file("scope-rules/www/lib/WidgetReplacement.p")));
		assertTrue("Текущая partial-часть класса остаётся видимой после replace-use",
				widgetFiles.contains(page));
	}

	public void testScopeParityInvalidatesUnsavedUseEditIncludingSameLengthReplacement() throws Exception {
		setDocumentRoot("scope-unsaved/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile live = createParser3FileInDir("scope-unsaved/www/lib/live.p", "@live[]\n");
		VirtualFile next = createParser3FileInDir("scope-unsaved/www/lib/next.p", "@next[]\n");
		String text = "@main[]\n$marker\n";
		VirtualFile page = createParser3FileInDir("scope-unsaved/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);

		P3ScopeContext initial = new P3ScopeContext(
				getProject(), page, text.indexOf("$marker"));
		assertFalse(initial.getVisibleFiles().contains(live));

		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, "^use[/lib/live.p]\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		assertTrue("Use-правка должна оставаться несохранённой",
				FileDocumentManager.getInstance().isDocumentUnsaved(document));

		P3ScopeContext withLive = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertTrue("Несохранённый ^use[] должен сразу изменить visibility",
				withLive.getVisibleFiles().contains(live));
		assertFalse(withLive.getVisibleFiles().contains(next));

		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () -> {
			int start = document.getText().indexOf("live.p");
			document.replaceString(start, start + "live".length(), "next");
		});
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		P3ScopeContext withNext = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertFalse("Same-length use replacement не должен оставлять прежний target",
				withNext.getVisibleFiles().contains(live));
		assertTrue("Same-length use replacement должен показать новый target",
				withNext.getVisibleFiles().contains(next));
	}

	public void testUnsavedUseReplacementDoesNotDependOnStringHashCode() throws Exception {
		setDocumentRoot("scope-use-collision/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile first = createParser3FileInDir("scope-use-collision/www/lib/Aa.p", "@first[]\n");
		VirtualFile second = createParser3FileInDir("scope-use-collision/www/lib/BB.p", "@second[]\n");
		String text = "^use[/lib/Aa.p]\n@main[]\n$marker\n";
		VirtualFile page = createParser3FileInDir("scope-use-collision/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);
		assertEquals("Fixture должен воспроизводить коллизию String.hashCode()",
				"/lib/Aa.p".hashCode(), "/lib/BB.p".hashCode());

		P3ScopeContext before = new P3ScopeContext(
				getProject(), page, text.indexOf("$marker"));
		assertTrue(before.getVisibleFiles().contains(first));
		assertFalse(before.getVisibleFiles().contains(second));

		Document document = myFixture.getEditor().getDocument();
		int pathOffset = document.getText().indexOf("Aa.p");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(pathOffset, pathOffset + "Aa".length(), "BB"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext after = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertFalse("Коллизия hashCode не должна оставлять прежний use target",
				after.getVisibleFiles().contains(first));
		assertTrue("Коллизия hashCode не должна скрывать новый use target",
				after.getVisibleFiles().contains(second));
	}

	public void testExternalUseReplacementDoesNotDependOnStringHashCode() throws Exception {
		setDocumentRoot("scope-vfs-collision/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile first = createParser3FileInDir("scope-vfs-collision/www/lib/Aa.p", "@first[]\n");
		VirtualFile second = createParser3FileInDir("scope-vfs-collision/www/lib/BB.p", "@second[]\n");
		String text = "^use[/lib/Aa.p]\n@main[]\n";
		VirtualFile page = createParser3FileInDir("scope-vfs-collision/www/page.p", text);
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		assertEquals("Fixture должен воспроизводить коллизию String.hashCode()",
				"/lib/Aa.p".hashCode(), "/lib/BB.p".hashCode());
		assertTrue(visibility.getVisibleFiles(page).contains(first));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, text.replace("Aa.p", "BB.p"));
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		List<VirtualFile> after = visibility.getVisibleFiles(page);
		assertFalse("External save с hash-коллизией должен сбросить старый target",
				after.contains(first));
		assertTrue("External save с hash-коллизией должен показать новый target",
				after.contains(second));
	}

	public void testScopeParityShiftsFutureUseOffsetAfterOrdinaryPrefixEdit() throws Exception {
		setDocumentRoot("scope-offset/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-offset/www/lib/before.p", "@before[]\n");
		VirtualFile future = createParser3FileInDir("scope-offset/www/lib/future.p", "@future[]\n");
		String text =
				"^use[/lib/before.p]\n" +
						"@main[]\n" +
						"$prefix\n" +
						"^use[/lib/future.p]\n" +
						"$after\n";
		VirtualFile page = createParser3FileInDir("scope-offset/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);
		P3ScopeContext initial = new P3ScopeContext(
				getProject(), page, text.indexOf("$after"));
		int initialFutureOffset = initial.getUseOffset(future);

		Document document = myFixture.getEditor().getDocument();
		int insertOffset = document.getText().indexOf("$prefix") + "$prefix".length();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, "_typed"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext shifted = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$after"));
		assertEquals("Обычный prefix edit должен сдвинуть точный offset будущего ^use[]",
				initialFutureOffset + "_typed".length(),
				shifted.getUseOffset(future));
		int beforeFuture = document.getText().indexOf("^use[/lib/future.p]");
		P3ScopeContext before = new P3ScopeContext(getProject(), page, beforeFuture);
		assertFalse("Сдвиг offset не должен сделать будущий use видимым раньше времени",
				before.getPositionallyVisibleFiles().contains(future));
	}

	public void testOrdinaryDocumentSaveKeepsWarmScopeSnapshot() throws Exception {
		setDocumentRoot("scope-save/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-save/www/lib/shared.p", "@shared[]\n");
		String text =
				"^use[/lib/shared.p]\n" +
						"@main[]\n" +
						"$prefix\n" +
						"$marker\n";
		VirtualFile page = createParser3FileInDir("scope-save/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);

		P3ScopeContext before = new P3ScopeContext(
				getProject(), page, text.indexOf("$marker"));
		Document document = myFixture.getEditor().getDocument();
		int insertOffset = document.getText().indexOf("$prefix") + "$prefix".length();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, "_typed"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext afterEdit = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertSame("Неструктурная несохранённая правка должна сохранять cursor snapshot",
				before.getVariableSearchFiles(), afterEdit.getVariableSearchFiles());

		FileDocumentManager.getInstance().saveDocument(document);
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		P3ScopeContext afterSave = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertSame("Обычное сохранение не должно повторно сбрасывать тёплый scope snapshot",
				afterEdit.getVariableSearchFiles(), afterSave.getVariableSearchFiles());
	}

	public void testVariableIndexDoesNotReuseScopeFromPreviousLogicalSegmentAtSameOffset() throws Exception {
		setDocumentRoot("scope-segment/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile future = createParser3FileInDir("scope-segment/www/lib/future.p", "@future[]\n");
		String text =
				"$prefix\n" +
						"^use[/lib/future.p]\n" +
						"$after\n";
		VirtualFile page = createParser3FileInDir("scope-segment/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);

		int reusedOffset = text.indexOf("$after");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext afterUse = variableIndex.getScopeContextForCompletion(page, reusedOffset);
		assertTrue(afterUse.getPositionallyVisibleFiles().contains(future));

		Document document = myFixture.getEditor().getDocument();
		int useStart = document.getText().indexOf("^use");
		int insertOffset = document.getText().indexOf("$prefix") + 1;
		String padding = "x".repeat(reusedOffset - useStart + 2);
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, padding));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		assertTrue("Use boundary должна сдвинуться за прежний числовой offset",
				document.getText().indexOf("^use") > reusedOffset);
		P3ScopeContext beforeShiftedUse = variableIndex.getScopeContextForCompletion(page, reusedOffset);
		assertFalse("Scope cache не должен вернуть прежний segment для того же offset",
				beforeShiftedUse.getPositionallyVisibleFiles().contains(future));
	}

	public void testVariableIndexSegmentCacheKeepsExactRequestedCursorOffset() throws Exception {
		setDocumentRoot("scope-exact-offset/www");
		String text = "@main[]\n$first\n$second\n";
		VirtualFile page = createParser3FileInDir("scope-exact-offset/www/page.p", text);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		int firstOffset = text.indexOf("$first");
		int secondOffset = text.indexOf("$second");

		P3ScopeContext first = variableIndex.getScopeContextForCompletion(page, firstOffset);
		P3ScopeContext second = variableIndex.getScopeContextForCompletion(page, secondOffset);

		assertEquals(firstOffset, first.getCursorOffset());
		assertEquals("Segment cache должен вернуть view с точным запрошенным offset",
				secondOffset, second.getCursorOffset());
		assertSame("Один structural segment должен переиспользовать immutable scope facts",
				first.getVariableSearchFiles(), second.getVariableSearchFiles());
	}

	public void testReplaceUseClassSearchIsIsolatedAtExactCursorBoundary() throws Exception {
		setDocumentRoot("scope-replace-boundary/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile first = createParser3FileInDir("scope-replace-boundary/www/lib/WidgetFirst.p",
				"@CLASS\nWidget\n@first[]\n");
		createParser3FileInDir("scope-replace-boundary/www/lib/WidgetReplacement.p",
				"@CLASS\nWidget\n@replacement[]\n");
		String replaceCall = "^use[/lib/WidgetReplacement.p;$.replace(true)]";
		String text =
				"^use[/lib/WidgetFirst.p]\n" +
						"@CLASS\nWidget\n@main[]\n" +
						replaceCall + "\n" +
						"$marker\n";
		VirtualFile page = createParser3FileInDir("scope-replace-boundary/www/page.p", text);
		int replaceStart = text.indexOf(replaceCall);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());

		P3ScopeContext before = variableIndex.getScopeContextForCompletion(page, replaceStart);
		assertTrue("До символа ^ прежняя partial-часть должна быть видимой",
				before.getClassSearchFilesForClass("Widget").contains(first));

		P3ScopeContext afterCaretPassed = variableIndex.getScopeContextForCompletion(
				page, replaceStart + 1);
		assertFalse("После символа ^ replace-use уже не должен переиспользовать class scope до вызова",
				afterCaretPassed.getClassSearchFilesForClass("Widget").contains(first));
		try {
			afterCaretPassed.getClassSearchFilesForClass("Widget").add(page);
			fail("Разделяемый class-search result должен быть immutable");
		} catch (UnsupportedOperationException expected) {
			// Ожидаемый контракт immutable snapshot.
		}
	}

	public void testExternalSameLengthMethodRenameInvalidatesCurrentClassSnapshot() throws Exception {
		setDocumentRoot("scope-method-rename/www");
		String beforeText =
				"@CLASS\nWidget\n" +
						"@alpha[]\n" +
						"$marker\n";
		String afterText = beforeText.replace("alpha", "bravo");
		VirtualFile page = createParser3FileInDir("scope-method-rename/www/Widget.p", beforeText);
		int cursorOffset = beforeText.indexOf("$marker");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext before = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(before.getCurrentClass());
		assertTrue(before.getCurrentClass().getMethods().stream()
				.anyMatch(method -> method.getName().equals("alpha")));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, afterText);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(after.getCurrentClass());
		assertFalse("Same-length rename не должен оставлять старый метод в currentClass",
				after.getCurrentClass().getMethods().stream()
						.anyMatch(method -> method.getName().equals("alpha")));
		assertTrue("Same-length rename должен показать новый метод в currentClass",
				after.getCurrentClass().getMethods().stream()
						.anyMatch(method -> method.getName().equals("bravo")));
	}

	public void testUnsavedSameLengthMethodRenameInvalidatesCurrentClassSnapshot() throws Exception {
		setDocumentRoot("scope-method-unsaved/www");
		String text =
				"@CLASS\nWidget\n" +
						"@alpha[]\n" +
						"$marker\n";
		VirtualFile page = createParser3FileInDir("scope-method-unsaved/www/Widget.p", text);
		int cursorOffset = text.indexOf("$marker");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext before = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(before.getCurrentClass());
		assertTrue(before.getCurrentClass().getMethods().stream()
				.anyMatch(method -> method.getName().equals("alpha")));

		myFixture.configureFromExistingVirtualFile(page);
		Document document = myFixture.getEditor().getDocument();
		int methodOffset = document.getText().indexOf("alpha");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(methodOffset, methodOffset + "alpha".length(), "bravo"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		var directClass = P3ClassIndex.getInstance(getProject())
				.findClassAtOffset(page, cursorOffset);
		assertNotNull(directClass);
		assertTrue("Предусловие: прямой class index должен видеть committed unsaved method",
				directClass.getMethods().stream()
						.anyMatch(method -> method.getName().equals("bravo")));
		P3ScopeContext after = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(after.getCurrentClass());
		assertFalse("Scope snapshot не должен оставлять старое имя метода",
				after.getCurrentClass().getMethods().stream()
						.anyMatch(method -> method.getName().equals("alpha")));
		assertTrue("Scope snapshot должен показать новое имя метода",
				after.getCurrentClass().getMethods().stream()
						.anyMatch(method -> method.getName().equals("bravo")));
	}

	public void testExternalMethodDocumentationSaveInvalidatesCurrentClassMetadata() throws Exception {
		setDocumentRoot("scope-method-doc/www");
		String beforeText =
				"@CLASS\nWidget\n" +
						"####################\n" +
						"# Старое описание\n" +
						"####################\n" +
						"@alpha[]\n" +
						"$marker\n";
		String afterText = beforeText.replace("Старое", "Новое ");
		VirtualFile page = createParser3FileInDir("scope-method-doc/www/Widget.p", beforeText);
		int cursorOffset = beforeText.indexOf("$marker");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext before = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(before.getCurrentClass());
		assertTrue(before.getCurrentClass().getMethods().stream()
				.anyMatch(method -> method.getName().equals("alpha")
						&& method.getDocText() != null
						&& method.getDocText().contains("Старое описание")));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, afterText);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = variableIndex.getScopeContextForCompletion(page, cursorOffset);
		assertNotNull(after.getCurrentClass());
		assertTrue("Scope snapshot должен обновить документацию метода без structural edit",
				after.getCurrentClass().getMethods().stream()
						.anyMatch(method -> method.getName().equals("alpha")
								&& method.getDocText() != null
								&& method.getDocText().contains("Новое  описание")));
	}

	public void testInitialStructureReadRetriesAfterConcurrentFileChange() throws Exception {
		String beforeText = "@main[]\n^use[/lib/old.p]\n$marker\n";
		String afterText = "@main[]\n^use[/lib/new.p]\n$marker\n";
		BlockingLightVirtualFile page = new BlockingLightVirtualFile("page.p", beforeText);
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());

		CompletableFuture<Void> initialRead = CompletableFuture.runAsync(() ->
				cache.getSegmentToken(page, beforeText.length()));
		assertTrue("Первичное чтение scope должно войти в контролируемое окно гонки",
				page.awaitReadStarted());
		page.setContent(this, afterText, false);
		page.releaseRead();
		initialRead.get(10, TimeUnit.SECONDS);

		Object structure = readPrivateMap(cache, "structures").get(page);
		assertNotNull(structure);
		java.lang.reflect.Field usePathsField = structure.getClass().getDeclaredField("usePaths");
		usePathsField.setAccessible(true);
		@SuppressWarnings("unchecked")
		Set<String> usePaths = (Set<String>) usePathsField.get(structure);
		assertEquals("Старый parse нельзя публиковать под новым file stamp",
				Set.of("/lib/new.p"), usePaths);
	}

	public void testOffsetTrackerRebaseKeepsExactUseOffsetAndScopeGeneration() throws Exception {
		setDocumentRoot("scope-rebase/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile used = createParser3FileInDir("scope-rebase/www/lib/used.p", "@used[]\n");
		String text = "$prefix\n^use[/lib/used.p]\n$after\n";
		VirtualFile page = createParser3FileInDir("scope-rebase/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext before = variableIndex.getScopeContextForCompletion(
				page, text.indexOf("$after"));
		int initialUseOffset = before.getUseOffset(used);
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		Object structureBefore = readPrivateMap(cache, "structures").get(page);
		assertNotNull(structureBefore);
		Object semanticFingerprintBefore = readPrivateField(
				structureBefore, "semanticFingerprint");
		Object useFingerprintBefore = readPrivateField(structureBefore, "useFingerprint");

		Document document = myFixture.getEditor().getDocument();
		for (int i = 0; i < 260; i++) {
			WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
					document.insertString(1, "x"));
		}
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext after = variableIndex.getScopeContextForCompletion(
				page, document.getText().indexOf("$after"));
		assertEquals("Rebase журнала не должен терять точный offset ^use[]",
				initialUseOffset + 260,
				after.getUseOffset(used));
		assertTrue("Rebase журнала не должен менять видимость подключённого файла",
				after.getPositionallyVisibleFiles().contains(used));
		Object structureAfter = readPrivateMap(cache, "structures").get(page);
		assertNotNull(structureAfter);
		assertSame("Обычные правки не должны повторно разбирать semantic facts файла",
				semanticFingerprintBefore,
				readPrivateField(structureAfter, "semanticFingerprint"));
		assertSame("Обычные правки не должны повторно разбирать use facts файла",
				useFingerprintBefore,
				readPrivateField(structureAfter, "useFingerprint"));
	}

	public void testStructuralDocumentEditDefersFullStructureParseUntilScopeRequest() throws Exception {
		setDocumentRoot("scope-lazy-structure/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile used = createParser3FileInDir(
				"scope-lazy-structure/www/lib/used.p", "@used[]\n");
		VirtualFile page = createParser3FileInDir(
				"scope-lazy-structure/www/page.p", "@main[]\n$marker\n");
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		cache.getSegmentToken(page, (int) page.getLength());
		assertTrue(readPrivateMap(cache, "structures").containsKey(page));

		myFixture.configureFromExistingVirtualFile(page);
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, "^use[/lib/used.p]\n"));

		assertFalse("DocumentListener не должен синхронно разбирать весь файл",
				readPrivateMap(cache, "structures").containsKey(page));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		P3ScopeContext rebuilt = new P3ScopeContext(
				getProject(), page, document.getTextLength());
		assertTrue("Ленивый rebuild должен сразу увидеть несохранённый ^use[]",
				rebuilt.getPositionallyVisibleFiles().contains(used));
	}

	public void testCommentedUseAndClassCallDoNotSplitScopeSegment() {
		String text =
				"$before\n" +
						"#^use[/lib/ignored.p]\n" +
						"#^Widget::create[]\n" +
						"^rem{^use[/lib/also-ignored.p] ^Widget::create[]}\n" +
						"$after\n";
		VirtualFile page = createParser3FileInDir(
				"scope-comment-boundaries/www/page.p", text);
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());

		assertEquals("Вызовы внутри комментариев не должны создавать cursor segment",
				cache.getSegmentToken(page, text.indexOf("$before") + 1),
				cache.getSegmentToken(page, text.indexOf("$after") + 1));
	}

	public void testUnsavedMethodBodyEditRefreshesInferredResult() throws Exception {
		setDocumentRoot("scope-method-result-unsaved/www");
		String beforeText =
				"@CLASS\nWidget\n" +
						"@alpha[]\n" +
						"$result[^hash::create[]]\n" +
						"@main[]\n$marker\n";
		VirtualFile page = createParser3FileInDir(
				"scope-method-result-unsaved/www/Widget.p", beforeText);
		int cursorOffset = beforeText.indexOf("$marker");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		assertEquals("hash", inferredResultType(
				variableIndex.getScopeContextForCompletion(page, cursorOffset), "alpha"));

		myFixture.configureFromExistingVirtualFile(page);
		Document document = myFixture.getEditor().getDocument();
		int resultOffset = document.getText().indexOf("^hash::create[]");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(
						resultOffset,
						resultOffset + "^hash::create[]".length(),
						"^date::now[]"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		assertEquals("Несохранённое тело метода должно обновить inferred result",
				"date",
				inferredResultType(variableIndex.getScopeContextForCompletion(
						page, document.getText().indexOf("$marker")), "alpha"));
	}

	public void testSavedMethodBodyEditRefreshesInferredResult() throws Exception {
		setDocumentRoot("scope-method-result-save/www");
		String beforeText =
				"@CLASS\nWidget\n" +
						"@alpha[]\n" +
						"$result[^hash::create[]]\n" +
						"@main[]\n$marker\n";
		String afterText = beforeText.replace("^hash::create[]", "^date::now[]");
		VirtualFile page = createParser3FileInDir(
				"scope-method-result-save/www/Widget.p", beforeText);
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		assertEquals("hash", inferredResultType(variableIndex.getScopeContextForCompletion(
				page, beforeText.indexOf("$marker")), "alpha"));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, afterText);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		assertEquals("Сохранённое тело метода должно обновить inferred result",
				"date",
				inferredResultType(variableIndex.getScopeContextForCompletion(
						page, afterText.indexOf("$marker")), "alpha"));
	}

	public void testReverseUseTargetInvalidatesAfterCallerUseReplacement() throws Exception {
		setDocumentRoot("scope-reverse/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile target = createParser3FileInDir("scope-reverse/www/lib/target.p",
				"@main[]\n$target_marker\n");
		createParser3FileInDir("scope-reverse/www/lib/other.p", "@main[]\n");
		VirtualFile caller = createParser3FileInDir("scope-reverse/www/caller.p",
				"@main[]\n$caller_before[1]\n^use[/lib/target.p]\n");

		P3ScopeContext before = new P3ScopeContext(getProject(), target, 10);
		assertTrue("Target scope должен видеть prefix caller-а до обратного ^use[]",
				before.getVariableSearchFiles().contains(caller));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(caller,
						"@main[]\n$caller_before[1]\n^use[/lib/other.p]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = new P3ScopeContext(getProject(), target, 10);
		assertFalse("Замена caller use должна убрать caller из reverse target scope",
				after.getVariableSearchFiles().contains(caller));
	}

	public void testReverseUseTargetInvalidatesWhenCallerStartsUsingIt() throws Exception {
		setDocumentRoot("scope-reverse-add/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile target = createParser3FileInDir("scope-reverse-add/www/lib/target.p",
				"@main[]\n$target_marker\n");
		createParser3FileInDir("scope-reverse-add/www/lib/other.p", "@main[]\n");
		VirtualFile caller = createParser3FileInDir("scope-reverse-add/www/caller.p",
				"@main[]\n$caller_before[1]\n^use[/lib/other.p]\n");

		P3ScopeContext before = new P3ScopeContext(getProject(), target, 10);
		assertFalse(before.getVariableSearchFiles().contains(caller));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(caller,
						"@main[]\n$caller_before[1]\n^use[/lib/target.p]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = new P3ScopeContext(getProject(), target, 10);
		assertTrue("Новый caller use должен добавить caller в reverse target scope",
				after.getVariableSearchFiles().contains(caller));
	}

	public void testReverseUseSourceMaxOffsetTracksOrdinaryCallerEdit() throws Exception {
		setDocumentRoot("scope-reverse-offset/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile target = createParser3FileInDir("scope-reverse-offset/www/lib/target.p",
				"@main[]\n$target_marker\n");
		String callerText = "@main[]\n$caller_before[1]\n^use[/lib/target.p]\n";
		VirtualFile caller = createParser3FileInDir("scope-reverse-offset/www/caller.p", callerText);

		P3ScopeContext before = new P3ScopeContext(getProject(), target, 10);
		int beforeMaxOffset = before.getVariableSourceMaxOffset(caller);
		assertEquals(callerText.indexOf("/lib/target.p"), beforeMaxOffset);

		myFixture.configureFromExistingVirtualFile(caller);
		Document document = myFixture.getEditor().getDocument();
		String padding = "typed_";
		int insertOffset = document.getText().indexOf("$caller_before");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(insertOffset, padding));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext after = new P3ScopeContext(getProject(), target, 10);
		assertEquals("Reverse sourceMaxOffset должен учитывать несохранённый сдвиг caller-а",
				beforeMaxOffset + padding.length(),
				after.getVariableSourceMaxOffset(caller));
	}

	public void testReverseDependencyGenerationsContainOnlyTrackedScopeFiles() throws Exception {
		setDocumentRoot("scope-reverse-bound/www");
		createParser3FileInDir("scope-reverse-bound/www/lib/first.p", "@first[]\n");
		createParser3FileInDir("scope-reverse-bound/www/lib/second.p", "@second[]\n");
		String text = "^use[/lib/first.p]\n@main[]\n";
		VirtualFile caller = createParser3FileInDir("scope-reverse-bound/www/caller.p", text);
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		cache.getSegmentToken(caller, text.length());
		myFixture.configureFromExistingVirtualFile(caller);

		Document document = myFixture.getEditor().getDocument();
		int pathOffset = document.getText().indexOf("first.p");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(pathOffset, pathOffset + "first".length(), "second"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		Map<?, ?> structures = readPrivateMap(cache, "structures");
		Map<?, ?> generations = readPrivateMap(cache, "reverseDependencyGenerations");
		assertTrue("Reverse generations не должны удерживать файлы без scope snapshot",
				structures.keySet().containsAll(generations.keySet()));
	}

	public void testLateReverseDependencyRegistrationDoesNotRetainEvictedTarget() throws Exception {
		setDocumentRoot("scope-reverse-orphan/www");
		VirtualFile target = createParser3FileInDir(
				"scope-reverse-orphan/www/target.p", "@target[]\n");
		VirtualFile caller = createParser3FileInDir(
				"scope-reverse-orphan/www/caller.p", "@caller[]\n");
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		assertFalse(readPrivateMap(cache, "structures").containsKey(target));

		java.lang.reflect.Method register = P3ScopeSnapshotCache.class.getDeclaredMethod(
				"registerReverseDependencies", VirtualFile.class, Set.class);
		register.setAccessible(true);
		register.invoke(cache, target, Set.of(caller));

		assertFalse("Вытесненный target нельзя возвращать в reverse graph",
				readPrivateMap(cache, "reverseCallersByTarget").containsKey(target));
		assertFalse("Caller не должен удерживать orphan target",
				readPrivateMap(cache, "reverseTargetsByCaller").containsKey(caller));
	}

	public void testSharedScopeContextUsesConcurrentInheritedLocalsFallbackCache() throws Exception {
		setDocumentRoot("scope-concurrent/www");
		VirtualFile page = createParser3FileInDir("scope-concurrent/www/page.p", "@main[]\n$value[1]\n");
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext context = variableIndex.getScopeContextForCompletion(page, (int) page.getLength());

		java.lang.reflect.Field field = P3ScopeContext.class
				.getDeclaredField("inheritedMainLocalsFallbackCache");
		field.setAccessible(true);
		assertEquals("Один cached context должен использовать bounded потокобезопасный memo-cache",
				"P3BoundedCache", field.get(context).getClass().getSimpleName());
		java.lang.reflect.Field classCacheField = P3ScopeContext.class
				.getDeclaredField("classSearchFilesForClass");
		classCacheField.setAccessible(true);
		assertEquals("Per-class memo-cache тоже должен иметь жёсткий предел",
				"P3BoundedCache", classCacheField.get(context).getClass().getSimpleName());
		java.lang.reflect.Field classSearchField = P3ScopeContext.class
				.getDeclaredField("classSearchFiles");
		assertTrue("Lazy class-search memo cached context должен публиковаться через volatile",
				java.lang.reflect.Modifier.isVolatile(classSearchField.getModifiers()));
	}

	public void testInheritedMainLocalsCacheInvalidatesAfterUnsavedOptionsValueEdit() throws Exception {
		setDocumentRoot("scope-effective/www");
		VirtualFile mainAuto = createParser3FileInDir("scope-effective/main_auto.p",
				"@OPTIONS\nlocals\n\n@auto[]\n");
		setMainAuto("scope-effective/main_auto.p");
		VirtualFile page = createParser3FileInDir("scope-effective/www/page.p",
				"@main[]\n$value[1]\n");
		int pageOffset = (int) page.getLength();
		P3EffectiveScopeService service = P3EffectiveScopeService.getInstance(getProject());
		assertTrue("Main-auto @OPTIONS locals должен наследоваться текущим MAIN-файлом",
				service.hasInheritedMainLocals(page, pageOffset));

		myFixture.configureFromExistingVirtualFile(mainAuto);
		Document document = myFixture.getEditor().getDocument();
		int optionOffset = document.getText().indexOf("locals");
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.replaceString(optionOffset, optionOffset + "locals".length(), "static"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		assertFalse("Несохранённая смена значения @OPTIONS должна инвалидировать effective scope",
				service.hasInheritedMainLocals(page, pageOffset));
	}

	public void testInheritedMainLocalsCacheInvalidatesAfterExternalOptionsSave() throws Exception {
		setDocumentRoot("scope-effective-save/www");
		VirtualFile mainAuto = createParser3FileInDir("scope-effective-save/main_auto.p",
				"@OPTIONS\nlocals\n\n@auto[]\n");
		setMainAuto("scope-effective-save/main_auto.p");
		VirtualFile page = createParser3FileInDir("scope-effective-save/www/page.p",
				"@main[]\n$value[1]\n");
		int pageOffset = (int) page.getLength();
		P3EffectiveScopeService service = P3EffectiveScopeService.getInstance(getProject());
		assertTrue(service.hasInheritedMainLocals(page, pageOffset));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(mainAuto, "@OPTIONS\nstatic\n\n@auto[]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		assertFalse("Внешний save значения @OPTIONS должен инвалидировать effective scope",
				service.hasInheritedMainLocals(page, pageOffset));
	}

	public void testExternalDependencyBodySaveKeepsWarmScopeSnapshot() throws Exception {
		setDocumentRoot("scope-effective-plain-save/www");
		VirtualFile mainAuto = createParser3FileInDir("scope-effective-plain-save/main_auto.p",
				"@OPTIONS\nlocals\n\n@helper[]\n$value[before]\n");
		setMainAuto("scope-effective-plain-save/main_auto.p");
		VirtualFile page = createParser3FileInDir("scope-effective-plain-save/www/page.p",
				"@main[]\n$value[1]\n");
		int pageOffset = (int) page.getLength();
		P3VariableIndex variableIndex = P3VariableIndex.getInstance(getProject());
		P3ScopeContext before = variableIndex.getScopeContextForCompletion(page, pageOffset);

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(mainAuto,
						"@OPTIONS\nlocals\n\n@helper[]\n$value[after]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = variableIndex.getScopeContextForCompletion(page, pageOffset);
		assertSame("Обычный save тела dependency не должен сбрасывать scope root",
				before.getVariableSearchFiles(), after.getVariableSearchFiles());
		assertTrue(P3EffectiveScopeService.getInstance(getProject())
				.hasInheritedMainLocals(page, pageOffset));
	}

	public void testExternalUntrackedDependencyChangeKeepsPendingVisibilityFingerprint() throws Exception {
		setDocumentRoot("scope-pending-fingerprint/www");
		VirtualFile extra = createParser3FileInDir(
				"scope-pending-fingerprint/www/lib/extra.p", "@extra[]\n");
		VirtualFile dependency = createParser3FileInDir(
				"scope-pending-fingerprint/www/lib/dependency.p", "@dependency[]\n");
		VirtualFile root = createParser3FileInDir(
				"scope-pending-fingerprint/www/root.p",
				"^use[/lib/dependency.p]\n@main[]\n");
		VirtualFile reverseTarget = createParser3FileInDir(
				"scope-pending-fingerprint/www/lib/reverse_target.p", "@main[]\n");
		createParser3FileInDir(
				"scope-pending-fingerprint/www/reverse_caller.p",
				"@main[]\n^use[/lib/reverse_target.p]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		assertTrue(visibility.getVisibleFiles(root).contains(dependency));
		assertFalse(visibility.getVisibleFiles(root).contains(extra));

		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		new P3ScopeContext(getProject(), reverseTarget, (int) reverseTarget.getLength());
		assertFalse(readPrivateMap(cache, "reverseCallersByTarget").isEmpty());
		// Общие USE-факты теперь прогревают структуру; воспроизводим вытеснение dependency из кеша.
		readPrivateMap(cache, "structures").remove(dependency);
		assertFalse("Dependency должна оставаться untracked до внешнего save",
				readPrivateMap(cache, "structures").containsKey(dependency));

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(dependency, "^use[/lib/extra.p]\n@dependency[]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		assertTrue("Before-fingerprint нельзя терять, если другой listener начал tracking файла",
				visibility.getVisibleFiles(root).contains(extra));
	}

	public void testDirectVisibilityCacheInvalidatesForUnsavedUseBeforeScopeServiceIsNeeded() throws Exception {
		setDocumentRoot("scope-direct/www");
		VirtualFile live = createParser3FileInDir("scope-direct/www/lib/live.p", "@live[]\n");
		VirtualFile page = createParser3FileInDir("scope-direct/www/page.p", "@main[]\n$marker\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		assertFalse(visibility.getVisibleFiles(page).contains(live));

		myFixture.configureFromExistingVirtualFile(page);
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, "^use[/lib/live.p]\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		assertTrue("Прямой visibility cache должен учитывать несохранённый ^use[]",
				visibility.getVisibleFiles(page).contains(live));
	}

	public void testUnsavedMultilineUsePathInvalidatesScopeFromBlankBlockLine() throws Exception {
		setDocumentRoot("scope-block-use/www");
		VirtualFile live = createParser3FileInDir("scope-block-use/www/lib/live.p", "@live[]\n");
		String text = "@USE\n\n@main[]\n$marker\n";
		VirtualFile page = createParser3FileInDir("scope-block-use/www/page.p", text);
		myFixture.configureFromExistingVirtualFile(page);
		P3ScopeContext before = new P3ScopeContext(
				getProject(), page, text.indexOf("$marker"));
		assertFalse(before.getVisibleFiles().contains(live));

		Document document = myFixture.getEditor().getDocument();
		int pathOffset = document.getText().indexOf('\n') + 1;
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(pathOffset, "/lib/live.p"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);

		P3ScopeContext after = new P3ScopeContext(
				getProject(), page, document.getText().indexOf("$marker"));
		assertTrue("Новый путь на пустой строке @USE должен сразу изменить scope",
				after.getVisibleFiles().contains(live));
	}

	public void testSavedClassAndBaseNamesOnFollowingLinesInvalidateCursorScope() throws Exception {
		setDocumentRoot("scope-class-lines/www");
		String beforeText =
				"@CLASS\n" +
						"Alpha\n" +
						"@BASE\n" +
						"BaseOne\n" +
						"@main[]\n" +
						"$marker\n";
		VirtualFile page = createParser3FileInDir("scope-class-lines/www/page.p", beforeText);
		P3ScopeContext before = new P3ScopeContext(
				getProject(), page, beforeText.indexOf("$marker"));
		assertNotNull(before.getCurrentClass());
		assertEquals("Alpha", before.getCurrentClass().getName());
		assertEquals("BaseOne", before.getCurrentClass().getBaseClassName());

		String afterText = beforeText.replace("Alpha", "Bravo").replace("BaseOne", "BaseTwo");
		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(page, afterText);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		P3ScopeContext after = new P3ScopeContext(
				getProject(), page, afterText.indexOf("$marker"));
		assertNotNull(after.getCurrentClass());
		assertEquals("Bravo", after.getCurrentClass().getName());
		assertEquals("BaseTwo", after.getCurrentClass().getBaseClassName());
	}

	public void testVisibilityInvalidatesOnlyChangedFileAndReverseDependants() throws Exception {
		setDocumentRoot("scope-dependants/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile extra = createParser3FileInDir("scope-dependants/www/lib/extra.p", "@extra[]\n");
		VirtualFile shared = createParser3FileInDir("scope-dependants/www/lib/shared.p", "@shared[]\n");
		VirtualFile dependant = createParser3FileInDir("scope-dependants/www/dependant.p",
				"^use[/lib/shared.p]\n@main[]\n");
		VirtualFile independent = createParser3FileInDir("scope-dependants/www/independent.p", "@main[]\n");

		ru.artlebedev.parser3.visibility.P3VisibilityService visibility =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(getProject());
		List<VirtualFile> dependantBefore = visibility.getVisibleFiles(dependant);
		List<VirtualFile> independentBefore = visibility.getVisibleFiles(independent);

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				VfsUtil.saveText(shared, "^use[/lib/extra.p]\n@shared[]\n");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());

		List<VirtualFile> dependantAfter = visibility.getVisibleFiles(dependant);
		List<VirtualFile> independentAfter = visibility.getVisibleFiles(independent);
		assertNotSame("Изменённый use-граф должен сбросить dependant root",
				dependantBefore, dependantAfter);
		assertTrue("Reverse dependant должен увидеть новый transitive use",
				dependantAfter.contains(extra));
		assertSame("Независимый root не должен терять cache entry",
				independentBefore, independentAfter);
	}

	public void testTopologyInvalidationUsesOneGlobalGenerationWithoutUpdatingEveryRoot() throws Exception {
		setDocumentRoot("scope-topology/www");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		List<VirtualFile> pages = new java.util.ArrayList<>();
		for (int i = 0; i < 32; i++) {
			pages.add(createParser3FileInDir(
					"scope-topology/www/page_" + i + ".p",
					"@main[]\n$value[" + i + "]\n"));
		}
		for (VirtualFile page : pages) {
			visibility.getVisibleFiles(page);
			visibility.invalidateForFile(page);
		}

		Map<?, ?> generations = readPrivateMap(visibility, "visibilityGenerations");
		Map<Object, Long> beforeValues = atomicLongValues(generations);
		long beforePublicGeneration = visibility.getVisibilityGeneration(pages.get(0));
		createParser3FileInDir("scope-topology/www/new_file.p", "@new_file[]\n");
		long afterPublicGeneration = visibility.getVisibilityGeneration(pages.get(0));

		assertEquals("Topology invalidation не должна обходить и перезаписывать каждую root-generation",
				beforeValues, atomicLongValues(generations));
		assertTrue("Один global generation должен инвалидировать все прежние root tokens",
				afterPublicGeneration != beforePublicGeneration);
	}

	public void testTopologyInvalidationDropsReverseGraphBeforeUnrelatedFilesAreCreated() throws Exception {
		setDocumentRoot("scope-topology-reverse/www");
		VirtualFile target = createParser3FileInDir(
				"scope-topology-reverse/www/lib/target.p",
				"@main[]\n$target_value[1]\n");
		createParser3FileInDir(
				"scope-topology-reverse/www/caller.p",
				"@main[]\n^use[/lib/target.p]\n");
		P3ScopeSnapshotCache cache = P3ScopeSnapshotCache.getInstance(getProject());
		new P3ScopeContext(getProject(), target, (int) target.getLength());
		assertFalse("Fixture должен построить reverse-use граф",
				readPrivateMap(cache, "reverseCallersByTarget").isEmpty());

		createParser3FileInDir(
				"scope-topology-reverse/www/unrelated.p",
				"@unrelated[]\n$value[1]\n");

		assertTrue("Global topology generation делает прежний reverse-граф устаревшим",
				readPrivateMap(cache, "reverseCallersByTarget").isEmpty());
		assertTrue("Caller-to-target граф должен очищаться тем же topology-event",
				readPrivateMap(cache, "reverseTargetsByCaller").isEmpty());
	}

	public void testDirectoryRenameInvalidatesParser3Topology() throws Exception {
		setDocumentRoot("scope-directory-topology/www");
		VirtualFile target = createParser3FileInDir(
				"scope-directory-topology/www/lib/original/target.p", "@target[]\n");
		VirtualFile page = createParser3FileInDir(
				"scope-directory-topology/www/page.p", "@main[]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		visibility.getVisibleFiles(page);
		long beforeGeneration = visibility.getVisibilityGeneration(page);
		VirtualFile directory = target.getParent();
		assertNotNull(directory);

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				directory.rename(this, "renamed");
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});

		assertTrue("Переименование каталога с Parser3-файлами должно менять topology generation",
				visibility.getVisibilityGeneration(page) != beforeGeneration);
	}

	public void testEmptyDirectoryCreationDoesNotInvalidateParser3Topology() throws Exception {
		setDocumentRoot("scope-empty-directory/www");
		VirtualFile page = createParser3FileInDir(
				"scope-empty-directory/www/page.p", "@main[]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		visibility.getVisibleFiles(page);
		long beforeGeneration = visibility.getVisibilityGeneration(page);

		createDirectory("scope-empty-directory/www/empty");

		assertEquals("Пустой новый каталог не меняет Parser3 topology",
				beforeGeneration, visibility.getVisibilityGeneration(page));
	}

	public void testAbsoluteConfiguredPathsAreRecognizedOutsideProjectContent() throws Exception {
		java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("parser3-configured-root-");
		java.nio.file.Path filePath = directory.resolve("main_auto.p");
		java.nio.file.Files.writeString(filePath, "@configured[]\n", java.nio.charset.StandardCharsets.UTF_8);
		VirtualFile configuredFile = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
				.refreshAndFindFileByNioFile(filePath);
		assertNotNull(configuredFile);
		try {
			java.lang.reflect.Method relevant = P3VisibilityService.class.getDeclaredMethod(
					"isRelevantParser3ProjectFile", com.intellij.openapi.project.Project.class,
					String.class, VirtualFile.class);
			relevant.setAccessible(true);

			getSettings().setDocumentRootPath(directory.toString());
			assertTrue("Обычный абсолютный document_root должен совпадать с file path",
					(Boolean) relevant.invoke(null, getProject(), configuredFile.getPath(), configuredFile));

			getSettings().setDocumentRootPath(null);
			getSettings().setMainAutoPath(filePath.toString());
			assertTrue("Обычный абсолютный main_auto должен совпадать с file path",
					(Boolean) relevant.invoke(null, getProject(), configuredFile.getPath(), configuredFile));
		} finally {
			java.nio.file.Files.deleteIfExists(filePath);
			java.nio.file.Files.deleteIfExists(directory);
		}
	}

	public void testForeignParser3VfsEventDoesNotInvalidateProjectScope() throws Exception {
		setDocumentRoot("scope-foreign/www");
		VirtualFile page = createParser3FileInDir(
				"scope-foreign/www/page.p", "@main[]\n$value[1]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		visibility.getVisibleFiles(page);
		long beforeGeneration = visibility.getVisibilityGeneration(page);
		java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("parser3-foreign-project-");
		VirtualFile foreignFile = null;
		try {
			VirtualFile foreignDirectory = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
					.refreshAndFindFileByNioFile(directory);
			assertNotNull(foreignDirectory);
			VirtualFile[] created = new VirtualFile[1];
			ApplicationManager.getApplication().runWriteAction(() -> {
				try {
					created[0] = foreignDirectory.createChildData(this, "foreign.p");
					VfsUtil.saveText(created[0], "@foreign[]\n");
				} catch (java.io.IOException exception) {
					throw new RuntimeException(exception);
				}
			});
			foreignFile = created[0];
			assertEquals("VFS-событие Parser3-файла вне проекта не должно сбрасывать scope",
					beforeGeneration, visibility.getVisibilityGeneration(page));
			assertFalse("Чужой Parser3-файл не должен попадать в project scope cache",
					readPrivateMap(P3ScopeSnapshotCache.getInstance(getProject()), "structures")
							.containsKey(foreignFile));
		} finally {
			VirtualFile fileToDelete = foreignFile;
			if (fileToDelete != null && fileToDelete.isValid()) {
				ApplicationManager.getApplication().runWriteAction(() -> {
					try {
						fileToDelete.delete(this);
					} catch (java.io.IOException exception) {
						throw new RuntimeException(exception);
					}
				});
			}
			java.nio.file.Files.deleteIfExists(directory);
		}
	}

	public void testKnownExternalVisibilityDependencyInvalidatesProjectScope() throws Exception {
		setDocumentRoot("scope-external-dependency/www");
		VirtualFile page = createParser3FileInDir(
				"scope-external-dependency/www/page.p", "@main[]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		visibility.getVisibleFiles(page);
		java.nio.file.Path directory = java.nio.file.Files.createTempDirectory(
				"parser3-known-external-");
		java.nio.file.Path filePath = directory.resolve("shared.p");
		java.nio.file.Files.writeString(
				filePath, "@OPTIONS\nlocals\n", java.nio.charset.StandardCharsets.UTF_8);
		VirtualFile externalFile = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
				.refreshAndFindFileByNioFile(filePath);
		assertNotNull(externalFile);
		@SuppressWarnings("unchecked")
		Map<VirtualFile, Set<VirtualFile>> dependencies =
				(Map<VirtualFile, Set<VirtualFile>>) (Map<?, ?>) readPrivateMap(
						visibility, "dependencyRoots");
		dependencies.put(externalFile, Set.of(page));
		long beforeGeneration = visibility.getVisibilityGeneration(page);

		try {
			ApplicationManager.getApplication().runWriteAction(() -> {
				try {
					VfsUtil.saveText(externalFile, "@OPTIONS\nstatic\n");
				} catch (java.io.IOException exception) {
					throw new RuntimeException(exception);
				}
			});

			assertTrue("Изменение известной внешней зависимости должно инвалидировать dependant root",
					visibility.getVisibilityGeneration(page) != beforeGeneration);
		} finally {
			dependencies.remove(externalFile);
			java.nio.file.Files.deleteIfExists(filePath);
			java.nio.file.Files.deleteIfExists(directory);
		}
	}

	public void testExternalMainAutoParentRenameInvalidatesProjectScope() throws Exception {
		setDocumentRoot("scope-external-main-auto/www");
		VirtualFile page = createParser3FileInDir(
				"scope-external-main-auto/www/page.p", "@main[]\n");
		java.nio.file.Path rootPath = java.nio.file.Files.createTempDirectory(
				"parser3-external-main-auto-");
		java.nio.file.Path parentPath = java.nio.file.Files.createDirectory(
				rootPath.resolve("configured"));
		java.nio.file.Path filePath = parentPath.resolve("main_auto.p");
		java.nio.file.Files.writeString(
				filePath, "@configured[]\n", java.nio.charset.StandardCharsets.UTF_8);
		VirtualFile mainAuto = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
				.refreshAndFindFileByNioFile(filePath);
		assertNotNull(mainAuto);
		VirtualFile parent = mainAuto.getParent();
		assertNotNull(parent);
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		getSettings().setMainAutoPath(filePath.toString());
		visibility.getVisibleFiles(page);
		long beforeGeneration = visibility.getVisibilityGeneration(page);

		try {
			ApplicationManager.getApplication().runWriteAction(() -> {
				try {
					parent.rename(this, "renamed");
				} catch (java.io.IOException exception) {
					throw new RuntimeException(exception);
				}
			});

			assertTrue("Переименование родителя внешнего main_auto должно сбросить scope",
					visibility.getVisibilityGeneration(page) != beforeGeneration);
		} finally {
			getSettings().setMainAutoPath(null);
			if (parent.isValid()) {
				ApplicationManager.getApplication().runWriteAction(() -> {
					try {
						parent.delete(this);
					} catch (java.io.IOException exception) {
						throw new RuntimeException(exception);
					}
				});
			}
			java.nio.file.Files.deleteIfExists(rootPath);
		}
	}

	public void testKnownExternalDependencyParentRenameInvalidatesProjectScope() throws Exception {
		setDocumentRoot("scope-external-parent/www");
		VirtualFile page = createParser3FileInDir(
				"scope-external-parent/www/page.p", "@main[]\n");
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		visibility.getVisibleFiles(page);
		java.nio.file.Path rootPath = java.nio.file.Files.createTempDirectory(
				"parser3-known-external-parent-");
		java.nio.file.Path parentPath = java.nio.file.Files.createDirectory(
				rootPath.resolve("dependency"));
		java.nio.file.Path filePath = parentPath.resolve("shared.p");
		java.nio.file.Files.writeString(
				filePath, "@shared[]\n", java.nio.charset.StandardCharsets.UTF_8);
		VirtualFile externalFile = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
				.refreshAndFindFileByNioFile(filePath);
		assertNotNull(externalFile);
		VirtualFile parent = externalFile.getParent();
		assertNotNull(parent);
		@SuppressWarnings("unchecked")
		Map<VirtualFile, Set<VirtualFile>> dependencies =
				(Map<VirtualFile, Set<VirtualFile>>) (Map<?, ?>) readPrivateMap(
						visibility, "dependencyRoots");
		dependencies.put(externalFile, Set.of(page));
		long beforeGeneration = visibility.getVisibilityGeneration(page);

		try {
			ApplicationManager.getApplication().runWriteAction(() -> {
				try {
					parent.rename(this, "renamed");
				} catch (java.io.IOException exception) {
					throw new RuntimeException(exception);
				}
			});

			assertTrue("Переименование родителя известной внешней зависимости должно сбросить scope",
					visibility.getVisibilityGeneration(page) != beforeGeneration);
		} finally {
			dependencies.remove(externalFile);
			if (parent.isValid()) {
				ApplicationManager.getApplication().runWriteAction(() -> {
					try {
						parent.delete(this);
					} catch (java.io.IOException exception) {
						throw new RuntimeException(exception);
					}
				});
			}
			java.nio.file.Files.deleteIfExists(rootPath);
		}
	}

	public void testAllProjectFilesCachePublishesOneAtomicSnapshot() throws Exception {
		java.lang.reflect.Field field = P3VisibilityService.class
				.getDeclaredField("allProjectFilesCache");
		assertEquals("List и stamps нельзя публиковать разными volatile-полями",
				"AllProjectFilesCacheEntry", field.getType().getSimpleName());

		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		long rootStamp = com.intellij.openapi.roots.ProjectRootModificationTracker
				.getInstance(getProject()).getModificationCount();
		java.util.concurrent.atomic.AtomicLong generation =
				(java.util.concurrent.atomic.AtomicLong) readPrivateField(
						visibility, "projectFileSetGeneration");
		long generationValue = generation.get();
		java.lang.reflect.Method current = P3VisibilityService.class.getDeclaredMethod(
				"isAllProjectFilesSnapshotCurrent", long.class, long.class);
		current.setAccessible(true);
		assertTrue((Boolean) current.invoke(visibility, rootStamp, generationValue));
		generation.incrementAndGet();
		assertFalse("Fast hit должен повторно сверять live stamps перед возвратом",
				(Boolean) current.invoke(visibility, rootStamp, generationValue));
	}

	public void testAllProjectFilesCacheAddsContentFileWithoutFullRebuild() throws Exception {
		setDocumentRoot("scope-all-files-incremental/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		VirtualFile first = createParser3FileInDir(
				"scope-all-files-incremental/www/first.p", "@first[]\n");
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		assertTrue(visibility.getAllProjectFiles().contains(first));
		java.util.concurrent.atomic.AtomicLong fullBuilds =
				(java.util.concurrent.atomic.AtomicLong) readPrivateField(
						visibility, "allProjectFilesFullBuildCount");
		long buildsBefore = fullBuilds.get();

		VirtualFile second = createParser3FileInDir(
				"scope-all-files-incremental/www/second.p", "@second[]\n");
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		List<VirtualFile> actual = visibility.getAllProjectFiles();

		assertEquals("Добавление content-файла не должно повторно обходить project indexes",
				buildsBefore, fullBuilds.get());
		assertTrue(actual.contains(second));
		assertEquals("Incremental список должен сохранять канонический порядок",
				List.copyOf(P3IndexMaintenance.getIndexedParser3Files(getProject())), actual);
	}

	public void testAllProjectFilesCacheRemovesDeletedDirectoryWithoutFullRebuild() throws Exception {
		setDocumentRoot("scope-all-files-delete/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		VirtualFile removed = createParser3FileInDir(
				"scope-all-files-delete/www/removed/item.p", "@item[]\n");
		VirtualFile kept = createParser3FileInDir(
				"scope-all-files-delete/www/kept.p", "@kept[]\n");
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		P3VisibilityService visibility = P3VisibilityService.getInstance(getProject());
		assertTrue(visibility.getAllProjectFiles().contains(removed));
		java.util.concurrent.atomic.AtomicLong fullBuilds =
				(java.util.concurrent.atomic.AtomicLong) readPrivateField(
						visibility, "allProjectFilesFullBuildCount");
		long buildsBefore = fullBuilds.get();
		VirtualFile removedDirectory = removed.getParent();
		assertNotNull(removedDirectory);

		ApplicationManager.getApplication().runWriteAction(() -> {
			try {
				removedDirectory.delete(this);
			} catch (java.io.IOException exception) {
				throw new RuntimeException(exception);
			}
		});
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
		List<VirtualFile> actual = visibility.getAllProjectFiles();

		assertEquals("Удаление content-каталога не должно повторно обходить project indexes",
				buildsBefore, fullBuilds.get());
		assertFalse(actual.contains(removed));
		assertTrue(actual.contains(kept));
		assertEquals("Удаление должно сохранять канонический порядок оставшихся файлов",
				List.copyOf(P3IndexMaintenance.getIndexedParser3Files(getProject())), actual);
	}

	public void testScopeInvalidatesAfterMainAutoSettingAndUnsavedAutouseEdit() throws Exception {
		setDocumentRoot("scope-settings/www");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile firstAuto = createParser3FileInDir("scope-settings/first_auto.p", "@first[]\n");
		VirtualFile secondAuto = createParser3FileInDir("scope-settings/second_auto.p", "@second[]\n");
		VirtualFile lazyClass = createParser3FileInDir("scope-settings/www/classes/LazyItem.p",
				"@CLASS\nLazyItem\n@create[]\n$result[$self]\n");
		VirtualFile page = createParser3FileInDir("scope-settings/www/page.p", "@main[]\n$marker\n");

		getSettings().setMainAuto(firstAuto);
		P3ScopeContext first = new P3ScopeContext(getProject(), page, 10);
		assertTrue(first.getVisibleFiles().contains(firstAuto));
		assertFalse(first.getVisibleFiles().contains(secondAuto));

		getSettings().setMainAuto(secondAuto);
		P3ScopeContext second = new P3ScopeContext(getProject(), page, 10);
		assertFalse("Старый main_auto не должен оставаться в snapshot",
				second.getVisibleFiles().contains(firstAuto));
		assertTrue("Новый main_auto должен сразу попасть в snapshot",
				second.getVisibleFiles().contains(secondAuto));

		myFixture.configureFromExistingVirtualFile(secondAuto);
		Document document = myFixture.getEditor().getDocument();
		WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
				document.insertString(0, "@autouse[name]\n^use[/classes/$name.p]\n"));
		PsiDocumentManager.getInstance(getProject()).commitDocument(document);
		P3ScopeContext withAutouse = new P3ScopeContext(getProject(), page, 10);
		assertTrue("Несохранённый @autouse в main_auto должен инвалидировать dependant scope",
				withAutouse.hasAutouse());
		assertTrue("Новый @autouse должен разрешать class file",
				withAutouse.getClassSearchFilesForClass("LazyItem").contains(lazyClass));
	}

	private void createLibraryFiles(@NotNull String... names) {
		for (String name : names) {
			createParser3FileInDir("scope-cache/www/lib/" + name,
					"@" + name.replace('.', '_') + "[]\n");
		}
	}

	private @NotNull VirtualFile file(@NotNull String path) {
		VirtualFile file = myFixture.findFileInTempDir(path);
		assertNotNull("Не найден fixture " + path, file);
		return file;
	}

	private @NotNull List<String> relativePaths(@NotNull List<VirtualFile> files) {
		return files.stream().map(file -> {
			String path = file.getPath().replace('\\', '/');
			int marker = path.indexOf("scope-");
			return marker >= 0 ? path.substring(marker) : path;
		}).toList();
	}

	private static @NotNull Map<?, ?> readPrivateMap(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return (Map<?, ?>) field.get(target);
	}

	private static @NotNull Object readPrivateField(
			@NotNull Object target,
			@NotNull String fieldName
	) throws Exception {
		java.lang.reflect.Field field = target.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(target);
	}

	private static @NotNull Map<Object, Long> atomicLongValues(@NotNull Map<?, ?> values) {
		Map<Object, Long> result = new java.util.LinkedHashMap<>();
		for (Map.Entry<?, ?> entry : values.entrySet()) {
			result.put(entry.getKey(), ((java.util.concurrent.atomic.AtomicLong) entry.getValue()).get());
		}
		return result;
	}

	private static @NotNull String inferredResultType(
			@NotNull P3ScopeContext scope,
			@NotNull String methodName
	) {
		assertNotNull(scope.getCurrentClass());
		return scope.getCurrentClass().getMethods().stream()
				.filter(method -> method.getName().equals(methodName))
				.map(method -> method.getInferredResult())
				.filter(java.util.Objects::nonNull)
				.map(result -> result.className)
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"Не найден inferred result метода " + methodName));
	}

	private static final class BlockingLightVirtualFile extends LightVirtualFile {
		private final @NotNull CountDownLatch readStarted = new CountDownLatch(1);
		private final @NotNull CountDownLatch releaseRead = new CountDownLatch(1);
		private volatile boolean blockNextRead = true;

		private BlockingLightVirtualFile(@NotNull String name, @NotNull String content) {
			super(name, PlainTextFileType.INSTANCE, content);
		}

		@Override
		public byte[] contentsToByteArray() throws java.io.IOException {
			byte[] snapshot = super.contentsToByteArray();
			if (!blockNextRead) return snapshot;
			blockNextRead = false;
			readStarted.countDown();
			try {
				if (!releaseRead.await(10, TimeUnit.SECONDS)) {
					throw new java.io.IOException("Не дождались продолжения контролируемого чтения");
				}
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new java.io.IOException("Контролируемое чтение прервано", exception);
			}
			return snapshot;
		}

		private boolean awaitReadStarted() throws InterruptedException {
			return readStarted.await(10, TimeUnit.SECONDS);
		}

		private void releaseRead() {
			releaseRead.countDown();
		}
	}
}
