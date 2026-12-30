package org.elixir_lang.notification.setup_sdk

import com.intellij.notification.Notification
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.allowAgain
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

    private fun told(tell: () -> Unit): List<Notification> = capturedNotifications(project, tell)

    private companion object {
        const val OUTDATED = "Mix deps outdated"
        const val CHECK_FAILED = "Mix deps check failed"
        const val DONT_ASK_AGAIN = "Don't ask again"
    }
}
