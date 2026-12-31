package org.elixir_lang.heex.reference

import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.heex.xml.HeexComponentResolver
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.call.Call
import java.io.File

/**
 * What a component tag resolves to where it can differ from a one-argument call of the same name at the same place.
 * Each fixture holds the view module `page_live.ex` with a probe calling the component, and a `.heex` with its tags.
 */
class HeexComponentTargetTest : HeexHostTestCase() {
    /** The walk's answers, whatever the run's default for Run the expander. */
    override fun setUp() {
        super.setUp()
        disableExpander(testRootDisposable)
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/heex/component_target"

    fun testOpaqueFunctionImportedLocal() =
        assertTag("opaque", ".button", LOCAL_CALL, target = null, declaration = null, symbols = emptyList())

    fun testOpaqueFunctionRemote() =
        assertTag("opaque", REMOTE_TAG, REMOTE_CALL, EEX_FUNCTION, EEX_FUNCTION, BUTTON_1)

    fun testOpaqueFunctionOwn() =
        assertTag("opaque_own", ".button", LOCAL_CALL, OWN_EEX_FUNCTION, OWN_EEX_FUNCTION, BUTTON_1)

    fun testContractImportedLocal() = assertTag("contract", ".button", LOCAL_CALL, DEF, BUTTON, BUTTON_1)

    fun testContractRemote() =
        assertTag("contract", REMOTE_TAG, REMOTE_CALL, DEF, BUTTON, BUTTON_1)

    fun testContractOwn() =
        assertTag("contract_own", ".button", LOCAL_CALL, OWN_DEF, OWN_BUTTON, BUTTON_1)

    fun testTwoImportsFullImportLast() = assertTag("two_imports", ".button", LOCAL_CALL, DEF, BUTTON, BUTTON_1)

    fun testTwoImportsFullImportLastRemote() = assertTag("two_imports", REMOTE_TAG, REMOTE_CALL, DEF, BUTTON, BUTTON_1)

    fun testTwoImportsRestrictedImportLast() =
        assertTag("two_imports_last", ".button", LOCAL_CALL, DEF, BUTTON, BUTTON_1, callAnswer = null)

    fun testOverriddenImportedLocal() = assertTag("overridden_def", ".button", LOCAL_CALL, DEF, BUTTON, BUTTON_1)

    fun testOverriddenRemote() = assertTag("overridden_def", REMOTE_TAG, REMOTE_CALL, OVERRIDING_DEF, BUTTON, BUTTON_1)

    fun testOverriddenOwn() =
        assertTag("overridden_def_own", ".button", LOCAL_CALL, OWN_OVERRIDING_DEF, OWN_BUTTON, BUTTON_1)

    fun testExceptionMessageOverriddenImportedLocal() =
        assertTag("exception_overridden", ".message", MESSAGE_CALL, MESSAGE_DEF, MESSAGE, MESSAGE_1)

    fun testExceptionMessageOverriddenRemote() =
        assertTag("exception_overridden", REMOTE_MESSAGE_TAG, REMOTE_MESSAGE_CALL, MESSAGE_DEF, MESSAGE, MESSAGE_1)

    fun testExceptionMessageOverriddenOwn() =
        assertTag("exception_overridden_own", ".message", MESSAGE_CALL, OWN_MESSAGE_DEF, OWN_MESSAGE, MESSAGE_1)

    fun testExceptionMessageKeptImportedLocal() =
        assertTag("exception_kept", ".message", MESSAGE_CALL, target = null, declaration = null, symbols = emptyList())

    fun testExceptionMessageKeptRemote() =
        assertTag("exception_kept", REMOTE_MESSAGE_TAG, REMOTE_MESSAGE_CALL, DEFEXCEPTION, DEFEXCEPTION, MESSAGE_1)

    fun testExceptionMessageKeptOwn() =
        assertTag("exception_kept_own", ".message", MESSAGE_CALL, OWN_DEFEXCEPTION, OWN_DEFEXCEPTION, MESSAGE_1)

    fun testDelegationLocal() = assertTag("delegate", ".button", LOCAL_CALL, DEFDELEGATE, DEFDELEGATE, BUTTON_1)

    fun testDelegationRemote() = assertTag("delegate", REMOTE_TAG, REMOTE_CALL, DEFDELEGATE, DEFDELEGATE, BUTTON_1)

    fun testDelegationWithUnquoteSplicingLocal() =
        assertTag("unquote_splicing", ".button", LOCAL_CALL, SPLICED_DEFDELEGATE, SPLICED_DEFDELEGATE, BUTTON_1)

    fun testDelegationWithUnquoteSplicingRemote() =
        assertTag("unquote_splicing", REMOTE_TAG, REMOTE_CALL, SPLICED_DEFDELEGATE, SPLICED_DEFDELEGATE, BUTTON_1)

    fun testSpecLocal() = assertTag("spec", ".button", LOCAL_CALL, DEF, BUTTON, BUTTON_1)

    fun testSpecRemote() = assertTag("spec", REMOTE_TAG, REMOTE_CALL, DEF, BUTTON, BUTTON_1)

    fun testDefaultArgumentLocal() = assertTag("default", ".button", LOCAL_CALL, DEFAULT_DEF, BUTTON, BUTTON_1)

    fun testDefaultArgumentRemote() = assertTag("default", REMOTE_TAG, REMOTE_CALL, DEFAULT_DEF, BUTTON, BUTTON_1)

    fun testOnlyArgumentDefaultLocal() =
        assertTag("default_only", ".button", LOCAL_CALL, ONLY_DEFAULT_DEF, BUTTON, BUTTON_1)

    fun testOnlyArgumentDefaultRemote() =
        assertTag("default_only", REMOTE_TAG, REMOTE_CALL, ONLY_DEFAULT_DEF, BUTTON, BUTTON_1)

    fun testMacroLocal() = assertTag("macro", ".button", LOCAL_CALL, DEFMACRO, DEFMACRO, BUTTON_1)

    fun testMacroRemote() = assertTag("macro", REMOTE_TAG, REMOTE_CALL, DEFMACRO, DEFMACRO, BUTTON_1)

    fun testFindUsagesFromATagOfAnOpaqueFunction() {
        configure("opaque_own")
        myFixture.editor.caretModel.moveToOffset(tag(".button").node.findChildByType(XmlTokenType.XML_NAME)!!.textRange.endOffset - 1)

        assertEquals(
            listOf("page_live.ex: def local_probe(assigns), do: button(assigns)", "page_live.html.heex: <.button/>"),
            myFixture.usageViewUsagesAtCaret(project) { it.singleOrNull() }
                .map { (file, range) -> lineAt(file, range.startOffset).let { "${it.file}: ${it.text}" } }
                .sorted()
        )
    }

    /** A tag of a module present only as a `.beam` goes to its function. */
    fun testCompiledModuleRemote() {
        addKernelBeam()

        assertTag("compiled", "Kernel.abs", null, target = "Elixir.Kernel.beam.decompiled.ex: def abs(number) do", declaration = "Elixir.Kernel.beam.decompiled.ex: abs", symbols = listOf("abs/1"))
    }

    fun testCompiledFunctionImportedLocal() {
        addKernelBeam()

        assertTag("compiled", ".abs", null, target = "Elixir.Kernel.beam.decompiled.ex: def abs(number) do", declaration = "Elixir.Kernel.beam.decompiled.ex: abs", symbols = listOf("abs/1"))
    }

    private fun assertTag(
        directory: String,
        tagName: String,
        callText: String?,
        target: String?,
        declaration: String?,
        symbols: List<String>,
        callAnswer: String? = target
    ) {
        configure(directory)
        val tag = tag(tagName)
        val use = HeexComponentResolver.useAt(tag.node.findChildByType(XmlTokenType.XML_NAME)!!.psi)!!

        assertEquals("the target of its use", target, text(Resolved.target(Resolved.results(Resolved.projection(use, false)))))
        assertEquals("resolveDeclaration", declaration, text(HeexComponentResolver.resolveDeclaration(tag, Feature.SYMBOL_REFERENCES)))
        assertEquals(
            "resolveSymbols",
            symbols,
            HeexComponentResolver.resolveSymbols(tag).filterIsInstance<FunctionSymbol>().map { "${it.name}/${it.arity}" }
        )

        if (callText != null) {
            val call = call(directory, callText) as Call

            assertEquals("the call at the same place", callAnswer, text(call.reference?.resolve()))

            if (callAnswer == target) {
                assertEquals("the call's symbols", UseSymbols.of(Use.of(call)), HeexComponentResolver.resolveSymbols(tag))
            }
        }
    }

    private fun text(element: PsiElement?): String? = element?.let { "${it.containingFile.name}: ${it.text.lines().first()}" }

    private fun configure(directory: String) {
        val names = File(testDataPath, directory).list()!!.sortedBy { if (it.endsWith(".heex")) 0 else 1 }

        myFixture.configureByFiles(*names.map { "$directory/$it" }.toTypedArray())
    }

    private fun tag(name: String): XmlTag =
        PsiTreeUtil
            .findChildrenOfType(myFixture.file.viewProvider.getPsi(HTMLLanguage.INSTANCE), XmlTag::class.java)
            .first { it.name == name }

    /** The probe's call: the last of the text, as a clause's head can be written the same. */
    private fun call(directory: String, text: String): PsiElement {
        val view = PsiManager.getInstance(project).findFile(myFixture.findFileInTempDir("$directory/page_live.ex"))!!

        return PsiTreeUtil.findChildrenOfType(view, Call::class.java).last { it.text == text }
    }

    private fun addKernelBeam() {
        val ebin = File("testData/org/elixir_lang/beam/parser/elixir-1.19.5-otp-28").absoluteFile

        VfsRootAccess.allowRootAccess(myFixture.testRootDisposable, ebin.path)
        BeamLibraryFixture.addLibrary(
            project,
            myFixture.module,
            "beam-fixture-lib",
            listOf(LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ebin)!!)
        )
    }

