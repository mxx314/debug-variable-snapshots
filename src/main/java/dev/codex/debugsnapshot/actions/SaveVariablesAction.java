package dev.codex.debugsnapshot.actions;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManager;
import dev.codex.debugsnapshot.DebugSnapshotService;
import org.jetbrains.annotations.NotNull;

public final class SaveVariablesAction extends AnAction {
    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        if (project != null) {
            DebugSnapshotService.getInstance(project).saveCurrentSnapshot(DebugSnapshotService.CaptureMode.MANUAL);
        }
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        XDebugSession session = project != null ? XDebuggerManager.getInstance(project).getCurrentSession() : null;
        event.getPresentation().setEnabled(project != null && session != null && session.isSuspended());
    }
}
