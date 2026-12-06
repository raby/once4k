package com.digitalbluebird.once4k.spring.boot

import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import com.digitalbluebird.once4k.IdempotencyStore
import com.digitalbluebird.once4k.InMemoryStore
import com.digitalbluebird.once4k.JdbcStore
import com.digitalbluebird.once4k.Once
import com.digitalbluebird.once4k.OnceListener
import com.digitalbluebird.once4k.RedisStore
import com.digitalbluebird.once4k.ResultCodec
import com.digitalbluebird.once4k.spring.Idempotent
import com.digitalbluebird.once4k.spring.IdempotentAspect
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.h2.jdbcx.JdbcDataSource
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.EnableAspectJAutoProxy
import redis.clients.jedis.RedisClient
import redis.clients.jedis.UnifiedJedis
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import kotlin.test.Test
import kotlin.test.assertFailsWith

class Once4kAutoConfigurationTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(Once4kAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    open class WithDataSource {
        // A fresh in-memory H2 database per context; DB_CLOSE_DELAY keeps it alive between connections.
        @Bean
        open fun dataSource(): DataSource = JdbcDataSource().apply {
            setURL("jdbc:h2:mem:once4k-${System.nanoTime()};DB_CLOSE_DELAY=-1")
        }
    }

    @Configuration(proxyBeanMethods = false)
    open class WithJedis {
        // Never used to connect: the tests only check which store is chosen. The client's connection pool
        // opens connections lazily, so nothing listens on port 1 and nothing needs to.
        @Bean(destroyMethod = "close")
        open fun jedis(): UnifiedJedis = RedisClient.create("localhost", 1)
    }

    @Configuration(proxyBeanMethods = false)
    open class WithOwnStore {
        @Bean
        open fun myStore(): IdempotencyStore = InMemoryStore()
    }

    @Test
    fun `with nothing else, an in-memory store, a Once and the aspect`() {
        runner.run { context ->
            assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(InMemoryStore::class)
            assertThat(context.getBean(Once::class.java)).isNotNull()
            assertThat(context.getBean(IdempotentAspect::class.java)).isNotNull()
        }
    }

    @Test
    fun `with a DataSource, a JDBC store, and its table created`() {
        runner.withUserConfiguration(WithDataSource::class.java).run { context ->
            assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(JdbcStore::class)
            // The table exists, so a real execute works end to end.
            val once = context.getBean(Once::class.java)
            val runs = AtomicInteger()
            // String result: JdbcStore's default codec stores text (and null), and the explicit type stops
            // Kotlin inferring Unit for a result the test does not use.
            repeat(2) { assertThat(once.execute<String>("k") { runs.incrementAndGet(); "done" }).isEqualTo("done") }
            assertThat(runs.get()).isEqualTo(1)
        }
    }

    @Test
    fun `initialize-schema false leaves the table to the app`() {
        runner.withUserConfiguration(WithDataSource::class.java)
            .withPropertyValues("once4k.jdbc.initialize-schema=false")
            .run { context ->
                val dataSource = context.getBean(DataSource::class.java)
                val tables = dataSource.connection.use { c ->
                    c.metaData.getTables(null, null, "IDEMPOTENCY_KEYS", null).use { rs ->
                        generateSequence { if (rs.next()) rs.getString("TABLE_NAME") else null }.toList()
                    }
                }
                assertThat(tables).hasSize(0)
            }
    }

    @Test
    fun `with a Jedis client, a Redis store, preferred over a DataSource`() {
        runner.withUserConfiguration(WithDataSource::class.java, WithJedis::class.java).run { context ->
            assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(RedisStore::class)
        }
    }

    @Test
    fun `once4k store names the store, overriding what the app provides`() {
        runner.withUserConfiguration(WithDataSource::class.java, WithJedis::class.java)
            .withPropertyValues("once4k.store=memory")
            .run { context ->
                assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(InMemoryStore::class)
            }
        runner.withUserConfiguration(WithDataSource::class.java, WithJedis::class.java)
            .withPropertyValues("once4k.store=jdbc")
            .run { context ->
                assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(JdbcStore::class)
            }
    }

    @Test
    fun `naming a store the app cannot back fails at startup`() {
        runner.withPropertyValues("once4k.store=jdbc").run { context ->
            assertThat(context.startupFailure).isNotNull()
        }
    }

    @Test
    fun `a typo in once4k store fails at startup`() {
        runner.withPropertyValues("once4k.store=jbdc").run { context ->
            assertThat(context.startupFailure).isNotNull()
        }
    }

    @Test
    fun `the app's own store and Once win`() {
        runner.withUserConfiguration(WithOwnStore::class.java, WithDataSource::class.java).run { context ->
            assertThat(context.getBeansOfType(IdempotencyStore::class.java)).hasSize(1)
            assertThat(context.getBean(IdempotencyStore::class.java))
                .isSameInstanceAs(context.getBean("myStore"))
        }
    }

    @Test
    fun `without Jedis or AspectJ on the classpath, it still starts, with no aspect`() {
        runner.withClassLoader(FilteredClassLoader(UnifiedJedis::class.java, org.aspectj.lang.annotation.Aspect::class.java))
            .run { context ->
                assertThat(context.startupFailure == null).isTrue()
                assertThat(context.getBeansOfType(IdempotentAspect::class.java)).hasSize(0)
                assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(InMemoryStore::class)
            }
    }

    // End to end: an @Idempotent method in a context wired only by the auto-configuration. The test
    // config enables AspectJ proxies itself; in an app, Boot does that when AspectJ is on the classpath.
    open class ChargeService(private val runs: AtomicInteger) {
        @Idempotent(key = "'charge:' + #orderId")
        open fun charge(orderId: String): String {
            runs.incrementAndGet()
            return "receipt-$orderId"
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy
    open class WithService {
        @Bean open fun runs() = AtomicInteger()

        @Bean open fun chargeService(runs: AtomicInteger) = ChargeService(runs)
    }

    @Test
    fun `an Idempotent method runs once per key with nothing wired by hand`() {
        runner.withUserConfiguration(WithService::class.java).run { context ->
            val service = context.getBean(ChargeService::class.java)
            repeat(3) { assertThat(service.charge("42")).isEqualTo("receipt-42") }
            service.charge("43")
            assertThat(context.getBean(AtomicInteger::class.java).get()).isEqualTo(2)
        }
    }

    // --- ResultCodec: richer results on a shared (text) store ---

    data class Receipt(val orderId: String, val cents: Long)

    // A minimal codec for the test; an app would typically use JSON via its Jackson mapper.
    object ReceiptCodec : ResultCodec {
        override fun encode(result: Any?): String? = when (result) {
            null -> null
            is Receipt -> "${result.orderId}|${result.cents}"
            else -> error("unexpected result $result")
        }

        override fun decode(stored: String?): Any? =
            stored?.split("|")?.let { (orderId, cents) -> Receipt(orderId, cents.toLong()) }
    }

    open class ReceiptService(private val runs: AtomicInteger) {
        @Idempotent(key = "'receipt:' + #orderId")
        open fun receipt(orderId: String): Receipt {
            runs.incrementAndGet()
            return Receipt(orderId, 1999)
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy
    open class WithReceiptService {
        @Bean open fun runs() = AtomicInteger()

        @Bean open fun receiptService(runs: AtomicInteger) = ReceiptService(runs)
    }

    @Configuration(proxyBeanMethods = false)
    open class WithCodec {
        @Bean open fun codec(): ResultCodec = ReceiptCodec
    }

    @Test
    fun `with a ResultCodec bean, a JDBC store replays an object result`() {
        runner.withUserConfiguration(WithDataSource::class.java, WithReceiptService::class.java, WithCodec::class.java)
            .run { context ->
                assertThat(context.getBean(IdempotencyStore::class.java)).isInstanceOf(JdbcStore::class)
                val service = context.getBean(ReceiptService::class.java)
                repeat(3) { assertThat(service.receipt("42")).isEqualTo(Receipt("42", 1999)) }
                assertThat(context.getBean(AtomicInteger::class.java).get()).isEqualTo(1)
            }
    }

    @Test
    fun `without a ResultCodec, a JDBC store refuses an object result, as documented`() {
        runner.withUserConfiguration(WithDataSource::class.java, WithReceiptService::class.java).run { context ->
            val service = context.getBean(ReceiptService::class.java)
            assertFailsWith<IllegalArgumentException> { service.receipt("42") }
        }
    }

    @Configuration(proxyBeanMethods = false)
    open class WithMeterRegistry {
        @Bean
        open fun meterRegistry(): MeterRegistry = SimpleMeterRegistry()
    }

    @Test
    fun `with a MeterRegistry, executions are counted`() {
        runner.withUserConfiguration(WithMeterRegistry::class.java).run { context ->
            val once = context.getBean(Once::class.java)
            repeat(3) { once.execute<String>("k") { "v" } }
            val registry = context.getBean(MeterRegistry::class.java)
            assertThat(registry.get("once4k.executions").tag("outcome", "ran").counter().count()).isEqualTo(1.0)
            assertThat(registry.get("once4k.executions").tag("outcome", "replayed").counter().count()).isEqualTo(2.0)
        }
    }

    @Test
    fun `metrics enabled false records nothing`() {
        runner.withUserConfiguration(WithMeterRegistry::class.java)
            .withPropertyValues("once4k.metrics.enabled=false")
            .run { context ->
                context.getBean(Once::class.java).execute<String>("k") { "v" }
                assertThat(context.getBean(MeterRegistry::class.java).find("once4k.executions").counters()).hasSize(0)
            }
    }

    @Test
    fun `without Micrometer on the classpath, once4k still starts`() {
        runner.withClassLoader(FilteredClassLoader("io.micrometer")).run { context ->
            assertThat(context.getBean(Once::class.java).execute<String>("k") { "v" }).isEqualTo("v")
        }
    }

    @Test
    fun `an app's own OnceListener replaces the metrics one`() {
        val seen = AtomicInteger()
        runner.withUserConfiguration(WithMeterRegistry::class.java)
            .withBean(OnceListener::class.java, { OnceListener { _, _ -> seen.incrementAndGet() } })
            .run { context ->
                context.getBean(Once::class.java).execute<String>("k") { "v" }
                assertThat(seen.get()).isEqualTo(1)
                assertThat(context.getBean(MeterRegistry::class.java).find("once4k.executions").counters()).hasSize(0)
            }
    }
}