    private companion object {
        const val LOCAL_CALL = "button(assigns)"
        const val REMOTE_CALL = "MyAppWeb.CoreComponents.button(assigns)"
        const val REMOTE_TAG = "MyAppWeb.CoreComponents.button"
        const val MESSAGE_CALL = "message(assigns)"
        const val REMOTE_MESSAGE_CALL = "MyAppWeb.CoreComponents.message(assigns)"
        const val REMOTE_MESSAGE_TAG = "MyAppWeb.CoreComponents.message"

        const val DEF = "core_components.ex: def button(assigns), do: assigns"
        const val BUTTON = "core_components.ex: button"
        const val MESSAGE_DEF = "core_components.ex: def message(assigns), do: assigns"
        const val MESSAGE = "core_components.ex: message"
        const val DEFEXCEPTION = "core_components.ex: defexception [:message]"
        const val DEFDELEGATE = "core_components.ex: defdelegate button(assigns), to: MyAppWeb.Components"
        const val SPLICED_DEFDELEGATE =
            "core_components.ex: defdelegate button(unquote_splicing(args)), to: MyAppWeb.Components"
        const val DEFAULT_DEF = "core_components.ex: def button(assigns, opts \\\\ []), do: {assigns, opts}"
        const val ONLY_DEFAULT_DEF = "core_components.ex: def button(assigns \\\\ %{}), do: assigns"
        const val DEFMACRO = "core_components.ex: defmacro button(assigns), do: assigns"

        const val OVERRIDING_DEF = "core_components.ex: def button(assigns), do: {:overridden, assigns}"
        const val EEX_FUNCTION = "core_components.ex: EEx.function_from_string(:def, :button, \"<%= @x %>\", args)"
        const val OWN_EEX_FUNCTION = "page_live.ex: EEx.function_from_string(:def, :button, \"<%= @x %>\", args)"
        const val OWN_DEF = "page_live.ex: def button(assigns), do: assigns"
        const val OWN_OVERRIDING_DEF = "page_live.ex: def button(assigns), do: {:overridden, assigns}"
        const val OWN_BUTTON = "page_live.ex: button"
        const val OWN_MESSAGE_DEF = "page_live.ex: def message(assigns), do: assigns"
        const val OWN_MESSAGE = "page_live.ex: message"
        const val OWN_DEFEXCEPTION = "page_live.ex: defexception [:message]"

        val BUTTON_1 = listOf("button/1")
        val MESSAGE_1 = listOf("message/1")
    }
}
