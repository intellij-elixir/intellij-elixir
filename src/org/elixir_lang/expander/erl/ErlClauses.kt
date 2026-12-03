package org.elixir_lang.expander.erl

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Atom
import org.elixir_lang.expander.ARGUMENTLESS_SPECS
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.TermEscapeBuilder
import org.elixir_lang.expander.fnHead
import org.elixir_lang.expander.funToQuoted
import org.elixir_lang.expander.isGuardFunction
import org.elixir_lang.expander.interpreter.EMPTY
import org.elixir_lang.expander.interpreter.FALSE
import org.elixir_lang.expander.interpreter.NIL
import org.elixir_lang.expander.interpreter.TRUE
import org.elixir_lang.expander.interpreter.cells
import org.elixir_lang.expander.interpreter.integer
import org.elixir_lang.expander.interpreter.list
import org.elixir_lang.expander.interpreter.smallInt
import org.elixir_lang.expander.interpreter.tuple
import org.elixir_lang.expander.specialForm
import org.elixir_lang.language_level.ElixirLanguageFeature.BADRECORD_HOLDS_THE_TERM
import org.elixir_lang.language_level.ElixirLanguageFeature.MC_TEMPLATE_VALUE_FIRST
import org.elixir_lang.language_level.ElixirLanguageLevel
import java.math.BigInteger
import java.util.IdentityHashMap

/**
 * An Erlang module's abstract code, which `erl_abstract_code` debug info holds, as the clauses `elixir_erl` debug info
 * holds an Elixir module's: each function's `{meta, args, guards, body}`, in expanded Elixir. Each form has one rule. A
 * function holding a form that has none has no clauses at all, and nor has a stub, whose every clause ends in
 * `erlang:nif_error/1,2`.
 */
internal object ErlClauses {
    /**
     * Each function of [module], whose forms are [abstractCode], to its clauses, as Elixir at [level] reads them; `null`
     * for a stub or a function holding a form with no rule.
     */
    fun translate(abstractCode: OtpErlangList, module: String, level: ElixirLanguageLevel): Map<NameArity, List<OtpErlangTuple>?> =
        Module(abstractCode.elements().filterIsInstance<OtpErlangTuple>(), module, level).functions()

    /** A form with no rule, which leaves the function holding it without clauses. */
    private class Unhandled(form: String) : RuntimeException(form, null, false, false)

    private class Field(val name: String, val default: OtpErlangObject?)

    private class Module(val forms: List<OtpErlangTuple>, val ownName: String, val level: ElixirLanguageLevel) {
        val records = HashMap<String, List<Field>>()
        val locals = HashSet<NameArity>()
        val imports = HashMap<NameArity, String>()
        var counter = 0

        /** Each tuple and list of the forms [variablesOf] has read, to the names of the variables it reads or binds. */
        val variables = IdentityHashMap<OtpErlangObject, Set<String>>()

        /**
         * The names of the variables [term], an abstract form, reads or binds. Each subterm's are read once, after those of
         * the terms it holds, without recursion, as a long list nests as deep as it is long.
         */
        fun variablesOf(term: OtpErlangObject): Set<String> {
            val pending = ArrayDeque<OtpErlangObject>().apply { add(term) }
            while (pending.isNotEmpty()) {
                val t = pending.last()
                if (t in variables) {
                    pending.removeLast()
                    continue
                }
                if (t is OtpErlangTuple && t.arity() == 3 && tag(t) == "var") {
                    variables[t] = setOfNotNull((t.elementAt(2) as? OtpErlangAtom)?.atomValue())
                    pending.removeLast()
                    continue
                }
                val children = subterms(t)
                val unread = children.filter { (it is OtpErlangTuple || it is OtpErlangList) && it !in variables }
                if (unread.isNotEmpty()) {
                    pending.addAll(unread)
                    continue
                }
                pending.removeLast()
                val read = children.mapNotNull { variables[it]?.takeIf(Set<String>::isNotEmpty) }
                variables[t] = when (read.size) {
                    0 -> emptySet()
                    1 -> read.single()
                    else -> read.flatMapTo(HashSet()) { it }
                }
            }
            return variables[term] ?: emptySet()
        }

        fun functions(): Map<NameArity, List<OtpErlangTuple>?> {
            val functions = ArrayList<OtpErlangTuple>()
            for (form in forms) {
                when (tag(form)) {
                    "attribute" -> attribute(form)
                    "function" -> {
                        functions += form
                        locals += nameArity(form)
                    }
                }
            }
            val translated = LinkedHashMap<NameArity, List<OtpErlangTuple>?>()
            for (function in functions) {
                ProgressManager.checkCanceled()

                translated[nameArity(function)] = try {
                    val clauses = listElements(function.elementAt(4)).map(::form)
                    if (clauses.isNotEmpty() && clauses.all(::endsInNifError)) {
                        null
                    } else {
                        val scope = FunctionScope()
                        clauses.map { clause(it, scope) }
                    }
                } catch (unhandled: Unhandled) {
                    // All or nothing: a function holding a form with no rule has no clauses.
                    null
                }
            }
            return translated
        }

        fun attribute(form: OtpErlangTuple) {
            val value = form.elementAt(3)
            when (atomOf(form.elementAt(2))) {
                "import" -> {
                    val (from, list) = form(value).elements()
                    listElements(list).forEach { imports[nameArityOf(it)] = atomOf(from) }
                }
                "record" -> {
                    val (name, fields) = form(value).elements()
                    records[atomOf(name)] = listElements(fields).map { field ->
                        val recordField = form(field).let { if (tag(it) == "typed_record_field") form(it.elementAt(1)) else it }
                        Field(nameOf(recordField.elementAt(2)), recordField.elements().getOrNull(3))
                    }
                }
            }
        }

        /** Whether [clause] ends in a call of `erlang:nif_error/1,2`, as a stub's every clause does. */
        fun endsInNifError(clause: OtpErlangTuple): Boolean {
            val last = listElements(clause.elementAt(4)).lastOrNull() as? OtpErlangTuple ?: return false
            if (tag(last) != "call") return false
            val callee = last.elementAt(2) as? OtpErlangTuple ?: return false
            return tag(callee) == "remote" && erlangFunction(callee) == "nif_error" && listElements(last.elementAt(3)).size in 1..2
        }

        // --- scopes ---

        /** The versions of one function's variables: one per name, shared by its clauses, each run in its own frame. */
        inner class FunctionScope {
            val versions = HashMap<String, Int>()
            fun version(name: String): Int = versions.getOrPut(name) { ++counter }
            fun temporary(): OtpErlangObject = variable("erl_tmp", ++counter)
        }

        /**
         * The names bound at a point, [bound], and those read after it, [live]; [renamed], the names a construct binds
         * afresh where it shadows a variable of the function, to their versions.
         */
        class Scope(
            val function: FunctionScope,
            val bound: MutableSet<String>,
            val live: Set<String>,
            val renamed: Map<String, Int> = emptyMap(),
        ) {
            fun copy() = Scope(function, HashSet(bound), live, renamed)

            /** A copy of this scope, binding [names] afresh at their versions. */
            fun renaming(names: Map<String, Int>) = Scope(function, HashSet(bound), live, renamed + names)

            /** This scope, before a construct that reads [names]. */
            fun reading(names: Set<String>) = if (live.containsAll(names)) this else Scope(function, bound, live + names, renamed)

            fun version(name: String): Int = renamed[name] ?: function.version(name)

            /** The variable [name], at its version here. */
            fun variable(name: String): OtpErlangObject = variable(name, version(name))
        }

