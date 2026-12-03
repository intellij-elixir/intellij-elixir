package org.elixir_lang.expander.erl

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import junit.framework.TestCase
import org.elixir_lang.NameArity
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.ReadResult
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.AbstractCodeCompileOptions
import org.elixir_lang.expander.appBeams
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageLevel

/**
 * [ErlClauses.translate] gives a function clauses unless the function is a stub or holds a form with no rule: `maybe`,
 * `maybe_match` and `else`, the strict generators and `zip`, a match qualifier, a named fun's parameter or guard named
 * as the fun, native records and multi-expression `lc` and `mc`. Which functions those are is found by a walk of the
 * abstract code's tags, apart from the translation. Two shapes with no rule hang on what a name is bound to, not on a
 * tag, so the walk can't see them: an `after` timeout that binds a name, and a fun or comprehension in a later sibling
 * that names a name an earlier sibling binds. A `.beam` holding one fails [testEveryLegsBeams] with "has no clauses".
 */
class ErlClausesFormsTest : TestCase() {
    /** Every `.beam` of the leg's Elixir and OTP that holds abstract code. */
    fun testEveryLegsBeams() {
        val level = legLevel()
        val wrong = ArrayList<String>()
        var modules = 0

        for ((module, beam) in appBeams.toSortedMap()) {
            val forms = abstractCode(beam.readBytes(), beam.path) ?: continue
            modules++
            check(module, forms, level)?.let(wrong::add)
        }

        assertTrue("only $modules modules hold abstract code", modules > 1_000)
        assertEquals(emptyList<String>(), wrong)
    }

    /** One function for each form with no rule, among functions that have clauses, including those that shipped `.beam`s don't hold. */
    fun testEachFormWithNoRule() {
        val x = v("X")
        val k = v("K")
        val one = t("integer", 1, 1)
        val empty = t("nil", 1)
        val none = emptyList<OtpErlangObject>()
        val field = t("record_field", 1, t("atom", 1, "a"), one)
        val forms = listOf(
            t("attribute", 1, "module", "m"),
            t("attribute", 1, "record", t("r", listOf(t("record_field", 1, t("atom", 1, "a"))))),
            t("attribute", 1, "native_record", t("n", listOf(t("record_field", 1, t("atom", 1, "a"))))),
            function("plain", one),
            function("tuple_record", t("record", 1, "r", listOf(field))),
            function("quote", x, args = listOf(x)),
            function("calls_quote", t("call", 1, t("atom", 1, "quote"), listOf(one))),
            function("maybe", t("maybe", 1, listOf(t("maybe_match", 1, x, one), x))),
            function("maybe_else", t("maybe", 1, listOf(one), t("else", 1, listOf(clause(listOf(x), x))))),
            function("generate_strict", t("lc", 1, x, listOf(t("generate_strict", 1, x, empty)))),
            function("b_generate_strict", t("lc", 1, x, listOf(t("b_generate_strict", 1, t("bin", 1, listOf(t("bin_element", 1, x, "default", "default"))), t("bin", 1, none))))),
            function("m_generate_strict", t("lc", 1, x, listOf(t("m_generate_strict", 1, t("map_field_exact", 1, k, x), t("map", 1, none))))),
            function("zip", t("lc", 1, x, listOf(t("zip", 1, listOf(t("generate", 1, x, empty), t("generate", 1, k, empty)))))),
            function("match_qualifier", t("lc", 1, x, listOf(t("generate", 1, k, empty), t("match", 1, x, one)))),
            function("named_fun_parameter", t("named_fun", 1, "F", listOf(clause(listOf(v("F")), one)))),
            function("named_fun_guard", t("named_fun", 1, "F", listOf(t("clause", 1, listOf(x), listOf(listOf(t("call", 1, t("atom", 1, "is_function"), listOf(v("F"))))), listOf(x))))),
            function("named_fun_underscore", t("named_fun", 1, "_", listOf(clause(listOf(t("var", 1, "_")), one)))),
            function("lc_of_two", t("lc", 1, listOf(x, x), listOf(t("generate", 1, x, empty)))),
            function("mc_of_two", t("mc", 1, listOf(t("map_field_assoc", 1, k, x), t("map_field_assoc", 1, x, k)), listOf(t("m_generate", 1, t("map_field_exact", 1, k, x), t("map", 1, none))))),
            function("native_record", t("record", 1, "n", listOf(field))),
            function("native_record_of_module", t("record", 1, t("m", "n"), listOf(field))),
            function("native_record_update", t("record", 1, x, "n", listOf(field)), args = listOf(x)),
            function("native_record_update_of_none", t("record", 1, x, "n", none), args = listOf(x)),
            function("native_record_field", t("record_field", 1, x, OtpErlangList(), t("atom", 1, "a")), args = listOf(x)),
            function("native_record_index", t("record_index", 1, "n", t("atom", 1, "a"))),
            function("native_record_pattern", x, args = listOf(t("record", 1, "n", listOf(t("record_field", 1, t("atom", 1, "a"), x))))),
        )
        // The shapes with no rule that hang on what a name is bound to, which the walk of tags can't see.
        val bindings = listOf(
            function("after_binds", t("receive", 1, listOf(clause(listOf(t("atom", 1, "never")), one)), t("match", 1, x, one), listOf(x))),
            function("fun_rebinds", t("tuple", 1, listOf(t("match", 1, x, one), t("call", 1, t("fun", 1, t("clauses", listOf(clause(none, t("match", 1, x, t("integer", 1, 0)))))), none)))),
        )

        val level = legLevel()
        assertNull(check("m", OtpErlangList(forms.toTypedArray()), level))
        val translated = ErlClauses.translate(OtpErlangList((forms + bindings).toTypedArray()), "m", level)
        assertEquals(
            (forms + bindings).filter { tag(it) == "function" }.mapTo(HashSet()) { NameArity(atom(it.elementAt(2))!!, (it.elementAt(3) as OtpErlangLong).intValue()) },
            translated.keys,
        )
        assertEquals(
            setOf(NameArity("plain", 0), NameArity("tuple_record", 0), NameArity("quote", 1), NameArity("calls_quote", 0), NameArity("named_fun_underscore", 0)),
            translated.filterValues { it != null }.keys,
        )
    }

