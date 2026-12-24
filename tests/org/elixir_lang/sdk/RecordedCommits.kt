package org.elixir_lang.sdk

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.Sdk

/** The outermost write action, by number, that each commit to one of [sdks] lands in, until [disposable] is disposed. */
internal class RecordedCommits(sdks: List<Sdk>, disposable: Disposable) {
    private var depth = 0
    private var writeAction = 0

    /** One entry per commit, in order. */
    val writeActions = mutableListOf<Int>()

    init {
        ApplicationManager.getApplication().addApplicationListener(
            object : ApplicationListener {
                override fun writeActionStarted(action: Any) {
                    if (depth++ == 0) writeAction++
                }

                override fun writeActionFinished(action: Any) {
                    depth--
                }
            },
            disposable,
        )
        for (sdk in sdks) sdk.rootProvider.addRootSetChangedListener({ writeActions += writeAction }, disposable)
    }
}
