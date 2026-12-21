package org.elixir_lang

import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.ThreeState
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import org.elixir_lang.breadcrumbs.Provider
import org.elixir_lang.debugger.Process
import org.elixir_lang.debugger.breakpointModuleNames
import org.elixir_lang.debugger.configuration.Debuggable
import org.elixir_lang.debugger.line_breakpoint.Properties
import org.elixir_lang.debugger.line_breakpoint.Type
import org.elixir_lang.goto_decompiled.Item
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import java.lang.reflect.Proxy
import javax.swing.SwingUtilities

/** Entries the platform can call from a thread that holds no read lock. */
class UnlockedCallersTest : PlatformTestCase() {
    fun testBreakpointModuleNames() {
        val file = myFixture.configureByText("unlocked.ex", SOURCE)

        assertEquals(
            setOf("Foo"),
            unlocked { breakpointModuleNames(project, file.virtualFile, SOURCE.indexOf("bar")) },
        )
    }

    fun testDebuggerModuleName() {
        val file = myFixture.configureByText("unlocked.ex", KEYWORD_MODULE)

        assertNotNull(unlocked { breakpointModuleNames(project, file.virtualFile, KEYWORD_MODULE.indexOf("bar")) }.singleOrNull())
    }

    fun testBreakpointAvailability() {
        val file = myFixture.configureByText("unlocked.ex", KEYWORD_MODULE)
        val type = XDebuggerUtil.getInstance().findBreakpointType(Type::class.java)

        assertTrue(unlocked { type.canPutAt(file.virtualFile, 0, project) })
    }

    fun testElementDescription() {
        val alias = aliasAt("alias A.B, \"as\": C\n", "C")

        assertNotNull(unlocked { ElementDescriptionUtil.getElementDescription(alias, UsageViewTypeLocation.INSTANCE) })
    }

    fun testElementDescriptionOnTheEdt() {
        val alias = aliasAt("alias A.B, \"as\": C\n", "C")

        assertNotNull(onLockFreeEdt { ElementDescriptionUtil.getElementDescription(alias, UsageViewTypeLocation.INSTANCE) })
    }

    fun testQualifiableAliasPresentation() {
        val alias = aliasAt("alias A.B, \"as\": C\n", "C")

        assertEquals("alias A.B, as: C", unlocked { (alias as NavigationItem).presentation!!.presentableText })
    }

    fun test__MODULE__AliasPresentation() {
        val text = "defmodule Foo, other: 1, do: (alias __MODULE__)\n"
        myFixture.configureByText("unlocked.ex", text)
        val call = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(text.indexOf("__MODULE__")), Call::class.java)!!

