package org.elixir_lang.model.psi.function

import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.legLevel
import org.elixir_lang.expander.protocolsCompile
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertAtEach
import org.elixir_lang.model.psi.assertGoesTo
import org.elixir_lang.model.psi.assertNoNavigation
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView

/** A name Elixir dispatches as a call is a use of the function it calls, and a name it doesn't is a use of none. */
class CallSiteTest : HeexHostTestCase() {
    // --- A function named as a type ---
    fun testRenameLeavesATypeOfTheFunctionsName() = myFixture.assertRenames(CONF)

    fun testUsageViewLeavesATypeOfTheFunctionsName() = myFixture.assertUsageView(CONF)

    fun testRenameOfATypeLeavesAFunctionOfItsName() = myFixture.assertRenames(CONF, "2")

    fun testALabelInATypeNavigatesNowhere() = myFixture.assertNoNavigation(
        """
        defmodule Labels do
          @spec read(path :: String.t()) :: {:error, reason :: term()}
          def read(path), do: File.read(path)
        end
        """.trimIndent(),
        "rea<caret>son ::",
        "(pa<caret>th ::"
    )

    fun testRenameLeavesAMapTypesKey() = myFixture.assertRenames(SHAPES, "", "1")

    fun testUsageViewLeavesAMapTypesKey() = myFixture.assertUsageView(SHAPES, "", "1")

    fun testRenameLeavesAParameterisedType() = myFixture.assertRenames(SHAPES, "2")

    fun testUsageViewLeavesAParameterisedType() = myFixture.assertUsageView(SHAPES, "2")

    fun testRenameTakesACallUnquotedInASpec() = myFixture.assertRenames(SHAPES, "3", carets = listOf("def ty<caret>pes,"))

    fun testUsageViewTakesACallUnquotedInASpec() = myFixture.assertUsageView(SHAPES, "3", carets = listOf("def ty<caret>pes,"))

    // --- A function named as an option of a segment ---
    fun testRenameLeavesABuiltInOption() = myFixture.assertRenames(BUFFER, "", "1")

    fun testUsageViewLeavesABuiltInOption() = myFixture.assertUsageView(BUFFER, "", "1")

    fun testABuiltInOptionNavigatesNowhere() = myFixture.assertNoNavigation(
        BUFFER.text,
        "n::si<caret>ze(8)",
        "n::int<caret>eger, ",
        "n::bin<caret>ary-",
        "-un<caret>it(8)"
    )

    fun testUsageViewLeavesTheOperatorBetweenOptions() = myFixture.assertUsageView(OPERATORS, carets = listOf("def a <caret>- b"))

    fun testUsageViewLeavesTheOperatorBetweenASizeAndItsUnit() =
        myFixture.assertUsageView(OPERATORS, "1", carets = listOf("def a <caret>* b"))

    fun testGoToDeclarationAtTheOperatorBetweenOptionsGoesNowhere() =
        myFixture.assertGoesTo(emptyList(), OPERATORS.text, "size(2)<caret>-unit")

    fun testRenameTakesASegmentMacro() = myFixture.assertRenames(UNITS, *UNIT_GROUPS)

    fun testUsageViewTakesASegmentMacro() = myFixture.assertUsageView(UNITS, *UNIT_GROUPS)

    fun testGoToDeclarationAtASegmentMacro() {
        myFixture.assertGoesTo(listOf("defmacro int32, do: quote(do: signed-32)"), UNITS.text, "len::in<caret>t32()", "len::in<caret>t32,")
        myFixture.assertGoesTo(listOf("defmacro word(bits), do: quote(do: size(unquote(bits)))"), UNITS.text, "n::wo<caret>rd(")
    }

    fun testParameterInfoAtASegmentMacro() = assertParameterInfo(listOf("bits"), UNITS.text, "::int(8<caret>)")

    fun testRenameTakesAVariableInsideASegmentMacro() = myFixture.assertRenames(ROW, "", "1", "2")

    // --- An imported protocol function ---
    fun testRenameOfAProtocolFunctionLeavesATypeAndABuiltInOption() =
        myFixture.assertRenames(SIZE, carets = SIZE_CARETS)

    fun testUsageViewOfAProtocolFunctionLeavesATypeAndABuiltInOption() =
        myFixture.assertUsageView(SIZE, carets = SIZE_CARETS)

