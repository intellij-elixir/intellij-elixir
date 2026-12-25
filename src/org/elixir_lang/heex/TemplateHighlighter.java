package org.elixir_lang.heex;

import com.intellij.lang.html.HTMLLanguage;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.ex.util.LayerDescriptor;
import com.intellij.openapi.editor.ex.util.LayeredLexerEditorHighlighter;
import com.intellij.openapi.fileTypes.PlainTextLanguage;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.file.TemplateDataHighlighter;
import org.elixir_lang.heex.file.ViewProvider;
import org.elixir_lang.heex.html.HeexHTMLFileHighlighter;
import org.elixir_lang.heex.psi.Types;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

// See https://github.com/JetBrains/intellij-plugins/blob/500f42337a87f463e0340f43e2411266fcfa9c5f/handlebars/src/com/dmarcotte/handlebars/HbTemplateHighlighter.java
public class TemplateHighlighter extends LayeredLexerEditorHighlighter {
    public TemplateHighlighter(@Nullable Project project,
                               @Nullable VirtualFile virtualFile,
                               @NotNull EditorColorsScheme editorColorsScheme) {
        // create main highlighter
        super(new Highlighter(), editorColorsScheme);

        // highlighter for outer lang
        com.intellij.lang.Language dataLanguage = project == null || virtualFile == null ?
                PlainTextLanguage.INSTANCE :
                ViewProvider.templateDataLanguage(project, virtualFile);

        SyntaxHighlighter dataHighlighter;
        if (dataLanguage == HTMLLanguage.INSTANCE) {
            dataHighlighter = new HeexHTMLFileHighlighter();
        } else {
            dataHighlighter = TemplateDataHighlighter.of(dataLanguage, project, virtualFile);
        }
        String separator = TemplateDataHighlighter.separator(dataLanguage, HeexLanguage.INSTANCE);
        registerLayer(Types.DATA, new LayerDescriptor(dataHighlighter, separator));

        SyntaxHighlighter elixirHighligher =
                SyntaxHighlighterFactory.getSyntaxHighlighter(ElixirLanguage.INSTANCE, project, virtualFile);
        registerLayer(Types.ELIXIR, new LayerDescriptor(elixirHighligher, ""));
    }

    @Override
    protected boolean updateLayers() {
        return true;
    }
}
