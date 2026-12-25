package org.elixir_lang.sdk.elixir

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.sdk.Type.eachEbinRoot
import org.elixir_lang.sdk.erlang.rootsOf
import java.nio.file.Paths

object ElixirErlangClasspath {
    fun addNewCodePathsFromInternErlangSdk(
        elixirSdk: Sdk,
        internalErlangSdk: Sdk,
        elixirSdkModificator: SdkModificator,
    ) = addNew(expand(rootsFor(elixirSdk, internalErlangSdk)), elixirSdkModificator)

    fun removeCodePathsFromInternalErlangSdk(
        elixirSdk: Sdk,
        internalErlangSdk: Sdk,
        elixirSdkModificator: SdkModificator,
    ) {
        for ((type, roots) in expand(rootsFor(elixirSdk, internalErlangSdk))) {
            roots.forEach { elixirSdkModificator.removeRoot(it, type) }
        }
    }

    /** [erlangSdk]'s roots, as it holds them, of each type [elixirSdk] takes them for. */
    internal fun rootsFor(elixirSdk: Sdk, erlangSdk: Sdk): Map<OrderRootType, List<VirtualFile>> =
        rootsOf(erlangSdk).filterKeys((elixirSdk.sdkType as SdkType)::isRootTypeApplicable)

    /** Adds each of [erlangRoots], as [expand] gives them, that [elixirSdkModificator] doesn't hold. */
    internal fun addNew(erlangRoots: Map<OrderRootType, List<VirtualFile>>, elixirSdkModificator: SdkModificator) {
        for ((type, roots) in erlangRoots) {
            val configuredRoots = elixirSdkModificator.getRoots(type)
            roots.filterNot(configuredRoots::contains).forEach { elixirSdkModificator.addRoot(it, type) }
        }
    }

    /** The roots an Elixir SDK takes for [erlangRoots]. Reads the disk. */
    internal fun expand(erlangRoots: Map<OrderRootType, List<VirtualFile>>): Map<OrderRootType, List<VirtualFile>> =
        erlangRoots.mapValues { (type, roots) -> roots.flatMap { expandInternalErlangSdkRoot(it, type) } }

    private fun expandInternalErlangSdkRoot(
        internalRoot: VirtualFile,
        type: OrderRootType,
    ): Iterable<VirtualFile> {
        val expandedInternalRootList: List<VirtualFile>
        if (type === OrderRootType.CLASSES) {
            val path = internalRoot.path

            /* Erlang SDK from intellij-erlang uses lib/erlang/lib as class path, but intellij-elixir needs the ebin
               directories under lib/erlang/lib/APP-VERSION/ebin that works as a code path used by `-pa` argument to
               `erl.exe`

               For ASDF the path ends in erlang/VERSION/lib, in both cases, going to the parent directory will get the
               right ebin paths from `eachEbinRoot` */
            if (path.endsWith("lib")) {
                expandedInternalRootList = ArrayList()
                val parentPath = Paths.get(path).parent.toString()
                eachEbinRoot(parentPath) { expandedInternalRootList.add(it) }
            } else {
                expandedInternalRootList = listOf(internalRoot)
            }
        } else {
            expandedInternalRootList = listOf(internalRoot)
        }
        return expandedInternalRootList
    }
}
