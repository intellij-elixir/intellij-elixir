package org.elixir_lang.mix.project._import.step

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.mix.runner.ImportTasks
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.PlannedModule
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.picking
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.trustFolder
import org.elixir_lang.trust.untrusted
import org.elixir_lang.trust.withTrustCheck
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JCheckBox
import javax.swing.JTextField

/** The Mix project root the import's Root page imports from, and whether it fetches the root's dependencies. */
class RootTest : HeavyTestCase() {
    private val builder = Builder()
    private val tasks = RecordedTasks()
    private lateinit var sdk: Sdk

    override fun setUp() {
        super.setUp()
        ApplicationManager.getApplication().replaceService(ImportTasks::class.java, tasks, testRootDisposable)
        sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Root Elixir", fakeHome("elixir/root")), testRootDisposable)
        builder.plannedSdks = picking(sdk)
    }

    override fun tearDown() {
        try {
            builder.cleanup()
        } finally {
            super.tearDown()
        }
    }

    /**
     * Project Structure's Import Module gives the wizard the open project's folder as its project file directory and
     * hands the folder chosen to the builder alone.
     */
    fun testImportModuleImportsTheFolderChosen() {
        val open = mixProject("open")
        val chosen = mixProject("chosen")
        val root = root(project, chosen, Path.of(open.path))

        root.updateStep()
        assertTrue(root.validate())

        assertEquals(listOf("chosen"), builder.list.map { it.name })
    }

    fun testWithNoProjectAnUntrustedRootFetchesNothingAndItsCheckboxIsDisabled() {
        val chosen = mixProject("chosen")
        val root = root(null, chosen)

        untrusted(chosen.toNioPath()) { assertFetches(root, false) }
    }

    fun testTheFetchRunsOnTheSdkTheRootsRowInherits() {
        builder.plannedSdks = PlannedSdks(sdk, mapOf(PlannedModule("chosen", null) to RowPick.Inherit), sdk, null)
        val root = root(null, mixProject("chosen"))

        assertFetches(root, true)

        assertEquals(listOf(sdk), tasks.sdks)
    }

    fun testWithNoProjectATrustedRootFetches() = withTrustCheck {
        val chosen = mixProject("chosen")
        trustFolder(chosen.toNioPath())

        assertFetches(root(null, chosen), true)
    }

    /** The checkbox reads the folder as given, as the platform does: a link's own trust, not its target's. */
    fun testWithNoProjectATrustedLinkToAnUntrustedFolderFetches() {
        val target = mixProject("target")
        val links = tempDir.createVirtualDir("links")
        val root = root(null, link(links, "link", target))

        untrusted(target.toNioPath()) {
            trustFolder(links.toNioPath())
            assertFetches(root, true)
        }
    }

    fun testWithNoProjectALinkInAnUntrustedFolderToATrustedOneFetchesNothingAndItsCheckboxIsDisabled() {
        val target = mixProject("target")
        val untrustedFolder = tempDir.createVirtualDir("untrusted")
        val root = root(null, link(untrustedFolder, "link", target))

        untrusted(untrustedFolder.toNioPath()) {
            trustFolder(target.toNioPath())
            assertFetches(root, false)
        }
    }

    /** Next fetches in the folder it imports, which a `..` after a link takes out of the link. */
    fun testWithNoProjectALinkThenDotDotFetchesInTheFolderItImports() {
        val target = mixProject("target")
        val links = tempDir.createVirtualDir("links")
        link(links, "link", VfsTestUtil.createDir(target, "child"))
        val root = root(null, target)
        val text = "${links.path}/link/.."

        root.rootField.text = text

        untrusted(links.toNioPath()) {
            trustFolder(target.toNioPath())
            assertTrue(root.validate())
        }
        val imported = LocalFileSystem.getInstance().refreshAndFindFileByPath(text)!!
        assertEquals(listOf(imported.path), tasks.workingDirectories)
    }

    /** A root no path can name disables the checkbox, and Next refuses it, with nothing thrown. */
    fun testWithNoProjectAnUnparseableRootFetchesNothing() {
        val root = root(null, mixProject("chosen"))

        root.rootField.text = "\u0000"

        assertFalse("the checkbox is enabled", root.depsCheckbox.isEnabled)
        assertFalse(root.validate())
        assertEquals("task runs", 0, tasks.workingDirectories.size)
    }

    /** A folder outside the open project is fetched in once the project is trusted. */
    fun testInATrustedProjectAnUntrustedRootFetches() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val chosen = mixProject("chosen")
        val root = root(project, chosen)

        untrusted(chosen.toNioPath()) {
            root.updateStep()
            assertTrue(root.validate())
        }

        assertEquals(listOf(0, 1), listOf(question.asked, tasks.workingDirectories.size))
    }

    fun testInAnUntrustedProjectStayingInSafeModeFetchesNothing() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val root = root(project, mixProject("chosen"))

        untrusted(project) {
            root.updateStep()
            root.validate()
        }

        assertEquals(listOf(1, 0), listOf(question.asked, tasks.workingDirectories.size))
    }

    /** The Root page in a wizard for [project] importing [chosen], working in [directory]. */
    private fun root(project: Project?, chosen: VirtualFile, directory: Path = Path.of(chosen.path)): Root {
        val context = WizardContext(project, Disposer.newDisposable(testRootDisposable))
        context.setProjectFileDirectory(directory, true)
        context.projectBuilder = builder
        builder.fileToImport = chosen.path
        return Root(context)
    }

    /** Asserts that [root]'s checkbox is enabled, and that Next runs its tasks once, exactly when it [fetches]. */
    private fun assertFetches(root: Root, fetches: Boolean) {
        root.updateStep()
        assertEquals("the checkbox is enabled", fetches, root.depsCheckbox.isEnabled)
        assertTrue(root.validate())
        assertEquals("task runs", if (fetches) 1 else 0, tasks.workingDirectories.size)
    }

    private val Root.depsCheckbox: JCheckBox get() = UIUtil.findComponentsOfType(component, JCheckBox::class.java).single()

    private val Root.rootField: JTextField get() = UIUtil.findComponentsOfType(component, JTextField::class.java).single()

    /** A link named [name] in [folder] to [target]. */
    private fun link(folder: VirtualFile, name: String, target: VirtualFile): VirtualFile {
        val link = Files.createSymbolicLink(folder.toNioPath().resolve(name), target.toNioPath())
        return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(link)!!
    }

    private fun mixProject(name: String): VirtualFile {
        val root = tempDir.createVirtualDir(name)
        mixExs(root, name)
        return root
    }

    /** Records the folder and the SDK of each of the import's task runs, and runs none. */
    private class RecordedTasks : ImportTasks() {
        val workingDirectories = CopyOnWriteArrayList<String>()
        val sdks = CopyOnWriteArrayList<Sdk>()

        override fun run(toolManagerEnvironment: ToolManagerEnvironmentResolver?, workingDirectory: String, sdk: Sdk, start: ProcessStart) {
            workingDirectories.add(workingDirectory)
            sdks.add(sdk)
        }
    }
}
