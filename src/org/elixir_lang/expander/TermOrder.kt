package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBitstr
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangPid
import com.ericsson.otp.erlang.OtpErlangPort
import com.ericsson.otp.erlang.OtpErlangRef
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.expander.interpreter.Pairs
import org.elixir_lang.expander.interpreter.bitSize
import org.elixir_lang.expander.interpreter.cells
import org.elixir_lang.language_level.ElixirLanguageFeature.MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER
import org.elixir_lang.language_level.ElixirLanguageFeature.NEGATIVE_ZERO_IS_DISTINCT
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.TermKind
import java.math.BigDecimal

/** Erlang's term order over atom text: code point by code point, where `String` compares UTF-16 units. */
internal val ATOM_ORDER: Comparator<String> = Comparator { left, right ->
    val leftPoints = left.codePoints().iterator()
    val rightPoints = right.codePoints().iterator()

    while (leftPoints.hasNext() && rightPoints.hasNext()) {
        val compared = leftPoints.nextInt().compareTo(rightPoints.nextInt())

        if (compared != 0) return@Comparator compared
    }

    leftPoints.hasNext().compareTo(rightPoints.hasNext())
}

/**
 * Erlang's term order over a variable's context: an atom, a `{Module, n}` counter, or outside a module an integer
 * counter. A number sorts before an atom, which sorts before a tuple.
 */
private val CONTEXT_ORDER: Comparator<Variable.Context> =
    compareBy<Variable.Context> {
        when (it) {
            is Variable.Context.Atom -> 1
            is Variable.Context.Counter -> if (it.counter is Env.Counter.Unique) 0 else 2
        }
    }
        .thenBy(nullsFirst(ATOM_ORDER)) {
            when (it) {
                is Variable.Context.Atom -> it.text
                is Variable.Context.Counter -> (it.counter as? Env.Counter.InModule)?.module
            }
        }
        .thenBy {
            when (it) {
                is Variable.Context.Atom -> null
                is Variable.Context.Counter -> when (val counter = it.counter) {
                    is Env.Counter.InModule -> counter.n
                    is Env.Counter.Unique -> counter.n
                }
            }
        }

/** Erlang's term order over `{name, context}`, which a small map folds in. */
internal val VARIABLE_ORDER: Comparator<Variable> =
    compareBy(ATOM_ORDER, Variable::name).thenComparing(Variable::context, CONTEXT_ORDER)

/** Erlang's term order over `{name, arity}`. */
internal val NAME_ARITY_ORDER: Comparator<NameArity> =
    compareBy(ATOM_ORDER, NameArity::name).thenBy(NameArity::arity)

/**
 * Erlang's term order on the OTP running Elixir at [level]: a number, then an atom, reference, fun, port, pid, tuple,
 * map, list and bitstring. Where two different references, ports, pids or closures go is the VM's own, so comparing
 * them throws [UnorderedTerms], as comparing a term the interpreter doesn't know does.
 */
internal fun termOrder(level: ElixirLanguageLevel): Comparator<OtpErlangObject> =
    if (NEGATIVE_ZERO_IS_DISTINCT.isSufficient(level)) SIGNED_TERM_ORDER else TERM_ORDER

/** [termOrder] as a map orders its keys and `=:=` compares, every integer before every float. */
internal fun mapKeyOrder(level: ElixirLanguageLevel): Comparator<OtpErlangObject> =
    if (NEGATIVE_ZERO_IS_DISTINCT.isSufficient(level)) SIGNED_MAP_KEY_ORDER else MAP_KEY_ORDER

/** The most keys a map holds sorted in term order (`MAP_SMALL_MAP_LIMIT` in `erl_map.h`); past it the VM hashes them. */
internal const val MAP_SMALL_MAP_LIMIT = 32

/**
 * [entries] in the order `maps:to_list/1` gives them at [level]: term order as [compare]s, declining ([decline]) past
 * [MAP_SMALL_MAP_LIMIT] keys. Where the order must be [exact]ly the VM's, two keys [isAtom] says are atoms decline from
 * [MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER], which orders them by their index in its atom table.
 */
internal fun <V> inMapOrder(
    entries: List<Pair<OtpErlangObject, V>>,
    level: ElixirLanguageLevel,
    exact: Boolean,
    decline: (String) -> Nothing,
    isAtom: (OtpErlangObject) -> Boolean = { it is OtpErlangAtom },
    compare: (OtpErlangObject, OtpErlangObject) -> Int = mapKeyOrder(level)::compare,
): List<Pair<OtpErlangObject, V>> {
    if (entries.size > MAP_SMALL_MAP_LIMIT) decline("the order of a map of more than $MAP_SMALL_MAP_LIMIT keys")
    if (exact && MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER.isSufficient(level) && entries.count { isAtom(it.first) } > 1) {
        decline("the order of a map's atom keys, which is their index in the VM's atom table")
    }

    return try {
        entries.sortedWith { left, right -> compare(left.first, right.first) }
    } catch (_: UnorderedTerms) {
        decline("the order of a map's keys")
    }
}

