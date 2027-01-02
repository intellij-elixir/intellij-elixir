package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.util.projectWizard.AbstractNewProjectStep
import com.intellij.ide.util.projectWizard.ProjectSettingsStepBase
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.util.io.OSAgnosticPathUtil.expandUserHome
import com.intellij.openapi.util.io.toNioPathOrNull
import com.intellij.platform.DirectoryProjectGenerator
import com.intellij.platform.ProjectGeneratorPeer
import org.elixir_lang.sdk.choice.SdkRows
import java.nio.file.Path

/** The page: the platform's Location field over [Peer]'s Elixir SDK row and `mix new` options. */
internal class NewProjectStep(generator: DirectoryProjectGenerator<NewProjectAnswer>) :
    ProjectSettingsStepBase<NewProjectAnswer>(generator, Create()) {
    private val peer = Peer(this)

    /** The SDK rows, while the page shows. */
    val sdkRows: SdkRows? get() = peer.rows

    /** Whether what Create started hasn't ended. */
    var creating = false
        private set

    /** The folder the Location names, or null while it names none. */
    val folder: Path?
        get() = expandUserHome(projectLocation.trim()).takeUnless(String::isEmpty)?.toNioPathOrNull()?.toAbsolutePath()?.normalize()

    override fun createLazyPeer(): NotNullLazyValue<ProjectGeneratorPeer<NewProjectAnswer>> = NotNullLazyValue.createConstantValue(peer)

    override fun checkValid(): Boolean {
        val valid = super.checkValid()
        // The platform's check clears what the page said.
        if (valid) peer.warning?.let(::setWarningText)
        return valid
    }

    private fun create(answer: NewProjectAnswer) {
        creating = true
        Creation(checkNotNull(folder), answer).start {
            creating = false
            peer.creationEnded()
        }
        // The welcome window keeps the page on screen.
        peer.check()
    }

    private class Create : AbstractNewProjectStep.AbstractCallback<NewProjectAnswer>() {
        override fun consume(settings: ProjectSettingsStepBase<NewProjectAnswer>?, peer: ProjectGeneratorPeer<NewProjectAnswer>) =
            (settings as NewProjectStep).create(peer.settings)
    }
}
