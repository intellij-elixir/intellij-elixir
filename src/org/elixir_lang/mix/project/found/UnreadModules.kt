package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.mix.project.parseSettings
import org.elixir_lang.mix.project.readSettingsText
import org.elixir_lang.mix.project.settingsFolder
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Which modules in `modules.xml` the platform has still to read. It reads the file an Update Project changed only once the
 * update ends, and then drops every module made meanwhile that the file doesn't list.
 */
internal class UnreadModules(private val project: Project) {
    /** The files of the modules loaded at the last [note]. */
    private var loaded = emptySet<String>()

    /**
     * The files of the modules that went, and the text `modules.xml` then had. One that text lists was removed, renamed or
     * moved in the IDE, and is listed until the project is saved.
     */
    private val left = HashSet<String>()
    private var textThen: String? = null

    /** Sorts out which modules went since the last call. */
    suspend fun note() {
        val now = readAction { ModuleManager.getInstance(project).modules.mapTo(HashSet()) { pathKey(moduleFilePath(it)) } }
        val gone = loaded - now
        loaded = now
        if (gone.isEmpty()) return

        val text = withContext(Dispatchers.IO) { text() }
        if (text != textThen) left.clear()
        textThen = text
        left += gone
    }

    /** The first module file listed that was still to be read at the last [note], or null where there was none. */
    suspend fun first(): String? {
        @Suppress("UnstableApiUsage")
        val unloaded = readAction { ModuleManager.getInstance(project).unloadedModuleDescriptions.mapTo(HashSet()) { it.name } }

        return withContext(Dispatchers.IO) {
            val text = text()
            val known = if (text == textThen) loaded + left else loaded
            listed(text).firstOrNull { pathKey(it) !in known && Path.of(it).nameWithoutExtension !in unloaded }
        }
    }

    private fun text(): String? = project.settingsFolder()?.resolve("modules.xml")?.let(::readSettingsText)

    /** The paths of the module files that [text], of `modules.xml`, lists. */
    private fun listed(text: String?): List<String> {
        val macros = PathMacroManager.getInstance(project)
        return text?.let(::parseSettings)?.getChildren("component").orEmpty()
            .flatMap { it.getChild("modules")?.getChildren("module").orEmpty() }
            .mapNotNull { module -> module.getAttributeValue("filepath")?.let(macros::expandPath) }
    }

    private fun pathKey(path: String): String = Umbrellas.folderKey(FileUtil.toCanonicalPath(path))
}
