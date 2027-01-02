package org.elixir_lang.code_insight.completion.contributor

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionSorter
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.LegacyCompletionContributor
import com.intellij.codeInsight.completion.PrefixMatcher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.lookup.LookupElementDecorator
import com.intellij.patterns.StandardPatterns
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.Macro
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code_insight.completion.CaretContext
import org.elixir_lang.code_insight.completion.FieldPoint
import org.elixir_lang.code_insight.completion.HeadAtCaret
import org.elixir_lang.code_insight.completion.atomAt
import org.elixir_lang.code_insight.completion.callableWith
import org.elixir_lang.code_insight.completion.eachArity
import org.elixir_lang.code_insight.completion.eachOffered
import org.elixir_lang.code_insight.completion.fieldLookupElements
import org.elixir_lang.code_insight.completion.insert_handler.QualifiedName
import org.elixir_lang.code_insight.completion.isTyped
import org.elixir_lang.code_insight.completion.nameArityLookupElement
import org.elixir_lang.code_insight.completion.offered
import org.elixir_lang.code_insight.completion.qualifiedLookupElements
import org.elixir_lang.code_insight.completion.startsWithTyped
import org.elixir_lang.code_insight.completion.typedBefore
import org.elixir_lang.code_insight.completion.unqualifiedLookupElements
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.FunctionArityKeywordPair
import org.elixir_lang.model.psi.atom.GeneralAtomReference
import org.elixir_lang.model.psi.atom.contentTextRange
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.scope.atom.Variants
import org.elixir_lang.psi.scope.module.Variants as ModuleVariants
import org.elixir_lang.psi.namedStruct
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.Module as ModuleReference

/**
 * Offers what IEx offers where the caret's [CaretContext] alone says what is being typed, and no reference answers;
 * at a struct's name, the modules that define one, which its reference leaves to completion; in an atom, the module atoms
 * starting with the name typed in it; and in a list of `name: arity`, the entries it can hold.
 */
