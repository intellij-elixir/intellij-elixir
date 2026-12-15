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
    fun addDelegationToTreeElementList(delegationCall: Call) =
            addToTreeElementList(Delegation(modular, delegationCall))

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

    @RequiresReadLock
    private fun addHeadToCallDefinition(call: Call): CallDefinition {
        val name = CallDefinitionHead.nameArityInterval(call, ResolveState.initial())?.name ?: call.functionName()!!
        val arity = call.resolvedFinalArity()
        val nameArity = NameArity(name, arity)

        return putNew(nameArity).apply {
            head(call)
        }
    }

    @RequiresReadLock
    private fun addToTreeElementList(delegation: Delegation) {
        for (head in delegation.callDefinitionHeadCallList()) {
            val callDefinition = addHeadToCallDefinition(head)
            delegation.definition(callDefinition)
        }

        treeElementList.add(delegation)
    }
}