    private companion object {
        /** The forms with no rule a function may hold, by tag. */
        val NO_RULE = setOf("maybe", "maybe_match", "else", "generate_strict", "b_generate_strict", "m_generate_strict", "zip")

        /** The comprehensions, whose qualifiers a match may be. */
        val COMPREHENSIONS = setOf("lc", "bc", "mc")

        /** What is wrong with [module]'s translation, or null where it gives clauses to exactly the functions it should. */
        fun check(module: String, forms: OtpErlangList, level: ElixirLanguageLevel): String? {
            val tuples = forms.elements().filterIsInstance<OtpErlangTuple>()
            val tupleRecords = tuples
                .filter { tag(it) == "attribute" && atom(it.elementAt(2)) == "record" }
                .mapTo(HashSet()) { atom((it.elementAt(3) as OtpErlangTuple).elementAt(0)) }
            val functions = tuples
                .filter { tag(it) == "function" }
                .associateBy { NameArity(atom(it.elementAt(2))!!, (it.elementAt(3) as OtpErlangLong).intValue()) }
            val stubs = stubs(functions)
            val expected = functions.filterKeys { it !in stubs }.filterValues { noRuleForm(it, tupleRecords) == null }
            val all = ErlClauses.translate(forms, module, level)
            val translated = all.mapNotNull { (key, clauses) -> clauses?.let { key to it } }.toMap()

            val wrong = ArrayList<String>()
            for (key in functions.keys - all.keys) wrong += "${key.name}/${key.arity} is left out"
            for (key in expected.keys - translated.keys) wrong += "${key.name}/${key.arity} has no clauses"
            for (key in translated.keys - expected.keys) {
                wrong += "${key.name}/${key.arity} has clauses, but ${if (key in stubs) "is a stub" else "holds ${noRuleForm(functions.getValue(key), tupleRecords)}"}"
            }
            for ((key, clauses) in translated) {
                val written = (functions[key]?.elementAt(4) as? OtpErlangList)?.arity()
                if (written != null && written != clauses.size) wrong += "${key.name}/${key.arity} has ${clauses.size} clauses of $written"
            }

            return wrong.takeIf { it.isNotEmpty() }?.joinToString("; ", "$module: ")
        }

        /** The functions every clause of which ends in a call of `erlang:nif_error/1,2`. */
        fun stubs(functions: Map<NameArity, OtpErlangTuple>): Set<NameArity> =
            functions.filterValues { function -> (function.elementAt(4) as OtpErlangList).elements().all { endsInNifError(it as OtpErlangTuple) } }.keys

        fun endsInNifError(clause: OtpErlangTuple): Boolean {
            val last = (clause.elementAt(4) as OtpErlangList).elements().last() as OtpErlangTuple
            if (tag(last) != "call") return false
            val callee = last.elementAt(2) as OtpErlangTuple
            val arity = (last.elementAt(3) as OtpErlangList).arity()

            return tag(callee) == "remote" && literal(callee.elementAt(2)) == "erlang" && literal(callee.elementAt(3)) == "nif_error" && arity in 1..2
        }

        /** The first form with no rule [term] holds, by name, or null where it holds none. */
        fun noRuleForm(term: OtpErlangObject, tupleRecords: Set<String?>): String? =
            when (term) {
                is OtpErlangList -> term.elements().firstNotNullOfOrNull { noRuleForm(it, tupleRecords) }
                is OtpErlangTuple -> {
                    val tag = tag(term)
                    val record = when {
                        tag == "record" && term.arity() == 4 -> term.elementAt(2)
                        tag == "record" && term.arity() == 5 -> term.elementAt(3)
                        tag == "record_index" && term.arity() == 4 -> term.elementAt(2)
                        tag == "record_field" && term.arity() == 5 -> term.elementAt(3)
                        else -> null
                    }
                    when {
                        tag in NO_RULE -> tag
                        (tag == "lc" || tag == "mc") && term.elementAt(2) is OtpErlangList -> "a $tag of more than one expression"
                        tag in COMPREHENSIONS && (term.elementAt(3) as OtpErlangList).any { it is OtpErlangTuple && tag(it) == "match" } -> "a match qualifier"
                        tag == "named_fun" && atom(term.elementAt(2)).let { name ->
                            name != "_" && (term.elementAt(3) as OtpErlangList).any {
                                val clause = it as OtpErlangTuple
                                name in names(clause.elementAt(2)) || name in names(clause.elementAt(3))
                            }
                        } -> "a named fun's parameter or guard named as the fun"
                        record != null && atom(record) !in tupleRecords -> "a native record"
                        else -> term.elements().firstNotNullOfOrNull { noRuleForm(it, tupleRecords) }
                    }
                }
                else -> null
            }

        /** The names of the variables [term] holds. */
        fun names(term: OtpErlangObject): Set<String?> =
            when (term) {
                is OtpErlangList -> term.elements().flatMapTo(HashSet(), ::names)
                is OtpErlangTuple -> if (tag(term) == "var") setOf(atom(term.elementAt(2))) else term.elements().flatMapTo(HashSet(), ::names)
                else -> emptySet()
            }

        fun abstractCode(bytes: ByteArray, path: String): OtpErlangList? =
            (BeamReader.readResult(bytes, path) { (it.debugInfoResult.valueOrNull as? AbstractCodeCompileOptions)?.abstractCode } as? ReadResult.Present)?.value

        fun tag(tuple: OtpErlangTuple): String? = atom(tuple.elementAt(0))

        fun atom(term: OtpErlangObject?): String? = (term as? OtpErlangAtom)?.atomValue()

        /** The atom an `{atom, Anno, Name}` form gives. */
        fun literal(term: OtpErlangObject): String? = (term as? OtpErlangTuple)?.takeIf { tag(it) == "atom" }?.let { atom(it.elementAt(2)) }

        fun t(vararg elements: Any): OtpErlangTuple = OtpErlangTuple(elements.map(::term).toTypedArray())

        fun term(element: Any): OtpErlangObject =
            when (element) {
                is OtpErlangObject -> element
                is String -> OtpErlangAtom(element)
                is Int -> OtpErlangLong(element.toLong())
                is List<*> -> OtpErlangList(element.map { term(it!!) }.toTypedArray())
                else -> error("no term for $element")
            }

        fun v(name: String) = t("var", 1, name)

        fun clause(args: List<OtpErlangObject>, body: OtpErlangObject) = t("clause", 1, args, listOf<OtpErlangObject>(), listOf(body))

        fun function(name: String, body: OtpErlangObject, args: List<OtpErlangObject> = emptyList()) =
            t("function", 1, name, args.size, listOf(clause(args, body)))
    }
}
