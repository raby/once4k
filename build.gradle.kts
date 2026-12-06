plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.jmh)
}

group = "com.digitalbluebird"
version = "0.4.0"

repositories {
    mavenCentral()
}

// Maven Central (Central Portal) publishing. A pushed version tag publishes through
// .github/workflows/release.yml, using the four repository secrets described in PUBLISHING.md
// (the Central credentials and the in-memory signing key). Central Portal takes releases only, so the
// version must be off -SNAPSHOT when tagged. Signing runs only on publish tasks.
mavenPublishing {
    publishToMavenCentral() // the Central Portal; plugin 0.34+ has no other host
    signAllPublications()
    coordinates(group.toString(), "once4k", version.toString())
    pom {
        name.set("once4k")
        description.set("At-most-once execution for JVM services, keyed by an idempotency key.")
        url.set("https://github.com/raby/once4k")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/licenses/MIT")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("raby")
                name.set("Raby Whyte")
                url.set("https://digitalbluebird.com")
            }
        }
        scm {
            url.set("https://github.com/raby/once4k")
            connection.set("scm:git:https://github.com/raby/once4k.git")
            developerConnection.set("scm:git:ssh://git@github.com/raby/once4k.git")
        }
    }
}

kotlin {
    jvmToolchain(21)
    explicitApi()
    compilerOptions {
        // Emit method parameter names so Spring's SpEL can resolve #paramName in @Idempotent keys.
        javaParameters = true
    }
}

dependencies {
    // Jedis is compileOnly: it backs the optional JedisRedisCommands adapter, but callers who use a
    // different store (in-memory, JDBC) never pull it in. Add it yourself to use RedisStore with Jedis.
    compileOnly(libs.jedis)
    // Lettuce backs the optional LettuceRedisCommands adapter, the same way.
    compileOnly(libs.lettuce.core)

    // Micrometer backs the optional MicrometerOnceListener (and the auto-configured metrics).
    compileOnly(libs.micrometer.core)

    // Spring + AspectJ back the optional @Idempotent aspect; a Spring app already provides them, and a
    // non-Spring caller pulls in nothing. Add them yourself to use the aspect.
    compileOnly(libs.spring.context)
    compileOnly(libs.aspectjweaver)

    // Spring Boot backs the optional auto-configuration (spring/boot/), registered in
    // META-INF/spring/...AutoConfiguration.imports. It only activates inside a Boot app, and a non-Boot
    // caller pulls in nothing. The once4k-spring-boot-starter module bundles the runtime dependencies.
    compileOnly(libs.spring.boot.autoconfigure)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test-junit5"))
    testImplementation(libs.assertk)
    testImplementation(libs.h2) // an in-memory JDBC database for the JdbcStore tests
    testImplementation(libs.spring.context) // a real Spring context for the @Idempotent aspect test
    testImplementation(libs.spring.test)
    testImplementation(libs.aspectjweaver)
    testImplementation(libs.spring.boot.autoconfigure) // the auto-configuration tests
    testImplementation(libs.spring.boot.test) // ApplicationContextRunner
    testImplementation(libs.assertj.core) // AssertableApplicationContext is an AssertJ type
    testImplementation(libs.jedis) // a UnifiedJedis bean, to drive the Redis store choice
    testImplementation(libs.lettuce.core) // the Lettuce adapter, against a real Redis
    testImplementation(libs.micrometer.core) // SimpleMeterRegistry, for the metrics tests
    testImplementation(libs.testcontainers) // a real Redis for both adapters (skipped without Docker)
    testImplementation(project(":once4k-store-tck")) // every built-in store runs the published contract
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// JMH microbenchmarks live in src/jmh; run them with: ./gradlew jmh
jmh {
    jmhVersion.set("1.37")
    warmupIterations.set(3)
    iterations.set(5)
    fork.set(2)
    warmup.set("1s")
    timeOnIteration.set("1s")
}
