package org.elixir_lang.elixir_flex_lexer.atom_start;

import org.elixir_lang.ElixirFlexLexer;
import org.elixir_lang.psi.ElixirTypes;
import org.jetbrains.annotations.NotNull;
import org.junit.experimental.theories.DataPoints;
import org.junit.experimental.theories.Theories;
import org.junit.experimental.theories.Theory;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Created by kadie.enheduanna.inanna on 9/28/14.
 */
@RunWith(Theories.class)
public class WholeTest extends org.elixir_lang.elixir_flex_lexer.Test {
    /*
     * Methods
     */

    @DataPoints
    public static CharSequence[] dataPoints() {
        return new CharSequence[] {
                "!",
                "!=",
                "!==",
                "%",
                "%{}",
                "&",
                "&&",
                "&&&",
                "*",
                "+",
                "++",
                "+++",
                "-",
                "--",
                "---",
                "->",
                ".",
                "...",
                "/",
                "::",
                "<",
                "<-",
                "<<<",
                "<<>>",
                "<<~",
                "<=",
                "<>",
                "<|>",
                "<~",
                "<~>",
                "=",
                "==",
                "===",
                "=~",
                ">",
                ">=",
                ">>>",
                "@",
                "\\\\",
                "^",
                "^^^",
                "{}",
                "|",
                "|>",
                "||",
                "|||",
                "~>",
                "~>>",
                "~~~"
        };
    }

    @Override
    protected void start(@NotNull CharSequence charSequence) {
        // start to trigger ATOM_START state
        CharSequence fullCharSequence = ":" + charSequence;
        super.start(fullCharSequence);
        // consume ':'
        lexer.advance();
    }

    @Theory
    public void operatorIsWholeAtom(CharSequence charSequence) {
        start(charSequence);

        assertEquals(ElixirTypes.ATOM_FRAGMENT, lexer.getTokenType());

        lexer.advance();

        assertEquals(ElixirFlexLexer.ADDITION_OR_SUBTRACTION_OR_WHITE_SPACE_MAYBE, lexer.getState());

        // Asserting null on the *first* advance is what makes this discriminating: a second advance
        // consumes a stray trailing token, so an operator lexed as two tokens would still reach null.
        assertNull("Failure: expected all of \"" + charSequence + "\" to be one atom fragment", lexer.getTokenType());
    }
}
