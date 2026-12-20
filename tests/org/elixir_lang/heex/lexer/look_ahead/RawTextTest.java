package org.elixir_lang.heex.lexer.look_ahead;

import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

/**
 * An HTML comment is raw text up to {@code -->} and a doctype is raw text up to {@code >}, as in
 * Phoenix's tokenizer: a {@code {} in either is text. An EEx tag inside either is still EEx,
 * because Phoenix's engine evaluates EEx before the tokenizer reads the text between the tags.
 */
@RunWith(Parameterized.class)
public class RawTextTest extends Test {
    private static final Lex[][] SEQUENCES = new Lex[][]{
            lexes(data("<!-- {x} -->"), curly("y")),
            lexes(data("<!-- "), eex(" 1 "), data(" {x} -->"), curly("y")),
            lexes(data("<!---->"), curly("y")),
            lexes(data("<!-- {x}"), eex(" 1 "), data("{y}")),
            lexes(data("<!DOCTYPE {x}>"), curly("y")),
            lexes(data("<!doctype {x}>"), curly("y")),
            lexes(data("<!DOCTYPE "), eex(" x "), data(" {a}>"), curly("y"))
    };

    public RawTextTest(@NotNull Sequence sequence) {
        super(sequence);
    }

    @Contract(pure = true)
    @NotNull
    @Parameterized.Parameters(name = "#{index} {0}")
    public static Iterable<Object> parameters() {
        return Arrays.stream(SEQUENCES).<Object>map(Sequence::new)::iterator;
    }

    @org.junit.Test
    public void rawText() {
        assertSequence();
    }
}
