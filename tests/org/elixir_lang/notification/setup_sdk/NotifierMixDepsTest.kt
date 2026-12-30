package org.elixir_lang.notification.setup_sdk

import com.intellij.notification.Notification
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.allowAgain
import org.elixir_lang.junit.asShown
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.condition.click

class NotifierMixDepsTest : PlatformTestCase() {
    override fun tearDown() {
        try {
            Notifier.clearMixDepsOutdated(project)
            for (id in listOf(OUTDATED, CHECK_FAILED)) allowAgain(project, id)
        } finally {
            super.tearDown()
        }
    }

    fun testMixDepsOutdated_sameRootDoesNotCreateAnotherNotification() {
        val root = myFixture.tempDirFixture.findOrCreateDir("project_a")

        capturedNotifications(project) {
            Notifier.mixDepsOutdated(project, root)
        }
        val notifications = capturedNotifications(project) {
            Notifier.mixDepsOutdated(project, root)
        }

        assertTrue(Notifier.hasActiveMixDepsOutdatedNotification(project))
        assertEquals(root.url, Notifier.activeMixDepsOutdatedRootUrl(project))
        assertTrue(
            "same root should not publish a second outdated notification",
            notifications.none { it.title.startsWith(Notifier.MIX_DEPS_OUTDATED_TITLE) },
        )
    }

    fun testMixDepsOutdated_differentRootRebindsNotification() {
        val rootA = myFixture.tempDirFixture.findOrCreateDir("project_a")
        val rootB = myFixture.tempDirFixture.findOrCreateDir("project_b")

        capturedNotifications(project) {
            Notifier.mixDepsOutdated(project, rootA)
        }
        val notifications = capturedNotifications(project) {
            Notifier.mixDepsOutdated(project, rootB)
        }

        assertTrue(Notifier.hasActiveMixDepsOutdatedNotification(project))
        assertEquals(rootB.url, Notifier.activeMixDepsOutdatedRootUrl(project))

        val outdated = notifications.lastOrNull { it.title.startsWith(Notifier.MIX_DEPS_OUTDATED_TITLE) }
        assertNotNull("expected rebound outdated notification", outdated)
        assertEquals("${Notifier.MIX_DEPS_OUTDATED_TITLE} (${rootB.name})", outdated!!.title)
    }

    fun testEachMixDepsNotificationIsSilencedAloneForEveryRootAndModule() {
        val rootA = myFixture.tempDirFixture.findOrCreateDir("project_a")
        val rootB = myFixture.tempDirFixture.findOrCreateDir("project_b")
        val outdated = told { Notifier.mixDepsOutdated(project, rootA) }.single()
        assertEquals(listOf("Install deps", "Run mix deps", DONT_ASK_AGAIN), outdated.actions.map { it.templateText })

        click(outdated, DONT_ASK_AGAIN, project)

        assertTrue("the notification goes", outdated.isExpired)
        assertEquals(emptyList<String>(), told { listOf(rootA, rootB).forEach { Notifier.mixDepsOutdated(project, it) } }.map { it.title })
        assertFalse(Notifier.hasActiveMixDepsOutdatedNotification(project))
        val failed = told { Notifier.mixDepsCheckFailed(project, "hub", "no mix") }.single()
        assertEquals(listOf(DONT_ASK_AGAIN), failed.actions.map { it.templateText })

        allowAgain(project, OUTDATED)
        click(failed, DONT_ASK_AGAIN, project)

        assertTrue("the notification goes", failed.isExpired)
        assertEquals(
            listOf("Mix deps outdated (project_a)"),
            told {
                Notifier.mixDepsCheckFailed(project, "web", "no mix")
                Notifier.mixDepsOutdated(project, rootA)
            }.map { it.title },
        )
    }

    /** As Settings > Appearance & Behavior > Notifications does with one removed from its list. */
    fun testMixDepsOutdatedAllowedAgainIsToldAtTheNextCheck() {
        val root = myFixture.tempDirFixture.findOrCreateDir("project_a")
        click(told { Notifier.mixDepsOutdated(project, root) }.single(), DONT_ASK_AGAIN, project)
        assertEquals("precondition: silenced", emptyList<Notification>(), told { Notifier.mixDepsOutdated(project, root) })

        allowAgain(project, OUTDATED)

        assertEquals(1, told { Notifier.mixDepsOutdated(project, root) }.size)
    }

    fun testANameReadsAsWrittenInEachTitle() {
        val name = "a&amp;b"
        val root = myFixture.tempDirFixture.findOrCreateDir(name)

        assertEquals(
            listOf(
                "Mix deps outdated ($name)",
                "Mix deps check failed ($name)",
                "Mix deps installed ($name)",
                "Mix deps installation failed ($name)",
                "Mix deps error ($name)",
            ),
            told {
                Notifier.mixDepsOutdated(project, root)
                Notifier.mixDepsCheckFailed(project, name, "")
                Notifier.mixDepsInstallSuccess(project, name)
                Notifier.mixDepsInstallError(project, name, "")
                Notifier.mixDepsError(project, name, "")
            }.map { asShown(it.title) },
        )
    }

    fun testAnErrorReadsAsWrittenOnItsLines() {
        val error = "<b>x</b>\nsecond line"

        assertEquals(
            listOf(
                error,
                "Failed during local.hex, local.rebar, deps.get, or compilation. See Run Window for details: $error",
                error,
                "Failed to refresh SDK paths: $error",
            ),
            told {
                Notifier.mixDepsCheckFailed(project, "hub", error)
                Notifier.mixDepsInstallError(project, "hub", error)
                Notifier.mixDepsError(project, "hub", error)
                Notifier.sdkRefreshError(project, error)
            }.map { asShown(it.content) },
        )
    }

    fun testEachSdkOfARefreshWarningReadsAsWrittenOnItsLine() {
        val message = "Elixir SDK 'a<b>b</b>' is for OTP 29.\nElixir SDK 'c' is for OTP 28."

        assertEquals(message, asShown(told { Notifier.sdkRefreshWarning(project, message) }.single().content))
    }

    private fun told(tell: () -> Unit): List<Notification> = capturedNotifications(project, tell)

    private companion object {
        const val OUTDATED = "Mix deps outdated"
        const val CHECK_FAILED = "Mix deps check failed"
        const val DONT_ASK_AGAIN = "Don't ask again"
    }
}
