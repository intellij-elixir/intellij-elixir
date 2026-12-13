package org.elixir_lang.elixir_flex_lexer.sigil_modifiers.group;

import com.intellij.psi.tree.IElementType;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

/**
 * Created by kadie.enheduanna.inanna on 10/23/14.
 */
@RunWith(Parameterized.class)
public class ChevronsTest extends Test {
    /*
     * Constructors
     */

    public ChevronsTest(CharSequence charSequence, IElementType tokenType, int lexicalState) {
        super(charSequence, tokenType, lexicalState);
    }

    /*
     * Methods
     */

    @Override
    protected char promoter() {
        return '<';
    }

    @Override
    protected char terminator() {
        return '>';
    }
}
