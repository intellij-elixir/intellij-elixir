package org.elixir_lang.local_quick_fix

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.expander.edit
import org.elixir_lang.inspection.References
import org.elixir_lang.mix.UndeclaredSiblingTestCase
import org.elixir_lang.model.psi.config.caret

/** The fix that adds the umbrella app a call reaches into to the `deps` of the caller's app. */
class AddUmbrellaDependencyTest : UndeclaredSiblingTestCase() {
    fun testAnEmptyListOnOneLine() = assertAdds("[]", "[{:catalog, in_umbrella: true}]")

    fun testAnEmptyListOverSeveralLines() = assertAdds(
        """
        [
              # {:dep_from_hexpm, "~> 0.3.0"},
              # {:sibling_app_in_umbrella, in_umbrella: true}
            ]
        """,
        """
        [
              # {:dep_from_hexpm, "~> 0.3.0"},
              # {:sibling_app_in_umbrella, in_umbrella: true}
              {:catalog, in_umbrella: true}
            ]
        """,
    )

    fun testAListEndingOnItsLastElementsLine() =
        assertAdds("[{:jason, \"~> 1.4\"}]", "[{:jason, \"~> 1.4\"}, {:catalog, in_umbrella: true}]")

    fun testAListEndingOnALaterLine() = assertAdds(
        """
        [
              {:jason, "~> 1.4"},
              {:credo, "~> 1.7",
               only: :dev}
            ]
        """,
        """
        [
              {:jason, "~> 1.4"},
              {:credo, "~> 1.7",
               only: :dev},
              {:catalog, in_umbrella: true}
            ]
        """,
    )

    fun testAListWithATrailingComma() = assertAdds(
        """
        [
              {:jason, "~> 1.4"},
            ]
        """,
        """
        [
              {:jason, "~> 1.4"},
              {:catalog, in_umbrella: true}
            ]
        """,
    )

    fun testAOneLineListWithATrailingComma() =
        assertAdds("[{:jason, \"~> 1.4\"},]", "[{:jason, \"~> 1.4\"}, {:catalog, in_umbrella: true}]")

    fun testAnEndOfLineCommentStays() = assertAdds(
        """
        [
              {:jason, "~> 1.4"} # for the API
            ]
        """,
        """
        [
              {:jason, "~> 1.4"}, # for the API
              {:catalog, in_umbrella: true}
            ]
        """,
    )

    fun testALiteralDepsKeyword() {
        umbrella(mixExsWith("checkout", "deps: [{:jason, \"~> 1.4\"}]"))

        assertFixWrites(mixExsWith("checkout", "deps: [{:jason, \"~> 1.4\"}, {:catalog, in_umbrella: true}]"))
    }

    fun testNoFixWhereTheSiblingReachesTheAsker() {
        umbrella(catalogDeps = "[{:checkout, in_umbrella: true}]")

        assertOnlyTheReason()
    }

    fun testNoFixWhereTheDepsAreTwoListsJoined() {
        umbrella(mixExs("checkout", "[{:jason, \"~> 1.4\"}] ++ [{:plug, \"~> 1.0\"}]"))

        assertOnlyTheReason()
    }

    fun testNoFixWhereTheDepsHaveATail() {
        umbrella(mixExs("checkout", "[{:jason, \"~> 1.4\"} | [{:plug, \"~> 1.0\"}]]"))

        assertOnlyTheReason()
    }

    fun testNoFixWhereDepsHasTwoClauses() {
        umbrella(
            mixExsWith(
                "checkout",
                "deps: deps(Mix.env())",
                "\n  defp deps(:dev), do: [{:credo, \"~> 1.7\"}]\n  defp deps(_), do: [{:jason, \"~> 1.4\"}]\n",
            )
        )

        assertOnlyTheReason()
    }

    fun testNoFixWhereDepsAreForTestsOnly() {
        umbrella(mixExsWith("checkout", "deps: deps(Mix.env())", "\n  defp deps(:test), do: [{:mox, \"~> 1.0\"}]\n"))

        assertOnlyTheReason()
    }

    fun testNoFixWithoutDeps() {
        umbrella(mixExsWith("checkout", ""))

        assertOnlyTheReason()
    }

    fun testTheSecondFixChangesNothing() {
        umbrella()
        val fix = fix()
        myFixture.launchAction(fix)
        val once = mixExsText()
        myFixture.launchAction(fix)

        assertEquals(mixExs("checkout", "[{:catalog, in_umbrella: true}]"), once)
        assertEquals(once, mixExsText())
    }

