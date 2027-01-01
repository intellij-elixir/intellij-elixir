package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.codePathsUnder
import org.elixir_lang.sdk.SdkFixtures.paths
import org.elixir_lang.sdk.SdkFixtures.register
import org.elixir_lang.sdk.SdkFixtures.settle
import org.elixir_lang.sdk.erlang_dependent.EditorLists
import org.elixir_lang.sdk.erlang_dependent.ProjectStructureFake
import org.elixir_lang.sdk.erlang_dependent.commitEditorListsAsOkDoes
import org.elixir_lang.sdk.erlang_dependent.homeField
import org.elixir_lang.sdk.erlang_dependent.install
import com.intellij.openapi.projectRoots.AdditionalDataConfigurable as PageConfigurable
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

/**
 * The plugin's Erlang SDK page, at an Apply after its home moved: the Erlang SDK takes the new home's paths and version,
 * though IntelliJ IDEA's browse set none of them up (IDEA-396709), and the Elixir SDKs on it follow.
 */
class ErlangPageHomeTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val closing = mutableListOf<() -> Unit>()

    private lateinit var erlangA: String
    private lateinit var erlangB: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdksService.getInstance()!!.resetForTests()
        erlangA = install("27", "27.3.4")
        erlangB = install("28", "28.3.1")
    }

    override fun tearDown() = runAll(
        { closing.asReversed().forEach { it() } },
        { table.restore() },
        { SdksService.getInstance()!!.resetForTests() },
        { super.tearDown() },
    )

    fun testAnApplyAfterTheHomeMovedSetsUpItsPathsAndVersion() {
        val page = openMoved()

        page.configurable.apply()

        val roots = page.copy.rootProvider.getFiles(OrderRootType.CLASSES)
        assertFalse("CLASSES under the new home", SdkFixtures.pathsUnder(roots, erlangB).isEmpty())
        assertEquals("CLASSES under the old home", emptyList<String>(), SdkFixtures.pathsUnder(roots, erlangA))
        for (type in listOf(OrderRootType.CLASSES, OrderRootType.SOURCES)) {
            assertEquals("the editor's $type list", paths(page.copy.rootProvider.getFiles(type)), paths(page.lists.getRoots(type)))
        }
        assertEquals("the new home's version", ErlangSdkType.instance.getVersionString(erlangB), page.copy.versionString)
    }

    /** Through IntelliJ IDEA's own editor, as Project Structure's Apply runs it after the browse threw, then the model's. */
    fun testTheElixirSdksOnItTakeTheNewHomesCodePaths() {
        ProjectStructureFake.install(project, testRootDisposable)
        val (e, p) = SdkFixtures.pairedInTable("P", erlangHomePath = erlangA, erlangName = "E")
        val model = model()
        val editor = SdkFixtures.openEditor(project, model, model.projectSdks.getValue(e))
        closing += editor::disposeUIResources
        val component = editor.createComponent()!!

        homeField(component).text = erlangB
        editor.apply()
        editor.apply()
        model.apply()
        settle()

        assertFalse("E's code paths under the new home", codePathsUnder(e, erlangB).isEmpty())
        assertEquals("E's code paths under the old home", emptyList<String>(), codePathsUnder(e, erlangA))
        SdkFixtures.assertCodePathsFollowed(p, e, erlangA)
    }

    fun testARootAddedAfterTheMovedHomesApplyIsKept() {
        val page = openMoved()
        page.configurable.apply()
        val added = SdkFixtures.addedRoot()

        page.lists.addRoot(added, OrderRootType.CLASSES)
        commitEditorListsAsOkDoes(page.copy, page.lists)
        page.configurable.apply()

        assertTrue(added in page.copy.rootProvider.getFiles(OrderRootType.CLASSES))
    }

    /** The small IDEs' browse sets the new home's paths up and says so, so a root added after it is the user's. */
    fun testARootAddedAfterABrowseThatSetTheHomeUpIsKept() {
        val page = open()
        SdkFixtures.moveHome(page.copy, erlangB)
        page.model.multicaster.sdkHomeSelected(SdkFixtures.erlangSdk(page.copy.name, erlangB), erlangB)
        val added = SdkFixtures.addedRoot()

        SdkFixtures.commit(page.copy) { addRoot(added, OrderRootType.CLASSES) }
        page.configurable.apply()

        assertTrue(added in page.copy.rootProvider.getFiles(OrderRootType.CLASSES))
    }

    /** IntelliJ IDEA's browse set nothing up, so the editor's lists still hold Erlang A's paths when the user adds a root. */
    fun testARootAddedAfterABrowseThatSetNothingUpIsKept() {
        val page = open()
        val added = SdkFixtures.addedRoot()

        SdkFixtures.commit(page.copy) {
            homePath = erlangB
            addRoot(added, OrderRootType.CLASSES)
        }
        page.configurable.apply()

        val roots = page.copy.rootProvider.getFiles(OrderRootType.CLASSES)
        assertTrue("the added root", added in roots)
        assertFalse("CLASSES under the new home", SdkFixtures.pathsUnder(roots, erlangB).isEmpty())
        assertEquals("CLASSES under the old home", emptyList<String>(), SdkFixtures.pathsUnder(roots, erlangA))
        assertTrue("the editor's list", added in page.lists.getRoots(OrderRootType.CLASSES))
    }

    fun testAnApplyWithTheHomeUnchangedKeepsAnAddedRoot() {
        val page = open()
        val added = SdkFixtures.addedRoot()

        SdkFixtures.commit(page.copy) { addRoot(added, OrderRootType.CLASSES) }
        page.configurable.apply()

        assertTrue(added in page.copy.rootProvider.getFiles(OrderRootType.CLASSES))
    }

    fun testARootAddedOnThePageIsUnappliedUntilTheCopyTakesIt() {
        val page = open()
        fun unapplied() = SdkPageEdits.of(page.model, page.copy)!!.unapplied
        assertFalse("as opened", unapplied())

        page.lists.addRoot(SdkFixtures.addedRoot(), OrderRootType.CLASSES)
        assertTrue("added on the page", unapplied())

        commitEditorListsAsOkDoes(page.copy, page.lists)
        page.configurable.apply()
        assertFalse("applied", unapplied())
    }

    private class Page(val model: ProjectSdksModel, val configurable: PageConfigurable, val copy: Sdk, val lists: SdkModificator)

    private fun model(): ProjectSdksModel =
        ProjectSdksModel().apply { reset(project) }.also { closing += it::disposeUIResources }

    /** E's page, saved at Erlang A with its paths set up, built as `SdkEditor` builds it, over a modificator standing for its lists. */
    private fun open(): Page {
        val e = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("E", erlangA)))
        val model = model()
        val copy = model.projectSdks.getValue(e)
        val lists = EditorLists(copy.sdkModificator)
        val configurable = (copy.sdkType as SdkType).createAdditionalDataConfigurable(model, lists)!!
        configurable.setSdk(copy)
        configurable.createComponent()
        configurable.reset()
        closing += configurable::disposeUIResources
        return Page(model, configurable, copy, lists)
    }

    /** [open], its copy then committed as `SdkEditor.apply` leaves it after IntelliJ IDEA's browse to Erlang B: B's home, A's paths and version. */
    private fun openMoved(): Page = open().also { page ->
        assertFalse("the two homes' versions differ", page.copy.versionString == ErlangSdkType.instance.getVersionString(erlangB))
        page.lists.homePath = erlangB
        SdkFixtures.commit(page.copy) { homePath = erlangB }
    }
}
