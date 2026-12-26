package org.elixir_lang.action

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.*
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.elixir_lang.isElixirMixModule
import org.elixir_lang.mixContentRoots
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.sdk.elixir.ElixirSdkLookup

private val LOG = logger<ReconfigureModuleSetupAction>()

/**
 * Applies canonical folder marks for all Elixir Mix modules in the project.
 *
 * Registered as `Elixir.ReconfigureModuleSetup` in `plugin.xml`.
 *
 * @see org.elixir_lang.mix.Project.addFolders
 * @see org.elixir_lang.mix.project.ProjectModuleSetupValidator
 */
class ReconfigureModuleSetupAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }

        val hasElixirModule = ModuleManager.getInstance(project).modules.any { it.isElixirMixModule() }
        val hasElixirSdk = ElixirSdkLookup.resolveAll(project).isNotEmpty()

        e.presentation.isEnabledAndVisible = hasElixirModule || hasElixirSdk
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return

        // Umbrella sub-apps created by `mix new` are written by an external process, so VFS can
        // hold a stale child list that omits their mix.exs - which would make the scan below skip
        // them silently. Refresh first: this is deliberately outside the write action, where a
        // synchronous refresh is not permitted.
        MixProject.refreshUmbrellaApps(project, ModuleManager.getInstance(project).modules.flatMap { it.mixContentRoots() }.map { it.root })

        var modulesReconfigured = 0
        var foldersAdded = 0

        WriteCommandAction.runWriteCommandAction(project, "Reconfigure Elixir Modules", null, {
            val contentRootUrls = ProjectRootManager.getInstance(project).contentRootUrls

            for (module in ModuleManager.getInstance(project).modules) {
                val mixRoots = module.mixContentRoots().associate { it.contentEntry.url to it.root }
                if (mixRoots.isEmpty()) continue
                val model = ModuleRootManager.getInstance(module).modifiableModel

                var added = 0

                for (contentEntry in model.contentEntries) {
                    val root = mixRoots[contentEntry.url] ?: continue
                    val actualMarks = ProjectModuleSetupValidator.actualMarks(contentEntry)
                    val folders = ProjectModuleSetupValidator.foldersToMark(project, root, contentRootUrls, actualMarks)
                    added += applyMarks(contentEntry, actualMarks, folders)
                }

                if (added > 0) {
                    foldersAdded += added
                    modulesReconfigured++
                }

                if (model.isChanged) {
                    model.commit()
                } else {
                    model.dispose()
                }
            }
        })

        showResultNotification(project, modulesReconfigured, foldersAdded)
    }

    /**
     * Applies [folders]' marks to [contentEntry] by URL, even where a folder is not yet on disk. A folder whose mark, as
     * [actualMarks] gives it, is already correct is left untouched; a source folder loses
     * any other source mark or exclusion; a missing exclusion is added. Returns the number of marks added or replaced.
     */
    private fun applyMarks(
        contentEntry: ContentEntry,
        actualMarks: ProjectModuleSetupValidator.FolderMarks,
        folders: List<ProjectModuleSetupValidator.MixFolder>,
    ): Int {
        var added = 0

        for ((url, _, folderMark) in folders) {
            if (actualMarks[url] == folderMark) continue

            when (folderMark) {
                FolderMark.SOURCES, FolderMark.TEST_SOURCES -> {
                    contentEntry.sourceFolders.find { it.url == url }?.let(contentEntry::removeSourceFolder)
                    contentEntry.removeExcludeFolder(url)
                    contentEntry.addSourceFolder(url, folderMark == FolderMark.TEST_SOURCES)
                }

                FolderMark.EXCLUDED -> contentEntry.addExcludeFolder(url)
            }
            added++
        }

        return added
    }

    private fun showResultNotification(project: Project, modulesReconfigured: Int, foldersAdded: Int) {
        val message = if (modulesReconfigured == 0) {
            "All modules are configured correctly."
        } else {
            val moduleWord = StringUtil.pluralize("module", modulesReconfigured)
            "Reconfigured $modulesReconfigured $moduleWord: $foldersAdded folder ${StringUtil.pluralize("mark", foldersAdded)} applied."
                .also { LOG.info("ReconfigureModuleSetup: $it") }
        }

        NotificationGroupManager.getInstance()
            .getNotificationGroup("Elixir")
            .createNotification("Elixir Module setup", message, NotificationType.INFORMATION)
            .notify(project)
    }
}
