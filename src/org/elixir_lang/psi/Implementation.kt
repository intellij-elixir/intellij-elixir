package org.elixir_lang.psi

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.Processor
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.Module.atom
import org.elixir_lang.Module.indexName
import org.elixir_lang.Module.nest
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.implementationName
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.reference.resolver.Module as ModuleResolver

object Implementation {
    @RequiresReadLock
    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean =
        call.isCalling(KERNEL, Function.DEFIMPL) &&
            call.resolvedFinalArity().let { arity ->
                arity in 2..3 && Module.isDefiningClause(call) && call.confirms(KERNEL, Function.DEFIMPL, arity)
            }

    /**
     * @return `null` if protocol or module for the implementation cannot be derived or if the `for` argument is a
     * list.
     */
    @RequiresReadLock
    fun name(call: Call): String? = name(SyntacticCall.of(call))

    @RequiresReadLock
    fun name(call: SyntacticCall): String? = nameCollection(call)?.singleOrNull()

    /** The module the implementation defines for each module it is for, as [names] gives them. */
    @RequiresReadLock
    fun nameCollection(call: SyntacticCall): Collection<String>? = names(call)?.values

    /**
     * The module the `defimpl` [call] defines for each module its `for:` names ([forNames]): the modules
     * [LexicalAliases.implementations] reads where it reads each, else each joined from the protocol and `for:` as
     * written; `null` where they can't be read.
     */
    @RequiresReadLock
    fun names(call: SyntacticCall): Map<String, String>? {
        val forNames = forNames(call) ?: return null
        LexicalAliases.implementations(SyntacticCall.call(call))
            ?.takeIf { it.size == forNames.size }
            ?.filterNotNull()
            ?.takeIf { it.size == forNames.size }
            ?.let { modules -> return forNames.zip(modules.map(::indexName)).toMap() }
        val protocolName = protocolName(call) ?: return null
        val level = ElixirLanguageLevelResolver.languageLevelFor(SyntacticCall.call(call))

        return forNames.mapNotNull { forName -> name(level, protocolName, forName)?.let { forName to it } }.toMap()
    }

    /**
     * The module [protocolName]'s implementation for [forName] is at [level], as [implementationName] joins them; a
     * name with no value nested as it is. `null` past an atom's length.
     */
    private fun name(level: ElixirLanguageLevel, protocolName: String, forName: String): String? {
        val protocol = atom(protocolName)
        val forModule = atom(forName)

        return if (protocol == null || forModule == null) {
            nest(protocolName, forName)
        } else {
            implementationName(level, protocol, forModule)?.let(::indexName)
        }
    }

    @RequiresReadLock
    fun forNames(call: Call): Collection<String>? = forNames(SyntacticCall.of(call))

    /** The names of the [forModuleNames], which `PROTOCOL.FOR` is built from. */
    @RequiresReadLock
    fun forNames(call: SyntacticCall): Collection<String>? = forModuleNames(call)?.map { it.name }

    @RequiresReadLock
    fun forModuleNames(call: Call): Collection<ModuleName>? = forModuleNames(SyntacticCall.of(call))

    /**
     * The modules the implementation is for, each as written ([ModuleResolver.writtenName]): empty for `for: []`, but
     * `null` when there is no module to name, as for a top-level `defimpl` without `for:`. Without `for:`, Elixir
     * implements the protocol for `__MODULE__`.
     */
    @RequiresReadLock
    fun forModuleNames(call: SyntacticCall): Collection<ModuleName>? {
        val written = call.forModuleNames() ?: listOf(ModuleName(Function.__MODULE__, absolute = false))

        return if (written.isEmpty()) {
            written
        } else {
            written
                .flatMap { forName ->
                    CanonicallyNamedImpl.expandModuleNames(forName.name, call)
                        .filterNotNull()
                        .map { ModuleResolver.writtenName(forName, it) }
                }
                .takeIf { it.isNotEmpty() }
        }
    }

    @RequiresReadLock
    fun forText(call: Call): String? = forText(SyntacticCall.of(call))

    @RequiresReadLock
    fun forText(call: SyntacticCall): String? = forNames(call)?.let(::forText)

    /** [forNames] as one module, or as a list when there are more or fewer. */
    fun forText(forNames: Collection<String>): String = forNames.singleOrNull() ?: forNames.joinToString(", ", "[", "]")

    fun elementDescription(location: ElementDescriptionLocation): String? =
        if (location === UsageViewTypeLocation.INSTANCE) {
            "implementation"
        } else {
            null
        }

    /** The modules [forNameElement] names, a call among them asked through [view]. */
    @RequiresReadLock
    fun forModuleNameCollection(forNameElement: PsiElement, view: (Call) -> SyntacticCall): Collection<ModuleName>? =
        when (forNameElement) {
            is ElixirList -> forNameLeaves(forNameElement).mapNotNull { forModuleName(it, view) }
            else -> forModuleName(forNameElement, view)?.let(::listOf)
        }

