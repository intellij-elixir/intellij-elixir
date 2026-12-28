package org.elixir_lang.documentation

import com.intellij.codeInsight.TargetElementUtilBase
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.NAME_TOKENS
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirIdentifier
import org.elixir_lang.psi.ElixirRelativeIdentifier
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.Operator
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.currentModularAt
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.declaresAName
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.impl.call.computeReference
import org.elixir_lang.psi.impl.isInterpolatedWithin
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.type.call.Stub.isModular
import org.elixir_lang.reference.CaptureNameArity
import org.elixir_lang.reference.Resolver
import org.elixir_lang.reference.resolver.Callable
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/** The one read of what Quick Documentation documents at a caret, which both documentation providers ask. */
internal object DocumentedAt {
    /** The use written at a caret, and whether a valid variable binds its name. */
    class UseAt(val use: Use, val bound: Boolean) {
        /** What it documents. */
        @RequiresReadLock
        fun choice(): Documented.Choice = Documented.of(use, bound)
    }

    /**
     * The leaf a caret at [offset] in [file] is at, a name just before it included, as at the end of
     * `def push<caret>(a)`. The Elixir tree, a template's Elixir code included, says whether a `?` or `!` ends a name.
     */
    @RequiresReadLock
    fun leafAt(file: PsiFile, offset: Int): PsiElement? {
        val leaf = file.findElementAt(offset)
        val document = file.viewProvider.document

        // An operator written against the name before it, as in `a<caret>+b`, which `adjustOffset` steps off.
        if (document == null || leaf != null && namesAnOperator(leaf)) return leaf

        val adjusted = TargetElementUtilBase.adjustOffset(file.viewProvider.getPsi(ElixirLanguage) ?: file, document, offset)

        return when {
            adjusted != offset -> file.findElementAt(adjusted)
            leaf != null && leaf.node.elementType in NAME_TOKENS -> leaf
            // `adjustOffset` steps back onto no operator, as from the end of `a +++<caret> b` or `&+++<caret>/2`.
            else -> operatorOrNameEndingAt(file, offset) ?: leaf
        }
    }

    /** Whether [leaf] is an operator used or declared as a function, unlike the `/` of a capture's `name/arity`. */
    @RequiresReadLock
    private fun namesAnOperator(leaf: PsiElement): Boolean =
        leaf.parent is Operator && (useAt(leaf) != null || DeclaringForm.named(leaf) != null)

    private fun operatorOrNameEndingAt(file: PsiFile, offset: Int): PsiElement? =
        file.findElementAt(offset - 1)?.takeIf {
            (it.parent is Operator || it.node.elementType in NAME_TOKENS) && it.textRange.endOffset == offset
        }

    /**
     * What [original] documents: what the use written there documents, else the module its name names; `null` where
     * neither documents anything.
     */
    @RequiresReadLock
    fun of(original: PsiElement): PsiElement? {
        choiceAt(original)?.let { return it.element }
        atomAt(original)?.let { return moduleOf(it) }
        aliasAt(original)?.let { return moduleOf(it) }

        return structModuleAt(original)?.let(::currentModularAt)
    }

    /**
     * What the target provider documents at the use written at [leaf]: its choice where the expansion answers
     * documentation; `null` elsewhere.
     */
    @RequiresReadLock
    fun answeredAt(leaf: PsiElement): Documented.Choice? =
        if (sourceFor(Feature.DOCUMENTATION) is ExpanderSource) choiceAt(leaf) else null

    /** What the use written at [original] documents; `null` where no use is written there. */
    @RequiresReadLock
    private fun choiceAt(original: PsiElement?): Documented.Choice? = useAt(original)?.choice()

    /** The use written at [original]: the first an atom there writes, else the call whose name is there. */
    @RequiresReadLock
    fun useAt(original: PsiElement?): UseAt? =
        atomAt(original)?.let { Use.atom(it, Feature.DOCUMENTATION).firstOrNull() }?.let { UseAt(it, bound = false) }
            ?: callAt(original)?.let { call ->
                val capture = CaptureNameArity.of(call)

                useOf(call, capture)?.let { UseAt(it, bound = isBound(call, it)) }
            }

    private fun atomAt(element: PsiElement?): ElixirAtom? = enclosing(element)

