package org.elixir_lang.code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBitstr
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.Inspect
import org.elixir_lang.expander.inMapOrder
import org.elixir_lang.expander.interpreter.COPY_NODES
import org.elixir_lang.expander.interpreter.STRUCT
import org.elixir_lang.expander.interpreter.codePoints
import org.elixir_lang.expander.interpreter.rangeOf
import org.elixir_lang.expander.interpreter.utf8CodePoint
import org.elixir_lang.language_level.ElixirLanguageFeature.CHARLIST_INSPECTED_AS_SIGIL
import org.elixir_lang.language_level.ElixirLanguageFeature.DESCENDING_RANGE_INSPECTED_WITH_STEP
import org.elixir_lang.language_level.ElixirLanguageFeature.FLOAT_INSPECTED_BY_RYU
import org.elixir_lang.language_level.ElixirLanguageFeature.FLOAT_INSPECTED_SHORT
import org.elixir_lang.language_level.ElixirLanguageFeature.INTEGRAL_FLOAT_INSPECTED_WHOLE
import org.elixir_lang.language_level.ElixirLanguageFeature.ILL_FORMED_STRUCT_INSPECTED_AS_MAP
import org.elixir_lang.language_level.ElixirLanguageFeature.STEPPED_RANGE_INSPECTED
import org.elixir_lang.language_level.ElixirLanguageLevel
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Writes a term as `inspect/1` does with its default options, on one line, at a language level, or declines where that
 * text depends on what the term does not hold: a struct's own `Inspect` or its fields' `defstruct` order, so every
 * struct but `Range`; the code a closure was compiled from; the order the VM's atom table or hash gives a map's keys.
 */
object InspectTerm {
    /**
     * [term] as [level]'s `inspect/1` writes it, `null` where it declines. Once the text is longer than [stopAfter] code
     * points it stops, returning what it has written; a decline past that point is not reached. [charlistsAsLists] is its
     * `charlists: :as_lists`.
     */
    fun inspect(term: OtpErlangObject, level: ElixirLanguageLevel, stopAfter: Int, charlistsAsLists: Boolean = false): String? {
        val writer = Writer(level, stopAfter, charlistsAsLists)

        return try {
            writer.term(term)
            writer.text.toString()
        } catch (_: Stopped) {
            writer.text.toString()
        } catch (_: Declined) {
            null
        }
    }

    /** [term] as a hint or a popup shows it, in one short line: [inspect]ed and then as [shown] shows a text. */
    fun shown(term: OtpErlangObject, level: ElixirLanguageLevel): String? = inspect(term, level, MAX_LENGTH)?.let(::shown)

    /** [text], cut past [MAX_LENGTH] code points, or `null` when it spans lines. */
    fun shown(text: String): String? = when {
        StringUtil.containsLineBreak(text) -> null
        text.codePointCount(0, text.length) > MAX_LENGTH -> text.substring(0, text.offsetByCodePoints(0, MAX_LENGTH - 1)) + Typography.ellipsis
        else -> text
    }

    /** A longer text is cut to one less, then an ellipsis. */
    private const val MAX_LENGTH = 40

    private class Stopped : RuntimeException(null, null, false, false)

    private class Declined : RuntimeException(null, null, false, false)

    /** `String.printable?/2`'s and `List.ascii_printable?/2`'s default `printable_limit`. */
    private const val PRINTABLE_LIMIT = 4096

    /**
     * The widest integer written, in bits: its 1234 digits take about 20 µs to write, where a 4,000,000-bit one's take a
     * second that can't be cancelled.
     */
    private const val INTEGER_BITS = 4096

    /** The least `:limit` any release's `inspect/1` writes a term's elements within; past it a term declines. */
    private const val ELEMENTS_WRITTEN_WHOLE = 50

    /** A well-formed `Range`'s keys, which from [ILL_FORMED_STRUCT_INSPECTED_AS_MAP] are all `Inspect.Range` takes. */
    private val RANGE_KEYS = setOf("__struct__", "first", "last", "step").map(::OtpErlangAtom).toSet()

    private class Writer(private val level: ElixirLanguageLevel, private val stopAfter: Int, private val charlistsAsLists: Boolean) {
        val text = StringBuilder()
        private var codePointsWritten = 0
        private var termsWritten = 0
        private var elementsWritten = 0

