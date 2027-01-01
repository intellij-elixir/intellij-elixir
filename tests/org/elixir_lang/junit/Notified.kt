package org.elixir_lang.junit

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.util.use
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.messages.MessageBus
import kotlinx.coroutines.runBlocking
import org.elixir_lang.sdk.condition.ProjectSdkConditions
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

/** Has [project] tell again what "Don't ask again" silenced as [id], as removing it in Settings > Notifications does. */
internal fun allowAgain(project: Project, id: String) {
    PropertiesComponent.getInstance(project).run {
        unsetValue("Notification.DoNotAsk-$id")
        unsetValue("Notification.DisplayName-DoNotAsk-$id")
    }
    // In later IDEs, an internal service the baseline doesn't have keeps them.
    val manager = try {
        Class.forName("com.intellij.notification.DoNotAskProjectManager")
    } catch (_: ClassNotFoundException) {
        return
    }
    manager.getMethod("clearDoNotAsk", String::class.java).invoke(project.getService(manager), id)
}

/** [html], a notification's title or content, as the notification shows it. */
internal fun asShown(html: String): String = StringUtil.unescapeXmlEntities(StringUtil.stripHtml(html.replace('\n', ' '), "\n"))

/** [project]'s SDK notices posted, indexing done, and then every read left for later back. */
internal fun settleSdkNotices(project: Project) {
    runBlocking { project.service<ProjectSdkConditions>().rescan() }
    IndexingTestUtil.waitUntilIndexesAreReady(project)
    // Internal and test-only: nothing public waits for a non-blocking read action.
    runInEdtAndWait { NonBlockingReadActionImpl.waitForAsyncTaskCompletion() }
}
