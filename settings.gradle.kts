rootProject.name = "once4k"

// Dependencies only, no code: once4k plus what its Spring Boot auto-configuration needs at runtime.
include("once4k-spring-boot-starter")

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