        /** Every term writes at least one code point before its parts, so the walk visits at most [stopAfter] + 1. */
        private fun write(string: String) {
            text.append(string)
            codePointsWritten += string.codePointCount(0, string.length)

            if (codePointsWritten > stopAfter) throw Stopped()
        }

        fun term(term: OtpErlangObject) {
            ProgressManager.checkCanceled()
            // A term's shared parts are written once per copy, as `inspect/1` writes them: count each part against the evaluator's copy bound.
            if (++termsWritten > COPY_NODES) decline()

            when (term) {
                is OtpErlangLong -> write(integer(term.bigIntegerValue()))
                is OtpErlangDouble -> write(float(term.doubleValue()))
                is OtpErlangAtom -> write(InspectAtom.literal(term.atomValue(), level) ?: decline())
                is OtpErlangBitstr -> bitstring(term)
                is OtpErlangString -> list(codePoints(term.stringValue()), null)
                is OtpErlangList -> list(term.elements().asList(), term.lastTail)
                is OtpErlangTuple -> container("{", term.elements().asList(), "}")
                is OtpErlangMap -> map(term)
                is OtpErlangExternalFun -> capture(term)
                else -> decline()
            }
        }

        private fun decline(): Nothing = throw Declined()

        /** A collection's next element, which past the least `:limit` declines where `inspect/1` would cut it. */
        private fun element() {
            if (++elementsWritten > ELEMENTS_WRITTEN_WHOLE) decline()
        }

        private fun container(open: String, elements: List<OtpErlangObject>, close: String, tail: OtpErlangObject? = null) {
            write(open)
            elements.forEachIndexed { index, element ->
                element()
                if (index > 0) write(", ")
                term(element)
            }
            tail?.let {
                write(" | ")
                term(it)
            }
            write(close)
        }

        // `Inspect.Float`

        private fun float(value: Double): String {
            // Before OTP 24 `io_lib_format:fwrite_g/1`'s `0.0` clause matches both zeros.
            if (value == 0.0) return if (1.0 / value < 0 && FLOAT_INSPECTED_BY_RYU.isSufficient(level)) "-0.0" else "0.0"

            val magnitude = abs(value)

            if (INTEGRAL_FLOAT_INSPECTED_WHOLE.isSufficient(level) && magnitude >= 1.0 && magnitude < 1.0e16 && value % 1.0 == 0.0) {
                return BigDecimal(value).toBigInteger().toString() + ".0"
            }

            val (digits, exponent) = shortest(magnitude)
            val laid = when {
                FLOAT_INSPECTED_SHORT.isSufficient(level) -> short(digits, exponent)
                FLOAT_INSPECTED_BY_RYU.isSufficient(level) -> ryu(digits, exponent, magnitude)
                else -> decline()
            }

            return if (value < 0) "-$laid" else laid
        }

        // `Inspect.BitString`

        private fun bitstring(term: OtpErlangBitstr) {
            val bytes = term.binaryValue()
            val padBits = term.pad_bits()

            if (padBits == 0) {
                printable(bytes)?.let { (string, more) ->
                    write("\"" + InspectAtom.escape(string, '"', level) + "\"" + if (more) " <> ..." else "")
                    return
                }
            }

            write("<<")
            bytes.forEachIndexed { index, byte ->
                element()
                if (index > 0) write(", ")

                val unsigned = byte.toInt() and 0xFF

                if (padBits > 0 && index == bytes.lastIndex) {
                    write("${unsigned ushr padBits}::size(${8 - padBits})")
                } else {
                    write(unsigned.toString())
                }
            }
            write(">>")
        }

        // `Inspect.List`

        private fun list(elements: List<OtpErlangObject>, tail: OtpErlangObject?) {
            if (elements.isEmpty() && tail == null) return write("[]")

            if (tail == null) {
                if (!charlistsAsLists) charlist(elements)?.let { (string, more) ->
                    val sigil = CHARLIST_INSPECTED_AS_SIGIL.isSufficient(level)
                    val delimiter = if (sigil) '"' else '\''
                    val escaped = InspectAtom.escape(string, delimiter, level)

                    write((if (sigil) "~c\"" else "'") + escaped + delimiter + if (more) " ++ ..." else "")
                    return
                }

                keyword(elements)?.let { pairs -> return keywordContainer("[", pairs, "]") }
            }

            container("[", elements, "]", tail)
        }