@Suppress("CanBeDumbAware") // It reads indexes.
internal class ContextItems : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val file = parameters.originalFile
        val caret = parameters.offset

        // What is typed is the name after the atom's colon or opening quote.
        moduleAtomAt(parameters.position)?.let { atom ->
            val prefix = typedBefore(atom, contentTextRange(atom), caret)

            result.withPrefixMatcher(prefix).addAllElements(Variants.lookupElementList(atom, prefix, caret))
            return
        }

        if (!inCode(file, caret)) return

        structNames(parameters, result)

        when (val context = CaretContext.at(file, caret)) {
            is CaretContext.BlockKeywordOrBinaryOperator -> {
                val prefixed = result.withPrefixMatcher(context.hint)

                BLOCK_KEYWORDS.forEach { prefixed.addElement(LookupElementBuilder.create(it).bold()) }
                leftOperandEnd(file, caret - context.hint.length)
                    ?.let { prefixed.addAllElements(infixOperators(it, prefixed.prefixMatcher)) }
            }

            CaretContext.Expr -> if (!nameArities(parameters, result, "")) modifiersOrFields(parameters, result, "")

            is CaretContext.LocalOrVar -> {
                if (moduleItself(parameters, result, context.hint) || nameArities(parameters, result, context.hint)) return
                val head = definitionHead(context, parameters.position)

                if (head != null) {
                    result.withPrefixMatcher(context.hint).addAllElements(head)
                } else {
                    modifiersOrFields(parameters, result, context.hint)
                }
            }

            // A name being declared carries no reference to offer what a clause written there may define. The hint is the
            // name of the call the caret is an argument of, so nothing of the name is typed.
            is CaretContext.LocalCall ->
                if (!nameArities(parameters, result, "")) {
                    definitionHead(context, parameters.position)?.let { result.withPrefixMatcher("").addAllElements(it) }
                }

            // An update's first pair is typed after its `|`.
            is CaretContext.OperatorCall -> if (context.operator == "|") structFields(parameters, result, "")

            is CaretContext.Operator ->
                if (offersModifiers(context, parameters.position)) {
                    // A digit is a size, which the names holding it, as `utf8` does `8`, would stay listed for.
                    listAgainOn(result, "\\d")
                    bitstringModifiers(parameters, result, "")
                } else if (!nameArities(parameters, result, context.operator)) {
                    result.withPrefixMatcher(context.operator)
                        .addAllElements(operatorsStartingWith(file, caret, context.operator))
                    // Elixir offers only operators here, where the copy's name after `::` or `-` is no operand.
                    result.stopHere()
                }

            // Elixir lists the definitions named before the `/` and inserts nothing.
            is CaretContext.DotArity -> namedBeforeSlash(parameters, result, context.hint, qualified = true)
            is CaretContext.LocalArity -> namedBeforeSlash(parameters, result, context.hint, qualified = false)
            is CaretContext.OperatorArity -> namedBeforeSlash(parameters, result, context.operator, qualified = false)

            is CaretContext.Sigil ->
                if (context.hint.isEmpty()) {
                    // A sigil is an operand, so its letters are asked where the `~` is; an operator's where its left
                    // operand is.
                    val visible = CaretContext.leafBefore(file, caret)?.let { offered(CompletionPosition.At(it)) }.orEmpty()

                    // After its letter, a sigil's delimiters are offered, but a letter that begins a longer name narrows
                    // the list to it.
                    listAgainOn(result, "\\p{L}", except = longerSigilsLetters(visible, file))
                    result.withPrefixMatcher("").addAllElements(sigilLetters(visible))
                    result.withPrefixMatcher("~").addAllElements(operatorsStartingWith(file, caret, "~"))
                } else {
                    result.withPrefixMatcher("").addAllElements(SIGIL_DELIMITERS.map(LookupElementBuilder::create))
                }

            is CaretContext.Alias, is CaretContext.InsideAlias -> moduleNameHead(context, parameters, result)

            // The copy has no dummy after a whole name, so no reference of its offers the module's functions.
            is CaretContext.Dot ->
                if (context.whole) {
                    result.withPrefixMatcher(context.hint).addAllElements(wholeNamesEndingAt(file, caret, context))
                } else {
                    moduleNameHead(context, parameters, result)
                }

            is CaretContext.Struct -> when (val inside = context.inside) {
                // A name typed as a variable's is the module itself, which only [moduleItself] offers.
                CaretContext.StructName("") -> listAgainOn(result, "[_\\p{L}&&[^A-Z]]")
                is CaretContext.LocalOrVar -> moduleItself(parameters, result, inside.hint)
                else -> {}
            }

            CaretContext.None,
            is CaretContext.UnquotedAtom,
            is CaretContext.AnonymousCall,
            is CaretContext.CaptureArg,
            is CaretContext.DotCall,
            -> {}

            // `@` is a name an entry can have.
            is CaretContext.ModuleAttribute -> nameArities(parameters, result, ATTRIBUTE + context.hint)
        }
    }
}

/**
 * Lists again, rather than narrow the list, once a character matching [pattern] and not in [except] is typed at the caret,
 * as what is offered then is not in the list.
 */
private fun listAgainOn(result: CompletionResultSet, pattern: String, except: List<String> = emptyList()) =
    result.withPrefixMatcher("").restartCompletionOnPrefixChange(
        StandardPatterns.string().matches(pattern).andNot(StandardPatterns.string().oneOf(except))
    )

/**
 * At a struct's name, the modules that define a struct, only those whose names completion shows for what is typed asked
 * about, with the prefix the platform reads from the name's reference. Each is shown as its module is answered, the
 * aliases in scope ranked above the full names, and the project's full names above the libraries'.
 */
