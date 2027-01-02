package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.OrderEnumerator
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.impl.libraries.LibraryEx
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VirtualFileSystem
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.containers.CollectionFactory
import com.intellij.util.system.OS
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirFileType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.beam.MacroNameArity
import org.elixir_lang.beam.psi.BeamFileImpl
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.expander.interpreter.ANY_STRUCT
import org.elixir_lang.expander.interpreter.Declined
import org.elixir_lang.expander.interpreter.Filename
import org.elixir_lang.expander.interpreter.Unknown
import org.elixir_lang.expander.interpreter.UnknownValue
import org.elixir_lang.expander.interpreter.equal
import org.elixir_lang.expander.interpreter.reserveBits
import org.elixir_lang.facet.FacetModels
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.Dep
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.buildEnvFolder
import org.elixir_lang.mix.defaultBuildEnv
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.sync.scopedDepLibraryName
import org.elixir_lang.mix.sync.scopedLibraryNameToken
import org.elixir_lang.mix.watcher.Resolution
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.model.psi.config.ConfigSettings
import org.elixir_lang.navigation.isDecompiled
import org.elixir_lang.package_manager.virtualFile as packageFile
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.reference.Resolver
import org.elixir_lang.reference.resolver.Module
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.validContentRoots
import org.jetbrains.annotations.TestOnly
import java.io.IOException
import java.lang.ref.SoftReference
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap

/**
 * What each module exports and its struct, read from the copy Elixir loads for the file that asks: a `.beam`, or a
 * source file, which is read by expanding it. Answers are held, keyed by [VirtualFile], while every file and tracker
 * they read is unchanged.
 */
@Service(Service.Level.PROJECT)
internal class ProjectModules(private val project: Project) {
    /** What an expansion reads besides the project's files. An answer held for other inputs is recomputed. */
    data class Inputs(val level: ElixirLanguageLevel, val kernel: KernelImports, val os: OS)

    private val files = ByFile<Loaded>()
    private val beams = ByFile<Read>()

    private val readers = ByFile<MutableSet<VirtualFile>>()

    /** Held while [store] writes [files] and [readers], and [keep] writes [lastComplete]. */
    private val storing = Any()

    private val stored = SimpleModificationTracker()

    /**
     * Moves whenever an answer read from the held expansions may have changed: with each expansion stored, and with
     * everything a held expansion's stamps and inputs read (the PSI, files on disk, the roots, module names and paths, and
     * the SDKs' versions). An answer kept until this moves is never kept past [current] letting go of what it read.
     */
    val heldAnswers = ModificationTracker {
        stored.modificationCount +
            PsiModificationTracker.getInstance(project).modificationCount +
            VirtualFileManager.getInstance().modificationCount +
            ProjectRootManager.getInstance(project).modificationCount +
            names.modificationCount +
            SdkVersionsStore.getInstance().modificationCount
    }

    /**
     * Expansions kept apart from their files' PSI, which is let go once no editor shows it. Each is held softly: memory
     * pressure lets go of them, and navigation's next ask then finds less, once, and warms again.
     */
    private val warmed = ByFile<Held>(CollectionFactory.createConcurrentSoftValueMap())

    /** Each project file's modules' last complete runs, by the module's atom, held softly as [warmed] is. */
    private val lastComplete = ByFile<Map<String, Kept>>(CollectionFactory.createConcurrentSoftValueMap())

    /** Module names' and paths' counts. */
    private val names: ModuleNamesTracker by lazy { ModuleNamesTracker.getInstance(project) }
    @Volatile
    private var clauseCache = ClauseCache<VirtualFile, Clauses>(CLAUSE_BOUND, Clauses::weight)

    /** An empty clause cache within [bound] bytes, or the usual bound where it is `null`. */
    @TestOnly
    internal fun boundClauses(bound: Long?) {
        clauseCache = ClauseCache(bound ?: CLAUSE_BOUND, Clauses::weight)
    }

    /** Per holder, so a new holder computes afresh. */
    private val held = Key.create<Held>("org.elixir_lang.expander.ProjectModules.held")
    private val chosen =
        Key.create<CachedValue<ConcurrentHashMap<String, HeldCopies>>>("org.elixir_lang.expander.ProjectModules.chosen")

    /** [atom]'s exports, from the copy Elixir loads for [asker]. */
    @RequiresReadLock
    fun exports(asker: PsiFile, atom: String, inputs: Inputs): ModuleExports =
        lookup(asker, atom, inputs, compiling(asker), Memo()).answer.exports

    /** [atom]'s struct, from the copy Elixir loads for [asker]. */
    @RequiresReadLock
    fun struct(asker: PsiFile, atom: String, inputs: Inputs): ModuleStruct =
        lookup(asker, atom, inputs, compiling(asker), Memo()).answer.struct

    /**
     * [atom]'s clauses, from the copy Elixir loads for [asker], as [exports] chooses it: none where which copy loads is
     * unknown, or where it doesn't load with readable exports. They are read when asked, and held apart from the answers
     * within their own bound.
     */
    @RequiresReadLock
    fun clauses(asker: PsiFile, atom: String, inputs: Inputs): ModuleClauses? =
        clauses(asker, atom, inputs, compiling(asker), Memo()).clauses

    /**
     * [atom]'s clauses for [asker], with the stamps of what was read for them, as [lookup] gives an answer's.
     */
    private fun clauses(
        asker: PsiFile,
        atom: String,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
        reading: Boolean = false,
    ): ReadClauses {
        val stamps = Stamps()
        var transient = Transient.NONE
        val inPart = InPart()
        val choice = chosen(asker, atom, stamps) { transient = it }

        fun read(choice: Choice): ModuleClauses? =
            when (choice) {
                Choice.Unknown, Choice.None, is Choice.Several -> null
                is Choice.One ->
                    when (val copy = choice.copy) {
                        is Copy.Compiled -> compiledClauses(copy.virtualFile, inputs.level)
                        is Copy.Source if copy.virtualFile in inProgress -> {
                            val running = readRunning(asker, inProgress, copy.virtualFile, atom, inPart) { transient = it }

                            if (running == null) choice.whileRunning()?.let(::read) else null
                        }
                        is Copy.Source if reading -> null
                        is Copy.Source -> {
                            val run = sourceClauses(copy, inputs, inProgress, memo)
                            transient = run.transient
                            inPart.take(run.loaded.inPart)
                            stamps.addAll(run.loaded.stamps)

                            run.modules[atom] ?: if (run.loaded.answer(atom, choice.by) == null) read(choice.elsewhere) else null
                        }
                    }
            }

        return ReadClauses(read(choice), stamps, transient, inPart)
    }

    /** Where Elixir loads a module from for a file that asks. */
    sealed interface Located {
        /** Whether no copy holds the module: [None], or [Assumed] as the source copy that names it was expanded. */
        val holdsNone: Boolean get() = this == None || this == Assumed

        /** In dumb mode, where which copies there are is unknown. */
        data object Unknown : Located

        data object None : Located

        /**
         * The source copy that names the module holds none as it was expanded, under an assumption its run made, so it
         * may hold it where Mix compiles it; what the copies past it hold isn't then what loads.
         */
        data object Assumed : Located

        /** More than one copy, so which one loads is unknown. */
        class Several internal constructor(internal val each: List<Copy>) : Located {
            val copies: List<VirtualFile> get() = each.map { it.virtualFile }
        }

        /** @property source the source [beam]'s library or SDK attaches, which writes its definitions, `null` where none */
        class Compiled(val beam: VirtualFile, val exports: ModuleExports, val source: ElixirFile?) : Located

        /**
         * @property result the module as [file]'s expansion compiled it, `null` where it didn't
         * @property lastComplete whether that expansion ended before the module's definitions were known, so that
         *   [result] holds those of the module's last complete run that [file] still writes ([LastComplete.foundIn])
         */
        class Source(val file: ElixirFile, val result: ExpansionResult?, val lastComplete: Boolean = false) : Located {
            /** Whether the module's run ended ([ExpansionResult.Ended.endsRun]), so that it loads nowhere. */
            val ended: Boolean get() = lastComplete || result?.ended?.endsRun == true
        }
    }

    /** The copy of [atom] Elixir loads for [asker]. */
    @RequiresReadLock
    fun locate(asker: PsiFile, atom: String, inputs: Inputs): Located = located(asker, atom, choose(asker, atom)) { held(it, inputs) }!!

    /**
     * [locate]'s answer where it needs no expansion run: `null` where it would expand a source file whose expansion
     * isn't held, or isn't current.
     */
    @RequiresReadLock
    fun locateHeld(asker: PsiFile, atom: String, inputs: Inputs): Located? =
        located(asker, atom, choose(asker, atom)) { current(it, inputs) }

    /** [locate], keeping each source file's expansion it reaches, so that a later ask finds it while it is current. */
    @RequiresReadLock
    fun locateKept(asker: PsiFile, atom: String, inputs: Inputs): Located =
        located(asker, atom, choose(asker, atom)) { kept(it, inputs) }!!

    /** [locateKept], so that [locateHeld] finds what it reaches. */
    @RequiresReadLock
    fun warm(asker: PsiFile, atom: String, inputs: Inputs) {
        locateKept(asker, atom, inputs)
    }

    /**
     * Each of [several]'s copies of [atom] as [locate] answers one it alone holds: a `.beam`, or a source file's module.
     * A source file that leaves the name no module gives none, as the other copies hold it.
     */
    @RequiresReadLock
    fun locateEach(asker: PsiFile, several: Located.Several, atom: String, inputs: Inputs): List<Located> =
        each(asker, several, atom) { held(it, inputs) }.map { it!! }

    /**
     * [locateEach]'s answer where it needs no expansion run: `null` for a copy whose expansion isn't held, or isn't
     * current.
     */
    @RequiresReadLock
    fun locateEachHeld(asker: PsiFile, several: Located.Several, atom: String, inputs: Inputs): List<Located?> =
        each(asker, several, atom) { current(it, inputs) }

    /** [locateEach], keeping each copy's expansion, so that [locateEachHeld] finds it while it is current. */
    @RequiresReadLock
    fun warmEach(asker: PsiFile, several: Located.Several, atom: String, inputs: Inputs) {
        each(asker, several, atom) { kept(it, inputs) }
    }

    private fun each(asker: PsiFile, several: Located.Several, atom: String, hold: (ElixirFile) -> Held?): List<Located?> =
        several.each.map { located(asker, atom, Choice.One(it, Choice.None), hold) }.filterNot { it?.holdsNone == true }

    /** [file]'s expansion, kept apart from its PSI while it is current where nothing it read holds only for its run. */
    private fun kept(file: ElixirFile, inputs: Inputs): Held =
        held(file, inputs).also { kept ->
            if (kept.transient.isNone) file.virtualFile?.let { if (warmed[it] !== kept) warmed[it] = kept }
        }

    /** `null` where [hold] gives a source file no expansion. */
    private fun located(asker: PsiFile, atom: String, choice: Choice, hold: (ElixirFile) -> Held?): Located? =
        when (choice) {
            Choice.Unknown -> Located.Unknown
            Choice.None -> Located.None
            is Choice.Several -> Located.Several(choice.copies)
            is Choice.One ->
                when (val copy = choice.copy) {
                    is Copy.Compiled ->
                        Located.Compiled(copy.virtualFile, compiled(copy.virtualFile).exports, copy.source?.let { read(it) })
                    is Copy.Source -> {
                        val file = if (copy.virtualFile == fileOf(asker)) asker as? ElixirFile ?: copy.file else copy.file
                        val held = hold(file) ?: return null
                        if (choice.by == FoundBy.OWN_RUN) {
                            return if (held.loaded.answer(atom, choice.by) == null) {
                                located(asker, atom, choice.elsewhere, hold)
                            } else {
                                Located.Source(file, held.results[atom])
                            }
                        }
                        lastCompleteOf(held, file, copy.virtualFile, atom)?.let { return Located.Source(file, it, lastComplete = true) }

                        if (held.loaded.answer(atom, choice.by) == null) {
                            if (held.expansion.assumed) {
                                Located.Assumed
                            } else {
                                // Elixir loads none of a module whose run ended, as where its body raised, so the code
                                // path's copy stays; where there is none, what depends on it waits on it compiling,
                                // so it is read where it is written.
                                when (val fallen = located(asker, atom, choice.elsewhere, hold)) {
                                    Located.None -> ended(held.expansion, atom)?.let { Located.Source(file, it) } ?: fallen
                                    else -> fallen
                                }
                            }
                        } else {
                            Located.Source(file, held.results[atom])
                        }
                    }
                }
        }

    /**
     * [atom]'s module from its last complete run, as [file] writes it now, where [held], [file]'s expansion, doesn't know
     * what the module defines because the module's run ended, or the file's before it reached the module; `null`
     * where [held] knows, or no complete run is kept.
     */
    private fun lastCompleteOf(held: Held, file: ElixirFile, virtualFile: VirtualFile, atom: String): ExpansionResult? {
        if (atom in held.results) return null
        val current = ended(held.expansion, atom)
        if (!(current?.cutShort ?: held.mayHaveLeftModules)) return null
        val kept = lastComplete[virtualFile]?.get(atom)?.takeIf { it.isCurrent(held.loaded.inputs, virtualFile) } ?: return null
        held.found[atom]?.takeIf { it.of === kept }?.let { return it.result }
        val result = LastComplete.modular(file, atom)?.let { kept.run?.foundIn(it, current, held.loaded.inputs.level) }
        held.found[atom] = Found(kept, result)

        return result
    }

    /** [file]'s expansion, against the modules the other files define, held on [file] while what it read is unchanged. */
    @TestOnly
    @RequiresReadLock
    fun expansion(file: ElixirFile, inputs: Inputs): FileExpansion = held(file, inputs).expansion

