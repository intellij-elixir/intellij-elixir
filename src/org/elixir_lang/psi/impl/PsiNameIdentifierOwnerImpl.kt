package org.elixir_lang.psi.impl

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.module.PutAttribute
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Callback
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.Type
import org.elixir_lang.structure_view.element.modular.Module

object PsiNameIdentifierOwnerImpl {
    @JvmStatic
    fun getNameIdentifier(alias: ElixirAlias): PsiElement? = when (val parent = alias.parent) {
        // alias is first alias in chain of qualifiers, else a single, unqualified alias, whose name identifier is null
        // because NamedStubbedPsiElementBase#getTextOffset assumes it is when the NameIdentifier is the element itself
        is ElixirAccessExpression -> (parent.parent as? QualifiableAlias)?.nameIdentifier
        // alias is last in chain of qualifiers
        is QualifiableAlias -> parent.nameIdentifier
        else -> null
    }

    @JvmStatic
    fun getNameIdentifier(keywordKey: ElixirKeywordKey): PsiElement? = keywordKey.takeIf { it.line == null }

    @JvmStatic
    fun getNameIdentifier(variable: ElixirVariable): PsiElement = variable

    @RequiresReadLock
    @JvmStatic
    fun getNameIdentifier(named: org.elixir_lang.psi.call.Named): PsiElement? =
            /* can't be a {@code public static PsiElement getNameIdentifier(@NotNull Operation operation)} because
               it leads to "reference to getNameIdentifier is ambiguous" */
            if (named is Operation) named.operator() else nameIdentifier(SyntacticCall.stubBuild(named), named)

    /** [named]'s name identifier, with what it declares asked through [view], so stub build's view stays its own. */
    @RequiresReadLock
    fun nameIdentifier(view: SyntacticCall, named: org.elixir_lang.psi.call.Named): PsiElement? =
            when {
                CallDefinitionClause.`is`(view) -> CallDefinitionClause.nameIdentifier(named)
                CallDefinitionSpecification.`is`(view) -> CallDefinitionSpecification.nameIdentifier(named)
                Callback.`is`(view) -> Callback.nameIdentifier(named)
                Delegation.`is`(view) -> Delegation.nameIdentifier(named)
                /* have to set to null so that {@code else} clause doesn't return the {@code defimpl} element as the
                   name identifier */
                Implementation.`is`(view) -> null
                org.elixir_lang.psi.Module.isDeclaration(view) -> Module.nameIdentifier(named)
                Type.`is`(named) -> Type.nameIdentifier(named)

                // module attributes
                RegisterAttribute.`is`(view) -> RegisterAttribute.nameIdentifier(named)
                PutAttribute.`is`(view) -> PutAttribute.nameIdentifier(named)
                named is AtUnqualifiedNoParenthesesCall<*> ->  named.atIdentifier

                else -> named.functionNameElement()
            }

    /**
     *
     * @param qualifiableAlias
     * @return null if qualifiableAlias is its own name identifier
     * @return PsiElement if qualifiableAlias is a subalias of a bigger qualified alias
     */
    @JvmStatic
    fun getNameIdentifier(qualifiableAlias: QualifiableAlias): PsiElement? =
        (qualifiableAlias.parent as? QualifiableAlias)?.nameIdentifier
}