        private fun keywordContainer(open: String, pairs: List<Pair<String, OtpErlangObject>>, close: String) {
            write(open)
            pairs.forEachIndexed { index, (key, value) ->
                element()
                if (index > 0) write(", ")
                write((InspectAtom.key(key, level) ?: decline()) + " ")
                term(value)
            }
            write(close)
        }

        // `Inspect.Map` and `Inspect.Range`

        private fun map(map: OtpErlangMap) {
            if (map.get(STRUCT) != null) return range(map)

            val entries = map.keys().zip(map.values())
            val ordered = inMapOrder(entries, level, exact = true, decline = { decline() })

            keyword(ordered.map { (key, value) -> OtpErlangTuple(arrayOf(key, value)) })
                ?.let { pairs -> return keywordContainer("%{", pairs, "}") }

            write("%{")
            ordered.forEachIndexed { index, (key, value) ->
                element()
                if (index > 0) write(", ")
                term(key)
                write(" => ")
                term(value)
            }
            write("}")
        }

        /**
         * `Inspect.Range`, by the fields [rangeOf] reads. From [ILL_FORMED_STRUCT_INSPECTED_AS_MAP] a `Range` with other
         * keys is written as a map, which declines: an OTP that runs that Elixir orders its atom keys by the atom table.
         */
        private fun range(map: OtpErlangMap) {
            if (ILL_FORMED_STRUCT_INSPECTED_AS_MAP.isSufficient(level) && map.keys().toSet() != RANGE_KEYS) decline()

            val range = rangeOf(map, level) { decline() } ?: decline()
            val stepless = !STEPPED_RANGE_INSPECTED.isSufficient(level) ||
                range.step == BigInteger.ONE && (range.last >= range.first || !DESCENDING_RANGE_INSPECTED_WITH_STEP.isSufficient(level))

            write("${integer(range.first)}..${integer(range.last)}" + if (stepless) "" else "//${integer(range.step)}")
        }

        /** [value]'s digits; declines past [INTEGER_BITS]. */
        private fun integer(value: BigInteger): String = if (value.abs().bitLength() > INTEGER_BITS) decline() else value.toString()

        // `Inspect.Function`

        private fun capture(function: OtpErlangExternalFun) {
            val module = InspectAtom.literal(function.module, level) ?: decline()

            val name = InspectAtom.captured(function.function, level) ?: decline()

            write("&$module.$name/${function.arity}")
        }
    }

    /**
     * [bytes] as text where `String.printable?/2` takes it, with whether more follows its `printable_limit`; `null`
     * where it holds a byte sequence that is not UTF-8 or a code point that is not printable.
     */
    private fun printable(bytes: ByteArray): Pair<String, Boolean>? {
        val text = StringBuilder()
        var offset = 0
        var count = 0

        while (offset < bytes.size) {
            if (count == PRINTABLE_LIMIT) return text.toString() to true

            val (codePoint, length) = utf8CodePoint(bytes.size - offset) { bytes[offset + it].toInt() and 0xFF } ?: return null

            if (!printable(codePoint)) return null

            text.appendCodePoint(codePoint)
            offset += length
            count++
        }

        return text.toString() to false
    }

    /** `String.printable?/2`'s characters. */
    private fun printable(codePoint: Int): Boolean =
        codePoint in 0x20..0x7E ||
            codePoint in PRINTABLE_CONTROLS ||
            codePoint in 0xA0..0xD7FF ||
            codePoint in 0xE000..0xFFFD ||
            codePoint in 0x10000..0x10FFFF

    /** `\n \r \t \v \b \f \e \d \a`. */
    private val PRINTABLE_CONTROLS = setOf(0x0A, 0x0D, 0x09, 0x0B, 0x08, 0x0C, 0x1B, 0x7F, 0x07)

    /**
     * [elements] as text where `List.ascii_printable?/2` takes them as a charlist, with whether more follows its
     * `printable_limit`; `null` where they are not.
     */
    private fun charlist(elements: List<OtpErlangObject>): Pair<String, Boolean>? {
        val text = StringBuilder()

        for ((index, element) in elements.withIndex()) {
            if (index == PRINTABLE_LIMIT) return text.toString() to true

            val char = asciiChar(element) ?: return null

            text.append(char.toInt().toChar())
        }

        return text.toString() to false
    }

