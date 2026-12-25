plugins {
    id("glassbox.java-conventions")
    `java-gradle-plugin`
    id("glassbox.shadow")
    id("glassbox.publishing")
}

description = "Gradle plugin: opens @GlassBox elements for test compilation and test execution only."

dependencies {
    implementation(project(":glassbox-core"))
    implementation(project(":glassbox-javac"))
    // The plain unit tests of the helpers touch Gradle types (tasks, loggers).
    testImplementation(gradleApi())
}

gradlePlugin {
    website = "https://github.com/macstab/glassbox"
    vcsUrl = "https://github.com/macstab/glassbox"
    plugins {
        create("glassbox") {
            id = "com.macstab.glassbox"
            implementationClass = "com.macstab.glassbox.gradle.GlassBoxGradlePlugin"
            displayName = "GlassBox"
            description = "Test-only access to private members, without reflection."
            tags = listOf("testing", "visibility", "private", "bytecode", "test")
        }
    }
}

tasks.shadowJar {
    archiveClassifier = ""
    relocate("org.objectweb.asm", "com.macstab.glassbox.shaded.asm")
    mergeServiceFiles()
}

tasks.jar {
    archiveClassifier = "plain"
}

// The unshaded jar (tasks.jar, classifier "plain") is only an input to shadowJar; it has no
// dependencies on its classpath and does not run on its own. Shadow already publishes shadowJar as
// the main (unclassified) artifact of every MavenPublication, but the "java" component still exposes
// the plain jar through apiElements and runtimeElements, so without this it is also published as a
// second, useless "-plain" artifact next to the shaded one.
components.named<AdhocComponentWithVariants>("java") {
    withVariantsFromConfiguration(configurations["apiElements"]) { skip() }
    withVariantsFromConfiguration(configurations["runtimeElements"]) { skip() }
}

// The published jar is the shaded one: it contains glassbox-core, glassbox-javac, glassbox-rules
// and a relocated ASM, so the POM must not name them as dependencies. Gradle resolves the plugin
// from the POM; module metadata would list the unshaded runtime variant.
publishing {
    publications.withType<MavenPublication>().configureEach {
        pom.withXml {
            val dependencies = asNode().children().filterIsInstance<groovy.util.Node>()
                .firstOrNull { it.name().toString().endsWith("dependencies") }
            dependencies?.children()?.filterIsInstance<groovy.util.Node>()
                ?.filter { dependency ->
                    dependency.children().filterIsInstance<groovy.util.Node>()
                        .any { it.name().toString().endsWith("groupId") && it.text() == "com.macstab.glassbox" }
                }
                ?.forEach { dependencies.remove(it) }
        }
    }
}
// The internal package is not API: its javadoc is neither published nor linted.
tasks.javadoc {
    exclude("com/macstab/glassbox/gradle/internal/**")
}

tasks.withType<GenerateModuleMetadata>().configureEach {
    enabled = false
}

// TestKit runs the plugin exactly as it is shipped: the shaded jar.
tasks.pluginUnderTestMetadata {
    pluginClasspath.setFrom(tasks.shadowJar)
}

val annotationJar: Configuration = configurations.create("annotationJar") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    annotationJar(project(":glassbox-annotation"))
}

