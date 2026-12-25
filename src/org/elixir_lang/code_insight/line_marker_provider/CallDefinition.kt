package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzerSettings
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.SeparatorPlacement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveState
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.documentation.Comment
import org.elixir_lang.documentation.SourceFileDocsHelper
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.writtenNameArityInterval
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.*
import org.elixir_lang.psi.impl.siblingExpression
import org.elixir_lang.psi.impl.siblingExpressions
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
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
                            // the previous spec is part of the group where it is that of the function the doc is for
                            !areOfOneFunction(atUnqualifiedNoParenthesesCall, previousModuleAttribute)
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
                    firstInGroup = !areOfOneFunction(previousModuleAttribute, atUnqualifiedNoParenthesesCall)
                } else if (previousModuleAttributeName == "@spec") {
                    firstInGroup = !specifyOneFunction(previousModuleAttribute, atUnqualifiedNoParenthesesCall)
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
            val previousCallDefinitionClause = previousCallDefinitionClause(call)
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
                        firstClause = !specifies(previousModuleAttributeDefinition, call)
                    }
                }
            }

            if (firstClause) {
                lineMarkerInfo = callDefinitionSeparator(call)
            }
        }

        return lineMarkerInfo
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
