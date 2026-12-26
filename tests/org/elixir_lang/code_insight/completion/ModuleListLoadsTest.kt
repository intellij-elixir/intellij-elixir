package org.elixir_lang.code_insight.completion

import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiManager
import com.intellij.util.IdempotenceChecker
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.ModuleNamesTracker
import org.elixir_lang.expander.dropPsi
import org.elixir_lang.psi.isLoaded
import org.elixir_lang.psi.loads

/** A list of modules parses no file for an item it offers. */
class ModuleListLoadsTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
    }

    fun testAModulesNameParsesNoFile() = onTheWalk(::assertAModulesNameParsesNoFile)

    fun testAModulesNameParsesNoFileWithTheExpanderOn() = withTheExpanderOn(::assertAModulesNameParsesNoFile)

    fun testANamespaceNoModuleDefinesParsesNoFile() = onTheWalk(::assertANamespaceNoModuleDefinesParsesNoFile)

    fun testANamespaceNoModuleDefinesParsesNoFileWithTheExpanderOn() =
        withTheExpanderOn(::assertANamespaceNoModuleDefinesParsesNoFile)

    fun testAfterADotOnlyTheModuleBeforeItIsParsed() = onTheWalk(::assertAfterADotOnlyTheModuleBeforeItIsParsed)

    fun testAfterADotOnlyTheModuleBeforeItIsParsedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterADotOnlyTheModuleBeforeItIsParsed)

    private fun assertAModulesNameParsesNoFile() = assertList("Out", listOf("Outer"), emptyList())

    private fun assertANamespaceNoModuleDefinesParsesNoFile() = assertList("Hel", listOf("Hello"), emptyList())

    private fun assertAfterADotOnlyTheModuleBeforeItIsParsed() =
        assertList("Outer.", listOf("Inner", "Inner.Deep"), listOf("lib/outer.ex"))

    /** Asks for the list at [typed], and asserts the names [offered] and the project files [parsed] for it. */
    private fun assertList(typed: String, offered: List<String>, parsed: List<String>) {
        val project = listOf(
            "lib/outer.ex" to "defmodule Outer do\nend\n",
            "lib/outer/inner.ex" to "defmodule Outer.Inner do\n  defmodule Deep do\n  end\nend\n",
            "lib/hello/world.ex" to "defmodule Hello.World do\nend\n"
        ).associate { (path, text) -> myFixture.addFileToProject(path, text).virtualFile to path }
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: $typed<caret>\nend\n")
        val edited = myFixture.file.virtualFile

        // Writing the files leaves them for the expander's names tracker, which parses them at its next read.
        ReadAction.computeBlocking<Long, Throwable> { ModuleNamesTracker.getInstance(this.project).modificationCount }
        dropPsi(this.project)
        PsiManager.getInstance(this.project).findFile(edited)!!.node
        project.forEach { (file, path) -> assertFalse("$path is let go", isLoaded(this.project, file)) }

        val (names, loaded) = loads(this.project) {
            myFixture.shownLookup().items.onEach { shownPresentation(it) }.map { it.lookupString }
        }

        assertSameElements(names, offered)
        assertEquals(parsed, loaded.filter { it != edited }.map { project[it] ?: it.path }.sorted())
    }
}