    /**
     * [file]'s [expansion], the env each node of it was entered in, what each receiver it reached expanded to, and the
     * [Lowering] it read [file] through, held with it and kept apart from its PSI, so that [indexedHeld] finds it while
     * it is current.
     */
    @RequiresReadLock
    fun indexed(file: ElixirFile, inputs: Inputs): Indexed = kept(file, inputs).indexed!!

    /** [indexed] where [file]'s expansion is held and what it read is unchanged, else `null`; this expands nothing. */
    @RequiresReadLock
    fun indexedHeld(file: ElixirFile, inputs: Inputs): Indexed? = current(file, inputs)?.let { it.indexed!! }

    /**
     * @property quoted each call of a macro's output the expansion entered, by where it is written
     * @property fileReaders the code that read each file while a module's body ran, in the order it did
     * @param loaded each module [expansion] loaded, as its last definition in the file
     */
    class Indexed(
        val expansion: FileExpansion,
        val envs: EnvIndex,
        val receivers: ReceiverIndex,
        val lowering: Lowering,
        val quoted: QuotedIndex,
        private val fileReaders: Map<VirtualFile, List<FileReader>>,
        private val loaded: Map<String, ExpansionResult>,
    ) {
        /** [module] as the file's run left it: the definition it loaded, else the last whose run [ended]. */
        fun resultOf(module: String): ExpansionResult? = loaded[module] ?: ended(expansion, module)

        /** The result of the module the code at [range], whose env is [env], is in; `null` outside a module. */
        fun resultAt(range: TextRange, env: Env = envs.at(range)): ExpansionResult? =
            env.module?.let { expansion.resultAt(it, range) }

        /**
         * [module]'s result where it last [compiles][FileReader.compiles] [template], or last reads it where nothing in it
         * compiles it, as the file may define it more than once; else as [resultOf] gives it.
         */
        fun resultFor(template: VirtualFile, module: CompiledIn): ExpansionResult? {
            val last = compilersOf(template).lastOrNull { it.module == module }
                ?: fileReaders[template]?.lastOrNull { it.module == module }

            return last?.let { resultAt(it.call, it.env) } ?: resultOf(module.atom)
        }

        /** Each module whose body was running where the run read [file]. */
        fun modulesThatRead(file: VirtualFile): Set<CompiledIn> = fileReaders[file].orEmpty().mapTo(LinkedHashSet()) { it.module }

        /** The code that read [file] and [compiles][FileReader.compiles] it. */
        fun compilersOf(file: VirtualFile): List<FileReader> =
            fileReaders[file].orEmpty().filter { it.compiles(envs) }
    }

    /** [file] expanded afresh, with [observer] told what the expansion reaches. Nothing is held. */
    @TestOnly
    @RequiresReadLock
    fun observe(file: ElixirFile, inputs: Inputs, observer: ExpansionObserver): FileExpansion =
        compute(file, inputs, emptyMap(), Memo(), observer = observer).expansion

    /** [block]'s value, and each source file it expands and `.beam` whose mirror it reads, by name. */
    @TestOnly
    fun <T> runs(block: () -> T): Pair<T, List<String>> {
        val runs = ArrayList<String>()

        return carrying(Listener({ runs += it }, hearsWarmUps = false), block) to runs
    }

    /**
     * [block]'s value, with [starts] called on the run's thread as each of what [runs] lists starts, those of the warm-ups
     * [block] queues included.
     */
    @TestOnly
    fun <T> runs(starts: (String) -> Unit, block: () -> T): T = carrying(Listener(starts, hearsWarmUps = true), block)

    private class Listener(val starts: (String) -> Unit, val hearsWarmUps: Boolean)

    private val running = ThreadLocal<Listener>()

    /** [warm], which tells the caller's [runs] what it runs on the warm-up's thread. */
    fun heard(warm: () -> Unit): () -> Unit {
        val listener = running.get()?.takeIf(Listener::hearsWarmUps) ?: return warm

        return { carrying(listener, warm) }
    }

    /** [ExpanderThreads.hop], whose thread tells the caller's [runs] what it runs. */
    fun <T> hop(block: () -> T): T {
        val listener = running.get()

        return ExpanderThreads.hop { carrying(listener) { insideARun(block) } }
    }

    /** Whether this thread runs a file or an expression, which [hop] sets on the run's thread. */
    private val inRun = ThreadLocal<Boolean>()

    private fun <T> insideARun(block: () -> T): T {
        val outer = inRun.get()
        inRun.set(true)

        return try {
            block()
        } finally {
            inRun.set(outer)
        }
    }

    /** [block] with [listener] as this thread's [running]. */
    private fun <T> carrying(listener: Listener?, block: () -> T): T {
        if (listener == null) return block()
        val outer = running.get()
        running.set(listener)

        return try {
            block()
        } finally {
            running.set(outer)
        }
    }

    /**
     * [file]'s expansion under [inputs]: the one held, else that of the thread already running it for the same inputs,
     * else one run here. An ask inside a run never waits for another's, so no two runs wait for each other.
     */
    private fun held(file: ElixirFile, inputs: Inputs): Held {
        current(file, inputs)?.let { return it }
        if (inRun.get() == true) return run(file, inputs)
        val key = Going(file, inputs)

        while (true) {
            val mine = CompletableFuture<RunEnded>()
            val theirs = going.putIfAbsent(key, mine) ?: return lead(key, mine)

            when (val ended: RunEnded = ProgressIndicatorUtils.awaitWithCheckCanceled(theirs)) {
                is RunEnded.Answered -> if (ended.held.loaded.isCurrent(inputs)) return ended.held
                RunEnded.Cancelled -> {}
                RunEnded.Unshared -> return run(file, inputs)
            }
            current(file, inputs)?.let { return it }
        }
    }

    /** Runs [key]'s file for this ask and for those that wait on [mine], which [going] has for it. */
    private fun lead(key: Going, mine: CompletableFuture<RunEnded>): Held {
        var ended: RunEnded = RunEnded.Unshared

        try {
            // The run before may have stored its answer since this ask looked.
            val held = current(key.file, key.inputs) ?: run(key.file, key.inputs)
            if (held.transient.isNone) ended = RunEnded.Answered(held)

            return held
        } catch (cancelled: CancellationException) {
            ended = RunEnded.Cancelled
            throw cancelled
        } finally {
            // Once its answer is stored, so an ask that finds no run finds the answer.
            going.remove(key, mine)
            mine.complete(ended)
        }
    }

    /** The outermost runs going on now, each with what completes as it ends. */
    private val going = ConcurrentHashMap<Going, CompletableFuture<RunEnded>>()

    /** An outermost run: of one PSI file, as a copy of it may have other text. */
    private data class Going(val file: ElixirFile, val inputs: Inputs)

    /** How an outermost run ended, for the asks that waited for it. */
    private sealed interface RunEnded {
        class Answered(val held: Held) : RunEnded

        /** Its asker went away: one of them runs the file. */
        data object Cancelled : RunEnded

        /** It raised, or its answer holds only for itself: each of them runs the file. */
        data object Unshared : RunEnded
    }

    /** [file] run, and its answer stored where it holds for others. */
    private fun run(file: ElixirFile, inputs: Inputs): Held {
        val computed = compute(file, inputs, emptyMap(), Memo(), records = true)
        if (computed.transient.isNone) hold(file, computed)

        return computed
    }

    /** Holds [computed] as [file]'s run: in [warmed] too where [apart] from its PSI, or where [warmed] has one of it. */
    private fun hold(file: ElixirFile, computed: Held, apart: Boolean = false) {
        file.putUserData(held, computed)
        file.virtualFile?.let {
            keep(file, it, computed)
            if (apart || warmed[it] != null) warmed[it] = computed
            // Last, as it moves [heldAnswers].
            store(it, computed.loaded)
        }
    }

    /**
     * Keeps the run of each module that [held], the expansion of [file] at [virtualFile], loads as the module's
     * [lastComplete], in place of all [file] had where no run in it ended early.
     */
    private fun keep(file: ElixirFile, virtualFile: VirtualFile, held: Held) {
        if (!ProjectFileIndex.getInstance(project).isInContent(virtualFile)) return
        val loaded = held.loaded
        val text = CompiledText(file)
        val complete = held.results.mapValues { (_, result) -> Kept(text, result, loaded) }
        val all = !held.mayHaveLeftModules && results(held.expansion).none { it.ended.endsRun }

        synchronized(storing) {
            val before = if (all) emptyMap() else lastComplete[virtualFile].orEmpty()
                .filter { (atom, kept) -> atom !in complete && kept.isCurrent(loaded.inputs, virtualFile) }
            lastComplete[virtualFile] = before + complete
        }
    }

    /** [loaded] as [file]'s, and [file] as a reader of each file its run read, and of no file only its last run read. */
    private fun store(file: VirtualFile, loaded: Loaded) {
        // Two threads may store one file at once; each one's readers must match the expansion it leaves stored.
        synchronized(storing) {
            val before = files[file]?.read.orEmpty()
            files[file] = loaded
            for (read in before - loaded.read) readers[read]?.remove(file)
            for (read in loaded.read) readers.getOrPut(read) { ConcurrentHashMap.newKeySet() } += file
        }
        stored.incModificationCount()
    }

    /** The module a template belongs to, as [ownerHeld] answers it. */
    sealed interface TemplateOwner {
        /** Each file that may compile the template has run and none read it, or the modules it may belong to name different routers. */
        data object None : TemplateOwner

        /**
         * @property routes what the module, as its file's expansion under [inputs] compiled it, has its `~p` paths checked by
         * @property compiledIn the module, `null` where the template may belong to more than one
         * @property definedAt where [compiledIn]'s file defines it, as it may more than once; `null` where that isn't known
         */
        class Module(
            val inputs: Inputs,
            val routes: VerifiedRoutes.Configuration,
            val compiledIn: CompiledIn?,
            val definedAt: TextRange?,
        ) : TemplateOwner
    }

    /** Module [atom], compiled from [file], `null` where its code came from no file, as from `Code.eval_string`. */
    data class CompiledIn(val file: VirtualFile?, val atom: String)

    /**
     * A template's [owner], `null` where it isn't known.
     *
     * @property isConfirmed whether each file that may compile the template has run as it is now
     */
    class HeldOwner(val owner: TemplateOwner?, val isConfirmed: Boolean)

    /**
     * The module [template] belongs to, as Elixir expands its code in it: the innermost module whose body was running
     * where a file's run read it through `file:read_file`, and compiled it where any run did, from those files' held
     * expansions under the inputs [inputsOf] gives each. This expands nothing.
     *
     * It isn't known until each file that may compile the template has run once ([seekOwner]), nor where the held
     * expansion of one that compiled it isn't current. Where none compiled it, each must have run as it is now.
     */
    @RequiresReadLock
    fun ownerHeld(template: PsiFile, inputsOf: (ElixirFile) -> Inputs?): HeldOwner = owner(template, inputsOf, ::current)

    /**
     * [ownerHeld], keeping the expansion of each file whose run read [template], so that [ownerHeld] finds it while it is
     * current; each file that may compile it is run first ([seekOwner]).
     */
    @RequiresReadLock
    fun warmOwner(template: PsiFile, inputsOf: (ElixirFile) -> Inputs?): TemplateOwner? {
        seekOwner(template, inputsOf)

        return owner(template, inputsOf) { file, inputs -> kept(file, inputs).takeIf { it.transient.isNone } }.owner
    }

    /**
     * Runs each file that may compile [template] ([Search.candidates]), again only once anything its last run read or
     * looked for has changed, whether or not that run can be kept.
     */
    private fun seekOwner(template: PsiFile, inputsOf: (ElixirFile) -> Inputs?) {
        val sought = fileOf(template) ?: return
        if (isSought(sought, inputsOf) == true) return
        val search = searches[sought]?.takeIf { it.stamps.isCurrent() } ?: search(template, sought)

        for ((file, inputs) in withInputs(search.candidates, inputsOf)) {
            if (tried[file.virtualFile]?.isCurrent(inputs) == true) continue
            tried[file.virtualFile] = kept(file, inputs).loaded
        }
        searches[sought] = search
        // That each has run is an answer too, where no run was stored.
        stored.incModificationCount()
    }

    /**
     * Whether each file that may compile [sought] has run, and nothing its run read or looked for has changed; `null`
     * where one has never run, or none was looked for.
     */
    private fun isSought(sought: VirtualFile, inputsOf: (ElixirFile) -> Inputs?): Boolean? {
        val search = searches[sought] ?: return null
        val runs = withInputs(search.candidates, inputsOf).map { (file, inputs) -> tried[file.virtualFile]?.isCurrent(inputs) }.toList()
        if (null in runs) return null

        // The few candidates first: the stamps are of every file the search read.
        return false !in runs && search.stamps.isCurrent()
    }

    /**
     * The files that may compile [template], at [sought]: those its file's name gives, by the conventions of where
     * templates sit, then each Elixir file in its folder and those above that writes a string naming it.
     */
    private fun search(template: PsiFile, sought: VirtualFile): Search {
        val stamps = Stamps()
        val named = TemplateNames(sought.path, OS.CURRENT)
        val candidates = LinkedHashSet<VirtualFile>()
        (template.viewProvider.getPsi(ElixirLanguage) as? ElixirFile)?.conventionalPaths().orEmpty()
            .mapNotNullTo(candidates) { stamps.find(sought.fileSystem, it) }
        stamps.track(ProjectRootManager.getInstance(project))
        // A `mix.exs` created or deleted above a file moves the directory it is compiled in.
        stamps.track(names.above(sought.path))
        val root = ProjectFileIndex.getInstance(project).getContentRootForFile(sought)
        val folders = if (root == null) emptySequence() else generateSequence(sought.parent) { folder -> folder.parent.takeIf { folder != root } }

        for (folder in folders) {
            stamps.track(names.listing(folder.path))
            for (file in folder.children.filter { it.fileType is ElixirFileType }.sortedBy { it.name }) {
                ProgressManager.checkCanceled()
                stamps.source(file)
                val strings = stringsIn(file).ifEmpty { continue }
                val directories = sequence {
                    yield(folder.path)
                    // A path not made from `__DIR__` is read from the working directory.
                    compileDirectory(file, stamps)?.let { yield(it) }
                }
                if (directories.any { from -> strings.any { named.isNamedBy(it, from) } }) candidates += file
            }
        }

        return Search(stamps, candidates.toList())
    }

