package org.elixir_lang.sdk

import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.elixir.SdkRenamesRepair
import org.elixir_lang.sdk.erlang.PairingRepairs
import org.elixir_lang.sdk.erlang_dependent.ErlangDeletionAsk
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResolver
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.staticIsValidDependency
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/**
 * The plugin's SDK table listener, registered in `plugin.xml` so it hears an addition, a removal or a rename with no
 * project open, as from IntelliJ IDEA's welcome screen.
 */
internal class SdkTableListener : ProjectJdkTable.Listener {
    override fun jdkAdded(jdk: Sdk) {
        if (staticIsValidDependency(jdk)) {
            // Before the SDK is renamed or moved: `PairingRepairs` needs its name and home from before.
            PairingRepairs.getInstance().ensureStarted()
            // An Elixir SDK set up while no Erlang SDK was at its stored home has none of the code paths it now resolves to.
            // One still resolving to another SDK there keeps its roots, the user's included.
            val resolvingToIt = ProjectJdkTable.getInstance().getSdksOfType(ElixirSdkType.instance).filter {
                SdkRegistrar.sameErlangHome(it, jdk) && ErlangSdkResolver.getInstance().resolveErlangSdk(it) === jdk
            }
            ElixirSdkPathConfigurator.followErlangHome(resolvingToIt)
        }
    }

    override fun jdkNameChanged(jdk: Sdk, previousName: String) {
        if (jdk.sdkType is ElixirSdkType && jdk.name != previousName) {
            SdkRenames.getInstance().record(previousName, jdk.name)
            for (project in ProjectManager.getInstance().openProjects) {
                SdkRenamesRepair.followRename(project, previousName, jdk)
                // The platform leaves a module's own SDK on the old name when it is also the project SDK (IJPL-263294).
                SdkRenamesRepair.repairLater(project)
            }
        }
    }

    override fun jdkRemoved(jdk: Sdk) {
        if (jdk.sdkType is ElixirSdkType) SdkRenames.getInstance().forget(jdk.name)
        if (staticIsValidDependency(jdk)) {
            ErlangDeletionAsk.getInstance().erlangRemoved(jdk)
        }
    }
}
