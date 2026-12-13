package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.wsl.wslCompat
import java.util.function.Consumer
import javax.swing.JPanel
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** Adding an Elixir SDK through `ProjectSdksModel.doAdd`, as both families' SDK pages and every SDK combo's Add do. */
class ElixirSdkAddTest : PlatformTestCase() {
    private val asked = Asked()
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var elixirHome: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        elixirHome = elixirInstall("1.18.4", "27")
        asked.recordMessages(testRootDisposable)
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testPathSetupKeepsTheMarkerAndTheSuppressFlag() {
        val erlang = registeredErlang("Add set up Erlang", "27.3.4")
        val elixirSdk = SdkFixtures.register(SdkFixtures.elixirSdk("Add set up Elixir", elixirHome))
        // A pairing that no longer resolves, so the set-up pairs with the Erlang it is handed.
        SdkFixtures.commit(
            elixirSdk,
            SdkAdditionalData(SdkFixtures.erlangSdk("Add gone Erlang", "/fake/erlang/gone"), elixirSdk).apply {
                setNamedByPlugin(true)
                setSuppressOtpMismatchWarning(true)
            },
        )
        elixirSdk.putUserData(Type.ERLANG_SDK_KEY, erlang)

        ElixirSdkType.instance.setupSdkPaths(elixirSdk)

        val data = SdkFixtures.persistedElixirData(elixirSdk)!!
        assertEquals("precondition: paired with the Erlang handed", erlang.name, data.getErlangSdkName())
        assertTrue("the suppress flag", data.isSuppressOtpMismatchWarning())
        assertTrue("the marker", data.isNamedByPlugin())
    }

    fun testAnAddMakesTheSdkUnpairedWithTheTypesOwnName() {
        val model = model(registeredErlang("Add unasked Erlang", "27.3.4"))
        homes(elixirHome)
        val tableBefore = ProjectJdkTable.getInstance().allJdks.toSet()

        val elixirSdk = addedSdk(model)

        assertEquals("the new SDK's page pairs it", listOf("home"), asked.events)
        assertTrue(wslCompat.pathsEqualWslAware(elixirHome, elixirSdk.homePath))
        assertNull(elixirSdk.sdkAdditionalData)
        assertEquals("Elixir 1.18.4-otp-27", elixirSdk.name)
        assertEquals(tableBefore, ProjectJdkTable.getInstance().allJdks.toSet())
    }

    fun testASecondSdkOnAnInstallGetsTheUniqueName() {
        val model = model()
        model.addSdk(ProjectJdkImpl("Elixir 1.18.4-otp-27", ElixirSdkType.instance, elixirHome, null))
        homes(elixirHome)

        val elixirSdk = addedSdk(model)

        assertEquals(listOf("home"), asked.events)
        assertEquals("Elixir 1.18.4-otp-27 (2)", elixirSdk.name)
    }

    fun testOnASmallIdeAnAddOutsideSettingsIsUnpaired() {
        SdkFixtures.asSmallIde(testRootDisposable)
        val model = model(registeredErlang("Add small IDE Erlang", "27.3.4"))
        homes(elixirHome)

        val elixirSdk = addedSdk(model)

        assertEquals(listOf("home"), asked.events)
        assertNull(elixirSdk.sdkAdditionalData)
    }

    fun testCancellingTheElixirSetupProgressAddsNothing() {
        val model = model()
        homes(elixirHome)
        val modelBefore = model.projectSdks.keys.toSet()
        val tableBefore = ProjectJdkTable.getInstance().allJdks.toSet()

        // What the platform's callback does when its "Configuring SDK" progress is cancelled: adds nothing.
        ElixirSdkType.instance.showCustomCreateUI(model, JPanel(), null, Consumer {})

        assertEquals(modelBefore, model.projectSdks.keys.toSet())
        assertEquals(tableBefore, ProjectJdkTable.getInstance().allJdks.toSet())
    }

    /** Every home chooser picks the next of [homes]. */
    private fun homes(vararg homes: String) {
        ScriptedFileChooserFactory(asked, *homes).install(testRootDisposable)
    }

    /** The SDK the platform's callback was handed. */
    private fun addedSdk(model: ProjectSdksModel): Sdk {
        var added: Sdk? = null
        model.doAdd(JPanel(), ElixirSdkType.instance) { added = it }
        return added ?: throw AssertionError("the callback was handed no Elixir SDK")
    }
}
