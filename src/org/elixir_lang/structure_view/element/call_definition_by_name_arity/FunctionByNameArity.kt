package org.elixir_lang.structure_view.element.call_definition_by_name_arity


import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.*
import org.elixir_lang.structure_view.element.Exception
import org.elixir_lang.structure_view.element.modular.Modular

import com.intellij.openapi.util.Pair.pair
import org.elixir_lang.NameArity

class FunctionByNameArity(size: Int, treeElementList: MutableList<TreeElement>, modular: Modular) :
        TreeElementList(size, treeElementList, modular, Timed.Time.RUN) {
    var exception: Exception? = null
        set(exception) {
            field = exception!!
            treeElementList.add(exception)
        }

    @RequiresReadLock
    fun addDelegationToTreeElementList(delegationCall: Call) {
        val delegation = Delegation(modular, delegationCall)

        for (head in Delegation.heads(delegationCall)) {
            val (name, arityInterval) = CallDefinitionHead.nameArityInterval(head, ResolveState.initial()) ?: continue
            // A splice leaves the arities open, so the head is shown at the number of arguments it writes.
            val arities = if (arityInterval.maximum != null) {
                arityInterval.closed()
            } else {
                listOf(CallDefinitionHead.writtenParameters(head).orEmpty().size)
            }

            for (arity in arities) {
                delegation.definition(putNew(NameArity(name, arity)).apply { head(head) })
            }
        }

        treeElementList.add(delegation)
    }

    @RequiresReadLock
    fun addSpecificationToCallDefinition(moduleAttributeDefinition: Call) {
        assert(moduleAttributeDefinition is AtUnqualifiedNoParenthesesCall<*>)

        CallDefinitionSpecification.moduleAttributeNameArity(moduleAttributeDefinition)?.let { nameArity ->
            putNew(nameArity).specification(moduleAttributeDefinition as AtUnqualifiedNoParenthesesCall<*>)
        }
    }

    override fun addToTreeElementList(callDefinition: CallDefinition) {
        val exception = this.exception

        if (exception != null && org.elixir_lang.psi.Exception.isCallback(pair(callDefinition.name(), callDefinition.arity))) {
            exception.callback(callDefinition)
        } else {
            super.addToTreeElementList(callDefinition)
        }
    }
}
