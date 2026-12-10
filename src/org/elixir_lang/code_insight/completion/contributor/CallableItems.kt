package org.elixir_lang.code_insight.completion.contributor

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.LegacyCompletionContributor
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiReference
import org.elixir_lang.code_insight.completion.CaretContext
import org.elixir_lang.code_insight.completion.insert_handler.QualifiedName
import org.elixir_lang.code_insight.completion.qualifiedLookupElements
import org.elixir_lang.code_insight.completion.unqualifiedLookupElements
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.psi.qualification.Qualified
import org.elixir_lang.psi.qualification.Unqualified
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.CaptureNameArity

/**
 * Offers what is visible at an unqualified call's name and at a capture's, through the result set its reference's
 * prefix, the name typed up to the caret, filters by, so what is visible is read for that prefix. Where no reference
 * holds the caret, after a whole name such as `run!` at a line's end, the call whose name ends there is offered for, its
 * hint the prefix.
 */
internal class CallableItems : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        if (parameters.completionType != CompletionType.BASIC) return

        var referenced = false
        LegacyCompletionContributor.processReferences(parameters, result) { reference, set ->
            referenced = true
            set.addAllElements(offered(reference, set.prefixMatcher.prefix))
        }
        if (referenced) return

        val file = parameters.originalFile
        val caret = parameters.offset
        val context = CaretContext.at(file, caret) as? CaretContext.LocalOrVar ?: return
        if (!CaretContext.whole(context.hint)) return
        val call = unqualifiedCallAt(file, caret) ?: return

        result.withPrefixMatcher(context.hint).addAllElements(offered(call.reference, context.hint))
    }

    /** What [reference] offers for [prefix]: nothing but at an unqualified call or a capture. */
    private fun offered(reference: PsiReference?, prefix: String): List<LookupElement> =
        when (reference) {
            is Callable ->
                reference.element.takeIf { it is Unqualified }?.let { unqualifiedLookupElements(it, prefix) }.orEmpty()
            is CaptureNameArity -> when (val name = reference.nameElement) {
                is Qualified -> qualifiedLookupElements(CompletionPosition.Capture(name), QualifiedName.CAPTURE)
                is Unqualified -> unqualifiedLookupElements(name, prefix)
                else -> emptyList()
            }
            else -> emptyList()
        }
}