    private fun stringsIn(file: VirtualFile): Set<String> {
        strings[file]?.takeIf { (stamps, _) -> stamps.isCurrent() }?.let { return it.second }
        val stamps = Stamps().apply { source(file) }
        val text = PsiManager.getInstance(project).findViewProvider(file)?.contents ?: return emptySet()

        return writtenStrings(text).also { strings[file] = stamps to it }
    }

    /** @property candidates the files that may compile a template, as [stamps] stamp what they were found by */
    private class Search(val stamps: Stamps, val candidates: List<VirtualFile>)

    /** The last [Search] for each template. */
    private val searches = ByFile<Search>()

    /** The last run [seekOwner] made of each file. */
    private val tried = ByFile<Loaded>()

    /** The strings each file writes ([writtenStrings]), held softly as [warmed] is. */
    private val strings = ByFile<Pair<Stamps, Set<String>>>(CollectionFactory.createConcurrentSoftValueMap())

    private fun owner(template: PsiFile, inputsOf: (ElixirFile) -> Inputs?, hold: (ElixirFile, Inputs) -> Held?): HeldOwner {
        val read = fileOf(template) ?: return HeldOwner(TemplateOwner.None, isConfirmed = true)
        var confirmed = isSought(read, inputsOf) ?: return HeldOwner(null, isConfirmed = false)
        val compiling = ArrayList<TemplateOwner.Module>()
        val reading = ArrayList<TemplateOwner.Module>()

        for ((reader, inputs) in readersOf(read, inputsOf)) {
            val indexed = hold(reader, inputs)?.indexed
            if (indexed == null) {
                if (files[reader.virtualFile]?.compiled?.contains(read) == true) return HeldOwner(null, isConfirmed = false)
                confirmed = false
                continue
            }
            val compilers = indexed.compilersOf(read).mapTo(HashSet()) { it.module }
            // A run that no longer reads the template, as after an edit, names no owner of it.
            for (module in indexed.modulesThatRead(read)) {
                val result = indexed.resultFor(read, module)
                (if (module in compilers) compiling else reading) +=
                    TemplateOwner.Module(inputs, VerifiedRoutes.Configuration.of(result), module, result?.origin)
            }
        }
        if (compiling.isEmpty() && !confirmed) return HeldOwner(null, isConfirmed = false)

        return HeldOwner(ownerAmong(compiling.ifEmpty { reading }), confirmed)
    }

    private fun ownerAmong(owners: List<TemplateOwner.Module>): TemplateOwner {
        val first = owners.firstOrNull() ?: return TemplateOwner.None
        val routes = owners.drop(1).fold(first.routes) { shared, owner -> shared.sharedWith(owner.routes) ?: return TemplateOwner.None }

        // One module has an owner for each run that compiled it, as its own file's and that of a file requiring it.
        val single = owners.distinctBy { it.compiledIn }.singleOrNull()

        return TemplateOwner.Module(first.inputs, routes, single?.compiledIn, single?.definedAt)
    }

    /** The files whose stored runs read [read], each with the inputs [inputsOf] gives it, where it gives any. */
    private fun readersOf(read: VirtualFile, inputsOf: (ElixirFile) -> Inputs?): Sequence<Pair<ElixirFile, Inputs>> =
        withInputs(readers[read].orEmpty(), inputsOf)

    private fun withInputs(files: Collection<VirtualFile>, inputsOf: (ElixirFile) -> Inputs?): Sequence<Pair<ElixirFile, Inputs>> =
        files.asSequence().mapNotNull { virtualFile ->
            val file = psi(virtualFile) as? ElixirFile

            file?.let(inputsOf)?.let { file to it }
        }

    /** [file]'s held expansion, or the one [warmed] keeps for it, where what it read is unchanged. */
    private fun current(file: ElixirFile, inputs: Inputs): Held? =
        (file.getUserData(held) ?: file.virtualFile?.let { warmed[it] })?.takeIf { it.loaded.isCurrent(inputs) }

    /** [asker]'s file as compiling, with none of its modules loaded yet. */
    private fun compiling(asker: PsiFile): Map<VirtualFile, Map<String, Answer>> =
        fileOf(asker)?.let { mapOf(it to emptyMap()) } ?: emptyMap()

    /**
     * @param inProgress the source files whose expansions are running above this lookup, each with the modules its
     *   expansion has loaded so far
     * @param memo the values computed so far in this outermost call that hold only for some runs
     */
    private fun lookup(
        asker: PsiFile,
        atom: String,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
        reading: Boolean = false,
    ): Looked {
        val stamps = Stamps()
        var transient = Transient.NONE
        val inPart = InPart()
        val choice = chosen(asker, atom, stamps) { transient = it }

        fun answer(choice: Choice): Answer =
            when (choice) {
                Choice.None -> ABSENT
                Choice.Unknown, is Choice.Several -> UNREADABLE
                is Choice.One ->
                    when (val copy = choice.copy) {
                        is Copy.Compiled -> compiled(copy.virtualFile)
                        // Elixir loads each module as its own `defmodule` compiles, so one still compiling isn't loaded yet.
                        is Copy.Source if copy.virtualFile in inProgress -> {
                            val running = readRunning(asker, inProgress, copy.virtualFile, atom, inPart) { transient = it }

                            running ?: choice.whileRunning()?.let(::answer) ?: UNREADABLE
                        }
                        // Expanding the file here wouldn't be under the read, whose env and directory it may read.
                        is Copy.Source if reading -> UNREADABLE
                        is Copy.Source -> {
                            val (loaded, below) = loaded(copy, inputs, inProgress, memo)
                            transient = below
                            inPart.take(loaded.inPart)
                            stamps.addAll(loaded.stamps)

                            loaded.answer(atom, choice.by) ?: answer(choice.elsewhere)
                        }
                    }
            }

        return Looked(answer(choice), stamps, transient, inPart)
    }

    /**
     * [choose]'s choice, with [stamps] gaining those that move when it may: none where it is unknown, which holds only
     * while the index is dumb ([transient]), else its entry's and each of several copies' own. A source copy's content
     * stamps are its expansion's. A name no index holds isn't looked for in [asker]'s own file, which is compiling and
     * whose run decides what its code may have created ([Run.maybeCreated]).
     */
    private fun chosen(asker: PsiFile, atom: String, stamps: Stamps, transient: (Transient) -> Unit): Choice {
        val own = fileOf(asker)
        var choice = choose(asker, atom, stamps)
        while (choice is Choice.One && choice.by != FoundBy.INDEX && choice.copy.virtualFile == own) choice = choice.elsewhere
        if (choice is Choice.Several) choice.copies.forEach { stamps.copy(it) }
        if (choice == Choice.Unknown) transient(Transient.DUMB)

        return choice
    }

    /**
     * Which of [atom]'s copies Elixir loads for [asker]: unknown in dumb mode, else none, several or the one. A name no
     * copy holds is looked for in what [asker]'s own run made, then in the file of its nearest parent name
     * ([parentsFile]). [into] takes the stamps of each entry read ([heldCopies]).
     */
    private fun choose(asker: PsiFile, atom: String, into: Stamps? = null): Choice {
        if (DumbService.isDumb(project)) return Choice.Unknown
        val held = heldCopies(asker, atom)
        into?.addAll(held.stamps)
        val chosen = chosenCopies(held)
        val fallback = codePath(held)

        return when (val copy = chosen.singleOrNull()) {
            null ->
                if (chosen.isEmpty()) {
                    val elsewhere = parentsFile(asker, atom, fallback, into) ?: Choice.None

                    ownCopy(asker)?.let { Choice.One(it, elsewhere, FoundBy.OWN_RUN) } ?: elsewhere
                } else {
                    Choice.Several(chosen)
                }
            else -> Choice.One(copy, fallback)
        }
    }

    /**
     * The choice among the `.beam`s of the libraries and the SDK outside the project's content that aren't among the
     * copies [held] prefers, which Elixir loads from the code path where a source file leaves the name no module.
     */
    private fun codePath(held: HeldCopies): Choice {
        val beams = held.fallback.map(::compiledCopy)

        return when (beams.size) {
            0 -> Choice.None
            1 -> Choice.One(beams.single(), Choice.None)
            else -> Choice.Several(beams)
        }
    }

    private fun ownCopy(asker: PsiFile): Copy.Source? =
        fileOf(asker)?.let { virtualFile -> (asker as? ElixirFile)?.let { Copy.Source(it, virtualFile) } }

    /**
     * The source file of [atom]'s nearest parent name that one source file defines, as the copy that may create [atom]
     * under a name it computes, as a router creates its `Helpers`: `Elixir.A.B.C`'s `Elixir.A.B`, then `Elixir.A`.
     * Several where the nearest parent has several copies, as any may be the one that ran; `null` where no file defines
     * a parent. [into] takes the stamps of each parent's entry.
     */
    private fun parentsFile(asker: PsiFile, atom: String, fallback: Choice, into: Stamps?): Choice? {
        var parent = atom.substringBeforeLast('.', "")

        while (parent.contains('.')) {
            val held = heldCopies(asker, parent)
            into?.addAll(held.stamps)
            val chosen = chosenCopies(held)
            if (chosen.size > 1) return Choice.Several(chosen)
            (chosen.singleOrNull() as? Copy.Source)?.let { file -> return Choice.One(file, fallback, FoundBy.PARENT) }
            parent = parent.substringBeforeLast('.', "")
        }

        return null
    }

    /** What says a file may define a module. */
    private enum class FoundBy {
        /** An index names the module there. */
        INDEX,

        /** The file asks, and its own run may have made the module, as `Module.create` does. */
        OWN_RUN,

        /** The file defines the name's nearest parent ([parentsFile]). */
        PARENT,
    }

    private sealed interface Choice {
        data object Unknown : Choice
        data object None : Choice
        class Several(val copies: List<Copy>) : Choice

        /** @property elsewhere where Elixir loads the name from once [copy], a source file, leaves it no module */
        class One(val copy: Copy, val elsewhere: Choice, val by: FoundBy = FoundBy.INDEX) : Choice {
            /**
             * Where Elixir loads the name from while [copy], a source file, still runs and hasn't loaded it: [elsewhere]
             * where an index names the module there, else unknown, `null`.
             */
            fun whileRunning(): Choice? = if (by == FoundBy.INDEX) elsewhere else null
        }
    }

    /** The copies of [held]'s name Elixir prefers for its asker. A reparse replaces a file's PSI, so each source copy's PSI is found again. */
    private fun chosenCopies(held: HeldCopies): List<Copy> =
        held.chosen.mapNotNull { copy ->
            if (copy.compiled) {
                compiledCopy(copy)
            } else {
                read(copy.virtualFile)?.let { Copy.Source(it, copy.virtualFile) }
            }
        }

    private fun compiledCopy(copy: HeldCopy): Copy.Compiled = Copy.Compiled(copy.virtualFile, copy.source)

    /** A file added, moved or deleted, a module name defined or dropped, a root. */
    fun copyTrackers(): Array<Any> =
        arrayOf(
            VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            names,
            ProjectRootManager.getInstance(project),
        )

    /**
     * The one source file [beam]'s library or SDK attaches, as [asker]'s copies of [atom] pair it; `null` where it
     * attaches none or several, or [beam] is no copy Elixir may load for [asker].
     */
    @RequiresReadLock
    fun sourceOf(asker: PsiFile, atom: String, beam: VirtualFile): VirtualFile? =
        heldCopies(asker, atom).let { it.chosen.asSequence() + it.fallback }.firstOrNull { it.virtualFile == beam }?.source

    /** Each `.beam` Elixir may load of [atom] for [asker] whose library or SDK attaches [source] for it. */
    @RequiresReadLock
    fun beamsOf(asker: PsiFile, atom: String, source: VirtualFile): List<VirtualFile> =
        heldCopies(asker, atom).chosen.filter { it.source == source }.map { it.virtualFile }

    /** The files of the copies Elixir loads of [atom] for [asker]. Needs no [Inputs], as the choice is made from the roots. */
    @RequiresReadLock
    fun loadedFrom(asker: PsiFile, atom: String): Set<VirtualFile> = heldCopies(asker, atom).chosen.mapTo(HashSet()) { it.virtualFile }

