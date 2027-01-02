package org.elixir_lang.psi.impl

import com.intellij.openapi.editor.Document
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.CompositeElement
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.findParentInFile
import com.intellij.psi.util.siblings
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.psi.*
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.ALIAS
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.blockCall
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.maybeModularNameToModulars
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Ternary
import org.elixir_lang.psi.operation.Two
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.util.AccumulatorContinue
import org.elixir_lang.util.foldWhile
import org.jetbrains.annotations.Contract

@RequiresReadLock
fun PsiElement.ancestorSequence() = generateSequence(this) { it.parent }

@RequiresReadLock
fun PsiElement.document(): Document? = containingFile.viewProvider.document

@RequiresReadLock
tailrec fun PsiElement.selfOrEnclosingMacroCall(): Call? =
    when (this) {
        is ElixirDoBlock ->
            parent.let { it as? Call }

        is ElixirAnonymousFunction -> {
            val generator = when (val grandParent = withAccessExpressionAndParentheses().parent) {
                // `defhelper = fn` in
                //  defhelper = quote @anno do
                //      defhelper = fn helper, vars, opts, bins, segs, trailing_slash? ->
                //        def unquote(:"#{helper}_path")(conn_or_endpoint, unquote(Macro.escape(opts)), unquote_splicing(vars)) do
                //          unquote(:"#{helper}_path")(conn_or_endpoint, unquote(Macro.escape(opts)), unquote_splicing(vars), [])
                //        end
                is Match -> grandParent

                is Arguments -> {
                    grandParent.parent.let { it as? ElixirMatchedParenthesesArguments }?.parent
                        .let { it as? Call }?.let { call ->
                            if (call.resolvedModuleName() == "Enum" &&
                                call.functionName()?.let { it in arrayOf("each", "map", "reduce") && confirms(call, "Enum", it) } == true
                            ) {
                                call
                            } else {
                                null
                            }
                        }
                }

                else -> null
            }

            generator?.parent?.selfOrEnclosingMacroCall()
        }

        is Arguments,
        is AtUnqualifiedNoParenthesesCall<*>,
        is ElixirAccessExpression,
        is ElixirAssociations,
        is ElixirAssociationsBase,
        is ElixirBlockItem,
        is ElixirBlockList,
        is ElixirContainerAssociationOperation,
        is ElixirList,
        is ElixirMapArguments,
        is ElixirMapConstructionArguments,
        is ElixirMapOperation,
        is ElixirMatchedParenthesesArguments,
        is ElixirNoParenthesesManyStrictNoParenthesesExpression,
        is ElixirParentheticalStab,
        is ElixirStab,
        is ElixirStabBody,
        is ElixirStabOperation,
        is ElixirTuple,
        is Infix,
        is QualifiedAlias,
        is QualifiedMultipleAliases ->
            parent.selfOrEnclosingMacroCall()

        is Call ->
            when {
                isCalling(KERNEL, ALIAS) -> this
                Module.isCreate(SyntacticCall.of(this)) -> this
                else -> null
            }

        is QuotableKeywordPair -> blockCall()

        else -> null
    }

/**
 * @return `null` if this element is at top-level
 */
@RequiresReadLock
@Contract(pure = true)
fun PsiElement.enclosingMacroCall(): Call? = parent.selfOrEnclosingMacroCall()

fun PsiElement.isInsideModule(): Boolean =
    findParentInFile(withSelf = true) { e -> e.children.any { it is MaybeModuleName && it.isModuleName } } != null

/**
 * The canonical names of the module this element runs in, one for each module a `defimpl` defines: [NO_VALUE] inside a
 * `quote`, which leaves it to the module the `quote` is injected into, and empty at the top level.
 */
@RequiresReadLock
fun PsiElement.getModuleNames(): Set<String> =
    enclosingQuoteOrModular(this)?.let { CanonicallyNamedImpl.namesOf(SyntacticCall.of(it)) }.orEmpty()

@RequiresReadLock
fun PsiElement.macroChildCallList(): MutableList<Call> =
    when (this) {
        is ElixirList, is ElixirStabBody -> {
            val callList = ArrayList<Call>()

            for (child in childExpressions()) {
                ProgressManager.checkCanceled()
                when (val expression = child.stripAccessExpressionAndParentheses()) {
                    is Call -> callList.add(expression)
                    else -> callList.addAll(expression.macroChildCallList())
                }
            }

            callList
        }
        else -> mutableListOf()
    }

/**
 * @return [Call] for the `defmodule`, `defimpl`, or `defprotocol` that defines
 * `maybeAlias` after it is resolved through any `alias`es or `use`.
 */
