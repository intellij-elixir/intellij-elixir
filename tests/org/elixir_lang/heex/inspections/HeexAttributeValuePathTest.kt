package org.elixir_lang.heex.inspections

import com.intellij.codeInsight.daemon.impl.analysis.HtmlUnknownTargetInspection
import com.intellij.psi.impl.source.resolve.reference.impl.providers.FileReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.heex.reference.firstInjectedHeexTag
import org.elixir_lang.heex.reference.heexSigilModuleText
import org.elixir_lang.heex.reference.injectedHeexRoots

/**
 * A `{...}` attribute value is Elixir, not an HTML path, so the platform's file references and its
 * "Cannot resolve file" check must not read it - in a `.heex` file and in a `~H` sigil. The
 * `<script>` rows are the report.
 *
 * Every row asserts on `doHighlighting`, the route that shows the text to the user. The last row is
 * the control that makes the others non-vacuous: a literal path that does not exist is still reported.
 */
class HeexAttributeValuePathTest : HeexHostTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(HtmlUnknownTargetInspection())
    }

    fun testScriptSrcExpressionNotAPath() {
        assertNoProblemMentioning(
            "app.js",
            """<script defer phx-track-static type="text/javascript" src={~p"/assets/js/app.js"}></script>"""
        )
    }

    fun testSelfClosingScriptSrcExpressionNotAPath() {
        assertNoProblemMentioning("app.js", """<script src={~p"/assets/js/app.js"} />""")
    }

    fun testAnchorHrefSigilNotAPath() {
        assertNoProblemMentioning("Cannot resolve file", """<a href={~p"/x"}>x</a>""")
    }

    fun testAnchorHrefAssignNotAPath() {
        assertNoProblemMentioning("Cannot resolve file", "<a href={@url}>x</a>")
    }

    fun testLinkHrefAssignNotAPath() {
        assertNoProblemMentioning("Cannot resolve file", """<link rel="stylesheet" href={@url} />""")
    }

    fun testLiteralMissingSrcStillReported() {
        myFixture.configureByText("x.html.heex", """<script src="/missing.js"></script>""")
        val descriptions = descriptions()
        assertTrue(
            "expected a problem mentioning 'missing.js', got: $descriptions",
            descriptions.any { "missing.js" in it }
        )
    }

    fun testScriptSrcExpressionInSigilNotAPath() {
        myFixture.configureByText(
            "test.ex",
            heexSigilModuleText(
                entranceModuleText = "defmodule MyAppWeb.Layouts do\nend",
                heexBody = """<script src={~p"/assets/js/app.js"}></script>"""
            )
        )
        assertTrue("expected an injected HEEx root in the ~H sigil", myFixture.injectedHeexRoots().isNotEmpty())

        val descriptions = descriptions()
        assertFalse("did not expect a problem mentioning 'app.js', got: $descriptions", descriptions.any { "app.js" in it })
    }

    /** Beside the highlighting row, not pinning it: the reference the platform would have made. */
    fun testScriptSrcExpressionInSigilHasNoFileReference() {
        myFixture.configureByText(
            "test.ex",
            heexSigilModuleText(
                entranceModuleText = "defmodule MyAppWeb.Layouts do\nend",
                heexBody = """<script src={~p"/assets/js/app.js"}></script>"""
            )
        )
        val tag: XmlTag = myFixture.firstInjectedHeexTag()
        val src: XmlAttribute = PsiTreeUtil.findChildrenOfType(tag, XmlAttribute::class.java).single { it.name == "src" }
        val fileReferences = src.valueElement!!.references.filterIsInstance<FileReference>()
        assertEmpty(fileReferences)
    }

    private fun assertNoProblemMentioning(name: String, text: String) {
        myFixture.configureByText("x.html.heex", text)
        val descriptions = descriptions()
        assertFalse("did not expect a problem mentioning '$name', got: $descriptions", descriptions.any { name in it })
    }

    private fun descriptions(): List<String> = myFixture.doHighlighting().mapNotNull { it.description }
}