    /**
     * Held per asker while the roots and the asker's path hold, as they say which copies load for it, and each entry while
     * its name, the roots and, on disk, every copy it is ruled from hold.
     */
    private fun heldCopies(asker: PsiFile, atom: String): HeldCopies {
        val byAtom = CachedValuesManager.getManager(project).getCachedValue(
            asker,
            chosen,
            {
                CachedValueProvider.Result.create(
                    ConcurrentHashMap<String, HeldCopies>(),
                    ProjectRootManager.getInstance(project),
                    names.askerPath(fileOf(asker)),
                )
            },
            false,
        )
        byAtom[atom]?.takeIf { it.stamps.isCurrent() }?.let { return it }

        val stamps = Stamps()
        stamps.track(names.name(atom))
        stamps.track(ProjectRootManager.getInstance(project))
        val indexName = org.elixir_lang.Module.indexName(atom)
        trackCompiling(asker, indexName, stamps)
        val loadable = Module.resolveLoadable(asker, indexName)
        val loaded = loadable.loaded.map { copy(it.element) }
        val chosen = Resolver.preferred(asker, false, loadable.loaded).mapNotNull { copy(it.element) }.distinctBy { it.virtualFile }
        val chosenFiles = chosen.mapTo(HashSet()) { it.virtualFile }
        val fallback = loaded.filterNotNull()
            .filter { it.compiled && it.virtualFile !in chosenFiles && isDependencyOutput(it.virtualFile) }
            .distinctBy { it.virtualFile }
        // Each copy the choice is ruled from, kept or not, and so each source a `.beam` may pair with: a deletion, or a
        // rename or a rewrite with no tree loaded, moves no name.
        loadable.files.forEach(stamps::onDisk)
        val paired = { copy: HeldCopy ->
            if (copy.compiled) HeldCopy(copy.virtualFile, true, loadable.sourceOf(copy.virtualFile)) else copy
        }
        val copies = HeldCopies(chosen.map(paired), fallback.map(paired), loaded.map { it?.virtualFile }, stamps)
        byAtom[atom] = copies

        return copies
    }

    /**
     * What moves which project files defining [indexName] [asker]'s scope holds, as an asker Mix compiles reaches only the
     * files Mix compiles in the projects it reaches: a `mix.exs` coming or going above the asker or one of those files, a
     * content `mix.exs` changing, one outside content that the asker's reach ([CompiledFiles.reached]) or the finding of a
     * file's project ([compilingOf]) reads, or a folder or `mix.exs` the reach looks for, or an entry of an apps folder
     * it lists, coming or going.
     */
    private fun trackCompiling(asker: PsiFile, indexName: String, stamps: Stamps) {
        val projectScope = GlobalSearchScope.projectScope(project)
        val askerFile = fileOf(asker)
        askerFile?.let { stamps.track(names.above(it.path)) }
        StubIndex.getInstance().getContainingFilesIterator(ModularName.KEY, indexName, project, projectScope).forEach {
            stamps.track(names.above(it.path))
            compilingOf(it, stamps)
        }
        FilenameIndex.getVirtualFilesByName(MIX_EXS, projectScope).forEach(stamps::source)
        askerFile
            ?.let { compilingOf(it, stamps) }
            ?.let { CompiledFiles.reached(it, project) }
            ?.let { reached ->
                reached.read.forEach(stamps::source)
                reached.paths.forEach { stamps.track(names.path(it)) }
                reached.listings.forEach { stamps.track(names.listing(it)) }
            }
    }

    /** What the module [beam] holds exports, read once for each of its contents. */
    @RequiresReadLock
    fun exports(beam: VirtualFile): ModuleExports = compiled(beam).exports

    private fun compiled(beam: VirtualFile): Answer {
        val stamp = beam.modificationStamp
        beams[beam]?.takeIf { it.stamp == stamp }?.let { return it.answer }

        val bytes = contents(beam) ?: return UNREADABLE
        val exports = LoadedModules.exports(bytes, beam.path)
        val answer = Answer(exports, LoadedModules.struct(exports) { bytes to beam.path })
        beams[beam] = Read(stamp, answer)

        return answer
    }

    /** The Elixir source [file]'s PSI, as the walk finds it; `null` for a `.beam`, whose mirror is [mirror]'s. */
    @RequiresReadLock
    fun read(file: VirtualFile): ElixirFile? = psi(file) as? ElixirFile

    /** [beam]'s decompiled mirror, which builds it where it isn't built. */
    @RequiresBackgroundThread(generateAssertion = false)
    @RequiresReadLock
    fun mirror(beam: VirtualFile): ElixirFile? {
        running.get()?.starts?.invoke(beam.name)

        return (psi(beam) as? PsiCompiledFile)?.decompiledPsiFile as? ElixirFile
    }

    /** [beam]'s decompiled mirror where it is built already; this builds none. */
    @RequiresReadLock
    fun builtMirror(beam: VirtualFile): ElixirFile? = (psi(beam) as? BeamFileImpl)?.cachedMirror as? ElixirFile

    private fun psi(file: VirtualFile): PsiFile? = if (file.isValid) PsiManager.getInstance(project).findFile(file) else null

    private fun compiledClauses(beam: VirtualFile, level: ElixirLanguageLevel): ModuleClauses? {
        val stamp = beam.modificationStamp
        (clauseCache[beam] as? Clauses.Compiled)?.takeIf { it.stamp == stamp && it.level == level }?.let { return it.clauses }

        val deprecations = (compiled(beam).exports as? ModuleExports.Present)?.deprecated ?: return null
        val bytes = contents(beam) ?: return null
        val clauses = CompiledModule.of(bytes, beam.path, level, deprecations)?.let { ModuleClauses.of(it, beam, stamp) }
        clauseCache[beam] = Clauses.Compiled(stamp, level, clauses)

        return clauses
    }

    /**
     * Where [clause] is written in its `.beam`'s decompiled mirror: that clause, or the module where the mirror has no
     * such clause; `null` where the `.beam` has changed since [clause] was read, or the mirror has no single module.
     */
    @RequiresBackgroundThread(generateAssertion = false)
    @RequiresReadLock
    fun placed(clause: CompiledClause): Pair<ElixirFile, TextRange>? = placed(clause, { null }, ::mirror, ::Pair)

    /**
     * [inSource]'s answer, else [inMirror]'s at the place [placed] gives in the mirror [mirror] gives for the `.beam`;
     * `null` where neither answers, and, with none of them asked, where the `.beam` has changed since [clause] was read.
     */
    @RequiresReadLock
    inline fun <T : Any> placed(
        clause: CompiledClause,
        inSource: () -> T?,
        mirror: (VirtualFile) -> ElixirFile?,
        inMirror: (ElixirFile, TextRange) -> T?,
    ): T? {
        if (clause.beam.modificationStamp != clause.stamp) return null
        inSource()?.let { return it }
        val built = mirror(clause.beam) ?: return null

        return rangeIn(built, clause)?.let { inMirror(built, it) }
    }

    /** [clause]'s range in [mirror], its `.beam`'s; `null` where [mirror] has no single module. */
    @RequiresReadLock
    private fun rangeIn(mirror: ElixirFile, clause: CompiledClause): TextRange? {
        val modular = mirror.modulars().singleOrNull() ?: return null
        val held = (clauseCache[clause.beam] as? Clauses.Compiled)?.takeIf { it.stamp == clause.stamp }
        val ranges = held?.ranges ?: mirroredRanges(modular).also { held?.ranges = it }

        return mirroredRange(clause, modular, ranges)
    }

    /** The clauses of each module [copy] loads, with the expansion that compiled them. */
    private fun sourceClauses(
        copy: Copy.Source,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
    ): SourceRun {
        (clauseCache[copy.virtualFile] as? Clauses.Source)
            ?.takeIf { it.loaded.isCurrent(inputs) && it.loaded.holdsWhile(inProgress) }
            ?.let { return SourceRun(it, Transient.NONE) }

        return expanded(copy, inputs, inProgress, memo)
    }

    /** An observer putting each module's clauses, as it loads, into [modules], or taking them out where it has none. */
    private fun clausesInto(modules: MutableMap<String, ModuleClauses>) =
        object : ExpansionObserver {
            override fun entering(node: ElixirAst, state: ExState, env: Env) {}

            override fun clausesLoaded(module: String, clauses: ModuleClauses?) {
                if (clauses == null) modules.remove(module) else modules[module] = clauses
            }
        }

    private fun copy(element: PsiElement): HeldCopy? {
        val file = element.containingFile ?: return null
        val virtualFile = fileOf(file) ?: return null

        return when {
            element.isDecompiled() -> HeldCopy(virtualFile, compiled = true)
            file.originalFile is ElixirFile -> HeldCopy(virtualFile, compiled = false)
            else -> null
        }
    }

    /** [copy]'s modules, and what they read that holds only for this run. */
    private fun loaded(
        copy: Copy.Source,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
    ): Pair<Loaded, Transient> {
        // A stored value read the files in progress here as loaded, where this run must read them as compiling.
        files[copy.virtualFile]
            ?.takeIf { it.isCurrent(inputs) && it.holdsWhile(inProgress) }
            ?.let { return it to Transient.NONE }

        return expanded(copy, inputs, inProgress, memo).let { it.loaded to it.transient }
    }

    /**
     * [copy] expanded, from [memo] where this call already expanded it under [inProgress]. The clauses it loads are kept
     * with it, so a later read of them doesn't expand the file again: held where nothing it read holds only for this
     * run, and else in [memo]. A run held is the file's, for an ask for its index too.
     */
    private fun expanded(copy: Copy.Source, inputs: Inputs, inProgress: Map<VirtualFile, Map<String, Answer>>, memo: Memo): SourceRun {
        memo.of(copy.virtualFile, inProgress)?.let { return it }

        val modules = HashMap<String, ModuleClauses>()
        val computed = compute(copy.file, inputs, inProgress, memo, records = true, observer = clausesInto(modules))
        val run = SourceRun(Clauses.Source(computed.loaded, modules), computed.transient)
        if (computed.transient.isNone) {
            if (current(copy.file, inputs) == null) hold(copy.file, computed, apart = true)
            clauseCache[copy.virtualFile] = run.clauses
        } else if (!computed.transient.dumb) {
            memo.add(copy.virtualFile, run)
        }

        return run
    }

    /** A source file's expansion: the modules it loaded with their [clauses], and what it read that holds only for its run. */
    private class SourceRun(val clauses: Clauses.Source, val transient: Transient) {
        val loaded: Loaded get() = clauses.loaded
        val modules: Map<String, ModuleClauses> get() = clauses.modules
    }

    /** Only a computation that completes is stored, so a cancelled one leaves nothing behind. */
    private fun compute(
        file: ElixirFile,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
        records: Boolean = false,
        observer: ExpansionObserver = ExpansionObserver.NONE,
        config: ConfigRead? = null,
    ): Held = hop { computeHere(file, inputs, inProgress, memo, records, observer, config) }

