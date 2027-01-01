package org.elixir_lang.expander

/**
 * The generated Phoenix project [PhoenixRouterFixture.demo]'s Gettext backend, `DemoWeb.Gettext`, whose `use
 * Gettext.Backend` compiles its `priv/gettext` messages in a `@before_compile` callback; on a leg other than its lock's
 * this test asserts nothing.
 */
class GettextBackendHeavyTest : LegSdkFixtureTestCase() {
    /**
     * `Expo.Messages.get_header/2` gives a `Plural-Forms` header that isn't known, as no regex is matched, and the
     * callback stops as it tokenizes it.
     */
    fun testTheCallbackStopsInThePluralFormsHeadersTokenizer() {
        val compiled = PhoenixRouterFixture.demo.getOrThrow() ?: return
        val corpus = PhoenixCorpus(project, myFixture.testRootDisposable, compiled.project)
        corpus.setUp(module)
        val file = corpus.psi(compiled.project, "lib/demo_web/gettext.ex")

        val result = corpus.quiet { expansion(ProjectModules(project), file) }.modules.single()

        assertEquals(
            """
            stopped [handle_missing_bindings/2, handle_missing_plural_translation/7, handle_missing_translation/5]
            more arms over values not known than a run takes in 'Elixir.Expo.PluralForms.Tokenizer':tokenize(#Unknown,[],118,1)
            """.trimIndent(),
            "${defined(result)}\n${result.written?.declined}",
        )
    }
}
