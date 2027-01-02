package org.elixir_lang.code_insight.completion.insert_handler

import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.code_insight.completeSoleCandidateAtCaret
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.language_level.atLanguageLevel

/**
 * Accepting a call-definition-clause completion whose target takes parameters must insert those
 * parameters as editable placeholders (`name(a, b)`, tabbable) instead of an empty `()` - the empty
 * form creates a call at an arity nothing defines, and every code-intelligence feature goes dark on
 * it. Zero-parameter targets are unaffected: they still get a bare `()`.
 *
 * Covers every site that attaches [CallDefinitionClause] (this insert handler): remote/BEAM qualified completion and
 * `defdelegate` from [org.elixir_lang.code_insight.completion.qualifiedLookupElements], and each form unqualified
 * completion offers through [org.elixir_lang.code_insight.completion.unqualifiedLookupElements].
 */
class CallDefinitionClauseTest : ExpanderSettingTestCase() {

    /* Zero-arity targets: unaffected by this change. */

    fun testZeroArityLocalCallStillInsertsBareParentheses() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def zero, do: :ok

                  def run do
                    ze<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected a bare `zero()`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("zero()")
        )
    }

    /* Source call-definition clause, local unqualified (Variants.executeOnCallDefinitionClause). */

    fun testMultiArityLocalCallInsertsParameterPlaceholders() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def add(augend, addend), do: augend + addend

                  def run do
                    ad<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `add(augend, addend)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("add(augend, addend)")
        )
    }

    /**
     * The inserted parameters must be a genuine live template - selectable and tabbable, per the
     * issue's own words - not literal text that merely looks right. Checked through the platform's own
     * [com.intellij.codeInsight.template.impl.TemplateState], the reliable way to observe this
     * headlessly: a finished or absent state would mean literal text, not a running template.
     *
     * Driving the session with simulated keystrokes ([org.elixir_lang.code_insight.completeCandidateAtCaret]'s
     * own `myFixture.type`) was tried and dropped - replacement across a `Tab` was unreliable in this
     * harness for reasons that did not point at the production code (the segment advances correctly per
     * [com.intellij.codeInsight.template.impl.TemplateState.getCurrentVariableNumber], only the typed
     * text's landing was inconsistent), so this test stops at what it can assert without flaking.
     */
    fun testInsertedParametersAreLiveTemplatePlaceholders() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)

        myFixture.configureByText(
            "template_test.ex",
            """
                defmodule Test do
                  def add(augend, addend), do: augend + addend

                  def run do
                    ad<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        val state = TemplateManagerImpl.getTemplateState(myFixture.editor)
        assertNotNull("Expected a live template session for the inserted parameters", state)
        assertFalse("Template should still be running, stopped at the first parameter", state!!.isFinished)
        assertEquals("Expected to start at the first parameter", 0, state.currentVariableNumber)
    }

    /**
     * A default-valued parameter (`name \\ default`) must insert as the bare `name` - the head's own
     * `\\` default-value operation is only legal syntax in a definition head, and its raw text (what
     * [org.elixir_lang.code_insight.Signature] keeps unstripped for the Parameter Info hint) is an
     * invalid call-site expression if inserted verbatim.
     */
    fun testLocalCallWithDefaultValuedParameterStripsDefaultOnInsert() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def greet(name \\ "World"), do: name

                  def run do
                    gre<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `greet(name)`, not the raw default-value text; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("greet(name)")
        )
    }

    /* defdelegate, local unqualified (Variants.executeOnDelegation). */

    fun testLocalDelegateInsertsParameterPlaceholders() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  defdelegate double(x), to: SomeModule

                  def run do
                    dou<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `double(x)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("double(x)")
        )
    }

    fun testLocalDelegateWithDefaultValuedParameterStripsDefaultOnInsert() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  defdelegate values(map \\ %{}), to: SomeModule

                  def run do
                    val<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `values(map)`, not the raw default-value text; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("values(map)")
        )
    }

    /**
     * A clause whose parameter is a pattern, with a comment in it, inserts the name Elixir records for that parameter,
     * `arg`, as `Code.fetch_docs` gives it, not the pattern's text.
     */
    fun testLocalClauseWithACommentInAParameterInsertsTheRecordedName() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def pair({a, # the first
                            b}), do: {a, b}

                  def run do
                    pai<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `pair(arg)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("    pair(arg)\n")
        )
    }

    fun testLocalZeroArityDelegateStillInsertsBareParentheses() {
        myFixture.configureByFiles("defdelegate.ex", "to.ex")

        myFixture.completeCandidateAtCaret("source")

        assertTrue(
            "Expected a bare `source()`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("source()")
        )
    }

    /* @callback/@macrocallback implementation scaffold, local (Variants.executeOnCallback). Mixes a
       typed parameter (`request :: term()`) with untyped ones, so the type annotation must be
       stripped down to the bare name. */

    fun testLocalCallbackInsertsParameterPlaceholdersStrippingTypeAnnotations() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule WithCallback do
                  @callback handle_call(request :: term(), from, state) :: term()

                  def run do
                    han<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `handle_call(request, from, state)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("handle_call(request, from, state)")
        )
    }

    /* EEx.function_from_file/string, local (Variants.executeOnEExFunctionFrom). The parameter names
       come from the macro's own `[:a, :b]` argument-name list, not from any PSI head. */

    fun testLocalEExFunctionFromInsertsDeclaredArgumentNamesAsPlaceholders() {
        myFixture.configureByFiles("eex_function.ex", "eex.ex")

        myFixture.completeCandidateAtCaret("function_from_file_sample")

        assertTrue(
            "Expected `function_from_file_sample(a, b)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("function_from_file_sample(a, b)")
        )
    }

    fun testLocalEExFunctionFromInsertsQuotedArgumentNamesWithoutTheirQuotes() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule EEx do
                  defmacro function_from_string(kind, name, source, args \\ [], options \\ []) do
                    quote do
                      unquote(kind)
                      unquote(name)
                    end
                  end
                end

                defmodule Test do
                  require EEx

                  EEx.function_from_string(:def, :quoted_sample, "<%= a %><%= b %>", [:"a", :"b"])

                  def run do
                    quoted_sa<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `quoted_sample(a, b)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("quoted_sample(a, b)")
        )
    }

    /** Elixir records an underscored name without its underscore, as it does a variable's. */
    fun testLocalEExFunctionFromInsertsAnUnderscoredArgumentNameAsElixirRecordsIt() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule EEx do
                  defmacro function_from_string(kind, name, source, args \\ [], options \\ []) do
                    quote do
                      unquote(kind)
                      unquote(name)
                    end
                  end
                end

                defmodule Test do
                  require EEx

                  EEx.function_from_string(:def, :underscored_sample, "<%= b %>", [:_a, :b])

                  def run do
                    underscored_sa<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `underscored_sample(a, b)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("underscored_sample(a, b)")
        )
    }

    fun testLocalEExFunctionFromKeepsASlotForAnArgumentWhoseNameIsUnknown() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule EEx do
                  defmacro function_from_string(kind, name, source, args \\ [], options \\ []) do
                    quote do
                      unquote(kind)
                      unquote(name)
                    end
                  end
                end

                defmodule Test do
                  require EEx

                  EEx.function_from_string(:def, :unknown_sample, "<%= b %>", [:"a#{1}", :b])

                  def run do
                    unknown_sa<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `unknown_sample(arg, b)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("unknown_sample(arg, b)")
        )
    }

    /** `[:a | []]` is the list `[:a]`, so the binding is named `a`. */
    fun testLocalEExFunctionFromWithALiteralTailNamesItsBinding() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule EEx do
                  defmacro function_from_string(kind, name, source, args \\ [], options \\ []) do
                    quote do
                      unquote(kind)
                      unquote(name)
                    end
                  end
                end

                defmodule Test do
                  require EEx

                  EEx.function_from_string(:def, :tail_sample, "<%= a %>", [:a | []])

                  def run do
                    tail_sa<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `tail_sample(a)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("tail_sample(a)")
        )
    }

    /** A tail known only once evaluated leaves the arity open, and the bindings before it are named. */
    fun testLocalEExFunctionFromWithAnOpenTailNamesTheBindingsBeforeIt() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule EEx do
                  defmacro function_from_string(kind, name, source, args \\ [], options \\ []) do
                    quote do
                      unquote(kind)
                      unquote(name)
                    end
                  end
                end

                defmodule Test do
                  require EEx

                  rest = [:b]

                  EEx.function_from_string(:def, :open_sample, "<%= a %>", [:a | rest])

                  def run do
                    open_sa<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `open_sample(a)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("open_sample(a)")
        )
    }

    /* defexception's exception/1 and message/1 hooks, local (Variants.executeOnException), with the parameter names
       Elixir's own heads give them, as the completion renderer's tail text shows. */

    fun testLocalExceptionHookInsertsFixedParameterName() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule MyException do
                  defexception [:message]

                  def extra do
                    exc<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `exception(msg)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("exception(msg)")
        )
    }

    fun testLocalExceptionMessageHookInsertsFixedParameterName() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule MyException do
                  defexception [:message]

                  def extra do
                    mes<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `message(exception)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("message(exception)")
        )
    }

    /** `defexception @fields` takes the fields the attribute holds, so `exception/1` takes the message. */
    fun testLocalExceptionHookWithFieldsFromAnAttributeInsertsItsParameterName() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule MyException do
                  @fields [:message]

                  defexception @fields

                  def extra do
                    exc<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `exception(msg)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("exception(msg)")
        )
    }

    /* Mix.Generator's embed_template/embed_text, local (Variants.executeOnMixGeneratorEmbed).
       embed_template takes `assigns`; embed_text takes nothing, so it stays a bare `()`. */

    fun testLocalEmbedTemplateInsertsAssignsPlaceholder() {
        myFixture.configureByFiles("mix_generator_embed_template_usage.ex", "mix_generator.ex")

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected `log_template(assigns)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("log_template(assigns)")
        )
    }

    fun testLocalEmbedTextStillInsertsBareParentheses() {
        myFixture.configureByFiles("mix_generator_embed.ex", "mix_generator.ex")

        myFixture.completeCandidateAtCaret("error_text")

        assertTrue(
            "Expected a bare `error_text()`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("error_text()")
        )
    }

    /** In a `quote`, `hel|` offers the `helper/1` the same quote defines and inserts its parameter. */
    fun testLocalCallOfAFunctionTheSameQuoteDefinesInsertsItsParameter() = assertSameQuoteInsertion()

    fun testLocalCallOfAFunctionTheSameQuoteDefinesInsertsItsParameterWithTheExpanderOn() =
        withTheExpanderOn(::assertSameQuoteInsertion)

    private fun assertSameQuoteInsertion() {
        val text = { use: String ->
            """
                defmodule Provider do
                  defmacro __using__(_) do
                    quote do
                      def helper(value), do: value

                      def run, do: $use
                    end
                  end
                end

                defmodule User do
                  use Provider
                end
            """.trimIndent()
        }
        myFixture.configureByText("provider.ex", text("hel<caret>"))

        myFixture.completeSoleCandidateAtCaret()

        assertEquals(text("helper(value)"), myFixture.file.text)
    }

    /* Remote/BEAM qualified completion - the first pre-existing attachment site. Reuses the fixture
       [testPrefersBareFunctionHeadSignature] already pins for presentation. */

    fun testRemoteQualifiedCallInsertsParameterPlaceholders() {
        myFixture.configureByFiles("bare_head_preferred_usage.ex", "bare_head_preferred_declaration.ex")

        myFixture.completeCandidateAtCaret("map_every")

        assertTrue(
            "Expected `map_every(enumerable, nth, fun)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("map_every(enumerable, nth, fun)")
        )
    }

    /* A capture `&name/arity` must never gain parentheses - it names a function, it does not call
       one. [org.elixir_lang.reference.CaptureNameArityCompletionTest.testSoleCandidateAutoInserts]
       is the primary guard, but it only exercises a zero-arity target, which never reaches the
       placeholder path either way. This drives a nonzero-arity target through the same capture
       completion, so a regression that reattaches this handler there would show up as
       `&combine(a, b)/2` instead of the bare name. */

    fun testCaptureOfMultiArityFunctionStaysBare() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def combine(a, b), do: a + b

                  def run do
                    &com<caret>/2
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()

        assertTrue(
            "Expected a bare `&combine/2`, no parameters; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("&combine/2")
        )
    }

    /* Two parameters sharing a name (`_` is the common Elixir idiom for "ignored") must still be two
       independent tab stops. The live-template engine mirrors same-named variables - typing into one
       silently overwrites the other - unless each tab stop's internal identity is kept distinct from
       its displayed default text. Checked through the template's own segment count/text rather than
       simulated keystrokes, for the same flakiness reasons documented on
       [testInsertedParametersAreLiveTemplatePlaceholders]. */

    fun testDuplicateParameterNamesGetIndependentTabStops() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)

        myFixture.configureByText(
            "duplicate_parameter_names_test.ex",
            """
                defmodule Test do
                  def area(_, _), do: 0

                  def run do
                    are<caret>
                  end
                end
            """.trimIndent()
        )

        myFixture.completeSoleCandidateAtCaret()
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        val state = TemplateManagerImpl.getTemplateState(myFixture.editor)
        assertNotNull("Expected a live template session for the inserted parameters", state)
        assertEquals(
            "Expected two independent tab stops even though both parameters are named `_`",
            2,
            state!!.template.variableCount
        )
        assertTrue(
            "Expected `area(_, _)`; got:\n${myFixture.file.text}",
            myFixture.file.text.contains("area(_, _)")
        )
    }

    /* An `import` that brings in only some arities of a definition with defaults. */

    fun testImportOnlyLowerArityDropsDefault() =
        assertImportedInsertion(
            "def snoc(q, x \\\\ nil), do: {q, x}",
            "only: [snoc: 1]",
            "sno",
            "snoc(q)"
        )

    fun testImportOnlyMiddleArityDropsLastDefault() =
        assertImportedInsertion(
            "def fill(a \\\\ 1, b \\\\ 2, c), do: {a, b, c}",
            "only: [fill: 2]",
            "fil",
            "fill(a, c)"
        )

    fun testImportOnlyZeroArityDropsEveryDefault() =
        assertImportedInsertion(
            "def snoc(q \\\\ [], x \\\\ nil), do: {q, x}",
            "only: [snoc: 0]",
            "sno",
            "snoc()"
        )

    fun testImportExceptFullArityDropsDefault() =
        assertImportedInsertion(
            "def snoc(q, x \\\\ nil), do: {q, x}",
            "except: [snoc: 2]",
            "sno",
            "snoc(q)"
        )

    fun testImportOnlyLowerArityOfBodilessHeadDropsDefault() =
        assertImportedInsertion(
            """
            def snoc(a \\ nil, b \\ nil)
            def snoc(a, b) when is_nil(a), do: {a, b}
            def snoc(a, b), do: {a, b}
            """.trimIndent(),
            "only: [snoc: 1]",
            "sno",
            "snoc(a)"
        )

    fun testImportOnlyLowerArityOfMacroDropsDefault() =
        assertImportedInsertion(
            "defmacro snoc(q, x \\\\ nil), do: quote(do: {unquote(q), unquote(x)})",
            "only: [snoc: 1]",
            "sno",
            "snoc(q)"
        )

    fun testImportOnlyLowerArityOfDelegateDropsDefault() =
        assertImportedInsertion(
            "defdelegate snoc(q, x \\\\ nil), to: Target",
            "only: [snoc: 1]",
            "sno",
            "snoc(q)"
        )

    fun testImportOnlySeveralLowerAritiesInsertsHighest() =
        assertImportedInsertion(
            "def fill(a \\\\ 1, b \\\\ 2, c), do: {a, b, c}",
            "only: [fill: 1, fill: 2]",
            "fil",
            "fill(a, c)"
        )

    fun testImportWholeOfDelegateInsertsFullHead() =
        assertImportedInsertion(
            "defdelegate snoc(q, x \\\\ nil), to: Target",
            null,
            "sno",
            "snoc(q, x)"
        )

    fun testFunctionImportNarrowsModuleImport() {
        val text = { use: String ->
            listOf(
                "defmodule Imported do",
                "  def snoc(q, x \\\\ nil), do: {q, x}",
                "end",
                "",
                "defmodule Caller do",
                "  import Imported",
                "",
                "  def run do",
                "    import Imported, only: [snoc: 1]",
                "",
                "    $use",
                "  end",
                "end"
            ).joinToString("\n")
        }

        myFixture.configureByText("imported_defaults.ex", text("sno<caret>"))

        myFixture.completeSoleCandidateAtCaret()

        assertEquals(text("snoc(q)"), myFixture.file.text)
    }

    fun testImportWholeInsertsFullHead() =
        assertImportedInsertion(
            "def snoc(q, x \\\\ nil), do: {q, x}",
            null,
            "sno",
            "snoc(q, x)"
        )

    private fun assertImportedInsertion(definition: String, options: String?, prefix: String, inserted: String) {
        val import = listOfNotNull("import Imported", options).joinToString(", ")
        val text = { use: String ->
            listOf(
                "defmodule Imported do",
                definition.prependIndent("  "),
                "end",
                "",
                "defmodule Caller do",
                "  $import",
                "",
                "  def run do",
                "    $use",
                "  end",
                "end"
            ).joinToString("\n")
        }

        myFixture.configureByText("imported_defaults.ex", text("$prefix<caret>"))

        myFixture.completeSoleCandidateAtCaret()

        assertEquals(text(inserted), myFixture.file.text)
    }

    /* A space after the name starts the call's arguments only where the call goes on past the name. */

    fun testANameBeforeASpaceThatStartsNoArgumentsGetsItsParentheses() = assertInsertions(BEFORE_A_SPACE)

    fun testANameBeforeASpaceThatStartsNoArgumentsGetsItsParenthesesWithTheExpanderOn() =
        withTheExpanderOn { assertInsertions(BEFORE_A_SPACE) }

    fun testANameBeforeItsArgumentsIsInsertedAlone() = assertInsertions(BEFORE_ARGUMENTS)

    fun testANameBeforeItsArgumentsIsInsertedAloneWithTheExpanderOn() =
        withTheExpanderOn { assertInsertions(BEFORE_ARGUMENTS) }

    fun testANameBeforeASignedBracketIsInsertedAloneFrom117() = assertBeforeASignedBracket("1.17.0", "add -[x]")

    fun testANameBeforeASignedBracketIsInsertedAloneFrom117WithTheExpanderOn() =
        withTheExpanderOn { assertBeforeASignedBracket("1.17.0", "add -[x]") }

    /** Until 1.16 the `-` in `add -[x]` is an operator. */
    fun testANameBeforeASignedBracketGetsItsParenthesesUntil117() =
        assertBeforeASignedBracket("1.16.3", "add(augend, addend) -[x]")

    fun testANameBeforeASignedBracketGetsItsParenthesesUntil117WithTheExpanderOn() =
        withTheExpanderOn { assertBeforeASignedBracket("1.16.3", "add(augend, addend) -[x]") }

    private fun assertBeforeASignedBracket(version: String, inserted: String) =
        atLanguageLevel(project, version) { assertInsertions(listOf("ad<caret> -[x]" to inserted)) }

    /* A call a pipe gives its first argument is written without that parameter. */

    fun testAPipedCallIsInsertedWithoutThePipedParameter() = assertInsertions(PIPED)

    fun testAPipedCallIsInsertedWithoutThePipedParameterWithTheExpanderOn() =
        withTheExpanderOn { assertInsertions(PIPED) }

    fun testACallNoPipeGivesItsFirstArgumentKeepsEveryParameter() = assertInsertions(NOT_PIPED)

    fun testACallNoPipeGivesItsFirstArgumentKeepsEveryParameterWithTheExpanderOn() =
        withTheExpanderOn { assertInsertions(NOT_PIPED) }

    fun testAPipedCallStartsAtItsSecondParameter() = assertPipedPlaceholder()

    fun testAPipedCallStartsAtItsSecondParameterWithTheExpanderOn() = withTheExpanderOn(::assertPipedPlaceholder)

    fun testAPipedCallOfOneParameterLeavesTheCaretInItsParentheses() = assertCaretInEmptyParentheses()

    fun testAPipedCallOfOneParameterLeavesTheCaretInItsParenthesesWithTheExpanderOn() =
        withTheExpanderOn(::assertCaretInEmptyParentheses)

    private fun assertPipedPlaceholder() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)

        choose("[1] |> ad<caret>", "add")
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEquals("addend", myFixture.editor.selectionModel.selectedText)
    }

    private fun assertCaretInEmptyParentheses() {
        assertEquals("[1] |> wrap()", choose("[1] |> wra<caret>", "wrap"))
        assertEquals("[1] |> wrap(".length, myFixture.caretOffset - statementStart())
    }

    /** Each statement of [rows], a name typed at its `<caret>`, is the one it is paired with once the name is chosen. */
    private fun assertInsertions(rows: List<Pair<String, String>>) =
        assertEquals(
            rows.joinToString("\n") { (typed, inserted) -> "$typed => $inserted" },
            rows.joinToString("\n") { (typed, _) ->
                val prefix = Regex("(\\w+)<caret>").find(typed)!!.groupValues[1]

                "$typed => ${choose(typed, NAMES.first { it.startsWith(prefix) })}"
            },
        )

    /** [statement] in a function's body once the item named [name] is chosen at its `<caret>`. */
    private fun choose(statement: String, name: String): String {
        myFixture.configureByText("shop.ex", "$BEFORE_STATEMENT$statement$AFTER_STATEMENT")
        myFixture.chooseItem(null, name)
        val text = myFixture.editor.document.text

        return text.substring(statementStart(), text.length - AFTER_STATEMENT.length)
    }

    private fun statementStart(): Int = BEFORE_STATEMENT.length

    override fun getTestDataPath(): String =
        "testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause"

    private companion object {
        /** The functions the rows choose from. */
        val NAMES = listOf("add", "wrap", "zero", "greet", "plus")

        const val BEFORE_STATEMENT = "defmodule Shop.Math do\n" +
            "  def add(augend, addend), do: augend + addend\nend\n\n" +
            "defmodule Shop.Sums do\n" +
            "  def plus(left, right), do: left + right\nend\n\n" +
            "defmodule Shop do\n" +
            "  import Shop.Sums\n\n" +
            "  def add(augend, addend), do: augend + addend\n" +
            "  def wrap(item), do: [item]\n" +
            "  def zero, do: 0\n" +
            "  def greet(name, greeting \\\\ \"Hi\"), do: {name, greeting}\n\n" +
            "  def run(x, y) do\n    "
        const val AFTER_STATEMENT = "\n  end\nend\n"

        val BEFORE_A_SPACE = listOf(
            "ad<caret> |> bar()" to "add(augend, addend) |> bar()",
            "ad<caret> / y" to "add(augend, addend) / y",
            "ad<caret> - 1" to "add(augend, addend) - 1",
            "{ ad<caret> }" to "{ add(augend, addend) }",
            "[ ad<caret> , y]" to "[ add(augend, addend) , y]",
            "fn _ -> ad<caret> end" to "fn _ -> add(augend, addend) end",
            "if ad<caret> do\n      y\n    end" to "if add(augend, addend) do\n      y\n    end",
            "ad<caret> # note" to "add(augend, addend) # note",
            "ad<caret> " to "add(augend, addend) ",
            "{ Shop.Math.ad<caret> }" to "{ Shop.Math.add(augend, addend) }",
            "{ ze<caret> }" to "{ zero() }",
        )

        val BEFORE_ARGUMENTS = listOf(
            "ad<caret> x" to "add x",
            "ad<caret> -1" to "add -1",
            "ad<caret> [x]" to "add [x]",
            "ad<caret> do\n      y\n    end" to "add do\n      y\n    end",
            "Shop.Math.ad<caret> x, y" to "Shop.Math.add x, y",
            "ad<caret>(x, y)" to "add(x, y)",
        )

        val PIPED = listOf(
            "[1] |> ad<caret>" to "[1] |> add(addend)",
            "[1] |> plu<caret>" to "[1] |> plus(right)",
            "[1] |> Shop.Math.ad<caret>" to "[1] |> Shop.Math.add(addend)",
            "x\n    |> ad<caret>" to "x\n    |> add(addend)",
            "x |> ad<caret> |> bar()" to "x |> add(addend) |> bar()",
            "x |> wra<caret>" to "x |> wrap()",
            "x |> ze<caret>" to "x |> zero()",
            "x |> gre<caret>" to "x |> greet(greeting)",
            "foo(y |> ad<caret>)" to "foo(y |> add(addend))",
        )

        val NOT_PIPED = listOf(
            "x |> foo(ad<caret>)" to "x |> foo(add(augend, addend))",
            "ad<caret> |> foo()" to "add(augend, addend) |> foo()",
            "x |> (ad<caret>).()" to "x |> (add(augend, addend)).()",
        )
    }
}
