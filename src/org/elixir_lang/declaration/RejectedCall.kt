package org.elixir_lang.declaration

/** Why a call has no valid target: each near miss it names, with the arities that one accepts. */
object RejectedCall {
    /** [candidate] accepts each of [arities], and every arity from [from] up. */
    data class Named<T>(val candidate: T, val arities: List<Int>, val from: Int? = null)

    /**
     * What a call with [candidates] names, which may be nothing; `null` where the call is not rejected, as one is valid
     * or cannot be decided. It names a declaration at the wrong arity, never a contract such as a `@callback`, which
     * defines nothing, nor what a `defdelegate` delegates to, which the call does not name, and for a [remote] call
     * only what the module exports or the name index finds in it. An arity is accepted where
     * [admits] says the path it was reached through brings it in, as an `import only:` may bring in some arities of a
     * function; a head open from some arity is brought in whole.
     */
    fun <T> named(
        candidates: List<T>,
        candidate: (T) -> Candidate,
        remote: Boolean,
        admits: (T, Int) -> Boolean
    ): List<Named<T>>? {
        if (candidates.any { candidate(it).applicability.admitted }) return null

        return candidates.mapNotNull { element ->
            val rejected = candidate(element)
            val (declaration, reach, applicability) = rejected

            if (applicability != Applicability.WRONG_ARITY ||
                isContract(declaration) ||
                reach.delegationTarget ||
                !reaches(rejected, remote)
            ) {
                return@mapNotNull null
            }

            val (arities, from) = declaration.arity.listing()

            if (from != null) return@mapNotNull Named(element, emptyList(), from)

            arities
                .filter { admits(element, it) }
                .takeIf { it.isNotEmpty() }
                ?.let { Named(element, it) }
        }
    }

    /** Whether a [remote] use may name [candidate]: only what the module exports or the name index finds in it. */
    fun reaches(candidate: Candidate, remote: Boolean): Boolean =
        !remote || candidate.reach.remotelyReaches(candidate.declaration.capabilities)
}
