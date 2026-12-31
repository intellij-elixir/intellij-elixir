package org.elixir_lang.psi.impl.call

import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.Module.hasValuelessSegment
import org.elixir_lang.Module.nest
import org.elixir_lang.Module.split
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.__MODULE__
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.impl.ModuleName
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.stub.type.call.Stub.isModular

object CanonicallyNamedImpl {
    @RequiresReadLock
    fun canonicalName(stubBased: StubBased<*>): String? = canonicalName(SyntacticCall.stubBuild(stubBased))

    /** Elixir does not nest an implementation in the module around it, as it does a module or protocol. */
    @RequiresReadLock
    fun canonicalName(call: SyntacticCall): String? =
        if (isModular(call)) {
            if (Implementation.`is`(call)) {
                Implementation.name(call)
                    ?: "${Implementation.protocolName(call) ?: NO_VALUE}.${Implementation.forText(call) ?: NO_VALUE}"
            } else {
                nestedName(call) { enclosingModuleName(call) } ?: NO_VALUE
            }
        } else {
            call.name()
        }

    /**
     * The module a `defmodule` or `defprotocol` [call] declares: its name nested in the modules around it where every
     * segment has a value, else an [OwnIdentity], never shared by text, under which a module nested in it is named.
     * `null` for any other call: a `defimpl` keys to its protocol, as [canonicalName]'s readers do.
     */
    @RequiresReadLock
    fun identity(call: Call): String? = identity(SyntacticCall.of(call))

    @RequiresReadLock
    private fun identity(call: SyntacticCall): String? {
        if (!Module.isDeclaration(call)) return null

        return nestedName(call) { enclosingIdentity(call) }
            ?.takeUnless { NO_VALUE in split(it) }
            ?: OwnIdentity.of(SyntacticCall.call(call))
    }

    /**
     * The module [call] is named by: its [identity], else [Module.name], as for a `defimpl` or a macro whose block only its
     * expansion can place. `null` for a call whose block is no module's body, such as a `quote` or a `def`.
     */
    @RequiresReadLock
    fun identityOrName(call: Call): String? =
        identity(call) ?: if (CallDefinitionClause.startsNewScope(call) && !isModular(call)) null else Module.name(call)

    /**
     * What the module [call], whose [identityOrName] is [key], is shown as, [key] where nothing else is: a
     * `defmodule`'s or `defprotocol`'s canonical name where that is an atom, else its name as written. A [key] with no
     * valueless segment is that canonical name, shown as [valued] writes it; any other is an own identity, or nested in
     * one, whose canonical name is no atom, so the name as written is shown.
     */
    @RequiresReadLock
    fun shownName(call: Call, key: String, valued: (String) -> String = { it }): String =
        when {
            !hasValuelessSegment(key) -> valued(key)
            Module.isDeclaration(call) -> ModuleSymbol.moduleNameText(call)?.removePrefix(ELIXIR_PREFIX) ?: key
            else -> key
        }

    /** [name], written in [module], with `__MODULE__` expanded to [module]'s [identityOrName]. */
    @RequiresReadLock
    fun expandModuleIn(name: String, module: Call): String? = expandModule(name) { identityOrName(module) }

    /**
     * The name a module or protocol [call] declares, nested in [enclosing], the name `__MODULE__` has at it, unless it
     * is absolute; `null` only when it is `__MODULE__` at the top level.
     */
    @RequiresReadLock
    private fun nestedName(call: SyntacticCall, enclosing: () -> String?): String? {
        val moduleName = moduleName(call)
        val suffix = moduleName?.name ?: NO_VALUE

        return when {
            isModuleRelative(suffix) -> expandModule(suffix, enclosing)
            moduleName?.absolute == true -> suffix
            else -> enclosing()?.let { nest(it, suffix) } ?: suffix
        }
    }

    /** Whether [call], which declares a module or protocol, takes its name from the module around it, where there is one. */
    @RequiresReadLock
    fun isNamedFromAround(call: Call): Boolean = moduleName(SyntacticCall.of(call))?.absolute == false

    /** The module a name that [call] declares a module by is nested in, as [enclosingIdentity] gives it; `null` for none. */
    @RequiresReadLock
    fun nestingIdentity(call: Call): String? =
        SyntacticCall.of(call).let { if (moduleName(it)?.absolute == true) null else enclosingIdentity(it) }

    /** `__MODULE__` at [call] by [identity]: unknown in a `quote`, a `defimpl`'s canonical name, `null` at the top level. */
    @RequiresReadLock
    private fun enclosingIdentity(call: SyntacticCall): String? =
        nameOf(call.enclosingQuoteOrModular()) { identity(it) ?: it.canonicalName() }

