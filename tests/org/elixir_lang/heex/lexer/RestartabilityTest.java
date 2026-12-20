package org.elixir_lang.heex.lexer;

import com.intellij.lexer.Lexer;
import com.intellij.testFramework.LexerTestCase;
import com.intellij.util.ThrowableRunnable;
import org.elixir_lang.junit.logs.UnexpectedLogs;
import org.jetbrains.annotations.NotNull;

/**
 * {@link LexerTestCase#checkCorrectRestart} re-lexes from every offset where {@link LookAhead}
 * reports state 0 (YYINITIAL - {@link LookAhead} is not a {@code RestartableLexer}, so those are
 * the only offsets it restarts from) and asserts the remaining tokens match a full lex from the
 * start. Only this outer lexer is covered; {@link org.elixir_lang.heex.html.HeexHTMLLexerTest}
 * covers the inner HTML lexer's offsets.
 *
 * <p>{@link LexerTestCase#checkCorrectRestartUsingPosition} is stronger and now also runs: it captures a
 * {@code LexerPosition} at every token and asserts the {@code getCurrentPosition()}/{@code restore()}
 * round-trip from each, so it reaches offsets state-based restart never does. Both run via
 * {@link #checkRestarts}.
 *
 * <p>{@code doTest(text, expected)} is deliberately not used - on platform 262 it silently
 * grows an implicit {@code checkCorrectRestart} call, so relying on it would make this class's
 * effective coverage differ across the CI legs in .github/ci-versions.json. Calling the checks
 * explicitly keeps behaviour identical on every leg.
 */
public class RestartabilityTest extends LexerTestCase {
    public void testNestedBraces() {
        checkRestarts("before {%{a: 1, b: [2, 3]}} after");
    }

    public void testMidScript() {
        checkRestarts("<script>\n  var x = 1;\n</script>");
    }

    public void testMidTag() {
        checkRestarts("<div class=\"a\"><%= @x %></div>");
    }

    public void testTagSpanningMultipleTags() {
        checkRestarts("<%= if @ok do %><p>yes</p><% else %><p>no</p><% end %>");
    }

    public void testComment() {
        checkRestarts("before <%# a comment %> after");
    }

    public void testLongComment() {
        checkRestarts("before <%!-- a %> comment --%> after");
    }

    public void testEscapedOpening() {
        checkRestarts("before <%% literal %> after");
    }

    public void testBraceAttributeOnScript() {
        checkRestarts("<script defer src={~p\"/assets/js/app.js\"}></script>");
    }

    public void testBraceAttributeOnStyle() {
        checkRestarts("<style nonce={@csp_nonce}></style>");
    }

    public void testRootAttributeOnScript() {
        checkRestarts("<script {@rest}></script>");
    }

    public void testQuotedValueBrace() {
        checkRestarts("<div x-data=\"{ open: false }\" title='{a}'>x</div>");
    }

    public void testQuoteCloserInsideBraces() {
        checkRestarts("<script title=\"a>b\" src={@s}></script><script title=\"a/>b\">{x}</script>");
    }

    public void testSelfClosingScriptThenBrace() {
        checkRestarts("<script src={@s} /><p>{@x}</p>");
    }

    public void testScriptBodyThenEexTag() {
        checkRestarts("<script><%= a %>{x}</script><%= b %>");
    }

    public void testComponentTagNamesAreNotRawText() {
        checkRestarts("<Script>{@x}</Script><STYLE>{@x}</STYLE>");
    }

    public void testLessThanWithoutTagName() {
        checkRestarts("a < b {x}");
    }

    public void testEexTagInsideStartTag() {
        checkRestarts("<div <%= x %> class={@c}>{@y}</div>");
        checkRestarts("<div id=\"<%= @id %>\">{@y}</div>");
        checkRestarts("<div title=\"<%= \"a>b\" %>\" class={@c}>{@y}</div>");
    }

    public void testUnquotedValue() {
        checkRestarts("<input type=text value={@v}>{@y}");
        checkRestarts("<script src=x />{a}<script src=x/>{a}");
    }

    public void testUnbalancedBraces() {
        checkRestarts("{a} {%{b");
    }

    public void testBraceAttributeValueAndBody() {
        checkRestarts("<p class={@c}>{a}</p>");
    }

    public void testBracesNestedToTheCounterBound() {
        checkRestarts("{" + "{".repeat(7) + "x" + "}".repeat(7) + "}y");
    }

    public void testBracesNestedPastTheCounterBound() {
        checkRestarts("{" + "{".repeat(8) + "x" + "}".repeat(8) + "}y");
    }

    public void testHtmlCommentBrace() {
        checkRestarts("<!-- {x} -->{y}");
    }

    public void testEexTagInsideHtmlComment() {
        checkRestarts("<!-- <%= 1 %> {x} -->{y}");
    }

    public void testDoctypeBrace() {
        checkRestarts("<!DOCTYPE {x}>{y}");
    }

    public void testEexTagInsideDoctype() {
        checkRestarts("<!DOCTYPE <%= x %> {a}>{y}");
    }

    private void checkRestarts(String text) {
        checkCorrectRestart(text);
        checkCorrectRestartUsingPosition(text);
    }

    @Override
    protected @NotNull Lexer createLexer() {
        return new LookAhead();
    }

    @Override
    protected @NotNull String getDirPath() {
        return "testData/org/elixir_lang/heex/lexer";
    }

    @Override
    protected void runBare(@NotNull ThrowableRunnable<Throwable> testRunnable) throws Throwable {
        UnexpectedLogs.failOnUnexpectedLogs(() -> super.runBare(testRunnable));
    }
}
