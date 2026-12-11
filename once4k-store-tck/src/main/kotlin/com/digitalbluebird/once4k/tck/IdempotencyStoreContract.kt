package com.digitalbluebird.once4k.tck

import com.digitalbluebird.once4k.AwaitOutcome
import com.digitalbluebird.once4k.FenceToken
import com.digitalbluebird.once4k.IdempotencyStore
import com.digitalbluebird.once4k.KeyState
import com.digitalbluebird.once4k.Once
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The contract every [IdempotencyStore] must honour, as JUnit Jupiter tests. Extend it and return a store:
 *
 * ```
 * class MyStoreContractTest : IdempotencyStoreContract() {
 *     override fun newStore(): IdempotencyStore = MyStore(testDatabase())
 * }
 * ```
 *
 * It checks what [com.digitalbluebird.once4k.Once] relies on: a free key is claimed atomically (of many
 * racing callers, exactly one wins) with a fresh [FenceToken]; a claimed key reads as in progress; a
 * result (including `null`) is stored and replayed; a released key can be claimed again; a stale token
 * can neither complete nor release a key; and [IdempotencyStore.await] reports a finished or released
 * claim. Results are `String`s, which every store must carry without a custom codec.
 *
 * [newStore] is called once per test (JUnit makes a new instance for each); every test uses fresh,
 * random keys, so a store over shared infrastructure (a real Redis or database) needs no cleanup between
 * tests. The store's await timeout must exceed [awaitSlack], and its lease must be longer than a test
 * (the defaults of the built-in stores are).
 */
public abstract class IdempotencyStoreContract {

    /** A store to test. Called once per test. */
    protected abstract fun newStore(): IdempotencyStore

    /** How long a second thread waits before finishing a claim another thread is awaiting. */
    protected open val awaitSlack: Long = 150

    private val store: IdempotencyStore by lazy { newStore() }

    private fun key(): String = "tck-" + UUID.randomUUID()

    private fun claim(key: String): FenceToken = assertInstanceOf(KeyState.New::class.java, store.begin(key)).token

    @Test
    public fun `a free key is claimed with a fence token`() {
        assertInstanceOf(KeyState.New::class.java, store.begin(key()))
    }

    @Test
    public fun `a claimed key is in progress for every other caller`() {
        val key = key()
        claim(key)
        assertEquals(KeyState.InProgress, store.begin(key))
        assertEquals(KeyState.InProgress, store.begin(key))
    }

    @Test
    public fun `a succeeded key is done and replays its result`() {
        val key = key()
        store.succeed(key, claim(key), "the result")
        assertEquals(KeyState.Done("the result"), store.begin(key))
        assertEquals(KeyState.Done("the result"), store.begin(key))
    }

    @Test
    public fun `a null result is stored as done, not mistaken for in progress`() {
        val key = key()
        store.succeed(key, claim(key), null)
        assertEquals(KeyState.Done(null), store.begin(key))
    }

    @Test
    public fun `an abandoned key can be claimed again, with a new token`() {
        val key = key()
        val first = claim(key)
        store.abandon(key, first)
        val second = claim(key)
        assertNotEquals(first, second, "each claim must mint its own token")
    }

    @Test
    public fun `a stale token cannot complete the key`() {
        val key = key()
        val token = claim(key)
        store.succeed(key, FenceToken(token.value xor 0x5DEECE66DL), "from a superseded claim")
        assertEquals(KeyState.InProgress, store.begin(key), "a stale succeed must be ignored")
        store.succeed(key, token, "from the live claim")
        assertEquals(KeyState.Done("from the live claim"), store.begin(key))
    }

    @Test
    public fun `a stale token cannot release the key`() {
        val key = key()
        val token = claim(key)
        store.abandon(key, FenceToken(token.value xor 0x5DEECE66DL))
        assertEquals(KeyState.InProgress, store.begin(key), "a stale abandon must be ignored")
    }

    @Test
    public fun `keys are independent`() {
        val (a, b) = key() to key()
        store.succeed(a, claim(a), "a")
        assertInstanceOf(KeyState.New::class.java, store.begin(b))
        assertEquals(KeyState.Done("a"), store.begin(a))
    }

    @Test
    @Timeout(30)
    public fun `await reports the result once the running claim succeeds`() {
        val key = key()
        val token = claim(key)
        val runner = Thread {
            Thread.sleep(awaitSlack)
            store.succeed(key, token, "shared")
        }.apply { start() }
        assertEquals(AwaitOutcome.Ready("shared"), store.await(key))
        runner.join()
    }

    @Test
    @Timeout(30)
    public fun `await says retry once the running claim is abandoned`() {
        val key = key()
        val token = claim(key)
        val runner = Thread {
            Thread.sleep(awaitSlack)
            store.abandon(key, token)
        }.apply { start() }
        assertEquals(AwaitOutcome.Retry, store.await(key))
        runner.join()
    }

    @Test
    @Timeout(30)
    public fun `of many callers racing for a free key, exactly one claims it`() {
        val key = key()
        val callers = 16
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(callers)
        try {
            val states = (1..callers).map { pool.submit(Callable { start.await(); store.begin(key) }) }
            start.countDown()
            val claims = states.map { it.get(20, TimeUnit.SECONDS) }.count { it is KeyState.New }
            assertEquals(1, claims, "exactly one caller may claim a free key")
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    @Timeout(30)
    public fun `through Once, concurrent callers run the action once and share its result`() {
        val once = Once(store)
        val key = key()
        val runs = AtomicInteger()
        val callers = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(callers)
        try {
            val results = (1..callers).map {
                pool.submit(Callable {
                    start.await()
                    once.execute(key) {
                        runs.incrementAndGet()
                        Thread.sleep(50)
                        "ran once"
                    }
                })
            }
            start.countDown()
            assertTrue(results.all { it.get(20, TimeUnit.SECONDS) == "ran once" })
            assertEquals(1, runs.get(), "the action must run exactly once")
        } finally {
            pool.shutdownNow()
        }
    }
}
