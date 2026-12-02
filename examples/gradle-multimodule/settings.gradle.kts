pluginManagement {
    // GlassBox from this repository. In your own project the plugin comes from Maven Central, not the Gradle
    // Plugin Portal: add Maven Central to the repositories of pluginManagement.
    includeBuild("../..")
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// The GlassBox libraries from this repository. In your own project they come from Maven Central.
includeBuild("../..")

rootProject.name = "gradle-multimodule"

include("pricing", "checkout")

