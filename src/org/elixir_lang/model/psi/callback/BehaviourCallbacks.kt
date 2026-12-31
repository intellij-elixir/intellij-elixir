package org.elixir_lang.model.psi.callback

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.CompiledOrigin
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.declaresEntry
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.structure_view.element.Callback as CallbackElement

/** The callbacks a behaviour declares, decided here for the walk and the expansion alike. */
internal object BehaviourCallbacks {
    /**
     * A callback a behaviour declares: its [declaration], and [element], the `@callback` or `@macrocallback` that declares
     * it, or the `.beam`'s module where only its list is known.
     */
    class Entry(val declaration: Declaration, val element: PsiElement) {
        /** The `@callback` or `@macrocallback` its docs are read from, `null` where only a `.beam`'s list is known. */
        val attribute: AtUnqualifiedNoParenthesesCall<*>? get() = element as? AtUnqualifiedNoParenthesesCall<*>

        /** Its symbols, one for each arity it takes: none where no `@callback` is written. */
        val callbacks: List<Callback>
            @RequiresReadLock
            get() = attribute?.let { Callback.fromModuleAttribute(it, declaration) }.orEmpty()
    }

    /** The callbacks [behaviour], what a module's name resolves to, declares: those its source writes, else those its `.beam` lists. */
    @RequiresReadLock
    fun of(behaviour: PsiElement): List<Entry> =
        when (behaviour) {
            is Call -> written(behaviour)
            is BeamModule -> behaviour.containingFile.originalFile.virtualFile?.let { beam ->
                listed(ProjectModules.getInstance(behaviour.project).exports(beam))?.let { entries(it, beam, behaviour) }
            }.orEmpty()
            else -> emptyList()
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
     * `.beam` holds as [compiled]: those the `.beam`'s `behaviour_info(:callbacks)` lists, each as its attached source
     * writes it, else as the `.beam` lists it, so a module that is no behaviour has none. `null` where neither is known.
     */
    @RequiresReadLock
    fun of(located: ProjectModules.Located.Compiled, module: String, name: String?, compiled: () -> BeamModule?): List<Entry>? {
        val source = located.source
        val listed = listed(located.exports)
        if (listed?.isEmpty() == true) return emptyList()
        if (listed == null && source == null) return null

        val written = source?.let { NameIndex.callbacks(it, Module.indexName(module)).named(name) }.orEmpty()
            .filter { head -> listed == null || listed.any { head.declaration.declaresEntry(it.nameArity, it.macro) } }
            .map { Entry(it.declaration, it.call) }
        // What a macro writes, as `defprotocol`'s `def` does each of a protocol's.
        val unwritten = listed.orEmpty()
            .filter { name == null || it.nameArity.name == name }
            .filter { callback -> written.none { it.declaration.declaresEntry(callback.nameArity, callback.macro) } }
        if (unwritten.isEmpty()) return written

        return compiled()?.let { written + entries(unwritten, located.beam, it) } ?: written.takeIf { source != null }
    }

    /** The callbacks a module of [exports] lists, none where it is no behaviour; `null` where that can't be read. */
    private fun listed(exports: ModuleExports): List<ModuleExports.Behaviour.Callback>? =
        when (val behaviour = (exports as? ModuleExports.Present)?.behaviour) {
            ModuleExports.Behaviour.None -> emptyList()
            is ModuleExports.Behaviour.Callbacks -> behaviour.declared
            ModuleExports.Behaviour.Unreadable, null -> null
        }

    /** [callbacks], which the [beam] of [module] lists. */
    private fun entries(callbacks: List<ModuleExports.Behaviour.Callback>, beam: VirtualFile, module: BeamModule): List<Entry> =
        callbacks.map { (nameArity, macro) ->
            val origin = CompiledOrigin(beam, module.name, nameArity.name, nameArity.arity)
            val capabilities = (if (macro) Definer.DEFMACRO else Definer.DEF).capabilities

            Entry(Declaration(nameArity.name, ArityKnowledge.Exact(nameArity.arity), capabilities, Declared.Compiled(origin, contract = true)), module)
        }
}
