package org.elixir_lang.expander

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.ExpanderAnswersTracker
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.psi.call.Call
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * The order files are run in for templates asked about while the warm-ups' thread is busy: `a` and `b`, which one module
 * compiles and which call one module, and `c` and `d`, with a module of each kind of their own. Before Elixir 1.13 a
 * module's run also runs what its templates call, so there they call nothing.
 */
class WarmUpOrderTest : LegSdkFixtureTestCase() {
    override val source: CandidateSource = ExpanderSource.Navigation

    private val warmUp: ExpanderWarmUp get() = ExpanderWarmUp.getInstance(project)

    private val templatesCall = UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(legLevel())

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
        enableExpander(myFixture.testRootDisposable)
        mapOf("ab" to listOf("a", "b"), "c" to listOf("c"), "d" to listOf("d")).forEach { (module, templates) ->
            templates.forEach { addTemplate(template(it), if (templatesCall) "<%= ${name(module)}.Called.shown() %>" else "") }
            caller("defmodule ${name(module)}.Called do\n  def shown, do: 1\nend", called(module))
            caller(
                "defmodule ${name(module)} do\n  require EEx\n" + templates.joinToString("") {
                    "  EEx.function_from_file(:def, :$it, Path.expand(\"t/$it.html.eex\", __DIR__))\n"
                } + "end",
                "lib/$module.ex",
            )
        }
    }

    fun testAnOpenTemplatesModuleIsFoundFirst() {
        assertEquals(
            listOf("d.ex", "ab.ex", "c.ex"),
            filesRun {
                askOwner("b")
                askOwner("c")
                open("d")
                askOwner("d")
            },
        )
    }

    fun testATemplateOpenedAfterItWasAskedAboutIsFoundFirst() {
        assertEquals(
            listOf("c.ex", "ab.ex"),
            filesRun {
                askOwner("b")
                askOwner("c")
                open("c")
            },
        )
    }

    fun testAnOpenTemplateIsReadAgainBeforeWhatClosedOnesAskedForRuns() {
        assertEquals(
            listOf("d.ex", REREAD, "ab.ex", "c.ex"),
            ran {
                askOwner("b")
                askOwner("c")
                open("d")
                askOwner("d")
            },
        )
    }

    /** The re-read `b`'s warm-up left waits behind what `c` and `d` asked for, until an ask that names no file joins it. */
    fun testAReReadThatNamesNoFileJoinsTheOneThatWaits() {
        val joined = CountDownLatch(1)

        assertEquals(
            listOf("ab.ex", "c.ex", REREAD, "d.ex"),
            ran(starts = {
                if (it == "c.ex") {
                    warmUp.declined()
                    ApplicationManager.getApplication().invokeLater(joined::countDown)
                    assertTrue("the re-read was not queued", joined.await(30, TimeUnit.SECONDS))
                }
            }) {
                askOwner("b")
                askOwner("c")
                askOwner("d")
            },
        )
    }

    fun testAModuleAnOpenTemplateCallsIsFoundFirst() {
        if (!templatesCall) return

        holdOwners()

        assertEquals(
            listOf("d_called.ex", "ab_called.ex", "c_called.ex"),
            filesRun {
                askCalled("b")
                askCalled("c")
                open("d")
                askCalled("d")
            },
        )
    }

    fun testAModuleAClosedTemplateAskedForIsFoundFirstOnceAnOpenOneAsksToo() {
        if (!templatesCall) return

        holdOwners()

        assertEquals(
            listOf("ab_called.ex", "c_called.ex"),
            filesRun {
                askCalled("c")
                askCalled("b")
                open("a")
                askCalled("a")
            },
        )
    }

    private fun filesRun(asks: () -> Unit): List<String> = ran(asks = asks) - REREAD

    /**
     * Each file run for what [asks] asks while the warm-ups' thread is busy, in order, with [REREAD] where the features
     * were asked again between two; [starts] is called on its thread as each starts.
     */
    private fun ran(starts: (String) -> Unit = {}, asks: () -> Unit): List<String> {
        val ran = CopyOnWriteArrayList<String>()
        val tracker = project.service<ExpanderAnswersTracker>()
        var answers = tracker.modificationCount
        ProjectModules.getInstance(project).runs({ file ->
            val now = tracker.modificationCount
            if (now != answers && ran.isNotEmpty()) ran += REREAD
            answers = now
            ran += file
            starts(file)
        }) {
            warmUp.asynchronous { warmUp.busy(asks) }
        }
        warmed()

        return ran
    }

    private fun askOwner(name: String) {
        assertNull("$name's module is known already", read { warmUp.ownerHeld(elixir(name)) })
    }

    /** Asks for what the call in the template [name] reaches, as Go to Declaration does. */
    private fun askCalled(name: String) {
        val answer = read {
            answered(Use.of(PsiTreeUtil.findChildrenOfType(elixir(name), Call::class.java).single { it.functionName() == "shown" })!!)
        }

        assertTrue("$name's call is known already: $answer", answer.endsWith("absence MODULE"))
    }

    /** Each template's module found and its file's expansion held, so that only what the templates call is left to run. */
    private fun holdOwners() {
        listOf("ab", "c", "d").forEach { held(psi("lib/$it.ex")) }
        val owners = { listOf("a", "b", "c", "d").map { read { warmUp.ownerHeld(elixir(it)) } } }
        withWarmUpsInTheBackground(owners)
        assertFalse("a template's module is not known", null in owners())
    }

    private fun open(name: String) = myFixture.openFileInEditor(file(template(name)))

    private fun elixir(name: String): PsiFile = psi(template(name)).viewProvider.getPsi(ElixirLanguage)!!

    private fun psi(path: String): PsiFile = read { PsiManager.getInstance(project).findFile(file(path))!! }

    private fun template(name: String): String = "lib/t/$name.html.eex"

    private fun called(module: String): String = "lib/${module}_called.ex"

    private fun name(module: String): String = module.replaceFirstChar(Char::uppercase)

    private companion object {
        const val REREAD = "the features were asked again"
    }
}
