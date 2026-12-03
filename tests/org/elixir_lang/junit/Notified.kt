package org.elixir_lang.junit

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.use
import com.intellij.util.messages.MessageBus
import java.util.Collections

/** What [record] makes of each notification [bus] publishes until [disposable] goes, as they come. */
internal fun <T> notifiedOn(bus: MessageBus, disposable: Disposable, record: (Notification) -> T): List<T> =
    Collections.synchronizedList(mutableListOf<T>()).also { notified ->
        bus.connect(disposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notified.add(record(notification))
            }
        })
    }

/** The notifications [project]'s bus publishes while [block] runs. */
internal fun capturedNotifications(project: Project, block: () -> Unit): List<Notification> =
    Disposer.newDisposable().use { notifiedOn(project.messageBus, it) { notification -> notification }.also { block() }.toList() }
