package org.elixir_lang.notification.setup_sdk

import com.intellij.execution.ExecutionException
import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.annotations.TestOnly
import java.util.Collections
import java.util.WeakHashMap

object Notifier {
    private data class ActiveMixDeps(val rootUrl: String, val notification: Notification)

    const val MIX_DEPS_OUTDATED_TITLE: String = "Mix deps outdated"
    private const val MIX_DEPS_GROUP_ID: String = "Elixir Mix Deps"
    private val mixDepsNotifications: MutableMap<Project, ActiveMixDeps> =
        Collections.synchronizedMap(WeakHashMap())

    fun mixSettings(module: Module, executionException: ExecutionException) {
        val message = executionException.message
        val isEmpty = "Executable is not specified" == message
        val notCorrect = message?.startsWith("Cannot run program") ?: false

        if (isEmpty || notCorrect) {
            mixSettings(module, isEmpty)
        }
    }

    private fun mixSettings(module: Module, isEmpty: Boolean) {
        error(
            module,
            "Mix settings",
            "Mix executable path, elixir executable path, or erl executable path is " +
                    (if (isEmpty) "empty" else "not specified correctly")
        )
    }

    private fun error(module: Module, title: String, content: String) {
        val project = module.project

        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                title,
                "$content<br><a href='configure'>Configure</a></br>",
                NotificationType.ERROR
            )
            .addAction(Action(project, module))
            .notify(project)
    }


    // SDK Refresh notification methods
    fun sdkRefreshSuccess(
        project: Project,
        refreshedElixirCount: Int,
        totalElixirCount: Int,
        refreshedErlangCount: Int,
        totalErlangCount: Int
    ) {
        val parts = mutableListOf<String>()

        if (totalElixirCount > 0) {
            if (refreshedElixirCount == totalElixirCount) {
                parts.add("$refreshedElixirCount Elixir SDK${if (refreshedElixirCount != 1) "s" else ""}")
            } else {
                parts.add("$refreshedElixirCount of $totalElixirCount Elixir SDK${if (totalElixirCount != 1) "s" else ""}")
            }
        }

        if (totalErlangCount > 0) {
            if (refreshedErlangCount == totalErlangCount) {
                parts.add("$refreshedErlangCount Erlang SDK${if (refreshedErlangCount != 1) "s" else ""}")
            } else {
                parts.add("$refreshedErlangCount of $totalErlangCount Erlang SDK${if (totalErlangCount != 1) "s" else ""}")
            }
        }

        val message = "Successfully refreshed " + when (parts.size) {
            1 -> parts[0]
            2 -> "${parts[0]} and ${parts[1]}"
            else -> "SDKs"
        } + "."

        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Elixir SDK paths refreshed",
                message,
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    fun sdkRefreshWarning(project: Project, message: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Elixir SDK Refresh",
                message,
                NotificationType.WARNING
            )
            .notify(project)
    }

    fun sdkRefreshError(project: Project, errorMessage: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Elixir SDK refresh failed",
                "Failed to refresh SDK paths: $errorMessage",
                NotificationType.ERROR
            )
            .notify(project)
    }

    // Mix Dependencies notification methods
    fun mixDepsOutdated(project: Project, root: VirtualFile) {
        val oldNotification = synchronized(mixDepsNotifications) {
            val existing = mixDepsNotifications[project] ?: return@synchronized null

            if (existing.rootUrl == root.url) {
                return
            }

            mixDepsNotifications.remove(project)
            existing.notification
        }
        oldNotification?.expire()

        lateinit var notification: Notification
        notification = NotificationGroupManager
            .getInstance()
            .getNotificationGroup(MIX_DEPS_GROUP_ID)
            .createNotification(
                "$MIX_DEPS_OUTDATED_TITLE (${root.name})",
                "Mix deps reported missing, outdated, or uncompiled deps",
                NotificationType.WARNING
            )
            .addAction(org.elixir_lang.notification.mix_deps.InstallAction(root))
            .addAction(org.elixir_lang.notification.mix_deps.ShowStatusAction(root))
            .whenExpired {
                synchronized(mixDepsNotifications) {
                    if (mixDepsNotifications[project]?.notification === notification) {
                        mixDepsNotifications.remove(project)
                    }
                }
            }
        synchronized(mixDepsNotifications) {
            mixDepsNotifications[project] = ActiveMixDeps(root.url, notification)
        }
        notification.notify(project)
    }

    fun mixDepsCheckFailed(project: Project, moduleName: String, message: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Mix deps check failed ($moduleName)",
                message,
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    fun clearMixDepsOutdated(project: Project) {
        val notification = synchronized(mixDepsNotifications) {
            mixDepsNotifications.remove(project)?.notification
        }
        notification?.expire()
    }

    /**
     * Returns `true` when a "Mix deps outdated" notification is currently active (shown and not
     * yet expired) for [project].
     *
     * Exposes the private [mixDepsNotifications] map as a read-only boolean so tests can assert
     * notification state without reflection.
     */
    @TestOnly
    fun hasActiveMixDepsOutdatedNotification(project: Project): Boolean =
        mixDepsNotifications.containsKey(project)

    /** Test seam: root URL currently bound to the active "Mix deps outdated" notification. */
    @TestOnly
    fun activeMixDepsOutdatedRootUrl(project: Project): String? =
        mixDepsNotifications[project]?.rootUrl

    fun mixDepsInstallSuccess(project: Project, moduleName: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Mix deps installed ($moduleName)",
                "Successfully installed hex, rebar, fetched deps, and compiled",
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    fun dependencyLibrarySyncScheduled(project: Project) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Syncing Elixir dependency libraries",
                "Rescanning every content root's deps and _build",
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    fun mixDepsInstallError(project: Project, moduleName: String, errorMessage: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Mix deps installation failed ($moduleName)",
                "Failed during local.hex, local.rebar, deps.get, or compilation. See Run Window for details: $errorMessage",
                NotificationType.ERROR
            )
            .notify(project)
    }

    fun mixDepsError(project: Project, moduleName: String, errorMessage: String) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup("Elixir")
            .createNotification(
                "Mix deps error ($moduleName)",
                errorMessage,
                NotificationType.ERROR
            )
            .notify(project)
    }
}

