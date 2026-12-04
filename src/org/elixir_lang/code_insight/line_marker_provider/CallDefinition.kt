package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzerSettings
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.SeparatorPlacement
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveState
import com.intellij.psi.impl.source.tree.LeafPsiElement
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.writtenNameArityInterval
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.*
import org.elixir_lang.psi.impl.siblingExpression
import org.elixir_lang.structure_view.element.CallDefinitionSpecification.Companion.moduleAttributeNameArity
import org.elixir_lang.structure_view.element.CallDefinitionSpecification.Companion.specification
import org.elixir_lang.structure_view.element.CallDefinitionSpecification.Companion.specificationType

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

    private fun getLineMarkerInfo(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>): LineMarkerInfo<*>? {
        var lineMarkerInfo: LineMarkerInfo<*>? = null

        val moduleAttributeName = moduleAttributeName(atUnqualifiedNoParenthesesCall)

        if (moduleAttributeName == "@doc") {
            val firstInGroup =
                atUnqualifiedNoParenthesesCall
                    .siblingExpression(PREVIOUS_SIBLING)
                    .let { it as? AtUnqualifiedNoParenthesesCall<*> }
                    ?.let { previousModuleAttribute ->
                        val previousModuleAttributeName = moduleAttributeName(previousModuleAttribute)

                        if (previousModuleAttributeName == "@spec") {
                            moduleAttributeNameArity(previousModuleAttribute)?.let { moduleAttributeNameArity ->
                                siblingCallDefinitionClause(
                                    atUnqualifiedNoParenthesesCall,
                                    NEXT_SIBLING
                                )?.let { nextSiblingCallDefinitionClause ->
                                    writtenNameArityInterval(
                                        nextSiblingCallDefinitionClause,
                                        ResolveState.initial()
                                    )?.let { nameArityInterval ->
                                        val arityInterval = nameArityInterval.arityInterval

                                        if (moduleAttributeNameArity.arity in arityInterval) {
                                            // the previous spec is part of the group
                                            false
                                        } else {
                                            null
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        }
                    }
                    ?: true

            if (firstInGroup) {
                lineMarkerInfo = callDefinitionSeparator(atUnqualifiedNoParenthesesCall)
            }
        } else if (moduleAttributeName == "@spec") {
            val previousExpression = atUnqualifiedNoParenthesesCall.siblingExpression(PREVIOUS_SIBLING)
            var firstInGroup = true

            if (previousExpression is AtUnqualifiedNoParenthesesCall<*>) {
                val previousModuleAttribute = previousExpression as AtUnqualifiedNoParenthesesCall<*>?
                val previousModuleAttributeName = moduleAttributeName(previousModuleAttribute!!)

                if (previousModuleAttributeName == "@doc") {
                    firstInGroup = false
                } else if (previousModuleAttributeName == "@spec") {
                    val moduleAttributeNameArity = moduleAttributeNameArity(atUnqualifiedNoParenthesesCall)

                    if (moduleAttributeNameArity != null) {
                        moduleAttributeNameArity(previousModuleAttribute)?.let { previousModuleAttributeNameArity ->
                            // name match, now check if the arities match.
                            if (moduleAttributeNameArity.name == previousModuleAttributeNameArity.name) {
                                val moduleAttributeArity = moduleAttributeNameArity.arity
                                val previousModuleAttributeArity = previousModuleAttributeNameArity.arity

                                if (moduleAttributeArity == previousModuleAttributeArity) {
                                    /* same arity with different pattern is same function, so the previous @spec should
                                       check if it is first because this one isn't */
                                    firstInGroup = false
                                } else {
                                    /* same name, but different arity needs to determine if the call definition has an
                                       arity range. */
                                    specification(atUnqualifiedNoParenthesesCall)?.let { specificationType(it) }?.let { type ->
                                        val resolvedCalls = resolvedSpecificationCallDefinitionClauses(type)

                                        if (resolvedCalls.isNotEmpty()) {
                                            firstInGroup = resolvedCalls.none { resolved ->
                                                writtenNameArityInterval(
                                                    resolved,
                                                    ResolveState.initial()
                                                )?.let { (_, resolvedArityRange) ->
                                                    // the current @spec and the previous @spec apply to the same call definition clause
                                                    moduleAttributeArity in resolvedArityRange && previousModuleAttributeArity in resolvedArityRange
                                                } ?: false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val type = specification(atUnqualifiedNoParenthesesCall)?.let { specificationType(it) }

                type?.reference?.let { it as? PsiPolyVariantReference }?.let { reference ->
                    val resolveResults = reference.multiResolve(false)
                    val containingFile = type.containingFile

                    firstInGroup = resolveResults.mapNotNull { it.element }.none { element ->
                        element.containingFile == containingFile && element.textOffset < type.textOffset
                    }
                }
            }

            if (firstInGroup) {
                lineMarkerInfo = callDefinitionSeparator(atUnqualifiedNoParenthesesCall)
            }
        }

        return lineMarkerInfo
    }

    private fun getLineMarkerInfo(call: Call): LineMarkerInfo<*>? {
        var lineMarkerInfo: LineMarkerInfo<*>? = null

        if (CallDefinitionClause.`is`(call)) {
            val previousCallDefinitionClause = siblingCallDefinitionClause(call, PREVIOUS_SIBLING)
            val state = ResolveState.initial()
            var firstClause = previousCallDefinitionClause == null ||
                writtenNameArityInterval(call, state).let {
                    it == null || it != writtenNameArityInterval(previousCallDefinitionClause, state)
                }

            if (firstClause) {
                val previousExpression = previousSiblingExpression(call)

                if (previousExpression is AtUnqualifiedNoParenthesesCall<*>) {
                    val previousModuleAttributeDefinition = previousExpression as AtUnqualifiedNoParenthesesCall<*>?
                    val moduleAttributeName = moduleAttributeName(previousModuleAttributeDefinition!!)

                    if (moduleAttributeName == "@doc") {
                        firstClause = false
                    } else if (moduleAttributeName == "@spec") {
                        val callNameArityRange = writtenNameArityInterval(call, state)

                        if (callNameArityRange != null) {
                            val specNameArity = moduleAttributeNameArity(previousModuleAttributeDefinition)

                            if (specNameArity != null) {
                                val specArity = specNameArity.arity
                                val callArityInterval = callNameArityRange.arityInterval

                                firstClause = specArity !in callArityInterval
                            }
                        }
                    }
                }
            }

            if (firstClause) {
                lineMarkerInfo = callDefinitionSeparator(call)
            }
        }

        return lineMarkerInfo
    }

    private fun siblingCallDefinitionClause(
        element: PsiElement,
        function: Function1<PsiElement, PsiElement>
    ): Call? {
        var expression: PsiElement? = element
        var siblingCallDefinitionClause: Call? = null

        while (expression != null) {
            expression = expression.siblingExpression(function)

            if (expression is Call && CallDefinitionClause.`is`(expression)) {
                siblingCallDefinitionClause = expression
                break
            }
        }

        return siblingCallDefinitionClause
    }

    @Suppress("UnstableApiUsage")
    private fun resolvedSpecificationCallDefinitionClauses(type: Call): List<Call> {
        val bySymbol = PsiSymbolReferenceService.getService()
            .getReferences(type)
            .flatMap { it.resolveReference() }
            .filterIsInstance<FunctionSymbol>()
            .mapNotNull { symbol ->
                val elementAtRange = symbol.file.findElementAt(symbol.range.startOffset) ?: return@mapNotNull null
                generateSequence(elementAtRange) { it.parent }
                    .filterIsInstance<Call>()
                    .firstOrNull { CallDefinitionClause.`is`(it) }
            }

        if (bySymbol.isNotEmpty()) return bySymbol.distinct()

        // Keep legacy fallback while line-marker grouping remains partially legacy.
        val reference = type.reference ?: return emptyList()
        return if (reference is PsiPolyVariantReference) {
            reference.multiResolve(false).mapNotNull { it.element as? Call }
        } else {
            listOfNotNull(reference.resolve() as? Call)
        }
    }
}
