package org.elixir_lang.structure_view.node_provider

import com.intellij.icons.AllIcons
import com.intellij.ide.util.ActionShortcutProvider
import com.intellij.ide.util.FileStructureNodeProvider
import com.intellij.ide.util.treeView.smartTree.ActionPresentation
import com.intellij.ide.util.treeView.smartTree.ActionPresentationData
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.openapi.actionSystem.Shortcut
import com.intellij.psi.PsiFile
import com.intellij.util.IncorrectOperationException
import org.elixir_lang.NameArity
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.writtenReference
import org.elixir_lang.structure_view.element.*
import org.elixir_lang.structure_view.element.modular.Module
import org.jetbrains.annotations.NonNls
import java.util.*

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
            var nodes: MutableCollection<TreeElement>? = null

            if (child is Use) {
                val finalArguments = child.call().finalArguments()!!

                if (finalArguments.size == 1) {
                    val firstFinalArgument = finalArguments[0]

                    if (firstFinalArgument is ElixirAccessExpression) {
                        val accessExpressionChild = firstFinalArgument.stripAccessExpression()

                        if (accessExpressionChild is QualifiableAlias) {
                            val reference = accessExpressionChild.writtenReference()

                            if (reference != null) {
                                var ancestor = reference.resolve()

                                while (ancestor != null && ancestor !is PsiFile) {
                                    if (ancestor is Call) {
                                        val call = ancestor

                                        if (org.elixir_lang.psi.Module.`is`(call)) {
                                            /* `use <ALIAS>` calls `__using__/1` with no argument that could select
                                               a clause, and a head without a body runs nothing. */
                                            val matchingClause = Using.definersReadFor(child.call(), call)
                                                .filterIsInstance<Call>()
                                                .filter { org.elixir_lang.psi.CallDefinitionClause.`is`(it) }
                                                .singleOrNull { it.body() != null }
                                                ?.let { CallDefinitionClause.fromCall(it) }

                                            if (matchingClause != null) {
                                                val callDefinitionClauseChildren = matchingClause.children
                                                val length = callDefinitionClauseChildren.size

                                                if (length > 0) {
                                                    val lastCallDefinitionClauseChild =
                                                        callDefinitionClauseChildren[length - 1]

                                                    if (lastCallDefinitionClauseChild is Quote) {
                                                        val injectedQuote =
                                                            lastCallDefinitionClauseChild.used(child)
                                                        val injectedQuoteChildren = injectedQuote.children
                                                        nodes = ArrayList(injectedQuoteChildren.size)

                                                        for (injectedQuoteChild in injectedQuoteChildren) {
                                                            if (injectedQuoteChild !is Overridable) {
                                                                nodes.add(injectedQuoteChild)
                                                            }
                                                        }

                                                        break
                                                    }
                                                }
                                            }
                                        } else {
                                            break
                                        }
                                    }

                                    ancestor = ancestor.parent
                                }
                            }
                        }
                    }
                }
            }

            if (nodes == null) {
                nodes = mutableListOf()
            }

            return nodes
        }

        fun provideNodesFromChildren(children: Collection<TreeElement>): Collection<TreeElement> =
            children.flatMap { provideNodesFromChild(it) }
    }
}
