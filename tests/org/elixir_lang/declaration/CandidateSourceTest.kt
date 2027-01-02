package org.elixir_lang.declaration

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parentsOfType
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/** Each candidate written `line name=applicability`, `line` being where its element starts. */
class CandidateSourceTest : ExpanderSettingTestCase() {
    fun testPrefixMatchIsNoCandidate() {
        configure("applicability.ex")

        assertNamedInFullIsCandidate("Uses.fo_local(1)", false, 20)
        assertCandidates("fo(1)", false)
    }

    fun testDelegationTargetThroughPrefixMatchedHeadIsNoCandidate() {
        configure("applicability.ex")

        assertNamedInFullIsCandidate("Uses.foo(1)", true, 2)
        assertCandidates("fo(1)", true)
    }

    fun testAsTargetThroughPrefixMatchedHeadIsNoCandidate() {
        configure("applicability.ex")

        assertNamedInFullIsCandidate("Uses.renamed(1)", true, 4)
        assertCandidates("ren(1)", true)
    }

    fun testChainedDelegationNearMissIsWrongArity() {
        configure("applicability.ex")

        assertCandidates(
            "chained(1, 2)",
            true,
            "18 chained=WRONG_ARITY",
            "9 size=WRONG_ARITY",
            "4 bar=WRONG_ARITY"
        )
    }

    fun testNamedExceptionUseReachesOnlyItsName() {
        configure("applicability.ex")

        assertCandidates("exception(1)", false, "19 exception=VALID")
    }

    fun testNamelessUseReachesBothExceptionDeclarations() {
        configure("applicability.ex")

        assertUnquoteCallCandidates(false, "19 exception=OPAQUE", "19 message=OPAQUE")
    }

    fun testNamelessUseIsOpaqueWhereTheArityFits() {
        configure("applicability.ex")

        assertUnquoteCallCandidates(false, "16 foo=OPAQUE", "20 fo_local=OPAQUE")
    }

    fun testNamelessUseIsWrongArityWhereTheArityDoesNotFit() {
        configure("applicability.ex")

        assertUnquoteCallCandidates(true, "24 uses=WRONG_ARITY")
    }

    fun testQuotedEExNameNearMissIsWrongArity() {
        configure("applicability.ex")
        val eex = call("EEx.function_from_string(:def, :\"quoted_eex\"")
        val state = ResolveState.initial()
        val form = DeclaringForm.syntacticForm(eex) ?: DeclaringForm.resolvingForm(eex, state)
        val declaration = Declarations.of(form!!, eex, state).single().declaration!!
        val use = Use.of(call("quoted_eex(1, 2)")) as Use.Named

        assertEquals(Applicability.WRONG_ARITY, Applicability.of(declaration, use.name, false))
    }

    fun testEmbedTemplateWithNoArgumentsIsWrongArity() {
        configure("applicability.ex")

        assertCandidates("page_template()", false, "22 page_template=WRONG_ARITY")
    }

    fun testUndecidedEExKindLocalWrongArityNamesItsArity() {
        configure("eex_kind.ex")

        assertRejectedNaming("dyn(1, 2)", "dyn/[1]")
    }

    fun testUndecidedEExKindRemoteWrongArityNamesItsArity() {
        configure("eex_kind.ex")

        assertRejectedNaming("EExKind.dyn(1, 2)", "dyn/[1]")
    }

    fun testUndecidedEExKindBesideAClauseNamesBoth() {
        configure("eex_kind.ex")

        assertRejectedNaming("other(1, 2)", "other/[3]", "other/[1]")
    }

    /** The import and the `defdelegate` both reach `target/1`: each candidate keeps its own route's reach and paths. */
    fun testEachRouteToADeclarationKeepsItsOwnReachAndPaths() {
        configure("two_routes.ex")

        assertEquals(
            setOf(
                "2 target DELEGATION_TARGET via [7]",
                "2 target IMPORT via [6]",
                "7 target OWN via []"
            ),
            candidates("target(1)", false).map { found ->
                "${lineOf(found.element)} ${found.candidate.declaration.name} ${found.candidate.reach} " +
                    "via ${found.via.map { lineOf(it) }}"
            }.toSet()
        )
    }

