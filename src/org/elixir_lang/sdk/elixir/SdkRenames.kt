package org.elixir_lang.sdk.elixir

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.annotations.Tag
import com.intellij.util.xmlb.annotations.XCollection

/**
 * This machine's Elixir SDK renames, old name to new, so a project that names an SDK by an old name finds it again. A
 * later rename of the same old name replaces the earlier, and removing an SDK forgets every rename that leads to it.
 */
@Service(Service.Level.APP)
@State(name = "ElixirSdkRenames", storages = [Storage(value = "elixirSdkRenames.xml", roamingType = RoamingType.DISABLED)])
class SdkRenames : PersistentStateComponent<SdkRenames.State> {
    class State {
        @XCollection(style = XCollection.Style.v2)
        var renames: MutableList<Rename> = mutableListOf()
    }

    @Tag("rename")
    class Rename(var old: String = "", var new: String = "")

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    @Synchronized
    internal fun record(old: String, new: String) {
        release(old)
        release(new)
        state.renames.add(Rename(old, new))
    }

    /**
     * [name] names an SDK again, so it forwards nowhere; a name that reached it through the SDK that left it now leads to
     * that SDK's last name.
     */
    private fun release(name: String) {
        if (state.renames.none { it.old == name }) return
        val last = follow(name)
        state.renames.removeIf { it.old == name || (it.new == name && last == null) }
        if (last != null) state.renames.filter { it.new == name }.forEach { it.new = last }
    }

    /** The SDK named [name] is gone, so no name leads to it any more, and [name] is released. */
    @Synchronized
    internal fun forget(name: String) {
        state.renames.removeAll(state.renames.filter { follow(it.old) == name })
        release(name)
    }

    /** The last name [name] was renamed to; null when it was never renamed, or its renames lead back to it. */
    @Synchronized
    fun follow(name: String): String? {
        val newByOld = state.renames.associate { it.old to it.new }
        val seen = mutableSetOf(name)
        var current = name
        while (true) {
            current = newByOld[current] ?: break
            if (!seen.add(current)) return null
        }
        return current.takeIf { it != name }
    }

    companion object {
        fun getInstance(): SdkRenames = service()
    }
}
