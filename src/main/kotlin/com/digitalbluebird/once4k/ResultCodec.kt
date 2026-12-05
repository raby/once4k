package com.digitalbluebird.once4k

/**
 * Turns an action's result into text for a store that keeps results as text ([JdbcStore],
 * [RedisStore]), and back. Their default handles only `String` and `null` results; supply a codec to
 * replay richer results, such as JSON from your own Jackson mapper. [InMemoryStore] keeps the result
 * object itself and needs no codec.
 *
 * [decode] must return a value of the type the action returned, because [Once.execute] casts the
 * stored result back to the caller's type. A JSON codec therefore records the result's class next to
 * the JSON (see the README for a ready-made Jackson example).
 *
 * With the Spring Boot auto-configuration, define a `ResultCodec` bean and the JDBC or Redis store
 * uses it.
 */
public interface ResultCodec {
    /** The text to store for [result], or `null` for a `null` result. */
    public fun encode(result: Any?): String?

    /** The result that [encode] turned into [stored]. */
    public fun decode(stored: String?): Any?
}
