package org.elixir_lang.jps.shared;

/** What a start refused because the project is untrusted says. */
public final class BuildTrust {
    private BuildTrust() {
    }

    /** Why a start was refused. */
    public static final String REFUSAL = "Mix project is untrusted, so its task cannot be executed.";
}
