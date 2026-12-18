package org.elixir_lang.action

import com.intellij.notification.Notification
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.condition.erlang
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.rescan

class DeleteAllSdksActionTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
    }

    override fun tearDown(): Unit = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheConfirmationNamesTheErlangSdksThenTheElixirSdksEachByName() {
        for (name in listOf("Delete Erlang C", "delete erlang b")) {
            erlang(name, fakeHome("erlang/$name"))
        }
        for (name in listOf("Delete Elixir C", "delete elixir b")) {
            SdkFixtures.register(SdkFixtures.elixirSdk(name, fakeHome("elixir/$name")), testRootDisposable)
        }
        var asked: String? = null
        TestDialogManager.setTestDialog({ message -> asked = message; Messages.NO }, testRootDisposable)

        deleteAll()

        assertEquals(
            listOf("delete erlang b", "Delete Erlang C", "delete elixir b", "Delete Elixir C"),
            // Only these four: the table may hold other SDKs.
            asked.orEmpty().lines().map { it.removePrefix("• ") }.filter { it.startsWith("Delete ", ignoreCase = true) },
        )
    }

    fun testNoRemovesNothing() {
        val (elixir, erlang) = paired("Kept")
        TestDialogManager.setTestDialog({ Messages.NO }, testRootDisposable)

        deleteAll()

        assertTrue("both still in the table", ProjectJdkTable.getInstance().allJdks.toList().containsAll(listOf(elixir, erlang)))
    }

    fun testYesRemovesEverySdkAndTheOpenProjectIsToldEachElixirSdkWasDeleted() {
        val (elixir, _) = paired("Deleted all")
        on(elixirModule("hub"), elixir)
        rescan()
        val notices = notifiedOn(project.messageBus, testRootDisposable) { it }
        val dialogs = mutableListOf<String>()
        TestDialogManager.setTestDialog({ message -> dialogs += message; Messages.YES }, testRootDisposable)

        deleteAll()
        rescan()

        assertEquals("only the confirmation", 1, dialogs.size)
        assertEquals(
            listOf("Elixir SDK 'Deleted all Elixir' was deleted. hub has no Elixir SDK."),
            notices.single { it.title == "Elixir SDK not valid" }.lines(),
        )
        assertEquals(
            "no Use <name>",
            listOf("Choose Elixir SDK..."),
            notices.single { it.title == "Elixir SDK not valid" }.actions.map { it.templateText },
        )
    }

    private fun deleteAll() =
        DeleteAllSdksAction().actionPerformed(TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project)))

    private fun Notification.lines(): List<String> = content.split("<br>").map(StringUtil::unescapeXmlEntities)
}
