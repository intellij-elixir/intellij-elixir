package org.elixir_lang.navigation.item_presentation

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.psi.ElixirKeywordKey

class KeywordKeyTest : HeavyTestCase() {
    fun testTheLocationSaysWhichUmbrellaAppTheFileIsIn() {
        val files = listOf("a", "b").map(::app)

        assertEquals(
            listOf("a", "b").map { FileUtil.toSystemDependentName("apps/$it/lib/live.ex") + " at line 2" },
            runReadActionBlocking { files.map(::keywordKeyLocation) },
        )
    }

    fun testAKeyOnTheFirstLineIsOnLineOne() {
        val file = app("a", "defmodule Live, do: def(mount(socket), do: assign(socket, count: 1))\n")

        assertEquals(
            FileUtil.toSystemDependentName("apps/a/lib/live.ex") + " at line 1",
            runReadActionBlocking { keywordKeyLocation(file) },
        )
    }

    /** `lib/live.ex` of the app [name], in an IDE module of its own. */
    private fun app(
        name: String,
        text: String = "defmodule Live do\n  def mount(socket), do: assign(socket, count: 1)\nend\n",
    ): VirtualFile {
        val root = VfsUtil.createDirectories("${project.basePath}/apps/$name")
        val file = VfsTestUtil.createFile(root, "lib/live.ex", text)
        PsiTestUtil.addContentRoot(elixirModule(name), root)

        return file
    }

    private fun keywordKeyLocation(file: VirtualFile): String? =
        PsiTreeUtil.findChildrenOfType(PsiManager.getInstance(project).findFile(file)!!, ElixirKeywordKey::class.java)
            .single { it.text == "count" }
            .presentation
            .locationString
}
