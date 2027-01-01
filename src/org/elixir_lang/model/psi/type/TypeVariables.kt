package org.elixir_lang.model.psi.type

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.scope.isTypeRestriction
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Type as TypeElement

/** Which elements declare the type variables of one typespec, which no other typespec sees. */
internal object TypeVariables {
    /**
     * The bare names among the parameters of [typespec]'s head where it is a `@type`, `@typep` or `@opaque`, and the keys
     * of its `when`. A `@spec`'s or a `@callback`'s parameters are types it uses.
     */
    @RequiresReadLock
    fun declaredBy(typespec: AtUnqualifiedNoParenthesesCall<*>): List<PsiElement> =
        headParameters(typespec) + restrictedNames(typespec)

    private fun headParameters(typespec: AtUnqualifiedNoParenthesesCall<*>): List<PsiElement> =
        typespec.takeIf { TypeElement.`is`(it) }
            ?.let(CallDefinitionSpecification::head)
            ?.let(CallDefinitionHead::writtenParameters)
            .orEmpty()
            .map { it.stripAccessExpressionAndParentheses() }
            .filterIsInstance<UnqualifiedNoArgumentsCall<*>>()

    private fun restrictedNames(typespec: AtUnqualifiedNoParenthesesCall<*>): List<PsiElement> =
        PsiTreeUtil.collectElementsOfType((typespec.argument as? When)?.rightOperand(), ElixirKeywordKey::class.java)
            .filter { it.parent.isTypeRestriction() }
}
