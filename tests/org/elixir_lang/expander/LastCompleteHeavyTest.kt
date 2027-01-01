package org.elixir_lang.expander

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.util.system.OS
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.RecordedDoc
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.declaration.Use
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.expander.ExpanderSourceRows.arity
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.ExpanderSourceRows.modulars
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.expander.ExpanderSourceRows.use
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.model.psi.function.PHOENIX_SHAPED_DEF
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.WalkTestSupport
import java.io.File

/**
 * What [ExpanderSource] answers from a module whose body raises, having compiled before the edit that made it raise:
 * its last complete run's definitions where the current text writes them, each marked as past a stop.
 *
 * A text's `«...»` is what the edit types, absent from the file until [raise] writes it.
 */
class LastCompleteHeavyTest : LegSdkHeavyTestCase() {
    private val files = HashMap<String, ElixirFile>()

    override fun tearDown() {
        try {
            files.clear()
        } finally {
            super.tearDown()
        }
    }

    fun testAUsedBehavioursDefinitionsAreFoundFromAnotherFile() {
        val server = raised(SERVER, "Fx.Server", *SERVER_HEADS)

        assertEquals(
            """
            init/1 OWN VALID line 4 STOP
            handle_call/3 OWN VALID line 5 STOP
            child_spec/1 USE VALID via line 3 STOP
            code_change/3 USE VALID via line 3 STOP
            handle_cast/2 USE VALID via line 3 STOP
            handle_info/2 USE VALID via line 3 STOP
            terminate/2 USE VALID via line 3 STOP
            """.trimIndent(),
            remote(server, "Fx.Server", *SERVER_HEADS),
        )
    }

    fun testAUsedBehavioursDefinitionsAreFoundByALinkFromTheModule() {
        val server = raised(SERVER, "Fx.Server")

        assertEquals(
            "init/1 OWN VALID line 4 STOP\nchild_spec/1 USE VALID via line 3 STOP",
            own(server, "Fx.Server", "init/1", "child_spec/1"),
        )
    }

    fun testDelegationsAreFound() {
        val delegating = raised(
            "defmodule Fx.Delegating do\n«  1.f()\n»  defdelegate keys(m), to: Map\n  def own(a), do: a\nend\n",
            "Fx.Delegating",
            "keys/1",
            "own/1",
        )

        assertEquals(
            "keys/1 OWN VALID line 3 STOP\nkeys/1 DELEGATION_TARGET VALID elsewhere STOP\nown/1 OWN VALID line 4 STOP",
            remote(delegating, "Fx.Delegating", "keys/1", "own/1"),
        )
    }

    fun testEveryClauseOfADefinitionIsFound() {
        val clauses = raised(
            "defmodule Fx.Clauses do\n«  1.f()\n»  def f(a, b \\\\ 1)\n  def f(0, b), do: b\n  def f(a, b), do: a + b\n" +
                "  defp g(x), do: x\n  defmacro m(x), do: x\n  def uses_g(x), do: g(x)\nend\n",
            "Fx.Clauses",
        )

        assertEquals(
            """
            f/1..2 OWN VALID line 3 STOP
            f/1..2 OWN VALID line 4 STOP
            f/1..2 OWN VALID line 5 STOP
            g/1 OWN VALID line 6 STOP
            m/1 OWN VALID line 7 STOP
            uses_g/1 OWN VALID line 8 STOP
            """.trimIndent(),
            own(clauses, "Fx.Clauses", "f/2", "g/1", "m/1", "uses_g/1"),
        )
    }

    fun testCallbacksAreFound() {
        val behaviour = raised(
            "defmodule Fx.Behaviour do\n«  1.f()\n»  @callback run(term) :: term\n  @macrocallback build(term) :: Macro.t()\n" +
                "  @callback stop() :: term\nend\n",
            "Fx.Behaviour",
        )

        assertEquals(
            "run/1 OWN VALID line 3 STOP\nbuild/1 OWN VALID line 4 STOP\nstop/0 OWN VALID line 5 STOP",
            own(behaviour, "Fx.Behaviour", "run/1", "build/1", "stop/0"),
        )
    }

    /** A bodiless head writes the defaults its clauses don't, so each head is found by the arities it is written with. */
    fun testABodilessHeadWithDefaultsAndItsClausesAreEachFound() {
        val heads = raised(
            "defmodule Fx.Bodiless do\n«  1.f()\n»  def f(a, b \\\\ 1)\n  def f(0, b), do: b\n  def f(a, b), do: a + b\nend\n",
            "Fx.Bodiless",
            "f/1",
            "f/2",
        )
        val all = "f/1..2 OWN VALID line 3 STOP\nf/1..2 OWN VALID line 4 STOP\nf/1..2 OWN VALID line 5 STOP"

        assertEquals("$all\n$all", remote(heads, "Fx.Bodiless", "f/1", "f/2"))
    }

    fun testAClauseWithDefaultsAndOneWithoutAreEachFound() {
        val heads = raised(
            "defmodule Fx.Defaulted do\n«  1.f()\n»  def f(a, b \\\\ 1) when a > 0, do: b\n  def f(a, b), do: a + b\nend\n",
            "Fx.Defaulted",
            "f/2",
        )

        assertEquals("f/1..2 OWN VALID line 3 STOP\nf/1..2 OWN VALID line 4 STOP", remote(heads, "Fx.Defaulted", "f/2"))
    }

    fun testAModuleNestedInOneThatRaisesIsFound() {
        val outer = raised(
            "defmodule Fx.Outer do\n«  1.f()\n»  def outer(a), do: a\n\n  defmodule Inner do\n    def inner(a), do: a\n  end\nend\n",
            "Fx.Outer.Inner",
            "inner/1",
        )

        assertEquals("inner/1 OWN VALID line 6 STOP", remote(outer, "Fx.Outer.Inner", "inner/1"))
    }

    fun testAModuleAfterOneThatRaisesIsFound() {
        val first = raised(LATER, "Fx.Later", "later/1")

        assertEquals("later/1 OWN VALID line 7 STOP", remote(first, "Fx.Later", "later/1"))
    }

    /** `Fx.Later`, which the raise left uncompiled, is held at its `defmodule`. */
    fun testAModuleAfterOneThatRaisesIsHeldAtItsDefmodule() {
        raised(LATER, "Fx.Later", "later/1")
        val asker = files.getValue(ASKER)

        val held = read {
            val alias = PsiTreeUtil.findChildrenOfType(asker, QualifiableAlias::class.java).last { it.text == "Fx.Later" }

            when (val module = ExpanderSource.module(alias)) {
                is QualifiedModule.Held -> ExpanderSource.modulars(module).map { "${it.containingFile.name}:${lineOf(it)}" }
                else -> listOf(module.toString())
            }
        }

        assertEquals(listOf("$TARGET:6"), held)
    }

    fun testAModuleNestedAfterARaiseIsFound() {
        val nested = raised(
            "defmodule Fx.NestedAfter do\n  def before(a), do: a\n«  1.f()\n»\n  defmodule Inner do\n    def inner(a), do: a\n  end\nend\n",
            "Fx.NestedAfter.Inner",
            "inner/1",
        )

        assertEquals("inner/1 OWN VALID line 6 STOP", remote(nested, "Fx.NestedAfter.Inner", "inner/1"))
    }

    /** `Fx.StopA` stopped where nothing raised, so its own run answers; the raise after it left `Fx.StopC` uncompiled. */
    fun testAModuleAfterAStopAndARaiseIsFoundAndTheStoppedOneAnswersAsItStopped() {
        val stops = raised(
            "defmodule Fx.StopA do\n«  require Fx.Declines\n  Fx.Declines.m()\n»  def a(x), do: x\nend\n«x = 1 + :a\n»" +
                "defmodule Fx.StopC do\n  def c, do: 1\nend\n",
            "Fx.StopC",
            "c/0",
        )

        assertEquals("Stopped", ended(stops, "Fx.StopA"))
        assertEquals(
            rows("Fx.StopC" to "c/0 OWN VALID line 8 STOP", "Fx.StopA" to "a/1 INDEXED VALID line 4 INDEX"),
            rows("Fx.StopC" to remote(stops, "Fx.StopC", "c/0"), "Fx.StopA" to own(stops, "Fx.StopA", "a/1")),
        )
    }

    /** `Mix.env/0`'s value is assumed, so the raise may not be Elixir's, and what follows it isn't known to be missing. */
    fun testAModuleAfterAnAssumptionAndARaiseIsFound() {
        val assumed = raised(
            "defmodule Fx.Assuming do\n  if Mix.env() == :test, do: :ok\n«  1.f()\n»  def assuming(a), do: a\nend\n\n" +
                "defmodule Fx.AfterAssumed do\n  def later(a), do: a\nend\n",
            "Fx.AfterAssumed",
            "later/1",
        )

        assertEquals(
            rows("Fx.AfterAssumed" to "later/1 OWN VALID line 8 STOP", "Fx.Assuming" to "assuming/1 OWN VALID line 4 STOP"),
            rows(
                "Fx.AfterAssumed" to remote(assumed, "Fx.AfterAssumed", "later/1"),
                "Fx.Assuming" to own(assumed, "Fx.Assuming", "assuming/1"),
            ),
        )
    }

    /**
     * `fo/0`, typed since the last complete run, was defined before the raise, which may not be reached: the module before
     * it stopped.
     */
    fun testADefinitionTypedBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() {
        val typed = raised(
            "«defmodule Fx.Stopping do\n  require Fx.Declines\n  Fx.Declines.m()\nend\n»" +
                "defmodule Fx.Typed do\n«  def fo, do: 1\n$RAISES_AS_IT_RUNS»  def later(a), do: a\nend\n",
            "Fx.Typed",
            "fo/0",
            "later/1",
        )

        assertEquals("Stopped(mayRaise)", ended(typed, "Fx.Typed"))
        assertEquals("fo/0 OWN VALID line 6 STOP\nlater/1 OWN VALID line 8 STOP", remote(typed, "Fx.Typed", "fo/0", "later/1"))
    }

    fun testAClauseTypedBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() {
        val typed = raised("defmodule Fx.Clause do\n«  def f(1), do: 1\n»  def f(0), do: 0\n«  def f(2), do: 2\n$RAISES_AS_IT_RUNS»end\n", "Fx.Clause", "f/1")
        val clauses = "f/1 OWN VALID line 2 STOP\nf/1 OWN VALID line 3 STOP\nf/1 OWN VALID line 4 STOP"

        assertEquals("$clauses\n$clauses", "${remote(typed, "Fx.Clause", "f/1")}\n${own(typed, "Fx.Clause", "f/1")}")
    }

