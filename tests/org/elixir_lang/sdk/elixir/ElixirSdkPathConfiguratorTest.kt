package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.RecordedCommits
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.codePaths
import org.elixir_lang.sdk.SdkFixtures.codePathsUnder
import org.elixir_lang.sdk.erlang.PairingRepairs
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResolver
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.RecordedReads.Read
import java.util.concurrent.Callable

class ElixirSdkPathConfiguratorTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var reads: RecordedReads

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        reads = RecordedReads().install(testRootDisposable)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    fun testASynchronousConfigureReadsOffTheEdt() {
        val (erlang, elixir) = paired("Configured")
        reads.clear()

        ElixirSdkPathConfigurator.configure(elixir)

        assertEquals(RecordedReads.IN_THE_BACKGROUND, reads.of(elixir.homePath!!))
        assertEquals(codePaths(erlang), codePathsUnder(elixir, erlang.homePath!!))
    }

    fun testInAWriteActionThePathsAreSetWithNoProgressDialog() {
        val (erlang, elixir) = paired("Configured in a write action")
        reads.clear()

        WriteAction.run<Throwable> { ElixirSdkPathConfigurator.configure(elixir) }

        assertEquals("read with no progress dialog to leave the EDT for", setOf(Read(onEdt = true, underReadLock = false)), reads.of(elixir.homePath!!))
        assertEquals(codePaths(erlang), codePathsUnder(elixir, erlang.homePath!!))
    }

    fun testBothPathsSetTheSamePathsForOnePairing() {
        val (erlang, waitedFor) = paired("Waited for")
        val followed = SdkFixtures.register(SdkFixtures.elixirSdk("Followed", waitedFor.homePath!!))
        SdkFixtures.commitPairing(followed, erlang)

        ElixirSdkPathConfigurator.configure(waitedFor)
        ElixirSdkPathConfigurator.followErlangHome(listOf(followed))
        SdkFixtures.settle()

        assertEquals("precondition: its Erlang's code paths", codePaths(erlang), codePathsUnder(waitedFor, erlang.homePath!!))
        assertEquals(roots(waitedFor), roots(followed))
    }

    /** The heal of a pairing that stores only its Erlang SDK's name sets the paths up in the background. */
    fun testAnSdkChangedDuringTheReadIsRepairedLater() {
        val erlang = erlang("Healed")
        val oldHome = SdkFixtures.elixirHome("1.18.4")
        val newHome = SdkFixtures.elixirHome("1.19.5")
        val elixir = SdkFixtures.commitPairing(SdkFixtures.register(SdkFixtures.elixirSdk("Healed", oldHome)), erlang.name)
        val held = reads.hold(oldHome)

        ReadAction.nonBlocking(Callable { ErlangSdkResolver.getInstance().resolveErlangSdk(elixir, null) }).executeSynchronously()
        SdkFixtures.waitUntil("the heal is reading the old home") { held.isReached }
        SdkFixtures.commit(elixir) { homePath = newHome }
        val commits = RecordedCommits(listOf(elixir), testRootDisposable)
        held.release()
        SdkFixtures.settle()

        assertEquals(FileUtil.toSystemIndependentName(newHome), elixir.homePath)
        assertEquals("the new home's code paths", elixirCodePaths(newHome), codePathsUnder(elixir, newHome))
        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
        assertEquals("commits after the move", 1, commits.writeActions.size)
    }

    fun testPathsSavedDuringTheReadAreKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved")
        val added = SdkFixtures.addedRoot()
        val removed = elixir.rootProvider.getFiles(OrderRootType.CLASSES).single { it.path in elixirCodePaths(elixir.homePath!!) }
        val held = reads.hold(elixir.homePath!!)

        ElixirSdkPathConfigurator.followErlangHome(listOf(elixir))
        SdkFixtures.waitUntil("the set-up is reading") { held.isReached }
        SdkFixtures.commit(elixir) {
            addRoot(added, OrderRootType.CLASSES)
            addRoot(added, OrderRootType.SOURCES)
            removeRoot(removed, OrderRootType.CLASSES)
        }
        held.release()
        SdkFixtures.settle()

        assertEquals("the code paths", codePaths(erlang) + added.path, SdkFixtures.paths(elixir.rootProvider.getFiles(OrderRootType.CLASSES)))
        assertEquals("the source paths", listOf(added.path), SdkFixtures.paths(elixir.rootProvider.getFiles(OrderRootType.SOURCES)))
    }

    fun testAPathSavedWithANewHomeDuringTheReadIsKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved with a home")
        val oldHome = elixir.homePath!!
        val newHome = SdkFixtures.elixirHome("1.19.5")
        val added = SdkFixtures.addedRoot()
        val held = reads.hold(oldHome)

        ElixirSdkPathConfigurator.followErlangHome(listOf(elixir))
        SdkFixtures.waitUntil("the set-up is reading the old home") { held.isReached }
        SdkFixtures.commit(elixir) {
            homePath = newHome
            addRoot(added, OrderRootType.CLASSES)
        }
        held.release()
        SdkFixtures.settle()

        assertEquals("the new home's code paths", elixirCodePaths(newHome), codePathsUnder(elixir, newHome))
        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
        assertEquals("the added path", listOf(added.path), codePathsUnder(elixir, added.path))
    }

    /** As Project Structure saves it, whose Apply makes no repair first. */
    fun testAPathSavedWhileAnErlangMoveIsRepairedIsKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved in a move")
        val oldHome = erlang.homePath!!
        val added = SdkFixtures.addedRoot()
        val held = reads.hold(elixir.homePath!!)

        SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
        SdkFixtures.waitUntil("the repair is reading") { held.isReached }
        SdkFixtures.commit(elixir) { addRoot(added, OrderRootType.CLASSES) }
        held.release()
        SdkFixtures.settle()

        assertEquals("the added path", listOf(added.path), codePathsUnder(elixir, added.path))
        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
    }

    /** A repair made at once, as by an Apply, while one read in the background is still reading, is no path the user saved. */
    fun testAnErlangMovedTwiceDuringTheReadLeavesNoPathsOfTheHomeBetween() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Moved twice")
        val between = SdkFixtures.erlangHomeWithEbin("28", "28.3.1")
        val first = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(erlang, between)
        SdkFixtures.waitUntil("the first move's repair is reading") { first.isReached }
        PairingRepairs.getInstance().flush()
        assertEquals("precondition: the first move is repaired", codePaths(erlang), codePathsUnder(elixir, between))

        val second = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("29", "29.0.6"))
        SdkFixtures.waitUntil("the second move's repair is reading") { second.isReached }
        first.release()
        SdkFixtures.waitUntil("the first repair is done") { service<ElixirSdkPathFlow>().jobs().size == 1 }
        second.release()
        SdkFixtures.settle()

        SdkFixtures.assertCodePathsFollowed(elixir, erlang, between)
    }

    fun testAPathSavedBetweenTheMovesOfTwoErlangsIsKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved between moves")
        val oldHome = erlang.homePath!!
        val unrelated = erlang("Unrelated")
        val added = SdkFixtures.addedRoot()
        val first = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
        SdkFixtures.waitUntil("the first move's repair is reading") { first.isReached }
        SdkFixtures.commit(elixir) { addRoot(added, OrderRootType.CLASSES) }

        val second = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(unrelated, SdkFixtures.erlangHomeWithEbin("29", "29.0.6"))
        SdkFixtures.waitUntil("the second move's repair is reading") { second.isReached }
        second.release()
        SdkFixtures.waitUntil("the second repair is done") { service<ElixirSdkPathFlow>().jobs().size == 1 }
        first.release()
        SdkFixtures.settle()

        assertEquals("the added path", listOf(added.path), codePathsUnder(elixir, added.path))
        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
    }

    fun testAPathSavedBeforeARepairMadeAtOnceIsKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved before a flush")
        val oldHome = erlang.homePath!!
        val added = SdkFixtures.addedRoot()
        val held = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
        SdkFixtures.waitUntil("the repair is reading") { held.isReached }
        SdkFixtures.commit(elixir) { addRoot(added, OrderRootType.CLASSES) }

        PairingRepairs.getInstance().flush()

        assertEquals("the added path", listOf(added.path), codePathsUnder(elixir, added.path))
        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
        held.release()
        SdkFixtures.settle()
        assertEquals("the added path, once the read ends", listOf(added.path), codePathsUnder(elixir, added.path))
    }

    fun testAClassPathSavedAsASourcePathDuringTheReadIsKept() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Saved as a source")
        val ebin = erlang.rootProvider.getFiles(OrderRootType.CLASSES).single()
        val held = reads.hold(elixir.homePath!!)

        ElixirSdkPathConfigurator.followErlangHome(listOf(elixir))
        SdkFixtures.waitUntil("the set-up is reading") { held.isReached }
        SdkFixtures.commit(elixir) { addRoot(ebin, OrderRootType.SOURCES) }
        held.release()
        SdkFixtures.settle()

        assertEquals("the source paths", listOf(ebin.path), SdkFixtures.paths(elixir.rootProvider.getFiles(OrderRootType.SOURCES)))
    }

    fun testAPathSavedThatAnotherSdkIsSetUpWithDuringTheReadIsKept() {
        val (_, elixir) = SdkFixtures.pairedInTable("Saved from another")
        val (otherErlang, other) = SdkFixtures.pairedInTable("Other")
        val ebin = otherErlang.rootProvider.getFiles(OrderRootType.CLASSES).single()
        val held = reads.hold(elixir.homePath!!)

        ElixirSdkPathConfigurator.followErlangHome(listOf(elixir))
        SdkFixtures.waitUntil("the set-up is reading") { held.isReached }
        ElixirSdkPathConfigurator.configure(other)
        SdkFixtures.commit(elixir) { addRoot(ebin, OrderRootType.CLASSES) }
        held.release()
        SdkFixtures.settle()

        assertEquals("the added path", listOf(ebin.path), codePathsUnder(elixir, ebin.path))
    }

    /** The paths a settings page sets its copy up with, then saves, are no paths the user added. */
    fun testAnErlangPickedOnAPageAndMovedDuringTheReadLeavesNoPathsOfItsOldHome() {
        val (_, elixir) = SdkFixtures.pairedInTable("Picked on a page")
        val picked = erlang("Picked")
        val oldHome = picked.homePath!!
        val first = reads.hold(elixir.homePath!!)
        ElixirSdkPathConfigurator.followErlangHome(listOf(elixir))
        SdkFixtures.waitUntil("the set-up is reading") { first.isReached }
        val copy = SdkFixtures.commitPairing(elixir.clone(), picked)
        ElixirSdkPathConfigurator.configure(copy)
        SdkFixtures.commit(elixir) {
            sdkAdditionalData = SdkAdditionalData(picked, elixir)
            removeAllRoots()
            OrderRootType.getAllTypes().forEach { type -> copy.rootProvider.getFiles(type).forEach { addRoot(it, type) } }
        }
        assertEquals("precondition: saved with its code paths", codePaths(picked), codePathsUnder(elixir, oldHome))

        val second = reads.hold(elixir.homePath!!)
        SdkFixtures.moveHome(picked, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
        SdkFixtures.waitUntil("the move's repair is reading") { second.isReached }
        second.release()
        SdkFixtures.waitUntil("the repair is done") { service<ElixirSdkPathFlow>().jobs().size == 1 }
        first.release()
        SdkFixtures.settle()

        SdkFixtures.assertCodePathsFollowed(elixir, picked, oldHome)
    }

    /** As a registration sets up an SDK before it adds it to the table, where no repair reaches it. */
    fun testAnErlangMovedWhileANewSdkIsSetUpLeavesNoPathsOfItsOldHome() {
        val erlang = erlang("New")
        val oldHome = erlang.homePath!!
        val elixir = SdkFixtures.commitPairing(SdkFixtures.elixirSdk("New", SdkFixtures.elixirHome("1.18.4")), erlang)

        configureInTheBackground(elixir) {
            SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
        }

        assertEquals("the old home's code paths", emptyList<String>(), codePathsUnder(elixir, oldHome))
    }

    fun testAnErlangMovedAndRepairedWhileItsElixirSdkIsSetUpLeavesNoPathsOfItsOldHome() {
        val (erlang, elixir) = SdkFixtures.pairedInTable("Refreshed")
        val oldHome = erlang.homePath!!

        configureInTheBackground(elixir) {
            SdkFixtures.moveHome(erlang, SdkFixtures.erlangHomeWithEbin("28", "28.3.1"))
            SdkFixtures.settle()
            SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
        }

        SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
    }

    /** Configures [elixir] off the EDT, and runs [meanwhile] while its home is being read. */
    private fun configureInTheBackground(elixir: Sdk, meanwhile: () -> Unit) {
        val held = reads.hold(elixir.homePath!!)
        val configured = ApplicationManager.getApplication().executeOnPooledThread { ElixirSdkPathConfigurator.configure(elixir) }
        SdkFixtures.waitUntil("the set-up is reading") { held.isReached }
        meanwhile()
        held.release()
        SdkFixtures.waitUntil("the set-up is done") { configured.isDone }
        configured.get()
    }

    /** The code paths of the [SdkFixtures.elixirHome] at [home]. */
    private fun elixirCodePaths(home: String): List<String> =
        listOf("${FileUtil.toSystemIndependentName(home)}/lib/elixir/ebin")

    private fun roots(sdk: Sdk): Map<OrderRootType, List<String>> =
        OrderRootType.getAllTypes().associateWith { sdk.rootProvider.getUrls(it).toList() }

    /** An Erlang SDK with its code paths, and an Elixir SDK [name] paired with it and not yet set up. */
    private fun paired(name: String): Pair<Sdk, Sdk> {
        val erlang = erlang(name)
        val elixir = SdkFixtures.register(SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4")))
        return erlang to SdkFixtures.commitPairing(elixir, erlang)
    }

    /** The Erlang SDK of the Elixir SDK [name], with its code paths. */
    private fun erlang(name: String): Sdk =
        SdkFixtures.withCodePaths(
            SdkFixtures.register(SdkFixtures.erlangSdk("$name's Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))),
        )
}
