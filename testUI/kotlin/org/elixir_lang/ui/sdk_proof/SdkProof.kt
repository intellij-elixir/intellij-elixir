package org.elixir_lang.ui.sdk_proof

import com.intellij.driver.client.Driver
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.openEditor
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.POLL
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Token
import org.elixir_lang.ui.framework.core.openProjectFile
import org.elixir_lang.ui.framework.core.projectFile
import org.elixir_lang.ui.framework.core.projectPath
import org.elixir_lang.ui.framework.core.under
import org.elixir_lang.ui.sdk_choice.BANNER
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appearsReading
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** An SDK Model as the proof expects a module to have it: its [name] and its [home]. */
internal class ExpectedSdk(val name: String, val home: String) {
    override fun toString() = "'$name' at $home"
}

/** The provider of the editor banner that asks for an SDK or says what is wrong with the one a module has. */
private const val BANNER_PROVIDER = "org.elixir_lang.notification.setup_sdk.Provider"

/**
 * The proof that [module]'s SDK Models work in an editor, check by check: [elixir] and the [erlang] SDK Model it is paired
 * with. [folder] is the module's, from the project's, `""` for the root or `apps/alpha/` and so on, as `StagedModule.folder`
 * has it, or an absolute folder for a module outside the project's.
 *
 * Each check records one row check under [row] and tells whether it held. A check that throws has failed.
 */
internal class Proof(
    private val driver: Driver,
    private val rows: Rows,
    private val row: String,
    private val module: String,
    folder: String,
    private val elixir: ExpectedSdk,
    private val erlang: ExpectedSdk,
) {
    /** The proof file's path from the project's folder, as `openProjectFile` and the gesture take it. */
    private val relative = "${folder}lib/sdk_proof.ex"

    private val app = module.split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }

    /** Step 1: the proof file written, seen by the IDE, and opened. */
    fun writtenAndOpened(): Boolean = check("the proof file is written and opened") {
        val file = driver.projectPath(relative)
        val text = source(app)
        // A rewrite of the same text, as a second proof of one module makes, would only have the file indexed again.
        if (!file.exists() || file.readText() != text) {
            file.parent.createDirectories()
            file.writeText(text)
        }
        // A file written from outside isn't seen until the file system is refreshed.
        val seen = driver.projectFile(relative) ?: return@check "the IDE doesn't see $file after a refresh"
        driver.waitForIndicators(driver.singleProject(), 5.minutes)
        driver.openEditor(seen)
        null
    }

    /** Step 2: no dialog or modal progress is up, and indexing has finished. */
    fun settled(): Boolean = check("no modal dialog is open and indexing has finished") {
        if (!appearsReading("no modal state", 30.seconds, POLL) { !modal() }) return@check "a modal state is still up after 30 s"
        driver.waitForIndicators(driver.singleProject(), 5.minutes)
        null
    }

    /** Step 3: the proof file's editor is the selected one, shows, and has no banner, or one that says [warning]. */
    fun showingWithoutBanner(warning: String? = null): Boolean = check("the proof file's editor is selected and showing, with no SDK banner") {
        val project = driver.singleProject()
        val file = driver.projectFile(relative) ?: return@check "the IDE doesn't see $relative"
        val manager = driver.service(FileEditorsRef::class, project)
        val path = file.getPath()
        val selected = driver.caret()?.first
        if (selected != path) return@check "the selected editor shows $selected, not $path"
        val (editors, showing) = driver.withContext(OnDispatcher.EDT) {
            manager.getAllEditors(file).toList().let { all -> all to all.any { it.getComponent().isShowing() } }
        }
        if (!showing) return@check "none of the proof file's ${editors.size} editors is showing"
        val panels = driver.service(EditorNotificationsRef::class, project)
        if (warning == null) {
            // An absent banner may only not have been made yet, so the editors are read until the wait runs out.
            val shown = appearsReading("a banner", 10.seconds) { driver.banners(panels, editors).isNotEmpty() }
            if (shown) "the proof file's editor has the banner from $BANNER_PROVIDER" else null
        } else {
            val says = appearsReading("the banner's warning", 15.seconds, POLL) { driver.sdkBannerTexts(file).any { warning in it } }
            if (says) null else "the proof file's editor has no banner saying '$warning'"
        }
    }

    /** Step 4: every target of Go to Declaration on `map` in `Enum.map` is a `def map(` under the Elixir SDK Model's home. */
    fun enumMapInElixirHome(): Boolean = check("Go to Declaration on `Enum.map` lands under $elixir") { declaration(ENUM_MAP, elixir, "def map(") }

    /** Step 5: every target of Go to Declaration on `reverse` in `:lists.reverse` is a `def reverse(` under the Erlang SDK Model's home. */
    fun listsReverseInErlangHome(): Boolean = check("Go to Declaration on `:lists.reverse` lands under $erlang") { declaration(LISTS_REVERSE, erlang, "def reverse(") }

    /** The problem with where Go to Declaration on [call] goes, or null when every target is a line starting [declares] under [sdk]'s home. */
    private fun declaration(call: Token, sdk: ExpectedSdk, declares: String): String? {
        try {
            val went = driver.goToDeclaration(relative, call)
            val targets = when (went) {
                Went.Unmoved -> return "it opened nothing: $went"
                is Went.Opened -> listOf(went.target)
                is Went.Chooser -> went.entries.map { (it as? Entry.Read)?.target ?: return "an entry couldn't be read; $went" }
            }
            val wrong = targets.filterNot { under(it.path, sdk.home) && it.text.startsWith(declares) }
            if (wrong.isNotEmpty()) return "expected each to be a `$declares` line under ${sdk.home}, but ${wrong.joinToString()} aren't; opened $went"
            if (went !is Went.Chooser) return null
            val first = targets.first()
            val chosen = driver.chooseFirst(relative, call)
            val at = (chosen as? Went.Opened)?.target
            return if (at != null && at.path == first.path && at.line == first.line) null else "choosing the first entry opened $chosen, not $first; opened $went"
        } finally {
            // The proof file selected again, after Go to Declaration opened another file.
            runCatching { driver.openProjectFile(relative, analyse = false) }
        }
    }

    private fun modal(): Boolean = driver.withContext(OnDispatcher.EDT) {
        val states = driver.utility(ModalityStateRef::class)
        // A proxy's `equals` is the proxy's identity, so the IDE objects' identity hashes are compared.
        states.current().hashCode() != states.nonModal().hashCode()
    }

    /** [body]'s problem, or null when the check holds, recorded as one row check under [what]. */
    private fun check(what: String, body: () -> String?): Boolean {
        val problem = try {
            body()
        } catch (failure: GestureNotStarted) {
            "the gesture didn't start: ${failure.message}"
        } catch (failure: Exception) {
            "$failure"
        }
        rows.check(row, "$module: $what${problem?.let { ": $it" }.orEmpty()}", problem == null)
        return problem == null
    }
}

