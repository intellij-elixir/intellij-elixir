package org.elixir_lang.code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.ericsson.otp.erlang.OtpInputStream
import org.elixir_lang.junit.UnitTestCase
import org.elixir_lang.language_level.ElixirLanguageLevel
import java.io.File
import java.math.BigInteger
import java.util.Base64

/**
 * Each row of `inspect_term/<leg>.tsv` is a term and the text a real `inspect/1` gave it on that leg, both in base 64;
 * `inspect_term.exs` beside the tables prints them, and its header gives the commands. Each test compares the whole
 * table, so one run shows every row that disagrees.
 */
class InspectTermTest : UnitTestCase() {
    fun testTheBaselineWritesEachTermAsInspectDoes() = assertWhole("1.20.4", "29.0.6", BASELINE_DECLINES)

    fun testElixir1_11WritesEachTermAsInspectDoes() = assertWhole("1.11.4", "24.3.4.6", COMMON_DECLINES)

    /** A hint shows 39 code points and "..." past 40, so the first 41 code points are all a cut text owes. */
    fun testTheBaselineCutWritesTheFirst41CodePoints() = assertCut("1.20.4", "29.0.6", BASELINE_DECLINES)

    fun testElixir1_11CutWritesTheFirst41CodePoints() = assertCut("1.11.4", "24.3.4.6", COMMON_DECLINES)

    /** A term whose shared parts write past the evaluator's copy bound declines rather than writing each copy. */
    fun testATermWhoseSharedPartsPassTheCopyBoundDeclines() {
        var term: OtpErlangObject = OtpErlangLong(1)
        repeat(21) { term = OtpErlangTuple(arrayOf(term, term)) }

        assertNull(InspectTerm.inspect(term, ElixirLanguageLevel.of("1.20.4", "29.0.6"), Int.MAX_VALUE))
    }

    /**
     * A range with no `step` field takes 1, or -1 where it descends, except from 1.12.0 until 1.12.3, which write
     * none; from 1.20 it is written as a map, which declines with its atom keys.
     */
    fun testATwoFieldRangeTakesItsStepFromItsEnds() {
        fun range(first: Long, last: Long) = OtpErlangMap(
            arrayOf(OtpErlangAtom("__struct__"), OtpErlangAtom("first"), OtpErlangAtom("last")),
            arrayOf(OtpErlangAtom("Elixir.Range"), OtpErlangLong(first), OtpErlangLong(last)),
        )

        assertEquals(
            listOf(
                "1.11.4 10..1 1..3",
                "1.12.0 null null",
                "1.12.2 null null",
                "1.12.3 10..1//-1 1..3",
                "1.13.0 10..1//-1 1..3",
                "1.19.5 10..1//-1 1..3",
                "1.20.4 null null",
            ),
            RELEASES.map { (elixir, level) -> "$elixir ${inspect(range(10, 1), level)} ${inspect(range(1, 3), level)}" },
        )
    }

    /** A range with a key that isn't a field is written by its fields until 1.20, which writes it as a map. */
    fun testARangeWithAnExtraKeyIsWrittenByItsFields() {
        val range = OtpErlangMap(
            arrayOf("__struct__", "first", "last", "step", "extra").map(::OtpErlangAtom).toTypedArray(),
            arrayOf(OtpErlangAtom("Elixir.Range"), OtpErlangLong(1), OtpErlangLong(3), OtpErlangLong(1), OtpErlangLong(0)),
        )

        assertEquals(
            listOf("1.11.4 1..3", "1.12.0 1..3", "1.12.2 1..3", "1.12.3 1..3", "1.13.0 1..3", "1.19.5 1..3", "1.20.4 null"),
            RELEASES.map { (elixir, level) -> "$elixir ${inspect(range, level)}" },
        )
    }

    /** Before OTP 24 `io_lib_format:fwrite_g/1`'s `0.0` clause matches both zeros, so `-0.0` is written `0.0`. */
    fun testMinusZeroIsWrittenAsZeroBeforeOtp24() {
        assertEquals(
            listOf("23.3.4.20 0.0", "24.3.4.6 -0.0", "29.0.6 -0.0"),
            listOf("1.13.4" to "23.3.4.20", "1.13.4" to "24.3.4.6", "1.20.4" to "29.0.6").map { (elixir, otp) ->
                "$otp ${inspect(OtpErlangDouble(-0.0), ElixirLanguageLevel.of(elixir, otp))}"
            },
        )
    }

    /** A capture's function name is written by a release's tables as its module name is: not before 1.19's for non-ASCII. */
    fun testACapturesNonAsciiFunctionNameIsWrittenFromUnicode17Atoms() {
        val capture = OtpErlangExternalFun("Elixir.M", "\u00E9", 0)

        assertEquals(
            listOf("1.18.0 null", "1.20.4 &M.\u00E9/0"),
            listOf("1.18.0" to "27.3.4", "1.20.4" to "29.0.6").map { (elixir, otp) ->
                "$elixir ${inspect(capture, ElixirLanguageLevel.of(elixir, otp))}"
            },
        )
    }

