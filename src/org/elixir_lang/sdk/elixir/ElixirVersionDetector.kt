package org.elixir_lang.sdk.elixir

import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import java.io.File
import org.elixir_lang.sdk.wsl.wslCompat

object ElixirVersionDetector {
    private val LOG = Logger.getInstance(ElixirVersionDetector::class.java)

    /**
     * Reads the Elixir version from `<canonicalHome>`'s [ElixirApp].
     *
     * Must NOT be called on the EDT - file I/O on WSL UNC paths (`\\wsl.localhost\...`)
     * goes through the Plan 9 filesystem redirector and can block for 50–200 ms. Only
     * [org.elixir_lang.sdk.SdkVersionsFiller] calls this; everything else reads what it found from
     * [org.elixir_lang.sdk.SdkVersionsStore].
     */
    @RequiresBackgroundThread
    internal fun readElixirAppVersion(canonicalHome: String): String? {
        ThreadingAssertions.assertBackgroundThread()
        val appFile = File(canonicalHome, ElixirApp.RELATIVE_PATH)
        if (!wslCompat.exists(appFile)) {
            LOG.debug("elixir.app not found at ${appFile.path}")
            return null
        }
        return try {
            ElixirApp.vsn(appFile.readText(Charsets.UTF_8)).also { if (it == null) LOG.debug("No vsn in ${appFile.path}") }
        } catch (e: Exception) {
            LOG.debug("Failed to read ${appFile.path}", e)
            null
        }
    }
}
