package org.elixir_lang.psi.__module__

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parentsOfType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.stub.type.call.Stub

/**
 * The innermost `quote` or modular whose body holds [element]. A `__MODULE__` there names that modular, or, in a
 * `quote`, its caller's module. A module's or `quote`'s own arguments are evaluated outside it. What a `quote`
 * unquotes runs where the `quote` is, past any module the `quote` writes around it.
 */
@RequiresReadLock
fun enclosingQuoteOrModular(element: PsiElement): Call? =
    enclosingInFile(element) ?: templateHost(element)?.let(::enclosingQuoteOrModular)

/** The modular a `__MODULE__` at [element] names: none in a `quote`'s body, whose module is its caller's. */
@RequiresReadLock
fun currentModularAt(element: PsiElement): Call? = enclosingQuoteOrModular(element)?.takeUnless(QuoteMacro::`is`)

/**
 * The `quote` whose body holds [element], past any modular written in that body, whose code is quoted too. Outside a
 * template, every step is a call around [element], so with no `quote` among those calls there is none.
 */
@RequiresReadLock
fun enclosingQuote(element: PsiElement): Call? =
    if (!isTemplate(element) && element.parentsOfType<Call>(withSelf = false).none(QuoteMacro::`is`)) {
        null
    } else {
        generateSequence(enclosingQuoteOrModular(element), ::enclosingQuoteOrModular).firstOrNull(QuoteMacro::`is`)
    }

/**
 * The outermost [enclosingQuote] of [element], whose scope an alias [element] names is expanded in: each `quote` inside
 * it keeps the alias it stores (`elixir_quote.erl:357-365`).
 */
@RequiresReadLock
fun outermostQuote(element: PsiElement): Call? = generateSequence(enclosingQuote(element), ::enclosingQuote).lastOrNull()

@RequiresReadLock
fun isInBody(enclosing: Call, element: PsiElement): Boolean = PsiTreeUtil.isAncestor(enclosing.body(), element, false)

@RequiresReadLock
private fun enclosingInFile(element: PsiElement): Call? = innermostQuoteOrModular(Unquote.escaped(element) ?: element)

/** The innermost `quote` or modular in [element]'s file whose body holds [element], where it is written. */
@RequiresReadLock
fun innermostQuoteOrModular(element: PsiElement): Call? =
    generateSequence(element.parent) { it.parent }
        .takeWhile { it !is PsiFile }
        .filterIsInstance<Call>()
        .firstOrNull { call -> (QuoteMacro.`is`(call) || Stub.isModular(call)) && isInBody(call, element) }

/** A template sigil's Elixir is compiled in the module that holds the sigil; a documentation example's is not. */
@RequiresReadLock
private fun templateHost(element: PsiElement): PsiElement? =
    if (isTemplate(element)) InjectedLanguageManager.getInstance(element.project).getInjectionHost(element) else null

private fun isTemplate(element: PsiElement): Boolean = element.containingFile.viewProvider is TemplateLanguageFileViewProvider
