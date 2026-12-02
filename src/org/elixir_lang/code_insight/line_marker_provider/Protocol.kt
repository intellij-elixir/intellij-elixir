package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.CodeInsightBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import org.elixir_lang.Icons
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.model.psi.protocol.ProtocolImplementation
import org.elixir_lang.navigation.ElixirImplementationCellRenderer
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call

internal class Protocol : LineMarkerProvider {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // LineMarkerProvider contract: only return info for leaf elements
        if (element.firstChild != null) return null

        // Walk up from leaf to find the nearest enclosing Call.
        // markerAnchor(call) places the leaf at most 2 levels below the Call
        // (Call -> functionNameElement -> IDENTIFIER_TOKEN), so we bound the search.
        val call = generateSequence(element.parent) { it.parent }
            .take(2)
            .filterIsInstance<Call>()
            .firstOrNull()
            ?: return null

        // Verify this leaf is the marker anchor for the call
        if (element != markerAnchor(call)) return null
        if (isDocumentationSample(element)) return null

        return getLineMarkerInfo(call)
    }

    private fun getLineMarkerInfo(call: Call): LineMarkerInfo<*>? =
        if (Protocol.`is`(call)) {
            val anchor = markerAnchor(call) ?: return null
            val targets: NotNullLazyValue<Collection<PsiElement>> = NotNullLazyValue.createValue {
                val implementations = mutableListOf<PsiElement>()

                Protocol.processImplementations(call) { implementation ->
                    implementations.add(implementation)
                }

                implementations
            }

            implsGutterIconBuilder()
                .setTargets(targets)
                .createLineMarkerInfo(anchor)
        } else if (CallDefinitionClause.`is`(call)) {
            enclosingModularMacroCall(call)?.let { modularCall ->
                DefinitionDeclaration.of(call, ResolveState.initial())?.let { member ->
                    if (Protocol.`is`(modularCall)) {
                        val anchor = markerAnchor(call) ?: return null
                        val targets: NotNullLazyValue<Collection<PsiElement>> = NotNullLazyValue.createValue {
                            val implementations = mutableListOf<PsiElement>()

                            Protocol.processImplementations(modularCall) { defimpl ->
                                when (defimpl) {
                                    is Call ->
                                        for (defimplChild in CallDefinitionClause.modularChildCalls(defimpl)) {
                                            DefinitionDeclaration
                                                .of(defimplChild, ResolveState.initial())
                                                ?.let { implementer ->
                                                    if (ProtocolImplementation.implementedBy(member, implementer)) {
                                                        implementations.add(defimplChild)
                                                    }
                                                }
                                        }

                                    is BeamModule ->
                                        for (callDefinition in defimpl.callDefinitions()) {
                                            if (ProtocolImplementation.implementedBy(member, callDefinition.declaration())) {
                                                implementations.add(callDefinition)
                                            }
                                        }
                                }

                                true
                            }

                            implementations
                        }

                        implsGutterIconBuilder()
                            .setTargets(targets)
                            .createLineMarkerInfo(anchor)
                    } else {
                        null
                    }
                }
            }
        } else {
            null
        }

    // Render each implementing clause the same way as the Go To Implementation (Ctrl+Alt+B) popup
    // instead of the default location-string rows, which are too wide to be usable.
    private fun implsGutterIconBuilder(): NavigationGutterIconBuilder<PsiElement> =
        OffTheEdtGutterIconBuilder(
            Icons.Protocol.GoToImplementations,
            chooserTitle = { name, count -> CodeInsightBundle.message("goto.implementation.chooserTitle", name, count, "") },
            findUsagesTitle = { name, count -> CodeInsightBundle.message("goto.implementation.findUsages.title", name, count) }
        ).setCellRenderer { ElixirImplementationCellRenderer() }
}
