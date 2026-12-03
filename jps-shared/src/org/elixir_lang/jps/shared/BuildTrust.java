package org.elixir_lang.jps.shared;

/** How the IDE tells the build process whether the project is trusted, and what a refused start says. */
public final class BuildTrust {
    private BuildTrust() {
    }

    /** The build process's system property: {@code true} only when the IDE trusts the project. */
    public static final String PROPERTY = "org.elixir_lang.project.trusted";

    /** Why a start was refused. */
    public static final String REFUSAL = "Mix project is untrusted, so its task cannot be executed.";
}
