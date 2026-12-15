package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.psi.PsiElement
import org.elixir_lang.Icons
import org.elixir_lang.model.psi.protocol.ProtocolImplementation
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.call.Call

class Implementation : LineMarkerProvider {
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
        if (Implementation.`is`(call)) {
            val anchor = markerAnchor(call) ?: return null
            val targets: NotNullLazyValue<Collection<PsiElement>> = NotNullLazyValue.createValue {
                Implementation.protocols(call)
            }

            protocolsGutterIconBuilder()
                .setTargets(targets)
                .createLineMarkerInfo(anchor)
        } else if (
            DefinitionDeclaration.`is`(call) && enclosingModularMacroCall(call)?.let { Implementation.`is`(it) } == true
        ) {
            val anchor = markerAnchor(call) ?: return null
            val targets: NotNullLazyValue<Collection<PsiElement>> = NotNullLazyValue.createValue {
                ProtocolImplementation.memberElementsImplementedBy(call)
            }

            protocolsGutterIconBuilder()
                .setTargets(targets)
                .createLineMarkerInfo(anchor)
        } else {
            null
        }

    private fun protocolsGutterIconBuilder(): OffTheEdtGutterIconBuilder =
        OffTheEdtGutterIconBuilder(
            Icons.Implementation.GoToProtocols,
            SymbolRenderingInfo(),
            chooserTitle = { name, count -> "<html><body>Choose Protocols of <b>${name}</b> (${count} found)</body></html>" },
            findUsagesTitle = { name, _ -> "Protocols of $name" }
        )
}
