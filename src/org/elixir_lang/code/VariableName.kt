package org.elixir_lang.code

import com.ericsson.otp.erlang.OtpErlangAtom

fun sanitizeErlangVariableName(name: OtpErlangAtom): String = sanitizeErlangVariableName(name.atomValue())

/**
 * The Elixir variable an Erlang parameter named [name] is written as: its leading `_`s trimmed where a letter follows
 * them, as `_Opts` is `opts`, then sanitized. `__` and `_1` are kept, since trimming would leave no variable.
 */
fun erlangParameterName(name: String): String =
    sanitizeErlangVariableName(name.trimStart('_').takeIf { it.firstOrNull()?.isLetter() == true } ?: name)

fun sanitizeErlangVariableName(name: String): String {
    val lowered = name.replaceFirstChar { it.lowercase() }
    if (InspectAtom.classify(lowered) == InspectAtom.Class.IDENTIFIER) return escapeElixirVariableKeyword(lowered)

    val trailingPunctuation = lowered.lastOrNull()?.takeIf { it == '?' || it == '!' }?.toString() ?: ""
    val stem = if (trailingPunctuation.isEmpty()) lowered else lowered.dropLast(1)

    val sanitizedStem = buildString(stem.length.coerceAtLeast(1)) {
        for ((index, character) in stem.withIndex()) {
            val isAllowed = if (index == 0) {
                character.isLowerCase() || character == '_'
            } else {
                character.isLetterOrDigit() || character == '_'
            }

            append(if (isAllowed) character else '_')
        }
    }.ifEmpty { "_" }

    return escapeElixirVariableKeyword("$sanitizedStem$trailingPunctuation")
}
