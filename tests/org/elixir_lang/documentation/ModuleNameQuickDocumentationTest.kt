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

    /** A caret just after a module's name documents the module, as it does inside the name. */
    fun testQuickDocJustAfterTheDefmoduleNameShowsModuledoc() =
        assertShowsModuledoc(
            """
            defmodule Documented<caret> do
              @moduledoc "Describes a value."
            end
            """.trimIndent()
        )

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

    /** A caret just after a call's name documents the called function, as it does inside the name. */
    fun testQuickDocJustAfterACallNameShowsItsDoc() = assertShowsDocJustAfterACallName("push")

    fun testQuickDocJustAfterACallNameEndingInAQuestionMarkShowsItsDoc() = assertShowsDocJustAfterACallName("valid?")

    fun testQuickDocJustAfterACallNameEndingInABangShowsItsDoc() = assertShowsDocJustAfterACallName("push!")

    fun testQuickDocJustAfterADefinitionNameEndingInAQuestionMarkShowsItsDoc() = assertShowsDoc(
        "Validates.",
        """
        defmodule Stack do
          @doc "Validates."
          def valid?<caret>(a), do: a
        end
        """.trimIndent()
    )

    private fun assertShowsDocJustAfterACallName(name: String) = assertShowsDoc(
        "Pushes.",
        """
        defmodule Stack do
          @doc "Pushes."
          def $name(a), do: a

          def twice(a), do: $name<caret>(a)
        end
        """.trimIndent()
    )

    fun testQuickDocBeforeTheDefmoduleNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeTheDefmoduleNameShowsModuledoc)

    fun testQuickDocJustAfterTheDefmoduleNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterTheDefmoduleNameShowsModuledoc)

    fun testQuickDocJustAfterACallNameShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterACallNameShowsItsDoc)

    fun testQuickDocJustAfterACallNameEndingInAQuestionMarkShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterACallNameEndingInAQuestionMarkShowsItsDoc)

    fun testQuickDocJustAfterACallNameEndingInABangShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterACallNameEndingInABangShowsItsDoc)

    fun testQuickDocJustAfterADefinitionNameEndingInAQuestionMarkShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterADefinitionNameEndingInAQuestionMarkShowsItsDoc)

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

    /** In a template, whose language is not Elixir, a caret right after a name still documents it. */
    fun testQuickDocJustAfterANameEndingInAQuestionMarkInATemplateShowsItsDoc() {
        myFixture.addFileToProject(
            "documented.ex",
            "defmodule Documented do\n  @doc \"Says whether it is valid.\"\n  def valid?(value), do: value\nend\n"
        )
        myFixture.configureByText("page.html.heex", "<%= Documented.valid?<caret>(1) %>\n")

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected its @doc, got: $documentation", documentation?.contains("Says whether it is valid.") == true)
    }

    fun testQuickDocJustAfterANameEndingInAQuestionMarkInATemplateShowsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocJustAfterANameEndingInAQuestionMarkInATemplateShowsItsDoc)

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
