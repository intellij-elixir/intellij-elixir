package org.elixir_lang.sdk

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures.elixirHome
import org.elixir_lang.sdk.SdkFixtures.erlangHomeWithEbin
import org.elixir_lang.sdk.SdkFixtures.register
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.intellij.erlang.sdk.ErlangSdkType as IntellijErlangSdkType
import org.jdom.Element
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

/** Registering an Elixir install again, as the tool manager does, with an Elixir SDK on it already paired at that Erlang home. */
class SdkRegistrarPairingTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testAPairingWhoseNameNamesAnErlangSdkIsKept() {
        val home = erlangHomeWithEbin("27", "27.3.4")
        val picked = register(SdkFixtures.erlangSdk("Registrar picked Erlang", home))
        val twin = register(SdkFixtures.erlangSdk("Registrar twin Erlang", home))
        val elixirHome = elixirHome("1.18.4")
        val elixirSdk = registerElixir(elixirHome, picked)
        assertEquals("precondition", picked.name, storedErlangName(elixirSdk))

        val again = registerElixir(elixirHome, twin)

        assertSame(elixirSdk, again)
        assertEquals("the user's pick at that home stays", picked.name, storedErlangName(elixirSdk))
    }

    /**
     * The stored name's SDK is at the stored home, and another of that name, at another home, is first in the table. The
     * table keys an SDK by its name and type, so the other is of intellij-erlang's type.
     */
    fun testAPairingIsKeptWhenAnSdkAtItsHomeBearsItsName() {
        val intellijErlang = IntellijErlangSdkType()
        SdkType.EP_NAME.point.registerExtension(intellijErlang, testRootDisposable)
        register(SdkFixtures.erlangSdk("Registrar kept Erlang", erlangHomeWithEbin("26", "26.2.5"), intellijErlang))
        val home = erlangHomeWithEbin("27", "27.3.4")
        val picked = register(SdkFixtures.erlangSdk("Registrar kept Erlang", home))
        val twin = register(SdkFixtures.erlangSdk("Registrar kept twin Erlang", home))
        val elixirHome = elixirHome("1.18.4")
        val elixirSdk = registerElixir(elixirHome, picked)
        assertEquals("precondition", picked.name to picked.homePath, storedErlangName(elixirSdk) to SdkFixtures.storedErlangHome(elixirSdk))

        val again = registerElixir(elixirHome, twin)

        assertSame(elixirSdk, again)
        assertEquals("the user's pick at that home stays", picked.name, storedErlangName(elixirSdk))
    }

    fun testAPairingWhoseNameNamesNoErlangSdkTakesTheName() {
        val home = erlangHomeWithEbin("27", "27.3.4")
        val renamed = register(SdkFixtures.erlangSdk("Registrar renamed Erlang", home))
        val elixirHome = elixirHome("1.18.4")
        val elixirSdk = registerElixir(elixirHome, renamed)
        SdkFixtures.commitPairing(elixirSdk, "Registrar old Erlang name", home)

        registerElixir(elixirHome, renamed)

        assertEquals(renamed.name, storedErlangName(elixirSdk))
    }

    fun testAPairingWhoseNamedSdkMovedTakesTheNameOfTheSdkAtItsHome() {
        val storedHome = erlangHomeWithEbin("27", "27.3.4")
        val moved = register(SdkFixtures.erlangSdk("Registrar moved Erlang", erlangHomeWithEbin("26", "26.2.5")))
        val elixirHome = elixirHome("1.18.4")
        val elixirSdk = registerElixir(elixirHome, moved)
        SdkFixtures.commitPairing(elixirSdk, moved.name, storedHome)
        val atStoredHome = register(SdkFixtures.erlangSdk("Registrar Erlang at the stored home", storedHome))

        val again = registerElixir(elixirHome, atStoredHome)

        assertSame(elixirSdk, again)
        assertEquals("the home is the pairing's identity", atStoredHome.name, storedErlangName(elixirSdk))
    }

    fun testALegacyMatchIsReusedAsItIs() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar legacy Erlang", erlangHomeWithEbin("27", "27.3.4")))
        val legacy = register(SdkFixtures.elixirSdk("My legacy Elixir", elixirHome("1.18.4")))
        SdkFixtures.commitPairing(legacy, erlang.name)
        val data = SdkFixtures.persistedElixirData(legacy)?.let(::xml)
        val roots = roots(legacy)

        val again = registerElixir(legacy.homePath!!, erlang)

        assertSame(legacy, again)
        assertEquals("its name", "My legacy Elixir", again.name)
        assertEquals("its data", data, SdkFixtures.persistedElixirData(again)?.let(::xml))
        assertEquals("its roots", roots, roots(again))
        assertFalse("unmarked", SdkFixtures.persistedElixirData(again)!!.isNamedByPlugin())
    }

    fun testANewlyRegisteredSdkIsMarked() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar new Erlang", erlangHomeWithEbin("27", "27.3.4")))

        val registered = registerElixir(elixirHome("1.18.4"), erlang)

        assertTrue(SdkFixtures.persistedElixirData(registered)!!.isNamedByPlugin())
    }

    fun testAConfirmedMatchKeepsItsMarker() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar confirmed Erlang", erlangHomeWithEbin("27", "27.3.4")))
        val elixirHome = elixirHome("1.18.4")
        val registered = registerElixir(elixirHome, erlang)

        val again = registerElixir(elixirHome, erlang)

        assertSame(registered, again)
        assertTrue(SdkFixtures.persistedElixirData(again)!!.isNamedByPlugin())
    }

    fun testANewSdkHasItsCodePathsWhenItIsAdded() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar added Erlang", erlangHomeWithEbin("27", "27.3.4")))
        val elixirHome = elixirHome("1.18.4")
        val codePathsWhenAdded = mutableListOf<List<String>>()
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
            .subscribe(ProjectJdkTable.JDK_TABLE_TOPIC, object : ProjectJdkTable.Listener {
                override fun jdkAdded(jdk: Sdk) {
                    if (jdk.sdkType is ElixirSdkType) codePathsWhenAdded += SdkFixtures.codePathsUnder(jdk, elixirHome)
                }
            })

        val registered = registerElixir(elixirHome, erlang)

        assertEquals("its code paths", listOf(SdkFixtures.codePathsUnder(registered, elixirHome)), codePathsWhenAdded)
        assertFalse("precondition: it has code paths", codePathsWhenAdded.single().isEmpty())
    }

    fun testAnErlangSdkAtItsHomeIsReused() {
        val home = erlangHomeWithEbin("27", "27.3.4")
        val mine = register(SdkFixtures.erlangSdk("My Erlang", home))
        val roots = roots(mine)

        val again = runSuspendOnPooledThread(60_000) { SdkRegistrar.registerOrUpdateErlangSdk(home) }!!
        SdkFixtures.waitForRegistrationFills()

        assertSame(mine, again)
        assertEquals("its name", "My Erlang", again.name)
        assertEquals("its roots", roots, roots(again))
    }

    fun testAnErlangSdkAtItsHomeWithAnOlderVersionIsRelabelled() {
        val home = erlangHomeWithEbin("27", "27.3.4")
        val mine = register(SdkFixtures.erlangSdk("My upgraded Erlang", home))
        SdkFixtures.commit(mine) { versionString = "Erlang 26.2.5" }
        val sdkHome = mine.homePath
        val roots = roots(mine)

        val again = runSuspendOnPooledThread(60_000) { SdkRegistrar.registerOrUpdateErlangSdk(home) }!!
        SdkFixtures.waitForRegistrationFills()

        assertSame(mine, again)
        assertEquals("its version", ErlangSdkType.versionStringForHome(home), again.versionString)
        assertEquals("its name", "My upgraded Erlang", again.name)
        assertEquals("its home", sdkHome, again.homePath)
        assertEquals("its roots", roots, roots(again))
    }

    fun testALegacyMatchWithAnOlderVersionIsRelabelled() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar upgraded legacy Erlang", erlangHomeWithEbin("27", "27.3.4")))
        val legacy = register(SdkFixtures.elixirSdk("My upgraded legacy Elixir", elixirHome("1.18.4")))
        SdkFixtures.commitPairing(legacy, erlang.name)
        SdkFixtures.commit(legacy) { versionString = "Elixir 1.17.3" }
        val data = SdkFixtures.persistedElixirData(legacy)?.let(::xml)
        val roots = roots(legacy)

        val again = registerElixir(legacy.homePath!!, erlang)

        assertSame(legacy, again)
        assertEquals("its version", ElixirSdkType.versionStringForHome(legacy.homePath!!), again.versionString)
        assertEquals("its name", "My upgraded legacy Elixir", again.name)
        assertEquals("its data", data, SdkFixtures.persistedElixirData(again)?.let(::xml))
        assertEquals("its roots", roots, roots(again))
    }

    fun testAConfirmedMatchWithAnOlderVersionIsRelabelled() {
        val erlang = register(SdkFixtures.erlangSdk("Registrar upgraded confirmed Erlang", erlangHomeWithEbin("27", "27.3.4")))
        val elixirHome = elixirHome("1.18.4")
        val registered = registerElixir(elixirHome, erlang)
        val name = registered.name
        SdkFixtures.commit(registered) { versionString = "Elixir 1.17.3" }
        val data = SdkFixtures.persistedElixirData(registered)?.let(::xml)
        val roots = roots(registered)

        val again = registerElixir(elixirHome, erlang)

        assertSame(registered, again)
        assertEquals("its version", ElixirSdkType.versionStringForHome(elixirHome), again.versionString)
        assertEquals("its name", name, again.name)
        assertEquals("its data", data, SdkFixtures.persistedElixirData(again)?.let(::xml))
        assertEquals("its roots", roots, roots(again))
    }

    private fun roots(sdk: Sdk): Map<String, List<String>> =
        OrderRootType.getAllTypes().associate { type -> type.name() to sdk.rootProvider.getUrls(type).toList() }

    private fun xml(data: org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData): String =
        JDOMUtil.write(Element("additional").also(data::writeExternal))

    private fun registerElixir(homePath: String, erlangSdk: Sdk): Sdk =
        runSuspendOnPooledThread(60_000) { SdkRegistrar.registerOrUpdateElixirSdk(homePath, erlangSdk) }!!
            .also { SdkFixtures.waitForRegistrationFills() }
}