        /** A clause of a `case`, `if`, `receive` or `fun`, as an arrow's [head] and [body], and the names [bound] at its end. */
        class Arm(val head: List<OtpErlangObject>, val body: List<OtpErlangObject>, val bound: Set<String>) {
            fun arrow(): OtpErlangObject = arrowOf(head, blockOf(body))
        }

        // --- clauses ---

        fun clause(clause: OtpErlangTuple, function: FunctionScope): OtpErlangTuple {
            val (_, anno, patterns, guards, body) = clause.elements()
            val scope = Scope(function, HashSet(), emptySet())
            val args = listElements(patterns).map { pattern(it, scope) }
            val guardList = guardSequence(guards, scope)
            return tuple(meta(anno), list(args), list(guardList), blockOf(exprs(listElements(body), scope)))
        }

        /** [clause] as an [Arm], in a copy of [scope], [leading] before its patterns and [prefix] before its body. */
        fun arm(
            clause: OtpErlangTuple,
            scope: Scope,
            leading: List<OtpErlangObject> = emptyList(),
            prefix: List<OtpErlangObject> = emptyList(),
        ): Arm {
            val inner = scope.copy()
            val args = leading + listElements(clause.elementAt(2)).map { pattern(it, inner) }
            val guards = guardSequence(clause.elementAt(3), inner)
            return Arm(fnHead(args, guards), prefix + exprs(listElements(clause.elementAt(4)), inner), inner.bound)
        }

        /** Erlang's guard sequence: `;` alternatives, each a `,` conjunction. */
        fun guardSequence(guards: OtpErlangObject, scope: Scope): List<OtpErlangObject> =
            listElements(guards).map { conjunction -> andalso(listElements(conjunction).map { guardTest(form(it), scope) }) }

        /**
         * The checks the guard test, or boolean operand, being translated needs first: each record a field read reads is of
         * its record, and an empty map update's map is a map; `null` outside a guard.
         */
        var guardChecks: MutableList<OtpErlangObject>? = null

        /** Whether the term being translated is in a guard. */
        val inGuard: Boolean get() = guardChecks != null

        /**
         * A guard test, as `erl_expand_records:guard_test/2` gives it: an old type test, such as `integer/1`, is its
         * `is_` test, checked by [guardChecked].
         */
        fun guardTest(test: OtpErlangTuple, scope: Scope): OtpErlangObject = guardChecked(normalised(test), scope)

        /**
         * [term], a guard test or an operand of a boolean operator in one, each record field it reads first checked to be
         * of its record, as `erl_expand_records:strict_record_access/2` checks it: `(Check orelse fail) and Term`, which
         * fails the guard where it isn't.
         */
        fun guardChecked(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val outer = guardChecks
            val tests = ArrayList<OtpErlangObject>()
            guardChecks = tests
            val translated = try {
                expr(term, scope)
            } finally {
                guardChecks = outer
            }
            return tests.distinct().foldRight(translated) { test, checked ->
                erlangCall("and", listOf(erlangCall("orelse", listOf(test, FAIL)), checked))
            }
        }

        /**
         * The name and arguments of [test] where it calls an old type test, or `record/2`, by name alone
         * (`erl_internal:old_type_test/2`), else `null`.
         */
        fun oldTypeTest(test: OtpErlangTuple): Pair<String, List<OtpErlangObject>>? {
            if (tag(test) != "call") return null
            val callee = form(test.elementAt(2))
            if (tag(callee) != "atom") return null
            val name = atomOf(callee.elementAt(2))
            val args = listElements(test.elementAt(3))
            return (name to args).takeIf { args.size == 1 && name in OLD_TYPE_TESTS || args.size == 2 && name == "record" }
        }

        /** [test] with an old type test's name replaced by its `is_` test's (`erl_expand_records:normalise_test/2`). */
        fun normalised(test: OtpErlangTuple): OtpErlangTuple {
            val (name, _) = oldTypeTest(test) ?: return test
            val callee = form(test.elementAt(2))
            val renamed = tuple(callee.elementAt(0), callee.elementAt(1), OtpErlangAtom("is_$name"))
            return tuple(test.elementAt(0), test.elementAt(1), renamed, test.elementAt(3))
        }

        /**
         * `erl_lint:is_guard_test/3`: whether [test], a comprehension's filter, is a guard test, which skips the element
         * where it raises or isn't `true`, a local or imported function overriding a guard BIF of its name.
         */
        fun isGuardTest(test: OtpErlangTuple): Boolean {
            val (name, args) = oldTypeTest(test) ?: return isGuardExpression(test)
            return callsBif(if (name == "record") "is_record" else name, args.size) && args.all(::isGuardExpression)
        }

        /** `erl_lint:is_gexpr/2`. */
        fun isGuardExpression(term: OtpErlangObject): Boolean {
            val t = form(term)
            return when (tag(t)) {
                in PURE -> true
                "cons" -> isGuardExpression(t.elementAt(2)) && isGuardExpression(t.elementAt(3))
                "tuple" -> listElements(t.elementAt(2)).all(::isGuardExpression)
                "map" -> (t.arity() == 3 || isGuardExpression(t.elementAt(2))) && listElements(t.elementAt(t.arity() - 1)).all { field ->
                    val f = form(field)
                    tag(f) in MAP_FIELDS && isGuardExpression(f.elementAt(2)) && isGuardExpression(f.elementAt(3))
                }
                "record_index" -> isGuardExpression(t.elementAt(3))
                "record_field" -> t.arity() == 5 && isGuardExpression(t.elementAt(2)) && isGuardExpression(t.elementAt(4))
                "record" -> t.arity() == 4 && recordInits(atomOf(t.elementAt(2)), t.elementAt(3)).all(::isGuardExpression)
                "bin" -> listElements(t.elementAt(2)).all { element ->
                    val e = form(element)
                    val size = e.elementAt(3)
                    isGuardExpression(e.elementAt(2)) && (!sized(size) || isGuardExpression(size))
                }
                "call" -> {
                    val callee = form(t.elementAt(2))
                    val args = listElements(t.elementAt(3))
                    val guard =
                        if (tag(callee) == "atom") localGuardBif(atomOf(callee.elementAt(2)), args.size)
                        else erlangFunction(callee)?.let { guardBif(it, args.size) } == true
                    guard && args.all(::isGuardExpression)
                }
                "op" -> {
                    val operands = t.elements().drop(3)
                    guardBif(atomOf(t.elementAt(2)), operands.size) && operands.all(::isGuardExpression)
                }
                else -> false
            }
        }

        /** The values a record expression gives its fields, those it names and the defaults of those it doesn't. */
        fun recordInits(name: String, fields: OtpErlangObject): List<OtpErlangObject> {
            val given = recordFields(fields)
            return given.values + records[name].orEmpty().filter { it.name !in given }.mapNotNull { it.default }
        }

        /** A BIF, or an operator, a guard may call as `erlang:` [name]/[arity]. */
        fun guardBif(name: String, arity: Int): Boolean =
            name == "is_record" && arity in 2..3 || isGuardFunction(NameArity(name, arity), level)

        /** The function [callee] names as `erlang:F` or `{erlang, F}`, else `null`. */
        fun erlangFunction(callee: OtpErlangTuple): String? =
            when (tag(callee)) {
                "remote" -> if (literalAtom(callee.elementAt(2)) == "erlang") literalAtom(callee.elementAt(3)) else null
                "tuple" -> listElements(callee.elementAt(2)).let { parts -> if (parts.size == 2 && literalAtom(parts[0]) == "erlang") literalAtom(parts[1]) else null }
                else -> null
            }

        /** A guard BIF a guard may call by [name]/[arity] alone: one the module doesn't define or import. */
        fun localGuardBif(name: String, arity: Int): Boolean = callsBif(name, arity) && guardBif(name, arity)

