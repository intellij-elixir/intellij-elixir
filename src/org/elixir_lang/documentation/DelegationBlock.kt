package org.elixir_lang.documentation

import com.intellij.codeInsight.documentation.DocumentationManagerProtocol.PSI_ELEMENT_PROTOCOL
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.structure_view.element.Delegation

/**
 * What documentation of a function shows for the delegation a use reached it through, when the delegation has no `@doc`
 * of its own to show instead: each function of the name in its module, with the functions a delegation delegates to, or
 * its own `@doc` where it writes one.
 */
internal object DelegationBlock {
    /**
     * A function's [module] and [heading], with a head for each of its declarations, and the `Target.name/arity` of each
     * function it delegates to; a delegation that writes an `@doc` of its own, as [writesDoc] says, shows no target.
     * [own] is what its module says of it: that doc, its deprecation and the callbacks it implements.
     */
    class Entry(val module: String?, val heading: FetchedDocs.Heading, val targets: List<String>, val own: FetchedDocs.FunctionOrMacroDocumentation?)

    /**
     * The [head] of [delegation] a use reached, and what the step prefers at it, read once for the block and the arity;
     * [index] is the index name of the module that holds it when it is known, [inside] whether the use is in that
     * module, and [found] the use's find of it, where a use reached it.
     */
    class Reached(val delegation: Call, val head: PsiElement?, val index: String?, val inside: Boolean, val found: Found?) {
        val preferred: Preferred? by lazy(LazyThreadSafetyMode.NONE) { Documented.headed(head) }

        /** [other], a delegation the block lists, as reached with this one. */
        fun with(other: SourceFileDocsHelper.Written): Reached =
            if (other.head == head) this else Reached(other.call, other.head, index, inside, other.found)
    }

    /**
     * The delegation [reached] and the other functions of its name in its module, ascending by arity,
     * as many as the arities card lists, each as the card groups its declarations: from outside the module (not
     * [Reached.inside]) not one marked `@doc false`. [Reached.index] names the module that holds them,
     * which a delegation a `use` injects does not write in its `quote`. [hasDocs] is whether a find has docs at an arity:
     * where what a delegation delegates to does, no callback's docs stand in for its own.
     */
    @RequiresReadLock
    fun of(reached: Reached, hasDocs: (Found, Int?) -> Boolean): List<Entry> {
        val module = reached.index?.let(Module::inspect)
        val delegation = reached.delegation

        val listing = SourceFileDocsHelper.listedGroups(delegation, remote = !reached.inside, reached.found)

        return listing.functions
            .map { function ->
                val linked = function.filter(SourceFileDocsHelper.Written::linksTargets).map(reached::with)
                val documentation = listing.linkedDocs(function) { linked.any { targetHasDocs(it, hasDocs) } }

                Entry(module, documentation.copy(titles = listing.titles(function)).heading, linked.flatMap(::targets).distinct(), documentation)
            }
            .ifEmpty {
                val attributes = DeclarationAttributes.of(delegation)
                val declaration = reached.found?.candidate?.declaration
                    ?: SourceFileDocsHelper.declaredFunction(delegation, Form.DELEGATION)?.declaration
                val documentation = attributes.documentation(module, headOf(delegation, reached.head), listOfNotNull(declaration))
                val writes = attributes.writesDoc

                listOf(Entry(module, documentation.heading, if (writes) emptyList() else targets(reached).distinct(), documentation.takeIf { writes }))
            }
    }

    /** The [head] a delegation written alone shows, after its keyword and with the name Elixir gives it. */
    @RequiresReadLock
    private fun headOf(delegation: Call, head: PsiElement?): String? {
        val headName = UseSymbols.headUse(head)?.second?.name
        val written = if (head != null && headName != null) SourceFileDocsHelper.spelled(head, headName) else head?.text.orEmpty()

        return SourceFileDocsHelper.keyworded(delegation, written)
    }

    /**
     * The arity [element], which [reached] reaches, is called at: the arity the delegation nearest it on the way passes
     * on, at its head that reaches [element], which fills in the defaults of a call written at a lower one.
     */
    @RequiresReadLock
    fun passedTo(reached: Reached, element: PsiElement): Int? {
        val delegation = reached.delegation
        val head = reached.head
        val preferred = reached.preferred ?: return null
        val nearest = preferred.admittedDelegatedTo
            .firstOrNull { it.element == element }
            ?.via
            ?.lastOrNull { Delegation.`is`(it) }
            ?.takeUnless { it == delegation }
            ?: return passed(head, preferred)

        return DeclaringForm.heads(nearest, Form.DELEGATION).firstNotNullOfOrNull { nearestHead ->
            Documented.headed(nearestHead)
                ?.takeIf { Documented.reaches(it, element) }
                ?.let { passed(nearestHead, it) }
        }
    }

    /** The arity a delegation's [head] calls its targets at, [preferred] being what the step prefers at that head. */
    @RequiresReadLock
    private fun passed(head: PsiElement?, preferred: Preferred): Int? =
        UseSymbols.headUse(head)?.let { (_, use) -> UseSymbols.passed(preferred, use) }

    /** Whether what documents the function [reached] delegates to, past any delegation on the way, has docs, as [hasDocs] says. */
    @RequiresReadLock
    private fun targetHasDocs(reached: Reached, hasDocs: (Found, Int?) -> Boolean): Boolean {
        val targets = reached.preferred?.admittedDelegatedTo.orEmpty()
        val documented = Documented.documented(targets) ?: return false
        val target = targets.first { it.element == documented }

        return hasDocs(target, passedTo(reached, documented))
    }

    /** The `Target.name/arity` of each function [reached] delegates to. */
    @RequiresReadLock
    private fun targets(reached: Reached): List<String> {
        val preferred = reached.preferred ?: return emptyList()
        val passed = passed(reached.head, preferred) ?: return emptyList()

        return preferred.directlyDelegatedTo.mapNotNull { target ->
            target.declaringModuleName()?.let { InspectAtom.functionName(Module.inspect(it), target.candidate.declaration.name, passed) }
        }
    }

    /** Appends each of [entries], with [appendOwn] writing its own docs, as written in its module. */
    fun appendTo(documentationHtml: StringBuilder, entries: List<Entry>, appendOwn: (FetchedDocs.FunctionOrMacroDocumentation, String?) -> Unit) {
        for (entry in entries) {
            documentationHtml.append(DocumentationMarkup.DEFINITION_START)
            entry.module?.let { documentationHtml.append("<i>module</i> <b>").append(StringUtil.escapeXmlEntities(it)).append("</b>\n") }
            entry.heading.appendTo(documentationHtml, link = null)
            documentationHtml.append(DocumentationMarkup.DEFINITION_END)
            entry.own?.let { appendOwn(it, entry.module) }

            for (target in entry.targets.map(StringUtil::escapeXmlEntities)) {
                documentationHtml
                    .append(DocumentationMarkup.CONTENT_START)
                    .append("Delegates to <a href=\"").append(PSI_ELEMENT_PROTOCOL).append(target).append("\"><code>").append(target)
                    .append("</code></a>.")
                    .append(DocumentationMarkup.CONTENT_END)
            }
        }
    }
}
