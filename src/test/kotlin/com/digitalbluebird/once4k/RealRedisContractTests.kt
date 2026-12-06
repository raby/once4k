package com.digitalbluebird.once4k

import com.digitalbluebird.once4k.tck.IdempotencyStoreContract
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerImageName

// The two client adapters against a real Redis, through the contract kit: the only tests that run the
// Lua compare-and-set / compare-and-delete scripts and the real SET NX PX. One container serves both
// classes for the whole run. Without Docker (a laptop with it stopped) these are skipped, not failed;
// CI's Ubuntu runners have Docker, so they always run there.

private class RedisContainer : GenericContainer<RedisContainer>(DockerImageName.parse("redis:7-alpine"))

private object RealRedis {
    val container: RedisContainer? by lazy {
        if (!DockerClientFactory.instance().isDockerAvailable) {
            null
        } else {
            RedisContainer().withExposedPorts(6379).also { it.start() }
        }
    }

    val host: String get() = container!!.host
    val port: Int get() = container!!.getMappedPort(6379)

    val jedis by lazy { redis.clients.jedis.RedisClient.create(host, port) }
    val lettuce by lazy { io.lettuce.core.RedisClient.create("redis://$host:$port").connect().sync() }

    fun requireDocker() = assumeTrue(container != null, "Docker is not available: skipping the real-Redis contract tests")
}

class JedisRedisStoreContractTest : IdempotencyStoreContract() {
    companion object {
        @JvmStatic
        @BeforeAll
        fun docker() = RealRedis.requireDocker()
    }

    override fun newStore(): IdempotencyStore = RedisStore(JedisRedisCommands(RealRedis.jedis))
}

class LettuceRedisStoreContractTest : IdempotencyStoreContract() {
    companion object {
        @JvmStatic
        @BeforeAll
        fun docker() = RealRedis.requireDocker()
    }

    override fun newStore(): IdempotencyStore = RedisStore(LettuceRedisCommands(RealRedis.lettuce))
}
