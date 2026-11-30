// Projects built with the Maven wrapper: Gradle only orchestrates them. Applying this plugin also puts
// the build-logic task types (for example MavenGoldenTest) on the build script classpath.
plugins {
    base
    `jvm-toolchains`
}

// Every module has a "test" for the root's unitTests stage; a Maven-built project has no unit tests of
// its own here, its tests are the Maven integration tests of stage 2.
tasks.register("test") {
    description = "Nothing: the Maven build is tested by its integration tests."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
}
