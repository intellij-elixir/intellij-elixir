package org.elixir_lang.heex.lexer.look_ahead;

import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

/**
 * A start tag is read as Phoenix's tokenizer reads it (tag_engine/tokenizer.ex): a {@code {...}}
 * attribute value or root attribute is Elixir in every tag, a quoted value is literal text, a
 * {@code >} or {@code />} inside either does not end the tag, and {@code <script>}/{@code <style>}
 * raw text starts only after the start tag's {@code >}. Rows pin token types; {@link
 * org.elixir_lang.heex.lexer.RestartabilityTest} covers the lexer's state.
 */
@RunWith(Parameterized.class)
public class StartTagTest extends Test {
    private static final Lex[][] SEQUENCES = new Lex[][]{
            // A {...} value in a script or style start tag is Elixir.
            lexes(data("<script src="), curly("@s"), data("></script>")),
            lexes(data("<script defer phx-track-static type=\"text/javascript\" src="), curly("~p\"/assets/js/app.js\""), data("></script>")),
            lexes(data("<style nonce="), curly("@csp_nonce"), data("></style>")),
            // A {...} root attribute is Elixir.
            lexes(data("<script "), curly("@rest"), data("></script>")),
            lexes(data("<div "), curly("@rest"), data(">"), curly("@y"), data("</div>")),
            // A { inside a quoted value is text, in any tag.
            lexes(data("<div x-data=\"{ open: false }\">x</div>")),
            lexes(data("<div title='{a}'>x</div>")),
            lexes(data("<script title=\"{a}\"></script>")),
            // A > or /> inside a quoted value or a {...} value does not end the start tag.
            lexes(data("<script title=\"a>b\" src="), curly("@s"), data("></script>")),
            lexes(data("<script title=\"a/>b\">{x}</script>")),
            lexes(data("<script src="), curly("a > b"), data("></script>")),
            lexes(data("<script src="), curly("a />"), data("></script>")),
            // A self-closing script or style has no raw text.
            lexes(data("<script src="), curly("@s"), data(" /><p>"), curly("@x"), data("</p>")),
            lexes(data("<style media=\"screen\" /><p>"), curly("@x"), data("</p>")),
            lexes(data("<script>{a}</script>")),
            lexes(data("<style>{a}</style>")),
            // <Script> and <STYLE> are components in Phoenix, not raw text.
            lexes(data("<Script>"), curly("@x"), data("</Script>")),
            lexes(data("<STYLE>"), curly("@x"), data("</STYLE>")),
            // Raw text ends only at a lowercase end tag.
            lexes(data("<script>{a}</SCRIPT>{b}</script>")),
            // A < not followed by a tag-name character opens no start tag.
            lexes(data("a < b "), curly("x")),
            // An EEx tag where an attribute name would be, inside a quoted value, an unquoted value:
            // Phoenix raises; the lexer reads the EEx tag as EEx and goes on.
            lexes(data("<div "), eex(" x "), data(" class="), curly("@c"), data(">"), curly("@y"), data("</div>")),
            lexes(data("<div id=\""), eex(" @id "), data("\">"), curly("@y"), data("</div>")),
            lexes(data("<div title=\""), eex(" \"a>b\" "), data("\" class="), curly("@c"), data(">"), curly("@y"), data("</div>")),
            lexes(data("<input type=text value="), curly("@v"), data(">"), curly("@y")),
            lexes(data("<script src=x />"), curly("a")),
            lexes(data("<script src=x/>"), curly("a"))
    };

    public StartTagTest(@NotNull Sequence sequence) {
        super(sequence);
    }

    @Contract(pure = true)
    @NotNull
    @Parameterized.Parameters(name = "#{index} {0}")
    public static Iterable<Object> parameters() {
        return Arrays.stream(SEQUENCES).<Object>map(Sequence::new)::iterator;
    }

    @org.junit.Test
    public void startTag() {
        assertSequence();
    }
}
