package org.elixir_lang.file;

import com.intellij.lang.Language;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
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
}
