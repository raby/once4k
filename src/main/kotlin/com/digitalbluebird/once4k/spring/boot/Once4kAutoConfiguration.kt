package com.digitalbluebird.once4k.spring.boot

import com.digitalbluebird.once4k.IdempotencyStore
import com.digitalbluebird.once4k.InMemoryStore
import com.digitalbluebird.once4k.JdbcStore
import com.digitalbluebird.once4k.JedisRedisCommands
import com.digitalbluebird.once4k.Once
import com.digitalbluebird.once4k.OnceListener
import com.digitalbluebird.once4k.micrometer.MicrometerOnceListener
import io.micrometer.core.instrument.MeterRegistry
import com.digitalbluebird.once4k.RedisStore
import com.digitalbluebird.once4k.ResultCodec
import org.springframework.beans.factory.ObjectProvider
import com.digitalbluebird.once4k.spring.IdempotentAspect
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.type.AnnotatedTypeMetadata
import redis.clients.jedis.UnifiedJedis
import javax.sql.DataSource
import kotlin.time.toKotlinDuration

/**
 * Spring Boot auto-configuration for once4k: a [Once] bean over an [IdempotencyStore], and the
 * [IdempotentAspect] that makes `@Idempotent` methods run at most once per key.
 *
 * The store follows the app unless `once4k.store` names one: a Redis store if the app defines a Jedis
 * `UnifiedJedis` bean, else a JDBC store if it has a `DataSource`, else an in-memory store (fine for a
 * single instance; a shared store is needed across instances). An app's own [IdempotencyStore], [Once]
 * or [IdempotentAspect] bean always wins. The JDBC and Redis stores keep results as text: with no
 * [ResultCodec] bean they replay only `String` and `null` results; define one (for example JSON via the
 * app's Jackson mapper) to replay richer ones. The aspect needs AspectJ on the classpath, which the
 * once4k-spring-boot-starter brings via spring-boot-starter-aspectj; Boot then enables AspectJ proxies
 * itself, so no `@EnableAspectJAutoProxy` is needed.
 *
 * With Micrometer on the classpath, executions are recorded in the app's `MeterRegistry` (see
 * [MicrometerOnceListener]); `once4k.metrics.enabled=false` turns that off, and an app's own
 * [OnceListener] bean replaces it.
 *
 * Runs after Boot's DataSource auto-configuration (named for Boot 4 and Boot 3 packages; whichever is
 * absent is ignored), so an auto-configured `DataSource` is visible to the JDBC store.
 */
@AutoConfiguration(
    afterName = [
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
    ],
)
@EnableConfigurationProperties(Once4kProperties::class)
// Order matters: each store backs off once one exists, so the first that applies wins. The store
// configurations live in a holder that is not itself a configuration class, so this @Import is the only
// thing that registers them, in this order. (Nested inside this class, Spring would register them as
// member classes first, in compiler order, and in-memory would win over JDBC and Redis.)
@Import(
    Once4kStores.Redis::class,
    Once4kStores.Jdbc::class,
    Once4kStores.InMemory::class,
    Once4kStores.Aspect::class,
    Once4kStores.Metrics::class,
)
public class Once4kAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public fun once(store: IdempotencyStore, listeners: ObjectProvider<OnceListener>): Once =
        Once(store, listeners.getIfUnique { OnceListener.NONE })
}

/** The store and aspect configurations, imported in order by [Once4kAutoConfiguration]. */
internal abstract class Once4kStores {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = ["redis.clients.jedis.UnifiedJedis"])
    @ConditionalOnBean(type = ["redis.clients.jedis.UnifiedJedis"])
    @ConditionalOnMissingBean(IdempotencyStore::class)
    @Conditional(RedisSelected::class)
    class Redis {
        @Bean
        fun once4kRedisStore(
            jedis: UnifiedJedis,
            properties: Once4kProperties,
            codecs: ObjectProvider<ResultCodec>,
        ): IdempotencyStore {
            val commands = JedisRedisCommands(jedis)
            val ttl = properties.ttl.toKotlinDuration()
            val lease = properties.lease.toKotlinDuration()
            val prefix = properties.redis.keyPrefix
            val codec = codecs.getIfAvailable()
                ?: return RedisStore(commands, ttl = ttl, lease = lease, keyPrefix = prefix)
            return RedisStore(
                commands,
                ttl = ttl,
                lease = lease,
                keyPrefix = prefix,
                encode = codec::encode,
                decode = codec::decode,
            )
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(DataSource::class)
    @ConditionalOnMissingBean(IdempotencyStore::class)
    @Conditional(JdbcSelected::class)
    class Jdbc {
        @Bean
        fun once4kJdbcStore(
            dataSource: DataSource,
            properties: Once4kProperties,
            codecs: ObjectProvider<ResultCodec>,
        ): IdempotencyStore {
            val ttl = properties.ttl.toKotlinDuration()
            val lease = properties.lease.toKotlinDuration()
            val codec = codecs.getIfAvailable()
            val store = if (codec == null) {
                JdbcStore(dataSource, ttl = ttl, lease = lease)
            } else {
                JdbcStore(dataSource, ttl = ttl, lease = lease, encode = codec::encode, decode = codec::decode)
            }
            if (properties.jdbc.initializeSchema) store.initSchema()
            return store
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingBean(IdempotencyStore::class)
    @Conditional(MemorySelected::class)
    class InMemory {
        @Bean
        fun once4kInMemoryStore(properties: Once4kProperties): IdempotencyStore =
            InMemoryStore(ttl = properties.ttl.toKotlinDuration())
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = ["org.aspectj.lang.annotation.Aspect"])
    class Aspect {
        @Bean
        @ConditionalOnMissingBean
        fun idempotentAspect(once: Once): IdempotentAspect = IdempotentAspect(once)
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = ["io.micrometer.core.instrument.MeterRegistry"])
    @ConditionalOnProperty(prefix = "once4k.metrics", name = ["enabled"], havingValue = "true", matchIfMissing = true)
    class Metrics {
        // The registry is looked up on the first execution, not at startup, so this needs no ordering
        // against Boot's metrics auto-configuration (whose packages moved in Boot 4). With no registry in
        // the context it stays a no-op.
        @Bean
        @ConditionalOnMissingBean(OnceListener::class)
        fun once4kMetricsListener(registries: ObjectProvider<MeterRegistry>): OnceListener {
            val metrics by lazy { registries.ifAvailable?.let { MicrometerOnceListener(it) } }
            return OnceListener { event, nanos -> metrics?.onEvent(event, nanos) }
        }
    }

    /** Matches when `once4k.store` is unset, `auto`, or names this store. */
    abstract class StoreSelected(private val store: String) : Condition {
        override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean {
            val chosen = context.environment.getProperty("once4k.store")?.trim()?.lowercase() ?: "auto"
            return chosen == "auto" || chosen == store
        }
    }

    class RedisSelected : StoreSelected("redis")

    class JdbcSelected : StoreSelected("jdbc")

    class MemorySelected : StoreSelected("memory")
}
