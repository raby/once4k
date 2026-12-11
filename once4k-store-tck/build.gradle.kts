// The store contract test kit: an abstract JUnit Jupiter class that any IdempotencyStore implementation can
// extend to prove it honours the SPI (atomic claims, fencing, null results, await). It is published so
// a custom store (DynamoDB, MongoDB, ...) can run the same tests as the built-in ones, which run it too.
plugins {
    // No versions: the root project already put these plugins on the build classpath.
    id("org.jetbrains.kotlin.jvm")
    `java-library`
    id("com.vanniktech.maven.publish")
}

group = rootProject.group
version = rootProject.version

kotlin {
    jvmToolchain(21)
    explicitApi()
}

dependencies {
    api(project(":"))
    // JUnit is an api dependency: the kit's tests run in the consumer's test suite, on their JUnit.
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter.api)
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates(group.toString(), "once4k-store-tck", version.toString())
    pom {
        name.set("once4k-store-tck")
        description.set("Contract tests for once4k IdempotencyStore implementations (JUnit Jupiter).")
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
