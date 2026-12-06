package com.digitalbluebird.once4k

import java.util.concurrent.ConcurrentHashMap

/**
 * An in-memory [RedisCommands] that honours the semantics [RedisStore] relies on: atomic `SET NX`
 * (via [ConcurrentHashMap.putIfAbsent]) and `PX` expiry (via an injectable [clock]). It lets the
 * store's logic be tested without a live Redis; the Jedis adapter is the thin real binding.
 */
internal class FakeRedisCommands(private val clock: () -> Long = System::currentTimeMillis) : RedisCommands {
    private class Entry(val value: String, val expiresAt: Long)

    private val map = ConcurrentHashMap<String, Entry>()

    override fun setIfAbsent(key: String, value: String, ttlMillis: Long): Boolean {
        expireIfDue(key)
        return map.putIfAbsent(key, Entry(value, expiryAt(ttlMillis))) == null
    }

    override fun set(key: String, value: String, ttlMillis: Long) {
        map[key] = Entry(value, expiryAt(ttlMillis))
    }

    override fun get(key: String): String? {
        expireIfDue(key)
        return map[key]?.value
    }

    override fun delete(key: String) {
        map.remove(key)
    }

    override fun compareAndSet(key: String, expected: String, value: String, ttlMillis: Long): Boolean {
        expireIfDue(key)
        var set = false
        map.compute(key) { _, current -> // atomic per key in ConcurrentHashMap
            if (current != null && current.value == expected) {
                set = true
                Entry(value, expiryAt(ttlMillis))
            } else {
                current
            }
        }
        return set
    }

    override fun compareAndDelete(key: String, expected: String): Boolean {
        expireIfDue(key)
        var deleted = false
        map.compute(key) { _, current ->
            if (current != null && current.value == expected) {
                deleted = true
                null
            } else {
                current
            }
        }
        return deleted
    }

    private fun expiryAt(ttlMillis: Long) = if (ttlMillis > 0) clock() + ttlMillis else Long.MAX_VALUE

    private fun expireIfDue(key: String) {
        val entry = map[key] ?: return
        if (clock() >= entry.expiresAt) map.remove(key, entry)
    }
}
