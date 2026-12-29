package org.elixir_lang.sdk.condition

import com.intellij.codeInspection.GlobalInspectionTool
import com.intellij.notification.Notification
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.replaceService
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.dialyzer.service.DialyzerService
import org.elixir_lang.dialyzer.service.DialyzerServiceImpl
import org.elixir_lang.dialyzer.service.DialyzerWarn
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted
import kotlin.reflect.KClass
import org.elixir_lang.credo.inspection_tool.Global as Credo
import org.elixir_lang.dialyzer.inspection.Global as Dialyzer

/** Credo and Dialyzer, run by hand over modules whose Elixir SDK can't run, say why once a run. */
class InspectionRefusalTest : InspectionTestCase() {
    fun testCredoOverTwoRefusedModulesReportsOnceNamingBoth() {
        app("hub")
        app("alpha")

        val notices = noticesInspecting(Credo::class)

        assertOneNoticeSaying("mix credo", setOf("hub has no Elixir SDK.", "alpha has no Elixir SDK."), notices)
    }

    fun testDialyzerOverTwoRefusedModulesReportsOnceNamingBoth() {
        app("hub")
        app("alpha")

        val notices = noticesInspecting(Dialyzer::class)

        assertOneNoticeSaying("mix dialyzer", setOf("hub has no Elixir SDK.", "alpha has no Elixir SDK."), notices)
        assertEquals("Dialyzer runs", 0, dialyzerRuns.get())
    }

    fun testCredoNamesTheRefusedModulesByName() {
        app("hub")
        app("Beta")
        app("alpha")

        assertEquals(
            listOf("" to "Can't run 'mix credo': alpha has no Elixir SDK. Beta has no Elixir SDK. hub has no Elixir SDK."),
            noticesInspecting(Credo::class),
        )
    }

    fun testDialyzerNamesTheRefusedModulesByName() {
        app("hub")
        app("Beta")
        app("alpha")

        assertEquals(
            listOf("" to "Can't run 'mix dialyzer': alpha has no Elixir SDK. Beta has no Elixir SDK. hub has no Elixir SDK."),
            noticesInspecting(Dialyzer::class),
        )
    }

    fun testCredoOverTwoModulesWithNoElixirSdkOffersOneChooseAskingForBoth() {
        val hub = app("hub")
        val alpha = app("alpha")
        val chooser = RecordedChooser(testRootDisposable)
        rescan(project)

        val notice = runNotice(Credo::class)

        assertEquals("links", listOf("Choose Elixir SDK..."), notice.actions.map { it.templateText })
        click(notice, "Choose Elixir SDK...", project)
        assertEquals(listOf(listOf(alpha, hub)), chooser.chooserAsked)
    }

    fun testCredoOverModulesRefusedForTwoCausesOffersTheLinksOfEach() {
        app("hub")
        on(app("alpha"), unpaired("Unpaired"))

        val notice = runNotice(Credo::class)

        assertEquals("links", listOf("Choose Elixir SDK...", "Choose Erlang SDK..."), notice.actions.map { it.templateText })
    }

    fun testDialyzerReportsNoRefusalForAModuleWithNoMixExs() {
        app("hub")
        app("plain", mix = false)

        val notices = noticesInspecting(Dialyzer::class)

        assertOneNoticeSaying("mix dialyzer", setOf("hub has no Elixir SDK."), notices)
    }

    /**
     * A module whose Elixir SDK stops running while the trust question is open is skipped, with no notice of the run's
     * and nothing thrown out of it: the project's own notice tells that SDK's problem.
     */
    fun testCredoOverAModuleWhoseElixirSdkStopsRunningMidRunSkipsIt() {
        app("hub", sdk = true)
        TrustQuestion(TrustQuestion.TRUST, testRootDisposable) { deleteErlangHome("hub") }

        val notices = untrusted(project) { noticesInspecting(Credo::class) }

        assertEquals("notices", emptyList<Pair<String, String>>(), notices)
    }

    /**
     * A module whose Elixir SDK stops running while the trust question is open is skipped, with no notice of the run's
     * and nothing thrown out of it, and the rest still run.
     */
    fun testDialyzerOverAModuleWhoseElixirSdkStopsRunningMidRunSkipsItAndRunsTheRest() {
        app("alpha", sdk = true)
        app("hub", sdk = true)
        val counting = project.getService(DialyzerService::class.java)
        project.replaceService(DialyzerService::class.java, object : DialyzerService by counting {
            override fun dialyzerWarnings(module: Module, elixirSdk: Sdk): List<DialyzerWarn> =
                if (module.name == "hub") {
                    // Refused at its command line, so no process starts.
                    DialyzerServiceImpl().dialyzerWarnings(module, elixirSdk)
                } else {
                    counting.dialyzerWarnings(module, elixirSdk)
                }
        }, testRootDisposable)
        TrustQuestion(TrustQuestion.TRUST, testRootDisposable) { deleteErlangHome("hub") }

        val notices = untrusted(project) { noticesInspecting(Dialyzer::class) }

        assertEquals("notices", emptyList<Pair<String, String>>(), notices)
        assertEquals("alpha's Dialyzer runs", 1, dialyzerRuns.get())
    }

    /** The one notice Inspect Code with only [tool] posts, but the project's own SDK notices. */
    private fun runNotice(tool: KClass<out GlobalInspectionTool>): Notification = notificationsInspecting(tool).single()

    /** Deletes the home of the Erlang SDK of [app] [name]'s Elixir SDK. */
    private fun deleteErlangHome(name: String) {
        val erlang = ProjectJdkTable.getInstance().findJdk("$name Erlang")!!
        runInEdtAndWait { deleteOnDisk(erlang.homePath!!) }
    }

    /** The title and text of each notice Inspect Code with only [tool] posts, but the project's own SDK notices. */
    private fun noticesInspecting(tool: KClass<out GlobalInspectionTool>): List<Pair<String, String>> =
        notificationsInspecting(tool).map { it.title to StringUtil.unescapeXmlEntities(it.content) }

    /** Each notice Inspect Code with only [tool] posts, but the project's own SDK notices. */
    private fun notificationsInspecting(tool: KClass<out GlobalInspectionTool>): List<Notification> {
        val projectNotices = setOf(NoticeCause.ElixirSdkNotValid.title, NoticeCause.ErlangSdkMissing.title)
        return capturedNotifications(project) { inspect(tool) }.filterNot { it.title in projectNotices }
    }

    private fun assertOneNoticeSaying(name: String, sentences: Set<String>, notices: List<Pair<String, String>>) {
        assertEquals("notices $notices", 1, notices.size)
        val (title, text) = notices.single()
        assertEquals("title", "", title)
        val prefix = "Can't run '$name': "
        assertTrue("notice $text", text.startsWith(prefix))
        assertEquals(sentences, text.removePrefix(prefix).split(Regex("(?<=\\.) ")).toSet())
    }
}
