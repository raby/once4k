package com.digitalbluebird.once4k

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import com.digitalbluebird.once4k.micrometer.MicrometerOnceListener
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertFailsWith

class OnceListenerTest {

    private class Recording : OnceListener {
        val events = mutableListOf<OnceEvent>()
        val nanos = mutableListOf<Long>()
        override fun onEvent(event: OnceEvent, actionNanos: Long) {
            events += event
            nanos += actionNanos
        }
    }

    @Test
    fun `reports a run, then replays`() {
        val listener = Recording()
        val once = Once(InMemoryStore(), listener)
        once.execute("k") { Thread.sleep(5); "v" }
        once.execute("k") { "never" }
        assertThat(listener.events).containsExactly(OnceEvent.RAN, OnceEvent.REPLAYED)
        assertThat(listener.nanos[0]).isGreaterThan(TimeUnit.MILLISECONDS.toNanos(4))
        assertThat(listener.nanos[1]).isEqualTo(0L)
    }

    @Test
    fun `reports a failure, and the retry that runs`() {
        val listener = Recording()
        val once = Once(InMemoryStore(), listener)
        assertFailsWith<IllegalStateException> { once.execute<String>("k") { error("boom") } }
        once.execute("k") { "v" }
        assertThat(listener.events).containsExactly(OnceEvent.FAILED, OnceEvent.RAN)
    }

    @Test
    fun `a listener that throws does not break the call`() {
        val once = Once(InMemoryStore()) { _, _ -> throw IllegalStateException("broken listener") }
        assertThat(once.execute("k") { "v" }).isEqualTo("v")
        assertThat(once.execute("k") { "never" }).isEqualTo("v")
    }

    @Test
    fun `Micrometer counts outcomes and times actions, with the given tags`() {
        val registry = SimpleMeterRegistry()
        val once = Once(InMemoryStore(), MicrometerOnceListener(registry, tags = listOf(Tag.of("store", "memory"))))
        once.execute("a") { "v" }
        once.execute("a") { "v" }
        once.execute("a") { "v" }
        assertFailsWith<IllegalStateException> { once.execute<String>("b") { error("boom") } }

        fun count(outcome: String) =
            registry.get("once4k.executions").tag("outcome", outcome).tag("store", "memory").counter().count()
        assertThat(count("ran")).isEqualTo(1.0)
        assertThat(count("replayed")).isEqualTo(2.0)
        assertThat(count("failed")).isEqualTo(1.0)
        assertThat(count("shared")).isEqualTo(0.0) // registered up front, so dashboards see zeros
        assertThat(registry.get("once4k.action").tag("outcome", "ran").timer().count()).isEqualTo(1L)
        assertThat(registry.get("once4k.action").tag("outcome", "failed").timer().count()).isEqualTo(1L)
    }
}
