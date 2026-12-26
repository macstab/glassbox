plugins {
    id("glassbox.java-conventions")
    id("glassbox.shadow")
}

description = "Java agent for Eclipse and VS Code: the Eclipse compiler sees members opened by GlassBox in test code."

val ecj: Configuration = configurations.create("ecj") {
    isCanBeConsumed = false
}

dependencies {
    implementation(project(":glassbox-rules"))
    implementation(project(":glassbox-agent-core"))
    implementation(libs.asm)
    ecj("org.eclipse.jdt:ecj:3.46.100")
    testImplementation(project(":glassbox-annotation"))
    testImplementation(project(":glassbox-api"))
}

tasks.jar {
    archiveClassifier = "plain"
}

// One self-contained jar: the agent, the rule engine and a relocated ASM.
tasks.shadowJar {
    archiveClassifier = ""
    relocate("org.objectweb.asm", "com.macstab.glassbox.shaded.asm")
    manifest {
        attributes(
            "Premain-Class" to "com.macstab.glassbox.jdt.GlassBoxAgent",
            "Agent-Class" to "com.macstab.glassbox.jdt.GlassBoxAgent",
            "Can-Retransform-Classes" to "true",
            "Implementation-Version" to project.version.toString(),
        )
    }
}

tasks.withType<Test>().configureEach {
    val agent = tasks.shadowJar.flatMap { it.archiveFile }
    val compiler: FileCollection = ecj
    inputs.file(agent).withPropertyName("agent").withNormalizer(ClasspathNormalizer::class)
    inputs.files(compiler).withPropertyName("ecj").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf(
            "-Dglassbox.jdtAgent=" + agent.get().asFile.absolutePath,
            "-Dglassbox.ecj=" + compiler.singleFile.absolutePath,
        )
    })
}

// The tests run the shaded agent (relocated ASM): coverage maps onto its classes, not the plain
// ones. glassbox-agent-core is shaded in too, so its package is included here as well.
extra["coverageClasses"] = tasks.shadowJar.map { jar ->
    zipTree(jar.archiveFile).matching { include("com/macstab/glassbox/jdt/**", "com/macstab/glassbox/agent/**") }
}
