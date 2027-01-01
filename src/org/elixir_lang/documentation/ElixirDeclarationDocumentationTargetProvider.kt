package org.elixir_lang.documentation

import com.intellij.model.Pointer
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.createSmartPointer
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.config.Keys
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/**
 * Documentation at the name a declaration writes, which has no reference to document through, at each use wherever
 * [DocumentedAt.answeredAt] answers, at an alias Phoenix routes to a module ([DocumentedAt.routedModulesAt]), at a config
 * key that names a module, and in a template wherever [DocumentedAt.of] does. It answers nowhere else.
 */
internal class ElixirDeclarationDocumentationTargetProvider : DocumentationTargetProvider {
    override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> =
        DocumentedAt.leafAt(file, offset)?.takeIf { it.language.isKindOf(ElixirLanguage) }?.let { leaf ->
            DocumentedAt.routedModulesAt(leaf).mapNotNull { ElixirDocumentationTarget.of(it, leaf) }
                .ifEmpty { targetsAt(file, leaf) }
        }.orEmpty()

    private fun targetsAt(file: PsiFile, leaf: PsiElement): List<DocumentationTarget> {
        val named = DeclaringForm.named(leaf)

        return if (named != null && sourceFor(Feature.DOCUMENTATION).declaredForm(named.call) != null) {
            val documented = if (named.form == Form.DELEGATION) {
                PsiTreeUtil.getParentOfType(leaf, Call::class.java, false)?.let(::delegationHeadDocumented)
            } else {
                named.call
            }

            listOfNotNull(documented?.let { ElixirDocumentationTarget.of(it, leaf) })
        } else {
            configKeyModule(leaf)?.let { return listOf(it) }
            val choices = DocumentedAt.answeredAt(leaf).ifEmpty { return listOfNotNull(inTemplate(file, leaf)) }

            // One macro may write a function of several modules, which each have the one element.
            choices.mapNotNull { it.element }.distinct()
                .mapNotNull { ElixirDocumentationTarget.of(it, leaf) }
                .ifEmpty { listOf(Undocumented(leaf)) }
        }
    }

    /**
     * The module the config key at [leaf] names, which Quick Documentation shows after the key's own page. The key's
     * symbol target stops the platform's fallback, which would have shown it.
     */
    private fun configKeyModule(leaf: PsiElement): DocumentationTarget? =
        generateSequence(leaf) { it.parent }
            .takeWhile { it !is Call }
            .firstOrNull { Keys.readAt(it) != null || Keys.setAt(it) != null }
            ?.let { DocumentedAt.of(leaf) }
            ?.let { ElixirDocumentationTarget.of(it, leaf) }

    /**
     * What [leaf] documents in a template, a `.heex` file or a `~H`, `~E` or `~L` sigil, as it does in `.ex`. The platform
     * asks a file's language for the documentation element at the caret, and a template's has no provider, so the
     * element it finds is the call itself, which documents nothing.
     */
    private fun inTemplate(file: PsiFile, leaf: PsiElement): DocumentationTarget? =
        if (file.language.isKindOf(ElixirLanguage)) null else DocumentedAt.of(leaf)?.let { ElixirDocumentationTarget.of(it, leaf) }

    /** A `defdelegate` [head] documents its delegation, then what it delegates to. */
    private fun delegationHeadDocumented(head: Call): PsiElement? {
        val preferred = Documented.headed(head) ?: return null

        return Documented.documented(listOf(preferred.found) + preferred.admittedDelegatedTo)?.element
    }

    /** The uses at [leaf], which document nothing, which the platform shows as no documentation found. */
    @Suppress("UnstableApiUsage")
    internal class Undocumented(private val leaf: PsiElement) : DocumentationTarget {
        override fun createPointer(): Pointer<out DocumentationTarget> =
            Pointer.delegatingPointer(leaf.createSmartPointer(), ::Undocumented)

        override fun computePresentation(): TargetPresentation = TargetPresentation.builder(leaf.text).presentation()

        override val navigatable: Navigatable? get() = null
    }
}
