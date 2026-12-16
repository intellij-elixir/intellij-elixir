package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.wsl.WslPaths
import org.elixir_lang.sdk.wsl.wslCompat
import java.util.concurrent.ConcurrentHashMap


/**
 * Interface allows mocking in tests
 */
interface ErlangSdkResolver {
    fun resolveErlangSdkResult(elixirSdk: Sdk, sdkModel: SdkModel? = null): ErlangSdkResult

    /**
     * Lightweight resolver that returns only the SDK or null, discarding failure details.
     * Use [resolveErlangSdkResult] when you need the reason for a missing dependency.
     */
    fun resolveErlangSdk(elixirSdk: Sdk, sdkModel: SdkModel? = null): Sdk? =
        when (val result = resolveErlangSdkResult(elixirSdk, sdkModel)) {
            is ErlangSdkResult.Success -> result.sdk
            is ErlangSdkResult.Missing -> null
        }

    companion object {
        fun getInstance(): ErlangSdkResolver =
            ApplicationManager.getApplication().getService(ErlangSdkResolver::class.java)
    }
}

/** The Erlang SDK a stored pairing's name names, in [sdkModel] first, then in the table. */
@RequiresReadLock
internal fun erlangSdkNamed(name: String, sdkModel: SdkModel?): Sdk? =
    sdkModel?.sdks?.find { it.name == name && Type.staticIsValidDependency(it) }
        ?: ProjectJdkTable.getInstance().findJdk(name)?.takeIf { Type.staticIsValidDependency(it) }

/**
 * Default implementation.
 *
 * Resolution:
 * 1. A stored `erlangSdkHomePath` finds the Erlang SDK at that home only; with none there it is NOT_FOUND.
 * 2. A legacy pairing, stored before the home was, finds it by `erlangSdkName`; [ErlangPairingHeal] then stores the
 *    found SDK's home.
 * 3. Neither stored -> NOT_CONFIGURED
 */
internal class DefaultErlangSdkResolver : ErlangSdkResolver {
    @RequiresReadLock
    override fun resolveErlangSdkResult(elixirSdk: Sdk, sdkModel: SdkModel?): ErlangSdkResult {
        val elixirName = elixirSdk.name
        val additionalData = elixirSdk.elixirAdditionalData
            ?: return ErlangSdkResult.Missing(MissingErlangSdkReason.NOT_CONFIGURED)

        val configuredHomePath = ErlangPairing.storedHome(additionalData.getErlangSdkHomePath())

        // Check cache first. One at the stored home that the stored name doesn't name is looked up again: the named one
        // may have been added or renamed there since.
        additionalData.getCachedErlangSdk()?.let { cached ->
            val outranked = configuredHomePath != null && !additionalData.names(cached)
            if (!outranked && isValidAndExists(cached, sdkModel)) {
                if (cached.homePath.isNullOrBlank()) {
                    return ErlangSdkResult.Missing(
                        MissingErlangSdkReason.MISSING_HOME_PATH,
                        cached.name,
                    )
                }
                return ErlangSdkResult.Success(cached)
            }
            logger.debug { "[$elixirName] Cached Erlang SDK '${cached.name}' no longer valid" }
            additionalData.setCachedErlangSdk(null)
        }

        // 1. Path-first lookup (stable; survives renames)
        if (configuredHomePath != null) {
            logger.debug { "[$elixirName] Looking up Erlang SDK by home path: $configuredHomePath" }
            val found = findErlangSdkByHomePath(configuredHomePath, additionalData, sdkModel)
            if (found != null) {
                logger.debug { "[$elixirName] Found Erlang SDK by home path: ${found.name}" }
                additionalData.setCachedErlangSdk(found)
                if (found.homePath.isNullOrBlank()) {
                    return ErlangSdkResult.Missing(MissingErlangSdkReason.MISSING_HOME_PATH, found.name)
                }
                return ErlangSdkResult.Success(found)
            }
            logger.debug { "[$elixirName] No Erlang SDK found at home path: $configuredHomePath" }
            return ErlangSdkResult.Missing(MissingErlangSdkReason.NOT_FOUND, additionalData.getErlangSdkName())
        }

        // 2. Name-based lookup (legacy configs without erlangSdkHomePath)
        val configuredName = ErlangPairing.storedName(additionalData.getErlangSdkName())
            ?: return ErlangSdkResult.Missing(MissingErlangSdkReason.NOT_CONFIGURED)

        logger.debug { "[$elixirName] Falling back to name lookup: $configuredName" }
        val found = erlangSdkNamed(configuredName, sdkModel)
        if (found != null) {
            logger.debug { "[$elixirName] Found Erlang SDK by name: $configuredName - scheduling a commit of its home path" }
            additionalData.setCachedErlangSdk(found)
            ErlangPairingHeal.schedule(elixirSdk, found)
            if (found.homePath.isNullOrBlank()) {
                return ErlangSdkResult.Missing(MissingErlangSdkReason.MISSING_HOME_PATH, found.name)
            }
            return ErlangSdkResult.Success(found)
        }

        logger.debug { "[$elixirName] Erlang SDK '$configuredName' not found" }
        val candidate =
            sdkModel?.sdks?.find { it.name == configuredName }
                ?: ProjectJdkTable.getInstance().findJdk(configuredName)
        val reason = when {
            candidate == null -> MissingErlangSdkReason.NOT_FOUND
            !Type.staticIsValidDependency(candidate) -> MissingErlangSdkReason.INVALID_TYPE
            else -> MissingErlangSdkReason.NOT_FOUND
        }

        return ErlangSdkResult.Missing(reason, configuredName)
    }

