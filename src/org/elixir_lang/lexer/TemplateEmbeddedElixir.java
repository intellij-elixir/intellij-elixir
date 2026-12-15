package org.elixir_lang.lexer;

import com.intellij.lexer.Lexer;
import com.intellij.lexer.LexerBase;
import com.intellij.lexer.LexerPosition;
import com.intellij.openapi.project.Project;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.ElixirLexer;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;

/**
 * Lexes the Elixir embedded in an EEx or HEEx template: the template lexer's tokens, mapped to Elixir's template token
 * types, with the Elixir lexer's tokens inside each of the template lexer's {@code elixirTokenType} tokens.
 * <p>
 * Like {@link com.intellij.lexer.LookAheadLexer}, but uses 2 base lexers.  Since which base lexer is being used, we
 * can't use LookAheadLexer since it's {@code LookAheadLexer.LookAheadLexerPosition} only works for a
 * single lexer.
 */
public abstract class TemplateEmbeddedElixir extends LexerBase {
    @NotNull
    private final Lexer templateLexer;
    @NotNull
    private final Lexer elixirLexer;
    @NotNull
    private final IElementType elixirTokenType;
    @NotNull
    private final Map<IElementType, IElementType> elixirTokenTypeByTemplateTokenType;

    /**
     * @param templateLexer                      lexes the template, with {@code elixirTokenType} over embedded Elixir
     * @param elixirTokenType                    the template lexer's token type for embedded Elixir
     * @param elixirTokenTypeByTemplateTokenType the Elixir token type for each of the template lexer's other token
     *                                           types
     */
    protected TemplateEmbeddedElixir(@NotNull Lexer templateLexer,
                                     @NotNull Project project,
                                     @NotNull IElementType elixirTokenType,
                                     @NotNull Map<IElementType, IElementType> elixirTokenTypeByTemplateTokenType) {
        this.templateLexer = templateLexer;
        this.elixirLexer = new ElixirLexer(project);
        this.elixirTokenType = elixirTokenType;
        this.elixirTokenTypeByTemplateTokenType = elixirTokenTypeByTemplateTokenType;
    }

    @Contract(pure = true)
    @Nullable
    private <T> T forLanguage(@NotNull T forTemplate, @Nullable T forElixir) {
        T forLanguage;

        if (templateLexer.getTokenType() == elixirTokenType) {
            forLanguage = forElixir;
        } else {
            forLanguage = forTemplate;
        }

        return forLanguage;
    }

    @Contract(pure = true)
    @NotNull
    private Lexer lexer() {
        //noinspection ConstantConditions
        return forLanguage(templateLexer, elixirLexer);
    }

    public void advance() {
        if (templateLexer.getTokenType() == elixirTokenType) {
            elixirLexer.advance();

            if (elixirLexer.getTokenType() == null) {
                templateLexer.advance();
            }
        } else {
            templateLexer.advance();

            if (templateLexer.getTokenType() == elixirTokenType) {
                // start automatically does equivalent of `advance` since `elixirLexer` is also a look-ahead lexer
                elixirLexer.start(getBufferSequence(), templateLexer.getTokenStart(), templateLexer.getTokenEnd());
            }
        }
    }

    @NotNull
    public CharSequence getBufferSequence() {
        // elixirLexer only has a subsequence that is `templateLexer`'s
        return templateLexer.getBufferSequence();
    }

    public int getBufferEnd() {
        // since {@link #getBufferSequence} uses `templateLexer`, so does this.
        return templateLexer.getBufferEnd();
    }

    private int lexerLanguageFlag() {
        //noinspection ConstantConditions
        return forLanguage(0, 1);
    }

    public int getState() {
        return lexer().getState() | (lexerLanguageFlag() << 16);
    }

    public int getTokenEnd() {
        return lexer().getTokenEnd();
    }

    public int getTokenStart() {
        return lexer().getTokenStart();
    }

    @NotNull
    public LexerPosition getCurrentPosition() {
        return new Position(this);
    }

    public final void restore(@NotNull final LexerPosition position) {
        restore((Position) position);
    }

    private void restore(Position position) {
        templateLexer.restore(position.templatePosition);
        restoreElixirPosition(position.elixirPosition);
    }

    private void restoreElixirPosition(@Nullable LexerPosition elixirPosition) {
        if (elixirPosition != null) {
            elixirLexer.start(getBufferSequence(), templateLexer.getTokenStart(), templateLexer.getTokenEnd());
            elixirLexer.restore(elixirPosition);
        }
    }

    @Nullable
    public IElementType getTokenType() {
        IElementType tokenType = lexer().getTokenType();

        if (tokenType != null && tokenType.getLanguage() != ElixirLanguage.INSTANCE) {
            IElementType elixirTokenType = elixirTokenTypeByTemplateTokenType.get(tokenType);

            assert elixirTokenType != null :
                    tokenType.getLanguage().getDisplayName() + " TokenType " + tokenType + " is not mapped to an Elixir TokenType";

            tokenType = elixirTokenType;
        }

        return tokenType;
    }

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        templateLexer.start(buffer, startOffset, endOffset, initialState & 0xFFFF);

        elixirLexer.start(buffer, startOffset, endOffset);
    }

    protected static class Position implements LexerPosition {
        @NotNull
        private final LexerPosition templatePosition;
        @Nullable
        private final LexerPosition elixirPosition;

        Position(final TemplateEmbeddedElixir lexer) {
            this.templatePosition = lexer.templateLexer.getCurrentPosition();

            if (lexer.templateLexer.getTokenType() == lexer.elixirTokenType) {
                this.elixirPosition = lexer.elixirLexer.getCurrentPosition();
            } else {
                this.elixirPosition = null;
            }
        }

        @Contract(pure = true)
        @NotNull
        private LexerPosition position() {
            return Objects.requireNonNullElse(elixirPosition, templatePosition);
        }

        public int getOffset() {
            return position().getOffset();
        }

        public int getState() {
            return position().getState();
        }
    }
}
