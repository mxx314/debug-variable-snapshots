package dev.codex.debugsnapshot.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;

@State(
        name = "DebugVariableSnapshotSettings",
        storages = @Storage(StoragePathMacros.WORKSPACE_FILE)
)
public final class DebugSnapshotSettings implements PersistentStateComponent<DebugSnapshotSettings.State> {
    public static final String DEFAULT_EXCLUDED_VARIABLES = String.join("\n",
            "__*",
            "$*",
            "this$*",
            "val$*",
            "_",
            ".autotmp_*",
            ".dict*",
            "~r*",
            "runtime.*",
            "go.itab.*"
    );
    public static final String DEFAULT_INCLUDED_VARIABLES = "";
    public static final String AUTO_CAPTURE_BREAKPOINTS = "breakpoints";
    public static final String AUTO_CAPTURE_ALL_PAUSES = "all_pauses";

    private final State state = new State();

    public static DebugSnapshotSettings getInstance(@NotNull Project project) {
        return project.getService(DebugSnapshotSettings.class);
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        XmlSerializerUtil.copyBean(state, this.state);
    }

    public static final class State {
        public boolean autoCaptureEnabled = true;
        public String autoCaptureMode = AUTO_CAPTURE_BREAKPOINTS;
        public String outputPath = "";
        public int maxVariables = 200;
        public int maxValueLength = 2000;
        public int maxDepth = 3;
        public boolean blacklistEnabled = true;
        public String excludedVariables = DEFAULT_EXCLUDED_VARIABLES;
        public boolean whitelistEnabled = false;
        public String includedVariables = DEFAULT_INCLUDED_VARIABLES;
        public boolean showNotifications = true;
    }
}
