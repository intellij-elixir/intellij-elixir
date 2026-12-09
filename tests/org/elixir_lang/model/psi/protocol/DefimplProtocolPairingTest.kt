package org.elixir_lang.model.psi.protocol

import com.intellij.openapi.actionSystem.IdeActions
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.line_marker_provider.Implementation as ImplementationMarker
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.expander.legLevel
import org.elixir_lang.expander.protocolsCompile

/**
 * Where a `defimpl`'s protocol is read, where the `defimpl` names it through a nesting or an alias: Go To Declaration on
 * `@protocol`, Go To Super from the `defimpl`'s function, and the `defimpl`'s gutter icon; and, for `alias X.P; defimpl P`,
 * Go To Declaration, rename and Find Usages between the `defimpl`'s function and the protocol's. With "Run the expander" on,
 * each reads the protocol Elixir expands the name to; with it off, the one the aliases in scope give the written name.
 */
class DefimplProtocolPairingTest : ExpanderSettingTestCase() {
    fun testANestedImplementationWithTheSettingOff() =
        assertEquals(readings("outer.ex", 2), readings(NESTED))

    fun testANestedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("outer.ex", 2), readings(NESTED))
    }

    fun testAnAliasedImplementationWithTheSettingOff() =
        assertEquals(readings("x.ex", 2), readings(ALIASED))

    fun testAnAliasedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("x.ex", 2), readings(ALIASED))
    }

    fun testAnImplementationOfAnAsAliasWithTheSettingOff() =
        assertEquals(readings("chars.ex", 1), readings(AS_ALIASED))

    fun testAnImplementationOfAnAsAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("chars.ex", 1), readings(AS_ALIASED))
    }

    fun testAnImplementationOfARequireAsAliasWithTheSettingOff() =
        assertEquals(readings("chars.ex", 1), readings(REQUIRE_AS_ALIASED))

    /**
     * Below 1.13 the expander stops at a `defprotocol` compiled from source, so a `require` of it stops too and the
     * `defimpl` pairs with no protocol.
     */
    fun testAnImplementationOfARequireAsAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(
            if (protocolsCompile(legLevel())) readings("chars.ex", 1) else Readings(emptyList(), listOf("z.ex:5"), emptyList()),
            readings(REQUIRE_AS_ALIASED),
        )
    }

    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOff() =
        assertEquals(readings("outer.ex", 2), readings(TOP_LEVEL_AND_NESTED))

    /** `defimpl P` in `Outer` beside its own `defprotocol P` implements `Outer.P`, not the top-level `P`. */
    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("outer.ex", 2), readings(TOP_LEVEL_AND_NESTED))
    }

    fun testAnImplementationAfterAUseThatAliasesItsProtocolWithTheSettingOff() =
        assertEquals(readings("x.ex", 2), readings(USE_ALIASED))

    fun testAnImplementationAfterAUseThatAliasesItsProtocolWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("x.ex", 2), readings(USE_ALIASED))
    }

    fun testAnImplementationBeforeAnAliasWithTheSettingOff() =
        assertEquals(readings("p.ex", 1), readings(ALIASED_AFTER))

    fun testAnImplementationBeforeAnAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("p.ex", 1), readings(ALIASED_AFTER))
    }

    fun testAnImplementationAfterAFunctionThatAliasesWithTheSettingOff() =
        assertEquals(readings("p.ex", 1), readings(ALIASED_IN_A_FUNCTION))

    fun testAnImplementationAfterAFunctionThatAliasesWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("p.ex", 1), readings(ALIASED_IN_A_FUNCTION))
    }

    fun testGotoDeclarationFromAnAliasedImplementationsFunctionWithTheSettingOff() =
        assertEquals(listOf("x.ex:3"), gotoDeclarationFromTheImplementation())

    fun testGotoDeclarationFromAnAliasedImplementationsFunctionWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("x.ex:3"), gotoDeclarationFromTheImplementation())
    }

    fun testRenameFromAnAliasedImplementationsFunctionWithTheSettingOff() =
        assertEquals(RENAMED, renameFrom("y.ex"))

    fun testRenameFromAnAliasedImplementationsFunctionWithTheSettingOn() = withTheExpanderOn {
        assertEquals(RENAMED, renameFrom("y.ex"))
    }

    fun testRenameFromTheProtocolFunctionReachesAnAliasedImplementationWithTheSettingOff() =
        assertEquals(RENAMED, renameFrom("x.ex"))

    fun testRenameFromTheProtocolFunctionReachesAnAliasedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(RENAMED, renameFrom("x.ex"))
    }

    fun testFindUsagesOfTheProtocolFunctionListsAnAliasedImplementationWithTheSettingOff() =
        assertEquals(listOf("x.ex:3", "y.ex:5"), findUsagesFromTheProtocol())

    fun testFindUsagesOfTheProtocolFunctionListsAnAliasedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("x.ex:3", "y.ex:5"), findUsagesFromTheProtocol())
    }

    fun testRenameFromAProtocolFunctionLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOff() =
        assertEquals(RENAMED_X_P, renameFrom("x.ex", TWO_PROTOCOLS_NAMED_P))

    fun testRenameFromAProtocolFunctionLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(RENAMED_X_P, renameFrom("x.ex", TWO_PROTOCOLS_NAMED_P))
    }

    fun testRenameFromAnImplementationLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOff() =
        assertEquals(RENAMED_X_P, renameFrom("y.ex", TWO_PROTOCOLS_NAMED_P))

    fun testRenameFromAnImplementationLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(RENAMED_X_P, renameFrom("y.ex", TWO_PROTOCOLS_NAMED_P))
    }

    fun testRenameFromAProtocolFunctionOnTheEdtLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOn() = withTheExpanderOn {
        val renamed = underTheAssertionKey(testRootDisposable) { renameFrom("x.ex", TWO_PROTOCOLS_NAMED_P) }

        assertEquals(TWO_PROTOCOLS_NAMED_P - ALIASED_PAIR.keys, renamed - ALIASED_PAIR.keys)
    }

    fun testRenameFromAnImplementationOnTheEdtLeavesAnImplementationOfAnotherProtocolOfItsNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(RENAMED_X_P, underTheAssertionKey(testRootDisposable) { renameFrom("y.ex", TWO_PROTOCOLS_NAMED_P) })
    }

    fun testAModuleQualifiedImplementationAfterAnAliasOfTheModulesNameWithTheSettingOff() =
        assertEquals(readings("yp.ex", 1), readings(MODULE_QUALIFIED))

    /** `defimpl __MODULE__.P` in `Y` implements `Y.P`, which `alias X, as: Y` doesn't rewrite. */
    fun testAModuleQualifiedImplementationAfterAnAliasOfTheModulesNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(readings("yp.ex", 1), readings(MODULE_QUALIFIED))
    }

    /** With the setting on, a `defimpl`'s protocol is the expander's reading, which needs an SDK. */
    fun testAnImplementationOfAnAsAliasHasNoProtocolWithTheSettingOnAndNoSdk() {
        enableExpander(testRootDisposable)

        assertEquals(emptyList<String>(), readings(AS_ALIASED).protocolAttribute)
    }

    /** Where Go To Declaration lands from the name of `y.ex`'s `def p`, which implements `x.ex`'s. */
    private fun gotoDeclarationFromTheImplementation(): List<String> {
        myFixture.addFileToProject("x.ex", ALIASED_PROTOCOL)
        myFixture.configureByText("y.ex", ALIASED_IMPLEMENTATION.withCaretOnP())

        return gotoDeclarationLocations()
    }

    /** Where Go To Declaration at the caret lands, as `file:line`, sorted. */
    private fun gotoDeclarationLocations(): List<String> =
        myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().location }.sorted()

    /** [files] once `def p` in [file] is renamed `q`. */
    private fun renameFrom(file: String, files: Map<String, String> = ALIASED_PAIR): Map<String, String> {
        val others = files.filterKeys { it != file }.map { (name, text) -> myFixture.addFileToProject(name, text) }
        myFixture.configureByText(file, files.getValue(file).withCaretOnP())

        myFixture.renameTargetAtCaret("q")

        return (others + myFixture.file).associate { it.name to it.text }
    }

    /** Where Find Usages of `x.ex`'s `def p` lists a usage, its declaration included. */
    private fun findUsagesFromTheProtocol(): List<String> {
        myFixture.addFileToProject("y.ex", ALIASED_IMPLEMENTATION)
        myFixture.configureByText("x.ex", ALIASED_PROTOCOL.withCaretOnP())

        return myFixture.psiUsagesAtCaret(project).map { lineAt(it.file, it.range.startOffset).location }.sorted()
    }

    private fun String.withCaretOnP(): String = replace("def p(", "def <caret>p(")

    /** Where each reader lands, as `file:line`. */
    private data class Readings(val protocolAttribute: List<String>, val gotoSuper: List<String>, val gutter: List<String>)

    /** Every reader on the `defprotocol` on [line] of [file], and Go To Super on its function, the line below. */
    private fun readings(file: String, line: Int): Readings =
        Readings(listOf("$file:$line"), listOf("$file:${line + 1}"), listOf("$file:$line"))

    /** Where each reader lands from the `defimpl` in [files]' last file, the others added first. */
    private fun readings(files: List<Pair<String, String>>): Readings {
        for ((name, text) in files.dropLast(1)) myFixture.addFileToProject(name, text)
        val (name, text) = files.last()
        myFixture.configureByText(name, text)

        val protocolAttribute = gotoDeclarationLocations()
        val gutter = gutterTargets(myFixture.file, ImplementationMarker()) { it.text == "defimpl" }
            .map { it.location() }
            .sorted()

        val defimplText = myFixture.editor.document.text
        myFixture.editor.caretModel.moveToOffset(defimplText.indexOf("def ", defimplText.indexOf("defimpl")) + "def ".length)
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)
        val gotoSuper = listOf(project.caretLocation())

        return Readings(protocolAttribute, gotoSuper, gutter)
    }

    private companion object {
        val ALIASED_PAIR = mapOf("x.ex" to ALIASED_PROTOCOL, "y.ex" to ALIASED_IMPLEMENTATION)
        val TWO_PROTOCOLS_NAMED_P = ALIASED_PAIR + mapOf(
            "z.ex" to ALIASED_PROTOCOL.replace("defmodule X", "defmodule Z"),
            "w.ex" to ALIASED_IMPLEMENTATION.replace("defmodule Y", "defmodule W").replace("alias X.P", "alias Z.P"),
        )
        val RENAMED = ALIASED_PAIR.mapValues { (_, text) -> text.replace("def p(", "def q(") }
        val RENAMED_X_P = TWO_PROTOCOLS_NAMED_P + RENAMED
        val NESTED = listOf("outer.ex" to NESTED_PROTOCOL_AND_IMPLEMENTATION.replace("do: 1", "do: @proto<caret>col"))
        val ALIASED = listOf(
            "x.ex" to ALIASED_PROTOCOL,
            "y.ex" to ALIASED_IMPLEMENTATION.replace("do: 1", "do: @proto<caret>col"),
        )
        val AS_ALIASED = listOf(
            "chars.ex" to STR_CHARS_PROTOCOL,
            "z.ex" to SC_IMPLEMENTATION.replace("do: \"\"", "do: @proto<caret>col"),
        )
        val REQUIRE_AS_ALIASED = AS_ALIASED.map { (name, text) -> name to text.replace("alias Str.Chars", "require Str.Chars") }
        val USE_ALIASED = listOf(
            "x.ex" to ALIASED_PROTOCOL,
            "aliases.ex" to "defmodule Aliases do\n  defmacro __using__(_) do\n    quote do\n      alias X.P\n    end\n  end\nend\n",
            "y.ex" to "defmodule Y do\n  use Aliases\n\n  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val ALIASED_AFTER = listOf(
            "p.ex" to TOP_LEVEL_PROTOCOL,
            "x.ex" to ALIASED_PROTOCOL,
            "y.ex" to "defmodule Y do\n  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\n\n  alias X.P\nend\n",
        )
        val ALIASED_IN_A_FUNCTION = listOf(
            "p.ex" to TOP_LEVEL_PROTOCOL,
            "x.ex" to ALIASED_PROTOCOL,
            "y.ex" to "defmodule Y do\n  def f do\n    alias X.P\n  end\n\n" +
                "  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val TOP_LEVEL_AND_NESTED = listOf("p.ex" to TOP_LEVEL_PROTOCOL) + NESTED
        val MODULE_QUALIFIED = listOf(
            "x.ex" to ALIASED_PROTOCOL,
            "yp.ex" to "defprotocol Y.P do\n  def p(x)\nend\n",
            "y.ex" to "defmodule Y do\n  alias X, as: Y\n\n  defimpl __MODULE__.P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
    }
}
