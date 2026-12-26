package org.elixir_lang.code_insight

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArityInterval
import org.elixir_lang.beam.CompiledIdentity
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.generatedArguments
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.identity
import org.elixir_lang.declaration.isOverriddenBefore
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.structure_view.element.CallDefinitionHead

/**
 * The parameters one definition of a function or macro takes, as text. The guard is not a parameter. [binding] are the
 * parameters of the head that declares the defaults, which say which parameter each argument of a call binds: the
 * names Elixir records can leave out a default a later clause declares. [namesRecorded] is whether the names are ones
 * the source, Elixir or the `.beam` records, rather than ones the plugin made up. [arities] are the ones the definition
 * has, which another definition's can lie between. [beamLanguage] is the language a
 * `.beam`'s `Docs` chunk records as having written the names, where they are read from one.
 */
data class Signature(
    val nameArityInterval: NameArityInterval,
    val parameters: List<String>,
    val namesRecorded: Boolean,
    val binding: List<String> = parameters,
    val arities: List<ArityInterval> = listOf(nameArityInterval.arityInterval),
    val beamLanguage: String? = null,
) : ParameterHint {
    /** How many default arguments its own parameters write, which may be fewer than the definition's. */
    internal val defaults: Int
        get() = ParameterText.defaults(parameters)

    companion object {
        /** `null` for a declaration that is no definition to show, as a `@callback`. */
        @RequiresReadLock
        fun of(found: Found): Signature? {
            val declaration = found.candidate.declaration
            found.head.written?.let { return of(declaration, it) }
            val nameArityInterval = declaration.nameArityInterval() ?: return null
            val full = found.identity()?.arity ?: return null
            val recorded = RecordedSignature.of(listOf(found), full) ?: return null

            return Signature(nameArityInterval, recorded.parameters, recorded.namesRecorded)
        }

        /**
         * [declaration] written as [head], a [org.elixir_lang.declaration.Head.written]: its name and arities are the
         * declaration's, and the parameter text is read from [head] by the form that made it.
         */
        @RequiresReadLock
        private fun of(declaration: Declaration, head: PsiElement): Signature? {
            ThreadingAssertions.assertReadAccess()

            return when (val declared = declaration.declared) {
                is Declared.Source -> sourceSignature(declaration, declared.form, head)
                is Declared.Compiled -> (head as? BeamCallDefinition)?.let { of(it) }
            }
        }

        /** [declaration] as [call] writes it, at the head [call] declares it under. */
        @RequiresReadLock
        fun declaredBy(call: Call, declaration: Declaration): Signature? =
            DeclaringForm.written(call, declaration)?.let { of(declaration, it) }

        private fun sourceSignature(declaration: Declaration, form: Form, head: PsiElement): Signature? {
            val nameArityInterval = declaration.nameArityInterval() ?: return null
            val parameters = when (form) {
                Form.CLAUSE, Form.DELEGATION -> headParameters(head)
                // No head spells these; their names are the ones Elixir records.
                Form.EXCEPTION, Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED ->
                    RecordedSignature.parameters(declaration.name, RecordedSignature.Clause(form, head))
                Form.CALLBACK -> null
            }

            return parameters?.let { Signature(nameArityInterval, it.map(ParameterText::normalised), namesRecorded = true) }
        }

        private fun headParameters(head: PsiElement): List<String> =
            (CallDefinitionHead.strip(head) as? Call)?.let(CallDefinitionHead::parameters)?.map { it.text }.orEmpty()

        /**
         * The head [definition] is written with, at each arity its defaults cover. A stub stores no parameters for a
         * definition the decompiler did not render, so those get generated names.
         */
        fun of(definition: BeamCallDefinition): Signature {
            val head = definition.head

            if (head.isNotEmpty()) {
                val name = definition.nameArityInterval.name
                val covered = ArityInterval(ParameterText.arities(head))

                return Signature(
                    NameArityInterval(name, covered),
                    head,
                    namesRecorded = !definition.isAutoGeneratedName,
                    arities = CompiledIdentity.own(definition.containingFile.virtualFile, name, head.size, listOf(covered)),
                )
            }

            val arity = definition.nameArityInterval.arityInterval.minimum
            val parameters = definition.parameters.takeIf { it.size == arity }

            return Signature(
                definition.nameArityInterval,
                parameters ?: generatedArguments(arity),
                namesRecorded = parameters != null && !definition.isAutoGeneratedName
            )
        }
    }
}

/** What names a definition among those of one name: the largest arity it covers, or the least where open, and whether it is open. */
internal fun ArityInterval.definition(): Pair<Int, Boolean> = (maximum ?: minimum) to (maximum == null)

/** Whether [first] and [second] have one key, which for Elixir is a definition's name and full arity. */
internal fun haveOneKey(first: NameArityInterval, second: NameArityInterval): Boolean =
    first.name == second.name && first.arityInterval.definition() == second.arityInterval.definition()

/** Whether two clauses are of one definition: they [haveOneKey], and no `defoverridable` between them takes it. */
@RequiresReadLock
internal fun areOfOneDefinition(first: Pair<Call, NameArityInterval>, second: Pair<Call, NameArityInterval>): Boolean {
    val (earlier, later) = listOf(first, second).sortedBy { (clause, _) -> clause.textRange.startOffset }
    val (clause, nameArity) = earlier

    return haveOneKey(nameArity, later.second) && !isOverriddenBefore(clause, nameArity, later.first)
}

/** How many arities below its largest the interval covers: the default arguments a definition declares. */
internal fun ArityInterval.defaults(): Int = definition().first - minimum
