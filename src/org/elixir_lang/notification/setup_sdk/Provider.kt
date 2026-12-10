package org.elixir_lang.notification.setup_sdk

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import org.elixir_lang.ElixirFileType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.condition.Notice
import org.elixir_lang.sdk.condition.ProjectSdkAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.linksOf
import org.elixir_lang.sdk.condition.noticesOf
import org.elixir_lang.sdk.condition.toolManagerOffers
import java.util.function.Function
import javax.swing.JComponent

/**
 * An Elixir file's banner: its module's SDK refusal or first warning, else its Elixir SDK's broken classpath, with that
 * condition's notice's links.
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

        val module = ModuleUtilCore.findModuleForPsiElement(psiFile) ?: return null
        if (!SdkConditions.covers(module)) return null
        val condition = SdkConditions.of(module)
        val latest = project.service<ProjectSdkConditions>().latest.value
        val classpaths = (condition as? Runs)?.let { runs -> latest?.classpaths?.filterKeys(runs.elixir.name::equals) }
        val answer = ProjectSdkAnswer(mapOf(module.name to condition), classpaths.orEmpty())
        // The first notice decides whether there is a banner; its condition's sentence, else its lines, what it says.
        val notice = noticesOf(answer, toolManagerOffers(project)).firstOrNull() ?: return null
        val sentence = when (condition) {
            is Refused -> condition.refusal.sentence
            is Runs if condition.warnings.isNotEmpty() -> condition.warnings.first().sentence
            else -> notice.lines.joinToString(" ")
        }

        return Function { panel(project, module, sentence, notice) }
    }
}

/** The banner for [module]: [sentence], then [notice]'s links. */
private fun panel(project: Project, module: Module, sentence: String, notice: Notice): EditorNotificationPanel =
    EditorNotificationPanel().apply {
        text = sentence
        val links = linksOf(project, notice) { modules -> SdkChoice.getInstance().ask(project, modules, this, focus = module) }
        for (link in links) {
            createActionLabel(link.label) { link.click(event(project, this)) }
        }
    }

/** The event a notice's link would get, from [panel]'s context in [project]. */
private fun event(project: Project, panel: EditorNotificationPanel): AnActionEvent {
    val context = SimpleDataContext.builder()
        .setParent(DataManager.getInstance().getDataContext(panel))
        .add(CommonDataKeys.PROJECT, project)
        .build()

    return AnActionEvent.createEvent(context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
}
