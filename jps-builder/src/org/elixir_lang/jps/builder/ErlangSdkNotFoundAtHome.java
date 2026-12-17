package org.elixir_lang.jps.builder;

/** No SDK library is at the Erlang SDK home an Elixir SDK's pairing stores. */
public class ErlangSdkNotFoundAtHome extends LibraryNotFound {
    public ErlangSdkNotFoundAtHome(String home) {
        super("no Erlang SDK library at " + home, null);
    }
}