@RequiresReadLock
private fun structNames(parameters: CompletionParameters, result: CompletionResultSet) {
    LegacyCompletionContributor.processReferences(parameters, result) { reference, prefixed ->
        val sorted by lazy {
            prefixed.withRelevanceSorter(
                CompletionSorter.defaultSorter(parameters, prefixed.prefixMatcher)
                    // what was taken before decides only among the aliases, and among the full names
                    .weighBefore("stats", ModuleVariants.AliasFirst)
                    .weighBefore("proximity", ModuleVariants.ProjectFirst(parameters.originalFile.project))
            )
        }

        (reference as? ModuleReference)?.let { name ->
            ModuleVariants.structLookupElements(name.element, prefixed.prefixMatcher) { sorted.addElement(it) }
        }
    }
}

/**
 * At a struct's name typed as a variable's, with [hint] typed, `__MODULE__` where it starts with [hint] and the module
 * may define a struct, inserted alone, and nothing else; whether it is offered. Elixir reads `%_` as a struct's only at
 * the start of what it reads, and as a variable after anything else, so the name is found in the tree.
 */
@RequiresReadLock
private fun moduleItself(parameters: CompletionParameters, result: CompletionResultSet, hint: String): Boolean {
    if (!Function.__MODULE__.startsWith(hint)) return false
    val position = parameters.position
    generateSequence(position, PsiElement::getParent)
        .takeWhile { it.textRange == position.textRange }
        .firstNotNullOfOrNull(::namedStruct)
        ?: return false
    if (sourceFor(Feature.COMPLETION).definedStruct(position) == DefinedStruct.NotStruct) return false

    result.withPrefixMatcher(hint).addElement(LookupElementBuilder.create(Function.__MODULE__))
    result.stopHere()

    return true
}

/** At a name with [hint] typed, a bitstring segment's modifiers where it is one, else a struct's [structFields]. */
@RequiresReadLock
private fun modifiersOrFields(parameters: CompletionParameters, result: CompletionResultSet, hint: String) {
    if (typingAModifier(parameters.position)) {
        bitstringModifiers(parameters, result, hint)
    } else {
        structFields(parameters, result, hint)
    }
}

/**
 * Where the caret is a struct's next key, with [hint] typed, and the source knows the struct's fields: only those, as
 * IEx offers a struct's fields alone.
 */
@RequiresReadLock
private fun structFields(parameters: CompletionParameters, result: CompletionResultSet, hint: String) {
    val start = parameters.offset - hint.length
    // The copy's dummy completes a struct the original leaves unparsed.
    val point = (FieldPoint.at(parameters.originalFile, start) ?: FieldPoint.at(parameters.position.containingFile, start))
        ?: return
    val fields = point.fields() ?: return
    val level = ElixirLanguageLevelResolver.languageLevelFor(parameters.originalFile)

    result.withPrefixMatcher(hint).addAllElements(fieldLookupElements(fields, point.given, hint, level))
    result.stopHere()
}

/**
 * Where an entry of a list of `name: arity` is written, with [hint] typed ([FunctionArityKeywordPair.entriesHolding]),
 * each name and arity the list can hold, less those written in it, none where Elixir refuses the list, and nothing else,
 * but for an attribute's name after an `@` where one can stand; whether one is.
 */
@RequiresReadLock
private fun nameArities(parameters: CompletionParameters, result: CompletionResultSet, hint: String): Boolean {
    val start = parameters.offset - hint.length
    val position = parameters.position
    // From the name's own leaf: after a whole name, as `fetch!`, `position` is the leaf that follows it.
    val (element, entries) = generateSequence(position.containingFile.findElementAt(start), PsiElement::getParent)
        .takeWhile { it !is PsiFile && it.textRange.startOffset >= start }
        // Longer than the name, only a pair is an entry: `in ++ other` is an expression that gives the list.
        .filter { it is QuotableKeywordPair || it.textRange.endOffset <= position.textRange.endOffset }
        .firstNotNullOfOrNull { element -> FunctionArityKeywordPair.entriesHolding(element)?.let { element to it } }
        ?: return false
    val level = ElixirLanguageLevelResolver.languageLevelFor(parameters.originalFile)

    if (!entries.refused(level)) {
        val taken = (entries.modules ?: listOf(null))
            .flatMap { offered(CompletionPosition.ListEntry(element, it)) }
            .filter { visible -> visible.declaration?.capabilities?.let(entries::takes) == true }

        result.withPrefixMatcher(hint).addAllElements(
            (eachArity(taken) - entries.namedBeside(element))
                .filterKeys { entries.takes(it, level) }
                .map { (nameArity, visible) -> nameArityLookupElement(visible, nameArity.arity, level) }
        )
    }
    if (!hint.startsWith(ATTRIBUTE) || !entries.takesAttributes) result.stopHere()

    return true
}

