package org.elixir_lang.sdk.erlang_dependent

/** How an Elixir SDK stores the Erlang SDK it is paired with, read alike by the IDE and the build. */
object ErlangPairing {
    const val NAME_ATTRIBUTE = "erlang-sdk-name"
    const val HOME_PATH_ATTRIBUTE = "erlang-sdk-home-path"

    /** The Erlang SDK name a pairing stores, or `null` for none. A blank name names nothing, so it counts as none. */
    @JvmStatic
    fun storedName(name: String?): String? = name?.takeIf { it.isNotBlank() }

    /**
     * The Erlang home a pairing stores, or `null` for a legacy pairing, stored before the home was, which only names its
     * Erlang SDK. A blank home is stored for an Erlang SDK with no home, and pairs by nothing, so it counts as none.
     */
    @JvmStatic
    fun storedHome(homePath: String?): String? = homePath?.takeIf { it.isNotBlank() }
}
