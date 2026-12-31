package org.elixir_lang.declaration

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArityInterval
import org.elixir_lang.model.psi.FunctionArityKeywordPair
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.MAX_ARITY
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.Use as UseCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.reference.Resolver
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.Overridable
import java.util.concurrent.ConcurrentHashMap

/**
 * A candidate [found] at a use, and, for a delegation, what it delegates to, preferred as [found] is: through any
 * delegation it reaches, so a target that is a delegation too comes with what that delegation delegates to.
 */
data class Preferred(val found: Found, val delegatedTo: List<Found>) {
    /**
     * What [found] delegates to at what its use passes on: the admitted of [delegatedTo]. A target only at another arity,
     * which the step keeps when nothing is admitted, is not delegated to.
     */
    val admittedDelegatedTo: List<Found>
        get() = delegatedTo.filter { it.candidate.applicability.admitted }

    /** What [found] delegates to itself: [admittedDelegatedTo] less what a target that is a delegation too delegates to. */
    @get:RequiresReadLock
    val directlyDelegatedTo: List<Found>
        get() = admittedDelegatedTo.filter { calls(found, it) }

    /** [delegation], one of [delegatedTo], with those of [delegatedTo] that are reached through it. */
    @RequiresReadLock
    internal fun behind(delegation: Found): Preferred {
        val path = path(delegation) + delegation.element

        return Preferred(delegation, delegatedTo.filter { path(it).take(path.size) == path })
    }

    /** The arity [target], one of [delegatedTo], is called at, `null` where that isn't known. */
    @RequiresReadLock
    internal fun arityPassedTo(target: Found): Int? =
        (listOf(found) + admittedDelegatedTo)
            .filter { calls(it, target) }
            .map { it.candidate.declaration.arity.passed() }
            .distinct()
            .singleOrNull()

    /**
     * Whether [delegation] is the one that calls [target]. Only every delegation on the way tells: a `defdelegate` a macro
     * writes is one call in each module that uses the macro.
     */
    @RequiresReadLock
    private fun calls(delegation: Found, target: Found): Boolean = path(target) == path(delegation) + delegation.element

    /** The delegations [found] was reached through. */
    @RequiresReadLock
    private fun path(found: Found): List<PsiElement> = found.via.filter { Delegation.`is`(it) }
}

/**
 * [found] at [use] in the one order of preference: each delegation target paired with its delegation, then the admitted
 * unless [incompleteCode], then the user's declaration over the one it overrides, at the arity used unless
 * [incompleteCode], which may get more arguments. The last two also order each [Preferred.delegatedTo]. [bound] is
 * whether a valid result that declares nothing, such as a variable, binds the name at [use]: the name then names that
 * result, so complete code keeps no declaration.
 */
@RequiresReadLock
fun preferred(use: Use, found: List<Found>, incompleteCode: Boolean, bound: Boolean = false): List<Preferred> =
    overridden(admitted(paired(found), incompleteCode, bound, Preferred::found), Preferred::found) {
        use.arity.takeUnless { incompleteCode }
    }.map { preferred ->
        preferred.copy(
            delegatedTo = overridden(admitted(preferred.delegatedTo, incompleteCode, bound = false) { it }, { it }) {
                if (incompleteCode) null else preferred.arityPassedTo(it)?.let(ArityInterval::exactly)
            }
        )
    }

/**
 * The delegation [written] heads, as the step prefers it at [use], the use [written] is, from [feature]'s source: with
 * what it delegates to. Where the head declares a delegation in several modules, as a `quote` that several modules use
 * does, it delegates to what each of them delegates to.
 */
@RequiresReadLock
fun atItsHead(written: Call, use: Use.Named, feature: Feature): Preferred? {
    val atHead = Resolved.step(use, false, feature = feature).filter { it.found.head.written == written }
    val first = atHead.firstOrNull() ?: return null

    return if (atHead.size == 1) first else first.copy(delegatedTo = atHead.flatMap(Preferred::delegatedTo).distinct())
}

/** Each delegation target goes with the delegation whose head it was reached through, and nothing is dropped. */
@RequiresReadLock
internal fun paired(found: List<Found>): List<Preferred> {
    val (targets, named) = found.partition { it.candidate.reach.delegationTarget }
    val targetsByDelegation = targets.groupBy(Found::delegatedThrough)
    val paired = mutableSetOf<Head?>()

    val preferred = named.map { delegation ->
        val head = delegation.head
        val delegatedTo =
            if (head !in paired && delegation.isDelegation()) {
                paired += head
                targetsByDelegation[head].orEmpty()
            } else {
                emptyList()
            }

        Preferred(delegation, delegatedTo)
    }

    // A target whose delegation is not a candidate is a defect of the source that found it.
    val unpaired = targetsByDelegation.filterKeys { it !in paired }.values.flatten().map { Preferred(it, emptyList()) }

    return preferred + unpaired
}

/** Whether [this] is a `defdelegate` written in source. */
internal fun Found.isDelegation(): Boolean =
    (candidate.declaration.declared as? Declared.Source)?.form == Form.DELEGATION

/** Whether a use names only the variable that binds its name ([bound]), as one in complete code does. */
internal fun namesVariable(incompleteCode: Boolean, bound: Boolean): Boolean = bound && !incompleteCode

/** Only what a complete call can use, and nothing where it [namesVariable], unless the code is incomplete. */
internal fun <T> admitted(list: List<T>, incompleteCode: Boolean, bound: Boolean, found: (T) -> Found): List<T> =
    when {
        namesVariable(incompleteCode, bound) -> emptyList()
        incompleteCode -> list
        else -> Resolver.preferValid(list) { found(it).candidate.applicability.admitted }
    }

