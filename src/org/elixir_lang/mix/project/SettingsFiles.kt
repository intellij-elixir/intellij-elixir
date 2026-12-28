package org.elixir_lang.mix.project

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.JDOMUtil
import org.jdom.Element
import org.jdom.JDOMException
import java.io.IOException
import java.nio.file.Path

/** The `.idea` folder [this] project keeps its settings in, or null for one kept in an `.ipr` file. */
internal fun Project.settingsFolder(): Path? =
    projectFilePath?.let { Path.of(it).parent }?.takeIf { it.fileName.toString() == Project.DIRECTORY_STORE_FOLDER }

/** The settings file at [path], or null where there is none, or it is being written. */
internal fun readSettingsFile(path: Path): Element? = try {
    JDOMUtil.load(path)
} catch (_: IOException) {
    null
} catch (_: JDOMException) {
    null
}