    /** Through `NestedA`'s `defdelegate`, each route `NestedB` reaches `t/1` by keeps its own reach and paths. */
    fun testEachRouteThroughADelegationKeepsItsOwnReachAndPaths() {
        configure("nested_routes.ex")

        assertEquals(
            listOf(
                "11 t OWN via []",
                "2 t DELEGATION_TARGET via [11, 7]",
                "2 t UNHELD_DELEGATION_TARGET via [6, 11]",
                "7 t DELEGATION_TARGET via [11]"
            ),
            candidates("t(1)", false).map { found ->
                "${lineOf(found.element)} ${found.candidate.declaration.name} ${found.candidate.reach} " +
                    "via ${found.via.map { lineOf(it) }}"
            }.sorted()
        )
    }

    /** A `defdelegate` reaches only the target it names, so a prefix match behind it is no candidate. */
    fun testNamelessUseReachesNoPrefixMatchBehindADelegation() {
        configure("applicability.ex")

        val actual = candidates("Uses.unquote(f)(1)", true).map(::describe)

        assertTrue("2 foo=OPAQUE not in $actual", "2 foo=OPAQUE" in actual)
        assertEquals(emptyList<String>(), actual.filter { it.startsWith("3 ") || it.startsWith("5 ") })
    }

    /** A `def` a `quote` writes is quoted code, so `Left.unquote(name)(1)` in its body calls with one argument. */
    fun testANamelessUseInADefAQuoteWritesCallsWithItsArguments() {
        configure("unquote_arity.ex")

        assertEquals(
            listOf("3 one=OPAQUE"),
            candidates("Arities.unquote(defined)(1)", false).filter { lineOf(it.element) in 2..4 }.map(::describe)
        )
    }

    /** A piped value is one more argument: `:x |> Left.unquote(name)(1)` calls with two. */
    fun testAPipedArgumentCountsInANamelessUsesArity() {
        configure("unquote_arity.ex")

        assertEquals(
            listOf("Arities.unquote(piped) [3 one=OPAQUE]", "Arities.unquote(piped)(1) [4 two=OPAQUE]"),
            listOf("Arities.unquote(piped)", "Arities.unquote(piped)(1)").map { text ->
                "$text ${candidates(text, false).filter { lineOf(it.element) in 2..4 }.map(::describe).sorted()}"
            }
        )
    }

    /**
     * A `do` block is one more argument to the argument list it follows: `Left.unquote(name) do ... end` is a call to
     * `unquote/2`, which Elixir does not unquote, and `Left.unquote(name)(1) do ... end` calls with two.
     */
    fun testADoBlockCountsInTheArgumentListItFollows() {
        configure("unquote_arity.ex")

        assertEquals(
            listOf("Arities.unquote(block) []", "Arities.unquote(block)(1) [4 two=OPAQUE]"),
            listOf("Arities.unquote(block)", "Arities.unquote(block)(1)").map { text ->
                "$text ${candidates(text, false).filter { lineOf(it.element) in 2..4 }.map(::describe).sorted()}"
            }
        )
    }

    /** `Left.unquote(name)(args)` calls with `args`, so `unquote`'s own argument is not counted. */
    fun testANamelessUsesArityIsItsSecondArgumentList() {
        configure("unquote_arity.ex")

        assertEquals(
            listOf(
                "Arities.unquote(name) ic=false [2 zero=OPAQUE]",
                "Arities.unquote(name) ic=true [2 zero=OPAQUE, 3 one=WRONG_ARITY, 4 two=WRONG_ARITY]",
                "Arities.unquote(name)() ic=false [2 zero=OPAQUE]",
                "Arities.unquote(name)() ic=true [2 zero=OPAQUE, 3 one=WRONG_ARITY, 4 two=WRONG_ARITY]",
                "Arities.unquote(name)(1, 2) ic=false [4 two=OPAQUE]",
                "Arities.unquote(name)(1, 2) ic=true [2 zero=WRONG_ARITY, 3 one=WRONG_ARITY, 4 two=OPAQUE]",
                "Arities.unquote(name)(unquote_splicing(xs)) ic=false [2 zero=OPAQUE, 3 one=OPAQUE, 4 two=OPAQUE]",
                "Arities.unquote(name)(unquote_splicing(xs)) ic=true [2 zero=OPAQUE, 3 one=OPAQUE, 4 two=OPAQUE]",
                "Arities.unquote(name)(unquote_splicing([1, 2])) ic=false [4 two=OPAQUE]",
                "Arities.unquote(name)(unquote_splicing([1, 2])) ic=true [2 zero=WRONG_ARITY, 3 one=WRONG_ARITY, 4 two=OPAQUE]",
            ),
            listOf(
                "Arities.unquote(name)",
                "Arities.unquote(name)()",
                "Arities.unquote(name)(1, 2)",
                "Arities.unquote(name)(unquote_splicing(xs))",
                "Arities.unquote(name)(unquote_splicing([1, 2]))",
            ).flatMap { text ->
                listOf(false, true).map { incompleteCode ->
                    val found = candidates(text, incompleteCode).filter { lineOf(it.element) in 2..4 }.map(::describe).sorted()

                    "$text ic=$incompleteCode $found"
                }
            }
        )
    }

