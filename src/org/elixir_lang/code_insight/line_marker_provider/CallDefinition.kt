package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzerSettings
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.SeparatorPlacement
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.areOfOneDefinition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.isOverriddenBefore
import org.elixir_lang.documentation.Comment
import org.elixir_lang.documentation.SourceFileDocsHelper
import org.elixir_lang.documentation.isDefinitionAttribute
import org.elixir_lang.documentation.takesDoc
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.writtenNameArityInterval
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.*
import org.elixir_lang.psi.impl.siblingExpressions
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.CallDefinitionSpecification.Companion.moduleAttributeNameArity

internal class CallDefinition : LineMarkerProvider {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // LineMarkerProvider contract: only return info for leaf elements
        if (element.firstChild != null) return null
        if (!daemonCodeAnalyzerSettings.SHOW_METHOD_SEPARATORS) return null

        val parent = element.parent

        // Leaf is IDENTIFIER_TOKEN inside an @-attribute's atIdentifier
        if (parent != null && element.node.elementType == ElixirTypes.IDENTIFIER_TOKEN) {
            val grandparent = parent.parent
            if (grandparent is AtUnqualifiedNoParenthesesCall<*>) {
                // Verify this is the expected leaf anchor for the attribute
                val expectedLeaf = grandparent.atIdentifier.node
                    .findChildByType(ElixirTypes.IDENTIFIER_TOKEN) as? LeafPsiElement
                if (element == expectedLeaf) {
                    // Two candidate leaf shapes share this one Frankenstein-injection guard - narrow to
                    // the specific leaf each shape anchors on before paying for it, like the other two
                    // line-marker providers do for their one shape.
                    if (isDocumentationSample(element)) return null

                    return getLineMarkerInfo(grandparent)
                }
            }
        }

        // Leaf is the marker anchor of a Call (function name identifier).
        // markerAnchor(call) places the leaf at most 2 levels below the Call
        // (Call -> functionNameElement -> IDENTIFIER_TOKEN), so we bound the search.
        val call = generateSequence(parent) { it.parent }
            .take(2)
            .filterIsInstance<Call>()
            .firstOrNull()

        if (call != null && CallDefinitionClause.`is`(call) && element == markerAnchor(call)) {
            if (isDocumentationSample(element)) return null

            return getLineMarkerInfo(call)
        }

