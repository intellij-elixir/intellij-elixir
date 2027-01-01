package org.elixir_lang.documentation

import com.intellij.codeInsight.documentation.DocumentationManagerProtocol.PSI_ELEMENT_PROTOCOL_REF_SEPARATOR
import com.intellij.openapi.roots.ModuleRootManager
import org.elixir_lang.declaration.enableExpander

/** A function's documentation shows every arity of its name, ascending, with a header linking to each, opened at the arity used. */
class EveryArityQuickDocumentationTest : QuickDocumentationTestCase() {
    private fun configure(caller: String) {
        myFixture.configureByText(
            "arities.ex",
            """
            defmodule Arities do
              @doc "Three."
              def push(a, b, c), do: {a, b, c}

              @doc "One."
              def push(a), do: a

              @doc "Two."
              def push(a, b), do: {a, b}

              @doc "Other."
              def other(a), do: a

              $caller
            end
            """.trimIndent()
        )
    }

    fun testEveryArityIsShownAscendingWhateverTheSourceOrder() {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        val documentation = quickDocumentationAtCaret().orEmpty()
        val order = listOf("One.", "Two.", "Three.").map { documentation.indexOf(it) }

        assertTrue("Expected each arity's @doc, got: $documentation", order.all { it >= 0 })
        assertEquals("Expected ascending arity, got: $documentation", order.sorted(), order)
        assertFalse("Expected no other function's @doc, got: $documentation", "Other." in documentation)
    }