        /** Whether a call of [name]/[arity] alone is of the BIF of that name, which the module doesn't define or import. */
        fun callsBif(name: String, arity: Int): Boolean = NameArity(name, arity).let { it !in locals && it !in imports }

        /** [term], an `after` timeout, which has no rule where it binds a name, as [scope] reads what follows it. */
        fun binding(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val inner = scope.copy()
            return expr(term, inner).also { if (inner.bound.size > scope.bound.size) throw Unhandled("an `after` timeout that binds") }
        }

        /** [parts], a body's expressions, in turn: a name one binds is the one the parts after it read or match. */
        fun exprs(parts: List<OtpErlangObject>, scope: Scope): List<OtpErlangObject> = inTurn(parts, scope).map { (e, live) -> expr(e, live) }

        /**
         * [parts], siblings Erlang runs left to right, each given to [translate] in turn: a name one binds is the one a later
         * one's match compares. A later sibling holding a fun or comprehension that names a name an earlier sibling binds
         * has no rule, whatever the fun does with the name: where `v3_core:safe_list/2` lifts siblings out, a fun binds
         * such a name afresh from OTP 25, where OTP 24 compares the two (`erlang/otp@9006ea80b8`).
         */
        fun siblings(
            parts: List<OtpErlangObject>,
            scope: Scope,
            translate: (OtpErlangObject, Scope) -> OtpErlangObject = ::expr,
        ): List<OtpErlangObject> {
            // The names the later siblings name that aren't bound before the first.
            val fresh = (1 until parts.size).flatMapTo(HashSet()) { variablesOf(parts[it]) }.apply { removeAll(scope.bound) }
            return inTurn(parts, scope).mapIndexed { index, (part, live) ->
                if (index > 0 && fresh.isNotEmpty()) {
                    val rebound = variablesOf(part).filterTo(HashSet()) { it in fresh && it in scope.bound }
                    if (rebound.isNotEmpty() && namedInFun(part, rebound)) throw Unhandled("a fun that names a name an earlier sibling binds")
                }
                translate(part, live)
            }
        }

        /** [siblings] over [parts] that may be absent: each absent part stays `null` in its place. */
        fun siblingsOrAbsent(parts: List<OtpErlangObject?>, scope: Scope): List<OtpErlangObject?> {
            val values = siblings(parts.filterNotNull(), scope).iterator()
            return parts.map { part -> part?.let { values.next() } }
        }

        /** Whether a fun or comprehension in [term] names one of [names]. */
        fun namedInFun(term: OtpErlangObject, names: Set<String>): Boolean {
            val pending = ArrayDeque<OtpErlangObject>().apply { add(term) }
            while (pending.isNotEmpty()) {
                val t = pending.removeLast()
                if (variablesOf(t).none(names::contains)) continue
                if (t is OtpErlangTuple && tag(t) in FUNS) return true
                subterms(t).filterTo(pending) { it is OtpErlangTuple || it is OtpErlangList }
            }
            return false
        }

        /** Each of [parts], run in turn, with [scope] reading what the parts after it read. */
        fun inTurn(parts: List<OtpErlangObject>, scope: Scope): List<Pair<OtpErlangObject, Scope>> {
            var read = emptySet<String>()
            return parts.asReversed().map { part ->
                (part to scope.reading(read)).also {
                    val named = variablesOf(part)
                    if (named.isNotEmpty()) read = if (read.isEmpty()) named else read + named
                }
            }.asReversed()
        }

        /** Whether [term] runs nothing: a literal, or a variable's read. */
        fun isPure(term: OtpErlangObject): Boolean = tag(form(term)) in PURE

        /**
         * [arms], given to [build] as arrows. Erlang exports a variable every arm binds, so where one is read after them,
         * each arm gives `{value, exported...}` and the match after binds them in the enclosing frame.
         */
        fun exporting(arms: List<Arm>, scope: Scope, build: (List<OtpErlangObject>) -> OtpErlangObject): OtpErlangObject {
            val exported = if (arms.isEmpty()) emptyList() else scope.live.filter { name -> name !in scope.bound && arms.all { name in it.bound } }.sorted()
            if (exported.isEmpty()) return build(arms.map(Arm::arrow))
            val variables = exported.map(scope::variable)
            val built = build(arms.map { arrowOf(it.head, carrying(it.body, variables, scope)) })
            scope.bound += exported
            val value = scope.function.temporary()
            return blockOf(listOf(matchOf(tupleOf(listOf(value) + variables), built), value))
        }

        /** [body], its value given first in a tuple, before [variables]. */
        fun carrying(body: List<OtpErlangObject>, variables: List<OtpErlangObject>, scope: Scope): OtpErlangObject {
            val value = scope.function.temporary()
            return blockOf(
                buildList {
                    addAll(body.dropLast(1))
                    add(matchOf(value, body.last()))
                    add(tupleOf(listOf(value) + variables))
                },
            )
        }

        // --- expressions ---

        fun expr(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val t = term as? OtpErlangTuple ?: throw Unhandled("non-tuple expression")
            return when (val tag = tag(t)) {
                in LITERALS -> literal(t)
                "var" -> {
                    val name = atomOf(t.elementAt(2))
                    if (name == "_") underscore() else scope.variable(name)
                }
                "cons" -> cons(t) { siblings(it, scope) }
                "tuple" -> tupleOf(siblings(listElements(t.elementAt(2)), scope))
                "match" -> {
                    val right = expr(t.elementAt(3), scope.reading(variablesOf(t.elementAt(2))))
                    matchOf(pattern(t.elementAt(2), scope), right)
                }
                "op" -> {
                    val operator = atomOf(t.elementAt(2))
                    // In a guard, `erl_expand_records:bool_operand/2` checks each boolean operand's record reads in it.
                    val checked = inGuard && operator in BOOLEAN_OPERATORS
                    erlangCall(operator, siblings(t.elements().drop(3), scope, if (checked) ::guardChecked else ::expr))
                }
                "call" -> call(t, scope)
                "block" -> blockOf(exprs(listElements(t.elementAt(2)), scope))
                "case" -> {
                    val subject = expr(t.elementAt(2), scope.reading(variablesOf(t.elementAt(3))))
                    exporting(listElements(t.elementAt(3)).map { arm(form(it), scope) }, scope) { arrows -> caseOf(subject, arrows) }
                }
                "if" -> exporting(listElements(t.elementAt(2)).map { arm(form(it), scope, leading = listOf(underscore())) }, scope) { arrows ->
                    caseOf(EMPTY, arrows + arrowOf(listOf(underscore()), errorOf(OtpErlangAtom("if_clause"))))
                }
                "receive" -> receive(t, scope)
                "fun" -> function(t, scope)
                "named_fun" -> namedFun(t, scope)
                "try" -> tryOf(t, scope)
                "catch" -> catchOf(expr(t.elementAt(2), scope.copy()), scope)
                "map" -> map(t, scope)
                "record" -> record(t, scope)
                "record_index" -> recordIndexOf(t)
                "record_field" -> {
                    if (t.arity() != 5) throw Unhandled("record_field/4")
                    val name = atomOf(t.elementAt(3))
                    recordField(expr(t.elementAt(2), scope), name, recordIndex(name, t.elementAt(4)), scope)
                }
                "bin" -> callOf("<<>>", segments(t, scope, pattern = false))
                "lc", "bc", "mc" -> comprehension(t, scope)
                else -> throw Unhandled(tag)
            }
        }

