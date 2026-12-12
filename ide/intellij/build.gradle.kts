import java.util.Properties
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("com.diffplug.spotless") version "8.12.0"
}

group = "com.macstab.glassbox"
// The one version of GlassBox, from the root gradle.properties (semantic-release sets it).
version = Properties()
    .also { properties -> rootDir.resolve("../../gradle.properties").reader().use { properties.load(it) } }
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

// The plugin only bundles glassbox-rules (pure, no third-party code of its own), but NOTICE and
// THIRD-PARTY-NOTICES still travel with every distribution (RELEASE.md). The IntelliJ Platform
// Gradle plugin rebuilds the plugin jar from the instrumented classes for buildPlugin (dropping any
// extra resource added to the "jar" task), so these go next to lib/ in the plugin zip instead.
tasks.named<Zip>("buildPlugin") {
    from(rootDir.resolve("../../LICENSE"))
    from(rootDir.resolve("../../NOTICE"))
    from(rootDir.resolve("../../THIRD-PARTY-NOTICES"))
}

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

// A library for the tests of @GlassBoxFor: compiled here, because the tests run on the IntelliJ
// runtime, which has no Java compiler.
val testLibrary: SourceSet = sourceSets.create("testLibrary")
val testLibraryJar = tasks.register<Jar>("testLibraryJar") {
    archiveFileName = "library.jar"
    destinationDirectory = layout.buildDirectory.dir("test-library")
    from(testLibrary.output)
}
tasks.named<JavaCompile>("compileTestLibraryJava") {
    options.release = 17
}
// The reader of the golden cases' expected.txt, shared with the jdt-fixes and NetBeans tests.
sourceSets.test {
    java.srcDir(rootDir.resolve("../golden/support"))
}
tasks.test {
    val jar = testLibraryJar.flatMap { it.archiveFile }
    inputs.file(jar).withPropertyName("testLibrary").withNormalizer(ClasspathNormalizer::class)
    systemProperty("glassbox.testLibrary", jar.get().asFile.absolutePath)
    systemProperty("glassbox.goldenDeclarations", rootDir.resolve("../golden/declarations").absolutePath)
    systemProperty("glassbox.goldenReflection", rootDir.resolve("../golden/reflection").absolutePath)
    systemProperty("glassbox.goldenAttributes", rootDir.resolve("../golden/attributes").absolutePath)
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "252"
        }
    }
    buildSearchableOptions = false
    // The JetBrains Plugin Verifier: the oldest supported release (sinceBuild) and the current one.
    pluginVerification {
        ides {
            create("IU", "2025.2.4")
            if (ideaHome.isPresent) {
                local(ideaHome.get())
            } else {
                create("IU", "2026.2.1")
            }
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror"))
}

// The same formatting as the main build (build-logic glassbox.java-conventions), which does not reach this build.
spotless {
    java {
        target("src/**/*.java")
        googleJavaFormat("2.0.0")
        importOrder("java", "javax", "org", "com", "")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
        licenseHeader("/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */")
    }
    kotlinGradle {
        target("*.gradle.kts")
        trimTrailingWhitespace()
        endWithNewline()
    }
}