    /** [compute] on this thread. */
    private fun computeHere(
        file: ElixirFile,
        inputs: Inputs,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
        records: Boolean,
        observer: ExpansionObserver,
        config: ConfigRead?,
    ): Held {
        running.get()?.starts?.invoke(file.name)
        val virtualFile = file.virtualFile
        val stamps = Stamps()
        if (virtualFile != null) stamps.source(virtualFile) else stamps.own(file)
        val modules = HashMap<String, Answer>()
        val results = HashMap<String, ExpansionResult>()
        val compiling = fileOf(file)
        val written = writtenIn(file)
        val buildTarget = buildTarget(compiling, config, stamps)
        val within = compiling?.let { inProgress + (it to modules) } ?: inProgress
        val looked = HashMap<String, Looked>()
        val fileReaders = HashMap<VirtualFile, MutableList<FileReader>>()
        // A re-read answer joins the one it supersedes, as the expansion used both.
        val used = ArrayList<Looked>()
        val transients = ArrayList<Transient>()
        val shared = config?.shared ?: RunShared()
        val took = shared.inPart::take
        // The config read the file's build runs after, whose follows loaded modules the file then sees. A read reads none.
        val buildRead by lazy(LazyThreadSafetyMode.NONE) {
            if (config != null) null else readOf(written, buildTarget, inputs, stamps) { transients += it }?.also { took(it.table.inPart) }
        }
        // Which copy the index holds of each module the read followed, asked once for its exports, struct and clauses.
        val copies = HashMap<String, Boolean?>()
        // The clauses of each module the read followed, read once for every call into it.
        val followedClauses = HashMap<String, ModuleClauses?>()
        // Whether nothing is registered under each name `whereis/1` asks of, asked once for every call.
        val unregisteredNames = HashMap<String, Boolean>()
        fun seenFromRead(atom: String, withClauses: Boolean): FollowedLoad? {
            val read = buildRead ?: return null
            val followed = read.table.followed[atom] ?: return null
            val clauses = when {
                !withClauses -> null
                atom in followedClauses -> followedClauses[atom]
                else -> readClauses(read, atom, stamps) { transients += it }.also { followedClauses[atom] = it }
            }
            val copy = if (atom in copies) {
                copies[atom]
            } else {
                indexCopy(chosen(file, atom, stamps) { transients += it }).also { copies[atom] = it }
            }

            return seenAfterFollow(FollowedLoad(followed, clauses), copy, inputs.level, FollowedBy.READ)
        }
        val ask = { atom: String ->
            seenFromRead(atom, false)?.module?.let { Answer(it.exports, it.struct) }
                ?: (
                    looked[atom]?.takeIf { it.transient.holdsWhile(within) }
                        ?: lookup(file, atom, inputs, within, memo, config != null).also {
                            looked[atom] = it
                            used += it
                        }
                    ).also { took(it.inPart) }.answer
        }
        val top = Env.empty(inputs.level, inputs.kernel)
        val envs = if (records) EnvIndex(top) else null
        val receivers = if (records) ReceiverIndex() else null
        val quoted = if (records) QuotedIndex() else null
        val watch = if (records) RaiseWatch(inputs.level) else null
        val lowering = Lowering.of(file, inputs.level)
        val expansion = Expander.expandFile(
            lowering.lower(file).let { if (file.isDecompiled()) compilerOutput(it) { writtenDefinitions(file) } else it },
            top,
            inputs.level,
            { ask(it).exports },
            { ask(it).struct },
            appEnv(inputs, stamps, written, file, { buildRead }, config, inProgress, buildTarget?.app) { transients += it },
            object : ExpansionObserver by observer {
                override fun entering(node: ElixirAst, state: ExState, env: Env) {
                    envs?.entering(node, env)
                    watch?.entering(node, env)
                    observer.entering(node, state, env)
                }

                override fun enteringClause(construct: ElixirAst, clause: ElixirAst, env: Env) {
                    envs?.enteringClause(construct, clause)
                    watch?.entering(clause, env)
                    observer.enteringClause(construct, clause, env)
                }

                override fun placed(node: ElixirAst, place: Place.Written, body: Place.Written?, env: Env) {
                    quoted?.placed(node, place, body, env)
                    observer.placed(node, place, body, env)
                }

                override fun capturing(capture: ElixirAst) {
                    quoted?.capturing(capture)
                    observer.capturing(capture)
                }

                override fun dispatched(node: ElixirAst, dispatch: Dispatch, called: NamedFunction) {
                    envs?.dispatched(node, dispatch)
                    watch?.dispatched(node, dispatch)
                    quoted?.dispatched(node, dispatch, called)
                    observer.dispatched(node, dispatch, called)
                }

                override fun left(node: ElixirAst, expansion: Expansion) {
                    envs?.left(node, expansion)
                    observer.left(node, expansion)
                }

                override fun raised(node: ElixirAst, writtenAt: (ElixirAst) -> Place.Written?) {
                    watch?.raised(node)?.let { held ->
                        envs?.held(held)
                        quoted?.held(held, writtenAt)
                    }
                    observer.raised(node, writtenAt)
                }

                override fun uncompiled(defmodule: ElixirAst, body: ElixirAst) {
                    envs?.uncompiled(defmodule, body)
                    observer.uncompiled(defmodule, body)
                }

                override fun receiver(qualifier: ElixirAst, value: Term, env: Env) {
                    receivers?.expanded(qualifier, value, env)
                    observer.receiver(qualifier, value, env)
                }

                override fun loaded(result: ExpansionResult, exports: ModuleExports, struct: ModuleStruct) {
                    // A module that loads as absent, as one whose body raised does, leaves the name no module of this
                    // file's.
                    if (exports == ModuleExports.Absent) {
                        modules.remove(result.module)
                        results.remove(result.module)
                    } else {
                        modules[result.module] = Answer(exports, struct)
                        results[result.module] = result
                    }
                    observer.loaded(result, exports, struct)
                }

                override fun reached(module: FollowedModule) {
                    modules[module.name] = Answer(module.exports, module.struct)
                    observer.reached(module)
                }
            },
            file = {
                // A rename or move discards this run's answers.
                stamps.track(names.askerPath(written))
                runPath(written, inputs.os, OS.CURRENT)
            },
            virtualFile = virtualFile,
            os = inputs.os,
            buildTarget = buildTarget,
            config = config,
            files = runFiles(written, inputs, within, memo, stamps, reading = config != null, script = buildTarget?.script == true, { buildRead }, fileReaders, took) { transients += it },
            unregistered = { atom ->
                buildTarget?.app != null && unregisteredNames.getOrPut(atom) { unregistered(file, atom, stamps) { transients += it } }
            },
            directories = { path ->
                // A `mix.exs` created or deleted above the file moves its answer.
                stamps.track(names.above(path))
                written?.fileSystem?.findFileByPath(path)?.let { compileDirectory(it, stamps) }
            },
            clauses = { atom ->
                val seen = seenFromRead(atom, true)

                if (seen != null) {
                    seen.clauses
                } else {
                    clauses(file, atom, inputs, within, memo, config != null).also { read ->
                        stamps.addAll(read.stamps)
                        transients += read.transient
                        took(read.inPart)
                    }.clauses
                }
            },
            shared = shared,
        )
        used.forEach { stamps.addAll(it.stamps) }

        val uncompiled = LoadedModules.uncompiledExports(expansion)?.let { Answer(it, ModuleStruct.Unreadable) }
        val transient = Transient.merged(transients + used.map(Looked::transient)).leaving(compiling)

        // A copy: the map's own keys would hold each reader's env for as long as [loaded] is.
        val read = HashSet(fileReaders.keys)
        val compiled = read.filterTo(HashSet()) { file -> fileReaders.getValue(file).any { it.compiles(envs) } }
        val loaded =
            Loaded(inputs, modules, uncompiled, expansion.unfollowedRan, stamps, followedBy(expansion, modules), read, compiled, shared.inPart.kept())

        val indexed = if (records) {
            Indexed(expansion, envs!!.apply { seal() }, receivers!!, lowering, quoted!!.apply { seal() }, fileReaders, results)
        } else {
            null
        }

        return Held(loaded, expansion, results, transient, indexed)
    }

    /** The modules [expansion]'s follows loaded, of those its run [loaded]: each that isn't its own, at its top or nested. */
    private fun followedBy(expansion: FileExpansion, loaded: Map<String, Answer>): List<FollowedModule> {
        val own = results(expansion).mapTo(HashSet()) { it.module }

        return loaded.filterKeys { it !in own }.map { (name, answer) -> FollowedModule(name, answer.exports, answer.struct) }
    }

    /**
     * [ast], a node expanded on its own in [env], with the modules [asker] loads. Without [clauses] each macro of theirs
     * stops it as an [Expansion.Opaque].
     */
    @RequiresReadLock
    fun expand(
        ast: ElixirAst,
        env: Env,
        inputs: Inputs,
        asker: PsiFile,
        clauses: ModuleClauses.Lookup = ModuleClauses.Lookup.NONE,
    ): Expansion =
        hop {
            Expander.expand(
                ast,
                ExState.empty(inputs.level),
                env,
                inputs.level,
                { exports(asker, it, inputs) },
                { struct(asker, it, inputs) },
                appEnv(inputs, asker),
                clauses = clauses,
            )
        }

    /** The app env a default build of the project sees, for an expansion that keeps no stamps, of the `.app` files [asker] loads. */
    @RequiresReadLock
    fun appEnv(inputs: Inputs, asker: PsiFile): AppEnv = appEnv(inputs, Stamps(), null, asker, { null }, null, emptyMap(), null) {}

    /**
     * The app env a default build of the project sees: the config table [file]'s build reads ([ConfigTable.of]),
     * else, as [AppEnv.of] orders it: a key a config file that counts sets, or may set where one of its settings can't
     * be read. Past either, what the app's `.app` file declares, read from a class root of the libraries and the SDK
     * outside the project's content, as the `.beam` fallback is. The project's own apps are built from the sources being
     * expanded, so their `.app` files aren't read.
     * Mix loads [compiling], the app whose compile [file] is part of, only after it, so only config sets its keys, and
     * sets `:logger, :compile_time_application` to it around the compile, over what config sets. A
     * read made expanding [file], a config file that counts or one a config [read] evaluates, is configured: Mix loads the
     * config before the dependencies' `.app` files. So is one made while a config file's expansion runs above [file]'s
     * ([inProgress]), which holds only while it runs. [stamps] gain what each answer read, and [transient] what holds
     * only for this run: in dumb mode nothing can be read, and no answer is known. Where an app has several
     * `.app` copies, [asker] chooses among them as it does among a module's `.beam`s ([Module.loads]); it moves no other
     * answer.
     */
    private fun appEnv(
        inputs: Inputs,
        stamps: Stamps,
        file: VirtualFile?,
        asker: PsiFile,
        buildRead: () -> BuildRead?,
        read: ConfigRead?,
        inProgress: Map<VirtualFile, Map<String, Answer>>,
        compiling: String?,
        transient: (Transient) -> Unit,
    ): AppEnv {
        val level = inputs.level
        val configFiles = ArrayList<VirtualFile>()
        val trackedMixExs by lazy { trackMixExs(stamps) }
        // Which files are config files: a `mix.exs` names its config directory.
        val scope by lazy {
            trackedMixExs

            ConfigFiles.scope(project)
        }
        val config by lazy {
            scope.also { scope ->
                configFiles += FilenameIndex.getAllFilesByExt(project, "exs", scope)
                configFiles.forEach(stamps::source)
            }
        }
        val declarations = HashMap<String, AppDeclaration>()
        // Read once for every app this expansion asks about.
        val depsFolders by lazy {
            val contentRoots = project.validContentRoots()
            contentRoots.firstOrNull()?.let { Umbrellas.holdersOf(project, it, contentRoots).keys }.orEmpty()
        }

        // Whether this file is expanded within a config file's expansion.
        fun configRunning(): Boolean {
            val running = inProgress.keys.filter(scope::contains)
            if (running.isNotEmpty()) transient(Transient(running.associateWith { emptyMap() }, false))

            return running.isNotEmpty()
        }

        val declaration = { app: String ->
            if (app == compiling) {
                AppDeclaration.Absent
            } else {
                declarations.getOrPut(app) { appFile(app, level, asker, stamps) { trackedMixExs; mayHave(app, depsFolders) } }
            }
        }
        val env = AppEnv.of(
            { app, key -> (key as? OtpErlangAtom)?.let { ConfigSettings.of(project, app, it.atomValue(), config).isNotEmpty() } == true },
            { app -> ConfigSettings.unread(project, app, config) },
            declaration,
        )
        return object : AppEnv {
            override fun of(app: String, key: OtpErlangObject): AppEnvValue {
                beforeTheTable()?.let { return AppEnvValue.Configured(it) }

                return when {
                    compiling != null && app == "logger" && (key as? OtpErlangAtom)?.atomValue() == "compile_time_application" ->
                        AppEnvValue.Declared(OtpErlangAtom(compiling))
                    else -> table()?.let { table ->
                        AppEnv.of(table.of(app, key)) { AppEnv.declared(declaration(app), key) }
                    } ?: env.of(app, key).also {
                        // Whether a config file's call sets or writes a key rests on the module its expansion names, so on
                        // what that expansion read.
                        configFiles.forEach { file -> files[file]?.stamps?.takeIf { it.isCurrent() }?.let(stamps::addAll) }
                    }
                }
            }

            override fun values(): List<OtpErlangObject> =
                beforeTheTable()?.let { listOf(it) } ?: table()?.values() ?: env.values()

            /** What any key may hold where the table isn't asked, `null` where it is. */
            private fun beforeTheTable(): UnknownValue? =
                when {
                    DumbService.isDumb(project) -> {
                        transient(Transient.DUMB)
                        ANY_STRUCT
                    }
                    // What the read itself wrote, its run knows.
                    read != null -> Unknown
                    file != null && scope.contains(file) || configRunning() -> ANY_STRUCT
                    else -> null
                }

            /** The config's table, where it answers. */
            private fun table() = buildRead()?.table?.finished()
        }
    }

    /**
     * The config table [file]'s build reads under [env], from the config path of the project that builds it
     * ([BuildTarget.mixExs]), `null` where no project is known to build it.
     */
    @TestOnly
    @RequiresReadLock
    fun configTable(file: VirtualFile, inputs: Inputs, env: String): ConfigTable? =
        buildTarget(file, null, Stamps())?.mixExs?.let { buildRead(it, env, BuildTarget.HOST, inputs, Stamps()) {} }?.table

    /**
     * The config files the `:dev`, `:test` and `:prod` reads of each content `mix.exs` import, its config file included.
     * A file only a unit a read declined may have imported isn't among them.
     */
    @RequiresReadLock
    fun reachedConfigFiles(inputs: Inputs): Set<VirtualFile> = reached(inputs) { evaluated(it, Stamps()) {} }!!

    /** What a config read under [name] gives: the [files] it reached, in the order it read them, and [of] a key. */
    class ConfigEnvironment(val name: String, private val table: ConfigTable, val files: List<VirtualFile>) {
        /** [app]'s [key], [AppEnvValue.Configured] where the read didn't finish. */
        fun of(app: String, key: OtpErlangObject): AppEnvValue? {
            val answers = table.finished() ?: return AppEnvValue.Configured(ANY_STRUCT)

            return answers.of(app, key)
        }
    }

    /**
     * The environments [config] is read in: `:dev`, `:test` and `:prod`, then the project's own, by name: each `<env>.exs`
     * beside the config file, but for the files a start runs, that the read under `<env>` reaches, where every other read
     * finishes without reaching it.
     */
    @RequiresReadLock
    fun environments(config: ConfigFiles.ConfigFile, inputs: Inputs): List<ConfigEnvironment> {
        val mixExs = config.mixExs
        val read = { env: String ->
            val build = buildRead(mixExs, config.written, env, BuildTarget.HOST, inputs, Stamps()) { evaluated(it, Stamps()) {} }
            val table = build!!.table

            table to ConfigEnvironment(env, table, table.files.asReversed().mapNotNull(mixExs.fileSystem::findFileByPath))
        }
        val reached = REACHED_ENVS.map(read)
        val environments = reached.map { it.second }
        if (reached.any { (table, _) -> table.finished() == null }) return environments

        val imported = environments.flatMapTo(HashSet()) { it.files }
        val candidates = config.file.parent.children
            .filter {
                !it.isDirectory && ConfigFiles.isConfig(it.name) && !ConfigFiles.runsAtStart(it.name) &&
                    it != config.file && it !in imported && it.nameWithoutExtension !in REACHED_ENVS
            }
            .sortedBy { it.nameWithoutExtension }
            .map { it to read(it.nameWithoutExtension) }

        return environments + candidates
            .filter { (file, own) ->
                file in own.second.files &&
                    candidates.all { (_, other) -> other === own || other.first.finished() != null && file !in other.second.files }
            }
            .map { it.second.second }
    }

    /** [reachedConfigFiles] where each table it reads is held, else `null`; this evaluates nothing. */
    @RequiresReadLock
    fun reachedConfigFilesHeld(inputs: Inputs): Set<VirtualFile>? = reached(inputs) { null }