    fun testAClauseOfAUsedBehavioursCallbackTypedBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() {
        val typed = raised(
            "defmodule Fx.Calls do\n  use GenServer\n  def init(a), do: {:ok, a}\n  def handle_call(:a, _, s), do: {:reply, 1, s}\n" +
                "«  def handle_call(:b, _, s), do: {:reply, 2, s}\n$RAISES_AS_IT_RUNS»end\n",
            "Fx.Calls",
        )

        assertEquals("handle_call/3 OWN VALID line 4 STOP\nhandle_call/3 OWN VALID line 5 STOP", own(typed, "Fx.Calls", "handle_call/3"))
    }

    fun testAClauseAMacroInjectsBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() =
        assertEquals(
            "r/0 USE VALID via line 3 STOP\nr/0 USE VALID via line 4 STOP",
            editedToRaise("  Fx.Defines.named(:r)\n", "  Fx.Defines.named(:r)\n  Fx.Defines.named :r do\n    2\n  end\n$RAISES_AS_IT_RUNS", "r/0"),
        )

    fun testACallbacksHeadTypedBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() {
        val typed = raised(
            "defmodule Fx.Behaviour do\n  @callback run(atom) :: term\n  @macrocallback build(atom) :: term\n" +
                "«  @callback run(integer) :: term\n  @macrocallback build(integer) :: term\n$RAISES_AS_IT_RUNS»end\n",
            "Fx.Behaviour",
        )

        assertEquals(
            "run/1 OWN VALID line 2 STOP\nrun/1 OWN VALID line 4 STOP\nbuild/1 OWN VALID line 3 STOP\nbuild/1 OWN VALID line 5 STOP",
            own(typed, "Fx.Behaviour", "run/1", "build/1"),
        )
    }

    fun testATypeTypedBeforeTheRaiseIsFoundBesideTheLastCompleteRuns() {
        val typed = raised("defmodule Fx.Types do\n«  @type b :: term\n»  @type a :: term\n«$RAISES_AS_IT_RUNS»  @opaque c(x) :: {x}\nend\n", "Fx.Types")

        assertEquals("a/0 line 3\nb/0 line 2\nc/1 line 5", types(typed))
    }

    /** What a type is, below the raise too, may have been edited since the last complete run. */
    fun testATypeWhoseBodyIsEditedIsFoundWhereItIsNow() {
        val edited = raised("defmodule Fx.Types do\n«$RAISES_AS_IT_RUNS»  def f(a), do: a\n  @type t(x) :: {«atom, »x}\nend\n", "Fx.Types")

        assertEquals("t/1 line 4", types(edited))
    }

    fun testATypeIsGoneOnceItIsRenamedOrLeftUnfinished() {
        val edited = raised("defmodule Fx.Types do\n«$RAISES_AS_IT_RUNS»  @type a«b» :: term\nend\n", "Fx.Types")
        assertEquals("", types(edited))

        edit(TARGET, "defmodule Fx.Types do\n$RAISES_AS_IT_RUNS  @type a\nend\n")
        assertEquals("", types(edited))
    }

    /** The struct the raising run holds is a definition's, which a type of its name isn't. */
    fun testATypeNamedAsTheStructsFunctionIsFoundBesideTheStruct() {
        val written = raised("defmodule Fx.Types do\n  defstruct []\n«$RAISES_AS_IT_RUNS»  @type __struct__() :: term\nend\n", "Fx.Types")
        assertEquals("__struct__/0 line 4", types(written))

        val injected = raised("${TYPING}defmodule Fx.Types do\n  require Fx.Typing\n  defstruct []\n«$RAISES_AS_IT_RUNS»  Fx.Typing.typed :a do\n    1\n  end\nend\n", "Fx.Types")
        assertEquals("__struct__/0 line 8\nt/0 line 8", types(injected))
    }

    fun testATypeNamedAsTheStructsFunctionIsFoundOnceTheBlockOfTheCallInjectingItIsEdited() {
        val edited = raised("${TYPING}defmodule Fx.Types do\n  require Fx.Typing\n«$RAISES_AS_IT_RUNS»  Fx.Typing.typed :a do\n    1«2»\n  end\nend\n", "Fx.Types")

        assertEquals("__struct__/0 line 7\nt/0 line 7", types(edited))
    }

    fun testADefinitionOfATypesNameAndArityIsFoundApartFromIt() {
        val edited = raised("defmodule Fx.Types do\n«  1.f()\n»  @type t(x) :: {x}\n  def t(x), do: x\nend\n", "Fx.Types")

        assertEquals("t/1 line 3", types(edited))
        assertEquals("t/1 OWN VALID line 4 STOP", own(edited, "Fx.Types", "t/1"))
    }

    fun testADefinitionOverriddenBeforeTheRaiseIsNotFound() {
        val overriding = raised("defmodule Fx.Overriding do\n  def f(a), do: a\n«  defoverridable f: 1\n  def f(b), do: b\n$RAISES_AS_IT_RUNS»end\n", "Fx.Overriding")

        assertEquals("f/1 OWN VALID line 4 STOP", own(overriding, "Fx.Overriding", "f/1"))
    }

    fun testADefinitionOverriddenAfterTheRaiseIsTheOneThatOverridesIt() {
        assertEquals(
            "one/0 USE VALID via line 5 STOP",
            editedToRaise("  def one, do: 0\n  Fx.Defines.override()\n", "  def one, do: 0\n$RAISES_AS_IT_RUNS  Fx.Defines.override()\n", "one/0"),
        )
        assertEquals(
            "init/1 OWN VALID line 4 STOP\nterminate/2 OWN VALID line 5 STOP",
            raised(
                "defmodule Fx.Server do\n  use GenServer\n«$RAISES_AS_IT_RUNS»  def init(a), do: a\n  def terminate(_, a), do: a\nend\n",
                "Fx.Server",
            ).let { own(it, "Fx.Server", "init/1", "terminate/2") },
        )
        assertEquals(
            "terminate/2 OWN VALID line 5 STOP",
            editedToRaise(
                "  use GenServer\n  def terminate(_, a), do: a\n",
                "  use GenServer, restart: :transient\n$RAISES_AS_IT_RUNS  def terminate(_, a), do: a\n",
                "terminate/2",
            ),
        )
    }

    fun testACallbackABeforeCompileCallbackDeclaresIsFound() {
        val body = "  @before_compile Fx.Declares\n  def own(a), do: a\n"
        val file = write(
            TARGET to "defmodule Fx.Compiled do\n${body}end\n",
            "declares.ex" to "defmodule Fx.Declares do\n  defmacro __before_compile__(_) do\n    quote do\n" +
                "      @callback ran() :: term\n      @macrocallback made() :: term\n    end\n  end\nend\n",
        ).getValue(TARGET)
        run(file)
        val complete = own(file, "Fx.Compiled", "ran/0", "made/0")
        edit(TARGET, "defmodule Fx.Compiled do\n  1.f()\n${body}end\n")

        assertEquals("ran/0 USE VALID via line 1 null\nmade/0 USE VALID via line 1 null", complete)
        assertEquals("ran/0 USE VALID via line 1 STOP\nmade/0 USE VALID via line 1 STOP", own(file, "Fx.Compiled", "ran/0", "made/0"))
    }

    /** A module with an error that raises nothing stored every definition, so its own code reads its current run. */
    fun testAModuleWithAnErrorThatRaisesNothingAnswersFromItsCurrentRun() {
        // Elixir raises each compile error as it finds it before 1.15.
        if (isBefore(LegManifest.environment("ELIXIR_VERSION"), "1.15.0")) return

        val tainted = raised("defmodule Fx.Tainted do\n  def a(x), do: x\n«  def b, do: undefined\n»end\n", "Fx.Tainted")

        assertEquals("Tainted", ended(tainted, "Fx.Tainted"))
        assertEquals("a/1 OWN VALID line 2 null\nb/0 OWN VALID line 3 null", own(tainted, "Fx.Tainted", "a/1", "b/0"))
    }

    /** The code path's older `.beam` of the module answers only where no complete run is kept. */
    fun testAStaleBeamGivesWayToTheLastCompleteRun() {
        val directory = createTempDir("stale_ebin")
        File(GUARDS_BEAM).copyTo(File(directory, "Elixir.Guards.beam"))
        WalkTestSupport.addLibrary(project, module, testRootDisposable, "stale", directory)
        val guards = raised(
            "defmodule Guards do\n«  1.f()\n»  def new_f(a), do: a\n  defmacro plain(a), do: a\nend\n",
            "Guards",
            "new_f/1",
            "plain/1",
            "hidden/1",
        )

        assertEquals(
            "new_f/1 OWN VALID line 3 STOP\nplain/1 OWN UNREQUIRED line 4 STOP",
            remote(guards, "Guards", "new_f/1", "plain/1", "hidden/1"),
        )
    }

    /** What an Elixir of another version compiled isn't what this one would. */
    fun testARunUnderOtherInputsIsDropped() {
        val server = write(TARGET to SERVER, ASKER to asker("Fx.Server", "terminate/2")).getValue(TARGET)
        val inputs = inputs(server)
        val other = inputs.copy(os = if (inputs.os == OS.Linux) OS.Windows else OS.Linux)
        read { ProjectModules.getInstance(project).expansion(server, other) }
        raise(SERVER)

        assertEquals("", remote(server, "Fx.Server", "terminate/2"))
    }

    fun testARunIsDroppedOnceAnotherFileItReadChanges() {
        val helper = "defmodule Fx.Helper do\n  defmacro __using__(_) do\n    quote do\n      def from_helper(a), do: a\n    end\n  end\nend\n"
        val helped = "defmodule Fx.Helped do\n«  1.f()\n»  use Fx.Helper\n  def own(a), do: a\nend\n"
        val files = write(TARGET to helped, "helper.ex" to helper, ASKER to asker("Fx.Helped", "from_helper/1"))
        run(files.getValue(TARGET))
        raise(helped)
        val before = remote(files.getValue(TARGET), "Fx.Helped", "from_helper/1")
        edit("helper.ex", helper.replace("from_helper(", "from_helper2("))

        assertEquals(
            rows("before" to "from_helper/1 USE VALID via line 3 STOP", "changed" to ""),
            rows("before" to before, "changed" to remote(files.getValue(TARGET), "Fx.Helped", "from_helper/1")),
        )
    }

