package org.elixir_lang.dialyzer.service

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.module.Module
import com.intellij.util.concurrency.annotations.RequiresReadLock

interface DialyzerService : PersistentStateComponent<State> {
    var mixArguments: String
    var elixirArguments: String
    var erlArguments: String

    /** Whether [dialyzerWarnings] runs `mix dialyzer` for [module], given an SDK. */
    @RequiresReadLock
    fun runsDialyzer(module: Module): Boolean

    fun dialyzerWarnings(module: Module) : List<DialyzerWarn>
}
