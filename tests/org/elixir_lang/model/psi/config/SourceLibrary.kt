package org.elixir_lang.model.psi.config

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.junit.writtenFolder
import java.io.File

/** Runs [block] while the module depends on a project library [name] whose sources are [directory]. */
internal fun CodeInsightTestFixture.withSourceLibrary(name: String, directory: File, block: (VirtualFile) -> Unit) {
    val root = writtenFolder(directory)
    BeamLibraryFixture.addLibrary(project, module, name, emptyList(), listOf(root))

    try {
        block(root)
    } finally {
        BeamLibraryFixture.removeLibrary(project, module, name)
    }
}
