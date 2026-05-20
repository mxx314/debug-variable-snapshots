package dev.codex.debugsnapshot.capture;

import dev.codex.debugsnapshot.model.DebugVariable;

import java.util.List;

public record VariableCollectionResult(List<DebugVariable> variables, List<String> warnings) {
}
