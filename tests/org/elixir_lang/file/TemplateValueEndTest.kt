package org.elixir_lang.file

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.html.HTMLLanguage
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.heex.reference.injectedHeexRoots
import org.elixir_lang.model.psi.config.withSigilInjection

/** A `{...}` in HEEx is a whole value: `/>` or an attribute may follow it with no space. */
class TemplateValueEndTest : PlatformTestCase() {
    fun testNoErrorInAHeexFile() {
        val failures = (ROWS.map { it.first } + spaced()).mapNotNull { source ->
            val errors = errors("page.html.heex", source)

            "$source shows $errors".takeIf { errors.isNotEmpty() }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testAttributesInASigil() {
        val joined = "<div a={@x}b={@y}>x</div>" to listOf("a" to "{@x}", "b" to "{@y}")
        val spaced = spaced().zip(ROWS.map { it.second })
        val failures = myFixture.withSigilInjection {
            (ROWS + joined + spaced).mapNotNull { (source, expected) ->
                val attributes = attributes(sigil(source))

                "$source has $attributes, not $expected".takeIf { attributes != expected }
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testAnUnquotedValueInAnEexFile() {
        assertEmpty(errors("page.html.eex", "<a href=<%= @base %>/edit>x</a>"))
        assertEquals(listOf("href" to "<%= @base %>/edit"), attributes(myFixture.file))
        assertNotEmpty(errors("open.html.eex", "<a href=<%= @x %>"))
    }

    private fun spaced(): List<String> = ROWS.map { it.first.replaceFirst("/>", " />") }

    private fun errors(name: String, source: String): List<String> {
        myFixture.configureByText(name, source)

        return myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description }
    }

    private fun sigil(source: String): PsiFile {
        myFixture.configureByText("test.ex", "x = ~H\"\"\"\n$source\n\"\"\"\n")

        return myFixture.injectedHeexRoots().single()
    }

    /** The named attributes of [template]'s HTML, as a `{...}` alone is one with an empty name. */
    private fun attributes(template: PsiFile): List<Pair<String, String?>> =
        PsiTreeUtil.findChildrenOfType(template.viewProvider.getPsi(HTMLLanguage.INSTANCE), XmlAttribute::class.java)
            .filter { it.name.isNotEmpty() }
            .map { it.name to it.valueElement?.text }

    private companion object {
        val ROWS: List<Pair<String, List<Pair<String, String?>>>> = listOf(
            "<.icon name={@x}/>" to listOf("name" to "{@x}"),
            "<.icon name={@x} b={@y}/>" to listOf("name" to "{@x}", "b" to "{@y}"),
            "<Foo.bar name={@x}/>" to listOf("name" to "{@x}"),
            "<div class={@x}/>" to listOf("class" to "{@x}"),
            "<div a= {@x}/>" to listOf("a" to "{@x}"),
            "<div a={@x}b/>" to listOf("a" to "{@x}", "b" to null),
            "<div a={@x}b={@y}/>" to listOf("a" to "{@x}", "b" to "{@y}"),
            "<div a=\"b\"c={@x}/>" to listOf("a" to "\"b\"", "c" to "{@x}"),
            "<div {@x}b={@y}/>" to listOf("b" to "{@y}"),
            "<div><.icon name={@x}/></div>" to listOf("name" to "{@x}"),
            "<.icon {@x}/>" to emptyList(),
            "<.icon {@x}b=\"1\"/>" to listOf("b" to "\"1\""),
            "<p>a<%= @i %>b</p>" to emptyList(),
        )
    }
}
