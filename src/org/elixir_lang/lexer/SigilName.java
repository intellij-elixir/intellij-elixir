package org.elixir_lang.lexer;

import com.intellij.psi.tree.IElementType;
import org.elixir_lang.psi.ElixirTypes;

/**
 * Created by kadie.enheduanna.inanna on 8/20/14.
 */
public class SigilName {
    public static IElementType elementType(String sigilName) {
        IElementType elementType;

        if (isInterpolating(sigilName)) {
            elementType = ElixirTypes.INTERPOLATING_SIGIL_NAME;
        } else {
            elementType = ElixirTypes.LITERAL_SIGIL_NAME;
        }

        return elementType;
    }

    public static boolean is(char character) {
        return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z');
    }

    public static boolean isInterpolating(String sigilName) {
        char first = sigilName.charAt(0);

        return (first >= 'a' && first <= 'z');
    }
}
