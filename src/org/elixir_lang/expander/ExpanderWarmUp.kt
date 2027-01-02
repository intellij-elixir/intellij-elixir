package org.elixir_lang.expander

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.expanderAnswersChanged
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.util.ElixirProjectDisposable
import org.jetbrains.annotations.TestOnly
import org.jetbrains.concurrency.CancellablePromise
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Answers an ask from what [ProjectModules] holds, and where it holds nothing yet, expands it in the background, so the
 * ask after it finds it: a warm-up that finds more has what references resolved dropped and the editors analysed again.
 * In unit-test mode the expansion runs first, unless inside [asynchronous] or where [ExpanderThreads.mayExpand] is
 * false. What an open file asked for runs ahead of what only closed ones did.
 */
@Service(Service.Level.PROJECT)
internal class ExpanderWarmUp(private val project: Project) {
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Elixir expander warm-up", 1)

    /** The last warm-up started. */
    @get:TestOnly
    @Volatile
    var pending: CancellablePromise<*>? = null
        private set

    /** Each warm-up and re-read not done yet, in the order asked for. It guards what follows, and each [Queued]. */
    private val queue = LinkedHashSet<Queued>()

    /** The warm-up queued or running for each key. */
    private val warming = HashMap<Any, Queued>()

    /** The re-read that waits, which one asked for meanwhile joins. */
    private var reread: Queued? = null

    /** Done once [queue] is empty. */
    private var drained = CompletableFuture.completedFuture(Unit)

    /** Whether a [declined] re-read waits on the EDT. */
    private val declinedQueued = AtomicBoolean()

    @Volatile
    private var asynchronous = false

    private val holder: ProjectModules get() = ProjectModules.getInstance(project)

    /**
     * [atom] as [ProjectModules.locateHeld] locates it for [asker], or `null` where it isn't held yet. [askedIn] is the
     * file the name is written in ([askedIn]), as [asker] may be the one that compiles it.
     */
    @RequiresReadLock
    fun locateHeld(asker: PsiFile, atom: String, inputs: ProjectModules.Inputs, askedIn: VirtualFile?): ProjectModules.Located? =
        heldOrWarm(Triple(atom, asker, inputs), askedIn, { holder.locateHeld(asker, atom, inputs) }) {
            if (asker.isValid) holder.warm(asker, atom, inputs)
        }

    /**
     * [template]'s owner as [ProjectModules.ownerHeld] answers it, or `null` where it isn't held yet. The warm-up finds
     * or confirms it ([ProjectModules.warmOwner]), and then warms the router the owner names, so one wait covers both.
     */
    @RequiresReadLock
    fun ownerHeld(template: PsiFile): ProjectModules.TemplateOwner? {
        val missing = { held: ProjectModules.HeldOwner -> if (held.owner == null) 2 else if (held.isConfirmed) 0 else 1 }

        return heldOrWarm(template, askedIn(template), { holder.ownerHeld(template, ::inputsOf) }, missing) {
            if (!template.isValid) return@heldOrWarm
            val owner = holder.warmOwner(template, ::inputsOf) as? ProjectModules.TemplateOwner.Module ?: return@heldOrWarm
            owner.routes.router?.let { holder.warm(template, it, owner.inputs) }
        }.owner
    }

    private fun inputsOf(file: ElixirFile): ProjectModules.Inputs? =
        (SdkInputs.getInstance(project).inputsFor(file) as? SdkInputs.Answer.Ready)?.inputs

    /**
     * [several]'s copies of [atom] as [ProjectModules.locateEachHeld] locates them for [asker], `null` for one not held
     * yet; [askedIn] as [locateHeld] has it.
     */
    @RequiresReadLock
    fun locateEachHeld(
        asker: PsiFile,
        several: ProjectModules.Located.Several,
        atom: String,
        inputs: ProjectModules.Inputs,
        askedIn: VirtualFile?,
    ): List<ProjectModules.Located?> =
        heldOrWarm(Triple(several.copies, asker, inputs), askedIn, { holder.locateEachHeld(asker, several, atom, inputs) }, { it.count { located -> located == null } }) {
            if (asker.isValid) holder.warmEach(asker, several, atom, inputs)
        }

