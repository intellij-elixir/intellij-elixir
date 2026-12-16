package org.elixir_lang.notification.setup_sdk

import com.intellij.execution.ExecutionException
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.capturedNotifications

class NotifierMixSettingsTest : PlatformTestCase() {
    fun testTheNotificationOffersTheChooserAndNoInertLink() {
        val notice = capturedNotifications(project) {
            Notifier.mixSettings(module, ExecutionException("Executable is not specified"))
        }.single { it.title == "Mix settings" }

        assertEquals(listOf("Choose Elixir SDK..."), notice.actions.map { it.templateText })
        assertFalse(notice.content, "<a " in notice.content)
    }
}
