package org.elixir_lang.documentation

import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR

/**
 * Quick Documentation heads each function with the signature Elixir records for it, then each `@spec`, then each
 * clause's head as written, with its keyword.
 */
class SignatureHeaderQuickDocumentationTest : QuickDocumentationTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/psi/callable_declaration"

    fun testTheSignatureThenTheSpecThenTheHead() =
        assertHeader(
            """
            defmodule Header.Socket do
              defstruct [:transport_pid]
            end

            defmodule Header do
              alias Header.Socket

              @doc "Connected."
              @spec connected?(Socket.t()) :: boolean
              def connected?(%Socket{transport_pid: pid}), do: pid != nil

              def calls(s), do: connec<caret>ted?(s)
            end
            """,
            "<i>module</i> <b>Header</b>",
            "connected?(socket)",
            "  @spec connected?(Socket.t()) :: boolean",
            "  def connected?(%Socket{transport_pid: pid})"
        )

    fun testNoSpecificationsSectionIsLeft() {
        val documentation = quickDocumentationIn(
            "sections.ex",
            """
            defmodule Sections do
              @spec add(integer, integer) :: integer
              def add(a, b), do: a + b

              def calls, do: ad<caret>d(1, 2)
            end
            """.trimIndent()
        )

        assertFalse("Expected no Specifications section, got: $documentation", "Specifications" in documentation)
    }

    fun testDefaultsAreKeptInTheSignature() =
        assertHeader(
            """
            defmodule Splits do
              def split(string, pattern \\ " ", options \\ []), do: {string, pattern, options}

              def calls(s), do: spl<caret>it(s)
            end
            """,
            "<i>module</i> <b>Splits</b>",
            """split(string, pattern \\ " ", options \\ [])""",
            """  def split(string, pattern \\ " ", options \\ [])"""
        )

    fun testEachClauseHeadUnderOneSignature() =
        assertHeader(
            """
            defmodule Clauses do
              def m4(a, b), do: {a, b}
              def m4(c, d), do: {c, d}

              def calls(x), do: m<caret>4(x, x)
            end
            """,
            "<i>module</i> <b>Clauses</b>",
            "m4(a, b)",
            "  def m4(a, b)",
            "  def m4(c, d)"
        )

    fun testAPrivateFunction() =
        assertHeader(
            """
            defmodule Private do
              defp p(%{} = m, [h | t]), do: {m, h, t}

              def calls(x), do: <caret>p(x, x)
            end
            """,
            "<i>module</i> <b>Private</b>",
            "p(m, list)",
            "  defp p(%{} = m, [h | t])"
        )

    fun testAMacro() =
        assertHeader(
            """
            defmodule Macros do
              defmacro twice(expression), do: {expression, expression}

              def calls(x), do: twi<caret>ce(x)
            end
            """,
            "<i>module</i> <b>Macros</b>",
            "twice(expression)",
            "  defmacro twice(expression)"
        )

    /** `Kernel`'s `defmacro first..last//step` (Elixir v1.20.4 `kernel.ex:4282`) is headed as it is written. */
    fun testARangeStepMacroIsHeadedAsItIsWritten() =
        assertRangeStepHeader("<i>module</i> <b>Kernel</b>", "first..last//step", "  defmacro first..last//step")

    /** "Run the expander" reads the leg's Elixir, which parses `first..last//step` only from 1.12, so before it no `..//`. */
    fun testARangeStepMacroIsHeadedAsItIsWrittenWithTheExpanderOn() = withTheExpanderOn {
        if (STEP_OPERATOR.isSufficient(legLevel())) {
            testARangeStepMacroIsHeadedAsItIsWritten()
        } else {
            assertRangeStepHeader()
        }
    }

    private fun assertRangeStepHeader(vararg lines: String) =
        assertHeader(
            """
            defmodule Kernel do
              @doc "Creates a range with a step."
              defmacro first..last/<caret>/step do
                {first, last, step}
              end
            end
            """,
            *lines
        )

    fun testAGuard() =
        assertHeader(
            """
            defmodule Guards do
              defguard is_pos(x) when x > 0

              def calls(x) when is_p<caret>os(x), do: x
            end
            """,
            "<i>module</i> <b>Guards</b>",
            "is_pos(x)",
            "  defguard is_pos(x) when x > 0"
        )

    fun testADelegation() {
        myFixture.addFileToProject("delegation_target.ex", "defmodule Delegated.Target do\n  def run(x, y), do: {x, y}\nend\n")

        assertHeader(
            """
            defmodule Delegated do
              @doc "Goes."
              defdelegate go(x, y \\ 1), to: Delegated.Target, as: :run

              def calls(x), do: g<caret>o(x)
            end
            """,
            "<i>module</i> <b>Delegated</b>",
            """go(x, y \\ 1)""",
            """  defdelegate go(x, y \\ 1)"""
        )
    }

    fun testAnEexFunctionIsHeadedByItsSignatureAlone() {
        myFixture.copyFileToProject("eex.ex")

        assertHeader(
            """
            defmodule Pages do
              require EEx

              @doc "Renders."
              EEx.function_from_string(:def, :page, "<%= a %><%= b %>", [:_a, :b])

              def calls(x), do: pa<caret>ge(x, x)
            end
            """,
            "<i>module</i> <b>Pages</b>",
            "page(a, b)"
        )
    }

    fun testAnEexFunctionIsHeadedByTheNamesOfALiteralTail() {
        myFixture.copyFileToProject("eex.ex")

        assertHeader(
            """
            defmodule Pages do
              require EEx

              @doc "Renders."
              EEx.function_from_string(:def, :page, "<%= a %><%= b %>", [:a | [:b]])

              def calls(x), do: pa<caret>ge(x, x)
            end
            """,
            "<i>module</i> <b>Pages</b>",
            "page(a, b)"
        )
    }

    /** A tail known only once evaluated leaves no signature to know: the name and the arities it may have stand in. */
    fun testAnEexFunctionWithAnOpenTailIsHeadedByItsNameAndArities() {
        myFixture.copyFileToProject("eex.ex")

        assertHeader(
            """
            defmodule Pages do
              require EEx

              @doc "Renders."
              EEx.function_from_string(:def, :page, "<%= a %>", [:a | @rest])

              def calls(x), do: pa<caret>ge(x)
            end
            """,
            "<i>module</i> <b>Pages</b>",
            "page/1.."
        )
    }

    fun testAnEmbedIsHeadedByItsSignatureAlone() {
        myFixture.copyFileToProject("mix_generator.ex")

        assertHeader(
            """
            defmodule Embeds do
              import Mix.Generator

              @doc "Embedded."
              embed_template(:page, "<%= @a %>")

              def calls(x), do: page_temp<caret>late(x)
            end
            """,
            "<i>module</i> <b>Embeds</b>",
            "page_template(assigns)"
        )
    }

    fun testAnExceptionWithAMessageIsHeadedByTheSignatureOfExceptionAlone() =
        assertException("[:message]", "Oops.excep<caret>tion(m)", "exception(msg)")

    fun testAnExceptionWithAMessageIsHeadedByTheSignatureOfMessageAlone() =
        assertException("[:message]", "Oops.mess<caret>age(m)", "message(exception)")

    fun testAnExceptionWithoutAMessageIsHeadedByTheSignatureOfExceptionAlone() =
        assertException("[:reason]", "Oops.excep<caret>tion(m)", "exception(args)")

    /** `defexception [:message]` makes `message/1` overridable, so the user's `def message/1` replaces it and heads it alone. */
    fun testAnOverriddenMessageIsHeadedByTheUsersDefAlone() =
        assertHeader(
            """
            defmodule Oops do
              defexception [:message]

              @impl true
              def message(user), do: user.message
            end

            defmodule Caller do
              def calls(m), do: Oops.mess<caret>age(m)
            end
            """,
            "<i>module</i> <b>Oops</b>",
            "message(user)",
            "  def message(user)"
        )

    /** With the expander on the parameters are the replaced `message(exception)`'s, as Elixir's docs keep them. */
    fun testAnOverriddenMessageIsHeadedByTheSignatureItReplacesWithTheExpanderOn() = withTheExpanderOn {
        assertHeader(
            """
            defmodule Oops do
              defexception [:message]

              @impl true
              def message(user), do: user.message
            end

            defmodule Caller do
              def calls(m), do: Oops.mess<caret>age(m)
            end
            """,
            "<i>module</i> <b>Oops</b>",
            "message(exception)",
            "  def message(user)"
        )
    }

    /** Elixir names a head's parameters once its `unquote_splicing` is expanded, so the head as written names no signature. */
    fun testAHeadThatSplicesItsParametersIsHeadedByNoSignatureWithTheExpanderOn() = withTheExpanderOn {
        assertHeader(
            """
            defmodule Spliced do
              for rest <- [[quote(do: b), quote(do: c)]] do
                def f(a, unquote_splicing(rest)), do: a
              end

              def calls(x, y, z), do: f<caret>(x, y, z)
            end
            """,
            "<i>module</i> <b>Spliced</b>",
            "def f(a, unquote_splicing(rest))"
        )
    }

    /** Inside `Oops`, a use of the user's `message/2` lists it alone: not the `message/1` that `defexception` defines beside it. */
    fun testAMessageOfAnotherArityInsideTheExceptionIsListedAlone() =
        assertHeader(
            """
            defmodule Oops do
              defexception [:message]

              def message(e, extra), do: {e, extra}

              def calls(e), do: mess<caret>age(e, :extra)
            end
            """,
            "<i>module</i> <b>Oops</b>",
            "message(e, extra)",
            "  def message(e, extra)"
        )

    fun testAMessageOfAnotherArityInsideTheExceptionIsListedAloneWithTheExpanderOn() =
        withTheExpanderOn(::testAMessageOfAnotherArityInsideTheExceptionIsListedAlone)

    /** A `defdelegate` of a list of heads delegates each, so a use of one is headed by its own head. */
    fun testADelegationOfAListOfHeadsIsHeadedByTheHeadTheUseNamesWithTheExpanderOn() {
        expanderOn()
        assertHeader(
            """
            defmodule Target do
              def eff(a, b), do: {a, b}
              def gee(c), do: c
            end

            defmodule Delegates do
              @doc "Delegates."
              defdelegate [eff(a, b), gee(c)], to: Target
            end

            defmodule Caller do
              def calls(m), do: Delegates.ef<caret>f(m, 2)
            end
            """,
            "<i>module</i> <b>Delegates</b>",
            "eff(a, b)",
            "  defdelegate eff(a, b)"
        )
    }

    /** Elixir defines `message/1` only for an exception with a `:message` field. */
    fun testAnExceptionWithoutAMessageDocumentsNoMessage() {
        myFixture.configureByText(
            "exception.ex",
            """
            defmodule Oops do
              defexception [:reason]
            end

            defmodule Caller do
              def calls(e), do: Oops.mess<caret>age(e)
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected no documentation, got: $documentation", documentation.isNullOrEmpty())
    }

    /** Quick Documentation at [use] of a function `defexception [fields]` defines in `Oops` is headed by [signature] alone. */
    private fun assertException(fields: String, use: String, signature: String) =
        assertHeader(
            """
            defmodule Oops do
              defexception $fields
            end

            defmodule Caller do
              def calls(m), do: $use
            end
            """,
            "<i>module</i> <b>Oops</b>",
            signature
        )

    fun testACallbackKeepsItsAttributeAsItsHead() {
        myFixture.configureByText(
            "callbacks.ex",
            """
            defmodule Callbacks do
              @doc "Calls back."
              @callback cb(term) :: term
            end
            """.trimIndent()
        )

        val provider = ElixirDocumentationProvider()
        val callback = provider.getDocumentationElementForLink(psiManager, "c:Callbacks.cb/1", myFixture.file)
        val documentation = callback?.let { provider.generateDoc(it, null) }.orEmpty()

        assertEquals(documentation, listOf("<i>module</i> <b>Callbacks</b>", "@callback cb(term) :: term"), definition(documentation))
    }

    fun testEachArityLinksItsSignature() {
        myFixture.configureByText(
            "linked.ex",
            """
            defmodule Linked do
              @doc "One."
              def f([h | t]), do: {h, t}

              @doc "Two."
              def f(a, b), do: {a, b}

              def calls(x), do: <caret>f(x)
            end
            """.trimIndent()
        )

        val documentation = assertDefinitionAtCaret(
            "<i>module</i> <b>Linked</b>",
            "<a href=\"#arity-1\">f(list)</a>",
            "  def f([h | t])",
            "<a href=\"#arity-2\">f(a, b)</a>",
            "  def f(a, b)"
        )

        assertTrue("Expected the first entry titled by its signature, got: $documentation", "<a id=\"arity-1\"></a><b>f(list)</b>" in documentation)
        assertTrue("Expected the second entry titled by its signature, got: $documentation", "<a id=\"arity-2\"></a><b>f(a, b)</b>" in documentation)
    }

    /**
     * A head whose defaults cover an arity another `def` defines is a function of its own, as Elixir keys each by its
     * full arity, so each is its own entry, ascending by that arity.
     */
    fun testDefaultsOverlappingAnotherArityAreAFunctionOfTheirOwn() =
        assertHeader(
            """
            defmodule Keys do
              def g2(a, b), do: {a, b}
              def g2(a, b \\ 1, c \\ 2), do: {a, b, c}

              def calls(x), do: g<caret>2(x, x)
            end
            """,
            "<i>module</i> <b>Keys</b>",
            """<a href="#arity-2">g2(a, b)</a>""",
            "  def g2(a, b)",
            """<a href="#arity-3">g2(a, b \\ 1, c \\ 2)</a>""",
            """  def g2(a, b \\ 1, c \\ 2)"""
        )

    /** Its arity is known only once the splice expands, so no signature can be known for it: its head names it. */
    fun testAHeadWhoseArityIsOpenIsNamedByItsHead() =
        assertHeader(
            """
            defmodule Spliced do
              def f(unquote_splicing(args)), do: args

              def calls(x), do: <caret>f(x)
            end
            """,
            "<i>module</i> <b>Spliced</b>",
            "def f(unquote_splicing(args))"
        )

    /** A head a `use` injects is in the module that calls `use`, which names its struct. */
    fun testAStructPatternAUseInjectsIsNamedByTheModuleThatUsesIt() =
        assertInjectedTitle("def f(%__MODULE__{}), do: :ok", "f(injected)")

    fun testAStructPatternAUseInjectsIsNamedByItsVariable() =
        assertInjectedTitle("def f(%__MODULE__{} = s), do: s", "f(s)")

    /** A link to a function a `use` injects finds it in the module that calls `use`, which names its struct. */
    fun testAStructPatternAUseInjectsIsNamedByTheModuleThatUsesItAtALink() =
        assertInjectedTitle("def f(%__MODULE__{}), do: :ok", "f(injected)", linked = true)

    fun testAStructPatternAUseInjectsIsNamedByTheModuleThatUsesItAtALinkWithTheExpanderOn() =
        withTheExpanderOn(::testAStructPatternAUseInjectsIsNamedByTheModuleThatUsesItAtALink)

    fun testANestedStructPatternAUseInjectsIsNamedByItsLastAliasAtALink() =
        assertInjectedTitle("def f(%__MODULE__.Inner{}), do: :ok", "f(inner)", linked = true)

    /** A function a `use`'s `quote` defines is headed by the module that calls `use`, which it is a function of. */
    fun testAFunctionAUseInjectsIsHeadedByTheModuleThatUsesIt() {
        val documentation = quickDocumentationIn(
            "module_line.ex",
            """
            defmodule U do
              defmacro __using__(_) do
                quote do
                  defstruct [:a]

                  @doc "Injected."
                  def f(%__MODULE__{}), do: :ok
                end
              end
            end

            defmodule P do
              use U
            end

            defmodule C do
              def calls(x), do: P.<caret>f(x)
            end
            """.trimIndent()
        )

        assertEquals(documentation, listOf("<i>module</i> <b>P</b>", "f(p)"), definition(documentation).take(2))
    }

    fun testAFunctionAUseInjectsIsHeadedByTheModuleThatUsesItWithTheExpanderOn() =
        withTheExpanderOn(::testAFunctionAUseInjectsIsHeadedByTheModuleThatUsesIt)

    /**
     * Quick Documentation of `f/1`, which `Injected` gets from [head] in a `use`'s `quote`, at a call of it, or by the
     * link `Injected.f/1` where [linked], heads it first with [title].
     */
    private fun assertInjectedTitle(head: String, title: String, linked: Boolean = false) {
        myFixture.configureByText(
            "injected.ex",
            """
            defmodule Injector do
              defmacro __using__(_) do
                quote do
                  defstruct [:a]

                  @doc "Injected."
                  $head
                end
              end
            end

            defmodule Injected do
              use Injector
            end

            defmodule Cal${if (linked) "<caret>" else ""}ler do
              def calls(x), do: Injected.${if (linked) "" else "<caret>"}f(x)
            end
            """.trimIndent()
        )

        val documentation =
            if (linked) myFixture.followedLinkAtCaret(project, "psi_element://Injected.f/1").orEmpty() else quickDocumentationAtCaret().orEmpty()

        assertEquals(documentation, title, titleOf(documentation))
    }

    fun testACompiledModuleGivesTheSignatureThenTheSpecThenTheHead() =
        assertCompiledHeader(
            "CompiledHeader",
            "connected?",
            "<i>module</i> <b>CompiledHeader</b>",
            "connected?(socket)",
            "  @spec connected?(CompiledHeader.Socket.t()) :: boolean()",
            "  def connected?(%CompiledHeader.Socket{transport_pid: pid})"
        )

    /**
     * Its debug info decompiles each arity a default covers as a head of its own; they are one function, which the
     * `Docs` chunk titles once, with its defaults.
     */
    fun testACompiledModuleKeepsTheDefaultsItsDocsChunkRecords() =
        assertCompiledHeader(
            "CompiledHeader",
            "split",
            "<i>module</i> <b>CompiledHeader</b>",
            """split(string, pattern \\ " ", options \\ [])""",
            "  def split(string)",
            "  def split(string, pattern)",
            "  def split(string, pattern, options)"
        )

    /** With no debug info the decompiled heads are one function, which the `Docs` chunk titles once. */
    fun testACompiledModuleWithoutDebugInfoIsTitledByItsDocsChunk() =
        assertCompiledHeader(
            "CompiledHeaderDocsOnly",
            "split",
            "<i>module</i> <b>CompiledHeaderDocsOnly</b>",
            """split(string, pattern \\ " ", options \\ [])""",
            "  def split(string)",
            "  def split(string, pattern)",
            """  def split(string, pattern \\ " ", options \\ [])"""
        )

    /**
     * With no `Docs` chunk its debug info decompiles each arity a default covers as a head of its own; they are one
     * function, titled once with the defaults its debug info keeps.
     */
    fun testACompiledModuleWithoutADocsChunkKeepsTheDefaultsItsDebugInfoRecords() =
        assertCompiledHeader(
            "CompiledHeaderDebugInfoOnly",
            "split",
            "<i>module</i> <b>CompiledHeaderDebugInfoOnly</b>",
            """split(string, pattern \\ " ", options \\ [])""",
            "  def split(string)",
            "  def split(string, pattern)",
            "  def split(string, pattern, options)"
        )

    fun testACompiledSpecWithAFunctionOfTwoArguments() =
        assertCompiledSpec("fold", "fold(list(), (integer(), atom() -> integer())) :: [total: integer(), last: atom()]")

    fun testACompiledSpecWithAFunctionOfAnyArgumentsAndASizedBinary() =
        assertCompiledSpec("run", "run((... -> any()), <<_::8, _::_*4>>) :: [...]")

    fun testACompiledSpecWithAFunctionOfNoArguments() =
        assertCompiledSpec("build", "build((-> :ok), <<_::_*8>>) :: {:ok, struct()} | :error")

    fun testACompiledSpecNamesItsFreeVariablesAndGroupsAnAnnotatedMemberOfAUnion() =
        assertCompiledSpec("first", "first([element], default :: d) :: (found :: element) | d when d: nil, element: var")

    /** Quick Documentation at a call of [function], compiled by the leg's Elixir from [COMPILED_SPECS], shows [spec]. */
    private fun assertCompiledSpec(function: String, spec: String) {
        myFixture.addCompiledLibrary(COMPILED_SPECS, CompiledBuild("CompiledSpecs"))
        val documentation = quickDocumentationIn("caller.ex", "defmodule Caller do\n  def calls(a), do: CompiledSpecs.<caret>$function(a, a)\nend\n")

        assertEquals(documentation, listOf("  @spec $spec"), definition(documentation).filter { "@spec" in it })
    }

    /**
     * Quick Documentation at a call of [function] in [module], compiled by the leg's Elixir from [COMPILED], has its
     * first definition block's lines, unescaped, as [lines].
     */
    private fun assertCompiledHeader(module: String, function: String, vararg lines: String) {
        myFixture.addCompiledLibrary(COMPILED, CompiledBuild("CompiledHeader"), CompiledBuild("CompiledHeaderDocsOnly", debugInfo = false),
            CompiledBuild("CompiledHeaderDebugInfoOnly", docs = false))
        myFixture.configureByText("caller.ex", "defmodule Caller do\n  def calls(a), do: $module.<caret>$function(a)\nend\n")
        assertDefinitionAtCaret(*lines)
    }

    /** Quick Documentation at the caret in [text] has its first definition block's lines, unescaped, as [lines]. */
    private fun assertHeader(text: String, vararg lines: String) {
        myFixture.configureByText("header.ex", text.trimIndent())
        assertDefinitionAtCaret(*lines)
    }

    /** Quick Documentation at the caret, returned, has its first definition block's lines, unescaped, as [lines]. */
    private fun assertDefinitionAtCaret(vararg lines: String): String {
        val documentation = quickDocumentationAtCaret().orEmpty()

        assertEquals(documentation, lines.toList(), definition(documentation))

        return documentation
    }

    private companion object {
        /** The modules compiled for the `.beam` methods: `Compiled` is renamed for each build. */
        const val COMPILED = """
defmodule Compiled.Socket do
  defstruct [:transport_pid]
end

defmodule Compiled do
  alias Compiled.Socket

  @doc "Connected."
  @spec connected?(Socket.t()) :: boolean
  def connected?(%Socket{transport_pid: pid}), do: pid != nil

  @doc "Splits."
  def split(string, pattern \\ " ", options \\ []), do: {string, pattern, options}
end
"""

        const val COMPILED_SPECS = """
defmodule Compiled do
  @doc "Folds."
  @spec fold(list(), (integer(), atom() -> integer())) :: [total: integer(), last: atom()]
  def fold(_list, _reducer), do: []

  @doc "Runs."
  @spec run((... -> any()), <<_::8, _::_*4>>) :: nonempty_list()
  def run(_callback, _header), do: [1]

  @doc "Builds."
  @spec build((() -> :ok), <<_::_*8>>) :: {:ok, struct()} | :error
  def build(_callback, _body), do: :error

  @doc "First."
  @spec first([element], default :: d) :: (found :: element) | d when element: var, d: nil
  def first(_list, _default), do: nil
end
"""
    }
}
