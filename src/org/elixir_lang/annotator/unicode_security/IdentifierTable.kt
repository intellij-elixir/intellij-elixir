package org.elixir_lang.annotator.unicode_security

import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevel
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

/**
 * The code points above 127 that Elixir's tokenizer accepts in an identifier, read from the `identifiers-<name>.tsv`
 * resource that `generate.exs` builds.
 */
internal class IdentifierTable private constructor(
    val name: String,
    private val firsts: IntArray,
    private val lasts: IntArray,
    private val classes: ByteArray,
    /** `null` is the set of every script, which intersects every other. */
    private val scriptSets: Array<BitSet?>,
    private val scripts: List<String>,
) {
    /** An unrestricted table has no scripts. */
    val restricted: Boolean get() = scripts.isNotEmpty()

    val latin: BitSet by lazy { scriptSet(scripts, "Latin") }
    val highlyRestrictive: List<BitSet> by lazy {
        listOf("Japanese", "Han with Bopomofo", "Korean").map { script ->
            (latin.clone() as BitSet).apply { or(scriptSet(scripts, script)) }
        }
    }
    val singleScripts: List<BitSet> by lazy { scripts.indices.map { index -> BitSet().apply { set(index) } } }

    fun classesOf(codePoint: Int): Int = index(codePoint).let { if (it < 0) 0 else classes[it].toInt() }

    /**
     * The code point Elixir's tokenizer reads [codePoint] as (its `normalize_start`): a restricted table has no `µ`,
     * which it reads as `μ`.
     */
    fun normalizeStart(codePoint: Int): Int =
        if (codePoint == MICRO_SIGN && restricted) GREEK_SMALL_LETTER_MU else codePoint

    /** `null`, every script, for a code point not in the table too. */
    fun scriptSetOf(codePoint: Int): BitSet? = index(codePoint).let { if (it < 0) null else scriptSets[it] }

    /** In Elixir's order: Latin, then the others alphabetically. */
    fun scriptNames(scriptSet: BitSet): List<String> = scriptSet.stream().mapToObj { scripts[it] }.toList()

    private fun index(codePoint: Int): Int {
        var low = 0
        var high = firsts.size - 1

        while (low <= high) {
            val middle = (low + high) ushr 1

            when {
                codePoint < firsts[middle] -> high = middle - 1
                codePoint > lasts[middle] -> low = middle + 1
                else -> return middle
            }
        }

        return -1
    }

    companion object {
        const val UPPER = 1
        const val START = 2
        const val CONTINUE = 4

        private const val MICRO_SIGN = 0x00B5
        private const val GREEK_SMALL_LETTER_MU = 0x03BC

        private val tables = ConcurrentHashMap<String, IdentifierTable>()

        /** [classesFor]'s answers, which word scans ask for at each code point above 127. */
        private val byLanguageLevel = ConcurrentHashMap<ElixirLanguageLevel, IdentifierTable>()

        /** Each code point with every class any release's table gives it, as the lexer reads them. */
        val union: IdentifierTable by lazy { load("union") }

        /**
         * The table whose classes [languageLevel]'s tokenizer reads: the Unicode version that release was built with,
         * restricted from [ElixirLanguageFeature.RESTRICTED_IDENTIFIERS].
         */
        fun classesFor(languageLevel: ElixirLanguageLevel): IdentifierTable =
            byLanguageLevel.computeIfAbsent(languageLevel) {
                val unicode = IDENTIFIER_TABLE_UNICODE_VERSIONS
                    .firstOrNull { (feature, _) -> feature.isSufficient(languageLevel) }
                    ?.second
                    ?: OLDEST_IDENTIFIER_TABLE_UNICODE_VERSION
                val restricted = ElixirLanguageFeature.RESTRICTED_IDENTIFIERS.isSufficient(languageLevel)

                tables.computeIfAbsent(if (restricted) unicode else "$unicode-unrestricted", ::load)
            }

        /**
         * [classesFor], for checking an identifier's characters and scripts, or `null` before
         * [ElixirLanguageFeature.RESTRICTED_IDENTIFIERS], whose releases check neither.
         */
        fun forLanguageLevel(languageLevel: ElixirLanguageLevel): IdentifierTable? =
            classesFor(languageLevel).takeIf { it.restricted }

        private fun scriptSet(scripts: List<String>, script: String): BitSet =
            BitSet().apply { set(scripts.indexOf(script).also { check(it >= 0) { "no $script script" } }) }

        private fun load(name: String): IdentifierTable {
            val resource = "/org/elixir_lang/annotator/unicode_security/identifiers-$name.tsv"
            val lines = IdentifierTable::class.java.getResourceAsStream(resource)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { reader -> reader.readLines().filter { it.isNotEmpty() && !it.startsWith("#") } }
                ?: error("missing resource $resource")
            val scripts = lines.first().split('\t').also { check(it.first() == "scripts") }.drop(1)
            val rows = lines.drop(1).map { it.split('\t') }

            return IdentifierTable(
                name = name,
                firsts = IntArray(rows.size) { rows[it][0].toInt(16) },
                lasts = IntArray(rows.size) { rows[it][1].toInt(16) },
                classes = ByteArray(rows.size) { index ->
                    rows[index][2].fold(0) { flags, letter ->
                        flags or when (letter) {
                            'u' -> UPPER
                            's' -> START
                            'c' -> CONTINUE
                            else -> error("unknown class $letter in $resource")
                        }
                    }.toByte()
                },
                scriptSets = Array(rows.size) { index ->
                    rows[index][3].takeUnless { it == "*" }?.let { indexes ->
                        BitSet().apply { indexes.split(',').forEach { set(it.toInt()) } }
                    }
                },
                scripts = scripts,
            )
        }
    }
}
