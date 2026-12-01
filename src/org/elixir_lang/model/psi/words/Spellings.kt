package org.elixir_lang.model.psi.words

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.lowering.AtomName

/** What [SpellingsIndex] keys a file by, and the rule that says which atoms it keys. */
internal object Spellings {
    val NAME = ID.create<String, Void>("elixir.spellings")

    val INDEXER = DataIndexer<String, Void, FileContent> { inputData ->
        val keys = mutableMapOf<String, Void?>()

        if (inputData.project != null) {
            inputData.psiFile.viewProvider.getPsi(ElixirLanguage)?.let { root ->
                keyUnfoundAtoms(root, keys)

                if (templateSigils(root).isNotEmpty()) keys[SpellingsIndex.SIGIL_MARKER] = null
            }
        }

        keys
    }

    /** Keys each atom [root] spells that a literal word search over files does not find ([isFoundLiterally]). */
    @RequiresReadLock
    fun keyUnfoundAtoms(root: PsiElement, keys: MutableMap<String, Void?>) {
        atomOccurrences(root) { occurrence ->
            if (!isFoundLiterally(occurrence, global = true)) keys[occurrence.name] = null
        }
    }

    /**
     * Whether the platform's literal word search delivers [occurrence], [global] for a search over files or not for
     * one over a scope's elements: its file's text holds the atom wholly inside the element's range, and an
     * identifier-like atom is not run into a neighbouring identifier character other than `$`. A search over files
     * also needs the words index to hold each of the atom's words ([isIndexedAsWords]).
     */
    fun isFoundLiterally(occurrence: AtomName.Occurrence, global: Boolean): Boolean {
        val atom = occurrence.name

        return atom.isEmpty() ||
            (!global || isIndexedAsWords(atom)) &&
            spelledInside(atom, occurrence.element.containingFile.viewProvider.contents, occurrence.element.textRange)
    }

    /**
     * Whether the words scanner the Elixir file types use makes a word of each of [atom]'s words: none over 100
     * characters or holding `$`, each starting on a letter, a digit or a Java identifier start. An atom with no
     * words, as an operator's, is looked up whole.
     */
    private fun isIndexedAsWords(atom: String): Boolean =
        StringUtil.getWordsIn(atom).ifEmpty { listOf(atom.trim()) }.all(::isScannerWord)

    private fun isScannerWord(word: String): Boolean =
        word.isNotEmpty() && word.length <= MAX_WORD_LENGTH && '$' !in word && word.first().let {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || Character.isJavaIdentifierStart(it)
        }

    private fun spelledInside(atom: String, text: CharSequence, range: TextRange): Boolean {
        val runsIntoNeighbours = Character.isJavaIdentifierPart(atom.first()) && Character.isJavaIdentifierPart(atom.last())

        // Only the element's own range is searched; the text beyond it is read for the neighbours alone.
        return (range.startOffset..range.endOffset - atom.length).any { start ->
            text.startsWith(atom, start) &&
                (!runsIntoNeighbours || !(isIdentifierNeighbour(text, start - 1) || isIdentifierNeighbour(text, start + atom.length)))
        }
    }

    private fun isIdentifierNeighbour(text: CharSequence, index: Int): Boolean =
        index in text.indices && text[index] != '$' && Character.isJavaIdentifierPart(text[index])

    private const val MAX_WORD_LENGTH = 100
}
