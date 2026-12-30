package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.expander.interpreter.ANY_STRUCT
import org.elixir_lang.expander.interpreter.ProtocolCaller
import org.elixir_lang.expander.interpreter.UnknownValue
import org.elixir_lang.expander.interpreter.completed
import org.elixir_lang.expander.interpreter.unknownOf

/** The application environment a default build of the project sees: its own configuration, and no extra flags. */
internal fun interface AppEnv {
    /** [app]'s [key]; [app] is atom text. */
    fun of(app: String, key: OtpErlangObject): AppEnvValue

    /** What every app's env may hold. */
    fun values(): List<OtpErlangObject> = listOf(ANY_STRUCT)

    companion object {
        /**
         * The env in which a key a counted config file sets ([configured]) isn't known, nor is any other key of an app
         * a setting that can't be read may set ([unread]), else a key the app's `.app` declares is its term, else the
         * key is unset, where [declaration] says what the project declares of the app.
         */
        fun of(
            configured: (app: String, key: OtpErlangObject) -> Boolean,
            unread: (app: String) -> Boolean,
            declaration: (app: String) -> AppDeclaration,
        ): AppEnv =
            AppEnv { app, key ->
                when {
                    configured(app, key) -> AppEnvValue.Configured(ANY_STRUCT)
                    unread(app) -> AppEnvValue.Unreadable(ANY_STRUCT)
                    else -> declared(declaration(app), key)
                }
            }

        /** What an app's `.app` file may set: a function, and no struct of a module the project compiles. */
        val APP_FILE_VALUE: UnknownValue = unknownOf(listOf(ProtocolCaller))

        /** What the env answers for a key a config table answers with [table], and [declared] where that leaves it to the app's `.app`. */
        fun of(table: AppEnvValue?, declared: () -> AppEnvValue): AppEnvValue =
            when (table) {
                null -> declared()
                is AppEnvValue.Configured -> AppEnvValue.Configured(completed(table.value) { held(declared()) })
                is AppEnvValue.Unreadable -> AppEnvValue.Unreadable(completed(table.value) { held(declared()) })
                is AppEnvValue.Declared, AppEnvValue.Unset -> table
            }

        /** What a key answered with [value] may hold. */
        private fun held(value: AppEnvValue): List<OtpErlangObject> =
            when (value) {
                is AppEnvValue.Configured -> listOf(value.value)
                is AppEnvValue.Unreadable -> listOf(value.value)
                is AppEnvValue.Declared -> listOf(value.term)
                AppEnvValue.Unset -> emptyList()
            }

        /** What [declaration] answers for [key]. */
        fun declared(declaration: AppDeclaration, key: OtpErlangObject): AppEnvValue =
            when (declaration) {
                is AppDeclaration.Read -> declaration.appFile.env[key]?.let(AppEnvValue::Declared) ?: AppEnvValue.Unset
                AppDeclaration.Absent -> AppEnvValue.Unset
                AppDeclaration.Unknown -> AppEnvValue.Unreadable(APP_FILE_VALUE)
            }
    }
}

/** What the project declares of an app: the `.app` file Elixir loads for it, that it isn't loaded, or neither is known. */
internal sealed interface AppDeclaration {
    /** The app's `.app` file, as every copy Elixir may load agrees. */
    data class Read(val appFile: AppFile) : AppDeclaration

    /** Not loaded when the asker compiles: nothing names it, or it is the app being compiled. */
    data object Absent : AppDeclaration

    /** A copy can't be read or names another app, copies differ, or the project may have the app without a copy yet. */
    data object Unknown : AppDeclaration
}

internal sealed class AppEnvValue {
    /**
     * The key may be set to a value not known here: the config table sets it to one, a config file sets it and no table
     * answers, or the read is made while config runs, in dumb mode, or in a build that fails. [value] is what it may be.
     */
    data class Configured(val value: UnknownValue) : AppEnvValue()

    /** The key's value is [term], from the config table, the app's `.app`, or Mix around the compile. */
    data class Declared(val term: OtpErlangObject) : AppEnvValue()

    /** Nothing sets the key, or the app isn't loaded when the asker compiles. */
    data object Unset : AppEnvValue()

    /**
     * Whether the key is set isn't known: a config setting of the app, or the app's `.app`, can't be read, or a config read
     * wrote the app, whose env is what loading it makes of the write. [value] is what it may be.
     */
    data class Unreadable(val value: UnknownValue) : AppEnvValue()
}
