package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.util.text.UniqueNameGenerator
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import javax.swing.JComponent
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** The plugin's names for Elixir SDKs: an Elixir page's follow, the Erlang page's line and the rename at Apply name through it. */
internal object PluginsNames {
    /** The plugin's name for an Elixir SDK at [home] paired with the Erlang at [erlangHome], unique over [taken]. */
    fun name(home: String, erlangHome: String?, taken: Set<String>): String = names(listOf(home), erlangHome, taken).single()

    /**
     * The names a new name must not take: those of [sdks] other than [naming], each its own and as its row shows it in each
     * of [shownIn], since a Name shown on a page may never be applied. [page] is the page naming, whose list shows the rows
     * where no dialog's tree does.
     */
    fun taken(sdks: List<Sdk>, naming: List<Sdk>, shownIn: List<SdkModel>, page: JComponent? = null): Set<String> =
        sdks.filter { sdk -> naming.none { it === sdk } }.flatMapTo(mutableSetOf()) { sdk ->
            listOf(sdk.name) +
                shownIn.mapNotNull { model -> ElixirPageEdits.copyIn(model, sdk)?.let { shownName(model, page, it) } }
        }

    /**
     * The Name [copy]'s row shows over [model] until Apply: in the dialog's tree, else in the list showing [page], else on
     * [copy]'s open Elixir page.
     */
    private fun shownName(model: SdkModel, page: JComponent?, copy: Sdk): String? =
        SdkPageInDialog.getInstance().sdkListOf(model, page, copy)?.nameOf(copy) ?: ElixirPageEdits.of(model, copy)?.nameShown

    /**
     * [name] for each of [homes] in order, each also unique over those given before it and over the names [kept] holds for
     * the others: the name each keeps meanwhile, if any.
     */
    fun names(homes: List<String>, erlangHome: String?, taken: Set<String>, kept: List<String?> = emptyList()): List<String> {
        val given = mutableSetOf<String>()
        return homes.mapIndexed { index, home ->
            val suggested = ElixirSdkType.suggestSdkNameFromStore(home, erlangHome)
            val keptByOthers = kept.filterIndexed { other, _ -> other != index }
            UniqueNameGenerator.generateUniqueName(suggested, "", "", " (", ")") {
                it !in taken && it !in given && it !in keptByOthers
            }.also(given::add)
        }
    }
}
