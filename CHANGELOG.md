# Changelog

All notable changes to once4k are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project aims to follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed

- **`once4k-store-tck` now brings JUnit 6** (6.1.3, through the JUnit BOM it exposes), which needs
  Java 17 or later. A project extending `IdempotencyStoreContract` on JUnit 5 is moved to JUnit 6;
  the Jupiter API the contract uses is unchanged.
- assertj 3.27.7 (tests only).

## [0.4.0] - 2026-12-06

### Added

- **`once4k-store-tck`**, a third artifact: the `IdempotencyStore` contract as JUnit 5 tests
  (`IdempotencyStoreContract`). Extend it and return a store to prove it honours the SPI: atomic claims
  under a 16-caller race, fence tokens that stop a stale claim completing or releasing a key, `null`
  results, release and reclaim, `await`, and `Once` end to end. `InMemoryStore`, `JdbcStore` and
  `RedisStore` all run it.
- **Metrics.** `Once` takes an optional `OnceListener`, told each call's outcome (`RAN`, `FAILED`,
  `REPLAYED`, `SHARED`, `RETRIED`) and the action's duration; a listener that throws cannot break a call.
  `MicrometerOnceListener` records a `once4k.executions` counter and a `once4k.action` timer, tagged by
  outcome. The Spring Boot auto-configuration wires it when there is a `MeterRegistry`
  (`once4k.metrics.enabled=false` turns it off; an app's own `OnceListener` replaces it). Micrometer is
  `compileOnly`.
- **`LettuceRedisCommands`**: `RedisStore` on Lettuce, alongside Jedis. Both adapters share the same
  Lua scripts, and both run the contract kit against a real Redis (Testcontainers; skipped without
  Docker). That is also the first test of the Jedis adapter against a real server.

### Changed

- `Once(store)` is unchanged for existing callers; the listener is an optional second parameter
  (`@JvmOverloads`, so Java callers keep `new Once(store)`).
- The release workflow publishes three artifacts and checks all three before skipping a re-run.

## [0.3.0] - 2026-12-05

### Added

- **Spring Boot 4 auto-configuration**, inside once4k: a `Once` bean, the `@Idempotent` aspect, and a
  store chosen from what the app provides: `RedisStore` for a Jedis `UnifiedJedis` bean, else
  `JdbcStore` for a `DataSource` (table created at startup unless `once4k.jdbc.initialize-schema=false`),
  else `InMemoryStore`. The app's own beans win. Settings under `once4k.*`: `store`, `ttl`, `lease`,
  `jdbc.initialize-schema`, `redis.key-prefix`; an unknown store name fails at startup. Spring Boot is
  `compileOnly`, so non-Boot callers pull in nothing.
- **`once4k-spring-boot-starter`**, a second artifact with no code: once4k plus
  `spring-boot-starter-aspectj`, so one dependency line sets everything up.
- **`ResultCodec`**: a text codec for the JDBC and Redis stores. With the auto-configuration, define a
  `ResultCodec` bean and both stores use it, so `@Idempotent` methods can return objects on a shared
  store. The README has a Jackson example.
- Tests for the auto-configuration (`ApplicationContextRunner`): the store chosen in each case, forced
  stores, overrides, startup failures, missing optional libraries, and `@Idempotent` end to end,
  including an object result through a codec on a JDBC store.

### Changed

- Built on Spring 7.1, Jedis 8.1 and Kotlin 2.5.0. The Jedis adapter is unchanged: Jedis 8 removed
  `JedisPooled`, and its replacement `RedisClient` is still a `UnifiedJedis`.
- The release workflow publishes both artifacts and skips only when both are already on Maven Central.

## [0.2.0] - 2026-09-19

### Added

- **Claim fencing:** `begin` mints a `FenceToken` per claim (`KeyState.New(token)`); `succeed` /
  `abandon` present it and are applied only while the token is still the key's current claim. A runner
  whose lease lapsed and was taken over can no longer overwrite the new runner's result or delete its
  live claim (the action may still run twice past the lease, but the key's state stays consistent).
  Implemented across all three stores; the `RedisCommands` port gains `compareAndSet` /
  `compareAndDelete` (Lua-backed in the Jedis adapter).

### Changed

- **Breaking (SPI):** `IdempotencyStore.succeed` / `abandon` take a `FenceToken`, and `KeyState.New`
  carries one — anyone implementing `IdempotencyStore` or `RedisCommands` must update. Hence the minor
  version bump to 0.2.0.
- **Breaking (JDBC schema):** `JdbcStore` gains a `token BIGINT` column. `initSchema()` creates it on a
  fresh table; an existing 0.1.x table needs `ALTER TABLE idempotency_keys ADD COLUMN token BIGINT`.

## [0.1.0] - 2026-09-19

### Added

- `Once.execute(key) { … }`: runs an action at most once per idempotency key, replaying the stored
  result for repeats and de-duplicating concurrent callers.
- `IdempotencyStore` SPI (`begin` / `succeed` / `abandon` / `await`) with a `KeyState` /
  `AwaitOutcome` lifecycle; a failed action releases the key so a later or concurrent caller retries.
- `InMemoryStore`: per-key `CompletableFuture`s for concurrent de-duplication, with per-key TTL
  expiry, opportunistic sweeping, and a `size` / `purgeExpired()` for observability.
- `JdbcStore`: idempotency state in one table, shared across processes; the atomic claim is an
  `INSERT` guarded by the primary key, in-flight callers poll via `await`, results go through a
  pluggable codec, and completed keys expire by TTL. The in-progress claim is leased, so a crashed
  runner's key is taken over by the next caller once the lease lapses.
- `RedisStore`: idempotency state in Redis, shared across processes; the atomic claim is `SET NX`,
  TTL is delegated to Redis, and it runs against a small `RedisCommands` port with a `compileOnly`
  Jedis adapter (`JedisRedisCommands`).
- Spring integration: an `@Idempotent` aspect (`IdempotentAspect`) that wraps a method so it runs at
  most once per key, with the key as a SpEL expression over the arguments. Spring and AspectJ are
  `compileOnly`.
- GitHub Actions CI (build + test), and a JMH microbenchmark (~30 ns cache hit).
- Maven Central (Central Portal) publishing configuration — see [PUBLISHING.md](PUBLISHING.md).

[Unreleased]: https://github.com/raby/once4k/compare/v0.4.0...HEAD
[0.4.0]: https://github.com/raby/once4k/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/raby/once4k/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/raby/once4k/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/raby/once4k/releases/tag/v0.1.0
