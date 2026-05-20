package dev.codex.debugsnapshot.settings;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import dev.codex.debugsnapshot.io.DebugSnapshotWriter;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.util.Objects;

public final class DebugSnapshotConfigurable implements Configurable {
    private final Project project;
    private JCheckBox autoCaptureCheckbox;
    private JComboBox<AutoCaptureModeItem> autoCaptureModeCombo;
    private JTextField outputPathField;
    private JSpinner maxVariablesSpinner;
    private JSpinner maxValueLengthSpinner;
    private JSpinner maxDepthSpinner;
    private JCheckBox blacklistEnabledCheckbox;
    private JTextArea excludedVariablesArea;
    private JCheckBox whitelistEnabledCheckbox;
    private JTextArea includedVariablesArea;
    private JCheckBox notificationsCheckbox;
    private JPanel panel;

    public DebugSnapshotConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @Nls(capitalization = Nls.Capitalization.Title) String getDisplayName() {
        return "Debug Variable Snapshot";
    }

    @Override
    public @Nullable JComponent createComponent() {
        autoCaptureCheckbox = new JCheckBox("Automatically save variables when debugger pauses");
        autoCaptureModeCombo = new JComboBox<>(new AutoCaptureModeItem[]{
                new AutoCaptureModeItem(DebugSnapshotSettings.AUTO_CAPTURE_BREAKPOINTS, "Breakpoint pauses only"),
                new AutoCaptureModeItem(DebugSnapshotSettings.AUTO_CAPTURE_ALL_PAUSES, "All pauses")
        });
        outputPathField = new JTextField();
        maxVariablesSpinner = new JSpinner(new SpinnerNumberModel(200, 1, 10000, 10));
        maxValueLengthSpinner = new JSpinner(new SpinnerNumberModel(2000, 1, 200000, 100));
        maxDepthSpinner = new JSpinner(new SpinnerNumberModel(3, 0, 20, 1));
        blacklistEnabledCheckbox = new JCheckBox("Enable blacklist");
        excludedVariablesArea = new JTextArea(6, 36);
        excludedVariablesArea.setLineWrap(false);
        excludedVariablesArea.setToolTipText("One wildcard pattern per line, comma, or semicolon. Matches variable names and paths.");
        whitelistEnabledCheckbox = new JCheckBox("Enable whitelist");
        includedVariablesArea = new JTextArea(5, 36);
        includedVariablesArea.setLineWrap(false);
        includedVariablesArea.setToolTipText("When enabled, only matching variable names or paths are captured.");
        notificationsCheckbox = new JCheckBox("Show notification after saving");

        panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(4, 0, 4, 8);
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.weightx = 0;
        constraints.gridx = 0;
        constraints.gridy = 0;
        panel.add(autoCaptureCheckbox, constraints);

        constraints.gridy++;
        panel.add(new JLabel("Automatic capture:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        panel.add(autoCaptureModeCombo, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        panel.add(new JLabel("Output directory:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        panel.add(outputPathField, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        panel.add(new JLabel("Max variables per snapshot:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        panel.add(maxVariablesSpinner, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        panel.add(new JLabel("Max value length:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        panel.add(maxValueLengthSpinner, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        panel.add(new JLabel("Max recursive depth:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        panel.add(maxDepthSpinner, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        constraints.gridwidth = 2;
        panel.add(blacklistEnabledCheckbox, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.gridwidth = 1;
        constraints.weightx = 0;
        constraints.anchor = GridBagConstraints.NORTHWEST;
        panel.add(new JLabel("Blacklist patterns:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.BOTH;
        panel.add(new JScrollPane(excludedVariablesArea), constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.weightx = 0;
        constraints.gridwidth = 2;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        panel.add(whitelistEnabledCheckbox, constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.gridwidth = 1;
        constraints.weightx = 0;
        constraints.anchor = GridBagConstraints.NORTHWEST;
        panel.add(new JLabel("Whitelist patterns:"), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.BOTH;
        panel.add(new JScrollPane(includedVariablesArea), constraints);

        constraints.gridx = 0;
        constraints.gridy++;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.gridwidth = 2;
        panel.add(notificationsCheckbox, constraints);

        constraints.gridy++;
        constraints.weighty = 1;
        constraints.fill = GridBagConstraints.BOTH;
        panel.add(new JPanel(), constraints);

        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        DebugSnapshotSettings.State state = DebugSnapshotSettings.getInstance(project).getState();
        return autoCaptureCheckbox.isSelected() != state.autoCaptureEnabled
                || !Objects.equals(selectedAutoCaptureMode(), normalizedAutoCaptureMode(state))
                || !Objects.equals(outputPathField.getText().trim(), state.outputPath)
                || ((Number) maxVariablesSpinner.getValue()).intValue() != state.maxVariables
                || ((Number) maxValueLengthSpinner.getValue()).intValue() != state.maxValueLength
                || ((Number) maxDepthSpinner.getValue()).intValue() != state.maxDepth
                || blacklistEnabledCheckbox.isSelected() != state.blacklistEnabled
                || !Objects.equals(excludedVariablesArea.getText().trim(), normalizedExcludedVariables(state))
                || whitelistEnabledCheckbox.isSelected() != state.whitelistEnabled
                || !Objects.equals(includedVariablesArea.getText().trim(), normalizedIncludedVariables(state))
                || notificationsCheckbox.isSelected() != state.showNotifications;
    }

    @Override
    public void apply() {
        DebugSnapshotSettings.State state = DebugSnapshotSettings.getInstance(project).getState();
        state.autoCaptureEnabled = autoCaptureCheckbox.isSelected();
        state.autoCaptureMode = selectedAutoCaptureMode();
        state.outputPath = outputPathField.getText().trim();
        state.maxVariables = ((Number) maxVariablesSpinner.getValue()).intValue();
        state.maxValueLength = ((Number) maxValueLengthSpinner.getValue()).intValue();
        state.maxDepth = ((Number) maxDepthSpinner.getValue()).intValue();
        state.blacklistEnabled = blacklistEnabledCheckbox.isSelected();
        state.excludedVariables = excludedVariablesArea.getText().trim();
        state.whitelistEnabled = whitelistEnabledCheckbox.isSelected();
        state.includedVariables = includedVariablesArea.getText().trim();
        state.showNotifications = notificationsCheckbox.isSelected();
    }

    @Override
    public void reset() {
        DebugSnapshotSettings.State state = DebugSnapshotSettings.getInstance(project).getState();
        autoCaptureCheckbox.setSelected(state.autoCaptureEnabled);
        selectAutoCaptureMode(normalizedAutoCaptureMode(state));
        outputPathField.setText(state.outputPath);
        maxVariablesSpinner.setValue(state.maxVariables);
        maxValueLengthSpinner.setValue(state.maxValueLength);
        maxDepthSpinner.setValue(state.maxDepth);
        blacklistEnabledCheckbox.setSelected(state.blacklistEnabled);
        excludedVariablesArea.setText(normalizedExcludedVariables(state));
        whitelistEnabledCheckbox.setSelected(state.whitelistEnabled);
        includedVariablesArea.setText(normalizedIncludedVariables(state));
        notificationsCheckbox.setSelected(state.showNotifications);
        outputPathField.setToolTipText(defaultPathText(state));
    }

    @Override
    public void disposeUIResources() {
        panel = null;
        autoCaptureCheckbox = null;
        autoCaptureModeCombo = null;
        outputPathField = null;
        maxVariablesSpinner = null;
        maxValueLengthSpinner = null;
        maxDepthSpinner = null;
        blacklistEnabledCheckbox = null;
        excludedVariablesArea = null;
        whitelistEnabledCheckbox = null;
        includedVariablesArea = null;
        notificationsCheckbox = null;
    }

    private static @NotNull String normalizedExcludedVariables(@NotNull DebugSnapshotSettings.State state) {
        return state.excludedVariables != null
                ? state.excludedVariables.trim()
                : DebugSnapshotSettings.DEFAULT_EXCLUDED_VARIABLES;
    }

    private static @NotNull String normalizedIncludedVariables(@NotNull DebugSnapshotSettings.State state) {
        return state.includedVariables != null
                ? state.includedVariables.trim()
                : DebugSnapshotSettings.DEFAULT_INCLUDED_VARIABLES;
    }

    private static @NotNull String normalizedAutoCaptureMode(@NotNull DebugSnapshotSettings.State state) {
        return DebugSnapshotSettings.AUTO_CAPTURE_ALL_PAUSES.equals(state.autoCaptureMode)
                ? DebugSnapshotSettings.AUTO_CAPTURE_ALL_PAUSES
                : DebugSnapshotSettings.AUTO_CAPTURE_BREAKPOINTS;
    }

    private @NotNull String selectedAutoCaptureMode() {
        Object selected = autoCaptureModeCombo.getSelectedItem();
        return selected instanceof AutoCaptureModeItem item
                ? item.id
                : DebugSnapshotSettings.AUTO_CAPTURE_BREAKPOINTS;
    }

    private void selectAutoCaptureMode(@NotNull String mode) {
        for (int i = 0; i < autoCaptureModeCombo.getItemCount(); i++) {
            AutoCaptureModeItem item = autoCaptureModeCombo.getItemAt(i);
            if (item.id.equals(mode)) {
                autoCaptureModeCombo.setSelectedIndex(i);
                return;
            }
        }
    }

    private String defaultPathText(@NotNull DebugSnapshotSettings.State state) {
        Path outputDirectory = DebugSnapshotWriter.resolveOutputDirectory(project, state);
        return "Blank uses " + outputDirectory;
    }

    private record AutoCaptureModeItem(@NotNull String id, @NotNull String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}
