package org.elixir_lang.documentation

import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.model.psi.atom.NamedAtomTestCase
import org.elixir_lang.model.psi.config.caret

/** Quick Documentation on an atom that names a function. */
class NamedAtomDocumentationTest : NamedAtomTestCase() {
    fun testAPlugsAtomShowsItsFunctionsDocumentation() {
        assertDocuments(DEMO_ROUTER, "plug :<caret>fetch_session", "Fetches the session from the session store")
        assertDocuments(DEMO_ROUTER, "plug :<caret>fetch_current_scope_for_user", "Authenticates the user by looking into the session")
    }

    fun testAUsesOptionShowsItsFunctionsSignature() = assertDocuments(PAGE_CONTROLLER, "use DemoWeb, :<caret>controller", "controller()")

    fun testAnAtomsDocumentationOpensAtTheArityTheMacroCalls() = assertOpensAtTheConnections("plug :<caret>lend")

    fun testAnAtomThatNamesTwoFunctionsOpensTheDocumentationOfTheFirstCalled() =
        assertOpensAtTheConnections("for name <- [:<caret>lend]")

    /** `Laid.Casting.mould/1` is called first, and its body then applies `Laid.Moulds.mould/0`. */
    fun testAnAtomThatNamesAMacroAndAFunctionItsBodyAppliesShowsTheMacrosDocumentation() {
        myFixture.caret(laid(SHELVES) ?: return, "Laid.Casting.defcast(:<caret>mould)")
        enableExpander(myFixture.testRootDisposable)

        val shown = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertTrue(shown, "Casts by a name." in shown)
    }

    private fun assertOpensAtTheConnections(marked: String) {
        myFixture.caret(laid(SHELVES) ?: return, marked)
        enableExpander(myFixture.testRootDisposable)

        val shown = myFixture.quickDocumentationAtCaret(project).orEmpty()
        val opened = myFixture.documentationAnchorAtCaret(project)

        assertNotNull("no anchor: $shown", opened)
        assertTrue("$opened: $shown", "Lends to a connection." in anchoredEntry(shown, opened))
    }

    fun testAPipelinesAtomShowsNothing() = assertDocuments(DEMO_ROUTER, "pipeline :<caret>browser do", null)

    /** Quick Documentation at [marked] in the project's file at [path] shows [text] with the setting on, and nothing with it off. */
    private fun assertDocuments(path: String, marked: String, text: String?) {
        val file = demo(path) ?: return

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(file, marked)
            val shown = myFixture.quickDocumentationAtCaret(project)

            if (setting == "on" && text != null) {
                assertTrue("$marked, $setting: $shown", shown.orEmpty().replace(Regex("<[^>]*>"), "").contains(text))
            } else {
                assertNull("$marked, $setting", shown)
            }
        }
    }
}