/**
 * Where [position] is in a [HeadAtCaret.Definition], what a clause written at its name may define, each name inserted
 * alone, as its parameters follow: its module's definitions of its form, and its behaviours' callbacks of that form a
 * written clause doesn't define; `null` where it is in none.
 */
@RequiresReadLock
private fun definitionHead(context: CaretContext, position: PsiElement): List<LookupElement>? =
    (HeadAtCaret.at(context, position) as? HeadAtCaret.Definition)
        ?.let { namesAlone(CompletionPosition.DefinitionHead(it.call)) }

/** IEx's block keywords: those a `do` block's keyword list takes, and `end`. */
private val BLOCK_KEYWORDS = Macro.KEYWORD_BLOCK_KEYWORDS.toList() + "end"

/** IEx's bitstring modifiers. */
private val BITSTRING_MODIFIERS = listOf(
    "big", "binary", "bitstring", "integer", "float", "little", "native", "signed", "size", "unit", "unsigned", "utf8",
    "utf16", "utf32",
)

/** IEx's sigil delimiters, offered after a sigil's letter. */
private val SIGIL_DELIMITERS = listOf("\"", "\"\"\"", "'", "'''", "(", "/", "<", "[", "{", "|")

/**
 * The last code leaf before [start], where what is typed starts: the end of the expression an operator there takes as
 * its left.
 */
private fun leftOperandEnd(file: PsiFile, start: Int): PsiElement? =
    generateSequence(file.findElementAt(start - 1), PsiTreeUtil::prevLeaf)
        .firstOrNull { it.textRange.endOffset <= start && it !is PsiComment && it.text.isNotBlank() }

/**
 * The operators [InspectAtom.infixOperators] names for the file's Elixir that [matcher] takes, each with the definition
 * visible at [left], the last leaf of the operator's left operand, that takes two arguments, where there is one.
 */
@RequiresReadLock
private fun infixOperators(left: PsiElement, matcher: PrefixMatcher): List<LookupElement> {
    val level = ElixirLanguageLevelResolver.languageLevelFor(left)
    val names = InspectAtom.infixOperators(level).filterTo(LinkedHashSet(), matcher::prefixMatches)
    if (names.isEmpty()) return emptyList()
    val defined = namesAlone(CompletionPosition.At(left)) { it.lookupName in names && it.callableWith(2) }
        .associateBy(LookupElement::getLookupString)

    return names.map { defined[it] ?: LookupElementBuilder.create(it) }
}

/**
 * Lists the definitions named [name], written before the `/` just before the caret, inserting nothing: where
 * [qualified], after the module's dot, the module's; else those visible where it is written.
 */
@RequiresReadLock
private fun namedBeforeSlash(
    parameters: CompletionParameters,
    result: CompletionResultSet,
    name: String,
    qualified: Boolean
) {
    val file = parameters.originalFile
    val text = file.viewProvider.contents
    // Elixir reads past spaces on either side of the `/`.
    val slash = CharArrayUtil.shiftBackward(text, parameters.offset - 1, CaretContext.SPACES)
    val nameEnd = CharArrayUtil.shiftBackward(text, slash - 1, CaretContext.SPACES) + 1
    val take = { visible: Visible -> isTyped(visible.lookupName, name, visible.element) }
    val named = if (qualified) {
        qualifiedCallAt(file, nameEnd)?.let { namesAlone(CompletionPosition.OfCall(it), take) }.orEmpty()
    } else {
        namesTypedAt(file, nameEnd - name.length, take)
    }
    val unchanged = Unchanged(parameters.editor.document.immutableCharSequence)

    result.withPrefixMatcher(name).addAllElements(named.map { LookupElementDecorator.withInsertHandler(it, unchanged) })
}

