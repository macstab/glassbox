plugins {
    id("glassbox.java-conventions")
    id("glassbox.publishing")
}

description = "javac plugin: reports GlassBox rule violations at the source line, during compilation."

dependencies {
    // api, so the published POM names glassbox-rules with scope compile: the Maven plugin injects
    // this jar as a provided dependency, and maven-compiler-plugin 4 on Maven 4 leaves the runtime
    // scoped dependencies of a provided one off the compile path, where javac loads the plugin.
    api(project(":glassbox-rules"))
    testImplementation(project(":glassbox-annotation"))
    testImplementation(project(":glassbox-api"))
}

tasks.withType<Test>().configureEach {
    systemProperty("glassbox.goldenDeclarations", rootDir.resolve("ide/golden/declarations").absolutePath)
}

// The Maven plugin puts this jar on the compile classpath of every project; Spring Boot's
// repackager leaves jars of this type out of BOOT-INF/lib.
tasks.jar {
    manifest {
        attributes("Spring-Boot-Jar-Type" to "annotation-processor")
    }
}