    /** [sdk] itself, not merely one of its name, is still in [sdkModel] or the table. */
    private fun isValidAndExists(sdk: Sdk, sdkModel: SdkModel?): Boolean =
        Type.staticIsValidDependency(sdk) &&
            (sdkModel?.sdks?.any { it === sdk } == true || ProjectJdkTable.getInstance().allJdks.any { it === sdk })

    /**
     * The Erlang SDK at [homePath], in [sdkModel] first, then in the table. Of several there, the one [data] names,
     * else the first.
     */
    @RequiresReadLock
    private fun findErlangSdkByHomePath(homePath: String, data: SdkAdditionalData, sdkModel: SdkModel?): Sdk? {
        ThreadingAssertions.assertReadAccess()
        val conversion = wslCompat.wslPrefixConversion()
        val atHome = { sdks: Array<out Sdk> ->
            val candidates = sdks.filter { Type.staticIsValidDependency(it) }
            WslPaths.atHome(candidates, homePath, data.getErlangSdkName(), { it.homePath }, { it.name }, conversion)
        }
        return sdkModel?.sdks?.let(atHome) ?: atHome(ProjectJdkTable.getInstance().allJdks)
    }

    companion object {
        private val logger = Logger.getInstance(DefaultErlangSdkResolver::class.java)
    }
}

/**
 * Commits a pairing the resolver repaired. The resolver runs under a read lock and must not write the live additional
 * data in place: only a modificator commit is saved, and the next commit replaces the live instance.
 */
internal object ErlangPairingHeal {
    private val pending: MutableSet<Sdk> = ConcurrentHashMap.newKeySet()

    fun schedule(elixirSdk: Sdk, erlangSdk: Sdk) {
        // A pairing to an Erlang SDK with no home stores the same blank home, so the next resolution would repair it
        // again, and every repair is a commit.
        if (ErlangPairing.storedHome(erlangSdk.homePath) == null) return
        if (!pending.add(elixirSdk)) return

        val application = ApplicationManager.getApplication()
        application.invokeLater(
            {
                try {
                    if (WriteAction.compute<Boolean, RuntimeException> { heal(elixirSdk, erlangSdk) }) {
                        ElixirSdkPathConfigurator.followErlangHome(listOf(elixirSdk))
                    }
                } finally {
                    pending.remove(elixirSdk)
                }
            },
            ModalityState.nonModal(),
            // An expired runnable never runs its `finally`, so the expiry condition clears the entry.
            { application.isDisposed.also { expired -> if (expired) pending.remove(elixirSdk) } },
        )
    }

    /**
     * Stores the home of a legacy pairing, one that stores only [erlangSdk]'s name. A pairing that has stored a home or
     * another name since the repair was scheduled, for example by the user's pick, is left as it is. A settings dialog's
     * editable copies are not in the table, and a commit to them would not persist. Returns whether the stored home
     * changed.
     */
    @RequiresWriteLock
    private fun heal(elixirSdk: Sdk, erlangSdk: Sdk): Boolean {
        ThreadingAssertions.assertWriteAccess()
        val sdks = ProjectJdkTable.getInstance().allJdks
        if (sdks.none { it === elixirSdk } || sdks.none { it === erlangSdk }) return false

        val data = elixirSdk.elixirAdditionalData ?: return false
        val legacy = ErlangPairing.storedHome(data.getErlangSdkHomePath()) == null && data.getErlangSdkName() == erlangSdk.name

        return legacy && ElixirSdkMutation.applyDependencySelection(elixirSdk, erlangSdk)
    }
}

enum class MissingErlangSdkReason {
    NOT_CONFIGURED,
    NOT_FOUND,
    INVALID_TYPE,
    MISSING_HOME_PATH
}

sealed class ErlangSdkResult {
    data class Success(val sdk: Sdk) : ErlangSdkResult()
    data class Missing(val reason: MissingErlangSdkReason, val erlangSdkName: String? = null) : ErlangSdkResult()
}
