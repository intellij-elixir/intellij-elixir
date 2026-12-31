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
import org.elixir_lang.Arity
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.beam.MacroNameArity
import org.elixir_lang.beam.psi.CallDefinition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.isContract
import org.elixir_lang.declaration.startLine
import org.elixir_lang.expander.ExpanderSource.Probe
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.psi.stub.type.call.Stub
import java.util.IdentityHashMap
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.structure_view.element.Type as TypeElement

/** A declaration a source file writes, the call that declares it, and its head as [DeclaringForm.head] finds it. */
internal class WrittenHead(val declaration: Declaration, val call: Call, val written: PsiElement?)

/** The `@type`, `@typep` or `@opaque` [call] that defines the type [nameArity]. */
internal class WrittenType(val nameArity: NameArity, val call: Call)

/**
 * A head a `quote` writes, which the code that runs the `quote` injects elsewhere.
 *
 * @property arity `null` where the head writes no one arity
 * @property clause the clause of the module that writes the `quote`, `null` in none
 * @property nested the last segment of the module the `quote` writes round it, [Module.NO_VALUE] where that isn't read, `null`
 *   where it writes none
 */
internal class QuotedHead private constructor(
    val name: String,
    val arity: Arity?,
    val kind: Kind,
    val call: Call,
    written: PsiElement?,
    val clause: Clause?,
    val nested: String?,
) {
    constructor(head: WrittenHead, clause: Clause?, nested: String?) : this(
        head.declaration.name,
        head.declaration.identity()?.arity,
        Kind.of(head.declaration.capabilities.compileTime, isContract(head.declaration)),
        head.call,
        head.written,
        clause,
        nested,
    )

    constructor(type: WrittenType, clause: Clause?, nested: String?) :
        this(type.nameArity.name, type.nameArity.arity, Kind.TYPE, type.call, written = null, clause, nested)

    /** The line of the head, which `quote location: :keep` stores. */
    val line: Int = startLine(written ?: call)

    /** What a head declares. */
    enum class Kind {
        FUNCTION, MACRO, CALLBACK, MACROCALLBACK, TYPE;

        companion object {
            fun of(macro: Boolean, callback: Boolean): Kind =
                if (callback) if (macro) MACROCALLBACK else CALLBACK else if (macro) MACRO else FUNCTION
        }
    }

    /** The [index]th of the [count] clauses with a body the source writes for the definition debug info stores as [key]. */
    data class Clause(private val key: MacroNameArity, private val index: Int, private val count: Int) {
        /** Whether this is [compiled], which isn't known where the two counts differ, as where an arm of an `if` wasn't compiled. */
        fun isOf(compiled: CompiledClause): Boolean =
            key == compiled.key && index == compiled.index && count == compiled.count
    }
}

/**
 * What the `quote` that wrote an injected head has to write.
 *
 * @property nested the index name of the module that defines it, where the code that injected it wrote that module too
 * @property line the line `quote location: :keep` stored
 */
internal data class QuotedShape(
    val name: String,
    val arity: Int,
    val kind: QuotedHead.Kind,
    val nested: String?,
    val line: Int?,
) {
    fun isWrittenBy(quoted: QuotedHead): Boolean =
        quoted.arity == arity &&
            quoted.kind == kind &&
            if (nested == null) quoted.nested == null
            else quoted.nested == nested.substringAfterLast('.') || quoted.nested == Module.NO_VALUE
}

/**
 * The head at [index] of [siblings], the heads of its definition that one call injected from [clause], in the order they
 * were written.
 */
internal data class SoughtHead(val siblings: List<QuotedShape>, val index: Int, val clause: CompiledClause) {
    /**
     * The one call of [quoted] that writes this head: on its `keep:` line, else in the `quote`s [clause] writes. Of
     * several, the one at this head's place among the siblings that have the same several; `null` where the two counts
     * differ.
     */
    fun writtenIn(quoted: NameIndex<QuotedHead>): Call? {
        val calls = calls(quoted, siblings[index])
        if (calls.size <= 1) return calls.singleOrNull()
        val alike = siblings.indices.filter { siblings[it] == siblings[index] || calls(quoted, siblings[it]) == calls }

        return if (alike.size == calls.size) calls[alike.indexOf(index)] else null
    }