    /** [reachedConfigFiles], each table not held read by [missed], or `null` where [missed] gives `null`. */
    private fun reached(inputs: Inputs, missed: (ReadSource) -> BuildRead?): Set<VirtualFile>? =
        ConfigFiles.configPaths(project).flatMapTo(HashSet()) { (mixExs, configPath) ->
            REACHED_ENVS
                .flatMap { env ->
                    (buildRead(mixExs, configPath, env, BuildTarget.HOST, inputs, Stamps(), missed) ?: return null).table.files
                }
                .mapNotNull(mixExs.fileSystem::findFileByPath)
        }

    /** The config read the build of the project at [mixExs] makes under [env], from its `config_path:`. */
    private fun buildRead(
        mixExs: VirtualFile,
        env: String,
        target: String,
        inputs: Inputs,
        stamps: Stamps,
        transient: (Transient) -> Unit,
    ): BuildRead? {
        stamps.source(mixExs)

        return when (val configPath = read(mixExs)?.let(ProjectKeywords::configPath)) {
            is Reading.Written -> buildRead(mixExs, configPath.value, env, target, inputs, stamps) { evaluated(it, stamps, transient) }
            null, Reading.Absent, Reading.Unknown, is Reading.Ambiguous -> BuildRead(ConfigTable.UNFOUND)
        }
    }

    /** The config read [written], a `config_path:` of [mixExs], gives under [env], a table not held read by [missed]. */
    private fun buildRead(
        mixExs: VirtualFile,
        written: String,
        env: String,
        target: String,
        inputs: Inputs,
        stamps: Stamps,
        missed: (ReadSource) -> BuildRead?,
    ): BuildRead? {
        val path = ConfigFiles.configFilePath(mixExs, written)
        // Where it is missing, empty for the default path, as `Mix.Tasks.Loadconfig` then reads none, and else unknown, as it
        // raises. That reads how `mix.exs` wrote the path, so it isn't held by the path.
        val configFile = stamps.find(mixExs.fileSystem, path)?.takeUnless { it.isDirectory }
            ?: return BuildRead(if (ProjectKeywords.isDefault(written)) ConfigTable.EMPTY else ConfigTable.UNKNOWN)
        val source = ReadSource(TableKey(path, mixExs.parent.path, env, target, inputs), configFile)

        tables[source.key]?.takeIf { it.stamps.isCurrent() }?.let { held ->
            stamps.addAll(held.stamps)

            return BuildRead(held.table, source)
        }

        return missed(source)
    }

    /**
     * The read at [source], evaluated: held in [tables] where nothing it read holds only for this run, with the clauses
     * of the modules its follows loaded in [clauseCache] beside it.
     */
    private fun evaluated(source: ReadSource, stamps: Stamps, transient: (Transient) -> Unit): BuildRead {
        val key = source.key
        val held = Stamps()
        val transients = ArrayList<Transient>()
        val read = ConfigRead(key.env, key.target, key.directory)
        val table = evaluateConfig(source.configFile, read, key.inputs, held) { transients += it }
        val merged = Transient.merged(transients)
        val clauses = read.followedClauses()

        stamps.addAll(held)
        if (merged.isNone) {
            tables.values.removeIf { !it.stamps.isCurrent() }
            tables[key] = HeldTable(table, held)
            if (table.followed.isNotEmpty()) {
                val reads = (clauseCache[source.configFile] as? Clauses.Read)?.reads.orEmpty().filterValues { it.stamps.isCurrent() }
                clauseCache[source.configFile] = Clauses.Read(reads + (key to Clauses.ReadModules(held, clauses)))
            }
        } else {
            transient(merged)
        }

        return BuildRead(table, source, clauses)
    }

    /**
     * The clauses of [module], which [read]'s follows loaded: the read's own where it was just evaluated, else its
     * [Clauses.Read] entry. Where that was evicted, the read's table is dropped and the read evaluated again.
     */
    private fun readClauses(read: BuildRead, module: String, stamps: Stamps, transient: (Transient) -> Unit): ModuleClauses? {
        read.clauses?.let { return it[module] }
        val source = read.source ?: return null

        (clauseCache[source.configFile] as? Clauses.Read)?.reads?.get(source.key)
            ?.takeIf { it.stamps.isCurrent() }
            ?.let { return it.modules[module] }
        tables.remove(source.key)

        return evaluated(source, stamps, transient).clauses?.get(module)
    }

    /** [configFile] read as `Config.Reader.read_imports!/2` reads it. */
    private fun evaluateConfig(
        configFile: VirtualFile,
        read: ConfigRead,
        inputs: Inputs,
        stamps: Stamps,
        transient: (Transient) -> Unit,
    ): ConfigTable {
        // The file created or deleted moves the table.
        stamps.track(names.path(configFile.path))
        val psi = read(configFile) ?: return ConfigTable.UNREAD
        read.imports.add(runPath(configFile, inputs.os, OS.CURRENT) ?: configFile.path)
        val computed = compute(psi, inputs, emptyMap(), Memo(), config = read)
        stamps.addAll(computed.loaded.stamps)
        transient(computed.transient)

        val top = computed.expansion.top

        if (top.raised) return read.raised()
        if (top.stopWithoutRaise) read.unitDeclined()

        return read.table(inputs.level)
    }

    private val tables = ConcurrentHashMap<TableKey, HeldTable>()

    private data class TableKey(val configPath: String, val directory: String, val env: String, val target: String, val inputs: Inputs)

    /** A config table with the stamps of every file, existence check and import its read made. */
    private class HeldTable(val table: ConfigTable, val stamps: Stamps)

    /** Where a build's config read evaluates: the table's [key] in [tables], and the root [configFile]. */
    private class ReadSource(val key: TableKey, val configFile: VirtualFile)

    /**
     * What a build's config read left: its [table], and where it evaluated a file, the [source] it read; [clauses], the
     * clauses of the modules its follows loaded, where it was evaluated for this ask.
     */
    private class BuildRead(val table: ConfigTable, val source: ReadSource? = null, val clauses: Map<String, ModuleClauses>? = null)

    /**
     * The `parser_options` the [compilingOf] `mix.exs` of [file] gives its compile: the term its
     * `elixirc_options` write, where that is a literal; [Reading.Absent] where they write none or there is no `mix.exs`.
     * Mix gives those options only to the files it compiles: an `.exs` runs with the leg's, or from 1.14 a test with
     * `test_elixirc_options`, so it is [Reading.Absent] only where `mix.exs` is known to leave that out.
     */
    private fun parserOptionsOf(file: VirtualFile, script: Boolean, inputs: Inputs, stamps: Stamps): Reading<OtpErlangObject> {
        // A `mix.exs` created or deleted above the file moves which project compiles it.
        stamps.track(names.above(file.path))
        val mixExs = compilingOf(file, stamps) ?: return Reading.Absent
        val psi = read(mixExs) ?: return Reading.Unknown

        if (script) {
            return when (ProjectKeywords.keyword(psi, "test_elixirc_options", Reading.Absent) { Reading.Unknown }) {
                Reading.Absent -> Reading.Absent
                Reading.Unknown, is Reading.Written, is Reading.Ambiguous -> Reading.Unknown
            }
        }

        val lowering by lazy(LazyThreadSafetyMode.NONE) { Lowering.of(psi, inputs.level) }

        return ProjectKeywords.elixircOption(psi, "parser_options") { written ->
            literalTerm(lowering.lower(written))?.let { Reading.Written(it) } ?: Reading.Unknown
        }
    }

    /**
     * What the config read of [build], the build [file] is in, left, for a file outside a read. An unknown env or project
     * has no read.
     */
    private fun readOf(file: VirtualFile?, build: BuildTarget?, inputs: Inputs, stamps: Stamps, transient: (Transient) -> Unit): BuildRead? {
        file ?: return null
        val env = build?.configEnv ?: return null

        return build.mixExs?.let { buildRead(it, env, build.target, inputs, stamps, transient) }
    }

    /**
     * Which copy of a module the index holds, where it [chose][chosen] [choice], as [RunFiles.copyOf] gives it. A dumb
     * index may hold any, so it counts as several.
     */
    private fun indexCopy(choice: Choice): Boolean? =
        when (choice) {
            is Choice.One -> choice.copy is Copy.Compiled
            is Choice.Several, Choice.Unknown -> false
            Choice.None -> null
        }

    /**
     * The project's files [from]'s run reaches by path, through [from]'s file system, with [stamps] gaining each read,
     * and [fileReaders] the code that read each file's bytes, and [took] how partial what another run left is ([InPart]);
     * where it is [reading] config, it runs no file of the build.
     */
    private fun runFiles(
        from: VirtualFile?,
        inputs: Inputs,
        within: Map<VirtualFile, Map<String, Answer>>,
        memo: Memo,
        stamps: Stamps,
        reading: Boolean,
        script: Boolean,
        buildRead: () -> BuildRead?,
        fileReaders: MutableMap<VirtualFile, MutableList<FileReader>>,
        took: (InPart) -> Unit,
        transient: (Transient) -> Unit,
    ): RunFiles {
        // A path means what it does on the SDK's machine, which this file system is only where `runPath` says.
        val pathFileSystem = from?.takeIf { runPath(it, inputs.os, OS.CURRENT) != null }?.fileSystem
        // The file whose index `Code`'s follows ask which copy of a module it holds.
        val asker by lazy(LazyThreadSafetyMode.NONE) { from?.let(::read) }
        // The files whose follows an ensure reached, in the run or any it followed.
        val reachedFiles = HashSet<VirtualFile>()
        // Which copy the asker's index holds of each module the run or any it followed asked about, chosen once.
        val choices = HashMap<String, Choice>()
        fun choiceOf(module: String): Choice? = asker?.let { choices.getOrPut(module) { chosen(it, module, stamps, transient) } }
        val parserOptions by lazy(LazyThreadSafetyMode.NONE) {
            from?.takeUnless { reading }?.let { parserOptionsOf(it, script, inputs, stamps) } ?: Reading.Absent
        }

        // Off Windows a `\` is a byte of a name, which the IDE's file system reads as a separator, so a path holding one
        // can't be looked up there.
        fun fileSystemOf(path: String): VirtualFileSystem? =
            pathFileSystem?.takeUnless { inputs.os != OS.Windows && '\\' in path }

        return object : RunFiles {
            override fun entry(path: String): FileEntry? {
                val fileSystem = fileSystemOf(path) ?: return null
                val file = stamps.find(fileSystem, path) ?: return FileEntry.Missing

                val link = file.`is`(VFileProperty.SYMLINK)
                val canonical = if (link || file.isDirectory) file.canonicalPath else null

                return when {
                    link && canonical == null -> FileEntry.Dangling
                    file.isDirectory -> FileEntry.Directory(canonical ?: path)
                    else -> FileEntry.File
                }
            }

            // The saved file, as Elixir's compile reads it: a keystroke doesn't move it.
            override fun read(path: String, reader: FileReader?): ByteArray? {
                val file = stamps.find(fileSystemOf(path), path) ?: return null
                stamps.onDisk(file)
                reader?.let { fileReaders.getOrPut(file, ::ArrayList) += it }
                reserveBits(0, file.length * 8)

                // A file the IDE hasn't read is read from disk, where it may have grown since the VFS last saw its length.
                return contents(file)?.also { reserveBits(0, it.size * 8L) }
            }

            // A name created or deleted in the directory, or the directory itself, moves the listing.
            override fun listing(path: String): DirectoryListing? {
                val fileSystem = fileSystemOf(path) ?: return null
                stamps.track(names.listing(path))
                val directory = fileSystem.findFileByPath(path)?.takeIf { it.isDirectory } ?: return DirectoryListing.NotADirectory

                return DirectoryListing.Names(directory.children.map { DirectoryListing.Entry(it.name, it.isDirectory) })
            }

            override fun imported(path: String, read: ConfigRead): FileExpansion? {
                val target = stamps.find(fileSystemOf(path), path)?.takeUnless { it in within } ?: return null
                val psi = read(target) ?: return null
                val child = compute(psi, inputs, within, memo, config = read)
                stamps.addAll(child.loaded.stamps)
                transient(child.transient)

                return child.expansion
            }

            override fun followed(path: String): FollowedFile? {
                val target = stamps.find(fileSystemOf(path), path)?.takeUnless { it.isDirectory } ?: return null
                val psi = read(target) ?: return null
                stamps.source(target)

                return FollowedFile(Lowering.lower(psi, inputs.level), target)
            }

            override fun parsed(text: String, line: Int, column: Int, indentation: Int): Parsed =
                RunFiles.parse(project, inputs.level, text, line, column, indentation)

            override fun requiredByRead(path: String): Boolean = buildRead()?.table?.required?.contains(path) == true

            override fun readRanUnfollowed(): Boolean = buildRead()?.table?.declined == true

            override fun parserOptions(): Reading<OtpErlangObject> = parserOptions

            override fun copyOf(module: String): Boolean? = choiceOf(module)?.let(::indexCopy)

            override fun loadedWith(module: String, reaching: () -> Unit): List<FollowedLoad> {
                if (reading) return emptyList()
                val copy = (choiceOf(module) as? Choice.One)?.copy as? Copy.Source ?: return emptyList()
                // A file still running has followed only part of what it will, and asking it again wouldn't end.
                if (copy.virtualFile in within) return emptyList()
                // The file compiled once, so what its follows loaded comes once, not over what the run loaded since.
                if (copy.virtualFile in reachedFiles) return emptyList()
                val run = sourceClauses(copy, inputs, within, memo)

                stamps.addAll(run.loaded.stamps)
                transient(run.transient)
                took(run.loaded.inPart)
                if (run.loaded.followed.isNotEmpty()) reaching()
                reachedFiles += copy.virtualFile

                return run.loaded.followed.map { FollowedLoad(it, run.modules[it.name]) }
            }
        }
    }

