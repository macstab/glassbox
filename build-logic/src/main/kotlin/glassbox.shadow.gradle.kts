// Applies the Shadow plugin from the build-logic classpath, so that it shares the class loader
// with the other convention plugins.
plugins {
    id("com.gradleup.shadow")
}

// Every shaded jar bundles third-party code (at least ASM, relocated); NOTICE and
// THIRD-PARTY-NOTICES travel with it into META-INF, next to the license they point to.
tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    from(rootProject.layout.projectDirectory.file("LICENSE")) { into("META-INF") }
    from(rootProject.layout.projectDirectory.file("NOTICE")) { into("META-INF") }
    from(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES")) { into("META-INF") }
}
