package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangPid
import com.ericsson.otp.erlang.OtpErlangRef
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.util.system.OS
import com.intellij.util.text.SemVer
import org.elixir_lang.FIXED_STACK
import org.elixir_lang.SMALL_STACK
import org.elixir_lang.expander.ExpansionResult.Ended
import org.elixir_lang.expander.interpreter.UnknownBinary
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageFeature.BITSTRING_SIZE_EXPANDED_AS_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.CODE_COLUMN_STARTS_EVERY_LINE
import org.elixir_lang.language_level.ElixirLanguageFeature.CODE_INDENTATION_STARTS_LATER_LINES
import org.elixir_lang.language_level.ElixirLanguageFeature.COMPILE_ENV_TAKES_ENV_FIRST
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFINER_REFUSED_IN_MATCH_OR_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFINITION_FILE_ABSOLUTE
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFMODULE_FAST_PATH
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_ESCAPES_STRUCT
import org.elixir_lang.language_level.ElixirLanguageFeature.DEPRECATED_OPERATORS_INSPECTED_QUOTED
import org.elixir_lang.language_level.ElixirLanguageFeature.DUPLICATE_MATCH_UNPACKED_ONCE
import org.elixir_lang.language_level.ElixirLanguageFeature.ELLIPSIS_NULLARY_CALL
import org.elixir_lang.language_level.ElixirLanguageFeature.ESCAPED_MAP_ENTRIES_QUOTED_APART
import org.elixir_lang.language_level.ElixirLanguageFeature.ESCAPED_MAP_ENTRIES_SORTED
import org.elixir_lang.language_level.ElixirLanguageFeature.ESCAPED_MAP_IN_VM_ORDER
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADKEY
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADMAP
import org.elixir_lang.language_level.ElixirLanguageFeature.FN_CLAUSE_ERROR_IS_FUNCTION_CLAUSE
import org.elixir_lang.language_level.ElixirLanguageFeature.FUNCTION_ERRORS_CONTINUE
import org.elixir_lang.language_level.ElixirLanguageFeature.GENERATED_HEADS_CHECKED
import org.elixir_lang.language_level.ElixirLanguageFeature.GENERATOR_RIGHT_SIDE_SCOPED
import org.elixir_lang.language_level.ElixirLanguageFeature.INTEGERS_UP_TO_4_MBIT
import org.elixir_lang.language_level.ElixirLanguageFeature.IN_REFUSES_UNESCAPED_RIGHT_SIDE
import org.elixir_lang.language_level.ElixirLanguageFeature.IO_WARN_READS_THE_MESSAGE_FIRST
import org.elixir_lang.language_level.ElixirLanguageFeature.IO_WARN_TAKES_AN_ENV_OR_OPTIONS
import org.elixir_lang.language_level.ElixirLanguageFeature.IS_INTEGER_RANGE_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.IS_RECORD_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.KEY_ERROR_MESSAGE_INSPECTED_WITH_OPTIONS
import org.elixir_lang.language_level.ElixirLanguageFeature.LISTS_CHECK_THE_FUN_FIRST
import org.elixir_lang.language_level.ElixirLanguageFeature.LISTS_SORT_KEEPS_EQUAL_ORDER
import org.elixir_lang.language_level.ElixirLanguageFeature.MACRO_ENV_VERSIONED_VARS
import org.elixir_lang.language_level.ElixirLanguageFeature.MACRO_ARGUMENTS_STOP_GENERATED
import org.elixir_lang.language_level.ElixirLanguageFeature.MACRO_ESCAPE_MARKS_GENERATED
import org.elixir_lang.language_level.ElixirLanguageFeature.MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER
import org.elixir_lang.language_level.ElixirLanguageFeature.MAP_UPDATE_RAISES_WHERE_DISCARDED
import org.elixir_lang.language_level.ElixirLanguageFeature.MODULE_ATTRIBUTES_IN
import org.elixir_lang.language_level.ElixirLanguageFeature.MODULE_DELETE_DEFINITION
import org.elixir_lang.language_level.ElixirLanguageFeature.MODULE_GET_LAST_ATTRIBUTE
import org.elixir_lang.language_level.ElixirLanguageFeature.MODULE_OVERRIDABLES_IN
import org.elixir_lang.language_level.ElixirLanguageFeature.NEGATIVE_ZERO_IS_DISTINCT
import org.elixir_lang.language_level.ElixirLanguageFeature.OVERRIDABLE_GUARDS_MODULE
import org.elixir_lang.language_level.ElixirLanguageFeature.PID_IN_FUNCTION_RAISES_MATCH_ERROR
import org.elixir_lang.language_level.ElixirLanguageFeature.PINNED_BINARY_SEGMENT_INFERS_SIZE
import org.elixir_lang.language_level.ElixirLanguageFeature.POST_MODULE_LOCAL_CHECKS_TYPED
import org.elixir_lang.language_level.ElixirLanguageFeature.QUOTE_IMPORTS_EVERY_ARITY
import org.elixir_lang.language_level.ElixirLanguageFeature.QUOTE_KEEPS_IMPORTS_META
import org.elixir_lang.language_level.ElixirLanguageFeature.READ_FILE_TAKES_OPTIONS
import org.elixir_lang.language_level.ElixirLanguageFeature.RE_IMPORTS_EXPORTED_PATTERNS
import org.elixir_lang.language_level.ElixirLanguageFeature.REGEX_ESCAPED_IN_FIXED_FIELD_ORDER
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUE_CALL_EXPANDED_AS_MACRO
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUE_EXCEPTION_KEY_PRESENT
import org.elixir_lang.language_level.ElixirLanguageFeature.SPLICE_EMPTY_BEFORE_TAIL_RAISES
import org.elixir_lang.language_level.ElixirLanguageFeature.STATIC_OPTIONS_IN_PERSISTENT_TERM
import org.elixir_lang.language_level.ElixirLanguageFeature.TOKENIZER_ANSWERS_ITS_END
import org.elixir_lang.language_level.ElixirLanguageFeature.TRIPLE_CARET_WARNS
import org.elixir_lang.language_level.ElixirLanguageFeature.UNICODE_17_ATOMS_INSPECTED
import org.elixir_lang.language_level.ElixirLanguageFeature.UNQUOTE_SHALLOW_VALIDATED
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.language_level.ElixirLanguageFeature.WITH_OPTIONS_BEFORE_LAST_ARGUMENT
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.inspect
import org.elixir_lang.sdk.erlang.Release
import java.io.File
import java.math.BigInteger
import kotlin.time.Duration.Companion.seconds

/**
 * A call to a macro with no summary, evaluated from its clauses, from source and from its `.beam`'s `Dbgi`, a row for
 * each clause the evaluator ports. Each row is judged three ways: its output against
 * Elixir's `Macro.expand_once/2` of the call, up to metadata and counters; the probes after the call against Elixir's;
 * and the definition table against what Elixir's `@before_compile` sees.
 */
class InterpreterTest : SdkProbeTestCase(definitions = true) {
    override fun setUp() {
        super.setUp()

        exUnitOnQuoter()
    }

    fun testFromSource() = harness.withEex { assertRows(Source.SOURCE) }

    fun testFromDebugInfo() = harness.withEex { assertRows(Source.DBGI) }

    // A raise is the module's, or the file's, only where everything Elixir ran before it had an outcome the evaluator
    // produced. Each file's ending is Elixir's on 1.11.4 and 1.20.4, run.

    /** A block's statements before its last run before it, so a raise in one is the module's. */
    fun testARaiseInABlocksEarlierStatementIsTheModules() =
        assertFile(
            "defmodule A do\n  x = (raise ArgumentError; :ok)\n  @a raise(KeyError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise ArgumentError`"),
        )

    /** Elixir raises `KeyError` in the block, so the later raise stops. */
    fun testARaiseAfterABlocksEarlierStatementTheEvaluatorCannotRunStops() =
        assertFile(
            "defmodule A do\n  x = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end; :ok)\n  @a raise(ArgumentError)\nend",
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.A stopped `@a raise(ArgumentError)`",
        )

    /** A statement the evaluator can't run may have raised, as `Map.fetch!/2` does here. */
    fun testARaiseAfterAStatementTheEvaluatorCannotRunStops() =
        assertFile(
            "defmodule A do\n  :erlang.send(:erlang.self(), :decline)\n  receive do\n    :decline -> Map.fetch!(%{}, :k)\n    after 0 -> Map.fetch!(%{}, :k)\n  end\n  @a raise(ArgumentError)\nend",
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.A stopped `@a raise(ArgumentError)`",
        )

    /** A `case` the evaluator can't run may have raised, as its `Map.fetch!/2` does here. */
    fun testARaiseAfterACaseTheEvaluatorCannotRunStops() =
        assertFile(
            "defmodule A do\n  case (:erlang.send(:erlang.self(), :decline); receive do :decline -> %{} after 0 -> %{} end) do\n    m -> Map.fetch!(m, :k)\n  end\n  @a raise(ArgumentError)\nend",
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.A stopped `@a raise(ArgumentError)`",
        )

    /**
     * A module body's last expression is its value, which `defmodule` returns, so a map update there raises on every
     * OTP.
     */
    fun testAMapUpdateAsTheBodysLastExpressionIsTheModules() =
        assertFile(
            "defmodule A do\n  m = %{}\n  %{m | a: 1}\nend",
            raisedIn("Elixir.A", "Elixir.KeyError `%{m | a: 1}`"),
        )

    /**
     * A map update at a file's top level whose value is discarded raises where its map lacks a key from OTP 25.3.1, so
     * the module after it isn't compiled; before it the compiler drops the update.
     */
    fun testADiscardedTopLevelMapUpdateRaisesFromOtp25_3_1() =
        assertFile(
            "m = %{}\n%{m | a: 1}\ndefmodule A do\nend",
            if (MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(legLevel())) {
                "top error Elixir.KeyError `%{m | a: 1}`"
            } else {
                "top expanded\nmodule Elixir.A compiled"
            },
        )

    /** A `cond` reads its test even where nothing reads the `cond`'s value, so a map update there that lacks a key raises on every OTP. */
    fun testACondReadsItsTestWhereItsValueIsDiscarded() {
        val cond = "cond do %{m | missing: 0} -> :a end"

        assertFile(
            "defmodule A do\n  m = %{}\n  $cond\n  def f, do: 1\nend",
            raisedIn("Elixir.A", "Elixir.KeyError `$cond`") + " []",
            tables = true,
        )
    }

    /**
     * A `for` reads its generators, its filters, its options, and its body where it has an `into:` or a `reduce:`, even
     * where nothing reads the `for`'s value, so a map update there that lacks a key raises on every OTP.
     */
    fun testAForReadsItsGeneratorsFiltersOptionsAndCollectedBodyWhereItsValueIsDiscarded() {
        val fors = listOf(
            "for x <- %{m | missing: 0}, do: x",
            "for <<x <- %{m | missing: 0}>>, do: x",
            "for x <- [1], %{m | missing: 0}, do: x",
            "for x <- [1], into: %{m | missing: 0}, do: {x, x}",
            "for x <- [1], reduce: %{m | missing: 0}, do: (acc -> Map.put(acc, x, x))",
        )
        // The walk follows the body, so the update raises there.
        val bodies = listOf("for _ <- [1], into: [], do: %{m | missing: 0}", "for _ <- [1], reduce: 0, do: (_ -> %{m | missing: 0})")
        assertEquals(
            (fors.map { raisedIn("Elixir.A", "Elixir.KeyError `$it`") } + bodies.map { raisedIn("Elixir.A", "Elixir.KeyError `%{m | missing: 0}`") })
                .joinToString("\n\n") { "$it []" },
            (fors + bodies).joinToString("\n\n") { file("defmodule A do\n  m = %{}\n  $it\n  def f, do: 1\nend", tables = true) },
        )
    }

    /**
     * A `try` reads its body's value, and a `rescue` or `catch` clause's, even where nothing reads the `try`'s value, so
     * a map update there that lacks a key raises on every OTP.
     */
    fun testATryReadsItsBodyAndItsRescueOrCatchWhereItsValueIsDiscarded() {
        val tries = listOf(
            "try do %{m | missing: 0} after :ok end",
            "try do %{m | missing: 0} rescue _ in RuntimeError -> 2 end",
            "try do %{m | missing: 0} else _ -> 2 end",
            "try do raise \"x\" rescue _ -> %{m | missing: 0} end",
            "try do throw 1 catch _ -> %{m | missing: 0} end",
        )
        // In an `fn` the evaluator runs the `try` itself.
        val inFn = "unquote((fn -> try do throw 1 catch _ -> %{m | missing: 0} end; :g end).())"
        // The walk follows the bodies of a module body's `try`, so the update raises there.
        assertEquals(
            (tries.map { raisedIn("Elixir.A", "Elixir.KeyError `%{m | missing: 0}`") } + raisedIn("Elixir.A", "Elixir.KeyError `$inFn`"))
                .joinToString("\n\n") { "$it []" },
            (tries + "def $inFn(), do: 1").joinToString("\n\n") {
                file("defmodule A do\n  m = %{}\n  $it\n  def f, do: 1\nend", tables = true)
            },
        )
    }

    /**
     * A field read's receiver, the left of `andalso` and `orelse`, the map a map or struct update updates and a
     * bitstring's segments are read even where nothing reads the value they make, so a map update there that lacks a key
     * raises on every OTP.
     */
    fun testWhatAnOperatorReadsIsReadWhereItsValueIsDiscarded() {
        val reads = listOf(
            "%{m | missing: 0}.k",
            ":erlang.andalso(%{m | missing: 0}, true)",
            ":erlang.orelse(%{m | missing: 0}, true)",
            "%{%{m | missing: 0} | a: 1}",
            "%URI{%{m | missing: 0} | host: \"h\"}",
            "<<1, %{m | missing: 0}>>",
        )
        assertEquals(
            reads.joinToString("\n\n") { raisedIn("Elixir.A", "Elixir.KeyError `$it`") + " []" },
            reads.joinToString("\n\n") { file("defmodule A do\n  m = %{}\n  $it\n  def f, do: 1\nend", tables = true) },
        )
    }

    /**
     * A `with` discards the value of a clause that isn't a `<-`, so before OTP 25.3.1 a map update there that lacks a key
     * raises nothing, even where the `with`'s value is read.
     */
    fun testAWithDiscardsAClauseThatIsntAMatch() {
        assertFile(
            "defmodule A do\n  m = %{}\n  def unquote(with(%{m | missing: 0}, do: :g))(), do: 1\n  def f, do: 1\nend",
            if (MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(legLevel())) {
                raisedIn("Elixir.A", "Elixir.KeyError `unquote(with(%{m | missing: 0}, do: :g))`") + " []"
            } else {
                "top expanded\nmodule Elixir.A compiled [f/0 def, g/0 def]"
            },
            tables = true,
        )
    }

    /** A `case` the evaluator runs raises where Elixir does. */
    fun testACaseTheEvaluatorRunsThatRaisesIsTheModules() =
        assertFile(
            "defmodule A do\n  case Map.fetch!(%{}, :k) do\n    _ -> :ok\n  end\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.KeyError `case Map.fetch!(%{}, :k) do\n    _ -> :ok\n  end`"),
        )

    /** A statement no other unit runs is run by the evaluator where the body runs it. */
    fun testARaiseAfterAStatementTheEvaluatorRunsIsTheModules() =
        assertFile(
            "defmodule A do\n  f = fn _ -> 1 end\n  f.(1)\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )

    fun testAStatementTheEvaluatorRunsThatRaisesIsTheModules() =
        assertFile(
            "defmodule A do\n  f = fn _ -> raise KeyError end\n  f.(1)\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.KeyError `f.(1)`"),
        )

    fun testAFileMatchThatRaisesAfterAStatementTheEvaluatorRunsIsTheFilesError() =
        assertFile("x = 0\nf = fn _e -> x = 1 end\nf.(1)\n^x = 1", "top error Elixir.MatchError `^x = 1`")

    /** A match whose block ends in a definition the walk ran as its own unit holds that definition's value. */
    fun testARaiseAfterAMatchOfABlockEndingInADefinitionIsTheModules() =
        assertFile(
            "defmodule A do\n  x = (:ok\n  def f(y), do: y)\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )

    /** A `case` no clause of matches raises `CaseClauseError`, which `Exception.normalize/3` names from its clauses. */
    fun testACaseNoClauseMatchesIsTheModules() =
        assertFile(
            "defmodule A do\n  case 1 do\n    2 -> :ok\n  end\nend",
            raisedIn("Elixir.A", "Elixir.CaseClauseError `case 1 do\n    2 -> :ok\n  end`"),
        )

    /** A statement whose value the expansion knows ran with that outcome. */
    fun testARaiseAfterStatementsWithKnownValuesIsTheModules() =
        assertFile(
            "defmodule A do\n  alias Foo.Bar\n  import Kernel\n  require Integer\n  :ok\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )

    /** A port's output says where it raises, the macros it calls included, so a raise after it is the module's. */
    fun testARaiseAfterAPortsOutputIsTheModules() =
        assertFile(
            "defmodule A do\n  defexception [:reason]\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )

    /** A directive's value is its module, which a match takes. */
    fun testADirectiveInAMatchIsItsModule() =
        assertFile(
            "defmodule A do\n  Foo.Bar = alias Foo.Bar\n  Integer = require Integer\n  Kernel = import Kernel\n  @a raise(ArgumentError)\nend",
            raisedIn("Elixir.A", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )

    /** A decline in a nested module's body is one in the body around it. */
    fun testARaiseAfterANestedModulesDeclineStops() =
        assertFile(
            """
            defmodule Outer do
              defmodule Inner do
                _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end)
              end
              @a raise(ArgumentError)
            end
            """.trimIndent(),
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.Outer stopped `@a raise(ArgumentError)`\n  module Elixir.Outer.Inner compiled",
        )

    /** A decline in a module's body is one in the file, for the modules after it, of only modules or not. */
    fun testARaiseAfterAnEarlierModulesDeclineStops() {
        val modules = """
            defmodule A do
              _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end)
            end
            defmodule B do
              @a raise(ArgumentError)
            end
        """.trimIndent()
        val expected = "top unported `@a raise(ArgumentError)`\nmodule Elixir.A compiled\nmodule Elixir.B stopped `@a raise(ArgumentError)`"

        assertFile(modules, expected)
        assertFile("$modules\n:ok", expected)
    }

    /** A match of the file that raises is the file's error, and no module after it is compiled. */
    fun testAFileMatchThatRaisesIsTheFilesError() =
        assertFile("x = 1\n2 = x\ndefmodule M do\nend", "top error Elixir.MatchError `2 = x`")

    /** The checks after the body run after it, so after a decline they stop. */
    fun testAPostModuleCheckAfterADeclineStops() =
        assertFile(
            "defmodule A do\n  _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end)\n  def f, do: u()\nend",
            "top unported `u()`\nmodule Elixir.A stopped `u()`",
        )

    /** A nested module's name, body and checks are run after the outer body's statements before it. */
    fun testANestedModuleAfterADeclineStops() {
        val decline = "_ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end)"

        assertFile(
            "defmodule O do\n  $decline\n  defmodule nil do\n  end\nend",
            "top unported `defmodule nil do\n  end`\nmodule Elixir.O stopped `defmodule nil do\n  end`\n  module nil stopped `defmodule nil do\n  end`",
        )
        assertFile(
            "defmodule O do\n  $decline\n  defmodule I do\n    @x 1, 2\n  end\nend",
            "top unported `@x 1, 2`\nmodule Elixir.O stopped `@x 1, 2`\n  module Elixir.O.I stopped `@x 1, 2`",
        )
        assertFile(
            "defmodule O do\n  $decline\n  defmodule I do\n    def f, do: u()\n  end\nend",
            "top unported `u()`\nmodule Elixir.O stopped `u()`\n  module Elixir.O.I stopped `u()`",
        )
    }

    /** Elixir raises for a module that isn't being compiled, or another file's process may be compiling it. */
    fun testAWriteToAModuleNotBeingCompiledStops() =
        assertFile(
            "defmodule A do\n  Module.put_attribute(String, :a, 1)\n  @b raise(KeyError)\nend",
            "top unported `Module.put_attribute(String, :a, 1)`\nmodule Elixir.A stopped `Module.put_attribute(String, :a, 1)`",
        )

    /** A nested module the body may not run may not have written the attribute, so the body's read of it stops. */
    fun testAWriteFromANestedModuleTheBodyMayNotRunIsUnknown() =
        assertFile(
            """
            defmodule Outer do
              if $RECV_FALSE do
                defmodule Inner do
                  Module.put_attribute(Outer, :a, 1)
                end
              end
              def unquote(:"f#{Module.get_attribute(__MODULE__, :a)}")(), do: 1
            end
            """.trimIndent(),
            """
            top expanded
            module Elixir.Outer stopped `unquote(:"f#{Module.get_attribute(__MODULE__, :a)}")`
              module Elixir.Outer.Inner compiled
            """.trimIndent(),
        )

    /** A nested module the body may not run may not raise: the body stops where the walk lost Elixir's path. */
    fun testARaiseInANestedModuleTheBodyMayNotRunStops() =
        assertFile(
            """
            defmodule Outer do
              if $RECV_FALSE do
                defmodule Inner do
                  @a raise(KeyError)
                end
              end
              @a 1
            end
            """.trimIndent(),
            """
            top expanded
            module Elixir.Outer stopped `if $RECV_FALSE do
                defmodule Inner do
                  @a raise(KeyError)
                end
              end`
              module Elixir.Outer.Inner stopped `@a raise(KeyError)`
            """.trimIndent(),
        )

    /** A match's right side runs its earlier statements before the match nested in it, so a decline in one stops it. */
    fun testARaiseInAMatchNestedAfterAStatementTheEvaluatorCannotRunStops() =
        assertFile(
            "defmodule M do\n  x = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end; y = raise(ArgumentError))\nend",
            "top unported `y = raise(ArgumentError)`\nmodule Elixir.M stopped `y = raise(ArgumentError)`",
        )

    /** A list statement ending in `[h | t]` runs its head, so a decline there stops a later raise. */
    fun testARaiseAfterAnImproperListStatementStops() {
        val declines = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end)"

        assertFile(
            "defmodule A do\n  [$declines | []]\n  @a raise(ArgumentError)\nend",
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.A stopped `@a raise(ArgumentError)`",
        )
        assertFile("x = 0\n[$declines | []]\n^x = 1", "top unported `^x = 1`")
    }

    /** `_ = for ...` runs its `for`, so a decline there stops a later raise. */
    fun testARaiseAfterADiscardedForStops() =
        assertFile(
            "defmodule A do\n  _ = for x <- [:k] do\n    :erlang.send(:erlang.self(), :decline)\n    receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end\n  end\n  @a raise(ArgumentError)\nend",
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.A stopped `@a raise(ArgumentError)`",
        )

    /**
     * Elixir raises in a module that stops, so no later raise is the file's for certain. It ends the file all the same:
     * Elixir ran nothing after it if it ran the file as the expander did, so no module after it is compiled.
     */
    fun testARaiseAfterAModuleThatStopsStopsAndEndsTheFile() {
        val stopped = "defmodule A1 do\n  Module.put_attribute(String, :a, 1)\nend"
        val a1 = "module Elixir.A1 stopped `Module.put_attribute(String, :a, 1)`"

        assertFile("$stopped\nx = raise KeyError\ndefmodule C do\n  def f, do: 1\nend", "top unported `x = raise KeyError`\n$a1")
        assertFile(
            "$stopped\ndefmodule B2 do\n  @a raise(KeyError)\nend\ndefmodule C do\n  def f, do: 1\nend",
            "top unported `@a raise(KeyError)`\n$a1\nmodule Elixir.B2 stopped `@a raise(KeyError)`",
        )
    }

    /**
     * A raise after a decline isn't the module's for certain, but it ends the module's run as a raise does, and the
     * file's, or the module's it is nested in as a statement: nothing after it ran if Elixir ran the body as the
     * expander did.
     */
    fun testARaiseThatMayNotBeTheModulesEndsItsRun() {
        val declines = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> :ok after 0 -> :ok end)"

        assertFile(
            "defmodule A do\n  $declines\n  raise ArgumentError\nend\ndefmodule C do\n  defstruct [:x]\nend",
            "top unported `raise ArgumentError`\nmodule Elixir.A stopped `raise ArgumentError`",
        )
        assertFile(
            "defmodule A do\n  def target(a), do: a\n  defmodule I do\n    $declines\n    raise ArgumentError\n  end\n  def after_it, do: 1\nend",
            "top unported `raise ArgumentError`\nmodule Elixir.A stopped `raise ArgumentError`\n  module Elixir.A.I stopped `raise ArgumentError`",
        )
        // A module that stopped before the nested raise keeps its first stop, and its run still ends.
        assertFile(
            "defmodule O5 do\n  Module.put_attribute(String, :a, 1)\n  defmodule I do\n    @a raise(ArgumentError)\n  end\n  def f, do: 1\nend\ndefmodule P do\nend",
            "top unported `Module.put_attribute(String, :a, 1)`\nmodule Elixir.O5 stopped `Module.put_attribute(String, :a, 1)`\n  module Elixir.O5.I stopped `@a raise(ArgumentError)`",
        )
    }

    /**
     * An error that reads what an unordered unit may have changed isn't the module's for certain: the table entry
     * Elixir never stored. The module stops there, and as the project is taken to compile, the run goes on: the module
     * that reads its struct, which isn't readable, stops.
     */
    fun testAnErrorAfterAnUnorderedUnitStopsAndTheRunGoesOn() {
        val b = "defmodule B do\n  def g, do: %A{}\nend"
        val stopsB = "\nmodule Elixir.B stopped `%A{}`"

        assertFile(
            "defmodule A do\n  defstruct [:x]\n  if $RECV_FALSE do\n    defmacro f, do: 1\n  end\n  def f, do: 2\nend\n$b",
            "top expanded\nmodule Elixir.A stopped `def f, do: 2`$stopsB",
        )
        assertFile(
            "defmodule A do\n  def f, do: 1\n  defoverridable f: 0\n  if $RECV_FALSE do\n    defmacro f, do: 1\n  end\n  def g, do: 2\nend\n$b",
            "top expanded\nmodule Elixir.A stopped `defmacro f, do: 1`$stopsB",
        )
        // From 1.15 the error in `g`'s body is reported, so the module raises once its body has run if Elixir stores
        // `g`. Before, it raises where it is, in a definition Elixir may not store, so the module only stops there.
        val stacktrace = "if $RECV_FALSE do\n    def g, do: __STACKTRACE__\n  end"

        assertFile(
            "defmodule A do\n  defstruct [:x]\n  $stacktrace\nend\n$b",
            if (FUNCTION_ERRORS_CONTINUE.isSufficient(legLevel())) {
                "top expanded\nmodule Elixir.A stopped `__STACKTRACE__`$stopsB"
            } else {
                "top expanded\nmodule Elixir.A stopped `$stacktrace`\nmodule Elixir.B stopped `%A{}`"
            },
        )
    }

    /** A function the module body calls writes its attribute, so a later read is what it wrote, as in Elixir. */
    fun testAnAttributeACalledFunctionWritesIsReadAfterIt() =
        assertFile(
            "defmodule H do\n  def set(m), do: Module.put_attribute(m, :x, :ok)\nend\n" +
                "defmodule A do\n  defstruct [:x]\n  @x :bad\n  H.set(__MODULE__)\n  :ok = @x\nend\n" +
                "defmodule B do\n  def g, do: %A{}\nend",
            "top expanded\nmodule Elixir.H compiled\nmodule Elixir.A compiled\nmodule Elixir.B compiled",
        )

    /** `:os.type/0` is the OS the file's SDK runs as. */
    fun testAnOsTypeIsTheOsTheSdkRunsAs() {
        val cases = mapOf(
            OS.Windows to "nt/0 def, win32/0 def",
            OS.macOS to "darwin/0 def, unix/0 def",
            OS.Linux to "linux/0 def, unix/0 def",
            OS.FreeBSD to "freebsd/0 def, unix/0 def",
        )

        for ((os, names) in cases) {
            assertEquals("$os", "top expanded\nmodule Elixir.A compiled [$names]", file(OS_TYPE, tables = true, run = RunInputs(os = os)))
        }
    }

    /** An OS no `os:type/0` clause names, and a run that has none, are not known, so the type is not either. */
    fun testAnOsTypeNobodyKnowsIsNotKnown() {
        for (os in listOf(OS.Other, null)) {
            assertEquals("$os", "top expanded\nmodule Elixir.A stopped `unquote(family)` []", file(OS_TYPE, tables = true, run = RunInputs(os = os)))
        }
    }

    /** `:file.get_cwd/0` is the directory the file is compiled in, which is not known without a file and its directory. */
    fun testTheWorkingDirectoryIsTheFilesCompileDirectory() {
        val code = "defmodule A do\n" +
            "  {:ok, cwd} = :file.get_cwd()\n" +
            "  def unquote(:erlang.binary_to_atom(:unicode.characters_to_binary(cwd), :utf8))(), do: 1\n" +
            "end"
        val stopped = "top expanded\nmodule Elixir.A stopped `unquote(:erlang.binary_to_atom(:unicode.characters_to_binary(cwd), :utf8))` []"

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [/proj/0 def]",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
        assertEquals(stopped, file(code, tables = true, run = RunInputs(OS.Linux, FILE)))
        assertEquals(stopped, file(code, tables = true, run = RunInputs(OS.Linux, null, directories = { "/proj" })))
    }

    /** A call that declined may have changed the directory, so the directory after it is not known. */
    fun testTheWorkingDirectoryAfterADeclinedCallIsUnknown() {
        val code = "defmodule A do\n" +
            "  :file.set_cwd(\"/other\")\n" +
            "  {:ok, cwd} = :file.get_cwd()\n" +
            "  def unquote(:erlang.binary_to_atom(:unicode.characters_to_binary(cwd), :utf8))(), do: 1\n" +
            "end"

        assertEquals(
            "top expanded\nmodule Elixir.A stopped `unquote(:erlang.binary_to_atom(:unicode.characters_to_binary(cwd), :utf8))` []",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
    }

    /** A macro whose code declined may have changed the directory a later module reads. */
    fun testTheWorkingDirectoryAfterAMacroThatDeclinedIsUnknown() {
        val code = DECLINING_MACRO + CWD_MODULE

        assertEquals(
            "top expanded\n$DECLINING_MACRO_ENDED\nmodule Elixir.B stopped `$CWD_NAME` []",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
    }

    /** A decline in a call a macro's code makes in tail position names that call, not the macro. */
    fun testATailCalledFunctionIsTheOrigin() {
        val code = "defmodule M do\n  defmacro m(x), do: f(x)\n\n  defp f(x) do\n    receive do\n      y -> {x, y}\n" +
            "    end\n  end\nend\ndefmodule A do\n  require M\n  M.m(1)\nend\n"

        assertEquals("receive in 'Elixir.M':f(1)", lastModule(code).opaque.single().declined)
    }

    /** A call that declines in a later part of a value is not named for the part that declined first. */
    fun testALaterPartsCallIsNotTheOrigin() {
        val code = "defmodule M do\n  defmacro m(x) do\n    {receive do\n      y -> y\n    end, :erlang.send(x, :go)}\n" +
            "  end\nend\ndefmodule A do\n  require M\n  M.m(:sink)\nend\n"

        assertEquals("receive in 'Elixir.M':m(sink)", lastModule(code).opaque.single().declined)
    }

    /** A `try` that takes a raise declines for its `after`, so it names the call that declined there. */
    fun testAnAftersCallIsTheOriginOfATryThatTookItsRaise() {
        val code = raisingInto("try do\n        f.()\n      after\n        m.go()\n      end")

        assertEquals("an `after` a raise a `try` took passed in 'Elixir.A':go()", lastModule(code).written?.declined)
    }

    /** A later `after`'s call is not named for the `after` that declined first. */
    fun testALaterAftersCallIsNotTheOrigin() {
        val code = raisingInto(
            "try do\n        try do\n          f.()\n        after\n          receive do\n            y -> y\n" +
                "          end\n        end\n      after\n        m.go()\n      end",
        )

        assertEquals(
            "an `after` a raise a `try` took passed in 'Elixir.Callee':g('Elixir.A',#Function<closure/0>)",
            lastModule(code).written?.declined,
        )
    }

    /**
     * `String.replace/3` of a value not known recurses over its matches until a call repeats, whose value may be any
     * module being compiled, so a decline on the result may have written the module, as `phoenix_live_reload`'s
     * `Phoenix.LiveReloader` interpolates `File.read!/1`'s.
     */
    fun testADeclineOnARepeatedReplacesResultMayHaveWrittenTheModule() {
        val code = "defmodule A do\n  s = if(Process.whereis(:init) != nil, do: \"x//y\", else: :x)\n" +
            "  @html \"#{String.replace(s, \"//\", \"/\")}\"\nend\n"

        assertEquals("an unknown value in 'Elixir.String.Chars':to_string(#Unknown)", lastModule(code).written?.declined)
    }

    /** `elixir_config:get/2` of a key not known may return its default, so a decline on the result holds the module. */
    fun testADeclineOnAConfigReadsDefaultMayHaveWrittenTheModule() {
        val code = "defmodule A do\n  k = if(Process.whereis(:init) != nil, do: :a, else: :b)\n" +
            "  @x \"#{:elixir_config.get(k, __MODULE__)}\"\nend\n"

        assertEquals("an unknown value in 'Elixir.String.Chars':to_string(#Unknown)", lastModule(code).written?.declined)
    }

    /** `elixir_config:static/1` returns `ok`, never its argument, so its decline holds no module. */
    fun testAConfigStaticDeclineHoldsNoModule() =
        assertDeclineHoldsNoModule("defmodule A do\n  :elixir_config.static(%{a: __MODULE__})\nend\n")

    /** `erlang:list_to_integer/1` returns a number, never its argument, so a decline on its result holds no module. */
    fun testADeclineOnAListToIntegersResultHoldsNoModule() =
        assertDeclineHoldsNoModule(
            "defmodule A do\n  k = if(Process.whereis(:init) != nil, do: __MODULE__, else: [?1])\n" +
                "  @x \"#{:erlang.list_to_integer(k)}\"\nend\n",
        )

    /** `erlang:list_to_integer/1` of more digits than iodata is read for declines, where ERTS reads the list as iodata. */
    fun testAListToIntegerOfTooManyDigitsDeclines() {
        val digits = "[${"49,".repeat(31)}...]"

        assertDeclines(
            "l = :lists.duplicate(700_000, ?1)\n    :erlang.list_to_integer(l ++ l)",
            "iodata or chardata of over 1048576 elements in erlang:list_to_integer($digits)",
        )
    }

    /** `unicode_util:gc/1` of chardata that shares its lists past what a walk of it opens declines. */
    fun testAGcOfChardataSharedPastWhatItOpensDeclines() {
        val chardata = "[[[[[[[[[[[[[[[[[[[[[[],[]],[[],[]]],[[[],[]],[[],...]]]]]]]]]]]]]]]]]]]]]"

        assertDeclines(
            ":unicode_util.gc(Enum.reduce(1..21, [], fn _, a -> [a, a] end))",
            "unicode_util:gc/1 of chardata of over 1048576 elements in unicode_util:gc($chardata)",
        )
    }

    /** `erlang:binary_to_integer/1` of more digits than a run parses declines, where ERTS answers. */
    fun testABinaryToIntegerOfTooManyDigitsDeclines() =
        assertDeclines(
            ":erlang.binary_to_integer(:binary.copy(\"1\", 1_100_000))",
            "binary_to_integer/1 of #Bin<1100000>, past 1048576 digits in erlang:binary_to_integer(#Bin<1100000>)",
        )

    /** `erlang:binary_to_integer/2` of an integer near the VM's largest declines, where ERTS may be `system_limit`. */
    fun testABinaryToIntegerNearTheLargestIntegerDeclines() =
        assertDeclines(
            ":erlang.binary_to_integer(:binary.copy(\"1\", 4_194_200), 2)",
            "binary_to_integer/2 of #Bin<4194200>, near the VM's largest integer in erlang:binary_to_integer(#Bin<4194200>,2)",
        )

    /** `erlang:binary_to_integer/1` of text with a sign past its first character declines, where ERTS may read a segment's sign. */
    fun testABinaryToIntegerWithAnInnerSignDeclines() =
        assertDeclines(
            ":erlang.binary_to_integer(\"${"1".repeat(10)}+${"1".repeat(49)}\")",
            "binary_to_integer/1 of #Bin<60>, holding a sign past its first character in erlang:binary_to_integer(#Bin<60>)",
        )

    /** Before [INTEGERS_UP_TO_4_MBIT], `erlang:binary_to_integer/1` of many digits declines, as the patch release decides. */
    fun testABinaryToIntegerOfManyDigitsBefore4MbitDeclines() =
        assertDeclines(
            ":erlang.binary_to_integer(:binary.copy(\"1\", 1_300_000))",
            "an integer whose limit depends on the OTP patch release in erlang:binary_to_integer(#Bin<1300000>)",
            legLevel(otp = "24.3.4.6"),
        )

    // The texts of the `native:` rows pinned DECLINED.

    fun testAReCompileOfAnAtomDeclines() = assertDeclines(":re.compile(:a, [])", "re:compile/2 of a in re:compile(a,[])")

    fun testAReCompileOfACodePointPastAByteDeclines() = assertDeclines(":re.compile(${charlist("😀")}, [])", "re:compile/2 of [128512] in re:compile([128512],[])")

    fun testAReCompileOfAListHoldingABinaryNotUtf8Declines() = assertDeclines(":re.compile([<<255>>], [:unicode])", "re:compile/2 of [#Bin<1>] in re:compile([#Bin<1>],[unicode])")

    fun testAReRunOfAnAtomDeclines() = assertDeclines(":re.run(:a, \"a\", [])", "re:run/3 of a in re:run(a,#Bin<1>,[])")

    fun testAReRunOfAnIntegerPastAByteDeclines() = assertDeclines(":re.run([256], \"a\", [])", "re:run/3 of [256] in re:run([256],#Bin<1>,[])")

    fun testAReRunOfABinaryNotUtf8Declines() = assertDeclines(":re.run([<<255>>], \"a\", [:unicode])", "re:run/3 of [#Bin<1>] in re:run([#Bin<1>],#Bin<1>,[unicode])")

    fun testAReRunWithAPatternNotUtf8Declines() =
        assertDeclines(":re.run(\"a\", [<<255>>], [:unicode])", "re:run/3 with the pattern [#Bin<1>] in re:run(#Bin<1>,[#Bin<1>],[unicode])")

    fun testAReRunWithAPatternOfAnotherTagDeclines() = assertDeclines(
            ":re.run(\"a\", {:other, 0, 0, 0, \"x\"}, [])",
            "re:run/3 with the pattern {other,0,0,0,#Bin<1>} in re:run(#Bin<1>,{other,0,0,0,#Bin<1>},[])",
        )

    fun testAReRunWithAnExportedPatternDeclines() =
        assertDeclines(
            ":re.run(\"baa\", {:re_exported_pattern, \"h\", \"b\", \"o\", []}, [])",
            "re:run/3 with the pattern {re_exported_pattern,#Bin<1>,#Bin<1>,#Bin<1>,[]} in " +
                "re:run(#Bin<3>,{re_exported_pattern,#Bin<1>,#Bin<1>,#Bin<1>,[]},[])",
        )

    fun testAPutCharsToAnotherDeviceDeclines() = assertDeclines(":io.put_chars(:other, \"x\")", "the result isn't quoted or is too large to copy in 'Elixir.M':m()")

    fun testAPersistentTermGetOfAnotherKeyDeclines() =
        assertDeclines(":persistent_term.get(:other, :none)", "persistent_term.get/2's clauses aren't known in persistent_term:get(other,none)")

    fun testAProcessDictionaryGetOfAnotherKeyDeclines() = assertDeclines(":erlang.get(:other)", "erlang:get/1 isn't a native in erlang:get(other)")

    fun testASystemInfoOfAnotherItemDeclines() = assertDeclines(":erlang.system_info(:wordsize)", "erlang:system_info/1 of wordsize in erlang:system_info(wordsize)")

    fun testAReImportOfAnotherTagDeclines() =
        assertDeclines(
            ":re.import({:re_pattern, 0, 0, 0, \"x\"})",
            "re:import/1 of {re_pattern,0,0,0,#Bin<1>} in re:import({re_pattern,0,0,0,#Bin<1>})",
            legLevel(otp = "28.1"),
        )

    fun testAnIsRecord1BeforeOtp29Declines() = assertDeclines(
            ":erlang.is_record(%{a: 1})",
            "erlang:is_record/1 before OTP 29 in erlang:is_record(#{a => 1})",
            legLevel(otp = "28.4"),
        )

    fun testAReRunOfAPatternTheRunBuildsRunsInATryWhereElixirRaises() =
        assertRuns("try do\n      _ = :re.run(\"a\", {:re_pattern, 0, 0, 0, \"x\"}, [])\n      :ok\n    rescue\n      _ -> :raised\n    end")

    /** From OTP 28.1. */
    fun testAReImportOfAnExportedPatternTheRunBuildsRunsInATryWhereElixirRaises() =
        assertRuns(
            "try do\n      _ = :re.import({:re_exported_pattern, \"h\", \"b\", \"o\", []})\n      :ok\n    rescue\n      _ -> :raised\n    end",
            legLevel(otp = "28.1"),
        )

    /** A macro's 200 `if`s over a value not known take 400 arms, more than a run takes. */
    fun testTwoHundredIfsOverAValueNotKnownDecline() =
        assertDeclines(
            "x = Process.whereis(:init)\n    for _ <- 1..200, do: if(x, do: 1, else: 2)\n    :ok",
            "more arms over values not known than a run takes in 'Elixir.M':m()",
        )

    /**
     * A row decides each call of its name/arity: it answers, declines with its own text, or runs the module's clauses,
     * never two of these. A version 1 set's clauses hash an element with `erlang:phash/2`, which isn't a native.
     */
    fun testAVersion1SetsFromListDeclinesAtPhash() =
        assertDeclines(":sets.from_list([1], version: 1)", "erlang:phash/2 isn't a native in erlang:phash(1,16)")

    fun testRandUniformOfZeroDeclines() = assertDeclines(":rand.uniform(0)", "rand:uniform/1 of 0 in rand:uniform(0)")

    /** `rand:uniform/1` takes any positive integer, a bignum among them. */
    fun testRandUniformOfABignumRuns() = assertRuns("_ = :rand.uniform(576460752303423488)\n    :ok")

    fun testCryptoStrongRandBytesOfANegativeDeclines() =
        assertDeclines(":crypto.strong_rand_bytes(-1)", "crypto:strong_rand_bytes/1 of -1 in crypto:strong_rand_bytes(-1)")

    /** `strong_rand_bytes_nif` refuses a size past `INT_MAX` (`crypto/c_src/rand.c:34`). */
    fun testCryptoStrongRandBytesPastIntMaxDeclines() =
        assertDeclines(
            ":crypto.strong_rand_bytes(2147483648)",
            "crypto:strong_rand_bytes/1 of 2147483648 in crypto:strong_rand_bytes(2147483648)",
        )

    fun testInitGetArgumentOfABinaryDeclines() =
        assertDeclines(":init.get_argument(\"x\")", "init:get_argument/1 of #Bin<1> in init:get_argument(#Bin<1>)")

    fun testErlangError3BeforeOtp24Declines() =
        assertDeclines(
            ":erlang.error(:x, [], [])",
            "erlang:error/3 before OTP 24 in erlang:error(x,[],[])",
            legLevel(otp = "23.3.4.20"),
        )

    /** A call of an export the compiler adds, which has no clauses, declines naming it as `f/a`. */
    fun testACallOfAnExportWithNoClausesDeclinesNamingIt() =
        assertDeclines(
            "Enum.module_info()",
            "Elixir.Enum exports module_info/0, whose clauses aren't read in 'Elixir.Enum':module_info()",
        )

    /** A call of a stub an Erlang module exports, whose clauses only raise `nif_error`, declines naming it. */
    fun testACallOfAnErlangStubDeclinesNamingIt() =
        assertDeclines(
            ":re.inspect(Process.whereis(:init), :namelist)",
            "re.inspect/2's clauses aren't known in re:inspect(#Unknown,namelist)",
        )

    /** A local call of an Erlang function whose every clause ends in `erlang:nif_error/1,2` declines naming it. */
    fun testALocalCallOfAnErlangStubDeclinesNamingIt() =
        assertEquals(
            "stubbed.stub/1's clauses aren't known in stubbed:stub(1)",
            declinedWith(
                ":stubbed.calls_stub(1)",
                "stubbed",
                "-module(stubbed).\n-export([calls_stub/1]).\n\ncalls_stub(X) -> stub(X).\n\nstub(_) -> erlang:nif_error(undef).\n",
            ),
        )

    /**
     * A local call of an Erlang function holding a form with no rule declines naming it, as
     * [testALocalCallOfAnErlangStubDeclinesNamingIt] does: a strict generator, from [OTP_28].
     */
    fun testALocalCallOfAnErlangFunctionWithNoRuleDeclinesNamingIt() {
        if (legLevel().otp!! < OTP_28) return

        assertEquals(
            "no_rule.no_rule/1's clauses aren't known in no_rule:no_rule([1])",
            declinedWith(
                ":no_rule.calls_no_rule([1])",
                "no_rule",
                "-module(no_rule).\n-export([calls_no_rule/1]).\n\ncalls_no_rule(L) -> no_rule(L).\n\nno_rule(L) -> [X || X <:- L].\n",
            ),
        )
    }

    /**
     * An Erlang module's local call of `module_info/1`, which the compiler adds after it saves the abstract code, calls
     * the module's own, declining naming it as it has no clauses.
     */
    fun testALocalCallOfModuleInfoCallsTheModulesOwn() =
        assertEquals(
            "mi exports module_info/1, whose clauses aren't read in mi:module_info(module)",
            declinedWith(":mi.f()", "mi", "-module(mi).\n-export([f/0]).\n\nf() -> module_info(module).\n"),
        )

    /** As [testALocalCallOfModuleInfoCallsTheModulesOwn], through `fun module_info/1`. */
    fun testALocalFunOfModuleInfoIsTheModulesOwn() =
        assertEquals(
            "mi exports module_info/1, whose clauses aren't read in mi:module_info(module)",
            declinedWith(":mi.g()", "mi", "-module(mi).\n-export([g/0]).\n\ng() -> (fun module_info/1)(module).\n"),
        )

    /** Why a macro whose body is [call] declines, where the Erlang module [module] that [source] defines is compiled. */
    private fun declinedWith(call: String, module: String, source: String): String? {
        val copies = copies(mapOf(module to erlangBeam(module, source)))

        return declined(
            call,
            legLevel(),
            exports = exportsOver(copies),
            clauses = clausesOver(copies),
        )
    }

    /**
     * A filter `is_record/2` whose record isn't an atom calls `erlang:is_record/2`, which no native answers, and its decline
     * isn't the filter failing. `erl_lint` takes it from [OTP_28_1].
     */
    fun testAFilterIsRecordOfATagNotAnAtomDeclines() {
        if (legLevel().otp!! < OTP_28_1) return

        assertEquals(
            listOf("erlang:is_record/2 isn't a native in erlang:is_record(a,1)"),
            listOf("is_record(Y, 1)", "erlang:is_record(Y, 1)").map {
                declinedWith(":tag.f(:a)", "tag", "-module(tag).\n-export([f/1]).\n\nf(X) -> [Y || Y <- [X], $it].\n")
            }.distinct(),
        )
    }

    /** A call of a macro by `apply/3` declines naming it as `f/a`. */
    fun testAMacroAppliedDeclinesNamingIt() =
        assertDeclines(
            "apply(Kernel, :if, [true, [do: 1]])",
            "calls the macro Elixir.Kernel.if/2 in 'Elixir.Kernel':if(true,[{do,1}])",
        )

    /** A macro whose body is [call], expanded at [level], declines with [declined]. */
    private fun assertDeclines(call: String, declined: String, level: ElixirLanguageLevel = legLevel()) =
        assertEquals(declined, declined(call, level))

    /** A macro whose body is [call], expanded on [os], declines in a call of [callee] as a run's arms run out. */
    private fun assertStopsAtTheBudgetIn(call: String, callee: String, os: OS? = null) {
        val declined = declined(call, legLevel(), os)

        assertTrue("$declined", declined?.startsWith("more arms over values not known than a run takes in $callee(") == true)
    }

    /** A macro whose body is [call], expanded at [level], runs to its end, and the module calling it compiles. */
    private fun assertRuns(call: String, level: ElixirLanguageLevel = legLevel()) {
        val module = macroModule(call, level)

        assertEquals(emptyList<String?>(), module.opaque.map { it.declined })
        assertEquals(Ended.Compiled, module.ended)
    }

    /**
     * The module that calls a macro whose body is [call], expanded at [level] on [os]. It is expanded on the expander's
     * threads, as a project's modules are, so a recursion has their stack.
     */
    private fun macroModule(
        call: String,
        level: ElixirLanguageLevel,
        os: OS? = null,
        exports: Exports = appExports,
        clauses: ModuleClauses.Lookup = sdk,
    ): ExpansionResult {
        val code = "defmodule M do\n  defmacro m do\n    $call\n  end\nend\ndefmodule A do\n  require M\n  M.m()\nend\n"

        return ExpanderThreads.hop { expandedModules(code, level, os, exports, clauses) }.last()
    }

    /** Why a macro whose body is [call], expanded at [level] on [os], declines ([macroModule]). */
    private fun declined(
        call: String,
        level: ElixirLanguageLevel,
        os: OS? = null,
        exports: Exports = appExports,
        clauses: ModuleClauses.Lookup = sdk,
    ): String? = macroModule(call, level, os, exports, clauses).opaque.singleOrNull()?.declined

    /** What `io_lib_format:count_small/2` counts of a value not known isn't known, and `build/2` recurs on it to the budget. */
    fun testIoLibFormatOverAValueNotKnownDeclines() =
        assertStopsAtTheBudgetIn(":io_lib.format(~c\"~c\", [Process.whereis(:init)])", "io_lib_format:build")

    /** `filename:join/1` of a list whose tail isn't known calls itself on it to the budget. */
    fun testFilenameJoinOfAPathNotKnownDeclines() =
        assertStopsAtTheBudgetIn(":filename.join([~c\"/lib\" | Process.whereis(:init)])", "filename:join", OS.Linux)

    /** `lists:seq/3` from a start not known isn't known, and a macro that gives such a value declines. */
    fun testListsSeqFromAStartNotKnownDeclines() =
        assertDeclines(":lists.seq(Process.whereis(:init), 10, 1)", "the result isn't quoted or is too large to copy in 'Elixir.M':m()")

    /**
     * `Code.string_to_quoted/1` of a text that tokenizes declines where `elixir:string_to_quoted/5` keeps the parser's
     * state in the process dictionary, which no native answers: a call.
     */
    fun testStringToQuotedOfACallDeclinesAtTheParsersState() =
        assertDeclines("Code.string_to_quoted(\"foo(1, bar)\")", parsersStatePut())

    /** As [testStringToQuotedOfACallDeclinesAtTheParsersState], a `do` block. */
    fun testStringToQuotedOfADoBlockDeclinesAtTheParsersState() =
        assertDeclines("Code.string_to_quoted(\"if a do\\n  b\\nend\")", parsersStatePut())

    /** On OTP 29 `unicode_util`'s guards are the stub `erlang:is_integer/3`. */
    fun testTokenizingAnIdentifierPastAsciiRunsBeforeOtp29() {
        val level = legLevel()
        val declined = "erlang:is_integer/3 isn't a native in erlang:is_integer(233,0,255)"
            .takeIf { IS_INTEGER_RANGE_GUARD.isSufficient(level) }

        val call = ":elixir_tokenizer.tokenize(String.to_charlist(\"é_ü = 名前\"), 1, 1, [])\n    :ok"

        if (declined == null) assertRuns(call, level) else assertDeclines(call, declined, level)
    }

    /**
     * The decline at the first `erlang:put/2` of `elixir:string_to_quoted/5` on the leg: of the parser's warnings from
     * [ELIXIR_1_20_0_RC_2], of the file it names under another key from [ELIXIR_1_13_2], and under its first key before.
     */
    private fun parsersStatePut(): String {
        val elixir = legLevel().elixir
        val put = when {
            elixir >= ELIXIR_1_20_0_RC_2 -> "elixir_parser_warnings,[]"
            elixir >= ELIXIR_1_13_2 -> "elixir_parser_warning_file,#Bin<6>"
            else -> "elixir_parser_file,#Bin<6>"
        }

        return "erlang:put/2 isn't a native in erlang:put($put)"
    }

    /** A file whose module `A` passes `Callee.g/2` a closure that raises, which `g` runs as [body], under a `rescue`. */
    private fun raisingInto(body: String) =
        "defmodule Callee do\n  def g(m, f) do\n    try do\n      $body\n    rescue\n      _ -> :ok\n    end\n  end\nend\n" +
            "defmodule A do\n  Callee.g(__MODULE__, fn ->\n    defmodule M do\n      hd([])\n    end\n  end)\nend\n"

    private fun lastModule(code: String): ExpansionResult = expandedModules(code).last()

    /** A decline in [code]'s last module holds no module, so it leaves no text: the module compiles, uncertain. */
    private fun assertDeclineHoldsNoModule(code: String) {
        val module = lastModule(code)

        assertEquals(Ended.Compiled to false, module.ended to module.certain)
        assertNull(module.written)
    }

    /** A module that stopped may have run code after the stop that changed the directory a later module reads. */
    fun testTheWorkingDirectoryAfterAStoppedModuleIsUnknown() {
        val code = "defmodule A do\n  [~D[2024-01-01 C]]\nend\n$CWD_MODULE"

        assertEquals(
            "top expanded\nmodule Elixir.A stopped `~D[2024-01-01 C]` []\nmodule Elixir.B stopped `$CWD_NAME` []",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
    }

    /** An arm whose test declined and is passed over may have run code that changed the directory. */
    fun testTheWorkingDirectoryAfterAPassedOverArmIsUnknown() {
        val code = "defmodule A do\n  cond do\n    :file.set_cwd(\"/other\") == :ok -> :erlang.error(:x)\n    true -> :ok\n  end\n" +
            "  {:ok, cwd} = :file.get_cwd()\n  def $CWD_NAME(), do: 1\nend"

        assertEquals(
            "top expanded\nmodule Elixir.A stopped `$CWD_NAME` []",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
    }

    /** A loop that goes on past an iteration that declined leaves the directory unknown too. */
    fun testTheWorkingDirectoryAfterALoopWhoseIterationDeclinedIsUnknown() {
        val code = "defmodule A do\n  x = for i <- [1, 2], do: (:file.set_cwd(\"/other\"); i)\n  y = Enum.map([1], fn i -> :file.set_cwd(\"/other\"); i end)\n  def f, do: unquote(x ++ y)\nend\n$CWD_MODULE"

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [f/0 def]\nmodule Elixir.B stopped `$CWD_NAME` []",
            file(code, tables = true, run = RunInputs(OS.Linux, FILE, directories = { "/proj" })),
        )
    }

    /** `get_compiler_option(:parser_options)` is known in a run where nothing has run that the expander doesn't follow. */
    fun testTheParserOptionsAreKnown() =
        assertFile(PARSER_OPTIONS_MODULE, "top expanded\nmodule Elixir.B compiled [listed/0 def]", tables = true)

    /** A call that declined may have set the compiler's options, so the `parser_options` after it are not known. */
    fun testTheParserOptionsAfterADeclinedCallAreUnknown() =
        assertFile(
            "defmodule A do\n  :file.set_cwd(\"/other\")\nend\n$PARSER_OPTIONS_MODULE",
            "top expanded\nmodule Elixir.A compiled []\nmodule Elixir.B stopped `$PARSER_OPTIONS_NAME` []",
            tables = true,
        )

    /** A macro whose code declined may have set the options a later module reads. */
    fun testTheParserOptionsAfterAMacroThatDeclinedAreUnknown() =
        assertFile(
            "$DECLINING_MACRO$PARSER_OPTIONS_MODULE",
            "top expanded\n$DECLINING_MACRO_ENDED\nmodule Elixir.B stopped `$PARSER_OPTIONS_NAME` []",
            tables = true,
        )

    /** A relative name is read from the directory the file is compiled in, which is not known without a file. */
    fun testARelativeNameIsReadFromTheFilesCompileDirectory() {
        val code = "defmodule A do\n" +
            "  {:ok, text} = :file.read_file(\"text.txt\")\n" +
            "  def unquote(:erlang.binary_to_atom(binary_part(text, 0, 4), :utf8))(), do: 1\n" +
            "end"
        val files = parsing(legLevel())

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [some/0 def]",
            file(code, tables = true, run = RunInputs(OS.CURRENT, FILE, directories = { FILES }, files = files)),
        )
        assertEquals(
            "top expanded\nmodule Elixir.A stopped `unquote(:erlang.binary_to_atom(binary_part(text, 0, 4), :utf8))` []",
            file(code, tables = true, run = RunInputs(OS.CURRENT, null, directories = { FILES }, files = files)),
        )
    }

    /**
     * A relative wildcard lists from the directory the file is compiled in, or from the working directory it is given,
     * and gives each match relative to it, as Elixir's compile in [FILES] does; without a file it isn't known.
     */
    fun testARelativeWildcardListsFromTheFilesCompileDirectory() {
        val head = { wildcard: String -> "unquote(:erlang.binary_to_atom(Enum.join($wildcard, \" \"), :utf8))" }
        val files = parsing(legLevel())
        val compiled = { wildcard: String, path: String? ->
            file("defmodule A do\n  def ${head(wildcard)}(), do: 1\nend", tables = true, run = RunInputs(OS.CURRENT, path, directories = { FILES }, files = files))
        }

        for ((wildcard, matches) in listOf(
            "Path.wildcard(\"tree/*.ex\")" to "tree/B.ex tree/[x].ex tree/a.ex tree/{y}.ex",
            "Path.wildcard(\"*/f.po\")" to "tree/f.po",
            "Path.wildcard(\"./tree/a*\")" to "tree/a.ex",
            "Path.wildcard(\"tree/../tree/a.ex\")" to "tree/../tree/a.ex",
            "Path.wildcard(\"**/f.po\")" to "tree/f.po",
            ":filelib.wildcard(~c\"*.ex\", ~c\"tree\")" to ".hidden.ex B.ex [x].ex a.ex {y}.ex",
            ":filelib.wildcard(~c\"tree/a.ex\", ~c\".\")" to "tree/a.ex",
            ":filelib.wildcard(~c\"a.ex\", ~c\"tree/\")" to "a.ex",
        )) {
            assertEquals(wildcard, "top expanded\nmodule Elixir.A compiled [$matches/0 def]", compiled(wildcard, FILE))
            assertEquals(wildcard, "top expanded\nmodule Elixir.A stopped `${head(wildcard)}` []", compiled(wildcard, null))
        }
        // An absolute working directory is read without the file's.
        val given = ":filelib.wildcard(~c\"*.ex\", ~c\"$FILES/tree\")"
        assertEquals("top expanded\nmodule Elixir.A compiled [.hidden.ex B.ex [x].ex a.ex {y}.ex/0 def]", compiled(given, null))
    }

    /**
     * A wildcard reads a name past ASCII, whose text the native name encoding gives, only where it may match: a part
     * counting its characters with a `?` declines, as does a match holding one, but a name the part can't match is passed
     * over.
     */
    fun testAWildcardDeclinesForANamePastAsciiOnlyWhereItMayMatch() {
        val directories = mapOf(
            "/t" to listOf(DirectoryListing.Entry("a.heex", false), DirectoryListing.Entry("café.txt", false), DirectoryListing.Entry("dé", true)),
            "/t/dé" to listOf(DirectoryListing.Entry("b.heex", false)),
        )
        val files = object : RunFiles by parsing(legLevel()) {
            override fun entry(path: String): FileEntry =
                if (path == "/" || path in directories) FileEntry.Directory(path) else FileEntry.File

            override fun listing(path: String): DirectoryListing =
                directories[path]?.let(DirectoryListing::Names) ?: DirectoryListing.NotADirectory
        }
        val head = { pattern: String -> "unquote(:erlang.binary_to_atom(:erlang.iolist_to_binary(Path.wildcard(\"$pattern\")), :utf8))" }
        val compiled = { pattern: String ->
            file("defmodule A do\n  def ${head(pattern)}(), do: 1\nend", tables = true, run = RunInputs(OS.Linux, FILE, files = files))
        }

        assertEquals("top expanded\nmodule Elixir.A compiled [/t/a.heex/0 def]", compiled("/t/*.heex"))
        // `d*` matches only `dé`, which the `..` after it reads, raising `undef` with it before 1.14.3.
        for (pattern in listOf("/t/*.txt", "/t/?.heex", "/t/**/*.heex", "/t/d*/../a.heex")) {
            assertEquals(pattern, "top expanded\nmodule Elixir.A stopped `${head(pattern)}` []", compiled(pattern))
        }
    }

    /** `:file.get_cwd/0` answers a Windows drive lowercased, as OTP gives it, whatever the case the directory has. */
    fun testTheWorkingDirectoryOnWindowsHasALowercaseDrive() {
        val code = "defmodule A do\n  {:ok, cwd} = :file.get_cwd()\n  def $CWD_NAME(), do: 1\nend"

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [c:/proj/0 def]",
            file(code, tables = true, run = RunInputs(OS.Windows, "c:/proj/lib/a.ex", directories = { "C:/proj" })),
        )
    }

    /**
     * A relative `@file` is made absolute against the directory the compile runs in now from 1.14, so a definition that
     * took one is in the run's file where that directory is known, and isn't known after code that may have changed it.
     * Before 1.14 it is kept as given, which no directory changes, so the definition moves to it.
     */
    fun testARelativeFileOfADefinitionIsMovedAfterTheDirectoryMayHaveChanged() {
        val run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })
        val code = { cd: String ->
            "defmodule A do\n  $cd\n  @file \"lib/a.ex\"\n  defmacro n, do: __ENV__.file\nend\n" +
                "defmodule B do\n  require A\n  def unquote(:erlang.binary_to_atom(A.n(), :utf8))(), do: 1\nend"
        }
        val absolute = DEFINITION_FILE_ABSOLUTE.isSufficient(legLevel())
        val defined = "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [${if (absolute) "/proj/" else ""}lib/a.ex/0 def]"

        assertEquals(defined, file(code(""), tables = true, run = run))
        assertEquals(
            if (absolute) {
                "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B stopped `unquote(:erlang.binary_to_atom(A.n(), :utf8))` []"
            } else {
                defined
            },
            file(code(":file.set_cwd(\"/other\")"), tables = true, run = run),
        )
    }

    /**
     * An absolute path expanded against an absolute directory reads the working directory only where Elixir does: from
     * 1.16.0-rc.1 not at all on a unix host, and on a Windows host always, as a path with no drive letter is relative to
     * the volume.
     */
    fun testAnAbsolutePathExpandedReadsTheWorkingDirectoryWhereElixirDoes() {
        val code = "defmodule A do\n  name = String.to_atom(Path.expand(\"/a/b.ex\", \"/c\"))\n  def unquote(name)(), do: 1\nend"
        val stopped = "top expanded\nmodule Elixir.A stopped `unquote(name)` []"
        val unknown = RunInputs(OS.Linux, FILE)

        assertEquals(
            if (legExpandsPathsLazily())"top expanded\nmodule Elixir.A compiled [/a/b.ex/0 def]" else stopped,
            file(code, tables = true, run = unknown),
        )
        assertEquals(stopped, file(code, tables = true, run = RunInputs(OS.Windows, FILE)))
    }

    /** The OS a file's SDK runs as decides where `:filename.split/1` reads a drive letter. */
    fun testASplitFollowsTheOsTheSdkRunsAs() {
        val code = "defmodule A do\n  [first | _] = :filename.split(\"C:/a\")\n  def unquote(:erlang.binary_to_atom(first, :utf8))(), do: 1\nend"

        assertEquals("top expanded\nmodule Elixir.A compiled [C:/0 def]", file(code, tables = true, run = RunInputs(OS.Linux)))
        assertEquals("top expanded\nmodule Elixir.A compiled [c://0 def]", file(code, tables = true, run = RunInputs(OS.Windows)))
    }

    /** `__DIR__` is `:filename.dirname/1` of the file's path, by the OS its SDK runs as, and unknown without either. */
    fun testTheDirIsTheDirectoryOfTheFilesPathByTheOsTheSdkRunsAs() {
        val code = "defmodule A do\n  def unquote(:erlang.binary_to_atom(__DIR__, :utf8))(), do: 1\nend"
        val stopped = "top expanded\nmodule Elixir.A stopped `unquote(:erlang.binary_to_atom(__DIR__, :utf8))` []"

        assertEquals("top expanded\nmodule Elixir.A compiled [/proj/lib/0 def]", file(code, tables = true, run = RunInputs(OS.Linux, "/proj/lib/a.ex")))
        assertEquals("top expanded\nmodule Elixir.A compiled [c:/proj/lib/0 def]", file(code, tables = true, run = RunInputs(OS.Windows, "c:/proj/lib\\a.ex")))
        assertEquals(stopped, file(code, tables = true, run = RunInputs(OS.Linux)))
        assertEquals(stopped, file(code, tables = true, run = RunInputs(null, "/proj/lib/a.ex")))
    }

    /** A definition that took an `@file` is compiled as in that file, so its `__ENV__.file` is that file, not the run's. */
    fun testTheEnvFileOfAMovedDefinitionIsTheFileItMovedTo() {
        val run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })
        val code = { macros: String ->
            """
                defmodule A do
                  @file "/templates/view.ex"
                  $macros
                end
                defmodule B do
                  require A
                  def unquote(:erlang.binary_to_atom(A.n(), :utf8))(), do: 1
                end
            """.trimIndent()
        }

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [/templates/view.ex/0 def]",
            file(code("defmacro n, do: __ENV__.file"), tables = true, run = run),
        )
        assertEquals(
            "top expanded\nmodule Elixir.A compiled [m/0 defmacro, n/0 defmacro]\nmodule Elixir.B compiled [/proj/lib/a.ex/0 def]",
            file(code("defmacro m, do: 1\n  defmacro n, do: __ENV__.file"), tables = true, run = run),
        )
    }

    /**
     * A definition's file is its own: one stored before a definition that took an `@file` is in the module's file, and
     * so is `__CALLER__` in the module body after it, given a function.
     */
    fun testAMoveIsOnlyItsOwnDefinitions() {
        val run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })
        val code = """
            defmodule A do
              defmacro n, do: __ENV__.file
              defmacro c, do: Macro.expand_once(quote(do: __DIR__), %{__CALLER__ | function: {:g, 0}})
              @file "/templates/view.ex"
              defmacro m, do: 1
            end
            defmodule B do
              require A
              def unquote(:erlang.binary_to_atom(A.n(), :utf8))(), do: 1
              @file "/templates/view.ex"
              def f, do: 1
              def unquote(:erlang.binary_to_atom(A.c(), :utf8))(), do: 1
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [c/0 defmacro, m/0 defmacro, n/0 defmacro]\n" +
                "module Elixir.B compiled [/proj/lib/0 def, /proj/lib/a.ex/0 def, f/0 def]",
            file(code, tables = true, run = run),
        )
    }

    /** A move lasts only while its definition is stored, so a `@before_compile` callback's `__CALLER__` given a function is in the module's file. */
    fun testAMoveEndsWithItsDefinitionsStore() {
        val code = """
            defmodule A do
              defmacro __before_compile__(_) do
                dir = Macro.expand_once(quote(do: __DIR__), %{__CALLER__ | function: {:g, 0}})
                if dir != "/proj/lib", do: raise(dir)
              end
            end
            defmodule B do
              @before_compile A
              @file "/templates/view.ex"
              def f, do: 1
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [__before_compile__/1 defmacro]\nmodule Elixir.B compiled [f/0 def]",
            file(code, tables = true, run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })),
        )
    }

    /** `__CALLER__` with only its function changed keeps its `file`, so it is still the file the caller's definition moved to. */
    fun testACallersEnvWithItsFunctionChangedKeepsTheFileItsDefinitionMovedTo() {
        val code = """
            defmodule A do
              defmacro n do
                dir = Macro.expand_once(quote(do: __DIR__), %{__CALLER__ | function: nil})
                if dir != "/templates", do: raise(dir)
              end
            end
            defmodule B do
              require A
              @file "/templates/view.ex"
              def f, do: A.n()
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [f/0 def]",
            file(code, tables = true, run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })),
        )
    }

    /** `__CALLER__` given another function, in a definition moved to a file not known, still expands what reads no file. */
    fun testACallersEnvGivenAFunctionInAnUnknownMoveExpandsWhatReadsNoFile() {
        val code = """
            defmodule A do
              defmacro n do
                m = Macro.expand_once(quote(do: __MODULE__), %{__CALLER__ | function: {:g, 0}})
                if m != B, do: raise("module")
              end
            end
            defmodule B do
              require A
              @file System.get_env("TEMPLATE_FILE", "/templates/view.ex")
              def f, do: A.n()
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [f/0 def]",
            file(code, tables = true, run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })),
        )
    }

    /** An eval in the env of a moved definition with another `file` runs in that file, not the one the definition moved to. */
    fun testAnEvalInAMovedDefinitionsEnvWithAnotherFileRunsInThatFile() {
        val code = """
            defmodule A do
              defmacro n do
                {file, _} = Code.eval_quoted(quote(do: __ENV__.file), [], %{__CALLER__ | file: "/other.ex"})
                if file != "/other.ex", do: raise(file)
              end
            end
            defmodule B do
              require A
              @file "/templates/view.ex"
              def f, do: A.n()
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [f/0 def]",
            file(code, tables = true, run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })),
        )
    }

    /**
     * A statement's code runs in order, so a match, a definition or an attribute write in a later argument or element
     * reads what an earlier one wrote, as in Elixir.
     */
    fun testAUnitInALaterArgumentReadsAnEarlierArgumentsWrite() {
        val write = "Module.put_attribute(__MODULE__, :flag, :new)"
        val read = "Module.get_attribute(__MODULE__, :flag)"
        val units = listOf(
            "x = $read" to ":new = x",
            "def(unquote($read)(), do: 1)" to "true = Module.defines?(__MODULE__, {:new, 0})",
            "@copy $read" to ":new = @copy",
        )
        val statements = units.flatMap { (unit, check) ->
            val calls = listOf(":erlang.min($write, $unit)", "{$write, $unit}", "[$write, $unit]")
                .flatMap { listOf(it, "_ = $it") }
            // A whole statement that is a write of its own. A `def` in an `@`'s value declines, as the `@` copies it.
            val writes = listOfNotNull("@a {$write, $unit}".takeUnless { unit.startsWith("def") }, "Module.put_attribute(__MODULE__, :a, {$write, $unit})")

            (calls + writes).map { it to check }
        }

        assertEquals(
            statements.joinToString("\n") { (statement, _) -> "$statement: top expanded\nmodule Elixir.A compiled" },
            statements.joinToString("\n") { (statement, check) ->
                "$statement: " + file("defmodule A do\n  @flag :old\n  $statement\n  $check\nend")
            },
        )
    }

    /**
     * A `defimpl` or `defdelegate` whose value the code around it takes defines what it defines where that code runs it,
     * as where it is a statement of its own: on the statement path, and for `defimpl` in a body the walk follows.
     */
    fun testAMacroTheCodeAroundItTakesTheValueOfDefinesWhereThatCodeRunsIt() {
        val impl = "defimpl P, for: Integer do\n    def f(x), do: x\n  end"
        val delegate = "defdelegate(g(x), to: P, as: :f)"
        val reads = ProtocolReads(legLevel())
        val taken = { form: String -> listOf(form, "_ = $form", "{$form, :ok}", "[$form]", ":erlang.min($form, :ok)") }
        val followed = listOf("if true do\n  $impl\nend", "_ = if true do\n  $impl\nend", "if Code.ensure_loaded?(String) do\n  $impl\nend")
        val shapes = (taken(impl) + followed).map { it to "module Elixir.A ${reads.reader(impl)}\n  module Elixir.P.Integer compiled" } +
            taken(delegate).map { "$it\n  true = Module.defines?(__MODULE__, {:g, 1})" to "module Elixir.A ${reads.reader(delegate)}" }

        assertEquals(
            shapes.joinToString("\n") { (shape, ended) -> "$shape: top expanded\nmodule Elixir.P ${reads.protocol}\n$ended" },
            shapes.joinToString("\n") { (shape, _) ->
                "$shape: " + file("defprotocol P do\n  def f(x)\nend\ndefmodule A do\n  $shape\nend")
            },
        )
    }

    /**
     * How `defprotocol P do def f(x) end` and a module reading `P` at a form end at [level]: compiled where protocols
     * compile ([protocolsCompile]), stopped otherwise, the reader with the protocol.
     */
    private class ProtocolReads(level: ElixirLanguageLevel) {
        private val compiles = protocolsCompile(level)
        val protocol = if (compiles) "compiled" else "stopped `defprotocol P do\n  def f(x)\nend`"

        fun reader(form: String) = if (compiles) "compiled" else "stopped `$form`"
    }

    /** A module write whose argument holds a write in a body the walk doesn't follow writes both, as in Elixir. */
    fun testAModuleWriteWhoseArgumentHoldsAWriteTheWalkDoesntFollowWritesBoth() {
        val inner = "Module.put_attribute(__MODULE__, :b, 1)"
        val shapes = listOf(
            "cond do\n    true -> $inner\n  end" to ":ok = @a",
            "try do\n    $inner\n  after\n    nil\n  end" to ":ok = @a",
            "(try do\n    $inner\n  after\n    nil\n  end; 2)" to "2 = @a",
        )

        assertEquals(
            shapes.joinToString("\n") { (value, _) -> "$value: top expanded\nmodule Elixir.A compiled" },
            shapes.joinToString("\n") { (value, check) ->
                "$value: " + file("defmodule A do\n  Module.put_attribute(__MODULE__, :a, $value)\n  $check\n  1 = @b\nend")
            },
        )
    }

    /** A match in a `defdelegate`'s options binds as the options are bound, and the delegation reads them. */
    fun testAMatchInADefdelegatesOptionsBindsAsTheOptionsAreBound() {
        val shapes = listOf(
            "defdelegate(g(x), to: (m = P), as: :f)" to "P = m",
            "defdelegate(g(x), to: P, as: (n = :f))" to ":f = n",
        )

        val reads = ProtocolReads(legLevel())

        assertEquals(
            shapes.joinToString("\n") { (shape, _) -> "$shape: top expanded\nmodule Elixir.P ${reads.protocol}\nmodule Elixir.A ${reads.reader(shape)}" },
            shapes.joinToString("\n") { (shape, check) ->
                "$shape: " + file(
                    "defprotocol P do\n  def f(x)\nend\ndefmodule A do\n  $shape\n  true = Module.defines?(__MODULE__, {:g, 1})\n  $check\nend",
                )
            },
        )
    }

    /**
     * A definition that took an `@file` is compiled as in that file, so its `__DIR__` is that file's directory; the module
     * body and a definition after it are in the run's file.
     */
    fun testTheDirOfAMovedDefinitionIsItsFilesDirectory() {
        val run = RunInputs(OS.Linux, "/proj/lib/a.ex", directories = { "/proj" })
        val moved = """
            defmodule A do
              @file "/templates/view.ex"
              defmacro m, do: __DIR__
            end
            defmodule B do
              require A
              def unquote(:erlang.binary_to_atom(A.m(), :utf8))(), do: 1
            end
        """.trimIndent()
        val own = """
            defmodule A do
              @file "/templates/view.ex"
              defmacro m, do: 1
              defmacro n, do: __DIR__
            end
            defmodule B do
              require A
              def unquote(:erlang.binary_to_atom(A.n(), :utf8))(), do: 1
            end
        """.trimIndent()

        assertEquals(
            "top expanded\nmodule Elixir.A compiled [m/0 defmacro]\nmodule Elixir.B compiled [/templates/0 def]",
            file(moved, tables = true, run = run),
        )
        assertEquals(
            "top expanded\nmodule Elixir.A compiled [m/0 defmacro, n/0 defmacro]\nmodule Elixir.B compiled [/proj/lib/0 def]",
            file(own, tables = true, run = run),
        )
    }

    /**
     * A binary whose bytes are unknown, as `inspect/1`'s, is code as any binary is, in a value a definition unquotes, a
     * macro's result and `Macro.expand/2`'s argument: where only its being a binary is read it ends `B` as `":x"` does,
     * raises included, and where its bytes are read `B` stops.
     */
    fun testAnUnknownBinaryIsCodeAsAnyBinaryIs() {
        val compiled = { table: String -> "top expanded\nmodule Elixir.B compiled [$table]" }
        val raised = { raise: String -> "top error $raise\nmodule Elixir.B raised $raise []" }
        val rows = listOf(
            Triple("value-def", "" to $$"b = $b\n  def f, do: unquote(b)", compiled("f/0 def")),
            Triple("value-concat", "" to $$"b = $b\n  def f(unquote(b) <> rest), do: rest", compiled("f/1 def")),
            Triple("value-bitstring", "" to $$"b = $b\n  def f(<<unquote(b)::binary, rest::binary>>), do: rest", compiled("f/1 def")),
            Triple("value-escaped", "" to $$"b = $b\n  def f, do: unquote(Macro.escape({b}))", compiled("f/0 def")),
            Triple("macro-value", $$"defmacro b, do: $b" to "def f, do: A.b()", compiled("f/0 def")),
            Triple("macro-concat", $$"defmacro b, do: $b" to "def f(A.b() <> rest), do: rest", compiled("f/1 def")),
            Triple("macro-bitstring", $$"defmacro b, do: $b" to "def f(<<A.b()::binary, rest::binary>>), do: rest", compiled("f/1 def")),
            Triple("macro-argument", $$"defmacro a, do: quote(do: Kernel.byte_size(unquote($b)))" to "def f, do: A.a()", compiled("f/0 def")),
            Triple("macro-given", $$"defmacro i(x), do: x\n  defmacro o, do: quote(do: A.i(unquote($b)))" to "def f, do: A.o()", compiled("f/0 def")),
            Triple("macro-expanded", $$"defmacro e, do: Macro.expand($b, __CALLER__)" to "def f, do: A.e()", compiled("f/0 def")),
            Triple("macro-pipe", $$"defmacro p, do: quote(do: 1 |> unquote($b))" to "def f, do: A.p()", raised("pipe_bad_target `A.p()`")),
            Triple("macro-in-guard", $$"defmacro b, do: $b" to "def f(x) when x in A.b(), do: x", raised("in_invalid_guard_argument `x in A.b()`")),
            Triple("macro-remote-left", $$"defmacro r, do: quote(do: unquote($b).f())" to "def f, do: A.r()", raised("invalid_call `A.r()`")),
            Triple("macro-range-first", $$"defmacro r, do: quote(do: unquote($b)..1)" to "def f, do: A.r()", raised("range_not_integers `A.r()`")),
            Triple("macro-raise", $$"defmacro b, do: $b" to "raise A.b()", raised("Elixir.RuntimeError `raise A.b()`")),
            Triple("macro-bare-protocol-def", $$"defmacro d, do: {:def, [], [$b]}" to "A.d()", raised("protocol_def_bad `A.d()`")),
            Triple(
                "macro-rescue",
                $$"defmacro b, do: $b" to "def f do\n    try do\n      :ok\n    rescue\n      A.b() -> :ok\n    end\n  end",
                raised("invalid_rescue_clause `A.b() -> :ok`"),
            ),
        )
        // Where its bytes are read, a match of it or a quote escaping it as code, `B` stops: a known binary's are its own.
        val read = listOf(
            Triple(
                "macro-matched",
                $$"defmacro m, do: quote(do: var!(n) = (case \":x\" do\n    unquote($b) -> :y\n    _ -> :z\n  end))" to
                    "A.m()\n  def unquote(n)(), do: 1",
                compiled("y/0 def") to "top expanded\nmodule Elixir.B stopped `unquote(n)` []",
            ),
            Triple(
                "macro-segment",
                $$"defmacro m, do: quote(do: <<unquote($b), var!(rest)::binary>> = \":xy\")" to "A.m()\n  def unquote(String.to_atom(rest))(), do: 1",
                compiled("y/0 def") to "top expanded\nmodule Elixir.B stopped `unquote(String.to_atom(rest))` []",
            ),
            Triple(
                "macro-delegate",
                $$"defmacro d, do: quote(do: defdelegate(unquote($b), to: X))" to "A.d()",
                raised("delegate_call `A.d()`") to "top expanded\nmodule Elixir.B stopped `A.d()` []",
            ),
            // Before the head and body are escaped together, `Kernel.define/4` escapes the head as a quote does, so `B` stops.
            Triple(
                "macro-protocol-def",
                $$"defmacro d, do: quote(do: def(unquote($b)))" to "A.d()",
                raised("invalid_def `A.d()`").let { raise ->
                    raise to if (DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER.isSufficient(legLevel())) {
                        raise
                    } else {
                        "top expanded\nmodule Elixir.B stopped `A.d()` [__protocol__/1 def, impl_for!/1 def, impl_for/1 def, struct_impl_for/1 defp]"
                    }
                },
            ),
            Triple(
                "macro-quoted",
                $$"defmacro q, do: {:quote, [], [[do: {$b, $b}]]}" to "def f, do: A.q()",
                compiled("f/0 def") to "top expanded\nmodule Elixir.B stopped `A.q()` [f/0 def]",
            ),
        )
        val code = { id: String, macros: String, body: String, binary: String ->
            "defmodule A do\n  ${macros.replace($$"$b", binary)}\nend\n${if (id.endsWith("-protocol-def")) "defprotocol" else "defmodule"} B do\n  require A\n  ${body.replace($$"$b", binary)}\nend"
        }
        val ended = { file: String -> file.lines().filterNot { it.startsWith("module Elixir.A ") }.joinToString("\n") }
        val expected = mutableListOf<String>()
        val actual = mutableListOf<String>()

        for ((id, statements, answers) in rows.map { (id, code, answer) -> Triple(id, code, answer to answer) } + read) {
            for ((binary, answer) in listOf("\":x\"" to answers.first, "Kernel.inspect(12)" to answers.second)) {
                expected += "$id $binary: $answer"
                actual += "$id $binary: ${ended(file(code(id, statements.first, statements.second, binary), tables = true))}"
            }
        }

        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))
    }

    /** `Macro.expand/2` of `__DIR__` is a binary whose bytes are unknown where the file's path or OS is, as `__CALLER__.file` is. */
    fun testMacroExpandOfTheDirIsABinaryWhereItIsUnknown() {
        val code = """
            defmodule A do
              defmacro m do
                if is_binary(Macro.expand(quote(do: __DIR__), __CALLER__)), do: quote(do: def(a, do: 1)), else: quote(do: def(b, do: 1))
              end
            end
            defmodule B do
              require A
              A.m()
            end
        """.trimIndent()
        val known = "top expanded\nmodule Elixir.A compiled\nmodule Elixir.B compiled"

        assertEquals(known, file(code, run = RunInputs(OS.Linux, "/proj/lib/a.ex")))
        assertEquals(known, file(code, run = RunInputs(OS.Linux)))
        assertEquals(known, file(code, run = RunInputs(null, "/proj/lib/a.ex")))
    }

    /**
     * A file of only modules stops at a name the fast path can't give, once the modules before it have compiled, and
     * ends at a raise before it, as any file ends at a raise.
     */
    fun testTheFastPathEndsAtARaise() {
        if (!DEFMODULE_FAST_PATH.isSufficient(legLevel())) return

        assertFile(
            "defmodule FA do\nend\ndefmodule x do\nend\ndefmodule FC do\nend",
            "top unported `x`\nmodule Elixir.FA compiled",
        )
        assertFile(
            "defmodule FA do\n  @a raise(ArgumentError)\nend\ndefmodule x do\nend\ndefmodule FC do\nend",
            raisedIn("Elixir.FA", "Elixir.ArgumentError `raise(ArgumentError)`"),
        )
    }

    /**
     * A user `@on_definition` callback runs as each definition is stored, and what it writes is read after it: a match
     * of it, and a definition's name.
     */
    fun testAnOnDefinitionCallbacksWriteIsReadAfterTheDefinition() {
        val cb = "defmodule CB do\n  def on_def(env, _kind, _name, _args, _guards, _body), do: Module.put_attribute(env.module, :x, 2)\nend"
        val matches = "defmodule M do\n  @on_definition {CB, :on_def}\n  @x 1\n  def f, do: 1\n  2 = @x\nend"

        assertFile("$cb\n$matches", "top expanded\nmodule Elixir.CB compiled\nmodule Elixir.M compiled")
        assertFile(
            "$cb\ndefmodule M do\n  @on_definition {CB, :on_def}\n  @x 1\n  def f, do: 1\n  def unquote(:\"g#{Module.get_attribute(__MODULE__, :x)}\")(), do: 1\n  true = Module.defines?(__MODULE__, {:g2, 0})\nend",
            "top expanded\nmodule Elixir.CB compiled\nmodule Elixir.M compiled",
        )
    }

    /** `@on_definition` callbacks run newest first, so the first registered writes last. */
    fun testOnDefinitionCallbacksRunNewestFirst() {
        val cb = "defmodule CB do\n  def a(env, _, _, _, _, _), do: Module.put_attribute(env.module, :x, :a)\n  def b(env, _, _, _, _, _), do: Module.put_attribute(env.module, :x, :b)\nend"

        assertFile(
            "$cb\ndefmodule M do\n  @on_definition {CB, :a}\n  @on_definition {CB, :b}\n  def f, do: 1\n  :a = @x\nend",
            "top expanded\nmodule Elixir.CB compiled\nmodule Elixir.M compiled",
        )
    }

    /** An `@on_definition` callback that takes a definition out stops its module at the definition it was called for. */
    fun testAnOnDefinitionCallbacksTakeDefinitionStopsAtTheDefinition() {
        assertFile(
            "defmodule CB do\n  def take(env, _, _, _, _, _), do: :elixir_def.take_definition(env.module, {:g, 0})\nend\ndefmodule M do\n  @on_definition {CB, :take}\n  def f, do: 1\n  def r, do: 1\nend",
            "top expanded\nmodule Elixir.CB compiled\nmodule Elixir.M stopped `def f, do: 1`",
        )
    }

    /** An `@on_definition` entry that isn't a pair is skipped, so what the module holds stays known. */
    fun testAnOnDefinitionEntryThatIsntAPairIsSkipped() {
        assertFile(
            "defmodule M do\n  @x 1\n  @on_definition {M, :a, :b}\n  def f, do: 1\n  def unquote(:\"g#{@x}\")(), do: 1\nend",
            "top expanded\nmodule Elixir.M compiled",
        )
    }

    /**
     * A declined call given the module may write what its callee writes, so a read of that after it is unknown, and the
     * definition whose name reads it stops. A read of the rest stays known.
     */
    fun testAStateReadAfterADeclinedCallGivenTheModuleIsUnknown() {
        val h = "defmodule H do\n  def set(m) do\n    :erlang.send(:erlang.self(), :decline)\n    receive(do: (:decline -> :ok; x -> x), after: (0 -> :ok))\n    Module.put_attribute(m, :x, 2)\n  end\nend"
        val attribute = "unquote(:\"g#{Module.get_attribute(__MODULE__, :x)}\")"
        val defines = "unquote(if Module.defines?(__MODULE__, {:f, 0}), do: :y, else: :n)"

        assertFile(
            "$h\ndefmodule M do\n  @x 1\n  def f, do: 1\n  H.set(__MODULE__)\n  def $attribute(), do: 1\nend",
            "top expanded\nmodule Elixir.H compiled\nmodule Elixir.M stopped `$attribute`",
        )
        assertFile(
            "$h\ndefmodule M do\n  @x 1\n  def f, do: 1\n  H.set(__MODULE__)\n  def $defines(), do: 1\nend",
            "top expanded\nmodule Elixir.H compiled\nmodule Elixir.M compiled",
        )
    }

    /** A user `@on_definition` callback may write the module around its own, and that write is read after it too. */
    fun testAnOnDefinitionCallbacksWriteToAnEnclosingModuleIsReadAfterTheDefinition() {
        val inner = "defmodule In do\n    @on_definition {CB, :on_outer}\n    def f, do: 1\n    2 = Module.get_attribute(Outer, :x)\n  end"

        assertFile(
            "defmodule CB do\n  def on_outer(_env, _kind, _name, _args, _guards, _body), do: Module.put_attribute(Outer, :x, 2)\nend\n" +
                "defmodule Outer do\n  @x 1\n  $inner\nend",
            "top expanded\nmodule Elixir.CB compiled\nmodule Elixir.Outer compiled\n  module Elixir.Outer.In compiled",
        )
    }

    /**
     * Elixir expands a whole body before it runs any of it, so where the body's expansion stops, nothing in it is known
     * to have run: a module nested before the stop may never have been defined, and its raise never reached. The file's
     * top is a body too.
     */
    fun testAModuleRunAfterItsBodysExpansionStoppedMayNotHaveRun() {
        val m = "defmodule M do\n  defmacro m, do: (:erlang.send(:erlang.self(), :decline); receive(do: (:decline -> raise ArgumentError; x -> x), after: (0 -> raise ArgumentError)))\nend\n"

        assertFile(
            "${m}defmodule O do\n  defmodule I do\n    raise KeyError\n  end\n  require M\n  M.m()\nend",
            "top unported `M.m()`\nmodule Elixir.M compiled\nmodule Elixir.O stopped `M.m()`\n  module Elixir.O.I stopped `raise KeyError`",
        )
        if (!DEFINER_REFUSED_IN_MATCH_OR_GUARD.isSufficient(legLevel())) {
            assertFile(
                "defmodule A do\n  raise KeyError\nend\ndefmodule(B, do: 1) = 1",
                "top unported `defmodule(B, do: 1)`\nmodule Elixir.A stopped `raise KeyError`",
            )
        }
    }

    /** `do_escape/3` lists an alias's segments, so an `unquote_splicing` among them is spliced, in a body or a head. */
    fun testASpliceInAnAliasSegmentIsSpliced() {
        assertFile("defmodule A do\n  xs = [Bar]\n  def f, do: unquote_splicing(xs).Baz\nend", "top expanded\nmodule Elixir.A compiled")
        assertFile("defmodule A do\n  xs = [Bar]\n  def f(unquote_splicing(xs).Baz), do: 1\nend", "top expanded\nmodule Elixir.A compiled")
    }

    /**
     * A splice as a call's callee escapes to a `{}` call `Kernel.def/2` rejects, which the port declines while the `def`
     * expands, before any statement of the body runs: the body's expansion ends there, so no statement before it ran
     * for certain, and a raise in one isn't the module's.
     */
    fun testAnEscapeThatDeclinesEndsTheBodysExpansion() {
        val def = "def f, do: unquote_splicing(xs)(1)"

        assertFile("defmodule A do\n  xs = [:foo]\n  def foo(x), do: x + 1\n  $def\nend", "top expanded\nmodule Elixir.A stopped `$def`")
        assertFile(
            "defmodule A do\n  _ = 1 + :a\n  xs = [:foo]\n  def foo(x), do: x + 1\n  $def\nend",
            "top unported `$def`\nmodule Elixir.A stopped `$def`",
        )

        // Code the port can't read after the splice doesn't hide it: the escape walks on to the splice. A string escaping
        // past the last code point is broken code on every release; `...` before an operand is left unlowered from v1.17.
        listOf(UNREAD, "...(2)").forEach { unread ->
            val block = "def f do\n    unquote_splicing(xs)(1)\n    $unread\n  end"

            assertFile("defmodule A do\n  xs = [:foo]\n  def foo(x), do: x + 1\n  $block\nend", "top expanded\nmodule Elixir.A stopped `$block`")
            assertFile(
                "defmodule A do\n  xs = [:foo]\n  _ = 1 + :a\n  $block\nend",
                "top unported `$block`\nmodule Elixir.A stopped `$block`",
            )
        }
    }

    /**
     * A macro-built definition whose head holds a value the evaluator doesn't know, then one Elixir can't escape: the
     * escape walks on past the unknown to the raise, which is the module's before any statement runs, so neither the
     * module nor the one nested before the definition is ever defined.
     */
    fun testAnUnknownInAMacroBuiltDefinitionDoesNotHideWhatElixirCantEscape() {
        listOf("__CALLER__.aliases" to "", "@a" to "  @a 1.5\n").forEach { (unknown, attribute) ->
            assertFile(
                "defmodule Mac do\n$attribute  defmacro m do\n    t = {$unknown, fn -> 1 end, $unknown, 0}\n" +
                    "    {:def, [context: Elixir, imports: [{1, Kernel}, {2, Kernel}]], [{:f, [], [t]}, [do: {:unquote, [], [1]}]]}\n  end\nend\n" +
                    "defmodule U do\n  defmodule I do\n    def g, do: 1\n  end\n  require Mac\n  Mac.m()\nend",
                "top error Elixir.ArgumentError `Mac.m()`\nmodule Elixir.Mac compiled\nmodule Elixir.U raised Elixir.ArgumentError `Mac.m()`",
            )
        }
    }

    /**
     * A map's entries are escaped first to last but under `unquote: true`, where before v1.18.4 they are escaped last to
     * first, so a raise in an earlier entry is the escape's.
     */
    fun testAMapsEntriesAreEscapedInOrderWithoutUnquote() {
        val escape = "Macro.escape(%{a: {:x, [1 | 2], :y}, b: fn -> 1 end}, prune_metadata: true)"
        val statement = "v =\n    try do\n      $escape\n    rescue\n      ArgumentError -> :arg\n    end"

        assertFile(
            "defmodule A do\n  $statement\n\n  def unquote(v)(), do: 1\nend",
            raisedIn("Elixir.A", "Elixir.ErlangError `$escape`"),
        )
    }

    /**
     * Under `unquote: true`, before [ESCAPED_MAP_ENTRIES_QUOTED_APART], a map's entries are escaped as one list, last to
     * first, so the raise is the last entry's, which the body rescues.
     */
    fun testAMapsEntriesAreEscapedLastFirstUnderUnquote() {
        val escape = "Macro.escape(%{a: {:x, [1 | 2], :y}, b: fn -> 1 end}, prune_metadata: true, unquote: true)"
        val statement = "v =\n    try do\n      $escape\n    rescue\n      ArgumentError -> :arg\n    end"

        assertFile(
            "defmodule A do\n  $statement\n\n  def unquote(v)(), do: 1\nend",
            if (ESCAPED_MAP_ENTRIES_QUOTED_APART.isSufficient(legLevel())) raisedIn("Elixir.A", "Elixir.ErlangError `$escape`")
            else "top expanded\nmodule Elixir.A compiled",
        )
    }

    /**
     * Code the port can't read may hold an `unquote`, whose expression Elixir expands with the body before any statement
     * runs. Whether Elixir runs the body isn't known, so no raise in it is the module's, wherever in a definition the code
     * is, and whether or not the definition has another `unquote`.
     */
    fun testAnUnreadDefinitionLeavesTheBodyUncertain() {
        // A string escaping past the last code point is broken code on every release; `...` before an operand is left
        // unlowered from v1.17, where it is an operator.
        val ellipsis = ELLIPSIS_NULLARY_CALL.isSufficient(legLevel())
        val definitions = listOfNotNull(
            "def f(unquote(:x), $UNREAD) do\n    y\n  end",
            "def f(unquote(:x)) do\n    unquote(:y)\n    $UNREAD\n  end",
            "def f(unquote(:x)) do\n    ...(unquote(y))\n  end".takeIf { ellipsis },
            "def f(unquote(:x)) do\n    ...(y)\n  end".takeIf { ellipsis },
            "def f do\n    $UNREAD\n  end",
            "def f do\n    ...(unquote(y))\n  end".takeIf { ellipsis },
            "def f do\n    ...(y)\n  end".takeIf { ellipsis },
        )

        definitions.forEach { definition ->
            assertFile(
                "defmodule A do\n  _ = 1 + :a\n  $definition\nend",
                "top unported `_ = 1 + :a`\nmodule Elixir.A stopped `_ = 1 + :a`",
            )
        }
    }

    /**
     * `Kernel.define/4` escapes a definition while the `def` expands, before any statement of the body runs, so what
     * the escape raises is the module's error ahead of a raise in an earlier statement. Before v1.15 the head is
     * escaped whether or not it has unquotes; from it, only a definition with unquotes is.
     */
    fun testAnEscapeThatRaisesIsTheModulesBeforeItsBodyRuns() {
        val together = DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER.isSufficient(legLevel())

        listOf(
            "{:unquote, [], [:ok]}" to "raised Elixir.ArgumentError `Mac.m()`",
            "{:x, [], nil}" to if (together) "raised Elixir.ArithmeticError `_ = 1 + :a`" else "raised Elixir.ArgumentError `Mac.m()`",
        ).forEach { (body, u) ->
            assertFile(
                """
                defmodule Mac do
                  defmacro m do
                    head = {:g, [], [{:\\, [], [{:x, [], nil}, fn -> 1 end]}]}

                    {:def, [context: Elixir, imports: [{1, Kernel}, {2, Kernel}]], [head, [do: $body]]}
                  end
                end
                defmodule U do
                  require Mac
                  _ = 1 + :a
                  Mac.m()
                end
                """.trimIndent(),
                "${top(u)}\nmodule Elixir.Mac compiled\nmodule Elixir.U $u",
            )
        }
    }

    /**
     * `eval_form/7` stores the overridable definitions not overridden again after the `@before_compile` callbacks,
     * which may have defined one as the other kind.
     */
    fun testAnOverridableACallbackRedefinesAsAMacroRaises() =
        assertFile(
            """
            defmodule CB do
              defmacro __before_compile__(_env), do: quote(do: (defoverridable f: 0; defmacro f, do: 1))
            end
            defmodule A do @before_compile CB; def f, do: 1; defoverridable f: 0 end
            """.trimIndent(),
            "top error bad_kind `defmodule A do @before_compile CB; def f, do: 1; defoverridable f: 0 end`\nmodule Elixir.CB compiled\n" +
                "module Elixir.A raised bad_kind `defmodule A do @before_compile CB; def f, do: 1; defoverridable f: 0 end`",
        )

    /** Elixir raises for a write whose target or key isn't an atom, or whose receiver isn't known. */
    fun testAWriteElixirMayRejectStops() {
        listOf(
            "Module.put_attribute(1, :a, 1)",
            "Module.put_attribute(__MODULE__, \"a\", 1)",
        ).forEach { write ->
            assertFile("defmodule A do\n  $write\n  @b raise(KeyError)\nend", "top unported `$write`\nmodule Elixir.A stopped `$write`")
        }
        assertFile(
            "defmodule A do\n  mod = String\n  mod.put_attribute(__MODULE__, :a, 1)\n  @b raise(KeyError)\nend",
            "top unported `mod.put_attribute(__MODULE__, :a, 1)`\nmodule Elixir.A stopped `mod.put_attribute(__MODULE__, :a, 1)`",
        )
    }

    /**
     * A definition the body may not run may not be there for the module's checks: Elixir compiles this, and the
     * conflict the expander reports isn't the module's for certain.
     */
    fun testAPostModuleCheckAfterADefinitionTheBodyMayNotRunStops() =
        assertFile(
            "defmodule A do\n  if $RECV_FALSE do\n    def inspect(x), do: x\n  end\n  def f(x), do: inspect(x)\nend",
            "top expanded\nmodule Elixir.A stopped `def inspect(x), do: x`",
        )

    /** A module whose `defmodule` may not run may not be defined: Elixir raises `UndefinedFunctionError`. */
    fun testAModuleWhoseDefmoduleMayNotRunIsNotCalled() {
        assertFile(
            "case $RECV_B do\n  :a ->\n    defmodule A do\n      def f, do: raise(ArgumentError)\n    end\n  _ -> :ok\nend\nA.f()",
            "top expanded\nmodule Elixir.A compiled",
        )
        assertFile(
            "defmodule Outer do\n  fn ->\n    defmodule Inner do\n      def f, do: raise(ArgumentError)\n    end\n  end\n  Outer.Inner.f()\nend",
            "top expanded\nmodule Elixir.Outer compiled\n  module Elixir.Outer.Inner compiled",
        )
    }

    /** A raise in a module whose `defmodule` may not run may not have happened, so the modules after it compile. */
    fun testARaiseInAModuleWhoseDefmoduleMayNotRunDoesNotEndTheFile() =
        assertFile(
            "case $RECV_B do\n  :a ->\n    defmodule A do\n      @a raise(KeyError)\n    end\n  _ -> :ok\nend\ndefmodule C do\nend",
            "top expanded\nmodule Elixir.A stopped `@a raise(KeyError)`\nmodule Elixir.C compiled",
        )

    /** A struct whose `defmodule` may not run may not be defined. */
    fun testAStructWhoseDefmoduleMayNotRunIsNotRead() =
        assertFile(
            "defmodule S0 do\n  if $RECV_FALSE do\n    defmodule A do\n      defstruct [:a]\n    end\n  end\nend\ndefmodule B do\n  @a %S0.A{}\nend",
            "top expanded\nmodule Elixir.S0 compiled\n  module Elixir.S0.A compiled\nmodule Elixir.B stopped `%S0.A{}`",
        )

    /**
     * Before v1.15 `Kernel.define/4` escapes the head whether or not it has unquotes, so the escape rewrites a
     * `Left.unquote(name)` the head holds; from v1.15 a head with none reaches the compiler as it is.
     */
    fun testAHeadWithoutUnquotesIsEscaped() {
        val u =
            if (DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER.isSufficient(legLevel())) "raised invalid_quoted_expr `Mac.m()`"
            else "compiled"

        assertFile(
            """
            defmodule Mac do
              defmacro m do
                arg = {:\\, [], [{:x, [], nil}, {{{:., [], [String, :unquote]}, [], [:upcase]}, [], nil}]}

                {:def, [context: Elixir, imports: [{1, Kernel}, {2, Kernel}]], [{:g, [], [arg]}, [do: {:x, [], nil}]]}
              end
            end
            defmodule U do
              require Mac
              Mac.m()
            end
            """.trimIndent(),
            "${top(u)}\nmodule Elixir.Mac compiled\nmodule Elixir.U $u",
        )
    }

    /**
     * From v1.15 the head and body are escaped as one pair, which `do_quote/2` quotes as `{:{}, ...}` around a splice,
     * whose value is checked as that call's argument: `list/2` raises for a value that isn't a list, and the store for
     * the call. Before it, the head is escaped alone, so a splice that is the whole head is a bodiless head of
     * `unquote_splicing/1`: a pattern argument raises, and a variable one is skipped before [GENERATED_HEADS_CHECKED].
     */
    fun testASplicingHeadRaisesWhereTheStoreDoes() {
        val together = DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER.isSufficient(legLevel())
        val checksGenerated = GENERATED_HEADS_CHECKED.isSufficient(legLevel())

        listOf(
            Triple("def unquote_splicing(a, b), do: unquote(x)", null, "compiled"),
            Triple("def unquote_splicing(), do: unquote(x)", null, "compiled"),
            Triple("def unquote_splicing([x])", null, "raised invalid_function_head `def unquote_splicing([x])`"),
            Triple(
                "def unquote_splicing(x)",
                "unquote_splicing(x)",
                if (checksGenerated) "raised function_head `def unquote_splicing(x)`" else "compiled",
            ),
        ).forEach { (def, raisedAt, before) ->
            val ended = if (together) "raised Elixir.ArgumentError `${raisedAt ?: def}`" else before

            assertFile("defmodule B3 do\n  x = 1\n  $def\nend", "${top(ended)}\nmodule Elixir.B3 $ended")
        }
    }

    /**
     * A body is escaped only where it has unquotes, or, from v1.15, where the head has. A dot-unquote call with no
     * arguments is no unquote, so a body holding one reaches the compiler as it is, which rejects it, unless the head's
     * unquotes have the pair escaped.
     */
    fun testABodyIsEscapedOnlyWithUnquotes() {
        val together = DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER.isSufficient(legLevel())
        val raised = "raised invalid_quoted_expr `Mac.m()`"

        listOf(
            "{{:unquote, [], [:g]}, [], []}" to if (together) "compiled" else raised,
            "{:g, [], []}" to raised,
        ).forEach { (head, u) ->
            assertFile(
                """
                defmodule Mac do
                  defmacro m do
                    body = {{{:., [], [String, :unquote]}, [], [:upcase]}, [], nil}

                    {:def, [context: Elixir, imports: [{1, Kernel}, {2, Kernel}]], [$head, [do: body]]}
                  end
                end
                defmodule U do
                  require Mac
                  Mac.m()
                end
                """.trimIndent(),
                "${top(u)}\nmodule Elixir.Mac compiled\nmodule Elixir.U $u",
            )
        }
    }

    /**
     * Elixir runs an `@on_definition` callback as each definition is stored, and one that raises from certain inputs
     * raises there, so nothing after it runs.
     */
    fun testAnOnDefinitionCallbackThatRaisesEndsItsModuleAtTheDefinition() =
        assertFile(
            """
            defmodule CB do
              def on_def(_env, _kind, _name, _args, _guards, _body), do: Map.fetch!(%{}, :k)
            end
            defmodule M do
              @on_definition {CB, :on_def}
              def f, do: 1
              @a raise(ArgumentError)
            end
            """.trimIndent(),
            "top error Elixir.KeyError `def f, do: 1`\nmodule Elixir.CB compiled\nmodule Elixir.M raised Elixir.KeyError `def f, do: 1`",
        )

    /** A callback the evaluator declines may have raised, as Elixir's `ArgumentError` at `@a` can't show here. */
    fun testARaiseAfterADefinitionWhoseOnDefinitionCallbackDeclinesStops() =
        assertFile(
            """
            defmodule CB do
              def on_def(_env, _kind, _name, _args, _guards, _body), do: Process.get(:k)
            end
            defmodule M do
              @on_definition {CB, :on_def}
              def f, do: 1
              @a raise(ArgumentError)
            end
            """.trimIndent(),
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.CB compiled\nmodule Elixir.M stopped `@a raise(ArgumentError)`",
        )

    /** A called function's `:elixir_def.take_definition/2` isn't followed, so its module stops at the body's call. */
    fun testACalledTakeDefinitionStopsItsModuleAtTheCall() =
        assertFile(
            """
            defmodule W do
              def take(m), do: :elixir_def.take_definition(m, {:f, 0})
            end
            defmodule U do
              def f, do: 1
              W.take(__MODULE__)
              def g, do: 1
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.W compiled\nmodule Elixir.U stopped `W.take(__MODULE__)`",
        )

    /** Elixir runs an `@after_compile` callback once the module compiles, and it may raise and end the file. */
    fun testARaiseAfterAModuleWithAnAfterCompileCallbackStops() =
        assertFile(
            """
            defmodule CB do
              def __after_compile__(_env, _bytecode), do: Map.fetch!(%{}, :k)
            end
            defmodule A do
              @after_compile CB
            end
            defmodule B do
              @a raise(ArgumentError)
            end
            """.trimIndent(),
            "top unported `@a raise(ArgumentError)`\nmodule Elixir.CB compiled\nmodule Elixir.A compiled\nmodule Elixir.B stopped `@a raise(ArgumentError)`",
        )

    /**
     * From 1.14 Elixir runs an `@after_verify` callback once the module is verified, which every compile entry point
     * does for the whole file at once, after every module has compiled, so a raise in a later module comes first and
     * is the file's. Before it, `@after_verify` is a plain attribute.
     */
    fun testARaiseAfterAModuleWithAnAfterVerifyCallbackIsTheFiles() =
        assertFile(
            """
            defmodule CB do
              def __after_verify__(_module), do: Map.fetch!(%{}, :k)
            end
            defmodule A do
              @after_verify CB
            end
            defmodule B do
              @a raise(ArgumentError)
            end
            """.trimIndent(),
            "top error Elixir.ArgumentError `raise(ArgumentError)`\nmodule Elixir.CB compiled\nmodule Elixir.A compiled\nmodule Elixir.B raised Elixir.ArgumentError `raise(ArgumentError)`",
        )

    /** A `@before_compile` callback runs after the body, so after a decline its raise stops. */
    fun testABeforeCompileCallbackThatRaisesAfterADeclineStops() =
        assertFile(
            """
            defmodule CB do
              defmacro __before_compile__(_env), do: raise(KeyError)
            end
            defmodule A do
              @before_compile CB
              _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end)
            end
            """.trimIndent(),
            "top unported `defmodule A do\n  @before_compile CB\n  _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end)\nend`\nmodule Elixir.CB compiled\nmodule Elixir.A stopped `defmodule A do\n  @before_compile CB\n  _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end)\nend`",
        )

    /** An overridable function defined again as a macro raises once the body has run, so after a decline it stops. */
    fun testAnOverridableRedefinedAsAMacroAfterADeclineStops() =
        assertFile(
            "defmodule A do\n  _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise ArgumentError after 0 -> raise ArgumentError end)\n  def f, do: 1\n  defoverridable f: 0\n  defmacro f, do: 1\nend",
            "top unported `defmacro f, do: 1`\nmodule Elixir.A stopped `defmacro f, do: 1`",
        )

    /** The errors these raise follow no statement the evaluator declines. */
    fun testRaisesWithNoDeclineBeforeThemAreTheModules() {
        assertFile(
            "defmodule A do\n  f = &IO.inspect(1, &1)\n  f.(1)\nend",
            raisedIn("Elixir.A", "Elixir.FunctionClauseError `f.(1)`"),
        )
        assertFile(
            "defmodule A do\n  x = \"l\"\n  for e <- [1, 2], do: e + x\nend",
            raisedIn("Elixir.A", "Elixir.ArithmeticError `e + x`"),
        )
    }

    /**
     * Whether a bang read of the application's environment finds its key isn't known, nor whether a path's value holds
     * its next key, nor whether `compile_env` is given an env, so each raise is assumed not to happen and the error after
     * it stops the module, or the file at its top level.
     */
    fun testAnErrorAfterAnAssumedApplicationReadStops() {
        val compileEnv = legCompileEnv(":nope", ":k", "nil", "env")
        val stopped = "top unported `:ok = :bad`\nmodule Elixir.A stopped `:ok = :bad`"

        assertFile("defmodule A do\n  @x Application.compile_env!(:nope, :k)\n  :ok = :bad\nend", stopped)
        assertFile("defmodule A do\n  @x Application.compile_env(:nope, [:k, :sub])\n  :ok = :bad\nend", stopped)
        assertFile("defmodule A do\n  _ = Application.fetch_env!(:nope, :k)\n  :ok = :bad\nend", stopped)
        assertFile("defmodule A do\n  env = Application.get_env(:nope, :env)\n  _ = $compileEnv\n  :ok = :bad\nend", stopped)
        assertFile("defmodule A do\n  read = fn k -> Application.fetch_env!(:nope, k) end\n  _ = read.(:k)\n  :ok = :bad\nend", stopped)
        assertFile("defmodule A do\n  read = &Application.fetch_env!(:nope, &1)\n  @a read.(:k)\n  :ok = :bad\nend", stopped)
        assertFile("_ = Application.fetch_env!(:nope, :k)\n:ok = :bad", "top unported `:ok = :bad`")
        assertFile("defmodule A do\n  _ = {Application.fetch_env!(:nope, :k), :ok = :bad}\nend", stopped)
    }

    /**
     * A bang read of a key nothing sets raises, as Elixir does, so the module defines nothing after it. That nothing sets
     * the key is assumed, so the module stops rather than raises.
     */
    fun testABangReadOfAKeyNothingSetsStops() {
        for (read in listOf("fetch_env!", "compile_env!")) {
            val statement = "@v Application.$read(:elixir, :no_such_key)"

            assertFile("defmodule A do\n  $statement\n  def f, do: 1\nend", "top unported `$statement`\nmodule Elixir.A stopped `$statement`")
        }
    }

    /** The reads that raise only on a guard raise nothing here, so the error after them is the module's. */
    fun testAnErrorAfterAnApplicationReadIsTheModules() =
        assertFile(
            "defmodule A do\n  @x Application.compile_env(:nope, :k)\n  _ = Application.fetch_env(:nope, :k)\n  :ok = :bad\nend",
            raisedIn("Elixir.A", "Elixir.MatchError `:ok = :bad`"),
        )

    /** `Macro.expand_literals/2` calls `expand/2` from inside `Macro`, which is as much the native as a call from outside. */
    fun testAnAliasKeyOfACompileEnvExpands() =
        assertFile(
            "defmodule A do\n  @x Application.compile_env(:nope, A.K)\n  :ok = :bad\nend",
            raisedIn("Elixir.A", "Elixir.MatchError `:ok = :bad`"),
        )

    /**
     * A struct or a function enumerates through its own `Enumerable` implementation, which `Enum`'s clauses call, from
     * outside `Enum` or inside it.
     */
    fun testAStructOrFunctionThroughEnumRunsItsImplementation() {
        for (stream in listOf("Stream.map([1], & &1)", "Stream.unfold(1, fn 1 -> {1, 2}; 2 -> nil end)")) {
            for (call in listOf("Enum.each(s, fn _ -> :ok = :bad end)", "Enum.reduce(s, nil, fn _, _ -> :ok = :bad end)", "Enum.map(s, fn _ -> :ok = :bad end)")) {
                assertFile(
                    "defmodule A do\n  s = $stream\n  $call\nend",
                    raisedIn("Elixir.A", "Elixir.MatchError `:ok = :bad`"),
                )
            }
        }
    }

    /** What `Enum.flat_map/2`'s function returns reads as `Enum.to_list/1` reads it, whatever enumerates it. */
    fun testWhatAFlatMapFunctionReturnsIsReadAsToList() {
        for ((returned, expected) in listOf(
            "Stream.map([2], & &1)" to "[2]",
            "Stream.unfold(2, fn 2 -> {2, 3}; 3 -> nil end)" to "[2]",
            "2..3" to "[2, 3]",
            "%{a: 1}" to "[a: 1]",
            "[2, 3]" to "[2, 3]",
        )) {
            assertFile(
                "defmodule A do\n  $expected = Enum.flat_map([1], fn _ -> $returned end)\n  :ok = :bad\nend",
                raisedIn("Elixir.A", "Elixir.MatchError `:ok = :bad`"),
            )
        }
    }

    /** `Enum.concat/2` of anything but two lists reads each through its clauses. */
    fun testConcatOfARangeRunsItsClauses() {
        assertFile(
            "defmodule A do\n  [1, 2, 3] = Enum.concat(1..2, [3])\n  :ok = :bad\nend",
            raisedIn("Elixir.A", "Elixir.MatchError `:ok = :bad`"),
        )
    }

    /** An `EEx` function as an implementation's last expression is defined there, as Elixir defines it. */
    fun testAnEexFunctionEndingAnImplementationIsDefined() =
        assertFile(
            "$STRUCT_S\n\ndefimpl String.Chars, for: S do\n  require EEx\n  $TO_STRING\nend",
            "top expanded\nmodule Elixir.S compiled [__struct__/0 def, __struct__/1 def]\n" +
                "module Elixir.String.Chars.S compiled [__impl__/1 def, to_string/1 def]",
            tables = true,
        )

    /** An `EEx` function followed by another expression in an implementation is defined there, as Elixir defines it. */
    fun testAnEexFunctionBeforeAnImplementationsLastExpressionIsDefined() =
        assertFile(
            "$STRUCT_S\n\ndefimpl String.Chars, for: S do\n  require EEx\n  $TO_STRING\n  :ok\nend",
            "top expanded\nmodule Elixir.S compiled [__struct__/0 def, __struct__/1 def]\n" +
                "module Elixir.String.Chars.S compiled [__impl__/1 def, to_string/1 def]",
            tables = true,
        )

    /** A declined statement in a matched block leaves the block's `case` selected, as the same statements written alone. */
    fun testADeclinedStatementInAMatchedBlockLeavesItsCaseSelected() =
        assertFile(
            """
            defmodule A do
              res = (
                k = :def
                d = $DECLINE
                case k do
                  :def -> def f, do: 1
                  :defp -> defp f, do: 1
                end
              )
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    fun testADeclinedStatementInADiscardedBlockLeavesItsIfSelected() =
        assertFile(
            """
            defmodule A do
              _ = (
                k = true
                d = $DECLINE
                if k do
                  def f, do: 1
                else
                  defp f, do: 1
                end
              )
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    fun testADeclinedStatementInAMatchedBlockLeavesItsForRunning() =
        assertFile(
            """
            defmodule A do
              res = (
                d = $DECLINE
                for n <- [:p, :q] do
                  def unquote(n)(), do: 1
                end
              )
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [p/0 def, q/0 def]",
            tables = true,
        )

    fun testADeclinedStatementInAMatchedBlockLeavesItsFnRunning() =
        assertFile(
            """
            defmodule A do
              res = (
                d = $DECLINE
                Enum.each([:p], fn n -> def unquote(n)(), do: 1 end)
              )
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [p/0 def]",
            tables = true,
        )

    fun testAMatchedBlockGivesItsLastValueAfterADeclinedStatement() =
        assertFile(
            """
            defmodule A do
              res = (
                d = $DECLINE
                :ok
              )
              def unquote(res)(), do: 1
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [ok/0 def]",
            tables = true,
        )

    fun testADeclinedCallInAMatchedBlockLeavesItsCaseSelected() =
        assertFile(
            """
            defmodule A do
              res = (
                k = :def
                $DECLINE
                case k do
                  :def -> def f, do: 1
                  :defp -> defp f, do: 1
                end
              )
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    fun testADeclinedStatementInACaseSubjectsBlockLeavesTheCaseSelected() =
        assertFile(
            """
            defmodule A do
              case (d = $DECLINE; :def) do
                :def -> def f, do: 1
                :defp -> defp f, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    fun testOnlyTheSelectedCondClauseDefines() =
        assertFile(
            """
            defmodule A do
              cond do
                false -> def f, do: 1
                true -> def g, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [g/0 def]",
            tables = true,
        )

    fun testOnlyTheSelectedWithElseClauseDefines() =
        assertFile(
            """
            defmodule A do
              with {:ok, _} <- :error do
                def f, do: 1
              else
                _ -> def g, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [g/0 def]",
            tables = true,
        )

    fun testTheDoOfAWithThatMatchesNothingDefinesNothing() =
        assertFile(
            """
            defmodule A do
              with {:ok, _} <- :error do
                def f, do: 1
              end
              def h, do: 1
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [h/0 def]",
            tables = true,
        )

    /**
     * A module body's `try` that rescues or catches, and its `receive`, run the clause Elixir takes, so only the
     * definitions in the bodies that run are defined, as Elixir defines them.
     */
    fun testOnlyTheBodiesATryOrReceiveRunsDefine() {
        val rows = listOf(
            "try do\n    def a(x), do: x\n  rescue\n    _ -> nil\n  end" to "a/1 def",
            "try do\n    raise \"m\"\n  rescue\n    _ -> def a(x), do: x\n  end" to "a/1 def",
            "try do\n    throw :m\n  catch\n    _ -> def a(x), do: x\n  end" to "a/1 def",
            "receive do\n    :never -> nil\n  after\n    0 -> def a(x), do: x\n  end" to "a/1 def",
            "receive do\n    :never -> nil\n  after\n    5 -> def a(x), do: x\n  end" to "a/1 def",
            "try do\n    nil\n  after\n    def a(x), do: x\n  end" to "a/1 def",
            "try do\n    raise \"m\"\n  rescue\n    _ -> defdelegate a(x), to: Tgt\n  end" to "a/1 def",
            "try do\n    throw :m\n  catch\n    _ -> defguard g(x) when is_list(x)\n  end" to "g/1 defmacro",
            "receive do\n    :never -> nil\n  after\n    0 -> defmacro mm(x), do: x\n  end" to "mm/1 defmacro",
            "try do\n    def b(x), do: x\n  rescue\n    _ -> def c(x), do: x\n  end" to "b/1 def",
            "try do\n    def b(x), do: x\n    raise \"m\"\n    def never(x), do: x\n  rescue\n    _ -> def c(x), do: x\n  end" to
                "b/1 def, c/1 def",
            "try do\n    :ok\n  rescue\n    _ -> def never(x), do: x\n  else\n    :ok -> def e(x), do: x\n  end" to "e/1 def",
            "try do\n    raise ArgumentError, \"m\"\n  rescue\n    RuntimeError -> def never(x), do: x\n    e in ArgumentError -> def r(x), do: x\n  end" to
                "r/1 def",
            "try do\n    exit(:m)\n  catch\n    :throw, _ -> def never(x), do: x\n    :exit, _ -> def x(y), do: y\n  end" to "x/1 def",
            "try do\n    raise \"m\"\n  rescue\n    _ -> def r(x), do: x\n  after\n    def af(x), do: x\n  end" to "af/1 def, r/1 def",
            "name = try do\n    raise \"m\"\n  rescue\n    _ -> :fromrescue\n  end\n\n  def unquote(name)(), do: 1" to "fromrescue/0 def",
            "try do\n    try do\n      throw :m\n    after\n      def inner_after, do: 1\n    end\n  catch\n    _ -> def outer_catch, do: 1\n  end" to
                "inner_after/0 def, outer_catch/0 def",
            "try do\n    try do\n      String.to_integer(\"x\")\n    rescue\n      e ->\n        def first, do: 1\n        reraise e, __STACKTRACE__\n    end\n  rescue\n    _ -> def second, do: 1\n  end" to
                "first/0 def, second/0 def",
            "try do\n    def b(x), do: x\n    defoverridable missing: 0\n    def never(x), do: x\n  rescue\n    ArgumentError -> def r(x), do: x\n  end" to
                "b/1 def, r/1 def",
            "try do\n    if true do\n      def b(x), do: x\n      defoverridable missing: 0\n    end\n  rescue\n    ArgumentError -> def r(x), do: x\n  end" to
                "b/1 def, r/1 def",
            "defmacro m(x), do: x\n\n  try do\n    def m(x), do: x\n  rescue\n    CompileError -> def c(x), do: x\n  end" to
                "c/1 def, m/1 defmacro",
        )

        assertEquals(
            rows.joinToString("\n") { (body, defines) -> "$body\n=> top expanded\nmodule Elixir.A compiled [$defines]" },
            rows.joinToString("\n") { (body, _) -> "$body\n=> ${file("defmodule A do\n  $body\nend", tables = true)}" },
        )
    }

    /**
     * A `receive` the evaluator can't select, as the mailbox may hold a message, may run any of its bodies, as a `cond`
     * on a value the evaluator can't produce may.
     */
    fun testADefinitionInAReceiveTheEvaluatorCannotSelectIsAsInACondItCannot() {
        val module = { select: String -> "defmodule A do\n  :erlang.send(:erlang.self(), :hello)\n\n  $select\nend" }

        val both = "top expanded\nmodule Elixir.A compiled [h/1 def, never/1 def]"

        assertFile(module("cond do\n    System.get_env(\"NEVER\") -> def h(x), do: x\n    true -> def never(x), do: x\n  end"), both, tables = true)
        assertFile(module("receive do\n    :hello -> def h(x), do: x\n  after\n    0 -> def never(x), do: x\n  end"), both, tables = true)
    }

    fun testOnlyTheSelectedTryElseClauseDefines() =
        assertFile(
            """
            defmodule A do
              try do
                :ok
              else
                :error -> def f, do: 1
                :ok -> def g, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [g/0 def]",
            tables = true,
        )

    /** A `@before_compile` callback reads what the body's `with`, `cond` or `try ... else` wrote. */
    fun testABeforeCompileCallbackReadsAWriteInASelectedBody() {
        val callback = """
            defmodule H do
              defmacro __before_compile__(env) do
                n = length(Module.get_attribute(env.module, :a))
                quote do: def(unquote(:"g#{n}")(), do: 1)
              end
            end
        """.trimIndent()

        val bodies = listOf(
            "with {:ok, x} <- {:ok, 1} do\n    @a x\n  end",
            "with {:ok, x} <- :error do\n    @a x\n  else\n    _ -> @a 2\n  end",
            "cond do\n    false -> @a 0\n    true -> @a 1\n  end",
            "try do\n    :ok\n  else\n    :error -> @a 0\n    :ok -> @a 1\n  end",
        )
        val compiled = "top expanded\nmodule Elixir.H compiled [__before_compile__/1 defmacro]\nmodule Elixir.A compiled [g1/0 def]"

        assertEquals(
            bodies.joinToString("\n\n") { "$it\n$compiled" },
            bodies.joinToString("\n\n") { body ->
                "$body\n" + file(
                    "$callback\ndefmodule A do\n  Module.register_attribute(__MODULE__, :a, accumulate: true)\n  @before_compile H\n  $body\nend",
                    tables = true,
                )
            },
        )
    }

    /** `use Phoenix.Controller`'s shape: its `__using__` writes the accumulated `@plugs` inside a `with`'s `do`. */
    fun testABeforeCompileCallbackReadsPlugsAUsingWroteInAWith() =
        assertFile(
            """
            defmodule P do
              defmacro __using__(opts) do
                quote bind_quoted: [opts: opts] do
                  require P
                  Module.register_attribute(__MODULE__, :plugs, accumulate: true)
                  @before_compile P
                  with {layout, view} <- P.__plugs__(__MODULE__, opts) do
                    P.plug(:put_new_layout, layout)
                    P.plug(:put_new_view, view)
                  end
                end
              end

              defmacro plug(plug, opts), do: quote(do: @plugs({unquote(plug), unquote(opts), true}))

              def __plugs__(_module, opts), do: {Keyword.get(opts, :layouts, []), Keyword.fetch!(opts, :formats)}

              defmacro __before_compile__(env) do
                n = length(Module.get_attribute(env.module, :plugs))
                quote do: def(unquote(:"plugs#{n}")(), do: 1)
              end
            end

            defmodule A do
              use P, formats: [:html, :json]
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.P compiled [__before_compile__/1 defmacro, __plugs__/2 def, __using__/1 defmacro, plug/2 defmacro]\n" +
                "module Elixir.A compiled [plugs2/0 def]",
            tables = true,
        )

    /**
     * A `receive` with an empty mailbox runs its `after` body, and a `try` whose `do` doesn't raise none of its
     * `rescue` bodies, so only the definitions in the bodies that run are defined, as Elixir defines them.
     */
    fun testOnlyTheBodyAReceiveOrARescuingTryRunsDefines() {
        assertFile(
            """
            defmodule A do
              receive do
                _ -> def f, do: 1
              after
                0 -> def g, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [g/0 def]",
            tables = true,
        )
        assertFile(
            """
            defmodule A do
              try do
                def f, do: 1
              rescue
                _ -> def g, do: 1
              end
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )
    }

    /**
     * With nothing in the mailbox, a `receive` runs out by its `after` timeout, at once for `0` and once it has waited
     * for a later one, and takes the `after` body, as Elixir's compile does.
     */
    fun testAReceiveWithAnEmptyMailboxTakesItsAfterBody() {
        for (timeout in listOf("0", "5")) {
            assertFile(
                receiveNames("receive do :never -> :no after $timeout -> :fromafter end"),
                "top expanded\nmodule Elixir.A compiled [fromafter/0 def]",
                tables = true,
            )
        }
    }

    /** A `receive` with only an `after`, whose `do` is an empty block, takes its `after` body too. */
    fun testAReceiveWithOnlyAnAfterTakesItsAfterBody() =
        assertFile(
            receiveNames("receive do after 0 -> :fromafter end"),
            "top expanded\nmodule Elixir.A compiled [fromafter/0 def]",
            tables = true,
        )

    /** The `after` body sees what its timeout bound. */
    fun testAnAfterBodyReadsWhatItsTimeoutBound() =
        assertFile(
            receiveNames("receive do :never -> :no after (t = 0) -> u = t; elem({:fromafter, :no}, u) end"),
            "top expanded\nmodule Elixir.A compiled [fromafter/0 def]",
            tables = true,
        )

    fun testAReceiveRunsOutByATimeoutInAVariable() =
        assertFile(
            receiveNames("receive do :never -> :no after t -> :fromafter end", before = "t = 5\n  "),
            "top expanded\nmodule Elixir.A compiled [fromafter/0 def]",
            tables = true,
        )

    /** A timeout that is neither `infinity` nor an integer from 0 to 4294967295 raises `timeout_value`. */
    fun testATimeoutAReceiveCannotWaitForRaises() {
        for (timeout in listOf("4294967296", "-1", ":infinity_not", "1.0")) {
            val receive = "receive do :never -> :no after $timeout -> :fromafter end"

            assertEquals(
                timeout,
                raisedIn("Elixir.A", "Elixir.ErlangError `name = $receive`") + " []",
                file(receiveNames(receive), tables = true),
            )
        }
    }

    /**
     * A `receive` reads its timeout even where nothing reads the `receive`'s value, so a map update there that lacks a key
     * raises on every OTP, and a `rescue` around it runs in place of the rest of the `do`.
     */
    fun testAReceiveReadsItsTimeoutWhereItsValueIsDiscarded() {
        val receive = "receive do :never -> :no after %{m | missing: 0} -> :fromafter end"

        assertEquals(
            raisedIn("Elixir.A", "Elixir.KeyError `$receive`") + " []\n\ntop expanded\nmodule Elixir.A compiled [f/0 def, r/0 def]",
            listOf(
                "defmodule A do\n  m = %{}\n  $receive\n  def f, do: 1\nend",
                "defmodule A do\n  try do\n    m = %{}\n    $receive\n    def d, do: 1\n  rescue\n    KeyError -> def r, do: 1\n  end\n  def f, do: 1\nend",
            ).joinToString("\n\n") { file(it, tables = true) },
        )
    }

    /**
     * A `receive` that may wait for a message declines: one that waits for ever, one with no `after`, and one after a
     * message was sent or code the evaluator declined ran, before it or in its timeout, where the mailbox isn't known to
     * be empty.
     */
    fun testAReceiveThatMayGetAMessageDeclines() {
        val declined = "top expanded\nmodule Elixir.A stopped `unquote(name)` []"

        for ((before, receive) in listOf(
            "" to "receive do :never -> :no after :infinity -> :fromafter end",
            "" to "receive do :never -> :fromafter end",
            "send(self(), :hello)\n  " to "receive do :never -> :no after 0 -> :fromafter end",
            "_ = $DECLINE\n  " to "receive do :never -> :no after 0 -> :fromafter end",
            "" to "receive do :message -> :fromdo after (case :erlang.send(:erlang.self(), :message) do\n    :message -> 0\n    _ -> :erlang.error(:unexpected)\n  end) -> :fromafter end",
        )) {
            assertEquals("$before$receive", declined, file(receiveNames(receive, before), tables = true))
        }
    }

    /** A `try` or `receive` with an option that isn't a pair is left to its expansion, which Elixir's rejects before any body runs. */
    fun testATryOrReceiveWhoseOptionIsntAPairStopsAtIt() {
        for (call in listOf("try", "receive")) {
            for (options in listOf("[:oops]", "[:oops, do: (def g, do: 1)]")) {
                assertEquals(
                    "$call($options)",
                    "top unported `:oops`\nmodule Elixir.A stopped `:oops` []",
                    file("defmodule A do\n  $call($options)\n  def f, do: 1\nend", tables = true),
                )
            }
        }
    }

    /** A module that defines the function [receive] names, after [before]. */
    private fun receiveNames(receive: String, before: String = "") =
        "defmodule A do\n  ${before}name = $receive\n  def unquote(name)(), do: 1\nend"

    /** A block's statement is whole wherever the block is, so one in a list's part leaves the list known. */
    fun testADeclinedStatementInABlockInAListPartLeavesTheListKnown() =
        assertFile(
            """
            defmodule A do
              res = [(d = $DECLINE; :f), 2]
              def unquote(hd(res))(), do: 1
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    fun testADeclinedStatementInAFilesMatchedBlockLeavesItsCaseSelected() =
        assertFile(
            """
            res = (
              k = :one
              d = $DECLINE
              case k do
                :one -> defmodule F1, do: nil
                :two -> defmodule F2, do: nil
              end
            )
            """.trimIndent(),
            "top expanded\nmodule Elixir.F1 compiled []",
            tables = true,
        )

    /** A raise after a declined statement isn't certain, so the match stops rather than raising, where Elixir raises. */
    fun testARaiseAfterADeclinedStatementInAMatchedBlockStops() {
        val match = "res = (\n    d = $DECLINE\n    raise \"boom\"\n  )"

        assertFile("defmodule A do\n  $match\nend", "top unported `$match`\nmodule Elixir.A stopped `$match` []", tables = true)
    }

    /** Where the subject itself declined, no clause is selected, so each runs unordered and the module stops. */
    fun testAnUnknownSubjectInAMatchedBlockStillRunsEveryClause() {
        val match = "res = (\n    k = $DECLINE\n    case k do\n      :def -> def f, do: 1\n      :defp -> defp f, do: 1\n    end\n  )"

        assertFile("defmodule A do\n  $match\nend", "top expanded\nmodule Elixir.A stopped `$match` [f/0 def]", tables = true)
    }

    fun testALastExpressionReadingADeclinedStatementStaysUnknown() =
        assertFile(
            """
            defmodule A do
              res = (
                y = $DECLINE
                y
              )
              def f, do: unquote(res)
            end
            defmodule B do
              def unquote(:"g#{A.f()}")(), do: 1
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [f/0 def]\nmodule Elixir.B stopped `unquote(:\"g#{A.f()}\")` []",
            tables = true,
        )

    /**
     * A `def` in a `for` the evaluator declines, which it steps unordered, doesn't end the module's run: Elixir may run it
     * any number of times, and a project that compiles doesn't raise there. The module is still reported at that stop.
     */
    fun testAnUnnamedDefinitionInAnUnorderedUnitLeavesTheModulesRunGoing() =
        assertFile(
            "defmodule M do\n  $UNNAMED_IN_DECLINED_FOR\n  def later, do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` [later/0 def]",
            tables = true,
        )

    /** An attribute write stepped unordered, whose value isn't known, doesn't end the module's run either. */
    fun testAnUncheckedWriteInAnUnorderedUnitLeavesTheModulesRunGoing() =
        assertFile(
            "defmodule M do\n  for x <- String.to_charlist(inspect(self())) do\n    @file x\n  end\n  def later, do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `for x <- String.to_charlist(inspect(self())) do\n    @file x\n  end` [later/0 def]",
            tables = true,
        )

    /** Nor does a nested module stepped unordered, whose body raises where the run may not go. */
    fun testANestedModuleThatRaisesInAnUnorderedUnitLeavesTheModulesRunGoing() =
        assertFile(
            "defmodule M do\n  for _ <- String.to_charlist(inspect(self())) do\n    defmodule N do\n      raise ArgumentError\n    end\n  end\n  def later, do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `for _ <- String.to_charlist(inspect(self())) do\n    defmodule N do\n      raise ArgumentError\n    end\n  end` [later/0 def]\n  module Elixir.M.N stopped `raise ArgumentError` []",
            tables = true,
        )

    /**
     * A definition after a part that raised is never reached by the evaluator, so the walk steps it unordered: the
     * conflict it raises isn't the module's run ending, so the definition after it is stored with its body expanded, while
     * the report keeps that the module may raise.
     */
    fun testAConflictInAUnitPastARaisingPartLeavesTheModulesRunGoing() {
        val code = "defmodule M do\n  def f, do: 1\n  IO.inspect(Foo.bar(), raise(ArgumentError), defp(f, do: 2))\n  def later, do: 1\nend"

        assertFile(
            code,
            "top unported `IO.inspect(Foo.bar(), raise(ArgumentError), defp(f, do: 2))`\nmodule Elixir.M stopped `IO.inspect(Foo.bar(), raise(ArgumentError), defp(f, do: 2))` [f/0 def, later/0 def]",
            tables = true,
        )

        val module = expandedModule(code)

        assertEquals(true, (module.ended as Ended.Stopped).mayRaise)
        assertTrue(module.units.single { it.owner == later() }.expansion is Expansion.Expanded)
    }

    /** Past a part that only declined the evaluator does reach the definition, at its place: its conflict ends the run. */
    fun testAConflictInAUnitReachedPastADeclinedPartEndsTheModulesRun() =
        assertFile(
            "defmodule M do\n  def f, do: 1\n  IO.inspect(Foo.bar(), defp(f, do: 2))\n  def later, do: 1\nend",
            raisedIn("Elixir.M", "changed_kind `defp(f, do: 2)`") + " [f/0 def]",
            tables = true,
        )

    /** `Module.defines?/2` of a name the table lacks isn't known beside an unnamed entry: that entry may be the name. */
    fun testDefinesOfAnAbsentNameBesideAnUnnamedEntryDeclines() =
        assertFile(
            "defmodule M do\n  $UNNAMED_IN_DECLINED_FOR\n  def unquote(if Module.defines?(__MODULE__, {:g, 0}), do: :y, else: :n)(), do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` []",
            tables = true,
        )

    /** A name the table holds stays known beside an unnamed entry, and after a stop stepped unordered. */
    fun testDefinesOfAPresentNameBesideAnUnnamedEntryAnswers() =
        assertFile(
            "defmodule M do\n  def g, do: 1\n  $UNNAMED_IN_DECLINED_FOR\n  $NAMED_BY_DEFINES_OF_G\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` [g/0 def, y/0 def]",
            tables = true,
        )

    /** `Module.delete_definition/2` of a name the table lacks can't be applied beside an unnamed entry: the walk stops in order. */
    fun testDeleteDefinitionOfAnAbsentNameBesideAnUnnamedEntryStops() {
        if (!DELETES_DEFINITIONS(legLevel())) return

        assertFile(
            "defmodule M do\n  def g, do: 1\n  $UNNAMED_IN_DECLINED_FOR\n  Module.delete_definition(__MODULE__, {:h, 0})\n  $NAMED_BY_DEFINES_OF_G\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` [g/0 def]",
            tables = true,
        )
    }

    /** An unordered `def` leaves `@file` unknown, so a later definition is moved, and its `location: :keep` still stops. */
    fun testAQuoteKeepingItsLocationAfterAnUnorderedDefinitionStops() {
        val module = expandedModule("defmodule M do\n  $UNNAMED_IN_DECLINED_FOR\n  def later, do: quote(location: :keep, do: 1)\nend")

        assertTrue(module.units.single { it.owner == later() }.expansion is Expansion.Unported)
    }

    /** An `if` that only raises, of a test that declines, is passed over whichever arm comes first: the walk goes on in order. */
    fun testAnIfThatOnlyRaisesOfADecliningTestLeavesTheTablesKnown() =
        assertFile(
            "defmodule M do\n  def g, do: 1\n  $UNNAMED_IN_DECLINED_FOR\n  if Module.defines?(__MODULE__, {:h, 0}) do\n    raise ArgumentError, inspect(__MODULE__)\n  end\n  $NAMED_BY_DEFINES_OF_G\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` [g/0 def, y/0 def]",
            tables = true,
        )

    /** The mirror order of [testAnIfThatOnlyRaisesOfADecliningTestLeavesTheTablesKnown]: the raise arm first. */
    fun testAnIfThatOnlyRaisesFirstOfADecliningTestLeavesTheTablesKnown() =
        assertFile(
            "defmodule M do\n  def g, do: 1\n  $UNNAMED_IN_DECLINED_FOR\n  if Module.defines?(__MODULE__, {:h, 0}) do\n    :ok\n  else\n    raise ArgumentError, inspect(__MODULE__)\n  end\n  $NAMED_BY_DEFINES_OF_G\nend",
            "top expanded\nmodule Elixir.M stopped `$UNNAMED_IN_DECLINED_FOR` [g/0 def, y/0 def]",
            tables = true,
        )

    /** The arm a raise leaves is taken where its test declines. */
    fun testACaseArmLeftByARaiseIsTaken() =
        assertFile(
            "defmodule M do\n  z = case Foo.bar() do\n    x when is_atom(x) -> :a\n    _ -> raise ArgumentError\n  end\n  def unquote(z)(), do: 1\nend",
            "top expanded\nmodule Elixir.M compiled [a/0 def]",
            tables = true,
        )

    /** A write the walk applies gives the arm left no module, so it is still taken. */
    fun testACaseArmLeftByARaiseIsTakenBesideAWriteTheWalkApplies() =
        assertFile(
            "defmodule M do\n  z = case Foo.bar() do\n    x when is_atom(x) ->\n      @k 1\n      :a\n    _ -> raise ArgumentError\n  end\n  def unquote(z)(), do: 1\nend",
            "top expanded\nmodule Elixir.M compiled [a/0 def]",
            tables = true,
        )

    /** The same, written as a call of the writer. */
    fun testACaseArmLeftByARaiseIsTakenBesideACallOfAWriter() =
        assertFile(
            "defmodule M do\n  z = case Foo.bar() do\n    x when is_atom(x) ->\n      Module.put_attribute(__MODULE__, :k, 1)\n      :a\n    _ -> raise ArgumentError\n  end\n  def unquote(z)(), do: 1\nend",
            "top expanded\nmodule Elixir.M compiled [a/0 def]",
            tables = true,
        )

    /** The arm left stays unbound: a body that reads its pattern's variable declines. */
    fun testACaseArmLeftByARaiseDeclinesReadingItsVariable() =
        assertFile(
            "defmodule M do\n  z = case Foo.bar() do\n    x when is_atom(x) -> x\n    _ -> raise ArgumentError\n  end\n  def unquote(z)(), do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `unquote(z)` []",
            tables = true,
        )

    /** A declined call of a function that writes one attribute by name leaves the module's other attributes known. */
    fun testADeclinedCallWritingANamedAttributeLeavesTheOthersKnown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @other :o\n  @written :w\n  Callee.named(__MODULE__)\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** A declined call of a function that writes through a name it computes may have written any attribute of the module. */
    fun testADeclinedCallWritingThroughAComputedNameMarksTheWholeModule() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @other :o\n  Callee.computed(__MODULE__)\n  def unquote(@other)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** So may code that holds such a call, where only what its callee can write says what it marks. */
    fun testADeclinedForWritingThroughAComputedNameMarksTheWholeModule() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @other :o\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.computed(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** Code that may call a function that removes a definition may have removed any: `Module.defines?/2` isn't known. */
    fun testADeclinedForRemovingADefinitionLeavesDefinesUnknown() {
        if (!DELETES_DEFINITIONS(legLevel())) return

        assertFile(
            "$CALLEE\ndefmodule M do\n  def g, do: 1\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.removes(__MODULE__)\n  end\n  $NAMED_BY_DEFINES_OF_G\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(if Module.defines?(__MODULE__, {:g, 0}), do: :y, else: :n)` [g/0 def]",
            tables = true,
        )
    }

    /** In code that may call it, a delete of an attribute known to hold nothing writes nothing. */
    fun testADeclinedForDeletingAnEmptyAttributeLeavesItKnown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.deletes(__MODULE__)\n  end\n  def unquote(@absent || :o)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M compiled [o/0 def]",
            tables = true,
        )

    /** A delete of an attribute that holds a value is a write of it. */
    fun testADeclinedForDeletingAHeldAttributeLeavesItUnknown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @absent :a\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.deletes(__MODULE__)\n  end\n  def unquote(@absent || :o)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@absent || :o)` []",
            tables = true,
        )

    /** Each attribute a callee deletes through a list of names read from the module is named by that list. */
    fun testADeclinedForDeletingThroughAListedNameWritesEachElement() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @names [:one]\n  @one :a\n  @other :o\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.listed(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@one)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@one)` [o/0 def]",
            tables = true,
        )

    /** A delete of an empty attribute that doesn't accumulate removes it, so it is a write. */
    fun testADeclinedForDeletingAnEmptyListAttributeLeavesItUnknown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @foo []\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.drops(__MODULE__)\n  end\n  def unquote(if @foo == [], do: :a, else: :b)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(if @foo == [], do: :a, else: :b)` []",
            tables = true,
        )

    /** A delete of an accumulating attribute that holds nothing leaves it as it was. */
    fun testADeclinedForDeletingAnEmptyAccumulatingAttributeLeavesItKnown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  Module.register_attribute(__MODULE__, :foo, accumulate: true)\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.drops(__MODULE__)\n  end\n  def unquote(if @foo == [], do: :a, else: :b)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M compiled [a/0 def]",
            tables = true,
        )

    /** A declined call's other arguments may give the module too: what they hold marks it whole, as in code that holds the call. */
    fun testADeclinedCallGivenTheModuleInAFunctionMarksTheWholeModule() =
        assertDeclinedCallMarksTheWholeModule("fn -> Callee.computed(__MODULE__) end")

    fun testADeclinedCallGivenTheModuleInAListMarksTheWholeModule() = assertDeclinedCallMarksTheWholeModule("[__MODULE__]")

    fun testADeclinedCallGivenTheModuleInAMapMarksTheWholeModule() = assertDeclinedCallMarksTheWholeModule("%{module: __MODULE__}")

    /** A `for` over a value not known may run its body no times, so it gives the accumulator it started from too. */
    fun testAnAccumulatorOfAForOverAnUnknownMarksTheModuleItHolds() =
        assertGivenLaterMarksTheWholeModule(
            "acc =\n    for _ <- String.to_charlist(inspect(self())), reduce: __MODULE__ do\n      _ -> :done\n    end\n\n  Callee.given(acc)",
        )

    /** Before 1.18, `__struct__/1` builds on an attribute the evaluator doesn't know: the struct holds what it was given. */
    fun testAStructOnAnUnknownStructMarksTheModuleItHolds() =
        assertGivenLaterMarksTheWholeModule(
            "s = %S{module: __MODULE__}\n  Callee.given(s)",
            "defmodule S do\n  defstruct [:module]\nend\n",
            "\nmodule Elixir.S compiled [__struct__/0 def, __struct__/1 def]",
        )

    /**
     * A module-body read of an attribute whose value isn't known is a value not known, so the statements after it
     * still run: `Phx.New.Generator` reads one in a `case`, `Req.Steps` in a doc.
     */
    fun testAModuleBodyReadOfAnAttributeNotKnownIsAValueNotKnown() = assertLoadCheckKnownAfter("@x $NOT_KNOWN\n  @y @x")

    /** So is the value a `Module.delete_attribute/2` returns, as `ExUnit.Case.register_test/6` uses. */
    fun testModuleDeleteAttributeOfAnAttributeNotKnownIsAValueNotKnown() =
        assertLoadCheckKnownAfter("@x $NOT_KNOWN\n  @y Module.delete_attribute(__MODULE__, :x)")

    /** So is the list a `Module.get_attribute/2` of an accumulating attribute holding one gives, as `ExPhoneNumber.Metadata` reads. */
    fun testAGetAttributeOfAnAccumulatingAttributeHoldingOneNotKnownIsAValueNotKnown() =
        assertLoadCheckKnownAfter(
            "Module.register_attribute(__MODULE__, :acc, accumulate: true)\n  @acc 1\n" +
                "  @acc $NOT_KNOWN\n  @y Module.get_attribute(__MODULE__, :acc)",
        )

    /**
     * A doc interpolating an attribute written from an interpolated value not known, as `Req.Steps` documents its
     * `@user_agent`, leaves a later load check known. Elixir raises for the stand-in at the write, as the real value, a
     * binary, never does, so the interpolation assumes the raise doesn't happen.
     */
    fun testADocInterpolatingAnAttributeHoldingAnInterpolatedValueNotKnownLeavesALoadCheckKnown() {
        val code =
            "defmodule M do\n  @ua \"req/#{$NOT_KNOWN}\"\n  @doc \"ua #{@ua}\"\n  def g, do: 1\n  $PICK_A_LOADED_CHECK\nend"

        assertFile(code, "top expanded\nmodule Elixir.M compiled [b/0 def, g/0 def]", tables = true)
        assertTrue(lastModule(code).assumed)
    }

    /**
     * A `case` over an attribute whose value isn't known takes no arm as known, as `Phx.New.Generator`'s over its
     * version does.
     */
    fun testACaseOnAnAttributeNotKnownTakesNoArmAsKnown() =
        assertFile(
            "defmodule M do\n  @x $NOT_KNOWN\n  case @x do\n    %{pre: \"dev\"} -> def(a, do: 1)\n    _ -> def(b, do: 1)\n  end\nend",
            "top expanded\nmodule Elixir.M compiled [a/0 def, b/0 def]",
            tables = true,
        )

    /** [statements] in a module body leave [PICK_A_LOADED_CHECK] known: only `b` is defined. */
    private fun assertLoadCheckKnownAfter(statements: String) =
        assertFile(
            "defmodule M do\n  $statements\n  $PICK_A_LOADED_CHECK\nend",
            "top expanded\nmodule Elixir.M compiled [b/0 def]",
            tables = true,
        )

    private fun assertGivenLaterMarksTheWholeModule(statements: String, before: String = "", beforeReport: String = "") =
        assertFile(
            "$CALLEE\n${before}defmodule M do\n  @other :o\n  $statements\n  def unquote(@other)(), do: 1\nend",
            "$CALLEE_REPORT$beforeReport\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    private fun assertDeclinedCallMarksTheWholeModule(other: String) =
        assertGivenLaterMarksTheWholeModule("Callee.runs(__MODULE__, :erlang.whereis(:foo), $other)")

    /** A recursion given the env, which holds what isn't known, ends on the attribute it pops, as in Elixir. */
    fun testARecursionOverTheEnvThatEndsOnAnAttribute() =
        assertFile(
            "defmodule Q do\n  def drain(module, env) do\n    case Module.get_attribute(module, :pending) do\n      [] -> []\n\n" +
                "      [h | t] ->\n        Module.put_attribute(module, :pending, t)\n        [h | drain(module, env)]\n    end\n  end\nend\n\n" +
                "defmodule M do\n  @pending [:a, :b]\n  @names Q.drain(__MODULE__, __ENV__)\n  if @pending == [], do: def(done?, do: true)\nend\n",
            "top expanded\nmodule Elixir.Q compiled [drain/2 def]\nmodule Elixir.M compiled [done?/0 def]",
            tables = true,
        )

    /** A delete of an attribute set to `nil` removes its row, which `Module.has_attribute?/2` reads. */
    fun testADeclinedForDeletingAStoredNilLeavesWhetherItIsThereUnknown() =
        assertFile(
            "defmodule Callee do\n  def f(m), do: Module.delete_attribute(m, :stored)\nend\ndefmodule M do\n  @other :o\n  @stored nil\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(Module.has_attribute?(__MODULE__, :stored))(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(Module.has_attribute?(__MODULE__, :stored))` [o/0 def]",
            tables = true,
        )

    /** A read of an attribute holding the module gives the module, and what's written through it is written to it. */
    fun testADeclinedForWritingThroughAnAttributeHoldingTheModuleMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def w(n), do: Module.put_attribute(n, :written, :p)\n  def f(m) do\n    n = Module.get_attribute(m, :target)\n    w(n)\n  end\nend\ndefmodule M do\n  @target __MODULE__\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** Another call the decline holds may have put the module in the attribute before this one reads it. */
    fun testADeclinedForReadingAnAttributeAnotherCallWritesMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def w(n), do: Module.put_attribute(n, :written, :p)\n  def a(m), do: Module.put_attribute(m, :target, m)\n  def b(m) do\n    n = Module.get_attribute(m, :target)\n    w(n)\n  end\nend\ndefmodule M do\n  @target nil\n  @other :o\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.a(__MODULE__)\n    Callee.b(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [a/1 def, b/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** A list of names the callee itself changes isn't the list the module holds at the call. */
    fun testADeclinedForWritingThroughAListItChangesMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    Module.put_attribute(m, :names, [:written])\n    for n <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n  end\nend\ndefmodule M do\n  @names []\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** So is a list another call the decline holds changes. */
    fun testADeclinedForWritingThroughAListAnotherCallChangesMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def a(m), do: Module.put_attribute(m, :names, [:written])\n  def b(m) do\n    for n <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n  end\nend\ndefmodule M do\n  @names []\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.a(__MODULE__)\n    Callee.b(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [a/1 def, b/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** So is a list the code the decline holds changes itself. */
    fun testADeclinedForWritingThroughAListItsBodyChangesMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def b(m) do\n    for n <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n  end\nend\ndefmodule M do\n  @names []\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Module.put_attribute(__MODULE__, :names, [:written])\n    Callee.b(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [b/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** A `lists` function no native answers runs from its clauses, which may call a writer it is given. */
    fun testADeclinedForGivingAWriterToAListsFunctionRunFromItsClausesMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def w(x, m) do\n    Module.put_attribute(m, :written, x)\n    m\n  end\n  def f(m), do: :lists.foldr(&w/2, m, [:p])\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def, w/2 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** A raise's argument runs before it, and a `try` can catch the raise. */
    fun testADeclinedForWritingInTheArgumentOfACaughtRaiseMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    try do\n      :erlang.error(Module.put_attribute(m, :written, :p))\n    rescue\n      _ -> :ok\n    end\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** The same, written in the module's own declined code. */
    fun testADeclinedForWritingInTheArgumentOfACaughtRaiseItHoldsMarksWhatItWrites() =
        assertFile(
            "defmodule M do\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(Module.put_attribute(__MODULE__, :written, :p))\n    rescue\n      _ -> :ok\n    end\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** The same, through a callee called in the raise's argument. */
    fun testADeclinedForCallingAWriterInTheArgumentOfACaughtRaiseMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def b(m), do: Module.put_attribute(m, :written, :p)\nend\ndefmodule M do\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(Callee.b(__MODULE__))\n    rescue\n      _ -> :ok\n    end\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [b/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** The same, given the module through a variable bound outside the declined code. */
    fun testADeclinedForCallingAWriterGivenABoundVariableInTheArgumentOfACaughtRaiseMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def b(m), do: Module.put_attribute(m, :written, :p)\nend\ndefmodule M do\n  @other :o\n  @written :w\n  m = __MODULE__\n  for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(Callee.b(m))\n    rescue\n      _ -> :ok\n    end\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [b/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** The same, the variable's value holding the module. */
    fun testADeclinedForCallingAWriterGivenAVariableHoldingTheModuleInTheArgumentOfACaughtRaiseMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def b([m]), do: Module.put_attribute(m, :written, :p)\nend\ndefmodule M do\n  @other :o\n  @written :w\n  opts = [__MODULE__]\n  for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(Callee.b(opts))\n    rescue\n      _ -> :ok\n    end\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [b/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** A raise's argument writing through a name it computes marks the whole module. */
    fun testADeclinedForWritingAComputedNameInTheArgumentOfACaughtRaiseMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    try do\n      :erlang.error(Module.put_attribute(m, String.to_atom(\"written\"), :p))\n    rescue\n      _ -> :ok\n    end\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** The same, through a callee called in the raise's argument, which writes through a name it computes. */
    fun testADeclinedForCallingAComputedWriterInTheArgumentOfACaughtRaiseMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def b(m), do: Module.put_attribute(m, String.to_atom(\"written\"), :p)\nend\ndefmodule M do\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(Callee.b(__MODULE__))\n    rescue\n      _ -> :ok\n    end\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [b/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /**
     * A raise in a `try`'s `do`, in a loop the walk doesn't follow the run of, goes to the `try`'s clauses: one that
     * takes it runs, and one that doesn't stops the module at the loop, which Elixir may raise in.
     */
    fun testARaiseInALoopTheWalkDoesntFollowGoesToTheTryAroundIt() {
        val loop = { rescue: String ->
            "for _ <- String.to_charlist(inspect(self())) do\n    try do\n      :erlang.error(:x)\n    rescue\n      $rescue\n    end\n  end"
        }

        assertFile(
            "defmodule A do\n  ${loop("ErlangError -> def r, do: 1")}\n  def f, do: 1\nend",
            "top expanded\nmodule Elixir.A compiled [f/0 def, r/0 def]",
            tables = true,
        )
        val uncaught = loop("ArgumentError -> :ok")

        assertFile(
            "defmodule A do\n  $uncaught\n  def f, do: 1\nend",
            "top unported `$uncaught`\nmodule Elixir.A stopped `$uncaught` [f/0 def]",
            tables = true,
        )
    }

    /**
     * An error computed from tables an earlier iteration may have changed, in a loop the walk doesn't follow the run
     * of, isn't a raise the `try` around it takes: here Elixir defines `missing/0` first, and nothing raises.
     */
    fun testAnErrorFromUncertainTablesInALoopTheWalkDoesntFollowIsNotCaught() {
        val loop = "for x <- (:erlang.send(:erlang.self(), :decline); receive do :decline -> [:missing] after 0 -> [:missing] end) do\n    try do\n      def unquote(x)(), do: 1\n      defoverridable missing: 0\n    rescue\n      ArgumentError -> def r, do: 1\n    end\n  end"

        assertFile("defmodule A do\n  $loop\nend", "top expanded\nmodule Elixir.A stopped `$loop` []", tables = true)
    }

    /** Elixir's module compiles. The `rescue` writes `r/0` and is taken as one that may have run, so the module stops there. */
    fun testAnErrorFromTheTablesInCodeThatMayNotHaveRunPassesToTheTryAroundIt() {
        val outer = "try do\n    try do\n      defoverridable missing: 0\n    after\n      Application.fetch_env!(:nope, \"k\")\n    end\n  rescue\n    ArgumentError -> def r, do: 1\n  end"

        assertFile(
            "defmodule A do\n  $outer\n  def f, do: 1\nend",
            "top expanded\nmodule Elixir.A stopped `$outer` [f/0 def, r/0 def]",
            tables = true,
        )
    }

    fun testAnErrorInCodeTheWalkDoesntFollowInsideACatchingTryStopsTheModuleBeforeTheRescueElixirRuns() =
        assertFile(
            "defmodule A do\n  try do\n    if :erlang.send(:erlang.self(), :d) == :d do\n      defoverridable missing: 0\n    end\n  rescue\n    ArgumentError -> def r, do: 1\n  end\n  def f, do: 1\nend",
            "top unported `defoverridable missing: 0`\nmodule Elixir.A stopped `defoverridable missing: 0` [f/0 def]",
            tables = true,
        )

    /**
     * A unit's error computed from the tables, which ends code that may not have run, as an `after` that may have raised
     * follows it, passes to the `try` around the module's `defmodule` that catches: Elixir's `after` raises before `f/0`,
     * so the module raises with nothing defined, and the rescue compiles `R`.
     */
    fun testAnErrorFromTheTablesInCodeThatMayNotHaveRunPassesToATryAroundTheModule() =
        assertFile(
            "try do\n  defmodule A do\n    if true do\n      try do\n        defoverridable missing: 0\n      after\n        Application.fetch_env!(:nope, \"k\")\n      end\n    end\n    def f, do: 1\n  end\nrescue\n  ArgumentError ->\n    defmodule R do\n      def r, do: 1\n    end\nend",
            "top expanded\nmodule Elixir.A raised overridable_not_defined `defoverridable missing: 0` []\nmodule Elixir.R compiled [r/0 def]",
            tables = true,
        )

    /** A read's default runs. */
    fun testADeclinedForWritingInTheDefaultOfAReadMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def f(m), do: Module.get_attribute(m, :other, Module.put_attribute(m, :written, :p))\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** A `super` given the module writes what the definition it calls writes. */
    fun testADeclinedForReachingASuperGivenTheModuleMarksWhatItCallsWrites() =
        assertFile(
            "defmodule Callee do\n  def f(module), do: Module.put_attribute(module, :written, :p)\n  defoverridable f: 1\n  def f(module), do: super(module)\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f (overridable 1)/1 defp, f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** A variable a pattern's macro binds holds the module, as one written there does. */
    fun testADeclinedForWritingThroughAVariableAMacroInAHeadBindsMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def w(x), do: Module.put_attribute(x, :written, :p)\n  def f(bind()), do: w(n)\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAVariableAMacroInAMatchBindsMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def w(x), do: Module.put_attribute(x, :written, :p)\n  def f(m) do\n    bind() = m\n    w(n)\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAVariableAMacroInACaseBindsMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  defmacrop read, do: quote(do: var!(n))\n  def w(x), do: Module.put_attribute(x, :written, :p)\n  def f(m) do\n    case m do\n      bind() -> w(read())\n    end\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def, read/0 defmacrop, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAVariableAMacroInAGeneratorBindsMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def w(x), do: Module.put_attribute(x, :written, :p)\n  def f(m) do\n    for bind() <- [m], do: w(n)\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** After `^n = m`, `n` holds the module too. */
    fun testADeclinedForWritingThroughAPinnedVariableMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def w(x), do: Module.put_attribute(x, :written, :p)\n  def f(m) do\n    n = String.to_atom(\"Elixir.M\")\n    ^n = m\n    w(n)\n  end\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def, w/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAMacroInAGeneratorNamesMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def f(m) do\n    for bind() <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAGeneratorNamesWhoseVariableIsMatchedAgainMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    for n <- Module.get_attribute(m, :names) do\n      n = :other\n      Module.put_attribute(m, n, :p)\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAGeneratorNamesWhoseVariableAClauseBindsMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    for n <- Module.get_attribute(m, :names) do\n      case :other do\n        n -> Module.put_attribute(m, n, :p)\n      end\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAGeneratorInAGeneratorNamesByTheSameVariableMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def f(m) do\n    for n <- Module.get_attribute(m, :others) do\n      for bind() <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAfterAnInnerGeneratorOfTheSameVariableMarksWhatTheOuterOneNames() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    for n <- Module.get_attribute(m, :others) do\n      for n <- Module.get_attribute(m, :names), do: n\n      Module.put_attribute(m, n, :p)\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListByAnotherVariableThanTheMacrosOwnMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: n)\n  def f(m, n) do\n    for bind() <- Module.get_attribute(m, :names), do: Module.put_attribute(m, n, :p)\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__, :other)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/2 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAWithElseReadingTheVariableFromBeforeItMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    n = :other\n    with n <- Module.get_attribute(m, :names), true <- is_nil(n) do\n      n\n    else\n      _ -> Module.put_attribute(m, n, :p)\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAForsIntoReadingTheVariableFromBeforeItMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    n = :other\n    for n <- Module.get_attribute(m, :names), into: (Module.put_attribute(m, n, :p); []), do: n\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAForsReduceReadingTheVariableFromBeforeItMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    n = :other\n    for n <- Module.get_attribute(m, :names), reduce: (Module.put_attribute(m, n, :p); 0) do\n      acc -> acc\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListAWithElseInAForReadingTheForsVariableMarksWhatTheForNames() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    for n <- Module.get_attribute(m, :others) do\n      with n <- Module.get_attribute(m, :names), true <- is_atom(n) do\n        n\n      else\n        _ -> Module.put_attribute(m, n, :p)\n      end\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @others [:other]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListReadOfAVariableBoundToAnotherModuleMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  def f(m) do\n    g = m\n    m = Outer\n    for n <- Module.get_attribute(m, :names), do: Module.put_attribute(g, n, :p)\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    fun testADeclinedForWritingThroughAListReadOfAMacroBoundVariableBoundToAnotherModuleMarksTheWholeModule() =
        assertFile(
            "defmodule Callee do\n  defmacrop bind, do: quote(do: var!(n))\n  def f(m) do\n    for bind() <- [m] do\n      n = Outer\n      for a <- Module.get_attribute(n, :names), do: Module.put_attribute(m, a, :p)\n    end\n  end\nend\ndefmodule M do\n  @names [:written]\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.Callee compiled [bind/0 defmacrop, f/1 def]\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** A known divergence: a call followed into an Elixir callee's clauses has its arguments unread, so Elixir's `:p` is read as `:w`. */
    fun testADeclinedForMissesAWriteInAnArgumentOfAFollowedCall() =
        assertFile(
            "defmodule Callee do\n  def id(x, _m), do: x\n  def f(m), do: id(Module.put_attribute(m, :written, :p), m)\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def, id/2 def]\nmodule Elixir.M compiled [o/0 def, w/0 def]",
            tables = true,
        )

    /** An Erlang callee's clauses are followed with the call's arguments read, so a write in one is marked. */
    fun testADeclinedForWritingInTheArgumentOfAnErlangCallMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def f(m), do: :lists.delete(Module.put_attribute(m, :written, :p), [m])\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** The same, for an Erlang module no native answers. */
    fun testADeclinedForWritingInTheArgumentOfAnErlangCallNoNativeAnswersMarksWhatItWrites() =
        assertFile(
            "defmodule Callee do\n  def f(m), do: :proplists.delete(Module.put_attribute(m, :written, :p), [m])\nend\n$GIVEN_TO_CALLEE_F",
            "top expanded\nmodule Elixir.Callee compiled [f/1 def]\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    /** A BIF no native answers writes nothing it is given, where the module calls it as where a callee does. */
    fun testADeclinedBifGivenTheModuleMarksNothing() =
        assertFile(
            "defmodule M do\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    :erlang.module_loaded(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "top expanded\nmodule Elixir.M compiled [o/0 def, w/0 def]",
            tables = true,
        )

    /** A known divergence: from debug info a default-argument clause calls through `super`, which isn't followed. */
    fun testADeclinedForMissesAWriteThroughADefaultArgumentClauseFromDebugInfo() {
        val compiled = Quoter.compile(
            "for {module, binary} <- Code.compile_string(${elixirString("defmodule Callee do\n  def f(m, x \\\\ :p), do: Module.put_attribute(m, :written, x)\nend")}) do\n" +
                "  IntellijElixir.Quoter.Probe.send(__ENV__, {:module, module, binary})\n" +
                "end\n",
            COMPILE_TIMEOUT,
        )

        assertEquals(OtpErlangAtom("ok"), compiled.status)

        val copies = copies(
            compiled.messages.associate { message ->
                val elements = (message as OtpErlangTuple).elements()

                (elements[1] as OtpErlangAtom).atomValue() to (elements[2] as OtpErlangBinary).binaryValue()
            },
        )

        assertFile(
            GIVEN_TO_CALLEE_F,
            "top expanded\nmodule Elixir.M compiled [o/0 def, w/0 def]",
            tables = true,
            run = RunInputs(
                exports = exportsOver(copies),
                clauses = clausesOver(copies),
            ),
        )
    }

    /** A subject given the module isn't passed over where the arm left's test holds on it, and its mark stands. */
    fun testASoleArmTakingASubjectGivenTheModuleDeclines() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @other :o\n  case Callee.given(__MODULE__) do\n    x -> x\n    _ -> raise ArgumentError\n  end\n  def unquote(@other)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@other)` []",
            tables = true,
        )

    /** A subject whose call the summary says writes a named attribute was given the module, so an arm left isn't taken. */
    fun testAnArmLeftByARaiseIsNotTakenOfASubjectThatWritesANamedAttribute() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  z = if Callee.named(__MODULE__) do\n    raise ArgumentError\n  else\n    :a\n  end\n  def unquote(z)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(z)` []",
            tables = true,
        )

    /** A `for` the evaluator declines holds what a callee writes through the module it names, no more. */
    fun testADeclinedForCallingANamedWriterLeavesTheOthersKnown() =
        assertFile(
            "$CALLEE\ndefmodule M do\n  @other :o\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.writes(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend",
            "$CALLEE_REPORT\nmodule Elixir.M stopped `unquote(@written)` [o/0 def]",
            tables = true,
        )

    private fun expandedModule(code: String): ExpansionResult = expandedModules(code).single()

    private fun expandedModules(
        code: String,
        level: ElixirLanguageLevel = legLevel(),
        os: OS? = null,
        exports: Exports = appExports,
        clauses: ModuleClauses.Lookup = sdk,
    ): List<ExpansionResult> =
        Expander
            .expandFile(lowered(code, level), Env.empty(level, legKernel), level, exports, legStructs, LEG_APP_ENV, clauses = clauses, os = os)
            .modules

    private fun later() = ExpansionResult.Owner.Definition(DefinitionTable.Kind.DEF, "later", 0)

    /** An unknown body drops every error Elixir raises from it: here `File.Error`, as the template is missing. */
    fun testAnUnknownBodyDropsAMissingFile() =
        assertFile(
            "defmodule A do\n  require EEx\n  EEx.function_from_file(:def, :t, \"/nonexistent/t.eex\", [:assigns])\nend",
            "top expanded\nmodule Elixir.A compiled [t/1 def]",
            tables = true,
        )

    /** An unknown body drops every error Elixir raises from it: here `TokenMissingError`. */
    fun testAnUnknownBodyDropsABadTemplate() =
        assertFile(
            "defmodule A do\n  require EEx\n  EEx.function_from_string(:def, :w, \"<%= ( %>\")\n  def after_it, do: 1\nend",
            "top expanded\nmodule Elixir.A compiled [after_it/0 def, w/0 def]",
            tables = true,
        )

    /** An unknown body drops every error Elixir raises from it: here `CompileError`, for an undefined function. */
    fun testAnUnknownBodyDropsAnUndefinedLocal() =
        assertFile(
            "defmodule A do\n  require EEx\n  EEx.function_from_string(:def, :w, \"<%= helper() %>\")\nend",
            "top expanded\nmodule Elixir.A compiled [w/0 def]",
            tables = true,
        )

    /** An unknown body drops every error Elixir raises from it: here `CompileError`, for an undefined variable. */
    fun testAnUnknownBodyDropsAnUndefinedVariable() =
        assertFile(
            "defmodule A do\n  require EEx\n  EEx.function_from_string(:def, :v, \"<%= @name %>\", [])\nend",
            "top expanded\nmodule Elixir.A compiled [v/0 def]",
            tables = true,
        )

    /**
     * An unknown body drops every error Elixir raises from it: here `CompileError`, for an undefined function beside the
     * unknown fragment.
     */
    fun testAnUnknownBodyDropsAnUndefinedLocalBesideItsFragment() =
        assertFile(
            "defmodule A do\n  x = Application.get_env(:m2, :x, :ok)\n  def f, do: (nope(); unquote(x))\nend",
            "top expanded\nmodule Elixir.A compiled [f/0 def]",
            tables = true,
        )

    /**
     * An unknown body drops every error Elixir raises from it: here those of fragments that hold a value not known and
     * are no code whatever it is, and of an undefined function a fragment calls at a line not known.
     */
    fun testAnUnknownBodyDropsAFragmentThatIsNoCode() {
        val bodies = listOf(
            "unquote({:a, :b, v})",
            "unquote({:a, [], v})",
            "unquote([v | :a])",
            "[unquote_splicing([1]) | unquote(%{a: v})]",
            "unquote({:a, [line: v], []})",
        )
        val modules = bodies.withIndex().joinToString("\n") { (index, body) ->
            "defmodule A$index do\n  v = Application.get_env(:m2, :v, \"x\")\n  def f, do: $body\n  def after_it, do: 1\nend"
        }

        assertFile(
            modules,
            "top expanded\n" + bodies.indices.joinToString("\n") { "module Elixir.A$it compiled [after_it/0 def, f/0 def]" },
            tables = true,
        )
    }

    fun testStringToCharlistEvaluates() =
        assertFile(
            "defmodule A do\n  defmacro n, do: length(String.to_charlist(\"a\\u00e9\"))\nend\n" +
                "defmodule B do\n  require A\n  def unquote(:\"f#{A.n()}\")(), do: 1\nend",
            "top expanded\nmodule Elixir.A compiled [n/0 defmacro]\nmodule Elixir.B compiled [f2/0 def]",
            tables = true,
        )

    /** `Logger.log/2` passes its caller's file through `String.to_charlist/1` while it expands. */
    fun testALoggerLogInAFunctionCompiles() =
        assertFile(
            "defmodule L do\n  require Logger\n  def f, do: Logger.log(:info, \"x\")\n  def h(level), do: Logger.log(level, \"z\")\nend",
            "top expanded\nmodule Elixir.L compiled [f/0 def, h/1 def]",
            tables = true,
            run = RunInputs(path = "/l.ex"),
        )

    /** `Logger`'s level macros compare their level with the lowest one compiled in before they log. */
    fun testALoggerLevelMacroInAFunctionCompiles() =
        assertFile(
            "defmodule L do\n  require Logger\n  def g, do: Logger.info(\"y\")\n  def w, do: Logger.warning(\"w\", a: 1)\n" +
                "  def d, do: Logger.debug(fn -> \"d\" end)\nend",
            "top expanded\nmodule Elixir.L compiled [d/0 def, g/0 def, w/0 def]",
            tables = true,
            run = RunInputs(path = "/l.ex"),
        )

    /** [MAKEUP_STYLE]'s template compiles on [FIXED_STACK], as its tokenizer's tail calls take no stack. */
    fun testALongEExTemplateCompilesOnAFixedStack() =
        assertEquals("compiled [call/5 def, render_css/5 defp]", endedOnAStack(MAKEUP_STYLE, FIXED_STACK))

    fun testAShortEExTemplateStaysCompiled() =
        assertEquals(
            "compiled [f/1 def]",
            endedOnAStack("defmodule A do\n  require EEx\n  EEx.function_from_string(:def, :f, \"<%= a %>\", [:a])\nend", SMALL_STACK),
        )

    /**
     * How [code]'s one module ended, with its table, expanded from `/s.ex` at the leg's level on a thread of [stackSize]
     * bytes, with nothing thrown.
     */
    private fun endedOnAStack(code: String, stackSize: Long): String {
        val module = expandedOnAStack(code, stackSize)

        return "${ending(module)} ${table(module)}"
    }

    // `Mix.Generator`'s embeds write `@file {__ENV__.file, __ENV__.line + 1}`. A run with no path reads `__ENV__.file` as
    // an unread binary, and Elixir accepts that write, so the module is defined.

    fun testAnEmbeddedTemplateIsDefinedWithNoPath() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  Mix.Generator.embed_template(:log, \"Log: <%= @log %>\")\n  def call, do: log_template(log: 1)\nend",
            "top expanded\nmodule Elixir.A compiled [call/0 def, log_template/1 defp]",
            tables = true,
        )

    fun testAnImportedEmbeddedTemplateIsDefinedWithNoPath() =
        assertFile(
            "defmodule A do\n  import Mix.Generator\n  embed_template(:u, \"x\")\nend",
            "top expanded\nmodule Elixir.A compiled [u_template/1 defp]",
            tables = true,
        )

    /** `ecto_sql`'s `mix ecto.gen.migration` embeds its template this way. */
    fun testAnEmbeddedHeredocTemplateIsDefinedWithNoPath() =
        assertFile(
            """
            defmodule A do
              import Mix.Generator

              embed_template(:migration, $QUOTES
              defmodule <%= inspect @mod %> do
                use Ecto.Migration
              end
              $QUOTES)

              def run(mod), do: migration_template(mod: mod)
            end
            """.trimIndent(),
            "top expanded\nmodule Elixir.A compiled [migration_template/1 defp, run/1 def]",
            tables = true,
        )

    fun testEmbeddedTemplatesInAForAreDefinedWithNoPath() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  for n <- [:p, :q], do: Mix.Generator.embed_template(n, \"x\")\nend",
            "top expanded\nmodule Elixir.A compiled [p_template/1 defp, q_template/1 defp]",
            tables = true,
        )

    /** An unread binary is no atom, so `defoverridable` raises where it can check the element. */
    fun testAnOverridableNameFromTheUnreadFileRaisesWithNoPath() =
        assertFile(
            "defmodule A do\n  def f, do: 1\n  n = __ENV__.file\n  defoverridable [{n, 0}]\nend",
            raisedIn("Elixir.A", "overridable_bad_element `defoverridable [{n, 0}]`"),
        )

    /**
     * Elixir defines `__struct__/0`, `__struct__/1` and `call/0` with field `:a`. A default the evaluator can't read
     * leaves the fields dynamic, so the module stops, whether or not the file's binary is unread.
     */
    fun testAStructDefaultFromTheUnreadFileStopsWithNoPath() =
        assertFile(
            "defmodule A do\n  f = __ENV__.file\n  defstruct a: f\n  def call, do: %A{}.a\nend",
            "top expanded\nmodule Elixir.A stopped `defstruct a: f`",
        )

    /** An unknown body drops every error Elixir raises from it: here `File.Error`, as the file is missing. */
    fun testAnEmbeddedTextFromAMissingFileIsDefined() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  Mix.Generator.embed_text(:t, from_file: \"/nonexistent/t.txt\")\nend",
            "top expanded\nmodule Elixir.A compiled [t_text/0 defp]",
            tables = true,
            run = RunInputs(path = "/p/a.ex"),
        )

    /** An unknown body drops every error Elixir raises from it: here `File.Error`, as the template is missing. */
    fun testAnEmbeddedTemplateFromAMissingFileIsDefined() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  Mix.Generator.embed_template(:t, from_file: \"/nonexistent/t.eex\")\nend",
            "top expanded\nmodule Elixir.A compiled [t_template/1 defp]",
            tables = true,
            run = RunInputs(path = "/p/a.ex"),
        )

    /** An unknown body drops every error Elixir raises from it: here `TokenMissingError`. */
    fun testAnEmbeddedBadTemplateIsDefined() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  Mix.Generator.embed_template(:w, \"<%= ( %>\")\nend",
            "top expanded\nmodule Elixir.A compiled [w_template/1 defp]",
            tables = true,
            run = RunInputs(path = "/p/a.ex"),
        )

    /** An unknown body drops every error Elixir raises from it: here `CompileError`, for an undefined function. */
    fun testAnEmbeddedTemplateOfAnUndefinedLocalIsDefined() =
        assertFile(
            "defmodule A do\n  require Mix.Generator\n  Mix.Generator.embed_template(:w, \"<%= helper() %>\")\nend",
            "top expanded\nmodule Elixir.A compiled [w_template/1 defp]",
            tables = true,
            run = RunInputs(path = "/p/a.ex"),
        )

    /**
     * [code], a file expanded at the leg's level with the leg's clauses, as [expected] shows its top and each module's end,
     * and with [tables] each module's definition table after it.
     */
    private fun assertFile(code: String, expected: String, tables: Boolean = false, run: RunInputs = RunInputs()) =
        assertEquals(expected, file(code, tables, run))

    /** The file's top where its last module [ended] so: a raise ends the file, and a compiled module leaves it expanded. */
    private fun top(ended: String) =
        when {
            ended.startsWith("raised ") -> "top error ${ended.removePrefix("raised ")}"
            ended == "compiled" -> "top expanded"
            else -> error("no top modelled for a module that ended $ended")
        }

    /** [module] raised [raise], which ends the file. */
    private fun raisedIn(module: String, raise: String) = "${top("raised $raise")}\nmodule $module raised $raise"

    /** The file, its compile directories, the OS its SDK runs as and the modules it sees, where a test names them. */
    private class RunInputs(
        val os: OS? = null,
        val path: String? = null,
        val directories: CompileDirectories = CompileDirectories.UNKNOWN,
        val exports: Exports? = null,
        val clauses: ModuleClauses.Lookup? = null,
        val files: RunFiles = RunFiles.NONE,
    )

    /** How [code]'s file expanded and each module it compiled ended, one per line, with [tables] each one's table. */
    private fun file(code: String, tables: Boolean = false, run: RunInputs = RunInputs()): String {
        val level = legLevel()
        val file = Expander.expandFile(
            lowered(code, level),
            Env.empty(level, legKernel),
            level,
            run.exports ?: appExports,
            legStructs,
            LEG_APP_ENV,
            clauses = run.clauses ?: sdk,
            file = { run.path },
            directories = run.directories,
            os = run.os,
            files = run.files,
        )

        fun source(node: ElixirAst) = node.meta.origin.substring(code)

        fun ended(result: ExpansionResult, indent: String): List<String> {
            val ended = when (val ended = result.ended) {
                Ended.Compiled -> "compiled"
                Ended.Tainted -> "tainted"
                is Ended.Raised -> "raised ${ended.error.kind} `${source(ended.error.at)}`"
                is Ended.Crashed -> "crashed ${ended.exception}"
                is Ended.Stopped -> "stopped `${source(ended.at)}`"
            }

            val table = if (tables) " ${table(result)}" else ""

            return listOf("${indent}module ${result.module} $ended$table") + result.nested.flatMap { ended(it, "$indent  ") }
        }

        val top = when (val top = file.top) {
            is Expansion.Expanded -> "expanded"
            is Expansion.Error -> "error ${top.kind} `${source(top.at)}`"
            is Expansion.Unported -> "unported `${source(top.at)}`"
            is Expansion.Opaque -> "opaque `${source(top.at)}`"
        }

        return (listOf("top $top") + file.modules.flatMap { ended(it, "") }).joinToString("\n")
    }

    /**
     * Each row that runs from [source] on the leg: its output, how its case module ended and its definition table,
     * against Elixir's, then its probes.
     */
    private fun assertRows(source: Source) {
        val level = legLevel()
        val rows = ROWS.filter { it.runsFrom(source) && it.legs(level) }
        val token = harness.token()
        val oracle = oracle(rows, token)
        val copies = if (source == Source.DBGI) copies(oracle.binaries) else emptyMap()
        val outputs = outputs(rows, token, source, copies)
        val exports = exportsOver(copies)
        val hook = ProbeHarness.Hook()
        val clauses = clausesOver(copies)
        val files = parsing(level)
        val tokens = mutableListOf(token)
        val ownEnds = mutableMapOf<Int, String>()
        // A raise ends its file, so each row has a file of its own, with only its own modules: Elixir takes longer
        // over each compile the more modules it has compiled and unloaded, and every row's would pass the timeout. Each
        // expands on the expander's threads, as a project's modules do, so a recursion has their stack.
        val expansions = rows.mapIndexed { index, row ->
            val expansion = ExpanderThreads.hop {
                probes.expandAll(
                    listOf(row.body(index, if (source == Source.DBGI) token else TOKEN)),
                    if (source == Source.SOURCE) preamble(rows, TOKEN, only = listOf(index)) else "",
                    exports,
                    hook = hook,
                    clauses = clauses,
                    file = FILE,
                    directories = DIRECTORIES,
                    os = OS.CURRENT,
                    files = files,
                )
            }

            tokens += expansion.layout.token
            if (source == Source.SOURCE && row.ownEnd != null) {
                val module = "Elixir.${module(index, expansion.layout.token)}"

                ownEnds[index] = expansion.modules.single { it.module == module }.let(::ownEnd)
            }
            expansion.cases.single()
        }
        val expected = mutableListOf<String>()
        val actual = mutableListOf<String>()

        rows.forEachIndexed { index, row ->
            val pinned = row.pinned(source, level)
            val answer = oracle.answers.getValue(index)

            expected += "${row.id} output: " + when (pinned) {
                null -> rendered(answer, tokens, level, row.unordered)
                UNPORTED -> "unported at `${row.call(index, TOKEN)}`"
                else -> pinned
            }
            actual += "${row.id} output: ${outputs[index]}"
            expected += "${row.id} ended: " + when {
                pinned == UNPORTED -> "stopped at `require ${module(index, TOKEN)}`"
                pinned == OPAQUE || pinned == null && answer.isCaught() -> "stopped at `${row.stopText(index, TOKEN)}`"
                pinned == null && answer.raised() != null -> "raised ${answer.raised()}"
                row.ends(level) != null -> row.ends(level)?.replace(ROW, module(index, TOKEN))
                row.stopsAfter != null -> "stopped at ${row.stopsAfter}"
                else -> "compiled"
            }
            actual += "${row.id} ended: ${ended(expansions[index], row, tokens)}"
            ownEnds[index]?.let {
                expected += "${row.id} own module: ${row.ownEnd}"
                actual += "${row.id} own module: $it"
            }
            row.table?.let {
                expected += "${row.id} expander's table: $it"
                actual += "${row.id} expander's table: ${table(expansions[index].result)}"
            }
        }

        // A row Elixir raised on, which the evaluator compiled, leaves nothing of Elixir's to compare past the raise.
        val compiled = rows.indices.filter {
            val answer = oracle.answers.getValue(it)

            expansions[it].ended == Ended.Compiled && answer.raised() == null && !answer.isCaught()
        }

        tables(rows, source, expansions, compiled, expected, actual)

        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))

        probes.assertMatchesElixir(
            rows.indices
                .filter { it in compiled || expansions[it].ended.raises }
                .associate { rows[it].id to expansions[it] }
        )
    }

    /**
     * Each [compiled] row's definition table against what the hook saw of its module, compiled [TABLES_BATCH] together:
     * Elixir stops a batch at a module that raises.
     */
    private fun tables(
        rows: List<Row>,
        source: Source,
        expansions: List<ExpansionProbes.CaseExpansion>,
        compiled: List<Int>,
        expected: MutableList<String>,
        actual: MutableList<String>,
    ) {
        for (batch in compiled.chunked(TABLES_BATCH)) {
            val together = ExpanderThreads.hop {
                probes.expandAll(
                    batch.map { expansions[it].origin.body },
                    expansions[batch.first()].origin.inputs.copy(
                        preamble = if (source == Source.SOURCE) preamble(rows, TOKEN, only = batch) else "",
                    ),
                )
            }
            val attempt = harness.attempt(together.layout)

            batch.forEachIndexed { index, row ->
                val theirs = attempt.batch.hooks[together.layout.caseModule(index)]
                    ?.map { "${it.name}/${it.arity} ${it.kind}" }
                    ?.sorted()
                expected += "${rows[row].id} table: ${theirs ?: "the hook didn't run"}"
                actual += "${rows[row].id} table: ${table(together.cases[index].result)}"
            }
        }
    }

    /** [result]'s definition table, each entry as its name, arity and kind. */
    private fun table(result: ExpansionResult): List<String> =
        result.table.entries
            .map { (nameArity, entry) -> "${nameArity.name}/${nameArity.arity} ${entry.kind.name.lowercase()}" }
            .sorted()

    /** How a row's own module ended: a stop by its kind and the dispatch it stopped at. */
    private fun ownEnd(result: ExpansionResult): String =
        when (val ended = result.ended) {
            is Ended.Stopped -> {
                val opaque = result.opaque.singleOrNull { it.at === ended.at }

                if (opaque != null) "opaque at ${opaque.dispatch.receiver}.${opaque.dispatch.name}" else "stopped"
            }
            else -> ended.toString()
        }

    /** How [expansion]'s case module ended, a stop in the case body by its text. */
    private fun ended(expansion: ExpansionProbes.CaseExpansion, row: Row, tokens: List<String>): String =
        when (val ended = expansion.ended) {
            Ended.Compiled -> "compiled"
            is Ended.Raised -> "raised ${ended.error.kind}"
            is Ended.Crashed -> "crashed ${ended.exception}"
            is Ended.Stopped -> {
                // A callback's call, which no source holds, has an origin before the case body.
                val start = expansion.origin.layout.bodyStarts[expansion.origin.index]
                val range = ended.at.takeIf { it.meta.origin.startOffset >= start }?.let(expansion::range)
                val body = expansion.case.body
                val at = rendered(ended.at.toOtp(), tokens, legLevel(), row.unordered)
                val after = row.stopsAfter?.takeIf { at.startsWith(it) }

                when {
                    // A node of the macro's output has the call's origin.
                    after != null -> "stopped at $after"
                    range != null && range.endOffset <= body.length ->
                        "stopped at `${detokened(range.substring(body), tokens)}`"
                    else -> "stopped at $at"
                }
            }
            Ended.Tainted -> "tainted"
        }

    /**
     * `Code`'s string parses, made in the fixture's project, as a project's runs make them, and the files on disk, which
     * the node the rows are compared with reads too.
     */
    private fun parsing(level: ElixirLanguageLevel) =
        object : RunFiles by RunFiles.NONE {
            override fun parsed(text: String, line: Int, column: Int, indentation: Int) =
                RunFiles.parse(project, level, text, line, column, indentation)

            override fun entry(path: String): FileEntry =
                File(path).let {
                    when {
                        it.isDirectory -> FileEntry.Directory(FileUtil.toSystemIndependentName(it.canonicalPath))
                        it.exists() -> FileEntry.File
                        else -> FileEntry.Missing
                    }
                }

            override fun read(path: String, reader: FileReader?): ByteArray = File(path).readBytes()

            override fun listing(path: String): DirectoryListing =
                File(path).takeIf { it.isDirectory }?.let { directory ->
                    val entries = directory.listFiles().orEmpty().map { DirectoryListing.Entry(it.name, it.isDirectory) }

                    DirectoryListing.Names(entries)
                } ?: DirectoryListing.NotADirectory
        }

    /**
     * Each of [rows]' calls expanded once as `Macro.expand_once/2` expands it, in a `{token}.Case` that requires the
     * row's modules, with those modules as [source] holds them: compiled from the preamble, each row's in a file of its
     * own, as [assertRows] compiles them, or [copies]. They expand on the expander's threads, as a project's modules do,
     * so a recursion has their stack.
     */
    private fun outputs(rows: List<Row>, token: String, source: Source, copies: Map<String, Copy>): List<String> {
        val level = legLevel()
        val loaded = HashMap<String, ModuleExports>()
        val sourceClauses = HashMap<String, ModuleClauses>()

        if (source == Source.SOURCE) {
            val observer = object : ExpansionObserver {
                override fun entering(node: ElixirAst, state: ExState, env: Env) {}

                override fun loaded(result: ExpansionResult, exports: ModuleExports, struct: ModuleStruct) {
                    loaded[result.module] = exports
                }

                override fun clausesLoaded(module: String, clauses: ModuleClauses?) {
                    if (clauses == null) sourceClauses.remove(module) else sourceClauses[module] = clauses
                }
            }

            for (index in rows.indices) {
                val file = preamble(rows, token, only = listOf(index))

                if (file.isEmpty()) continue

                ExpanderThreads.hop {
                    Expander.expandFile(
                        lowered(file, level),
                        Env.empty(level, legKernel),
                        level,
                        appExports,
                        legStructs,
                        LEG_APP_ENV,
                        observer,
                        file = { FILE },
                        directories = DIRECTORIES,
                        clauses = sdk,
                        os = OS.CURRENT,
                    )
                }
            }
        }

        val exports = Exports { module -> loaded[module] ?: copies[module]?.exports ?: appExports.of(module) }
        val clauses = ModuleClauses.Lookup { module ->
            sourceClauses[module] ?: copies[module]?.clauses ?: sdk.of(module)
        }
        val module = "Elixir.$token.Case"
        val empty = Env.empty(level, legKernel)

        return rows.mapIndexed { index, row ->
            val env = empty.copy(
                requires = (empty.requires + row.requires(index, token).map { "Elixir.$it" }).distinct().sorted(),
                contextModules = listOf(module),
                module = module,
            )
            val run = Run(
                level,
                ExpansionObserver.NONE,
                exports,
                legStructs,
                LEG_APP_ENV,
                file = { FILE },
                directories = DIRECTORIES,
                clauses = clauses,
                os = OS.CURRENT,
                files = parsing(level),
            )
            val call = lowered(row.call(index, token), level)

            when (val expanded = ExpanderThreads.hop { macroExpandOnce(call, ExState.empty(level), env, run) }) {
                is MacroExpanded.Node ->
                    if (expanded.expanded) rendered(expanded.node.toOtp(), listOf(token), level, row.unordered) else "unexpanded"
                MacroExpanded.Dir -> "dir"
                is MacroExpanded.Stopped -> when (val stop = expanded.expansion) {
                    is Expansion.Opaque -> OPAQUE
                    is Expansion.Error ->
                        inspect(OtpErlangTuple(arrayOf(OtpErlangAtom("raise"), OtpErlangAtom(stop.kind))))
                    is Expansion.Unported ->
                        if (stop.at === call) {
                            "unported at `${detokened(row.call(index, token), listOf(token))}`"
                        } else {
                            "unported " + rendered(stop.at.toOtp(), listOf(token), level, row.unordered)
                        }
                    is Expansion.Expanded -> "expanded"
                }
            }
        }
    }

    /**
     * Elixir's `Macro.expand_once/2` of each of [rows]' calls, in `{token}.Case`, once the rows' modules are compiled
     * with debug info and loaded, and each of those modules' binary, compiled [ORACLE_BATCH] rows together.
     */
    private fun oracle(rows: List<Row>, token: String): Oracle {
        val answers = HashMap<Int, OtpErlangObject>()
        val binaries = HashMap<String, ByteArray>()

        for (batch in rows.indices.chunked(ORACLE_BATCH)) {
            val requires = batch.flatMap { rows[it].requires(it, token) }.distinct()
            val expansions = batch.map { index ->
                """
                IntellijElixir.Quoter.Probe.send(__ENV__, {:row, $index, try do
                  Macro.expand_once(quote(do: ${rows[index].call(index, token)}), __ENV__)
                rescue
                  e -> {:raise, e.__struct__}
                catch
                  kind, _ -> {:caught, kind}
                end})
                """.trimIndent()
            }
            // The quoter unloads `{token}.Case` after each compile, so the next batch defines it again.
            val preamble = elixirString(preamble(rows, token, only = batch))
            val compiled = Quoter.compile(
                "for {module, binary} <- Code.compile_string($preamble) ++ (Process.delete(:$COMPILED_ERL) || []) do\n" +
                    "  IntellijElixir.Quoter.Probe.send(__ENV__, {:module, module, binary})\n" +
                    "end\n" +
                    "defmodule $token.Case do\n" +
                    requires.joinToString("") { "require $it\n" } +
                    expansions.joinToString("\n") +
                    "\nend\n",
                COMPILE_TIMEOUT,
            )

            val raised = (compiled.status as? OtpErlangTuple)?.elements()?.lastOrNull() as? OtpErlangBinary

            assertEquals(
                "oracle: ${raised?.binaryValue()?.decodeToString()} ${compiled.diagnostics.map(::inspect)}",
                OtpErlangAtom("ok"),
                compiled.status,
            )

            for (message in compiled.messages) {
                val elements = (message as OtpErlangTuple).elements()

                if (elements[0] == OtpErlangAtom("row")) {
                    answers[(elements[1] as OtpErlangLong).intValue()] = elements[2]
                } else {
                    binaries[(elements[1] as OtpErlangAtom).atomValue()] =
                        (elements[2] as OtpErlangBinary).binaryValue()
                }
            }
        }

        return Oracle(answers, binaries)
    }

    /** The exports of [copies], and of the leg's SDK for any other module. */
    private fun exportsOver(copies: Map<String, Copy>) = Exports { copies[it]?.exports ?: appExports.of(it) }

    /** The clauses of [copies], and of the leg's SDK for any other module. */
    private fun clausesOver(copies: Map<String, Copy>) = ModuleClauses.Lookup { copies[it]?.clauses ?: sdk.of(it) }

    /** Each of [binaries] written as a `.beam`, and read as its clauses and its exports. */
    private fun copies(binaries: Map<String, ByteArray>): Map<String, Copy> {
        val directory = FileUtil.createTempDirectory("interpreter", null)

        VfsRootAccess.allowRootAccess(testRootDisposable, directory.path)

        return binaries.mapValues { (module, binary) ->
            val beam = File(directory, "$module.beam").apply { writeBytes(binary) }

            Copy(
                clausesOf(beam) ?: throw AssertionError("$module's clauses aren't read"),
                LoadedModules.exports(binary, beam.path),
            )
        }
    }

    private enum class Source { SOURCE, DBGI }

    /** How a row runs from source. */
    private enum class SourceRun {
        ANSWERS,

        /** Its macro is the leg's, which only a `.beam` holds. */
        NONE,
    }

    private class Oracle(val answers: Map<Int, OtpErlangObject>, val binaries: Map<String, ByteArray>)

    private class Copy(val clauses: ModuleClauses, val exports: ModuleExports)

    /**
     * @property defs the body of the row's module, `{row}`; empty where its macro is the leg's
     * @property call the call `Macro.expand_once/2` expands
     * @property body the case body
     * @property stop where [body] stops when the call is declined: the call's text, by default
     * @property requires the modules the call's env requires
     * @property pins the output the evaluator gives where it isn't Elixir's, from a source on a leg: [OPAQUE] where it
     *   declines by one of its rules, [UNPORTED] where the call's module isn't loaded
     * @property stopsAfter where the case module stops after the call, at a gap outside the evaluator, as the start of
     *   the node rendered
     * @property unordered whether the output holds an escaped map, whose pairs Elixir lists in an order the VM keeps
     * @property ownEnd how the row's own module ends from source, where it doesn't compile
     * @property helper a module defined before the row's, for the row's module to require or import
     * @property ends how the case module ends on a leg, where it doesn't compile though `Macro.expand_once/2` returns
     * @property table the definitions the expander stores for the case module, for a row whose module raises
     */
    private class Row(
        val id: String,
        val defs: String,
        private val call: String,
        private val body: String,
        private val stop: String,
        private val requires: List<String>,
        private val source: SourceRun,
        val legs: (ElixirLanguageLevel) -> Boolean,
        private val pins: (Source, ElixirLanguageLevel) -> String?,
        val stopsAfter: String?,
        val unordered: Boolean = false,
        val ownEnd: String? = null,
        val helper: String = "",
        val ends: (ElixirLanguageLevel) -> String? = { null },
        val table: String? = null,
    ) {
        fun runsFrom(source: Source) = source == Source.DBGI || this.source != SourceRun.NONE

        fun pinned(source: Source, level: ElixirLanguageLevel): String? =
            pins(source, level)

        fun call(index: Int, token: String) = named(call, index, token)

        fun body(index: Int, token: String) = named(body, index, token)

        fun stopText(index: Int, token: String) = named(stop, index, token)

        fun requires(index: Int, token: String) = requires.map { named(it, index, token) }

        private fun named(text: String, index: Int, token: String) = text.replace(ROW, module(index, token))
    }

    /**
     * [term] with every node's metadata emptied, as Elixir's `inspect` prints it, each of [tokens] as `{token}`. Where
     * [ESCAPED_MAP_IN_VM_ORDER] holds and [unordered], as for a row that escapes a map, a map's pairs are sorted, as
     * Elixir's order is the atoms' index in the VM.
     */
    private fun rendered(term: OtpErlangObject, tokens: List<String>, level: ElixirLanguageLevel, unordered: Boolean): String =
        detokened(
            inspect(withoutMeta(term).let { if (unordered && ESCAPED_MAP_IN_VM_ORDER.isSufficient(level)) pairsSorted(it) else it }),
            tokens,
        )

    private fun pairsSorted(term: OtpErlangObject): OtpErlangObject =
        when (term) {
            is OtpErlangTuple -> {
                val elements = term.elements().map(::pairsSorted)
                val pairs = elements.getOrNull(2) as? OtpErlangList

                if (term.arity() == 3 && elements[0] == OtpErlangAtom("%{}") && pairs != null && pairs.lastTail == null) {
                    val sorted = pairs.elements().sortedBy { pair -> inspect((pair as? OtpErlangTuple)?.elementAt(0) ?: pair) }

                    OtpErlangTuple(arrayOf(elements[0], elements[1], OtpErlangList(sorted.toTypedArray())))
                } else {
                    OtpErlangTuple(elements.toTypedArray())
                }
            }
            is OtpErlangList -> {
                val elements = term.elements().map(::pairsSorted).toTypedArray()

                term.lastTail?.let { OtpErlangList(elements, pairsSorted(it)) } ?: OtpErlangList(elements)
            }
            else -> term
        }

    private fun detokened(text: String, tokens: List<String>): String =
        tokens.fold(text) { acc, token -> acc.replace(token, TOKEN) }

    private fun withoutMeta(term: OtpErlangObject): OtpErlangObject =
        when (term) {
            is OtpErlangTuple ->
                if (term.arity() == 3 && term.elementAt(1) is OtpErlangList) {
                    OtpErlangTuple(arrayOf(withoutMeta(term.elementAt(0)), OtpErlangList(), withoutMeta(term.elementAt(2))))
                } else {
                    OtpErlangTuple(term.elements().map(::withoutMeta).toTypedArray())
                }
            is OtpErlangList -> {
                val elements = term.elements().map(::withoutMeta).toTypedArray()

                term.lastTail?.let { OtpErlangList(elements, withoutMeta(it)) } ?: OtpErlangList(elements)
            }
            // Only the expander gives one: Elixir's bytes are always known.
            UnknownBinary -> UNKNOWN_BINARY
            // As `elixir_quote:fun_to_quoted/1` gives it, which expanding a macro's result does.
            is OtpErlangExternalFun -> {
                val receiver = OtpErlangList(arrayOf(OtpErlangAtom(term.module), OtpErlangAtom(term.function)))
                val dot = OtpErlangTuple(arrayOf(OtpErlangAtom("."), OtpErlangList(), receiver))
                val callee = OtpErlangTuple(arrayOf(dot, OtpErlangList(), OtpErlangList()))
                val arguments = OtpErlangList(arrayOf(callee, OtpErlangLong(term.arity.toLong())))
                val slash = OtpErlangTuple(arrayOf(OtpErlangAtom("/"), OtpErlangList(), arguments))

                OtpErlangTuple(arrayOf(OtpErlangAtom("&"), OtpErlangList(), OtpErlangList(arrayOf(slash))))
            }
            is OtpErlangFun -> OtpErlangAtom("#Function")
            // A process or reference is one of the VM's own.
            is OtpErlangPid -> OtpErlangAtom("#PID")
            is OtpErlangRef -> OtpErlangAtom("#Reference")
            else -> term
        }

    private fun OtpErlangObject.isCaught(): Boolean =
        (this as? OtpErlangTuple)?.elementAt(0) == OtpErlangAtom("caught")

    /** The module of the exception Elixir's expansion raised, as atom text. */
    private fun OtpErlangObject.raised(): String? =
        (this as? OtpErlangTuple)
            ?.takeIf { it.arity() == 2 && it.elementAt(0) == OtpErlangAtom("raise") }
            ?.let { (it.elementAt(1) as OtpErlangAtom).atomValue() }

    private companion object {
        /** A subject the evaluator can't produce, so the branch it selects isn't known. */
        const val RECV_FALSE = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> false after 0 -> false end)"

        /** The name of a function made from the directory its compile runs in. */
        const val CWD_NAME = "unquote(:erlang.binary_to_atom(:unicode.characters_to_binary(cwd), :utf8))"

        /** A module that names a function by the directory its compile runs in. */
        const val CWD_MODULE = "defmodule B do\n  {:ok, cwd} = :file.get_cwd()\n  def $CWD_NAME(), do: 1\nend"

        /** A macro whose code declines, and a module that calls it. */
        const val DECLINING_MACRO = "defmodule M do\n  defmacro cd, do: (:file.set_cwd(\"/other\"); quote(do: :ok))\nend\n" +
            "defmodule A do\n  require M\n  M.cd()\nend\n"

        /** How [DECLINING_MACRO]'s modules end. */
        const val DECLINING_MACRO_ENDED = "module Elixir.M compiled [cd/0 defmacro]\nmodule Elixir.A stopped `M.cd()` []"

        /** The name of a function made from whether the compiler's `parser_options` are a list, as they always are. */
        const val PARSER_OPTIONS_NAME = "unquote(if is_list(options), do: :listed, else: :other)"

        /** A module that names a function by the `parser_options` its compile reads. */
        const val PARSER_OPTIONS_MODULE =
            "defmodule B do\n  options = Code.get_compiler_option(:parser_options)\n  def $PARSER_OPTIONS_NAME(), do: 1\nend"
        const val RECV_B = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> :b after 0 -> :b end)"

        const val TOKEN = "{token}"

        /** An Elixir heredoc's quotes, which a Kotlin raw string can't hold. */
        const val QUOTES = "\"\"\""

        /** Broken code on every release, which the lowering leaves as a placeholder the port can't read. */
        const val UNREAD = "\"\\u{110000}\""

        /** The escape of U+0301, a combining acute accent: two bytes of UTF-8, which extend the cluster before them. */
        const val ACUTE = "\\u0301"
        const val ROW = "{row}"
        const val OPAQUE = "opaque"
        const val UNPORTED = "unported"
        const val FILE = "probe.ex"
        const val OS_TYPE = "defmodule A do\n  {family, name} = :os.type()\n  def unquote(family)(), do: 1\n  def unquote(name)(), do: 1\nend"
        const val STRUCT_S = "defmodule S do\n  defstruct []\nend"
        const val DECLINE = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> 1 after 0 -> 1 end)"
        const val TO_STRING = "EEx.function_from_string(:def, :to_string, \"<%= t %>\", [:t])"

        /** A template's absolute path: the quoter's node has no working directory a relative one is read from. */
        val TEMPLATE: String = FileUtil.toSystemIndependentName(File("testData/org/elixir_lang/expander/eex/t.eex").absolutePath)

        /** The directory of the files the file natives' rows read and list, absolute as [TEMPLATE] is. */
        val FILES: String = FileUtil.toSystemIndependentName(File("testData/org/elixir_lang/expander/files").absolutePath)

        /** The directory of the Erlang modules the `erl:` rows compile, absolute as [TEMPLATE] is. */
        val ERL_CLAUSES: String = FileUtil.toSystemIndependentName(File("testData/org/elixir_lang/expander/erl_clauses").absolutePath)

        /** The Erlang module an `erl:` row's preamble compiles. */
        const val ERL = "$ROW.Erl"

        /** The template of `Makeup.Styles.HTML.Style`'s `render_css/5` in Makeup 1.2.1. */
        val MAKEUP_TEMPLATE = """
            .<%= highlight_class %> .hll {background-color: <%= highlight_color %>}
            .<%= highlight_class %> {\
            <%= if token_text.color do %>color: <%= token_text.color %>; <% end %>\
            <%= if token_text.font_style do %>font-style: <%= token_text.font_style %>; <% end %>\
            <%= if token_text.font_weight do %>font-weight: <%= token_text.font_weight %>; <% end %>\
            <%= if token_text.border do %>border: <%= token_text.border %>; <% end %>\
            <%= if token_text.text_decoration do %>text-decoration: <%= token_text.text_decoration %>; <% end %>\
            <%= if background_color do %>background-color: <%= background_color %><% end %>}\
            .<%= highlight_class %> .unselectable {
              -webkit-touch-callout: none;
              -webkit-user-select: none;
              -khtml-user-select: none;
              -moz-user-select: none;
              -ms-user-select: none;
              user-select: none;
            }
            <%= for {css_class, token_style, token_type} <- styles do %>
            .<%= highlight_class %> .<%= css_class %> {\
            <%= if token_style.color do %>color: <%= token_style.color %>; <% end %>\
            <%= if token_style.font_style do %>font-style: <%= token_style.font_style %>; <% end %>\
            <%= if token_style.font_weight do %>font-weight: <%= token_style.font_weight %>; <% end %>\
            <%= if token_style.border do %>border: <%= token_style.border %>; <% end %>\
            <%= if token_style.text_decoration do %>text-decoration: <%= token_style.text_decoration %>; <% end %>\
            <%= if token_style.background_color do %>background-color: <%= token_style.background_color %>; <% end %>\
            } /* :<%= Atom.to_string(token_type) %> */\
            <% end %>
        """.trimIndent()

        /** `render_css/5` from Makeup's template twice over, with a function calling it. */
        val MAKEUP_STYLE = "defmodule A do\n  require EEx\n\n  EEx.function_from_string(\n    :defp,\n    :render_css,\n    $QUOTES\n" +
            "$MAKEUP_TEMPLATE\n$MAKEUP_TEMPLATE".prependIndent("    ") +
            "\n    $QUOTES,\n    [:highlight_class, :highlight_color, :background_color, :token_text, :styles]\n  )\n\n" +
            "  def call(a, b, c, d, e), do: render_css(a, b, c, d, e)\nend"

        val DIRECTORIES = CompileDirectories { "/" }
        val COMPILE_TIMEOUT = 60.seconds

        /**
         * The rows compiled together for their tables: on 1.13.4, 230 rows from source compiled in 15 s on a
         * workstation and in over 40 s on CI, past the quoter's bound.
         */
        const val TABLES_BATCH = 40

        /**
         * The rows the oracle compiles together: on 1.13.4, 437 rows took 29 s in one compile on a workstation and over
         * 60 s on CI, past the quoter's bound, and under 3 s for each 100 on a workstation.
         */
        const val ORACLE_BATCH = 100
        val EVERY_LEG: (ElixirLanguageLevel) -> Boolean = { true }
        val UNPINNED: (Source, ElixirLanguageLevel) -> String? = { _, _ -> null }

        /** [DECLINED] on Windows, where the expander doesn't know what the OS answers. */
        val DECLINED_ON_WINDOWS: (Source, ElixirLanguageLevel) -> String? = { _, _ -> OPAQUE.takeIf { OS.CURRENT == OS.Windows } }
        val DECLINED: (Source, ElixirLanguageLevel) -> String? = { _, _ -> OPAQUE }

        /**
         * Where Elixir raises and a rescue runs, [output], from [source] or every source where `null`: a call over a value
         * not known is taken to succeed inside a `try` as outside it.
         */
        fun raisesInElixir(output: String, source: Source? = null): (Source, ElixirLanguageLevel) -> String? =
            { from, _ -> output.takeIf { source == null || from == source } }

        /** [DECLINED] on a leg before [feature]. */
        fun declinedBefore(feature: ElixirLanguageFeature): (Source, ElixirLanguageLevel) -> String? =
            { _, level -> OPAQUE.takeUnless { feature.isSufficient(level) } }

        /** [DECLINED] on a leg from [feature]. */
        fun declinedFrom(feature: ElixirLanguageFeature): (Source, ElixirLanguageLevel) -> String? =
            { _, level -> OPAQUE.takeIf { feature.isSufficient(level) } }

        /** [DECLINED] on a leg from [from] and before [until]. */
        fun declinedBetween(from: ElixirLanguageFeature, until: ElixirLanguageFeature): (Source, ElixirLanguageLevel) -> String? =
            { _, level -> OPAQUE.takeIf { from.isSufficient(level) && !until.isSufficient(level) } }

        /**
         * [DECLINED] before [INTEGERS_UP_TO_4_MBIT], whose patch releases of OTP 24 and 25 changed an integer's size
         * limit and how `list_to_integer/1,2` and `binary_to_integer/1,2` read text past a small integer's digits.
         */
        val DECLINED_BEFORE_4_MBIT = declinedBefore(INTEGERS_UP_TO_4_MBIT)

        /** [DECLINED] before OTP 29, which has no `erlang:is_record/1`. */
        val DECLINED_BEFORE_IS_RECORD_1 = declinedBefore(IS_RECORD_GUARD)

        /** How an output renders a binary whose bytes the expander doesn't know. */
        val UNKNOWN_BINARY = OtpErlangAtom("#UnknownBinary")

        /** [DECLINED] where `IO.warn/2` takes an env or options naming a file, which say where the warning is; before, either raises. */
        val DECLINED_ONCE_IO_WARN_IS_LOCATED = declinedFrom(IO_WARN_TAKES_AN_ENV_OR_OPTIONS)

        /**
         * [DECLINED] where `IO.warn/2` takes any `Macro.Env` map and makes its stacktrace before the message, which reads
         * keys a hand-built one may lack; before, and from [IO_WARN_READS_THE_MESSAGE_FIRST], it raises.
         */
        val DECLINED_WHERE_AN_ENV_IS_TAKEN_WHOLE = declinedBetween(IO_WARN_TAKES_AN_ENV_OR_OPTIONS, IO_WARN_READS_THE_MESSAGE_FIRST)

        /** [DECLINED] where `Code.string_to_quoted/2`'s `column:` moves the lines after the first, but not a heredoc's. */
        val DECLINED_WHERE_THE_COLUMN_MOVES_EVERY_LINE = declinedBetween(CODE_COLUMN_STARTS_EVERY_LINE, CODE_INDENTATION_STARTS_LATER_LINES)

        /** [DECLINED] where `indentation:` starts the lines after the first. */
        val DECLINED_WHERE_INDENTATION_STARTS_LATER_LINES = declinedFrom(CODE_INDENTATION_STARTS_LATER_LINES)

        /** [DECLINED] where `...` before `-` is a unary operator, which the lowering doesn't lower, not a variable. */
        val DECLINED_WHERE_ELLIPSIS_IS_UNARY = declinedFrom(ELLIPSIS_NULLARY_CALL)

        /** From source the expander declines where [OPAQUE] says; `Dbgi` holds what Elixir compiled. */
        val DECLINED_FROM_SOURCE: (Source, ElixirLanguageLevel) -> String? = { source, _ ->
            OPAQUE.takeIf { source == Source.SOURCE }
        }

        /**
         * [DECLINED_FROM_SOURCE] for a row whose module calls a function of a helper module that stopped. Before
         * [UNREQUIRED_MACRO_CALLED_AS_FUNCTION] that call needs the stopped module's macros, so from source the row's
         * module stops at it ([UNPORTED]).
         */
        val CALLS_A_STOPPED_MODULE: (Source, ElixirLanguageLevel) -> String? = { source, level ->
            DECLINED_FROM_SOURCE(source, level)?.let { if (UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(level)) it else UNPORTED }
        }

        /**
         * A `%module{}` that doesn't name every field stops its module where the leg's debug info doesn't record which
         * fields are enforced, as on 1.18.
         */
        fun buildsPartOf(module: String): (Source, ElixirLanguageLevel) -> String? = { source, _ ->
            UNPORTED.takeIf { source == Source.SOURCE && (legStructs.of(module) as? ModuleStruct.Present)?.enforced == Enforced.Unknown }
        }

        /** A macro body reading `key` of `1`, `nil` and `true`, each exception rescued. */
        val FIELD_ON_NON_MAPS = """
            defmacro m do
              for x <- [1, nil, true] do
                try do
                  x.key
                rescue
                  e -> e.__struct__
                end
              end
            end
        """.trimIndent()

        /** The OTP 25 `lists` functions check their fun first, so below it an error is the VM's to say. */
        val LISTS_ERROR_BELOW_OTP_25 = declinedBefore(LISTS_CHECK_THE_FUN_FIRST)

        /**
         * Before `lists:sort/1`'s stability fix, the order it gives elements that compare equal, and the clause it raises
         * in for an improper list, are its old split's.
         */
        val SORT_BEFORE_ITS_STABILITY_FIX = declinedBefore(LISTS_SORT_KEEPS_EQUAL_ORDER)

        /**
         * Below OTP 27, which of two keys `=:=` can't tell apart a map keeps depends on how the VM holds the map and on
         * what the compiler folded.
         */
        val KEY_KEPT_BELOW_OTP_27 = declinedBefore(NEGATIVE_ZERO_IS_DISTINCT)

        /** Below OTP 25, a fun with no clause matching raises as the compiler inlined it. */
        val FN_CLAUSE_BELOW_OTP_25 = declinedBefore(FN_CLAUSE_ERROR_IS_FUNCTION_CLAUSE)

        /** The test's `.beam`s are compiled in the quoter VM by the leg's Elixir, which holds no `Elixir.` prefix. */
        fun module(index: Int, token: String) = "$token.R$index"

        /** Each row's helper and module, in one file, or only those of the rows at [only]. */
        fun preamble(rows: List<Row>, token: String, only: List<Int>? = null): String =
            rows.withIndex().filter { (index, row) -> row.defs.isNotEmpty() && (only == null || index in only) }
                .joinToString("\n") { (index, row) ->
                    val module = module(index, token)

                    (if (row.helper.isEmpty()) "" else "${row.helper.replace(ROW, module)}\n") +
                        "defmodule $module do\n${row.defs.replace(ROW, module)}\nend"
                }

        /** A row whose case body binds the output of [call], a call of the row's module's. */
        fun macro(
            id: String,
            defs: String,
            call: String = "m()",
            source: SourceRun = SourceRun.ANSWERS,
            legs: (ElixirLanguageLevel) -> Boolean = EVERY_LEG,
            pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED,
            stop: String = "$ROW.$call",
            unordered: Boolean = false,
            ownEnd: String? = null,
            helper: String = "",
            ends: (ElixirLanguageLevel) -> String? = { null },
        ) = Row(
            id,
            defs.trimIndent(),
            "$ROW.$call",
            "require $ROW\n_ = $ROW.$call",
            stop,
            listOf(ROW),
            source,
            legs,
            pins,
            null,
            unordered,
            ownEnd,
            helper.trimIndent(),
            ends,
        )

        /** A row whose case body `use`s [module], the row's by default, with [options], then holds [after]. */
        fun use(
            id: String,
            defs: String,
            options: String = "",
            source: SourceRun = SourceRun.ANSWERS,
            stopsAfter: String? = null,
            legs: (ElixirLanguageLevel) -> Boolean = EVERY_LEG,
            ends: (ElixirLanguageLevel) -> String? = { null },
            after: String = "",
            module: String = ROW,
        ): Row {
            val use = "use $module" + if (options.isEmpty()) "" else ", $options"
            val call = "$module.__using__(${options.ifEmpty { "[]" }})"
            val body = if (after.isEmpty()) use else "$use\n$after"

            return Row(id, defs.trimIndent(), call, body, use, listOf(module), source, legs, UNPINNED, stopsAfter, ends = ends)
        }

        /** A macro `m` giving `{kind, reason}` where [expression] raises, else its value. */
        fun caught(expression: String) = "defmacro m, do: ${caughtIn(expression)}"

        /** [expression] in a `try` that gives what it raises, throws or exits with as `{kind, reason}`. */
        fun caughtIn(expression: String) = "(try do $expression catch kind, reason -> {kind, reason} end)"

        /** [text]'s code points as an Elixir list, which every leg reads as a charlist. */
        fun charlist(text: String) = text.codePoints().toArray().joinToString(", ", "[", "]")

        /** The first OTP whose `list_to_atom/1` rejects a negative code point the legs run (`erlang/otp@8bb7459328`). */
        val OTP_25: Release = Release.of("25")!!

        /**
         * The first Elixir whose `elixir:string_to_quoted/5` keeps the file under `elixir_parser_warning_file`
         * (`elixir-lang/elixir@3d3453c1e`, released in 1.13.2).
         */
        val ELIXIR_1_13_2: SemVer = SemVer.parseFromText("1.13.2")!!

        /** The first Elixir whose `elixir:string_to_quoted/5` keeps the parser's warnings (`elixir-lang/elixir@85b1ad0764`). */
        val ELIXIR_1_20_0_RC_2: SemVer = SemVer.parseFromText("1.20.0-rc.2")!!

        /**
         * The leg's `parsetools` `ebin`, which holds `yecc`: the quoter's release, which loads only its own modules, has
         * none of it, so the preamble adds its path and loads its modules.
         */
        val PARSETOOLS_EBIN: String by lazy { FileUtil.toSystemIndependentName(otpAppEbin("parsetools").path) }

        /** The process dictionary key under which the preamble lists the Erlang modules it compiles ([compiledErl]). */
        const val COMPILED_ERL = "compiled_erl"

        /** The first OTP with map comprehensions (EEP 58, `erlang/otp@08b53f6d65`). */
        val OTP_26: Release = Release.of("26")!!

        /** The first OTP with strict generators (EEP 70, `erlang/otp@46f149593e`). */
        val OTP_28: Release = Release.of("28")!!

        /** The first OTP whose `erl_lint` takes a guard `is_record/2` whose record isn't an atom (`erlang/otp@cbacd22b39`). */
        val OTP_28_1: Release = Release.of("28.1")!!

        /**
         * A row whose macro escapes [expression], which calls [ERL], the module `erl_clauses/`[file] defines with `{row}`
         * the row's module. The preamble compiles it with its abstract code and loads it, and `oracle` sends it with
         * `Code.compile_string`'s modules ([compiledErl]).
         */
        fun erl(
            id: String,
            expression: String,
            file: String = "fixture.erl",
            legs: (ElixirLanguageLevel) -> Boolean = EVERY_LEG,
            unordered: Boolean = false,
            pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED,
        ): Row =
            macro(
                id,
                "defmacro m, do: Macro.escape($expression)",
                source = SourceRun.NONE,
                legs = legs,
                unordered = unordered,
                pins = pins,
                helper = "erl = Path.join(System.tmp_dir!(), \"Elixir.$ERL.erl\")\n" +
                    "File.write!(erl, String.replace(File.read!(\"$ERL_CLAUSES/$file\"), \"{\" <> \"row}\", \"Elixir.$ROW\"))\n" +
                    compiledErl("erl"),
            )

        /**
         * Elixir that compiles the `.erl` at [path], an Elixir expression, with its abstract code, deletes it, loads the
         * module and lists it under [COMPILED_ERL], for `oracle` to send: `Probe.send` in the preamble reaches no
         * collector, as `Code.compile_string`'s file is `nofile`.
         */
        fun compiledErl(path: String) =
            compileErl(path, "File.rm!($path)") + "\n" +
                "{:module, _} = :code.load_binary(module, String.to_charlist($path), binary)\n" +
                "Process.put(:$COMPILED_ERL, [{module, binary} | Process.get(:$COMPILED_ERL, [])])"

        /**
         * A row of `expo_po_parser:parse/1` of [tokens], expo 1.1.1's `Expo.PO.Tokenizer` output, from the parser `yecc`
         * builds from `erl_clauses/expo_po_parser.yrl`, its structs the row's, with expo's fields.
         */
        fun expoParses(id: String, tokens: String, pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED): Row =
            macro(
                id,
                "defmacro m, do: Macro.escape(:\"Elixir.$ROW.Parser\".parse($tokens))",
                source = SourceRun.NONE,
                pins = pins,
                unordered = true,
                helper = """
                defmodule $ROW.Expo.Message.Singular do
                  defstruct [:msgid, msgstr: [""], msgctxt: nil, comments: [], extracted_comments: [], flags: [], previous_messages: [], references: [], obsolete: false, __meta__: %{}]
                end

                defmodule $ROW.Expo.Message.Plural do
                  defstruct [:msgid, :msgid_plural, msgstr: %{}, msgctxt: nil, comments: [], extracted_comments: [], flags: [], previous_messages: [], references: [], obsolete: false, __meta__: %{}]
                end

                :code.add_patha(String.to_charlist("$PARSETOOLS_EBIN"))
                for beam <- Path.wildcard("$PARSETOOLS_EBIN/*.beam"), !:code.is_loaded(String.to_atom(Path.basename(beam, ".beam"))) do
                  {:module, _} = :code.load_abs(String.to_charlist(Path.rootname(beam)))
                end
                yrl = Path.join(System.tmp_dir!(), "Elixir.$ROW.Parser.yrl")
                File.write!(yrl, String.replace(File.read!("$ERL_CLAUSES/expo_po_parser.yrl"), "'Elixir.Expo.", "'Elixir.$ROW.Expo."))
                {:ok, parser} =
                  try do
                    :yecc.file(String.to_charlist(yrl), report: false)
                  after
                    File.rm!(yrl)
                  end
                erl = List.to_string(parser)
                """.trimIndent() + "\n" + compiledErl("erl"),
            )

        /** An [erl] row of `erl_clauses/fixture_mc.erl`, whose map comprehensions compile from [OTP_26]. */
        fun erlMc(id: String, expression: String, unordered: Boolean = false, pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED): Row =
            erl(id, expression, file = "fixture_mc.erl", legs = { it.otp!! >= OTP_26 }, unordered = unordered, pins = pins)

        /** A row of `elixir_tokenizer:tokenize/4` from line 1 and column 1 of each of [texts], an Elixir list's items. */
        fun tokenizes4(id: String, texts: String, pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED): Row =
            tokenizesEach(id, ":elixir_tokenizer.tokenize(String.to_charlist(e), 1, 1, [])", texts, pins)

        /** A row of `elixir_tokenizer:tokenize/3` from line 1, as `EEx` calls it, of each of [texts], an Elixir list's items. */
        fun tokenizes(id: String, texts: String, pins: (Source, ElixirLanguageLevel) -> String? = UNPINNED): Row =
            tokenizesEach(id, ":elixir_tokenizer.tokenize(e, 1, file: \"eex\", check_terminators: false)", texts, pins)

        /** A row of [call], a call on `e`, for each `e` of [texts], an Elixir list's items. */
        private fun tokenizesEach(id: String, call: String, texts: String, pins: (Source, ElixirLanguageLevel) -> String?): Row =
            macro(
                id,
                "defp t(e), do: $call\n" +
                    "defmacro m, do: Macro.escape(for e <- [\n${texts.trimIndent()}\n], do: t(e))",
                pins = pins,
            )

        /** A row whose `use` runs [statements] in the case module once it requires `EEx`. */
        fun eex(id: String, statements: String, ends: (ElixirLanguageLevel) -> String? = { null }): Row =
            use(id, using("quote do", "require EEx\n${statements.trimIndent()}"), ends = ends)

        /**
         * A row whose case body is [body], with [call], a macro call whose expansion is compared with Elixir's in place
         * of the body's own calls. It names no variable: Elixir's `quote` gives one the case module's context.
         */
        fun moduleBody(
            id: String,
            body: String,
            call: String,
            requires: List<String> = emptyList(),
            ends: (ElixirLanguageLevel) -> String? = { null },
        ): Row =
            Row(id, "", call, body.trimIndent(), call, requires, SourceRun.NONE, EVERY_LEG, UNPINNED, null, ends = ends)

        /** A row whose case body [body] holds a call of `Mix.Generator`'s macro, [call] one like it. */
        fun generator(id: String, body: String, call: String, ends: (ElixirLanguageLevel) -> String? = { null }): Row =
            moduleBody(id, body, call, listOf("Mix.Generator"), ends)

        /**
         * A row whose macro calls `f(:bad)`, whose body is [tail], reaching `g(:bad)`, which raises: the frames above the
         * macro's, as `{function, arity}`.
         */
        fun tailPosition(id: String, tail: String): Row =
            macro(
                id,
                "defmacro m do\n  try do\n    f(:bad)\n  rescue\n    _ -> frames(__STACKTRACE__)\n  end\nend\n\n" +
                    "defp frames([{_, :\"MACRO-m\", _, _} | _]), do: []\n" +
                    "defp frames([{_, f, a, _} | t]), do: [{f, a} | frames(t)]\n\n" +
                    "def g(x), do: if(x == :bad, do: :erlang.error(:e), else: x)\n\n" +
                    "def f(x) do\n${tail.prependIndent("  ")}\nend",
            )

        /** A row whose `use` runs [statements] in the case module, their `unquote`s the module body's. */
        fun fragments(id: String, statements: String, ends: (ElixirLanguageLevel) -> String? = { null }): Row =
            use(id, using("quote unquote: false do", statements), ends = ends)

        private fun using(quote: String, statements: String): String =
            "defmacro __using__(_) do\n  $quote\n${statements.trimIndent().prependIndent("    ")}\n  end\nend"

        /** A row whose case body runs [before], requires the row's module, then holds [statement], a call of its `m/0`. */
        fun caller(
            id: String,
            defs: String,
            before: String,
            statement: String = "$ROW.m()",
            legs: (ElixirLanguageLevel) -> Boolean = EVERY_LEG,
            ends: (ElixirLanguageLevel) -> String? = { null },
        ) = Row(
            id,
            defs.trimIndent(),
            "$ROW.m()",
            "$before\nrequire $ROW\n$statement",
            "$ROW.m()",
            listOf(ROW),
            SourceRun.ANSWERS,
            legs,
            UNPINNED,
            null,
            ends = ends,
        )

        /** Two variables a caller binds, the second reading the first. */
        const val VARIABLES = "x = 1\ny = x"

        /** The legs whose `Macro.Env` has `versioned_vars`, and those whose has the five fields it replaced. */
        val VERSIONED_VARS_LEGS: (ElixirLanguageLevel) -> Boolean = { MACRO_ENV_VERSIONED_VARS.isSufficient(it) }
        val UNVERSIONED_VARS_LEGS: (ElixirLanguageLevel) -> Boolean = { !MACRO_ENV_VERSIONED_VARS.isSufficient(it) }

        /** A row whose case body `use`s the leg's [module], then holds [after]. */
        fun leg(module: String, options: String = "", after: String = ""): Row =
            use("use:leg-" + module.lowercase(), "", options, SourceRun.NONE, after = after, module = module)

        /** A `for` the evaluator declines, which holds a `def` whose name isn't known. */
        const val UNNAMED_IN_DECLINED_FOR = "for x <- String.to_charlist(inspect(self())) do\n    def unquote(x)(), do: 1\n  end"

        /** A `def` named by whether the table holds `g/0`: unnamed where that isn't known. */
        const val NAMED_BY_DEFINES_OF_G = "def unquote(if Module.defines?(__MODULE__, {:g, 0}), do: :y, else: :n)(), do: 1"

        /**
         * A module that gives itself to `Callee.f/1` in code the evaluator declines, then defines functions named by
         * `@other` and `@written`.
         */
        const val GIVEN_TO_CALLEE_F = "defmodule M do\n  @other :o\n  @written :w\n  for _ <- String.to_charlist(inspect(self())) do\n    Callee.f(__MODULE__)\n  end\n  def unquote(@other)(), do: 1\n  def unquote(@written)(), do: 1\nend"

        /** A call whose value the expander doesn't know. */
        const val NOT_KNOWN = ":re.run(\"abc\", \"a\")"

        /** A definition that depends on whether `:absent` loads: `b` where the module knows it doesn't, both where that isn't known. */
        const val PICK_A_LOADED_CHECK = "if Code.ensure_loaded?(:absent), do: def(a, do: 1), else: def(b, do: 1)"

        /** Functions that decline after writing what their names say of the module they are given. */
        val CALLEE = """
            defmodule Callee do
              def named(module) do
                Module.put_attribute(module, :written, 1)
                Foo.bar()
              end

              def computed(module) do
                Module.put_attribute(module, String.to_atom(inspect(self())), 1)
                Foo.bar()
              end

              def deletes(module), do: Module.delete_attribute(module, :absent)

              def drops(module), do: Module.delete_attribute(module, :foo)

              def given(module), do: Other.call(module)

              def listed(module) do
                for name <- Module.get_attribute(module, :names), do: Module.delete_attribute(module, name)
              end

              def removes(module), do: Module.delete_definition(module, {:g, 0})

              def runs(_module, :a, function) when is_function(function), do: function.()
              def runs(_module, :a, [module]), do: computed(module)
              def runs(_module, :a, %{module: module}), do: computed(module)
              def runs(_module, _, _), do: :ok

              def writes(module), do: Module.put_attribute(module, :written, 1)
            end
        """.trimIndent()

        /** What [CALLEE] reports, ahead of the module the row is about. */
        const val CALLEE_REPORT = "top expanded\nmodule Elixir.Callee compiled [computed/1 def, deletes/1 def, drops/1 def, given/1 def, listed/1 def, named/1 def, removes/1 def, runs/3 def, writes/1 def]"

        /** The legs where `Module.delete_definition/2` and `Module.get_definition/2,3` exist. */
        val DELETES_DEFINITIONS: (ElixirLanguageLevel) -> Boolean = { MODULE_DELETE_DEFINITION.isSufficient(it) }

        /** A helper module whose macro answers `Module.defines?/2` of its caller's module, where it expands. */
        val DEFINES = """
            defmodule {row}.D do
              defmacro d(name, arity), do: Module.defines?(__CALLER__.module, {name, arity})
            end
        """.trimIndent()

        /** A helper module whose `@before_compile` defines `r/0` as whether its module defines `f/0`. */
        val DEFINES_AT_CALLBACK = """
            defmodule {row}.CC do
              defmacro __before_compile__(env) do
                quote(do: def(r, do: unquote(Module.defines?(env.module, {:f, 0}))))
              end
            end
        """.trimIndent()

        /** [DEFINES], then a module for each of [bodies], each defining `f/0` before them and `g/0` after. */
        fun definesAround(vararg bodies: Pair<String, String>): String =
            DEFINES + bodies.joinToString("") { (module, body) ->
                "\n\ndefmodule {row}.$module do\n  require {row}.D\n  def f, do: 1\n$body\n  def g, do: {row}.D.d(:f, 0)\nend"
            }

        /** A helper module whose macro doubles its argument into a pair. */
        val TWICE = """
            defmodule {row}.H do
              defmacro twice(x), do: quote(do: {unquote(x), unquote(x)})
            end
        """.trimIndent()

        /** A helper module whose macro returns a pair of `quote`s. */
        val PAIR = """
            defmodule {row}.H do
              defmacro pair, do: quote(do: {quote(do: 1), quote(do: 2)})
            end
        """.trimIndent()

        /** A helper struct whose `Access` fetch answers `1`. */
        val FETCHES = """
            defmodule {row}.S do
              defstruct [:a]
              def fetch(_, _), do: {:ok, 1}
            end
        """.trimIndent()

        /** A helper defining the macro `h/0`, which Elixir exports as `MACRO-h/1`. */
        val DEFINES_A_MACRO = """
            defmodule {row}.H do
              defmacro h, do: 1
            end
        """.trimIndent()

        /** A macro defining `a/0` where its argument is marked `stop_generated`, else `b/0`. */
        val STOP_GENERATED = """
            defmacro m(x) do
              if Keyword.get(elem(x, 1), :stop_generated) do
                quote(do: def(a, do: 1))
              else
                quote(do: def(b, do: 1))
              end
            end
        """.trimIndent()

        val ROWS: List<Row> = listOf(
            // `elixir_erl_pass:translate/3`
            macro(
                "form:wildcard",
                """
                defmacro m do
                  _ = :a
                  :b
                end
                """,
            ),
            macro(
                "form:match",
                """
                defmacro m(x) do
                  {a, b} = x
                  [b, a]
                end
                """,
                "m({1, 2})",
            ),
            macro(
                "form:match-badmatch",
                """
                defmacro m(x) do
                  {a, _} = x
                  a
                end
                """,
                "m(3)",
            ),
            macro("form:tuple", "defmacro m(x), do: Macro.escape({x, 2, 3})", "m(1)"),
            macro("form:map", "defmacro m(x), do: Macro.escape(%{a: x, b: 2})", "m(1)", unordered = true),
            macro(
                "form:map-update",
                """
                defmacro m do
                  x = %{a: 1, b: 2}
                  Macro.escape(%{x | a: 3})
                end
                """,
                unordered = true,
            ),
            macro(
                "form:map-update-badkey",
                """
                defmacro m do
                  x = %{a: 1}
                  Macro.escape(%{x | b: 2})
                end
                """,
            ),
            // Before OTP 25.3.1 the compiler drops an update whose value the macro's body discards, so it raises nowhere.
            macro(
                "form:map-update-discarded-badkey",
                """
                defmacro m do
                  x = %{a: 1}
                  %{x | b: 2}
                  :ok
                end
                """,
            ),
            // Whether anything reads a variable isn't known where it is bound, so before OTP 25.3.1 an update it binds
            // declines.
            macro(
                "form:map-update-bound-badkey",
                """
                defmacro m do
                  x = %{a: 1}
                  y = %{x | b: 2}
                  Macro.escape(y)
                end
                """,
                pins = declinedBefore(MAP_UPDATE_RAISES_WHERE_DISCARDED),
            ),
            macro(
                "form:struct",
                """defmacro m, do: Macro.escape(%URI{host: "h"})""",
                pins = buildsPartOf("Elixir.URI"),
                unordered = true,
            ),
            macro(
                "form:struct-update",
                """
                defmacro m do
                  u = %URI{host: "h"}
                  Macro.escape(%URI{u | port: 1})
                end
                """,
                pins = buildsPartOf("Elixir.URI"),
                unordered = true,
            ),
            macro(
                "form:struct-update-other",
                """
                defmacro m do
                  x = %{host: 1}
                  Macro.escape(%URI{x | host: "x"})
                end
                """,
            ),
            macro(
                "form:struct-pattern",
                """
                defmacro m do
                  %URI{host: h} = %URI{host: "h"}
                  h
                end
                """,
                pins = buildsPartOf("Elixir.URI"),
            ),
            macro(
                "form:struct-pattern-unknown-name",
                """
                @s (:erlang.send(:erlang.self(), :decline); receive do :decline -> URI after 0 -> URI end)
                defmacro m do
                  case %{__struct__: @s} do
                    %name{} -> name
                    _ -> :none
                  end
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro("form:bitstring", """defmacro m(a), do: <<a::8, "b">>""", "m(97)"),
            macro("form:bitstring-utf8", "defmacro m(a), do: <<a::utf8>>", "m(233)"),
            macro(
                "form:bitstring-size",
                """
                defmacro m(a) do
                  n = 16
                  Macro.escape(<<a::size(n)>>)
                end
                """,
                "m(97)",
            ),
            macro(
                "form:bitstring-match-size-past-an-int",
                """
                defmacro m do
                  n = 4_294_967_296

                  case <<1>> do
                    <<x::size(n), _::bits>> -> {:matched, x}
                    _ -> :no_match
                  end
                end
                """,
            ),
            // A size that raises fails its pattern, as a guard that raises does, and the next clause is tried.
            macro(
                "form:bitstring-match-size-raises",
                """
                defmacro m do
                  n = 0

                  case <<1>> do
                    <<x::size(div(8, n))>> -> {:matched, x}
                    _ -> :no_match
                  end
                end
                """,
                legs = BITSTRING_SIZE_EXPANDED_AS_GUARD::isSufficient,
            ),
            // From 1.14 a size reads a field as a guard does: `map_get/2`, which a module's name fails.
            macro(
                "form:bitstring-match-size-field",
                """
                defmacro m do
                  module = __MODULE__

                  case <<1>> do
                    <<x::size(module.k)>> -> {:matched, x}
                    _ -> :no_match
                  end
                end

                def k, do: 8
                """,
                legs = BITSTRING_SIZE_EXPANDED_AS_GUARD::isSufficient,
            ),
            macro(
                "form:bitstring-binary-size-past-an-int",
                """
                defmacro m do
                  b = <<1>>
                  n = 4_294_967_296
                  <<b::binary-size(n)>>
                end
                """,
            ),
            macro(
                "form:bitstring-integer-size-past-a-long",
                """
                defmacro m do
                  n = 18_446_744_073_709_551_616
                  <<0::size(n)>>
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "form:bitstring-binary-unit",
                """
                defmacro m do
                  b = <<1, 2>>
                  Macro.escape(<<b::binary-unit(16)>>)
                end
                """,
            ),
            macro(
                "form:bitstring-binary-unit-unaligned",
                """
                defmacro m do
                  b = <<1>>
                  <<b::binary-unit(16)>>
                end
                """,
            ),
            macro(
                "form:bitstring-match-binary-unit",
                """
                defmacro m do
                  case <<1>> do
                    <<x::binary-unit(16)>> -> {:matched, Macro.escape(x)}
                    _ -> :no_match
                  end
                end
                """,
            ),
            // A pinned segment followed by another takes its size from the pinned value.
            macro(
                "form:bitstring-match-pinned-binary",
                """
                defmacro m do
                  x = "cd"

                  case "cdef" do
                    <<^x::binary, rest::binary>> -> rest
                    _ -> :miss
                  end
                end
                """,
                legs = PINNED_BINARY_SEGMENT_INFERS_SIZE::isSufficient,
            ),
            macro(
                "form:bitstring-match-pinned-bitstring",
                """
                defmacro m do
                  x = <<1::3>>

                  case <<1::3, 5::5>> do
                    <<^x::bitstring, rest::bitstring>> -> Macro.escape(rest)
                    _ -> :miss
                  end
                end
                """,
                legs = PINNED_BINARY_SEGMENT_INFERS_SIZE::isSufficient,
            ),
            // A nested bitstring whose whole spec is `binary` or `bitstring` is spliced into the pattern it is in.
            macro(
                "form:bitstring-match-nested-binary",
                """
                defmacro m do
                  case <<1, 2>> do
                    <<(<<x::8>>)::binary, y::8>> -> {x, y}
                    _ -> :miss
                  end
                end
                """,
            ),
            macro(
                "form:bitstring-match-nested-bitstring",
                """
                defmacro m do
                  case <<1::3, 5::5>> do
                    <<(<<x::3>>)::bitstring, y::5>> -> {x, y}
                    _ -> :miss
                  end
                end
                """,
            ),
            macro(
                "form:bitstring-match-nested-empty",
                """
                defmacro m do
                  case <<1>> do
                    <<(<<>>)::binary, y::8>> -> y
                    _ -> :miss
                  end
                end
                """,
            ),
            // A nested bitstring a macro gives in a block of one expression is spliced in as that expression.
            macro(
                "form:bitstring-nested-block",
                """
                defmacro b, do: {:__block__, [], [quote(do: <<1>>)]}
                defmacro m, do: <<b()::binary, 2>>
                """,
            ),
            macro(
                "form:bitstring-match-nested-block",
                """
                defmacro bx, do: {:__block__, [], [quote(do: <<var!(x)::8>>)]}

                defmacro m do
                  case <<1, 2>> do
                    <<bx()::binary, y::8>> -> {x, y}
                    _ -> :miss
                  end
                end
                """,
            ),
            // A binary segment's unit, not a byte, is what its bits come in.
            macro(
                "form:bitstring-match-binary-sub-byte-unit",
                """
                defmacro m do
                  case <<15::4>> do
                    <<x::binary-size(4)-unit(1)>> -> bit_size(x)
                    _ -> :no_match
                  end
                end
                """,
            ),
            macro(
                "form:bitstring-match-binary-sub-byte-unit-tail",
                """
                defmacro m do
                  case <<15::4>> do
                    <<x::binary-unit(1)>> -> bit_size(x)
                    _ -> :no_match
                  end
                end
                """,
            ),
            macro(
                "form:block",
                """
                defmacro m do
                  :a
                  :b
                end
                """,
            ),
            macro("form:caller", "defmacro m, do: __CALLER__.module"),
            // A call another macro's `quote` returns has only the line linify gives it.
            macro(
                "form:caller-line-of-a-quoted-call",
                """
                defmacro l, do: quote(do: def(unquote(if(__CALLER__.line == 0, do: :zero, else: :line))(), do: 1))
                defmacro m, do: quote(do: unquote(__MODULE__).l())
                """,
            ),
            // A map whose `__exception__` isn't `true` is an exception from 1.20.0-rc.5 only.
            macro(
                "form:rescue-exception-key",
                """
                defmacro m do
                  try do
                    :erlang.error(%{__struct__: ArgumentError, __exception__: :yes, message: "m"})
                  rescue
                    ArgumentError -> :argument_error
                    e -> {:other, e.__struct__}
                  end
                end
                """,
            ),
            // Which Erlang error a record is, is its tag's to say.
            macro(
                "form:rescue-unknown-record-tag",
                """
                @r (:erlang.send(:erlang.self(), :decline); receive do :decline -> :badmatch after 0 -> :badmatch end)
                defmacro m do
                  try do
                    :erlang.error({@r, 1})
                  rescue
                    MatchError -> :match
                    _ -> :other
                  end
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro("form:caller-vars", "defmacro m, do: Macro.Env.has_var?(__CALLER__, {:x, nil})"),
            macro(
                "form:stacktrace",
                """
                defmacro m do
                  try do
                    :erlang.error(:x)
                  rescue
                    _ -> :erlang.is_list(__STACKTRACE__)
                  end
                end
                """,
            ),
            // Before 1.14, `System.stacktrace()` in a `rescue` is `__STACKTRACE__`.
            macro(
                "form:system-stacktrace",
                """
                defmacro m do
                  try do
                    :erlang.error(:x)
                  rescue
                    _ -> :erlang.is_list(System.stacktrace())
                  end
                end
                """,
            ),
            macro(
                "form:system-stacktrace-imported",
                """
                import System, only: [stacktrace: 0]

                defmacro m do
                  try do
                    :erlang.error(:x)
                  rescue
                    _ -> :erlang.is_list(stacktrace())
                  end
                end
                """,
            ),
            macro("form:capture-remote", "defmacro m, do: &Enum.map/2"),
            macro(
                "form:capture-local",
                """
                defmacro m do
                  f = &h/1
                  f.(2)
                end

                def h(x), do: :erlang.*(x, 3)
                """,
            ),
            // Two captures of one local function are one map key.
            macro(
                "form:capture-local-map-key",
                """
                defmacro m do
                  a = &h/1
                  b = &h/1
                  :erlang.map_size(%{a => 1, b => 2})
                end

                def h(x), do: x
                """,
                pins = DECLINED,
            ),
            macro(
                "form:fn",
                """
                defmacro m do
                  f = fn x -> :erlang.+(x, 1) end
                  f.(1)
                end
                """,
            ),
            macro(
                "form:fn-clauses",
                """
                defmacro m do
                  f = fn
                    :a -> 1
                    _ -> 2
                  end

                  [f.(:a), f.(:b)]
                end
                """,
            ),
            macro(
                "form:fn-call",
                """
                defmacro m do
                  f = fn x, y -> [y, x] end
                  f.(1, 2)
                end
                """,
            ),
            macro(
                "form:fn-badarity",
                """
                defmacro m do
                  f = fn x -> x end
                  f.(1, 2)
                end
                """,
            ),
            macro(
                "form:fn-clause",
                "defmacro m(x), do: Enum.map([x], fn :a -> 1 end)",
                "m(:b)",
                pins = FN_CLAUSE_BELOW_OTP_25,
            ),
            macro(
                "form:fn-clause-bound",
                """
                defmacro m do
                  f = fn :a -> 1 end
                  f.(:b)
                end
                """,
                pins = FN_CLAUSE_BELOW_OTP_25,
            ),
            // A fun's name is the compiler's, from its fun counter and what it inlines.
            macro(
                "form:fn-clause-name",
                """
                defmacro m do
                  f = fn :a -> 1 end
                  g = fn :b -> f.(:a) end

                  try do
                    g.(:c)
                  rescue
                    e in FunctionClauseError -> e.function
                  end
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "form:cond",
                """
                defmacro m(x) do
                  cond do
                    :erlang.==(x, 1) -> :one
                    true -> :other
                  end
                end
                """,
                "m(2)",
            ),
            macro(
                "form:cond-truthy",
                """
                defmacro m do
                  cond do
                    nil -> 1
                    false -> 2
                    :yes -> 3
                  end
                end
                """,
            ),
            macro(
                "form:cond-no-clause",
                """
                defmacro m(x) do
                  cond do
                    :erlang.==(x, 1) -> :one
                  end
                end
                """,
                "m(2)",
            ),
            macro(
                "form:case",
                """
                defmacro m(x) do
                  case x do
                    {:a, v} -> v
                    _ -> :none
                  end
                end
                """,
                "m({:a, 1})",
            ),
            macro(
                "form:case-guard",
                """
                defmacro m(x) do
                  case x do
                    v when :erlang.is_integer(v) -> :int
                    _ -> :other
                  end
                end
                """,
                "m(1)",
            ),
            macro(
                "form:case-clause",
                """
                defmacro m(x) do
                  case x do
                    :a -> 1
                  end
                end
                """,
                "m(:b)",
            ),
            macro(
                "form:case-attribute-pattern",
                """
                @tag {:ok, [1]}

                defmacro m(x) do
                  case x do
                    @tag -> :yes
                    _ -> :no
                  end
                end
                """,
                "m({:ok, [1]})",
            ),
            macro(
                "form:case-attribute-pattern-unmatched",
                """
                @tag {:ok, [1]}

                defmacro m(x) do
                  case x do
                    @tag -> :yes
                    _ -> :no
                  end
                end
                """,
                "m({:ok, [1.0]})",
            ),
            // `expand_remote/8` folds a signed number in a pattern into the number.
            macro("form:case-negative-integer-pattern", "defmacro m, do: (case -1 do -1 -> :yes; _ -> :no end)"),
            macro("form:case-negative-integer-pattern-unmatched", "defmacro m, do: (case 1 do -1 -> :yes; _ -> :no end)"),
            macro("form:case-negative-float-pattern", "defmacro m, do: (case -1.5 do -1.5 -> :yes; _ -> :no end)"),
            macro("form:case-positive-integer-pattern", "defmacro m, do: (case 2 do +2 -> :yes; _ -> :no end)"),
            macro("form:case-negative-zero-pattern", "defmacro m, do: (case 0.0 do -0.0 -> :yes; _ -> :no end)"),
            macro(
                "form:try-rescue",
                """
                defmacro m do
                  try do
                    :erlang.error(:badarg)
                  rescue
                    e in ArgumentError -> Macro.escape(e)
                  end
                end
                """,
                unordered = true,
            ),
            macro(
                "form:try-rescue-erlang",
                """
                defmacro m do
                  try do
                    :erlang.binary_to_atom(1, :utf8)
                  rescue
                    ArgumentError -> :badarg
                  end
                end
                """,
            ),
            macro(
                "form:try-rescue-keyerror",
                """
                defmacro m do
                  try do
                    Keyword.fetch!([], :a)
                  rescue
                    e in KeyError -> e.key
                  end
                end
                """,
            ),
            macro(
                "form:try-rescue-erlang-error",
                """
                defmacro m do
                  try do
                    :erlang.error(:oops)
                  rescue
                    e in ErlangError -> e.original
                  end
                end
                """,
            ),
            macro(
                "form:try-rescue-variable",
                """
                defmacro m do
                  try do
                    :erlang.error(:oops)
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
            ),
            macro(
                "form:try-rescue-unmatched",
                """
                defmacro m do
                  try do
                    :erlang.error(:oops)
                  rescue
                    KeyError -> :key
                  end
                end
                """,
            ),
            macro(
                "form:try-catch",
                """
                defmacro m do
                  try do
                    :erlang.throw(:t)
                  catch
                    :throw, v -> v
                  end
                end
                """,
            ),
            macro(
                "form:try-catch-value",
                """
                defmacro m do
                  try do
                    :erlang.throw(:t)
                  catch
                    v -> [v]
                  end
                end
                """,
            ),
            macro(
                "form:try-catch-error",
                """
                defmacro m do
                  try do
                    :erlang.error(:e)
                  catch
                    :error, v -> v
                  end
                end
                """,
            ),
            // `error/2` gives the raising function's frame the arguments it is given, where they are a list.
            macro(
                "pure:error-args",
                """
                def top(args) do
                  try do
                    :erlang.error(:e, args)
                  catch
                    :error, _ -> :erlang.element(3, :erlang.hd(__STACKTRACE__))
                  end
                end

                defmacro m, do: Macro.escape([top([:shown]), top([]), top([1 | 2]), top(:none), top(:bad)])
                """,
            ),
            // `error/3` also puts the last `error_info` in the frame's location, where every option is one with a map.
            macro(
                "pure:error-info",
                """
                def top(options) do
                  try do
                    :erlang.error(:e, [:shown], options)
                  catch
                    :error, _ ->
                      [frame | _] = __STACKTRACE__
                      {:erlang.element(3, frame), :lists.keyfind(:error_info, 1, :erlang.element(4, frame))}
                  end
                end

                defmacro m do
                  Macro.escape([
                    top(error_info: %{a: 1}),
                    top(error_info: %{a: 1}, error_info: %{b: 2}),
                    top([]),
                    top(error_info: :x),
                    top(error_info: %{a: 1}, other: 1),
                    top([{:error_info, %{a: 1}} | :t]),
                    top(:x)
                  ])
                end
                """,
            ),
            macro(
                "form:try-after",
                """
                defmacro m do
                  try do
                    :a
                  after
                    :b
                  end
                end
                """,
            ),
            macro(
                "form:try-after-raise",
                """
                defmacro m do
                  try do
                    :erlang.error(:x)
                  after
                    :b
                  end
                end
                """,
            ),
            macro(
                "form:try-else",
                """
                defmacro m do
                  try do
                    :a
                  rescue
                    _ -> :r
                  else
                    :a -> :else_a
                  end
                end
                """,
            ),
            macro(
                "form:try-else-clause",
                """
                defmacro m do
                  try do
                    :b
                  rescue
                    _ -> :r
                  else
                    :a -> 1
                  end
                end
                """,
            ),
            macro("form:throw", "defmacro m, do: :erlang.throw(:t)", pins = DECLINED),
            macro(
                "form:receive",
                """
                defmacro m do
                  receive do
                    x -> x
                  after
                    0 -> :none
                  end
                end
                """,
            ),
            macro("form:for", "defmacro m, do: for(x <- [1, 2], do: :erlang.*(x, 2))"),
            macro("form:for-pattern", "defmacro m, do: for({:a, v} <- [{:a, 1}, :b, {:a, 2}], do: v)"),
            macro("form:for-filter", "defmacro m, do: for(x <- [1, 2, 3], :erlang.>(x, 1), do: x)"),
            macro("form:for-generators", "defmacro m, do: for(x <- [1, 2], y <- [:a], do: {x, y})"),
            macro("form:for-into", "defmacro m, do: Macro.escape(for(x <- [1, 2], into: %{}, do: {x, x}))"),
            macro("form:for-into-binary", """defmacro m, do: for(x <- ["a", "b"], into: "", do: x)"""),
            macro(
                "form:for-reduce",
                """
                defmacro m do
                  for x <- [1, 2], reduce: 0 do
                    acc -> :erlang.+(acc, x)
                  end
                end
                """,
            ),
            macro("form:for-uniq", "defmacro m, do: for(x <- [1, 1, 2], uniq: true, do: x)"),
            // `elixir_erl_for` reads a case as it expanded: from 1.18 a macro's `<-/2` is a generator.
            macro(
                "form:for-generated-generator",
                """
                defmacrop gen, do: quote(do: 1 <- [1, 2, 1])
                defmacro m, do: for(gen(), do: :ok)
                """,
                legs = POST_MODULE_LOCAL_CHECKS_TYPED::isSufficient,
            ),
            macro(
                "form:for-generated-filter",
                """
                defmacrop small(x), do: quote(do: :erlang.<(unquote(x), 2))
                defmacro m, do: for(x <- [1, 2, 3], small(x), do: x)
                """,
            ),
            // Not inline, as a list generator makes it, a bitstring generator over a non-bitstring raises `badarg`.
            macro(
                "form:for-generated-generator-bitstring-badarg",
                """
                defmacrop gen, do: quote(do: 1 <- [1])

                defmacro m do
                  b = :a

                  try do
                    for gen(), <<x <- b>>, into: "", do: <<x>>
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
                legs = POST_MODULE_LOCAL_CHECKS_TYPED::isSufficient,
            ),
            macro(
                "form:for-bitstring-generator",
                """defmacro m, do: for(<<c <- "ab">>, do: c)""",
            ),
            macro(
                "form:for-bitstring-skip",
                "defmacro m, do: for(<<x::8, 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, do: x)",
            ),
            // A reduce's skip clause, by the sizes each leg's `elixir_erl_for` keeps.
            macro(
                "form:for-bitstring-reduce-skip-integer",
                "defmacro m, do: for(<<x::8, 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, uniq: true, do: x)",
            ),
            macro(
                "form:for-bitstring-reduce-skip-variable",
                """
                defmacro m do
                  n = 8
                  for <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, uniq: true, do: x
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-rebound",
                """
                defmacro m do
                  n = 8
                  {n, for(<<n::8, x::size(n), 0::8 <- <<8, 1, 0, 8, 2, 1, 8, 3, 0>> >>, uniq: true, do: x)}
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-generator-rebound",
                """
                defmacro m do
                  n = 8
                  for n <- [8], <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, do: x
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-bitstring-generator-rebound",
                """
                defmacro m do
                  n = 8
                  for <<n::8 <- <<8>> >>, _ <- [1], <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, do: x
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-filter-rebound",
                """
                defmacro m do
                  n = 8
                  for _ <- [1], n = 8, <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, do: x
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-attribute",
                """
                @n 8
                defmacro m, do: for(<<0::size(@n), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x)
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-unit-attribute",
                """
                @u 8
                defmacro m, do: for(<<0::size(1)-unit(@u), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x)
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-attribute-operator",
                """
                @n 1
                defmacro m, do: for(<<0::size(@n * 8), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x)
                """,
                legs = BITSTRING_SIZE_EXPANDED_AS_GUARD::isSufficient,
            ),
            macro(
                "form:for-bitstring-reduce-skip-macro",
                """
                defmacrop eight, do: 8
                defmacro m, do: for(<<0::size(eight()), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x)
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-macro-variable",
                """
                defmacrop sz(v), do: v
                defmacro m do
                  n = 8
                  for <<0::size(sz(n)), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x
                end
                """,
            ),
            macro(
                "form:bitstring-size-var-macro",
                """
                defmacro m do
                  n = 8
                  <<x::size(var!(n))>> = <<1>>
                  x
                end
                """,
            ),
            // A size is expanded once, in the context `expand_spec_arg/4` gives it, which its macro's `__CALLER__` sees.
            macro(
                "form:bitstring-size-macro-caller-context",
                """
                defmacrop sz(v), do: if(__CALLER__.context == :match, do: quote(do: m), else: v)

                defmacro m do
                  n = 8
                  <<x::size(sz(n))>> = <<1>>
                  x
                end
                """,
            ),
            // Elixir compares the two sizes as the floats they expand to; from source the attribute's float isn't held.
            macro(
                "form:bitstring-size-float-attribute",
                """
                @f 8.0

                defmacro m do
                  <<x::size(@f)-size(8.0)>> = <<1>>
                  x
                end
                """,
                pins = { source, _ -> UNPORTED.takeIf { source == Source.SOURCE } },
                legs = BITSTRING_SIZE_EXPANDED_AS_GUARD::isSufficient,
            ),
            macro(
                "form:bitstring-size-repeated-attribute",
                """
                @n 8
                defmacro m do
                  <<x::size(@n)-size(8)>> = <<1>>
                  x
                end
                """,
            ),
            // A bare segment's value is evaluated as its expansion recorded it.
            macro(
                "form:bitstring-bare-attribute",
                """
                @n 65
                defmacro m, do: <<@n>>
                """,
            ),
            macro(
                "form:bitstring-bare-macro",
                """
                defmacrop n, do: 65
                defmacro m, do: <<n()>>
                """,
            ),
            // A UTF segment of a string literal is the string's code points, though an attribute spells it.
            macro(
                "form:bitstring-utf-attribute",
                """
                @text "ab"
                defmacro m, do: <<@text::utf8>>
                """,
            ),
            macro(
                "form:bitstring-match-utf-attribute",
                """
                @text "ab"
                defmacro m do
                  case "abc" do
                    <<@text::utf8, rest::binary>> -> rest
                    _ -> :miss
                  end
                end
                """,
            ),
            // A string literal's segment matches its own bytes, not the rest, though an attribute spells it.
            macro(
                "form:bitstring-match-binary-attribute",
                """
                @text "ab"
                defmacro m do
                  case "abc" do
                    <<@text, rest::binary>> -> rest
                    _ -> :miss
                  end
                end
                """,
            ),
            macro(
                "form:for-bitstring-reduce-skip-operator",
                """
                defmacro m do
                  s = 1
                  for <<0::size(s * 8), x::8 <- <<0, 1, 255, 2, 0, 3, 0, 1>> >>, uniq: true, do: x
                end
                """,
                legs = BITSTRING_SIZE_EXPANDED_AS_GUARD::isSufficient,
            ),
            macro("form:for-bitstring-not-bitstring", "defmacro m(v), do: for(<<x <- v>>, do: x)", "m(1)"),
            macro(
                "form:for-bitstring-not-bitstring-into",
                """defmacro m(v), do: for(<<x <- v>>, into: "", do: <<x>>)""",
                "m(1)",
            ),
            macro(
                "form:for-bitstring-not-bitstring-into-bitstring",
                "defmacro m(v), do: for(<<x <- v>>, into: <<>>, do: <<x>>)",
                "m(1)",
            ),
            macro(
                "form:for-into-first",
                """
                defmacro m do
                  try do
                    for x <- [1], into: :erlang.error(:into), do: :erlang.error(x)
                  rescue
                    e in ErlangError -> e.original
                  end
                end
                """,
            ),
            // `Collectable.into/1` raises for `1` before the body runs.
            macro(
                "form:for-into-unsupported-first",
                """
                defmacro m do
                  try do
                    for _ <- [1], into: 1, do: :erlang.div(1, 0)
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
                pins = DECLINED,
            ),
            // The collector `Collectable.into/1` gives takes each result as its body gives it.
            macro(
                "form:for-into-collectable",
                """
                defmacro m do
                  out = %{}
                  Macro.escape(for(x <- [1, 2], into: out, do: {x, x}))
                end
                """,
            ),
            // So the first result it rejects raises before the next body runs.
            macro(
                "form:for-into-collectable-rejects-first",
                """
                defmacro m do
                  out = %{}

                  try do
                    for x <- [1, 2], into: out, do: if(x == 1, do: :bad, else: :erlang.div(1, 0))
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
                pins = DECLINED,
            ),
            // `build_inline_each/7` checks each result `into: ""` takes as its body gives it.
            macro(
                "form:for-into-binary-rejects-first",
                """
                defmacro m do
                  try do
                    for x <- [1, 2], into: "", do: if(x == 1, do: :bad, else: :erlang.div(1, 0))
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
            ),
            // `build_inline/7` reads `into:` as it expanded, so an attribute's `[]` is inline, where before 1.20.2 a
            // bitstring generator skips a run its pattern doesn't match.
            macro(
                "form:for-into-attribute-inline",
                """
                @out []
                defmacro m do
                  n = 8
                  for <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, into: @out, do: x
                end
                """,
            ),
            // And `uniq: true` isn't, as it expanded.
            macro(
                "form:for-uniq-attribute",
                """
                @u true
                defmacro m do
                  n = 8
                  for <<x::size(n), 0::8 <- <<1, 0, 2, 1, 3, 0>> >>, uniq: @u, do: x
                end
                """,
            ),
            // `expand_for/4` expands the options first, in the scope the generators then start from, and from
            // `GENERATOR_RIGHT_SIDE_SCOPED` drops what a generator's right side binds.
            macro(
                "form:for-generator-right-side-scope",
                """
                defmacro m do
                  n = 8
                  for _ <- (n = 16; [1]), do: n
                end
                """,
            ),
            macro(
                "form:for-bitstring-generator-right-side-scope",
                """
                defmacro m do
                  n = 8
                  for _ <- [1], <<x::8 <- (n = 16; <<1>>)>>, do: {x, n}
                end
                """,
                // Before, Elixir doesn't compile it: `unbound variable '_n@2'`.
                legs = GENERATOR_RIGHT_SIDE_SCOPED::isSufficient,
            ),
            macro(
                "form:for-into-scope",
                """
                defmacro m do
                  n = 8
                  {for(_ <- [1], into: (n = 16; []), do: n), n}
                end
                """,
            ),
            macro(
                "form:for-reduce-scope",
                """
                defmacro m do
                  n = 8
                  {for(_ <- [1], reduce: (n = 16; 0), do: (acc -> acc + n)), n}
                end
                """,
            ),
            macro("form:with", "defmacro m(x), do: with({:ok, v} <- x, do: v)", "m({:ok, 1})"),
            macro("form:with-unmatched", "defmacro m(x), do: with({:ok, v} <- x, do: v)", "m(:error)"),
            macro("form:with-variable", "defmacro m(x), do: with(y <- x, do: [y])", "m(:a)"),
            macro(
                "form:with-else",
                """
                defmacro m(x) do
                  with {:ok, v} <- x do
                    v
                  else
                    :error -> :failed
                  end
                end
                """,
                "m(:error)",
            ),
            macro(
                "form:with-else-before-last",
                """
                defmacro m(x) do
                  with {:ok, v} <- x, else: (:error -> :failed) do
                    v
                  end
                end
                """,
                "m(:error)",
                legs = WITH_OPTIONS_BEFORE_LAST_ARGUMENT::isSufficient,
            ),
            macro(
                "form:with-clause-error",
                """
                defmacro m(x) do
                  with {:ok, v} <- x do
                    v
                  else
                    :error -> :failed
                  end
                end
                """,
                "m(:other)",
            ),
            macro(
                "form:pin",
                """
                defmacro m(x) do
                  y = 1

                  case x do
                    ^y -> :same
                    _ -> :different
                  end
                end
                """,
                "m(1)",
            ),
            macro("form:variable", "defmacro m(x), do: x", "m(:a)"),
            macro(
                "form:local",
                """
                defmacro m, do: h(2)

                defp h(x), do: [x]
                """,
            ),
            macro(
                "form:local-clauses",
                """
                defmacro m, do: [h(1), h(:a)]

                defp h(x) when :erlang.is_integer(x), do: :int
                defp h(_), do: :other
                """,
            ),
            macro(
                "form:guard-field",
                """
                defmacro m do
                  x = %{a: true}

                  case x do
                    v when v.a -> :yes
                    _ -> :no
                  end
                end
                """,
            ),
            macro(
                "form:guard-field-raises",
                """
                defmacro m do
                  x = 1

                  case x do
                    v when v.a -> :yes
                    _ -> :no
                  end
                end
                """,
            ),
            macro(
                "form:field",
                """
                defmacro m do
                  x = %{a: 1}
                  x.a
                end
                """,
            ),
            macro(
                "form:field-missing-key",
                """
                defmacro m do
                  x = %{a: 1}
                  x.b
                end
                """,
            ),
            // Before a non-map raises for its key, `1.key` calls `1:key()`.
            macro(
                "form:field-remote",
                """
                defmacro m do
                  x = 1
                  x.key
                end
                """,
                legs = { !FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(it) },
            ),
            // Before a non-map raises for its key, `nil.key` and `true.key` call a module no file defines.
            macro(
                "form:field-opaque",
                """
                defmacro m do
                  x = nil
                  x.key
                end
                """,
                legs = { !FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(it) },
                pins = DECLINED,
            ),
            macro(
                "form:field-opaque-true",
                """
                defmacro m do
                  x = true
                  x.key
                end
                """,
                legs = { !FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(it) },
                pins = DECLINED,
            ),
            macro(
                "form:field-keyerror",
                FIELD_ON_NON_MAPS,
                pins = declinedFrom(KEY_ERROR_MESSAGE_INSPECTED_WITH_OPTIONS),
                legs = { FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(it) && !FIELD_OF_NON_MAP_RAISES_BADMAP.isSufficient(it) },
            ),
            macro("form:field-badmap", FIELD_ON_NON_MAPS, legs = FIELD_OF_NON_MAP_RAISES_BADMAP::isSufficient),
            macro("form:remote", "defmacro m, do: Keyword.keys([a: 1, b: 2])"),
            macro(
                "form:remote-own",
                """
                defmacro m, do: $ROW.h(1)

                def h(x), do: [x]
                """,
            ),
            macro("form:remote-unreadable", "defmacro m, do: :code.which(:absent_beam)", pins = DECLINED),
            // A module defined again, where the later definition stops, leaves none of the earlier one's clauses.
            macro(
                "form:remote-redefined-stopped",
                "defmacro m, do: $ROW.A.f()",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule $ROW.A do
                  def f, do: 1
                end

                defmodule $ROW.A do
                  def f, do: 2
                  defoverridable Application.get_env(:app, :ov, f: 0)
                end
                """,
            ),
            macro("form:pair", "defmacro m, do: {:a, :b}"),
            macro("form:list", "defmacro m, do: [1, :a]"),
            macro("form:improper-list", "defmacro m, do: Macro.escape([1 | 2])"),
            macro("form:literal", """defmacro m, do: [1.5, "b", :c]"""),
            macro(
                "form:defguard-source",
                "defguard is_even(x) when rem(x, 2) == 0",
                "is_even(4)",
            ),
            Row(
                "form:defguard-in-guard",
                "defguard is_even(x) when rem(x, 2) == 0",
                "$ROW.is_even(4)",
                "require $ROW\n_ = $ROW.is_even(4)\ndef f(y) when $ROW.is_even(y), do: y",
                "$ROW.is_even(4)",
                listOf(ROW),
                SourceRun.NONE,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            // `elixir_bitstring:expand_each_spec/6` unpacks the specs a macro expands to again, ahead of the rest.
            Row(
                "form:bitstring-spec-macro",
                "defmacro my_size, do: quote(do: size(16))",
                "$ROW.my_size()",
                "import $ROW\ndef f(x), do: <<x::my_size()>>",
                "my_size()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            Row(
                "form:bitstring-spec-macro-specs",
                "defmacro u8, do: quote(do: unsigned - size(8))",
                "$ROW.u8()",
                "import $ROW\ndef f(x), do: <<x::u8()-little>>",
                "u8()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            Row(
                "form:bitstring-spec-macro-again",
                "defmacro s8, do: quote(do: b8() - signed)\ndefmacro b8, do: quote(do: size(8))",
                "$ROW.s8()",
                "import $ROW\ndef f(x), do: <<x::s8()>>",
                "s8()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            // A spec written as a name is expanded as a call of it on every version.
            Row(
                "form:bitstring-spec-macro-bare-name",
                "defmacro s8, do: quote(do: b8 - signed)\ndefmacro b8, do: quote(do: size(8))",
                "$ROW.s8()",
                "import $ROW\ndef f(x), do: <<x::s8()>>",
                "s8()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            Row(
                "form:bitstring-spec-bare-name",
                "defmacro b8, do: quote(do: size(8))",
                "$ROW.b8()",
                "import $ROW\ndef f(x), do: <<x::b8>>",
                "b8",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),

            // `elixir_quote`'s run-time helpers
            macro(
                "quote:runtime-option",
                """
                defmacro m do
                  l = 7
                  quote line: l, do: node()
                end
                """,
            ),
            macro(
                "quote:runtime-option-invalid",
                """
                defmacro m do
                  l = :bad
                  quote line: l, do: node()
                end
                """,
            ),
            macro(
                "quote:validate",
                """
                defmacro m do
                  x = 1
                  quote do: unquote(x)
                end
                """,
            ),
            macro(
                "quote:dot",
                """
                defmacro m do
                  name = :max
                  quote do: Kernel.unquote(name)(1, 2)
                end
                """,
            ),
            macro(
                "quote:dot-alias",
                """
                defmacro m do
                  name = String
                  quote do: Kernel.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-atom",
                """
                defmacro m do
                  name = :node
                  quote do: Kernel.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-aliases",
                """
                defmacro m do
                  name = quote(do: Foo.Bar)
                  quote do: Kernel.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-no-parens",
                """
                defmacro m do
                  name = quote(do: foo)
                  quote do: %{foo: 1}.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-call",
                """
                defmacro m do
                  name = quote(do: reverse([1]))
                  quote do: :lists.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-invalid",
                """
                defmacro m do
                  name = 1
                  quote do: Kernel.unquote(name)
                end
                """,
            ),
            macro(
                "quote:dot-args",
                """
                defmacro m do
                  name = quote(do: max)
                  quote do: :erlang.unquote(name)(1, 2)
                end
                """,
            ),
            macro(
                "quote:dot-args-invalid",
                """
                defmacro m do
                  name = 1
                  quote do: Kernel.unquote(name)(1)
                end
                """,
            ),
            macro(
                "quote:splice",
                """
                defmacro m do
                  xs = [1, 2]
                  quote do: [0, unquote_splicing(xs), 3]
                end
                """,
            ),
            macro(
                "quote:splice-call",
                """
                defmacro m do
                  xs = [1, 2]
                  quote do: max(unquote_splicing(xs))
                end
                """,
            ),
            macro(
                "quote:splice-tail",
                """
                defmacro m do
                  xs = [1, 2]
                  quote do: [0, unquote_splicing(xs) | [3]]
                end
                """,
            ),
            macro(
                "quote:splice-empty-before-tail",
                """
                defmacro m do
                  xs = []
                  quote do: [unquote_splicing(xs) | [3]]
                end
                """,
            ),
            macro(
                "quote:splice-invalid",
                """
                defmacro m do
                  xs = 1
                  quote do: [unquote_splicing(xs)]
                end
                """,
            ),
            macro(
                "quote:splice-invalid-element",
                """
                defmacro m do
                  xs = [{1, 2, 3}]
                  quote do: [unquote_splicing(xs)]
                end
                """,
                legs = UNQUOTE_SHALLOW_VALIDATED::isSufficient,
            ),
            macro(
                "quote:unquote-invalid",
                """
                defmacro m do
                  x = {1, 2, 3}
                  quote do: f(unquote(x))
                end
                """,
                legs = UNQUOTE_SHALLOW_VALIDATED::isSufficient,
            ),
            macro(
                "quote:unquote-invalid-unknown-call",
                """
                @c Application.compile_env(:nope, :c, :g)
                defmacro m do
                  x = {@c, [], 1}
                  quote do: f(unquote(x))
                end
                """,
                legs = UNQUOTE_SHALLOW_VALIDATED::isSufficient,
            ),
            macro(
                "quote:annotate-def",
                """
                defmacro m do
                  name = :def
                  quote do: Kernel.unquote(name)(f(x), do: x)
                end
                """,
            ),
            macro(
                "quote:annotate-def-when",
                """
                defmacro m do
                  name = :def
                  quote do: Kernel.unquote(name)(f(x) when x, do: x)
                end
                """,
            ),
            macro(
                "quote:annotate-lexical",
                """
                defmacro m do
                  name = :import
                  Macro.escape(quote do: Kernel.unquote(name)(List))
                end
                """,
            ),

            // `Macro.escape/2`
            macro("escape:prune", "defmacro m, do: Macro.escape({:a, [line: 1], nil}, prune_metadata: true)"),
            macro("escape:pair", "defmacro m, do: Macro.escape({:a, 1})"),
            macro("escape:tuple", "defmacro m, do: Macro.escape({:a, 1, 2})"),
            macro("escape:bitstring", "defmacro m, do: Macro.escape(<<1::3>>)"),
            macro("escape:map-order", "defmacro m, do: Macro.escape(%{b: 1, a: 2, c: 3})", unordered = true),
            macro("escape:map-nested", "defmacro m, do: Macro.escape(%{a: %{b: [1]}})"),
            // `1` and `1.0` tie as keys, so the sort compares their values, one of them a binary whose bytes aren't known.
            macro(
                "escape:map-unknown-value",
                "defmacro m, do: Macro.escape(%{1 => inspect(1), 1.0 => :ok})",
                pins = DECLINED,
                unordered = true,
            ),
            // In the window, Elixir lists atom keys in the order the VM made them, and the port keeps term order.
            macro(
                "escape:map-vm-order",
                "defmacro m, do: Macro.escape(%{zz_vm_first: 1, aa_vm_second: 2})",
                legs = ESCAPED_MAP_IN_VM_ORDER::isSufficient,
                pins = { _, _ -> "{:%{}, [], [aa_vm_second: 2, zz_vm_first: 1]}" },
            ),
            // `__escape__/1` returns code the escape doesn't run.
            macro(
                "escape:struct-escape",
                """
                defstruct [:ast]

                def __escape__(%{ast: ast}), do: ast

                defmacro m, do: Macro.escape(%{__struct__: __MODULE__, ast: :escaped})
                """,
                pins = declinedFrom(REGEX_ESCAPED_IN_FIXED_FIELD_ORDER),
                unordered = true,
            ),
            macro("escape:struct", "defmacro m, do: Macro.escape(%URI{})", pins = buildsPartOf("Elixir.URI"), unordered = true),
            macro("escape:empty-list", "defmacro m, do: Macro.escape([])"),
            macro("escape:list-no-unquote", "defmacro m, do: Macro.escape([1, {:unquote, [], [:x]}])"),
            macro("escape:list", "defmacro m, do: Macro.escape([1, {:unquote, [], [:x]}], unquote: true)"),
            macro("escape:improper-list", "defmacro m, do: Macro.escape([1, 2 | 3])"),
            macro("escape:literal", """defmacro m, do: Macro.escape([1, 2.5, :a, "b"])"""),
            macro("escape:external", "defmacro m, do: Macro.escape(&Enum.map/2)"),
            macro("escape:closure", "defmacro m, do: Macro.escape(fn -> 1 end)"),

            // `elixir_dispatch`
            macro(
                "form:user-local",
                """
                defmacrop twice(x), do: quote(do: {unquote(x), unquote(x)})

                defmacro m, do: Macro.escape(twice(1))
                """,
            ),
            macro(
                "form:user-import",
                """
                import {row}.H

                defmacro m, do: Macro.escape(twice(1))
                """,
                helper = TWICE,
            ),
            macro(
                "form:user-remote",
                """
                require {row}.H

                defmacro m, do: Macro.escape({row}.H.twice(1))
                """,
                helper = TWICE,
            ),
            // The helper's output holds two `quote`s, which take its call's origin.
            macro(
                "form:quotes-sharing-an-origin",
                """
                require {row}.H

                defmacro m, do: {row}.H.pair()
                """,
                helper = PAIR,
            ),
            macro(
                "form:raise-in-macro",
                """defmacro m, do: raise(%ArgumentError{message: "no"})""",
                pins = buildsPartOf("Elixir.ArgumentError"),
            ),
            // `elixir_erl_pass:translate/3`'s `super`: the definition its `{super, {Kind, Name}}` names, a macro's
            // given `__CALLER__`.
            macro(
                "form:super-overridable",
                """
                defmacro m, do: Macro.escape({1, __CALLER__.module})
                defoverridable m: 0
                defmacro m, do: Macro.escape({super(), 2})
                """,
            ),
            macro(
                "form:super-overridable-function",
                """
                def f(x), do: x
                defoverridable f: 1
                def f(x), do: {super(x), 2}
                defmacro m, do: Macro.escape(f(1))
                """,
            ),
            macro(
                "form:super-capture",
                """
                def f(x), do: x
                defoverridable f: 1
                def f(x), do: {(&super/1).(x), 2}
                defmacro m, do: Macro.escape(f(1))
                """,
            ),
            macro(
                "form:super-capture-call",
                """
                def f(x), do: x
                defoverridable f: 1
                def f(x), do: {(&super(&1)).(x), 2}
                defmacro m, do: Macro.escape(f(1))
                """,
            ),
            macro(
                "form:super-capture-expression",
                """
                def f(x), do: x
                defoverridable f: 1
                def f(x), do: {(&super({&1})).(x), 2}
                defmacro m, do: Macro.escape(f(1))
                """,
            ),
            // `elixir_def:unpack_expanded/7`'s default arity calls the full one through `super`.
            macro("form:super-default", "defmacro m(x \\\\ 1), do: x"),
            // From 1.20 the store gives a default arity's head `context: :elixir_def`; the head as written has none.
            macro("form:default-arity-context", "defmacro m, do: {:def, [], [quote(do: g(x, y \\\\ 1)), [do: 1]]}"),
            macro(
                "form:super-default-function",
                """
                def f(x, y \\ 2), do: {x, y}
                defmacro m, do: Macro.escape(f(1))
                """,
            ),
            // Before 1.14 a default's own variables take the default arity's first versions, so `y` is `a`.
            macro(
                "form:super-default-shared-version",
                """
                def f(a, b \\ (y = 1; y + 1)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            // A `case` clause matches the shared version, as Erlang's does; a fun head and a generator bind afresh.
            macro(
                "form:super-default-shared-version-case",
                """
                def f(a, b \\ (case 7 do y -> y end)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-fn",
                """
                def f(a, b \\ :lists.map(fn y -> y end, [1, 2])), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-for",
                """
                def f(a, b \\ (for y <- [1, 2], do: y)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-for-bitstring",
                """
                def f(a, b \\ (for <<y <- <<1, 2>> >>, do: y)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-for-reduce",
                """
                def f(a, b \\ (for _ <- [1, 2], reduce: 0 do y -> y + 1 end)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            // The clause a bitstring generator skips through binds afresh too, and a variable repeated in a fresh
            // pattern matches what the pattern itself bound.
            macro(
                "form:super-default-shared-version-for-bitstring-skip",
                """
                def f(a, b \\ (for <<y, 0 <- <<1, 1, 2, 0>> >>, do: y)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-fn-repeated",
                """
                def f(a, b \\ :lists.map(fn {y, y} -> :same; _ -> :diff end, [{1, 1}, {1, 2}])), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-for-repeated",
                """
                def f(a, b \\ (for {y, y} <- [{1, 1}, {5, 5}, {1, 2}], do: y)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            // A `rescue` variable is bound by a `=` that heads the clause's body, a lone variable `else` is the last
            // clause of the `case`, and before 1.13 `with y <- e` is `y = e`, so a clash raises as each of those does.
            macro(
                "form:super-default-shared-version-rescue",
                """
                def f(a, b \\ (try do raise "x" rescue y -> y.message end)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-with-else",
                """
                def f(a, b \\ (with :x <- 1 do 0 else y -> y end)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            macro(
                "form:super-default-shared-version-with-variable",
                """
                def f(a, b \\ (with y <- 1, do: y)), do: {a, b}
                defmacro m, do: Macro.escape(f(5))
                """,
            ),
            // A macro's argument is marked `stop_generated` where an import or `Macro.expand_once/2` calls it, not a
            // remote call.
            Row(
                "quote:stop-generated",
                STOP_GENERATED,
                "$ROW.m(f())",
                "import $ROW\nm(f())",
                "m(f())",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            // `Macro.expand_once/2` gives back a node it can't expand as it was given, its mark kept.
            Row(
                "quote:stop-generated-expanded",
                """
                defmacro m(x) do
                  e = Macro.expand_once(x, __CALLER__)

                  if e == x and Keyword.get(elem(e, 1), :stop_generated, false) do
                    quote(do: def(a, do: 1))
                  else
                    quote(do: def(b, do: 1))
                  end
                end
                """.trimIndent(),
                "$ROW.m(f())",
                "import $ROW\nm(f())",
                "m(f())",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            Row(
                "quote:stop-generated-remote",
                STOP_GENERATED,
                "$ROW.m(f())",
                "require $ROW\n$ROW.m(f())",
                "$ROW.m(f())",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),

            // The natives: `erlang`
            macro("pure:append", "defmacro m, do: :erlang.++([1], [2])"),
            macro("pure:append-improper", "defmacro m, do: :erlang.++([1 | 2], [3])"),
            macro("pure:subtract-exact", "defmacro m, do: :erlang.--([1, 1.0], [1])"),
            macro(
                "pure:eq-int-float",
                """defmacro m, do: [:erlang.==(1, 1.0), :erlang."=:="(1, 1.0), :erlang."/="(1, 2), :erlang."=/="(1, 1.0)]""",
            ),
            macro(
                "pure:eq-nested",
                """defmacro m, do: [:erlang.==({1, [2]}, {1, [2.0]}), :erlang."=:="({1, [2]}, {1, [2.0]})]""",
            ),
            macro(
                "pure:compare-term-order",
                """
                defmacro m do
                  [
                    :erlang.<(1, :a),
                    :erlang.<(:a, {1}),
                    :erlang.<({1}, %{}),
                    :erlang.<(%{}, []),
                    :erlang.<([], [1]),
                    :erlang.<([1], "a"),
                    :erlang.<(1, 1.0),
                    :erlang.>=(1.0, 1),
                    :erlang.>({2}, {1, 1}),
                    :erlang."=<"(:b, :a)
                  ]
                end
                """,
            ),
            macro("pure:bool", "defmacro m, do: [:erlang.not(true), :erlang.and(true, false), :erlang.or(false, true)]"),
            macro("pure:bool-badarg", "defmacro m, do: :erlang.and(1, true)"),
            macro(
                "pure:is",
                """
                defmacro m do
                  [
                    :erlang.is_atom(nil),
                    :erlang.is_binary("a"),
                    :erlang.is_integer(1.0),
                    :erlang.is_number(1.0),
                    :erlang.is_tuple({}),
                    :erlang.is_map(%{}),
                    :erlang.is_boolean(nil)
                  ]
                end
                """,
            ),
            macro("pure:is-list-charlist", "defmacro m, do: [:erlang.is_list([97, 98]), :erlang.is_list([1 | 2])]"),
            macro(
                "pure:is-function-2",
                "defmacro m, do: [:erlang.is_function(&Enum.map/2, 2), :erlang.is_function(&Enum.map/2, 1)]",
            ),
            macro(
                "pure:is-function-arity-past-a-long",
                "defmacro m, do: :erlang.is_function(&Enum.map/2, 18_446_744_073_709_551_618)",
            ),
            macro(
                "pure:element",
                "defmacro m, do: [:erlang.element(1, {:a}), :erlang.tuple_size({1, 2}), Macro.escape(:erlang.setelement(1, {:a, :b}, :c))]",
            ),
            macro("pure:element-badarg", "defmacro m, do: :erlang.element(3, {1, 2})"),
            macro("pure:hd-tl", "defmacro m, do: [:erlang.hd([1, 2]), :erlang.tl([1, 2]), :erlang.length([1, 2])]"),
            macro("pure:tl-improper", "defmacro m, do: :erlang.tl([1 | 2])"),
            macro("pure:length-improper", "defmacro m, do: :erlang.length([1 | 2])"),
            macro(
                "pure:map",
                "defmacro m, do: [:erlang.map_size(%{a: 1}), :erlang.map_get(:a, %{a: 1}), :erlang.is_map_key(:b, %{a: 1})]",
            ),
            macro("pure:badmap", "defmacro m, do: :erlang.map_get(:a, 1)"),
            macro("pure:badkey", "defmacro m, do: :erlang.map_get(:b, %{a: 1})"),
            macro(
                "pure:arith",
                "defmacro m, do: [:erlang.rem(7, 2), :erlang.div(7, 2), :erlang.-(1, 3), :erlang.-(2), :erlang.+(2), :erlang.abs(:erlang.-(3))]",
            ),
            macro("pure:arith-float", "defmacro m, do: [:erlang./(4, 2), :erlang.+(1, 2.0), :erlang.*(2, 1.5)]"),
            macro("pure:badarith", "defmacro m, do: :erlang.+(1, :a)"),
            macro("pure:badarith-division", "defmacro m, do: :erlang.div(1, 0)"),
            // `/` converts each integer to a float, which raises for one past the float range.
            macro("pure:badarith-float-conversion", "defmacro m, do: :erlang./(1, 0x1${"0".repeat(275)})"),
            macro(
                "pure:atom-binary",
                """
                defmacro m do
                  [
                    :erlang.atom_to_binary(:a, :utf8),
                    :erlang.binary_to_atom("a", :utf8),
                    :erlang.binary_to_existing_atom("a", :utf8)
                  ]
                end
                """,
            ),
            macro("pure:binary-to-atom-invalid", "defmacro m, do: :erlang.binary_to_atom(1, :utf8)"),
            macro(
                "pure:atom-binary-encoding",
                """
                defmacro m do
                  [
                    :erlang.atom_to_binary(:"é", :latin1),
                    :erlang.binary_to_atom("\\xE9", :latin1),
                    :erlang.atom_to_binary(:"é", :unicode),
                    try do
                      :erlang.atom_to_binary(:a, :foo)
                    rescue
                      ArgumentError -> :badarg
                    end
                  ]
                end
                """,
            ),
            // `erts_unicode_list_to_buf`: the 256th element is `system_limit` before it is read, and a tail before it is
            // `badarg`.
            macro("native:list-to-atom-ok", "defmacro m, do: :erlang.list_to_atom(${charlist("aé😀")})"),
            macro("native:list-to-atom-255", "defmacro m, do: :erlang.list_to_atom(:lists.duplicate(255, ?a))"),
            macro("native:list-to-atom-256", "defmacro m, do: :erlang.list_to_atom(:lists.duplicate(256, ?a))"),
            macro("native:list-to-atom-256-not-int", "defmacro m, do: :erlang.list_to_atom(:lists.duplicate(255, ?a) ++ [:x])"),
            macro("native:list-to-atom-255-improper", "defmacro m, do: :erlang.list_to_atom(:lists.duplicate(255, ?a) ++ :x)"),
            macro("native:list-to-atom-not-int", "defmacro m, do: :erlang.list_to_atom([?a, 1.0])"),
            macro("native:list-to-atom-surrogate", "defmacro m, do: :erlang.list_to_atom([0xD800])"),
            macro("native:list-to-atom-past-unicode", "defmacro m, do: :erlang.list_to_atom([0x110000])"),
            // OTP 24.3.4.6's emulator never returns from a negative.
            macro("native:list-to-atom-negative", "defmacro m, do: :erlang.list_to_atom([-1])", legs = { it.otp!! >= OTP_25 }),
            macro("native:list-to-atom-improper", "defmacro m, do: :erlang.list_to_atom([?a | :b])"),
            macro("native:list-to-atom-not-a-list", "defmacro m, do: :erlang.list_to_atom(:a)"),
            macro("native:list-to-float-ok", "defmacro m, do: :erlang.list_to_float(${charlist("-2.5e-3")})"),
            macro("native:list-to-float-comma", "defmacro m, do: :erlang.list_to_float(${charlist("1,5")})"),
            macro("native:list-to-float-nul", "defmacro m, do: :erlang.list_to_float([?1, ?., ?0, 0, ?x])"),
            macro("native:list-to-float-no-fraction", "defmacro m, do: :erlang.list_to_float(${charlist("1.")})"),
            macro("native:list-to-float-no-whole", "defmacro m, do: :erlang.list_to_float(${charlist(".5")})"),
            macro("native:list-to-float-no-point", "defmacro m, do: :erlang.list_to_float(${charlist("1e5")})"),
            macro("native:list-to-float-huge", "defmacro m, do: :erlang.list_to_float(${charlist("1.0e400")})"),
            macro("native:list-to-float-not-byte", "defmacro m, do: :erlang.list_to_float([?1, ?., 256])"),
            macro("native:list-to-float-improper", "defmacro m, do: :erlang.list_to_float([?1, ?., ?0 | :x])"),
            macro("native:list-to-integer-ok", "defmacro m, do: :erlang.list_to_integer(${charlist("+0012")})"),
            macro("native:list-to-integer-negative", "defmacro m, do: :erlang.list_to_integer(${charlist("-12")})"),
            macro("native:list-to-integer-trailing", "defmacro m, do: :erlang.list_to_integer(${charlist("12x")})"),
            macro("native:list-to-integer-nul", "defmacro m, do: :erlang.list_to_integer([?1, 0])"),
            macro("native:list-to-integer-sign-only", "defmacro m, do: :erlang.list_to_integer(${charlist("-")})"),
            macro("native:list-to-integer-empty", "defmacro m, do: :erlang.list_to_integer([])"),
            macro("native:list-to-integer-atom", "defmacro m, do: :erlang.list_to_integer(:a)"),
            macro("native:list-to-integer-improper", "defmacro m, do: :erlang.list_to_integer([?1 | ?2])"),
            macro("native:list-to-integer-unicode-digit", "defmacro m, do: :erlang.list_to_integer([0x0661])"),
            macro(
                "native:list-to-integer-base",
                "defmacro m, do: [:erlang.list_to_integer(${charlist("ff")}, 16), :erlang.list_to_integer(${charlist("FF")}, 16), " +
                    ":erlang.list_to_integer(${charlist("z")}, 36), :erlang.list_to_integer(${charlist("101")}, 2)]",
            ),
            macro("native:list-to-integer-past-base", "defmacro m, do: :erlang.list_to_integer(${charlist("12")}, 2)"),
            macro("native:list-to-integer-base-37", "defmacro m, do: :erlang.list_to_integer(${charlist("1")}, 37)"),
            macro("native:list-to-integer-base-1", "defmacro m, do: :erlang.list_to_integer(${charlist("1")}, 1)"),
            // ERTS reads the low byte of each element up to a small integer's digits, and past them the list as iodata.
            macro(
                "native:list-to-integer-low-byte",
                "defmacro m, do: [:erlang.list_to_integer([0x131]), :erlang.list_to_integer([0x130, 0x132, ?3]), :erlang.list_to_integer([-207])]",
            ),
            macro(
                "native:list-to-integer-binary-tail",
                "defmacro m, do: :erlang.list_to_integer(:lists.duplicate(23, ?1) ++ \"23\")",
                pins = DECLINED_BEFORE_4_MBIT,
            ),
            macro(
                "native:list-to-integer-late-past-a-byte",
                "defmacro m, do: :erlang.list_to_integer(:lists.duplicate(23, ?1) ++ [0x131])",
                pins = DECLINED_BEFORE_4_MBIT,
            ),
            macro(
                "native:list-to-integer-system-limit",
                "defmacro m, do: :erlang.list_to_integer(:lists.duplicate(820_000, ?z), 36)",
                legs = INTEGERS_UP_TO_4_MBIT::isSufficient,
            ),
            macro(
                "native:binary-to-integer-system-limit",
                "defmacro m, do: :erlang.binary_to_integer(:binary.copy(\"1\", 1_300_000))",
                legs = INTEGERS_UP_TO_4_MBIT::isSufficient,
            ),
            macro(
                "native:binary-to-integer-long-not-digits",
                "defmacro m, do: :erlang.binary_to_integer(:binary.copy(\"!\", 1_300_000))",
                pins = DECLINED_BEFORE_4_MBIT,
            ),
            macro("native:binary-to-integer-inner-sign", "defmacro m, do: :erlang.binary_to_integer(\"${"1".repeat(10)}+${"1".repeat(49)}\")", pins = DECLINED),
            // `re` gives a value not known for arguments of the types it takes, as no regex is matched, and declines on others.
            macro("native:re-compile-unknown", "defmacro m, do: (_ = :re.compile(\"a+\", []); :ok)"),
            macro("native:re-compile-iolist", "defmacro m, do: (_ = :re.compile([?a, \"+\" | \"b\"], [:caseless]); :ok)"),
            macro("native:re-compile-unicode-charlist", "defmacro m, do: (_ = :re.compile(${charlist("é😀")}, [:unicode]); :ok)"),
            macro("native:re-compile-not-iodata", "defmacro m, do: :re.compile(:a, [])", pins = DECLINED),
            macro("native:re-compile-not-byte", "defmacro m, do: :re.compile(${charlist("😀")}, [])", pins = DECLINED),
            macro("native:re-compile-options-not-a-list", "defmacro m, do: :re.compile(\"a\", :caseless)"),
            macro("native:re-run-unknown", "defmacro m, do: ({:ok, re} = :re.compile(\"a+\", []); _ = :re.run(\"baa\", re, []); :ok)"),
            macro("native:re-run-text-pattern", "defmacro m, do: (_ = :re.run([\"b\", ?a], \"a+\"); :ok)"),
            macro("native:re-run-charlist", "defmacro m, do: (_ = :re.run(${charlist("aé😀")}, \"é\", [:unicode]); :ok)"),
            macro("native:re-run-not-iodata", "defmacro m, do: :re.run(:a, \"a\", [])", pins = DECLINED),
            macro("native:re-run-past-a-byte", "defmacro m, do: :re.run([256], \"a\", [])", pins = DECLINED),
            macro("native:re-run-not-utf8", "defmacro m, do: :re.run([<<255>>], \"a\", [:unicode])", pins = DECLINED),
            macro("native:re-run-pattern-not-utf8", "defmacro m, do: :re.run(\"a\", <<255>>, [:unicode])", pins = DECLINED),
            // A binary pattern of any bytes compiles or gives an error tuple, as in `re:compile/2`.
            macro("native:re-run-binary-pattern-not-utf8-reported", "defmacro m, do: (_ = :re.run(\"a\", <<255>>, [:unicode, :report_errors]); :ok)"),
            // So does a binary pattern whose bytes aren't known.
            macro("native:re-run-binary-pattern-not-known", "defmacro m, do: (_ = :re.run(\"a\", inspect(1), [:report_errors]); :ok)"),
            macro("native:re-run-binary-pattern-not-known-unicode", "defmacro m, do: (_ = :re.run(\"a\", inspect(1), [:unicode, :report_errors]); :ok)"),
            macro("native:re-compile-binary-not-known", "defmacro m, do: (_ = :re.compile(inspect(1), []); :ok)"),
            macro("native:re-compile-binary-not-known-unicode", "defmacro m, do: (_ = :re.compile(inspect(1), [:unicode]); :ok)"),
            macro("native:re-run-iolist-pattern-not-utf8-reported", "defmacro m, do: :re.run(\"a\", [<<255>>], [:unicode, :report_errors])", pins = DECLINED),
            macro("native:re-compile-not-utf8", "defmacro m, do: :re.compile([<<255>>], [:unicode])", pins = DECLINED),
            macro("native:re-run-exported-pattern", "defmacro m, do: :re.run(\"baa\", {:re_exported_pattern, \"h\", \"b\", \"o\", []}, [])", pins = DECLINED),
            macro("native:re-run-not-a-pattern", "defmacro m, do: :re.run(\"a\", {:other, 0, 0, 0, \"x\"}, [])", pins = DECLINED),
            macro("native:re-run-options-not-a-list", "defmacro m, do: :re.run(\"a\", \"a\", :global)"),
            macro("native:re-run-options-improper", "defmacro m, do: :re.run(\"a\", \"a\", [:global | :bogus])"),
            // Options that aren't a list, or a tail that isn't `[]`, raise `badarg` whatever value not known they hold, as does
            // an option that is a binary.
            macro("native:re-run-options-tuple-not-known", "defmacro m, do: :re.run(\"a\", \"a\", {if(inspect(1) == \"1\", do: :global, else: :bogus)})"),
            macro("native:re-run-options-tail-holds-not-known", "defmacro m, do: :re.run(\"a\", \"a\", [:global | {if(inspect(1) == \"1\", do: :a, else: :b)}])"),
            macro("native:re-run-options-tail-binary-not-known", "defmacro m, do: :re.run(\"a\", \"a\", [:global | inspect(1)])"),
            macro("native:re-run-option-binary-not-known", "defmacro m, do: :re.run(\"a\", \"a\", [inspect(1)])"),
            // `build_capture` refuses a capture spec whose values it can't read once the pattern compiles.
            macro("native:re-run-capture-values", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, :bogus}])"),
            macro("native:re-run-capture-negative", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, [-1]}])"),
            macro("native:re-run-capture-nil", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, [[]]}])"),
            macro("native:re-run-capture-improper", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, [0 | 1]}])"),
            macro("native:re-run-capture-names", "defmacro m, do: (_ = :re.run(\"a\", \"(?<n>a)\", [{:capture, [0, :n, \"n\", [?n]], :list}]); :ok)"),
            // It reads the last capture spec given, wherever an earlier one is the same.
            macro("native:re-run-capture-repeated-last", "defmacro m, do: (_ = :re.run(\"a\", \"a\", [{:capture, :all}, {:capture, :bogus}, {:capture, :all}]); :ok)"),
            macro("native:re-run-capture-repeated-bad", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, :bogus}, {:capture, :all}, {:capture, :bogus}])"),
            // A text pattern given `report_errors` may not compile. A type `re` doesn't read gives a value not known, unless it
            // raised: `global`, `unicode` and the arguments' types say which spec's type is read and whether it raises.
            macro("native:re-run-capture-reported", "defmacro m, do: (_ = :re.run(\"a\", \"(\", [:report_errors, {:capture, :bogus}]); :ok)"),
            macro("native:re-run-capture-type", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, :all, :bogus}])", pins = DECLINED),
            macro("native:re-run-capture-global-type", "defmacro m, do: (_ = :re.run(\"a\", \"b\", [:global, {:capture, :all, :bogus}]); :ok)"),
            macro(
                "native:re-run-capture-global-earlier-type",
                "defmacro m, do: (try do _ = :re.run(\"a\", \"a\", [:global, {:capture, :all, :bogus}, {:capture, :all}]); :ok rescue _ -> :raised end)",
                pins = raisesInElixir(":ok"),
            ),
            macro("native:re-run-capture-unicode-text-type", "defmacro m, do: (_ = :re.run(~c\"a\", \"a\", [:unicode, {:capture, :all, :bogus}]); :ok)"),
            // `parse_options` reads only its options; `re:compile/2` takes no exec option, and `re:run/3` no `export`.
            macro("native:re-compile-unread-option", "defmacro m, do: :re.compile(\"a\", [:bogus])"),
            macro("native:re-run-unread-option", "defmacro m, do: :re.run(\"a\", \"a\", [:bogus])"),
            macro("native:re-compile-unread-newline", "defmacro m, do: :re.compile(\"a\", [{:newline, :bogus}])"),
            macro("native:re-run-negative-offset", "defmacro m, do: :re.run(\"a\", \"a\", [{:offset, -1}])"),
            macro("native:re-compile-exec-option", "defmacro m, do: :re.compile(\"a\", [:global])"),
            macro("native:re-compile-capture-option", "defmacro m, do: :re.compile(\"a\", [{:capture, :all}])"),
            // `parse_options` reads an option by its key and arity, and refuses a run-only one in `re:compile/2` whatever its
            // value, so a value not known leaves it refused; a value it reads may still refuse the option.
            macro("native:re-compile-capture-option-not-known", "defmacro m, do: :re.compile(\"a\", [{:capture, if(inspect(1) == \"1\", do: :all, else: :first)}])"),
            macro("native:re-compile-offset-option-not-known", "defmacro m, do: :re.compile(\"a\", [{:offset, if(inspect(1) == \"1\", do: 0, else: 1)}])"),
            macro("native:re-compile-unread-option-not-known", "defmacro m, do: :re.compile(\"a\", [{:bogus, if(inspect(1) == \"1\", do: 1, else: 2)}])"),
            macro("native:re-run-unread-option-not-known", "defmacro m, do: :re.run(\"a\", \"a\", [{:bogus, if(inspect(1) == \"1\", do: 1, else: 2)}])"),
            macro("native:re-run-capture-arity-not-known", "defmacro m, do: :re.run(\"a\", \"a\", [{:capture, :all, :list, if(inspect(1) == \"1\", do: 1, else: 2)}])"),
            macro("native:re-compile-newline-not-known", "defmacro m, do: (_ = :re.compile(\"a\", [{:newline, if(inspect(1) == \"1\", do: :lf, else: :cr)}]); :ok)"),
            macro("native:re-compile-option-key-not-known", "defmacro m, do: (_ = :re.compile(\"a\", [{if(inspect(1) == \"1\", do: :newline, else: :bogus), :lf}]); :ok)"),
            macro("native:re-run-export", "defmacro m, do: :re.run(\"a\", \"a\", [:export])"),
            macro("native:re-compile-export", "defmacro m, do: (_ = :re.compile(\"a\", [:export]); :ok)"),
            macro("native:re-compile-newline-nul", "defmacro m, do: (_ = :re.compile(\"a\", [{:newline, :nul}]); :ok)"),
            macro(
                "native:re-compile-either-options",
                "defmacro m, do: (_ = :re.compile(\"a\", [:anchored, :bsr_unicode, {:newline, :lf}, :caseless]); :ok)",
            ),
            macro(
                "native:re-run-exec-options",
                "defmacro m, do: (_ = :re.run(\"a\", \"a\", [:global, {:capture, :all, :binary}, {:offset, 0}, :notempty]); :ok)",
            ),
            // An option `parse_options` doesn't read, or one the call refuses whatever the others are, raises beside one
            // not known.
            macro(
                "native:re-compile-option-not-known-then-unread",
                "defmacro m, do: :re.compile(\"a\", [if(inspect(1) == \"1\", do: :caseless, else: :bogus), :global])",
            ),
            macro(
                "native:re-run-option-not-known-then-unread",
                "defmacro m, do: :re.run(\"a\", \"a\", [if(inspect(1) == \"1\", do: :global, else: :bogus), :bogus])",
            ),
            macro(
                "native:re-run-option-not-known-then-export",
                "defmacro m, do: :re.run(\"a\", \"a\", [if(inspect(1) == \"1\", do: :global, else: :bogus), :export])",
            ),
            macro(
                "native:re-run-compiled-option-not-known-then-caseless",
                "defmacro m, do: :re.run(\"a\", {:re_pattern, 0, 0, 0, \"x\"}, [if(inspect(1) == \"1\", do: :global, else: :bogus), :caseless])",
            ),
            macro(
                "native:re-compile-option-not-known",
                "defmacro m, do: (_ = :re.compile(\"a\", [if(inspect(1) == \"1\", do: :caseless, else: :bogus)]); :ok)",
            ),
            // A compiled pattern given an option that compiles one raises `badarg`, as ERTS checks options before the pattern.
            macro("native:re-run-compiled-unicode", "defmacro m, do: :re.run(\"a\", {:re_pattern, 0, 0, 0, \"x\"}, [:unicode])"),
            macro("native:re-run-compiled-caseless", "defmacro m, do: :re.run(\"a\", {:re_pattern, 0, 0, 0, \"x\"}, [:caseless])"),
            // A text pattern may not compile, which raises `badarg` unless `report_errors` makes it an error tuple.
            macro("native:re-run-text-pattern-in-try", "defmacro m, do: (try do: (_ = :re.run(\"a\", \"(\"); :ok), rescue: (_ -> :raised))", pins = raisesInElixir(":ok")),
            macro("native:re-run-text-pattern-in-try-2", "defmacro m, do: (try do: (_ = :re.run(\"a\", \"(\", []); :ok), rescue: (_ -> :raised))", pins = raisesInElixir(":ok")),
            // `report_errors` makes a pattern that doesn't compile an error tuple, but an offset inside a character still raises.
            macro(
                "native:re-run-offset-in-a-character-reported-in-try",
                "defmacro m, do: (try do: (_ = :re.run(\"é\", \"a\", [:unicode, {:offset, 1}, :report_errors]); :ok), rescue: (_ -> :raised))",
                pins = raisesInElixir(":ok"),
            ),
            // A character split between two binaries of iodata is one character, as ERTS joins them first.
            macro("native:re-run-split-character", "defmacro m, do: (_ = :re.run([<<0xC3>>, <<0xA9>>], \"é\", [:unicode]); :ok)"),
            macro("native:re-compile-split-character", "defmacro m, do: (_ = :re.compile([<<0xC3>>, <<0xA9>>], [:unicode]); :ok)"),
            macro("native:re-version", "defmacro m, do: (_ = :re.version(); :ok)"),
            macro("native:system-info-endian", "defmacro m, do: (_ = :erlang.system_info(:endian); :ok)"),
            macro("native:system-info-otp-release", "defmacro m, do: (_ = :erlang.system_info(:otp_release); :ok)"),
            macro("native:system-info-other", "defmacro m, do: :erlang.system_info(:wordsize)", pins = DECLINED),
            macro("native:system-get-env-not-a-binary", "defmacro m, do: System.get_env(:x)"),
            // `re:import/1` arrives in OTP 28.1 (`erlang/otp@efd5ef0c6c`); before, it is `undef`.
            macro(
                "native:re-import-unknown",
                "defmacro m, do: ({:ok, re} = :re.compile(\"a+\", [:export]); _ = :re.import(re); :ok)",
                legs = RE_IMPORTS_EXPORTED_PATTERNS::isSufficient,
            ),
            macro("native:re-import-wrong-shape", "defmacro m, do: :re.import({:re_pattern, 0, 0, 0, \"x\"})", pins = DECLINED),
            erl("erl:fixture-literals", "$ERL.literals()"),
            erl("erl:fixture-operators", "$ERL.operators(7, 2)"),
            erl("erl:fixture-matches", "$ERL.matches({1, 2})"),
            erl("erl:fixture-block", "$ERL.block(1)"),
            erl("erl:fixture-lists", "$ERL.lists([1, 2, 3])"),
            erl("erl:fixture-binaries", "$ERL.binaries(3)"),
            erl("erl:fixture-comprehensions", "$ERL.comprehensions([1, 2, 3])"),
            erl("erl:fixture-binary-generator-skips", "$ERL.binary_generator_skips(<<8, 2, 1, 8, 1, 0, 8, 2, 1, 8, 3, 0>>)"),
            erl("erl:fixture-tuples", "$ERL.tuples({1, 2})"),
            erl("erl:fixture-maps", "$ERL.maps(:k)", unordered = true),
            erl("erl:fixture-records", "$ERL.records(1)"),
            erl("erl:fixture-record-pattern", "{$ERL.record_pattern({:point, 1, 2}), $ERL.record_pattern(:x)}"),
            erl("erl:fixture-if-binds", "{$ERL.if_binds(1), $ERL.if_binds(-1), $ERL.if_binds(0)}"),
            erl("erl:fixture-case-binds", "{$ERL.case_binds({:a, 1}), $ERL.case_binds(:b)}"),
            erl("erl:fixture-receive-binds", "$ERL.receive_binds(1)"),
            erl("erl:fixture-receive-after", "$ERL.receive_after(1)"),
            erl("erl:fixture-funs", "$ERL.funs(3)"),
            erl("erl:fixture-named-fun", "$ERL.named_fun(5)"),
            erl("erl:fixture-try-of", "{$ERL.try_of({:a, 1}), $ERL.try_of(:b)}"),
            erl("erl:fixture-try-catch", "$ERL.try_catch(:a)"),
            erl("erl:fixture-catches", "$ERL.catches(:a)"),
            erl("erl:fixture-guards", "{$ERL.guards(1), $ERL.guards(:a), $ERL.guards([1, 2]), $ERL.guards(-1)}"),
            erl("erl:fixture-bif-locals", "$ERL.bif_locals([1, 2])"),
            erl("erl:fixture-imported", "$ERL.imported([1, 2])"),
            erl("erl:fixture-calls-internal", "$ERL.calls_internal(2)"),
            // Erlang raises where a construct Elixir's way would give a value: a failed `if`, a filter that isn't a
            // boolean, a record operation on another term.
            erl("erl:fixture-if-fails", "{$ERL.if_fails(0), $ERL.if_fails(1)}"),
            erl("erl:fixture-filters", "$ERL.filters([true, :a, {1}])"),
            erl("erl:fixture-bad-records", "{$ERL.bad_records({:other, 1, 2}), $ERL.bad_records({:point, 1, 2})}"),
            // A `fun`'s head, a named `fun`'s name and a generator's pattern bind afresh a variable bound outside them.
            erl("erl:fixture-shadows", "$ERL.shadows(3)"),
            erl("erl:fixture-pinned", "{$ERL.pinned(1, 1), $ERL.pinned(1, 2)}"),
            erl(
                "erl:fixture-is-record-body",
                "{$ERL.is_record_body({:point, 1, 2}), $ERL.is_record_body({:point, 1}), $ERL.is_record_body({:other, 1, 2}), $ERL.is_record_body(:a)}",
            ),
            erl(
                "erl:fixture-is-record-guard",
                "{$ERL.is_record_guard({:point, 1, 2}), $ERL.is_record_guard({:point, 1}), $ERL.is_record_guard({:other, 1, 2}), $ERL.is_record_guard(:a)}",
            ),
            erl(
                "erl:fixture-record-field-guard",
                "{$ERL.record_guard({:point, 1, 2}), $ERL.record_guard({:point, 0, 2}), $ERL.record_guard({:other, 1, 2}), $ERL.record_guard(:a)}",
            ),
            // Erlang's old type tests, such as `integer/1`, are its `is_` tests in a guard.
            erl(
                "erl:fixture-old-type-tests",
                "{$ERL.old_type_tests(1), $ERL.old_type_tests({:point, 1, 2}), $ERL.old_type_tests(:a), $ERL.old_type_tests([1]), $ERL.old_type_tests(1.5)}",
            ),
            // A record field read under a boolean operator is checked before that operand alone: `orelse` may not reach
            // it, and under `not` the guard fails where it isn't of its record.
            erl(
                "erl:fixture-guard-operands",
                "{$ERL.guard_operands(:undefined), $ERL.guard_operands({:point, 1, 2}), $ERL.guard_operands({:point, 0, 2}), $ERL.guard_operands(:a)}",
            ),
            erl("erl:fixture-guard-not", "{$ERL.guard_not({:point, 1, 2}), $ERL.guard_not({:point, 2, 2}), $ERL.guard_not(:a)}"),
            // `try ... of` raises `try_clause` with the body's value, whatever the `of` clauses read of the body's variables.
            erl("erl:fixture-try-clause", "{$ERL.try_clause(0), $ERL.try_clause(5)}"),
            // A generator over a term of the wrong type raises `bad_generator`, where Elixir's `for` would enumerate a map.
            erl("erl:fixture-bad-generators", "$ERL.bad_generators(%{a: 1})"),
            erl("erl:fixture-improper-generator", "$ERL.improper_generator(2)", pins = DECLINED),
            // A variable a `case` subject or a match's right side binds inside is the one the arms or the pattern read.
            erl("erl:fixture-case-subject-binds", "{$ERL.case_subject_binds(1), $ERL.case_subject_binds(2)}"),
            erl("erl:fixture-match-binds", "$ERL.match_binds(1)"),
            erl("erl:fixture-record-info", "$ERL.record_info_of()"),
            erl("erl:fixture-dynamic-calls", "$ERL.dynamic_calls(:lists, :sort)"),
            erl("erl:fixture-folded", "{$ERL.folded(-1), $ERL.folded(4), $ERL.folded(0)}"),
            erl("erl:fixture-typed-record", "$ERL.typed(:b)"),
            // A function ending in a call of a NIF stub runs to it, so its own checks raise.
            erl("erl:fixture-wrapper", "$ERL.wrapper(:a)"),
            // A variable the left operand of `andalso`, or a filter, binds is the one the operands and qualifiers after it read.
            erl("erl:fixture-andalso-binds", "{$ERL.andalso_binds(1), $ERL.andalso_binds(2)}"),
            erl("erl:fixture-filter-binds", "$ERL.filter_binds([1, 2])"),
            // A sibling binding a name an earlier one's `case` binds compares the two, whichever runs first.
            erl("erl:fixture-siblings-rebind", "{$ERL.siblings_rebind(1), $ERL.siblings_rebind(2)}"),
            // An `after` timeout that binds has no rule.
            erl("erl:fixture-after-binds", "$ERL.after_binds(1)", pins = DECLINED),
            // From OTP 25 a fun or comprehension in a later sibling binds afresh a name an earlier sibling binds, where OTP 24
            // compares the two (`erlang/otp@9006ea80b8`): it has no rule.
            erl("erl:fixture-fun-rebinds-case", "$ERL.fun_rebinds_case(1)", pins = DECLINED),
            erl("erl:fixture-fun-rebinds-match", "$ERL.fun_rebinds_match()", pins = DECLINED),
            erl("erl:fixture-fun-rebinds-filter", "$ERL.fun_rebinds_filter()", pins = DECLINED),
            erl("erl:fixture-fun-rebinds-operator", "$ERL.fun_rebinds_operator(1)", pins = DECLINED),
            // A map update with no fields raises `{badmap, M}`, or fails its guard, where `M` isn't a map.
            erl("erl:fixture-empty-update", "$ERL.empty_update(1)"),
            erl("erl:fixture-empty-update-guard", "{$ERL.empty_update_guard(1), $ERL.empty_update_guard(%{})}"),
            // A name a generator's expression binds is its own, and a later qualifier or the template binds it afresh, but
            // a `bc` whose first qualifier is a generator runs its expression before the `bc`, so a later match, in the
            // `bc` or after it, compares.
            erl("erl:fixture-generator-binds", "$ERL.generator_binds()"),
            erl("erl:fixture-generator-binds-template", "$ERL.generator_binds_template()"),
            erl("erl:fixture-generator-binds-filter", "$ERL.generator_binds_filter()"),
            erl("erl:fixture-generator-binds-bc", "$ERL.generator_binds_bc()"),
            erl("erl:fixture-generator-binds-bc-after", "$ERL.generator_binds_bc_after()"),
            erl("erl:fixture-generator-binds-bc-sibling", "$ERL.generator_binds_bc_sibling()"),
            erl("erl:fixture-generator-binds-bc-nested", "$ERL.generator_binds_bc_nested()"),
            erl("erl:fixture-generator-binds-bc-second", "$ERL.generator_binds_bc_second()"),
            erl("erl:fixture-generator-binds-bc-filter-first", "$ERL.generator_binds_bc_filter_first()"),
            // An `of` pattern reads what the body binds, as a map key and as a size.
            erl("erl:fixture-try-of-reads-body-key", "$ERL.try_of_reads_body_key()"),
            erl("erl:fixture-try-of-reads-body-size", "$ERL.try_of_reads_body_size()"),
            // A named fun's parameter named as the fun matches its argument against the fun, and a guard reads the fun, which
            // no rule gives.
            erl("erl:fixture-named-fun-parameter", "$ERL.named_fun_parameter()", pins = DECLINED),
            erl("erl:fixture-named-fun-guard", "$ERL.named_fun_guard()", pins = DECLINED),
            erl(
                "erl:special-names",
                "{$ERL.ok(), apply($ERL, :__aliases__, []), apply($ERL, :__block__, [1]), apply($ERL, :{}, [2])}",
                file = "special_names.erl",
            ),
            erlMc("erl:fixture-map-comprehensions", "$ERL.map_comprehensions(%{1 => 1, 2 => 2, 3 => 3})", unordered = true),
            erlMc("erl:fixture-map-binary-generator-skips", "$ERL.binary_generator_skips(<<8, 2, 1, 8, 1, 0, 8, 2, 1, 8, 3, 0>>)", unordered = true),
            // A map generator over a term that is neither a map nor an iterator raises `bad_generator`.
            erlMc("erl:fixture-map-generators", "$ERL.map_generators(:a)"),
            // A map generator over an iterator declines: no native reads one.
            erlMc("erl:fixture-map-iterator", "$ERL.map_iterator(%{a: 1})", pins = DECLINED),
            // A map comprehension's template runs its key first, and from OTP 29 its value.
            erlMc("erl:fixture-mc-template-binds", "$ERL.template_binds(1)"),
            erlMc("erl:fixture-mc-template-raises", "$ERL.template_raises()"),
            erlMc("erl:fixture-mc-generator-binds", "$ERL.generator_binds()"),
            macro("erl:orddict-from-list-empty", "defmacro m, do: :orddict.from_list([])"),
            macro("erl:orddict-from-list-unsorted", "defmacro m, do: :orddict.from_list(b: 2, a: 1, b: 3, c: 0)"),
            macro("erl:orddict-from-list-sorted", "defmacro m, do: :orddict.from_list(a: 1, b: 2)"),
            tokenizes4(
                "erl:tokenize4-identifiers",
                """
                "foo(1, :b)",
                "Foo.Bar.baz!",
                "@attr 1\n# comment\nfoo",
                "a.1"
                """,
            ),
            tokenizes4("erl:tokenize4-unicode-identifiers", "\"é_ü = 名前\"", pins = declinedFrom(IS_INTEGER_RANGE_GUARD)),
            tokenizes4(
                "erl:tokenize4-literals",
                """
                ":\"quoted atom\" :+ :foo?",
                "1_000 0x1F 0b101 0o17 1.5e-3 ?a ?\\n",
                "%{a: 1, \"b\" => 2}",
                "[a: 1, \"b c\": 2]",
                "<<1::8, x::binary>>"
                """,
            ),
            tokenizes4(
                "erl:tokenize4-strings",
                """
                "\"a \#{b} c\"",
                "'chars \#{x}'",
                "\"\"\"\n  heredoc \#{x}\n  \"\"\"",
                "~H\"<p>{@x}</p>\"",
                "~w(a b)a ~r/x+/i"
                """,
            ),
            tokenizes4(
                "erl:tokenize4-operators",
                """
                "x |> f() && y || !z",
                "a <> b ++ c -- d",
                "fn x when x > 0 -> x end",
                "&(&1 + 1)",
                "a..b//2",
                "if a do\n  b\nelse\n  c\nend"
                """,
            ),
            tokenizes4("erl:tokenize4-error-unterminated-string", """"\"unterminated""""),
            tokenizes4("erl:tokenize4-error-missing-terminator", """"foo(""""),
            tokenizes4("erl:tokenize4-error-unexpected-terminator", """")""""),
            tokenizes4("erl:tokenize4-error-number-then-letter", """"1a""""),
            tokenizes4("erl:tokenize4-error-heredoc-on-its-line", """"\"\"\"x""""),
            tokenizes4("erl:tokenize4-error-sigil-name", """"~1""""),
            tokenizes4("erl:tokenize4-error-unexpected-character", """"\u0000""""),
            tokenizes4("erl:tokenize4-error-invalid-escape", """"\"\\x\"""""),
            tokenizes4("erl:tokenize4-error-mixed-script", """"аb"""", pins = declinedFrom(IS_INTEGER_RANGE_GUARD)),
            tokenizes4("erl:tokenize4-error-bidirectional", """"# \u202E""""),
            tokenizes4("erl:tokenize4-error-unterminated-charlist", """"x = 'a\n""""),
            // `elixir:string_to_quoted/5` keeps the parser's warnings in the process dictionary, `erlang:put/2`, which no
            // native answers; a text the tokenizer rejects never reaches it.
            macro("erl:string-to-quoted-call", "defmacro m, do: Macro.escape(Code.string_to_quoted(\"foo(1, bar)\"))", pins = DECLINED),
            macro("erl:string-to-quoted-error", "defmacro m, do: Macro.escape(Code.string_to_quoted(\"foo(\"))"),
            macro("erl:string-to-quoted-do", "defmacro m, do: Macro.escape(Code.string_to_quoted(\"if a do\\n  b\\nend\"))", pins = DECLINED),
            expoParses(
                "erl:expo-parse-singular",
                $$"[{:msgid, 1}, {:str_lines, 1, [\"hello\"]}, {:msgstr, 2}, {:str_lines, 2, [\"hola\"]}, {:\"$end\", 3}]",
            ),
            expoParses(
                "erl:expo-parse-plural",
                "[{:msgid, 1}, {:str_lines, 1, [\"one\"]}, {:msgid_plural, 2}, {:str_lines, 2, [\"many\"]}, {:msgstr, 3}, " +
                    "{:plural_form, 3, 0}, {:str_lines, 3, [\"uno\"]}, {:msgstr, 4}, {:plural_form, 4, 1}, " +
                    $$"{:str_lines, 4, [\"muchos\"]}, {:\"$end\", 5}]",
            ),
            expoParses(
                "erl:expo-parse-context-and-comments",
                "[{:comment, 1, \"# translator\"}, {:comment, 2, \"#. extracted\"}, {:comment, 3, \"#: lib/a.ex:1\"}, " +
                    "{:comment, 4, \"#, fuzzy\"}, {:msgctxt, 5}, {:str_lines, 5, [\"ctx\"]}, {:msgid, 6}, " +
                    $$"{:str_lines, 6, [\"a\", \"b\"]}, {:msgstr, 8}, {:str_lines, 8, [\"c\"]}, {:\"$end\", 9}]",
            ),
            expoParses(
                "erl:expo-parse-error",
                $$"[{:msgid, 1}, {:str_lines, 1, [\"a\"]}, {:msgid, 2}, {:str_lines, 2, [\"b\"]}, {:\"$end\", 3}]",
                // The parser's error message reads `erl_features`' state, `persistent_term:get/2`, a stub; OTP 25 adds
                // `erl_features` (`erlang/otp@55b51892b9`).
                pins = { _, level -> OPAQUE.takeIf { level.otp!! >= OTP_25 } },
            ),
            macro(
                "pure:type-tests",
                """
                defmacro m do
                  [
                    :erlang.xor(true, false),
                    :erlang.is_bitstring(<<1::1>>),
                    :erlang.is_float(1.0),
                    :erlang.is_pid(1),
                    :erlang.binary_to_existing_atom("true"),
                    :erlang.byte_size(<<1, 2::4>>),
                    :erlang.bit_size(<<1, 2::4>>)
                  ]
                end
                """,
            ),
            macro("form:exit", "defmacro m, do: :erlang.exit(:x)", pins = DECLINED),
            macro("pure:raise-badarg", "defmacro m, do: [:erlang.raise(:foo, :a, []), :erlang.raise(:error, :a, :bad)]"),
            // `raise_3` takes `{Fun, Args}` and `{M, F, A}` frames, and never reads a frame's arity or arguments.
            macro(
                "pure:raise-frames",
                """
                defmacro m do
                  try do
                    :erlang.raise(:error, :x, [{:m, :f, 1}, {:m, :f, :any, []}, {&List.first/1, [[1]]}])
                  rescue
                    e in ErlangError -> e.original
                  end
                end
                """,
            ),
            macro("pure:raise-bad-location", "defmacro m, do: :erlang.raise(:error, :x, [{:m, :f, 1, :nowhere}])"),
            // `raise_3` stores a `{Fun, Args}` or `{M, F, A}` frame with an empty location, and the first 8 frames.
            macro(
                "pure:raise-short-frames",
                """
                defmacro m do
                  frames = [{:m, :f, 1} | for(arity <- [1, 2, 3, 4, 5, 6, 7, 8], do: {:m, :g, arity, []})]

                  short =
                    try do
                      :erlang.raise(:error, :x, frames)
                    rescue
                      _ -> Macro.escape(__STACKTRACE__)
                    end

                  fun =
                    try do
                      :erlang.raise(:error, :x, [{&List.first/1, [[1]]}])
                    rescue
                      _ -> :erlang.tuple_size(:erlang.hd(__STACKTRACE__))
                    end

                  [short, fun]
                end
                """,
            ),
            // A `fn`'s `function_clause` frame names a function the evaluator doesn't know.
            macro(
                "pure:raise-unknown-frame",
                """
                defmacro m do
                  f = fn :a -> 1 end

                  try do
                    f.(:b)
                  rescue
                    e -> :erlang.raise(:error, e, __STACKTRACE__)
                  end
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "pure:tuple-list",
                "defmacro m, do: [:erlang.tuple_to_list({1, 2}), Macro.escape(:erlang.list_to_tuple([1, 2, 3]))]",
            ),
            macro("pure:list-to-tuple-improper", "defmacro m, do: :erlang.list_to_tuple([1 | 2])"),
            macro(
                "pure:function-exported",
                "defmacro m, do: [:erlang.function_exported(Enum, :map, 2), :erlang.function_exported(Enum, :nope, 0)]",
            ),
            // The VM reads an arity by its low 32 bits, and one past a small integer is no arity.
            macro("pure:function-exported-arity-past-an-int", "defmacro m, do: :erlang.function_exported(Enum, :map, 4_294_967_298)"),
            macro(
                "pure:function-exported-arity-past-a-small-integer",
                "defmacro m, do: :erlang.function_exported(Enum, :map, 576_460_752_303_423_490)",
            ),
            // A macro is exported as `MACRO-<name>`, taking the caller first.
            macro(
                "pure:function-exported-macro",
                """
                defmacro m do
                  [
                    :erlang.function_exported({row}.H, :"MACRO-h", 1),
                    :erlang.function_exported({row}.H, :h, 0),
                    :erlang.function_exported(Kernel, :"MACRO-if", 2)
                  ]
                end
                """,
                helper = DEFINES_A_MACRO,
            ),
            // Which the evaluator doesn't run.
            macro(
                "pure:remote-macro-function",
                """defmacro m, do: :erlang.apply({row}.H, :"MACRO-h", [__CALLER__])""",
                pins = DECLINED,
                helper = DEFINES_A_MACRO,
            ),
            macro(
                "pure:apply",
                "defmacro m, do: [:erlang.apply(Keyword, :get, [[a: 1], :a]), :erlang.apply(fn x -> [x] end, [1])]",
            ),
            macro("pure:apply-badarity", "defmacro m, do: :erlang.apply(fn -> 1 end, [1])"),

            // The natives: `lists`
            macro("pure:reverse", "defmacro m, do: [:lists.reverse([1, 2]), :lists.reverse([1], [2])]"),
            macro("pure:reverse-improper", "defmacro m, do: :lists.reverse([1 | 2])"),
            macro(
                "pure:member",
                "defmacro m, do: [:lists.member(1, [1.0]), :lists.member(1, [1]), :lists.keymember(:a, 1, [{:a, 1}])]",
            ),
            macro("pure:keyfind-int-float", "defmacro m, do: :lists.keyfind(1, 1, [{1.0, :a}])"),
            macro("pure:keydelete", "defmacro m, do: :lists.keydelete(:a, 1, [{:a, 1}, {:b, 2}])"),
            macro("pure:keydelete-badarg", "defmacro m, do: :lists.keydelete(:a, 0, [])"),
            macro("pure:keyfind-position-past-an-int", "defmacro m, do: :lists.keyfind(:a, 4_294_967_297, [{:a, 1}])"),
            macro(
                "pure:keyfind-position-past-a-small-integer",
                "defmacro m, do: :lists.keyfind(:a, 576_460_752_303_423_488, [{:a, 1}])",
            ),
            macro("pure:keydelete-position-past-an-int", "defmacro m, do: :lists.keydelete(:a, 4_294_967_297, [{:a, 1}])"),
            macro(
                "pure:keydelete-position-past-a-long",
                "defmacro m, do: :lists.keydelete(:a, 18_446_744_073_709_551_617, [{:a, 1}])",
            ),
            // From source, an attribute the walk can't read is a value the evaluator doesn't know, which no native takes
            // for a known value of another type.
            macro(
                "pure:keyfind-unknown-element",
                """
                @x (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:a, :first} after 0 -> {:a, :first} end)
                defmacro m, do: :lists.keyfind(:a, 1, [@x, {:a, :fallback}])
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:keydelete-unknown-element",
                """
                @x (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:a, :first} after 0 -> {:a, :first} end)
                defmacro m, do: :erlang.length(:lists.keydelete(:a, 1, [@x, {:b, 1}]))
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro("native:keytake", "defmacro m, do: Macro.escape(:lists.keytake(:b, 1, [{:a, 1}, {:b, 2}, {:b, 3}]))"),
            macro("native:keytake-none", "defmacro m, do: :lists.keytake(:c, 1, [{:a, 1}])"),
            macro("native:keytake-empty", "defmacro m, do: :lists.keytake(:c, 1, [])"),
            macro("native:keytake-int-float", "defmacro m, do: Macro.escape(:lists.keytake(1, 1, [{1.0, :a}]))"),
            macro(
                "native:keytake-skips-non-tuples-and-short-tuples",
                "defmacro m, do: Macro.escape(:lists.keytake(:a, 2, [:a, {:a}, {:x, :a}]))",
            ),
            macro("native:keytake-improper-tail-after-match", "defmacro m, do: Macro.escape(:lists.keytake(:a, 1, [{:a, 1} | :t]))"),
            macro("native:keytake-improper-tail", "defmacro m, do: :lists.keytake(:a, 1, [{:b, 1} | :t])"),
            macro("native:keytake-zero", "defmacro m, do: :lists.keytake(:a, 0, [{:a, 1}])"),
            macro("native:keytake-not-an-integer", "defmacro m, do: :lists.keytake(:a, 1.0, [{:a, 1}])"),
            macro("native:keytake-not-a-list", "defmacro m, do: :lists.keytake(:a, 1, :l)"),
            macro("native:keytake-position-past-an-int", "defmacro m, do: :lists.keytake(:a, 4_294_967_297, [{:a, 1}])"),
            macro(
                "native:keytake-elixir",
                "defmacro m, do: Macro.escape([List.keytake([a: 1, b: 2], :b, 0), Keyword.pop_first([a: 1, a: 2], :a)])",
            ),
            macro(
                "native:keytake-unknown-element",
                """
                @x (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:a, :first} after 0 -> {:a, :first} end)
                defmacro m, do: Macro.escape(:lists.keytake(:a, 1, [@x, {:a, :fallback}]))
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:range-member-unknown",
                """
                @x (:erlang.send(:erlang.self(), :decline); receive do :decline -> 2 after 0 -> 2 end)
                defmacro m, do: Enum.member?(1..3, @x)
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:keyword-merge-unknown-pair",
                """
                @x (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:a, 1} after 0 -> {:a, 1} end)
                defmacro m, do: Keyword.merge([@x], b: 2)
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:keyword-merge-unknown-key",
                """
                @k (:erlang.send(:erlang.self(), :decline); receive do :decline -> :a after 0 -> :a end)
                defmacro m, do: Keyword.merge([{@k, 1}], b: 2)
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:escape-generated-unknown",
                """
                @g (:erlang.send(:erlang.self(), :decline); receive do :decline -> true after 0 -> true end)
                defmacro m, do: Macro.escape({:f, [], []}, generated: @g)
                """,
                pins = { source, level -> DECLINED_FROM_SOURCE(source, level)?.takeIf { MACRO_ESCAPE_MARKS_GENERATED.isSufficient(level) } },
            ),
            macro(
                "pure:escape-generated-unknown-list",
                """
                @g (:erlang.send(:erlang.self(), :decline); receive do :decline -> true after 0 -> true end)
                defmacro m, do: Macro.escape([1, 2], generated: @g)
                """,
            ),
            // An element the evaluator can't produce may be a `{:generated, _, _}` that `Keyword.get/3` raises on; the
            // debug info holds the attribute's value.
            macro(
                "pure:escape-unknown-option-element",
                """
                @u (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:x, 1} after 0 -> {:x, 1} end)
                defmacro m, do: Macro.escape([1, 2], [{:unquote, false}, {:prune_metadata, false}, @u])
                """,
                pins = { source, level -> OPAQUE.takeIf { source == Source.SOURCE && MACRO_ESCAPE_MARKS_GENERATED.isSufficient(level) } },
            ),
            macro(
                "pure:escape-generated-triple",
                """
                defmacro m, do: Macro.escape([1, 2], [{:unquote, false}, {:prune_metadata, false}, {:generated, 1, 2}])
                """,
            ),
            macro(
                "pure:escape-improper-options",
                """
                defmacro m, do: Macro.escape([1, 2], [{:unquote, false}, {:prune_metadata, false} | :x])
                """,
            ),
            macro(
                "pure:env-in-match-unknown-struct",
                """
                @s (:erlang.send(:erlang.self(), :decline); receive do :decline -> Macro.Env after 0 -> Macro.Env end)
                defmacro m, do: Macro.Env.in_match?(%{__struct__: @s, context: :match})
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:dot-unknown-name",
                """
                @n $RECV_B
                defmacro m do
                  x = {@n, [], nil}
                  Macro.escape(quote(do: :lists.unquote(x)))
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:access-unknown-struct",
                """
                @s (:erlang.send(:erlang.self(), :decline); receive do :decline -> {row}.S after 0 -> {row}.S end)
                defmacro m, do: %{__struct__: @s, a: 2}[:a]
                """,
                pins = DECLINED_FROM_SOURCE,
                helper = FETCHES,
            ),
            // A list whose tail isn't known may be proper.
            macro(
                "pure:length-unknown-tail",
                """
                @t (:erlang.send(:erlang.self(), :decline); receive do :decline -> [2] after 0 -> [2] end)
                defmacro m do
                  try do
                    length([1 | @t])
                  rescue
                    ArgumentError -> :bad
                  end
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "pure:match-unknown-tail",
                """
                @t (:erlang.send(:erlang.self(), :decline); receive do :decline -> [2] after 0 -> [2] end)
                defmacro m do
                  case [1 | @t] do
                    [_, b] -> b
                    _ -> :other
                  end
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            // A segment whose value or size isn't known may raise.
            macro(
                "form:bitstring-unknown-segment",
                """
                @v (:erlang.send(:erlang.self(), :decline); receive do :decline -> :bad after 0 -> :bad end)
                defmacro m do
                  v = @v
                  _ = <<v::8>>
                  :ok
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "form:bitstring-unknown-size",
                """
                @s (:erlang.send(:erlang.self(), :decline); receive do :decline -> :bad after 0 -> :bad end)
                defmacro m do
                  s = @s
                  _ = <<1::size(s)>>
                  :ok
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            // `String.Chars` has no implementation for a tuple, so a string of one raises.
            macro(
                "pure:to-string-unknown",
                """
                defmacro m do
                  w = :erlang.hd([{:a}])
                  _ = "#{w}"
                  :ok
                end
                """,
            ),
            macro("pure:append-lists", "defmacro m, do: [:lists.append([[1], [2]]), :lists.append([1], [2])]"),
            macro("pure:append-last-improper", "defmacro m, do: Macro.escape(:lists.append([[1], 2]))"),
            macro("pure:flatten-charlist", "defmacro m, do: :lists.flatten([[97], [98, [99]]])"),
            macro(
                "pure:lists-higher-order",
                """
                defmacro m do
                  [
                    :lists.map(fn x -> [x] end, [1, 2]),
                    :lists.filter(fn x -> :erlang.>(x, 1) end, [1, 2]),
                    :lists.foldl(fn x, acc -> [x | acc] end, [], [1, 2]),
                    Macro.escape(:lists.mapfoldl(fn x, acc -> {[x], :erlang.+(acc, x)} end, 0, [1, 2]))
                  ]
                end
                """,
            ),
            macro("pure:filter-bad-filter", "defmacro m, do: :lists.filter(fn _ -> 1 end, [1])"),
            macro(
                "pure:filter-improper",
                """
                defmacro m do
                  for keep <- [:x, true] do
                    try do
                      :lists.filter(fn _ -> keep end, [1 | 2])
                    rescue
                      e in ErlangError -> e.original
                    end
                  end
                end
                """,
            ),
            macro(
                "pure:maps-update",
                """
                defmacro m do
                  [
                    Macro.escape(:maps.update(:a, 2, %{a: 1})),
                    try do
                      :maps.update(:b, 2, %{a: 1})
                    rescue
                      e in KeyError -> e.key
                    end
                  ]
                end
                """,
            ),
            macro("pure:mapfoldl-badmatch", "defmacro m, do: :lists.mapfoldl(fn x, _ -> x end, 0, [1])", pins = LISTS_ERROR_BELOW_OTP_25),
            macro("pure:mapfoldl-not-list", "defmacro m, do: :lists.mapfoldl(fn x, a -> {x, a} end, 0, :x)", pins = LISTS_ERROR_BELOW_OTP_25),
            macro("pure:lists-not-fun", "defmacro m, do: :lists.map(:x, [1])", pins = LISTS_ERROR_BELOW_OTP_25),
            macro("pure:foreach", "defmacro m, do: :lists.foreach(fn x -> x end, [1, 2])"),
            // Each iteration's definitions read the attribute as it is in that iteration.
            macro(
                "body:for-attribute-per-iteration",
                """
                for x <- [1, 2] do
                  @v x
                  defmacro unquote(:"m#{x}")(), do: @v
                  def unquote(:"f#{x}")(), do: @v
                end

                defmacro m, do: [m1(), m2(), f1()]
                """,
            ),
            macro("pure:foreach-not-a-fun", "defmacro m, do: :lists.foreach(:x, [1])", pins = LISTS_ERROR_BELOW_OTP_25),
            macro(
                "pure:lists-function-clause",
                """
                defmacro m do
                  try do
                    :lists.map(fn x -> x end, [1 | 2])
                  rescue
                    e in FunctionClauseError -> Macro.escape({e.module, e.function, e.arity})
                  end
                end
                """,
                pins = LISTS_ERROR_BELOW_OTP_25,
            ),
            macro(
                "pure:all",
                "defmacro m, do: [:lists.all(fn x -> :erlang.is_atom(x) end, [:a, :b]), :lists.all(fn x -> :erlang.is_atom(x) end, [:a, 1])]",
            ),
            macro("pure:all-case-clause", "defmacro m, do: :lists.all(fn _ -> 1 end, [1])", pins = LISTS_ERROR_BELOW_OTP_25),
            // Ascending and descending runs.
            macro(
                "pure:sort",
                """
                defmacro m do
                  for l <- [[], [5], [4, 1, 3, 2], [:a, 4, 3, :b, 9], [1, 1, 0], [3, 1, 2, 1, 5, 4, 0, 2, 7, 6],
                            [9, 8, 7, 1, 2, 3, 6, 5, 4, 4], [{:g, 2}, {:f, 1}, {:f, 0}]] do
                    :lists.sort(l)
                  end
                end
                """,
            ),
            // Elements that compare equal, which keep their order.
            macro(
                "pure:sort-equal",
                """
                defmacro m do
                  for l <- [[1.0, 1], [1, 1.0], [1, 1.0, 1, 0], [3, 1, 2, 1.0, 5, 4, 0, 2.0, 7, 6], [9, 8, 7, 1, 2, 3, 6, 5, 4.0, 4]] do
                    :lists.sort(l)
                  end
                end
                """,
                pins = SORT_BEFORE_ITS_STABILITY_FIX,
            ),
            // An improper tail raises in the helper that meets it, with the runs split so far.
            macro(
                "pure:sort-improper",
                """
                defmacro m do
                  for l <- [:x, [{:a, 1} | :x], [1, 2 | :x], [2, 1 | :x], [1, 1 | :x], [1, 1, 1 | :x], [1, 3, 2 | :x],
                            [3, 1, 2 | :x], [1, 2, 3, 0, 5 | :x], [5, 4, 3, 6, 1 | :x], [1, 2, 0, 3, 1.0 | :x]] do
                    try do
                      :lists.sort(l)
                    rescue
                      e in FunctionClauseError -> Macro.escape({e.module, e.function, e.arity, e.args})
                    end
                  end
                end
                """,
                pins = SORT_BEFORE_ITS_STABILITY_FIX,
            ),

            // The natives: `maps`
            macro(
                "pure:maps",
                """
                defmacro m do
                  [
                    :maps.get(:a, %{a: 1}),
                    :maps.get(:b, %{a: 1}, :d),
                    Macro.escape(:maps.find(:a, %{a: 1})),
                    :maps.find(:b, %{a: 1}),
                    :maps.is_key(:a, %{a: 1}),
                    Macro.escape(:maps.put(:b, 2, %{a: 1})),
                    Macro.escape(:maps.merge(%{a: 1}, %{a: 2, b: 3})),
                    Macro.escape(:maps.from_list([b: 1, a: 2])),
                    Macro.escape(:maps.to_list(%{2 => :b, 1 => :a}))
                  ]
                end
                """,
                unordered = true,
            ),
            macro(
                "pure:maps-to-list-atom-keys",
                "defmacro m, do: :maps.to_list(%{b: 1, a: 2})",
                legs = { !MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) },
            ),
            // Elixir's order is the atoms' index in the VM, so only the set is compared.
            macro(
                "pure:maps-to-list-atom-keys-sorted",
                "defmacro m, do: :lists.sort(:maps.to_list(%{b: 1, a: 2}))",
                legs = { MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) },
            ),
            macro("pure:maps-badmap", "defmacro m, do: :maps.get(:a, 1)"),
            macro("pure:maps-badkey", "defmacro m, do: :maps.get(:b, %{a: 1})"),
            macro("pure:maps-from-list-badarg", "defmacro m, do: :maps.from_list([1])"),
            macro("native:maps-take", "defmacro m, do: Macro.escape(:maps.take(:a, %{a: 1, b: 2}))"),
            macro("native:maps-take-missing", "defmacro m, do: :maps.take(:c, %{a: 1})"),
            // A key is taken where it is exactly equal, so `1.0` misses `1`.
            macro("native:maps-take-exact", "defmacro m, do: :maps.take(1.0, %{1 => :x})"),
            macro("native:maps-take-badmap", "defmacro m, do: :maps.take(:a, :b)"),
            macro(
                "native:maps-take-elixir",
                "defmacro m, do: Macro.escape([Map.pop(%{a: 1}, :a), Map.pop(%{a: 1}, :b, 0), Map.pop!(%{a: 1}, :a)])",
            ),

            // The natives: `counters`
            macro(
                "native:counters",
                """
                defmacro m do
                  c = :counters.new(2, [])
                  :counters.add(c, 1, 5)
                  :counters.put(c, 2, 7)

                  [:counters.add(c, 2, -10), :counters.get(c, 1), :counters.get(c, 2)]
                end
                """,
            ),
            macro(
                "native:counters-options",
                """
                defmacro m do
                  a = :counters.new(1, [:atomics])
                  w = :counters.new(1, [:write_concurrency])
                  :counters.add(a, 1, 1)
                  :counters.put(w, 1, 2)

                  [:counters.get(a, 1), :counters.get(w, 1), elem(a, 0), elem(w, 0)]
                end
                """,
            ),
            // Signed 64 bits, wrapping, and an increment may be any 64 bits, signed or not.
            macro(
                "native:counters-wrap",
                """
                defmacro m do
                  c = :counters.new(2, [])
                  :counters.put(c, 1, 9_223_372_036_854_775_807)
                  :counters.add(c, 1, 1)
                  :counters.add(c, 2, 18_446_744_073_709_551_615)

                  [:counters.get(c, 1), :counters.get(c, 2)]
                end
                """,
            ),
            macro("native:counters-new-size-zero", caught(":counters.new(0, [])")),
            macro("native:counters-new-size-negative", caught(":counters.new(-1, [])")),
            macro("native:counters-new-size-float", caught(":counters.new(1.0, [])")),
            macro("native:counters-new-system-limit", caught(":counters.new(18_446_744_073_709_551_616, [])")),
            // The options are read before the size.
            macro("native:counters-new-badopt-first", caught(":counters.new(0, [:x])")),
            macro("native:counters-new-two-options", caught(":counters.new(1, [:atomics, :write_concurrency])")),
            macro("native:counters-new-options-not-a-list", caught(":counters.new(1, :atomics)")),
            // An array the evaluator won't hold.
            macro("native:counters-new-large", "defmacro m, do: :counters.get(:counters.new(2_000_000, []), 1)", pins = DECLINED),
            // The run keeps every array it made, so it holds no more cells in all than it would in one.
            macro(
                "native:counters-new-past-the-runs-cells",
                "defmacro m, do: (_ = :counters.new(600_000, []); :counters.get(:counters.new(600_000, []), 1))",
                pins = DECLINED,
            ),
            macro("native:counters-new-within-the-runs-cells", "defmacro m, do: (_ = :counters.new(500_000, []); :counters.get(:counters.new(500_000, []), 1))"),
            macro("native:counters-get-index-zero", caught(":counters.get(:counters.new(1, []), 0)")),
            macro("native:counters-get-index-past-size", caught(":counters.get(:counters.new(1, []), 2)")),
            macro("native:counters-get-index-not-an-integer", caught(":counters.get(:counters.new(1, []), :a)")),
            macro("native:counters-get-not-a-counter", caught(":counters.get(:a, 1)")),
            macro("native:counters-get-tag-not-a-ref", caught(":counters.get({:atomics, :a}, 1)")),
            macro(
                "native:counters-get-kind-mismatch",
                caught("r = elem(:counters.new(1, [:atomics]), 1); :counters.get({:write_concurrency, r}, 1)"),
            ),
            macro("native:counters-get-ref-not-made", "defmacro m, do: :counters.get({:atomics, make_ref()}, 1)", pins = DECLINED),
            macro("native:counters-put-past-64-bits", caught(":counters.put(:counters.new(1, []), 1, 9_223_372_036_854_775_808)")),
            macro("native:counters-add-past-64-bits", caught(":counters.add(:counters.new(1, []), 1, 18_446_744_073_709_551_616)")),
            macro("native:counters-add-below-64-bits", caught(":counters.add(:counters.new(1, []), 1, -9_223_372_036_854_775_809)")),
            macro("native:counters-add-not-an-integer", caught(":counters.add(:counters.new(1, []), 1, 1.0)")),
            macro("native:counters-put-index-past-size", caught(":counters.put(:counters.new(1, []), 2, 0)")),
            // The raise carries `error_info`, which a `rescue` hands `erl_erts_errors:format_error/2`, which isn't run, from
            // `RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO`.
            macro(
                "native:counters-error-info",
                """
                def top(f) do
                  try do
                    f.()
                  catch
                    :error, _ ->
                      [{module, function, args, location} | _] = __STACKTRACE__
                      {module, function, args, :lists.keyfind(:error_info, 1, location)}
                  end
                end

                defmacro m do
                  Macro.escape([
                    top(fn -> :counters.new(0, []) end),
                    top(fn -> :counters.new(1, [:x]) end),
                    top(fn -> :counters.put(:a, 1, 0) end)
                  ])
                end
                """,
            ),
            macro(
                "native:counters-badarg-message",
                "defmacro m, do: (try do :counters.get(:counters.new(1, []), 0) rescue e -> Exception.message(e) end)",
                pins = declinedFrom(RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO),
            ),
            macro("native:counters-sub", "defmacro m, do: (c = :counters.new(1, []); :counters.sub(c, 1, 1); :counters.get(c, 1))", pins = DECLINED),
            // Code that may not run neither reads a cell nor keeps what it writes.
            macro(
                "native:counters-arm-one",
                "defmacro m, do: (c = :counters.new(1, []); if(:erlang.whereis(:init), do: :counters.add(c, 1, 1)); :counters.get(c, 1))",
                pins = DECLINED,
            ),
            macro(
                "native:counters-arm-both",
                """
                defmacro m do
                  c = :counters.new(1, [])
                  if :erlang.whereis(:init), do: :counters.add(c, 1, 1), else: :counters.add(c, 1, 1)
                  :counters.get(c, 1)
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "native:counters-arm-read",
                "defmacro m, do: (c = :counters.new(1, []); if(:erlang.whereis(:init), do: :counters.get(c, 1), else: 0))",
                pins = DECLINED,
            ),
            macro(
                "native:counters-outside-arms",
                "defmacro m, do: (c = :counters.new(1, []); _ = if(:erlang.whereis(:init), do: :a, else: :b); :counters.add(c, 1, 1); :counters.get(c, 1))",
            ),
            macro(
                "native:counters-put-after-arm",
                "defmacro m, do: (c = :counters.new(1, []); if(:erlang.whereis(:init), do: :counters.add(c, 1, 1)); :counters.put(c, 1, 7); :counters.get(c, 1))",
            ),
            macro(
                "native:counters-add-after-arm",
                "defmacro m, do: (c = :counters.new(1, []); if(:erlang.whereis(:init), do: :counters.add(c, 1, 1)); :counters.add(c, 1, 7); :counters.get(c, 1))",
                pins = DECLINED,
            ),
            macro(
                "native:counters-past-raise",
                """
                defmacro m do
                  c = :counters.new(1, [])

                  try do
                    if :erlang.whereis(:init), do: raise("x")
                    :counters.add(c, 1, 1)
                  rescue
                    RuntimeError -> :ok
                  end

                  :counters.get(c, 1)
                end
                """,
                pins = raisesInElixir("1"),
            ),
            // A pass reading a cell an earlier pass wrote.
            macro(
                "native:counters-for-over-unknown",
                """
                defmacro m do
                  c = :counters.new(2, [])

                  for _ <- if(:erlang.whereis(:init), do: [1, 2], else: []) do
                    if :counters.get(c, 1) > 0, do: :counters.add(c, 2, 1)
                    :counters.add(c, 1, 1)
                  end

                  :counters.get(c, 2)
                end
                """,
                pins = DECLINED,
            ),
            // A write given a value not known declines, having made what it may write unknown.
            macro(
                "native:counters-add-unknown",
                "defmacro m, do: (c = :counters.new(1, []); _ = :counters.add(c, 1, if(:erlang.whereis(:init), do: 1, else: 2)); :counters.get(c, 1))",
                pins = DECLINED,
            ),
            macro(
                "native:counters-add-unknown-index",
                "defmacro m, do: (c = :counters.new(2, []); :counters.put(c, 2, 5); _ = :counters.add(c, if(:erlang.whereis(:init), do: 2, else: 1), 1); :counters.get(c, 2))",
                pins = DECLINED,
            ),
            macro(
                "native:counters-add-unknown-ref",
                """
                defmacro m do
                  a = :counters.new(1, [])
                  b = :counters.new(1, [])
                  :counters.put(b, 1, 5)
                  _ = :counters.add(if(:erlang.whereis(:init), do: b, else: a), 1, 1)
                  :counters.get(b, 1)
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "native:counters-get-unknown-index",
                "defmacro m, do: (c = :counters.new(1, []); :counters.put(c, 1, 3); :counters.get(c, if(:erlang.whereis(:init), do: 1, else: 2)))",
                pins = DECLINED,
            ),

            // The natives: `term_to_binary/1`
            macro(
                "native:term-to-binary",
                """
                defmacro m do
                  :erlang.term_to_binary([
                    0, 255, 256, -1, 2_147_483_647, 2_147_483_648, -2_147_483_648, -2_147_483_649,
                    18_446_744_073_709_551_616, -18_446_744_073_709_551_616, 1.5, -2.0e300,
                    "", "ab", [], [?a, ?b], [1, 256], [1 | 2], [[]], {}, {1, {2}},
                    %{}, %{2 => :b, 1 => "a"}, %{1.0 => 1, 1 => 2}, %{:a => 1, 1 => 2}
                  ])
                end
                """,
            ),
            // Latin-1 before OTP 26 where every character fits, else UTF-8: short, and over 255 bytes.
            macro(
                "native:term-to-binary-atoms",
                "defmacro m, do: :erlang.term_to_binary([:ok, true, :\"é\", :\"日本\", :erlang.binary_to_atom(\"${"é".repeat(200)}\", :utf8), :erlang.binary_to_atom(\"${"日".repeat(100)}\", :utf8)])",
            ),
            // Over 255 bytes of magnitude, a large big.
            macro(
                "native:term-to-binary-bignums",
                "defmacro m, do: :erlang.term_to_binary([:erlang.bsl(1, 2039), :erlang.bsl(1, 2040), -:erlang.bsl(1, 2040)])",
            ),
            macro(
                "native:term-to-binary-large-tuple",
                "defmacro m, do: :erlang.md5(:erlang.term_to_binary([:erlang.list_to_tuple(:lists.duplicate(255, 0)), :erlang.list_to_tuple(:lists.duplicate(256, 0))]))",
            ),
            // A list of bytes is a string up to 65535 of them.
            macro(
                "native:term-to-binary-long-string",
                "defmacro m, do: :erlang.md5(:erlang.term_to_binary([:lists.duplicate(65_535, 1), :lists.duplicate(65_536, 1)]))",
            ),
            macro(
                "native:term-to-binary-32-keys",
                "defmacro m, do: :erlang.md5(:erlang.term_to_binary(:maps.from_list(for i <- 1..32, do: {i, i})))",
            ),
            // Past 32 keys a map is a hash trie, whose order is its keys' hashes.
            macro(
                "native:term-to-binary-33-keys",
                "defmacro m, do: :erlang.md5(:erlang.term_to_binary(:maps.from_list(for i <- 1..33, do: {i, i})))",
                pins = DECLINED,
            ),
            macro(
                "native:term-to-binary-atom-keys",
                "defmacro m, do: :erlang.term_to_binary(%{b: 1, a: 2})",
                legs = { !MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) },
            ),
            // The atoms' order is their index in the VM's atom table.
            macro(
                "native:term-to-binary-atom-keys-index-order",
                "defmacro m, do: :erlang.term_to_binary(%{b: 1, a: 2})",
                legs = { MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) },
                pins = DECLINED,
            ),
            // The bytes of a fun, pid or reference name the node.
            macro("native:term-to-binary-fun", "defmacro m, do: :erlang.term_to_binary(fn -> 1 end)", pins = DECLINED),
            macro("native:term-to-binary-ref", "defmacro m, do: :erlang.term_to_binary(make_ref())", pins = DECLINED),
            macro("native:term-to-binary-pid", "defmacro m, do: :erlang.term_to_binary(self())", pins = DECLINED),
            macro("native:term-to-binary-bitstring", "defmacro m, do: :erlang.term_to_binary(<<1::3>>)", pins = DECLINED),
            macro("native:term-to-binary-unknown", "defmacro m, do: :erlang.term_to_binary([1, :erlang.whereis(:init)])", pins = DECLINED),
            macro("native:term-to-binary-options", "defmacro m, do: :erlang.term_to_binary(1, [])", pins = DECLINED),

            // The natives: `integer_to_list/1,2`, `binary:copy/2`, `inspect/1` of an atom, `__info__(:module)`
            macro(
                "native:integer-to-list",
                """
                defmacro m do
                  [
                    :erlang.integer_to_list(0),
                    :erlang.integer_to_list(-12),
                    :erlang.integer_to_list(18_446_744_073_709_551_616),
                    :erlang.integer_to_list(-:erlang.bsl(1, 200)),
                    Integer.to_charlist(255)
                  ]
                end
                """,
            ),
            macro("native:integer-to-list-badarg", "defmacro m, do: :erlang.integer_to_list(1.0)"),
            macro(
                "native:integer-to-list-base",
                "defmacro m, do: [:erlang.integer_to_list(255, 16), :erlang.integer_to_list(-255, 2), :erlang.integer_to_list(35, 36), Integer.to_charlist(-10, 16)]",
            ),
            macro("native:integer-to-list-float-base", "defmacro m, do: :erlang.integer_to_list(1.0, 10)"),
            macro("native:integer-to-list-base-37", "defmacro m, do: :erlang.integer_to_list(1, 37)"),
            macro("native:integer-to-list-base-1", "defmacro m, do: :erlang.integer_to_list(1, 1)"),
            macro("native:integer-to-list-base-atom", "defmacro m, do: :erlang.integer_to_list(1, :a)"),
            macro(
                "native:binary-copy",
                """
                defmacro m do
                  [
                    :binary.copy("ab", 3),
                    :binary.copy("ab", 0),
                    :binary.copy("", 5),
                    :binary.copy("", 18_446_744_073_709_551_615),
                    String.duplicate("ab", 2)
                  ]
                end
                """,
            ),
            // A count of 0 gives `<<>>` before the subject is checked for whole bytes, until OTP 27.
            macro("native:binary-copy-bitstring-zero", "defmacro m, do: :binary.copy(<<1::3>>, 0)"),
            macro("native:binary-copy-bitstring", "defmacro m, do: :binary.copy(<<1::3>>, 2)"),
            macro("native:binary-copy-negative", "defmacro m, do: :binary.copy(\"a\", -1)"),
            macro("native:binary-copy-past-64-bits", "defmacro m, do: :binary.copy(\"\", 18_446_744_073_709_551_616)"),
            macro("native:binary-copy-not-a-binary", "defmacro m, do: :binary.copy(:a, 1)"),
            macro("native:binary-copy-not-an-integer", "defmacro m, do: :binary.copy(\"a\", 1.0)"),
            // A binary the evaluator won't build.
            macro("native:binary-copy-large", "defmacro m, do: byte_size(:binary.copy(\"a\", 20_000_000))", pins = DECLINED),
            macro(
                "native:inspect-atom",
                """
                defmacro m do
                  [
                    inspect(:ok),
                    inspect(nil),
                    inspect(true),
                    inspect(Foo.Bar),
                    inspect(:Elixir),
                    inspect(:"foo bar"),
                    inspect(:+),
                    inspect(:"a@b"),
                    inspect(:"9a"),
                    inspect(:"a\"b"),
                    inspect(:foo?),
                    inspect(:"Foo.bar")
                  ]
                end
                """,
            ),
            // Each operator set whose atoms `inspect/1` writes differently on older releases.
            macro("native:inspect-atom-step", "defmacro m, do: inspect(:\"..//\")"),
            macro("native:inspect-atom-power", "defmacro m, do: inspect(:\"**\")"),
            macro(
                "native:inspect-atom-deprecated-operators",
                "defmacro m, do: [inspect(:\"^^^\"), inspect(:\"~~~\"), inspect(:\"<|>\")]",
                pins = declinedBefore(DEPRECATED_OPERATORS_INSPECTED_QUOTED),
            ),
            // Unicode's tables and the identifier checks changed on many releases before 1.19.
            macro(
                "native:inspect-atom-unicode",
                "defmacro m, do: [inspect(:\"é\"), inspect(:\"日本\"), inspect(:\"Ꟁ\"), inspect(:\"é b\")]",
                pins = declinedBefore(UNICODE_17_ATOMS_INSPECTED),
            ),
            // A value not known, a pid in Elixir, is a binary of unknown bytes, as any other term's is.
            macro(
                "native:inspect-atom-unknown",
                "defmacro m, do: inspect(:erlang.whereis(:init))",
                pins = { _, _ -> inspect(UNKNOWN_BINARY) },
            ),
            macro("native:info-module", "defmacro m, do: [Enum.__info__(:module), Kernel.__info__(:module)]"),

            // Equality of a partly unknown term: false where the known parts already differ, else unknown.
            macro("pure:equal-unknown-known-leaves-differ", "defmacro m, do: (u = :erlang.whereis(:init); {1, u} == {2, u})"),
            macro("pure:equal-unknown-list-lengths-differ", "defmacro m, do: (u = :erlang.whereis(:init); [u] == [u, 1])"),
            macro("pure:equal-unknown-map-sizes-differ", "defmacro m, do: (u = :erlang.whereis(:init); %{a: u} == %{a: u, b: 1})"),
            macro(
                "pure:equal-unknown-differ",
                """
                defmacro m do
                  u = :erlang.whereis(:init)

                  [
                    {1, u} === {1.0, u},
                    {u} == {u, 1},
                    {u} == [u],
                    {u, 1} != {u, 2},
                    {u, 1} !== {u, 1.0},
                    [u | 1] == [u | 2],
                    [u, 1] == [u | 2],
                    {[u, 1]} == {[u]},
                    {u, "a"} == {u, ~c"a"},
                    {u, [?a]} == {u, ~c"b"},
                    {make_ref(), u} == {make_ref(), u},
                    :lists.member({2, u}, [{1, u}, {3, u}])
                  ]
                end
                """,
            ),
            // Under `==` an integer and a float of one value are no difference.
            macro("pure:equal-unknown-integer-and-float", "defmacro m, do: (u = :erlang.whereis(:init); {1, u} == {1.0, u})", pins = DECLINED),
            macro("pure:equal-unknown-alike", "defmacro m, do: (u = :erlang.whereis(:init); {u} == {u})", pins = DECLINED),
            // Two closures, which only the VM orders, and maps of one size are taken as no sure difference.
            macro(
                "pure:equal-unknown-closures",
                "defmacro m, do: (u = :erlang.whereis(:init); {fn -> 1 end, u} == {fn -> 2 end, u})",
                pins = DECLINED,
            ),
            macro("pure:equal-unknown-map-keys", "defmacro m, do: (u = :erlang.whereis(:init); %{a: u} == %{b: u})", pins = DECLINED),
            // A list longer than another whose tail isn't known.
            macro("pure:equal-unknown-improper-tail", "defmacro m, do: (u = :erlang.whereis(:init); [u, 1] == [u | u])", pins = DECLINED),

            // `Code.string_to_quoted!/1,2`, parsed as `eval_string/3` parses, and `get_compiler_option(:parser_options)`
            macro(
                "native:string-to-quoted",
                """
                defmacro m do
                  Macro.escape([
                    Code.string_to_quoted!("foo(1, :a) + bar"),
                    Code.string_to_quoted!("a\nb"),
                    Code.string_to_quoted!(""),
                    Code.string_to_quoted!(~c"x = [1, 2]"),
                    Code.string_to_quoted!("%{a: 1}", file: "a.ex", emit_warnings: false),
                    Code.string_to_quoted!("a", columns: :yes, token_metadata: false)
                  ])
                end
                """,
            ),
            // A column moves the first line, and from 1.16 until 1.19 the lines after it too, past their own whitespace, a
            // string's included. The first of a repeated option is read.
            macro(
                "native:string-to-quoted-line-column",
                """
                defmacro m do
                  q = String.duplicate(~s("), 3)

                  Macro.escape([
                    Code.string_to_quoted!("f(x)\ng(y)", line: 10),
                    Code.string_to_quoted!("f(x)\n  g(y)", columns: true),
                    Code.string_to_quoted!("f(x)\n  g(y)", line: 3, column: 7, columns: true),
                    Code.string_to_quoted!("f(x)\ng(y)", column: 7, columns: true),
                    Code.string_to_quoted!("x = \"a\nb\" <> c\n\n  y", column: 4, columns: true),
                    Code.string_to_quoted!("a.\n  b", column: 3, columns: true),
                    Code.string_to_quoted!("f(" <> q <> "\n  a\#{x}\n  " <> q <> ")\ng(y)", line: 2, columns: true),
                    Code.string_to_quoted!("f(x)", line: 3, line: 9)
                  ])
                end
                """,
            ),
            // Where the column moves the lines after the first, a heredoc's lines still start at 1.
            macro(
                "native:string-to-quoted-column-heredoc",
                """
                defmacro m do
                  q = String.duplicate(~s("), 3)
                  Macro.escape(Code.string_to_quoted!("f(" <> q <> "\n  a\#{x}\n  " <> q <> ")\ng(y)", column: 7, columns: true))
                end
                """,
                pins = DECLINED_WHERE_THE_COLUMN_MOVES_EVERY_LINE,
            ),
            macro(
                "native:string-to-quoted-column-charlist-heredoc",
                """
                defmacro m do
                  q = String.duplicate("'", 3)
                  Macro.escape(Code.string_to_quoted!("f(" <> q <> "\n  a\n  " <> q <> ")\ng(y)", column: 7, columns: true))
                end
                """,
                pins = DECLINED_WHERE_THE_COLUMN_MOVES_EVERY_LINE,
            ),
            // From 1.19 an indentation starts the lines after the first, past their own whitespace, whatever the column;
            // the tokenizer folds each in turn, so the last wins and a negative one is passed over. Before, no option.
            macro("native:string-to-quoted-indentation", "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", indentation: 0))"),
            macro("native:string-to-quoted-indentation-other", "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", indentation: 2))"),
            macro(
                "native:string-to-quoted-indentation-last",
                "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", indentation: 2, indentation: 0))",
            ),
            macro(
                "native:string-to-quoted-indentation-last-other",
                "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"f(x)\n  g(y)\", indentation: 0, indentation: 2, columns: true))",
            ),
            macro(
                "native:string-to-quoted-indentation-later",
                """
                defmacro m do
                  Macro.escape([
                    Code.string_to_quoted!("f(\n  x)", indentation: 4, columns: true),
                    Code.string_to_quoted!("f(\n  x)", indentation: 4, column: 3, columns: true),
                    Code.string_to_quoted!("f(\n  x)", column: 3, indentation: 4, columns: true),
                    Code.string_to_quoted!("f(\n  x)", indentation: 4, indentation: -1, columns: true),
                    Code.string_to_quoted!("f(\n  x)", indentation: -1, columns: true)
                  ])
                end
                """,
            ),
            // From 1.19 the fold adds 1 to any term at least 0, so a term that isn't a number raises `ArithmeticError`.
            macro(
                "native:string-to-quoted-indentation-not-an-integer",
                "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", indentation: :x, indentation: 0))",
                pins = DECLINED_WHERE_INDENTATION_STARTS_LATER_LINES,
            ),
            // Where the indentation starts the lines after the first, a heredoc's lines still start at 1.
            macro(
                "native:string-to-quoted-indentation-heredoc",
                """
                defmacro m do
                  q = String.duplicate(~s("), 3)
                  Macro.escape(Code.string_to_quoted!("x = " <> q <> "\n  a\n  " <> q <> "\ny", indentation: 4, columns: true))
                end
                """,
                pins = DECLINED_WHERE_INDENTATION_STARTS_LATER_LINES,
            ),
            // Three quotes that open no heredoc, in a comment or a sigil, leave the lines where the start puts them.
            macro(
                "native:string-to-quoted-quotes-not-a-heredoc",
                """
                defmacro m do
                  q = String.duplicate(~s("), 3)

                  Macro.escape([
                    Code.string_to_quoted!("f(x) # " <> q <> "\n  g(y)", indentation: 4, columns: true),
                    Code.string_to_quoted!("f(~s(" <> q <> "))\n  g(y)", indentation: 4, columns: true),
                    Code.string_to_quoted!("f(x) # " <> q <> "\n  g(y)", column: 7, columns: true)
                  ])
                end
                """,
            ),
            // 1.15 reads `warnings:` where the others read `emit_warnings:`; neither changes what it gives.
            macro("native:string-to-quoted-warnings", "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", warnings: false))"),
            macro(
                "native:string-to-quoted-token-metadata",
                "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"f(x)\", token_metadata: true))",
                pins = DECLINED,
            ),
            // The parse raises as `eval_string/3`'s does, its exception not known, so the run stops there, and a `try` may
            // catch it.
            macro("native:string-to-quoted-raise", "defmacro m, do: Code.string_to_quoted!(\"1 +\")", pins = DECLINED),
            macro("native:string-to-quoted-raise-mismatched", "defmacro m, do: Code.string_to_quoted!(\"(]\")", pins = DECLINED),
            macro(
                "native:string-to-quoted-raise-caught",
                "defmacro m, do: (try do Code.string_to_quoted!(\"1 +\") catch kind, _ -> kind end)",
                pins = DECLINED,
            ),
            macro("native:string-to-quoted-line-not-an-integer", "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"a\", line: :x))", pins = DECLINED),
            macro("native:string-to-quoted-not-a-string", "defmacro m, do: Macro.escape(Code.string_to_quoted!(:a))", pins = DECLINED),
            // Text holding a shape the lowering doesn't lower yet has no known AST.
            macro("native:string-to-quoted-unlowered", "defmacro m, do: Macro.escape(Code.string_to_quoted!(\"... - 1\"))", pins = DECLINED_WHERE_ELLIPSIS_IS_UNARY),
            macro("native:parser-options", "defmacro m, do: Code.get_compiler_option(:parser_options)"),
            // The option is the VM's, so the row puts back what it read.
            macro(
                "native:parser-options-put",
                """
                defmacro m do
                  Code.put_compiler_option(:parser_options, Code.get_compiler_option(:parser_options))
                  Code.get_compiler_option(:parser_options)
                end
                """,
                pins = DECLINED,
            ),
            // A write reached leaves the options not known after it, though this one raises before it writes.
            macro(
                "native:parser-options-after-put",
                """
                defmacro m do
                  try do
                    Code.put_compiler_option(:parser_options, :x)
                  rescue
                    _ -> :ok
                  end

                  Code.get_compiler_option(:parser_options)
                end
                """,
                pins = DECLINED,
            ),

            // `elixir_tokenizer:tokenize/3` as `EEx` calls it
            tokenizes(
                "erl:tokenize",
                """
                ~c" @label ",
                ~c" if @current_scope do ",
                ~c" else ",
                ~c" end ",
                ~c" for {css_class, token_style} <- styles do ",
                ~c" render_slot(@inner_block) ",
                ~c" render_slot(col, row) ",
                ~c" gettext(\"Count\") ",
                ~c" Atom.to_string(token_type) ",
                ~c" if token_style.color do "
                """,
            ),
            // A name's kind is what follows it: a bracket, a key's colon, or a `do` past whitespace.
            tokenizes(
                "erl:tokenize-names",
                """
                ~c" x[1] ",
                ~c" @x(1) ",
                ~c" Foo.Bar.baz(1) ",
                ~c" x.Foo ",
                ~c" x? ",
                ~c" x! do ",
                ~c" x  do ",
                ~c" x\tdo ",
                ~c" x . y ",
                ~c" @ x ",
                ~c" f(a: 1, do: 2, else: 3) ",
                ~c" Foo: 1 ",
                ~c" x.y: 1 ",
                ~c" x y do ",
                ~c" __MODULE__ "
                """,
            ),
            tokenizes(
                "erl:tokenize-keywords",
                """
                ~c" fn x -> x end ",
                ~c" after ",
                ~c" catch ",
                ~c" rescue ",
                ~c" true ",
                ~c" false ",
                ~c" nil ",
                ~c" f() do ",
                ~c" Foo do ",
                ~c" \"a\" do ",
                ~c" x[1] do ",
                ~c" end end ",
                ~c" do do ",
                ~c" true: 1 ",
                ~c" end) "
                """,
            ),
            tokenizes(
                "erl:tokenize-literals",
                """
                ~c" :a ",
                ~c" :Foo ",
                ~c" :a? ",
                ~c" :do ",
                ~c" 007 ",
                ~c" 18446744073709551616 ",
                ~c" \"\" ",
                ~c"\"\"",
                ~c"",
                ~c"\t",
                ~c" {a, [b]} ",
                ~c" )( "
                """,
            ),
            tokenizes(
                "erl:tokenize-atoms",
                """
                ~c" :a@b ",
                ~c" :Foo? ",
                ~c" :Foo@b ",
                ~c" :foo@ ",
                ~c" a@b: 1 "
                """,
            ),
            // The line is the one given, `file:` changes nothing, and the text may be any list of code points.
            macro(
                "erl:tokenize-line",
                """
                defmacro m do
                  Macro.escape([
                    :elixir_tokenizer.tokenize(~c"x y", 7, check_terminators: false),
                    :elixir_tokenizer.tokenize([?x, ?\s, ?y], 0, check_terminators: false, file: "a.eex"),
                    :elixir_tokenizer.tokenize(String.to_charlist("if x do"), 3, file: "b", check_terminators: false)
                  ])
                end
                """,
            ),
            tokenizes("erl:tokenize-newline", "~c\" a\\n b \""),
            tokenizes("erl:tokenize-comment", "~C( a # c )"),
            tokenizes("erl:tokenize-operator", "~c\" a + b \""),
            tokenizes("erl:tokenize-non-ascii", "~c\" é \"", pins = declinedFrom(IS_INTEGER_RANGE_GUARD)),
            tokenizes("erl:tokenize-escape", "~C( \"a\\nb\" )"),
            tokenizes("erl:tokenize-interpolation", "~C( \"a#{b}\" )"),
            tokenizes("erl:tokenize-charlist", "~C( 'ab' )"),
            tokenizes("erl:tokenize-ellipsis", "~c\" ... \""),
            tokenizes("erl:tokenize-keyword-after-dot", "~c\" x.end \""),
            tokenizes("erl:tokenize-quoted-key", "~C( \"a\": 1 )", pins = declinedBefore(TOKENIZER_ANSWERS_ITS_END)),
            tokenizes("erl:tokenize-adjacent", "~c\" 1x \""),
            tokenizes("erl:tokenize-error", "~c\" x@y \""),
            macro("erl:tokenize-terminators", "defmacro m, do: Macro.escape(:elixir_tokenizer.tokenize(~c\"x\", 1, file: \"eex\"))"),
            macro(
                "erl:tokenize-option",
                "defmacro m, do: Macro.escape(:elixir_tokenizer.tokenize(~c\"x\", 1, check_terminators: false, existing_atoms_only: true))",
                pins = DECLINED,
            ),
            tokenizes("erl:tokenize-binary", "\"x\""),
            tokenizes("erl:tokenize-do-after-fn", "~c\" fn do \""),
            tokenizes("erl:tokenize-do-after-comma", "~c\" a, do \""),
            tokenizes("erl:tokenize-alias-space-paren", "~c\" Foo (1) \""),
            tokenizes("erl:tokenize-aliases-space-paren", "~c\" Foo.Bar (x) do \""),
            tokenizes("erl:tokenize-reserved-block", "~c\" __block__ \""),
            tokenizes("erl:tokenize-reserved-aliases", "~c\" __aliases__(1) \""),
            tokenizes("erl:tokenize-alias-punctuation", "~c\" Foo! \""),
            tokenizes("erl:tokenize-operator-atom", "~c\" :+ \""),
            tokenizes("erl:tokenize-percent", "~c\" %{a: 1} \""),
            macro(
                "erl:tokenize-terminators-true",
                "defmacro m, do: Macro.escape(:elixir_tokenizer.tokenize(~c\"x\", 1, check_terminators: false, check_terminators: true))",
            ),
            // Texts that templates' `<% %>` tags hold, one text each.
            tokenizes(
                "erl:tokenize-common-tags",
                """
                ~c" 1.5 ",
                ~c" x |> f() ",
                ~c" x = 1 ",
                ~c" if x do\n y ",
                ~c" if @a && @b do ",
                ~c" a == b ",
                ~C[ "a#{b}" ],
                ~c" not x ",
                ~c" a != b ",
                ~c" a || b ",
                ~c" a > 0 ",
                ~c" f.(x) ",
                ~c" !x ",
                ~c" %{a: 1} ",
                ~c" %Foo{a: 1} ",
                ~c" \"é\" ",
                ~c" ?a ",
                ~c" a <> b ",
                ~c" a / 2 ",
                ~c" a - 1 ",
                ~c" a + 1 ",
                ~c" [h | t] "
                """,
            ),
            tokenizes(
                "erl:tokenize-operators",
                """
                ~c" a ++ b -- c ",
                ~c" a..b//2 ",
                ~c" a.. ",
                ~c" x in y and not z ",
                ~c" a not in b ",
                ~c" &(&1 + 1) ",
                ~c" &f/1 ",
                ~c" & &1 ",
                ~c" %{a => b} ",
                ~c" ... ",
                ~c" x.+(1) ",
                ~c" x.y.z ",
                ~c" a <<< b ",
                ~c" a === b ",
                ~c" a =~ b ",
                ~c" a ~> b ",
                ~c" a ** b ",
                ~c" a :: b ",
                ~c" a <- b ",
                ~c" a \\\\ b ",
                ~c" a when b ",
                ~c" a and b or c ",
                ~c" -1 ",
                ~c" f -1 ",
                ~c" a-1 ",
                ~c" ^x ",
                ~c" !a == b ",
                ~c" %{m | a: 1} ",
                ~c" <<a::8>> ",
                ~c" ~~~a "
                """,
            ),
            tokenizes(
                "erl:tokenize-numbers",
                """
                ~c" 0x1F 0b101 0o17 ",
                ~c" 1_000 ",
                ~c" 1.5e-3 1.0E10 ",
                ~c" 007 ",
                ~c" 1_0.0_1 "
                """,
            ),
            tokenizes(
                "erl:tokenize-chars",
                """
                ~c" ?a ",
                ~c" ?\\n ",
                ~c" ?\\s ?\\\\ ",
                ~c" ?? ?) ",
                ~c" ?é "
                """,
            ),
            tokenizes(
                "erl:tokenize-strings",
                """
                ~C[ "" ],
                ~C[ "a" ],
                ~C[ "a\nb" ],
                ~C[ "a\"b" ],
                ~C[ "\x41é\u{1F600}" ],
                ~C[ "a" <> "b" ]
                """,
            ),
            tokenizes(
                "erl:tokenize-interpolations",
                """
                ~C[ "a#{b}c" ],
                ~C[ "#{a}#{b}" ],
                ~C[ "#{"n#{x}"}" ],
                ~C[ "#{f(a)}" ],
                ~C[ :"a#{b}" ],
                ~C[ "#{}" ]
                """,
            ),
            tokenizes(
                "erl:tokenize-sigils",
                """
                ~C[ ~p"/users" ],
                ~C[ ~r/x+/i ],
                ~C[ ~w(a b)a ],
                ~C[ ~s{a #{b}} ],
                ~C[ ~S|a| ],
                ~C[ ~r<a> ],
                ~C[ ~H"<p>{@x}</p>" ],
                ~C[ ~HTML"x" ]
                """,
            ),
            tokenizes(
                "erl:tokenize-lines",
                """
                ~c" a\n b ",
                ~c" a\r\n b ",
                ~c" a # c\n b ",
                ~c" a;b ",
                ~c" a; b; ",
                ~c" a \\\n b ",
                ~c"\n\n",
                ~c" a\n |> b ",
                ~c" a\n\n b ",
                ~c" a,\n b "
                """,
            ),
            // A name past ASCII runs `erlang:is_integer/3`, which no native answers.
            tokenizes(
                "erl:tokenize-unicode",
                """
                ~c" é ",
                ~c" café = 1 ",
                ~c" 名前 ",
                ~c" :é "
                """,
                pins = declinedFrom(IS_INTEGER_RANGE_GUARD),
            ),
            tokenizes(
                "erl:tokenize-heredocs",
                """
                ~c" \"\"\"\n  a \#{b}\n  \"\"\"\n ",
                ~c" '''\n  a\n  ''' ",
                ~c" ~S\"\"\"\n  x\n  \"\"\" ",
                ~c" \"\"\"\n\"\"\" "
                """,
            ),
            tokenizes(
                "erl:tokenize-quoted-atoms",
                """
                ~c" :\"a b\" ",
                ~c" [\"a b\": 1] ",
                ~c" x.\"a b\"() ",
                ~c" :\"a\#{b}\" ",
                ~c" :'a b' ",
                ~c" [%{}: 1, &: 2] ",
                ~c" :<<>> :%{} :{} :=== :&& :. ",
                ~c" :\"\" "
                """,
            ),
            // One text for each clause that answers an error.
            tokenizes(
                "erl:tokenize-errors",
                """
                ~c"<<<<<<< HEAD",
                ~c" # \u202E ",
                ~c" # a\u2028 ",
                ~c" ?\\\r ",
                ~c" % {} ",
                ~c" %(a) ",
                ~c" 1a ",
                ~c" 1.0e999 ",
                ~c" a \\",
                ~c" a:b ",
                ~c" x@y ",
                ~c" __block__ ",
                ~c" \0 ",
                ~c" Foo! ",
                ~C[ "a ],
                ~C[ 'a ],
                ~c" \"\"\"x ",
                ~c" \"\"\"\n a ",
                ~C[ :"a ],
                ~C[ x."a ],
                ~C[ "\x" ],
                ~c" ~a ",
                ~C[ "#{" ]
                """,
            ),
            // Before 1.13 the tokenizer printed a warning through `elixir_errors:erl_warn/3`, which reads Elixir's option
            // `relative_paths`, and no native answers it. A bare carriage return after `?` warned before it was an error.
            tokenizes(
                "erl:tokenize-warnings",
                """
                ~c" ?\r ",
                ~c" :\"foo\" "
                """,
                pins = declinedBefore(TOKENIZER_ANSWERS_ITS_END),
            ),
            // From 1.12 `^^^` warns, so until 1.13 it declines as above.
            tokenizes(
                "erl:tokenize-triple-caret",
                "~c\" a ^^^ b \"",
                pins = declinedBetween(TRIPLE_CARET_WARNS, TOKENIZER_ANSWERS_ITS_END),
            ),

            // The natives: loading
            macro("native:ensure-loaded-loaded", "defmacro m, do: Macro.escape(:code.ensure_loaded(Enum))"),
            // The quoter's release runs in embedded mode, which answers `{:error, :embedded}`; a Mix compile is interactive.
            macro(
                "native:ensure-loaded-nofile",
                "defmacro m, do: Macro.escape(:code.ensure_loaded({row}.Missing))",
                pins = { _, _ -> "{:error, :nofile}" },
            ),
            macro("native:ensure-loaded-function-clause", "defmacro m, do: :code.ensure_loaded(1)"),
            macro("native:whereis-of-non-atom", "defmacro m, do: (_ = :erlang.whereis(123); :ok)"),
            macro("native:phash2-discarded", "defmacro m, do: (_ = :erlang.phash2(:a); :ok)"),
            // The hash's value can't match Elixir's.
            macro("native:phash2-returned", "defmacro m, do: :erlang.phash2(:a)", pins = DECLINED),
            macro("native:phash2-2", "defmacro m, do: (_ = :erlang.phash2(:a, 7); :ok)", pins = DECLINED),
            // `Kernel.ErrorHandler.ensure_compiled` waits on the compile, which isn't modelled.
            macro("native:ensure-compiled-absent", "defmacro m, do: Macro.escape(Code.ensure_compiled({row}.Missing))", pins = DECLINED),
            // From source, a module whose definitions aren't known can't be read.
            macro(
                "native:ensure-loaded-unreadable",
                "defmacro m, do: Macro.escape(:code.ensure_loaded({row}.U))",
                pins = DECLINED_FROM_SOURCE,
                helper = """
                defmodule {row}.U do
                  def unquote(Application.get_env(:app, :name, :g))(), do: 1
                end
                """,
            ),
            // From source, a module the run compiled has no beam to read its attributes from.
            macro(
                "native:info-attributes",
                "defmacro m, do: Macro.escape({row}.A.__info__(:attributes))",
                pins = DECLINED_FROM_SOURCE,
                helper = """
                defmodule {row}.A do
                  Module.register_attribute(__MODULE__, :k, persist: true)
                  @k 1
                  def f, do: 1
                end
                """,
            ),
            // An Erlang module has no `__info__/1`.
            macro("native:info-attributes-erlang", "defmacro m, do: Macro.escape(:lists.__info__(:attributes))", pins = DECLINED),
            // The callbacks come last name first, a macro's by the name it was written with.
            macro(
                "native:behaviour-info-callbacks",
                "defmacro m, do: Macro.escape({row}.A.behaviour_info(:callbacks))",
                helper = """
                defmodule {row}.A do
                  @callback z(a) :: a when a: term
                  @callback a(term, term) :: term
                  @macrocallback m(term) :: Macro.t()
                  @callback z(term, term) :: term
                  @callback b() :: term
                  @optional_callbacks b: 0
                end
                """,
            ),
            // The optional ones come in the order of the callbacks.
            macro(
                "native:behaviour-info-optional-callbacks",
                "defmacro m, do: Macro.escape({row}.A.behaviour_info(:optional_callbacks))",
                helper = """
                defmodule {row}.A do
                  @callback z(a) :: a when a: term
                  @callback a(term, term) :: term
                  @macrocallback m(term) :: Macro.t()
                  @callback z(term, term) :: term
                  @callback b() :: term
                  @optional_callbacks b: 0, z: 2
                  @optional_callbacks [m: 1, a: 2]
                end
                """,
            ),
            macro(
                "native:behaviour-info-no-optional-callbacks",
                "defmacro m, do: Macro.escape({row}.A.behaviour_info(:optional_callbacks))",
                helper = """
                defmodule {row}.A do
                  @callback b() :: term
                end
                """,
            ),
            // An Erlang behaviour lists them in an order of their own.
            macro("native:behaviour-info-optional-callbacks-erlang", "defmacro m, do: Macro.escape(:gen_server.behaviour_info(:optional_callbacks))"),
            macro(
                "native:behaviour-info-optional-callbacks-unknown",
                "defmacro m, do: Macro.escape({row}.A.behaviour_info(:optional_callbacks))",
                pins = { source, _ -> OPAQUE.takeIf { source == Source.SOURCE } },
                helper = """
                defmodule {row}.A do
                  @callback b() :: term
                  @optional_callbacks Application.get_env(:app, :optional, b: 0)
                end
                """,
            ),
            macro(
                "native:behaviour-info-stopped",
                "defmacro m, do: Macro.escape({row}.A.behaviour_info(:callbacks))",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.A do
                  @callback a() :: term
                  def f, do: 1
                  defoverridable Application.get_env(:app, :ov, f: 0)
                  @callback b() :: term
                end
                """,
            ),

            // The natives: warnings
            macro("native:io-warn-1", "defmacro m, do: IO.warn(\"w\")"),
            macro("native:io-warn-empty", "defmacro m, do: IO.warn(\"w\", [])"),
            macro("native:io-warn-env", "defmacro m, do: IO.warn(\"w\", __CALLER__)", pins = DECLINED_ONCE_IO_WARN_IS_LOCATED),
            macro("native:io-warn-keyword", "defmacro m, do: IO.warn(\"w\", file: \"a.ex\", line: 1)", pins = DECLINED_ONCE_IO_WARN_IS_LOCATED),
            macro("native:io-warn-keyword-without-file", "defmacro m, do: IO.warn(\"w\", line: 1)"),
            macro("native:io-warn-keyword-nil-file", "defmacro m, do: IO.warn(\"w\", file: nil, line: 1)"),
            macro("native:io-warn-keyword-unreadable-column", "defmacro m, do: IO.warn({:t}, [{:file, \"a.ex\"}, {:column, 1, 2}])"),
            macro("native:io-warn-keyword-unreadable-module", "defmacro m, do: IO.warn({:t}, [{:file, \"a.ex\"}, {:module, 1, 2}])"),
            macro(
                "native:io-warn-env-without-line-or-file",
                "defmacro m, do: IO.warn(\"w\", %{__struct__: Macro.Env})",
                pins = DECLINED_WHERE_AN_ENV_IS_TAKEN_WHOLE,
            ),
            macro("native:io-warn-chardata", "defmacro m, do: IO.warn([?w], [])", pins = DECLINED),
            macro("native:io-warn-function-clause", "defmacro m, do: IO.warn(\"w\", :x)"),

            // The natives: text
            macro("native:iolist-to-binary", "defmacro m, do: :erlang.iolist_to_binary([\"a\", [98, \"c\"], 255 | \"d\"])"),
            macro("native:iolist-to-binary-badarg", "defmacro m, do: :erlang.iolist_to_binary([256])"),
            macro("native:iolist-to-binary-unknown-whole", "defmacro m, do: is_binary(:erlang.iolist_to_binary(inspect(1)))"),
            macro("native:iolist-to-binary-unknown-part", "defmacro m, do: is_binary(:erlang.iolist_to_binary([\"a\", inspect(1)]))"),
            macro("native:iolist-to-binary-unknown-tail", "defmacro m, do: is_binary(:erlang.iolist_to_binary([\"a\" | inspect(1)]))"),
            macro("native:iolist-to-binary-unknown-part-then-badarg", "defmacro m, do: :erlang.iolist_to_binary([inspect(1), 256])"),
            macro("native:iolist-to-binary-unknown-part-then-atom", "defmacro m, do: :erlang.iolist_to_binary([inspect(1), :a])"),
            macro("native:iolist-size", "defmacro m, do: :erlang.iolist_size([\"a\", [98, \"c\"], 255 | \"d\"])"),
            macro("native:iolist-size-binary", "defmacro m, do: :erlang.iolist_size(\"abc\")"),
            macro("native:iolist-size-empty", "defmacro m, do: :erlang.iolist_size([[], \"\"])"),
            // A size past what a binary may be built to: the bytes are counted, not collected.
            macro("native:iolist-size-past-a-built-binary", "defmacro m, do: (b = <<0::size(9_437_184)-unit(8)>>; :erlang.iolist_size([b, b]))"),
            macro("native:iolist-size-badarg", "defmacro m, do: :erlang.iolist_size([256])"),
            macro("native:iolist-size-bitstring", "defmacro m, do: :erlang.iolist_size(<<1::1>>)"),
            macro("native:iolist-size-atom", "defmacro m, do: :erlang.iolist_size(:a)"),
            macro("native:iolist-size-unknown-part", "defmacro m, do: (_ = :erlang.iolist_size([\"a\", inspect(1)]); :ok)"),
            macro("native:iolist-size-unknown-part-then-badarg", "defmacro m, do: :erlang.iolist_size([inspect(1), 256])"),
            // `erlang:is_record/1` arrives in OTP 29 (`erlang/otp@5b5f2d7463`); before, it is `undef`.
            macro("native:is-record-1-map", "defmacro m, do: :erlang.is_record(%{a: 1})", pins = DECLINED_BEFORE_IS_RECORD_1),
            macro("native:is-record-1-tuple-record", "defmacro m, do: :erlang.is_record({:point, 1, 2})", pins = DECLINED_BEFORE_IS_RECORD_1),
            macro("native:is-record-1-atom", "defmacro m, do: :erlang.is_record(:point)", pins = DECLINED_BEFORE_IS_RECORD_1),
            macro("native:is-record-1-unknown", "defmacro m, do: is_boolean(:erlang.is_record(inspect(1)))", pins = DECLINED_BEFORE_IS_RECORD_1),
            macro("native:inspect-charlists", "defmacro m, do: is_binary(inspect([1], charlists: :as_lists))"),
            macro("native:inspect-charlists-any-value", "defmacro m, do: is_binary(inspect([1], charlists: :x))"),
            macro("native:inspect-charlists-as-charlists", "defmacro m, do: is_binary(inspect([1], charlists: :as_charlists))", pins = DECLINED),
            macro("native:inspect-charlists-unknown-value", "defmacro m, do: is_binary(inspect([1], charlists: inspect(1)))", pins = DECLINED),
            macro("native:inspect-charlists-and-another", "defmacro m, do: is_binary(inspect([1], charlists: :as_lists, limit: 1))", pins = DECLINED),
            macro("native:inspect-as-dbg", "defmacro m, do: is_binary(inspect([1], width: 80, pretty: true, syntax_colors: []))"),
            macro("native:inspect-as-dbg-as-charlists", "defmacro m, do: is_binary(inspect([1], width: 80, pretty: true, charlists: :as_charlists))", pins = DECLINED),
            macro("native:inspect-width-infinity", "defmacro m, do: is_binary(inspect([1], width: :infinity, pretty: false))"),
            macro("native:inspect-width-negative", "defmacro m, do: is_binary(inspect([1], width: -1, pretty: true))", pins = DECLINED),
            macro("native:inspect-pretty-no-boolean", "defmacro m, do: is_binary(inspect([1], pretty: :x))", pins = DECLINED),
            macro("native:inspect-syntax-colors", "defmacro m, do: is_binary(inspect([1], syntax_colors: [number: :red]))", pins = DECLINED),
            // A value whose type alone is known matches no pattern of another type.
            macro("native:binary-not-known-matched-list", "defmacro m, do: [case(inspect(12), do: ([_ | _] -> :list; _ -> :other)), case(inspect(12), do: ([] -> :list; _ -> :other))]"),
            macro("native:binary-not-known-matched-tuple", "defmacro m, do: [case(inspect(12), do: ({_, _} -> :tuple; _ -> :other)), case(inspect(12), do: ({_, _, _} -> :tuple; _ -> :other))]"),
            macro("native:binary-not-known-matched-map", "defmacro m, do: case(inspect(12), do: (%{} -> :map; _ -> :other))"),
            macro("native:binary-not-known-matched-literal", "defmacro m, do: [case(inspect(12), do: (nil -> :atom; _ -> :other)), case(inspect(12), do: (1 -> :number; _ -> :other))]"),
            macro("native:binary-not-known-matched-pin", "defmacro m, do: (y = nil; case(inspect(12), do: (^y -> :pin; _ -> :other)))"),
            macro("native:binary-not-known-matched-binary", "defmacro m, do: case(inspect(12), do: (\"12\" -> :same; _ -> :other))", pins = DECLINED),
            macro("native:binary-not-known-guarded", "defmacro m, do: [case(inspect(12), do: (x when is_list(x) -> :matched; _ -> :other)), case(inspect(12), do: (x when is_tuple(x) -> :matched; _ -> :other)), case(inspect(12), do: (x when is_map(x) -> :matched; _ -> :other)), case(inspect(12), do: (x when is_atom(x) -> :matched; _ -> :other)), case(inspect(12), do: (x when is_integer(x) -> :matched; _ -> :other))]"),
            macro("native:binary-not-known-matched-pin-not-known", "defmacro m, do: (y = System.get_env(\"NAME\"); case(inspect(12), do: (^y -> :pin; _ -> :other)))", pins = DECLINED),
            macro("native:value-holding-one-not-known-matched-pin", "defmacro m, do: (x = {:ok, 1}; with(^x <- {:ok, System.get_env(\"NAME\")}, do: :a, else: (_ -> :a)))"),
            macro("native:binary-not-known-bound-to-a-list", "defmacro m do\n  try do\n    [_ | _] = inspect(12)\n    :bound\n  rescue\n    MatchError -> :raised\n  end\nend"),
            macro("native:integer-not-known-matched", "defmacro m, do: [case(:erlang.phash2(:a), do: ([_ | _] -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: ([] -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: ({_, _} -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: ({_, _, _} -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: (%{} -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: (<<_, _::binary>> -> :matched; _ -> :other)), case(:erlang.phash2(:a), do: (nil -> :matched; _ -> :other))]"),
            macro("native:boolean-not-known-matched", "defmacro m, do: [case(:erlang.phash2(:a) >= 0, do: ([_ | _] -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: ([] -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: ({_, _} -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: ({_, _, _} -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: (%{} -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: (<<_, _::binary>> -> :matched; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: (1 -> :matched; _ -> :other))]"),
            macro("native:integer-not-known-matched-float", "defmacro m, do: case(:erlang.phash2(:a), do: (1.0 -> :float; _ -> :other))"),
            macro("native:boolean-not-known-matched-atom", "defmacro m, do: [case(:erlang.phash2(:a) >= 0, do: (nil -> nil; _ -> :other)), case(:erlang.phash2(:a) >= 0, do: (:foo -> :foo; _ -> :other))]"),
            macro("native:boolean-not-known-matched-true", "defmacro m, do: case(:erlang.phash2(:a) >= 0, do: (true -> :yes; _ -> :other))", pins = DECLINED),
            macro("native:value-not-known-matched-list", "defmacro m, do: case(System.get_env(\"NAME\"), do: ([_ | _] -> :list; _ -> :other))", pins = DECLINED),
            macro("native:ansi-write-binary-not-known", "defmacro m, do: IO.write(IO.ANSI.format([inspect(12), 10], true))"),

            // The natives: sorting
            macro("native:keysort", "defmacro m, do: Macro.escape(:lists.keysort(2, [{:a, 2}, {:b, 1}, {:c, 2}, {:d, 1.0}, {:e, :x}]))"),
            macro("native:keysort-empty", "defmacro m, do: :lists.keysort(1, [])"),
            macro("native:keysort-one-unread", "defmacro m, do: :lists.keysort(9, [1])"),
            macro("native:keysort-position-function-clause", "defmacro m, do: :lists.keysort(0, [])"),
            macro("native:keysort-position-atom-function-clause", "defmacro m, do: :lists.keysort(:a, [])"),
            macro("native:keysort-non-list", "defmacro m, do: :lists.keysort(1, :a)"),
            macro("native:keysort-not-a-tuple", "defmacro m, do: :lists.keysort(1, [{1}, 2])"),
            macro("native:keysort-tuple-too-short", "defmacro m, do: :lists.keysort(2, [{1, 2}, {1}])"),
            macro("native:keysort-one-improper", "defmacro m, do: :lists.keysort(1, [{1} | :a])"),
            // OTP's stability fix changed the order of this list, so no one answer is right on every leg.
            macro(
                "native:keysort-equal-run-then-lower",
                "defmacro m, do: Macro.escape(:lists.keysort(1, [{1.0, :a}, {1, :a}, {0, :a}, {1, :a}]))",
                pins = DECLINED,
            ),
            macro("native:keysort-improper", "defmacro m, do: :lists.keysort(1, [{1}, {2} | :a])", pins = DECLINED),
            macro("native:sort-fun", "defmacro m, do: :lists.sort(fn a, b -> a <= b end, [3, 1, 2, 5, 4, 7, 6, 9, 8, 0])"),
            macro("native:sort-fun-descending", "defmacro m, do: :lists.sort(fn a, b -> a >= b end, [3, 1, 2, 5, 4, 7, 6, 9, 8, 0])"),
            macro("native:sort-fun-stable", "defmacro m, do: Macro.escape(:lists.sort(fn {a, _}, {b, _} -> a <= b end, [{2, :a}, {1, :b}, {2, :c}, {1, :d}, {0, :e}]))"),
            // Which pairs it asks about decide the result of a fun that isn't a preorder.
            macro("native:sort-fun-always", "defmacro m, do: :lists.sort(fn _, _ -> true end, [1, 2, 3, 4, 5, 6, 7, 8, 9])"),
            macro("native:sort-fun-never", "defmacro m, do: :lists.sort(fn _, _ -> false end, [1, 2, 3, 4, 5, 6, 7, 8, 9])"),
            macro("native:sort-fun-not-a-preorder", "defmacro m, do: :lists.sort(fn a, b -> rem(a + b, 3) == 0 end, [5, 1, 4, 2, 3, 9, 8, 7, 6, 0, 11, 10, 13, 12, 15, 14])"),
            macro("native:sort-fun-not-a-preorder-2", "defmacro m, do: :lists.sort(fn a, b -> rem(a * b, 5) < 3 end, [9, 3, 7, 1, 8, 2, 6, 4, 5, 0, 12, 10, 14, 11, 13])"),
            macro("native:sort-empty", "defmacro m, do: :lists.sort(fn _, _ -> true end, [])"),
            macro("native:sort-one-fun-not-called", "defmacro m, do: :lists.sort(fn _, _ -> :x end, [1])"),
            macro("native:sort-empty-not-a-fun", "defmacro m, do: :lists.sort(:a, [])"),
            macro("native:sort-one-not-a-fun", "defmacro m, do: :lists.sort(:a, [1])"),
            macro("native:sort-wrong-arity-empty", "defmacro m, do: :lists.sort(fn _ -> true end, [])"),
            macro("native:sort-not-a-fun", "defmacro m, do: :lists.sort(:a, [1, 2])", pins = DECLINED),
            macro("native:sort-non-list", "defmacro m, do: :lists.sort(fn _, _ -> true end, :a)"),
            macro("native:sort-not-a-boolean", "defmacro m, do: :lists.sort(fn _, _ -> :x end, [1, 2])"),
            macro("native:sort-one-improper", "defmacro m, do: :lists.sort(fn _, _ -> true end, [1 | :a])"),
            macro("native:sort-improper", "defmacro m, do: :lists.sort(fn _, _ -> true end, [1, 2 | :a])", pins = DECLINED),
            macro(
                "native:characters-to-binary",
                "defmacro m, do: :unicode.characters_to_binary([\"a\", [128512, 98], \"\\u00e9\" | \"c\"])",
            ),
            macro(
                "native:characters-to-binary-error",
                "defmacro m, do: Macro.escape(:unicode.characters_to_binary([97, 55296]))",
                pins = DECLINED,
            ),
            macro(
                "native:characters-to-binary-incomplete",
                "defmacro m, do: Macro.escape(:unicode.characters_to_binary(<<97, 195>>))",
                pins = DECLINED,
            ),
            macro("native:characters-to-binary-badarg", "defmacro m, do: :unicode.characters_to_binary(:a)"),
            // The term's shape is checked before any of it is encoded.
            macro("native:characters-to-binary-badarg-after-error", "defmacro m, do: :unicode.characters_to_binary([<<255>>, :a])"),
            // The check stops at an integer too large for a small one, which gives an error whatever follows it.
            macro(
                "native:characters-to-binary-bignum-then-badarg",
                "defmacro m, do: Macro.escape(:unicode.characters_to_binary([:erlang.bsl(1, 64), :a]))",
                pins = DECLINED,
            ),
            macro("native:characters-to-binary-split", "defmacro m, do: :unicode.characters_to_binary([<<195>>, <<169>>])"),
            macro(
                "native:characters-to-list",
                "defmacro m, do: :unicode.characters_to_list([\"a\", [128512, 98], \"\\u00e9\" | \"c\"])",
            ),
            macro("native:characters-to-list-split", "defmacro m, do: :unicode.characters_to_list([<<195>>, <<169>>])"),
            macro("native:characters-to-list-binary", "defmacro m, do: :unicode.characters_to_list(\"a\\u00e9\")"),
            macro("native:characters-to-list-badarg", "defmacro m, do: :unicode.characters_to_list(:a)"),
            macro("native:characters-to-list-badarg-after-error", "defmacro m, do: :unicode.characters_to_list([<<255>>, :a])"),
            macro(
                "native:characters-to-list-error",
                "defmacro m, do: Macro.escape(:unicode.characters_to_list([97, 55296]))",
                pins = DECLINED,
            ),
            macro(
                "native:characters-to-list-incomplete",
                "defmacro m, do: Macro.escape(:unicode.characters_to_list(<<97, 195>>))",
                pins = DECLINED,
            ),
            macro(
                "native:characters-to-list-bignum-then-badarg",
                "defmacro m, do: Macro.escape(:unicode.characters_to_list([:erlang.bsl(1, 64), :a]))",
                pins = DECLINED,
            ),
            // One binary is one part of chardata, so the list it gives is bounded on its own.
            macro(
                "native:characters-to-list-past-the-limit",
                """
                defmacro m, do: length(:unicode.characters_to_list(<<grow("a", 20)::binary, "a">>))

                defp grow(b, 0), do: b
                defp grow(b, n), do: grow(b <> b, n - 1)
                """,
                pins = DECLINED,
            ),
            macro("native:compare-levels", "defmacro m, do: :logger.compare_levels(:debug, :warning)"),
            macro("native:compare-levels-gt", "defmacro m, do: :logger.compare_levels(:error, :info)"),
            macro("native:compare-levels-eq", "defmacro m, do: :logger.compare_levels(:info, :info)"),
            macro("native:compare-levels-none", "defmacro m, do: :logger.compare_levels(:none, :all)"),
            macro("native:compare-levels-all", "defmacro m, do: :logger.compare_levels(:all, :emergency)"),
            macro("native:compare-levels-badarg-same", "defmacro m, do: :logger.compare_levels(:a, :a)"),
            macro("native:compare-levels-badarg", "defmacro m, do: :logger.compare_levels(:info, :a)"),
            macro("native:compare-levels-badarg-first", "defmacro m, do: :logger.compare_levels(:a, :info)"),
            // Three parts that share one 8 MiB binary, and a list of 2^21 empty lists, whose parts share one another.
            macro(
                "native:iolist-to-binary-past-the-bitstring-limit",
                """
                defmacro m, do: byte_size(:erlang.iolist_to_binary(List.duplicate(grow("a", 23), 3)))

                defp grow(b, 0), do: b
                defp grow(b, n), do: grow(b <> b, n - 1)
                """,
                pins = DECLINED,
            ),
            macro(
                "native:characters-to-binary-past-the-bitstring-limit",
                """
                defmacro m, do: byte_size(:unicode.characters_to_binary(List.duplicate(grow("a", 23), 3)))

                defp grow(b, 0), do: b
                defp grow(b, n), do: grow(b <> b, n - 1)
                """,
                pins = DECLINED,
            ),
            macro(
                "native:iolist-to-binary-past-the-node-limit",
                """
                defmacro m, do: :erlang.iolist_to_binary(nest([], 21))

                defp nest(x, 0), do: x
                defp nest(x, n), do: nest([x, x], n - 1)
                """,
                pins = DECLINED,
            ),
            macro(
                "native:characters-to-binary-past-the-node-limit",
                """
                defmacro m, do: :unicode.characters_to_binary(nest([], 21))

                defp nest(x, 0), do: x
                defp nest(x, n), do: nest([x, x], n - 1)
                """,
                pins = DECLINED,
            ),
            macro(
                "native:bitwise",
                """
                defmacro m do
                  [
                    :erlang.band(12, -6),
                    :erlang.bor(12, 10),
                    :erlang.bxor(-12, 10),
                    :erlang.bnot(5),
                    :erlang.bsl(1, 70),
                    :erlang.bsl(-5, -1),
                    :erlang.bsr(-9, 1),
                    :erlang.bsr(-5, :erlang.bsl(1, 100)),
                    :erlang.bsl(0, :erlang.bsl(1, 100))
                  ]
                end
                """,
            ),
            macro("native:bitwise-badarith", "defmacro m, do: :erlang.band(1, 1.0)"),
            macro("native:bnot-badarith", "defmacro m, do: :erlang.bnot(:a)"),
            macro("native:bsl-system-limit", "defmacro m, do: :erlang.bsl(1, :erlang.bsl(1, 64))"),
            // Past the integer size limit from OTP 26.0.2, within the one before it; below 26.0.2 it depends on the patch release.
            macro(
                "native:bsl-between-limits",
                "defmacro m, do: :erlang.bsl(1, 5_000_000) > 0",
                pins = DECLINED_BEFORE_4_MBIT,
            ),
            macro("native:binary-part", """defmacro m, do: [:erlang.binary_part("abc", 3, -2), :erlang.binary_part("abc", 0, 0)]"""),
            macro("native:binary-part-badarg", """defmacro m, do: :erlang.binary_part("abc", 1, 3)"""),
            macro("native:binary-part-bitstring", "defmacro m, do: :erlang.binary_part(<<1, 2::4>>, 0, 1)"),
            macro("native:binary-part-bitstring-tail", "defmacro m, do: :erlang.binary_part(<<1, 2::4>>, 1, 1)"),
            macro(
                "native:gc-list",
                "defmacro m, do: Macro.escape(for l <- [[], [97], [97, 98], [13, 10, 120], [97, 769, 98]], do: :unicode_util.gc(l))",
            ),
            // A cluster that ends the binary: before OTP 25.0-rc3, an empty tail is dropped.
            macro(
                "native:gc-binary",
                """
                defmacro m do
                  for b <- [<<>>, "a", "ab", "a\u0301b", "\r\n", "\r\nx", "\u00e9a", "\u00e9", "p"] do
                    Macro.escape(:unicode_util.gc(b))
                  end
                end
                """,
            ),
            macro("native:gc-control", "defmacro m, do: Macro.escape(for b <- [\"\\n\", \"\\r\"], do: :unicode_util.gc(b))"),
            // U+0600, a Prepend, which ends only a cluster of Prepends.
            macro(
                "native:gc-prepend",
                """
                defmacro m do
                  for b <- [<<216, 128>>, <<216, 128, 216, 128>>, <<216, 128, 97>>, <<216, 128, 10>>] do
                    Macro.escape(:unicode_util.gc(b))
                  end
                end
                """,
            ),
            macro(
                "native:gc-invalid-first",
                """
                defmacro m do
                  for b <- [<<255>>, <<255, 97>>, <<195>>, <<237, 160, 128>>], do: Macro.escape(:unicode_util.gc(b))
                end
                """,
            ),
            macro("native:gc-invalid-later", "defmacro m, do: Macro.escape(:unicode_util.gc(<<97, 204, 129, 98, 255>>))"),
            // Clusters of more than 64 bytes, and one followed by a code point that straddles the 64th.
            macro(
                "native:gc-long-cluster",
                """
                defmacro m do
                  for b <- ["e${ACUTE.repeat(40)}x", "e${ACUTE.repeat(40)}", "e${ACUTE.repeat(31)}\u00e9"] do
                    Macro.escape(:unicode_util.gc(b))
                  end
                end
                """,
            ),
            macro(
                "native:gc-invalid-after-long-cluster",
                "defmacro m, do: Macro.escape(:unicode_util.gc(\"e${ACUTE.repeat(40)}\" <> <<255>>))",
                pins = DECLINED,
            ),
            macro(
                "native:gc-invalid-after-cluster",
                "defmacro m, do: Macro.escape(:unicode_util.gc(<<97, 204, 129, 255>>))",
                pins = DECLINED,
            ),
            macro(
                "native:gc-invalid-after-code-point",
                "defmacro m, do: Macro.escape(:unicode_util.gc(<<97, 255>>))",
                pins = DECLINED,
            ),
            // What the tokenizer's confusable check of `é_ü` and `名前` normalises: binaries.
            macro(
                "native:gc-chardata",
                """
                defmacro m do
                  for l <- [
                        [<<101>>, <<204, 129>>, <<95>>, <<117>>, <<204, 136>>],
                        [<<>>, <<95>>, <<117>>, <<204, 136>>],
                        [<<>>, <<117>>, <<204, 136>>],
                        [<<229, 144, 141>>, <<229, 137, 141>>],
                        [<<>>, <<229, 137, 141>>]
                      ] do
                    Macro.escape(:unicode_util.gc(l))
                  end
                end
                """,
            ),
            // The same check of `аb`, `сахар`, `размер` and `вы`, with letters whose prototypes are lists.
            macro(
                "native:gc-prototype-lists",
                """
                defmacro m do
                  for l <- [
                        [[97], <<98>>],
                        [[99], [97], [120], [97], [112]],
                        [97, 120, 97, [112]],
                        [120, 97, [112]],
                        [97, [112]],
                        [[112], [97], [604], [653], [101], [112]],
                        [97, 604, 653, [101], [112]],
                        [604, 653, [101], [112]],
                        [653, [101], [112]],
                        [[101], [112]],
                        [[665], [389, 105]]
                      ] do
                    Macro.escape(:unicode_util.gc(l))
                  end
                end
                """,
            ),
            macro("native:gc-nested", "defmacro m, do: Macro.escape(:unicode_util.gc([[97], 98]))"),
            macro("native:gc-binary-tail", "defmacro m, do: Macro.escape(:unicode_util.gc([13 | \"x\"]))", pins = DECLINED),
            macro("native:gc-binary-element", "defmacro m, do: Macro.escape(:unicode_util.gc([97, \"b\"]))"),
            macro("native:gc-surrogate", "defmacro m, do: Macro.escape(:unicode_util.gc([55296]))", pins = DECLINED),
            macro("native:gc-not-a-code-point", "defmacro m, do: Macro.escape(:unicode_util.gc([1114112]))", pins = DECLINED),

            // `Macro.expand/2` in the caller's env with only `:function` changed
            macro(
                "env:expand-function",
                """
                defmacro k, do: :k
                defmacro m, do: Macro.expand(quote(do: {row}.k()), %{__CALLER__ | function: {:g, 0}})
                """,
            ),
            macro(
                "env:expand-function-read",
                """
                defmacro f, do: Macro.escape(__CALLER__.function)
                defmacro m, do: Macro.expand(quote(do: {row}.f()), %{__CALLER__ | function: {:g, 0}})
                """,
            ),
            macro(
                "env:expand-function-nil",
                """
                defmacro f, do: Macro.escape(__CALLER__.function)
                defmacro m, do: Macro.expand(quote(do: {row}.f()), %{__CALLER__ | function: nil})
                """,
            ),
            macro(
                "env:expand-function-map-put",
                """
                defmacro f, do: Macro.escape(__CALLER__.function)
                defmacro m, do: Macro.expand(quote(do: {row}.f()), Map.put(__CALLER__, :function, {:g, 1}))
                """,
            ),
            macro(
                "env:expand-function-other-key",
                """
                defmacro f, do: Macro.escape(__CALLER__.function)
                defmacro m, do: Macro.expand(quote(do: {row}.f()), %{__CALLER__ | file: "other.ex"})
                """,
                pins = DECLINED,
            ),
            // With only `:line` changed: from 1.17 the macro runs at that line, before at the quoted call's, which has none.
            macro(
                "env:expand-line",
                """
                defmacro l, do: __CALLER__.line
                defmacro m, do: Macro.expand(quote(do: {row}.l()), %{__CALLER__ | line: 7})
                """,
            ),
            macro(
                "env:expand-line-function",
                """
                defmacro f, do: Macro.escape(__CALLER__.function)
                defmacro m, do: Macro.expand(quote(do: {row}.f()), %{__CALLER__ | line: 7})
                """,
            ),
            macro(
                "env:expand-line-and-function",
                """
                defmacro f, do: Macro.escape({__CALLER__.line, __CALLER__.function})
                defmacro m, do: Macro.expand(quote(do: {row}.f()), %{__CALLER__ | line: 7, function: {:g, 0}})
                """,
            ),
            macro(
                "env:expand-line-not-an-integer",
                """
                defmacro l, do: :ok
                defmacro m, do: Macro.expand(quote(do: {row}.l()), %{__CALLER__ | line: :x})
                """,
                pins = DECLINED,
            ),
            // The quoted call has no line: from 1.17 the macro runs at the env's, before at the call's.
            macro(
                "env:expand-caller-line",
                """
                defmacro l, do: __CALLER__.line == 0
                defmacro m, do: Macro.expand(quote(do: {row}.l()), __CALLER__)
                """,
            ),

            // The natives: paths, as the host's OS gives them, which is how the Elixir these rows are compared with answers;
            // the other OSes are pinned by `testAnOsType*` and `FilenameTest`.
            macro(
                "native:binary-split",
                """
                defmacro m do
                  Macro.escape([
                    :binary.split("/a//b/c", "/", [:global]),
                    :binary.split("a/b/c", "/", []),
                    :binary.split("a/b\\c", ["/", "\\"], [:global]),
                    :binary.split("abc", "x", [:global]),
                    :binary.split("", "/", [:global]),
                    :binary.split("aaa", "aa", [:global]),
                    :binary.split("abcd", ["ab", "abc"], [])
                  ])
                end
                """,
            ),
            macro("native:binary-split-trim", "defmacro m, do: Macro.escape(:binary.split(\"a/b/\", \"/\", [:trim]))", pins = DECLINED),
            macro("native:binary-split-list-subject", "defmacro m, do: Macro.escape(:binary.split(~c\"a/b\", \"/\", []))", pins = DECLINED),
            // The earliest match wins, then the longest of those starting there, and `matches/2`'s don't overlap.
            macro(
                "native:binary-matches",
                """
                defmacro m do
                  Macro.escape([
                    :binary.matches("abcabc", "bc"),
                    :binary.matches("abcde", ["cd", "bcde"]),
                    :binary.matches("abcd", ["ab", "abc"]),
                    :binary.matches("aaaa", "aa"),
                    :binary.matches("abc", "x"),
                    :binary.matches("", "a"),
                    :binary.matches("a\"b\\c", ["\"", "\\"])
                  ])
                end
                """,
            ),
            macro(
                "native:binary-match",
                """
                defmacro m do
                  Macro.escape([
                    :binary.match("abcabc", "bc"),
                    :binary.match("abcde", ["cd", "bcde"]),
                    :binary.match("abcd", ["ab", "abc"]),
                    :binary.match("abc", "x"),
                    :binary.match("", "a")
                  ])
                end
                """,
            ),
            macro("native:binary-matches-empty-pattern", "defmacro m, do: Macro.escape(:binary.matches(\"abc\", \"\"))", pins = DECLINED),
            macro("native:binary-match-no-patterns", "defmacro m, do: Macro.escape(:binary.match(\"abc\", []))", pins = DECLINED),
            macro("native:binary-matches-list-subject", "defmacro m, do: Macro.escape(:binary.matches(~c\"abc\", \"b\"))", pins = DECLINED),
            macro("native:binary-match-atom-pattern", "defmacro m, do: Macro.escape(:binary.match(\"abc\", :b))", pins = DECLINED),
            macro(
                "native:binary-split-trim-all",
                """
                defmacro m do
                  Macro.escape([
                    :binary.split("/a//b/", "/", [:trim_all]),
                    :binary.split("/a//b/", "/", [:global, :trim_all]),
                    :binary.split("/a//b/", "/", [:trim_all, :global]),
                    :binary.split("//", "/", [:global, :trim_all]),
                    :binary.split("", "/", [:trim_all]),
                    :binary.split("", "/", [:global, :trim_all]),
                    :binary.split("a,b;", [",", ";"], [:trim_all, :global, :trim_all]),
                    String.split(" a  b ", " ", trim: true)
                  ])
                end
                """,
            ),
            macro("native:binary-split-trim-and-trim-all", "defmacro m, do: Macro.escape(:binary.split(\"a/\", \"/\", [:trim, :trim_all]))", pins = DECLINED),
            macro("native:binary-split-scope", "defmacro m, do: Macro.escape(:binary.split(\"a/b\", \"/\", [{:scope, {0, 2}}]))", pins = DECLINED),
            macro(
                "native:binary-split-no-options",
                "defmacro m, do: Macro.escape([:binary.split(\"a/b/c\", \"/\"), :binary.split(\"ab/\", :binary.compile_pattern([\"/\", \"b\"])), :binary.split(\"\", \"/\")])",
            ),
            // A compiled pattern is tagged as Erlang tags it, `bm` for one binary and `ac` for several, and read by each
            // function a pattern is given to.
            macro(
                "native:binary-compile-pattern",
                """
                defmacro m do
                  one = :binary.compile_pattern("/")
                  several = :binary.compile_pattern(["/", "\\"])
                  single = :binary.compile_pattern(["/"])

                  Macro.escape([
                    elem(one, 0),
                    elem(several, 0),
                    elem(single, 0),
                    is_tuple(one),
                    :binary.split("a/b\\c", several, [:global]),
                    :binary.split("a/b", one, []),
                    :binary.split("/a/", single, [:global, :trim_all]),
                    :binary.matches("a/b/c", single),
                    :binary.match("a\\b", several)
                  ])
                end
                """,
            ),
            macro("native:binary-compile-pattern-empty", "defmacro m, do: :binary.compile_pattern(\"\")"),
            macro("native:binary-compile-pattern-no-patterns", "defmacro m, do: :binary.compile_pattern([])"),
            macro("native:binary-compile-pattern-an-empty-one", "defmacro m, do: :binary.compile_pattern([\"a\", \"\"])"),
            macro("native:binary-compile-pattern-atom", "defmacro m, do: :binary.compile_pattern(:a)"),
            macro("native:binary-compile-pattern-improper", "defmacro m, do: :binary.compile_pattern([\"a\" | \"b\"])"),
            macro("native:binary-compile-pattern-bitstring", "defmacro m, do: :binary.compile_pattern(<<1::4>>)"),
            macro("native:binary-compile-pattern-integer", "defmacro m, do: :binary.compile_pattern([1])"),
            // Only `compile_pattern/1`'s own tuple is a compiled pattern: one built by hand, or tagged for the other kind,
            // isn't.
            macro("native:binary-split-hand-built-bm", "defmacro m, do: Macro.escape(:binary.split(\"a/b\", {:bm, \"/\"}))"),
            macro("native:binary-split-hand-built-ac", "defmacro m, do: Macro.escape(:binary.split(\"a/b\", {:ac, [\"/\", \"b\"]}))"),
            macro(
                "native:binary-split-retagged-pattern",
                "defmacro m, do: Macro.escape(:binary.split(\"a/b\", {:ac, elem(:binary.compile_pattern(\"/\"), 1)}))",
            ),
            // `sets` at version 2, the one `MapSet` asks for: a map whose keys are compared exactly, so `1.0` isn't `1`.
            macro(
                "native:sets",
                """
                defmacro m do
                  s = :sets.from_list([3, 1, 2, 1], version: 2)
                  t = :sets.add_element(1.0, :sets.add_element(4, s))

                  Macro.escape([
                    :sets.new(version: 2),
                    s,
                    t,
                    :sets.del_element(1, t),
                    :sets.del_element(9, t),
                    :sets.is_element(1, t),
                    :sets.is_element(1.0, s),
                    :sets.size(t),
                    :sets.to_list(t),
                    :sets.union(s, :sets.from_list([5, 1.0], version: 2))
                  ])
                end
                """,
            ),
            macro(
                "native:map-set",
                """
                defmacro m do
                  set = MapSet.new([2, 1]) |> MapSet.put(3) |> MapSet.delete(2)

                  [MapSet.member?(set, 3), MapSet.size(set), MapSet.to_list(set), MapSet.to_list(MapSet.union(set, MapSet.new([4])))]
                end
                """,
            ),
            // A key is removed where it is exactly equal, so `1.0` leaves `1`.
            macro(
                "native:maps-remove",
                "defmacro m, do: Macro.escape([:maps.remove(:a, %{a: 1, b: 2}), :maps.remove(:c, %{a: 1}), :maps.remove(1.0, %{1 => :x}), Map.delete(%{}, :a)])",
            ),
            macro("native:maps-remove-not-a-map", "defmacro m, do: :maps.remove(:a, :b)"),
            // Each key once, exactly equal, so `1.0` and `1` are two.
            macro("native:maps-from-keys", "defmacro m, do: Macro.escape([:maps.from_keys([:b, :a, :b], 0), :maps.from_keys([], 0), :maps.from_keys([1, 1.0], :x)])"),
            macro("native:maps-from-keys-improper", "defmacro m, do: :maps.from_keys([:a | :b], 0)"),
            // Erlang's order of a map's keys past 32 is its hash's.
            macro(
                "native:sets-to-list-past-32",
                "defmacro m, do: :sets.to_list(:sets.from_list(Enum.to_list(1..33), version: 2))",
                pins = DECLINED,
            ),
            macro("native:sets-size-not-a-set", "defmacro m, do: :sets.size(:a)"),
            macro("native:sets-from-list-improper", "defmacro m, do: :sets.from_list([:a | :b], version: 2)"),
            macro("native:sets-add-element-not-a-set", "defmacro m, do: :sets.add_element(1, :a)"),
            macro("native:sets-del-element-not-a-set", "defmacro m, do: :sets.del_element(1, :a)"),
            macro("native:sets-is-element-not-a-set", "defmacro m, do: :sets.is_element(1, :a)"),
            macro("native:sets-to-list-not-a-set", "defmacro m, do: :sets.to_list(:a)"),
            // Any other options or set runs `sets`' clauses: a version 1 set, a tuple, on every leg.
            macro("native:sets-new-version-1", "defmacro m, do: Macro.escape(:sets.new(version: 1))"),
            macro(
                "native:sets-version-1-size-and-to-list",
                """
                defmacro m do
                  s = :sets.new(version: 1)
                  [:sets.size(s), :sets.to_list(s)]
                end
                """,
            ),
            // From OTP 28 version 2 is the default; before, adding an element to a version 1 set hashes it with
            // `erlang:phash/2`, which has no native.
            macro("native:sets-new-default", "defmacro m, do: Macro.escape(:sets.new([]))"),
            macro(
                "native:sets-from-list-default",
                "defmacro m, do: Macro.escape(:sets.from_list([:a], []))",
                pins = { _, level -> OPAQUE.takeIf { level.otp!! < OTP_28 } },
            ),
            macro("native:sets-add-element-of-a-tuple", "defmacro m, do: :sets.add_element(1, {:set})"),
            macro("native:sets-del-element-of-a-tuple", "defmacro m, do: :sets.del_element(1, {:set})"),
            macro("native:sets-is-element-of-a-tuple", "defmacro m, do: :sets.is_element(1, {:set})"),
            macro("native:sets-size-of-a-tuple", "defmacro m, do: :sets.size({:set})"),
            macro("native:sets-to-list-of-a-tuple", "defmacro m, do: :sets.to_list({:set})"),
            macro("native:sets-union-with-a-tuple", "defmacro m, do: :sets.union(%{}, {:set})"),
            macro("native:unzip", "defmacro m, do: Macro.escape([:lists.unzip([{1, :a}, {2, :b}]), :lists.unzip([])])"),
            macro("native:unzip-non-pair", "defmacro m, do: :lists.unzip([{1, :a}, {1, 2, 3}])"),
            // `unzip/3` stops at the first element that isn't a pair, never reading the binary past it.
            macro("native:unzip-non-pair-before-unknown", "defmacro m, do: :lists.unzip([:bad, Kernel.inspect(12)])"),
            macro("native:unzip-improper", "defmacro m, do: :lists.unzip([{1, :a} | :b])"),
            macro("native:unzip-non-list", "defmacro m, do: :lists.unzip(:a)"),
            macro("native:duplicate", "defmacro m, do: Macro.escape([:lists.duplicate(3, :a), :lists.duplicate(0, :a), List.duplicate(\"x\", 2)])"),
            macro("native:duplicate-negative", "defmacro m, do: :lists.duplicate(-1, :a)"),
            macro("native:duplicate-negative-past-a-long", "defmacro m, do: :lists.duplicate(-18_446_744_073_709_551_617, :a)"),
            macro("native:duplicate-float", "defmacro m, do: :lists.duplicate(1.0, :a)"),
            macro("native:duplicate-past-the-node-limit", "defmacro m, do: length(:lists.duplicate(2_000_000, :a))", pins = DECLINED),
            macro(
                "native:make-fun",
                """
                defmacro m do
                  f = :erlang.make_fun(Kernel, :+, 2)

                  [
                    is_function(f, 2),
                    f.(1, 2),
                    :erlang.make_fun(Enum, :count, 1) == (&Enum.count/1),
                    Function.capture(Enum, :count, 1).([1]),
                    is_function(:erlang.make_fun(M, :f, 255), 255),
                    is_function(:erlang.make_fun(M, :f, 0), 0)
                  ]
                end
                """,
            ),
            macro("native:make-fun-module-not-atom", "defmacro m, do: :erlang.make_fun(\"Kernel\", :+, 2)"),
            macro("native:make-fun-name-not-atom", "defmacro m, do: :erlang.make_fun(Kernel, \"+\", 2)"),
            macro("native:make-fun-negative-arity", "defmacro m, do: :erlang.make_fun(Kernel, :+, -1)"),
            macro("native:make-fun-arity-past-255", "defmacro m, do: :erlang.make_fun(Kernel, :+, 256)"),
            macro("native:make-fun-arity-past-a-long", "defmacro m, do: :erlang.make_fun(Kernel, :+, 18_446_744_073_709_551_616)"),
            macro("native:make-fun-float-arity", "defmacro m, do: :erlang.make_fun(Kernel, :+, 2.0)"),
            macro(
                "native:filename-dirname",
                """
                defmacro m do
                  Macro.escape([
                    :filename.dirname("/a/b/c.ex"),
                    :filename.dirname("c.ex"),
                    :filename.dirname("/c.ex"),
                    :filename.dirname("/a/b/"),
                    :filename.dirname("/a//b/c.ex"),
                    :filename.dirname("c:/a/c.ex"),
                    :filename.dirname(""),
                    :filename.dirname("/")
                  ])
                end
                """,
            ),
            macro("native:filename-dirname-list", "defmacro m, do: Macro.escape(:filename.dirname(~c\"/a/b\"))", pins = DECLINED),
            macro(
                "native:filename-basename",
                """
                defmacro m do
                  Macro.escape([
                    :filename.basename("/a/b/c.ex"),
                    :filename.basename("/a/b/"),
                    :filename.basename("c"),
                    :filename.basename(""),
                    :filename.basename("/"),
                    :filename.basename("/a/b/c.ex", ".ex"),
                    :filename.basename("/a/b/c.exs", ".ex"),
                    :filename.basename("/a/x", ".long"),
                    :filename.basename("/a/b/c.ex", ~c".ex"),
                    :filename.basename("/a/b/", ""),
                    :filename.basename(".ex", ".ex")
                  ])
                end
                """,
            ),
            macro("native:filename-basename-list", "defmacro m, do: Macro.escape(:filename.basename(~c\"/a/b\"))", pins = DECLINED),
            macro("native:filename-basename-list-name", "defmacro m, do: Macro.escape(:filename.basename(~c\"/a/b.ex\", \".ex\"))", pins = DECLINED),
            macro(
                "native:filename-split",
                """
                defmacro m do
                  Macro.escape([
                    :filename.split("/src/lib/t.eex"),
                    :filename.split("a//b/"),
                    :filename.split(""),
                    :filename.split("/"),
                    :filename.split("rel/x"),
                    :filename.split("c:/a\\b"),
                    :filename.split("//server/share/a.ex")
                  ])
                end
                """,
            ),
            macro("native:filename-split-list", "defmacro m, do: Macro.escape(:filename.split(~c\"/a/b\"))", pins = DECLINED),
            // `filename:extension/1` and `rootname/1,2` read a binary's bytes or a list's characters, `flatten/1` first
            // taking a list's nested lists and atoms into it.
            macro(
                "native:filename-extension",
                """
                defmacro m do
                  Macro.escape([
                    :filename.extension("/a/b.ex"),
                    :filename.extension("a.tar.gz"),
                    :filename.extension("a"),
                    :filename.extension(".bashrc"),
                    :filename.extension("/a.b/c"),
                    :filename.extension("a."),
                    :filename.extension(""),
                    :filename.extension("/a/.ex"),
                    :filename.extension("a..b"),
                    :filename.extension(".."),
                    :filename.extension("a\\b.c"),
                    :filename.extension(~c"/a/b.ex"),
                    :filename.extension(~c"/a.b/c"),
                    :filename.extension(~c".bashrc"),
                    :filename.extension([~c"/a", [~c"/b"], ~c".ex"]),
                    :filename.extension([:a, ~c".ex"]),
                    :filename.extension(:"a.ex"),
                    :filename.extension([?a | :".b"]),
                    :filename.extension([0x1F600, ?., 0x1F600]),
                    :filename.extension([]),
                    Path.extname("lib/x.html.heex")
                  ])
                end
                """,
            ),
            macro("native:filename-extension-binary-in-list", caught(":filename.extension([~c\"a\", \".ex\"])")),
            macro("native:filename-extension-integer", caught(":filename.extension(1)")),
            macro("native:filename-extension-improper", caught(":filename.extension([?a | 1])")),
            // A nest sharing its parts is walked once for each path through it, so past `COPY_NODES` visits it declines.
            macro(
                "native:filename-extension-shared-nest",
                "defmacro m, do: :filename.extension(Enum.reduce(1..21, [], fn _, a -> [a, a] end))",
                pins = DECLINED,
            ),
            macro(
                "native:filename-rootname",
                """
                defmacro m do
                  Macro.escape([
                    :filename.rootname("/a/b.ex"),
                    :filename.rootname("a.tar.gz"),
                    :filename.rootname("/a.b/c"),
                    :filename.rootname(".bashrc"),
                    :filename.rootname("/a/.bashrc"),
                    :filename.rootname("a."),
                    :filename.rootname(""),
                    :filename.rootname("a/b.c/"),
                    :filename.rootname("a\\b.c"),
                    :filename.rootname("a.b\\c"),
                    :filename.rootname(~c"/a/b.ex"),
                    :filename.rootname([~c"a", :".b"]),
                    :filename.rootname(:"a.b"),
                    :filename.rootname([0x1F600, ?., ?b]),
                    Path.rootname("lib/x.html.heex")
                  ])
                end
                """,
            ),
            macro(
                "native:filename-rootname-2",
                """
                defmacro m do
                  Macro.escape([
                    :filename.rootname("/a/b.ex", ".ex"),
                    :filename.rootname("/a/b.exs", ".ex"),
                    :filename.rootname("/a/.ex", ".ex"),
                    :filename.rootname(".ex", ".ex"),
                    :filename.rootname("a.ex", ""),
                    :filename.rootname("a\\.ex", ".ex"),
                    :filename.rootname("/a/b.ex", ~c".ex"),
                    :filename.rootname(~c"/a/b.ex", ".ex"),
                    :filename.rootname(~c"/a/b.ex", ~c".ex"),
                    :filename.rootname([~c"/a", ~c"/b.ex"], [:".ex"]),
                    :filename.rootname(~c"/a/.ex", ~c".ex"),
                    :filename.rootname(~c"ab", ~c"ab"),
                    :filename.rootname(:"a.ex", :".ex"),
                    Path.rootname("lib/x.html.heex", ".heex")
                  ])
                end
                """,
            ),
            macro("native:filename-rootname-integer", caught(":filename.rootname(1)")),
            macro("native:filename-rootname-2-integer-extension", caught(":filename.rootname(\"a\", 1)")),
            macro("native:filename-rootname-2-binary-in-list", caught(":filename.rootname(~c\"a\", [\".b\"])")),
            macro("native:filename-rootname-2-list-name-not-a-character", caught(":filename.rootname([0x110000], \".b\")")),
            // A list's characters past ASCII encode by `file:native_name_encoding/0`, which the expander doesn't read.
            macro("native:filename-rootname-2-unicode-list", "defmacro m, do: :filename.rootname(\"a.é\", ~c\".é\")", pins = DECLINED),
            // So do a binary's bytes past ASCII, alone or with the next binary's.
            macro("native:filename-rootname-2-binary-past-ascii", "defmacro m, do: :filename.rootname(\"a\", [<<0xC3>>])", pins = DECLINED),
            macro("native:filename-rootname-2-binaries-past-ascii", "defmacro m, do: :filename.rootname(\"a\", [<<0xC3>>, <<0xA9>>])", pins = DECLINED),
            // The natives: files, read from the files the test's run reads by path, which are the project's.
            macro(
                "native:file-read-file",
                """
                defmacro m do
                  Macro.escape([
                    :file.read_file("$FILES/text.txt"),
                    :file.read_file("$FILES/bytes.bin"),
                    :file.read_file("$FILES/missing.txt"),
                    :file.read_file("$FILES/tree"),
                    :file.read_file(~c"$FILES/text.txt"),
                    :file.read_file(:"$FILES/text.txt"),
                    :file.read_file([~c"$FILES", [~c"/text.txt"]]),
                    :file.read_file([~c"$FILES" | :"/text.txt"]),
                    :file.read_file(1),
                    :file.read_file([~c"$FILES", "/text.txt"]),
                    File.read("$FILES/text.txt"),
                    File.read("$FILES/missing.txt"),
                    File.read!("$FILES/text.txt")
                  ])
                end
                """,
            ),
            macro("native:file-read-bang-missing", "defmacro m, do: Macro.escape(${caughtIn("File.read!(\"$FILES/missing.txt\")")})", unordered = true),
            macro("native:file-read-bang-directory", "defmacro m, do: Macro.escape(${caughtIn("File.read!(\"$FILES/tree\")")})", unordered = true),
            // The OS resolves the path: on Windows from its text alone; elsewhere a `.` or `..` needs a directory before
            // it, and a `..` takes the directory's parent.
            macro(
                "native:file-read-file-resolved",
                """
                defmacro m do
                  Macro.escape([
                    :file.read_file("$FILES/missing.txt/x"),
                    :file.read_file("$FILES/missing.txt/.."),
                    :file.read_file("$FILES/tree/../text.txt"),
                    :file.read_file("$FILES/tree/./../text.txt"),
                    :file.read_file("$FILES//text.txt"),
                    :file.read_file("$FILES/text.txt/."),
                    :file.read_file("$FILES/text.txt/.."),
                    :file.read_file("")
                  ])
                end
                """,
            ),
            // Elsewhere than Windows, a name or a separator after a file isn't a directory.
            macro(
                "native:file-read-file-not-a-directory",
                """
                defmacro m do
                  Macro.escape([
                    :file.read_file("$FILES/text.txt/"),
                    :file.read_file("$FILES/text.txt/x"),
                    :file.read_file("$FILES/text.txt/x/y"),
                    :file.read_file("$FILES/missing.txt/"),
                    :file.read_file("$FILES/tree/")
                  ])
                end
                """,
                pins = DECLINED_ON_WINDOWS,
            ),
            // A trailing separator takes only a directory, but on Windows, which takes it off.
            macro(
                "native:file-read-file-trailing-separator",
                "defmacro m, do: Macro.escape([:file.read_file(\"$FILES/text.txt/\"), :file.read_file(\"$FILES/tree/\")])",
            ),
            // A binary name holding a NUL is `badarg` but on Windows, which takes trailing NULs; a charlist's is `badarg` on every OS.
            macro(
                "native:file-read-file-nul",
                "defmacro m, do: Macro.escape([:file.read_file(\"$FILES/text.txt\\0\"), :file.read_file(\"$FILES/te\\0xt.txt\")])",
                pins = DECLINED_ON_WINDOWS,
            ),
            macro("native:file-read-file-nul-charlist", "defmacro m, do: Macro.escape(:file.read_file(~c\"$FILES/text.txt\\0\"))"),
            // Windows may trim a part's trailing dots and spaces, and takes a device's name as the device, as it resolves a name.
            macro(
                "native:file-read-file-unread",
                """
                defmacro m do
                  Macro.escape([:file.read_file("$FILES/text.txt."), :file.read_file("$FILES/tree./a.ex"), :file.read_file("$FILES/text.txt "), :file.read_file("$FILES/nul")])
                end
                """,
                pins = DECLINED_ON_WINDOWS,
            ),
            // `File.exists?/1` reads the path as `file:read_file_info/1` does, resolved as the OS resolves it.
            macro(
                "native:file-exists-resolved",
                """
                defmacro m do
                  [
                    File.exists?("$FILES/tree/.."),
                    File.exists?("$FILES/tree/./a.ex"),
                    File.exists?("$FILES/missing.txt/.."),
                    File.exists?("$FILES/text.txt/.."),
                    File.exists?("$FILES/text.txt/x"),
                    File.exists?("")
                  ]
                end
                """,
            ),
            macro(
                "native:file-exists-trailing-separator",
                "defmacro m, do: [File.exists?(\"$FILES/tree/\"), File.exists?(\"$FILES/text.txt/\"), File.exists?(\"$FILES/missing.txt/\")]",
            ),
            macro("native:file-exists-nul", "defmacro m, do: File.exists?(\"$FILES/text.txt\\0\")", pins = DECLINED_ON_WINDOWS),
            // A name's bytes that aren't UTF-8 name a file the VFS can't look up.
            macro("native:file-exists-not-utf8", "defmacro m, do: File.exists?(<<0xFF>>)", pins = DECLINED),
            macro(
                "native:file-exists-not-a-directory",
                "defmacro m, do: [File.exists?(\"$FILES/text.txt/\"), File.exists?(\"$FILES/tree/\")]",
            ),
            macro(
                "native:file-read-file-2",
                """
                defmacro m do
                  Macro.escape([
                    :file.read_file("$FILES/text.txt", []),
                    :file.read_file("$FILES/text.txt", [:raw]),
                    :file.read_file("$FILES/missing.txt", [:raw]),
                    :file.read_file(~c"$FILES/tree", []),
                    :file.read_file(1, []),
                    :file.read_file(1, [:raw])
                  ])
                end
                """,
                legs = READ_FILE_TAKES_OPTIONS::isSufficient,
            ),
            macro(
                "native:file-read-file-2-not-a-list",
                caught(":file.read_file(\"$FILES/text.txt\", :raw)"),
                legs = READ_FILE_TAKES_OPTIONS::isSufficient,
            ),
            macro(
                "native:file-read-file-2-other-option",
                """
                defmacro m do
                  Macro.escape([
                    :file.read_file("$FILES/text.txt", [:binary]),
                    :file.read_file("$FILES/text.txt", [:binary, {:error, :given}, :raw]),
                    :file.read_file("$FILES/missing.txt", [{:error, :given}])
                  ])
                end
                """,
                legs = READ_FILE_TAKES_OPTIONS::isSufficient,
            ),
            macro(
                "native:file-read-file-2-improper",
                caught(":file.read_file(\"$FILES/text.txt\", [:raw | :binary])"),
                legs = READ_FILE_TAKES_OPTIONS::isSufficient,
            ),
            macro(
                "native:file-read-file-2-before-options",
                "defmacro m, do: :file.read_file(\"$FILES/text.txt\", [])",
                legs = { !READ_FILE_TAKES_OPTIONS.isSufficient(it) },
            ),
            // `filelib:wildcard/1,2` lists each directory a part of the pattern reaches, `Path.wildcard/2` through
            // `Path.Wildcard`, which leaves out a name starting with a dot, unless `match_dot: true`.
            macro(
                "native:filelib-wildcard",
                """
                defmacro m do
                  Macro.escape([
                    :filelib.wildcard(~c"$FILES/tree/*.ex"),
                    Path.wildcard("$FILES/tree/*.ex"),
                    Path.wildcard("$FILES/tree/*.ex", match_dot: true),
                    Path.wildcard("$FILES/tree/*"),
                    Path.wildcard("$FILES/tree/**/*.po"),
                    Path.wildcard("$FILES/tree/**/*.po", match_dot: true),
                    Path.wildcard("$FILES/tree/**"),
                    Path.wildcard("$FILES/tree/sub/**/*.po"),
                    Path.wildcard("$FILES/tree/**.ex"),
                    Path.wildcard("$FILES/tree/**/deep"),
                    Path.wildcard("$FILES/tree/{a,b}.ex*"),
                    Path.wildcard("$FILES/tree/*.{ex,exs}"),
                    Path.wildcard("$FILES/tree/{a,B}{.ex,.exs}"),
                    Path.wildcard("$FILES/tree/?.ex"),
                    Path.wildcard("$FILES/tree/[a-b].ex"),
                    Path.wildcard("$FILES/tree/[]a].ex"),
                    Path.wildcard("$FILES/tree/[^a].ex"),
                    Path.wildcard("$FILES/tree/\\[x].ex"),
                    Path.wildcard("$FILES/tree/[x].ex"),
                    Path.wildcard("$FILES/tree/[x.ex"),
                    Path.wildcard("$FILES/tree/{y}.ex"),
                    Path.wildcard("$FILES/tree/a.ex"),
                    Path.wildcard("$FILES/tree/missing.ex"),
                    Path.wildcard("$FILES/tree/*/c.ex"),
                    :filelib.wildcard(~c"$FILES/tree/s*/../a.ex"),
                    Path.wildcard("$FILES/tree/a.ex/../*"),
                    Path.wildcard("$FILES/text.txt/*"),
                    Path.wildcard("$FILES//tree/./a*"),
                    Path.wildcard("$FILES/tree/"),
                    Path.wildcard("$FILES/tree/*/"),
                    :filelib.wildcard(~c"$FILES/tree/*.ex", ~c"/elsewhere"),
                    :filelib.wildcard(~c"$FILES/tree/*.ex", :file)
                  ])
                end
                """,
            ),
            // `Path.Wildcard` has `read_file_info/1`, which `filelib` reads at a `..` after a wildcard, from 1.14.3.
            macro("native:filelib-wildcard-dotdot", "defmacro m, do: Path.wildcard(\"$FILES/tree/s*/../a.ex\")"),
            macro("native:filelib-wildcard-unclosed-brace", caught("Path.wildcard(\"$FILES/tree/{a,b.ex\")")),
            macro("native:filelib-wildcard-binary", caught(":filelib.wildcard(\"$FILES/tree/*.ex\")")),
            // `{a,{b,c}}` raises a `case_clause` inside `filelib`.
            macro("native:filelib-wildcard-nested-alternation", "defmacro m, do: Path.wildcard(\"$FILES/tree/{a,{b,c}}.ex\")", pins = DECLINED),
            // After `}`, `filelib` wraps escapes again, so an `@e` there escapes an escape.
            macro("native:filelib-wildcard-escaped-escape", "defmacro m, do: Path.wildcard(\"$FILES/tree/{a}@e\\\\x\")", pins = DECLINED),
            // An absolute pattern doesn't read the working directory it is given.
            macro("native:filelib-wildcard-absolute-from-a-directory-past-ascii", "defmacro m, do: :filelib.wildcard(~c\"$FILES/tree/*.ex\", ~c\"/\u00e9\")"),
            macro("native:filelib-wildcard-other-module", "defmacro m, do: :filelib.wildcard(~c\"$FILES/tree/*.ex\", :erl_prim_loader)", pins = DECLINED),
            // The natives: Elixir's functions
            macro(
                "pure:keyword",
                """
                defmacro m do
                  k = [a: 1, b: 2, a: 3]

                  [
                    Keyword.get(k, :a),
                    Keyword.get(k, :c, :d),
                    Macro.escape(Keyword.fetch(k, :b)),
                    Keyword.fetch(k, :c),
                    Keyword.fetch!(k, :b),
                    Keyword.has_key?(k, :a),
                    Keyword.keyword?(k),
                    Keyword.keyword?([1]),
                    Keyword.delete(k, :a),
                    Keyword.put(k, :a, 4),
                    Keyword.put_new(k, :a, 4),
                    Keyword.put_new(k, :c, 4),
                    Keyword.merge(k, a: 5, d: 6),
                    Keyword.take(k, [:a]),
                    Keyword.drop(k, [:a]),
                    Macro.escape(Keyword.pop(k, :a)),
                    Macro.escape(Keyword.pop(k, :c, :d))
                  ]
                end
                """,
            ),
            macro("pure:keyword-has-key-1-tuple", "defmacro m, do: Keyword.has_key?([{:a}], :a)"),
            macro("pure:keyword-fetch-bang-keyerror", "defmacro m, do: Keyword.fetch!([], :a)"),
            macro(
                "pure:enum",
                """
                defmacro m do
                  [
                    Enum.map([1, 2], fn x -> [x] end),
                    Enum.flat_map([1, 2], fn x -> [x, x] end),
                    Enum.filter([1, 2], fn x -> :erlang.>(x, 1) end),
                    Enum.reject([1, 2], fn x -> :erlang.>(x, 1) end),
                    Enum.reduce([1, 2], 0, fn x, acc -> :erlang.+(x, acc) end),
                    Enum.any?([false, nil]),
                    Enum.any?([1, 2], fn x -> :erlang.>(x, 1) end),
                    Enum.all?([1, nil]),
                    Enum.all?([1, 2], fn x -> :erlang.>(x, 0) end),
                    Enum.member?([1, 2], 2),
                    Enum.concat([1], [2]),
                    Enum.reverse([1, 2])
                  ]
                end
                """,
            ),
            macro(
                "pure:enum-range",
                "defmacro m, do: [Enum.map(1..3, fn x -> x end), Enum.reverse(1..3), Enum.member?(1..3, 2)]",
            ),
            macro(
                "pure:enum-range-lazy",
                "defmacro m, do: [Enum.member?(1..1_000_000_000, 1), Enum.any?(1..1_000_000_000), Enum.all?(1..3)]",
            ),
            macro("pure:enum-map", "defmacro m, do: Enum.map(%{a: 1}, fn {k, _} -> k end)"),
            macro("pure:enum-map-over-a-map-set", "defmacro m, do: Enum.map(MapSet.new([2, 1]), &(&1 * 2))"),
            macro(
                "pure:function-clause-arity",
                """
                defmacro m do
                  for f <- [fn -> Module.concat([1]) end, fn -> Keyword.get(1, :a) end] do
                    try do
                      f.()
                    rescue
                      e in FunctionClauseError -> Macro.escape({e.module, e.function, e.arity})
                    end
                  end
                end
                """,
            ),
            macro(
                "pure:access",
                """
                defmacro m do
                  [
                    Access.get([a: 1], :a),
                    Access.get(%{a: 1}, :a),
                    Access.get(%{a: 1}, :b, :d),
                    Access.get(nil, :a)
                  ]
                end
                """,
            ),
            macro("pure:access-integer-key", "defmacro m, do: Access.get([a: 1], 0)"),
            macro(
                "pure:env-context",
                "defmacro m, do: [Macro.Env.in_guard?(__CALLER__), Macro.Env.in_match?(__CALLER__)]",
            ),
            macro(
                "pure:concat",
                """defmacro m, do: [Module.concat(Foo, Bar), Module.concat([Foo, "Bar"]), Module.concat("Foo", :bar)]""",
            ),
            macro("pure:concat-empty", "defmacro m, do: Module.concat([])"),
            macro(
                "pure:concat-elixir",
                """defmacro m, do: [Module.concat(Elixir, Foo), Module.concat(["Elixir.Foo", Bar])]""",
            ),
            macro("pure:concat-leading-dot", """defmacro m, do: Module.concat(["Foo", ".Bar"])"""),
            macro("pure:concat-invalid-utf8", """defmacro m, do: Module.concat(["\\xFF"])"""),
            macro("pure:to-string", "defmacro m, do: [String.Chars.to_string(:a), String.Chars.to_string(1)]"),
            // `inspect`'s output of a term other than an atom, and with options, is `Inspect`'s implementations', which aren't
            // read, so each is a binary of unknown bytes.
            macro(
                "pure:inspect",
                """defmacro m, do: [Kernel.inspect(1), Kernel.inspect([1, "b"]), Kernel.inspect(:c, [])]""",
                pins = { _, _ -> List(3) { inspect(UNKNOWN_BINARY) }.joinToString(", ", "[", "]") },
            ),
            // `inspect/2`'s options must be a list, and a list of them declines, as `Inspect.Opts` isn't read.
            macro("pure:inspect-options-not-a-list", "defmacro m, do: :erlang.element(2, {Kernel.inspect(:a, 1), :ok})"),
            macro(
                "pure:inspect-options",
                "defmacro m, do: :erlang.element(2, {Kernel.inspect(:a, pretty: 1), :ok})",
                pins = DECLINED,
            ),
            macro("pure:inspect-compared", "defmacro m, do: :erlang.==(Kernel.inspect(12), Kernel.inspect(13))", pins = DECLINED),
            // A segment with no size takes any binary whole, whatever its bytes; with a unit past a byte, its bytes decide.
            macro(
                "form:bitstring-unknown-binary",
                """
                defmacro m do
                  _ = <<Kernel.inspect(12)::binary, "!">>
                  _ = <<Kernel.inspect(12)::bitstring, 1::1>>
                  :ok
                end
                """,
            ),
            macro(
                "form:bitstring-unknown-binary-unit",
                """
                defmacro m do
                  _ = <<Kernel.inspect(12)::binary-unit(16)>>
                  :ok
                end
                """,
                pins = DECLINED,
            ),
            // An `unquote` checks that its value is code, which any binary is, whatever its bytes.
            macro(
                "quote:unquote-unknown-binary",
                """
                defmacro m do
                  _ = quote(do: unquote(Kernel.inspect(12)))
                  _ = quote(do: [unquote_splicing([Kernel.inspect(12)])])
                  :ok
                end
                """,
            ),
            // A binary whose bytes aren't known is no boolean, number or fun, and is a quote's file.
            macro(
                "pure:type-tests-unknown-binary",
                """
                defmacro m do
                  x = Kernel.inspect(12)
                  raised = fn f ->
                    try do
                      f.()
                    rescue
                      e -> e.__struct__
                    end
                  end

                  [
                    is_boolean(x),
                    is_function(x),
                    is_function(x, 1),
                    quote(file: x, do: :ok),
                    raised.(fn -> not x end),
                    raised.(fn -> +x end),
                    raised.(fn -> :erlang.raise(:error, :x, [{x, []}]) end)
                  ]
                end
                """,
            ),
            macro("pure:to-string-interpolated", """defmacro m(name), do: :"#{name}?"""", "m(:a)"),
            macro(
                "pure:escape-generated",
                "defmacro m, do: [Macro.escape(1, generated: true), Kernel.elem(Macro.escape({:a, :b, :c}, generated: true), 1)]",
            ),
            macro("pure:atom-to-string", "defmacro m, do: [Atom.to_string(:a), Atom.to_string(Foo)]"),
            macro("pure:to-atom", """defmacro m, do: [String.to_atom("a"), String.to_existing_atom("a")]"""),
            // Whether an atom the evaluation hasn't seen exists is the VM's to say.
            macro(
                "pure:to-existing-atom",
                """defmacro m, do: String.to_existing_atom("interpreter_never_an_atom")""",
                pins = DECLINED,
            ),
            macro("pure:to-existing-atom-unseen", "defmacro m(s), do: String.to_existing_atom(s)", "m(\"ok\")", pins = DECLINED),
            macro(
                "pure:elem",
                "defmacro m, do: [Kernel.elem({:a, :b}, 1), Macro.escape(Kernel.put_elem({:a, :b}, 0, :c))]",
            ),
            macro("pure:elem-badarg", "defmacro m, do: Kernel.elem({1}, 1)"),
            macro("pure:info", "defmacro m, do: [String.__info__(:module), String.module_info(:module)]", pins = DECLINED),
            macro("pure:enum-info", "defmacro m, do: :erlang.length(Enum.module_info())", pins = DECLINED),
            macro(
                "pure:deep-recursion",
                """
                defmacro m, do: count(100_000)

                defp count(0), do: 0
                defp count(n), do: count(n - 1)
                """,
            ),
            // The difference of two values not known, each holding an atom, is a number, so holds neither: the call
            // given it is given again, and the recursion ends there.
            macro(
                "pure:recursion-over-a-difference-of-unknowns",
                """
                defmacro m do
                  c = Process.whereis(:init) != nil
                  _ = count(if(c, do: 10, else: :x), if(c, do: 1, else: :y))
                  :ok
                end

                defp count(n, d) when n > 0, do: count(n - d, d)
                defp count(_, _), do: :done
                """,
            ),
            macro(
                "pure:binary-walk",
                """
                defmacro m, do: walk(for(_ <- 1..12_800, into: "", do: "a"), 0)

                defp walk(<<_, rest::binary>>, n), do: walk(rest, n + 1)
                defp walk(<<>>, n), do: n
                """,
            ),
            // Each position below is a tail call's on the BEAM: the caller's frame leaves the stacktrace.
            tailPosition("pure:tail-body", "g(x)"),
            tailPosition("pure:tail-block", "y = [x]\ng(hd(y))"),
            tailPosition("pure:tail-case", "case x do\n  :bad -> g(x)\n  _ -> :ok\nend"),
            tailPosition("pure:tail-cond", "cond do\n  x == :ok -> :ok\n  true -> g(x)\nend"),
            tailPosition("pure:tail-if", "if x == :bad, do: g(x), else: :ok"),
            tailPosition("pure:tail-with-body", "with :bad <- x, do: g(x)"),
            tailPosition("pure:tail-with-else", "with :ok <- x do\n  :ok\nelse\n  y -> g(y)\nend"),
            tailPosition("pure:tail-and", "x == :bad and g(x)"),
            tailPosition("pure:tail-or", "x == :ok or g(x)"),
            tailPosition("pure:tail-ampersands", "x && g(x)"),
            tailPosition("pure:tail-bars", "x == :ok || g(x)"),
            tailPosition("pure:tail-andalso", ":erlang.andalso(x == :bad, g(x))"),
            tailPosition("pure:tail-orelse", ":erlang.orelse(x == :ok, g(x))"),
            tailPosition("pure:tail-fn", "(fn y -> g(y) end).(x)"),
            tailPosition("pure:tail-apply-2", "apply(&g/1, [x])"),
            tailPosition("pure:tail-apply-3", "apply(__MODULE__, :g, [x])"),
            tailPosition("pure:tail-remote", "__MODULE__.g(x)"),
            tailPosition("pure:tail-pipe", "x |> g()"),
            tailPosition("pure:tail-rescue", "try do\n  :erlang.error(:r)\nrescue\n  _ -> g(x)\nend"),
            tailPosition("pure:tail-catch", "try do\n  throw(:t)\ncatch\n  :t -> g(x)\nend"),
            tailPosition("pure:tail-try-else", "try do\n  x\nelse\n  y -> g(y)\nend"),
            // A call that isn't in tail position keeps its caller's frame.
            tailPosition("pure:tail-not-in-a-tuple", "{g(x)}"),
            tailPosition("pure:tail-not-in-try-after", "try do\n  g(x)\nafter\n  :ok\nend"),
            tailPosition(
                "pure:tail-not-in-a-rescue-with-after",
                "try do\n  :erlang.error(:r)\nrescue\n  _ -> g(x)\nafter\n  :ok\nend",
            ),
            macro(
                "pure:binary-prefix",
                """
                defmacro m do
                  [
                    case Atom.to_string(Foo) do
                      "Elixir." <> rest -> rest
                      _ -> :no
                    end,
                    (<<"ab", r::binary>> = "abc"; r),
                    for(<<"a", c::8 <- "abac">>, do: c),
                    (<<"é"::utf8, x::8>> = <<195, 169, 1>>; x)
                  ]
                end
                """,
            ),
            macro(
                "pure:binary-rest-aligned",
                """
                defmacro m do
                  <<_, rest::binary>> = "abcdef"
                  [rest, (<<_, _, r::binary>> = rest; r), (<<_::binary-size(5), e::binary>> = rest; e)]
                end
                """,
            ),
            macro(
                "pure:binary-rest-after-a-head",
                """
                defmacro m do
                  <<a::8, b::16, rest::binary>> = <<1, 2, 3, 4, 5, 6>>
                  <<c::16-little, tail::bitstring>> = rest
                  [a, b, rest, c, tail]
                end
                """,
            ),
            macro(
                "pure:bitstring-rest-unaligned",
                """
                defmacro m do
                  <<x::3, rest::bitstring>> = <<0b10110011, 0b01010101>>
                  <<y::5, z::binary>> = rest
                  <<_::1, w::bitstring>> = z
                  [x, bit_size(rest), y, z, bit_size(w), (<<v::7>> = w; v)]
                end
                """,
            ),
            macro(
                "pure:bitstring-rest-ragged",
                """
                defmacro m do
                  <<a::8, r::bitstring>> = <<1, 0b10110011, 0b101::3>>
                  <<b::4, s::bitstring>> = r
                  [a, bit_size(r), r == <<0b10110011, 0b101::3>>, b, bit_size(s), s == <<0b0011101::7>>]
                end
                """,
            ),
            macro(
                "pure:binary-size-segment",
                """
                defmacro m(n) do
                  <<h::binary-size(2), t::binary-size(n), r::binary>> = "abcdefgh"
                  <<_::4, s::bitstring-size(8), _::4>> = <<0xAB, 0xCD>>
                  [h, t, r, s]
                end
                """,
                "m(3)",
            ),
            macro(
                "pure:bitstring-build-unaligned",
                """
                defmacro m do
                  a = <<0b101::3>>
                  b = <<0b11001100, 0b1010::4>>
                  ab = <<a::bitstring, b::bitstring>>
                  Macro.escape([ab, bit_size(ab), <<1::1, "ab", a::bitstring>>, <<a::bitstring, "xyz"::binary, 0b11::2>>])
                end
                """,
            ),
            macro(
                "pure:bitstring-build-sized",
                """
                defmacro m do
                  b = <<0b11001100, 0b1010::4>>
                  s = "abcd"
                  Macro.escape([<<1::1, b::bitstring-size(5)>>, <<s::binary-size(2), 1::3>>, <<0b111::3, s::binary-size(3)>>])
                end
                """,
            ),
            macro("pure:utf-literal", """defmacro m, do: <<"é"::utf8, "a"::utf16>>"""),
            macro("pure:float-overflow", "defmacro m(x), do: <<x::32-float>>", "m(1.0e300)"),
            macro(
                "pure:float-overflow-bignum",
                "defmacro m(n), do: <<n::64-float>>",
                "m(${BigInteger.ONE.shiftLeft(1100)})",
            ),
            macro("pure:utf-overflow", "defmacro m(c), do: <<c::utf8>>", "m(4294967361)"),
            macro("pure:utf-negative", "defmacro m(c), do: <<-c::utf8>>", "m(1)"),
            macro(
                "pure:bitstring-little-odd",
                "defmacro m, do: Macro.escape([<<0x123::12-little>>, (<<x::12-little, _::4>> = <<35, 16>>; x)])",
            ),
            // A fun in a macro's result is converted where expansion reaches it, so a macro it is passed to gets the fun.
            Row(
                "escape:fun-in-result",
                """
                defmacro inner(f) do
                  if is_function(f), do: quote(do: def(a, do: 1)), else: quote(do: def(b, do: 1))
                end

                defmacro outer, do: {{:., [], [__MODULE__, :inner]}, [], [&String.upcase/1]}
                """.trimIndent(),
                "$ROW.outer()",
                "require $ROW\n$ROW.outer()",
                "$ROW.outer()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            macro(
                "form:macro-expand",
                "defmacro m(x, y), do: {Macro.expand_once(x, __CALLER__), Macro.expand(y, __CALLER__)}",
                "m(unless(false, do: :x), __MODULE__)",
            ),
            macro(
                "form:macro-expand-env",
                "defmacro m(x), do: Macro.expand(x, %{__CALLER__ | line: 1})",
                "m(__MODULE__)",
            ),
            // The read's line is the caller's, which differs between Elixir's call and the case's.
            macro(
                "form:macro-expand-attribute",
                """
                defmacro m do
                  {call, meta, [module, name, _line | rest]} = Macro.expand(quote(do: @a), __CALLER__)
                  {call, meta, [module, name, 0 | rest]}
                end
                """,
            ),
            // `do_expand_once/2` reads only the top node, so a term inside it that isn't AST doesn't stop the expansion.
            macro(
                "form:macro-expand-holding-a-term",
                "defmacro m, do: elem(Macro.expand(quote(do: unless(unquote(&List.first/1), do: 1)), __CALLER__), 0)",
            ),
            // Each call-back's evaluation makes references no other has made.
            macro(
                "form:macro-expand-fresh-reference",
                """
                defmacro r, do: make_ref()

                defmacro m do
                  r = quote(do: {row}.r())
                  Macro.expand_once(r, __CALLER__) == Macro.expand_once(r, __CALLER__)
                end
                """,
            ),
            // `alias`, `import` and `require` are their module, and a later node is dispatched as their expansion saw it.
            macro(
                "lexical:alias",
                """
                defmacro m do
                  x = alias(Enum, as: E)
                  {x, E}
                end
                """,
            ),
            macro(
                "lexical:import",
                """
                defmacro m do
                  x = import(Enum, only: [count: 1])
                  {x, count([1, 2])}
                end
                """,
            ),
            macro(
                "lexical:require",
                """
                defmacro m do
                  require Integer
                end
                """,
            ),
            macro(
                "lexical:multi-alias",
                """
                defmacro m do
                  alias Elixir.{Enum, List}
                end
                """,
            ),
            macro("form:env-field", "defmacro m, do: __ENV__.function"),
            // A key the env lacks is the call on the escaped env, which raises `KeyError` when it runs.
            macro(
                "form:env-field-missing",
                """
                defmacro m do
                  __ENV__.foo
                  1
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            // `elixir_fn:capture/4` leaves a capture of a function, or else the `fn` it rewrites the capture to.
            macro("form:capture-remote-of-arguments", "defmacro m, do: (&length(&1)).([1, 2])"),
            macro(
                "form:capture-local-of-arguments",
                """
                def f(x), do: x
                defmacro m, do: (&f(&1)).(2)
                """,
            ),
            macro("form:capture-expression", "defmacro m, do: (&(&1 + 1)).(1)"),
            macro("form:capture-tuple", "defmacro m, do: (&{&1, 2}).(1)"),
            macro("form:capture-list", "defmacro m, do: (&[&1 | &2]).(1, [2])"),
            macro(
                "form:capture-variable-module",
                """
                defmacro m do
                  mod = :lists
                  {(&mod.reverse/1).([1, 2]), (&mod.reverse(&1)).([1, 2])}
                end
                """,
            ),
            // The helper places its argument in two scopes, which dispatch its call differently: each placement is
            // dispatched as its own scope's.
            macro(
                "form:argument-in-two-scopes",
                """
                require {row}.H

                defmacro m, do: {{row}.H.pick(true, length([1, 2])), {row}.H.pick(false, length([1, 2]))}
                """,
                helper = """
                    defmodule {row}.Foo do
                      def length(_), do: :foo
                    end

                    defmodule {row}.H do
                      defmacro pick(c, a) do
                        quote do
                          if unquote(c) do
                            import Kernel, except: [length: 1]
                            import {row}.Foo
                            unquote(a)
                          else
                            unquote(a)
                          end
                        end
                      end
                    end
                """,
            ),
            macro(
                "form:argument-in-an-uncalled-scope",
                """
                require {row}.H

                defmacro m, do: elem({row}.H.pair(length([1, 2])), 1)
                """,
                helper = """
                    defmodule {row}.Foo do
                      def length(_), do: :foo
                    end

                    defmodule {row}.H do
                      defmacro pair(a) do
                        quote do
                          {fn ->
                             import Kernel, except: [length: 1]
                             import {row}.Foo
                             unquote(a)
                           end, unquote(a)}
                        end
                      end
                    end
                """,
            ),
            macro(
                "try:rescue-badarg-message",
                """
                defmacro m do
                  try do
                    :erlang.binary_to_atom(1, :utf8)
                  rescue
                    e -> Exception.message(e)
                  end
                end
                """,
                pins = { _, level ->
                    "\"argument error\"".takeIf { RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO.isSufficient(level) }
                },
            ),
            macro(
                "try:rescue-list-stacktrace",
                """
                defmacro m do
                  try do
                    Access.get("foo", 0)
                  rescue
                    x in [FunctionClauseError, CaseClauseError] -> [x.module, x.function, x.arity]
                  end
                end
                """,
            ),

            // `use` of library macros
            use(
                "use:bind-quoted",
                """
                @callback validate_config(keyword) :: :ok
                def validate_config(_required, _config), do: :ok
                def validate_dependency(_deps), do: :ok

                defmacro __using__(opts) do
                  quote bind_quoted: [opts: opts] do
                    @required_config opts[:required_config] || []
                    @required_deps opts[:required_deps] || []

                    @behaviour {row}

                    def validate_config(config) do
                      {row}.validate_config(@required_config, config)
                    end

                    def validate_dependency do
                      {row}.validate_dependency(@required_deps)
                    end
                  end
                end
                """,
                "required_config: [:api_key]",
            ),
            use(
                "use:keep",
                """
                defmacro __using__(_) do
                  quote location: :keep do
                    @behaviour Application

                    @doc false
                    def stop(_state) do
                      :ok
                    end

                    defoverridable Application
                  end
                end
                """,
            ),
            use(
                "use:cond",
                """
                defmacro __using__(options) do
                  except =
                    cond do
                      Keyword.get(options, :only_operators) ->
                        [bnot: 1, band: 2, bor: 2, bxor: 2, bsl: 2, bsr: 2]

                      Keyword.get(options, :skip_operators) ->
                        ["~~~": 1, &&&: 2, |||: 2, "^^^": 2, <<<: 2, >>>: 2]

                      true ->
                        []
                    end

                  quote do
                    import Bitwise, except: unquote(except)
                  end
                end
                """,
                "only_operators: true",
            ),
            use(
                "use:apply",
                """
                def static_paths, do: ~w(assets fonts)

                def controller do
                  quote do
                    import Kernel, except: [to_string: 1]
                    unquote(verified_routes())
                  end
                end

                def html do
                  quote do
                    import String, only: [upcase: 1]
                    unquote(html_helpers())
                  end
                end

                defp html_helpers do
                  quote do
                    alias String.Chars
                    unquote(verified_routes())
                  end
                end

                def verified_routes do
                  quote do
                    @statics {row}.static_paths()
                  end
                end

                defmacro __using__(which) when is_atom(which) do
                  apply(__MODULE__, which, [])
                end
                """,
                ":html",
            ),
            use(
                "use:caller",
                """
                def __setup__(_module, opts), do: [{"phx-", Keyword.get(opts, :global, true)}]

                defmacro __using__(opts \\ []) do
                  conditional =
                    if __CALLER__.module != {row}.Helpers do
                      quote do: import({row}, only: [__setup__: 2])
                    end

                  imports =
                    quote bind_quoted: [opts: opts] do
                      import Kernel, except: [to_string: 1]

                      for {prefix_match, value} <- {row}.__setup__(__MODULE__, opts) do
                        @doc false
                        def __global__?(unquote(prefix_match)), do: unquote(value)
                      end
                    end

                  [conditional, imports]
                end
                """,
            ),
            use(
                "use:helpers",
                """
                @callback config(atom) :: term

                defmacro __using__(opts) do
                  quote do
                    @behaviour {row}

                    unquote(config(opts))
                    unquote(pubsub())
                    unquote(server())
                  end
                end

                defp config(opts) do
                  quote do
                    @otp_app unquote(opts)[:otp_app] || raise("endpoint expects :otp_app to be given")
                    var!(code_reloading?) = false
                    _ = var!(code_reloading?)
                  end
                end

                defp pubsub() do
                  quote generated: true do
                    def subscribe(topic, opts \\ []) when is_binary(topic) do
                      {topic, opts}
                    end
                  end
                end

                defp server() do
                  quote location: :keep, unquote: false do
                    def child_spec(opts) do
                      %{id: __MODULE__, start: {__MODULE__, :start_link, [opts]}, type: :supervisor}
                    end

                    def config(key), do: key
                  end
                end
                """,
                "otp_app: :demo",
            ),
            use(
                "use:genserver",
                """
                defmacro __using__(opts) do
                  quote location: :keep, bind_quoted: [opts: opts] do
                    @behaviour GenServer

                    if not Module.has_attribute?(__MODULE__, :doc) do
                      @doc ${"\"\"\""}
                      Returns a specification to start this module under a supervisor.
                      ${"\"\"\""}
                    end

                    def child_spec(init_arg) do
                      default = %{
                        id: __MODULE__,
                        start: {__MODULE__, :start_link, [init_arg]}
                      }

                      Supervisor.child_spec(default, unquote(Macro.escape(opts)))
                    end

                    defoverridable child_spec: 1

                    @before_compile GenServer

                    @doc false
                    def terminate(_reason, _state) do
                      :ok
                    end

                    defoverridable terminate: 2
                  end
                end
                """,
                "restart: :transient",
                // The hook's table is the module's before `GenServer.__before_compile__/1` adds a missing `init/1`.
                after = "def init(x), do: {:ok, x}",
            ),
            use(
                "use:backend",
                """
                defmacro __using__(opts) do
                  env_fun = if function_exported?(Module, :attributes_in, 1), do: :compile_env, else: :get_env

                  quote do
                    opts = unquote(opts)
                    otp_app = Keyword.fetch!(opts, :otp_app)
                    @gettext_opts Keyword.merge(opts, Application.unquote(env_fun)(otp_app, __MODULE__, []))
                  end
                end
                """,
                "otp_app: :demo",
            ),
            leg("GenServer", after = "def init(x), do: {:ok, x}"),
            leg("Supervisor"),
            leg("Agent"),
            leg("Task"),
            leg("DynamicSupervisor"),
            leg("Application"),
            leg("Bitwise", "only_operators: true"),
            // A result's term that isn't AST reaches `elixir_expand`'s value clauses where expansion meets it.
            macro("head:fun-anonymous", "defmacro m, do: fn -> 1 end", ends = { "raised invalid_quoted_expr" }),
            macro("head:pid-module-body", "defmacro m, do: self()"),
            Row(
                "head:pid-def-body",
                "defmacro m, do: self()",
                "$ROW.m()",
                "require $ROW\ndef f, do: $ROW.m()",
                "$ROW.m()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                ends = { level ->
                    "crashed $MATCH_ERROR".takeIf { PID_IN_FUNCTION_RAISES_MATCH_ERROR.isSufficient(level) }
                },
            ),
            // An argument's pid takes `expand_arg`'s fast path, so it never reaches the pid head.
            Row(
                "head:pid-in-list-def-body",
                "defmacro m, do: [self()]",
                "$ROW.m()",
                "require $ROW\ndef f, do: $ROW.m()",
                "$ROW.m()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            macro("head:reference", "defmacro m, do: make_ref()", ends = { "raised invalid_quoted_expr" }),
            // A quote puts a term that isn't AST in its output as it is, which expanding then raises at.
            macro("head:empty-tuple-in-quote", "defmacro m, do: {:quote, [], [[do: {}]]}", ends = { "raised invalid_quoted_expr" }),
            macro("head:map-in-quote", "defmacro m, do: {:quote, [], [[do: %{a: 1}]]}", ends = { "raised invalid_quoted_expr" }),
            macro(
                "head:four-tuple-in-quote",
                "defmacro m, do: {:quote, [], [[do: {1, 2, 3, 4}]]}",
                ends = { "raised invalid_quoted_expr" },
            ),
            // `Macro.pipe/3` builds a call of any 3-tuple with list arguments, and expanding it raises.
            macro("head:pipe-into-value", "defmacro m, do: {:|>, [], [1, {1, 2, [3]}]}", ends = { "raised invalid_quoted_expr" }),
            // Jinterface reads a list of bytes as a string.
            macro(
                "head:pipe-into-value-of-bytes",
                "defmacro m(x), do: {:|>, [], [1, {1, 2, x}]}",
                "m([3])",
                ends = { "raised invalid_quoted_expr" },
            ),
            macro("head:bad-tuple", "defmacro m, do: {1, 2, 3}", ends = { "raised invalid_quoted_expr" }),
            macro("head:legacy", "defmacro m, do: {1, [], nil}", ends = { "raised invalid_quoted_expr" }),
            macro("head:improper-list-in-map", "defmacro m, do: %{a: [1 | 2]}", ends = { "raised invalid_quoted_expr" }),
            // Elixir takes each for a form or a call, whose metadata can't be read.
            macro("head:unreadable-meta", "defmacro m, do: {:+, [x: 1.0], [1, 2]}", pins = DECLINED),
            macro("head:non-list-meta-form", "defmacro m, do: {:__block__, :x, [1]}", pins = DECLINED),
            macro("head:list-meta-call", "defmacro m, do: {1, [1], []}", pins = DECLINED),
            // Linifying the result raises before anything expands.
            macro("head:improper-list", "defmacro m, do: [1 | 2]"),
            macro("head:linify-lexical-meta", "defmacro m, do: {:alias, :x, [1]}"),
            // `Macro.expand_once/2`'s call has no line, so before 1.20 Elixir's linify doesn't read the meta there.
            macro(
                "head:improper-meta",
                "defmacro m, do: {:foo, [1 | 2], []}",
                pins = { _, level ->
                    "{:raise, ArgumentError}".takeUnless { MACRO_ARGUMENTS_STOP_GENERATED.isSufficient(level) }
                },
                ends = { "raised Elixir.ArgumentError" },
            ),
            // The `def` before the reference is stored, though the module raises before `@before_compile` runs.
            Row(
                "head:reference-after-def",
                "defmacro m, do: {:__block__, [], [quote(do: def(f, do: 1)), make_ref()]}",
                "$ROW.m()",
                "require $ROW\n$ROW.m()",
                "$ROW.m()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                ends = { "raised invalid_quoted_expr" },
                table = "[f/0 def]",
            ),
            // Two bitstrings matched in parallel raise, but not the one side of a match against itself.
            Row(
                "head:duplicate-match",
                """
                defmacro m do
                  b = quote(do: <<a>>)
                  quote(do: unquote(b) = unquote(b))
                end
                """.trimIndent(),
                "$ROW.m()",
                "require $ROW\ndef f($ROW.m()), do: :ok",
                "$ROW.m()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                ends = { level ->
                    "raised parallel_bitstring_match".takeUnless { DUPLICATE_MATCH_UNPACKED_ONCE.isSufficient(level) }
                },
            ),
            // An unknown that decides whether a 3-tuple is a form declines, since Elixir decides on the real value.
            macro("head:unknown-meta", "defmacro m, do: {1, __CALLER__.lexical_tracker, []}", pins = DECLINED),
            macro("head:unknown-head-and-meta", "defmacro m, do: {__CALLER__.lexical_tracker, __CALLER__.tracers, []}", pins = DECLINED),
            // `Macro.expand/2` reads each as the expander does, before any result is linified.
            macro("head:unknown-meta-expanded", "defmacro m, do: (_ = Macro.expand({1, __CALLER__.lexical_tracker, []}, __CALLER__); :ok)", pins = DECLINED),
            macro(
                "head:unknown-head-and-meta-expanded",
                "defmacro m, do: (_ = Macro.expand({__CALLER__.lexical_tracker, __CALLER__.tracers, []}, __CALLER__); :ok)",
                pins = DECLINED,
            ),
            macro(
                "head:pipe-into-unknown",
                """
                defmacro m do
                  t = {__CALLER__.lexical_tracker, __CALLER__.lexical_tracker, __CALLER__.tracers}
                  {:|>, [], [1, t]}
                end
                """,
                pins = DECLINED,
            ),
            // A rescue pattern that is a 3-tuple with metadata that isn't a list.
            macro(
                "rescue:value-pattern",
                "defmacro m, do: {:try, [], [[do: :ok, rescue: [{:->, [], [[{1, :x, 2}], :ok]}]]]}",
                ends = { level ->
                    if (RESCUE_CALL_EXPANDED_AS_MACRO.isSufficient(level)) "crashed Elixir.FunctionClauseError" else "raised invalid_quoted_expr"
                },
            ),
            // Linifying reads an unknown metadata as Elixir reads the list it may be.
            macro(
                "head:linify-unknown-meta",
                "defmacro m, do: [{:a, __CALLER__.lexical_tracker, [1 | 2]}, {:b, [{:line, 1} | 3], []}]",
                pins = DECLINED,
            ),
            // `rescue x in Alias` before Elixir reads only the key's presence.
            macro(
                "rescue:unknown-exception-flag",
                """
                @flag (:erlang.send(:erlang.self(), :decline); receive do :decline -> true after 0 -> true end)
                defmacro m do
                  try do
                    :erlang.error(%{__struct__: ArgumentError, __exception__: @flag, message: "x"})
                  rescue
                    ArgumentError -> :a
                    _ -> :b
                  end
                end
                """,
                pins = { source, level -> DECLINED_FROM_SOURCE(source, level)?.takeUnless { RESCUE_EXCEPTION_KEY_PRESENT.isSufficient(level) } },
            ),
            // `-0.0` and `0.0` are two terms from OTP 27.
            macro("pure:negative-zero-exact", "defmacro m, do: (if -0.0 === 0.0, do: :same, else: :different)"),
            // A map's keys compare as `=:=` does, under `==` and `<` too.
            macro("pure:negative-zero-map-key", "defmacro m, do: {%{-0.0 => 1} == %{0.0 => 1}, %{-0.0 => 1} < %{0.0 => 1}}"),
            // A map holds one key for each term `=:=` tells apart, however it is built or read.
            macro("pure:negative-zero-map-put", "defmacro m, do: map_size(Map.put(%{0.0 => 1}, -0.0, 2))", pins = KEY_KEPT_BELOW_OTP_27),
            macro("pure:negative-zero-map-literal", "defmacro m, do: map_size(%{0.0 => 1, -0.0 => 2})", pins = KEY_KEPT_BELOW_OTP_27),
            macro("pure:negative-zero-map-get", "defmacro m, do: Map.get(%{0.0 => :a}, -0.0)"),
            macro("pure:negative-zero-map-pattern", "defmacro m, do: (case %{0.0 => :a} do %{-0.0 => v} -> v; _ -> :none end)"),
            macro(
                "pure:negative-zero-map-merge",
                "defmacro m, do: map_size(Map.merge(%{0.0 => :a}, %{-0.0 => :b}))",
                pins = KEY_KEPT_BELOW_OTP_27,
            ),
            macro(
                "pure:negative-zero-map-from-list",
                "defmacro m, do: map_size(:maps.from_list([{0.0, :a}, {-0.0, :b}]))",
                pins = KEY_KEPT_BELOW_OTP_27,
            ),
            // A repeated key is one key, though only the VM orders the references it holds.
            macro(
                "pure:map-key-repeated-holding-references",
                """
                defmacro m do
                  k = %{make_ref() => 1, make_ref() => 2}
                  map_size(%{k => :first, k => :second})
                end
                """,
            ),
            macro(
                "pure:map-key-rebuilt-holding-references",
                """
                defmacro m do
                  a = make_ref()
                  b = make_ref()
                  map_size(%{%{a => 1, b => 2} => :first, %{a => 1, b => 2} => :second})
                end
                """,
            ),
            macro(
                "pure:map-key-repeated-holding-references-and-a-float",
                """
                defmacro m do
                  k = %{make_ref() => 1.0, make_ref() => 2}
                  map_size(%{k => :first, k => :second})
                end
                """,
            ),
            macro(
                "pure:access-fetch-unknown-ok",
                """
                defmacro m do
                  try do
                    Access.get(%{__struct__: {row}.S}, :a)
                  catch
                    :error, reason -> elem(reason, 0)
                  end
                end
                """,
                pins = DECLINED_FROM_SOURCE,
                helper = """
                defmodule {row}.S do
                  @ok (:erlang.send(:erlang.self(), :decline); receive do :decline -> :ok after 0 -> :ok end)
                  def fetch(_, _), do: {@ok, 1}
                end
                """,
            ),
            // `elixir_quote:annotate/2` replaces a definition head's `context`, wherever it is in the metadata.
            macro(
                "quote:def-head-unknown-context",
                """
                @c (:erlang.send(:erlang.self(), :decline); receive do :decline -> {:context, Foo} after 0 -> {:context, Foo} end)
                defmacro m do
                  {_, _, [{:f, meta, _} | _]} =
                    quote context: Bar, do: unquote(Kernel).unquote(:def)(unquote({:f, [@c], []}), do: 1)
                  length(meta)
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            // `lists:filter/2` calls its fun on each element before it reaches an improper tail.
            macro(
                "pure:keyword-take-improper",
                """
                defmacro m do
                  try do
                    Keyword.take([1 | :x], [:a])
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
            ),
            macro(
                "pure:keyword-merge-improper",
                """
                defmacro m do
                  try do
                    Keyword.merge([1 | :x], [b: 1])
                  rescue
                    e -> e.__struct__
                  end
                end
                """,
            ),
            macro("pure:escape-unquote-not-true", "defmacro m, do: Macro.escape({:unquote, [], [{:x, [], nil}]}, unquote: :yes)"),
            // The VM's largest integer is 65,535 words; before OTP 26.0.2 it depends on the patch release.
            macro(
                "pure:integer-past-system-limit",
                """
                defmacro m do
                  _ = Enum.reduce(1..22, 2, fn _, a -> a * a end)
                  :ok
                end
                """,
                pins = DECLINED_BEFORE_4_MBIT,
            ),
            // Every segment's value is evaluated before any is written.
            macro(
                "bits:segment-values-first",
                """
                defmacro m do
                  a = __CALLER__.module
                  <<a, Keyword.fetch!([], :missing)>>
                end
                """,
            ),
            macro(
                "pure:flatten-improper-args",
                """
                defmacro m do
                  try do
                    :lists.flatten([[1 | :a], 2])
                  rescue
                    _ ->
                      [{m, f, args, _} | _] = __STACKTRACE__
                      Macro.escape({m, f, args})
                  end
                end
                """,
            ),
            macro(
                "pure:keyword-delete-args",
                """
                defmacro m do
                  try do
                    Keyword.delete([{:a, 1}, 3], :a)
                  rescue
                    _ ->
                      [{m, f, args, _} | _] = __STACKTRACE__
                      Macro.escape({m, f, args})
                  end
                end
                """,
            ),
            // A struct whose module isn't known may escape itself, so its module is needed before `A:`, which sorts
            // first. Before structs escape themselves, the `fn` raises whatever the module is.
            macro(
                "escape:unknown-struct-escapes-itself",
                """
                @mod Application.compile_env(:app, :mod, {row}.W)
                defmacro m, do: Macro.escape(%{A: fn -> :ok end, __struct__: @mod})
                """,
                pins = declinedFrom(REGEX_ESCAPED_IN_FIXED_FIELD_ORDER),
                helper = """
                defmodule {row}.W do
                  defstruct [:f]
                  def __escape__(_), do: :escaped
                end
                """,
            ),
            // Before Elixir sorts them, a large map's entries are escaped in the order of their hashes.
            macro(
                "escape:large-map-raises-in-hash-order",
                """
                @v [{:unquote_splicing, [], [[1]]} | :t]
                defmacro m do
                  Macro.escape(
                    %{
                      a1: 1, a2: 2, a3: 3, a4: 4, a5: 5, a6: 6, a7: 7, a8: 8, a9: 9, a10: 10, a11: 11, a12: 12, a13: 13,
                      a14: 14, a15: 15, a16: 16, a17: 17, a18: 18, a19: 19, a20: 20, a21: 21, a22: 22, a23: 23, a24: 24,
                      a25: 25, a26: 26, a27: 27, a28: 28, a29: 29, a30: 30, a31: 31, f: fn -> :ok end, v: @v
                    },
                    unquote: true
                  )
                end
                """,
                legs = { !ESCAPED_MAP_ENTRIES_SORTED.isSufficient(it) },
                pins = DECLINED,
            ),
            // An entry that isn't known may raise before the one that does, in an order no term decides. From `Dbgi`
            // it is known.
            macro(
                "escape:large-map-unknown-entry",
                """
                @u Application.compile_env(:app, :u, 1)
                defmacro m do
                  Macro.escape(%{
                    a1: 1, a2: 2, a3: 3, a4: 4, a5: 5, a6: 6, a7: 7, a8: 8, a9: 9, a10: 10, a11: 11, a12: 12, a13: 13,
                    a14: 14, a15: 15, a16: 16, a17: 17, a18: 18, a19: 19, a20: 20, a21: 21, a22: 22, a23: 23, a24: 24,
                    a25: 25, a26: 26, a27: 27, a28: 28, a29: 29, a30: 30, a31: 31, f: fn -> :ok end, u: @u
                  })
                end
                """,
                legs = { !ESCAPED_MAP_ENTRIES_SORTED.isSufficient(it) },
                pins = DECLINED_FROM_SOURCE,
            ),
            // A quote keeps the imports a node of a macro's result already holds.
            macro(
                "quote:kept-imports",
                """
                import {row}.U, only: [upcase: 2]
                require {row}.H
                defmacro n, do: {row}.H.h()
                """,
                "n()",
                helper = """
                defmodule {row}.U do
                  def upcase(a, b), do: {a, b}
                end

                defmodule {row}.H do
                  defmacro h, do: {:quote, [], [[do: {:upcase, [imports: [{1, String}], context: String], ["a"]}]]}
                end
                """,
                // Before 1.17 a quote reads `import:`, so `upcase/1` is a function the module doesn't define.
                ends = { level -> "raised undefined_function".takeUnless { QUOTE_KEEPS_IMPORTS_META.isSufficient(level) } },
            ),
            // From 1.14 to 1.16 a quote writes `imports: false` beside a node's `import:`, and its dispatch raises.
            macro(
                "quote:kept-import",
                """
                require {row}.H
                defmacro n, do: {row}.H.h()
                """,
                "n()",
                helper = """
                defmodule {row}.H do
                  defmacro h, do: {:quote, [], [[do: {:upcase, [import: String], ["a"]}]]}
                end
                """,
                legs = { QUOTE_IMPORTS_EVERY_ARITY.isSufficient(it) && !QUOTE_KEEPS_IMPORTS_META.isSufficient(it) },
                ends = { "stopped at `$ROW.n()`" },
            ),
            // A node's line is its first `line` entry, an integer of any size, or 0.
            Row(
                "meta:repeated-line-kept",
                """
                require {row}.G
                defmacro n do
                  ast = Macro.expand(quote(do: {row}.G.m()), __CALLER__)
                  Macro.escape(Keyword.get_values(elem(ast, 1), :line))
                end
                """.trimIndent(),
                "$ROW.n()",
                "require $ROW\nrequire $ROW.G\n_ = $ROW.n()",
                "$ROW.n()",
                listOf(ROW, "$ROW.G"),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                helper = """
                defmodule {row}.G do
                  defmacro m, do: {:foo, [line: 1, line: :x], []}
                end
                """.trimIndent(),
            ),
            macro(
                "meta:line-past-int",
                """
                require {row}.G
                defmacro n, do: {row}.G.m()
                """,
                "n()",
                helper = """
                defmodule {row}.G do
                  defmacro m, do: {{:., [], [{:__ENV__, [line: 3_000_000_000], nil}, :line]}, [], []}
                end
                """,
                // A node's line is an `Int`, so from source the module stops at `n`'s body; `Dbgi` holds the line it expanded to.
                pins = { source, _ -> UNPORTED.takeIf { source == Source.SOURCE } },
            ),
            macro(
                "meta:line-not-an-integer",
                """
                require {row}.G
                defmacro n, do: {row}.G.m()
                """,
                "n()",
                helper = """
                defmodule {row}.G do
                  defmacro m, do: {{:., [], [{:__ENV__, [line: :x, line: 5], nil}, :line]}, [], []}
                end
                """,
            ),
            // `{:{}, meta, [a, b]}` is expanded as the pair it builds.
            macro("head:tuple-call-pair", "defmacro m, do: {:{}, [], [1, 2]}"),
            // An alias of no segments has no clause in `elixir_aliases:expand`.
            macro("head:empty-alias", "defmacro m, do: {:__aliases__, [], []}", pins = DECLINED),
            macro("form:macro-expand-empty-alias", "defmacro m, do: Macro.expand({:__aliases__, [], []}, __CALLER__)", pins = DECLINED),
            // `elixir_aliases:expand/4` raises `system_limit` on an alias past an atom's length.
            macro(
                "form:macro-expand-alias-past-an-atom",
                "defmacro m, do: (try do Macro.expand({:__aliases__, [], [:${"A".repeat(250)}]}, __CALLER__) rescue e -> e.__struct__ end)",
                pins = DECLINED,
            ),
            macro(
                "head:defimpl-empty-alias",
                "defmacro m, do: {:defimpl, [], [{:__aliases__, [], []}, [for: Integer], [do: nil]]}",
                pins = DECLINED,
            ),
            macro(
                "in:unescaped-map",
                "defmacro m(x), do: {:in, [], [x, %{a: 1}]}",
                "m(1)",
                ends = { level ->
                    if (IN_REFUSES_UNESCAPED_RIGHT_SIDE.isSufficient(level)) "raised Elixir.ArgumentError" else "raised invalid_quoted_expr"
                },
            ),
            // `for` checks its first case after expanding it. From 1.18 the type checker reads the `<-/2` it expands to
            // as a generator; before, it is a call of a local function the module doesn't define.
            Row(
                "for:generator-from-macro",
                "defmacro gen, do: quote(do: 1 <- [1])",
                "$ROW.gen()",
                "require $ROW\ndef f, do: for($ROW.gen(), do: 1)",
                "$ROW.gen()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                ends = { level ->
                    when {
                        POST_MODULE_LOCAL_CHECKS_TYPED.isSufficient(level) -> null
                        FUNCTION_ERRORS_CONTINUE.isSufficient(level) -> "tainted"
                        else -> "raised undefined_function"
                    }
                },
            ),
            // An expanded bitstring's segments are each typed, so it isn't a generator.
            Row(
                "for:bitstring-generator-from-macro",
                "defmacro gen, do: quote(do: <<1 <- \"a\">>)",
                "$ROW.gen()",
                "require $ROW\ndef f, do: for($ROW.gen(), do: 1)",
                "$ROW.gen()",
                listOf(ROW),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
                ends = { "raised for_generator_start" },
            ),
            // What a `@before_compile` callback defines is the module's, and `Module.defines?/2,3` answers from the
            // table wherever the module compiles, declining where Elixir's table may differ.
            macro(
                "before_compile:defines",
                "defmacro m, do: Macro.escape({row}.U.f())",
                helper = """
                defmodule {row}.CB do
                  defmacro __before_compile__(_env), do: quote(do: def(f, do: 1))
                end

                defmodule {row}.U do
                  @before_compile {row}.CB
                end
                """,
            ),
            // The callback's output is a statement of the module body, so its attribute writes are the module's.
            macro(
                "before_compile:attribute",
                "defmacro m, do: Macro.escape({row}.UA.r())",
                helper = """
                defmodule {row}.CA do
                  defmacro __before_compile__(_env) do
                    quote do
                      @x 1
                      def r, do: @x
                    end
                  end
                end

                defmodule {row}.UA do
                  @before_compile {row}.CA
                end
                """,
            ),
            macro(
                "before_compile:defines-kind",
                "defmacro m, do: Macro.escape({row}.K.r())",
                helper = """
                defmodule {row}.CK do
                  defmacro __before_compile__(env) do
                    t = {
                      Module.defines?(env.module, {:f, 0}, :def),
                      Module.defines?(env.module, {:f, 0}, :defp),
                      Module.defines?(env.module, {:g, 0}, :def)
                    }

                    quote(do: def(r, do: unquote(Macro.escape(t))))
                  end
                end

                defmodule {row}.K do
                  @before_compile {row}.CK
                  def f, do: 1
                end
                """,
            ),
            // The first callback's env is its caller's, so `Macro.expand/2` expands in it.
            macro(
                "before_compile:expands-in-env",
                "defmacro m, do: Macro.escape({row}.UE.r())",
                helper = """
                defmodule {row}.CE do
                  defmacro __before_compile__(env) do
                    expanded = Macro.expand(quote(do: __MODULE__), env)

                    quote(do: def(r, do: unquote(expanded)))
                  end
                end

                defmodule {row}.UE do
                  @before_compile {row}.CE
                end
                """,
            ),
            // A body's macro sees what was stored before the body; one at the module body's top level, an empty table.
            macro(
                "before_compile:defines-at-expansion",
                "defmacro m, do: Macro.escape({{row}.X.in_def(), {row}.XB.at_body()})",
                helper = DEFINES + "\n\n" + """
                defmodule {row}.X do
                  require {row}.D
                  def f, do: 1
                  def in_def, do: {row}.D.d(:f, 0)
                end

                defmodule {row}.XB do
                  require {row}.D
                  def f, do: 1
                  @at_body {row}.D.d(:f, 0)
                  def at_body, do: @at_body
                end
                """.trimIndent(),
            ),
            macro(
                "before_compile:defines-branch",
                "defmacro m, do: Macro.escape({{row}.N.r(), {row}.T.r()})",
                helper = DEFINES_AT_CALLBACK + "\n\n" + """
                defmodule {row}.N do
                  @before_compile {row}.CC
                  if false do
                    def f, do: 1
                  end
                end

                defmodule {row}.T do
                  @before_compile {row}.CC
                  if true do
                    def f, do: 1
                  end
                end
                """.trimIndent(),
            ),
            // A stop can hide a removal, so after one nothing is answered.
            macro(
                "before_compile:defines-after-stop",
                "defmacro m, do: Macro.escape({{row}.Y.g(), {row}.Y.in_def()})",
                pins = CALLS_A_STOPPED_MODULE,
                helper = DEFINES + "\n\n" + """
                defmodule {row}.Y do
                  require {row}.D
                  def unquote(Application.get_env(:app, :name, :g))(), do: 1
                  def in_def, do: {row}.D.d(:f, 0)
                end
                """.trimIndent(),
            ),
            macro(
                "before_compile:defines-overridable-branch",
                "defmacro m, do: Macro.escape({{row}.O.g(), {row}.O2.g()})",
                helper = definesAround(
                    "O" to "  if false do\n    defoverridable f: 0\n  end",
                    "O2" to "  if true do\n    defoverridable f: 0\n  end",
                ),
            ),
            macro(
                "before_compile:defines-after-overridable",
                "defmacro m, do: Macro.escape({row}.OV.g())",
                helper = definesAround("OV" to "  defoverridable f: 0"),
            ),
            macro(
                "before_compile:defines-after-overridable-stop",
                "defmacro m, do: Macro.escape({row}.V.g())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = definesAround("V" to "  defoverridable Application.get_env(:app, :ov, f: 0)"),
            ),
            // Each call of a remover by name reaches the table or stops the module.
            macro(
                "before_compile:defines-after-delete",
                "defmacro m, do: Macro.escape({row}.DD.g())",
                legs = DELETES_DEFINITIONS,
                helper = definesAround("DD" to "  Module.delete_definition(__MODULE__, {:f, 0})"),
            ),
            macro(
                "before_compile:defines-after-nested-delete",
                "defmacro m, do: Macro.escape({{row}.ND.g(), {row}.NO.g()})",
                legs = DELETES_DEFINITIONS,
                pins = CALLS_A_STOPPED_MODULE,
                helper = definesAround(
                    "ND" to "  defmodule Inner do\n    Module.delete_definition({row}.ND, {:f, 0})\n  end",
                    "NO" to "  defmodule Inner do\n    Module.make_overridable({row}.NO, f: 0)\n  end",
                ),
            ),
            // A nested module's stop is its enclosing module's, so its definitions asking after the enclosing module
            // decline too.
            macro(
                "before_compile:defines-in-nested-after-stop",
                "defmacro m, do: Macro.escape({row}.NS.Inner.g())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.DM do
                  defmacro dm(module, name, arity), do: Module.defines?(Macro.expand(module, __CALLER__), {name, arity})
                end

                defmodule {row}.NS do
                  def f, do: 1

                  defmodule Inner do
                    require {row}.DM
                    Module.make_overridable({row}.NS, f: 0)
                    def g, do: {row}.DM.dm({row}.NS, :f, 0)
                  end
                end
                """.trimIndent(),
            ),
            macro(
                "before_compile:defines-after-unknown-delete",
                "defmacro m, do: Macro.escape({{row}.UD.g(), {row}.UT.g()})",
                legs = DELETES_DEFINITIONS,
                pins = CALLS_A_STOPPED_MODULE,
                helper = definesAround(
                    "UD" to "  m = Application.get_env(:app, :mod, Module)\n  m.delete_definition(__MODULE__, {:f, 0})",
                    "UT" to "  Module.delete_definition(Application.get_env(:app, :t, __MODULE__), {:f, 0})",
                ),
            ),
            macro(
                "before_compile:defines-after-unknown-overridable",
                "defmacro m, do: Macro.escape({{row}.UO.g(), {row}.UM.g()})",
                pins = CALLS_A_STOPPED_MODULE,
                helper = definesAround(
                    "UO" to "  Module.make_overridable(Application.get_env(:app, :t, __MODULE__), f: 0)",
                    "UM" to "  m = Application.get_env(:app, :mod, Module)\n  m.make_overridable(__MODULE__, f: 0)",
                ),
            ),
            macro(
                "before_compile:defines-after-take",
                "defmacro m, do: Macro.escape({{row}.ED.g(), {row}.TU.g()})",
                pins = CALLS_A_STOPPED_MODULE,
                helper = definesAround(
                    "ED" to "  :elixir_def.take_definition(__MODULE__, {:f, 0})",
                    "TU" to "  m = Application.get_env(:app, :mod, :elixir_def)\n  m.take_definition(__MODULE__, {:f, 0})",
                ),
            ),
            // `GenServer.__before_compile__` asks `Module.defines?/2` whether the module defines `init/1`.
            macro(
                "before_compile:genserver",
                "defmacro m, do: Macro.escape({row}.B.init(1))",
                helper = """
                defmodule {row}.B do
                  @before_compile GenServer
                  def init(x), do: {:ok, {:mine, x}}
                end
                """,
            ),
            // Without `init/1` the callback warns through functions the evaluator doesn't port.
            macro(
                "before_compile:genserver-without-init",
                "defmacro m, do: Macro.escape(function_exported?({row}.A, :init, 1))",
                helper = """
                defmodule {row}.A do
                  @before_compile GenServer
                end
                """,
            ),
            macro(
                "body:bind-quoted",
                "defmacro m, do: Macro.escape({row}.BQ.r())",
                helper = """
                defmodule {row}.U do
                  defmacro __using__(opts) do
                    quote bind_quoted: [opts: opts] do
                      @v opts
                      def r, do: @v
                    end
                  end
                end

                defmodule {row}.BQ do
                  use {row}.U, v: 7
                end
                """,
            ),
            macro(
                "body:match",
                "defmacro m, do: Macro.escape({row}.MA.r())",
                helper = """
                defmodule {row}.MA do
                  x = {1, [2, 3]}
                  {a, [b | c]} = x
                  @r {a, b, c}
                  def r, do: @r
                end
                """,
            ),
            // The evaluator doesn't read the application environment, so `x` has no value.
            macro(
                "body:match-unknown",
                "defmacro m, do: Macro.escape({row}.MU.r())",
                pins = DECLINED_FROM_SOURCE,
                helper = """
                defmodule {row}.MU do
                  x = Application.get_env(:app, :k, 1)
                  @r x
                  def r, do: @r
                end
                """,
            ),
            macro(
                "body:attribute",
                "defmacro m, do: Macro.escape({row}.AT.r())",
                helper = """
                defmodule {row}.AT do
                  @a 1
                  @b {@a, 2}
                  @a 3
                  def r, do: {@a, @b}
                end
                """,
            ),
            macro(
                "body:attribute-doc",
                "defmacro m, do: Macro.escape({row}.AD.r())",
                helper = """
                defmodule {row}.AD do
                  @moduledoc "m"
                  @c @moduledoc
                  @doc "d"
                  @b @doc
                  def f, do: 1
                  def r, do: {@b, @c}
                end
                """,
            ),
            macro(
                "body:attribute-accumulate",
                "defmacro m, do: Macro.escape({row}.AA.r())",
                helper = """
                defmodule {row}.AA do
                  Module.register_attribute(__MODULE__, :a, accumulate: true)
                  @a 1
                  @a 2
                  @b @a
                  def r, do: @b
                end
                """,
            ),
            macro(
                "body:attribute-unset",
                "defmacro m, do: Macro.escape({row}.AU.r())",
                helper = """
                defmodule {row}.AU do
                  Module.register_attribute(__MODULE__, :a, [])
                  @b @a
                  def r, do: @b
                end
                """,
            ),
            macro(
                "body:attribute-default",
                "defmacro m, do: Macro.escape({row}.AF.r())",
                helper = """
                defmodule {row}.AF do
                  @k1 1
                  Module.register_attribute(__MODULE__, :k3, [])
                  @r {
                    Module.get_attribute(__MODULE__, :k1, ""),
                    Module.get_attribute(__MODULE__, :k2, ""),
                    Module.get_attribute(__MODULE__, :k3, "")
                  }
                  def r, do: @r
                end
                """,
            ),
            // A module starts with rows for `@moduledoc` and the attributes that always accumulate, and `@doc` has one
            // until the next definition takes it.
            macro(
                "body:has-attribute",
                "defmacro m, do: Macro.escape({row}.HA.r())",
                helper = """
                defmodule {row}.HA do
                  @start {
                    Module.has_attribute?(__MODULE__, :moduledoc),
                    Module.has_attribute?(__MODULE__, :after_compile),
                    Module.has_attribute?(__MODULE__, :doc)
                  }
                  @k1 1
                  Module.register_attribute(__MODULE__, :k3, [])
                  @doc "f"
                  @doc_before Module.has_attribute?(__MODULE__, :doc)
                  def f, do: 1
                  @r {
                    @start,
                    Module.has_attribute?(__MODULE__, :k1),
                    Module.has_attribute?(__MODULE__, :k2),
                    Module.has_attribute?(__MODULE__, :k3),
                    @doc_before,
                    Module.has_attribute?(__MODULE__, :doc)
                  }
                  def r, do: @r
                end
                """,
            ),
            macro(
                "body:has-attribute-guard",
                """
                defmacro m do
                  try do
                    Module.has_attribute?(__CALLER__.module, "k")
                  rescue
                    e in FunctionClauseError -> {e.function, e.arity}
                  end
                end
                """,
            ),
            // A type takes `@typedoc`, and a callback `@doc` the first time its name and arity is written; a spec takes
            // neither.
            macro(
                "body:has-attribute-after-typespec",
                "defmacro m, do: Macro.escape({row}.HT.r())",
                helper = """
                defmodule {row}.HT do
                  @typedoc "t"
                  @type t :: integer
                  @t Module.has_attribute?(__MODULE__, :typedoc)
                  @typedoc "p"
                  @typep p :: integer
                  @p Module.has_attribute?(__MODULE__, :typedoc)
                  @typedoc "o"
                  @opaque o :: integer
                  @o Module.has_attribute?(__MODULE__, :typedoc)
                  @doc "c"
                  @callback c() :: any
                  @c Module.has_attribute?(__MODULE__, :doc)
                  @doc "again"
                  @callback c() :: any
                  @again Module.has_attribute?(__MODULE__, :doc)
                  @macrocallback mc() :: any
                  @mc Module.has_attribute?(__MODULE__, :doc)
                  @typedoc "s"
                  @spec r() :: p
                  @s Module.has_attribute?(__MODULE__, :typedoc)
                  def r, do: {@t, @p, @o, @c, @again, @mc, @s}
                end
                """,
            ),
            // Elixir gives `false` in each: the key was deleted where the expander doesn't know it was, so it declines.
            macro(
                "body:has-attribute-after-stop",
                "defmacro m, do: Macro.escape({row}.HS.r())",
                helper = """
                defmodule {row}.HS do
                  @c 1
                  d = Application.compile_env(:nope, :k2, :c)
                  Module.delete_attribute(__MODULE__, d)
                  v = Module.has_attribute?(__MODULE__, :c)
                  def r, do: unquote(v)
                end
                """,
                pins = CALLS_A_STOPPED_MODULE,
            ),
            macro(
                "body:has-attribute-conditional-delete",
                "defmacro m, do: Macro.escape({row}.HU.r())",
                helper = """
                defmodule {row}.HU do
                  @u 1
                  x = Application.compile_env(:nope, :k3, true)

                  if x do
                    Module.delete_attribute(__MODULE__, :u)
                  end

                  v = Module.has_attribute?(__MODULE__, :u)
                  def r, do: unquote(v)
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "body:has-attribute-given-module",
                "defmacro m, do: Macro.escape({row}.HG.r())",
                helper = """
                defmodule {row}.H do
                  def drop(m), do: Module.delete_attribute(m, :e)
                end

                defmodule {row}.HG do
                  @e 1
                  {row}.H.drop(__MODULE__)
                  v = Module.has_attribute?(__MODULE__, :e)
                  def r, do: unquote(v)
                end
                """,
            ),
            // A function the module body calls writes the module it is given through `Module`, as the body's own `@`
            // would. The using module reads what was written through functions it defines.
            macro(
                "called:put",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def put(mod), do: Module.put_attribute(mod, :g_put, 1)
                end

                defmodule {row}.U do
                  {row}.W.put(__MODULE__)
                  def r, do: @g_put
                end
                """,
            ),
            macro(
                "called:register",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def register(mod) do
                    Module.register_attribute(mod, :g_reg, [])
                    Module.put_attribute(mod, :g_reg, :registered)
                  end
                end

                defmodule {row}.U do
                  {row}.W.register(__MODULE__)
                  def r, do: @g_reg
                end
                """,
            ),
            macro(
                "called:accumulate",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def accumulate(mod) do
                    Module.register_attribute(mod, :g_acc, accumulate: true)
                    Module.put_attribute(mod, :g_acc, :first)
                    Module.put_attribute(mod, :g_acc, :second)
                  end
                end

                defmodule {row}.U do
                  {row}.W.accumulate(__MODULE__)
                  @g_acc :third
                  def r, do: @g_acc
                end
                """,
            ),
            macro(
                "called:persist",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def persist(mod) do
                    Module.register_attribute(mod, :g_persist, persist: true)
                    Module.put_attribute(mod, :g_persist, :kept)
                  end
                end

                defmodule {row}.U do
                  {row}.W.persist(__MODULE__)
                  def r, do: @g_persist
                end
                """,
            ),
            macro(
                "called:delete",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def delete(mod), do: Module.delete_attribute(mod, :g_del)
                end

                defmodule {row}.U do
                  @g_del 1
                  {row}.W.delete(__MODULE__)
                  @r Module.has_attribute?(__MODULE__, :g_del)
                  def r, do: @r
                end
                """,
            ),
            // `delete_attribute/2` gives the value it removed.
            macro(
                "called:delete-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def delete(mod), do: Module.put_attribute(mod, :g_was, Module.delete_attribute(mod, :g_del))
                end

                defmodule {row}.U do
                  @g_del 1
                  {row}.W.delete(__MODULE__)
                  def r, do: @g_was
                end
                """,
            ),
            macro(
                "called:overridable",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def overridable(mod), do: Module.make_overridable(mod, g_over: 0)
                end

                defmodule {row}.U do
                  def g_over, do: 1
                  {row}.W.overridable(__MODULE__)
                  def g_over, do: super() + 1
                  @o Module.overridable?(__MODULE__, {:g_over, 0})
                  def r, do: {@o, g_over()}
                end
                """,
            ),
            macro(
                "called:overridable-behaviour",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.B do
                  @callback g_beh() :: any
                end

                defmodule {row}.W do
                  def overridable(mod), do: Module.make_overridable(mod, {row}.B)
                end

                defmodule {row}.U do
                  @behaviour {row}.B
                  def g_beh, do: 1
                  {row}.W.overridable(__MODULE__)
                  @o Module.overridable?(__MODULE__, {:g_beh, 0})
                  def r, do: @o
                end
                """,
            ),
            macro(
                "called:delete-definition",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                helper = """
                defmodule {row}.W do
                  def delete(mod), do: Module.delete_definition(mod, {:g_deleted, 0})
                end

                defmodule {row}.U do
                  def g_deleted, do: 1
                  {row}.W.delete(__MODULE__)
                  def kept, do: 1
                  @d {Module.defines?(__MODULE__, {:g_deleted, 0}), Module.defines?(__MODULE__, {:kept, 0})}
                  def r, do: @d
                end
                """,
            ),
            // A removed definition's calls count for nothing: `g` is unused, and `h` is never reported undefined.
            macro(
                "called:delete-definition-locals",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                helper = """
                defmodule {row}.W do
                  def delete(mod), do: Module.delete_definition(mod, {:f, 0})
                end

                defmodule {row}.U do
                  defp g, do: 1
                  def f, do: g() + h()
                  {row}.W.delete(__MODULE__)
                  def r, do: 1
                end
                """,
            ),
            macro(
                "called:apply-delete",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                helper = """
                defmodule {row}.W do
                  def delete(mod), do: apply(Module, :delete_definition, [mod, {:g_deleted, 0}])
                end

                defmodule {row}.U do
                  def g_deleted, do: 1
                  {row}.W.delete(__MODULE__)
                  def kept, do: 1
                  @d {Module.defines?(__MODULE__, {:g_deleted, 0}), Module.defines?(__MODULE__, {:kept, 0})}
                  def r, do: @d
                end
                """,
            ),
            macro(
                "called:body-apply-delete",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                helper = """
                defmodule {row}.U do
                  def g_deleted, do: 1
                  apply(Module, :delete_definition, [__MODULE__, {:g_deleted, 0}])
                  def kept, do: 1
                  @d {Module.defines?(__MODULE__, {:g_deleted, 0}), Module.defines?(__MODULE__, {:kept, 0})}
                  def r, do: @d
                end
                """,
            ),
            // `:elixir_def.take_definition/2` isn't followed, so the module stops where the body calls it.
            macro(
                "called:take-definition",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def take(mod), do: :elixir_def.take_definition(mod, {:g_taken, 0})
                end

                defmodule {row}.U do
                  def g_taken, do: 1
                  {row}.W.take(__MODULE__)
                  def r, do: 1
                end
                """,
            ),
            macro(
                "called:add-doc",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def doc(mod), do: Module.add_doc(mod, 1, :def, {:g_doc, 0}, [], "documented")
                end

                defmodule {row}.U do
                  @a 1
                  {row}.W.doc(__MODULE__)
                  def g_doc, do: 1
                  def r, do: @a
                end
                """,
            ),
            macro(
                "called:eval-quoted",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def eval(mod), do: Module.eval_quoted(mod, quote(do: @g_eval(7)))
                end

                defmodule {row}.U do
                  {row}.W.eval(__MODULE__)
                  def r, do: @g_eval
                end
                """,
            ),
            macro(
                "called:eval-quoted-env",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def eval(env), do: Module.eval_quoted(env, quote(do: @g_eval_env(8)))
                end

                defmodule {row}.U do
                  {row}.W.eval(__ENV__)
                  def r, do: @g_eval_env
                end
                """,
            ),
            macro(
                "called:outer",
                "defmacro m, do: Macro.escape({row}.O.r())",
                helper = """
                defmodule {row}.W do
                  def target(mod), do: Module.put_attribute(mod, :g_target, :from_inner)
                end

                defmodule {row}.O do
                  defmodule Inner do
                    {row}.W.target({row}.O)
                  end

                  def r, do: @g_target
                end
                """,
            ),
            macro(
                "called:unknown-target",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def put(mod), do: Module.put_attribute(Process.get(:gen_dep_target, mod), :g_unknown, 1)
                end

                defmodule {row}.U do
                  {row}.W.put(__MODULE__)
                  def r, do: @g_unknown
                end
                """,
            ),
            macro(
                "called:function-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def put(mod) do
                    put = &Module.put_attribute/3
                    put.(mod, :g_fun_value, 1)
                  end
                end

                defmodule {row}.U do
                  {row}.W.put(__MODULE__)
                  def r, do: @g_fun_value
                end
                """,
            ),
            macro(
                "called:body-function-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.U do
                  put = &Module.put_attribute/3
                  put.(__MODULE__, :g_body_fun_value, 1)
                  def r, do: @g_body_fun_value
                end
                """,
            ),
            macro(
                "called:apply",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def put(mod), do: apply(Module, :put_attribute, [mod, :g_apply, 1])
                end

                defmodule {row}.U do
                  {row}.W.put(__MODULE__)
                  def r, do: @g_apply
                end
                """,
            ),
            macro(
                "called:body-apply",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.U do
                  apply(Module, :put_attribute, [__MODULE__, :g_body_apply, 1])
                  def r, do: @g_body_apply
                end
                """,
            ),
            // `open?/1` of a module compiled earlier in the file is `false`.
            macro(
                "called:readers",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def read(mod) do
                    Module.put_attribute(mod, :r_get, Module.get_attribute(mod, :g_put))
                    Module.put_attribute(mod, :r_get_default, Module.get_attribute(mod, :g_missing, :default))
                    Module.put_attribute(mod, :r_has, Module.has_attribute?(mod, :g_put))
                    Module.put_attribute(mod, :r_defines, Module.defines?(mod, {:defined, 0}))
                    Module.put_attribute(mod, :r_defines_kind, Module.defines?(mod, {:defined, 0}, :defp))
                    Module.put_attribute(mod, :r_open, Module.open?(mod))
                    Module.put_attribute(mod, :r_open_closed, Module.open?({row}.W))
                    Module.put_attribute(mod, :r_definitions, Module.definitions_in(mod))
                    Module.put_attribute(mod, :r_definitions_kind, Module.definitions_in(mod, :def))
                    Module.put_attribute(mod, :r_overridable, Module.overridable?(mod, {:defined, 0}))
                  end
                end

                defmodule {row}.U do
                  @g_put 5
                  @type t :: integer
                  @spec defined() :: integer
                  def defined, do: 1
                  {row}.W.read(__MODULE__)

                  def r do
                    {@r_get, @r_get_default, @r_has, @r_defines, @r_defines_kind, @r_open, @r_open_closed,
                     @r_definitions, @r_definitions_kind, @r_overridable}
                  end
                end
                """,
            ),
            macro(
                "called:readers-each",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def get(mod), do: Module.put_attribute(mod, :r_get, Module.get_attribute(mod, :g_put))
                  def has(mod), do: Module.put_attribute(mod, :r_has, Module.has_attribute?(mod, :g_put))
                  def defines(mod), do: Module.put_attribute(mod, :r_defines, Module.defines?(mod, {:defined, 0}))
                  def open(mod), do: Module.put_attribute(mod, :r_open, Module.open?(mod))
                  def definitions(mod), do: Module.put_attribute(mod, :r_definitions, Module.definitions_in(mod))
                  def overridable(mod), do: Module.put_attribute(mod, :r_overridable, Module.overridable?(mod, {:defined, 0}))
                  def type(mod), do: Module.put_attribute(mod, :r_type, Module.defines_type?(mod, {:t, 0}))
                end

                defmodule {row}.U do
                  @g_put 5
                  @type t :: integer
                  def defined, do: 1
                  {row}.W.get(__MODULE__)
                  {row}.W.has(__MODULE__)
                  {row}.W.defines(__MODULE__)
                  {row}.W.open(__MODULE__)
                  {row}.W.definitions(__MODULE__)
                  {row}.W.overridable(__MODULE__)
                  {row}.W.type(__MODULE__)
                  def r, do: {@r_get, @r_has, @r_defines, @r_open, @r_definitions, @r_overridable, @r_type}
                end
                """,
            ),
            macro(
                "called:readers-gaps",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def callback(mod), do: Module.put_attribute(mod, :r_callback, Module.spec_to_callback(mod, {:defined, 0}))
                end

                defmodule {row}.U do
                  @spec defined() :: integer
                  def defined, do: 1
                  {row}.W.callback(__MODULE__)
                  def r, do: @r_callback
                end
                """,
            ),
            macro(
                "called:defines-type",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.U do
                  before = Module.defines_type?(__MODULE__, {:t, 0})
                  @type t :: term
                  @type t(a) :: a
                  @typep p :: term
                  @opaque o :: term
                  @type u :: p
                  v = {
                    before,
                    Module.defines_type?(__MODULE__, {:t, 0}),
                    Module.defines_type?(__MODULE__, {:t, 1}),
                    Module.defines_type?(__MODULE__, {:t, 2}),
                    Module.defines_type?(__MODULE__, {:p, 0}),
                    Module.defines_type?(__MODULE__, {:o, 0})
                  }
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            // The attribute is deleted, as a module that ends holding a typespec with no signature doesn't compile.
            macro(
                "called:defines-type-no-signature",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.U do
                  @type foo
                  @type pair(a)
                  @type 1 :: term
                  @type w :: x when x: term
                  @type bar :: term
                  @type baz
                  v = {
                    Module.defines_type?(__MODULE__, {:foo, 0}),
                    Module.defines_type?(__MODULE__, {:pair, 1}),
                    Module.defines_type?(__MODULE__, {:w, 0}),
                    Module.defines_type?(__MODULE__, {:bar, 0})
                  }
                  Module.delete_attribute(__MODULE__, :type)
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            // The name an `unquote` gives isn't read, so neither is whether the module defines another.
            macro(
                "called:defines-type-unquoted",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = DECLINED_FROM_SOURCE,
                helper = """
                defmodule {row}.U do
                  name = :u
                  @type unquote(name)() :: term
                  v = Module.defines_type?(__MODULE__, {:t, 0})
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            macro(
                "called:defines-type-guards",
                """
                defmacro m do
                  raised = fn f ->
                    try do
                      f.()
                    rescue
                      e in FunctionClauseError -> {e.module, e.function, e.arity}
                    end
                  end

                  Macro.escape([
                    raised.(fn -> Module.defines_type?("M", {:t, 0}) end),
                    raised.(fn -> Module.defines_type?(__CALLER__.module, {"t", 0}) end),
                    raised.(fn -> Module.defines_type?(__CALLER__.module, {:t, -1}) end),
                    raised.(fn -> Module.defines_type?(__CALLER__.module, {:t, 256}) end)
                  ])
                end
                """,
            ),
            macro(
                "called:defines-type-compiled",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  @type t :: term
                end

                defmodule {row}.U do
                  v =
                    try do
                      Module.defines_type?({row}.W, {:t, 0})
                    rescue
                      _ in ArgumentError -> :argument
                    end

                  def r, do: unquote(v)
                end
                """,
            ),
            // Another file may be compiling a module this one doesn't, which `Module.open?/1` can't answer for either.
            macro(
                "called:defines-type-elsewhere",
                """
                defmacro m do
                  try do
                    Module.defines_type?(Enum, {:t, 0})
                  rescue
                    _ in ArgumentError -> :argument
                  end
                end
                """,
                pins = DECLINED,
            ),
            macro(
                "called:readers-get-definition",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def get(mod), do: Module.put_attribute(mod, :r_get, elem(Module.get_definition(mod, {:defined, 0}), 0))
                end

                defmodule {row}.U do
                  def defined, do: 1
                  {row}.W.get(__MODULE__)
                  def r, do: @r_get
                end
                """,
            ),
            // A reader's answer comes back as the called function's value. `definitions_in/2` reads the set table,
            // whose order Elixir doesn't fix.
            macro(
                "called:readers-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def read(mod) do
                    {Module.open?(mod), Module.open?({row}.W), Module.definitions_in(mod),
                     Enum.sort(Module.definitions_in(mod, :def)), Module.overridable?(mod, {:b, 0}),
                     Module.overridable?(mod, {:c, 1})}
                  end
                end

                defmodule {row}.U do
                  def b, do: a()
                  defp a, do: 1
                  def c(x \\ 1), do: x
                  defoverridable b: 0
                  def b, do: 2
                  v = {row}.W.read(__MODULE__)
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            // `attributes_in/1` reads the set table, whose order Elixir doesn't fix.
            macro(
                "called:readers-listed",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = { MODULE_ATTRIBUTES_IN.isSufficient(it) && MODULE_OVERRIDABLES_IN.isSufficient(it) },
                helper = """
                defmodule {row}.W do
                  def read(mod), do: {Enum.sort(Module.attributes_in(mod)), Module.overridables_in(mod)}
                end

                defmodule {row}.U do
                  @a 1
                  Module.register_attribute(__MODULE__, :reg, [])
                  def f, do: @a
                  def g, do: 1
                  defoverridable g: 0, f: 0
                  def f, do: 2
                  v = {row}.W.read(__MODULE__)
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            macro(
                "called:readers-last",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = { MODULE_GET_LAST_ATTRIBUTE.isSufficient(it) },
                helper = """
                defmodule {row}.W do
                  def read(mod) do
                    {Module.get_last_attribute(mod, :acc), Module.get_last_attribute(mod, :empty),
                     Module.get_last_attribute(mod, :empty, :d), Module.get_last_attribute(mod, :set),
                     Module.get_last_attribute(mod, :reg, :d), Module.get_last_attribute(mod, :missing, :d)}
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :acc, accumulate: true)
                  @acc 1
                  @acc 2
                  Module.register_attribute(__MODULE__, :empty, accumulate: true)
                  Module.register_attribute(__MODULE__, :reg, [])
                  @set [3]
                  v = {row}.W.read(__MODULE__)
                  def r, do: unquote(Macro.escape(v))
                end
                """,
            ),
            // A reader's guards raise as its clauses do.
            macro(
                "called:readers-guards",
                """
                defmacro m do
                  raised = fn f ->
                    try do
                      f.()
                    rescue
                      e in FunctionClauseError -> {e.function, e.arity}
                    end
                  end

                  [
                    raised.(fn -> Module.open?("m") end),
                    raised.(fn -> Module.definitions_in("m") end),
                    raised.(fn -> Module.definitions_in(__CALLER__.module, :other) end),
                    raised.(fn -> Module.overridable?(__CALLER__.module, {:f, 256}) end),
                    raised.(fn -> Module.overridable?(__CALLER__.module, {"f", 0}) end)
                  ]
                end
                """,
            ),
            macro(
                "called:readers-guards-listed",
                """
                defmacro m do
                  raised = fn f ->
                    try do
                      f.()
                    rescue
                      e in FunctionClauseError -> {e.function, e.arity}
                    end
                  end

                  [raised.(fn -> Module.attributes_in("m") end), raised.(fn -> Module.overridables_in("m") end)]
                end
                """,
                legs = { MODULE_ATTRIBUTES_IN.isSufficient(it) && MODULE_OVERRIDABLES_IN.isSufficient(it) },
            ),
            macro(
                "called:readers-guards-last",
                """
                defmacro m do
                  try do
                    Module.get_last_attribute(__CALLER__.module, "k")
                  rescue
                    e in FunctionClauseError -> {e.function, e.arity}
                  end
                end
                """,
                legs = { MODULE_GET_LAST_ATTRIBUTE.isSufficient(it) },
            ),
            macro(
                "called:get-last-attribute-before-1-15",
                "defmacro m, do: Module.get_last_attribute(__CALLER__.module, :x)",
                legs = { !MODULE_GET_LAST_ATTRIBUTE.isSufficient(it) },
            ),
            // From 1.20 `overridable?/2` guards its module, before which one that isn't an atom raises from its tables.
            macro(
                "called:overridable-module-guard",
                """
                defmacro m do
                  try do
                    Module.overridable?("m", {:f, 0})
                  rescue
                    e in FunctionClauseError -> {e.function, e.arity}
                  end
                end
                """,
                pins = declinedBefore(OVERRIDABLE_GUARDS_MODULE),
            ),
            // A macro's body writes the module it expands in.
            macro(
                "called:macro",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def put(mod), do: Module.put_attribute(mod, :g_put, 1)

                  def accumulate(mod) do
                    Module.register_attribute(mod, :g_acc, accumulate: true)
                    Module.put_attribute(mod, :g_acc, :first)
                    Module.put_attribute(mod, :g_acc, :second)
                  end
                end

                defmodule {row}.Mac do
                  defmacro write_in_macro do
                    {row}.W.put(__CALLER__.module)
                    {row}.W.accumulate(__CALLER__.module)
                    :ok
                  end
                end

                defmodule {row}.U do
                  require {row}.Mac
                  {row}.Mac.write_in_macro()
                  def r, do: {@g_put, @g_acc}
                end
                """,
            ),
            macro(
                "called:in-def",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.Mac do
                  defmacro write_in_def do
                    Module.put_attribute(__CALLER__.module, :g_in_def, elem(__CALLER__.function, 0))
                    :ok
                  end

                  defmacro __before_compile__(env) do
                    seen = Module.get_attribute(env.module, :g_in_def)
                    quote(do: def(before_compile_saw, do: unquote(seen)))
                  end
                end

                defmodule {row}.U do
                  require {row}.Mac
                  Module.register_attribute(__MODULE__, :g_in_def, accumulate: true)
                  @before_compile {row}.Mac
                  def a, do: {row}.Mac.write_in_def()
                  def b, do: {row}.Mac.write_in_def()
                  def r, do: before_compile_saw()
                end
                """,
            ),
            macro(
                "called:before-compile",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.Mac do
                  defmacro __before_compile__(env) do
                    Module.put_attribute(env.module, :g_before_compile, :written)
                    quote(do: def(before_compile_saw, do: @g_before_compile))
                  end
                end

                defmodule {row}.U do
                  @before_compile {row}.Mac
                  def r, do: before_compile_saw()
                end
                """,
            ),
            // Each `@on_definition` callback runs as its definition is stored, before the next.
            macro(
                "called:on-definition",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.Mac do
                  def __on_definition__(env, kind, name, args, _guards, _body) do
                    Module.put_attribute(env.module, :g_on_definition, {kind, name, length(args)})
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :g_on_definition, accumulate: true)
                  @on_definition {row}.Mac
                  def a, do: 1
                  def seen_after_a, do: @g_on_definition
                  defp b(x), do: x
                  defmacro c, do: 1
                  def seen_after_c, do: @g_on_definition
                  def r, do: {seen_after_a(), seen_after_c(), b(1)}
                end
                """,
            ),
            macro(
                "called:routes",
                "defmacro m, do: Macro.escape({row}.Router.routes())",
                helper = """
                defmodule {row}.Routes do
                  def setup(module) do
                    Module.register_attribute(module, :routes, accumulate: true)
                    Module.put_attribute(module, :before_compile, {row}.Routes)
                  end

                  def add(module, name), do: Module.put_attribute(module, :routes, name)

                  defmacro __before_compile__(env) do
                    routes = env.module |> Module.get_attribute(:routes) |> Enum.reverse()

                    quote do
                      def routes, do: unquote(routes)
                    end
                  end
                end

                defmodule {row}.Router do
                  {row}.Routes.setup(__MODULE__)
                  {row}.Routes.add(__MODULE__, :home)
                  {row}.Routes.add(__MODULE__, :about)

                  def home, do: :ok
                end
                """,
            ),
            macro(
                "called:closed-target",
                "defmacro m, do: Macro.escape({row}.W.put({row}.C))",
                pins = DECLINED,
                helper = """
                defmodule {row}.C do
                end

                defmodule {row}.W do
                  def put(mod), do: Module.put_attribute(mod, :a, 1)
                end
                """,
            ),
            macro(
                "called:closed-target-has",
                "defmacro m, do: Macro.escape(Module.has_attribute?({row}.C, :a))",
                pins = DECLINED,
                helper = """
                defmodule {row}.C do
                  @a 1
                end
                """,
            ),
            macro(
                "called:in-match",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def put(mod) do
                    Module.put_attribute(mod, :g_acc, :one)
                    :returned
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :g_acc, accumulate: true)
                  x = {row}.W.put(__MODULE__)
                  @x x
                  def r, do: {@g_acc, @x}
                end
                """,
            ),
            macro(
                "called:in-match-declines",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def set(mod) do
                    Module.put_attribute(mod, :a, Process.get(:k, 2))
                    :ok
                  end
                end

                defmodule {row}.U do
                  @a 1
                  x = {row}.W.set(__MODULE__)
                  @x x
                  def r, do: @a
                end
                """,
            ),
            macro(
                "called:direct-writer-in-match-declines",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.U do
                  @a 1
                  x = Module.put_attribute(__MODULE__, :a, Process.get(:k, 2))
                  @x x
                  def r, do: @a
                end
                """,
            ),
            macro(
                "called:nested-argument",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def add(mod, name), do: Module.put_attribute(mod, :g_acc, name)

                  def name(mod) do
                    Module.put_attribute(mod, :g_acc, :inner)
                    :outer
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :g_acc, accumulate: true)
                  {row}.W.add(__MODULE__, {row}.W.name(__MODULE__))
                  def r, do: @g_acc
                end
                """,
            ),
            macro(
                "called:attribute-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def compute(mod) do
                    Module.put_attribute(mod, :g_acc, :computed)
                    42
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :g_acc, accumulate: true)
                  @x {row}.W.compute(__MODULE__)
                  def r, do: {@x, @g_acc}
                end
                """,
            ),
            macro(
                "called:attribute-value-declines",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def set(mod) do
                    Module.put_attribute(mod, :a, Process.get(:k, 2))
                    :ok
                  end
                end

                defmodule {row}.U do
                  @a 1
                  @x {row}.W.set(__MODULE__)
                  def r, do: {@a, @x}
                end
                """,
            ),
            macro(
                "called:in-if",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def a(mod), do: Module.put_attribute(mod, :g_if, :a)
                  def b(mod), do: Module.put_attribute(mod, :g_if, :b)
                end

                defmodule {row}.U do
                  flag = length([1]) == 1

                  if flag do
                    {row}.W.a(__MODULE__)
                  else
                    {row}.W.b(__MODULE__)
                  end

                  def r, do: @g_if
                end
                """,
            ),
            macro(
                "called:in-for",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def setup(mod) do
                    Module.register_attribute(mod, :g_acc, accumulate: true)
                    [:x, :y]
                  end

                  def add(mod, x), do: Module.put_attribute(mod, :g_acc, x)
                end

                defmodule {row}.U do
                  for x <- {row}.W.setup(__MODULE__), do: {row}.W.add(__MODULE__, x)
                  def r, do: @g_acc
                end
                """,
            ),
            macro(
                "called:in-cond",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def a(mod), do: Module.put_attribute(mod, :g_if, :a)
                  def b(mod), do: Module.put_attribute(mod, :g_if, :b)
                end

                defmodule {row}.U do
                  cond do
                    length([1]) == 2 -> {row}.W.a(__MODULE__)
                    true -> {row}.W.b(__MODULE__)
                  end

                  def r, do: @g_if
                end
                """,
            ),
            macro(
                "called:in-cond-take",
                "defmacro m, do: Macro.escape({row}.U.r())",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def take(mod), do: :elixir_def.take_definition(mod, {:g_taken, 0})
                end

                defmodule {row}.U do
                  def g_taken, do: 1

                  cond do
                    length([1]) == 1 -> {row}.W.take(__MODULE__)
                    true -> :ok
                  end

                  def r, do: 1
                end
                """,
            ),
            // A remover in a match is the native's call alone: the row doesn't take the definition out again.
            macro(
                "called:remover-in-match",
                "defmacro m, do: Macro.escape({row}.U.r())",
                legs = DELETES_DEFINITIONS,
                helper = """
                defmodule {row}.U do
                  def f, do: 1
                  x = Module.delete_definition(__MODULE__, {:f, 0})
                  @x x
                  @d Module.defines?(__MODULE__, {:f, 0})
                  def r, do: {@x, @d}
                end
                """,
            ),
            macro(
                "called:declined-goes-on",
                "defmacro m, do: Macro.escape({{row}.U.fa(), {row}.U.g()})",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.W do
                  def a(mod), do: Module.put_attribute(mod, :a, 1)

                  def b(mod) do
                    Module.put_attribute(mod, :c, 3)
                    Module.put_attribute(mod, :b, Process.get(:k, 2))
                  end
                end

                defmodule {row}.U do
                  {row}.W.a(__MODULE__)
                  def fa, do: @a
                  {row}.W.b(__MODULE__)
                  def fb, do: @a
                  def g, do: 1
                end
                """,
            ),
            macro(
                "called:on-definition-declines",
                "defmacro m, do: Macro.escape({{row}.U.f(), {row}.U.g()})",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.Mac do
                  def __on_definition__(_env, _kind, _name, _args, _guards, _body), do: Process.get(:k)
                end

                defmodule {row}.U do
                  @on_definition {row}.Mac
                  def f, do: 1
                  def g, do: 2
                end
                """,
            ),
            // A value `Import.Term` can't hold is read as Elixir has it, in a function and through `Module`.
            macro(
                "attribute:map-value",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def get(mod), do: Module.get_attribute(mod, :m)
                end

                defmodule {row}.U do
                  @m %{a: 1}
                  def f, do: @m
                  @n {row}.W.get(__MODULE__)
                  def r, do: {f(), @n}
                end
                """,
            ),
            macro(
                "attribute:held-element-atom",
                "defmacro m, do: Macro.escape({row}.U.r())",
                helper = """
                defmodule {row}.W do
                  def get(mod) do
                    [_, _] = Module.get_attribute(mod, :acc)
                    String.to_existing_atom("held_element_atom")
                  end
                end

                defmodule {row}.U do
                  Module.register_attribute(__MODULE__, :acc, accumulate: true)
                  @acc %{}
                  @acc :held_element_atom
                  @n {row}.W.get(__MODULE__)
                  def r, do: @n
                end
                """,
            ),
            macro(
                "attribute:in-guard-range",
                "defmacro m, do: Macro.escape({{row}.U.f(2), {row}.U.f(5)})",
                helper = """
                defmodule {row}.U do
                  @r 1..3
                  def f(x) when x in @r, do: :in
                  def f(_), do: :out
                end
                """,
            ),
            // The application's environment isn't known, so neither is what these read, and whether `compile_env!` or
            // `fetch_env!` finds the key isn't either: none stops the module, which loads as compiled.
            macro(
                "body:compile-env",
                "defmacro m, do: Macro.escape({row}.CE.f())",
                helper = """
                defmodule {row}.CE do
                  _ = Application.compile_env(:nope, :k, :d)
                  _ = Application.compile_env!(:elixir, :check_endianness)
                  def f, do: 1
                end
                """,
            ),
            macro(
                "body:fetch-env",
                "defmacro m, do: Macro.escape({row}.FE.f())",
                helper = """
                defmodule {row}.FE do
                  _ = Application.get_env(:nope, __MODULE__)
                  _ = Application.fetch_env(:nope, __MODULE__)
                  def f, do: 1
                end
                """,
            ),
            // Named for a key the `:elixir` application sets, so that the call is given the module and Elixir doesn't
            // raise.
            macro(
                "body:fetch-env-bang",
                "defmacro m, do: Macro.escape(:check_endianness.f())",
                helper = """
                defmodule :check_endianness do
                  _ = Application.fetch_env!(:elixir, __MODULE__)
                  def f, do: 1
                end
                """,
            ),
            macro(
                "body:compile-env-guard",
                "defmacro m, do: Macro.escape({row}.CG.r())",
                helper = """
                defmodule {row}.CG do
                  @e (try do
                    Application.compile_env(:kernel, "k")
                  rescue
                    e in FunctionClauseError -> {e.function, e.arity}
                  end)
                  def r, do: @e
                end
                """,
            ),
            // `get_env/2` calls `get_env/3`, whose clause the app fails.
            macro(
                "body:env-app-guard",
                "defmacro m, do: Macro.escape({row}.AG.r())",
                helper = """
                defmodule {row}.AG do
                  @g (try do
                    Application.get_env("app", :k)
                  rescue
                    e in FunctionClauseError -> {e.module, e.function, e.arity}
                  end)
                  @f (try do
                    Application.fetch_env("app", :k)
                  rescue
                    e in FunctionClauseError -> {e.module, e.function, e.arity}
                  end)
                  def r, do: {@g, @f}
                end
                """,
            ),
            // `fetch_compile_env` reads the app through `fetch_env/2`, and from 1.14 `compile_env/4` matches its env.
            macro(
                "body:compile-env-app-and-env-guards",
                "defmacro m, do: Macro.escape({row}.CA.r())",
                helper = """
                defmodule {row}.CA do
                  @a (try do
                    Application.compile_env("app", :k)
                  rescue
                    e in FunctionClauseError -> {e.module, e.function, e.arity}
                  end)
                  @e (try do
                    Application.compile_env(__ENV__.file, :app, :k, nil)
                  rescue
                    e in FunctionClauseError -> {e.module, e.function, e.arity}
                  end)
                  def r, do: {@a, @e}
                end
                """,
                legs = COMPILE_ENV_TAKES_ENV_FIRST::isSufficient,
            ),
            // Before 1.14 `__compile_env__/4` reads the app through `fetch_env/2`, then the env's tracers.
            macro(
                "body:compile-env-app-and-env-guards-env-last",
                "defmacro m, do: Macro.escape({row}.CA.r())",
                helper = """
                defmodule {row}.CA do
                  @a (try do
                    Application.__compile_env__("app", :k, nil, __ENV__)
                  rescue
                    e in FunctionClauseError -> {e.module, e.function, e.arity}
                  end)
                  @e (try do
                    Application.__compile_env__(:app, :k, nil, __ENV__.file)
                  rescue
                    ArgumentError -> :argument_error
                  end)
                  def r, do: {@a, @e}
                end
                """,
                legs = { !COMPILE_ENV_TAKES_ENV_FIRST.isSufficient(it) },
            ),
            // The helper's protocols stop where protocols don't compile.
            macro(
                "body:attribute-point",
                "defmacro m, do: Macro.escape({{row}.A.f(), {row}.P.__protocol__(:functions), " +
                    "{row}.Q.__protocol__(:functions), {row}.P.Any.g(1)})",
                pins = { source, level -> UNPORTED.takeIf { source == Source.SOURCE && !protocolsCompile(level) } },
                helper = """
                defmodule {row}.A do
                  @x 1
                  @x 2
                  def f, do: unquote(@x)
                  @x 3
                end

                defprotocol {row}.P do
                  @fallback_to_any true
                  def g(t)
                end

                defimpl {row}.P, for: Any do
                  def g(_), do: :any
                end

                defprotocol {row}.Q do
                  def h(t)
                  def k(t, u)
                end
                """,
            ),
            // Every `defimpl` body is `res = (...)` from v1.14, so the body's own `=` runs once, inside it.
            macro(
                "body:impl-match",
                "defmacro m, do: Macro.escape({row}.P.Atom.f(:a))",
                helper = """
                defprotocol {row}.P do
                  def f(a)
                end

                defimpl {row}.P, for: Atom do
                  y = Module.get_attribute(__MODULE__, :x)
                  @x {y}
                  def f(_), do: @x
                end
                """,
            ),
            // `get_attribute/2` is `get_attribute/3` with its default, whose guard is the one that fails.
            macro(
                "body:get-attribute-guard",
                """
                defmacro m do
                  try do
                    Module.get_attribute(__CALLER__.module, "k")
                  rescue
                    e in FunctionClauseError -> {e.function, e.arity}
                  end
                end
                """,
            ),
            macro(
                "body:attribute-from-binding",
                "defmacro m, do: Macro.escape({{row}.AB.f(), {row}.AB.g()})",
                helper = """
                defmodule {row}.AB do
                  x = 1
                  @a x
                  def f, do: unquote(@a)
                  def g, do: @a
                end
                """,
            ),
            // A file's variables are seen by every module after them in the file, so the name is the row's own.
            macro(
                "body:outer-binding",
                "defmacro m, do: Macro.escape({row}.OB.f())",
                helper = """
                outer_binding = :top

                defmodule {row}.OB do
                  def f, do: unquote(outer_binding)
                end
                """,
            ),
            macro(
                "body:nested-binding",
                "defmacro m, do: Macro.escape({row}.NB.C.g())",
                helper = """
                defmodule {row}.NB do
                  y = :outer

                  defmodule C do
                    def g, do: unquote(y)
                  end
                end
                """,
            ),
            // A macro's output at the file's top level binds there: `defimpl`'s `for`, which `__impl__/1` unquotes.
            macro(
                "body:file-macro-match",
                "defmacro m, do: Macro.escape(String.Chars.{row}.FM.__impl__(:for))",
                helper = """
                defimpl String.Chars, for: {row}.FM do
                  def to_string(_), do: "fm"
                end
                """,
            ),
            macro(
                "body:defines-value",
                "defmacro m, do: Macro.escape({row}.W.r())",
                helper = """
                defmodule {row}.W do
                  @pre Module.defines?(__MODULE__, {:f, 0})
                  def f, do: 1
                  @post Module.defines?(__MODULE__, {:f, 0})
                  def r, do: {@pre, @post}
                end
                """,
            ),
            macro(
                "body:overridable-from-binding",
                "defmacro m, do: Macro.escape({row}.OV.f())",
                helper = """
                defmodule {row}.OV do
                  def f, do: 1
                  fs = [f: 0]
                  defoverridable fs
                  def f, do: super() + 1
                end
                """,
            ),
            // Before `__struct__/0` returns the escaped struct, it reads the struct from an attribute, a map the
            // expander holds no term for.
            macro(
                "body:defstruct-binding",
                "defmacro m, do: Macro.escape({{row}.S.__struct__(), {row}.E.exception([]).code, " +
                    "Exception.message({row}.E.exception([]))})",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.S do
                  fields = [a: 1, b: 2]
                  defstruct fields
                end

                defmodule {row}.E do
                  f = [message: "boom", code: 7]
                  defexception f
                end
                """,
            ),
            // A default held only as a value, which no written node shows.
            macro(
                "body:defstruct-map-default-binding",
                "defmacro m, do: Macro.escape({row}.MB.__struct__())",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.MB do
                  fields = [a: %{b: 1}, c: [%{d: :e}]]
                  defstruct fields
                end
                """,
            ),
            macro(
                "body:defstruct-map-default-attribute",
                "defmacro m, do: Macro.escape({row}.MA.__struct__())",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.MA do
                  @fields [a: %{b: 1}]
                  defstruct @fields
                end
                """,
            ),
            macro(
                "body:defstruct-map-default-written",
                "defmacro m, do: Macro.escape({row}.MW.__struct__())",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.MW do
                  x = 1
                  defstruct a: %{b: x}
                end
                """,
            ),
            // Elixir compiles this default, while a function isn't followed from its value: the module is left unknown.
            macro(
                "body:defstruct-map-default-external-capture",
                "defmacro m, do: Macro.escape({row}.ME.__struct__())",
                pins = CALLS_A_STOPPED_MODULE,
                unordered = true,
                helper = """
                defmodule {row}.ME do
                  f = &String.upcase/1
                  fields = [a: f]
                  defstruct fields
                end
                """,
            ),
            macro(
                "body:defstruct-map-default-unknown",
                "defmacro m, do: Macro.escape({row}.MU.__struct__())",
                pins = CALLS_A_STOPPED_MODULE,
                unordered = true,
                helper = """
                defmodule {row}.MU do
                  fields = [a: :erlang.whereis(:no_such_process)]
                  defstruct fields
                end
                """,
            ),
            macro(
                "body:attribute-closure",
                "defmacro m, do: {row}.AH.r()",
                helper = """
                defmodule {row}.AC do
                  def g(module), do: Module.get_attribute(module, :f)
                end

                defmodule {row}.AH do
                  @f fn x -> x end
                  @r {row}.AC.g(__MODULE__).(1)
                  def r, do: @r
                end
                """,
            ),
            // `defdelegate`'s options are read where the body runs it: `as: @a` at its point, and a variable's list.
            macro(
                "defdelegate:as-attribute-point",
                "defmacro m, do: Macro.escape({{row}.DA.f(1), {row}.DA.g(2)})",
                helper = """
                defmodule {row}.DM do
                  def foo(x), do: {:foo, x}
                  def bar(x), do: {:bar, x}
                end

                defmodule {row}.DA do
                  @a :foo
                  defdelegate f(x), to: {row}.DM, as: @a
                  @a :bar
                  opts = [to: {row}.DM, as: :bar]
                  defdelegate g(x), opts
                end
                """,
            ),
            macro(
                "fragment:name",
                "defmacro m, do: Macro.escape({row}.FN.f())",
                helper = """
                defmodule {row}.FN do
                  n = :f
                  def unquote(n)(), do: 1
                end
                """,
            ),
            macro(
                "fragment:head",
                "defmacro m, do: Macro.escape({row}.FH.g(3))",
                helper = """
                defmodule {row}.FH do
                  h = quote(do: g(_))
                  def unquote(h), do: 2
                end
                """,
            ),
            macro(
                "fragment:args",
                "defmacro m, do: Macro.escape({{row}.FA.f(2), {row}.FA.f(3)})",
                helper = """
                defmodule {row}.FA do
                  n = 2
                  def f(unquote(n)), do: :two
                  def f(_), do: :other
                end
                """,
            ),
            macro(
                "fragment:body",
                "defmacro m, do: Macro.escape({row}.FB.b())",
                helper = """
                defmodule {row}.FB do
                  x = {1, [:a]}
                  def b, do: unquote(Macro.escape(x))
                end
                """,
            ),
            macro(
                "fragment:splice",
                "defmacro m, do: Macro.escape({{row}.FS.f(1, 2), {row}.FS.g(), {row}.FS.h(), {row}.FS.k([4]), {row}.FS.l([4]), {row}.FS.p([0, 1, 2, 3])})",
                helper = """
                defmodule {row}.FS do
                  args = [{:a, [], nil}, {:b, [], nil}]
                  xs = [1, 2]
                  ys = [7]
                  def f(unquote_splicing(args)), do: {a, b}
                  def g, do: [0, unquote_splicing(xs), 3]
                  def h, do: [0, unquote_splicing(xs) | [3]]
                  def k(t), do: [0, unquote_splicing(xs) | t]
                  def l(t), do: [unquote_splicing(ys), 9, unquote_splicing(xs) | t]
                  def p([0, unquote_splicing(xs) | [3]]), do: :ok
                end
                """,
            ),
            // A call's arguments, a called name's, a `{}` tuple's elements, a splicing pair's and a block's expressions
            // splice before a tail as a list does.
            macro(
                "fragment:splice-before-tail-elements",
                "defmacro m, do: Macro.escape({{row}.FT.g(), {row}.FT.t(), {row}.FT.f(1, 2, 3), {row}.FT.b(), {row}.FT.sp(), {row}.FT.one(), {row}.FT.cn()})",
                helper = """
                defmodule {row}.FT do
                  xs = [1, 2]
                  vs = [{:a, [], nil}, {:b, [], nil}]
                  def foo(a, b, c), do: a + b + c
                  def g, do: foo(unquote_splicing(xs) | [3])
                  def t, do: {0, 9, unquote_splicing(xs) | [3]}
                  def f(unquote_splicing(vs) | [c]), do: {a, b, c}
                  def b, do: (0; unquote_splicing(xs) | [3])
                  def sp, do: {unquote_splicing([0]), unquote_splicing(xs) | [3]}
                  def one, do: {unquote_splicing(xs) | [3]}
                  def cn, do: :erlang.unquote(:+)(unquote_splicing(xs) | [])
                end
                """,
            ),
            // A pair splices as a `{}` tuple, a pair that doesn't still holds fragments, and so does an alias.
            macro(
                "fragment:splice-pair-and-alias",
                "defmacro m, do: Macro.escape({{row}.FP.p(), {row}.FP.q(), {row}.FP.r(), {row}.FP.a(), {row}.FP.n()})",
                helper = """
                defmodule {row}.FP do
                  xs = [1, 2]
                  m = Enum
                  def p, do: {unquote_splicing(xs), 3}
                  def q, do: {0, unquote_splicing(xs)}
                  def r, do: {unquote_splicing([1]), 2}
                  def a, do: unquote(m).Bar
                  def n, do: {[unquote_splicing(xs)], 9}
                end
                """,
            ),
            // A `{}` tuple whose splices leave two elements is quoted as a `{}` call, not a pair, so a macro reading
            // it as a keyword list doesn't find the key.
            macro(
                "fragment:splice-to-two",
                "defmacro m, do: Macro.escape({{row}.FK.g(), {row}.FK.h(), {row}.FK.i()})",
                helper = """
                defmodule {row}.KW do
                  defmacro k(opts), do: Keyword.get(opts, :k, :no)
                end

                defmodule {row}.FK do
                  require {row}.KW
                  ys = []
                  zs = [:k]
                  ws = [:k, 3]
                  def g, do: {row}.KW.k([{:k, unquote_splicing(ys), 1}])
                  def h, do: {row}.KW.k([{unquote_splicing(zs), 2}])
                  def i, do: {row}.KW.k([{unquote_splicing(ws)}])
                end
                """,
            ),
            // A `{}` call of two expands as that node, not as a pair, so a directive's options don't read it as one.
            macro(
                "fragment:splice-to-two-option",
                "defmacro m, do: Macro.escape({{row}.FI.l(), {row}.FI.l2(), {row}.FI.l3()})",
                helper = """
                defmodule {row}.FI do
                  x = [Foo]
                  y = [:as, Bar]

                  def l do
                    alias List, [{:as, unquote_splicing(x)}]
                    Foo
                  end

                  def l2 do
                    alias List, [{unquote_splicing(y)}]
                    Bar
                  end

                  def l3 do
                    import List, [{:only, unquote_splicing([[first: 1]])}]
                    last([1, 2])
                  end
                end
                """,
            ),
            macro(
                "fragment:call-name",
                "defmacro m, do: Macro.escape({{row}.FC.f(:a), {row}.FC.f(1)})",
                helper = """
                defmodule {row}.FC do
                  guard = :is_atom
                  def f(x) when :erlang.unquote(guard)(x), do: :atom
                  def f(_), do: :other
                end
                """,
            ),
            // `in/2` expands its right side, so `@list` in a function is the attribute's value escaped.
            macro(
                "attribute:in-guard",
                "defmacro m, do: Macro.escape({{row}.AG.f(1), {row}.AG.f(9)})",
                helper = """
                defmodule {row}.AG do
                  @list [1, 2]
                  def f(x) when x in @list, do: {:list, x}
                  def f(x), do: {:other, x}
                end
                """,
            ),
            // `@tuple` in a function is the attribute's value escaped, and a three-tuple's node carries the escape's own
            // metadata, marked as the escape marks a call's.
            macro(
                "attribute:in-function-tuple-meta",
                "defmacro m, do: Macro.escape({row}.TG.f())",
                helper = """
                defmodule {row}.TGM do
                  defmacro meta(x), do: Macro.escape(elem(Macro.expand(x, __CALLER__), 1))
                end

                defmodule {row}.TG do
                  require {row}.TGM
                  @tuple {1, 2, 3}
                  def f, do: {row}.TGM.meta(@tuple)
                end
                """,
            ),
            // The rows from here to `fragment:splice-in-tuple` write their module-body code into the case module by
            // `use`, so the run from `Dbgi` evaluates the body as the run from source does.
            use(
                "body:use-match-fragment",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    x = {1, [:a]}
                    {a, [b]} = x
                    def unquote(elem({:f, :g}, a))(), do: unquote(Macro.escape({x, b}))
                  end
                end
                """,
            ),
            use(
                "body:use-attribute-point",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    @x 1
                    @x 2
                    def unquote(elem({:f0, :f1, :f2, :f3}, @x))(), do: 1
                    @x 3
                    def unquote(elem({:g0, :g1, :g2, :g3}, @x))(), do: 1
                  end
                end
                """,
            ),
            use(
                "body:use-defdelegate-options",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    opts = [to: Kernel, as: :abs]
                    defdelegate g(x), opts
                  end
                end
                """,
            ),
            // Below `DEFSTRUCT_ESCAPES_STRUCT` the struct is read from a map the expander holds no term for.
            use(
                "body:use-defstruct-binding",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    fields = [a: 1, b: 2]
                    defstruct fields
                  end
                end
                """,
                legs = { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(it) },
            ),
            // A `for` in the module body defines once per element, each `def` with that element's bindings.
            use(
                "body:for-defines",
                """
                defmacro __using__(fields) do
                  quote bind_quoted: [fields: fields] do
                    for {name, default} <- fields do
                      def unquote(name)(), do: unquote(default)
                      def unquote(:"#{name}_or")(value), do: value || unquote(default)
                    end
                  end
                end
                """,
                options = "port: 4000, host: \"localhost\"",
            ),
            // A `for` over a call that writes the module runs the call once, and defines what Elixir does.
            use(
                "body:for-setup",
                """
                def __setup__(module, opts) do
                  Module.register_attribute(module, :names, accumulate: true)
                  Keyword.keys(opts)
                end

                defmacro __using__(opts) do
                  quote bind_quoted: [opts: opts] do
                    for name <- {row}.__setup__(__MODULE__, opts) do
                      def unquote(name)(), do: unquote(name)
                    end
                  end
                end
                """,
                options = "a: 1, b: 2",
            ),
            // A `def` in a module-body `fn` is stored each time the `fn` is called, with that call's bindings.
            use(
                "body:enum-each-defines",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    Enum.each([:a, :b], fn n -> def unquote(n)(), do: unquote(n) end)
                  end
                end
                """,
            ),
            use(
                "body:foreach-defines",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    :lists.foreach(fn n -> def unquote(n)(), do: unquote(n) end, [:a, :b])
                  end
                end
                """,
            ),
            // A definition the module body evaluates is stored wherever it is: as an element, a value, an argument or a
            // match's right side. A quoted one held in a tuple is data.
            *listOf(
                "tuple" to "{:a, def(f, do: 1)}",
                "list" to "[def(f, do: 1)]",
                "map-value" to "%{a: def(f, do: 1)}",
                "map-update-value" to "m = %{a: 0}\n%{m | a: def(f, do: 1)}",
                "call-argument" to "List.wrap(def(f, do: 1))",
                "match" to "x = def(f, do: 1)",
                "quoted-in-tuple" to "code = quote(do: def(f, do: 1))\n{true, code}",
            )
                .map { (position, statement) -> caller("body:def-in-$position", "defmacro m, do: :ok", statement) }
                .toTypedArray(),
            // A map update raises where its map lacks a key it updates. Before OTP 25.3.1 the compiler drops one whose
            // value nothing reads, as a statement, an element of one, a statement of a `case` clause or bound to a
            // variable nothing reads, so it raises only where its value is read.
            *listOf(
                "statement" to "%{m | a: 1}",
                "in-tuple" to "{%{m | a: 1}, :ok}",
                "in-case-clause" to "case :a do\n  :a ->\n    %{m | a: 1}\n    :ok\nend",
                "bound" to "_x = %{m | a: 1}",
            )
                .map { (position, statement) ->
                    caller(
                        "body:map-update-$position-raises",
                        "defmacro m, do: :ok",
                        "m = %{}\n$statement\ndef f, do: 1",
                        ends = { level -> "raised Elixir.KeyError".takeIf { MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(level) } },
                    )
                }
                .toTypedArray(),
            caller(
                "body:map-update-argument-raises",
                "defmacro m, do: :ok",
                "m = %{}\nList.wrap(%{m | a: 1})\ndef f, do: 1",
                ends = { "raised Elixir.KeyError" },
            ),
            caller("body:map-update-of-non-map-raises", "defmacro m, do: :ok", "m = 1\n%{m | a: 1}\ndef f, do: 1", ends = { "raised Elixir.BadMapError" }),
            // Nothing reads a `try`'s `after`, so before OTP 25.3.1 the compiler drops an update there, wherever the
            // `try` is.
            caller(
                "body:map-update-in-after-raises",
                "defmacro m, do: :ok",
                "m = %{}\nList.wrap(try do :ok after %{m | a: 1} end)\ndef f, do: 1",
                ends = { level -> "raised Elixir.KeyError".takeIf { MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(level) } },
            ),
            // A raise after a statement whose elements or arguments are literals or a variable is the body's: neither
            // raises.
            *listOf(
                "literal-tuple" to "{:ok, :ok}",
                "literal-three-tuple" to "{:ok, :ok, :ok}",
                "literal-map" to "%{a: :ok}",
                "literal-list" to "[:ok, :ok]",
                "tuple-with-variable" to "m = 1\n{m, :ok}",
                "tuple-with-negative" to "{-1, :ok}",
                "negative" to "-1",
                "call-of-literal" to "List.wrap(:ok)",
            )
                .map { (shape, statement) ->
                    caller(
                        "body:raise-after-$shape",
                        "defmacro m, do: :ok",
                        "$statement\n:erlang.error(:x)\ndef f, do: 1",
                        ends = { "raised Elixir.ErlangError" },
                    )
                }
                .toTypedArray(),
            // A definition held as a tuple's element in a callback's output is defined, and the struct is the next
            // module's. Before `__struct__/1` returns the escaped struct, it reads it from an attribute, a map the expander
            // holds no term for, so from source `%A{}` declines.
            macro(
                "body:def-in-callback-output",
                "defmacro m, do: {{row}.A.f(), {row}.B.s().__struct__}",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                helper = """
                defmodule {row}.T do
                  defmacro __before_compile__(_), do: {true, quote(do: def(f, do: 1))}
                end
                defmodule {row}.A do
                  @before_compile {row}.T
                  defstruct [:x]
                end
                defmodule {row}.B do
                  def s, do: %{row}.A{}
                end
                """,
            ),
            // The right side of `and` and `or` runs only where the left doesn't decide, so a match there that would
            // raise never runs.
            *listOf(
                "and" to "false and (:ok = :bad)",
                "or" to "true or (:ok = :bad)",
                "andalso" to ":erlang.andalso(false, :ok = :bad)",
            )
                .map { (operator, statement) ->
                    macro(
                        "body:unrun-right-of-$operator",
                        "defmacro m, do: {row}.Short.r()",
                        helper = """
                        defmodule {row}.Short do
                          $statement
                          def r, do: :defined
                        end
                        """,
                    )
                }
                .toTypedArray(),
            // A match the walk ran inside an element, a value, an argument or a `case` subject runs once, not again with
            // what holds it.
            *listOf(
                "tuple" to "y = {x = Module.put_attribute(__MODULE__, :a, 1), 2}",
                "map-value" to "y = %{k: x = Module.put_attribute(__MODULE__, :a, 1)}",
                "call-argument" to "y = List.wrap(x = Module.put_attribute(__MODULE__, :a, 1))",
                "andalso-left" to "y = :erlang.andalso(x = Module.put_attribute(__MODULE__, :a, 1) == :ok, true)",
                "orelse-left" to "y = :erlang.orelse(x = Module.put_attribute(__MODULE__, :a, 1) == :error, false)",
                "and-left" to "y = (x = Module.put_attribute(__MODULE__, :a, 1) == :ok) and true",
                "case-subject" to "y = case x = Module.put_attribute(__MODULE__, :a, 1), do: (:ok -> 1)",
                "match-right" to "y = x = Module.put_attribute(__MODULE__, :a, 1)",
                "attribute-value" to "@b x = Module.put_attribute(__MODULE__, :a, 1)\ny = @b",
                "writer-argument" to "Module.put_attribute(__MODULE__, :b, x = Module.put_attribute(__MODULE__, :a, 1))\ny = @b",
                "struct-default" to "defstruct b: (x = Module.put_attribute(__MODULE__, :a, 1))\ny = 1",
            )
                .map { (position, statement) ->
                    macro(
                        "body:match-in-$position-runs-once",
                        "defmacro m, do: {row}.Once.r()",
                        helper = """
                        defmodule {row}.Once do
                          Module.register_attribute(__MODULE__, :a, accumulate: true)
                          $statement
                          _ = {x, y}
                          def r, do: @a
                        end
                        """,
                    )
                }
                .toTypedArray(),
            // A macro's output the walk ran inside a tuple runs once, not again with the tuple.
            macro(
                "body:match-in-macro-output-runs-once",
                "defmacro m, do: {row}.Once.r()",
                helper = """
                defmodule {row}.Quoted do
                  defmacro w do
                    quote do
                      z = Module.put_attribute(__MODULE__, :a, 1)
                    end
                  end
                end
                defmodule {row}.Once do
                  require {row}.Quoted
                  Module.register_attribute(__MODULE__, :a, accumulate: true)
                  y = {{row}.Quoted.w(), 2}
                  _ = y
                  def r, do: @a
                end
                """,
            ),
            macro(
                "body:match-in-imported-macro-output-runs-once",
                "defmacro m, do: {row}.Once.r()",
                helper = """
                defmodule {row}.Quoted do
                  defmacro w do
                    quote do
                      z = Module.put_attribute(__MODULE__, :a, 1)
                    end
                  end
                end
                defmodule {row}.Once do
                  import {row}.Quoted
                  Module.register_attribute(__MODULE__, :a, accumulate: true)
                  y = {w(), 2}
                  _ = y
                  def r, do: @a
                end
                """,
            ),
            macro(
                "body:assumed-raise-in-fn-rescued",
                "defmacro m, do: {row}.Caught.r()",
                helper = """
                defmodule {row}.Caught do
                  @a :before
                  try do
                    :lists.foreach(fn _ ->
                      _ = Application.fetch_env!(:nope, :unset_key)
                      Module.put_attribute(__MODULE__, :a, :after)
                    end, [1])
                  rescue
                    _ -> :ok
                  end
                  def r, do: @a
                end
                """,
                pins = raisesInElixir(":after", Source.SOURCE),
            ),
            macro(
                "body:assumed-raise-in-fn-rescued-by-callee",
                "defmacro m, do: {row}.Caught.r()",
                helper = """
                defmodule {row}.Safely do
                  def run(f) do
                    try do
                      f.()
                    rescue
                      _ -> :ok
                    end
                  end
                end
                defmodule {row}.Caught do
                  @a :before
                  {row}.Safely.run(fn ->
                    _ = Application.fetch_env!(:nope, :unset_key)
                    Module.put_attribute(__MODULE__, :a, :after)
                  end)
                  def r, do: @a
                end
                """,
                pins = raisesInElixir(":after", Source.SOURCE),
            ),
            macro(
                "body:assumed-raise-in-fn-module-rescued-by-callee",
                "defmacro m, do: {row}.Caught.r()",
                helper = """
                defmodule {row}.Safely do
                  def run(f) do
                    try do
                      f.()
                    rescue
                      _ -> :ok
                    end
                  end
                end
                defmodule {row}.Caught do
                  @a :before
                  {row}.Safely.run(fn ->
                    defmodule Inner do
                      _ = Application.fetch_env!(:nope, :unset_key)
                    end
                    Module.put_attribute(__MODULE__, :a, :after)
                  end)
                  def r, do: @a
                end
                """,
                pins = raisesInElixir(":after", Source.SOURCE),
            ),
            macro(
                "top:assumed-raise-in-fn-module-rescued-by-callee",
                "defmacro m, do: {row}.Later.r()",
                helper = """
                defmodule {row}.Safely do
                  def run(f) do
                    try do
                      f.()
                    rescue
                      _ -> :ok
                    end
                  end
                end
                {row}.Safely.run(fn ->
                  defmodule {row}.Inner do
                    _ = Application.fetch_env!(:nope, :unset_key)
                  end
                  defmodule {row}.Later do
                    def r, do: :defined
                  end
                end)
                """,
                pins = { source, level -> raisesInElixir(":defined", Source.SOURCE)(source, level) ?: OPAQUE },
            ),
            // An `fn` a native calls reads the arguments of each call, not what the walk gave its body.
            *listOf(
                "write" to "Module.put_attribute(__MODULE__, :a, :lists.foldl(fn x, acc -> {x, acc} end, nil, [1, 2]))",
                "match" to "y = :lists.foldl(fn x, acc -> {x, acc} end, nil, [1, 2])\nModule.put_attribute(__MODULE__, :a, y)",
                "block" to "@a nil\n:lists.foreach(fn x -> Module.put_attribute(__MODULE__, :a, {x, @a}); :ok end, [1, 2])",
                "attribute-block" to "@a nil\n:lists.foreach(fn x -> @a {x, @a}; :ok end, [1, 2])",
            )
                .map { (position, statement) ->
                    macro(
                        "body:fn-called-by-native-in-$position",
                        "defmacro m, do: {row}.Called.r()",
                        helper = """
                        defmodule {row}.Called do
                          $statement
                          def r, do: @a
                        end
                        """,
                    )
                }
                .toTypedArray(),
            // A write in a `for`'s element, block or match runs once each iteration, not again with what holds it.
            *listOf(
                "tuple" to "_ = for x <- [1, 2], do: {Module.put_attribute(__MODULE__, :a, x), 2}",
                "block" to "_ = for x <- [1, 2], do: (Module.put_attribute(__MODULE__, :a, x); 2)",
                "match" to "_ = for x <- [1, 2], do: (y = {Module.put_attribute(__MODULE__, :a, x), x}; y)",
            )
                .map { (position, statement) ->
                    macro(
                        "body:write-in-for-$position-runs-once",
                        "defmacro m, do: {row}.Each.r()",
                        helper = """
                        defmodule {row}.Each do
                          Module.register_attribute(__MODULE__, :a, accumulate: true)
                          $statement
                          def r, do: @a
                        end
                        """,
                    )
                }
                .toTypedArray(),
            // A write in a unit the walk steps out of order, as the body of an `fn` a call is given and never calls,
            // may run any number of times.
            macro(
                "body:write-in-unordered-unit",
                "defmacro m, do: {row}.Unordered.r()",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.Unordered do
                  Module.register_attribute(__MODULE__, :a, accumulate: true)
                  Enum.each([], fn _ -> Module.put_attribute(__MODULE__, :a, 1) end)
                  def r, do: @a
                end
                """,
            ),
            // A write whose value a match takes, in a unit stepped out of order because the statement holding it
            // declined, may run any number of times.
            macro(
                "body:taken-write-in-unordered-for",
                "defmacro m, do: {row}.UnorderedFor.r()",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.UnorderedFor do
                  Module.register_attribute(__MODULE__, :a, accumulate: true)

                  for _ <- String.to_charlist(inspect(self())) do
                    for y <- [1] do
                      _ = Module.put_attribute(__MODULE__, :a, y)
                    end
                  end

                  def r, do: @a
                end
                """,
            ),
            // A write whose value a match takes, in an `fn` a call is given and never calls: Elixir never runs it.
            macro(
                "body:taken-write-in-uncalled-fn",
                "defmacro m, do: {row}.Uncalled.r()",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.Uncalled do
                  Module.register_attribute(__MODULE__, :a, accumulate: true)

                  List.wrap(fn ->
                    y = {x = Module.put_attribute(__MODULE__, :a, 1), 2}
                    {x, y}
                  end)

                  def r, do: @a
                end
                """,
            ),
            // So does one in such an `fn` in a `case` clause the module body runs.
            macro(
                "body:taken-write-in-uncalled-fn-in-case",
                "defmacro m, do: {row}.UncalledInCase.r()",
                pins = CALLS_A_STOPPED_MODULE,
                helper = """
                defmodule {row}.UncalledInCase do
                  Module.register_attribute(__MODULE__, :a, accumulate: true)

                  case :ok do
                    :ok ->
                      List.wrap(fn ->
                        y = {x = Module.put_attribute(__MODULE__, :a, 1), 2}
                        {x, y}
                      end)
                  end

                  def r, do: @a
                end
                """,
            ),
            // A module-body `case`, `if` or `unless` whose subject is produced runs only its selected branch, with the
            // bindings its clause's pattern makes. The helper's function is called first, so it is loaded when its exports
            // are read.
            macro(
                "body:case-selects",
                "defmacro m, do: Macro.escape({{row}.C.g(), function_exported?({row}.C, :f, 0)})",
                helper = """
                defmodule {row}.C do
                  kind = :defp
                  case kind do
                    :def -> def f, do: 1
                    :defp -> defp f, do: 2
                  end
                  def g, do: f()
                end
                """,
            ),
            macro(
                "body:if-selects",
                "defmacro m, do: Macro.escape({{row}.I.g(), function_exported?({row}.I, :f, 0), function_exported?({row}.I, :f, 1)})",
                helper = """
                defmodule {row}.I do
                  x = true
                  if x do
                    def f, do: 1
                  else
                    def f(a), do: a
                  end
                  def g, do: :ok
                end
                """,
            ),
            macro(
                "body:if-selects-attribute",
                "defmacro m, do: Macro.escape({row}.AB.f())",
                helper = """
                defmodule {row}.AB do
                  x = false
                  if x do
                    @a 1
                  else
                    @a 2
                  end
                  def f, do: @a
                end
                """,
            ),
            macro(
                "body:case-selects-in-match",
                "defmacro m, do: Macro.escape({row}.N.f())",
                helper = """
                defmodule {row}.N do
                  x = 2
                  v =
                    case x do
                      2 ->
                        @a x
                        :two
                      _ ->
                        @a 0
                        :other
                    end
                  def f, do: {@a, unquote(v)}
                end
                """,
            ),
            macro(
                "body:case-selects-pattern-binding",
                "defmacro m, do: Macro.escape({row}.N2.f())",
                helper = """
                defmodule {row}.N2 do
                  s = {:k, 2}
                  v =
                    case s do
                      {:k, n} ->
                        @a n
                        :two
                      _ ->
                        @a 0
                        :other
                    end
                  def f, do: {@a, unquote(v)}
                end
                """,
            ),
            // The selected branch, and each followed `fn` call, runs with the bindings its own `=` makes.
            macro(
                "body:if-selects-binding",
                "defmacro m, do: Macro.escape({row}.IB.f())",
                helper = """
                defmodule {row}.IB do
                  x = true
                  if x do
                    y = 1
                    def f, do: unquote(y)
                  end
                end
                """,
            ),
            macro(
                "body:each-selects-binding",
                "defmacro m, do: Macro.escape({row}.EB.f())",
                helper = """
                defmodule {row}.EB do
                  Enum.each([2], fn n ->
                    y = n
                    def f, do: unquote(y)
                  end)
                end
                """,
            ),
            // A nested `if`, and a macro's output in a selected branch, are reached through it.
            macro(
                "body:if-selects-nested",
                "defmacro m, do: Macro.escape({row}.NI.f())",
                helper = """
                defmodule {row}.NI do
                  x = true
                  if x do
                    if x do
                      y = 1
                      def f, do: unquote(y)
                    end
                  end
                end
                """,
            ),
            macro(
                "body:if-selects-nested-defstruct",
                "defmacro m, do: Macro.escape({row}.NS.__struct__())",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.NS do
                  x = true
                  if x do
                    unless false do
                      defstruct [:a]
                    end
                  end
                end
                """,
            ),
            macro(
                "body:if-selects-defstruct",
                "defmacro m, do: Macro.escape({row}.SB.__struct__())",
                pins = { source, level ->
                    DECLINED_FROM_SOURCE(source, level)?.takeUnless { DEFSTRUCT_ESCAPES_STRUCT.isSufficient(level) }
                },
                unordered = true,
                helper = """
                defmodule {row}.SB do
                  x = true
                  if x do
                    defstruct [:a]
                  end
                end
                """,
            ),
            // A definition in the selected branch takes the attributes, as a statement's does.
            macro(
                "body:if-selects-file",
                "defmacro m, do: Macro.escape({row}.FD.g())",
                helper = """
                defmodule {row}.FD do
                  x = true
                  if x do
                    def f, do: 1
                  end
                  def g, do: @file
                end
                """,
            ),
            macro(
                "body:if-selects-doc",
                "defmacro m, do: Macro.escape({row}.DD.g())",
                helper = """
                defmodule {row}.DD do
                  x = true
                  if x do
                    @doc "a"
                    def f, do: 1
                  end
                  def g, do: @doc
                end
                """,
            ),
            // `elixir_quote:dot/5` joins the receiver, whose fragments are evaluated, to the evaluated name.
            use(
                "fragment:call-name-receiver",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    mod = String
                    fun = :upcase
                    def f(x), do: unquote(mod).unquote(fun)(x)
                    def g, do: f("a")
                  end
                end
                """,
            ),
            // A splice is checked by `list/2` once every fragment after it in its list is evaluated.
            use(
                "fragment:splice-before-raise",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    args = :not_a_list
                    def foo(unquote_splicing(args), unquote(raise "boom")), do: 1
                  end
                end
                """,
                ends = { "raised Elixir.RuntimeError" },
            ),
            // An unquoted call name is checked by `dot/5` once the call's arguments are evaluated.
            use(
                "fragment:call-name-before-raise",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    def foo, do: :erlang.unquote("bad")(unquote(raise "boom"))
                  end
                end
                """,
                ends = { "raised Elixir.RuntimeError" },
            ),
            // `raise` is `:erlang.error/2,3` on some legs, which names the caller's frame: here the body's own.
            use(
                "body:raise",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    @a raise(ArgumentError)
                  end
                end
                """,
                ends = { "raised Elixir.ArgumentError" },
            ),
            // A raise in an `after` body comes before a later one.
            use(
                "body:raise-in-after-argument",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    Module.put_attribute(__MODULE__, (receive do after 0 -> raise KeyError end), raise(ArgumentError))
                  end
                end
                """,
                ends = { "raised Elixir.KeyError" },
            ),
            use(
                "body:raise-in-after-match",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    _ = receive do after 0 -> raise KeyError end
                    @a raise(ArgumentError)
                  end
                end
                """,
                ends = { "raised Elixir.KeyError" },
            ),
            // The head's splice is checked before the body's fragments are evaluated.
            use(
                "fragment:head-splice-before-body",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    bad = :bad
                    def foo(unquote_splicing(bad)), do: unquote(raise "body")
                  end
                end
                """,
                ends = { "raised Elixir.ArgumentError" },
            ),
            // `do: unquote_splicing(x)` is `[{:do, ...}]`, a pair holding a splice, which Elixir quotes as `{:{}, [], [:do, 1]}`.
            use(
                "fragment:splice-in-tuple",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    x = [1]
                    def foo, do: unquote_splicing(x)
                  end
                end
                """,
                ends = { "raised missing_option" },
            ),
            // `[..., unquote_splicing(xs) | tail]` is `tail_list/3`, spliced where it is.
            use(
                "fragment:splice-before-tail",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    xs = [1, 2]
                    def foo, do: [0, unquote_splicing(xs) | [3]]
                  end
                end
                """,
            ),
            // `tail_list/3` needs an element to pair with the tail.
            use(
                "fragment:splice-empty-before-tail",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    xs = []
                    def foo(t), do: [unquote_splicing(xs) | t]
                  end
                end
                """,
                ends = { if (SPLICE_EMPTY_BEFORE_TAIL_RAISES.isSufficient(it)) "raised Elixir.ArgumentError" else "raised Elixir.MatchError" },
            ),
            // `tail_list/3` has no clause for a value that isn't a list, where `list/2` raises `ArgumentError`.
            use(
                "fragment:splice-non-list-before-tail",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    xs = 1
                    def foo(t), do: [0, unquote_splicing(xs) | t]
                  end
                end
                """,
                ends = { "raised Elixir.FunctionClauseError" },
            ),
            // `do_quote/2` quotes a pair as `{:{}, [], [...]}` when either element is a call to `unquote_splicing` of
            // any arity. Before v1.15 the body is the call, which is undefined.
            use(
                "fragment:pair-with-splicing-call",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    x = 1
                    def foo(unquote(x)), do: unquote_splicing(1, 2)
                  end
                end
                """,
                ends = { if (FUNCTION_ERRORS_CONTINUE.isSufficient(it)) "raised missing_option" else "raised undefined_function" },
            ),
            // A call written without parentheses has no arguments: `elixir_quote:dot/5` of `nil` builds one with none.
            use(
                "fragment:call-name-without-parentheses",
                """
                defmacro __using__(_) do
                  {:def, [], [{:g, [], []}, [do: {{:unquote, [], [:a]}, {{{:., [], [String, :unquote]}, [], [:upcase]}, [], nil}}]]}
                end
                """,
            ),
            // `dot/5` of `nil` reads a quoted call as the name and its arguments.
            use(
                "fragment:call-name-quoted-call",
                """
                defmacro __using__(_) do
                  {:def, [], [{:g, [], []}, [do: {{:unquote, [], [:a]}, {{{:., [], [String, :unquote]}, [], [{:{}, [], [:upcase, [], [1]]}]}, [], nil}}]]}
                end
                """,
            ),
            // The body each defines stays unknown.
            eex("eex:string", "EEx.function_from_string(:def, :f, \"<%= a %>\", [:a])"),
            eex("eex:defp", "EEx.function_from_string(:defp, :f, \"<%= a %>\", [:a])\ndef call(a), do: f(a)"),
            eex("eex:args-attribute", "@args [:a, :b]\nEEx.function_from_string(:def, :g, \"x\", @args)"),
            eex("eex:name-variable", "name = :h\nEEx.function_from_string(:def, name, \"x\")"),
            eex("eex:kind-variable", "kind = :def\nEEx.function_from_string(kind, :k, \"x\")"),
            eex(
                "eex:three-arity",
                "EEx.function_from_string(:def, :a1, \"x\")\nEEx.function_from_file(:def, :a2, \"$TEMPLATE\")",
            ),
            eex(
                "eex:options",
                """
                EEx.function_from_string(:def, :a1, "x", [:a], trim: true)
                EEx.function_from_string(:def, :a2, "x", [:a], engine: EEx.SmartEngine)
                EEx.function_from_file(:def, :a3, "$TEMPLATE", [:a], trim: true)
                """,
            ),
            eex("eex:for", "for n <- [:p, :q], do: EEx.function_from_string(:def, n, \"x\")"),
            eex("eex:enum-each", "Enum.each([:p, :q], fn n -> EEx.function_from_string(:def, n, \"x\") end)"),
            eex("eex:import", "import EEx\nfunction_from_string(:def, :u, \"x\")"),
            eex("eex:file", "EEx.function_from_file(:def, :t, \"$TEMPLATE\", [:assigns])"),
            // Elixir's `case kind` has no `:defmacro` clause.
            eex("eex:defmacro", "EEx.function_from_string(:defmacro, :m, \"x\")", ends = { "raised Elixir.CaseClauseError" }),
            // Elixir defines `call/0` and `k/0`: the kind isn't known, so neither branch's definition is certain.
            eex(
                "eex:kind-unknown",
                "kind = Application.get_env(:m2, :kind, :defp)\nEEx.function_from_string(kind, :k, \"x\")\ndef call, do: k()",
                ends = { "stopped at `use {row}`" },
            ),
            // A declined call before a module-body `case` leaves the branch to the subject.
            eex(
                "eex:declined-before-case",
                "kind = :def\n_ = EEx.compile_string(\"x\")\ncase kind do\n  :def -> def f, do: 1\n  :defp -> defp f, do: 2\nend",
            ),
            // A body fragment that can't be produced leaves the body unknown, and the module runs on.
            fragments("body:unknown-fragment", "x = Application.get_env(:m2, :x, :ok)\ndef f, do: unquote(x)"),
            fragments("body:unknown-splice", "l = Application.get_env(:m2, :l, [2])\ndef f, do: [1, unquote_splicing(l)]"),
            fragments("body:unknown-call-name", "g = Application.get_env(:m2, :g, :abs)\ndef f, do: unquote(g)(-1)"),
            fragments(
                "body:unknown-rescue",
                "x = Application.get_env(:m2, :x, :ok)\ndef f do\n  raise \"x\"\nrescue\n  _ -> unquote(x)\nend",
            ),
            fragments("body:unknown-uncalled-name", "n = Application.get_env(:m2, :n, :node)\ndef f, do: Kernel.unquote(n)"),
            // A helper whose input an unknown fragment gives is unknown too.
            fragments(
                "body:unknown-splice-then-splice",
                "l = Application.get_env(:m2, :l, [2])\nm = [3]\ndef f, do: [unquote_splicing(l), unquote_splicing(m)]",
            ),
            fragments(
                "body:declined-splice-then-splice",
                "m = [3]\ndef f, do: [unquote_splicing((:erlang.send(:erlang.self(), :decline); receive(do: (:decline -> [2]; x -> x), after: (0 -> [2])))), unquote_splicing(m)]",
            ),
            fragments(
                "body:splice-then-unknown-splice",
                "m = [1]\nl = Application.get_env(:m2, :l, [2])\ndef f, do: [unquote_splicing(m), unquote_splicing(l)]",
            ),
            // A splice's own value is checked before a later splice's unknown result: Elixir raises there whatever it holds.
            fragments(
                "body:invalid-splice-then-unknown-splice",
                "m = 1\nl = Application.get_env(:m2, :l, [2])\ndef f, do: [unquote_splicing(m), unquote_splicing(l)]",
                ends = { "raised Elixir.ArgumentError" },
            ),
            fragments(
                "body:splice-then-declined-splice",
                "m = [1]\ndef f, do: [unquote_splicing(m), unquote_splicing((:erlang.send(:erlang.self(), :decline); receive(do: (:decline -> [2]; x -> x), after: (0 -> [2]))))]",
            ),
            fragments(
                "body:unknown-left-call-name",
                "m = Application.get_env(:m2, :m, Kernel)\ndef f, do: unquote(m).unquote(:abs)(-1)",
            ),
            fragments(
                "body:unknown-then-invalid-fragment",
                "l = Application.get_env(:m2, :l, [2])\ndef f, do: [unquote_splicing(l), unquote({:a, :b, :c})]",
                ends = { "stopped at `use {row}`" },
            ),
            // So does one whose value holds an unknown part, which has no code.
            fragments(
                "body:holding-call",
                "v = Application.get_env(:m2, :v, \"x\")\ncode = quote(do: String.upcase(unquote(v)))\ndef f, do: unquote(code)\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-nested-call",
                "v = Application.get_env(:m2, :v, \"x\")\ncode = quote(do: String.upcase(unquote(v)))\ndef f(x), do: if(x, do: {1, [unquote(code)]})\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-list",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: unquote([1, v])\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-pair",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: unquote({:a, v})\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-splice",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [1, unquote_splicing([v])]\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-file-splice",
                "def f, do: [1, unquote_splicing([__ENV__.file])]\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-splice-before-tail",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [unquote_splicing([v]) | []]\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-splice-in-tail",
                "def f, do: [unquote_splicing([1]) | unquote([__ENV__.file])]\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-uncalled-name",
                "v = Application.get_env(:m2, :v, \"x\")\ncall = quote(do: foo(unquote(v)))\ndef f, do: Kernel.unquote(call)\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-rescue",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f do\n  raise \"x\"\nrescue\n  _ -> unquote([v])\nend\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-beside-code",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f(x), do: (y = x + 1; {y, unquote([v])})\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-macro",
                "v = Application.get_env(:m2, :v, \"x\")\ndefmacro f, do: unquote([v])\ndef after_it, do: 1",
            ),
            fragments(
                "body:holding-local-call",
                "v = Application.get_env(:m2, :v, \"x\")\ndef a, do: 1\ndef f, do: unquote({:a, [line: v], []})\ndef after_it, do: 1",
            ),
            // A second fragment is read as it would be beside a known one.
            fragments(
                "body:holding-then-invalid-fragment",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [unquote([v]), unquote({:a, :b, :c})]\ndef after_it, do: 1",
                ends = { "stopped at `use {row}`" },
            ),
            fragments(
                "body:holding-after-invalid-splice",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [unquote_splicing(1), unquote([v])]\ndef after_it, do: 1",
                ends = { "raised Elixir.ArgumentError" },
            ),
            // What Elixir raises at whatever the unknown part is, and a head, end the module as they did.
            fragments(
                "body:holding-invalid-splice",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [1, unquote_splicing({:a, v})]\ndef after_it, do: 1",
                ends = { "raised Elixir.ArgumentError" },
            ),
            fragments(
                "body:holding-then-invalid-splice",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f, do: [unquote_splicing([v]), unquote_splicing(1)]\ndef after_it, do: 1",
                ends = { "raised Elixir.ArgumentError" },
            ),
            fragments(
                "body:holding-head",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f(unquote([v])), do: 1\ndef after_it, do: 1",
                ends = { "stopped at `use {row}`" },
            ),
            fragments(
                "body:holding-default",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f(x \\\\ unquote([v])), do: x\ndef after_it, do: 1",
                ends = { "stopped at `use {row}`" },
            ),
            fragments(
                "body:holding-guard",
                "v = Application.get_env(:m2, :v, \"x\")\ndef f(x) when x == unquote([v]), do: x\ndef after_it, do: 1",
                ends = { "stopped at `use {row}`" },
            ),
            // The port doesn't have the body Elixir gives an `@on_definition` callback.
            use(
                "body:unknown-on-definition",
                """
                def on_def(env, _kind, _name, _args, _guards, body), do: Module.put_attribute(env.module, :n, length(body))

                defmacro __using__(_) do
                  quote unquote: false do
                    @on_definition {{row}, :on_def}
                    l = Application.get_env(:m2, :l, [2, 3])
                    def f, do: [1, unquote_splicing(l)]
                    if @n == 2, do: def(two, do: 2)
                  end
                end
                """,
                // A callback that declines stops the module whole.
                stopsAfter = "{:defmodule, [], [{:__aliases__, [], [:{token}, :Case0]}",
            ),
            // A head fragment that can't be produced still stops the definition, where Elixir defines it.
            fragments(
                "body:unknown-head",
                "name = Application.get_env(:m2, :n, :g)\ndef unquote(name)(), do: 1",
                ends = { "stopped at `use {row}`" },
            ),
            fragments(
                "body:unknown-guard",
                "v = Application.get_env(:m2, :v, 1)\ndef f(x) when x == unquote(v), do: x",
                ends = { "stopped at `use {row}`" },
            ),
            fragments(
                "body:unknown-guard-call-name",
                "g = Application.get_env(:m2, :g, :is_integer)\ndef f(x) when unquote(g)(x), do: x",
                ends = { "stopped at `use {row}`" },
            ),
            // A value the evaluator produces that isn't code still stops, where Elixir raises `ArgumentError`.
            fragments("body:invalid-fragment", "def f, do: unquote({:a, :b, :c})", ends = { "stopped at `use {row}`" }),
            // An implementation's body is the user's code where a macro's output carries it: where the evaluator can't
            // run it, Elixir may have raised, so a later raise stops.
            use(
                "impl:raise-after-declined-body",
                """
                defmacro __using__(_) do
                  quote unquote: false do
                    defimpl Inspect, for: {row}.X do
                      _ = (:erlang.send(:erlang.self(), :decline); receive do :decline -> raise KeyError after 0 -> raise KeyError end)
                      @a raise(ArgumentError)
                      def inspect(_, _), do: ""
                    end
                  end
                end
                """,
                ends = { "stopped at `use {row}`" },
            ),
            // Before v1.13 the body can write `@functions`, which `__protocol__(:functions)` unquotes sorted, and
            // `:lists.sort/1` of an improper list before OTP 29 declines.
            macro(
                "protocol:functions-improper",
                """
                defmacro m do
                  quote do
                    defprotocol P do
                      @functions [{:a, 1} | :x]
                      def f(x)
                    end
                  end
                end
                """,
                legs = { !protocolsCompile(it) },
                ends = { "stopped at `$ROW.m()`" },
            ),
            // A raising arm whose test the evaluator can't decide is passed over, as Elixir is taken to compile, and the
            // next arm is tried.
            macro(
                "branch:raising-arm-unless",
                """
                defmacro m do
                  unless Process.whereis(:init), do: raise("no init")
                  :ok
                end
                """,
            ),
            macro("branch:raising-arm-if", "defmacro m, do: if(Process.whereis(:init), do: :ok, else: raise(ArgumentError, \"no init\"))"),
            macro(
                "branch:raising-arm-case",
                """
                defmacro m do
                  case Process.whereis(:init) do
                    nil -> exit(:no_init)
                    _ -> :ok
                  end
                end
                """,
            ),
            macro(
                "branch:raising-arm-cond",
                """
                defmacro m do
                  cond do
                    Process.whereis(:init) == nil -> throw(:no_init)
                    true -> :ok
                  end
                end
                """,
            ),
            macro(
                "branch:raising-arm-def",
                """
                defp check(nil), do: :erlang.error(:no_init, [nil])
                defp check(_), do: :ok
                defmacro m, do: check(:erlang.whereis(:init))
                """,
            ),
            macro("branch:raising-arm-fn", "defmacro m, do: (fn nil -> raise \"no init\"; _ -> :ok end).(:erlang.whereis(:init))"),
            macro(
                "branch:raising-arm-with",
                """
                defmacro m do
                  with {:ok, _} <- {:error, :erlang.whereis(:init)} do
                    :bad
                  else
                    {:error, :undefined} -> raise ArgumentError, "no init"
                    {:error, _} -> :ok
                  end
                end
                """,
            ),
            macro(
                "branch:raising-arm-caught",
                """
                defmacro m do
                  try do
                    case :erlang.whereis(:init) do
                      :undefined -> throw(:no_init)
                      _ -> :ok
                    end
                  catch
                    :no_init -> :caught
                  end
                end
                """,
            ),
            macro(
                "branch:assumed-raise-rescued",
                """
                defmacro m do
                  try do
                    Application.fetch_env!(:nope, :unset_key)
                    :body
                  rescue
                    ArgumentError -> :rescued
                  end
                end
                """,
                pins = raisesInElixir(":body"),
            ),
            // A read that can't raise is answered there.
            macro(
                "branch:declared-read-in-try",
                """
                defmacro m do
                  try do
                    {Application.fetch_env!(:elixir, :check_endianness), Application.get_env(:elixir, :check_endianness)}
                  rescue
                    ArgumentError -> :rescued
                  end
                end
                """,
            ),
            // A bang read of a key nothing sets raises `ArgumentError`, which a rescue of it takes.
            macro(
                "body:unset-bang-read-rescued",
                "defmacro m, do: Macro.escape({row}.UR.r())",
                helper = """
                defmodule {row}.UR do
                  @f (try do
                    Application.fetch_env!(:elixir, :unset_key)
                  rescue
                    ArgumentError -> :rescued
                  end)
                  @c (try do
                    Application.compile_env!(:elixir, [:unset_key, :sub])
                  rescue
                    ArgumentError -> :rescued
                  end)
                  def r, do: {@f, @c}
                end
                """,
            ),
            // `String.to_integer/1` of a binary not known gives an integer not known, as in `config/runtime.exs`.
            macro(
                "body:integer-not-known-is-integer",
                "defmacro m, do: {row}.Port.r()",
                helper = """
                defmodule {row}.Port do
                  @a is_integer(String.to_integer(System.get_env("PORT", "4000")))
                  def r, do: @a
                end
                """,
            ),
            macro(
                "body:integer-not-known-is-number",
                "defmacro m, do: {row}.Port.r()",
                helper = """
                defmodule {row}.Port do
                  @a is_number(String.to_integer(System.get_env("PORT", "4000")))
                  def r, do: @a
                end
                """,
            ),
            macro(
                "body:integer-not-known-guard",
                "defmacro m, do: {row}.Port.r()",
                helper = """
                defmodule {row}.Port do
                  @a (case String.to_integer(System.get_env("PORT", "4000")) do
                    n when is_integer(n) -> :int
                    _ -> :other
                  end)
                  @b (case String.to_integer(System.get_env("PORT", "4000")) do
                    b when is_binary(b) -> :bin
                    _ -> :other
                  end)
                  def r, do: {@a, @b}
                end
                """,
            ),
            // Arithmetic on it declines, never reading a sample integer for it.
            macro(
                "body:integer-not-known-arithmetic",
                "defmacro m, do: {row}.Port.r()",
                helper = """
                defmodule {row}.Port do
                  @a String.to_integer(System.get_env("PORT", "4000")) + 1
                  def r, do: @a
                end
                """,
                pins = DECLINED_FROM_SOURCE,
            ),
            // A `try` body over a value not known is taken to succeed, so the code after it runs.
            macro(
                "body:try-over-integer-not-known",
                "defmacro m, do: Macro.escape({{row}.Port.r(), {row}.Port.after_try()})",
                helper = """
                defmodule {row}.Port do
                  n =
                    try do
                      String.to_integer(System.get_env("PORT", "4000"))
                    rescue
                      ArgumentError -> 0
                    end
                  @a is_integer(n)
                  def r, do: @a
                  def after_try, do: :present
                end
                """,
            ),
            // One over a known value that raises is rescued.
            macro(
                "body:try-over-integer-known-to-raise",
                "defmacro m, do: Macro.escape({{row}.Port.r(), {row}.Port.after_try()})",
                helper = """
                defmodule {row}.Port do
                  x = "a"
                  n =
                    try do
                      String.to_integer(x)
                    rescue
                      ArgumentError -> 0
                    end
                  @a n
                  def r, do: @a
                  def after_try, do: :present
                end
                """,
            ),
            macro(
                "branch:raising-arm-rescued-in-call",
                """
                defp check(:undefined), do: raise("no init")
                defp check(_), do: :ok
                defmacro m do
                  try do
                    check(:erlang.whereis(:init))
                  rescue
                    _ -> :rescued
                  end
                end
                """,
            ),
            macro(
                "branch:raising-arm-in-try-after",
                """
                defmacro m do
                  try do
                    case :erlang.whereis(:init) do
                      :undefined -> exit(:no_init)
                      _ -> :ok
                    end
                  after
                    :done
                  end
                end
                """,
            ),
            macro(
                "branch:cond-test-passed-over-in-try",
                """
                defmacro m do
                  try do
                    cond do
                      :file.set_cwd(".") == :ok -> raise "no"
                      Process.whereis(:init) -> :ok
                      true -> :ok
                    end
                  rescue
                    _ -> :rescued
                  end
                end
                """,
                pins = raisesInElixir(":ok"),
            ),
            macro(
                "branch:raising-arm-after-try",
                """
                defmacro m do
                  _ = try(do: :ok, catch: (_ -> :caught))
                  case :erlang.whereis(:init) do
                    :undefined -> exit(:no_init)
                    _ -> :ok
                  end
                end
                """,
            ),
            // A later arm whose test is unknown, no raising arm, an operand chosen by no arm, and a declined argument
            // still decline. `Process.info/2` declines, as `:erlang.process_info/2` has no row, where a value that isn't
            // known would be joined.
            macro(
                "branch:two-arms-left",
                """
                defmacro m do
                  case Process.info(self(), :status) do
                    nil -> raise "no init"
                    :a -> :a
                    _ -> :ok
                  end
                end
                """,
                pins = DECLINED,
            ),
            macro("branch:no-raising-arm-single-clause", "defmacro m, do: if(Process.info(self(), :status), do: :ok)", pins = DECLINED),
            macro("branch:andalso-unknown-left", "defmacro m, do: Process.whereis(:init) == nil and raise(\"no init\")"),
            macro(
                "branch:raising-arm-call-argument",
                """
                defp check(nil), do: raise("no init")
                defp check(_), do: :ok
                defmacro m, do: check(Process.info(self(), :status))
                """,
                pins = DECLINED,
            ),
            // A subject or head whose decline ended in a raise, or was given a module being compiled, isn't passed
            // over.
            macro(
                "branch:raising-arm-subject-ended",
                """
                defp f, do: Process.info(self(), :status)

                defmacro m do
                  case {f(), Map.fetch!(%{}, :k)} do
                    {nil, _} -> raise "no init"
                    _ -> :ok
                  end
                end
                """,
                pins = DECLINED,
            ),
            // A later read sees what a passed-over subject or head wrote: here, nothing the evaluator knows.
            *listOf(
                "subject-given" to "case g(__CALLER__.module) do\n    nil -> raise \"no init\"\n    _ -> :ok\n  end",
                "cond-given" to "cond do\n    g(__CALLER__.module) == nil -> raise \"no init\"\n    true -> :ok\n  end",
            )
                .map { (id, choice) ->
                    Row(
                        "branch:raising-arm-$id",
                        "defp g(module) do\n  text = inspect(Process.info(self(), :status))\n  Module.put_attribute(module, :a, 2)\n  text\nend\n\ndefmacro w do\n  $choice\nend\n\ndefmacro m, do: Module.get_attribute(__CALLER__.module, :a)",
                        "$ROW.m()",
                        "require $ROW\n$ROW.w()\n_ = $ROW.m()",
                        "$ROW.w()",
                        listOf(ROW),
                        SourceRun.ANSWERS,
                        EVERY_LEG,
                        DECLINED,
                        null,
                    )
                }
                .toTypedArray(),
            // `:erlang.raise/3` returns `badarg` where its arguments aren't valid, so it isn't declared never to
            // return.
            macro(
                "branch:raising-arm-reraise",
                """
                defmacro m do
                  case Process.info(self(), :status) do
                    nil -> :erlang.raise(:error, :no_init, [])
                    _ -> :ok
                  end
                end
                """,
                pins = DECLINED,
            ),
            // Arms nested past the thread's stack, which the BEAM's holds, decline at the outermost, given only what the
            // arms were: the test that holds them declines given nothing, so the raising arm is passed over.
            macro(
                "branch:arms-nested-past-the-stack",
                """
                defmacro m do
                  cond do
                    (if Process.whereis(:init), do: deep(100_000), else: 0) == :never -> raise "never"
                    true -> :ok
                  end
                end

                defp deep(0), do: 0
                defp deep(n), do: 1 + deep(n - 1)
                """,
            ),
            // `ExUnit.Case.__using__/1`'s check before its `quote`, up to v1.13.4.
            use(
                "branch:whereis-unless",
                """
                defmacro __using__(_) do
                  unless Process.whereis(:init) do
                    raise "no init"
                  end

                  quote(do: def(f, do: 1))
                end
                """,
            ),
            // `assert pat = expr` reads `Macro.Env.to_match/1` of the caller, and binds the pattern's variables.
            Row(
                "branch:assert-match",
                "defmacro m, do: quote(do: ExUnit.Assertions.assert({:ok, var!(x)} = {:ok, 1}))",
                "$ROW.m()",
                "require ExUnit.Assertions\nrequire $ROW\n$ROW.m()\ndef unquote(:\"f#{x}\")(), do: 1",
                "$ROW.m()",
                listOf(ROW, "ExUnit.Assertions"),
                SourceRun.ANSWERS,
                EVERY_LEG,
                UNPINNED,
                null,
            ),
            // Each field of `__CALLER__`, the env at the call. The file and line are the oracle's own, and its requires
            // hold every row's module, so only the defaults and this row's are compared.
            *listOf("aliases", "context", "context_modules", "function", "functions", "macro_aliases", "macros", "module")
                .map { field -> macro("env:caller-$field", "defmacro m, do: Macro.escape(__CALLER__.$field)") }
                .toTypedArray(),
            // A macro's quoted `alias` adds the alias to the env's `macro_aliases`, with the quote's counter.
            macro(
                "env:env-macro_aliases-held",
                """
                require {row}.Aliasing
                {row}.Aliasing.a()
                @held Macro.escape(__ENV__.macro_aliases)
                defmacro m, do: @held
                """,
                helper = """
                defmodule {row}.Aliasing do
                  defmacro a, do: quote(do: alias(List.Chars, as: C))
                end
                """,
            ),
            macro("env:caller-requires", "defmacro m, do: Enum.filter(__CALLER__.requires, &(&1 in [Application, Kernel, __MODULE__]))"),
            macro("env:caller-file", "defmacro m, do: is_binary(__CALLER__.file)"),
            macro("env:caller-line", "defmacro m, do: is_integer(__CALLER__.line)"),
            // A module body's are the compiler's process state.
            macro("env:caller-lexical_tracker", "defmacro m, do: Macro.escape(__CALLER__.lexical_tracker)", pins = DECLINED),
            macro("env:caller-tracers", "defmacro m, do: Macro.escape(__CALLER__.tracers)", pins = DECLINED),
            // The caller's variables, each a definition named from it, so the table shows them.
            caller(
                "env:caller-versioned_vars",
                "defmacro m, do: for({{n, _}, v} <- __CALLER__.versioned_vars, do: quote(do: def(unquote(:\"#{n}_#{v}\")(), do: 1)))",
                VARIABLES,
                legs = VERSIONED_VARS_LEGS,
            ),
            caller(
                "env:caller-current_vars",
                "defmacro m, do: for({{n, _}, v} <- elem(__CALLER__.current_vars, 0), do: quote(do: def(unquote(:\"#{n}_#{v}\")(), do: 1)))",
                VARIABLES,
                legs = UNVERSIONED_VARS_LEGS,
            ),
            // The oracle's `Macro.expand_once/2` runs in its own batch's state, so only the caller, which binds `y`, defines.
            caller(
                "env:caller-current_vars-write",
                """
                defmacro m do
                  case __CALLER__.current_vars do
                    {%{{:y, nil} => _}, false} -> quote(do: def(w_false, do: 1))
                    {%{{:y, nil} => _}, write} -> for({{n, _}, v} <- write, do: quote(do: def(unquote(:"w_#{n}_#{v}")(), do: 1)))
                    _ -> :ok
                  end
                end
                """,
                VARIABLES,
                legs = UNVERSIONED_VARS_LEGS,
            ),
            caller(
                "env:caller-unused_vars",
                """
                defmacro m do
                  case __CALLER__.current_vars do
                    {%{{:y, nil} => _}, _} -> quote(do: def(unquote(:"v#{elem(__CALLER__.unused_vars, 1)}")(), do: 1))
                    _ -> :ok
                  end
                end
                """,
                VARIABLES,
                legs = UNVERSIONED_VARS_LEGS,
            ),
            // `ExState` holds no unused variables, nor the variables Elixir adds to `vars` outside a match.
            macro(
                "env:caller-unused_vars-map",
                "defmacro m, do: Macro.escape(elem(__CALLER__.unused_vars, 0))",
                legs = UNVERSIONED_VARS_LEGS,
                pins = DECLINED,
            ),
            macro("env:caller-vars", "defmacro m, do: Macro.escape(__CALLER__.vars)", legs = UNVERSIONED_VARS_LEGS, pins = DECLINED),
            macro("env:caller-prematch_vars", "defmacro m, do: Macro.escape(__CALLER__.prematch_vars)", legs = UNVERSIONED_VARS_LEGS),
            macro("env:caller-contextual_vars", "defmacro m, do: Macro.escape(__CALLER__.contextual_vars)", legs = UNVERSIONED_VARS_LEGS),
            // In a match, the variables read before it.
            caller(
                "env:caller-prematch_vars-match",
                """
                defmacro m do
                  case __CALLER__.prematch_vars do
                    {read, _} -> Module.put_attribute(__CALLER__.module, :prematch, :"p#{Enum.reduce(read, "", fn {{n, _}, v}, acc -> acc <> "_#{n}_#{v}" end)}")
                    _ -> :ok
                  end

                  quote(do: _)
                end
                """,
                VARIABLES,
                statement = "$ROW.m() = 2\ndef unquote(@prematch || :none)(), do: 1",
                legs = UNVERSIONED_VARS_LEGS,
            ),
            caller(
                "env:caller-Macro.Env.vars",
                "defmacro m, do: for({n, _} <- Macro.Env.vars(__CALLER__), do: quote(do: def(unquote(n)(), do: 1)))",
                VARIABLES,
            ),
            caller(
                "env:caller-to_match",
                """
                defmacro m do
                  e = Macro.Env.to_match(__CALLER__)

                  names =
                    case Map.get(e, :prematch_vars) do
                      {read, _} -> for {{n, _}, v} <- read, do: :"#{n}_#{v}"
                      _ -> []
                    end

                  defs = for n <- names, do: quote(do: def(unquote(n)(), do: 1))
                  {:__block__, [], [quote(do: def(context, do: unquote(e.context))) | defs]}
                end
                """,
                VARIABLES,
            ),
            // Each field of `__ENV__` in the macro's body, which has a variable bound. The file and line are the oracle's,
            // and before 1.13 its context modules hold every row module before this one.
            *listOf(
                "aliases", "context", "function", "functions", "lexical_tracker", "macro_aliases", "macros", "module",
                "requires", "tracers",
            )
                .map { field -> macro("env:env-$field", "defmacro m do\n  x = 1\n  _ = x\n  Macro.escape(__ENV__.$field)\nend") }
                .toTypedArray(),
            macro("env:env-context_modules", "defmacro m, do: Enum.take(__ENV__.context_modules, 1)"),
            macro("env:env-file", "defmacro m, do: is_binary(__ENV__.file)"),
            macro("env:env-line", "defmacro m, do: is_integer(__ENV__.line)"),
            macro("env:env-versioned_vars", "defmacro m do\n  x = 1\n  _ = x\n  Macro.escape(__ENV__.versioned_vars)\nend", legs = VERSIONED_VARS_LEGS),
            *listOf("contextual_vars", "current_vars", "prematch_vars")
                .map { field ->
                    macro("env:env-$field", "defmacro m do\n  x = 1\n  _ = x\n  Macro.escape(__ENV__.$field)\nend", legs = UNVERSIONED_VARS_LEGS)
                }
                .toTypedArray(),
            // Each `rescue` around the code adds its own `:__STACKTRACE__`.
            macro(
                "env:env-contextual_vars-nested-rescue",
                """
                defmacro m do
                  try do
                    raise "a"
                  rescue
                    _ ->
                      try do
                        raise "b"
                      rescue
                        _ -> __ENV__.contextual_vars
                      end
                  end
                end
                """,
                legs = UNVERSIONED_VARS_LEGS,
            ),
            macro(
                "env:env-unused_vars",
                "defmacro m do\n  x = 1\n  _ = x\n  elem(__ENV__.unused_vars, 1)\nend",
                legs = UNVERSIONED_VARS_LEGS,
            ),
            macro(
                "env:env-unused_vars-map",
                "defmacro m do\n  x = 1\n  _ = x\n  Macro.escape(elem(__ENV__.unused_vars, 0))\nend",
                legs = UNVERSIONED_VARS_LEGS,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "env:env-vars",
                "defmacro m do\n  x = 1\n  _ = x\n  Macro.escape(__ENV__.vars)\nend",
                legs = UNVERSIONED_VARS_LEGS,
                pins = DECLINED_FROM_SOURCE,
            ),
            macro(
                "native:ordsets-is_element",
                "defmacro m, do: [:ordsets.is_element(2, [1, 3]), :ordsets.is_element(0, [1]), :ordsets.is_element(1, [1]), :ordsets.is_element(1, [])]",
            ),
            macro("native:md5", "defmacro m, do: :erlang.md5(\"abc\")"),
            macro("native:md5-iolist", "defmacro m, do: :erlang.md5([\"a\", [98, \"c\"], 255 | \"d\"])"),
            macro("native:md5-badarg", "defmacro m, do: :erlang.md5([256])"),
            // A list of 2^21 empty lists, whose parts share one another, as `iolist_to_binary/1` reads it.
            macro(
                "native:md5-past-the-node-limit",
                """
                defmacro m, do: :erlang.md5(nest([], 21))

                defp nest(x, 0), do: x
                defp nest(x, n), do: nest([x, x], n - 1)
                """,
                pins = DECLINED,
            ),
            macro("native:maps-keys", "defmacro m, do: :maps.keys(%{\"b\" => 1, \"a\" => 2})"),
            // A struct is a map to `maps:keys/1`, whose atom keys' order from OTP 26 the VM keeps.
            macro("native:maps-keys-struct", "defmacro m, do: :maps.keys(1..2)", legs = { !MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) }),
            // Elixir's order is the atoms' index in the VM, so only the set is compared.
            macro("native:maps-keys-struct-sorted", "defmacro m, do: :lists.sort(:maps.keys(1..2))", legs = { MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) }),
            macro("native:atom_to_list", "defmacro m, do: :erlang.atom_to_list(:abc)"),
            macro("native:binary-at", """defmacro m, do: [:binary.at("abc", 0), :binary.at("abc", 2)]"""),
            macro("native:binary-at-badarg", """defmacro m, do: :binary.at("abc", 3)"""),
            macro("native:binary-at-bitstring", "defmacro m, do: :binary.at(<<1, 2::4>>, 0)"),
            // Terms that compare equal give the first.
            macro("native:min", "defmacro m, do: [:erlang.min(1, 2), :erlang.min(2, 1), :erlang.min(1, 1.0), :erlang.min(1.0, 1), :erlang.min(:a, 1)]"),
            macro("native:max", "defmacro m, do: [:erlang.max(1, 2), :erlang.max(2, 1), :erlang.max(1, 1.0), :erlang.max(1.0, 1), :erlang.max(:a, 1)]"),
            macro(
                "native:integer-to-binary",
                """
                defmacro m do
                  [
                    :erlang.integer_to_binary(0),
                    :erlang.integer_to_binary(-123),
                    :erlang.integer_to_binary(1${"0".repeat(30)}),
                    :erlang.integer_to_binary(255, 16),
                    :erlang.integer_to_binary(-255, 2),
                    :erlang.integer_to_binary(35, 36),
                    Integer.to_string(7),
                    Integer.to_string(-10, 16)
                  ]
                end
                """,
            ),
            macro("native:integer-to-binary-float", "defmacro m, do: :erlang.integer_to_binary(1.0)"),
            macro("native:integer-to-binary-float-base", "defmacro m, do: :erlang.integer_to_binary(1.0, 10)"),
            macro("native:integer-to-binary-base-37", "defmacro m, do: :erlang.integer_to_binary(1, 37)"),
            macro("native:integer-to-binary-base-1", "defmacro m, do: :erlang.integer_to_binary(1, 1)"),
            macro("native:integer-to-binary-base-atom", "defmacro m, do: :erlang.integer_to_binary(1, :a)"),
            macro(
                "native:to-string-chardata",
                "defmacro m, do: [to_string(~c\"abc\"), to_string([?a, \"b\", [?c]]), to_string([]), to_string([233, 128512])]",
            ),
            // `List.to_string/1` raises `ArgumentError` or `UnicodeConversionError` where `unicode` would give `badarg`.
            macro("native:to-string-not-chardata", "defmacro m, do: to_string([:a])", pins = DECLINED),
            macro("native:to-string-no-code-point", "defmacro m, do: to_string([55296])", pins = DECLINED),
            macro("native:to-string-incomplete", "defmacro m, do: to_string([<<195>>])", pins = DECLINED),
            // Elixir's static options, which its boot sets.
            macro("native:identifier_tokenizer", "defmacro m, do: :elixir_config.identifier_tokenizer()"),
            macro("native:is_bootstrap", "defmacro m, do: :elixir_config.is_bootstrap()"),
            macro(
                "native:elixir_config-get",
                "defmacro m, do: [:elixir_config.get(:identifier_tokenizer, :x), :elixir_config.get(:bootstrap)]",
                legs = { !STATIC_OPTIONS_IN_PERSISTENT_TERM.isSufficient(it) },
            ),
            // Every other key varies with how Mix runs Elixir; from v1.13 the static options aren't in the table.
            macro("native:elixir_config-get-other-key", "defmacro m, do: :elixir_config.get(:docs, :x)", pins = DECLINED),
            macro(
                "native:elixir_config-get-static-key",
                "defmacro m, do: :elixir_config.get(:bootstrap, :x)",
                legs = STATIC_OPTIONS_IN_PERSISTENT_TERM::isSufficient,
                pins = DECLINED,
            ),
            macro("native:special_form", "defmacro m, do: [:elixir_import.special_form(:case, 2), :elixir_import.special_form(:case, 1), :elixir_import.special_form(:fn, :x), :elixir_import.special_form(:foo, 1)]"),
            // `Enumerable.Map` reduces `:maps.to_list/1` of the map; a struct reduces through its own implementation.
            macro("enumerate:map-binary-keys", "defmacro m, do: for({k, v} <- %{\"b\" => 1, \"a\" => 2}, do: {k, v})"),
            macro("enumerate:map-one-atom-key", "defmacro m, do: for({k, v} <- %{a: 1}, do: {k, v})"),
            macro("enumerate:map-two-atom-keys", "defmacro m, do: for({k, v} <- %{a: 1, b: 2}, do: {k, v})", legs = { !MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) }),
            macro("enumerate:map-two-atom-keys-sorted", "defmacro m, do: :lists.sort(for({k, v} <- %{a: 1, b: 2}, do: {k, v}))", legs = { MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(it) }),
            macro(
                "enumerate:map-33-keys",
                "defmacro m, do: for({k, _} <- %{${(1..33).joinToString(", ") { "$it => $it" }}}, do: k)",
                pins = DECLINED,
            ),
            macro("enumerate:struct", "defmacro m, do: for(x <- MapSet.new([1]), do: x)", pins = DECLINED),
            // A module-body `fn` is expanded once, with its parameter a variable of its body, however often it is called.
            use(
                "body:fn-params-bound",
                """
                defmacro names do
                  module = __CALLER__.module
                  Module.put_attribute(module, :expanded, (Module.get_attribute(module, :expanded) || 0) + 1)
                  Module.put_attribute(module, :names, for({n, _} <- Macro.Env.vars(__CALLER__), do: n))
                  :ok
                end

                defmacro __using__(_) do
                  quote unquote: false do
                    require {row}
                    f = fn param -> {row}.names() end
                    f.(1)
                    f.(2)
                    def unquote(:"expanded_#{@expanded}")(), do: 1
                    for n <- @names, do: def(unquote(n)(), do: 1)
                  end
                end
                """,
            ),
            // `Mix.Generator`'s embeds run from the leg's `Dbgi`, and are defined as Elixir defines them.
            generator(
                "text:string",
                "require Mix.Generator\nMix.Generator.embed_text(:error, \"There was an error!\")\ndef call, do: error_text()",
                "Mix.Generator.embed_text(:error, \"There was an error!\")",
            ),
            generator("text:binary-name", "require Mix.Generator\nMix.Generator.embed_text(\"err\", \"x\")", "Mix.Generator.embed_text(\"err\", \"x\")"),
            generator("text:integer-name", "require Mix.Generator\nMix.Generator.embed_text(1, \"x\")", "Mix.Generator.embed_text(1, \"x\")"),
            generator("text:variable-name", "require Mix.Generator\nname = :h\nMix.Generator.embed_text(name, \"x\")", "Mix.Generator.embed_text(:h, \"x\")"),
            generator("text:attribute", "require Mix.Generator\n@n :a\n@c \"x\"\nMix.Generator.embed_text(@n, @c)", "Mix.Generator.embed_text(:a, \"x\")"),
            generator("text:alias", "require Mix.Generator, as: G\nG.embed_text(:a, \"x\")", "Mix.Generator.embed_text(:a, \"x\")"),
            generator("text:import", "import Mix.Generator\nembed_text(:u, \"x\")", "Mix.Generator.embed_text(:u, \"x\")"),
            generator(
                "text:for",
                "require Mix.Generator\nfor n <- [:p, :q], do: Mix.Generator.embed_text(n, \"x\")",
                "Mix.Generator.embed_text(:p, \"x\")",
            ),
            generator("text:from-file", "require Mix.Generator\nMix.Generator.embed_text(:t, from_file: \"$TEMPLATE\")", "Mix.Generator.embed_text(:t, from_file: \"$TEMPLATE\")"),
            generator(
                "text:unknown-contents",
                "require Mix.Generator\nMix.Generator.embed_text(:a, Application.get_env(:app, :c, \"x\"))\ndef call, do: a_text()",
                "Mix.Generator.embed_text(:a, Application.get_env(:app, :c, \"x\"))",
            ),
            // Elixir defines `a_text/0`; the name is a head fragment the evaluator can't produce.
            generator(
                "text:unknown-name",
                "require Mix.Generator\nMix.Generator.embed_text(Application.get_env(:app, :n, :a), \"x\")",
                "Mix.Generator.embed_text(Application.get_env(:app, :n, :a), \"x\")",
                ends = { "stopped at `Mix.Generator.embed_text(Application.get_env(:app, :n, :a), \"x\")`" },
            ),
            generator(
                "text:bad-contents",
                "require Mix.Generator\nMix.Generator.embed_text(:x, 1)",
                "Mix.Generator.embed_text(:x, 1)",
                ends = { "raised Elixir.ArgumentError" },
            ),
            generator(
                "text:kind-conflict",
                "require Mix.Generator\ndef a_text, do: 1\nMix.Generator.embed_text(:a, \"x\")",
                "Mix.Generator.embed_text(:a, \"x\")",
                ends = { "raised changed_kind" },
            ),
            generator(
                "template:string",
                "require Mix.Generator\nMix.Generator.embed_template(:log, \"Log: <%= @log %>\")\ndef call, do: log_template(log: 1)",
                "Mix.Generator.embed_template(:log, \"Log: <%= @log %>\")",
            ),
            generator("template:import", "import Mix.Generator\nembed_template(:u, \"x\")", "Mix.Generator.embed_template(:u, \"x\")"),
            // `ecto_sql`'s `mix ecto.gen.migration`.
            generator(
                "template:heredoc-import",
                """
                import Mix.Generator

                embed_template(:migration, $QUOTES
                defmodule <%= inspect @mod %> do
                  use Ecto.Migration
                end
                $QUOTES)

                def run(mod), do: migration_template(mod: mod)
                """,
                "Mix.Generator.embed_template(:migration, \"\"\"\ndefmodule <%= inspect @mod %> do\n  use Ecto.Migration\nend\n\"\"\")",
            ),
            generator(
                "template:for",
                "require Mix.Generator\nfor n <- [:p, :q], do: Mix.Generator.embed_template(n, \"x\")",
                "Mix.Generator.embed_template(:p, \"x\")",
            ),
            generator(
                "template:from-file",
                "require Mix.Generator\nMix.Generator.embed_template(:t, from_file: \"$TEMPLATE\")",
                "Mix.Generator.embed_template(:t, from_file: \"$TEMPLATE\")",
            ),
            generator(
                "template:bad-contents",
                "require Mix.Generator\nMix.Generator.embed_template(:x, 1)",
                "Mix.Generator.embed_template(:x, 1)",
                ends = { "raised Elixir.ArgumentError" },
            ),
            // Elixir defines `a_template/1`; which branch of the `case` runs isn't known, so `@file file` stops the module.
            generator(
                "template:unknown-contents",
                "require Mix.Generator\nMix.Generator.embed_template(:a, Application.get_env(:app, :c, \"x\"))\ndef call, do: a_template([])",
                "Mix.Generator.embed_template(:a, Application.get_env(:app, :c, \"x\"))",
                ends = { "stopped at `Mix.Generator.embed_template(:a, Application.get_env(:app, :c, \"x\"))`" },
            ),
            // The file's path is a binary the module reads: it is no atom, so `defoverridable` raises.
            moduleBody(
                "overridable:unread-name",
                "def f, do: 1\nn = __ENV__.file\ndefoverridable [{n, 0}]",
                "defoverridable([{:f, 0}])",
                ends = { "raised overridable_bad_element" },
            ),
            // The evaluator produces no expansion of `defstruct` or `def`, so the row's call is one it does.
            moduleBody(
                "struct:unread-default",
                "f = __ENV__.file\ndefstruct a: f\ndef call, do: %__MODULE__{}.a",
                "defoverridable(call: 0)",
            ),
        )
    }
}
