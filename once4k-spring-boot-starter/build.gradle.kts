import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

// The Spring Boot starter: no code, only dependencies. One line in an app's build brings once4k (whose
// auto-configuration does the wiring) and spring-boot-starter-aspectj (AspectJ, which the @Idempotent
// aspect needs and which makes Boot enable AspectJ proxies on its own).
plugins {
    `java-library`
    // No version: the root project already put the plugin on the build classpath.
    id("com.vanniktech.maven.publish")
}

group = rootProject.group
version = rootProject.version

dependencies {
    api(project(":"))
    api(libs.spring.boot.starter.aspectj)
}

mavenPublishing {
    configure(JavaLibrary(javadocJar = JavadocJar.Empty(), sourcesJar = SourcesJar.Sources()))
    publishToMavenCentral()
    signAllPublications()
    coordinates(group.toString(), "once4k-spring-boot-starter", version.toString())
    pom {
        name.set("once4k-spring-boot-starter")
        description.set("Spring Boot starter for once4k: at-most-once @Idempotent methods, wired automatically.")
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
