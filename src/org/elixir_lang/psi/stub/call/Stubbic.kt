package org.elixir_lang.psi.stub.call

import com.intellij.psi.PsiReference
import org.elixir_lang.psi.Definition
import org.elixir_lang.psi.call.Call

interface Stubbic {
    val definition: Definition?
    val name: String?

    /**
     * If [definition] is [Definition.IMPLEMENTATION], this is the name of the implemented protocol.
     */
    val implementedProtocolName: String?

    /** The index names of the modules a `use`, `require`, `import` or `@before_compile` call names. */
    val injectorTargets: Set<String>
        get() = emptySet()

    /**
     * These names do not depend on aliases or nested modules.
     *
     * @return the canonical texts of the reference
     * @see PsiReference.getCanonicalText
     */
    fun canonicalNameSet(): Set<String>

    /**
     * Whether this call has a body, a `do` block or a `do:` among its block keywords
     *
     * @see org.elixir_lang.psi.impl.call.body
     */
    fun hasDoBlockOrKeyword(): Boolean

    /** Whether the call is a head a clause or delegation writes; never one in a decompiled module. */
    val isWrittenHead: Boolean
        get() = false

    /** The atom of the protocol the text of a `defimpl`'s file settles; empty where it settles none, and for any other call. */
    val settledProtocol: String
        get() = ""

    /**
     * The final arity that is non-`null`.
     *
     * @return [Call.resolvedSecondaryArity] if it is not `null`; [Call.resolvedPrimaryArity] if
     * it is not `null`; otherwise, `0`.
     */
    fun resolvedFinalArity(): Int

    /**
     * @return name of the function/macro after taking into account any imports
     */
    fun resolvedFunctionName(): String?

    /**
     * @return name of the qualifying module after taking into account any aliases
     */
    fun resolvedModuleName(): String?
}