        fun literal(t: OtpErlangTuple): OtpErlangObject =
            when (val tag = tag(t)) {
                "integer", "char", "atom" -> t.elementAt(2)
                "float" -> t.elementAt(2) as? OtpErlangDouble ?: throw Unhandled("float value")
                "string" -> charlist(t.elementAt(2))
                "nil" -> EMPTY
                else -> throw Unhandled(tag)
            }

        /** The list [t] builds, its heads and then its tail, where it isn't `[]`, given [elements] in turn. */
        fun cons(t: OtpErlangTuple, elements: (List<OtpErlangObject>) -> List<OtpErlangObject>): OtpErlangList {
            val parts = ArrayList<OtpErlangObject>()
            var rest: OtpErlangObject = t
            while (rest is OtpErlangTuple && tag(rest) == "cons") {
                parts += rest.elementAt(2)
                rest = rest.elementAt(3)
            }
            val proper = rest is OtpErlangTuple && tag(rest) == "nil"
            if (!proper) parts += rest
            val translated = elements(parts)
            return if (proper) list(translated) else improperOf(translated.dropLast(1), translated.last())
        }

        fun call(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val callee = form(t.elementAt(2))
            val args = listElements(t.elementAt(3))
            testedRecord(callee, args)?.let { return isRecord(expr(args[0], scope), it) }
            return when (tag(callee)) {
                "remote" -> {
                    val module = callee.elementAt(2)
                    val function = callee.elementAt(3)
                    val moduleName = literalAtom(module)
                    val functionName = literalAtom(function)
                    if (moduleName != null && functionName != null) {
                        remoteCall(moduleName, functionName, siblings(args, scope))
                    } else {
                        val values = siblings(listOf(module, function) + args, scope)
                        erlangCall("apply", listOf(values[0], values[1], list(values.drop(2))))
                    }
                }
                "atom" -> {
                    val name = atomOf(callee.elementAt(2))
                    val key = NameArity(name, args.size)
                    if (name == "record_info" && args.size == 2) return recordInfo(args)
                    val values = siblings(args, scope)
                    when {
                        // Elixir reads a call of a special form's name and arity as the special form, so the function
                        // is applied by its capture.
                        key in locals ->
                            if (specialForm(name, args.size, level)) applyOf(capture(callOf(name, null), args.size), values) else callOf(name, values)
                        // The module's own, which the compiler adds after the abstract code is saved.
                        key in ModuleExports.MODULE_INFO -> remoteCall(ownName, name, values)
                        // An auto-imported BIF.
                        callsBif(name, args.size) -> erlangCall(name, values)
                        else -> remoteCall(imports.getValue(key), name, values)
                    }
                }
                else -> siblings(listOf(callee) + args, scope).let { applyOf(it.first(), it.drop(1)) }
            }
        }

        /**
         * The record a call of `is_record/2` of [args], a term and a record's name, tests, where [callee] names it alone,
         * as `erlang:is_record` or as `{erlang, is_record}`: the compiler expands each (`erl_expand_records:expr/2`).
         */
        fun testedRecord(callee: OtpErlangTuple, args: List<OtpErlangObject>): String? {
            if (args.size != 2) return null
            val function = literalAtom(callee) ?: erlangFunction(callee)
            return if (function == "is_record") literalAtom(args[1])?.takeIf { it in records } else null
        }

        /** `record_info(fields, R)`, the list of its field names, or `record_info(size, R)`, its tuple's size, as the compiler expands it. */
        fun recordInfo(args: List<OtpErlangObject>): OtpErlangObject {
            val fields = fieldsOf(literalAtom(args[1]) ?: throw Unhandled("record_info of a record not named"))
            return when (literalAtom(args[0])) {
                "fields" -> list(fields.map { OtpErlangAtom(it.name) })
                "size" -> integer(fields.size + 1L)
                else -> throw Unhandled("record_info")
            }
        }

        /** `receive`: its clauses, and `after`'s, as arms, so a variable each binds is exported as `case`'s are. */
        fun receive(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val arms = listElements(t.elementAt(2)).map { arm(form(it), scope) }
            val after = if (t.arity() == 5) {
                val inner = scope.copy()
                Arm(listOf(binding(t.elementAt(3), scope.reading(variablesOf(t.elementAt(2)) + variablesOf(t.elementAt(4))))), exprs(listElements(t.elementAt(4)), inner), inner.bound)
            } else {
                null
            }
            return exporting(arms + listOfNotNull(after), scope) { arrows ->
                val options = listOfNotNull(kw("do", list(arrows.take(arms.size))), after?.let { kw("after", list(listOf(arrows.last()))) })
                callOf("receive", listOf(list(options)))
            }
        }

        fun function(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val spec = form(t.elementAt(2))
            return when (tag(spec)) {
                "function" ->
                    if (spec.arity() == 3) {
                        val name = atomOf(spec.elementAt(1))
                        val arity = intOf(spec.elementAt(2))
                        when (NameArity(name, arity)) {
                            in locals -> capture(callOf(name, null), arity)
                            in ModuleExports.MODULE_INFO -> remoteCapture(ownName, name, arity)
                            else -> remoteCapture("erlang", name, arity)
                        }
                    } else {
                        val (_, m, f, a) = spec.elements()
                        val module = literalAtom(m)
                        val name = literalAtom(f)
                        val arity = (a as? OtpErlangTuple)?.takeIf { tag(it) == "integer" }?.elementAt(2)
                        if (module != null && name != null && arity != null) {
                            remoteCapture(module, name, intOf(arity))
                        } else {
                            erlangCall("make_fun", listOf(expr(m, scope), expr(f, scope), expr(a, scope)))
                        }
                    }
                "clauses" -> callOf("fn", listElements(spec.elementAt(1)).map { arm(form(it), scope).arrow() })
                else -> throw Unhandled("fun ${tag(spec)}")
            }
        }

        /**
         * `fun Name(Args) -> Body end`: an `fn` taking itself first, each clause binding `Name`, which shadows a variable of
         * that name, to the `fn` that calls it so, and the value an `fn` of the arity that does.
         */
        fun namedFun(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val name = atomOf(t.elementAt(2))
            val clauses = listElements(t.elementAt(3)).map(::form)
            // A parameter named as the fun matches the fun (`F(F)`), where this `fn`'s head binds afresh, and a guard reads the
            // fun before this `fn`'s body binds it.
            if (name != "_" && clauses.any { name in variablesOf(it.elementAt(2)) || name in variablesOf(it.elementAt(3)) }) {
                throw Unhandled("a named fun's parameter or guard named as the fun")
            }
            val arity = listElements(clauses.first().elementAt(2)).size
            val self = scope.function.temporary()
            val forward = { selfVar: OtpErlangObject ->
                val params = (1..arity).map { scope.function.temporary() }
                callOf("fn", listOf(arrowOf(params, applyOf(selfVar, listOf(selfVar) + params))))
            }
            val named = if (name == "_") scope else scope.renaming(mapOf(name to ++counter)).apply { bound += name }
            val bindName = if (name == "_") emptyList() else listOf(matchOf(named.variable(name), forward(self)))
            val arrows = clauses.map { arm(it, named, leading = listOf(self), prefix = bindName).arrow() }
            val inner = scope.function.temporary()
            return blockOf(listOf(matchOf(inner, callOf("fn", arrows)), forward(inner)))
        }

