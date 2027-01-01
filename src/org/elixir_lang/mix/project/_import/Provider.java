package org.elixir_lang.mix.project._import;

import com.intellij.ide.util.projectWizard.ModuleWizardStep;
import com.intellij.ide.util.projectWizard.WizardContext;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.projectImport.ProjectImportBuilder;
import com.intellij.projectImport.ProjectImportProvider;
import org.elixir_lang.mix.Project;
import org.elixir_lang.mix.project._import.step.Root;
import org.elixir_lang.mix.project._import.step.SelectOtpApps;
import org.elixir_lang.sdk.choice.SdkRowsStep;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class Provider extends ProjectImportProvider {
    @Override
    public ModuleWizardStep[] createSteps(@NotNull WizardContext context) {
        Builder builder = doGetBuilder();
        builder.startOver(context.getProject());
        return new ModuleWizardStep[]{
                new Root(context),
                new SelectOtpApps(context),
                SdkRowsStep.forMixImport(context, builder::setPlannedSdks, builder::getImportedFolder, builder::getSelectedByFolder)
        };
    }

    @Override
    protected @NotNull Builder doGetBuilder() {
        return ProjectImportBuilder.EXTENSIONS_POINT_NAME.findExtensionOrFail(Builder.class);
    }

    @Override
    protected boolean canImportFromFile(VirtualFile file) {
        return Project.MIX_EXS.equals(file.getName());
    }

    @Nullable
    @Override
    public String getFileSample() {
        return "<b>Mix</b> ex-script file (mix.exs)";
    }
}
