package dev.codex.debugsnapshot;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.XDebuggerManagerListener;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.breakpoints.XBreakpoint;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import com.intellij.xdebugger.frame.XExecutionStack;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XSuspendContext;
import dev.codex.debugsnapshot.capture.FrameVariableCollector;
import dev.codex.debugsnapshot.capture.VariableCollectionResult;
import dev.codex.debugsnapshot.io.DebugSnapshotWriter;
import dev.codex.debugsnapshot.model.DebugLocation;
import dev.codex.debugsnapshot.model.DebugSessionCapture;
import dev.codex.debugsnapshot.model.DebugSnapshot;
import dev.codex.debugsnapshot.settings.DebugSnapshotSettings;
import dev.codex.debugsnapshot.ui.DebugSnapshotNotifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class DebugSnapshotService implements Disposable {
    private static final Logger LOG = Logger.getInstance(DebugSnapshotService.class);

    private final Project project;
    private final FrameVariableCollector collector = new FrameVariableCollector();
    private final Map<XDebugSession, SessionFileState> sessionFiles = new IdentityHashMap<>();

    public DebugSnapshotService(@NotNull Project project) {
        this.project = project;
        project.getMessageBus()
                .connect(this)
                .subscribe(XDebuggerManager.TOPIC, new XDebuggerManagerListener() {
                    @Override
                    public void processStarted(@NotNull XDebugProcess debugProcess) {
                        attachSessionListener(debugProcess.getSession());
                    }
                });
    }

    public static DebugSnapshotService getInstance(@NotNull Project project) {
        return project.getService(DebugSnapshotService.class);
    }

    public void saveCurrentSnapshot(@NotNull CaptureMode captureMode) {
        XDebugSession session = XDebuggerManager.getInstance(project).getCurrentSession();
        if (session == null || !session.isSuspended()) {
            if (captureMode == CaptureMode.MANUAL) {
                DebugSnapshotNotifier.warn(project, "No suspended debug session is available.");
            }
            return;
        }

        XStackFrame frame = session.getCurrentStackFrame();
        if (frame == null) {
            if (captureMode == CaptureMode.MANUAL) {
                DebugSnapshotNotifier.warn(project, "No current stack frame is available.");
            }
            return;
        }

        DebugSnapshotSettings.State settings = DebugSnapshotSettings.getInstance(project).getState();
        SnapshotContext context = SnapshotContext.from(project, session, frame, captureMode);
        collector.collect(
                        frame,
                        settings.maxVariables,
                        settings.maxValueLength,
                        settings.maxDepth,
                        settings.blacklistEnabled,
                        settings.excludedVariables != null
                                ? settings.excludedVariables
                                : DebugSnapshotSettings.DEFAULT_EXCLUDED_VARIABLES,
                        settings.whitelistEnabled,
                        settings.includedVariables != null
                                ? settings.includedVariables
                                : DebugSnapshotSettings.DEFAULT_INCLUDED_VARIABLES
                )
                .orTimeout(20, TimeUnit.SECONDS)
                .whenCompleteAsync((result, error) -> {
                    if (project.isDisposed()) {
                        return;
                    }
                    if (error != null) {
                        LOG.warn("Failed to collect debug variables", error);
                        if (captureMode == CaptureMode.MANUAL) {
                            DebugSnapshotNotifier.error(project, "Failed to collect debug variables: " + error.getMessage());
                        }
                        return;
                    }
                    appendSnapshot(context, result, settings);
                }, AppExecutorUtil.getAppExecutorService());
    }

    private void attachSessionListener(@NotNull XDebugSession session) {
        try {
            ensureSessionFile(session, DebugSnapshotSettings.getInstance(project).getState());
        } catch (Exception e) {
            LOG.warn("Failed to initialize debug snapshot file", e);
            DebugSnapshotNotifier.error(project, "Failed to initialize debug snapshot file: " + e.getMessage());
        }
        session.addSessionListener(new XDebugSessionListener() {
            @Override
            public void sessionPaused() {
                DebugSnapshotSettings.State settings = DebugSnapshotSettings.getInstance(project).getState();
                if (settings.autoCaptureEnabled && shouldAutoCapture(session, settings)) {
                    saveCurrentSnapshot(CaptureMode.AUTO);
                }
            }

            @Override
            public void sessionStopped() {
                finishSessionFile(session);
            }
        }, this);
    }

    private void appendSnapshot(@NotNull SnapshotContext context,
                                @NotNull VariableCollectionResult result,
                                @NotNull DebugSnapshotSettings.State settings) {
        DebugSnapshot snapshot = new DebugSnapshot();
        snapshot.schemaVersion = "1";
        snapshot.capturedAt = context.capturedAt();
        snapshot.captureMode = context.captureMode().id();
        snapshot.projectName = context.projectName();
        snapshot.sessionName = context.sessionName();
        snapshot.runProfileName = context.runProfileName();
        snapshot.threadName = context.threadName();
        snapshot.location = context.location();
        snapshot.variables = result.variables();
        snapshot.warnings = result.warnings();

        try {
            SessionFileState sessionFile = ensureSessionFile(context.session(), settings);
            Path outputFile = sessionFile.append(snapshot);
            if (settings.showNotifications) {
                DebugSnapshotNotifier.info(
                        project,
                        "Saved " + countVariables(snapshot) + " variable nodes to " + outputFile
                );
            }
        } catch (Exception e) {
            LOG.warn("Failed to write debug snapshot", e);
            DebugSnapshotNotifier.error(project, "Failed to write debug snapshot: " + e.getMessage());
        }
    }

    private boolean shouldAutoCapture(@NotNull XDebugSession session, @NotNull DebugSnapshotSettings.State settings) {
        if (DebugSnapshotSettings.AUTO_CAPTURE_ALL_PAUSES.equals(settings.autoCaptureMode)) {
            return true;
        }

        XStackFrame frame = session.getCurrentStackFrame();
        XSourcePosition position = frame != null ? frame.getSourcePosition() : session.getCurrentPosition();
        return position != null && isAtEnabledLineBreakpoint(position);
    }

    private boolean isAtEnabledLineBreakpoint(@NotNull XSourcePosition position) {
        String fileUrl = position.getFile().getUrl();
        int line = position.getLine();
        for (XBreakpoint<?> breakpoint : XDebuggerManager.getInstance(project).getBreakpointManager().getAllBreakpoints()) {
            if (!(breakpoint instanceof XLineBreakpoint<?> lineBreakpoint) || !lineBreakpoint.isEnabled()) {
                continue;
            }
            XSourcePosition breakpointPosition = lineBreakpoint.getSourcePosition();
            if (breakpointPosition != null
                    && breakpointPosition.getLine() == line
                    && breakpointPosition.getFile().getUrl().equals(fileUrl)) {
                return true;
            }
        }
        return false;
    }

    private @NotNull SessionFileState ensureSessionFile(@NotNull XDebugSession session,
                                                        @NotNull DebugSnapshotSettings.State settings) {
        synchronized (sessionFiles) {
            SessionFileState existing = sessionFiles.get(session);
            if (existing != null) {
                return existing;
            }

            SessionFileState created = SessionFileState.create(project, session, settings);
            sessionFiles.put(session, created);
            return created;
        }
    }

    private void finishSessionFile(@NotNull XDebugSession session) {
        SessionFileState sessionFile;
        synchronized (sessionFiles) {
            sessionFile = sessionFiles.remove(session);
        }
        if (sessionFile != null) {
            sessionFile.finish();
        }
    }

    private static @Nullable String currentThreadName(@NotNull XDebugSession session) {
        XSuspendContext suspendContext = session.getSuspendContext();
        XExecutionStack stack = suspendContext != null ? suspendContext.getActiveExecutionStack() : null;
        return stack != null ? stack.getDisplayName() : null;
    }

    private static @Nullable DebugLocation currentLocation(@NotNull XDebugSession session, @NotNull XStackFrame frame) {
        XSourcePosition position = frame.getSourcePosition();
        if (position == null) {
            position = session.getCurrentPosition();
        }
        if (position == null) {
            return null;
        }

        DebugLocation location = new DebugLocation();
        location.filePath = position.getFile().getPath();
        location.line = position.getLine() + 1;
        location.offset = position.getOffset();
        return location;
    }

    private static int countVariables(@NotNull DebugSnapshot snapshot) {
        return snapshot.variables != null ? snapshot.variables.stream().mapToInt(DebugSnapshotService::countVariable).sum() : 0;
    }

    private static int countVariable(@NotNull dev.codex.debugsnapshot.model.DebugVariable variable) {
        int childCount = variable.children != null
                ? variable.children.stream().mapToInt(DebugSnapshotService::countVariable).sum()
                : 0;
        return 1 + childCount;
    }

    private record SnapshotContext(@NotNull XDebugSession session,
                                   String capturedAt,
                                   CaptureMode captureMode,
                                   String projectName,
                                   String sessionName,
                                   @Nullable String runProfileName,
                                   @Nullable String threadName,
                                   @Nullable DebugLocation location) {
        private static @NotNull SnapshotContext from(@NotNull Project project,
                                                     @NotNull XDebugSession session,
                                                     @NotNull XStackFrame frame,
                                                     @NotNull CaptureMode captureMode) {
            return new SnapshotContext(
                    session,
                    OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    captureMode,
                    project.getName(),
                    session.getSessionName(),
                    session.getRunProfile() != null ? session.getRunProfile().getName() : null,
                    currentThreadName(session),
                    currentLocation(session, frame)
            );
        }
    }

    @Override
    public void dispose() {
    }

    public enum CaptureMode {
        MANUAL("manual"),
        AUTO("auto");

        private final String id;

        CaptureMode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    private static final class SessionFileState {
        private final Path outputFile;
        private final DebugSessionCapture sessionCapture;

        private SessionFileState(@NotNull Path outputFile, @NotNull DebugSessionCapture sessionCapture) {
            this.outputFile = outputFile;
            this.sessionCapture = sessionCapture;
        }

        private static @NotNull SessionFileState create(@NotNull Project project,
                                                        @NotNull XDebugSession session,
                                                        @NotNull DebugSnapshotSettings.State settings) {
            String startedAt = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            DebugSessionCapture sessionCapture = new DebugSessionCapture();
            sessionCapture.schemaVersion = "2";
            sessionCapture.sessionStartedAt = startedAt;
            sessionCapture.projectName = project.getName();
            sessionCapture.sessionName = session.getSessionName();
            sessionCapture.runProfileName = session.getRunProfile() != null ? session.getRunProfile().getName() : null;

            try {
                Path outputFile = DebugSnapshotWriter.createSessionFile(project, settings, startedAt);
                SessionFileState state = new SessionFileState(outputFile, sessionCapture);
                state.write();
                return state;
            } catch (IOException e) {
                throw new IllegalStateException("Failed to create debug snapshot file", e);
            }
        }

        private synchronized @NotNull Path append(@NotNull DebugSnapshot snapshot) throws IOException {
            sessionCapture.snapshots.add(snapshot);
            write();
            return outputFile;
        }

        private synchronized void finish() {
            sessionCapture.sessionStoppedAt = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            try {
                write();
            } catch (IOException e) {
                LOG.warn("Failed to finalize debug snapshot file", e);
            }
        }

        private void write() throws IOException {
            DebugSnapshotWriter.writeSession(outputFile, sessionCapture);
        }
    }
}