/** [mapKeyOrder] where [exact], as `=:=` compares, else [termOrder], as `==` does. */
internal fun termOrder(level: ElixirLanguageLevel, exact: Boolean): Comparator<OtpErlangObject> =
    if (exact) mapKeyOrder(level) else termOrder(level)

/** Whether [left] and [right], exactly equal at some level, differ in a zero's sign, as `=:=` tells from OTP 27. */
internal fun differInSign(left: OtpErlangObject, right: OtpErlangObject): Boolean = SIGNED_MAP_KEY_ORDER.compare(left, right) != 0

private val TERM_ORDER = order(Numbers(exact = false, signed = false))
private val MAP_KEY_ORDER = order(Numbers(exact = true, signed = false))
private val SIGNED_TERM_ORDER = order(Numbers(exact = false, signed = true))
private val SIGNED_MAP_KEY_ORDER = order(Numbers(exact = true, signed = true))

private fun order(numbers: Numbers): Comparator<OtpErlangObject> =
    Comparator { left, right -> Comparison(numbers, root = left).compare(left, right) }

/**
 * How two numbers compare: [exact] puts every integer before every float, as `=:=` does, else they compare by value.
 * [signed] puts `-0.0` before `0.0` where [exact] ([NEGATIVE_ZERO_IS_DISTINCT]).
 */
private data class Numbers(val exact: Boolean, val signed: Boolean) {
    /** A map's keys compare exactly, whatever compares the map. */
    val keys: Numbers get() = if (exact) this else copy(exact = true)
}

/**
 * Erlang's `==`, or `=:=` where [exact], on the OTP running Elixir at [level]. Two different references, ports or pids
 * at one place are unequal, though only the VM orders them; any other pair without a known order throws
 * [UnorderedTerms].
 */
internal fun termsEqual(left: OtpErlangObject, right: OtpErlangObject, exact: Boolean, level: ElixirLanguageLevel): Boolean =
    !holdsDistinctIdentities(left, right, Pairs(root = left)) && termOrder(level, exact).compare(left, right) == 0

/**
 * Whether [left] and [right] hold, at one place outside a map, two different references, ports or pids: terms that are
 * unequal, though only the VM orders them.
 */
private fun holdsDistinctIdentities(left: OtpErlangObject, right: OtpErlangObject, looked: Pairs<Boolean>): Boolean {
    ProgressManager.checkCanceled()

    looked[left, right]?.let { return it }

    return when {
        left is OtpErlangTuple && right is OtpErlangTuple ->
            left.elements().zip(right.elements()).any { (a, b) -> holdsDistinctIdentities(a, b, looked) }
        left is OtpErlangList && right is OtpErlangList ->
            left.elements().zip(right.elements()).any { (a, b) -> holdsDistinctIdentities(a, b, looked) } ||
                (left.arity() == right.arity() && left.lastTail != null && right.lastTail != null &&
                    holdsDistinctIdentities(left.lastTail, right.lastTail, looked))
        left is OtpErlangRef && right is OtpErlangRef ||
            left is OtpErlangPort && right is OtpErlangPort ||
            left is OtpErlangPid && right is OtpErlangPid -> left != right
        else -> false
    }.also { looked[left, right] = it }
}

internal class UnorderedTerms : IllegalArgumentException("no known order between two terms")

/** One comparison of two terms under [numbers], each pair of their containers compared once. */
private class Comparison(private val numbers: Numbers, root: OtpErlangObject? = null) {
    private val compared = Pairs<Int>(root)

    private var keyComparison: Comparison? = null

    /** Compares a map's keys, under [Numbers.keys]. */
    private val keys: Comparison
        get() = keyComparison
            ?: numbers.keys.let { if (it == numbers) this else Comparison(it) }.also { keyComparison = it }

    fun compare(left: OtpErlangObject, right: OtpErlangObject): Int {
        ProgressManager.checkCanceled()

        val leftRank = rank(left) ?: throw UnorderedTerms()
        val ranks = leftRank.compareTo(rank(right) ?: throw UnorderedTerms())
        if (ranks != 0) return ranks

        compared[left, right]?.let { return it }

        return when (left) {
            is OtpErlangLong, is OtpErlangDouble -> compareNumbers(left, right, numbers)
            is OtpErlangAtom -> ATOM_ORDER.compare(left.atomValue(), (right as OtpErlangAtom).atomValue())
            is OtpErlangExternalFun if right is OtpErlangExternalFun ->
                compareValuesBy(left, right, ATOM_ORDER) { it.module }.takeIf { it != 0 }
                    ?: compareValuesBy(left, right, ATOM_ORDER) { it.function }.takeIf { it != 0 }
                    ?: left.arity.compareTo(right.arity)
            is OtpErlangTuple -> {
                val other = right as OtpErlangTuple

                left.arity().compareTo(other.arity()).takeIf { it != 0 }
                    ?: compareElements(left.elements().asList(), other.elements().asList())
            }
            is OtpErlangMap -> compareMaps(left, right as OtpErlangMap)
            is OtpErlangList, is OtpErlangString -> compareLists(left, right)
            is OtpErlangBitstr -> compareBits(left, right as OtpErlangBitstr)
            else -> if (left == right) 0 else throw UnorderedTerms()
        }.also { compared[left, right] = it }
    }

