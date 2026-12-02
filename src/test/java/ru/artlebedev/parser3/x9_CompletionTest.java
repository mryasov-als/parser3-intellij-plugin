package ru.artlebedev.parser3;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.CompletionAutoPopupHandler;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInsight.lookup.LookupFocusDegree;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.lookup.impl.LookupImpl;
import com.intellij.injected.editor.EditorWindow;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.EditorTestUtil;
import com.intellij.testFramework.TestModeFlags;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.completion.P3ClassCompletionContributor;
import ru.artlebedev.parser3.completion.P3CompletionUtils;
import ru.artlebedev.parser3.completion.P3VariableMethodCompletionContributor;
import ru.artlebedev.parser3.templates.Parser3UserTemplate;
import ru.artlebedev.parser3.templates.Parser3UserTemplatesService;
import ru.artlebedev.parser3.visibility.P3ScopeContext;
import ru.artlebedev.parser3.visibility.P3VariableScopeContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Тесты автокомплита: переменные ($var, $self.var, $MAIN:var),
 * методы объектов (^var.), свойства ($var.), @GET_ геттеры.
 */
public class x9_CompletionTest extends Parser3TestCase {

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		createTestStructure();

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	private void createTestStructure() {
		// auto.p — подключает файлы
		createParser3FileInDir("auto.p",
				"@auto[]\n" +
						"^use[lib.p]\n"
		);

		// www/auto.p — подключает классы
		createParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"classes/User.p\n" +
						"classes/Admin.p\n" +
						"classes/222.p\n"
		);

		// www/classes/User.p
		createParser3FileInDir("www/classes/User.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[name;email]\n" +
						"$self.name[$name]\n" +
						"$self.email[$email]\n" +
						"\n" +
						"@validate[]\n" +
						"$result[ok]\n" +
						"\n" +
						"@save[]\n" +
						"$result[saved]\n" +
						"\n" +
						"@GET_displayName[]\n" +
						"$result[$self.name]\n"
		);

		// www/classes/Admin.p — наследует User
		createParser3FileInDir("www/classes/Admin.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Admin\n" +
						"\n" +
						"@BASE\n" +
						"User\n" +
						"\n" +
						"@create[name;email;role]\n" +
						"^BASE:create[$name;$email]\n" +
						"$self.role[$role]\n" +
						"\n" +
						"@ban[user_id]\n" +
						"$result[banned]\n" +
						"\n" +
						"@GET_fullTitle[]\n" +
						"$result[admin]\n"
		);

		createParser3FileInDir("www/classes/222.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"222\n" +
						"\n" +
						"@create[]\n" +
						"$result[^hash::create[]]\n" +
						"\n" +
						"@method[]\n" +
						"$result[ok]\n"
		);

		// lib.p — MAIN методы (подключен через auto.p)
		createParser3FileInDir("lib.p",
				"@helper[]\n" +
						"$result[ok]\n" +
						"\n" +
						"$libVar[^User::create[lib;lib@x]]\n"
		);
	}

	// ==================== HELPERS ====================

	/**
	 * Выполняет автокомплит в указанном файле на позиции <caret> и возвращает список строк.
	 */
	private List<String> getCompletions(String path, String content) {
		configureParser3TextFile(path, content);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private List<String> getCompletionItemTexts(String path, String content) {
		configureParser3TextFile(path, content);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.map(element -> {
					LookupElementPresentation presentation = LookupElementPresentation.renderElement(element);
					String itemText = presentation.getItemText();
					return itemText != null ? itemText : element.getLookupString();
				})
				.collect(Collectors.toList());
	}

	private Map<String, String> getCompletionTypeTexts(String path, String content) {
		configureParser3TextFile(path, content);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		Map<String, String> result = new LinkedHashMap<>();
		if (elements == null) return result;
		for (LookupElement element : elements) {
			LookupElementPresentation presentation = LookupElementPresentation.renderElement(element);
			result.put(element.getLookupString(), presentation.getTypeText());
		}
		return result;
	}

	private LookupElementPresentation getCompletionPresentation(String path, String content, String lookupString) {
		configureParser3TextFile(path, content);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть элементы completion", elements);
		for (LookupElement element : elements) {
			if (lookupString.equals(element.getLookupString())) {
				return LookupElementPresentation.renderElement(element);
			}
		}
		fail("Не найден completion '" + lookupString + "', есть: " +
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList()));
		return null;
	}

	private void configureParser3TextFile(@NotNull String path, @NotNull String content) {
		VirtualFile vf = createParser3FileInDir(path, content);
		myFixture.configureFromExistingVirtualFile(vf);
	}

	private List<String> getCompletionsFromExistingFile(String path) {
		VirtualFile vf = myFixture.findFileInTempDir(path);
		assertNotNull("Файл не найден: " + path, vf);
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements == null) return List.of();
		return Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private void assertHashKeyDotAutoCompletionWithDotUserTemplates(@NotNull String message, @NotNull List<String> completions) {
		assertTrue(message + " должен содержать ключ x: " + completions, completions.contains("x"));
		assertTrue(message + " должен содержать ключ y: " + completions, completions.contains("y"));
		assertTrue(message + " должен показывать dot-шаблон foreach[] после точки: " + completions,
				completions.contains("foreach[]"));
		assertFalse(message + " не должен показывать пользовательский шаблон curl:load[] без dot-prefix после точки: " + completions,
				completions.contains("curl:load[]"));
		assertFalse(message + " не должен показывать пользовательский шаблон mail:send[] без dot-prefix после точки: " + completions,
				completions.contains("mail:send[]"));

		int xIndex = completions.indexOf("x");
		int yIndex = completions.indexOf("y");
		int foreachIndex = completions.indexOf("foreach[]");
		assertTrue(message + " ключ x должен быть выше dot-шаблона foreach[]: " + completions,
				xIndex < foreachIndex);
		assertTrue(message + " ключ y должен быть выше dot-шаблона foreach[]: " + completions,
				yIndex < foreachIndex);
	}

	private void assertRealKeysAboveDotTemplates(
			@NotNull String message,
			@NotNull List<String> completions,
			@NotNull List<String> realKeys,
			@NotNull List<String> dotTemplates
	) {
		int lastRealIndex = -1;
		for (String realKey : realKeys) {
			int realIndex = completions.indexOf(realKey);
			assertTrue(message + " должен содержать реальный ключ " + realKey + ": " + completions, realIndex >= 0);
			lastRealIndex = Math.max(lastRealIndex, realIndex);
		}
		for (String dotTemplate : dotTemplates) {
			int templateIndex = completions.indexOf(dotTemplate);
			assertTrue(message + " должен содержать dot-шаблон " + dotTemplate + ": " + completions, templateIndex >= 0);
			assertTrue(message + " dot-шаблон " + dotTemplate + " должен быть ниже реальных ключей: " + completions,
					templateIndex > lastRealIndex);
		}
	}

	private void assertRealKeysWithoutDotTemplates(
			@NotNull String message,
			@NotNull List<String> completions,
			@NotNull List<String> realKeys,
			@NotNull List<String> dotTemplates
	) {
		for (String realKey : realKeys) {
			assertTrue(message + " должен содержать реальный ключ " + realKey + ": " + completions,
					completions.contains(realKey));
		}
		for (String dotTemplate : dotTemplates) {
			assertFalse(message + " не должен подмешивать dot-шаблон " + dotTemplate + " при набранном префиксе: " + completions,
					completions.contains(dotTemplate));
		}
	}

	private void assertActiveLookupFirstItemSelected(@NotNull String message, @NotNull LookupImpl lookup) {
		waitForDefaultLookupSelection(lookup);
		List<String> names = lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertFalse(message + " должен иметь хотя бы один пункт", names.isEmpty());
		LookupElement selected = lookup.getCurrentItem();
		assertNotNull(message + " должен выбрать первый пункт", selected);
		assertEquals(message + " должен выбрать первый пункт списка", names.get(0), selected.getLookupString());
		assertEquals(message + " должен визуально выбрать первую строку", 0, lookup.getSelectedIndex());
	}

	private LookupImpl assertActiveLookupImpl(@NotNull String message) {
		Lookup activeLookup = waitForActiveLookup();
		assertNotNull(message + ": popup должен быть открыт", activeLookup);
		assertTrue(message + ": popup должен быть LookupImpl", activeLookup instanceof LookupImpl);
		return (LookupImpl) activeLookup;
	}

	private Lookup waitForActiveLookup() {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			Lookup lookup = getActiveLookup();
			if (lookup != null) {
				return lookup;
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание active lookup", e);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		return getActiveLookup();
	}

	private Lookup getActiveLookup() {
		Editor editor = myFixture.getEditor();
		Lookup lookup = LookupManager.getActiveLookup(editor);
		if (lookup == null && editor instanceof EditorWindow) {
			lookup = LookupManager.getActiveLookup(((EditorWindow) editor).getDelegate());
		}
		return lookup;
	}

	private void assertNoActiveLookup(@NotNull String message) {
		assertNull(message, getActiveLookup());
	}

	private List<String> getLookupNames(@NotNull Lookup lookup) {
		return lookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
	}

	private void createUsedClassMainVariableFixture(@NotNull String rootDir) {
		createParser3FileInDir(rootDir + "/www/auto.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"$VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/main_access.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"$MAIN:VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/self_access.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"$self.VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/caret_plain_access.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"^VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/caret_main_access.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"^MAIN:VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/caret_self_access.p",
				"@auto[]\n" +
						"^use[UserClass.p]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.main_read_key){\n" +
						"\t^rem{read-chain через MAIN}\n" +
						"}\n" +
						"^if(!def $self.VAR_FROM_CLASS.self_read_key){\n" +
						"\t^rem{read-chain через self}\n" +
						"}\n" +
						"^if(!def $VAR_FROM_CLASS.normal_read_key){\n" +
						"\t^rem{read-chain без префикса}\n" +
						"}\n" +
						"$VAR_FROM_CLASS.assigned_key[value]\n" +
						"^self.VAR_FROM_CLASS.<caret>\n");
		createParser3FileInDir(rootDir + "/www/UserClass.p",
				"@CLASS\n" +
						"UsClass\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$MAIN:VAR_FROM_CLASS[\n" +
						"\t$.real_key[]\n" +
						"]\n" +
						"^if(!def $MAIN:VAR_FROM_CLASS.used_file_read_key){\n" +
						"\t^rem{read-chain в подключённом файле}\n" +
						"}\n" +
						"$MAIN:VAR_FROM_CLASS.used_file_assigned_key[value]\n" +
						"\n" +
						"@create[]\n");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	private void createRealAutoStyleMainVariableFixture(
			@NotNull String rootDir,
			boolean autouse
	) {
		createParser3FileInDir(rootDir + "/www/auto.p",
				autouse
						? "@autouse[className]\n^use[${className}.p]\n"
						: "@auto[]\n^use[UserClass.p]\n");
		createParser3FileInDir(rootDir + "/www/" + (autouse ? "UsClass.p" : "UserClass.p"),
				"@CLASS\n" +
						"UsClass\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$MAIN:VAR_FROM_CLASS[\n" +
						"\t$.xxx[]\n" +
						"]\n" +
						"\n" +
						"@create[]\n");
		createParser3FileInDir(rootDir + "/www/page.p",
				"@main[]\n" +
						(autouse ? "$uc[^UsClass::create[]]\n" : "^use[UserClass.p]\n") +
						"^if(!def $MAIN:VAR_FROM_CLASS.yyy){\n" +
						"\t^rem{TODO}\n" +
						"\t$VAR_FROM_CLASS.zzz[var]\n" +
						"}\n" +
						"$VAR_FROM_CLASS.<caret>\n");

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
	}

	private void assertMainVariableClassKeys(
			@NotNull String message,
			@NotNull List<String> completions
	) {
		assertTrue(message + ": нет real_key, есть: " + completions,
				completions.contains("real_key"));
		assertTrue(message + ": нет main_read_key, есть: " + completions,
				completions.contains("main_read_key"));
		assertTrue(message + ": нет self_read_key, есть: " + completions,
				completions.contains("self_read_key"));
		assertTrue(message + ": нет normal_read_key, есть: " + completions,
				completions.contains("normal_read_key"));
		assertTrue(message + ": нет assigned_key, есть: " + completions,
				completions.contains("assigned_key"));
		assertTrue(message + ": нет used_file_read_key, есть: " + completions,
				completions.contains("used_file_read_key"));
		assertTrue(message + ": нет used_file_assigned_key, есть: " + completions,
				completions.contains("used_file_assigned_key"));
		assertEquals(message + ": real_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "real_key"));
		assertEquals(message + ": main_read_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "main_read_key"));
		assertEquals(message + ": self_read_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "self_read_key"));
		assertEquals(message + ": normal_read_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "normal_read_key"));
		assertEquals(message + ": assigned_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "assigned_key"));
		assertEquals(message + ": used_file_read_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "used_file_read_key"));
		assertEquals(message + ": used_file_assigned_key должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "used_file_assigned_key"));
	}

	private void assertMainVariableCaretClassKeys(
			@NotNull String message,
			@NotNull List<String> completions
	) {
		for (String key : mainVariableClassKeys()) {
			String caretKey = key + ".";
			assertTrue(message + ": нет " + caretKey + ", есть: " + completions,
					completions.contains(caretKey));
			assertEquals(message + ": " + caretKey + " должен быть без дублей, есть: " + completions,
					1, java.util.Collections.frequency(completions, caretKey));
		}
	}

	private List<String> mainVariableClassKeys() {
		return java.util.List.of(
				"real_key",
				"main_read_key",
				"self_read_key",
				"normal_read_key",
				"assigned_key",
				"used_file_read_key",
				"used_file_assigned_key"
		);
	}

	private void assertMainVariableCompletionParity(
			@NotNull List<String> plainCompletions,
			@NotNull List<String> mainCompletions,
			@NotNull List<String> selfCompletions
	) {
		for (String key : mainVariableClassKeys()) {
			assertEquals("Plain и MAIN completion должны одинаково показывать " + key,
					java.util.Collections.frequency(plainCompletions, key),
					java.util.Collections.frequency(mainCompletions, key));
			assertEquals("Plain и self completion должны одинаково показывать " + key,
					java.util.Collections.frequency(plainCompletions, key),
					java.util.Collections.frequency(selfCompletions, key));
		}
	}

	private void assertMainVariableCaretCompletionParity(
			@NotNull List<String> plainCompletions,
			@NotNull List<String> mainCompletions,
			@NotNull List<String> selfCompletions
	) {
		for (String key : mainVariableClassKeys()) {
			String caretKey = key + ".";
			assertEquals("Caret plain и caret MAIN completion должны одинаково показывать " + caretKey,
					java.util.Collections.frequency(plainCompletions, caretKey),
					java.util.Collections.frequency(mainCompletions, caretKey));
			assertEquals("Caret plain и caret self completion должны одинаково показывать " + caretKey,
					java.util.Collections.frequency(plainCompletions, caretKey),
					java.util.Collections.frequency(selfCompletions, caretKey));
		}
	}

	private void assertMainVariableDollarAndCaretCompletionParity(
			@NotNull List<String> dollarCompletions,
			@NotNull List<String> caretCompletions
	) {
		for (String key : mainVariableClassKeys()) {
			assertEquals("Dollar и caret completion должны одинаково показывать " + key,
					java.util.Collections.frequency(dollarCompletions, key),
					java.util.Collections.frequency(caretCompletions, key + "."));
		}
	}

	private void assertRealAutoStyleKeys(
			@NotNull String message,
			@NotNull List<String> completions
	) {
		assertTrue(message + ": нет xxx из подключённого класса, есть: " + completions,
				completions.contains("xxx"));
		assertTrue(message + ": нет yyy из read-chain без присваивания, есть: " + completions,
				completions.contains("yyy"));
		assertTrue(message + ": нет zzz из присваивания внутри ветки, есть: " + completions,
				completions.contains("zzz"));
		assertEquals(message + ": xxx должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "xxx"));
		assertEquals(message + ": yyy должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "yyy"));
		assertEquals(message + ": zzz должен быть без дублей, есть: " + completions,
				1, java.util.Collections.frequency(completions, "zzz"));
	}

	private void typeWithAutoPopup(@NotNull String text, @NotNull String timeoutMessage) {
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(text);
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError(timeoutMessage, e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});
	}

	private void typeInHostEditorWithAutoPopup(@NotNull String text, @NotNull String timeoutMessage) {
		Editor editor = myFixture.getEditor();
		Editor hostEditor = editor instanceof EditorWindow
				? ((EditorWindow) editor).getDelegate()
				: editor;
		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			for (int i = 0; i < text.length(); i++) {
				EditorTestUtil.performTypingAction(hostEditor, text.charAt(i));
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError(timeoutMessage, e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});
	}

	private void assertDotInsertOpenedKeyPopup(
			@NotNull String message,
			@NotNull String insertedLookup,
			@NotNull String... expectedKeys
	) {
		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter(insertedLookup);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		try {
			AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
		} catch (java.util.concurrent.TimeoutException e) {
			throw new AssertionError(message + ": не дождались delayed auto-popup actions", e);
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		try {
			AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
		} catch (java.util.concurrent.TimeoutException e) {
			throw new AssertionError(message + ": не дождались второго delayed auto-popup actions", e);
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		LookupImpl lookup = assertActiveLookupImpl(message);
		assertActiveLookupFirstItemSelected(message, lookup);
		List<String> names = getLookupNames(lookup);
		for (String expectedKey : expectedKeys) {
			assertTrue(message + " должен содержать ключ " + expectedKey + ", есть: " + names,
					names.contains(expectedKey));
		}
		assertFalse(message + " не должен оставлять root-variable popup: " + names,
				names.contains(insertedLookup));
	}

	private void assertHashKeyDotCompletionWithUserTemplates(@NotNull String message, @NotNull List<String> completions) {
		assertTrue(message + " должен содержать ключ x: " + completions, completions.contains("x"));
		assertTrue(message + " должен содержать ключ y: " + completions, completions.contains("y"));
		assertTrue(message + " должен показывать пользовательский шаблон curl:load[] по Ctrl+Space: " + completions,
				completions.contains("curl:load[]"));
		assertTrue(message + " должен показывать пользовательский шаблон foreach[] по Ctrl+Space: " + completions,
				completions.contains("foreach[]"));
		assertTrue(message + " должен показывать пользовательский шаблон mail:send[] по Ctrl+Space: " + completions,
				completions.contains("mail:send[]"));

		int xIndex = completions.indexOf("x");
		int yIndex = completions.indexOf("y");
		int firstTemplateIndex = java.util.stream.Stream.of("curl:load[]", "foreach[]", "mail:send[]")
				.mapToInt(completions::indexOf)
				.filter(i -> i >= 0)
				.min()
				.orElse(-1);
		assertTrue(message + " ключ x должен быть выше пользовательских шаблонов: " + completions,
				firstTemplateIndex < 0 || xIndex < firstTemplateIndex);
		assertTrue(message + " ключ y должен быть выше пользовательских шаблонов: " + completions,
				firstTemplateIndex < 0 || yIndex < firstTemplateIndex);
	}

	private String parser176RealClassA() {
		return "@CLASS\n" +
				"a\n" +
				"\n" +
				"@OPTIONS\n" +
				"locals\n" +
				"\n" +
				"@create[]\n" +
				"$self.one_1[]\n" +
				"$self.one_2[]\n" +
				"$self.one_3[]\n" +
				"$self.two_1[]\n" +
				"$self.two_2[]\n" +
				"$self.two_3[]\n" +
				"\n" +
				"@one[][locals;one_1]\n" +
				"$one_1[one_1]\t^rem{ local }\n" +
				"$one_2[one_2]\t^rem{ local because of 'locals' }\n" +
				"$self.one_3[one_3]\t^rem{ not local }\n" +
				"\n" +
				"@two[][two_1]\n" +
				"$two_1[two_1]\t^rem{ local }\n" +
				"$two_2[two_2]\t^rem{ not local }\n" +
				"$self.two_3[two_3]\t^rem{ not local }\n" +
				"\n" +
				"@run[]\n" +
				"^self.one[]\n" +
				"^self.two[]\n" +
				"^if($self.three is \"junction\"){\n" +
				"\t^self.three[]\n" +
				"}\n" +
				"^if($self.four is \"junction\"){\n" +
				"\t^self.four[]\n" +
				"}\n";
	}

	private String parser176RealClassB() {
		// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
		return "@CLASS\n" +
				"b\n" +
				"\n" +
				"@create[]\n" +
				"$self.one_1[]\n" +
				"$self.one_2[]\n" +
				"$self.one_3[]\n" +
				"$self.two_1[]\n" +
				"$self.two_2[]\n" +
				"$self.two_3[]\n" +
				"\n" +
				"\n" +
				"@one[][locals;one_1]\n" +
				"$one_1[one_1]\t^rem{ local }\n" +
				"$one_2[one_2]\t^rem{ local because of 'locals' }\n" +
				"$self.one_3[one_3]\t^rem{ not local }\n" +
				"\n" +
				"@two[][two_1]\n" +
				"$two_1[two_1]\t^rem{ local }\n" +
				"$two_2[two_2]\t^rem{ not local }\n" +
				"$self.two_3[two_3]\t^rem{ not local }\n" +
				"\n" +
				"@run[]\n" +
				"^self.one[]\n" +
				"^self.two[]\n" +
				"^if($self.three is \"junction\"){\n" +
				"\t^self.three[]\n" +
				"}\n" +
				"^if($self.four is \"junction\"){\n" +
				"\t^self.four[]\n" +
				"}\n";
	}

	/**
	 * Проверяет что автокомплит содержит указанные элементы.
	 */
	private void assertCompletionContains(String path, String content, String... expected) {
		List<String> completions = getCompletions(path, content);
		for (String item : expected) {
			assertTrue("Автокомплит должен содержать '" + item + "', но содержит: " + completions,
					completions.contains(item));
		}
	}

	/**
	 * Проверяет что автокомплит НЕ содержит указанные элементы.
	 */
	private void assertCompletionNotContains(String path, String content, String... unexpected) {
		List<String> completions = getCompletions(path, content);
		for (String item : unexpected) {
			assertFalse("Автокомплит НЕ должен содержать '" + item + "', но содержит: " + completions,
					completions.contains(item));
		}
	}

	private void assertExplicitCompletionContainsUserTemplate(String path, String content) {
		List<String> completions = getCompletions(path, content);
		assertTrue("Ctrl+Space должен показывать пользовательские шаблоны в любом контексте, есть: " + completions,
				completions.contains("curl:load[]"));
	}

	private void selectCompletion(@NotNull String lookupString) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(e -> lookupString.equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element '" + lookupString + "', есть: " +
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList()), target);
		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
	}

	private void selectCompletionByEnter(@NotNull String lookupString) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(e -> lookupString.equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element '" + lookupString + "'", target);
		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup('\n');
	}

	private void selectCompletionByTab(@NotNull String lookupString) {
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(e -> lookupString.equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element '" + lookupString + "'", target);
		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup(Lookup.REPLACE_SELECT_CHAR);
	}

	private void assertManualOpeningBracketDoesNotAcceptLookup(
			@NotNull String path,
			@NotNull String content,
			@NotNull String lookupString,
			char typedBracket,
			@NotNull String expectedManualCall,
			@NotNull String duplicatedCall
	) {
		configureParser3TextFile(path, content);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После полного имени вызова должен быть активный popup", elements);
		LookupElement target = Arrays.stream(elements)
				.filter(e -> lookupString.equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("В popup должен быть lookup element '" + lookupString + "'", target);
		myFixture.getLookup().setCurrentItem(target);

		myFixture.type(Character.toString(typedBracket));
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Ручной ввод " + typedBracket + " должен попасть в документ: " + text,
				text.contains(expectedManualCall));
		assertFalse("Ручной ввод " + typedBracket + " не должен выбирать lookup и удваивать скобки: " + text,
				text.contains(duplicatedCall));
	}

	private Parser3UserTemplate createUserTemplate(@NotNull String name, @NotNull String comment, @NotNull String body) {
		Parser3UserTemplate template = new Parser3UserTemplate();
		template.id = java.util.UUID.randomUUID().toString();
		template.name = name;
		template.comment = comment;
		template.body = body;
		template.enabled = true;
		template.priority = 0;
		template.scope = null;
		return template;
	}

	private List<Parser3UserTemplate> createDotUserTemplates() {
		return List.of(
				createUserTemplate(
						"foreach",
						"Перебор элементов массива или хеша",
						".foreach[key;value]{\n\t<CURSOR>\n}"
				),
				createUserTemplate(
						"mail:send",
						"Отправка сообщения по электронной почте",
						".mail:send[\n\t$.from[<CURSOR>]\n]"
				)
		);
	}

	private int countPropertyCompletion(@NotNull List<String> completions, @NotNull String name) {
		return java.util.Collections.frequency(completions, name)
				+ java.util.Collections.frequency(completions, name + ".");
	}

	private void assertSinglePropertyCompletion(
			@NotNull String message,
			@NotNull List<String> completions,
			@NotNull String name
	) {
		assertEquals(message + ": " + completions, 1, countPropertyCompletion(completions, name));
	}

	private void withUserTemplates(@NotNull List<Parser3UserTemplate> templates, @NotNull Runnable action) {
		Parser3UserTemplatesService service = Parser3UserTemplatesService.getInstance();
		List<Parser3UserTemplate> oldTemplates = service.getAllTemplates();
		try {
			service.setTemplates(templates);
			action.run();
		} finally {
			service.setTemplates(oldTemplates);
		}
	}

	// =============================================================================
	// РАЗДЕЛ 1: $var автокомплит в MAIN без locals
	// =============================================================================

	/**
	 * $<caret> в MAIN — показывает переменные.
	 */
	public void testDollarVar_main_normal() {
		createParser3FileInDir("www/test_compl.p",
				"@auto[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$myUser[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть myUser, есть: " + names, names.contains("myUser"));
	}

	public void testDollarVarPrefix_keepsMatchingStructuralVariable() {
		StringBuilder content = new StringBuilder();
		content.append("@main[]\n");
		for (int i = 0; i < 80; i++) {
			content.append("$aa_").append(i).append("[^table::create{id\tname}]\n");
		}
		content.append("$del_ids[^table::create{id\troom_name}]\n");
		content.append("$de<caret>\n");

		List<String> names = getCompletions("prefix_structural_variable_completion.p", content.toString());

		assertTrue("Должен быть del_ids. как table-переменная, есть: " + names, names.contains("del_ids."));
		assertFalse("Чужой prefix не должен попадать в completion, есть: " + names, names.contains("aa_1."));
	}

	public void testDollarVarPrefix_doesNotShowUserTemplates() {
		withUserTemplates(List.of(
				createUserTemplate(
						"foreach",
						"Перебор элементов массива или хеша",
						".foreach[key;value]{\n\t<CURSOR>\n}"
				),
				createUserTemplate(
						"curl:load",
						"Загрузка файла с удаленного сервера",
						"^curl:load[\n\t$.url[<CURSOR>]\n]"
				),
				createUserTemplate(
						"mail:send",
						"Отправка сообщения по электронной почте",
						"^mail:send[\n\t$.from[<CURSOR>]\n]"
				)
		), () -> {
			List<String> names = getCompletions("dollar_prefix_no_user_templates.p",
					"@main[]\n" +
							"$adminPerson[\n" +
							"\t$.id[]\n" +
							"]\n" +
							"$ADMINS[\n" +
							"\t$.id[]\n" +
							"]\n" +
							"$admin<caret>\n");

			assertTrue("Completion по $admin должен показывать adminPerson., есть: " + names,
					names.contains("adminPerson."));
			assertTrue("Completion по $admin должен показывать ADMINS., есть: " + names,
					names.contains("ADMINS."));
			assertFalse("Completion по $admin не должен показывать .foreach[]: " + names,
					names.contains("foreach[]"));
			assertFalse("Completion по $admin не должен показывать ^curl:load[]: " + names,
					names.contains("curl:load[]"));
			assertFalse("Completion по $admin не должен показывать ^mail:send[]: " + names,
					names.contains("mail:send[]"));
		});
	}

	public void testBooleanCompletion_inVariableRoundExpression() {
		assertCompletionContains("test_bool_var.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"$var(<caret>)",
				"true", "false");
	}

	public void testBooleanCompletion_inHashFieldRoundExpression() {
		assertCompletionContains("test_bool_hash_field.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"$data[\n" +
						"\t$.var(<caret>)\n" +
						"]",
				"true", "false");
	}

	public void testBooleanCompletion_inOneLineHashKeyDotRoundExpression() {
		assertCompletionContains("test_bool_hash_key_dot.p",
				"@main[]\n" +
						"# обезличенный минимальный кейс errors/1.p: boolean внутри hash-key через точку в той же строке\n" +
						"$data[\n" +
						"\t$.x(true)\n" +
						"\t$.y(false)\n" +
						"]\n" +
						"$data.y(<caret>)",
				"true", "false");

		configureParser3TextFile("test_bool_hash_key_dot_autopopup.p",
				"@main[]\n" +
						"# обезличенный минимальный кейс errors/1.p: auto-popup boolean внутри hash-key через точку\n" +
						"$data[\n" +
						"\t$.x(true)\n" +
						"\t$.y(false)\n" +
						"]\n" +
						"$data.y(<caret>)");
		assertTrue("Набор t в $data.y( должен запускать boolean auto-popup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						't'
				));
		myFixture.type("t");
		myFixture.complete(CompletionType.BASIC);
		LookupImpl lookup = assertActiveLookupImpl("Boolean auto-popup после $data.y(t");
		assertActiveLookupFirstItemSelected("Boolean auto-popup после $data.y(t", lookup);
	}

	public void testBooleanCompletion_inDynamicHashKeyDotRoundExpression() {
		assertCompletionContains("test_bool_dynamic_hash_key_dot.p",
				"@main[]\n" +
						"# обезличенный минимальный кейс errors/1.p: boolean внутри динамического hash-key\n" +
						"$some.var[name]\n" +
						"$data.[$some.var](<caret>)",
				"true", "false");

		configureParser3TextFile("test_bool_dynamic_hash_key_dot_autopopup.p",
				"@main[]\n" +
						"# обезличенный минимальный кейс errors/1.p: auto-popup boolean внутри динамического hash-key\n" +
						"$some.var[name]\n" +
						"$data.[$some.var](<caret>)");
		assertTrue("Набор f в $data.[$some.var]( должен запускать boolean auto-popup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						'f'
				));
		myFixture.type("f");
		myFixture.complete(CompletionType.BASIC);
		LookupImpl lookup = assertActiveLookupImpl("Boolean auto-popup после $data.[$some.var](f");
		assertActiveLookupFirstItemSelected("Boolean auto-popup после $data.[$some.var](f", lookup);
	}

	public void testBooleanCompletion_inIfAndWhileExpressions() {
		assertCompletionContains("test_bool_if.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if(<caret>){}",
				"true", "false");
		assertCompletionContains("test_bool_while.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^while(<caret>){}",
				"true", "false");
	}

	public void testBooleanCompletion_notAfterSpacedIf() {
		assertCompletionNotContains("test_bool_spaced_if.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if (<caret>){}",
				"true", "false");

		configureParser3TextFile("test_bool_spaced_if_autopopup.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if (<caret>){}");
		assertFalse("Набор t после ^if ( не должен запускать autopopup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						't'
				));
	}

	public void testBooleanCompletion_onlyImmediatelyAfterOpeningParen() {
		assertCompletionNotContains("test_bool_if_after_space.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if( t<caret>){}",
				"true", "false");

		configureParser3TextFile("test_bool_if_after_space_autopopup.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if( <caret>){}");
		assertFalse("Набор t после пробела в ^if( не должен запускать autopopup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						't'
				));
	}

	public void testDirectiveCompletion_includesAutouseAndPostprocess() {
		List<String> completions = getCompletions("directive_autouse_postprocess.p",
				"# обезличенный минимальный кейс error/6.p\n" +
						"@<caret>");

		assertTrue("@conf[filespec] должен оставаться в completion директив: " + completions,
				completions.contains("conf[filespec]"));
		assertTrue("@autouse[className] должен быть в completion директив: " + completions,
				completions.contains("autouse[className]"));
		assertTrue("@postprocess[body] должен быть в completion директив: " + completions,
				completions.contains("postprocess[body]"));

		Map<String, String> typeTexts = getCompletionTypeTexts("directive_autouse_postprocess_descriptions.p",
				"# обезличенный минимальный кейс error/6.p\n" +
						"@<caret>");
		assertEquals("Точка входа MAIN", typeTexts.get("main[]"));
		assertEquals("Инициализация файла/класса при загрузке", typeTexts.get("auto[]"));
		assertEquals("Конфигурация перед @auto", typeTexts.get("conf[filespec]"));
		assertEquals("Автозагрузка классов по имени", typeTexts.get("autouse[className]"));
		assertEquals("Постобработка результата @main", typeTexts.get("postprocess[body]"));
	}

	public void testDollarCompletion_autouseParamInsideBracedUsePathKeepsOpeningBrace() {
		configureParser3TextFile("www/errors/3_autouse_braced_use_path.p",
				"@autouse[className]\n" +
						"^use[/api/_lib/${cla<caret>}.p]\n");

		myFixture.complete(CompletionType.BASIC);
		selectCompletion("className");

		assertEquals("Выбор className внутри ${cla} должен сохранить opening brace",
				"@autouse[className]\n" +
						"^use[/api/_lib/${className}.p]\n",
				myFixture.getEditor().getDocument().getText());
	}

	public void testMethodCompletion_dynamicClassStaticMethodPrefix() {
		createParser3FileInDir("call-type/DocDynamic.p",
				"# на основе https://www.parser.ru/docs/lang/defineclass.htm: @OPTIONS dynamic и @static:method\n" +
						"@CLASS\n" +
						"DocDynamic\n" +
						"\n" +
						"@OPTIONS\n" +
						"dynamic\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@method1[]\n" +
						"$result[dynamic]\n" +
						"\n" +
						"@static:method2[]\n" +
						"$result[static]\n");

		List<String> staticNames = getCompletions("call-type/static_call_dynamic_class.p",
				"@USE\n" +
						"DocDynamic.p\n" +
						"\n" +
						"@main[]\n" +
						"^DocDynamic:m<caret>");
		assertTrue("Статический вызов должен показывать @static:method2: " + staticNames,
				staticNames.contains("method2"));
		assertFalse("Статический вызов не должен показывать dynamic method1: " + staticNames,
				staticNames.contains("method1"));

		List<String> dynamicNames = getCompletions("call-type/object_call_dynamic_class.p",
				"@USE\n" +
						"DocDynamic.p\n" +
						"\n" +
						"@main[]\n" +
						"$object[^DocDynamic::create[]]\n" +
						"^object.m<caret>");
		assertTrue("Динамический вызов объекта должен показывать method1: " + dynamicNames,
				dynamicNames.contains("method1"));
		assertFalse("Динамический вызов объекта не должен показывать @static:method2: " + dynamicNames,
				dynamicNames.contains("method2"));
	}

	public void testMethodCompletion_explicitDynamicAndStaticPrefixesWithoutClassOption() {
		createParser3FileInDir("call-type/DocAny.p",
				"# на основе Parser3: без @OPTIONS методы any, @dynamic/@static сужают тип вызова\n" +
						"@CLASS\n" +
						"DocAny\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@methodAny[]\n" +
						"$result[any]\n" +
						"\n" +
						"@dynamic:methodDynamic[]\n" +
						"$result[dynamic]\n" +
						"\n" +
						"@static:methodStatic[]\n" +
						"$result[static]\n");

		List<String> staticNames = getCompletions("call-type/static_call_any_class.p",
				"@USE\n" +
						"DocAny.p\n" +
						"\n" +
						"@main[]\n" +
						"^DocAny:m<caret>");
		assertTrue("Статический вызов должен показывать any methodAny: " + staticNames,
				staticNames.contains("methodAny"));
		assertTrue("Статический вызов должен показывать @static:methodStatic: " + staticNames,
				staticNames.contains("methodStatic"));
		assertFalse("Статический вызов не должен показывать @dynamic:methodDynamic: " + staticNames,
				staticNames.contains("methodDynamic"));
		assertFalse("В completion не должен попадать префикс static:: " + staticNames,
				staticNames.contains("static:methodStatic"));

		List<String> dynamicNames = getCompletions("call-type/object_call_any_class.p",
				"@USE\n" +
						"DocAny.p\n" +
						"\n" +
						"@main[]\n" +
						"$object[^DocAny::create[]]\n" +
						"^object.m<caret>");
		assertTrue("Динамический вызов должен показывать any methodAny: " + dynamicNames,
				dynamicNames.contains("methodAny"));
		assertTrue("Динамический вызов должен показывать @dynamic:methodDynamic: " + dynamicNames,
				dynamicNames.contains("methodDynamic"));
		assertFalse("Динамический вызов не должен показывать @static:methodStatic: " + dynamicNames,
				dynamicNames.contains("methodStatic"));
		assertFalse("В completion не должен попадать префикс dynamic:: " + dynamicNames,
				dynamicNames.contains("dynamic:methodDynamic"));
	}

	public void testMethodCompletion_autoPopupAfterSingleClassColon() {
		String textBeforeTypedColon = "@main[]\n" +
				"$list[^DocDynamic";
		assertTrue("Набор ':' после уже готового ^ClassName должен стартовать popup методов",
				P3ClassCompletionContributor.shouldAutoPopupBeforeClassMethodSeparator(
						textBeforeTypedColon,
						textBeforeTypedColon.length(),
						':'
				));

		String textAfterTypedColon = "@main[]\n" +
				"$list[^DocDynamic:";
		assertTrue("После одиночного ':' в ^ClassName: должен стартовать popup методов",
				P3ClassCompletionContributor.shouldAutoPopupAfterClassMethodSeparator(
						textAfterTypedColon,
						textAfterTypedColon.length(),
						':'
				));
		assertFalse("Набор ':' после MAIN не должен стартовать popup методов класса",
				P3ClassCompletionContributor.shouldAutoPopupBeforeClassMethodSeparator(
						"@main[]\n$MAIN",
						"@main[]\n$MAIN".length(),
						':'
				));
		assertFalse("После MAIN: автопопап методов класса не должен срабатывать",
				P3ClassCompletionContributor.shouldAutoPopupAfterClassMethodSeparator(
						"@main[]\n$MAIN:",
						"@main[]\n$MAIN:".length(),
						':'
				));

		List<String> names = getCompletions("call-type/single_colon_empty_prefix.p",
				"@main[]\n" +
						"$list[^DocDynamic:<caret>]\n" +
						"\n" +
						"@CLASS\n" +
						"DocDynamic\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@method1[]\n" +
						"$result[dynamic]\n");
		assertTrue("Completion после ^DocDynamic: с пустым префиксом должен показывать create: " + names,
				names.contains("create"));
		assertTrue("Completion после ^DocDynamic: с пустым префиксом должен показывать method1: " + names,
				names.contains("method1"));
	}

	public void testMethodCompletion_autoPopupAfterBaseColon() {
		String textBeforeTypedColon = "@CLASS\n" +
				"Events\n" +
				"\n" +
				"@BASE\n" +
				"Data\n" +
				"\n" +
				"@create[]\n" +
				"^BASE";
		assertTrue("Набор ':' после ^BASE должен стартовать popup методов базового класса",
				P3ClassCompletionContributor.shouldAutoPopupBeforeClassMethodSeparator(
						textBeforeTypedColon,
						textBeforeTypedColon.length(),
						':'
				));

		String textAfterTypedColon = textBeforeTypedColon + ":";
		assertTrue("После ^BASE: должен стартовать popup методов базового класса",
				P3ClassCompletionContributor.shouldAutoPopupAfterClassMethodSeparator(
						textAfterTypedColon,
						textAfterTypedColon.length(),
						':'
				));
	}

	public void testMethodCompletion_baseReceiverShowsBaseMethodsAndSelectsFirstItem() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("base-receiver/Data.p",
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@method[]\n"
		);
		createParser3FileInDir("base-receiver/Events.p",
				"@CLASS\n" +
						"Events\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:<caret>\n" +
						"\n" +
						"@childOnly[]\n"
		);

		List<String> names = getCompletionsFromExistingFile("base-receiver/Events.p");
		assertTrue("Completion после ^BASE: должен содержать create базового класса, есть: " + names,
				names.contains("create"));
		assertTrue("Completion после ^BASE: должен содержать method базового класса, есть: " + names,
				names.contains("method"));
		assertFalse("Completion после ^BASE: не должен показывать метод дочернего класса, есть: " + names,
				names.contains("childOnly"));
		Lookup lookup = myFixture.getLookup();
		assertNotNull("Popup после ^BASE: должен быть открыт", lookup);
		assertTrue("Popup после ^BASE: должен быть LookupImpl", lookup instanceof LookupImpl);
		assertActiveLookupFirstItemSelected("Popup после ^BASE:", (LookupImpl) lookup);
	}

	public void testMethodCompletion_baseReceiverNavigationUsesSamePartialSourceAsCompletion() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		String dataContent =
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@create[options]\n" +
						"^use[Data_reference.p]\n" +
						"$self.options[$options]\n" +
						"\n" +
						"@baseOnly[]\n";
		VirtualFile dataFile = createParser3FileInDir("base-receiver-partial/Data.p", dataContent);
		createParser3FileInDir("base-receiver-partial/Data_reference.p",
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"partial\n" +
						"\n" +
						"@GET_timezones[]\n" +
						"$result[$.UTC[]]\n"
		);
		createParser3FileInDir("base-receiver-partial/ClientsCompletion.p",
				"@CLASS\n" +
						"Clients\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[options]\n" +
						"^BASE:cre<caret>[$options]\n"
		);
		String navigationContent =
				"@CLASS\n" +
						"Clients\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Data.p\n" +
						"\n" +
						"@BASE\n" +
						"Data\n" +
						"\n" +
						"@create[options]\n" +
						"^BASE:create[$options]\n";
		VirtualFile navigationFile = createParser3FileInDir(
				"base-receiver-partial/ClientsNavigation.p",
				navigationContent
		);

		List<String> names = getCompletionsFromExistingFile("base-receiver-partial/ClientsCompletion.p");
		assertTrue("Completion после ^BASE: должен содержать create из Data.p, есть: " + names,
				names.contains("create"));
		LookupManager.getInstance(getProject()).hideActiveLookup();
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		myFixture.configureFromExistingVirtualFile(navigationFile);
		int clickOffset = navigationContent.indexOf("^BASE:create") + "^BASE:".length();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), navigationFile, clickOffset);
		String methodSearchFiles = scopeContext.getMethodSearchFiles().stream()
				.map(VirtualFile::getPath)
				.collect(Collectors.joining("; "));
		String classSearchFiles = scopeContext.getClassSearchFilesForClass("Data").stream()
				.map(VirtualFile::getPath)
				.collect(Collectors.joining("; "));
		ru.artlebedev.parser3.model.P3ClassDeclaration currentClass =
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject())
						.findClassAtOffset(navigationFile, clickOffset);
		assertNotNull("Клик ^BASE:create должен находиться внутри класса Clients", currentClass);
		assertEquals("Класс Clients должен сохранить @BASE Data", "Data", currentClass.getBaseClassName());
		List<ru.artlebedev.parser3.model.P3ClassDeclaration> dataDeclarations =
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject())
						.findInFiles("Data", scopeContext.getClassSearchFilesForClass("Data"));
		String dataDeclarationsDebug = dataDeclarations.stream()
				.map(decl -> decl.getFile().getPath() + " partial=" + decl.isPartial()
						+ " methods=" + decl.getMethods().stream()
						.map(ru.artlebedev.parser3.model.P3MethodDeclaration::getName)
						.collect(Collectors.joining(",")))
				.collect(Collectors.joining("; "));
		List<ru.artlebedev.parser3.model.P3MethodDeclaration> resolvedBaseMethods =
				ru.artlebedev.parser3.utils.P3MethodCallResolver.resolveBaseMethodDeclarations(
						getProject(),
						navigationFile,
						clickOffset,
						"create",
						scopeContext.getClassSearchFilesForClass("Data")
				);
		assertFalse("Общий resolver ^BASE:create должен найти create; methodFiles="
						+ methodSearchFiles + "; classFiles=" + classSearchFiles
						+ "; dataDeclarations=" + dataDeclarationsDebug,
				resolvedBaseMethods.isEmpty());
		assertEquals("Resolver ^BASE:create должен вернуть create из Data.p",
				dataFile, resolvedBaseMethods.get(0).getFile());
		com.intellij.psi.PsiElement[] targets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction.findAllTargetElements(
						getProject(), myFixture.getEditor(), clickOffset);

		assertNotNull("Клик по ^BASE:create должен вернуть targets", targets);
		assertTrue("Клик по ^BASE:create должен вернуть хотя бы один target", targets.length > 0);
		assertEquals("Navigation ^BASE:create должна вести в тот же Data.p, откуда completion взял create",
				dataFile, targets[0].getContainingFile().getVirtualFile());
		assertEquals("Navigation ^BASE:create должна вести к @create базового partial-класса",
				dataContent.indexOf("@create"),
				targets[0].getTextOffset());
	}

	public void testBuiltinTypedSqlStaticMethodCompletion() {
		List<String> intCompletions = getCompletions("builtin_typed_sql_int_completion.p",
				"@main[]\n" +
						"# на основе документации Parser3 по int:sql/double:sql\n" +
						"$count(^int:s<caret>)\n");
		assertTrue("Completion для ^int:s должен содержать int:sql, есть: " + intCompletions,
				intCompletions.contains("int:sql"));
		assertFalse("Completion для ^int:s не должен дублировать короткий sql без класса: " + intCompletions,
				intCompletions.contains("sql"));

		List<String> doubleCompletions = getCompletions("builtin_typed_sql_double_completion.p",
				"@main[]\n" +
						"# на основе документации Parser3 по int:sql/double:sql\n" +
						"$avg(^double:s<caret>)\n");
		assertTrue("Completion для ^double:s должен содержать double:sql, есть: " + doubleCompletions,
				doubleCompletions.contains("double:sql"));
		assertFalse("Completion для ^double:s не должен дублировать короткий sql без класса: " + doubleCompletions,
				doubleCompletions.contains("sql"));

		List<String> voidCompletions = getCompletions("builtin_typed_sql_void_completion.p",
				"@main[]\n" +
						"# на основе документации Parser3 по void:sql\n" +
						"^void:s<caret>\n");
		assertTrue("Completion для ^void:s должен содержать void:sql, есть: " + voidCompletions,
				voidCompletions.contains("void:sql"));
		assertFalse("Completion для ^void:s не должен дублировать короткий sql без класса: " + voidCompletions,
				voidCompletions.contains("sql"));
	}

	public void testBuiltinConstructorCompletionUsesSingleFullTemplateItems() {
		List<String> dateCompletions = getCompletions("builtin_date_constructor_full_items.p",
				"@main[]\n" +
						"# на основе документации Parser3 по date::create/date::now/date::today/date::unix-timestamp\n" +
						"^date::<caret>\n");

		assertTrue("Completion для ^date:: должен содержать полный date::create, есть: " + dateCompletions,
				dateCompletions.contains("date::create"));
		assertTrue("Completion для ^date:: должен содержать полный date::now, есть: " + dateCompletions,
				dateCompletions.contains("date::now"));
		assertTrue("Completion для ^date:: должен содержать полный date::today, есть: " + dateCompletions,
				dateCompletions.contains("date::today"));
		assertTrue("Completion для ^date:: должен содержать полный date::unix-timestamp, есть: " + dateCompletions,
				dateCompletions.contains("date::unix-timestamp"));
		assertFalse("Completion для ^date:: не должен дублировать короткий create без класса: " + dateCompletions,
				dateCompletions.contains("create"));
		assertFalse("Completion для ^date:: не должен дублировать короткий now без класса: " + dateCompletions,
				dateCompletions.contains("now"));
		assertFalse("Completion для ^date:: не должен дублировать короткий today без класса: " + dateCompletions,
				dateCompletions.contains("today"));
		assertFalse("Completion для ^date:: не должен дублировать короткий unix-timestamp без класса: " + dateCompletions,
				dateCompletions.contains("unix-timestamp"));
	}

	public void testBuiltinTypedSqlStaticMethodCompletionSelectsFirstItem() {
		configureParser3TextFile("builtin_typed_sql_void_autopopup.p",
				"@main[]\n" +
						"# на основе документации Parser3 по void:sql\n" +
						"^v<caret>\n");

		myFixture.complete(CompletionType.BASIC);

		LookupImpl lookup = assertActiveLookupImpl("Popup после ^v");
		assertActiveLookupFirstItemSelected("Popup после ^v", lookup);
		List<String> names = getLookupNames(lookup);
		assertTrue("Popup после ^v должен содержать void:sql, есть: " + names,
				names.contains("void:sql"));
	}

	public void testBooleanCompletion_notAfterHashChainInsideIf() {
		assertCompletionNotContains("test_bool_if_after_hash_chain.p",
				"@main[]\n" +
						"# на основе parser3/tests/010.html и 416.html\n" +
						"$alsLogin[\n" +
						"\t$.user[\n" +
						"\t\t$.id(0)\n" +
						"\t]\n" +
						"]\n" +
						"^if($alsLogin.user.<caret>){}",
				"true", "false");
	}

	public void testExplicitCompletion_showsUserTemplatesInAnyContext() {
		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_spaced_if.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if (t<caret>){}");
		assertCompletionNotContains("test_explicit_user_templates_spaced_if_no_bool.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if (t<caret>){}",
				"true", "false");

		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_plain_text.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"text t<caret>");
		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_builtin_prop.p",
				"@main[]\n" +
						"# на основе parser3/tests/097.html\n" +
						"$env:t<caret>");
		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_dollar_dot_without_caret.p",
				"@main[]\n" +
						"# на основе parser3/tests/010.html\n" +
						"$var.<caret>");
		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_after_finished_dollar_dot_expression.p",
				"@main[]\n" +
						"# на основе parser3/tests/010.html\n" +
						"^render[$var.t + ^cur<caret>]");
		assertExplicitCompletionContainsUserTemplate("test_explicit_user_templates_invalid_caret_dot.p",
				"@main[]\n" +
						"# на основе parser3/tests/010.html\n" +
						"^1&asdf.t<caret>");
	}

	public void testUserTemplateInsert_movesCaretToCursorMarker() {
		withUserTemplates(List.of(createUserTemplate("wrap", "test", "^wrap[<CURSOR>]")), () -> {
			configureParser3TextFile("test_user_template_cursor_marker.p",
					"@main[]\n" +
							"# на основе parser3/tests/001.html\n" +
							"^wr<caret>");

			myFixture.complete(CompletionType.BASIC);
			selectCompletion("wrap[]");

			String text = myFixture.getEditor().getDocument().getText();
			assertEquals("@main[]\n# на основе parser3/tests/001.html\n^wrap[]", text);
			assertEquals("Каретка должна стоять внутри скобок", text.lastIndexOf("[]") + 1, myFixture.getCaretOffset());
		});
	}

	public void testUserTemplateInsert_selectsTextBetweenCursorMarkers() {
		withUserTemplates(List.of(createUserTemplate("wrap", "test", "^wrap[<CURSOR>value</CURSOR>]")), () -> {
			configureParser3TextFile("test_user_template_selection_markers.p",
					"@main[]\n" +
							"# на основе parser3/tests/001.html\n" +
							"^wr<caret>");

			myFixture.complete(CompletionType.BASIC);
			selectCompletion("wrap[]");

			String text = myFixture.getEditor().getDocument().getText();
			assertEquals("@main[]\n# на основе parser3/tests/001.html\n^wrap[value]", text);
			assertEquals("Должен быть выделен текст между маркерами", "value",
					myFixture.getEditor().getSelectionModel().getSelectedText());
		});
	}

	public void testSystemMethodOpeningParenDoesNotAcceptLookupAfterExactTypedName() {
		assertManualOpeningBracketDoesNotAcceptLookup(
				"test_system_method_manual_opening_paren.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if<caret>",
				"if",
				'(',
				"^if(",
				"^if()()"
		);
		assertManualOpeningBracketDoesNotAcceptLookup(
				"test_system_method_manual_square_bracket.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^switch<caret>",
				"switch",
				'[',
				"^switch[",
				"^switch[][]"
		);
		assertManualOpeningBracketDoesNotAcceptLookup(
				"test_static_method_manual_square_bracket.p",
				"@main[]\n" +
						"# обезличенный кейс конструктора builtin-класса\n" +
						"^hash::create<caret>",
				"hash::create",
				'[',
				"^hash::create[",
				"^hash::create[][]"
		);
		assertManualOpeningBracketDoesNotAcceptLookup(
				"test_user_method_manual_square_bracket.p",
				"@main[]\n" +
						"# обезличенный кейс пользовательского метода\n" +
						"^helper<caret>\n" +
						"\n" +
						"@helper[]\n",
				"helper",
				'[',
				"^helper[",
				"^helper[][]"
		);
	}

	public void testBooleanCompletion_autoPopupOnTypedTrueFalsePrefix() {
		configureParser3TextFile("test_bool_autopopup_true.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"$var(<caret>)");
		assertTrue("Набор t в boolean-контексте должен запускать autopopup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						't'
				));
		myFixture.type("t");
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] trueElements = myFixture.getLookupElements();
		assertNotNull("После набора t в boolean-контексте должен открыться popup", trueElements);
		List<String> trueNames = Arrays.stream(trueElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После набора t должен быть true: " + trueNames, trueNames.contains("true"));

		configureParser3TextFile("test_bool_autopopup_false.p",
				"@main[]\n" +
						"# на основе parser3/tests/416.html\n" +
						"^if(<caret>){}");
		assertTrue("Набор f в boolean-контексте должен запускать autopopup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						'f'
				));
		myFixture.type("f");
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] falseElements = myFixture.getLookupElements();
		assertNotNull("После набора f в boolean-контексте должен открыться popup", falseElements);
		List<String> falseNames = Arrays.stream(falseElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После набора f должен быть false: " + falseNames, falseNames.contains("false"));
	}

	public void testBooleanCompletion_noAutoPopupInPlainText() {
		configureParser3TextFile("test_bool_no_autopopup_plain_text.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"text (<caret>)");
		assertFalse("Набор t в обычном тексте не должен запускать autopopup",
				ru.artlebedev.parser3.completion.P3CompletionUtils.shouldAutoPopupBooleanLiteral(
						myFixture.getEditor().getDocument().getCharsSequence(),
						myFixture.getCaretOffset(),
						't'
				));
	}

	public void testBooleanCompletion_notInEscapedVariableOrPlainText() {
		assertCompletionNotContains("test_bool_escaped_var.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"^$var(<caret>)",
				"true", "false");
		assertCompletionNotContains("test_bool_plain_text.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"text (<caret>)",
				"true", "false");
	}

	public void testDollarCompletion_selfAndMainInsertSeparator() {
		configureParser3TextFile("test_dollar_scope_self.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$se<caret>");
		myFixture.complete(CompletionType.BASIC);
		selectCompletion("self.");
		assertTrue("После выбора self должен вставиться $self.: " + myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("$self."));

		configureParser3TextFile("test_dollar_scope_main.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$MA<caret>");
		myFixture.complete(CompletionType.BASIC);
		selectCompletion("MAIN:");
		assertTrue("После выбора MAIN должен вставиться $MAIN:: " + myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("$MAIN:"));
	}

	public void testCaretCompletion_selfAndMainInsertSeparator() {
		configureParser3TextFile("test_caret_scope_self.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"^se<caret>");
		myFixture.complete(CompletionType.BASIC);
		selectCompletion("self.");
		assertTrue("После выбора self должен вставиться ^self.: " + myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("^self."));

		configureParser3TextFile("test_caret_scope_main.p",
				"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"^MA<caret>");
		myFixture.complete(CompletionType.BASIC);
		selectCompletion("MAIN:");
		assertTrue("После выбора MAIN должен вставиться ^MAIN:: " + myFixture.getEditor().getDocument().getText(),
				myFixture.getEditor().getDocument().getText().contains("^MAIN:"));
	}

	/**
	 * $self.<caret> в MAIN — показывает те же переменные (эквивалентность).
	 */
	public void testDollarVar_main_self() {
		createParser3FileInDir("www/test_compl_self.p",
				"@auto[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$myVar2[some_value]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$self.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_self.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты для $self.", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("$self. должен содержать myVar2, есть: " + names, names.contains("myVar2"));
	}

	/**
	 * $MAIN:<caret> в MAIN — показывает те же переменные.
	 */
	public void testDollarVar_main_mainPrefix() {
		createParser3FileInDir("www/test_compl_main.p",
				"@auto[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$myVar3[some_value]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/001.html\n" +
						"$MAIN:<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_main.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты для $MAIN:", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("$MAIN: должен содержать myVar3, есть: " + names, names.contains("myVar3"));
	}

	// =============================================================================
	// РАЗДЕЛ 2: $var автокомплит в MAIN с locals
	// =============================================================================

	/**
	 * $<caret> в method2 — НЕ видит локальную из method1.
	 */
	public void testDollarVar_mainLocals_localNotVisible() {
		createParser3FileInDir("www/test_compl_locals.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176_dir/a.p\n" +
						"\n" +
						"@method1[]\n" +
						"$secretLocal[hidden]\n" +
						"\n" +
						"@method2[]\n" +
						"$<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_locals.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements != null) {
			List<String> names = Arrays.stream(elements)
					.map(LookupElement::getLookupString)
					.collect(Collectors.toList());
			assertFalse("secretLocal НЕ должна быть видна из method2, есть: " + names,
					names.contains("secretLocal"));
		}
	}

	public void testDollarVar_mainLocals_methodCallLocalDoesNotLeakInAllMethodsMode() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);
		createParser3FileInDir("www/errors_2_min.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@main_code[]\n" +
						"$res[^code[]]\n" +
						"\n" +
						"@code[]\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_2_min.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());

		assertFalse("Локальная $res из @main_code[] не должна попадать в completion внутри @code[], есть: " + names,
				names.contains("res"));
	}

	public void testDollarVar_implicitResultCompletionAndNavigationUseSameVisibleVariable() {
		createParser3FileInDir("www/implicit_result_visible.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@code[]\n" +
						"$res<caret>\n"
		);
		VirtualFile completionFile = myFixture.findFileInTempDir("www/implicit_result_visible.p");
		myFixture.configureFromExistingVirtualFile(completionFile);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("$result должен приходить из общего visible-variable слоя, есть: " + names,
				names.contains("result"));

		createParser3FileInDir("www/implicit_result_navigation.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@code[]\n" +
						"$result\n"
		);
		VirtualFile navigationFile = myFixture.findFileInTempDir("www/implicit_result_navigation.p");
		myFixture.configureFromExistingVirtualFile(navigationFile);
		String content = myFixture.getFile().getText();
		int methodOffset = content.indexOf("@code");
		int usageOffset = content.indexOf("$result") + 1;
		assertTrue("Метод @code[] не найден", methodOffset >= 0);
		assertTrue("Использование $result не найдено", usageOffset > 0);

		myFixture.getEditor().getCaretModel().moveToOffset(usageOffset);
		com.intellij.psi.PsiElement[] targets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction.findAllTargetElements(
						getProject(), myFixture.getEditor(), usageOffset);

		assertNotNull("У неявного $result должен быть navigation target", targets);
		assertTrue("У неявного $result должен быть хотя бы один navigation target", targets.length > 0);
		boolean foundMethod = false;
		for (com.intellij.psi.PsiElement target : targets) {
			if (target.getContainingFile() != null
					&& navigationFile.equals(target.getContainingFile().getVirtualFile())
					&& target.getTextOffset() == methodOffset) {
				foundMethod = true;
			}
		}
		assertTrue("Неявный $result должен вести к текущему методу @code[], targets="
				+ Arrays.toString(targets), foundMethod);
	}

	/**
	 * $MAIN:<caret> в method2 — видит глобальную $MAIN:gVar.
	 */
	public void testDollarVar_mainLocals_globalVisible() {
		createParser3FileInDir("www/test_compl_locals_g.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@method1[]\n" +
						"$MAIN:gVar[global]\n" +
						"\n" +
						"@method2[]\n" +
						"$MAIN:<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_locals_g.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты для $MAIN:", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("$MAIN: должен содержать gVar, есть: " + names, names.contains("gVar"));
	}

	public void testDollarVar_autoChainInheritedLocalsInsideNestedAuto() {
		try {
			setDocumentRoot("locals_case1");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		createParser3FileInDir("locals_case1/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n"
		);
		createParser3FileInDir("locals_case1/inner/auto.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[xxx]\n" +
						"\n" +
						"@method[]\n" +
						"$v<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("locals_case1/inner/auto.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());

		assertFalse("@OPTIONS locals из верхнего auto.p должен делать $var локальной для вложенного auto.p, есть: " + names,
				names.contains("var"));
	}

	public void testDollarVar_autoChainInheritedLocalsDoesNotLeakNestedAutoVars() {
		try {
			setDocumentRoot("locals_case2");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		createParser3FileInDir("locals_case2/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n"
		);
		createParser3FileInDir("locals_case2/inner/auto.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[xxx]\n"
		);
		createParser3FileInDir("locals_case2/inner/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$v<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("locals_case2/inner/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());

		assertFalse("Локальная $var из вложенного auto.p не должна быть видна в соседнем файле, есть: " + names,
				names.contains("var"));
	}

	public void testDollarVar_parentAutoGlobalParityInsideNestedAutoMethodWithLocals() {
		try {
			setDocumentRoot("parent_auto_global_parity/www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root", e);
		}
		createParser3FileInDir("parent_auto_global_parity/www/auto.p",
				"@auto[]\n" +
						"$TABS_USED[yes]\n");
		VirtualFile parentAuto = createParser3FileInDir("parent_auto_global_parity/www/section/auto.p",
				"@auto[]\n" +
						"$AGE(42)\n" +
						"$TABLE_NAME[items_$AGE]\n");
		VirtualFile mainPrefixFile = createParser3FileInDir(
				"parent_auto_global_parity/www/section/pages/detail/auto.p",
				"@auto[]\n" +
						"$CURRENT_VALUE[test]\n" +
						"\n" +
						"@handler[][locals]\n" +
						"$MAIN:TAB<caret>\n");

		myFixture.configureFromExistingVirtualFile(mainPrefixFile);
		int cursorOffset = myFixture.getEditor().getCaretModel().getOffset();
		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), mainPrefixFile, cursorOffset);
		assertTrue("Промежуточный родительский auto.p должен входить в variable scope",
				scopeContext.getVariableSearchFiles().contains(parentAuto));

		List<String> mainNames = getCompletionsFromExistingFile(
				"parent_auto_global_parity/www/section/pages/detail/auto.p");
		assertTrue("$MAIN:TAB должен видеть TABLE_NAME из родительского auto.p, есть: " + mainNames,
				mainNames.contains("TABLE_NAME"));
		assertTrue("$MAIN:TAB должен сохранять глобальный кандидат из корневого auto.p, есть: " + mainNames,
				mainNames.contains("TABS_USED"));
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup());
		assertNotNull("У lookup должен быть текущий элемент", myFixture.getLookup().getCurrentItem());
		assertEquals("Первый lookup item должен совпадать с первым элементом списка",
				mainNames.get(0), myFixture.getLookup().getCurrentItem().getLookupString());

		createParser3FileInDir("parent_auto_global_parity/www/section/pages/self/auto.p",
				"@auto[]\n" +
						"@handler[][locals]\n" +
						"$self.TAB<caret>\n");
		List<String> selfNames = getCompletionsFromExistingFile(
				"parent_auto_global_parity/www/section/pages/self/auto.p");
		assertTrue("$self.TAB в MAIN должен видеть TABLE_NAME из родительского auto.p, есть: " + selfNames,
				selfNames.contains("TABLE_NAME"));

		createParser3FileInDir("parent_auto_global_parity/www/section/pages/plain/auto.p",
				"@auto[]\n" +
						"@handler[]\n" +
						"$TAB<caret>\n");
		List<String> plainNames = getCompletionsFromExistingFile(
				"parent_auto_global_parity/www/section/pages/plain/auto.p");
		assertTrue("$TAB без locals должен видеть TABLE_NAME из родительского auto.p, есть: " + plainNames,
				plainNames.contains("TABLE_NAME"));

		createParser3FileInDir("parent_auto_global_parity/www/section/pages/local/auto.p",
				"@auto[]\n" +
						"@handler[][locals]\n" +
						"$TAB<caret>\n");
		List<String> localNames = getCompletionsFromExistingFile(
				"parent_auto_global_parity/www/section/pages/local/auto.p");
		assertTrue("$TAB с locals должен сохранять глобальный TABLE_NAME из цепочки auto.p, есть: " + localNames,
				localNames.contains("TABLE_NAME"));
	}

	public void testDollarVar_allMethodsDoesNotLeakVarsFromFileWithInheritedAutoLocals() {
		try {
			setDocumentRoot("locals_case3/www");
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		createParser3FileInDir("locals_case3/www/api/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@auto[]\n" +
						"^use[CONFIG.p]\n" +
						"\n" +
						"@get_connect_data[s]\n" +
						"$result[\n" +
						"\t$.string[$TEST_APP_CONFIG.connects.[$key].string]\n" +
						"\t$.db_name[$db_name]\n" +
						"]\n"
		);
		createParser3FileInDir("locals_case3/www/api/actions/query.p",
				"@mod_code[]\n" +
						"$connectData[^get_connect_data[]]\n"
		);
		createParser3FileInDir("locals_case3/www/api/CONFIG.p",
				"@auto[][locals]\n" +
						"$connectData.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("locals_case3/www/api/CONFIG.p");
		assertFalse("ALL_METHODS не должен показывать поля локальной $connectData из actions/query.p, есть: " + names,
				names.contains("db_name"));
		assertFalse("ALL_METHODS не должен показывать поля локальной $connectData из actions/query.p, есть: " + names,
				names.contains("string"));
	}

	public void testDollarVar_mainOptionsLocalsDoesNotAffectMethodsAboveIt() {
		createParser3FileInDir("www/locals_order_main_before.p",
				"@before[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$beforeGlobal[\n" +
						"\t$.visible_key[]\n" +
						"]\n" +
						"\n" +
						"@middle[]\n" +
						"$beforeGlobal.<caret>\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[\n" +
						"\t$.hidden_key[]\n" +
						"]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_order_main_before.p");
		assertTrue("@OPTIONS locals ниже метода не должен делать $beforeGlobal локальной, есть: " + names,
				names.contains("visible_key"));
	}

	public void testDollarVar_mainOptionsLocalsHidesMethodsBelowItFromMainPrefix() {
		createParser3FileInDir("www/locals_order_main_after.p",
				"@before[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$beforeGlobal[ok]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[secret]\n" +
						"\n" +
						"@check[]\n" +
						"$MAIN:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_order_main_after.p");
		assertTrue("$MAIN: должен видеть глобальную переменную из метода до @OPTIONS locals, есть: " + names,
				names.contains("beforeGlobal"));
		assertFalse("$MAIN: не должен видеть локальную переменную из метода после @OPTIONS locals, есть: " + names,
				names.contains("afterLocal"));
	}

	public void testMainAndSelfAliasInsideLocalsMethodKeepGlobalRootAndTableShape() {
		String base =
				"@get_users[][locals]\n" +
						"^if(!$MAIN:USERS){\n" +
						"\t$users[^table::sql{\n" +
						"\t\tselect\n" +
						"\t\t\tdistinct LOWER(trim(email)) AS email\n" +
						"\t\tfrom\n" +
						"\t\t\tusers\n" +
						"\t\tWHERE\n" +
						"\t\t\temail <> ''\n" +
						"\t}]\n" +
						"\t$MAIN:USERS[$users]\n" +
						"}\n" +
						"$result[$MAIN:USERS]\n" +
						"\n" +
						"@method[]\n";

		List<String> mainRoot = getCompletions("www/main_alias_inside_locals_root.p",
				base + "$MAIN:U<caret>\n");
		assertTrue("$MAIN:U должен видеть USERS из alias-присваивания внутри [locals]: " + mainRoot,
				mainRoot.contains("USERS") || mainRoot.contains("USERS."));

		List<String> selfRoot = getCompletions("www/self_alias_inside_locals_root.p",
				base + "$self.U<caret>\n");
		assertTrue("$self.U в MAIN должен видеть USERS как эквивалент MAIN-переменной: " + selfRoot,
				selfRoot.contains("USERS") || selfRoot.contains("USERS."));

		List<String> mainColumns = getCompletions("www/main_alias_inside_locals_table_shape.p",
				base + "$MAIN:USERS.<caret>\n");
		assertTrue("$MAIN:USERS. должен сохранить колонку table alias-а $users: " + mainColumns,
				mainColumns.contains("email"));

		List<String> selfColumns = getCompletions("www/self_alias_inside_locals_table_shape.p",
				base + "$self.USERS.<caret>\n");
		assertTrue("$self.USERS. в MAIN должен сохранить колонку table alias-а $users: " + selfColumns,
				selfColumns.contains("email"));
	}

	public void testMainReadChainGuardInsideLocalsMethodShowsRootAcrossPlainMainSelf() {
		String plainBase =
				"@get_items[][locals]\n" +
						"^if(!$MAIN:plain_xxx){\n";
		List<String> plainRoot = getCompletions("www/main_guard_plain_root.p",
				plainBase + "\t$plain_x<caret>\n}\n");
		assertTrue("$plain_x внутри guard должен видеть plain_xxx из $MAIN:plain_xxx read-chain: " + plainRoot,
				plainRoot.contains("plain_xxx") || plainRoot.contains("plain_xxx."));

		String mainBase =
				"@get_items[][locals]\n" +
						"^if(!$MAIN:main_xxx){\n";
		List<String> mainRoot = getCompletions("www/main_guard_main_root.p",
				mainBase + "\t$MAIN:main_x<caret>\n}\n");
		assertTrue("$MAIN:main_x внутри guard должен видеть main_xxx из $MAIN:main_xxx read-chain: " + mainRoot,
				mainRoot.contains("main_xxx") || mainRoot.contains("main_xxx."));

		String selfBase =
				"@get_items[][locals]\n" +
						"^if(!$MAIN:self_xxx){\n";
		List<String> selfRoot = getCompletions("www/main_guard_self_root.p",
				selfBase + "\t$self.self_x<caret>\n}\n");
		assertTrue("$self.self_x внутри guard должен видеть self_xxx как MAIN-equivalent read-chain: " + selfRoot,
				selfRoot.contains("self_xxx") || selfRoot.contains("self_xxx."));
	}

	public void testDollarVar_classOptionsLocalsDoesNotAffectMethodsAboveIt() {
		createParser3FileInDir("www/locals_order_class_before.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"OrderClassBefore\n" +
						"\n" +
						"@before[]\n" +
						"# на основе parser3/tests/176_dir/a.p\n" +
						"$beforeClass[\n" +
						"\t$.visible_key[]\n" +
						"]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_order_class_before.p");
		assertTrue("@OPTIONS locals ниже метода класса не должен делать $beforeClass локальной, есть: " + names,
				names.contains("beforeClass."));
	}

	public void testDollarVar_classOptionsLocalsHidesMethodsBelowItFromSelf() {
		createParser3FileInDir("www/locals_order_class_after.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"OrderClassAfter\n" +
						"\n" +
						"@before[]\n" +
						"# на основе parser3/tests/176_dir/a.p\n" +
						"$beforeClass[ok]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[secret]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_order_class_after.p");
		assertTrue("$self. должен видеть переменную класса из метода до @OPTIONS locals, есть: " + names,
				names.contains("beforeClass"));
		assertFalse("$self. не должен видеть локальную переменную из метода после @OPTIONS locals, есть: " + names,
				names.contains("afterLocal"));
	}

	public void testDollarVar_mainOptionsLocalsDoesNotAffectFollowingClass() {
		createParser3FileInDir("www/locals_main_does_not_affect_class.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@CLASS\n" +
						"ClassAfterMainLocals\n" +
						"\n" +
						"@create[]\n" +
						"$classField[ok]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_main_does_not_affect_class.p");
		assertTrue("@OPTIONS locals в MAIN не должен делать переменные класса локальными, есть: " + names,
				names.contains("classField"));
	}

	public void testDollarVar_allMethodsRespectsSourceFileOptionsOrder() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		createParser3FileInDir("www/locals_all_order_source.p",
				"@before[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$beforeGlobal[\n" +
						"\t$.visible_key[]\n" +
						"]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[\n" +
						"\t$.hidden_key[]\n" +
						"]\n"
		);
		createParser3FileInDir("www/locals_all_order_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$beforeGlobal.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_all_order_target.p");
		assertTrue("ALL_METHODS должен видеть поля глобальной переменной до @OPTIONS locals, есть: " + names,
				names.contains("visible_key"));
	}

	public void testDollarVar_allMethodsDoesNotExposeHashFieldsFromSourceLocalAfterOptions() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		createParser3FileInDir("www/locals_all_after_source.p",
				"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176.html\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[\n" +
						"\t$.hidden_key[]\n" +
						"]\n"
		);
		createParser3FileInDir("www/locals_all_after_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$afterLocal.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_all_after_target.p");
		assertFalse("ALL_METHODS не должен показывать поля локальной переменной после @OPTIONS locals, есть: " + names,
				names.contains("hidden_key"));
	}

	public void testDollarVar_useOnlyRespectsSourceFileOptionsOrder() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("www/locals_use_order_source.p",
				"@before[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$beforeGlobal[\n" +
						"\t$.visible_key[]\n" +
						"]\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@after[]\n" +
						"$afterLocal[\n" +
						"\t$.hidden_key[]\n" +
						"]\n"
		);
		createParser3FileInDir("www/locals_use_order_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"^use[locals_use_order_source.p]\n" +
						"$beforeGlobal.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_use_order_target.p");
		assertTrue("USE_ONLY должен видеть поля глобальной переменной до @OPTIONS locals, есть: " + names,
				names.contains("visible_key"));
		assertFalse("USE_ONLY не должен смешивать поля локальной переменной после @OPTIONS locals, есть: " + names,
				names.contains("hidden_key"));
	}

	public void testDollarVar_allMethodsDoesNotExposeMethodLocalsModifier() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		createParser3FileInDir("www/locals_method_modifier_source.p",
				"@source[][locals]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$methodLocal[secret]\n"
		);
		createParser3FileInDir("www/locals_method_modifier_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_method_modifier_target.p");
		assertFalse("ALL_METHODS не должен показывать переменную из метода с [locals], есть: " + names,
				names.contains("methodLocal"));
	}

	public void testDollarVar_allMethodsRespectsNamedLocalList() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		createParser3FileInDir("www/locals_named_list_source.p",
				"@source[][namedLocal]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$namedLocal[secret]\n" +
						"$globalFromSameMethod[ok]\n"
		);
		createParser3FileInDir("www/locals_named_list_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_named_list_target.p");
		assertFalse("ALL_METHODS не должен показывать переменную из списка локальных, есть: " + names,
				names.contains("namedLocal"));
		assertTrue("ALL_METHODS должен показывать не перечисленную глобальную переменную, есть: " + names,
				names.contains("globalFromSameMethod"));
	}

	public void testDollarVar_useOnlyDoesNotExposeUseAfterCaret() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("www/locals_use_after_source.p",
				"@source[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$lateUseVar[secret]\n"
		);
		createParser3FileInDir("www/locals_use_after_target.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$<caret>\n" +
						"^use[locals_use_after_source.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/locals_use_after_target.p");
		assertFalse("USE_ONLY не должен показывать переменные из ^use[] ниже курсора, есть: " + names,
				names.contains("lateUseVar"));
	}

	public void testDollarVar_parser176ClassWithOptionsLocalsShowsOnlySelfFields() {
		createParser3FileInDir("www/parser176_a.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@one[][locals;one_1]\n" +
						"$one_1[one_1]\n" +
						"$one_2[one_2]\n" +
						"$self.one_3[one_3]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_a.p");
		assertTrue("176/a: $self. должен видеть явное поле one_3, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/a: $self. должен видеть явное поле two_3, есть: " + names,
				names.contains("two_3"));
		assertFalse("176/a: $self. не должен видеть локальную one_1, есть: " + names,
				names.contains("one_1"));
		assertFalse("176/a: $self. не должен видеть локальную one_2, есть: " + names,
				names.contains("one_2"));
		assertFalse("176/a: $self. не должен видеть локальную two_1, есть: " + names,
				names.contains("two_1"));
		assertFalse("176/a: $self. не должен видеть локальную two_2, есть: " + names,
				names.contains("two_2"));
	}

	public void testDollarVar_parser176RealClassWithOptionsLocalsKeepsCreateFields() {
		createParser3FileInDir("www/parser176_real_a.p",
				parser176RealClassA() +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_real_a.p");
		assertTrue("176/a real: @create[] должен оставить self-поле one_1 видимым, есть: " + names,
				names.contains("one_1"));
		assertTrue("176/a real: @create[] должен оставить self-поле one_2 видимым, есть: " + names,
				names.contains("one_2"));
		assertTrue("176/a real: @create[] должен оставить self-поле two_1 видимым, есть: " + names,
				names.contains("two_1"));
		assertTrue("176/a real: @create[] должен оставить self-поле two_2 видимым, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/a real: явное self-поле one_3 должно быть видимым, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/a real: явное self-поле two_3 должно быть видимым, есть: " + names,
				names.contains("two_3"));
	}

	public void testDollarVar_parser176ClassWithoutOptionsLocalsKeepsSimpleClassVars() {
		createParser3FileInDir("www/parser176_b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"b\n" +
						"\n" +
						"@one[][locals;one_1]\n" +
						"$one_1[one_1]\n" +
						"$one_2[one_2]\n" +
						"$self.one_3[one_3]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_b.p");
		assertTrue("176/b: $self. должен видеть one_3, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/b: $self. должен видеть простую глобальную two_2, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/b: $self. должен видеть two_3, есть: " + names,
				names.contains("two_3"));
		assertFalse("176/b: $self. не должен видеть one_1 из метода с [locals], есть: " + names,
				names.contains("one_1"));
		assertFalse("176/b: $self. не должен видеть one_2 из метода с [locals], есть: " + names,
				names.contains("one_2"));
		assertFalse("176/b: $self. не должен видеть two_1 из списка локальных, есть: " + names,
				names.contains("two_1"));
	}

	public void testDollarVar_parser176RealClassWithoutOptionsLocalsKeepsCreateFields() {
		createParser3FileInDir("www/parser176_real_b.p",
				parser176RealClassB() +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_real_b.p");
		assertTrue("176/b real: @create[] должен оставить self-поле one_1 видимым, есть: " + names,
				names.contains("one_1"));
		assertTrue("176/b real: @create[] должен оставить self-поле one_2 видимым, есть: " + names,
				names.contains("one_2"));
		assertTrue("176/b real: @create[] должен оставить self-поле two_1 видимым, есть: " + names,
				names.contains("two_1"));
		assertTrue("176/b real: @create[] должен оставить self-поле two_2 видимым, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/b real: явное self-поле one_3 должно быть видимым, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/b real: явное self-поле two_3 должно быть видимым, есть: " + names,
				names.contains("two_3"));
	}

	public void testDollarVar_parser176ChildOfLocalsClassDoesNotInheritLocalsFlag() {
		createParser3FileInDir("www/parser176_c.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@one[][locals;one_1]\n" +
						"$one_1[one_1]\n" +
						"$one_2[one_2]\n" +
						"$self.one_3[one_3]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"c\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_c.p");
		assertTrue("176/c: наследник должен видеть поле базового класса one_3, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/c: собственная простая two_2 не должна стать локальной из-за locals базового класса, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/c: наследник должен видеть two_3, есть: " + names,
				names.contains("two_3"));
		assertFalse("176/c: локальная one_1 базового класса не должна подтекать, есть: " + names,
				names.contains("one_1"));
		assertFalse("176/c: локальная one_2 базового класса не должна подтекать, есть: " + names,
				names.contains("one_2"));
		assertFalse("176/c: локальная two_1 не должна подтекать, есть: " + names,
				names.contains("two_1"));
	}

	public void testDollarVar_parser176RealChildOfLocalsClassKeepsBaseFieldsFromUseFiles() {
		createParser3FileInDir("www/parser176_real_use/a.p",
				parser176RealClassA()
		);
		createParser3FileInDir("www/parser176_real_use/c.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"c\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\t^rem{ local }\n" +
						"$two_2[two_2]\t^rem{ not local }\n" +
						"$self.two_3[two_3]\t^rem{ not local }\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);
		createParser3FileInDir("www/parser176_real_use/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"^use[a.p]\n" +
						"^use[c.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_real_use/c.p");
		assertTrue("176/c real: наследник должен видеть self-поле one_1 из @create[] базового класса, есть: " + names,
				names.contains("one_1"));
		assertTrue("176/c real: наследник должен видеть self-поле one_2 из @create[] базового класса, есть: " + names,
				names.contains("one_2"));
		assertTrue("176/c real: наследник должен видеть one_3 базового класса, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/c real: наследник должен видеть собственное two_2, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/c real: наследник должен видеть собственное two_3, есть: " + names,
				names.contains("two_3"));
	}

	public void testDollarVar_parser176RealChildWithOwnOptionsLocalsKeepsBaseFieldsFromUseFiles() {
		createParser3FileInDir("www/parser176_real_use_d/a.p",
				parser176RealClassA()
		);
		createParser3FileInDir("www/parser176_real_use_d/d.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"d\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176_dir/d.p\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\t^rem{ local }\n" +
						"$two_2[two_2]\t^rem{ not local }\n" +
						"$self.two_3[two_3]\t^rem{ not local }\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);
		createParser3FileInDir("www/parser176_real_use_d/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/176.html\n" +
						"^use[a.p]\n" +
						"^use[d.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_real_use_d/d.p");
		assertTrue("176/d real: наследник должен видеть self-поле one_1 из @create[] базового класса, есть: " + names,
				names.contains("one_1"));
		assertTrue("176/d real: наследник должен видеть self-поле one_2 из @create[] базового класса, есть: " + names,
				names.contains("one_2"));
		assertTrue("176/d real: наследник должен видеть one_3 базового класса, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/d real: наследник должен видеть унаследованное two_2 из @create[] базового класса, есть: " + names,
				names.contains("two_2"));
		assertTrue("176/d real: явное self-поле two_3 должно быть видимым, есть: " + names,
				names.contains("two_3"));
	}

	public void testDollarVar_parser176ChildWithOwnOptionsLocalsKeepsOnlySelfFields() {
		createParser3FileInDir("www/parser176_d.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@one[][locals;one_1]\n" +
						"$one_1[one_1]\n" +
						"$one_2[one_2]\n" +
						"$self.one_3[one_3]\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"d\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@two[][two_1]\n" +
						"$two_1[two_1]\n" +
						"$two_2[two_2]\n" +
						"$self.two_3[two_3]\n" +
						"\n" +
						"@check[]\n" +
						"$self.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser176_d.p");
		assertTrue("176/d: наследник должен видеть поле базового класса one_3, есть: " + names,
				names.contains("one_3"));
		assertTrue("176/d: наследник должен видеть явное поле two_3, есть: " + names,
				names.contains("two_3"));
		assertFalse("176/d: собственная two_2 должна быть локальной из-за @OPTIONS locals наследника, есть: " + names,
				names.contains("two_2"));
		assertFalse("176/d: локальная one_1 базового класса не должна подтекать, есть: " + names,
				names.contains("one_1"));
		assertFalse("176/d: локальная one_2 базового класса не должна подтекать, есть: " + names,
				names.contains("one_2"));
		assertFalse("176/d: локальная two_1 не должна подтекать, есть: " + names,
				names.contains("two_1"));
	}

	// =============================================================================
	// РАЗДЕЛ 3: $var автокомплит в классе
	// =============================================================================

	/**
	 * $self.<caret> в классе — показывает переменные класса.
	 */
	public void testDollarVar_class_self() {
		createParser3FileInDir("www/test_compl_class.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"TestCompl\n" +
						"\n" +
						"@create[]\n" +
						"# на основе parser3/tests/176_dir/a.p\n" +
						"$self.classVar[val]\n" +
						"\n" +
						"@method[]\n" +
						"$self.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_class.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты для $self. в классе", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("$self. должен содержать classVar, есть: " + names, names.contains("classVar"));
	}

	/**
	 * $self.<caret> в классе с locals — не видит локальные из другого метода.
	 */
	public void testDollarVar_classLocals_selfShowsGlobal() {
		createParser3FileInDir("www/test_compl_cloc.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"TestComplLoc\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"# на основе parser3/tests/176_dir/a.p\n" +
						"\n" +
						"@create[]\n" +
						"$localInCreate[loc]\n" +
						"$self.sharedVar[shared]\n" +
						"\n" +
						"@method[]\n" +
						"$self.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_cloc.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("$self. должен содержать sharedVar, есть: " + names, names.contains("sharedVar"));
		assertFalse("$self. НЕ должен содержать localInCreate, есть: " + names,
				names.contains("localInCreate"));
	}

	public void testClassCompletion_numericClassName() {
		createParser3FileInDir("www/test_class_numeric_completion.p",
				"@main[]\n" +
						"# на основе parser3/tests/268.html\n" +
						"^2<caret>");
		VirtualFile vf = myFixture.findFileInTempDir("www/test_class_numeric_completion.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion для ^2", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("^2 должен содержать 222, есть: " + names, names.contains("222"));
	}

	public void testClassCompletion_numericClassMethods() {
		createParser3FileInDir("www/test_class_numeric_methods_completion.p",
				"@main[]\n" +
						"# на основе parser3/tests/268.html\n" +
						"^222:<caret>");
		VirtualFile vf = myFixture.findFileInTempDir("www/test_class_numeric_methods_completion.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion для ^222:", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("^222: должен содержать create, есть: " + names, names.contains("create"));
		assertTrue("^222: должен содержать method, есть: " + names, names.contains("method"));
	}

	public void testClassCompletion_classNamePrefixFilterContract() {
		assertTrue("Пустой class prefix должен пропускать все классы",
				P3ClassCompletionContributor.shouldAddClassNameForPrefix("User", ""));
		assertTrue("Class prefix должен сравниваться без учёта регистра",
				P3ClassCompletionContributor.shouldAddClassNameForPrefix("User", "us"));
		assertTrue("Numeric class prefix должен сохраняться",
				P3ClassCompletionContributor.shouldAddClassNameForPrefix("222", "2"));
		assertFalse("Несовпадающий class prefix должен отсекать класс до создания lookup",
				P3ClassCompletionContributor.shouldAddClassNameForPrefix("User", "ds"));
	}

	public void testClassCompletion_userPrefixAndClassMethodsStillWorkWithPrefixFilter() {
		List<String> classNames = getCompletions("www/test_class_prefix_completion.p",
				"@main[]\n" +
						"^Us<caret>");
		assertTrue("^Us должен показывать класс User, есть: " + classNames,
				classNames.contains("User"));
		assertFalse("^Us не должен показывать класс Admin с несовпадающим prefix, есть: " + classNames,
				classNames.contains("Admin"));

		List<String> methodNames = getCompletions("www/test_class_prefix_methods_completion.p",
				"@main[]\n" +
						"^User:<caret>");
		assertTrue("^User: должен продолжать показывать create, есть: " + methodNames,
				methodNames.contains("create"));
		assertTrue("^User: должен продолжать показывать validate, есть: " + methodNames,
				methodNames.contains("validate"));
	}

	public void testObjectPropertyFromNumericClassMethodResult_hasHashKeysCompletion() {
		createParser3FileInDir("numeric-object-prop/www/auto.p",
				"@auto[]\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"classes/2Login.p\n"
		);
		createParser3FileInDir("numeric-object-prop/www/classes/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[^self.get_user[]]\n" +
						"\n" +
						"@get_user[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("numeric-object-prop/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.user.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop/www/site.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest.user. должен показать ключи хеша из get_user", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть login, есть: " + names, names.contains("login"));
	}

	public void testObjectPropertyFromParser258RealConstructorResultShowsHashKeys() {
		createParser3FileInDir("www/parser258_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$o[^test::create[hash;value for hash]]\n" +
						"$o.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"test\n" +
						"\n" +
						"@create[kind;v]\n" +
						"\n" +
						"^if($kind eq 'hash'){\n" +
						"\t$result[^hash::create[\n" +
						"\t\t$.type[hash]\n" +
						"\t\t$.value[$v]\n" +
						"\t]]\n" +
						"}{\n" +
						"\t$result[$self]\n" +
						"\t$type[object]\n" +
						"\t$value[$v]\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser258_real.p");
		assertTrue("Реальный Parser3 258: hash-результат конструктора должен дать ключ type, есть: " + names,
				names.contains("type"));
		assertTrue("Реальный Parser3 258: hash-результат конструктора должен дать ключ value, есть: " + names,
				names.contains("value"));
	}

	public void testHashCreate_parser433RealArrayKeysVisibleAfterCopy() {
		createParser3FileInDir("www/parser433_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/433.html\n" +
						"$a[^array::create[]]\n" +
						"$a.05[a5]\n" +
						"$a.20[a20]\n" +
						"$a.10[a30]\n" +
						"$a.25[$void]\n" +
						"$h[^hash::create[$a]]\n" +
						"$h.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser433_real.p");
		assertTrue("Реальный Parser3 433: hash::create[$array] должен видеть ключ 05, есть: " + names,
				names.contains("05"));
		assertTrue("Реальный Parser3 433: hash::create[$array] должен видеть ключ 10, есть: " + names,
				names.contains("10"));
		assertTrue("Реальный Parser3 433: hash::create[$array] должен видеть ключ 20, есть: " + names,
				names.contains("20"));
		assertTrue("Реальный Parser3 433: hash::create[$array] должен видеть ключ 25, есть: " + names,
				names.contains("25"));
	}

	public void testHashUnion_parser433RealUnionKeepsKeysFromBothSources() {
		createParser3FileInDir("www/parser433_real_union.p",
				"@main[]\n" +
						"# на основе parser3/tests/433.html\n" +
						"$a[^array::create[]]\n" +
						"$a.05[a5] $a.20[a20] $a.10[a30] $a.25[$void]\n" +
						"$h[ $.05[h05] $.10[h10] $.1[h1] ]\n" +
						"$u[^h.union[$a]]\n" +
						"$u.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser433_real_union.p");
		assertTrue("Реальный Parser3 433: union должен сохранить ключ 1 из хеша, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 433: union должен сохранить ключ 20 из массива, есть: " + names,
				names.contains("20"));
		assertTrue("Реальный Parser3 433: union должен сохранить общий ключ 05, есть: " + names,
				names.contains("05"));
	}

	public void testHashIntersection_parser433RealIntersectionKeepsOnlyCommonKeys() {
		createParser3FileInDir("www/parser433_real_intersection.p",
				"@main[]\n" +
						"# на основе parser3/tests/433.html\n" +
						"$a[^array::create[]]\n" +
						"$a.05[a5] $a.20[a20] $a.10[a30] $a.25[$void]\n" +
						"$h[ $.05[h05] $.10[h10] $.1[h1] ]\n" +
						"$i[^h.intersection[$a]]\n" +
						"$i.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser433_real_intersection.p");
		assertTrue("Реальный Parser3 433: intersection должен сохранить общий ключ 05, есть: " + names,
				names.contains("05"));
		assertTrue("Реальный Parser3 433: intersection должен сохранить общий ключ 10, есть: " + names,
				names.contains("10"));
		assertFalse("Реальный Parser3 433: intersection не должен оставлять ключ только из хеша, есть: " + names,
				names.contains("1"));
		assertFalse("Реальный Parser3 433: intersection не должен оставлять ключ только из массива, есть: " + names,
				names.contains("20"));
	}

	public void testHashAdd_parser014RealAddMergesSourceHash() {
		createParser3FileInDir("www/parser014_real_hash_add.p",
				"@main[]\n" +
						"# на основе parser3/tests/014.html\n" +
						"$a[$.1[a1] $.2[a2] $.3[a3]]\n" +
						"$b[$.2[b2] $.3[b3] $.4[b4]]\n" +
						"^a.add[$b]\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser014_real_hash_add.p");
		assertTrue("Реальный Parser3 014: add должен сохранить ключ 1 из self, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 014: add должен сохранить общий ключ 2, есть: " + names,
				names.contains("2"));
		assertTrue("Реальный Parser3 014: add должен добавить ключ 4 из аргумента, есть: " + names,
				names.contains("4"));
	}

	public void testHashUnion_parser014RealUnionMergesSourceHash() {
		createParser3FileInDir("www/parser014_real_hash_union.p",
				"@main[]\n" +
						"# на основе parser3/tests/014.html\n" +
						"$a[$.1[a1] $.2[a2] $.3[a3]]\n" +
						"$b[$.2[b2] $.3[b3] $.4[b4]]\n" +
						"$d[^a.union[$b]]\n" +
						"$d.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser014_real_hash_union.p");
		assertTrue("Реальный Parser3 014: union должен сохранить ключ 1 из self, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 014: union должен сохранить общий ключ 2, есть: " + names,
				names.contains("2"));
		assertTrue("Реальный Parser3 014: union должен добавить ключ 4 из аргумента, есть: " + names,
				names.contains("4"));
	}

	public void testHashIntersection_parser014RealIntersectionKeepsOnlyCommonKeys() {
		createParser3FileInDir("www/parser014_real_hash_intersection.p",
				"@main[]\n" +
						"# на основе parser3/tests/014.html\n" +
						"$a[$.1[a1] $.2[a2] $.3[a3]]\n" +
						"$b[$.2[b2] $.3[b3] $.4[b4]]\n" +
						"$d[^a.intersection[$b]]\n" +
						"$d.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser014_real_hash_intersection.p");
		assertTrue("Реальный Parser3 014: intersection должен сохранить общий ключ 2, есть: " + names,
				names.contains("2"));
		assertTrue("Реальный Parser3 014: intersection должен сохранить общий ключ 3, есть: " + names,
				names.contains("3"));
		assertFalse("Реальный Parser3 014: intersection не должен оставлять ключ только из self, есть: " + names,
				names.contains("1"));
		assertFalse("Реальный Parser3 014: intersection не должен оставлять ключ только из аргумента, есть: " + names,
				names.contains("4"));
	}

	public void testHashSub_parser014RealSubRemovesSourceHashKeys() {
		createParser3FileInDir("www/parser014_real_hash_sub.p",
				"@main[]\n" +
						"# на основе parser3/tests/014.html\n" +
						"$a[$.1[a1] $.2[a2] $.3[a3]]\n" +
						"$b[$.2[b2] $.3[b3] $.4[b4]]\n" +
						"^a.sub[$b]\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser014_real_hash_sub.p");
		assertTrue("Реальный Parser3 014: sub должен оставить ключ 1, есть: " + names,
				names.contains("1"));
		assertFalse("Реальный Parser3 014: sub должен убрать общий ключ 2, есть: " + names,
				names.contains("2"));
		assertFalse("Реальный Parser3 014: sub должен убрать общий ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testHashDelete_parser014RealDeleteRemovesKey() {
		createParser3FileInDir("www/parser014_real_hash_delete.p",
				"@main[]\n" +
						"# на основе parser3/tests/014.html\n" +
						"$a[$.1[a1] $.2[a2] $.3[a3]]\n" +
						"^a.delete[2]\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser014_real_hash_delete.p");
		assertTrue("Реальный Parser3 014: delete должен оставить ключ 1, есть: " + names,
				names.contains("1"));
		assertFalse("Реальный Parser3 014: delete должен убрать ключ 2, есть: " + names,
				names.contains("2"));
		assertTrue("Реальный Parser3 014: delete должен оставить ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testHashAlias_parser209RealDirectAliasTracksSourceButHashCreateDoesNot() {
		String base =
				"@main[]\n" +
						"# на основе parser3/tests/209.html\n" +
						"$a1[\n" +
						"\t$.1[a1]\n" +
						"\t$.2[a2]\n" +
						"]\n" +
						"\n" +
						"$a2[$a1]\n" +
						"$a3[^hash::create[$a1]]\n" +
						"$a4[^hash::create[\n" +
						"\t$.3[a3]\n" +
						"\t$.4[a4]\n" +
						"]]\n" +
						"\n" +
						"^a1.add[$a4]\n";

		createParser3FileInDir("www/parser209_real_hash_alias.p", base + "$a2.<caret>\n");
		List<String> aliasNames = getCompletionsFromExistingFile("www/parser209_real_hash_alias.p");
		assertTrue("Реальный Parser3 209: прямой $a2[$a1] должен видеть поздний ключ 3 из $a1, есть: " + aliasNames,
				aliasNames.contains("3"));

		createParser3FileInDir("www/parser209_real_hash_create_copy.p", base + "$a3.<caret>\n");
		List<String> copyNames = getCompletionsFromExistingFile("www/parser209_real_hash_create_copy.p");
		assertTrue("Реальный Parser3 209: hash::create[$a1] должен сохранить исходный ключ 1, есть: " + copyNames,
				copyNames.contains("1"));
		assertFalse("Реальный Parser3 209: hash::create[$a1] не должен видеть поздний ключ 3, есть: " + copyNames,
				copyNames.contains("3"));
	}

	public void testHashKeys_parser203RealUnderscoreKeysMethodUsesCustomColumnName() {
		createParser3FileInDir("www/parser203_real_hash_keys_custom.p",
				"# на основе parser3/tests/203.html\n" +
						"$h[\n" +
						"\t$.1[paf]\n" +
						"\t$.2[misha]\n" +
						"]\n" +
						"\n" +
						"$t[^h._keys[k]]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser203_real_hash_keys_custom.p");
		assertTrue("Реальный Parser3 203: ^hash._keys[k] должен вернуть таблицу с колонкой k, есть: " + names,
				names.contains("k"));
		assertFalse("Реальный Parser3 203: для ^hash._keys[k] не должна оставаться колонка key, есть: " + names,
				names.contains("key"));
	}

	public void testHashKeys_parser210RealUnderscoreKeysMethodReturnsDefaultKeyColumn() {
		createParser3FileInDir("www/parser210_real_hash_keys_default.p",
				"# на основе parser3/tests/210.html\n" +
						"$a[a\"a]\n" +
						"$b[^taint[b\"b]]\n" +
						"$h[\n" +
						"\t$.[$a][$a]\n" +
						"\t$.[$b][$b]\n" +
						"]\n" +
						"\n" +
						"$t[^h._keys[]]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser210_real_hash_keys_default.p");
		assertTrue("Реальный Parser3 210: ^hash._keys[] должен вернуть таблицу с колонкой key, есть: " + names,
				names.contains("key"));
	}

	public void testObjectPropertyFromAutouseNumericClassMethodResult_hasHashKeysCompletion() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("numeric-object-prop-autouse/www/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse/www/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[^self.get_user[]]\n" +
						"\n" +
						"@get_user[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.user.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop-autouse/www/site.p");
		assertTrue("@autouse из соседнего auto.p должен быть виден из site.p",
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject()).hasAutouseVisibleFrom(vf, 0));
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest.user. должен показать ключи хеша из get_user через @autouse", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть login через @autouse, есть: " + names, names.contains("login"));
	}

	public void testObjectPropertyFromAutouseNumericClassMethodResult_keepsAdditiveNestedHashKeys() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("numeric-object-prop-autouse-additive/www/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-additive/www/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[^self.get_user[]]\n" +
						"\n" +
						"@get_user[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-additive/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.x\n" +
						"$LoginTest.user.x[asdf]\n" +
						"$LoginTest.user.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop-autouse-additive/www/site.p");
		assertTrue("@autouse из соседнего auto.p должен быть виден из site.p",
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject()).hasAutouseVisibleFrom(vf, 0));
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest.user. должен показать ключи хеша из метода и additive-записей", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть login из get_user через @autouse, есть: " + names, names.contains("login"));
		assertTrue("Должен быть x из $LoginTest.user.x[asdf], есть: " + names, names.contains("x"));
	}

	public void testObjectPropertyFromAutouseNumericClassMethodResult_keepsAdditiveObjectProperties() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("numeric-object-prop-autouse-object-additive/www/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-object-additive/www/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-object-additive/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.user_var[x]\n" +
						"$LoginTest.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop-autouse-object-additive/www/site.p");
		assertTrue("@autouse из соседнего auto.p должен быть виден из site.p",
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject()).hasAutouseVisibleFrom(vf, 0));
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest. должен показать additive-свойства объекта", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть user_var из $LoginTest.user_var[x], есть: " + names, names.contains("user_var"));
	}

	public void testObjectPropertyFromAutouseNumericClassMethodResult_deduplicatesClassPropertyAndAdditiveHashKey() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("numeric-object-prop-autouse-dedupe/www/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-dedupe/www/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[^self.get_user[]]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get_user[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-dedupe/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.user_var[x]\n" +
						"$LoginTest.user.x[asdf]\n" +
						"$LoginTest.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop-autouse-dedupe/www/site.p");
		assertTrue("@autouse из соседнего auto.p должен быть виден из site.p",
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject()).hasAutouseVisibleFrom(vf, 0));
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest. должен показать свойства без дубля user/user.", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		long userVariants = names.stream()
				.filter(name -> "user".equals(name) || "user.".equals(name))
				.count();
		assertTrue("Должен быть user. с вложенными ключами, есть: " + names, names.contains("user."));
		assertFalse("Не должно быть отдельного user без точки, есть: " + names, names.contains("user"));
		assertEquals("Должен быть только один вариант user/user., есть: " + names, 1, userVariants);
		assertTrue("Должен быть user_var из $LoginTest.user_var[x], есть: " + names, names.contains("user_var"));
	}

	public void testObjectPropertyFromAutouseNumericClassMethodResult_classHashPropertyHasDot() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("numeric-object-prop-autouse-class-hash-dot/www/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-class-hash-dot/www/2Login.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"2Login\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[^self.get_user[]]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get_user[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("numeric-object-prop-autouse-class-hash-dot/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$LoginTest[^2Login::create[]]\n" +
						"$LoginTest.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		VirtualFile vf = myFixture.findFileInTempDir("numeric-object-prop-autouse-class-hash-dot/www/site.p");
		assertTrue("@autouse из соседнего auto.p должен быть виден из site.p",
				ru.artlebedev.parser3.index.P3ClassIndex.getInstance(getProject()).hasAutouseVisibleFrom(vf, 0));
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$LoginTest. должен показать hash-свойство класса с точкой", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Hash-свойство класса должно быть user., есть: " + names, names.contains("user."));
		assertFalse("Hash-свойство класса не должно быть user без точки, есть: " + names, names.contains("user"));
	}

	public void testClassGetterHashPropertyHasDot() throws Exception {
		createParser3FileInDir("getter-hash-prop-dot/www/auto.p",
				"@auto[]\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"classes/User.p\n"
		);
		createParser3FileInDir("getter-hash-prop-dot/www/classes/User.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"########################################\n" +
						"# $result(hash)\n" +
						"########################################\n" +
						"@GET_profile[]\n" +
						"$result[\n" +
						"\t$.login[test]\n" +
						"]\n"
		);
		createParser3FileInDir("getter-hash-prop-dot/www/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$user[^User::create[]]\n" +
						"$user.<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("getter-hash-prop-dot/www/site.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$user. должен показать hash-геттер с точкой", elements);
		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Hash-геттер должен быть profile., есть: " + names, names.contains("profile."));
		assertFalse("Hash-геттер не должен быть profile без точки, есть: " + names, names.contains("profile"));
	}

	public void testAutouseCompletion_classMethodsVisibleWithoutUse() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("autouse-completion/Stat.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Stat\n" +
						"\n" +
						"@create[]\n" +
						"$result[^Stat::new[]]\n" +
						"\n" +
						"@get_info[]\n" +
						"$result[ok]\n"
		);

		createParser3FileInDir("autouse-completion/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$varStat[^Stat::create[]]\n" +
						"^Stat:<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> names = getCompletionsFromExistingFile("autouse-completion/auto.p");
		assertTrue("^Stat: должен содержать get_info при видимом @autouse, есть: " + names,
				names.contains("get_info"));
	}

	public void testAutouseCompletion_objectMethodsVisibleWithoutUse() throws Exception {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("autouse-completion-var/Stat.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Stat\n" +
						"\n" +
						"@create[]\n" +
						"$result[^Stat::new[]]\n" +
						"\n" +
						"@get_info[]\n" +
						"$result[ok]\n"
		);

		createParser3FileInDir("autouse-completion-var/auto.p",
				"@autouse[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/258.html\n" +
						"$varStat[^Stat::create[]]\n" +
						"^varStat.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> names = getCompletionsFromExistingFile("autouse-completion-var/auto.p");
		assertTrue("^varStat. должен содержать get_info при видимом @autouse, есть: " + names,
				names.contains("get_info"));
	}

	public void testDollarCompletion_autouseObjectBaseMethodResultKeepsHashKeys() throws Exception {
		setDocumentRoot("autouse-object-base-method-result/www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("autouse-object-base-method-result/www/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@autouse[className][locals]\n" +
						"$file[/api/_lib/${className}.p]\n" +
						"^if(!-f $file){$file[/api/_lib/data/${className}.p]}\n" +
						"^use[$file]\n"
		);
		setMainAuto("autouse-object-base-method-result/www/auto.p");
		createParser3FileInDir("autouse-object-base-method-result/www/api/_lib/data/Base.p",
				"@CLASS\n" +
						"Base\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@checkFullAccess[id]\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"\t$.code(101)\n" +
						"]\n"
		);
		createParser3FileInDir("autouse-object-base-method-result/www/api/_lib/data/Item.p",
				"@CLASS\n" +
						"Item\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@USE\n" +
						"Base.p\n" +
						"\n" +
						"@BASE\n" +
						"Base\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n"
		);
		createParser3FileInDir("autouse-object-base-method-result/www/api/_mod/page.p",
				"@mod_code[]\n" +
						"$item[^Item::create[]]\n" +
						"$access[^item.checkFullAccess[1]]\n" +
						"$access.<caret>\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<String> names = getCompletionsFromExistingFile("autouse-object-base-method-result/www/api/_mod/page.p");
		assertTrue("$access. должен видеть ok из $result базового метода через @autouse, есть: " + names,
				names.contains("ok"));
		assertTrue("$access. должен видеть code из $result базового метода через @autouse, есть: " + names,
				names.contains("code"));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен остаться открытым", lookup);
		assertNotNull("В popup $access. должен быть выбран первый item", lookup.getCurrentItem());
		assertEquals("Выбранный item $access. должен совпадать с первым элементом списка",
				names.get(0), lookup.getCurrentItem().getLookupString());
	}

	public void testScopeContext_parser226RealAutouseLoadsClassMethod() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("scope-autouse-real-226/226.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"test\n" +
						"\n" +
						"@call[]\n" +
						"it works!\n"
		);
		createParser3FileInDir("scope-autouse-real-226/page.p",
				"# autouse checking\n" +
						"@main[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"^try-catch{^test:call[]}\n" +
						"^try-catch{^zigi:call[]}\n" +
						"^test:c<caret>\n" +
						"\n" +
						"@autouse[name]\n" +
						"^if($name eq \"test\"){\n" +
						"\t^use[226.p]\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-autouse-real-226/page.p");
		assertTrue("Реальный Parser3 226: @autouse должен дать метод test:call, есть: " + names,
				names.contains("call"));
	}

	public void testScopeContext_useOnlyMethodBeforeUseDoesNotShowLaterUse() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-method-before/lib.p",
				"@late_method[]\n" +
						"$result[late]\n"
		);
		createParser3FileInDir("scope-method-before/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^late<caret>\n" +
						"^use[lib.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-method-before/page.p");
		assertFalse("^use[] ниже курсора не должен давать MAIN-метод в USE_ONLY, есть: " + names,
				names.contains("late_method"));
	}

	public void testScopeContext_useOnlyMethodAfterUseShowsMethod() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-method-after/lib.p",
				"@late_method[]\n" +
						"$result[late]\n"
		);
		createParser3FileInDir("scope-method-after/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[lib.p]\n" +
						"^late<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-method-after/page.p");
		assertTrue("^use[] выше курсора должен давать MAIN-метод в USE_ONLY, есть: " + names,
				names.contains("late_method"));
	}

	public void testScopeContext_useOnlyClassBeforeUseDoesNotShowLaterClass() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-class-before/UserLate.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"UserLate\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-class-before/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^User<caret>\n" +
						"^use[UserLate.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-class-before/page.p");
		assertFalse("^use[] ниже курсора не должен давать класс в USE_ONLY, есть: " + names,
				names.contains("UserLate"));
	}

	public void testScopeContext_useOnlyClassAfterUseShowsClass() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-class-after/UserLate.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"UserLate\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-class-after/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[UserLate.p]\n" +
						"^User<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-class-after/page.p");
		assertTrue("^use[] выше курсора должен давать класс в USE_ONLY, есть: " + names,
				names.contains("UserLate"));
	}

	public void testScopeContext_autouseBelowCursorDoesNotExpandClasses() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-autouse-before/autoload.p",
				"@autouse[name]\n" +
						"^use[$name.p]\n"
		);
		createParser3FileInDir("scope-autouse-before/GhostClass.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"GhostClass\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-autouse-before/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"^Ghost<caret>\n" +
						"^use[autoload.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-autouse-before/page.p");
		assertFalse("@autouse из ^use[] ниже курсора не должен расширять классы, есть: " + names,
				names.contains("GhostClass"));
	}

	public void testScopeContext_autouseAboveCursorExpandsClassesButNotMethods() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-autouse-after/autoload.p",
				"@autouse[name]\n" +
						"^use[$name.p]\n"
		);
		createParser3FileInDir("scope-autouse-after/GhostClass.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"GhostClass\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-autouse-after/hidden_methods.p",
				"@ghost_helper[]\n" +
						"$result[hidden]\n"
		);
		createParser3FileInDir("scope-autouse-after/page_class.p",
				"@main[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"^use[autoload.p]\n" +
						"^Ghost<caret>\n"
		);
		createParser3FileInDir("scope-autouse-after/page_method.p",
				"@main[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"^use[autoload.p]\n" +
						"^ghost<caret>\n"
		);

		List<String> classNames = getCompletionsFromExistingFile("scope-autouse-after/page_class.p");
		assertTrue("@autouse выше курсора должен расширять классы, есть: " + classNames,
				classNames.contains("GhostClass"));

		List<String> methodNames = getCompletionsFromExistingFile("scope-autouse-after/page_method.p");
		assertFalse("@autouse не должен расширять MAIN-методы проекта, есть: " + methodNames,
				methodNames.contains("ghost_helper"));
	}

	public void testScopeContext_autoChainAutouseNotHiddenBySameFileUseBelowCursor() throws Exception {
		String root = "scope-autouse-auto-chain-duplicate-use";
		setDocumentRoot(root + "/www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir(root + "/cgi/auto.p",
				"@auto[]\n"
		);
		setMainAuto(root + "/cgi/auto.p");

		createParser3FileInDir(root + "/_data/tests/parser3/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[/api/auto.p]\n"
		);
		createParser3FileInDir(root + "/www/api/auto.p",
				"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"^use[functions.p]\n"
		);
		createParser3FileInDir(root + "/www/api/functions.p",
				"@autouse[className][locals]\n" +
						"$fname[/api/_lib/${className}.p]\n" +
						"^if(!-f $fname){$fname[/api/_lib/data/${className}.p]}\n" +
						"^use[$fname]\n"
		);
		createParser3FileInDir(root + "/www/api/_lib/data/Services.p",
				"@CLASS\n" +
						"Services\n" +
						"\n" +
						"@create[]\n" +
						"$result[^hash::create[]]\n"
		);
		createParser3FileInDir(root + "/www/widget-api/auto.p",
				"@auto[]\n" +
						"^use[/api/functions.p]\n" +
						"^use[functions.p]\n"
		);
		createParser3FileInDir(root + "/www/widget-api/functions.p",
				"@widget_helper[]\n" +
						"$result[ok]\n"
		);
		VirtualFile pageFile = createParser3FileInDir(root + "/_data/tests/parser3/widget_event.p",
				"@main[]\n" +
						"# @autouse должен прийти из auto-chain выше, а не из ^use[] ниже курсора.\n" +
						"^Serv<caret>\n" +
						"^use[/widget-api/auto.p]\n"
		);

		myFixture.configureFromExistingVirtualFile(pageFile);
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), pageFile, myFixture.getCaretOffset());
		assertTrue("@autouse из auto-chain не должен скрываться поздним повторным ^use[] того же файла",
				scopeContext.hasAutouse());

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("^Services должен быть доступен через @autouse из auto-chain, есть: " + names,
				names.contains("Services"));
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Popup completion должен остаться открытым", lookup);
		assertNotNull("В popup ^Services должен быть выбран первый item", lookup.getCurrentItem());
		assertEquals("Выбранный item ^Services должен совпадать с первым элементом списка",
				names.get(0), lookup.getCurrentItem().getLookupString());
	}

	public void testScopeContext_partialClassMethodsFromParser182VisibleWhenBothPartsUsed() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-partial/a1.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a1[]\n" +
						"a1<br />\n" +
						"\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a2[]\n" +
						"a2<br />\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"b\n" +
						"\n" +
						"@b1[]\n" +
						"b1<br />\n"
		);
		createParser3FileInDir("scope-partial/a2.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a3[]\n" +
						"a3<br />\n"
		);
		createParser3FileInDir("scope-partial/page_a.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a1.p]\n" +
						"^use[a2.p]\n" +
						"^a:a<caret>\n"
		);
		createParser3FileInDir("scope-partial/page_b.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a1.p]\n" +
						"^use[a2.p]\n" +
						"^b:b<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-partial/page_a.p");
		assertTrue("182/partial: должен быть метод из первой части partial-класса, есть: " + names,
				names.contains("a1"));
		assertTrue("182/partial: должен быть метод из второй части partial-класса, есть: " + names,
				names.contains("a2"));
		assertTrue("182/partial: должен быть метод из подключённого a2.p, есть: " + names,
				names.contains("a3"));

		List<String> bNames = getCompletionsFromExistingFile("scope-partial/page_b.p");
		assertTrue("182/partial: должен быть метод класса b из реального a1.p, есть: " + bNames,
				bNames.contains("b1"));
	}

	public void testScopeContext_parser182ReplaceUseOverridesPreviousClassAndKeepsNestedUse() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser182-replace/a1.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a1[]\n" +
						"a1<br />\n" +
						"\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a2[]\n" +
						"a2<br />\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"b\n" +
						"\n" +
						"@b1[]\n" +
						"b1<br />\n"
		);
		createParser3FileInDir("scope-parser182-replace/a2.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a3[]\n" +
						"a3<br />\n"
		);
		createParser3FileInDir("scope-parser182-replace/a3.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@a1[]\n" +
						"new a1<br />\n" +
						"\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"c\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"a4.p\n" +
						"\n" +
						"@c1[]\n" +
						"c1<br />\n"
		);
		createParser3FileInDir("scope-parser182-replace/a4.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"c\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@c2[]\n" +
						"c2<br />\n"
		);
		createParser3FileInDir("scope-parser182-replace/page_a.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a1.p]\n" +
						"^use[a2.p]\n" +
						"^use[a3.p; $.replace(true)]\n" +
						"^a:a<caret>\n"
		);
		createParser3FileInDir("scope-parser182-replace/page_c.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a1.p]\n" +
						"^use[a2.p]\n" +
						"^use[a3.p; $.replace(true)]\n" +
						"^c:c<caret>\n"
		);

		List<String> aNames = getCompletionsFromExistingFile("scope-parser182-replace/page_a.p");
		assertTrue("182/replace: заменяющий a3.p должен оставить новый a1, есть: " + aNames,
				aNames.contains("a1"));
		assertFalse("182/replace: старый partial-метод a2 после $.replace(true) должен пропасть, есть: " + aNames,
				aNames.contains("a2"));
		assertFalse("182/replace: старый partial-метод a3 после $.replace(true) должен пропасть, есть: " + aNames,
				aNames.contains("a3"));

		List<String> cNames = getCompletionsFromExistingFile("scope-parser182-replace/page_c.p");
		assertTrue("182/replace: c1 из заменяющего a3.p должен быть виден, есть: " + cNames,
				cNames.contains("c1"));
		assertTrue("182/replace: c2 из @USE a4.p внутри a3.p должен быть виден, есть: " + cNames,
				cNames.contains("c2"));
	}

	public void testScopeContext_partialClassMethodFromUnusedPartIsHidden() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-partial-hidden/a1.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a1[]\n"
		);
		createParser3FileInDir("scope-partial-hidden/a2.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@a2[]\n"
		);
		createParser3FileInDir("scope-partial-hidden/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a1.p]\n" +
						"^a:a<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-partial-hidden/page.p");
		assertTrue("Видимая часть partial-класса должна показываться, есть: " + names,
				names.contains("a1"));
		assertFalse("Неподключённая часть partial-класса не должна показываться, есть: " + names,
				names.contains("a2"));
	}

	public void testScopeContext_parser182PartialMethodsFromTransitiveUseVisible() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser182-transitive/a3.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"c\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"a4.p\n" +
						"\n" +
						"@c1[]\n"
		);
		createParser3FileInDir("scope-parser182-transitive/a4.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"c\n" +
						"\n" +
						"@OPTIONS\n" +
						"partial\n" +
						"\n" +
						"@c2[]\n"
		);
		createParser3FileInDir("scope-parser182-transitive/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a3.p]\n" +
						"^c:c<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser182-transitive/page.p");
		assertTrue("182/transitive: метод из прямо подключённой partial-части должен быть виден, есть: " + names,
				names.contains("c1"));
		assertTrue("182/transitive: метод из partial-части через @USE внутри a3.p должен быть виден, есть: " + names,
				names.contains("c2"));
	}

	public void testScopeContext_duplicateUseDoesNotDuplicateMainMethodsFromParser366() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser366/shared.p",
				"@shared_method[]\n" +
						"$result[ok]\n"
		);
		createParser3FileInDir("scope-parser366/first.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"shared.p\n"
		);
		createParser3FileInDir("scope-parser366/second.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"shared.p\n"
		);
		createParser3FileInDir("scope-parser366/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/366.html\n" +
						"^use[first.p]\n" +
						"^use[second.p]\n" +
						"^shared<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser366/page.p");
		long count = names.stream().filter("shared_method"::equals).count();
		assertEquals("366: повторный @USE одного файла не должен дублировать метод, есть: " + names,
				1, count);
	}

	public void testScopeContext_parser366RealDuplicateUseKeepsSingleVisibleFile() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser366-real/366.p",
				"@auto[]\n" +
						"$LOG[$LOG 366.p used\n" +
						"]\n"
		);
		createParser3FileInDir("scope-parser366-real/test-duplicate.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"366.p\n" +
						"\n" +
						"@auto[]\n" +
						"$LOG[$LOG test-duplicate.p used\n" +
						"]\n"
		);
		VirtualFile page = createParser3FileInDir("scope-parser366-real/test.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"366.p\n" +
						"test-duplicate.p\n" +
						"\n" +
						"@auto[]\n" +
						"$LOG[$LOG test.p used\n" +
						"]\n"
		);

		List<VirtualFile> visibleFiles = new ru.artlebedev.parser3.visibility.P3ScopeContext(
				getProject(), page, page.getLength() > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) page.getLength()
		).getVisibleFiles();
		long rootUseCount = visibleFiles.stream().filter(file -> "366.p".equals(file.getName())).count();
		long duplicateUseCount = visibleFiles.stream().filter(file -> "test-duplicate.p".equals(file.getName())).count();
		assertEquals("366 real: повторный @USE 366.p должен попасть в область видимости один раз, есть: " + visibleFiles,
				1, rootUseCount);
		assertEquals("366 real: test-duplicate.p должен попасть в область видимости один раз, есть: " + visibleFiles,
				1, duplicateUseCount);
	}

	public void testVariableScopeContextUsesAlreadyComputedUseOffsets() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile currentFile = createParser3FileInDir("scope-context-reuse/current.p",
				// Минимальный fixture для проверки переиспользования уже рассчитанного use-offset.
				"@main[]\n" +
						"$current[1]\n");
		VirtualFile futureUseFile = createParser3FileInDir("scope-context-reuse/future-use.p",
				// Минимальный fixture для проверки позиционной видимости внешнего файла.
				"@main[]\n" +
						"$external[1]\n");

		java.util.Map<VirtualFile, Integer> useOffsets = new java.util.HashMap<>();
		useOffsets.put(futureUseFile, 100);
		P3VariableScopeContext scopeContext = new P3VariableScopeContext(
				getProject(),
				currentFile,
				10,
				java.util.Arrays.asList(currentFile, futureUseFile),
				useOffsets);

		assertEquals("Переданный use-offset должен сохраниться без пересборки P3ScopeContext",
				100, scopeContext.getUseOffset(futureUseFile));
		assertFalse("Файл из будущего ^use[] не должен быть видим в позиции до use-offset",
				scopeContext.isSourceVisibleAtCursor(futureUseFile));
	}

	public void testAllProjectFilesCacheRefreshesAfterParser3Modification() {
		ru.artlebedev.parser3.visibility.P3VisibilityService visibilityService =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(getProject());
		VirtualFile firstFile = createParser3FileInDir("all-project-cache/first.p",
				// Минимальный fixture для проверки кеша списка Parser3-файлов.
				"@main[]\n" +
						"$first[1]\n");
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> firstRead = visibilityService.getAllProjectFiles();
		assertTrue("Первый файл должен быть в списке Parser3-файлов",
				firstRead.contains(firstFile));

		VirtualFile secondFile = createParser3FileInDir("all-project-cache/second.p",
				// Минимальный fixture для проверки инвалидации кеша списка Parser3-файлов.
				"@main[]\n" +
						"$second[1]\n");
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> secondRead = visibilityService.getAllProjectFiles();
		assertTrue("Кеш списка Parser3-файлов должен обновиться после добавления файла",
				secondRead.contains(secondFile));
	}

	public void testScopeContext_cyclicBaseFromParser387DoesNotOverflowCompletion() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser387/A.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"A\n" +
						"\n" +
						"@BASE\n" +
						"B\n" +
						"\n" +
						"@a_method[]\n"
		);
		createParser3FileInDir("scope-parser387/B.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"B\n" +
						"\n" +
						"@BASE\n" +
						"A\n" +
						"\n" +
						"@b_method[]\n"
		);
		createParser3FileInDir("scope-parser387/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/387_dir/A.p\n" +
						"^use[A.p]\n" +
						"^use[B.p]\n" +
						"^A:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser387/page.p");
		assertTrue("387: собственный метод A должен быть виден при циклическом @BASE, есть: " + names,
				names.contains("a_method"));
		assertTrue("387: метод B должен быть виден через @BASE без зацикливания, есть: " + names,
				names.contains("b_method"));
	}

	public void testScopeContext_parser387RealCyclicBaseDoesNotOverflowCompletion() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser387-real/A.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"A\n" +
						"\n" +
						"@BASE\n" +
						"B\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-parser387-real/B.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"B\n" +
						"\n" +
						"@BASE\n" +
						"A\n" +
						"\n" +
						"@create[]\n" +
						"\n"
		);
		createParser3FileInDir("scope-parser387-real/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/387_dir/A.p\n" +
						"^use[A.p]\n" +
						"^use[B.p]\n" +
						"^A:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser387-real/page.p");
		long createCount = names.stream().filter("create"::equals).count();
		assertEquals("387 real: create должен быть виден один раз без зацикливания @BASE, есть: " + names,
				1, createCount);
	}

	public void testScopeContext_parser368RealProcessGeneratedClassMethodVisible() {
		createParser3FileInDir("scope-parser368-real/368.p",
				"@main[]\n" +
						"# на основе parser3/tests/368.html\n" +
						"\n" +
						"$o[^O::create[]]\n" +
						"object: ^show[$o]\n" +
						"class: ^show[$O:CLASS]\n" +
						"\n" +
						"^process{@CLASS\n" +
						"P\n" +
						"\n" +
						"^@create[]\n" +
						"}[ $.file[process.p] ]\n" +
						"\n" +
						"$p[^P::create[]]\n" +
						"process object: ^show[$p]\n" +
						"process class: ^show[$P:CLASS]\n" +
						"^P:<caret>\n" +
						"\n" +
						"^process{@CLASS\n" +
						"P2\n" +
						"\n" +
						"^@create[]\n" +
						"}\n" +
						"process without file specified: ^show[$P2:CLASS]\n" +
						"\n" +
						"@show[o]\n" +
						"$v[^reflection:filename[$o]]\n" +
						"$result[^v.match[^^.+/][]{/-real-path-was-here-/}]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"O\n" +
						"\n" +
						"@create[]\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser368-real/368.p");
		assertTrue("Реальный Parser3 368: метод create из process-generated класса P должен быть виден, есть: " + names,
				names.contains("create"));
	}

	public void testProcessGeneratedMethodCompletionUnescapesCaretSemicolonInTailText() {
		LookupElementPresentation presentation = getCompletionPresentation(
				"process-generated-method-escaped-tail.p",
				"@main[]\n" +
						"^if(^Debug:isDeveloper[]){\n" +
						"\t^process[$MAIN:CLASS]{@test2[hExcepti^;ontStack]^#0Aasdf}\n" +
						"}\n" +
						"^tes<caret>\n",
				"test2"
		);

		String tailText = presentation.getTailText();
		assertNotNull("test2 должен иметь tailText с параметрами", tailText);
		assertTrue("tailText должен показывать ; без escape-каретки: " + tailText,
				tailText.contains("[hExcepti;ontStack]"));
		assertFalse("tailText не должен показывать raw ^; из process-строки: " + tailText,
				tailText.contains("^;"));
	}

	public void testScopeContext_getDefaultFromParser178IsNotPlainPropertyCompletion() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser178/a.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@create[]\n"
		);
		createParser3FileInDir("scope-parser178/b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"b\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@GET_DEFAULT[sName]\n" +
						"$result[$sName]\n" +
						"\n" +
						"@b_method[]\n"
		);
		createParser3FileInDir("scope-parser178/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/178.html\n" +
						"^use[a.p]\n" +
						"^use[b.p]\n" +
						"^b:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser178/page.p");
		assertTrue("178: обычный метод наследника должен быть виден, есть: " + names,
				names.contains("b_method"));
		assertFalse("178: GET_DEFAULT не должен попадать в обычный completion методов/свойств, есть: " + names,
				names.contains("GET_DEFAULT"));
		assertFalse("178: GET_DEFAULT не должен превращаться в DEFAULT-свойство, есть: " + names,
				names.contains("DEFAULT"));
	}

	public void testScopeContext_parser178RealGetDefaultDoesNotBecomePlainMethodOrProperty() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser178-real/178a.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"a\n" +
						"\n" +
						"@auto[]\n" +
						"$_a[a]\n" +
						"\n" +
						"@create[]\n" +
						"$a[a]\n" +
						"\n" +
						"@_default[sName;sFrom]\n" +
						"Unknown field '$sName' was requested (gefault getter from class '$sFrom' executed)\n"
		);
		createParser3FileInDir("scope-parser178-real/178b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"b\n" +
						"\n" +
						"@BASE\n" +
						"a\n" +
						"\n" +
						"@auto[]\n" +
						"$_b[b]\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"$b[b]\n" +
						"\n" +
						"@GET_DEFAULT[sName]\n" +
						"^_default[$sName;b]\n"
		);
		createParser3FileInDir("scope-parser178-real/178c.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"c\n" +
						"\n" +
						"@BASE\n" +
						"b\n" +
						"\n" +
						"@auto[]\n" +
						"$_c[c]\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"$c[c]\n" +
						"\n" +
						"@GET_DEFAULT[sName]\n" +
						"^_default[$sName;c]\n"
		);
		createParser3FileInDir("scope-parser178-real/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/178.html\n" +
						"^use[178a.p]\n" +
						"^use[178b.p]\n" +
						"^use[178c.p]\n" +
						"^c:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser178-real/page.p");
		assertTrue("178 real: обычный create должен остаться видимым, есть: " + names,
				names.contains("create"));
		assertFalse("178 real: GET_DEFAULT не должен попадать в обычный completion методов, есть: " + names,
				names.contains("GET_DEFAULT"));
		assertFalse("178 real: GET_DEFAULT не должен превращаться в DEFAULT-свойство, есть: " + names,
				names.contains("DEFAULT"));
	}

	public void testScopeContext_parser182UserClassCanExtendBuiltinArrayMethods() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser182-array/a7.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"array\n" +
						"\n" +
						"@is-user[]\n" +
						"$result[yes]\n"
		);
		createParser3FileInDir("scope-parser182-array/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[a7.p]\n" +
						"^array:is<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser182-array/page.p");
		assertTrue("182/a7: пользовательский метод класса array с дефисом должен быть виден, есть: " + names,
				names.contains("is-user"));
	}

	public void testScopeContext_parser257WhitespaceAroundClassDirectivesKeepsInheritance() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser257/classes.p",
				"@CLASS \t\n" +
						"a\t \n" +
						"\n" +
						"@OPTIONS    \n" +
						"partial \t\n" +
						"locals\t \n" +
						"\n" +
						"@base_method[]\n" +
						"$result[base]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"b   \n" +
						"\n" +
						"@OPTIONS    \n" +
						"locals \t\n" +
						"\n" +
						"@BASE\t   \n" +
						"a\n" +
						"\n" +
						"@child_method[]\n" +
						"$result[child]\n"
		);
		createParser3FileInDir("scope-parser257/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/257.html\n" +
						"^use[classes.p]\n" +
						"^b:<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser257/page.p");
		assertTrue("257: пробелы после @CLASS/@BASE не должны ломать метод наследника, есть: " + names,
				names.contains("child_method"));
		assertTrue("257: пробелы после @OPTIONS/@BASE не должны ломать наследование, есть: " + names,
				names.contains("base_method"));
	}

	public void testScopeContext_parser257RealWhitespaceAroundClassDirectivesKeepsMethodVisible() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-parser257-real/classes.p",
				"@main[]\n" +
						"# на основе parser3/tests/257.html\n" +
						"^b:m[]\n" +
						"\n" +
						"\n" +
						"# The whitespaces after @METACOMMANDS and their options are typed intentionally.\n" +
						"# Also, they should not cause a compilers' exceptions.\n" +
						"@CLASS \n" +
						"a\t \n" +
						"\n" +
						"@OPTIONS    \n" +
						"partial \n" +
						"locals\t \n" +
						"\n" +
						"@m[]\n" +
						"a\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"b   \n" +
						"\n" +
						"@OPTIONS    \n" +
						"locals \t\n" +
						"\n" +
						"@BASE\t   \n" +
						"a\n" +
						"\n" +
						"@m[]\n" +
						"^BASE:m[]b\n" +
						"\n" +
						"^b:m<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser257-real/classes.p");
		long mCount = names.stream().filter("m"::equals).count();
		assertEquals("257 real: метод m должен быть виден один раз несмотря на пробелы в директивах, есть: " + names,
				1, mCount);
	}

	public void testScopeContext_baseMethodFromUseAboveCursorVisible() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-base-visible/Base.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Base\n" +
						"\n" +
						"@base_method[]\n"
		);
		createParser3FileInDir("scope-base-visible/Child.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Child\n" +
						"\n" +
						"@BASE\n" +
						"Base\n" +
						"\n" +
						"@child_method[]\n"
		);
		createParser3FileInDir("scope-base-visible/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/051.html\n" +
						"^use[Base.p]\n" +
						"^use[Child.p]\n" +
						"^Child:base<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-base-visible/page.p");
		assertTrue("@BASE из видимого файла должен давать метод базового класса, есть: " + names,
				names.contains("base_method"));
	}

	public void testScopeContext_parser051RealAbsoluteUseShowsBaseMethod() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		setDocumentRootToProjectBase();

		createParser3FileInDir("tests/051b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"b\n" +
						"\n" +
						"@auto[]\n" +
						"$test[b]\n" +
						"\n" +
						"@method[]\n" +
						"base.test=$test<br>\n" +
						"class.test=$CLASS.test<br>\n" +
						"\n" +
						"@base_method[]\n" +
						"bm\n" +
						"^child_method[]\n"
		);
		createParser3FileInDir("tests/051t.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"/tests/051b.p\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"t\n" +
						"\n" +
						"@BASE\n" +
						"b\n" +
						"\n" +
						"@auto[]\n" +
						"$test[t]\n" +
						"\n" +
						"@create[]\n" +
						"$test[ct]\n" +
						"\n" +
						"@method[]\n" +
						"t.test=$test<br>\n" +
						"^b:method[]<br>\n" +
						"^method2[]\n" +
						"\n" +
						"@child_method[]\n" +
						"cm\n" +
						"\n" +
						"@method2[]\n" +
						"tm2\n"
		);
		createParser3FileInDir("tests/051.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"/tests/051t.p\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/051.html\n" +
						"$t[^t::create[]]\n" +
						"^t.method[]\n" +
						"<hr>\n" +
						"^t.base<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("tests/051.p");
		assertTrue("Реальный Parser3 051: абсолютный @USE должен дать метод базового класса, есть: " + names,
				names.contains("base_method"));
	}

	public void testScopeContext_parser191RealObjectCompletionShowsBaseAndChildMethods() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("scope-parser191/191_a.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"A\n" +
						"\n" +
						"@auto[]\n" +
						"$sa[sa_a]\n" +
						"$sv[sv_a]\n" +
						"\n" +
						"@create[]\n" +
						"$da[da_a]\n" +
						"$dv[dv_a]\n" +
						"\n" +
						"@print_a[]\n" +
						"A/^^print_a[]:<br />\n" +
						"\n" +
						"@print_v[]\n" +
						"A/^^print_v[]:<br />\n" +
						"\n" +
						"@class_a[]\n" +
						"$result[$CLASS]\n" +
						"\n" +
						"@class_v[]\n" +
						"$result[$CLASS]\n"
		);
		createParser3FileInDir("scope-parser191/191_b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"B\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"191_a.p\n" +
						"\n" +
						"@BASE\n" +
						"A\n" +
						"\n" +
						"@auto[]\n" +
						"$sb[sb_b]\n" +
						"$sv[sv_b]\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"$db[db_b]\n" +
						"$dv[dv_b]\n" +
						"\n" +
						"@print_b[]\n" +
						"B/^^print_b[]:<br />\n" +
						"\n" +
						"@print_v[]\n" +
						"B/^^print_v[]:<br />\n" +
						"\n" +
						"@class_b[]\n" +
						"$result[$CLASS]\n" +
						"\n" +
						"@class_v[]\n" +
						"$result[$CLASS]\n"
		);
		createParser3FileInDir("scope-parser191/page.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"191_a.p\n" +
						"191_b.p\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$oB1[^B::create[]]\n" +
						"^oB1.print_<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser191/page.p");
		assertTrue("Реальный Parser3 191: объект B должен видеть метод A.print_a, есть: " + names,
				names.contains("print_a"));
		assertTrue("Реальный Parser3 191: объект B должен видеть метод B.print_b, есть: " + names,
				names.contains("print_b"));
		assertTrue("Реальный Parser3 191: объект B должен видеть переопределённый print_v, есть: " + names,
				names.contains("print_v"));
	}

	public void testScopeContext_parser191RealStaticCompletionShowsBaseAndChildMethods() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("scope-parser191-static/191_a.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"A\n" +
						"\n" +
						"@class_a[]\n" +
						"$result[$CLASS]\n" +
						"\n" +
						"@class_v[]\n" +
						"$result[$CLASS]\n"
		);
		createParser3FileInDir("scope-parser191-static/191_b.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"B\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@USE\n" +
						"191_a.p\n" +
						"\n" +
						"@BASE\n" +
						"A\n" +
						"\n" +
						"@class_b[]\n" +
						"$result[$CLASS]\n" +
						"\n" +
						"@class_v[]\n" +
						"$result[$CLASS]\n"
		);
		createParser3FileInDir("scope-parser191-static/page.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@USE\n" +
						"191_a.p\n" +
						"191_b.p\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"^B:class_<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-parser191-static/page.p");
		assertTrue("Реальный Parser3 191: класс B должен видеть статический метод A.class_a, есть: " + names,
				names.contains("class_a"));
		assertTrue("Реальный Parser3 191: класс B должен видеть статический метод B.class_b, есть: " + names,
				names.contains("class_b"));
		assertTrue("Реальный Parser3 191: класс B должен видеть переопределённый class_v, есть: " + names,
				names.contains("class_v"));
	}

	public void testScopeContext_baseMethodFromUseBelowCursorHidden() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createParser3FileInDir("scope-base-hidden/Base.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Base\n" +
						"\n" +
						"@base_method[]\n"
		);
		createParser3FileInDir("scope-base-hidden/Child.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Child\n" +
						"\n" +
						"@BASE\n" +
						"Base\n" +
						"\n" +
						"@child_method[]\n"
		);
		createParser3FileInDir("scope-base-hidden/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/051.html\n" +
						"^Child:base<caret>\n" +
						"^use[Base.p]\n" +
						"^use[Child.p]\n"
		);

		List<String> names = getCompletionsFromExistingFile("scope-base-hidden/page.p");
		assertFalse("@BASE из ^use[] ниже курсора не должен давать метод базового класса, есть: " + names,
				names.contains("base_method"));
	}

	public void testScopeContext_reverseMethodVisibilityFiltersCallFiles() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile lib = createParser3FileInDir("scope-reverse-method/lib.p",
				"@target_method[]\n" +
						"$result[ok]\n"
		);
		VirtualFile visibleCaller = createParser3FileInDir("scope-reverse-method/visible.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[lib.p]\n" +
						"^target_method[]\n"
		);
		VirtualFile hiddenCaller = createParser3FileInDir("scope-reverse-method/hidden.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^target_method[]\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> result = P3ScopeContext.filterFilesThatCanSeeMethod(
				getProject(),
				lib,
				null,
				Arrays.asList(visibleCaller, hiddenCaller));

		assertTrue("Обратная видимость метода должна оставить файл с ^use[], есть: " + result,
				result.contains(visibleCaller));
		assertFalse("Обратная видимость метода не должна оставлять файл без ^use[], есть: " + result,
				result.contains(hiddenCaller));
	}

	public void testScopeContext_reverseClassVisibilityUsesAutouseAndUse() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile userClass = createParser3FileInDir("scope-reverse-class/User.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n"
		);
		VirtualFile usePage = createParser3FileInDir("scope-reverse-class/use_page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^use[User.p]\n" +
						"^User:create[]\n"
		);
		VirtualFile autousePage = createParser3FileInDir("scope-reverse-class/autouse_page.p",
				"@main[]\n" +
						"# на основе parser3/tests/226.html\n" +
						"^use[autoload.p]\n" +
						"^User:create[]\n"
		);
		VirtualFile hiddenPage = createParser3FileInDir("scope-reverse-class/hidden_page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^User:create[]\n"
		);
		createParser3FileInDir("scope-reverse-class/autoload.p",
				"@autouse[name]\n" +
						"^use[$name.p]\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> result = P3ScopeContext.getReverseClassSearchFiles(getProject(), userClass);

		assertTrue("Класс должен быть виден из файла с прямым ^use[], есть: " + result,
				result.contains(usePage));
		assertTrue("Класс должен быть виден из файла с видимым @autouse, есть: " + result,
				result.contains(autousePage));
		assertFalse("Класс не должен быть виден из файла без ^use[] и без @autouse, есть: " + result,
				result.contains(hiddenPage));
	}

	public void testScopeContext_reverseClassVisibilityCacheInvalidatesWhenUseChanges() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile userClass = createParser3FileInDir("scope-reverse-class-cache/User.p",
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n"
		);
		VirtualFile page = createParser3FileInDir("scope-reverse-class-cache/page.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^User:create[]\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> firstResult = P3ScopeContext.getReverseClassSearchFiles(getProject(), userClass);
		assertFalse("До добавления ^use[] класс не должен быть виден из page.p, есть: " + firstResult,
				firstResult.contains(page));
		List<VirtualFile> cachedResult = P3ScopeContext.getReverseClassSearchFiles(getProject(), userClass);
		assertEquals("Повторный запрос обратной видимости должен вернуть тот же результат из кеша",
				firstResult, cachedResult);

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(page);
			assertNotNull("Должен существовать document тестового Parser3-файла", document);
			int insertOffset = document.getText().indexOf("^User:create[]");
			assertTrue("Fixture должен содержать вызов ^User:create[]", insertOffset >= 0);
			document.insertString(insertOffset, "^use[User.p]\n");
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> secondResult = P3ScopeContext.getReverseClassSearchFiles(getProject(), userClass);
		assertTrue("После добавления ^use[] кеш обратной видимости должен инвалидироваться, есть: " + secondResult,
				secondResult.contains(page));
	}

	public void testScopeContext_reverseClassNavigationUsesIndexedCandidates() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		VirtualFile userClass = createParser3FileInDir("scope-reverse-class-navigation/User.p",
				"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@validate[]\n"
		);
		VirtualFile page = createParser3FileInDir("scope-reverse-class-navigation/page.p",
				"@main[]\n" +
						"^use[User.p]\n" +
						"^User:create[]\n"
		);
		VirtualFile hiddenPage = createParser3FileInDir("scope-reverse-class-navigation/hidden.p",
				"@main[]\n" +
						"^User:create[]\n"
		);
		VirtualFile childClass = createParser3FileInDir("scope-reverse-class-navigation/Child.p",
				"@USE\n" +
						"User.p\n" +
						"\n" +
						"@CLASS\n" +
						"Child\n" +
						"\n" +
						"@BASE\n" +
						"User\n" +
						"\n" +
						"@run[]\n" +
						"^self.validate[]\n"
		);

		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> result = P3ScopeContext.getReverseClassNavigationFiles(getProject(), userClass, "User");
		assertTrue("Файл с явным ^use[] и вызовом класса должен попасть в обратную навигацию: " + result,
				result.contains(page));
		assertTrue("Файл с наследником через @BASE должен попасть в обратную навигацию: " + result,
				result.contains(childClass));
		assertFalse("Файл с вызовом класса без видимого ^use[] не должен попасть в обратную навигацию: " + result,
				result.contains(hiddenPage));

		List<VirtualFile> cachedResult = P3ScopeContext.getReverseClassNavigationFiles(getProject(), userClass, "User");
		assertEquals("Повторный запрос обратной навигации класса должен вернуть тот же результат из кеша",
				result, cachedResult);

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(hiddenPage);
			assertNotNull("Должен существовать document тестового Parser3-файла", document);
			int insertOffset = document.getText().indexOf("^User:create[]");
			assertTrue("Fixture должен содержать вызов ^User:create[]", insertOffset >= 0);
			document.insertString(insertOffset, "^use[User.p]\n");
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();

		List<VirtualFile> invalidatedResult = P3ScopeContext.getReverseClassNavigationFiles(getProject(), userClass, "User");
		assertTrue("После добавления ^use[] кеш обратной навигации класса должен инвалидироваться: " + invalidatedResult,
				invalidatedResult.contains(hiddenPage));
	}

	// =============================================================================
	// РАЗДЕЛ 4: ^var. автокомплит методов объекта
	// =============================================================================

	/**
	 * ^user.<caret> — показывает методы User.
	 */
	public void testCaretVarDot_methods() {
		createParser3FileInDir("www/test_compl_methods.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"^user.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_methods.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть методы User", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть validate[], есть: " + names,
				names.stream().anyMatch(n -> n.contains("validate")));
		assertTrue("Должен быть save[], есть: " + names,
				names.stream().anyMatch(n -> n.contains("save")));
	}

	public void testCaretMethodCompletion_stopsOnSlashBeforePathSegment() {
		createParser3FileInDir("www/test_method_completion_stop_slash.p",
				"@main[]\n" +
						"# реальный минимальный кейс остановки completion после /\n" +
						"$last_json_src[$self.cacheDirType/^self.options.dt_end.sql-string[date]/ids.<caret>]"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_method_completion_stop_slash.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() : Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertFalse("После /ids. не должны предлагаться методы объекта: " + names,
				names.stream().anyMatch(n -> n.contains("join") || n.contains("select")));
		assertTrue("После /ids. должны оставаться пользовательские шаблоны: " + names,
				names.contains("curl:load[]"));
	}

	public void testCaretMethodCompletion_stopsOnAmpersandBeforeText() {
		createParser3FileInDir("www/test_method_completion_stop_ampersand.p",
				"@main[]\n" +
						"# реальный минимальный кейс остановки completion после &\n" +
						"^1&asdf.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_method_completion_stop_ampersand.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() : Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertFalse("После ^1&asdf. не должны предлагаться методы объекта: " + names,
				names.stream().anyMatch(n -> n.contains("join") || n.contains("select")));
		assertTrue("После ^1&asdf. должны оставаться пользовательские шаблоны: " + names,
				names.contains("curl:load[]"));
	}

	public void testCaretMethodCompletion_unknownReceiverShowsBuiltinObjectMethods() {
		createParser3FileInDir("www/test_method_completion_unknown_receiver_no_builtin_methods.p",
				"@main[]\n" +
						"$var[asdf]\n" +
						"^var.<caret>\n" +
						"^some.\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_method_completion_unknown_receiver_no_builtin_methods.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() : Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Для неизвестного receiver должны показываться builtin object methods: " + names,
				names.contains("save") && names.contains("select") && names.contains("join"));
		assertTrue("Пользовательские шаблоны должны оставаться доступными: " + names,
				names.contains("foreach[]"));

		myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("^some.") + "^some.".length());
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] unresolvedElements = myFixture.getLookupElements();
		List<String> unresolvedNames = unresolvedElements == null ? List.of() : Arrays.stream(unresolvedElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Для полностью неизвестного receiver тоже должны показываться builtin object methods: " + unresolvedNames,
				unresolvedNames.contains("save") && unresolvedNames.contains("select") && unresolvedNames.contains("join"));
		assertTrue("Для полностью неизвестного receiver пользовательские шаблоны должны оставаться доступными: " + unresolvedNames,
				unresolvedNames.contains("foreach[]"));
	}

	public void testCaretMethodCompletion_errors7NestedMethodResultShowsBuiltinMethods() {
		String content = "@main[]\n" +
						"$album[^hash::create[]]\n" +
						"$album.photos[^get_items[\n" +
						"\t$.album_id($album.id)\n" +
						"]]\n" +
						"^album.photos.<caret>\n" +
						"\n" +
						"@get_items[setting]\n" +
						"$list[^array::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, uid, file_name, is_cover, file_size AS size\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\talbum_id = '$album.id'\n" +
						"}]\n" +
						"^list.foreach[;v]{\n" +
						"\t$srcs[^get_file_src[$v.uid;$v.file_name]]\n" +
						"\t$v.preview[$srcs.preview]\n" +
						"\t$v.big[$srcs.big]\n" +
						"\t$v.size($v.size)\n" +
						"\t^if($v.is_cover > 0){\n" +
						"\t\t$v.cover(true)\n" +
						"\t}\n" +
						"\t^v.delete[is_cover]\n" +
						"\t^v.delete[file_name]\n" +
						"}\n" +
						"$result[$list]\n";
		VirtualFile vf = createParser3FileInDir("www/errors7_nested_method_result_builtin_methods.p", content);
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть элементы completion", elements);
		assertTrue("Completion должен содержать хотя бы один элемент", elements.length > 0);
		List<String> completions = elements == null ? List.of() : Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		Lookup lookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("Lookup должен быть открыт", lookup);
		assertNotNull("Первый элемент completion должен быть выбран автоматически", lookup.getCurrentItem());
		assertEquals("Выбранный элемент должен быть первым в списке",
				elements[0].getLookupString(), lookup.getCurrentItem().getLookupString());
		ru.artlebedev.parser3.index.P3ResolvedMethodResult methodResolve =
				ru.artlebedev.parser3.index.P3MethodDocTypeResolver.getInstance(getProject()).getMethodResolveResult(
						"get_items",
						null,
						java.util.List.of(myFixture.getFile().getVirtualFile())
				);
		ru.artlebedev.parser3.index.P3ResolveResult photosResolve =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject()).resolveChainResult(
						"album.photos",
						new ru.artlebedev.parser3.index.P3ResolverContext(
								getProject(),
								myFixture.getFile().getVirtualFile(),
								myFixture.getCaretOffset(),
								java.util.List.of(myFixture.getFile().getVirtualFile()),
								ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
								ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.CALL
						).withCompletionItemsRequired(true)
				);

		assertNotNull("get_items должен резолвиться", methodResolve);
		assertEquals("$result[$list] внутри @get_items должен иметь array",
				"array", methodResolve.valueRef.shape.className);
		assertNotNull("album.photos должен резолвиться", photosResolve);
		ru.artlebedev.parser3.index.P3ResolvedSegment photosSegment =
				photosResolve.resolvedSegments.isEmpty() ? null : photosResolve.resolvedSegments.get(photosResolve.resolvedSegments.size() - 1);
		assertEquals("$result[$list] из @get_items должен отдавать наружу array"
						+ ", segmentClass=" + (photosSegment != null ? photosSegment.shape.className : "null")
						+ ", entryClass=" + (photosSegment != null && photosSegment.hashEntry != null ? photosSegment.hashEntry.className : "null")
						+ ", entryMethod=" + (photosSegment != null && photosSegment.hashEntry != null ? photosSegment.hashEntry.methodName : "null")
						+ ", entrySource=" + (photosSegment != null && photosSegment.hashEntry != null ? photosSegment.hashEntry.sourceVarKey : "null"),
				"array", photosResolve.currentShape.className);
		assertTrue("В ^album.photos. должны быть builtin object methods, есть: " + completions,
				completions.contains("foreach") && completions.contains("join") && completions.contains("select"));
		assertTrue("Пользовательский dot-шаблон foreach[] должен оставаться доступен: " + completions,
				completions.contains("foreach[]"));
	}

	public void testCaretMethodCompletion_stopCharDotDoesNotAutoPopup() {
		createParser3FileInDir("www/test_method_completion_stop_autopopup.p",
				"@main[]\n" +
						"# реальный минимальный кейс остановки auto-popup после &\n" +
						"^1&asdf<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_method_completion_stop_autopopup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.type(".");
		assertNull("После ввода точки в ^1&asdf. автопопап не должен открываться",
				myFixture.getLookupElements());
	}

	public void testCaretMethodPrefixAutoPopupHelperDetectsFastTypedPrefix() {
		assertTrue("Быстрый ввод буквы после уже набранного ^dst должен планировать method popup",
				P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert("^dst", "^dst".length(), 'o'));
		assertTrue("Быстрый ввод первой буквы после ^ должен планировать method popup",
				P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert("^", "^".length(), 'd'));
		assertFalse("Escaped ^^ не должен открывать method popup",
				P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert("^^dst", "^^dst".length(), 'o'));
		assertFalse("Внутри ^use[...] method popup не нужен",
				P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert("^use[dst", "^use[dst".length(), 'o'));
		assertFalse("Внутри аргументов метода method-name popup не нужен",
				P3CompletionUtils.shouldScheduleCaretMethodPrefixAutoPopupBeforeInsert("^method[dst", "^method[dst".length(), 'o'));
	}

	public void testCaretMethodPrefixAutoPopupAfterFastTyping() throws Throwable {
		configureParser3TextFile("caret_method_prefix_autopopup.p",
				"@main[]\n" +
						"<caret>\n" +
						"\n" +
						"@dstop[work]\n" +
						"$result[$work]\n");

		typeWithAutoPopup("^dsto", "Не дождались popup методов после быстрого ввода ^dsto");

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После быстрого ввода ^dsto должен открыться popup методов", activeLookup);
		assertTrue("Popup после ^dsto должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после ^dsto должен содержать dstop, есть: " + names,
				names.contains("dstop"));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	/**
	 * ^admin.<caret> — показывает методы Admin + наследованные из User.
	 */
	public void testCaretVarDot_inheritedMethods() {
		createParser3FileInDir("www/test_compl_inherit.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$admin[^Admin::create[a;b;c]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"^admin.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_inherit.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть методы Admin + User", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть ban (Admin), есть: " + names,
				names.stream().anyMatch(n -> n.contains("ban")));
		assertTrue("Должен быть validate (User), есть: " + names,
				names.stream().anyMatch(n -> n.contains("validate")));
	}

	/**
	 * ^alsSite.<caret> — показывает методы класса, даже если имя метода начинается с цифры.
	 */
	public void testCaretVarDot_numericMethod() {
		createParser3FileInDir("numeric/auto.p",
				"@auto[]\n" +
						"$alsSite[^AlsSite::create[]]\n"
		);
		createParser3FileInDir("numeric/site.p",
				"@main[]\n" +
						"# на основе parser3/tests/257.html\n" +
						"$alsSite.notShow(true)\n" +
						"^alsSite.<caret>\n"
		);
		createParser3FileInDir("numeric/AlsSite.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"AlsSite\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@notShow[value]\n" +
						"\n" +
						"@404[]\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("numeric/site.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть методы AlsSite", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть 404, есть: " + names, names.contains("404"));
		assertTrue("Должен быть notShow, есть: " + names, names.contains("notShow"));
	}

	// =============================================================================
	// РАЗДЕЛ 5: $var. автокомплит свойств (переменные + @GET_)
	// =============================================================================

	/**
	 * $user.<caret> — показывает свойства: $self.name, $self.email, @GET_displayName.
	 */
	public void testDollarVarDot_properties() {
		createParser3FileInDir("www/test_compl_props.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_props.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть свойства User", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть name (переменная), есть: " + names, names.contains("name"));
		assertTrue("Должен быть email (переменная), есть: " + names, names.contains("email"));
		assertTrue("Должен быть displayName (@GET_), есть: " + names, names.contains("displayName"));
	}

	/**
	 * $admin.<caret> — показывает свойства Admin + наследованные из User.
	 */
	public void testDollarVarDot_inheritedProperties() {
		createParser3FileInDir("www/test_compl_iprops.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$admin[^Admin::create[a;b;c]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$admin.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_iprops.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть свойства Admin + User", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть role (Admin), есть: " + names, names.contains("role"));
		assertTrue("Должен быть name (User), есть: " + names, names.contains("name"));
		assertTrue("Должен быть displayName (@GET_ User), есть: " + names, names.contains("displayName"));
		assertTrue("Должен быть fullTitle (@GET_ Admin), есть: " + names, names.contains("fullTitle"));
	}

	public void testDollarVarDot_parser302RealObjectShowsAutoAndCreateFields() {
		createParser3FileInDir("www/parser302_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/302.html\n" +
						"$d_object[^d::create[]]\n" +
						"$d_object.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"c\n" +
						"\n" +
						"@auto[]\n" +
						"$self.class_c[class_c_value]\n" +
						"\n" +
						"@create[]\n" +
						"$self.object_c[object_c_value]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"d\n" +
						"\n" +
						"@BASE\n" +
						"c\n" +
						"\n" +
						"@auto[]\n" +
						"$self.class_d[class_d_value]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser302_real.p");
		assertTrue("Реальный Parser3 302: объект d должен видеть поле class_c базового класса, есть: " + names,
				names.contains("class_c"));
		assertTrue("Реальный Parser3 302: объект d должен видеть поле object_c из create базового класса, есть: " + names,
				names.contains("object_c"));
		assertTrue("Реальный Parser3 302: объект d должен видеть поле class_d дочернего класса, есть: " + names,
				names.contains("class_d"));
	}

	public void testDollarVarDot_parser288RealGetterPropertiesVisible() {
		createParser3FileInDir("www/parser288_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/288.html\n" +
						"$o[^O::create[]]\n" +
						"$o.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"O\n" +
						"\n" +
						"@create[]\n" +
						"$prop2[set_prop2]\n" +
						"\n" +
						"@GET_prop1[]\n" +
						"prop1\n" +
						"\n" +
						"@GET_prop2[]\n" +
						"prop2\n" +
						"\n" +
						"@SET_DEFAULT[name;value]\n" +
						"$$name[$value - via SET_DEFAULT]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser288_real.p");
		assertTrue("Реальный Parser3 288: getter-свойство prop1 должно быть видно, есть: " + names,
				names.contains("prop1"));
		assertTrue("Реальный Parser3 288: getter-свойство prop2 должно быть видно, есть: " + names,
				names.contains("prop2"));
	}

	public void testDollarVarDot_parser227RealChildGetterPropertyVisible() {
		createParser3FileInDir("www/parser227_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/227.html\n" +
						"$a[^child::create[]]\n" +
						"$a.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"parent\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@test[]\n" +
						"$no_such_field\n" +
						"\n" +
						"@test2[]\n" +
						"$a\n" +
						"\n" +
						"@GET_a[]\n" +
						"parent_a\n" +
						"\n" +
						"@GET_DEFAULT[]\n" +
						"403\n" +
						"\n" +
						"@auto[]\n" +
						"$cnt[$cnt call]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"child\n" +
						"\n" +
						"@BASE\n" +
						"parent\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n" +
						"\n" +
						"@GET_a[]\n" +
						"child_a\n" +
						"\n" +
						"@GET_DEFAULT[]\n" +
						"404\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser227_real.p");
		assertTrue("Реальный Parser3 227: объект child должен видеть GET-свойство a, есть: " + names,
				names.contains("a"));
		assertFalse("Реальный Parser3 227: обычный метод test не должен быть свойством объекта, есть: " + names,
				names.contains("test"));
		assertFalse("Реальный Parser3 227: обычный метод test2 не должен быть свойством объекта, есть: " + names,
				names.contains("test2"));
	}

	public void testDollarVarDot_parser225RealGeneratedSetDoesNotDuplicateGetterProperty() {
		createParser3FileInDir("www/parser225_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/225.html\n" +
						"$o1[^child1::create[]]\n" +
						"$o2[^child2::create[]]\n" +
						"\n" +
						"$o1.a\n" +
						"$o2.a\n" +
						"\n" +
						"$o1.a[1]\n" +
						"$o2.a[2]\n" +
						"\n" +
						"$o1._a\n" +
						"$o2._a\n" +
						"\n" +
						"$parent:_a[]\n" +
						"\n" +
						"^process[$parent:CLASS]{@SET_a[v]\n" +
						"\t^$_a[p0=^$v]\n" +
						"}\n" +
						"\n" +
						"$o1[^child1::create[]]\n" +
						"$o2[^child2::create[]]\n" +
						"$o1.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"parent\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@GET_a[]\n" +
						"parent\n" +
						"\n" +
						"@SET_a[v]\n" +
						"$_a[0=$v]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"child1\n" +
						"\n" +
						"@BASE\n" +
						"parent\n" +
						"\n" +
						"@GET_a[]\n" +
						"child1\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"child2\n" +
						"\n" +
						"@BASE\n" +
						"parent\n" +
						"\n" +
						"@GET_a[]\n" +
						"child2\n" +
						"\n" +
						"@SET_a[v]\n" +
						"$_a[2=$v]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser225_real.p");
		assertSinglePropertyCompletion("Реальный Parser3 225: generated SET не должен давать дубль свойства a",
				names, "a");
	}

	public void testDollarVarDot_parser351RealProcessedBaseGetterVisibleInChild() {
		createParser3FileInDir("www/parser351_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/351.html\n" +
						"$o[^c2::create[]]\n" +
						"$o.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"base\n" +
						"\n" +
						"^process[$self.CLASS]{@GET_property1[]\n" +
						"	included base property1\n" +
						"}\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"c1\n" +
						"\n" +
						"@BASE\n" +
						"base\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"c2\n" +
						"\n" +
						"@BASE\n" +
						"c1\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser351_real.p");
		assertTrue("Реальный Parser3 351: getter из process-блока базового класса должен быть виден в наследнике, есть: " + names,
				names.contains("property1"));
	}

	public void testDollarVarDot_parser393RealProcessedGetterWithoutParamsVisibleOnce() {
		createParser3FileInDir("www/parser393_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/393.html\n" +
						"\n" +
						"$o[^test::create[]]\n" +
						"$o.<caret>\n" +
						"\n" +
						"base field replaced with property: $o.field\n" +
						"self field replaced with property: $o.child_field\n" +
						"\n" +
						"base untached: $base:field\n" +
						"just in case: $child:child_field\n" +
						"\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"base\n" +
						"\n" +
						"@auto[]\n" +
						"$field[base field]\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"child\n" +
						"\n" +
						"@BASE\n" +
						"base\n" +
						"\n" +
						"@auto[]\n" +
						"\n" +
						"$child_field[child field]\n" +
						"\n" +
						"^process{@GET_field[]\n" +
						"property}\n" +
						"\n" +
						"^process{@GET_child_field[]\n" +
						"child property\n" +
						"}\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"test\n" +
						"\n" +
						"@BASE\n" +
						"child\n" +
						"\n" +
						"@auto[]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser393_real.p");
		assertSinglePropertyCompletion("Реальный Parser3 393: field из process-блока должен быть виден один раз",
				names, "field");
		assertSinglePropertyCompletion("Реальный Parser3 393: child_field из process-блока должен быть виден один раз",
				names, "child_field");
	}

	public void testDollarVarDot_parser383RealGetterSetterAndClassValueVisibleOnce() {
		createParser3FileInDir("www/parser383_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/383.html\n" +
						"^m1[p1]\n" +
						"$set_prop\n" +
						"$constructor\n" +
						"\n" +
						"@m1[p1][local1]\n" +
						"$local1[value1]\n" +
						"$global[global value]\n" +
						"\n" +
						"^if(1){\n" +
						"\t^m2{ code }\n" +
						"}\n" +
						"\n" +
						"@m2[p2][i;o]\n" +
						"\n" +
						"$o[^O::create[]]\n" +
						"$o.<caret>\n" +
						"^for[i](0;0){\n" +
						"\t^o.m-o[p-m-o]\n" +
						"}\n" +
						"$o.prop\n" +
						"$o.prop[value]\n" +
						"\n" +
						"@m3[p3]\n" +
						"1: ^json[^reflection:stack[ $.args(true) $.locals(true) ]]\n" +
						"2: ^json[^reflection:stack[ $.args(true) $.limit(2) $.offset(2) ]]\n" +
						"\n" +
						"@json[stack][v]\n" +
						"^stack.foreach[;v]{\n" +
						"\t$v.file[^v.file.match[^^.+/][]{/-real-path-was-here-/}]\n" +
						"}\n" +
						"^json:string[$stack; $.indent(true) ]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"O\n" +
						"\n" +
						"@create[]\n" +
						"$value[self value]\n" +
						"\n" +
						"@m-o[p]\n" +
						"^m3[p3]\n" +
						"\n" +
						"@GET_prop[]\n" +
						"3: ^json[^reflection:stack[ $.args(true) ]]\n" +
						"\n" +
						"@SET_prop[value][temp]\n" +
						"$MAIN:set_prop[4: ^json[^reflection:stack[ $.args(true) ]]]\n" +
						"$temp[^O::constructor[]]\n" +
						"\n" +
						"@constructor[]\n" +
						"$MAIN:constructor[5: ^json[^reflection:stack[ $.args(true) $.limit(2) ]]]\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser383_real.p");
		assertSinglePropertyCompletion("Реальный Parser3 383: getter/setter prop должен быть виден один раз",
				names, "prop");
		assertTrue("Реальный Parser3 383: class value из create должен быть виден как property, есть: " + names,
				names.contains("value"));
	}

	public void testDollarVarDot_parser410RealGetterCachedFieldsVisible() {
		createParser3FileInDir("www/parser410_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/410.html\n" +
						"\n" +
						"$object[^object::create[]]\n" +
						"\n" +
						"# getter will be called and the result will be cached\n" +
						"o1: $object.field\n" +
						"# without getter call, cached result will be returned\n" +
						"o2: $object.field\n" +
						"o3: $object.field\n" +
						"$object.<caret>\n" +
						"\n" +
						"calls count: $object.cnt\n" +
						"\n" +
						"@GET_field[]\n" +
						"$result[some code result]\n" +
						"$self.field[$result]\n" +
						"$self.cnt($self.cnt+1)\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"object\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@GET_field[]\n" +
						"$result[some code result]\n" +
						"$self.field[$result]\n" +
						"$self.cnt($self.cnt+1)\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser410_real.p");
		assertSinglePropertyCompletion("Реальный Parser3 410: getter field должен быть виден один раз",
				names, "field");
		assertTrue("Реальный Parser3 410: счетчик cnt из getter должен быть виден как property, есть: " + names,
				names.contains("cnt"));
	}

	/**
	 * $user.<caret> — НЕ показывает обычные методы (validate, save).
	 */
	public void testDollarVarDot_noMethods() {
		createParser3FileInDir("www/test_compl_nometh.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_nometh.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		if (elements != null) {
			List<String> names = Arrays.stream(elements)
					.map(LookupElement::getLookupString)
					.collect(Collectors.toList());

			assertFalse("$var. НЕ должен содержать validate, есть: " + names,
					names.stream().anyMatch(n -> n.contains("validate")));
			assertFalse("$var. НЕ должен содержать save, есть: " + names,
					names.stream().anyMatch(n -> n.contains("save")));
		}
	}

	// =============================================================================
	// РАЗДЕЛ 6: ^self.var. и ^MAIN:var. — эквивалентность
	// =============================================================================

	/**
	 * ^self.user.<caret> в MAIN — те же методы что и ^user.
	 */
	public void testCaretSelfVarDot_main() {
		createParser3FileInDir("www/test_compl_selfvar.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"^self.user.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_selfvar.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("^self.user. должен показать методы", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть validate, есть: " + names,
				names.stream().anyMatch(n -> n.contains("validate")));
	}

	/**
	 * ^MAIN:user.<caret> в MAIN — те же методы что и ^user.
	 */
	public void testCaretMainVarDot_main() {
		createParser3FileInDir("www/test_compl_mainvar.p",
				"@auto[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"$user[^User::create[a;b]]\n" +
						"\n" +
						"@main[]\n" +
						"# на основе parser3/tests/191.html\n" +
						"^MAIN:user.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_mainvar.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("^MAIN:user. должен показать методы", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть validate, есть: " + names,
				names.stream().anyMatch(n -> n.contains("validate")));
	}

	// =============================================================================
	// РАЗДЕЛ 7: Переменная из другого файла (подключён через use)
	// =============================================================================

	/**
	 * Переменная $libVar определена в lib.p (подключён через auto.p).
	 * ^libVar.<caret> должен показать методы User.
	 */
	public void testCaretVarDot_crossFile() {
		createParser3FileInDir("www/test_compl_crossfile.p",
				"@main[]\n" +
						"# на основе parser3/tests/182.html\n" +
						"^libVar.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_crossfile.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("^libVar. должен показать методы (переменная из lib.p)", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть validate (User), есть: " + names,
				names.stream().anyMatch(n -> n.contains("validate")));
	}

	// =============================================================================
	// РАЗДЕЛ 8: $BASE:var автокомплит
	// =============================================================================

	/**
	 * $BASE:<caret> в классе с @BASE — показывает переменные базового класса.
	 */
	public void testDollarBaseVar() {
		createParser3FileInDir("www/test_compl_base.p",
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"UserBC\n" +
						"\n" +
						"@create[]\n" +
						"$self.baseVar[bv]\n" +
						"\n" +
						"@GET_baseProp[]\n" +
						"$result[bp]\n" +
						"\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"AdminBC\n" +
						"\n" +
						"@BASE\n" +
						"UserBC\n" +
						"\n" +
						"@method[]\n" +
						"$BASE:<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_compl_base.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$BASE: должен показать свойства базового класса", elements);

		List<String> names = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());

		assertTrue("Должен быть baseVar, есть: " + names, names.contains("baseVar"));
		assertTrue("Должен быть baseProp (@GET_), есть: " + names, names.contains("baseProp"));
	}

	// =============================================================================
	// РАЗДЕЛ: foreach по хешу — ключи элементов видны через $v.
	// =============================================================================

	/**
	 * ^self.config.foreach[k;v]{$v.<caret>} — $v должна видеть ключи элементов $self.config
	 * (т.е. ключи вложенного хеша: "name").
	 */
	public void testForeachSelfHashKeys_selfConfig() {
		createParser3FileInDir("www/test_foreach_self.p",
				"@main[]\n" +
						"# реальный минимальный кейс foreach по $self.config\n" +
						"$self.config[\n" +
						"    $.130[\n" +
						"       $.name[xxx]\n" +
						"    ]\n" +
						"]\n" +
						"^self.config.foreach[k;v]{\n" +
						"    $v.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_self.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v. после ^self.config.foreach должен показать ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'name', есть: " + names, names.contains("name"));
	}

	/**
	 * ^config.foreach[k;v]{$v.<caret>} — без префикса, config = $self.config
	 */
	public void testForeachSelfHashKeys_plainConfig() {
		createParser3FileInDir("www/test_foreach_plain.p",
				"@main[]\n" +
						"# реальный минимальный кейс foreach по config без префикса\n" +
						"$self.config[\n" +
						"    $.130[\n" +
						"       $.name[xxx]\n" +
						"    ]\n" +
						"]\n" +
						"^config.foreach[k;v]{\n" +
						"    $v.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_plain.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v. после ^config.foreach (self) должен показать ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'name', есть: " + names, names.contains("name"));
	}

	/**
	 * ^MAIN:config.foreach[k;v]{$v.<caret>} — MAIN: префикс, config = $self.config
	 */
	public void testForeachSelfHashKeys_mainConfig() {
		createParser3FileInDir("www/test_foreach_main.p",
				"@main[]\n" +
						"# реальный минимальный кейс foreach по $MAIN:config\n" +
						"$self.config[\n" +
						"    $.130[\n" +
						"       $.name[xxx]\n" +
						"    ]\n" +
						"]\n" +
						"^MAIN:config.foreach[k;v]{\n" +
						"    $v.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_main.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v. после ^MAIN:config.foreach (self) должен показать ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'name', есть: " + names, names.contains("name"));
	}

	/**
	 * ^config2.foreach[;v]{$v.<caret>} — простая локальная переменная (без $self.)
	 */
	public void testForeachHashKeys_localVar() {
		createParser3FileInDir("www/test_foreach_local.p",
				"@main[]\n" +
						"# реальный минимальный кейс foreach по локальному хешу\n" +
						"$config2[\n" +
						"    $.130[\n" +
						"       $.name[yyy]\n" +
						"    ]\n" +
						"]\n" +
						"^config2.foreach[;v]{\n" +
						"    $v.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_local.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v. после ^config2.foreach должен показать ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'name', есть: " + names, names.contains("name"));
	}

	public void testForeachValueParam_parser342RealTableFields() {
		createParser3FileInDir("www/parser342_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/342.html\n" +
						"$t[^table::create{c1\tc2\tc3}]\n" +
						"^for[i](1;4){\n" +
						"\t^t.insert{a$i\tb\tc\td\te}\n" +
						"}\n" +
						"\n" +
						"^t.foreach[n;v]{\n" +
						"\t$n : $v.<caret>\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser342_real.p");
		assertTrue("Реальный Parser3 342: foreach value по table должен видеть колонку c1, есть: " + names,
				names.contains("c1"));
		assertTrue("Реальный Parser3 342: foreach value по table должен видеть колонку c2, есть: " + names,
				names.contains("c2"));
		assertTrue("Реальный Parser3 342: foreach value по table должен видеть колонку c3, есть: " + names,
				names.contains("c3"));
	}

	/**
	 * ^MAIN:config3.foreach[;v]{$v.<caret>} — $MAIN:config3 с MAIN: префиксом
	 */
	public void testForeachHashKeys_mainPrefixVar() {
		createParser3FileInDir("www/test_foreach_mainprefix.p",
				"@main[]\n" +
						"# реальный минимальный кейс foreach по $MAIN:config3\n" +
						"$MAIN:config3[\n" +
						"    $.130[\n" +
						"       $.name[zzz]\n" +
						"    ]\n" +
						"]\n" +
						"^MAIN:config3.foreach[;v]{\n" +
						"    $v.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_mainprefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v. после ^MAIN:config3.foreach должен показать ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'name', есть: " + names, names.contains("name"));
	}

	/**
	 * ^v.items.foreach[;v2]{$v2.<caret>} — элемент вложенного foreach по полю должен
	 * видеть структуру значений, добавленных в hash через динамический индекс.
	 */
	public void testForeachFieldHashKeys_dynamicIndexInsideOuterForeach() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс вложенного foreach по динамическому индексу\n" +
						"$companies[\n" +
						"    $.1[\n" +
						"        $.items[^hash::create[]]\n" +
						"    ]\n" +
						"]\n" +
						"^companies.foreach[company_id;v]{\n" +
						"    $v.items.[^v.items._count[]][\n" +
						"        $.title[Hello]\n" +
						"        $.url[/hello]\n" +
						"    ]\n" +
						"    ^v.items.foreach[;v2]{\n" +
						"        $v2.<caret>\n" +
						"    }\n" +
						"}\n";
		createParser3FileInDir("www/test_foreach_field_nested_dynamic_index.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_field_nested_dynamic_index.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v2. после ^v.items.foreach должен показать ключи элемента", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'title', есть: " + names, names.contains("title"));
		assertTrue("Должен быть 'url', есть: " + names, names.contains("url"));
	}

	/**
	 * Одинаковое имя value-переменной в двух foreach не должно смешивать ключи между циклами.
	 */
	public void testForeachFieldHashKeys_sameValueNameInDifferentForeachDoesNotLeak() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс одинакового имени value в разных foreach\n" +
						"$companies[\n" +
						"    $.1[\n" +
						"        $.items[^hash::create[]]\n" +
						"    ]\n" +
						"]\n" +
						"^companies.foreach[company_id;v]{\n" +
						"    $itemData[\n" +
						"        $.selected_for_company[\n" +
						"            $.1[\n" +
						"                $.to[10]\n" +
						"            ]\n" +
						"        ]\n" +
						"    ]\n" +
						"    $v.items[^hash::create[]]\n" +
						"    ^itemData.selected_for_company.foreach[;v2]{\n" +
						"        ^if($v2.to){\n" +
						"            $tmp[$v2.to]\n" +
						"        }\n" +
						"        $v.items.[^v.items._count[]][\n" +
						"            $.title[Hello]\n" +
						"            $.url[/company/$company_id]\n" +
						"        ]\n" +
						"    }\n" +
						"}\n" +
						"^companies.foreach[company_id;v]{\n" +
						"    ^v.items.foreach[;v2]{\n" +
						"        $v2.<caret>\n" +
						"    }\n" +
						"}\n";
		createParser3FileInDir("www/test_foreach_field_same_value_name_does_not_leak.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_field_same_value_name_does_not_leak.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v2. во втором foreach должен показывать ключи из v.items", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'title', есть: " + names, names.contains("title"));
		assertTrue("Должен быть 'url', есть: " + names, names.contains("url"));
		assertFalse("'to' не должен подтекать из другого foreach: " + names, names.contains("to"));
	}

	public void testForeachFieldHashKeys_realItemsApiCaseDoesNotLeakForeignKeys() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс test api без протекания чужих ключей foreach\n" +
						"$accounts[\n" +
						"    $.1[\n" +
						"        $.name[test_account]\n" +
						"        $.user[\n" +
						"            $.id[7]\n" +
						"            $.name[test_user]\n" +
						"        ]\n" +
						"        $.items[^hash::create[]]\n" +
						"    ]\n" +
						"]\n" +
						"^accounts.foreach[account_id;v]{\n" +
						"    $itemData[^test_api[https://test.com/api/items/$account_id;;1]]\n" +
						"    $v.items[^hash::create[]]\n" +
						"    ^itemData.selected_for_company.foreach[;v2]{\n" +
						"        $v.items.[^v.items._count[]][\n" +
						"            $.title[$v2.title]\n" +
						"            $.url[$v2.url]\n" +
						"        ]\n" +
						"    }\n" +
						"}\n" +
						"^accounts.foreach[account_id;v]{\n" +
						"    <strong><a href=\"$url\">$v.name</a></strong>, <a href=\"https://test.com/users/$v.user.id/\">$v.user.name</a><br />\n" +
						"    ^v.items.foreach[;v2]{\n" +
						"        — <a href=\"$v2.url\">$v2.</a>\n" +
						"        $v2.<caret>\n" +
						"    }\n" +
						"}\n";
		createParser3FileInDir("www/test_foreach_field_real_test_api_case.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_field_real_test_api_case.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v2. в реальном кейсе должен показывать ключи из v.items", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'title', есть: " + names, names.contains("title"));
		assertTrue("Должен быть 'url', есть: " + names, names.contains("url"));
		assertFalse("'to' не должен появляться в этом кейсе: " + names, names.contains("to"));
	}

	/**
	 * @main[][locals] $var[x] — $MAIN:<caret> НЕ должен показывать $var (он локальный)
	 */
	public void testTableMenu_tableFieldsRemainAfterFieldMethodCall() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс сохранения table-полей после вызова метода поля\n" +
						"$users[^table::sql{\n" +
						"    SELECT\n" +
						"      id, company_id, CONCAT(first_name, ' ', last_name) AS name, email\n" +
						"    FROM\n" +
						"      users\n" +
						"}]\n" +
						"^users.menu{\n" +
						"    $name[^users.name.lower[]]\n" +
						"    $users.<caret>\n" +
						"}\n";
		createParser3FileInDir("www/test_table_menu_field_method_keeps_columns.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_table_menu_field_method_keeps_columns.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$users. после ^users.name.lower[] должен сохранить table fields", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен содержать 'id', есть: " + names, names.contains("id"));
		assertTrue("Должен содержать 'company_id', есть: " + names, names.contains("company_id"));
		assertTrue("Должен содержать 'name', есть: " + names, names.contains("name"));
		assertTrue("Должен содержать 'email', есть: " + names, names.contains("email"));
	}

	public void testTableSqlColumns_stripHashAndRemComments() {
		createParser3FileInDir("www/test_table_sql_columns_strip_comments.p",
				"@main[]\n" +
						"# реальный минимальный кейс: комментарии внутри SQL не должны становиться колонками\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name # comment_field\n" +
						"\t\t, '#not_comment' AS literal_tag\n" +
						"#\t\tcomment_field,\n" +
						"\t\t^rem{comment_field2}\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"}]\n" +
						"$list.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/test_table_sql_columns_strip_comments.p");
		assertTrue("SQL table completion должен показать колонку id, есть: " + names,
				names.contains("id"));
		assertTrue("SQL table completion должен показать колонку name без хвоста комментария, есть: " + names,
				names.contains("name"));
		assertTrue("SQL # внутри строки с AS должен сохранить alias, есть: " + names,
				names.contains("literal_tag"));
		assertFalse("Hash-комментарий не должен становиться колонкой, есть: " + names,
				names.contains("comment_field"));
		assertFalse("^rem{} не должен становиться колонкой, есть: " + names,
				names.contains("comment_field2"));
		assertFalse("Комментарий после name не должен приклеиваться к имени колонки, есть: " + names,
				names.contains("name # comment_field"));
	}

	public void testTableMenu_parser064RealTableColumnsVisible() {
		createParser3FileInDir("www/parser064_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/064.html\n" +
						"$new_after[^date::create[2002-07-01]]\n" +
						"$articles[^table::create{id\ttitle\tlast_update\n" +
						"1\tfirst\t2002-06-30\n" +
						"2\tsecond\t2002-07-03\n" +
						"}]\n" +
						"^articles.menu{\n" +
						"\t$last_update[^date::create[$articles.last_update]]\n" +
						"\t$articles.<caret>\n" +
						"\t^if($last_update > $new_after){new;old}\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser064_real.p");
		assertTrue("Реальный Parser3 064: table.menu должен видеть колонку id, есть: " + names,
				names.contains("id"));
		assertTrue("Реальный Parser3 064: table.menu должен видеть колонку title, есть: " + names,
				names.contains("title"));
		assertTrue("Реальный Parser3 064: table.menu должен видеть колонку last_update, есть: " + names,
				names.contains("last_update"));
	}

	public void testForeachKeyParam_noDotInDollarCompletion() {
		createParser3FileInDir("www/test_foreach_key_no_dot.p",
				"@main[]\n" +
						"# реальный минимальный кейс key-переменной foreach без точки\n" +
						"$users[^table::sql{SELECT id, target_user_id FROM users}]\n" +
						"^users.foreach[target_user_id;]{\n" +
						"    $.target_user_id[$<caret>]\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_key_no_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри foreach должен видеть key-переменную", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'target_user_id', есть: " + names, names.contains("target_user_id"));
		assertFalse("Не должно быть 'target_user_id.' с точкой, есть: " + names, names.contains("target_user_id."));
	}

	public void testForeachKeyParam_realCaseDoesNotInsertDotFromEarlierForeach() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс key-переменной foreach без точки после другого foreach\n" +
						"$users[^table::sql{SELECT id, account_id FROM users}]\n" +
						"^if($v2.to){\n" +
						"    ^v2.to.foreach[;target_user_id]{\n" +
						"        $p.[$target_user_id][]\n" +
						"    }\n" +
						"}\n" +
						"^users.foreach[target_user_id;]{\n" +
						"    ^contine($target_user_id eq $user_id)\n" +
						"    $item[\n" +
						"        $.source_user_id[$users.[$user_id].account_id]\n" +
						"        $.target_user_id[$target_us<caret>]\n" +
						"    ]\n" +
						"}\n";
		createParser3FileInDir("www/test_foreach_key_real_case_no_dot_insert.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_key_real_case_no_dot_insert.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В реальном кейсе должен быть completion для target_user_id", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'target_user_id', есть: " + names, names.contains("target_user_id"));
		assertFalse("Не должно быть 'target_user_id.' с точкой, есть: " + names, names.contains("target_user_id."));

		LookupElement target = Arrays.stream(elements)
				.filter(e -> "target_user_id".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен найти lookup element 'target_user_id'", target);

		myFixture.getLookup().setCurrentItem(target);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("После вставки должно быть без точки: " + text, text.contains("$.target_user_id[$target_user_id]"));
		assertFalse("После вставки не должно быть точки: " + text, text.contains("$.target_user_id[$target_user_id.]"));
	}

	public void testTableMenu_dynamicBracketExpr_keepsSqlAliasCompletion() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс SQL alias в dynamic bracket expr\n" +
						"$_items[^table::sql{\n" +
						"	SELECT\n" +
						"		COUNT(*) AS cnt, s.type, s.source_user_id AS `from`, s.target_user_id AS `to`,\n" +
						"		u.user_id,\n" +
						"		u2.user_id AS target_user_id\n" +
						"	FROM\n" +
						"		tasks AS s,\n" +
						"		users AS u,\n" +
						"		users AS u2\n" +
						"	WHERE\n" +
						"		u.id = s.source_user_id\n" +
						"		AND u2.id = s.target_user_id\n" +
						"	GROUP BY s.type, s.source_user_id, s.target_user_id\n" +
						"}]\n" +
						"$items[^hash::create[]]\n" +
						"^_items.menu{\n" +
						"	$items.[$_items.target_user_<caret>][]\n" +
						"}\n";
		createParser3FileInDir("www/test_table_menu_dynamic_bracket_expr_completion.p", content);
		List<String> completions = getCompletionsFromExistingFile("www/test_table_menu_dynamic_bracket_expr_completion.p");

		assertTrue("Должен быть completion 'target_user_id', есть: " + completions,
				completions.contains("target_user_id"));
		assertFalse("Не должно быть 'target_user_id.' с точкой, есть: " + completions,
				completions.contains("target_user_id."));
	}

	public void testDollarCompletion_keepsSimpleHashVarAfterObjectMethodVars() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"TestApi\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@getItem[]\n" +
						"# тип намеренно не указан\n" +
						"\n" +
						"@call[params]\n" +
						"# тип намеренно не указан\n" +
						"\n" +
						"@main[]\n" +
						"# реальный минимальный кейс $completion после object method vars\n" +
						"$TestApi[^TestApi::create[]]\n" +
						"$item[^TestApi.getItem[]]\n" +
						"$activities[^TestApi.call[action=get_activity]]\n" +
						"$meeting[^hash::create[]]\n" +
						"$email[^hash::create[]]\n" +
						"$emai<caret>\n";
		createParser3FileInDir("www/test_dollar_completion_after_object_method_vars.p", content);
		List<String> completions = getCompletionsFromExistingFile("www/test_dollar_completion_after_object_method_vars.p");

		assertTrue("После object method vars должен остаться completion 'email', есть: " + completions,
				completions.contains("email"));
	}

	public void testDollarCompletion_infersHashKeysFromReadChainUsage() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс read-chain из json/curl\n" +
						"$f[^curl:load[\n" +
						"	$.url[https://test.com]\n" +
						"	$.mode[text]\n" +
						"]]\n" +
						"$item[^json:parse[^taint[as-is][$f.text]]]\n" +
						"$person_email[$item.person.email]\n" +
						"$it<caret>\n";
		List<String> completions = getCompletions("read_chain_hash_keys.p", content);

		assertTrue("После чтения $item.person.email должен появиться completion 'item.', есть: " + completions,
				completions.contains("item."));
	}

	public void testFullParameterShapeMergesEachCallSourceAfterLazyLookup() {
		configureParser3TextFile("method_arg_merged_sources.p", """
				@main[]
				$first[$.name[test]]
				$second[$.item_id[1]]
				^method[$.client[$first]]
				^method[$.client[$second]]
				@method[data]
				$data.client.<caret>
				""");
		VirtualFile file = myFixture.getFile().getVirtualFile();
		int offset = myFixture.getCaretOffset();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		ru.artlebedev.parser3.index.P3VariableIndex index =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		ru.artlebedev.parser3.index.P3ResolverContext context = new ru.artlebedev.parser3.index.P3ResolverContext(
				getProject(), file, offset, scope.getVariableSearchFiles(),
				ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
				ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.READ);
		assertNotNull("Сначала заполняем ленивый кеш общего resolver-а", index.resolveChainResult("data", context));
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable data = index.getVisibleVariables(
				scope.getVariableSearchFiles(), file, offset).stream()
				.filter(variable -> "data".equals(variable.cleanName)).findFirst().orElse(null);
		assertNotNull(data);
		assertNotNull(data.hashKeys);
		ru.artlebedev.parser3.index.P3HashEntry client = data.hashKeys.get("client");
		assertNotNull(client);
		assertNotNull("Полный API должен раскрывать источники до объединения вызовов", client.nestedKeys);
		assertTrue("Нельзя терять поля первого источника: " + client.nestedKeys, client.nestedKeys.containsKey("name"));
		assertTrue("Нельзя терять поля второго источника: " + client.nestedKeys, client.nestedKeys.containsKey("item_id"));
	}

	public void testFullParameterHashSourceKeepsBuiltinColumnMetadata() {
		configureParser3TextFile("method_arg_table_source.p", """
				@main[]
				$listing[^file:list[/]]
				^method[$.items[$listing]]
				@method[data]
				$data.items.<caret>
				""");
		VirtualFile file = myFixture.getFile().getVirtualFile();
		int offset = myFixture.getCaretOffset();
		P3ScopeContext scope = new P3ScopeContext(getProject(), file, offset);
		var data = ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject()).getVisibleVariables(
				scope.getVariableSearchFiles(), file, offset).stream()
				.filter(variable -> "data".equals(variable.cleanName)).findFirst().orElseThrow();
		assertNotNull(data.hashKeys);
		var items = data.hashKeys.get("items");
		assertNotNull(items);
		assertEquals("table", items.className);
		assertEquals("Источник фиксированных колонок должен сохраняться через аргумент хеша", "file:list", items.columnShape);
		assertNotNull(items.columns);
		assertTrue(items.columns.containsAll(List.of("name", "size", "dir")));
	}

	public void testDollarCompletion_methodPseudoHashKeyKeepsSourceHashShape() {
		String content =
				"@main[]\n" +
						"$client[\n" +
						"\t$.name[test]\n" +
						"]\n" +
						"^method[\n" +
						"\t$.title[]\n" +
						"\t$.client[$client]\n" +
						"]\n" +
						"\n" +
						"@method[data]\n" +
						"$data.client.<caret>\n";
		configureParser3TextFile("method_arg_hash_source_shape.p", content);

		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		P3ScopeContext scopeContext = new P3ScopeContext(
				getProject(),
				myFixture.getFile().getVirtualFile(),
				myFixture.getCaretOffset());
		List<ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable> visibleVariables =
				variableIndex.getVisibleVariables(
						scopeContext.getVariableSearchFiles(),
						myFixture.getFile().getVirtualFile(),
						myFixture.getCaretOffset());
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable dataVariable =
				visibleVariables.stream()
						.filter(v -> "data".equals(v.cleanName))
						.findFirst()
						.orElse(null);
		assertNotNull("Параметр data должен быть видимой переменной; visible=" + visibleVariables.stream()
				.map(v -> v.varKey + ":" + v.className + ":" + (v.hashKeys != null ? v.hashKeys.keySet() : null))
				.collect(Collectors.toList()), dataVariable);
		assertNotNull("Параметр data должен получить hashKeys из вызова метода", dataVariable.hashKeys);
		assertTrue("Параметр data должен иметь ключ client, есть: " + dataVariable.hashKeys.keySet(),
				dataVariable.hashKeys.containsKey("client"));
		ru.artlebedev.parser3.index.P3HashEntry clientEntry = dataVariable.hashKeys.get("client");
		assertNotNull("Ключ client должен быть сохранён в форме параметра data", clientEntry);
		assertNotNull("Ключ client должен сохранить nested keys из исходного $client: " + clientEntry,
				clientEntry.nestedKeys);
		assertTrue("Ключ client должен иметь nested name из исходного $client: " + clientEntry.nestedKeys.keySet(),
				clientEntry.nestedKeys.containsKey("name"));

		ru.artlebedev.parser3.index.P3ResolverContext resolverContext =
				new ru.artlebedev.parser3.index.P3ResolverContext(
						getProject(),
						myFixture.getFile().getVirtualFile(),
						myFixture.getCaretOffset(),
						scopeContext.getVariableSearchFiles(),
						ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
						ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.READ
				);
		ru.artlebedev.parser3.index.P3ResolveResult rootResult =
				variableIndex.resolveChainResult("data", resolverContext);
		assertNotNull("Общий resolver должен резолвить корень data", rootResult);
		assertNotNull("Корень data должен сохранять hashKeys", rootResult.currentShape.hashKeys);
		assertTrue("Корень data должен иметь ключ client, есть: " + rootResult.currentShape.hashKeys.keySet(),
				rootResult.currentShape.hashKeys.containsKey("client"));

		ru.artlebedev.parser3.index.P3ResolveResult chainWithoutItems =
				variableIndex.resolveChainResult("data.client", resolverContext);
		assertNotNull("Общий resolver должен резолвить data.client без completion items", chainWithoutItems);
		assertNotNull("data.client без completion items должен раскрыть hashKeys", chainWithoutItems.currentShape.hashKeys);
		assertTrue("data.client без completion items должен иметь ключ name, есть: "
						+ chainWithoutItems.currentShape.hashKeys.keySet(),
				chainWithoutItems.currentShape.hashKeys.containsKey("name"));

		ru.artlebedev.parser3.index.P3ResolveResult result =
				variableIndex.resolveChainResult(
						"data.client",
						resolverContext.withCompletionItemsRequired(true)
				);
		assertNotNull("Общий resolver должен резолвить data.client", result);
		assertNotNull("Общий resolver должен раскрыть hashKeys у data.client", result.currentShape.hashKeys);
		assertTrue("data.client должен иметь ключ name из sourceVarKey, есть: " + result.currentShape.hashKeys.keySet(),
				result.currentShape.hashKeys.containsKey("name"));

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$data.client. должен открыть completion по ключам исходного $client", elements);
		List<String> completions = Arrays.stream(elements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		LookupImpl lookup = assertActiveLookupImpl("$data.client. completion");
		assertActiveLookupFirstItemSelected("$data.client. completion", lookup);
		assertEquals("Ключ name должен быть без дублей: " + completions,
				1, Collections.frequency(completions, "name"));
		assertTrue("$data.client. должен видеть ключ name из $client, есть: " + completions,
				completions.contains("name"));
	}

	public void testDollarCompletion_methodPseudoHashEmptyKeyDoesNotLeakUnrelatedSourceHashShape() {
		String content =
				"@main[]\n" +
						"$client[\n" +
						"\t$.name[test]\n" +
						"]\n" +
						"^method[\n" +
						"\t$.title[]\n" +
						"\t$.client[]\n" +
						"]\n" +
						"\n" +
						"@method[data]\n" +
						"$data.client.<caret>\n";
		List<String> completions = getCompletions("method_arg_empty_hash_no_source_leak.p", content);

		assertFalse("Пустой $.client[] не должен подтягивать ключ name из соседнего $client: " + completions,
				completions.contains("name"));
	}

	public void testDollarCompletion_usedClassMainVariableKeepsReadChainKeysAcrossMainAliases() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createUsedClassMainVariableFixture("used_class_main_var_keys_plain");

		List<String> completions = getCompletionsFromExistingFile("used_class_main_var_keys_plain/www/auto.p");
		assertMainVariableClassKeys(
				"$VAR_FROM_CLASS. должен видеть реальные и read-chain ключи из подключённого класса",
				completions);
	}

	public void testDollarMainCompletion_usedClassMainVariableKeepsReadChainKeysAcrossMainAliases() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createUsedClassMainVariableFixture("used_class_main_var_keys_main");

		List<String> completions = getCompletionsFromExistingFile("used_class_main_var_keys_main/www/main_access.p");
		assertMainVariableClassKeys(
				"$MAIN:VAR_FROM_CLASS. должен видеть реальные и read-chain ключи из подключённого класса",
				completions);
	}

	public void testDollarSelfCompletion_usedClassMainVariableKeepsReadChainKeysAcrossMainAliases() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createUsedClassMainVariableFixture("used_class_main_var_keys_self");

		List<String> completions = getCompletionsFromExistingFile("used_class_main_var_keys_self/www/self_access.p");
		assertMainVariableClassKeys(
				"$self.VAR_FROM_CLASS. должен видеть реальные и read-chain ключи из подключённого класса",
				completions);
	}

	public void testVariableCompletion_usedClassMainVariableHasSameKeysAcrossDollarAndCaretAliasesInOneFixture() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createUsedClassMainVariableFixture("used_class_main_var_keys_parity");

		List<String> plainCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/auto.p");
		List<String> mainCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/main_access.p");
		List<String> selfCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/self_access.p");
		List<String> caretPlainCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/caret_plain_access.p");
		List<String> caretMainCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/caret_main_access.p");
		List<String> caretSelfCompletions = getCompletionsFromExistingFile("used_class_main_var_keys_parity/www/caret_self_access.p");

		assertMainVariableClassKeys(
				"$VAR_FROM_CLASS. должен видеть реальные и read-chain ключи из общего fixture",
				plainCompletions);
		assertMainVariableClassKeys(
				"$MAIN:VAR_FROM_CLASS. должен видеть те же ключи из общего fixture",
				mainCompletions);
		assertMainVariableClassKeys(
				"$self.VAR_FROM_CLASS. должен видеть те же ключи из общего fixture",
				selfCompletions);
		assertMainVariableCaretClassKeys(
				"^VAR_FROM_CLASS. должен видеть те же ключи из общего fixture",
				caretPlainCompletions);
		assertMainVariableCaretClassKeys(
				"^MAIN:VAR_FROM_CLASS. должен видеть те же ключи из общего fixture",
				caretMainCompletions);
		assertMainVariableCaretClassKeys(
				"^self.VAR_FROM_CLASS. должен видеть те же ключи из общего fixture",
				caretSelfCompletions);
		assertMainVariableCompletionParity(plainCompletions, mainCompletions, selfCompletions);
		assertMainVariableCaretCompletionParity(caretPlainCompletions, caretMainCompletions, caretSelfCompletions);
		assertMainVariableDollarAndCaretCompletionParity(plainCompletions, caretPlainCompletions);
		assertMainVariableDollarAndCaretCompletionParity(mainCompletions, caretMainCompletions);
		assertMainVariableDollarAndCaretCompletionParity(selfCompletions, caretSelfCompletions);
	}

	public void testDollarCompletion_realAutoUseClassMainVariableKeepsKeysWithoutAssignment() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createRealAutoStyleMainVariableFixture("real_auto_use_class_main_var_keys", false);

		List<String> completions = getCompletionsFromExistingFile("real_auto_use_class_main_var_keys/www/page.p");
		assertRealAutoStyleKeys(
				"Реальный auto.p-style кейс с ^use[UserClass.p] должен видеть xxx, yyy и zzz",
				completions);
	}

	public void testDollarCompletion_realAutoAutouseClassMainVariableKeepsKeysWithoutAssignmentAfterClassCall() {
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		createRealAutoStyleMainVariableFixture("real_auto_autouse_class_main_var_keys", true);

		List<String> completions = getCompletionsFromExistingFile("real_auto_autouse_class_main_var_keys/www/page.p");
		assertRealAutoStyleKeys(
				"Реальный auto.p-style кейс с @autouse и ^UsClass::create[] должен видеть xxx, yyy и zzz",
				completions);
	}

	public void testDollarCompletion_parser050RealIfHashResultShowsKey() {
		String content =
				"@main[]\n" +
						"# на основе parser3/tests/050.html\n" +
						"$a[^if(1){$.k[y]}{$.k[n]}]\n" +
						"$a.<caret>\n";
		List<String> completions = getCompletions("parser050_real_if_hash_result.p", content);

		assertTrue("Реальный Parser3 050: hash-result из ^if должен показывать ключ k, есть: " + completions,
				completions.contains("k"));
	}

	public void testDollarCompletion_parser016RealIfHashSourceVarsShowsKey() {
		String content =
				"@main[]\n" +
						"# на основе parser3/tests/016.html\n" +
						"$a[$.e[a]]\n" +
						"$b[$.e[b]]\n" +
						"$x[^if(1){$a}{$b}]\n" +
						"$x.<caret>\n";
		List<String> completions = getCompletions("parser016_real_if_hash_source_vars.p", content);

		assertTrue("Реальный Parser3 016: ^if из hash-переменных должен показывать ключ e, есть: " + completions,
				completions.contains("e"));
	}

	public void testDollarCompletion_parser017RealIfBranchHashStatementsShowsKey() {
		String content =
				"@main[]\n" +
						"# на основе parser3/tests/017.html\n" +
						"$h[^if(1){$.a(1);$.a(2)}]\n" +
						"$h.<caret>\n";
		List<String> completions = getCompletions("parser017_real_if_hash_statements.p", content);

		assertTrue("Реальный Parser3 017: hash-записи внутри ветки ^if должны показывать ключ a, есть: " + completions,
				completions.contains("a"));
	}

	public void testDollarCompletion_getterHidesSyntheticSelfReadChainRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){}\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"\n" +
						"@getUriData[]\n" +
						"$result[\n" +
						"	$.uri[/]\n" +
						"]\n";
		List<String> completions = getCompletions("getter_self_read_chain_completion.p", content);

		assertEquals("Синтетическая read-chain и @GET_ не должны давать два uriData: " + completions,
				1, java.util.Collections.frequency(completions, "uriData"));
	}

	public void testDollarCompletion_getterMethodResultKeepsAllHashKeysAfterSelfReadChain() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData.<caret>\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"\n" +
						"@getUriData[]\n" +
						"$uri[^request:uri.split[?;lh]]\n" +
						"$tUri[^uri.split[/;lh]]\n" +
						"\n" +
						"$result[\n" +
						"	$.uri[/$uri/]\n" +
						"	$.tUri[$tUri]\n" +
						"]\n";
		List<String> completions = getCompletions("getter_method_result_hash_keys_after_read_chain.p", content);

		assertTrue("Getter-result должен давать ключ uri: " + completions, completions.contains("uri"));
		assertSinglePropertyCompletion(
				"Getter-result должен давать ключ tUri, а не только synthetic uri",
				completions,
				"tUri");
	}

	public void testDollarCompletion_getterReadAliasKeepsLocalReadChainKeys() {
		String base =
				"@CLASS\n" +
						"test\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[data]\n" +
						"$self.data[$data]\n" +
						"\n" +
						"@GET_info[]\n" +
						"$result[\n" +
						"\t$.id(1)\n" +
						"\t$.status[error]\n" +
						"]\n" +
						"^if(!$result.id){^return[$result]}\n" +
						"^result.delete[status]\n" +
						"^return[$result]\n" +
						"\n" +
						"@main[]\n" +
						"$t[^test::create[]]\n";

		List<String> callAliasCompletions = getCompletions("getter_call_alias_result_keys.p",
				base +
						"$info[^t.info[]]\n" +
						"^if(def $info.status){\n" +
						"\t$info.<caret>\n" +
						"}\n");
		assertTrue("$info[^t.info[]] должен сохранить read-chain key status, есть: " + callAliasCompletions,
				callAliasCompletions.contains("status"));

		List<String> readAliasCompletions = getCompletions("getter_read_alias_result_keys.p",
				base +
						"$info[$t.info]\n" +
						"^if(def $info.status){\n" +
						"\t$info.<caret>\n" +
						"}\n");
		assertTrue("$info[$t.info] должен сохранить read-chain key status, есть: " + readAliasCompletions,
				readAliasCompletions.contains("status"));
	}

	public void testDollarCompletion_realClassPGetterResultKeepsHashKeysAfterWeakResultOverride() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"#$self.uriData[\n" +
						"#	$.x[]\n" +
						"#]\n" +
						"\n" +
						"$self.uriData.uri — клик по uri никуда не ведет\n" +
						"$self.uriData.<caret>error — ообще нет автокомплита\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"^if(1){\n" +
						"	$result(1)\n" +
						"}\n" +
						"\n" +
						"@getUriData[]\n" +
						"$uri[^request:uri.split[?;lh]]\n" +
						"$uri[^uri.0.match[^^$self.setting.basePath][i]{}]\n" +
						"$uri[^uri.trim[both;/]]\n" +
						"$tUri[^uri.split[/;lh]]\n" +
						"\n" +
						"$result[\n" +
						"	$.uri[/$uri/]\n" +
						"	$.tUri[$tUri]\n" +
						"]\n" +
						"^if($result.uri eq '//'){\n" +
						"	$result.uri[/]\n" +
						"}\n" +
						"\n" +
						"^if(def $tUri.0){\n" +
						"	$tag[^self.getCachedTagInfo[$tUri.0]]\n" +
						"\n" +
						"	^if(!$tag || !$tag.tag){\n" +
						"		$result.error(true)\n" +
						"	}{\n" +
						"		$result.tag[$tag]\n" +
						"		^if(def $tUri.1){\n" +
						"			$hasInList(false)\n" +
						"			^tag.list.foreach[;v]{\n" +
						"				^if($v.web_name eq $tUri.1){\n" +
						"					$hasInList(true)\n" +
						"					^break[]\n" +
						"				}\n" +
						"			}\n" +
						"			^if(!$hasInList){\n" +
						"				$result.error(true)\n" +
						"			}\n" +
						"		}\n" +
						"		^if($result.tag && def $tUri.2){\n" +
						"			$result.error(true)\n" +
						"		}\n" +
						"	}\n" +
						"}\n";
		List<String> completions = getCompletions("real_class_p_getter_result_weak_override.p", content);

		assertTrue("Реальный class.p должен показывать uri у $self.uriData.: " + completions, completions.contains("uri"));
		assertSinglePropertyCompletion(
				"Реальный class.p должен показывать tUri у $self.uriData.",
				completions,
				"tUri");
		assertTrue("Реальный class.p должен показывать error у $self.uriData.: " + completions, completions.contains("error"));
	}

	public void testDollarCompletion_realClassPGetterRootDoesNotDuplicateUriData() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"#$self.uriData[\n" +
						"#	$.x[]\n" +
						"#]\n" +
						"\n" +
						"$self.uriData.uri — клик по uri никуда не ведет\n" +
						"$self.uri<caret>Data.error — ообще нет автокомплита\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"^if(1){\n" +
						"	$result(1)\n" +
						"}\n" +
						"\n" +
						"@getUriData[]\n" +
						"$uri[^request:uri.split[?;lh]]\n" +
						"$uri[^uri.0.match[^^$self.setting.basePath][i]{}]\n" +
						"$uri[^uri.trim[both;/]]\n" +
						"$tUri[^uri.split[/;lh]]\n" +
						"\n" +
						"$result[\n" +
						"	$.uri[/$uri/]\n" +
						"	$.tUri[$tUri]\n" +
						"]\n" +
						"^if($result.uri eq '//'){\n" +
						"	$result.uri[/]\n" +
						"}\n" +
						"\n" +
						"^if(def $tUri.0){\n" +
						"	$tag[^self.getCachedTagInfo[$tUri.0]]\n" +
						"\n" +
						"	^if(!$tag || !$tag.tag){\n" +
						"		$result.error(true)\n" +
						"	}{\n" +
						"		$result.tag[$tag]\n" +
						"		^if(def $tUri.1){\n" +
						"			$hasInList(false)\n" +
						"			^tag.list.foreach[;v]{\n" +
						"				^if($v.web_name eq $tUri.1){\n" +
						"					$hasInList(true)\n" +
						"					^break[]\n" +
						"				}\n" +
						"			}\n" +
						"			^if(!$hasInList){\n" +
						"				$result.error(true)\n" +
						"			}\n" +
						"		}\n" +
						"		^if($result.tag && def $tUri.2){\n" +
						"			$result.error(true)\n" +
						"		}\n" +
						"	}\n" +
						"}\n";
		List<String> completions = getCompletions("real_class_p_getter_root_no_duplicate.p", content);

		assertEquals("Реальный class.p не должен давать два uriData в completion: " + completions,
				1, java.util.Collections.frequency(completions, "uriData"));
	}

	public void testDollarCompletion_localVariableShadowsGetterRootWithDotVariant() {
		String content =
				"@CLASS\n" +
						"ItemPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@show[]\n" +
						"$list[^table::create{id\tname}]\n" +
						"$work[$list.[$id]]\n" +
						"$w<caret>\n" +
						"\n" +
						"@GET_work[]\n" +
						"$result[^hash::create[]]\n";
		List<String> completions = getCompletions("local_variable_shadows_getter_root_with_dot_variant.p", content);

		assertEquals("Локальная $work должна затенять @GET_work в plain $work completion: " + completions,
				1, countPropertyCompletion(completions, "work"));
	}

	public void testDollarCompletion_getterResultWeakOverrideKeepsRicherMethodResult() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"$self.uriData.<caret>\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"^if(1){\n" +
						"	$result(1)\n" +
						"}\n" +
						"\n" +
						"@getUriData[]\n" +
						"$result[\n" +
						"	$.uri[/]\n" +
						"	$.tUri[]\n" +
						"]\n";
		List<String> completions = getCompletions("getter_result_weak_override_minimal.p", content);

		assertTrue("Слабое $result(1) не должно затирать hash-result getter-а: " + completions, completions.contains("uri"));
		assertTrue("Слабое $result(1) не должно затирать hash-result getter-а: " + completions, completions.contains("tUri"));
	}

	public void testDollarCompletion_objectMethodResultWeakOverrideKeepsClassProperties() {
		String content =
				"@makeUser[]\n" +
						"$result[^User::create[]]\n" +
						"^if(1){\n" +
						"	$result(1)\n" +
						"}\n" +
						"\n" +
						"@main[]\n" +
						"# реальный минимальный кейс weak $result object-result\n" +
						"$user[^makeUser[]]\n" +
						"$user.<caret>\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"User\n" +
						"\n" +
						"@create[]\n" +
						"$self.name[]\n" +
						"\n" +
						"@GET_displayName[]\n" +
						"$result[$self.name]\n";
		List<String> completions = getCompletions("object_result_weak_override_minimal.p", content);

		assertTrue("Слабое $result(1) не должно затирать class-result property name: " + completions, completions.contains("name"));
		assertTrue("Слабое $result(1) не должно затирать class-result getter displayName: " + completions, completions.contains("displayName"));
	}

	public void testDollarCompletion_explicitSelfHashLiteralAfterReadChainDeduplicatesRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_hash_literal.p", content);

		assertSinglePropertyCompletion(
				"Явный hash literal $self.uriData после read-chain должен давать один completion uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfHashLiteralAfterReadChainDeduplicatesExactPrefixInSameMethod() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"$self.uriData<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_hash_literal_exact_prefix.p", content);

		assertSinglePropertyCompletion(
				"После полного префикса $self.uriData в том же методе не должно быть двух uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfHashLiteralAfterReadChainDeduplicatesVisibleText() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"$self.uriData<caret>\n";
		List<String> itemTexts = getCompletionItemTexts("self_read_chain_explicit_hash_literal_visible_text.p", content);

		assertSinglePropertyCompletion(
				"Видимый текст completion после $self.uriData не должен показывать два uriData",
				itemTexts,
				"uriData");
	}

	public void testDollarCompletion_realClassPReadChainAndExplicitHashDeduplicatesVisibleText() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"\n" +
						"$self.uriData<caret> — ОПЯТЬ в автокомплите 2 \"uriData\"\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n" +
						"^if(1){\n" +
						"	$result(1)\n" +
						"}\n" +
						"\n" +
						"@getUriData[]\n" +
						"$uri[^request:uri.split[?;lh]]\n" +
						"$uri[^uri.0.match[^^$self.setting.basePath][i]{}]\n" +
						"$uri[^uri.trim[both;/]]\n" +
						"$tUri[^uri.split[/;lh]]\n" +
						"\n" +
						"$result[\n" +
						"	$.uri[/$uri/]\n" +
						"	$.tUri[$tUri]\n" +
						"]\n" +
						"^if($result.uri eq '//'){\n" +
						"	$result.uri[/]\n" +
						"}\n" +
						"\n" +
						"^if(def $tUri.0){\n" +
						"	$tag[^self.getCachedTagInfo[$tUri.0]]\n" +
						"\n" +
						"	^if(!$tag || !$tag.tag){\n" +
						"		$result.error(true)\n" +
						"	}{\n" +
						"		$result.tag[$tag]\n" +
						"		^if(def $tUri.1){\n" +
						"			$hasInList(false)\n" +
						"			^tag.list.foreach[;v]{\n" +
						"				^if($v.web_name eq $tUri.1){\n" +
						"					$hasInList(true)\n" +
						"					^break[]\n" +
						"				}\n" +
						"			}\n" +
						"			^if(!$hasInList){\n" +
						"				$result.error(true)\n" +
						"			}\n" +
						"		}\n" +
						"		^if($result.tag && def $tUri.2){\n" +
						"			$result.error(true)\n" +
						"		}\n" +
						"	}\n" +
						"}\n";
		List<String> itemTexts = getCompletionItemTexts("real_class_p_read_chain_explicit_hash.p", content);

		assertSinglePropertyCompletion(
				"1:1 class.p не должен показывать два видимых uriData",
				itemTexts,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfHashAndGetterDeduplicatesVisibleText() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"$self.uriData<caret>\n" +
						"\n" +
						"@GET_uriData[]\n" +
						"$result[^self.getUriData[]]\n";
		List<String> itemTexts = getCompletionItemTexts("self_hash_and_getter_visible_text.p", content);

		assertSinglePropertyCompletion(
				"Явное свойство и @GET_ одного имени не должны показываться двумя uriData",
				itemTexts,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfHashCreateAfterReadChainDeduplicatesRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[^hash::create[]]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_hash_create.p", content);

		assertSinglePropertyCompletion(
				"Явный ^hash::create[] $self.uriData после read-chain должен давать один completion uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfTableAfterReadChainDeduplicatesRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[^table::create{x}]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_table.p", content);

		assertSinglePropertyCompletion(
				"Явный table $self.uriData после read-chain должен давать один completion uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfObjectAfterReadChainDeduplicatesRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Data\n" +
						"\n" +
						"@create[]\n" +
						"$result[]\n" +
						"\n" +
						// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
						"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[^Data::create[]]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_object.p", content);

		assertSinglePropertyCompletion(
				"Явный объект $self.uriData после read-chain должен давать один completion uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfScalarAfterReadChainDeduplicatesRoot() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[value]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uri<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_scalar.p", content);

		assertSinglePropertyCompletion(
				"Явный scalar $self.uriData после read-chain должен давать один completion uriData",
				completions,
				"uriData");
	}

	public void testDollarCompletion_explicitSelfHashLiteralAfterReadChainKeepsNestedKeys() {
		String content =
				// реальный минимальный fixture completion; при расширении сверять с тестами Parser3.
				"@CLASS\n" +
						"Print\n" +
						"\n" +
						"@create[]\n" +
						"^if($self.uriData.uri){\n" +
						"	^rem{...}\n" +
						"}\n" +
						"$self.uriData[\n" +
						"	$.x[]\n" +
						"]\n" +
						"\n" +
						"@check[]\n" +
						"$self.uriData.<caret>\n";
		List<String> completions = getCompletions("self_read_chain_explicit_hash_nested.p", content);

		assertTrue("Явный hash literal должен сохранить nested key x: " + completions,
				completions.contains("x"));
	}

	public void testDollarCompletion_doesNotLeakIncompleteReadChainSegment() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс неполного read-chain segment\n" +
						"$f[^curl:load[\n" +
						"	$.url[https://test.com]\n" +
						"	$.mode[text]\n" +
						"]]\n" +
						"$item[^json:parse[^taint[as-is][$f.text]]]\n" +
						"$item.perso<caret>\n";
		List<String> completions = getCompletions("read_chain_incomplete_segment.p", content);

		assertFalse("Недописанный сегмент не должен сам попадать в completion: " + completions,
				completions.contains("perso."));
	}

	public void testDollarCompletion_infersIntermediateReadChainSegment() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс intermediate read-chain segment\n" +
						"$f[^curl:load[\n" +
						"	$.url[https://test.com]\n" +
						"	$.mode[text]\n" +
						"]]\n" +
						"$item[^json:parse[^taint[as-is][$f.text]]]\n" +
						"$person_name[$item.person.name]\n" +
						"$item.per<caret>\n";
		List<String> completions = getCompletions("read_chain_intermediate_segment.p", content);

		assertTrue("После чтения $item.person.name должен появиться completion 'person.', есть: " + completions,
				completions.contains("person."));
	}

	public void testDollarMainCompletion_selectReadChainVariableKeepsCurrentLine() {
		String content =
				"@main[]\n" +
						"$MAIN:person.subgroups[^hash::create[]]\n" +
						"\n" +
						"@create[]\n" +
						"$MAIN:perso<caret>\n" +
						"\n" +
						"@get_rights[person]\n" +
						"^if(!$person){$person[$MAIN:person]}\n" +
						"\n" +
						"$person.subgroups[^hash::create[]]\n";
		configureParser3TextFile("main_completion_read_chain_insert.p", content);

		myFixture.complete(CompletionType.BASIC);
		selectCompletion("person.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		try {
			AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
		} catch (java.util.concurrent.TimeoutException e) {
			throw new AssertionError("Не дождались delayed auto-popup actions", e);
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Выбор person. после $MAIN:perso должен править текущую строку: " + text,
				text.contains("$MAIN:person.\n"));
		assertTrue("Выбор person. не должен затирать нижний read-chain key subgroups: " + text,
				text.contains("$person.subgroups[^hash::create[]]"));

		Lookup nextLookup = myFixture.getLookup();
		assertNotNull("Автопопап после person. должен быть открыт", nextLookup);
		assertTrue("Автопопап после person. должен быть LookupImpl", nextLookup instanceof LookupImpl);
		LookupImpl nextLookupImpl = (LookupImpl) nextLookup;
		waitForDefaultLookupSelection(nextLookupImpl);
		LookupElement[] nextElements = myFixture.getLookupElements();
		List<String> nextLookupStrings = nextElements == null ? List.of() : Arrays.stream(nextElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertNotNull("Автопопап после person. должен сразу выбрать первый пункт", nextLookup.getCurrentItem());
		assertTrue("Автопопап после person. должен быть сфокусирован, чтобы Enter сразу вставлял выбранный пункт",
				nextLookup.isFocused());
		assertEquals("Автопопап после person. должен визуально выбрать первую строку",
				0,
				nextLookupImpl.getSelectedIndex());
		assertTrue("Автопопап после person. должен иметь хотя бы один пункт", nextElements != null && nextElements.length > 0);
		assertEquals("Автопопап после person. должен выбрать первый пункт, чтобы Enter сразу вставлял его",
				nextElements[0].getLookupString(),
				nextLookup.getCurrentItem().getLookupString());
		nextLookupImpl.setLookupFocusDegree(LookupFocusDegree.UNFOCUSED);
		waitForFocusedLookup(nextLookupImpl);
		assertEquals("Автопопап после сброса focus degree должен вернуть синий focused-selection",
				LookupFocusDegree.FOCUSED,
				nextLookupImpl.getLookupFocusDegree());
		assertEquals("Автопопап после сброса focus degree должен сохранить визуальный выбор первой строки",
				0,
				nextLookupImpl.getSelectedIndex());
		assertTrue("Автопопап после person. должен показывать dot-шаблон .foreach[]: " + nextLookupStrings,
				nextLookupStrings.contains("foreach[]"));
		assertTrue("Ключ subgroups должен быть выше dot-шаблона .foreach[]: " + nextLookupStrings,
				nextLookupStrings.indexOf("subgroups") >= 0
						&& nextLookupStrings.indexOf("subgroups") < nextLookupStrings.indexOf("foreach[]"));
		assertFalse("Автопопап после person. не должен показывать caret-шаблон ^curl:load[]: " + nextLookupStrings,
				nextLookupStrings.contains("curl:load[]"));
		assertFalse("Автопопап после person. не должен показывать mail-шаблоны без явного Ctrl+Space: " + nextLookupStrings,
				nextLookupStrings.contains("mail:send[]"));
	}

	public void testDollarMainCompletion_realMethodResultWinsOverHiddenReadChain() throws Throwable {
		setDocumentRoot("scope_main_person/www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.ALL_METHODS);

		replaceParser3FileInDir("scope_main_person/www/auto.p",
				"@auto[]\n" +
						"$person[^getPerson[]]\n" +
						"\n" +
						"@getPerson[][locals]\n" +
						"$person[^hash::create[]]\n" +
						"$person.login[test_user]\n" +
						"$person.email[test@example.com]\n" +
						"$person.fields[^hash::create[]]\n" +
						"$person.fields.remote[test_value]\n" +
						"$person.isAdmin(true)\n" +
						"$result[$person]\n");
		createParser3FileInDir("scope_main_person/www/_modules/hidden/auto.p",
				"@CLASS\n" +
						"HiddenModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"^if(^MAIN:person.hidden_group.contains[1]){}\n");
		createParser3FileInDir("scope_main_person/www/_modules/unrelated/dev.p",
				"@CLASS\n" +
						"UnrelatedDevPage\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$MAIN:person[^getOtherPerson[]]\n" +
						"\n" +
						"@getOtherPerson[][locals]\n" +
						"$result[\n" +
						"\t$.wrong_field[test_value]\n" +
						"]\n");
		createParser3FileInDir("scope_main_person/www/_modules/source/auto.p",
				"@CLASS\n" +
						"SourceModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"^mail:send[\n" +
						"\t$.from[$MAIN:person.<caret>]\n" +
						"]\n");

		VirtualFile sourceFile = myFixture.findFileInTempDir("scope_main_person/www/_modules/source/auto.p");
		VirtualFile rootAuto = myFixture.findFileInTempDir("scope_main_person/www/auto.p");
		VirtualFile hiddenFile = myFixture.findFileInTempDir("scope_main_person/www/_modules/hidden/auto.p");
		VirtualFile unrelatedFile = myFixture.findFileInTempDir("scope_main_person/www/_modules/unrelated/dev.p");
		assertNotNull("Исходный файл должен существовать", sourceFile);
		assertNotNull("Корневой auto.p должен существовать", rootAuto);
		assertNotNull("Скрытый соседний модуль должен существовать", hiddenFile);
		assertNotNull("Нерелевантный all-project файл должен существовать", unrelatedFile);
		myFixture.configureFromExistingVirtualFile(sourceFile);
		String text = myFixture.getFile().getText();
		int usageOffset = text.indexOf("$MAIN:person.") + "$MAIN:".length();
		assertTrue("Использование $MAIN:person. должно быть найдено", usageOffset > "$MAIN:".length());

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), sourceFile, usageOffset);
		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		List<ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable> allVisible =
				variableIndex.getVisibleVariables(new P3VariableScopeContext(scopeContext));
		String visiblePersonDebug = allVisible.stream()
				.filter(v -> "person".equals(v.cleanName))
				.map(v -> v.varKey + " class=" + v.className
						+ " file=" + (v.file != null ? v.file.getPath() : "null")
						+ " hashKeys=" + (v.hashKeys != null ? v.hashKeys.keySet() : null)
						+ " sourceVarKey=" + v.sourceVarKey
						+ " methodName=" + v.methodName
						+ " additive=" + v.isAdditive)
				.collect(Collectors.joining("; "));
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable personVariable =
				variableIndex.findVariable("MAIN:person", scopeContext.getVariableSearchFiles(), sourceFile, usageOffset);
		assertNotNull("Общий resolver должен найти MAIN:person; visible=" + visiblePersonDebug, personVariable);
		ru.artlebedev.parser3.index.P3VariableIndex.VariableCompletionInfo personInfo =
				variableIndex.analyzeVariableCompletion(
						personVariable, scopeContext.getVariableSearchFiles(), sourceFile, usageOffset);
		assertNotNull("Общий resolver должен собрать hashKeys для результата метода; visible=" + visiblePersonDebug,
				personInfo.hashKeys);
		assertTrue("Общий resolver должен видеть поле из результата метода: "
						+ personInfo.hashKeys.keySet() + "; visible=" + visiblePersonDebug,
				personInfo.hashKeys.containsKey("login"));
		assertFalse("Общий resolver не должен оставлять synthetic read-chain из соседнего модуля: "
						+ personInfo.hashKeys.keySet() + "; visible=" + visiblePersonDebug,
				personInfo.hashKeys.containsKey("hidden_group"));
		assertFalse("Позиционно невидимое реальное присваивание из all-project файла не должно перебивать auto.p: "
						+ personInfo.hashKeys.keySet() + "; visible=" + visiblePersonDebug,
				personInfo.hashKeys.containsKey("wrong_field"));

		List<String> completions = getCompletionsFromExistingFile("scope_main_person/www/_modules/source/auto.p");
		assertTrue("MAIN:person должен показывать поле из результата видимого метода: " + completions,
				completions.contains("login"));
		assertTrue("MAIN:person должен показывать второе поле из результата видимого метода: " + completions,
				completions.contains("email"));
		assertTrue("MAIN:person должен показывать вложенный hash из результата видимого метода: " + completions,
				completions.contains("fields."));
		assertTrue("MAIN:person должен показывать additive-поле из результата видимого метода: " + completions,
				completions.contains("isAdmin"));
		assertFalse("Synthetic read-chain из соседнего модуля не должен выигрывать у реального источника: " + completions,
				completions.contains("hidden_group."));
		assertFalse("Реальное присваивание из нерелевантного all-project файла не должно выигрывать у auto.p: " + completions,
				completions.contains("wrong_field"));

		myFixture.configureFromExistingVirtualFile(sourceFile);

		myFixture.getEditor().getCaretModel().moveToOffset(usageOffset);
		com.intellij.psi.PsiElement[] targets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction.findAllTargetElements(
						getProject(), myFixture.getEditor(), usageOffset);

		assertNotNull("У $MAIN:person должен быть navigation target", targets);
		assertTrue("У $MAIN:person должен быть хотя бы один navigation target", targets.length > 0);
		for (com.intellij.psi.PsiElement target : targets) {
			VirtualFile targetFile = target.getContainingFile() != null
					? target.getContainingFile().getVirtualFile()
					: null;
			assertFalse("Навигация $MAIN:person не должна вести в соседний модуль с read-chain",
					hiddenFile.equals(targetFile));
			assertFalse("Навигация $MAIN:person не должна вести в позиционно невидимый all-project файл",
					unrelatedFile.equals(targetFile));
		}
		boolean foundRootAuto = Arrays.stream(targets)
				.anyMatch(target -> target.getContainingFile() != null
						&& rootAuto.equals(target.getContainingFile().getVirtualFile()));
		assertTrue("Навигация $MAIN:person должна вести к реальному источнику в корневом auto.p, targets="
				+ Arrays.toString(targets), foundRootAuto);
	}

	public void testDollarMainCompletion_objectMethodResultFromParentUseKeepsHashSqlAtFields() throws Exception {
		setDocumentRoot("object_method_parent_use/www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("object_method_parent_use/www/auto.p",
				"@auto[]\n" +
						"^use[_lib/Service.p]\n" +
						"$Service[^Service::create[]]\n" +
						"$service[$Service]\n");
		setMainAuto("object_method_parent_use/www/auto.p");
		createParser3FileInDir("object_method_parent_use/www/_lib/Service.p",
				"@CLASS\n" +
						"Service\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@getItems[setting]\n" +
						"$result[^hash::sql{\n" +
						"\tSELECT\n" +
						"\t\ti.item_id, i.login, i.email\n" +
						"\tFROM\n" +
						"\t\tusers AS i\n" +
						"}[$.distinct(true)]]\n" +
						"\n" +
						"@getItemById[item_id;setting]\n" +
						"$result[^self.getItems[\n" +
						"\t$setting\n" +
						"\t$.item_id[$item_id]\n" +
						"]]\n" +
						"$result[^result.at[first]]\n" +
						"\n" +
						"@getItemByChatId[chat_id;setting]\n" +
						"^if(!($setting is 'hash')){$setting[^hash::create[]]}\n" +
						"$result[^hash::create[]]\n" +
						"$item_id[^string:sql{select item_id from users where user_id = '$chat_id'}[$.default[]]]\n" +
						"^if(def $item_id){\n" +
						"\t$result[^self.getItemById[$item_id;$setting]]\n" +
						"}\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/handler_private.p",
				"@handler_private[][locals]\n" +
						"$currentData[\n" +
						"\t$.chat_id[1]\n" +
						"]\n" +
						"$MAIN:person[^Service.getItemByChatId[$currentData.chat_id]]\n" +
						"$MAIN:person.<caret>\n" +
						"^use[modules/handler.p]\n" +
						"$MAIN:person.lateOnly[value]\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/handler.p",
				"@handler[][locals]\n" +
						"^use[leads.p]\n" +
						"^use[leads_self.p]\n" +
						"^use[leads_self_nav.p]\n" +
						"^use[leads_real_like.p]\n" +
						"^use[calendar.p]\n" +
						"^use[leads_alias.p]\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/leads.p",
				"@CLASS\n" +
						"TgModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"$MAIN:person.<caret>\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/leads_self.p",
				"@CLASS\n" +
						"TgModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"$self.person.<caret>\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/leads_self_nav.p",
				"@CLASS\n" +
						"TgModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"$self.person.login\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/leads_real_like.p",
				"@CLASS\n" +
						"TgModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"$self.person.<caret>\n" +
						"$MAIN:person.fname\n" +
						"#$self.person.login\n" +
						"\n" +
						"@create[options]\n" +
						"^void[$person.person_id]\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/calendar.p",
				"@CLASS\n" +
						"TgModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@book[]\n" +
						"^void[$self.person.login]\n");
		createParser3FileInDir("object_method_parent_use/www/webhook/token/modules/leads_alias.p",
				"@CLASS\n" +
						"TgAliasModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$person[$MAIN:person]\n" +
						"$person.<caret>\n");

		VirtualFile handlerFile = myFixture.findFileInTempDir(
				"object_method_parent_use/www/webhook/token/handler_private.p");
		assertNotNull("handler_private fixture должен существовать", handlerFile);
		myFixture.configureFromExistingVirtualFile(handlerFile);
		String handlerText = myFixture.getFile().getText();
		int handlerMainPersonOffset = handlerText.indexOf("$MAIN:person.") + "$MAIN:".length();
		P3ScopeContext handlerScope = new P3ScopeContext(getProject(), handlerFile, handlerMainPersonOffset);
		String handlerVisibleFiles = handlerScope.getVariableSearchFiles().stream()
				.map(VirtualFile::getPath)
				.collect(Collectors.joining("; "));
		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable handlerPerson =
				variableIndex.findVariable(
						"MAIN:person",
						handlerScope.getVariableSearchFiles(),
						handlerFile,
						handlerMainPersonOffset);
		assertNotNull("Общий resolver должен найти $MAIN:person в handler_private; visible=" + handlerVisibleFiles,
				handlerPerson);
		ru.artlebedev.parser3.index.P3VariableIndex.VariableCompletionInfo handlerPersonInfo =
				variableIndex.analyzeVariableCompletion(
						handlerPerson,
						handlerScope.getVariableSearchFiles(),
						handlerFile,
						handlerMainPersonOffset);
		assertNotNull("Общий resolver должен собрать hashKeys для $MAIN:person из object method; visible="
						+ handlerVisibleFiles,
				handlerPersonInfo.hashKeys);
		assertTrue("Общий resolver должен видеть login у $MAIN:person; keys="
						+ handlerPersonInfo.hashKeys.keySet() + "; visible=" + handlerVisibleFiles,
				handlerPersonInfo.hashKeys.containsKey("login"));

		VirtualFile leadsFile = myFixture.findFileInTempDir(
				"object_method_parent_use/www/webhook/token/modules/leads.p");
		assertNotNull("leads fixture должен существовать", leadsFile);
		myFixture.configureFromExistingVirtualFile(leadsFile);
		String leadsText = myFixture.getFile().getText();
		int moduleMainPersonOffset = leadsText.indexOf("$MAIN:person.") + "$MAIN:".length();
		P3ScopeContext moduleScope = new P3ScopeContext(getProject(), leadsFile, moduleMainPersonOffset);
		String moduleVisibleFiles = moduleScope.getVariableSearchFiles().stream()
				.map(VirtualFile::getPath)
				.collect(Collectors.joining("; "));
		assertTrue("Модуль должен получить caller-context из handler_private через reverse use; visible="
						+ moduleVisibleFiles,
				moduleScope.getVariableSearchFiles().contains(handlerFile));
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable modulePerson =
				variableIndex.findVariable(
						"MAIN:person",
						moduleScope.getVariableSearchFiles(),
						leadsFile,
						moduleMainPersonOffset);
		assertNotNull("Общий resolver должен найти $MAIN:person в модуле; visible=" + moduleVisibleFiles,
				modulePerson);
		ru.artlebedev.parser3.index.P3VariableIndex.VariableCompletionInfo modulePersonInfo =
				variableIndex.analyzeVariableCompletion(
						modulePerson,
						moduleScope.getVariableSearchFiles(),
						leadsFile,
						moduleMainPersonOffset);
		assertNotNull("Общий resolver должен собрать hashKeys для $MAIN:person в модуле; visible="
						+ moduleVisibleFiles,
				modulePersonInfo.hashKeys);
		assertTrue("Общий resolver должен видеть login у $MAIN:person в модуле; keys="
						+ modulePersonInfo.hashKeys.keySet() + "; visible=" + moduleVisibleFiles,
				modulePersonInfo.hashKeys.containsKey("login"));
		assertFalse("Reverse-use контекст не должен брать присваивания из handler_private после ^use[]; keys="
						+ modulePersonInfo.hashKeys.keySet() + "; visible=" + moduleVisibleFiles,
				modulePersonInfo.hashKeys.containsKey("lateOnly"));

		List<String> handlerCompletions = getCompletionsFromExistingFile(
				"object_method_parent_use/www/webhook/token/handler_private.p");
		assertTrue("В файле handler_private $MAIN:person должен видеть login из результата object method: "
						+ handlerCompletions,
				handlerCompletions.contains("login"));
		assertTrue("В файле handler_private $MAIN:person должен видеть email из результата object method: "
						+ handlerCompletions,
				handlerCompletions.contains("email"));
		assertFalse("Ключ hash::sql не должен попадать в поля значения: " + handlerCompletions,
				handlerCompletions.contains("item_id"));

		List<String> moduleCompletions = getCompletionsFromExistingFile(
				"object_method_parent_use/www/webhook/token/modules/leads.p");
		assertTrue("В модуле $MAIN:person должен видеть login из результата object method: "
						+ moduleCompletions,
				moduleCompletions.contains("login"));
		assertTrue("В модуле $MAIN:person должен видеть email из результата object method: "
						+ moduleCompletions,
				moduleCompletions.contains("email"));
		assertFalse("Reverse-use completion не должен брать поля из handler_private после ^use[]: "
						+ moduleCompletions,
				moduleCompletions.contains("lateOnly"));
		assertFalse("Ключ hash::sql не должен попадать в поля значения в модуле: " + moduleCompletions,
				moduleCompletions.contains("item_id"));

		List<String> moduleSelfCompletions = getCompletionsFromExistingFile(
				"object_method_parent_use/www/webhook/token/modules/leads_self.p");
		assertTrue("В модуле alias $self.person[$MAIN:person] должен сохранить login: "
						+ moduleSelfCompletions,
				moduleSelfCompletions.contains("login"));
		assertTrue("В модуле alias $self.person[$MAIN:person] должен сохранить email: "
						+ moduleSelfCompletions,
				moduleSelfCompletions.contains("email"));
		assertFalse("Чужой read-chain $self.person.login не должен быть единственным источником структуры: "
						+ moduleSelfCompletions,
				moduleSelfCompletions.size() == 1 && moduleSelfCompletions.contains("login"));
		assertFalse("Reverse-use completion для $self.person не должен брать поля из подключающего файла после ^use[]: "
						+ moduleSelfCompletions,
				moduleSelfCompletions.contains("lateOnly"));
		assertFalse("Ключ hash::sql не должен попадать в поля $self.person: " + moduleSelfCompletions,
				moduleSelfCompletions.contains("item_id"));

		VirtualFile leadsSelfFile = myFixture.findFileInTempDir(
				"object_method_parent_use/www/webhook/token/modules/leads_self.p");
		assertNotNull("leads_self fixture должен существовать", leadsSelfFile);
		myFixture.configureFromExistingVirtualFile(leadsSelfFile);
		String leadsSelfText = myFixture.getFile().getText();
		int selfPersonOffset = leadsSelfText.indexOf("$self.person.") + "$self.".length();
		P3ScopeContext selfPersonScope = new P3ScopeContext(getProject(), leadsSelfFile, selfPersonOffset);
		Map<String, ru.artlebedev.parser3.index.P3HashEntry> selfPersonKeys =
				variableIndex.resolveCompletionHashKeys(
						"self.person",
						selfPersonScope.getVariableSearchFiles(),
						leadsSelfFile,
						selfPersonOffset);
		Map<String, ru.artlebedev.parser3.index.P3HashEntry> mainPersonKeys =
				variableIndex.resolveCompletionHashKeys(
						"MAIN:person",
						selfPersonScope.getVariableSearchFiles(),
						leadsSelfFile,
						selfPersonOffset);
		assertTrue("Alias $self.person[$MAIN:person] должен видеть те же source-ключи, что и $MAIN:person; self="
						+ selfPersonKeys.keySet() + "; main=" + mainPersonKeys.keySet(),
				selfPersonKeys.keySet().containsAll(mainPersonKeys.keySet()));

		List<String> realLikeSelfCompletions = getCompletionsFromExistingFile(
				"object_method_parent_use/www/webhook/token/modules/leads_real_like.p");
		assertTrue("В модуле с соседним $MAIN:person alias $self.person[$MAIN:person] должен сохранить login: "
						+ realLikeSelfCompletions,
				realLikeSelfCompletions.contains("login"));
		assertTrue("В модуле с соседним $MAIN:person alias $self.person[$MAIN:person] должен сохранить email: "
						+ realLikeSelfCompletions,
				realLikeSelfCompletions.contains("email"));
		assertFalse("Закомментированный read-chain не должен быть единственным источником $self.person: "
						+ realLikeSelfCompletions,
				realLikeSelfCompletions.size() == 1 && realLikeSelfCompletions.contains("login"));

		VirtualFile leadsSelfNavFile = myFixture.findFileInTempDir(
				"object_method_parent_use/www/webhook/token/modules/leads_self_nav.p");
		VirtualFile serviceFile = myFixture.findFileInTempDir("object_method_parent_use/www/_lib/Service.p");
		VirtualFile calendarFile = myFixture.findFileInTempDir(
				"object_method_parent_use/www/webhook/token/modules/calendar.p");
		assertNotNull("leads_self_nav fixture должен существовать", leadsSelfNavFile);
		assertNotNull("service fixture должен существовать", serviceFile);
		assertNotNull("calendar fixture должен существовать", calendarFile);
		myFixture.configureFromExistingVirtualFile(leadsSelfNavFile);
		String leadsSelfNavText = myFixture.getFile().getText();
		int selfLoginOffset = leadsSelfNavText.indexOf("$self.person.login") + "$self.person.".length() + 1;
		assertTrue("Использование $self.person.login должно быть найдено", selfLoginOffset > "$self.person.".length());
		P3ScopeContext selfNavScope = new P3ScopeContext(getProject(), leadsSelfNavFile, selfLoginOffset);
		ru.artlebedev.parser3.index.P3VariableIndex.ChainResolveInfo selfLoginChain =
				variableIndex.resolveEffectiveChain(
						"self.person.login",
						selfNavScope.getVariableSearchFiles(),
						leadsSelfNavFile,
						selfLoginOffset);
		assertNotNull("Общий resolver должен распутать $self.person.login", selfLoginChain);
		assertNotNull("Общий resolver должен найти hash-entry для $self.person.login",
				selfLoginChain.hashEntry);
		assertTrue("Hash-entry $self.person.login должен иметь offset в source, entry=" + selfLoginChain.hashEntry,
				selfLoginChain.hashEntry.offset >= 0);
		assertEquals("Hash-entry $self.person.login должен знать файл source",
				serviceFile,
				selfLoginChain.hashEntry.file);
		myFixture.getEditor().getCaretModel().moveToOffset(selfLoginOffset);
		com.intellij.psi.PsiElement[] selfLoginTargets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction.findAllTargetElements(
						getProject(), myFixture.getEditor(), selfLoginOffset);
		assertNotNull("У $self.person.login должен быть navigation target", selfLoginTargets);
		assertTrue("У $self.person.login должен быть хотя бы один navigation target",
				selfLoginTargets.length > 0);
		for (com.intellij.psi.PsiElement target : selfLoginTargets) {
			VirtualFile targetFile = target.getContainingFile() != null
					? target.getContainingFile().getVirtualFile()
					: null;
			assertFalse("Навигация $self.person.login не должна вести в соседний read-chain",
					calendarFile.equals(targetFile));
		}
		boolean foundService = Arrays.stream(selfLoginTargets)
				.anyMatch(target -> target.getContainingFile() != null
						&& serviceFile.equals(target.getContainingFile().getVirtualFile()));
		assertTrue("Навигация $self.person.login должна вести к source метода, targets="
				+ Arrays.toString(selfLoginTargets), foundService);

		List<String> moduleAliasCompletions = getCompletionsFromExistingFile(
				"object_method_parent_use/www/webhook/token/modules/leads_alias.p");
		assertTrue("В модуле alias $person[$MAIN:person] должен сохранить login: "
						+ moduleAliasCompletions,
				moduleAliasCompletions.contains("login"));
		assertTrue("В модуле alias $person[$MAIN:person] должен сохранить email: "
						+ moduleAliasCompletions,
				moduleAliasCompletions.contains("email"));
	}

	public void testDollarMainCompletion_directAutoWinsOverReverseUseCallerContext() throws Exception {
		setDocumentRoot("reverse_use_priority/www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		createParser3FileInDir("reverse_use_priority/www/api/auto.p",
				"@auto[]\n" +
						"$MAIN:USER[^hash::create[]]\n" +
						"$MAIN:USER.id[1]\n" +
						"$MAIN:USER.directOnly[yes]\n");
		setMainAuto("reverse_use_priority/www/api/auto.p");
		createParser3FileInDir("reverse_use_priority/www/api/_mod/account.p",
				"@handler[][locals]\n" +
						"$user_id($MAIN:USER.id)\n" +
						"$fallback_id($MAIN:FALLBACK.id)\n");
		createParser3FileInDir("reverse_use_priority/_data/tests/parser3/auto.p",
				"@auto[]\n" +
						"^use[Helper.p]\n");
		createParser3FileInDir("reverse_use_priority/_data/tests/parser3/Helper.p",
				"@auto[]\n" +
						"$MAIN:USER[^hash::create[]]\n" +
						"$MAIN:USER.id[2]\n" +
						"$MAIN:USER.testOnly[yes]\n" +
						"$MAIN:FALLBACK[^hash::create[]]\n" +
						"$MAIN:FALLBACK.id[3]\n" +
						"$MAIN:FALLBACK.reverseOnly[yes]\n");
		createParser3FileInDir("reverse_use_priority/_data/tests/parser3/caller_case.p",
				"@handler[][locals]\n" +
						"^use[/api/_mod/account.p]\n");

		VirtualFile accountFile = myFixture.findFileInTempDir("reverse_use_priority/www/api/_mod/account.p");
		VirtualFile directAutoFile = myFixture.findFileInTempDir("reverse_use_priority/www/api/auto.p");
		VirtualFile reverseHelperFile = myFixture.findFileInTempDir("reverse_use_priority/_data/tests/parser3/Helper.p");
		assertNotNull("account fixture должен существовать", accountFile);
		assertNotNull("Прямой api/auto.p должен существовать", directAutoFile);
		assertNotNull("Reverse-use helper должен существовать", reverseHelperFile);
		myFixture.configureFromExistingVirtualFile(accountFile);
		String accountText = myFixture.getFile().getText();
		int userOffset = accountText.indexOf("$MAIN:USER.id") + "$MAIN:".length();
		int fallbackOffset = accountText.indexOf("$MAIN:FALLBACK.id") + "$MAIN:".length();
		assertTrue("Использование $MAIN:USER должно быть найдено", userOffset >= "$MAIN:".length());
		assertTrue("Использование $MAIN:FALLBACK должно быть найдено", fallbackOffset >= "$MAIN:".length());

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), accountFile, userOffset);
		String visibleFiles = scopeContext.getVariableSearchFiles().stream()
				.map(VirtualFile::getPath)
				.collect(Collectors.joining("; "));
		assertTrue("Прямой api/auto.p должен входить в контекст account.p; visible=" + visibleFiles,
				scopeContext.getVariableSearchFiles().contains(directAutoFile));
		assertTrue("Reverse-use helper должен оставаться fallback-контекстом; visible=" + visibleFiles,
				scopeContext.getVariableSearchFiles().contains(reverseHelperFile));

		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable userVariable =
				variableIndex.findVariable(
						"MAIN:USER",
						scopeContext.getVariableSearchFiles(),
						accountFile,
						userOffset);
		assertNotNull("Общий resolver должен найти $MAIN:USER; visible=" + visibleFiles, userVariable);
		assertEquals("Прямой auto.p должен выигрывать у reverse-use caller-context; visible=" + visibleFiles,
				directAutoFile, userVariable.file);
		ru.artlebedev.parser3.index.P3VariableIndex.VariableCompletionInfo userInfo =
				variableIndex.analyzeVariableCompletion(
						userVariable,
						scopeContext.getVariableSearchFiles(),
						accountFile,
						userOffset);
		assertNotNull("У $MAIN:USER должны быть hashKeys; visible=" + visibleFiles, userInfo.hashKeys);
		assertTrue("Прямой ключ из api/auto.p должен сохраниться: " + userInfo.hashKeys.keySet(),
				userInfo.hashKeys.containsKey("directOnly"));
		assertFalse("Ключ из reverse-use helper не должен перебивать прямой source: "
						+ userInfo.hashKeys.keySet(),
				userInfo.hashKeys.containsKey("testOnly"));

		ru.artlebedev.parser3.index.P3VariableIndex.VariableDefinitionLocation userLocation =
				variableIndex.findVariableDefinitionLocation(
						"MAIN:USER",
						scopeContext,
						userOffset);
		assertNotNull("У $MAIN:USER должен быть definition location", userLocation);
		assertEquals("Навигация $MAIN:USER должна вести в прямой api/auto.p, а не в reverse-use helper",
				directAutoFile, userLocation.file);

		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable fallbackVariable =
				variableIndex.findVariable(
						"MAIN:FALLBACK",
						scopeContext.getVariableSearchFiles(),
						accountFile,
						fallbackOffset);
		assertNotNull("Reverse-use должен оставаться fallback, если прямого source нет; visible=" + visibleFiles,
				fallbackVariable);
		assertEquals("Fallback-переменная должна находиться в reverse-use helper",
				reverseHelperFile, fallbackVariable.file);
	}

	public void testDollarMainNavigation_useOnlyAutouseClassReadChainDoesNotWinOverVisibleSource() throws Throwable {
		setDocumentRoot("www");
		setMethodCompletionMode(ru.artlebedev.parser3.settings.Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);

		replaceParser3FileInDir("www/auto.p",
						"@autouse[className]\n" +
						"# test autouse marker\n" +
						"\n" +
						"$person[^getPerson[]]\n" +
						"^if($person.isAdmin){\n" +
						"\t$person[^getPerson[$cookie:login_emulated]]\n" +
						"}\n" +
						"$module[^DashboardModule::create[]]\n" +
						"\n" +
						"@getPerson[][locals]\n" +
						"$person[^hash::create[]]\n" +
						"$person.login[test_user]\n" +
						"$person.fname[Test]\n" +
						"$person.lname[User]\n" +
						"$person.email[test@example.com]\n" +
						"$result[$person]\n");
		setMainAuto("www/auto.p");
		createParser3FileInDir("www/_modules/users/auto.p",
				"@CLASS\n" +
						"DashboardModule\n" +
						"\n" +
						"@create[]\n" +
						"$self.config[\n" +
						"\t$.title[Test]\n" +
						"\t$.admin($MAIN:person.isAdmin)\n" +
						"\t$.manager($MAIN:person.isManager)\n" +
						"]\n" +
						"^if(^MAIN:person.groups.contains[1]){}\n");
		createParser3FileInDir("www/_modules/other/auto.p",
				"@CLASS\n" +
						"DashboardModule\n" +
						"\n" +
						"@create[]\n" +
						"^MAIN:person.add[$.setting[$.id[1]]]\n" +
						"^MAIN:person.add[$.flags[$.active[1]]]\n");
		createParser3FileInDir("www/_modules/source/auto.p",
				"@CLASS\n" +
						"DashboardModuleHtml\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"^void[$MAIN:person.login]\n" +
						"$module[^DashboardModule::create[]]\n" +
						"^mail:send[\n" +
						"\t$.from[$MAIN:person.fname $MAIN:person.lname<caret>]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"DashboardModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self.config[\n" +
						"\t$.title[Source]\n" +
						"]\n");

		VirtualFile sourceFile = myFixture.findFileInTempDir("www/_modules/source/auto.p");
		VirtualFile rootAuto = myFixture.findFileInTempDir("www/auto.p");
		VirtualFile autouseClassFile = myFixture.findFileInTempDir("www/_modules/users/auto.p");
		VirtualFile siblingClassFile = myFixture.findFileInTempDir("www/_modules/other/auto.p");
		assertNotNull("Исходный файл должен существовать", sourceFile);
		assertNotNull("Корневой auto.p должен существовать", rootAuto);
		assertNotNull("Autouse class-файл должен существовать", autouseClassFile);
		assertNotNull("Соседний autouse class-файл должен существовать", siblingClassFile);
		myFixture.configureFromExistingVirtualFile(sourceFile);
		String text = myFixture.getFile().getText();
		int firstUsageOffset = text.indexOf("person.fname");
		int secondUsageOffset = text.indexOf("person.lname");
		assertTrue("Первое использование $MAIN:person. должно быть найдено", firstUsageOffset > "$MAIN:".length());
		assertTrue("Второе использование $MAIN:person. должно быть найдено", secondUsageOffset > firstUsageOffset);
		myFixture.configureFromExistingVirtualFile(rootAuto);
		String rootText = myFixture.getFile().getText();
		int rootPersonOffset = rootText.indexOf("$person[^getPerson[$cookie:login_emulated]]");
		assertTrue("Основное определение $person в корневом auto.p должно быть найдено", rootPersonOffset >= 0);
		myFixture.configureFromExistingVirtualFile(sourceFile);

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), sourceFile, firstUsageOffset);
		assertTrue("Соседний class-файл должен участвовать в полной autouse-видимости",
				scopeContext.getVariableSearchFiles().contains(siblingClassFile));
		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		List<ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable> allVisible =
				variableIndex.getVisibleVariables(new P3VariableScopeContext(scopeContext));
		String visiblePersonDebug = allVisible.stream()
				.filter(v -> "person".equals(v.cleanName))
				.map(v -> v.varKey + " class=" + v.className
						+ " file=" + (v.file != null ? v.file.getPath() : "null")
						+ " hashKeys=" + (v.hashKeys != null ? v.hashKeys.keySet() : null)
						+ " sourceVarKey=" + v.sourceVarKey
						+ " methodName=" + v.methodName
						+ " additive=" + v.isAdditive)
				.collect(Collectors.joining("; "));
		ru.artlebedev.parser3.index.P3VariableIndex.VisibleVariable personVariable =
				variableIndex.findVariable("MAIN:person", scopeContext.getVariableSearchFiles(), sourceFile, firstUsageOffset);
		assertNotNull("Общий resolver должен найти MAIN:person; visible=" + visiblePersonDebug, personVariable);
		assertEquals("MAIN:person должен вести к реальному source из корневого auto.p, visible=" + visiblePersonDebug,
				rootAuto, personVariable.file);
		ru.artlebedev.parser3.index.P3VariableIndex.VariableCompletionInfo personInfo =
				variableIndex.analyzeVariableCompletion(
						personVariable, scopeContext.getVariableSearchFiles(), sourceFile, firstUsageOffset);
		assertNotNull("Общий resolver должен собрать hashKeys для результата метода; visible=" + visiblePersonDebug,
				personInfo.hashKeys);
		assertTrue("MAIN:person должен показывать поле из результата корневого метода: "
						+ personInfo.hashKeys.keySet() + "; visible=" + visiblePersonDebug,
				personInfo.hashKeys.containsKey("fname"));
		assertEquals("После merge source должен оставаться в корневом auto.p, visible=" + visiblePersonDebug,
				rootAuto, personInfo.variable.file);
		assertTrue("MAIN:person должен сохранить поля из соседнего additive-source: "
						+ personInfo.hashKeys.keySet() + "; visible=" + visiblePersonDebug,
				personInfo.hashKeys.containsKey("setting"));
		ru.artlebedev.parser3.index.P3VariableIndex.VariableDefinitionLocation location =
				variableIndex.findVariableDefinitionLocation(
						"MAIN:person",
						scopeContext,
						text.lastIndexOf("$MAIN:person."));
		assertNotNull("У $MAIN:person должен быть definition location", location);
		assertEquals("Definition location должен вести в корневой auto.p, visible=" + visiblePersonDebug,
				rootAuto, location.file);
		assertEquals("Definition location должен вести к явному $person[^getPerson[]], а не к read-chain",
				rootPersonOffset, location.offset);

		assertDollarMainPersonNavigationTarget(
				firstUsageOffset,
				rootAuto,
				rootPersonOffset,
				new VirtualFile[]{autouseClassFile, siblingClassFile},
				"первому person");
		assertDollarMainPersonNavigationTarget(
				secondUsageOffset,
				rootAuto,
				rootPersonOffset,
				new VirtualFile[]{autouseClassFile, siblingClassFile},
				"второму person");
	}

	private void assertDollarMainPersonNavigationTarget(
			int usageOffset,
			VirtualFile rootAuto,
			int rootPersonOffset,
			VirtualFile[] forbiddenFiles,
			String clickDescription
	) {
		myFixture.getEditor().getCaretModel().moveToOffset(usageOffset);
		com.intellij.psi.PsiElement[] targets =
				com.intellij.codeInsight.navigation.actions.GotoDeclarationAction.findAllTargetElements(
						getProject(), myFixture.getEditor(), usageOffset);

		for (com.intellij.psi.PsiElement target : targets != null ? targets : new com.intellij.psi.PsiElement[0]) {
			VirtualFile targetFile = target.getContainingFile() != null
					? target.getContainingFile().getVirtualFile()
					: null;
			for (VirtualFile forbiddenFile : forbiddenFiles) {
				assertFalse("Навигация по " + clickDescription + " не должна вести в class-файл с additive/read-chain",
						forbiddenFile.equals(targetFile));
			}
		}
		boolean foundRootPersonDefinition = Arrays.stream(targets != null ? targets : new com.intellij.psi.PsiElement[0])
				.anyMatch(target -> target.getContainingFile() != null
						&& rootAuto.equals(target.getContainingFile().getVirtualFile())
						&& target.getTextOffset() == rootPersonOffset);
		assertTrue("Навигация по " + clickDescription + " должна вести к явному source в корневом auto.p, targets="
						+ Arrays.toString(targets),
				foundRootPersonDefinition);
	}

	public void testDollarCompletion_manualTypedDotOpensHashKeysPopup() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/auto.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/auto.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$person.");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались delayed auto-popup actions после ручного ввода $person.", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Ручной ввод должен оставить в файле $person.: " + text,
				text.contains("$person."));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После ручного ввода $person. должен автоматически открыться popup с ключами", activeLookup);
		assertTrue("Popup после ручного ввода $person. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после ручного ввода $person. должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после ручного ввода $person. должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После ручной точки не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarCompletion_typedDotWithActiveVariablePopupDoesNotAcceptPartialVariable() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/active_variable_popup_dot.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"$pers<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/active_variable_popup_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После $pers должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement personElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "person.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать person.", personElement);
		((LookupImpl) variableLookup).setCurrentItem(personElement);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались delayed auto-popup actions после точки в активном popup", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Ручная точка в активном popup не должна подтверждать частичный $pers: " + text,
				text.contains("$pers."));
		assertFalse("Ручная точка в активном popup не должна вставлять выбранный $person: " + text,
				text.contains("$person."));
	}

	public void testDollarCompletion_continueTypingVariableNameThenDotOpensHashKeysPopup() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/continue_typing_variable_dot.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/continue_typing_variable_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$per");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup переменных после ручного ввода $per", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

			myFixture.type("son.");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после допечатки son.", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Допечатка son. после $per должна оставить в файле $person.: " + text,
				text.contains("$person."));
		assertFalse("Допечатка son. после $per не должна дублировать точку: " + text,
				text.contains("$person.."));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После допечатки son. должен автоматически открыться popup с ключами", activeLookup);
		assertTrue("Popup после допечатки son. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после допечатки son. должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после допечатки son. должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После допечатки son. не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarCompletion_continueExistingVariableNameThenDotOpensHashKeysPopup() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/continue_existing_variable_dot.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"$per<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/continue_existing_variable_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("son.");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после допечатки существующего $per до $person.", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Допечатка существующего $per должна оставить в файле $person.: " + text,
				text.contains("$person."));
		assertFalse("Допечатка существующего $per не должна дублировать точку: " + text,
				text.contains("$person.."));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После допечатки существующего $per должен автоматически открыться popup с ключами", activeLookup);
		assertTrue("Popup после допечатки существующего $per должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после допечатки существующего $per должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после допечатки существующего $per должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После допечатки существующего $per не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarCompletion_continueExistingVariableNameInModuleAutoThenDotOpensHashKeysPopup() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@USE\n" +
						"search.p\n" +
						"\n" +
						"@auto[]\n" +
						"$person[^getPerson[]]\n");
		createParser3FileInDir("www/search.p",
				"@getPerson[]\n" +
						"$result[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$result.fields.remote[test_value]\n" +
						"^result\n");

		createParser3FileInDir("www/_mod/auto.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"$per<caret>\n" +
						"$person.subgroups[^hash::create[]]\n" +
						"\n" +
						"@get_rights[person]\n" +
						"^if(!$person){$person[$MAIN:person]}\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/auto.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("son.");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после допечатки $per в модульном auto.p", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Допечатка существующего $per в модульном auto.p должна оставить в файле $person.: " + text,
				text.contains("$person."));
		assertFalse("Допечатка существующего $per в модульном auto.p не должна дублировать точку: " + text,
				text.contains("$person.."));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После допечатки существующего $per в модульном auto.p должен автоматически открыться popup с ключами", activeLookup);
		assertTrue("Popup после допечатки существующего $per в модульном auto.p должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после допечатки существующего $per в модульном auto.p должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после допечатки существующего $per в модульном auto.p должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После допечатки существующего $per в модульном auto.p не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarCompletion_typedDotAfterExactVariableWithActiveRootPopupHidesRootPopup() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/active_exact_variable_popup_dot.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"$person<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/active_exact_variable_popup_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После $person должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement personElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "person.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать person.", personElement);
		((LookupImpl) variableLookup).setCurrentItem(personElement);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после точки при точном $person и активном root-popup", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Точка при точном root-popup должна оставить в файле $person.: " + text,
				text.contains("$person."));
		assertFalse("Точка при точном root-popup не должна дублировать точку: " + text,
				text.contains("$person.."));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После точки при точном root-popup должен открыться popup с ключами", activeLookup);
		assertTrue("Popup после $person. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после $person. должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после $person. должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После точки не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarCompletion_bareDollarDotDoesNotInsertSelfFromActivePopup() {
		configureParser3TextFile("test_bare_dollar_dot_does_not_insert_self.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.xxx[]\n" +
						"\t$<caret>\n" +
						"]\n");

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После голого $ должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement selfElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "self.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать self.", selfElement);
		((LookupImpl) variableLookup).setCurrentItem(selfElement);

		myFixture.type(".");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Точка после голого $ должна остаться ручным вводом $.: " + text,
				text.contains("\t$.\n"));
		assertFalse("Точка после голого $ не должна выбирать $self: " + text,
				text.contains("$self"));
	}

	public void testDollarCompletion_spaceWithActiveVariablePopupKeepsManualInput() {
		configureParser3TextFile("test_space_with_active_variable_popup_keeps_manual_input.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.id[]\n" +
						"]\n" +
						"^if(def $da<caret>)\n");

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После $da должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement dataElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "data.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать data.", dataElement);
		((LookupImpl) variableLookup).setCurrentItem(dataElement);

		myFixture.type(" ");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Пробел при активном popup должен остаться ручным вводом после $da: " + text,
				text.contains("^if(def $da )"));
		assertFalse("Пробел при активном popup не должен выбирать $data: " + text,
				text.contains("^if(def $data"));
		assertNull("После ручного пробела popup должен закрыться",
				LookupManager.getActiveLookup(myFixture.getEditor()));
	}

	public void testDollarCompletion_semicolonWithActiveVariablePopupKeepsManualInput() {
		configureParser3TextFile("test_semicolon_with_active_variable_popup_keeps_manual_input.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.id[]\n" +
						"]\n" +
						"^if(def $da<caret>)\n");

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После $da должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement dataElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "data.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать data.", dataElement);
		((LookupImpl) variableLookup).setCurrentItem(dataElement);

		myFixture.type(";");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Точка с запятой при активном popup должна остаться ручным вводом после $da: " + text,
				text.contains("^if(def $da;)"));
		assertFalse("Точка с запятой при активном popup не должна выбирать $data: " + text,
				text.contains("^if(def $data"));
		assertNull("После ручной точки с запятой popup должен закрыться",
				LookupManager.getActiveLookup(myFixture.getEditor()));
	}

	public void testPluginRegistersEditorTabIndentHandlersButNotLookupReplaceHandler() throws Exception {
		String pluginXml = new String(
				Files.readAllBytes(Paths.get("src/main/resources/META-INF/plugin.xml")),
				StandardCharsets.UTF_8
		);

		assertTrue("Плагин должен подключать штатный Parser3-отступ по Tab как в v0.7.39",
				pluginXml.contains("EditorIndentSelection"));
		assertTrue("Плагин должен подключать штатный Parser3-отступ по Shift+Tab как в v0.7.39",
				pluginXml.contains("EditorUnindentSelection"));
		assertTrue("Плагин должен регистрировать Parser3IndentHandler",
				pluginXml.contains("Parser3IndentHandler"));
		assertTrue("Плагин должен регистрировать Parser3UnindentHandler",
				pluginXml.contains("Parser3UnindentHandler"));
		assertFalse("Плагин не должен перехватывать Tab в lookup popup",
				pluginXml.contains("EditorChooseLookupItemReplace"));
		assertFalse("Плагин не должен регистрировать Parser3LookupReplaceHandler",
				pluginXml.contains("Parser3LookupReplaceHandler"));
	}

	public void testDollarCompletion_tabUsesStandardLookupReplaceAction() {
		configureParser3TextFile("test_tab_uses_standard_lookup_replace.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.xxx[]\n" +
						"\t$<caret>\n" +
						"]\n");

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После голого $ должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement selfElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "self.".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать self.", selfElement);
		((LookupImpl) variableLookup).setCurrentItem(selfElement);

		myFixture.performEditorAction(IdeActions.ACTION_CHOOSE_LOOKUP_ITEM_REPLACE);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Стандартный lookup replace не должен удалить начало файла: " + text,
				text.contains("@main[]\n"));
		assertTrue("Стандартный lookup replace не должен удалить соседний hash key: " + text,
				text.contains("\t$.xxx[]\n"));
		assertTrue("Tab в активном popup теперь должен идти через штатный lookup replace: " + text,
				text.contains("\t$self."));
		assertNull("После штатного lookup replace popup должен закрыться",
				LookupManager.getActiveLookup(myFixture.getEditor()));
	}

	public void testEditorTabWorksWithoutCompletionPopup() {
		configureParser3TextFile("test_editor_tab_without_popup.p",
				"@main[]\n" +
						"<caret>$value[test]\n");
		assertNull("Перед обычным Tab popup не должен быть открыт", LookupManager.getActiveLookup(myFixture.getEditor()));

		myFixture.performEditorAction(IdeActions.ACTION_EDITOR_TAB);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		String text = myFixture.getEditor().getDocument().getText();
		assertTrue("Обычный Tab без popup должен вставлять табуляцию/отступ: " + text,
				text.contains("\n\t$value[test]"));
	}

	public void testDollarCompletion_typedDotWithWrongCurrentItemKeepsTypedVariable() throws Throwable {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$personName[test_value]\n" +
						"$person[\n" +
						"\t$.login[test_user]\n" +
						"\t$.fields[^hash::create[]]\n" +
						"]\n" +
						"$person.fields.remote[test_value]\n");

		createParser3FileInDir("www/_mod/active_variable_popup_wrong_item_dot.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.personName[$MAIN:personName]\n" +
						"$self.person[$MAIN:person]\n" +
						"\n" +
						"@create[]\n" +
						"$person<caret>\n");
		VirtualFile vf = myFixture.findFileInTempDir("www/_mod/active_variable_popup_wrong_item_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		Lookup variableLookup = myFixture.getLookup();
		assertNotNull("После $person должен открыться popup переменных", variableLookup);
		assertTrue("Popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
		LookupElement personNameElement = Arrays.stream(myFixture.getLookupElements())
				.filter(e -> "personName".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Popup переменных должен содержать соседнюю переменную personName", personNameElement);
		((LookupImpl) variableLookup).setCurrentItem(personNameElement);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после точки при неверном текущем пункте lookup", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Точка в активном popup должна оставить вручную набранный $person.: " + text,
				text.contains("$person."));
		assertFalse("Точка в активном popup не должна выбирать соседнюю переменную: " + text,
				text.contains("$personName"));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После точки при неверном текущем пункте lookup должен открыться popup с ключами", activeLookup);
		assertTrue("Popup после $person. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после $person. должен содержать login, есть: " + names,
				names.contains("login"));
		assertTrue("Popup после $person. должен содержать fields., есть: " + names,
				names.contains("fields."));
		assertFalse("После точки не должен оставаться popup корневой переменной person.: " + names,
				names.contains("person."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarHashKeyDotExplicitCompletionInsideMethodArgumentsRanksUserTemplatesLast() {
		String base =
				"@main[]\n" +
						"$data[\n" +
						"\t$.x[]\n" +
						"\t$.y[]\n" +
						"]\n";

		String[][] cases = {
				{"square", "^render[$data.<caret>]"},
				{"square_nested", "^render[^wrap[$data.<caret>]]"},
				{"round", "^if($data.<caret>){}"},
				{"round_nested", "^if(^check[$data.<caret>]){}"},
				{"curly", "^render{$data.<caret>}"},
				{"mixed_brackets", "^render[^wrap($data.<caret>)]"}
		};

		for (String[] completionCase : cases) {
			List<String> completions = getCompletions(
					"hash_key_dot_user_templates_last_" + completionCase[0] + ".p",
					base + completionCase[1] + "\n"
			);
			assertHashKeyDotCompletionWithUserTemplates(completionCase[0], completions);
		}
	}

	public void testDollarHashKeyDotExplicitCompletionAfterTypedPrefixHidesUserTemplates() {
		withUserTemplates(createDotUserTemplates(), () -> {
			List<String> completions = getCompletions(
					"hash_key_dot_explicit_typed_prefix_hides_user_templates.p",
					"@main[]\n" +
							"$person[\n" +
							"\t$.fields[]\n" +
							"\t$.filter[]\n" +
							"]\n" +
							"$person.fie<caret>\n"
			);

			assertRealKeysWithoutDotTemplates(
					"Explicit completion после $person.fie",
					completions,
					List.of("fields"),
					List.of("foreach[]", "mail:send[]"));
		});
	}

	public void testDollarHashKeyDotResolveCacheInvalidatesWhenCurrentPrefixChanges() {
		configureParser3TextFile(
				"hash_key_dot_resolve_cache_invalidates_prefix_change.p",
				"@main[]\n" +
						"$person[\n" +
						"\t$.fields[]\n" +
						"]\n" +
						"$person.<caret>\n"
		);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] firstElements = myFixture.getLookupElements();
		assertNotNull("Первый completion должен показать ключи хеша", firstElements);
		List<String> firstNames = Arrays.stream(firstElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Первый completion должен содержать fields, есть: " + firstNames,
				firstNames.contains("fields"));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (activeLookup != null) {
			assertTrue("Активный popup должен быть LookupImpl", activeLookup instanceof LookupImpl);
			((LookupImpl) activeLookup).hideLookup(false);
		}
		int caretOffset = myFixture.getEditor().getCaretModel().getOffset();

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document = myFixture.getEditor().getDocument();
			int start = document.getText().indexOf("$.fields");
			assertTrue("Fixture должен содержать $.fields", start >= 0);
			document.replaceString(start, start + "$.fields".length(), "$.filter");
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] secondElements = myFixture.getLookupElements();
		assertNotNull("Повторный completion должен показать ключи хеша", secondElements);
		List<String> secondNames = Arrays.stream(secondElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После изменения определения должен появиться filter, есть: " + secondNames,
				secondNames.contains("filter"));
		assertFalse("После изменения определения не должен остаться fields из старого кеша, есть: " + secondNames,
				secondNames.contains("fields"));
	}

	public void testDollarHashKeyDotExternalResolveCacheInvalidatesWhenExternalFileChanges() {
		VirtualFile externalFile = createParser3FileInDir(
				"hash_key_dot_external_cache/www/person_lib.p",
				"$person[\n" +
						"\t$.fields[]\n" +
						"]\n"
		);
		configureParser3TextFile(
				"hash_key_dot_external_cache/www/page.p",
				"@main[]\n" +
						"^use[person_lib.p]\n" +
						"$person.<caret>\n"
		);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] firstElements = myFixture.getLookupElements();
		assertNotNull("Первый completion должен показать внешние ключи хеша", firstElements);
		List<String> firstNames = Arrays.stream(firstElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Первый completion должен содержать fields из внешнего файла, есть: " + firstNames,
				firstNames.contains("fields"));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (activeLookup != null) {
			assertTrue("Активный popup должен быть LookupImpl", activeLookup instanceof LookupImpl);
			((LookupImpl) activeLookup).hideLookup(false);
		}
		int caretOffset = myFixture.getEditor().getCaretModel().getOffset();

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(externalFile);
			assertNotNull("Должен существовать document внешнего Parser3-файла", document);
			int start = document.getText().indexOf("$.fields");
			assertTrue("Внешний fixture должен содержать $.fields", start >= 0);
			document.replaceString(start, start + "$.fields".length(), "$.filter");
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		com.intellij.openapi.project.DumbService.getInstance(getProject()).waitForSmartMode();
		myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] secondElements = myFixture.getLookupElements();
		assertNotNull("Повторный completion должен показать внешние ключи хеша", secondElements);
		List<String> secondNames = Arrays.stream(secondElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После изменения внешнего файла должен появиться filter, есть: " + secondNames,
				secondNames.contains("filter"));
		assertFalse("После изменения внешнего файла не должен остаться fields из старого кеша, есть: " + secondNames,
				secondNames.contains("fields"));
	}

	public void testDollarHashKeyDotReusesVisibleSnapshotForNextExternalVariable() {
		createParser3FileInDir(
				"hash_key_dot_snapshot_reuse/www/person_lib.p",
				"$person[\n" +
						"\t$.fields[]\n" +
						"]\n" +
						"$personAdmin[\n" +
						"\t$.permissions[]\n" +
						"]\n"
		);
		configureParser3TextFile(
				"hash_key_dot_snapshot_reuse/www/page.p",
				"@main[]\n" +
						"^use[person_lib.p]\n" +
						"$person.<caret>\n"
		);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] firstElements = myFixture.getLookupElements();
		assertNotNull("Первый completion должен показать ключи первого внешнего хеша", firstElements);
		List<String> firstNames = Arrays.stream(firstElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Первый completion должен содержать fields из внешнего файла, есть: " + firstNames,
				firstNames.contains("fields"));

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		if (activeLookup != null) {
			assertTrue("Активный popup должен быть LookupImpl", activeLookup instanceof LookupImpl);
			((LookupImpl) activeLookup).hideLookup(false);
		}

		com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
			com.intellij.openapi.editor.Document document = myFixture.getEditor().getDocument();
			int start = document.getText().indexOf("$person.");
			assertTrue("Fixture должен содержать $person.", start >= 0);
			document.replaceString(start, start + "$person.".length(), "$personAdmin.");
			myFixture.getEditor().getCaretModel().moveToOffset(start + "$personAdmin.".length());
		});
		com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] secondElements = myFixture.getLookupElements();
		assertNotNull("Повторный completion должен показать ключи второго внешнего хеша", secondElements);
		List<String> secondNames = Arrays.stream(secondElements)
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("После смены имени переменной должен появиться permissions, есть: " + secondNames,
				secondNames.contains("permissions"));
		assertFalse("Ключи первого хеша не должны протекать во второй popup, есть: " + secondNames,
				secondNames.contains("fields"));
	}

	public void testDollarHashKeyDotAutoPopupInsideMethodArgumentShowsDotUserTemplatesLast() throws Throwable {
		configureParser3TextFile("hash_key_dot_auto_dot_user_templates_last.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.x[]\n" +
						"\t$.y[]\n" +
						"]\n" +
						"^render[$data<caret>]\n");

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type(".");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup ключей после ручного ввода точки внутри аргумента метода", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После $data. внутри аргумента метода должен открыться popup с ключами", activeLookup);
		assertTrue("Popup после $data. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertHashKeyDotAutoCompletionWithDotUserTemplates("autopopup", names);
	}

	public void testDollarHashKeyDotDelayedAutoPopupHidesDotUserTemplatesAfterTypedPrefix() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			configureParser3TextFile("hash_key_dot_delayed_prefix_filters_templates.p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"\t$.name[]\n" +
							"]\n" +
							"$data<caret>\n");

			TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
				myFixture.type(".id");
				com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
				try {
					AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
				} catch (java.util.concurrent.TimeoutException e) {
					throw new AssertionError("Не дождались delayed popup после быстрого ввода $data.id", e);
				}
				com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			});

			Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
			assertNotNull("После быстрого ввода $data.id должен открыться popup с ключом id", activeLookup);
			assertTrue("Popup после $data.id должен быть LookupImpl", activeLookup instanceof LookupImpl);
			waitForDefaultLookupSelection((LookupImpl) activeLookup);
			List<String> names = activeLookup.getItems().stream()
					.map(LookupElement::getLookupString)
					.collect(Collectors.toList());
			assertTrue("Delayed popup после $data.id должен содержать ключ id, есть: " + names,
					names.contains("id"));
			assertRealKeysWithoutDotTemplates(
					"Delayed popup после $data.id",
					names,
					List.of("id"),
					List.of("foreach[]", "mail:send[]"));
			LookupElement selected = activeLookup.getCurrentItem();
			assertNotNull("После delayed popup первый пункт должен быть выбран", selected);
			assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
		});
	}

	public void testDollarHashKeyDotDelayedAutoPopupHidesDotUserTemplatesForLongPrefix() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			configureParser3TextFile("hash_key_dot_delayed_long_prefix_hides_templates.p",
					"@main[]\n" +
							"$person[\n" +
							"\t$.fields[]\n" +
							"\t$.filter[]\n" +
							"]\n" +
							"$person<caret>\n");

			TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
				myFixture.type(".fie");
				com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
				try {
					AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
				} catch (java.util.concurrent.TimeoutException e) {
					throw new AssertionError("Не дождались delayed popup после быстрого ввода $person.fie", e);
				}
				com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			});

			Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
			assertNotNull("После быстрого ввода $person.fie должен открыться popup с ключом fields", activeLookup);
			assertTrue("Popup после $person.fie должен быть LookupImpl", activeLookup instanceof LookupImpl);
			waitForDefaultLookupSelection((LookupImpl) activeLookup);
			List<String> names = activeLookup.getItems().stream()
					.map(LookupElement::getLookupString)
					.collect(Collectors.toList());
			assertRealKeysWithoutDotTemplates(
					"Delayed popup после $person.fie",
					names,
					List.of("fields"),
					List.of("foreach[]", "mail:send[]"));
			LookupElement selected = activeLookup.getCurrentItem();
			assertNotNull("После delayed popup $person.fie первый пункт должен быть выбран", selected);
			assertEquals("После $person.fie выбранным должен быть fields", "fields", selected.getLookupString());
		});
	}

	public void testDollarVariableAutoPopupInsideIfArgumentAfterPlainText() throws Throwable {
		configureParser3TextFile("if_argument_dollar_variable_autopopup.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.xxx[]\n" +
						"\t$.yyy[]\n" +
						"]\n" +
						"^if(def <caret>)\n");

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$da");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup переменных после $da внутри ^if(def ...)", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После $da внутри ^if(def ...) должен открыться popup переменных", activeLookup);
		assertTrue("Popup после $da должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после $da должен содержать переменную data, есть: " + names,
				names.contains("data."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testDollarVariableFastTypedTerminatorsDoNotAcceptRootPopup() throws Throwable {
		String[][] cases = {
				{"space", " ", "$da "},
				{"square", "]", "$da]"},
				{"round", ")", "$da)"}
		};

		for (String[] completionCase : cases) {
			configureParser3TextFile("dollar_variable_terminator_no_lookup_accept_" + completionCase[0] + ".p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"]\n" +
							"<caret>\n");

			typeWithAutoPopup("$da" + completionCase[1],
					"Не дождались delayed actions после быстрого ввода $da" + completionCase[1]);

			String text = myFixture.getEditor().getDocument().getText();
			assertTrue("Быстрый ввод должен оставить ручной текст " + completionCase[2] + ": " + text,
					text.contains(completionCase[2]));
			assertFalse("Терминатор не должен выбирать root-переменную data.: " + text,
					text.contains("$data."));
			assertNoActiveLookup("После терминатора " + completionCase[1] + " не должен оставаться поздний popup");
		}
	}

	public void testDollarHashKeyDotSemicolonDoesNotInsertDotUserTemplateFromActivePopup() {
		Parser3UserTemplate foreachTemplate = createUserTemplate(
				"foreach",
				"Перебор элементов массива или хеша",
				".foreach[key;value]{\n\t<CURSOR>\n}"
		);

		withUserTemplates(List.of(foreachTemplate), () -> {
			configureParser3TextFile("hash_key_dot_semicolon_hides_lookup.p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.x[]\n" +
							"\t$.y[]\n" +
							"]\n" +
							"$data.<caret>\n");

			myFixture.complete(CompletionType.BASIC);
			LookupElement[] elements = myFixture.getLookupElements();
			assertNotNull("После $data. должен быть активный popup", elements);
			LookupElement foreach = Arrays.stream(elements)
					.filter(e -> "foreach[]".equals(e.getLookupString()))
					.findFirst()
					.orElse(null);
			assertNotNull("В popup должен быть dot-шаблон .foreach[]", foreach);
			myFixture.getLookup().setCurrentItem(foreach);

			myFixture.type(";");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

			String text = myFixture.getEditor().getDocument().getText();
			assertTrue("Символ ; должен быть напечатан как обычный текст: " + text,
					text.contains("$data.;"));
			assertFalse("Символ ; не должен выбирать dot-шаблон .foreach[]: " + text,
					text.contains("$data.foreach"));
		});
	}

	public void testDollarMainCompletion_usesParentAutoShapeWithoutLocalParamLeak() {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("cgi/auto.p",
				"@auto[]\n" +
						"$config[^hash::create[]]\n" +
						"$MAIN:user.itemFlag\n");
		setMainAuto("cgi/auto.p");
		replaceParser3FileInDir("www/auto.p",
				"@USE\n" +
						"search.p\n" +
						"\n" +
						"@auto[]\n" +
						"$user[^getUser[]]\n" +
						"\n" +
						"@getUser[][locals]\n" +
						"$local[^get_users[\n" +
						"\t$.itemFlag(true)\n" +
						"]]\n" +
						"$local[^local.at[first]]\n" +
						"$local.itemFlag(true)\n" +
						"$result[$local]\n");
		replaceParser3FileInDir("www/search.p",
				"@get_users[settings][locals]\n" +
						"$result[^hash::sql{SELECT user_id, login FROM users}]\n" +
						"\n" +
						"@search[settings]\n" +
						"$result[\n" +
						"\t$.itemFlag[$MAIN:user.itemFlag]\n" +
						"]\n");

		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$MAIN:user.<caret> -- здесь нужен только обезличенный ключ itemFlag\n" +
						"\n" +
						"@get_rights[user]\n" +
						"^if(!$user){$user[$MAIN:user]}\n" +
						"\n" +
						"$user.groups[^hash::create[]]\n";
		List<String> completions = getCompletions("www/_mod/auto.p", content);

		assertTrue("$MAIN:user. должен показывать ключ из parent auto/search, есть: " + completions,
				completions.contains("itemFlag"));
		assertFalse("$MAIN:user. не должен подтягивать SQL-поля результата parent auto, есть: " + completions,
				completions.contains("login"));
		assertFalse("$MAIN:user. не должен подтягивать ключ локального параметра нижнего метода, есть: " + completions,
				completions.contains("groups"));
	}

	public void testDollarMainCompletion_doesNotUseSyntheticReadChainWhenExplicitMainShapeExists() {
		try {
			setDocumentRoot("synthetic_main_shape/www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("synthetic_main_shape/www/auto.p",
				"@USE\n" +
						"search.p\n" +
						"\n" +
						"@auto[]\n" +
						"$user[^hash::create[]]\n" +
						"$user.login[test_user]\n");
		setMainAuto("synthetic_main_shape/www/auto.p");
		replaceParser3FileInDir("synthetic_main_shape/www/search.p",
				"@search[]\n" +
						"$result[\n" +
						"\t$.itemFlag($MAIN:user.itemFlag)\n" +
						"]\n");

		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$MAIN:user.<caret>\n";
		List<String> completions = getCompletions("synthetic_main_shape/www/_mod/auto.p", content);

		assertTrue("$MAIN:user. должен брать реальные ключи из parent auto, есть: " + completions,
				completions.contains("login"));
		assertFalse("$MAIN:user. не должен брать synthetic read-chain из $.itemFlag($MAIN:user.itemFlag), есть: " + completions,
				completions.contains("itemFlag"));
	}

	public void testDollarCompletion_plainClassReadUsesSelfShapeNotMainShapeWithLocals() {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$user[\n" +
						"\t$.mainOnly[test]\n" +
						"]\n");

		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.user[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"\t$.roles[^hash::create[]]\n" +
						"]\n" +
						"\n" +
						"@create[]\n" +
						"$user.login\n" +
						"$user.<caret>\n";
		List<String> completions = getCompletions("www/_mod/auto.p", content);

		assertTrue("Голый $user внутри класса должен читать $self.user и видеть email, есть: " + completions,
				completions.contains("email"));
		assertTrue("Голый $user внутри класса должен читать $self.user и видеть roles, есть: " + completions,
				completions.contains("roles"));
		assertFalse("Голый $user внутри класса не должен брать MAIN-only ключи, есть: " + completions,
				completions.contains("mainOnly"));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarCompletion_repeatedReadOnlyLocalChainKeepsMainHashShape() {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$user[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"\t$.settings[$.enabled(true)]\n" +
						"]\n");

		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@auto[]\n" +
						"$self.user[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"\t$.settings[$.enabled(true)]\n" +
						"]\n" +
						"\n" +
						"@create[]\n" +
						"$user.login\n" +
						"$user.login\n" +
						"$user.<caret>\n";
		List<String> completions = getCompletions("www/_mod/auto.p", content);

		assertTrue("Повторный read-only $user.login не должен оставлять только login, есть: " + completions,
				completions.contains("email"));
		assertTrue("Повторный read-only $user.login должен сохранить settings, есть: " + completions,
				completions.contains("settings."));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarCompletion_sourceCopyThenReadOnlyChainKeepsCopiedMainHashShape() {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$user[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"\t$.rights[$.read(true)]\n" +
						"]\n");

		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@getRights[user]\n" +
						"^if(!$user){$user[$MAIN:user]}\n" +
						"$user.login\n" +
						"$user.groups[^hash::create[]]\n" +
						"$user.<caret>\n";
		List<String> completions = getCompletions("www/_mod/auto.p", content);

		assertTrue("Source-copy $user[$MAIN:user] должен сохранить email после read-only ключа, есть: " + completions,
				completions.contains("email"));
		assertTrue("Source-copy $user[$MAIN:user] должен сохранить rights после read-only ключа, есть: " + completions,
				completions.contains("rights."));
		assertTrue("Локальная additive-запись должна добавиться поверх source-copy, есть: " + completions,
				completions.contains("groups"));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarCompletion_selfHashReadOnlyChainDoesNotNarrowExplicitSelfShape() {
		String content =
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[\n" +
						"\t$.login[test_user]\n" +
						"\t$.email[test@example.com]\n" +
						"\t$.rights[$.read(true)]\n" +
						"]\n" +
						"$self.user.login\n" +
						"$self.user.<caret>\n";
		List<String> completions = getCompletions("self_hash_read_only_chain_keeps_shape.p", content);

		assertTrue("$self.user.login не должен сужать явный $self.user до login, есть: " + completions,
				completions.contains("email"));
		assertTrue("$self.user.login должен сохранить rights, есть: " + completions,
				completions.contains("rights."));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarCompletion_tableColumnReadOnlyChainDoesNotNarrowTableShape() {
		String content =
				"@main[]\n" +
						"# на основе parser3/tests/012.html: чтение table column не меняет table shape\n" +
						"$items[^table::create{user_id\tlogin\temail\n1\ttest_user\ttest@example.com}]\n" +
						"$items.login\n" +
						"$items.<caret>\n";
		List<String> completions = getCompletions("table_column_read_only_chain_keeps_shape.p", content);

		assertTrue("Read-only $items.login не должен удалить колонку email, есть: " + completions,
				completions.contains("email"));
		assertTrue("Read-only $items.login не должен удалить колонку user_id, есть: " + completions,
				completions.contains("user_id"));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarSelfCompletion_usesClassShapeFromOtherFileWithoutLocalParamLeak() {
		try {
			setDocumentRoot("www");
		} catch (java.io.IOException e) {
			throw new AssertionError("Не удалось настроить document_root для обезличенного fixture", e);
		}
		replaceParser3FileInDir("www/classes/TestModuleShape.p",
				"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self.user.itemFlag(true)\n" +
						"$user[^hash::sql{SELECT user_id, login FROM users}]\n" +
						"$user.login[test_user]\n");
		replaceParser3FileInDir("www/classes/OtherModuleShape.p",
				"@CLASS\n" +
						"OtherModule\n" +
						"\n" +
						"@create[]\n" +
						"$self.user.foreignFlag(true)\n");

		String content =
				"@USE\n" +
						"../classes/TestModuleShape.p\n" +
						"../classes/OtherModuleShape.p\n" +
						"\n" +
						"@CLASS\n" +
						"TestModule\n" +
						"\n" +
						"@OPTIONS\n" +
						"locals\n" +
						"\n" +
						"@create[]\n" +
						"$self.user.<caret> -- здесь нужен только обезличенный class key itemFlag\n" +
						"\n" +
						"@get_rights[user]\n" +
						"^if(!$user){$user[$self.user]}\n" +
						"$user.groups[^hash::create[]]\n";
		List<String> completions = getCompletions("www/_mod/auto.p", content);

		assertTrue("$self.user. должен показывать ключ из того же класса другого файла, есть: " + completions,
				completions.contains("itemFlag"));
		assertFalse("$self.user. не должен подтягивать SQL-поля простой $user из другого файла, есть: " + completions,
				completions.contains("login"));
		assertFalse("$self.user. не должен подтягивать ключ локального параметра нижнего метода, есть: " + completions,
				completions.contains("groups"));
		assertFalse("$self.user. не должен подтягивать ключ self.user из другого класса, есть: " + completions,
				completions.contains("foreignFlag"));
	}

	private static void waitForFocusedLookup(@NotNull LookupImpl lookup) {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			if (lookup.getLookupFocusDegree() == LookupFocusDegree.FOCUSED) {
				return;
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание focused-состояния lookup", e);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
	}

	private static void waitForDefaultLookupSelection(@NotNull LookupImpl lookup) {
		for (int i = 0; i < 30; i++) {
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			if (lookup.getCurrentItem() != null
					&& lookup.getSelectedIndex() == 0
					&& lookup.getLookupFocusDegree() == LookupFocusDegree.FOCUSED) {
				return;
			}
			try {
				Thread.sleep(30);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Прервали ожидание выбора первого пункта lookup", e);
			}
		}
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
	}

	public void testDollarCompletion_infersReadChainFromBraceVariableInCallArgs() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс brace variable в call args\n" +
						"^call[a=$item.x.name&b=${item.x.var}]\n" +
						"$item.x.<caret>\n";
		List<String> completions = getCompletions("read_chain_brace_var_in_call_args.p", content);

		assertTrue("После ${item.x.var} должен появиться completion 'var', есть: " + completions,
				completions.contains("var"));
	}

	public void testDollarCompletion_infersBracketHashKeyFromReadChainUsage() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс bracket hash key из read-chain\n" +
						"$item.[data x].var[x]\n" +
						"$item.<caret>\n";
		List<String> completions = getCompletions("read_chain_bracket_hash_key.p", content);

		assertTrue("После чтения $item.[data x].var[x] должен появиться completion '[data x].', есть: " + completions,
				completions.contains("[data x]."));
	}

	public void testDollarCompletion_resolvesBracketHashKeyChain() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс resolve bracket hash key chain\n" +
						"$str[$item.[data x].var]\n" +
						"$item.[data x].<caret>\n";
		List<String> completions = getCompletions("read_chain_bracket_hash_key_resolve.p", content);

		assertTrue("После чтения $item.[data x].var должен появиться completion 'var', есть: " + completions,
				completions.contains("var"));
	}

	public void testDollarCompletion_doesNotLeakIncompleteBracketHashKeySegmentAtEof() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс недописанного bracket hash key на EOF\n" +
						"$str[$item.[data x].varx]\n" +
						"$item.[data x].v<caret>\n";
		List<String> completions = getCompletions("read_chain_bracket_hash_key_incomplete_eof.p", content);

		assertTrue("Ключ из предыдущего чтения должен оставаться в completion, есть: " + completions,
				completions.contains("varx"));
		assertFalse("Недописанный сегмент на последней строке не должен попадать в completion сам на себя: " + completions,
				completions.contains("v"));
	}

	public void testDollarCompletion_hidesOnlyCurrentWeakExactPrefix() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс hide current weak exact prefix\n" +
						"$item.data.var[x]\n" +
						"$item.data.va<caret>\n";
		List<String> completions = getCompletions("weak_exact_prefix_hidden.p", content);

		assertTrue("Доказанный key 'var' должен оставаться в completion, есть: " + completions,
				completions.contains("var"));
		assertFalse("Текущий недописанный слабый key 'va' не должен показываться сам на себя: " + completions,
				completions.contains("va"));
	}

	public void testDollarCompletion_doesNotSynthesizeCurrentSegmentForShorterPrefix() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс без синтеза текущего segment на shorter prefix\n" +
						"$item.data.var[x]\n" +
						"$item.data.v<caret>a\n";
		List<String> completions = getCompletions("weak_shorter_prefix_visible.p", content);

		assertTrue("Доказанный key 'var' должен оставаться в completion, есть: " + completions,
				completions.contains("var"));
		assertFalse("Текущий недописанный слабый key 'va' не должен показываться на shorter prefix: " + completions,
				completions.contains("va"));
	}

	public void testDollarCompletion_showsExactPrefixWhenProvenElsewhereInFile() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс exact prefix proven elsewhere\n" +
						"$str[param=$item.data.va]\n" +
						"$item.data.va<caret>\n";
		List<String> completions = getCompletions("weak_exact_prefix_proven_elsewhere.p", content);

		assertTrue("Если key 'va' уже доказан в другом завершённом месте файла, он должен показываться: " + completions,
				completions.contains("va"));
	}

	public void testDollarCompletion_keepsSiblingBranchWhenOtherWeakBranchExists() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс sibling branch with weak branch\n" +
						"$str[str=${item.[data x].varx}]\n" +
						"$item.[data x].v\n" +
						"\n" +
						"$item.data.var[x]\n" +
						"$item.data.va<caret>\n";
		List<String> completions = getCompletions("weak_sibling_branch_preserved.p", content);

		assertTrue("Доказанный sibling key 'var' не должен теряться из-за другой weak-ветки того же root: " + completions,
				completions.contains("var"));
		assertFalse("Текущий недописанный слабый key 'va' не должен показываться сам на себя: " + completions,
				completions.contains("va"));
	}

	public void testDollarCompletion_keepsSiblingBranchInResolvedChain() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс resolved sibling branch\n" +
						"$str[str=${item.[data x].varx}]\n" +
						"$item.[data x].v\n" +
						"\n" +
						"$item.data.var[x]\n" +
						"$item.data.va<caret>\n";
		createParser3FileInDir("www/weak_sibling_branch_resolve_chain.p", content);

		VirtualFile vf = myFixture.findFileInTempDir("www/weak_sibling_branch_resolve_chain.p");
		assertNotNull("Файл теста должен быть создан", vf);

		java.util.List<VirtualFile> visibleFiles =
				ru.artlebedev.parser3.visibility.P3VisibilityService.getInstance(getProject()).getVisibleFiles(vf);
		ru.artlebedev.parser3.index.P3VariableIndex variableIndex =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject());
		int cursorOffset = content.indexOf("$item.data.va<caret>") + "$item.data.va".length();

		ru.artlebedev.parser3.index.P3VariableIndex.ChainResolveInfo chainInfo =
				variableIndex.resolveEffectiveChain("item.data", visibleFiles, vf, cursorOffset);

		assertNotNull("Цепочка item.data должна успешно резолвиться", chainInfo);
		assertNotNull("У цепочки item.data должны быть hashKeys", chainInfo.hashKeys);
		assertTrue("Ключ var должен оставаться в resolved chain несмотря на другую weak-ветку: " + chainInfo.hashKeys.keySet(),
				chainInfo.hashKeys.containsKey("var"));
	}

	public void testDollarCompletion_keepsSiblingBranchInParsedFileData() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс parsed file data sibling branch\n" +
						"$str[str=${item.[data x].varx}]\n" +
						"$item.[data x].v\n" +
						"\n" +
						"$item.data.var[x]\n" +
						"$item.data.va\n";

		java.util.Map<String, java.util.List<ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord>> fileData =
				ru.artlebedev.parser3.index.P3VariableFileIndex.parseVariablesFromText(content);

		java.util.List<ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord> itemInfos = fileData.get("item");
		assertNotNull("Для переменной item должны быть записи в сыром fileData", itemInfos);

		java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> merged = new java.util.LinkedHashMap<>();
		for (ru.artlebedev.parser3.index.P3VariableFileIndex.VariableRecord info : itemInfos) {
			if (info.hashKeys == null) continue;
			for (java.util.Map.Entry<String, ru.artlebedev.parser3.index.P3HashEntry> entry : info.hashKeys.entrySet()) {
				ru.artlebedev.parser3.index.P3HashEntry oldInfo = merged.get(entry.getKey());
				if (oldInfo != null && oldInfo.nestedKeys != null && entry.getValue().nestedKeys != null) {
					java.util.Map<String, ru.artlebedev.parser3.index.P3HashEntry> mergedNested =
							new java.util.LinkedHashMap<>(oldInfo.nestedKeys);
					mergedNested.putAll(entry.getValue().nestedKeys);
					merged.put(entry.getKey(), oldInfo.withNestedKeys(mergedNested));
				} else {
					merged.put(entry.getKey(), entry.getValue());
				}
			}
		}

		assertTrue("В сыром fileData у item должен быть top-level key data: " + merged.keySet(),
				merged.containsKey("data"));
		assertNotNull("У key data должны быть nested keys", merged.get("data").nestedKeys);
		assertTrue("В сыром fileData у data должен сохраняться key var: " + merged.get("data").nestedKeys.keySet(),
				merged.get("data").nestedKeys.containsKey("var"));
	}

	public void testDollarCompletion_keepsAdditiveHashKeysForMethodCallRoot() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс additive hash keys for method-call root\n" +
						"$item[^TestApi.call[action=get_item&id=$self.item_id&set_item_data=1]]\n" +
						"$item.x[asdf]\n" +
						"$it<caret>\n";
		java.util.List<String> completions = getCompletions("test_api_call_additive_hash_root.p", content);

		assertTrue("После additive-ключа у method-call root должен оставаться completion 'item.': " + completions,
				completions.contains("item."));
	}

	public void testDollarCompletion_methodCallRootShowsAdditiveHashKeyOnDot() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс method-call root dot completion\n" +
						"$item[^TestApi.call[action=get_item&id=$self.item_id&set_item_data=1]]\n" +
						"$item.x[asdf]\n" +
						"$item.<caret>\n";
		java.util.List<String> completions = getCompletions("test_api_call_additive_hash_dot_completion.p", content);

		assertTrue("У $item. должен быть key x после additive-записи, есть: " + completions,
				completions.contains("x"));
	}

	public void testDollarCompletion_methodResultFromHashSqlAtKeepsAllSqlFields() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс method-result hash::sql после at[first]\n" +
						"$account[^get_user[]]\n" +
						"$account.<caret>\n" +
						"\n" +
						"@get_user[][locals]\n" +
						"$login[test_user]\n" +
						"^server{\n" +
						"\t$account[^hash::sql{\n" +
						"\t\tSELECT\n" +
						"\t\t\tuser_id, user_id, login, email, display_name, full_name, score\n" +
						"\t\tFROM\n" +
						"\t\t\tusers\n" +
						"\t\tWHERE\n" +
						"\t\t\tlogin = '$login'\n" +
						"\t}]\n" +
						"\n" +
						"\t$account[^account.at[first]]\n" +
						"\t$account.score($account.score)\n" +
						"\t$account.id[$account.user_id]\n" +
						"\t$account.name[$account.display_name $account.full_name]\n" +
						"\t$account.avatar[https://test.com/users/$account.user_id/photo.jpg]\n" +
						"\t$result[$account]\n" +
						"\t^if(!$account){^return[$result]}\n" +
						"\t$account.groups[^hash::sql{\n" +
						"\t\tSELECT\n" +
						"\t\t\ti.item_id, i.item_id AS id, i.name\n" +
						"\t\tFROM\n" +
						"\t\t\titems AS i\n" +
						"\t}]\n" +
						"}\n";
		java.util.List<String> completions = getCompletions("method_result_hash_sql_at_fields.p", content);

		assertTrue("Должен быть SQL-field login после ^account.at[first], есть: " + completions,
				completions.contains("login"));
		assertTrue("Должен быть SQL-field email после ^account.at[first], есть: " + completions,
				completions.contains("email"));
		assertTrue("Должен быть SQL-field user_id после ^account.at[first], есть: " + completions,
				completions.contains("user_id"));
		assertTrue("Должен быть SQL-field display_name после ^account.at[first], есть: " + completions,
				completions.contains("display_name"));
		assertTrue("Должен быть SQL-field full_name после ^account.at[first], есть: " + completions,
				completions.contains("full_name"));
		assertTrue("Должен быть SQL-field score после ^account.at[first], есть: " + completions,
				completions.contains("score"));
		assertTrue("Должен быть добавленный key id, есть: " + completions,
				completions.contains("id"));
		assertTrue("Должен быть добавленный key name, есть: " + completions,
				completions.contains("name"));
		assertTrue("Должен быть добавленный key avatar, есть: " + completions,
				completions.contains("avatar"));
	}

	public void testDollarCompletion_tableSelectReadChainKeepsAllColumns() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс table.select сохраняет columns\n" +
						"$comments[^table::sql{SELECT id, parent_id, reply_id, question_id, account_id, score, comment FROM comments}]\n" +
						"$comment[^comments.select($comments.parent_id == 1)]\n" +
						"$sql[reply_id=$comment.id]\n" +
						"$comment.<caret>\n";
		java.util.List<String> completions = getCompletions("table_select_read_chain_keeps_columns.p", content);

		assertTrue("Должен остаться столбец id, есть: " + completions, completions.contains("id"));
		assertTrue("Должен остаться столбец parent_id, есть: " + completions, completions.contains("parent_id"));
		assertTrue("Должен остаться столбец reply_id, есть: " + completions, completions.contains("reply_id"));
		assertTrue("Должен остаться столбец question_id, есть: " + completions, completions.contains("question_id"));
		assertTrue("Должен остаться столбец account_id, есть: " + completions, completions.contains("account_id"));
		assertTrue("Должен остаться столбец score, есть: " + completions, completions.contains("score"));
		assertTrue("Должен остаться столбец comment, есть: " + completions, completions.contains("comment"));
	}

	public void testDollarCompletion_parser407RealTableSelectKeepsSourceColumnsAfterReadChain() {
		String content =
				"@main[]\n" +
						"# на основе parser3/tests/407.html\n" +
						"$log[^table::create{cpu\turl\n" +
						"0.2200\t/novosibirsk/retail/\n" +
						"0.1600\t/nizhninovgorod/\n" +
						"0.0200\t/_/rss/_rss.html\n" +
						"}]\n" +
						"$hit[^log.select[;cpu]($cpu<0.05)]\n" +
						"$url[$hit.url]\n" +
						"$hit.<caret>\n";
		java.util.List<String> completions = getCompletions("parser407_real_table_select_keeps_columns.p", content);

		assertTrue("Реальный Parser3 407: select должен сохранить колонку cpu, есть: " + completions,
				completions.contains("cpu"));
		assertTrue("Реальный Parser3 407: select должен сохранить колонку url, есть: " + completions,
				completions.contains("url"));
	}

	public void testDollarCompletion_tableSelectReadChainInsideLaterSqlKeepsAllColumns() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс read-chain внутри последующего sql\n" +
						"$list[\n" +
						"\t$.id[1]\n" +
						"]\n" +
						"$comments[^table::sql{\n" +
						"\tSELECT c.id, c.parent_id, c.reply_id, c.question_id, c.account_id, c.score, c.comment\n" +
						"\tFROM comments AS c\n" +
						"}]\n" +
						"$comment[^comments.select($comments.parent_id == $list.id)]\n" +
						"$items[^table::sql{SELECT question_id, score, comment FROM scores WHERE reply_id = '$comment.id'}]\n" +
						"$comment.<caret>\n";
		java.util.List<String> completions = getCompletions("table_select_later_sql_read_chain_keeps_columns.p", content);

		assertTrue("Должен остаться столбец id, есть: " + completions, completions.contains("id"));
		assertTrue("Должен остаться столбец parent_id, есть: " + completions, completions.contains("parent_id"));
		assertTrue("Должен остаться столбец reply_id, есть: " + completions, completions.contains("reply_id"));
		assertTrue("Должен остаться столбец question_id, есть: " + completions, completions.contains("question_id"));
		assertTrue("Должен остаться столбец account_id, есть: " + completions, completions.contains("account_id"));
		assertTrue("Должен остаться столбец score, есть: " + completions, completions.contains("score"));
		assertTrue("Должен остаться столбец comment, есть: " + completions, completions.contains("comment"));
	}

	public void testDollarCompletion_hashSqlAtReadChainKeepsAllSqlFields() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс hash::sql at read-chain\n" +
						"$person[^hash::sql{SELECT user_id, user_id, login, email, display_name, full_name FROM users}]\n" +
						"$row[^person.at[first]]\n" +
						"$str[$row.user_id]\n" +
						"$row.<caret>\n";
		java.util.List<String> completions = getCompletions("hash_sql_at_read_chain_keeps_fields.p", content);

		assertTrue("Должен остаться SQL-field user_id, есть: " + completions, completions.contains("user_id"));
		assertTrue("Должен остаться SQL-field login, есть: " + completions, completions.contains("login"));
		assertTrue("Должен остаться SQL-field email, есть: " + completions, completions.contains("email"));
		assertTrue("Должен остаться SQL-field display_name, есть: " + completions, completions.contains("display_name"));
		assertTrue("Должен остаться SQL-field full_name, есть: " + completions, completions.contains("full_name"));
	}

	public void testDollarCompletion_arraySqlAtReadChainKeepsAllSqlFields() {
		String content =
				"@main[]\n" +
						"# обезличенный минимальный кейс array::sql at read-chain\n" +
						"$people[^array::sql{SELECT user_id, login, email, display_name, full_name FROM users}]\n" +
						"$person[^people.at[first]]\n" +
						"$str[$person.user_id]\n" +
						"$person.<caret>\n";
		java.util.List<String> completions = getCompletions("array_sql_at_read_chain_keeps_fields.p", content);

		assertTrue("Должен остаться SQL-field user_id, есть: " + completions, completions.contains("user_id"));
		assertTrue("Должен остаться SQL-field login, есть: " + completions, completions.contains("login"));
		assertTrue("Должен остаться SQL-field email, есть: " + completions, completions.contains("email"));
		assertTrue("Должен остаться SQL-field display_name, есть: " + completions, completions.contains("display_name"));
		assertTrue("Должен остаться SQL-field full_name, есть: " + completions, completions.contains("full_name"));
	}

	public void testDollarCompletion_explicitOverrideAfterReadChainWins() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс explicit override after read-chain\n" +
						"$comments[^table::sql{SELECT id, parent_id, reply_id FROM comments}]\n" +
						"$comment[^comments.select($comments.parent_id == 1)]\n" +
						"$sql[reply_id=$comment.id]\n" +
						"$comment[\n" +
						"\t$.local_only[]\n" +
						"]\n" +
						"$comment.<caret>\n";
		java.util.List<String> completions = getCompletions("explicit_override_after_read_chain_wins.p", content);

		assertTrue("После полного override должен быть local_only, есть: " + completions, completions.contains("local_only"));
		assertFalse("После полного override не должен оставаться старый столбец parent_id, есть: " + completions, completions.contains("parent_id"));
		assertFalse("После полного override не должен оставаться synthetic key id, есть: " + completions, completions.contains("id"));
	}

	public void testDollarCompletion_guardedFallbackHashDoesNotDropRicherTableShape() {
		String content =
				"@main[]\n" +
						"# минимальный кейс: fallback $data внутри ^if(!$data) не должен обеднять table shape\n" +
						"$data[^hash::create[]]\n" +
						"^if($itemId){\n" +
						"\t$data[^table::sql{SELECT id, name, title, url, created_at, preview FROM items WHERE id = '$itemId'}]\n" +
						"}\n" +
						"^if(!$data){\n" +
						"\t$now[^date::now[]]\n" +
						"\t$createdAt[^now.sql-string[]]\n" +
						"\t$createdAt[^createdAt.split[ ;lh]]\n" +
						"\t$data[\n" +
						"\t\t$.created_at[$createdAt.0]\n" +
						"\t]\n" +
						"}\n" +
						"$data.<caret>\n";
		java.util.List<String> completions = getCompletions("guarded_fallback_hash_keeps_table_shape.p", content);

		assertTrue("Fallback ^if(!$data) должен сохранить SQL-column id, есть: " + completions,
				completions.contains("id"));
		assertTrue("Fallback ^if(!$data) должен сохранить SQL-column name, есть: " + completions,
				completions.contains("name"));
		assertTrue("Fallback ^if(!$data) должен сохранить SQL-column title, есть: " + completions,
				completions.contains("title"));
		assertTrue("Fallback ^if(!$data) должен сохранить SQL-column url, есть: " + completions,
				completions.contains("url"));
		assertTrue("Fallback ^if(!$data) должен сохранить SQL-column preview, есть: " + completions,
				completions.contains("preview"));
		assertEquals("created_at не должен дублироваться между SQL-column и fallback hash key: " + completions,
				1, java.util.Collections.frequency(completions, "created_at"));
	}

	/* Временно отключено: старое ожидание сброса shape внутри положительного ^if
	 * прямо несовместимо с утверждённым правилом объединять записи внутри любого ^if.
	 * Исходный тест и assertions сохранены без изменений, см. ignored legacy tests ledger.
	public void testDollarCompletion_positiveIfHashOverrideDoesNotKeepOldTableColumns() {
		String content =
				"@main[]\n" +
						"# положительный ^if($data) не является fallback-значением: поздний hash должен заменить table shape\n" +
						"$data[^table::create{id\tname}]\n" +
						"^if($data){\n" +
						"\t$data[\n" +
						"\t\t$.xxx[]\n" +
						"\t\t$.yyyy[]\n" +
						"\t]\n" +
						"}\n" +
						"$data.<caret>\n";
		java.util.List<String> completions = getCompletions("positive_if_hash_override_drops_table_columns.p", content);

		assertTrue("После hash override внутри ^if($data) должен быть key xxx, есть: " + completions,
				completions.contains("xxx"));
		assertTrue("После hash override внутри ^if($data) должен быть key yyyy, есть: " + completions,
				completions.contains("yyyy"));
		assertFalse("Положительный ^if($data) не должен сохранять старую table-column id, есть: " + completions,
				completions.contains("id"));
		assertFalse("Положительный ^if($data) не должен сохранять старую table-column name, есть: " + completions,
				completions.contains("name"));
	}
	*/

	public void testDollarCompletion_hashCreateOverrideAfterTableSelectDoesNotKeepOldColumns() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс hash::create override после table.select\n" +
						"$list[\n" +
						"\t$.id[1]\n" +
						"]\n" +
						"$comments[^table::sql{\n" +
						"\tSELECT c.id, c.parent_id, c.reply_id, c.question_id, c.account_id, c.score, c.comment,\n" +
						"\t\tlk.pipedrive_user_id, lk.pipedrive_org_id\n" +
						"\tFROM comments AS c, accounts AS p, account_links AS lk\n" +
						"\tWHERE c.parent_id in (^list.menu{$list.id}[,])\n" +
						"\t\tAND p.id = c.account_id\n" +
						"\t\tAND lk.id = p.parent_id\n" +
						"}]\n" +
						"$comment[^comments.select($comments.parent_id == $list.id)]\n" +
						"$comment[^hash::create[]]\n" +
						"$items[^table::sql{SELECT question_id, score, comment FROM scores WHERE reply_id = '$comment.id'}]\n" +
						"$comment.<caret>\n";
		java.util.List<String> completions = getCompletions("hash_create_override_after_table_select.p", content);

		assertTrue("Ctrl+Space после явного override пустого hash должен показывать пользовательские шаблоны, есть: " + completions,
				completions.contains("foreach[]"));
		assertTrue("После позднего $comment.id должен оставаться доказанный synthetic key id, есть: " + completions,
				completions.contains("id"));
		assertFalse("После явного override не должен оставаться старый столбец parent_id, есть: " + completions,
				completions.contains("parent_id"));
		assertFalse("После явного override не должен оставаться старый столбец reply_id, есть: " + completions,
				completions.contains("reply_id"));
		assertFalse("После явного override не должен оставаться старый столбец question_id, есть: " + completions,
				completions.contains("question_id"));
		assertFalse("После явного override не должен оставаться старый столбец account_id, есть: " + completions,
				completions.contains("account_id"));
		assertFalse("После явного override не должен оставаться старый столбец score, есть: " + completions,
				completions.contains("score"));
		assertFalse("После явного override не должен оставаться старый столбец comment, есть: " + completions,
				completions.contains("comment"));
	}

	public void testDollarCompletion_tableOverrideAfterHashLiteralDropsOldKeys() {
		String content =
				"@main[]\n" +
						"# полный table reset после hash literal должен заменить shape\n" +
						"$data[\n" +
						"\t$.old_key[]\n" +
						"\t$.old_nested[\n" +
						"\t\t$.inner[]\n" +
						"\t]\n" +
						"]\n" +
						"$data[^table::create{id\tname\n" +
						"1\ttest_user}]\n" +
						"$data.<caret>\n";
		java.util.List<String> completions = getCompletions("table_override_after_hash_literal.p", content);

		assertTrue("После table override должна быть колонка id, есть: " + completions,
				completions.contains("id"));
		assertTrue("После table override должна быть колонка name, есть: " + completions,
				completions.contains("name"));
		assertFalse("После table override не должен оставаться старый hash key old_key, есть: " + completions,
				completions.contains("old_key"));
		assertFalse("После table override не должен оставаться старый hash key old_nested, есть: " + completions,
				completions.contains("old_nested."));
		assertEquals("Колонка id не должна дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "id"));
	}

	public void testDollarCompletion_objectOverrideAfterHashLiteralDropsOldKeys() {
		String content =
				"@CLASS\n" +
						"ProfileData\n" +
						"\n" +
						"@create[]\n" +
						"$self.login[]\n" +
						"\n" +
						"@GET_status[]\n" +
						"$result[ok]\n" +
						"\n" +
						"@main[]\n" +
						"# полный object reset после hash literal должен заменить shape\n" +
						"$data[\n" +
						"\t$.old_key[]\n" +
						"]\n" +
						"$data[^ProfileData::create[]]\n" +
						"$data.<caret>\n";
		java.util.List<String> completions = getCompletions("object_override_after_hash_literal.p", content);

		assertTrue("После object override должно быть свойство класса login, есть: " + completions,
				completions.contains("login"));
		assertTrue("После object override должен быть getter status, есть: " + completions,
				completions.contains("status"));
		assertFalse("После object override не должен оставаться старый hash key old_key, есть: " + completions,
				completions.contains("old_key"));
		assertEquals("login не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "login"));
	}

	public void testDollarCompletion_scalarOverrideAfterReadChainDropsSyntheticKeys() {
		String content =
				"@main[]\n" +
						"# полный scalar reset после read-chain должен убрать synthetic shape\n" +
						"$data.old_key\n" +
						"$data[value]\n" +
						"$data.<caret>\n";
		java.util.List<String> completions = getCompletions("scalar_override_after_read_chain.p", content);

		assertFalse("После scalar override не должен оставаться synthetic key old_key, есть: " + completions,
				completions.contains("old_key"));
		assertEquals("Synthetic key old_key не должен дублироваться: " + completions,
				0, java.util.Collections.frequency(completions, "old_key"));
	}

	public void testDollarCompletion_mainPrefixOverrideAfterPlainVarWinsForSelfAccess() {
		String content =
				"@main[]\n" +
						"# В MAIN $data, $self.data и $MAIN:data — одна переменная\n" +
						"$data[\n" +
						"\t$.old_key[]\n" +
						"]\n" +
						"$MAIN:data[\n" +
						"\t$.new_key[]\n" +
						"]\n" +
						"$self.data.<caret>\n";
		java.util.List<String> completions = getCompletions("main_prefix_override_plain_to_self.p", content);

		assertTrue("$MAIN:data должен переопределить форму для $self.data, есть: " + completions,
				completions.contains("new_key"));
		assertFalse("Старая форма $data не должна оставаться после $MAIN:data override, есть: " + completions,
				completions.contains("old_key"));
		assertEquals("new_key не должен дублироваться между $data/$self/$MAIN, есть: " + completions,
				1, java.util.Collections.frequency(completions, "new_key"));
	}

	public void testDollarCompletion_selfHashOverrideWithGetterDropsReadChainKeys() {
		String content =
				"@CLASS\n" +
						"ProfilePage\n" +
						"\n" +
						"@create[]\n" +
						"$self.data.old_key\n" +
						"$self.data[\n" +
						"\t$.new_key[]\n" +
						"]\n" +
						"$self.data.<caret>\n" +
						"\n" +
						"@GET_data[]\n" +
						"$result[\n" +
						"\t$.getter_key[]\n" +
						"]\n";
		java.util.List<String> completions = getCompletions("self_hash_override_with_getter.p", content);

		assertTrue("Явное $self.data[...] должно дать new_key, есть: " + completions,
				completions.contains("new_key"));
		assertFalse("Read-chain key old_key не должен оставаться после явного $self.data[...], есть: " + completions,
				completions.contains("old_key"));
		assertFalse("При явном полном $self.data[...] getter не должен подменять field shape, есть: " + completions,
				completions.contains("getter_key"));
		assertEquals("new_key не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "new_key"));
	}

	public void testDollarCompletion_methodCallRootInfersBraceReadChain() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс method-call root brace read-chain\n" +
						"$item[^TestApi.call[action=get_item&id=$self.item_id&set_item_data=1]]\n" +
						"$str[item_id=${item.data.id}]\n" +
						"$item.data.<caret>\n";
		java.util.List<String> completions = getCompletions("test_api_call_brace_read_chain.p", content);

		assertTrue("После ${item.data.id} у $item.data. должен быть key id, есть: " + completions,
				completions.contains("id"));
	}

	public void testDollarCompletion_methodCallRootInfersDefBracketReadChain() {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс method-call root def bracket read-chain\n" +
						"$item[^TestApi.call[action=get_item&id=$self.item_id&set_item_data=1]]\n" +
						"^if(def $item.[data name].var){\n" +
						"\t$noop[1]\n" +
						"}\n" +
						"$item.[data name].<caret>\n";
		java.util.List<String> completions = getCompletions("test_api_call_def_bracket_read_chain.p", content);

		assertTrue("После def $item.[data name].var у $item.[data name]. должен быть key var, есть: " + completions,
				completions.contains("var"));
	}

	public void testForeachValueParam_unknownSource_noDotInDollarCompletion() {
		createParser3FileInDir("www/test_foreach_value_unknown_no_dot.p",
				"@main[]\n" +
						"# реальный минимальный кейс неизвестного foreach source без точки\n" +
						"^var.foreach[key;value]{\n" +
						"    $<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_unknown_no_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри foreach должен видеть value-переменную", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'value', есть: " + names, names.contains("value"));
		assertFalse("Не должно быть 'value.' без известной структуры, есть: " + names, names.contains("value."));
	}

	public void testForeachValueParam_readChainFromPreviousLoopEnrichesSameSourceElement() {
		createParser3FileInDir("www/test_foreach_value_read_chain_same_source.p",
				"@method[list]\n" +
						"^list.foreach[;v]{\n" +
						"\t^continue(!$v.invite_id)\n" +
						"\t$ids.[$v.invite_id][]\n" +
						"}\n" +
						"\n" +
						"^list.foreach[;v]{\n" +
						"\t$v.in<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_read_chain_same_source.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$v.in во втором foreach должен получить completion", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Второй foreach по тому же list должен видеть invite_id из read-chain первого foreach, есть: " + names,
				names.contains("invite_id"));
		assertEquals("Первый lookup должен быть выбран автоматически",
				elements[0], com.intellij.codeInsight.lookup.LookupManager.getActiveLookup(myFixture.getEditor()).getCurrentItem());
	}

	public void testForeachFieldValue_unknownSource_noDotInDollarCompletion() {
		createParser3FileInDir("www/test_foreach_field_value_unknown_no_dot.p",
				"@main[]\n" +
						"# реальный минимальный кейс field foreach source без точки\n" +
						"^var.data.foreach[;yyy]{\n" +
						"    $<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_field_value_unknown_no_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри field.foreach должен видеть value-переменную", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'yyy', есть: " + names, names.contains("yyy"));
		assertFalse("Не должно быть 'yyy.' без доказанной структуры, есть: " + names, names.contains("yyy."));
	}

	public void testForeachValueParam_sameNameDoesNotLeakDotAcrossLoops() {
		createParser3FileInDir("www/test_foreach_value_same_name_no_leak_dot.p",
				"@main[]\n" +
						"# реальный минимальный кейс без утечки точки между foreach с одинаковым value\n" +
						"^var.foreach[;xxx]{\n" +
						"    $xxx.val[11]\n" +
						"}\n" +
						"^var2.foreach[;xxx]{\n" +
						"    $<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_same_name_no_leak_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри второго foreach должен видеть свой xxx", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'xxx', есть: " + names, names.contains("xxx"));
		assertFalse("Не должно быть 'xxx.' из-за утечки из другого foreach, есть: " + names, names.contains("xxx."));
	}

	public void testForeachValueParam_sameNameDoesNotLeakHashTypeAcrossLoops() {
		createParser3FileInDir("www/test_foreach_value_same_name_no_leak_type.p",
				"@main[]\n" +
						"# реальный минимальный кейс без утечки hash-типа между foreach с одинаковым value\n" +
						"^var.foreach[;xxx]{\n" +
						"    $xxx.val[11]\n" +
						"}\n" +
						"^var2.foreach[;xxx]{\n" +
						"    $<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_same_name_no_leak_type.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри второго foreach должен видеть свой xxx", elements);

		LookupElement xxx = Arrays.stream(elements)
				.filter(e -> "xxx".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'xxx'", xxx);

		LookupElementPresentation presentation = LookupElementPresentation.renderElement(xxx);
		assertTrue("У второго xxx не должно быть type text, есть: " + presentation.getTypeText(),
				presentation.getTypeText() == null || presentation.getTypeText().isEmpty());
	}

	public void testForeachValueParam_laterUnknownOverridesEarlierHashOutsideLoops() {
		createParser3FileInDir("www/test_foreach_value_later_unknown_overrides_outside.p",
				"@main[]\n" +
						"# реальный минимальный кейс later unknown overrides earlier hash outside loops\n" +
						"^var.foreach[;xxx]{\n" +
						"    $xxx.val[11]\n" +
						"}\n" +
						"^var2.foreach[;xxx]{\n" +
						"    $xxx\n" +
						"}\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_later_unknown_overrides_outside.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Снаружи после второго foreach должен быть виден xxx", elements);

		LookupElement xxx = Arrays.stream(elements)
				.filter(e -> "xxx".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'xxx'", xxx);

		LookupElementPresentation presentation = LookupElementPresentation.renderElement(xxx);
		assertTrue("Снаружи после второго foreach у xxx не должно быть type text, есть: " + presentation.getTypeText(),
				presentation.getTypeText() == null || presentation.getTypeText().isEmpty());
	}

	public void testForeachValueParam_laterUnknownOverridesEarlierHashWithTypedPropertyAccess() {
		createParser3FileInDir("www/test_foreach_value_later_unknown_overrides_typed_access.p",
				"@main[]\n" +
						"# реальный минимальный кейс later unknown overrides earlier hash with typed access\n" +
						"^var.foreach[;xxx]{\n" +
						"    $xxx.val[11]\n" +
						"}\n" +
						"^var2.foreach[;xxx]{\n" +
						"    $xxx\n" +
						"}\n" +
						"$xx<caret>x.val\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_later_unknown_overrides_typed_access.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В typed-access сценарии должен быть виден xxx", elements);

		LookupElement xxx = Arrays.stream(elements)
				.filter(e -> "xxx".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'xxx'", xxx);

		LookupElementPresentation presentation = LookupElementPresentation.renderElement(xxx);
		assertTrue("В typed-access сценарии у xxx не должно быть type text, есть: " + presentation.getTypeText(),
				presentation.getTypeText() == null || presentation.getTypeText().isEmpty());
	}

	public void testTryCatch_exceptionVisibleOnlyInsideSecondBlock() {
		createParser3FileInDir("www/test_try_catch_exception_scope.p",
				"@main[]\n" +
						"# реальный минимальный кейс видимости exception внутри второго блока try\n" +
						"^try{\n" +
						"    ^broken[]\n" +
						"}{\n" +
						"    $ex<caret>\n" +
						"}\n" +
						"$\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_scope.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри второго блока ^try должен видеть exception", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'exception.', есть: " + names, names.contains("exception."));
	}

	public void testTryCatch_exceptionNotVisibleAfterCatchBlock() {
		createParser3FileInDir("www/test_try_catch_exception_not_visible_after.p",
				"@main[]\n" +
						"# реальный минимальный кейс невидимости exception после второго блока try\n" +
						"^try{\n" +
						"    ^broken[]\n" +
						"}{\n" +
						"    $exception.comment\n" +
						"    $exception.custom_marker(true)\n" +
						"}\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_not_visible_after.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После второго блока ^try не должно быть 'exception.', есть: " + names, names.contains("exception."));
		assertFalse("После второго блока ^try не должно быть 'exception', есть: " + names, names.contains("exception"));
		assertFalse("После второго блока ^try не должен протекать custom_marker из catch-$exception, есть: " + names,
				names.contains("custom_marker"));
	}

	public void testTryCatch_existingExceptionRestoredAfterCatchBlock() {
		createParser3FileInDir("www/test_try_catch_exception_restore_existing.p",
				"@main[]\n" +
						"$exception[^hash::create[]]\n" +
						"$exception.outer(true)\n" +
						"^try{\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.handled(true)\n" +
						"\t$exception.custom_marker(true)\n" +
						"}\n" +
						"$exception.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_restore_existing.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После catch должен восстановиться ранее существующий $exception", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("После catch должен быть ключ outer из прежнего $exception, есть: " + names,
				names.contains("outer"));
		assertFalse("После catch не должен протекать ключ handled из catch-$exception, есть: " + names,
				names.contains("handled"));
		assertFalse("После catch не должен протекать пользовательский ключ custom_marker из catch-$exception, есть: " + names,
				names.contains("custom_marker"));
	}

	public void testTryCatch_exceptionCustomKeyVisibleInsideCatchBlock() {
		createParser3FileInDir("www/test_try_catch_exception_custom_key_visible.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.custom_marker(true)\n" +
						"\t$exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_custom_key_visible.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$exception. внутри catch должен показывать стандартные и пользовательские ключи", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Внутри catch должны быть стандартные ключи exception, есть: " + names,
				names.contains("type"));
		assertTrue("Внутри catch должен быть пользовательский ключ custom_marker, есть: " + names,
				names.contains("custom_marker"));
	}

	public void testTryCatch_nestedExceptionRestoresOuterCustomKeys() {
		createParser3FileInDir("www/test_try_catch_nested_exception_restore_outer_custom.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.outer_marker(true)\n" +
						"\t^try{\n" +
						"\t\t^broken2[]\n" +
						"\t}{\n" +
						"\t\t$exception.handled(true)\n" +
						"\t\t$exception.inner_marker(true)\n" +
						"\t}\n" +
						"\t$exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_nested_exception_restore_outer_custom.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После вложенного catch должен остаться видимым внешний $exception", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Во внешнем catch должен остаться пользовательский ключ outer_marker, есть: " + names,
				names.contains("outer_marker"));
		assertFalse("Во внешний catch не должен протекать ключ inner_marker из вложенного catch, есть: " + names,
				names.contains("inner_marker"));
	}

	public void testTryCatch_nestedExceptionDoesNotLeakInnerCatchException() {
		createParser3FileInDir("www/test_try_catch_nested_exception_no_inner_leak.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t^try{\n" +
						"\t\t^broken2[]\n" +
						"\t}{\n" +
						"\t\t$exception.handled(true)\n" +
						"\t\t$exception.inner_marker(true)\n" +
						"\t}\n" +
						"\t$exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_nested_exception_no_inner_leak.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После вложенного catch должен остаться видимым внешний $exception", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Во внешнем catch должны быть стандартные ключи внешнего $exception, есть: " + names,
				names.contains("type"));
		assertFalse("Во внешний catch не должен протекать ключ inner_marker из вложенного catch, есть: " + names,
				names.contains("inner_marker"));
	}

	public void testTryCatch_exceptionNotVisibleInsideFinallyBlock() {
		createParser3FileInDir("www/test_try_catch_exception_not_visible_in_finally.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.handled(true)\n" +
						"}{\n" +
						"\t$<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_not_visible_in_finally.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("В finally не должно быть catch-$exception, есть: " + names, names.contains("exception."));
		assertFalse("В finally не должно быть catch-$exception без точки, есть: " + names, names.contains("exception"));
	}

	public void testTryCatch_exceptionHashKeysCompletion() {
		createParser3FileInDir("www/test_try_catch_exception_hash_keys.p",
				"@main[]\n" +
						"# реальный минимальный кейс completion ключей exception\n" +
						"^try{\n" +
						"    ^broken[]\n" +
						"}{\n" +
						"    $exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_hash_keys.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$exception. должен показывать ключи exception-хеша", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'type', есть: " + names, names.contains("type"));
		assertTrue("Должен быть 'source', есть: " + names, names.contains("source"));
		assertTrue("Должен быть 'comment', есть: " + names, names.contains("comment"));
		assertTrue("Должен быть 'file', есть: " + names, names.contains("file"));
		assertTrue("Должен быть 'lineno', есть: " + names, names.contains("lineno"));
		assertTrue("Должен быть 'colno', есть: " + names, names.contains("colno"));
		assertTrue("Должен быть 'handled', есть: " + names, names.contains("handled"));
	}

	public void testCache_exceptionHashKeysCompletionInsideCatchBlock() {
		createParser3FileInDir("www/test_cache_exception_hash_keys.p",
				"@main[]\n" +
						"# на основе parser3/tests/316.html: ^cache использует тот же exception catch-контекст\n" +
						"^cache[/tmp/test](0){\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.custom_marker(true)\n" +
						"\t$exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_cache_exception_hash_keys.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$exception. внутри catch-блока ^cache должен показывать ключи exception-хеша", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В catch-блоке ^cache должен быть стандартный ключ type, есть: " + names,
				names.contains("type"));
		assertTrue("В catch-блоке ^cache должен быть пользовательский ключ custom_marker, есть: " + names,
				names.contains("custom_marker"));
	}

	public void testCache_exceptionNotVisibleAfterCatchBlock() {
		createParser3FileInDir("www/test_cache_exception_not_visible_after.p",
				"@main[]\n" +
						"^cache[/tmp/test](0){\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.handled(true)\n" +
						"\t$exception.custom_marker(true)\n" +
						"}\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_cache_exception_not_visible_after.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После catch-блока ^cache не должно быть 'exception.', есть: " + names,
				names.contains("exception."));
		assertFalse("После catch-блока ^cache не должно быть 'exception', есть: " + names,
				names.contains("exception"));
		assertFalse("После catch-блока ^cache не должен протекать custom_marker, есть: " + names,
				names.contains("custom_marker"));
	}

	public void testCache_exceptionDoesNotLeakFromAutoCacheCatch() throws Exception {
		setDocumentRoot("www");
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"^cache[/tmp/test](0){\n" +
						"\t^broken[]\n" +
						"}{\n" +
						"\t$exception.handled(true)\n" +
						"\t$exception.auto_marker(true)\n" +
						"}\n"
		);
		createParser3FileInDir("www/test_cache_exception_auto_leak.p",
				"@main[]\n" +
						"$exception.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_cache_exception_auto_leak.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("В текущий файл не должен протекать handled из catch-блока ^cache в auto.p, есть: " + names,
				names.contains("handled"));
		assertFalse("В текущий файл не должен протекать auto_marker из catch-блока ^cache в auto.p, есть: " + names,
				names.contains("auto_marker"));
	}

	public void testStringMatch_matchCompletionInsideReplacementBlock() {
		createParser3FileInDir("www/test_string_match_temp_completion.p",
				"@main[]\n" +
						"# на основе parser3/tests/052.html: $match создаётся только для replacement-code\n" +
						"$s[test]\n" +
						"^s.match[(t)(e)][g]{\n" +
						"\t$match.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_string_match_temp_completion.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$match. внутри replacement-блока ^string.match должен показывать поля match-таблицы", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В replacement-блоке ^string.match должен быть prematch, есть: " + names,
				names.contains("prematch"));
		assertTrue("В replacement-блоке ^string.match должен быть match, есть: " + names,
				names.contains("match"));
		assertTrue("В replacement-блоке ^string.match должен быть postmatch, есть: " + names,
				names.contains("postmatch"));
	}

	public void testStringMatch_matchNotVisibleAfterReplacementBlock() {
		createParser3FileInDir("www/test_string_match_temp_not_visible_after.p",
				"@main[]\n" +
						"$s[test]\n" +
						"^s.match[(t)(e)][g]{\n" +
						"\t$match.1\n" +
						"}\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_string_match_temp_not_visible_after.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После replacement-блока ^string.match не должно быть 'match.', есть: " + names,
				names.contains("match."));
		assertFalse("После replacement-блока ^string.match не должно быть 'match', есть: " + names,
				names.contains("match"));
	}

	public void testStringMatch_matchNotVisibleInsideDefaultBlock() {
		createParser3FileInDir("www/test_string_match_temp_not_visible_default.p",
				"@main[]\n" +
						"$s[test]\n" +
						"^s.match[(z)][g]{\n" +
						"\t$match.1\n" +
						"}{\n" +
						"\t$match.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_string_match_temp_not_visible_default.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("В default-блок ^string.match не должен протекать prematch, есть: " + names,
				names.contains("prematch"));
		assertFalse("В default-блок ^string.match не должен протекать postmatch, есть: " + names,
				names.contains("postmatch"));
	}

	public void testStringMatch_matchDoesNotLeakFromAutoReplacementBlock() throws Exception {
		setDocumentRoot("www");
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"$s[test]\n" +
						"^s.match[(t)][g]{\n" +
						"\t$match.1\n" +
						"}\n"
		);
		createParser3FileInDir("www/test_string_match_temp_auto_leak.p",
				"@main[]\n" +
						"$match.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_string_match_temp_auto_leak.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("В текущий файл не должен протекать prematch из replacement-блока ^string.match в auto.p, есть: " + names,
				names.contains("prematch"));
		assertFalse("В текущий файл не должен протекать postmatch из replacement-блока ^string.match в auto.p, есть: " + names,
				names.contains("postmatch"));
	}

	public void testTryCatch_parser042RealExceptionFieldsCompletion() {
		createParser3FileInDir("www/parser042_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/042.html\n" +
						"^try{\n" +
						"\t^throw[test;this is the cause of error;comment value]\n" +
						"}{\n" +
						"\t^if($exception.type eq test){\n" +
						"\t\t$exception.handled(1)\n" +
						"\n" +
						"\t\t$exception.<caret>\n" +
						"\t}\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser042_real.p");
		assertTrue("Реальный Parser3 042: exception должен видеть type, есть: " + names,
				names.contains("type"));
		assertTrue("Реальный Parser3 042: exception должен видеть source, есть: " + names,
				names.contains("source"));
		assertTrue("Реальный Parser3 042: exception должен видеть lineno, есть: " + names,
				names.contains("lineno"));
		assertTrue("Реальный Parser3 042: exception должен видеть comment, есть: " + names,
				names.contains("comment"));
		assertTrue("Реальный Parser3 042: exception должен видеть handled, есть: " + names,
				names.contains("handled"));
	}

	public void testTryCatch_exceptionHashKeysHaveDocsAndTypes() {
		createParser3FileInDir("www/test_try_catch_exception_hash_keys_docs.p",
				"@main[]\n" +
						"# реальный минимальный кейс docs/type для ключей exception\n" +
						"^try{\n" +
						"    ^broken[]\n" +
						"}{\n" +
						"    $exception.<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_hash_keys_docs.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$exception. должен показывать описание и типы", elements);

		LookupElement lineno = Arrays.stream(elements)
				.filter(e -> "lineno".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'lineno'", lineno);
		LookupElementPresentation linenoPresentation = LookupElementPresentation.renderElement(lineno);
		assertEquals("int", linenoPresentation.getTypeText());
		assertTrue("У lineno должно быть описание из документации: " + linenoPresentation.getTailText(),
				linenoPresentation.getTailText() != null && linenoPresentation.getTailText().contains("номер строки"));

		LookupElement handled = Arrays.stream(elements)
				.filter(e -> "handled".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'handled'", handled);
		LookupElementPresentation handledPresentation = LookupElementPresentation.renderElement(handled);
		assertEquals("bool", handledPresentation.getTypeText());
		assertTrue("У handled должно быть описание из документации: " + handledPresentation.getTailText(),
				handledPresentation.getTailText() != null && handledPresentation.getTailText().contains("ошибка обработана"));
	}

	public void testTryCatch_exceptionCopyRemainsAvailableAfterBlock() {
		createParser3FileInDir("www/test_try_catch_exception_copy_after_block.p",
				"@main[]\n" +
						"# реальный минимальный кейс копии exception после второго блока try\n" +
						"^try{\n" +
						"    ^error[]\n" +
						"}{\n" +
						"    $exception.\n" +
						"    $e[$exception]\n" +
						"}\n" +
						"$e.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_try_catch_exception_copy_after_block.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$e после catch должен быть копией exception", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'type', есть: " + names, names.contains("type"));
		assertTrue("Должен быть 'source', есть: " + names, names.contains("source"));
		assertTrue("Должен быть 'comment', есть: " + names, names.contains("comment"));
		assertTrue("Должен быть 'file', есть: " + names, names.contains("file"));
		assertTrue("Должен быть 'lineno', есть: " + names, names.contains("lineno"));
		assertTrue("Должен быть 'colno', есть: " + names, names.contains("colno"));
		assertTrue("Должен быть 'handled', есть: " + names, names.contains("handled"));
	}

	public void testTryCatch_realErrors4ExceptionPrefixHiddenAfterCatchButCopyRemains() {
		createParser3FileInDir("www/test_try_catch_errors4_exception_scope.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^xp[]\n" +
						"}{\n" +
						"\t$exception.handled(1)\n" +
						"\t$exceptionCopy[$exception]\n" +
						"}\n" +
						"$exception<caret>\n"
		);
		VirtualFile exceptionFile = myFixture.findFileInTempDir("www/test_try_catch_errors4_exception_scope.p");
		myFixture.configureFromExistingVirtualFile(exceptionFile);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] exceptionElements = myFixture.getLookupElements();
		List<String> exceptionNames = exceptionElements == null ? List.of()
				: Arrays.stream(exceptionElements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После catch не должно быть completion для exception по точному префиксу, есть: " + exceptionNames,
				exceptionNames.contains("exception"));
		assertFalse("После catch не должно быть completion для exception. по точному префиксу, есть: " + exceptionNames,
				exceptionNames.contains("exception."));

		createParser3FileInDir("www/test_try_catch_errors4_exception_copy_scope.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^xp[]\n" +
						"}{\n" +
						"\t$exception.handled(1)\n" +
						"\t$exceptionCopy[$exception]\n" +
						"}\n" +
						"$exceptionCopy.<caret>\n"
		);
		VirtualFile copyFile = myFixture.findFileInTempDir("www/test_try_catch_errors4_exception_copy_scope.p");
		myFixture.configureFromExistingVirtualFile(copyFile);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] copyElements = myFixture.getLookupElements();
		assertNotNull("$exceptionCopy после catch должен оставаться копией exception", copyElements);
		List<String> copyNames = Arrays.stream(copyElements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'type', есть: " + copyNames, copyNames.contains("type"));
		assertTrue("Должен быть 'source', есть: " + copyNames, copyNames.contains("source"));
		assertTrue("Должен быть 'comment', есть: " + copyNames, copyNames.contains("comment"));
		assertTrue("Должен быть 'file', есть: " + copyNames, copyNames.contains("file"));
		assertTrue("Должен быть 'lineno', есть: " + copyNames, copyNames.contains("lineno"));
		assertTrue("Должен быть 'colno', есть: " + copyNames, copyNames.contains("colno"));
		assertTrue("Должен быть 'handled', есть: " + copyNames, copyNames.contains("handled"));
	}

	public void testTryCatch_realErrors4ExceptionDoesNotLeakFromMainAutoMethodParam() {
		createParser3FileInDir("cgi/auto.p",
				"@auto[]\n" +
						"\n" +
						"@handle_exception_debug[exception;stack]\n" +
						"$exception.type\n" +
						"$exception.source\n" +
						"$exception.comment\n" +
						"$exception.file\n" +
						"$exception.lineno\n" +
						"$exception.colno\n"
		);
		setMainAuto("cgi/auto.p");
		createParser3FileInDir("www/test_try_catch_errors4_exception_main_auto_leak.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^xp[]\n" +
						"}{\n" +
						"\t$exceptionCopy[$exception]\n" +
						"}\n" +
						"$exception.<caret>\n"
		);
		VirtualFile exceptionFile = myFixture.findFileInTempDir("www/test_try_catch_errors4_exception_main_auto_leak.p");
		myFixture.configureFromExistingVirtualFile(exceptionFile);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] exceptionElements = myFixture.getLookupElements();
		List<String> exceptionNames = exceptionElements == null ? List.of()
				: Arrays.stream(exceptionElements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После catch не должно быть completion для exception.type из параметра main auto, есть: " + exceptionNames,
				exceptionNames.contains("type"));
		assertFalse("После catch не должно быть completion для exception.source из параметра main auto, есть: " + exceptionNames,
				exceptionNames.contains("source"));
		assertFalse("После catch не должно быть completion для exception.comment из параметра main auto, есть: " + exceptionNames,
				exceptionNames.contains("comment"));
	}

	public void testTryCatch_realErrors4ExceptionDoesNotLeakFromAutoTryCatch() throws Exception {
		setDocumentRoot("www");
		replaceParser3FileInDir("www/auto.p",
				"@auto[]\n" +
						"^try{\n" +
						"\t^a[]\n" +
						"}{\n" +
						"\t$exception.handled(true)\n" +
						"}\n" +
						"\n" +
						"@main[]\n" +
						"$response:content-type[application/octet-stream]\n"
		);
		createParser3FileInDir("www/errors4_auto_try_exception_leak.p",
				"@main[]\n" +
						"^try{\n" +
						"\t^xp[]\n" +
						"}{\n" +
						"\t$exceptionCopy[$exception]\n" +
						"\n" +
						"}\n" +
						"$exception.<caret>\n"
		);
		VirtualFile exceptionFile = myFixture.findFileInTempDir("www/errors4_auto_try_exception_leak.p");
		myFixture.configureFromExistingVirtualFile(exceptionFile);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] exceptionElements = myFixture.getLookupElements();
		List<String> exceptionNames = exceptionElements == null ? List.of()
				: Arrays.stream(exceptionElements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("После catch не должно быть completion для exception.handled из www/auto.p, есть: " + exceptionNames,
				exceptionNames.contains("handled"));
	}

	public void testTryCatch_parser437RealExceptionStackFieldsInMenu() {
		createParser3FileInDir("www/parser437_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/437.html\n" +
						"$response:status[500]\n" +
						"^method[]\n" +
						"\n" +
						"@method[]\n" +
						"^deeper[]\n" +
						"\n" +
						"@deeper[]\n" +
						"^bug[]\n" +
						"\n" +
						"@unhandled_exception[exception;stack]\n" +
						"\n" +
						"$exception.file[-cleared-]\n" +
						"$exception.handled(1)\n" +
						"^stack.menu{ $stack.<caret> }\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser437_real.p");
		assertTrue("Реальный Parser3 437: stack должен видеть file из exception-структуры, есть: " + names,
				names.contains("file"));
		assertTrue("Реальный Parser3 437: stack должен видеть handled из exception-структуры, есть: " + names,
				names.contains("handled"));
	}

	public void testForeachValueParam_knownStructuredSource_hasDotInDollarCompletion() {
		createParser3FileInDir("www/test_foreach_value_known_source_has_dot.p",
				"@main[]\n" +
						"# реальный минимальный кейс structured foreach source с точкой у value\n" +
						"$users[^table::sql{SELECT id, account_id FROM users}]\n" +
						"^users.foreach[target_user_id;var]{\n" +
						"    $<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_value_known_source_has_dot.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ внутри foreach должен видеть key и value", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'target_user_id', есть: " + names, names.contains("target_user_id"));
		assertFalse("Key-параметр не должен получать точку, есть: " + names, names.contains("target_user_id."));
		assertTrue("Value-параметр должен получать точку от структуры источника, есть: " + names, names.contains("var."));
	}

	public void testForeachKeyParam_dynamicBracketReceiverVisibleInDollarCompletion() {
		createParser3FileInDir("www/test_foreach_dynamic_bracket_receiver_key_param.p",
				"@main[]\n" +
						"# реальный минимальный кейс dynamic bracket receiver foreach\n" +
						"^hash.[$v.id].[$field_name].foreach[tag_id;tag_value]{\n" +
						"\t$tag<caret>\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_foreach_dynamic_bracket_receiver_key_param.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$tag внутри dynamic receiver foreach должен получить completion", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Dynamic receiver foreach должен видеть key-параметр tag_id, есть: " + names,
				names.contains("tag_id"));
		assertTrue("Dynamic receiver foreach должен видеть value-параметр tag_value, есть: " + names,
				names.contains("tag_value"));
		assertEquals("Первый lookup должен быть выбран автоматически",
				elements[0], com.intellij.codeInsight.lookup.LookupManager.getActiveLookup(myFixture.getEditor()).getCurrentItem());
	}

	public void testForeachValueParam_parser430RealArrayValueHasNoDot() {
		createParser3FileInDir("www/parser430_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/430.html\n" +
						"$a[^array::copy[ $.1[v1] $.5[v5] $.6[v6] $.8[v8] ]]\n" +
						"\n" +
						"^a.foreach[k;v]{\n" +
						"\t$<caret>\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser430_real.p");
		assertTrue("Реальный Parser3 430: array foreach должен видеть key-параметр, есть: " + names,
				names.contains("k"));
		assertTrue("Реальный Parser3 430: array foreach должен видеть value-параметр, есть: " + names,
				names.contains("v"));
		assertFalse("Реальный Parser3 430: key-параметр массива не должен получать точку, есть: " + names,
				names.contains("k."));
		assertFalse("Реальный Parser3 430: value-параметр массива без структуры не должен получать точку, есть: " + names,
				names.contains("v."));
	}

	public void testSelectValueParam_parser430RealArrayValueHasNoDot() {
		createParser3FileInDir("www/parser430_select_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/430.html\n" +
						"$a[^array::copy[ $.1[v1] $.5[v5] $.6[v6] $.8[v8] ]]\n" +
						"\n" +
						"2.20 ^show[^a.select[k;v]($k>5)]\n" +
						"2.21 ^show[^a.select[k;v]($k==5)]\n" +
						"2.22 ^show[^a.select[k;v]($v eq 'v6')]\n" +
						"^a.select[k;v]{\n" +
						"\t$<caret>\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser430_select_real.p");
		assertTrue("Реальный Parser3 430: array select должен видеть key-параметр, есть: " + names,
				names.contains("k"));
		assertTrue("Реальный Parser3 430: array select должен видеть value-параметр, есть: " + names,
				names.contains("v"));
		assertFalse("Реальный Parser3 430: key-параметр select не должен получать точку, есть: " + names,
				names.contains("k."));
		assertFalse("Реальный Parser3 430: value-параметр select без структуры не должен получать точку, есть: " + names,
				names.contains("v."));
	}

	public void testSortValueParam_parser431RealArrayValueHasNoDot() {
		createParser3FileInDir("www/parser431_sort_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/431.html\n" +
						"$b[^array::copy[]]\n" +
						"$b.10[] $b.15(false) $b.20[^hash::create[]] $b.25[last]\n" +
						"\n" +
						"3.7 ^b.sort[k;](-$k)\n" +
						"3.8 ^b.sort[;v]{$v}\n" +
						"^b.sort[;v]{\n" +
						"\t$<caret>\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser431_sort_real.p");
		assertTrue("Реальный Parser3 431: array sort должен видеть value-параметр, есть: " + names,
				names.contains("v"));
		assertFalse("Реальный Parser3 431: value-параметр sort для смешанного массива не должен получать точку, есть: " + names,
				names.contains("v."));
	}

	public void testLocals_mainPrefix_noLocalVar() {
		createParser3FileInDir("www/test_locals_main.p",
				"@main[][locals]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[x]\n" +
						"$MAIN:<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_locals_main.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		System.out.println("[TEST] testLocals_mainPrefix_noLocalVar: " + names);
		assertFalse("$MAIN: НЕ должен содержать локальный $var, есть: " + names, names.contains("var"));
	}

	/**
	 * @main[][locals] $var[x] — $self.<caret> НЕ должен показывать $var (он локальный)
	 */
	public void testLocals_selfPrefix_noLocalVar() {
		createParser3FileInDir("www/test_locals_self.p",
				"@main[][locals]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[x]\n" +
						"$self.<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_locals_self.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		System.out.println("[TEST] testLocals_selfPrefix_noLocalVar: " + names);
		assertFalse("$self. НЕ должен содержать локальный $var, есть: " + names, names.contains("var"));
	}

	/**
	 * @main[][locals] $var[x] — ^MAIN:v<caret> НЕ должен показывать $var (он локальный)
	 */
	public void testLocals_caretMainPrefix_noLocalVar() {
		createParser3FileInDir("www/test_locals_caret_main.p",
				"@main[][locals]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[x]\n" +
						"^MAIN:v<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_locals_caret_main.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("^MAIN: НЕ должен содержать локальный $var, есть: " + names, names.contains("var."));
	}

	/**
	 * @main[][locals] $var[x] — ^self.v<caret> НЕ должен показывать $var (он локальный)
	 */
	public void testLocals_caretSelfPrefix_noLocalVar() {
		createParser3FileInDir("www/test_locals_caret_self.p",
				"@main[][locals]\n" +
						"# на основе parser3/tests/176.html\n" +
						"$var[x]\n" +
						"^self.v<caret>"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_locals_caret_self.p");
		myFixture.configureFromExistingVirtualFile(vf);
		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null ? List.of() :
				Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("^self. НЕ должен содержать локальный $var, есть: " + names, names.contains("var."));
	}
	public void testTableCopyDollarCompletion_keepsDotAfterSourceReset() {
		createParser3FileInDir("www/test_table_copy_dollar_completion_keeps_dot_after_source_reset.p",
				"@main[]\n" +
						"# реальный минимальный кейс completion table copy после reset source\n" +
						"$list[^table::create{id\tname\tvalue}]\n" +
						"$list2[^list.select(\n" +
						"\tdef $list.id\n" +
						")]\n" +
						"$list[^list.select(\n" +
						"\tdef $list.id\n" +
						")]\n" +
						"$list[]\n" +
						"$<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_table_copy_dollar_completion_keeps_dot_after_source_reset.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("$ должен видеть list2 как табличную копию", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть 'list2.' с точкой, есть: " + names, names.contains("list2."));
	}

	public void testTableCopy_parser308RealCreateWithOptionsKeepsColumns() {
		createParser3FileInDir("www/parser308_real.p",
				"# на основе parser3/tests/308.html\n" +
						"$t[^table::create{name\n" +
						"\n" +
						"vasya\n" +
						"petya}]\n" +
						"\n" +
						"$v[^table::create[$t;^hash::create[]]]\n" +
						"\n" +
						"^v.menu{\n" +
						"\t$v.<caret>\n" +
						"}\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser308_real.p");
		assertTrue("Реальный Parser3 308: table::create[$t;options] должен сохранить колонку name, есть: " + names,
				names.contains("name"));
	}

	public void testTableCopy_parser348RealCreateWithReverseOptionKeepsColumnsAfterSelfOverride() {
		createParser3FileInDir("www/parser348_real_reverse_copy.p",
				"# на основе parser3/tests/348.html\n" +
						"$t[^table::create{v1\tv2\tv3\n" +
						"a\tb\tc}]\n" +
						"\n" +
						"$t[^table::create[$t; $.reverse(true) ]]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser348_real_reverse_copy.p");
		assertTrue("Реальный Parser3 348: table::create[$t;reverse] должен сохранить колонку v1, есть: " + names,
				names.contains("v1"));
		assertTrue("Реальный Parser3 348: table::create[$t;reverse] должен сохранить колонку v2, есть: " + names,
				names.contains("v2"));
		assertTrue("Реальный Parser3 348: table::create[$t;reverse] должен сохранить колонку v3, есть: " + names,
				names.contains("v3"));
	}

	public void testTableCopy_parser312RealCopyKeepsOriginalColumnsAfterSourceChanges() {
		createParser3FileInDir("www/parser312_real.p",
				"# на основе parser3/tests/312.html\n" +
						"$t[^table::create{c1\tc2\tc3}]\n" +
						"\n" +
						"$copy[^table::create[$t]]\n" +
						"\n" +
						"$t.c1[]\n" +
						"^t.append{a\tb\tc\td\te}\n" +
						"\n" +
						"$copy.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser312_real.p");
		assertTrue("Реальный Parser3 312: копия таблицы должна сохранить c1, есть: " + names,
				names.contains("c1"));
		assertTrue("Реальный Parser3 312: копия таблицы должна сохранить c2, есть: " + names,
				names.contains("c2"));
		assertTrue("Реальный Parser3 312: копия таблицы должна сохранить c3, есть: " + names,
				names.contains("c3"));
		assertFalse("Реальный Parser3 312: копия не должна наследовать новые поля исходной таблицы, есть: " + names,
				names.contains("d"));
	}

	public void testTableDelete_parser312RealDeleteRowsKeepsColumns() {
		createParser3FileInDir("www/parser312_real_delete_rows.p",
				"# на основе parser3/tests/312.html\n" +
						"$t[^table::create{c1\tc2\tc3}]\n" +
						"^t.insert{v0}\n" +
						"^t.append{a\tb\tc\td\te}\n" +
						"^t.offset(-5)\n" +
						"^t.insert[ $.c1[v2] ]\n" +
						"\n" +
						"^t.delete[]\n" +
						"^t.delete[]\n" +
						"^t.delete[]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser312_real_delete_rows.p");
		assertTrue("Реальный Parser3 312: ^table.delete[] не должен удалять колонку c1, есть: " + names,
				names.contains("c1"));
		assertTrue("Реальный Parser3 312: ^table.delete[] не должен удалять колонку c2, есть: " + names,
				names.contains("c2"));
		assertTrue("Реальный Parser3 312: ^table.delete[] не должен удалять колонку c3, есть: " + names,
				names.contains("c3"));
	}

	public void testTableJoin_parser071RealJoinKeepsColumns() {
		createParser3FileInDir("www/parser071_real.p",
				"@main[]\n" +
						"# на основе parser3/tests/071.html\n" +
						"$source[^table::create{a\n" +
						"aa\n" +
						"bb\n" +
						"cc}]\n" +
						"$dest0[^table::create{a\n" +
						"xx\n" +
						"}]\n" +
						"^source.offset(2)\n" +
						"$dest[^table::create[$dest0]]\n" +
						"^dest.join[$source]\n" +
						"$dest.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser071_real.p");
		assertTrue("Реальный Parser3 071: после join должна остаться колонка a, есть: " + names,
				names.contains("a"));
	}

	public void testTableJoin_parser150RealJoinWithOptionsKeepsColumns() {
		createParser3FileInDir("www/parser150_real_join_options.p",
				"# на основе parser3/tests/150.html\n" +
						"$source[^table::create{name\n" +
						"1\n" +
						"2\n" +
						"3}]\n" +
						"\n" +
						"$empty[^table::create{name}]\n" +
						"$dest[^table::create[$empty]]\n" +
						"^dest.join[$source][\n" +
						"\t$.offset(1)\n" +
						"\t$.limit(2)\n" +
						"\t$.reverse(false)\n" +
						"]\n" +
						"\n" +
						"$dest.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser150_real_join_options.p");
		assertTrue("Реальный Parser3 150: после join с options должна остаться колонка name, есть: " + names,
				names.contains("name"));
	}

	public void testTableCellAssign_parser386RealHashValueDoesNotBreakColumns() {
		createParser3FileInDir("www/parser386_real.p",
				"# на основе parser3/tests/386.html\n" +
						"$t[^table::create{c1\tc2\tc3}]\n" +
						"^t.insert[ $.c2(1) ]\n" +
						"^try-catch{ $t.c3[^hash::create[]] }\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser386_real.p");
		assertTrue("Реальный Parser3 386: после записи в ячейку должна остаться колонка c1, есть: " + names,
				names.contains("c1"));
		assertTrue("Реальный Parser3 386: после записи в ячейку должна остаться колонка c2, есть: " + names,
				names.contains("c2"));
		assertTrue("Реальный Parser3 386: после записи в ячейку должна остаться колонка c3, есть: " + names,
				names.contains("c3"));
	}

	public void testTableRename_parser406RealRenameUpdatesColumns() {
		createParser3FileInDir("www/parser406_real.p",
				"# на основе parser3/tests/406.html\n" +
						"$t[^table::create{a\tb\ts\ta\n" +
						"va\tvb\tvc\tvd}]\n" +
						"\n" +
						"^t.rename[b;e]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser406_real.p");
		assertTrue("Реальный Parser3 406: после rename должна быть колонка e, есть: " + names,
				names.contains("e"));
		assertFalse("Реальный Parser3 406: после rename старая колонка b не должна оставаться, есть: " + names,
				names.contains("b"));
	}

	public void testTableRename_parser406RealHashRenameUpdatesColumns() {
		createParser3FileInDir("www/parser406_real_hash_rename.p",
				"# на основе parser3/tests/406.html\n" +
						"$t[^table::create{a\tb\ts\ta\n" +
						"va\tvb\tvc\tvd}]\n" +
						"\n" +
						"^t.rename[b;e]\n" +
						"^t.rename[ $.e[] $.a[z] $.z[a] ]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser406_real_hash_rename.p");
		assertTrue("Реальный Parser3 406: после hash-rename должна быть колонка z, есть: " + names,
				names.contains("z"));
		assertFalse("Реальный Parser3 406: после hash-rename колонка e должна быть удалена, есть: " + names,
				names.contains("e"));
		assertFalse("Реальный Parser3 406: после hash-rename старая колонка a не должна оставаться, есть: " + names,
				names.contains("a"));
	}

	public void testHashRename_parser414RealRenameUpdatesKeys() {
		createParser3FileInDir("www/parser414_real.p",
				"# на основе parser3/tests/414.html\n" +
						"$demo[\n" +
						"\t$.a[1]\n" +
						"\t$.b[2]\n" +
						"\t$.c[3]\n" +
						"\t$.d[4]\n" +
						"]\n" +
						"\n" +
						"$h[^hash::create[$demo]]\n" +
						"^h.rename[b;x]\n" +
						"\n" +
						"$h.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser414_real.p");
		assertTrue("Реальный Parser3 414: после rename должен быть ключ x, есть: " + names,
				names.contains("x"));
		assertFalse("Реальный Parser3 414: после rename старый ключ b не должен оставаться, есть: " + names,
				names.contains("b"));
	}

	public void testTableCreateOptions_parser426RealLimitOffsetKeepsColumns() {
		createParser3FileInDir("www/parser426_real.p",
				"# на основе parser3/tests/426.html\n" +
						"$t[^table::create{data\n" +
						"data1\n" +
						"data2\n" +
						"data3\n" +
						"data4}]\n" +
						"\n" +
						"$b[^table::create[$t; $.limit(1) $.offset(1) ]]\n" +
						"\n" +
						"$b.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser426_real.p");
		assertTrue("Реальный Parser3 426: table::create[$t;limit/offset] должен сохранить колонку data, есть: " + names,
				names.contains("data"));
	}

	public void testTableColumns_parser168RealColumnsMethodReturnsColumnTable() {
		createParser3FileInDir("www/parser168_real_columns_default.p",
				"# на основе parser3/tests/168.html\n" +
						"$tData[^table::create{a\tb1\tzigi}]\n" +
						"\n" +
						"$tColumn[^tData.columns[]]\n" +
						"\n" +
						"$tColumn.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser168_real_columns_default.p");
		assertTrue("Реальный Parser3 168: ^table.columns[] должен вернуть таблицу с колонкой column, есть: " + names,
				names.contains("column"));
	}

	public void testTableColumns_parser168RealColumnsMethodUsesCustomColumnName() {
		createParser3FileInDir("www/parser168_real_columns_custom.p",
				"# на основе parser3/tests/168.html\n" +
						"$tData[^table::create{a\tb1\tzigi}]\n" +
						"\n" +
						"$tColumn[^tData.columns[zzz]]\n" +
						"\n" +
						"$tColumn.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser168_real_columns_custom.p");
		assertTrue("Реальный Parser3 168: ^table.columns[zzz] должен вернуть таблицу с колонкой zzz, есть: " + names,
				names.contains("zzz"));
		assertFalse("Реальный Parser3 168: для ^table.columns[zzz] не должна оставаться колонка column, есть: " + names,
				names.contains("column"));
	}

	public void testTableCreateSeparator_parser035RealCommaColumnsVisible() {
		createParser3FileInDir("www/parser035_real.p",
				"# на основе parser3/tests/035.html\n" +
						"$t[^table::create{a,b\n" +
						"1,2}[$.separator[,]]]\n" +
						"\n" +
						"$t.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser035_real.p");
		assertTrue("Реальный Parser3 035: separator[,] должен показать колонку a, есть: " + names,
				names.contains("a"));
		assertTrue("Реальный Parser3 035: separator[,] должен показать колонку b, есть: " + names,
				names.contains("b"));
		assertFalse("Реальный Parser3 035: separator[,] не должен оставлять колонку a,b целиком, есть: " + names,
				names.contains("a,b"));
	}

	public void testTableCreateEncloser_parser350RealQuotedColumnsVisible() {
		createParser3FileInDir("www/parser350_real.p",
				"# на основе parser3/tests/350.html\n" +
						"$cfg[^table::create{first,\"second\"\n" +
						"one,two}[\n" +
						"\t$.separator[,]\n" +
						"\t$.encloser[\"]\n" +
						"]]\n" +
						"\n" +
						"$cfg.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser350_real.p");
		assertTrue("Реальный Parser3 350: encloser должен показать колонку first, есть: " + names,
				names.contains("first"));
		assertTrue("Реальный Parser3 350: encloser должен показать колонку second без кавычек, есть: " + names,
				names.contains("second"));
		assertFalse("Реальный Parser3 350: encloser не должен оставлять кавычки в имени колонки, есть: " + names,
				names.contains("\"second\""));
	}

	public void testArrayDelete_parser432RealDeleteRemovesKey() {
		createParser3FileInDir("www/parser432_real.p",
				"# на основе parser3/tests/432.html\n" +
						"$a[^array::copy[\n" +
						"\t$.1[a]\n" +
						"\t$.2[b]\n" +
						"]]\n" +
						"^a.delete(1)\n" +
						"\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser432_real.p");
		assertTrue("Реальный Parser3 432: после delete должен остаться ключ 2, есть: " + names,
				names.contains("2"));
		assertFalse("Реальный Parser3 432: после delete удалённый ключ 1 не должен оставаться, есть: " + names,
				names.contains("1"));
	}

	public void testHashDelete_parser439RealDeleteRemovesKey() {
		createParser3FileInDir("www/parser439_real.p",
				"# на основе parser3/tests/439.html\n" +
						"$h[\n" +
						"\t$.0[v0]\n" +
						"\t$.1[v1]\n" +
						"\t$.2[v2]\n" +
						"]\n" +
						"$o[$h]\n" +
						"^o.delete[1]\n" +
						"\n" +
						"$o.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser439_real.p");
		assertTrue("Реальный Parser3 439: после delete должен остаться ключ 2, есть: " + names,
				names.contains("2"));
		assertFalse("Реальный Parser3 439: после delete удалённый ключ 1 не должен оставаться, есть: " + names,
				names.contains("1"));
	}

	public void testHashSub_parser281RealSubRemovesKeysFromOtherHash() {
		createParser3FileInDir("www/parser281_real_hash_sub.p",
				"# на основе parser3/tests/281.html\n" +
						"$h[ $.key[value] ]\n" +
						"$h.k[v]\n" +
						"$h.k2[v2]\n" +
						"$h2[ $.k[v] ]\n" +
						"\n" +
						"^h.sub[$h2]\n" +
						"\n" +
						"$h.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser281_real_hash_sub.p");
		assertTrue("Реальный Parser3 281: после ^h.sub[$h2] ключ key должен остаться, есть: " + names,
				names.contains("key"));
		assertTrue("Реальный Parser3 281: после ^h.sub[$h2] ключ k2 должен остаться, есть: " + names,
				names.contains("k2"));
		assertFalse("Реальный Parser3 281: после ^h.sub[$h2] ключ k должен исчезнуть, есть: " + names,
				names.contains("k"));
	}

	public void testHashCreate_parser281RealCopyKeepsOriginalKeysAfterSourceChanges() {
		createParser3FileInDir("www/parser281_real_hash_copy.p",
				"# на основе parser3/tests/281.html\n" +
						"$h[ $.key[value] ]\n" +
						"$h2[^hash::create[$h]]\n" +
						"\n" +
						"$h.k[v]\n" +
						"$h.k2[v2]\n" +
						"\n" +
						"$h2.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser281_real_hash_copy.p");
		assertTrue("Реальный Parser3 281: копия через ^hash::create[$h] должна сохранить key, есть: " + names,
				names.contains("key"));
		assertFalse("Реальный Parser3 281: копия через ^hash::create[$h] не должна наследовать поздний ключ k, есть: " + names,
				names.contains("k"));
		assertFalse("Реальный Parser3 281: копия через ^hash::create[$h] не должна наследовать поздний ключ k2, есть: " + names,
				names.contains("k2"));
	}

	public void testHashCreateMethod_parser427RealCreateAddsKeys() {
		createParser3FileInDir("www/parser427_real_hash_create_method.p",
				"# на основе parser3/tests/427.html\n" +
						"$h[ $.1[1] $.2[2] ]\n" +
						"\n" +
						"^h.create[ $.3[3] ]\n" +
						"\n" +
						"$h.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser427_real_hash_create_method.p");
		assertTrue("Реальный Parser3 427: ^hash.create[...] должен сохранить старый ключ 1, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 427: ^hash.create[...] должен сохранить старый ключ 2, есть: " + names,
				names.contains("2"));
		assertTrue("Реальный Parser3 427: ^hash.create[...] должен добавить ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testArrayCopyMethod_parser427RealCopyAddsKeys() {
		createParser3FileInDir("www/parser427_real_array_copy_method.p",
				"# на основе parser3/tests/427.html\n" +
						"$a[1;2]\n" +
						"\n" +
						"^a.copy[ $.3[3] ]\n" +
						"\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser427_real_array_copy_method.p");
		assertTrue("Реальный Parser3 427: ^array.copy[...] должен сохранить ключ 0, есть: " + names,
				names.contains("0"));
		assertTrue("Реальный Parser3 427: ^array.copy[...] должен сохранить ключ 1, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 427: ^array.copy[...] должен добавить ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testArrayCreateMethod_parser427RealCreateAddsKeys() {
		createParser3FileInDir("www/parser427_real_array_create_method.p",
				"# на основе parser3/tests/427.html\n" +
						"$a[1;2]\n" +
						"\n" +
						"^a.create[ $.3[3] ]\n" +
						"\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser427_real_array_create_method.p");
		assertTrue("Реальный Parser3 427: ^array.create[...] должен сохранить ключ 0, есть: " + names,
				names.contains("0"));
		assertTrue("Реальный Parser3 427: ^array.create[...] должен сохранить ключ 1, есть: " + names,
				names.contains("1"));
		assertTrue("Реальный Parser3 427: ^array.create[...] должен добавить ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testArrayJoin_parser430RealJoinAddsHashKeys() {
		createParser3FileInDir("www/parser430_real_array_join_hash.p",
				"# на основе parser3/tests/430.html\n" +
						"$a[^array::create[]]\n" +
						"\n" +
						"^a.join[ $.2[over] ]\n" +
						"\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser430_real_array_join_hash.p");
		assertTrue("Реальный Parser3 430: ^array.join[...] должен добавить ключ 2, есть: " + names,
				names.contains("2"));
	}

	public void testArrayKeys_parser431RealKeysMethodReturnsColumnTable() {
		createParser3FileInDir("www/parser431_real_array_keys.p",
				"# на основе parser3/tests/431.html\n" +
						"$a[^array::copy[ $.5[v5] $.7[v7] $.10[v10]  $.12[v12] ]]\n" +
						"\n" +
						"$keys[^a.keys[column]]\n" +
						"\n" +
						"$keys.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser431_real_array_keys.p");
		assertTrue("Реальный Parser3 431: ^array.keys[column] должен вернуть таблицу с колонкой column, есть: " + names,
				names.contains("column"));
	}

	public void testArrayKeys_parser431RealKeysMethodReturnsDefaultKeyColumn() {
		createParser3FileInDir("www/parser431_real_array_keys_default.p",
				"# на основе parser3/tests/431.html\n" +
						"$a[^array::copy[ $.5[v5] $.7[v7] $.10[v10]  $.12[v12] ]]\n" +
						"\n" +
						"$keys[^a.keys[]]\n" +
						"\n" +
						"$keys.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser431_real_array_keys_default.p");
		assertTrue("Реальный Parser3 431: ^array.keys[] должен вернуть таблицу с колонкой key, есть: " + names,
				names.contains("key"));
	}

	public void testArrayRemove_parser431RealCopyKeepsLocalKeysAfterRemove() {
		createParser3FileInDir("www/parser431_real.p",
				"# на основе parser3/tests/431.html\n" +
						"$b[^array::copy[\n" +
						"\t$.5[v5]\n" +
						"\t$.7[v7]\n" +
						"\t$.10[v10]\n" +
						"\t$.12[v12]\n" +
						"]]\n" +
						"$c[^array::copy[$b]]\n" +
						"$c.10[] $c.15(false) $c.20[^hash::create[]] $c.25[last]\n" +
						"^c.remove(10)\n" +
						"\n" +
						"$c.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser431_real.p");
		assertTrue("Реальный Parser3 431: после remove должен остаться локальный ключ 15, есть: " + names,
				names.contains("15"));
		assertTrue("Реальный Parser3 431: после remove должен остаться локальный ключ 25, есть: " + names,
				names.contains("25"));
		assertFalse("Реальный Parser3 431: после remove удалённый ключ 10 не должен оставаться, есть: " + names,
				names.contains("10"));
	}

	public void testArraySet_parser435RealSetAddsKeys() {
		createParser3FileInDir("www/parser435_real.p",
				"# на основе parser3/tests/435.html\n" +
						"$a[v1;v2;$void;v5]\n" +
						"$a.8[v6] $a.10[v7]\n" +
						"\n" +
						"^a.set[first;first]\n" +
						"^a.set(3)[set3]\n" +
						"\n" +
						"$a.<caret>\n"
		);

		List<String> names = getCompletionsFromExistingFile("www/parser435_real.p");
		assertTrue("Реальный Parser3 435: set[first;...] должен добавить ключ first, есть: " + names,
				names.contains("first"));
		assertTrue("Реальный Parser3 435: set(3)[...] должен добавить ключ 3, есть: " + names,
				names.contains("3"));
	}

	public void testHtmlDollarCompletion_replacesWholeVariableWithoutCorruption() {
		createParser3FileInDir("www/test_html_dollar_completion_replaces_whole_variable_without_corruption.p",
				"# реальный минимальный кейс HTML dollar completion без порчи текста\n" +
						"$mainCnt(^int:sql{SELECT COUNT(*) FROM url_checks})\n" +
						"<pre>main: $main<caret>, credo: $credoCnt</pre>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_html_dollar_completion_replaces_whole_variable_without_corruption.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В HTML-контексте должны быть варианты completion для $main", elements);

		LookupElement mainCnt = Arrays.stream(elements)
				.filter(e -> "mainCnt".equals(e.getLookupString()))
				.findFirst()
				.orElse(null);
		assertNotNull("Должен быть lookup element 'mainCnt'", mainCnt);

		myFixture.getLookup().setCurrentItem(mainCnt);
		myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("После вставки должен подставиться полный идентификатор: " + text,
				text.contains("<pre>main: $mainCnt, credo: $credoCnt</pre>"));
		assertFalse("После вставки не должно оставаться битого текста: " + text,
				text.contains("$mainmainCnt"));
	}

	public void testHtmlDollarHashCompletion_opensKeysPopupAfterDotInsert() throws Throwable {
		String content =
				"@main[]\n" +
						"# реальный минимальный кейс HTML dollar completion после вставки переменной с точкой\n" +
						"$user[\n" +
						"\t$.name[]\n" +
						"\t$.value[]\n" +
						"]\n" +
						"\n" +
						"<tr>\n" +
						"\t<td>$u<caret></td>\n" +
						"</tr>\n";
		createParser3FileInDir("www/errors/5.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/5.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.complete(CompletionType.BASIC);
			selectCompletionByEnter("user.");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались delayed auto-popup actions", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались delayed auto-popup actions после HTML restore", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("После вставки должна быть переменная с точкой внутри HTML: " + text,
				text.contains("<td>$user.</td>"));

		int caretOffset = myFixture.getEditor().getCaretModel().getOffset();
		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После вставки $user. внутри HTML должен автоматически открыться popup с ключами; caret=" +
				caretOffset + ", text=\n" + text, activeLookup);
		assertTrue("Popup после $user. должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после $user. должен содержать name, есть: " + names, names.contains("name"));
		assertTrue("Popup после $user. должен содержать value, есть: " + names, names.contains("value"));
		assertFalse("Popup после $user. не должен быть пустым", names.isEmpty());
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт popup", names.get(0), selected.getLookupString());
	}

	public void testVariableDotCompletionRanksHashKeysAboveUserTemplates() {
		Parser3UserTemplate foreachTemplate = createUserTemplate(
				"foreach",
				"Перебор элементов массива или хеша",
				".foreach[key;value]{\n\t<CURSOR>\n}"
		);

		withUserTemplates(List.of(foreachTemplate), () -> {
			createParser3FileInDir("www/user_template_priority_hash_keys.p",
					"@main[]\n" +
							"$person[\n" +
							"\t$.login[]\n" +
							"\t$.person_id[]\n" +
							"\t$.fields[^hash::create[]]\n" +
							"]\n" +
							"\n" +
							"^person.<caret>\n"
			);
			VirtualFile vf = myFixture.findFileInTempDir("www/user_template_priority_hash_keys.p");
			myFixture.configureFromExistingVirtualFile(vf);

			myFixture.complete(CompletionType.BASIC);
			LookupElement[] elements = myFixture.getLookupElements();
			assertNotNull("После ^person. должны быть варианты completion", elements);
			List<String> names = Arrays.stream(elements)
					.map(LookupElement::getLookupString)
					.collect(Collectors.toList());

			int loginIndex = names.indexOf("login.");
			int personIdIndex = names.indexOf("person_id.");
			int foreachIndex = names.indexOf("foreach[]");

			assertTrue("Hash key login. должен быть в completion, есть: " + names, loginIndex >= 0);
			assertTrue("Hash key person_id. должен быть в completion, есть: " + names, personIdIndex >= 0);
			assertTrue("Пользовательский шаблон .foreach[] должен быть в completion, есть: " + names, foreachIndex >= 0);
			assertTrue("Hash key login должен быть выше пользовательского шаблона, есть: " + names,
					loginIndex < foreachIndex);
			assertTrue("Hash key person_id должен быть выше пользовательского шаблона, есть: " + names,
					personIdIndex < foreachIndex);
			assertFalse("Пользовательский шаблон не должен быть первым пунктом, есть: " + names,
					"foreach[]".equals(names.get(0)));
		});
	}

	public void testSqlInjectedMethodCompletion_savedPrefixKeepsObjectMethods() {
		createParser3FileInDir("www/errors_1_real_sql_injected_saved_prefix.p",
				"@main[]\n" +
						"# errors/1.p: реальный минимальный SQL injected saved-prefix completion\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for<caret>)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.foreach>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_sql_injected_saved_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В injected SQL completion после сохранённого префикса for должен показывать методы hash", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В injected SQL для ^data.for должен быть foreach, есть: " + names, names.contains("foreach"));
	}

	public void testSqlInjectedParser3IfPrefixDoesNotShowSqlDefaultKeyword() {
		createParser3FileInDir("www/sql_injected_if_no_sql_default.p",
				"@main[]\n" +
						"# реальный минимальный SQL-кейс: SQL completion не должен лезть внутрь Parser3 ^if(...)\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, user_id\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\t^if(def<caret>\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_if_no_sql_default.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		List<String> names = elements == null
				? List.of()
				: Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertFalse("SQL keyword default не должен показываться внутри Parser3 ^if(...), есть: " + names,
				names.contains("default"));
	}

	public void testSqlInjectedParser3IfAutoPopupConfidenceSkipsSqlKeywordCompletion() {
		createParser3FileInDir("www/sql_injected_if_autopopup_confidence.p",
				"@main[]\n" +
						"# реальный минимальный SQL auto-popup кейс: SQL completion не должен стартовать внутри ^if(...)\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, user_id\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\t^if(def<caret>\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_if_autopopup_confidence.p");
		myFixture.configureFromExistingVirtualFile(vf);

		int offset = myFixture.getEditor().getCaretModel().getOffset();
		com.intellij.psi.PsiElement contextElement = myFixture.getFile().findElementAt(Math.max(0, offset - 1));
		assertNotNull("В SQL-блоке должен быть PSI element перед caret", contextElement);
		com.intellij.util.ThreeState decision =
				new ru.artlebedev.parser3.lang.Parser3CompletionConfidence()
						.shouldSkipAutopopup(contextElement, myFixture.getFile(), offset);
		assertEquals("SQL auto-popup должен подавляться внутри Parser3 ^if(...)", com.intellij.util.ThreeState.YES, decision);
	}

	public void testSqlInjectedOneLineSqlKeywordAutoPopup() throws Throwable {
		createParser3FileInDir("www/errors/1_sql_one_line_autopopup.p",
				"@main[]\n" +
						"$list[^table::sql{SELECT id, name FROM users <caret>}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/1_sql_one_line_autopopup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		typeWithAutoPopup("WHE", "Не дождались SQL popup после WHE в однострочном table::sql{}");

		LookupImpl lookup = assertActiveLookupImpl("SQL popup после WHE в однострочном table::sql{}");
		assertActiveLookupFirstItemSelected("SQL popup после WHE в однострочном table::sql{}", lookup);
		List<String> names = getLookupNames(lookup);
		assertTrue("SQL popup после WHE должен содержать WHERE, есть: " + names,
				names.stream().anyMatch(name -> "WHERE".equalsIgnoreCase(name)));
	}

	public void testSqlInjectedNestedInIfArgumentAutoPopup() throws Throwable {
		createParser3FileInDir("www/errors/1_sql_nested_if_argument_autopopup.p",
				"@main[]\n" +
						"^if(!^int:sql{<caret>})\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/1_sql_nested_if_argument_autopopup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		typeWithAutoPopup("sel", "Не дождались SQL popup после sel внутри ^if(!^int:sql{})");

		LookupImpl lookup = assertActiveLookupImpl("SQL popup после sel внутри ^if(!^int:sql{})");
		assertActiveLookupFirstItemSelected("SQL popup после sel внутри ^if(!^int:sql{})", lookup);
		List<String> names = getLookupNames(lookup);
		assertTrue("SQL popup после sel должен содержать SELECT, есть: " + names,
				names.stream().anyMatch(name -> "SELECT".equalsIgnoreCase(name)));
	}

	public void testSqlInjectedSqlKeywordAutoPopupDoesNotCrashAfterEditorChange() throws Throwable {
		createParser3FileInDir("www/errors/1_sql_delayed_autopopup_stale_editor.p",
				"@main[]\n" +
						"$list[^table::sql{SELECT id, name FROM users <caret>}]\n"
		);
		VirtualFile sqlFile = myFixture.findFileInTempDir("www/errors/1_sql_delayed_autopopup_stale_editor.p");
		VirtualFile otherFile = createParser3FileInDir("www/errors/1_sql_delayed_autopopup_other.p",
				"@main[]\n" +
						"$value[test]\n"
		);
		myFixture.configureFromExistingVirtualFile(sqlFile);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("W");
			myFixture.configureFromExistingVirtualFile(otherFile);
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались delayed actions после SQL auto-popup и смены editor", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		assertNoActiveLookup("После смены editor не должен открываться поздний SQL popup");
		assertTrue("Тест должен остаться в другом файле после delayed SQL auto-popup",
				myFixture.getFile().getVirtualFile() == otherFile);
	}

	public void testSqlInjectedDollarVariableAutoPopupInsideIfArgumentDoesNotCrash() throws Throwable {
		createParser3FileInDir("www/sql_injected_if_dollar_variable_autopopup.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.xxx[]\n" +
						"\t$.yyy[]\n" +
						"]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\t*\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\t^if(def <caret>)\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_if_dollar_variable_autopopup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		TestModeFlags.runWithFlag(CompletionAutoPopupHandler.ourTestingAutopopup, Boolean.TRUE, () -> {
			myFixture.type("$da");
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
			try {
				AutoPopupController.getInstance(getProject()).waitForDelayedActions(5, TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException e) {
				throw new AssertionError("Не дождались popup переменных после $da внутри SQL ^if(def ...)", e);
			}
			com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
		});

		Lookup activeLookup = LookupManager.getActiveLookup(myFixture.getEditor());
		assertNotNull("После $da внутри SQL ^if(def ...) должен открыться popup переменных", activeLookup);
		assertTrue("Popup после SQL $da должен быть LookupImpl", activeLookup instanceof LookupImpl);
		waitForDefaultLookupSelection((LookupImpl) activeLookup);
		List<String> names = activeLookup.getItems().stream()
				.map(LookupElement::getLookupString)
				.collect(Collectors.toList());
		assertTrue("Popup после SQL $da должен содержать переменную data, есть: " + names,
				names.contains("data."));
		LookupElement selected = activeLookup.getCurrentItem();
		assertNotNull("После открытия SQL popup первый пункт должен быть выбран", selected);
		assertEquals("Выбранным должен быть первый пункт SQL popup", names.get(0), selected.getLookupString());
	}

	public void testSqlInjectedBuiltinEnvPropertyInsertDoesNotCutHostText() {
		createParser3FileInDir("www/sql_injected_env_property_insert_keeps_host_text.p",
				"@create[]\n" +
						"^void:sql{\n" +
						"\tINSERT INTO\n" +
						"\t\talbums\n" +
						"\tSET\n" +
						"\t\tperson_id = '$MAIN:person.person_id',\n" +
						"\t\tlogin = '$MAIN:person.login',\n" +
						"\t\tip_create = '$env:<caret>'\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_env_property_insert_keeps_host_text.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("REMOTE_ADDR");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка $env:REMOTE_ADDR не должна резать предыдущую строку person_id: " + text,
				text.contains("person_id = '$MAIN:person.person_id',"));
		assertTrue("Вставка $env:REMOTE_ADDR не должна резать строку login: " + text,
				text.contains("login = '$MAIN:person.login',"));
		assertTrue("REMOTE_ADDR должен вставиться только в текущий SQL literal: " + text,
				text.contains("ip_create = '$env:REMOTE_ADDR'"));
		assertFalse("После вставки не должен оставаться набранный префикс рядом с lookup: " + text,
				text.contains("$env:REMOTE_ADDRREMOTE_ADDR"));
	}

	public void testSqlInjectedDollarMainVariableInsertKeepsMainPrefix() {
		createParser3FileInDir("www/sql_injected_main_variable_insert_keeps_prefix.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"\n" +
						"@mod_code_delete[]\n" +
						"$photo[^table::sql{SELECT id, item_id FROM items WHERE uid = '$form:uid'}]\n" +
						"^if(!^int:sql{SELECT COUNT(*) FROM items WHERE id = '$photo.item_id' AND person_id = '$MAIN:pe<caret>'})\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_main_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("SQL popup после вставки $MAIN:person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $MAIN:pe внутри SQL должна сохранить MAIN-префикс: " + text,
				text.contains("person_id = '$MAIN:person.'"));
		assertFalse("Вставка person. не должна превращать $MAIN:pe в $MAIN:.: " + text,
				text.contains("$MAIN:."));
		assertTrue("Вставка person. не должна резать предыдущую строку SQL: " + text,
				text.contains("$photo[^table::sql{SELECT id, item_id FROM items WHERE uid = '$form:uid'}]"));
	}

	public void testSqlInjectedDollarSelfMainVariableInsertOpensKeysPopup() {
		createParser3FileInDir("www/sql_injected_self_main_variable_insert_opens_keys_popup.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"^void:sql{\n" +
						"\tINSERT INTO\n" +
						"\t\tusers\n" +
						"\tSET\n" +
						"\t\tlogin = '$self.pe<caret>'\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_self_main_variable_insert_opens_keys_popup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("SQL popup после вставки $self.person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $self.pe внутри SQL должна сохранить self-префикс: " + text,
				text.contains("login = '$self.person.'"));
		assertFalse("Вставка person. не должна превращать $self.pe в $self.: " + text,
				text.contains("login = '$self.'"));
	}

	public void testSqlInjectedDollarMainReceiverInsertKeepsHostText() {
		createParser3FileInDir("www/sql_injected_main_receiver_insert_keeps_host_text.p",
				"@main[]\n" +
						"^void:sql{\n" +
						"\tSELECT\n" +
						"\t\tid\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tperson_id = '$MA<caret>'\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_main_receiver_insert_keeps_host_text.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("MAIN:");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка MAIN: после $MA внутри SQL должна сохранить $-префикс: " + text,
				text.contains("person_id = '$MAIN:'"));
		assertTrue("Вставка MAIN: не должна резать SELECT: " + text,
				text.contains("\tSELECT\n"));
		assertFalse("После вставки MAIN: не должен оставаться старый префикс MA: " + text,
				text.contains("$MAIN:MA"));
	}

	public void testSqlInjectedCaretMainVariableInsertKeepsMainPrefix() {
		createParser3FileInDir("www/sql_injected_caret_main_variable_insert_keeps_prefix.p",
				"@main[]\n" +
						"$MAIN:person[^hash::create[]]\n" +
						"\n" +
						"@check[]\n" +
						"^void:sql{\n" +
						"\tSELECT\n" +
						"\t\tid\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\t^if(^MAIN:pe<caret>)\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_caret_main_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("person.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после ^MAIN:pe внутри SQL должна сохранить MAIN-префикс: " + text,
				text.contains("^if(^MAIN:person.)"));
		assertFalse("Вставка person. не должна превращать ^MAIN:pe в ^MAIN:.: " + text,
				text.contains("^MAIN:."));
		assertTrue("Вставка person. не должна резать строку SELECT: " + text,
				text.contains("\tSELECT\n"));
	}

	public void testSqlInjectedDollarSelfVariableInsertKeepsSelfPrefix() {
		createParser3FileInDir("www/sql_injected_self_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"Test\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[\n" +
						"\t$.user_id[]\n" +
						"]\n" +
						"^void:sql{\n" +
						"\tSELECT\n" +
						"\t\tid\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tuser_id = '$self.us<caret>'\n" +
						"}\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_self_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("user.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка user. после $self.us внутри SQL должна сохранить self-префикс: " + text,
				text.contains("user_id = '$self.user.'"));
		assertFalse("Вставка user. не должна превращать $self.us в $self.: " + text,
				text.contains("user_id = '$self.'"));
		assertTrue("Вставка user. не должна резать строку SELECT: " + text,
				text.contains("\tSELECT\n"));
	}

	public void testHtmlInjectedDollarMainVariableInsertKeepsMainPrefix() {
		createParser3FileInDir("www/html_injected_main_variable_insert_keeps_prefix.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"<div data-user=\"$MAIN:pe<caret>\">test</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_main_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("HTML popup после вставки $MAIN:person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $MAIN:pe внутри HTML должна сохранить MAIN-префикс: " + text,
				text.contains("<div data-user=\"$MAIN:person.\">test</div>"));
		assertFalse("Вставка person. не должна превращать $MAIN:pe в $MAIN:. внутри HTML: " + text,
				text.contains("$MAIN:."));
		assertTrue("Вставка person. не должна резать HTML-тег: " + text,
				text.contains("</div>"));
	}

	public void testHtmlInjectedDollarSelfMainVariableInsertOpensKeysPopup() {
		createParser3FileInDir("www/html_injected_self_main_variable_insert_opens_keys_popup.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"<div data-user=\"$self.pe<caret>\">test</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_self_main_variable_insert_opens_keys_popup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("HTML popup после вставки $self.person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $self.pe внутри HTML должна сохранить self-префикс: " + text,
				text.contains("<div data-user=\"$self.person.\">test</div>"));
		assertFalse("Вставка person. не должна превращать $self.pe в $self. внутри HTML: " + text,
				text.contains("data-user=\"$self.\""));
	}

	public void testHtmlInjectedDollarSelfVariableInsertKeepsSelfPrefix() {
		createParser3FileInDir("www/html_injected_self_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"Test\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[\n" +
						"\t$.user_id[]\n" +
						"]\n" +
						"<span data-user=\"$self.us<caret>\">test</span>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_self_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("user.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка user. после $self.us внутри HTML должна сохранить self-префикс: " + text,
				text.contains("<span data-user=\"$self.user.\">test</span>"));
		assertFalse("Вставка user. не должна превращать $self.us в $self. внутри HTML: " + text,
				text.contains("data-user=\"$self.\""));
		assertTrue("Вставка user. не должна резать HTML-тег: " + text,
				text.contains("</span>"));
	}

	public void testHtmlInjectedDollarBaseVariableInsertKeepsBasePrefix() {
		createParser3FileInDir("www/html_injected_base_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"$self.profile[\n" +
						"\t$.login[]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildTest\n" +
						"\n" +
						"@BASE\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"<a data-profile=\"$BASE:pro<caret>\">test</a>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_base_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("profile.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка profile. после $BASE:pro внутри HTML должна сохранить BASE-префикс: " + text,
				text.contains("<a data-profile=\"$BASE:profile.\">test</a>"));
		assertFalse("Вставка profile. не должна превращать $BASE:pro в $BASE:. внутри HTML: " + text,
				text.contains("$BASE:."));
		assertTrue("Вставка profile. не должна резать HTML-тег: " + text,
				text.contains("</a>"));
	}

	public void testCssInjectedDollarMainVariableInsertKeepsMainPrefix() {
		createParser3FileInDir("www/css_injected_main_variable_insert_keeps_prefix.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"<style>\n" +
						".item { content: \"$MAIN:pe<caret>\"; }\n" +
						"</style>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/css_injected_main_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("CSS popup после вставки $MAIN:person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $MAIN:pe внутри CSS должна сохранить MAIN-префикс: " + text,
				text.contains(".item { content: \"$MAIN:person.\"; }"));
		assertFalse("Вставка person. не должна превращать $MAIN:pe в $MAIN:. внутри CSS: " + text,
				text.contains("$MAIN:."));
		assertTrue("Вставка person. не должна резать style-блок: " + text,
				text.contains("</style>"));
	}

	public void testCssInjectedDollarSelfMainVariableInsertOpensKeysPopup() {
		createParser3FileInDir("www/css_injected_self_main_variable_insert_opens_keys_popup.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.login[test]\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"<style>\n" +
						".item { content: \"$self.pe<caret>\"; }\n" +
						"</style>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/css_injected_self_main_variable_insert_opens_keys_popup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		assertDotInsertOpenedKeyPopup("CSS popup после вставки $self.person.", "person.", "login", "person_id");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $self.pe внутри CSS должна сохранить self-префикс: " + text,
				text.contains(".item { content: \"$self.person.\"; }"));
		assertFalse("Вставка person. не должна превращать $self.pe в $self. внутри CSS: " + text,
				text.contains("content: \"$self.\""));
	}

	public void testCssInjectedDollarSelfVariableInsertKeepsSelfPrefix() {
		createParser3FileInDir("www/css_injected_self_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"Test\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[\n" +
						"\t$.user_id[]\n" +
						"]\n" +
						"<style>\n" +
						".item { content: \"$self.us<caret>\"; }\n" +
						"</style>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/css_injected_self_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("user.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка user. после $self.us внутри CSS должна сохранить self-префикс: " + text,
				text.contains(".item { content: \"$self.user.\"; }"));
		assertFalse("Вставка user. не должна превращать $self.us в $self. внутри CSS: " + text,
				text.contains("content: \"$self.\""));
		assertTrue("Вставка user. не должна резать style-блок: " + text,
				text.contains("</style>"));
	}

	public void testCssInjectedDollarBaseVariableInsertKeepsBasePrefix() {
		createParser3FileInDir("www/css_injected_base_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"$self.profile[\n" +
						"\t$.login[]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildTest\n" +
						"\n" +
						"@BASE\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"<style>\n" +
						".item { content: \"$BASE:pro<caret>\"; }\n" +
						"</style>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/css_injected_base_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("profile.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка profile. после $BASE:pro внутри CSS должна сохранить BASE-префикс: " + text,
				text.contains(".item { content: \"$BASE:profile.\"; }"));
		assertFalse("Вставка profile. не должна превращать $BASE:pro в $BASE:. внутри CSS: " + text,
				text.contains("$BASE:."));
		assertTrue("Вставка profile. не должна резать style-блок: " + text,
				text.contains("</style>"));
	}

	public void testJsInjectedDollarMainVariableInsertKeepsMainPrefix() {
		createParser3FileInDir("www/js_injected_main_variable_insert_keeps_prefix.p",
				"@main[]\n" +
						"$MAIN:person[\n" +
						"\t$.person_id[]\n" +
						"]\n" +
						"<script>\n" +
						"const value = \"$MAIN:pe<caret>\";\n" +
						"</script>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/js_injected_main_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("person.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка person. после $MAIN:pe внутри JS должна сохранить MAIN-префикс: " + text,
				text.contains("const value = \"$MAIN:person.\";"));
		assertFalse("Вставка person. не должна превращать $MAIN:pe в $MAIN:. внутри JS: " + text,
				text.contains("$MAIN:."));
		assertTrue("Вставка person. не должна резать script-блок: " + text,
				text.contains("</script>"));
	}

	public void testJsInjectedDollarSelfVariableInsertKeepsSelfPrefix() {
		createParser3FileInDir("www/js_injected_self_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"Test\n" +
						"\n" +
						"@create[]\n" +
						"$self.user[\n" +
						"\t$.user_id[]\n" +
						"]\n" +
						"<script>\n" +
						"const value = \"$self.us<caret>\";\n" +
						"</script>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/js_injected_self_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("user.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка user. после $self.us внутри JS должна сохранить self-префикс: " + text,
				text.contains("const value = \"$self.user.\";"));
		assertFalse("Вставка user. не должна превращать $self.us в $self. внутри JS: " + text,
				text.contains("value = \"$self.\""));
		assertTrue("Вставка user. не должна резать script-блок: " + text,
				text.contains("</script>"));
	}

	public void testJsInjectedDollarBaseVariableInsertKeepsBasePrefix() {
		createParser3FileInDir("www/js_injected_base_variable_insert_keeps_prefix.p",
				"@CLASS\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"$self.profile[\n" +
						"\t$.login[]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildTest\n" +
						"\n" +
						"@BASE\n" +
						"BaseTest\n" +
						"\n" +
						"@create[]\n" +
						"<script>\n" +
						"const value = \"$BASE:pro<caret>\";\n" +
						"</script>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/js_injected_base_variable_insert_keeps_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("profile.");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка profile. после $BASE:pro внутри JS должна сохранить BASE-префикс: " + text,
				text.contains("const value = \"$BASE:profile.\";"));
		assertFalse("Вставка profile. не должна превращать $BASE:pro в $BASE:. внутри JS: " + text,
				text.contains("$BASE:."));
		assertTrue("Вставка profile. не должна резать script-блок: " + text,
				text.contains("</script>"));
	}

	public void testHtmlCssJsInjectedDollarMainReceiverInsertKeepsHostText() {
		assertInjectedCompletionInsertKeepsHostText(
				"www/html_injected_main_receiver_insert_keeps_host_text.p",
				"@main[]\n<div data-user=\"$MA<caret>\">test</div>\n",
				"MAIN:",
				"<div data-user=\"$MAIN:\">test</div>",
				"$MAIN:MA",
				"</div>");
		assertInjectedCompletionInsertKeepsHostText(
				"www/css_injected_main_receiver_insert_keeps_host_text.p",
				"@main[]\n<style>\n.item { content: \"$MA<caret>\"; }\n</style>\n",
				"MAIN:",
				".item { content: \"$MAIN:\"; }",
				"$MAIN:MA",
				"</style>");
		assertInjectedCompletionInsertKeepsHostText(
				"www/js_injected_main_receiver_insert_keeps_host_text.p",
				"@main[]\n<script>\nconst value = \"$MA<caret>\";\n</script>\n",
				"MAIN:",
				"const value = \"$MAIN:\";",
				"$MAIN:MA",
				"</script>");
	}

	public void testHtmlCssJsInjectedBuiltinClassNameInsertKeepsHostText() {
		assertInjectedCompletionInsertKeepsHostText(
				"www/html_injected_builtin_class_insert_keeps_host_text.p",
				"@main[]\n<div data-env=\"$en<caret>\">test</div>\n",
				"env:",
				"<div data-env=\"$env:\">test</div>",
				"$env:en",
				"</div>");
		assertInjectedCompletionInsertKeepsHostText(
				"www/css_injected_builtin_class_insert_keeps_host_text.p",
				"@main[]\n<style>\n.item { content: \"$en<caret>\"; }\n</style>\n",
				"env:",
				".item { content: \"$env:\"; }",
				"$env:en",
				"</style>");
		assertInjectedCompletionInsertKeepsHostText(
				"www/js_injected_builtin_class_insert_keeps_host_text.p",
				"@main[]\n<script>\nconst value = \"$en<caret>\";\n</script>\n",
				"env:",
				"const value = \"$env:\";",
				"$env:en",
				"</script>");
	}

	private void assertInjectedCompletionInsertKeepsHostText(
			@NotNull String path,
			@NotNull String content,
			@NotNull String lookupString,
			@NotNull String expectedText,
			@NotNull String forbiddenText,
			@NotNull String preservedText
	) {
		createParser3FileInDir(path, content);
		VirtualFile vf = myFixture.findFileInTempDir(path);
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter(lookupString);
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Вставка " + lookupString + " должна сохранить host-текст: " + text,
				text.contains(expectedText));
		assertFalse("Вставка " + lookupString + " не должна оставлять старый префикс: " + text,
				text.contains(forbiddenText));
		assertTrue("Вставка " + lookupString + " не должна резать surrounding-текст: " + text,
				text.contains(preservedText));
	}

	public void testSqlInjectedDollarHashKeyFastTypedPrefixHidesDotTemplates() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			createParser3FileInDir("www/sql_injected_hash_key_fast_typed_prefix.p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"\t$.name[]\n" +
							"]\n" +
							"$list[^table::sql{\n" +
							"\tSELECT\n" +
							"\t\t*\n" +
							"\tFROM\n" +
							"\t\titems\n" +
							"\tWHERE\n" +
							"\t\t^if(def <caret>)\n" +
							"}]\n"
			);
			VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_hash_key_fast_typed_prefix.p");
			myFixture.configureFromExistingVirtualFile(vf);

			typeWithAutoPopup("$data.id", "Не дождались popup ключей после быстрого ввода SQL $data.id");

			LookupImpl lookup = assertActiveLookupImpl("SQL popup после $data.id");
			assertActiveLookupFirstItemSelected("SQL popup после $data.id", lookup);
			List<String> names = getLookupNames(lookup);
			assertEquals("После SQL $data.id выбранным должен быть реальный ключ id", "id",
					lookup.getCurrentItem().getLookupString());
			assertRealKeysWithoutDotTemplates(
					"SQL popup после $data.id",
					names,
					List.of("id"),
					List.of("foreach[]", "mail:send[]"));
		});
	}

	public void testSqlInjectedDollarVariableSemicolonDoesNotShowLatePopup() throws Throwable {
		createParser3FileInDir("www/sql_injected_dollar_variable_semicolon_no_late_popup.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.id[]\n" +
						"]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\t*\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\t^if(def <caret>)\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_dollar_variable_semicolon_no_late_popup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		typeWithAutoPopup("$da;", "Не дождались delayed actions после быстрого ввода SQL $da;");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("SQL ввод $da; должен остаться ручным текстом: " + text,
				text.contains("^if(def $da;)"));
		assertFalse("SQL ввод $da; не должен выбирать $data из popup: " + text,
				text.contains("^if(def $data"));
		assertNoActiveLookup("После SQL $da; не должен оставаться поздний popup");
	}

	public void testSqlInjectedManualDollarDotOpensHashKeyPopupWithDotTemplatesLast() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			createParser3FileInDir("www/sql_injected_manual_dollar_dot_hash_keys.p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"\t$.name[]\n" +
							"]\n" +
							"$list[^table::sql{\n" +
							"\tSELECT\n" +
							"\t\t*\n" +
							"\tFROM\n" +
							"\t\titems\n" +
							"\tWHERE\n" +
							"\t\t^if(def <caret>)\n" +
							"}]\n"
			);
			VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_manual_dollar_dot_hash_keys.p");
			myFixture.configureFromExistingVirtualFile(vf);

			typeWithAutoPopup("$data.", "Не дождались popup ключей после ручного SQL $data.");

			com.intellij.openapi.editor.Document hostDocument =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
			assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
			String text = hostDocument.getText();
			assertTrue("SQL ручная точка должна оставить $data.: " + text,
					text.contains("^if(def $data.)"));

			LookupImpl lookup = assertActiveLookupImpl("SQL popup после $data.");
			assertActiveLookupFirstItemSelected("SQL popup после $data.", lookup);
			List<String> names = getLookupNames(lookup);
			assertFalse("После SQL $data. не должен оставаться root-variable popup: " + names,
					names.contains("data."));
			assertRealKeysAboveDotTemplates(
					"SQL popup после $data.",
					names,
					List.of("id", "name"),
					List.of("foreach[]", "mail:send[]"));
		});
	}

	public void testSqlInjectedActiveRootPopupDotKeepsTypedVariableAndOpensKeys() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			createParser3FileInDir("www/sql_injected_active_root_popup_dot.p",
					"@main[]\n" +
							"$dataName[test_value]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"\t$.name[]\n" +
							"]\n" +
							"$list[^table::sql{\n" +
							"\tSELECT\n" +
							"\t\t*\n" +
							"\tFROM\n" +
							"\t\titems\n" +
							"\tWHERE\n" +
							"\t\t^if(def $data<caret>)\n" +
							"}]\n"
			);
			VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_active_root_popup_dot.p");
			myFixture.configureFromExistingVirtualFile(vf);

			myFixture.complete(CompletionType.BASIC);
			Lookup variableLookup = myFixture.getLookup();
			assertNotNull("В SQL после $data должен открыться popup переменных", variableLookup);
			assertTrue("SQL popup переменных должен быть LookupImpl", variableLookup instanceof LookupImpl);
			LookupElement wrongElement = Arrays.stream(myFixture.getLookupElements())
					.filter(e -> "dataName".equals(e.getLookupString()))
					.findFirst()
					.orElse(null);
			assertNotNull("SQL popup переменных должен содержать соседнюю переменную dataName", wrongElement);
			((LookupImpl) variableLookup).setCurrentItem(wrongElement);

			typeWithAutoPopup(".", "Не дождались popup ключей после точки в активном SQL root-popup");

			com.intellij.openapi.editor.Document hostDocument =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
			assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
			String text = hostDocument.getText();
			assertTrue("Точка в активном SQL popup должна оставить вручную набранный $data.: " + text,
					text.contains("^if(def $data.)"));
			assertFalse("Точка в активном SQL popup не должна выбирать соседнюю переменную: " + text,
					text.contains("^if(def $dataName"));

			LookupImpl lookup = assertActiveLookupImpl("SQL popup ключей после точки");
			assertActiveLookupFirstItemSelected("SQL popup ключей после точки", lookup);
			assertRealKeysAboveDotTemplates(
					"SQL popup ключей после точки",
					getLookupNames(lookup),
					List.of("id", "name"),
					List.of("foreach[]", "mail:send[]"));
		});
	}

	public void testSqlInjectedObjectMethodAutoPopupConfidenceKeepsParser3Completion() {
		createParser3FileInDir("www/sql_injected_object_method_autopopup_confidence.p",
				"@main[]\n" +
						"# Parser3 completion внутри SQL должен оставаться разрешённым для ^data.for\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for<caret>)\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/sql_injected_object_method_autopopup_confidence.p");
		myFixture.configureFromExistingVirtualFile(vf);

		int offset = myFixture.getEditor().getCaretModel().getOffset();
		com.intellij.psi.PsiElement contextElement = myFixture.getFile().findElementAt(Math.max(0, offset - 1));
		assertNotNull("В SQL-блоке должен быть PSI element перед caret", contextElement);
		com.intellij.util.ThreeState decision =
				new ru.artlebedev.parser3.lang.Parser3CompletionConfidence()
						.shouldSkipAutopopup(contextElement, myFixture.getFile(), offset);
		assertEquals("Parser3 auto-popup для ^data.for внутри SQL должен быть разрешён", com.intellij.util.ThreeState.NO, decision);
	}

	public void testParser3CaretCallArgumentContextRecognizesBracketVariants() {
		assertTrue("Круглые скобки Parser3-вызова должны считаться аргументами",
				P3CompletionUtils.isParser3CaretCallArgumentContext("^if(def", "^if(def".length()));
		assertTrue("Квадратные скобки Parser3-вызова должны считаться аргументами",
				P3CompletionUtils.isParser3CaretCallArgumentContext("^method[def", "^method[def".length()));
		assertTrue("Фигурные скобки Parser3-вызова должны считаться аргументами",
				P3CompletionUtils.isParser3CaretCallArgumentContext("^method{def", "^method{def".length()));
		assertFalse("Объектный Parser3 completion после точки не должен считаться простым аргументом вызова",
				P3CompletionUtils.isParser3CaretCallArgumentContext("^data.for", "^data.for".length()));
	}

	public void testHtmlInjectedMethodCompletion_savedPrefixKeepsObjectMethods() {
		createParser3FileInDir("www/errors_1_real_html_injected_saved_prefix.p",
				"@main[]\n" +
						"# errors/1.p: реальный минимальный HTML injected saved-prefix completion\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.foreach)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.for<caret>>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_html_injected_saved_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В injected HTML completion после сохранённого префикса for должен показывать методы hash", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В injected HTML для ^data.for должен быть foreach, есть: " + names, names.contains("foreach"));
	}

	public void testHtmlInjectedManualDollarDotOpensHashKeyPopupWithDotTemplatesLast() throws Throwable {
		withUserTemplates(createDotUserTemplates(), () -> {
			createParser3FileInDir("www/html_injected_manual_dollar_dot_hash_keys.p",
					"@main[]\n" +
							"$data[\n" +
							"\t$.id[]\n" +
							"\t$.name[]\n" +
							"]\n" +
							"<div><caret></div>\n"
			);
			VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_manual_dollar_dot_hash_keys.p");
			myFixture.configureFromExistingVirtualFile(vf);

			typeInHostEditorWithAutoPopup("$data.", "Не дождались popup ключей после ручного HTML $data.");

			com.intellij.openapi.editor.Document hostDocument =
					com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
			assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
			String text = hostDocument.getText();
			assertTrue("HTML ручная точка должна оставить $data.: " + text,
					text.contains("<div>$data.</div>"));

			LookupImpl lookup = assertActiveLookupImpl("HTML popup после $data.");
			assertActiveLookupFirstItemSelected("HTML popup после $data.", lookup);
			List<String> names = getLookupNames(lookup);
			assertFalse("После HTML $data. не должен оставаться root-variable popup: " + names,
					names.contains("data."));
			assertRealKeysAboveDotTemplates(
					"HTML popup после $data.",
					names,
					List.of("id", "name"),
					List.of("foreach[]", "mail:send[]"));
		});
	}

	public void testHtmlInjectedDollarVariableSemicolonDoesNotShowLatePopup() throws Throwable {
		createParser3FileInDir("www/html_injected_dollar_variable_semicolon_no_late_popup.p",
				"@main[]\n" +
						"$data[\n" +
						"\t$.id[]\n" +
						"]\n" +
						"<div><caret></div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/html_injected_dollar_variable_semicolon_no_late_popup.p");
		myFixture.configureFromExistingVirtualFile(vf);

		typeInHostEditorWithAutoPopup("$da;", "Не дождались delayed actions после быстрого HTML $da;");

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("HTML ввод $da; должен остаться ручным текстом: " + text,
				text.contains("<div>$da;</div>"));
		assertFalse("HTML ввод $da; не должен выбирать $data из popup: " + text,
				text.contains("<div>$data"));
		assertNoActiveLookup("После HTML $da; не должен оставаться поздний popup");
	}

	public void testHtmlInjectedMethodCompletion_savedPrefixShowsBuiltinObjectMethods() {
		createParser3FileInDir("www/errors_1_real_html_injected_saved_prefix_delete.p",
				"@main[]\n" +
						"# errors/1.p: реальный минимальный HTML injected delete completion\n" +
						"$data[^hash::create[]]\n" +
						"\n" +
						"<div ^data.de<caret>>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_html_injected_saved_prefix_delete.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В injected HTML completion после сохранённого префикса de должен показывать методы hash", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В injected HTML для ^data.de должен быть delete, есть: " + names, names.contains("delete"));
	}

	public void testHashMethodCompletion_savedLongPrefixFiltersDotUserTemplates() {
		List<String> completions = getCompletions(
				"www/errors/2.p",
				"@main[]\n" +
						"$data[^hash::create[]]\n" +
						"^data.contai<caret>\n");

		assertTrue("Для ^data.contai должен быть contains, есть: " + completions,
				completions.contains("contains"));
		assertFalse("Для ^data.contai не должен показываться dot-шаблон foreach[], есть: " + completions,
				completions.contains("foreach[]"));
	}

	public void testDollarCompletion_hashLiteralBracketEmailKeysAreVisible() {
		List<String> completions = getCompletions(
				"www/errors/3.p",
				"@main[]\n" +
						"$emails[\n" +
						"\t$.[test1@example.com][]\n" +
						"\t$.[test2@example.com][]\n" +
						"]\n" +
						"$emails.<caret>\n");

		assertTrue("Хеш с bracket-ключом email должен содержать [test1@example.com], есть: " + completions,
				completions.contains("[test1@example.com]"));
		assertTrue("Хеш с bracket-ключом email должен содержать [test2@example.com], есть: " + completions,
				completions.contains("[test2@example.com]"));
		assertEquals("Ключ [test1@example.com] не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "[test1@example.com]"));
		assertEquals("Ключ [test2@example.com] не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "[test2@example.com]"));
	}

	public void testDollarCompletion_hashLiteralBracketEmailKeyShowsNestedKeys() {
		List<String> completions = getCompletions(
				"www/errors/3_nested.p",
				"@main[]\n" +
						"$emails[\n" +
						"\t$.[test1@example.com][]\n" +
						"\t$.[test2@example.com][\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t]\n" +
						"\t$.test2[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t]\n" +
						"]\n" +
						"$emails.[test2@example.com].<caret>\n");

		assertTrue("Вложенный ключ bracket-email должен содержать now., есть: " + completions,
				completions.contains("now."));
		assertEquals("Ключ now. не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "now."));
	}

	public void testDollarCompletion_hashLiteralBracketEmailKeyMatchesInnerPrefix() {
		List<String> completions = getCompletions(
				"www/errors/3_prefix.p",
				"@main[]\n" +
						"$emails[\n" +
						"\t$.[test1@example.com][]\n" +
						"\t$.[test2@example.com][\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t]\n" +
						"\t$.[aa bb cc][\n" +
						"\t\t$.xxx[]\n" +
						"\t]\n" +
						"]\n" +
						"$emails.test<caret>\n");

		assertTrue("Bracket-email ключ должен находиться по внутреннему префиксу test, есть: " + completions,
				completions.contains("[test2@example.com]."));
		assertEquals("Bracket-email ключ не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "[test2@example.com]."));
	}

	public void testRealMixedSqlAndHtmlInjectedCompletion_htmlDeleteIsNotHiddenByUserTemplates() {
		createParser3FileInDir("www/errors_1_real_mixed_html_delete.p",
				"@main[]\n" +
						"# errors/1.p: реальный смешанный SQL+HTML delete completion\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.de<caret>>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_mixed_html_delete.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В смешанном SQL+HTML файле completion должен показывать методы hash, а не только шаблоны", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В смешанном SQL+HTML файле для ^data.de должен быть delete, есть: " + names, names.contains("delete"));
	}

	public void testErrors1RealFileHtmlDeleteCompletion() {
		String content =
				"@main[]\n" +
						"# errors/1.p: реальный файл с HTML delete completion\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.de)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.de>text</div>\n" +
						"\n" +
						"после \"for\" нажать Ctrl + space - никаких вариантов нет, а должно быть \"foreach\". похоже что это только в injected, в остальных местах нормально\n" +
						"\n" +
						"уточнение: сразу после точки \"foreach\" появляется, но если написать \"for\" ничего не выбрать, убрать курсор, потом снова венуть на место и нажать Ctrl + space — тогда ничего не появляется\n";
		createParser3FileInDir("www/errors/1.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/1.p");
		myFixture.configureFromExistingVirtualFile(vf);
		int htmlOffset = content.indexOf("<div ^data.de") + "<div ^data.de".length();
		assertTrue("В тестовом errors/1.p должен быть HTML-кейс ^data.de", htmlOffset >= 0);
		myFixture.getEditor().getCaretModel().moveToOffset(htmlOffset);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В реальном errors/1.p completion должен показывать методы hash, а не только шаблоны", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В реальном errors/1.p для HTML ^data.de должен быть delete, есть: " + names, names.contains("delete"));
	}

	public void testHtmlInjectedUserTemplateInsert_replacesOnlyMethodPrefix() {
		createParser3FileInDir("www/errors_1_real_html_injected_user_template_insert.p",
				"@main[]\n" +
						"# errors/1.p: реальный HTML user template insert\n" +
						"$data[^hash::create[]]\n" +
						"\n" +
						"<div ^data.for<caret>>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_html_injected_user_template_insert.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в HTML должен сохранить receiver и surrounding HTML: " + text,
				text.contains("<div ^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в HTML должен сохранить закрытие тега: " + text,
				text.contains("}>text</div>"));
		assertFalse("Шаблон .foreach[] в HTML не должен оставлять двойную точку: " + text,
				text.contains("^data..foreach"));
		assertFalse("Шаблон .foreach[] в HTML не должен оставлять временный lookup: " + text,
				text.contains("^data.foreach[]"));
	}

	public void testHtmlInjectedUserTemplateInsert_shortPrefixKeepsTagTail() {
		String content =
				"@main[]\n" +
						"# errors/1.p: реальный HTML user template short prefix\n" +
						"$data[^hash::create[]]\n" +
						"\n" +
						"<div ^data.fo>text</div>\n";
		createParser3FileInDir("www/errors_1_real_html_injected_user_template_short_prefix.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_html_injected_user_template_short_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);
		int htmlOffset = content.indexOf("<div ^data.fo") + "<div ^data.fo".length();
		assertTrue("В тестовом HTML-кейсе должен быть ^data.fo", htmlOffset >= 0);
		myFixture.getEditor().getCaretModel().moveToOffset(htmlOffset);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в HTML должен сохранить receiver: " + text,
				text.contains("<div ^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в HTML не должен удалять хвост тега: " + text,
				text.contains("}>text</div>"));
		assertFalse("Шаблон .foreach[] в HTML не должен оставлять набранный префикс: " + text,
				text.contains("^data.foforeach"));
	}

	public void testErrors1RealFileHtmlUserTemplateShortPrefixKeepsTagTail() {
		String content =
				"@main[]\n" +
						"# errors/1.p: реальный файл HTML user template short prefix\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.de)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.fo>text</div>\n" +
						"\n" +
						"после \"for\" нажать Ctrl + space - никаких вариантов нет, а должно быть \"foreach\". похоже что это только в injected, в остальных местах нормально\n" +
						"\n" +
						"уточнение: сразу после точки \"foreach\" появляется, но если написать \"for\" ничего не выбрать, убрать курсор, потом снова венуть на место и нажать Ctrl + space — тогда ничего не появляется\n";
		createParser3FileInDir("www/errors/1.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/1.p");
		myFixture.configureFromExistingVirtualFile(vf);
		int htmlOffset = content.indexOf("<div ^data.fo") + "<div ^data.fo".length();
		assertTrue("В реальном errors/1.p должен быть HTML-кейс ^data.fo", htmlOffset >= 0);
		myFixture.getEditor().getCaretModel().moveToOffset(htmlOffset);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в реальном errors/1.p должен сохранить receiver: " + text,
				text.contains("<div ^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в реальном errors/1.p не должен удалять хвост тега: " + text,
				text.contains("}>text</div>"));
		assertFalse("Шаблон .foreach[] в реальном errors/1.p не должен оставлять набранный префикс: " + text,
				text.contains("^data.foforeach"));
	}

	public void testErrors1RealFileHtmlUserTemplateShortPrefixByTabKeepsTagTail() {
		String content =
				"@main[]\n" +
						"# errors/1.p: реальный файл HTML user template short prefix by Tab\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.de)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.fo>text</div>\n" +
						"\n" +
						"после \"for\" нажать Ctrl + space - никаких вариантов нет, а должно быть \"foreach\". похоже что это только в injected, в остальных местах нормально\n" +
						"\n" +
						"уточнение: сразу после точки \"foreach\" появляется, но если написать \"for\" ничего не выбрать, убрать курсор, потом снова венуть на место и нажать Ctrl + space — тогда ничего не появляется\n";
		createParser3FileInDir("www/errors/1.p", content);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors/1.p");
		myFixture.configureFromExistingVirtualFile(vf);
		int htmlOffset = content.indexOf("<div ^data.fo") + "<div ^data.fo".length();
		assertTrue("В реальном errors/1.p должен быть HTML-кейс ^data.fo", htmlOffset >= 0);
		myFixture.getEditor().getCaretModel().moveToOffset(htmlOffset);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByTab("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] по Tab в реальном errors/1.p должен сохранить receiver: " + text,
				text.contains("<div ^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] по Tab в реальном errors/1.p не должен удалять хвост тега: " + text,
				text.contains("}>text</div>"));
		assertFalse("Шаблон .foreach[] по Tab в реальном errors/1.p не должен оставлять набранный префикс: " + text,
				text.contains("^data.foforeach"));
	}

	public void testRealMixedSqlAndHtmlInjectedUserTemplateInsert_htmlReplacesOnlyMethodPrefix() {
		createParser3FileInDir("www/errors_1_real_mixed_html_user_template_insert.p",
				"@main[]\n" +
						"# errors/1.p: реальный смешанный HTML user template insert\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.for<caret>>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_mixed_html_user_template_insert.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в смешанном HTML должен сохранить receiver и surrounding HTML: " + text,
				text.contains("<div ^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в смешанном HTML должен сохранить закрытие тега: " + text,
				text.contains("}>text</div>"));
		assertFalse("Шаблон .foreach[] в смешанном HTML не должен оставлять двойную точку: " + text,
				text.contains("^data..foreach"));
		assertFalse("Шаблон .foreach[] в смешанном HTML не должен оставлять временный lookup: " + text,
				text.contains("^data.foreach[]"));
	}

	public void testSqlInjectedUserTemplateInsert_replacesOnlyMethodPrefix() {
		createParser3FileInDir("www/errors_1_real_sql_injected_user_template_insert.p",
				"@main[]\n" +
						"# errors/1.p: реальный SQL user template insert\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for<caret>)\n" +
						"}]\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_sql_injected_user_template_insert.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в SQL должен сохранить receiver и SQL-обёртку: " + text,
				text.contains("\t\tid in (^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в SQL должен сохранить закрывающую скобку SQL-условия: " + text,
				text.contains("})\n}]"));
		assertFalse("Шаблон .foreach[] в SQL не должен оставлять двойную точку: " + text,
				text.contains("^data..foreach"));
		assertFalse("Шаблон .foreach[] в SQL не должен оставлять временный lookup: " + text,
				text.contains("^data.foreach[]"));
	}

	public void testRealMixedSqlAndHtmlInjectedUserTemplateInsert_sqlReplacesOnlyMethodPrefix() {
		createParser3FileInDir("www/errors_1_real_mixed_sql_user_template_insert.p",
				"@main[]\n" +
						"# errors/1.p: реальный смешанный SQL user template insert\n" +
						"$data[^hash::create[]]\n" +
						"$list[^table::sql{\n" +
						"\tSELECT\n" +
						"\t\tid, name\n" +
						"\tFROM\n" +
						"\t\titems\n" +
						"\tWHERE\n" +
						"\t\tid in (^data.for<caret>)\n" +
						"}]\n" +
						"\n" +
						"<div ^data.de>text</div>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_mixed_sql_user_template_insert.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletion("foreach[]");
		com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();

		com.intellij.openapi.editor.Document hostDocument =
				com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf);
		assertNotNull("Должен существовать document исходного Parser3-файла", hostDocument);
		String text = hostDocument.getText();
		assertTrue("Шаблон .foreach[] в смешанном SQL должен сохранить receiver и SQL-обёртку: " + text,
				text.contains("\t\tid in (^data.foreach[key;value]{"));
		assertTrue("Шаблон .foreach[] в смешанном SQL должен сохранить закрывающую скобку SQL-условия: " + text,
				text.contains("})\n}]\n\n<div ^data.de>text</div>"));
		assertFalse("Шаблон .foreach[] в смешанном SQL не должен оставлять двойную точку: " + text,
				text.contains("^data..foreach"));
		assertFalse("Шаблон .foreach[] в смешанном SQL не должен оставлять временный lookup: " + text,
				text.contains("^data.foreach[]"));
	}

	public void testCssInjectedMethodCompletion_savedPrefixKeepsObjectMethods() {
		createParser3FileInDir("www/errors_1_real_css_injected_saved_prefix.p",
				"@main[]\n" +
						"# errors/1.p: реальный минимальный CSS injected saved-prefix completion\n" +
						"$data[^hash::create[]]\n" +
						"<style>\n" +
						".item { color: ^data.for<caret>; }\n" +
						"</style>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/errors_1_real_css_injected_saved_prefix.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("В injected CSS completion после сохранённого префикса for должен показывать методы hash", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("В injected CSS для ^data.for должен быть foreach, есть: " + names, names.contains("foreach"));
	}

	public void testDollarCompletion_methodResultHashEntryFromRealErrors1ShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"errors_1_method_result_hash_entry_nested_method.p",
				"@main[]\n" +
						"# реальный кейс из errors/1.p\n" +
						"$res[^method[]]\n" +
						"$res.data.x.<caret>\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[\n" +
						"\t$.xxx[]\n" +
						"]\n"
		);

		assertTrue("У $res.data.x. должен быть ключ xxx из результата method2, есть: " + completions,
				completions.contains("xxx"));
		assertEquals("Ключ xxx не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "xxx"));
	}

	public void testDollarCompletion_methodResultSelfSourceFromTelegramDoesNotOverflow() {
		List<String> completions;
		try {
			completions = getCompletions(
					"telegram_method_result_self_source_cycle.p",
					"@CLASS\n" +
							"telegram\n" +
							"\n" +
							"@send[]\n" +
							"$params[\n" +
							"\t$.url[]\n" +
							"]\n" +
							"$result[^json:parse[]]\n" +
							"^if($params.isDebug){\n" +
							"\t$result[\n" +
							"\t\t$.params[$params]\n" +
							"\t\t$.response[$result]\n" +
							"\t]\n" +
							"}\n" +
							"\n" +
							"@main[]\n" +
							"$res[^telegram:send[]]\n" +
							"$res.<caret>\n"
			);
		} catch (StackOverflowError e) {
			fail("Индекс результата метода не должен падать на $.response[$result] из telegram.p");
			return;
		}

		assertTrue("Результат send должен сохранить params, есть: " + completions,
				completions.contains("params."));
		assertTrue("Результат send должен сохранить response, есть: " + completions,
				completions.contains("response.") || completions.contains("response"));
		assertEquals("params не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "params."));
		assertEquals("response не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "response.")
						+ java.util.Collections.frequency(completions, "response"));
	}

	public void testDollarCompletion_realErrors2MethodResultResponseUsesPreviousResultShape() {
		String base =
				"@CLASS\n" +
						"tg\n" +
						"\n" +
						"@create[]\n" +
						"$res[^self.send[uri]]\n" +
						"%CARET%\n" +
						"\n" +
						"@send[]\n" +
						"$result[^json:parse[^taint[as-is][$f.text]]]\n" +
						"^result.add[\n" +
						"\t$.data[^date::now[]]\n" +
						"]\n" +
						"$result[\n" +
						"\t$.params[$params]\n" +
						"\t$.response[$result]\n" +
						"]\n";

		List<String> rootCompletions = getCompletions(
				"errors_2_method_result_response_root.p",
				base.replace("%CARET%", "$res.<caret>"));
		assertTrue("Корень результата send должен содержать response, есть: " + rootCompletions,
				rootCompletions.contains("response."));
		assertEquals("response в корне не должен дублироваться: " + rootCompletions,
				1, java.util.Collections.frequency(rootCompletions, "response."));

		List<String> responseCompletions = getCompletions(
				"errors_2_method_result_response_nested.p",
				base.replace("%CARET%", "$res.response.<caret>"));
		assertTrue("$res.response. должен видеть data из предыдущего $result, есть: " + responseCompletions,
				responseCompletions.contains("data."));
		assertEquals("$res.response. не должен снова показывать response: " + responseCompletions,
				0, java.util.Collections.frequency(responseCompletions, "response."));
	}

	public void testDollarCompletion_methodResultHashEntryNestedValueFromGetterShowsHashKeys() {
		List<String> completions = getCompletions(
				"errors_1_method_result_hash_entry_nested_getter_value.p",
				"@main[]\n" +
						"$res[^method[]]\n" +
						"$res.data.x.xxx.<caret>\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$2var[^inner::create[]]\n" +
						"$result[\n" +
						"\t$.xxx[$2var.n]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"inner\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@GET_n[]\n" +
						"$result[\n" +
						"\t$.var[^date::now[]]\n" +
						"]\n"
		);

		assertSinglePropertyCompletion(
				"У $res.data.x.xxx. должен быть ключ var из @GET_n",
				completions,
				"var");
	}

	public void testDollarCompletion_realErrors1MethodResultBranchesKeepNestedShape() {
		String content =
				"@main[]\n" +
						"$res[^method[]]\n" +
						"$res.data.x.<caret>\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$2var[^inner::create[]]\n" +
						"$result[\n" +
						"\t$.aaa[^2var.xxx[]]\n" +
						"\t$.bbb[^2var:xxx[]]\n" +
						"\t$.ccc[$2var.n]\n" +
						"\t$.ddd[^2var.n[]]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"inner\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@xxx[]\n" +
						"$result[\n" +
						"\t$.var2[^date::now[]]\n" +
						"]\n" +
						"\n" +
						"@GET_n[]\n" +
						"$result[\n" +
						"\t$.var[^date::now[]]\n" +
						"]\n";

		List<String> completions = getCompletions("errors_1_real_method_result_branches.p", content);

		assertSinglePropertyCompletion("aaa должен вставляться как структурный ключ", completions, "aaa");
		assertSinglePropertyCompletion("bbb должен вставляться как структурный ключ", completions, "bbb");
		assertSinglePropertyCompletion("ccc должен вставляться как структурный ключ", completions, "ccc");
		assertSinglePropertyCompletion("ddd должен вставляться как структурный ключ", completions, "ddd");
		assertTrue("aaa должен вставляться с точкой: " + completions, completions.contains("aaa."));
		assertTrue("bbb должен вставляться с точкой: " + completions, completions.contains("bbb."));
		assertTrue("ccc должен вставляться с точкой: " + completions, completions.contains("ccc."));
		assertTrue("ddd должен вставляться с точкой: " + completions, completions.contains("ddd."));
	}

	public void testDollarCompletion_realErrors1MethodResultBranchesShowNestedKeys() {
		String base =
				"@main[]\n" +
						"$res[^method[]]\n" +
						"%CARET%\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$2var[^inner::create[]]\n" +
						"$result[\n" +
						"\t$.aaa[^2var.xxx[]]\n" +
						"\t$.bbb[^2var:xxx[]]\n" +
						"\t$.ccc[$2var.n]\n" +
						"\t$.ddd[^2var.n[]]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"inner\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@xxx[]\n" +
						"$result[\n" +
						"\t$.var2[^date::now[]]\n" +
						"]\n" +
						"\n" +
						"@GET_n[]\n" +
						"$result[\n" +
						"\t$.var[^date::now[]]\n" +
						"]\n";

		assertSinglePropertyCompletion(
				"aaa должен показывать ключ var2 из метода объекта",
				getCompletions("errors_1_real_aaa_nested_key.p",
						base.replace("%CARET%", "$res.data.x.aaa.<caret>")),
				"var2");
		assertSinglePropertyCompletion(
				"bbb должен показывать ключ var2 из class-style вызова",
				getCompletions("errors_1_real_bbb_nested_key.p",
						base.replace("%CARET%", "$res.data.x.bbb.<caret>")),
				"var2");
		assertSinglePropertyCompletion(
				"ccc должен показывать ключ var из getter-значения",
				getCompletions("errors_1_real_ccc_nested_key.p",
						base.replace("%CARET%", "$res.data.x.ccc.<caret>")),
				"var");
		assertSinglePropertyCompletion(
				"ddd должен показывать ключ var из getter-вызова",
				getCompletions("errors_1_real_ddd_nested_key.p",
						base.replace("%CARET%", "$res.data.x.ddd.<caret>")),
				"var");
	}

	public void testDollarCompletion_realErrors1NestedDateFieldsVisible() {
		String base =
				"@main[]\n" +
						"$res[^method[]]\n" +
						"%CARET%\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$2var[^inner::create[]]\n" +
						"$result[\n" +
						"\t$.aaa[^2var.xxx[]]\n" +
						"\t$.bbb[^2var:xxx[]]\n" +
						"\t$.ccc[$2var.n]\n" +
						"\t$.ddd[^2var.n[]]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"inner\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@xxx[]\n" +
						"$result[\n" +
						"\t$.var2[^date::now[]]\n" +
						"]\n" +
						"\n" +
						"@GET_n[]\n" +
						"$result[\n" +
						"\t$.var[^date::now[]]\n" +
						"]\n";

		for (String path : java.util.List.of(
				"$res.data.x.aaa.var2.<caret>",
				"$res.data.x.bbb.var2.<caret>",
				"$res.data.x.ccc.var.<caret>",
				"$res.data.x.ddd.var.<caret>"
		)) {
			List<String> completions = getCompletions(
					"errors_1_real_nested_date_fields_" + path.replaceAll("[^a-zA-Z0-9]+", "_") + ".p",
					base.replace("%CARET%", path));
			assertTrue("У вложенного date значения должен быть day для " + path + ", есть: " + completions,
					completions.contains("day"));
			assertTrue("У вложенного date значения должен быть year для " + path + ", есть: " + completions,
					completions.contains("year"));
		}
	}

	public void testDollarCompletion_realErrors1NestedDateFieldManualPrefixVisible() {
		String base =
				"@main[]\n" +
						"$res[^method[]]\n" +
						"%CARET%\n" +
						"\n" +
						"@method[]\n" +
						"$result[\n" +
						"\t$.data[\n" +
						"\t\t$.now[^date::now[]]\n" +
						"\t\t$.x[^method2[]]\n" +
						"\t]\n" +
						"]\n" +
						"\n" +
						"@method2[]\n" +
						"$2var[^inner::create[]]\n" +
						"$result[\n" +
						"\t$.aaa[^2var.xxx[]]\n" +
						"\t$.bbb[^2var:xxx[]]\n" +
						"\t$.ccc[$2var.n]\n" +
						"\t$.ddd[^2var.n[]]\n" +
						"]\n" +
						"\n" +
						"@CLASS\n" +
						"inner\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@xxx[]\n" +
						"$result[\n" +
						"\t$.var2[^date::now[]]\n" +
						"]\n" +
						"\n" +
						"@GET_n[]\n" +
						"$result[\n" +
						"\t$.var[^date::now[]]\n" +
						"]\n";

		for (String path : java.util.List.of(
				"$res.data.x.aaa.var2.d<caret>",
				"$res.data.x.aaa.var2.day<caret>"
		)) {
			List<String> completions = getCompletions(
					"errors_1_real_nested_date_field_manual_prefix_" + path.replaceAll("[^a-zA-Z0-9]+", "_") + ".p",
					base.replace("%CARET%", path));
			assertTrue("Manual Ctrl+Space должен видеть day для " + path + ", есть: " + completions,
					completions.contains("day"));
			assertEquals("day не должен дублироваться для " + path + ": " + completions,
					1, java.util.Collections.frequency(completions, "day"));
		}
	}

	public void testDollarCompletion_methodResultHashEntryDepthFiveShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"method_result_hash_entry_depth_five.p",
				"@main[]\n" +
						"# цепочка method-result глубиной 5\n" +
						"$res[^method1[]]\n" +
						"$res.a.b.c.d.<caret>\n" +
						"\n" +
						"@method1[]\n" +
						"$result[$.a[^method2[]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.b[^method3[]]]\n" +
						"\n" +
						"@method3[]\n" +
						"$result[$.c[^method4[]]]\n" +
						"\n" +
						"@method4[]\n" +
						"$result[$.d[^method5[]]]\n" +
						"\n" +
						"@method5[]\n" +
						"$result[$.final_key[]]\n"
		);

		assertTrue("Глубина 5 должна довести completion до final_key, есть: " + completions,
				completions.contains("final_key"));
	}

	public void testDollarCompletion_methodResultHashEntryCycleDoesNotHang() {
		List<String> completions = getCompletions(
				"method_result_hash_entry_cycle_no_hang.p",
				"@main[]\n" +
						"# циклический method-result не должен подвешивать completion\n" +
						"$res[^method1[]]\n" +
						"$res.loop.<caret>\n" +
						"\n" +
						"@method1[]\n" +
						"$result[$.loop[^method2[]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.loop[^method1[]]]\n"
		);

		assertNotNull("Completion должен завершиться без исключения на цикле", completions);
	}

	public void testDollarCompletion_methodResultHashEntryFromAtUseFileShowsNestedMethodKeys() {
		createParser3FileInDir("www/lib_method_result_hash_entry_at_use.p",
				"@method[]\n" +
						"$result[$.data[$.x[^method2[]]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.xxx[]]\n"
		);
		createParser3FileInDir("www/page_method_result_hash_entry_at_use.p",
				"@USE\n" +
						"lib_method_result_hash_entry_at_use.p\n" +
						"\n" +
						"@main[]\n" +
						"$res[^method[]]\n" +
						"$res.data.x.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/page_method_result_hash_entry_at_use.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Для @USE должны быть completion-варианты", elements);
		List<String> completions = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Через @USE должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_methodResultHashEntryFromUseFunctionFileShowsNestedMethodKeys() {
		createParser3FileInDir("www/lib_method_result_hash_entry_use_function.p",
				"@method[]\n" +
						"$result[$.data[$.x[^method2[]]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.xxx[]]\n"
		);
		createParser3FileInDir("www/page_method_result_hash_entry_use_function.p",
				"@main[]\n" +
						"^use[lib_method_result_hash_entry_use_function.p]\n" +
						"$res[^method[]]\n" +
						"$res.data.x.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/page_method_result_hash_entry_use_function.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Для ^use[] должны быть completion-варианты", elements);
		List<String> completions = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Через ^use[] должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_methodResultHashEntryFromAutoFileShowsNestedMethodKeys() throws Exception {
		createParser3FileInDir("www/method_result_hash_entry_auto/lib.p",
				"@method[]\n" +
						"$result[$.data[$.x[^method2[]]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.xxx[]]\n"
		);
		createAutoFile("www/method_result_hash_entry_auto",
				"@auto[]\n" +
						"^use[lib.p]\n"
		);
		createParser3FileInDir("www/method_result_hash_entry_auto/page.p",
				"@main[]\n" +
						"$res[^method[]]\n" +
						"$res.data.x.<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/method_result_hash_entry_auto/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Для auto.p должны быть completion-варианты", elements);
		List<String> completions = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Через auto.p должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_staticClassMethodResultHashEntryShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"static_class_method_result_hash_entry_nested_method.p",
				"@CLASS\n" +
						"Api\n" +
						"\n" +
						"@get[]\n" +
						"$result[$.data[$.x[^Api:nested[]]]]\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.xxx[]]\n" +
						"\n" +
						"@main[]\n" +
						"$res[^Api:get[]]\n" +
						"$res.data.x.<caret>\n"
		);

		assertTrue("Через ^Api:get[] должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_selfMethodResultHashEntryShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"self_method_result_hash_entry_nested_method.p",
				"@CLASS\n" +
						"ApiSelfNested\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get[]\n" +
						"$result[$.data[$.x[^self.nested[]]]]\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.xxx[]]\n" +
						"\n" +
						"@main[]\n" +
						"$api[^ApiSelfNested::create[]]\n" +
						"$res[^api.get[]]\n" +
						"$res.data.x.<caret>\n"
		);

		assertTrue("Через ^self.nested[] должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_partialClassMethodResultHashEntryShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"partial_class_method_result_hash_entry_nested_method.p",
				"@CLASS\n" +
						"ApiPartialNested\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get[]\n" +
						"$result[$.data[$.x[^self.nested[]]]]\n" +
						"\n" +
						"@CLASS\n" +
						"ApiPartialNested\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.xxx[]]\n" +
						"\n" +
						"@main[]\n" +
						"$api[^ApiPartialNested::create[]]\n" +
						"$res[^api.get[]]\n" +
						"$res.data.x.<caret>\n"
		);

		assertTrue("В partial-классе должен быть ключ xxx, есть: " + completions, completions.contains("xxx"));
	}

	public void testDollarCompletion_baseClassMethodResultHashEntryShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"base_class_method_result_hash_entry_nested_method.p",
				"@CLASS\n" +
						"BaseNestedResult\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.base_xxx[]]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildNestedResult\n" +
						"\n" +
						"@BASE\n" +
						"BaseNestedResult\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get[]\n" +
						"$result[$.data[$.x[^self.nested[]]]]\n" +
						"\n" +
						"@main[]\n" +
						"$api[^ChildNestedResult::create[]]\n" +
						"$res[^api.get[]]\n" +
						"$res.data.x.<caret>\n"
		);

		assertTrue("Метод из base должен дать ключ base_xxx, есть: " + completions,
				completions.contains("base_xxx"));
	}

	public void testDollarCompletion_childOverrideMethodResultHashEntryShowsNestedMethodKeys() {
		List<String> completions = getCompletions(
				"child_override_method_result_hash_entry_nested_method.p",
				"@CLASS\n" +
						"BaseOverrideNestedResult\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.base_xxx[]]\n" +
						"\n" +
						"@CLASS\n" +
						"ChildOverrideNestedResult\n" +
						"\n" +
						"@BASE\n" +
						"BaseOverrideNestedResult\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@get[]\n" +
						"$result[$.data[$.x[^self.nested[]]]]\n" +
						"\n" +
						"@nested[]\n" +
						"$result[$.child_xxx[]]\n" +
						"\n" +
						"@main[]\n" +
						"$api[^ChildOverrideNestedResult::create[]]\n" +
						"$res[^api.get[]]\n" +
						"$res.data.x.<caret>\n"
		);

		assertTrue("Override в child должен дать ключ child_xxx, есть: " + completions,
				completions.contains("child_xxx"));
		assertFalse("Base-ключ не должен побеждать override child, есть: " + completions,
				completions.contains("base_xxx"));
	}

	public void testDollarCompletion_explicitHashEntryAfterNestedMethodResultWinsAndDeduplicates() {
		List<String> completions = getCompletions(
				"explicit_hash_entry_after_nested_method_result_wins.p",
				"@main[]\n" +
						"# явное позднее значение должно переопределить method-result\n" +
						"$res[^method[]]\n" +
						"$res.data.x[$.explicit[]]\n" +
						"$res.data.x.<caret>\n" +
						"\n" +
						"@method[]\n" +
						"$result[$.data[$.x[^method2[]]]]\n" +
						"\n" +
						"@method2[]\n" +
						"$result[$.xxx[]]\n"
		);

		assertTrue("Явное позднее значение должно дать explicit, есть: " + completions,
				completions.contains("explicit"));
		assertFalse("Старый method-result ключ xxx не должен оставаться после override, есть: " + completions,
				completions.contains("xxx"));
		assertEquals("explicit не должен дублироваться: " + completions,
				1, java.util.Collections.frequency(completions, "explicit"));
	}

	public void testDollarCompletion_unknownNestedMethodResultKeepsReadChainInference() {
		List<String> completions = getCompletions(
				"unknown_nested_method_result_keeps_read_chain_inference.p",
				"@main[]\n" +
						"# неизвестный nested method-result не должен отключать read-chain inference\n" +
						"$res[^method[]]\n" +
						"$seen[$res.data.x.read_key]\n" +
						"$res.data.x.<caret>\n" +
						"\n" +
						"@method[]\n" +
						"$result[$.data[$.x[^unknown_nested_method[]]]]\n"
		);

		assertTrue("Read-chain inference должен сохранить read_key, есть: " + completions,
				completions.contains("read_key"));
	}

	public void testCaretCompletion_aliasToMainHashAfterMethodReadKeepsAllSourceKeys() {
		String base = "@main[]\n" +
				"$MAIN:CONFIG[\n" +
				"\t$.limits[\n" +
				"\t\t$.items(1)\n" +
				"\t]\n" +
				"\t$.tariffs[^array::create[]]\n" +
				"]\n" +
				"$c[$MAIN:CONFIG]\n" +
				"$t[^c.tariffs.select[;v]($v.id == 2)]\n" +
				"%CARET%\n";
		List<String> dollarCompletions = getCompletions(
				"main_hash_alias_after_method_read_dollar.p",
				base.replace("%CARET%", "$c.<caret>"));
		List<String> caretCompletions = getCompletions(
				"main_hash_alias_after_method_read_caret.p",
				base.replace("%CARET%", "^c.<caret>"));

		assertTrue("$c. должен видеть limits. из source $MAIN:CONFIG, есть: " + dollarCompletions,
				dollarCompletions.contains("limits."));
		assertTrue("$c. должен видеть tariffs. из source $MAIN:CONFIG, есть: " + dollarCompletions,
				dollarCompletions.contains("tariffs."));
		assertTrue("^c. должен видеть limits. из source $MAIN:CONFIG, есть: " + caretCompletions,
				caretCompletions.contains("limits."));
		assertTrue("^c. должен видеть tariffs. из source $MAIN:CONFIG, есть: " + caretCompletions,
				caretCompletions.contains("tariffs."));
		assertEquals("$c. не должен дублировать limits.: " + dollarCompletions,
				1, java.util.Collections.frequency(dollarCompletions, "limits."));
		assertEquals("^c. не должен дублировать limits.: " + caretCompletions,
				1, java.util.Collections.frequency(caretCompletions, "limits."));
	}

	public void testDollarAndCaretCompletion_aliasToMainHashKeepsHashEntryTypeText() {
		String base = "@main[]\n" +
				"$MAIN:CONFIG[\n" +
				"\t$.limits[\n" +
				"\t\t$.items(1)\n" +
				"\t]\n" +
				"\t$.tariffs[^array::create[]]\n" +
				"]\n" +
				"$c[$MAIN:CONFIG]\n" +
				"$t[^c.tariffs.select[;v]($v.id == 2)]\n" +
				"%CARET%\n";
		Map<String, String> dollarTypes = getCompletionTypeTexts(
				"main_hash_alias_after_method_read_dollar_type.p",
				base.replace("%CARET%", "$c.t<caret>"));
		Map<String, String> caretTypes = getCompletionTypeTexts(
				"main_hash_alias_after_method_read_caret_type.p",
				base.replace("%CARET%", "^c.t<caret>"));

		assertEquals("$c.t должен показывать тип tariffs. как array: " + dollarTypes,
				"array", dollarTypes.get("tariffs."));
		assertEquals("^c.t должен показывать тип tariffs. как array: " + caretTypes,
				"array", caretTypes.get("tariffs."));
	}

	public void testCaretCompletion_aliasToMainHashNestedCallUsesResolvedEntryType() {
		String base = "@main[]\n" +
				"$MAIN:CONFIG[\n" +
				"\t$.limits[\n" +
				"\t\t$.items(1)\n" +
				"\t]\n" +
				"\t$.tariffs[^array::create[]]\n" +
				"]\n" +
				"$c[$MAIN:CONFIG]\n" +
				"$t[^c.tariffs.select[;v]($v.id == 2)]\n" +
				"%CARET%\n";
		List<String> caretCompletions = getCompletions(
				"main_hash_alias_nested_array_caret.p",
				base.replace("%CARET%", "^c.tariffs.<caret>"));

		assertTrue("^c.tariffs. должен видеть array method select, есть: " + caretCompletions,
				caretCompletions.contains("select"));
		assertFalse("^c.tariffs. не должен показывать hash method intersections, есть: " + caretCompletions,
				caretCompletions.contains("intersections"));
	}

	public void testDollarCompletion_sqlInjectedIfReadChainBeforeWordOperatorAddsHashKey() {
		List<String> completions = getCompletions(
				"sql_injected_if_read_chain_before_word_operator.p",
				"@main[]\n" +
						"$get[^loadData[]]\n" +
						"^if($get.xxx){ok}\n" +
						"^void:sql{\n" +
						"\tUPDATE\n" +
						"\t\titems\n" +
						"\tSET\n" +
						"\t\t^if($get.status eq 'completed'){updated_at = NOW(),}\n" +
						"\t\tresponse = '$get.response'\n" +
						"\tWHERE\n" +
						"\t\tid = '$get.id'\n" +
						"}\n" +
						"$get.<caret>\n"
		);

		assertTrue("Read-chain снаружи SQL должен сохранить xxx, есть: " + completions,
				completions.contains("xxx"));
		assertTrue("Read-chain внутри SQL Parser3-выражения перед eq должен сохранить status, есть: " + completions,
				completions.contains("status"));
		assertTrue("Read-chain внутри SQL-строки должен сохранить response, есть: " + completions,
				completions.contains("response"));
		assertTrue("Read-chain внутри SQL WHERE должен сохранить id, есть: " + completions,
				completions.contains("id"));
	}

	public void testDollarCompletion_readChainBeforePlainTextAfterSpaceAddsHashKey() {
		List<String> completions = getCompletions(
				"read_chain_before_plain_text_after_space.p",
				"@main[]\n" +
						"$get[^loadData[]]\n" +
						"$get.name то нет?\n" +
						"$get.<caret>\n"
		);

		assertTrue("Read-chain перед обычным текстом после пробела должен сохранить name, есть: " + completions,
				completions.contains("name"));
	}

	public void testBuiltinDateFieldReadChain_doesNotRewriteHashEntryType() {
		createParser3FileInDir("www/test_date_field_read_chain_no_hash_rewrite.p",
				"@main[]\n" +
						"# реальный минимальный кейс date field read-chain не переписывает hash type\n" +
						"$self.options[\n" +
						"\t$.dt_end[^date::now[]]\n" +
						"]\n" +
						"^if($self.options.dt_end.hour < 7){^self.options.dt_end.ro}\n" +
						"^self.options.dt_end.r<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_date_field_read_chain_no_hash_rewrite.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После чтения системного поля date.hour должны быть методы date", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть метод date roll, есть: " + names, names.contains("roll"));
		assertFalse("Не должно быть hash.rename вместо date, есть: " + names, names.contains("rename"));
		assertFalse("Не должно быть hash.reverse вместо date, есть: " + names, names.contains("reverse"));
	}

	public void testBuiltinDateFieldReadChain_resolvesFieldType() {
		createParser3FileInDir("www/test_date_field_read_chain_resolves_field_type.p",
				"@main[]\n" +
						"# реальный минимальный кейс date field read-chain resolves field type\n" +
						"$self.options[\n" +
						"\t$.dt_end[^date::now[]]\n" +
						"]\n" +
						"^self.options.dt_end.hour.f<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_date_field_read_chain_resolves_field_type.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("У системного поля date.hour должен резолвиться тип int", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Для int должен быть format, есть: " + names, names.contains("format"));
	}

	public void testBuiltinFileFieldReadChain_doesNotRewriteHashEntryType() {
		createParser3FileInDir("www/test_file_field_read_chain_no_hash_rewrite.p",
				"@main[]\n" +
						"# реальный минимальный кейс file field read-chain не переписывает hash type\n" +
						"$self.options[\n" +
						"\t$.src[^file::load[/tmp/test.txt]]\n" +
						"]\n" +
						"^if($self.options.src.text){^self.options.src.ba}\n" +
						"^self.options.src.b<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_file_field_read_chain_no_hash_rewrite.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("После чтения системного поля file.text должны быть методы file", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Должен быть метод file base64, есть: " + names, names.contains("base64"));
		assertFalse("Не должно быть hash.rename вместо file, есть: " + names, names.contains("rename"));
		assertFalse("Не должно быть hash.reverse вместо file, есть: " + names, names.contains("reverse"));
	}

	public void testBuiltinFileFieldReadChain_resolvesFieldType() {
		createParser3FileInDir("www/test_file_field_read_chain_resolves_field_type.p",
				"@main[]\n" +
						"# реальный минимальный кейс file field read-chain resolves field type\n" +
						"$self.options[\n" +
						"\t$.src[^file::load[/tmp/test.txt]]\n" +
						"]\n" +
						"^self.options.src.text.tr<caret>\n"
		);
		VirtualFile vf = myFixture.findFileInTempDir("www/test_file_field_read_chain_resolves_field_type.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("У системного поля file.text должен резолвиться тип string", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("Для string должен быть trim, есть: " + names, names.contains("trim"));
	}

	public void testCaretVarMethodCompletion_localAliasToMainObjectFromAuto() {
		createParser3FileInDir("main_alias_object_completion/www/auto.p",
				"@USE\n" +
						"classes/query-service.p\n" +
						"\n" +
						"@auto[]\n" +
						"$MAIN:sql[^queryService::create[]]\n"
		);
		createParser3FileInDir("main_alias_object_completion/www/classes/query-service.p",
				"@CLASS\n" +
						"queryService\n" +
						"\n" +
						"@create[]\n" +
						"\n" +
						"@table[query;options]\n" +
						"$result[^table::sql{$query}[$options]]\n"
		);
		createParser3FileInDir("main_alias_object_completion/www/users/list.p",
				"@main[][oSql]\n" +
						"$oSql[$MAIN:sql]\n" +
						"^oSql.<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("main_alias_object_completion/www/users/list.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("У локального алиаса на $MAIN:sql должны быть методы queryService", elements);
		List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
		assertTrue("У ^oSql. должен быть метод table из queryService, есть: " + names, names.contains("table"));
	}

	public void testObjectMethodCompletionUsesBracesWhenResultCallUsesBraces() {
		createParser3FileInDir("method_braces_completion/www/auto.p",
				"@USE\n" +
						"classes/Site.p\n" +
						"classes/MySql.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^Site::create[]]\n"
		);
		createParser3FileInDir("method_braces_completion/www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSql[^MySql::create[]]\n" +
						"$result[$self]\n"
		);
		createParser3FileInDir("method_braces_completion/www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@plain[]\n" +
						"$result[^hash::create[]]\n" +
						"\n" +
						"@table[query]\n" +
						"$result[^table::sql{SELECT id, name FROM users}]\n"
		);
		createParser3FileInDir("method_braces_completion/www/page.p",
				"@main[]\n" +
						"^site.oSql.ta<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_braces_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("table");

		String text = myFixture.getFile().getText();
		assertTrue("Метод с $result[^...{...}] должен вставляться с {}: " + text, text.contains("^site.oSql.table{}"));
		assertFalse("Метод с $result[^...{...}] не должен вставляться с []: " + text, text.contains("^site.oSql.table[]"));
	}

	public void testObjectMethodCompletionKeepsSquareBracketsWhenResultCallUsesSquareBrackets() {
		createParser3FileInDir("method_square_completion/www/auto.p",
				"@USE\n" +
						"classes/Service.p\n" +
						"\n" +
						"@auto[]\n" +
						"$service[^Service::create[]]\n"
		);
		createParser3FileInDir("method_square_completion/www/classes/Service.p",
				"@CLASS\n" +
						"Service\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@plain[]\n" +
						"$result[^hash::create[]]\n"
		);
		createParser3FileInDir("method_square_completion/www/page.p",
				"@main[]\n" +
						"^service.pla<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_square_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("plain");

		String text = myFixture.getFile().getText();
		assertTrue("Метод без $result[^...{...}] должен сохранить []: " + text, text.contains("^service.plain[]"));
		assertFalse("Метод без $result[^...{...}] не должен вставляться с {}: " + text, text.contains("^service.plain{}"));
	}

	public void testObjectMethodCompletionUsesBracesForBaseMethodWithNestedSqlResult() {
		createParser3FileInDir("method_base_braces_completion/www/auto.p",
				"@USE\n" +
						"classes/Site.p\n" +
						"classes/MySql.p\n" +
						"classes/Sql.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^Site::create[]]\n"
		);
		createParser3FileInDir("method_base_braces_completion/www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSql[^MySql::create[]]\n" +
						"$result[$self]\n"
		);
		createParser3FileInDir("method_base_braces_completion/www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"\n" +
						"@USE\n" +
						"Sql.p\n" +
						"\n" +
						"@BASE\n" +
						"Sql\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n"
		);
		createParser3FileInDir("method_base_braces_completion/www/classes/Sql.p",
				"@CLASS\n" +
						"Sql\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"\n" +
						"@_getOptions[jQuery;sType;hSqlOption;hCacheOption]\n" +
						"$result[\n" +
						"\t$.sQuery[$jQuery]\n" +
						"\t$.sType[$sType]\n" +
						"]\n" +
						"\n" +
						"@_sql[hOption;jBody]\n" +
						"$result[$jBody]\n" +
						"\n" +
						"@_measure[hOption;jBody]\n" +
						"$result[$jBody]\n" +
						"\n" +
						"@table[jQuery;hSqlOption;hCacheOption][hOption]\n" +
						"$hOption[^self._getOptions{$jQuery}[table;$hSqlOption;$hCacheOption]]\n" +
						"^self._sql[$hOption]{^self._measure[$hOption]{$result[^table::sql{$hOption.sQuery}[$hSqlOption]]}}\n"
		);
		createParser3FileInDir("method_base_braces_completion/www/page.p",
				"@main[]\n" +
						"^site.oSql.ta<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_base_braces_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("table");

		String text = myFixture.getFile().getText();
		assertTrue("Метод базового класса с вложенным $result[^table::sql{...}] должен вставляться с {}: " + text,
				text.contains("^site.oSql.table{}"));
		assertFalse("Метод базового класса с вложенным $result[^table::sql{...}] не должен вставляться с []: " + text,
				text.contains("^site.oSql.table[]"));
	}

	public void testObjectMethodCompletionKeepsBracesWhenDotTemplateHasSameName() {
		withUserTemplates(List.of(createUserTemplate(
				"table",
				"Тестовый dot-шаблон с тем же именем",
				".table[]"
		)), () -> {
			createParser3FileInDir("method_braces_template_collision/www/auto.p",
					"@USE\n" +
							"classes/Site.p\n" +
							"classes/MySql.p\n" +
							"classes/Sql.p\n" +
							"\n" +
							"@auto[]\n" +
							"$site[^Site::create[]]\n"
			);
			createParser3FileInDir("method_braces_template_collision/www/classes/Site.p",
					"@CLASS\n" +
							"Site\n" +
							"\n" +
							"@create[]\n" +
							"$self.oSql[^MySql::create[]]\n" +
							"$result[$self]\n"
			);
			createParser3FileInDir("method_braces_template_collision/www/classes/MySql.p",
					"@CLASS\n" +
							"MySql\n" +
							"\n" +
							"@USE\n" +
							"Sql.p\n" +
							"\n" +
							"@BASE\n" +
							"Sql\n" +
							"\n" +
							"@create[]\n" +
							"^BASE:create[]\n"
			);
			createParser3FileInDir("method_braces_template_collision/www/classes/Sql.p",
					"@CLASS\n" +
							"Sql\n" +
							"\n" +
							"@create[]\n" +
							"$result[$self]\n" +
							"\n" +
							"@table[jQuery;hSqlOption;hCacheOption][hOption]\n" +
							"$hOption[\n" +
							"\t$.sQuery[$jQuery]\n" +
							"\t$.sType[table]\n" +
							"]\n" +
							"^self._sql[$hOption]{^self._measure[$hOption]{$result[^table::sql{$hOption.sQuery}[$hSqlOption]]}}\n" +
							"\n" +
							"@_sql[hOption;jBody]\n" +
							"$result[$jBody]\n" +
							"\n" +
							"@_measure[hOption;jBody]\n" +
							"$result[$jBody]\n"
			);
			createParser3FileInDir("method_braces_template_collision/www/page.p",
					"@main[]\n" +
							"^site.oSql.ta<caret>\n"
			);

			VirtualFile vf = myFixture.findFileInTempDir("method_braces_template_collision/www/page.p");
			myFixture.configureFromExistingVirtualFile(vf);

			myFixture.complete(CompletionType.BASIC);
			LookupElement[] elements = myFixture.getLookupElements();
			assertNotNull("Должны быть варианты completion", elements);
			List<String> names = Arrays.stream(elements).map(LookupElement::getLookupString).collect(Collectors.toList());
			assertTrue("В completion должен быть метод/template table, есть: " + names, names.contains("table"));

			selectCompletionByEnter("table");

			String text = myFixture.getFile().getText();
			assertTrue("Метод должен иметь приоритет над одноимённым dot-шаблоном и вставляться с {}: " + text,
					text.contains("^site.oSql.table{}"));
			assertFalse("Одноимённый dot-шаблон не должен подменять метод на []: " + text,
					text.contains("^site.oSql.table[]"));
		});
	}

	public void testObjectMethodCompletionCurrentItemInsertsBracesForBaseSqlTable() {
		createParser3FileInDir("method_base_braces_current_item/www/auto.p",
				"@USE\n" +
						"classes/Site.p\n" +
						"classes/MySql.p\n" +
						"classes/Sql.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^Site::create[]]\n"
		);
		createParser3FileInDir("method_base_braces_current_item/www/classes/Site.p",
				"@CLASS\n" +
						"Site\n" +
						"\n" +
						"@create[]\n" +
						"$self.oSql[^MySql::create[]]\n" +
						"$result[$self]\n"
		);
		createParser3FileInDir("method_base_braces_current_item/www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"\n" +
						"@USE\n" +
						"Sql.p\n" +
						"\n" +
						"@BASE\n" +
						"Sql\n" +
						"\n" +
						"@create[]\n" +
						"^BASE:create[]\n"
		);
		createParser3FileInDir("method_base_braces_current_item/www/classes/Sql.p",
				"@CLASS\n" +
						"Sql\n" +
						"\n" +
						"@create[]\n" +
						"$result[$self]\n" +
						"#end @create[]\n" +
						"\n" +
						"@table[jQuery;hSqlOption;hCacheOption][hOption]\n" +
						"$hOption[^self._getOptions{$jQuery}[table;$hSqlOption;$hCacheOption]]\n" +
						"^self._sql[$hOption]{^self._measure[$hOption]{$result[^table::sql{$hOption.sQuery}[$hSqlOption]]}}\n" +
						"#end @table[]\n" +
						"\n" +
						"@hash[jQuery;hSqlOption;hCacheOption][hOption]\n" +
						"$hOption[^self._getOptions{$jQuery}[hash;$hSqlOption;$hCacheOption]]\n" +
						"^self._sql[$hOption]{^self._measure[$hOption]{$result[^hash::sql{$hOption.sQuery}[$hSqlOption]]}}\n" +
						"#end @hash[]\n"
		);
		createParser3FileInDir("method_base_braces_current_item/www/page.p",
				"@main[]\n" +
						"^site.oSql.ta<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_base_braces_current_item/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
		assertEquals("Текущий lookup item должен быть первым элементом списка",
				elements[0], myFixture.getLookup().getCurrentItem());
		assertEquals("Первым должен быть метод table", "table", elements[0].getLookupString());
		myFixture.finishLookup('\n');

		String text = myFixture.getFile().getText();
		assertTrue("Enter по первому table должен вставить {}: " + text,
				text.contains("^site.oSql.table{}"));
		assertFalse("Enter по первому table не должен вставлять []: " + text,
				text.contains("^site.oSql.table[]"));
	}

	public void testObjectMethodCompletionUsesBracesForBaseSqlTableThroughClassPropertyAlias() {
		createParser3FileInDir("method_base_braces_property_alias/www/auto.p",
				"@USE\n" +
						"classes/site.p\n" +
						"classes/MySql.p\n" +
						"classes/Sql.p\n" +
						"\n" +
						"@auto[]\n" +
						"$site[^site::create[]]\n"
		);
		createParser3FileInDir("method_base_braces_property_alias/www/classes/site.p",
				"@CLASS\n" +
						"site\n" +
						"\n" +
						"@create[setting][locals]\n" +
						"$self.dbSQL[^MySql::create[$setting.connectString]]\n" +
						"$self.db[$self.dbSQL]\n" +
						"$result[$self]\n"
		);
		createParser3FileInDir("method_base_braces_property_alias/www/classes/MySql.p",
				"@CLASS\n" +
						"MySql\n" +
						"\n" +
						"@USE\n" +
						"Sql.p\n" +
						"\n" +
						"@BASE\n" +
						"Sql\n" +
						"\n" +
						"@create[connectString;options]\n" +
						"^BASE:create[$connectString;$options]\n"
		);
		createParser3FileInDir("method_base_braces_property_alias/www/classes/Sql.p",
				"@CLASS\n" +
						"Sql\n" +
						"\n" +
						"@create[connectString;options]\n" +
						"$result[$self]\n" +
						"#end @create[]\n" +
						"\n" +
						"@table[query;sqlOptions;cacheOptions][options]\n" +
						"$options[^self._getOptions{$query}[table;$sqlOptions;$cacheOptions]]\n" +
						"^self._sql[$options]{^self._measure[$options]{$result[^table::sql{$options.query}[$sqlOptions]]}}\n" +
						"#end @table[]\n" +
						"\n" +
						"@hash[query;sqlOptions;cacheOptions][options]\n" +
						"$options[^self._getOptions{$query}[hash;$sqlOptions;$cacheOptions]]\n" +
						"^self._sql[$options]{^self._measure[$options]{$result[^hash::sql{$options.query}[$sqlOptions]]}}\n" +
						"#end @hash[]\n" +
						"\n" +
						"@_getOptions[query;type;sqlOptions;cacheOptions]\n" +
						"$result[$.query[$query] $.type[$type]]\n" +
						"\n" +
						"@_sql[options;body]\n" +
						"$result[$body]\n" +
						"\n" +
						"@_measure[options;body]\n" +
						"$result[$body]\n"
		);
		createParser3FileInDir("method_base_braces_property_alias/www/page.p",
				"@main[]\n" +
						"^site.db.table[]\n" +
						"^site.db.ta<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_base_braces_property_alias/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		P3ScopeContext scopeContext = new P3ScopeContext(getProject(), vf, myFixture.getCaretOffset());
		ru.artlebedev.parser3.index.P3ResolverContext resolverContext =
				new ru.artlebedev.parser3.index.P3ResolverContext(
						getProject(),
						vf,
						myFixture.getCaretOffset(),
						scopeContext.getVariableSearchFiles(),
						ru.artlebedev.parser3.index.P3ResolverContext.Mode.COMPLETION,
						ru.artlebedev.parser3.index.P3ResolverContext.LookupMode.CALL
				)
						.withCompletionPrefix("ta")
						.withRootCompletionShapeFastPath(true);
		ru.artlebedev.parser3.index.P3ResolveResult resolvedSite =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject()).resolveChainResult(
						"site",
						resolverContext.withCompletionPrefix(""),
						scopeContext.getClassSearchFiles(),
						scopeContext.hasAutouse()
				);
		List<String> siteDebug = resolvedSite != null
				? resolvedSite.completionItems.stream()
				.map(element -> element.lookupName
						+ ":"
						+ element.kind
						+ "/"
						+ element.provenance.kind
						+ "/"
						+ element.shape.className)
				.collect(Collectors.toList())
				: Collections.emptyList();
		assertNotNull("Resolver должен определить site перед nested completion", resolvedSite);
		assertTrue("Resolver должен видеть class property db у site, class="
						+ resolvedSite.currentShape.className
						+ " provenance=" + resolvedSite.provenance.kind
						+ "/" + resolvedSite.provenance.sourceExpression
						+ " items=" + siteDebug,
				siteDebug.stream().anyMatch(item -> item.startsWith("db:CLASS_PROPERTY/")));
		ru.artlebedev.parser3.index.P3ResolveResult resolvedDb =
				ru.artlebedev.parser3.index.P3VariableIndex.getInstance(getProject()).resolveChainResult(
						"site.db",
						resolverContext,
						scopeContext.getClassSearchFiles(),
						scopeContext.hasAutouse()
				);
		List<String> resolverDebug = resolvedDb != null
				? resolvedDb.completionItems.stream()
				.map(element -> element.lookupName
						+ ":"
						+ element.kind
						+ "/"
						+ element.provenance.kind
						+ "/"
						+ element.provenance.sourceExpression)
				.collect(Collectors.toList())
				: Collections.emptyList();
		List<String> resolverDiagnostics = resolvedDb != null
				? resolvedDb.diagnostics.stream()
				.map(diagnostic -> diagnostic.kind
						+ ":"
						+ diagnostic.message
						+ ":"
						+ (diagnostic.element != null
						? diagnostic.element.kind + "/" + diagnostic.element.provenance.kind + "/" + diagnostic.element.shape.className
						: diagnostic.segment != null
						? diagnostic.segment.kind + "/" + diagnostic.segment.provenance.kind + "/" + diagnostic.segment.shape.className
						: "null"))
				.collect(Collectors.toList())
				: Collections.emptyList();
		assertNotNull("Resolver должен определить site.db перед UI completion", resolvedDb);
		assertTrue("Resolver должен оставить method table через alias свойства класса, class="
						+ resolvedDb.currentShape.className
						+ " provenance=" + resolvedDb.provenance.kind
						+ "/" + resolvedDb.provenance.sourceExpression
						+ " items=" + resolverDebug
						+ " diagnostics=" + resolverDiagnostics,
				resolverDebug.stream().anyMatch(item -> item.startsWith("table:METHOD/")));

		myFixture.complete(CompletionType.BASIC);
		LookupElement[] elements = myFixture.getLookupElements();
		assertNotNull("Должны быть варианты completion", elements);
		List<String> completionDebug = Arrays.stream(elements)
				.map(element -> {
					ru.artlebedev.parser3.index.P3ResolvedElement resolvedElement =
							element.getUserData(P3VariableMethodCompletionContributor.RESOLVED_ELEMENT_KEY);
					return element.getLookupString()
							+ ":"
							+ (resolvedElement != null
							? resolvedElement.kind + "/" + resolvedElement.provenance.kind + "/"
							+ resolvedElement.provenance.sourceExpression
							: "no-source");
				})
				.collect(Collectors.toList());
		if (myFixture.getLookup() != null) {
			assertNotNull("Первый lookup item должен быть выбран", myFixture.getLookup().getCurrentItem());
			assertEquals("Текущий lookup item должен быть первым элементом списка",
					elements[0], myFixture.getLookup().getCurrentItem());
			assertEquals("Первым должен быть метод table", "table", elements[0].getLookupString());
			myFixture.finishLookup('\n');
		}

		String text = myFixture.getFile().getText();
		assertTrue("Enter по table через alias свойства класса должен вставить {}, elements=" + completionDebug + ": " + text,
				text.contains("^site.db.table[]\n^site.db.table{}"));
		assertFalse("Enter по table через alias свойства класса не должен вставлять [] во второй вызов, elements=" + completionDebug + ": " + text,
				text.contains("^site.db.table[]\n^site.db.table[]"));
	}

	public void testMainMethodCompletionUsesBracesWhenResultCallUsesBraces() {
		createParser3FileInDir("method_main_braces_completion/www/page.p",
				"@main[]\n" +
						"^ren<caret>\n" +
						"\n" +
						"@render[]\n" +
						"$result[^format{text}]\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_main_braces_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("render");

		String text = myFixture.getFile().getText();
		assertTrue("MAIN-метод с $result[^method{...}] должен вставляться с {}: " + text, text.contains("^render{}"));
		assertFalse("MAIN-метод с $result[^method{...}] не должен вставляться с []: " + text, text.contains("^render[]"));
	}

	public void testMainMethodCompletionUsesBracesWhenResultCallHasArgumentsBeforeBody() {
		createParser3FileInDir("method_connect_braces_completion/www/page.p",
				"@main[]\n" +
						"^ser<caret>\n" +
						"\n" +
						"@server[commands]\n" +
						"$result[^connect[$MAIN:SQL_CONNECTSTR]{^void:sql{set charset utf8} $commands}]\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_connect_braces_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("server");

		String text = myFixture.getFile().getText();
		assertTrue("MAIN-метод с $result[^connect[...]{...}] должен вставляться с {}: " + text,
				text.contains("^server{}"));
		assertFalse("MAIN-метод с $result[^connect[...]{...}] не должен вставляться с []: " + text,
				text.contains("^server[]"));
	}

	public void testMainMethodCompletionKeepsSquareBracketsWhenResultHashContainsNestedCurlySqlCall() {
		createParser3FileInDir("method_nested_curly_result_hash_completion/www/api/mod.p",
				"@mod_code_tags[]\n" +
						"$result[\n" +
						"\t$.ok(true)\n" +
						"\t$.data[\n" +
						"\t\t$.items[^array::sql{SELECT id, name FROM items ORDER BY id}]\n" +
						"\t]\n" +
						"]\n"
		);
		createParser3FileInDir("method_nested_curly_result_hash_completion/www/page.p",
				"@main[]\n" +
						"^use[api/mod.p]\n" +
						"^mod_code_ta<caret>\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_nested_curly_result_hash_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("mod_code_tags");

		String text = myFixture.getFile().getText();
		assertTrue("Метод с hash-результатом и вложенным ^array::sql{...} должен вставляться с []: " + text,
				text.contains("^mod_code_tags[]"));
		assertFalse("Вложенный ^array::sql{...} внутри hash-результата не должен переключать метод на {}: " + text,
				text.contains("^mod_code_tags{}"));
	}

	public void testMethodCompletionDoesNotUseParenthesesFromResultCall() {
		createParser3FileInDir("method_parentheses_completion/www/page.p",
				"@main[]\n" +
						"^ren<caret>\n" +
						"\n" +
						"@render[]\n" +
						"$result[^format(text)]\n"
		);

		VirtualFile vf = myFixture.findFileInTempDir("method_parentheses_completion/www/page.p");
		myFixture.configureFromExistingVirtualFile(vf);

		myFixture.complete(CompletionType.BASIC);
		selectCompletionByEnter("render");

		String text = myFixture.getFile().getText();
		assertTrue("Метод с $result[^method(...)] должен остаться на []: " + text, text.contains("^render[]"));
		assertFalse("Метод с $result[^method(...)] не должен вставляться с (): " + text, text.contains("^render()"));
	}
}
