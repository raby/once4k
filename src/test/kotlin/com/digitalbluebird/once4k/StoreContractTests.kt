package com.digitalbluebird.once4k

import com.digitalbluebird.once4k.tck.IdempotencyStoreContract
import org.h2.jdbcx.JdbcDataSource
import java.util.UUID

// Every built-in store runs the published contract kit (once4k-store-tck), so the kit is proven against
// real implementations and the stores are held to the same rules a custom store is.

class InMemoryStoreContractTest : IdempotencyStoreContract() {
    override fun newStore(): IdempotencyStore = InMemoryStore()
}

class JdbcStoreContractTest : IdempotencyStoreContract() {
    override fun newStore(): IdempotencyStore {
        val h2 = JdbcDataSource().apply {
            setURL("jdbc:h2:mem:once4k-tck-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
            password = ""
        }
        return JdbcStore(h2).also { it.initSchema() }
    }
}

class RedisStoreContractTest : IdempotencyStoreContract() {
    override fun newStore(): IdempotencyStore = RedisStore(FakeRedisCommands())
}
