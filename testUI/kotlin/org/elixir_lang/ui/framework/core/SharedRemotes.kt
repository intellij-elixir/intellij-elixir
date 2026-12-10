package org.elixir_lang.ui.framework.core

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.VirtualFile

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
