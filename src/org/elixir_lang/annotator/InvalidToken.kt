package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck.Problem
import org.elixir_lang.parser.isWordCharacter
import org.elixir_lang.parser.isWordCharacterOfAnyRelease
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.isNumber
import org.elixir_lang.psi.rejectedNumber
import org.elixir_lang.psi.rejectedWordAt
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver

/**
 * Reports, as errors, the words and numbers that Elixir's tokenizer rejects.
 */
internal class InvalidToken : Annotator, DumbAware {
    /**
     * An annotation's range must lie inside the element being annotated, and a rejected word such as `foo@bar` is
     * several sibling elements, so each problem is reported from the smallest element holding all of it.
     */
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val problems = mutableListOf<Problem>()
        val firstChild = element.firstChild

        if (firstChild == null) {
            if (element.node.elementType in WORDS) {
                word(element, languageLevelOf(element))?.let(problems::add)
            }
        } else {
            // The level is the file's, so one serves every child.
            val languageLevel = languageLevelOf(element)
            if (isNumber(element)) rejectedNumber(element, languageLevel())?.let(problems::add)
            val file = element.containingFile

            for (child in generateSequence(firstChild, PsiElement::getNextSibling)) {
                // A bad character belongs to no language, so annotators never see it: its parent reports a problem
                // inside it, and the word or number holding the rest of a longer one reports that.
                badCharacterProblem(child, languageLevel)?.takeIf { insideABadCharacter(file, it) }?.let(problems::add)
                if (child.nextSibling != null) acrossBoundary(child, file, languageLevel)?.let(problems::add)
            }
        }

        val inside = problems.filter { element.textRange.contains(it.range) }
        if (inside.isEmpty() || Injection.of(element) == Injection.UNCOMPILED) return

        for ((range, message, tooltip) in inside) {
            holder.error(range, message, tooltip)
        }
    }

    /** A problem that starts inside [child] and runs past its end, into a later sibling. */
    private fun acrossBoundary(
        child: PsiElement,
        file: PsiFile,
        languageLevel: () -> ElixirLanguageLevel,
    ): Problem? {
        val text = file.viewProvider.contents
        val childRange = child.textRange
        val boundary = childRange.endOffset
        if (boundary >= text.length || text[boundary].isWhitespace()) return null

        val wordStart = wordStartBefore(text, boundary, languageLevel)
        val word = if (wordStart in childRange.startOffset until boundary) {
            child.findElementAt(wordStart - childRange.startOffset)
                ?.takeIf { it.textRange.startOffset == wordStart }
                ?.let { leaf ->
                    if (leaf.node.elementType in WORDS) {
                        word(leaf, languageLevel)
                    } else {
                        badCharacterProblem(leaf, languageLevel)
                    }
                }
        } else {
            null
        }
        val problem = word
            ?: numberEndingWith(PsiTreeUtil.getDeepestLast(child), child)?.let { rejectedNumber(it, languageLevel()) }

        return problem?.takeIf {
            it.range.startOffset >= childRange.startOffset &&
                it.range.endOffset > boundary &&
                !insideABadCharacter(file, it)
        }
    }

    /** Whether [problem] lies inside one bad character, whose parent reports it. */
    private fun insideABadCharacter(file: PsiFile, problem: Problem): Boolean =
        file.findElementAt(problem.range.startOffset)
            ?.let { it.node.elementType == TokenType.BAD_CHARACTER && it.textRange.contains(problem.range) } == true

    private fun word(leaf: PsiElement, languageLevel: () -> ElixirLanguageLevel): Problem? {
        val text = leaf.containingFile.viewProvider.contents
        val start = leaf.textRange.startOffset
        if (continuesWord(text, start)) return null

        return rejectedWordAt(text, start, languageLevel)
    }
}

/** The outermost number that ends where [leaf] does, up to [top]. */
private fun numberEndingWith(leaf: PsiElement?, top: PsiElement?): PsiElement? {
    val end = leaf?.textRange?.endOffset
    var element = leaf
    var number: PsiElement? = null

    while (element != null && element !is PsiFile && element.textRange.endOffset == end) {
        if (isNumber(element)) number = element
        if (element == top) break
        element = element.parent
    }

    return number
}