    /**
     * `Left.unquote(name)()` calls any function of `Left` where the nearest `quote`, definition, typespec or call body
     * round it unquotes, and `unquote/1` where that leaves it alone.
     */
    fun testAQualifiedUnquoteIsReadByWhatHoldsIt() {
        configure("unquote_arity.ex")

        assertEquals(
            unquotedIn("Unquoting").joinToString("\n") { "$it any function" } + "\n" +
                unquotedIn("LeftAlone").joinToString("\n") { "$it unquote/1" },
            (unquotedIn("Unquoting") + unquotedIn("LeftAlone")).joinToString("\n") { "$it ${calls(it)}" }
        )
    }

    fun testAQualifiedUnquoteKeepsItsReading() {
        configure("unquote_arity.ex")

        assertEquals(
            unquotedIn("StillUnquoting").joinToString("\n") { "$it any function" } + "\n" +
                unquotedIn("StillLeftAlone").joinToString("\n") { "$it unquote/1" },
            (unquotedIn("StillUnquoting") + unquotedIn("StillLeftAlone")).joinToString("\n") { "$it ${calls(it)}" }
        )
    }

    /** The name each `Arities.unquote(name)()` in [module] unquotes. */
    private fun unquotedIn(module: String): List<String> =
        Regex("""Arities\.unquote\((\w+)\)\(\)""")
            .findAll(myFixture.file.text.substringAfter("defmodule $module do\n").substringBefore("\nend\n"))
            .map { it.groupValues[1] }.toList().also { assertTrue("$module unquotes", it.isNotEmpty()) }

    /** What `Arities.unquote([name])()` calls: its candidates are `Arities`' functions of no argument, or none. */
    private fun calls(name: String): String {
        val text = "Arities.unquote($name)()"
        val offset = myFixture.file.text.indexOf(text)
        val call = InjectedLanguageManager.getInstance(project).findInjectedElementAt(myFixture.file, offset)
            ?.parentsOfType<Call>()?.last { it.text == text }
            ?: call(text)
        val found = sourceFor(Feature.SYMBOL_REFERENCES).candidates(Use.of(call)!!, false).map(::describe)

        return if (found == listOf("2 zero=OPAQUE")) "any function" else if (found.isEmpty()) "unquote/1" else "$found"
    }

    /** Each `defdelegate` head a nameless use crosses must take the arity reaching it, and passes on its largest. */
    fun testANamelessUseFitsADelegationThroughTheHeadsCrossed() {
        configure("applicability.ex")

        assertEquals(
            listOf(
                "FitDelegator.unquote(name)(1) [42 f=OPAQUE via [47], 42 f=WRONG_ARITY via [48], 43 h=WRONG_ARITY via [49]]",
                "FitChain.unquote(name)(1) [42 f=OPAQUE via [59, 47]]"
            ),
            listOf("FitDelegator.unquote(name)(1)", "FitChain.unquote(name)(1)").map { text ->
                val targets = candidates(text, true)
                    .filter { lineOf(it.element) in 42..43 }
                    .map { "${describe(it)} via ${it.via.map(::lineOf)}" }
                    .sorted()

                "$text $targets"
            }
        )
    }