/** The banners of [BANNER_PROVIDER] in [panels] on [editors], showing or not. */
private fun Driver.banners(panels: EditorNotificationsRef, editors: List<FileEditorRef>) = withContext(OnDispatcher.EDT) {
    editors.mapNotNull { editor ->
        val map = panels.getNotificationPanels(editor)
        map.keySet().firstOrNull { it.getName() == BANNER_PROVIDER }?.let { map.get(it) }
    }
}

/** The texts of [BANNER_PROVIDER]'s banner showing on [file]'s editors, the plugin's SDK banner alone; none while it doesn't show. */
internal fun Driver.sdkBannerTexts(file: VirtualFile): List<String> {
    val project = singleProject()
    val editors = withContext(OnDispatcher.EDT) { service(FileEditorsRef::class, project).getAllEditors(file).toList() }
    // A reference's `hashCode` is the IDE object's identity hash, which names the panel among the frame's.
    val identities = banners(service(EditorNotificationsRef::class, project), editors).map { it.hashCode() }
    if (identities.isEmpty()) return emptyList()
    return ideFrame().xx(BANNER).list().filter { it.component.hashCode() in identities }.flatMap { panel -> panel.getAllTexts().map { it.text } }
}

/** The proof file's text: the module's own `SdkProof`, which calls the standard library and Erlang's `:lists`. */
private fun source(app: String): String = """
    defmodule $app.SdkProof do
      def go(list), do: Enum.map(:lists.reverse(list), & &1)
    end
""".trimIndent() + "\n"

/**
 * The proof, each step after the last held: [module]'s proof file is written and opened, the IDE is settled, the editor
 * shows with no banner (or one saying [warning]), and Go to Declaration on `Enum.map` and `:lists.reverse` goes only
 * into [elixir]'s home and [erlang]'s. The first step that fails records itself under [row], naming what opened, and the
 * rest don't run.
 */
internal fun Driver.proveSdk(
    rows: Rows,
    row: String,
    module: String,
    folder: String,
    elixir: ExpectedSdk,
    erlang: ExpectedSdk,
    warning: String? = null,
) {
    val proof = Proof(this, rows, row, module, folder, elixir, erlang)
    proof.writtenAndOpened() &&
        proof.settled() &&
        proof.showingWithoutBanner(warning) &&
        proof.enumMapInElixirHome() &&
        proof.listsReverseInErlangHome()
}
