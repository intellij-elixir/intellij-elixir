package org.elixir_lang.ui.open

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.FileEditorManager
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.framework.core.ClassRef
import org.elixir_lang.ui.framework.core.LocalFileSystemRef
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.sdk_choice.cancelDialogs
import org.elixir_lang.ui.sdk_choice.mixAppFiles
import org.elixir_lang.ui.sdk_choice.stageSources
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.answerWhereToOpen
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.dialogShown
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.projectAt
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * File > Open of a Mix project, its folder or its `mix.exs`, on IntelliJ IDEA and on PyCharm. `mix.exs` asks whether to
 * open it as a project or a file. A new project gets a module named after its OTP app, whose `.iml` is beside `mix.exs`,
 * and on IntelliJ IDEA Mix's build output and no project output. A project with its `.idea` opens as it was. No modal
 * shows but the file chooser, that question and the where-to-open question.
 */
class MixOpenerTest {
    private val rows = Rows()

    @Test
    fun `on IntelliJ IDEA`() {
        launchIdea("MixOpenerTest-idea") { _ -> Opens(this, rows, idea = true).all() }
        rows.assertAllHeld()
    }

    @Test
    fun `on PyCharm`() {
        launchPyCharm("MixOpenerTest-pycharm") { _ -> Opens(this, rows, idea = false).all() }
        rows.assertAllHeld()
    }

    /** One launch's rows. */
    private class Opens(private val driver: Driver, private val rows: Rows, private val idea: Boolean) {
        /** PyCharm's start project, which it shows in place of a welcome screen; null on IntelliJ IDEA. */
        private val startProject: String? = if (idea) null else with(driver) {
            waitFor("the start project", 2.minutes) { getOpenProjects().isNotEmpty() }
            getOpenProjects().first().getBasePath()
        }

        fun all() {
            row("the folder", stageSources("folder/one", mixAppFiles("one")), app = "one", onMixExs = null)
            val asProject = stageSources("as-project/one", mixAppFiles("one"))
            row("Open as Project", asProject, app = "one", onMixExs = Button.PROJECT)
            row("Open as File", stageSources("as-file/one", mixAppFiles("one")), app = "one", onMixExs = Button.FILE)
            row("Cancel", stageSources("cancel/one", mixAppFiles("one")), app = "one", onMixExs = Button.CANCEL)
            row("its .idea", asProject, app = "one", onMixExs = Button.PROJECT)
            row("two-words", stageSources("two-words", mixAppFiles("two_words")), app = "two_words", onMixExs = null)
        }

        /** File > Open of [folder], or of its `mix.exs` answered [onMixExs], whose one OTP app is [app]. */
        private fun row(row: String, folder: Path, app: String, onMixExs: Button?) = with(driver) {
            val watcher = WindowWatcher(this)
            runCatching {
                closeAllProjects(startProject)
                val opensProject = onMixExs?.opensProject != false
                watcher.start()
                fileOpen(if (onMixExs == null) folder else folder.resolve("mix.exs"))
                if (onMixExs != null) rows.check(row, "the project-file question is asked", answerQuestion(onMixExs))
                when (onMixExs?.opensProject) {
                    null, true -> projectRow(row, folder, app)
                    false -> nothingOpened(row, folder, onMixExs)
                }
                val modals = watcher.stop() - EXPECTED_MODALS
                rows.check(row, "no modal but the open's own: $modals", modals.isEmpty())
                closeAllProjects(startProject)
                if (opensProject) onDisk(row, folder, app)
            }.onFailure { failure ->
                runCatching { watcher.stop() }
                rows.fail(row, failure)
                runCatching { cancelDialogs(QUESTION_TITLE, CHOOSER_TITLE, FILE_CHOOSER_TITLE) }
            }
        }

        /**
         * The project opened at [folder]: one module, [app], with its `.iml` beside `mix.exs` and on disk before any close,
         * and IDEA's build settings.
         */
        private fun Driver.projectRow(row: String, folder: Path, app: String) {
            val project = waitNotNullOrNull {
                answerWhereToOpen()
                projectAt(folder)
            }
            rows.check(row, "a project opens at $folder", project != null)
            if (project == null) return
            waitForIndicators(project, 5.minutes)
            val modules = modules(project)
            rows.check(row, "one module, $app, its .iml beside mix.exs: $modules", modules == listOf(Module(app, folder.resolve("$app.iml"))))
            moduleFilesOnDisk(row, folder, app, "while it is open")
            if (idea) {
                val output = withReadAction { utility(CompilerProjectRef::class).getInstance(project)?.getCompilerOutputUrl() }
                rows.check(row, "no project output: $output", output == null)
                val build = moduleOutput(project)
                rows.check(row, "$app builds in Mix's _build: $build", build == folder.resolve("_build/dev/lib/$app/ebin"))
            }
        }

