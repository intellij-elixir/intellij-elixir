package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.util.SystemProperties
import junit.framework.TestCase.assertFalse
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

/**
 * Trusts every project in a headless run while it is unset or `true`. From 2026.3 it wins over an answer the project
 * recorded (IJPL-253268), so untrusting a project takes only while it is `false`.
 */
private const val TRUST_HEADLESS_DISABLED = "idea.trust.headless.disabled"

/** [body]'s result, run while [project] is untrusted; the project's trust is put back as it was after. */
internal fun <T> untrusted(project: Project, body: () -> T): T = restoring(untrust(project), body)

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
    val restoreCheck = trustCheckOn()
    val restore: () -> Unit = {
        TrustedProjects.setProjectTrusted(project, before)
        restoreCheck()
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

/** [body]'s result, run with the headless trust check on, so a folder nobody trusted reads untrusted. */
internal fun <T> withTrustCheck(body: () -> T): T = restoring(trustCheckOn(), body)

/** Turns the headless trust check on, and returns what puts it back. */
private fun trustCheckOn(): () -> Unit {
    val before = SystemProperties.setProperty(TRUST_HEADLESS_DISABLED, "false")
    return { SystemProperties.setProperty(TRUST_HEADLESS_DISABLED, before) }
}

/**
 * [body]'s result, run while the project in [folder] is untrusted, with the headless trust check on. Every temporary
 * folder of a test run is in a trusted one, so the folder's own answer is recorded: untrusted, then what it read before.
 */
internal fun <T> untrusted(folder: Path, body: () -> T): T = withTrustCheck {
    val before = TrustedProjects.isProjectTrusted(folder)
    TrustedProjects.setProjectTrusted(folder, false)
    restoring({ TrustedProjects.setProjectTrusted(folder, before) }, body)
}

/** [body]'s result, with [restore] run after it. */
private fun <T> restoring(restore: () -> Unit, body: () -> T): T =
    try {
        body()
    } finally {
        restore()
    }

/** Trusts the project in [folder], as the platform records a folder the user trusted. */
internal fun trustFolder(folder: Path) {
    TrustedProjects.setProjectTrusted(folder, true)
}

/** Answers the platform's trust question with [answer] until [disposable] goes, counting each time it is asked. */
internal class TrustQuestion @JvmOverloads constructor(private val answer: Int, disposable: Disposable, private val asking: () -> Unit = {}) {
    private val count = AtomicInteger()

    /** How many times the question was asked. */
    val asked: Int get() = count.get()

    init {
        TestDialogManager.setTestDialog({
            count.incrementAndGet()
            asking()
            answer
        }, disposable)
    }

    companion object {
        /** "Trust Project". */
        const val TRUST = Messages.YES

        /** "Stay in Safe Mode". */
        const val STAY = Messages.NO
    }
}
