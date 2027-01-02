package org.elixir_lang.declaration

import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.expander.LegSdk

/** Base class for tests that pin the walk's answers with Run the expander off, whatever the run's default, unless a test turns it on. */
abstract class ExpanderSettingTestCase : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        disableExpander(testRootDisposable)
    }

    /** Run the expander on, with the leg's SDK as the module's, so the expansion answers rather than the name index. */
    protected fun expanderOn() {
        enableExpander(module, testRootDisposable)
    }

    /** [test], run with the expander on ([expanderOn]). */
    protected fun withTheExpanderOn(test: () -> Unit) {
        expanderOn()
        test()
    }

    /**
     * [test], run with the expander off and the leg's SDK as the module's, as [expanderOn] has it, so both settings read
     * the same modules.
     */
    protected fun onTheWalk(test: () -> Unit) {
        LegSdk.heldUntil(module, testRootDisposable)
        test()
    }

    /** [test], off the EDT as autopopup needs, with the expander on, which is set on the EDT. */
    protected fun expanderOnOffTheEdt(test: () -> Unit) {
        runInEdtAndWait { expanderOn() }
        test()
    }

    /** [test], off the EDT as autopopup needs, on the walk with the leg's SDK, which is held on the EDT. */
    protected fun onTheWalkOffTheEdt(test: () -> Unit) {
        runInEdtAndWait { LegSdk.heldUntil(module, testRootDisposable) }
        test()
    }
}
