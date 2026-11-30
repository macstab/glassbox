plugins {
    id("glassbox.java-conventions")
    id("glassbox.shadow")
}

description = "Java agent for NetBeans and other javac based editors: javac sees members opened by GlassBox in test code."

dependencies {
    implementation(project(":glassbox-rules"))
    implementation(project(":glassbox-agent-core"))
    implementation(libs.asm)
    testImplementation(project(":glassbox-annotation"))
    testImplementation(project(":glassbox-api"))
}

tasks.jar {
    archiveClassifier = "plain"
}

// One self-contained jar: the agent, the rule engine and a relocated ASM.
tasks.shadowJar {
    archiveClassifier = ""
    relocate("org.objectweb.asm", "com.macstab.glassbox.shaded.javac.asm")
    manifest {
        attributes(
            "Premain-Class" to "com.macstab.glassbox.javac.agent.JavacAgent",
            "Agent-Class" to "com.macstab.glassbox.javac.agent.JavacAgent",
            "Can-Redefine-Classes" to "true",
            "Can-Retransform-Classes" to "true",
        )
    }
}

tasks.withType<Test>().configureEach {
    val agent = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(agent).withPropertyName("agent").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dglassbox.javacAgent=" + agent.get().asFile.absolutePath)
    })
}

// The tests run the shaded agent (relocated ASM): coverage maps onto its classes, not the plain
// ones. glassbox-agent-core is shaded in too, so its package is included here as well.
extra["coverageClasses"] = tasks.shadowJar.map { jar ->
    zipTree(jar.archiveFile).matching { include("com/macstab/glassbox/javac/agent/**", "com/macstab/glassbox/agent/**") }
}