    fun testTheHeaderLinksNameEntriesThatExist() {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        val documentation = quickDocumentationAtCaret().orEmpty()
        val ids = linkedIds(documentation)

        assertEquals("Expected a link per arity, got: $documentation", 3, ids.distinct().size)
        for (id in ids) {
            assertTrue("Expected an entry with id $id, got: $documentation", """id="$id"""" in documentation)
        }
    }

    fun testASingleArityHasNoHeader() {
        configure("def calls(a), do: ot<caret>her(a)")

        val documentation = quickDocumentationAtCaret().orEmpty()

        assertTrue("Expected the @doc, got: $documentation", "Other." in documentation)
        assertEquals("Expected no header, got: $documentation", emptyList<String>(), linkedIds(documentation))
    }

    fun testTheDocumentationOpensAtTheArityCalled() {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        val anchor = myFixture.documentationAnchorAtCaret(project)
        val documentation = quickDocumentationAtCaret().orEmpty()

        assertNotNull("Expected an anchor", anchor)
        assertTrue("Expected the anchor ($anchor) on an entry, got: $documentation", """id="$anchor"""" in documentation)
        assertTrue("Expected the entry anchored to hold Two., got: $documentation", "Two." in anchoredEntry(documentation, anchor))
    }

    /** A call interpolated into a quoted atom is a call: the atom around it does not decide the arity. */
    fun testACallInterpolatedInAQuotedAtomOpensAtItsArity() {
        configure("def calls(a), do: :\"#{pu<caret>sh(a, a)}\"")

        val anchor = myFixture.documentationAnchorAtCaret(project)
        val documentation = quickDocumentationAtCaret().orEmpty()

        assertNotNull("Expected an anchor, got: $documentation", anchor)
        assertTrue("Expected the entry anchored to hold Two., got: $documentation", "Two." in anchoredEntry(documentation, anchor))
    }

    fun testACapturedFunctionOpensAtItsArity() {
        configure("def calls, do: &pu<caret>sh/3")

        val anchor = myFixture.documentationAnchorAtCaret(project)
        val documentation = quickDocumentationAtCaret().orEmpty()

        assertNotNull("Expected an anchor", anchor)
        assertTrue("Expected the entry anchored to hold Three., got: $documentation", "Three." in anchoredEntry(documentation, anchor))
    }

    fun testAnArityNoEntryHasOpensAtNone() {
        configure("def calls(a), do: pu<caret>sh(a, a, a, a)")

        assertTrue("Expected the arities that exist", "Three." in quickDocumentationAtCaret().orEmpty())
        assertNull(myFixture.documentationAnchorAtCaret(project))
    }

    /** Defaults are one function at the arities they cover: one entry, anchored whichever of them is used. */
    fun testDefaultsAreOneEntryAnchoredAtEveryArityTheyCover() {
        val documentation = quickDocumentationIn(
            "defaults.ex",
            """
            defmodule Defaults do
              @doc "Defaults."
              def snoc(q, x \\ nil), do: {q, x}

              @doc "Three."
              def snoc(a, b, c), do: {a, b, c}

              def calls(a), do: sn<caret>oc(a)
            end
            """.trimIndent()
        )

        val anchor = myFixture.documentationAnchorAtCaret(project)

        assertEquals("Expected an entry per function, got: $documentation", 2, linkedIds(documentation).distinct().size)
        assertTrue("Expected the entry anchored to hold Defaults., got: $documentation", "Defaults." in anchoredEntry(documentation, anchor))
    }

    /** The default arity is as much the defaults' entry as the full one. */
    fun testTheOtherArityTheDefaultsCoverOpensAtTheSameEntry() {
        val documentation = quickDocumentationIn(
            "defaults.ex",
            """
            defmodule Defaults do
              @doc "Defaults."
              def snoc(q, x \\ nil, y \\ nil), do: {q, x, y}

              @doc "Four."
              def snoc(a, b, c, d), do: {a, b, c, d}

              def calls(a), do: sn<caret>oc(a, a)
            end
            """.trimIndent()
        )

        val anchor = myFixture.documentationAnchorAtCaret(project)

        assertNotNull("Expected an anchor", anchor)
        assertTrue("Expected the entry anchored to hold Defaults., got: $documentation", "Defaults." in anchoredEntry(documentation, anchor))
    }

    /** From outside the module, a private arity is not listed with the others, nor is one marked `@doc false`. */
    fun testAPrivateAndAHiddenArityAreNotListedForARemoteCall() {
        val documentation = quickDocumentationIn(
            "visible.ex",
            """
            defmodule Visible do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, b), do: {a, b}

              defp push(a, b, c), do: {a, b, c}

              @doc "Four."
              def push(a, b, c, d), do: push(a, b, c) && d
            end

            defmodule Caller do
              def calls(a), do: Visible.pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertTrue("Expected the visible arities, got: $documentation", "One." in documentation && "Four." in documentation)
        assertEquals("Expected a link per visible arity, got: $documentation", 2, linkedIds(documentation).distinct().size)
        assertFalse("Expected no entry for push(a, b, c), got: $documentation", "push(a, b, c)" in documentation)
        assertFalse("Expected no entry for push(a, b), got: $documentation", "push(a, b)" in documentation)
    }

    /** A function is hidden by the `@doc false` above its first clause, whichever clauses follow, so none of its clauses lists it. */
    fun testAHiddenFunctionWithSeveralClausesIsNotListedForARemoteCall() {
        val documentation = quickDocumentationIn(
            "clauses.ex",
            """
            defmodule Clauses do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, 0), do: a
              def push(a, b), do: {a, b}
            end

            defmodule Caller do
              def calls(a), do: Clauses.pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertTrue("Expected the visible arity, got: $documentation", "One." in documentation)
        assertFalse("Expected no entry for push(a, b), got: $documentation", "push(a, b)" in documentation)
    }

    /** Inside the module that defines them, a local call can call a private arity and one marked `@doc false`, so both are listed. */
    fun testALocalCallListsThePrivateAndHiddenArities() {
        val documentation = quickDocumentationIn(
            "local.ex",
            """
            defmodule Local do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, b), do: {a, b}

              defp push(a, b, c), do: {a, b, c}

              def calls(a), do: pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertEquals("Expected a link per arity, got: $documentation", 3, linkedIds(documentation).distinct().size)
        assertTrue("Expected push(a, b), got: $documentation", "push(a, b)" in documentation)
        assertTrue("Expected push(a, b, c), got: $documentation", "push(a, b, c)" in documentation)
    }

    /** A head is inside its module, so it lists every arity of its name whatever their visibility. */
    fun testAPrivateHeadListsEveryArityOfItsName() {
        val documentation = quickDocumentationIn(
            "head.ex",
            """
            defmodule Head do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, b), do: {a, b}

              defp pu<caret>sh(a, b, c), do: {a, b, c}
            end
            """.trimIndent()
        )

        assertEquals("Expected a link per arity, got: $documentation", 3, linkedIds(documentation).distinct().size)
        assertTrue("Expected push(a), got: $documentation", "One." in documentation)
        assertTrue("Expected push(a, b), got: $documentation", "push(a, b)" in documentation)
    }

    /** A call is documented where it lands, even on an arity that is private or hidden. */
    fun testACallToAPrivateArityDocumentsThatArity() {
        val documentation = quickDocumentationIn(
            "private.ex",
            """
            defmodule Private do
              @doc "One."
              def push(a), do: a

              @doc "Private two."
              defp push(a, b), do: {a, b}

              def calls(a), do: pu<caret>sh(a, a)
            end
            """.trimIndent()
        )

        assertTrue("Expected the private arity's doc, got: $documentation", "Private two." in documentation)
    }

    /** A delegation is documented by its target, which shows every arity as a function does. */
    fun testADelegationsTargetShowsEveryArity() {
        myFixture.addFileToProject(
            "target.ex",
            """
            defmodule Target do
              @doc "Target one."
              def push(a), do: a

              @doc "Target two."
              def push(a, b), do: {a, b}
            end
            """.trimIndent()
        )
        val documentation = quickDocumentationIn(
            "delegator.ex",
            """
            defmodule Delegator do
              defdelegate push(a), to: Target

              def calls(a), do: pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertTrue("Expected both arities of the target, got: $documentation", "Target one." in documentation && "Target two." in documentation)
        assertEquals("Expected a link per arity, got: $documentation", 2, linkedIds(documentation).distinct().size)
    }

    /** An imported call is a use from outside the module that defines the function, so it lists no private or `@doc false` arity. */
    fun testAnImportedCallListsNoPrivateOrHiddenArity() {
        myFixture.addFileToProject(
            "other.ex",
            """
            defmodule Other do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, b), do: {a, b}

              defp push(a, b, c), do: {a, b, c}

              @doc "Four."
              def push(a, b, c, d), do: push(a, b, c) && d
            end
            """.trimIndent()
        )
        val documentation = quickDocumentationIn(
            "importer.ex",
            """
            defmodule Importer do
              import Other

              def calls(a), do: pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertOnlyTheVisibleArities(documentation)
    }

    /** A local call to a delegation reaches its target, which is another module, so the target's private arities are not listed. */
    fun testALocalCallToADelegationListsNoPrivateOrHiddenArityOfItsTarget() {
        myFixture.addFileToProject(
            "other.ex",
            """
            defmodule Other do
              @doc "One."
              def push(a), do: a

              @doc false
              def push(a, b), do: {a, b}

              defp push(a, b, c), do: {a, b, c}

              @doc "Four."
              def push(a, b, c, d), do: push(a, b, c) && d
            end
            """.trimIndent()
        )
        val documentation = quickDocumentationIn(
            "delegator.ex",
            """
            defmodule Delegator do
              defdelegate push(a), to: Other

              def calls(a), do: pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertOnlyTheVisibleArities(documentation)
    }

    /** The `@doc false` nearest the function hides the arity, whatever keyword `@doc` is written above it. */
    fun testMetadataAboveAHiddenArityDoesNotShowIt() {
        val documentation = quickDocumentationIn(
            "metadata.ex",
            """
            defmodule Metadata do
              @doc "One."
              def push(a), do: a

              @doc since: "1.0"
              @doc false
              def push(a, b), do: {a, b}
            end

            defmodule Caller do
              def calls(a), do: Metadata.pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertTrue("Expected the visible arity, got: $documentation", "One." in documentation)
        assertFalse("Expected no entry for push(a, b), got: $documentation", "push(a, b)" in documentation)
    }

    /** As in Elixir, the `@doc` nearest the function stands: `false` after a text replaces it, and a text after a text does. */
    fun testTheNearestDocIsTheOneShown() {
        val documentation = quickDocumentationIn(
            "nearest.ex",
            """
            defmodule Nearest do
              @doc "Replaced by false."
              @doc false
              def push(a), do: a

              @doc "Replaced by the next."
              @doc "Stands."
              def push(a, b), do: {a, b}
            end

            defmodule Caller do
              def calls(a), do: Nearest.pu<caret>sh(a)
            end
            """.trimIndent()
        )

        assertTrue("Expected the nearest doc, got: $documentation", "Stands." in documentation)
        assertFalse("Expected no doc replaced by false, got: $documentation", "Replaced by false." in documentation)
        assertFalse("Expected no doc replaced by a later one, got: $documentation", "Replaced by the next." in documentation)
    }

    /** Following a link to an arity opens the card at that arity's entry. */
    fun testFollowingAFunctionLinkOpensAtTheArityLinked() {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        assertEquals("arity-3", myFixture.followedAnchorAtCaret(project, "psi_element://Arities.push/3"))
        assertEquals("arity-1", myFixture.followedAnchorAtCaret(project, "psi_element://Arities.push/1"))
    }

    /** An anchor written in the link wins over the one its arity gives. */
    fun testAnAnchorWrittenInTheLinkWinsOverItsArity() {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        assertEquals(
            "arity-1",
            myFixture.followedAnchorAtCaret(project, "psi_element://Arities.push/3$PSI_ELEMENT_PROTOCOL_REF_SEPARATOR" + "arity-1")
        )
    }

    /** A bodiless head and a clause written alike are one head: the header shows it once under the entry's linked signature. */
    fun testAHeadWrittenTwiceIsListedOnceAmongSeveralArities() {
        val documentation = quickDocumentationIn(
            "reducing.ex",
            """
            defmodule Reducing do
              @doc "Two."
              def reduce(enumerable, fun)
              def reduce([h | t], fun), do: {h, t, fun}
              def reduce(enumerable, fun), do: {enumerable, fun}

              @doc "Three."
              def reduce(enumerable, acc, fun), do: {enumerable, acc, fun}

              def calls(a), do: red<caret>uce(a, a)
            end
            """.trimIndent()
        )
        assertEquals("Expected the signature linked once in the header, got: $documentation", 1, linkedHeads(documentation, "reduce").count { it == ("2" to "enumerable, fun") })
        assertEquals("Expected the repeated head once, got: $documentation", 1, Regex.fromLiteral("def reduce(enumerable, fun)").findAll(documentation).count())
        assertEquals("Expected the other head of the entry kept, got: $documentation", 1, Regex.fromLiteral("def reduce([h | t], fun)").findAll(documentation).count())
    }

    /** A function of one arity shows a head written twice once. */
    fun testAHeadWrittenTwiceIsShownOnceForASingleArity() {
        val documentation = quickDocumentationIn(
            "reducing_one.ex",
            """
            defmodule ReducingOne do
              @doc "Two."
              def reduce(enumerable, fun)
              def reduce([h | t], fun), do: {h, t, fun}
              def reduce(enumerable, fun), do: {enumerable, fun}

              def calls(a), do: red<caret>uce(a, a)
            end
            """.trimIndent()
        )

        assertEquals("Expected the repeated head once, got: $documentation", 1, Regex.fromLiteral("def reduce(enumerable, fun)").findAll(documentation).count())
        assertEquals("Expected the other head kept, got: $documentation", 1, Regex.fromLiteral("def reduce([h | t], fun)").findAll(documentation).count())
    }

    private fun assertOnlyTheVisibleArities(documentation: String) {
        assertTrue("Expected the visible arities, got: $documentation", "One." in documentation && "Four." in documentation)
        assertEquals("Expected a link per visible arity, got: $documentation", 2, linkedIds(documentation).distinct().size)
        assertFalse("Expected no entry for push(a, b, c), got: $documentation", "push(a, b, c)" in documentation)
        assertFalse("Expected no entry for push(a, b), got: $documentation", "push(a, b)" in documentation)
    }

    /** With the expander on and no SDK to expand with, the name index answers, so a call still lists every arity. */
    fun testWithTheExpanderOnAndNoSdkACallListsEveryArity() = withTheExpanderOnAndNoSdk {
        configure("def calls(a), do: pu<caret>sh(a, a)")

        assertEveryArity(quickDocumentationAtCaret().orEmpty())
    }

    /** With the expander on and no SDK to expand with, the name index answers, so a head still lists every arity. */
    fun testWithTheExpanderOnAndNoSdkAHeadListsEveryArity() = withTheExpanderOnAndNoSdk {
        configure("")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("def push(a)") + "def pu".length)

        assertEveryArity(quickDocumentationAtCaret().orEmpty())
    }

    /** With the expander on and no SDK to expand with, a function's later clause is documented at its head as its first is. */
    fun testWithTheExpanderOnAndNoSdkALaterClausesHeadIsDocumented() = withTheExpanderOnAndNoSdk {
        val documentation = quickDocumentationIn(
            "clauses.ex",
            """
            defmodule Clauses do
              @doc "Ones."
              def one(1), do: 1
              def o<caret>ne(2), do: 2
            end
            """.trimIndent()
        )

        assertTrue("Expected the function's @doc, got: $documentation", "Ones." in documentation)
    }

    /**
     * With no SDK, the expander's answer is what the name index holds, and it keys no module whose name is computed, so
     * a head in such a module is documented with nothing: blank, as nothing is known of it.
     */
    fun testWithTheExpanderOnAndNoSdkAHeadInAModuleWhoseNameIsComputedIsNotDocumented() = withTheExpanderOnAndNoSdk {
        val documentation = quickDocumentationIn(
            "shapes.ex",
            """
            for kind <- [Circle, Square] do
              defmodule Module.concat(Shape, kind) do
                @doc "The area."
                def ar<caret>ea(x), do: x
              end
            end
            """.trimIndent()
        )

        assertEquals("", documentation)
    }

    /** [test], run with the expander on and the module given no SDK, so the expander has nothing to expand with. */
    private fun withTheExpanderOnAndNoSdk(test: () -> Unit) {
        enableExpander(testRootDisposable)
        assertNull(ModuleRootManager.getInstance(module).sdk)
        test()
    }

    private fun assertEveryArity(documentation: String) {
        val order = listOf("One.", "Two.", "Three.").map { documentation.indexOf(it) }

        assertTrue("Expected each arity's @doc, got: $documentation", order.all { it >= 0 })
        assertEquals("Expected a link per arity, got: $documentation", 3, linkedIds(documentation).distinct().size)
    }

    // A function's arities are its declaration's, whichever of its clauses is asked about

    /** `def f(1, 2)` takes two arguments alone, and is a clause of the function that `f/1` is too. */
    fun testAClauseOfADefaultsFunctionOpensAtTheFunctionsEntry() {
        val documentation = configureArities(
            """
            @doc "Two."
            def f(a, b \\ 1), do: {a, b}
            def f(1, 2), do: :clause

            @doc "Three."
            def f(a, b, c), do: {a, b, c}

            def calls(y, z), do: {f(y), f(y, z)}
            """
        )

        assertEquals("Expected an entry per function, got: $documentation", listOf("arity-2", "arity-3"), entryIds(documentation))
        assertOpensAt("arity-2", "f(1, 2)", "f(y)", "f(y, z)")
    }

    fun testAClauseOfADefaultsFunctionOpensAtTheFunctionsEntryWithTheExpanderOn() =
        withTheExpanderOn(::testAClauseOfADefaultsFunctionOpensAtTheFunctionsEntry)

    /** The override writes no default, and Elixir keeps `f/1`, which the default generated. */
    fun testAnOverridingClauseKeepsTheArityItsDefaultGaveWithTheExpanderOn() = withTheExpanderOn {
        val documentation = configureArities(
            """
            @doc "Two."
            def f(a, b \\ 1), do: {a, b}

            defoverridable f: 1, f: 2

            def f(a, b), do: {:override, a, b}

            @doc "Three."
            def f(a, b, c), do: {a, b, c}

            def calls(y), do: f(y)
            """
        )

        assertOpensAt("arity-2", "f(y)")
        assertTrue("Expected the function's doc, got: $documentation", "Two." in anchoredEntry(documentation, "arity-2"))
    }

    /** Read without expanding, a head with a spliced list takes any number of arguments from one up, as `f/1` takes one. */
    fun testAHeadOfAnyArityIsAnEntryOfItsOwnBesideTheFunctionOfItsLeastArity() {
        val documentation = configureArities(SPLICED)
        val ids = entryIds(documentation)

        assertEquals("Expected two entries, got: $documentation", 2, ids.distinct().size)
        assertEquals("Expected f/1's entry first, got: $documentation", "arity-1", ids.first())
        assertEquals("Expected each header link to its own entry, got: $documentation", ids, linkedIds(documentation).distinct())
        assertTrue("Expected f/1's doc in its entry, got: $documentation", "One." in anchoredEntry(documentation, ids[0]))
        assertTrue("Expected the open head's doc in its entry, got: $documentation", "Open." in anchoredEntry(documentation, ids[1]))
        assertOpensAt(ids[0], "f(1)", "f(a), do")
        assertOpensAt(ids[1], "f(1, 2, 3)", "f(a, unquote_splicing(rest))")
    }

    fun testHeadsOfAnyArityAreEachAnEntryOfItsOwn() {
        val documentation = configureArities(
            "$SPLICED\n\n            more = [1, 2, 3]\n\n            @doc \"More.\"\n            def f(b, unquote_splicing(more)), do: b"
        )
        val ids = entryIds(documentation)

        assertEquals("Expected three entries, got: $documentation", 3, ids.distinct().size)
        for ((head, doc) in listOf("f(a), do" to "One.", "f(a, unquote_splicing(rest))" to "Open.", "f(b, unquote_splicing(more))" to "More.")) {
            assertTrue("Expected $head to open at its own entry, got: $documentation", doc in anchoredEntry(documentation, anchorAt(head)))
        }
    }

    /** Expanded, the head has the arity its list gives it. */
    fun testAHeadWithASplicedListOpensAtItsOwnArityWithTheExpanderOn() = withTheExpanderOn {
        val documentation = configureArities(SPLICED)

        assertEquals("Expected an entry per function, got: $documentation", listOf("arity-1", "arity-3"), entryIds(documentation))
        assertOpensAt("arity-3", "f(1, 2, 3)", "f(a, unquote_splicing(rest))")
        assertOpensAt("arity-1", "f(1)", "f(a), do")
    }

    /** The one head defines `f/2` and `f/3`. */
    fun testAHeadThatDefinesSeveralFunctionsOpensAtOneOfThemWithTheExpanderOn() = withTheExpanderOn {
        val documentation = configureArities(
            """
            def f(a), do: a

            for rest <- [[1], [1, 2]] do
              def f(a, unquote_splicing(rest)), do: a
            end
            """
        )
        val anchor = anchorAt("f(a, unquote_splicing(rest))")

        assertTrue("Expected an arity the head defines, got $anchor of: $documentation", anchor in setOf("arity-2", "arity-3"))
        assertTrue("Expected the anchor ($anchor) on an entry, got: $documentation", anchor in entryIds(documentation))
    }

    /** `def o(a)` replaces the `o/1` that `o/2`'s default generated, so the two heads are two functions. */
    fun testAHeadWithADefaultOpensAtItsFunctionBesideTheOneWrittenAtItsLeastArity() {
        myFixture.configureByText("generated.ex", OV_FULL_GEN)

        assertOpensAt("arity-2", "o(a, b \\\\ 1)")
        assertOpensAt("arity-1", "o(a), do")
    }

    fun testAHeadWithADefaultOpensAtItsFunctionBesideTheOneWrittenAtItsLeastArityWithTheExpanderOn() =
        withTheExpanderOn(::testAHeadWithADefaultOpensAtItsFunctionBesideTheOneWrittenAtItsLeastArity)

    /** A module at two copies: each copy's `g/1` has an anchor of its own. */
    fun testEachCopysEntryOfOneArityHasItsOwnAnchorWithTheExpanderOn() = withTheExpanderOn {
        for (copy in listOf("First", "Second")) {
            myFixture.addFileToProject("$copy.ex", "defmodule Twice do\n  @doc \"$copy.\"\n  def g(a), do: a\nend\n")
        }
        val documentation = quickDocumentationIn("caller.ex", "defmodule Caller do\n  def calls(a), do: Twice.g<caret>(a)\nend\n")
        val ids = entryIds(documentation)

        assertEquals("Expected an entry per copy, got: $documentation", 2, ids.distinct().size)
        assertEquals("Expected each header link to its own entry, got: $documentation", ids, linkedIds(documentation).distinct())
        assertSameElements(ids.map { id -> listOf("First.", "Second.").single { it in anchoredEntry(documentation, id) } }, "First.", "Second.")
    }

    /** The documentation of `f`, at its first mention, in a module whose body is [body]. */
    private fun configureArities(body: String): String {
        myFixture.configureByText("arities.ex", "defmodule Arities do\n${body.trimIndent().prependIndent("  ")}\nend\n")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("def f(") + "def ".length)

        return quickDocumentationAtCaret().orEmpty()
    }

    /** With the caret on the name each of [mentions] starts with, the documentation opens at the entry [id]. */
    private fun assertOpensAt(id: String, vararg mentions: String) =
        assertEquals(mentions.associateWith { id }, mentions.associateWith(::anchorAt))

    /** The anchor the documentation opens at with the caret on the name [mention] starts with. */
    private fun anchorAt(mention: String): String? {
        val offset = myFixture.file.text.indexOf(mention)
        assertTrue("`$mention` not found in the file", offset >= 0)
        myFixture.editor.caretModel.moveToOffset(offset)

        return myFixture.documentationAnchorAtCaret(project)
    }

    /** The anchors of rendered [documentation]'s entries, in order. */
    private fun entryIds(documentation: String): List<String> =
        Regex("""<a id="([^"]+)"""").findAll(documentation).map { it.groupValues[1] }.toList()

    private companion object {
        /** `f/1`, below a head with a spliced list. */
        const val SPLICED = """
            rest = [1, 2]

            @doc "Open."
            def f(a, unquote_splicing(rest)), do: a

            @doc "One."
            def f(a), do: a

            def calls, do: {f(1), f(1, 2, 3)}"""
    }
}