    @RequiresReadLock
    fun canonicalNameSet(stubBased: StubBased<*>): Set<String> = canonicalNameSet(SyntacticCall.stubBuild(stubBased))

    @RequiresReadLock
    fun canonicalNameSet(call: SyntacticCall): Set<String> =
        if (isModular(call)) {
            if (Implementation.`is`(call)) {
                Implementation.nameCollection(call)?.takeIf { it.isNotEmpty() }?.toSet()
                    ?: setOf("${Implementation.protocolName(call) ?: NO_VALUE}.$NO_VALUE")
            } else {
                val moduleName = moduleName(call)
                val canonicalNameSuffix = moduleName?.name ?: NO_VALUE

                when {
                    isModuleRelative(canonicalNameSuffix) ->
                        expandModuleNames(canonicalNameSuffix, call).mapTo(mutableSetOf()) { it ?: NO_VALUE }

                    moduleName?.absolute == true -> setOf(moduleName.name)
                    else -> enclosingModuleNames(call)
                        ?.mapTo(mutableSetOf()) { nest(it, canonicalNameSuffix) }
                        ?: setOf(canonicalNameSuffix)
                }
            }
        } else {
            call.name()?.let { setOf(it) } ?: emptySet()
        }

    /** At the top level `__MODULE__` is `nil`, which Elixir drops from an alias. */
    @RequiresReadLock
    fun expandModule(name: String, call: SyntacticCall): String? = expandModule(name) { enclosingModuleName(call) }

    /**
     * [name] with `__MODULE__` expanded at [call], once for each name [enclosingModuleNames] gives, so none in a
     * `defimpl` for `[]`; at the top level as [expandModule] gives it.
     */
    @RequiresReadLock
    fun expandModuleNames(name: String, call: SyntacticCall): Set<String?> =
        if (isModuleRelative(name)) {
            (enclosingModuleNames(call) ?: setOf(null)).mapTo(mutableSetOf()) { expandModule(name) { it } }
        } else {
            setOf(name)
        }

    private fun expandModule(name: String, module: () -> String?): String? =
        if (isModuleRelative(name)) {
            val relative = name.removePrefix(__MODULE__).removePrefix(".")

            module()?.let { if (relative.isEmpty()) it else nest(it, relative) } ?: relative.ifEmpty { null }
        } else {
            name
        }

    /**
     * The module a module or protocol [call] names, read without expansion except for an `unquote`; `null` for any
     * other [call], or when its first argument names no module. An absolute name is not nested in the module around it.
     */
    @RequiresReadLock
    private fun moduleName(call: SyntacticCall): ModuleName? =
        if (Module.isDeclaration(call)) {
            call.firstPrimaryArgumentUnquote()?.let(::unquotedModuleName) ?: Module.moduleName(call)
        } else {
            null
        }

    /** The `unquote` gives an atom, which Elixir does not nest. */
    private fun unquotedModuleName(unquoted: SyntacticCall.Unquoted): ModuleName =
        ModuleName(
            unquoted.name?.let { expandModule(it) { nameOf(unquoted.runsIn) } } ?: NO_VALUE,
            absolute = true
        )

    fun isModuleRelative(name: String): Boolean = name == __MODULE__ || name.startsWith("$__MODULE__.")

    private fun enclosingModuleName(call: SyntacticCall): String? = nameOf(call.enclosingQuoteOrModular())

    /**
     * What `__MODULE__` is at [call]: as [namesOf] gives it, one name for each module a `defimpl` around it defines,
     * and `null` at the top level.
     */
    @RequiresReadLock
    fun enclosingModuleNames(call: SyntacticCall): Set<String>? = call.enclosingQuoteOrModular()?.let(::namesOf)

    /**
     * What `__MODULE__` is in [moduleOrQuote], by [name]: unknown in a `quote`, which leaves it to the module it is
     * injected into.
     */
    private fun nameOf(
        moduleOrQuote: SyntacticCall?,
        name: (SyntacticCall) -> String? = SyntacticCall::canonicalName
    ): String? =
        moduleOrQuote?.let { if (QuoteMacro.`is`(it)) NO_VALUE else name(it) ?: NO_VALUE }

    /**
     * The names [moduleOrQuote] gives the code in it: as [nameOf], one for each module a `defimpl` defines, so none for
     * `for: []`.
     */
    @RequiresReadLock
    fun namesOf(moduleOrQuote: SyntacticCall): Set<String> =
        when {
            QuoteMacro.`is`(moduleOrQuote) -> setOf(NO_VALUE)
            Implementation.`is`(moduleOrQuote) ->
                Implementation.nameCollection(moduleOrQuote)?.toSet() ?: moduleOrQuote.canonicalNameSet()

            else -> moduleOrQuote.canonicalNameSet()
        }
}
