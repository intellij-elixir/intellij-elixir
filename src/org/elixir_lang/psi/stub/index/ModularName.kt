package org.elixir_lang.psi.stub.index

import com.intellij.psi.stubs.StringStubIndexExtension
import com.intellij.psi.stubs.StubIndexKey
import org.elixir_lang.psi.NamedElement

class ModularName : StringStubIndexExtension<NamedElement>() {
    override fun getVersion(): Int = super.getVersion() + VERSION

    override fun getKey(): StubIndexKey<String, NamedElement> = KEY

    companion object {
        @JvmField
        val KEY = StubIndexKey.createIndexKey<String, NamedElement>("elixir.modular.name")
    }
}

// 1 - Remove non-canonical names from being index
// 2 - `implementedProtocolName` added to `Deserialized`
// 3 - a `defimpl` is indexed under the module Elixir defines, its protocol and `for:` read through the aliases in scope
private const val VERSION = 3
