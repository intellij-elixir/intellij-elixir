package org.elixir_lang.eex.element_type;

import com.intellij.lang.Language;
import com.intellij.lexer.Lexer;
import com.intellij.psi.templateLanguages.TemplateDataElementType;
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.OuterLanguageElementType;
import org.elixir_lang.eex.lexer.LookAhead;
import org.elixir_lang.eex.psi.Types;
import org.elixir_lang.file.TemplateDataHighlighter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import static org.elixir_lang.file.TemplateOutputKt.writesOutput;

public class TemplateData extends TemplateDataElementType {
    private static final IElementType OUTER_ELEMENT =
            new OuterLanguageElementType("EEx", org.elixir_lang.eex.Language.INSTANCE);

    private final Language templateFileLanguage;

    public TemplateData(@NotNull Language templateFileLanguage) {
        super(
                "EEX_TEMPLATE_DATA",
                org.elixir_lang.eex.Language.INSTANCE,
                Types.DATA,
                OUTER_ELEMENT
        );
        this.templateFileLanguage = templateFileLanguage;
    }

    @Override
    protected boolean isInsertionToken(@Nullable IElementType tokenType, @NotNull CharSequence tokenSequence) {
        // Outer tokens that touch are joined, and one that writes a value makes the whole run an insertion.
        return writesOutput(tokenType) && TemplateDataHighlighter.standsInForValues(templateFileLanguage);
    }

    @NotNull
    @Override
    protected Lexer createBaseLexer(@NotNull TemplateLanguageFileViewProvider templateLanguageFileViewProvider) {
        return new LookAhead();
    }

    @NotNull
    @Override
    protected Language getTemplateFileLanguage(TemplateLanguageFileViewProvider templateLanguageFileViewProvider) {
        return templateFileLanguage;
    }
}