        fun tryOf(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val bodyExprs = listElements(t.elementAt(2))
            val ofClauses = listElements(t.elementAt(3)).map(::form)
            val catchClauses = listElements(t.elementAt(4)).map(::form)
            val afterExprs = listElements(t.elementAt(5))
            val options = ArrayList<OtpErlangObject>()
            if (ofClauses.isEmpty()) {
                options += kw("do", blockOf(exprs(bodyExprs, scope.copy())))
            } else {
                // The `of` clauses read what the body binds, as Elixir's `else` can't: the body gives them in a tuple.
                val read = ofClauses.flatMapTo(HashSet()) { variablesOf(it) }
                val bodyScope = scope.copy().reading(read)
                val translated = exprs(bodyExprs, bodyScope)
                val carried = read.filter { it in bodyScope.bound && it !in scope.bound }.sorted()
                val carriedVariables = carried.map(scope::variable)
                options += kw("do", if (carried.isEmpty()) blockOf(translated) else carrying(translated, carriedVariables, scope))
                val carriedScope = scope.copy().apply { bound += carried }
                val arrows = ofClauses.map { arm(it, carriedScope).arrow() }
                options += kw("else", list(if (carried.isEmpty()) arrows else {
                    // What the body binds is bound first, so a clause's pattern reads it, as a map key or a size;
                    // Erlang raises `try_clause` with the body's value alone, not the tuple carrying it.
                    val value = scope.function.temporary()
                    val other = scope.function.temporary()
                    val unmatched = arrowOf(listOf(other), taggedError("try_clause", other))
                    listOf(arrowOf(listOf(tupleOf(listOf(value) + carriedVariables)), caseOf(value, arrows + unmatched)))
                }))
            }
            if (catchClauses.isNotEmpty()) {
                val arrows = catchClauses.map { clause ->
                    val inner = scope.copy()
                    val (klass, reason, stack) = listElements(form(listElements(clause.elementAt(2)).single()).elementAt(2))
                    val catchHead = listOf(pattern(klass, inner), pattern(reason, inner))
                    val stackName = nameOf(stack)
                    val prefix = if (stackName == "_") emptyList() else listOf(matchOf(pattern(stack, inner), callOf("__STACKTRACE__", null)))
                    val guards = guardSequence(clause.elementAt(3), inner)
                    arrowOf(fnHead(catchHead, guards), blockOf(prefix + exprs(listElements(clause.elementAt(4)), inner)))
                }
                options += kw("catch", list(arrows))
            }
            if (afterExprs.isNotEmpty()) options += kw("after", blockOf(exprs(afterExprs, scope.copy())))
            return callOf("try", listOf(list(options)))
        }

        /** `catch Expr`: a throw's value, `{'EXIT', {Reason, Stack}}` for an error, `{'EXIT', Reason}` for an exit. */
        fun catchOf(body: OtpErlangObject, scope: Scope): OtpErlangObject {
            val value = scope.function.temporary()
            val arrows = listOf(
                catchArrow("throw", value, value),
                catchArrow("error", value, tupleOf(listOf(OtpErlangAtom("EXIT"), tupleOf(listOf(value, callOf("__STACKTRACE__", null)))))),
                catchArrow("exit", value, tupleOf(listOf(OtpErlangAtom("EXIT"), value))),
            )
            return callOf("try", listOf(list(listOf(kw("do", body), kw("catch", list(arrows))))))
        }

        fun catchArrow(kind: String, value: OtpErlangObject, body: OtpErlangObject): OtpErlangObject =
            arrowOf(listOf(OtpErlangAtom(kind), value), body)

        fun map(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val fields = listElements(t.elementAt(t.arity() - 1)).map(::form)
            // The source, then each field's key and value.
            val parts = listOfNotNull(t.elementAt(2).takeIf { t.arity() == 4 }) + fields.flatMap { listOf(it.elementAt(2), it.elementAt(3)) }
            val values = siblings(parts, scope)
            if (t.arity() == 3) return mapOf(values.chunked(2) { (key, value) -> tuple(key, value) })
            if (fields.isEmpty()) return checkedMap(values.single(), scope)

            // Outside a guard, which binds nothing, an update's parts that run something are bound in turn first, as
            // `maps:put/3` reads its map after the field.
            val bound = if (inGuard) values else parts.zip(values) { part, value -> if (isPure(part)) value else scope.function.temporary() }
            var acc = bound.first()
            val exact = ArrayList<OtpErlangObject>()
            fun flush() {
                if (exact.isNotEmpty()) {
                    acc = mapOf(listOf(callOf("|", listOf(acc, list(exact)))))
                    exact.clear()
                }
            }
            for ((field, pair) in fields.zip(bound.drop(1).chunked(2))) {
                val (key, value) = pair
                if (tag(field) == "map_field_exact") {
                    exact += tuple(key, value)
                } else {
                    flush()
                    acc = remoteCall("maps", "put", listOf(key, value, acc))
                }
            }
            flush()
            return blockOf(bound.zip(values).filter { (name, value) -> name !== value }.map { (name, value) -> matchOf(name, value) } + acc)
        }

        /**
         * `M#{}`, an update of no fields, as `v3_core:expr_map/4` checks it: [map] where it is a map, else a guard fails
         * and a body raises `{badmap, M}`.
         */
        fun checkedMap(map: OtpErlangObject, scope: Scope): OtpErlangObject {
            val checks = guardChecks ?: return typed(map, "is_map", scope) { other -> taggedError("badmap", other) }
            checks += erlangCall("is_map", listOf(map))
            return map
        }

        /**
         * The record [nameTerm] names as a tuple of the [values] of its fields, in its record's order, each with what
         * [fieldsTerm] gives it, else what its `_` does.
         */
        private inline fun recordOf(
            nameTerm: OtpErlangObject,
            fieldsTerm: OtpErlangObject,
            values: (List<Pair<Field, OtpErlangObject?>>) -> List<OtpErlangObject>,
        ): OtpErlangObject {
            val name = atomOf(nameTerm)
            val given = recordFields(fieldsTerm)
            val rest = given["_"]
            return tupleOf(listOf<OtpErlangObject>(OtpErlangAtom(name)) + values(fieldsOf(name).map { it to (given[it.name] ?: rest) }))
        }

        fun record(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            if (t.arity() == 4) {
                return recordOf(t.elementAt(2), t.elementAt(3)) { fields ->
                    siblingsOrAbsent(fields.map { (def, given) -> given ?: def.default }, scope).map { it ?: OtpErlangAtom("undefined") }
                }
            }

            // `erl_expand_records:record_update/5`: the new values, then the record, which must be of its record.
            val name = atomOf(t.elementAt(3))
            val fields = recordFields(t.elementAt(4)).toList()
            val values = siblings(fields.map { it.second } + t.elementAt(2), scope)
            val updates = fields.zip(values) { (field, _), value ->
                val temporary = scope.function.temporary()
                Triple(recordIndex(name, field), temporary, matchOf(temporary, value))
            }
            val record = scope.function.temporary()
            val updated = updates.fold(record) { acc, (index, value, _) -> erlangCall("setelement", listOf(integer(index.toLong()), acc, value)) }
            val checked = ofRecord(record, name, updated, underscore(), badRecordError(record, name))
            return blockOf(
                buildList {
                    updates.mapTo(this) { it.third }
                    add(matchOf(record, values.last()))
                    add(checked)
                },
            )
        }

        /**
         * `erl_expand_records:get_record_field/5`: field [index] of [record], of the record [name]. A guard reads it with
         * `element/2` once [guardTest] has checked the record; a body checks it first and raises `badrecord`.
         */
        fun recordField(record: OtpErlangObject, name: String, index: Int, scope: Scope): OtpErlangObject {
            val element = erlangCall("element", listOf(integer(index.toLong()), record))
            val checks = guardChecks
            if (checks != null) {
                checks += isRecord(record, name)
                return element
            }
            val value = scope.function.temporary()
            val other = scope.function.temporary()
            return ofRecord(record, name, value, other, badRecordError(other, name)) { if (it == index) value else underscore() }
        }

