package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.impl.moduleAttributeCall
import java.util.concurrent.Callable

/**
 * The value each attribute read in a file takes, as its file's expansion logged it, by the read's place in the source:
 * one value where every entry the read logged agrees, else none.
 */
class AttributeValueAtTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        super.setUp()
        enableExpander(myFixture.testRootDisposable)
    }

    fun testAReadInADefinitionTakesTheValueWrittenBeforeIt() = assertValues(
        """
        defmodule A do
          @x 1
          def a, do: @x
          @x 2
          def b, do: @x
        end
        """,
        "3 `@x` 1",
        "5 `@x` 2",
    )

    fun testAMapAFloatAndAFunTakeTheEvaluatorsValue() = assertValues(
        """
        defmodule A do
          @m Map.put(%{}, :a, 1)
          @f 1.5 * 2
          @c &:erlang.abs/1
          def m, do: @m
          def f, do: @f
          def c, do: @c
        end
        """,
        "5 `@m` #{a => 1}",
        "6 `@f` 3.0",
        "7 `@c` #Fun<erlang.abs.1>",
    )

    fun testAReadAForDefinesSeveralTimesWithOneValueTakesIt() = assertValues(
        """
        defmodule A do
          @x 1
          for name <- [:a, :b], do: def unquote(name)(), do: @x
        end
        """,
        "3 `@x` 1",
    )

    fun testAReadAForDefinesSeveralTimesWithDifferentValuesTakesNone() = assertValues(
        """
        defmodule A do
          for {name, value} <- [a: 1, b: 2] do
            @x value
            def unquote(name)(), do: @x
          end
        end
        """,
        "4 `@x` none",
    )

    fun testAReadAForDefinesWithZeroAndMinusZeroTakesNone() = assertValues(
        """
        defmodule A do
          for {name, v} <- [a: 0.0, b: -0.0] do
            @x v
            def unquote(name)(), do: @x
          end
        end
        """,
        "4 `@x` none",
    )

    fun testAReadInAnImplementationForTwoTypesTakesNone() = assertValues(
        """
        defprotocol P do
          def value(t)
        end

        defimpl P, for: [List, Map] do
          @value @for
          def value(_), do: @value
        end
        """,
        "6 `@for` none",
        "7 `@value` none",
    )

    fun testAReadInAQuotedFragmentUnquotedTwice() = assertValues(
        """
        defmodule A do
          @x 1
          fragment = quote(do: @x)
          def a, do: unquote(fragment)
          @x 2
          def b, do: unquote(fragment)
        end
        """,
        "3 `@x` none",
    )

    fun testAReadInAMacrosQuoteTakesNoneAndAnUnquotedReadTakesTheMacrosModulesValue() = assertValues(
        """
        defmodule M do
          @x :m
          defmacro read, do: quote(do: @x)
          defmacro value, do: quote(do: unquote(@x))
        end

        defmodule A do
          require M
          @x :a
          def read, do: M.read()
          def value, do: M.value()
        end
        """,
        "3 `@x` none",
        "4 `@x` m",
    )

    fun testAReadAMacroInjectsTwiceAsItsArgumentTakesItsOneValue() = assertValues(
        """
        defmodule M do
          defmacro twice(e), do: quote(do: {unquote(e), unquote(e)})
        end

        defmodule A do
          require M
          @x 1
          def f, do: M.twice(@x)
        end
        """,
        "8 `@x` 1",
    )

    fun testAReadInAHeadAGuardAndADefault() = assertValues(
        """
        defmodule A do
          @x 1
          def head(@x), do: :one
          def guard(y) when y == @x, do: :one
          def default(y \\ @x), do: y
        end
        """,
        "3 `@x` 1",
        "4 `@x` 1",
        "5 `@x` 1",
    )

    fun testAReadInANestedModuleTakesItsOwnModulesValue() = assertValues(
        """
        defmodule A do
          @x 1
          defmodule Inner do
            @x 2
            def inner, do: @x
          end
          defmodule Unset do
            def unset, do: @x
          end
          def outer, do: @x
        end
        """,
        "5 `@x` 2",
        "8 `@x` nil",
        "10 `@x` 1",
    )

    fun testAReadInTheModuleBodyTakesTheValueItsGetAttributeRead() = assertValues(
        """
        defmodule A do
          @x 1
          @y @x
          @x 2
          IO.inspect(@x)
          def y, do: @y
        end
        """,
        "3 `@x` 1",
        "5 `@x` 2",
        "6 `@y` 1",
    )

    fun testAnAccumulatingAttributeTakesItsValuesNewestFirst() = assertValues(
        """
        defmodule A do
          Module.register_attribute(__MODULE__, :acc, accumulate: true)
          @acc 1
          @acc 2
          def acc, do: @acc
        end
        """,
        "5 `@acc` [2,1]",
    )

    fun testAPutAttributeAndAWriteInABranchReachARead() = assertValues(
        """
        defmodule A do
          Module.put_attribute(__MODULE__, :p, 3)
          if true, do: @w(5)
          def p, do: @p
          def w, do: @w
        end
        """,
        "4 `@p` 3",
        "5 `@w` 5",
    )

    fun testAReadAMacroFromAnotherFileInjectsLandsOnNoReadOfThisFile() {
        myFixture.addFileToProject(
            "lib.ex",
            """
            defmodule Lib do
              defmacro __using__(_), do: quote(do: def(injected, do: @x))
            end
            """.trimIndent(),
        )

        assertValues(
            """
            defmodule A do
              @x 1
              use Lib
              def own, do: @x
            end
            """,
            "4 `@x` 1",
        )
    }

    fun testAnUpdateWithAKeyStillWithoutItsValueHasNone() = assertValues(
        """
        defmodule Whole do
          @map %{a: 0, b: 0}
          @updated %{@map | a: 1}
          def updated, do: @updated
        end

        defmodule Gapped do
          @map %{a: 0, b: 0}
          @updated %{@map | a: 1, b: }
          def updated, do: @updated
        end
        """,
        "3 `@map` #{a => 0,b => 0}",
        "4 `@updated` #{a => 1,b => 0}",
        "9 `@map` none",
        "10 `@updated` none",
    )

    /** Each read in [code], as its line, its text and the value [ExpanderSource.attributeValue] gives it. */
    private fun assertValues(code: String, vararg expected: String) {
        val file = myFixture.configureByText("a.ex", code.trimIndent()) as ElixirFile
        val actual = ReadAction.nonBlocking(Callable {
            PsiTreeUtil.findChildrenOfType(file, AtOperation::class.java)
                .filter { moduleAttributeCall(it) is UnqualifiedNoArgumentsCall<*> }
                .map { read ->
                    val line = StringUtil.offsetToLineNumber(file.text, read.textOffset) + 1

                    "$line `${read.text}` ${ExpanderSource.attributeValue(read) ?: "none"}"
                }
        }).executeSynchronously()

        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))
    }
}
