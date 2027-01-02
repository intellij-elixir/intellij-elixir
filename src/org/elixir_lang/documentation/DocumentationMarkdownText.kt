package org.elixir_lang.documentation

import com.intellij.psi.PsiElement
import org.elixir_lang.expander.Summary
import org.elixir_lang.expander.decodeUtf8
import org.elixir_lang.expander.stringOf
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.Line
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.decodedTextStart

/**
 * The markdown text of a doc's value, that of `@doc`, `@moduledoc`, `@typedoc` or a `doc:`: the string Elixir stores,
 * or, where that is not read, what is written in it, without a heredoc's indentation. It is not read of a sigil other
 * than `~s` and `~S`, an interpolation or an invalid escape.
 *
 * @return `null` if the element type is not a recognized documentation quote form.
 */
fun PsiElement.documentationMarkdownText(): String? =
    when (this) {
        is HeredocLiteral -> storedText() ?: dedentedDocumentationMarkdownText()
        is Line -> storedText() ?: body?.text
        else -> null
    }

/** The string Elixir stores for [this], `null` where it is no plain string, `~s` or `~S`. */
private fun PsiElement.storedText(): String? {
    val lowered = ElementLowering.lower(this)
    val name = (this as? Sigil)?.sigilName()
    val stored =
        if (name == "s" || name == "S") {
            val output = (lowered as? ElixirAst.Call)?.let { stringOf(it, unescaped = name == "s", languageLevelFor(this)) }

            (output as? Summary.Output.Built)?.ast
        } else {
            lowered
        }

    return (stored as? ElixirAst.Literal.Binary)?.bytes?.let(::decodeUtf8)
}

/**
 * Extracts markdown text from a documentation heredoc, stripping the heredoc
 * indentation prefix (determined by the closing `"""` position) from each line.
 *
 * For example, given a heredoc indented 2 spaces:
 * ```
 *   @doc """
 *   Hello world.
 *
 *       code_example()
 *   """
 * ```
 * The heredoc lines in the PSI contain the 2-space prefix on each line.
 * This function strips that prefix, or as much of it as a line less indented than the closing `"""` has,
 * producing the raw markdown:
 * ```
 * Hello world.
 *
 *     code_example()
 * ```
 */
fun HeredocLiteral.dedentedDocumentationMarkdownText(): String =
    heredocLineList.joinToString(separator = "") { line -> line.text.substring(line.decodedTextStart(heredocPrefix.textLength)) }