    /**
     * [file]'s index as [ProjectModules.indexedHeld] gives it, or `null` where it isn't held yet; [askedIn] as [locateHeld]
     * has it.
     */
    @RequiresReadLock
    fun indexedHeld(
        file: ElixirFile,
        inputs: ProjectModules.Inputs,
        askedIn: VirtualFile? = ProjectModules.fileOf(file),
    ): ProjectModules.Indexed? =
        heldOrWarm(file to inputs, askedIn, { holder.indexedHeld(file, inputs) }) {
            if (file.isValid) holder.indexed(file, inputs)
        }

    /** [file]'s index: computed where [ExpanderThreads.mayExpand] holds, else as [indexedHeld] gives it. */
    @RequiresReadLock
    fun indexed(file: ElixirFile, inputs: ProjectModules.Inputs): ProjectModules.Indexed? =
        if (ExpanderThreads.mayExpand()) holder.indexed(file, inputs) else indexedHeld(file, inputs)

    /**
     * The config files [ProjectModules.reachedConfigFiles] gives for [inputs] where [ExpanderThreads.mayExpand] holds, else
     * as [reachedConfigFilesHeld] gives them.
     */
    @RequiresReadLock
    fun reachedConfigFiles(inputs: ProjectModules.Inputs): Set<VirtualFile>? =
        if (ExpanderThreads.mayExpand()) holder.reachedConfigFiles(inputs) else reachedConfigFilesHeld(inputs)

    /** The config files [ProjectModules.reachedConfigFilesHeld] gives for [inputs], or `null` where a table isn't held yet. */
    @RequiresReadLock
    private fun reachedConfigFilesHeld(inputs: ProjectModules.Inputs): Set<VirtualFile>? =
        heldOrWarm(inputs, askedIn = null, { holder.reachedConfigFilesHeld(inputs) }) { holder.reachedConfigFiles(inputs) }

    /**
     * One re-read, once the gesture on the EDT that asked has ended, for an answer the expander gave none of because this
     * thread may not expand; it warms nothing.
     */
    fun declined() {
        if (!declinedQueued.compareAndSet(false, true)) return

        ApplicationManager.getApplication().invokeLater({
            declinedQueued.set(false)
            reread { it.asked(null) }
        }, project.disposed)
    }

    /**
     * [clause]'s `.beam`'s mirror where it is built already, else `null`; the warm-up builds it, and places [clause] in it
     * where the `.beam` is still as [clause] read it.
     */
    @RequiresReadLock
    fun builtMirror(clause: CompiledClause): ElixirFile? =
        heldOrWarm(clause.beam, askedIn = null, { holder.builtMirror(clause.beam) }) { warmMirror(clause) }

    private fun warmMirror(clause: CompiledClause) {
        holder.mirror(clause.beam)
        holder.placed(clause)
    }

    /**
     * What [NameIndex.quoted] gives for [module] in [source], the source attached for [sought]'s `.beam`: computed where
     * [ExpanderThreads.mayExpand] holds, else `null` where it isn't held yet. The warm-up builds the mirror as well where
     * [source] doesn't write [sought], so that one wait covers both.
     */
    @RequiresReadLock
    fun quoted(source: ElixirFile, module: String, sought: SoughtHead): NameIndex<QuotedHead>? =
        if (ExpanderThreads.mayExpand()) NameIndex.quoted(source, module)
        else heldOrWarm(sought, askedIn = null, { NameIndex.quotedHeld(source, module) }) {
            if (source.isValid && sought.writtenIn(NameIndex.quoted(source, module)) == null) warmMirror(sought.clause)
        }

