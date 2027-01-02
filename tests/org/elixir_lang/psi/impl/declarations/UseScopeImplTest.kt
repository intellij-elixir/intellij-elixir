package org.elixir_lang.psi.impl.declarations

import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall

/** A variable is searched for where it can be read; a name that is no variable, in its module and the modules that use it. */
class UseScopeImplTest : PlatformTestCase() {
    fun testANameThatIsNoVariableIsSearchedForInItsModuleAndItsDependents() = assertScopes(
        "a function's own name" to ("def <caret>size, do: 1" to null),
        "an attribute's name in a head" to ("def head(@<caret>limit), do: 1" to null),
        "a name piped into" to ("def run(xs) do\n  for x <- xs, do: [1] |> <caret>x\nend" to null),
    )

    fun testAVariableIsSearchedForWhereItCanBeRead() = assertScopes(
        "a parameter" to ("def run(<caret>size), do: size" to listOf("def run(size), do: size")),
        "a guarded parameter" to
            ("defmacro run(<caret>size) when is_atom(size), do: size" to listOf("defmacro run(size) when is_atom(size), do: size")),
        "a match's variable" to ("def run do\n  <caret>size = 1\n  size\nend" to listOf("size = 1", "size")),
        "`_` in a match" to ("def run(v) do\n  <caret>_ = v\nend" to listOf("_ = v")),
        "`_` in a pattern" to ("def run(<caret>_), do: 1" to listOf("def run(_), do: 1")),
        "a key of `bind_quoted:`" to
            ("defmacro run(a) do\n  quote bind_quoted: [<caret>size: a], do: size\nend" to listOf("quote bind_quoted: [size: a], do: size")),
    )

    fun testATemplatesVariableIsSearchedForInTheRestOfIt() {
        myFixture.configureByText("sizes.html.eex", "<% <caret>size = 1 %><%= size %>")

        assertEquals(listOf("<% size = 1 %>", "<%= size %>"), scopeAtCaret())
    }

    private fun assertScopes(vararg rows: Pair<String, Pair<String, List<String>?>>) {
        val found = rows.map { (what, row) ->
            myFixture.configureByText("sizes.ex", "defmodule Sizes do\n${row.first.prependIndent("  ")}\nend\n")

            what to scopeAtCaret()?.map(String::trimIndent)
        }

        assertEquals(rows.joinToString("\n") { "${it.first}: ${it.second.second}" }, found.joinToString("\n") { "${it.first}: ${it.second}" })
    }

    /** The text of what is searched for the name at the caret, `null` for its module and its dependents. */
    private fun scopeAtCaret(): List<String>? {
        val name = generateSequence(myFixture.file.findElementAt(myFixture.caretOffset)) { it.parent }
            .first { it is UnqualifiedNoArgumentsCall<*> || QuoteMacro.isBindQuotedKey(it) }
        val scope: SearchScope = UseScopeImpl.get(name)

        return (scope as? LocalSearchScope)?.scope?.map { it.text }
    }
}
