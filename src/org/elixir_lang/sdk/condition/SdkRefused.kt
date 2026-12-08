package org.elixir_lang.sdk.condition

import com.intellij.execution.CantRunException
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil

/** A feature can't run for [refusal], which its message gives. */
class SdkRefused(val refusal: SdkRefusal) : CantRunException.CustomProcessedCantRunException() {
    override val message: String get() = refusal.sentence
}

/** Tells why a feature the user started can't run. */
object SdkRefusals {
    /** The notification group of every refusal of a feature that can't run. */
    private const val GROUP = "Elixir"

    /**
     * Posts "Can't run '[name]': " and each distinct one of [refusals]' sentences, with the links of each cause's
     * notice. With no [project], links that need one are left out.
     */
    fun report(project: Project?, name: String, refusals: List<SdkRefusal>) {
        if (refusals.isEmpty()) return
        val text = "Can't run '$name': " + refusals.distinct().joinToString(" ", transform = SdkRefusal::sentence)
        val notices = noticesOf(refusals, project?.let(::toolManagerOffers).orEmpty())
        Notification(GROUP, "", StringUtil.escapeXmlEntities(text), NotificationType.ERROR)
            .addLinks(notices.flatMap { linksOf(project, it) })
            .notify(project)
    }
}