@RequiresReadLock
@Contract(pure = true)
fun PsiElement.maybeModularNameToModulars(
    maxScope: PsiElement,
    useCall: Call?,
    incompleteCode: Boolean
): Set<PsiNamedElement> = when (val strippedMaybeModuleName = stripAccessExpressionAndParentheses()) {
    is ElixirAtom -> strippedMaybeModuleName.maybeModularNameToModulars(incompleteCode)
    is QualifiableAlias -> strippedMaybeModuleName.maybeModularNameToModulars(maxScope)
    is Call -> strippedMaybeModuleName.maybeModularNameToModulars(useCall)
    else -> emptySet()
}

fun PsiElement.moduleWithDependentsScope(): GlobalSearchScope =
    containingFile
        .virtualFile
        ?.let { virtualFile ->
            ModuleUtilCore
                .findModuleForFile(virtualFile, project)
                // module can be null for scratch files
                ?.let { GlobalSearchScope.moduleWithDependentsScope(it) }
        }
        ?: GlobalSearchScope.allScope(project)

fun PsiElement.prevSiblingSequence() = generateSequence(this) { it.prevSibling }

fun PsiElement.whileInChildExpressions(
    forward: Boolean = true,
    keepProcessing: (element: PsiElement) -> Boolean
): Boolean =
    whileIn(childExpressions(forward), keepProcessing)

fun <R> PsiElement.childExpressionsFoldWhile(
    forward: Boolean,
    initial: R,
    folder: (
        element: PsiElement, accumulator: R
    ) -> AccumulatorContinue<R>
): AccumulatorContinue<R> =
    childExpressions(forward).foldWhile(initial, folder)

fun PsiElement.childExpressions(forward: Boolean = true): Sequence<PsiElement> {
    val seed = if (forward) {
        firstChild
    } else {
        lastChild
    }

    return seed?.siblingExpressions(forward, withSelf = true) ?: emptySequence()
}

fun PsiElement.siblingExpressions(forward: Boolean = true, withSelf: Boolean = true): Sequence<PsiElement> =
    siblings(forward, withSelf).filter(PsiElement::isExpression)

fun PsiElement.isExpression(): Boolean =
    when (this) {
        is ElixirEndOfExpression, is PsiComment, is PsiWhiteSpace -> false
        else -> node is CompositeElement
    }

@Contract(pure = true)
fun PsiElement.siblingExpression(function: (PsiElement) -> PsiElement?): PsiElement? {
    var expression: PsiElement? = this

    do {
        expression = function(expression ?: return null)
    } while (expression is ElixirEndOfExpression ||
        expression is LeafPsiElement ||
        expression is PsiComment ||
        expression is PsiWhiteSpace
    )

    return expression
}

/**
 * This element without its access expression, its parentheses kept, for a reader that has to tell `(x)` from `x`. What
 * `(x)` means, which most readers want, is [stripAccessExpressionAndParentheses].
 */
@Contract(pure = true)
fun PsiElement.stripAccessExpressionKeepingParentheses(): PsiElement =
    (this as? ElixirAccessExpression)?.stripOnlyChildParent() ?: this

/**
 * The expression this argument evaluates to as written. Elixir quotes `(:ping)` as `:ping`, so parentheses around a
 * single expression, however many, are read through along with the access expression. `()` and `(a; b)` are left as is.
 */
@Contract(pure = true)
tailrec fun PsiElement.stripAccessExpressionAndParentheses(): PsiElement {
    val stripped = stripAccessExpressionKeepingParentheses()
    val expression = (stripped as? ElixirParentheticalStab)?.stab?.stabBody?.childExpressions()?.singleOrNull()
        ?: return stripped

    return expression.stripAccessExpressionAndParentheses()
}

/** The outermost expression that [stripAccessExpressionAndParentheses] reads as this one: `((x))` for its `x`. */
@Contract(pure = true)
tailrec fun PsiElement.withAccessExpressionAndParentheses(): PsiElement {
    val around = parent.let { if (it is ElixirStabBody) it.parent?.parent else it }
    if (around !is ElixirAccessExpression && around !is ElixirParentheticalStab) return this
    if (around.stripAccessExpressionAndParentheses() !== stripAccessExpressionAndParentheses()) return this

    return around.withAccessExpressionAndParentheses()
}

/** `first..last//step`, which Elixir parses as one `..//` call of three arguments rather than `//` of a range. */
@Contract(pure = true)
fun Ternary.isRangeStep(): Boolean = steppedRange() != null

/** The `first..last` of `first..last//step`, or `null` where this `//` steps anything else. */
@Contract(pure = true)
fun Ternary.steppedRange(): Call? =
    (firstChild?.stripAccessExpressionAndParentheses() as? Two)?.takeIf { it.operator().operatorTokenNode().text == ".." }

@Contract(pure = true)
fun PsiElement.stripOnlyChildParent(): PsiElement = children.singleOrNull() ?: this
