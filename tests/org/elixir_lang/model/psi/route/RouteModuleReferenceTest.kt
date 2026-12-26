package org.elixir_lang.model.psi.route

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.PhoenixRouterFixture
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.impl.outermostEndingHere
import java.io.File

/**
 * What a Phoenix route's module, written in its router, refers to, in the generated project
 * [PhoenixRouterFixture.routeTie]; on a leg other than its lock's the tests of that project assert nothing.
 */
class RouteModuleReferenceTest : LegSdkFixtureTestCase() {
    fun testEachArgumentOfARouteIsAnsweredWithTheModuleAndActionPhoenixRoutesTo() {
        val router = router(SHAPES_ROUTER) ?: return

        assertRows(
            """
            resources "/users", <caret>UserController: module RouteTie.UserController
            get "/verb", <caret>PageController: module RouteTie.PageController
            get "/verb", PageController, <caret>:verb: action verb of RouteTie.PageController
            live "/x", X.<caret>Index: live module RouteTie.X.Index
            live "/x", <caret>X.Index: none
            live "/x", X.Index, <caret>:index: live action index of RouteTie.X.Index
            get "/c", <caret>C: module A.B.C
            get "/noalias", NoAlias.<caret>Controller: module NoAlias.Controller
            "/for/#{name}", RouteTie.<caret>ForController: module RouteTie.ForController
            for name <- [<caret>:one: action one of RouteTie.ForController
            import Phoenix.LiveView.<caret>Router: none
            live_session <caret>:tie: none
            """
        ) { marked ->
            myFixture.caret(router, marked)
            val node = read {
                PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), ElixirAtom::class.java)
                    ?: aliasAtCaret()
            }

            read { ExpanderSource.routeArguments(node) }.map(::shown).sorted().joinToString().ifEmpty { "none" }
        }
    }

    /** The project's router at [path], its files the module's; `null` on a leg other than its lock's. */
    private fun router(path: String): VirtualFile? {
        val compiled = phoenixDemo(PhoenixRouterFixture.routeTie) ?: return null

        return LocalFileSystem.getInstance().findFileByIoFile(File(compiled.project, path))!!
    }

    /** Each row of [expected], a marked place and what [answer] gives there. */
    private fun assertRows(expected: String, answer: (String) -> String) {
        val rows = expected.trimIndent()

        assertEquals(rows, rows.lines().joinToString("\n") { row -> row.substringBeforeLast(": ").let { "$it: ${answer(it)}" } })
    }

    /** The alias ending at the segment the caret is in. Run in a read action. */
    private fun aliasAtCaret(): QualifiableAlias =
        PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), QualifiableAlias::class.java)!!
            .outermostEndingHere()

    private fun shown(argument: RouteArgument): String =
        (if (argument.live) "live " else "") +
            (argument.action?.let { "action $it of " } ?: "module ") +
            argument.module.removePrefix("Elixir.")

    private companion object {
        const val SHAPES_ROUTER = "routers/route_tie_shapes_router.ex"
    }
}
