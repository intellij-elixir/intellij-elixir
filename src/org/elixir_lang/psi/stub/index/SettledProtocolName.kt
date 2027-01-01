package org.elixir_lang.psi.stub.index

import com.intellij.psi.stubs.StringStubIndexExtension
import com.intellij.psi.stubs.StubIndexKey
import org.elixir_lang.psi.NamedElement

val SETTLED_PROTOCOL_NAME: StubIndexKey<String, NamedElement> = StubIndexKey.createIndexKey("elixir.settled_protocol.name")

/** No module's name: the text settles no protocol. */
const val NO_SETTLED_PROTOCOL = "?"

/** Keys: the protocol the text of a `defimpl`'s file settles, or [NO_SETTLED_PROTOCOL]. Values: the `defimpl`. */
class SettledProtocolName : StringStubIndexExtension<NamedElement>() {
    override fun getKey(): StubIndexKey<String, NamedElement> = SETTLED_PROTOCOL_NAME
}
