package org.elixir_lang.tool_manager

import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.sdk.choice.FakeToolManager
import java.nio.file.Path

/** What the "Elixir SDK not valid" notice offers its modules, by the project's use of a tool manager and what each module's folder pins. */
class ToolManagerActionsTest : LightTestCase() {
    private val mise = FakeToolManager()
    private val asdf = FakeToolManager("asdf", "Asdf")

    override fun setUp() {
        super.setUp()
        FakeToolManager.install(testRootDisposable, mise, asdf)
    }

    fun testNothingIsOfferedWithoutAnAnalysisAToolManagerOrTrust() {
        val pins = mapOf("hub" to listOf(pins(mise), refusal("/project/hub/mise.toml")))
        val analyses = listOf(null, analysis(ToolManagerUse.None, pins), analysis(ToolManagerUse.Untrusted, pins))

        for (analysis in analyses) assertEquals(ToolManagerActions.NONE, ToolManagerActions.of(analysis, listOf("hub")))
    }

    fun testBeforeAChoiceTheNamedModulesPinsAreOffered() {
        val pins = pins(mise)
        val actions = undecided("hub" to listOf(pins), "web" to listOf(pins(mise, elixir = "1.19.5")), named = listOf("hub"))

        assertEquals(mapOf("hub" to pins.versions), actions.pins)
        assertNull("one module differs from none", actions.difference)
        assertEquals(emptyMap<String, PinsClause>(), actions.clauses)
    }

    fun testBeforeAChoicePinsThatDifferAreToldByModule() {
        val actions = undecided(
            "hub" to listOf(pins(mise)),
            "web" to listOf(pins(mise, elixir = "1.19.5", erlang = "28.3")),
            named = listOf("hub", "web"),
        )

        assertEquals("mise specifies different versions for them: hub Elixir 1.20.4, Erlang 29.0.6; web Elixir 1.19.5, Erlang 28.3.", actions.difference)
    }

    /** What modules "m01" and on differ in, [versions] giving how many pin each Elixir, in the modules' order. */
    private fun differenceOf(vararg versions: Pair<String, Int>): String? {
        val elixirs = versions.flatMap { (elixir, count) -> List(count) { elixir } }
        val pins = elixirs.mapIndexed { index, elixir -> "m%02d".format(index + 1) to listOf(pins(mise, elixir = elixir)) }
        return undecided(*pins.toTypedArray(), named = pins.map { it.first }).difference
    }

    fun testFiveModulesPinsThatDifferAreToldByModule() = assertEquals(
        "mise specifies different versions for them: m01 Elixir 1.20.4, Erlang 29.0.6; m02 Elixir 1.20.4, Erlang 29.0.6; " +
            "m03 Elixir 1.20.4, Erlang 29.0.6; m04 Elixir 1.20.4, Erlang 29.0.6; m05 Elixir 1.19.5, Erlang 29.0.6.",
        differenceOf("1.20.4" to 4, "1.19.5" to 1),
    )

    fun testOfManyModulesOnlyThoseThatPinOtherVersionsThanMostAreNamed() = assertEquals(
        "mise specifies Elixir 1.20.4, Erlang 29.0.6 for them, but Elixir 1.19.5, Erlang 29.0.6 for m01.",
        differenceOf("1.19.5" to 1, "1.20.4" to 61),
    )

    fun testOtherVersionsOfManyModulesFollowThePinnedByMostFirst() = assertEquals(
        "mise specifies Elixir 1.20.4, Erlang 29.0.6 for them, but Elixir 1.18.4, Erlang 29.0.6 for m03, m04, m05, m06, m07 and 2 more; " +
            "Elixir 1.19.5, Erlang 29.0.6 for m01; Elixir 1.17.3, Erlang 29.0.6 for m02.",
        differenceOf("1.19.5" to 1, "1.17.3" to 1, "1.18.4" to 7, "1.20.4" to 8),
    )

    fun testBeforeAChoiceTheFirstToolManagerToPinAnyNamedModuleIsOffered() {
        val asdfs = pins(asdf)
        val mises = pins(mise)
        val both = undecided("hub" to listOf(asdfs), "web" to listOf(mises, asdfs), named = listOf("hub", "web"))
        assertEquals(mapOf("web" to mises.versions), both.pins)

        val asdfAlone = undecided("hub" to listOf(asdfs), "web" to listOf(mises), named = listOf("hub"))
        assertEquals(mapOf("hub" to asdfs.versions), asdfAlone.pins)
    }

    /** A link gives web, split from its umbrella hub, hub's SDK only where its tool manager pins both. */
    fun testASplitAppTakesItsRootsPinsOfTheToolManagerThatPinsBoth() {
        val hubs = pins(mise)
        fun rootPins(webs: ToolManagerResult) =
            undecided("hub" to listOf(hubs), "web" to listOf(webs), named = listOf("hub", "web"), roots = mapOf("web" to "hub")).rootPins

        assertEquals(mapOf("web" to hubs.versions), rootPins(pins(mise, elixir = "1.19.5")))
        assertEquals("pinned by another", emptyMap<String, ToolManagerVersions>(), rootPins(pins(asdf)))
    }

