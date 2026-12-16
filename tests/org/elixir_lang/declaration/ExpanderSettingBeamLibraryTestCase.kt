package org.elixir_lang.declaration

import org.elixir_lang.beam.BeamLibraryTestCase

/** A [BeamLibraryTestCase] that pins the walk's answers with Run the expander off, whatever the run's default, as [ExpanderSettingTestCase] does. */
abstract class ExpanderSettingBeamLibraryTestCase : BeamLibraryTestCase() {
    override fun setUp() {
        super.setUp()
        expanderSwitch(false, testRootDisposable)
        disableExpander(testRootDisposable)
    }

    /** [test], run with the expander on and the leg's SDK as the module's. */
    protected fun withTheExpanderOn(test: () -> Unit) {
        enableExpander(module, testRootDisposable)
        test()
    }
}
