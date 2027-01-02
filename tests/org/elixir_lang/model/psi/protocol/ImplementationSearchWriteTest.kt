package org.elixir_lang.model.psi.protocol

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ex.ApplicationManagerEx
import com.intellij.openapi.progress.StandardProgressIndicator
import com.intellij.openapi.progress.util.AbstractProgressIndicatorBase
import com.intellij.openapi.util.Computable
import com.intellij.psi.PsiElement
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.Processor
import com.intellij.util.Query
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.expander.whileCheckingIndicators
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.read
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** Go to Implementation in the background makes no write wait for the whole search, and gives each implementation once. */
class ImplementationSearchWriteTest : PlatformTestCase() {
    fun testAWriteAskedForWhileAResultIsHandedOnRunsBeforeTheNext() = eachExpander(module, testRootDisposable) {
        assertEvents("found", WRITE, "found") { search, found, write ->
            search.forEach(Processor { implementation ->
                found(implementation)
                write()
                true
            })
        }
    }

    fun testAWriteAskedForDuringTheSearchRunsBeforeItEnds() = eachExpander(module, testRootDisposable) {
        assertEvents(WRITE, "found", "found") { search, found, write ->
            // A read action takes only a standard indicator.
            val indicator = object : AbstractProgressIndicatorBase(), StandardProgressIndicator {
                override fun isCanceled(): Boolean {
                    if (ApplicationManager.getApplication().isReadAccessAllowed) write()

                    return super.isCanceled()
                }
            }

            whileCheckingIndicators(indicator) {
                search.forEach(Processor { implementation ->
                    found(implementation)
                    true
                })
            }
        }
    }

    /**
     * The order in which [run], on a background thread, finds the protocol's two implementations and the write it asks for
     * once, going on when that waits for it, runs; each implementation is found once.
     */
    private fun assertEvents(
        vararg expected: String,
        run: (search: Query<PsiElement>, found: (PsiElement) -> Unit, write: () -> Unit) -> Unit,
    ) {
        val protocol = PsiTreeUtil.findChildrenOfType(myFixture.configureByText("size.ex", TEXT), Call::class.java).single(Protocol::`is`)
        val events = Collections.synchronizedList(ArrayList<String>())
        // Set before the write is asked for: the EDT checks the search's indicator too while the write waits.
        val asked = AtomicBoolean()
        val wrote = CompletableFuture<Unit>()

        onPooledThread(HANG_LIMIT.inWholeMilliseconds) {
            run(
                read { DefinitionsScopedSearch.search(protocol) },
                { events += it.text.lineSequence().first() },
                { if (asked.compareAndSet(false, true)) askForAWrite(wrote) { events += WRITE } },
            )
        }
        assertTrue("no write was asked for", asked.get())
        PlatformTestUtil.waitForFuture(wrote)

        assertEquals("$events", expected.toList(), events.map { if (it == WRITE) it else "found" })
        assertEquals(IMPLEMENTATIONS, events.filter { it != WRITE }.sorted())
    }

    /**
     * Asks for a write action that runs [action] on the EDT, as typing does, and then completes [wrote]; returns once it lets
     * no new read action start before it.
     */
    private fun askForAWrite(wrote: CompletableFuture<Unit>, action: () -> Unit) {
        val application = ApplicationManagerEx.getApplicationEx()
        application.invokeLater({ wrote.complete(application.runWriteAction(Computable(action))) }, ModalityState.any())
        val deadline = System.nanoTime() + HANG_LIMIT.inWholeNanoseconds

        // Asked on another thread, as this one may be reading.
        while (application.executeOnPooledThread(Callable { application.tryRunReadAction {} }).get()) {
            assertTrue("the write never came", System.nanoTime() < deadline)
            Thread.sleep(1)
        }
    }

    private companion object {
        const val WRITE = "write"
        val IMPLEMENTATIONS = listOf("defimpl Size, for: Integer do", "defimpl Size, for: List do")
        val TEXT = "defprotocol Size do\n  def size(data)\nend\n\n" +
            IMPLEMENTATIONS.joinToString("\n") { "$it\n  def size(_), do: 1\nend\n" }
    }
}
