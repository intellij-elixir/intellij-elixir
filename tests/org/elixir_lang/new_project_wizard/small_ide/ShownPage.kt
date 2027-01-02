package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.util.projectWizard.AbstractNewProjectStep
import com.intellij.ide.util.projectWizard.ProjectSettingsStepBase
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.util.Disposer
import com.intellij.platform.ProjectGeneratorPeer
import com.intellij.platform.ide.progress.TaskInfoEntity
import com.intellij.platform.ide.progress.TaskManager
import com.intellij.platform.ide.progress.TaskStatus
import com.intellij.util.messages.MessageBus
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.tool_manager.textOf
import org.elixir_lang.util.ElixirAppCoroutineService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.nio.file.Path
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import kotlin.time.Duration.Companion.milliseconds

/** "Elixir" in a small IDE's New Project, its page shown with its Location at [location], until [disposable] goes. */
internal class ShownPage(location: Path, disposable: Disposable) {
    val step: NewProjectStep
    val panel: JPanel

    init {
        val generator = Generator()
        step = generator.createStep(generator, Unused) as NewProjectStep
        Disposer.register(disposable, step)
        panel = step.createPanel()
        // As its dialog's close does, or the page shows for good.
        Disposer.register(disposable) { panel.isVisible = false }
        step.setLocation(location.toString())
        panel.addNotify()
        waitForRows()
    }

    val rows: SdkRows get() = checkNotNull(step.sdkRows) { "the page shows no SDK rows" }
    val row: SdkRows.Row get() = rows.moduleRows.single()

    fun waitForRows() = SdkFixtures.waitUntil("the page shows its SDK rows") { step.sdkRows != null }

    fun hide() {
        panel.isVisible = false
        SdkFixtures.waitUntil("the page's rows are gone") { step.sdkRows == null }
    }

    fun show() {
        panel.isVisible = true
        waitForRows()
    }

    val createIsOn: Boolean get() = step.actionButton.isEnabled

    /** What the page says. */
    val said: List<String> get() = UIUtil.findComponentsOfType(panel, JLabel::class.java).mapNotNull { it.text }

    fun says(text: String): Boolean = said.any { text in it }

    /** Waits until the page refuses Create with a message that holds [text]. */
    fun waitForRefusal(text: String) =
        SdkFixtures.waitUntil("Create is refused with '$text'", state = { ", but on: $createIsOn, says $said" }) { !createIsOn && says(text) }

    fun waitForCreateOn() = SdkFixtures.waitUntil("Create is on", state = { ", but the page says $said" }) { createIsOn }

    /** The panel whose checks and apply the platform runs on Create. */
    val settings: DialogPanel get() = UIUtil.findComponentsOfType(panel, DialogPanel::class.java).first()

    /** Presses Create. */
    fun create() {
        waitForCreateOn()
        step.actionButton.doClick()
    }

    /** Presses Create, and waits until what it started has ended. */
    fun createAndWait() {
        create()
        assertStarted()
        waitForEnd()
    }

    fun assertStarted() = check(step.creating) { "Create started nothing; the page says $said" }

    fun waitForEnd() = SdkFixtures.waitUntil("Create has ended") { !step.creating }

    /** The text field of the `mix new` option [name]. */
    fun option(name: String): JTextField {
        // The group of options is closed, and its fields hidden, until the user opens it.
        val label = UIUtil.findComponentsOfType(panel, JLabel::class.java).single { it.text == name }
        return label.labelFor as JTextField
    }

    fun tick(name: String) {
        UIUtil.findComponentsOfType(panel, JCheckBox::class.java).single { it.text == name }.doClick()
    }

    private object Unused : AbstractNewProjectStep.AbstractCallback<NewProjectAnswer>() {
        override fun consume(settings: ProjectSettingsStepBase<NewProjectAnswer>?, peer: ProjectGeneratorPeer<NewProjectAnswer>) =
            error("the page has a callback of its own")
    }
}

/** What is said of `mix new` in the application, and [inProject]: each notice's title, if it has one, and text. */
internal class MixNewNotices(project: Project, disposable: Disposable) {
    private val application = heardOn(ApplicationManager.getApplication().messageBus, disposable)
    private val project = heardOn(project.messageBus, disposable)

    val said: List<String> get() = application.filter { "mix new" in it }
    val inProject: List<String> get() = project.filter { "mix new" in it }

    private fun heardOn(bus: MessageBus, disposable: Disposable) = notifiedOn(bus, disposable) { "${it.title} ${textOf(it)}".trim() }
}

/** Asserts that one notice says so, in the application, as the project it is of was never made. */
internal fun assertSaysThePinGaveNoSdk(notices: MixNewNotices) {
    assertEquals("said in the open project", emptyList<String>(), notices.inProject)
    val notice = notices.said.single()
    assertTrue(notice, notice.startsWith("Can't run 'mix new': ") && "no SDK could be made of" in notice)
}

/** Presses Cancel on the progress of `mix new` in the status bar, and waits until the run's own [progress] has heard it. */
internal fun cancelMixNew(progress: ProgressIndicator) = runBlocking {
    // No events are dispatched meanwhile, as a caller can be in a write action.
    withTimeout(HANG_LIMIT) {
        // A service's scope, as the progress's own table is read only in its context.
        service<ElixirAppCoroutineService>().scope.async {
            val task = TaskInfoEntity.all().single { "mix new" in it.title }
            TaskManager.cancelTask(task, TaskStatus.Source.USER)
        }.await()
        while (!progress.isCanceled) delay(5.milliseconds)
    }
}

internal const val NO_SDK = "An Elixir SDK must be chosen."
