package org.elixir_lang.eex.lexer.look_ahead;

import org.elixir_lang.eex.lexer.Flex;
import org.elixir_lang.eex.psi.Types;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

/** {@code <%!-- ... --%>} EEx comments, from Elixir 1.14. */
@RunWith(Parameterized.class)
public class LongCommentTest extends Test {
    private static final Lex[][] SEQUENCES = new Lex[][]{
            // Only `--%>` closes the comment.
            {
                    new Lex("<%", Types.OPENING, Flex.LONG_COMMENT_MARKER),
                    new Lex("!--", Types.COMMENT_MARKER, Flex.LONG_COMMENT),
                    new Lex(" a %> comment ", Types.COMMENT, Flex.LONG_COMMENT),
                    new Lex("--%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)
            },
            // Unterminated: runs to EOF with no CLOSING token.
            {
                    new Lex("<%", Types.OPENING, Flex.LONG_COMMENT_MARKER),
                    new Lex("!--", Types.COMMENT_MARKER, Flex.LONG_COMMENT),
                    new Lex(" unterminated", Types.COMMENT, Flex.LONG_COMMENT)
            }
    };

    public LongCommentTest(@NotNull Sequence sequence) {
        super(sequence);
    }

    @Contract(pure = true)
    @NotNull
    @Parameterized.Parameters(name = "#{index} {0}")
    public static Iterable<Object> parameters() {
        return Arrays.stream(SEQUENCES).<Object>map(Sequence::new)::iterator;
    }

    @org.junit.Test
    public void longComment() {
        assertSequence();
    }
}
