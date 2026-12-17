package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.erlang.PairingRepairs.Pairing
import org.elixir_lang.sdk.erlang_dependent.ErlangPairing
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.sdk.wsl.wslCompat
import javax.swing.JComponent
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/**
 * Which Elixir SDKs an Erlang SDK's move to another home renames, and the names they take. The Erlang page's line asks
 * it of its model's copies, the rename at Apply of the table, each SDK read with its open page's edits.
 */
internal object ErlangMoveChoice {
    /** [key], read with [page]'s edits where it has an open page: shown as [name], at [home]. */
    class Chosen(val key: Sdk, val name: String, val home: String, val page: ElixirPageEdits?) {
        /** A home or pick on [page] that the copy takes only at its Apply, which writes the row's Name with it. */
        val onPage: Boolean get() = page != null && (page.pendingHome != null || page.pendingPick != null)
    }

    /** Whether [newHome] moves the Erlang SDK from where it [was]. */
    fun isMove(was: Pairing, newHome: String?): Boolean =
        ErlangPairing.storedHome(newHome)?.let { !wslCompat.pathsEqualWslAware(it, was.home) } ?: false

    /**
     * The Elixir SDKs of [sdks], in their order, that the plugin names and [erlangSdk]'s move from where it [was] to [newHome]
     * carries: paired with it as it is now, storing its pairing as it was, or picked onto it on their pages open over
     * [models]. One whose Name is typed, or whose pick leaves the Erlang SDK, is left to its page.
     */
    fun chosen(sdks: List<Sdk>, erlangSdk: Sdk, was: Pairing, newHome: String?, models: List<SdkModel>): List<Chosen> =
        sdks.filter { it.sdkType is ElixirSdkType }.mapNotNull { sdk ->
            val data = sdk.elixirAdditionalData?.takeIf { it.isNamedByPlugin() } ?: return@mapNotNull null
            val page = ElixirPageEdits.of(models, sdk)
            val shown = page?.nameShown ?: sdk.name
            if (page?.typed(shown) == true) return@mapNotNull null
            val pick = page?.pendingPick
            val paired = if (pick != null) {
                pick === ElixirPageEdits.copyIn(page.model, erlangSdk)
            } else {
                // Paired as it is now: its page applied a pick after the Erlang SDK's page applied the move, or the repair ran.
                data.names(erlangSdk, newHome) ||
                    ElixirSdkMutation.storesPairingBefore(data, sdks, erlangSdk, was.name, was.home, newHome)
            }
            if (!paired) return@mapNotNull null
            val home = page?.pendingHome ?: sdk.homePath ?: return@mapNotNull null
            Chosen(sdk, shown, home, page)
        }

    /**
     * The names [renames] must not give: those the rest of [sdks] hold, saved and as their rows in [shownIn] show them; none
     * when nothing is [chosen].
     */
    fun taken(sdks: List<Sdk>, chosen: List<Chosen>, shownIn: List<SdkModel>, page: JComponent? = null): Set<String> =
        if (chosen.isEmpty()) emptySet() else PluginsNames.taken(sdks, chosen.map { it.key }, shownIn, page)

    /**
     * Each of [chosen] with the plugin's name for it on [newHome], unique over [taken] and in [chosen]'s order; none when
     * [newHome] is the Erlang SDK's home as it [was], and one whose name doesn't change is left out. When [pagesApplyLater],
     * one renamed [on its page][Chosen.onPage] keeps its saved name until that page applies, so no other takes it.
     */
    fun renames(
        chosen: List<Chosen>,
        was: Pairing,
        newHome: String?,
        taken: Set<String>,
        pagesApplyLater: Boolean,
    ): List<Pair<Chosen, String>> {
        if (!isMove(was, newHome)) return emptyList()
        val kept = chosen.map { sdk -> sdk.key.name.takeIf { pagesApplyLater && sdk.onPage } }
        return chosen.zip(PluginsNames.names(chosen.map { it.home }, newHome, taken, kept))
            .filter { (sdk, name) -> sdk.name != name }
    }

    /** The homes [renames] reads the versions of: each of [chosen]'s and [newHome]. */
    fun homes(chosen: List<Chosen>, newHome: String?): List<String> =
        (chosen.map { it.home } + listOfNotNull(newHome)).filter(String::isNotBlank).distinct()
}