    fun testADeletedFilesRunIsDropped() {
        val files = write(TARGET to SERVER, ASKER to asker("Fx.Server", "init/1", "terminate/2"))
        run(files.getValue(TARGET))
        raise(SERVER)
        WriteAction.runAndWait<Throwable> { files.getValue(TARGET).virtualFile.delete(this) }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals("", ExpanderSourceRows.candidates(files.getValue(ASKER), "Fx.Server.terminate(0, 0)"))
    }

    /** `Fx.Renamed`, renamed and compiled, then named back as it raises: its run from before the rename is gone. */
    fun testARenamedModulesRunIsDropped() {
        val renamed = write(
            TARGET to "defmodule Fx.Renamed do\n  use GenServer\n  def init(a), do: {:ok, a}\nend\n",
            ASKER to asker("Fx.Renamed", "terminate/2"),
        ).getValue(TARGET)
        run(renamed)
        edit(TARGET, "defmodule Fx.Renamed2 do\n  use GenServer\n  def init(a), do: {:ok, a}\nend\n")
        run(renamed)
        edit(TARGET, "defmodule Fx.Renamed do\n  1.f()\n  use GenServer\n  def init(a), do: {:ok, a}\nend\n")

        assertEquals("", remote(renamed, "Fx.Renamed", "terminate/2"))
    }

    /** A run that raised keeps what it compiled before the raise, beside what the run before it did. */
    fun testAModulesRunIsKeptWhileAnotherIsEditedInAFileThatRaises() {
        val b = "defmodule Fx.B do\n  def b(a), do: a\nend\n\n"
        val a = "defmodule Fx.A do\n«  1.f()\n»  def a(b), do: b\nend\n"
        val file = raised(b + a, "Fx.A", "a/1")
        edit(TARGET, (b.replace("def b(", "def b2(") + a).typed())
        run(file)

        assertEquals("a/1 OWN VALID line 7 STOP", remote(file, "Fx.A", "a/1"))
    }

    fun testADefinitionMovedPastAnotherIsFoundAtItsNewPlace() {
        assertEquals(
            "one/1 OWN VALID line 4 STOP\ntwo/1 OWN VALID line 3 STOP",
            edited("  def one(a), do: a\n  def two(a), do: a\n", "  def two(a), do: a\n  def one(a), do: a\n", "one/1", "two/1"),
        )
    }

    fun testARenamedDefinitionIsNotFound() =
        assertEquals("", held(edited("  def one(a), do: a\n", "  def uno(a), do: a\n", "one/1", "uno/1")))

    fun testADefinitionOfAnotherArityIsNotFound() =
        assertEquals("", held(edited("  def one(a), do: a\n", "  def one(a, b), do: a\n", "one/1", "one/2")))

    fun testADeletedDefinitionIsNotFound() =
        assertEquals("", held(edited("  def one(a), do: a\n  def two(a), do: a\n", "  def two(a), do: a\n", "one/1")))

    fun testADelegationToAnotherModuleIsNotFound() =
        assertEquals("", held(edited("  defdelegate keys(m), to: Map\n", "  defdelegate keys(m), to: Keyword\n", "keys/1")))

    fun testADefinitionNamedInAListIsFound() =
        assertEquals("r/0 OWN VALID line 3 STOP", edited(COMPUTED, COMPUTED, "r/0"))

    fun testADefinitionNamedInAnEditedListIsNotFound() =
        assertEquals("", held(edited(COMPUTED, COMPUTED.replace(":r", ":z"), "r/0")))

    fun testADefinitionNamedByAnAttributeIsFoundWhileItIsWrittenAsItWas() {
        val body = "  @names [:q, :r]\n  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAnAttributeAnotherGivesIsNotFoundOnceTheOtherIsEdited() {
        val body = "  @base [:r]\n  @names [:q | @base]\n  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAnAccumulatedAttributeIsNotFoundOnceWhatAccumulatesIsEdited() {
        val body = "  Module.register_attribute(__MODULE__, :names, accumulate: true)\n  for n <- [:q, :r], do: @names n\n" +
            "  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceACallPutsAnotherValue() {
        val names = "  @names [:q, :r]\n"
        val definitions = "  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("", held(edited(names + definitions, "$names  Module.put_attribute(__MODULE__, :names, [:z])\n$definitions", "r/0")))
    }

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceModuleUnderAnotherNamePutsAnotherValue() =
        assertNotFoundOncePut("alias Module, as: M", "M.put_attribute")

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceAnImportedFunctionPutsAnotherValue() =
        assertNotFoundOncePut("import Module, only: [put_attribute: 3]", "put_attribute")

