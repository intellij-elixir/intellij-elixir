package org.elixir_lang.dialyzer.service

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresReadLock

interface DialyzerService : PersistentStateComponent<State> {
    var mixArguments: String
    var elixirArguments: String
    var erlArguments: String

    @RequiresReadLock
    fun runsDialyzer(module: Module): Boolean

    /** Runs `mix dialyzer` for [module] with [elixirSdk], an SDK that runs. */
    fun dialyzerWarnings(module: Module, elixirSdk: Sdk): List<DialyzerWarn>
}
