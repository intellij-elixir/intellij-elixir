package org.elixir_lang.expander.interpreter

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangBitstr
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangPid
import com.ericsson.otp.erlang.OtpErlangPort
import com.ericsson.otp.erlang.OtpErlangRef
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.ericsson.otp.erlang.OtpOutputStream
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.NameArity
import org.elixir_lang.expander.Run
import org.elixir_lang.expander.differInSign
import org.elixir_lang.expander.UnorderedTerms
import org.elixir_lang.expander.termOrder
import org.elixir_lang.expander.termsEqual
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.TermKind
import org.elixir_lang.lowering.fitsAnAtom
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.unicode_util.isScalarValue
import java.math.BigInteger
import java.util.Collections
import java.util.IdentityHashMap

/** The evaluator can't follow the macro body any further, for [reason]. */
internal class Declined(val reason: String, stops: Boolean = false) : RuntimeException(reason, null, false, false) {
    /** The modules being compiled that the calls it declined in were given, any of which those calls may have written. */
    val given = Given()

    /**
     * What the value it didn't give may hold: an unknown value it declined on that came from a module being compiled
     * ([unknownOf]), the arguments a native that declined can return, and the other parts of a value it was a part of.
     */
    val holds = ArrayList<OtpErlangObject>()

    /** Whether a test of a value already evaluated threw it, which ran no code: that value isn't known. */
    var onValue = false

    /** Whether code after it raised ([InTurn]), which ends whatever holds it, as Elixir's raise would. */
    var ended = false
        private set

    /** The raise that [ended] it, where the evaluator ran it: a `rescue` or `catch` clause can take it. */
    var endedBy: Thrown? = null
        private set

    /**
     * Whether the call it declined stops the module whose code ran it, at the unit running that code: the call took a
     * definition out of a table where the expander doesn't follow it.
     */
    var stops = stops
        private set

    /** The innermost call it escaped, or `null` where it escaped none. */
    var origin: Origin? = null
        private set

    /** It escaped [call], its [origin] where it has none yet. */
    fun from(call: Origin?): Declined {
        if (origin == null) origin = call

        return this
    }

    /** It escaped [call], its [origin] where it has none yet; [call] is built only then. */
    inline fun from(call: () -> Origin?): Declined = if (origin == null) from(call()) else this

    /** [reason], and the call it escaped, written the same on every run. */
    fun described(): String = origin?.let { "$reason in ${it.written()}" } ?: reason

    /**
     * Takes in [other], a decline of code it ran: what that code was given, and its stop; and, where [other]'s value is
     * a part of its own, what that value [holds].
     */
    fun absorb(other: Declined, holds: Boolean = true) {
        given.add(other.given)
        if (holds) this.holds += other.holds
        if (other.stops) stops = true
    }

    /** A decline that keeps only the [reason] and [origin] of this one. */
    fun keepingOrigin(): Declined = Declined(reason).from(origin)

    /** It [ended], by [raise]. */
    fun end(raise: Thrown?) {
        ended = true
        endedBy = raise
    }

    /** A clause took the raise that [ended] it, so it ends nothing. */
    fun caught() {
        ended = false
        endedBy = null
    }
}

/** A call a [Declined] escaped. */
internal sealed interface Origin {
    /** The call as `callee(arguments)`, each of its terms named as a decline names one. */
    fun written(): String

    /** [receiver]`:`[function] given [args]. */
    class Call(
        private val receiver: OtpErlangObject,
        private val function: String,
        private val args: List<OtpErlangObject>,
    ) : Origin {
        override fun written() = "${argument(receiver)}:${argument(OtpErlangAtom(function))}${arguments(args)}"
    }

    /** [function], an `fn` or a value not known, applied to [args]. */
    class Apply(private val function: OtpErlangObject, private val args: List<OtpErlangObject>) : Origin {
        override fun written() = argument(function) + arguments(args)
    }

    /** The field [key] of [receiver], read. */
    class Field(private val receiver: OtpErlangObject, private val key: String) : Origin {
        override fun written() = "${argument(receiver)}.$key"
    }

    /** The `Enumerable` implementation of [value], which a `for` generator calls. */
    class Enumerable(private val value: OtpErlangObject) : Origin {
        override fun written() = "Enumerable${arguments(listOf(value))}"
    }

    /** The macro [module]`.`[name]`/`[arity], declined before its arguments were quoted. */
    class Macro(private val module: String, private val name: String, private val arity: Int) : Origin {
        override fun written() = "${argument(OtpErlangAtom(module))}:${argument(OtpErlangAtom(name))}/$arity"
    }
}

private fun arguments(args: List<OtpErlangObject>): String = args.joinToString(",", "(", ")") { argument(it) }

private fun argument(term: OtpErlangObject): String = StringUtil.first(Named(term).text, ARGUMENT_CHARACTERS, true)

/** The characters of an argument an origin writes. */
private const val ARGUMENT_CHARACTERS = 200

/**
 * The modules being compiled that calls were given: each whose atom an argument is or holds, or whose function an
 * external fun it holds is, and [every] one where an argument is or holds a [ModuleUnknown]. Any other unknown value,
 * which didn't come from a module, gives none.
 */
internal class Given {
    val modules = HashSet<String>()

    /** Modules being compiled, by name, of which the calls were given only some attributes to write ([AttributesWritten]). */
    val attributes = HashMap<String, MutableSet<String>>()

    // The attributes of those modules that reading rested on: where the calls write one, it may have read wrongly.
    private val read = HashMap<String, MutableSet<String>>()

    // What the calls whose effects the walk applies write: those effects mark it, and this only meets what was read.
    private val applied = HashMap<String, MutableSet<String>>()

    var every = false
        private set

    /** Every module being compiled: a value that counts as giving them ([ModuleUnknown]) couldn't be produced. */
    fun all() {
        every = true
    }

    // Each term walked, by identity, so one that several calls a decline left share is walked once.
    private val walked: MutableSet<OtpErlangObject> = Collections.newSetFromMap(IdentityHashMap())

    /** Adds what [other] was given. */
    fun add(other: Given) {
        every = every || other.every
        modules += other.modules
        other.attributes.forEach { (module, names) -> attributes.getOrPut(module, ::HashSet) += names }
        other.read.forEach { (module, names) -> read.getOrPut(module, ::HashSet) += names }
        other.applied.forEach { (module, names) -> applied.getOrPut(module, ::HashSet) += names }
        givenWhereReadWritten()
    }

    /** Adds that the calls write [written] of its module. */
    fun written(written: AttributesWritten) {
        attributes.getOrPut(written.module, ::HashSet) += written.names
        read.getOrPut(written.module, ::HashSet) += written.read
        givenWhereReadWritten()
    }

    private fun givenWhereReadWritten() {
        read.forEach { (module, names) ->
            if (names.any { it in attributes[module].orEmpty() || it in applied[module].orEmpty() }) modules += module
        }
    }

    /** Whether there are none. */
    val none get() = !every && modules.isEmpty() && attributes.isEmpty()

