package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.editorTabs
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.UNMOVED
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.framework.core.clickPopupRow
import java.awt.event.KeyEvent

/**
 * The project view's [folder] selected, New (Alt+Insert) > [item], [name] typed into the dialog that opens and OK; the
 * file then showing and its first line.
 */
internal fun FeatureProbes.newFile(folder: String, item: String, name: String): Reading = probe {
    projectViewActivated()
    val before = location()
    driver.ideFrame {
        projectView {
            projectViewTree.clickPath(driver.singleProject().getName(), *folder.split('/').toTypedArray(), fullMatch = false)
            clickPopupRow("New's '$item'", { it == item }) { started("NewElement", projectViewTree) }
        }
        val dialog = x("//div[@class='MyDialog']")
        if (!until { dialog.present() }) throw GestureNotStarted("New > $item opened no dialog")
        keyboard {
            typeText(name)
            key(KeyEvent.VK_ENTER)
        }
    }
    until { location() != before }
    val landed = movedFrom(before)
    if (landed == UNMOVED) return@probe landed
    lateinit var shown: String
    driver.ideFrame { codeEditor().let { shown = it.text.lines().first() } }
    "${landed.substringBefore(": ")}: $shown"
}

/** The breadcrumbs bar's crumbs, ` › ` between them, with the caret at [marker] plus [inset] in [file]. */
internal fun FeatureProbes.breadcrumbs(file: String, marker: String, inset: Int): Reading = probe {
    editor(file, marker, inset)
    // The bar follows the caret after a delay, so it is read until two reads a second apart agree.
    var crumbs = ""
    var previous: String?
    until {
        previous = crumbs
        Thread.sleep(1000)
        driver.ideFrame {
            val bar = x("//div[@class='PsiBreadcrumbs']")
            crumbs = if (bar.present()) bar.getAllTexts().joinToString(" › ") { it.text } else ""
        }
        crumbs.isNotEmpty() && crumbs == previous
    }
    crumbs
}

/** The id of the language of the fragment injected at [marker] plus [inset] in [file], or of the file's own where none is. */
internal fun FeatureProbes.languageAt(file: String, marker: String, inset: Int): Reading = probe {
    val editor = editor(file, marker, inset)
    val project = driver.singleProject()
    driver.withReadAction {
        val offset = editor.editor.getCaretModel().getOffset()
        val psiFile = driver.utility(PsiDocuments::class).getInstance(project).getPsiFile(editor.document)
            ?: throw GestureNotStarted("no PSI for $file")
        val injected = driver.utility(InjectedLanguages::class).getInstance(project).findInjectedElementAt(psiFile, offset)
        (injected?.getContainingFile() ?: psiFile).getLanguage().getID()
    }
}

/** The placeholders of [file]'s regions collapsed as it opens again, closed by its tab's close button, while the box [box] on Settings > [page] is ticked. */
internal fun FeatureProbes.collapsedOnReopening(page: List<String>, box: String, file: String): Reading = probe {
    whileTicked(page, box) {
        editor(file, "", 0)
        val tab = file.substringAfterLast('/')
        driver.ideFrame {
            editorTabs {
                closeTab(tab)
                if (!until { !isTabOpened(tab) }) throw GestureNotStarted("$tab didn't close")
            }
        }
        collapsedOnOpening(file)
    }
}

@Remote("com.intellij.psi.PsiDocumentManager")
internal interface PsiDocuments {
    fun getInstance(project: Project): PsiDocuments
    fun getPsiFile(document: Document): LanguageOwner?
}

@Remote("com.intellij.psi.PsiElement")
internal interface LanguageOwner {
    fun getLanguage(): LanguageRef
    fun getContainingFile(): LanguageOwner?
}

@Remote("com.intellij.lang.Language")
internal interface LanguageRef {
    fun getID(): String
}

@Remote("com.intellij.lang.injection.InjectedLanguageManager")
internal interface InjectedLanguages {
    fun getInstance(project: Project): InjectedLanguages
    fun findInjectedElementAt(file: LanguageOwner, offset: Int): LanguageOwner?
}