        return null
    }

    private val daemonCodeAnalyzerSettings: DaemonCodeAnalyzerSettings = DaemonCodeAnalyzerSettings.getInstance()
    private val editorColorsManager: EditorColorsManager = EditorColorsManager.getInstance()

    private fun callDefinitionSeparator(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>
    ): LineMarkerInfo<*>? {
        val leafPsiElement = atUnqualifiedNoParenthesesCall
            .atIdentifier
            .node
            .findChildByType(ElixirTypes.IDENTIFIER_TOKEN) as? LeafPsiElement

        return leafPsiElement?.let(::callDefinitionSeparator)
    }

    private fun callDefinitionSeparator(call: Call): LineMarkerInfo<*>? =
        markerAnchor(call)?.let(::callDefinitionSeparator)

    private fun callDefinitionSeparator(psiElement: PsiElement): LineMarkerInfo<*> =
        LineMarkerInfo(
            psiElement,
            psiElement.textRange
        ).apply {
            separatorColor = editorColorsManager.globalScheme.getColor(CodeInsightColors.METHOD_SEPARATORS_COLOR)
            separatorPlacement = SeparatorPlacement.TOP
        }

    /**
     * The separator stands above the first of what is written for a definition, its `@doc`s, `@spec`s and clauses, or above
     * the topmost of the other attributes the definition takes, where those are above that.
     */
    private fun getLineMarkerInfo(attribute: AtUnqualifiedNoParenthesesCall<*>): LineMarkerInfo<*>? {
        val led = if (isDocOrSpec(attribute)) {
            attribute
        } else {
            attribute
                .takeIf(::isDefinitionAttribute)
                ?.siblingExpressions(forward = true, withSelf = false)
                ?.firstOrNull { !isOther(it) }
                ?.takeIf { it is AtUnqualifiedNoParenthesesCall<*> && isDocOrSpec(it) || it is Call && CallDefinitionClause.`is`(it) }
        }

        return attribute
            .takeIf { led is Call && isFirstOfItsDefinition(led) && topmost(led) == attribute }
            ?.let(::callDefinitionSeparator)
    }

    private fun getLineMarkerInfo(clause: Call): LineMarkerInfo<*>? =
        clause.takeIf { isFirstOfItsDefinition(it) && topmost(it) == it }?.let(::callDefinitionSeparator)

    private fun isDocOrSpec(attribute: AtUnqualifiedNoParenthesesCall<*>): Boolean =
        moduleAttributeName(attribute).let { it == "@doc" || it == "@spec" }

    /** Whether [element] is an attribute that may stand among a definition's: no `@doc` or `@spec`, and nothing that takes a `@doc`. */
    @RequiresReadLock
    private fun isOther(element: PsiElement): Boolean =
        element is AtUnqualifiedNoParenthesesCall<*> && !isDocOrSpec(element) && !takesDoc(element)

    /** The topmost attribute of the definition [first] is the first of, down to [first] itself. */
    @RequiresReadLock
    private fun topmost(first: Call): Call =
        first.siblingExpressions(forward = false, withSelf = false)
            .takeWhile(::isOther)
            .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
            .lastOrNull(::isDefinitionAttribute)
            ?: first

    /** Whether nothing above [element], a `@doc`, a `@spec` or a clause, is written for the definition it is. */
    @RequiresReadLock
    private fun isFirstOfItsDefinition(element: Call): Boolean {
        val above = element.siblingExpressions(forward = false, withSelf = false)
            .firstOrNull { !isOther(it) }
            ?.let { it as? AtUnqualifiedNoParenthesesCall<*> }
            ?.takeIf(::isDocOrSpec)
        val belowDoc = above != null && moduleAttributeName(above) == "@doc"

        return when {
            element !is AtUnqualifiedNoParenthesesCall<*> ->
                isFirstClause(element) && !belowDoc && (above == null || !specifies(above, element))
            moduleAttributeName(element) == "@doc" -> !belowDoc && (above == null || !areOfOneFunction(element, above))
            // Its arity alone doesn't say which definition above a `@spec` of a computed name is of.
            above == null && CallDefinitionSpecification.writtenName(element) == null -> true
            above == null -> definitionsAbove(element).let { it.isEmpty() || !CallDefinitionSpecification.specifies(element, it) }
            belowDoc -> !areOfOneFunction(above, element)
            else -> !specifyOneFunction(above, element)
        }
    }

    @RequiresReadLock
    private fun isFirstClause(clause: Call): Boolean {
        val state = ResolveState.initial()
        val previous = previousCallDefinitionClause(clause)
            ?.let { previous -> writtenNameArityInterval(previous, state)?.let { previous to it } }
            ?: return true

        return writtenNameArityInterval(clause, state)?.let { areOfOneDefinition(previous, clause to it) } != true
    }

    /**
     * What the definitions above [spec] in its module declare, but those of its name that a `defoverridable` above it takes
     * and those of no readable name.
     */
    @RequiresReadLock
    private fun definitionsAbove(spec: AtUnqualifiedNoParenthesesCall<*>): List<Declaration> {
        val offset = spec.textRange.startOffset
        val name = CallDefinitionSpecification.writtenName(spec)

        return CallDefinitionClause.enclosingModularMacroCall(spec)
            ?.let(::namedDeclarations)
            .orEmpty()
            // Not `textOffset`, which reads the definition's name.
            .takeWhile { (definition, _) -> definition.textRange.startOffset < offset }
            .filterNot { (definition, declaration) ->
                declaration.name == name && declaration.nameArityInterval()?.let { isOverriddenBefore(definition, it, spec) } == true
            }
            .map { (_, declaration) -> declaration }
    }

    /**
     * What each definition of [modular] declares where its name can be read, in source order. The expander may give a
     * definition another form with no PSI change, so it is kept until [ProjectModules.heldAnswers] moves.
     */
    @RequiresReadLock
    private fun namedDeclarations(modular: Call): List<Pair<Call, Declaration>> =
        CachedValuesManager.getCachedValue(modular) {
            val declarations = CallDefinitionClause.modularChildCalls(modular).flatMap { definition ->
                SourceFileDocsHelper.functionForm(definition)
                    ?.let { Declarations.of(it, definition, ResolveState.initial()) }
                    .orEmpty()
                    .mapNotNull { it.declaration }
                    .map { definition to it }
            }

            CachedValueProvider.Result.create(
                declarations,
                ProjectModules.getInstance(modular.project).heldAnswers,
                // A non-physical file's edits do not move the project's count.
                modular.containingFile
            )
        }

    /**
     * Whether [spec], a `@spec`, specifies the function that [doc], a `@doc`, is for; `true` where that isn't known, as
     * nothing beneath takes the doc, or a call that may define the function specified, as an unknown macro's, comes first.
     */
    @RequiresReadLock
    private fun areOfOneFunction(doc: AtUnqualifiedNoParenthesesCall<*>, spec: AtUnqualifiedNoParenthesesCall<*>): Boolean {
        val owner = Comment(doc).owner as? Call ?: return true
        val between = doc.siblingExpressions(forward = true, withSelf = false).takeWhile { it != owner }

        return specifies(spec, owner) || between.any { it !is AtUnqualifiedNoParenthesesCall<*> }
    }

    /**
     * Whether [first] and [second], each a `@spec`, specify one function: they write one name and arity, or both specify
     * one declaration of the nearest definition that either specifies, below them before above. Where neither specifies
     * one, whether they write one name. Two names that can be read are of one function only where they are one name, and
     * then a declaration whose name can't be read says nothing of it.
     */
    @RequiresReadLock
    private fun specifyOneFunction(first: AtUnqualifiedNoParenthesesCall<*>, second: AtUnqualifiedNoParenthesesCall<*>): Boolean {
        val firstWritten = moduleAttributeNameArity(first)
        val secondWritten = moduleAttributeNameArity(second)
        if (firstWritten != null && firstWritten == secondWritten) return true

        val names = listOfNotNull(CallDefinitionSpecification.writtenName(first), CallDefinitionSpecification.writtenName(second))
        if (names.distinct().size == 2) return false

        val named = names.size == 2
        val specified = (second.siblingExpressions(forward = true, withSelf = false) + first.siblingExpressions(forward = false, withSelf = false))
            .filterIsInstance<Call>()
            .map { definition -> declared(definition).orEmpty().filter { !named || it.declaration != null } }
            .firstOrNull { declared -> declared.any { specifies(first, it) || specifies(second, it) } }

        return specified?.any { specifies(first, it) && specifies(second, it) }
            ?: (named || firstWritten != null && firstWritten.name == secondWritten?.name)
    }

    /** Whether [spec], a `@spec`, specifies the function [definition] defines; `false` where it defines none, as a callback. */
    @RequiresReadLock
    private fun specifies(spec: AtUnqualifiedNoParenthesesCall<*>, definition: Call): Boolean =
        declared(definition)?.let { declared -> declared.isEmpty() || declared.any { specifies(spec, it) } } ?: false

    @RequiresReadLock
    private fun specifies(spec: AtUnqualifiedNoParenthesesCall<*>, declared: Declarations.Spelled): Boolean =
        declared.declaration
            ?.let { CallDefinitionSpecification.specifies(spec, listOf(it)) }
            ?: CallDefinitionSpecification.specifies(spec, emptyList(), listOf(declared.arity))

    /** What [definition] declares, at the arities its function's defaults give; `null` where it defines no function, as a callback. */
    @RequiresReadLock
    private fun declared(definition: Call): List<Declarations.Spelled>? =
        SourceFileDocsHelper.functionForm(definition)?.let { form ->
            FunctionSymbol.arityClauses(definition).flatMap { Declarations.of(form, it, ResolveState.initial()) }
        }

    private fun previousCallDefinitionClause(call: Call): Call? =
        call.siblingExpressions(forward = false, withSelf = false)
            .filterIsInstance<Call>()
            .firstOrNull(CallDefinitionClause::`is`)
}
