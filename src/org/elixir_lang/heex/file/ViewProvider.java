package org.elixir_lang.heex.file;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider;
import com.intellij.psi.PsiManager;
import com.intellij.psi.templateLanguages.TemplateDataLanguageMappings;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.file.TemplateViewProvider;
import org.elixir_lang.heex.HeexLanguage;
import org.elixir_lang.heex.element_type.HTMLEmbeddedElixir;
import org.elixir_lang.heex.file.psi.TemplateData;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class ViewProvider extends TemplateViewProvider {
    private static final ConcurrentMap<String, IElementType> ELEMENT_TYPE_BY_LANGUAGE_ID = new ConcurrentHashMap<>();

    public ViewProvider(@NotNull PsiManager manager,
                        @NotNull VirtualFile file,
                        boolean physical,
                        @NotNull com.intellij.lang.Language baseLanguage,
                        @NotNull com.intellij.lang.Language templateLanguage) {
        super(manager, file, physical, baseLanguage, templateLanguage);
    }

    public ViewProvider(@NotNull PsiManager psiManager,
                        @NotNull VirtualFile virtualFile,
                        boolean physical,
                        @NotNull com.intellij.lang.Language baseLanguage) {
        this(psiManager, virtualFile, physical, baseLanguage, templateDataLanguage(psiManager.getProject(), virtualFile));
    }

    /**
     * The language of {@code virtualFile}'s template data, which both its PSI and its highlighting use.
     */
    @NotNull
    public static com.intellij.lang.Language templateDataLanguage(@NotNull Project project,
                                                                  @NotNull VirtualFile virtualFile) {
        com.intellij.lang.Language templateDataLanguage =
                TemplateDataLanguageMappings.getInstance(project).getMapping(virtualFile);

        // HEEx's data language is HTML by definition (Phoenix.LiveView.HTMLEngine).
        if (templateDataLanguage == null) {
            templateDataLanguage = HeexLanguage.defaultTemplateLanguageFileType().getLanguage();
        }

        return substitutedTemplateDataLanguage(templateDataLanguage, virtualFile, project);
    }

    @NotNull
    @Override
    protected IElementType elementType(@NotNull com.intellij.lang.Language language) {
        return ELEMENT_TYPE_BY_LANGUAGE_ID.computeIfAbsent(
                language.getID(),
                languageID -> {
                    if (language == ElixirLanguage.INSTANCE) {
                        return new HTMLEmbeddedElixir();
                    } else {
                        return new TemplateData(language);
                    }
                }
        );
    }

    @Override
    protected @NotNull MultiplePsiFilesPerDocumentFileViewProvider cloneInner(@NotNull VirtualFile fileCopy) {
        return new ViewProvider(getManager(), fileCopy, false, baseLanguage, templateDataLanguage);
    }
}