    // --- Ecto's assoc ---
    fun testAJoinsAssocNavigatesNowhere() =
        myFixture.assertNoNavigation(JOINS.text, *JOIN_KEYS.map { "as<caret>soc(p, :$it)" }.toTypedArray())

    fun testUsageViewLeavesAJoinsAssoc() = myFixture.assertUsageView(JOINS, carets = listOf("def as<caret>soc("))

    fun testAJoinsAssocHasNoDocumentation() =
        myFixture.assertAtEach(null, JOINS.text, *JOIN_KEYS.map { "as<caret>soc(p, :$it)" }.toTypedArray()) {
            myFixture.quickDocumentationAtCaret(project)
        }

    fun testAJoinsAssocHasNoParameterInfo() =
        assertParameterInfo(emptyList(), JOINS.text, *JOIN_KEYS.map { "assoc(p<caret>, :$it)" }.toTypedArray())

    fun testGoToDeclarationAtAnImportedAssoc() =
        myFixture.assertGoesTo(listOf("def assoc(struct, assocs, opts \\\\ []), do: {struct, assocs, opts}"), JOINS.text, *IMPORTED)

    fun testAnImportedAssocHasDocumentation() = myFixture.assertAtEach(true, JOINS.text, *IMPORTED) {
        myFixture.quickDocumentationAtCaret(project).orEmpty().contains("Builds a query for the association.")
    }

    fun testAnImportedAssocHasParameterInfo() = assertParameterInfo(
        listOf("struct, assocs, opts \\\\ []"),
        JOINS.text,
        *IMPORTED.map { it.replace("<caret>", "").replace("soc(", "soc(<caret>") }.toTypedArray()
    )

    fun testRenameOfTheModulesOwnAssocLeavesAJoins() = myFixture.assertRenames(OWN)

    fun testUsageViewOfTheModulesOwnAssocLeavesAJoins() = myFixture.assertUsageView(OWN)

    // --- A function named as an attribute ---
    fun testRenameLeavesAnAttributeOfTheFunctionsName() = myFixture.assertRenames(OPTIONS)

    fun testUsageViewLeavesAnAttributeOfTheFunctionsName() = myFixture.assertUsageView(OPTIONS)

    fun testRenameOfAnAttributeLeavesAFunctionOfItsName() = myFixture.assertRenames(OPTIONS, "1")

    fun testRenameOfAProtocolFunctionLeavesAnAttributeOfItsName() = myFixture.assertRenames(MEASURE)

    fun testUsageViewOfAProtocolFunctionLeavesAnAttributeOfItsName() = myFixture.assertUsageView(MEASURE)

    // --- A capture ---
    fun testUsageViewOfASlashFunctionLeavesACapturesSlash() = myFixture.assertUsageView(OPERATORS, "2", carets = listOf("def a <caret>/ b"))

    fun testGoToDeclarationAfterACapturesSlashGoesNowhere() = myFixture.assertGoesTo(emptyList(), OPERATORS.text, "&foo/<caret>1")

    fun testGoToDeclarationBeforeACapturesSlashIsOfItsFunction() =
        myFixture.assertGoesTo(listOf("def foo(x), do: x"), OPERATORS.text, "&foo<caret>/1")

    fun testRenameLeavesACaptureOfAnotherArity() = assertRenamesEachArity(SHOP)

    fun testUsageViewLeavesACaptureOfAnotherArity() = assertUsageViewOfEachArity(SHOP)

    fun testRenameOfAPrivateFunctionLeavesACaptureOfAnotherArity() = assertRenamesEachArity(PRIVATE_SHOP)

    fun testUsageViewOfAPrivateFunctionLeavesACaptureOfAnotherArity() = assertUsageViewOfEachArity(PRIVATE_SHOP)

    fun testRenameOfAMacroLeavesACaptureOfAnotherArity() = assertRenamesEachArity(MACRO_SHOP)

    fun testUsageViewOfAMacroLeavesACaptureOfAnotherArity() = assertUsageViewOfEachArity(MACRO_SHOP)

    fun testRenameOfAFunctionWithADefaultLeavesACaptureOfAnotherArity() = assertRenamesEachArity(DEFAULT_SHOP)

