package dev.codex.debugsnapshot.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.project.Project;
import dev.codex.debugsnapshot.model.DebugSessionCapture;
import dev.codex.debugsnapshot.settings.DebugSnapshotSettings;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class DebugSnapshotWriter {
    private static final Gson GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();
    private static final DateTimeFormatter FILE_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter FILE_TIMESTAMP_WITH_MILLIS_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    private DebugSnapshotWriter() {
    }

    public static @NotNull Path createSessionFile(@NotNull Project project,
                                                  @NotNull DebugSnapshotSettings.State settings,
                                                  @NotNull String sessionStartedAt) throws IOException {
        Path outputFile = resolveOutputDirectory(project, settings)
                .resolve("variables_" + fileTimestamp(sessionStartedAt) + ".json")
                .normalize();
        Path parent = outputFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        if (!Files.exists(outputFile)) {
            return outputFile;
        }
        return resolveOutputDirectory(project, settings)
                .resolve("variables_" + fileTimestampWithMillis(sessionStartedAt) + ".json")
                .normalize();
    }

    public static void writeSession(@NotNull Path outputFile,
                                    @NotNull DebugSessionCapture sessionCapture) throws IOException {
        Path parent = outputFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(
                outputFile,
                GSON.toJson(sessionCapture) + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING
        );
    }

    public static @NotNull Path resolveOutputDirectory(@NotNull Project project,
                                                       @NotNull DebugSnapshotSettings.State settings) {
        String configured = settings.outputPath != null ? settings.outputPath.trim() : "";
        Path path;
        if (configured.isEmpty()) {
            path = defaultOutputDirectory(project);
        } else {
            path = expandHome(configured);
            if (!path.isAbsolute()) {
                String basePath = project.getBasePath();
                if (basePath != null) {
                    path = Paths.get(basePath).resolve(path);
                }
            }
            String fileName = path.getFileName() != null ? path.getFileName().toString().toLowerCase(Locale.ROOT) : "";
            if (fileName.endsWith(".json") || fileName.endsWith(".jsonl")) {
                Path parent = path.getParent();
                if (parent != null) {
                    path = parent;
                }
            }
        }
        return path.normalize();
    }

    private static @NotNull Path defaultOutputDirectory(@NotNull Project project) {
        String basePath = project.getBasePath();
        Path base = basePath != null
                ? Paths.get(basePath)
                : Paths.get(PathManager.getSystemPath(), "debug-variable-snapshot", sanitize(project.getName()));
        return base.resolve(".debug-variable-snapshots");
    }

    private static @NotNull Path expandHome(@NotNull String rawPath) {
        if (rawPath.equals("~")) {
            return Paths.get(System.getProperty("user.home"));
        }
        if (rawPath.startsWith("~/") || rawPath.startsWith("~\\")) {
            return Paths.get(System.getProperty("user.home")).resolve(rawPath.substring(2));
        }
        return Paths.get(rawPath);
    }

    private static @NotNull String sanitize(@NotNull String name) {
        String sanitized = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
        return sanitized.isBlank() ? "project" : sanitized;
    }

    private static @NotNull String fileTimestamp(@NotNull String timestamp) {
        return parseTimestamp(timestamp).format(FILE_TIMESTAMP_FORMATTER);
    }

    private static @NotNull String fileTimestampWithMillis(@NotNull String timestamp) {
        return parseTimestamp(timestamp).format(FILE_TIMESTAMP_WITH_MILLIS_FORMATTER);
    }

    private static @NotNull OffsetDateTime parseTimestamp(@NotNull String timestamp) {
        return OffsetDateTime.parse(timestamp);
    }
}
