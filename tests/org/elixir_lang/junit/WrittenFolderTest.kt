package org.elixir_lang.junit

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import org.elixir_lang.PlatformTestCase
import java.io.File

class WrittenFolderTest : PlatformTestCase() {
    fun testAFolderTheVfsSawEmptyShowsTheFilesWrittenToIt() {
        val directory = FileUtil.createTempDirectory("written_folder", null)
        VfsRootAccess.allowRootAccess(testRootDisposable, directory.path)
        val folder = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(directory)!!
        // Listing it is what records it as holding no children.
        assertEmpty(folder.children)

        File(directory, "Elixir.A.beam").writeBytes(byteArrayOf(0))

        assertNotNull(writtenFolder(directory).findChild("Elixir.A.beam"))
    }
}