    private fun calls(quoted: NameIndex<QuotedHead>, shape: QuotedShape): List<Call> {
        val shaped = quoted.named(shape.name).filter(shape::isWrittenBy)

        return shaped.filter { it.line == shape.line }
            .ifEmpty { shaped.filter { it.clause?.isOf(clause) == true } }
            .map(QuotedHead::call)
    }
}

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

    /** What a source file writes for a module: the [heads] it defines, and apart from them its [callbacks] and [types]. */
    private class Written(val heads: NameIndex<WrittenHead>, val callbacks: NameIndex<WrittenHead>, val types: NameIndex<WrittenType>)

    companion object {
        private val tables =
            CollectionFactory.createConcurrentWeakIdentityMap<DefinitionTable, NameIndex<Map.Entry<NameArity, DefinitionTable.Entry>>>()
        private val imports = CollectionFactory.createConcurrentWeakIdentityMap<Env.Imports, NameIndex<NameArity>>()
        private val exports = CollectionFactory.createConcurrentWeakIdentityMap<ModuleExports.Present, NameIndex<NameArity>>()
        private val definitions = Key.create<CachedValue<NameIndex<CallDefinition>>>("org.elixir_lang.expander.NameIndex.definitions")
        private val heads = Key.create<CachedValue<ConcurrentHashMap<String, Written>>>("org.elixir_lang.expander.NameIndex.heads")
        private val quotedHeads =
            Key.create<CachedValue<ConcurrentHashMap<String, NameIndex<QuotedHead>>>>("org.elixir_lang.expander.NameIndex.quotedHeads")
        private val modularHeads = Key.create<CachedValue<NameIndex<WrittenHead>>>("org.elixir_lang.expander.NameIndex.modularHeads")

        /**
         * [table]'s named definitions, leaving out an entry a definition's defaults added while a definition of its name
         * still answers its arity through defaults. One overridden without them leaves it the only entry at that arity.
         */
        fun of(table: DefinitionTable): NameIndex<Map.Entry<NameArity, DefinitionTable.Entry>> =
            tables.computeIfAbsent(table) {
                val throughDefaults = it.entries.keys.flatMapTo(HashSet()) { nameArity ->
                    DefinitionTable.defaultArities(nameArity.arity, it.declaring(nameArity)!!.defaults)
                        .map { arity -> NameArity(nameArity.name, arity) }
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

        /** The types each modular of [file] that defines [module], an index name, writes. Held on [file] until it changes. */
        @RequiresReadLock
        fun types(file: ElixirFile, module: String): NameIndex<WrittenType> = written(file, module).types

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
                val modulars = modulars(file.project, GlobalSearchScope.fileScope(file), module)
                val (callbacks, defined) = (modulars.singleOrNull() as? Call)?.let { writtenHeads(it) }.orEmpty().partition { isContract(it.declaration) }
                val types = modulars.filterIsInstance<Call>().flatMap(::types)

                Written(of(defined) { it.declaration.name }, of(callbacks) { it.declaration.name }, of(types) { it.nameArity.name })
            }
        }

        /** The modular that defines [module], an index name, where [file] defines it once. */
        private fun modular(file: ElixirFile, module: String): Call? =
            modulars(file.project, GlobalSearchScope.fileScope(file), module).singleOrNull() as? Call

        /** The heads the `quote`s of [module], an index name, write in [file], where it defines [module] once. Held on [file] until it changes. */
        @RequiresReadLock
        fun quoted(file: ElixirFile, module: String): NameIndex<QuotedHead> =
            quotedByModule(file).getOrPut(module) {
                of(modular(file, module)?.let { quotedHeads(it) }.orEmpty(), QuotedHead::name)
            }

        /** [quoted] where it is held already, else `null`; this parses nothing. */
        @RequiresReadLock
        fun quotedHeld(file: ElixirFile, module: String): NameIndex<QuotedHead>? = quotedByModule(file)[module]

        private fun quotedByModule(file: ElixirFile): ConcurrentHashMap<String, NameIndex<QuotedHead>> =
            CachedValuesManager.getCachedValue(file, quotedHeads) {
                CachedValueProvider.Result.create(ConcurrentHashMap<String, NameIndex<QuotedHead>>(), file)
            }

        private fun quotedHeads(modular: Call): List<QuotedHead> {
            val clauses = IdentityHashMap<Call, QuotedHead.Clause>()
            for ((key, calls) in mirroredClauses(modular)) {
                // Debug info has no clause for a head with no body.
                val withBodies = calls.filter(Call::hasDoBlockOrKeyword)
                withBodies.forEachIndexed { index, call -> clauses[call] = QuotedHead.Clause(key, index, withBodies.size) }
            }
            val heads = mutableListOf<QuotedHead>()

            fun addHeads(body: Call, clause: QuotedHead.Clause?, nested: String?) {
                writtenHeads(body).mapTo(heads) { QuotedHead(it, clause, nested) }
                types(body).mapTo(heads) { QuotedHead(it, clause, nested) }
            }

            fun walk(element: PsiElement, within: QuotedHead.Clause?, inQuote: Boolean) {
                for (child in element.children) {
                    ProgressManager.checkCanceled()
                    val call = child as? Call
                    val clause = call?.let(clauses::get) ?: within
                    val quote = call != null && QuoteMacro.`is`(call)

                    if (call != null && Stub.isModular(call)) {
                        // One outside a `quote` is a module of its own.
                        if (!inQuote) continue
                        val nested = SyntacticCall.stubBuild(call).canonicalName()?.substringAfterLast('.') ?: Module.NO_VALUE
                        addHeads(call, clause, nested)
                    } else if (quote) {
                        addHeads(call, clause, nested = null)
                    }
                    walk(child, clause, inQuote || quote)
                }
            }
            walk(modular, null, false)

            return heads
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

        /** The types [modular]'s body writes a name and arity for, in order. */
        @RequiresReadLock
        fun types(modular: Call): List<WrittenType> =
            CallDefinitionClause.modularChildCalls(modular).mapNotNull { call ->
                ProgressManager.checkCanceled()

                TypeElement.nameArity(call)?.let { WrittenType(it, call) }
            }

        private fun <T> of(items: Collection<T>, name: (T) -> String): NameIndex<T> {
            Probe.count(Probe.Counter.INDEXED, items.size)
            val byName = TreeMap<String, MutableList<T>>()
            for (item in items) byName.getOrPut(name(item)) { mutableListOf() }.add(item)

            return NameIndex(byName)
        }
    }
}
