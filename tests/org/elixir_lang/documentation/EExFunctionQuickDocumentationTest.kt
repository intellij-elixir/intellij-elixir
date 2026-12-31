package org.elixir_lang.documentation

import org.elixir_lang.expander.LegSdk

/** An EEx `function_from_*` declares a function, and the `@doc` written above it documents that function. */
class EExFunctionQuickDocumentationTest : QuickDocumentationTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/psi/callable_declaration"

    fun testAnEExFunctionShowsTheDocWrittenAboveIt() {
        myFixture.copyFileToProject("eex.ex")
        myFixture.configureByText(
            "render.ex",
            """
            defmodule Views do
              require EEx

              @doc "Renders the page."
              EEx.function_from_string(:def, :render, "<%= @a %>", [:assigns])

              def page(assigns), do: ren<caret>der(assigns)
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Renders the page.") == true)
    }

    /** The `@doc` above an EEx function is that function's, so the definition after it has none. */
    fun testTheDocAboveAnEExFunctionIsNotTheNextDefinitions() {
        myFixture.copyFileToProject("eex.ex")
        val documentation = quickDocumentationIn(
            "render.ex",
            """
            defmodule Views do
              require EEx

              @doc "Renders the page."
              EEx.function_from_string(:def, :render, "<%= @a %>", [:assigns])

              def other(assigns), do: assigns

              def page(assigns), do: oth<caret>er(assigns)
            end
            """.trimIndent()
        )

        assertFalse("Expected no @doc, got: $documentation", "Renders the page." in documentation)
    }

    /** An `args` element that is not a literal atom still counts as a parameter, so the function keeps its `@doc`. */
    fun testAnEExFunctionWithANonLiteralArgumentShowsItsDoc() {
        myFixture.copyFileToProject("eex.ex")
        myFixture.configureByText(
            "render.ex",
            """
            defmodule Views do
              require EEx

              @extra :extra

              @doc "Renders the page."
              EEx.function_from_string(:def, :render, "<%= @a %>", [:assigns, @extra])

              def page(assigns), do: ren<caret>der(assigns, nil)
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Renders the page.") == true)
        assertTrue("Expected the signature at the list's size, got: $documentation", documentation?.contains("render(assigns, extra)") == true)
    }

    fun testAnEExFunctionFromAFileShowsTheDocWrittenAboveIt() {
        myFixture.copyFileToProject("eex.ex")
        val documentation = quickDocumentationIn(
            "render.ex",
            """
            defmodule Views do
              require EEx

              @doc "Renders the page from a file."
              EEx.function_from_file(:def, :render, "page.eex", [:assigns])

              def page(assigns), do: ren<caret>der(assigns)
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Renders the page from a file." in documentation)
        assertTrue("Expected the signature, got: $documentation", "render(assigns)" in documentation)
    }

    /** `embed_text(:page, ...)` defines `page_text/0`. */
    fun testAnEmbeddedTextShowsTheDocWrittenAboveItWithNoArgument() {
        myFixture.copyFileToProject("mix_generator.ex")
        val documentation = quickDocumentationIn(
            "page.ex",
            """
            defmodule Views do
              require Mix.Generator

              @doc "Embeds the text."
              Mix.Generator.embed_text(:page, "text")

              def show, do: page_te<caret>xt()
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Embeds the text." in documentation)
        assertTrue("Expected the signature, got: $documentation", "page_text()" in documentation)
    }

    /** Bindings held by a variable have no known arity, so the head claims none. */
    fun testAnEExFunctionWhoseArgumentsAreNotAListShowsNoArity() {
        myFixture.copyFileToProject("eex.ex")
        val documentation = quickDocumentationIn(
            "render.ex",
            """
            defmodule Views do
              require EEx

              args = [:assigns]

              @doc "Renders the page."
              EEx.function_from_string(:def, :render, "<%= @a %>", args)

              def page(assigns), do: ren<caret>der(assigns)
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Renders the page." in documentation)
        assertFalse("Expected no arity, got: $documentation", "render/" in documentation)
        assertFalse("Expected no empty parameter list, got: $documentation", "render()" in documentation)
        assertTrue("Expected the name, got: $documentation", "render" in documentation)
    }

    /** With no known arity, the function's name still tells its `@spec` from another's. */
    fun testAnEExFunctionOfNoKnownArityShowsOnlyTheSpecThatNamesIt() {
        myFixture.copyFileToProject("eex.ex")
        val documentation = quickDocumentationIn(
            "render.ex",
            """
            defmodule Views do
              require EEx

              args = [:assigns]

              @doc "Renders the page."
              @spec page(map) :: binary
              @spec render(map) :: binary
              EEx.function_from_string(:def, :render, "<%= @a %>", args)

              def page(assigns), do: ren<caret>der(assigns)
            end
            """.trimIndent()
        )

        assertTrue("Expected the function's spec, got: $documentation", "@spec render(map) :: binary" in documentation)
        assertFalse("Expected no spec of another function, got: $documentation", "@spec page(" in documentation)
    }

    fun testAnEmbeddedTemplateShowsTheDocWrittenAboveIt() {
        myFixture.copyFileToProject("mix_generator.ex")
        myFixture.configureByText(
            "page.ex",
            """
            defmodule Views do
              require Mix.Generator

              @doc "Embeds the page."
              Mix.Generator.embed_template(:page, "<%= @a %>")

              def show(assigns), do: page_temp<caret>late(assigns)
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Embeds the page.") == true)
        assertTrue("Expected the signature, got: $documentation", documentation?.contains("page_template(assigns)") == true)
    }

    /** An EEx function with no `@doc` is documented as a `def` with none is: by its head and its module. */
    fun testAnEExFunctionWithNoDocShowsItsHeadAndModule() = assertShowsInViews(false, RENDER, CALLS_RENDER, "render(assigns)", "Views")

    fun testAnEExFunctionWithNoDocShowsItsHeadAndModuleWithTheExpanderOn() =
        assertShowsInViews(true, RENDER, CALLS_RENDER, "render(assigns)", "Views")

    fun testAnEExFunctionFromAFileWithNoDocShowsItsHeadAndModule() =
        assertShowsInViews(false, RENDER_FROM_FILE, CALLS_RENDER, "render(assigns)", "Views")

    fun testAnEExFunctionFromAFileWithNoDocShowsItsHeadAndModuleWithTheExpanderOn() =
        assertShowsInViews(true, RENDER_FROM_FILE, CALLS_RENDER, "render(assigns)", "Views")

    fun testARemoteUseOfAnEExFunctionWithNoDocShowsItsHeadAndModule() =
        assertShowsInViews(false, RENDER, "", "render(assigns)", "Views", after = CALLER)

    fun testARemoteUseOfAnEExFunctionWithNoDocShowsItsHeadAndModuleWithTheExpanderOn() =
        assertShowsInViews(true, RENDER, "", "render(assigns)", "Views", after = CALLER)

    fun testAnEmbedWithNoDocShowsItsHeadAndModule() = assertShowsInViews(false, EMBED_TEMPLATE, CALLS_TEMPLATE, "page_template(assigns)", "Views")

    fun testAnEmbedWithNoDocShowsItsHeadAndModuleWithTheExpanderOn() =
        assertShowsInViews(true, EMBED_TEMPLATE, CALLS_TEMPLATE, "page_template(assigns)", "Views")

    fun testAnEmbeddedTextWithNoDocShowsItsHeadAndModule() = assertShowsInViews(false, EMBED_TEXT, CALLS_TEXT, "page_text()", "Views")

    fun testAnEmbeddedTextWithNoDocShowsItsHeadAndModuleWithTheExpanderOn() =
        assertShowsInViews(true, EMBED_TEXT, CALLS_TEXT, "page_text()", "Views")

    /** Bindings an attribute holds are the function's parameters, as are those of an attribute tail. */
    fun testBindingsInAnAttributeAreShown() = assertShowsInViews(false, ATTRIBUTE_BINDINGS, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeAreShownWithTheExpanderOn() = assertShowsInViews(true, ATTRIBUTE_BINDINGS, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeAreShownWithADoc() =
        assertShowsInViews(false, "$DOC$ATTRIBUTE_BINDINGS", CALLS_PAGE, "render(q, x)", "Renders.")

    fun testBindingsInAnAttributeAreShownWithADocWithTheExpanderOn() =
        assertShowsInViews(true, "$DOC$ATTRIBUTE_BINDINGS", CALLS_PAGE, "render(q, x)", "Renders.")

    fun testBindingsInAnAttributeInParenthesesAreShown() =
        assertShowsInViews(false, ATTRIBUTE_BINDINGS_IN_PARENTHESES, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeInParenthesesAreShownWithTheExpanderOn() =
        assertShowsInViews(true, ATTRIBUTE_BINDINGS_IN_PARENTHESES, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeTailAreShown() = assertShowsInViews(false, ATTRIBUTE_TAIL, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeTailAreShownWithTheExpanderOn() = assertShowsInViews(true, ATTRIBUTE_TAIL, CALLS_PAGE, "render(q, x)")

    fun testBindingsInAnAttributeTailAreShownWithADoc() =
        assertShowsInViews(false, "$DOC$ATTRIBUTE_TAIL", CALLS_PAGE, "render(q, x)", "Renders.")

    fun testBindingsInAnAttributeTailAreShownWithADocWithTheExpanderOn() =
        assertShowsInViews(true, "$DOC$ATTRIBUTE_TAIL", CALLS_PAGE, "render(q, x)", "Renders.")

    /** The attribute is read where the call is written. */
    fun testAnAttributeSetAgainAfterTheCallKeepsTheBindingsBeforeIt() =
        assertShowsInViews(false, "$ATTRIBUTE_BINDINGS\n  @args [:y]", CALLS_PAGE, "render(q, x)")

    fun testAnAttributeSetAgainAfterTheCallKeepsTheBindingsBeforeItWithTheExpanderOn() =
        assertShowsInViews(true, "$ATTRIBUTE_BINDINGS\n  @args [:y]", CALLS_PAGE, "render(q, x)")

    /** A tail reading the attribute it is written in reads the value set before it. */
    fun testAnAttributeRebuiltFromItsValueShowsEveryBinding() =
        assertShowsInViews(false, "@args [:x]\n  @args [:q | @args]\n  $EEX_FROM_ARGS", CALLS_PAGE, "render(q, x)")

    fun testAnAttributeRebuiltFromItsValueShowsEveryBindingWithTheExpanderOn() =
        assertShowsInViews(true, "@args [:x]\n  @args [:q | @args]\n  $EEX_FROM_ARGS", CALLS_PAGE, "render(q, x)")

    /** With no write before it, a tail reading the attribute it is written in is not known, so adds no binding. */
    fun testAnAttributeRebuiltWithNoEarlierWriteCountsItsOwnBinding() =
        assertShowsInViews(false, "@args [:q | @args]\n  $EEX_FROM_ARGS", CALLS_PAGE, "render/1..")

    /** Elixir reads `nil` there, so with the expander on there is no list of bindings to define a function from. */
    fun testAnAttributeRebuiltWithNoEarlierWriteDefinesNothingWithTheExpanderOn() {
        useViewsMacros(true)
        val documentation = quickDocumentationIn("views.ex", views("@args [:q | @args]\n  $EEX_FROM_ARGS", CALLS_PAGE))

        assertFalse("Expected no parameters, got: $documentation", "render(" in documentation)
    }

    /** An accumulating attribute's value is every write, which the plugin does not gather, so no parameters are claimed. */
    fun testAnAccumulatingAttributeShowsNoParameters() = assertAnAccumulatingAttributeShowsNoParameters(false)

    fun testAnAccumulatingAttributeShowsNoParametersWithTheExpanderOn() = assertAnAccumulatingAttributeShowsNoParameters(true)

    private fun assertAnAccumulatingAttributeShowsNoParameters(expander: Boolean) {
        useViewsMacros(expander)
        val documentation = quickDocumentationIn(
            "views.ex",
            views(
                "Module.register_attribute(__MODULE__, :args, accumulate: true)\n  @args :q\n  $DOC$EEX_FROM_ARGS",
                CALLS_PAGE
            )
        )

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)
        assertFalse("Expected no parameters, got: $documentation", "render(" in documentation)
    }

    /**
     * The `use` in the quote registers the attribute, so reading it walks that `use` while the quote's EEx call is being
     * read. With the expander on, only that the lookup ends and names `render/2` is checked.
     */
    fun testBindingsInAnAttributeAUseRegistersAreShown() = assertUsedRegistrationShows(false, "persist: true", SET, "render(q, x)")

    fun testBindingsInAnAttributeAUseRegistersAreShownWithTheExpanderOn() {
        val documentation = usedRegistrationDocumentation(true, "persist: true", SET)

        assertTrue("Expected render/2, got: $documentation", Regex("""render\([^,()]+, [^,()]+\)""").containsMatchIn(documentation))
    }

    fun testAnAttributeAUseRegistersAsAccumulatingShowsNoParameters() =
        assertUsedRegistrationShows(false, "accumulate: true", ACCUMULATED, null)

    /** The expansion holds the attribute's value, whose last write comes first. */
    fun testAnAttributeAUseRegistersAsAccumulatingShowsItsParametersWithTheExpanderOn() =
        assertUsedRegistrationShows(true, "accumulate: true", ACCUMULATED, "render(x, q)")

    private fun assertUsedRegistrationShows(expander: Boolean, options: String, writes: String, expected: String?) {
        val documentation = usedRegistrationDocumentation(expander, options, writes)

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)

        if (expected == null) {
            assertFalse("Expected no binding names, got: $documentation", "render(q" in documentation || "render(x" in documentation)
        } else {
            assertTrue("Expected $expected, got: $documentation", expected in documentation)
        }
    }

    private fun usedRegistrationDocumentation(expander: Boolean, options: String, writes: String): String {
        useViewsMacros(expander)
        return quickDocumentationIn(
            "views.ex",
            """
            defmodule Registers do
              defmacro __using__(_) do
                quote do
                  Module.register_attribute(__MODULE__, :args, $options)
                end
              end
            end

            defmodule Embeds do
              defmacro __using__(_) do
                quote do
                  require EEx

                  use Registers

                  $writes
                  @doc "Renders."
                  EEx.function_from_string(:def, :render, "<%= q %><%= x %>", @args)
                end
              end
            end

            defmodule Views do
              use Embeds

              $CALLS_PAGE
            end
            """.trimIndent() + "\n"
        )
    }

    fun testAnEExFunctionWithDocFalseShowsTheLine() =
        assertShowsInViews(false, "@doc false\n  $RENDER", CALLS_RENDER, "render(assigns)", "Not part of the public API")

    fun testAnEExFunctionWithDocFalseShowsTheLineWithTheExpanderOn() =
        assertShowsInViews(true, "@doc false\n  $RENDER", CALLS_RENDER, "render(assigns)", "Not part of the public API")

    fun testAnEExFunctionWithOnlyADeprecationShowsIt() =
        assertShowsInViews(false, "@deprecated \"Use page/1.\"\n  $RENDER", CALLS_RENDER, "Use page/1.")

    fun testAnEExFunctionWithOnlyADeprecationShowsItWithTheExpanderOn() =
        assertShowsInViews(true, "@deprecated \"Use page/1.\"\n  $RENDER", CALLS_RENDER, "Use page/1.")

    fun testAnEExFunctionWithOnlyASpecShowsIt() =
        assertShowsInViews(false, "@spec render(map()) :: iodata()\n  $RENDER", CALLS_RENDER, "iodata()")

    fun testAnEExFunctionWithOnlyASpecShowsItWithTheExpanderOn() =
        assertShowsInViews(true, "@spec render(map()) :: iodata()\n  $RENDER", CALLS_RENDER, "iodata()")

    fun testALinkInAModulesOwnDocumentationToItsEExFunctionOpensIt() = assertALinkInAModulesOwnDocumentationToItsEExFunctionOpensIt(expander = false)

    fun testALinkInAModulesOwnDocumentationToItsEExFunctionOpensItWithTheExpanderOn() =
        assertALinkInAModulesOwnDocumentationToItsEExFunctionOpensIt(expander = true)

    private fun assertALinkInAModulesOwnDocumentationToItsEExFunctionOpensIt(expander: Boolean) {
        useViewsMacros(expander)
        myFixture.configureByText("views.ex", views("@moduledoc \"Views.\"\n\n  $RENDER", "", name = "Vi<caret>ews"))
        val followed = myFixture.followedLinkAtCaret(project, "psi_element://Views.render/1")

        assertTrue("Expected render/1's entry, got: $followed", followed?.contains("render(assigns)") == true)
    }

    /** Quick Documentation at the caret in [views] of [declaring] then [caller], followed by [after], contains each of [expected]. */
    private fun assertShowsInViews(expander: Boolean, declaring: String, caller: String, vararg expected: String, after: String = "") {
        useViewsMacros(expander)
        val documentation = quickDocumentationIn("views.ex", views(declaring, caller) + after)

        for (shown in expected) {
            assertTrue("Expected $shown, got: $documentation", shown in documentation)
        }
    }

    /** With the expander on, the SDK's `EEx` and `Mix.Generator`, else the stand-ins the walk reads by name. */
    private fun useViewsMacros(expander: Boolean) {
        if (expander) {
            expanderOn()
        } else {
            myFixture.copyFileToProject("eex.ex")
            myFixture.copyFileToProject("mix_generator.ex")
        }
    }

    private fun views(declaring: String, caller: String, name: String = "Views"): String =
        "defmodule $name do\n  require EEx\n  require Mix.Generator\n\n  $declaring\n\n  $caller\nend\n"

    private fun configureEExBesideADef(caller: String) {
        myFixture.copyFileToProject("eex.ex")
        myFixture.configureByText(
            "beside.ex",
            """
            defmodule Beside do
              require EEx

              @doc "Renders with one."
              EEx.function_from_string(:def, :render, "<%= @a %>", [:assigns])

              @doc "Renders with two."
              def render(assigns, extra), do: {assigns, extra}

              $caller
            end
            """.trimIndent()
        )
    }

    /** An EEx function is one arity of its name, listed beside a `def` of that name at another. */
    fun testACallListsAnEExFunctionBesideADefOfTheSameName() {
        configureEExBesideADef("def page(assigns), do: ren<caret>der(assigns)")

        assertBothArities(quickDocumentationAtCaret().orEmpty())
    }

    /** A call that lands on a `def` lists the EEx function beside it, as one that lands on the EEx function lists the `def`. */
    fun testACallToADefListsAnEExFunctionBesideIt() {
        configureEExBesideADef("def page(assigns), do: ren<caret>der(assigns, assigns)")

        assertBothArities(quickDocumentationAtCaret().orEmpty())
    }

    /** A function's docs are its own clauses': a macro call of the same shape beside it, with its own `@doc`, is not one. */
    fun testAFunctionsDocIsNotMergedWithASameShapedMacroCalls() {
        val documentation = quickDocumentationIn(
            "cached.ex",
            """
            defmodule Cached do
              @doc "The function's."
              def snoc(q), do: q

              @doc "The macro's."
              defcached snoc(q)

              def calls(q), do: sn<caret>oc(q)
            end
            """.trimIndent()
        )

        assertTrue("Expected the function's @doc, got: $documentation", "The function&#39;s." in documentation || "The function's." in documentation)
        assertFalse("Expected no macro @doc, got: $documentation", "The macro" in documentation)
    }

    fun testAnSdkEExFunctionShowsItsEntryAtALocalUseWithTheExpanderOn() = assertSdkEExEntry(local = "def calls(x), do: pa<caret>ge(x, x)")

    fun testAnSdkEExFunctionShowsItsEntryAtARemoteUseWithTheExpanderOn() = assertSdkEExEntry("def calls(x), do: Pages.pa<caret>ge(x, x)")

    fun testAnSdkEExFunctionShowsItsEntryAtAnApplyWithTheExpanderOn() = assertSdkEExEntry("def calls(x), do: apply(Pages, :pa<caret>ge, [x, x])")

    fun testAnSdkEExFunctionShowsItsEntryAtAnMfaWithTheExpanderOn() = assertSdkEExEntry("def calls(x), do: {{Pages, :pa<caret>ge, 2}, x}")

    /** Each arity the SDK's `EEx` makes of the name is its own entry, as Elixir lists each. */
    fun testAnSdkEExFunctionListsEachArityOfItsNameWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "pages.ex",
            """
            defmodule Pages do
              require EEx

              @doc "One."
              EEx.function_from_string(:def, :page, "<%= a %>", [:a])

              @doc "Two."
              EEx.function_from_string(:def, :page, "<%= a %><%= b %>", [:a, :b])

              def calls(x), do: pa<caret>ge(x, x)
            end
            """.trimIndent()
        )

        assertTrue("Expected page/1's entry, got: $documentation", "One." in documentation)
        assertTrue("Expected page/2's entry, got: $documentation", "Two." in documentation)
    }

    fun testAnSdkEExFunctionShowsItsEntryAtItsNameWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("pages.ex", sdkEExPages().replace(":page,", ":pa<caret>ge,"))

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)
        assertTrue("Expected the signature, got: $documentation", "page(a, b)" in documentation)
    }

    fun testTheDocAboveAnSdkEExFunctionIsNotTheNextDefinitionsWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "pages.ex",
            sdkEExPages(local = "def other(x), do: x\n\n  def calls(x), do: oth<caret>er(x)")
        )

        assertTrue("Expected other/1's entry, got: $documentation", "other(x)" in documentation)
        assertFalse("Expected no @doc, got: $documentation", "Renders." in documentation)
    }

    /** A name the SDK's `EEx` is given computed still names the function it makes, so the `@doc` above it is that function's. */
    fun testTheDocAboveAnSdkEExFunctionWithAComputedNameIsNotTheNextDefinitionsWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "pages.ex",
            """
            defmodule Pages do
              require EEx

              name = :page

              @doc "Renders."
              EEx.function_from_string(:def, name, "<%= a %>", [:a])

              def other(x), do: x

              def calls(x), do: oth<caret>er(x)
            end
            """.trimIndent()
        )

        assertTrue("Expected other/1's entry, got: $documentation", "other(x)" in documentation)
        assertFalse("Expected no @doc, got: $documentation", "Renders." in documentation)
    }

    /** Bindings the plugin cannot read as a list leave the signature Elixir records unknown, so none is shown, not an empty one. */
    fun testAnSdkEExFunctionWhoseBindingsAreNotAListShowsNoEmptyParameterListWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "pages.ex",
            """
            defmodule Pages do
              require EEx

              args = [:a, :b]

              @doc "Renders."
              EEx.function_from_string(:def, :page, "<%= a %><%= b %>", args)

              def calls(x), do: pa<caret>ge(x, x)
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)
        assertFalse("Expected no empty parameter list, got: $documentation", "page()" in documentation)
    }

    /**
     * With the expander, a call of a project's own `EEx.function_from_string` whose macro defines no function declares
     * nothing, so the `@doc` above it is the next definition's.
     */
    fun testTheDocAboveASourceEExMacroThatDefinesNothingIsTheNextDefinitionsWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("render.ex", sourceEExViews().replace("do: other(assigns)", "do: oth<caret>er(assigns)"))

        assertTrue("Expected the @doc on other/1, got: $documentation", "Renders the page." in documentation)
    }

    /** With the expander, the name a project's own `EEx.function_from_string` is given, whose macro defines no function, documents nothing. */
    fun testTheNameASourceEExMacroThatDefinesNothingIsGivenDocumentsNothingWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("render.ex", sourceEExViews().replace(":render,", ":ren<caret>der,"))

        assertFalse("Expected no @doc, got: $documentation", "Renders the page." in documentation)
    }

    /** A user's macro shaped like `EEx.function_from_string` declares what it injects, so the name its call writes is not titled as an EEx function. */
    fun testTheNameAMacroShapedLikeEExWritesIsNotTitledAsAnEExFunctionWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("mine.ex", myGenMine().replace(":mine,", ":mi<caret>ne,"))

        assertFalse("Expected no EEx title, got: $documentation", "mine(a, b)" in documentation)
    }

    /** The name a user's macro shaped like `EEx.function_from_string` writes is titled by the `def` its quote writes, only its name unquoted. */
    fun testTheNameAMacroShapedLikeEExWritesIsTitledByTheDefItsQuoteWritesWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("mine.ex", myGenMine().replace(":mine,", ":mi<caret>ne,"))

        assertTrue("Expected the quoted head's title, got: $documentation", "mine(a)" in documentation)
    }

    /** A use of the function a user's macro shaped like `EEx.function_from_string` defines is titled by the `def` its quote writes. */
    fun testAUseOfTheFunctionAMacroShapedLikeEExDefinesIsTitledByTheDefItsQuoteWritesWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("mine.ex", myGenMine().replace("do: mine(a)", "do: mi<caret>ne(a)"))

        assertTrue("Expected the quoted head's title, got: $documentation", "mine(a)" in documentation)
        assertFalse("Expected no stub, got: $documentation", "mine(arg1)" in documentation)
    }

    /** A `def unquote(name)(x)` a macro's quote writes titles the function it defines with its parameters. */
    fun testADefAQuoteWritesWithOnlyItsNameUnquotedIsTitledByItsHeadWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("named.ex", named("def unquote(name)(x), do: x"))

        assertTrue("Expected the quoted head's title, got: $documentation", "hello(x)" in documentation)
        assertFalse("Expected no stub, got: $documentation", "hello(arg1)" in documentation)
    }

    /** A `def` a macro's quote writes with an `unquote` among its parameters is titled by the names Elixir stored for it. */
    fun testADefAQuoteWritesWithAnUnquotedParameterIsTitledByItsNamesWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("named.ex", named("def unquote(name)(unquote(Macro.var(:x, nil))), do: :ok"))

        assertTrue("Expected its names, got: $documentation", "hello(x)" in documentation)
    }

    /** With the expander, a call of the SDK's `EEx.function_from_string` whose name is computed documents the function it defines. */
    fun testACallOfAnSdkEExFunctionWithAComputedNameShowsItsDocWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "pages.ex",
            """
            defmodule Pages do
              require EEx

              name = :page

              @doc "Renders."
              EEx.function_from_string(:def, name, "<%= a %>", [:a])

              def calls(x), do: pa<caret>ge(x)
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)
    }

    /** A user's macro shaped like `EEx.function_from_string` that injects a `def` keeps the `@doc` above its call from the next definition. */
    fun testTheDocAboveAMacroShapedLikeEExThatInjectsADefIsNotTheNextDefinitionsWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn("mine.ex", myGenMine().replace("do: other(a)", "do: oth<caret>er(a)"))

        assertTrue("Expected other/1's entry, got: $documentation", "other(a)" in documentation)
        assertFalse("Expected no @doc on other/1, got: $documentation", "Mine." in documentation)
    }

    /**
     * A user's macro shaped like `EEx.function_from_string` is not listed as an EEx function beside the module's other
     * arities: its `def` is `mine/1`, which has the `@doc` above the macro's call, as Elixir gives it, and `mine/3` has
     * its own.
     */
    fun testAMacroShapedLikeEExIsNotListedBesideTheOtherAritiesWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "mine.ex",
            myGenMine().replace(
                "def calls(a), do: mine(a)",
                "@doc \"Three.\"\n  def mine(a, b, c), do: {a, b, c}\n\n  def calls(a), do: mi<caret>ne(a, a, a)"
            )
        )

        assertTrue("Expected mine/3's @doc, got: $documentation", "Three." in anchoredEntry(documentation, "arity-3"))
        assertTrue("Expected mine/1 to keep the macro call's @doc, got: $documentation", "Mine." in anchoredEntry(documentation, "arity-1"))
        assertFalse("Expected mine/3 without the macro call's @doc, got: $documentation", "Mine." in anchoredEntry(documentation, "arity-3"))
    }

    /** Without the expander the walk declares the SDK `EEx`'s function too. */
    fun testAnSdkEExFunctionShowsItsEntryFromTheWalk() {
        LegSdk.heldUntil(module, testRootDisposable)
        myFixture.configureByText("pages.ex", sdkEExPages(local = "def calls(x), do: pa<caret>ge(x, x)"))
        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Renders.") == true)
        assertTrue("Expected the signature, got: $documentation", documentation?.contains("page(a, b)") == true)
    }

    fun testAnSdkEmbedShowsItsEntryWithTheExpanderOn() {
        val documentation = documentationWithTheExpanderOn(
            "embeds.ex",
            """
            defmodule Embeds do
              require Mix.Generator

              @doc "Embedded."
              Mix.Generator.embed_template(:page, "<%= @a %>")

              def calls(x), do: page_temp<caret>late(x)
            end
            """.trimIndent()
        )

        assertTrue("Expected the @doc, got: $documentation", "Embedded." in documentation)
        assertTrue("Expected the signature, got: $documentation", "page_template(assigns)" in documentation)
    }

    /** Quick Documentation at the caret in [text], configured as [fileName], with the expander on. */
    private fun documentationWithTheExpanderOn(fileName: String, text: String): String {
        expanderOn()

        return quickDocumentationIn(fileName, text)
    }

    /**
     * With the expander, Quick Documentation at [caller] in another module or [local] in `Pages`, a use of `Pages.page/2` that the SDK's `EEx` makes, shows the
     * function's entry, its `@doc` and Elixir's signature, not `EEx.function_from_string`'s.
     */
    private fun assertSdkEExEntry(caller: String = "", local: String = "") {
        val documentation = documentationWithTheExpanderOn("pages.ex", sdkEExPages(caller, local))

        assertTrue("Expected the @doc, got: $documentation", "Renders." in documentation)
        assertTrue("Expected the signature, got: $documentation", "page(a, b)" in documentation)
        assertFalse("Expected none of EEx's own doc, got: $documentation", "function_from_string" in documentation)
    }

    /**
     * A project's own `EEx`, whose `function_from_string` expands to `nil`, then `Views`, which calls it under a `@doc`,
     * then defines `other/1` and `page/1`, which calls it.
     */
    private fun sourceEExViews(): String =
        """
        defmodule EEx do
          defmacro function_from_string(_kind, _name, _source, _args \\ [], _options \\ []), do: nil
        end

        defmodule Views do
          require EEx

          @doc "Renders the page."
          EEx.function_from_string(:def, :render, "<%= @a %>", [:assigns])

          def other(assigns), do: assigns

          def page(assigns), do: other(assigns)
        end
        """.trimIndent()

    /** `Mine`, whose `@doc` is above a call of `MyGen`'s macro shaped like `EEx.function_from_string`, which defines `mine/1` with a `def`. */
    private fun myGenMine(): String =
        """
        defmodule MyGen do
          defmacro function_from_string(kind, name, template, args, options) do
            quote do
              def unquote(name)(a), do: {unquote(kind), unquote(template), unquote(args), unquote(options), a}
            end
          end
        end

        defmodule Mine do
          require MyGen

          @doc "Mine."
          MyGen.function_from_string(:def, :mine, "x", [:a, :b], [])

          def other(a), do: a

          def calls(a), do: mine(a)
          def calls_other(a), do: other(a)
        end
        """.trimIndent()

    /** `Gen`, whose `named/1` macro quotes [clause], then `Named`, which calls `Gen.named(:hello)` and uses `hello/1`. */
    private fun named(clause: String): String =
        """
        defmodule Gen do
          defmacro named(name) do
            quote do
              $clause
            end
          end
        end

        defmodule Named do
          require Gen

          Gen.named(:hello)

          def calls(y), do: hel<caret>lo(y)
        end
        """.trimIndent()

    /** `Pages`, whose `page/2` the SDK's `EEx` makes and whose [local] uses it, then a module whose [caller] uses it. */
    private fun sdkEExPages(caller: String = "", local: String = ""): String =
        """
        defmodule Pages do
          require EEx

          @doc "Renders."
          EEx.function_from_string(:def, :page, "<%= a %><%= b %>", [:a, :b])

          $local
        end

        defmodule Caller do
          $caller
        end
        """.trimIndent()

    private companion object {
        const val RENDER = "EEx.function_from_string(:def, :render, \"<%= @a %>\", [:assigns])"
        const val RENDER_FROM_FILE = "EEx.function_from_file(:def, :render, \"page.eex\", [:assigns])"
        const val CALLS_RENDER = "def page(assigns), do: ren<caret>der(assigns)"
        const val EMBED_TEMPLATE = "Mix.Generator.embed_template(:page, \"<%= @a %>\")"
        const val CALLS_TEMPLATE = "def show(assigns), do: page_temp<caret>late(assigns)"
        const val EMBED_TEXT = "Mix.Generator.embed_text(:page, \"text\")"
        const val CALLS_TEXT = "def show, do: page_te<caret>xt()"
        const val CALLER = "\ndefmodule Caller do\n  def calls(a), do: Views.ren<caret>der(a)\nend\n"
        const val DOC = "@doc \"Renders.\"\n  "
        const val EEX_FROM_ARGS = "EEx.function_from_string(:def, :render, \"<%= q %><%= x %>\", @args)"
        const val SET = "@args [:q, :x]"
        const val ACCUMULATED = "@args :q; @args :x"
        const val ATTRIBUTE_BINDINGS = "@args [:q, :x]\n  $EEX_FROM_ARGS"
        const val ATTRIBUTE_BINDINGS_IN_PARENTHESES =
            "@args ([:q, :x])\n  EEx.function_from_string(:def, :render, \"<%= q %><%= x %>\", (@args))"
        const val ATTRIBUTE_TAIL = "@rest [:x]\n  EEx.function_from_string(:def, :render, \"<%= q %><%= x %>\", [:q | @rest])"
        const val CALLS_PAGE = "def page(a, b), do: ren<caret>der(a, b)"
    }
}