        assertEquals("alias Foo", unlocked { call.presentation!!.presentableText })
    }

    fun testGotoRelatedSpeedSearchContainerName() {
        val file = myFixture.configureByText("unlocked.ex", SOURCE)
        val definer = PsiTreeUtil.getParentOfType(file.findElementAt(SOURCE.indexOf("def ")), Call::class.java)!!
        val expected = ReadAction.computeBlocking<String?, RuntimeException> { Item(definer).customContainerName }
        // `Provider.getItems` builds the item under a read lock; only the popup's speed search reads it without one.
        val item = ReadAction.computeBlocking<Item, RuntimeException> { Item(definer) }

        assertNotNull(expected)
        assertEquals(expected, unlocked { item.customContainerName })
    }

    fun testRecentLocationsBreadcrumbs() {
        val file = myFixture.configureByText("unlocked.ex", SOURCE)
        val definer = PsiTreeUtil.getParentOfType(file.findElementAt(SOURCE.indexOf("def ")), Call::class.java)!!
        val provider = Provider()

        assertEquals(true to "bar/0", unlocked { provider.acceptElement(definer) to provider.getElementInfo(definer) })
    }

    fun testTextOffsetOnTheEdt() {
        val variable = variableDeclaration()

        val unlockedAnswer = onLockFreeEdt { variable.textOffset }

        assertEquals(ReadAction.computeBlocking<Int, RuntimeException> { variable.textOffset }, unlockedAnswer)
    }

    fun testAcceptableNamedParentOnTheEdt() {
        val variable = variableDeclaration()
        val evaluator = TargetElementEvaluator()

        val unlockedAnswer = onLockFreeEdt { evaluator.isAcceptableNamedParent(variable) }

        assertEquals(
            ReadAction.computeBlocking<Boolean, RuntimeException> { evaluator.isAcceptableNamedParent(variable) },
            unlockedAnswer,
        )
    }

    fun testAcceptableReferencedElementOnTheEdt() {
        val variable = variableDeclaration()
        val evaluator = TargetElementEvaluator()

        val unlockedAnswer = onLockFreeEdt { evaluator.isAcceptableReferencedElement(variable, variable) }

        assertEquals(
            ReadAction.computeBlocking<ThreeState, RuntimeException> {
                evaluator.isAcceptableReferencedElement(variable, variable)
            },
            unlockedAnswer,
        )
    }

    fun testTargetCandidatesOnTheEdt() {
        val file = myFixture.configureByText("unlocked.ex", CALL_SOURCE)
        val reference = file.findReferenceAt(CALL_SOURCE.indexOf("baz()"))!!
        val evaluator = TargetElementEvaluator()

        val unlockedAnswer = onLockFreeEdt { evaluator.getTargetCandidates(reference) }

        assertEquals(
            ReadAction.computeBlocking<MutableCollection<PsiElement>?, RuntimeException> {
                evaluator.getTargetCandidates(reference)
            },
            unlockedAnswer,
        )
    }

    /** The debugger adds and removes breakpoints on a background thread that holds no lock. */
    fun testEexBreakpoints() {
        val file = myFixture.addFileToProject("lib/page.html.eex", "<%= 1 %>\n").virtualFile
        val messages = mutableListOf<String>()
        val runProfile = double(RunProfile::class.java, Debuggable::class.java) { method, _ ->
            if (method == "getProject") project else null
        } as RunProfile
        val session = double(XDebugSession::class.java) { method, arguments ->
            when (method) {
                "getProject" -> project
                "getRunProfile" -> runProfile
                "reportMessage" -> messages.add(arguments[0] as String).let { null }
                else -> null
            }
        } as XDebugSession
        val position = XDebuggerUtil.getInstance().createPosition(file, 0)
        @Suppress("UNCHECKED_CAST")
        val breakpoint = double(XLineBreakpoint::class.java) { method, _ ->
            if (method == "getSourcePosition") position else null
        } as XLineBreakpoint<Properties>
        val process = Process(session, ExecutionEnvironment())

        unlocked {
            process.addBreakpoint(breakpoint)
            process.removeBreakpoint(breakpoint)
        }

        // No compiled module lists the template, so adding it reports that after looking.
        assertTrue(messages.toString(), messages.single().startsWith("Unable to determine module"))
    }

    /** An instance of [interfaces] that answers each call by its name, and is itself for `equals` and `hashCode`. */
    private fun double(vararg interfaces: Class<*>, answer: (method: String, arguments: Array<out Any?>) -> Any?): Any =
        Proxy.newProxyInstance(javaClass.classLoader, interfaces) { proxy, method, arguments ->
            when (method.name) {
                "equals" -> proxy === arguments[0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> interfaces.first().simpleName
                else -> answer(method.name, arguments.orEmpty())
            }
        }

    private fun variableDeclaration(): Call {
        val file = myFixture.configureByText("unlocked.ex", VARIABLE_SOURCE)

        return PsiTreeUtil.getParentOfType(file.findElementAt(VARIABLE_SOURCE.indexOf("x = 1")), Call::class.java)!!
    }

    private fun aliasAt(text: String, word: String): PsiElement {
        myFixture.configureByText("unlocked.ex", text)

        return PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(text.indexOf(word)), QualifiableAlias::class.java)!!
    }

    /** [call] on a pooled thread, as the platform makes it, with no read action. */
    private fun <T> unlocked(call: () -> T): T =
        // The platform's pooled thread logs what [call] throws and answers `null`.
        onPooledThread { runCatching(call) }.getOrThrow()

    /** [call] on the EDT holding no lock, as a raw Swing event runs. */
    private fun <T> onLockFreeEdt(call: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeLater {
            result = runCatching {
                check(!ApplicationManager.getApplication().isReadAccessAllowed) { "the EDT holds a lock" }
                call()
            }
        }
        // It lets the test's write-intent lock go while it dispatches, so the event runs without one.
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        return result!!.getOrThrow()
    }

    private companion object {
        const val SOURCE = "defmodule Foo do\n  def bar, do: 1\nend\n"

        const val VARIABLE_SOURCE = "defmodule Foo do\n  def bar do\n    x = 1\n    x\n  end\nend\n"
        const val CALL_SOURCE = "defmodule Foo do\n  def bar do\n    baz()\n  end\n\n  def baz, do: 1\nend\n"

        /** Finding its name reads the keys before `do:`. */
        const val KEYWORD_MODULE = "defmodule Foo, other: 1, do: (def bar, do: 1)\n"
    }
}
