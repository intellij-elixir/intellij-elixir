package org.elixir_lang.expander

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.beam.BeamBytes
import org.elixir_lang.code_insight.Signature
import org.elixir_lang.code_insight.signatures
import org.elixir_lang.declaration.Answer
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.documentation.MarkdownFlavourDescriptor
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.EXPANDER_FEATURES
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.preferred
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.expander.ExpanderSourceRows.absence
import org.elixir_lang.expander.ExpanderSourceRows.arity
import org.elixir_lang.expander.ExpanderSourceRows.callbacks
import org.elixir_lang.expander.ExpanderSourceRows.modulars
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.render
import org.elixir_lang.expander.ExpanderSourceRows.renderVisible
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.expander.ExpanderSourceRows.use
import org.elixir_lang.expander.ExpanderSourceRows.withBeamLibrary
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFMODULE_FAST_PATH
import org.elixir_lang.language_level.ElixirLanguageFeature.FUNCTION_ERRORS_CONTINUE
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_OPTION_MISTAKES_WARN
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.WalkTestSupport
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource
import java.io.File

/** What [ExpanderSource] answers a use with, in a project whose module has the leg's SDK. */
class ExpanderSourceHeavyTest : HeavyTestCase() {
    override fun setUp() {
        super.setUp()
        LegSdk.setUp(module, testRootDisposable)
    }

    override fun tearDown() {
        try {
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    fun testVia() {
        val file = file(
            """
            defmodule Target do
              def f(x), do: x
            end

            defmodule Viaing do
              import Target
              def g, do: f(1)
              defdelegate h(x), to: Target, as: :f
            end
            """
        )

        assertEquals("Target.f/1 IMPORT VALID via [import Target] line 2", candidates(file, "do: f(1)", "f(1)"))
        assertEquals(
            "Kernel.defdelegate/2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "defdelegate h(x)", "defdelegate h(x), to: Target, as: :f"),
        )
    }

    /** A library outside the project's content holding a copy of an SDK module is no reason to stop at the macro. */
    fun testAStaleLibraryBesideTheSdkLeavesAKernelMacrosAnswer() {
        val file = file(
            """
            defmodule Asker do
              def f, do: Kernel.if(true, do: 1)
            end
            """
        )
        val call = "Kernel.if(true, do: 1)"
        val before = candidates(file, call, call)
        assertTrue("a remote Kernel macro has candidates:\n$before", before.isNotEmpty())

        val directory = createTempDir("stale_ebin")
        File(LegManifest.ebin(), "Elixir.Kernel.beam").copyTo(File(directory, "Elixir.Kernel.beam"))
        WalkTestSupport.addLibrary(project, module, testRootDisposable, "stale", directory)

        assertEquals(before, candidates(file, call, call))
    }

    fun testDelegationTargetReaches() {
        val file = file(
            """
            defmodule D do
              defdelegate keys(m), to: Map
              def own(m), do: D.keys(m)
            end

            defmodule User do
              import D
              def go(m), do: keys(m)
            end
            """
        )

        assertEquals(
            """
            D.keys/1 OWN VALID via [] line 2
            Map.keys/1 DELEGATION_TARGET VALID via [defdelegate keys(m), to: Map]
            """.trimIndent(),
            candidates(file, "D.keys(m)", "D.keys(m)"),
        )
        assertEquals(
            """
            D.keys/1 IMPORT VALID via [import D] line 2
            Map.keys/1 UNHELD_DELEGATION_TARGET VALID via [import D | defdelegate keys(m), to: Map]
            """.trimIndent(),
            candidates(file, "do: keys(m)", "keys(m)"),
        )
    }

    /** The delegating module calls a delegation's target, so a caller's missing `require` leaves the target callable. */
    fun testADelegationsMacroTargetIsRequiredWhereTheDelegatingModuleRequiresIt() {
        val file = file(
            """
            defmodule Mod do
              defmacro mac(x), do: x
            end

            defmodule D do
              require Mod
              defdelegate f(x), to: Mod, as: :mac
            end

            defmodule User do
              def go, do: D.f(1)
            end
            """
        )

        assertEquals(
            "Mod.mac/1 DELEGATION_TARGET VALID via [defdelegate f(x), to: Mod, as: :mac] line 2",
            candidates(file, "D.f(1)", "D.f(1)").lines().single { it.startsWith("Mod.mac/1") },
        )
    }

    /** A definition in the `rescue` body a module body's `try` runs is imported, as Elixir defines it. */
    fun testAnImportFindsADefinitionInTheRescueBodyThatRan() {
        val file = file(
            """
            defmodule Rescued do
              try do
                raise "m"
              rescue
                _ -> def f, do: 1
              end
            end

            defmodule Importer do
              import Rescued
              def g, do: f()
            end
            """
        )

        assertEquals("Rescued.f/0 IMPORT VALID via [import Rescued] line 5", candidates(file, "do: f()", "f()"))
    }

    /** A `defdelegate` in the `catch` body a module body's `try` runs reaches its target, as Elixir defines it. */
    fun testADelegationInTheCatchBodyThatRanReachesItsTarget() {
        val file = file(
            """
            defmodule Caught do
              try do
                throw :m
              catch
                _ -> defdelegate keys(m), to: Map
              end

              def own(m), do: Caught.keys(m)
            end
            """
        )

        assertEquals(
            """
            Caught.keys/1 OWN VALID via [] line 5
            Map.keys/1 DELEGATION_TARGET VALID via [defdelegate keys(m), to: Map]
            """.trimIndent(),
            candidates(file, "Caught.keys(m)", "Caught.keys(m)"),
        )
    }

    /** A call to a definition in the `after` body a module body's `receive` runs finds it with nothing missing. */
    fun testACallToADefinitionInTheAfterBodyThatRanIsCertain() {
        val file = file(
            """
            defmodule Received do
              receive do
                :never -> nil
              after
                0 -> def r, do: 1
              end

              def local, do: r()
            end

            defmodule Caller do
              def remote, do: Received.r()
            end
            """
        )

        assertEquals("Received.r/0 OWN VALID via [] line 5", candidates(file, "local, do: r()", "r()"))
        assertEquals("Received.r/0 OWN VALID via [] line 5", candidates(file, "Received.r()", "Received.r()"))
        assertEquals(
            "local certain\nremote certain",
            "local ${absence(file, "local, do: r()", "r()")}\nremote ${absence(file, "Received.r()", "Received.r()")}",
        )
    }

    /**
     * An `import` that narrows a `defdelegate` head leaves the head whole, as the walk does, calling its target at the
     * head's largest arity.
     */
    fun testANarrowedDelegationReachesItsTargetAtTheHeadsArity() {
        val file = file(
            """
            defmodule T do
              def f(a, b), do: {a, b}
            end

            defmodule D do
              defdelegate f(a, b \\ 1), to: T
            end

            defmodule U do
              import D, only: [f: 1]
              def go, do: f(1)
            end
            """
        )

        assertEquals(
            """
            D.f/1..2 IMPORT VALID via [import D, only: [f: 1]] line 6
            T.f/2 UNHELD_DELEGATION_TARGET VALID via [import D, only: [f: 1] | defdelegate f(a, b \\ 1), to: T] line 2
            """.trimIndent(),
            candidates(file, "do: f(1)", "f(1)"),
        )
    }

    /** A delegation the use's arity doesn't fit is still followed, and its targets don't fit either. */
    fun testAnUnfitDelegationIsFollowed() {
        val file = file(
            """
            defmodule D do
              defdelegate keys(m), to: Map
            end

            defmodule C do
              def go, do: D.keys(1, 2)
            end
            """
        )

        assertEquals(
            """
            D.keys/1 OWN WRONG_ARITY via [] line 2
            Map.keys/1 DELEGATION_TARGET WRONG_ARITY via [defdelegate keys(m), to: Map]
            """.trimIndent(),
            candidates(file, "D.keys(1, 2)", "D.keys(1, 2)"),
        )
    }

    /** An `import` that admits arities apart gives the head once, as the walk does. */
    fun testAnImportOfAritiesApartGivesTheHeadOnce() {
        val file = file(
            """
            defmodule Pad do
              def pad(a, b \\ 1, c \\ 2), do: {a, b, c}
            end

            defmodule Padder do
              import Pad, only: [pad: 1, pad: 3]
              def go, do: pad(1)
            end
            """
        )

        assertEquals(
            """
            Pad.pad/1..3 IMPORT VALID via [import Pad, only: [pad: 1, pad: 3]] line 2
            """.trimIndent(),
            candidates(file, "do: pad(1)", "pad(1)"),
        )
    }

    /**
     * A delegation imported at arities apart is one head, followed once, and its target goes with that head at each
     * arity the import admits.
     */
    fun testADelegationImportedAtAritiesApartReachesItsTargetOnce() {
        val file = file(
            """
            defmodule T do
              def pad(a, b, c), do: {a, b, c}
            end

            defmodule D do
              defdelegate pad(a, b \\ 1, c \\ 2), to: T
            end

            defmodule P do
              import D, only: [pad: 1, pad: 3]
              def go, do: pad(1)
              def go3, do: pad(1, 2, 3)
            end
            """
        )

        val padded = """
            D.pad/1..3 IMPORT VALID via [import D, only: [pad: 1, pad: 3]] line 6
              T.pad/3 UNHELD_DELEGATION_TARGET VALID via [import D, only: [pad: 1, pad: 3] | defdelegate pad(a, b \\ 1, c \\ 2), to: T] line 2
            """.trimIndent()

        assertEquals(
            listOf(padded, padded),
            listOf(use(file, "do: pad(1)", "pad(1)"), use(file, "pad(1, 2, 3)", "pad(1, 2, 3)")).map { use ->
                renderPreferred(read { preferred(use, ExpanderSource.candidates(use, false), false) })
            },
        )
    }

    /** Each head of a delegation list goes with the targets its own lookup reached, so `f(1, 2)` keeps `T.f/2`. */
    fun testEachHeadOfADelegationListIsPairedWithItsOwnTarget() {
        val file = file(
            """
            defmodule T do
              def f(x), do: x
              def f(x, y), do: {x, y}
            end

            defmodule D do
              defdelegate [f(x), f(x, y)], to: T
            end

            defmodule P do
              import D
              def go, do: f(1, 2)
            end
            """
        )
        val use = use(file, "f(1, 2)", "f(1, 2)")
        val found = read { ExpanderSource.candidates(use, false) }

        assertEquals(
            """
            D.f/2 IMPORT VALID via [import D] line 7
              T.f/2 UNHELD_DELEGATION_TARGET VALID via [import D | defdelegate [f(x), f(x, y)], to: T] line 3
            """.trimIndent(),
            renderPreferred(read { preferred(use, found, false) }),
        )
        assertEquals(
            listOf("D.f/1 -> [T.f/1, T.f/2]", "D.f/2 -> [T.f/1, T.f/2]"),
            read { preferred(use, found, true) }.map { preferred ->
                "${name(preferred.found)} -> ${preferred.delegatedTo.map(::name)}"
            },
        )
    }

    /** Each head of a delegation list has its own parameters. */
    fun testEachHeadOfADelegationListHasItsOwnSignature() {
        val file = file(
            """
            defmodule T do
              def f(x), do: x
              def f(x, y), do: {x, y}
            end

            defmodule D do
              defdelegate [f(x), f(x, y)], to: T
            end

            defmodule P do
              import D
              def go, do: f(1, 2)
            end
            """
        )
        val use = use(file, "f(1, 2)", "f(1, 2)")

        assertEquals(
            listOf("D.f/1 [x]", "D.f/2 [x, y]"),
            read {
                ExpanderSource.candidates(use, false)
                    .filter { it.declaringModuleName() == "D" }
                    .map { "${name(it)} ${Signature.of(it)?.parameters}" }
            },
        )
    }

    /** A target at another arity than its head's goes with that head, though its admitted targets leave it out. */
    fun testATargetAtAnotherArityGoesWithItsHead() {
        val file = file(
            """
            defmodule T do
              def f(x), do: x
              def f(x, y), do: {x, y}
            end

            defmodule D do
              defdelegate f(x), to: T
            end

            defmodule P do
              def go, do: D.f(1)
            end
            """
        )
        val use = use(file, "D.f(1)", "D.f(1)")

        assertEquals(
            listOf("D.f/1 -> [T.f/1, T.f/2]"),
            read { preferred(use, ExpanderSource.candidates(use, false), true) }.map { preferred ->
                "${name(preferred.found)} -> ${preferred.delegatedTo.map(::name)}"
            },
        )
    }

    fun testEachArityOfAnImportedDelegationListReachesItsOwnTarget() {
        val file = file(
            """
            defmodule T do
              def f(x), do: x
              def f(x, y), do: {x, y}
            end

            defmodule D do
              defdelegate [f(x), f(x, y)], to: T
            end

            defmodule P do
              import D
              def go, do: f(1, 2)
            end
            """
        )

        assertEquals(
            """
            D.f/1 IMPORT WRONG_ARITY via [import D] line 7
            T.f/1 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import D | defdelegate [f(x), f(x, y)], to: T] line 2
            T.f/2 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import D | defdelegate [f(x), f(x, y)], to: T] line 3
            D.f/2 IMPORT VALID via [import D] line 7
            T.f/1 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import D | defdelegate [f(x), f(x, y)], to: T] line 2
            T.f/2 UNHELD_DELEGATION_TARGET VALID via [import D | defdelegate [f(x), f(x, y)], to: T] line 3
            """.trimIndent(),
            candidates(file, "f(1, 2)", "f(1, 2)"),
        )
    }

    /**
     * A module defined twice in one file is its last definition, as Elixir loads it, nested or not, and its own where a
     * use is.
     */
    fun testARedefinedModuleIsItsLastDefinition() {
        val file = file(
            """
            defmodule A do
              def old, do: :old
            end

            defmodule A do
              def new, do: :new
              def local, do: new()
            end

            defmodule B do
              defmodule Nested do
                def nested, do: :nested
              end
            end

            defmodule B.Nested do
              def top, do: :top
            end

            defmodule C do
              def go, do: A.new()
              def stale, do: A.old()
              def top, do: B.Nested.top()
              def nested, do: B.Nested.nested()
            end
            """
        )

        assertEquals(
            listOf(
                "A.new/0 OWN VALID via [] line 6",
                "",
                "A.new/0 OWN VALID via [] line 6",
                "B.Nested.top/0 OWN VALID via [] line 17",
                "",
            ),
            listOf(
                candidates(file, "A.new()", "A.new()"),
                candidates(file, "A.old()", "A.old()"),
                candidates(file, "do: new()", "new()"),
                candidates(file, "B.Nested.top()", "B.Nested.top()"),
                candidates(file, "B.Nested.nested()", "B.Nested.nested()"),
            ),
        )
    }

    /** `@before_compile` output is written in the module's body by no node of it. */
    fun testACallBeforeCompileInjectsIntoARedefinedModuleIsItsLastDefinitions() {
        val file = file(
            """
            defmodule Hook do
              defmacro __before_compile__(_) do
                quote do
                  def injected, do: local()
                end
              end
            end

            defmodule A do
              @before_compile Hook
              def local, do: :old
            end

            defmodule A do
              @before_compile Hook
              def local, do: :new
            end
            """
        )

        assertEquals("A.local/0 OWN VALID via [] line 16", candidates(file, "do: local()", "local()"))
    }

    /** The private definition `super` saves an overridden public one as stays private. */
    fun testASavedOverriddenDefinitionIsPrivate() {
        val file = file(
            """
            defmodule O do
              def f(x), do: x
              defoverridable f: 1
              def f(x), do: super(x)
            end

            defmodule Q do
              def go, do: O."f (overridable 1)"(1)
            end
            """
        )

        assertEquals(
            "O.f (overridable 1)/1 OWN PRIVATE via [] line 2",
            candidates(file, "O.\"f (overridable 1)\"(1)", "O.\"f (overridable 1)\"(1)"),
        )
    }

    /** Overriding a definition with defaults at its own arity leaves the arities its defaults added, as Elixir runs them. */
    fun testADefaultArityOutlivesAnOverrideOfItsDefinition() {
        val file = file(
            """
            defmodule Over do
              def f(x, y \\ 1), do: {x, y}
              defoverridable f: 2
              def f(x, y), do: {:new, x, y}
              def own, do: f(1)
            end

            defmodule OverUser do
              import Over, only: [f: 1]
              def imported, do: f(5)
              def remote, do: Over.f(6)
            end
            """
        )

        assertEquals(
            """
            Over.f/1 OWN VALID via [] line 2
            Over.f/2 OWN WRONG_ARITY via [] line 4
            """.trimIndent(),
            candidates(file, "do: f(1)", "f(1)"),
        )
        assertEquals("Over.f/1 IMPORT VALID via [import Over, only: [f: 1]] line 2", candidates(file, "do: f(5)", "f(5)"))
        assertEquals(
            """
            Over.f/1 OWN VALID via [] line 2
            Over.f/2 OWN WRONG_ARITY via [] line 4
            """.trimIndent(),
            candidates(file, "Over.f(6)", "Over.f(6)"),
        )
        assertEquals(
            """
            f/1 line 2
            f/2 line 4
            """.trimIndent(),
            renderVisible(visible(file, "do: f(1)", "f(1)").filter { it.lookupName == "f" }),
        )
    }

    /**
     * A module body that stops, raising or at what isn't ported, answers what it defined before the stop.
     */
    fun testAStoppedModuleBodyAnswersWhatItDefinedBeforeTheStop() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Stopped do
              require M
              def target(a), do: a
              def before_stop, do: target(2)
              M.m()
              def after_stop, do: target(3)
            end

            defmodule Raised do
              def target(a), do: a
              def before_error, do: target(0)
              1.f()
              def after_error, do: target(1)
            end
            """
        )
        // Elixir abandons a file at a module that raises, so each is last in its file.
        val tainted = file(
            """
            defmodule Tainted do
              def target(a), do: a
              def own, do: target(6)
              def g, do: __STACKTRACE__
            end
            """
        )
        val caller = file(
            """
            defmodule Caller do
              def stopped, do: Stopped.target(4)
              def raised, do: Raised.target(5)
              def tainted, do: Tainted.target(7)
            end
            """
        )

        // Raised follows Stopped in its file, where Elixir may have raised, so its own raise isn't certain. Its error is
        // computed from what is known, so either it or Stopped raised, and Elixir loaded no Raised.
        assertEquals(mapOf("M" to "Compiled", "Stopped" to "Stopped", "Raised" to "Stopped"), ended(file))
        // Before 1.15 the error in a function raises where it is.
        assertEquals(
            mapOf("Tainted" to if (FUNCTION_ERRORS_CONTINUE.isSufficient(legLevel())) "Tainted" else "Raised"),
            ended(tainted),
        )
        assertEquals(
            listOf(
                "Stopped.target/1 OWN VALID via [] line 7",
                listOf(
                    "Stopped.target/1 OWN VALID via [] line 7 OPAQUE",
                    "Mix.target/0 INDEXED WRONG_ARITY via [] INDEX",
                    "Mix.target/1 INDEXED VALID via [] INDEX",
                    "Raised.target/1 INDEXED VALID via [] line 14 INDEX",
                    "Tainted.target/1 INDEXED VALID via [] line 2 INDEX",
                ).joinToString("\n"),
                "Raised.target/1 OWN VALID via [] line 14",
                listOf(
                    "Raised.target/1 OWN VALID via [] line 14 STOP",
                    "Mix.target/0 INDEXED WRONG_ARITY via [] INDEX",
                    "Mix.target/1 INDEXED VALID via [] INDEX",
                    "Stopped.target/1 INDEXED VALID via [] line 7 INDEX",
                    "Tainted.target/1 INDEXED VALID via [] line 2 INDEX",
                ).joinToString("\n"),
                "Stopped.target/1 OWN VALID via [] line 7",
                // What Raised defines isn't known to its end.
                "Raised.target/1 INDEXED VALID via [] line 14 INDEX",
                "Tainted.target/1 OWN VALID via [] line 2",
                // Elixir loads no Tainted, but a caller waits on it compiling.
                "Tainted.target/1 OWN VALID via [] line 2 STOP",
            ),
            listOf(
                candidates(file, "target(2)", "target(2)"),
                candidates(file, "target(3)", "target(3)"),
                candidates(file, "target(0)", "target(0)"),
                candidates(file, "target(1)", "target(1)"),
                candidates(caller, "Stopped.target(4)", "Stopped.target(4)"),
                candidates(caller, "Raised.target(5)", "Raised.target(5)"),
                candidates(tainted, "target(6)", "target(6)"),
                candidates(caller, "Tainted.target(7)", "Tainted.target(7)"),
            ),
        )
    }

    /** A qualified `unquote` names no definition, so each of the module's is OPAQUE where the arity fits. */
    fun testAQualifiedUnquoteReachesEveryNameOpaquely() {
        val file = file(
            """
            defmodule Q do
              def f(a), do: a
              def g(a, b), do: {a, b}
            end

            defmodule Unquoter do
              defmacro go(name), do: quote(do: Q.unquote(name)(1))
            end
            """
        )

        assertEquals(
            """
            Q.f/1 OWN OPAQUE via [] line 2
            Q.g/2 OWN WRONG_ARITY via [] line 3
            """.trimIndent(),
            candidates(file, "Q.unquote(name)(1)", "Q.unquote(name)(1)"),
        )
    }

    /** A piped value is one more argument: `:x |> Left.unquote(name)(1)` calls with two. */
    fun testAPipedArgumentCountsInANamelessUsesArity() {
        val file = file(
            """
            defmodule A do
              def zero, do: 0
              def one(a), do: a
              def two(a, b), do: {a, b}
            end

            defmodule U do
              defmacro bare(name), do: quote(do: :x |> A.unquote(name))
              defmacro one(name), do: quote(do: :x |> A.unquote(name)(1))
            end
            """
        )

        assertEquals(
            listOf(
                "A.one/1 OWN OPAQUE via [] line 3\nA.two/2 OWN WRONG_ARITY via [] line 4\nA.zero/0 OWN WRONG_ARITY via [] line 2",
                "A.one/1 OWN WRONG_ARITY via [] line 3\nA.two/2 OWN OPAQUE via [] line 4\nA.zero/0 OWN WRONG_ARITY via [] line 2",
            ),
            listOf("bare" to "A.unquote(name)", "one" to "A.unquote(name)(1)").map { (macro, call) ->
                candidates(file, "defmacro $macro(", call).lines().filter { it.startsWith("A.") }.sorted().joinToString("\n")
            },
        )
    }

    /**
     * A `do` block is one more argument to the argument list it follows: `Left.unquote(name) do ... end` is a call to
     * `unquote/2`, which Elixir does not unquote, and `Left.unquote(name)(1) do ... end` calls with two.
     */
    fun testADoBlockCountsInTheArgumentListItFollows() {
        val file = file(
            """
            defmodule A do
              def zero, do: 0
              def one(a), do: a
              def two(a, b), do: {a, b}
            end

            defmodule U do
              defmacro bare(name) do
                quote do
                  A.unquote(name) do :ok end
                end
              end

              defmacro one(name) do
                quote do
                  A.unquote(name)(1) do :ok end
                end
              end
            end
            """
        )

        assertEquals(
            listOf(
                "",
                "A.one/1 OWN WRONG_ARITY via [] line 3\nA.two/2 OWN OPAQUE via [] line 4\nA.zero/0 OWN WRONG_ARITY via [] line 2",
            ),
            listOf("bare" to "A.unquote(name) do :ok end", "one" to "A.unquote(name)(1) do :ok end").map { (macro, call) ->
                candidates(file, "defmacro $macro(", call).lines().filter { it.startsWith("A.") }.sorted().joinToString("\n")
            },
        )
    }

    /** `Left.unquote(name)(args)` calls with `args`, so `unquote`'s own argument is not counted. */
    fun testANamelessUsesArityIsItsSecondArgumentList() {
        val file = file(
            """
            defmodule A do
              def zero, do: 0
              def one(a), do: a
              def two(a, b), do: {a, b}
            end

            defmodule U do
              defmacro bare(name), do: quote(do: A.unquote(name))
              defmacro empty(name), do: quote(do: A.unquote(name)())
              defmacro pair(name), do: quote(do: A.unquote(name)(1, 2))
            end
            """
        )

        assertEquals(
            listOf(
                "A.one/1 OWN WRONG_ARITY via [] line 3\nA.two/2 OWN WRONG_ARITY via [] line 4\nA.zero/0 OWN OPAQUE via [] line 2",
                "A.one/1 OWN WRONG_ARITY via [] line 3\nA.two/2 OWN WRONG_ARITY via [] line 4\nA.zero/0 OWN OPAQUE via [] line 2",
                "A.one/1 OWN WRONG_ARITY via [] line 3\nA.two/2 OWN OPAQUE via [] line 4\nA.zero/0 OWN WRONG_ARITY via [] line 2",
            ),
            listOf("bare" to "A.unquote(name)", "empty" to "A.unquote(name)()", "pair" to "A.unquote(name)(1, 2)").map { (macro, call) ->
                candidates(file, "defmacro $macro(", call).lines().filter { it.startsWith("A.") }.sorted().joinToString("\n")
            },
        )
    }

    /** Each `defdelegate` head a nameless use crosses must take the arity reaching it, and passes on its largest. */
    fun testANamelessUseFitsADelegationThroughTheHeadsCrossed() {
        val file = file(
            """
            defmodule T do
              def f(a, b), do: {a, b}
              def h(a, b \\ 1), do: {a, b}
            end

            defmodule D do
              defdelegate f(a, b \\ 1), to: T
              defdelegate one(a), to: T, as: :f
              defdelegate two(a, b), to: T, as: :h

              defmacro go(name), do: quote(do: D.unquote(name)(1))
            end

            defmodule C do
              defdelegate g(a), to: D, as: :f

              defmacro go(name), do: quote(do: C.unquote(name)(1))
            end
            """
        )

        assertEquals(
            listOf(
                """
                T.f/2 DELEGATION_TARGET OPAQUE via [defdelegate f(a, b \\ 1), to: T] line 2
                T.f/2 DELEGATION_TARGET WRONG_ARITY via [defdelegate one(a), to: T, as: :f] line 2
                T.h/1..2 DELEGATION_TARGET WRONG_ARITY via [defdelegate two(a, b), to: T, as: :h] line 3
                """.trimIndent(),
                """T.f/2 DELEGATION_TARGET OPAQUE via [defdelegate g(a), to: D, as: :f | defdelegate f(a, b \\ 1), to: T] line 2""",
            ),
            listOf("D.unquote(name)(1)", "C.unquote(name)(1)").map { call ->
                candidates(file, call, call).lines().filter { it.startsWith("T.") }.sorted().joinToString("\n")
            },
        )
    }

    /** Behind a delegation, an `import` that leaves out the arity the delegation calls leaves a nameless use's target a wrong arity. */
    fun testANamelessUseAnImportLeavesOutIsAWrongArityThroughADelegation() {
        val file = file(
            """
            defmodule T do
              def f(a, b \\ 0), do: {a, b}
            end

            defmodule M do
              import T, only: [f: 2]
            end

            defmodule D do
              defdelegate f(a), to: M

              defmacro go(name), do: quote(do: D.unquote(name)(1))
            end
            """
        )

        assertEquals(
            """T.f/1..2 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import T, only: [f: 2] | defdelegate f(a), to: M] line 2""",
            candidates(file, "D.unquote(name)(1)", "D.unquote(name)(1)").lines().filter { it.startsWith("T.") }.joinToString("\n"),
        )
    }

    /** The walk, which follows a nameless use's delegation as code is completed, answers it as a wrong arity too. */
    fun testTheWalkGivesANamelessUseAnImportLeavesOutAWrongArityThroughADelegation() {
        val file = file(
            """
            defmodule T do
              def f(a, b \\ 0), do: {a, b}
            end

            defmodule M do
              import T, only: [f: 2]
            end

            defmodule D do
              defdelegate f(a), to: M

              defmacro go(name), do: quote(do: D.unquote(name)(1))
            end
            """
        )

        assertEquals(
            """T.f/1..2 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import T, only: [f: 2] | defdelegate f(a), to: M] line 2""",
            candidates(file, "D.unquote(name)(1)", "D.unquote(name)(1)", source = LegacyWalkSource, incompleteCode = true)
                .lines().filter { it.startsWith("T.") }.joinToString("\n"),
        )
    }

    /** An `import` that leaves out the use's arity leaves the head, and what it delegates to, a wrong arity. */
    fun testANamedUseAnImportLeavesOutIsAWrongArityThroughADelegation() {
        val file = file(
            """
            defmodule T do
              def pair(a, b), do: {a, b}
            end