    /** Whether [module] is one of these. */
    operator fun contains(module: String) = every || module in modules

    /** Each of [compiling], by name, that these are. */
    fun <T> of(compiling: Map<String, T>): Collection<T> = if (every) compiling.values else modules.mapNotNull(compiling::get)

    /** Adds the modules of [compiling] that [args], a call's, give it. */
    fun add(args: List<OtpErlangObject>, compiling: Set<String>) {
        if (compiling.isEmpty()) return

        anyHeld(args, walked) { term ->
            when (term) {
                ModuleUnknown -> every = true
                is AttributesWritten -> written(term)
                is EffectWritten -> {
                    applied.getOrPut(term.module, ::HashSet) += term.names
                    givenWhereReadWritten()
                }
                is OtpErlangAtom -> term.atomValue().takeIf { it in compiling }?.let(modules::add)
                is OtpErlangExternalFun -> term.module.takeIf { it in compiling }?.let(modules::add)
                else -> {}
            }

            every
        }
    }
}

/**
 * Whether [visit] gives `true` for a term [terms] hold, each walked once in [walked]: the terms themselves, a
 * [Holding]'s parts, a [Closure]'s [marks][Closure.marks], and the elements of a tuple, list or map.
 */
internal inline fun anyHeld(
    terms: List<OtpErlangObject>,
    walked: MutableSet<OtpErlangObject> = Collections.newSetFromMap(IdentityHashMap()),
    visit: (OtpErlangObject) -> Boolean,
): Boolean {
    val pending = ArrayDeque(terms)

    while (pending.isNotEmpty()) {
        ProgressManager.checkCanceled()

        val term = pending.removeLast()

        if (!walked.add(term)) continue
        if (visit(term)) return true

        forEachPart(term) { pending.addLast(it) }
    }

    return false
}

/** Each term [term] holds directly: a [Holding]'s parts, a [Closure]'s [marks][Closure.marks], and the elements of a tuple, list or map. */
internal inline fun forEachPart(term: OtpErlangObject, part: (OtpErlangObject) -> Unit) {
    when (term) {
        is Holding -> term.parts.forEach(part)
        is Closure -> term.marks().forEach(part)
        is OtpErlangTuple -> term.elements().forEach(part)
        is OtpErlangList -> {
            term.elements().forEach(part)
            term.lastTail?.let(part)
        }
        is OtpErlangMap -> {
            term.keys().forEach(part)
            term.values().forEach(part)
        }
        else -> {}
    }
}

/** Whether [term] is a function: a [Closure] or an external fun. */
internal fun isFunction(term: OtpErlangObject): Boolean = term is Closure || term is OtpErlangExternalFun

/** Whether a function is held in any of [terms] ([anyHeld]). */
internal fun holdsAFunction(terms: List<OtpErlangObject>): Boolean = anyHeld(terms, visit = ::isFunction)

/** Declines for [reason], each `%s` in which names the next of [terms]. */
internal fun decline(reason: String, vararg terms: OtpErlangObject): Nothing =
    throw Declined(if (terms.isEmpty()) reason else reason.format(*terms.map { Named(it).text }.toTypedArray()))

/**
 * [term] as a decline names it, cut short with `...` after its first [NAMED_NODES] nodes: a term can hold one part in
 * many places, so writing it whole can take as long as walking it. An integer wider than [NAMED_BITS] is `...` too:
 * writing its digits costs more than its width, 167 ms at 2^21 bits.
 */
private class Named(term: OtpErlangObject) {
    private val written = StringBuilder()
    private var nodes = NAMED_NODES

    init {
        write(term)
    }

    val text: String get() = written.toString()

    private fun write(term: OtpErlangObject) {
        ProgressManager.checkCanceled()

        if (nodes-- == 0) written.append("...")
        if (nodes < 0) return

        when (term) {
            is OtpErlangTuple -> sequence("{", term.elements().asList(), "}")
            is OtpErlangList -> sequence("[", term.elements().asList(), "]", term.lastTail)
            is OtpErlangMap -> {
                written.append("#{")

                for ((index, entry) in entries(term).withIndex()) {
                    if (nodes < 0) break
                    if (index > 0) written.append(",")
                    write(entry.first)
                    written.append(" => ")
                    write(entry.second)
                }

                written.append("}")
            }
            is OtpErlangLong if term.bitLength() > NAMED_BITS -> written.append("...")
            // Their ids number the processes, references and ports a run has made, so differ between runs.
            is OtpErlangPid -> written.append("#Pid")
            is OtpErlangRef -> written.append("#Ref")
            is OtpErlangPort -> written.append("#Port")
            else -> written.append(term)
        }
    }

    /** [elements] and [tail] between [open] and [close], as many as are written before the nodes run out. */
    private fun sequence(open: String, elements: List<OtpErlangObject>, close: String, tail: OtpErlangObject? = null) {
        written.append(open)

        for ((index, element) in elements.withIndex()) {
            if (nodes < 0) break
            if (index > 0) written.append(",")
            write(element)
        }

        if (tail != null && nodes >= 0) {
            written.append("|")
            write(tail)
        }

        written.append(close)
    }
}

/** The nodes of a term a decline names: enough to tell the term, far fewer than one sharing its parts can hold. */
private const val NAMED_NODES = 32

/** The widest integer a decline writes, whose digits take less time to write than the longest atom's 255 characters. */
private const val NAMED_BITS = 1024

/** An exception of class [kind] (`error`, `throw` or `exit`) the body raised, with its [reason] and [stacktrace]. */
internal class Thrown(val kind: String, val reason: OtpErlangObject, val stacktrace: OtpErlangObject) :
    RuntimeException(null, null, false, false)

/**
 * A value the evaluator doesn't know: an [Unknown], of any type, a [Holding], a [ModuleUnknown], an [UnknownBoolean],
 * an [UnknownInteger], a [GuardUnknown] or a [CompiledRegex].
 */
internal sealed class UnknownValue(
    /** Whether the value came from no module being compiled, so holds none ([holdsNoModule]). */
    val fromNoModule: Boolean,
) : OtpErlangObject() {
    override fun encode(buf: OtpOutputStream) = decline("an unknown value has no external form")

    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    override fun toString() = "#Unknown"
}

/** A value the evaluator doesn't know that came from no module. */
internal object Unknown : UnknownValue(fromNoModule = true) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = Unknown
}

/** What Elixir's compiler put in a regex it compiled: its bytes aren't known, but nothing refuses them. */
internal object CompiledRegex : UnknownValue(fromNoModule = true) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = CompiledRegex
}

/**
 * A value the evaluator doesn't know that came from a module being compiled, as a `__CALLER__` or `__ENV__` field
 * [Env][org.elixir_lang.expander.Env] doesn't hold does: it may be or hold any of them ([Given]).
 */
internal object ModuleUnknown : UnknownValue(fromNoModule = false) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = ModuleUnknown
}

/**
 * What code holds of a module being compiled that it was read as writing [names] of ([Given]), that reading resting on
 * the values of [read] there: never a value of the code.
 */
