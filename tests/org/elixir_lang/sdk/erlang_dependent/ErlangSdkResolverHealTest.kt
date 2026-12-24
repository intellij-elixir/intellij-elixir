package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.RecordedCommits
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.codePaths
import org.elixir_lang.sdk.SdkFixtures.codePathsUnder
import org.elixir_lang.sdk.SdkFixtures.storedErlangHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.condition.intellijErlang
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.WslCompatService
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicInteger
import com.intellij.util.concurrency.annotations.RequiresEdt

/**
 * The resolver runs under a read lock, so a pairing it repairs has to be committed later through a
 * modificator: a write to the live additional data is never saved and is replaced by the next commit.
 */
class ErlangSdkResolverHealTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
    }

    @RequiresEdt
    fun testHomePathFoundByNameIsCommitted() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal by name Erlang", "/fake/erlang/heal-by-name"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal by name Elixir", "/fake/elixir/heal-by-name"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)

        assertSame(erlangSdk, resolve(elixirSdk))

        assertNull(
            "resolving under a read lock must not write the pairing into the live additional data",
            elixirSdk.elixirAdditionalData?.getErlangSdkHomePath(),
        )

        SdkFixtures.settle()

        assertEquals("/fake/erlang/heal-by-name", storedErlangHome(elixirSdk))
    }

    @RequiresEdt
    fun testTheElixirSdksPathsAreSetOffTheEdtInOneWriteAction() {
        val reads = RecordedReads().install(testRootDisposable)
        val home = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val erlangSdk = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("Heal paths Erlang", home)))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal paths Elixir", SdkFixtures.elixirHome("1.18.4")))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)
        val commits = RecordedCommits(listOf(elixirSdk), testRootDisposable)
        reads.clear()

        assertSame(erlangSdk, resolve(elixirSdk))
        SdkFixtures.waitUntil("the healed SDK is set up") { codePathsUnder(elixirSdk, home) == codePaths(erlangSdk) }

        assertEquals(RecordedReads.IN_THE_BACKGROUND, reads.of(elixirSdk.homePath!!))
        assertEquals("the stored home, then the paths", 2, commits.writeActions.size)
    }

    @RequiresEdt
    fun testAPairingFoundOnlyByHomeIsNotRewritten() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal renamed Erlang", "/fake/erlang/heal-renamed"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal renamed Elixir", "/fake/elixir/heal-renamed"))
        SdkFixtures.commitPairing(elixirSdk, "Name before rename", "/fake/erlang/heal-renamed")

        assertSame(erlangSdk, resolve(elixirSdk))
        SdkFixtures.settle()

        assertEquals("Name before rename", storedErlangName(elixirSdk))
    }

    @RequiresEdt
    fun testTwoErlangSdksAtOneHomeKeepTheNamedOne() {
        val other = register(SdkFixtures.erlangSdk("Heal shared home other Erlang", "/fake/erlang/heal-shared"))
        val named = register(SdkFixtures.erlangSdk("Heal shared home named Erlang", "/fake/erlang/heal-shared"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal shared home Elixir", "/fake/elixir/heal-shared"))
        SdkFixtures.commitPairing(elixirSdk, named.name, "/fake/erlang/heal-shared")

        // Listing the other SDK first, so the home lookup finds it rather than the named one.
        resolve(elixirSdk, ListedSdkModel(other, named))
        SdkFixtures.settle()

        assertEquals(named.name, storedErlangName(elixirSdk))
    }

    @RequiresEdt
    fun testARepairQueuedBeforeAPickAtTheSameHomeIsDropped() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal same home Erlang", "/fake/erlang/heal-same-home"))
        val chosenErlangSdk = register(SdkFixtures.erlangSdk("Heal same home chosen Erlang", "/fake/erlang/heal-same-home"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal same home Elixir", "/fake/elixir/heal-same-home"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)
        assertSame(erlangSdk, resolve(elixirSdk))

        // The user picks the other SDK at the same home before the queued repair runs.
        WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, chosenErlangSdk) }
        SdkFixtures.settle()

        assertEquals(chosenErlangSdk.name, storedErlangName(elixirSdk))
    }

    /** A pairing that stores a home changes only on its own page: an SDK of its name at another home is not healed onto. */
    @RequiresEdt
    fun testAStoredHomeWithNoSdkIsNotHealed() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal moved Erlang", "/fake/erlang/heal-moved-new"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal moved Elixir", "/fake/elixir/heal-moved"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name, "/fake/erlang/heal-moved-old")

        assertNull(resolve(elixirSdk))
        SdkFixtures.settle()

        assertEquals("/fake/erlang/heal-moved-old", storedErlangHome(elixirSdk))
        assertEquals(erlangSdk.name, storedErlangName(elixirSdk))
    }

    /**
     * A pairing whose stored home the Erlang SDK that gave the code paths held, and that has left the table, keeps that
     * home and those code paths, though an SDK of its stored name is at another home.
     */
    @RequiresEdt
    fun testAStoredHomeWithNoSdkKeepsItsCodePaths() {
        val erlangSdk = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("Heal rehomes Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))))
        val gone = SdkFixtures.withCodePaths(SdkFixtures.erlangSdk("Heal rehomes gone Erlang", SdkFixtures.erlangHomeWithEbin("26", "26.2.5")))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal rehomes Elixir", SdkFixtures.elixirHome("1.18.4")))
        WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, gone) }
        ElixirSdkPathConfigurator.configure(elixirSdk)
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name, gone.homePath)
        assertEquals("precondition: the gone SDK's code paths", codePaths(gone), codePathsUnder(elixirSdk, gone.homePath!!))

        assertNull(resolve(elixirSdk))
        SdkFixtures.settle()

        assertEquals(gone.homePath, storedErlangHome(elixirSdk))
        assertEquals(codePaths(gone), codePathsUnder(elixirSdk, gone.homePath!!))
        assertEquals(emptyList<String>(), codePathsUnder(elixirSdk, erlangSdk.homePath!!))
    }

    /**
     * A legacy pairing's queued repair, overtaken by the user's pick of another SDK of the same name. The table keys an
     * SDK by its name and type, so the pick is of intellij-erlang's type.
     */
    @RequiresEdt
    fun testARepairQueuedBeforeAHomeIsStoredIsDropped() {
        val found = register(SdkFixtures.erlangSdk("Heal legacy Erlang", "/fake/erlang/heal-legacy-found"))
        val picked = intellijErlang("Heal legacy Erlang", SdkFixtures.erlangHomeWithEbin("26", "26.2.5"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal legacy Elixir", "/fake/elixir/heal-legacy"))
        SdkFixtures.commitPairing(elixirSdk, found.name)
        assertSame("precondition: the legacy name finds the first of its name", found, resolve(elixirSdk))

        WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, picked) }
        SdkFixtures.settle()

        assertEquals(picked.homePath, storedErlangHome(elixirSdk))
    }

    @RequiresEdt
    fun testARepairQueuedBeforeTheUserRepairsIsDropped() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal superseded Erlang", "/fake/erlang/heal-superseded"))
        val chosenErlangSdk = register(SdkFixtures.erlangSdk("Heal chosen Erlang", "/fake/erlang/heal-chosen"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal superseded Elixir", "/fake/elixir/heal-superseded"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)
        assertSame(erlangSdk, resolve(elixirSdk))

        // Re-paired by the user, for example in a settings dialog, before the queued repair runs.
        WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, chosenErlangSdk) }
        SdkFixtures.settle()

        assertEquals("Heal chosen Erlang", storedErlangName(elixirSdk))
    }

    @RequiresEdt
    fun testARepairAlreadyMadeCommitsNothing() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal already Erlang", "/fake/erlang/heal-already"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal already Elixir", "/fake/elixir/heal-already"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)
        assertSame(erlangSdk, resolve(elixirSdk))
        // The same repair, committed before the queued one runs.
        WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, erlangSdk) }
        val commits = AtomicInteger()
        elixirSdk.rootProvider.addRootSetChangedListener({ commits.incrementAndGet() }, testRootDisposable)

        SdkFixtures.settle()

        assertEquals("a pairing that already names the SDK is not committed again", 0, commits.get())
    }

    @RequiresEdt
    fun testAPairingWithAHomelessErlangSdkIsNotCommitted() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Heal homeless Erlang", ""))
        val elixirSdk = register(SdkFixtures.elixirSdk("Heal homeless Elixir", "/fake/elixir/heal-homeless"))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)
        val commits = AtomicInteger()
        elixirSdk.rootProvider.addRootSetChangedListener({ commits.incrementAndGet() }, testRootDisposable)

        resolve(elixirSdk)
        SdkFixtures.settle()

        // A repair would store the same blank home, so the next resolution would repair it again, forever.
        assertEquals("an Erlang SDK with no home has nothing to repair", 0, commits.get())
    }

    @RequiresEdt
    fun testSdkOutsideTheTableIsNotHealed() {
        // A settings dialog's editable copy: never in the table, so a commit to it would not persist.
        val erlangSdk = SdkFixtures.erlangSdk("Heal copy Erlang", "/fake/erlang/heal-copy")
        val elixirSdk = SdkFixtures.elixirSdk("Heal copy Elixir", "/fake/elixir/heal-copy")
        SdkFixtures.commitPairing(elixirSdk, erlangSdk.name)

        assertSame(erlangSdk, resolve(elixirSdk, ListedSdkModel(erlangSdk)))
        SdkFixtures.settle()

        assertNull(elixirSdk.elixirAdditionalData?.getErlangSdkHomePath())
        assertNull(storedErlangHome(elixirSdk))
    }

    private fun register(sdk: Sdk): Sdk = SdkFixtures.register(sdk, testRootDisposable)

    private fun resolve(elixirSdk: Sdk, sdkModel: SdkModel? = null): Sdk? =
        ReadAction.nonBlocking(Callable {
            ErlangSdkResolver.getInstance().resolveErlangSdk(elixirSdk, sdkModel)
        }).executeSynchronously()
}
