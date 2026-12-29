package org.elixir_lang.expander

import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_ESCAPES_STRUCT
import org.elixir_lang.language_level.ElixirLanguageFeature.RAISE_ERROR_INFO

/** A `try` whose body may raise on an unknown: the body is taken to succeed, as outside a `try`. */
class ConfigTryHeavyTest : ConfigHeavyTestCase() {
    fun testARescueOfAFetchThatMayRaise() = assertRescued("System.fetch_env!(\"X\")")

    fun testAnElseAfterARescue() = assertElseAfterARescue("System.fetch_env!(\"X\")")

    fun testAConfigPastARaise() = assertConfigPastARaise("System.fetch_env!(\"X\")")

    /** Elixir raises `TryClauseError` out of the `try` wherever its body succeeds. */
    fun testAnElseWithNoClauseThatMatches() =
        assertEquals(
            "declined",
            keyBeside(
                "(try do System.fetch_env!(\"X\") rescue TryClauseError -> 1; _ -> 0 else :never -> 2 end)",
            ),
        )

    fun testARescueThatMayRaise() = assertRescueThatMayRaise("System.fetch_env!(\"X\")")

    fun testAnElseThatMayRaise() = assertElseThatMayRaise("System.fetch_env!(\"X\")")

    fun testAnImportOfAFileThatMayRaise() = assertImportOfAFileThatMayRaise("System.fetch_env!(\"X\")")

    /** The file raises at the read or past it, and which raise the rescue sees isn't known, so the read declines. */
    fun testARaiseInAnImportedFilePastOneThatMayComeFirstDeclines() =
        assertEquals(
            "declined",
            keys(
                IMPORT_IN_A_TRY,
                "k",
                "j",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\nSystem.fetch_env!(\"X\")\nString.to_integer(\"x\")\nconfig :app, j: 2\n"),
            ),
        )

    fun testABinarySegmentThatMayRaise() = assertRescued("_ = <<System.get_env(\"X\")::binary>>; :ok", body = ":ok")

    fun testAStrictAndThatMayRaise() = assertRescued("_ = (System.get_env(\"X\") || false) and true; :ok", body = ":ok")

    fun testAForThatMayRaise() = assertRescued("_ = (for {\"X\", v} <- System.get_env(), do: String.to_integer(v)); :ok", body = ":ok")

    /** A generator over a value not known, the env's map or a binary, raises where that isn't enumerable. */
    fun testAForOverAValueNotKnownThatMayRaise() =
        assertRescued(
            "_ = (for x <- (case System.get_env(\"X\") do nil -> System.get_env(); _ -> System.get_env(\"X\") end), do: x); :ok",
            body = ":ok",
        )

    /** A match is a test as a `case` is, and may raise as one may. */
    fun testAMatchThatMayRaise() = assertRescued("{:ok, v} = System.fetch_env(\"X\"); v")

    fun testACaseThatMayRaise() = assertRescued("case System.fetch_env(\"X\") do {:ok, v} -> v end")

    fun testAFetchThatMayRaise() = assertRescued("_ = System.fetch_env!(\"X\"); :ok", body = ":ok")

    fun testARaiseInAnElse() =
        assertEquals(
            "k=1 k1=1",
            keyBeside("(try do (try do System.fetch_env!(\"X\") rescue _ -> 0 else _ -> raise \"e\" end) rescue _ -> 1 end)"),
        )

    fun testAnImportPastARaise() = assertImportedTwice("System.fetch_env!(\"X\")")

    fun testAnImportPastAnArmThatMayRaise() = assertImportedTwice("if System.get_env(\"X\"), do: raise(\"x\")")