    fun testBeforeAChoiceAPinNotInstalledIsOfferedAndHasNoClause() {
        val actions = undecided("hub" to listOf(pins(mise, installed = false)), named = listOf("hub"))

        assertEquals(setOf("hub"), actions.pins.keys)
        assertEquals(emptyMap<String, PinsClause>(), actions.clauses)
    }

    fun testAModuleThatPinsNoElixirIsOfferedNothing() {
        val erlangAlone = ToolManagerResult.Success(versions(mise.name, erlang = ToolEntry("29.0.6", "/erlang", true)))
        val pins = arrayOf("hub" to listOf(pins(mise)), "web" to emptyList<ToolManagerResult>(), "api" to listOf(erlangAlone))
        val named = listOf("api", "hub", "web")

        for (actions in listOf(undecided(*pins, named = named), chosen(*pins, named = named))) {
            assertEquals(setOf("hub"), actions.pins.keys)
            assertNull(actions.difference)
        }
    }

    fun testOnceChosenEachStateGivesItsOwnModulesLinksAndClause() {
        val installed = pins(mise)
        val actions = chosen(
            "hub" to listOf(installed),
            "web" to listOf(pins(mise, installed = false)),
            "api" to emptyList(),
            named = listOf("api", "hub", "web"),
        )

        assertEquals(mapOf("hub" to installed.versions), actions.pins)
        assertEquals(
            mapOf("web" to "mise specifies Elixir 1.20.4, which isn't installed. Run `${mise.executable} install` in web."),
            actions.clauses.mapValues { it.value.text },
        )
        assertNull("differing pins are no matter once chosen", actions.difference)
    }

    fun testOnceChosenAMissingErlangTakesTheSameForm() {
        val pins = mise.success(ToolEntry("1.20.4", "/elixir", true), ToolEntry("29.0.6", "/erlang", false))
        val actions = chosen("hub" to listOf(pins), named = listOf("hub"))

        assertEquals(
            listOf("mise specifies Erlang 29.0.6, which isn't installed. Run `${mise.executable} install` in hub."),
            actions.clauses.values.map { it.text },
        )
        assertEquals(emptyMap<String, ToolManagerVersions>(), actions.pins)
    }

    /** A colon joins the reason a module has no Elixir SDK to that sentence; after any other, it is a sentence of its own. */
    fun testANotInstalledClauseFollowsTheConditionsSentence() {
        val clause = PinsClause("mise specifies Elixir 1.20.4, which isn't installed.", explains = true)

        assertEquals("hub has no Elixir SDK: mise specifies Elixir 1.20.4, which isn't installed.", clause.after("hub has no Elixir SDK."))
        assertEquals(
            "hub's Elixir SDK 'A' doesn't exist. mise specifies Elixir 1.20.4, which isn't installed.",
            clause.after("hub's Elixir SDK 'A' doesn't exist."),
        )
    }

    fun testARefusedConfigIsToldForItsModuleBesideTheOtherStates() {
        val installed = pins(mise)
        val hub = refusal("/project/hub/mise.toml")
        val pins = arrayOf("api" to listOf(installed), "hub" to listOf(hub), "web" to listOf(pins(mise, installed = false)))
        val refused = listOf(RefusedConfig(mise.name, hub.untrustedConfig!!, Path.of("/project/hub")))
        val clause = "mise won't use hub/mise.toml until you trust its folder, so the plugin can't tell which versions it needs."

        val before = undecided(*pins, named = listOf("api", "hub", "web"))
        assertEquals(setOf("api", "web"), before.pins.keys)
        assertEquals(mapOf("hub" to clause), before.clauses.mapValues { it.value.text })
        assertEquals(refused, before.refused)

        val after = chosen(*pins, named = listOf("api", "hub", "web"))
        assertEquals(mapOf("api" to installed.versions), after.pins)
        assertEquals(
            mapOf("web" to "mise specifies Elixir 1.20.4, which isn't installed. Run `${mise.executable} install` in web.", "hub" to clause),
            after.clauses.mapValues { it.value.text },
        )
        assertEquals(refused, after.refused)
        assertEquals("hub has no Elixir SDK. $clause", after.clauses.getValue("hub").after("hub has no Elixir SDK."))
    }

    fun testAConfigRefusedForSeveralModulesIsRefusedOnce() {
        val shared = listOf(refusal("/project/mise.toml"))
        val actions = undecided("hub" to shared, "web" to shared, named = listOf("hub", "web"))

        assertEquals(listOf(Path.of("/project/hub")), actions.refused.map { it.folder })
        assertEquals(
            List(2) { "mise won't use project/mise.toml until you trust its folder, so the plugin can't tell which versions it needs." },
            actions.clauses.values.map { it.text },
        )
        assertEquals(
            "hub and web have no Elixir SDK. mise won't use project/mise.toml until you trust its folder, " +
                "so the plugin can't tell which versions they need.",
            actions.clauses.getValue("hub").after("hub and web have no Elixir SDK.", modules = 2),
        )
    }

