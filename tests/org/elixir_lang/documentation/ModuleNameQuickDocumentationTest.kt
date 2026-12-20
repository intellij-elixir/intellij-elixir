package org.elixir_lang.documentation

/** Quick Documentation (Ctrl+Q) on a module's or protocol's name shows its `@moduledoc`. */
class ModuleNameQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testQuickDocOnDefprotocolNameShowsModuledoc() =
        assertShowsModuledoc(protocol("defprotocol Descri<caret>bable do"))

    fun testQuickDocOnQualifiedDefprotocolNameShowsModuledoc() =
        assertShowsModuledoc(
            protocol("defprotocol Outer.Descri<caret>bable do", "defimpl Outer.Describable, for: Tuple do")
        )

    fun testQuickDocOnDefimplProtocolAliasShowsModuledoc() =
        assertShowsModuledoc(protocol("defprotocol Describable do", "defimpl Descri<caret>bable, for: Tuple do"))

    fun testQuickDocOnDefmoduleNameShowsModuledoc() =
        assertShowsModuledoc(
            """
            defmodule Docu<caret>mented do
              @moduledoc "Describes a value."
            end
            """.trimIndent()
        )

    fun testQuickDocOnAQualifyingAliasShowsTheModulesModuledoc() =
        assertShowsModuledoc(
            """
            defmodule Documented do
              @moduledoc "Describes a value."

              @doc "Calls f."
              def f, do: :ok
            end

            defmodule Caller do
              def call, do: Docu<caret>mented.f()
            end
            """.trimIndent()
        )

    /** `D` of `alias Documented, as: D` names `Documented`. */
    fun testQuickDocOnAnAsValueShowsTheModulesModuledoc() = assertShowsModuledoc(named("alias Documented, as: <caret>D"))

    /** `L` of `alias :documented, as: L` names the module `:documented`. */
    fun testQuickDocOnAnAsValueOfAnAtomShowsTheModulesModuledoc() =
        assertShowsModuledoc(named("alias :documented, as: <caret>L").replace("defmodule Documented", "defmodule :documented"))

    /** A `use` before the `alias` leaves `LexicalAliases` not knowing the module; the resolver still finds it. */
    fun testQuickDocOnAnAsValueAfterAUseShowsTheModulesModuledoc() =
        assertShowsModuledoc(named("use GenServer; alias Documented, as: <caret>D"))

    fun testQuickDocOnAUseOfAnAsShowsTheModulesModuledoc() =
        assertShowsModuledoc(named("alias Documented, as: D; def call, do: <caret>D"))

    fun testQuickDocOnDefprotocolNameShowsModuledocWithTheExpanderOn() = withTheExpanderOn(::testQuickDocOnDefprotocolNameShowsModuledoc)

    fun testQuickDocOnQualifiedDefprotocolNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocOnQualifiedDefprotocolNameShowsModuledoc)

    fun testQuickDocOnDefimplProtocolAliasShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocOnDefimplProtocolAliasShowsModuledoc)

    fun testQuickDocOnDefmoduleNameShowsModuledocWithTheExpanderOn() = withTheExpanderOn(::testQuickDocOnDefmoduleNameShowsModuledoc)

    fun testQuickDocOnAQualifyingAliasShowsTheModulesModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocOnAQualifyingAliasShowsTheModulesModuledoc)

    /** A caret at the start of a module's name, after the space that follows the keyword, documents the module. */
    fun testQuickDocBeforeTheDefmoduleNameShowsModuledoc() =
        assertShowsModuledoc(
            """
            defmodule <caret>Documented do
              @moduledoc "Describes a value."
            end
            """.trimIndent()
        )

    /** A caret on the space after the name documents no `defmodule`: the call around the name is not what it names. */
    fun testQuickDocAfterTheDefmoduleNameDocumentsNoDefmodule() {
        myFixture.configureByText(
            "module_name_quick_doc.ex",
            """
            defmodule Documented<caret> do
              @moduledoc "Describes a value."
            end
            """.trimIndent()
        )

        assertFalse(quickDocumentationAtCaret().orEmpty().contains("Kernel"))
    }

    fun testQuickDocBeforeAnAliasedNameShowsModuledoc() = assertShowsModuledoc(named("alias <caret>Documented"))

    fun testQuickDocBeforeAnImportedNameShowsModuledoc() = assertShowsModuledoc(named("import <caret>Documented"))

    fun testQuickDocBeforeARequiredNameShowsModuledoc() = assertShowsModuledoc(named("require <caret>Documented"))

    fun testQuickDocBeforeAUsedNameShowsModuledoc() = assertShowsModuledoc(named("use <caret>Documented"))

    fun testQuickDocBeforeABehaviourNameShowsModuledoc() = assertShowsModuledoc(named("@behaviour <caret>Documented"))

    /** A caret just after a definition's name documents the definition, as it does inside the name. */
    fun testQuickDocJustAfterADefinitionNameShowsItsDoc() = assertShowsDoc(
        "Pushes.",
        """
        defmodule Stack do
          @doc "Pushes."
          def push<caret>(a), do: a
        end
        """.trimIndent()
    )

    /**
     * With the expander on, a caret just after a call's name documents the called function, as it does inside the name.
     * Only the target provider's retry one character back answers there: the default path shows nothing.
     */
    fun testQuickDocJustAfterACallNameShowsItsDocWithTheExpanderOn() = withTheExpanderOn(::assertShowsDocJustAfterACallName)

    private fun assertShowsDocJustAfterACallName() = assertShowsDoc(
        "Pushes.",
        """
        defmodule Stack do
          @doc "Pushes."
          def push(a), do: a

          def twice(a), do: push<caret>(a)
        end
        """.trimIndent()
    )

    fun testQuickDocBeforeTheDefmoduleNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeTheDefmoduleNameShowsModuledoc)

    fun testQuickDocAfterTheDefmoduleNameDocumentsNoDefmoduleWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocAfterTheDefmoduleNameDocumentsNoDefmodule)

    fun testQuickDocBeforeAnAliasedNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeAnAliasedNameShowsModuledoc)

    fun testQuickDocBeforeAnImportedNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeAnImportedNameShowsModuledoc)

    fun testQuickDocBeforeARequiredNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeARequiredNameShowsModuledoc)

    fun testQuickDocBeforeAUsedNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeAUsedNameShowsModuledoc)

    fun testQuickDocBeforeABehaviourNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeABehaviourNameShowsModuledoc)

    fun testQuickDocJustAfterADefinitionNameShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterADefinitionNameShowsItsDoc)

    /** `Documented`, then `Caller` whose body is [line], which holds the caret. */
    private fun named(line: String): String =
        """
        defmodule Documented do
          @moduledoc "Describes a value."
        end

        defmodule Caller do
          $line
        end
        """.trimIndent()

    private fun protocol(
        defprotocolLine: String,
        defimplLine: String = "defimpl Describable, for: Tuple do"
    ): String =
        """
        $defprotocolLine
          @moduledoc "Describes a value."

          def describe(value)
        end

        $defimplLine
          def describe(_value), do: "tuple"
        end
        """.trimIndent()

    private fun assertShowsModuledoc(text: String) = assertShowsDoc("Describes a value.", text)

    private fun assertShowsDoc(doc: String, text: String) {
        myFixture.configureByText("module_name_quick_doc.ex", text)

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown at the caret", documentation)
        assertTrue("Expected \"$doc\" in the documentation, got: $documentation", documentation!!.contains(doc))
    }
}
