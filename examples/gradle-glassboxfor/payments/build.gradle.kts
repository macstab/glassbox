// A library you cannot change: no GlassBox, no annotations. Its jar must stay exactly as compiled.
plugins {
    `java-library`
}

group = "com.acme"
version = "1.0.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
