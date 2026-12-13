package org.elixir_lang.elixir_flex_lexer.named_sigil;

import com.intellij.psi.tree.IElementType;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Collection;

/**
 * Created by kadie.enheduanna.inanna on 9/4/14.
 */
@RunWith(Parameterized.class)
public class RegexTest extends Test {
    @Override
    public char name() {
        return 'r';
    }

   /*
    * Constructors
    */

    public RegexTest(CharSequence charSequence, IElementType tokenType, int lexicalState) {
        super(charSequence, tokenType, lexicalState);
    }

  /*
   * Methods
   */

    @Parameterized.Parameters(
            name = "\"{0}\" parses as {1} token and advances to state {2}"
    )
    public static Collection<Object[]> generateData() {
        return Test.generateData();
    }
}
