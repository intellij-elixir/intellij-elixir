package org.elixir_lang.mix

import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.reference.resolver.CompiledScopeTestCase

/**
 * An umbrella on disk, in one IDE module, whose app `checkout` calls into its app `catalog`, which defines
 * `Catalog.Price`.
 */
abstract class UndeclaredSiblingTestCase : CompiledScopeTestCase() {
    /** The umbrella, `checkout`'s `mix.exs` [checkoutMixExs] and `catalog`'s giving [catalogDeps], with [apps] beside them. */
    protected fun umbrella(
        checkoutMixExs: String = mixExs("checkout", "[]"),
        catalogDeps: String = "[]",
        price: String = "apps/catalog/lib/catalog/price.ex",
        apps: Map<String, String> = emptyMap(),
    ) {
        val names = listOf("catalog", "checkout") + apps.keys
        shop(UMBRELLA_MIX_EXS, sources = names.map { "apps/$it/lib" })
        add("apps/catalog/mix.exs", mixExs("catalog", catalogDeps))
        add(price, "defmodule Catalog.Price do\n  def format(cents), do: cents\nend\n")
        add(CHECKOUT_MIX_EXS, checkoutMixExs)
        for ((app, deps) in apps) add("apps/$app/mix.exs", mixExs(app, deps))
        // Each `mix.exs` starts a sync of its project's dependencies, whose write would cancel a highlighting under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    /** `checkout`'s module, with [body]. */
    protected fun checkout(body: String = CALL) = add(CHECKOUT, "defmodule Checkout do\n  ${body.replace("\n", "\n  ")}\nend\n")

    /** `checkout`'s module `Helper`, whose `use` injects [injected]. */
    protected fun helper(injected: String) = add("apps/checkout/lib/helper.ex", using("Helper", injected))

    /** The umbrella, where `use Helper` aliases `Price` to a module `checkout` doesn't reach, and `pricing` defines a `Price`. */
    protected fun injectedPrice() {
        umbrella(apps = mapOf("pricing" to "[]"))
        add(
            "apps/pricing/lib/price.ex",
            "defmodule Price do\n  def format(cents), do: cents\nend\n\ndefmodule Pricing do\n  def format(cents), do: cents\nend\n",
        )
        helper("alias Catalog.Price, as: Price")
    }

    /** What the inspection [inspection] says in [path], each as `<reported text>: <message>`. */
    protected fun messages(inspection: String = QUALIFIER, path: String = CHECKOUT): List<String> {
        myFixture.configureFromTempProjectFile(path)

        return myFixture.doHighlighting().filter { it.inspectionToolId == inspection }.map { "${it.text}: ${it.description}" }
    }

    /** [test] with Run the expander off, then on. */
    protected fun underEachSetting(test: (setting: String) -> Unit) = eachExpanderSetting(myFixture.testRootDisposable, test)

    protected companion object {
        const val CHECKOUT = "apps/checkout/lib/checkout.ex"
        const val CHECKOUT_MIX_EXS = "apps/checkout/mix.exs"
        const val CALL = "def total(cents), do: Catalog.Price.format(cents)"
        const val QUALIFIER = "UnresolvableModuleQualifier"
        const val REFERENCES = "ElixirReferences"
        const val REASON = "'catalog' isn't a dependency of 'checkout'"

        /** A `mix.exs` of `checkout` whose `deps:` can't be read. */
        val UNREAD_DEPS = mixExsWith("checkout", "deps: @deps").replace("use Mix.Project\n", "use Mix.Project\n  @deps []\n")

        /** What "Unresolvable module qualifier" says of [qualifier] where `checkout` doesn't declare `catalog`. */
        fun unavailable(qualifier: String) = "$qualifier: Module '$qualifier' is unavailable because $REASON"

        /** What it says of [qualifier] where nothing says why its module isn't there. */
        fun undefined(qualifier: String) = "$qualifier: Module '$qualifier' is not defined or aliased in this scope"

        /** The `mix.exs` of [app], whose `deps/0` returns [deps]. */
        fun mixExs(app: String, deps: String) = mixExsWith(app, "deps: deps()", "\n  defp deps do\n    $deps\n  end\n")

        /** The `mix.exs` of [app], whose `project/0` also gives [keywords], and which also holds [functions]. */
        fun mixExsWith(app: String, keywords: String, functions: String = "") =
            "defmodule ${app.replaceFirstChar(Char::uppercase)}.MixProject do\n  use Mix.Project\n\n" +
                "  def project do\n    [app: :$app, version: \"0.1.0\"${if (keywords.isEmpty()) "" else ", $keywords"}]\n  end\n${functions}end\n"
    }
}
