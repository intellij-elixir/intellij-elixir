package org.elixir_lang.credo;

import com.intellij.execution.configuration.EnvironmentVariablesComponent;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.Project;
import org.elixir_lang.help.HelpTopic;
import org.elixir_lang.settings.SettingsPageId;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;

public class Configurable implements SearchableConfigurable {
    private static final String ID = SettingsPageId.CREDO.getId();
    private static final String DISPLAY_NAME = "Credo";
    private JPanel panel;
    private JTextField elixirArguments;
    private JTextField erlArguments;
    private EnvironmentVariablesComponent environmentVariablesComponent;
    private final Service service;

    public Configurable(@NotNull Project project) {
        service = Service.getInstance(project);
    }

    @NotNull
    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @NotNull
    @Override
    public String getHelpTopic() {
        return HelpTopic.CREDO.getId();
    }

    @Nullable
    @Override
    public JComponent createComponent() {
        return panel;
    }

    @Override
    public boolean isModified() {
        return !service.getElixirArguments().equals(elixirArguments.getText()) ||
                !service.getErlArguments().equals(erlArguments.getText()) ||
                !service.getEnvironmentVariableData().equals(environmentVariablesComponent.getEnvData());
    }

    @Override
    public void apply() {
        service.setElixirArguments(elixirArguments.getText());
        service.setErlArguments(erlArguments.getText());
        service.setEnvironmentVariableData(environmentVariablesComponent.getEnvData());
    }

    @Override
    public void reset() {
        elixirArguments.setText(service.getElixirArguments());
        erlArguments.setText(service.getErlArguments());
        environmentVariablesComponent.setEnvData(service.getEnvironmentVariableData());
    }

    @NotNull
    @Override
    public String getId() {
        return ID;
    }
}
