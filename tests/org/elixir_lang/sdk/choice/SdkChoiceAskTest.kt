package org.elixir_lang.sdk.choice

import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.HeldJpsLoad
import org.elixir_lang.sdk.condition.beforeTheFirstScan
import org.elixir_lang.sdk.condition.rescan
import java.awt.Component
import javax.swing.JPanel

/** When the chooser opens, and what it is given. */
class SdkChoiceAskTest : HeavyTestCase() {
    private data class Opened(
        val modules: List<Module>,
        val parent: Component?,
        val focus: Module?,
        val pinsFirst: Boolean,
        val umbrellaRoots: Map<String, String>,
    )

    private val opened = mutableListOf<Opened>()
    private val choice = SdkChoice { _, modules, parent, focus, pinsFirst, umbrellaRoots ->
        opened += Opened(modules, parent, focus, pinsFirst, umbrellaRoots)
        null
    }

    private val shownParent = object : JPanel() {
        override fun isShowing(): Boolean = true
    }

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
    }

    private fun HeldJpsLoad.releaseAndScan() {
        release()
        rescan()
    }

    private fun awaitOpened() = SdkFixtures.waitUntil("the chooser opens") { opened.isNotEmpty() }

    private fun remove(module: Module) = ModuleManager.getInstance(project).disposeModule(module)

    fun testTheDialogIsGivenTheUmbrellasTheScanHolds() {
        val hub = elixirModule("hub")
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(elixirModule("alpha")))
        elixirModule("other")
        rescan()

        choice.ask(project, listOf(hub), shownParent, focus = hub, pinsFirst = true)

        assertEquals(listOf(Opened(listOf(hub), shownParent, hub, pinsFirst = true, mapOf("alpha" to "hub"))), opened)
    }

    fun testTheChooserOpensOnceTheFirstScanAnswers() {
        val hub = elixirModule("hub")
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(elixirModule("alpha")))
        val jps = beforeTheFirstScan()

        choice.ask(project, listOf(hub), shownParent, focus = hub, pinsFirst = true)

        dispatchForAWhile()
        assertEmpty(opened)
        jps.releaseAndScan()
        awaitOpened()
        assertEquals(listOf(Opened(listOf(hub), shownParent, hub, pinsFirst = true, mapOf("alpha" to "hub"))), opened)
    }

    fun testAProjectOfOneModuleOpensWithNoScan() {
        val hub = elixirModule("hub")
        beforeTheFirstScan()

        choice.ask(project, listOf(hub))

        assertEquals(listOf(listOf(hub)), opened.map { it.modules })
    }

    fun testASecondAskReplacesTheOneWaiting() {
        val (hub, alpha) = listOf("hub", "alpha").map(::elixirModule)
        val jps = beforeTheFirstScan()

        choice.ask(project, listOf(hub))
        choice.ask(project, listOf(alpha))
        jps.releaseAndScan()

        awaitOpened()
        dispatchForAWhile()
        assertEquals(listOf(listOf(alpha)), opened.map { it.modules })
    }

    fun testAnAskThatOpensAtOnceCancelsTheOneWaiting() {
        val (hub, alpha) = listOf("hub", "alpha").map(::elixirModule)
        val jps = beforeTheFirstScan()
        choice.ask(project, listOf(hub), pinsFirst = true)
        remove(alpha)

        choice.ask(project, listOf(hub))

        jps.releaseAndScan()
        dispatchForAWhile()
        assertEquals(listOf(false), opened.map { it.pinsFirst })
    }

    fun testAModuleGoneWhileTheAskWaitsHasNoRow() {
        val (hub, alpha) = listOf("hub", "alpha").map(::elixirModule)
        val jps = beforeTheFirstScan()
        choice.ask(project, listOf(hub, alpha), focus = alpha)

        remove(alpha)
        jps.releaseAndScan()

        awaitOpened()
        assertEquals(listOf(Opened(listOf(hub), null, null, pinsFirst = false, emptyMap())), opened)
    }

    fun testAnAskWhoseModulesAreAllGoneOpensNothing() {
        val hub = elixirModule("hub")
        elixirModule("alpha")
        val jps = beforeTheFirstScan()
        choice.ask(project, listOf(hub), focus = hub)

        remove(hub)
        jps.releaseAndScan()

        dispatchForAWhile()
        assertEmpty(opened)
    }

    fun testACancelledWaitOpensNothing() {
        val (hub) = listOf("hub", "alpha").map(::elixirModule)
        val jps = beforeTheFirstScan()
        choice.ask(project, listOf(hub))

        checkNotNull(project.service<SdkChoiceWait>().job).cancel()
        jps.releaseAndScan()

        dispatchForAWhile()
        assertEmpty(opened)
    }

    fun testAParentNoLongerShowingIsReplacedByNone() {
        val (hub) = listOf("hub", "alpha").map(::elixirModule)
        val jps = beforeTheFirstScan()
        var showing = true
        val parent = object : JPanel() {
            override fun isShowing(): Boolean = showing
        }
        choice.ask(project, listOf(hub), parent)

        showing = false
        jps.releaseAndScan()

        awaitOpened()
        assertEquals(listOf(null), opened.map { it.parent })
    }
}
