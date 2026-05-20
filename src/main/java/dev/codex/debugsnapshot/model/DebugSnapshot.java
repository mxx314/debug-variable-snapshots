package dev.codex.debugsnapshot.model;

import java.util.List;

public final class DebugSnapshot {
    public String schemaVersion;
    public String capturedAt;
    public String captureMode;
    public String projectName;
    public String sessionName;
    public String runProfileName;
    public String threadName;
    public DebugLocation location;
    public List<DebugVariable> variables;
    public List<String> warnings;
}