    /** A term past 50 elements, the least `:limit` any release writes in whole, declines; one of 50 is written. */
    fun testATermPast50ElementsDeclines() {
        fun list(size: Int) = OtpErlangList(Array<OtpErlangObject>(size) { OtpErlangLong(it + 1L) })
        val level = ElixirLanguageLevel.of("1.11.4", "24.3.4.6")

        assertEquals((1..50).joinToString(", ", "[", "]"), inspect(list(50), level))
        assertNull(inspect(list(51), level))
    }

    /** An integer wider than 4096 bits, alone or as a range's end, declines at any length the text stops after, rather than writing every digit. */
    fun testAnIntegerPast4096BitsDeclines() {
        val level = ElixirLanguageLevel.of("1.20.4", "29.0.6")
        val widest = BigInteger.ONE.shiftLeft(4096).subtract(BigInteger.ONE)

        assertEquals(widest.toString(), inspect(OtpErlangLong(widest), level))
        assertEquals(widest.negate().toString(), inspect(OtpErlangLong(widest.negate()), level))
        assertNull(InspectTerm.inspect(OtpErlangLong(widest.add(BigInteger.ONE)), level, 40))
        assertNull(inspect(OtpErlangLong(widest.add(BigInteger.ONE).negate()), level))
        assertNull(inspect(range(OtpErlangLong(1), OtpErlangLong(widest.add(BigInteger.ONE))), level))
    }

    private fun range(first: OtpErlangLong, last: OtpErlangLong) = OtpErlangMap(
        arrayOf("__struct__", "first", "last", "step").map(::OtpErlangAtom).toTypedArray(),
        arrayOf(OtpErlangAtom("Elixir.Range"), first, last, OtpErlangLong(1)),
    )

    private fun inspect(term: OtpErlangObject, level: ElixirLanguageLevel): String? = InspectTerm.inspect(term, level, Int.MAX_VALUE)

    private fun assertWhole(elixir: String, otp: String, declines: Set<String>) {
        val level = ElixirLanguageLevel.of(elixir, otp)

        assertTable(leg(elixir, otp), declines, skip = PAST_A_LIMIT) { term -> InspectTerm.inspect(term, level, Int.MAX_VALUE) }
    }

    private fun assertCut(elixir: String, otp: String, declines: Set<String>) {
        val level = ElixirLanguageLevel.of(elixir, otp)

        assertTable(leg(elixir, otp), declines, cut = 41) { term -> InspectTerm.inspect(term, level, 40) }
    }

    /** The table of the leg running Elixir [elixir] on OTP [otp]: `1.20.4-otp-29`. */
    private fun leg(elixir: String, otp: String): String = "$elixir-otp-${otp.substringBefore('.')}"

    private fun assertTable(
        leg: String,
        declines: Set<String>,
        skip: Set<String> = emptySet(),
        cut: Int = Int.MAX_VALUE,
        inspect: (OtpErlangObject) -> String?,
    ) {
        val rows = File("testData/org/elixir_lang/code/inspect_term/$leg.tsv").readLines()
            .map { line -> line.split('\t', limit = 3) }
            .filter { (name) -> name !in skip }

        fun String.cut(): String = if (codePointCount(0, length) <= cut) this else substring(0, offsetByCodePoints(0, cut))

        val expected = rows.joinToString("\n") { (name, _, text) ->
            "$name\t${if (name in declines) DECLINES else String(Base64.getDecoder().decode(text), Charsets.UTF_8).cut()}"
        }
        val actual = rows.joinToString("\n") { (name, etf, _) ->
            val term = OtpInputStream(Base64.getDecoder().decode(etf)).read_any()

            "$name\t${inspect(term)?.cut() ?: DECLINES}"
        }

        assertEquals(expected, actual)
    }

    companion object {
        private const val DECLINES = "(declines)"

        /** Rows whose whole text a hint never needs: past a limit `inspect/1` applies after 41 code points. */
        private val PAST_A_LIMIT = setOf("list_51", "list_201", "deep_list_60", "long_binary")

        /** Each release a range's tests read, on an OTP it runs on. */
        private val RELEASES = listOf(
            "1.11.4" to "24.3.4.6",
            "1.12.0" to "24.3.4.6",
            "1.12.2" to "24.3.4.6",
            "1.12.3" to "24.3.4.6",
            "1.13.0" to "24.3.4.6",
            "1.19.5" to "28.0",
            "1.20.4" to "29.0.6",
        ).map { (elixir, otp) -> elixir to ElixirLanguageLevel.of(elixir, otp) }

        /**
         * A closure's text names code the expander never compiled; a struct but `Range` writes what its `Inspect` does,
         * or its fields in a `defstruct` order the term doesn't hold; a map past 32 keys is in the order the VM hashes it.
         */
        private val COMMON_DECLINES = setOf("anonymous_fun", "regex", "mapset", "date", "user_struct", "map_33_keys")

        /**
         * From OTP 26 a map's atom keys are in the order of the VM's atom table, and from 1.20 a range with a key that
         * isn't a field is written as a map.
         */
        private val BASELINE_DECLINES = COMMON_DECLINES + "map_atom_keys" + "range_extra_key"
    }
}
