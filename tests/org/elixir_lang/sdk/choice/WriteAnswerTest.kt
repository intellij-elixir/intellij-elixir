package org.elixir_lang.sdk.choice

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.testFramework.common.runAll
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.configureAndWait
import org.mockito.Mockito
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JPanel
import kotlin.io.path.readText

/** What the chooser's answer writes. */
class WriteAnswerTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
        // As a module IntelliJ IDEA creates; a test module has no SDK entry.
        ModuleRootModificationUtil.setSdkInherited(module)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    private fun elixir(name: String): Sdk = SdkFixtures.register(SdkFixtures.elixirSdk(name, fakeHome("elixir/$name")), testRootDisposable)

    private fun inheritingModule(name: String): Module = createModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) }

    /** Writes [sdk] to each of [modules], as rows that pick it do. */
    private fun write(sdk: Sdk, vararg modules: Module) =
        writeAnswer(project, SdkRowsAnswer(null, modules.associateWith { RowPick.Own(sdk) }, null))

    private fun projectJdk(): Sdk = SdkFixtures.projectJdk(project, "Written JDK", testRootDisposable)

    fun testOkWritesThePickToEveryModule() {
        val pick = elixir("Written pick")
        val other = inheritingModule("Written other module")

        write(pick, module, other)

        assertSame(pick, ProjectRootManager.getInstance(project).projectSdk)
        assertSame(pick, ModuleRootManager.getInstance(module).sdk)
        assertSame(pick, ModuleRootManager.getInstance(other).sdk)
    }

    fun testAModuleInheritingAProjectJdkKeepsIt() {
        val jdk = projectJdk()
        val java = inheritingModule("Written Java module")
        val pick = elixir("Written pick")

        write(pick, module)

        assertSame(pick, ProjectRootManager.getInstance(project).projectSdk)
        assertSame(jdk, ModuleRootManager.getInstance(java).sdk)
    }

    fun testAFacetModuleInheritingAProjectJdkKeepsIt() {
        val jdk = projectJdk()
        val facetModule = SdkFixtures.inheritingFacetModule(createModule("Written facet module"))

        write(elixir("Written pick"), module)

        assertFalse(ModuleRootManager.getInstance(facetModule).isSdkInherited)
        assertSame(jdk, ModuleRootManager.getInstance(facetModule).sdk)
    }

    fun testWithNoProjectSdkNoOtherModuleIsGivenAnEntry() {
        val other = inheritingModule("Written other module")

        write(elixir("Written pick"), module)

        assertTrue(ModuleRootManager.getInstance(other).isSdkInherited)
    }

    fun testThePickIsNeverPaired() {
        val unpaired = elixir("Written unpaired")
        SdkFixtures.register(SdkFixtures.erlangSdk("Written Erlang", fakeHome("erlang/27.3.4")), testRootDisposable)

        write(unpaired, module)

        assertNull(storedErlangName(unpaired))
    }

    fun testAPickForModulesNotYetAddedIsSavedOnceTheyAre() {
        val (model, added) = pickForAModuleNotYetAdded()
        assertFalse("saved before the module is added", isTheOtherChangeSaved())

        WriteAction.run<Throwable> { model.commit() }

        SdkFixtures.waitUntil("the added module's file names the pick") { namesThePick(added) }
    }

    fun testAPickForModulesNeverAddedSavesNothing() {
        val (model, _) = pickForAModuleNotYetAdded()

        WriteAction.run<Throwable> { model.dispose() }

        assertFalse("saved", isTheOtherChangeSaved())
    }

    /** Writes a pick for a module in a model not yet committed, beside a change to [module] that any save would write. */
    private fun pickForAModuleNotYetAdded(): Pair<ModifiableModuleModel, Module> {
        val pick = elixir(PICK)
        ModuleRootModificationUtil.setModuleSdk(module, pick)
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val added = model.newModule(tempDir.newPath("added.iml"), ELIXIR_MODULE_TYPE_ID)

        write(pick, added)

        return model to added
    }

    private fun isTheOtherChangeSaved(): Boolean {
        dispatchForAWhile()
        return namesThePick(module)
    }

    private fun namesThePick(module: Module): Boolean = Path.of(moduleFilePath(module)).let { Files.exists(it) && PICK in it.readText() }

    fun testTheEntriesHeldAreConfiguredOverTheWindowTheChooserOpenedOver() {
        val pins = toolManager.pins(elixirInstall("1.18.4", "27"), null)
        // No Erlang is pinned, so the new SDK's page opens.
        val page = ScriptedSdkDialog(save = null).install(testRootDisposable)
        val window = Mockito.mock(Window::class.java)
        var open = true
        val parent = object : JPanel() {
            override fun getParent(): Container? = if (open) window else null
        }
        val chooser = SdkChoice { _, _, _, _, _, _ ->
            open = false
            SdkRowsAnswer(null, emptyMap(), null, use = ToolManagerUseAnswer(toolManager, environment = false, listOf(PinsTarget.OfModule(module, pins))))
        }

        chooser.ask(project, listOf(module), parent)
        configureAndWait(project)

        assertEquals(listOf<Component>(window), page.parents)
    }

    private companion object {
        const val PICK = "Written pick"
    }
}
