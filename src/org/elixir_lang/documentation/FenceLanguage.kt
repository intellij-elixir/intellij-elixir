package org.elixir_lang.documentation

import com.intellij.lang.Language
import com.intellij.lang.documentation.QuickDocHighlightingHelper

/** The language a code fence's [info] string names by its first word, or `null` where it names none the IDE knows. */
internal fun fenceLanguage(info: CharSequence?): Language? =
    QuickDocHighlightingHelper.guessLanguage(info?.trimStart()?.takeWhile { !it.isWhitespace() }?.toString())
