package org.elixir_lang.heex.lexer;

import com.intellij.lexer.FlexAdapter;
import org.elixir_lang.heex.lexer.Flex;


public class Adapter extends FlexAdapter {
    public Adapter() {
        super(new Flex(null));
    }
}