    fun testUsageViewOfAFunctionWithADefaultLeavesACaptureOfAnotherArity() = assertUsageViewOfEachArity(DEFAULT_SHOP)

    fun testRenameLeavesACaptureBesideAVariableOfItsName() = myFixture.assertRenames(VALUES, "", "1", "2")

    fun testUsageViewLeavesACaptureBesideAVariableOfItsName() = assertUsageViewOfEachArity(VALUES)

    // --- In a sigil template ---
    fun testRenameInALiveViewsTemplate() = assertRenamesEachArity(PAGE_LIVE)

    fun testUsageViewInALiveViewsTemplate() = assertUsageViewOfEachArity(PAGE_LIVE)

    fun testRenameTakesAnApplyOfTheEnclosingModuleInATemplate() = myFixture.assertRenames(APPLY_LIVE)

    fun testUsageViewTakesAnApplyOfTheEnclosingModuleInATemplate() = myFixture.assertUsageView(APPLY_LIVE)

    fun testRenameTakesACaptureInATemplateOfAFunctionOfOneArity() = myFixture.assertRenames(ONE_ARITY_LIVE)

    fun testUsageViewTakesACaptureInATemplateOfAFunctionOfOneArity() = myFixture.assertUsageView(ONE_ARITY_LIVE)

    fun testRenameOfAProtocolFunctionInATemplate() = myFixture.assertRenames(SIZE_LIVE, carets = PROTOCOL_DEF)

    fun testUsageViewOfAProtocolFunctionInATemplate() = myFixture.assertUsageView(SIZE_LIVE, carets = PROTOCOL_DEF)

    fun testRenameInAnEExSigil() = assertRenamesEachArity(eexSigil("E"))

    fun testRenameInALiveEExSigil() = assertRenamesEachArity(eexSigil("L"))

    fun testUsageViewInAnEExSigil() = assertUsageViewOfEachArity(eexSigil("E"))

    fun testUsageViewInALiveEExSigil() = assertUsageViewOfEachArity(eexSigil("L"))

    // --- In a documentation example ---
    fun testRenameOfAProtocolFunctionInADocumentationExample() = myFixture.assertRenames(SIZE_DOC, carets = PROTOCOL_DEF)

    fun testUsageViewOfAProtocolFunctionInADocumentationExample() = myFixture.assertUsageView(SIZE_DOC, carets = PROTOCOL_DEF)

    private fun assertRenamesEachArity(source: MarkedSource) = myFixture.assertRenames(source, "", "1")

    private fun assertUsageViewOfEachArity(source: MarkedSource) = myFixture.assertUsageView(source, "", "1")

    private fun assertParameterInfo(signatures: List<String>, text: String, vararg carets: String) =
        myFixture.assertAtEach(signatures, text, *carets) { myFixture.parameterInfoSignaturesAtCaret() }