    /** By size, then the keys in their order, then the values in the keys' order. */
    private fun compareMaps(left: OtpErlangMap, right: OtpErlangMap): Int {
        left.arity().compareTo(right.arity()).takeIf { it != 0 }?.let { return it }

        val keyOrder = Comparator(keys::compare)
        // By entry, as a key's lookup compares it again.
        val leftEntries = left.entrySet().sortedWith(compareBy(keyOrder) { it.key })
        val rightEntries = right.entrySet().sortedWith(compareBy(keyOrder) { it.key })

        return keys.compareElements(leftEntries.map { it.key }, rightEntries.map { it.key }).takeIf { it != 0 }
            ?: compareElements(leftEntries.map { it.value }, rightEntries.map { it.value })
    }

    /** Cell by cell: the heads, then the tails, so an improper tail compares as the term it is. */
    private fun compareLists(left: OtpErlangObject, right: OtpErlangObject): Int {
        val (leftElements, leftTail) = cells(left)!!
        val (rightElements, rightTail) = cells(right)!!
        val shared = minOf(leftElements.size, rightElements.size)

        compareElements(leftElements.subList(0, shared), rightElements.subList(0, shared)).takeIf { it != 0 }
            ?.let { return it }

        return compareRests(rest(leftElements, leftTail, shared), rest(rightElements, rightTail, shared))
    }

    /** Where one list ends in `[]`, which sorts before what follows the other's cells, unless that is a lesser term. */
    private fun compareRests(left: OtpErlangObject?, right: OtpErlangObject?): Int =
        when {
            left == null && right == null -> 0
            left == null -> if (isList(right!!)) -1 else compare(EMPTY_LIST, right)
            right == null -> -compareRests(null, left)
            else -> compare(left, right)
        }

    private fun compareElements(left: List<OtpErlangObject>, right: List<OtpErlangObject>): Int =
        (0 until minOf(left.size, right.size)).firstNotNullOfOrNull { i -> compare(left[i], right[i]).takeIf { it != 0 } }
            ?: left.size.compareTo(right.size)
}

/** `null` for a term the interpreter holds without knowing it, which has no known place. */
private fun rank(term: OtpErlangObject): Int? = TermKind.of(term)?.ordinal

private fun compareNumbers(left: OtpErlangObject, right: OtpErlangObject, numbers: Numbers): Int {
    if (numbers.exact) {
        (left is OtpErlangDouble).compareTo(right is OtpErlangDouble).takeIf { it != 0 }?.let { return it }
    }

    val compared = number(left).compareTo(number(right))

    // Two floats of one value differ only as `-0.0` and `0.0`.
    return if (compared == 0 && numbers.exact && numbers.signed && left is OtpErlangDouble) {
        compareValues(left.doubleValue(), (right as OtpErlangDouble).doubleValue())
    } else {
        compared
    }
}

/** A float past a double's range, which no Elixir term is, has no place. */
private fun number(term: OtpErlangObject): BigDecimal =
    when (term) {
        is OtpErlangLong -> BigDecimal(term.bigIntegerValue())
        else ->
            BigDecimal((term as OtpErlangDouble).doubleValue().takeIf(Double::isFinite) ?: throw UnorderedTerms())
    }

private fun isList(term: OtpErlangObject): Boolean = term is OtpErlangList || term is OtpErlangString

/** What follows the first [from] cells: the rest of the list, or its tail, `null` for `[]`. */
private fun rest(elements: List<OtpErlangObject>, tail: OtpErlangObject?, from: Int): OtpErlangObject? =
    if (from < elements.size) OtpErlangList(elements.subList(from, elements.size).toTypedArray(), tail) else tail

private val EMPTY_LIST = OtpErlangList()

/** Bit by bit, a prefix first. */
private fun compareBits(left: OtpErlangBitstr, right: OtpErlangBitstr): Int {
    val leftBits = bitSize(left)
    val rightBits = bitSize(right)

    for (i in 0 until minOf(leftBits, rightBits)) {
        ProgressManager.checkCanceled()

        val compared = bit(left, i).compareTo(bit(right, i))

        if (compared != 0) return compared
    }

    return leftBits.compareTo(rightBits)
}

private fun bit(bitstring: OtpErlangBitstr, index: Int): Int = (bitstring.binaryValue()[index / 8].toInt() shr (7 - index % 8)) and 1
