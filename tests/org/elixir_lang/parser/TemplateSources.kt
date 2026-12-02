package org.elixir_lang.parser

import org.elixir_lang.language_level.elixir
import org.elixir_lang.model.psi.words.sigil

/** A step range, which Elixir parses from 1.12. */
internal const val STEP = "Enum.to_list(1..10//2)"

/** A keyword straight after a binary number. */
internal const val KEYWORD_AFTER_NUMBER = "0b1and true"

/** A release before [STEP] parses. */
internal val BEFORE_STEP = elixir("1.11.4")

internal val NEWEST = elixir("1.20.4")

/** [elixir] in an EEx output tag. */
internal fun template(elixir: String): String = "<div><%= $elixir %></div>\n"

/** [template] of [elixir] in a heredoc of the sigil [name], in a function of an `.ex` file. */
internal fun templateSigil(name: String, elixir: String): String = sigil(template(elixir), name)
