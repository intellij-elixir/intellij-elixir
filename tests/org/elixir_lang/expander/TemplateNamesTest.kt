package org.elixir_lang.expander

import com.intellij.util.system.OS
import org.elixir_lang.PlatformTestCase

/** Which strings of `lib/web/page_html.ex` name the template `page_html/index.html.heex` beside it. */
class TemplateNamesTest : PlatformTestCase() {
    fun testAPathOrAWildcardNamesTheTemplate() = assertNamedBy(
        true,
        "\"page_html/*\"",
        "\"page_html/*.html\"",
        "\"page_html/index\"",
        "\"page_html/index.html.heex\"",
        "\"#{__DIR__}/page_html/*\"",
        "\"#{ __DIR__ }/page_html/index.html.heex\"",
        "\"#{dir}/*\"",
        "\"#{Path.join(\"a\", \"b\")}/index\"",
        "\"*/*\"",
        "\"../web/page_html/*\"",
        "\"$ROOT/lib/web/page_html/index.html\"",
        "\"$OTHER_CASE/lib/web/page_html/index.html\"",
        "\"$NO_DRIVE/lib/web/page_html/index.html\"",
        "'page_html/*'",
        "~s(page_html/*)",
    )

    fun testAnyOtherStringDoesNot() = assertNamedBy(
        false,
        "\"\"",
        "\"  \"",
        "\"\"\"\n  page_html/*\n  \"\"\"",
        "\"other_html/*\"",
        "\"#{__DIR__}/other_html/*\"",
        "\"#{__DIR__}/*\"",
        "\"page_html\"",
        "\"*\"",
        "\"index.html.heex\"",
        "\"page_html/index.html.hee\"",
        "\"page_html/{index\"",
        "\"$NO_SLASH/lib/web/page_html/index.html\"",
        "page_html / index",
    )

    private fun assertNamedBy(named: Boolean, vararg texts: String) {
        for ((root, os) in ROOTS) {
            val names = TemplateNames("$root/lib/web/page_html/index.html.heex", os)
            val answers = texts.map { text ->
                val written = text
                    .replace(ROOT, root)
                    .replace(OTHER_CASE, root.replaceFirstChar { if (it.isUpperCase()) it.lowercase() else it.uppercase() })
                    .replace(NO_DRIVE, root.substringAfter(':'))
                    .replace(NO_SLASH, root.replace("/", "x"))
                val source = "defmodule A do\n  @a $written\nend\n"

                "$text ${writtenStrings(source).any { names.isNamedBy(it, "$root/lib/web") }}"
            }

            assertEquals("$root on $os", texts.joinToString("\n") { "$it $named" }, answers.joinToString("\n"))
        }
    }

    private companion object {
        /** In a row, the project's folder. */
        const val ROOT = "ROOT"

        /** That folder with its drive's letter in the other case, with no drive, and with a letter for each of its slashes. */
        const val OTHER_CASE = "OTHER_CASE"
        const val NO_DRIVE = "NO_DRIVE"
        const val NO_SLASH = "NO_SLASH"

        /** The project's folder, and the OS the IDE is on. */
        val ROOTS = listOf(
            "/app" to OS.Linux,
            "/app" to OS.Windows,
            "C:/app" to OS.Windows,
            "c:/app" to OS.Windows,
            "//server/share/app" to OS.Windows,
            "//wsl.localhost/Ubuntu/home/me/app" to OS.Windows,
        )
    }
}
