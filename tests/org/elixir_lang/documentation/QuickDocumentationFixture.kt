package org.elixir_lang.documentation

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.lang.documentation.ide.IdeDocumentationTargetProvider
import com.intellij.lang.documentation.ide.impl.injectedThenHost
import com.intellij.model.Pointer
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.documentation.DocumentationData
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.platform.backend.documentation.impl.computeDocumentationBlocking
import com.intellij.platform.backend.documentation.impl.resolveLinkToTarget
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import junit.framework.TestCase.assertEquals
import org.elixir_lang.junit.readOnPooledThread

/**
 * Renders Quick Documentation for the fixture's caret exactly as pressing Ctrl+Q would, or returns
 * `null` when the IDE would show no documentation (no target resolved, or no docs for the resolved
 * target).
 *
 * Uses the v2 documentation-target API ([IdeDocumentationTargetProvider] +
 * [computeDocumentationBlocking]) - the same entry point the platform's own Quick Doc tests use
 * (e.g. Kotlin's `AbstractFirQuickDocTest`) - rather than the removed-for-`v2` `DocumentationManager`.
 *
 * An extension on the fixture rather than a method on [QuickDocumentationTestCase] so tests that
 * need a different base class - [org.elixir_lang.heex.reference.HeexHostTestCase], which enables
 * `~H` injection - can drive the same pipeline without duplicating it.
 */
@Suppress("UnstableApiUsage")
fun CodeInsightTestFixture.quickDocumentationAtCaret(project: Project): String? =
    documentationTargetAtCaret(project)?.let(::renderedDocumentation)

/** The documentation of each target Quick Documentation offers at the caret, `null` for one that has none. */
fun CodeInsightTestFixture.quickDocumentationsAtCaret(project: Project): List<String?> =
    documentationTargetsAtCaret(project).map(::renderedDocumentation)

/**
 * [quickDocumentationsAtCaret] asked as the popup asks in an injected fragment: in the injected file, else in its host.
 */
fun CodeInsightTestFixture.injectedQuickDocumentationsAtCaret(project: Project): List<String?> {
    val editor = editor
    val offset = editor.caretModel.offset

    return readOnPooledThread {
        injectedThenHost(project, editor, offset) { injectedEditor, file, injectedOffset ->
            IdeDocumentationTargetProvider.getInstance(project)
                .documentationTargets(injectedEditor, file, injectedOffset)
                .takeIf { it.isNotEmpty() }
        }.orEmpty()
    }.map(::renderedDocumentation)
}

/** Quick Documentation at the caret in [text], opened as [fileName]; empty where there is none. */
fun CodeInsightTestFixture.quickDocumentationIn(project: Project, fileName: String, text: String): String {
    configureByText(fileName, text)

    return quickDocumentationAtCaret(project).orEmpty()
}

/**
 * The documentation completion's popup shows for [lookupElement], as the platform asks for it: symbol targets, then
 * lookup-element targets, then the lookup's own PSI element.
 */
@Suppress("UnstableApiUsage")
fun CodeInsightTestFixture.quickDocumentationOf(project: Project, lookupElement: LookupElement): String? =
    documentationTargetOf(project, lookupElement)?.let(::renderedDocumentation)

/** The target the platform offers first for completion's popup on [lookupElement]. */
private fun CodeInsightTestFixture.documentationTargetOf(project: Project, lookupElement: LookupElement): DocumentationTarget? {
    val editor = editor
    val file = file

    // Off the EDT, as the popup asks.
    return readOnPooledThread {
        IdeDocumentationTargetProvider.getInstance(project).documentationTargets(editor, file, lookupElement).firstOrNull()
    }
}

/** The Ctrl+hover text for the target at the caret. */
@Suppress("OverrideOnly", "UnstableApiUsage")
fun CodeInsightTestFixture.documentationHintAtCaret(project: Project): String? =
    documentationTargetAtCaret(project)
        ?.let { target -> ReadAction.compute<String?, RuntimeException> { target.computeDocumentationHint() } }

/**
 * The documentation a click on the first of [urls] in the rendered documentation at the caret opens, as the platform follows
 * it: through the registered link handlers, not through a provider the test picks, each later url from the documentation
 * the one before opened. `null` when nothing is reached.
 */
@Suppress("UnstableApiUsage", "OverrideOnly")
fun CodeInsightTestFixture.followedLinkAtCaret(project: Project, vararg urls: String): String? =
    followedDocumentation(project, *urls)?.html

/** [followedLinkAtCaret], from the documentation completion's popup shows for [lookupElement]. */
fun CodeInsightTestFixture.followedLinkOf(project: Project, lookupElement: LookupElement, url: String): String? =
    documentationTargetOf(project, lookupElement)?.let { followed(it, url) }?.html

/** The anchor the documentation a click on [url] opens is scrolled to, or `null` when nothing is reached or it has none. */
@Suppress("UnstableApiUsage", "OverrideOnly")
fun CodeInsightTestFixture.followedAnchorAtCaret(project: Project, url: String): String? =
    followedDocumentation(project, url)?.anchor

@Suppress("UnstableApiUsage", "OverrideOnly")
private fun CodeInsightTestFixture.followedDocumentation(project: Project, vararg urls: String): DocumentationData? =
    documentationTargetAtCaret(project)?.let { followed(it, *urls) }