internal class AttributesWritten(val module: String, val names: Set<String>, val read: Set<String>) :
    UnknownValue(fromNoModule = false)

/** What code holds of a call whose effect the walk applies: that it writes [names] of [module] ([Given]), never a value of the code. */
internal class EffectWritten(val module: String, val names: Set<String>) : UnknownValue(fromNoModule = false)

/** A value the evaluator doesn't know, built from [parts] it does, any of which may be or hold a module being compiled. */
internal class Holding(val parts: List<OtpErlangObject>) : UnknownValue(fromNoModule = false)

/**
 * A function of two arguments that a [Holding] may be, whose code calls some of a struct's own ([StructCode]) for a
 * value: `Enumerable` calls it, and any struct may reach it from the code that enumerates it.
 */
internal object ProtocolCaller : UnknownValue(fromNoModule = false) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = ProtocolCaller
}

/** What a [Holding] in a config holds of a key the config may leave unset, so the app's `.app` answers ([completed]): never a value. */
internal object LeftToAppFile : UnknownValue(fromNoModule = false) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = LeftToAppFile
}

/** A boolean the evaluator doesn't know: `true` or `false`, never another value, and so no module being compiled. */
internal object UnknownBoolean : UnknownValue(fromNoModule = true) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = UnknownBoolean

    override fun toString() = "#UnknownBoolean"
}

/** An integer the evaluator doesn't know, and so no module being compiled. */
internal object UnknownInteger : UnknownValue(fromNoModule = true) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = UnknownInteger

    override fun toString() = "#UnknownInteger"
}

/**
 * What a guard's code, a call or a binary's build, gives where it may have raised, which fails the guard: a value not
 * known that may be that failure, so never read as a value, and no module being compiled.
 */
internal object GuardUnknown : UnknownValue(fromNoModule = true) {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = GuardUnknown

    override fun toString() = "#GuardUnknown"
}

/**
 * The values [term] may be: itself where it is known, `true` and `false` for [UnknownBoolean], `null` where it may be
 * any.
 */
internal fun possibleValues(term: OtpErlangObject): List<OtpErlangObject>? =
    when {
        term === UnknownBoolean -> BOOLEANS
        isUnknown(term) -> null
        else -> listOf(term)
    }

/** A binary that stands for [UnknownBinary] in a type test. */
private val SOME_BINARY = OtpErlangBinary(ByteArray(0))

/** An integer that stands for [UnknownInteger] in a type test. */
internal val SOME_INTEGER = OtpErlangLong(0)

/** A function that stands for any in a type test. */
internal val SOME_FUNCTION = OtpErlangExternalFun("erlang", "self", 0)

/** [term], or a term of its type where it is a binary or an integer not known, whose type alone is known. */
internal fun sampled(term: OtpErlangObject): OtpErlangObject =
    when {
        term === UnknownBinary -> SOME_BINARY
        term === UnknownInteger -> SOME_INTEGER
        else -> term
    }

/** As [sampled], and `true` for [UnknownBoolean]. */
internal fun typeSample(term: OtpErlangObject): OtpErlangObject = possibleValues(term)?.first() ?: sampled(term)

/** The kind [term] is of, whether or not its value is known, or `null` where that isn't known either. */
internal fun kindOf(term: OtpErlangObject): TermKind? = TermKind.of(typeSample(term))

/** Whether each of [values] is `true`, `false` or [UnknownBoolean]. */
internal fun allBooleans(values: List<OtpErlangObject>): Boolean =
    values.all { it === UnknownBoolean || it in BOOLEANS }

/** Whether [value] is a binary, or [UnknownBinary]. */
internal fun isBinaryValue(value: OtpErlangObject): Boolean = value === UnknownBinary || (value as? OtpErlangBitstr)?.pad_bits() == 0

/**
 * What [values], each a value code may give, join to where they aren't one known term: a boolean not known where each is
 * a boolean, a binary not known where each is a binary, else a value not known that holds what they may hold
 * ([unknownOf]).
 */
internal fun joinedUnknown(values: List<OtpErlangObject>): OtpErlangObject =
    if (allBooleans(values)) UnknownBoolean else unknownBinaryOf(values)

/** A binary not known where each of [results] is a binary, as their concatenation then is, else [unknownOf]. */
internal fun unknownBinaryOf(results: List<OtpErlangObject>): OtpErlangObject =
    if (results.all(::isBinaryValue)) UnknownBinary else unknownOf(results)

/**
 * The raise of code that raises whichever way it went, raising each of [raised], where they are one raise: one kind, one
 * known reason and one known stacktrace. `null` where they aren't, as a handler can't be chosen over a reason not known.
 */
internal fun joinedRaise(raised: List<Thrown>): Thrown? {
    val first = raised.first()
    if (raised.any { it.kind != first.kind }) return null
    if (!oneKnownTerm(raised.map { it.reason }) || !oneKnownTerm(raised.map { it.stacktrace })) return null

    return first
}

/**
 * What [values], each a value a run may give, join to: the one known term they all are, else, where they are all
 * integers and [integers] says so, an integer not known, else [joinedUnknown]. Only a `try` asks for the integer: a type
 * test of one is then known, and a `try` whose value is known leaves out what its `rescue` gives, or writes.
 */
internal fun joinOf(values: List<OtpErlangObject>, integers: Boolean = false): OtpErlangObject =
    when {
        oneKnownTerm(values) -> values[0]
        integers && values.all { it === UnknownInteger || it is OtpErlangLong } -> UnknownInteger
        else -> joinedUnknown(values)
    }

/**
 * Whether [term] holds no module being compiled: an [UnknownValue] from none, [UnknownBinary], a number or a binary.
 */
internal fun holdsNoModule(term: OtpErlangObject): Boolean =
    term is UnknownValue && term.fromNoModule || term === UnknownBinary || isNumber(term) || term is OtpErlangBitstr

/** Whether [term] is a value not known that may be or hold a module being compiled: a [Holding] or [ModuleUnknown]. */
internal fun fromCompiling(term: OtpErlangObject): Boolean = term is Holding || term === ModuleUnknown

/** Whether [term] may be a struct of any module: a [ModuleUnknown], or a map whose `__struct__` isn't known. */
internal fun mayBeAnyStruct(term: OtpErlangObject): Boolean =
    term === ModuleUnknown || (term as? OtpErlangMap)?.get(STRUCT)?.let(::isUnknown) == true

/**
 * Whether [unknown] is a [Holding] that holds [part] already, so [unknownOf] of both would hold nothing more: each term
 * [part] is built from holds no module ([holdsNoModule]) or is one [unknown] is built from.
 */
internal fun holdsAlready(unknown: OtpErlangObject, part: OtpErlangObject): Boolean {
    if (unknown !is Holding) return false
    if (part === unknown) return true

    // A leaf [unknown] shares is found by identity, without a compare: no leaf of [part] is a [Holding] it walked.
    val walked = Collections.newSetFromMap(IdentityHashMap<OtpErlangObject, Boolean>())
    val held = builtFrom(unknown, walked)
    // One memo across every pair of leaves, so a part they share is compared once.
    val same = SameTerm(held = true)

    return builtFrom(part).all { leaf -> holdsNoModule(leaf) || leaf in walked || held.any { same.same(it, leaf) } }
}