            defmodule D do
              defdelegate pair(a, b \\ 1), to: T
            end

            defmodule U do
              import D, only: [pair: 2]

              def uses, do: pair(1)
            end
            """
        )

        assertEquals(
            """
            D.pair/1..2 IMPORT WRONG_ARITY via [import D, only: [pair: 2]] line 6
            T.pair/2 UNHELD_DELEGATION_TARGET WRONG_ARITY via [import D, only: [pair: 2] | defdelegate pair(a, b \\ 1), to: T] line 2
            """.trimIndent(),
            candidates(file, "def uses", "pair(1)").lines().filter { it.startsWith("D.") || it.startsWith("T.") }.sorted().joinToString("\n"),
        )
    }

    fun testAnExplicitKernelImportIsAnImport() {
        val file = file(
            """
            defmodule K do
              import Kernel, except: [max: 2]
              def m, do: min(1, 2)
            end

            defprotocol Pr do
              @doc "a" <> "b"
              def f(x)
            end
            """
        )

        assertEquals(
            "Kernel.min/2 IMPORT VALID via [import Kernel, except: [max: 2]]",
            candidates(file, "min(1, 2)", "min(1, 2)"),
        )
        assertEquals("Kernel.<>/2 IMPLICIT_IMPORT VALID via []", candidates(file, "\"a\" <> \"b\"", "\"a\" <> \"b\""))
    }

    /** A module defining a function with the SDK's `EEx` is read, so each of its functions is imported. */
    fun testAnEexFunctionIsImported() {
        val file = file(
            """
            defmodule Views do
              require EEx
              def plain(x), do: x
              EEx.function_from_string(:def, :greet, "<%= name %>", [:name])
            end

            defmodule User do
              import Views
              def usage, do: {plain(1), greet("x")}
            end
            """
        )

        assertEquals("Views.plain/1 IMPORT VALID via [import Views] line 3", candidates(file, "def usage", "plain(1)"))
        val greet = read { ExpanderSource.candidates(use(file, "def usage", "greet(\"x\")"), false) }

        assertEquals("Views.greet/1 IMPORT VALID via [import Views]", render(greet).substringBefore(" line "))
    }

    /**
     * A function the SDK's `EEx` or `Mix.Generator` makes is declared at the call that makes it, with that call's form,
     * as the walk declares one, not at the clause of the macro that writes its `def`.
     */
    fun testALibraryMacrosFunctionIsDeclaredAtTheCallThatMakesIt() {
        val template = File(createTempDir("template"), "page.eex").apply { writeText("<%= a %>") }
        val templatePath = FileUtil.toSystemIndependentName(template.path)
        val file = file(
            """
            defmodule Templates do
              require EEx
              require Mix.Generator

              EEx.function_from_string(:def, :from_string, "<%= a %>", [:a])
              EEx.function_from_file(:def, :from_file, "$templatePath", [:a])
              Mix.Generator.embed_template(:page, "<%= @a %>")

              def calls(a), do: {from_string(a), from_file(a), page_template(a)}
            end

            defmodule Imported do
              import EEx

              function_from_string(:def, :imported, "<%= a %>", [:a])

              def calls(a), do: imported(a)
            end

