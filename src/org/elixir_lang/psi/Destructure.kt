package org.elixir_lang.psi

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Macro
import org.elixir_lang.expander.isSpecialFormName
import org.elixir_lang.lowering.TermKind
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.enclosingMacroCall
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.written
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.walk.ShapeTable

/**
 * Correlates a position in a match's pattern with the value at the same position on the right, so a name bound by
 * destructuring carries the one value it was bound to instead of the whole right-hand side.
 */
object Destructure {
    /**
     * The values [declaration] is bound to by `[pattern] = [value]`, empty when it is bound to nothing.
     *
     * A value this cannot take apart is answered whole to *every* position, so `[_, x] = fragments()` claims
     * everything `fragments/0` returns; refusing it would cost `[x] = fragments()`, which is how a `__using__`
     * usually reaches its fragments. The `t` of `[h | t]` binds nothing - issue #4067.
     */
    @RequiresReadLock
    fun valuesAt(pattern: PsiElement?, value: PsiElement?, declaration: PsiElement): List<PsiElement> =
        valuesAt(pattern, value, declaration, emptySet())

    private fun valuesAt(
        pattern: PsiElement?,
        value: PsiElement?,
        declaration: PsiElement,
        followed: Set<PsiElement>
    ): List<PsiElement> =
        if (matches(pattern, value)) valuesInside(pattern, value, declaration, followed) else emptyList()

    /** [valuesAt] in a [pattern] and [value] that are, or are inside, a pair that [matches]. */
    private fun valuesInside(
        pattern: PsiElement?,
        value: PsiElement?,
        declaration: PsiElement,
        followed: Set<PsiElement>
    ): List<PsiElement> {
        val strippedPattern = pattern?.stripAccessExpression() ?: return emptyList()
        val strippedValue = value?.stripAccessExpression() ?: return emptyList()

        if (strippedPattern == declaration) {
            return listOf(strippedValue)
        }

        if (!PsiTreeUtil.isAncestor(strippedPattern, declaration, true)) {
            return emptyList()
        }

        if (!sameShapeAs(strippedPattern, strippedValue)) {
            if (bucket(strippedValue).descends || disjoint(strippedPattern, strippedValue)) {
                return emptyList()
            }

            val bounds = boundValues(strippedValue, followed)

            return if (bounds.isEmpty()) {
                listOf(strippedValue)
            } else {
                bounds.flatMap { bound -> valuesAt(strippedPattern, bound.value, declaration, bound.followed) }
            }
        }

        return descend(strippedPattern, strippedValue, declaration).flatMap { (nextPattern, nextValue) ->
            valuesInside(nextPattern, nextValue, declaration, followed)
        }
    }

    /**
     * Whether `[pattern] = [value]` can match at all. `true` whenever this cannot tell - an unreadable side, an
     * unmodelled shape.
     */
    @RequiresReadLock
    fun matches(pattern: PsiElement?, value: PsiElement?): Boolean {
        val strippedPattern = pattern?.stripAccessExpressionAndParentheses() ?: return true
        val strippedValue = value?.stripAccessExpressionAndParentheses() ?: return true

        if (strippedPattern is Match) {
            return matches(strippedPattern.leftOperand(), strippedValue) && matches(strippedPattern.rightOperand(), strippedValue)
        }

        if (disjoint(strippedPattern, strippedValue)) {
            return false
        }

        if (!sameShapeAs(strippedPattern, strippedValue)) {
            // a container's shape says it is no literal, without quoting all it holds
            return bucket(strippedPattern).descends || bucket(strippedValue).descends ||
                literal(strippedPattern)?.let { written -> sameLiteral(written, literal(strippedValue)) } != false
        }

        return when (bucket(strippedPattern)) {
            Bucket.LIST, Bucket.TUPLE -> linesUp(strippedPattern, strippedValue)
            Bucket.KEYWORD_PAIR -> keysAgree(strippedPattern, strippedValue)
            Bucket.MAP -> holdsKeys(strippedPattern, strippedValue)
            else -> true
        }
    }

    /**
     * Whether the parameter [pattern], any default of its own aside, matches what it is [given]. A variable it writes twice
     * asks for equal terms, so it is never sure.
     */
    @RequiresReadLock
    internal fun takes(pattern: PsiElement, given: Given): Takes {
        val takes = taken(withoutDefault(pattern), given)

        return if (takes == Takes.SURELY && repeatedVariables(listOf(pattern)).isNotEmpty()) Takes.MAY else takes
    }