    /**
     * The build [file] is compiled in, `null` where it isn't known: a file a config [read] evaluates is built as the read
     * is; a project file in [defaultBuildEnv], by the project [MixExs.compiling] names; a dependency's in the one `_build`
     * env holding it, by the deps project whose `_build` that is.
     */
    private fun buildTarget(file: VirtualFile?, read: ConfigRead?, stamps: Stamps): BuildTarget? {
        read?.let { return BuildTarget(it.env, it.env, it.target, script = true) }
        file ?: return null
        // A `deps`, `_build` or `mix.exs` created or deleted moves the build.
        stamps.track(names.above(file.path))
        buildEnvFolder(file)?.let { env ->
            val builder = compilingOf(file, stamps)
            val script = isScript(file, builder)

            return BuildTarget(
                env.name,
                null,
                script = script,
                app = MixExs.builtApp(file, env).takeUnless { script },
                mixExs = builder,
            )
        }
        val dependency = MixExs.dependencyOf(project, file, stamps::source)
        // An edit of a `mix.exs` that decides which project compiles it moves whether it is a script, and its app.
        val compiling = MixExs.compiling(file, project, stamps::source) { dependency }
        val script = isScript(file, compiling)
        if (dependency != null) {
            // Mix builds it as its app, which a written `path:` need not name its folder for.
            val projectFolder = MixExs.builtFolder(file, dependency)
            val isUmbrellaApp = {
                // The umbrella whose app the project folder is, at the checkout or between it and the project folder, as a
                // `subdir:` gives, is read from the `mix.exs` files that walk reads.
                MixExs.walked(project, listOf(projectFolder)).forEach(stamps::source)
                val umbrella = Umbrellas.umbrellasWalked(project, projectFolder).firstOrNull()
                umbrella != null && VfsUtilCore.isAncestor(dependency.folder, umbrella, false)
            }
            val name = Dep.builtAppOf(dependency.folder, projectFolder, isUmbrellaApp, { declaredAppOf(dependency, projectFolder, stamps) }) {
                stamps.source(it)
                MixExs.app(it, project)
            }
            val built = dependency.depsProjects.flatMap { depsProject ->
                val build = Umbrellas.buildPathOf(project, depsProject)
                // An env, or the dependency in one, created or deleted moves the build.
                stamps.track(names.listing(build))
                file.fileSystem.findFileByPath(build)?.children.orEmpty().mapNotNull { env ->
                    stamps.track(names.path("${env.path}/lib/$name"))
                    env.takeIf { it.findFileByRelativePath("lib/$name") != null }?.let { depsProject to it.name }
                }
            }
            val env = built.map { it.second }.distinct().singleOrNull()
            val builder = built.map { it.first }.distinct().singleOrNull()?.takeIf { env != null }

            return BuildTarget(env, null, script = script, app = name.takeUnless { script }, mixExs = builder?.findChild(MIX_EXS))
        }
        val fileIndex = ProjectFileIndex.getInstance(project)
        if (!fileIndex.isInContent(file)) return BuildTarget(null, null, script = script)
        // Marking a folder as test sources moves the build.
        stamps.track(ProjectRootManager.getInstance(project))
        val env = defaultBuildEnv(project, file)

        return BuildTarget(env, env, script = script, app = compiling?.takeUnless { script }?.let { MixExs.app(it, project) }, mixExs = compiling)
    }

    /**
     * Whether [file] is a script rather than a file the build compiles: one [mixExs], the `mix.exs` that builds it
     * ([compilingOf]), doesn't compile ([CompiledFiles]), or, where that isn't known, an `.exs`, as Mix compiles
     * `.ex` files under the folders it names.
     */
    private fun isScript(file: VirtualFile, mixExs: VirtualFile?): Boolean =
        when (mixExs?.let { CompiledFiles.of(file, it, project) }) {
            CompiledFiles.Compilation.COMPILED -> false
            CompiledFiles.Compilation.NOT_COMPILED -> true
            CompiledFiles.Compilation.UNKNOWN, null -> file.extension == "exs"
        }

    /**
     * Whether nothing is registered under [atom] while an app's `mix compile` compiles [asker]: [atom] names a module of
     * the project or of a dependency, none of whose copies is the SDK's.
     */
    private fun unregistered(asker: PsiFile, atom: String, stamps: Stamps, transient: (Transient) -> Unit): Boolean {
        if (DumbService.isDumb(project)) {
            transient(Transient.DUMB)
            return false
        }
        val held = heldCopies(asker, atom)
        stamps.addAll(held.stamps)
        val loaded = held.loaded.ifEmpty { return false }
        val inSdk = Module.inSdk(asker) ?: return false

        return loaded.all { it?.let(inSdk) == false }
    }

    /**
     * The app the projects keeping [dependency]'s deps declare for the `path:` dep at [projectFolder], where one does: the
     * sync's reading, [Resolution.declaredPathApps], over the `mix.exs` files that resolution reaches, each of which moves
     * the answer. Mix builds that dep under the name it is declared by.
     */
    private fun declaredAppOf(dependency: Umbrellas.Dependency, projectFolder: VirtualFile, stamps: Stamps): String? {
        val roots = dependency.depsProjects.flatMap { Umbrellas.projectFoldersOf(project, it) }
        if (roots.isEmpty()) return null
        val resolution = Resolution.resolutionUnderReadLock(PsiManager.getInstance(project), *roots.toTypedArray())
        resolution.rootVirtualFileToDepSet.keys.forEach { packageFile(it)?.let { found -> stamps.source(found.virtualFile) } }

        return resolution.declaredPathApps[Umbrellas.folderKey(projectFolder.path)]
    }

    /**
     * Whether [file], a compiled file on the code path, is a dependency's build output rather than the project's own. A
     * file in the project's content is its own build output: Mix removes an app's stale `.beam` files before compiling
     * it, and adds its consolidated protocols only once it has compiled.
     */
    private fun isDependencyOutput(file: VirtualFile): Boolean {
        val index = ProjectFileIndex.getInstance(project)

        return index.isInLibraryClasses(file) && !index.isInContent(file)
    }

    /**
     * What the project declares of [app]. Its `.app` file as read from those of its copies on the code path that [asker]
     * loads ([Module.loads]), as a build in any of their envs sees it. [AppDeclaration.Absent] where no `.app` of that name
     * is at any class root and the project can't have the app otherwise ([mayHave]). Else [AppDeclaration.Unknown], also
     * where a copy can't be read or names another app, or two differ in env, as `=:=` tells on [level]'s VM or by a
     * zero's sign, which the VM keeps where `=:=` can't tell it.
     */
    private fun appFile(
        app: String,
        level: ElixirLanguageLevel,
        asker: PsiFile,
        stamps: Stamps,
        mayHaveApp: () -> Boolean,
    ): AppDeclaration {
        stamps.track(names.appFiles)
        stamps.track(ProjectRootManager.getInstance(project))
        val besideEntriesRoots = FacetModels.getInstance(project).besideEntries()
            .flatMap { it.rootProvider.getFiles(OrderRootType.CLASSES).asList() }
        val anywhere = (OrderEnumerator.orderEntries(project).classes().roots.asList() + besideEntriesRoots)
            .mapNotNull { it.findChild("$app.app") }
            .distinct()

        if (anywhere.isEmpty()) return if (mayHaveApp()) AppDeclaration.Unknown else AppDeclaration.Absent

        val onPath = anywhere.filter(::isDependencyOutput)
        val copies = (Module.loads(asker, onPath)?.let(onPath::filter) ?: onPath)
            .map { file ->
                stamps.onDisk(file)

                try {
                    AppFile.read(VfsUtilCore.loadText(file), level)
                } catch (_: IOException) {
                    null
                } ?: return AppDeclaration.Unknown
            }

        return copies.firstOrNull()
            ?.takeIf { first -> copies.all { it.name == app && sameEnv(it.env, first.env, level) } }
            ?.let(AppDeclaration::Read)
            ?: AppDeclaration.Unknown
    }

    /**
     * Whether the project may have [app] though no `.app` of it is on the code path: an [app] folder in one of
     * [depsFolders], the folders holding the deps of the content roots ([Umbrellas.holdersOf]), a library Mix sync
     * made for it, or a content `mix.exs` that may name it ([ConfigFiles.mayHave]).
     */
    private fun mayHave(app: String, depsFolders: Collection<VirtualFile>): Boolean =
        depsFolders.any { it.findChild(app)?.isDirectory == true } ||
            hasMixLibrary(app) ||
            ConfigFiles.mayHave(project, app)

    /** Whether a library of Mix's kind named for [app] ([scopedDepLibraryName]) is among the project's order entries. */
    private fun hasMixLibrary(app: String): Boolean {
        var found = false

        OrderEnumerator.orderEntries(project).forEachLibrary { library ->
            found = (library as? LibraryEx)?.kind == MixLibraryKind &&
                library.name?.let { name -> name == scopedLibraryNameToken(name)?.let { scopedDepLibraryName(it, app) } } == true

            !found
        }

        return found
    }

    /** The content `mix.exs` files name the apps and dependencies the answers about the project's apps rest on. */
    private fun trackMixExs(stamps: Stamps) {
        stamps.track(names.exsFiles)
        FilenameIndex.getVirtualFilesByName(MIX_EXS, GlobalSearchScope.projectScope(project)).forEach(stamps::source)
    }

    private fun sameEnv(left: Map<OtpErlangObject, OtpErlangObject>, right: Map<OtpErlangObject, OtpErlangObject>, level: ElixirLanguageLevel) =
        left.keys == right.keys &&
            left.all { (key, value) ->
                try {
                    val other = right.getValue(key)

                    equal(value, other, true, level) && !differInSign(value, other)
                } catch (_: Declined) {
                    false
                }
            }

    /** The directory Elixir compiled [file] in: its [compilingOf] project's. */
    private fun compileDirectory(file: VirtualFile, stamps: Stamps): String? = compilingOf(file, stamps)?.parent?.path

    /** The [MixExs.compiling] `mix.exs` of [file]. Each `mix.exs` read for it moves the answer. */
    private fun compilingOf(file: VirtualFile, stamps: Stamps): VirtualFile? = MixExs.compiling(file, project, stamps::source)

    /**
     * A [Copy] as held: its file, whether it is a `.beam`, and for a `.beam`, the source its library or SDK attaches
     * ([Module.Loadable.sourceOf]).
     */
    private class HeldCopy(val virtualFile: VirtualFile, val compiled: Boolean, val source: VirtualFile? = null)

    /**
     * A name's copies as held: the [chosen], as [Resolver.preferred] orders them, and the [fallback], the `.beam`s of the
     * libraries and the SDK outside the project's content not among them, and the file of every loadable copy,
     * [loaded], `null` for one no module file holds, with the [stamps] they hold while.
     */
    private class HeldCopies(val chosen: List<HeldCopy>, val fallback: List<HeldCopy>, val loaded: List<VirtualFile?>, val stamps: Stamps)

    /** Where Elixir loads a module from. */
    internal sealed interface Copy {
        val virtualFile: VirtualFile

        /** @property source the source its library or SDK attaches, as [Located.Compiled.source] */
        data class Compiled(override val virtualFile: VirtualFile, val source: VirtualFile?) : Copy
        data class Source(val file: ElixirFile, override val virtualFile: VirtualFile) : Copy
    }

    private data class Answer(val exports: ModuleExports, val struct: ModuleStruct)

    /** @property inPart whether the run that gave [answer] gave one in part ([Loaded.inPart]) or, another file's, is still going */
    private class Looked(val answer: Answer, val stamps: Stamps, val transient: Transient, val inPart: InPart)

    /** A module's clauses as [clauses] read them, with what they were read from. */
    private class ReadClauses(val clauses: ModuleClauses?, val stamps: Stamps, val transient: Transient, val inPart: InPart)

    /**
     * A source file's modules as its expansion compiled them.
     *
     * @property uncompiled the answer for a module the index names in the file, or whose nearest parent name the file
     *   defines, that its expansion didn't compile: unreadable where the run stopped short of one Elixir may have
     *   compiled, and `null` where the file leaves the name no module, so it answers as it would without the file
     * @property unfollowedRan the file's [FileExpansion.unfollowedRan]: where it is true, the run may have created a
     *   module under a name no `defmodule` in the file names
     * @property followed the modules the file's follows loaded, which a module that ensures one of its own is compiled
     *   then sees, with their clauses in [clauseCache]
     * @property read each file the run read through `file:read_file` while a module's body ran
     * @property compiled those of [read] that code which read them compiles ([FileReader.compiles])
     */
    private class Loaded(
        val inputs: Inputs,
        val modules: Map<String, Answer>,
        val uncompiled: Answer?,
        val unfollowedRan: Boolean,
        val stamps: Stamps,
        val followed: List<FollowedModule>,
        val read: Set<VirtualFile>,
        val compiled: Set<VirtualFile>,
        val inPart: InPart,
    ) {
        fun isCurrent(inputs: Inputs): Boolean = inputs == this.inputs && stamps.isCurrent()

        /**
         * The file's answer for [atom], found [by]: the module it compiled under the name; where it didn't, `null` for a
         * name its own file asks about, else [uncompiled], unknown for a name found by its parent where [unfollowedRan],
         * and `null` where it leaves the name no module. Code the expander doesn't follow is taken not to create a module
         * a `defmodule` names.
         */
        fun answer(atom: String, by: FoundBy): Answer? =
            modules[atom] ?: if (by == FoundBy.OWN_RUN) null else uncompiled ?: UNREADABLE.takeIf { by == FoundBy.PARENT && unfollowedRan }

        /** Whether this value can stand in a run below [inProgress]: it read none of those files as loaded. */
        fun holdsWhile(inProgress: Map<VirtualFile, Map<String, Answer>>): Boolean = inProgress.keys.none(stamps::reads)
    }

