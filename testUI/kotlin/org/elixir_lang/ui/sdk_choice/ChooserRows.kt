package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.client.impl.RefWrapper
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.AccessibleNameCellRendererReader
import com.intellij.driver.sdk.ui.UiText.Companion.asString
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.IdeaFrameUI
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.JCheckBoxUi
import com.intellij.driver.sdk.ui.components.elements.JListUiComponent
import com.intellij.driver.sdk.ui.components.elements.checkBoxWithName
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.ui.framework.core.ELIXIR_FROM_DISK
import org.elixir_lang.ui.framework.core.SDK_FIELD
import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.indexOfRow
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.popupList
import org.elixir_lang.ui.framework.core.popupRows
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_settings.CONFIGURE_SDK
import org.elixir_lang.ui.sdk_settings.ERROR_OUTLINE
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.SdkPage
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.checkOneSdkAt
import org.elixir_lang.ui.sdk_settings.checkPaired
import org.elixir_lang.ui.sdk_settings.checkPreselects
import org.elixir_lang.ui.sdk_settings.nameField
import org.elixir_lang.ui.sdk_settings.outline
import org.elixir_lang.ui.sdk_settings.tableNames
import java.awt.event.KeyEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The Project SDK row's name; a module's row is named for its module. */
internal const val PROJECT_ROW = "Project SDK"

/** Whether the chooser shows within [timeout]. */
internal fun Driver.chooserShows(timeout: Duration = 60.seconds): Boolean = appears("the chooser", timeout) { chooser().present() }

/** Whether the chooser closes within [timeout]. */
internal fun Driver.chooserCloses(timeout: Duration = 30.seconds): Boolean = closes(chooser(), timeout)

/** Choose Elixir SDK..., over [frame] with no module selected; whether the chooser shows. */
internal fun Driver.openChooser(frame: IdeaFrameUI): Boolean {
    invokeAction("Elixir.ChooseElixirSdk", now = false, component = frame.component)
    return chooserShows()
}

/** Choose Elixir SDK... over [frame], which [label] checks shows the chooser; the chooser, once ready. */
internal fun Driver.readyChooser(rows: Rows, label: String, frame: IdeaFrameUI): DialogUiComponent {
    rows.check(label, "Choose Elixir SDK... shows the chooser", openChooser(frame))
    return chooser().apply { waitUntilReady() }
}

/** The chooser's Cancel, which [label] checks closes it. */
internal fun Driver.cancelTheChooser(rows: Rows, label: String) {
    chooser().clickButtonText("Cancel")
    rows.check(label, "Cancel closes the chooser", chooserCloses())
}

/** The field of the chooser's row [row]: [PROJECT_ROW], or a module's name. */
internal fun UiComponent.rowField(row: String): UiComponent = x("$SDK_FIELD[@accessiblename='$row']")

internal fun UiComponent.hasRow(row: String): Boolean = rowField(row).present()

/** What [row]'s field shows closed. */
internal fun UiComponent.rowText(row: String): String = rowField(row).getAllTexts().asString(" ")

/** Whether [row]'s field shows [text], drawn with whatever the platform draws after it. */
internal fun UiComponent.holds(row: String, text: String): Boolean = text in rowText(row).replace("  ", " ")

/** Which of [rows] has the focus, once one has it. */
internal fun UiComponent.focusedRow(rows: List<String>): String? {
    var focused: String? = null
    appears("a focused row", 10.seconds) { rows.firstOrNull { rowField(it).isFocusOwner() }.also { focused = it } != null }
    return focused
}

/**
 * The popup [list]'s items, each its painted text, or its accessible name where the painted text reads empty: the
 * driver's reader reads a row's SDK items as "" where the same items read by name.
 */
private fun popupItems(list: JListUiComponent): List<String> {
    val painted = list.items
    if (painted.none(String::isEmpty)) return painted
    // A list keeps the reader it was first read with, so the names are read through a list of their own.
    val named = list.driver.popupList().apply {
        replaceCellRendererReader { driver.new(AccessibleNameCellRendererReader::class, rdTarget = (it as RefWrapper).getRef().rdTarget) }
    }.items
    return painted.mapIndexed { index, text -> text.ifEmpty { named.getOrElse(index) { "" } } }
}

/** [row]'s popup opened, once an item [matches] accepts is listed: its items, in order. */
private fun UiComponent.openRow(row: String, matches: (String) -> Boolean): List<String> =
    popupRows("an item of row '$row'", matches, ::popupItems) { rowField(row).click() }

/** [row]'s popup items, in order; the popup is closed again. */
internal fun UiComponent.rowItems(row: String): List<String> {
    val items = openRow(row) { true }
    driver.popupList().keyboard { key(KeyEvent.VK_ESCAPE) }
    waitFor("row '$row''s popup to close", 10.seconds) { !driver.popupList().present() }
    return items
}

