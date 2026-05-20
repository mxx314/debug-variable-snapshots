package dev.codex.debugsnapshot.model;

import java.util.List;

public final class DebugVariable {
    public String name;
    public String type;
    public String value;
    public boolean hasChildren;
    public boolean childrenTruncated;
    public boolean truncated;
    public List<DebugVariable> children;
}
