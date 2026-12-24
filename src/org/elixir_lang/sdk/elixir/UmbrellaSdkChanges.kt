package org.elixir_lang.sdk.elixir

import com.intellij.openapi.module.Module
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.sdk.choice.noSdkToGive
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry

/** Each module's Elixir SDK [Entry] as [saved] and as Project Structure would save it, [pending]. */
internal class UmbrellaSdkChanges(private val saved: Map<Module, Entry>, private val pending: Map<Module, Entry>) {
    val changed: Set<Module> = pending.keys.filterTo(mutableSetOf()) { saved[it] != pending[it] }

    /** What Apply does. */
    sealed interface Answer {
        data class Refused(val sentence: String) : Answer

        /** Each app that takes its umbrella's entry, to that entry. */
        data class Given(val entries: Map<Module, Entry>) : Answer
    }

    /**
     * What Apply does, where each umbrella app's root is its one of [savedRoots] as saved and of [roots] as the dialog would
     * save it ([ElixirSdkAssignment.appRoots]). [withSdk] are the modules that would have an Elixir SDK, and [broken] says
     * why a [changed] module's SDK doesn't work. A sentence calls a module by its [name].
     */
    @RequiresReadLock
    fun answer(
        savedRoots: Map<Module, Module>,
        roots: Map<Module, Module>,
        withSdk: Set<Module>,
        broken: Map<Module, String>,
        name: (Module) -> String,
    ): Answer {
        // An app that comes under its umbrella in the dialog and names no SDK has none to lose.
        val joining = roots.filter { (app, root) -> savedRoots[app] != root && pending[app] !is Entry.Named }.keys
        val given = roots.filter { (app, root) -> root in changed || app in joining }.mapValues { (_, root) -> pending.getValue(root) }
        val applied = pending + given
        val refusal = (given.keys - joining).groupBy(roots::getValue).firstNotNullOfOrNull { (root, apps) ->
            // An app the user didn't change that shares its root's SDK is cleared with it.
            val losing = apps.filter { app ->
                app in withSdk && (app in changed || ElixirSdkAssignment.splitFrom(app, root, saved::getValue) != null)
            }
            noSdkToGive(losing, given = root in withSdk, name)
        }
            ?: roots.firstNotNullOfOrNull { (app, root) -> SdkPickRefusal.ofSplit(app, root, applied::getValue, name) }
            ?: broken.filterKeys { it !in given }.values.firstOrNull()
        return refusal?.let(Answer::Refused) ?: Answer.Given(given)
    }
}