        /**
         * Open as File puts `mix.exs` in an editor and Cancel doesn't; neither opens a project or writes an `.idea`.
         */
        private fun Driver.nothingOpened(row: String, folder: Path, button: Button) {
            val mixExs = folder.resolve("mix.exs")
            if (button == Button.FILE) {
                rows.check(row, "mix.exs is in an editor", appears("mix.exs in an editor", 1.minutes) { mixExs in openTabs() })
            } else {
                Thread.sleep(15_000)
                rows.check(row, "mix.exs is in no editor", mixExs !in openTabs())
            }
            rows.check(row, "no project at $folder", projectAt(folder) == null)
            rows.check(row, "no .idea written", !folder.resolve(".idea").exists())
        }

        /** Once closed, the project's files on disk name [app]'s `.iml` beside `mix.exs`, and IDEA's has no project output. */
        private fun onDisk(row: String, folder: Path, app: String) {
            moduleFilesOnDisk(row, folder, app, "once closed")
            if (idea) {
                val miscXml = folder.resolve(".idea/misc.xml").takeIf(Path::exists)?.readText().orEmpty()
                rows.check(row, "misc.xml has no project output", "<output " !in miscXml)
            }
        }

        /** [app]'s `.iml` is on disk beside `mix.exs` at [moment], and `modules.xml` names it. */
        private fun moduleFilesOnDisk(row: String, folder: Path, app: String, moment: String) {
            val modulesXml = folder.resolve(".idea/modules.xml").takeIf(Path::exists)?.readText().orEmpty()
            rows.check(row, "$app.iml is on disk beside mix.exs $moment", folder.resolve("$app.iml").exists())
            rows.check(row, $$"modules.xml names $PROJECT_DIR$/$$app.iml $$moment", $$"$PROJECT_DIR$/$$app.iml\"" in modulesXml)
        }

        private fun waitNotNullOrNull(find: () -> Project?): Project? =
            if (appears("the project to open", 2.minutes) { find() != null }) find() else null
    }
}

private const val FILE_CHOOSER_TITLE = "Open File or Project"
private const val QUESTION_TITLE = "Open Project"

/** The modals an open may show: the file chooser, and the project-file and where-to-open questions. */
private val EXPECTED_MODALS = setOf(FILE_CHOOSER_TITLE, QUESTION_TITLE)

/** An answer to the project-file question a `mix.exs` open asks, and whether it opens a project. */
private enum class Button(val text: String, val opensProject: Boolean) {
    PROJECT("Open as Project", true),
    FILE("Open as File", false),
    CANCEL("Cancel", false),
}

/**
 * File > Open of [target]: from the welcome screen's Open when no project is open, else from the open project's File >
 * Open. The chooser's tree follows a typed path only once the IDE has seen it, so the path is refreshed first.
 */
private fun Driver.fileOpen(target: Path) {
    waitFor("a project or the welcome screen", 2.minutes) { getOpenProjects().isNotEmpty() || welcomeScreen().present() }
    utility(LocalFileSystemRef::class).getInstance().refreshAndFindFileByPath(target.toString())
    if (getOpenProjects().isEmpty()) {
        welcomeScreen { openProjectButton.click() }
    } else {
        invokeAction("OpenFile", now = false)
    }
    choosePath(FILE_CHOOSER_TITLE, target.toString())
}

/** Whether the project-file question showed within 15 s; when it did, [button] is clicked. */
private fun Driver.answerQuestion(button: Button): Boolean {
    val asked = appears("the project-file question", 15.seconds) { dialogShown(QUESTION_TITLE) && questionButton(Button.FILE.text).present() }
    if (asked) questionButton(button.text).click()
    return asked
}

private fun Driver.questionButton(text: String) =
    ui.x("//div[@class='JButton' and (@visible_text='$text' or @accessiblename='$text')]")

/** The paths of every open project's editor tabs. */
private fun Driver.openTabs(): List<Path> = getOpenProjects().flatMap { project ->
    runCatching { service<FileEditorManager>(project).getAllEditors().map { Path.of(it.getFile().getPath()) } }.getOrDefault(emptyList())
}

/**
 * Closes every open project but [startProject] with File > Close Project, until the welcome screen shows, or, on
 * PyCharm, which shows its start project in place of a welcome screen, until only [startProject] is open.
 */
private fun Driver.closeAllProjects(startProject: String?) {
    fun others() = getOpenProjects().map { it.getBasePath() }.filter { it != startProject }
    repeat(5) {
        val open = others()
        if (open.isNotEmpty()) {
            invokeAction("CloseProject", now = false)
            appears("a project to close", 1.minutes) { others().size < open.size }
        }
    }
    if (startProject == null) {
        waitFor("the welcome screen", 2.minutes) { getOpenProjects().isEmpty() && welcomeScreen().present() }
    } else {
        waitFor("only the start project", 2.minutes) { getOpenProjects().map { it.getBasePath() } == listOf(startProject) }
    }
}

