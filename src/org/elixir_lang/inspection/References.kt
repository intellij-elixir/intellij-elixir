package org.elixir_lang.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalInspectionToolSession
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import org.elixir_lang.Module
import org.elixir_lang.annotator.Injection
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.mix.UndeclaredSibling
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.moduleMustExist
import org.elixir_lang.reference.CallDefinitionClause
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.CaptureNameArity
import org.elixir_lang.reference.resolver.CallDefinitionClause as CallDefinitionClauseResolver
import org.elixir_lang.reference.resolver.Callable as CallableResolver
import org.elixir_lang.reference.resolver.CaptureNameArity as CaptureNameArityResolver

class References : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean, session: LocalInspectionToolSession): PsiElementVisitor {
        if (Injection.of(holder.file) == Injection.UNCOMPILED) return PsiElementVisitor.EMPTY_VISITOR

        val source = sourceFor(Feature.REFERENCES_INSPECTION)

        return object : ElixirVisitor() {
            override fun visitElement(element: PsiElement) {
                when (element) {
                    is QualifiableAlias -> visitQualifiableAlias(element)
                    is Call -> visitCall(element)
                }
            }

            /** An alias is reported where the source this inspection is given is certain that no module it names is held. */
            private fun visitQualifiableAlias(alias: QualifiableAlias) {
                if (!alias.moduleMustExist()) return
                val module = source.module(alias) as? QualifiedModule.Absent ?: return
                val sibling = UndeclaredSibling.of(alias, module)

                holder.registerProblem(
                    alias,
                    UNRESOLVED + sibling?.let { ": ${it.reason}" }.orEmpty(),
                    ProblemHighlightType.ERROR,
                    *LocalQuickFix.notNullElements(sibling?.fix()),
                )
            }

            override fun visitMatchedAtOperation(o: ElixirMatchedAtOperation) = visitAtOperation(o)
            override fun visitUnmatchedAtOperation(o: ElixirUnmatchedAtOperation) = visitAtOperation(o)

            private fun visitAtOperation(atOperation: AtOperation) {
                atOperation.reference?.let { reference -> registerProblem(atOperation, reference) }
            }

            override fun visitUnmatchedQualifiedNoArgumentsCall(qualifiedNoArgumentsCall: ElixirUnmatchedQualifiedNoArgumentsCall) =
                    visitQualifiedNoArgumentsCall(qualifiedNoArgumentsCall)

            override fun visitMatchedQualifiedNoArgumentsCall(qualifiedNoArgumentsCall: ElixirMatchedQualifiedNoArgumentsCall) =
                    visitQualifiedNoArgumentsCall(qualifiedNoArgumentsCall)

            override fun visitMatchedQualifiedNoParenthesesCall(qualifiedNoParenthesesCall: ElixirMatchedQualifiedNoParenthesesCall) {
                visitQualifiedNoParenthesesCall(qualifiedNoParenthesesCall)
            }

            override fun visitUnmatchedQualifiedNoParenthesesCall(qualifiedNoParenthesesCall: ElixirUnmatchedQualifiedNoParenthesesCall) {
                visitQualifiedNoParenthesesCall(qualifiedNoParenthesesCall)
            }

            private fun visitCall(call: Call) {
                call.reference?.let { reference -> registerProblem(call, reference) }
            }

            private fun visitQualifiedNoArgumentsCall(qualifiedNoArgumentsCall: QualifiedNoArgumentsCall<*>) {
                when (qualifiedNoArgumentsCall.qualifier()) {
                    // Can't resolve keys or fields of a module attribute or assign
                    is AtOperation,
                        // Can't resolve key or fields of a capture
                    is ElixirCaptureNumericOperation,
                        // Can't resolve field or key on a parenthetical expression
                    is ElixirParentheticalStab,
                        // Can't resolve field directly off a struct like `%User{}.name`
                    is ElixirStructOperation,
                        // Can't resolve keys or fields of a variable
                    is UnqualifiedNoArgumentsCall<*>,
                        // Can't resolve keys or fields of a call output
                    is UnqualifiedParenthesesCall<*>,
                        // Can't resolve a chain of keys or fields
                    is QualifiedNoArgumentsCall<*>,
                        // Can't resolve a field or key coming out of an access lookup
                    is QualifiedBracketOperation,
                        // Can't resolve keys or fields on the output of a function call
                    is QualifiedParenthesesCall<*> -> Unit
                    else -> visitCall(qualifiedNoArgumentsCall)
                }
            }

            private fun visitQualifiedNoParenthesesCall(qualifiedNoParenthesesCall: QualifiedNoParenthesesCall<*>) {
                when (qualifiedNoParenthesesCall.qualifier()) {
                    // Can't resolve function chained of another call.
                    is QualifiedParenthesesCall<*> -> Unit
                    else -> visitCall(qualifiedNoParenthesesCall)
                }
            }

            private fun registerProblem(element: PsiElement, reference: PsiReference) {
                if (reference is PsiPolyVariantReference) {
                    registerProblem(element, reference)
                } else {
                    val resolved = reference.resolve()

                    if (resolved == null) {
                        holder.registerProblem(element, UNRESOLVED, ProblemHighlightType.ERROR)
                    }
                }
            }

            private fun registerProblem(element: PsiElement, reference: PsiPolyVariantReference) {
                val answer = answer(reference)
                if (answer?.absence != null) return
                val resolveResults = answer?.results() ?: reference.multiResolve(false).toList()

                if (resolveResults.isEmpty()) {
                    holder.registerProblem(element, UNRESOLVED + hint(element, answer), ProblemHighlightType.ERROR)
                } else if (!resolveResults.any { it.isValidResult } && !expectOnlyInvalid(element) && !isOpenArity(answer)) {
                    holder.registerProblem(
                        element,
                        "Only resolves to invalid results${hint(element, answer)}",
                        ProblemHighlightType.ERROR
                    )
                }
            }

            /** Whether [answer]'s use may have any of several arities. */
            private fun isOpenArity(answer: CallableResolver.Answer?): Boolean =
                answer?.use?.let { it.arity.singleOrNull() == null } == true

            /** What [reference] resolves to, a call's candidates read from the source this inspection is given. */
            private fun answer(reference: PsiPolyVariantReference): CallableResolver.Answer? =
                when (reference) {
                    is Callable -> CallableResolver.answer(reference.element, false, Feature.REFERENCES_INSPECTION)
                    is CaptureNameArity -> CaptureNameArityResolver.answer(reference, false, Feature.REFERENCES_INSPECTION)
                    is CallDefinitionClause ->
                        CallDefinitionClauseResolver.answer(reference, false, Feature.REFERENCES_INSPECTION)
                    else -> null
                }

            /**
             * What the compiler's hint says for a call it rejects: the `require` a macro needs, else the arities its
             * name is defined at, else for a remote call the names its module exports that are near. The plugin's own words
             * follow it where a remote call names a definition its module holds privately.
             */
            private fun hint(element: PsiElement, answer: CallableResolver.Answer?): String {
                val use = answer?.use ?: return ""
                val level = ElixirLanguageLevelResolver.languageLevelFor(element)

                answer.projection.firstOrNull { it.candidate.applicability == Applicability.UNREQUIRED }
                    ?.let { return requireHint(it, use, level) }

                val remote = UseSymbols.remote(use)
                val named = RejectedCall.named(answer.projection, Found::candidate, remote, UseSymbols::admits) ?: return ""
                val arities = DidYouMean.arities(named, remote, level)

                val hint = when {
                    arities.isNotEmpty() -> "; defined as " + arities.joinToString(", ") { it.written(level) }

                    remote && use is Use.Named ->
                        DidYouMean.nearNames(use, level).takeIf { it.isNotEmpty() }
                            ?.let { names -> ". Did you mean: ${names.joinToString(", ") { it.written(level) }}?" }
                            .orEmpty()

                    else -> ""
                }
                if (!remote || use !is Use.Named || !answer.projection.any(::isPrivate)) return hint
                val called = DidYouMean.Entry(use.name, use.arity.singleOrNull() ?: return hint).written(level)

                return "$hint${if (hint.endsWith("?")) "" else "."} $called exists, but it's private"
            }

            /** Whether [found] is a private definition its module holds, at an arity that is known. */
            private fun isPrivate(found: Found): Boolean =
                found.candidate.applicability == Applicability.PRIVATE &&
                    found.candidate.declaration.arity.let { it is ArityKnowledge.Exact || it is ArityKnowledge.Range } &&
                    Resolved.inModule(found)

            /** The compiler's hint for [use] of the macro [found] where its module isn't required, as [level] words it. */
            private fun requireHint(found: Found, use: Use, level: ElixirLanguageLevel): String {
                if (use !is Use.Named) return ""
                val arity = use.arity.singleOrNull() ?: return ""
                val module = found.declaringModuleName()?.let(Module::inspect) ?: return ""

                return if (ElixirLanguageFeature.UNREQUIRED_MACRO_NAMED_IN_UNDEFINED_FUNCTION_HINT.isSufficient(level)) {
                    ". However, there is a macro with the same name and arity. Be sure to require $module if you intend " +
                        "to invoke this macro"
                } else {
                    "; you must require $module before invoking the macro $module.${DidYouMean.Entry(use.name, arity).written(level)}"
                }
            }

            private fun expectOnlyInvalid(element: PsiElement): Boolean =
                    when (element) {
                        is QualifiedParenthesesCall<*> -> expectOnlyInvalid(element)
                        else -> false
                    }

            private fun expectOnlyInvalid(qualifiedParenthesesCall: QualifiedParenthesesCall<*>): Boolean =
                    when (qualifiedParenthesesCall.qualifier()) {
                        // Variable
                        is UnqualifiedNoArgumentsCall<*>,
                            // Key or field
                        is QualifiedNoArgumentsCall<*>,
                            // Call
                        is UnqualifiedParenthesesCall<*>,
                            // Call
                        is QualifiedParenthesesCall<*> -> true
                        else -> Unquote.isQualified(qualifiedParenthesesCall)
                    }
        }
    }
}

private const val UNRESOLVED = "Does not resolve to anything"
