package org.elixir_lang.sdk

import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.erlang.PluginsNames
import org.elixir_lang.sdk.erlang_dependent.ErlangPairing
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.sdk.erlang_dependent.erlangSdkAtHome
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

object SdkRegistrar {
    /** Registers the Erlang SDK at [homePath], reusing the one already registered there, relabelled with its version. */
    suspend fun registerOrUpdateErlangSdk(homePath: String): Sdk? {
        val canonicalHomePath = canonicalHomePath(homePath) ?: return null
        SdkVersionsFiller.fillCanonical(canonicalHomePath)
        val versionString = ErlangSdkType.versionStringForHome(canonicalHomePath) ?: return null
        readAction { findErlangSdkByHomePath(canonicalHomePath) }?.let { return relabelled(it, versionString) }
        val sdkName = ErlangSdkType.suggestSdkNameForHome(canonicalHomePath)
        val sdkType = ErlangSdkType.instance
        // Set up before it is added, so an Elixir SDK followed at `jdkAdded` gets its code paths.
        val newSdk = ProjectJdkImpl(sdkName, sdkType, canonicalHomePath, versionString)
        sdkType.setupSdkPaths(newSdk)
        return edtWriteAction {
            findErlangSdkByHomePath(canonicalHomePath) ?: addNamed(newSdk) { sdks -> SdkConfigurationUtil.createUniqueSdkName(sdkName, sdks) }
        }
    }

    /** Adds [sdk] as [named] names it. */
    @RequiresWriteLock
    private fun addNamed(sdk: Sdk, named: (List<Sdk>) -> String): Sdk {
        giveName(sdk, named)
        ProjectJdkTable.getInstance().addJdk(sdk)
        return sdk
    }

    /**
     * Gives [sdk], in no table, the name [named] gives it over the table's SDKs, which must be one none of them has: adding
     * an SDK under a taken name drops the SDK that had it.
     */
    @RequiresWriteLock
    private fun giveName(sdk: Sdk, named: (List<Sdk>) -> String) {
        val name = named(ProjectJdkTable.getInstance().allJdks.asList())
        if (name != sdk.name) sdk.sdkModificator.apply { this.name = name }.commitChanges()
    }

    @RequiresBackgroundThread
    suspend fun registerOrUpdateElixirSdk(
        homePath: String,
        erlangSdk: Sdk,
    ): Sdk? {
        val canonicalHomePath = canonicalHomePath(homePath) ?: return null
        SdkVersionsFiller.fillCanonical(canonicalHomePath)

        // A confirmed match has erlangSdkHomePath persisted and its Erlang home matches; a legacy match is present but
        // missing the persisted erlangSdkHomePath. Both allJdks access and sdkAdditionalData reads require a read lock.
        val (existing, confirmed, nameIsStale) = readAction {
            val sdk = findElixirSdkByVariant(canonicalHomePath, erlangSdk) ?: return@readAction Triple(null, false, false)
            val confirmed = ErlangPairing.storedHome(sdk.elixirAdditionalData?.getErlangSdkHomePath()) != null
            Triple(sdk, confirmed, pairedNameIsStale(sdk, erlangSdk))
        }
        val versionString = ElixirSdkType.versionStringForHome(canonicalHomePath)
        if (existing != null && confirmed) {
            // Sync a stale erlangSdkName when the Erlang SDK was renamed after pairing, and relabel, both checked again
            // under the write lock, as the pairing may have changed since the lookup.
            if (nameIsStale || relabels(existing, versionString)) {
                edtWriteAction {
                    if (sameErlangHome(existing, erlangSdk) && pairedNameIsStale(existing, erlangSdk)) {
                        ElixirSdkMutation.applyDependencySelection(existing, erlangSdk)
                    }
                    relabel(existing, versionString)
                }
            }
            return existing
        }

        versionString ?: return null
        existing?.let { return relabelled(it, versionString) }

        val erlangHome = erlangSdk.homePath
        erlangHome?.let { SdkVersionsFiller.fillIfUnread(it) }
        val newSdk = built(PluginsNames.name(canonicalHomePath, erlangHome, emptySet()), canonicalHomePath, versionString, erlangSdk)
        // Looked up again: another registration may have added the variant since.
        return edtWriteAction {
            findElixirSdkByVariant(canonicalHomePath, erlangSdk)
                ?: addNamed(newSdk) { sdks -> elixirName(canonicalHomePath, erlangHome, sdks) }
        }
    }

    /**
     * A new Elixir SDK on the install at [homePath], in no table and paired with no Erlang SDK, or null when it has no version.
     * [nameUnpaired] names it before it is added.
     */
    @RequiresBackgroundThread
    suspend fun unpairedElixirSdk(homePath: String): Sdk? {
        val canonicalHomePath = canonicalHomePath(homePath) ?: return null
        SdkVersionsFiller.fillCanonical(canonicalHomePath)
        val versionString = ElixirSdkType.versionStringForHome(canonicalHomePath) ?: return null
        return built(PluginsNames.name(canonicalHomePath, null, emptySet()), canonicalHomePath, versionString, erlangSdk = null)
    }

    /** Names [sdk], an [unpairedElixirSdk], as none of the table's SDKs is. */
    @RequiresWriteLock
    fun nameUnpaired(sdk: Sdk) = giveName(sdk) { sdks -> elixirName(sdk.homePath!!, erlangHome = null, sdks) }

    /** The plugin's name for an Elixir SDK on the install at [homePath], paired with the Erlang at [erlangHome], beside [sdks]. */
    private fun elixirName(homePath: String, erlangHome: String?, sdks: List<Sdk>): String =
        PluginsNames.name(homePath, erlangHome, sdks.mapTo(mutableSetOf()) { it.name })