/** A module's name and the path of its `.iml`. */
internal data class Module(val name: String, val iml: Path)

internal fun Driver.modules(project: Project): List<Module> = withReadAction {
    utility(ModuleManagerRef::class).getInstance(project).getModules().map { Module(it.getName(), Path.of(it.getModuleFilePath())) }
}

/** The output folder of [project]'s one module. */
private fun Driver.moduleOutput(project: Project): Path? = withReadAction {
    val module = utility(ModuleManagerRef::class).getInstance(project).getModules().single()
    utility(CompilerModuleRef::class).getInstance(module)?.getCompilerOutputUrl()?.removePrefix("file://")?.let(Path::of)
}

/**
 * The title of every distinct modal window shown, polled from [start] until [stop], but [SAVE_ON_CLOSE]. A modal progress
 * leaves its window's title blank, and is named by the title on its panel. One the IDE draws inside a project's frame is
 * no window, and isn't seen.
 */
internal class WindowWatcher(private val driver: Driver) {
    private val modalTitles = CopyOnWriteArraySet<String?>()

    /** The identities of the windows read with a name; only the poller uses it. */
    private val named = mutableSetOf<Int>()

    @Volatile
    private var running = false
    @Volatile
    private var polled = false
    @Volatile
    private var pollFailure: Throwable? = null
    private var poller: Thread? = null

    fun start() {
        running = true
        poller = thread(isDaemon = true, name = "mix-opener-window-watcher") {
            while (running) {
                runCatching { poll() }.onSuccess { polled = true }.onFailure { pollFailure = it }
                Thread.sleep(200)
            }
        }
    }

    /** Stops polling; the titles seen, or an error when no poll succeeded, as then no window was observed. */
    fun stop(): Set<String?> {
        running = false
        poller?.join(10_000)
        check(polled) { "no window poll succeeded: $pollFailure" }
        return modalTitles.toSet()
    }

    /** In one session, so that a window that closes meanwhile can still be asked. */
    private fun poll() = driver.withContext {
        for (window in utility(WindowRef::class).getWindows()) {
            if (!window.isShowing()) continue
            if (generateSequence(window.getClass()) { it.getSuperclass() }.none { it.getName() == "java.awt.Dialog" }) continue
            val dialog = cast(window, DialogRef::class)
            if (!dialog.isModal()) continue
            val title = dialog.getTitle()
            val name = if (title.isNullOrBlank()) runCatching { panelTitle(window) }.getOrNull() ?: title else title
            // Closing takes the panel away, so a window read with a name can read blank after.
            if (!name.isNullOrBlank()) named += window.hashCode() else if (window.hashCode() in named) continue
            if (name == null || !SAVE_ON_CLOSE.matches(name)) modalTitles += name
        }
    }

    /** The text of the first title panel in [component]; null when it has none. */
    private fun Driver.panelTitle(component: ComponentRef): String? =
        if (component.getClass().getName() == "com.intellij.ui.TitlePanel") {
            cast(component, TitlePanelRef::class).getLabel().getText()
        } else {
            cast(component, ContainerRef::class).getComponents().firstNotNullOfOrNull { panelTitle(it) }
        }
}

/** The modal progress of the platform's save of a project, or of the application, as a project closes. */
private val SAVE_ON_CLOSE = Regex("Saving '.*' settings|Saving application settings")

@Remote("java.awt.Component")
private interface ComponentRef {
    fun getClass(): ClassRef
}

@Remote("java.awt.Container")
private interface ContainerRef {
    fun getComponents(): Array<ComponentRef>
}

@Remote("com.intellij.ui.TitlePanel")
private interface TitlePanelRef {
    fun getLabel(): LabelRef
}

@Remote("javax.swing.JLabel")
private interface LabelRef {
    fun getText(): String?
}

@Remote("java.awt.Window")
private interface WindowRef : ComponentRef {
    fun getWindows(): Array<WindowRef>
    fun isShowing(): Boolean
}

@Remote("java.awt.Dialog")
private interface DialogRef {
    fun getTitle(): String?
    fun isModal(): Boolean
}

@Remote("com.intellij.openapi.module.ModuleManager")
private interface ModuleManagerRef {
    fun getInstance(project: Project): ModuleManagerRef
    fun getModules(): Array<ModuleRef>
}

@Remote("com.intellij.openapi.module.Module")
private interface ModuleRef {
    fun getName(): String
    fun getModuleFilePath(): String
}

@Remote("com.intellij.openapi.roots.CompilerModuleExtension")
private interface CompilerModuleRef {
    fun getInstance(module: ModuleRef): CompilerModuleRef?
    fun getCompilerOutputUrl(): String?
}

@Remote("com.intellij.openapi.roots.CompilerProjectExtension")
private interface CompilerProjectRef {
    fun getInstance(project: Project): CompilerProjectRef?
    fun getCompilerOutputUrl(): String?
}
