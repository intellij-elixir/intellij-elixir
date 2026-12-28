package org.elixir_lang.sdk.condition

import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros

/** The [PinDifference]s this user asked not to be warned about in this project. */
@Service(Service.Level.PROJECT)
@State(name = "ElixirQuietedPinDifferences", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
internal class QuietedDifferences : SerializablePersistentStateComponent<QuietedDifferences.Quieted>(Quieted()) {
    data class Quieted(@JvmField val differences: Set<PinDifference> = emptySet())

    fun quiet(differences: Collection<PinDifference>) {
        updateState { was -> Quieted(was.differences + differences) }
    }

    operator fun contains(difference: PinDifference): Boolean = difference in state.differences
}