    private fun taken(pattern: PsiElement, given: Given): Takes {
        val stripped = pattern.stripAccessExpressionAndParentheses()
        val quoted = (stripped as? Quotable)?.quote()

        return when {
            quoted == null -> Takes.MAY
            isVariable(quoted) -> Takes.SURELY
            stripped is Match -> minOf(
                stripped.leftOperand()?.let { taken(it, given) } ?: Takes.MAY,
                stripped.rightOperand()?.let { taken(it, given) } ?: Takes.MAY,
            )
            else -> when (given) {
                is Given.Literal -> takesLiteral(stripped, quoted, given.value)
                is Given.Params -> takesParams(stripped, given.keys)
                Given.AnAtom -> if (canBe(stripped, TermKind.ATOM)) Takes.MAY else Takes.CANT
                Given.Unknown -> Takes.MAY
            }
        }
    }

    /** The terms that [element], a pattern or an argument, holds as one: both sides of a `=`, else [element] itself. */
    @RequiresReadLock
    internal fun matched(element: PsiElement): List<PsiElement> =
        when (val stripped = element.stripAccessExpressionAndParentheses()) {
            is Match -> listOfNotNull(stripped.leftOperand(), stripped.rightOperand()).flatMap(::matched)
            else -> listOf(stripped)
        }

    private fun takesLiteral(pattern: PsiElement, quoted: OtpErlangObject, value: OtpErlangObject): Takes =
        when (sameLiteral(quoted.takeIf(::isLiteral), value)) {
            true -> Takes.SURELY
            false -> Takes.CANT
            null -> if (TermKind.of(value)?.let { canBe(pattern, it) } != false) Takes.MAY else Takes.CANT
        }

    /** Whether two literals ([literal]) are one term; `null` where either side is none. */
    private fun sameLiteral(pattern: OtpErlangObject?, value: OtpErlangObject?): Boolean? =
        if (pattern == null || value == null) null else pattern == value

    private fun takesParams(pattern: PsiElement, keys: Set<String>): Takes {
        // a struct asks for the atom key `__struct__`
        if (!canBe(pattern, TermKind.MAP) || bucket(pattern) == Bucket.STRUCT) return Takes.CANT
        val entries = mapEntries(pattern)?.takeIf { it.errors.isEmpty() } ?: return Takes.MAY
        val pairs = entries.pairs

        return when {
            pairs.any { it.key is EntryKey.Atom } -> Takes.CANT
            pairs.all { isKeyOf(it.keyElement, keys) && taken(it.value, Given.Unknown) == Takes.SURELY } -> Takes.SURELY
            else -> Takes.MAY
        }
    }

    private fun isKeyOf(element: PsiElement, keys: Set<String>): Boolean =
        ((element as? Quotable)?.quote() as? OtpErlangBinary)?.let { String(it.binaryValue(), Charsets.UTF_8) } in keys

    /** Whether [pattern] may match a term of [kind]. */
    private fun canBe(pattern: PsiElement, kind: TermKind): Boolean = bucket(pattern).holds(kind)

    /**
     * Whether [clause] runs for a call that gives its parameters what [given] says. A variable its head writes more than
     * once binds one term, so it takes only values that are [equal].
     */
    @RequiresReadLock
    internal fun runs(clause: Call, given: List<Pair<PsiElement, Given>>, equal: (List<Given>) -> Takes): Takes {
        val takes = given.map { (parameter, value) -> takes(parameter, value) } +
            repeatedVariables(given.map { it.first }).map { (variable, places) ->
                val held = byVariable(given)[variable].orEmpty()
                // a place inside another pattern holds what isn't read here
                minOf(equal(held), if (held.size == places) Takes.SURELY else Takes.MAY)
            }

        return when {
            Takes.CANT in takes -> Takes.CANT
            Takes.MAY in takes || isGuarded(clause) || !isInModuleBody(clause) -> Takes.MAY
            else -> Takes.SURELY
        }
    }

    /** What each variable but `_`, which binds nothing, is [given] where it is a whole parameter, any default aside. */
    @RequiresReadLock
    internal fun byVariable(given: List<Pair<PsiElement, Given>>): Map<String, List<Given>> =
        given
            .mapNotNull { (parameter, value) -> variableName(withoutDefault(parameter))?.let { it to value } }
            .filter { (variable, _) -> variable != "_" }
            .groupBy({ it.first }, { it.second })

