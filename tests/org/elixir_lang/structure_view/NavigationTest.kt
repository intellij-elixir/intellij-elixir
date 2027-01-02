package org.elixir_lang.structure_view

import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.util.treeView.smartTree.TreeElementWrapper
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.platform.ide.navigation.NavigationOptions
import com.intellij.platform.ide.navigation.NavigationService
import com.intellij.pom.Navigatable
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.future.asCompletableFuture
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.junit.hangDump
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.structure_view.element.CallDefinition
import org.elixir_lang.structure_view.element.CallDefinitionClause
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.EExFunctionFrom
import org.elixir_lang.util.ElixirCoroutineService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

/**
 * Activating a structure view element opens its target at the target's offset, by each route the platform takes:
 * the tree's wrapper node, which forwards to the element's `navigate(boolean)`, that method called directly, as the
 * File Structure popup's backend does, and the element's `navigationRequest()` handed to the navigation service.
 */
class NavigationTest : LightTestCase() {
    private lateinit var model: Model

    private fun elements(): List<StructureViewTreeElement> {
        val found = mutableListOf<StructureViewTreeElement>()

        fun walk(element: StructureViewTreeElement) {
            found.add(element)

            for (child in element.children) {
                if (child is StructureViewTreeElement) walk(child)
            }
        }

        model = Model(myFixture.file as ElixirFile, null)
        walk(model.root)

        return found
    }

    private enum class Route { WRAPPER_NODE, DIRECT, NAVIGATION_SERVICE }

    private fun navigate(element: StructureViewTreeElement, route: Route) {
        bounded("${element.javaClass.simpleName} by $route") { onJob ->
            when (route) {
                Route.WRAPPER_NODE -> TreeElementWrapper(project, element, model).navigate(true)
                Route.DIRECT -> (element as Navigatable).navigate(true)
                // Not under modal progress: from 2026.3 the previous route's navigation can still be finishing on the
                // EDT at NON_MODAL, which a modal loop never runs, and the service queues this request behind it.
                Route.NAVIGATION_SERVICE -> {
                    val navigation = project.service<ElixirCoroutineService>().scope.async {
                        val request = readAction { (element as Navigatable).navigationRequest() }

                        project.service<NavigationService>().navigate(request!!, NavigationOptions.defaultOptions())
                    }

                    onJob(navigation)
                    PlatformTestUtil.waitForFuture(navigation.asCompletableFuture())
                }
            }
        }
    }

    /**
     * Runs [route], and if it has not returned after [ROUTE_TIMEOUT] prints the coroutines and threads to stderr, which
     * the test report keeps even when the run is killed, then cancels the job [route] registered, so that a route
     * waiting in a coroutine returns and the test fails with the dump.
     */
    private fun bounded(description: String, route: (onJob: (Job) -> Unit) -> Unit) {
        val dump = AtomicReference<String>()
        val job = AtomicReference<Job>()
        val watchdog = AppExecutorUtil.getAppScheduledExecutorService().schedule(
            {
                val message = "Navigating $description did not return within $ROUTE_TIMEOUT\n\n${hangDump()}"

                dump.set(message)
                System.err.println(message)
                job.get()?.cancel()
            },
            ROUTE_TIMEOUT.inWholeMilliseconds,
            TimeUnit.MILLISECONDS
        )

        try {
            route(job::set)
        } catch (e: Throwable) {
            throw AssertionError(dump.get() ?: throw e, e)
        } finally {
            watchdog.cancel(false)
        }

        dump.get()?.let { throw AssertionError(it) }
    }

    private fun assertNavigatesTo(element: StructureViewTreeElement, target: PsiElement) {
        for (route in Route.entries) {
            // Start somewhere else so that arriving at the target is a change.
            myFixture.editor.caretModel.moveToOffset(0)

            navigate(element, route)

            // From 2026.3 the platform opens the editor on a coroutine.
            PlatformTestUtil.waitWithEventsDispatching(
                "${element.javaClass.simpleName} must navigate by $route to the offset of its target",
                { FileEditorManager.getInstance(project).selectedTextEditor?.caretModel?.offset == target.textOffset },
                HANG_LIMIT.inWholeSeconds.toInt()
            )
        }
    }

    fun testACallDefinitionClauseNavigatesToItsCall() {
        myFixture.configureByText(
            "clause_navigation.ex",
            "defmodule M do\n  def first(a), do: a\n\n  def second(b), do: b\nend\n"
        )

        val clauses = elements().filterIsInstance<CallDefinitionClause>()

        assertEquals(2, clauses.size)

        for (clause in clauses) {
            assertNavigatesTo(clause, clause.value as PsiElement)
        }
    }

    fun testACallDefinitionNavigatesToItsFirstClause() {
        myFixture.configureByText(
            "definition_navigation.ex",
            "defmodule M do\n  def first(a), do: a\n\n  def second(b), do: b\n  def second(b, c), do: {b, c}\n\n" +
                "  def second(:last), do: :last\nend\n"
        )

        val definitions = elements().filterIsInstance<CallDefinition>()

        assertEquals(3, definitions.size)

        for (definition in definitions) {
            val firstClause = definition.children.filterIsInstance<CallDefinitionClause>().first()

            assertNavigatesTo(definition, firstClause.value as PsiElement)
        }
    }

    fun testADelegatedFunctionNavigatesToItsHead() {
        myFixture.configureByText(
            "delegation_navigation.ex",
            "defmodule M do\n  defdelegate first(a, b \\\\ 1), to: N\n  defdelegate second, to: N\nend\n"
        )

        // each is in the module and under its `defdelegate`
        val definitions = elements().filterIsInstance<CallDefinition>().distinct()

        assertEquals(listOf("first/1", "first/2", "second/0"), definitions.map { it.name })

        for (definition in definitions) {
            val head = definition.children.filterIsInstance<CallDefinitionHead>().single()

            assertTrue(definition.name, definition.canNavigate() && definition.canNavigateToSource())
            assertNavigatesTo(definition, head.value as PsiElement)
        }
    }

    fun testAFunctionWithOnlyASpecificationDoesNotNavigate() {
        myFixture.configureByText("only_specification.ex", "defmodule M do\n  @spec first(term) :: term\nend\n")

        val definition = elements().filterIsInstance<CallDefinition>().single()

        assertFalse(definition.canNavigate() || definition.canNavigateToSource())
    }

    fun testASpecificationNavigatesToTheNameItUnquotes() {
        myFixture.configureByText(
            "specification_navigation.ex",
            "defmodule M do\n  @spec unquote(:first)(term) :: term\n  def first(a), do: a\nend\n"
        )

        val specification = elements().filterIsInstance<CallDefinitionSpecification>().single()

        assertNavigatesTo(specification, myFixture.file.findElementAt(myFixture.file.text.indexOf(":first"))!!)
    }

    fun testAnEExFunctionFromNavigatesToItsCall() {
        myFixture.configureByFiles("eex_host.ex", "eex.ex")

        val functionFroms = elements().filterIsInstance<EExFunctionFrom>()

        assertEquals(2, functionFroms.size)

        for (functionFrom in functionFroms) {
            assertNavigatesTo(functionFrom, functionFrom.call)
        }
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/structure_view/ex_unit"

    private companion object {
        val ROUTE_TIMEOUT = 30.seconds
    }
}
