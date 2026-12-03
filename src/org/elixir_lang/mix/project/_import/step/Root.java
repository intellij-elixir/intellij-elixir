package org.elixir_lang.mix.project._import.step;


import com.intellij.ide.util.projectWizard.WizardContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.io.NioPathUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.projectImport.ProjectImportWizardStep;
import com.intellij.ui.DocumentAdapter;
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver;
import org.elixir_lang.mix.project._import.Builder;
import org.elixir_lang.mix.runner.ImportTasks;
import org.elixir_lang.sdk.choice.SdkChoiceStepKt;
import org.elixir_lang.tool_manager.ToolManagerProcessEnvironmentKt;
import org.elixir_lang.trust.ProcessStart;
import org.elixir_lang.trust.ProjectProcesses;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.elixir_lang.sdk.wsl.WslCompatServiceKt.getWslCompat;

/**
 * <a href="https://github.com/ignatov/intellij-erlang/blob/master/src/org/intellij/erlang/rebar/importWizard/RebarProjectRootStep.java">...</a>
 */
public class Root extends ProjectImportWizardStep {
    private JCheckBox myGetDepsCheckbox;
    private JPanel myPanel;
    private TextFieldWithBrowseButton myProjectRootComponent;

    public Root(WizardContext context) {
        super(context);

        //noinspection DialogTitleCapitalization
        myProjectRootComponent.addBrowseFolderListener(
                null,
                FileChooserDescriptorFactory.createSingleFolderDescriptor()
                        .withTitle("Select mix.exs of a mix project to import")
        );
        // With no project open, the tasks run only in a trusted folder.
        if (context.getProject() == null) {
            myProjectRootComponent.addDocumentListener(new DocumentAdapter() {
                @Override
                protected void textChanged(@NotNull DocumentEvent e) {
                    String workingDirectory = workingDirectory(myProjectRootComponent.getText());
                    myGetDepsCheckbox.setEnabled(workingDirectory != null && ProjectProcesses.mayStart(start(workingDirectory)));
                }
            });
        }
    }

    /** The folder the wizard works in, unless a root was already entered. */
    @Override
    public void updateStep() {
        if (myProjectRootComponent.getText().isEmpty()) {
            myProjectRootComponent.setText(SdkChoiceStepKt.wizardFolder(getWizardContext(), getBuilder().getFileToImport()));
        }
    }

    /**
     * The folder [text] names, as given, which its tasks run in and whose trust they read; null when no folder is
     * there. Read from disk without the VFS, so a keystroke refreshes nothing.
     */
    private static @Nullable String workingDirectory(@NotNull String text) {
        String folder = getWslCompat().canonicalizeWslPrefix(text);
        Path path = NioPathUtil.toNioPathOrNull(folder);
        if (path == null) {
            return null;
        }

        path = path.normalize();
        return path.isAbsolute() && getWslCompat().isReachable(folder) && Files.isDirectory(path)
                ? FileUtil.toSystemIndependentName(path.toString())
                : null;
    }

    /** Where tasks running in [workingDirectory] start: in the open project, or else in that folder. */
    private @NotNull ProcessStart start(@NotNull String workingDirectory) {
        return ProcessStart.of(getWizardContext().getProject(), Path.of(workingDirectory), ProcessStart.InFolder::new);
    }

    /**
     * private methods
     */

    @Override
    @NotNull
    protected Builder getBuilder() {
        return (Builder) super.getBuilder();
    }

    @Override
    public JComponent getComponent() {
        return myPanel;
    }

    @Override
    @NotNull
    public JComponent getPreferredFocusedComponent() {
        return myProjectRootComponent.getTextField();
    }

    @Override
    public void updateDataModel() {
        String projectRoot = myProjectRootComponent.getText();
        if (!projectRoot.isEmpty()) {
            suggestProjectNameAndPath(null, projectRoot);
        }
    }

    @Override
    public boolean validate() {
        String projectRootPath = myProjectRootComponent.getText();
        if (StringUtil.isEmpty(projectRootPath)) {
            return false;
        }

        VirtualFile projectRoot = LocalFileSystem.getInstance().refreshAndFindFileByPath(projectRootPath);
        if (projectRoot == null) {
            return false;
        }

        String workingDirectory = myGetDepsCheckbox.isSelected() ? workingDirectory(projectRoot.getPath()) : null;
        if (workingDirectory != null) {
            Sdk sdk = getBuilder().getElixirSdk();
            ProcessStart start = start(workingDirectory);

            if (sdk != null && ProjectProcesses.ask(start)) {
                // The project adopts the chooser's opt-ins only once the import commits.
                ToolManagerEnvironmentResolver environment = ToolManagerProcessEnvironmentKt.toolManagerEnvironment(
                        getWizardContext().getProject(),
                        getBuilder().getToolManagerOptIns()
                );

                // Errors are logged by MixTaskRunner
                ApplicationManager.getApplication().getService(ImportTasks.class)
                        .run(environment, workingDirectory, sdk, start);
            }
        }

        Builder builder = getBuilder();
        builder.setIsImportingProject(getWizardContext().isCreatingNewProject());

        builder.setProjectRoot(projectRoot);
        return true;
    }
}
