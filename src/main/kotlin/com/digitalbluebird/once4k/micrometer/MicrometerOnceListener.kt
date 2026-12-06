package com.digitalbluebird.once4k.micrometer

import com.digitalbluebird.once4k.OnceEvent
import com.digitalbluebird.once4k.OnceListener
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.Timer
import java.util.concurrent.TimeUnit

/**
 * Records [com.digitalbluebird.once4k.Once] executions in Micrometer:
 *
 * - `once4k.executions` (counter), tagged `outcome`: `ran`, `failed`, `replayed`, `shared` or `retried`
 *   (see [OnceEvent]). The replay rate, `replayed / (ran + replayed + shared)`, is how often a duplicate
 *   request was absorbed; `retried` counts takeovers of released or lapsed claims.
 * - `once4k.action` (timer), tagged `outcome` `ran` or `failed`: how long the actions themselves took.
 *
 * ```
 * val once = Once(store, MicrometerOnceListener(meterRegistry))
 * ```
 *
 * Micrometer is a `compileOnly` dependency of once4k; with Spring Boot and a `MeterRegistry`, the
 * auto-configuration wires this listener itself. [prefix] renames both meters; [tags] are added to every
 * meter (for example the service or store name). Keys are never used as tags.
 */
public class MicrometerOnceListener @JvmOverloads constructor(
    registry: MeterRegistry,
    prefix: String = "once4k",
    tags: Iterable<Tag> = emptyList(),
) : OnceListener {

    private val counters: Map<OnceEvent, Counter> = OnceEvent.entries.associateWith { event ->
        Counter.builder("$prefix.executions")
            .description("once4k executions, by outcome")
            .tags(tags)
            .tag("outcome", event.name.lowercase())
            .register(registry)
    }

    private val timers: Map<OnceEvent, Timer> = listOf(OnceEvent.RAN, OnceEvent.FAILED).associateWith { event ->
        Timer.builder("$prefix.action")
            .description("Time spent running once4k actions, by outcome")
            .tags(tags)
            .tag("outcome", event.name.lowercase())
            .register(registry)
    }

    override fun onEvent(event: OnceEvent, actionNanos: Long) {
        counters.getValue(event).increment()
        timers[event]?.record(actionNanos, TimeUnit.NANOSECONDS)
    }
}