    fun testAFixOfferedBeforeTheSiblingReachesTheAskerChangesNothing() =
        assertChangesNothingOnce(mixExs("catalog", "[{:checkout, in_umbrella: true}]"))

    fun testAFixOfferedBeforeTheSiblingsDepsAreUnreadChangesNothing() = assertChangesNothingOnce(mixExs("catalog", "Deps.all()"))

    fun testThePreviewShowsMixExs() {
        umbrella()

        assertEquals(mixExs("checkout", "[{:catalog, in_umbrella: true}]"), myFixture.getIntentionPreviewText(fix()))
        assertEquals("the preview writes nothing", mixExs("checkout", "[]"), mixExsText())
    }

    fun testUndoRestoresMixExs() {
        umbrella()
        myFixture.launchAction(fix())
        assertEquals(mixExs("checkout", "[{:catalog, in_umbrella: true}]"), mixExsText())

        // The platform asks before it undoes a command that changed another file than the editor's.
        TestDialogManager.setTestDialog(TestDialog.OK, myFixture.testRootDisposable)
        myFixture.openFileInEditor(mixExsFile())
        myFixture.performEditorAction(IdeActions.ACTION_UNDO)

        assertEquals(mixExs("checkout", "[]"), mixExsText())
    }

    fun testBothInspectionsOfferOneFix() {
        myFixture.enableInspections(References::class.java)
        umbrella()

        underEachSetting { setting -> assertEquals(setting, 1, fixes().size) }
    }

    fun testAFixIsOfferedAfterAUse() {
        disableExpander(myFixture.testRootDisposable)
        umbrella()
        helper("def helped, do: 1")

        assertEquals(1, fixes("use Helper\n\n$CALL").size)
    }

    fun testNoFixThroughAnAliasAUseInjects() {
        disableExpander(myFixture.testRootDisposable)
        injectedPrice()

        assertEmpty(fixes("use Helper\n\ndef total(cents), do: Price.format(cents)", app = "pricing"))
    }

    private fun assertAdds(before: String, after: String) {
        umbrella(mixExs("checkout", before.trimIndent()))

        assertFixWrites(mixExs("checkout", after.trimIndent()))
    }

    /** The fix leaves `checkout`'s `mix.exs` as [expected]. */
    private fun assertFixWrites(expected: String) {
        val before = mixExsText()

        underEachSetting { setting ->
            edit(project, checkNotNull(myFixture.psiManager.findFile(mixExsFile())), before)
            myFixture.launchAction(fix())

            assertEquals(setting, expected, mixExsText())
        }
    }

    /** The fix, offered and then run once `catalog`'s `mix.exs` is [catalogMixExs], leaves `checkout`'s as it was. */
    private fun assertChangesNothingOnce(catalogMixExs: String) {
        umbrella()
        val before = mixExsText()

        underEachSetting { setting ->
            edit(project, catalogMixExsPsi(), mixExs("catalog", "[]"))
            val fix = fix()
            edit(project, catalogMixExsPsi(), catalogMixExs)
            myFixture.launchAction(fix)

            assertEquals(setting, before, mixExsText())
        }
    }

    /** The inspection says why, and offers no fix. */
    private fun assertOnlyTheReason() {
        checkout()

        underEachSetting { setting ->
            assertEquals(setting, listOf(unavailable("Catalog.Price")), messages())
            assertEquals(setting, emptyList<String>(), fixes().map(IntentionAction::getText))
        }
    }

    private fun fix(): IntentionAction = fixes().single()

    /** The fixes offered at the module's name in `checkout`'s call, `checkout`'s module holding [body], for the app [app]. */
    private fun fixes(body: String = CALL, app: String = "catalog"): List<IntentionAction> {
        checkout(body)
        myFixture.caret(CHECKOUT, "<caret>Price.format(cents)")

        return myFixture.filterAvailableIntentions("Add '{:$app, in_umbrella: true}' to the deps of 'checkout'")
    }

    private fun catalogMixExsPsi() =
        checkNotNull(myFixture.psiManager.findFile(checkNotNull(myFixture.findFileInTempDir("apps/catalog/mix.exs"))))

    private fun mixExsFile(): VirtualFile = checkNotNull(myFixture.findFileInTempDir(CHECKOUT_MIX_EXS))

    private fun mixExsText(): String = checkNotNull(FileDocumentManager.getInstance().getDocument(mixExsFile())).text
}
