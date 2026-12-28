package org.elixir_lang.heex.lexer.look_ahead;

import com.intellij.psi.TokenType;
import org.elixir_lang.heex.lexer.Flex;
import org.elixir_lang.heex.psi.Types;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.stream.Stream;

@RunWith(Parameterized.class)
public class WhiteSpaceBodyTest extends Test {
    private static final Lex[][] TAGS = new Lex[][]{
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("", Types.EMPTY_MARKER, Flex.ELIXIR), new Lex(" ", Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("#", Types.COMMENT_MARKER, Flex.COMMENT), new Lex(" ", Types.COMMENT, Flex.COMMENT), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)},
            {new Lex("<%%", Types.ESCAPED_OPENING, Flex.YYINITIAL), new Lex(" %>", Types.DATA, Flex.YYINITIAL)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("/", Types.FORWARD_SLASH_MARKER, Flex.ELIXIR), new Lex(" ", Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("=", Types.EQUALS_MARKER, Flex.ELIXIR), new Lex(" ", Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("|", Types.PIPE_MARKER, Flex.ELIXIR), new Lex(" ", Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)},
            {new Lex("<%", Types.OPENING, Flex.LONG_COMMENT_MARKER), new Lex("!--", Types.COMMENT_MARKER, Flex.LONG_COMMENT), new Lex(" ", Types.COMMENT, Flex.LONG_COMMENT), new Lex("--%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)}
    };

    /** Blank text before a tag with no marker is white space, whatever follows its {@code <%}. */
    private static final String[] PROCEDURAL_BODIES = {"\t_ -> ", "\n_ -> ", "x ", "_ -> ", "!x ", "!-x "};

    /** Blank text before these is data. */
    private static final Lex[][] MARKED_OPENINGS = new Lex[][]{
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("=", Types.EQUALS_MARKER, Flex.ELIXIR)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("#", Types.COMMENT_MARKER, Flex.COMMENT)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("/", Types.FORWARD_SLASH_MARKER, Flex.ELIXIR)},
            {new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("|", Types.PIPE_MARKER, Flex.ELIXIR)},
            {new Lex("<%%", Types.ESCAPED_OPENING, Flex.YYINITIAL)},
            {new Lex("<%", Types.OPENING, Flex.LONG_COMMENT_MARKER), new Lex("!--", Types.COMMENT_MARKER, Flex.LONG_COMMENT)}
    };

    private static final Lex[] CLOSED_TAG = {
            new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("", Types.EMPTY_MARKER, Flex.ELIXIR),
            new Lex(" ", Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)
    };

    private static Lex[] blankThen(@NotNull Lex blank, Lex... next) {
        return Stream.of(CLOSED_TAG, new Lex[]{blank}, next).flatMap(Stream::of).toArray(Lex[]::new);
    }

    public WhiteSpaceBodyTest(@NotNull Sequence sequence) {
        super(sequence);
    }

    @Contract(pure = true)
    @NotNull
    @Parameterized.Parameters(name = "#{index} {0}")
    public static Iterable<Object> parameters() {
        Collection<Object> parameters = new ArrayList<>();
        Arrays.stream(TAGS).map(Sequence::new).forEach(parameters::add);

        for (String body : PROCEDURAL_BODIES) {
            parameters.add(new Sequence(blankThen(
                    new Lex("\n  ", TokenType.WHITE_SPACE, Flex.WHITESPACE_MAYBE),
                    new Lex("<%", Types.OPENING, Flex.MARKER_MAYBE), new Lex("", Types.EMPTY_MARKER, Flex.ELIXIR),
                    new Lex(body, Types.ELIXIR, Flex.ELIXIR), new Lex("%>", Types.CLOSING, Flex.WHITESPACE_MAYBE)
            )));
        }

        for (Lex[] opening : MARKED_OPENINGS) {
            parameters.add(new Sequence(blankThen(new Lex("\n  ", Types.DATA, Flex.YYINITIAL), opening)));
        }

        return parameters;
    }

    @org.junit.Test
    public void whiteSpaceBody() {
        assertSequence();
    }
}
