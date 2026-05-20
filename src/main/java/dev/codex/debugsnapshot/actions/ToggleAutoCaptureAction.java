package dev.codex.debugsnapshot.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.project.Project;
import dev.codex.debugsnapshot.settings.DebugSnapshotSettings;
import dev.codex.debugsnapshot.ui.DebugSnapshotNotifier;
import org.jetbrains.annotations.NotNull;

public final class ToggleAutoCaptureAction extends ToggleAction {
    @Override
    public boolean isSelected(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        return project != null && DebugSnapshotSettings.getInstance(project).getState().autoCaptureEnabled;
    }

    @Override
    public void setSelected(@NotNull AnActionEvent event, boolean selected) {
        Project project = event.getProject();
        if (project == null) {
            return;
        }
        DebugSnapshotSettings.getInstance(project).getState().autoCaptureEnabled = selected;
        String state = selected ? "enabled" : "disabled";
        DebugSnapshotNotifier.info(project, "Automatic debug variable snapshots are " + state + ".");
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        super.update(event);
        event.getPresentation().setEnabled(event.getProject() != null);
    }
}