        /**
         * Whether [record] is of the record [name], as the compiler expands `is_record/3`: in a guard, a tuple of its size
         * tagged by its name; in a body, a match of its tuple pattern, which reads [record] once.
         */
        fun isRecord(record: OtpErlangObject, name: String): OtpErlangObject {
            if (!inGuard) {
                return ofRecord(record, name, TRUE, underscore(), FALSE)
            }
            val size = integer(fieldsOf(name).size + 1L)
            return andalso(
                listOf(
                    erlangCall("is_tuple", listOf(record)),
                    erlangCall("=:=", listOf(erlangCall("tuple_size", listOf(record)), size)),
                    erlangCall("=:=", listOf(erlangCall("element", listOf(integer(1), record)), OtpErlangAtom(name))),
                ),
            )
        }

        /** The fields of the record [name]. */
        fun fieldsOf(name: String): List<Field> = records[name] ?: throw Unhandled("an undefined record")

        /** A tuple pattern of the record [name], [field] giving the pattern of each field's index. */
        fun recordPattern(name: String, field: (Int) -> OtpErlangObject): OtpErlangObject =
            tupleOf(listOf<OtpErlangObject>(OtpErlangAtom(name)) + fieldsOf(name).indices.map { field(it + 2) })

        /**
         * `case` [record] `of` the record [name]'s pattern, [field] giving each field's, `->` [matched]; [other] `->`
         * [otherwise] `end`.
         */
        fun ofRecord(
            record: OtpErlangObject,
            name: String,
            matched: OtpErlangObject,
            other: OtpErlangObject,
            otherwise: OtpErlangObject,
            field: (Int) -> OtpErlangObject = { underscore() },
        ): OtpErlangObject = caseOf(record, listOf(arrowOf(listOf(recordPattern(name, field)), matched), arrowOf(listOf(other), otherwise)))

        /** `{badrecord, Term}` for [term], not of the record [name]; before OTP 25, `{badrecord, Name}`. */
        fun badRecordError(term: OtpErlangObject, name: String): OtpErlangObject =
            taggedError("badrecord", if (BADRECORD_HOLDS_THE_TERM.isSufficient(level)) term else OtpErlangAtom(name))

        /** A record expression's fields: each name, `_` for `_ = Expr`, to its value. */
        fun recordFields(fields: OtpErlangObject): LinkedHashMap<String, OtpErlangObject> =
            listElements(fields).map(::form).associateTo(LinkedHashMap()) { nameOf(it.elementAt(2)) to it.elementAt(3) }

        /** `#Name.Field`, in a body or a pattern: the field's position in the record's tuple. */
        fun recordIndexOf(t: OtpErlangTuple): OtpErlangObject = integer(recordIndex(atomOf(t.elementAt(2)), t.elementAt(3)).toLong())

        fun recordIndex(record: String, field: OtpErlangObject): Int =
            recordIndex(record, nameOf(field))

        fun recordIndex(record: String, field: String): Int {
            val index = fieldsOf(record).indexOfFirst { it.name == field }
            if (index < 0) throw Unhandled("an undefined record field")
            return index + 2
        }

        fun segments(t: OtpErlangTuple, scope: Scope, pattern: Boolean): List<OtpErlangObject> {
            val elements = listElements(t.elementAt(2)).map(::form)
            // A build's values and sizes, in turn, as each element's pair.
            val built = if (pattern) {
                null
            } else {
                siblingsOrAbsent(elements.flatMap { e -> listOf(form(e.elementAt(2)).takeIf { tag(it) != "string" }, e.elementAt(3).takeIf(::sized)) }, scope).chunked(2)
            }
            return elements.flatMapIndexed { index, e ->
                val value = form(e.elementAt(2))
                val size = e.elementAt(3)
                val types = e.elementAt(4)
                val (builtValue, builtSize) = built?.get(index) ?: listOf(null, null)
                val parts = ArrayList<OtpErlangObject>()
                if (types is OtpErlangList || types is OtpErlangString) {
                    for (type in listElements(types)) {
                        parts += when (type) {
                            is OtpErlangAtom -> callOf(type.atomValue(), emptyList())
                            is OtpErlangTuple -> callOf(atomOf(type.elementAt(0)), listOf(type.elementAt(1)))
                            else -> throw Unhandled("bin type specifier")
                        }
                    }
                }
                if (sized(size)) {
                    // A size reads variables, also in a pattern, as an expression.
                    parts += callOf("size", listOf(builtSize ?: expr(size, scope)))
                }
                if (parts.none { tag(it as OtpErlangTuple) in TYPES }) {
                    parts.add(0, callOf("integer", emptyList()))
                }
                val spec = parts.reduce { a, b -> callOf("-", listOf(a, b)) }
                if (tag(value) == "string") {
                    // One segment per character, as the Erlang compiler expands it.
                    listElements(value.elementAt(2)).map { segmentOf(it, spec) }
                } else {
                    listOf(segmentOf(builtValue ?: pattern(value, scope), spec))
                }
            }
        }

        /** Whether a segment's [size] is one it is given, not `default`. */
        fun sized(size: OtpErlangObject): Boolean = !(size is OtpErlangAtom && size.atomValue() == "default")

        fun segmentOf(value: OtpErlangObject, spec: OtpErlangObject): OtpErlangObject = callOf("::", listOf(value, spec))

        /**
         * [t], a comprehension. A `bc` whose first qualifier is a generator runs that generator's expression before it
         * (`v3_core:bc_tq/4`), so its value is bound first, and the names it binds are bound after the `bc`.
         */
        fun comprehension(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val forms = listElements(t.elementAt(3))
            val first = forms.firstOrNull()?.let(::form)
            val (hoisted, match) = if (tag(t) == "bc" && first != null && tag(first) in generators) {
                val value = scope.function.temporary()
                val read = buildSet {
                    for (part in forms.drop(1)) addAll(variablesOf(part))
                    addAll(variablesOf(t.elementAt(2)))
                    addAll(variablesOf(first.elementAt(2)))
                }
                value to matchOf(value, expr(first.elementAt(3), scope.reading(read)))
            } else {
                null to null
            }
            val parts = inTurn(forms + t.elementAt(2), scope.copy())
            val qualifiers = parts.dropLast(1).mapIndexed { index, (q, live) -> qualifier(form(q), live, hoisted.takeIf { index == 0 }) }
            val (template, inner) = parts.last()
            val options = when (tag(t)) {
                "lc" -> listOf(kw("do", expr(template, inner)))
                "bc" -> listOf(kw("into", OtpErlangBinary(ByteArray(0))), kw("do", expr(template, inner)))
                else -> {
                    // `v3_core:mc_pairs/6` runs a template's key first, and from OTP 29 its value.
                    val (_, _, key, value) = form(template).elements()
                    val pair = if (MC_TEMPLATE_VALUE_FIRST.isSufficient(level)) {
                        val (k, v) = siblings(listOf(value, key), inner).asReversed()
                        if (isPure(key) || isPure(value)) tuple(k, v) else scope.function.temporary().let { blockOf(listOf(matchOf(it, v), tuple(k, it))) }
                    } else {
                        siblings(listOf(key, value), inner).let { (k, v) -> tuple(k, v) }
                    }
                    listOf(kw("into", mapOf(emptyList())), kw("do", pair))
                }
            }
            return blockOf(listOfNotNull(match, callOf("for", qualifiers + listOf(list(options)))))
        }

