package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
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

            fun reportHere(badCharacter: PsiElement) {
                badCharacterProblem(badCharacter, languageLevel)
                    ?.takeIf { badCharacterHolding(file, it) == badCharacter }
                    ?.let(problems::add)
            }

            for (child in generateSequence(firstChild, PsiElement::getNextSibling)) {
                // A bad character belongs to no language, so annotators never see it: its parent reports a problem
                // inside it, and the word or number holding the rest of a longer one reports that. An error element
                // takes the language of the leaf after it, which before another bad character is none, so its parent
                // reports for the bad characters inside it too.
                if (child is PsiErrorElement && !child.language.isKindOf(ElixirLanguage)) {
                    for (badCharacter in generateSequence(child.firstChild, PsiElement::getNextSibling)) {
                        reportHere(badCharacter)
                    }
                } else {
                    reportHere(child)
                }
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

        val deepestLast = PsiTreeUtil.getDeepestLast(child)
        val last = if (deepestLast.textLength > 0) deepestLast else PsiTreeUtil.prevLeaf(deepestLast, true)
        val wordStart = wordStartBefore(text, boundary, last, languageLevel)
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
            ?: numberEndingWith(last, child)?.let { rejectedNumber(it, languageLevel()) }

        return problem?.takeIf {
            it.range.startOffset >= childRange.startOffset &&
                it.range.endOffset > boundary &&
                badCharacterHolding(file, it) == null
        }
    }

    /** The bad character [problem] lies inside, if any, whose parent reports it. */
    private fun badCharacterHolding(file: PsiFile, problem: Problem): PsiElement? =
        file.findElementAt(problem.range.startOffset)
            ?.takeIf { it.node.elementType == TokenType.BAD_CHARACTER && it.textRange.contains(problem.range) }

    private fun word(leaf: PsiElement, languageLevel: () -> ElixirLanguageLevel): Problem? {
        val text = leaf.containingFile.viewProvider.contents
        val problem = rejectedWordAt(text, leaf.textRange.startOffset, languageLevel) ?: return null
        val before = PsiTreeUtil.prevLeaf(leaf, true)
        // A word right after a number is covered by the number's problem.
        if (continuesWord(leaf, before) || numberEndingWith(before, null) != null) return null

        return problem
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

/** Where the word that ends at [end], in the leaf [last], begins. */
private fun wordStartBefore(
    text: CharSequence,
    end: Int,
    last: PsiElement?,
    languageLevel: () -> ElixirLanguageLevel,
): Int {
    val wordEnd = if (end > 0 && (text[end - 1] == '?' || text[end - 1] == '!')) end - 1 else end

    return wordStart(text, wordEnd, wordLeavesStart(last, end)) { isWordCharacter(it, languageLevel) }
}

/**
 * Where the word that the lexer split at [leaf] begins. The lexer splits `foo@bar` into `foo`, `@` and `bar`, and
 * starts no word at a letter that starts only an atom, as `É` in `Éx`. The lexer reads every release's classes, so this
 * does too.
 */
internal fun splitWordStart(leaf: PsiElement, before: PsiElement?): Int {
    val start = leaf.textRange.startOffset
    val floor = wordLeavesStart(before, start)

    return wordStart(leaf.containingFile.viewProvider.contents, start, floor, ::isWordCharacterOfAnyRelease)
}

/**
 * Where the leaves ending at [end], from [last] back, that one word can span begin: words, atoms' names, the `@`s the
 * lexer splits a word at, and bad characters. A character literal, as `?a`, or a sigil's modifiers end in a letter,
 * but Elixir starts a new token after them.
 */
private fun wordLeavesStart(last: PsiElement?, end: Int): Int =
    leavesBackFrom(last).takeWhile(::inWord).lastOrNull()?.textRange?.startOffset ?: end

private fun inWord(leaf: PsiElement): Boolean =
    when (leaf.node.elementType) {
        in WORDS, ElixirTypes.ATOM_FRAGMENT, TokenType.BAD_CHARACTER -> true
        else -> leaf.textMatches("@")
    }

/** Where the word of [isWordCharacter]s and `@`s that ends at [end], and starts no earlier than [floor], begins. */
private inline fun wordStart(text: CharSequence, end: Int, floor: Int, isWordCharacter: (Int) -> Boolean): Int {
    var start = end

    while (start > floor) {
        val codePoint = Character.codePointBefore(text, start)
        if (codePoint != '@'.code && !isWordCharacter(codePoint)) break
        start -= Character.charCount(codePoint)
    }

    // A module attribute's `@` precedes the word rather than belonging to it.
    while (start < end && text[start] == '@') start++

    return start
}

/** Whether [leaf], after the leaf [before], is inside a word the lexer split, as `bar` is in `foo@bar`. */
private fun continuesWord(leaf: PsiElement, before: PsiElement?): Boolean =
    splitWordStart(leaf, before) < leaf.textRange.startOffset

/**
 * The problem a bad character belongs to, at which [RejectedLetterErrorFilter] hides the parser's own error: that of
 * the number, word or atom's name it ends, or that of the word it starts.
 */
internal fun badCharacterProblem(
    badCharacter: PsiElement,
    languageLevel: () -> ElixirLanguageLevel = languageLevelOf(badCharacter),
): Problem? {
    if (badCharacter.node.elementType != TokenType.BAD_CHARACTER || opensASigilOrHeredoc(badCharacter)) return null
    val text = badCharacter.containingFile.viewProvider.contents
    val start = badCharacter.textRange.startOffset
    // The parser's empty error elements sit between a word or number and a bad character after it.
    val before = PsiTreeUtil.prevLeaf(badCharacter, true)
    val number = numberEndingWith(before, null)
    val problem = if (number != null) {
        rejectedNumber(number, languageLevel())
    } else {
        before?.takeIf { it.node.elementType == ElixirTypes.ATOM_FRAGMENT }?.let { atomNameProblem(it, languageLevel) }
            ?: when {
                continuesWord(badCharacter, before) ->
                    if (wordEndingWith(before)) {
                        rejectedWordAt(text, wordStartBefore(text, start, before, languageLevel), languageLevel)
                    } else {
                        null
                    }
                // Its word's problem is the character's wherever in the word it lies.
                startsAWord(badCharacter) -> return rejectedWordAt(text, start, languageLevel)
                else -> null
            }
    }

    return problem?.takeIf { it.range.contains(badCharacter.textRange) }
}

/**
 * Whether the lexer gave [badCharacter] in a sigil's or a heredoc's opening, as `Á` in `~Á`, `~MÁ` or `"""Á`: Elixir
 * reports the opening and starts no token there.
 */
private fun opensASigilOrHeredoc(badCharacter: PsiElement): Boolean =
    leavesBackFrom(badCharacter)
        .firstOrNull { it.node.elementType !in OPENING_TEXT }
        ?.node?.elementType in OPENINGS

/** The tokens after which the lexer gives bad characters until a sigil's delimiter or the end of a heredoc's line. */
private val OPENINGS = TokenSet.create(
    ElixirTypes.TILDE,
    ElixirTypes.INTERPOLATING_SIGIL_NAME,
    ElixirTypes.LITERAL_SIGIL_NAME,
    ElixirTypes.HEREDOC_PROMOTER,
)

private val OPENING_TEXT = TokenSet.create(TokenType.BAD_CHARACTER, TokenType.WHITE_SPACE)

/** Whether the lexer ended a word at [leaf], through the `@`s it splits off one, or a word starts at it. */
private fun wordEndingWith(leaf: PsiElement?): Boolean =
    leavesBackFrom(leaf).firstOrNull { !it.textMatches("@") }
        ?.let { it.node.elementType in WORDS || startsAWord(it) } == true

/**
 * Whether [leaf] is a bad character that may start a word: a non-ASCII uppercase letter outside an atom or keyword
 * key.
 */
private fun startsAWord(leaf: PsiElement): Boolean =
    leaf.node.elementType == TokenType.BAD_CHARACTER &&
        startsOnlyAnAtom(Character.codePointAt(leaf.containingFile.viewProvider.contents, leaf.textRange.startOffset))

/** [element]'s language level, resolved at most once, and only if asked for. */
internal fun languageLevelOf(element: PsiElement): () -> ElixirLanguageLevel {
    val languageLevel by lazy(LazyThreadSafetyMode.NONE) { ElixirLanguageLevelResolver.languageLevelFor(element) }

    return { languageLevel }
}

