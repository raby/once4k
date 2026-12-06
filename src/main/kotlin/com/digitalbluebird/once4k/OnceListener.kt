package com.digitalbluebird.once4k

/** What happened when [Once.execute] was called for a key, as reported to a [OnceListener]. */
public enum class OnceEvent {
    /** This caller claimed the key, ran the action, and stored its result. */
    RAN,

    /** This caller claimed the key, but the action threw; the key was released for a later retry. */
    FAILED,

    /** The key was already done: its stored result was returned without running the action. */
    REPLAYED,

    /** Another caller was running the action; this caller waited and received that caller's result. */
    SHARED,

    /**
     * Another caller held the key but released it (its action failed, or its claim lapsed), or the wait
     * timed out; this caller goes round again and may claim the key itself (a takeover). Not terminal:
     * one [Once.execute] call reports it zero or more times, then one of the events above.
     */
    RETRIED,
}

/**
 * Observes [Once] executions, for metrics or logging. [onEvent] gets the [OnceEvent] and, for [OnceEvent.RAN]
 * and [OnceEvent.FAILED], how long the action took in nanoseconds (0 for the others). It is called on the
 * executing thread, so keep it quick; an exception it throws is swallowed rather than failing the call.
 * The key is deliberately not passed: keys are unbounded and may carry identifiers, so they make poor
 * metric tags. See `MicrometerOnceListener` for a Micrometer binding.
 */
public fun interface OnceListener {
    public fun onEvent(event: OnceEvent, actionNanos: Long)

    public companion object {
        /** A listener that does nothing: the default. */
        @JvmField
        public val NONE: OnceListener = OnceListener { _, _ -> }
    }
}
