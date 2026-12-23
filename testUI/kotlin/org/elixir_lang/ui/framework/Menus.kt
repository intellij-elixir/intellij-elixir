package org.elixir_lang.ui.framework

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.ui.code_intelligence.PerformedActions
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [pick] opens a menu and clicks an item in it. The IDE can close the menu before the click lands, so [pick] runs again,
 * up to [ATTEMPTS] times, until the item's action has run: [isItems] tells the item's action from the menu button's by the
 * id of the last action run, which is null for an action that isn't registered.
 */
internal fun <T> Driver.pickInMenu(isItems: (actionId: String?) -> Boolean = { true }, pick: () -> T): T {
    val actions = utility(PerformedActions::class).getInstanceEx()
    fun ran() = actions.getLastPreformedActionId().let { it != NONE_RUN && isItems(it) }
    var failure: Throwable? = null
    for (attempt in 1..ATTEMPTS) {
        actions.setLastPreformedActionId(NONE_RUN)
        val picked = runCatching(pick)
        val done = if (picked.isSuccess) runCatching { waitFor("the menu item's action to run", RUN, POLL) { ran() } }.isSuccess else ran()
        if (picked.isSuccess && done) return picked.getOrThrow()
        failure = picked.exceptionOrNull() ?: IllegalStateException("the menu item was clicked and its action didn't run")
        // Its action ran, so another pick would run it twice.
        if (done) break
        println("menu pick $attempt of $ATTEMPTS failed: $failure")
        withContext(OnDispatcher.EDT) { utility(MenuSelection::class).defaultManager().clearSelectedPath() }
    }
    throw checkNotNull(failure)
}

private const val ATTEMPTS = 3
private const val NONE_RUN = "none run"
private val RUN = 5.seconds
private val POLL = 100.milliseconds

@Remote("javax.swing.MenuSelectionManager")
internal interface MenuSelection {
    fun defaultManager(): MenuSelection
    fun clearSelectedPath()
}