/** [row]'s first item [matches] accepts, clicked, with no wait after, as for an item that opens a dialog; that item. */
internal fun UiComponent.clickInRow(row: String, matches: (String) -> Boolean): String {
    val items = openRow(row, matches)
    val index = items.indexOfRow(matches)
    driver.popupList().clickItemAtIndex(index)
    return items[index]
}

/** [row]'s first item [matches] accepts, clicked, once its field shows it. */
internal fun UiComponent.pickInRow(row: String, matches: (String) -> Boolean) {
    val item = clickInRow(row, matches)
    waitFor("row '$row' to show '$item'", 10.seconds) { matches(rowText(row)) }
}

/** Whether a row's item is its Add from disk. */
internal fun isFromDisk(item: String): Boolean = item.startsWith(ELIXIR_FROM_DISK)

/** Whether a row's item is its Detected one for the install in the folder [folder]. */
internal fun isDetected(folder: String): (String) -> Boolean = { it.endsWith("elixir/$folder") || "elixir/$folder " in it }

/** The outline [row]'s field shows, or null. */
internal fun UiComponent.rowOutline(row: String): String? = rowField(row).outline()

/** [row]'s Edit SDK... link. */
internal fun UiComponent.editLink(row: String): UiComponent = x("//div[@accessiblename='Edit SDK for $row']")

/** [row] changed to the broken [sdk], which outlines it and shows its Edit SDK..., then that link clicked; checked under [label]. */
internal fun UiComponent.editPicked(rows: Rows, label: String, row: String, sdk: String) {
    pickInRow(row, isSdk(sdk))
    rows.check(label, "$row, changed to '$sdk', is outlined", appears("$row's outline", 10.seconds) { rowOutline(row) == ERROR_OUTLINE })
    rows.check(label, "and shows Edit SDK...", appears("the link", 10.seconds) { editLink(row).shows() })
    editLink(row).click()
}

/** Whether [dialog] shows within [timeout]; [closes] is its counterpart. */
internal fun opens(dialog: UiComponent, timeout: Duration = 30.seconds): Boolean = appears("the dialog", timeout) { dialog.present() }

/**
 * Edit SDK...'s [dialog] opens at [sdk]'s page, where [mend] makes it work, and its OK saves the SDK [savedAs] names,
 * read once the dialog closes, paired with [erlang]; checked under [label]. Gives the saved SDK's name.
 */
internal fun Driver.mendAtPage(
    rows: Rows,
    label: String,
    dialog: DialogUiComponent,
    sdk: String,
    erlang: String,
    savedAs: Driver.() -> String = { sdk },
    mend: UiComponent.() -> Unit,
): String {
    rows.check(label, "Edit SDK... opens the dialog", opens(dialog))
    dialog.apply {
        rows.check(label, "at '$sdk''s page: '${nameField().text}'", appears("$sdk's page", 10.seconds) { nameField().text == sdk })
        mend(this)
        clickButtonText("OK")
    }
    rows.check(label, "the dialog closes", closes(dialog))
    return savedAs().also { checkPaired(rows, label, it, erlang) }
}

/** The rest of an add from disk once its chooser shows, choosing [install], then [saveNewSdk]. Its name. */
internal fun Driver.addFromDiskOnItsPage(rows: Rows, label: String, dialog: DialogUiComponent, install: String, erlang: String): String {
    choosePath(SdkPage.ELIXIR.chooserTitle, install)
    return saveNewSdk(rows, label, dialog, install, erlang)
}

/**
 * [dialog] opens at the new SDK at [install], preselecting [erlang], and its OK closes it having saved one SDK there
 * paired with [erlang]; checked under [label]. Its name.
 */
internal fun Driver.saveNewSdk(rows: Rows, label: String, dialog: DialogUiComponent, install: String, erlang: String): String {
    rows.check(label, "the new SDK's dialog opens", opens(dialog))
    dialog.apply {
        checkPreselects(rows, label, erlang)
        clickButtonText("OK")
    }
    rows.check(label, "the dialog closes", closes(dialog))
    return checkOneSdkMade(rows, label, install, erlang)
}

/** [addFromDiskOnItsPage] from a from-disk pick in [row], clicked, which [row] then holds. Its name. */
internal fun Driver.saveFromDisk(rows: Rows, label: String, dialog: DialogUiComponent, row: String, install: String, erlang: String): String {
    val name = addFromDiskOnItsPage(rows, label, dialog, install, erlang)
    chooser().apply {
        rows.check(label, "$row's row holds '$name': '${rowText(row)}'", appears("the row", 10.seconds) { isSdk(name)(rowText(row)) })
    }
    return name
}

