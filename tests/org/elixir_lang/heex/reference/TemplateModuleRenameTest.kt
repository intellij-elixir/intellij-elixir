package org.elixir_lang.heex.reference

import org.elixir_lang.code_insight.renameConflictsAtCaret

/** Rename of a module, where a `~H` and a template file name it, or a module under it, through the LiveView's aliases. */
class TemplateModuleRenameTest : TemplateModuleTestCase() {
    fun testAnotherAliasHasTheName() {
        val template = "{Three.name()}<Three.show>c</Three.show>"
        val through = "`Four` names One.Four here, through `alias One.Four`"

        assertConflicts(
            page("alias One.Two.Three\nalias One.Four", template) + three(),
            "page_live.ex:4:Three: $through",
            "page_live.ex:4:Three: $through",
            "page_live.ex:4:Three: $through",
            "page_live.html.heex:1:Three: $through",
            "page_live.html.heex:1:Three: $through",
            "page_live.html.heex:1:Three: $through",
        )
        assertConflicts(page("alias One.Two.Three", template) + three())
    }

    fun testAnotherAliasOfTheTemplateHasTheName() {
        val alias = "<% alias One.Two.Three %>"
        val template = "{Three.name()}<Three.show>c</Three.show>"
        val through = "`Four` names One.Four here, through `alias One.Four`"

        assertConflicts(
            page("", "$alias<% alias One.Four %>$template") + three(),
            "page_live.ex:3:Three: $through",
            "page_live.ex:3:Three: $through",
            "page_live.ex:3:Three: $through",
            "page_live.html.heex:1:Three: $through",
            "page_live.html.heex:1:Three: $through",
            "page_live.html.heex:1:Three: $through",
        )
        assertConflicts(page("", "$alias$template") + three())
    }

    fun testAModuleOfItsOwnUnderAPlainAlias() {
        val files = page("alias MyApp.Accounts", CHILD) + accounts() + ("lib/user.ex" to component("MyApp.Accounts.User"))

        assertRename(
            files.at(ACCOUNTS_EX, "MyApp.Acc<caret>ounts do"),
            "MyApp.Members",
            files.changed(ACCOUNTS_EX) { it.replace("MyApp.Accounts do", "MyApp.Members do") }
                .changed(PAGE_EX) {
                    it.replace("Accounts.User", "MyApp.Accounts.User").replace("alias MyApp.Accounts", "alias MyApp.Members")
                }
                .changed(PAGE_HEEX) { it.replace("Accounts.User", "MyApp.Accounts.User") }
        )
    }

    fun testANestedModule() {
        val files = page("alias MyApp.Accounts", CHILD) + accounts(component("User").prependIndent("  ").trimEnd() + "\n")

        assertRename(
            files.at(ACCOUNTS_EX, "MyApp.Acc<caret>ounts do"),
            "MyApp.Members",
            files.mapValues { (_, text) -> text.replace("Accounts", "Members") }
        )
    }

    fun testAFullNameThatStillReachesItsModule() {
        val files = page("", "<MyApp.Accounts.User.show>c</MyApp.Accounts.User.show>") + accounts() +
            ("lib/user.ex" to component("MyApp.Accounts.User"))

        assertRename(
            files.at(ACCOUNTS_EX, "MyApp.Acc<caret>ounts do"),
            "MyApp.Members",
            files.changed(ACCOUNTS_EX) { it.replace("MyApp.Accounts do", "MyApp.Members do") }
        )
    }

    /**
     * Rename of `One.Two.Three` in [files] to `Other.Four` warns of [conflicts] alone and writes each use of it, whatever
     * "Run the expander" is.
     */
    private fun assertConflicts(files: Map<String, String>, vararg conflicts: String) {
        val declared = files.at(THREE_EX, "One.Two.Thr<caret>ee do")
        val found = offAndOn(declared) { myFixture.renameConflictsAtCaret("Other.Four") }

        val expected = conflicts.joinToString("\n")
        assertEquals("$expected\n---\n$expected", found.joinToString("\n---\n") { it.joinToString("\n") })
        assertRename(
            declared,
            "Other.Four",
            files.mapValues { (_, text) -> text.replace("One.Two.Three", "Other.Four").replace("Three", "Four") }
        )
    }

    private companion object {
        const val THREE_EX = "lib/three.ex"
        const val ACCOUNTS_EX = "lib/accounts.ex"
        const val CHILD = "{Accounts.User.show(1)}<Accounts.User.show>c</Accounts.User.show>"

        fun three(): Map<String, String> =
            mapOf(THREE_EX to component("One.Two.Three"), "lib/four.ex" to component("One.Four"))

        /** `MyApp.Accounts`, with [nested] in it. */
        fun accounts(nested: String = "  def all, do: []\n"): Map<String, String> =
            mapOf(ACCOUNTS_EX to "defmodule MyApp.Accounts do\n${nested}end\n")
    }
}
