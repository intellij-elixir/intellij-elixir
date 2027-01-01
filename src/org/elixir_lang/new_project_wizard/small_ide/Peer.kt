package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.openapi.application.EDT
import com.intellij.openapi.observable.util.whenTextChanged
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.ui.validation.WHEN_TEXT_CHANGED
import com.intellij.openapi.util.Disposer
import com.intellij.platform.ProjectGeneratorPeer
import com.intellij.ui.components.panels.Wrapper
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.launchOnShow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.new_project_wizard.Data
import org.elixir_lang.new_project_wizard.MixNew
import org.elixir_lang.new_project_wizard.MixNewData
import org.elixir_lang.new_project_wizard.MixNewOptions
import org.elixir_lang.new_project_wizard.mixNewOptions
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.choice.PlannedModule
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.sdk.choice.StartingPick
import org.elixir_lang.sdk.choice.TYPING_PAUSE
import org.elixir_lang.sdk.choice.pickRefusal
import org.elixir_lang.trust.ProcessStart
import java.nio.file.Path
import javax.swing.JComponent
import kotlin.time.Duration

/** What the page answers on Create. */
internal class NewProjectAnswer(
    /** What the row gives, whose SDK `mix new` runs on. */
    val planned: PlannedSdks,
    /** Why the tool manager's entry picked gave no SDK, or null. */
    val refusal: String?,
    /** `mix`'s arguments. */
    val parameters: List<String>,
)

/** The page's own part: the Elixir SDK row, which lives while the page shows, and the `mix new` options. */
internal class Peer(private val step: NewProjectStep) : ProjectGeneratorPeer<NewProjectAnswer>, Data by MixNewData() {
    /** The rows, one of them, while the page shows. */
    var rows: SdkRows? = null
        private set

    /** What the next rows open on. */
    private var startingPick: StartingPick = StartingPick()

    /** Why `mix new` can't make a project in the folder last looked at, if it can't. */
    private var looked: Pair<Path, String?>? = null

    /** Looks at the Location's folder again, while the page shows. */
    private var look: (after: Duration) -> Unit = {}

    private var answer: NewProjectAnswer? = null

    override fun getComponent(location: TextFieldWithBrowseButton, checkValid: Runnable): JComponent {
        val place = Wrapper()
        val page = panel {
            row { cell(place).align(AlignX.FILL) }
            mixNewOptions(this@Peer) { step.folder?.fileName?.toString().orEmpty() }
                .validationRequestor(WHEN_TEXT_CHANGED)
                // A blank `--app` is the folder's name.
                .validationRequestor { validate -> location.whenTextChanged(step) { validate() } }
            onApply { answer = answered() }
        }
        @Suppress("UnstableApiUsage") // `launchOnShow` is `@Experimental`.
        page.launchOnShow("New Elixir project") {
            // The rows read the SDK model, under a lock that `Dispatchers.UI` lacks.
            @Suppress("ObsoleteDispatchersEdt")
            withContext(Dispatchers.EDT) { showRows(place, location) }
        }
        return page
    }

    /** Shows the rows in [place] until cancelled, following [location]. */
    private suspend fun CoroutineScope.showRows(place: Wrapper, location: TextFieldWithBrowseButton) {
        val shown = Disposer.newDisposable(step)
        try {
            val folder = step.folder
            val rows = SdkRows(
                ProjectManager.getInstance().defaultProject,
                folder?.let { SdkEnvironment.eelDescriptor(it.toString()) },
                projectSdk = null,
                listOf(PlannedModule("Elixir SDK", folder)),
                ProcessStart::NewLocation,
                shown,
                startingPick,
            )
            this@Peer.rows = rows
            place.setContent(rows.rowsPanel)
            rows.followed = ::check
            followLocation(rows)

            var looking: Job? = null
            look = { after ->
                looking?.cancel()
                looking = launch { lookAtFolder(after) }
            }
            location.whenTextChanged(shown) {
                followLocation(rows)
                look(TYPING_PAUSE)
            }
            look(Duration.ZERO)
            check()
            awaitCancellation()
        } finally {
            look = {}
            rows?.let { startingPick = it.startingPick() }
            rows = null
            place.setContent(null)
            Disposer.dispose(shown)
        }
    }

    private fun followLocation(rows: SdkRows) {
        val folder = step.folder
        val directory = folder?.toString()
        rows.retarget(directory?.let(SdkEnvironment::eelDescriptor), listOf(folder), directory)
    }

    private suspend fun lookAtFolder(after: Duration) {
        delay(after)
        val folder = step.folder ?: return
        looked = folder to withContext(Dispatchers.IO) { MixNew.refusalAt(folder) }
        check()
    }

    /** Has the page say what it refuses Create for now, or warns of, while it shows. */
    @RequiresEdt
    fun check() {
        if (rows != null) step.checkValid()
    }

    /** What the row warned of when [validate] last checked it, or null. */
    var warning: String? = null
        private set

    override fun validate(): ValidationInfo? = refusal()?.let(::ValidationInfo)

    private fun refusal(): String? {
        if (step.creating) return "The project is being created."
        // The rows come a few events after the page.
        val rows = rows ?: return pickRefusal()
        val checked = rows.wizardCheck()
        warning = checked.firstOrNull { it.okEnabled }?.message
        return checked.refusal()
            ?: looked?.takeIf { (folder) -> folder == step.folder }?.second
    }

    private fun List<ValidationInfo>.refusal(): String? = firstOrNull { !it.okEnabled }?.message

    /** The page's answer, with the SDK of a tool manager's entry made. */
    private fun answered(): NewProjectAnswer {
        val rows = checkNotNull(rows)
        val refusal = if (rows.makeEntries()) null else checkNotNull(rows.wizardCheck().refusal())
        return NewProjectAnswer(
            rows.planned(),
            refusal,
            MixNewOptions.parameters(mixNewApp, mixNewModule, mixNewSup, mixNewUmbrella),
        )
    }

    /** Allows another Create, where the last left the page showing. */
    @RequiresEdt
    fun creationEnded() {
        rows?.forgetRefusedEntries()
        look(Duration.ZERO)
    }

    override fun getSettings(): NewProjectAnswer = checkNotNull(answer) { "asked for before Create" }
    override fun buildUI(settingsStep: SettingsStep) = Unit
    override fun isBackgroundJobRunning(): Boolean = false
}
