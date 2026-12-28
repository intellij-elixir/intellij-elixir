package org.elixir_lang.declaration

/** Whether a module defines a struct, and its fields, as a [CandidateSource] can say. */
sealed interface DefinedStruct {
    /**
     * The struct's fields in `defstruct` order, where the source knows it, `__struct__` left out; `null` where there is
     * no struct or it can't be said.
     */
    val fields: List<StructField>?

    /** A struct that is no exception. */
    data class Struct(override val fields: List<StructField>) : DefinedStruct

    /** An exception's struct. */
    data class Exception(override val fields: List<StructField>) : DefinedStruct

    /** The module defines no struct. */
    data object NotStruct : DefinedStruct {
        override val fields: List<StructField>? get() = null
    }

    /** The source can't say. */
    data object Unknown : DefinedStruct {
        override val fields: List<StructField>? get() = null
    }

    companion object {
        /** The field `defexception` adds to those written for it. */
        const val EXCEPTION_FIELD = "__exception__"

        /** Those of a struct's [fields] a display lists: all but [EXCEPTION_FIELD], as Elixir's own `Inspect` leaves it out. */
        fun shown(fields: List<StructField>): List<StructField> = fields.filter { it.name != EXCEPTION_FIELD }

        /** The struct with [fields]: an exception's where `defexception` put [EXCEPTION_FIELD] among them. */
        fun of(fields: List<StructField>): DefinedStruct =
            if (fields.any { it.name == EXCEPTION_FIELD }) Exception(fields) else Struct(fields)
    }
}
