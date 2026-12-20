package org.elixir_lang.heex.lexer;

import com.intellij.lexer.FlexAdapter;
import com.intellij.lexer.FlexLexer;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;

public class Adapter extends FlexAdapter {
    public Adapter() {
        super(new PackedState(new Flex(null)));
    }

    /**
     * Reports {@link Flex#packedState()}, and starts from it, where {@link FlexAdapter} would use the
     * lexical state alone. The editor restarts the lexer from a token's reported state, so whatever the
     * lexer reads after the token has to be in that state.
     */
    private static final class PackedState implements FlexLexer {
        private final Flex flex;

        private PackedState(@NotNull Flex flex) {
            this.flex = flex;
        }

        @Override
        public void yybegin(int state) {
            flex.yybegin(state);
        }

        @Override
        public int yystate() {
            return flex.packedState();
        }

        @Override
        public int getTokenStart() {
            return flex.getTokenStart();
        }

        @Override
        public int getTokenEnd() {
            return flex.getTokenEnd();
        }

        @Override
        public IElementType advance() throws IOException {
            return flex.advance();
        }

        @Override
        public void reset(CharSequence buffer, int start, int end, int initialState) {
            flex.resumeAt(buffer, start, end, initialState);
        }
    }
}
