package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What completion offers of the functions `defexception` generates, as Elixir defines them: `exception/1` always,
 * `message/1` only where the struct has a `:message` field, and `__struct__` after the module's name. With the expander
 * on they are read from what the expansion defined. With it off, the walk's answers are pinned as they are: none of them
 * after the module's name or captured where it is imported, and `message` in the module whether or not the struct has
 * the field.
 */
class GeneratedDefinitionCompletionTest : ExpanderSettingTestCase() {
    fun testAMessageFieldIsNotOfferedMessageOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(calling("Messaged.mes<caret>")), "message")
    }

    fun testAMessageFieldIsOfferedMessageWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(calling("Messaged.mes<caret>")), "message")
    }

    fun testNoMessageFieldIsOfferedNoMessageWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(calling("Reasoned.mes<caret>")), "message")
    }

    fun testInTheModuleNoMessageFieldIsOfferedMessageOnTheWalk() = onTheWalk {
        assertContainsElements(offered(within("mes<caret>")), "message")
    }

    fun testInTheModuleNoMessageFieldIsOfferedNoMessageWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(within("mes<caret>")), "message")
    }

    fun testAnExceptionIsNotOfferedExceptionOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(calling("Reasoned.exc<caret>")), "exception")
    }

    fun testAnExceptionIsOfferedExceptionWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(calling("Reasoned.exc<caret>")), "exception")
    }

    fun testAnExceptionIsNotOfferedStructOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(calling("Messaged.__str<caret>")), "__struct__")
    }

    fun testAnExceptionIsOfferedStructWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(calling("Messaged.__str<caret>")), "__struct__")
    }

    fun testAnImportedMessageIsNotOfferedCapturedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(importing("&mes<caret>")), "message")
    }

    fun testAnImportedMessageIsCapturedAloneWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(importing("&message"), choosing(importing("&mes<caret>"), "message"))
    }

    fun testAnImportedExceptionIsNotOfferedCapturedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(importing("&exc<caret>")), "exception")
    }

    fun testAnImportedExceptionIsCapturedAloneWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(importing("&exception"), choosing(importing("&exc<caret>"), "exception"))
    }

    /** What completion shows at [text]'s caret. */
    private fun offered(text: String): List<String> = myFixture.shownLookupStrings("exceptions.ex", text)

    /** The text after choosing [name] at [text]'s caret. */
    private fun choosing(text: String, name: String): String {
        myFixture.configureByText("exceptions.ex", text)
        myFixture.chooseItem(null, name, '\t')

        return myFixture.file.text
    }

    /** [call] in a module beside the two exceptions. */
    private fun calling(call: String): String = "$EXCEPTIONS\ndefmodule Caller do\n  def go, do: $call\nend\n"

    /** [call] in a function of `Reasoned`, whose struct has no `:message` field. */
    private fun within(call: String): String =
        "defmodule Reasoned do\n  defexception [:reason]\n\n  def f, do: $call\nend\n"

    private fun importing(capture: String): String =
        "$EXCEPTIONS\ndefmodule Caller do\n  import Messaged\n\n  def go, do: $capture\nend\n"

    private companion object {
        const val EXCEPTIONS =
            "defmodule Messaged do\n  defexception [:message]\nend\n\ndefmodule Reasoned do\n  defexception [:reason]\nend\n"
    }
}
