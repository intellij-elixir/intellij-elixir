package org.elixir_lang.file;

import com.intellij.lang.Language;
import com.intellij.lang.html.HTMLLanguage;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.elixir_lang.heex.HeexLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class TemplateDataHighlighter {
    private TemplateDataHighlighter() {
    }

    /**
     * The file type lookup comes first because some languages, such as Markdown, register their highlighter only by
     * file type key, which the {@link Language} overload never reads.
     */
    public static @NotNull SyntaxHighlighter of(@NotNull Language language,
                                                @Nullable Project project,
                                                @Nullable VirtualFile virtualFile) {
        LanguageFileType fileType = language.getAssociatedFileType();
        SyntaxHighlighter highlighter =
                fileType == null ? null : SyntaxHighlighterFactory.getSyntaxHighlighter(fileType, project, virtualFile);

        return highlighter != null ?
                highlighter :
                SyntaxHighlighterFactory.getSyntaxHighlighter(language, project, virtualFile);
    }

    /**
     * Goes before every piece of a template's HTML, also where no value was written. It stands for a value, without
     * which the attribute after it is read as its value. A HEEx {@code {...}} is always the whole value, but after an
     * EEx tag the value can go on, as in {@code href=<%= @base %>/edit}.
     */
    public static @NotNull String separator(@NotNull Language dataLanguage, @NotNull Language templateLanguage) {
        if (!standsInForValues(dataLanguage)) {
            return "";
        }

        return templateLanguage == HeexLanguage.INSTANCE ? "x " : "x";
    }

    /** Whether something stands for a template's values in this data. Data other than HTML is read worse with it. */
    public static boolean standsInForValues(@NotNull Language dataLanguage) {
        return dataLanguage.isKindOf(HTMLLanguage.INSTANCE);
    }
}
