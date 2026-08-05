package ru.artlebedev.parser3.performance;

import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.IndexingTestUtil;
import org.jetbrains.annotations.NotNull;
import ru.artlebedev.parser3.Parser3TestCase;
import ru.artlebedev.parser3.index.P3ResolverContext;
import ru.artlebedev.parser3.index.P3VariableIndex;
import ru.artlebedev.parser3.index.P3VariableSymbol;
import ru.artlebedev.parser3.references.P3VariableUsageService;
import ru.artlebedev.parser3.settings.Parser3ProjectSettings;
import ru.artlebedev.parser3.visibility.P3ScopeContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Проверяет точность и latency Find Usages на тысяче одноимённых свойств.
 */
public final class P3VariableUsagesBenchmark extends Parser3TestCase {
	private static final int FILE_COUNT = 1000;

	public void testExactVariableUsagesStayWithinLatencyBudget() {
		String targetContent =
				"@CLASS\n"
						+ "TargetCatalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$warmup[value]\n"
						+ "$warmup_copy[$warmup]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$work.id]\n"
						+ "^work.foreach[;item]{$copy[$item]}\n"
						+ "$self.work.name[value]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"classes/TargetCatalog.p",
				targetContent
		);
		for (int i = 1; i < FILE_COUNT; i++) {
			String className = "DecoyCatalog" + i;
			createParser3FileInDir(
					"classes/" + className + ".p",
					buildDecoyFile(className, i)
			);
		}
		waitForIndexes();