/**
 * The terms [term] is built from through its [Holding]s, each part read once, every term the walk reaches gathered in
 * [walked]: [term] itself where it is none.
 */
private fun builtFrom(
    term: OtpErlangObject,
    walked: MutableSet<OtpErlangObject> = Collections.newSetFromMap(IdentityHashMap()),
): List<OtpErlangObject> {
    if (term !is Holding) return listOf(term)

    val leaves = ArrayList<OtpErlangObject>()
    val pending = ArrayDeque<OtpErlangObject>(listOf(term))

    while (pending.isNotEmpty()) {
        ProgressManager.checkCanceled()

        val next = pending.removeLast()

        if (!walked.add(next)) continue
        if (next is Holding) pending.addAll(next.parts) else leaves += next
    }

    return leaves
}

/**
 * A value the evaluator doesn't know, built from [parts]: it came from a module being compiled where one of them did. A
 * number or a binary holds no module, so a value built from one and an unknown is that unknown, and a call given it
 * again is the same call ([RunningCall]); a value built from one [Holding] alone is that [Holding]. One built from a
 * [GuardUnknown] is a [GuardUnknown], as it may be the guard's failure.
 */
internal fun unknownOf(parts: List<OtpErlangObject>): UnknownValue {
    if (parts.any { it === GuardUnknown }) return GuardUnknown

    val adding = ArrayList<OtpErlangObject>()

    for (part in parts) {
        if (part === ModuleUnknown) return ModuleUnknown
        if (!holdsNoModule(part)) adding += part
    }

    return if (adding.isEmpty()) Unknown else adding.singleOrNull() as? Holding ?: Holding(adding)
}

/** [value], with what [appFile] gives in place of [LeftToAppFile] where it is built from that. */
internal fun completed(value: UnknownValue, appFile: () -> List<OtpErlangObject>): UnknownValue {
    val (left, parts) = builtFrom(value).partition { it === LeftToAppFile }

    return if (left.isEmpty()) value else unknownOf(parts + appFile())
}

/**
 * A binary whose bytes the evaluator doesn't know, such as a message built by `inspect`: a binary segment takes it, as
 * `String.Chars` does, where anything that reads its bytes declines.
 */
internal object UnknownBinary : OtpErlangObject() {
    // Java serialization calls it.
    @Suppress("unused")
    private fun readResolve(): Any = UnknownBinary

    override fun encode(buf: OtpOutputStream) = decline("an unknown value has no external form")

    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    override fun toString() = "#UnknownBinary"
}

/** Whether [term] is an [UnknownValue] or [UnknownBinary]. */
internal fun isUnknown(term: OtpErlangObject) = term is UnknownValue || term === UnknownBinary

/** Whether a closure's code, read as [UnseenCode], changes nothing, given functions that change nothing at the indices given. */
internal typealias ClosureCode = (UnseenCode, Set<Int>) -> Boolean

/**
 * An `fn`, or a capture, that [invoke]s its clauses with [arity] arguments, and the values it holds ([marks]), so a call
 * given it is given them ([Given]). [invoke] may give its body's call in tail position, made but not run, which only
 * [Evaluation.apply] runs, so nothing else calls it.
 */
internal class Closure(
    val arity: Int,
    val marks: () -> List<OtpErlangObject> = { emptyList() },
    /** The `fn` the closure is of, where it is one the evaluator built from code. */
    val fn: ElixirAst? = null,
    /** The run whose state its body reads, where the evaluator built it from code. */
    val run: Run? = null,
    /** Reads its code without running it, `null` where the evaluator didn't build it from code. */
    val code: ClosureCode? = null,
    val invoke: (List<OtpErlangObject>) -> OtpErlangObject,
) :
    OtpErlangFun(OtpErlangPid("nonode@nohost", 0, 0, 0), "erl_eval", 0L, 0L, arrayOf()) {
    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    override fun toString() = "#Function<closure/$arity>"
}

internal val TRUE = OtpErlangAtom("true")
internal val FALSE = OtpErlangAtom("false")
internal val BOOLEANS = listOf(TRUE, FALSE)
internal val NIL = OtpErlangAtom("nil")
internal val EMPTY = OtpErlangList()
internal val STRUCT = OtpErlangAtom("__struct__")
internal val MACRO_ENV = OtpErlangAtom("Elixir.Macro.Env")

/** A value no code the expander reads gave: it may be a struct of any module, and names none being compiled. */
internal val ANY_STRUCT: UnknownValue = unknownOf(listOf(OtpErlangMap(arrayOf(STRUCT), arrayOf(Unknown))))

/**
 * The atom [name]. Past an atom's 255 characters it declines: Elixir refuses such an alias, or `__MODULE__`, when it
 * compiles the macro's own module (`elixir_aliases:concat/1`), and a builder that raises `system_limit` says so first.
 */
internal fun atom(name: String): OtpErlangAtom =
    if (fitsAnAtom(name)) OtpErlangAtom(name) else decline("an atom of over 255 characters")

internal fun bool(value: Boolean) = if (value) TRUE else FALSE

internal fun integer(value: Long) = OtpErlangLong(value)

internal fun integer(value: BigInteger) = OtpErlangLong(value)

internal fun binary(text: String) = OtpErlangBinary(text.toByteArray(Charsets.UTF_8))

internal fun tuple(vararg elements: OtpErlangObject) = OtpErlangTuple(arrayOf(*elements))

internal fun list(elements: List<OtpErlangObject>) = OtpErlangList(elements.toTypedArray())

/** [text]'s code points, each an integer. */
internal fun codePoints(text: String): List<OtpErlangObject> = charlist(text).elements().asList()

/** [text] as a list of its code points. */
internal fun charlist(text: String): OtpErlangList = OtpErlangList(text)

/** [term] where it is a Unicode code point, which a surrogate isn't, `null` where it is something else. */
internal fun codePoint(term: OtpErlangObject): Int? = smallInt(term)?.takeIf { isScalarValue(it.toLong()) }

/** The text of [term], a proper list of code points; `null` where it is not one. */
internal fun charlistText(term: OtpErlangObject): String? =
    when (val known = seen(term)) {
        is OtpErlangString -> known.stringValue()
        else -> properElements(known)?.let { elements ->
            String(IntArray(elements.size) { codePoint(seen(elements[it])) ?: return null }, 0, elements.size)
        }
    }

/**
 * `[heads | tail]`, unknown where [tail] is: how many cells follow, and whether the list is proper, aren't known, but it
 * holds [heads].
 */
