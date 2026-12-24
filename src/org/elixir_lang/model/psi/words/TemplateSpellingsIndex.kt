package org.elixir_lang.model.psi.words

import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.indexing.ScalarIndexExtension
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.KeyDescriptor
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.injection.HtmlInjectionListener
import org.elixir_lang.injection.PsiLanguageInjectionHost
import org.elixir_lang.injection.templateFile
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.sdk.PARSED_AS_ELIXIR

/**
 * The atoms a file's template sigils (`~H`, `~E`, `~L`) spell where a literal word search for them finds nothing
 * ([Spellings.isFoundLiterally]), read from each template's text with no injection, at the host's language level. It
 * keys nothing while sigils are not injection hosts, and its version carries that setting, so a change of the setting
 * while the IDE was closed rebuilds it at the next start; [HtmlInjectionListener] rebuilds it at once.
 */
internal class TemplateSpellingsIndex : ScalarIndexExtension<String>() {
    override fun dependsOnFileContent() = true
    override fun getIndexer(): DataIndexer<String, Void, FileContent> = TemplateSpellings.INDEXER
    override fun getInputFilter() = DefaultFileTypeSpecificInputFilter(*PARSED_AS_ELIXIR)
    override fun getKeyDescriptor(): KeyDescriptor<String> = EnumeratorStringDescriptor.INSTANCE
    override fun getName() = TemplateSpellings.NAME
    override fun getVersion() = (VERSION * 1000 + AtomName.VERSION) * 2 + if (PsiLanguageInjectionHost.sigilsAreHosts()) 1 else 0

    companion object {
        /** Bumped when the rule for which atoms are keys, the grammar, or the level a template is parsed at, changes. */
        private const val VERSION = 4
    }
}

/** [TemplateSpellingsIndex]'s name and how it reads a file. */
internal object TemplateSpellings {
    val NAME = ID.create<String, Void>("elixir.template.spellings")

    val INDEXER = DataIndexer<String, Void, FileContent> { inputData ->
        if (inputData.project == null || !PsiLanguageInjectionHost.sigilsAreHosts()) return@DataIndexer emptyMap()

        val root = inputData.psiFile.viewProvider.getPsi(ElixirLanguage) ?: return@DataIndexer emptyMap()
        val keys = mutableMapOf<String, Void?>()

        for (sigil in templateSigils(root)) {
            templateFile(sigil, PsiLanguageInjectionHost.createLiteralTextEscaper(sigil))?.let { Spellings.keyUnfoundAtoms(it.elixir, keys) }
        }

        keys
    }
}
