# once4k

[![CI](https://github.com/raby/once4k/actions/workflows/ci.yml/badge.svg)](https://github.com/raby/once4k/actions/workflows/ci.yml) [![Maven Central](https://img.shields.io/maven-central/v/com.digitalbluebird/once4k)](https://central.sonatype.com/artifact/com.digitalbluebird/once4k)

**At-most-once execution for JVM services**, keyed by an idempotency key, written in Kotlin.

Wrap a side-effecting operation in `execute(key) { … }` and it runs **once** per key: a retry (the
classic double-tap on a slow network) returns the first result instead of doing the work again, and
concurrent callers with the same key collapse to a single execution.

> **Status: 0.4.0 on Maven Central.** The core executor, an in-memory store (with TTL expiry), JDBC
> and Redis stores (leased, fence-tokened claims; Jedis or Lettuce), a Spring `@Idempotent` aspect,
> Spring Boot 4 auto-configuration with a starter, Micrometer metrics, and a published store contract
> test kit that every built-in store runs. See [CHANGELOG.md](CHANGELOG.md).

## Why

Idempotency is easy to describe and subtle to get right: two requests race, an in-flight request has
to be de-duplicated, a result has to be replayed, and a failure must not poison the key forever.
Services hand-roll this badly. `once4k` is a small, correct, well-tested core with a pluggable store.

## Example

```kotlin
val once = Once(InMemoryStore())

val charge = once.execute("charge:order-42") {
    paymentGateway.charge(order)   // runs once for this key
}
// a second call with "charge:order-42" returns the first charge, and never charges again
```

## Guarantees

- **At-most-once execution** per key: a completed key replays its stored result; the action does not
  run again.
- **Concurrent de-duplication**: many threads calling with the same key run the action once; the
  rest wait for and share that result.
- **Failure is retryable**: if the action throws, the key is released (not cached), so a later call
  can try again, and a concurrent caller takes over rather than all failing.
- **Keys expire**: a completed key replays its result for a configurable TTL (default 24h), then
  re-runs; expired entries are reclaimed so the in-memory store does not grow without bound.

## Stores

- **`InMemoryStore`** — a `ConcurrentHashMap` of per-key futures; correct within one process, with
  TTL expiry.
- **`JdbcStore`** — idempotency state in one table, shared across processes. The atomic claim is an
  `INSERT` guarded by the primary key, so concurrent callers on a fresh key resolve to one runner;
  results are stored as text via a `ResultCodec` (`String` and `null` by default; supply one, for
  example JSON, for richer types). Call `initSchema()` at startup, and pass a pooled `DataSource`.
- **`RedisStore`** — idempotency state in Redis, shared across processes and instances. The atomic
  claim is `SET NX`, and TTL is delegated to Redis. It runs against a small `RedisCommands` port, with
  an adapter for each of the two main clients: `JedisRedisCommands` (a Jedis `UnifiedJedis`) and
  `LettuceRedisCommands` (Lettuce's `connection.sync()`). Both clients are `compileOnly`, so add the
  one you use; both run the same Lua scripts for the fenced compare-and-set.

A store only has to implement the small `IdempotencyStore` SPI (`begin` / `succeed` / `abandon` /
`await`), so a distributed cache or a bespoke backend slots in the same way.

### Testing your own store

`once4k-store-tck` is the SPI's contract as JUnit Jupiter tests: atomic claims (of 16 racing callers exactly
one wins), fence tokens (a stale token can neither complete nor release a key), `null` results, release
and reclaim, `await`, and `Once` end to end. Extend it and return your store:

```kotlin
testImplementation("com.digitalbluebird:once4k-store-tck:0.4.0")

class DynamoStoreContractTest : IdempotencyStoreContract() {
    override fun newStore(): IdempotencyStore = DynamoStore(localDynamo())
}
```

Every test uses fresh random keys, so a store over shared infrastructure needs no cleanup. The built-in
stores all run it; the two Redis adapters run it against a real Redis (Testcontainers, skipped without
Docker).

## Metrics

`Once` takes an optional `OnceListener`, told what each call did (`RAN`, `FAILED`, `REPLAYED`, `SHARED`
or `RETRIED`) and how long the action took. `MicrometerOnceListener` turns that into two meters:

| Meter | Type | Tags | |
|---|---|---|---|
| `once4k.executions` | counter | `outcome` | `ran`, `failed`, `replayed` (a duplicate absorbed), `shared` (waited for a running caller), `retried` (took over a released or lapsed claim) |
| `once4k.action` | timer | `outcome` | how long actions took, `ran` or `failed` |

```kotlin
val once = Once(store, MicrometerOnceListener(meterRegistry))
```

Keys are never tags (they are unbounded and may carry identifiers). With Spring Boot and a
`MeterRegistry`, the auto-configuration wires this for you; `once4k.metrics.enabled=false` turns it off.
Micrometer is `compileOnly`.

## Consistency and limitations

The guarantee is **at-most-once execution for a successful result**, as far as the chosen store
reaches. Being honest about the edges:

- **`InMemoryStore`** is exactly-once within one JVM. If the process dies its state dies with it, so
  there is nothing to leak or block.
- **`JdbcStore`** and **`RedisStore`** are shared, so the guarantee holds across instances, with two
  caveats common to any distributed store:
  - A **crashed runner** leaves an in-flight marker. Both stores lease the claim (default 5 minutes),
    so it frees automatically and the next caller takes the key over — a crashed runner no longer
    blocks its key.
  - If an action runs **longer than the claim lease**, another caller may take the key over and run it
    a second time, so size the lease above your slowest action. A taken-over runner is **fenced** — it
    holds a claim token, and its `succeed` / `abandon` are ignored once the key has moved on — so the
    action may run twice but its late write can never clobber the new claim's result.

For a side effect that must be exactly-once even across these edges, write the idempotency result in
the **same transaction** as the effect; the store SPI is shaped to allow that.

## Spring

An `@Idempotent` aspect wraps a method so it runs at most once per key, with the key given as a SpEL
expression over the arguments:

```kotlin
@Idempotent(key = "'charge:' + #order.id")
fun charge(order: Order): Receipt = gateway.charge(order)
```

### Spring Boot 4: add the starter, nothing to wire

```kotlin
implementation("com.digitalbluebird:once4k-spring-boot-starter:0.4.0")
```

The starter brings once4k and `spring-boot-starter-aspectj`, and once4k's auto-configuration does the
rest: a `Once` bean, the aspect, and AspectJ proxies (Boot enables them itself when AspectJ is on the
classpath, so no `@EnableAspectJAutoProxy`). Without the starter, the same result takes two lines:
`com.digitalbluebird:once4k` plus `org.springframework.boot:spring-boot-starter-aspectj`.

The store follows the app:

| The app has | once4k uses |
|---|---|
| a Jedis `UnifiedJedis` bean (such as a `RedisClient`) | `RedisStore` |
| otherwise, a `DataSource` | `JdbcStore` (creating its table at startup, unless told not to) |
| neither | `InMemoryStore`: fine for one instance, not shared between instances |

Any `IdempotencyStore`, `Once` or `IdempotentAspect` bean the app defines wins. Settings, all optional:

| Property | Default | |
|---|---|---|
| `once4k.store` | `auto` | `auto`, `memory`, `jdbc` or `redis`; anything else fails at startup |
| `once4k.ttl` | `24h` | how long a completed key replays its result |
| `once4k.lease` | `5m` | how long an unfinished claim holds its key (JDBC, Redis) |
| `once4k.jdbc.initialize-schema` | `true` | set `false` when Flyway or Liquibase owns the table |
| `once4k.redis.key-prefix` | `once4k:` | prefix for every Redis key |
| `once4k.metrics.enabled` | `true` | record executions in the `MeterRegistry`, when there is one |

**Results on a shared store.** JDBC and Redis keep results as text, so by default they replay only
`String` and `null` results (a method returning nothing is fine). To replay an object, define a
`ResultCodec` bean; a JSON one over the app's Jackson mapper (Jackson 3 here; Jackson 2's
`ObjectMapper` works the same) records each result's class so it decodes to the right type:

```kotlin
@Bean
fun resultCodec(mapper: JsonMapper) = object : ResultCodec {
    override fun encode(result: Any?): String? =
        result?.let { it.javaClass.name + "\n" + mapper.writeValueAsString(it) }

    override fun decode(stored: String?): Any? = stored?.let {
        val (type, json) = it.split("\n", limit = 2)
        mapper.readValue(json, Class.forName(type))
    }
}
```

Return a concrete type from `@Idempotent` methods: a generic collection's elements would come back as
JSON maps. The in-memory store keeps the result object itself and needs no codec.

### Plain Spring

Register `IdempotentAspect` and a `Once` bean, with `@EnableAspectJAutoProxy`. Spring, Spring Boot and
AspectJ are all `compileOnly` in once4k, so a non-Spring caller pulls in nothing.

## Benchmark

`./gradlew jmh` runs the [JMH](https://github.com/openjdk/jmh) microbenchmark in `src/jmh`. A **cache
hit** — an idempotency check when the key already exists, the common case for a retry or a
de-duplicated request — measures about **31 ns/op** (JMH average time, 2 forks × 5 iterations, ±1.3),
roughly **32M checks/sec** with the in-memory store, so the guarantee is essentially free on the hot
path. (Figures are machine-dependent; these are from a developer laptop.)

## Building

```bash
./gradlew build
```

Requires a JDK; the Gradle wrapper fetches the rest.

## Licence

[MIT](LICENSE).