            defmodule Caller do
              def calls(a), do: Templates.from_string(a)
            end
            """
        )

        assertEquals(
            listOf(
                "Templates.from_string/1 EEX_FUNCTION_FROM EEx.function_from_string(:def, :from_string, \"<%= a %>\", [:a])",
                "Templates.from_file/1 EEX_FUNCTION_FROM EEx.function_from_file(:def, :from_file, \"$templatePath\", [:a])",
                "Templates.page_template/1 GENERATOR_EMBED Mix.Generator.embed_template(:page, \"<%= @a %>\")",
                "Imported.imported/1 EEX_FUNCTION_FROM function_from_string(:def, :imported, \"<%= a %>\", [:a])",
                "Templates.from_string/1 EEX_FUNCTION_FROM EEx.function_from_string(:def, :from_string, \"<%= a %>\", [:a])",
            ),
            listOf(
                "{from_string(a), from_file(a), page_template(a)}" to "from_string(a)",
                "{from_string(a), from_file(a), page_template(a)}" to "from_file(a)",
                "{from_string(a), from_file(a), page_template(a)}" to "page_template(a)",
                "do: imported(a)" to "imported(a)",
                "Templates.from_string(a)" to "Templates.from_string(a)",
            ).flatMap { (context, call) -> declaredAt(file, context, call) },
        )
    }

    /**
     * A macro of the project's own named and called as `EEx`'s is not `EEx`'s: the function it writes is declared at its
     * `def`, not at the call.
     */
    fun testAMacroShapedLikeALibrarysIsNotTakenForIt() {
        val file = file(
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

              MyGen.function_from_string(:def, :mine, "x", [:a], [])

              def calls(a), do: mine(a)
            end
            """
        )

        assertEquals(
            listOf("Mine.mine/1 CLAUSE def unquote(name)(a), do: {unquote(kind), unquote(template), unquote(args), unquote(options), a}"),
            declaredAt(file, "do: mine(a)", "mine(a)"),
        )
    }

    fun testAnAliasBeforeACallThatCannotBeExpandedNamesTheModuleAfterIt() {
        val file = file(
            """
            defmodule Late do
              defmacro late do
                send(self(), :late)
                :ok
              end
            end

            defmodule A.B do
              def x, do: 1
            end

            defmodule Caller do
              require Late

              def go do
                alias A.B
                Late.late()
                B.x()
              end
            end
            """
        )

        assertEquals(listOf("A.B.x/0 CLAUSE def x, do: 1"), declaredAt(file, "B.x()", "B.x()"))
    }

    fun testAnOuterImportIsSeenFromANestedModule() {
        val file = file(
            """
            defmodule Target do
              def f(x), do: x
            end

            defmodule Outer do
              import Target

              defmodule Inner do
                def g, do: f(1)
              end
            end
            """
        )

        assertEquals("Target.f/1 IMPORT VALID via [import Target] line 2", candidates(file, "do: f(1)", "f(1)"))
    }

    fun testAQualifiedCallToAPrivateDefinitionIsPrivate() {
        val file = file(
            """
            defmodule P do
              defp priv(x), do: x
              def own(x), do: __MODULE__.priv(x)
            end

            defmodule Q do
              def other(x), do: P.priv(x)
            end
            """
        )

        assertEquals("P.priv/1 OWN PRIVATE via [] line 2", candidates(file, "__MODULE__.priv(x)", "__MODULE__.priv(x)"))
        assertEquals("P.priv/1 OWN PRIVATE via [] line 2", candidates(file, "P.priv(x)", "P.priv(x)"))
    }

    /** A qualified call's module is the one its receiver expanded to, whatever form the receiver takes. */
    fun testAReceiverIsTheModuleItExpandsTo() {
        val file = file(
            """
            defmodule Foo.Bar do
              def f(x), do: x
            end

            defmodule Foo do
              defmodule Inner do
                def f(x), do: x
              end

              alias Foo.Bar, as: B

              def by_alias(x), do: B.f(x)
              def by_module(x), do: __MODULE__.Inner.f(x)
              def by_atom(x), do: :"Elixir.Foo.Bar".f(x)
              def by_parentheses(x), do: (__MODULE__).Inner.f(x)
              def by_pipe(x), do: x |> B.f()
              defmacro by_quote(x), do: quote(do: B.f(unquote(x)))
            end
            """
        )

        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "B.f(x)", "B.f(x)"))
        assertEquals("Foo.Inner.f/1 OWN VALID via [] line 7", candidates(file, "__MODULE__.Inner.f(x)", "__MODULE__.Inner.f(x)"))
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, ":\"Elixir.Foo.Bar\".f(x)", ":\"Elixir.Foo.Bar\".f(x)"))
        assertEquals(
            "Foo.Inner.f/1 OWN VALID via [] line 7",
            candidates(file, "(__MODULE__).Inner.f(x)", "(__MODULE__).Inner.f(x)"),
        )
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "x |> B.f()", "B.f()"))
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "B.f(unquote(x))", "B.f(unquote(x))"))
    }

    /**
     * A receiver is the module the file's expansion found at it, which the env alone doesn't give, or a quoted call's,
     * as `quote` expands it; where the expansion stopped before it, what it expands to in its env.
     */
    fun testAReceiverIsWhatTheFilesExpansionFound() {
        val file = file(
            """
            defmodule Foo.Bar do
              def f(x), do: x
            end

            defmodule Foo do
              alias Foo.Bar, as: B
              @mod Foo.Bar

              def by_attribute(x), do: @mod.f(x)

              def by_body_alias(x) do
                alias Foo.Bar, as: C
                C.f(x)
              end

              defmacro by_quote(x), do: quote(do: B.f(unquote(x)))

              defmodule Nested do
                def f(x), do: x
                def by_nested_module(x), do: __MODULE__.f(x)
              end

              def after_error(x) do
                1.f()
                B.f(x)
                @mod.f(x)
              end
            end
            """
        )

        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "do: @mod.f(x)", "@mod.f(x)"))
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "C.f(x)", "C.f(x)"))
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "B.f(unquote(x))", "B.f(unquote(x))"))
        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2 STOP", candidates(file, "B.f(x)", "B.f(x)"))
        assertEquals("", candidates(file, "    @mod.f(x)", "@mod.f(x)"))
        assertEquals("Foo.Nested.f/1 OWN VALID via [] line 19", candidates(file, "__MODULE__.f(x)", "__MODULE__.f(x)"))
    }

    fun testAParenthesisedAttributeReceiverIsWhatTheFilesExpansionFound() {
        val file = file(
            """
            defmodule Foo.Bar do
              def f(x), do: x
            end

            defmodule Foo do
              @mod Foo.Bar

              def by_attribute(x), do: (@mod).f(x)
            end
            """
        )

        assertEquals("Foo.Bar.f/1 OWN VALID via [] line 2", candidates(file, "(@mod).f(x)", "(@mod).f(x)"))
    }

    /**
     * A node after a stop keeps the directives the statements before the stop left in its block, but not one a nested
     * scope made. A module that raises ends its file, so each stop is in a file of its own.
     */
    fun testANodeAfterAStopKeepsTheDirectivesBeforeIt() {
        file(
            """
            defmodule Dir.Target do
              def f(x), do: x
              def g(x), do: x
            end
            """
        )
        val byAlias = file(
            """
            defmodule ByAlias do
              def go(x) do
                alias Dir.Target, as: D
                fn -> alias Dir.Target, as: F end
                1.f()
                D.f(x)
                F.f(x)
              end
            end
            """
        )
        val byImport = file(
            """
            defmodule ByImport do
              def go(x) do
                import Dir.Target
                1.f()
                g(x)
              end
            end
            """
        )
        val inBody = file(
            """
            defmodule InBody do
              alias Dir.Target, as: E
              1.f()
              def late(x), do: E.f(x)
            end
            """
        )

        assertEquals("Dir.Target.f/1 OWN VALID via [] line 2 STOP", candidates(byAlias, "D.f(x)", "D.f(x)"))
        assertEquals("", candidates(byAlias, "F.f(x)", "F.f(x)"))
        assertEquals("Dir.Target.g/1 IMPORT VALID via [import Dir.Target] line 3 STOP", candidates(byImport, "g(x)", "g(x)"))
        assertEquals("Dir.Target.f/1 OWN VALID via [] line 2 STOP", candidates(inBody, "E.f(x)", "E.f(x)"))
    }

    /** A `defdelegate f/1` passes its target one argument, so it is no `f` of two, and the index is asked for one. */
    fun testADelegationPastAStopThatTakesFewerArgumentsLeavesTheCallToTheIndex() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Target do
              def f(a, b \\ nil), do: {a, b}
            end

            defmodule Delegator do
              require M
              defdelegate f(a), to: Target
              M.m()
              def f(a, b), do: {a, b}
            end

            defmodule Asker do
              def go, do: Delegator.f(1, 2)
            end
            """
        )
        val found = candidates(file, "Delegator.f(1, 2)", "Delegator.f(1, 2)")

        assertTrue(found, found.lines().any { it.startsWith("Delegator.f/2 INDEXED VALID ") })
    }

    /**
     * A `defmodule` in a function body is compiled when the function runs, so its stop leaves the body's own expansion
     * going; a use after it reads the env at that stop, as code past any stop does.
     */
    fun testAUseAfterAStoppedSiblingIsPastAStop() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Outer do
              def target(a), do: a

              def go do
                target(1)

                defmodule Inner do
                  require M
                  M.m()
                end

                target(2)
              end
            end
            """
        )

        assertEquals(
            listOf(
                "Outer.target/1 OWN VALID via [] line 6",
                "Outer.target/1 OWN VALID via [] line 6 STOP\nMix.target/0 INDEXED WRONG_ARITY via [] INDEX\nMix.target/1 INDEXED VALID via [] INDEX",
            ),
            listOf(candidates(file, "target(1)", "target(1)"), candidates(file, "target(2)", "target(2)")),
        )
    }

    /**
     * A definition with an `after` is expanded as a `try` only when it is stored, once the code around it was expanded,
     * so its stop marks only its own node; a use after it that nothing entered reads the env at that stop.
     */
    fun testAUseAfterADefinitionThatStoppedWhenStoredIsPastAStop() {
        val file = file(
            """
            defmodule Drop do
              defmacro first(a, _b), do: a
            end

            defmodule Outer do
              require Drop
              def target(a), do: a

              Drop.first(
                def go do
                  target(1)

                  defmodule Inner do
                    def x, do: 1
                  end
                after
                  :ok
                end,
                target(2)
              )
            end
            """
        )

        assertEquals(
            listOf(
                "Outer.target/1 OWN VALID via [] line 7",
                "Outer.target/1 OWN VALID via [] line 7 STOP\nMix.target/0 INDEXED WRONG_ARITY via [] INDEX\nMix.target/1 INDEXED VALID via [] INDEX",
            ),
            listOf(candidates(file, "target(1)", "target(1)"), candidates(file, "target(2)", "target(2)")),
        )
    }

    /**
     * Past a call of a macro whose body the expander can't evaluate, a use reads the env the enclosing node was entered
     * in, which misses whatever the call would have added: the same answer as before the call, marked as not known to
     * be Elixir's.
     */
    fun testAUseAfterAnOpaqueCallIsMarkedOpaque() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Opaquer do
              require M
              def target(a), do: a
              def before_call, do: target(1)
              M.m()
              def after_call, do: target(2)
            end
            """
        )

        assertEquals(
            listOf(
                "Opaquer.target/1 OWN VALID via [] line 7",
                "Opaquer.target/1 OWN VALID via [] line 7 OPAQUE\nMix.target/0 INDEXED WRONG_ARITY via [] INDEX\nMix.target/1 INDEXED VALID via [] INDEX",
            ),
            listOf(candidates(file, "target(1)", "target(1)"), candidates(file, "target(2)", "target(2)")),
        )
    }

    /** An opaque call in a definition's body leaves the env of the module body after the definition as it was. */
    fun testAUseAfterADefinitionWhoseBodyCallsAnOpaqueMacroIsCertain() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Opaquer do
              require M
              def a, do: M.m()
              def b(x), do: x
            end
            """
        )

        assertEquals(
            "Kernel.def/1 IMPLICIT_IMPORT WRONG_ARITY via []\nKernel.def/2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "def b(x), do: x", "def b(x), do: x"),
        )
    }

    /** A module defined in a function's body is compiled only when the function runs, so a use in it is past a stop. */
    fun testAUseInAModuleDefinedInAFunctionBodyIsPastAStop() {
        val file = file(
            """
            defmodule Outer do
              def target(a), do: a

              def f do
                defmodule Inner do
                  def g, do: target(1)
                end
              end
            end
            """
        )

        assertEquals(
            "Outer.target/1 OWN VALID via [] line 2 STOP\nMix.target/0 INDEXED WRONG_ARITY via [] INDEX\nMix.target/1 INDEXED VALID via [] INDEX",
            candidates(file, "target(1)", "target(1)"),
        )
    }

    /**
     * Past a stop, a local call of what the compilers add to a module finds none of the index's, as Elixir's `import`
     * brings in no `module_info/0,1`, `behaviour_info/1` or `__info__/1`, but before 1.15 an Erlang module's
     * `behaviour_info/1`.
     */
    fun testPastAStopALocalCallOfWhatTheCompilersAddFindsNothing() {
        val file = file(
            """
            defmodule Outer do
              def f do
                defmodule Inner do
                  def m, do: module_info()
                  def i, do: __info__(:functions)
                  def b, do: behaviour_info(:callbacks)
                end
              end
            end
            """
        )

        fun found(call: String, version: String): String = atLanguageLevel(project, version) { candidates(file, call, call) }

        assertEquals(
            listOf("", "", ""),
            listOf("module_info()", "__info__(:functions)", "behaviour_info(:callbacks)").map { found(it, "1.15.0") },
        )
        assertEquals(listOf("", ""), listOf("module_info()", "__info__(:functions)").map { found(it, "1.14.5") })

        val behaviours = found("behaviour_info(:callbacks)", "1.14.5").lines()

        assertContainsElements(behaviours, ":gen_server.behaviour_info/1 INDEXED VALID via [] INDEX")
        assertEquals("Elixir modules", emptyList<String>(), behaviours.filterNot { it.startsWith(":") })
    }

    /**
     * Past a stop, a local call of a `behaviour_info/1` a module's source writes finds it: from 1.15 Elixir's `import`
     * leaves out every one the compilers add.
     */
    fun testPastAStopALocalCallOfABehaviourInfoASourceWritesFindsIt() {
        val (file) = files(
            listOf(
                """
                defmodule Outer do
                  def f do
                    defmodule Inner do
                      def b, do: behaviour_info(:callbacks)
                    end
                  end
                end
                """,
                """
                defmodule Own do
                  def behaviour_info(:callbacks), do: []
                end
                """,
            )
        )

        assertEquals(
            "Own.behaviour_info/1 INDEXED VALID via [] line 2 INDEX",
            atLanguageLevel(project, "1.15.0") { candidates(file, "behaviour_info(:callbacks)", "behaviour_info(:callbacks)") },
        )
    }

    /** Past a stop, a special form finds no other module's function of its name, as no `import` brings one in. */
    fun testPastAStopASpecialFormFindsNoOtherModulesFunctionOfItsName() {
        val (file) = files(
            listOf(
                """
                defmodule Outer do
                  def f do
                    defmodule Inner do
                      alias Foo
                      def g, do: with(a <- 1, do: a)
                      def h, do: alias(1, 2, 3)
                    end
                  end
                end
                """,
                """
                defmodule Odd do
                  def unquote(:alias)(a), do: a
                end
                """,
                """
                defmodule Wide do
                  def unquote(:alias)(a, b, c), do: {a, b, c}
                end
                """,
            )
        )
        fun reached(call: String) =
            candidates(file, call, call).lines().filter { " VALID " in it }.map { it.substringBefore(' ') }

        assertEquals(listOf("Kernel.SpecialForms.alias/1..2"), reached("alias Foo"))
        assertEquals(listOf("Kernel.SpecialForms.with/1+"), reached("with(a <- 1, do: a)"))
        assertEquals(listOf("Wide.alias/3"), reached("alias(1, 2, 3)"))
    }

    /** `for` and `with` given no argument are calls of a function: `elixir_expand:expand/3` takes them with one or more. */
    fun testAForAndAWithGivenNoArgumentFindTheModulesOwnFunctions() {
        val file = file(
            """
            defmodule Own do
              def for(), do: 1
              def with(), do: 2
              def f, do: for()
              def g, do: with()
            end
            """
        )

        assertEquals(
            listOf("Own.for/0", "Own.with/0"),
            listOf("do: for()", "do: with()").flatMap { context ->
                candidates(file, context, context.removePrefix("do: ")).lines().filter { " VALID " in it }.map { it.substringBefore(' ') }
            },
        )
    }

    /** Completion offers no function that a special form of its name and arity hides from every local call. */
    fun testAFunctionASpecialFormHidesIsNotVisible() {
        val (file) = files(
            listOf(
                """
                defmodule Own do
                  require M
                  def unquote(:alias)(a), do: a
                  def unquote(:alias)(a, b, c), do: {a, b, c}
                  def unquote(:require)(a, b, c \\ 1), do: {a, b, c}
                  def with(), do: 1
                  def f, do: own(1)
                  M.m()
                  def g, do: past(1)
                end
                """,
                """
                defmodule M do
                  defmacro m, do: $DECLINES
                end
                """,
                """
                defmodule Odd do
                  def unquote(:import)(a), do: a
                  def unquote(:quote)(a, b, c), do: {a, b, c}
                end
                """,
            )
        )
        val names = setOf("alias", "require", "with", "import", "quote")
        fun seen(call: String, prefix: String) =
            read {
                ExpanderSource.visible(CompletionPosition.OfCall(use(file, call, call).entrance, prefix))
                    .filter { it.lookupName in names && it.element.containingFile.virtualFile.extension == "ex" }
                    .distinctBy { it.element }
            }.let(::renderVisible)
        val own = "alias/3 line 4\nrequire/2..3 line 5\nwith/0 line 6"

        assertEquals(own, seen("own(1)", ""))
        assertEquals(own, seen("past(1)", "imp"))

        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals("alias/3 line 4", seen("own(1)", "ali"))
        assertEquals("", seen("own(1)", "imp"))
        assertEquals("quote/3 line 3", seen("own(1)", "quo"))
    }

    /** A splice gives any number of arguments: `with` is a special form at each, and `alias` isn't. */
    fun testASplicedSpecialFormFindsOnlyFunctionsACallOfItsNameCanRun() {
        val (file) = files(
            listOf(
                """
                defmodule Spliced do
                  require M
                  args = [1, 2]
                  M.m()
                  def unquote(:alias)(a), do: a
                  def f, do: alias(unquote_splicing(args), 3)
                  def g, do: with(unquote_splicing(args), do: 1)
                  def h, do: alias(unquote_splicing(args))
                  def i, do: with(unquote_splicing(args))
                end
                """,
                """
                defmodule M do
                  defmacro m, do: $DECLINES
                end
                """,
                """
                defmodule Odd do
                  def unquote(:alias)(a, b), do: {a, b}
                  def unquote(:alias)(a, b, c), do: {a, b, c}
                  def unquote(:with)(a, b), do: {a, b}
                end
                """,
            )
        )
        fun reached(call: String) = candidates(file, call, call).lines().map { it.substringBefore(' ') }

        for (call in listOf("alias(unquote_splicing(args), 3)", "alias(unquote_splicing(args))")) {
            assertContainsElements(reached(call), "Kernel.SpecialForms.alias/1..2", "Odd.alias/3")
            assertDoesntContain(reached(call), "Spliced.alias/1", "Odd.alias/2", "Process.alias/1")
        }
        for (call in listOf("with(unquote_splicing(args), do: 1)", "with(unquote_splicing(args))")) {
            assertEquals(listOf("Kernel.SpecialForms.with/1+"), reached(call))
        }
    }

    /** A definition's head names what it defines, and calls nothing, so a special form's name doesn't hide it there. */
    fun testAHeadNamedAsASpecialFormFindsItsOwnDefinition() {
        val file = file(
            """
            defmodule T do
              def with(a), do: a
              def quote(a), do: a
              def quote(a, b), do: {a, b}
            end

            defmodule D do
              defdelegate with(a), to: T
              defdelegate [quote(a), quote(a, b)], to: T
            end

            defmodule Q do
              defmacro __using__(_) do
                quote do
                  defdelegate with(b), to: T
                end
              end
            end

            defmodule U do
              use Q
            end

            defmodule G do
              def with(g) when is_list(g), do: g
            end

            defmodule C do
              def with(c), do: c
              def go(x), do: with(x)
            end
            """
        )
        fun reached(anchor: String, call: String) =
            candidates(file, anchor, call).lines().filter { " VALID " in it }.map { it.trim().substringBefore(' ') }
        fun assertHeads() {
            assertContainsElements(reached("with(a), do: a", "with(a)"), "T.with/1")
            assertContainsElements(reached("with(g) when", "with(g)"), "G.with/1")
            assertContainsElements(reached("with(a), to: T", "with(a)"), "D.with/1", "T.with/1")
            assertContainsElements(reached("quote(a), quote(a, b)", "quote(a)"), "D.quote/1", "T.quote/1")
            assertContainsElements(reached("quote(a, b)], to: T", "quote(a, b)"), "D.quote/2", "T.quote/2")
        }

        assertHeads()
        assertContainsElements(reached("with(b), to: T", "with(b)"), "U.with/1", "T.with/1")
        assertEquals(listOf("Kernel.SpecialForms.with/1+"), reached("with(x)", "with(x)"))

        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertHeads()
        assertEquals(emptyList<String>(), reached("with(x)", "with(x)"))
    }

    /** A module's own function of a special form's name and arity isn't what a call there runs. */
    fun testASpecialFormFindsNoFunctionOfItsNameInItsOwnModule() {
        val file = file(
            """
            defmodule Odd do
              def unquote(:alias)(a), do: a
              def unquote(:alias)(a, b, c), do: {a, b, c}
              def g, do: alias(Foo)
              def h, do: alias(1, 2, 3)
            end
            """
        )
        fun reached(call: String) =
            candidates(file, call, call).lines().filter { " VALID " in it }.map { it.substringBefore(' ') }

        assertEquals(listOf("Kernel.SpecialForms.alias/1..2"), reached("alias(Foo)"))
        assertEquals(listOf("Odd.alias/3"), reached("alias(1, 2, 3)"))
        // The call may still be being typed.
        assertContainsElements(candidates(file, "alias(Foo)", "alias(Foo)").lines().map { it.substringBefore(' ') }, "Odd.alias/3")
    }

    /**
     * A qualifier that is a macro call is not the receiver of a call the macro builds. In a module body an attribute is
     * read by `Module.__get_attribute__`, known only when the body runs, so it names no module, even one that defines
     * the function.
     */
    fun testAMacroCallQualifierIsNotTheReceiverOfTheCallItBuilds() {
        val file = file(
            """
            defmodule Foo.Bar do
              def concat(list), do: list
            end

            defmodule Foo do
              @mod Foo.Bar
              @joined @mod.concat([A])

              def g(x, y), do: to_string(x).to_string(y)
            end
            """
        )

        assertEquals(
            listOf("", ""),
            listOf(
                candidates(file, "@mod.concat([A])", "@mod.concat([A])"),
                candidates(file, "to_string(x).to_string(y)", "to_string(x).to_string(y)"),
            ),
        )
    }

    fun testOnlyThePreferenceStepDropsACandidate() {
        val file = file(
            """
            defmodule Pinger do
              def ping(pid), do: GenServer.call(pid, :ping)
            end
            """
        )
        val use = use(file, "GenServer.call(pid, :ping)", "GenServer.call(pid, :ping)")
        val found = read { ExpanderSource.candidates(use, false) }

        assertEquals(
            """
            GenServer.call/2 OWN VALID via []
            GenServer.call/3 OWN WRONG_ARITY via []
            """.trimIndent(),
            render(found),
        )
        assertEquals("GenServer.call/2 OWN VALID via []", render(read { preferred(use, found, false) }.map { it.found }))
    }

    /** The special forms, at every arity Elixir takes them at, which `Kernel.SpecialForms` declares fewer of. */
    fun testSpecialFormsAreImplicitImports() {
        val file = file(
            """
            defmodule Target do
              def f(x), do: x
            end

            defmodule Forms do
              require Logger, as: L
              require Integer
              alias Foo.Baz
              import Target, only: [f: 1]
              import Bitwise
              def q, do: quote([line: 1], do: :x)

              def q1 do
                quote do
                  :y
                end
              end

              def comprehension, do: for(x <- [1], do: x)
              def withs, do: with({:ok, x} <- {:ok, 1}, do: x)
            end

            defmodule Super do
              def g(x), do: x
              defoverridable g: 1
              def g(x), do: super(x)
            end
            """
        )

        assertEquals(
            "Kernel.SpecialForms.require/1..2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "require Logger", "require Logger, as: L"),
        )
        assertEquals("Kernel.SpecialForms.require/1..2 IMPLICIT_IMPORT VALID via []", candidates(file, "require Integer", "require Integer"))
        assertEquals("Kernel.SpecialForms.alias/1..2 IMPLICIT_IMPORT VALID via []", candidates(file, "alias Foo.Baz", "alias Foo.Baz"))
        assertEquals(
            "Kernel.SpecialForms.import/1..2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "import Target, only", "import Target, only: [f: 1]"),
        )
        assertEquals("Kernel.SpecialForms.import/1..2 IMPLICIT_IMPORT VALID via []", candidates(file, "import Bitwise", "import Bitwise"))
        assertEquals(
            "Kernel.SpecialForms.quote/1..2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "quote([line: 1], do: :x)", "quote([line: 1], do: :x)"),
        )
        assertEquals(
            "Kernel.SpecialForms.quote/1..2 IMPLICIT_IMPORT VALID via []",
            candidates(file, "quote do", "quote do\n      :y\n    end"),
        )
        assertEquals(
            "Kernel.SpecialForms.for/1+ IMPLICIT_IMPORT VALID via []",
            candidates(file, "for(x <- [1], do: x)", "for(x <- [1], do: x)"),
        )
        assertEquals(
            "Kernel.SpecialForms.with/1+ IMPLICIT_IMPORT VALID via []",
            candidates(file, "with({:ok, x} <- {:ok, 1}, do: x)", "with({:ok, x} <- {:ok, 1}, do: x)"),
        )
        assertEquals("Kernel.SpecialForms.super/0+ IMPLICIT_IMPORT VALID via []", candidates(file, "super(x)", "super(x)"))
    }

    /** An `only:` arity leaves the head whole, as the walk does, and valid only at that arity. */
    fun testAnOnlyArityLeavesTheHeadWhole() {
        val file = file(
            """
            defmodule Pad do
              def pad(a, b \\ 1), do: {a, b}
            end

            defmodule PadUser do
              import Pad, only: [pad: 1]
              def one, do: pad(1)
              def two, do: pad(1, 2)
            end
            """
        )

        assertEquals("Pad.pad/1..2 IMPORT VALID via [import Pad, only: [pad: 1]] line 2", candidates(file, "do: pad(1)", "pad(1)"))
        assertEquals(
            "Pad.pad/1..2 IMPORT WRONG_ARITY via [import Pad, only: [pad: 1]] line 2",
            candidates(file, "do: pad(1, 2)", "pad(1, 2)"),
        )
    }

    /**
     * A call at an arity an `import` a `use` injects leaves out is a near miss for the arities that `import`'s `only:`
     * brings in, as for one written in the module.
     */
    fun testANearMissThroughAUseNamesTheAritiesItsImportBringsIn() {
        val file = file(
            """
            defmodule Pad do
              def pad(a, b \\ 1, c \\ 2), do: {a, b, c}
            end

            defmodule U do
              defmacro __using__(_) do
                quote do
                  import Pad, only: [pad: 1, pad: 3]
                end
              end
            end

            defmodule P do
              use U
              def one, do: pad(1)
              def two, do: pad(1, 2)
            end
            """
        )
        val use = use(file, "do: pad(1, 2)", "pad(1, 2)")

        val named = read {
            RejectedCall.named(ExpanderSource.candidates(use, false), Found::candidate, false, UseSymbols::admits)
                ?.map { "${name(it.candidate)} ${it.arities}" }
        }

        assertEquals(listOf("Pad.pad/1..3 [1, 3]"), named)
    }

    fun testVisibleGivesAnOnlyImportsArities() {
        val file = file(
            """
            defmodule Pad do
              def pad(a, b \\ 1), do: {a, b}
            end

            defmodule PadUser do
              import Pad, only: [pad: 1]
              def one, do: pad(1)
            end
            """
        )

        val visible = visible(file, "do: pad(1)", "pad(1)").single { it.lookupName == "pad" }

        assertEquals("pad/1..2 line 2", renderVisible(listOf(visible)))
        assertEquals(setOf(1), visible.importedArities)
    }

    fun testADefmoduleCallsCandidates() {
        val file = file(
            """
            defmodule M do
            end
            """
        )

        // From DEFMODULE_FAST_PATH a file of only modules compiles each directly, so its top-level calls are in no unit
        // the expansion records, and read the file's top env. Before it, the file's top level is expanded.
        val reached = "Kernel.defmodule/2 IMPLICIT_IMPORT VALID via []"
        assertEquals(
            if (DEFMODULE_FAST_PATH.isSufficient(legLevel())) {
                "$reached UNREACHED\n:elixir_bootstrap.defmodule/2 INDEXED VALID via [] INDEX"
            } else {
                reached
            },
            candidates(file, "defmodule M", "defmodule M do\nend"),
        )
    }

    fun testAnOnlyListWithAnAliasIsNoImport() {
        val file = file(
            """
            defmodule Foo do
              def g(x), do: x
            end

            defmodule Baz do
              import Foo, only: [g: 1]
              def h, do: g(1)
            end

            defmodule Bar do
              import Foo, only: [Foo, g: 1]
              def h, do: g(1)
            end
            """
        )

        assertEquals("Foo.g/1 IMPORT VALID via [import Foo, only: [g: 1]] line 2", candidates(file, "do: g(1)\nend\n\ndefmodule Bar", "g(1)"))
        // Elixir doesn't compile `Bar`, whose `import` raises, so the index's `g/1` may not be what it reaches.
        assertEquals("Foo.g/1 INDEXED VALID via [] line 2 INDEX", candidates(file, "do: g(1)\nend\n", "g(1)", last = true))
    }

    fun testEveryHeadIsACandidate() {
        val file = file(
            """
            defmodule Multi do
              def multi(:a), do: 1
              def multi(:b), do: 2
              def go, do: multi(:a)
            end
            """
        )

        assertEquals(
            """
            Multi.multi/1 OWN VALID via [] line 2
            Multi.multi/1 OWN VALID via [] line 3
            """.trimIndent(),
            candidates(file, "do: multi(:a)", "multi(:a)"),
        )
    }

    fun testADelegationCycleStopsAtTheFirstRepeat() {
        val file = file(
            """
            defmodule CycleA do
              defdelegate f(x), to: CycleB
            end

            defmodule CycleB do
              defdelegate f(x), to: CycleA
            end

            defmodule RevisitA do
              defdelegate f(x), to: RevisitB, as: :g
              def h(x), do: {:h, x}
            end

            defmodule RevisitB do
              defdelegate g(x), to: RevisitA, as: :h
            end

            defmodule Caller do
              def cycle, do: CycleA.f(1)
              def revisit, do: RevisitA.f(1)
            end
            """
        )

        assertEquals(
            """
            CycleA.f/1 OWN VALID via [] line 2
            CycleB.f/1 DELEGATION_TARGET VALID via [defdelegate f(x), to: CycleB] line 6
            """.trimIndent(),
            candidates(file, "CycleA.f(1)", "CycleA.f(1)"),
        )
        assertEquals(
            """
            RevisitA.f/1 OWN VALID via [] line 10
            RevisitB.g/1 DELEGATION_TARGET VALID via [defdelegate f(x), to: RevisitB, as: :g] line 15
            RevisitA.h/1 DELEGATION_TARGET VALID via [defdelegate f(x), to: RevisitB, as: :g | defdelegate g(x), to: RevisitA, as: :h] line 11
            """.trimIndent(),
            candidates(file, "RevisitA.f(1)", "RevisitA.f(1)"),
        )
    }

    /**
     * Two modules that delegate each arity of one name to each other. A hop follows on only through the head it calls,
     * so the candidates grow with the square of the heads, not with every order of them.
     */
    fun testADelegationCycleFollowsOnlyTheHeadEachHopCalls() {
        val sizes = 1..5
        val file = file(
            buildString {
                for (n in sizes) {
                    for ((from, to) in listOf("A" to "B", "B" to "A")) {
                        appendLine("defmodule Cycle$from$n do")
                        for (k in 1..n) appendLine("  defdelegate f(${(1..k).joinToString { "a$it" }}), to: Cycle$to$n")
                        appendLine("end")
                    }
                    appendLine("defmodule CycleCaller$n do")
                    appendLine("  def go, do: CycleA$n.f(1)")
                    appendLine("end")
                }
            }
        )

        assertEquals(
            sizes.map { 2 * it * it },
            sizes.map { n -> read { ExpanderSource.candidates(use(file, "CycleA$n.f(1)", "CycleA$n.f(1)"), false) }.size },
        )
        assertEquals(
            """
            CycleA2.f/1 OWN VALID via [] line 11
            CycleB2.f/1 DELEGATION_TARGET VALID via [defdelegate f(a1), to: CycleB2] line 15
            CycleA2.f/2 DELEGATION_TARGET WRONG_ARITY via [defdelegate f(a1), to: CycleB2 | defdelegate f(a1), to: CycleA2] line 12
            CycleB2.f/2 DELEGATION_TARGET WRONG_ARITY via [defdelegate f(a1), to: CycleB2] line 16
            CycleA2.f/2 OWN WRONG_ARITY via [] line 12
            CycleB2.f/1 DELEGATION_TARGET WRONG_ARITY via [defdelegate f(a1, a2), to: CycleB2] line 15
            CycleB2.f/2 DELEGATION_TARGET WRONG_ARITY via [defdelegate f(a1, a2), to: CycleB2] line 16
            CycleA2.f/1 DELEGATION_TARGET WRONG_ARITY via [defdelegate f(a1, a2), to: CycleB2 | defdelegate f(a1, a2), to: CycleA2] line 11
            """.trimIndent(),
            candidates(file, "CycleA2.f(1)", "CycleA2.f(1)"),
        )
    }

    /** The heads a list of them in one `defdelegate` gives are each crossed once, not once between them. */
    fun testEachHeadOfADelegationListIsItsOwnRepeat() {
        val file = file(
            """
            defmodule ListA do
              defdelegate [f(x), g(x)], to: ListB
            end

            defmodule ListB do
              defdelegate f(x), to: ListA, as: :g
            end

            defmodule ListCaller do
              def go, do: ListA.f(1)
            end

            defmodule ArityA do
              defdelegate [f(x), f(x, y)], to: ArityB
            end

            defmodule ArityB do
              defdelegate f(x, y \\ 1), to: ArityA
            end

            defmodule ArityCaller do
              def go, do: ArityA.f(1)
            end
            """
        )

        assertEquals(
            """
            ListA.f/1 OWN VALID via [] line 2
            ListB.f/1 DELEGATION_TARGET VALID via [defdelegate [f(x), g(x)], to: ListB] line 6
            ListA.g/1 DELEGATION_TARGET VALID via [defdelegate [f(x), g(x)], to: ListB | defdelegate f(x), to: ListA, as: :g] line 2
            """.trimIndent(),
            candidates(file, "ListA.f(1)", "ListA.f(1)"),
        )
        assertEquals(
            """
            ArityA.f/1 OWN VALID via [] line 14
            ArityB.f/1..2 DELEGATION_TARGET VALID via [defdelegate [f(x), f(x, y)], to: ArityB] line 18
            ArityA.f/2 DELEGATION_TARGET VALID via [defdelegate [f(x), f(x, y)], to: ArityB | defdelegate f(x, y \\ 1), to: ArityA] line 14
            ArityA.f/2 OWN WRONG_ARITY via [] line 14
            ArityB.f/1..2 DELEGATION_TARGET WRONG_ARITY via [defdelegate [f(x), f(x, y)], to: ArityB] line 18
            ArityA.f/1 DELEGATION_TARGET WRONG_ARITY via [defdelegate [f(x), f(x, y)], to: ArityB | defdelegate f(x, y \\ 1), to: ArityA] line 14
            """.trimIndent(),
            candidates(file, "ArityA.f(1)", "ArityA.f(1)"),
        )
    }

    /**
     * A remote call reaches what the compilers add to a compiled module too: `__info__/1`, `module_info/0,1`, and a
     * behaviour's `behaviour_info/1`.
     */
    fun testARemoteCallReachesWhatTheCompilersAdd() {
        val file = file(
            """
            defmodule Caller do
              def info, do: Map.__info__(:functions)
              def all, do: Map.module_info()
              def callbacks, do: GenServer.behaviour_info(:callbacks)
              def none, do: Map.behaviour_info(:callbacks)
            end
            """
        )

        assertEquals(
            listOf(
                "Map.__info__/1 OWN VALID via []",
                "Map.module_info/0 OWN VALID via []\nMap.module_info/1 OWN WRONG_ARITY via []",
                "GenServer.behaviour_info/1 OWN VALID via []",
                "",
            ),
            listOf(
                candidates(file, "Map.__info__(:functions)", "Map.__info__(:functions)"),
                candidates(file, "Map.module_info()", "Map.module_info()"),
                candidates(file, "GenServer.behaviour_info(:callbacks)", "GenServer.behaviour_info(:callbacks)"),
                candidates(file, "Map.behaviour_info(:callbacks)", "Map.behaviour_info(:callbacks)"),
            ),
        )
    }

    /**
     * A copy of a file, as completion makes of the one being edited, is read as itself, not as the file: a qualified
     * use reaches its modules as an unqualified one does, and a module later in it is still compiling.
     */
    fun testACopyOfAFileIsReadAsItself() {
        val original = file(
            """
            defmodule Edited do
              def old, do: 1
              def unqualified, do: old()
              def qualified, do: __MODULE__.old()
            end

            defmodule Later do
              defmacro m, do: 1
            end

            defmodule Early do
              require Later
            end
            """
        )
        val copy = copyOf(
            original,
            """
            defmodule Edited do
              def new, do: 1
              def unqualified, do: new()
              def qualified, do: __MODULE__.new()
            end

            defmodule Early do
              require Later
            end

            defmodule Later do
              defmacro m, do: 1
            end
            """
        )

        assertEquals(
            listOf(
                mapOf("Edited" to "Compiled", "Later" to "Compiled", "Early" to "Compiled"),
                mapOf("Edited" to "Compiled", "Early" to "Raised"),
                "Edited.new/0 OWN VALID via [] line 2",
                "Edited.new/0 OWN VALID via [] line 2",
            ),
            listOf(
                ended(original),
                ended(copy),
                candidates(copy, "do: new()", "new()"),
                candidates(copy, "__MODULE__.new()", "__MODULE__.new()"),
            ),
        )
    }

    fun testVisible() {
        val file = file(
            """
            defmodule Target do
              def v_imported(x), do: x
              def v_imported(x, y), do: {x, y}
              def v_unimported(x), do: x
              defp v_target_private, do: :p
            end

            defmodule Visibler do
              import Target, only: [v_imported: 1]
              def v_own(a \\ 1), do: a
              defp v_private, do: :p
              def v_multi(1), do: 1
              def v_multi(2), do: 2
              def caller, do: v_own()
              def remote, do: Target.v_imported(1)
            end
            """
        )

        val unqualified = visible(file, "do: v_own()", "v_own()")
        assertEquals(
            """
            v_imported/1 line 2
            v_multi/1 line 12
            v_multi/1 line 13
            v_own/0..1 line 10
            v_private/0 line 11
            """.trimIndent(),
            renderVisible(unqualified.filter { it.lookupName.startsWith("v_") }),
        )
        assertTrue("Kernel's defmodule", unqualified.any { it.lookupName == "defmodule" })
        assertTrue("Kernel.SpecialForms' quote", unqualified.any { it.lookupName == "quote" })

        assertEquals(
            """
            v_imported/1 line 2
            v_unimported/1 line 4
            """.trimIndent(),
            renderVisible(visible(file, "Target.v_imported(1)", "Target.v_imported(1)")),
        )
    }

    /** After a qualifier, as completion offers them: one of each name, at its function head where it has one. */
    fun testAQualifiedPositionSeesEachNameOnce() {
        val file = file(
            """
            defmodule Multi do
              def m_clauses(1), do: 1
              def m_clauses(2), do: 2
              def m_headed(a \\ 1)
              def m_headed(1), do: 1
              def m_headed(a), do: a
              defdelegate m_delegated(m), to: Map, as: :keys
              defdelegate m_both(m), to: Map, as: :keys
              def m_both(a, b), do: {a, b}
              def m_late(a, b), do: {a, b}
              def m_late(a)
              def m_late(a), do: a
              defdelegate [m_list_a(m), m_list_b(m)], to: Map
            end

            defmodule Asker do
              def go, do: Multi.m_clauses(1)
            end
            """
        )

        assertEquals(
            """
            m_both/2 line 9
            m_clauses/1 line 2
            m_delegated/1 line 7
            m_headed/0..1 line 4
            m_late/1 line 11
            m_list_a/1 line 13
            m_list_b/1 line 13
            """.trimIndent(),
            renderVisible(visible(file, "Multi.m_clauses(1)", "Multi.m_clauses(1)").filter { it.lookupName.startsWith("m_") }),
        )
    }

    /** A remote capture's receiver is the module the file's expansion found at it, as a call's is. */
    fun testACapturesReceiverIsWhatTheFilesExpansionFound() {
        val file = file(
            """
            defmodule Foo.Bar do
              def f(x), do: x
            end

            defmodule Foo do
              @mod Foo.Bar

              def by_capture, do: &@mod.f/1
            end
            """
        )

        assertEquals("f/1 line 2", renderVisible(visible(file, "&@mod.f/1", "@mod.f")))
    }

    /**
     * An empty answer is a certain absence only where each lookup that could hold the name said it doesn't: in code
     * the expansion reached, of modules known to their end.
     */
    fun testAnAbsenceOnReachedCodeOfKnownModulesIsCertain() {
        val file = file(
            """
            defmodule Known do
              def f(a), do: a
            end

            defmodule Asker do
              def unqualified, do: missing(1)
              def source, do: Known.missing(1)
              def compiled, do: Map.missing(1)
              def nowhere, do: Nowhere.missing(1)
            end
            """
        )

        assertEquals(
            List(4) { "certain" },
            listOf(
                absence(file, "unqualified, do: missing(1)", "missing(1)"),
                absence(file, "Known.missing(1)", "Known.missing(1)"),
                absence(file, "Map.missing(1)", "Map.missing(1)"),
                absence(file, "Nowhere.missing(1)", "Nowhere.missing(1)"),
            ),
        )
    }

    /**
     * The compilers add `module_info/0,1` and `__info__/1` to every module and `behaviour_info/1` to a behaviour, which
     * no table holds: a remote call to one of them on a source module, at an arity they are added at, is no absence
     * Elixir reports, even beside a definition of the name at another arity. A local call to one is, as is
     * `behaviour_info/1` on a module that declares no callback.
     */
    fun testARemoteCallToWhatTheCompilersAddToASourceModuleIsAnAbsenceOfNoElement() {
        val file = file(
            """
            defmodule Known do
              def f(a), do: a
            end

            defmodule Behaving do
              @callback cb(term) :: term
            end

            defmodule MacroCallbacks do
              @macrocallback mcb(term) :: Macro.t()
            end

            defmodule Writes do
              def module_info(a, b), do: {a, b}
              def __info__(a, b), do: {a, b}
            end

            defmodule Asker do
              def all, do: Known.module_info()
              def exports, do: Known.module_info(:exports)
              def functions, do: Known.__info__(:functions)
              def callbacks, do: Behaving.behaviour_info(:callbacks)
              def macrocallbacks, do: MacroCallbacks.behaviour_info(:callbacks)
              def written, do: Writes.module_info()
              def written_info, do: Writes.__info__(:functions)
              def two, do: Known.module_info(1, 2)
              def none, do: Known.__info__()
              def no_behaviour, do: Known.behaviour_info(:callbacks)
            end

            defmodule Local do
              def local, do: module_info()
            end
            """
        )
        // The undefined `module_info/0` ends the file's run, so `Local` is last.
        val unplaced = listOf(
            "Known.module_info()",
            "Known.module_info(:exports)",
            "Known.__info__(:functions)",
            "Behaving.behaviour_info(:callbacks)",
            "MacroCallbacks.behaviour_info(:callbacks)",
            "Writes.module_info()",
            "Writes.__info__(:functions)",
        )
        val certain = listOf("Known.module_info(1, 2)", "Known.__info__()", "Known.behaviour_info(:callbacks)")
        val calls = unplaced + certain

        assertEquals(
            rows(
                *(unplaced.map { it to "UNPLACED" } + certain.map { it to "certain" }).toTypedArray(),
                "module_info()" to "certain",
            ),
            rows(
                *calls.map { it to absence(file, it, it) }.toTypedArray(),
                "module_info()" to absence(file, "local, do: module_info()", "module_info()"),
            ),
        )
    }

    /**
     * A remote call may name a macro by the function Elixir compiles it to, `MACRO-<name>`, which a `.beam` exports but
     * its decompiled source declares under the macro's name: nothing found is no absence Elixir reports.
     */
    fun testAnExportNoDecompiledDefinitionDeclaresIsAnAbsenceOfNoElement() {
        val file = file("defmodule Asker do\n  def m, do: Kernel.\"MACRO-if\"(__ENV__, true, [do: 1])\nend")
        val call = "Kernel.\"MACRO-if\"(__ENV__, true, [do: 1])"

        assertEquals("UNPLACED", absence(file, call, call))
    }

    /**
     * A local or `__MODULE__` call a `quote` returns runs in the module that code is injected into, which may define
     * its name: nothing found where the `quote` is written is no absence Elixir reports.
     */
    fun testAnAbsenceOfAQuotedCallIsUncertain() {
        val file = file(
            """
            defmodule Using do
              defmacro __using__(_), do: quote(do: (def k(x), do: x; def f(y), do: k(y); def g(y), do: __MODULE__.k(y)))
            end
            """
        )

        assertEquals(
            rows("k(y)" to "OPAQUE", "__MODULE__.k(y)" to "OPAQUE"),
            rows(
                "k(y)" to absence(file, "do: k(y)", "k(y)"),
                "__MODULE__.k(y)" to absence(file, "__MODULE__.k(y)", "__MODULE__.k(y)"),
            ),
        )
    }

    /** A qualified call whose qualifier names no module, such as a variable's, may reach any module's function. */
    fun testAnAbsenceThroughAQualifierNamingNoModuleIsUncertain() {
        val file = file("defmodule Asker do\n  def f(x), do: x.missing(1)\nend")

        assertEquals("MODULE", absence(file, "x.missing(1)", "x.missing(1)"))
    }

    /** A delegation into a module not known to its end, as after an opaque call, may reach what it defines later. */
    fun testAnAbsenceThroughADelegationIntoABodyWithAnOpaqueCallIsUncertain() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Target do
              require M
              M.m()
            end

            defmodule Delegator do
              defdelegate later(x), to: Target
            end

            defmodule Caller do
              def go, do: Delegator.later(1)
            end
            """
        )

        assertEquals("MODULE", absence(file, "Delegator.later(1)", "Delegator.later(1)"))
    }

    /** A module tainted by another error still ran its body to its end, so its own definitions are known. */
    fun testAnAbsenceInAModuleTaintedByAnotherErrorIsCertain() {
        val file = file(
            """
            defmodule Tainted do
              def g, do: __STACKTRACE__
              def f, do: missing(1)
            end
            """
        )

        assertEquals(
            if (FUNCTION_ERRORS_CONTINUE.isSufficient(legLevel())) "certain" else "MODULE",
            absence(file, "missing(1)", "missing(1)"),
        )
    }

    /** A raise in a check Elixir makes once `fetch_definitions` has stored every definition leaves them known. */
    fun testAnAbsenceInAModuleThatRaisesOnceEveryDefinitionIsStoredIsCertain() {
        val sites = listOf(
            "def run, do: missing()",
            "@on_load :nope",
            "@compile {:inline, nope: 0}",
            "import List, only: [first: 1]\n  def run, do: first([1])\n  def first(x), do: x",
            "def run, do: m()\n  defmacro m, do: 1",
        )

        assertEquals(rows(*sites.map { it to "certain" }.toTypedArray()), laterAbsences(sites))
    }

    /**
     * A bodiless head raises while `fetch_definitions` stores the definitions, and a raise in the body comes before it,
     * so neither module's own definitions are known; from 1.15 a bodiless head is an error the module goes on past.
     */
    fun testAnAbsenceInAModuleThatRaisesBeforeEveryDefinitionIsStoredIsUncertain() {
        val head = if (FUNCTION_ERRORS_CONTINUE.isSufficient(legLevel())) "certain" else "MODULE"
        val expected = listOf(
            "def head(x)" to head,
            "def head(x)\n  def run, do: missing()" to head,
            "undefined()" to "MODULE",
            "defoverridable nope: 0" to "MODULE",
        )

        assertEquals(rows(*expected.toTypedArray()), laterAbsences(expected.map { it.first }))
    }

    /** Each of [sites] in its own module and file, with the absence at the module's call to its own `later/0`. */
    private fun laterAbsences(sites: List<String>): String {
        val files = files(
            sites.mapIndexed { index, site ->
                "defmodule S$index do\n  def early, do: later()\n  $site\n  def later, do: :ok\nend"
            },
        )

        return rows(
            *sites.zip(files) { site, file -> site to absence(file, "early, do: later()", "later()") }.toTypedArray(),
        )
    }

    /**
     * Where a lookup read a module that isn't known to its end, or named none, nothing found doesn't say the name is
     * missing: a module whose body stopped may define it past the stop.
     */
    fun testAnAbsenceInAModuleNotKnownToItsEndIsUncertain() {
        // Elixir abandons a file at a module that may raise, so each module that stops is last in its file.
        val stopped = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Stopped do
              require M
              def before_stop, do: missing(2)
              M.m()
            end
            """
        )
        val caller = file(
            """
            defmodule Delegating do
              defdelegate missing(x), to: Stopped
            end

            defmodule Asker do
              @mod Stopped
              def stopped, do: Stopped.missing(1)
              def attribute, do: @mod.missing(1)
              def delegated, do: Delegating.missing(1)
            end
            """
        )

        assertEquals(
            listOf("MODULE", "MODULE", "MODULE", "MODULE"),
            listOf(
                absence(stopped, "missing(2)", "missing(2)"),
                absence(caller, "Stopped.missing(1)", "Stopped.missing(1)"),
                absence(caller, "@mod.missing(1)", "@mod.missing(1)"),
                absence(caller, "Delegating.missing(1)", "Delegating.missing(1)"),
            ),
        )
    }

    /** A `.beam` whose exports can't be read may export the name. */
    fun testAnAbsenceInABeamWithNoExportsIsUncertain() {
        val ebin = FileUtil.createTempDirectory("no_exports_ebin", null, true)
        val beam = File("testData/org/elixir_lang/expander/injecting_use", "Elixir.InjectingUse.beam").readBytes()
        File(ebin, "Elixir.InjectingUse.beam").writeBytes(BeamBytes.withoutChunk(beam, "ExpT"))
        val file = file("defmodule Asker do\n  def f, do: InjectingUse.missing(1)\nend")

        val absence = WalkTestSupport.withLibrary(project, module, testRootDisposable, "no_exports", ebin) {
            absence(file, "InjectingUse.missing(1)", "InjectingUse.missing(1)")
        }

        assertEquals("MODULE", absence)
    }

    /** An update is expanded up to a gap in it, as a map is: what no module in scope defines isn't sought in every other. */
    fun testACallBeforeAGapInAnUpdateIsReadAsInAMap() {
        val file = file(
            """
            defmodule Other do
              def f(a), do: a
            end

            defmodule Gapped do
              def map, do: %{x: f(1), y: }
              def update(s), do: %{s | x: f(2), y: }
              def base, do: %{f(3) | x: 1, y: }
              def base_alone, do: %{f(4) | y: }
            end
            """
        )
        val calls = listOf("f(1)", "f(2)", "f(3)", "f(4)")

        assertEquals(calls.map { "" }, calls.map { candidates(file, it, it) })
    }

    /** Past a stop, the env at the stop misses what was written after it, so an absence there is uncertain first for that. */
    fun testAnAbsencePastAStopIsUncertainForTheStop() {
        val file = file(
            """
            defmodule Stopped do
              1.f()
              def after_stop, do: missing(3)
            end
            """
        )

        assertEquals("STOP", absence(file, "missing(3)", "missing(3)"))
    }

    /** With no expansion to read, nothing is known: while the IDE indexes, and with no SDK, at a call and at a `@spec` head. */
    fun testAnAbsenceWithNoExpansionIsUncertain() {
        val file = file(
            """
            defmodule Asker do
              @spec f(integer) :: integer
              def f(x), do: missing(x)
            end
            """
        )
        val specified = specification(file)
        val dumb = DumbModeTestUtils.computeInDumbModeSynchronously(project) { absence(file, "missing(x)", "missing(x)") }
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals(
            listOf("NO_EXPANSION", "NO_EXPANSION", "NO_EXPANSION"),
            listOf(
                dumb,
                absence(file, "missing(x)", "missing(x)"),
                absence(specified),
            ),
        )
    }

    /**
     * With no SDK no env is reached, so a call's finds are what the name index defines its name as, each INDEX: after an
     * alias or an atom, in the module it names as written, only the one it spells after `Elixir.`, which no `alias`
     * expands, and after any other qualifier none; at a local call, in any module, a private one only in its own.
     */
    fun testWithNoSdkTheFindsAreTheIndexs() {
        file("defmodule Callee do\n  def g(a), do: a\n  defp hidden(a), do: a\n  defdelegate d(a), to: Other, as: :g\nend\n")
        file("defmodule Other do\n  def g(a), do: a\nend\n")
        file("defmodule A.Other do\n  def g(a), do: a\nend\n")
        file("defmodule :callee do\n  def g(a), do: a\nend\n")
        val caller = file(
            """
            defmodule Caller do
              def f, do: Callee.g(1)
              def e, do: Callee.d(1)
              def a, do: :callee.g(1)
              def r, do: Elixir.Other.g(1)
              def m, do: __MODULE__.g(1)
              def v(x), do: x.g(1)
              def h, do: local(1)
              def i, do: hidden(1)
              defp local(a), do: a
            end
            """
        )
        ModuleRootModificationUtil.setModuleSdk(module, null)

        val calls = listOf("Callee.g(1)", "Callee.d(1)", ":callee.g(1)", "Elixir.Other.g(1)", "__MODULE__.g(1)", "x.g(1)", "local(1)", "hidden(1)")
        val answers = calls.associateWith { call ->
            val use = use(caller, call, call)
            val answer = read { ExpanderSource.answer(use, false) }

            answer.found.map { "${name(it)} ${it.uncertain}" } to answer.absence
        }

        assertEquals(
            mapOf(
                "Callee.g(1)" to (listOf("Callee.g/1 INDEX") to Uncertain.NO_EXPANSION),
                "Callee.d(1)" to (listOf("Callee.d/1 INDEX") to Uncertain.NO_EXPANSION),
                ":callee.g(1)" to (listOf(":callee.g/1 INDEX") to Uncertain.NO_EXPANSION),
                "Elixir.Other.g(1)" to (listOf("Other.g/1 INDEX") to Uncertain.NO_EXPANSION),
                "__MODULE__.g(1)" to (emptyList<String>() to Uncertain.NO_EXPANSION),
                "x.g(1)" to (emptyList<String>() to Uncertain.NO_EXPANSION),
                "local(1)" to (listOf("Caller.local/1 INDEX") to Uncertain.NO_EXPANSION),
                "hidden(1)" to (emptyList<String>() to Uncertain.NO_EXPANSION),
            ),
            answers,
        )
    }

    /**
     * With no SDK, a local call and completion read the name index for any module's function, but none of what the
     * compilers add, which Elixir's `import` leaves out; a qualified call still finds it in the module it names.
     */
    fun testWithNoSdkALocalUseReadsNoneOfWhatTheCompilersAdd() {
        val caller = file(
            "defmodule Caller do\n  import :lists\n  def l, do: module_info()\n  def q, do: :lists.module_info()\n" +
                "  def c, do: module_i\nend\n",
        )
        ModuleRootModificationUtil.setModuleSdk(module, null)

        val (found, offered) = withBeamLibrary(project, module, testRootDisposable, "stdlib", legBeam("lists")!!) {
            val found = listOf("l, do: module_info()", "q, do: :lists.module_info()").map { context ->
                val call = context.substringAfter("do: ")

                read { ExpanderSource.answer(use(caller, context, call), false) }.found.map(::name)
            }
            val position = CompletionPosition.OfCall(ExpanderSourceRows.call(caller, "c, do: module_i\n", "module_i"), "module_i")

            found to read { ExpanderSource.visible(position) }.map { it.lookupName }
        }

        assertEquals(emptyList<String>(), found[0])
        assertContainsElements(found[1], ":lists.module_info/0")
        assertDoesntContain(offered, "module_info")
    }

    /** With no SDK, while the IDE indexes, the name index can't be read, so a call has no finds. */
    fun testWithNoSdkWhileIndexingACallHasNoFinds() {
        file("defmodule Callee do\n  def g(a), do: a\nend\n")
        val caller = file("defmodule Caller do\n  def f, do: Callee.g(1)\nend\n")
        ModuleRootModificationUtil.setModuleSdk(module, null)
        val use = use(caller, "Callee.g(1)", "Callee.g(1)")

        val answer = DumbModeTestUtils.computeInDumbModeSynchronously(project) { read { ExpanderSource.answer(use, false) } }

        assertEquals(Answer(emptyList(), Uncertain.NO_EXPANSION), answer)
    }

    /**
     * Highlighting, Quick Documentation and Parameter Info, whose rules take an uncertain answer, get each of a module's
     * several copies; a feature whose rule takes none gets none of them, though the expander finds each.
     */
    fun testOnlyTheFeaturesTakingUncertainAnswersGetSeveralCopies() {
        file("defmodule Twice do\n  def g(a), do: a\nend\n")
        file("defmodule Twice do\n  def g(a), do: a\nend\n")
        val caller = file("defmodule Caller do\n  def f, do: Twice.g(1)\nend\n")
        val use = use(caller, "Twice.g(1)", "Twice.g(1)")

        val (found, stepped) = withExpanderSwitch {
            read {
                ExpanderSource.candidates(use, false).map { it.uncertain } to
                    Feature.entries.associateWith { feature -> Resolved.step(use, false, feature = feature).size }
            }
        }

        assertEquals(listOf(Uncertain.SEVERAL, Uncertain.SEVERAL), found)
        assertEquals(Feature.entries.associateWith { if (it.takesUncertain) 2 else 0 }, stepped)
    }

    /**
     * A delegation in several copies may not be the one Elixir loads, so neither is the target it reaches: only the
     * features taking uncertain answers get the copies.
     */
    fun testOnlyTheFeaturesTakingUncertainAnswersGetADelegationInSeveralCopies() {
        file("defmodule Twice do\n  defdelegate g(a), to: Target\nend\n")
        file("defmodule Twice do\n  defdelegate g(a), to: Target\nend\n")
        file("defmodule Target do\n  def g(a), do: a\nend\n")
        val caller = file("defmodule Caller do\n  def f, do: Twice.g(1)\nend\n")
        val use = use(caller, "Twice.g(1)", "Twice.g(1)")

        val (found, stepped) = withExpanderSwitch {
            read {
                ExpanderSource.candidates(use, false).map { "${it.candidate.reach} ${it.uncertain}" } to
                    Feature.entries.associateWith { feature -> Resolved.step(use, false, feature = feature).size }
            }
        }

        assertEquals(
            listOf("OWN SEVERAL", "DELEGATION_TARGET SEVERAL", "OWN SEVERAL", "DELEGATION_TARGET SEVERAL"),
            found,
        )
        assertEquals(Feature.entries.associateWith { if (it.takesUncertain) 2 else 0 }, stepped)
    }

    /** Past a stop every feature keeps the env's find, marked STOP. */
    fun testEveryFeatureKeepsAFindPastAStop() {
        val file = file(
            """
            defmodule Stopped do
              def kept(a), do: a
              1.f()
              def after_stop, do: kept(1)
            end
            """
        )
        val use = use(file, "kept(1)", "kept(1)")

        val stepped = withExpanderSwitch {
            read { Feature.entries.associateWith { feature -> Resolved.step(use, false, feature = feature).map { it.found.uncertain } } }
        }

        assertEquals(Feature.entries.associateWith { listOf(Uncertain.STOP) }, stepped)
    }

    /**
     * Each name a declaring call writes beyond a clause's own head word, from its module's table: each `defdelegate`
     * head of a list, an EEx function's and an embed's atom, and a clause's `unquote`d atom, quoted or not.
     */
    fun testADeclaringCallWritesTheNamesItsModulesTableHolds() {
        val file = file(WRITER)

        assertEquals(
            mapOf(
                "defdelegate single(a), to: Target, as: :t" to listOf("single FUNCTION null"),
                "defdelegate [first(a), second(a, b)], to: Target" to listOf("first FUNCTION null", "second FUNCTION null"),
                "def unquote(:quoted)(a), do: a" to listOf("quoted FUNCTION null"),
                "def unquote(:\"a b\")(x), do: x" to listOf("\"a b\" FUNCTION null"),
                "defmacro unquote(:quoted_macro)(a), do: a" to listOf("quoted_macro MACRO null"),
                "EEx.function_from_string(:def, :rendered, \"<%= a %>\", [:a])" to listOf("rendered FUNCTION null"),
                "Mix.Generator.embed_template(:page, \"<%= @a %>\")" to listOf("page FUNCTION null"),
                "Mix.Generator.embed_text(:banner, \"Banner\")" to listOf("banner FUNCTION null"),
            ),
            writtenNames(file, WRITER_CALLS),
        )
    }

    /**
     * A name nothing writes as an atom is computed, `defexception` writes none of the names it declares, and a plain
     * clause's word is its own head's.
     */
    fun testADeclaringCallWritesNoNameItComputesOrDoesNotWrite() {
        val file = file(
            """
            defmodule Nameless do
              require EEx

              name = :computed
              def unquote(name)(a), do: a
              EEx.function_from_string(:def, String.to_atom("comp" <> "uted_eex"), "x", [])
              defexception [:message]
              def plain(a), do: a
            end
            """
        )
        val calls = listOf(
            "def unquote(name)(a), do: a",
            "EEx.function_from_string(:def, String.to_atom(\"comp\" <> \"uted_eex\"), \"x\", [])",
            "defexception [:message]",
            "def plain(a), do: a",
        )

        assertEquals(calls.associateWith { emptyList<String>() }, writtenNames(file, calls))
    }

    /**
     * A stopped module's table holds the heads written before the stop. Past it, a `defdelegate` head gets what the
     * name index holds, marked INDEX, and an EEx function's or an embed's atom, which no index holds, nothing.
     */
    fun testPastAStopAWrittenNameIsTheIndexs() {
        val file = file(STOPPED)

        assertEquals(
            mapOf(
                "defdelegate before(a), to: Target" to listOf("before FUNCTION null"),
                "defdelegate after_stop(a), to: Target" to listOf("after_stop FUNCTION INDEX"),
                "EEx.function_from_string(:def, :after_eex, \"x\", [])" to emptyList(),
                "Mix.Generator.embed_text(:after_embed, \"x\")" to emptyList(),
            ),
            writtenNames(file, STOPPED_CALLS),
        )
    }

    /** With no SDK no table is read, so each written name is what the name index holds at its head, marked INDEX. */
    fun testWithNoSdkAWrittenNameIsTheIndexs() {
        val file = file(WRITER)
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals(
            mapOf(
                "defdelegate single(a), to: Target, as: :t" to listOf("single FUNCTION INDEX"),
                "defdelegate [first(a), second(a, b)], to: Target" to listOf("first FUNCTION INDEX", "second FUNCTION INDEX"),
                "def unquote(:quoted)(a), do: a" to listOf("quoted FUNCTION INDEX"),
                "def unquote(:\"a b\")(x), do: x" to listOf("\"a b\" FUNCTION INDEX"),
                "defmacro unquote(:quoted_macro)(a), do: a" to listOf("quoted_macro MACRO INDEX"),
                "EEx.function_from_string(:def, :rendered, \"<%= a %>\", [:a])" to emptyList(),
                "Mix.Generator.embed_template(:page, \"<%= @a %>\")" to emptyList(),
                "Mix.Generator.embed_text(:banner, \"Banner\")" to emptyList(),
            ),
            writtenNames(file, WRITER_CALLS),
        )
    }

    /** With no SDK, while the IDE indexes, the name index can't be read, so a declaring call writes no name. */
    fun testWithNoSdkWhileIndexingADeclaringCallWritesNoName() {
        val file = file(WRITER)
        ModuleRootModificationUtil.setModuleSdk(module, null)

        val written = DumbModeTestUtils.computeInDumbModeSynchronously(project) { writtenNames(file, WRITER_CALLS) }

        assertEquals(WRITER_CALLS.associateWith { emptyList<String>() }, written)
    }

    /** The walk colours a clause's own head word alone, so it gives no written name. */
    fun testTheWalkWritesNoName() {
        val file = file(WRITER)

        assertEquals(WRITER_CALLS.associateWith { emptyList<String>() }, writtenNames(file, WRITER_CALLS, LegacyWalkSource))
    }

    /**
     * A written name the table holds reaches every feature; one the index holds past a stop, marked INDEX, only the
     * features whose rules take an uncertain answer.
     */
    fun testOnlyTheFeaturesTakingUncertainAnswersGetAWrittenNameTheIndexHolds() {
        val file = file(STOPPED)
        val calls = STOPPED_CALLS.take(2).map { ExpanderSourceRows.call(file, it, it) }

        val (marks, taken) = withExpanderSwitch {
            read {
                calls.map { call -> ExpanderSource.writtenNames(call).map { it.uncertain } } to
                    calls.map { call -> Feature.entries.associateWith { Resolved.writtenNames(call, it).size } }
            }
        }

        assertEquals(listOf(listOf(null), listOf(Uncertain.INDEX)), marks)
        assertEquals(
            listOf(
                Feature.entries.associateWith { 1 },
                Feature.entries.associateWith { if (it.takesUncertain) 1 else 0 },
            ),
            taken,
        )
    }

    /**
     * With the setting alone only highlighting, Quick Documentation, Parameter Info and the references inspection ask
     * the expander, so every other feature gets the walk's none.
     */
    fun testWithTheSettingOnlyTheExpandersFeaturesGetAWrittenNameWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        val file = file(STOPPED)
        val before = STOPPED_CALLS.first().let { ExpanderSourceRows.call(file, it, it) }

        val taken = read { Feature.entries.associateWith { Resolved.writtenNames(before, it).size } }

        assertEquals(Feature.entries.associateWith { if (it in EXPANDER_FEATURES) 1 else 0 }, taken)
    }

    /**
     * A remote macro is callable only where its module is required, by the rule the expansion applies to the use's
     * kind. Code a `quote` returns is decided where it is injected, so there it counts as required.
     */
    fun testARemoteMacroIsUnrequiredWhereItsModuleIsNotRequired() {
        data class Row(val id: String, val body: String, val call: String, val expected: String)

        val unrequiredCapture = if (UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(legLevel())) "UNREQUIRED" else "VALID"
        val rows = listOf(
            Row("body", "  Mod.mac(1)", "Mod.mac(1)", "UNREQUIRED"),
            Row("def", "  def r, do: Mod.mac(1)", "Mod.mac(1)", "UNREQUIRED"),
            Row("require after", "  def r, do: Mod.mac(1)\n  require Mod", "Mod.mac(1)", "UNREQUIRED"),
            Row("require before", "  require Mod\n  def r, do: Mod.mac(1)", "Mod.mac(1)", "VALID"),
            Row("require as", "  require Mod, as: M\n  def r, do: M.mac(1)", "M.mac(1)", "VALID"),
            Row("import", "  import Mod\n  def r, do: Mod.mac(1)", "Mod.mac(1)", "VALID"),
            Row("import only", "  import Mod, only: [f: 1]\n  def r, do: Mod.mac(1)", "Mod.mac(1)", "VALID"),
            Row("default require", "  @v Application.compile_env(:app, :key)", "Application.compile_env(:app, :key)", "VALID"),
            Row("capture", "  def r, do: &Mod.mac/1", "&Mod.mac", unrequiredCapture),
            Row("capture required", "  require Mod\n  def r, do: &Mod.mac/1", "&Mod.mac", "VALID"),
            Row("capture self", "  defmacro mac(x), do: x\n  def r, do: &__MODULE__.mac/1", "&__MODULE__.mac", "UNREQUIRED"),
            // Elixir raises: a module can't call a macro it defines. A miss, never a false report.
            Row("self", "  defmacro mac(x), do: x\n  def r, do: __MODULE__.mac(1)", "__MODULE__.mac(1)", "VALID"),
            // Elixir raises where `Q.q()` injects `Mod.mac(1)`, which nothing written there names. A miss.
            Row("quote injected", "  require Q\n  def r, do: Q.q()", "Q.q()", "VALID"),
            Row("quoted", "  defmacro q, do: quote(do: Mod.mac(1))", "Mod.mac(1)", "VALID"),
            Row("quoted require inside", "  defmacro q, do: quote(do: (require Mod; Mod.mac(1)))", "Mod.mac(1)", "VALID"),
            Row("quoted in def", "  def r, do: quote(do: Mod.mac(1))", "Mod.mac(1)", "VALID"),
            Row("quoted logger", "  defmacro q, do: quote(do: (require Logger; Logger.debug(\"x\")))", "Logger.debug(\"x\")", "VALID"),
            Row("quoted, callers require", "  defmacro q, do: quote(do: Mod.mac(1))", "Mod.mac(1)", "VALID"),
        )
        val called = rows.indexOfFirst { it.id == "quoted, callers require" }
        val callers = "defmodule D do\n  require Mod\n  require C$called\n  def r, do: C$called.q()\nend\n"
        val files = files(
            listOf(UNREQUIRED_MACROS) +
                rows.mapIndexed { i, row -> "defmodule C$i do\n${row.body}\nend\n" + if (i == called) callers else "" },
        )
        val quoteInjected = use(files[0], "quote(do: Mod.mac(1))", "Mod.mac(1)")

        val answers = read {
            rows.withIndex().associate { (i, row) ->
                val call = row.call
                val use = if (call.startsWith("&")) {
                    Use.capture(ExpanderSourceRows.call(files[i + 1], call, call.drop(1)), 1)!!
                } else {
                    use(files[i + 1], call, call)
                }

                row.id to applicabilities(use)
            } + ("quote injected, at the quote" to applicabilities(quoteInjected))
        }

        assertEquals(
            rows.associate { it.id to it.expected } + ("quote injected, at the quote" to "VALID"),
            answers,
        )
    }

    /**
     * With the setting on, the features that walk keep their own applicability, the walk knowing nothing of `require`:
     * an unrequired macro is valid to them.
     */
    fun testWithTheSettingOnOnlyTheExpandersFeaturesKnowAMacroIsUnrequired() {
        enableExpander(testRootDisposable)
        val file = file(
            UNREQUIRED_MACROS +
                "defmodule Unrequired do\n  def r, do: Mod.mac(1)\nend\n" +
                "defmodule RequiredAs do\n  require Mod, as: M\n  def r, do: M.mac(1)\nend\n",
        )
        val unrequired = use(file, "def r, do: Mod.mac(1)", "Mod.mac(1)")
        val requiredAs = use(file, "def r, do: M.mac(1)", "M.mac(1)")

        val answers = ExpanderSourceRows.withoutExpanderSwitch {
            read {
                listOf(unrequired, requiredAs).map { use ->
                    Feature.entries.associateWith { feature ->
                        Resolved.step(use, false, feature = feature).joinToString { it.found.candidate.applicability.name }
                    }
                }
            }
        }

        assertEquals(
            listOf(
                Feature.entries.associateWith { if (it in EXPANDER_FEATURES) "UNREQUIRED" else "VALID" },
                Feature.entries.associateWith { "VALID" },
            ),
            answers,
        )
    }

    /** The applicabilities [ExpanderSource] answers at [use], each once, leaving out the clauses at other arities. */
    private fun applicabilities(use: Use): String =
        ExpanderSource.candidates(use, false)
            .map { it.candidate.applicability }
            .filter { it != Applicability.WRONG_ARITY }
            .distinct()
            .joinToString { it.name }

    /** A `.beam`'s definition is declared by its module as the module index names it, without `inspect`'s quotes. */
    fun testABeamsDefinitionIsDeclaredByItsModulesIndexName() {
        val ebin = File("testData/org/elixir_lang/beam/elixir_prefixed_atom_module/ebin").absoluteFile
        val file = file("defmodule Asker do\n  def f, do: :\"Elixir.foo\".hello()\nend")
        val use = use(file, ":\"Elixir.foo\".hello()", ":\"Elixir.foo\".hello()")

        val modules = WalkTestSupport.withLibrary(project, module, testRootDisposable, "elixir_prefixed_atom_module", ebin) {
            read { ExpanderSource.candidates(use, false).map { it.declaringModuleName() } }
        }

        assertEquals(listOf(":Elixir.foo"), modules)
    }

    /**
     * The issue's shape: a `use` after a stop imports a `defp/2` macro in place of `Kernel`'s, so past the stop `defp`
     * answers `Kernel.defp/2` from the env at the stop and every other `defp/2` the index holds.
     */
    fun testPastAStopTheIndexGivesWhatAUseAfterTheStopMayImport() {
        val file = file(
            """
            defmodule Defs do
              defmacro __using__(_) do
                quote do
                  import Kernel, except: [defp: 2]
                  import Defs, only: [defp: 2]
                end
              end

              defmacro defp(call, expr), do: quote(do: Kernel.defp(unquote(call), unquote(expr)))
            end

            defmodule User do
              1.f()
              use Defs
              defp go(a), do: a
            end
            """
        )

        assertEquals(
            """
            Kernel.defp/1 IMPLICIT_IMPORT WRONG_ARITY via [] STOP
            Kernel.defp/2 IMPLICIT_IMPORT VALID via [] STOP
            :elixir_bootstrap.defp/2 INDEXED VALID via [] INDEX
            Defs.defp/2 INDEXED VALID via [] line 9 INDEX
            """.trimIndent(),
            candidates(file, "defp go(a), do: a", "defp go(a), do: a"),
        )
    }

    /** The index gives a private definition only in the module the use is in, where a local call reaches it. */
    fun testPastAStopTheIndexGivesAPrivateDefinitionOnlyInTheUsesModule() {
        val file = file(
            """
            defmodule Other do
              defp secret(a), do: a
            end

            defmodule User do
              1.f()
              def go, do: secret(1)
              def again, do: later(1)
              defp later(a), do: a
            end
            """
        )

        assertEquals(
            listOf("", "User.later/1 INDEXED VALID via [] line 9 INDEX"),
            listOf(candidates(file, "secret(1)", "secret(1)"), candidates(file, "later(1)", "later(1)")),
        )
    }

    /** Past a stop the index gives a function at every arity, local or remote, so a call at an arity it doesn't take has it as a near miss. */
    fun testPastAStopTheIndexGivesAFunctionAtEveryArity() {
        val file = file(
            """
            defmodule Some.Processor do
              def process(item, opts), do: {item, opts}
            end

            defmodule User do
              1.f()
              alias Some.Processor

              def go(a), do: heap(a, a, a)
              def again(x), do: Processor.process(x, x, x)
              def heap(a), do: a
            end
            """
        )

        assertEquals(
            listOf(
                "User.heap/1 INDEXED WRONG_ARITY via [] line 11 INDEX",
                "Some.Processor.process/2 INDEXED WRONG_ARITY via [] line 2 INDEX",
            ),
            listOf(candidates(file, "heap(a, a, a)", "heap(a, a, a)"), candidates(file, "Processor.process(x, x, x)", "Processor.process(x, x, x)")),
        )
    }

    /** A `def` in a `quote` defines nothing in the module the `quote` is in, so the index gives none. */
    fun testPastAStopTheIndexGivesNoDefinitionInAQuote() {
        val file = file(
            """
            defmodule Q do
              defmacro make do
                quote do
                  def quoted_here(a), do: a
                end
              end
            end

            defmodule User do
              1.f()
              def go, do: quoted_here(1)
            end
            """
        )

        assertEquals("", candidates(file, "quoted_here(1)", "quoted_here(1)"))
    }

    /**
     * A `defdelegate` a module-level `case`, `for`, `unless`, `if` or `else` writes delegates as one in the module's
     * body does, so a use of it reaches its target, as the walk does.
     */
    fun testADelegationUnderAModuleLevelBranchReachesItsTarget() {
        val answers = BRANCHES.flatMap { (branch, opening) ->
            val file = file(
                buildList {
                    addAll(listOf("defmodule Target$branch do", "  def snoc(q, x), do: {q, x}", "end", "", "defmodule Delegating$branch do"))
                    opening.mapTo(this) { "  $it" }
                    addAll(listOf("    defdelegate snoc(q, x), to: Target$branch", "  end", "", "  def local(a, b), do: snoc(a, b)", "end", ""))
                    addAll(listOf("defmodule Caller$branch do", "  def remote(a, b), do: Delegating$branch.snoc(a, b)", "end"))
                }.joinToString("\n")
            )

            listOf("do: snoc(a, b)" to "snoc(a, b)", "Delegating$branch.snoc(a, b)" to "Delegating$branch.snoc(a, b)").map { (context, call) ->
                val use = use(file, context, call)
                val render = { source: CandidateSource -> renderPreferred(read { preferred(use, source.candidates(use, false), false) }) }

                Triple("$branch $call", render(LegacyWalkSource), render(ExpanderSource))
            }
        }

        answers.forEach { (at, walk, _) -> assertTrue("$at: the walk reaches the target:\n$walk", "  Target" in walk) }
        assertEquals(answers.joinToString("\n") { (at, walk, _) -> "$at\n$walk" }, answers.joinToString("\n") { (at, _, expander) -> "$at\n$expander" })
    }

    /**
     * A module-level `for` defines a delegation clause for each iteration, so each clause delegates to that iteration's
     * target.
     */
    fun testEachIterationOfAModuleLevelForDelegatesToItsOwnTarget() {
        val file = file(
            """
            defmodule First do
              def snoc(q, x), do: {q, x}
            end

            defmodule Second do
              def snoc(q, x), do: {x, q}
            end

            defmodule Delegating do
              for target <- [First, Second] do
                defdelegate snoc(q, x), to: target
              end
            end

            defmodule Caller do
              def go(a, b), do: Delegating.snoc(a, b)
            end
            """
        )
        val use = use(file, "Delegating.snoc(a, b)", "Delegating.snoc(a, b)")

        assertEquals(
            listOf("First.snoc/2", "Second.snoc/2"),
            read { preferred(use, ExpanderSource.candidates(use, false), false) }.flatMap { it.delegatedTo }.map(::name).distinct(),
        )
    }

    /** A `def` and a `defstruct` under a module-level branch define in the module, as Elixir does. */
    fun testADefinitionAndAStructUnderAModuleLevelBranchAreDefined() {
        val answers = BRANCHES.map { (branch, opening) ->
            val file = file(
                buildList {
                    add("defmodule Defining$branch do")
                    opening.mapTo(this) { "  $it" }
                    addAll(listOf("    defstruct [:a]", "    def f(x), do: x", "  end", "end", ""))
                    addAll(listOf("defmodule Caller$branch do", "  def go, do: {Defining$branch.f(1), Defining$branch.__struct__()}", "end"))
                }.joinToString("\n")
            )

            listOf("Defining$branch.f(1)", "Defining$branch.__struct__()").joinToString("\n") { call ->
                candidates(file, call, call).substringBefore(" via")
            }
        }

        assertEquals(
            BRANCHES.keys.map { branch -> "Defining$branch.f/1 OWN VALID\nDefining$branch.__struct__/0 OWN VALID" },
            answers,
        )
    }

    /** A `defimpl` for several modules defines its functions in each, so the index gives one for each. */
    fun testPastAStopTheIndexGivesADefimplsDefinitionInEachModuleItIsFor() {
        val file = file(
            """
            defprotocol Measured do
              def p_measure(x)
            end

            defimpl Measured, for: [Atom, Integer] do
              def p_measure(_), do: 1
            end

            defmodule User do
              1.f()
              def go, do: p_measure(1)
            end
            """
        )

        assertEquals(
            """
            Measured.p_measure/1 INDEXED VALID via [] line 2 INDEX
            Measured.Atom.p_measure/1 INDEXED VALID via [] line 6 INDEX
            Measured.Integer.p_measure/1 INDEXED VALID via [] line 6 INDEX
            """.trimIndent(),
            candidates(file, "p_measure(1)", "p_measure(1)"),
        )
    }

    /**
     * A `defimpl` for several modules writes its clauses in each, so Parameter Info names each module's function by
     * the signature Elixir records from its clauses, from within the `defimpl` and from outside it, as the walk does.
     */
    fun testParameterInfoNamesTheParametersOfADefimplForSeveralModules() {
        val file = file(
            """
            defprotocol Placed do
              def f(x)
            end

            defimpl Placed, for: [Atom, Integer] do
              def f([]), do: []
              def f(list), do: list
              def run(x), do: f(x)
            end

            defmodule Caller do
              def go, do: Placed.Integer.f(1)
            end
            """
        )

        val calls = listOf("do: f(x)" to "f(x)", "Placed.Integer.f(1)" to "Placed.Integer.f(1)")
        val parameters = { use: Use ->
            read { signatures(Resolved.step(use, true, feature = Feature.PARAMETER_INFO)).map(Signature::parameters) }
        }
        val answers = calls.associate { (context, call) ->
            val use = use(file, context, call)

            call to (parameters(use) to withExpanderSwitch { parameters(use) })
        }

        assertEquals(calls.associate { (_, call) -> call to (listOf(listOf("list")) to listOf(listOf("list"))) }, answers)
    }

    /** A library's source and its `.beam` define one function, so the index gives it once. */
    fun testPastAStopTheIndexGivesALibrarysSourceAndBeamOnce() {
        val library = File("testData/org/elixir_lang/beam/elixir_prefixed_atom_module").absoluteFile
        val file = file("defmodule Asker do\n  1.f()\n  def f, do: hello()\nend")
        val use = use(file, "hello()", "hello()")

        val found = WalkTestSupport.withLibrary(project, module, testRootDisposable, "elixir_prefixed_atom_module", library) {
            read {
                ExpanderSource.candidates(use, false).filter { isUnder(it, library) }
                    .map { "${name(it)} ${it.candidate.reach} ${it.uncertain}" }
            }
        }

        assertEquals(listOf(":Elixir.foo.hello/0 INDEXED INDEX"), found)
    }

    /** The index names a `.beam`'s module as the env does, so it repeats no find the env gives. */
    fun testPastAStopTheIndexRepeatsNoFindOfABeamTheEnvImports() {
        val ebin = File("testData/org/elixir_lang/beam/elixir_prefixed_atom_module/ebin").absoluteFile
        val file = file("defmodule Asker do\n  import :\"Elixir.foo\"\n  1.f()\n  def f, do: hello()\nend")
        val use = use(file, "hello()", "hello()")

        val found = WalkTestSupport.withLibrary(project, module, testRootDisposable, "elixir_prefixed_atom_module", ebin) {
            read {
                ExpanderSource.candidates(use, false).filter { isUnder(it, ebin) }
                    .map { "${name(it)} ${it.candidate.reach} ${it.uncertain}" }
            }
        }

        assertEquals(listOf(":Elixir.foo.hello/0 IMPORT STOP"), found)
    }

    /** The index is read once for a name, whatever it holds of it, and not again while nothing changes. */
    fun testTheIndexIsQueriedOnceForANameWhileNothingChanges() {
        val file = file(
            """
            defmodule One do
              def counted(a), do: a
            end

            defmodule Two do
              def counted(a), do: a
            end

            defmodule User do
              1.f()
              def go, do: counted(1)
            end
            """
        )
        val use = use(file, "counted(1)", "counted(1)")

        val queries = read {
            ExpanderSource.Probe.reset()
            ExpanderSource.Probe.counting {
                ExpanderSource.candidates(use, false)
                ExpanderSource.candidates(use, false)
            }
            ExpanderSource.Probe.snapshot().getValue(ExpanderSource.Probe.Counter.INDEX_QUERIES)
        }

        assertEquals(1L, queries)
    }

    /** A `.beam` rewritten in place gives the index's definitions it now has, not those it had. */
    fun testPastAStopTheIndexGivesWhatABeamRewrittenInPlaceNowDefines() {
        val source = "defmodule Asker do\n  1.f()\n  def go, do: {f(), g()}\nend"
        val (before, after) = rewrittenInPlace(source, "{f(), g()}", "f()", "g()")

        assertEquals(listOf("LoadedCopy.Dep.f/0"), before)
        assertEquals(listOf("LoadedCopy.Dep.g/0"), after)
    }

    /** A call into a compiled module whose `.beam` is rewritten in place answers what the `.beam` now defines. */
    fun testACompiledModuleRewrittenInPlaceAnswersWhatItNowDefines() {
        val tuple = "{LoadedCopy.Dep.f(), LoadedCopy.Dep.g()}"
        val source = "defmodule Asker do\n  def go, do: $tuple\nend"

        val (before, after) = rewrittenInPlace(source, tuple, "LoadedCopy.Dep.f()", "LoadedCopy.Dep.g()") { ask ->
            ExpanderSource.Probe.reset()
            ExpanderSource.Probe.counting(ask).also {
                assertTrue(
                    "the first ask looks the module up",
                    ExpanderSource.Probe.snapshot().getValue(ExpanderSource.Probe.Counter.MODULE_LOOKUPS) >= 1,
                )
            }
        }

        assertEquals(listOf("LoadedCopy.Dep.f/0"), before)
        assertEquals(listOf("LoadedCopy.Dep.g/0"), after)
    }

    /**
     * What [f] and [g], in [tuple] in [source], find of `LoadedCopy.Dep` before and after its `.beam` is rewritten in
     * place from defining `f/0` to defining `g/0`; [first] makes the first ask.
     */
    private fun rewrittenInPlace(
        source: String,
        tuple: String,
        f: String,
        g: String,
        first: (ask: () -> List<String>) -> List<String> = { it() },
    ): Pair<List<String>, List<String>> {
        val beam = File("testData/org/elixir_lang/expander/loaded_copy/Elixir.LoadedCopy.Dep.beam")
        val file = file(source)
        val uses = listOf(use(file, tuple, f), use(file, tuple, g))

        return withBeamLibrary(project, module, testRootDisposable, "rewritten", beam) { root ->
            val ask = {
                uses.flatMap { use ->
                    read { ExpanderSource.candidates(use, false).map(::name).filter { it.startsWith("LoadedCopy.Dep.") } }
                }
            }
            val before = first(ask)
            val rebuilt = File("testData/org/elixir_lang/expander/loaded_copy/changed/${beam.name}").readBytes()
            WriteAction.runAndWait<Throwable> { root.findChild(beam.name)!!.setBinaryContent(rebuilt) }
            IndexingTestUtil.waitUntilIndexesAreReady(project)

            before to ask()
        }
    }

    /** A definition at another arity, before the module's opaque call, leaves the index's definitions after it. */
    fun testAQualifiedCallFindingOnlyAnotherArityGetsTheIndexsDefinitions() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Target do
              require M
              def f(a), do: a
              M.m()
              def f(a, b), do: {a, b}
            end

            defmodule Caller do
              def g, do: Target.f(1, 2)
            end
            """
        )

        assertEquals(
            "Target.f/1 OWN WRONG_ARITY via [] line 7\nTarget.f/2 INDEXED VALID via [] line 9 INDEX",
            candidates(file, "Target.f(1, 2)", "Target.f(1, 2)"),
        )
    }

    /**
     * A qualified call into a module whose definitions aren't known to its end, finding nothing there, gets the index's
     * definitions of the name in that module; a delegation into it, which finds its own head, gets none.
     */
    fun testAQualifiedCallIntoAModuleNotKnownToItsEndGetsItsIndexedDefinitions() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Target do
              require M
              M.m()
              def later(a), do: a
            end

            defmodule Delegator do
              defdelegate later(a), to: Target
            end

            defmodule Caller do
              def direct, do: Target.later(1)
              def delegated, do: Delegator.later(1)
            end
            """
        )

        assertEquals(
            listOf("Target.later/1 INDEXED VALID via [] line 8 INDEX", "Delegator.later/1 OWN VALID via [] line 12"),
            listOf(
                candidates(file, "Target.later(1)", "Target.later(1)"),
                candidates(file, "Delegator.later(1)", "Delegator.later(1)"),
            ),
        )
    }

    /**
     * A link into a module whose definitions aren't known to its end, finding nothing there, gets the index's
     * definitions of the name in that module, as a call does: from another module, as a qualified call; from the
     * module itself, as a local one.
     */
    fun testALinkIntoAModuleNotKnownToItsEndGetsItsIndexedDefinitions() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Target do
              @moduledoc "See `later/1`."
              require M
              M.m()
              def later(a), do: a
            end

            defmodule Linker do
              @moduledoc "See `Target.later/1`."
            end
            """
        )
        val (target, linker) = modulars(file, "defmodule Target", "defmodule Linker")

        assertEquals(
            rows(
                "remote" to "Target.later/1 INDEXED VALID via [] line 9 INDEX",
                "own" to "Target.later/1 INDEXED VALID via [] line 9 INDEX",
            ),
            rows(
                "remote" to ExpanderSourceRows.candidates(read { Use.link(linker, target, "later", 1) }),
                "own" to ExpanderSourceRows.candidates(read { Use.link(target, target, "later", 1) }),
            ),
        )
    }

    /**
     * Elixir loads none of a module whose body raised, yet a link from the module itself reads the definitions it held at
     * the raise, each marked as past a stop, and never answers that it defines nothing.
     */
    fun testALinkFromAModuleWhoseBodyRaisedFindsWhatItHeldMarked() {
        val file = file(
            """
            defmodule Sums do
              def sum([], acc), do: acc
              def sum(a, b, c), do: a + b + c
              defoverridable nope: 0
            end
            """
        )
        val (sums) = modulars(file, "defmodule Sums")
        val use = read { Use.link(sums, sums, "sum", 2) }

        assertEquals(
            rows("found" to "Sums.sum/2 OWN VALID via [] line 2 STOP\nSums.sum/3 OWN WRONG_ARITY via [] line 3 STOP", "absence" to "MODULE"),
            rows("found" to ExpanderSourceRows.candidates(use), "absence" to absence(use)),
        )
    }

    /**
     * A link from another module to one whose body has an undefined variable waits on it compiling, as past a stop.
     */
    fun testALinkFromAnotherModuleToOneWithAnUndefinedVariableFindsItsFunctionsMarked() {
        val file = file(
            """
            defmodule Sums do
              def sum([], acc), do: acc
              def sum(a, b, c), do: a + b + c
              def go, do: su
            end

            defmodule Linker do
              @moduledoc "See `Sums.sum/2`."
            end
            """
        )
        val (sums, linker) = modulars(file, "defmodule Sums", "defmodule Linker")

        assertEquals(
            "Sums.sum/2 OWN VALID via [] line 2 STOP\nSums.sum/3 OWN WRONG_ARITY via [] line 3 STOP",
            ExpanderSourceRows.candidates(read { Use.link(linker, sums, "sum", 2) }),
        )
    }

    /** A link from another module to the callbacks of one with an undefined variable finds them marked, as its functions are. */
    fun testALinkFromAnotherModuleToTheCallbacksOfOneWithAnUndefinedVariableFindsThemMarked() {
        val file = file(
            """
            defmodule Sums do
              @callback sum(term) :: term
              def go, do: su
            end

            defmodule Linker do
              @moduledoc "See `c:Sums.sum/1` and `c:Sums.later/1`."
            end
            """
        )
        val (sums, linker) = modulars(file, "defmodule Sums", "defmodule Linker")
        val (sum, later) = read { listOf(Use.link(linker, sums, "sum", 1), Use.link(linker, sums, "later", 1)) }

        assertEquals(
            rows("sum" to "sum STOP", "later" to "STOP"),
            rows("sum" to callbacksFound(sum, ExpanderSource), "later" to absence(later)),
        )
    }

    /**
     * A half-typed name in one function, an undefined variable, leaves a link from its module finding the others: Elixir
     * stores every definition before it reports it, so they are known.
     */
    fun testALinkFromAModuleWithAnUndefinedVariableFindsItsOtherFunctions() {
        val file = file(
            """
            defmodule Sums do
              def sum([], acc), do: acc
              def sum(a, b, c), do: a + b + c
              def go, do: su
            end
            """
        )
        val (sums) = modulars(file, "defmodule Sums")

        assertEquals(
            "Sums.sum/2 OWN VALID via [] line 2\nSums.sum/3 OWN WRONG_ARITY via [] line 3",
            ExpanderSourceRows.candidates(read { Use.link(sums, sums, "sum", 2) }),
        )
    }

    /**
     * Elixir loads no module whose body raises, but a caller waits on it compiling, so a qualified call into it, before
     * or past a stop, gets what its body held, marked.
     */
    fun testAQualifiedCallIntoAModuleElixirLoadsNoneOfGetsWhatItHeldMarked() {
        file(
            """
            defmodule Gone do
              def x(a), do: a
              1.f()
            end
            """
        )
        val caller = file(
            """
            defmodule Caller do
              def reached, do: Gone.x(1)
              1.f()
              def past, do: Gone.x(2)
            end
            """
        )

        assertEquals(
            listOf("Gone.x/1 OWN VALID via [] line 2 STOP", "Gone.x/1 OWN VALID via [] line 2 STOP"),
            listOf(candidates(caller, "Gone.x(1)", "Gone.x(1)"), candidates(caller, "Gone.x(2)", "Gone.x(2)")),
        )
    }

    /**
     * A module nested in one Elixir loads none of is outside it, so its qualified call into the outer module gets what
     * the outer body held, marked, as a caller in another file does.
     */
    fun testANestedModulesCallIntoTheModuleAroundItThatElixirLoadsNoneOfGetsWhatItHeldMarked() {
        val file = file(
            """
            defmodule Outer do
              def x(a), do: a

              defmodule Inner do
                def run, do: Outer.x(1)
              end

              def g, do: __STACKTRACE__
            end
            """
        )

        assertEquals("Outer.x/1 OWN VALID via [] line 2 STOP", candidates(file, "Outer.x(1)", "Outer.x(1)"))
    }

    /**
     * The env at a stop has no `alias` written after it, so past the stop a qualifier may name any module whose name
     * ends in it as written: `alias A.B` and `alias A.{B, C}` are found by their last segment, `alias A.B, as: D` by
     * no name the module has.
     */
    fun testPastAStopAQualifierGetsTheIndexsDefinitionsInEachModuleEndingInIt() {
        val file = file(
            """
            defmodule Aliased.B do
              def b_f(a), do: a
              defp b_p(a), do: a
            end

            defmodule Aliased.C do
              def c_f(a), do: a
            end

            defmodule User do
              1.f()
              alias Aliased.B
              alias Aliased.{C}
              alias Aliased.B, as: D
              def b, do: B.b_f(1)
              def c, do: C.c_f(1)
              def d, do: D.b_f(2)
              def p, do: B.b_p(1)
            end
            """
        )

        assertEquals(
            listOf(
                "Aliased.B.b_f/1 INDEXED VALID via [] line 2 INDEX",
                "Aliased.C.c_f/1 INDEXED VALID via [] line 7 INDEX",
                "",
                "",
            ),
            listOf(
                candidates(file, "B.b_f(1)", "B.b_f(1)"),
                candidates(file, "C.c_f(1)", "C.c_f(1)"),
                candidates(file, "D.b_f(2)", "D.b_f(2)"),
                candidates(file, "B.b_p(1)", "B.b_p(1)"),
            ),
        )
    }

    /**
     * An `alias` written after a stop may also undo one before it, as `alias Foo` drops `alias A.Foo`, so past the stop
     * the qualifier may name the module whose whole name it is.
     */
    fun testPastAStopAQualifierGetsTheIndexsDefinitionsInTheModuleItNamesAsWritten() {
        val file = file(
            """
            defmodule Foo do
              def f(a), do: a
            end

            defmodule A.Foo do
            end

            defmodule User do
              alias A.Foo
              1.f()
              alias Foo
              def go, do: Foo.f(1)
            end
            """
        )

        assertEquals("Foo.f/1 INDEXED VALID via [] line 2 INDEX", candidates(file, "Foo.f(1)", "Foo.f(1)"))
    }

    /**
     * No `alias` rewrites a qualifier headed by `__MODULE__`, so past a stop it names only the module under the module
     * itself, not one whose name ends in it, though no module of that name is compiled before the stop.
     */
    fun testPastAStopAModuleQualifiedQualifierGetsTheIndexsDefinitionsOnlyUnderTheModule() {
        val file = file(
            """
            defmodule User do
              1.f()
              def go, do: __MODULE__.Child.f(1)
            end

            defmodule User.Child do
              def f(a), do: a
            end

            defmodule A.User.Child do
              def f(a), do: a
            end
            """
        )

        assertEquals(
            "User.Child.f/1 INDEXED VALID via [] line 7 INDEX",
            candidates(file, "__MODULE__.Child.f(1)", "__MODULE__.Child.f(1)")
        )
    }

    /** A `defdelegate` defines the function each of its heads names, so past a stop the index gives the head. */
    fun testPastAStopTheIndexGivesADelegationsHead() {
        val file = file(
            """
            defmodule Callee do
              defdelegate delegated(a), to: Target, as: :g
            end

            defmodule User do
              1.f()
              def go, do: delegated(1)
            end
            """
        )

        assertEquals("Callee.delegated/1 INDEXED VALID via [] line 2 INDEX", candidates(file, "delegated(1)", "delegated(1)"))
    }

    /**
     * On reached code in a module whose run stopped, what the module defines after the stop is unknown, so a local call
     * also gets the index's definitions of the name in that module, private ones too, and in no other.
     */
    fun testAUseBeforeItsModulesStopGetsTheIndexsDefinitionsInItsModule() {
        val file = file(
            """
            defmodule Engine do
              def go, do: changed(1, 2, 3)
              def hide, do: hidden(1)
              1.f()
              def changed(a, b, c), do: {a, b, c}
              defp hidden(a), do: a
            end

            defmodule Other do
              def changed(a, b, c), do: {c, b, a}
            end
            """
        )

        assertEquals(
            listOf(
                "Engine.changed/3 INDEXED VALID via [] line 5 INDEX",
                "Engine.hidden/1 INDEXED VALID via [] line 6 INDEX",
            ),
            listOf(
                candidates(file, "changed(1, 2, 3)", "changed(1, 2, 3)"),
                candidates(file, "hidden(1)", "hidden(1)"),
            ),
        )
    }

    /**
     * Past a stop, an MFA whose arity isn't a literal names each arity the name index holds of the function, as Elixir
     * has one function of each arity.
     */
    fun testPastAStopAnMfaOfAnyArityNamesEachArityTheIndexHolds() {
        val file = file(
            """
            defmodule Foo do
              def g(x), do: x
            end

            defmodule Some.Processor do
              def process(item), do: item
              def process(item, opts), do: {item, opts}
            end

            defmodule Caller do
              import Foo, only: [Foo, g: 1]
              alias Some.Processor

              def calls(n), do: {Processor, :process, n}
            end
            """
        )

        assertEquals(
            "Some.Processor.process/1 INDEXED OPAQUE via [] line 6 INDEX\n" +
                "Some.Processor.process/2 INDEXED OPAQUE via [] line 7 INDEX",
            ExpanderSourceRows.candidates(mfa(file, "{Processor, :process, n}")),
        )
    }

    /** A `@spec` head names what its own module defines of its name. */
    fun testASpecHeadNamesItsModulesDefinitions() {
        val file = file(
            """
            defmodule Specced do
              @spec f(integer) :: integer
              def f(x), do: x
              def f(x, y), do: x + y
            end
            """
        )
        val use = specification(file)

        assertAnswersAsTheWalk(
            use,
            """
            Specced.f/1 OWN VALID via [] line 3
            Specced.f/2 OWN WRONG_ARITY via [] line 4
            """,
        )
    }

    /** A `@spec` head in a module whose definitions aren't known to its end gets the index's definitions of its name there. */
    fun testASpecHeadInAModuleNotKnownToItsEndGetsItsIndexedDefinitions() {
        val file = file(
            """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Specced do
              require M
              M.m()
              @spec f(integer) :: integer
              def f(x), do: x
            end
            """
        )

        assertEquals("Specced.f/1 INDEXED VALID via [] line 9 INDEX", ExpanderSourceRows.candidates(specification(file)))
    }

    /** An MFA names what its module defines of its name: at a literal arity as a call of it; at any other, undecided. */
    fun testAnMfaNamesItsModulesDefinitions() {
        val file = file(
            """
            defmodule Target do
              def t(a), do: a
            end

            defmodule Caller do
              def literal, do: {Target, :t, 1}
              def any(n), do: {Target, :t, n}
              def applied, do: apply(Target, :u, [1])
            end
            """
        )

        assertEquals(
            listOf("Target.t/1 OWN VALID via [] line 2", "Target.t/1 OWN OPAQUE via [] line 2", ""),
            listOf("{Target, :t, 1}", "{Target, :t, n}", "apply(Target, :u, [1])").map { context ->
                val use = mfa(file, context)
                val expander = ExpanderSourceRows.candidates(use)

                assertEquals(context, ExpanderSourceRows.candidates(use, LegacyWalkSource), expander)

                expander
            },
        )
    }

    /** A link names what is reached from its entrance: the module it names, or its own module. */
    fun testALinkNamesWhatItsEntranceReaches() {
        val file = file(
            """
            defmodule Target do
              def t(a), do: a
            end

            defmodule Linker do
              @moduledoc "See `Target.t/1` and `own/1`."
              def own(a), do: a
            end
            """
        )
        val (target, linker) = modulars(file, "defmodule Target", "defmodule Linker")

        assertAnswersAsTheWalk(read { Use.link(linker, target, "t", 1) }, "Target.t/1 OWN VALID via [] line 2")
        assertAnswersAsTheWalk(read { Use.link(linker, linker, "own", 1) }, "Linker.own/1 OWN VALID via [] line 7")
    }

    /** A link names the callbacks its module writes. */
    fun testALinkNamesTheCallbacksItsModuleWrites() {
        val file = file(
            """
            defmodule Basics do
              @callback only_callback(integer) :: term
            end

            defmodule Linker do
              @moduledoc "See `c:Basics.only_callback/1`."
            end
            """
        )
        val (basics, linker) = modulars(file, "defmodule Basics", "defmodule Linker")

        assertAnswersAsTheWalk(read { Use.link(linker, basics, "only_callback", 1) }, "Basics.only_callback/1 OWN VALID via [] line 2")
    }

    /** A link names the callbacks of each copy of a module written more than once, each marked SEVERAL. */
    fun testALinkNamesTheCallbacksOfEachCopyOfAModule() {
        file("defmodule Basics do\n  @callback only_callback(integer) :: term\nend\n")
        file("defmodule Basics do\n  @callback only_callback(integer) :: term\nend\n")
        val linking = file("defmodule Linker do\n  @moduledoc \"See `c:Basics.only_callback/1`.\"\nend\n")
        val (linker) = modulars(linking, "defmodule Linker")
        val uses = read {
            MarkdownFlavourDescriptor.modulars(linker, "Basics").map { entrance -> Use.link(linker, entrance, "only_callback", 1) }
        }

        assertEquals(
            rows(
                "expander" to "only_callback SEVERAL\nonly_callback SEVERAL",
                "walk" to "only_callback null",
            ),
            rows(
                "expander" to callbacksFound(uses.first(), ExpanderSource),
                "walk" to callbacksFound(uses.first(), LegacyWalkSource),
            ),
        )
    }

    fun testALinkToACallbackOfACompiledModuleIsAnAbsenceMarkedModule() {
        val linking = file("defmodule Linker do\n  @moduledoc \"See `c:GenServer.init/1`.\"\nend\n")
        val (linker) = modulars(linking, "defmodule Linker")
        val use = read { Use.link(linker, MarkdownFlavourDescriptor.modulars(linker, "GenServer").first(), "init", 1) }

        assertEquals(
            rows("expander" to "MODULE", "walk" to ""),
            rows(
                "expander" to absence(use),
                "walk" to callbacksFound(use, LegacyWalkSource),
            ),
        )
    }

    /** `defprotocol`'s `def` makes the `@callback`, which the source doesn't write, and the link names the `def`. */
    fun testALinkToACompiledProtocolsFunctionWithItsSourceIsCertain() {
        attachSdkSources(module)
        val linking = file("defmodule Linker do\n  @moduledoc \"See `String.Chars.to_string/1`.\"\nend\n")
        val (linker) = modulars(linking, "defmodule Linker")
        val use = read { Use.link(linker, MarkdownFlavourDescriptor.modulars(linker, "String.Chars").first(), "to_string", 1) }

        assertEquals(
            rows("found" to "String.Chars.to_string/1 OWN VALID via []", "absence" to "certain"),
            rows("found" to ExpanderSourceRows.candidates(use).substringBeforeLast(" line "), "absence" to absence(use)),
        )
    }

    /** The callbacks [source] finds at [use], `<name> <uncertain>` one per line. */
    private fun callbacksFound(use: Use, source: CandidateSource): String =
        callbacks(use, source) { "${it.candidate.declaration.name} ${it.uncertain}" }

    /**
     * A link to a name that is both a function and a callback names the function first, so a plain link opens it, as
     * ExDoc reads one, and a `c:` link the callback. The walk names them in the order they are written.
     */
    fun testALinkToAFunctionThatIsAlsoACallbackNamesTheFunctionFirst() {
        val file = file(
            """
            defmodule Basics do
              @callback both(integer) :: term

              def both(a), do: a
            end

            defmodule Linker do
              @moduledoc "See `Basics.both/1`."
            end
            """
        )
        val (basics, linker) = modulars(file, "defmodule Basics", "defmodule Linker")
        val use = read { Use.link(linker, basics, "both", 1) }

        assertEquals(
            rows(
                "expander" to "Basics.both/1 OWN VALID via [] line 4\nBasics.both/1 OWN VALID via [] line 2",
                "walk" to "Basics.both/1 OWN VALID via [] line 2\nBasics.both/1 OWN VALID via [] line 4",
            ),
            rows(
                "expander" to ExpanderSourceRows.candidates(use),
                "walk" to ExpanderSourceRows.candidates(use, LegacyWalkSource),
            ),
        )
    }

    /** A link names a callback a `use` injects, declared at the `@callback` its macro's `quote` writes. */
    fun testALinkNamesACallbackAUseInjects() {
        val file = file(
            """
            defmodule Behaviour do
              defmacro __using__(_) do
                quote do
                  @callback injected(integer) :: term
                end
              end
            end

            defmodule Basics do
              use Behaviour
            end

            defmodule Linker do
              @moduledoc "See `c:Basics.injected/1`."
            end
            """
        )
        val (basics, linker) = modulars(file, "defmodule Basics", "defmodule Linker")

        assertAnswersAsTheWalk(read { Use.link(linker, basics, "injected", 1) }, "Basics.injected/1 USE VALID via [use Behaviour] line 4")
    }

    /** A call never names a callback: a callback is a contract, not a function a call runs. */
    fun testACallOfANameOnlyACallbackWritesFindsNothing() {
        val file = file(
            """
            defmodule Basics do
              @callback foo(integer) :: term

              def run, do: foo(1)
            end
            """
        )

        assertEquals("", candidates(file, "foo(1)", "foo(1)"))
    }

    fun testQualifiedExportsAreASourceModulesMacrosThenFunctions() {
        val file = file(
            """
            defmodule Target do
              @callback cb(integer) :: term

              defmacro mac(a), do: a
              @deprecated "use new2"
              def new, do: 1
              def new2, do: 2
              def get(m, k), do: {m, k}
              def get(m, k, d), do: {m, k, d}
              defp hidden(a), do: a
              def run, do: hidden(1)
            end

            defmodule Caller do
              def found, do: Target.anything()
              def missing, do: Nowhere.anything()
            end
            """
        )

        assertEquals(
            """
            hasInfo behaviourInfo
            macro mac/1
            get/2
            get/3
            deprecated new/0
            new2/0
            run/0
            """.trimIndent(),
            qualifiedExports(file, "Target.anything()"),
        )
        assertEquals("null", qualifiedExports(file, "Nowhere.anything()"))
    }

    /** The file's own run created the module, so what it exports is what that run's callback defined. */
    fun testQualifiedExportsOfAModuleABeforeCompileCallbackCreatesInTheCallersFileAreWhatItDefined() {
        val file = file(
            """
            defmodule Created.Definer do
              defmacro __using__(_) do
                quote do
                  @before_compile Created.Definer
                  Module.register_attribute(__MODULE__, :names, accumulate: true)
                end
              end

              defmacro __before_compile__(env) do
                names = Module.get_attribute(env.module, :names)
                defs = for name <- names, do: quote(do: def(unquote(name)(), do: unquote(name)))
                Module.create(Module.concat(env.module, Helpers), quote(do: (unquote_splicing(defs))), line: env.line, file: env.file)
                :ok
              end
            end

            defmodule Created.FromBeforeCompile do
              use Created.Definer
              @names :a

              def run, do: Created.FromBeforeCompile.Helpers.anything()
            end
            """
        )

        assertEquals("hasInfo\na/0", qualifiedExports(file, "Created.FromBeforeCompile.Helpers.anything()"))
    }

    fun testQualifiedExportsOfAnErlangModuleAreItsWholeExportTable() {
        val file = file("defmodule Caller do\n  def run, do: :lists.anything()\nend")
        val exports = withBeamLibrary(project, module, testRootDisposable, "stdlib", legBeam("lists")!!) {
            qualifiedExports(file, ":lists.anything()").lines()
        }

        assertEquals("", exports.first())
        assertTrue(exports.toString(), "module_info/0" in exports && "module_info/1" in exports && "reverse/1" in exports)
    }

    fun testQualifiedExportsOfAnElixirModuleLeaveOutWhatTheCompilersAdd() {
        val file = file("defmodule Caller do\n  def run, do: String.anything()\nend")
        val exports = qualifiedExports(file, "String.anything()").lines()

        assertEquals("hasInfo", exports.first())
        assertTrue(exports.toString(), "upcase/1" in exports && exports.none { it.contains("info") })
    }

    /*
     * A clause after one the expander can't run, as after a `~D` in a calendar of the project's own, reads its own aliases
     * and imports.
     */

    fun testACaseClauseAfterAStoppedOneReadsItsOwnAliasesAndImports() {
        val file = file(
            """
            $EXAMPLE_C

            defmodule Example do
              def f(x) do
                case x do
                  1 ->
                    import String
                    ~D[2024-01-01 Example.C]

                  _ ->
                    alias Example.C, as: W
                    W.parse_date("2024-01-01")
                    trim(" ")
                end
              end
            end
            """
        )

        assertEquals(
            rows(
                "alias" to "Example.C.parse_date/1 OWN VALID via [] line 2",
                "import" to "",
            ),
            rows(
                "alias" to candidates(file, "W.parse_date(\"2024-01-01\")", "W.parse_date(\"2024-01-01\")"),
                "import" to candidates(file, "trim(\" \")", "trim(\" \")"),
            ),
        )
        assertDoesntContain(visible(file, "trim(\" \")", "trim(\" \")").map { it.lookupName }, "trim")
    }

    fun testAnIfsDoBesideAStoppedElseReadsItsOwnAliases() {
        val file = file(
            """
            $EXAMPLE_C

            defmodule Example do
              def f(x) do
                if x do
                  alias Example.C, as: W
                  W.parse_date("2024-01-01")
                else
                  import String
                  ~D[2024-01-01 Example.C]
                end
              end
            end
            """
        )

        assertEquals(
            "Example.C.parse_date/1 OWN VALID via [] line 2",
            candidates(file, "W.parse_date(\"2024-01-01\")", "W.parse_date(\"2024-01-01\")"),
        )
    }

    fun testAnImportInAClauseAfterAStoppedOneHasItsInvalidImports() {
        val file = file(
            """
            $EXAMPLE_C

            defmodule Caller do
              def f(x) do
                case x do
                  1 -> ~D[2024-01-01 Example.C]
                  _ -> import Example.C, only: [nope: 1]
                end
              end
            end
            """
        )

        assertEquals("Example.C.nope/1", invalidImports(file, "import Example.C, only: [nope: 1]"))
    }

    fun testACallInAQuoteAfterAStoppedClauseReadsItsOwnAliases() {
        val file = file(
            """
            $EXAMPLE_C

            defmodule Gen do
              defmacro m(x) do
                case x do
                  1 ->
                    ~D[2024-01-01 Example.C]

                  _ ->
                    alias Example.C, as: W
                    quote(do: W.parse_date("2024-01-01"))
                end
              end
            end
            """
        )

        assertEquals(
            "Example.C.parse_date/1 OWN VALID via [] line 2",
            candidates(file, "W.parse_date(\"2024-01-01\")", "W.parse_date(\"2024-01-01\")"),
        )
    }

    fun testInvalidImportsAreTheOnlyKeysTheModuleDoesNotLetItImport() {
        val file = file(
            """
            defmodule M do
              defp gp(x), do: x
              def f(x), do: gp(x)
            end

            defmodule Caller do
              import M, only: [gp: 1, f: 1, nope: 2]
            end
            """
        )
        // Before 1.15 the first bad key raises `invalid_import`, and the rest are not reached.
        val keys = if (IMPORT_OPTION_MISTAKES_WARN.isSufficient(legLevel())) "M.gp/1, M.nope/2" else "M.gp/1"

        assertEquals(keys, invalidImports(file, "import M, only: [gp: 1, f: 1, nope: 2]"))
    }

    fun testAnImportOfWhatTheModuleExportsHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
              defmacro m(x), do: x
            end

            defmodule Caller do
              import M, only: [f: 1, m: 1]
            end
            """
        )

        assertEquals("", invalidImports(file, "import M, only: [f: 1, m: 1]"))
    }

    fun testTheModuleOfInvalidImportsIsTheOneTheAliasNames() {
        val file = file(
            """
            defmodule Foo.Bar do
              def x, do: :x
            end

            defmodule Caller do
              alias Foo.Bar
              import Bar, only: [x: 1]
            end
            """
        )

        assertEquals("Foo.Bar.x/1", invalidImports(file, "import Bar, only: [x: 1]"))
    }

    /** Elixir reports the key at the `use`, where the `quote`'s `import` is expanded, not in the `quote`. */
    fun testAnImportAUseInjectsHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule L do
              defmacro __using__(_) do
                quote do
                  import M, only: [nope: 1]
                end
              end
            end

            defmodule U do
              use L
            end
            """
        )

        assertEquals("null", invalidImports(file, "import M, only: [nope: 1]"))
    }

    fun testAnImportOfTheModuleBeingCompiledHasNoInvalidImports() {
        val file = file("defmodule Caller do\n  import Caller, only: [nope: 1]\nend")

        assertEquals("null", invalidImports(file, "import Caller, only: [nope: 1]"))
    }

    /** With Run the expander off, the walk answers the inspection, and it never runs an `import`. */
    fun testWithTheExpanderOffAnImportHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule Caller do
              import M, only: [nope: 1]
            end
            """
        )

        assertEquals("null", invalidImports(file, "import M, only: [nope: 1]", LegacyWalkSource))
    }

    fun testAnImportNeverExpandedHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule L do
              def quoted, do: quote(do: import(M, only: [nope: 1]))
            end
            """
        )

        assertEquals("null", invalidImports(file, "import(M, only: [nope: 1])"))
    }

    /** The macro's arm runs only where the variable is set when the module compiles. */
    fun testAnImportInAMacroArmThatMayNotRunHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule Mac do
              defmacro maybe do
                if System.get_env("INVALID_IMPORT") do
                  quote do: import(M, only: [nope: 1])
                else
                  :ok
                end
              end
            end

            defmodule Caller do
              require Mac
              Mac.maybe()
            end
            """
        )

        assertEquals("null", invalidImports(file, "import(M, only: [nope: 1])"))
    }

    /** Elixir doesn't compile `Inner`, since the `fn` is never called. */
    fun testAnImportInAModuleAnUncalledFnDefinesHasNoInvalidImports() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule Outer do
              _ = fn ->
                defmodule Inner do
                  import M, only: [nope: 1]
                end
              end
            end
            """
        )

        assertEquals("null", invalidImports(file, "import M, only: [nope: 1]"))
    }

    /** Elixir expands both arms of the `if`, and warns of the key, whichever arm runs. */
    fun testInvalidImportsOfAnImportInAModuleBodyArmOverAnUnknownValue() {
        val file = file(
            """
            defmodule M do
              def f(x), do: x
            end

            defmodule Caller do
              if System.get_env("INVALID_IMPORT") do
                import M, only: [nope: 1]
              end
            end
            """
        )

        assertEquals("M.nope/1", invalidImports(file, "import M, only: [nope: 1]"))
    }

    /** [ExpanderSource]'s invalid imports of the `import` [call], written once in [file], each as `Module.name/arity`. */
    private fun invalidImports(file: PsiFile, call: String, source: CandidateSource = ExpanderSource): String {
        val import = ExpanderSourceRows.call(file, call, call)

        return read {
            source.invalidImports(import)?.joinToString(", ") { (module, nameArity) ->
                "${module.removePrefix("Elixir.")}.${nameArity.name}/${nameArity.arity}"
            } ?: "null"
        }
    }

    /**
     * What [ExpanderSource] answers the exports of the module qualifying [call], each written once in [file]: a line of
     * the module's flags, then one line per export, marked `macro` or `deprecated`; `null` where it answers nothing.
     */
    private fun qualifiedExports(file: PsiFile, call: String): String {
        val qualified = ExpanderSourceRows.call(file, call, call)

        return read {
            val answer = ExpanderSource.qualifiedExports(qualified) ?: return@read "null"
            val flags = listOfNotNull("hasInfo".takeIf { answer.hasInfo }, "behaviourInfo".takeIf { answer.behaviourInfo })
            val exports = answer.exports.map { export ->
                listOfNotNull(
                    "macro".takeIf { export.macro },
                    "deprecated".takeIf { export.deprecated },
                    "${export.nameArity.name}/${export.nameArity.arity}",
                ).joinToString(" ")
            }

            (listOf(flags.joinToString(" ")) + exports).joinToString("\n")
        }
    }

    /** The use of the head `f(integer)` written in [file]'s only `@spec`. */
    private fun specification(file: PsiFile): Use.Specified =
        read {
            val attribute = PsiTreeUtil.findChildrenOfType(file, AtUnqualifiedNoParenthesesCall::class.java).single()

            Use.specification(PsiTreeUtil.findChildrenOfType(attribute, Call::class.java).first { it.text == "f(integer)" }, attribute)!!
        }

    /** The use of the first atom written in [context]. */
    private fun mfa(file: PsiFile, context: String): Use.Remote =
        read {
            val offset = file.text.indexOf(context) + context.indexOf(':')

            Use.mfa(PsiTreeUtil.getParentOfType(file.findElementAt(offset), ElixirAtom::class.java, false)!!)!!
        }

    /** [ExpanderSource] and the walk both give [use] the candidates [expected], rendered one per line. */
    private fun assertAnswersAsTheWalk(use: Use, expected: String) {
        val expander = ExpanderSourceRows.candidates(use)

        assertEquals(expected.trimIndent(), expander)
        assertEquals(ExpanderSourceRows.candidates(use, LegacyWalkSource), expander)
    }

    /** How each module [file] defines at its top ended, by name. */
    private fun ended(file: PsiFile): Map<String, String> =
        read {
            val inputs = (SdkInputs.getInstance(project).inputsFor(file) as SdkInputs.Answer.Ready).inputs

            ProjectModules.getInstance(project).expansion(file as ElixirFile, inputs).modules
                .associate { it.module.removePrefix("Elixir.") to it.ended::class.simpleName!! }
        }

    /** A copy of [original] holding [text], as completion makes of the file being edited. */
    @Suppress("SameParameterValue")
    private fun copyOf(original: PsiFile, text: String): PsiFile =
        read {
            PsiFileFactory.getInstance(project)
                .createFileFromText(original.name, original.language, text.trimIndent() + "\n", false, false)
                .also { (it as PsiFileImpl).originalFile = original }
        }

    /** A file holding [text], in a source root of the test's module. */
    private fun file(text: String): PsiFile = files(listOf(text)).single()

    /** `lib/source<i>.ex` holding each of [texts], in one source root of the test's module, indexed once. */
    private fun files(texts: List<String>): List<PsiFile> {
        val directory = createTempDir("source")
        val names = texts.indices.map { "source$it.ex" }
        names.zip(texts) { name, text -> FileUtil.writeToFile(File(directory, "lib/$name"), text.trimIndent() + "\n") }
        val root = writtenFolder(directory)
        PsiTestUtil.addContentRoot(module, root)
        val lib = root.findChild("lib")!!
        PsiTestUtil.addSourceRoot(module, lib)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return names.map { PsiManager.getInstance(project).findFile(lib.findChild(it)!!)!! }
    }

    /** The candidates [source] gives the use [call] in [context], rendered one per line. */
    private fun candidates(
        file: PsiFile,
        context: String,
        call: String,
        last: Boolean = false,
        source: CandidateSource = ExpanderSource,
        incompleteCode: Boolean = false,
    ): String = ExpanderSourceRows.candidates(use(file, context, call, last), source, incompleteCode)

    /** Where [ExpanderSource] declares each find at the use [call] in [context]: `<module>.<name>/<arity> <form> <element's first line>`. */
    private fun declaredAt(file: PsiFile, context: String, call: String): List<String> {
        val use = use(file, context, call)

        return read {
            ExpanderSource.candidates(use, false).map { found ->
                "${name(found)} ${(found.candidate.declaration.declared as? Declared.Source)?.form} ${found.element.text.lines().first()}"
            }
        }
    }

    /** [preferred], each candidate then the targets it delegates to, indented, one per line. */
    private fun renderPreferred(preferred: List<Preferred>): String =
        preferred.joinToString("\n") { preferred ->
            (listOf(render(listOf(preferred.found))) + preferred.delegatedTo.map { "  " + render(listOf(it)) })
                .joinToString("\n")
        }

    /** [found] as `<declaring module>.<name>/<arity>`. */
    private fun name(found: Found): String =
        "${found.declaringModuleName()}.${found.candidate.declaration.name}/${arity(found.candidate.declaration.arity)}"

    /** Whether [found] is declared in a file under [root]. */
    private fun isUnder(found: Found, root: File): Boolean {
        val file = when (val declared = found.candidate.declaration.declared) {
            is Declared.Source -> declared.origin.file
            is Declared.Compiled -> declared.origin.file
        }

        return FileUtil.isAncestor(FileUtil.toSystemIndependentName(root.path), file.path, false)
    }

    /** What [source] says each of [calls], each written once in [file], writes, as `name presentation mark` per name. */
    private fun writtenNames(file: PsiFile, calls: List<String>, source: CandidateSource = ExpanderSource): Map<String, List<String>> =
        calls.associateWith { text ->
            val call = ExpanderSourceRows.call(file, text, text)

            read { source.writtenNames(call).map { "${it.element.text} ${it.presentation} ${it.uncertain}" } }
        }

    /** What [ExpanderSource] makes visible at the call [call] in [context]. */
    private fun visible(file: PsiFile, context: String, call: String): List<Visible> {
        val position = CompletionPosition.OfCall(use(file, context, call).entrance)

        return read { ExpanderSource.visible(position) }
    }

    companion object {
        private const val EXAMPLE_C = """defmodule Example.C do
              def parse_date(s), do: Calendar.ISO.parse_date(s)
            end"""

        /** `Mod`'s macro `mac/1` and function `f/1`, and `Q`, whose macro `q` returns a call of `mac/1`. */
        private const val UNREQUIRED_MACROS =
            "defmodule Mod do\n  defmacro mac(x), do: x\n  def f(x), do: x\nend\n\n" +
                "defmodule Q do\n  require Mod\n  defmacro q, do: quote(do: Mod.mac(1))\nend\n"

        /** The module-level branches by name, each as the lines that open it, closed by an `end`. */
        private val BRANCHES = mapOf(
            "Case" to listOf("case Code.ensure_loaded?(Kernel) do", "  _ ->"),
            "For" to listOf("for _ <- [1] do"),
            "Unless" to listOf("unless false do"),
            "If" to listOf("if true do"),
            "Else" to listOf("if false do", "  :ok", "else"),
        )

        private const val WRITER = """
            defmodule Target do
              def t(a), do: a
              def first(a), do: a
              def second(a, b), do: {a, b}
            end

            defmodule Writer do
              require EEx
              require Mix.Generator

              defdelegate single(a), to: Target, as: :t
              defdelegate [first(a), second(a, b)], to: Target
              def unquote(:quoted)(a), do: a
              def unquote(:"a b")(x), do: x
              defmacro unquote(:quoted_macro)(a), do: a
              EEx.function_from_string(:def, :rendered, "<%= a %>", [:a])
              Mix.Generator.embed_template(:page, "<%= @a %>")
              Mix.Generator.embed_text(:banner, "Banner")
            end
        """

        private val WRITER_CALLS = listOf(
            "defdelegate single(a), to: Target, as: :t",
            "defdelegate [first(a), second(a, b)], to: Target",
            "def unquote(:quoted)(a), do: a",
            "def unquote(:\"a b\")(x), do: x",
            "defmacro unquote(:quoted_macro)(a), do: a",
            "EEx.function_from_string(:def, :rendered, \"<%= a %>\", [:a])",
            "Mix.Generator.embed_template(:page, \"<%= @a %>\")",
            "Mix.Generator.embed_text(:banner, \"Banner\")",
        )

        /** The body of a macro the expander declines at, at its `:erlang.send/2`, which returns `:ok` in Elixir. */
        private const val DECLINES = "(:erlang.send(:erlang.self(), :decline); receive(do: (:decline -> :ok; x -> x), after: (0 -> :ok)))"

        private const val STOPPED = """
            defmodule M do
              defmacro m, do: $DECLINES
            end

            defmodule Stopped do
              require EEx
              require Mix.Generator
              require M

              defdelegate before(a), to: Target
              M.m()
              defdelegate after_stop(a), to: Target
              EEx.function_from_string(:def, :after_eex, "x", [])
              Mix.Generator.embed_text(:after_embed, "x")
            end
        """

        private val STOPPED_CALLS = listOf(
            "defdelegate before(a), to: Target",
            "defdelegate after_stop(a), to: Target",
            "EEx.function_from_string(:def, :after_eex, \"x\", [])",
            "Mix.Generator.embed_text(:after_embed, \"x\")",
        )
    }
}
