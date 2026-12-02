// The IntelliJ IDEA plugin, a build of its own: it needs the IntelliJ Platform, the libraries do not.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "glassbox-intellij"

// glassbox-rules from this repository: the plugin decides with the same rule engine as the build.
includeBuild("../..")
