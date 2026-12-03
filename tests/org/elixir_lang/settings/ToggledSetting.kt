package org.elixir_lang.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.PlatformTestUtil
import kotlin.reflect.KMutableProperty1

/** How a changed Experimental setting reaches the plugin: the Settings page's `apply`, or a later `loadState`. */
internal enum class Through { PAGE, LOAD }

/** One Experimental setting, changed as a user changes it, and put back by [restore]. */
internal class ToggledSetting(private val setting: KMutableProperty1<ElixirExperimentalSettings.State, Boolean>) {
    private val original = ElixirExperimentalSettings.instance.state
    private val before = setting.get(original)

    /** Sets the setting [on], published as [through] does, then runs the EDT's queued work. */
    fun toggle(on: Boolean, through: Through) {
        val settings = ElixirExperimentalSettings.instance

        when (through) {
            Through.PAGE -> {
                val old = settings.state.copy()
                setting.set(settings.state, on)
                ApplicationManager.getApplication().messageBus
                    .syncPublisher(ElixirExperimentalSettings.SETTINGS_CHANGED_TOPIC)
                    .settingsChanged(old, settings.state.copy())
            }
            Through.LOAD -> settings.loadState(settings.state.copy().also { setting.set(it, on) })
        }

        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    }

    /** Puts back the state object the application held, with the setting's first value. */
    fun restore() {
        val settings = ElixirExperimentalSettings.instance
        setting.set(settings.state, before)
        setting.set(original, before)
        if (settings.state !== original) settings.loadState(original)
    }
}