    /** The elements a `for:` value names one module each with, past lists. */
    private fun forNameLeaves(forNameElement: PsiElement): List<PsiElement> =
        when (val named = forNameElement.stripAccessExpressionAndParentheses()) {
            is ElixirList -> named.children.flatMap(::forNameLeaves)
            else -> listOf(named)
        }

    private fun forModuleName(forNameElement: PsiElement, view: (Call) -> SyntacticCall): ModuleName? = when (forNameElement) {
        is QualifiableAlias -> moduleName(forNameElement) ?: forNameElement.name?.let { ModuleName(it, absolute = false) }
        // The module the atom names: `:"Elixir.String"` is `String`, and `:foo` is `:foo`.
        is ElixirAtom -> moduleName(forNameElement)
        is Call -> moduleVariableName(view(forNameElement).name())
        is PsiNamedElement -> moduleVariableName(forNameElement.name)
        else -> ModuleName(NO_VALUE, absolute = false)
    }

    /** `__MODULE__`, which `forModuleNames` expands; any other name, such as a variable's, has no value here. */
    private fun moduleVariableName(name: String?): ModuleName =
        ModuleName(name.takeIf { it == Function.__MODULE__ } ?: NO_VALUE, absolute = false)

    @RequiresReadLock
    fun forNameElement(call: Call): PsiElement? = call.keywordArgument(Function.FOR)

    /** The argument naming [call]'s protocol: its [SyntacticCall.firstPrimaryArgument]. */
    @RequiresReadLock
    fun protocolNameElement(call: Call): PsiElement? = SyntacticCall.firstPrimaryArgument(call)

    /** The protocols [defimpl] implements, as the source for [Feature.IMPLEMENTATIONS] pairs them. */
    @RequiresReadLock
    fun protocols(defimpl: Call): List<PsiElement> =
        buildList { sourceFor(Feature.IMPLEMENTATIONS).protocols(defimpl) { add(it) } }

    /**
     * [protocols] with "Run the expander" on: [defimpl]'s [expandedProtocolName], else its protocol as written; `false`
     * where [consumer] stopped.
     */
    @RequiresReadLock
    internal fun processProtocols(defimpl: Call, consumer: Processor<in PsiElement>): Boolean {
        val protocolName = expandedProtocolName(defimpl) ?: protocolName(defimpl) ?: return true

        for (protocol in ModuleResolver.resolvePreferred(defimpl, protocolName, incompleteCode = false, inScope = false)) {
            ProgressManager.checkCanceled()

            if (!consumer.process(protocol.element)) return false
        }

        return true
    }

    /**
     * [defimpl]'s protocol as Elixir expands it at [defimpl]: `Outer.P` for `defimpl P` in `defmodule Outer` beside its
     * `defprotocol P`. Where the text of its file settles it, the file isn't run. `null` where [KeyAtom.of] is, as with
     * "Run the expander" off.
     */
    @RequiresReadLock
    private fun expandedProtocolName(defimpl: Call): String? {
        val settled = if (KeyAtom.expands(defimpl.containingFile)) settledProtocol(SyntacticCall.of(defimpl)) else ""

        return (settled.ifEmpty { null } ?: protocolNameElement(defimpl)?.let { KeyAtom.of(it, defimpl) })?.let(::indexName)
    }

    /**
     * The atom of the protocol the text of [call]'s file settles for it ([LexicalAliases.protocolSettledBy]), or empty
     * where it settles none or [call] is no `defimpl`: what its stub keeps.
     */
    @RequiresReadLock
    @JvmStatic
    fun settledProtocol(call: SyntacticCall): String =
        call.stubbedSettledProtocol() ?: (if (`is`(call)) call.protocolSettledByText() else null).orEmpty()

    @RequiresReadLock
    @JvmStatic
    fun protocolName(call: Call): String? = protocolName(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun protocolName(call: SyntacticCall): String? = protocolModuleName(call)?.name

    @RequiresReadLock
    fun protocolModuleName(call: Call): ModuleName? = protocolModuleName(SyntacticCall.of(call))

    /** The protocol, as written ([ModuleResolver.writtenName]). */
    @RequiresReadLock
    fun protocolModuleName(call: SyntacticCall): ModuleName? =
        call.protocolModuleName()?.let { written ->
            CanonicallyNamedImpl.expandModule(written.name, call)?.let { ModuleResolver.writtenName(written, it) }
        }

    @RequiresReadLock
    @JvmStatic
    fun implementedProtocolName(call: SyntacticCall): String? = if (`is`(call)) protocolName(call) else null
}
