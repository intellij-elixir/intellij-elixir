package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.annotator.endsLine
import org.elixir_lang.annotator.hasNewlineBetween
import org.elixir_lang.annotator.isCode
import org.elixir_lang.annotator.leavesBackFrom
import org.elixir_lang.annotator.nextCodeLeaf
import org.elixir_lang.annotator.previousCodeLeaf
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code.InspectTerm
import org.elixir_lang.code_insight.completion.insert_handler.QualifiedName
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.StructField
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.parser.ElixirParserUtil.GROUP_CLOSERS
import org.elixir_lang.parser.ElixirParserUtil.GROUP_OPENERS
import org.elixir_lang.parser.isFollowedByIn
import org.elixir_lang.parser.isFollowedBySignedArgument
import org.elixir_lang.psi.ElixirAlias
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.psi.ElixirRelativeIdentifier
import org.elixir_lang.psi.ElixirStructOperation
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.Operator
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Quote
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.structName
import org.elixir_lang.psi.updatePipe
import org.elixir_lang.psi.scope.module.firstSegment

/**
 * The struct whose `{` is the nearest bracket open before the caret, and what is written in its braces before the caret.
 *
 * @property struct the struct; `null` where its braces don't parse, and only the `%`, the alias and the `{` before them
 *   name it
 * @property written the code outside any bracket in the braces, last first: each leaf, a string, a sigil or a call with a
 *   `do` block whole
 */
internal class StructBraces(val struct: ElixirStructOperation?, private val written: List<PsiElement>) {
    /**
     * What of [written] is the braces' pairs: all of it, or in an update what follows its `|`.
     */
    val pairs: List<PsiElement>
        get() {
            val update = updatePipe(written.asReversed().asSequence())

            return written.takeWhile { it !== update }
        }

    /** Whether a key can start at the caret: it starts the first pair, or follows a `,` that is the braces' own. */
    @get:RequiresReadLock
    val startsKey: Boolean
        get() = openCall == null && pairs.firstOrNull().let { it == null || it.elementType == ElixirTypes.COMMA }

    /**
     * The name of the call without parentheses that takes all of [pairs] after it as its arguments, each `,` and key too;
     * `null` where there is none.
     */
    private val openCall: PsiElement? get() = pairs.lastOrNull(::takesArguments)

    /** [pairs] without the arguments of [openCall]. */
    @get:RequiresReadLock
    val ownPairs: List<PsiElement>
        get() = openCall?.let { call -> pairs.dropWhile { it !== call } } ?: pairs

    companion object {
        /**
         * The [StructBraces] the caret is in, just after [before]; `null` where the nearest bracket open before it is
         * not a struct's `{`, a `fn` or a `do` being a bracket's open and its `end` the close. A line is read past only
         * where Elixir reads on past its end; a string, a sigil or a call with a `do` block before [before] is read past
         * whole, its lines and commas its own.
         */
        fun at(before: PsiElement?): StructBraces? {
            val code = codeBefore(before)
            val opening = code.opening?.takeIf { it.elementType == ElixirTypes.OPENING_CURLY } ?: return null
            val struct = openedStruct(opening)

            return if (struct != null || aliasStructOpening(opening)) StructBraces(struct, code.written) else null
        }
    }
}

/**
 * The code before a caret.
 *
 * @property opening what opens the nearest bracket open there; `null` where the statement starts nearer
 * @property written the code outside any bracket since then, as [StructBraces] has it
 */
private class CodeBefore(val opening: PsiElement?, val written: List<PsiElement>)

/** The [CodeBefore] the caret just after [before], read as [StructBraces.at] says. */
private fun codeBefore(before: PsiElement?): CodeBefore {
    val written = mutableListOf<PsiElement>()
    var depth = 0
    var leaf = before

    while (leaf != null) {
        val whole = PsiTreeUtil.getParentOfType(leaf, Quote::class.java, Sigil::class.java) ?: doCall(leaf)

        if (whole != null && !PsiTreeUtil.isAncestor(whole, before!!, false)) {
            if (depth == 0) written.add(whole)
            leaf = PsiTreeUtil.prevLeaf(whole)
            continue
        }

        val type = bracket(leaf)
        if (depth == 0) {
            if (type in GROUP_OPENERS) return CodeBefore(leaf, written)
            if (endsLine(leaf) && !continuesLine(leaf)) break
            // A blank fragment is a quote's own text.
            if (isCode(leaf) || leaf.elementType == ElixirTypes.FRAGMENT) written.add(leaf)
        }
        if (type in GROUP_CLOSERS) depth++ else if (type in GROUP_OPENERS) depth--

        leaf = PsiTreeUtil.prevLeaf(leaf)
    }

    return CodeBefore(null, written)
}

/**
 * Whether Elixir takes only a keyword pair just after [before]: it is the `,` after a pair, and not one that parts the
 * arguments of a call without parentheses in the pair's value, as in `a: foo 1, `.
 */
