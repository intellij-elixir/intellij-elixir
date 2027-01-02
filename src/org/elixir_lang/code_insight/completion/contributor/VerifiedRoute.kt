package org.elixir_lang.code_insight.completion.contributor

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.PlainPrefixMatcher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.util.ProcessingContext
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.expander.ExpanderThreads
import org.elixir_lang.expander.RouteReader
import org.elixir_lang.expander.VerifiedRoutes
import org.elixir_lang.lexer.StackFrame
import org.elixir_lang.psi.Body
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.HeredocLineable
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilHeredocLiteral

/**
 * Inside `~p`, the paths of the routes of the router Phoenix checks it against, as its `@phoenix_routes` holds them when
 * its body ends. Only with the expander on, which compiles the router.
 */
@Suppress("CanBeDumbAware")
internal class VerifiedRoute : CompletionContributor() {
    init {
        extend(CompletionType.BASIC, psiElement().withParent(Body::class.java), Provider)
    }

    private object Provider : CompletionProvider<CompletionParameters>() {
        override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
            val sigil = sigilOf(parameters.position.parent as Body) ?: return
            if (!ExpanderThreads.mayExpand()) return
            val offers = VerifiedRoutes.offers(sigil, parameters.originalFile, parameters.offset) ?: return
            // From the last `/` only, as an offer takes the place of as much text at every other caret. Not from after it, as
            // the platform inserts a lone offer only where something is typed.
            val matching = result.withPrefixMatcher(PlainPrefixMatcher(offers.slash + offers.segment, true))

            offers.offers.forEach { matching.addElement(lookup(it, offers.slash, offers.escapes)) }
        }
    }
}

/** The sigil [body] is the text of, `null` where it is another literal's. */
private fun sigilOf(body: Body): Sigil? =
    when (val owner = body.parent) {
        is Sigil -> owner
        is HeredocLineable -> owner.parent as? SigilHeredocLiteral
        else -> null
    }

/**
 * [offer], shown as the route's path. Accepted, its rest takes the place of the last segment, whose text has [escapes] more
 * characters than it reads as and follows [slash], escaped for the sigil it is written in, as each caret may be in another.
 * The caret goes in its first dynamic part, or at the end where there is none.
 */
private fun lookup(offer: VerifiedRoutes.Offer, slash: String, escapes: Int): LookupElement =
    LookupElementBuilder.create(slash + offer.rest).withPresentableText(offer.path).withInsertHandler { context, _ ->
        val start = context.startOffset - escapes
        val rest = slash + written(offer.rest, terminatorBefore(context.file, context.startOffset))
        val dynamic = rest.indexOf(INTERPOLATION)
        context.document.replaceString(start, context.tailOffset, rest)
        context.editor.caretModel.moveToOffset(start + if (dynamic < 0) rest.length else dynamic + "#{".length)
    }

/**
 * What ends the sigil line whose text [offset] is in, `null` in a heredoc. Read from the tokens before [offset], as an
 * unescaped `/` the platform has just written there, or at a later caret, may leave code that doesn't parse.
 */
private fun terminatorBefore(file: PsiFile, offset: Int): Char? {
    var interpolations = 0
    var leaf = file.viewProvider.findElementAt(offset - 1, ElixirLanguage)

    while (leaf != null) {
        when (leaf.elementType) {
            ElixirTypes.INTERPOLATION_END -> interpolations++
            ElixirTypes.INTERPOLATION_START -> interpolations--
            ElixirTypes.LINE_PROMOTER -> if (interpolations == 0) return StackFrame.TERMINATOR_BY_PROMOTER[leaf.text]?.single()
            ElixirTypes.HEREDOC_PROMOTER -> if (interpolations == 0) return null
        }
        leaf = PsiTreeUtil.prevLeaf(leaf)
    }

    return null
}

/**
 * [path] as a `~p` ended by [terminator] writes it: the terminator escaped, each dynamic part an empty interpolation. `null`
 * in a heredoc, which escapes none.
 */
private fun written(path: String, terminator: Char?): String {
    fun escape(text: String) = if (terminator == null) text else text.replace("$terminator", "\\$terminator")

    return RouteReader.segments(path).joinToString(escape("/")) { (literal, name) ->
        escape(literal) + if (name == null) "" else INTERPOLATION
    }
}

private const val INTERPOLATION = "#{}"