/** The SDK dialog an SDK's page opens in. */
internal fun Driver.sdkDialog(): DialogUiComponent = ui.dialog(xQuery { byTitle(CONFIGURE_SDK) })

/** Once Edit SDK... saved [row]'s [sdk] paired: its outline and link go, OK is allowed, and it still holds [sdk]; then the chooser's Cancel. */
internal fun Driver.checkEditedAndCancel(rows: Rows, label: String, row: String, sdk: String) {
    chooser().apply {
        rows.check(label, "$row's outline clears", appears("the outline to clear", 10.seconds) { rowOutline(row) != ERROR_OUTLINE })
        rows.check(label, "Edit SDK... hides", appears("the link to hide", 10.seconds) { !editLink(row).shows() })
        rows.check(label, "OK is allowed", okButton.isEnabled())
        val text = rowText(row)
        rows.check(label, "$row still holds '$sdk': '$text'", isSdk(sdk)(text))
    }
    cancelTheChooser(rows, label)
}

/** Whether the component is in the hierarchy and showing, not hidden. */
internal fun UiComponent.shows(): Boolean = present() && component.isShowing()

/** The line under the rows holding [text], as a row's mise answer says it. */
internal fun UiComponent.line(text: String): UiComponent = x("//div[contains(@visible_text, \"$text\") or contains(@accessiblename, \"$text\")]")

/** The box under the rows, and on Tool Managers, that applies mise's environment. */
internal fun UiComponent.environmentBox(): JCheckBoxUi = checkBoxWithName("Use mise's environment for Mix and the build")

/** The chooser's mise entry for an Elixir [elixir] and Erlang [erlang], if any, as a row names it before a tool manager is chosen. */
internal fun miseEntry(elixir: String, erlang: String?) = "Use mise: Elixir $elixir" + erlang?.let { ", Erlang $it" }.orEmpty()

/** Whether a row's item or text is a mise entry, before mise is chosen or after. */
internal fun isMiseEntry(text: String): Boolean = text.removePrefix("Use ").startsWith("mise:")

/** Whether a row's item or text is "<No SDK>". */
internal fun isNoSdk(text: String): Boolean = "No SDK" in text

/** What the Project SDK row shows with no project SDK, as the platform draws it. */
internal const val NO_PROJECT_SDK = "<No Project SDK>"

internal fun isNoProjectSdk(text: String): Boolean = NO_PROJECT_SDK in text

/** Whether a row's item or text is "Project SDK", the project SDK inherited. */
internal fun isProjectSdk(text: String): Boolean = text.startsWith(PROJECT_ROW)

/** Whether a row's text is "Project SDK" naming [sdk]. */
internal fun showsProjectSdk(text: String, sdk: String): Boolean = isProjectSdk(text) && sdk in text

/** Under [row], one SDK is on [install], paired with [erlang]; its name. */
internal fun Driver.checkOneSdkMade(rows: Rows, row: String, install: String, erlang: String): String =
    checkOneSdkAt(rows, row, install).also { checkPaired(rows, row, it, erlang) }

/** Under [row], no SDK is on [install] once the take-out is done, and the table's SDKs are still [names]. */
internal fun Driver.checkNoSdkMade(rows: Rows, row: String, install: String, names: List<String>) {
    rows.check(row, "no SDK on the install: ${sdksAt(install)}", appears("the take-out", 10.seconds) { sdksAt(install).isEmpty() })
    val now = tableNames()
    rows.check(row, "no new SDK of any kind: $now", now == names)
}

/** Under [label], the chooser is showing and enabled. */
internal fun Driver.checkChooserShows(rows: Rows, label: String) {
    rows.check(label, "the chooser is showing and enabled", chooser().let { it.shows() && it.isEnabled() })
}

/**
 * In the chooser, [elixir] picked in the focused row, already paired with [erlang] before OK, and OK: the chooser closes
 * and [elixir] is saved paired with [erlang]. [rows] here are the results, [row] the result row. A row draws an SDK's
 * name and version only, so the pairing is read from the table.
 */
internal fun Driver.pickInChooser(rows: Rows, row: String, elixir: String, erlang: String) {
    chooser().apply {
        waitUntilReady()
        val names = xx(SDK_FIELD).list().mapNotNull { it.component.getAccessibleContext()?.getAccessibleName() }
        val focused = focusedRow(names)
        rows.check(row, "a row of $names has the focus", focused != null)
        pickInRow(focused ?: names.first(), isSdk(elixir))
        driver.checkPaired(rows, row, elixir, erlang)
        clickButtonText("OK")
    }
    rows.check(row, "OK closes the chooser", chooserCloses())
    checkPaired(rows, row, elixir, erlang)
}
