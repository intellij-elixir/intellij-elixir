package org.elixir_lang.junit

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.logs.expectErrors

class UnsavedTextOverwritesTest : PlatformTestCase() {
    private val documents get() = FileDocumentManager.getInstance()

    fun testAWriteOverUnsavedTextFails() {
        val (file, document) = edited()

        val errors = expectErrors(UnsavedTextOverwrites::class.java, Regex("openFileInEditor")) { write(file) }

        // Before the platform's own question about it runs.
        documents.reloadFromDisk(document)
        assertTrue(errors.single(), file.path in errors.single())
    }

    /** Any error logged fails the test. */
    fun testAWriteOverSavedTextPasses() {
        val (file, document) = edited()
        documents.saveDocument(document)

        write(file)

        assertEquals(WRITTEN, document.text)
    }

    /** A file, and its document with text typed into it. */
    private fun edited(): Pair<VirtualFile, Document> {
        val file = myFixture.addFileToProject("edited.ex", "defmodule Edited do\nend\n").virtualFile
        val document = documents.getDocument(file)!!
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(0, "# typed\n") }
        assertTrue(documents.isDocumentUnsaved(document))

        return file to document
    }

    private fun write(file: VirtualFile) = WriteAction.run<Throwable> { VfsUtil.saveText(file, WRITTEN) }

    private companion object {
        const val WRITTEN = "defmodule Written do\nend\n"
    }
}
