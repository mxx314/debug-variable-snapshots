package dev.codex.debugsnapshot.ui;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public final class DebugSnapshotNotifier {
    private static final String GROUP_ID = "Debug Variable Snapshot";

    private DebugSnapshotNotifier() {
    }

    public static void info(@NotNull Project project, @NotNull String message) {
        notify(project, message, NotificationType.INFORMATION);
    }

    public static void warn(@NotNull Project project, @NotNull String message) {
        notify(project, message, NotificationType.WARNING);
    }

    public static void error(@NotNull Project project, @NotNull String message) {
        notify(project, message, NotificationType.ERROR);
    }

    private static void notify(@NotNull Project project, @NotNull String message, @NotNull NotificationType type) {
        NotificationGroupManager.getInstance()
                .getNotificationGroup(GROUP_ID)
                .createNotification(message, type)
                .notify(project);
    }
}