    /**
     * [held]'s answer, and where it is [missing] any part, [warm] started unless one for [key] is queued or running
     * already, restarted after a write as any non-blocking read is. A [key] naming an asker turns away only that
     * asker's asks, so a warm-up whose asker is gone before it runs leaves no other asker unwarmed. An ask turned away
     * adds [askedIn], the file it is for or `null` for none, to those the warm-up is for.
     */
    private fun <T> heldOrWarm(
        key: Any,
        askedIn: VirtualFile?,
        held: () -> T,
        missing: (T) -> Int = { if (it == null) 1 else 0 },
        warm: () -> Unit,
    ): T {
        val answer = held()
        val missed = missing(answer)
        if (missed == 0) return answer

        if (ApplicationManager.getApplication().isUnitTestMode && !asynchronous && ExpanderThreads.mayExpand()) {
            warm()

            return held()
        }

        val queued = synchronized(queue) {
            warming[key]?.let {
                it.asked(askedIn)

                return answer
            }
            enqueued().also {
                it.asked(askedIn)
                warming[key] = it
            }
        }
        val heard = holder.heard(warm)

        pending = ReadAction.nonBlocking(Callable {
            heard()
            if (missing(held()) < missed) reread { it.askedAs(queued) }
        })
            .inSmartMode(project)
            .expireWith(ElixirProjectDisposable.getInstance(project))
            .submit(queued)
            .onProcessed {
                synchronized(queue) { warming.remove(key) }
                done(queued)
            }

        return answer
    }

    /** One re-read, however many warm-ups found more before it runs, for whom each [asks] it. */
    private fun reread(asks: (Queued) -> Unit) {
        val queued = synchronized(queue) {
            reread?.let {
                asks(it)

                return
            }
            enqueued().also {
                asks(it)
                reread = it
            }
        }

        queued.execute {
            synchronized(queue) { reread = null }
            try {
                expanderAnswersChanged(project, "the expander warmed what an ask found missing")
            } finally {
                done(queued)
            }
        }
    }

    /**
     * A warm-up or a re-read, and the files that asked for it. As the warm-up's [Executor] it has the warm-up wait here
     * each time the platform hands it over, which it does again where a write stopped it, so it keeps its place.
     */
    private inner class Queued : Executor {
        /** `null` among them for an ask that names no file. */
        private val askers = HashSet<VirtualFile?>()

        /** What the thread is to run; `null` until it is handed over, and once the thread takes it. */
        var task: Runnable? = null

        fun asked(file: VirtualFile?) {
            synchronized(queue) { askers += file }
        }

        fun askedAs(other: Queued) {
            synchronized(queue) { askers += other.askers }
        }

        override fun execute(task: Runnable) {
            synchronized(queue) { this.task = task }
            executor.execute(::runNext)
        }

        /** Whether it goes ahead of what only closed files asked for. */
        fun isAhead(): Boolean {
            val files = synchronized(queue) { askers.toList() }

            return files.any { it == null || FileEditorManager.getInstance(project).isFileOpen(it) }
        }
    }

    private fun enqueued(): Queued = Queued().also {
        if (queue.isEmpty()) drained = CompletableFuture()
        queue += it
    }

    private fun done(queued: Queued) {
        synchronized(queue) {
            queue -= queued
            if (queue.isEmpty()) drained.complete(Unit)
        }
    }

    /** Runs the first that waits of those [Queued.isAhead], else the first, as they are once the thread is free. */
    private fun runNext() {
        if (project.isDisposed) return
        val waiting = synchronized(queue) { queue.filter { it.task != null } }
        val next = waiting.firstOrNull { it.isAhead() } ?: waiting.firstOrNull() ?: return

        synchronized(queue) { next.task.also { next.task = null } }?.run()
    }

    /** Done once no warm-up or re-read waits or runs. */
    @TestOnly
    fun drained(): Future<*> = synchronized(queue) { drained }

    /** Runs [block] with the warm-ups' thread kept from what waits, until it returns. */
    @TestOnly
    fun <T> busy(block: () -> T): T {
        val taken = CountDownLatch(1)
        val free = CountDownLatch(1)
        executor.execute {
            taken.countDown()
            free.await()
        }
        taken.await()

        return try {
            block()
        } finally {
            free.countDown()
        }
    }

    /** Runs [block] with each warm-up it starts left to the background, as outside unit-test mode. */
    @TestOnly
    fun <T> asynchronous(block: () -> T): T {
        asynchronous = true

        return try {
            block()
        } finally {
            asynchronous = false
        }
    }

    companion object {
        fun getInstance(project: Project): ExpanderWarmUp = project.service()

        /** The file an ask for what [element] names is made in: past an injection, and for completion's copy, its original. */
        @RequiresReadLock
        fun askedIn(element: PsiElement): VirtualFile? =
            ProjectModules.fileOf(InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element))
    }
}
