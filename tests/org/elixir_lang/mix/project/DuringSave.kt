// Internal and test-only: nothing public runs code inside a save.
@file:Suppress("JetBrainsInternalApiUsage")

package org.elixir_lang.mix.project

import com.intellij.configurationStore.SaveSession
import com.intellij.configurationStore.SaveSessionProducer
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.ComponentManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.StateStorage
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.future.await
import org.jdom.Element
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

/**
 * Holds a save of a project still while a test acts in the middle of it: the platform writes the module files first, then
 * each project-level setting's storage, and this setting's storage is the test's own.
 */
@Service(Service.Level.PROJECT)
@State(name = "DuringSave", storages = [Storage("during_save.xml", storageClass = DuringSave.ActingStorage::class)])
internal class DuringSave : PersistentStateComponent<Element> {
    private class Waiting(val moduleFile: Path, val act: () -> Unit) {
        val done = CompletableFuture<Unit>()
    }

    private val waiting = AtomicReference<Waiting?>()

    /** Runs [act] in the next save that writes [moduleFile], once every module file is on disk; done once it has run. */
    fun act(moduleFile: Path, act: () -> Unit): CompletableFuture<Unit> = Waiting(moduleFile, act).also(waiting::set).done

    override fun getState(): Element = Element("state")

    override fun loadState(state: Element) = Unit

    private fun saveSession(): SaveSession? {
        val waiting = waiting.get() ?: return null
        val before = stamp(waiting.moduleFile)
        return object : SaveSession {
            override suspend fun save(events: MutableList<VFileEvent>?) {
                if (stamp(waiting.moduleFile) == before || !this@DuringSave.waiting.compareAndSet(waiting, null)) return
                // On a thread of its own, as what a user or a file watcher does during a save is.
                CompletableFuture.runAsync(waiting.act, AppExecutorUtil.getAppExecutorService())
                    .handle { _, failure -> if (failure == null) waiting.done.complete(Unit) else waiting.done.completeExceptionally(failure) }
                    .await()
            }
        }
    }

    private fun stamp(file: Path): Any? = if (Files.exists(file)) Files.size(file) to Files.getLastModifiedTime(file) else null

    /** Keeps nothing. The platform makes it, by this constructor. */
    @Suppress("unused", "UNUSED_PARAMETER")
    class ActingStorage(collapsedPath: String, componentManager: ComponentManager?, storageManager: Any?) : StateStorage {
        override fun <T : Any> getState(
            component: Any?, componentName: String, pluginId: PluginId, stateClass: Class<T>, mergeInto: T?, reload: Boolean,
        ): T? = null

        override fun createSaveSessionProducer(): SaveSessionProducer = object : SaveSessionProducer {
            private var saved: DuringSave? = null

            override fun setState(component: Any?, componentName: String, pluginId: PluginId, state: Any?) {
                saved = component as? DuringSave
            }

            override fun createSaveSession(): SaveSession? = saved?.saveSession()
        }

        override suspend fun analyzeExternalChangesAndUpdateIfNeeded(componentNames: MutableSet<in String>) = Unit
    }

    companion object {
        /** Runs [act] in the first save that writes [moduleFile] of the next project opened before [disposable] goes. */
        fun ofNextOpened(disposable: Disposable, moduleFile: Path, act: (Project) -> Unit): CompletableFuture<Unit> {
            val done = CompletableFuture<Unit>()
            val connection = ApplicationManager.getApplication().messageBus.connect(disposable)
            connection.subscribe(ProjectManager.TOPIC, object : ProjectManagerListener {
                @Suppress("OVERRIDE_DEPRECATION", "removal") // A startup activity can run after the opener's save.
                override fun projectOpened(project: Project) {
                    connection.disconnect()
                    project.service<DuringSave>().act(moduleFile) { act(project) }
                        .whenComplete { _, failure -> if (failure == null) done.complete(Unit) else done.completeExceptionally(failure) }
                }
            })
            return done
        }
    }
}