		P3VariableUsageService service =
				P3VariableUsageService.getInstance(getProject());
		GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());
		P3VariableSymbol warmup = resolveSymbol(
				targetFile,
				targetContent.indexOf("$warmup_copy[$warmup]")
						+ "$warmup_copy[$".length(),
				"warmup"
		);
		service.findUsages(warmup, scope);

		P3VariableSymbol target = resolveSymbol(
				targetFile,
				targetContent.indexOf("$work.id") + 1,
				"work"
		);
		long coldStart = System.nanoTime();
		List<P3VariableUsageService.VariableUsage> cold =
				service.findUsages(target, scope);
		long coldMs = elapsedMillis(coldStart);

		List<Long> warmRuns = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			long warmStart = System.nanoTime();
			List<P3VariableUsageService.VariableUsage> warm =
					service.findUsages(target, scope);
			warmRuns.add(elapsedMillis(warmStart));
			assertSame("Warm path должен вернуть кешированный immutable snapshot", cold, warm);
		}

		assertEquals(
				List.of(
						targetContent.indexOf("$self.work[") + 1,
						targetContent.indexOf("$work.id") + 1,
						targetContent.indexOf("^work.foreach") + 1,
						targetContent.indexOf("$self.work.name") + 1
				),
				usageOffsets(cold, targetFile)
		);
		long warmMaxMs = warmRuns.stream()
				.mapToLong(Long::longValue)
				.max()
				.orElse(0L);
		assertTrue(
				"Cold Find Usages должен укладываться в 100ms: " + coldMs + "ms",
				coldMs <= 100L
		);
		assertTrue(
				"Warm Find Usages должен укладываться в 20ms: " + warmRuns,
				warmMaxMs <= 20L
		);
		System.out.println("[P3Benchmark] variable-usages files=" + FILE_COUNT
				+ " candidatesWithSameName=" + FILE_COUNT
				+ " coldMs=" + coldMs
				+ " warmRunsMs=" + warmRuns
				+ " usages=" + cold.size());
	}

	public void testExactHashKeyUsagesStayWithinLatencyBudget() {
		String targetContent =
				"@CLASS\n"
						+ "TargetCatalog\n"
						+ "\n"
						+ "@create[]\n"
						+ "$self.work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$self.alias[$self.work]\n"
						+ "$copy[$self.work.id]\n"
						+ "$alias_copy[$self.alias.id]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"hash-keys/TargetCatalog.p",
				targetContent
		);
		for (int i = 1; i < FILE_COUNT; i++) {
			String className = "DecoyCatalog" + i;
			createParser3FileInDir(
					"hash-keys/" + className + ".p",
					buildAliasDecoyFile(className, i)
			);
		}
		waitForIndexes();

		P3VariableUsageService service =
				P3VariableUsageService.getInstance(getProject());
		GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());
		int declarationOffset = targetContent.indexOf("$.id") + "$.".length();

		long coldStart = System.nanoTime();
		P3VariableUsageService.DeclarationUsageResult result =
				service.findDeclarationUsages(targetFile, declarationOffset, scope);
		assertNotNull("Resolver должен определить identity hash key", result);
		List<P3VariableUsageService.VariableUsage> cold =
				result.usages();
		long coldMs = elapsedMillis(coldStart);

		List<Long> warmRuns = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			long warmStart = System.nanoTime();
			P3VariableUsageService.DeclarationUsageResult warmResult =
					service.findDeclarationUsages(targetFile, declarationOffset, scope);
			assertNotNull("Warm resolver должен определить identity hash key", warmResult);
			List<P3VariableUsageService.VariableUsage> warm =
					warmResult.usages();
			warmRuns.add(elapsedMillis(warmStart));
			assertSame("Warm path должен вернуть кешированный immutable snapshot", cold, warm);
		}

		assertEquals(
				List.of(
						targetContent.indexOf("$self.work.id") + "$self.work.".length(),
						targetContent.indexOf("$self.alias.id") + "$self.alias.".length()
				),
				usageOffsets(cold, targetFile)
		);
		long warmMaxMs = warmRuns.stream()
				.mapToLong(Long::longValue)
				.max()
				.orElse(0L);
		System.out.println("[P3Benchmark] hash-key-usages files=" + FILE_COUNT
				+ " candidatesWithSameKey=" + FILE_COUNT
				+ " coldMs=" + coldMs
				+ " warmRunsMs=" + warmRuns
				+ " usages=" + cold.size());
		assertTrue(
				"Cold hash-key usages должен укладываться в 100ms: " + coldMs + "ms",
				coldMs <= 100L
		);
		assertTrue(
				"Warm hash-key usages должен укладываться в 20ms: " + warmRuns,
				warmMaxMs <= 20L
		);
	}

	public void testExactMainHashKeyUsagesStayWithinLatencyBudget() {
		String targetContent =
				"@main[]\n"
						+ "$target[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$copy[$target.id]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"main-hash-keys/target.p",
				targetContent
		);
		for (int i = 1; i < FILE_COUNT; i++) {
			createParser3FileInDir(
					"main-hash-keys/decoy" + i + ".p",
					"@main[]\n"
							+ "$decoy" + i + "[$.id[" + i + "]]\n"
							+ "$copy[$decoy" + i + ".id]\n"
			);
		}
		waitForIndexes();

		P3VariableUsageService service =
				P3VariableUsageService.getInstance(getProject());
		GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());
		int declarationOffset = targetContent.indexOf("$.id") + "$.".length();

		long coldStart = System.nanoTime();
		P3VariableUsageService.DeclarationUsageResult result =
				service.findDeclarationUsages(targetFile, declarationOffset, scope);
		assertNotNull("Resolver должен определить identity MAIN hash key", result);
		List<P3VariableUsageService.VariableUsage> cold =
				result.usages();
		long coldMs = elapsedMillis(coldStart);

		List<Long> warmRuns = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			long warmStart = System.nanoTime();
			P3VariableUsageService.DeclarationUsageResult warmResult =
					service.findDeclarationUsages(targetFile, declarationOffset, scope);
			assertNotNull("Warm resolver должен определить identity MAIN hash key", warmResult);
			List<P3VariableUsageService.VariableUsage> warm =
					warmResult.usages();
			warmRuns.add(elapsedMillis(warmStart));
			assertSame("Warm MAIN path должен вернуть кешированный снимок", cold, warm);
		}

		assertEquals(
				List.of(targetContent.indexOf("$target.id") + "$target.".length()),
				usageOffsets(cold, targetFile)
		);
		long warmMaxMs = warmRuns.stream()
				.mapToLong(Long::longValue)
				.max()
				.orElse(0L);
		System.out.println("[P3Benchmark] main-hash-key-usages files=" + FILE_COUNT
				+ " candidatesWithSameKey=" + FILE_COUNT
				+ " coldMs=" + coldMs
				+ " warmRunsMs=" + warmRuns
				+ " usages=" + cold.size());
		assertTrue(
				"Cold MAIN hash-key usages должен укладываться в 100ms: " + coldMs + "ms",
				coldMs <= 100L
		);
		assertTrue(
				"Warm MAIN hash-key usages должен укладываться в 20ms: " + warmRuns,
				warmMaxMs <= 20L
		);
	}

	public void testMethodResultHashKeyUsagesStayWithinLatencyBudget()
			throws Exception {
		setDocumentRoot("method-results");
		setMethodCompletionMode(Parser3ProjectSettings.MethodCompletionMode.USE_ONLY);
		String targetContent =
				"@build[][locals]\n"
						+ "$work[\n"
						+ "\t$.id[1]\n"
						+ "]\n"
						+ "$result[$work]\n";
		String consumerContent =
				"@main[][locals]\n"
						+ "^use[target.p]\n"
						+ "$data[^build[]]\n"
						+ "$copy[$data.id]\n";
		VirtualFile targetFile = createParser3FileInDir(
				"method-results/target.p",
				targetContent
		);
		VirtualFile consumerFile = createParser3FileInDir(
				"method-results/consumer.p",
				consumerContent
		);
		for (int i = 2; i < FILE_COUNT; i++) {
			createParser3FileInDir(
					"method-results/decoy" + i + ".p",
					"@build" + i + "[][locals]\n"
							+ "$work[$.id[" + i + "]]\n"
							+ "$result[$work]\n"
							+ "@main[][locals]\n"
							+ "$data[^build" + i + "[]]\n"
							+ "$copy[$data.id]\n"
			);
		}
		waitForIndexes();

		P3VariableUsageService service =
				P3VariableUsageService.getInstance(getProject());
		GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());
		int declarationOffset = targetContent.indexOf("$.id") + "$.".length();

		long coldStart = System.nanoTime();
		P3VariableUsageService.DeclarationUsageResult result =
				service.findDeclarationUsages(targetFile, declarationOffset, scope);
		assertNotNull("Resolver должен определить result hash key", result);
		List<P3VariableUsageService.VariableUsage> cold =
				result.usages();
		long coldMs = elapsedMillis(coldStart);

		List<Long> warmRuns = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			long warmStart = System.nanoTime();
			P3VariableUsageService.DeclarationUsageResult warmResult =
					service.findDeclarationUsages(targetFile, declarationOffset, scope);
			assertNotNull("Warm resolver должен определить result hash key", warmResult);
			List<P3VariableUsageService.VariableUsage> warm =
					warmResult.usages();
			warmRuns.add(elapsedMillis(warmStart));
			assertSame("Warm method-result path должен вернуть кеш", cold, warm);
		}

		assertEquals(
				List.of(consumerContent.indexOf("$data.id") + "$data.".length()),
				usageOffsets(cold, consumerFile)
		);
		long warmMaxMs = warmRuns.stream()
				.mapToLong(Long::longValue)
				.max()
				.orElse(0L);
		System.out.println("[P3Benchmark] method-result-hash-key-usages files="
				+ FILE_COUNT
				+ " coldMs=" + coldMs
				+ " warmRunsMs=" + warmRuns
				+ " usages=" + cold.size());
		assertTrue(
				"Cold method-result hash-key usages должен укладываться в 100ms: "
						+ coldMs + "ms",
				coldMs <= 100L
		);
		assertTrue(
				"Warm method-result hash-key usages должен укладываться в 20ms: "
						+ warmRuns,
				warmMaxMs <= 20L
		);
	}

	private static @NotNull String buildDecoyFile(
			@NotNull String className,
			int number
	) {
		return "@CLASS\n"
				+ className + "\n"
				+ "\n"
				+ "@create[]\n"
				+ "$self.work[\n"
				+ "\t$.id[" + number + "]\n"
				+ "]\n"
				+ "$copy[$work.id]\n"
				+ "^work.foreach[;item]{$copy[$item]}\n";
	}

	private static @NotNull String buildAliasDecoyFile(
			@NotNull String className,
			int number
	) {
		return "@CLASS\n"
				+ className + "\n"
				+ "\n"
				+ "@create[]\n"
				+ "$self.work[\n"
				+ "\t$.id[" + number + "]\n"
				+ "]\n"
				+ "$self.alias[$self.work]\n"
				+ "$copy[$self.work.id]\n"
				+ "$alias_copy[$self.alias.id]\n";
	}

	private @NotNull P3VariableSymbol resolveSymbol(
			@NotNull VirtualFile file,
			int offset,
			@NotNull String varKey
	) {
		P3ScopeContext scopeContext =
				new P3ScopeContext(getProject(), file, offset);
		P3VariableSymbol symbol = P3VariableIndex.getInstance(getProject())
				.resolveVariableSymbol(
						varKey,
						new P3ResolverContext(
								getProject(),
								file,
								offset,
								scopeContext.getVariableSearchFiles(),
								P3ResolverContext.Mode.NAVIGATION,
								P3ResolverContext.LookupMode.READ,
								false
						)
				);
		assertNotNull("Resolver должен определить identity для " + varKey, symbol);
		return symbol;
	}

	private static @NotNull List<Integer> usageOffsets(
			@NotNull List<P3VariableUsageService.VariableUsage> usages,
			@NotNull VirtualFile file
	) {
		List<Integer> result = new ArrayList<>();
		for (P3VariableUsageService.VariableUsage usage : usages) {
			if (file.equals(usage.getFile())) {
				result.add(usage.getStartOffset());
			}
		}
		Collections.sort(result);
		return result;
	}

	private void waitForIndexes() {
		PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
		DumbService.getInstance(getProject()).waitForSmartMode();
		IndexingTestUtil.waitUntilIndexesAreReady(getProject());
	}

	private static long elapsedMillis(long startNanos) {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
	}
}
