package org.elixir_lang.heex.completion

import com.intellij.codeInsight.lookup.CharFilter
import com.intellij.codeInsight.lookup.Lookup
import org.elixir_lang.heex.isInHeex

/** Closes the list open after `<` when a `.` makes the name a component's, so that the one a `.` opens is a component's. */
internal class HeexTagNameCharFilter : CharFilter() {
    override fun acceptChar(c: Char, prefixLength: Int, lookup: Lookup): Result? =
        if (c == '.' && lookup.psiFile?.isInHeex() == true && startsTag(lookup)) Result.HIDE_LOOKUP else null

    private fun startsTag(lookup: Lookup): Boolean =
        lookup.editor.let { it.document.charsSequence.getOrNull(it.caretModel.offset - 1) == '<' }
}
