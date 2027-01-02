package org.elixir_lang.structure_view.node_provider

import com.intellij.icons.AllIcons
import com.intellij.ide.util.ActionShortcutProvider
import com.intellij.ide.util.FileStructureNodeProvider
import com.intellij.ide.util.treeView.smartTree.ActionPresentation
import com.intellij.ide.util.treeView.smartTree.ActionPresentationData
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.openapi.actionSystem.Shortcut
import com.intellij.psi.PsiElement
import com.intellij.util.IncorrectOperationException
import org.elixir_lang.NameArity
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.structure_view.element.*
import org.elixir_lang.structure_view.element.modular.Module
import org.jetbrains.annotations.NonNls

class Used : FileStructureNodeProvider<TreeElement>, ActionShortcutProvider {
    override fun getActionIdForShortcut(): String = "FileStructurePopup"
    override fun getCheckBoxText(): String = "Show used"

    /**
     * Returns a unique identifier for the action.
     *
     * @return the action identifier.
     */
    override fun getName(): String = ID

    /**
     * Returns the presentation for the action.
     *
     * @return the action presentation.
     * @see ActionPresentationData
     */
    override fun getPresentation(): ActionPresentation =
        ActionPresentationData("Show Used", null, AllIcons.Hierarchy.Supertypes)

    override fun getShortcut(): Array<Shortcut> = throw IncorrectOperationException("see getActionIdForShortcut()")

    override fun provideNodes(node: TreeElement): Collection<TreeElement> =
        (node as? Module)?.children?.toList()?.let { childCollection ->
            provideNodesFromChildren(childCollection).let { filterOverridden(it, childCollection) }
        } ?: emptyList()

    companion object {
        @NonNls
        const val ID = "SHOW_USED"

        private fun filterOverridden(
            nodesFromChildren: Collection<TreeElement>,
            children: Collection<TreeElement>
        ): Collection<TreeElement> {
            val childFunctionByNameArity = functionByNameArity(children)

            return nodesFromChildren
                .filterIsInstance<CallDefinition>()
                // only functions work with `defoverridable`
                .filter { it.time() == Timed.Time.RUN }
                .filterNot {
                    val nameArity = NameArity(it.name(), it.arity)

                    childFunctionByNameArity.containsKey(nameArity)
                }
        }

        fun functionByNameArity(children: Collection<TreeElement>): Map<NameArity, CallDefinition> =
            children
                .filterIsInstance<CallDefinition>()
                .filter { it.time() == Timed.Time.RUN }
                .associateBy { NameArity(it.name(), it.arity) }

        private fun provideNodesFromChild(child: TreeElement): Collection<TreeElement> {
            // `use <ALIAS>` calls `__using__/1` with no argument that could select a clause
            val use = (child as? Use)?.takeIf { it.call().finalArguments()?.size == 1 } ?: return emptyList()

            if (use.bringsItselfIn()) return emptyList()

            return Alias.modularsNamedBy(use.call())
                .mapNotNull { quoted(use, it) }
                .flatMap { it.used(use).children.toList() }
        }

        /** The `quote` that ends the one `__using__` of [modular] that [use] reads; a head without a body runs nothing. */
        private fun quoted(use: Use, modular: PsiElement): Quote? =
            Using.definersReadFor(use.call(), modular)
                .filterIsInstance<Call>()
                .filter { org.elixir_lang.psi.CallDefinitionClause.`is`(it) }
                .singleOrNull { it.body() != null }
                ?.let { CallDefinitionClause.fromCall(it) }
                ?.children
                ?.lastOrNull() as? Quote

        fun provideNodesFromChildren(children: Collection<TreeElement>): Collection<TreeElement> =
            children.flatMap { provideNodesFromChild(it) }
    }
}
