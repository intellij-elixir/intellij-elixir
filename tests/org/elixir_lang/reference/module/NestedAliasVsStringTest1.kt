package org.elixir_lang.reference.module

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.shownLookupStrings

/**
 * Checks that nested module resolution is doing substitution at alias separator ("."), instead of name.
 */
class NestedAliasVsStringTest : PlatformTestCase() {
    /** With no qualifier, an `as:` alias is offered by its own name, and no module under it. */
    fun testCompletion() {
        myFixture.configureByFiles("completion.ex", "nested.ex", "nested_suffix.ex", "nested_under.ex")

        assertSameElements(myFixture.shownLookupStrings(), "ABCD")
    }

    /**
     * After an `as:` alias, the modules under the module it names are offered, `Prefix.Suffix.Nested.Nested` as `Nested`,
     * and nothing from `Prefix.Suffix.NestedSuffix`, whose name only starts with that module's.
     */
    fun testQualifiedCompletion() {
        myFixture.configureByFiles("completion_qualified.ex", "nested.ex", "nested_suffix.ex", "nested_under.ex")

        assertSameElements(myFixture.shownLookupStrings(), "Nested")
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/reference/module/nested_alias_vs_string"
}
