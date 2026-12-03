package org.elixir_lang.expander

/**
 * The generated Phoenix project [PhoenixRouterFixture.demo]'s Gettext backend, `DemoWeb.Gettext`, whose `use
 * Gettext.Backend` compiles its `priv/gettext` messages in a `@before_compile` callback; on a leg other than its lock's
 * this test asserts nothing.
 */
class GettextBackendHeavyTest : LegSdkFixtureTestCase() {
    /**
     * The callback stops in `Expo.Messages.get_header/2`, which maps over `Regex.scan/3`'s matches of the `Plural-Forms`
     * header: no regex is matched, so the matches aren't known.
     */
    fun testTheCallbackStopsAtThePluralFormsHeadersMatches() {
        val compiled = PhoenixRouterFixture.demo.getOrThrow() ?: return
        val corpus = PhoenixCorpus(project, myFixture.testRootDisposable, compiled.project)
        corpus.setUp(module)
        val file = corpus.psi(compiled.project, "lib/demo_web/gettext.ex")

        val result = corpus.quiet { expansion(ProjectModules(project), file) }.modules.single()

        assertEquals(
            """
            stopped [handle_missing_bindings/2, handle_missing_plural_translation/7, handle_missing_translation/5]
            an unknown value in 'Elixir.Enum':map(#Unknown,#Function<closure/1>)
            """.trimIndent(),
            "${defined(result)}\n${result.written?.declined}",
        )
    }
}