internal fun cons(heads: List<OtpErlangObject>, tail: OtpErlangObject): OtpErlangObject =
    when {
        heads.isEmpty() -> tail
        tail is UnknownValue -> unknownOf(heads + tail)
        // A list of bytes decodes as a string, which is as proper a tail as the list it is.
        tail is OtpErlangString -> list(heads + cells(tail)!!.first)
        tail is OtpErlangList && tail.lastTail == null -> list(heads + tail.elements())
        tail is OtpErlangList -> OtpErlangList((heads + tail.elements()).toTypedArray(), tail.lastTail)
        else -> OtpErlangList(heads.toTypedArray(), tail)
    }

/** A bitstring of [bytes] with [padBits] unused bits in its last byte, a binary where there are none. */
internal fun bitstring(bytes: ByteArray, padBits: Int): OtpErlangBitstr =
    if (padBits == 0) OtpErlangBinary(bytes) else OtpErlangBitstr(bytes, padBits)

/**
 * A map of [entries] in their order, a later value replacing an earlier one at a key exactly equal to it at [level].
 * Declines where the two keys differ in a zero's sign.
 */
internal fun mapOf(entries: List<Pair<OtpErlangObject, OtpErlangObject>>, level: ElixirLanguageLevel): OtpErlangMap {
    val keys = mutableListOf<OtpErlangObject>()
    val values = mutableListOf<OtpErlangObject>()
    val byHash = mutableMapOf<Int, MutableList<Int>>()

    for ((key, value) in entries) {
        known(key)
        // Two captures of one function are one key in Elixir, but a closure is equal only to itself.
        if (holdsClosure(key)) decline("a function in a map key")

        val hashed = hash(key)
        val at = indexIn(keys, key, level, byHash[hashed].orEmpty())

        if (at == null) {
            byHash.getOrPut(hashed, ::mutableListOf) += keys.size
            keys += key
            values += value
        } else {
            // Which of the two the map keeps depends on how the VM holds it and on what the compiler folded.
            if (keys[at] !== key && holdsFloat(key) && differInSign(keys[at], key)) {
                decline("which of %s and %s a map keeps", keys[at], key)
            }
            values[at] = value
        }
    }

    return OtpErlangMap(keys.toTypedArray(), values.toTypedArray())
}

/** [map]'s value at the key exactly equal to [key] at [level], or `null` where it has none. */
internal fun valueAt(map: OtpErlangMap, key: OtpErlangObject, level: ElixirLanguageLevel): OtpErlangObject? {
    val keys = map.keys().asList()

    return indexIn(keys, known(key), level, keys.indices)?.let { map.values()[it] }
}

/**
 * The index of the one of [keys] exactly equal to [key] at [level]. A key holding a float is compared with each key
 * holding one, as `hashCode` parts `0.0` from `-0.0` on every OTP; any other only with the [candidates], which hold
 * every key of its [hash].
 */
private fun indexIn(
    keys: List<OtpErlangObject>,
    key: OtpErlangObject,
    level: ElixirLanguageLevel,
    candidates: Iterable<Int>,
): Int? =
    if (holdsFloat(key)) keys.indices.firstOrNull { holdsFloat(keys[it]) && equal(keys[it], key, true, level) }
    else candidates.firstOrNull { sameTerm(keys[it], key, held = true) }

/** [term]'s `hashCode` with each string in it as the list of integers it is, as [sameTerm] compares them. */
private fun hash(term: OtpErlangObject): Int = listed(term).hashCode()

/**
 * [term] with each string in it as the list of integers it is, [term] itself where it holds none. Each part [term] holds
 * in many places is listed once, by [seen], so the copy shares it as [term] does.
 */
private fun listed(
    term: OtpErlangObject,
    seen: MutableMap<OtpErlangObject, OtpErlangObject> = IdentityHashMap(),
): OtpErlangObject {
    seen[term]?.let { return it }
    ProgressManager.checkCanceled()

    val listed = when (term) {
        is OtpErlangString -> charlist(term.stringValue())
        is OtpErlangTuple -> {
            val elements = term.elements().map { listed(it, seen) }

            if (elements.indices.none { elements[it] !== term.elementAt(it) }) term else OtpErlangTuple(elements.toTypedArray())
        }
        is OtpErlangList -> {
            val elements = term.elements().map { listed(it, seen) }
            val tail = term.lastTail?.let { listed(it, seen) }

            when {
                elements.indices.none { elements[it] !== term.elementAt(it) } && tail === term.lastTail -> term
                tail == null -> OtpErlangList(elements.toTypedArray())
                else -> OtpErlangList(elements.toTypedArray(), tail)
            }
        }
        is OtpErlangMap -> {
            val keys = term.keys()
            val values = term.values()
            val listedKeys = keys.map { listed(it, seen) }
            val listedValues = values.map { listed(it, seen) }

            if (keys.indices.none { listedKeys[it] !== keys[it] || listedValues[it] !== values[it] }) {
                term
            } else {
                OtpErlangMap(listedKeys.toTypedArray(), listedValues.toTypedArray())
            }
        }
        else -> term
    }

    seen[term] = listed

    return listed
}

/** Whether [left] and [right] are one known term ([sameTerm]): two parts either of which isn't known are never one. */
internal fun sameKnownTerm(left: OtpErlangObject, right: OtpErlangObject): Boolean = sameTerm(left, right, held = false)

/** Whether [terms] are all one known term ([sameKnownTerm]), the first walked once however often it appears; not where none is. */
internal fun oneKnownTerm(terms: List<OtpErlangObject>): Boolean {
    val first = terms.firstOrNull() ?: return false
    // Where another term is one known term with the first, the first holds nothing not known, so only a first alone is
    // walked for that.
    val others = terms.filter { it !== first }

    return if (others.isEmpty()) !holdsUnknown(first) else others.all { sameKnownTerm(it, first) }
}

/**
 * Whether [left] and [right] are one term: as `equals` says, but with a string the list of integers it is, and `0.0`
 * and `-0.0` two floats ([differInSign]), where `equals` takes each pair for one. Two parts either of which isn't known
 * are one only where [held] and they are one value the evaluator holds. Each pair of containers is compared once, and it
 * checks for cancellation at each node, as a term can hold one part in many places.
 */
internal fun sameTerm(left: OtpErlangObject, right: OtpErlangObject, held: Boolean): Boolean =
    if (left === right) held || !holdsUnknown(left) else SameTerm(held, root = left).same(left, right)

private class SameTerm(private val held: Boolean, root: OtpErlangObject? = null) {
    private val compared = Pairs<Boolean>(root)

