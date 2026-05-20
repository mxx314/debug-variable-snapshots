package dev.codex.debugsnapshot.model;

import java.util.ArrayList;
import java.util.List;

public final class DebugSessionCapture {
    public String schemaVersion;
    public String sessionStartedAt;
    public String sessionStoppedAt;
    public String projectName;
    public String sessionName;
    public String runProfileName;
    public List<DebugSnapshot> snapshots = new ArrayList<>();
}
