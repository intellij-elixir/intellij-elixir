package org.elixir_lang.mix

import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.injection.buildInjectedFragments
import org.elixir_lang.inspection.References
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.withSigilInjection

/** What the inspections say of a module an umbrella's app defines, where the caller's app doesn't depend on that app. */
class UndeclaredSiblingTest : UndeclaredSiblingTestCase() {
    fun testACallIntoAnUndeclaredSiblingSaysWhy() {
        myFixture.enableInspections(References::class.java)
        umbrella()
        checkout()

        underEachSetting { setting ->
            assertEquals(setting, listOf(unavailable("Catalog.Price")), messages())
            assertEquals(
                setting,
                listOf(
                    "Catalog.Price.format(cents): Does not resolve to anything",
                    "Catalog.Price: Does not resolve to anything: $REASON",
                ),
                messages(REFERENCES).sorted(),
            )
        }
    }

    fun testAnAliasedCallSaysWhy() {
        umbrella()

        for ((alias, name) in listOf("Catalog.Price" to "Price", "Catalog.Price, as: P" to "P", "Catalog.{Price}" to "Price")) {
            checkout("alias $alias\n\ndef total(cents), do: $name.format(cents)")

            underEachSetting { setting -> assertEquals("$setting, alias $alias", listOf(unavailable(name)), messages()) }
        }
    }

    fun testTheReferencesInspectionSaysWhyAtAnAlias() {
        myFixture.enableInspections(References::class.java)
        umbrella()
        checkout("alias Catalog.Price\n\ndef price, do: Price")

        underEachSetting { setting ->
            assertEquals(
                setting,
                "Catalog.Price: Does not resolve to anything: $REASON",
                messages(REFERENCES).single { it.startsWith("Catalog.Price: ") },
            )
        }
    }

    /** Phoenix routes to `CheckoutWeb.Price`, as the `scope` says, and not to the `Price` that `pricing` defines. */
    fun testARoutesModuleIsNotTakenForASiblingsModule() {
        myFixture.enableInspections(References::class.java)
        disableExpander(myFixture.testRootDisposable)
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/pricing/lib/price.ex", "defmodule Price do\n  def format(cents), do: cents\nend\n")
        add("apps/checkout/lib/checkout_web/price.ex", "defmodule CheckoutWeb.Price do\nend\n")
        add(
            "apps/checkout/lib/checkout_web.ex",
            "defmodule CheckoutWeb do\n  def router do\n    quote do\n      use Phoenix.Router\n    end\n  end\n\n" +
                "  defmacro __using__(which) when is_atom(which), do: apply(__MODULE__, which, [])\nend\n",
        )

        for (route in listOf("get \"/\", Price, :show", "get(\"/\", Price, :show)", "get \"/\", (Price), :show", "resources \"/\", Price do\n  end")) {
            val scope = "scope \"/\", CheckoutWeb do\n  $route\nend"

            for (body in listOf("use CheckoutWeb, :router\n\n$scope", "defmacro routes do\n  quote do\n    ${scope.replace("\n", "\n    ")}\n  end\nend")) {
                checkout(body)

                assertEquals(body, listOf("Price: Does not resolve to anything"), messages(REFERENCES).filter { it.startsWith("Price: ") })
            }
        }
    }

    /** Phoenix puts the outer `scope`'s alias in front of an inner one's, so `Price` names `CheckoutWeb.Price` there. */
    fun testAScopesAliasIsNotTakenForASiblingsModule() {
        myFixture.enableInspections(References::class.java)
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/pricing/lib/price.ex", "defmodule Price do\n  def format(cents), do: cents\nend\n")
        add("apps/checkout/lib/router.ex", ROUTER)

        underEachSetting { setting ->
            for (options in listOf("\"/p\", Price", "\"/p\", alias: Price", "path: \"/p\", alias: Price", "[path: \"/p\", alias: Price]", "\"/p\", [{:alias, (Price)}]")) {
                checkout("use Router\n\nscope \"/\", CheckoutWeb do\n  scope $options do\n    @routed true\n  end\nend")

                assertEquals("$setting, $options", listOf("Price: Does not resolve to anything"), messages(REFERENCES).filter { it.startsWith("Price: ") })
            }
        }
    }

    /** The expansion holds the module a route goes to. */
    fun testARoutesOwnModuleSaysWhyWithTheExpanderOn() {
        myFixture.enableInspections(References::class.java)
        enableExpander(myFixture.testRootDisposable)
        umbrella()
        add("apps/checkout/lib/router.ex", ROUTER)
        checkout("use Router\n\nget \"/\", Catalog.Price, :show")

        assertEquals(listOf("Catalog.Price: Does not resolve to anything: $REASON"), messages(REFERENCES))
    }

