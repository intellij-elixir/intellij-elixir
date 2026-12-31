package org.elixir_lang.module

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.MODULE
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

object RegisterAttribute {
    fun `is`(element: PsiElement): Boolean =
            element is Call && `is`(element)

    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean =
            call.functionName()?.let { functionName ->
                functionName == "register_attribute" &&
                        call.resolvedFinalArity() == 3 &&
                        call.resolvedModuleName() == MODULE &&
                        call.confirms(MODULE, functionName, 3)
            } ?: false

    @RequiresReadLock
    fun name(call: Call): String? = name(SyntacticCall.of(call))

    @RequiresReadLock
    fun name(call: SyntacticCall): String? = call.attributeAtomName()?.let { "@$it" }

    @RequiresReadLock
    fun nameIdentifier(call: Call): PsiElement? =
            call
                    .finalArguments()
                    ?.let { arguments ->
                        arguments.getOrNull(arguments.lastIndex - 1)
                    }
                    ?.stripAccessExpressionAndParentheses()
}
