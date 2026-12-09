package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.register
import org.elixir_lang.sdk.SdkFixtures.settle
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** The table an Erlang SDK's move is tested on, as [stage] registers it. */
internal class ErlangMoveTable(val e: Sdk, val f: Sdk, val p: Sdk, val p2: Sdk?, val u: Sdk, val r: Sdk) {
    val elixirs: List<Sdk> = listOfNotNull(p, p2, u, r)
    val oldP: String = p.name
    val oldR: String = r.name

    companion object {
        const val WORK = "work"

        /**
         * E, of [erlangType], at [erlangA] and F at [erlangB], each with its code paths; on [elixirHome], P paired with E
         * under the plugin's name, P2, when [withP2], under that with ` (2)`, U paired with E as [WORK], and R paired with F
         * under the plugin's name, each set up for its pairing; all but U carry the plugin's marker, P only when [markP].
         */
        fun stage(
            elixirHome: String,
            erlangA: String,
            erlangB: String,
            withP2: Boolean,
            erlangType: SdkType = Type.instance,
            markP: Boolean = true,
        ): ErlangMoveTable {
            val e = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("E", erlangA, erlangType)))
            val f = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("F", erlangB)))
            fun elixir(name: String, erlang: Sdk, marked: Boolean): Sdk =
                SdkFixtures.commitPairing(register(SdkFixtures.elixirSdk(name, elixirHome)), erlang, namedByPlugin = marked)
                    .also(ElixirSdkPathConfigurator::configure)
            val pName = nameFor(elixirHome, erlangA)
            val p = elixir(pName, e, markP)
            val p2 = if (withP2) elixir("$pName (2)", e, marked = true) else null
            val u = elixir(WORK, e, marked = false)
            val r = elixir(nameFor(elixirHome, erlangB), f, marked = true)
            SdkFixtures.waitForRegistrationFills()
            settle()
            return ErlangMoveTable(e, f, p, p2, u, r)
        }

        /** The plugin's name for an Elixir SDK at [home] on the Erlang at [erlangHome]. */
        fun nameFor(home: String, erlangHome: String): String = ElixirSdkType.suggestSdkNameFromStore(home, erlangHome)
    }
}