/**
 * An overridable declaration goes when user definitions in the same copy of its module replace every arity it declares,
 * or each of those it may be used at: a head with defaults keeps the arities no user replaces. Those are the [arity] of
 * its use, less what its `import` doesn't bring in ([UseSymbols.admits]) unless it brings in none, as at a wrong arity.
 */
@RequiresReadLock
internal fun <T> overridden(list: List<T>, found: (T) -> Found, arity: (T) -> ArityInterval?): List<T> {
    // One declaration can't be both the overridable and the user that replaces it.
    if (list.size < 2) return list

    val founds = list.map(found)
    val roles = founds.map(::role)
    val users = founds.filterIndexed { index, _ -> roles[index] == Role.USER }

    return list.filterIndexed { index, item ->
        val overridable = founds[index]
        val declaration = overridable.candidate.declaration

        fun isTaken(arity: Int): Boolean = users.any {
            it.candidate.declaration.sameFunction(declaration.name, ArityKnowledge.Exact(arity)) == SameFunction.YES &&
                it.inCopyOf(overridable)
        }

        fun isTaken(arities: ArityInterval, counts: (Int) -> Boolean = { true }): Boolean {
            val (taken, free) = (arities.minimum..(arities.maximum ?: MAX_ARITY)).partition(::isTaken)

            return free.isEmpty() || taken.any(counts) && free.none(counts)
        }

        val declared = declaration.arity.arityInterval()
        val replaced = roles[index] == Role.OVERRIDABLE &&
            (arity(item)?.let { use -> isTaken(declared?.intersect(use) ?: use) { UseSymbols.admits(overridable, it) } } == true ||
                declared?.let { isTaken(it) } == true)

        !replaced
    }
}

/** Whether [found] is a contract, not a body, as a `@callback` is: a candidate, but never what a use names. */
@RequiresReadLock
internal fun isContract(found: Found): Boolean = isContract(found.candidate.declaration)

/** Whether [declaration] is a contract, not a body, as a `@callback` is. */
internal fun isContract(declaration: Declaration): Boolean =
    when (val declared = declaration.declared) {
        is Declared.Compiled -> declared.contract
        is Declared.Source -> declared.form == Form.CALLBACK
    }

/** What a declaration is to [overridden]. */
private enum class Role { USER, OVERRIDABLE, NONE }

private fun role(found: Found): Role =
    when (val declared = found.candidate.declaration.declared) {
        is Declared.Compiled -> if (declared.contract) Role.NONE else Role.USER
        is Declared.Source ->
            when (declared.form) {
                Form.CLAUSE, Form.DELEGATION -> if (followedByItsDefoverridable(found)) Role.OVERRIDABLE else Role.USER
                Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED -> Role.USER
                // The two functions `defexception` declares, `exception/1` and `message/1`.
                Form.EXCEPTION -> Role.OVERRIDABLE
                // A contract, not a body.
                Form.CALLBACK -> Role.NONE
            }
    }

/**
 * `defoverridable` takes only what is defined when it runs, so it makes overridable a definition it follows in the same
 * body, a `use`'s `quote` included, and what a `use` it follows injects, a `use` inside another's `quote` included.
 */
private fun followedByItsDefoverridable(found: Found): Boolean {
    val definition = found.element as? Call ?: return false
    val uses = if (found.candidate.reach == Reach.USE) found.via.filter { UseCall.`is`(it) } else emptyList()
    val declaration = found.candidate.declaration

    return (listOf(definition) + uses).any { position ->
        val start = position.textRange.startOffset
        val body = position.parent ?: return@any false

        overridables(body) { generateSequence(body.firstChild) { it.nextSibling }.filterIsInstance<Call>() }.any {
            it.offset > start && declaration.sameFunction(it.name, ArityKnowledge.Exact(it.arity)) == SameFunction.YES
        }
    }
}

/** Whether a `defoverridable` in [definition]'s module, below it and above [later], takes its [nameArity] at the full arity. */
@RequiresReadLock
internal fun isOverriddenBefore(definition: Call, nameArity: NameArityInterval, later: Call): Boolean {
    val modular = CallDefinitionClause.enclosingModularMacroCall(definition) ?: return false
    val between = definition.textRange.startOffset..later.textRange.startOffset

    return overridables(modular) { CallDefinitionClause.modularChildCalls(modular).asSequence() }.any {
        it.offset in between && it.name == nameArity.name && it.arity == nameArity.arityInterval.maximum
    }
}

/** A name and arity a `defoverridable` takes, at the offset of that `defoverridable`. */
private class Overridden(val offset: Int, val name: String, val arity: Int)

private val OVERRIDABLES =
    Key.create<CachedValue<ConcurrentHashMap<PsiElement, List<Overridden>>>>("org.elixir_lang.declaration.Preferred.overridables")

/** What the `defoverridable`s among [calls], those of [holder], take, held on its file until the file changes. */
private fun overridables(holder: PsiElement, calls: () -> Sequence<Call>): List<Overridden> {
    val file = holder.containingFile ?: return overriddenIn(calls())

    return CachedValuesManager.getCachedValue(file, OVERRIDABLES) {
        CachedValueProvider.Result.create(ConcurrentHashMap<PsiElement, List<Overridden>>(), file)
    }.getOrPut(holder) { overriddenIn(calls()) }
}

private fun overriddenIn(calls: Sequence<Call>): List<Overridden> =
    calls
        .filter { Overridable.`is`(it) }
        .flatMap { call ->
            FunctionArityKeywordPair.occurrencesIn(call).map { Overridden(call.textRange.startOffset, it.name, it.arity) }
        }
        .toList()