    fun testAnUnreadableConfigAloneIsTold() {
        val hub = mise.unreadableConfig(Path.of("/project/hub/mise.toml"))
        val pins = "hub" to listOf(hub)
        val clause = "mise can't read hub/mise.toml (line 2: invalid basic string, expected `\"`), so the plugin can't tell which versions"

        for (actions in listOf(undecided(pins, named = listOf("hub")), chosen(pins, named = listOf("hub")))) {
            assertEquals(mapOf("hub" to UnreadConfig(mise.name, hub.unreadableConfig!!, Path.of("/project/hub"))), actions.unreadable)
            assertEquals(mapOf("hub" to PinsClause("$clause it needs.", explains = false, ofSeveral = "$clause they need.")), actions.clauses)
        }
    }

    fun testAnUnreadableConfigsClauseWithNoLineHoldsTheReasonAlone() {
        val hub = mise.unreadableConfig(Path.of("/project/hub/.tool-versions"), line = null, reason = "invalid tool version")

        assertEquals(
            listOf("mise can't read hub/.tool-versions (invalid tool version), so the plugin can't tell which versions it needs."),
            chosen("hub" to listOf(hub), named = listOf("hub")).clauses.values.map { it.text },
        )
    }

    /** A link gives web, split from its umbrella hub, hub's SDK, whatever another tool manager can't read. */
    fun testASplitAppsUnreadableConfigIsToldBesideItsRootsPins() {
        val hubs = pins(asdf)
        val web = mise.unreadableConfig(Path.of("/project/web/mise.toml"))
        val actions = undecided("hub" to listOf(hubs), "web" to listOf(web, pins(asdf)), named = listOf("hub", "web"), roots = mapOf("web" to "hub"))

        assertEquals(mapOf("web" to hubs.versions), actions.rootPins)
        assertEquals(setOf("web"), actions.unreadable.keys)
        assertEquals(setOf("web"), actions.clauses.keys)
    }

    /** Such as a WSL folder's, with a character Windows allows in no name. */
    fun testARefusedConfigThisMachineHasNoPathForIsToldByItsOwn() {
        val path = "/srv/hub\u0000/mise.toml"

        assertEquals(
            "mise won't use $path until you trust its folder, so the plugin can't tell which versions it needs.",
            RefusedConfig(mise.name, UntrustedConfig(path, null), Path.of("/project/hub")).clause.text,
        )
    }

    /** No answer, or an error with nothing to trust. */
    fun testAnAnalysisWithNothingToOfferIsAsNone() {
        for (answers in listOf(emptyList(), listOf(ToolManagerResult.Error(mise.name, "Broken.")))) {
            assertEquals(ToolManagerActions.NONE, undecided("hub" to answers, named = listOf("hub")))
            assertEquals(ToolManagerActions.NONE, chosen("hub" to answers, named = listOf("hub")))
        }
    }

    fun testARefusedConfigAloneGivesEqualActionsBeforeAChoiceAndAfterIt() {
        val pins = "hub" to listOf(refusal("/project/hub/mise.toml"))

        assertEquals(undecided(pins, named = listOf("hub")), chosen(pins, named = listOf("hub")))
    }

    /** A notice on screen is replaced only by one that says or offers something else. */
    fun testTheSamePinsReadAgainGiveEqualActions() {
        fun read() = undecided("hub" to listOf(pins(mise)), "web" to listOf(pins(mise, installed = false)), named = listOf("hub", "web"))

        assertEquals(read(), read())
    }

    private fun pins(manager: FakeToolManager, elixir: String = "1.20.4", erlang: String = "29.0.6", installed: Boolean = true) =
        manager.success(ToolEntry(elixir, "/elixir/$elixir", installed), ToolEntry(erlang, "/erlang/$erlang", true))

    private fun refusal(config: String) = mise.untrustedConfig(Path.of(config))

    private fun undecided(
        vararg pins: Pair<String, List<ToolManagerResult>>,
        named: List<String>,
        roots: Map<String, String> = emptyMap(),
    ) = ToolManagerActions.of(analysis(ToolManagerUse.Undecided, pins.toMap()), named, roots)

    private fun chosen(vararg pins: Pair<String, List<ToolManagerResult>>, named: List<String>) =
        ToolManagerActions.of(analysis(ToolManagerUse.Chosen(mise), pins.toMap()), named)

    /** The analysis of modules answering [pins], each in a folder of its name. */
    private fun analysis(use: ToolManagerUse, pins: Map<String, List<ToolManagerResult>>) = ToolManagerAnalysisResult(
        use = use,
        pins = pins,
        folders = pins.keys.associateWith { Path.of("/project", it) },
        drift = emptyMap(),
    )
}
