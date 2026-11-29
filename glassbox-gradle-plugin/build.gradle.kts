plugins {
    id("glassbox.java-conventions")
    `java-gradle-plugin`
    id("glassbox.shadow")
}

description = "Gradle plugin: opens @GlassBox elements for test compilation and test execution only."

dependencies {
    implementation(project(":glassbox-core"))
    implementation(project(":glassbox-javac"))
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
            }
            targets.all {
                testTask.configure {
                    shouldRunAfter(tasks.test)
                    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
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
                    jvmArgumentProviders.add(CommandLineArgumentProvider {
                        listOf(
                            "-Dglassbox.annotationJar=" + annotationJarFiles.singleFile.absolutePath,
                            "-Dglassbox.gradleVersions=" + gradleVersions.get(),
                            "-Dglassbox.testKitDir=" + testKitDir.get().asFile.absolutePath,
                            "-Dglassbox.jdkEa=" + eaJdk.get(),
                            "-Dglassbox.examplesDir=" + examplesDir,
                            "-Dglassbox.localRepo=" + localRepo,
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

tasks.named("check") {
    dependsOn(testing.suites.named("functionalTest"))
}
