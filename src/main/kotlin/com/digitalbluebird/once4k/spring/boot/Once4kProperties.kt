package com.digitalbluebird.once4k.spring.boot

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Settings for the once4k auto-configuration, under the `once4k` prefix.
 *
 * ```
 * once4k.store=jdbc                    # auto (default), memory, jdbc or redis
 * once4k.ttl=24h                       # how long a completed key replays its result
 * once4k.lease=5m                      # how long an unfinished claim holds its key (jdbc, redis)
 * once4k.jdbc.initialize-schema=false  # if a migration tool owns the table
 * once4k.redis.key-prefix=once4k:
 * once4k.metrics.enabled=true          # record executions in the MeterRegistry, if there is one
 * ```
 */
@ConfigurationProperties("once4k")
public class Once4kProperties {
    /** Which store to use. `auto` picks Redis, then JDBC, then in-memory, by what the app provides. */
    public var store: Store = Store.AUTO

    /** How long a completed key replays its stored result before the action may run again. */
    public var ttl: Duration = Duration.ofHours(24)

    /** How long an unfinished claim holds its key before another caller may take it over (jdbc, redis). */
    public var lease: Duration = Duration.ofMinutes(5)

    public val jdbc: Jdbc = Jdbc()

    public val redis: Redis = Redis()

    public val metrics: Metrics = Metrics()

    public class Jdbc {
        /**
         * Create the `idempotency_keys` table at startup if it does not exist (`CREATE TABLE IF NOT
         * EXISTS`). Turn off when a migration tool such as Flyway or Liquibase owns the schema.
         */
        public var initializeSchema: Boolean = true
    }

    public class Redis {
        /** Prefix for every Redis key once4k writes. */
        public var keyPrefix: String = "once4k:"
    }

    public class Metrics {
        /** Record executions in the app's Micrometer `MeterRegistry`, when there is one. */
        public var enabled: Boolean = true
    }

    /** The store choices. Binding rejects any other value, so a typo fails at startup. */
    public enum class Store { AUTO, MEMORY, JDBC, REDIS }
}
