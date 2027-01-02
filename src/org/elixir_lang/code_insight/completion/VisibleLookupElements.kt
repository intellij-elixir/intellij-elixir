package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.completion.CompletionUtil
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.io.IOUtil
import org.elixir_lang.Arity
import org.elixir_lang.Icons
import org.elixir_lang.NameArity
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code_insight.completion.insert_handler.CallDefinitionClause as CallDefinitionClauseInsertHandler
import org.elixir_lang.code_insight.groupSharing
import org.elixir_lang.code_insight.lookup.element_renderer.CallDefinitionClause as CallDefinitionClauseRenderer
import org.elixir_lang.code_insight.lookup.element_renderer.Callback as CallbackRenderer
import org.elixir_lang.code_insight.lookup.element_renderer.Definition as DefinitionRenderer
import org.elixir_lang.code_insight.completion.insert_handler.QualifiedName
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.IndexOnly
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.admits
import org.elixir_lang.documentation.Documented
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.ElixirUsageQueries
import org.elixir_lang.model.psi.FunctionArityKeywordPair
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.module.isLibraryOnly
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.EExFunctionFrom

/**
 * What unqualified completion offers at [position], from what is visible there for [prefix], the name typed in it up to
 * the caret: a [captured] name without its call.
 */
@RequiresReadLock
fun unqualifiedLookupElements(position: Call, prefix: String): List<LookupElement> =
    unqualifiedLookupElements(CompletionPosition.OfCall(position, prefix), appendParentheses = !captured(position))

/**
 * What unqualified completion offers at [position], from what is visible there that [take]s, as the file's Elixir
 * spells it: each a call where [appendParentheses], else its name alone.
 */
@RequiresReadLock
fun unqualifiedLookupElements(
    position: CompletionPosition,
    appendParentheses: Boolean,
    take: (Visible) -> Boolean = { true }
): List<LookupElement> =
    unqualifiedLookupElements(
        offered(position).filter(take),
        appendParentheses,
        ElixirLanguageLevelResolver.languageLevelFor(position.element)
    )

/** What is visible at [position] that completion takes, marked or not. */
@RequiresReadLock
internal fun offered(position: CompletionPosition): List<Visible> =
    Resolved.visible(position, Feature.COMPLETION)

/** Whether this may be called with [arity] arguments: an arity it brings in, else one its declaration admits. */
internal fun Visible.callableWith(arity: Int): Boolean =
    importedArities?.let { arity in it } ?: declaration?.arity?.admits(arity) ?: true

/**
 * What unqualified completion offers from [visible]: one lookup for each name Elixir can write unquoted and what it
 * stands for ([eachOffered]). [appendParentheses] is `false` where the name is not a call, as in a capture. [level] is
 * the Elixir that reads the name. Of the names only the index gives, a project module's and one several modules define
 * rank above a library module's.
 */
@RequiresReadLock
fun unqualifiedLookupElements(
    visible: List<Visible>,
    appendParentheses: Boolean,
    level: ElixirLanguageLevel
): List<LookupElement> {
    ThreadingAssertions.assertReadAccess()

    val libraryOnly = HashMap<String, Boolean>()
    fun aboveLibraries(entry: Visible): Boolean =
        when (entry.indexOnly) {
            IndexOnly.SEVERAL_MODULES -> true
            IndexOnly.ONE_MODULE ->
                entry.head?.module
                    ?.let { module -> !libraryOnly.getOrPut(module) { isLibraryOnly(module, entry.element.project) } } == true
            null -> false
        }

    return eachOffered(visible.filter { callableUnqualified(it.lookupName, level) })
        .mapNotNull { entry ->
            lookupElement(entry, appendParentheses)
                ?.apply { putUserData(INDEX_ONLY, entry.indexOnly) }
                ?.let { if (aboveLibraries(entry)) PrioritizedLookupElement.withExplicitProximity(it, 1) else it }
        }
}

/**
 * The entry of [visible] each unqualified item is made from: the first of those that share something they stand for
 * ([standsFor]), as a definition's clauses do, and the definitions several modules get from one head.
 */
@RequiresReadLock
internal fun eachOffered(visible: List<Visible>): List<Visible> =
    visible
        .groupSharing(::standsFor)
        .map { it.first() }

/**
 * What [visible] stands for: its name at its element, and, for a source definition's clause, the function it is a clause
 * of, both there and in its module (its head's, else the module it is written in).
 */
