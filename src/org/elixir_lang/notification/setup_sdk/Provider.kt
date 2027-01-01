package org.elixir_lang.notification.setup_sdk

import com.intellij.ide.DataManager
import com.intellij.ide.setToolTipText
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import org.elixir_lang.ElixirFileType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.reference.resolver.moduleOf
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.condition.Notice
import org.elixir_lang.sdk.condition.NoticeCause
import org.elixir_lang.sdk.condition.ProjectSdkAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.eventIn
import org.elixir_lang.sdk.condition.linksOf
import org.elixir_lang.sdk.condition.noticesOf
import org.elixir_lang.sdk.condition.pinDriftNotice
import org.elixir_lang.sdk.condition.sentenceIn
import org.elixir_lang.sdk.condition.toolManagerAnalysis
import java.awt.BorderLayout
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.util.function.Function
import javax.swing.JComponent

/**
 * An Elixir file's banner: its module's SDK refusal or first warning, else its umbrella's other Elixir SDK, else its Elixir
 * SDK's broken classpath, else its module's folders not marked as Mix marks them, else how its SDKs differ from its tool
 * manager's pins, with that condition's notice's links.
 */
internal class Provider : EditorNotificationProvider {
    override fun collectNotificationData(
        project: Project,
        file: VirtualFile,
    ): Function<in FileEditor, out JComponent?>? {
        // Quick check without additional read - file type check is thread-safe.
        if (file.fileType !is ElixirFileType) return null

        // collectNotificationData is always called under a platform-held read lock
        // (@RequiresReadLock, see EditorNotificationProvider), so PSI/model access here is safe.
        val psiFile = PsiManager.getInstance(project).findFile(file) ?: return null
        if (psiFile.language !== ElixirLanguage) return null

        val module = moduleOf(psiFile) ?: return null
        if (!SdkConditions.covers(module)) return null
        val condition = SdkConditions.of(module)
        val latest = project.service<ProjectSdkConditions>().latest.value
        val classpaths = (condition as? Runs)?.let { runs -> latest?.classpaths?.filterKeys(runs.elixir.name::equals) }
        val folderMarks = latest?.folderMarks.orEmpty().filter { it.moduleName == module.name }
        val splits = latest?.splits.orEmpty().filter { it.app == module.name }
        val answer = ProjectSdkAnswer(
            mapOf(module.name to condition),
            classpaths.orEmpty(),
            folderMarks,
            latest?.onlyWorkingElixirSdk,
            splits = splits,
            drift = latest?.drift.orEmpty().filterKeys(module.name::equals),
        )
        // The first notice decides whether there is a banner; its condition's sentence, else its lines, what it says.
        val analysis = toolManagerAnalysis(project)
        val notice = noticesOf(answer, analysis).firstOrNull() ?: return null
        val sentence = when (condition) {
            is Refused -> condition.refusal.sentenceIn(listOf(notice))
            is Runs if condition.warnings.isNotEmpty() -> condition.warnings.first().sentence
            else -> notice.lines.joinToString(" ")
        }

        // The apps split from an umbrella are no part of this file's answer, but share the difference its links end.
        val linked =
            if (latest != null && notice.cause == NoticeCause.PinDrift) {
                pinDriftNotice(latest.copy(drift = latest.drift.filterValues(latest.drift.getValue(module.name)::equals)), analysis)
            } else null

        return Function { panel(project, module, sentence, linked ?: notice) }
    }
}

/** The banner for [module]: [sentence], then [notice]'s links. */
private fun panel(project: Project, module: Module, sentence: String, notice: Notice): EditorNotificationPanel =
    SdkBanner(sentence).apply {
        val links = linksOf(project, notice) { modules, pinsFirst ->
            SdkChoice.getInstance().ask(project, modules, this, focus = module, pinsFirst)
        }
        for (link in links) {
            // The panel's context at the click, once it sits in its editor.
            createActionLabel(link.label) {
                link.click(eventIn(project, DataManager.getInstance().getDataContext(this), ActionPlaces.UNKNOWN))
            }
        }
    }

/**
 * A banner saying [sentence], whose links stand under it while the editor has no room for both. The platform's keeps the
 * links beside the text and cuts the text.
 */
private class SdkBanner(sentence: String) : EditorNotificationPanel() {
    init {
        text = sentence
        myLabel.setToolTipText(HtmlChunk.text(sentence))
        myLinksPanel.parent.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) = placeLinks()
        })
    }

    private fun placeLinks() {
        val row = myLinksPanel.parent
        val fits = myLabel.preferredSize.width + myLinksPanel.preferredSize.width <= row.width
        val place = if (fits) BorderLayout.EAST else BorderLayout.SOUTH
        if ((row.layout as BorderLayout).getConstraints(myLinksPanel) == place) return
        row.add(myLinksPanel, place)
        revalidate()
        repaint()
    }
}
