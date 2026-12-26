package org.elixir_lang.psi.__module__

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.stubs.StubBuildCachedValuesManager
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parentsOfType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.stub.type.call.Stub

/**
 * The innermost `quote` or modular whose body holds [element]. A `__MODULE__` there names that modular, or, in a
 * `quote`, its caller's module. A module's or `quote`'s own arguments are evaluated outside it. What a `quote`
 * unquotes runs where the `quote` is, past any module the `quote` writes around it. Code in a template that is in
 * neither there is in what [compiledBy] names. Each candidate is asked through [view], so stub build's view keeps its own.
 */
@RequiresReadLock
fun enclosingQuoteOrModular(element: PsiElement, view: (Call) -> SyntacticCall = SyntacticCall::of): Call? =
    enclosingInFile(element, view) ?: when (val compiledBy = compiledBy(element)) {
        is CompiledBy.Sigil -> enclosingQuoteOrModular(compiledBy.sigil, view)
        is CompiledBy.Modular -> compiledBy.modular
        CompiledBy.Unfound, null -> null
    }

/** The modular a `__MODULE__` at [element] names: none in a `quote`'s body, whose module is its caller's. */
@RequiresReadLock
fun currentModularAt(element: PsiElement): Call? = enclosingQuoteOrModular(element)?.takeUnless(QuoteMacro::`is`)

/**
 * The `quote` whose body holds [element], past any modular written in that body, whose code is quoted too. Outside a
 * template, every step is a call around [element], so with no `quote` among those calls there is none.
 */
@RequiresReadLock
fun enclosingQuote(element: PsiElement, view: (Call) -> SyntacticCall = SyntacticCall::of): Call? {
    val isQuote = { call: Call -> QuoteMacro.`is`(view(call)) }

    return if (compiledBy(element) == null && element.parentsOfType<Call>(withSelf = false).none(isQuote)) {
        null
    } else {
        generateSequence(enclosingQuoteOrModular(element, view)) { enclosingQuoteOrModular(it, view) }.firstOrNull(isQuote)
    }
}

/**
 * The outermost [enclosingQuote] of [element], whose scope an alias [element] names is expanded in: each `quote` inside
 * it keeps the alias it stores (`elixir_quote.erl:357-365`).
 */
@RequiresReadLock
fun outermostQuote(element: PsiElement): Call? = generateSequence(enclosingQuote(element), ::enclosingQuote).lastOrNull()

@RequiresReadLock
fun isInBody(enclosing: Call, element: PsiElement): Boolean = PsiTreeUtil.isAncestor(enclosing.body(), element, false)

/** [enclosingQuoteOrModular] within [element]'s file, so `null` in a template outside any it writes. */
@RequiresReadLock
internal fun enclosingInFile(element: PsiElement, view: (Call) -> SyntacticCall): Call? =
    innermostQuoteOrModular(Unquote.escaped(element, view) ?: element, view)

/** The innermost `quote` or modular in [element]'s file whose body holds [element], where it is written. */
@RequiresReadLock
fun innermostQuoteOrModular(element: PsiElement, view: (Call) -> SyntacticCall): Call? =
    generateSequence(element.parent) { it.parent }
        .takeWhile { it !is PsiFile }
        .filterIsInstance<Call>()
        .firstOrNull { call -> view(call).let { QuoteMacro.`is`(it) || Stub.isModular(it) } && isInBody(call, element) }

/** What Elixir compiles a template's code in, whose aliases and module are the template's. */
internal sealed interface CompiledBy {
    /** The code around [sigil], which holds the template. */
    class Sigil(val sigil: PsiElement) : CompiledBy

    /** The end of [modular]'s body, for a template file. */
    class Modular(val modular: Call) : CompiledBy

    /** Code that isn't found, for a template file. */
    data object Unfound : CompiledBy
}

/**
 * What compiles the code of [element]'s file, where that is a template: `null` for any other file, a documentation
 * example included, and while stubs build. A template file's is kept until [ProjectModules.heldAnswers] moves, as the
 * module the expander names for it may change with no PSI change.
 */
@RequiresReadLock
internal fun compiledBy(element: PsiElement): CompiledBy? {
    if (StubBuildCachedValuesManager.isBuildingStubs) return null
    KeyAtom.injectedSigil(element)?.let { return CompiledBy.Sigil(it) }
    // Completion's copy of a file has no virtual file, so only the original reads as a template.
    val template = (element.containingFile.originalFile as? ElixirFile)?.takeIf(ElixirFile::isTemplate) ?: return null

    return CachedValuesManager.getCachedValue(template) {
        CachedValueProvider.Result.create(
            (template.viewModular() as? Call)?.let(CompiledBy::Modular) ?: CompiledBy.Unfound,
            ProjectModules.getInstance(template.project).heldAnswers
        )
    }
}
