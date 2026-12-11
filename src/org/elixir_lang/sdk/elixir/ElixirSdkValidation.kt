package org.elixir_lang.sdk.elixir

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.sdk.wsl.wslCompat

/** An Elixir build against an Erlang install's OTP release: [Unknown] when either side's major isn't known. */
sealed interface OtpMatch {
    data object Match : OtpMatch

    /** The OTP major the build was compiled for, and the Erlang's; [elixirVersion] and [otpVersion] were read with them. */
    data class Mismatch(
        val elixirOtpMajor: String,
        val erlangOtpMajor: String,
        val elixirVersion: String,
        val otpVersion: String,
    ) : OtpMatch {
        /** The warning the SDK page and the Erlang step show. */
        val sentence: String
            get() = otpMismatchSentence(elixirVersion, elixirOtpMajor, otpVersion)
    }

    data object Unknown : OtpMatch
}

/** How every place that warns of an OTP mismatch words it. */
internal fun otpMismatchSentence(elixirVersion: String, elixirOtpMajor: String, erlangVersion: String): String =
    "Elixir $elixirVersion was built for Erlang/OTP $elixirOtpMajor, but its Erlang SDK is Erlang/OTP $erlangVersion."

/**
 * Validation and health-check queries for Elixir SDK pairings.
 *
 * Houses logic that answers "is this SDK pairing healthy?" - distinct from path population
 * ([ElixirSdkPathConfigurator], [ElixirErlangClasspath]) and version detection
 * ([ElixirVersionDetector], [ElixirBuildInfo]).
 */
object ElixirSdkValidation {

    // -------------------------------------------------------------------------
    // OTP mismatch detection
    // -------------------------------------------------------------------------

    /**
     * Whether the OTP major [sdk] was compiled against differs from that of [erlangSdk], the Erlang SDK it is paired with.
     *
     * `null` when they match, when either side is not known (e.g. an Elixir built before the beam carried a major, a home
     * not read yet), or when the user has suppressed this warning for the SDK.
     */
    @RequiresReadLock
    internal fun otpMismatchOf(sdk: Sdk, erlangSdk: Sdk): OtpMatch.Mismatch? {
        ThreadingAssertions.assertReadAccess()
        val additionalData = sdk.elixirAdditionalData ?: return null
        if (additionalData.isSuppressOtpMismatchWarning()) return null

        return otpMatch(sdk.homePath ?: return null, erlangSdk.homePath ?: return null) as? OtpMatch.Mismatch
    }

    /**
     * Whether the OTP major the Elixir at [elixirHome] was compiled against matches that of the Erlang at [erlangHome],
     * or [OtpMatch.Unknown] when either side is not known. Reads only [SdkVersionsStore], so it serves a settings dialog's
     * editable copies on the EDT.
     */
    fun otpMatch(elixirHome: String, erlangHome: String): OtpMatch {
        val store = SdkVersionsStore.getInstance()
        val elixirVersions = store.elixirVersions(elixirHome) ?: return OtpMatch.Unknown
        val elixirOtpMajor = elixirVersions.elixirOtpMajor.knownOrNull ?: return OtpMatch.Unknown
        val otpRelease = store.otpRelease(erlangHome) ?: return OtpMatch.Unknown

        return if (elixirOtpMajor == otpRelease.otpMajor) {
            OtpMatch.Match
        } else {
            OtpMatch.Mismatch(elixirOtpMajor, otpRelease.otpMajor, elixirVersions.elixirVersion, otpRelease.otpVersion)
        }
    }

    // -------------------------------------------------------------------------
    // Classpath presence checks
    // -------------------------------------------------------------------------

    /**
     * Returns `true` when [classRoots] contains at least one file rooted under the Erlang
     * SDK's home directory.
     */
    fun hasErlangClasspathInRoots(classRoots: Array<VirtualFile>, erlangSdk: Sdk): Boolean =
        hasRootUnderHome(classRoots, erlangSdk)

    /** Returns `true` when [classRoots] contains at least one file rooted under the Elixir SDK's home directory. */
    fun hasElixirClasspathInRoots(classRoots: Array<VirtualFile>, elixirSdk: Sdk): Boolean =
        hasRootUnderHome(classRoots, elixirSdk)

    private fun hasRootUnderHome(classRoots: Array<VirtualFile>, sdk: Sdk): Boolean {
        val homePath = sdk.homePath ?: return false
        // No refresh: a root under the home puts the home in the VFS already, and a refresh fires its events in a write
        // action, which throws inside the read action the settings page resets in.
        val home = wslCompat.findFileByPath(FileUtil.toSystemIndependentName(homePath)) ?: return false
        return classRoots.any { root -> VfsUtilCore.isAncestor(home, root, true) }
    }
}