    /** What `@names`, below the line [named], defines is found, and isn't once [put] is called on it. */
    private fun assertNotFoundOncePut(named: String, put: String) {
        val names = "  $named\n  @names [:q, :r]\n"
        val definitions = "  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", held(edited(names + definitions, names + definitions, "r/0")))
        assertEquals("", held(edited(names + definitions, "$names  $put(__MODULE__, :names, [:z])\n$definitions", "r/0")))
    }

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceACallPutsAValueUnderAComputedName() =
        assertNotFoundBelow("for k <- [:names], do: Module.put_attribute(__MODULE__, k, [:z])")

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceACallPutsAValueUnderAnInterpolatedName() =
        assertNotFoundBelow("for k <- [\"names\"], do: Module.put_attribute(__MODULE__, :\"#{k}\", [:z])")

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceAnotherAttributesValueWritesIt() = assertNotFoundBelow("@x (@names([:z]))")

    fun testADefinitionNamedByAnAttributeIsNotFoundOnceAPipedCallPutsAValueUnderAComputedName() =
        assertNotFoundBelow("for k <- [:names], do: __MODULE__ |> Module.put_attribute(k, :z)")

    fun testADefinitionIsFoundOnceAnotherAttributeIsPut() {
        val definitions = "  @names [:q, :r]\n  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        for (put in listOf("Module.put_attribute(__MODULE__, :other, %s)", "Module.put_attribute(__MODULE__, (:other), %s)", "__MODULE__ |> Module.put_attribute(:other, %s)")) {
            val (before, after) = listOf(1, 2).map { "  ${put.format(it)}\n$definitions" }

            assertEquals(put, "r/0 OWN VALID line 5 STOP", held(edited(before, after, "r/0")))
        }
    }

    fun testADefinitionNamedByAnAttributeReadWithParenthesesIsFoundOnceAnotherIsEdited() {
        val definitions = "  @names [:q, :r]\n  for n <- @names(), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", held(edited("  @other 1\n$definitions", "  @other 2\n$definitions", "r/0")))
    }

    /** What `@names` defines isn't found once [added] is between the two. */
    private fun assertNotFoundBelow(added: String) {
        val names = "  @names [:q, :r]\n"
        val definitions = "  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("", held(edited(names + definitions, "$names  $added\n$definitions", "r/0")))
    }

    fun testADefinitionNamedByAnAttributeAnAnonymousFunctionReadsIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  f = fn -> Module.get_attribute(__MODULE__, :names) end\n  @names [:q, :r]\n" +
            "  for n <- f.(), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", held(edited(body, body, "r/0")))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAVariableBoundInAnAttributesValueIsNotFoundOnceItIsEdited() = assertFollowsList("@names list = [:q, :r]")

    fun testADefinitionNamedByADestructuredVariableIsNotFoundOnceItIsEdited() = assertFollowsList("destructure([list], [[:q, :r]])")

    /** What the `list` that [bound] binds defines is found, and isn't once [bound] is edited. */
    private fun assertFollowsList(bound: String) {
        val body = "  $bound\n  for n <- list, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 4 STOP", held(edited(body, body, "r/0")))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testWhatACallInjectedInALoopIsNotFoundOnceItIsTakenOutOfTheLoop() {
        val before = "  require Fx.Defines\n  n = :a\n"
        val looped = "$before  for n <- [:q, :r] do\n    Fx.Defines.named(n)\n  end\n"

        assertEquals("r/0 USE VALID via line 6 STOP", held(edited(looped, looped, "r/0")))
        assertEquals("", held(edited(looped, "$before  Fx.Defines.named(n)\n", "r/0")))
    }

    fun testADefinitionNamedByAnAttributeACallReadsIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  @names [:q, :r]\n  for n <- Module.get_attribute(__MODULE__, :names), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAVariableBoundInParenthesesIsNotFoundOnceTheVariableIsEdited() {
        val body = "  (name = :r)\n  def unquote(name)(), do: 1\n"

        assertEquals("r/0 OWN VALID line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAVariableIsFoundWhileItIsWrittenAsItWas() {
        val body = "  name = :r\n  def unquote(name)(), do: 1\n"

        assertEquals("r/0 OWN VALID line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
        assertEquals("", held(edited(body, body.replace(":r\n", ":r\n  name = :z\n"), "r/0")))
    }

    fun testADefinitionNamedByAnAttributeAMacroWritesIsNotFoundOnceWhatTheMacroIsGivenIsEdited() {
        val body = "  require Fx.Defines\n  @base [:q, :r]\n  Fx.Defines.names(@base)\n  for n <- @names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 6 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAKeyOfAVariableIsNotFoundOnceTheVariableIsEdited() {
        val body = "  opts = [name: :r]\n  def unquote(opts[:name])(), do: 1\n"

        assertEquals("r/0 OWN VALID line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    /** `नाम` holds a combining mark, as no name of ASCII letters does. */
    fun testADefinitionNamedByAnAttributeWithACombiningMarkIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  @नाम [:q, :r]\n  list = @नाम\n  for n <- list, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByACapturedImportIsNotFoundOnceAnotherIsImported() {
        val modules = "defmodule Fx.One do\n  def name(_), do: :r\nend\ndefmodule Fx.Two do\n  def name(_), do: :z\nend\n"
        val body = "  import Fx.One\n  for n <- Enum.map([1], &name/1), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 10 STOP", editedAfter(modules, modules, body, body, "r/0"))
        assertEquals("", held(editedAfter(modules, modules, body, body.replace("One", "Two"), "r/0")))
    }

    fun testADefinitionNamedByALoopAroundItsModuleIsNotFoundOnceTheLoopIsEdited() {
        fun looped(name: String, raises: String) = "for name <- [$name] do\n  defmodule Fx.Looped do\n$raises    def unquote(name)(), do: 1\n  end\nend\n"

        for ((name, found) in listOf(":r" to "r/0 OWN VALID line 4 STOP", ":z" to "")) {
            val file = write(TARGET to looped(":r", ""), ASKER to asker("Fx.Looped", "r/0")).getValue(TARGET)
            run(file)
            edit(TARGET, looped(name, "    1.f()\n"))

            assertEquals(name, found, held(remote(file, "Fx.Looped", "r/0")))
        }
    }

    fun testADefinitionWhoseArgumentsAreSplicedIsNotFoundOnceTheirVariableIsEdited() {
        val body = "  args = [1, 2]\n  def spliced(unquote_splicing(args)), do: 1\n"

        assertEquals("spliced/2 OWN VALID line 4 STOP", held(edited(body, body, "spliced/2")))
        assertEquals("", held(edited(body, body.replace("[1, 2]", "[1]"), "spliced/2")))
    }

    fun testADefinitionNamedByAnImportedFunctionIsNotFoundOnceAnotherIsImported() {
        val modules = "defmodule Fx.One do\n  def names, do: [:q, :r]\nend\ndefmodule Fx.Two do\n  def names, do: [:q, :z]\nend\n"
        val body = "  import Fx.One\n  for n <- names(), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 10 STOP", editedAfter(modules, modules, body, body, "r/0"))
        assertEquals("", held(editedAfter(modules, modules, body, body.replace("One", "Two"), "r/0")))
    }

    fun testADelegationThroughAnAttributeIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  @target Map\n  defdelegate keys(m), to: @target\n"

        assertEquals("keys/1 OWN VALID line 4 STOP\nkeys/1 DELEGATION_TARGET VALID elsewhere STOP", edited(body, body, "keys/1"))
        assertEquals("", held(edited(body, body.replace("Map", "Keyword"), "keys/1")))
    }

    fun testADelegationIsFoundOnceAnAttributeItDoesNotReadIsEdited() {
        val body = "  @timeout 1\n  defdelegate keys(m), to: Map\n"

        assertEquals("keys/1 OWN VALID line 4 STOP", edited(body, body.replace("1", "2"), "keys/1").lines().first())
    }

    fun testADelegationInAListIsFoundOnceAnAttributeItDoesNotReadIsEdited() {
        val body = "  @timeout 1\n  defdelegate [keys(m), values(m)], to: Map\n"

        assertEquals("keys/1 OWN VALID line 4 STOP", edited(body, body.replace("1", "2"), "keys/1").lines().first())
    }

    /** The `if` runs before the module's attributes are written. */
    fun testADelegationInAModuleInAnIfIsFoundOnceAnAttributeItDoesNotReadIsEdited() {
        fun optional(timeout: Int, raises: String) =
            "if Code.ensure_loaded?(Map) do\n  defmodule Fx.Optional do\n$raises    @timeout $timeout\n    defdelegate keys(m), to: Map\n  end\nend\n"

        val file = write(TARGET to optional(1, ""), ASKER to asker("Fx.Optional", "keys/1")).getValue(TARGET)
        run(file)
        edit(TARGET, optional(2, "    1.f()\n"))

        assertEquals("keys/1 OWN VALID line 5 STOP", remote(file, "Fx.Optional", "keys/1").lines().first())
    }

    fun testADelegationThroughAnAliasOfTheModuleItselfIsNotFoundOnceTheAliasIsDeleted() {
        val delegation = "  defdelegate keys(m), to: Edited.Impl\n"
        val aliased = "  alias __MODULE__\n$delegation"

        assertEquals("keys/1 OWN VALID line 4 STOP", held(edited(aliased, aliased, "keys/1")).lines().first())
        assertEquals("", held(edited(aliased, delegation, "keys/1")))
    }

    fun testADelegationThroughAnAliasOfAnAtomIsNotFoundOnceTheAliasIsDeleted() {
        val delegation = "  defdelegate keys(m), to: Impl\n"

        assertEquals("", held(edited("  alias :\"Elixir.Fx.Old.Impl\"\n$delegation", delegation, "keys/1")))
    }

    /** A nested `defmodule` aliases the first segment of its name. */
    fun testADelegationUnderTheNameANestedModuleAliasesIsNotFoundOnceTheModuleIsDeleted() {
        val delegation = "  defdelegate keys(m), to: Impl.Map\n"

        assertEquals("", held(edited("  defmodule Impl.Extra do\n  end\n$delegation", delegation, "keys/1")))
    }

    fun testADelegationThroughAnAliasIsNotFoundOnceTheAliasIsEdited() {
        val body = "  alias Map, as: M\n  defdelegate keys(m), to: M\n"

        assertEquals("keys/1 OWN VALID line 4 STOP\nkeys/1 DELEGATION_TARGET VALID elsewhere STOP", edited(body, body, "keys/1"))
        assertEquals("", held(edited(body, body.replace("Map", "Keyword"), "keys/1")))
    }

    fun testADelegationThroughAnAliasAboveTheModuleIsNotFoundOnceTheAliasIsEdited() {
        val body = "  defdelegate keys(m), to: M\n"

        assertEquals("", held(editedAfter("alias Map, as: M\n", "alias Keyword, as: M\n", body, body, "keys/1")))
    }

    fun testAStructBuiltByAModuleOfTheSameFileIsNotFoundOnceThatModuleIsEdited() {
        val other = "defmodule Fx.Other do\n  def fields, do: [:a]\nend\n"
        val body = "  defstruct Fx.Other.fields()\n"

        assertEquals(
            "__struct__/0 OWN VALID line 6 STOP\n__struct__/1 OWN WRONG_ARITY line 6 STOP",
            editedAfter(other, other, body, body, "__struct__/0"),
        )
        assertEquals("", held(editedAfter(other, other.replace(":a", ":b"), body, body, "__struct__/0")))
    }

    fun testAStructBuiltByANestedModuleOfTheSameFileIsNotFoundOnceThatModuleIsEdited() {
        val other = "defmodule Fx.Other do\n  defmodule Nested do\n    def fields, do: [:a]\n  end\nend\n"
        val body = "  defstruct Fx.Other.Nested.fields()\n"

        assertEquals("", held(editedAfter(other, other.replace(":a", ":b"), body, body, "__struct__/0")))
    }

    fun testAStructBuiltByAModuleWrittenInAnIfIsNotFoundOnceThatModuleIsEdited() {
        val other = "if true do\n  defmodule Fx.Other do\n    def fields, do: [:a]\n  end\nend\n"
        val body = "  defstruct Fx.Other.fields()\n"

        assertEquals("", held(editedAfter(other, other.replace(":a", ":b"), body, body, "__struct__/0")))
    }

    fun testAStructBuiltByAModuleThatCallsALaterOneIsNotFoundOnceTheLaterIsEdited() {
        val others = "defmodule Fx.One do\n  def fields, do: Fx.Two.fields()\nend\ndefmodule Fx.Two do\n  def fields, do: [:a]\nend\n"
        val body = "  defstruct Fx.One.fields()\n"

        assertEquals("", held(editedAfter(others, others.replace(":a", ":b"), body, body, "__struct__/0")))
    }

    /** As Ecto's `schema` reads `@primary_key`. */
    fun testAStructAMacroBuildsFromAnAttributeIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  require Fx.Defines\n  @fields [:a]\n  Fx.Defines.struct()\n"

        assertEquals("__struct__/0 USE VALID via line 5 STOP", edited(body, body, "__struct__/0").lines().first())
        assertEquals("", held(edited(body, body.replace(":a", ":b"), "__struct__/0")))
    }

    fun testAStructAMacroBuildsFromAnAttributeAnotherMacroWritesIsNotFoundOnceThatOnesArgumentIsEdited() {
        val body = "  require Fx.Defines\n  Fx.Defines.fields([:a])\n  Fx.Defines.struct()\n"

        assertEquals("__struct__/0 USE VALID via line 5 STOP", edited(body, body, "__struct__/0").lines().first())
        assertEquals("", held(edited(body, body.replace(":a", ":b"), "__struct__/0")))
    }

    fun testADefinitionNamedByAnAttributeAMacroReadsIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  require Fx.Defines\n  @names [:q, :r]\n  for n <- Fx.Defines.all(), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAnAttributeAMacroPipedIntoReadsIsNotFoundOnceTheAttributeIsEdited() {
        val body = "  import Fx.Defines, only: [add_names: 1]\n  @names [:r]\n  for n <- [:q] |> add_names, do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionNamedByAnAttributeACapturedMacroReadsIsNotFoundOnceTheAttributeIsEdited() {
        // `then/2` came with Elixir 1.12.
        if (isBefore(LegManifest.environment("ELIXIR_VERSION"), "1.12.0")) return

        val body = "  import Fx.Defines, only: [add_names: 1]\n  @names [:r]\n  for n <- then([:q], &add_names/1), do: def(unquote(n)(), do: 1)\n"

        assertEquals("r/0 OWN VALID line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionAMacroInjectsInAComprehensionIsNotFoundOnceItsListIsEdited() {
        val body = "  require Fx.Defines\n  for n <- [:q, :r] do\n    Fx.Defines.named(n)\n  end\n"

        assertEquals("r/0 USE VALID via line 5 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testADefinitionInjectedByADeletedCallIsNotFoundAtAnotherWithTheSameFirstLine() {
        val a = "  Fx.Defines.named(\n    :a\n  )\n"
        val b = a.replace(":a", ":b")

        assertEquals("", held(edited("  require Fx.Defines\n$a$b", "  require Fx.Defines\n$b", "a/0")))
    }

    fun testADefinitionACallGivenOnlyABlockInjectsIsNotFoundOnceTheBlockIsEdited() {
        val body = "  require Fx.Defines\n  Fx.Defines.each do\n    :r\n  end\n"

        assertEquals("r/0 USE VALID via line 4 STOP", edited(body, body, "r/0"))
        assertEquals("", held(edited(body, body.replace(":r", ":z"), "r/0")))
    }

    fun testAnExceptionsMessageIsNotFoundOnceItsFieldsAreEdited() {
        val body = "  defexception [:message]\n"

        assertEquals("message/1 OWN VALID line 3 STOP", held(edited(body, body, "message/1")))
        assertEquals("", held(edited(body, "  defexception [:reason]\n", "message/1")))
    }

    fun testADefinitionAddedInPlaceOfAnExceptionsIsNotTheExceptions() {
        val body = "  defexception [:message]\n"

        assertEquals("", held(edited(body, "$body  def message(_), do: \"x\"\n", "message/1")))
    }

    fun testADefinitionAddedInPlaceOfAnInjectedOneTheModuleDeclaresACallbackOfIsNotTheInjectedOne() {
        val body = "  use GenServer\n  @callback terminate(term, term) :: term\n  def init(a), do: {:ok, a}\n"

        assertEquals("", held(edited(body, "$body  def terminate(_, _), do: :ok\n", "terminate/2")))
    }

    fun testAnInjectedDefinitionIsFoundOnceACallbackOfItsNameIsAdded() {
        val body = "  use GenServer\n  def init(a), do: {:ok, a}\n"

        assertEquals("terminate/2 USE VALID via line 3 STOP", held(edited(body, "$body  @callback terminate(term, term) :: term\n", "terminate/2")))
    }

    fun testADefinitionAddedInPlaceOfAnInjectedOneIsNotTheInjectedOne() {
        val body = "  use GenServer\n  def init(a), do: {:ok, a}\n"
        val added = "  def terminate(_, _), do: :ok\n"

        assertEquals("", held(edited(body, body + added, "terminate/2")))

        val typed = raised("defmodule Fx.Typed do\n$body«$added$RAISES_AS_IT_RUNS»end\n", "Fx.Typed", "terminate/2")
        assertEquals("terminate/2 OWN VALID line 4 STOP", remote(typed, "Fx.Typed", "terminate/2"))
    }

    fun testASplicedDefinitionAddedInPlaceOfAnInjectedOneIsNotTheInjectedOne() {
        val body = "  use GenServer\n  def init(a), do: {:ok, a}\n"

        assertEquals("", held(edited(body, "$body  def terminate(unquote_splicing([1, 2])), do: :ok\n", "terminate/2")))
    }

    fun testADefinitionAMacroInjectsOverTheModulesOwnIsFound() {
        val body = "  require Fx.Defines\n  def one, do: 0\n  Fx.Defines.override()\n"

        assertEquals("one/0 USE VALID via line 5 STOP", held(edited(body, body, "one/0")))
    }

    fun testWhatAnEditedMacroOfTheSameFileInjectedIsNotFound() {
        val helper = "defmodule Fx.Helper do\n  defmacro __using__(_) do\n    quote do\n      def from_helper(a), do: a\n    end\n  end\nend\n"
        val body = "  use Fx.Helper\n"

        assertEquals("", held(editedAfter(helper, helper.replace("from_helper(", "from_helper2("), body, body, "from_helper/1")))
    }

    /** A definition a macro injects takes the `@doc` above the macro's call. */
    fun testAnInjectedDefinitionsDocIsTheOneTheRunThatRaisedRecorded() =
        assertEquals(listOf("new"), docs("  @doc \"new\"\n  Fx.Defines.one()\n$RAISES_AS_IT_RUNS"))

    fun testTheDocAMacroGivesTheDefinitionItInjectsIsFound() {
        val body = "  @doc \"other\"\n  def two, do: 2\n  Fx.Defines.documented()\n"

        assertEquals(listOf("own"), docs("  1.f()\n$body", body))
    }

    /** What the last complete run took from above the macro's call may since be edited, or another definition's. */
    fun testAnInjectedDefinitionsDocFromAboveItsCallIsNotKnownWhereTheRunRaisedBeforeIt() {
        assertEquals(listOf(null), docs("  1.f()\n  @doc \"new\"\n  Fx.Defines.one()\n"))
        assertEquals(listOf(null), docs("  1.f()\n  @doc \"old\"\n  def new, do: 1\n  Fx.Defines.one()\n"))
        assertEquals(
            listOf(null),
            docs("  1.f()\n  Fx.Defines.document(\"new\")\n  Fx.Defines.one()\n", "  Fx.Defines.document(\"old\")\n  Fx.Defines.one()\n"),
        )
    }

    fun testTheDocOfADefinitionAMacroOverridesIsNotKnownOnceItIsEdited() {
        val body = "  @doc \"old\"\n  def one, do: 0\n  def two, do: 2\n  Fx.Defines.override()\n"

        assertEquals(listOf(null), docs("  1.f()\n${body.replace("old", "new")}", body))
    }

    fun testTheDocOfAnInjectedDefinitionAnotherMacroOverridesIsNotKnownOnceItIsEdited() {
        val body = "  Fx.Defines.documented(\"old\")\n  def two, do: 2\n  Fx.Defines.override()\n"

        assertEquals(listOf(null), docs("  1.f()\n${body.replace("old", "new")}", body))
    }

    fun testTheDocAMacroTakesFromItsBlockIsNotKnownOnceTheBlockIsEdited() {
        val body = "  Fx.Defines.documented :one do\n    \"old\"\n  end\n"

        assertEquals(listOf("old"), docs("  1.f()\n$body", body))
        assertEquals(listOf(null), docs("  1.f()\n${body.replace("old", "new")}", body))
    }

    fun testADefinitionGivenADefaultIsNotFound() =
        assertEquals("", held(edited("  def one(a, b), do: {a, b}\n", "  def one(a, b \\\\ 1), do: {a, b}\n", "one/1", "one/2")))

    fun testWhatADeletedUseInjectedIsNotFound() =
        assertEquals("", held(edited("  use GenServer\n  def init(a), do: {:ok, a}\n", "  def init(a), do: {:ok, a}\n", "terminate/2")))

    /** As `read_only: true` leaves out what `use Ecto.Repo` injects. */
    fun testWhatAUseInjectedIsNotFoundOnceAnArgumentPastItsFirstLineIsEdited() =
        assertEquals("", held(edited("  use GenServer,\n    restart: :temporary\n", "  use GenServer,\n    restart: :transient\n", "terminate/2")))

    fun testWhatACallInjectedIsFoundOnceItsBlockIsEdited() {
        val body = "  require Fx.Defines\n  Fx.Defines.named :r do\n    1\n  end\n"

        assertEquals("r/0 USE VALID via line 4 STOP", held(edited(body, body.replace("    1", "    2"), "r/0")))
    }

    /** Where the macro writes the definition is a place of the file's older text, so it is declared at the `use`. */
    fun testWhatAMacroOfTheSameFileInjectedIsDeclaredAtItsUse() {
        val helped = raised(
            "«# moved\n»defmodule Fx.Helper do\n  defmacro __using__(_) do\n    quote do\n      def from_helper(a), do: a\n    end\n  end\nend\n\n" +
                "defmodule Fx.Helped do\n«  1.f()\n»  use Fx.Helper\nend\n",
            "Fx.Helped",
            "from_helper/1",
        )

        val declared = read {
            ExpanderSource.candidates(use(files.getValue(ASKER), "Fx.Helped.from_helper(0)", "Fx.Helped.from_helper(0)"), false).map { it.element.text }
        }

        assertEquals("from_helper/1 USE VALID via line 12 STOP", remote(helped, "Fx.Helped", "from_helper/1"))
        assertEquals(listOf("use Fx.Helper"), declared)
    }

    fun testAnEExFunctionWhoseBindingsAnAttributeHoldsIsFound() {
        val body = "  require EEx\n  @args [:a]\n  EEx.function_from_string(:def, :g, \"x\", @args)\n"

        assertEquals("g/1 USE VALID via line 5 STOP", edited(body, body, "g/1"))
    }

    fun testAnEExFunctionIsNotFoundOnceTheAttributeHoldingItsBindingsIsEdited() {
        val body = "  require EEx\n  @args [:a]\n  EEx.function_from_string(:def, :g, \"x\", @args)\n"

        assertEquals("", held(edited(body, body.replace("[:a]", "[:a, :b]"), "g/1")))
    }

    fun testAnEExFunctionIsNotFoundOnceItsBindingsOnAnotherLineAreEdited() {
        val body = "  require EEx\n  EEx.function_from_string(:def, :g,\n    \"x\", [:a])\n"

        assertEquals("", held(edited(body, body.replace("[:a]", "[:a, :b]"), "g/1")))
    }

    fun testADefinitionABeforeCompileCallbackInjectedIsFound() =
        assertEquals("ran/0 USE VALID via line 1 STOP", beforeCompiled("  use Fx.Before, a: 1\n  def own(a), do: a\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithItsUse() =
        assertEquals("", beforeCompiled("  def own(a), do: a\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithItsUsesArgument() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 2\n  def own(a), do: a\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAnotherDefinition() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n  def own(a), do: a\n  def more(a), do: a\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAnEExFunctionAdded() =
        assertEquals(
            "",
            beforeCompiled("  use Fx.Before, a: 1\n  def own(a), do: a\n  require EEx\n  EEx.function_from_string(:def, :g, \"x\", [])\n"),
        )

    /** An argument of a `use` on a line of its own changes it as one on its first line does. */
    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithItsUsesArgumentOnAnotherLine() =
        assertEquals("", beforeCompiled("  use Fx.Before,\n    a: 2\n  def own(a), do: a\n", "  use Fx.Before,\n    a: 1\n  def own(a), do: a\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAComputedDefinitionsName() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n${COMPUTED.replace(":r", ":z")}", "  use Fx.Before, a: 1\n$COMPUTED"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAComputedDefinitionAdded() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n  def own(a), do: a\n$COMPUTED"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithTheVariableNamingAnother() {
        val body = "  use Fx.Before, a: 1\n  name = :r\n  def unquote(name)(), do: 1\n"

        assertEquals("ran/0 USE VALID via line 1 STOP", beforeCompiled(body, body))
        assertEquals("", beforeCompiled(body.replace(":r\n", ":r\n  name = :z\n"), body))
    }

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithTheVariableSplicedIntoAnother() {
        val body = "  use Fx.Before, a: 1\n  args = [1, 2]\n  def spliced(unquote_splicing(args)), do: 1\n"

        assertEquals("ran/0 USE VALID via line 1 STOP", beforeCompiled(body, body))
        assertEquals("", beforeCompiled(body.replace("2]\n", "2]\n  args = [1]\n"), body))
    }

    /** A callback can read any attribute of the module. */
    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAnAttributesValue() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n  @names [:z]\n", "  use Fx.Before, a: 1\n  @names [:r]\n"))

    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithAnAttributesValueInParentheses() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n  @names([:z])\n", "  use Fx.Before, a: 1\n  @names([:r])\n"))

    /** `@callback` is an attribute too. */
    fun testADefinitionABeforeCompileCallbackInjectedIsGoneWithACallbacksName() =
        assertEquals("", beforeCompiled("  use Fx.Before, a: 1\n  @callback z() :: term\n", "  use Fx.Before, a: 1\n  @callback r() :: term\n"))

    /** As `Phoenix.Component` does each function component. */
    fun testADefinitionABeforeCompileCallbackOverridesIsTheModulesOwnWhileNothingIsEdited() =
        assertEquals("input/1 OWN VALID line 11 STOP\ninput/1 OWN VALID line 11 STOP", overridden(OVERRIDDEN))

    fun testADefinitionABeforeCompileCallbackOverridesIsTheModulesOwnOnceItsDocIsEdited() =
        assertEquals("input/1 OWN VALID line 11 STOP\ninput/1 OWN VALID line 11 STOP", overridden(OVERRIDDEN.replace("old", "new")))

    /** As a component's `@doc` is edited in a module that uses `Phoenix.Component`. */
    fun testTheDocOfADefinitionABeforeCompileCallbackOverridesIsNotKnownOnceItIsEdited() {
        overriddenAfter(OVERRIDDEN)
        assertEquals(listOf("old"), docsReached("Fx.Overridden.input(0)"))

        overriddenAfter(OVERRIDDEN.replace("old", "new"))
        assertEquals(listOf(null), docsReached("Fx.Overridden.input(0)"))
    }

    fun testADefinitionABeforeCompileCallbackOverridesIsTheModulesOwnOnceTheStatementAboveItIsEdited() =
        assertEquals("input/1 OWN VALID line 11 STOP\ninput/1 OWN VALID line 11 STOP", overridden(OVERRIDDEN.replace(":above", ":edited")))

    fun testADefinitionABeforeCompileCallbackOverridesIsNotFoundOnceItIsRenamed() =
        assertEquals("", held(overridden(OVERRIDDEN.replace("input(", "output("))))

    fun testAComponentIsItsModulesOwn() =
        assertEquals(
            listOf("def input(assigns), do: {:own, assigns}", "def input(assigns), do: {:own, assigns}"),
            redefined("  use Fx.Component\n  def input(assigns), do: {:own, assigns}\n", "input/1"),
        )

    /** `use Plug.ErrorHandler` defines `call/2` again over the module's. */
    fun testACallUnderAnErrorHandlerIsItsModulesOwn() =
        assertEquals(
            listOf("def call(connection, options), do: {connection, options}", "def call(connection, options), do: {connection, options}"),
            redefined("  use Fx.ErrorHandler\n  def call(connection, options), do: {connection, options}\n", "call/2"),
        )

    fun testADefinitionTwoMacrosRedefineIsItsModulesOwn() {
        val body = "  require Fx.Redefines\n  def input(own), do: own\n  Fx.Redefines.input(1)\n  Fx.Redefines.input(2)\n"
        val own = listOf("def input(own), do: own", "def input(own), do: own")

        assertEquals(own, redefined(body, "input/1"))
        assertEquals(own, redefined(body, "input/1", after = body.replace("input(1)", "input(3)")))
    }

    fun testADefinitionWithADefaultTwoMacrosRedefineIsItsModulesOwn() {
        val own = "def input(own \\\\ %{}), do: own"

        assertEquals(
            listOf(own, own, own, own),
            redefined(
                "  require Fx.Redefines\n  $own\n  Fx.Redefines.input(1)\n  Fx.Redefines.input(2)\n",
                "input/0",
                "input/1",
            ),
        )
    }

    /** The definition that declares it is not found, so what is left of it is the macro's. */
    fun testADefinitionAMacroRedefinesIsTheMacrosOnceTheModulesOwnIsRenamed() {
        val body = "  require Fx.Redefines\n  def input(own), do: own\n  Fx.Redefines.input(1)\n"

        assertEquals(
            listOf("Fx.Redefines.input(1)", "Fx.Redefines.input(1)"),
            redefined(body, "input/1", after = body.replace("def input(", "def output(")),
        )
    }

    fun testAClauseTypedBeforeTheRaiseIsFoundBesideOneACallbackRedefines() {
        val body = "  use Fx.Component\n  def input(:a), do: :a\n"
        val clauses = listOf("def input(:a), do: :a", "def input(:b), do: :b")

        assertEquals(
            clauses + clauses,
            redefined(body, "input/1", raise = "", after = "$body  def input(:b), do: :b\n$RAISES_AS_IT_RUNS"),
        )
    }

    fun testAClauseTypedBeforeTheRaiseIsFoundBesideOneAMacroRedefines() {
        val clauses = listOf("def input(:a), do: :a", "def input(:b), do: :b")
        val typed = "  require Fx.Redefines\n  def input(:a), do: :a\n  def input(:b), do: :b\n"
        val redefines = "  Fx.Redefines.input(1)\n"

        for (after in listOf("$typed$RAISES_AS_IT_RUNS$redefines", "$typed$redefines$RAISES_AS_IT_RUNS")) {
            assertEquals(
                after,
                clauses + clauses,
                redefined("  require Fx.Redefines\n  def input(:a), do: :a\n$redefines", "input/1", raise = "", after = after),
            )
        }
    }

    /** What the raise ended ran the macro's call before the second clause. */
    fun testAMacrosCallTypedBetweenClausesLeavesThemTheModulesOwn() {
        val clauses = listOf("def input(:a), do: :a", "def input(:b), do: :b")

        assertEquals(
            clauses + clauses,
            redefined(
                "  require Fx.Redefines\n  def input(:a), do: :a\n  def input(:b), do: :b\n",
                "input/1",
                raise = "",
                after = "  require Fx.Redefines\n  def input(:a), do: :a\n  Fx.Redefines.input(1)\n$RAISES_AS_IT_RUNS  def input(:b), do: :b\n",
            ),
        )
    }

    fun testADefinitionBeforeTheRaiseAMacroRedefinesIsNotReplaced() {
        val macros = "defmodule Fx.Super do\n  defmacro f, do: quote(do: (defoverridable(f: 1); def(f(a), do: super(a))))\nend\n"
        val file = raised(
            "${macros}defmodule Fx.Redefined do\n  require Fx.Super\n  def f(own), do: own\n  Fx.Super.f()\n«$RAISES_AS_IT_RUNS»end\n",
            "Fx.Redefined",
        )

        assertEquals("", replaced(file, "Fx.Redefined"))
    }

    fun testADefinitionABeforeCompileAttributeInjectedIsFound() =
        assertEquals("ran/0 USE VALID via line 1 STOP", beforeCompiled(DIRECT, DIRECT))

    fun testADefinitionABeforeCompileAttributeInjectedIsGoneWithIt() =
        assertEquals("", beforeCompiled("  def own(a), do: a\n", DIRECT))

    /** What a module imports is read from its current run, whose body stopped before the `import`. */
    fun testAnImportOfTheLastCompleteRunIsNotReachedFromTheModule() {
        val importing = raised("defmodule Fx.Importing do\n«  1.f()\n»  import Map, only: [keys: 1]\n  def own(a), do: keys(a)\nend\n", "Fx.Importing")

        assertEquals("", own(importing, "Fx.Importing", "keys/1"))
    }

    fun testADefinitionBeforeTheRaiseReplacesNoHeadOfTheLastCompleteRun() {
        val plain = raised("defmodule Fx.Plain do\n  def f(a), do: a\n«$RAISES_AS_IT_RUNS»end\n", "Fx.Plain")

        assertEquals("", replaced(plain, "Fx.Plain"))
    }

    fun testAnOverrideBeforeTheRaiseKeepsTheHeadItReplaced() {
        val overriding = raised(
            "defmodule Fx.Overriding do\n  def f(a), do: a\n  defoverridable f: 1\n  def f(b), do: b\n«$RAISES_AS_IT_RUNS»end\n",
            "Fx.Overriding",
        )

        assertEquals("f/1 OWN VALID line 2 null", replaced(overriding, "Fx.Overriding"))
    }

    /** `defmodule` itself raises, given more than a `do` block, so no body was entered. */
    fun testAModuleWhoseDefmoduleRaisesAnswersFromItsLastCompleteRunAlone() {
        val otherwise = raised("defmodule Fx.Otherwise do\n  def own(a), do: a\n«else\n  :ok\n»end\n", "Fx.Otherwise")

        assertEquals("own/1 OWN VALID line 2 STOP", own(otherwise, "Fx.Otherwise", "own/1"))
    }

    fun testALocalCallAfterTheRaiseIsFound() {
        val calls = raised(CALLS, "Fx.Calls")

        assertEquals("helper/1 OWN VALID line 4 STOP", found(calls, use(calls, "do: helper(1)", "helper(1)")))
    }

    fun testALocalCompletionAfterTheRaiseOffersTheModulesDefinitions() {
        val calls = raised(CALLS, "Fx.Calls")
        val position = CompletionPosition.OfCall(use(calls, "do: helper(1)", "helper(1)").entrance, "help")

        assertEquals(
            "helper/1 line 4 STOP",
            ExpanderSourceRows.renderVisible(read { ExpanderSource.visible(position) }.filter { it.lookupName == "helper" }, marked = true),
        )
    }

    /** Completion's copy of the file is no file of the project's, and its original's last complete run answers it. */
    fun testACompletionCopyReadsItsOriginalsLastCompleteRun() {
        val calls = raised(CALLS, "Fx.Calls")
        val copy = copyOf(calls, CALLS.typed().replace("  def helper(", "  # moved\n  def helper("))

        assertEquals("helper/1 OWN VALID line 5 STOP", found(copy, use(copy, "do: helper(1)", "helper(1)")))
    }

    fun testCodeAQuoteReturnsReachesTheModuleItIsInjectedInto() {
        val (quoting, injected) = quoted()

        assertEquals("helper/0 OWN VALID line 5 STOP", found(injected, use(quoting, "do: helper()", "helper()")))
    }

    fun testACompletionInAQuoteOffersTheDefinitionsOfTheModuleItIsInjectedInto() {
        val (quoting, injected) = quoted()
        val position = CompletionPosition.OfCall(use(quoting, "do: helper()", "helper()").entrance, "help")

        assertEquals(
            listOf("helper/0 true STOP"),
            read { ExpanderSource.visible(position) }
                .filter { it.lookupName == "helper" }
                .map { "${it.lookupName}/${arity(it.declaration!!.arity)} ${it.element.containingFile == injected} ${it.uncertain}" },
        )
    }

    fun testTheNameADelegationWritesAfterTheRaiseIsTheLastCompleteRuns() {
        val delegating = raised("defmodule Fx.Delegating do\n«  1.f()\n»  defdelegate keys(m), to: Map\nend\n", "Fx.Delegating")
        val written = "defdelegate keys(m), to: Map"

        assertEquals(
            listOf("keys STOP"),
            read { ExpanderSource.writtenNames(ExpanderSourceRows.call(delegating, written, written)).map { "${it.element.text} ${it.uncertain}" } },
        )
    }

    fun testASpecAfterTheRaiseReachesItsDefinition() {
        val specified = raised(
            "defmodule Fx.Specified do\n«  1.f()\n»  @spec init(term) :: term\n  def init(arg), do: arg\nend\n",
            "Fx.Specified",
        )
        val use = read {
            val attribute = PsiTreeUtil.findChildrenOfType(specified, AtUnqualifiedNoParenthesesCall::class.java).single()

            Use.specification(PsiTreeUtil.findChildrenOfType(attribute, Call::class.java).first { it.text == "init(term)" }, attribute)!!
        }

        assertEquals("init/1 OWN VALID line 4 STOP", found(specified, use))
    }

    fun testADefinitionHeadAfterTheRaiseOffersTheModulesDefinitions() {
        val server = raised(SERVER.replace("\nend\n", "\n«  def han\n»end\n"), "Fx.Server")
        val position = CompletionPosition.DefinitionHead(ExpanderSourceRows.call(server, "def han\n", "def han"))

        assertEquals(
            listOf("handle_call false STOP", "handle_cast true STOP", "handle_info true STOP"),
            read { ExpanderSource.visible(position) }
                .filter { it.lookupName.startsWith("han") }
                .map { "${it.lookupName} ${it.element.containingFile != server} ${it.uncertain}" }
                .sorted(),
        )
    }

    /** A dependency's file is compiled once, so nothing is kept for one while it is edited. */
    fun testAFileOutsideTheProjectsContentKeepsNothing() {
        val directory = createTempDir("dependency")
        FileUtil.writeToFile(File(directory, TARGET), SERVER.original())
        val root = writtenFolder(directory)
        BeamLibraryFixture.addLibrary(project, module, "dependency", emptyList(), listOf(root))
        val asker = write(ASKER to asker("Fx.Server", "terminate/2")).getValue(ASKER)
        val server = PsiManager.getInstance(project).findFile(root.findChild(TARGET)!!) as ElixirFile
        files[TARGET] = server
        run(server)
        raise(SERVER)

        assertEquals("", ExpanderSourceRows.candidates(asker, "Fx.Server.terminate(0, 0)"))
    }

    /** A file whose `quote` calls `helper/0`, and the file of the module it is injected into, compiled and then edited to raise. */
    private fun quoted(): Pair<ElixirFile, ElixirFile> {
        val injected = "defmodule Fx.Injected do\n  use Fx.Quoting\n«$RAISES_AS_IT_RUNS»  def go, do: helper()\n  def helper, do: 1\nend\n"
        val files = write(
            TARGET to injected,
            "quoting.ex" to "defmodule Fx.Quoting do\n  defmacro __using__(_) do\n    quote do\n      def run, do: helper()\n    end\n  end\nend\n",
        )
        run(files.getValue(TARGET))
        raise(injected)

        return files.getValue("quoting.ex") to files.getValue(TARGET)
    }

    /**
     * What another file reaches of `Fx.Edited`'s [heads], compiled with the body [before] and then edited to raise at its
     * start with the body [after].
     */
    private fun edited(before: String, after: String, vararg heads: String): String = editedAfter("", "", before, after, *heads)

    /**
     * What another file reaches of `Fx.Edited`'s [heads], compiled with the body [before] and then edited to the body
     * [after], which raises.
     */
    private fun editedToRaise(before: String, after: String, vararg heads: String): String {
        val head = "defmodule Fx.Edited do\n  require Fx.Defines\n"
        val file = write(TARGET to "$head${before}end\n", "defines.ex" to DEFINES, ASKER to asker("Fx.Edited", *heads)).getValue(TARGET)
        run(file)
        edit(TARGET, "$head${after}end\n")

        return remote(file, "Fx.Edited", *heads)
    }

    /** [edited], where [above] is written before the module as it compiles, and [aboveAfter] once it is edited. */
    private fun editedAfter(above: String, aboveAfter: String, before: String, after: String, vararg heads: String): String {
        val file = write(
            TARGET to "${above}defmodule Fx.Edited do\n${before}end\n",
            "defines.ex" to DEFINES,
            ASKER to asker("Fx.Edited", *heads),
        ).getValue(TARGET)
        run(file)
        edit(TARGET, "${aboveAfter}defmodule Fx.Edited do\n  1.f()\n${after}end\n")

        return remote(file, "Fx.Edited", *heads)
    }

    /**
     * The docs recorded for the `one/0` that a macro injects into `Fx.Edited`, compiled with the body [before] and then
     * edited to [after].
     */
    private fun docs(after: String, before: String = "  @doc \"old\"\n  Fx.Defines.one()\n"): List<String?> {
        val head = "defmodule Fx.Edited do\n  require Fx.Defines\n"
        val file = write(
            TARGET to "$head${before}end\n",
            "defines.ex" to DEFINES,
            ASKER to asker("Fx.Edited", "one/0"),
        ).getValue(TARGET)
        run(file)
        edit(TARGET, "$head${after}end\n")

        return docsReached("Fx.Edited.one()")
    }

    /** The docs recorded for each definition the [call] in the asking file reaches. */
    private fun docsReached(call: String): List<String?> {
        val use = use(files.getValue(ASKER), call, call)

        return read { ExpanderSource.candidates(use, false).map { (it.recordedDoc as? RecordedDoc.Text)?.markdown } }
    }

    /** The [rows] an expansion gives, without the name index's. */
    private fun held(rows: String): String = rows.lines().filterNot { it.endsWith(" INDEX") }.joinToString("\n")

    /**
     * What another file reaches of the `ran/0` that `Fx.Before`'s callback injects into `Fx.Compiled`, compiled with the
     * body [before] and then edited to raise at its start with the body [after].
     */
    private fun beforeCompiled(after: String, before: String = "  use Fx.Before, a: 1\n  def own(a), do: a\n"): String {
        val callback = "defmodule Fx.Before do\n  defmacro __using__(_) do\n    quote do\n      @before_compile Fx.Before\n    end\n  end\n\n" +
            "  defmacro __before_compile__(_) do\n    quote do\n      def ran, do: 1\n    end\n  end\nend\n"
        val file = write(
            TARGET to "defmodule Fx.Compiled do\n${before}end\n",
            "before.ex" to callback,
            ASKER to asker("Fx.Compiled", "ran/0"),
        ).getValue(TARGET)
        run(file)
        assertEquals("ran/0 USE VALID via line 1 null", remote(file, "Fx.Compiled", "ran/0"))
        edit(TARGET, "defmodule Fx.Compiled do\n  1.f()\n${after}end\n")

        return remote(file, "Fx.Compiled", "ran/0")
    }

    /**
     * What another file, and then the module itself, reach of the `input/1` that `Fx.Overrides`'s callback overrides in
     * `Fx.Overridden`, compiled with the body [OVERRIDDEN] and then edited to raise at its start with the body [after].
     */
    private fun overridden(after: String): String {
        val file = overriddenAfter(after)

        return listOf(remote(file, "Fx.Overridden", "input/1"), own(file, "Fx.Overridden", "input/1")).filter(String::isNotEmpty).joinToString("\n")
    }

    /** The file of `Fx.Overridden`, compiled with the body [OVERRIDDEN] and then edited to raise with the body [after]. */
    private fun overriddenAfter(after: String): ElixirFile {
        // Moves the module down, as an edit does, so that no answer is the older text's line.
        val above = "# 1\n# 2\n# 3\n# 4\n# 5\n"
        val callback = "defmodule Fx.Overrides do\n  defmacro __using__(_), do: quote(do: @before_compile(Fx.Overrides))\n\n" +
            "  defmacro __before_compile__(_) do\n    quote do\n      defoverridable input: 1\n      def input(assigns), do: super(assigns)\n" +
            "    end\n  end\nend\n"
        val file = write(
            TARGET to "defmodule Fx.Overridden do\n${OVERRIDDEN}end\n",
            "overrides.ex" to callback,
            ASKER to asker("Fx.Overridden", "input/1"),
        ).getValue(TARGET)
        run(file)
        edit(TARGET, "${above}defmodule Fx.Overridden do\n  1.f()\n${after}end\n")

        return file
    }

    /**
     * What another file, and then the module itself, open for `Fx.Redefined`'s [heads], compiled with [body] and then edited
     * to [raise] at its start with the body [after]: the text at each.
     */
    private fun redefined(body: String, vararg heads: String, raise: String = "  1.f()\n", after: String = body): List<String> {
        val file = write(
            TARGET to "defmodule Fx.Redefined do\n${body}end\n",
            "redefining.ex" to REDEFINING,
            "wrap.ex" to PHOENIX_SHAPED_DEF,
            "mix.exs" to MIX_EXS, // before 1.14.4 a kept quote's file is relative to it
            ASKER to asker("Fx.Redefined", *heads),
        ).getValue(TARGET)
        run(file)
        edit(TARGET, "# moved\ndefmodule Fx.Redefined do\n$raise${after}end\n")
        val modular = modulars(file, "defmodule Fx.Redefined do").single()

        fun opened(use: (String, Int) -> Use): List<String> = heads.flatMap { head ->
            val (name, arity) = head.split('/')

            read {
                ExpanderSource.candidates(use(name, arity.toInt()), false).filterNot { it.uncertain == Uncertain.INDEX }
                    .map { found -> (found.via.firstOrNull { it.containingFile == file } ?: found.element).text }
            }
        }

        val asker = files.getValue(ASKER)

        return opened { name, arity -> call("Fx.Redefined", "$name/$arity").let { use(asker, it, it) } } +
            opened { name, arity -> Use.link(modular, modular, name, arity) }
    }

    /** [text] in a file of the project, its module compiled and then edited to raise, beside a file calling [module]'s [heads]. */
    private fun raised(text: String, module: String, vararg heads: String): ElixirFile {
        val file = write(TARGET to text, "declines.ex" to DECLINING, ASKER to asker(module, *heads)).getValue(TARGET)
        run(file)
        raise(text)

        return file
    }

    private fun raise(text: String) = edit(TARGET, text.typed())

    /** [file]'s expansion, as a feature reading it leaves it held. */
    private fun run(file: ElixirFile) {
        val inputs = inputs(file)
        val expansion = read { ProjectModules.getInstance(project).expansion(file, inputs) }

        assertTrue("the file compiles before the edit", !expansion.endsRun || file.text.contains("1.f()"))
    }

    private fun inputs(file: ElixirFile): ProjectModules.Inputs =
        read { (SdkInputs.getInstance(project).inputsFor(file) as SdkInputs.Answer.Ready).inputs }

    /** How [module]'s current run in [file] ended. */
    private fun ended(file: ElixirFile, module: String): String {
        val inputs = inputs(file)
        val expansion = read { ProjectModules.getInstance(project).expansion(file, inputs) }

        return when (val ended = ProjectModules.results(expansion).single { it.module == "Elixir.$module" }.ended) {
            is ExpansionResult.Ended.Stopped -> if (ended.mayRaise) "Stopped(mayRaise)" else "Stopped"
            else -> ended::class.simpleName!!
        }
    }

    /** What [ASKER]'s calls of [module]'s [heads] reach, one per line. */
    private fun remote(target: ElixirFile, module: String, vararg heads: String): String =
        heads.map { head -> call(module, head).let { call -> found(target, use(files.getValue(ASKER), call, call)) } }
            .filter(String::isNotEmpty)
            .joinToString("\n")

    /** What links to [heads] written in [module], in [file], reach, one per line. */
    private fun own(file: ElixirFile, module: String, vararg heads: String): String {
        val modular = modulars(file, "defmodule $module do").single()

        return heads.map { head ->
            val (name, arity) = head.split('/')

            found(file, read { Use.link(modular, modular, name, arity.toInt()) })
        }.filter(String::isNotEmpty).joinToString("\n")
    }

    /** The types `Fx.Types`, written in [file], holds, each with its line in [file], one per line. */
    private fun types(file: ElixirFile): String {
        val inputs = inputs(file)

        return read {
            val located = ProjectModules.getInstance(project).locate(file, "Elixir.Fx.Types", inputs) as ProjectModules.Located.Source

            located.result!!.attributes.types.sortedBy { it.nameArity.name }.joinToString("\n") {
                val line = file.text.substring(0, it.at.meta.origin.startOffset).count { char -> char == '\n' } + 1

                "${it.nameArity.name}/${it.nameArity.arity} line $line"
            }
        }
    }

    /** The heads of `f` that [module]'s own run in [file] replaced. */
    private fun replaced(file: ElixirFile, module: String): String {
        val modular = modulars(file, "defmodule $module do").single()

        return read { render(file, ExpanderSource.replaced(modular, null, "f") ?: error("no answer")) }
    }

    private fun found(target: PsiFile, use: Use): String = read { render(target, ExpanderSource.candidates(use, false)) }

    /**
     * [found] as `<name>/<arity> <reach> <applicability> <place> <mark>`, where the place is a line of [target], `via` the
     * line of the call there that brings it in where it is declared elsewhere.
     */
    private fun render(target: PsiFile, found: List<Found>): String =
        found.joinToString("\n") {
            val declaration = it.candidate.declaration
            val via = it.via.firstOrNull { call -> it.candidate.reach.name == "USE" && call.containingFile == target }
            val place = when {
                via != null -> "via line ${lineOf(via)}"
                it.element.containingFile == target -> "line ${lineOf(it.element)}"
                else -> "elsewhere"
            }

            "${declaration.name}/${arity(declaration.arity)} ${it.candidate.reach} ${it.candidate.applicability} $place ${it.uncertain}"
        }

    private fun asker(module: String, vararg heads: String): String =
        heads.withIndex().joinToString("", "defmodule Fx.Asker do\n", "end\n") { (i, head) -> "  def c$i, do: ${call(module, head)}\n" }

    private fun call(module: String, head: String): String {
        val (name, arity) = head.split('/')

        return "$module.$name(${List(arity.toInt()) { "0" }.joinToString()})"
    }

    /**
     * `lib/<name>` holding each of [texts] before its edit, in one source root of the test's module, indexed once, in place
     * of the files written before.
     */
    private fun write(vararg texts: Pair<String, String>): Map<String, ElixirFile> {
        if (files.isNotEmpty()) WriteAction.runAndWait<Throwable> { files.values.forEach { it.virtualFile.delete(this) } }
        files.clear()
        val directory = createTempDir("source")
        for ((name, text) in texts) FileUtil.writeToFile(File(directory, "lib/$name"), text.original())
        val root = rooted(directory)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        for ((name) in texts) files[name] = psi(root, "lib/$name") as ElixirFile

        return files
    }

    private fun edit(name: String, text: String) = edit(project, files.getValue(name), text)

    /** A copy of [original] holding [text], as completion makes of the file being edited. */
    private fun copyOf(original: PsiFile, text: String): PsiFile =
        read {
            PsiFileFactory.getInstance(project)
                .createFileFromText(original.name, original.language, text, false, false)
                .also { (it as PsiFileImpl).originalFile = original }
        }

    private companion object {
        const val TARGET = "target.ex"
        const val ASKER = "asker.ex"
        const val GUARDS_BEAM = "testData/org/elixir_lang/beam/compiled_guard/ebin/Elixir.Guards.beam"
        const val SERVER = "defmodule Fx.Server do\n«  1.f()\n»  use GenServer\n  def init(arg), do: {:ok, arg}\n" +
            "  def handle_call(:ping, _from, state), do: {:reply, :pong, state}\nend\n"
        val SERVER_HEADS =
            arrayOf("init/1", "handle_call/3", "child_spec/1", "code_change/3", "handle_cast/2", "handle_info/2", "terminate/2")
        const val LATER = "defmodule Fx.First do\n«  1.f()\n»  def first(a), do: a\nend\n\ndefmodule Fx.Later do\n  def later(a), do: a\nend\n"
        const val CALLS = "defmodule Fx.Calls do\n«  1.f()\n»  def go, do: helper(1)\n  def helper(a), do: a\nend\n"
        /** `m/0` runs code the expander doesn't follow, so a module body that calls it stops there. */
        const val DECLINING = "defmodule Fx.Declines do\n  defmacro m, do: (:erlang.send(:erlang.self(), :decline); " +
            "receive(do: (:decline -> :ok; x -> x), after: (0 -> :ok)))\nend\n"
        /** Raises as the body runs, where `1.f()` raises as Elixir expands it, before any of its definitions is stored. */
        const val RAISES_AS_IT_RUNS = "  defoverridable nope: 0\n"
        const val COMPUTED = "  for n <- [:q, :r], do: def(unquote(n)(), do: 1)\n"
        const val OVERRIDDEN = "  use Fx.Overrides\n  _ = :above\n  @doc \"old\"\n  def input(assigns), do: assigns\n"
        const val DEFINES = "defmodule Fx.Defines do\n  defmacro one, do: quote(do: def(one, do: 1))\n" +
            "  defmacro documented, do: quote(do: (@doc \"own\"; def(one, do: 1)))\n" +
            "  defmacro documented(text), do: quote(do: (@doc unquote(text); def(one, do: 1)))\n" +
            "  defmacro documented(name, do: text), do: quote(do: (@doc unquote(text); def(unquote(name)(), do: 1)))\n" +
            "  defmacro document(text), do: quote(do: @doc unquote(text))\n" +
            "  defmacro named(name), do: quote(bind_quoted: [name: name], do: def(unquote(name)(), do: 1))\n" +
            "  defmacro named(name, do: value), do: quote(do: def(unquote(name)(), do: unquote(value)))\n" +
            "  defmacro each(do: name), do: quote(do: def(unquote(name)(), do: 1))\n" +
            "  defmacro override, do: quote(do: (defoverridable(one: 0); def(one, do: 1)))\n" +
            "  defmacro all, do: quote(do: Module.get_attribute(__MODULE__, :names))\n" +
            "  defmacro add_names(names), do: quote(do: unquote(names) ++ Module.get_attribute(__MODULE__, :names))\n" +
            "  defmacro fields(names), do: quote(do: @fields unquote(names))\n" +
            "  defmacro names(names), do: quote(do: @names unquote(names))\n" +
            "  defmacro struct, do: quote(do: defstruct(Module.get_attribute(__MODULE__, :fields)))\nend\n"
        const val TYPING = "defmodule Fx.Typing do\n  defmacro typed(_, do: _), do: quote(do: (@type t() :: term; @type __struct__() :: term))\nend\n"
        const val DIRECT = "  @before_compile Fx.Before\n  def own(a), do: a\n"
        /** Macros that define a function again with `super`, in the shapes of Phoenix's components and `Plug.ErrorHandler`. */
        val REDEFINING = """
            defmodule Fx.Component do
              defmacro __using__(_) do
                quote do
                  use Wrap
                  @before_compile Fx.Component
                end
              end

              defmacro __before_compile__(_env) do
                def_body = quote(do: (case :ok do :ok -> super(assigns) end))

                quote do
                  defoverridable [{:input, 1}]

                  Kernel.unquote(:def)(unquote(:input)(assigns)) do
                    unquote(def_body)
                  end
                end
              end
            end

            defmodule Fx.ErrorHandler do
              defmacro __using__(_) do
                quote do
                  @before_compile Fx.ErrorHandler
                end
              end

              defmacro __before_compile__(_env) do
                quote location: :keep do
                  defoverridable call: 2

                  def call(conn, opts) do
                    try do
                      super(conn, opts)
                    rescue
                      e -> reraise e, __STACKTRACE__
                    end
                  end
                end
              end
            end

            defmodule Fx.Redefines do
              defmacro input(n) do
                quote do
                  defoverridable input: 1
                  def input(given), do: {unquote(n), super(given)}
                end
              end
            end
        """.trimIndent() + "\n"
        val INSERTED = Regex("«([^»]*)»")

        fun String.original(): String = replace(INSERTED, "")
        fun String.typed(): String = replace(INSERTED) { it.groupValues[1] }
    }
}
