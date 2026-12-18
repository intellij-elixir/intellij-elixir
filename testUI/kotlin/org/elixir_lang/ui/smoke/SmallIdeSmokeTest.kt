package org.elixir_lang.ui.smoke

import org.elixir_lang.ui.code_intelligence.Answer
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.check
import org.elixir_lang.ui.code_intelligence.verdict
import org.elixir_lang.ui.framework.core.IdeTestContext
import org.elixir_lang.ui.framework.core.NoScreen
import org.elixir_lang.ui.sdk_choice.addSdksOnPage
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.elixir_lang.ui.sdk_settings.pageRow
import org.junit.jupiter.api.Test
import kotlin.io.path.Path

/**
 * The Elixir pages only a small IDE has, on PyCharm and a copy of the quoter, each reached the user's way. Every
 * row runs; the test then fails naming each that failed.
 */
class SmallIdeSmokeTest {
    @Test
    fun `each small-IDE page and action answers as the user should see it`() {
        val rows = Rows()
        launchPyCharm("SmallIdeSmokeTest") { homes ->
            val quoter = Homes.copy(Path(IdeTestContext.projectPath), NoScreen.projects.resolve(MODULE))
            val (erlang, elixir) = addSdksOnPage(homes.erlang.a, homes.elixir.a)
            // PyCharm starts in a project of its own, not the welcome screen.
            openInThisWindow(quoter)
            val probes = FeatureProbes(this)
            pageRow(rows, PROJECT_PAGE) { probes.moduleSdkSet(elixir) }
                ?.let { proveSdk(rows, PROJECT_PAGE, MODULE, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a)) }
            rows.check(CONFIGURE, verdict(Answer.Is("Languages & Frameworks > Elixir > SDKs"), null, probes.settingsOpened()))
        }
        rows.assertAllHeld()
    }

    private companion object {
        /** The copy's folder, which names its module. */
        const val MODULE = "quoter"
        const val PROJECT_PAGE = "Elixir project page"
        const val CONFIGURE = "Configure Elixir SDKs"
    }
}