@RequiresReadLock
internal fun onlyPairFollows(before: PsiElement?): Boolean {
    if (leavesBackFrom(before).firstOrNull(::isCode).elementType != ElixirTypes.COMMA) return false
    val last = codeBefore(before).written.drop(1).takeWhile { it.elementType != ElixirTypes.COMMA }
    val colon = last.indexOfFirst { it.elementType == ElixirTypes.KEYWORD_PAIR_COLON }

    return colon != -1 && last.take(colon).none(::takesArguments)
}

/**
 * Whether [leaf] is a name, or what follows a `.`, that takes what follows it on its line as its arguments, without
 * parentheses, as Elixir's tokenizer reads it: past a space, and a keyword key or no operator between two operands, close
 * or `,`.
 */
private fun takesArguments(leaf: PsiElement): Boolean {
    if (leaf.elementType != ElixirTypes.IDENTIFIER_TOKEN && leaf.parent !is ElixirRelativeIdentifier) return false
    if (PsiTreeUtil.nextLeaf(leaf, true) !is PsiWhiteSpace) return false
    val next = nextCodeLeaf(leaf)?.takeUnless { hasNewlineBetween(leaf, it) } ?: return false
    val text = next.text
    val file = leaf.containingFile
    val level = { ElixirLanguageLevelResolver.languageLevelFor(file) }

    return when {
        PsiTreeUtil.nextLeaf(next, true).elementType == ElixirTypes.KEYWORD_PAIR_COLON -> true
        next.elementType in ENDS_ARGUMENTS || next.elementType in GROUP_CLOSERS -> false
        text == "+" || text == "-" ->
            isFollowedBySignedArgument(file.viewProvider.contents, leaf.textRange.endOffset, level())
        next.elementType == ElixirTypes.NOT_OPERATOR ->
            !isFollowedByIn(file.viewProvider.contents, next.textRange.endOffset, level())
        else -> !InspectAtom.isBinaryOperator(text, level)
    }
}

/** What ends a call's arguments, or stands where none have started. */
private val ENDS_ARGUMENTS = TokenSet.create(
    ElixirTypes.AFTER,
    ElixirTypes.ASSOCIATION_OPERATOR,
    ElixirTypes.CATCH,
    ElixirTypes.COMMA,
    ElixirTypes.DO,
    ElixirTypes.ELSE,
    ElixirTypes.RESCUE,
    ElixirTypes.SEMICOLON,
    ElixirTypes.STAB_OPERATOR,
)

/** The fields of the struct [struct] writes, where its name is a module's and the source [feature] reads knows them. */
@RequiresReadLock
internal fun structFields(struct: ElixirStructOperation, feature: Feature): List<StructField>? =
    moduleNamed(struct)?.let { name ->
        val source = sourceFor(feature)

        if (name is QualifiableAlias) source.structFields(name) else source.definedStruct(name).fields
    }

/**
 * [struct]'s name where it names a module: `__MODULE__`, or an alias whose head is an alias or `__MODULE__`, not a
 * variable or an attribute.
 */
private fun moduleNamed(struct: ElixirStructOperation): PsiElement? =
    structName(struct)?.takeIf { name ->
        val head = if (name is QualifiableAlias) firstSegment(name) else name

        head is ElixirAlias || __MODULE__.isUse(head)
    }

/**
 * Where IEx offers a struct's fields: the caret is the last pair of `%Alias{...}`, or of `%Alias{s | ...}`, the pairs before
 * it keywords.
 *
 * @property struct the struct, whose name is a module's: an alias whose head is an alias or `__MODULE__`, as Elixir's
 *   `__aliases__`, or `__MODULE__` itself
 * @property given the keys the pairs before the caret give
 */
internal class FieldPoint private constructor(private val struct: ElixirStructOperation, val given: Set<String>) {
    /** The fields of [struct], where the source completion reads knows them. */
    @RequiresReadLock
    fun fields(): List<StructField>? = structFields(struct, Feature.COMPLETION)

    companion object {
        /** The [FieldPoint] at [start], where the name being typed starts; `null` where IEx offers no fields there. */
        @RequiresReadLock
        fun at(file: PsiFile, start: Int): FieldPoint? {
            val braces = StructBraces.at(CaretContext.leafBefore(file, start)) ?: return null
            val struct = braces.struct?.takeIf { moduleNamed(it) != null } ?: return null
            if (!braces.startsKey) return null
            val written = braces.pairs
            val pairs = if (written.isEmpty()) emptyList() else written.drop(1).split { it.elementType == ElixirTypes.COMMA }
            val given = pairs.map { pair -> pair.lastOrNull()?.let(::keywordKey) ?: return null }

            return FieldPoint(struct, given.toSet())
        }

        /** The name of the keyword key [first], a pair's first code, starts; `null` where it starts none. */
        private fun keywordKey(first: PsiElement): String? =
            PsiTreeUtil.getParentOfType(first, ElixirKeywordKey::class.java, false)
                ?.takeIf { it.textRange.startOffset == first.textRange.startOffset }
                ?.name

        /** [this], last first, split at each element [separates] into its parts, each last first. */
        private fun List<PsiElement>.split(separates: (PsiElement) -> Boolean): List<List<PsiElement>> {
            val parts = mutableListOf(mutableListOf<PsiElement>())

            for (element in this) {
                if (separates(element)) parts.add(mutableListOf()) else parts.last().add(element)
            }

            return parts
        }
    }
}