    /** A head with no largest arity passes on an arity that is not known, so its target's fit is not decidable. */
    fun testANamedUseThroughAHeadWithNoLargestArityIsOpaque() {
        configure("applicability.ex")

        assertEquals(
            listOf("69 open=OPAQUE via [74]", "70 open=OPAQUE via [74]"),
            candidates("OpenDelegator.open(1, 2)", false)
                .filter { lineOf(it.element) in 69..70 }
                .map { "${describe(it)} via ${it.via.map(::lineOf)}" }
                .sorted()
        )
    }

    /** An `import` that leaves out the use's arity leaves the head, and what it delegates to, a wrong arity. */
    fun testANamedUseAnImportLeavesOutIsAWrongArityThroughADelegation() {
        configure("applicability.ex")

        assertEquals(
            listOf("80 pair=WRONG_ARITY via [88, 84]", "84 pair=WRONG_ARITY via [88]"),
            candidates("pair(1)", true)
                .filter { lineOf(it.element) in 80..84 }
                .map { "${describe(it)} via ${it.via.map(::lineOf)}" }
                .sorted()
        )
    }

    /** An `import` that leaves out the use's arity rejects what a head with no largest arity delegates to as well. */
    fun testANamedUseAnImportLeavesOutIsAWrongArityThroughAHeadWithNoLargestArity() {
        configure("applicability.ex")

        assertEquals(
            listOf("69 open=WRONG_ARITY via [94, 74]", "70 open=WRONG_ARITY via [94, 74]"),
            candidates("open(1)", true)
                .filter { lineOf(it.element) in 69..70 }
                .map { "${describe(it)} via ${it.via.map(::lineOf)}" }
                .sorted()
        )
    }

    /** The walk reads no expansion, so nothing it finds is past a point an expansion couldn't follow. */
    fun testTheWalksFindsAreCertain() {
        configure("applicability.ex")
        val found = listOf("Uses.foo(1)", "chained(1, 2)", "exception(1)", "Uses.unquote(f)(1)").flatMap { candidates(it, false) }

        assertTrue("the walk finds something", found.isNotEmpty())
        assertEquals(emptyList<Uncertain>(), found.mapNotNull { it.uncertain })
    }

    /** The walk's empty answer is the absence its readers take it for. */
    fun testTheWalksAbsenceIsCertain() {
        configure("applicability.ex")
        val answer = sourceFor(Feature.SYMBOL_REFERENCES).answer(Use.of(call("fo(1)"))!!, false)

        assertEquals(Answer(emptyList(), null), answer)
    }

    private fun configure(file: String) {
        myFixture.copyDirectoryToProject("", "")
        myFixture.configureFromTempProjectFile(file)
    }

    private fun assertCandidates(text: String, incompleteCode: Boolean, vararg expected: String) =
        assertEquals(expected.toList(), candidates(text, incompleteCode).map(::describe))

    private fun assertUnquoteCallCandidates(incompleteCode: Boolean, vararg expected: String) {
        val actual = candidates("Uses.unquote(f)(1)", incompleteCode).map(::describe)

        for (candidate in expected) {
            assertTrue("$candidate not in $actual", candidate in actual)
        }
    }

    /** That a use naming the element at [line] in full has it as a candidate, so that a prefix use not having it is not vacuous. */
    private fun assertNamedInFullIsCandidate(text: String, incompleteCode: Boolean, line: Int) {
        val lines = candidates(text, incompleteCode).map { lineOf(it.element) }

        assertTrue("nothing at line $line in $lines", line in lines)
    }

    private fun assertRejectedNaming(text: String, vararg expected: String) {
        val use = call(text)
        val named = RejectedCall.named(candidates(text, false), Found::candidate, use is Qualified) { _, _ -> true }

        assertEquals(
            expected.toList(),
            named?.map { "${it.candidate.candidate.declaration.name}/${it.arities}" }
        )
    }

    private fun candidates(text: String, incompleteCode: Boolean): List<Found> =
        sourceFor(Feature.SYMBOL_REFERENCES).candidates(Use.of(call(text))!!, incompleteCode)

    private fun describe(found: Found): String =
        "${lineOf(found.element)} ${found.candidate.declaration.name}=${found.candidate.applicability}"

    private fun call(text: String): Call {
        val offset = myFixture.file.text.indexOf(text).also { assertTrue("`$text` not in the file", it >= 0) }

        return PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java)
            .first { it.textRange.startOffset == offset && it.text.startsWith(text) }
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/declaration/candidate_source"
}
