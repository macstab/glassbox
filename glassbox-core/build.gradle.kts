plugins {
    id("glassbox.java-conventions")
    id("glassbox.publishing")
}

description = "Bytecode transformer: opens @GlassBox elements in a copy of the compiled classes."

dependencies {
    api(project(":glassbox-rules"))
    implementation(libs.asm)
    testImplementation(project(":glassbox-annotation"))
    testImplementation(libs.asm.util)
    testImplementation(libs.asm.tree)
    // Tests only: the JaCoCo execution data GlassBox translates is checked against JaCoCo itself.
    testImplementation(libs.jacoco.core)
}

// The JaCoCo agent the tests start JVMs with, to check the translation on data it writes.
val jacocoRuntimeAgent: Configuration = configurations.create("jacocoRuntimeAgent") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    jacocoRuntimeAgent(variantOf(libs.jacoco.agent) { classifier("runtime") })
}

tasks.withType<Test>().configureEach {
    val agent: FileCollection = jacocoRuntimeAgent
    inputs.files(agent).withPropertyName("jacocoRuntimeAgent").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dglassbox.test.jacocoAgent=" + agent.singleFile.absolutePath)
    })
}
