package org.elixir_lang.psi

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call

/** Whether a pattern matches a value it is given, in order of how sure that is. */
internal enum class Takes { CANT, MAY, SURELY }

/** The clauses a call may run, in order: Elixir runs the first that matches, so none after one that surely [runs]. */
@RequiresReadLock
internal fun List<Call>.reached(runs: (Call) -> Takes): List<Call> {
    val reached = mutableListOf<Call>()

    for (clause in this) {
        ProgressManager.checkCanceled()
        val takes = runs(clause)

        if (takes != Takes.CANT) reached += clause
        if (takes == Takes.SURELY) break
    }

    return reached
}

/** What is known of a value a pattern is given. */
internal sealed interface Given {
    data class Literal(val value: OtpErlangObject) : Given

    /** A route's params: a map of strings, sure to hold [keys], and any other that a query brings. */
    data class Params(val keys: Set<String>) : Given

    /** An atom whose name isn't known. */
    data object AnAtom : Given

    data object Unknown : Given

    companion object {
        fun atom(name: String): Given = Literal(OtpErlangAtom(name))
    }
}
