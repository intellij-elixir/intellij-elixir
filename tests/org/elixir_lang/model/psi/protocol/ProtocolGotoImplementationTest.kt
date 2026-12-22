package org.elixir_lang.model.psi.protocol

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.codeInsight.navigation.ImplementationSearcher
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.testFramework.fixtures.CodeInsightTestUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.call.Call

/** Go To Implementation (`Ctrl+Alt+B`) on a protocol's name lists its `defimpl`s. */
class ProtocolGotoImplementationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/protocol"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testGotoImplementationOnDefprotocolNameFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_protocol_name.ex")

    fun testGotoImplementationOnQualifiedDefprotocolNameFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_qualified_protocol_name.ex")

    fun testGotoImplementationOnDefimplProtocolAliasFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_defimpl_protocol_alias.ex")

    fun testGotoImplementationOnCallQualifierFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_call_qualifier.ex")

    /** `SC` of `alias GotoImplementationProtocol, as: SC` names the protocol. */
    fun testGotoImplementationOnAnAsValueFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_as_value.ex")

    /** A `use` before the `alias` leaves `LexicalAliases` not knowing the module; the resolver still finds it. */
    fun testGotoImplementationOnAnAsValueAfterAUseFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_as_value_after_use.ex")

    fun testGotoImplementationOnACallQualifierThroughAnAsFindsDefimpl() =
        assertFindsOneDefimpl("goto_implementation_aliased_call_qualifier.ex")

    private fun assertFindsOneDefimpl(file: String) {
        myFixture.configureByFiles(file)

        val source = TargetElementUtil.getInstance()
            .findTargetElement(myFixture.editor, ImplementationSearcher.getFlags(), myFixture.caretOffset)
        assertNotNull("Go To Implementation must resolve a source element", source)

        val implementations = DefinitionsScopedSearch.search(source!!).findAll()

        assertEquals(1, implementations.count { it is Call && Implementation.`is`(it) })

        val listed = CodeInsightTestUtil.gotoImplementation(myFixture.editor, myFixture.file).targets

        assertEquals("Go To Implementation lists the one `defimpl`", 1, listed.count { it is Call && Implementation.`is`(it) })
    }
}
