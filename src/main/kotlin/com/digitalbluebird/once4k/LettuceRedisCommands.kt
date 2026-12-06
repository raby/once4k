package com.digitalbluebird.once4k

import io.lettuce.core.ScriptOutputType
import io.lettuce.core.SetArgs
import io.lettuce.core.api.sync.RedisCommands as LettuceSyncCommands

/**
 * A [RedisCommands] backed by Lettuce's synchronous API: pass `connection.sync()` from a
 * `RedisClient` (or a cluster connection's `sync()`) using `String` keys and values.
 *
 * ```
 * val connection = RedisClient.create("redis://localhost:6379").connect()
 * val store = RedisStore(LettuceRedisCommands(connection.sync()))
 * ```
 *
 * Lettuce is a `compileOnly` dependency of once4k, like Jedis: add `io.lettuce:lettuce-core` to your
 * build to use this adapter. The compare-and-set and compare-and-delete run the same Lua scripts as
 * [JedisRedisCommands], so the two clients behave identically.
 */
public class LettuceRedisCommands(private val redis: LettuceSyncCommands<String, String>) : RedisCommands {
    override fun setIfAbsent(key: String, value: String, ttlMillis: Long): Boolean =
        redis.set(key, value, args(ttlMillis).nx()) != null // "OK" when set, null when NX blocked it

    override fun set(key: String, value: String, ttlMillis: Long) {
        redis.set(key, value, args(ttlMillis))
    }

    override fun get(key: String): String? = redis.get(key)

    override fun delete(key: String) {
        redis.del(key)
    }

    override fun compareAndSet(key: String, expected: String, value: String, ttlMillis: Long): Boolean =
        redis.eval<Long>(RedisScripts.COMPARE_AND_SET, ScriptOutputType.INTEGER, arrayOf(key), expected, value, ttlMillis.toString()) == 1L

    override fun compareAndDelete(key: String, expected: String): Boolean =
        redis.eval<Long>(RedisScripts.COMPARE_AND_DELETE, ScriptOutputType.INTEGER, arrayOf(key), expected) == 1L

    private fun args(ttlMillis: Long): SetArgs = SetArgs().also { if (ttlMillis > 0) it.px(ttlMillis) }
}