private val WORDS = TokenSet.create(
    ElixirTypes.IDENTIFIER_TOKEN,
    ElixirTypes.ALIAS_TOKEN,
    ElixirTypes.AFTER,
    ElixirTypes.AND_WORD_OPERATOR,
    ElixirTypes.CATCH,
    ElixirTypes.DO,
    ElixirTypes.ELSE,
    ElixirTypes.END,
    ElixirTypes.FALSE,
    ElixirTypes.FN,
    ElixirTypes.IN_OPERATOR,
    ElixirTypes.NIL,
    ElixirTypes.NOT_OPERATOR,
    ElixirTypes.OR_WORD_OPERATOR,
    ElixirTypes.RESCUE,
    ElixirTypes.TRUE,
    ElixirTypes.WHEN_OPERATOR,
)

private fun wordStartBefore(text: CharSequence, end: Int, languageLevel: () -> ElixirLanguageLevel): Int {
    val last = if (end > 0 && (text[end - 1] == '?' || text[end - 1] == '!')) end - 1 else end

    return wordStart(text, last) { isWordCharacter(it, languageLevel) }
}

/**
 * Where the word that the lexer split at [start] begins. The lexer splits `foo@bar` into `foo`, `@` and `bar`, and
 * starts no word at a letter that starts only an atom, as `É` in `Éx`. The lexer reads every release's classes, so this
 * does too.
 */
internal fun splitWordStart(text: CharSequence, start: Int): Int = wordStart(text, start, ::isWordCharacterOfAnyRelease)

/** Where the word of [isWordCharacter]s and `@`s that ends at [end] begins. */
private inline fun wordStart(text: CharSequence, end: Int, isWordCharacter: (Int) -> Boolean): Int {
    var start = end

    while (start > 0) {
        val codePoint = Character.codePointBefore(text, start)
        if (codePoint != '@'.code && !isWordCharacter(codePoint)) break
        start -= Character.charCount(codePoint)
    }

    // A module attribute's `@` precedes the word rather than belonging to it.
    while (start < end && text[start] == '@') start++

    return start
}

/** Whether [start] is inside a word the lexer split, as `bar` is in `foo@bar`. */
private fun continuesWord(text: CharSequence, start: Int): Boolean = splitWordStart(text, start) < start

/**
 * The problem a bad character belongs to, at which [RejectedLetterErrorFilter] hides the parser's own error: that of
 * the number, word or atom's name it ends, or that of the word it starts.
 */
internal fun badCharacterProblem(
    badCharacter: PsiElement,
    languageLevel: () -> ElixirLanguageLevel = languageLevelOf(badCharacter),
): Problem? {
    if (badCharacter.node.elementType != TokenType.BAD_CHARACTER) return null
    val text = badCharacter.containingFile.viewProvider.contents
    val start = badCharacter.textRange.startOffset
    // The parser's empty error elements sit between a word and a bad character after it.
    val before = PsiTreeUtil.prevLeaf(badCharacter, true)
    val problem = numberEndingWith(PsiTreeUtil.prevLeaf(badCharacter), null)
        ?.let { rejectedNumber(it, languageLevel()) }
        ?: before?.takeIf { it.node.elementType == ElixirTypes.ATOM_FRAGMENT }?.let { atomNameProblem(it, languageLevel) }
        ?: when {
            continuesWord(text, start) ->
                if (wordEndingWith(before)) {
                    rejectedWordAt(text, wordStartBefore(text, start, languageLevel), languageLevel)
                } else {
                    null
                }
            // A non-ASCII uppercase letter outside an atom or keyword key is a bad character that may start a word.
            startsOnlyAnAtom(Character.codePointAt(text, start)) -> rejectedWordAt(text, start, languageLevel)
            else -> null
        }

    return problem?.takeIf { it.range.contains(badCharacter.textRange) }
}

/**
 * Whether the lexer ended a word at [leaf], through the `@`s it splits off one; a sigil's name or a heredoc's text is
 * none.
 */
private fun wordEndingWith(leaf: PsiElement?): Boolean =
    leavesBackFrom(leaf).firstOrNull { !it.textMatches("@") }?.node?.elementType in WORDS

/** [element]'s language level, resolved at most once, and only if asked for. */
internal fun languageLevelOf(element: PsiElement): () -> ElixirLanguageLevel {
    val languageLevel by lazy(LazyThreadSafetyMode.NONE) { ElixirLanguageLevelResolver.languageLevelFor(element) }

    return { languageLevel }
}

