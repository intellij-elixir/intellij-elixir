package org.elixir_lang.sdk.choice

import com.intellij.ide.actions.ShowSettingsUtilImpl
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.UiInterceptors
import org.elixir_lang.facet.SdksService
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.NoProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.ProjectStructureSdkPage
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import java.awt.Component
import javax.swing.JPanel

/** An SDK's page opened over the default project, as with no project open. */
class DefaultProjectSdkPageTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    /**
     * The SDK dialog opened over the default project on a saved SDK, as a notice's Edit SDK... does with no project open,
     * lists that SDK and the Erlang SDKs.
     */
    fun testAPageOpenedOnASavedSdkHoldsItAndTheErlangSdks() {
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        val (elixir, erlang) = SdkFixtures.registerPaired("Saved", erlangHome, elixirHome, testRootDisposable)
        var listed: List<String>? = null
        UiInterceptors.registerPossible(
            testRootDisposable,
            object : UiInterceptors.UiInterceptor<ProjectStructureSdkPage.SdkDialog>(ProjectStructureSdkPage.SdkDialog::class.java) {
                override fun doIntercept(component: ProjectStructureSdkPage.SdkDialog) {
                    SdkFixtures.settle()
                    listed = component.listed
                    component.close(DialogWrapper.CANCEL_EXIT_CODE)
                }
            },
        )

        ProjectStructureSdkPage().editInSdkDialog(ProjectManager.getInstance().defaultProject, elixir, JPanel(), made = false)

        assertContainsElements(checkNotNull(listed), elixir.name, erlang.name)
    }

    /**
     * On a small IDE, the Elixir SDKs page opened on a saved SDK, as a notice's Edit SDK... does with no project open,
     * holds that SDK and the Erlang SDKs in the model the SDK pages share.
     */
    fun testASmallIdePageOpenedOnASavedSdkHoldsItAndTheErlangSdks() {
        SdkFixtures.asSmallIde(testRootDisposable)
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        val (elixir, erlang) = SdkFixtures.registerPaired("Shared", erlangHome, elixirHome, testRootDisposable)
        val service = checkNotNull(SdksService.getInstance())
        service.resetForTests()
        Disposer.register(testRootDisposable, service::resetForTests)
        var held: List<String>? = null
        val settings = object : ShowSettingsUtilImpl() {
            override fun editConfigurable(parent: Component?, configurable: Configurable, advancedInitialization: Runnable?): Boolean {
                held = service.getModel().projectSdks.keys.map(Sdk::getName)
                return false
            }
        }
        ApplicationManager.getApplication().replaceService(ShowSettingsUtil::class.java, settings, testRootDisposable)

        NoProjectStructureSdkPage().editInSdkDialog(ProjectManager.getInstance().defaultProject, elixir, JPanel(), made = false)

        assertContainsElements(checkNotNull(held) { "no page opened" }, elixir.name, erlang.name)
    }

    /**
     * On a small IDE, once the Elixir SDKs page has opened on a saved SDK, an SDK the table later gains enters the model the
     * SDK pages share.
     */
    fun testASmallIdeSharedModelTakesInWhatTheTableGainsAfterAPageOpened() {
        SdkFixtures.asSmallIde(testRootDisposable)
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        val laterHome = install("26", "26.2.5")
        val (elixir, _) = SdkFixtures.registerPaired("Gaining", erlangHome, elixirHome, testRootDisposable)
        val service = checkNotNull(SdksService.getInstance())
        service.resetForTests()
        Disposer.register(testRootDisposable, service::resetForTests)
        val settings = object : ShowSettingsUtilImpl() {
            override fun editConfigurable(parent: Component?, configurable: Configurable, advancedInitialization: Runnable?) = false
        }
        ApplicationManager.getApplication().replaceService(ShowSettingsUtil::class.java, settings, testRootDisposable)
        NoProjectStructureSdkPage().editInSdkDialog(ProjectManager.getInstance().defaultProject, elixir, JPanel(), made = false)
        val later = SdkFixtures.erlangSdk("Gaining later Erlang", laterHome)

        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(later, testRootDisposable) }
        SdkFixtures.settle()
        SdkFixtures.waitForRegistrationFills()

        assertContainsElements(service.getModel().projectSdks.keys.map(Sdk::getName), later.name)
    }
}
