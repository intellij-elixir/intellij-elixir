package org.elixir_lang.file;

import com.intellij.lang.Language;
import com.intellij.lang.LanguageParserDefinitions;
import com.intellij.lang.ParserDefinition;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.LanguageSubstitutors;
import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.source.PsiFileImpl;
import com.intellij.psi.templateLanguages.ConfigurableTemplateLanguageFileViewProvider;
import com.intellij.psi.templateLanguages.TemplateDataLanguageMappings;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The view provider of an EEx or HEEx template: the template language, its template data language and Elixir.
 */
// See https://github.com/JetBrains/intellij-plugins/blob/500f42337a87f463e0340f43e2411266fcfa9c5f/handlebars/src/com/dmarcotte/handlebars/file/HbFileViewProvider.java
public abstract class TemplateViewProvider extends MultiplePsiFilesPerDocumentFileViewProvider
        implements ConfigurableTemplateLanguageFileViewProvider {
    @NotNull
    protected final Language baseLanguage;
    @NotNull
    protected final Language templateDataLanguage;

    protected TemplateViewProvider(@NotNull PsiManager manager,
                                   @NotNull VirtualFile file,
                                   boolean physical,
                                   @NotNull Language baseLanguage,
                                   @NotNull Language templateDataLanguage) {
        super(manager, file, physical);
        this.baseLanguage = baseLanguage;
        this.templateDataLanguage = templateDataLanguage;
    }

    /**
     * The language a file's template data language mapping or default resolves to, substituted only when the
     * substitute is templateable.
     */
    @NotNull
    protected static Language substitutedTemplateDataLanguage(@NotNull Language templateDataLanguage,
                                                               @NotNull VirtualFile virtualFile,
                                                               @NotNull Project project) {
        Language substituteLang =
                LanguageSubstitutors.getInstance().substituteLanguage(templateDataLanguage, virtualFile, project);

        if (TemplateDataLanguageMappings.getTemplateableLanguages().contains(substituteLang)) {
            return substituteLang;
        }

        return templateDataLanguage;
    }

    /**
     * The content element type of the root in {@code language}, which is not the base language.
     */
    @NotNull
    protected abstract IElementType elementType(@NotNull Language language);

    @Nullable
    @Override
    protected PsiFile createFile(@NotNull Language language) {
        ParserDefinition parserDefinition = getDefinition(language);
        PsiFileImpl psiFileImpl;

        if (parserDefinition == null) {
            psiFileImpl = null;
        } else if (language.isKindOf(getBaseLanguage())) {
            psiFileImpl = (PsiFileImpl) parserDefinition.createFile(this);
        } else {
            psiFileImpl = (PsiFileImpl) parserDefinition.createFile(this);
            psiFileImpl.setContentElementType(elementType(language));
        }

        return psiFileImpl;
    }

    // @ApiStatus.Experimental on TemplateLanguageFileViewProvider. Called by the platform's
    // InjectionRegistrarImpl (via MultipleRootsInjectedFileViewProvider.Template) for injected
    // fragments such as a ~L or ~H sigil, which never calls createFile - without this override the
    // injected data and Elixir roots parse raw text with no outer-element stripping and no
    // chameleon.
    @SuppressWarnings("UnstableApiUsage")
    @Nullable
    @Override
    public IElementType getContentElementType(@NotNull Language language) {
        return language.isKindOf(getBaseLanguage()) ? null : elementType(language);
    }

    @Nullable
    private ParserDefinition getDefinition(@NotNull Language language) {
        Language baseLanguage = getBaseLanguage();

        if (language.isKindOf(baseLanguage)) {
            language = baseLanguage;
        }

        return LanguageParserDefinitions.INSTANCE.forLanguage(language);
    }

    @NotNull
    @Override
    public Language getBaseLanguage() {
        return baseLanguage;
    }

    @NotNull
    @Override
    public Set<Language> getLanguages() {
        // LinkedHashSet, not Set.of: the template data language can be reconfigured to Elixir via
        // Settings (Template Data Language), which would otherwise duplicate ElixirLanguage.INSTANCE
        // and make Set.of throw IllegalArgumentException on every parse of the file.
        return new LinkedHashSet<>(Arrays.asList(getTemplateDataLanguage(), getBaseLanguage(), ElixirLanguage.INSTANCE));
    }

    @NotNull
    @Override
    public Language getTemplateDataLanguage() {
        return templateDataLanguage;
    }

    @Override
    public boolean supportsIncrementalReparse(@NotNull Language rootLanguage) {
        return false;
    }
}
