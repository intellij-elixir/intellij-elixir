package org.elixir_lang.psi.impl

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.operation.Pipe

/**
 * An entry of a keyword list: its key's [name], the [key] as written, its [value], read through parentheses, and the
 * [element] it is written as, a keyword pair or a tuple.
 */
data class KeywordEntry(val name: String, val key: PsiElement, val value: PsiElement, val element: Quotable)

/** What its list writes for this entry: its [KeywordEntry.element] and any parentheses around it. */
@RequiresReadLock
fun KeywordEntry.writtenElement(): PsiElement =
    element.ancestorSequence()
        .firstOrNull { it.parent is ElixirList || it.parent is QuotableKeywordList }
        ?: element

/** The first of these entries named [name], the one `Keyword.get/2` reads. */
fun List<KeywordEntry>.entryNamed(name: String): KeywordEntry? = firstOrNull { it.name == name }

/** The value of the first of these entries named [name], as `Keyword.get/2` reads it. */
fun List<KeywordEntry>.valueOf(name: String): PsiElement? = entryNamed(name)?.value

/**
 * The entries of this list, read through parentheses, in order, as `Keyword.get/2` reads them: each keyword pair, and
 * each 2-tuple whose first element is a literal atom, its key that atom. `null` for an element that is neither, or whose
 * key isn't literal, and where this is no list.
 */
@RequiresReadLock
fun PsiElement.keywordEntries(): List<KeywordEntry?>? = keywordElements()?.map(::entryOf)

/**
 * The elements of this list, a keyword list's pairs among them, in order, whether or not each is an entry. `null`
 * where this is no list.
 */
@RequiresReadLock
fun PsiElement.keywordElements(): List<PsiElement>? =
    when (val list = stripAccessExpressionAndParentheses()) {
        is QuotableKeywordList -> list.quotableKeywordPairList()
        is ElixirList -> list.countedElements().map { it.stripAccessExpressionAndParentheses() }
        else -> null
    }

/**
 * What a list writes: its [elements] as Elixir counts them, what is left of a last `|` among them, and that `|`, its
 * [cons], whose right operand is the list's tail.
 */
data class WrittenList(val elements: List<PsiElement>, val cons: Pipe?)

/** What this list writes, its last `|` read through parentheses, as `[(a | b)]` is `[a | b]`. */
@RequiresReadLock
fun ElixirList.written(): WrittenList {
    val elements = countedElements()
    val cons = elements.lastOrNull()?.stripAccessExpressionAndParentheses() as? Pipe ?: return WrittenList(elements, null)

    return WrittenList(elements.dropLast(1) + (cons.leftOperand() ?: cons), cons)
}

/** The elements of this list, each read through parentheses; `null` where it has a tail, as what that adds isn't among them. */
@RequiresReadLock
fun ElixirList.completeElements(): List<PsiElement>? =
    written().takeIf { it.cons == null }?.elements?.map { it.stripAccessExpressionAndParentheses() }

/** The elements of this list as written, each pair of a keyword list one. */
private fun ElixirList.countedElements(): List<PsiElement> =
    children.flatMap { (it.stripAccessExpressionAndParentheses() as? QuotableKeywordList)?.quotableKeywordPairList() ?: listOf(it) }

/** The [keywordEntries] of this list that are entries, in order; empty where this is no list. */
@RequiresReadLock
fun PsiElement.keywordOptions(): List<KeywordEntry> = keywordElements()?.mapNotNull(::entryOf).orEmpty()

/**
 * This list's [keywordEntries] where every element is one. `null` where an element isn't an entry, as `Keyword.drop/2`
 * and `Keyword.merge/2` raise on such a list, and where this is no list.
 */
@RequiresReadLock
fun PsiElement.completeKeywordEntries(): List<KeywordEntry>? = keywordEntries()?.map { it ?: return null }

/** The elements of this tuple, each read through parentheses. */
@RequiresReadLock
fun ElixirTuple.elements(): List<PsiElement> = children.map { it.stripAccessExpressionAndParentheses() }

/**
 * The entry this element is, or is written inside, of the nearest list around it that has one, read as
 * [keywordOptions] reads it. For a walker that starts at an element and asks which option it is in. The walk stops
 * below [within].
 */
@RequiresReadLock
fun PsiElement.enclosingKeywordEntry(within: PsiElement): KeywordEntry? =
    ancestorSequence()
        .takeWhile { it !== within }
        .filter { it is ElixirList || it is QuotableKeywordList }
        .firstNotNullOfOrNull { list -> list.keywordOptions().firstOrNull { PsiTreeUtil.isAncestor(it.element, this, false) } }

@RequiresReadLock
private fun entryOf(element: PsiElement): KeywordEntry? =
    when (element) {
        is QuotableKeywordPair -> pairEntry(element)
        is ElixirTuple -> tupleEntry(element)
        else -> null
    }

@RequiresReadLock
private fun pairEntry(pair: QuotableKeywordPair): KeywordEntry? =
    pair.keywordAtom()?.let { name ->
        KeywordEntry(name, pair.keywordKey, pair.keywordValue.stripAccessExpressionAndParentheses(), pair)
    }

@RequiresReadLock
private fun tupleEntry(tuple: ElixirTuple): KeywordEntry? {
    val (key, value) = tuple.elements().takeIf { it.size == 2 } ?: return null

    return key.takeIf { it is ElixirAtom || it is ElixirAtomKeyword }?.let(AtomName::of)?.let { name -> KeywordEntry(name, key, value, tuple) }
}