    /** A `try` run past a raise in an outer `try`'s body doesn't take that raise for its own. */
    fun testATryPastARaise() =
        assertEquals(
            "k=1 k1=1",
            keys(
                "config :app, k: 1\ntry do\n  System.fetch_env!(\"X\")\n  config :app, k: (try do 1 rescue _ -> 2 end)\nrescue\n  _ -> :ok\nend\n" +
                    "config :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** What an arm configured before it raised stays configured where the raise is rescued. */
    fun testAConfigInEachArmBeforeARaise() =
        assertEquals(
            "k=Configured k1=1",
            keys(
                "config :app, k: 1\n\ntry do\n  if System.get_env(\"X\") do\n    config :app, k: 2\n    raise \"x\"\n  else\n" +
                    "    config :app, k: 3\n    raise \"y\"\n  end\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAConfigInOneArmBeforeARaise() =
        assertEquals(
            "k=1 k1=1",
            keys(
                "config :app, k: 1\n\ntry do\n  if System.get_env(\"X\") do\n    config :app, k: 2\n    raise \"x\"\n  end\n" +
                    "rescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAConfigBetweenARaiseAndAConfigBackToTheStart() =
        assertEquals("k=0 k1=1", afterBefore("  config :app, k: 1\n  System.fetch_env!(\"X\")"))

    fun testAConfigInAThrowsArgumentThatMayBeCaught() = assertConfigInARaisesArgument("throw((config(:app, k: 2); :done))", "catch")

    fun testAConfigInARaisesArgumentThatMayBeRescued() = assertConfigInARaisesArgument("raise((config(:app, k: 2); \"x\"))", "rescue")

    fun testAConfigInAThrowsArgumentInAFileImportedInATryMayBeConfigured() =
        assertEquals(
            "k=1 k1=1",
            keys(
                "config :app, k: 1\n\ntry do\n  import_config \"o.exs\"\ncatch\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\nif System.get_env(\"X\"), do: throw((config(:app, k: 2); :done))\n"),
            ),
        )

    fun testAConfigBetweenARaiseAndAConfigBackToTheStartInAFileImportedInATry() =
        assertEquals(
            "k=0 k1=1",
            keys(
                "config :app, k: 0\n\ntry do\n  import_config \"o.exs\"\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\nconfig :app, k: 1\nSystem.fetch_env!(\"X\")\nconfig :app, k: 0\n"),
            ),
        )

    /** A file imported in a `try` that may raise before it configures `k`, with `k` set back after it: `k` is as set. */
    fun testAConfigSetBackAfterAFileImportedInATryThatMayRaiseFirst() =
        assertEquals(
            "k=0 k1=1",
            afterBefore(
                "  import_config \"o.exs\"",
                extra = arrayOf("config/o.exs" to "import Config\n\nSystem.fetch_env!(\"X\")\nconfig :app, k: 1\n"),
            ),
        )

    /** Every arm raises, but which raise depends on the arm taken. */
    fun testArmsThrowingValuesApart() =
        assertEquals(
            "k=Configured k1=1",
            keyBound(
                "k =\n  try do\n    case System.get_env(\"X\") do\n      nil -> (v = 1; throw(v))\n      _ -> (v = 2; throw(v))\n    end\n" +
                    "  catch\n    v -> v\n  end\n\n",
            ),
        )

    fun testARaiseARescueByTypePassesOn() =
        assertEquals(
            "j=2 k1=1",
            keys(
                "try do\n  try do\n    System.fetch_env!(\"X\")\n  rescue\n    RuntimeError -> :a\n  end\n\n  config :app, j: 2\n" +
                    "rescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "j",
                "k1",
            ),
        )

    /** A clock given a unit it takes doesn't raise. */
    fun testATimeInAUnitItTakes() =
        assertEquals(
            "k=:ok k1=1",
            keyBound("k =\n  try do\n    _ = System.system_time(:second)\n    :ok\n  rescue\n    _ -> :err\n  end\n\n"),
        )

    fun testATimeInAUnitItRefuses() =
        assertEquals(
            "k=:err k1=1",
            keyBound("k =\n  try do\n    _ = :erlang.system_time(:fortnight)\n    :ok\n  rescue\n    _ -> :err\n  end\n\n"),
        )

    /** `:erlang.error/3` raises whatever its options are, but it declines on options not known. */
    fun testAnErrorOfOptionsNotKnownDeclines() =
        assertEquals(
            "declined",
            keyBeside("(try do :erlang.error(:x, [], [System.get_env(\"X\")]) catch _, _ -> :c end)"),
        )

    /** `:erlang.error/2` in a function raises whatever its arguments are. */
    fun testAnErrorOverArgumentsNotKnownRaises() =
        assertEquals(
            "k=:r k1=1",
            keyBound(
                "defmodule H do\n  def f(a), do: :erlang.error(:x, a)\nend\n\n" +
                    "k =\n  try do\n    H.f(System.get_env(\"X\"))\n    :returned\n  rescue\n    _ -> :r\n  end\n\n",
            ),
        )

    /**
     * `traverse_env/2` down a path past a value not known may raise in `Access.fetch/2`, a default holding a function
     * included.
     */
    fun testARescueOfACompileEnvPastAValueNotKnown() =
        assertRescued(legCompileEnv(":dep", "[:k, :sub]", "[fn -> 1 end]"))

    /** A binary generator over a binary not known takes whole bytes, so it can't raise. */
    fun testABinaryGeneratorOverABinaryNotKnown() =
        assertEquals(
            "k=:done k1=1",
            keyBound("k =\n  try do\n    for <<c <- System.get_env(\"X\", \"\")>>, do: c\n    :done\n  rescue\n    _ -> :err\n  end\n\n"),
        )

    fun testAModuleCreatedPastARaise() =
        assertCreated("try do\n  System.fetch_env!(\"X\")\n  $CREATE\nrescue\n  _ -> :ok\nend\n")

    fun testAModuleCreatedInAnElsePastARaise() =
        assertCreated("try do\n  System.fetch_env!(\"X\")\nrescue\n  _ -> :ok\nelse\n  _ -> $CREATE\nend\n")

    fun testAModuleCreatedInATryPastARaise() =
        assertCreated("try do\n  System.fetch_env!(\"X\")\n  try do\n    $CREATE\n  rescue\n    _ -> :ok\n  end\nrescue\n  _ -> :ok\nend\n")

    /** A written app's env reads as not known, so a write that may not have run changes no answer. */
    fun testAnAppEnvWritePastARaise() =
        assertEquals(
            "k=Configured k1=1",
            keys(
                "try do\n  System.fetch_env!(\"X\")\n  Application.put_env(:a, :b, 1)\nrescue\n  _ -> :ok\nend\n" +
                    "config :app, k: Application.get_env(:a, :b, 0), k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAConfigPastARaiseThenARaise() =
        assertEquals(
            "j=2 k1=1",
            keys(
                "try do\n  System.fetch_env!(\"X\")\n  config :app, j: 2\n  raise \"x\"\nrescue\n  _ -> :ok\nend\nconfig :app, k1: 1\n",
                "j",
                "k1",
            ),
        )

    fun testARaisePastARaiseRescuedByType() =
        assertEquals(
            "k=2 k1=1",
            keyBound("k = try do\n  System.fetch_env!(\"X\")\n  raise \"x\"\nrescue\n  System.EnvError -> 1\n  RuntimeError -> 2\nend\n"),
        )

    fun testARaisePastARaiseInAnInnerTryRescuedByType() =
        assertEquals(
            "k=2 k1=1",
            keyBound(
                "k = try do\n  try do\n    System.fetch_env!(\"X\")\n    raise \"x\"\n  after\n    :ok\n  end\n" +
                    "rescue\n  System.EnvError -> 1\n  RuntimeError -> 2\nend\n",
            ),
        )

    fun testARescueOfAnIntegerThatMayRaise() = assertRescued("String.to_integer(System.get_env(\"X\"))")

    fun testAnElseAfterARescueOfAnInteger() = assertElseAfterARescue("String.to_integer(System.get_env(\"X\"))")

    fun testAConfigPastARaiseOfAnInteger() = assertConfigPastARaise("String.to_integer(System.get_env(\"X\"))")

    /** A `for` over a binary not known, into a map, of a result that is no pair, raises where it runs at all. */
    fun testAConfigPastAForIntoAMapOfAResultThatIsNoPair() =
        assertConfigPastARaise("for <<_ <- System.get_env(\"X\", \"a\")>>, into: %{}, do: :bad")

    /** A `for` over a list not known, into a map, of results that may be no pair. */
    fun testAConfigPastAForOverAListIntoAMapOfAResultThatMayBeNoPair() =
        assertConfigPastARaise("for {_, v} <- System.get_env(), into: %{}, do: v")

    /** A `for` into a map of a result not known, which may be no pair. */
    fun testAConfigPastAForIntoAMapOfAResultNotKnown() =
        assertConfigPastARaise("for <<_ <- System.get_env(\"X\", \"a\")>>, into: %{}, do: System.get_env(\"Y\")")

    /** A `for` over a binary not known, into a binary, of a result that is no binary, raises where it runs at all. */
    fun testAConfigPastAForIntoABinaryOfAResultThatIsNoBinary() =
        assertConfigPastARaise("for <<_ <- System.get_env(\"X\", \"a\")>>, into: \"\", do: :bad")

    /** A `for` over a binary not known, into a map, of pairs only, raises nothing. */
    fun testAConfigPastAForIntoAMapOfPairs() =
        assertEquals("j=2 k1=1", configPast("for <<_ <- System.get_env(\"X\", \"a\")>>, into: %{}, do: {:a, 1}"))

    /** A `for` over a binary not known, into a map, of pairs whose key isn't known, raises nothing. */
    fun testAConfigPastAForIntoAMapOfPairsWhoseKeyIsNotKnown() =
        assertEquals("j=2 k1=1", configPast("_ = for <<c <- System.get_env(\"X\", \"a\")>>, into: %{}, do: {c, true}"))

    /** A `for` over a binary not known, into a map held in a variable, of pairs whose key isn't known, raises nothing. */
    fun testAConfigPastAForIntoAMapHeldInAVariableOfPairsWhoseKeyIsNotKnown() =
        assertEquals("j=2 k1=1", configPast("m = %{}\n  _ = for <<c <- System.get_env(\"X\", \"a\")>>, into: m, do: {c, true}"))

    /** A `for` over a binary not known, into a list, takes any result. */
    fun testAConfigPastAForIntoAListOfAResultThatIsNoPair() =
        assertEquals("j=2 k1=1", configPast("for <<_ <- System.get_env(\"X\", \"a\")>>, into: [], do: :bad"))

    /** Elixir raises `TryClauseError` out of the `try` wherever its body succeeds. */
    fun testAnElseWithNoClauseThatMatchesOfAnInteger() =
        assertEquals(
            "declined",
            keyBeside(
                "(try do String.to_integer(System.get_env(\"X\")) rescue ArgumentError -> 0; TryClauseError -> 1 else :never -> 2 end)",
            ),
        )

    fun testARescueThatMayRaiseOfAnInteger() = assertRescueThatMayRaise("String.to_integer(System.get_env(\"X\"))")

    fun testAnElseThatMayRaiseOfAnInteger() = assertElseThatMayRaise("String.to_integer(System.get_env(\"X\"))")

    fun testAnImportOfAFileThatMayRaiseOfAnInteger() = assertImportOfAFileThatMayRaise("String.to_integer(System.get_env(\"X\"))")

    /** A call repeating one running over a value not known may raise as that one may. */
    fun testARescueOfACountdownFromAnUnknown() =
        assertEquals(
            "k=Configured k1=1",
            keys(
                "defmodule H do\n  def f(nil), do: 0\n  def f([]), do: 0\n  def f([_ | t]), do: f(t)\nend\n" +
                    "config :app, k: (try do\n  H.f(System.get_env(\"X\"))\nrescue\n  _ -> :r\nend), k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** `fetch_env!/2` of a value not known may raise. */
    fun testARescueOfAnAppEnvFetch() = assertRescued("Application.fetch_env!(:dep, :k)")

    /** `compile_env/4` given an env not known may raise in its env match, a default holding a function included. */
    fun testARescueOfACompileEnvOfAnEnvNotKnown() {
        val env = "if(System.get_env(\"X\"), do: __ENV__, else: %{})"

        assertRescued(legCompileEnv(":dep", ":k", "[fn -> 1 end]", env))
    }

    /** `compile_env!` of a value not known may raise where nothing sets it, an env holding a function included. */
    fun testARescueOfABangCompileEnvOfAValueNotKnown() =
        assertRescued(legCompileEnvBang(":dep", ":k", "Map.put(__ENV__, :f, fn -> 1 end)"))

    /**
     * `traverse_env/2` raises on a path's tail that isn't a list where a value not known is set, a default holding a
     * function included.
     */
    fun testARescueOfACompileEnvOfAnImproperPathPastAValueNotKnown() =
        assertRescued(legCompileEnv(":dep", "[:k | :bad]", "[fn -> 1 end]"))

    fun testAConfigPastABangCompileEnvOfAValueNotKnown() =
        assertConfigPastARaise(legCompileEnvBang(":dep", ":k", "Map.put(__ENV__, :f, fn -> 1 end)"))

    fun testAConfigPastACompileEnvOfAnImproperPathPastAValueNotKnown() =
        assertConfigPastARaise(legCompileEnv(":dep", "[:k | :bad]", "[fn -> 1 end]"))

    fun testARescueOfAnAppEnvWriteOfOptionsNotKnown() = assertRescued(":application.set_env(:dep, :k, 1, System.get_env(\"X\") && [])", body = ":ok")

    fun testARescueOfAnAppEnvDeleteOfOptionsNotKnown() = assertRescued(":application.unset_env(:dep, :k, System.get_env(\"X\") && [])", body = ":ok")

    /** `set_env/4`'s guards reject a binary as its options, though its bytes aren't known, so the `try` rescues it. */
    fun testARescueOfAnAppEnvWriteOfABinaryNotKnownAsOptions() =
        assertEquals("k=:d k1=1", keyBeside("(try do :application.set_env(:dep, :k, 1, inspect(System.get_env(\"X\"))) rescue _ -> :d end)"))

    /** `unset_env/3`'s guards reject a binary as its options too. */
    fun testARescueOfAnAppEnvDeleteOfABinaryNotKnownAsOptions() =
        assertEquals("k=:d k1=1", keyBeside("(try do :application.unset_env(:dep, :k, inspect(System.get_env(\"X\"))) rescue _ -> :d end)"))

    fun testARescueOfTheStacktraceOfARaiseThatMayComeIsNotTaken() =
        assertEquals("k=Configured k1=1", keyBound("k =\n  try do\n    System.fetch_env!(\"X\")\n  rescue\n    _ -> __STACKTRACE__\n  end\n\n"))

    /**
     * Inside a rescue, a rescue of a raise that may come isn't taken, so `k` keeps the outer stacktrace, which before
     * `raise/1` gives its error info is `[]`.
     */
    fun testARescueInARescueOfARaiseThatMayComeIsNotTaken() =
        assertEquals(
            onLeg("k=Configured k1=1", arrayOf(Before(RAISE_ERROR_INFO, "k=[] k1=1"))),
            keys(
                "try do\n  raise \"outer\"\nrescue\n  _ ->\n    config :app, k: __STACKTRACE__\n\n" +
                    "    try do\n      System.fetch_env!(\"X\")\n    rescue\n      _ -> config :app, k: __STACKTRACE__\n    end\nend\n\n" +
                    "config :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testARescueOfAnExceptionOfAModuleTheFileDefinesThatMayBeRaised() =
        assertEquals(
            "k=0 k1=1",
            structKeys(
                "defmodule E do\n  defexception [:message]\nend\n\ndefimpl String.Chars, for: E do\n  def to_string(_) do\n$WRITES",
                "try do\n  if System.get_env(\"X\"), do: raise(E, \"m\")\n  :ok\nrescue\n  e -> config(:app, j: to_string(e))\nend\n\n" +
                    "config :app, k1: 1\n",
                struct = "",
            ),
        )

    /** Before `__struct__/0` returns the struct escaped, `struct(S)` isn't known, and the read declines. */
    fun testARescueOfAStacktraceThatMayHoldAStructOfAModuleTheFileDefines() =
        assertEquals(
            onLeg("k=0 k1=1", arrayOf(Before(DEFSTRUCT_ESCAPES_STRUCT, "declined"))),
            structKeys(
                CHARS + "defmodule F do\n  def f(:x), do: :ok\nend\n\n",
                "try do\n  F.f(max(System.get_env(\"X\"), struct(S)))\nrescue\n" +
                    "  _ -> config(:app, j: to_string(hd(elem(hd(__STACKTRACE__), 2))))\nend\n\n" +
                    "config :app, k1: 1\n",
            ),
        )

    /** `:erlang.error/2`'s arguments, in the stacktrace, may hold the struct an argument not known may be. */
    fun testARescueOfTheArgumentsOfAnErrorThatMayHoldAStructOfAModuleTheFileDefinesDeclines() =
        assertStructDeclines(
            CHARS + "defmodule F do\n  def f(a), do: :erlang.error(:x, a)\nend\n\n",
            "a = max(System.get_env(\"X\"), [struct(S)])\n\n" +
                "try do\n  F.f(a)\nrescue\n" +
                "  _ ->\n    {_, _, s, _} = hd(__STACKTRACE__)\n    config(:app, j: to_string(hd(s)))\nend\n\n" +
                "config :app, k1: 1\n",
        )

    /** `:erlang.error/2` given a binary not known, which isn't a list, puts the raising function's arity in its frame. */
    fun testARescueOfAnErrorGivenABinaryNotKnownReadsTheArity() =
        assertEquals(
            "k=true k1=1",
            keys(
                "defmodule F do\n  def f(a), do: :erlang.error(:x, a)\nend\n\nconfig :app, k: 0\n\n" +
                    "try do\n  F.f(System.otp_release())\nrescue\n" +
                    "  _ ->\n    {_, _, s, _} = hd(__STACKTRACE__)\n    config(:app, k: is_integer(s))\nend\n\n" +
                    "config :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** A `catch` clause whose guard can't hold is never taken, though a throw may come. */
    fun testACatchClauseWhoseGuardCantHold() =
        assertEquals(
            "enabled=false k1=1",
            keys(
                "config :app, enabled: false\nlimit = 0\n\ntry do\n  if System.get_env(\"X\"), do: throw(:t)\n  :ok\ncatch\n" +
                    "  :throw, _ when limit > 0 -> config(:app, enabled: true)\n  :throw, _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "enabled",
                "k1",
            ),
        )

    fun testACatchOfOneVariableTwiceIsNotReachedWhereElixirLetsAnErrorPass() = assertEquals("k=1 k1=1", caughtBeside("x, x"))

    fun testACatchOfOneUnderscoredVariableTwiceIsNotReachedWhereElixirLetsAnErrorPass() =
        assertEquals("k=1 k1=1", caughtBeside("_x, _x"))

    /** A `catch` of two variables catches every raise, so the write after the inner `try` runs. */
    fun testACatchOfTwoVariablesCatchesAnError() = assertEquals("k=1 k1=1", caughtBeside("kind, value"))

    fun testAnAfterBetweenARaiseThatMayComeAndItsRescueWritesBeforeIt() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    System.fetch_env!(\"X\")\n  after\n    config :app, k: 1\n  end\n"),
        )

    fun testAnAfterOfATryThatMayLetARaisePassRunsBeforeItPasses() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    System.fetch_env!(\"X\")\n  rescue\n    KeyError -> :ok\n  after\n    config :app, k: 1\n  end\n"),
        )

    fun testAnAfterPastARaiseThatMayComeInElseWritesBeforeItsRescue() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    :ok\n  else\n    _ -> System.fetch_env!(\"X\")\n  after\n    config :app, k: 1\n  end\n"),
        )

    fun testAnAfterPastARaiseThatMayComeInARescueWritesBeforeTheRescueAround() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    raise \"x\"\n  rescue\n    _ -> System.fetch_env!(\"X\")\n  after\n    config :app, k: 1\n  end\n"),
        )

    fun testAnAfterPastARaiseThatMayComeInACatchOfEveryRaiseWritesBeforeTheRescueAround() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    System.fetch_env!(\"Y\")\n  catch\n    _, _ -> System.fetch_env!(\"X\")\n  after\n    config :app, k: 1\n  end\n"),
        )

    fun testARaiseInAnFnDefinedBeforeTheTryAroundItsCallMayBeRescued() =
        assertEquals(
            "k=2 k1=1",
            keys(
                "config :app, k: 0\n\nf = fn -> System.fetch_env!(\"X\") end\n\n" + tryCalling("f.()") + "\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAnAfterInAFunctionBetweenARaiseThatMayComeAndItsRescueWritesBeforeIt() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  f.()", defined = "f = fn ->\n  try do\n    System.fetch_env!(\"X\")\n  after\n    config :app, k: 1\n  end\nend\n\n"),
        )

    /** Before `Config.read_config/1`, its call raises. */
    fun testARaiseInAnFnAnImportedFileMadeMayBeRescuedByTheTryAroundItsCall() =
        assertRead(
            "k=2 k1=1",
            importingFns(tryCalling("Config.read_config(:app)[:f].()") + "\nconfig :app, k1: 1\n", "f: fn -> System.fetch_env!(\"X\") end"),
            before = "k=0 k1=1",
        )

    fun testARaiseInAnFnTheImportingFileMadeMayBeRescuedByATryInTheImportedFile() =
        assertRead(
            "k=2 k1=1",
            keys(
                "config :app, k: 0, f: fn -> System.fetch_env!(\"X\") end\n\nimport_config \"o.exs\"\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\n" + tryCalling("Config.read_config(:app)[:f].()")),
            ),
            before = "k=0 k1=1",
        )

    /** Before `Config.read_config/1`, the call in the arm raises. */
    fun testAnAtomAnFnAnImportedFileMadeMakesInAnArmThatMayNotBeTakenMayNotExistPastIt() =
        assertRead(
            "k=2 k1=1",
            importingFns(
                "if System.get_env(\"X\"), do: Config.read_config(:app)[:f].(\"atom_made_in_another_file\")\n\n" +
                    tryCalling("Config.read_config(:app)[:g].(\"atom_made_in_another_file\")") + "\nconfig :app, k1: 1\n",
                "f: fn name -> String.to_atom(name) end, g: fn name -> String.to_existing_atom(name) end",
            ),
            before = "declined",
        )

    /** A raise that may come in an `fn` an imported file made, in an arm that may not be taken, is taken not to come. */
    fun testARaiseInAnFnAnImportedFileMadeInAnArmThatMayNotBeTakenIsTakenNotToCome() =
        assertRead(
            "k=0 k1=1",
            importingFns(CALL_IN_AN_ARM, "f: fn -> System.fetch_env!(\"Y\") end"),
            before = "declined",
        )

    /** A write in such an `fn`, in that arm, joins as one in an `fn` this file made does. */
    fun testAWriteInAnFnAnImportedFileMadeInAnArmThatMayNotBeTakenJoins() =
        assertRead(
            "k=Configured k1=1",
            importingFns(CALL_IN_AN_ARM, "f: fn -> Config.config(:app, k: 2) end"),
            before = "declined",
        )

    /** Such an `fn`, called outside any `try` or arm that may not be taken, runs as it would in that file. */
    fun testAnFnAnImportedFileMadeCalledOutsideATryOrArmGoesOn() =
        assertRead(
            "k=1 k1=1",
            importingFns("config :app, k: Config.read_config(:app)[:f].(), k1: 1\n", "f: fn -> 1 end"),
        )

    /** Made by a file imported in a `try` that has ended, its raise is taken not to come, as one in that file would be. */
    fun testAnFnAFileImportedInATryMadeTakesARaisePastTheTryNotToCome() =
        assertRead(
            "k=2 k1=1",
            importingFns(
                "Config.read_config(:app)[:f].()\nconfig :app, k1: 1\n",
                "f: fn -> if System.get_env(\"X\"), do: raise(\"x\"), else: Config.config(:app, k: 2) end",
                importing = "try do\n  import_config \"o.exs\"\nrescue\n  _ -> :ok\nend\n",
            ),
        )

    fun testAnFnTheImportingFileMadeCalledFromAnImportInATryMayBeRescuedByIt() =
        assertRead(
            "k=2 k1=1",
            keys(
                "config :app, k: 0, f: fn -> System.fetch_env!(\"X\") end\n\n" +
                    tryCalling("import_config \"o.exs\"") + "\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\nConfig.read_config(:app)[:f].()\n"),
            ),
            before = "declined",
        )

    /** Before `Config.read_config/1`, its call raises. */
    fun testATailCallInAnFnAnImportedFileMadeRunsInsideTheTryAroundItsCall() =
        assertRead(
            "k=2 k1=1",
            importingFns(
                tryCalling("Config.read_config(:app)[:f].(fn -> System.fetch_env!(\"X\") end)") + "\nconfig :app, k1: 1\n",
                "f: fn h -> h.() end",
            ),
            before = "k=0 k1=1",
        )

    fun testATailCallOfAnotherFnTheImportedFileMadeRunsInsideTheTryAroundItsCall() =
        assertRead(
            "k=2 k1=1",
            keys(
                "config :app, k: 0\n\nimport_config \"o.exs\"\n\n" + tryCalling("Config.read_config(:app)[:f].()") + "\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\ng = fn -> System.fetch_env!(\"X\") end\nconfig :app, f: fn -> g.() end\n"),
            ),
            before = "k=0 k1=1",
        )

    /** Before `Config.read_config/1`, its call raises. */
    fun testAnAtomATailCallPastARaiseInAnFnAnImportedFileMadeMakesMayNotExistPastIt() =
        assertRead(
            "k=1 k1=1",
            importingFns(
                F_THEN_G_IN_TRIES,
                "h: fn -> String.to_atom(\"atom_a_tail_call_past_a_raise_makes\") end,\n" +
                    "  f: fn ->\n    System.fetch_env!(\"X\")\n    Config.read_config(:app)[:h].()\n  end,\n" +
                    "  g: fn -> String.to_existing_atom(\"atom_a_tail_call_past_a_raise_makes\") end",
            ),
            before = "k=0 k1=1",
        )

    fun testAnAtomATailCallPastARaiseInAnFnAnImportedFileMadeMakesInAnotherFileMayNotExistPastIt() =
        assertRead(
            "k=1 k1=1",
            keys(
                "config :app, k: 0\n\nimport_config \"o.exs\"\nimport_config \"p.exs\"\n\n$F_THEN_G_IN_TRIES",
                "k",
                "k1",
                extra = arrayOf(
                    "config/o.exs" to "import Config\n\nconfig :app, f: fn ->\n  System.fetch_env!(\"X\")\n  Config.read_config(:app)[:h].()\nend\n",
                    "config/p.exs" to "import Config\n\nconfig :app,\n" +
                        "  h: fn -> String.to_atom(\"atom_a_tail_call_past_a_raise_makes_elsewhere\") end,\n" +
                        "  g: fn -> String.to_existing_atom(\"atom_a_tail_call_past_a_raise_makes_elsewhere\") end\n",
                ),
            ),
            before = "k=0 k1=1",
        )

    /**
     * A loop of tail calls between an `fn` and one an imported file made runs one call after another, as on the BEAM,
     * however many calls it makes. Before `Config.read_config/1`, its call raises.
     */
    fun testATailLoopBetweenAnFnAndOneAnImportedFileMadeRunsPastTheStacksDepth() =
        assertRead(
            "k=1",
            keys(
                "config :app, k: 0, f: fn 0 -> 1; n -> Config.read_config(:app)[:g].(n - 1) end\n\nimport_config \"o.exs\"\n\n" +
                    "config :app, k: Config.read_config(:app)[:f].(100_000)\n",
                "k",
                extra = arrayOf("config/o.exs" to "import Config\n\nconfig :app, g: fn n -> Config.read_config(:app)[:f].(n) end\n"),
            ),
        )

    /** As does one between `fn`s two imported files made. */
    fun testATailLoopBetweenFnsTwoImportedFilesMadeRunsPastTheStacksDepth() =
        assertRead("k=1", tailLoop("1", "config :app, k: Config.read_config(:app)[:f].(100_000)\n", "k"))

    /** Before `Config.read_config/1`, its call raises. */
    fun testARaiseAtTheEndOfATailLoopBetweenFnsTwoImportedFilesMadeMayBeRescuedAroundItsCall() =
        assertRead(
            "k=2 k1=1",
            tailLoop("System.fetch_env!(\"X\")", tryCalling("Config.read_config(:app)[:f].(100_000)") + "\nconfig :app, k1: 1\n", "k", "k1"),
            before = "k=0 k1=1",
        )

    fun testAnAtomATailCallInAnFnAnImportedFileMadeMakesInAnArmMayNotExistPastIt() =
        assertRead(
            "k=2 k1=1",
            importingFns(
                "if System.get_env(\"X\"), do: Config.read_config(:app)[:f].(\"atom_a_tail_call_made\")\n\n" +
                    tryCalling("Config.read_config(:app)[:g].(\"atom_a_tail_call_made\")") + "\nconfig :app, k1: 1\n",
                "h: fn name -> String.to_atom(name) end,\n  f: fn name -> Config.read_config(:app)[:h].(name) end,\n" +
                    "  g: fn name -> String.to_existing_atom(name) end",
            ),
            before = "declined",
        )

    /** Before `Config.read_config/1`, the imported file raises. */
    fun testAnAtomAnFnTheImportingFileMadeMakesInAFileImportedPastARaiseMayNotExistPastIt() =
        assertRead(
            "k=2 k1=1",
            keys(
                "config :app, k: 0, f: fn name -> String.to_atom(name) end, g: fn name -> String.to_existing_atom(name) end\n\n" +
                    "try do\n  System.fetch_env!(\"X\")\n  import_config \"o.exs\"\nrescue\n  _ -> :ok\nend\n\n" +
                    tryCalling("Config.read_config(:app)[:g].(\"atom_made_past_a_raise_elsewhere\")") + "\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf("config/o.exs" to "import Config\n\nConfig.read_config(:app)[:f].(\"atom_made_past_a_raise_elsewhere\")\n"),
            ),
            before = "declined",
        )

    fun testAnAfterPastARaiseItsOwnTryRescuesDoesNotDecline() =
        assertEquals(
            "k=2 k1=1",
            keys(
                "config :app, k: 0\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 2\n  rescue\n    _ -> :ok\n" +
                    "  after\n    config :app, j: 1\n  end\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** A raise that may come before a write passes the `after` with the read as it was where it came. */
    fun testAnAfterPastARaiseLeavesTheReadAsItWasWhereTheRaiseCame() =
        assertEquals("k=0 k1=1", afterBefore("  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 5\n  after\n    :ok\n  end\n"))

    /** A raise no clause may catch passes with the read as it was where it came. */
    fun testARaiseNoClauseMayCatchLeavesTheReadAsItWasWhereItCame() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 5\n  rescue\n    ArgumentError -> :ok\n  end\n"),
        )

    /** A raise no clause may catch passes the `after` with the read as it was where it came. */
    fun testARaiseNoClauseMayCatchPastAnAfterLeavesTheReadAsItWasWhereItCame() =
        assertEquals(
            "k=0 k1=1",
            afterBefore(
                "  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 5\n  rescue\n    ArgumentError -> :ok\n  after\n    :ok\n  end\n",
            ),
        )

    /** An `after` that a raise may pass reads the config as it was where the raise came. */
    fun testAnAfterPastARaiseReadsTheConfigAsItWasWhereTheRaiseCame() =
        assertEquals(
            "j=0 k1=1",
            keys(
                "config :app, k: 0, j: 0\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 5\n  after\n" +
                    "    config :app, j: config(:app, x: 0)[:app][:k]\n  end\n\n  config :app, j: 0\nrescue\n  _ -> :ok\nend\n\n" +
                    "config :app, k1: 1\n",
                "j",
                "k1",
            ),
        )

    fun testAnAfterPastARaiseWritesFromTheConfigOfEachPath() =
        assertEquals(
            "j=5 k1=1",
            keys(
                "config :app, k: 0\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n    config :app, k: 5\n  after\n" +
                    "    config :app, j: config(:app, x: 0)[:app][:k]\n  end\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "j",
                "k1",
            ),
        )

    fun testAFileImportedBeforeARaiseThatMayPassAnAfterIsImportedAgainAsRead() =
        assertEquals(
            "k=7 k1=1",
            keys(
                "config :app, k: 0\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n    import_config \"o.exs\"\n    System.fetch_env!(\"Y\")\n" +
                    "  after\n    :ok\n  end\n\n  try do\n    import_config \"o.exs\"\n  rescue\n    _ -> config :app, k: 7\n  end\n" +
                    "rescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
                extra = arrayOf(EMPTY_O_EXS),
            ),
        )

    fun testAnAfterThatDefinesAModulePastARaiseThatMayPass() =
        assertEquals(
            "k=0 k1=1",
            afterBefore(
                "  try do\n    System.fetch_env!(\"X\")\n  rescue\n    ArgumentError -> :ok\n  after\n" +
                    "    defmodule H do\n      def f, do: 1\n    end\n  end\n",
            ),
        )

    fun testARecursionThroughAnAfterPastARaiseNotKnown() =
        assertEquals(
            "k1=1",
            keys(
                "defmodule H do\n  def f(0), do: :ok\n\n  def f(n) do\n    try do\n      System.fetch_env!(\"X\")\n    after\n      f(n - 1)\n" +
                    "    end\n  end\nend\n\ntry do\n  H.f(13)\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k1",
            ),
        )

    /** A `catch` whose value's bitstring can't match takes no raise, so the raise passes to the enclosing `try`. */
    fun testACatchWhoseBitstringCantMatchLetsTheRaisePass() =
        assertEquals(
            "k=0 k1=1",
            keys(
                "config :app, k: 0\nn = -1\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n  catch\n    _kind, <<_::size(n)>> -> config(:app, k: 1)\n" +
                    "  end\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** An arm that raises passes the read as it was where it raised, not as the arms beside it leave it. */
    fun testAnArmThatRaisesPassesTheReadAsItWasWhereItRaised() =
        assertEquals("k=0 k1=1", afterBefore("  if System.get_env(\"X\"), do: config(:app, k: 5), else: raise(\"x\")\n"))

    /** A `case` arm that raises passes the read as it was where it raised. */
    fun testACaseArmThatRaisesPassesTheReadAsItWasWhereItRaised() =
        assertEquals("k=0 k1=1", afterBefore("  case System.get_env(\"X\") do\n    nil -> raise(\"x\")\n    _ -> config(:app, k: 5)\n  end\n"))

    fun testAnAtomMadePastARaiseMayNotExistPastTheTry() =
        assertEquals(
            "k=1 k1=1",
            keys(
                "config :app, k: 0\n\ndefmodule H do\n  def f(name) do\n    try do\n      System.fetch_env!(\"X\")\n" +
                    "      String.to_atom(name)\n    catch\n      _, _ -> :ok\n    end\n\n" +
                    "    String.to_existing_atom(name)\n    Config.config(:app, k: 1)\n  end\nend\n\n" +
                    "try do\n  H.f(\"atom_made_past_a_raise\")\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAnAtomMadeAndLookedUpInAnArmThatMayNotBeTaken() =
        assertEquals(
            "k=0 k1=1",
            keys(
                "config :app, k: 0\n\ntry do\n  if System.get_env(\"X\") do\n    String.to_atom(\"made_and_found_here\")\n" +
                    "    String.to_existing_atom(\"made_and_found_here\")\n  end\nrescue\n  _ -> config :app, k: 2\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    fun testAGeneratorGuardThatMayRaisePastAnEarlierIterationsWrite() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  for {_, v} when binary_part(v, 0, 1) == \"a\" <- System.get_env(),\n    do: config(:app, k: 1)\n"),
        )

    /** A generator's guard that can't raise, as `==` can't, marks no raise, so the write past the `for` runs. */
    fun testAGeneratorGuardThatCantRaiseLetsTheWritePastItRun() =
        assertEquals("k=0 k1=1", afterBefore("  for {_, v} when v == \"a\" <- System.get_env(),\n    do: config(:app, k: 1)\n"))

    /**
     * An `and` in a generator's guard, over a type test of a value not known, marks no raise, as its left is a boolean,
     * so the write past the `for` runs.
     */
    fun testAnAndInAGeneratorGuardOverATypeTestMarksNoRaise() =
        assertEquals(
            "k=0 k1=1",
            afterBefore("  for {_, v} when is_binary(v) and v != \"\" <- System.get_env(),\n    do: config(:app, k: 1)\n"),
        )

    /** A comparison of a value not known can't raise. */
    fun testAComparisonOfAValueNotKnownCantRaise() = assertCantRaise("System.get_env(\"X\") == \"a\"")

    /** Nor can an order of one. */
    fun testAnOrderOfAValueNotKnownCantRaise() = assertCantRaise("System.get_env(\"X\") < \"a\"")

    /** Nor can a type test of one. */
    fun testATypeTestOfAValueNotKnownCantRaise() = assertCantRaise("is_binary(System.get_env(\"X\"))")

    /** Nor can `max/2` of one. */
    fun testAMaxOfAValueNotKnownCantRaise() = assertCantRaise("max(System.get_env(\"X\"), \"a\")")

    /** Nor can `Keyword.keyword?/1` of one. */
    fun testAKeywordTestOfAValueNotKnownCantRaise() = assertCantRaise("Keyword.keyword?(System.get_env(\"X\"))")

    /** `k: 5`, then [expression], in a `try` that writes `k: 0` past it: `k` is `0` where [expression] can't raise. */
    private fun assertCantRaise(expression: String) = assertEquals("k=0 k1=1", afterBefore("  config :app, k: 5\n  _ = $expression\n"))

    /** `k: 0`, then [defined], then a `try` that rescues a raise of [inner], then writes `k: 0` past it, with the [extra] files beside the config. */
    private fun afterBefore(inner: String, defined: String = "", extra: Array<Pair<String, String>> = emptyArray()) =
        keys("config :app, k: 0\n\n${defined}try do\n$inner\n  config :app, k: 0\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n", "k", "k1", extra = extra)

    /** A `try` that runs [call], then writes `k: 2`, rescuing any raise. */
    private fun tryCalling(call: String) = "try do\n  $call\n  config :app, k: 2\nrescue\n  _ -> :ok\nend\n"

    /**
     * `k: 0`, then `config/o.exs`'s `f/1`, which gives [end] at 0, else calls `config/p.exs`'s `g/1` with one less, which
     * calls `f/1` with it, both in tail position, then [statements], then the keys [read].
     */
    private fun tailLoop(end: String, statements: String, vararg read: String) =
        keys(
            "config :app, k: 0\n\nimport_config \"o.exs\"\nimport_config \"p.exs\"\n\n$statements",
            *read,
            extra = arrayOf(
                "config/o.exs" to "import Config\n\nconfig :app, f: fn 0 -> $end; n -> Config.read_config(:app)[:g].(n - 1) end\n",
                "config/p.exs" to "import Config\n\nconfig :app, g: fn n -> Config.read_config(:app)[:f].(n) end\n",
            ),
        )

    /**
     * The answers for `k` and `k1`, with `k: 0`, then [importing], an import of `o.exs`, which configures [fns], then
     * [statements].
     */
    private fun importingFns(statements: String, fns: String, importing: String = "import_config \"o.exs\"\n") =
        keys(
            "config :app, k: 0\n\n$importing\n$statements",
            "k",
            "k1",
            extra = arrayOf("config/o.exs" to "import Config\n\nconfig :app, $fns\n"),
        )

    /** A `catch` of [head] around a raise that may come, inside a `try` that rescues it, beside a write after the inner `try`. */
    private fun caughtBeside(head: String) =
        keys(
            "config :app, k: 0\n\ntry do\n  try do\n    System.fetch_env!(\"X\")\n  catch\n    $head -> :ok\n  end\n\n" +
                "  config :app, k: 1\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
            "k",
            "k1",
        )

    /** [statements], which create `H`, then a read of what `H` gives. */
    private fun assertCreated(statements: String) = assertEquals("k=1 k1=1", keys(statements + "config :app, k: H.v(), k1: 1\n", "k", "k1"))

    /** A `try` of [mayRaise], rescuing it with `:d`, then a key beside it, which is [body], the body's value. */
    private fun assertRescued(mayRaise: String, body: String = "Configured") =
        assertEquals("k=$body k1=1", keyBeside("(try do $mayRaise rescue _ -> :d end)"))

    /** `k: 1`, then a `try` whose body, in an arm that may be taken, [raises] with a config of `k: 2` in its argument, which [handles] takes. */
    private fun assertConfigInARaisesArgument(raises: String, handles: String) =
        assertEquals(
            "k=1 k1=1",
            keys(
                "config :app, k: 1\n\ntry do\n  if System.get_env(\"X\"), do: $raises\n$handles\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n",
                "k",
                "k1",
            ),
        )

    /** `o.exs`, imported past [mayRaise] in a `try`'s body, was read, so a later import of it raises. */
    private fun assertImportedTwice(mayRaise: String) =
        assertEquals("k=1 k1=1", importedAgain("try do\n  $mayRaise\n  import_config \"o.exs\"\nrescue\n  _ -> :ok\nend\n"))

    /** A `try` of [mayRaise], rescuing it with `0`, whose `else` gives `1`, then a key beside it. */
    private fun assertElseAfterARescue(mayRaise: String) =
        assertEquals("k=1 k1=1", keyBeside("(try do $mayRaise rescue _ -> 0 else _ -> 1 end)"))

    /** [mayRaise] in a `try`'s body, then a config of `j` past it, then `k1`. */
    private fun assertConfigPastARaise(mayRaise: String) = assertEquals("j=2 k1=1", configPast(mayRaise))

    /** The answers for `j` and `k1`, with [statements] in a `try`'s body, then a config of `j` past them. */
    private fun configPast(statements: String) =
        keys("try do\n  $statements\n  config :app, j: 2\nrescue\n  _ -> :ok\nend\nconfig :app, k1: 1\n", "j", "k1")

    /** A rescue that runs [mayRaise] again, in a `try` that rescues it, then a key beside it. */
    private fun assertRescueThatMayRaise(mayRaise: String) =
        assertEquals("k=:ok k1=1", keyBeside("(try do (try do $mayRaise rescue _ -> $mayRaise end); :ok rescue _ -> :err end)"))

    /** An `else` that runs [mayRaise], in a `try` that rescues it, then a key beside it. */
    private fun assertElseThatMayRaise(mayRaise: String) =
        assertEquals("k=:ok k1=1", keyBeside("(try do (try do :ok rescue _ -> :no else _ -> $mayRaise end); :ok rescue _ -> :err end)"))

    /** An import in a `try` of `o.exs`, which runs [mayRaise]. */
    private fun assertImportOfAFileThatMayRaise(mayRaise: String) =
        assertEquals("k=0 k1=1", keys(IMPORT_IN_A_TRY, "k", "k1", extra = arrayOf("config/o.exs" to "import Config\n$mayRaise\n")))

    private companion object {
        const val CREATE = "Module.create(H, quote(do: def(v, do: 1)), Macro.Env.location(__ENV__))"

        /** A call of the `fn` the imported file configures as `f`, in an arm that may not be taken, then `k1`. */
        const val CALL_IN_AN_ARM = "if System.get_env(\"X\"), do: Config.read_config(:app)[:f].()\n\nconfig :app, k1: 1\n"

        /**
         * A call of the `fn` configured as `f` in a `try` that rescues it, then one of `g` in a `try` that then configures
         * `k` 1, then `k1`.
         */
        const val F_THEN_G_IN_TRIES =
            "try do\n  Config.read_config(:app)[:f].()\nrescue\n  _ -> :ok\nend\n\n" +
                "try do\n  Config.read_config(:app)[:g].()\n  config :app, k: 1\nrescue\n  _ -> :ok\nend\n\nconfig :app, k1: 1\n"
    }
}
