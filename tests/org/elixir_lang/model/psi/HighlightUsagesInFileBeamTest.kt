package org.elixir_lang.model.psi

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.impl.EditorTracker
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.ApplicationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.libraries.Library
import com.intellij.openapi.roots.libraries.LibraryTable
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.awaitQuietCommonPool
import org.elixir_lang.junit.hold
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit

/** Highlight Usages in File at a type declared in a `.beam` marks only the uses in the editor it runs in. */
class HighlightUsagesInFileBeamTest : BeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
    }

    fun testARemoteBeamTypeMarksOnlyTheCallersUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")

        assertEquals(listOf("queue", "queue"), myFixture.highlightUsagesInFileByAction())
    }

    fun testInTheDecompiledBeamItMarksTheDeclarationAndItsUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@type queue")

        assertEquals(listOf("queue", "queue", "queue", "queue"), myFixture.highlightUsagesInFileByAction())
    }

    fun testAHighlightingJobQueuedBeforeTearDownFinishesWhileTheLibraryIsThere() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@type queue")
        val beam = myFixture.file.virtualFile
        val release = holdCommonPool()
        var queued = false
        var libraryRemoved = false
        project.messageBus.connect(myFixture.testRootDisposable).subscribe(
            DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC,
            object : DaemonCodeAnalyzer.DaemonListener {
                override fun daemonStarting(fileEditors: Collection<FileEditor>) {
                    queued = true
                }
            },
        )
        LibraryTablesRegistrar.getInstance().getLibraryTable(project).addListener(
            object : LibraryTable.Listener {
                override fun afterLibraryRemoved(library: Library) {
                    libraryRemoved = true
                    if (release.count > 0) thisLogger().warn("The library went while the highlighting job was held")
                }
            },
            myFixture.testRootDisposable,
        )
        project.messageBus.connect(myFixture.testRootDisposable).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                    if (file != beam) return
                    if (libraryRemoved) {
                        // Unless read first, reanimating the view provider checks cancellation and ends the job before it asks.
                        PsiManager.getInstance(source.project).findFile(file)
                        release.countDown()
                        // So that what the job logs is charged to this test.
                        awaitQuietCommonPool()
                    } else {
                        // Only a tear-down that waits, pumping the EDT, releases the job before removing the library.
                        ApplicationManager.getApplication().invokeLater { release.countDown() }
                    }
                }
            },
        )

        // Before 2026.2 a test's daemon highlights only the editors listed here, and a headless IDE lists none.
        val editorTracker = EditorTracker.getInstance(project)
        editorTracker.setActiveEditorsInTests(listOf(myFixture.editor))
        Disposer.register(myFixture.testRootDisposable) { editorTracker.setActiveEditorsInTests(emptyList()) }
        myFixture.highlightUsagesInFileByAction()
        PlatformTestUtil.waitWithEventsDispatching("no highlighting job was queued", { queued }, HANG_LIMIT.inWholeSeconds.toInt())
    }

    /** Occupies every common-pool worker until the returned latch is counted down. */
    private fun holdCommonPool(): CountDownLatch {
        val release = CountDownLatch(1)
        Disposer.register(myFixture.testRootDisposable) { release.countDown() }
        val workers = ForkJoinPool.commonPool().parallelism
        val held = CountDownLatch(workers)
        repeat(workers) {
            ForkJoinPool.commonPool().execute {
                held.countDown()
                release.hold()
            }
        }
        assertTrue("The common pool's workers are busy", held.await(HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS))

        return release
    }

    fun testAHighlightingUpdatePendingAtTearDownQueuesNoJobOnceTheLibraryHasGone() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@type queue")
        dispatchEventsAfterTheRootsChange()

        assertEquals(listOf("queue", "queue", "queue", "queue"), myFixture.highlightUsagesInFileByAction())
    }

    /** Dispatches EDT events after the write action that first changes the roots, as a restore's index wait can. */
    private fun dispatchEventsAfterTheRootsChange() {
        var rootsChanged = false
        var dispatched = false
        project.messageBus.connect(myFixture.testRootDisposable).subscribe(
            ModuleRootListener.TOPIC,
            object : ModuleRootListener {
                override fun rootsChanged(event: ModuleRootEvent) {
                    rootsChanged = true
                }
            },
        )
        ApplicationManager.getApplication().addApplicationListener(
            object : ApplicationListener {
                override fun afterWriteActionFinished(action: Any) {
                    if (!rootsChanged || dispatched) return
                    dispatched = true
                    // The first dispatch caches the file without its library, and the second queues the job.
                    repeat(2) {
                        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                        awaitQuietCommonPool()
                    }
                }
            },
            myFixture.testRootDisposable,
        )
    }

    fun testFindUsagesOnATypeVariableInTheDecompiledBeamFindsItsUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@opaque queue(item")

        val usages = myFixture.singleTargetPsiUsagesAtCaretInScope(project, myFixture.platformFindUsagesScope())

        assertEquals(
            listOf("queue.beam:8:item", "queue.beam:8:item", "queue.beam:8:item (declaration)"),
            usages.map { describeUsage(it) }.sorted()
        )
    }
}

/** Highlight Usages in File in a decompiled `.beam` whose documentation examples call the function at the caret. */
class HighlightUsagesInDecompiledDocumentationTest : BeamLibraryTestCase() {
    override val ebinDirectory: File
        get() = File("testData/org/elixir_lang/beam/decompiler/Docs").absoluteFile

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        disableExpander(myFixture.testRootDisposable)
    }

    fun testACallInADocumentationExampleIsMarkedWhereItIsWritten() {
        openBeamAndMoveCaretTo("Elixir.Kernel.beam", "def max")

        assertEquals(listOf("max", "max", "max", "max"), myFixture.highlightUsagesInFileByAction())
    }
}
