package ru.artlebedev.parser3.settings;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.notification.NotificationAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import ru.artlebedev.parser3.Parser3FileType;
import ru.artlebedev.parser3.index.P3CompletionSymbolCache;
import ru.artlebedev.parser3.index.P3IndexMaintenance;

import java.util.function.Consumer;

/**
 * Запускается при открытии проекта.
 * Автоматически определяет настройки Parser3 если они не заданы.
 * Также проверяет целостность индексов и переиндексирует при необходимости.
 *
 * Используем StartupActivity.DumbAware вместо ProjectActivity,
 * так как ProjectActivity — это Kotlin suspend fun и плохо работает из Java.
 */
public final class P3SettingsAutoDetectionActivity implements StartupActivity.DumbAware {
	private static volatile @Nullable Consumer<Boolean> indexProbeThreadObserver;

	@TestOnly
	public static void setIndexProbeThreadObserverForTests(
			@Nullable Consumer<Boolean> observer
	) {
		indexProbeThreadObserver = observer;
	}

	@Override
	public void runActivity(@NotNull Project project) {
		P3IndexMaintenance.bootstrapIndexesIfNeeded(project);
		boolean detectionRequired = !wasDetectionPerformed(project);
		P3ProjectSettingsDetector detector = detectionRequired
				? P3ProjectSettingsDetector.getInstance(project)
				: null;
		ReadAction.nonBlocking(() -> collectStartupFacts(project, detectionRequired, detector))
				.inSmartMode(project)
				.expireWith(project)
				.coalesceBy(project, P3SettingsAutoDetectionActivity.class)
				.finishOnUiThread(ModalityState.defaultModalityState(), facts ->
						applyStartupFacts(project, facts))
				.submit(AppExecutorUtil.getAppExecutorService());
	}

	private @NotNull StartupFacts collectStartupFacts(
			@NotNull Project project,
			boolean detectionRequired,
			@Nullable P3ProjectSettingsDetector detector
	) {
		Consumer<Boolean> observer = indexProbeThreadObserver;
		if (observer != null) {
			observer.accept(ApplicationManager.getApplication().isDispatchThread());
		}
		boolean hasParser3Files = FileTypeIndex.containsFileOfType(
				Parser3FileType.INSTANCE,
				GlobalSearchScope.projectScope(project));
		if (!detectionRequired || detector == null) {
			return new StartupFacts(hasParser3Files, null, false, false);
		}
		if (!detector.hasAutoPFiles()) {
			return new StartupFacts(hasParser3Files, null, true, false);
		}
		return new StartupFacts(hasParser3Files, detector.detectSettings(), true, true);
	}

	private void applyStartupFacts(
			@NotNull Project project,
			@NotNull StartupFacts facts
	) {
		if (project.isDisposed()) return;
		if (facts.hasParser3Files) {
			P3CompletionSymbolCache.getInstance(project).requestFullRefresh();
		}
		if (!facts.completeDetection || wasDetectionPerformed(project)) return;
		P3ProjectSettingsDetector.DetectionResult result = facts.detectionResult;
		if (facts.showNotification && result != null) {
			if (result.documentRoot != null || result.mainAutoP != null) {
				saveDetectedSettings(project, result);
			}
			showDetectionNotification(project, result);
		}
		markDetectionPerformed(project);
	}

	private record StartupFacts(
			boolean hasParser3Files,
			@Nullable P3ProjectSettingsDetector.DetectionResult detectionResult,
			boolean completeDetection,
			boolean showNotification
	) {
	}

	/**
	 * Проверяет был ли уже выполнен автопоиск настроек.
	 */
	private boolean wasDetectionPerformed(@NotNull Project project) {
		return Parser3ProjectSettings.getInstance(project).isSettingsAutoDetected();
	}

	/**
	 * Отмечает что детекция была выполнена
	 */
	private void markDetectionPerformed(@NotNull Project project) {
		Parser3ProjectSettings.getInstance(project).setSettingsAutoDetected(true);
	}

	/**
	 * Сохраняет найденные настройки в Parser3ProjectSettings
	 */
	private void saveDetectedSettings(@NotNull Project project, @NotNull P3ProjectSettingsDetector.DetectionResult result) {
		Parser3ProjectSettings settings = Parser3ProjectSettings.getInstance(project);

		if (result.documentRoot != null) {
			settings.setDocumentRootPath(result.documentRoot);
		}

		if (result.mainAutoP != null) {
			settings.setMainAutoPath(result.mainAutoP);
		}
	}

	private void showDetectionNotification(@NotNull Project project, @NotNull P3ProjectSettingsDetector.DetectionResult result) {
		StringBuilder message = new StringBuilder();

		if (result.documentRoot != null) {
			message.append("Document root: ").append(result.documentRoot);
		} else {
			message.append("Document root: не найден");
		}

		message.append("<br>");

		if (result.mainAutoP != null) {
			message.append("Основной auto.p: ").append(result.mainAutoP);
		} else {
			message.append("Основной auto.p: не найден");
		}

		NotificationType type = (result.documentRoot != null || result.mainAutoP != null)
				? NotificationType.INFORMATION
				: NotificationType.WARNING;

		Notification notification = NotificationGroupManager.getInstance()
				.getNotificationGroup("Parser3.Settings")
				.createNotification(
						"Настройки Parser3",
						message.toString(),
						type
				);

		// Добавляем действие "Настройки"
		notification.addAction(NotificationAction.createSimple("Настройки", () -> {
			ShowSettingsUtil.getInstance().showSettingsDialog(
					project,
					Parser3SettingsConfigurable.class
			);
		}));

		notification.notify(project);
	}
}
