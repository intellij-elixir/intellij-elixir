package org.elixir_lang.declaration

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.Require
import org.elixir_lang.psi.Use as UseCall
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.qualification.Unqualified
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/** Whether the module a qualified call's qualifier names is held where the call is. */
sealed interface QualifiedModule {
    /**
     * A copy of the module is held, where the source that answered found it: only that source's
     * [CandidateSource.modulars] maps it to the module's PSI.
     */
    abstract class Held : QualifiedModule {
        /** Why the module held may not be the one Elixir's env names there, `null` where it is. */
        abstract val uncertain: Uncertain?
    }

    /** No copy of [module], the atom's name the qualifier names, is held; `null` where the source can't say which it names. */
    data class Absent(val module: String?) : QualifiedModule

    /** The source can't say, which never means no module is held. */
    data object Unknown : QualifiedModule
}

/**
 * Whether this alias is an argument of an unqualified call, or in parentheses, a list, a tuple or a keyword's value
 * there, where no definition in its innermost module or `quote` encloses it and the call is neither a directive nor a
 * `defimpl`. A macro may read it as another module: Phoenix's `get "/", PageController`, under `scope "/", ShopWeb`,
 * routes to `ShopWeb.PageController`.
 */
@RequiresReadLock
internal fun QualifiableAlias.isBodyArgument(): Boolean {
    ThreadingAssertions.assertReadAccess()

    val call = PsiTreeUtil.getParentOfType(this, Call::class.java)
    val holder = PsiTreeUtil.skipParentsOfType(
        this,
        ElixirAccessExpression::class.java,
        ElixirList::class.java,
        ElixirTuple::class.java,
        QuotableKeywordList::class.java,
        QuotableKeywordPair::class.java,
        ElixirParentheticalStab::class.java,
        ElixirStab::class.java,
        ElixirStabBody::class.java,
    )

    if (call !is Unqualified || call.finalArguments().orEmpty().none { it.parent === holder }) return false
    if (Alias.`is`(call) || Import.`is`(call) || Require.`is`(call) || UseCall.`is`(call) || Implementation.`is`(call)) return false

    val definition = DeclaringForm.enclosing(this)?.call ?: return true
    val body = enclosingQuoteOrModular(this) ?: return false

    return PsiTreeUtil.isAncestor(definition, body, true)
}
