package org.elixir_lang.ui.framework

import com.intellij.driver.sdk.ui.components.elements.BalloonUiComponent
import com.intellij.driver.sdk.ui.components.elements.JLabelUiComponent
import com.intellij.driver.sdk.ui.components.elements.popupMenu
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitFor
import kotlin.time.Duration.Companion.seconds

/**
 * Clicks [this] balloon's link [text] and returns the links read on the way, in order: the row's, then those of its "More"
 * menu when [text] had no room in the row. How many fit the row depends on the balloon's width, so only the order holds.
 */
fun BalloonUiComponent.clickLink(text: String): List<String> {
    val row = xx(ACTION_LINKS, JLabelUiComponent::class.java).list()
    val (more, links) = row.partition { it.getText() == MORE }
    val inRow = links.map { it.getText() }
    links.firstOrNull { it.getText() == text }?.let { link ->
        link.click()
        return inRow
    }
    val opensMenu = checkNotNull(more.firstOrNull()) { "the balloon shows neither '$text' nor '$MORE', only $inRow" }
    return inRow + driver.pickInMenu {
        opensMenu.click()
        val menu = driver.ui.popupMenu()
        waitFor("'$text' in the balloon's '$MORE' menu", 5.seconds, getter = { menu.itemsList() }) { text in it }.also { menu.select(text) }
    }
}

private const val MORE = "More"

/**
 * The links of the balloon's action row, "More" among them; the message's expand link sits outside it. The driver lists only
 * showing components, in screen order, so a link collapsed into "More" is absent. The row's class is private, so it is
 * matched by name: `byType` marks its string as a class reference, which can't resolve a private class.
 */
private val ACTION_LINKS =
    xQuery {
        contains(byAttribute("classhierarchy", $$"com.intellij.notification.impl.NotificationsManagerImpl$NotificationActionPanel "))
    } + xQuery { byType("com.intellij.ui.components.labels.LinkLabel") }
