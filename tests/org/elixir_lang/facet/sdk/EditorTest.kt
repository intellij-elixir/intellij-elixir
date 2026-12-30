package org.elixir_lang.facet.sdk

import com.intellij.ide.IdeEventQueue
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.UI
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ex.ConfigurableCardPanel
import com.intellij.openapi.project.ProjectBundle
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.ui.navigation.History
import com.intellij.ui.navigation.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.sdks.Configurable
import org.elixir_lang.facet.sdks.SdksPage
import org.elixir_lang.sdk.ProcessOutput
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.shown
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.getErlangSdk
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.WslCompatService
import java.io.File
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable
import org.elixir_lang.facet.sdks.erlang.Configurable as ErlangSdksConfigurable
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import kotlin.time.Duration.Companion.seconds

/**
 * The Elixir SDKs settings page builds an [Editor] from a list-selection listener and shows it through
 * [ConfigurableCardPanel], which resets it inside a read action. 2026.2 dispatches Swing events holding no lock; the test
 * EDT's write-intent lock satisfies every lock assertion, so these check the contracts directly instead.
 */
class EditorTest : PlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        // The page is only offered in small IDEs; in IDEA the editor has no path editor for the javadoc roots it is asked for.
        ProcessOutput.isSmallIdeOverride = true
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
        SdksService.getInstance()!!.resetForTests()
    }

    override fun tearDown() = runAll(
        { onEdt { pages.toList().forEach(SdksPage::cancel) } },
        { onEdt { built.forEach(Editor::disposeUIResources) } },
        { ProcessOutput.isSmallIdeOverride = null },
        { SdksService.getInstance()!!.resetForTests() },
        { super.tearDown() },
    )

    private val pages = mutableListOf<SdksPage>()

    /** Disposed at teardown: an Elixir SDK editor's model stays registered for pairing repairs until it is. */
    private val built = mutableListOf<Editor>()

    private fun editor(sdk: ProjectJdkImpl): Editor = Editor(model(), history(), sdk).also(built::add)

    fun testSelectingAnSdkBuildsItsEditorWithoutALock() {
        val sdk = onEdt { pairedElixirSdkCopy("Editor Built Unlocked") }

        val failure = withoutModelAccess { editor(sdk) }

        assertNull("building the editor must not need a lock; failed with ${describe(failure)}", failure)
    }

    fun testTheCardPanelResetsTheEditorWithoutAWriteAction() {
        val parent = FileUtil.createTempDirectory("editor-erlang-homes", null, true)
        val erlangHome = File(parent, "erlang")
        onEdt { LocalFileSystem.getInstance().refreshAndFindFileByIoFile(parent)!!.children }
        val editor = onEdt {
            editor(pairedElixirSdkCopy("Editor Reset In Read Action", erlangHome.path))
        }
        // Created after the VFS listed its parent, so the VFS holds it as absent: a refreshing lookup of it fires an event.
        assertTrue(erlangHome.mkdir())
        val component = onEdt { withoutWriteActions { ConfigurableCardPanel.createConfigurableComponent(editor) } }

        assertNotNull(component)
    }

    fun testTheEditorTheCardPanelShowsIsUnmodified() {
        val editor = onEdt { editor(pairedElixirSdkCopy("Editor Shown Unmodified")) }

        onEdt { ConfigurableCardPanel.createConfigurableComponent(editor) }

        assertFalse("an editor just shown must match its SDK", onEdt { editor.isModified })
    }

    fun testTheHomeFieldChecksTheHomeOffTheEdt() {
        val reads = RecordedReads().install(testRootDisposable)
        val home = SdkFixtures.elixirHome("1.18.4")
        val editor = onEdt { editor(pairedElixirSdkCopy("Editor Home Checked", elixirHome = home)) }
        reads.clear()

        onEdt {
            editor.reset()
            SdkFixtures.waitUntil("the home is checked") { reads.of(home).isNotEmpty() }
        }

        assertEquals(RecordedReads.IN_THE_BACKGROUND, reads.of(home))
    }

    fun testBrowsingToANewErlangHomeKeepsIt() {
        val homeA = SdkFixtures.erlangHomeWithEbin("26", "26.2.5")
        val homeB = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val sdk = onEdt { erlangSdkCopy("Browsed Erlang", homeA) }

        assertBrowsingKeepsTheNewHome(sdk, homeA, homeB)
    }

    fun testTheEditorHoldsAHomeItWasGivenUntilItIsDisposed() {
        val homeA = SdkFixtures.erlangHomeWithEbin("26", "26.2.5")
        val homeB = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val sdk = onEdt { erlangSdkCopy("Held Erlang", homeA) }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }

        onEdt { editor.doSetHomePath(homeB, sdk.sdkType as SdkType) }

        assertTrue(
            "the editor must hold a home it was given while it is open",
            SdkFixtures.isWatched(homeB),
        )
        onEdt {
            built -= editor
            editor.disposeUIResources()
            SdkFixtures.awaitUnwatched("closing the editor must release the home it was given", homeB)
        }
    }

    fun testBrowsingToANewElixirHomeKeepsIt() {
        val homeA = SdkFixtures.elixirHome("1.18.4")
        val homeB = SdkFixtures.elixirHome("1.19.5")
        val sdk = onEdt { pairedElixirSdkCopy("Browsed Elixir", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"), homeA) }

        assertBrowsingKeepsTheNewHome(sdk, homeA, homeB)
    }

    fun testAnErlangHomeWithNoReadableVersionIsSaidUnderTheHomeFieldAndApplyStoresIt() {
        val home = erlangHomeWithNoVersion()
        val sdk = onEdt { erlangSdkCopy("Unversioned Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4")) }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }

        onEdt { editor.doSetHomePath(home, sdk.sdkType as SdkType) }

        assertTrue("the page says the version can't be read", versionLineShown(editor, home))
        onEdt { editor.apply() }
        assertEquals(FileUtil.toSystemIndependentName(home), FileUtil.toSystemIndependentName(sdk.homePath!!))
    }

    fun testTheSameWslHomePickedInItsOtherSpellingKeepsTheVersion() {
        val home = "IntellijElixirWSLDistribution/opt/erlang"
        val sdk = onEdt { erlangSdkCopy("WSL Erlang", "//wsl$/$home", version = "27.3.4") }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }

        onEdt { editor.doSetHomePath("//wsl.localhost/$home", sdk.sdkType as SdkType) }

        assertTrue("the version can't be read there now", versionLineShown(editor, "//wsl.localhost/$home"))
        onEdt { editor.apply() }
        assertEquals("27.3.4", sdk.versionString)
    }

    fun testTheSameWslHomePickedInItsOtherSpellingTakesTheVersionReadThere() {
        val home = "IntellijElixirWSLDistribution/opt/erlang-moved-on"
        val sdk = onEdt { erlangSdkCopy("WSL Erlang", "//wsl$/$home", version = "27.3.4") }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }
        SdkVersionsStore.getInstance().setOtpVersion("//wsl.localhost/$home", "28.0.1")

        onEdt { editor.doSetHomePath("//wsl.localhost/$home", sdk.sdkType as SdkType) }
        onEdt { editor.apply() }

        assertEquals("Erlang 28.0.1", sdk.versionString)
        onEdt { SdkFixtures.commit(sdk) { versionString = "Erlang 28.1" } }
        onEdt { editor.apply() }
        assertEquals("written once", "Erlang 28.1", sdk.versionString)
    }

    fun testTheSameHomePickedAgainAfterAnUpgradeInPlaceTakesTheVersionReadThere() {
        val home = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val sdk = onEdt { erlangSdkCopy("Upgraded Erlang", home, version = "Erlang 27.3.3") }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }

        onEdt { editor.doSetHomePath(home, sdk.sdkType as SdkType) }
        onEdt { editor.apply() }

        assertEquals("Erlang 27.3.4", sdk.versionString)
    }

    fun testAReadableHomeClearsTheLineOnAnUnreadableOne() {
        val home = erlangHomeWithNoVersion()
        val editor = editorBrowsedTo(home, "Then Readable Erlang")

        val readable = SdkFixtures.erlangHomeWithEbin("26", "26.2.5")

        onEdt { editor.doSetHomePath(readable, ErlangSdkType.instance) }

        assertFalse("a readable home has nothing to say", listOf(home, readable).any { versionLineShown(editor, it) })
    }

    fun testResetClearsTheLineOnAnUnreadableHome() {
        val home = erlangHomeWithNoVersion()
        val editor = editorBrowsedTo(home, "Then Reset Erlang")

        onEdt { editor.reset() }

        assertFalse("the page is back on its SDK's own home", versionLineShown(editor, home))
    }

    /** An editor of an Erlang SDK [name] browsed to [home], which its version line must name. */
    private fun editorBrowsedTo(home: String, name: String): Editor {
        val sdk = onEdt { erlangSdkCopy(name, SdkFixtures.erlangHomeWithEbin("27", "27.3.4")) }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }
        onEdt { editor.doSetHomePath(home, sdk.sdkType as SdkType) }
        assertTrue("the page says the version can't be read", versionLineShown(editor, home))
        return editor
    }

    private fun erlangHomeWithNoVersion(): String = FileUtil.createTempDirectory("erlang_unversioned", null, true)
        .also { check(File(it, "lib/stdlib-1.0/ebin").mkdirs()) }.path

    /** Whether [editor] shows the line saying [home]'s version can't be read. */
    private fun versionLineShown(editor: Editor, home: String): Boolean = onEdt {
        editor.createComponent().shown { it == ProjectBundle.message("sdk.java.corrupt.error", home) } != null
    }

    fun testAMarkedSdksNameFollowsItsHomeField() {
        val elixir = onEdt { markedOnErlang28("Home field Erlang") }
        val home = elixirInstall("1.19.5", "28")

        onEdt {
            val page = SdksPage(ElixirSdksConfigurable(), pages)
            val copy = SdksPage.copy(elixir)
            page.view(copy)
            page.typeHome(copy, home)

            SdkFixtures.waitUntil("the Name field follows the home field") {
                page.nameShown(copy) == "Elixir 1.19.5-otp-28 (Erlang 28.3.1)"
            }
        }
    }

    fun testAMarkedSdksNameFollowsOnASecondPageAfterTheFirstAppliesAFollow() {
        val elixir = onEdt { markedOnErlang28("Two pages Erlang") }
        val firstHome = elixirInstall("1.19.5", "28")
        val secondHome = elixirInstall("1.18.4", "27")

        onEdt {
            val first = SdksPage(ElixirSdksConfigurable(), pages)
            val second = SdksPage(ElixirSdksConfigurable(), pages)
            val copy = SdksPage.copy(elixir)
            second.view(copy)
            first.view(copy)
            first.typeHome(copy, firstHome)
            SdkFixtures.waitUntil("the first page's Name field follows its home field") {
                first.nameShown(copy) == "Elixir 1.19.5-otp-28 (Erlang 28.3.1)"
            }
            first.apply()
            SdkFixtures.waitUntil("the second page shows the applied name") {
                second.nameShown(copy) == "Elixir 1.19.5-otp-28 (Erlang 28.3.1)"
            }

            second.typeHome(copy, secondHome)
            SdkFixtures.waitUntil("the second page's Name field follows its home field") {
                second.nameShown(copy) == "Elixir 1.18.4-otp-27 (Erlang 28.3.1)"
            }
            second.apply()
        }

        assertEquals("Elixir 1.18.4-otp-27 (Erlang 28.3.1)", elixir.name)
        assertTrue("the plugin still names it", (elixir.sdkAdditionalData as SdkAdditionalData).isNamedByPlugin())
    }

    fun testARootAddedAfterTheBrowseIsKeptAtApply() {
        val homeA = SdkFixtures.elixirHome("1.18.4")
        val homeB = SdkFixtures.elixirHome("1.19.5")
        val sdk = onEdt { pairedElixirSdkCopy("Browsed Then Added", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"), homeA) }
        val added = onEdt { SdkFixtures.addedRoot() }
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }

        onEdt {
            editor.doSetHomePath(homeB, sdk.sdkType as SdkType)
            editor.pathEditorFor(OrderRootType.CLASSES)!!.addPaths(added)
            editor.apply()
        }

        assertTrue("the added root", added in sdk.rootProvider.getFiles(OrderRootType.CLASSES))
        assertTrue("a CLASSES root lies under the new home", SdkFixtures.codePathsUnder(sdk, homeB).isNotEmpty())
    }

    /** Browses [sdk]'s editor from [homeA] to [homeB] as the home chooser's callback does: on the EDT, no write action. */
    private fun assertBrowsingKeepsTheNewHome(sdk: ProjectJdkImpl, homeA: String, homeB: String) {
        val sdkType = sdk.sdkType as SdkType
        val editor = onEdt { editor(sdk).also { ConfigurableCardPanel.createConfigurableComponent(it) } }
        val name = sdk.name
        onEdt { editor.doSetHomePath(homeB, sdkType) }
        assertTrue("browsing to a new home modifies the editor", onEdt { editor.isModified })

        onEdt { editor.apply() }

        assertEquals(FileUtil.toSystemIndependentName(homeB), FileUtil.toSystemIndependentName(sdk.homePath!!))
        val roots = sdk.rootProvider.getUrls(OrderRootType.CLASSES).map(VfsUtilCore::urlToPath)
        assertTrue("a CLASSES root lies under the new home: $roots", roots.any { FileUtil.isAncestor(homeB, it, false) })
        assertFalse("no CLASSES root lies under the old home: $roots", roots.any { FileUtil.isAncestor(homeA, it, false) })
        assertEquals("browsing renames nothing", name, sdk.name)
        val versionB = onEdt { sdkType.getVersionString(homeB) }
        assertFalse("the two homes' versions must differ", versionB == onEdt { sdkType.getVersionString(homeA) })
        assertEquals("the version is the new home's", versionB, sdk.versionString)
    }

    fun testRenamingAnErlangSdkReachesItsElixirSdksAndTheFacet() {
        val (erlang, elixir) = onEdt { pairedInTable("Elixir Of A Renamed Erlang") }
        FacetModelFixtures.nameFacet(module, elixir.name)

        renameOnAPage(ErlangSdksConfigurable(), erlang, "Renamed Erlang")

        assertEquals("the table's Erlang SDK", "Renamed Erlang", erlang.name)
        assertEquals("its Elixir SDK's pairing", "Renamed Erlang", SdkFixtures.storedErlangName(elixir))
        assertSame("the facet's Elixir SDK finds it", erlang, onEdt { FacetModelFixtures.facet(module).sdk?.getErlangSdk() })
    }

    fun testRenamingAnElixirSdkReachesTheFacet() {
        val (_, elixir) = onEdt { pairedInTable("Elixir Before Its Rename") }
        FacetModelFixtures.nameFacet(module, elixir.name)

        renameOnAPage(ElixirSdksConfigurable(), elixir, "Elixir After Its Rename")

        assertEquals("the table's Elixir SDK", "Elixir After Its Rename", elixir.name)
        assertEquals("the facet stores the new name", "Elixir After Its Rename", FacetModelFixtures.storedName(module))
        assertSame("the facet supplies it", elixir, onEdt { FacetModelFixtures.facet(module).sdk })
    }

    /** Opens [configurable] as a page, types [name] into [sdk]'s Name field and applies. */
    private fun renameOnAPage(configurable: Configurable, sdk: Sdk, name: String) = onEdt {
        val page = SdksPage(configurable, pages)
        page.rename(sdk, name)
        page.apply()
        SdkFixtures.settle()
    }

    fun testARefusedDuplicateNameLeavesThePageModifiedAndCancelRestoresIt() =
        assertARefusedNameIsCancelled("Duplicate Name") { taken -> taken }

    fun testARefusedEmptyNameLeavesThePageModifiedAndCancelRestoresIt() =
        assertARefusedNameIsCancelled("Empty Name") { "" }

    /**
     * Renames the Erlang SDK of a pair named [name] on one page to [refusedName] of another Erlang SDK's name and
     * applies, which is refused; then cancels that page and applies a second.
     */
    private fun assertARefusedNameIsCancelled(name: String, refusedName: (taken: String) -> String) = onEdt {
        val (erlang, elixir) = pairedInTable(name)
        val other = register(SdkFixtures.erlangSdk("$name Other Erlang", SdkFixtures.erlangHomeWithEbin("26", "26.2.5")))
        val erlangName = erlang.name
        val refused = SdksPage(ErlangSdksConfigurable(), pages)
        refused.rename(erlang, refusedName(other.name))

        assertThrows(ConfigurationException::class.java) { refused.apply() }

        assertTrue("the refused page keeps its edit", refused.isModified)
        assertEquals("the table's Erlang SDK", erlangName, erlang.name)
        assertEquals("the other Erlang SDK", "$name Other Erlang", other.name)
        assertEquals("the table's pairing", erlangName, SdkFixtures.storedErlangName(elixir))

        refused.cancel()
        SdkFixtures.settle()
        SdksPage(ErlangSdksConfigurable(), pages).apply()
        SdkFixtures.settle()

        assertEquals("the clone has the table's name", erlangName, SdksPage.copy(erlang).name)
        assertEquals("the table's Erlang SDK after the second Apply", erlangName, erlang.name)
        assertEquals("the table's pairing after the second Apply", erlangName, SdkFixtures.storedErlangName(elixir))
        assertEquals("the Elixir clone's pairing", erlangName, SdkFixtures.storedErlangName(SdksPage.copy(elixir)))
    }

    /** A saved Elixir SDK the plugin names, paired with an Erlang 28.3.1 SDK named [erlangName], then the pages' model built afresh. */
    private fun markedOnErlang28(erlangName: String): Sdk {
        val erlang = register(SdkFixtures.erlangSdk(erlangName, install("28", "28.3.1")))
        val elixir = register(SdkFixtures.elixirSdk("Elixir 1.20.4-otp-29 (Erlang 28.3.1)", elixirInstall("1.20.4", "29")))
        SdkFixtures.commitPairing(elixir, erlang, namedByPlugin = true)
        SdksService.getInstance()!!.resetForTests()
        return elixir
    }

    /** [SdkFixtures.pairedInTable], then the pages' model built afresh. */
    private fun pairedInTable(name: String): Pair<Sdk, Sdk> =
        SdkFixtures.pairedInTable(name, add = ::register).also { SdksService.getInstance()!!.resetForTests() }

    /** An Erlang SDK [name] on [home], at [version], in the table, and the pages' model's copy of it, built afresh. */
    private fun erlangSdkCopy(name: String, home: String, version: String = ""): ProjectJdkImpl {
        register(SdkFixtures.erlangSdk(name, home).also { sdk -> SdkFixtures.commit(sdk) { versionString = version } })
        SdksService.getInstance()!!.resetForTests()

        return model().findSdk(name) as ProjectJdkImpl
    }

    private fun pairedElixirSdkCopy(
        name: String,
        erlangHome: String = "/fake/erlang/${name.hashCode()}",
        elixirHome: String = "/fake/elixir/${name.hashCode()}",
    ): ProjectJdkImpl {
        val erlangSdk = register(SdkFixtures.erlangSdk("$name Erlang", erlangHome))
        val elixirSdk = register(SdkFixtures.elixirSdk(name, elixirHome))
        SdkFixtures.commitPairing(elixirSdk, erlangSdk)
        SdksService.getInstance()!!.resetForTests()

        return model().findSdk(name) as ProjectJdkImpl
    }

    /**
     * [block], with any write action it starts on this thread thrown: the card panel resets inside a read action, where
     * one throws in production, but the test EDT's write-intent lock lets it through.
     */
    @Suppress("JetBrainsInternalApiUsage")
    private fun <T> withoutWriteActions(block: () -> T): T {
        val allow = IdeEventQueue.getInstance().threadingSupport.prohibitWriteActionsInside()
        // The EDT is shared with every later test.
        try {
            return block()
        } finally {
            allow()
        }
    }

    private fun model() = SdksService.getInstance()!!.getModel()

    private fun history() = History(object : Place.Navigator {})

    private fun register(sdk: Sdk): Sdk = SdkFixtures.register(sdk, testRootDisposable)

    @Suppress("ObsoleteDispatchersEdt") // The model access `Dispatchers.UI` refuses is what the block needs.
    private fun <T> onEdt(block: () -> T): T =
        runBlocking { withTimeout(TIMEOUT) { withContext(Dispatchers.EDT) { block() } } }

    /** `Dispatchers.UI` refuses every lock, so [block] fails on the first model access it makes. */
    private fun withoutModelAccess(block: () -> Unit): Throwable? =
        runBlocking { withTimeout(TIMEOUT) { withContext(Dispatchers.UI) { runCatching(block).exceptionOrNull() } } }

    private fun describe(failure: Throwable?): String =
        generateSequence(failure) { it.cause }.joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }

    private companion object {
        val TIMEOUT = 30.seconds
    }
}
