package org.elixir_lang.sdk.condition

import com.intellij.openapi.application.readAction
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.OrderRootType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.sdk.SdkEbinPaths
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.Type
import org.elixir_lang.sdk.elixir.ElixirSdkValidation

/**
 * Each Elixir SDK of [runs] whose classpath, or whose Erlang SDK, is broken, by its name. The homes'
 * `ebin` folders are read off the read lock, the SDKs' roots under it.
 */
internal suspend fun brokenClasspaths(runs: Collection<SdkCondition.Runs>): Map<String, BrokenClasspath> {
    val distinct = runs.distinctBy { it.elixir.name }.ifEmpty { return emptyMap() }
    val homes = distinct.flatMapTo(mutableSetOf()) { listOfNotNull(it.elixir.homePath, it.erlang.homePath) }
    val withEbin = withContext(Dispatchers.IO) {
        homes.filterTo(mutableSetOf()) { home ->
            ProgressManager.checkCanceled()
            SdkEbinPaths.hasEbinPath(home)
        }
    }

    val store = SdkVersionsStore.getInstance()

    return readAction {
        distinct.mapNotNull { (elixir, erlang) ->
            val issues = issues(elixir, erlang, withEbin).ifEmpty { return@mapNotNull null }
            val version = Type.appendWslSuffix(store.elixirVersions(elixir.homePath)?.elixirVersion ?: "Unknown", elixir.homePath)
            elixir.name to BrokenClasspath(version, issues)
        }.toMap()
    }
}

/** What [elixir]'s classpath and its Erlang SDK [erlang] lack, given the homes [withEbin] that have `ebin` folders. */
@RequiresReadLock
private fun issues(elixir: Sdk, erlang: Sdk, withEbin: Set<String>): List<String> = buildList {
    val classRoots = elixir.rootProvider.getFiles(OrderRootType.CLASSES)
    if (elixir.homePath !in withEbin || !ElixirSdkValidation.hasElixirClasspathInRoots(classRoots, elixir)) {
        add("Missing Elixir ebin paths or classpath entries")
    }
    if (erlang.homePath !in withEbin) {
        add("Erlang SDK configuration issues")
    }
    if (!ElixirSdkValidation.hasErlangClasspathInRoots(classRoots, erlang)) {
        add("Erlang SDK classpath entries missing - reopen SDK settings to fix")
    }
}
