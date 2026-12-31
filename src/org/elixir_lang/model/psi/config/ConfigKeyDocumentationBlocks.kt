package org.elixir_lang.model.psi.config

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.psi.ElixirAnonymousFunction
import org.elixir_lang.psi.ElixirBlockItem
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirStabOperation
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.blockCall
import org.elixir_lang.psi.impl.call.blockKeywordPairs
import org.elixir_lang.psi.impl.keywordAtom

/**
 * The blocks [element] is written in, outermost first, each as the head of the call that has it, then the word of the
 * part it is in where that isn't `do`, then the pattern of its `->` clause: `if config_env() == :prod, else`,
 * `case config_env(), :dev` or `fn x`.
 */
@RequiresReadLock
internal fun enclosingBlocks(element: PsiElement): List<String> {
    val blocks = mutableListOf<String>()
    var word: String? = null
    var pattern: String? = null

    fun add(head: String) {
        blocks.add(listOfNotNull(head, word, pattern).joinToString(", "))
        word = null
        pattern = null
    }

    for (node in generateSequence(element) { it.parent }.takeWhile { it !is PsiFile }) {
        when (node) {
            is ElixirStabOperation -> pattern = node.leftOperand()?.let(::written)
            is ElixirBlockItem -> word = node.blockIdentifier.text
            is ElixirDoBlock -> (node.parent as? Call)?.let { add(head(it)) }
            is QuotableKeywordPair -> node.blockCall()?.let { call ->
                word = node.keywordAtom()?.takeUnless { it == "do" }
                add(head(call))
            }
            is ElixirAnonymousFunction -> {
                val clause = pattern
                pattern = null
                add(listOfNotNull("fn", clause).joinToString(" "))
            }
        }
    }

    return blocks.asReversed()
}

/** [call] without its blocks: its name and the arguments before them. */
@RequiresReadLock
private fun head(call: Call): String {
    val name = listOfNotNull(call.moduleName(), call.functionName()).joinToString(".")
    val pairs = call.blockKeywordPairs()
    val arguments = call.primaryArguments().orEmpty()
        .filterNotNull()
        .filterNot { argument -> pairs.any { PsiTreeUtil.isAncestor(argument, it, false) } }
        .joinToString(", ", transform = ::written)

    return listOf(name, arguments).filter(String::isNotEmpty).joinToString(" ")
}

private fun written(element: PsiElement): String = ParameterText.normalised(element.text)
