package org.elixir_lang.sdk.wsl

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Records the thread and the lock of each check of a path before it is read. */
internal class RecordedReads : WslCompatService by MockWslCompatService() {
    data class Read(val onEdt: Boolean, val underReadLock: Boolean)

    private val reads = CopyOnWriteArrayList<Pair<String, Read>>()

    override fun isReachable(path: String): Boolean {
        val application = ApplicationManager.getApplication()
        val systemIndependentPath = FileUtil.toSystemIndependentName(path)
        reads += systemIndependentPath to Read(application.isDispatchThread, application.holdsReadLock())

        return true
    }

    // The interface's own check, on this object: the delegate's would not record.
    override fun exists(file: File): Boolean = super.exists(file)

    /** The distinct threads and locks [path] itself was checked on since the last [clear]. */
    fun of(path: String): Set<Read> =
        FileUtil.toSystemIndependentName(path).let { read -> reads.filter { it.first == read }.mapTo(mutableSetOf()) { it.second } }

    fun clear() = reads.clear()

    fun install(disposable: Disposable): RecordedReads = also {
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, it, disposable)
    }

    companion object {
        /** Off the EDT, with no read lock held. */
        val IN_THE_BACKGROUND = setOf(Read(onEdt = false, underReadLock = false))
    }
}
