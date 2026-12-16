package org.elixir_lang.jps.builder;

public class LibraryNotFound extends Exception {
    public LibraryNotFound(String name) {
        super("library " + name + " not found");
    }

    protected LibraryNotFound(String message, Throwable cause) {
        super(message, cause);
    }
}
