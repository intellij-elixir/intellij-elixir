package threading

/**
 * The threading annotations one instrumenting pass turns into checks. A pass inserts one check per method, for the
 * last annotation it claims, so a method's `@RequiresReadLock` and its other annotation are checked by different
 * passes.
 */
enum class ThreadingChecks {
    /** `@RequiresReadLock`, whose check logs an error and never throws. */
    READ_LOCK,

    /** Every other threading annotation, each of whose checks throws. */
    THROWING,
}
