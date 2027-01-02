package org.elixir_lang.model.psi.callback

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.beam.psi.BeamFileImpl
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Behaviour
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
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.Callback as CallbackElement

/** The callbacks a behaviour declares, decided here for the walk and the expansion alike. */
internal object BehaviourCallbacks {
    /**
     * A callback a behaviour declares: its [declaration], and [element], the `@callback` or `@macrocallback` that declares
     * it, or the `.beam`'s module where only its list is known.
     */
    data class Entry(val declaration: Declaration, val element: PsiElement) {
        /** The `@callback` or `@macrocallback` that declares it, in the decompiled text where only a `.beam`'s list is known. */
        val attribute: AtUnqualifiedNoParenthesesCall<*>?
            @RequiresReadLock
            get() = element as? AtUnqualifiedNoParenthesesCall<*> ?: callbacks.firstOrNull()?.attribute()

        /** Its symbols, one for each arity it takes: none where a macro that writes it is its [element]. */
        val callbacks: List<Callback>
            @RequiresReadLock
            get() = when (element) {
                is AtUnqualifiedNoParenthesesCall<*> -> Callback.fromModuleAttribute(element, declaration)
                is BeamModule -> listOfNotNull(Callback.listed(element, declaration))
                else -> emptyList()
            }
    }

    /**
     * The callbacks of [names] that [behaviours], each looked up from where it is written, declare: as its `.beam`
     * [decides][decided], else as its source writes them.
     */
    @RequiresReadLock
    fun of(behaviours: List<Behaviour>, names: Set<String>): List<Entry> =
        behaviours
            .flatMap(::definitions)
            // A behaviour looked up from two places is one.
            .distinct()
            .groupBy { (beam, definition) -> beam ?: definition }
            .values
            .flatMap { copies ->
                val beam = copies.first().first
                val definitions = copies.map { (_, definition) -> definition }
                val source = { definitions.filterIsInstance<Call>().flatMap(::written).filter { it.declaration.name in names } }

                if (beam == null) {
                    source()
                } else {
                    val project = definitions.first().project
                    val listed = listed(ProjectModules.getInstance(project).exports(beam))?.filter { it.nameArity.name in names }

                    decided(listed, source, beam) {
                        definitions.firstNotNullOfOrNull { it as? BeamModule } ?: BeamFileImpl.moduleOf(project, beam)
                    }.orEmpty()
                }
            }
            // One source may be paired with a `.beam` from one place and with none from another.
            .distinct()

    /** What the name of [behaviour] resolves to where it is looked up, with each `.beam` that is it or is paired with it. */
    @RequiresReadLock
    private fun definitions(behaviour: Behaviour): List<Pair<VirtualFile?, PsiElement>> {
        val asker = behaviour.from.containingFile.originalFile
        val modules = ProjectModules.getInstance(asker.project)
        val atom = Module.atom(behaviour.name)

        return ModuleResolver.resolvePreferred(behaviour.from, behaviour.name, incompleteCode = false, inScope = false)
            .map { it.element }
            .flatMap { definition ->
                val file = definition.containingFile.originalFile.virtualFile
                val beams = when {
                    definition is BeamModule -> listOf(file)
                    file != null && atom != null -> modules.beamsOf(asker, atom, file)
                    else -> emptyList()
                }

                beams.ifEmpty { listOf(null) }.map { it to definition }
            }
    }

    /** The `@callback` or `@macrocallback` that the decompiled text of [file], a `.beam`, writes for [callback]. */
    @RequiresBackgroundThread(generateAssertion = false)
    @RequiresReadLock
    fun decompiled(file: PsiCompiledFile, callback: Callback): AtUnqualifiedNoParenthesesCall<*>? =
        (ProjectModules.getInstance(file.project).mirror(file.virtualFile)?.modulars()?.singleOrNull() as? Call)
            ?.let(::written)
            ?.firstOrNull { it.declaration.declaresEntry(NameArity(callback.name, callback.arity), callback.macro) }
            ?.attribute

    /** The callbacks [behaviour], a `.beam`'s module, lists. */
    @RequiresReadLock
    fun of(behaviour: BeamModule): List<Entry> {
        val beam = behaviour.containingFile.originalFile.virtualFile

        return listed(ProjectModules.getInstance(behaviour.project).exports(beam))?.let { entries(it, beam, behaviour) }.orEmpty()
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
        val listed = listed(located.exports)?.filter { name == null || it.nameArity.name == name }
        val written = {
            located.source?.let { source ->
                NameIndex.callbacks(source, Module.indexName(module)).named(name).map { Entry(it.declaration, it.call) }
            }
        }

        return decided(listed, written, located.beam, compiled)
    }

    /**
     * The callbacks [listed] by [beam], the `.beam` of the module [compiled] gives: each as its attached source [writes][written]
     * it, else as the `.beam` lists it. What is written where there is no list; `null` where there is no source either.
     */
    private fun decided(
        listed: List<ModuleExports.Behaviour.Callback>?,
        written: () -> List<Entry>?,
        beam: VirtualFile,
        compiled: () -> BeamModule?,
    ): List<Entry>? {
        if (listed?.isEmpty() == true) return emptyList()
        val source = written()
        if (listed == null) return source

        val kept = source.orEmpty().filter { entry -> listed.any { entry.declaration.declaresEntry(it.nameArity, it.macro) } }
        // What a macro writes, as `defprotocol`'s `def` does each of a protocol's.
        val unwritten = listed.filter { callback -> kept.none { it.declaration.declaresEntry(callback.nameArity, callback.macro) } }
        if (unwritten.isEmpty()) return kept

        return compiled()?.let { kept + entries(unwritten, beam, it) } ?: kept.takeIf { source != null }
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