    private fun isGuarded(clause: Call): Boolean =
        CallDefinitionClause.head(clause)?.stripAccessExpressionAndParentheses() is When

    /** Whether [clause] is a statement of its module's body itself: one in an `if` may not be compiled. */
    private fun isInModuleBody(clause: Call): Boolean =
        clause.enclosingMacroCall() === CallDefinitionClause.enclosingModularMacroCall(clause)

    /** Each variable but `_` that the parameters [patterns] write more than once, their defaults aside, and how often. */
    private fun repeatedVariables(patterns: List<PsiElement>): Map<String, Int> =
        patterns.asSequence()
            .flatMap { PsiTreeUtil.collectElementsOfType(withoutDefault(it), UnqualifiedNoArgumentsCall::class.java) }
            .filter(VariableSymbol::isOccurrence)
            .mapNotNull(::variableName)
            .filter { it != "_" }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }

    /** The name of the variable [pattern] is; `null` where it is no variable. */
    @RequiresReadLock
    internal fun variableName(pattern: PsiElement): String? =
        (pattern.stripAccessExpressionAndParentheses() as? Quotable)?.quote()?.takeIf(::isVariable)?.let(::calledName)

    /** `_` and any other variable, but not `__MODULE__` or another special form written so, which is replaced by its value. */
    private fun isVariable(quoted: OtpErlangObject): Boolean =
        Macro.isVariable(quoted) && !isSpecialFormName(calledName(quoted))

    private fun calledName(quoted: OtpErlangObject): String = ((quoted as OtpErlangTuple).elementAt(0) as OtpErlangAtom).atomValue()

    /** [element] quoted, where it is a literal this compares by value. */
    @RequiresReadLock
    internal fun literal(element: PsiElement): OtpErlangObject? =
        (element.stripAccessExpressionAndParentheses() as? Quotable)?.quote()?.takeIf(::isLiteral)

    /** Whether [quoted] is a literal compared by value: an atom, an integer or a string. A charlist quotes as a list. */
    private fun isLiteral(quoted: OtpErlangObject): Boolean =
        quoted is OtpErlangAtom || quoted is OtpErlangLong || quoted is OtpErlangBinary

    /** The pattern of [parameter], without the default value it may write (`env \\ :prod`). */
    internal fun withoutDefault(parameter: PsiElement): PsiElement =
        if (parameter.isDefaultArgument()) (parameter as InMatch).leftOperand() ?: parameter else parameter

    private fun keysAgree(pattern: PsiElement, value: PsiElement): Boolean {
        val patternPair = pattern as? ElixirKeywordPair ?: return true
        val valuePair = value as? ElixirKeywordPair ?: return true

        return keysCanAgree(entryKey(patternPair), entryKey(valuePair)) &&
                matches(patternPair.keywordValue, valuePair.keywordValue)
    }

    /** Whether two keys may be one when judging a whole match: a key that isn't written as an atom rules nothing out. */
    private fun keysCanAgree(pattern: EntryKey?, value: EntryKey?): Boolean =
        pattern !is EntryKey.Atom || value !is EntryKey.Atom || pattern == value

    private fun linesUp(pattern: PsiElement, value: PsiElement): Boolean {
        val (heads, tail) = positions(pattern) ?: return true
        val (valueElements, valueTail) = positions(value) ?: return true

        // a cons on the right leaves the length unknown, so nothing is ruled out
        if (valueTail != null) {
            return true
        }

        val lengthAccepted = if (tail == null) heads.size == valueElements.size else heads.size <= valueElements.size

        return lengthAccepted && heads.zip(valueElements).all { (head, element) -> matches(head, element) }
    }

    /** Whether the map [value] may hold each atom key of the map [pattern], with a value that matches. */
    private fun holdsKeys(pattern: PsiElement, value: PsiElement): Boolean {
        val valueEntries = entries(value)
        // an update, or a map still being typed, may hold more keys than are written
        val open = mapEntries(value)?.let { it.isUpdate || it.errors.isNotEmpty() } == true

        return entries(pattern).filter { (key, _) -> key is EntryKey.Atom }.all { (key, element) ->
            // the last value written is the key's
            val last = valueEntries.lastOrNull { (valueKey, _) -> keysCanAgree(key, valueKey) }

            if (last == null) open else last.key !is EntryKey.Atom || matches(element, last.value)
        }
    }

    private data class Bound(val value: PsiElement, val followed: Set<PsiElement>)

    /**
     * What a name on the right of a match was itself bound to. [followed] bounds a chain of them; a read on the right
     * of `=` resolves to a strictly earlier binding, so it is insurance against that rule changing, not a live cycle.
     */
    private fun boundValues(value: PsiElement, followed: Set<PsiElement>): List<Bound> =
        // a variable read is the only shape whose binding is a match, and resolving anything else costs a stub-index
        // or decompiler round trip to reach the same empty answer
        (value as? UnqualifiedNoArgumentsCall<*>)
            ?.let { it.reference as? PsiPolyVariantReference }
            ?.multiResolve(false)
            ?.filter { it.isValidResult }
            ?.mapNotNull { it.element }
            ?.filterNot { it in followed }
            ?.flatMap { declaration ->
                PsiTreeUtil
                    .getParentOfType(declaration, Match::class.java)
                    ?.let { match ->
                        val stepped = followed + declaration

                        valuesAt(match.leftOperand(), match.rightOperand(), declaration, stepped)
                            .map { bound -> Bound(bound, stepped) }
                    }
                    .orEmpty()
            }
            .orEmpty()

    /**
     * How a shape can be taken apart by a match, and the [kinds] of term it may be: two shapes whose kinds are disjoint
     * can't be one term. Read from [ShapeTable], so a new grammar shape fails `ShapeCoverageTest` until somebody
     * classifies it rather than defaulting silently.
     */
    enum class Bucket(private val kinds: Set<TermKind>, internal val descends: Boolean) {
        /** Positions matched by index; `[h | t]` matches any list at least as long as its heads. */
        LIST(setOf(TermKind.LIST), true),
        /** Positions matched by index, counting a trailing keyword list as the single element it is. */
        TUPLE(setOf(TermKind.TUPLE), true),
        /** Keys, of which the pattern may name a subset. */
        MAP(setOf(TermKind.MAP), true),
        /** A map whose name would have to be compared before its keys, so it isn't taken apart. */
        STRUCT(setOf(TermKind.MAP), false),
        /** One key and its value, as a keyword list's elements are: a tuple of two. */
        KEYWORD_PAIR(setOf(TermKind.TUPLE), true),
        /** An atom. */
        ATOM(setOf(TermKind.ATOM), false),
        /** An integer, a float or a character. */
        NUMBER(setOf(TermKind.NUMBER), false),
        /** A `<<>>`. */
        BITSTRING(setOf(TermKind.BITSTRING), false),
        /** A string or a charlist, which is a list. */
        QUOTE(setOf(TermKind.BITSTRING, TermKind.LIST), false),
        /** Cannot be taken apart here, so a name in the pattern may carry whatever it holds. */
        OPAQUE(TermKind.entries.toSet(), false);

        internal fun holds(kind: TermKind): Boolean = kind in kinds

        internal fun disjointFrom(other: Bucket): Boolean = kinds.none(other::holds)
    }

    val classifier = ShapeTable.column(Bucket.OPAQUE) { it.destructure }

    private fun bucket(element: PsiElement): Bucket = classifier.classify(element)

    /** Whether both are one container shape, which only then is taken apart position by position or key by key. */
    private fun sameShapeAs(pattern: PsiElement, value: PsiElement): Boolean =
        bucket(pattern).let { it.descends && it == bucket(value) }

    /** Whether [pattern] and [value] can't be one term, so that a match of them raises. */
    private fun disjoint(pattern: PsiElement, value: PsiElement): Boolean = bucket(pattern).disjointFrom(bucket(value))

    /** The pair one level in from [pattern] and [value] that still contains [declaration], or none. */
    private fun descend(
        pattern: PsiElement,
        value: PsiElement,
        declaration: PsiElement
    ): List<Pair<PsiElement, PsiElement>> =
        when (bucket(pattern)) {
            Bucket.MAP -> byKey(pattern, value, declaration)
            Bucket.LIST, Bucket.TUPLE -> byPosition(pattern, value, declaration)
            Bucket.KEYWORD_PAIR -> byPairedKey(pattern, value, declaration)
            // `sameShapeAs` has already answered false, so `valuesAt` never descends into one
            Bucket.STRUCT, Bucket.ATOM, Bucket.NUMBER, Bucket.BITSTRING, Bucket.QUOTE, Bucket.OPAQUE -> emptyList()
        }

    private fun byPosition(
        pattern: PsiElement,
        value: PsiElement,
        declaration: PsiElement
    ): List<Pair<PsiElement, PsiElement>> {
        val (heads, tail) = positions(pattern) ?: return emptyList()
        val (valueElements, valueTail) = positions(value) ?: return emptyList()

        // a cons on the right leaves the value's length unknown; conservative, since `[x] = [h | t]` matches only
        // when `t` is empty
        if (valueTail != null) {
            return emptyList()
        }

        // `[h | t]` matches any list at least as long as its heads; without a tail the lengths have to agree exactly
        val linesUp = if (tail == null) heads.size == valueElements.size else heads.size <= valueElements.size

        if (!linesUp) {
            return emptyList()
        }

        val index = heads.indexOfFirst { PsiTreeUtil.isAncestor(it, declaration, false) }

        if (index != -1) {
            return listOf(heads[index] to valueElements[index])
        }

        // `[h | t]`'s tail binds nothing - issue #4067; `valuesAt`'s KDoc records why, and a test pins it
        return emptyList()
    }

    /** The positions of a tuple or list: those matched by index, and the one `[h | t]` binds the rest to. */
    private data class Positions(val heads: List<PsiElement>, val tail: PsiElement?)

    private fun positions(container: PsiElement): Positions? {
        // a tuple counts a trailing keyword list as the one element it is: `{q, k: 1, j: 2}` is a tuple of two
        val list = container as? ElixirList ?: return Positions(container.childExpressions().toList(), null)
        val (elements, cons) = list.written()

        if (cons == null) return Positions(elements, null)

        // null, not a fixed-length reading: a half-typed cons would otherwise be less conservative than a whole one
        return cons.rightOperand()?.let { tail -> Positions(elements, tail) }
    }

    /** A map pattern names a subset of the value's keys, so the sides are paired by key rather than by position. */
    private fun byKey(
        pattern: PsiElement,
        value: PsiElement,
        declaration: PsiElement
    ): List<Pair<PsiElement, PsiElement>> {
        val (key, patternElement) = entries(pattern)
            .firstOrNull { (_, element) -> PsiTreeUtil.isAncestor(element, declaration, false) }
            ?: return emptyList()
        if (key == null) {
            return emptyList()
        }

        // a duplicate key takes its last value - `%{a: 1, a: 2}` is `%{a: 2}` - so the last entry is the binding one
        val valueElement =
            entries(value).lastOrNull { (valueKey, _) -> valueKey == key }?.value ?: return emptyList()

        return listOf(patternElement to valueElement)
    }

    /**
     * A keyword list is a list of pairs, so its pairs line up by position and must then agree on the key. A pair
     * spelled as a tuple, `[{:a, x}] = [a: value]`, does match in Elixir but binds nothing here.
     */
    private fun byPairedKey(
        pattern: PsiElement,
        value: PsiElement,
        declaration: PsiElement
    ): List<Pair<PsiElement, PsiElement>> {
        val patternPair = pattern as? ElixirKeywordPair ?: return emptyList()
        val valuePair = value as? ElixirKeywordPair ?: return emptyList()

        val patternKey = entryKey(patternPair) ?: return emptyList()

        if (patternKey != entryKey(valuePair)) {
            return emptyList()
        }

        val patternValue = patternPair.keywordValue

        return if (PsiTreeUtil.isAncestor(patternValue, declaration, false)) {
            listOf(patternValue as PsiElement to valuePair.keywordValue as PsiElement)
        } else {
            emptyList()
        }
    }

    /**
     * The pairs of [element], and none at all when it is not a map. An update, `%{base | a: value}`, carries its
     * associations and keywords the same way a construction does, and only the keys it names are known here - the ones it
     * inherits from `base` are not, so they pair with nothing, as an absent key does.
     */
    private fun entries(element: PsiElement): List<MapPair> = mapEntries(element)?.pairs.orEmpty()

    /** The entries of the map [element], the only shape in the `MAP` bucket; `null` for any other. */
    private fun mapEntries(element: PsiElement): MapEntries? = (element as? ElixirMapOperation)?.mapArguments?.let(::MapEntries)
}
