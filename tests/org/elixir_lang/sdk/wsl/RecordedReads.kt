package org.elixir_lang.sdk.wsl

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Records the thread and the lock of each check of a path before it is read, which it can hold until released. */
internal class RecordedReads : WslCompatService by MockWslCompatService() {
    data class Read(val onEdt: Boolean, val underReadLock: Boolean)

    private val reads = CopyOnWriteArrayList<Pair<String, Read>>()

    /** Every hold made. Only the last takes new checks; one before it can still be holding the checks it took. */
    private val holds = CopyOnWriteArrayList<Held>()

    override fun isReachable(path: String): Boolean {
        val application = ApplicationManager.getApplication()
        val systemIndependentPath = FileUtil.toSystemIndependentName(path)
        reads += systemIndependentPath to Read(application.isDispatchThread, application.holdsReadLock())
        holds.lastOrNull()?.takeIf { it.path == systemIndependentPath && !application.isDispatchThread }?.arrive()

        return true
    }

    // The interface's own check, on this object: the delegate's would not record.
    override fun exists(file: File): Boolean = super.exists(file)

    /** The distinct threads and locks [path] itself was checked on since the last [clear]. */
    fun of(path: String): Set<Read> =
        FileUtil.toSystemIndependentName(path).let { read -> reads.filter { it.first == read }.mapTo(mutableSetOf()) { it.second } }

    fun clear() = reads.clear()

    /** Holds the next [count] checks of [path] off the EDT until [Held.release]. */
    fun hold(path: String, count: Int = 1): Held = Held(FileUtil.toSystemIndependentName(path), count).also(holds::add)

    fun install(disposable: Disposable): RecordedReads = also {
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, it, disposable)
        Disposer.register(disposable) { holds.forEach(Held::release) }
    }

    class Held(val path: String, private val count: Int) {
        private val arrivals = AtomicInteger()
        private val released = CountDownLatch(1)

        /** How many checks it holds. */
        val arrived: Int get() = arrivals.get().coerceAtMost(count)

        /** Whether every check it is to hold has arrived. */
        val isReached: Boolean get() = arrived == count

        fun arrive() {
            if (arrivals.getAndIncrement() >= count) return
            check(released.await(60, TimeUnit.SECONDS)) { "the read of $path was never released" }
        }

        fun release() = released.countDown()
    }

    companion object {
        /** Off the EDT, with no read lock held. */
        val IN_THE_BACKGROUND = setOf(Read(onEdt = false, underReadLock = false))
    }
}
