package org.elixir_lang.sdk.elixir

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.sdk.condition.ElixirSdkNotFound
import org.elixir_lang.sdk.condition.NoElixirSdk
import org.elixir_lang.sdk.condition.NoErlangSdk
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/**
 * Tests for [ModuleSdkStatus] and [summaryHtml] - the shared per-module SDK status text used by
 * both the status-bar widget and the Settings -> Elixir SDK page.
 */
class ModuleSdkStatusTest : PlatformTestCase() {

    private fun elixirSdk(name: String): Sdk = ProjectJdkImpl(name, ElixirSdkType.instance)

    fun testOfSdkWithNoErlangSdkIsMissingErlang() {
        val status = ModuleSdkStatus.of(ProjectJdkImpl("Unpaired Elixir", ElixirSdkType.instance, fakeHome("elixir/unpaired"), ""))

        assertEquals(ModuleSdkStatus.MissingErlang("Unpaired Elixir"), status)
    }

    fun testOfEachConditionPresentsIt() {
        val elixir = elixirSdk("Elixir 1.17")
        val erlang = elixirSdk("Erlang 27")
        val homeGone = ElixirSdkHomeGone("hub", "Elixir 1.17", "/gone", null)

        assertEquals(ModuleSdkStatus.Ready(elixir, erlang), ModuleSdkStatus.of(SdkCondition.Runs(elixir, erlang, emptyList())))
        for (refusal in listOf(NoElixirSdk("hub"), ElixirSdkNotFound("hub", "Elixir 1.17"))) {
            assertEquals(ModuleSdkStatus.NoSdk(refusal), ModuleSdkStatus.of(SdkCondition.Refused(refusal)))
        }
        assertEquals(
            ModuleSdkStatus.MissingErlang("Elixir 1.17"),
            ModuleSdkStatus.of(
                SdkCondition.Refused(NoErlangSdk("Elixir 1.17", NoErlangSdk.Reason.FilesGone("Erlang 27", "/gone", null))),
            ),
        )
        assertEquals(ModuleSdkStatus.HomeGone(homeGone), ModuleSdkStatus.of(SdkCondition.Refused(homeGone)))
    }

    fun testOfNull() {
        assertEquals(ModuleSdkStatus.NoSdk(null), ModuleSdkStatus.of(null))
        assertEquals("No Elixir SDK configured", ModuleSdkStatus.of(null).summaryHtml())
    }

    fun testSummaryReady() {
        val status = ModuleSdkStatus.Ready(elixirSdk("Elixir 1.17"), elixirSdk("Erlang 27"))
        assertEquals("Elixir: <b>Elixir 1.17</b><br>Erlang: <b>Erlang 27</b>", status.summaryHtml())
    }

    fun testSummaryReadyWithModuleName() {
        val status = ModuleSdkStatus.Ready(elixirSdk("Elixir 1.17"), elixirSdk("Erlang 27"))
        assertEquals(
            "Elixir: <b>Elixir 1.17</b><br>Erlang: <b>Erlang 27</b><br>Module: <b>my_app</b>",
            status.summaryHtml("my_app"),
        )
    }

    fun testSummaryMissingErlang() {
        val status = ModuleSdkStatus.MissingErlang("Elixir 1.17")
        assertEquals("Elixir SDK: Elixir 1.17 - Missing Erlang SDK", status.summaryHtml())
    }

    fun testSummaryHomeGoneIsItsSentence() {
        val status = ModuleSdkStatus.HomeGone(ElixirSdkHomeGone("hub", "Elixir 1.17", "/gone", null))
        assertEquals("hub's Elixir SDK 'Elixir 1.17': its home doesn't exist.", status.summaryHtml("hub"))
    }

    fun testSummaryNoSdkIsItsSentence() {
        assertEquals("hub has no Elixir SDK.", ModuleSdkStatus.NoSdk(NoElixirSdk("hub")).summaryHtml("alpha"))
        val notFound = ModuleSdkStatus.NoSdk(ElixirSdkNotFound("hub", "Elixir 1.17"))
        assertEquals("hub's Elixir SDK 'Elixir 1.17' doesn't exist.", notFound.summaryHtml("alpha"))
    }
}
