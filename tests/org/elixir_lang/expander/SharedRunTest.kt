package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.ex.ApplicationManagerEx
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.StandardProgressIndicator
import com.intellij.openapi.progress.util.AbstractProgressIndicatorBase
import com.intellij.openapi.util.Computable
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.system.OS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.pendingBackgroundWrite
import org.elixir_lang.psi.ElixirFile
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** What an ask for a file's expansion gets while another thread is running the file. */
class SharedRunTest : PlatformTestCase() {
    private lateinit var holder: ProjectModules

    private val pool = Executors.newCachedThreadPool()

    private val asks = CopyOnWriteArrayList<Ask>()

    /** Each run that started, by its file's name. */
    private val runs = CopyOnWriteArrayList<String>()

    /** What a run does as it starts, on its own thread, given the ask it is for. */
    @Volatile
    private var starting: (Ask) -> Unit = {}

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        holder = ProjectModules(project)
    }

    override fun tearDown() {
        try {
            asks.forEach { it.cancel() }
            pool.shutdownNow()
            pool.awaitTermination(BOUND, TimeUnit.SECONDS)
        } finally {
            super.tearDown()
        }
    }

    fun testFiveThreadsShareOneRun() {
        val file = add("a.ex", A)
        starting = { until { asks.size == 5 && asks.all { it.hasRun || it.waits() } } }

        val answers = List(5) { Ask(file).inThePool() }.map(::got)

        assertEquals(1, runs.size)
        assertEquals(1, distinct(answers).size)
        assertSame("held", answers.first(), ReadAction.computeBlocking<FileExpansion, Throwable> { holder.expansion(file, legInputs) })
    }

    /** An ask may look for the answer just before it is stored, or find the run just after it has ended. */
    fun testThreadsThatStartTogetherRunAFileOnce() {
        val file = add("a.ex", A)

        repeat(ROUNDS) { round ->
            holder = ProjectModules(project)
            runs.clear()
            val together = CyclicBarrier(THREADS)

            val answers = List(THREADS) { Ask(file).inThePool { together.await(BOUND, TimeUnit.SECONDS) } }.map(::got)

            assertEquals("round $round", 1, runs.size)
            assertEquals("round $round", 1, distinct(answers).size)
        }
    }

    fun testACancelledRunnersWaitersRunTheFileOnceMore() {
        val file = add("a.ex", A)
        val runner = Ask(file)
        val started = CountDownLatch(1)
        starting = { ask ->
            if (ask === runner) {
                started.countDown()
                untilCancelled()
            } else {
                val others = asks.filter { it !== runner && it !== ask }.map { it to it.checks }
                until { others.all { (other, before) -> other.waits(before) } }
            }
        }

        val cancelled = runner.inThePool()
        started.within()
        val waiters = List(3) { Ask(file) }
        val answers = waiters.map { it.inThePool() }
        until { waiters.all { it.waits() } }
        runner.cancel()

        assertInstanceOf(thrown(cancelled), ProcessCanceledException::class.java)
        assertEquals(1, distinct(answers.map(::got)).size)
        assertEquals("compiled", ended(got(answers.first())))
        assertEquals(2, runs.size)
    }

    fun testACancelledWaiterLeavesWhileTheRunGoesOn() {
        val file = add("a.ex", A)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        starting = {
            started.countDown()
            release.within()
        }

        val running = Ask(file).inThePool()
        started.within()
        val waiter = Ask(file)
        val waiting = waiter.inThePool()
        until { waiter.waits() }
        waiter.cancel()

        assertInstanceOf(thrown(waiting), ProcessCanceledException::class.java)
        assertFalse("the run goes on", running.isDone)
        release.countDown()
        assertEquals("compiled", ended(got(running)))
        assertEquals(1, runs.size)
    }

    fun testEachWaiterOfARunThatRaisesGetsWhatItsOwnRunRaises() {
        val file = add("a.ex", A)
        starting = theFirstThenTheOthersTogether { error("raised in a run") }

        val raised = List(3) { Ask(file).inThePool() }.map(::thrown)

        assertEquals(List(3) { "IllegalStateException: raised in a run" }, raised.map { "${it.javaClass.simpleName}: ${it.message}" })
        assertEquals(3, runs.size)
    }

    /** `@t` is `:ok` only in a run none of whose answers was given in part, which one from a run still going is. */
    fun testAnAnswerAnotherThreadsRunGivesIsWhole() {
        val needed = add("b.ex", "defmodule B do\n  defmacro m, do: :ok\nend\n")
        val needing = List(2) { index ->
            add(
                "c$index.ex",
                "defmodule C$index do\n  require B\n  B.m()\n" +
                    "  @t (try do String.to_integer(System.get_env(\"X\", \"a\")); :ok rescue _ -> :error end)\n  def t, do: @t\nend\n",
            )
        }
        val release = CountDownLatch(1)
        val runner = Ask(needed)
        val waiter = Ask(needed)
        starting = { ask -> if (ask === runner) release.within() }

        val running = runner.inThePool()
        until { runner.hasRun }
        val waiting = waiter.inThePool()
        until { waiter.waits() }
        val whileItRuns = got(Ask(needing[0]).inThePool())
        release.countDown()
        assertSame(got(running), got(waiting))
        val afterTheWait = got(Ask(needing[1]).inThePool())

        assertEquals(
            listOf("Atom(name=ok)", "Atom(name=ok)"),
            listOf(whileItRuns, afterTheWait).map { expansion ->
                "${(ProjectModules.results(expansion).single().attributes.final["t"] as? AttributeValue.Known)?.term}"
            },
        )
    }

    fun testAnAnswerReadInDumbModeIsNotHandedOn() {
        val file = add("a.ex", "defmodule A do\n  require B\n  B.m()\nend\n")
        add("b.ex", "defmodule B do\n  defmacro m, do: :ok\nend\n")
        starting = theFirstThenTheOthersTogether()

        runInEdtAndWait {
            DumbModeTestUtils.runInDumbModeSynchronously(project) {
                val answers = List(3) { Ask(file).inThePool() }.map(::got)

                assertEquals("each its own", 3, distinct(answers).size)
                assertEquals(3, runs.size)
            }
        }

        starting = {}
        assertEquals("compiled", ended(got(Ask(file).inThePool())))
    }

    fun testAsksWithOtherInputsAreNotJoined() {
        val file = add("a.ex", A)
        val other = legInputs.copy(os = if (OS.CURRENT == OS.Windows) OS.Linux else OS.Windows)
        starting = bothRun()

        val answers = listOf(Ask(file), Ask(file, other)).map { it.inThePool() }.map(::got)

        assertEquals(2, distinct(answers).size)
    }

    fun testACopyWithOtherTextIsNotJoined() {
        val file = add("a.ex", A)
        val copy = ReadAction.computeBlocking<ElixirFile, Throwable> {
            PsiFileFactory.getInstance(project).createFileFromText("a.ex", ElixirLanguage, "defmodule C do\nend\n", false, false)
                .also { (it as PsiFileImpl).originalFile = file } as ElixirFile
        }
        starting = bothRun()

        val (own, copys) = listOf(file, copy).map { Ask(it).inThePool() }.map(::got)

        assertEquals(listOf("Elixir.A"), own.modules.map { it.module })
        assertEquals(listOf("Elixir.C"), copys.modules.map { it.module })
    }

    fun testTwoFilesThatNeedEachOtherBothFinish() {
        fun text(own: String, other: String) =
            "defmodule $own do\n  defmacro m, do: :${own.lowercase()}\nend\n\n" +
                "defmodule $own.Uses do\n  require $other\n  def f, do: $other.m()\nend\n"

        val answers = needingEachOther(text("A", "B"), text("B", "A"))

        // The module that calls the other file's macro compiled, so each run did read the other.
        assertFalse(answers.joinToString(), answers.any { "raised" in it })
    }

    /** Elixir can't compile either of these: each module's `require` waits for the other module. */
    fun testTwoModulesThatRequireEachOtherBothFinish() {
        val answers = needingEachOther(
            "defmodule A do\n  defmacro m, do: :a\n  require B\n  def f, do: B.g()\nend\n",
            "defmodule B do\n  defmacro m, do: :b\n  require A\n  def f, do: A.g()\nend\n",
        )

        assertTrue(answers.joinToString(), answers.all { "unloaded_module" in it })
    }

    /** What two files that need each other's modules expand to, asked for at once: what each does where it is asked for alone. */
    private fun needingEachOther(a: String, b: String): List<String> {
        val files = listOf(add("a.ex", a), add("b.ex", b))
        val alone = files.map { file ->
            ReadAction.computeBlocking<String, Throwable> { render(file, ProjectModules(project).expansion(file, legInputs)) }
        }
        // The two asks' runs start together, and then each one's run of the other file.
        val both = CyclicBarrier(2)
        starting = { both.await(BOUND, TimeUnit.SECONDS) }

        val answers = files.map { Ask(it).inThePool() }.map(::got)

        val together = ReadAction.computeBlocking<List<String>, Throwable> { files.zip(answers, ::render) }
        assertEquals(alone, together)
        assertEquals(4, runs.size)

        return together
    }

    fun testAnAskInsideARunForItsOwnFileDoesNotWait() {
        val file = add("a.ex", A)
        val first = AtomicBoolean(true)
        starting = { if (first.getAndSet(false)) holder.expansion(file, legInputs) }

        assertEquals("compiled", ended(got(Ask(file).inThePool())))
    }

    fun testAWritePendingRunnerCancellable() = assertRunsBeforeAPendingWrite(1, runner = true, waiter = false)
    fun testAWritePendingWaiterCancellable() = assertRunsBeforeAPendingWrite(0, runner = false, waiter = true)
    fun testAWritePendingNeitherCancellable() = assertRunsBeforeAPendingWrite(0, runner = false, waiter = false)
    fun testAWritePendingBothCancellable() = assertRunsBeforeAPendingWrite(0, runner = true, waiter = true)

    /**
     * [expected] runs that no write cancels start between a write being asked for and it running, where a file's [runner]
     * and the [waiter] on it are cancelled by a write or not. A waiter no write cancels runs the file again once its runner
     * is cancelled.
     */
    private fun assertRunsBeforeAPendingWrite(expected: Int, runner: Boolean, waiter: Boolean) {
        val file = add("a.ex", A)
        val application = ApplicationManagerEx.getApplicationEx()
        val wrote = AtomicBoolean()
        val late = AtomicInteger()
        val started = CountDownLatch(1)
        starting = { ask ->
            if (application.isWriteActionPending) {
                if (ask.cancelledByAWrite) untilCancelled() else late.incrementAndGet()
            } else if (!wrote.get()) {
                started.countDown()
                until { application.isWriteActionPending }
                if (ask.cancelledByAWrite) untilCancelled()
            }
        }

        val running = Ask(file, cancelledByAWrite = runner).inThePool()
        started.within()
        val waiting = Ask(file, cancelledByAWrite = waiter).let { ask -> ask.inThePool().also { until { ask.waits() } } }
        val writing = pendingBackgroundWrite { wrote.set(true) }

        assertEquals(listOf("compiled", "compiled"), listOf(running, waiting).map { ended(got(it)) })
        writing.get(BOUND, TimeUnit.SECONDS)
        assertEquals(expected, late.get())
    }

    fun testAnAskerOnTheEdtFinishes() {
        val file = add("a.ex", A)
        val started = CountDownLatch(1)
        val onTheEdt = Ask(file)
        starting = {
            started.countDown()
            until { onTheEdt.waits() }
        }

        val running = Ask(file).inThePool()
        started.within()
        val answer = runInEdtAndGet { onTheEdt.here() }

        assertSame(got(running), answer)
        assertEquals(1, runs.size)
    }

    fun testEveryWorkerOfTheDefaultDispatcherWaits() {
        val file = add("a.ex", A)
        val workers = List(Runtime.getRuntime().availableProcessors()) { Ask(file) }
        starting = { ask -> until { workers.all { it === ask || it.waits() } } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        try {
            val answers = workers.map { worker ->
                CompletableFuture<FileExpansion>().also { answer ->
                    scope.launch { runCatching { worker.here() }.fold(answer::complete, answer::completeExceptionally) }
                }
            }

            assertEquals(1, distinct(answers.map(::got)).size)
            assertEquals(1, runs.size)
        } finally {
            scope.cancel()
        }
    }

    /**
     * An ask for [file]'s expansion under [inputs], in a read action a write cancels where [cancelledByAWrite], else one a
     * write waits for.
     */
    private inner class Ask(
        private val file: ElixirFile,
        private val inputs: ProjectModules.Inputs = legInputs,
        val cancelledByAWrite: Boolean = false,
    ) {
        private val indicator = Counting()

        @Volatile
        var hasRun = false
            private set

        val checks: Int get() = indicator.checks.get()

        init {
            asks += this
        }

        /** Whether this has run nothing, and has only looked whether it is cancelled since it had looked [before] times. */
        fun waits(before: Int = 0): Boolean = !hasRun && checks >= before + LOOKS

        fun cancel() = indicator.cancel()

        fun inThePool(first: () -> Unit = {}): Future<FileExpansion> =
            pool.submit(Callable {
                first()
                here()
            })

        fun here(): FileExpansion =
            ProgressManager.getInstance().runProcess(Computable { holder.runs(::starts) { inARead() } }, indicator)

        private fun inARead(): FileExpansion =
            if (cancelledByAWrite) {
                ReadAction.nonBlocking(Callable { holder.expansion(file, inputs) }).executeSynchronously()
            } else {
                ReadAction.computeBlocking<FileExpansion, Throwable> { holder.expansion(file, inputs) }
            }

        private fun starts(name: String) {
            hasRun = true
            runs += name
            starting(this)
        }
    }

    /** Counts how often it is asked whether it is cancelled. */
    private class Counting : AbstractProgressIndicatorBase(), StandardProgressIndicator {
        val checks = AtomicInteger()

        override fun isCanceled(): Boolean {
            checks.incrementAndGet()

            return super.isCanceled()
        }
    }

    private fun add(path: String, text: String): ElixirFile = myFixture.addFileToProject(path, text) as ElixirFile

    /** The first of three asks' runs goes on once the other two wait, and theirs once both have started; then [block]. */
    private fun theFirstThenTheOthersTogether(block: () -> Unit = {}): (Ask) -> Unit {
        val first = AtomicBoolean(true)
        val others = CyclicBarrier(2)

        return { ask ->
            if (first.getAndSet(false)) {
                until { asks.size == 3 && asks.all { it === ask || it.waits() } }
            } else {
                others.await(BOUND, TimeUnit.SECONDS)
            }
            block()
        }
    }

    /** Each of two asks' runs goes on once both have started. */
    private fun bothRun(): (Ask) -> Unit {
        val both = CyclicBarrier(2)

        return { both.await(BOUND, TimeUnit.SECONDS) }
    }

    private fun got(ask: Future<FileExpansion>): FileExpansion = ask.get(BOUND, TimeUnit.SECONDS)

    private fun thrown(ask: Future<*>): Throwable =
        try {
            ask.get(BOUND, TimeUnit.SECONDS)
            throw AssertionError("it answered")
        } catch (e: ExecutionException) {
            e.cause!!
        }

    private fun ended(expansion: FileExpansion): String = expansion.modules.single().ended.javaClass.simpleName.lowercase()

    private fun distinct(answers: List<FileExpansion>): Set<FileExpansion> =
        Collections.newSetFromMap(IdentityHashMap<FileExpansion, Boolean>()).apply { addAll(answers) }

    /** Waits for the latch as a run's own code would, so a cancel ends it. */
    private fun CountDownLatch.within() = until { count == 0L }

    private fun untilCancelled() = until { false }

    private fun until(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND)

        while (!condition()) {
            ProgressManager.checkCanceled()
            check(System.nanoTime() < deadline) { "never came" }
            Thread.sleep(1)
        }
    }

    private companion object {
        /** In seconds, longer than any case takes. */
        const val BOUND = 40L

        /** More looks in a row than an ask makes before its run starts; a wait looks every 10 ms. */
        const val LOOKS = 50

        const val ROUNDS = 200
        const val THREADS = 5

        const val A = "defmodule A do\n  def f, do: 1\nend\n"
    }
}
