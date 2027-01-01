package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import java.util.IdentityHashMap

/** What an open page of one of the plugin's SDKs holds for [copy], its model's copy, that the copy takes only at the page's Apply. */
internal interface SdkPageEdits {
    val model: SdkModel
    val copy: Sdk

    /** The Name the page's row shows. */
    val nameShown: String

    /** Whether [name], as the row shows it, is the user's. */
    fun typed(name: String): Boolean

    /** Whether the page holds a Name, a home or a setting that [copy] doesn't, or paths changed on it. */
    val unapplied: Boolean

    companion object {
        private val open = IdentityHashMap<SdkModel, MutableList<SdkPageEdits>>()

        fun register(edits: SdkPageEdits) = synchronized(open) { open.getOrPut(edits.model, ::mutableListOf) += edits }

        fun unregister(edits: SdkPageEdits) {
            synchronized(open) {
                val pages = open[edits.model] ?: return
                pages.removeIf { it === edits }
                if (pages.isEmpty()) open.remove(edits.model)
            }
        }

        /** The edits of [copy]'s open page over [model], if one is open. */
        fun of(model: SdkModel, copy: Sdk): SdkPageEdits? =
            synchronized(open) { open[model]?.lastOrNull { it.copy === copy } }
    }
}

/** What an open Elixir SDK page holds besides. */
internal interface ElixirPageEdits : SdkPageEdits {
    /** The home in the page's home field, when it differs from the copy's. */
    val pendingHome: String?

    /** The Erlang SDK picked on the page, one of [model]'s copies, when the pick isn't applied yet. */
    val pendingPick: Sdk?

    /** Names the row [name], as the page's own follow would, for its Apply to write. */
    fun followTo(name: String)

    companion object {
        /** The edits of [copy]'s open page over [model], if one is open. */
        fun of(model: SdkModel, copy: Sdk): ElixirPageEdits? = SdkPageEdits.of(model, copy) as? ElixirPageEdits

        /** The edits of [sdk]'s open page over any of [models], [sdk] one of a model's copies or the table SDK behind one. */
        fun of(models: List<SdkModel>, sdk: Sdk): ElixirPageEdits? =
            models.firstNotNullOfOrNull { model -> copyIn(model, sdk)?.let { of(model, it) } }

        /** [sdk]'s copy in [model], else [sdk] when it is one of [model]'s copies. */
        fun copyIn(model: SdkModel, sdk: Sdk): Sdk? =
            (model as? ProjectSdksModel)?.projectSdks?.get(sdk) ?: sdk.takeIf { model.sdks.any { it === sdk } }
    }
}