    /** What a call in a module's body asks of the module, and what a delegate names, is the module as written. */
    fun testAModuleABodysCallReadsAsWrittenSaysWhy() {
        myFixture.enableInspections(References::class.java)
        umbrella()

        underEachSetting { setting ->
            for (body in listOf(
                "to_string(Catalog.Price.format(1))",
                "to_string(Module.concat(Catalog.Price, Net))",
                "defdelegate format(cents), to: Catalog.Price",
            )) {
                checkout(body)

                assertEquals(
                    "$setting, $body",
                    listOf("Catalog.Price: Does not resolve to anything: $REASON"),
                    messages(REFERENCES).filter { it.startsWith("Catalog.Price: ") },
                )
            }
        }
    }

    /** Each of these names the module as written, unlike a route. */
    fun testAnAliasThatNamesTheModuleWrittenSaysWhy() {
        myFixture.enableInspections(References::class.java)
        disableExpander(myFixture.testRootDisposable)
        umbrella()
        helper("def helped, do: 1")
        val bodies = listOf(
            "def fail, do: raise Catalog.Price",
            "defmacro failing do\n  quote do\n    def fail, do: raise Catalog.Price\n  end\nend",
            "@behaviour Catalog.Price",
            "import Catalog.Price",
            "require Catalog.Price",
            "use Helper, Catalog.Price",
            "defimpl Catalog.Price, for: Integer do\nend",
        )

        assertEquals(
            bodies.associateWith { listOf("Catalog.Price: Does not resolve to anything: $REASON") },
            bodies.associateWith { body ->
                checkout(body)
                messages(REFERENCES).filter { it.startsWith("Catalog.Price: ") }
            },
        )
    }

    /** The walk isn't certain of every name after a `use`, but it still names the module the call asks for. */
    fun testACallAfterAUseSaysWhy() {
        disableExpander(myFixture.testRootDisposable)
        umbrella()
        helper("def helped, do: 1")

        for ((aliases, name) in listOf("" to "Catalog.Price", "alias Catalog.Price\n" to "Price", "alias Catalog, as: C\nalias C.Price\n" to "Price")) {
            checkout("use Helper\n$aliases\ndef total(cents), do: $name.format(cents)")

            assertEquals(aliases, listOf(unavailable(name)), messages())
        }
    }

    /** The `use` gives `Price` an alias, so the call doesn't ask for the `Price` that `pricing` defines. */
    fun testACallThroughAnAliasAUseInjectsKeepsTodaysMessage() {
        disableExpander(myFixture.testRootDisposable)
        injectedPrice()

        for (written in listOf("", "alias Pricing, as: Price\n")) {
            checkout("${written}use Helper\n\ndef total(cents), do: Price.format(cents)")

            assertEquals(written, listOf(undefined("Price")), messages())
        }
    }

    /** The `use` gives `Accounts` an alias, so the file's own alias isn't of the `Accounts.User` that `accounts` defines. */
    fun testACallThroughAnAliasOfAnInjectedOneKeepsTodaysMessage() {
        disableExpander(myFixture.testRootDisposable)
        umbrella(apps = mapOf("accounts" to "[]"))
        add("apps/accounts/lib/user.ex", "defmodule Accounts.User do\n  def get(id), do: id\nend\n")
        helper("alias Shop.Accounts")
        checkout("use Helper\nalias Accounts.User\n\ndef user(id), do: User.get(id)")

        assertEquals(listOf(undefined("User")), messages().filter { it.startsWith("User: ") })
    }

    fun testAnAliasedCallInAHeexSigilKeepsTodaysMessage() {
        disableExpander(myFixture.testRootDisposable)
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/pricing/lib/price.ex", "defmodule Price do\n  def format(cents), do: cents\nend\n")
        checkout("alias Catalog.Price\n\ndef render(assigns) do\n  ~H\"\"\"\n  <p><%= Price.format(1) %></p>\n  \"\"\"\nend")

        myFixture.withSigilInjection {
            myFixture.configureFromTempProjectFile(CHECKOUT)
            myFixture.buildInjectedFragments()

            assertEquals(
                listOf("Module 'Price' is not defined or aliased in this scope"),
                myFixture.doHighlighting().filter { it.inspectionToolId == QUALIFIER }.map { it.description },
            )
        }
    }

    fun testTheCallStillDoesNotResolve() {
        umbrella()
        checkout()

        underEachSetting { setting -> assertEquals(setting, "none", destinations(CHECKOUT, "Catalog.Price.for<caret>mat(cents)")) }
    }

    fun testTodaysMessageStandsWhereNoAppDefinesTheModule() {
        umbrella()
        checkout("def total(cents), do: Catalog.Cost.format(cents)")

        underEachSetting { setting -> assertEquals(setting, listOf(undefined("Catalog.Cost")), messages()) }
    }

