package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.SdkTypeId
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.roots.ui.configuration.SdkListModelBuilder
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.testFramework.common.runAll
import org.elixir_lang.Icons
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.wslCompat
import javax.swing.JPanel
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.intellij.erlang.sdk.ErlangSdkType as IntellijErlangSdkType

/** An Erlang SDK added on its own, as SDKs' + adds one: no Elixir SDK is asked for, and no dialog shows. */
class ErlangOnItsOwnTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val asked = Asked()
    private val model: ProjectSdksModel get() = ProjectStructureConfigurable.getInstance(project).projectJdksModel
    private val parent = JPanel()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        asked.recordMessages(testRootDisposable)
        model.reset(project)
    }

    override fun tearDown() = runAll(
        { model.reset(project) },
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheTypeAnswersTheBeamIcon() {
        assertSame(Icons.BEAM_LANGUAGE, ErlangSdkType.instance.icon)
    }

    fun testTheAddActionsListThePluginsErlangTypeAlone() {
        assertEquals(listOf<SdkTypeId>(ErlangSdkType.instance), erlangTypesToAdd())
    }

    fun testTheAddActionsListBothErlangTypesWithIntellijErlang() {
        val intellijErlang = IntellijErlangSdkType()
        SdkType.EP_NAME.point.registerExtension(intellijErlang, testRootDisposable)

        assertEquals(setOf<SdkTypeId>(ErlangSdkType.instance, intellijErlang), erlangTypesToAdd().toSet())
    }

    fun testAnErlangFromDiskIsAddedWithNoDialog() {
        val home = install("27", "27.3.4")
        ScriptedFileChooserFactory(asked, home).install(testRootDisposable)
        val made = mutableListOf<Sdk>()

        model.doAdd(parent, ErlangSdkType.instance) { made += it }
        SdkFixtures.settle()

        assertEquals(listOf("home"), asked.events)
        assertEquals(1, made.size)
        assertTrue(wslCompat.pathsEqualWslAware(home, made.single().homePath!!))
        assertEquals(made, erlangsInTheModel())
    }

    fun testCancelOfTheFolderChooserMakesNothing() {
        ScriptedFileChooserFactory(asked).install(testRootDisposable)
        val before = model.projectSdks.keys.toSet()

        model.doAdd(parent, ErlangSdkType.instance) { fail("made $it") }
        SdkFixtures.settle()

        assertEquals(listOf("home"), asked.events)
        assertEquals(before, model.projectSdks.keys.toSet())
    }

    fun testADetectedErlangIsAddedWithNoDialog() {
        val home = install("27", "27.3.4")
        val made = mutableListOf<Sdk>()

        model.addSdk(ErlangSdkType.instance, home) { made += it }
        SdkFixtures.settle()

        assertEquals(emptyList<String>(), asked.events)
        assertEquals(1, made.size)
        assertTrue(wslCompat.pathsEqualWslAware(home, made.single().homePath!!))
        assertEquals(made, erlangsInTheModel())
    }

    /** The Erlang SDK types an SDK field over Project Structure's model offers to add. */
    private fun erlangTypesToAdd(): List<SdkTypeId> =
        SdkListModelBuilder(project, model, null, null, null).run {
            reloadActions()
            buildModel().items
        }
            .filterIsInstance<SdkListItem.ActionItem>()
            .filter { it.role == SdkListItem.ActionRole.ADD }
            .map { it.action.sdkType }
            .filter { it === ErlangSdkType.instance || it is IntellijErlangSdkType }

    private fun erlangsInTheModel(): List<Sdk> = model.projectSdks.values.filter { it.sdkType === ErlangSdkType.instance }
}