testing {
    suites {
        register<JvmTestSuite>("functionalTest") {
            useJUnitJupiter(libs.versions.junit)
            dependencies {
                implementation(gradleTestKit())
                implementation(libs.assertj)
                // OpenedCopies, to check an opened copy the way an IDE would, straight after a build.
                implementation(project(":glassbox-rules"))
            }
            targets.all {
                testTask.configure {
                    dependsOn(":unitTests")
                    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
                    // The version the fixtures depend on: the one this build publishes to build/local-repo.
                    systemProperty("glassbox.version", project.version.toString())
                    // Test classes marked @Execution(CONCURRENT) (the Gradle/JDK matrix, the golden
                    // examples) run their builds in parallel; each build is a TestKit daemon, so half the
                    // cores at a time.
                    systemProperty("junit.jupiter.execution.parallel.enabled", "true")
                    systemProperty("junit.jupiter.execution.parallel.mode.default", "same_thread")
                    systemProperty("junit.jupiter.execution.parallel.config.strategy", "dynamic")
                    systemProperty("junit.jupiter.execution.parallel.config.dynamic.factor", "0.5")
                    val jdks = listOf(17, 21, 25, 27).associateWith { jdk ->
                        javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk) }
                            .map { it.metadata.installationPath.asFile.absolutePath }
                    }
                    inputs.files(annotationJar).withPropertyName("annotationJar").withNormalizer(ClasspathNormalizer::class)
                    val gradleVersions = providers.gradleProperty("glassbox.gradleVersions")
                        .orElse("8.13,8.14.8," + gradle.gradleVersion)
                    inputs.property("gradleVersions", gradleVersions)
                    val testKitDir = layout.buildDirectory.dir("testkit")
                    val examplesDir = rootProject.layout.projectDirectory.dir("examples").asFile.absolutePath
                    val localRepo = rootProject.layout.buildDirectory.dir("local-repo").get().asFile.absolutePath
                    inputs.dir(examplesDir).withPropertyName("examples")
                    dependsOn(listOf("glassbox-annotation", "glassbox-api", "glassbox-rules", "glassbox-core", "glassbox-javac")
                        .map { ":$it:publishAllPublicationsToLocalRepository" })
                    val annotationJarFiles: FileCollection = annotationJar
                    val eaJdk = providers.gradleProperty("glassbox.jdkEa")
                        .orElse(providers.environmentVariable("GLASSBOX_JDK_EA"))
                        .orElse("")
                    inputs.property("eaJdk", eaJdk)
                    // TestKit runs each fixture build in its own Gradle daemon, so the plugin classes
                    // under test never run in this JVM: the agent goes into the fixture's own
                    // gradle.properties (FixtureProject.gradleProperties), reusing the same JaCoCo
                    // agent jar the forked compiler JVMs use (jacocoForkedAgent, see conventions).
                    val jacocoForkedAgent = tasks.named<Sync>("jacocoForkedAgent")
                    val functionalTestExec = layout.buildDirectory.file("jacoco/functionalTest.exec")
                    inputs.files(jacocoForkedAgent).withPropertyName("jacocoForkedAgent")
                        .withNormalizer(ClasspathNormalizer::class)
                    outputs.file(functionalTestExec).optional().withPropertyName("jacocoFunctionalTest")
                    doFirst { functionalTestExec.get().asFile.delete() }
                    val agentJar = jacocoForkedAgent.map { it.destinationDir.resolve("jacocoagent.jar") }
                    jvmArgumentProviders.add(CommandLineArgumentProvider {
                        listOf(
                            "-Dglassbox.annotationJar=" + annotationJarFiles.singleFile.absolutePath,
                            "-Dglassbox.gradleVersions=" + gradleVersions.get(),
                            "-Dglassbox.testKitDir=" + testKitDir.get().asFile.absolutePath,
                            "-Dglassbox.jdkEa=" + eaJdk.get(),
                            "-Dglassbox.examplesDir=" + examplesDir,
                            "-Dglassbox.localRepo=" + localRepo,
                            "-Dglassbox.functionalTestJacocoAgent=-javaagent:" +
                                agentJar.get().absolutePath +
                                "=destfile=" + functionalTestExec.get().asFile.absolutePath +
                                ",append=true,includes=com.macstab.glassbox.*",
                        ) + jdks.map { (jdk, home) -> "-Dglassbox.jdk$jdk=" + home.get() }
                    })
                    maxParallelForks = 1
                    testLogging { events("failed", "skipped") }
                }
            }
        }
    }
}

gradlePlugin.testSourceSets(sourceSets["functionalTest"])

// Gradle's ProjectBuilder creates its objects through a JDK method that the newest early-access
// JDK turns off; this property turns it on again until Gradle stops using it.
tasks.matching { it.name == "testJdkEa" }.configureEach {
    (this as Test).systemProperty("jdk.reflect.allowNonSerializableConstruction", "true")
}

tasks.named("check") {
    dependsOn(testing.suites.named("functionalTest"))
}