@RequiresReadLock
private fun standsFor(visible: Visible): List<Any> {
    val clause = visible.declaration?.takeIf { (it.declared as? Declared.Source)?.form == Form.CLAUSE && visible.head?.placed != true }
    val identity = clause?.let { OfferedSignature.definitionOf(it, visible.head, visible.element) }
    val module = identity?.let { visible.head?.module ?: Documented.modular(visible.element, visible.head) }

    return listOfNotNull(
        Triple(visible.lookupName, visible.element, identity),
        module?.let { Triple(visible.lookupName, it, identity) },
    )
}

/** Whether [typed] starts [name] as completion's matcher reads it ([readAs]). */
@RequiresReadLock
internal fun startsWithTyped(name: String, typed: String, element: PsiElement): Boolean =
    readAs(name, element) { it.startsWith(typed) }

/** Whether [typed] is [name] as completion's matcher reads it ([readAs]). */
@RequiresReadLock
internal fun isTyped(name: String, typed: String, element: PsiElement): Boolean =
    readAs(name, element) { it == typed }

/**
 * Whether [test] takes [name] as completion's matcher reads it: [name] itself, or, for a non-ASCII name, any of the
 * [ElixirUsageQueries.lookupStrings] its item matches by at [element].
 */
@RequiresReadLock
private inline fun readAs(name: String, element: PsiElement, test: (String) -> Boolean): Boolean =
    test(name) || (!IOUtil.isAscii(name) && ElixirUsageQueries.lookupStrings(name, element).any(test))

/** A name [level]'s Elixir can write only quoted is not offered unqualified. */
fun callableUnqualified(name: String, level: ElixirLanguageLevel): Boolean =
    InspectAtom.classify(name, level) != InspectAtom.Class.OTHER

private fun lookupElement(visible: Visible, appendParentheses: Boolean): LookupElement? =
    builder(visible, visible.element)?.let {
        if (appendParentheses) it.withInsertHandler(CallDefinitionClauseInsertHandler.at(arity(visible))) else it
    }

/**
 * What completion offers at [position] after a qualifier, from what is visible there that [take]s: one lookup for each
 * entry, including a name Elixir can write only quoted, written by [insertHandler]. The lookup points into the file
 * being edited, not into completion's copy of it.
 */
@RequiresReadLock
fun qualifiedLookupElements(
    position: CompletionPosition,
    insertHandler: QualifiedName,
    take: (Visible) -> Boolean = { true }
): List<LookupElement> {
    ThreadingAssertions.assertReadAccess()

    return offered(position).filter(take).mapNotNull { visible ->
        builder(visible, visible.element.inOriginalFile())?.withInsertHandler(insertHandler)
    }
}

/**
 * Each name and arity of [visible], with the first that has it: the arities an `import` brings in, else those its
 * declaration lists, so none where its arity is open.
 */
internal fun eachArity(visible: List<Visible>): Map<NameArity, Visible> =
    visible
        .flatMap { entry ->
            val arities = entry.importedArities ?: entry.declaration?.arity?.listing()?.arities.orEmpty()

            entry.name?.let { name -> arities.map { NameArity(name, it) to entry } }.orEmpty()
        }
        .distinctBy { (nameArity, _) -> nameArity }
        .toMap()

/** What completion offers for [visible] in a list of `name: arity`: its name as a key, then [arity]. */
@RequiresReadLock
internal fun nameArityLookupElement(visible: Visible, arity: Arity, level: ElixirLanguageLevel): LookupElement {
    val name = visible.lookupName
    val element = visible.element.inOriginalFile()

    return LookupElementBuilder.create(NameArity(name, arity), name)
        .withPsiElement(element)
        .withIcon(Icons.CALL_DEFINITION)
        .withPresentableText("${InspectAtom.spelling(name, InspectAtom.Form.KEY, level)}: $arity")
        .withLookupStrings(ElixirUsageQueries.lookupStrings(name, element))
        .withInsertHandler(NameArityInsertHandler(arity))
}

/** Inserts a name as an entry's key, then [arity], in place of the one the entry already has. */
private class NameArityInsertHandler(private val arity: Arity) : InsertHandler<LookupElement> {
    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        KeywordKeyInsertHandler(arity.toString()).handleInsert(context, item)
        context.commitDocument()