        /**
         * The generators with a rule, by tag. Each translates its qualifier, taking the term it iterates from `source`: the
         * term where the BIF `test` holds of it, and `otherwise` of it where it doesn't.
         */
        val generators: Map<
            String,
            (q: OtpErlangTuple, scope: Scope, source: (test: String, otherwise: (OtpErlangObject) -> OtpErlangObject) -> OtpErlangObject) -> OtpErlangObject,
        > = mapOf(
            "generate" to { q, scope, source ->
                val enum = source("is_list", ::badGenerator)
                callOf("<-", listOf(pattern(q.elementAt(2), scope), enum))
            },
            // Erlang skips a run its segments don't match by `v3_core`'s rule, which Elixir's `for` follows only where it
            // builds an Erlang comprehension, as for a `for` of one bitstring generator into a list. So the runs are taken
            // there, `<<(<<segments>>) <- bitstring>>` expanded, and give the names they bind to this generator.
            "b_generate" to { q, scope, source ->
                val enum = source("is_bitstring", ::badGenerator)
                val bin = form(q.elementAt(2))
                val matched = pattern(bin, scope)
                val bound = tupleOf(
                    listElements(bin.elementAt(2))
                        .mapNotNull { element -> form(form(element).elementAt(2)).takeIf { tag(it) == "var" }?.let { atomOf(it.elementAt(2)) }?.takeIf { it != "_" } }
                        .distinct()
                        .map(scope::variable),
                )
                val runs = callOf("<<>>", listOf(callOf("<-", listOf(matched, enum))))
                callOf("<-", listOf(bound, callOf("for", listOf(runs, list(listOf(kw("do", bound)))))))
            },
            "m_generate" to { q, scope, source ->
                val enum = source("is_map") { other -> mapIterated(other, scope) }
                val field = form(q.elementAt(2))
                callOf("<-", listOf(tuple(pattern(field.elementAt(2), scope), pattern(field.elementAt(3), scope)), enum))
            },
        )

        /** [q], a comprehension's qualifier; where it is a generator, its expression is [generated], or [hoisted] already. */
        fun qualifier(q: OtpErlangTuple, scope: Scope, hoisted: OtpErlangObject?): OtpErlangObject {
            generators[tag(q)]?.let { generator ->
                return generator(q, scope) { test, otherwise -> typed(hoisted ?: generated(q.elementAt(3), scope), test, scope, otherwise) }
            }

            // OTP 29's `compr_assign` makes `P = E` a generator, `P <:- [E]` (`v3_core:is_generator/1`), where before it is a
            // filter, and only the `Meta` chunk's `enabled_features` tells them apart.
            if (tag(q) == "match") throw Unhandled("a match qualifier")

            return filter(q, scope)
        }

        /**
         * [term], a generator's expression, whose bindings are its own (`erl_lint:handle_generator/5`): a qualifier or the
         * template after it binds such a name afresh, so it gets a version of its own here.
         */
        fun generated(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val own = variablesOf(term).filterTo(HashSet()) { it != "_" && it !in scope.bound }
            if (own.isEmpty()) return expr(term, scope)
            return expr(term, scope.renaming(own.associateWith { ++counter }))
        }

        /**
         * [term], as `v3_core` checks a generator's term before it iterates: where the BIF [test] doesn't hold of it, it is
         * [otherwise].
         */
        fun typed(term: OtpErlangObject, test: String, scope: Scope, otherwise: (OtpErlangObject) -> OtpErlangObject): OtpErlangObject {
            val value = scope.function.temporary()
            val other = scope.function.temporary()
            return caseOf(term, listOf(arrowOf(fnHead(listOf(value), listOf(erlangCall(test, listOf(value)))), value), arrowOf(listOf(other), otherwise(other))))
        }

        /**
         * [term], a map generator's term that isn't a map, as `v3_core` reads it with `erts_internal:mc_iterator/1`:
         * `{bad_generator, Term}` where it isn't an iterator. An iterator is stepped by `erts_internal:map_next/3`, a NIF,
         * which no clauses run.
         */
        fun mapIterated(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val iterator = scope.function.temporary()
            return caseOf(
                remoteCall("erts_internal", "mc_iterator", listOf(term)),
                listOf(
                    arrowOf(listOf(EMPTY), badGenerator(term)),
                    arrowOf(listOf(iterator), remoteCall("erts_internal", "map_next", listOf(integer(0), iterator, OtpErlangAtom("iterator")))),
                ),
            )
        }

        fun badGenerator(term: OtpErlangObject): OtpErlangObject = taggedError("bad_generator", term)

        /**
         * A comprehension's filter, as `v3_core` compiles it: a guard test skips the element where it raises or isn't
         * `true`, and any other expression must be a boolean, else it raises `{bad_filter, Value}`.
         */
        fun filter(q: OtpErlangTuple, scope: Scope): OtpErlangObject {
            if (isGuardTest(q)) {
                return caseOf(EMPTY, listOf(arrowOf(fnHead(listOf(underscore()), listOf(guardTest(q, scope))), TRUE), arrowOf(listOf(underscore()), FALSE)))
            }
            val value = scope.function.temporary()
            return caseOf(
                expr(q, scope),
                listOf(
                    arrowOf(listOf(TRUE), TRUE),
                    arrowOf(listOf(FALSE), FALSE),
                    arrowOf(listOf(value), taggedError("bad_filter", value)),
                ),
            )
        }

        // --- patterns ---

        fun pattern(term: OtpErlangObject, scope: Scope): OtpErlangObject {
            val t = term as? OtpErlangTuple ?: throw Unhandled("non-tuple pattern")
            return when (val tag = tag(t)) {
                in LITERALS -> literal(t)
                "var" -> {
                    val name = atomOf(t.elementAt(2))
                    if (name == "_") {
                        underscore()
                    } else {
                        scope.bound += name
                        scope.variable(name)
                    }
                }
                "cons" -> cons(t) { parts -> parts.map { pattern(it, scope) } }
                "tuple" -> tupleOf(listElements(t.elementAt(2)).map { pattern(it, scope) })
                "match" -> matchOf(pattern(t.elementAt(2), scope), pattern(t.elementAt(3), scope))
                "op" -> patternOp(t, scope)
                "map" -> mapOf(listElements(t.elementAt(2)).map { field ->
                    val f = form(field)
                    tuple(expr(f.elementAt(2), scope), pattern(f.elementAt(3), scope))
                })
                "record" -> recordOf(t.elementAt(2), t.elementAt(3)) { fields -> fields.map { (_, given) -> given?.let { pattern(it, scope) } ?: underscore() } }
                "record_index" -> recordIndexOf(t)
                "bin" -> callOf("<<>>", segments(t, scope, pattern = true))
                else -> throw Unhandled("$tag pattern")
            }
        }

        /** An operator in a pattern: `++` after a literal list, or arithmetic on literals, which the compiler folds. */
        fun patternOp(t: OtpErlangTuple, scope: Scope): OtpErlangObject {
            val name = atomOf(t.elementAt(2))
            if (name == "++" && t.arity() == 5) {
                val left = form(t.elementAt(3))
                val prefix = when (tag(left)) {
                    "string" -> listElements(left.elementAt(2))
                    "nil" -> emptyList()
                    "cons" -> cons(left) { parts -> parts.map { pattern(it, scope) } }.elements().toList().also { elements ->
                        if (elements.lastOrNull().let { it is OtpErlangTuple && it.arity() == 3 && tag(it) == "|" }) throw Unhandled("++ after an improper list pattern")
                    }
                    else -> throw Unhandled("++ after a non-literal in a pattern")
                }
                val right = pattern(t.elementAt(4), scope)
                return if (prefix.isEmpty()) right else improperOf(prefix, right)
            }
            return fold(t)?.let { integer(it) } ?: throw Unhandled("op $name in a pattern")
        }