/** The documentation clicks on [urls] open, each in the documentation the one before opened, from [target]'s. */
@Suppress("UnstableApiUsage", "OverrideOnly")
private fun followed(target: DocumentationTarget, vararg urls: String): DocumentationData? {
    val pointer = pointerTo(target)
    val linked = runBlockingMaybeCancellable {
        urls.fold<String, Pointer<out DocumentationTarget>?>(pointer) { from, url -> from?.let { resolveLinkToTarget(it, url) } }
    } ?: return null

    return computeDocumentationBlocking(linked)
}

// DocumentationTarget is @ApiStatus.OverrideOnly, so calling createPointer() on the
// interface-typed target trips the OverrideOnly inspection. The call is unavoidable and
// sanctioned: it dispatches to the concrete platform target's override, and the @TestOnly
// helper's contract is `computeDocumentationBlocking(target.createPointer())` - the exact
// form the platform's own Quick Doc tests (Kotlin AbstractFirQuickDocTest, DevKit
// XmlDescriptorDocumentationProviderTest) use.
@Suppress("OverrideOnly", "UnstableApiUsage")
private fun renderedDocumentation(target: DocumentationTarget): String? =
    computeDocumentationBlocking(pointerTo(target))?.html

@Suppress("OverrideOnly", "UnstableApiUsage")
private fun pointerTo(target: DocumentationTarget): Pointer<out DocumentationTarget> =
    ReadAction.compute<Pointer<out DocumentationTarget>, RuntimeException> { target.createPointer() }

/** The anchor the documentation at the caret opens at, as the platform reads it from the rendered result. */
@Suppress("OverrideOnly", "UnstableApiUsage")
fun CodeInsightTestFixture.documentationAnchorAtCaret(project: Project): String? =
    documentationTargetAtCaret(project)?.let { computeDocumentationBlocking(pointerTo(it))?.anchor }

/** The entry of rendered [documentation] that [anchor] opens at: from its `id` to the next one, empty where it has no such `id`. */
fun anchoredEntry(documentation: String, anchor: String?): String =
    documentation.substringAfter("""id="$anchor"""", missingDelimiterValue = "").substringBefore("id=\"")

/** The anchors rendered [documentation]'s links point at, in order. */
fun linkedIds(documentation: String): List<String> =
    Regex("""href="#([^"]+)"""").findAll(documentation).map { it.groupValues[1] }.toList()

/** The header's links to [name]'s arities in rendered [documentation], in order: each arity with the parameters it shows. */
fun linkedHeads(documentation: String, name: String): List<Pair<String, String>> =
    Regex("""<a href="#arity-(\d)">${Regex.escape(name)}\(([^)]*)\)</a>""").findAll(documentation)
        .map { it.groupValues[1] to it.groupValues[2] }
        .toList()

/** The target the platform offers first at the caret. */
@Suppress("UnstableApiUsage")
fun CodeInsightTestFixture.documentationTargetAtCaret(project: Project): DocumentationTarget? =
    documentationTargetsAtCaret(project).firstOrNull()

private fun CodeInsightTestFixture.documentationTargetsAtCaret(project: Project): List<DocumentationTarget> {
    val editor = editor
    val file = file
    val offset = editor.caretModel.offset

    // Off the EDT, as the popup asks: a symbol's targets assert it.
    return readOnPooledThread {
        IdeDocumentationTargetProvider.getInstance(project).documentationTargets(editor, file, offset)
    }
}

/** [target] dereferenced from its pointer in a later read action, once [between] has run. */
@Suppress("OverrideOnly", "UnstableApiUsage")
fun dereferencedAfterPointerRoundTrip(target: DocumentationTarget, between: () -> Unit = {}): DocumentationTarget? {
    val pointer = pointerTo(target)

    between()

    return ReadAction.compute<DocumentationTarget?, RuntimeException> { pointer.dereference() }
}

/** [target]'s documentation after its pointer is dereferenced in a later read action, once [between] has run. */
@Suppress("OverrideOnly", "UnstableApiUsage")
fun renderedAfterPointerRoundTrip(target: DocumentationTarget, between: () -> Unit = {}): String? =
    dereferencedAfterPointerRoundTrip(target, between)?.let { computeDocumentationBlocking(pointerTo(it))?.html }

/** `Injecting`, whose `__using__` injects [clause], then `Using`, whose body is [local], called from outside as [call]. */
internal fun injectedUse(clause: String, local: String, call: String): String =
    """
    defmodule Injecting do
      defmacro __using__(_) do
        quote do
          CLAUSE
        end
      end
    end

    defmodule Using do
      LOCAL
    end

    defmodule Caller do
      def calls(x), do: CALL
    end
    """.trimIndent().replace("CLAUSE", clause).replace("LOCAL", local).replace("CALL", call)

/** That "Behaviors Implemented" in rendered [documentation] lists exactly [items], in order; with none it isn't shown. */
internal fun assertCallbacksListed(documentation: String, vararg items: String) {
    val listed = Regex("<li>(.*?)</li>")
        .findAll(documentation.substringAfter(IMPLEMENTED, missingDelimiterValue = ""))
        .map { it.groupValues[1] }
        .toList()

    assertEquals("Expected these callbacks listed, got: $documentation", items.toList(), listed)
    assertEquals("Expected the section only where a callback is listed, got: $documentation", items.isNotEmpty(), IMPLEMENTED in documentation)
}

/** [callback], a `Behaviour.name/arity`, as the list shows one that has docs to open. */
internal fun linkedCallback(callback: String): String = "<a href=\"psi_element://c:$callback\">${unlinkedCallback(callback)}</a>"

/** [callback], a `Behaviour.name/arity`, as the list shows one that has none. */
internal fun unlinkedCallback(callback: String): String = "<code>$callback</code>"

private const val IMPLEMENTED = "Behaviors Implemented"
