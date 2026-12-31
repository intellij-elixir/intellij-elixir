package org.elixir_lang.model.psi.callback

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.declaresEntry
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.Callback as CallbackElement

/** The callbacks a behaviour declares, decided here for the walk and the expansion alike. */
internal object BehaviourCallbacks {
    /** A callback a behaviour declares: its [declaration], and [element], the `@callback` or `@macrocallback` that declares it. */
    class Entry(val declaration: Declaration, val element: Call) {
        /** The `@callback` or `@macrocallback` its docs are read from. */
        val attribute: AtUnqualifiedNoParenthesesCall<*>? get() = element as? AtUnqualifiedNoParenthesesCall<*>

        /** Its symbols, one for each arity it takes. */
        val callbacks: List<Callback>
            @RequiresReadLock
            get() = attribute?.let { Callback.fromModuleAttribute(it, declaration) }.orEmpty()
    }

    /** The callbacks [behaviour], a module's definition, writes in its body, in order. */
    @RequiresReadLock
    fun written(behaviour: Call): List<Entry> =
        CallDefinitionClause.modularChildCalls(behaviour).filter { CallbackElement.`is`(it) }.mapNotNull { attribute ->
            ProgressManager.checkCanceled()

            Declarations.first(Form.CALLBACK, attribute, ResolveState.initial())?.let { Entry(it, attribute) }
        }

    /**
     * The callbacks of [name], or of every name where it is `null`, of the behaviour [module], an atom, which [located]'s
     * `.beam` holds: those its attached source writes, kept only where the `.beam`'s `behaviour_info(:callbacks)` lists
     * them, so a module that is no behaviour has none. `null` with no source attached.
     */
    @RequiresReadLock
    fun of(located: ProjectModules.Located.Compiled, module: String, name: String?): List<Entry>? {
        val source = located.source ?: return null
        val listed = when (val behaviour = (located.exports as? ModuleExports.Present)?.behaviour) {
            ModuleExports.Behaviour.None -> emptyList()
            is ModuleExports.Behaviour.Callbacks -> behaviour.declared
            ModuleExports.Behaviour.Unreadable, null -> null
        }
        if (listed?.isEmpty() == true) return emptyList()

        return NameIndex.callbacks(source, Module.indexName(module)).named(name)
            .filter { head -> listed == null || listed.any { head.declaration.declaresEntry(it.nameArity, it.macro) } }
            .map { Entry(it.declaration, it.call) }
    }
}
