package org.elixir_lang.elixir_flex_lexer.group.quote;

import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirFlexLexer;
import org.elixir_lang.psi.ElixirTypes;
import org.jetbrains.annotations.NotNull;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;
import java.util.Collection;

/**
 * Created by kadie.enheduanna.inanna on 9/2/14.
 */
@RunWith(Parameterized.class)
public class DoubleQuotesTest extends Test {
    /*
     * Constants
     */

    public static final IElementType FRAGMENT_TYPE = ElixirTypes.FRAGMENT;

    /*
     * Constructors
     */


    public DoubleQuotesTest(CharSequence charSequence, IElementType tokenType, int lexicalState) {
        super(charSequence, tokenType, lexicalState);
    }

    /*
     * Methods
     */

    @Parameterized.Parameters(
            name = "\"{0}\" parses as {1} token and advances to state {2}"
    )
    public static Collection<Object[]> generateData() {
       return Test.generateData(
               FRAGMENT_TYPE,
               Arrays.asList(
                       new Object[][] {
                               { "'", FRAGMENT_TYPE, LEXICAL_STATE },
                               { "\"", ElixirTypes.LINE_TERMINATOR, ElixirFlexLexer.ADDITION_OR_KEYWORD_PAIR_OR_SUBTRACTION_OR_WHITE_SPACE_MAYBE }
                       }
               )
       );
    }

    @Override
    protected void start(@NotNull CharSequence charSequence) {
        // start of double quotes to trigger GROUP state with terminator being doubleQuotes
        CharSequence fullCharSequence = "\"" + charSequence;
        super.start(fullCharSequence);
    }
}
