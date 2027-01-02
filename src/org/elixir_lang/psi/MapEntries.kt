package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.annotator.nextCodeLeaf
import org.elixir_lang.psi.impl.keywordAtom
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Match

/**
 * What the braces of a map or struct hold. Text that is no entry, such as a key still without its value, is one of
 * their [errors] and parts the entries around it into [runs].
 */
class MapEntries @RequiresReadLock constructor(private val mapArguments: ElixirMapArguments) {
    private val children: Array<PsiElement> = mapArguments.children

    val errors: List<PsiErrorElement> = children.filterIsInstance<PsiErrorElement>()

    /** Whether they update a map. An error can leave the `|` outside of every run. */
    val isUpdate: Boolean = updatePipe(code(mapArguments)) != null

    /** Each [ElixirMapUpdateArguments] or [ElixirMapConstructionArguments], in order. */
    val runs: List<PsiElement> = children.filter(::isRun)

    /**
     * Each association, keyword list and other expression, in order, whether or not it is in a run. A name alone is
     * left out beside an error, where it is a key, or the map to update, whose rest is still to be typed.
     */
    val values: List<PsiElement>
        get() = children
            .filter { it !is PsiErrorElement }
            .flatMap { if (isRun(it)) entries(it) else listOf(it) }
            .filterNot { errors.isNotEmpty() && isName(it) }

    /** Whether [entry], one of [values], is a key whose value is still to be typed: a `=>` is the code after it. */
    fun isKeyAlone(entry: PsiElement): Boolean =
        entry !is ElixirContainerAssociationOperation && entry !is ElixirKeywords &&
            nextCodeLeaf(entry).elementType == ElixirTypes.ASSOCIATION_OPERATOR

    /** Each key given a value, in order. */
    internal val pairs: List<MapPair>
        get() = values.flatMap { entry ->
            when (entry) {
                is ElixirContainerAssociationOperation -> {
                    // `associationInfixOperator` is a private rule, so `=>` is a leaf and the operands are what is left
                    val children = entry.children
                    val key = children.first().stripAccessExpressionAndParentheses()

                    listOf(MapPair(entryKey(key), children.last(), entry, key))
                }
                is ElixirKeywords -> entry.keywordPairList.map { MapPair(entryKey(it), it.keywordValue, it, it.keywordKey) }
                else -> emptyList()
            }
        }

    /**
     * Whether [element], in the braces, is read there: an update is a value, the key of a `=>` is read even in a pattern,
     * and beside an error a name alone is not one of [values].
     */
    fun reads(element: PsiElement): Boolean =
        isUpdate || isInKey(element) || errors.isNotEmpty() && values.none { PsiTreeUtil.isAncestor(it, element, false) }

    /** Whether [element] is in the key of a `=>`, its value written or not, and not in a match there, which declares. */
    private fun isInKey(element: PsiElement): Boolean {
        val path = generateSequence(element) { it.parent }.takeWhile { it !== mapArguments }.toList()
        val entry = path.indexOfLast { !isRun(it) && it !is ElixirAssociations && it !is ElixirAssociationsBase }
        val pair = path.indexOfLast { it is ElixirContainerAssociationOperation }
        val key = when {
            entry >= 0 && isKeyAlone(path[entry]) -> entry
            pair > 0 && path[pair - 1] === path[pair].firstChild -> pair - 1
            else -> return false
        }

        return path.subList(0, key + 1).none { it is Match }
    }

    private fun isRun(element: PsiElement): Boolean =
        element is ElixirMapUpdateArguments || element is ElixirMapConstructionArguments

    private fun entries(run: PsiElement): List<PsiElement> =
        run.children.flatMap { child ->
            when (child) {
                is ElixirAssociations -> child.associationsBase.children.toList()
                is ElixirAssociationsBase -> child.children.toList()
                else -> listOf(child)
            }
        }

    private fun isName(element: PsiElement): Boolean =
        element.stripAccessExpressionAndParentheses().let { it is ElixirVariable || it is UnqualifiedNoArgumentsCall<*> }

    /** What is written in [element] outside of the entries' keys and values, which are each whole. */
    private fun code(element: PsiElement): Sequence<PsiElement> =
        generateSequence(element.firstChild) { it.nextSibling }.flatMap { if (holdsEntries(it)) code(it) else sequenceOf(it) }

    private fun holdsEntries(element: PsiElement): Boolean =
        isRun(element) || element is ElixirPipeInfixOperator || element is ElixirAssociations ||
            element is ElixirAssociationsBase || element is ElixirContainerAssociationOperation ||
            element is ElixirKeywords || element is ElixirKeywordPair
}

/** [key], `null` when it can't be read, is [keyElement], given [value] in [written], a keyword pair or an association. */
internal data class MapPair(val key: EntryKey?, val value: PsiElement, val written: PsiElement, val keyElement: PsiElement)

/** A pair's key: the atom it is, or the code of any other. */
internal sealed interface EntryKey {
    data class Atom(val name: String) : EntryKey

    data class Term(val text: String) : EntryKey
}

/** A keyword key, or `null` when it quotes to no atom, as `"#{x}":` does. */
@RequiresReadLock
internal fun entryKey(keywordPair: QuotableKeywordPair): EntryKey? = keywordPair.keywordAtom()?.let(EntryKey::Atom)

/**
 * An association's key [element], out of its parentheses, or `null` when it cannot be read. `:a` and `:"a"` are the atom
 * `a:` is; `"a" =>` is a binary and distinct.
 */
private fun entryKey(element: PsiElement): EntryKey? =
    when (element) {
        is ElixirAtom, is ElixirAtomKeyword -> quotedAtomValue(element)?.let(EntryKey::Atom)
        else -> EntryKey.Term(element.text)
    }

/** The `|` that makes a map's or struct's braces an update, in the [code] written in them: no `,`, key or `=>` is before it. */
internal fun updatePipe(code: Sequence<PsiElement>): PsiElement? =
    code.firstOrNull { it.elementType in UPDATE_OR_PAIR }?.takeIf { it.elementType == ElixirTypes.PIPE_OPERATOR }

private val UPDATE_OR_PAIR = TokenSet.create(
    ElixirTypes.PIPE_OPERATOR,
    ElixirTypes.COMMA,
    ElixirTypes.KEYWORD_PAIR_COLON,
    ElixirTypes.ASSOCIATION_OPERATOR
)
