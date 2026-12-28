package org.elixir_lang.model.psi.config

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.injection.ElixirSigilInjector

/** [block]'s result with the sigil injector registered. */
internal fun <T> CodeInsightTestFixture.withSigilInjection(block: () -> T): T {
    InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)

    return block()
}
