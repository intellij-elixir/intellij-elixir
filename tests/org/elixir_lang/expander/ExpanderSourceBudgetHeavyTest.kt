package org.elixir_lang.expander

import com.intellij.codeInsight.completion.CompletionUtilCore
import com.intellij.codeInsight.completion.impl.CamelHumpMatcher
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.replaceService
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.elixir_surface.LegManifest.environment
import org.elixir_lang.expander.PhoenixCorpus.Companion.APP
import org.elixir_lang.expander.PhoenixCorpus.Companion.DEP
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirStructOperation
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.module.Variants
import org.elixir_lang.psi.structName
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import java.io.File
import java.lang.ref.Reference
import kotlin.math.ceil
import kotlin.system.measureNanoTime
import org.elixir_lang.sdk.Type as SdkRoots

/**
 * Times [ExpanderSource] and what it reads, and measures the heap the expansions hold, over the Phoenix app
 * `-PexpanderPhoenix=<dir>` (`org.elixir_lang.expander.phoenix`) names, and writes each figure beside its budget to
 * `build/reports/expander-budget/<elixir version>/`. It asserts nothing on them: the figures hold for one machine and
 * heap.
 *
 * It runs only when the expander switch and the corpus are both set.
 */
class ExpanderSourceBudgetHeavyTest : HeavyTestCase() {
    private lateinit var corpus: PhoenixCorpus
    private var sdks = 0
    private val report by lazy { File("build/reports/expander-budget/${environment("ELIXIR_VERSION")}").apply { mkdirs() } }

    override fun shouldRunTest(): Boolean {
        PhoenixCorpus.skipReason()?.let {
            println("${javaClass.simpleName}.$name skipped: $it")
            return false
        }

        return super.shouldRunTest()
    }

    override fun setUp() {
        super.setUp()
        moduleSdk(LegSdk.setUp(module, testRootDisposable))
        corpus = PhoenixCorpus(project, testRootDisposable, File(System.getProperty(PhoenixCorpus.PROPERTY)!!))
    }

