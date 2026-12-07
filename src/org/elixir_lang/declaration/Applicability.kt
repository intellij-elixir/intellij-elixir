package org.elixir_lang.declaration

import org.elixir_lang.call.Visibility
import org.elixir_lang.psi.arityInterval

/** Whether a declaration applies at a use. */
enum class Applicability {
    VALID,
    WRONG_ARITY,
    PRIVATE,

    /** A macro called from where its module isn't required, which Elixir calls as a function. */
    UNREQUIRED,

    /** Not decidable yet, as for [ArityKnowledge.Unknown]. */
    OPAQUE;

    /** Whether a use with a candidate this applicable compiles, or may: what a preference keeps, and no rejection names. */
    val admitted: Boolean get() = this == VALID || this == OPAQUE

    companion object {
        /**
         * How [declaration] applies at a use that resolution reached it by the name [reachedAs] and found [valid] or
         * not. `null` means the declaration is not a candidate for the use, as a name the use only starts is not.
         */
        fun of(declaration: Declaration, reachedAs: String, valid: Boolean): Applicability? =
            when {
                valid -> VALID
                declaration.name != reachedAs -> null
                declaration.arity == ArityKnowledge.Unknown -> OPAQUE
                else -> WRONG_ARITY
            }

        /**
         * How [declaration] applies at a use of [arity] arguments that reached it as [reachedAs] through the
         * `defdelegate` heads of arities [crossed], from the use outward; a `null` [arity] is any arity ([ofAnyArity])
         * of the name [reachedAs]. [named] is whether everything but the arity fits: the names along the way, and each
         * `import` crossed bringing in what it reaches. A [remote] use, from outside the module, reaches only what
         * [remotelyCallable] allows, so it finds any other definition [PRIVATE]; an [unrequired] one, from where the
         * module isn't required, finds a macro [UNREQUIRED].
         */
        fun of(
            declaration: Declaration,
            reachedAs: String,
            named: Boolean,
            arity: Int?,
            crossed: List<ArityKnowledge>,
            remote: Boolean,
            unrequired: Boolean = false,
        ): Applicability? {
            if (arity == null) return ofAnyArity(declaration, named, crossed)

            val fits = fits(declaration, arity, crossed)
            val applicability = if (named && fits == null) OPAQUE else of(declaration, reachedAs, named && fits == true)

            return when {
                applicability != VALID -> applicability
                remote && !remotelyCallable(declaration.capabilities) -> PRIVATE
                unrequired && needsRequire(declaration.capabilities) -> UNREQUIRED
                else -> applicability
            }
        }

        /** Whether a use where the module isn't required may not call a declaration with [capabilities]: a macro. */
        fun needsRequire(capabilities: Capabilities): Boolean = capabilities.compileTime

        /**
         * Whether a use from outside its module may call a declaration with [capabilities]: any but a private one. An
         * undecided visibility counts as callable, so that the near misses of a call it may serve are still reported.
         */
        fun remotelyCallable(capabilities: Capabilities): Boolean = capabilities.visibility != Visibility.PRIVATE

        /**
         * How [declaration] applies at a use with no name yet and [arity] arguments, reached as [searched] through
         * the `defdelegate` heads of arities [crossed], from the use outward. [admitted] is whether each `import`
         * crossed brings in what it reaches at the arity reaching it. Nothing such a use reaches is valid, so its arity
         * decides; behind a delegation only the name it delegates to is a candidate.
         */
        fun ofAnyName(
            declaration: Declaration,
            searched: String?,
            admitted: Boolean,
            arity: Int,
            crossed: List<ArityKnowledge>,
        ): Applicability? {
            if (searched != null && searched != declaration.name) return null

            return if (!admitted || fits(declaration, arity, crossed) == false) WRONG_ARITY else OPAQUE
        }

        /**
         * How [declaration] applies at a use of any arity, [named] as for [of], reached through the `defdelegate` heads
         * of arities [crossed], from the use outward. The use is undecided, so none is valid, but behind a delegation
         * only what the head passes on fits.
         */
        private fun ofAnyArity(declaration: Declaration, named: Boolean, crossed: List<ArityKnowledge>): Applicability? {
            if (!named) return null

            val passed = crossed.firstOrNull()?.passed() ?: return OPAQUE

            return if (fits(declaration, passed, crossed.drop(1)) == false) WRONG_ARITY else OPAQUE
        }

        /**
         * Whether [declaration] takes what a use of [arity] arguments passes it through the `defdelegate` heads of
         * arities [crossed], from the use outward: each head must take the arity reaching it. `null` when a head has
         * no largest arity, so what reaches [declaration] is not known, or when [declaration]'s own arity is unknown.
         */
        private fun fits(declaration: Declaration, arity: Int, crossed: List<ArityKnowledge>): Boolean? {
            var reaching = arity

            for (head in crossed) {
                if (!head.admits(reaching)) return false
                reaching = head.passed() ?: return null
            }

            return declaration.arity.arityInterval()?.contains(reaching)
        }
    }
}

/** Whether a declaration of this arity takes [arity] arguments; an unknown arity may take any. */
fun ArityKnowledge.admits(arity: Int): Boolean = arityInterval()?.contains(arity) != false

/**
 * How many arguments a `defdelegate` head of this arity calls its target with: all of them, as it fills in its defaults.
 * `null` when it has no largest arity.
 */
fun ArityKnowledge.passed(): Int? = arityInterval()?.maximum
