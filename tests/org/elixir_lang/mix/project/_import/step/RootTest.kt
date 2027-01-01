package org.elixir_lang.mix.project._import.step

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.UIUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project._import.ImportWizard
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.trust.untrusted
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JTextField

/** The Mix project root the import's Root page imports from, and the trust it records for it. */
class RootTest : HeavyTestCase() {
    private val builder = Builder()

    /** In a folder of its own, whose parent holds nothing else, so that an import of the parent finds only this test's Mix projects. */
    override fun getProjectDirOrFile(isDirectoryBasedProject: Boolean): Path =
        Files.createDirectories(tempDir.newPath().resolve("project")).resolve(super.getProjectDirOrFile(isDirectoryBasedProject).fileName)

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
        val root = root(project, chosen, open.path)

        root.updateStep()
        assertTrue(root.validate())

        assertEquals(listOf("chosen"), builder.list.map { it.name })
    }

    fun testAnUnparseableRootIsRefused() {
        val root = root(null, mixProject("chosen"))

        root.rootField.text = "\u0000"

        assertFalse(root.validate())
    }

    fun testAddingToATrustedProjectRecordsTheFolder() {
        val chosen = mixProject("chosen")
        val root = root(project, chosen)

        untrusted(chosen.toNioPath()) {
            root.updateStep()

            assertTrue(isTrusted(chosen))
        }
    }

    fun testAChangedRootIsRecordedOnNext() {
        val opened = mixProject("opened")
        val target = mixProject("target")
        val changed = linkedMapOf("a folder" to mixProject("changed"), "a link" to link(target))

        for ((form, folder) in changed) {
            val root = root(project, opened).apply { updateStep() }
            untrusted(folder.toNioPath()) {
                root.rootField.text = folder.path
                assertTrue(root.validate())

                assertTrue(form, isTrusted(folder))
            }
        }

        untrusted(target.toNioPath()) {
            val root = root(project, opened).apply { updateStep() }
            root.rootField.text = "${target.path}/missing"

            assertFalse(root.validate())

            assertFalse("a folder that isn't there", TrustedProjects.isProjectTrusted(target.toNioPath().resolve("missing")))
        }
    }

    /** The test's own project is open meanwhile. */
    fun testCreatingAProjectRecordsNoTrust() {
        val chosen = mixProject("chosen")
        val other = mixProject("other")
        val root = root(null, chosen)

        untrusted(chosen.toNioPath()) {
            untrusted(other.toNioPath()) {
                root.updateStep()
                assertTrue(root.validate())
                root.rootField.text = other.path
                assertTrue(root.validate())

                assertEquals(listOf(false, false), listOf(chosen, other).map(::isTrusted))
            }
        }
    }

    fun testTypingARootRecordsNothing() {
        val typed = mixProject("typed")
        val root = root(project, mixProject("chosen")).apply { updateStep() }

        untrusted(typed.toNioPath()) {
            root.rootField.text = typed.path

            assertFalse(isTrusted(typed))
        }
    }

    fun testInAnUntrustedProjectNothingIsRecordedAndNoPinsAreRead() {
        val toolManager = FakeToolManager().install(testRootDisposable).apply { pinsTheOffer() }
        val own = getOrCreateProjectBaseDir()

        mixExs(own, "own")
        mixExs(own.parent, "parent")
        for ((where, folder) in listOf("its own folder" to own, "its parent" to own.parent, "a folder outside" to mixProject("outside"))) {
            untrusted(folder.toNioPath()) {
                untrusted(project) {
                    val row = ImportWizard(project, folder, testRootDisposable, builder).showRows().moduleRows.first()
                    SdkFixtures.waitUntil("the folder's check has ended") { row.check?.isCompleted == true }

                    assertEquals(where, listOf(false, false), listOf(isTrusted(folder), TrustedProjects.isProjectTrusted(project)))
                    assertEquals(where, emptyList<Path>(), toolManager.asked)
                }
            }
        }
    }

    /** The Root page in a wizard for [project] importing [chosen], working in [directory]. */
    private fun root(project: Project?, chosen: VirtualFile, directory: String = chosen.path): Root =
        ImportWizard(project, chosen, testRootDisposable, builder, directory).root

    private val Root.rootField: JTextField get() = UIUtil.findComponentsOfType(component, JTextField::class.java).single()

    /** A link to [target], in a folder of its own. */
    private fun link(target: VirtualFile): VirtualFile {
        val link = Files.createSymbolicLink(tempDir.createVirtualDir("links").toNioPath().resolve("link"), target.toNioPath())
        return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(link)!!
    }

    private fun isTrusted(folder: VirtualFile): Boolean = TrustedProjects.isProjectTrusted(folder.toNioPath())

    private fun mixProject(name: String): VirtualFile {
        val root = tempDir.createVirtualDir(name)
        mixExs(root, name)
        return root
    }
}
