package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.util.messages.SimpleMessageBusConnection
import kotlinx.coroutines.CoroutineScope

/** Tells [changed] whether [of] is now trusted each time the platform's trust in it changes, while [cs] lasts. */
internal fun onTrustChange(of: Project, cs: CoroutineScope, changed: (trusted: Boolean) -> Unit) =
    ApplicationManager.getApplication().messageBus.connect(cs).onTrustChange(of, changed)

/** [onTrustChange], until [parent] is disposed. */
internal fun onTrustChange(of: Project, parent: Disposable, changed: (trusted: Boolean) -> Unit) =
    ApplicationManager.getApplication().messageBus.connect(parent).onTrustChange(of, changed)

@Suppress("UnstableApiUsage") // `TrustedProjectsListener` is `@Experimental`
private fun SimpleMessageBusConnection.onTrustChange(of: Project, changed: (trusted: Boolean) -> Unit) {
    subscribe(
        TrustedProjectsListener.TOPIC,
        object : TrustedProjectsListener {
            override fun onProjectTrusted(project: Project) {
                if (project == of) changed(true)
            }

            override fun onProjectUntrusted(project: Project) {
                if (project == of) changed(false)
            }
        },
    )
}