    /** The call whose name holds [element], a quoted name included. */
    private fun callAt(element: PsiElement?): Call? = namedCall(enclosing<ElixirRelativeIdentifier>(element) ?: element)

    // A caret in an interpolation belongs to the code there, not to the quote around it.
    private inline fun <reified T : PsiElement> enclosing(element: PsiElement?): T? =
        PsiTreeUtil.getParentOfType(element, T::class.java, false)?.takeUnless { element?.isInterpolatedWithin(it) == true }

    // Space and comments name nothing: climbing from one reaches whatever call surrounds it, as `defmodule` from `defmodule <caret>P`.
    private tailrec fun namedCall(element: PsiElement?): Call? = when (element) {
        is PsiWhiteSpace, is PsiComment -> null
        is LeafPsiElement, is ElixirIdentifier, is ElixirRelativeIdentifier -> namedCall(element.parent)
        is Operator -> element.parent as? Infix
        is Call -> element
        else -> null
    }

    /** Whether a valid variable binds [call]'s name, which a use of it then names. */
    private fun isBound(call: Call, use: Use): Boolean = use is Use.OfCall && Callable.bound(call, false)

    /**
     * The use [call] is, read from its reference's kind, or from [capture]'s where [call] is that capture's name;
     * `null` where it has no reference to document through.
     */
    private fun useOf(call: Call, capture: CaptureNameArity?): Use? {
        return if (capture != null) {
            Use.capture(call, capture.arity)
        } else {
            // GrammarKit generates no `getReference` for an infix operation, so its reference is computed.
            when (val reference = if (call is Infix) call.computeReference() else call.reference) {
                is org.elixir_lang.reference.Callable,
                is org.elixir_lang.psi.__module__.Reference -> Use.of(call)

                is org.elixir_lang.reference.CallDefinitionClause ->
                    Use.specification(call, reference.moduleAttribute)

                else -> null
            }
        }
    }

    /**
     * The module an atom that names no function names, as `:lists` in `:lists.map(...)`: the `defmodule` that declares it,
     * else its first valid result, source first.
     */
    private fun moduleOf(atom: ElixirAtom): PsiElement? =
        declaringModuleCall(atom)
            ?: Resolver.preferSource(validTargets(atom.reference).filterIsInstance<PsiNamedElement>()).firstOrNull()

    /** The elements [reference] validly resolves to; none where it is not poly-variant. */
    private fun validTargets(reference: PsiReference?): List<PsiElement> =
        (reference as? PsiPolyVariantReference)
            ?.multiResolve(false)
            ?.filter(ResolveResult::isValidResult)
            ?.mapNotNull(ResolveResult::getElement)
            .orEmpty()

    /** The alias whose name holds [element]: past an alias with no reference, the one it is part of. */
    private fun aliasAt(element: PsiElement): QualifiableAlias? {
        var alias = PsiTreeUtil.getParentOfType(element, QualifiableAlias::class.java, false) ?: return null

        while (!declaresAName(alias) && alias.reference == null) {
            alias = alias.parent as? QualifiableAlias ?: return null
        }

        return alias
    }

    /** `__MODULE__` written as a struct's name, `%__MODULE__{}`, which holds [element]. */
    @RequiresReadLock
    private fun structModuleAt(element: PsiElement): ElixirVariable? =
        PsiTreeUtil.getParentOfType(element, ElixirVariable::class.java, false)
            ?.takeIf(__MODULE__::isUse)

    /** Each declaration of the modules Phoenix routes made of the alias at [original] go to. */
    @RequiresReadLock
    fun routedModulesAt(original: PsiElement): List<PsiElement> {
        val alias = aliasAt(original) ?: return emptyList()
        val reference = alias.reference ?: return emptyList()

        if (ModuleResolver.routedNames(alias).isEmpty()) return emptyList()

        return validTargets(reference).mapNotNull { ModuleReference.declaration(it) }
    }

    /** The modular [alias] declares, else the one modular its reference resolves to. */
    private fun moduleOf(alias: QualifiableAlias): PsiElement? =
        declaringModuleCall(alias)
            ?: (AliasSymbol.modulesNamedAt(alias) ?: validTargets(alias.reference))
                .filterIsInstance<Call>()
                .singleOrNull { isModular(it) }
}
