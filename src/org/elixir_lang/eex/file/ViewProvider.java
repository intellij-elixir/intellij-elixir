package org.elixir_lang.eex.file;

import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider;
import com.intellij.psi.PsiManager;
import com.intellij.psi.templateLanguages.TemplateDataLanguageMappings;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.eex.Language;
import org.elixir_lang.eex.element_type.EmbeddedElixir;
import org.elixir_lang.eex.element_type.TemplateData;
import org.elixir_lang.file.TemplateViewProvider;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.elixir_lang.eex.file.Type.onlyTemplateDataFileType;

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

        if (templateDataLanguage == null) {
            templateDataLanguage = onlyTemplateDataFileType(virtualFile)
                    .filter(LanguageFileType.class::isInstance)
                    .map(LanguageFileType.class::cast)
                    .map(LanguageFileType::getLanguage)
                    .orElse(null);
        }

        if (templateDataLanguage == null) {
            templateDataLanguage = Language.defaultTemplateLanguageFileType().getLanguage();
        }

        return substitutedTemplateDataLanguage(templateDataLanguage, virtualFile, project);
    }

    @NotNull
    @Override
    protected IElementType elementType(@NotNull com.intellij.lang.Language language) {
        return ELEMENT_TYPE_BY_LANGUAGE_ID.computeIfAbsent(
                language.getID(),
                languageID -> {
                    IElementType elementType;

                    if (language == ElixirLanguage.INSTANCE) {
                        elementType = new EmbeddedElixir();
                    } else {
                        elementType = new TemplateData(language);
                    }

                    return elementType;
                }
        );
    }

    @Override
    protected @NotNull MultiplePsiFilesPerDocumentFileViewProvider cloneInner(@NotNull VirtualFile fileCopy) {
        return new ViewProvider(getManager(), fileCopy, false, baseLanguage, templateDataLanguage);
    }
}
