package org.elixir_lang.psi.stub.index

import com.intellij.psi.stubs.StringStubIndexExtension
import com.intellij.psi.stubs.StubIndexKey
import org.elixir_lang.psi.call.Call

/** The `use`, `require`, `import` and `@before_compile` calls, by the index name of each module they name. */
internal class InjectorTarget : StringStubIndexExtension<Call>() {
    override fun getKey(): StubIndexKey<String, Call> = KEY

    companion object {
        @JvmField
        val KEY = StubIndexKey.createIndexKey<String, Call>("elixir.injector.target")
    }
}
