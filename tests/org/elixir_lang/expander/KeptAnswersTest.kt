package org.elixir_lang.expander

import com.intellij.psi.PsiFile
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.model.psi.atom.mfaReferenceDecision
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.CallableTable
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import org.elixir_lang.psi.scope.variable.ArgumentPattern
import org.elixir_lang.psi.scope.variable.MultiResolve
import org.elixir_lang.psi.scope.variable.Variables
import org.elixir_lang.reference.Callable
import kotlin.time.Duration.Companion.seconds
import org.elixir_lang.psi.scope.module.MultiResolve as ModuleMultiResolve

/**
 * An answer the plugin keeps, asked before the expander holds what it needs, and asked again once that is held, with no
 * edit between: the second is right.
 */
class KeptAnswersTest : DemoTemplateTestCase() {
    private val warmUp: ExpanderWarmUp get() = ExpanderWarmUp.getInstance(project)

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
        enableExpander(myFixture.testRootDisposable)
    }

    fun testVariables() {
        val read = last(using(BINDS_X, "def f do\n  use Brings\n  x\nend"), "x")

        assertFollowsTheWarmUp("", "$QUOTED x") { valid(Variables.of(read, false)) }
    }

    /**
     * Off the EDT navigation reads the module that brings `body/0` in only where it is held, too: before Elixir 1.13 it
     * is from the first ask, as `Brings` calls `Quotes`, whose macros its run then reads.
     */
    fun testVariablesAskedInTheBackground() {
        caller(
            "defmodule Bodies do\n  defmacro __using__(_) do\n    quote do\n      def body do\n        quote do\n          $BINDS_X\n" +
                "        end\n      end\n    end\n  end\nend",
            "lib/bodies.ex",
        )
        caller("defmodule Quotes do\n  use Bodies\nend", "lib/quotes.ex")
        val read = last(usingQuotes("def f do\n  use Brings\n  x\nend"), "x")
        val ask = { valid(Variables.of(read, false)) }

        val then = "lib/bodies.ex:6 x"
        val first = if (UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(legLevel())) "" else then

        assertFollows(first, then, { withWarmUpsInTheBackground { warmUp.busy { read(ask) } } }, { read(ask) })
    }

    fun testChainRoot() {
        val caller = using(BINDS_X, "def f do\n  x = 0\n  use Brings\n  x = 2\nend")
        val last = last(caller, "x")

        assertFollowsTheWarmUp("lib/caller.ex:3", "lib/caller.ex:5") {
            VariableSymbol.fromDeclaration(last)!!.chainRootDeclaration()?.let(::place).orEmpty()
        }
    }

    fun testVariableUseScope() {
        val read = last(using(BINDS_X, "def f do\n  x = 0\n  use Brings\n  x\nend"), "x")

        assertFollowsTheWarmUp("lib/caller.ex", "lib/caller.ex, lib/quotes.ex") {
            (Callable.variableUseScope(read) as LocalSearchScope).scope.map { place(it).substringBefore(':') }.distinct().sorted().joinToString()
        }
    }

    fun testArgumentPattern() {
        val caller = using(BINDS_X, "def f do\n  use Brings\n  some_macro x do\n    x\n  end\nend")
        val (call, argument) = read {
            val call = PsiTreeUtil.findChildrenOfType(caller, Call::class.java).single { it.text.startsWith("some_macro") }

            call to PsiTreeUtil.findChildrenOfType(call, Call::class.java).first { it.text == "x" }
        }

        assertFollowsTheWarmUp("true", "false") { "${ArgumentPattern.holding(call, argument)!!.binds(argument)}" }
    }

    fun testMfaReferenceDecision() {
        far()
        val caller = using(ALIASES_FAR, "use Brings\ndef m, do: {Near, :f, []}")
        val atom = read { PsiTreeUtil.findChildrenOfType(caller, ElixirAtom::class.java).single { it.text == ":f" } }

        assertFollowsTheWarmUp("null", "${ArityInterval.exactly(0)}") { "${atom.mfaReferenceDecision().context?.arity}" }
    }

    /** Only `except:` reads what an earlier `import` of the module brings in. */
    fun testImportsOfABlock() {
        val far = far()
        val caller = using(ALIASES_FAR, "use Brings\nimport Near, only: [f: 1]\nimport Near, except: [g: 1]")
        val import = last(caller, "import Near, except: [g: 1]")
        val reached = last(far, "def h(x), do: x")

        assertFollowsTheWarmUp("true", "false") {
            "${Import.filter(import, listOf(reached), languageLevelFor(import)).admits("h", 1, false)}"
        }
    }

    fun testCallableTable() {
        val caller = using(DEFINES_BROUGHT, "use Brings\ndef own, do: 1")
        val modular = read { PsiTreeUtil.findChildOfType(caller, Call::class.java)!! }

        assertFollowsTheWarmUp("own", "brought, own") {
            CallableTable.ofOrNull(modular)!!.leaves.flatMapTo(sortedSetOf()) { it.names }.intersect(setOf("brought", "own")).joinToString()
        }
    }

    fun testWalkForFindUsages() {
        val call = last(using(DEFINES_BROUGHT, "use Brings\ndef own, do: brought()"), "brought()")

        assertFollowsTheWarmUp("", QUOTED) {
            sourceFor(Feature.FIND_USAGES_AND_RENAME).candidates(Use.of(call)!!, false).map { place(it.element) }.distinct().joinToString()
        }
    }

    /** `Near.if` is a function, whose `do:` is an argument like any other, in the module that embeds the template. */
    fun testStatementsOfATemplatesBlock() {
        val (template, owner) = embedded(VARIABLE_TEMPLATE, ALIASES_KERNEL, "Elixir.Far") ?: return
        val read = last(template, "x")

        assertFollowsTheOwner(owner, "$TEMPLATE x = 0", "$TEMPLATE x = 1") {
            bindings(MultiResolve.resolveResultList("x", false, read))
        }
    }

    /** `Near.if` is `Kernel`'s, whose `do:` is a scope of its own, in the module that embeds the template. */
    fun testVariablesOfATemplate() {
        val (template, owner) = embedded(VARIABLE_TEMPLATE, "", "Elixir.Kernel") ?: return
        val read = last(template, "x")

        assertFollowsTheOwner(owner, "$TEMPLATE x = 1", "$TEMPLATE x = 0") { bindings(Variables.of(read, false)) }
    }

    fun testModulesInATemplatesCall() {
        val (template, owner) = embedded(
            "<% write(Near.if(true, do: (defmodule Inner do end))); Inner %>",
            ALIASES_KERNEL,
            "Elixir.Far",
        ) ?: return
        val inner = read { PsiTreeUtil.findChildrenOfType(template, QualifiableAlias::class.java).last { it.text == "Inner" } }

        assertFollowsTheOwner(owner, "", TEMPLATE) {
            ModuleMultiResolve.inScope("Inner", false, inner).resolveResults().filter { it.isValidResult }.map { place(it.element) }.distinct().joinToString()
        }
    }

    /**
     * `lib/caller.ex`'s file, with [body] in its module, where `use Brings` follows a call of `Quotes.body()` to a `quote`
     * of [quoted].
     */
    private fun using(quoted: String, body: String): PsiFile {
        caller(quoting(quoted), "lib/quotes.ex")

        return usingQuotes(body)
    }

    private fun usingQuotes(body: String): PsiFile {
        caller("defmodule Brings do\n  defmacro __using__(_) do\n    Quotes.body()\n  end\nend", "lib/brings.ex")

        return caller("defmodule Caller do\n${body.prependIndent("  ")}\nend")
    }

    private fun quoting(quoted: String): String = "defmodule Quotes do\n  def body do\n    quote do\n      $quoted\n    end\n  end\nend"

    private fun far(): PsiFile =
        caller("defmodule Far.Away do\n  def f(x), do: x\n  def g(x), do: x\n  def h(x), do: x\nend", "lib/far.ex")

    /**
     * [text] as a template whose path names `A`, which has [inA] in it, and `B`'s file, which embeds it by a path only its
     * run gives and ends with `Near` as another name of [near]; `null` on a leg other than the demo's.
     */
    private fun embedded(text: String, inA: String, near: String): Pair<PsiFile, PsiFile>? {
        demo() ?: return null
        addTemplate("lib/a/page.html.heex", text)
        caller("defmodule A do\n$inA  def a, do: 1\nend", "lib/a.ex")
        caller("defmodule Folders do\n  defmacro a, do: \"a/*\"\nend", "lib/folders.ex")
        val owner = caller(
            "defmodule B do\n  use Phoenix.Component\n  require Folders\n\n  alias $near, as: Near\n  embed_templates Folders.a()\n" +
                "  alias $near, as: Near\nend",
            "lib/b.ex",
        )

        return read { psi("lib/a/page.html.heex").viewProvider.getPsi(ElixirLanguage)!! } to owner
    }

    /** The last call of [file] written as [text]. */
    private fun last(file: PsiFile, text: String): Call =
        read { PsiTreeUtil.findChildrenOfType(file, Call::class.java).last { it.text == text } }

    private fun valid(results: List<VisitedElementSetResolveResult>): String =
        results.filter { it.isValidResult }.joinToString { "${place(it.element)} ${it.element.text}" }

    /** The match each of [results] is bound in. */
    private fun bindings(results: List<VisitedElementSetResolveResult>): String =
        results.filter { it.isValidResult }.joinToString { "${place(it.element)} ${it.element.parent.text}" }

    /**
     * [ask] gives [first] on the EDT, which may expand nothing, and [then] once what that queued is held. Nothing of it
     * runs before the first ends, whose later parts would otherwise read what its earlier ones asked for.
     */
    private fun assertFollowsTheWarmUp(first: String, then: String, ask: () -> String) =
        assertFollows(first, then, {
            warmUp.busy { underTheAssertionKey(myFixture.testRootDisposable) { read(ask) } }.also { warmed() }
        }, { read(ask) })

    /** [ask] gives [first] until [owner]'s run is held, and [then] from then on. */
    private fun assertFollowsTheOwner(owner: PsiFile, first: String, then: String, ask: () -> String) =
        assertFollows(first, then, { read(ask).also { held(owner) } }, { read(ask) })

    private fun assertFollows(first: String, then: String, before: () -> String, after: () -> String) {
        val changes = PsiModificationTracker.getInstance(project).modificationCount
        val answers = before() to after()

        assertEquals("nothing was edited", changes, PsiModificationTracker.getInstance(project).modificationCount)
        assertEquals("first: $first\nthen: $then", "first: ${answers.first}\nthen: ${answers.second}")
    }

    private companion object {
        const val BINDS_X = "var!(x) = 1"
        const val ALIASES_FAR = "alias Far.Away, as: Near"
        const val ALIASES_KERNEL = "  alias Elixir.Kernel, as: Near\n"
        const val DEFINES_BROUGHT = "def brought, do: 1"

        /** Where `Quotes` writes what its `quote` holds. */
        const val QUOTED = "lib/quotes.ex:4"
        const val TEMPLATE = "lib/a/page.html.heex:1"
        const val VARIABLE_TEMPLATE = "<% (x = 0; Near.if(true, do: x = 1); x) %>"
    }
}
