package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.SystemProperties
import junit.framework.TestCase.assertFalse

/**
 * Trusts every project in a headless run while it is unset or `true`. From 2026.3 it wins over an answer the project
 * recorded (IJPL-253268), so untrusting a project takes only while it is `false`.
 */
private const val TRUST_HEADLESS_DISABLED = "idea.trust.headless.disabled"

/** [body]'s result, run while [project] is untrusted; the project's trust is put back as it was after. */
internal fun <T> untrusted(project: Project, body: () -> T): T {
    val restore = untrust(project)
    try {
        return body()
    } finally {
        restore()
    }
}

/** Untrusts [project] now, as a user can while something is running; its trust is put back as it was when [disposable] goes. */
internal fun untrustUntil(project: Project, disposable: Disposable) {
    val restore = untrust(project)
    Disposer.register(disposable) { restore() }
}

/**
 * Untrusts [project] with the headless trust check on, and returns what puts both back. The project's answer is
 * recorded back as it was read before, since a recorded untrusted outlives the check.
 */
private fun untrust(project: Project): () -> Unit {
    val before = TrustedProjects.isProjectTrusted(project)
    val check = SystemProperties.setProperty(TRUST_HEADLESS_DISABLED, "false")
    val restore: () -> Unit = {
        TrustedProjects.setProjectTrusted(project, before)
        SystemProperties.setProperty(TRUST_HEADLESS_DISABLED, check)
    }
    TrustedProjects.setProjectTrusted(project, false)
    try {
        assertFalse("the project is untrusted", TrustedProjects.isProjectTrusted(project))
    } catch (e: Throwable) {
        restore()
        throw e
    }
    return restore
}
