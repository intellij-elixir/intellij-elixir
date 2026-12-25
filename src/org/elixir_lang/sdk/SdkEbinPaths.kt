package org.elixir_lang.sdk

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.Logger
import java.io.IOException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.checkNoReadLock

object SdkEbinPaths {
    private val LOGGER = Logger.getInstance(SdkEbinPaths::class.java)

    @JvmStatic
    fun eachEbinPath(homePath: String, ebinPathConsumer: (Path) -> Unit) {
        checkNoReadLock("Reading an SDK's ebin folders")
        if (!wslCompat.isReachable(homePath)) {
            LOGGER.info("$homePath is in a WSL distribution that is not installed, so its ebin paths are not enumerated")
            return
        }
        val lib = Paths.get(homePath, "lib")

        try {
            anyEbinPath(lib) { ebinPathConsumer(it); false }
        } catch (noSuchFileException: NoSuchFileException) {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("Elixir")
                .createNotification(
                    "${noSuchFileException.file} does not exist, so its ebin paths cannot be enumerated.",
                    NotificationType.ERROR,
                )
                // TODO: does this need project?
                .notify(null)
        } catch (ioException: IOException) {
            LOGGER.error("IOException opening DirectoryStream for lib", ioException)
        }
    }

    @JvmStatic
    fun hasEbinPath(homePath: String): Boolean {
        checkNoReadLock("Reading an SDK's ebin folders")
        if (!wslCompat.isReachable(homePath)) return false
        val lib = Paths.get(homePath, "lib")

        return try {
            anyEbinPath(lib) { true }
        } catch (_: NoSuchFileException) {
            // A home with no lib folder, or one deleted since it was read, has no ebin.
            false
        } catch (ioException: IOException) {
            LOGGER.error(ioException)
            false
        }
    }

    /** Whether [found] answers `true` for an `ebin` folder of an application under [lib], which ends the walk. */
    private inline fun anyEbinPath(lib: Path, found: (Path) -> Boolean): Boolean {
        // For WSL paths, newDirectoryStream translates them to Linux paths, and there's no way to stop it. It's also the
        // most performant way of dealing with files so we prefer to keep it and then fix it with `resolve` to get back to the UNC path.
        val filter = DirectoryStream.Filter<Path> { path -> Files.isDirectory(maybeTranslateToUnc(lib, path)) }

        Files.newDirectoryStream(lib, filter).use { libDirectoryStream ->
            for (app in libDirectoryStream) {
                val uncApp = maybeTranslateToUnc(lib, app)
                try {
                    Files.newDirectoryStream(uncApp, "ebin").use { ebinDirectoryStream ->
                        for (ebinPath in ebinDirectoryStream) {
                            if (found(maybeTranslateToUnc(uncApp, ebinPath))) return true
                        }
                    }
                } catch (ioException: IOException) {
                    LOGGER.error("IOException processing app $uncApp", ioException)
                }
            }
        }
        return false
    }

    private fun maybeTranslateToUnc(basePath: Path, path: Path): Path {
        return basePath.resolve(path.fileName.toString())
    }
}
