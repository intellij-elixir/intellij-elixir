package org.elixir_lang.sdk.condition

import com.intellij.execution.CantRunException
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import java.util.concurrent.Callable

/** A feature can't run for [refusal], which its message gives. */
class SdkRefused(val refusal: SdkRefusal) : CantRunException.CustomProcessedCantRunException() {
    override val message: String get() = refusal.sentence
}

/** Tells why a feature the user started can't run. */
object SdkRefusals {
    /** The notification group of every refusal of a feature that can't run. */
    private const val GROUP = "Elixir"

    /**
     * Reads, in one read action, the condition of each module [modules] gives there, [report]s the refused ones as
     * [name]'s, by module name, and gives the Elixir SDK of each one that runs, in order.
     */
    fun elixirSdksOrReport(project: Project, name: String, modules: () -> Collection<Module>): Map<Module, Sdk> {
        val (conditions, splitRoots) = ReadAction.nonBlocking(Callable {
            val roots = SdkConditions.umbrellaRoots(project)
            val conditions = modules().associateWith { module ->
                ProgressManager.checkCanceled()
                SdkConditions.of(module, roots)
            }
            conditions to SdkConditions.splits(roots).roots
        }).executeSynchronously()
        val refusals = conditions.entries.sortedWith(byName { it.key.name }).mapNotNull { (it.value as? Refused)?.refusal }
        report(project, name, refusals, roots = splitRoots)

        return conditions.mapNotNull { (module, condition) -> (condition as? Runs)?.let { module to it.elixir } }.toMap()
    }

    /** What a refusal of the feature [name] is headed with. */
    fun title(name: String): String = "Can't run '$name'"

    /**
     * Posts [name]'s [title] with [sentences], each distinct one of [refusals]' as the banner says it unless given, a
     * link asking the chooser for the modules [toChoose], if any, and the links of each refusal's notice, [roots] those of
     * the umbrella apps split from them. With no [project], links that need one are left out.
     */
    fun report(
        project: Project?,
        name: String,
        refusals: List<SdkRefusal>,
        sentences: List<String>? = null,
        toChoose: List<Module> = emptyList(),
        roots: Map<String, String> = emptyMap(),
    ) {
        val notices = noticesOf(refusals, project?.let(::toolManagerAnalysis), roots = roots)
        val told = (sentences ?: refusals.distinct().map { it.sentenceIn(notices) }).ifEmpty { return }
        val text = "${title(name)}: " + told.joinToString(" ")
        val names = toChoose.map(Module::getName)
        val choose = project?.let { choose(it, names, { names }) }
        Notification(GROUP, "", StringUtil.escapeXmlEntities(text), NotificationType.ERROR)
            .addLinks(listOfNotNull(choose) + notices.flatMap { linksOf(project, it) })
            .notify(project)
    }
}
