package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.containers.CollectionFactory
import org.elixir_lang.NameArity
import org.elixir_lang.beam.psi.CallDefinition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.isContract
import org.elixir_lang.expander.ExpanderSource.Probe
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.index.ModularName
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.beam.psi.Module as BeamModule

/** A declaration a source file writes, the call that declares it, and its head as [DeclaringForm.head] finds it. */
internal class WrittenHead(val declaration: Declaration, val call: Call, val written: PsiElement?)

/** [T]s by name, held in name order. */
internal class NameIndex<T> private constructor(byName: Map<String, List<T>>) {
    private val byName: Map<String, List<T>> = Examined(byName)

    /** [name]'s, or every name's when [name] is `null`. */
    fun named(name: String?): List<T> = if (name == null) byName.values.flatten() else byName[name].orEmpty()

    /** [map], counting [Probe.Counter.EXAMINED] for each [T] a read yields, however the read goes. */
    private class Examined<T>(private val map: Map<String, List<T>>) : AbstractMap<String, List<T>>() {
        override val entries: Set<Map.Entry<String, List<T>>> =
            object : AbstractSet<Map.Entry<String, List<T>>>() {
                override val size: Int get() = map.size

                override fun iterator(): Iterator<Map.Entry<String, List<T>>> {
                    val iterator = map.entries.iterator()

                    return object : Iterator<Map.Entry<String, List<T>>> {
                        override fun hasNext(): Boolean = iterator.hasNext()

                        override fun next(): Map.Entry<String, List<T>> = iterator.next().also { examined(it.value) }
                    }
                }
            }

        override fun get(key: String): List<T>? = map[key]?.also(::examined)

        override fun containsKey(key: String): Boolean = map.containsKey(key)

        private fun examined(items: List<T>) = Probe.count(Probe.Counter.EXAMINED, items.size)
    }

    /** What a source file writes for a module: the [heads] it defines, and apart from them its [callbacks]. */
    private class Written(val heads: NameIndex<WrittenHead>, val callbacks: NameIndex<WrittenHead>)

