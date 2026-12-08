package org.elixir_lang.code_insight.completion.provider

import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext
import org.elixir_lang.code_insight.completion.CaretContext
import org.elixir_lang.code_insight.completion.HeadAtCaret
import org.elixir_lang.code_insight.completion.ReservedAttributes
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.module_attribute.ImplementationAttributeReference
import org.elixir_lang.psi.isModuleAttributeNameElement
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.module_attribute.Variants

/**
 * Completion of a module attribute's name after its `@`: the in-scope module attributes (bare name, no `@`, since the
 * `@` is already typed); at a head, an attribute that is a statement of its module's own `do` block, the names
 * `Module.reserved_attributes/0` gives on the file's Elixir as well; and in a `defimpl`, `for` and `protocol`. Each
 * name is offered once.
 *
 * A dedicated provider is required because [org.elixir_lang.model.psi.module_attribute.ModuleAttributeReference]
 * is a Symbol-API `PsiSymbolReference`, which - unlike a classic `PsiReference` - has no `getVariants`
 * hook for the platform's reference-completion path, and because a head is no reference.
 */
class ModuleAttribute : CompletionProvider<CompletionParameters>() {
    override fun addCompletions(
        parameters: CompletionParameters,
        context: ProcessingContext,
        resultSet: CompletionResultSet
    ) {
        val head = HeadAtCaret.at(CaretContext.at(parameters.originalFile, parameters.offset), parameters.position)
            as? HeadAtCaret.Attribute
        val usage = head?.name
            ?: PsiTreeUtil.getParentOfType(parameters.position, Call::class.java, false)
                ?.takeIf { it.isModuleAttributeNameElement() }
            ?: return
        val declared = Variants.lookupElementList(usage)
        val named = buildSet {
            if (head != null) {
                addAll(ReservedAttributes.at(ElixirLanguageLevelResolver.languageLevelFor(parameters.originalFile)))
            }
            if (ImplementationAttributeReference.implementation(usage) != null) {
                addAll(ImplementationAttributeReference.NAMES)
            }
        }
        val declaredNames = declared.mapTo(HashSet(), LookupElement::getLookupString)

        resultSet.addAllElements(declared)
        resultSet.addAllElements((named - declaredNames).map(LookupElementBuilder::create))
    }
}
