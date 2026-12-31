package org.elixir_lang.code_insight

import com.intellij.lang.parameterInfo.*
import com.intellij.lang.parameterInfo.ParameterInfoUIContextEx.Flag
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.psi.util.endOffset
import com.intellij.psi.util.startOffset
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.completion.CaretContext
import org.elixir_lang.code_insight.completion.StructBraces
import org.elixir_lang.code_insight.completion.structFields
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.StructField
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.parser.ElixirParserUtil.GROUP_CLOSERS
import org.elixir_lang.psi.Arguments
import org.elixir_lang.psi.ElementFactory
import org.elixir_lang.psi.ElixirMapArguments
import org.elixir_lang.psi.ElixirStructOperation
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.EntryKey
import org.elixir_lang.psi.MapEntries
import org.elixir_lang.psi.call.Call
import java.util.EnumSet

/** One line of Parameter Info: a call's [Signature] or a struct's [StructHint]. */
sealed interface ParameterHint

/** A struct's fields, each by its name and as the hint writes it, in `defstruct` order. */
data class StructHint(val fields: List<Pair<String, String>>) : ParameterHint

/** The parameters a call's arguments fill, or the fields of the struct whose braces the caret is between. */
class ParameterInfo : ParameterInfoHandler<PsiElement, ParameterHint> {
    // The platform calls this off the UI thread and `showParameterInfo` on it, so the resolve and any `.beam` read
    // happen here.
    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? =
        findOwner(context)?.also { owner ->
            if (owner is ElixirMapArguments) {
                context.itemsToShow = arrayOf(structHint(owner))
            } else {
                PsiTreeUtil.getParentOfType(owner, Call::class.java)?.let { context.itemsToShow = CallSignatures.of(it).toTypedArray() }
            }
        }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext): PsiElement? = findOwner(context)

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        if (!context.itemsToShow.isNullOrEmpty()) {
            context.showHint(element, element.textRange.startOffset, this)
        }
    }

    override fun updateParameterInfo(parameterOwner: PsiElement, context: UpdateParameterInfoContext) {
        context.setCurrentParameter(
            if (parameterOwner is ElixirMapArguments) {
                val current = fieldAt(parameterOwner, context.offset)

                (context.objectsToView.single() as StructHint).fields.indexOfFirst { (name, _) -> name == current }
            } else {
                ParameterInfoUtils.getCurrentParameterIndex(parameterOwner.node, context.offset, ElixirTypes.COMMA)
            }
        )
    }

    override fun updateUI(p: ParameterHint?, context: ParameterInfoUIContext) {
        when (p) {
            null -> context.isUIComponentEnabled = false
            is Signature -> showSignature(p, context)
            is StructHint -> showFields(p, context as ParameterInfoUIContextEx)
        }
    }

    private fun showSignature(p: Signature, context: ParameterInfoUIContext) {
        val currentParameterIndex = context.currentParameterIndex
        val positions = PsiTreeUtil.getParentOfType(context.parameterOwner, Call::class.java)
            ?.let { CallSignatures.positions(it, p, typing = currentParameterIndex) }
        val highlightedIndex = positions?.getOrNull(currentParameterIndex)

        val stringBuilder = StringBuilder()
        var start = 0
        var end = 0

        p.parameters.forEachIndexed { index, parameter ->
            if (index != 0) {
                stringBuilder.append(", ")
            }

            if (index == highlightedIndex) {
                start = stringBuilder.length
            }

            stringBuilder.append(parameter)

            if (index == highlightedIndex) {
                end = stringBuilder.length
            }
        }

        val disabled = positions != null && positions.size <= currentParameterIndex

        if (stringBuilder.isEmpty()) {
            stringBuilder.append("<no parameters>")
        }

        context.setupUIComponentPresentation(
            stringBuilder.toString(), start, end, disabled, false, true,
            context.defaultParameterColor
        )
    }

    /** The field the caret is in in bold, and the others the struct's braces give dimmed. */
    private fun showFields(hint: StructHint, context: ParameterInfoUIContextEx) {
        val given = MapEntries(context.parameterOwner as ElixirMapArguments).pairs.mapTo(mutableSetOf()) { fieldNamed(it.key) }
        val texts = hint.fields.mapIndexed { index, (_, text) -> if (index < hint.fields.lastIndex) "$text, " else text }
        val flags = hint.fields.mapIndexed { index, (name, _) ->
            when {
                index == context.currentParameterIndex -> EnumSet.of(Flag.HIGHLIGHT)
                name in given -> EnumSet.of(Flag.DISABLE)
                else -> EnumSet.noneOf(Flag::class.java)
            }
        }

        context.setupUIComponentPresentation(texts.toTypedArray(), flags.toTypedArray(), context.defaultParameterColor)
    }

    /**
     * The nearest of a call's arguments and a struct's braces around the caret. Braces with no field to show are passed
     * over, as the platform asks no handler again for what is around the owner.
     */
    @RequiresReadLock
    private fun findOwner(context: ParameterInfoContext): PsiElement? =
        generateSequence(ParameterInfoUtils.findParentOfType(context.file, context.offset, PsiElement::class.java)) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstOrNull { it is Arguments || it is ElixirMapArguments && isBetween(it, context.offset) && shownFields(it).isNotEmpty() }

    private fun isBetween(braces: ElixirMapArguments, offset: Int): Boolean =
        offset > braces.textRange.startOffset && offset < braces.textRange.endOffset

    @RequiresReadLock
    private fun structHint(braces: ElixirMapArguments): StructHint {
        val level = languageLevelFor(braces)

        return StructHint(
            shownFields(braces).map { it.name to if (it.enforced == true) "${it.shown(level)} enforced" else it.shown(level) }
        )
    }

    /** The fields of the struct whose [braces] these are; none where they are a map's, or the struct's fields aren't known. */
    @RequiresReadLock
    private fun shownFields(braces: ElixirMapArguments): List<StructField> =
        (braces.parent as? ElixirStructOperation)
            ?.let { structFields(it, Feature.PARAMETER_INFO) }
            ?.let(DefinedStruct::shown)
            .orEmpty()

    /** The field whose entry in [braces] [offset] is in, or whose key is written just before it. */
    @RequiresReadLock
    private fun fieldAt(braces: ElixirMapArguments, offset: Int): String? {
        val pair = MapEntries(braces).pairs.firstOrNull { it.written.textRange.containsOffset(offset) }

        return fieldNamed(if (pair != null) pair.key else keyBefore(braces, offset))
    }

    private fun fieldNamed(key: EntryKey?): String? = (key as? EntryKey.Atom)?.name

    /** The key of a pair of [braces] just before [offset], read as it would be with a value. */
    @RequiresReadLock
    private fun keyBefore(braces: ElixirMapArguments, offset: Int): EntryKey? {
        val file = braces.containingFile
        val beforeCaret = StructBraces.at(CaretContext.leafBefore(file, offset))
            ?.takeIf { it.struct == braces.parent }
            ?.ownPairs
            ?.takeWhile { it.elementType != ElixirTypes.COMMA }
            ?.dropWhile { it.elementType !in KEY_ENDS }
            .orEmpty()
        val end = beforeCaret.firstOrNull() ?: return null
        val name = beforeCaret.drop(1)
        // All that is written is the key of a `=>`, as `s == :b`, unless a comma is missing after another pair.
        val whole = end.elementType == ElixirTypes.ASSOCIATION_OPERATOR && name.none { it.elementType in KEY_ENDS }
        // Else a key's tokens touch: `..//` is three, and a quoted key's quotes are its own.
        val start = name.zipWithNext().takeUnless { whole }
            ?.firstOrNull { (later, earlier) -> earlier.endOffset < startOf(later) }?.first
            ?: name.lastOrNull()
            ?: return null
        val written = file.text.substring(startOf(start), end.endOffset)
        val typed = ElementFactory.createFile(braces.project, "%{$written nil}")

        return PsiTreeUtil.findChildOfType(typed, ElixirMapArguments::class.java)?.let { MapEntries(it).pairs.singleOrNull()?.key }
    }

    /** Where [code] of [StructBraces.pairs] starts, which holds a bracket's close alone for what the bracket holds. */
    private fun startOf(code: PsiElement): Int =
        if (code.elementType in GROUP_CLOSERS) code.parent.startOffset else code.startOffset
}

private val KEY_ENDS: TokenSet = TokenSet.create(ElixirTypes.KEYWORD_PAIR_COLON, ElixirTypes.ASSOCIATION_OPERATOR)