/**
 * At a declared name, which carries no reference to offer them, the module names an alias elsewhere is offered, but the
 * module its call declares, in completion's copy and in the file, which is the one being named.
 */
@RequiresReadLock
private fun moduleNameHead(context: CaretContext, parameters: CompletionParameters, result: CompletionResultSet) {
    val head = HeadAtCaret.at(context, parameters.position) as? HeadAtCaret.ModuleName ?: return
    val named =
        setOfNotNull(head.call, parameters.originalPosition?.let { (HeadAtCaret.at(context, it) as? HeadAtCaret.ModuleName)?.call })
    // Only an item of the copy or the file can be one of those calls, so no other file's tree is loaded to ask.
    val files = named.mapTo(HashSet(), PsiElement::getContainingFile)

    result.addAllElements(
        ModuleVariants.lookupElements(head.alias) { it.containingFile in files && (it in named || declaringModuleCall(it) in named) }
    )
}

/**
 * The definitions starting with [dot]'s whole name of the module before the dot of the qualified call whose name ends
 * at [caret]: an operator inserted alone, a name as one typed after the dot is, a call, or alone where it is captured.
 */
@RequiresReadLock
private fun wholeNamesEndingAt(file: PsiFile, caret: Int, dot: CaretContext.Dot): List<LookupElement> {
    val take = { visible: Visible -> startsWithTyped(visible.lookupName, dot.hint, visible.element) }
    val call = qualifiedCallAt(file, caret) ?: return emptyList()
    val position = CompletionPosition.OfCall(call)

    return if (dot.operator) {
        namesAlone(position, take)
    } else {
        qualifiedLookupElements(position, QualifiedName.forName(call), take)
    }
}

/** The qualified call whose name ends at [end]; `null` where none does. */
@RequiresReadLock
private fun qualifiedCallAt(file: PsiFile, end: Int): Call? = callEndingAt(file, end)?.takeIf { it is Qualified }

/** The unqualified call whose name ends at [end]; `null` where none does. */
@RequiresReadLock
internal fun unqualifiedCallAt(file: PsiFile, end: Int): Call? =
    callEndingAt(file, end)?.takeIf { it !is Qualified && it.functionNameElement()?.textRange?.endOffset == end }

/** The call the leaf before [end] is in; `null` where it is in none. */
@RequiresReadLock
private fun callEndingAt(file: PsiFile, end: Int): Call? =
    CaretContext.leafBefore(file, end)?.let { PsiTreeUtil.getParentOfType(it, Call::class.java) }

/** [namesTypedAt] that start with [operator], which is typed just before [caret]. */
@RequiresReadLock
private fun operatorsStartingWith(file: PsiFile, caret: Int, operator: String): List<LookupElement> =
    namesTypedAt(file, caret - operator.length) { it.lookupName.startsWith(operator) }

/**
 * [namesAlone] where an operator, or a name before a `/`, is typed from [start]: at the end of its left operand, else,
 * where that ends an earlier statement or there is none, at its own first leaf.
 */
@RequiresReadLock
private fun namesTypedAt(file: PsiFile, start: Int, take: (Visible) -> Boolean): List<LookupElement> {
    val text = file.viewProvider.contents
    val left = leftOperandEnd(file, start)
        ?.takeUnless { left ->
            left.node.elementType == ElixirTypes.SEMICOLON ||
                text.subSequence(left.textRange.endOffset, start).contains('\n')
        }

    return (left ?: file.findElementAt(start))?.let { namesAlone(CompletionPosition.At(it), take) }.orEmpty()
}

/**
 * The definitions visible at [position] that [take], as items that insert their name alone, as the file's Elixir spells
 * them.
 */
@RequiresReadLock
private fun namesAlone(position: CompletionPosition, take: (Visible) -> Boolean = { true }): List<LookupElement> =
    unqualifiedLookupElements(position, appendParentheses = false, take)

