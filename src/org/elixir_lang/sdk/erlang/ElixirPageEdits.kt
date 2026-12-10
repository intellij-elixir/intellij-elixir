package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import java.util.IdentityHashMap

/** What an open Elixir SDK page holds for [copy], its model's copy, that the copy takes only at the page's Apply. */
internal interface ElixirPageEdits {
    val model: SdkModel
    val copy: Sdk

    /** The Name the page's row shows. */
    val nameShown: String

    /** Whether [name], as the row shows it, is the user's: not the one the page last gave the copy, or was last reset to. */
    fun typed(name: String): Boolean

    /** The home in the page's home field, when it differs from the copy's. */
    val pendingHome: String?

    /** The Erlang SDK picked on the page, one of [model]'s copies, when the pick isn't applied yet. */
    val pendingPick: Sdk?

    /** Names the row [name], as the page's own follow would, for its Apply to write. */
    fun followTo(name: String)

    companion object {
        private val open = IdentityHashMap<SdkModel, MutableList<ElixirPageEdits>>()

        fun register(edits: ElixirPageEdits) = synchronized(open) { open.getOrPut(edits.model, ::mutableListOf) += edits }

        fun unregister(edits: ElixirPageEdits) = synchronized(open) {
            val pages = open[edits.model] ?: return
            pages.removeIf { it === edits }
            if (pages.isEmpty()) open.remove(edits.model)
        }

        /** The edits of [copy]'s open page over [model], if one is open. */
        fun of(model: SdkModel, copy: Sdk): ElixirPageEdits? =
            synchronized(open) { open[model]?.lastOrNull { it.copy === copy } }

        /** The edits of [sdk]'s open page over any of [models], [sdk] one of a model's copies or the table SDK behind one. */
        fun of(models: List<SdkModel>, sdk: Sdk): ElixirPageEdits? =
            models.firstNotNullOfOrNull { model -> copyIn(model, sdk)?.let { of(model, it) } }

        /** [sdk]'s copy in [model], else [sdk] when it is one of [model]'s copies. */
        fun copyIn(model: SdkModel, sdk: Sdk): Sdk? =
            (model as? ProjectSdksModel)?.projectSdks?.get(sdk) ?: sdk.takeIf { model.sdks.any { it === sdk } }
    }
}
