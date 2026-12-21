package org.elixir_lang.declaration

/** Whether a module defines a struct, and its fields, as a [CandidateSource] can say. */
sealed interface DefinedStruct {
    /** The struct's fields, `__struct__` left out; `null` where there is no struct or it can't be said. */
    val fields: Set<String>?

    /** A struct that is no exception. */
    data class Struct(override val fields: Set<String>) : DefinedStruct

    /** An exception's struct. */
    data class Exception(override val fields: Set<String>) : DefinedStruct

    /** The module defines no struct. */
    data object NotStruct : DefinedStruct {
        override val fields: Set<String>? get() = null
    }

    /** The source can't say. */
    data object Unknown : DefinedStruct {
        override val fields: Set<String>? get() = null
    }

    companion object {
        /** The struct with [fields]: an exception's where `defexception` put `__exception__` among them. */
        fun of(fields: Set<String>): DefinedStruct =
            if ("__exception__" in fields) Exception(fields) else Struct(fields)
    }
}
