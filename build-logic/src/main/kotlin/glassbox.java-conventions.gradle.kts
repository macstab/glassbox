import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    `java-library`
    jacoco
    id("com.diffplug.spotless")
}

val libs = the<VersionCatalogsExtension>().named("libs")

/**
 * JDKs every module's tests run on: the LTS releases plus the latest GA release. The first one is
 * the default `test` task; all of them are provisioned through toolchains.
 */
val testJdks = providers.gradleProperty("glassbox.testJdks").get().split(",").map { it.trim().toInt() }

/**
 * The newest early-access JDK, from `-Pglassbox.jdkEa=<JAVA_HOME>` or `GLASSBOX_JDK_EA`
 * (see `scripts/fetch-ea-jdk.sh`). Toolchains cannot provision early-access builds.
 */
val eaJdkHome = providers.gradleProperty("glassbox.jdkEa").orElse(providers.environmentVariable("GLASSBOX_JDK_EA"))
val requireEaJdk = providers.gradleProperty("glassbox.requireEaJdk").map { it.toBoolean() }.orElse(false)

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial"))
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.add("-Werror")
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addBooleanOption("Xdoclint:all", true)
        addBooleanOption("Werror", true)
        addStringOption("Xmaxwarns", "1000")
    }
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

dependencies {
    compileOnly(libs.findLibrary("jspecify").get())
    testCompileOnly(libs.findLibrary("jspecify").get())
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testImplementation(libs.findLibrary("assertj").get())
    testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

// The only ordering in a build: formatting is checked before any test runs. Everything else runs in
// parallel.
tasks.withType<Test>().configureEach {
    mustRunAfter("spotlessCheck")
}

fun Test.configureCommon(jdk: Int) {
    useJUnitPlatform { excludeTags("performance") }
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk) }
    systemProperty("glassbox.test.jdk", jdk)
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.named<Test>("test") {
    configureCommon(testJdks.first())
}

val testSourceSet = sourceSets.named("test")
val jdkTests = testJdks.drop(1).map { jdk ->
    tasks.register<Test>("testJdk$jdk") {
        description = "Runs the unit tests on JDK $jdk."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = testSourceSet.get().output.classesDirs
        classpath = testSourceSet.get().runtimeClasspath
        configureCommon(jdk)
        dependsOn(":unitTests")
    }
}

val eaTest = if (eaJdkHome.isPresent) {
    tasks.register<Test>("testJdkEa") {
        description = "Runs the unit tests on the early-access JDK at ${eaJdkHome.get()}."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = testSourceSet.get().output.classesDirs
        classpath = testSourceSet.get().runtimeClasspath
        val windows = System.getProperty("os.name").lowercase().contains("windows")
        executable = eaJdkHome.get() + "/bin/java" + if (windows) ".exe" else ""
        useJUnitPlatform { excludeTags("performance") }
        systemProperty("glassbox.test.jdk", "ea")
        dependsOn(":unitTests")
        testLogging {
            events("failed", "skipped")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }
} else {
    if (requireEaJdk.get()) {
        throw GradleException(
            "glassbox.requireEaJdk is set, but no early-access JDK is configured. " +
                "Run: export GLASSBOX_JDK_EA=\"\$(scripts/fetch-ea-jdk.sh)\"")
    }
    null
}

// Coverage of the default test task, also of the JVMs the tests start themselves (the compiler
// agents run in a forked compiler): those get the JaCoCo agent through -Dglassbox.forkedJvmArgs
// and write build/jacoco/forked.exec. The root project's coverageReport adds all modules up.
val jacocoAgentFiles: FileCollection = configurations["jacocoAgent"]
val jacocoForkedAgent = tasks.register<Sync>("jacocoForkedAgent") {
    description = "Extracts the JaCoCo agent for JVMs the tests start themselves."
    from(zipTree(jacocoAgentFiles.elements.map { it.single().asFile }))
    include("jacocoagent.jar")
    into(layout.buildDirectory.dir("jacoco-agent"))
}
tasks.withType<Test>().configureEach {
    val coverage = name == "test"
    extensions.configure<JacocoTaskExtension> { isEnabled = coverage }
    if (coverage) {
        val agentDir = jacocoForkedAgent.map { it.destinationDir }
        val forked = layout.buildDirectory.file("jacoco/forked.exec")
        inputs.files(jacocoForkedAgent).withPropertyName("jacocoForkedAgent")
            .withNormalizer(ClasspathNormalizer::class)
        outputs.file(forked).optional().withPropertyName("jacocoForked")
        doFirst { forked.get().asFile.delete() }
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf(
                "-Dglassbox.forkedJvmArgs=-javaagent:" +
                    agentDir.get().resolve("jacocoagent.jar").absolutePath +
                    "=destfile=" + forked.get().asFile.absolutePath +
                    ",append=true,inclbootstrapclasses=true,includes=com.macstab.glassbox.*,excludes=com.macstab.glassbox.shaded.*",
            )
        })
    }
}

tasks.named("check") {
    dependsOn(jdkTests)
    if (eaTest != null) {
        dependsOn(eaTest)
    }
}

spotless {
    java {
        target("src/**/*.java")
        googleJavaFormat(libs.findVersion("googleJavaFormat").get().requiredVersion)
        importOrder("java", "javax", "org", "com", "")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
        licenseHeader("/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */")
    }
    kotlinGradle {
        target("*.gradle.kts")
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// Wall-clock benchmarks need an idle machine: run them alone, `./gradlew performanceTest`.
tasks.register<Test>("performanceTest") {
    description = "Runs the performance tests; start it on its own, never together with other builds."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = testSourceSet.get().output.classesDirs
    classpath = testSourceSet.get().runtimeClasspath
    useJUnitPlatform { includeTags("performance") }
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(testJdks.first()) }
    outputs.upToDateWhen { false }
    testLogging {
        events("failed", "skipped")
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
    }
}
