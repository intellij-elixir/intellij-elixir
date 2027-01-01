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
import com.intellij.util.ProcessingContext
import org.elixir_lang.expander.ExpanderThreads
import org.elixir_lang.expander.RouteReader
import org.elixir_lang.expander.VerifiedRoutes
import org.elixir_lang.psi.Body
import org.elixir_lang.psi.HeredocLineable
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.psi.SigilLine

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
            val matching = result.withPrefixMatcher(PlainPrefixMatcher(offers.typed))
            val written = sigil.containingFile.text.substring(offers.start, parameters.offset)

            offers.offers.forEach { matching.addElement(lookup(it, offers.start, written, (sigil as? SigilLine)?.terminator())) }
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
 * [offer], shown as the route writes it. Accepted, it takes the place of [written], the text from [start] that it follows,
 * whose whole segments are kept as they are written, in a sigil ended by [terminator], `null` in a heredoc, which
 * escapes none. The caret goes in its first dynamic part, or at the end where there is none.
 */
private fun lookup(offer: VerifiedRoutes.Offer, start: Int, written: String, terminator: Char?): LookupElement {
    val kept = written.substring(0, written.lastIndexOf('/') + 1)
    val rest = written(offer.rest, terminator)
    val dynamic = rest.indexOf(INTERPOLATION)
    val caret = start + kept.length + if (dynamic < 0) rest.length else dynamic + "#{".length

    return LookupElementBuilder.create(offer.path).withInsertHandler { context, _ ->
        context.document.replaceString(start, context.tailOffset, kept + rest)
        context.editor.caretModel.moveToOffset(caret)
    }
}

/** [path] as a `~p` ended by [terminator] writes it: the terminator escaped, each dynamic part an empty interpolation. */
private fun written(path: String, terminator: Char?): String {
    fun escape(text: String) = if (terminator == null) text else text.replace("$terminator", "\\$terminator")

    return RouteReader.segments(path).joinToString(escape("/")) { (literal, name) ->
        escape(literal) + if (name == null) "" else INTERPOLATION
    }
}

private const val INTERPOLATION = "#{}"
