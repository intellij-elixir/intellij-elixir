package org.elixir_lang.sdk.condition

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.tool_manager.SdkVersionRow
import org.elixir_lang.tool_manager.SdkVersionTable
import org.elixir_lang.tool_manager.ToolManagerResult

/** The tool manager's notice's titles and HTML: the version table, which is all one module's notice shows, and errors. */
class ToolManagerNoticeTextTest : BasePlatformTestCase() {
    /** A tool manager's description is its own HTML, such as mise's `<code>mise trust</code>`; only its name is text. */
    fun testAToolManagerErrorKeepsItsMarkupAndEscapesItsName() {
        val lines = toolManagerErrorLines(
            listOf(ToolManagerResult.Error("a<b", "Run <code>mise trust</code> in the project directory."))
        )

        assertTrue(lines, lines.contains("Run <code>mise trust</code>"))
        assertTrue(lines, lines.contains("[a&lt;b]"))
    }

    fun testAToolManagerErrorNamesItsToolManagerAsTheUserKnowsIt() {
        FakeToolManager("fake", "Fake <Tool>").install(testRootDisposable)

        val lines = toolManagerErrorLines(listOf(ToolManagerResult.Error("fake", "Its config is broken.")))

        assertTrue(lines, lines.contains("[Fake &lt;Tool&gt;]"))
    }

    fun testTheVersionTableEscapesWhatItNames() {
        val html = sdkVersionTableHtml(
            SdkVersionTable(
                moduleName = "a<b",
                toolManagerName = "mise",
                rows = listOf(SdkVersionRow("Elixir", "Elixir <local>", "1.21 <rc>", isMismatch = true, isInstalled = false)),
            )
        )

        assertTrue(html, html.contains("a&lt;b"))
        assertTrue(html, html.contains("Elixir &lt;local&gt;"))
        assertTrue(html, html.contains("1.21 &lt;rc&gt;"))
    }

    fun testAnUninstalledRowSaysSoAndNamesTheCommandThatInstallsIt() {
        val html = sdkVersionTableHtml(table(isInstalled = false))

        assertTrue("one module renders this table and never the issue text; got: $html", html.contains("not installed"))
        assertTrue("got: $html", html.contains("mise install"))
    }

    fun testTheTitleSaysAVersionIsNotInstalled() {
        assertEquals("Elixir SDK: 'hub' - mise version not installed", versionTableTitle(table(isInstalled = false)))
    }

    fun testTheTitleOfAMismatchAtAnotherPathSaysMismatch() {
        assertEquals("Elixir SDK: 'hub' Version Mismatch", versionTableTitle(table(isInstalled = true)))
    }

    fun testAMismatchAtAnotherPathOffersNoInstall() {
        val html = sdkVersionTableHtml(table(isInstalled = true))

        assertFalse("the version is installed, just not the one configured; got: $html", html.contains("not installed"))
        assertFalse("got: $html", html.contains("mise install"))
    }

    private fun table(isInstalled: Boolean) = SdkVersionTable(
        moduleName = "hub",
        toolManagerName = "mise",
        rows = listOf(SdkVersionRow("Elixir", "1.20.5", "1.21.0", isMismatch = true, isInstalled = isInstalled)),
    )
}