    fun same(left: OtpErlangObject, right: OtpErlangObject): Boolean {
        ProgressManager.checkCanceled()

        if (left === right && held) return true

        compared[left, right]?.let { return it }

        val same = when {
            isUnknown(left) || isUnknown(right) -> false
            left is OtpErlangString && right is OtpErlangString -> left == right
            left is OtpErlangTuple ->
                right is OtpErlangTuple && left.arity() == right.arity() &&
                    (0 until left.arity()).all { same(left.elementAt(it), right.elementAt(it)) }
            left is OtpErlangMap -> right is OtpErlangMap && left.arity() == right.arity() && sameEntries(left, right)
            left is OtpErlangDouble -> left == right && !differInSign(left, right)
            left is OtpErlangList && right is OtpErlangList ->
                left.arity() == right.arity() && (0 until left.arity()).all { same(left.elementAt(it), right.elementAt(it)) } &&
                    sameTails(left.lastTail, right.lastTail)
            else -> {
                // A string is the list of integers it is, made only where the other side may be a list too.
                val lefts = if (right is OtpErlangList || right is OtpErlangString) cells(left) else null
                val rights = lefts?.let { cells(right) }

                if (lefts != null && rights != null) {
                    val (leftElements, leftTail) = lefts
                    val (rightElements, rightTail) = rights

                    leftElements.size == rightElements.size && leftElements.indices.all { same(leftElements[it], rightElements[it]) } &&
                        sameTails(leftTail, rightTail)
                } else {
                    left == right
                }
            }
        }

        compared[left, right] = same

        return same
    }

    private fun sameTails(left: OtpErlangObject?, right: OtpErlangObject?): Boolean =
        if (left == null || right == null) left === right else same(left, right)

    /** A key of [left] is one of [right]'s where they are one term, which only keys of one [hash] can be. */
    private fun sameEntries(left: OtpErlangMap, right: OtpErlangMap): Boolean {
        val keys = right.keys().asList()
        val values = right.values()
        val byHash = keys.indices.groupBy { hash(keys[it]) }

        return entries(left).all { (key, value) ->
            byHash[hash(key)].orEmpty().firstOrNull { same(keys[it], key) }?.let { same(values[it], value) } == true
        }
    }
}

internal fun entries(map: OtpErlangMap): List<Pair<OtpErlangObject, OtpErlangObject>> = map.keys().zip(map.values())

/** [term], which must hold nothing unknown ([isUnknown]), as a map key or a compared term must. */
internal fun known(term: OtpErlangObject): OtpErlangObject =
    if (holdsUnknown(term)) throw onUnknown() else term

/** Whether [term] is or holds anything unknown ([isUnknown]). */
internal fun holdsUnknown(term: OtpErlangObject): Boolean = holds(term, ::isUnknown)

/** Whether [term] is or holds a [Closure]. */
internal fun holdsClosure(term: OtpErlangObject): Boolean = holds(term) { it is Closure }

private fun holdsFloat(term: OtpErlangObject): Boolean = holds(term) { it is OtpErlangDouble }

/** Whether [term] or a part of it [matches], each of its shared parts read once. */
private fun holds(term: OtpErlangObject, matches: (OtpErlangObject) -> Boolean): Boolean {
    val read = Collections.newSetFromMap(IdentityHashMap<OtpErlangObject, Boolean>())

    fun holds(term: OtpErlangObject): Boolean {
        ProgressManager.checkCanceled()

        return read.add(term) && (
            matches(term) || when (term) {
                is OtpErlangTuple -> term.elements().any(::holds)
                is OtpErlangList -> term.elements().any(::holds) || term.lastTail?.let(::holds) == true
                is OtpErlangMap -> term.keys().any(::holds) || term.values().any(::holds)
                else -> false
            }
        )
    }

    return holds(term)
}

/**
 * What a walk over two terms answered for each pair of containers it met, so that it compares each pair the terms share
 * once. A pair whose left is a leaf, which costs less to answer again than to remember, is never kept, nor is one whose
 * left is the [root], as the walk's first pair is answered last, with nothing left to read it.
 */
internal class Pairs<R : Any>(private val root: OtpErlangObject? = null) {
    /** Made at the first pair kept. */
    private var answers: IdentityHashMap<OtpErlangObject, IdentityHashMap<OtpErlangObject, R>>? = null

    operator fun get(left: OtpErlangObject, right: OtpErlangObject): R? =
        if (isContainer(left)) answers?.get(left)?.get(right) else null

    operator fun set(left: OtpErlangObject, right: OtpErlangObject, answer: R) {
        if (isContainer(left) && left !== root) {
            // A left container mostly meets one right, the one at its place in the other term, and most terms walked are small.
            val answers = answers ?: IdentityHashMap<OtpErlangObject, IdentityHashMap<OtpErlangObject, R>>(4).also { answers = it }

            answers.getOrPut(left) { IdentityHashMap(2) }[right] = answer
        }
    }
}

/**
 * The containers a walk over one term has walked, so that it reads each part the term shares once. A leaf, which costs
 * less to read again than to remember, is never kept.
 */
internal class WalkedParts {
    /** Made at the first container. */
    private var walked: MutableSet<OtpErlangObject>? = null

    /** Whether [term] is a container walked before; it is walked from now. */
    fun again(term: OtpErlangObject): Boolean {
        if (!isContainer(term)) return false

        val walked = walked ?: Collections.newSetFromMap(IdentityHashMap<OtpErlangObject, Boolean>()).also { walked = it }

        return !walked.add(term)
    }
}

private fun isContainer(term: OtpErlangObject): Boolean =
    term is OtpErlangTuple || term is OtpErlangMap || term is OtpErlangList

/**
 * An attribute's [value], as the escaped value `@` gives in a function evaluates to. A part the term doesn't know, other
 * than a float, came from the module being compiled that holds it ([ModuleUnknown]).
 */
internal fun otpOf(value: Term): OtpErlangObject {
    ProgressManager.checkCanceled()

    return when (value) {
        is Term.Atom -> atom(value.name)
        is Term.Integer -> integer(value.value)
        is Term.Binary -> value.bytes?.let(::OtpErlangBinary) ?: UnknownBinary
        is Term.List -> cons(value.elements.map(::otpOf), value.tail?.let(::otpOf) ?: EMPTY)
        is Term.Pair -> tuple(otpOf(value.first), otpOf(value.second))
        is Term.Tuple -> OtpErlangTuple(value.elements.map(::otpOf).toTypedArray())
        Term.NonTuple -> Unknown
        is Term.Node, Term.Unexpanded -> ModuleUnknown
    }
}

/** A list's elements and its tail, `null` for `[]`; `null` itself for a term that isn't a list. */
internal fun cells(term: OtpErlangObject): Pair<List<OtpErlangObject>, OtpErlangObject?>? =
    when (term) {
        is OtpErlangList -> term.elements().asList() to term.lastTail
        is OtpErlangString -> codePoints(term.stringValue()) to null
        is UnknownValue -> unknown(term)
        else -> null
    }

/** The elements of the proper list [term], or `null` for any other term. */
internal fun properElements(term: OtpErlangObject): List<OtpErlangObject>? =
    cells(term)?.takeIf { it.second == null }?.first

/** `Keyword.keyword?/1`, declining on an unknown value before its type is tested. */
internal fun isKeyword(term: OtpErlangObject): Boolean =
    properElements(term)?.all { element -> pairKey(seen(element))?.let(::seen) is OtpErlangAtom } == true

/** The key of [term] where it is a pair, as a keyword list or a map's entries hold one, else `null`. */
internal fun pairKey(term: OtpErlangObject): OtpErlangObject? =
    (term as? OtpErlangTuple)?.takeIf { it.arity() == 2 }?.elementAt(0)

