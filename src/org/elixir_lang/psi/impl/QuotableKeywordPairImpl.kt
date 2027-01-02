package org.elixir_lang.psi.impl

import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Macro.KEYWORD_BLOCK_KEYWORDS
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.psi.ElixirKeywordPair
import org.elixir_lang.psi.ElixirNoParenthesesKeywordPair
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.QuotableKeywordPair

@RequiresReadLock
fun QuotableKeywordPair.hasKeywordKey(keywordKeyText: String): Boolean {
    ThreadingAssertions.assertReadAccess()

    return keywordKey.let { it.text == keywordKeyText || AtomName.of(it) == keywordKeyText }
}

/** The atom this pair's key quotes to, or `null` when it quotes to none, as `"#{x}":` does. */
@RequiresReadLock
fun QuotableKeywordPair.keywordAtom(): String? {
    ThreadingAssertions.assertReadAccess()

    val text = keywordKey.text

    return if (text in KEYWORD_BLOCK_KEYWORDS) text else AtomName.of(keywordKey)
}

object QuotableKeywordPairImpl {
    @JvmStatic
    fun getKeywordValue(keywordPair: ElixirKeywordPair): Quotable {
        val children = keywordPair.children

        assert(children.size >= 2)

        return children[1].stripAccessExpressionAndParentheses() as Quotable
    }

    @JvmStatic
    fun getKeywordValue(noParenthesesKeywordPair: ElixirNoParenthesesKeywordPair): Quotable {
        val children = noParenthesesKeywordPair.children

        assert(children.size >= 2)

        return children[1].stripAccessExpressionAndParentheses() as Quotable
    }
}