/** Whether completion at [offset] in [file] offers a struct's fields: it is in the struct's braces, and its fields are known. */
@RequiresReadLock
internal fun offersFieldsAt(file: PsiFile, offset: Int): Boolean = FieldPoint.at(file, offset)?.fields() != null

/**
 * [fields] as IEx's `container_context_map_fields` offers them where [hint] is typed: less the keys [given], and with no
 * hint, less those starting `_`; each shown as a keyword key, with its default as [level] writes it and whether it is
 * enforced, and inserted as a keyword key.
 */
internal fun fieldLookupElements(
    fields: List<StructField>,
    given: Set<String>,
    hint: String,
    level: ElixirLanguageLevel
): List<LookupElement> =
    fields
        .filter { it.name !in given && (hint.isNotEmpty() || !it.name.startsWith("_")) }
        .map { field ->
            LookupElementBuilder.create(field.name)
                .withPresentableText("${InspectAtom.spelling(field.name, InspectAtom.Form.KEY, level)}:")
                .withTailText(field.default?.let { InspectTerm.shown(it, level) }?.let { " = $it" }, true)
                .withTypeText("enforced".takeIf { field.enforced == true })
                .withInsertHandler(KeywordKeyInsertHandler())
        }

/**
 * Inserts a name as a keyword key's, then the `: ` after it, as IEx's Tab does, and the [value], where no `:` follows
 * already.
 */
internal class KeywordKeyInsertHandler(private val value: String = "") : InsertHandler<LookupElement> {
    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        QualifiedName.ATOM.handleInsert(context, item)
        val end = context.tailOffset

        if (!endsBeforeColon(context.document.charsSequence, end)) {
            val tail = ": $value"
            context.document.insertString(end, tail)
            context.editor.caretModel.moveToOffset(end + tail.length)
        }
    }
}

/** Whether the name [offset] is in, or just after, has a `:` after it in [text], so it is a key already. */
internal fun endsBeforeColon(text: CharSequence, offset: Int): Boolean =
    text.getOrNull(CaretContext.nameEnd(text, offset)) == ':'

/**
 * Whether Elixir reads on past [newline], past what the lexer reads as white space and comments: the line before it
 * ends in a `,`, a bracket's open, a keyword key's `:` or an operator, as the `|` of an update, or the line after it
 * starts with an operator, as a `|>` or a `.` does.
 */
private fun continuesLine(newline: PsiElement): Boolean {
    val last = previousCodeLeaf(newline)

    return last.elementType.let { it == ElixirTypes.COMMA || it == ElixirTypes.KEYWORD_PAIR_COLON } ||
        last?.let(::bracket) in GROUP_OPENERS ||
        isOperator(last) ||
        isOperator(nextCodeLeaf(newline))
}

/** Whether [leaf] is an operator's. A `=>` has no node of its own. */
private fun isOperator(leaf: PsiElement?): Boolean =
    leaf?.parent is Operator || leaf.elementType == ElixirTypes.ASSOCIATION_OPERATOR

/**
 * [leaf]'s type, but none for a `fn`, `do` or `end` that is a keyword's key, as `do:` is, or the name after a `.`, as in
 * `Mod.do()`, so it opens and closes nothing.
 */
private fun bracket(leaf: PsiElement): IElementType? =
    leaf.elementType?.takeUnless {
        it in BLOCK_BRACKETS &&
            (PsiTreeUtil.nextLeaf(leaf).elementType == ElixirTypes.KEYWORD_PAIR_COLON || leaf.parent is ElixirRelativeIdentifier)
    }

private val BLOCK_BRACKETS = TokenSet.create(ElixirTypes.FN, ElixirTypes.DO, ElixirTypes.END)

/**
 * The struct whose braces [opening], a `{`, opens, as Elixir reads them: the struct they parse in, or, where no `}` closes
 * them yet, the struct whose name is the code before [opening], past spaces, comments and newlines.
 */
private fun openedStruct(opening: PsiElement): ElixirStructOperation? =
    opening.parent?.parent as? ElixirStructOperation
        ?: previousCodeLeaf(opening)?.let { last ->
            PsiTreeUtil.getParentOfType(last, ElixirStructOperation::class.java)
                ?.takeIf { structName(it)?.textRange?.endOffset == last.textRange.endOffset }
        }

/** Whether the code before [opening], a `{`, is a `%` and an alias whose head is an alias, as `%Geo.Point`. */
private fun aliasStructOpening(opening: PsiElement): Boolean =
    ((CaretContext.at(opening.containingFile, opening.textRange.startOffset) as? CaretContext.Struct)?.inside
        as? CaretContext.StructName)?.name?.isNotEmpty() == true

/** The call whose `do` block [leaf] ends. */
private fun doCall(leaf: PsiElement): PsiElement? =
    leaf.takeIf { it.elementType == ElixirTypes.END }?.parent?.takeIf { it is ElixirDoBlock }?.parent
