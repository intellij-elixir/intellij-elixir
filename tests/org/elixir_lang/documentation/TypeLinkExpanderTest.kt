package org.elixir_lang.documentation

import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.code_insight.enclosingCall
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.addOtpErts
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.psi.Module
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** What a `t:` link in rendered documentation opens, the same whether or not the expander runs. */
class TypeLinkExpanderTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testAProtocolsDefaultTypeOpensTheProtocol() {
        caller("defprotocol P do\n  def f(t)\nend", "lib/p.ex")

        assertOpens("p.ex: defprotocol P do", "t:P.t/0")
    }

    fun testABuiltinTypeOpensErlangs() {
        addOtpErts(module, myFixture.testRootDisposable)

        assertOpens("erlang.beam: integer", "t:integer/0")
    }

    fun testATypeOfAnSdkModuleOpensItsSource() {
        attachSdkSources(module)

        assertOpens("string.ex: @type t :: binary", "t:String.t/0")
    }

    fun testATypeBesideAnUnfinishedOneOpens() {
        caller("defmodule M do\n  @type foo\n  @type bar :: term\nend", "lib/m.ex")

        assertOpens("m.ex: @type bar :: term", "t:M.bar/0")
    }

    fun testATypeOfTheModuleTheLinkIsInOpens() = assertOpens("caller.ex: @type own :: term", "t:own/0")

    /** The module's own documentation is asked about at its `defmodule`. */
    fun testATypeOfAModuleNamedInALoopOpensFromTheModule() {
        val file = caller("for n <- [A, B] do\n  defmodule n do\n    @type own :: term\n  end\nend")

        assertOpens("caller.ex: @type own :: term", "t:own/0") { file.findElementAt(file.text.indexOf("@type"))!!.enclosingCall(Module::isDeclaration)!! }
    }

    /** The other module uses the library too, and its own source writes the module. */
    fun testATypeOfACompiledModuleOpensThereWhereAnotherModuleWritesItsOwn() {
        myFixture.addCompiledLibrary("defmodule Compiled do\n  @type t :: term\nend", CompiledBuild("Shared"))
        val folder = FileUtil.createTempDirectory("other", null)
        FileUtil.writeToFile(File(folder, "lib/shared.ex"), "defmodule Shared do\n  @type t :: atom\nend\n")
        VfsRootAccess.allowRootAccess(myFixture.testRootDisposable, folder.path)
        // The platform gives the `.beam` the first by name of the modules that use it.
        newModule("a") { model ->
            MixProject.addFolders(model, writtenFolder(folder))
            model.addLibraryEntry(sharedLibrary())
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertOpens("Elixir.Shared.beam: t", "t:Shared.t/0")
    }

    fun testATypeOfACompiledModuleOnlyAnotherModuleUsesOpensNothing() {
        myFixture.addCompiledLibrary("defmodule Compiled do\n  @type t :: term\nend", CompiledBuild("Shared"))
        newModule("a") { it.addLibraryEntry(sharedLibrary()) }
        ModuleRootModificationUtil.updateModel(module) { model ->
            model.orderEntries.filterIsInstance<LibraryOrderEntry>().forEach(model::removeOrderEntry)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertOpens(null, "t:Shared.t/0")
    }

    private fun sharedLibrary() =
        ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>().single().library!!

    fun testWithNoSdkATypeOfACompiledModuleOpens() {
        addOtpErts(module, myFixture.testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertOpens("erlang.beam: timestamp", "t::erlang.timestamp/0")
    }

    fun testWithNoSdkATypeOfTheCompiledModuleTheLinkIsInOpens() {
        addOtpErts(module, myFixture.testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, null)
        val erlang = read { NameIndex.modulars(project, GlobalSearchScope.allScope(project), ":erlang").single() }

        assertOpens("erlang.beam: timestamp", "t:timestamp/0") { erlang }
    }

    fun testWithNoSdkABuiltinTypeOpensErlangsFromACompiledModule() {
        addOtpErts(module, myFixture.testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, null)
        val zlib = read { NameIndex.modulars(project, GlobalSearchScope.allScope(project), ":zlib").single() }

        assertOpens("erlang.beam: integer", "t:integer/0") { zlib }
    }

    /** [link], followed from a module of its own, opens [expected]: a file, then the first line written there or, in a `.beam`, the type's name; `null` for nothing. */
    private fun assertOpens(expected: String?, link: String) {
        val file = caller("defmodule Caller do\n  @type own :: term\n  @doc \"Linked from.\"\n  def f, do: :ok\nend")

        assertOpens(expected, link) { file.findElementAt(file.text.indexOf("Linked"))!! }
    }

    private fun assertOpens(expected: String?, link: String, from: () -> PsiElement) {
        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            val opened = read {
                ElixirDocumentationProvider().getDocumentationElementForLink(PsiManager.getInstance(project), link, from())?.let {
                    val written = if (it is BeamTypeDefinition) it.name else it.text.lineSequence().first()

                    "${it.containingFile.name}: $written"
                }
            }

            assertEquals("$link, expander $setting", expected, opened)
        }
    }
}