        val entry = context.file.findElementAt(context.startOffset)?.let(FunctionArityKeywordPair::at) ?: return
        val written = entry.pair.keywordValue.textRange
        if (entry.arity != arity) {
            context.document.replaceString(written.startOffset, written.endOffset, arity.toString())
        }
    }
}

private fun builder(visible: Visible, element: PsiElement): LookupElementBuilder? {
    val name = visible.lookupName
    if (visible.indexOnly == IndexOnly.SEVERAL_MODULES) {
        // No PSI, so no module's definition is read as the name's.
        return LookupElementBuilder.create(name)
            .withIcon(Icons.CALL_DEFINITION)
            .bold()
            .withLookupStrings(ElixirUsageQueries.lookupStrings(name, element))
    }
    val head = visible.head
    // A placed head is a clause of its function, whose signature its clauses give.
    val placed = head?.placed == true
    val form = if (placed) Form.CLAUSE else when (val declared = visible.declaration?.declared) {
        is Declared.Compiled -> if (declared.contract) Form.CALLBACK else Form.CLAUSE
        is Declared.Source -> declared.form
        null -> (visible.element as? Call)?.let(DeclaringForm::syntacticForm)
    } ?: return null
    val signature = visible.declaration?.let { OfferedSignature(it, head, form) }

    val shown = LookupElementBuilder.createWithSmartPointer(name, element).withRenderer(renderer(form, name, placed)).let {
        if (form == Form.EXCEPTION) it else it.withLookupStrings(ElixirUsageQueries.lookupStrings(name, element))
    }
    signature ?: return shown

    // Only the rows shown read the signature, each once, in the background; a callback's shows its spec head instead.
    val item = if (form == Form.CALLBACK) shown else shown.withExpensiveRenderer(renderer(form, name, placed, signature::parameters))

    return item.apply { putUserData(CallDefinitionClauseInsertHandler.SIGNATURE, signature) }
}

/**
 * How a definition of [form] named [name] is shown, with the [parameters] given for its element where it shows any. A
 * [placed] head's element writes no head naming it, so no form's renderer reads it.
 */
private fun renderer(
    form: Form,
    name: String,
    placed: Boolean,
    parameters: (PsiElement) -> List<String>? = { null },
): LookupElementRenderer<LookupElement> =
    if (placed) DefinitionRenderer(name, bold = true, parameters = parameters) else when (form) {
        Form.CLAUSE -> CallDefinitionClauseRenderer(name, parameters)
        Form.CALLBACK -> CallbackRenderer(name)
        Form.DELEGATION ->
            DefinitionRenderer(name, bold = true, { Delegation.fromCall(it)?.presentation }, parameters)
        Form.EEX_FUNCTION_FROM ->
            DefinitionRenderer(name, bold = true, { EExFunctionFrom.fromCall(it)?.children?.firstOrNull()?.presentation }, parameters)
        Form.EXCEPTION, Form.GENERATOR_EMBED -> DefinitionRenderer(name, parameters = parameters)
    }

/** The highest arity the `import` brings in, else the declared maximum; `null` where the arities are not closed. */
private fun arity(visible: Visible): Arity? =
    visible.importedArities?.maxOrNull() ?: visible.declaration?.arity?.arityInterval()?.maximum

/**
 * [CompletionUtil.getOriginalOrSelf] hands back the copy rather than null when it cannot map, so a lookup
 * element built from its result silently pins the throwaway file. It fails two ways here: the declaration
 * enclosing the caret has a same-class node that runs past the translated end, and one the trailing dot
 * swallowed has no node of its own at all.
 */
internal fun PsiElement.inOriginalFile(): PsiElement {
    val mapped = CompletionUtil.getOriginalOrSelf(this)
    val copyFile = mapped.containingFile ?: return mapped

    if (copyFile.isPhysical) return mapped

    val startOffset = mapped.textRange?.startOffset ?: return mapped
    val originalLeaf = copyFile.findElementAt(startOffset)
        ?.let(CompletionUtil::getOriginalOrSelf)
        ?.takeIf { it.containingFile?.isPhysical == true }
        ?: return mapped
    val originalOffset = originalLeaf.textRange.startOffset

    val sameClass = generateSequence(originalLeaf) { it.parent }
        .takeWhile { it !is PsiFile }
        .firstOrNull { mapped.javaClass.isInstance(it) && it.textRange?.startOffset == originalOffset }

    return sameClass ?: originalLeaf
}
