package org.elixir_lang.structure_view.element

import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.Form
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.navigation.item_presentation.Delegation
import org.elixir_lang.navigation.item_presentation.Parent
import org.elixir_lang.psi.CallDefinitionClause.isWrittenHead
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.arityKnowledge
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.call.keywordArgumentEntries
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.writtenElement
import org.elixir_lang.structure_view.element.CallDefinitionClause.Companion.enclosingModular
import org.elixir_lang.structure_view.element.modular.Modular

class Delegation(private val modular: Modular, call: Call) : Element<Call?>(call) {
    private val childList: MutableList<TreeElement> = ArrayList()

    /**
     * If `true`, when delegated, the first argument passed to the delegated function will be relocated to the end
     * of the arguments when dispatched to the target.
     *
     * @return defaults to `false` and when keyword argument is not parsable as boolean.
     */
    @RequiresReadLock
    fun appendFirst(): Boolean =
        navigationItem!!.keywordArgument("append_first")?.let { keywordValue ->
            AtomName.of(keywordValue) == "true"
        } ?: false

    /**
     * The value of the `:as` keyword argument
     *
     * @return text of the `:as` keyword value
     */
    fun `as`(): String? = keywordArgumentText("as")

    @RequiresReadLock
    fun callDefinitionHeadCallList(): List<Call> = callDefinitionHeadCallList(navigationItem!!)

    fun definition(callDefinition: CallDefinition) = childList.add(callDefinition)

    /**
     * The calls defined by this delegation
     *
     * @return the list of [CallDefinition] elements;
     */
    override fun getChildren(): Array<TreeElement> = childList.toTypedArray()

    /**
     * Returns the presentation of the tree element.
     *
     * @return the element presentation.
     */
    override fun getPresentation(): ItemPresentation {
        val parent = modular.presentation as Parent
        val location = parent.locatedPresentableText

        return Delegation(
            location,
            to(),
            `as`(),
            appendFirst()
        )
    }

    /**
     * The value of the `:to` keyword argument
     *
     * @return text of the `:to` keyword value
     */
    fun to(): String? = keywordArgumentText("to")

    /*
     * Private Instance Methods
     */
    /**
     * The text of the `keywordValueText` keyword argument.
     *
     * @param keywordValueText the text of the keyword value
     * @return the `PsiElement.getText()` of the keyword value if the keyword argument exists of the
     * [Element.navigationItem]; `null` if the keyword argument does not exist.
     */
    private fun keywordArgumentText(keywordValueText: String): String? =
        navigationItem!!.keywordArgument(keywordValueText)?.text

    companion object {
        @RequiresReadLock
        @JvmStatic
        fun callDefinitionHeadCallList(defdelegateCall: Call): List<Call> {
            var callDefinitionHeadCallList: List<Call>? = null
            val finalArguments = defdelegateCall.finalArguments()!!
            val firstFinalArgument = finalArguments[0]
            if (firstFinalArgument is ElixirAccessExpression) {
                val accessExpressionChild = firstFinalArgument.stripAccessExpression()

                callDefinitionHeadCallList = if (accessExpressionChild is ElixirList) {
                    accessExpressionChild.children.filterIsInstance<Call>().filter { CallDefinitionHead.`is`(it) }
                } else {
                    null
                }
            } else if (firstFinalArgument is Call) {
                callDefinitionHeadCallList = filterCallDefinitionHeadCallList(firstFinalArgument)
            }
            if (callDefinitionHeadCallList == null) {
                callDefinitionHeadCallList = emptyList()
            }
            return callDefinitionHeadCallList
        }

        fun filterCallDefinitionHeadCallList(vararg calls: Call): List<Call> =
            calls.filter { CallDefinitionHead.`is`(it) }

        fun elementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "delegation"
            } else {
                null
            }

        @RequiresReadLock
        @JvmStatic
        fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

        @RequiresReadLock
        @JvmStatic
        // finalArity, not resolvedFinalArity via isCalling(..., 2) - callDefinitionHeadCallList() reads
        // finalArguments() and indexes it.
        fun `is`(call: SyntacticCall): Boolean =
            call.isCalling(Module.KERNEL, Function.DEFDELEGATE) && call.finalArity() == 2 &&
                call.confirms(Module.KERNEL, Function.DEFDELEGATE) && !isWrittenHead(call)

        /** The head [call] defines, `name(arguments)` in `defdelegate name(arguments), to: Module`. */
        @RequiresReadLock
        fun head(call: Call): PsiElement? = call.finalArguments()?.takeIf { it.size == 2 }?.get(0)

        /**
         * What [call] defines: the public run-time function its head names, at each arity its defaults give. A list of
         * heads, which Elixir deprecates, defines nothing here.
         */
        @RequiresReadLock
        fun declaration(call: Call, state: ResolveState): Declaration? = head(call)?.let { declaration(call, it, state) }

        /** What [call] defines under [head], its head or one of its list of heads. */
        @RequiresReadLock
        fun declaration(call: Call, head: PsiElement, state: ResolveState): Declaration? {
            if (!`is`(call)) return null

            val (name, arityInterval) = CallDefinitionHead.nameArityInterval(head, state) ?: return null

            return Declaration(
                name,
                arityInterval.arityKnowledge(),
                Definer.DEF.capabilities,
                Declared.Source(Form.DELEGATION, org.elixir_lang.psi.CallDefinitionClause.sourceOrigin(call))
            )
        }

        /** Whether [call] is a `defdelegate` with no `as:`, so its head names the target's function too. */
        @RequiresReadLock
        fun headKeepsTargetName(call: Call): Boolean = `is`(call) && fromCall(call)?.`as`() == null

        /** Where [call] takes an added `as:`: after its last option, `null` when its options are not a keyword list. */
        @RequiresReadLock
        fun asOffset(call: Call): Int? = call.keywordArgumentEntries().lastOrNull()?.writtenElement()?.textRange?.endOffset

        @RequiresReadLock
        fun fromCall(call: Call): org.elixir_lang.structure_view.element.Delegation? =
            enclosingModular(call)?.let { modular ->
                Delegation(modular, call)
            }

        /** The element [call]'s head writes its name as: in `defdelegate unquote(:name)(...)`, the atom. */
        @RequiresReadLock
        fun nameIdentifier(call: Call): PsiElement? = (head(call) as? Call)?.let(CallDefinitionHead::nameElement)
    }
}
