package org.elixir_lang.facet

import com.intellij.openapi.roots.ModuleRootManager
import org.elixir_lang.annotator.highlightedErrors
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.model.psi.config.withSigilInjection
import org.elixir_lang.parser.BEFORE_STEP
import org.elixir_lang.parser.STEP
import org.elixir_lang.parser.template
import org.elixir_lang.parser.templateSigil
import org.elixir_lang.sdk.PushedVersions
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.waitUntil

/** The Elixir in a template, and in a template sigil, is parsed at the level of its module's Elixir SDK. */
@Suppress("UnstableApiUsage")
class TemplateModuleLanguageLevelTest : SmallIdeFacetTestCase() {
    fun testTemplatesOfAModuleOnElixir1_11ShowTheStepError() {
        val root = ModuleRootManager.getInstance(module).contentRoots.single()
        val kept = PushedVersions.KEY.getPersistentValue(root)

        try {
            myFixture.withSigilInjection {
                val sdk =
                    models.register("Template Module Language Level Test", home = SdkFixtures.elixirHome("1.11.4"))
                FacetModelFixtures.assign(module, sdk)
                waitUntil("precondition: the facet's SDK's versions are pushed onto the module's root") {
                    ElixirLanguageLevel.decode(PushedVersions.KEY.getPersistentValue(root)) == BEFORE_STEP
                }
                settle()

                assertFalse(
                    "precondition: $STEP is an error in an .ex file of the module",
                    errors("control.ex", STEP).isEmpty()
                )

                assertFalse("no error in the module's .eex file", errors("template.eex", template(STEP)).isEmpty())
                assertFalse(
                    "no error in a ~H sigil of the module's .ex file",
                    errors("sigil.ex", templateSigil("H", STEP)).isEmpty()
                )
            }
        } finally {
            PushedVersions.KEY.setPersistentValue(root, kept)
        }
    }

    private fun errors(name: String, source: String): List<Pair<String, String?>> {
        // Not `configureByText`, which reports each facet of the module as changed, so a scan starts during highlighting.
        myFixture.openFileInEditor(myFixture.addFileToProject(name, source).virtualFile)

        return myFixture.highlightedErrors()
    }
}
