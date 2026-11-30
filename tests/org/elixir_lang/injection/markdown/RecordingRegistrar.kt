package org.elixir_lang.injection.markdown

import com.intellij.lang.Language
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.diagnostic.RuntimeExceptionWithAttachments
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiLanguageInjectionHost

/** Records what an injector asks for, and fails its [failOnAddPlaceCall]th `addPlace`, counting from 1. */
internal class RecordingRegistrar(private val failOnAddPlaceCall: Int = 0) : MultiHostRegistrar {
    val startInjectingLanguages = mutableListOf<Language>()
    var doneInjectingCount = 0
    private var addPlaceCallCount = 0

    override fun startInjecting(language: Language): MultiHostRegistrar {
        startInjectingLanguages.add(language)
        return this
    }

    override fun startInjecting(language: Language, extension: String?): MultiHostRegistrar = startInjecting(language)

    override fun addPlace(
        prefix: String?,
        suffix: String?,
        host: PsiLanguageInjectionHost,
        rangeInsideHost: TextRange
    ): MultiHostRegistrar {
        addPlaceCallCount++

        if (addPlaceCallCount == failOnAddPlaceCall) {
            throw RuntimeExceptionWithAttachments("simulated addPlace failure")
        }

        return this
    }

    override fun doneInjecting() {
        doneInjectingCount++
    }

    override fun <T> putInjectedFileUserData(key: Key<T>, data: T): MultiHostRegistrar = this
}