    /**
     * An Elixir SDK paired with [erlangSdk], if any, and set up before anything adds it, so no one finds it without its
     * Erlang SDK or its paths, and a cancelled registration adds nothing.
     */
    private suspend fun built(name: String, canonicalHomePath: String, versionString: String, erlangSdk: Sdk?): Sdk {
        val sdkType = ElixirSdkType.instance
        val sdk = ProjectJdkImpl(name, sdkType, canonicalHomePath, versionString)
        erlangSdk?.let { edtWriteAction { ElixirSdkMutation.applyDependencySelection(elixirSdk = sdk, erlangSdk = it, namedByPlugin = true) } }
        sdkType.setupSdkPaths(sdk)
        return sdk
    }

    /**
     * [sdk], reused as it is but for its version string, written as [versionString] where they differ: an install upgraded
     * in place keeps its home, and registering it again is the choice to update its SDK.
     */
    private suspend fun relabelled(sdk: Sdk, versionString: String): Sdk {
        if (relabels(sdk, versionString)) edtWriteAction { relabel(sdk, versionString) }
        return sdk
    }

    private fun relabels(sdk: Sdk, versionString: String?): Boolean = versionString != null && sdk.versionString != versionString

    @RequiresWriteLock
    private fun relabel(sdk: Sdk, versionString: String?) {
        if (!relabels(sdk, versionString)) return
        sdk.sdkModificator.apply {
            this.versionString = versionString
            commitChanges()
        }
    }

    /**
     * [sdk]'s stored Erlang SDK name is not [erlangSdk]'s, and no Erlang SDK at the stored home bears it: a name one there
     * bears is the pick the user made among the SDKs there.
     */
    private fun pairedNameIsStale(sdk: Sdk, erlangSdk: Sdk): Boolean {
        val data = sdk.elixirAdditionalData ?: return false
        val storedHome = ErlangPairing.storedHome(data.getErlangSdkHomePath()) ?: return false
        return data.getErlangSdkName() != erlangSdk.name && !data.names(erlangSdkAtHome(storedHome, data, null))
    }

    private fun canonicalHomePath(homePath: String?): String? =
            wslCompat.canonicalizePathNullable(homePath)

    private fun findErlangSdkByHomePath(homePath: String): Sdk? {
        ThreadingAssertions.assertReadAccess()
        return ProjectJdkTable.getInstance().allJdks.firstOrNull { sdk ->
            sdk.sdkType == ErlangSdkType.instance && wslCompat.pathsEqualWslAware(sdk.homePath, homePath)
        }
    }

    /**
     * Finds an existing Elixir SDK that matches the given home path AND Erlang home path
     * (via [sameErlangHome]).
     *
     * Variant identity is `(elixirHomePath, erlangSdkHomePath)`. A given Elixir home path
     * physically determines its compiled-against OTP major (only one OTP build can exist at a
     * path), so no separate OTP-major check is required. Two projects can share the same Elixir
     * install path but be paired with different Erlang SDK patch versions (e.g. 24.1.2.3 vs
     * 24.5.6.7); [sameErlangHome] distinguishes those as separate variants.
     *
     * [sameErlangHome] treats legacy SDKs (no persisted `erlangSdkHomePath`, but a name is stored)
     * as name-consistent matches: the stored Erlang SDK name must equal the requested SDK's name.
     * The caller distinguishes confirmed vs. legacy matches by checking whether `erlangSdkHomePath`
     * is non-null on the returned SDK.
     *
     * Returns the first match in the table, or null if none exists.
     */
    private fun findElixirSdkByVariant(homePath: String, erlangSdk: Sdk): Sdk? {
        ThreadingAssertions.assertReadAccess()
        return ProjectJdkTable.getInstance().allJdks.firstOrNull { onInstall(it, homePath) && sameErlangHome(it, erlangSdk) }
    }

    /** The Elixir SDKs in the table on the install at [homePath], whichever Erlang SDK each is paired with. */
    @RequiresBackgroundThread
    suspend fun elixirSdksOnInstall(homePath: String): List<Sdk> {
        val canonicalHomePath = canonicalHomePath(homePath) ?: return emptyList()
        return readAction { ProjectJdkTable.getInstance().allJdks.filter { onInstall(it, canonicalHomePath) } }
    }

    /** [sdk] is an Elixir SDK on the install at [homePath]: the variant rule's first half. */
    internal fun onInstall(sdk: Sdk, homePath: String): Boolean =
        sdk.sdkType is ElixirSdkType && wslCompat.pathsEqualWslAware(sdk.homePath, homePath)

    internal fun sameErlangHome(sdk: Sdk, erlangSdk: Sdk): Boolean = sameErlangHome(sdk, erlangSdk.homePath, erlangSdk.name)

    internal fun sameErlangHome(sdk: Sdk, requestedHome: String?, requestedName: String): Boolean {
        val additionalData = sdk.elixirAdditionalData
        val persistedHome = ErlangPairing.storedHome(additionalData?.getErlangSdkHomePath())
        val storedName = ErlangPairing.storedName(additionalData?.getErlangSdkName())
        return when {
            persistedHome == null && requestedHome == null -> true
            // Legacy SDK: home path not yet persisted but a name is stored. Require the stored
            // name to match the requested SDK's name - this prevents an Elixir SDK already paired
            // with Erlang 24 from absorbing a registration request for Erlang 25, which would
            // recreate the variant-collapse bug Problem 5 fixed for modern (home-path-persisted)
            // SDKs.
            persistedHome == null && storedName != null -> storedName == requestedName

            persistedHome == null || requestedHome == null -> false
            else -> wslCompat.pathsEqualWslAware(persistedHome, requestedHome)
        }
    }
}
