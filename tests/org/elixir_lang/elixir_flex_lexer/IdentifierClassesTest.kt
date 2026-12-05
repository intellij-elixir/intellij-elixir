package org.elixir_lang.elixir_flex_lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.elixir_lang.annotator.unicode_security.IdentifierTable
import org.elixir_lang.psi.ElixirTypes
import org.junit.Assert.assertEquals
import org.junit.Test

/** The lexer reads a code point above 127 by the classes `identifiers-union.tsv` gives it. */
class IdentifierClassesTest : org.elixir_lang.elixir_flex_lexer.Test() {
    @Test
    fun `a start code point starts an identifier`() {
        assertEveryCodePoint(IdentifierTable.START) { character ->
            firstToken("$character = 1") == ElixirTypes.IDENTIFIER_TOKEN to character
        }
    }

    @Test
    fun `an upper code point starts an atom and no word`() {
        assertEveryCodePoint(IdentifierTable.UPPER) { character ->
            tokens(":$character") == listOf(ElixirTypes.COLON to ":", ElixirTypes.ATOM_FRAGMENT to character) &&
                firstToken(character).first == TokenType.BAD_CHARACTER
        }
    }

    @Test
    fun `a continue code point continues an identifier`() {
        assertEveryCodePoint(IdentifierTable.CONTINUE) { character ->
            firstToken("a$character") == ElixirTypes.IDENTIFIER_TOKEN to "a$character"
        }
    }

    @Test
    fun `a code point in no class ends an identifier`() {
        assertEquals(
            listOf(ElixirTypes.IDENTIFIER_TOKEN to "a", TokenType.BAD_CHARACTER to "ⸯ"),
            tokens("aⸯ")
        )
    }

    private fun assertEveryCodePoint(identifierClass: Int, lexes: (String) -> Boolean) {
        val codePoints =
            (128..Character.MAX_CODE_POINT).filter { IdentifierTable.union.classesOf(it) and identifierClass != 0 }
        val failures = codePoints.filterNot { lexes(String(Character.toChars(it))) }

        assertEquals(
            "${failures.size} of ${codePoints.size} code points in class $identifierClass lex otherwise, first " +
                failures.take(20).joinToString { "U+%04X".format(it) },
            0,
            failures.size
        )
    }

    private fun firstToken(text: String): Pair<IElementType?, String> {
        lexer.start(text)

        return lexer.tokenType to lexer.tokenText
    }

    private fun tokens(text: String): List<Pair<IElementType, String>> {
        lexer.start(text)

        return buildList {
            while (true) {
                val tokenType = lexer.tokenType ?: break
                add(tokenType to lexer.tokenText)
                lexer.advance()
            }
        }
    }
}
