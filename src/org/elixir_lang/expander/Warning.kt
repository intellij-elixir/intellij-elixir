package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.NameArity
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.declaration.InvalidImport as ImportKey

/**
 * A warning the run recorded, with whether the code that reported it may run any number of times, or never
 * ([Run.joinsOnly]), so Elixir may report it any number of times, or never.
 */
internal data class Recorded(val warning: Warning, val joinsOnly: Boolean)

/** A warning Elixir reports as it expands a module. It changes nothing about the expansion. */
internal sealed interface Warning {
    /** The call that is warned of. */
    val at: ElixirAst

    /**
     * A call of a function or macro its module marks `@deprecated`: `elixir_dispatch:check_deprecated/6`'s warning.
     *
     * @property reason the attribute's text
     */
    data class Deprecated(
        override val at: ElixirAst,
        val module: String,
        val name: String,
        val arity: Int,
        val reason: String,
    ) : Warning

    /** A call of `Application.get_env/fetch_env/fetch_env!` in a module body, where `compile_env` is meant. */
    data class CompileEnv(override val at: ElixirAst, val name: String, val arity: Int) : Warning

    /**
     * An `IO.warn/1,2` a macro made as it ran, at the macro call: its message, and its stacktrace as given, `null` for
     * `IO.warn/1`, which Elixir gives the caller's.
     */
    data class Emitted(override val at: ElixirAst, val message: String, val stacktrace: OtpErlangObject?) : Warning

    /** An `import`'s `only:` key, [key], that names nothing its module lets it import: `invalid_import`. */
    data class InvalidImport(override val at: ElixirAst, val key: ImportKey) : Warning {
        constructor(at: ElixirAst, module: String, nameArity: NameArity) : this(at, ImportKey(module, nameArity))
    }
}
