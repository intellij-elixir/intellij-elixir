package org.elixir_lang.psi.impl

import org.elixir_lang.lexer.StackFrame
import org.elixir_lang.psi.SigilLine

/** The delimiter that closes [sigilLine], read from the one that opens it, as a sigil still being written has no other. */
fun terminator(sigilLine: SigilLine): Char = StackFrame.TERMINATOR_BY_PROMOTER.getValue(sigilLine.sigilDelimiter()).single()