    companion object {
        private val tables =
            CollectionFactory.createConcurrentWeakIdentityMap<DefinitionTable, NameIndex<Map.Entry<NameArity, DefinitionTable.Entry>>>()
        private val imports = CollectionFactory.createConcurrentWeakIdentityMap<Env.Imports, NameIndex<NameArity>>()
        private val exports = CollectionFactory.createConcurrentWeakIdentityMap<ModuleExports.Present, NameIndex<NameArity>>()
        private val definitions = Key.create<CachedValue<NameIndex<CallDefinition>>>("org.elixir_lang.expander.NameIndex.definitions")
        private val heads = Key.create<CachedValue<ConcurrentHashMap<String, Written>>>("org.elixir_lang.expander.NameIndex.heads")
        private val modularHeads = Key.create<CachedValue<NameIndex<WrittenHead>>>("org.elixir_lang.expander.NameIndex.modularHeads")

        /**
         * [table]'s named definitions, leaving out an entry a definition's defaults added while a definition of its name
         * still answers its arity through defaults. One overridden without them leaves it the only entry at that arity.
         */
        fun of(table: DefinitionTable): NameIndex<Map.Entry<NameArity, DefinitionTable.Entry>> =
            tables.computeIfAbsent(table) {
                val throughDefaults = it.entries.flatMapTo(HashSet()) { (nameArity, entry) ->
                    DefinitionTable.defaultArities(nameArity.arity, entry.defaults).map { arity -> NameArity(nameArity.name, arity) }
                }

                of(it.entries.entries.filterNot { (nameArity, entry) -> entry.default && nameArity in throughDefaults }) { (nameArity, _) ->
                    nameArity.name
                }
            }

        fun of(imports: Env.Imports): NameIndex<NameArity> =
            this.imports.computeIfAbsent(imports) { of(it.nameArities, NameArity::name) }

        /** [exports]' functions, as a remote call reaches them, and macros. */
        fun of(exports: ModuleExports.Present): NameIndex<NameArity> =
            this.exports.computeIfAbsent(exports) { of(it.exported + it.macros, NameArity::name) }

        /** [module]'s decompiled definitions, held on the module: they reference it, so a weak map would never drop it. */
        fun of(module: BeamModule): NameIndex<CallDefinition> =
            CachedValuesManager.getManager(module.project).getCachedValue(module, definitions, {
                CachedValueProvider.Result.create(
                    of(module.callDefinitions().toList()) { it.nameArityInterval.name },
                    ModificationTracker.NEVER_CHANGED,
                )
            }, false)

        /**
         * The heads [file] writes for [module], an index name, as the walk declares them, where [file] defines [module]
         * once; none otherwise. Held on [file] until it changes.
         */
        @RequiresReadLock
        fun of(file: ElixirFile, module: String): NameIndex<WrittenHead> = written(file, module).heads

        /** The `@callback`s and `@macrocallback`s [file] writes for [module], as [of] gives the heads. */
        @RequiresReadLock
        fun callbacks(file: ElixirFile, module: String): NameIndex<WrittenHead> = written(file, module).callbacks

        /** The modulars, nested ones included, that [scope] defines for [indexName], a module's index name. */
        @RequiresReadLock
        fun modulars(project: Project, scope: GlobalSearchScope, indexName: String): Collection<NamedElement> =
            StubIndex.getElements(ModularName.KEY, indexName, project, scope, NamedElement::class.java)

        private fun written(file: ElixirFile, module: String): Written {
            val byModule = CachedValuesManager.getCachedValue(file, heads) {
                CachedValueProvider.Result.create(ConcurrentHashMap<String, Written>(), file)
            }

            return byModule.getOrPut(module) {
                // A `@callback` declares nothing a module defines, so the callbacks are indexed apart.
                val (callbacks, defined) = writtenHeads(file, module).partition { isContract(it.declaration) }

                Written(of(defined) { it.declaration.name }, of(callbacks) { it.declaration.name })
            }
        }

        private fun writtenHeads(file: ElixirFile, module: String): List<WrittenHead> {
            val modular = modulars(file.project, GlobalSearchScope.fileScope(file), module).singleOrNull() as? Call ?: return emptyList()

            return writtenHeads(modular)
        }

        /**
         * The heads [modular]'s body writes, as the walk declares them, held on [modular] until its file changes: a `.beam`'s
         * decompiled `defmodule`, which no index serves, is walked once however many of its finds are placed.
         */
        @RequiresReadLock
        fun of(modular: Call): NameIndex<WrittenHead> =
            CachedValuesManager.getCachedValue(modular, modularHeads) {
                CachedValueProvider.Result.create(of(writtenHeads(modular)) { it.declaration.name }, modular.containingFile)
            }

        /** The heads [modular]'s body writes, in the order it writes them, as the walk declares them. */
        private fun writtenHeads(modular: Call): List<WrittenHead> =
            declaring(modular).flatMap { (call, form) ->
                Declarations.of(form, call, ResolveState.initial()).mapNotNull { spelled ->
                    spelled.declaration?.let { WrittenHead(it, call, DeclaringForm.head(call, form, it.name, it.arity)) }
                }
            }

        /** The calls [modular]'s body declares with, in order, each with its [DeclaringForm.shapedForm]. */
        @RequiresReadLock
        fun declaring(modular: Call): List<DeclaringForm.Declaring> =
            CallDefinitionClause.modularChildCalls(modular).mapNotNull { call ->
                ProgressManager.checkCanceled()

                DeclaringForm.shapedForm(call)?.let { DeclaringForm.Declaring(call, it) }
            }

        private fun <T> of(items: Collection<T>, name: (T) -> String): NameIndex<T> {
            Probe.count(Probe.Counter.INDEXED, items.size)
            val byName = TreeMap<String, MutableList<T>>()
            for (item in items) byName.getOrPut(name(item)) { mutableListOf() }.add(item)

            return NameIndex(byName)
        }
    }
}