/** The atom key's name and the value of [term] where it is a keyword list's `{key, value}`, else `null`. */
internal fun keywordPair(term: OtpErlangObject): Pair<String, OtpErlangObject>? =
    (seen(term) as? OtpErlangTuple)?.takeIf { it.arity() == 2 }?.let { pair ->
        (seen(pair.elementAt(0)) as? OtpErlangAtom)?.let { it.atomValue() to pair.elementAt(1) }
    }

/**
 * `lists:keyfind/3`'s walk: the index of the first tuple of [elements], each read by [read], whose element [n] [matches],
 * or -1. A tuple too short is passed over, as the guard `element(N, H) == Key` fails.
 */
internal inline fun keyIndex(
    elements: List<OtpErlangObject>,
    n: Long,
    read: (OtpErlangObject) -> OtpErlangObject,
    matches: (OtpErlangObject) -> Boolean,
): Int {
    elements.forEachIndexed { index, element ->
        val tuple = read(element) as? OtpErlangTuple

        if (tuple != null && tuple.arity() >= n && matches(tuple.elementAt(n.toInt() - 1))) return index
    }

    return -1
}

/** The tuple [keyIndex] finds. */
internal inline fun keyFound(
    elements: List<OtpErlangObject>,
    n: Long,
    read: (OtpErlangObject) -> OtpErlangObject,
    matches: (OtpErlangObject) -> Boolean,
): OtpErlangTuple? = keyIndex(elements, n, read, matches).takeIf { it >= 0 }?.let { read(elements[it]) as OtpErlangTuple }

/** The value of the tuple [keyFound] finds, where it is a `{key, Value}` pair; `null` where none is or it isn't one. */
internal inline fun keyValue(
    elements: List<OtpErlangObject>,
    read: (OtpErlangObject) -> OtpErlangObject = { it },
    matches: (OtpErlangObject) -> Boolean,
): OtpErlangObject? = keyFound(elements, 1, read, matches)?.takeIf { it.arity() == 2 }?.elementAt(1)

internal fun isNumber(term: OtpErlangObject) = term is OtpErlangLong || term is OtpErlangDouble

/** [bitstring]'s length in bits, Erlang's `bit_size/1`. */
internal fun bitSize(bitstring: OtpErlangBitstr) = bitstring.binaryValue().size * 8 - bitstring.pad_bits()

/**
 * Erlang's `==` where [exact] is false, else `=:=` ([termsEqual]); declines on terms whose order only the VM knows, and on
 * a term not known unless the two [surelyDiffer]: by the type of a value not known too where [byType] is given, which is
 * asked, where only that tells them apart, whether it may.
 */
internal fun equal(
    left: OtpErlangObject,
    right: OtpErlangObject,
    exact: Boolean,
    level: ElixirLanguageLevel,
    byType: (() -> Boolean)? = null,
): Boolean =
    try {
        ordered(left, right, true) { termsEqual(left, right, exact, level) }
    } catch (declined: Declined) {
        when {
            !declined.onValue -> throw declined
            surelyDiffer(left, right, exact, level, byType = false) -> false
            byType != null && surelyDiffer(left, right, exact, level, byType = true) && byType() -> false
            else -> throw declined
        }
    }

/**
 * Whether [value], not known or holding what isn't, may be [term], by the type each is known to have: under Erlang's
 * `=:=` where [exact], else `==`, by which an integer may be a float.
 */
internal fun mayBe(value: OtpErlangObject, term: OtpErlangObject, exact: Boolean): Boolean {
    val ofItsType: (OtpErlangObject) -> Boolean = when (value) {
        UnknownInteger -> { it -> it === UnknownInteger || it is OtpErlangLong || !exact && it is OtpErlangDouble }
        UnknownBinary -> ::isBinaryValue
        UnknownBoolean -> { it -> it === UnknownBoolean || it in BOOLEANS }
        else -> return kindOf(value)?.let { kind -> kindOf(term)?.let(kind::equals) } ?: true
    }

    return ofItsType(term) || term is UnknownValue && term !== UnknownInteger && term !== UnknownBoolean
}

/**
 * Whether [left] and [right] are unequal whatever their unknown parts are: at one place they differ in a tuple's size, a
 * map's size, a proper list's length or the kind of term, hold two known terms that aren't [equal], or, where [byType], a
 * value not known whose type isn't the other's ([mayBe]). Two closures, which only the VM orders, aren't taken to differ.
 */
private fun surelyDiffer(
    left: OtpErlangObject,
    right: OtpErlangObject,
    exact: Boolean,
    level: ElixirLanguageLevel,
    byType: Boolean,
): Boolean {
    val looked = Pairs<Boolean>(root = left)

    fun differ(left: OtpErlangObject, right: OtpErlangObject): Boolean {
        ProgressManager.checkCanceled()

        if (isUnknown(left)) return byType && !mayBe(left, right, exact)
        if (isUnknown(right)) return byType && !mayBe(right, left, exact)

        looked[left, right]?.let { return it }

        return when (left) {
            is OtpErlangTuple if right is OtpErlangTuple ->
                left.arity() != right.arity() || (0 until left.arity()).any { differ(left.elementAt(it), right.elementAt(it)) }
            is OtpErlangMap if right is OtpErlangMap -> left.arity() != right.arity()
            else -> {
                val leftCells = cells(left)
                val rightCells = leftCells?.let { cells(right) }

                when {
                    leftCells != null && rightCells != null -> {
                        val (leftElements, leftTail) = leftCells
                        val (rightElements, rightTail) = rightCells

                        leftElements.asSequence().zip(rightElements.asSequence()).any { (a, b) -> differ(a, b) } ||
                            if (leftElements.size == rightElements.size) {
                                (leftTail != null || rightTail != null) && differ(leftTail ?: EMPTY, rightTail ?: EMPTY)
                            } else {
                                val tail = if (leftElements.size < rightElements.size) leftTail else rightTail

                                // Where the longer list goes on, the shorter has `[]` or a term that isn't a list.
                                when {
                                    tail == null -> true
                                    isUnknown(tail) -> byType && !mayBe(tail, EMPTY, exact)
                                    else -> cells(tail) == null
                                }
                            }
                    }
                    isContainer(left) || isContainer(right) -> true
                    else -> orOnDecline(false) { !equal(left, right, exact, level) }
                }
            }
        }.also { looked[left, right] = it }
    }

    return differ(left, right)
}

internal fun compare(
    left: OtpErlangObject,
    right: OtpErlangObject,
    level: ElixirLanguageLevel,
    exact: Boolean = false,
): Int = ordered(left, right, 0) { termOrder(level, exact).compare(left, right) }

/** [answer] for [left] and [right], [same] where they are one known term; declines where only the VM orders them. */
private inline fun <T> ordered(left: OtpErlangObject, right: OtpErlangObject, same: T, answer: () -> T): T {
    if (left === right && !isUnknown(left)) return same

    known(left)
    known(right)

    return try {
        answer()
    } catch (_: UnorderedTerms) {
        decline("compares %s and %s", left, right)
    }
}

