package org.elixir_lang.sdk

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.SdkBeams
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import java.io.File

/**
 * Go to Declaration from `Enum.map` and `:lists.reverse` in a module whose Elixir SDK Model is paired with an Erlang SDK
 * Model, both on temporary homes holding the leg's own `Elixir.Enum.beam` and `lists.beam`: every target lies under the
 * home of the SDK Model it belongs to, as the SDK proof of the UI tests expects, with each home as a drive-lettered path
 * on a Windows leg.
 */
class SdkProofResolutionTest : PlatformTestCase() {
    private lateinit var elixirHome: String
    private lateinit var erlangHome: String

    override fun setUp() {
        super.setUp()
        elixirHome = SdkFixtures.elixirHome("1.18.4").also {
            SdkBeams.named("ELIXIR_LANG_ELIXIR_PATH", "elixir", ENUM_BEAM).copyTo(File(it, "lib/elixir/ebin/$ENUM_BEAM"))
        }
        erlangHome = SdkFixtures.erlangHomeWithEbin("27", "27.3.4").also {
            SdkBeams.named("ERLANG_SDK_HOME", "erlang", LISTS_BEAM).copyTo(File(it, "lib/stdlib-27.3.4/ebin/$LISTS_BEAM"))
        }
        val (_, elixir) = SdkFixtures.pairedInTable(
            "Proof Elixir",
            erlangHomePath = erlangHome,
            add = { SdkFixtures.register(it, testRootDisposable) },
            elixirHomePath = elixirHome,
        )
        ModuleRootModificationUtil.setModuleSdk(module, elixir)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    override fun tearDown() = runAll(
        { ModuleRootModificationUtil.setModuleSdk(module, null) },
        { super.tearDown() },
    )

    fun testEnumMapLandsUnderTheElixirHome() {
        assertLandsUnder(elixirHome, "def map(", "Enum.<caret>map(list, & &1)")
    }

    fun testListsReverseLandsUnderTheErlangHome() {
        assertLandsUnder(erlangHome, "def reverse(", ":lists.<caret>reverse(list)")
    }

    /** Every target of Go to Declaration at the caret of [call], in a function body, is a line starting [declares] under [home]. */
    private fun assertLandsUnder(home: String, declares: String, call: String) {
        myFixture.configureByText("sdk_proof.ex", "defmodule Proof.SdkProof do\n  def go(list), do: $call\nend\n")

        val targets = myFixture.gotoDeclarationTargetsAtCaret().orEmpty()
        assertTrue("Go to Declaration on '$call' opens nothing", targets.isNotEmpty())

        val homeFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(FileUtil.toSystemIndependentName(home))!!
        val landed = targets.map { target ->
            // A decompiled `.beam`'s mirror names the `.beam` as its original file.
            val file = target.destination!!.containingFile.originalFile.virtualFile
            Landing(FileUtil.toSystemIndependentName(file.path), target.destinationLine().text, VfsUtilCore.isAncestor(homeFile, file, true))
        }

        assertEquals(
            "each target of '$call', which should be a '$declares' line under $home",
            emptyList<Landing>(),
            landed.filterNot { it.under && it.line.startsWith(declares) },
        )
    }

    private data class Landing(val path: String, val line: String, val under: Boolean)

    private companion object {
        const val ENUM_BEAM = "Elixir.Enum.beam"
        const val LISTS_BEAM = "lists.beam"
    }
}
