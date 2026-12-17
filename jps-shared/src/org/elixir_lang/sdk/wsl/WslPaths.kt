package org.elixir_lang.sdk.wsl

import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.system.OS

const val MODERN_WSL_PREFIX = "\\\\wsl.localhost\\"
const val LEGACY_WSL_PREFIX = "\\\\wsl$\\"

/** The lexical home comparison the IDE and the build share, so both pair an Elixir SDK with the same Erlang SDK. */
object WslPaths {
    /**
     * How a WSL UNC prefix is normalized on [os], as the `(fromPrefix, toPrefix)` pair to apply, or `null` when no
     * conversion applies (not on Windows).
     *
     * - Windows 11+ normalizes the legacy `\\wsl$\` prefix to the modern `\\wsl.localhost\`.
     * - Older Windows normalizes the modern prefix to the legacy one.
     */
    @JvmStatic
    fun prefixConversion(os: OS): Pair<String, String>? = when {
        os != OS.Windows -> null
        os.isAtLeast(11, 0) -> LEGACY_WSL_PREFIX to MODERN_WSL_PREFIX
        else -> MODERN_WSL_PREFIX to LEGACY_WSL_PREFIX
    }

    /**
     * [path] with [conversion] applied, unchanged when it is `null`. The SDK table stores homes with forward slashes, so
     * the prefix is matched in either spelling and rewritten in the path's own.
     */
    @JvmStatic
    fun canonicalizePrefix(path: String, conversion: Pair<String, String>?): String =
        conversion?.let { (from, to) ->
            path.replacePrefix(from, to)
                .replacePrefix(FileUtil.toSystemIndependentName(from), FileUtil.toSystemIndependentName(to))
        } ?: path

    /** [canonicalizePrefix] plus system-independent separators. Performs NO filesystem access. */
    @JvmStatic
    fun normalizeForComparison(path: String, conversion: Pair<String, String>?): String =
        FileUtil.toSystemIndependentName(canonicalizePrefix(path, conversion))

    /**
     * Compares two SDK home paths lexically after WSL-prefix and separator normalization. Performs NO filesystem access,
     * so it is safe inside read and write actions and in `ProjectJdkTable` scan predicates.
     *
     * Symlinks are NOT resolved here. Persisted SDK home paths are canonicalized once at registration; a caller comparing
     * an external (user-supplied) path against persisted paths must canonicalize it once, off-lock, before comparing.
     */
    @JvmStatic
    fun pathsEqual(first: String?, second: String?, conversion: Pair<String, String>?): Boolean =
        if (first.isNullOrBlank() || second.isNullOrBlank()) {
            false
        } else {
            FileUtil.pathsEqual(normalizeForComparison(first, conversion), normalizeForComparison(second, conversion))
        }

    /** The one of [candidates] at [home] that bears [name], else the first at [home]: the pick among SDKs sharing a home. */
    @JvmStatic
    fun <T> atHome(
        candidates: Iterable<T>,
        home: String,
        name: String?,
        homeOf: (T) -> String?,
        nameOf: (T) -> String,
        conversion: Pair<String, String>?,
    ): T? =
        candidates.filter { pathsEqual(homeOf(it), home, conversion) }
            .let { found -> found.find { nameOf(it) == name } ?: found.firstOrNull() }

    private fun String.replacePrefix(prefix: String, replacement: String) =
        if (startsWith(prefix, true)) replacement + substring(prefix.length) else this
}