/** Each `sigil_` definition in [visible] as its sigil's letters, with the definition. */
@RequiresReadLock
private fun sigilLetters(visible: List<Visible>): List<LookupElement> =
    eachOffered(visible.filter { it.lookupName.startsWith(SIGIL_PREFIX) && it.lookupName.length > SIGIL_PREFIX.length })
        .map { LookupElementBuilder.createWithSmartPointer(it.lookupName.removePrefix(SIGIL_PREFIX), it.element) }

/** The first letter of each sigil in [visible] whose name [file]'s Elixir takes more letters of. */
@RequiresReadLock
private fun longerSigilsLetters(visible: List<Visible>, file: PsiFile): List<String> {
    val level = ElixirLanguageLevelResolver.languageLevelFor(file)

    return visible
        .filter { it.callableWith(2) && Import.Filter.Selecting.isSigil(it.lookupName, 2, level) }
        .map { it.lookupName.removePrefix(SIGIL_PREFIX) }
        .filter { it.length > 1 }
        .map { it.take(1) }
}

private const val SIGIL_PREFIX = "sigil_"

/** The operator a module attribute's name follows. */
private const val ATTRIBUTE = "@"

/** The atom [position] is in, outside any interpolation, unless it names an MFA's function or a `defmodule`. */
private fun moduleAtomAt(position: PsiElement): ElixirAtom? =
    atomAt(position)?.takeIf { it.reference is GeneralAtomReference }

/** Whether the name holding the dummy at [position], in completion's copy, is a bitstring segment's modifier. */
private fun typingAModifier(position: PsiElement): Boolean =
    PsiTreeUtil.getParentOfType(position, Call::class.java)?.let { Callable.isBitStreamSegmentOption(it) } == true

/**
 * Whether Elixir offers a bitstring segment's modifiers, not operators, at [context]: after its `::` or `-`, where the
 * name at [element] is a segment's modifier, or [element] is the segment's `::` itself, as where no name follows it yet.
 */
@RequiresReadLock
internal fun offersModifiers(context: CaretContext.Operator, element: PsiElement?): Boolean =
    context.modifier && element != null && (typingAModifier(element) || isSegmentsTypeOperator(element))

/** Whether [leaf] is the `::` of a bitstring's segment. */
@RequiresReadLock
private fun isSegmentsTypeOperator(leaf: PsiElement): Boolean =
    leaf.elementType == ElixirTypes.TYPE_OPERATOR && (leaf.parent?.parent as? Type)?.let(Callable::isSegment) == true

/**
 * Offers the bitstring modifiers starting with [hint] that the segment's type does not already hold, in place of the
 * names a type takes, as Elixir does.
 */
private fun bitstringModifiers(parameters: CompletionParameters, result: CompletionResultSet, hint: String) {
    val written = written(parameters.originalFile.viewProvider.contents, parameters.offset)

    result.withPrefixMatcher(hint).addAllElements(
        BITSTRING_MODIFIERS.filter { it.startsWith(hint) && it !in written }.map(LookupElementBuilder::create)
    )
    result.stopHere()
}

/**
 * The modifiers written in the segment's type in [text] before [caret], as IEx reads them: the text after the last
 * `::`, split at each `-`.
 */
private fun written(text: CharSequence, caret: Int): List<String> {
    val start = text.lastIndexOf("::", caret - 2).let { if (it < 0) 0 else it + 2 }

    return text.subSequence(start, caret).split("-")
}

/**
 * Puts back the text [before] completion that the platform replaced, and each caret after the item's name, where it
 * was, so choosing an item changes nothing.
 */
private class Unchanged(private val before: CharSequence) : InsertHandler<LookupElement> {
    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        val document = context.document
        val start = context.startOffset
        val replacedEnd = before.length - (document.textLength - context.tailOffset)

        document.replaceString(start, context.tailOffset, before.subSequence(start, replacedEnd))
        context.editor.caretModel.moveToOffset(start + item.lookupString.length)
    }
}