    override fun tearDown() {
        try {
            WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    fun testTime() {
        val setup = corpus.setUp(module)
        val times = Times()
        val held = holdAll(corpus.appFiles + corpus.depFiles)
        val asked = corpus.asked()

        for (rep in 1..REPETITIONS) {
            times.rep = rep
            fresh(held) {
                times.time("inputsFor, cold") { corpus.read { SdkInputs.getInstance(project).inputsFor(asked.first().psi) } }
                for (measure in listOf("inputsFor, a file's first ask", "inputsFor, warm, per call")) {
                    for (file in asked) {
                        times.time(measure) { corpus.read { SdkInputs.getInstance(project).inputsFor(file.psi) } }
                    }
                }
            }

            fresh(held) {
                val holder = ProjectModules.getInstance(project)
                val inputs = asked.associateWith { inputs(it.psi) }
                for (phase in PHASES) {
                    pass(times, "env at a use", phase, asked, sampled = false) { file, use ->
                        holder.indexed(file.psi, inputs.getValue(file)).envs.at(use.entrance.textRange)
                    }
                }
            }

            fresh(held) {
                for (phase in PHASES) {
                    pass(times, "candidates", phase, asked, sampled = false) { _, use -> ExpanderSource.candidates(use, false) }
                }
            }

            fresh(held) {
                for (phase in PHASES) {
                    pass(times, "visible, no prefix", phase, asked, sampled = true) { _, use -> ExpanderSource.visible(CompletionPosition.OfCall(use.entrance)) }
                }
            }

            // The corpus picks its uses wherever they are, so only the uses that reach the index read are paired.
            val unqualified = unqualified(asked)
            for ((label, prefixOf) in PREFIXES) {
                fresh(held) {
                    ExpanderSource.Probe.counting {
                        for (phase in PAIRED_PHASES) {
                            paired(times, "visible, past a stop, by prefix, $label, $phase", unqualified, prefixOf, phase == NAMES_EMPTY)
                        }
                    }
                }
            }
        }
        Reference.reachabilityFence(held)

        File(report, "time.txt").writeText(machine(setup) + times.against(TIME_BUDGET, "p95", ::p95) + times.paired(PAIRED_BUDGET))
    }

    /**
     * The time to offer the struct names at each app file's `%`, with the expander on and off, and with `deps/` in the
     * content, so that whether the code reaches a dependency's file is asked too.
     */
    fun testStructNamesTime() {
        val setup = corpus.setUp(module) + "; then deps included"
        PsiTestUtil.removeExcludedRoot(module, LocalFileSystem.getInstance().findFileByIoFile(File(corpus.dir, "deps"))!!)
        val times = Times()
        val held = holdAll(corpus.appFiles + corpus.depFiles)
        val asked = corpus.asked()

        for (rep in 1..REPETITIONS) {
            times.rep = rep
            eachExpanderSetting(testRootDisposable) { setting ->
                fresh(held) {
                    val names = STRUCT_HINTS.associateWith { hint -> structNames(asked, hint) }
                    for (phase in PHASES) {
                        for ((hint, entrances) in names) structNamesPass(times, structNamesMeasure(hint, setting), phase, hint, entrances)
                    }
                }
            }
        }
        Reference.reachabilityFence(held)

        File(report, "struct-names.txt").writeText(machine(setup) + times.against(STRUCT_NAMES_BUDGET, "median", ::median))
    }

    /**
     * The heap every app and dep file's expansion and env index hold, with each file's PSI held strongly, and with it
     * let go before the heap is read: the heap with the holder less the heap once it is released, each after three
     * collections. `before` is the heap before indexing, so `after - before` also counts what indexing leaves in the
     * platform's caches.
     */
    fun testMemory() {
        val setup = corpus.setUp(module)
        val files = corpus.appFiles + corpus.depFiles
        val rows = StringBuilder("case\tround\tbefore\tafter\tcleared\tretained\tafter - before\tindexed\n")
        val retained = mutableMapOf<String, MutableList<Long>>()

        for (heldStrongly in listOf(true, false)) {
            val case = if (heldStrongly) "PSI held" else "PSI let go"
            for (round in 1..REPETITIONS) {
                var held: List<Any>? = holdAll(files)
                val before = usedAfterGc()
                var holder: ProjectModules? = ProjectModules(project)
                val indexed = corpus.quiet {
                    held!!.filterIsInstance<ElixirFile>().count { file ->
                        runCatching { ReadAction.computeBlocking<Any, Throwable> { holder!!.indexed(file, inputs(file)) } }.isSuccess
                    }
                }
                if (!heldStrongly) held = null
                val after = usedAfterGc()
                release(holder!!, held.orEmpty().filterIsInstance<PsiFile>())
                holder = null
                val cleared = usedAfterGc()
                Reference.reachabilityFence(held)
                retained.getOrPut(case) { mutableListOf() } += after - cleared
                rows.append("$case\t$round\t$before\t$after\t$cleared\t${after - cleared}\t${after - before}\t$indexed\n")
                held = null
                dropPsi(project)
            }
        }

        File(report, "memory.txt").writeText(
            machine(setup) + "files: ${files.size}\n" + rows +
                retained.entries.joinToString("\n", postfix = "\n") { (case, bytes) ->
                    "$case: retained median ${mb(median(bytes))}, p95 ${mb(p95(bytes))} " +
                        "(${p95(bytes) / files.size / 1024} kB a file); budget ${MEMORY_BUDGET.getValue(case)}"
                }
        )
    }

    /**
     * Runs [body] on a new holder behind the service and a new SDK, which holds no inputs yet, and lets go of what the
     * holder kept on [held]'s PSI afterwards.
     */
    private fun fresh(held: List<Any>, body: () -> Unit) {
        moduleSdk(anotherLegSdk("leg ${++sdks}"))
        val holder = ProjectModules(project)
        val disposable = Disposer.newDisposable()
        project.replaceService(ProjectModules::class.java, holder, disposable)
        try {
            body()
        } finally {
            release(holder, held.filterIsInstance<PsiFile>())
            Disposer.dispose(disposable)
        }
    }

    /** Lets go of what [holder] keeps on each of [files]' PSI, under the keys it holds privately. */
    private fun release(holder: ProjectModules, files: List<PsiFile>) {
        val keys = HOLDER_KEYS.map { name ->
            @Suppress("UNCHECKED_CAST")
            ProjectModules::class.java.getDeclaredField(name).apply { isAccessible = true }.get(holder) as Key<Any>
        }
        files.forEach { file -> keys.forEach { file.putUserData(it, null) } }
    }

    /** Times [ask] at each use of [files], per use and for the pass, and a cold pass's first use in each file apart. */
    private fun pass(
        times: Times,
        measure: String,
        phase: String,
        files: List<PhoenixCorpus.Asked>,
        sampled: Boolean,
        ask: (PhoenixCorpus.Asked, Use.OfCall) -> Any?,
    ) {
        var total = 0L
        corpus.quiet {
            for (file in files) {
                ReadAction.computeBlocking<Unit, Throwable> {
                    for ((i, use) in (if (sampled) file.sampled else file.uses).withIndex()) {
                        val nanos = measureNanoTime { ask(file, use) }
                        total += nanos
                        times.add("$measure, $phase, per use, ${file.set}", nanos)
                        if (phase == COLD && i == 0) times.add("$measure, cold, first use in a file, ${file.set}", nanos)
                    }
                }
            }
        }
        times.add("$measure, $phase, a pass", total)
    }

    /** The name at the end of completion's copy of each app file in [asked]: an alias, then `%`, [hint] and the dummy. */
    private fun structNames(asked: List<PhoenixCorpus.Asked>, hint: String): List<QualifiableAlias> =
        corpus.read {
            asked.filter { it.set == APP }.map { file ->
                val text = "${file.psi.text}\nalias Phoenix.LiveView.JS\n%$hint${CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED}\n"
                val copy = PsiFileFactory.getInstance(project).createFileFromText(file.name, ElixirLanguage, text) as PsiFileImpl
                copy.originalFile = file.psi

                structName(PsiTreeUtil.findChildrenOfType(copy, ElixirStructOperation::class.java).last()) as QualifiableAlias
            }
        }

    /**
     * Times the module names offered under [hint] at each struct name of [entrances], each weighed by whether the project
     * defines it, per use and for the pass, and a cold pass's time to the last alias in scope and to the last name.
     */
    private fun structNamesPass(times: Times, measure: String, phase: String, hint: String, entrances: List<QualifiableAlias>) {
        var total = 0L
        for (entrance in entrances) {
            var lastAlias: Long? = null
            var lastName: Long? = null
            val nanos = corpus.read {
                measureNanoTime {
                    val first = Variants.ProjectFirst(project)
                    val start = System.nanoTime()
                    Variants.structLookupElements(entrance, CamelHumpMatcher(hint)) {
                        first.weigh(it)
                        lastName = System.nanoTime() - start
                        if (!Variants.AliasFirst.weigh(it)) lastAlias = lastName
                    }
                }
            }
            total += nanos
            times.add("$measure, $phase, per use, $APP", nanos)
            if (phase == COLD) {
                lastAlias?.let { times.add("$measure, cold, to the last alias, $APP", it) }
                lastName?.let { times.add("$measure, cold, to the last name, $APP", it) }
            }
        }
        times.add("$measure, $phase, a pass", total)
    }

    /** [asked] with only its unqualified uses, the ones whose completion reads a prefix. */
    private fun unqualified(asked: List<PhoenixCorpus.Asked>): List<PhoenixCorpus.Asked> =
        asked.map { file -> PhoenixCorpus.Asked(file.set, file.name, file.psi, file.uses.filter { it.entrance !is Qualified }) }

    /**
     * Times what is visible at each sampled use of [files] with no prefix, then with [prefixOf]'s, and pairs the two
     * under [measure] where the one with the prefix read the name index by it; where [namesEmpty], with the file's
     * finds by name emptied before each.
     */
    private fun paired(
        times: Times,
        measure: String,
        files: List<PhoenixCorpus.Asked>,
        prefixOf: (Use.OfCall) -> String,
        namesEmpty: Boolean,
    ) {
        var reads = ExpanderSource.Probe.snapshot().getValue(ExpanderSource.Probe.Counter.INDEX_READS_BY_PREFIX)

        corpus.quiet {
            for (file in files) {
                ReadAction.computeBlocking<Unit, Throwable> {
                    for (use in file.sampled) {
                        val without = measureNanoTime { ExpanderSource.visible(CompletionPosition.OfCall(use.entrance)) }
                        if (namesEmpty) ExpanderSource.Probe.forgetIndexed(file.psi)
                        val with = measureNanoTime { ExpanderSource.visible(CompletionPosition.OfCall(use.entrance, prefixOf(use))) }
                        val now = ExpanderSource.Probe.snapshot().getValue(ExpanderSource.Probe.Counter.INDEX_READS_BY_PREFIX)
                        if (now > reads) times.pair("$measure, ${file.set}", with, without)
                        reads = now
                    }
                }
            }
        }
    }

    private fun inputs(file: PsiFile): ProjectModules.Inputs =
        (corpus.read { SdkInputs.getInstance(project).inputsFor(file) } as SdkInputs.Answer.Ready).inputs

    /** The leg's Elixir again, as an SDK of its own paired with the leg's Erlang. */
    private fun anotherLegSdk(name: String): Sdk {
        val erlang = ProjectJdkTable.getInstance().findJdk(LegSdk.ERLANG)!!
        val elixir = SdkFixtures.register(
            SdkFixtures.elixirSdk(name, environment("ELIXIR_LANG_ELIXIR_PATH")),
            testRootDisposable,
        )
        WriteAction.runAndWait<Throwable> {
            elixir.sdkModificator.apply {
                SdkRoots.addCodePaths(this)
                commitChanges()
            }
        }
        SdkFixtures.commit(elixir, SdkAdditionalData(erlang, elixir))

        return elixir
    }

    /** [sdk] as the module's SDK and the project's, since a library file has no module and reads the project's. */
    private fun moduleSdk(sdk: Sdk) {
        ModuleRootModificationUtil.setModuleSdk(module, sdk)
        WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = sdk }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** Each file's PSI and its tree, in a list that is the only reference the test keeps. */
    private fun holdAll(files: List<File>): List<Any> {
        val held = ArrayList<Any>()
        files.mapNotNull(corpus::psi).let { psi -> corpus.read { psi.forEach { held += it; held += it.node } } }

        return held
    }

    private fun machine(setup: String): String =
        buildString {
            // Only Linux has `/proc`; elsewhere the model and RAM are left out.
            val model = proc("cpuinfo")?.firstOrNull { it.startsWith("model name") }?.substringAfter(": ")
            appendLine("cpu: ${model?.let { "$it x " }.orEmpty()}${Runtime.getRuntime().availableProcessors()}")
            proc("meminfo")?.firstOrNull()?.let { appendLine("ram: ${it.substringAfter(":").trim()}") }
            appendLine("xmx: ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} MB")
            appendLine("ide build: ${ApplicationInfo.getInstance().build}")
            appendLine("leg: ${environment("ELIXIR_VERSION")}")
            appendLine("setup: $setup")
            appendLine("repetitions: $REPETITIONS")
            appendLine("lowering errors: ${corpus.loweringErrors.values.sum()}")
        }

    private fun proc(name: String): List<String>? = File("/proc/$name").takeIf(File::isFile)?.readLines()

    /** Nanosecond samples by measure and repetition, and paired ones by measure, each pooled over the repetitions. */
    private class Times {
        var rep = 0
        private val samples = linkedMapOf<String, MutableList<Pair<Int, Long>>>()
        private val pairs = linkedMapOf<String, MutableList<Pair<Long, Long>>>()

        fun add(measure: String, nanos: Long) {
            samples.getOrPut(measure) { mutableListOf() } += rep to nanos
        }

        /** One use's time [with] what is measured and [without] it. */
        fun pair(measure: String, with: Long, without: Long) {
            pairs.getOrPut(measure) { mutableListOf() } += with to without
        }

        fun time(measure: String, body: () -> Unit) {
            add(measure, measureNanoTime(body))
        }

        /** Each measure's median and p95, with its [figure], named [figureName], held to its limit in [budget]. */
        fun against(budget: Map<String, Long>, figureName: String, figure: (List<Long>) -> Long): String =
            buildString {
                appendLine("measure\tsamples\tmedian\tp95\tbudget ($figureName)\tover\tp95 by repetition")
                for ((measure, repNanos) in samples) {
                    val nanos = repNanos.map { it.second }
                    val limit = budget[measure]
                    val byRep = repNanos.groupBy({ it.first }, { it.second }).values.joinToString(", ") { time(p95(it)) }
                    appendLine(
                        "$measure\t${nanos.size}\t${time(median(nanos))}\t${time(p95(nanos))}\t" +
                            "${limit?.let(::time) ?: "-"}\t${if (limit != null && figure(nanos) > limit) "OVER" else ""}\t$byRep"
                    )
                }
            }

        /** Each paired measure's p95 with and without what it measures over the same uses, and the first over the second. */
        fun paired(budget: Map<String, Long>): String =
            buildString {
                appendLine()
                appendLine("paired measure\tuses\tp95 with\tp95 without\tadded\tbudget (added)\tover")
                for ((measure, pairs) in pairs) {
                    val with = p95(pairs.map { it.first })
                    val without = p95(pairs.map { it.second })
                    val limit = budget[measure]
                    appendLine(
                        "$measure\t${pairs.size}\t${time(with)}\t${time(without)}\t${time(with - without)}\t" +
                            "${limit?.let(::time) ?: "-"}\t${if (limit != null && with - without > limit) "OVER" else ""}"
                    )
                }
            }
    }

    private companion object {
        const val REPETITIONS = 5
        const val COLD = "cold"
        val PHASES = listOf(COLD, "warm")

        /** Warm but for the name index's finds by name, which completion's copy of a file starts without. */
        const val NAMES_EMPTY = "warm, names empty"
        val PAIRED_PHASES = listOf(COLD, NAMES_EMPTY, "warm")
        val HOLDER_KEYS = listOf("held", "chosen")

        /** The proposed budget, in nanoseconds, each a p95 over the five repetitions. */
        val TIME_BUDGET = mapOf(
            "inputsFor, warm, per call" to 25_000L,
            "inputsFor, cold" to 1_100_000L,
            "env at a use, warm, per use, $APP" to 10_000L,
            "env at a use, warm, per use, $DEP" to 5_000L,
            "env at a use, cold, first use in a file, $APP" to 3_500_000L,
            "env at a use, cold, first use in a file, $DEP" to 19_000_000L,
            "candidates, cold, first use in a file, $APP" to 2_200_000L,
            "candidates, cold, first use in a file, $DEP" to 13_000_000L,
            "visible, no prefix, warm, per use, $APP" to 1_100_000L,
            "visible, no prefix, warm, per use, $DEP" to 1_100_000L,
        )

        fun structNamesMeasure(hint: String, setting: String): String = "struct names, %$hint, expander $setting"

        /** In nanoseconds, each a median over the five repetitions, as the p95 varies too much between runs to hold a limit. */
        val STRUCT_NAMES_BUDGET = mapOf(
            "${structNamesMeasure("", "on")}, warm, per use, $APP" to 60_000_000L,
            "${structNamesMeasure("W", "on")}, warm, per use, $APP" to 10_000_000L,
            "${structNamesMeasure("", "off")}, warm, per use, $APP" to 35_000_000L,
            "${structNamesMeasure("W", "off")}, warm, per use, $APP" to 6_500_000L,
        )

        /** What is typed after a struct's `%` where the module names offered are timed: nothing, and one letter. */
        val STRUCT_HINTS = listOf("", "W")

        /** The prefixes completion past a stop is timed at, each reading the index: a name's first letter, and the whole name. */
        val PREFIXES: List<Pair<String, (Use.OfCall) -> String>> = listOf(
            "one letter" to { use -> (use as? Use.Named)?.name?.take(1).orEmpty() },
            "whole name" to { use -> (use as? Use.Named)?.name.orEmpty() },
        )

        /**
         * The time reading the name index by a prefix past a stop may add, in nanoseconds: over the app's uses that read
         * it, the p95 with the prefix less the p95 of the same uses with none. The dependencies' rows are measured with
         * no bound, as completion in their sources is rare.
         */
        val PAIRED_BUDGET = PREFIXES.associate { (label, _) ->
            "visible, past a stop, by prefix, $label, $NAMES_EMPTY, $APP" to 50_000_000L
        }
        val MEMORY_BUDGET = mapOf("PSI held" to "<= 340 MB, <= 460 kB a file", "PSI let go" to "<= 2 MB")

        fun median(values: List<Long>): Long = values.sorted()[(values.size - 1) / 2]

        /** By nearest rank. */
        fun p95(values: List<Long>): Long = values.sorted()[ceil(0.95 * values.size).toInt() - 1]

        fun time(nanos: Long): String =
            when {
                nanos >= 1_000_000 -> "%.2f ms".format(nanos / 1e6)
                else -> "%.1f µs".format(nanos / 1e3)
            }

        fun mb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))

        fun usedAfterGc(): Long {
            repeat(3) {
                System.gc()
                Thread.sleep(200)
            }
            val runtime = Runtime.getRuntime()

            return runtime.totalMemory() - runtime.freeMemory()
        }
    }
}
