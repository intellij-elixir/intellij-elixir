package org.elixir_lang.sdk.erlang

import com.intellij.openapi.Disposable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.facet.sdk.rootEdits
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.WriteActions

/**
 * The home an SDK page's copy has its paths and version set up for. IntelliJ IDEA's browse sets nothing up (IDEA-396709):
 * it throws before, and its Apply commits the new home with the old home's paths and version.
 *
 * [sdkModificator] is the page's, which writes the SDK editor's path lists; [holds] holds the homes it reads.
 */
internal class HomeSetUp(private val sdkModificator: SdkModificator, private val holds: Disposable) {
    private var copy: Sdk? = null
    private var setUpFor: String? = null
    private var rootsAsStored: Map<OrderRootType, List<VirtualFile>> = emptyMap()

    /** What the SDK editor's path lists held then: the page's `reset` can add to them roots its copy lacks. */
    private var listsAsStored: Map<OrderRootType, Set<VirtualFile>> = emptyMap()

    /** [copy]'s paths and version are set up for its home, and its roots are the stored ones: at the page's `setSdk`, `reset` and Apply. */
    fun stored(copy: Sdk?) {
        this.copy = copy
        setUpFor = copy?.homePath
        rootsAsStored = copy?.let(::rootsOf).orEmpty()
        listsAsStored = rootsAsStored.keys.associateWith(::listed)
    }

    private fun listed(type: OrderRootType): Set<VirtualFile> = sdkModificator.getRoots(type).toSet()

    /** The home the page's copy takes at Apply; null when it keeps its own. */
    val pendingHome: String? get() = copy?.let { pendingHome(sdkModificator.homePath, it) }

    /** Whether the page holds a [pendingHome], or its path lists changed since [stored]. */
    val unapplied: Boolean
        get() = pendingHome != null || listsAsStored.any { (type, roots) -> listed(type) != roots }

    /** Runs [setUp], which rebuilds the copy's roots, then puts back the roots the user added to or removed from the stored ones. */
    fun keepingEdits(setUp: (Sdk) -> Unit) {
        val copy = copy ?: return
        val edited = rootsOf(copy)
        setUp(copy)
        commitOntoCopy(copy) { keepRootEdits(rootsAsStored, edited) }
    }

    /** Whether a `sdkHomeSelected` for [sdk] is the page's own browse, which the small IDEs' editor fires once set up. */
    fun browsed(sdk: Sdk, home: String): Boolean {
        val copy = copy ?: return false
        return (sdk.sdkType === copy.sdkType && sdk.name == copy.name).also { if (it) setUpFor = home }
    }

    /**
     * At the page's Apply, after the editor committed the copy's home: when its paths are not set up for that home, sets the
     * version, runs [setUpPaths] through [keepingEdits] and refills the editor's path lists from the copy, so a later Apply or OK
     * writes them back. Returns whether it did.
     */
    fun followHome(setUpPaths: (Sdk) -> Unit): Boolean {
        val copy = copy ?: return false
        // The small IDEs' editor stores its home field's text, the platform's a system-independent path.
        val home = copy.homePath?.takeUnless { it == setUpFor || wslCompat.pathsEqualWslAware(it, setUpFor) } ?: return false
        SdkHomeHolds.getInstance().hold(holds, listOf(home))
        // Read first: the store reads nothing under write access. The editor's modificator refuses a version.
        val versionString = (copy.sdkType as SdkType).getVersionString(home)
        commitOntoCopy(copy) { this.versionString = versionString }
        keepingEdits(setUpPaths)
        for ((type, roots) in rootsOf(copy)) {
            sdkModificator.removeRoots(type)
            roots.forEach { sdkModificator.addRoot(it, type) }
        }
        return true
    }
}

/** [fieldHome], the home in a page's home field, which its [copy] takes at Apply; null when it is the copy's, or blank. */
internal fun pendingHome(fieldHome: String?, copy: Sdk): String? =
    fieldHome?.takeUnless { it.isBlank() || wslCompat.pathsEqualWslAware(it, copy.homePath) }

/** Through [sdk]'s own modificator, not the SDK editor's. */
internal fun commitOntoCopy(sdk: Sdk, change: SdkModificator.() -> Unit) {
    val modificator = sdk.sdkModificator.apply(change)
    WriteActions.runWriteAction(modificator::commitChanges)
}

/** Puts back what [edited] adds to and removes from [baseline], by [rootEdits]. */
internal fun SdkModificator.keepRootEdits(
    baseline: Map<OrderRootType, List<VirtualFile>>,
    edited: Map<OrderRootType, List<VirtualFile>>,
) {
    for ((type, roots) in edited) {
        val (removed, added) = rootEdits(getRoots(type).toList(), baseline[type].orEmpty().toSet(), roots)
        removed.forEach { removeRoot(it, type) }
        added.forEach { addRoot(it, type) }
    }
}

internal fun rootsOf(sdk: Sdk): Map<OrderRootType, List<VirtualFile>> =
    OrderRootType.getAllTypes()
        .filter((sdk.sdkType as SdkType)::isRootTypeApplicable)
        .associateWith { sdk.rootProvider.getFiles(it).toList() }