/** [term], declining where it is unknown ([isUnknown]), before its type or value is tested. */
internal fun seen(term: OtpErlangObject): OtpErlangObject = if (isUnknown(term)) unknown(term) else term

/** Whether [term] is a tuple of [size] elements tagged [name], as Erlang's `is_record/3` tests. */
internal fun isRecord(term: OtpErlangObject, size: Int, name: String): Boolean =
    term is OtpErlangTuple && term.arity() == size && seen(term.elementAt(0)) == atom(name)

/** [term] where it is a `%Macro.Env{}`, `null` where it is something else. */
internal fun macroEnvOf(term: OtpErlangObject): OtpErlangMap? =
    (seen(term) as? OtpErlangMap)?.takeIf { it.get(STRUCT)?.let(::seen) == MACRO_ENV }

/** The field [name] of [env], a `%Macro.Env{}`, declining where it lacks it or it isn't known. */
internal fun macroEnvField(env: OtpErlangMap, name: String): OtpErlangObject = seen(macroEnvEntry(env, name))

/** The field [name] of [env], a `%Macro.Env{}`, known or not, declining where it lacks it. */
internal fun macroEnvEntry(env: OtpErlangMap, name: String): OtpErlangObject =
    env.get(atom(name)) ?: decline("a Macro.Env without %s", atom(name))

/**
 * A `Macro.Env`'s `:function`, [term]: `null` for `nil`, a `{name, arity}` whose arity is at least 0 as its [NameArity],
 * and [otherwise] for any other term.
 */
internal inline fun envFunction(term: OtpErlangObject, otherwise: () -> Nothing): NameArity? {
    val known = seen(term)

    if (known == NIL) return null

    val (name, arity) = keywordPair(known) ?: otherwise()

    return NameArity(name, smallInt(seen(arity))?.takeIf { it >= 0 } ?: otherwise())
}

/** [term] as an `Int`, where it is an integer that fits one, `null` where it is something else. */
internal fun smallInt(term: OtpErlangObject): Int? =
    (term as? OtpErlangLong)?.takeIf { it.bitLength() < Int.SIZE_BITS }?.intValue()

/** [value] as an `Int`, `null` where it doesn't fit one. */
internal fun smallInt(value: BigInteger): Int? = value.takeIf { it.bitLength() < Int.SIZE_BITS }?.toInt()

/** The `Meta` of [term] where it is a `{form, Meta, args}` node, `Meta` a list; `null` where it is something else. */
internal fun nodeMeta(term: OtpErlangObject): OtpErlangList? =
    (term as? OtpErlangTuple)?.takeIf { it.arity() == 3 }?.elementAt(1) as? OtpErlangList

/** Declines on [term], an unknown value, keeping it where it came from a module being compiled ([Declined.holds]). */
private fun unknown(term: OtpErlangObject): Nothing =
    throw onUnknown().apply { if (fromCompiling(term)) holds += term }

/** A decline on a value the evaluator doesn't know ([Declined.onValue]). */
private fun onUnknown() = Declined("an unknown value").apply { onValue = true }

/** What [block] gives, or [fallback] where it declines on a value not known ([Declined.onValue]). */
internal inline fun <T> orOnUnknown(fallback: T, block: () -> T): T =
    try {
        block()
    } catch (declined: Declined) {
        if (!declined.onValue) throw declined
        fallback
    }

/** What [block] gives, or [fallback] where it declines on anything, not only a value not known ([orOnUnknown]). */
internal inline fun <T> orOnDecline(fallback: T, block: () -> T): T =
    try {
        block()
    } catch (_: Declined) {
        fallback
    }

/**
 * The code [value] is, as [ElixirAst.fromOtp] reads it, or `null` where it isn't code or the code would hold more than
 * [COPY_NODES] nodes.
 */
internal fun codeOf(
    value: OtpErlangObject,
    origin: TextRange,
    values: Boolean = false,
    known: (OtpErlangObject) -> ElixirAst? = { null },
): ElixirAst? = ElixirAst.fromOtp(value, origin, values, known, COPY_NODES)

/**
 * [value] as the expander's [Term]: a float is [Term.NonTuple], and what a [Term] can't hold, an unknown value
 * included, is [Term.Unexpanded], as is a value too large to copy ([copyable]).
 */
internal fun termOf(value: OtpErlangObject): Term = if (copyable(value)) copiedTerm(value) else Term.Unexpanded

private fun copiedTerm(value: OtpErlangObject): Term {
    ProgressManager.checkCanceled()

    return when (value) {
        is OtpErlangAtom -> Term.Atom(value.atomValue())
        is OtpErlangLong -> Term.Integer(value.bigIntegerValue())
        is OtpErlangDouble -> Term.NonTuple
        is OtpErlangBinary -> Term.Binary(value.binaryValue())
        UnknownBinary -> Term.Binary(null)
        is OtpErlangString ->
            Term.List(value.stringValue().codePoints().toArray().map { Term.Integer(BigInteger.valueOf(it.toLong())) })
        is OtpErlangList -> Term.List(value.elements().map(::copiedTerm), value.lastTail?.let(::copiedTerm))
        is OtpErlangTuple -> tupleTerm(value.elements().map(::copiedTerm))
        else -> Term.Unexpanded
    }
}

/**
 * Whether a copy of [value], part by part, holds at most [COPY_NODES] nodes, each of its shared parts counted each time
 * it appears and a string's code points one each. The evaluator shares a value's parts, as the VM does, so a value it
 * holds in a few nodes can take more than the IDE's heap once every part is copied.
 */
internal fun copyable(value: OtpErlangObject): Boolean {
    var nodes = 0

    fun fits(value: OtpErlangObject): Boolean {
        ProgressManager.checkCanceled()

        nodes += if (value is OtpErlangString) 1 + value.stringValue().let { it.codePointCount(0, it.length) } else 1

        return nodes <= COPY_NODES &&
            when (value) {
                is OtpErlangList -> value.elements().all { fits(it) } && value.lastTail?.let { fits(it) } != false
                is OtpErlangTuple -> value.elements().all { fits(it) }
                else -> true
            }
    }

    return fits(value)
}

/** The most nodes a copy of an evaluated value may build. */
internal const val COPY_NODES = 1 shl 20

/** A tuple of [elements] as the expander's [Term]: a [Term.Pair] of two, else a [Term.Tuple]. */
internal fun tupleTerm(elements: List<Term>): Term =
    if (elements.size == 2) Term.Pair(elements[0], elements[1]) else Term.Tuple(elements)

/** An `{M, F, ArgsOrArity, Location}` stacktrace entry, its location `[]` unless given. */
internal fun frame(
    module: String,
    function: String,
    argsOrArity: OtpErlangObject,
    location: OtpErlangObject = EMPTY,
): OtpErlangTuple =
    tuple(atom(module), atom(function), argsOrArity, location)