        /** [t], an operator on integer literals, as the compiler folds it; `null` where it doesn't, or raises. */
        fun fold(t: OtpErlangTuple): BigInteger? {
            fun value(term: OtpErlangObject): BigInteger? {
                val e = term as? OtpErlangTuple ?: return null
                return when (tag(e)) {
                    "integer", "char" -> (e.elementAt(2) as? OtpErlangLong)?.bigIntegerValue()
                    "op" -> fold(e)
                    else -> null
                }
            }
            val name = atomOf(t.elementAt(2))
            val a = value(t.elementAt(3)) ?: return null
            if (t.arity() == 4) {
                return when (name) {
                    "-" -> a.negate()
                    "+" -> a
                    "bnot" -> a.not()
                    else -> null
                }
            }
            val b = value(t.elementAt(4)) ?: return null
            return when (name) {
                "+" -> a + b
                "-" -> a - b
                "*" -> a * b
                "div" -> if (b.signum() == 0) null else a / b
                "rem" -> if (b.signum() == 0) null else a.rem(b)
                "band" -> a.and(b)
                "bor" -> a.or(b)
                "bxor" -> a.xor(b)
                "bsl" -> shift(b)?.let(a::shiftLeft)
                "bsr" -> shift(b)?.let(a::shiftRight)
                else -> null
            }
        }
    }

    // --- helpers ---

    private val FAIL = OtpErlangAtom("fail")

    /** The literal forms. */
    private val LITERALS = setOf("integer", "char", "float", "atom", "string", "nil")

    /** The forms that run nothing: literals and a variable's read. */
    private val PURE = LITERALS + "var"

    /** The forms with clauses or qualifiers of their own, which `siblings` looks for in a later sibling. */
    private val FUNS = setOf("fun", "named_fun", "lc", "bc", "mc")
    private val TYPES = ARGUMENTLESS_SPECS.filterValues { it.first == "type" }.keys
    private val MAP_FIELDS = setOf("map_field_assoc", "map_field_exact")

    /** The operators whose operands `erl_expand_records:bool_operand/2` checks the record reads of, each alone. */
    private val BOOLEAN_OPERATORS = setOf("not", "and", "or", "andalso", "orelse")

    /** The old type tests of arity 1, `erl_internal:old_type_test/2`, each `is_` its name. */
    private val OLD_TYPE_TESTS = setOf("atom", "binary", "float", "function", "integer", "list", "number", "pid", "port", "reference", "tuple")

    private fun andalso(tests: List<OtpErlangObject>): OtpErlangObject = tests.reduce { a, b -> erlangCall("andalso", listOf(a, b)) }

    private fun tag(t: OtpErlangTuple): String = (t.elementAt(0) as? OtpErlangAtom)?.atomValue() ?: "?"

    private fun form(term: OtpErlangObject): OtpErlangTuple = term as? OtpErlangTuple ?: throw Unhandled("a form")

    private fun atomOf(term: OtpErlangObject): String = (term as? OtpErlangAtom)?.atomValue() ?: throw Unhandled("an atom")

    /** The name an `{atom, Anno, Name}` or `{var, Anno, Name}` form gives. */
    private fun nameOf(term: OtpErlangObject): String = atomOf(form(term).elementAt(2))

    private fun intOf(term: OtpErlangObject): Int = smallInt(term) ?: throw Unhandled("an integer")

    private fun literalAtom(term: OtpErlangObject): String? = Atom.toElixirAtom(term)?.atomValue()

    /** A `function` form's name and arity. */
    private fun nameArity(function: OtpErlangTuple): NameArity = NameArity(atomOf(function.elementAt(2)), intOf(function.elementAt(3)))

    /** An attribute's `{Name, Arity}`. */
    private fun nameArityOf(term: OtpErlangObject): NameArity = form(term).let { NameArity(atomOf(it.elementAt(0)), intOf(it.elementAt(1))) }

    private fun listElements(term: OtpErlangObject): List<OtpErlangObject> = cells(term)?.first ?: throw Unhandled("a list")

    private fun charlist(term: OtpErlangObject): OtpErlangList = list(listElements(term))

    /** [count], a shift's bits, where it fits an [Int]. */
    private fun shift(count: BigInteger): Int? = count.takeIf { it.bitLength() < Int.SIZE_BITS }?.toInt()

    private fun meta(anno: OtpErlangObject): OtpErlangObject {
        val line = when (anno) {
            is OtpErlangLong -> anno.longValue()
            is OtpErlangTuple -> (anno.elementAt(0) as? OtpErlangLong)?.longValue()
            else -> null
        } ?: return EMPTY
        return list(listOf(kw("line", integer(line))))
    }

    private fun variable(name: String, version: Int): OtpErlangObject =
        tuple(OtpErlangAtom(name), list(listOf(kw("version", integer(version.toLong())))), NIL)

    private fun callOf(name: String, args: List<OtpErlangObject>?): OtpErlangObject = TermEscapeBuilder.call(OtpErlangAtom(name), args)

    private fun remoteCall(module: String, function: String, args: List<OtpErlangObject>): OtpErlangObject =
        TermEscapeBuilder.remoteCall(module, function, args)

    private fun erlangCall(function: String, args: List<OtpErlangObject>) = remoteCall("erlang", function, args)

    /** `erlang:error(Reason)`. */
    private fun errorOf(reason: OtpErlangObject): OtpErlangObject = erlangCall("error", listOf(reason))

    /** `erlang:error({Tag, Term})`. */
    private fun taggedError(tag: String, term: OtpErlangObject): OtpErlangObject = errorOf(tupleOf(listOf(OtpErlangAtom(tag), term)))

    private fun capture(function: OtpErlangObject, arity: Int): OtpErlangObject =
        callOf("&", listOf(callOf("/", listOf(function, integer(arity.toLong())))))

    private fun remoteCapture(module: String, function: String, arity: Int): OtpErlangObject =
        TermEscapeBuilder.funToQuoted(module, function, arity.toLong())

    private fun applyOf(function: OtpErlangObject, args: List<OtpErlangObject>): OtpErlangObject =
        TermEscapeBuilder.call(callOf(".", listOf(function)), args)

    private fun underscore(): OtpErlangObject = callOf("_", null)

    private fun matchOf(pattern: OtpErlangObject, value: OtpErlangObject): OtpErlangObject = callOf("=", listOf(pattern, value))

    private fun tupleOf(elements: List<OtpErlangObject>): OtpErlangObject = TermEscapeBuilder.tuple(elements)

    private fun mapOf(pairs: List<OtpErlangObject>): OtpErlangObject = callOf("%{}", pairs)

    private fun blockOf(exprs: List<OtpErlangObject>): OtpErlangObject = exprs.singleOrNull() ?: callOf("__block__", exprs)

    private fun caseOf(subject: OtpErlangObject, arrows: List<OtpErlangObject>): OtpErlangObject =
        callOf("case", listOf(subject, list(listOf(kw("do", list(arrows))))))

    private fun kw(key: String, value: OtpErlangObject): OtpErlangObject = tuple(OtpErlangAtom(key), value)

    private fun arrowOf(head: List<OtpErlangObject>, body: OtpErlangObject): OtpErlangObject = callOf("->", listOf(list(head), body))

    /** `[heads | tail]`: [heads], not empty, with [tail] after the last. */
    private fun improperOf(heads: List<OtpErlangObject>, tail: OtpErlangObject): OtpErlangList =
        list(heads.dropLast(1) + callOf("|", listOf(heads.last(), tail)))

    /** The terms [term], an abstract form's tuple or list, holds. */
    private fun subterms(term: OtpErlangObject): Array<OtpErlangObject> =
        when (term) {
            is OtpErlangTuple -> term.elements()
            is OtpErlangList -> term.elements()
            else -> emptyArray()
        }
}
