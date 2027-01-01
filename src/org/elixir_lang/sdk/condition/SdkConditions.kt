package org.elixir_lang.sdk.condition

import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Facet
import org.elixir_lang.isElixirModule
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.choice.Pairing
import org.elixir_lang.sdk.choice.PairingRefusal
import org.elixir_lang.sdk.choice.pairing
import org.elixir_lang.sdk.choice.pairingRefusal
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ElixirSdkResolution
import org.elixir_lang.sdk.elixir.ElixirSdkValidation

/**
 * The one place that decides whether a module, a file or an Elixir SDK has a working SDK. Which SDK a module reads is
 * [ElixirSdkLookup.resolve]'s, and whether an Elixir SDK works is the chooser's [pairing].
 */
object SdkConditions {
    /** Whether a condition of [module] is told without being asked: an Elixir module, or one with the Elixir facet. */
    @RequiresReadLock
    fun covers(module: Module): Boolean = module.isElixirModule()

    /**
     * Each umbrella app among [project]'s modules that [covers] holds for, to its root ([ElixirSdkAssignment.appRoots]).
     */
    @RequiresReadLock
    fun umbrellaRoots(project: Project): Map<Module, Module> =
        ElixirSdkAssignment.appRoots(ModuleManager.getInstance(project).modules.filter(::covers))

    /** The [UmbrellaSplit] of each app in [roots], an answer of [umbrellaRoots], whose entry isn't its root's. */
    @RequiresReadLock
    fun splits(roots: Map<Module, Module>): List<UmbrellaSplit> =
        ElixirSdkAssignment.splitsIn(roots).map { (app, entry) ->
            val root = roots.getValue(app)
            UmbrellaSplit(app.name, entry.said, root.name, ElixirSdkAssignment.entry(root).said)
        }

    /** [module]'s condition, naming its umbrella in its place unless it is split from it: see [subject]. */
    @RequiresReadLock
    fun of(module: Module): SdkCondition =
        of(ElixirSdkLookup.resolve(module)) { subject(module, umbrellaRoots(module.project)) }

    /** On IntelliJ IDEA, the condition of [rootModel]'s module over [dialogSdks], as [ElixirSdkLookup.resolve] reads them, named itself. */
    @RequiresReadLock
    fun of(rootModel: ModuleRootModel, dialogSdks: ProjectSdksModel?): SdkCondition =
        of(ElixirSdkLookup.resolve(rootModel, dialogSdks), dialogSdks) { rootModel.module.name }

    /** As [of], with [roots], an answer of [umbrellaRoots], read once for several modules. */
    @RequiresReadLock
    fun of(module: Module, roots: Map<Module, Module>): SdkCondition =
        of(ElixirSdkLookup.resolve(module)) { subject(module, roots) }

    /**
     * Whom a condition of [module] names: its root in [roots], where the SDK they share is picked, while [module] isn't
     * split from it; else [module].
     */
    private fun subject(module: Module, roots: Map<Module, Module>): String =
        (roots[module]?.takeIf { ElixirSdkAssignment.splitFrom(module, it) == null } ?: module).name

    /**
     * The root in [roots] whose SDK a link acting on the modules [linked] gives [app], split from it or not; null where
     * it gives [app] its own.
     */
    fun <M> rootGiven(app: M, roots: Map<M, M>, linked: Collection<M>): M? = roots[app]?.takeIf { it in linked }

    /** The [subject] in [roots] of each of [project]'s modules that [covers] holds for, by its name. */
    @RequiresReadLock
    fun subjects(project: Project, roots: Map<Module, Module>): Map<String, String> =
        ModuleManager.getInstance(project).modules.filter(::covers).associate { it.name to subject(it, roots) }

    /**
     * [elixirSdk]'s condition, its Erlang SDK looked up in [sdkModel] first when there is one: a settings dialog's,
     * where an SDK added is not in the SDK table until applied.
     */
    @RequiresReadLock
    fun of(elixirSdk: Sdk, sdkModel: SdkModel? = null): SdkCondition = ofSdk(elixirSdk, null, sdkModel)

    /** [elixirSdk]'s condition, its home's refusal naming [holder], the module or project that reads it, if any. */
    private fun ofSdk(elixirSdk: Sdk, holder: (() -> String)?, sdkModel: SdkModel?): SdkCondition =
        when (val pairing = pairing(elixirSdk, sdkModel)) {
            is Pairing.Works -> Runs(elixirSdk, pairing.erlang, listOfNotNull(otpMismatch(elixirSdk, pairing.erlang)))
            PairingRefusal.ErlangUnpaired -> Refused(NoErlangSdk(elixirSdk.name, NoErlangSdk.Reason.Unpaired))
            is PairingRefusal.ErlangNotFound ->
                Refused(NoErlangSdk(elixirSdk.name, NoErlangSdk.Reason.NotFound(pairing.erlang)))
            is PairingRefusal.ErlangHomeGone ->
                Refused(
                    NoErlangSdk(
                        elixirSdk.name,
                        NoErlangSdk.Reason.FilesGone(pairing.erlang, pairing.home, pairing.distribution),
                    ),
                )
            is PairingRefusal.ElixirHomeGone ->
                Refused(ElixirSdkHomeGone(holder?.invoke(), elixirSdk.name, pairing.home, pairing.distribution))
        }

    /**
     * The name of the one Elixir SDK on [project]'s machine that works, an OTP mismatch included, as the chooser's
     * [pairingRefusal] takes it; null with none or several.
     */
    @Suppress("UnstableApiUsage") // `Project.getEelDescriptor` is `@Experimental`
    @RequiresReadLock
    fun onlyWorkingElixirSdk(project: Project): String? {
        val visible = SdkEnvironment.visibleFor(project.getEelDescriptor())
        return Facet.sdks().singleOrNull { visible(it) && pairingRefusal(it) == null }?.name
    }

    /** As [of] for the module [psiElement] is in, else for its project. */
    @RequiresReadLock
    fun of(psiElement: PsiElement): SdkCondition {
        val (module, resolution) = ElixirSdkLookup.resolveWithModule(psiElement)
        return of(resolution) { module?.let { subject(it, umbrellaRoots(it.project)) } ?: psiElement.project.name }
    }

    private fun otpMismatch(elixirSdk: Sdk, erlang: Sdk): OtpMismatch? =
        ElixirSdkValidation.otpMismatchOf(elixirSdk, erlang)?.let { mismatch ->
            OtpMismatch(elixirSdk.name, mismatch.elixirVersion, mismatch.elixirOtpMajor, mismatch.otpVersion)
        }

    /**
     * [resolution]'s condition, with [sdkModel] as [of] an SDK reads it; [holder], whom a refusal names, may read each
     * `mix.exs`, so only a refusal asks it.
     */
    private fun of(resolution: ElixirSdkResolution, sdkModel: SdkModel? = null, holder: () -> String): SdkCondition =
        when (resolution) {
            is ElixirSdkResolution.Ready -> ofSdk(resolution.sdk, holder, sdkModel)
            is ElixirSdkResolution.MissingElixirSdk ->
                Refused(if (resolution.name.isEmpty()) NoElixirSdk(holder()) else ElixirSdkNotFound(holder(), resolution.name))
        }
}
