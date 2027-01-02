package org.elixir_lang.model.psi.route

import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.documentation.quickDocumentationsAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.PhoenixRouterFixture
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile
import java.io.File

/**
 * What an argument of a Phoenix route, written in its router, refers to, in the generated project
 * [PhoenixRouterFixture.routeTie]; on a leg other than its lock's the tests of that project assert nothing.
 */
abstract class RouteReferenceTestCase : LegSdkFixtureTestCase() {
    /** The project's router at [path], its files the module's; `null` on a leg other than its lock's. */
    protected fun router(path: String): VirtualFile? {
        val compiled = phoenixDemo(PhoenixRouterFixture.routeTie) ?: return null

        return LocalFileSystem.getInstance().findFileByIoFile(File(compiled.project, path))!!
    }

    /** Each row of [expected], a marked place and what [answer] gives there. */
    protected fun assertRows(expected: String, answer: (String) -> String) {
        val rows = expected.trimIndent()

        assertEquals(rows, rows.lines().joinToString("\n") { row -> row.substringBeforeLast(": ").let { "$it: ${answer(it)}" } })
    }

    /** Where Go to Declaration at [marked] in [file] lands, each target as [render] writes it. */
    protected fun destinations(file: VirtualFile, marked: String, render: (PsiElement) -> String = ::locationOf): String {
        myFixture.caret(file, marked)

        return destinationsAtCaret(render).replace("\n", ", ")
    }

    /** The `Docs of` sentence of each target Quick Documentation offers at the caret, or all it shows without one. */
    protected fun shownDocumentation(): String =
        myFixture.quickDocumentationsAtCaret(project)
            .map { html -> html?.let { Regex("""Docs of [\w.]+""").find(it)?.value ?: it } ?: "undocumented" }
            .sorted()
            .joinToString()
            .ifEmpty { "none" }

    /** What the atom at [offset] in [file] offers as references. */
    @Suppress("UnstableApiUsage")
    protected fun references(file: PsiFile, offset: Int): Collection<PsiSymbolReference> =
        PsiSymbolReferenceService.getService()
            .getReferences(PsiTreeUtil.getParentOfType(file.findElementAt(offset), ElixirAtom::class.java)!!)

    /** Whether [file]'s expansion is held, as it is once anything has asked for it. */
    protected fun expanded(file: PsiFile): Boolean =
        read { ProjectModules.getInstance(project).indexedHeld(file as ElixirFile, inputs(file)) } != null

    /** The atom at [marked] in [router] has one reference, and asking for it expands no other file. */
    protected fun assertRunsNoExpansion(router: VirtualFile, marked: String) {
        myFixture.caret(router, marked)
        val file = myFixture.file as ElixirFile
        val offset = myFixture.caretOffset
        val holder = ProjectModules.getInstance(project)
        read { holder.indexed(file, inputs(file)) }

        val (found, runs) = withWarmUpsInTheBackground { holder.runs { read { references(file, offset) } } }

        assertEquals("found 1, expanded []", "found ${found.size}, expanded $runs")
    }

    protected companion object {
        const val DEMO_ROUTER = "lib/demo_web/router.ex"
    }
}
