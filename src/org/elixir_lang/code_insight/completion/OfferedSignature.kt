package org.elixir_lang.code_insight.completion

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.generatedArguments
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code.erlangParameterName
import org.elixir_lang.code_insight.signatures
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.identity
import org.elixir_lang.declaration.placedIn
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.documentation.Documented
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderThreads
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.structure_view.element.Callback

/**
 * The parameters completion shows after a definition's name and inserts when it is chosen: those of the signature
 * Parameter Info and Quick Documentation show for the definition ([signatures]), a `.beam` export's at its own arity.
 * A `@callback`, which records none, has its spec head's names. They are read the first time the item is rendered or
 * inserted, then kept.
 */
class OfferedSignature internal constructor(
    private val declaration: Declaration,
    private val head: Head?,
    private val form: Form,
) {
    @Volatile
    private var kept: Read? = null

    /**
     * @property binding the parameters of the head that declares the defaults, as [org.elixir_lang.code_insight.Signature.binding]
     * @property beamLanguage the language that wrote [parameters], as [org.elixir_lang.code_insight.Signature.beamLanguage]
     */
    private class Read(val parameters: List<String>?, val binding: List<String>? = null, val beamLanguage: String? = null)

    /** The parameters [element], the item's, is shown with; `null` where none is known. */
    @RequiresReadLock
    fun parameters(element: PsiElement): List<String>? = read(element).parameters

    /**
     * The [parameters] a call of [arity] arguments, all of them where it is `null`, fills, each without its default.
     * Which positions those are, the head that declares the defaults says, as it does for Parameter Info. Below the
     * arities those defaults reach, the names say nothing of the call, so the stub's are given, as a decompiled stub
     * has them. Names read from a `Docs` chunk Erlang wrote, Erlang variables (`Data`), are written as the Elixir
     * variables its abstract code gives (`data`).
     */
    @RequiresReadLock
    fun reaching(element: PsiElement, arity: Int?): List<String>? {
        val read = read(element)
        val parameters = read.parameters ?: return null
        val target = arity ?: parameters.size
        val reached = ParameterText.covered(parameters, minOf(target, parameters.size), read.binding ?: parameters)
            ?: generatedArguments(target)

        return if (read.beamLanguage == "erlang") {
            reached.map { if (ParameterText.isName(it)) erlangParameterName(it) else it }
        } else {
            reached
        }
    }

    /** Whether [parameters] answers on this thread: once read, from the walk, or where the expander may run. */
    fun readableHere(): Boolean =
        kept != null || sourceFor(Feature.PARAMETER_INFO) !is ExpanderSource || ExpanderThreads.mayExpand()

    @RequiresReadLock
    private fun read(element: PsiElement): Read = kept ?: readOf(element).also { kept = it }

    @RequiresReadLock
    private fun readOf(element: PsiElement): Read {
        if (form == Form.CALLBACK) return Read((element as? Call)?.let(::callbackParameters))
        val identity = definitionOf(declaration, head, element)
        val arity = identity?.arity ?: declaration.arity.arityInterval()?.minimum ?: return Read(null)
        // Completion's copy of the file is no module the expander reads.
        val modular = modular(element, head)?.inOriginalFile() ?: return Read(null)
        val copy = Documented.copyOf(element, head)?.inOriginalFile()
        val original = element.inOriginalFile()
        val signature = signatures(
            Resolved.step(
                Use.link(modular, modular, declaration.name, arity, head?.module),
                incompleteCode = true,
                feature = Feature.PARAMETER_INFO,
                among = Resolved::inModule,
            )
                // The link also finds the definition in each other copy of the module, as a second `.beam`, whose names may differ.
                .filter { Documented.copy(it.found)?.inOriginalFile() == copy }
                // A definition of no known identity is the one its own element declares.
                .filter { if (identity != null) it.found.identity() == identity else it.found.element == original }
        ).firstOrNull() ?: return Read(null)
        val binding = signature.binding.takeIf { it.size == signature.parameters.size }
        val parameters = (element as? BeamCallDefinition)
            ?.let { ParameterText.covered(signature.parameters, it.nameArityInterval.arityInterval.minimum, binding ?: signature.parameters) }
            ?: signature.parameters

        return Read(parameters, binding?.takeIf { it.size == parameters.size }, signature.beamLanguage)
    }

    companion object {
        /** The function [declaration], found at [element] under [head], is one definition of, as Elixir keys it. */
        @RequiresReadLock
        internal fun definitionOf(declaration: Declaration, head: Head?, element: PsiElement): NameArity? =
            head?.identity(declaration, element) ?: declaration.identity()

        /** The module [element], a definition found under [head], is declared in. */
        @RequiresReadLock
        internal fun modular(element: PsiElement, head: Head?): PsiElement? =
            if (element is BeamCallDefinition) element.parent else placedIn(head?.placedBy, element)

        /**
         * The `@callback`/`@macrocallback` spec head's own arguments, stripped of a `name :: type` annotation down to
         * `name`: the developer is about to write a value where the spec wrote a type.
         */
        private fun callbackParameters(call: Call): List<String>? =
            Callback.head(call)
                ?.finalArguments()
                ?.map { argument -> (argument as? Type)?.leftOperand()?.text ?: argument.text }
    }
}
