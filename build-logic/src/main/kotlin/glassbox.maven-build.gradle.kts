// Projects built with the Maven wrapper: Gradle only orchestrates them. Applying this plugin also puts
// the build-logic task types (for example MavenGoldenTest) on the build script classpath.
plugins {
    base
    `jvm-toolchains`
    id("com.diffplug.spotless")
}

val libs = the<VersionCatalogsExtension>().named("libs")

// The same formatting as the Gradle modules (glassbox.java-conventions). The Java sources of the
// integration tests (src/it) are fixtures and stay as written.
spotless {
    java {
        target("src/main/**/*.java", "src/test/**/*.java")
        googleJavaFormat(libs.findVersion("googleJavaFormat").get().requiredVersion)
        importOrder("java", "javax", "org", "com", "")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
        licenseHeader("/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */")
    }
}
