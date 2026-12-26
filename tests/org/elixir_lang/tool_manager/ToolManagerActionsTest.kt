package org.elixir_lang.tool_manager

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.elixir_lang.sdk.choice.FakeToolManager
import java.nio.file.Path

/** What the "Elixir SDK not valid" notice offers its modules, by the project's use of a tool manager and what each module's folder pins. */
class ToolManagerActionsTest : BasePlatformTestCase() {
    private val mise = FakeToolManager()
    private val asdf = FakeToolManager("asdf", "Asdf")

    override fun setUp() {
        super.setUp()
        FakeToolManager.install(testRootDisposable, mise, asdf)
    }

    fun testNothingIsOfferedWithoutAnAnalysisAToolManagerOrTrust() {
        val pins = mapOf("hub" to listOf(pins(mise)))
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

    fun testBeforeAChoiceTheFirstToolManagerToPinAnyNamedModuleIsOffered() {
        val asdfs = pins(asdf)
        val mises = pins(mise)
        val both = undecided("hub" to listOf(asdfs), "web" to listOf(mises, asdfs), named = listOf("hub", "web"))
        assertEquals(mapOf("web" to mises.versions), both.pins)

        val asdfAlone = undecided("hub" to listOf(asdfs), "web" to listOf(mises), named = listOf("hub"))
        assertEquals(mapOf("hub" to asdfs.versions), asdfAlone.pins)
    }

    fun testBeforeAChoiceAPinNotInstalledIsOfferedAndHasNoClause() {
        val actions = undecided("hub" to listOf(pins(mise, installed = false)), named = listOf("hub"))

        assertEquals(setOf("hub"), actions.pins.keys)
        assertEquals(emptyMap<String, PinsClause>(), actions.clauses)
    }

    fun testAModuleThatPinsNoElixirIsOfferedNothing() {
        val erlangAlone = ToolManagerResult.Success(versions(mise.name, erlang = ToolEntry("29.0.6", "/erlang", true)))
        val actions = undecided("hub" to listOf(pins(mise)), "web" to emptyList(), "api" to listOf(erlangAlone), named = listOf("api", "hub", "web"))

        assertEquals(setOf("hub"), actions.pins.keys)
        assertNull(actions.difference)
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

    /** A notice on screen is replaced only by one that says or offers something else. */
    fun testTheSamePinsReadAgainGiveEqualActions() {
        fun read() = undecided("hub" to listOf(pins(mise)), "web" to listOf(pins(mise, installed = false)), named = listOf("hub", "web"))

        assertEquals(read(), read())
    }

    private fun pins(manager: FakeToolManager, elixir: String = "1.20.4", erlang: String = "29.0.6", installed: Boolean = true) =
        manager.success(ToolEntry(elixir, "/elixir/$elixir", installed), ToolEntry(erlang, "/erlang/$erlang", true))

    private fun undecided(vararg pins: Pair<String, List<ToolManagerResult>>, named: List<String>) =
        ToolManagerActions.of(analysis(ToolManagerUse.Undecided, pins.toMap()), named)

    private fun chosen(vararg pins: Pair<String, List<ToolManagerResult>>, named: List<String>) =
        ToolManagerActions.of(analysis(ToolManagerUse.Chosen(mise), pins.toMap()), named)

    /** The analysis of modules answering [pins], each in a folder of its name. */
    private fun analysis(use: ToolManagerUse, pins: Map<String, List<ToolManagerResult>>) = ToolManagerAnalysisResult(
        use = use,
        pins = pins,
        folders = pins.keys.associateWith { Path.of("/project", it) },
        tmIssues = emptyList(),
        tmAssignments = if (use.chosen == null) emptyMap() else pins.mapNotNull { (module, answers) ->
            answers.filterIsInstance<ToolManagerResult.Success>().firstOrNull { it.versions.isConfigurable }?.let { module to it.versions }
        }.toMap(),
        sdkVersionTables = emptyMap(),
        toolManagerErrors = emptyList(),
    )
}
