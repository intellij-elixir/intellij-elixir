package org.elixir_lang.heex.lexer.look_ahead;

import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

/**
 * After a tag carrying {@code phx-no-curly-interpolation}, {@code {} is text until Phoenix's
 * tokenizer counter turns braces back on: every {@code >} that is not a script or style start tag's,
 * void tags included, adds one, every {@code </name>} takes one away, and {@code />} and
 * {@code </script>}/{@code </style>} leave it alone. The first four rows are Phoenix's own cases
 * (phoenix_live_view's html_engine_test.exs, "phx-no-curly-interpolation").
 */
@RunWith(Parameterized.class)
public class NoCurlyInterpolationTest extends Test {
    private static final Lex[][] SEQUENCES = new Lex[][]{
            lexes(data("<div phx-no-curly-interpolation>{open}"), eex(" :eval "), data("{close}</div>")),
            lexes(data("<div phx-no-curly-interpolation>{open}{"), eex(" :eval "), data("}{close}</div>")),
            lexes(curly(":pre"), data("<style phx-no-curly-interpolation>{css}</style>"), curly(":post")),
            lexes(data("<div phx-no-curly-interpolation>{:pre}<style phx-no-curly-interpolation>{css}</style>{:post}</div>")),
            // A start tag inside the body reads its attributes as usual.
            lexes(data("<div phx-no-curly-interpolation><p class="), curly("@c"), data(">{a}</p></div>"), curly("b")),
            // A void tag adds one with no end tag to take it away, so the counter comes back late.
            lexes(data("<div phx-no-curly-interpolation><br>{a}</div>{b}</p>"), curly("c")),
            // A self-closing tag turns braces off with no body, and the counter decides where that ends.
            lexes(data("<input phx-no-curly-interpolation />{a}<p>{b}</p>"), curly("c")),
            lexes(data("<div><input phx-no-curly-interpolation /></div>{x}")),
            // The attribute does nothing on <script> and <style>.
            lexes(data("<script phx-no-curly-interpolation>{a}</script>"), curly("b")),
            lexes(data("<style phx-no-curly-interpolation>{a}</style>"), curly("b")),
            // The attribute matters only as a whole name.
            lexes(data("<div data-phx-no-curly-interpolation>"), curly("a"), data("</div>")),
            // On a tag already inside a no-curly body it changes nothing.
            lexes(data("<div phx-no-curly-interpolation><p phx-no-curly-interpolation>{a}</p>{b}</div>"), curly("c")),
            // The depth is exact at its upper bound of 15: fourteen nested tags, then back out to braces on.
            lexes(data("<div phx-no-curly-interpolation>" + "<p>".repeat(14) + "{a}" + "</p>".repeat(14) + "{b}</div>"), curly("c")),
            // And at its lower bound of -4: four end tags past a self-closing one, then five tags in and one out.
            lexes(data("<div><div><div><div><input phx-no-curly-interpolation />{a}</div></div></div></div>" + "<p>".repeat(5) + "</p>"), curly("b"))
    };

    public NoCurlyInterpolationTest(@NotNull Sequence sequence) {
        super(sequence);
    }

    @Contract(pure = true)
    @NotNull
    @Parameterized.Parameters(name = "#{index} {0}")
    public static Iterable<Object> parameters() {
        return Arrays.stream(SEQUENCES).<Object>map(Sequence::new)::iterator;
    }

    @org.junit.Test
    public void noCurlyInterpolation() {
        assertSequence();
    }
}
