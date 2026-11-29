pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "glassbox"

include(
    "glassbox-annotation",
    "glassbox-api",
    "glassbox-rules",
    "glassbox-core",
    "glassbox-javac",
    "glassbox-gradle-plugin",
    "glassbox-maven-plugin",
    "glassbox-jdt",
)

// The Eclipse JDT agent lives next to the IntelliJ plugin.
project(":glassbox-jdt").projectDir = file("ide/jdt")
