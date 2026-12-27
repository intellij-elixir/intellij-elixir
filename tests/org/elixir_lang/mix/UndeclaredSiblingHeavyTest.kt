package org.elixir_lang.mix

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.inspection.References
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret

/** [UndeclaredSiblingTest]'s umbrella imported as an IDE module for each app, `checkout`'s without `catalog`'s. */
class UndeclaredSiblingHeavyTest : UndeclaredSiblingTestCase() {
    private lateinit var sdk: Sdk

    override fun setUpSdk(sdk: Sdk) {
        super.setUpSdk(sdk)
        this.sdk = sdk
        myFixture.enableInspections(References::class.java)
    }

    fun testACallSaysWhy() {
        umbrella(CHECKOUT to "defmodule Checkout do\n  $CALL\nend\n")

        underEachSetting { setting ->
            assertEquals(setting, listOf(unavailable("Catalog.Price")), messages())
        }
    }

    fun testATestFileSaysWhy() {
        umbrella(TEST to "defmodule CheckoutTest do\n  $CALL\nend\n")

        underEachSetting { setting ->
            assertEquals(setting, listOf(unavailable("Catalog.Price")), messages(path = TEST))
        }
    }

    /** With no view file to compile it, the walk reads the template's own aliases. */
    fun testATemplateSaysWhy() {
        disableExpander(myFixture.testRootDisposable)
        umbrella(TEMPLATE to "<p><%= Catalog.Price.format(1) %></p>\n")

        assertEquals(listOf(unavailable("Catalog.Price")), messages(path = TEMPLATE))
    }

    fun testAnUnreadDepsKeepsTodaysMessage() {
        umbrella(CHECKOUT to "defmodule Checkout do\n  $CALL\nend\n", checkoutMixExs = UNREAD_DEPS)

        underEachSetting { setting ->
            assertEquals(setting, listOf(undefined("Catalog.Price")), messages())
        }
    }

    fun testDepsWrittenAsAKeywordListKeepTodaysMessage() = assertTodaysMessageAndNoFix("[jason: \"~> 1.4\"]")

    fun testDepsEndingInKeywordsOverSeveralLinesKeepTodaysMessage() =
        assertTodaysMessageAndNoFix("[\n      {:plug, \"~> 1.0\"},\n      jason: \"~> 1.4\"\n    ]")

    /** Mix reads the config before it loads the app's deps, so declaring the app wouldn't help. */
    fun testAConfigFileKeepsTodaysMessage() {
        umbrella(CONFIG to "import Config\n\nconfig :checkout, price: Catalog.Price.format(1)\n")

        underEachSetting { setting ->
            assertEquals(setting, "Catalog.Price: Does not resolve to anything", messageAtTheAlias(CONFIG))
        }
    }

    /** Mix reads the `mix.exs` to learn the app's deps. The walk isn't certain of a name after its `use Mix.Project`. */
    fun testAMixExsKeepsTodaysMessage() {
        enableExpander(myFixture.testRootDisposable)
        umbrella(CHECKOUT_MIX_EXS to mixExsWith("checkout", "deps: []", "\n  def price, do: Catalog.Price.format(1)\n"))

        assertEquals("Catalog.Price: Does not resolve to anything", messageAtTheAlias(CHECKOUT_MIX_EXS))
    }

    fun testTheCallResolvesOnceTheFixIsSavedAndSynced() {
        umbrella(CHECKOUT to "defmodule Checkout do\n  $CALL\nend\n")
        myFixture.caret(CHECKOUT, "Catalog.<caret>Price.format(cents)")

        myFixture.launchAction(myFixture.findSingleIntention("Add '{:catalog, in_umbrella: true}' to the deps of 'checkout'"))
        FileDocumentManager.getInstance().saveAllDocuments()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        underEachSetting { setting ->
            assertEquals(setting, emptyList<String>(), messages())
            assertEquals(setting, "$PRICE:2", destinations(CHECKOUT, "Catalog.Price.for<caret>mat(cents)"))
        }
    }

    /** With [deps] as `checkout`'s, which a tuple can't be added to, its call is reported as today, with no fix. */
    private fun assertTodaysMessageAndNoFix(deps: String) {
        umbrella(CHECKOUT to "defmodule Checkout do\n  $CALL\nend\n", checkoutMixExs = mixExs("checkout", deps))

        underEachSetting { setting ->
            assertEquals(setting, listOf(undefined("Catalog.Price")), messages())
            myFixture.caret(CHECKOUT, "Catalog.<caret>Price.format(cents)")
            assertEquals(setting, emptyList<String>(), myFixture.filterAvailableIntentions("Add '{").map(IntentionAction::getText))
        }
    }

    /** The umbrella, `checkout`'s `mix.exs` [checkoutMixExs] and its app holding [file], a path and its text. */
    private fun umbrella(file: Pair<String, String>, checkoutMixExs: String = mixExs("checkout", "[]")) {
        add("mix.exs", UMBRELLA_MIX_EXS)
        add("apps/catalog/mix.exs", mixExs("catalog", "[]"))
        add(PRICE, "defmodule Catalog.Price do\n  def format(cents), do: cents\nend\n")
        val checkout = mapOf(
            CHECKOUT_MIX_EXS to checkoutMixExs,
            "apps/checkout/lib/checkout/cart.ex" to "defmodule Checkout.Cart do\nend\n",
        )
        for ((path, text) in checkout + file) add(path, text)

        ModuleRootModificationUtil.updateModel(module) { model -> model.contentEntries.forEach(model::removeContentEntry) }
        contentRoot(module, "checkout")
        contentRoot(PsiTestUtil.addModule(project, ModuleTypeManager.getInstance().findByID(ELIXIR_MODULE_TYPE_ID), "catalog", folder("catalog")), "catalog")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    /** [app]'s folder as [module]'s content, its `lib` Sources and its `test`, where it has one, Test Sources. */
    private fun contentRoot(module: Module, app: String) {
        val folder = folder(app)
        ModuleRootModificationUtil.updateModel(module) { model ->
            model.sdk = sdk
            val entry = model.contentEntries.singleOrNull() ?: model.addContentEntry(folder)
            entry.addSourceFolder("${folder.url}/lib", false)
            if (folder.findChild("test") != null) entry.addSourceFolder("${folder.url}/test", true)
        }
    }

    private fun folder(app: String) = checkNotNull(myFixture.findFileInTempDir("apps/$app"))

    /** What "Elixir references" says of the call's qualifier in [path]. */
    private fun messageAtTheAlias(path: String): String =
        messages(REFERENCES, path).single { it.startsWith("Catalog.Price: ") }

    private companion object {
        const val PRICE = "apps/catalog/lib/catalog/price.ex"
        const val TEST = "apps/checkout/test/checkout_test.exs"
        const val TEMPLATE = "apps/checkout/lib/checkout/page.eex"
        const val CONFIG = "apps/checkout/config/config.exs"
    }
}
