package org.elixir_lang.psi.impl.call

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.expander.mirrorOf
import org.elixir_lang.psi.call.Call
import java.io.File

class NameOnlyMirrorTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/beam/decompiler"

    /** As a compiled module's names are read from its decompiled `defmodule`. */
    fun testDecompiledMirrorIsNameOnly() {
        val mirror = mirrorOf(project, File(testDataPath, "Elixir.RabbitMq.Handler.beam"))!!

        val defmodule = PsiTreeUtil
            .findChildrenOfType(mirror, Call::class.java)
            .first { it.functionName() == "defmodule" }

        assertTrue(nameOnly(defmodule))
    }
}
