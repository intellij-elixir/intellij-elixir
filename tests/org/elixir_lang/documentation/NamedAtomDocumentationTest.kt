package org.elixir_lang.documentation

import com.intellij.openapi.vfs.VirtualFile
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

    fun testAHooksAtomShowsTheDocumentationOfOnMount() =
        assertDocuments(DEMO_ROUTER, "{DemoWeb.UserAuth, :<caret>mount_current_scope}", "Handles mounting and authenticating the current_scope")

    fun testAHooksAtomShowsTheDocumentationOfWhatItsModuleDelegatesTo() {
        assertDocuments(laid(HOOKS), "{Laid.DelegatingHooks, :<caret>default}", "on_mount(stage, params, session, socket)")
        assertDocuments(laid(HOOKS), "{Laid.RenamingHooks, :<caret>default}", "Enters a stage.")
        assertDocuments(laid(HOOKS), "{Laid.LostHooks, :<caret>default}", "Goes nowhere.")
        assertDocuments(laid(HOOKS), "{Laid.RefusingHooks, :<caret>default}", "Takes a role.")
    }

    /** `Laid.ShortHooks` has an `on_mount/3`. */
    fun testAHooksAtomShowsNothingWhereItsModuleHasOnMountAtAnotherArity() =
        assertDocuments(laid(HOOKS), "{Laid.ShortHooks, :<caret>default}", null)

    fun testAHooksAtomShowsNothingWhereOnMountIsPrivate() =
        assertDocuments(laid(HOOKS), "{Laid.PrivateHooks, :<caret>default}", null)

    fun testAHooksAtomShowsNothingWhereOnMountIsOnlyACallback() =
        assertDocuments(laid(HOOKS), "{Laid.PromisedHooks, :<caret>default}", null)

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
    private fun assertDocuments(path: String, marked: String, text: String?) = assertDocuments(demo(path), marked, text)

    /** Quick Documentation at [marked] in [file] shows [text] with the setting on, and nothing with it off. */
    private fun assertDocuments(file: VirtualFile?, marked: String, text: String?) {
        if (file == null) return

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
