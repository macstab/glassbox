import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "com.macstab.glassbox"
// The one version of GlassBox, from the root gradle.properties (semantic-release sets it).
version = java.util.Properties()
    .apply { rootDir.resolve("../../gradle.properties").reader().use { load(it) } }
    .getProperty("version")

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// IntelliJ 2026.2 is compiled for Java 25; the plugin itself targets Java 21, as IntelliJ 2025.2 runs on it.
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

/** A local IntelliJ IDEA (`-Pglassbox.ideaHome=...`) avoids downloading the platform. */
val ideaHome = providers.gradleProperty("glassbox.ideaHome")

dependencies {
    implementation("com.macstab.glassbox:glassbox-rules:$version")
    intellijPlatform {
        if (ideaHome.isPresent) {
            local(ideaHome.get())
        } else {
            intellijIdea("2026.2.1")
        }
        bundledPlugin("com.intellij.java")
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.Plugin.Java)
    }
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.opentest4j:opentest4j:1.3.0")
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "252"
        }
    }
    buildSearchableOptions = false
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror"))
}
