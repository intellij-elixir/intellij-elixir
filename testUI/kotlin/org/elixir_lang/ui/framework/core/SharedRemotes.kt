package org.elixir_lang.ui.framework.core

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.utility
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.openEditor
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.waitForCodeAnalysis
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** The IDE's local file system: [refreshAndFindFileByPath] makes it see a file written from outside the IDE. */
@Remote("com.intellij.openapi.vfs.LocalFileSystem")
internal interface LocalFileSystemRef {
    fun getInstance(): LocalFileSystemRef
    fun refreshAndFindFileByPath(path: String): VirtualFile?
}

@Remote("java.lang.Class")
internal interface ClassRef {
    fun getName(): String
    fun getSuperclass(): ClassRef?
}

/** Whether the `file://` or `jar://` [url], or the path, names a path under [home], whether either spells its separators `/` or `\`. */
internal fun under(url: String, home: String): Boolean =
    url.substringAfter("://").removeSuffix("!/").replace('\\', '/').startsWith(home.replace('\\', '/').trimEnd('/') + "/")

/** The path of [relativePath] from the project's folder. */
internal fun Driver.projectPath(relativePath: String): Path = Path.of(singleProject().getBasePath()).resolve(relativePath)

/**
 * The file at [relativePath] from the project's folder, which the IDE is made to see, or null. The driver's own lookup takes
 * the first content root holding the path, so an umbrella's root module and its apps, each a content root, can name one
 * another's files.
 */
internal fun Driver.projectFile(relativePath: String): VirtualFile? =
    utility(LocalFileSystemRef::class).getInstance().refreshAndFindFileByPath(projectPath(relativePath).invariantSeparatorsPathString)

/** The file at [relativePath] from the project's folder, opened in an editor; that file. */
internal fun Driver.openProjectFile(relativePath: String, analyse: Boolean = true): VirtualFile {
    val file = requireNotNull(projectFile(relativePath)) { "no $relativePath under the project's folder" }
    openEditor(file)
    if (analyse) waitForCodeAnalysis(file = file)
    return file
}