    fun testTodaysMessageStandsWhereTwoAppsDefineTheModule() {
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/pricing/lib/price.ex", "defmodule Catalog.Price do\n  def format(cents), do: cents\nend\n")
        checkout()

        assertTodaysMessageStands()
    }

    /** Whether `pricing` compiles its `Catalog.Price` isn't known, so neither is which app the call is for. */
    fun testTodaysMessageStandsWhereAnAppWithUnreadPathsAlsoDefinesTheModule() {
        pricingWithUnreadPaths()
        add("apps/pricing/lib/price.ex", "defmodule Catalog.Price do\n  def format(cents), do: cents\nend\n")
        checkout()

        assertTodaysMessageStands()
    }

    fun testAnAppWithUnreadPathsThatDoesNotDefineTheModuleHidesNoReason() {
        pricingWithUnreadPaths()
        checkout()

        underEachSetting { setting -> assertEquals(setting, listOf(unavailable("Catalog.Price")), messages()) }
    }

    /** `pricing` holds a `.beam` of the module, which it doesn't compile. */
    fun testABeamInAnotherAppHidesNoReason() {
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/catalog/lib/guards.ex", "defmodule Guards do\n  def f(cents), do: cents\nend\n")
        addGuardsBeam("apps/pricing/ebin")
        checkout("def total(cents), do: Guards.f(cents)")

        underEachSetting { setting -> assertEquals(setting, listOf(unavailable("Guards")), messages()) }
    }

    fun testTodaysMessageStandsWhereOnlyTheSiblingsPrivDefinesTheModule() {
        umbrella(price = "apps/catalog/priv/price.exs")
        checkout()

        assertTodaysMessageStands()
    }

    fun testTodaysMessageStandsWhereAHexDepHasTheSiblingsName() {
        umbrella(mixExs("checkout", "[{:catalog, \"~> 1.0\"}]"))
        checkout()

        assertTodaysMessageStands()
    }

    fun testNoReportWhereTheSiblingIsDeclaredInUmbrella() {
        umbrella(mixExs("checkout", "[{:catalog, in_umbrella: true}]"))

        assertNoReport()
    }

    fun testNoReportWhereTheSiblingIsDeclaredByItsPath() {
        umbrella(mixExs("checkout", "[{:catalog, path: \"../catalog\"}]"))

        assertNoReport()
    }

    fun testNoReportWhereTheSiblingIsReachedThroughAnotherApp() {
        umbrella(mixExs("checkout", "[{:pricing, in_umbrella: true}]"), apps = mapOf("pricing" to "[{:catalog, in_umbrella: true}]"))

        assertNoReport()
    }

    fun testNoReportWhereTheDepsAreUnread() {
        umbrella(UNREAD_DEPS)

        assertNoReport()
    }

    fun testNoReportWhereTheDepsTailIsUnread() {
        umbrella(mixExs("checkout", "[{:jason, \"~> 1.4\"} | Other.deps()]"))

        assertNoReport()
    }

    fun testNoReportWhereTheDepsAreJoinedToUnreadOnes() {
        umbrella(mixExs("checkout", "[{:jason, \"~> 1.4\"}] ++ Other.deps()"))

        assertNoReport()
    }

    /** The umbrella, with an app `pricing` whose `elixirc_paths:` can't be read. */
    private fun pricingWithUnreadPaths() {
        umbrella(apps = mapOf("pricing" to "[]"))
        add("apps/pricing/mix.exs", mixExsWith("pricing", "elixirc_paths: Paths.all()"))
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    private fun assertTodaysMessageStands() =
        underEachSetting { setting -> assertEquals(setting, listOf(undefined("Catalog.Price")), messages()) }

    private fun assertNoReport() {
        checkout()

        underEachSetting { setting -> assertEquals(setting, emptyList<String>(), messages()) }
    }

    private companion object {
        /** A `scope` and a `get` that take and record what Phoenix's do. */
        val ROUTER = """
            defmodule Router do
              defmacro __using__(_) do
                quote do
                  import Router
                  Module.register_attribute(__MODULE__, :scopes, accumulate: true)
                  Module.register_attribute(__MODULE__, :phoenix_routes, accumulate: true)
                end
              end

              defmacro scope(options, do: block), do: scoped(options, block)
              defmacro scope(path, options, do: block), do: scoped({path, options}, block)

              defmacro get(path, plug, action) do
                quote do
                  @phoenix_routes %{path: unquote(path), plug: unquote(plug), plug_opts: unquote(action)}
                end
              end

              defp scoped(options, block) do
                quote do
                  @scopes unquote(options)
                  unquote(block)
                end
              end
            end
        """.trimIndent() + "\n"
    }
}
