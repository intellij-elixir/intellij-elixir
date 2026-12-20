package org.elixir_lang.heex.lexer.look_ahead;

import com.intellij.psi.tree.IElementType;
import org.elixir_lang.heex.lexer.LookAhead;
import org.elixir_lang.heex.psi.Types;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

public abstract class Test extends org.elixir_lang.flex_lexer.Test<LookAhead> {
    static class Lex {
        /** For a row that pins token types only; restart rows cover the lexer's state. */
        static final int ANY_STATE = -1;

        @NotNull
        final CharSequence text;
        @NotNull
        public final IElementType tokenType;
        public final int state;

        Lex(@NotNull CharSequence text, @NotNull IElementType tokenType, int state) {
            this.text = text;
            this.tokenType = tokenType;
            this.state = state;
        }

        Lex(@NotNull CharSequence text, @NotNull IElementType tokenType) {
            this(text, tokenType, ANY_STATE);
        }

        @NotNull
        CharSequence text() {
            return text;
        }

        @Override
        public String toString() {
            return "\"" + text + "\" parses as " + tokenType +
                    (state == ANY_STATE ? "" : " and advances to state " + state);
        }
    }
    public static class Sequence {
        @NotNull
        final Lex[] lexes;
        @NotNull
        final CharSequence text;

        private static String text(@NotNull Lex... lexes) {
            return Arrays.stream(lexes).map(Lex::text).collect(Collectors.joining());
        }

        Sequence(@NotNull Lex... lexes) {
            this.lexes = lexes;
            this.text = text(lexes);
        }

        public String toString() {
            return "\"" + text + "\" is a sequence where " +
                    Arrays.stream(lexes).map(Lex::toString).collect(Collectors.joining("; "));
        }
    }

    /*
     * Shorthand for rows that pin token types: {@code lexes(data("<p>"), curly("@x"), data("</p>"))}.
     */

    static Lex data(@NotNull String text) {
        return new Lex(text, Types.DATA);
    }

    /** The tokens of a {@code {expression}} lexed as Elixir. */
    static Lex[] curly(@NotNull String expression) {
        return new Lex[]{
                new Lex("{", Types.BRACE_OPENING),
                new Lex("", Types.EQUALS_MARKER),
                new Lex(expression, Types.ELIXIR),
                new Lex("}", Types.BRACE_CLOSING)
        };
    }

    /** The tokens of a {@code <%= expression %>} tag, whose {@code %>} is followed by something other than whitespace and a tag. */
    static Lex[] eex(@NotNull String expression) {
        return new Lex[]{
                new Lex("<%", Types.OPENING),
                new Lex("=", Types.EQUALS_MARKER),
                new Lex(expression, Types.ELIXIR),
                new Lex("%>", Types.CLOSING)
        };
    }

    /** Flattens {@link Lex} and {@code Lex[]} arguments into one row. */
    static Lex[] lexes(@NotNull Object... parts) {
        java.util.List<Lex> lexes = new java.util.ArrayList<>();

        for (Object part : parts) {
            if (part instanceof Lex) {
                lexes.add((Lex) part);
            } else {
                lexes.addAll(Arrays.asList((Lex[]) part));
            }
        }

        return lexes.toArray(new Lex[0]);
    }

    /*
     * Fields
     */

    @NotNull
    final Sequence sequence;

    /*
     * Constructors
     */

    Test(@NotNull Sequence sequence) {
        this.sequence = sequence;
    }

    /*
     * Methods
     */

    @Override
    protected LookAhead lexer() {
        return new LookAhead();
    }

    protected void assertSequence() {
        start(sequence.text);
        Lex[] lexes = sequence.lexes;

        for (int i = 0; i < lexes.length; i++) {
            Lex lex = lexes[i];

            // text and tokenType before advancing to state because lexer is look-ahead
            assertEquals("Text #" + i + " expected (\"" + lex.text + "\") differs from actual (\"" + lexer.getTokenText() +  "\")", lex.text, lexer.getTokenText());
            assertEquals("TokenType " + i, lex.tokenType, lexer.getTokenType());

            lexer.advance();

            if (lex.state != Lex.ANY_STATE) {
                assertEquals("State " + i, lex.state, lexer.getState());
            }
        }

    }
}
