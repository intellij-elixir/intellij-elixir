package org.elixir_lang.formatter

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.code_style.CodeStyleSettings
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted

/** Reformat Code with `mix format` in an untrusted project asks once per trust state, after the reformat. */
class MixFormatTrustTest : HeavyTestCase() {
    private lateinit var source: VirtualFile

    override fun setUp() {
        super.setUp()
        // From 2026.3 the platform keeps every external formatter from a file in an untrusted project by itself.
        val fileSafeMode = Registry.get("ide.untrusted.files.safe.mode")
        fileSafeMode.setValue(false)
        Disposer.register(testRootDisposable) { fileSafeMode.resetToDefault() }
        val sdk = LegSdk.heldUntil(module, testRootDisposable)
        // The fixture SDK has no version, which reads as the newest Elixir, and an older one can't boot `mix` that way.
        val version = ElixirSdkType.instance.getVersionString(sdk.homePath!!)
        WriteAction.runAndWait<Throwable> {
            sdk.sdkModificator.apply {
                versionString = version
                commitChanges()
            }
        }
        val root = tempDir.createVirtualDir("app")
        mixExs(root, "app")
        source = VfsTestUtil.createFile(root, "app.ex", UNFORMATTED)
        PsiTestUtil.addContentRoot(module, root)
    }

    fun testStayingInSafeModeFormatsNothingAndASecondReformatAsksNothing() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) {
            reformat()
            assertEquals("formatted", UNFORMATTED, text())
            reformat()
        }

        assertEquals(listOf<Any>(1, UNFORMATTED), listOf(question.asked, text()))
    }

    fun testTrustingFormatsTheFile() {
        val question = TrustQuestion(TrustQuestion.TRUST, testRootDisposable)

        untrusted(project) { reformat() }

        assertEquals(listOf<Any>(1, FORMATTED), listOf(question.asked, text()))
    }

    /** Reformat Code on [source] with `mix format` on, then what it leaves to run after. */
    private fun reformat() {
        CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
            settings.getCustomSettings(CodeStyleSettings::class.java).MIX_FORMAT = true
            val file = PsiManager.getInstance(project).findFile(source)!!
            WriteCommandAction.runWriteCommandAction(project) { CodeStyleManager.getInstance(project).reformat(file) }
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        }
    }

    private fun text(): String = FileDocumentManager.getInstance().getDocument(source)!!.text

    private companion object {
        const val UNFORMATTED = "defmodule App do\ndef  a,   do: 1\nend\n"
        const val FORMATTED = "defmodule App do\n  def a, do: 1\nend\n"
    }
}
