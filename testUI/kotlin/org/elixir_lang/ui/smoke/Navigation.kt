package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.popups.searchEverywherePopup
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import com.intellij.driver.sdk.ui.components.common.toolwindows.structureToolWindow
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.code_intelligence.showing
import org.elixir_lang.ui.framework.core.projectFile
import kotlin.time.Duration.Companion.minutes

/** The file structure popup's items for [file], one per line. */
internal fun FeatureProbes.structurePopup(file: String): Reading = probe {
    val editor = editor(file, "", 0)
    started("FileStructurePopup", editor)
    var items = ""
    until {
        items = popupText("\n")
        items.isNotEmpty()
    }
    items
}

/** The Structure tool window's items for [file], one per line, every node expanded. */
internal fun FeatureProbes.structureToolWindow(file: String): Reading = probe {
    val editor = editor(file, "", 0)
    started("ActivateStructureToolWindow", editor)
    structureItems()
}

/**
 * [path] from the project's folder, opened by a double click in the project view; the trimmed lines of the editor that
 * opens, which for a `.beam` is its decompiled text.
 */
internal fun FeatureProbes.openedFromProjectView(path: String): Reading = probe {
    projectViewActivated()
    // The tree's root is the project's own node.
    val nodes = listOf(driver.singleProject().getName()) + path.split('/')
    val expected = driver.projectFile(path)
    driver.ideFrame {
        projectView {
            projectViewTree.expandPath(*nodes.dropLast(1).toTypedArray(), fullMatch = false)
            projectViewTree.doubleClickPath(*nodes.toTypedArray(), fullMatch = false)
        }
    }
    until { runCatching { driver.showing(expected) }.isSuccess }
    driver.showing(expected).text.lines().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
}

/** The Structure tool window's items for the editor already showing [path], one per line. */
internal fun FeatureProbes.structureOfShowing(path: String): Reading = probe {
    val editor = driver.showing(driver.projectFile(path))
    started("ActivateStructureToolWindow", editor)
    structureItems()
}

private fun FeatureProbes.structureItems(): String {
    var items = ""
    driver.ideFrame {
        val tree = structureToolWindow().waitAndGetStructureTree()
        items = tree.collectExpandedPaths().joinToString("\n") { it.path.last() }
        // Hidden again, as the project view's finder takes it for a second project view.
        started("HideActiveWindow", tree)
    }
    return items
}

/**
 * Go to Class or Go to Symbol ([actionId]) from [file], [typed] in its popup and the first match taken with Enter; where
 * the caret lands.
 */
internal fun FeatureProbes.goToByName(file: String, actionId: String, typed: String): Reading = probe {
    val editor = editor(file, "", 0)
    val before = location()
    started(actionId, editor)
    driver.ideFrame { searchEverywherePopup { searchAndChooseFirst(typed, exactMatch = false) } }
    until { location() != before }
    movedFrom(before)
}

/** [actionId] from [marker] plus [inset] in [file], then Enter in the chooser it opens; where the caret lands. */
internal fun FeatureProbes.chosen(file: String, marker: String, inset: Int, actionId: String): Reading = probe {
    val editor = editor(file, marker, inset)
    val before = location()
    started(actionId, editor)
    landed(before, firstTaken = true)
}

/**
 * [FeatureProbes.navigation] from [marker] plus [inset] in [file] while the box [box] on Settings > [page] is ticked, with
 * the indexing that ticking and unticking it start done.
 */
internal fun FeatureProbes.tickedNavigation(page: List<String>, box: String, file: String, marker: String, inset: Int): Reading =
    probe {
        try {
            whileTicked(page, box) {
                driver.waitForIndicators(1.minutes)
                navigated(file, marker, inset)
            }
        } finally {
            runCatching { driver.waitForIndicators(1.minutes) }
        }
    }

/** The project view, activated by its shortcut from an editor on [START]. */
internal fun FeatureProbes.projectViewActivated() {
    started("ActivateProjectToolWindow", editor(START, "", 0))
}

private const val START = "lib/own/text/words.ex"