    private companion object {
        /** Where the protocol's function is declared in [SIZE_LIVE] and [SIZE_DOC]. */
        val PROTOCOL_DEF = listOf("defprotocol Size do\n  def si<caret>ze")
        const val DOC = "\"\"\""

        val CONF = MarkedSource(
            """
            defmodule Conf do
              @type «2:options» :: keyword()

              @spec «options»() :: «2:options»()
              def «=options», do: []

              @spec merge(«2:options»()) :: «2:options»()
              def merge(extra), do: «options»() ++ extra
            end
            """.trimIndent()
        )

        val SHAPES = MarkedSource(
            """
            defmodule Shapes do
              @type box(a) :: {a}
              @type t :: %{size: size(), kind: kind}
              @type size :: integer
              @type kind :: atom

              @spec «2:box»(integer) :: box(integer)
              def «2=box»(a), do: {a}

              def «=size», do: 1
              def «1=kind», do: :a

              def «3=types», do: quote(do: atom)

              defmacro made_spec do
                quote do
                  @spec made(atom) :: unquote(«3:types»())
                end
              end

              def made(a), do: {a, «1:kind»(), «size»(), «2:box»(a), «3:types»()}
            end
            """.trimIndent()
        )

        val BUFFER = MarkedSource(
            """
            defmodule Buffer do
              def «=size»(x), do: byte_size(x)
              def «1=integer», do: 1

              def pack(n), do: <<n::size(8), n::integer, n::integer-size(16)>>
              def bits(n), do: <<n::binary-unit(8)>>
              def both(n), do: {«size»(n), «1:integer»()}
            end
            """.trimIndent()
        )

        val OPERATORS = MarkedSource(
            """
            defmodule Operators do
              import Kernel, except: [-: 2, *: 2, /: 2]

              def a «=-» b, do: {:minus, a, b}
              def a «1=*» b, do: {:times, a, b}
              def a «2=/» b, do: {:divide, a, b}

              def foo(x), do: x
              def units(n), do: <<n::integer-size(2)-unit(8)>>
              def times(v, len), do: <<v::len*8>>
              def capture, do: &foo/1
              def calls(x, y), do: {x «-» y, x «1:*» y, x «2:/» y}
            end
            """.trimIndent()
        )

        val UNIT_GROUPS = arrayOf("", "1", "2", "3")
        val UNITS = MarkedSource(
            """
            defmodule Units do
              defmacro «=int32», do: quote(do: signed-32)
              defmacro «1=int»(bits), do: quote(do: signed-size(unquote(bits)))
              defmacro «2=uint»(bits), do: quote(do: unsigned-size(unquote(bits)))
              defmacro «3=word»(bits), do: quote(do: size(unquote(bits)))
            end

            defmodule Wire do
              import Units

              def encode(len, rest), do: <<len::«int32»(), byte_size(rest)::«1:int»(8), rest::binary>>
              def bare(len, rest), do: <<len::«int32», rest::binary>>
              def tail(<<n::big-«2:uint»(16)>>), do: n
              def wide(n, bits), do: <<n::«3:word»(bits)>>
            end
            """.trimIndent()
        )

        val ROW = MarkedSource(
            """
            defmodule Pg do
              defmacro int32, do: quote(do: signed-32)
              defmacro blob(size), do: quote(do: binary-size(unquote(size)))
            end

            defmodule Row do
              import Pg

              def head(<<«len»::int32(), v::blob(«len»), rest::binary>>), do: {«len», v, rest}

              def clause(bin) do
                case bin do
                  <<«1:len»::int32(), v::blob(«1:len»), rest::binary>> -> {«1:len», v, rest}
                end
              end

              def match(bin) do
                <<«2:len»::int32(), v::blob(«2:len»), rest::binary>> = bin
                {«2:len», v, rest}
              end
            end
            """.trimIndent()
        )

        val SIZE = MarkedSource(
            """
            defprotocol Size do
              @type size(a) :: {a}
              @spec «size»(t) :: size(integer)
              def «=size»(data)
            end

            defmodule UsesSize do
              import Size

              def pack(n), do: <<n::size(8)>>
              def call(n), do: «size»(n)
            end
            """.trimIndent()
        )

        /** Every name, but the call's where the expander stops at a `defprotocol` ([protocolsCompile]). */
        val SIZE_CARETS =
            if (protocolsCompile(legLevel())) emptyList() else listOf("@spec si<caret>ze(t)", "def si<caret>ze(data)")

        /** The key each `assoc` that is a join's is written with in [JOINS]. */
        val JOIN_KEYS = listOf("a1", "a2", "a3", "a4", "a5", "a6", "a7", "b1", "b2", "b3", "b4", "b5", "b6", "b7", "c1", "c2", "c3", "c4")

        /** An `assoc` in [JOINS] that calls `Ecto.assoc`. */
        val IMPORTED = arrayOf(
            "as<caret>soc(post, :d1)",
            "as<caret>soc(post, :d2)",
            "as<caret>soc(:d3)",
            "as<caret>soc(post, k)",
            "as<caret>soc(post, :d5)",
            "as<caret>soc(post, :d6)"
        )
        val JOINS = MarkedSource(
            """
            defmodule Ecto do
              @doc "Builds a query for the association."
              def «=assoc»(struct, assocs, opts \\ []), do: {struct, assocs, opts}
            end

            defmodule Ecto.Query do
              defmacro from(expr, kw \\ []), do: (_ = {expr, kw}; nil)
              defmacro join(query, qual, binding \\ [], expr, opts \\ []), do: (_ = {query, qual, binding, expr, opts}; nil)
            end

            defmodule Joins do
              import Ecto
              import Ecto.Query

              def a1(q), do: from(p in q, join: c in assoc(p, :a1))
              def a2(q), do: from(p in q, join: assoc(p, :a2))
              def a3(q), do: from(p in q, [{:left_join, assoc(p, :a3)}])
              def a4(q), do: from(p in q, [{:left_join, c in assoc(p, :a4)}])
              def a5(q), do: from(p in q, join: c in (assoc(p, :a5)))
              def a6(q), do: from(p in q, join: ((assoc(p, :a6))))
              def a7(q), do: from(p in q, join: (c in assoc(p, :a7)))
              def b1(q), do: join(q, :inner, [p], c in assoc(p, :b1))
              def b2(q), do: join(q, :inner, [p], assoc(p, :b2))
              def b3(q), do: q |> join(:inner, [p], c in assoc(p, :b3))
              def b4(q), do: q |> join(:inner, [p], assoc(p, :b4))
              def b5(q), do: join(q, :inner, [p], c in (assoc(p, :b5)))
              def b6(q), do: join(q, :inner, [p], ((assoc(p, :b6))))
              def b7(q), do: join(q, :inner, [p], (c in assoc(p, :b7)))

              def c1(q) do
                join q, :inner, [p], c in assoc(p, :c1)
              end

              def c2(q) do
                join q, :inner, [p], assoc(p, :c2)
              end

              def c3(q), do: Ecto.Query.join(q, :inner, [p], c in assoc(p, :c3))
              def c4(q), do: Ecto.Query.join(q, :inner, [p], assoc(p, :c4))

              def d1(post), do: from(c in «assoc»(post, :d1))
              def d2(post), do: «assoc»(post, :d2)
              def d3(post), do: post |> «assoc»(:d3)
              def d4(post), do: Enum.map([:x], fn k -> «assoc»(post, k) end)
              def d5(post), do: {«assoc»(post, :d5), 1}
              def d6(post), do: [kids: «assoc»(post, :d6)]
            end
            """.trimIndent()
        )

        val OWN = MarkedSource(
            """
            defmodule Ecto.Query do
              defmacro from(expr, kw \\ []), do: (_ = {expr, kw}; nil)
            end

            defmodule Own do
              import Ecto.Query

              def «=assoc»(a, b), do: {a, b}

              def one(post), do: «assoc»(post, :comments)
              def two(post), do: post |> «assoc»(:comments)
              def three(query), do: from(p in query, join: c in assoc(p, :likes))
              def four(query), do: from(p in query, join: assoc(p, :links))
              def five(query), do: from(p in query, join: c in (assoc(p, :tags)))
              def six(post), do: («assoc»(post, :shares))
            end
            """.trimIndent()
        )

        val OPTIONS = MarkedSource(
            """
            defmodule Opts do
              @«1:options» [a: 1]
              def «=options», do: @«1:options»

              def merged(extra), do: «options»() ++ extra
            end
            """.trimIndent()
        )

        val MEASURE = MarkedSource(
            """
            defprotocol Sizer do
              def «=measure»(x)
            end

            defimpl Sizer, for: List do
              @measure 3
              def «measure»(_), do: @measure
            end

            defmodule SizerUser do
              def go(x), do: Sizer.«measure»(x)
            end
            """.trimIndent()
        )

        val SHOP = MarkedSource(
            """
            defmodule Shop do
              def «=list»(), do: «1:list»([])
              def «1=list»(options), do: options

              def all(items), do: Enum.map(items, &«1:list»/1)
              def again(items), do: Enum.map(items, &(«1:list»/1))
              def none, do: &«list»/0
            end

            defmodule Other do
              alias Shop, as: S

              def all(items), do: Enum.map(items, &Shop.«1:list»/1)
              def again(items), do: Enum.map(items, &S.«1:list»/1)
              def none, do: {&Shop.«list»/0, Shop.«list»(), {Shop, :«1:list», 1}}
            end

            defmodule Imports do
              import Shop, only: [«list»: 0, «1:list»: 1]

              def all(items), do: Enum.map(items, &«1:list»/1)
              def none, do: {«list»(), «1:list»([1])}
            end
            """.trimIndent()
        )

        val PRIVATE_SHOP = MarkedSource(
            """
            defmodule Shop do
              def all(items), do: {Enum.map(items, &«1:list»/1), Enum.map(items, &(«1:list»/1)), &«list»/0, «list»()}

              defp «=list»(), do: «1:list»([])
              defp «1=list»(options), do: options
            end
            """.trimIndent()
        )

        val MACRO_SHOP = MarkedSource(
            """
            defmodule Shop do
              defmacro «=list»(), do: []
              defmacro «1=list»(options), do: options
            end

            defmodule Imports do
              import Shop

              def all(items), do: {Enum.map(items, &«1:list»/1), Enum.map(items, &(«1:list»/1)), &«list»/0, «list»()}
            end
            """.trimIndent()
        )

        val DEFAULT_SHOP = MarkedSource(
            """
            defmodule Shop do
              def «=list»(options \\ []), do: options
              def «1=list»(options, more), do: options ++ more

              def all(items), do: Enum.reduce(items, [], &«1:list»/2)
              def none, do: {&«list»/0, &«list»/1, «list»(), «list»([1])}
            end
            """.trimIndent()
        )

        val VALUES = MarkedSource(
            """
            defmodule Values do
              def «=value», do: 1
              def «1=value»(x), do: x

              def go(«2:value»), do: {«2:value», &«1:value»/1}
              def call, do: {«value»(), «1:value»(2)}
            end
            """.trimIndent()
        )

        val PAGE_LIVE = MarkedSource(
            """
            defmodule MyAppWeb.PageLive do
              def «=list»(), do: «1:list»([])
              def «1=list»(options), do: options

              def render(assigns) do
                ~H'''
                {Enum.map(@items, &«1~list»/1)}
                {Enum.map(@items, &MyAppWeb.PageLive.«1~list»/1)}
                {Enum.map(@items, &(«1~list»/1))}
                {«~list»()}
                {«1~list»(@items)}
                {(&«~list»/0).()}
                {apply(MyAppWeb.PageLive, :«1~list», [@items])}
                {@list}
                '''
              end
            end
            """.trimIndent()
        )

        val APPLY_LIVE = MarkedSource(
            """
            defmodule MyAppWeb.PageLive do
              def list(), do: «list»([])
              def «=list»(options), do: options

              def render(assigns) do
                ~H'''
                {apply(__MODULE__, :«~list», [@items])}
                {@list}
                '''
              end
            end
            """.trimIndent()
        )

        val ONE_ARITY_LIVE = MarkedSource(
            """
            defmodule MyAppWeb.PageLive do
              def «=list»(options), do: options

              def render(assigns) do
                ~H'''
                {Enum.map(@items, &«~list»/1)}
                '''
              end
            end
            """.trimIndent()
        )

        val SIZE_LIVE = MarkedSource(
            """
            defprotocol Size do
              def «=size»(data)
            end

            defimpl Size, for: Integer do
              def «size»(data), do: data
            end

            defmodule MyAppWeb.PageLive do
              import Size

              def plain(items), do: {Size.«size»(1), Enum.map(items, &Size.«size»/1), apply(Size, :«size», [1])}

              def render(assigns) do
                ~H'''
                <p class={Size.«~size»(@a)}>{«~size»(@b)}</p>
                {Enum.map(@c, &Size.«~size»/1)}
                {Enum.map(@c, &«~size»/1)}
                {apply(Size, :«~size», [@d])}
                {@size}
                '''
              end
            end
            """.trimIndent()
        )

        val SIZE_DOC = MarkedSource(
            """
            defprotocol Size do
              def «=size»(data)
            end

            defimpl Size, for: Integer do
              def «size»(data), do: data
            end

            defmodule UsesSize do
              @doc $DOC
              Sizes.

                  iex> Size.«size»(1)
                  1
                  iex> Enum.map([1], &Size.«size»/1)
                  [1]
                  iex> apply(Size, :«size», [1])
                  1

                  defimpl Size, for: Atom do
                    def «size»(_), do: 0
                  end
              $DOC
              def plain(items), do: {Size.«size»(1), Enum.map(items, &Size.«size»/1), apply(Size, :«size», [1])}
            end
            """.trimIndent()
        )

        fun eexSigil(name: String) = MarkedSource(
            """
            defmodule MyAppWeb.PageView do
              def «=list»(), do: «1:list»([])
              def «1=list»(options), do: options

              def render(assigns) do
                ~$name'''
                <%= Enum.map(@items, &«1~list»/1) %>
                <%= «~list»() %>
                '''
              end
            end
            """.trimIndent()
        )
    }
}
