package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.util.projectWizard.AbstractNewProjectStep
import com.intellij.ide.util.projectWizard.ProjectSettingsStepBase
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.platform.DirectoryProjectGenerator
import com.intellij.platform.ProjectGeneratorPeer
import org.elixir_lang.sdk.choice.SdkRows

/** The page: the platform's Location field over [Peer]'s Elixir SDK row and `mix new` options. */
internal class NewProjectStep(generator: DirectoryProjectGenerator<NewProjectAnswer>) :
    ProjectSettingsStepBase<NewProjectAnswer>(generator, Create()) {
    /** The SDK rows, while the page shows. */
    val sdkRows: SdkRows? get() = null

    /** Whether what Create started hasn't ended. */
    val creating: Boolean get() = false

    override fun createLazyPeer(): NotNullLazyValue<ProjectGeneratorPeer<NewProjectAnswer>> = NotNullLazyValue.lazy { Peer() }

    private class Create : AbstractNewProjectStep.AbstractCallback<NewProjectAnswer>() {
        override fun consume(settings: ProjectSettingsStepBase<NewProjectAnswer>?, peer: ProjectGeneratorPeer<NewProjectAnswer>) = Unit
    }
}
