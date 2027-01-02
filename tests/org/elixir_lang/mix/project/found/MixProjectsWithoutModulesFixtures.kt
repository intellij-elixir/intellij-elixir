package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.notification.Notification
import com.intellij.notification.NotificationsManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import kotlinx.coroutines.flow.first
import org.elixir_lang.Facet
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.asShown
import org.elixir_lang.junit.read
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.click
import java.nio.file.Path

internal const val ADD_MODULES = "Add modules"
internal const val CONFIGURE_CHILD_APP_MODULES = "Configure child app modules"
internal const val LEAVE_AS_THEY_ARE = "Leave as they are"

/** A Java module `web` an earlier version gave the Elixir facet, with the Mix projects `web_elixir` and `admin` in it, below [parent]. */
internal fun webWithTwoMixProjects(parent: Path): ReopenedFolder = webWithTheFacet(parent).apply {
    write(*mixProject("web/elixir", "web_elixir"), *mixProject("web/admin"))
}

internal fun webWithTheFacet(parent: Path): ReopenedFolder = ReopenedFolder(parent).apply {
    write(
        ".idea/modules.xml" to modulesXml("web/web.iml"),
        "web/web.iml" to moduleFile("JAVA_MODULE").replace(
            "</module>",
            "  <component name=\"FacetManager\">\n    <facet type=\"Elixir\" name=\"Elixir\">\n      <configuration />\n    </facet>\n  </component>\n</module>",
        ),
    )
}

internal fun hasFacet(project: Project, module: String): Boolean =
    read { FacetManager.getInstance(moduleNamed(project, module)).getFacetByType(Facet.ID) != null }

/** [project]'s live notices titled [title]. */
internal fun liveNotices(project: Project, title: String): List<Notification> =
    NotificationsManager.getNotificationsManager().getNotificationsOfType(Notification::class.java, project)
        .filter { it.title == title && !it.isExpired }

/** [project]'s live notice of the Mix projects without modules. */
internal fun offer(project: Project): Notification = liveNotices(project, "Mix projects without modules").single()

/** What [project]'s live notice of the Mix projects without modules says, line by line; null when there is none. */
internal fun offered(project: Project): List<String>? =
    liveNotices(project, "Mix projects without modules").also { assertTrue("one notice at most: $it", it.size <= 1) }
        .singleOrNull()?.let { asShown(it.content).lines() }

/** Clicks [link] in [project]'s notice of the Mix projects without modules, and waits for what it does. */
internal fun answerOffer(project: Project, link: String) {
    click(offer(project), link, project)
    settle(project)
    settleSdkNotices(project)
}

/** Waits, asking for no scan, until [project]'s latest answer names [paths] as the Mix projects without modules. */
internal fun awaitOffered(project: Project, vararg paths: String) {
    val latest = project.service<ProjectSdkConditions>().latest
    endsWithin(HANG_LIMIT) { latest.first { it?.withoutModules?.paths == paths.toList() } }
    assertEquals("the Mix projects without modules", paths.toList(), latest.value?.withoutModules?.paths)
}
