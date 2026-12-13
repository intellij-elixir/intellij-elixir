package org.elixir_lang.sdk.erlang

import org.elixir_lang.Icons
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

/** An Erlang SDK added on its own, as SDKs' + adds one: no Elixir SDK is asked for, and no dialog shows. */
class ErlangOnItsOwnTest : PlatformTestCase() {
    fun testTheTypeAnswersTheBeamIcon() {
        assertSame(Icons.BEAM_LANGUAGE, ErlangSdkType.instance.icon)
    }
}