    /**
     * @property results each module [expansion] loaded, as its last definition in the file
     * @property indexed [expansion]'s indexes, where its run recorded them
     */
    private class Held(
        val loaded: Loaded,
        val expansion: FileExpansion,
        val results: Map<String, ExpansionResult>,
        val transient: Transient,
        val indexed: Indexed?,
    ) {
        /** Whether the file may write a module that its run never compiled. */
        val mayHaveLeftModules: Boolean get() = expansion.endsRun || loaded.uncompiled != null

        /** What [lastCompleteOf] found of each module in this expansion's text. */
        val found = ConcurrentHashMap<String, Found>()
    }

    /** The module [of] a last complete run as a file writes it now, `null` where it doesn't write it once. */
    private class Found(val of: Kept, val result: ExpansionResult?)

    /** The text of [file] as a run compiled it. */
    private class CompiledText(file: ElixirFile) {
        val virtualFile: VirtualFile = file.virtualFile
        private val project = file.project
        private val text = file.text

        /** Softly, for the file's other modules. */
        @Volatile
        private var parsed = SoftReference<ElixirFile>(null)

        val file: ElixirFile
            get() = parsed.get() ?: parse().also { parsed = SoftReference(it) }

        private fun parse() =
            PsiFileFactory.getInstance(project).createFileFromText(virtualFile.name, ElixirLanguage, text, false, false) as ElixirFile
    }

    /** A module's last complete run, [result] in the expansion of [text] that [loaded] stamps. */
    private class Kept(text: CompiledText, result: ExpansionResult, private val loaded: Loaded) {
        /** Read once a run has ended: most runs are followed by another complete one. */
        val run: LastComplete? by lazy(LazyThreadSafetyMode.PUBLICATION) { LastComplete.of(text.file, text.virtualFile, result) }

        /** Whether what the run read is unchanged but for [file], the one that writes the module. */
        fun isCurrent(inputs: Inputs, file: VirtualFile): Boolean = inputs == loaded.inputs && loaded.stamps.isCurrentBut(file)
    }

    /**
     * The values one outermost call computed that read files in progress above them, by file. A value holds for
     * another run below the same call where it read none of that run's files in progress as loaded, and each module it
     * read from one has the answer it read.
     */
    private class Memo {
        private val held = HashMap<VirtualFile, MutableList<SourceRun>>()

        fun of(virtualFile: VirtualFile, inProgress: Map<VirtualFile, Map<String, Answer>>): SourceRun? =
            held[virtualFile]?.firstOrNull { it.loaded.holdsWhile(inProgress) && it.transient.holdsWhile(inProgress) }

        fun add(virtualFile: VirtualFile, value: SourceRun) {
            held.getOrPut(virtualFile, ::ArrayList) += value
        }
    }

    /**
     * What an answer read that holds only for the run that read it, so a value that read any is not stored.
     *
     * @property reentered the files in progress above the run, which it read as compiling, each with the answer it
     *   read for each module, `null` where that file had loaded none under the name
     * @property dumb whether it asked for a copy while the index couldn't be read
     */
    private data class Transient(val reentered: Map<VirtualFile, Map<String, Answer?>>, val dumb: Boolean) {
        val isNone: Boolean get() = reentered.isEmpty() && !dumb

        /** Whether each module this read from a file in progress still has, below [inProgress], the answer it read. */
        fun holdsWhile(inProgress: Map<VirtualFile, Map<String, Answer>>): Boolean =
            reentered.all { (file, answers) ->
                file in inProgress && answers.all { (atom, answer) -> runningAnswer(inProgress, file, atom) == answer }
            }

        /** As the run of [virtualFile] leaves it: that file reads itself as compiling for its own run only. */
        fun leaving(virtualFile: VirtualFile?): Transient = copy(reentered = reentered - setOfNotNull(virtualFile))

        companion object {
            val NONE = Transient(emptyMap(), false)

            /** [transients] as one, a later answer for a module replacing an earlier. */
            fun merged(transients: List<Transient>): Transient {
                val all = HashMap<VirtualFile, Map<String, Answer?>>()

                for ((reentered) in transients) {
                    ProgressManager.checkCanceled()

                    reentered.forEach { (file, answers) -> all.merge(file, answers) { mine, theirs -> mine + theirs } }
                }

                return Transient(all, transients.any(Transient::dumb))
            }

            val DUMB = Transient(emptyMap(), true)
        }
    }

    /** A `.beam`'s answer, read at [stamp]. */
    private class Read(val stamp: Long, val answer: Answer)

    /** A file's clauses, as [clauseCache] holds them. */
    private sealed interface Clauses {
        fun weight(): Long

        /**
         * A `.beam`'s, read at [stamp] and [level]; `null` where it holds none.
         *
         * @property ranges each definition's clauses' ranges in the mirror, by the kind each stores, name and arity, once
         *   [placed] has walked it. Unweighed: one range per clause beside the clause's nodes.
         */
        class Compiled(val stamp: Long, val level: ElixirLanguageLevel, val clauses: ModuleClauses?) : Clauses {
            @Volatile
            var ranges: Map<MacroNameArity, List<TextRange>>? = null

            override fun weight(): Long = clauses?.weight() ?: 0
        }

        /** Each module's of a source file, as the expansion that [loaded] stamps compiled them. */
        class Source(val loaded: Loaded, val modules: Map<String, ModuleClauses>) : Clauses {
            override fun weight(): Long = modules.values.sumOf(ModuleClauses::weight)
        }

        /**
         * Each module's that the follows of the config reads of one root config file loaded, by the key each read is held
         * under in [tables].
         */
        class Read(val reads: Map<TableKey, ReadModules>) : Clauses {
            override fun weight(): Long = reads.values.sumOf { read -> read.modules.values.sumOf(ModuleClauses::weight) }
        }

        /** The clauses of the modules one read's follows loaded, as the read that [stamps] stamp loaded them. */
        class ReadModules(val stamps: Stamps, val modules: Map<String, ModuleClauses>)
    }

    /** Values by file, which let go of deleted files' when a value is stored after `VFS_STRUCTURE_MODIFICATIONS` moves. */
    private class ByFile<V : Any>(private val values: ConcurrentMap<VirtualFile, V> = ConcurrentHashMap()) {
        @Volatile
        private var pruned = -1L

        operator fun get(file: VirtualFile): V? = values[file]

        operator fun set(file: VirtualFile, value: V) {
            prune()
            values[file] = value
        }

        fun getOrPut(file: VirtualFile, value: () -> V): V {
            prune()

            return values.computeIfAbsent(file) { value() }
        }

        private fun prune() {
            val count = VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount

            if (count != pruned) {
                pruned = count
                values.keys.removeIf { !it.isValid }
            }
        }
    }

    /**
     * What an answer read, each with the count it had when read, so a later read can tell whether any moved. Each kind it
     * reads moves [heldAnswers]: a kind added here is added there.
     */
    private inner class Stamps {
        private val read = LinkedHashMap<Any, Stamp>()

        fun track(tracker: ModificationTracker) {
            read.getOrPut(tracker) { Stamp(tracker::getModificationCount) }
        }

        /**
         * The view provider's stamp, not the PsiFile's: a PsiFile created again after its tree was collected restarts
         * its own stamp at 0.
         */
        fun source(virtualFile: VirtualFile) {
            read.getOrPut(virtualFile) {
                Stamp {
                    if (virtualFile.isValid) {
                        PsiManager.getInstance(project).findViewProvider(virtualFile)?.modificationStamp ?: -1
                    } else {
                        -1
                    }
                }
            }
        }

        /** A file with no virtual file, as completion's copy of the file being edited is: its own stamp. */
        fun own(file: PsiFile) {
            read.getOrPut(file) { Stamp(file::getModificationStamp) }
        }

        fun copy(copy: Copy) {
            when (copy) {
                is Copy.Compiled -> onDisk(copy.virtualFile)
                is Copy.Source -> source(copy.virtualFile)
            }
        }

        /**
         * A file read from disk, not through its PSI, so that a keystroke keeps it: it moves when the file goes, moves or
         * changes. Keyed apart from [source], so that [reads] doesn't see it.
         */
        fun onDisk(virtualFile: VirtualFile) {
            val key = OnDisk(virtualFile)
            if (key in read) return
            track(names.path(virtualFile.path))
            read[key] = Stamp { if (virtualFile.isValid) virtualFile.modificationStamp else -1L }
        }

        /** The file at [path] in [fileSystem], held on [path], so that a file created or deleted there moves the answer. */
        fun find(fileSystem: VirtualFileSystem?, path: String): VirtualFile? {
            track(names.path(path))

            return fileSystem?.findFileByPath(path)
        }

        fun addAll(stamps: Stamps) {
            stamps.read.forEach { (key, stamp) -> read.putIfAbsent(key, stamp) }
        }

        fun isCurrent(): Boolean = read.values.all(Stamp::isCurrent)

        /** [isCurrent], whatever [source] [virtualFile] now is. */
        fun isCurrentBut(virtualFile: VirtualFile): Boolean = read.all { (key, stamp) -> key == virtualFile || stamp.isCurrent() }

        fun reads(virtualFile: VirtualFile): Boolean = virtualFile in read
    }

    private data class OnDisk(val virtualFile: VirtualFile)

    private class Stamp(private val count: () -> Long) {
        private val at = count()

        fun isCurrent(): Boolean = count() == at
    }

    companion object {
        fun getInstance(project: Project): ProjectModules = project.service()

        /** The file [file] is, or for a copy, as completion makes of the file being edited, the file it was made from. */
        fun fileOf(file: PsiFile): VirtualFile? = file.originalFile.virtualFile

        /**
         * The file [file]'s code was written in, which places the files, config and directories its run reads: [fileOf]
         * it, as completion's copy is written in the file it copies, but unknown for a `.beam`'s decompiled mirror, which
         * Elixir compiled where its source was.
         */
        fun writtenIn(file: PsiFile): VirtualFile? = if (file.isDecompiled()) null else fileOf(file)

        /**
         * The path Elixir compiles [file] at, where its SDK runs as [sdk] and the IDE as [host]: the file's own path where
         * it is on a local file system and the two are the same OS, else `null`. A drive letter is lowercased, as
         * Elixir's `Path.expand/1` has it on Windows.
         */
        fun runPath(file: VirtualFile?, sdk: OS, host: OS): String? =
            file?.takeIf { it.isInLocalFileSystem && sdk == host }?.path?.let { Filename.lowercaseDrive(it, sdk) }

        /** Each module [expansion] compiled, a nested module after those around it. */
        fun results(expansion: FileExpansion): Sequence<ExpansionResult> =
            generateSequence(expansion.modules) { results -> results.flatMap { it.nested }.ifEmpty { null } }.flatten()

        /** [atom]'s module as [expansion] held it where its run [ended][ExpansionResult.Ended.endsRun]; `null` where none did. */
        private fun ended(expansion: FileExpansion, atom: String): ExpansionResult? =
            results(expansion).lastOrNull { it.module == atom && it.ended.endsRun }

        /** The bytes the clause cache may hold strongly, apart from the answers' own bound. */
        private const val CLAUSE_BOUND = 64L shl 20

        private val REACHED_ENVS = listOf("dev", "test", "prod")

        private val ABSENT = Answer(ModuleExports.Absent, ModuleStruct.Absent)
        private val UNREADABLE = Answer(ModuleExports.Unreadable, ModuleStruct.Unreadable)

        /**
         * [atom]'s answer from [file], whose expansion is in progress: loaded once its `defmodule` has finished, and
         * `null` while the file has loaded no module under the name.
         */
        private fun runningAnswer(
            inProgress: Map<VirtualFile, Map<String, Answer>>,
            file: VirtualFile,
            atom: String,
        ): Answer? = inProgress.getValue(file)[atom]

        /**
         * [runningAnswer], read for [asker]'s run: it holds for that run alone ([transient]), and, unless the file is
         * [asker]'s, whose run marks itself, is an answer in part.
         */
        private fun readRunning(
            asker: PsiFile,
            inProgress: Map<VirtualFile, Map<String, Answer>>,
            file: VirtualFile,
            atom: String,
            inPart: InPart,
            transient: (Transient) -> Unit,
        ): Answer? {
            val running = runningAnswer(inProgress, file, atom)

            transient(Transient(mapOf(file to mapOf(atom to running)), false))
            if (file != fileOf(asker)) inPart.answered()

            return running
        }
    }
}

/** This table, or `null` where the read stopped and the values it holds can't be relied on. */
private fun ConfigTable.finished(): ConfigTable? = takeIf { it.unknown || !it.declined }

/** [file]'s bytes, or `null` where it can't be read. */
private fun contents(file: VirtualFile): ByteArray? =
    try {
        file.contentsToByteArray()
    } catch (_: IOException) {
        null
    }

/**
 * The term [node] quotes, where it is a literal, which quotes as itself; `null` where it holds code. An alias holds code
 * here: nothing expands it, so it is its `__aliases__` node, not the atom Mix's evaluation gives.
 */
internal fun literalTerm(node: ElixirAst): OtpErlangObject? = node.takeIf(::isQuotedLiteral)?.toOtp()

private fun isQuotedLiteral(node: ElixirAst): Boolean =
    !node.hasMetadata() &&
        when (node) {
            is ElixirAst.Tuple -> node.elements.all(::isQuotedLiteral)
            is ElixirAst.ListNode -> node.elements.all(::isQuotedLiteral)
            else -> true
        }