    /** `List.ascii_printable?/1`: each of [elements] an integer `\a` to `\r`, `\e`, or space to `~`. */
    internal fun asciiPrintable(elements: Array<OtpErlangObject>): Boolean = elements.all { asciiChar(it) != null }

    /** [element] where `List.ascii_printable?/1` takes it as a character, else `null`. */
    private fun asciiChar(element: OtpErlangObject): Long? =
        (element as? OtpErlangLong)?.takeIf { it.isLong }?.longValue()?.takeIf(::asciiPrintable)

    /** `List.ascii_printable?/1`'s characters: `\a` to `\r`, `\e`, and space to `~`. */
    private fun asciiPrintable(char: Long): Boolean = char in 7..13 || char == 27L || char in 32..126

    /** [elements]' keys and values where `Inspect.List.keyword?/1` takes them as a keyword list. */
    private fun keyword(elements: List<OtpErlangObject>): List<Pair<String, OtpErlangObject>>? =
        if (Inspect.List.isKeyword(OtpErlangList(elements.toTypedArray()))) {
            elements.map { element ->
                val pair = element as OtpErlangTuple

                (pair.elementAt(0) as OtpErlangAtom).atomValue() to pair.elementAt(1)
            }
        } else {
            null
        }

    /**
     * [magnitude]'s shortest decimal digits, as Ryu finds them, and the power of ten of the last: the JVM's
     * `Double.toString` gives the shortest digits closest to the float, but two where one would do.
     */
    private fun shortest(magnitude: Double): Pair<String, Int> {
        val decimal = BigDecimal(magnitude.toString()).stripTrailingZeros()
        val digits = decimal.unscaledValue().toString()
        val exponent = -decimal.scale()

        if (digits.length == 2) {
            val exact = BigDecimal(magnitude)
            val one = listOf(RoundingMode.FLOOR, RoundingMode.CEILING)
                .map { decimal.round(MathContext(1, it)) }
                .filter { it.signum() > 0 && it.toDouble() == magnitude }
                .minByOrNull { (it - exact).abs() }

            if (one != null) {
                val stripped = one.stripTrailingZeros()

                return stripped.unscaledValue().toString() to -stripped.scale()
            }
        }

        return digits to exponent
    }

    /** `float_to_list(F, [short])`'s layout of [digits] times ten to [exponent], from Erlang's `to_chars.h`. */
    private fun short(digits: String, exponent: Int): String {
        val length = digits.length
        val scientificExponent = exponent + length - 1
        val (lower, upper) = when {
            length == 1 -> -4 to 2
            scientificExponent >= 10 -> -(length + 2) to 2
            else -> -(length + 2) to 1
        }
        val mantissa = digits.toLong()
        val fixed = exponent in lower..upper &&
            !(mantissa >= (1L shl 53) && exponent == 0) &&
            !(mantissa > (1L shl 52) / 5 && exponent == 1) &&
            !(mantissa > (1L shl 51) / 25 && exponent == 2)

        return if (fixed) fixed(digits, exponent) else scientific(digits, scientificExponent)
    }

    /** OTP 24's `io_lib_format:insert_decimal/3` layout of [digits] times ten to [place]. */
    private fun ryu(digits: String, place: Int, magnitude: Double): String {
        val length = digits.length
        val exponent = place + length - 1
        val exponentCost = exponent.toString().length + 2
        val dot = if (length == 1) 1 else 0
        val fixed = if (place < 0) {
            exponent >= 0 || 2 - place - length <= exponentCost
        } else {
            exponentCost + dot >= place + 2 && magnitude < (1L shl 53).toDouble()
        }

        return if (fixed) fixed(digits, place) else scientific(digits, exponent)
    }

    private fun fixed(digits: String, exponent: Int): String {
        val whole = digits.length + exponent

        return when {
            exponent >= 0 -> digits + "0".repeat(exponent) + ".0"
            whole > 0 -> digits.substring(0, whole) + "." + digits.substring(whole)
            else -> "0." + "0".repeat(-whole) + digits
        }
    }

    private fun scientific(digits: String, exponent: Int): String =
        digits.substring(0, 1) + "." + digits.substring(1).ifEmpty { "0" } + "e" + exponent
}
