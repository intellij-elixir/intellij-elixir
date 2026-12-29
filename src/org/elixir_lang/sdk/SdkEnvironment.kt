package org.elixir_lang.sdk

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.NlsContexts
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.registry.Registry
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.provider.LocalEelMachine
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.eel.provider.getResolvedEelMachine
import org.elixir_lang.sdk.wsl.wslCompat
import java.nio.file.FileSystemNotFoundException
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Execution-environment identity for SDK homes and wizard target directories, for the chooser
 * ([org.elixir_lang.sdk.choice.SdkChoiceState]).
 *
 * ProjectSdksModel.reset() filters SDKs to the project's environment, but during import and New
 * Project the wizard supplies the default project, which always resolves to the local
 * environment, so WSL/remote SDKs are filtered out. The APIs that would let us pass the real
 * target environment (syncSdks(EelMachine), sdkMatchesEel()) are @ApiStatus.Internal, and
 * implementing Project to fake the path violates @NonExtendable on Project -- see
 * https://youtrack.jetbrains.com/issue/IJPL-243914. Instead, the target environment is resolved
 * from the wizard's directory with the public (experimental) Path.getEelDescriptor(), and
 * matching SDKs are re-added via the public ProjectSdksModel.addSdk().
 *
 * Environments are compared by EelMachine, resolved from the descriptor with
 * getResolvedEelMachine(), because that is what the internal syncSdks(EelMachine) keys on.
 * Descriptor equality is finer: it includes the UNC root, so `\\wsl$\<distro>` and
 * `\\wsl.localhost\<distro>` are different descriptors but one machine. The path is still
 * normalized with WslCompatService.canonicalizeWslPrefix first, because Path.of needs it to parse
 * the UNC form at all. Comparison is permissive when either machine cannot be resolved, so SDK
 * validation stays the deciding factor.
 */
@Suppress("UnstableApiUsage")
object SdkEnvironment {
    /**
     * The [EelDescriptor] of the environment [path] belongs to (e.g. a WSL distro for a
     * `\\wsl$\...` path), or null when the path cannot be parsed.
     *
     * Only the prefix is normalized (not canonicalizePath): symlinks are irrelevant to
     * environment identity, and resolving them would hit the (possibly stopped) WSL filesystem
     * from the EDT. SdkModificator stores home paths system-independently
     * (`//wsl$/<distro>/...`), so the path is converted to system-dependent form first or the
     * prefix rewrite would never match SDK homes. FileSystemNotFoundException covers SDKs whose
     * WSL distribution no longer exists.
     */
    fun eelDescriptor(path: String): EelDescriptor? =
        try {
            val systemDependentPath = FileUtil.toSystemDependentName(path)
            Path.of(with(wslCompat) { systemDependentPath.canonicalizeWslPrefix() }).getEelDescriptor()
        } catch (_: InvalidPathException) {
            null
        } catch (_: FileSystemNotFoundException) {
            null
        }

    /**
     * The [EelDescriptor] of the environment owning the SDK's home path, or null when the home
     * path is blank (a never-configured ProjectJdkImpl reports "" rather than null) or invalid.
     */
    fun sdkDescriptor(sdk: Sdk): EelDescriptor? =
        sdk.homePath?.takeUnless(String::isBlank)?.let { eelDescriptor(it) }

    /** The machine [descriptor] is on, or null when there is none or it can't be resolved. */
    fun machineOf(descriptor: EelDescriptor?): EelMachine? = descriptor?.getResolvedEelMachine()

    /** The machine [sdk]'s home is on, when that resolves. */
    fun machineOf(sdk: Sdk): EelMachine? = machineOf(sdkDescriptor(sdk))

    /**
     * Whether the SDK should be visible for [targetDescriptor]: hides SDKs from other
     * environments (e.g. local SDKs when the wizard targets WSL), mirroring the environment
     * filtering that ProjectSdksModel.reset() applies for opened projects. Permissive when
     * either environment cannot be determined, so SDK validation stays the deciding factor. A predicate so
     * [targetDescriptor]'s Eel machine is resolved once per scan, not once per SDK.
     */
    fun visibleFor(targetDescriptor: EelDescriptor?): (Sdk) -> Boolean {
        val inEnvironment = homesInEnvironmentOf(targetDescriptor)
        return { sdk -> sdk.homePath?.takeUnless(String::isBlank)?.let(inEnvironment) ?: true }
    }

    /**
     * Whether a candidate home runs in the same environment as [home]; true when either cannot be determined. A
     * predicate so [home]'s Eel machine is resolved once per scan, not once per candidate.
     */
    fun sameEnvironmentAs(home: String): (candidateHome: String) -> Boolean = homesInEnvironmentOf(eelDescriptor(home))

    /**
     * Whether moving an SDK registered at [keyHome] to [appliedHome] makes the platform look it up in another workspace
     * model than the one holding it: the IDE keeps a model per machine, and the homes are filed under two. The platform's
     * `updateSdk` then throws, so such a move is refused. A home whose machine can't be resolved is filed under the local
     * machine, as the platform does, so it isn't taken for every machine as [sameEnvironmentAs] does.
     */
    fun moveCrossesModels(keyHome: String, appliedHome: String): Boolean =
        Registry.`is`(MODEL_PER_MACHINE_KEY, false) && modelMachine(keyHome) != modelMachine(appliedHome)

    /** What a message calls the machine [home] is on: the machine's name, or [home] itself where the machine is unknown. */
    fun machineName(home: String): String = eelDescriptor(home)?.name ?: home

    /**
     * Why the Elixir SDK [sdk] isn't taken for a project on [target], another machine than its home's, which
     * [machineName] names.
     */
    fun otherMachineReason(
        sdk: Sdk,
        target: EelDescriptor,
        machineName: (home: String) -> String = ::machineName,
    ): @NlsContexts.Label String =
        "Elixir SDK '${sdk.name}' is on ${machineName(sdk.homePath.orEmpty())}, not ${target.name}, where this project is. " +
            "An Elixir SDK on ${target.name} must be chosen."

    private fun modelMachine(home: String): EelMachine = machineOf(eelDescriptor(home)) ?: LocalEelMachine

    private fun homesInEnvironmentOf(targetDescriptor: EelDescriptor?): (String) -> Boolean {
        val targetMachine = machineOf(targetDescriptor) ?: return { true }

        return { candidateHome -> machineOf(eelDescriptor(candidateHome))?.equals(targetMachine) ?: true }
    }
}

internal const val MODEL_PER_MACHINE_KEY = "ide.workspace.model.per.environment.model.separation"
