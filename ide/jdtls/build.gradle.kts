import java.net.URI

plugins {
    id("glassbox.java-conventions")
}

description = "Extension bundle of the Java language server (VS Code): the GlassBox fixes as a command."

// The interface of the language server for command handlers, for compiling only.
val jdtlsApi = sourceSets.create("jdtlsApi")

val bundled: Configuration = configurations.create("bundled") {
    isTransitive = false
}

dependencies {
    implementation(project(":glassbox-jdt-fixes"))
    compileOnly(jdtlsApi.output)
    compileOnly(libs.jdt.core)
    "jdtlsApiCompileOnly"(libs.jdt.core)
    compileOnly("org.eclipse.platform:org.eclipse.core.resources:3.24.100") { isTransitive = false }
    compileOnly("org.eclipse.platform:org.eclipse.equinox.common:3.20.300") { isTransitive = false }
    compileOnly("org.eclipse.platform:org.eclipse.text:3.14.800") { isTransitive = false }
    testImplementation(libs.jdt.core)
    testImplementation(jdtlsApi.output)
    testImplementation("org.eclipse.platform:org.eclipse.core.resources:3.24.100") { isTransitive = false }
    bundled(project(":glassbox-jdt-fixes"))
    bundled(project(":glassbox-rules"))
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}
tasks.matching { it.name == "testJdk17" }.configureEach {
    enabled = false
}

// The bundle the VS Code extension hands to the language server (contributes.javaExtensions).
val bundle = tasks.register<Jar>("bundle") {
    group = "build"
    description = "Builds the language server bundle with its libraries."
    archiveBaseName = "com.macstab.glassbox.jdtls"
    archiveVersion = project.version.toString()
    destinationDirectory = layout.buildDirectory.dir("bundle")
    from(sourceSets.main.get().output)
    from(file("plugin.xml"))
    into("lib") {
        from(bundled)
        rename { name ->
            when {
                name.startsWith("glassbox-jdt-fixes") -> "glassbox-jdt-fixes.jar"
                name.startsWith("glassbox-rules") -> "glassbox-rules.jar"
                else -> name
            }
        }
    }
    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "com.macstab.glassbox.jdtls;singleton:=true",
            "Bundle-Name" to "GlassBox for the Java language server",
            "Bundle-Vendor" to "Macstab GmbH",
            "Bundle-Version" to project.version.toString().replace("-SNAPSHOT", ".qualifier"),
            "Bundle-RequiredExecutionEnvironment" to "JavaSE-21",
            "Bundle-ActivationPolicy" to "lazy",
            "Bundle-ClassPath" to ".,lib/glassbox-jdt-fixes.jar,lib/glassbox-rules.jar",
            "Require-Bundle" to listOf(
                "org.eclipse.core.runtime",
                "org.eclipse.core.resources",
                "org.eclipse.jdt.core",
                "org.eclipse.jdt.ls.core",
                "org.eclipse.text",
            ).joinToString(","),
        )
    }
}
tasks.named("assemble") { dependsOn(bundle) }

// ------------------------------------------------------------------ integration test
// The real Java language server (the one the Red Hat Java extension of VS Code runs), with the
// agent and this bundle, driven over LSP by the integration test of the VS Code extension.

val jdtlsVersion = "1.63.0"
val jdtlsBuild = "202610191322"
val jdtlsArchive = layout.buildDirectory.file("jdtls/jdt-language-server-$jdtlsVersion.tar.gz")

val downloadJdtls = tasks.register("downloadJdtls") {
    description = "Downloads the Java language server $jdtlsVersion."
    val target = jdtlsArchive
    val url = "https://download.eclipse.org/jdtls/milestones/$jdtlsVersion/" +
        "jdt-language-server-$jdtlsVersion-$jdtlsBuild.tar.gz"
    outputs.file(target)
    doLast {
        val file = target.get().asFile
        file.parentFile.mkdirs()
        URI(url).toURL().openStream().use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }
}

val extractJdtls = tasks.register<Sync>("extractJdtls") {
    dependsOn(downloadJdtls)
    from(jdtlsArchive.map { tarTree(resources.gzip(it)) })
    into(layout.buildDirectory.dir("jdtls/server"))
}

val jdtlsIntegrationTest = tasks.register<Exec>("jdtlsIntegrationTest") {
    group = "verification"
    description = "Runs the VS Code code actions against the real Java language server with the agent."
    val server = layout.buildDirectory.dir("jdtls/server")
    val plugin = bundle.flatMap { it.archiveFile }
    val agent = files(project(":glassbox-jdt").tasks.named("shadowJar"))
    val libraries = files(
        project(":glassbox-annotation").tasks.named("jar"),
        project(":glassbox-api").tasks.named("jar"),
        project(":glassbox-eclipse").tasks.named("itLibraryJar"),
    )
    dependsOn(extractJdtls, bundle, agent, libraries)
    inputs.files(plugin, agent, libraries)
    inputs.dir(rootProject.file("ide/vscode")).withPropertyName("extension")
    workingDir = rootProject.file("ide/vscode")
    // The language server $jdtlsVersion runs on Java 25 and newer.
    val java = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    val logFile = layout.buildDirectory.file("jdtls/server.log")
    // -Pglassbox.node=/path/to/node where node is not on the PATH of the Gradle daemon.
    val node = providers.gradleProperty("glassbox.node").orElse("node")
    // GLASSBOX_JACOCO_AGENT: the -javaagent argument for the jdt.ls JVM the test starts (see
    // ide/vscode/test/integration/jdtls.test.js); writes build/jacoco/jdtlsIntegrationTest.exec,
    // which the root coverageReport picks up like any other module's build/jacoco/*.exec.
    val jacocoForkedAgent = tasks.named<Sync>("jacocoForkedAgent")
    val jacocoAgentJar = jacocoForkedAgent.map { it.destinationDir.resolve("jacocoagent.jar") }
    val jacocoExec = layout.buildDirectory.file("jacoco/jdtlsIntegrationTest.exec")
    inputs.files(jacocoForkedAgent)
    outputs.file(jacocoExec).optional().withPropertyName("jacocoJdtlsIntegrationTest")
    dependsOn(jacocoForkedAgent)
    commandLine("node", "--test", "test/integration/jdtls.test.js")
    doFirst {
        jacocoExec.get().asFile.delete()
        executable = node.get()
        environment("GLASSBOX_JDTLS_HOME", server.get().asFile.absolutePath)
        environment("GLASSBOX_BUNDLE", plugin.get().asFile.absolutePath)
        environment("GLASSBOX_AGENT", agent.singleFile.absolutePath)
        environment("GLASSBOX_LIBRARIES", libraries.files.joinToString(File.pathSeparator) { it.absolutePath })
        environment("JAVA_HOME", java.get().metadata.installationPath.asFile.absolutePath)
        // On a failure the whole LSP conversation lands here.
        environment("GLASSBOX_IT_LOG", logFile.get().asFile.absolutePath)
        environment(
            "GLASSBOX_JACOCO_AGENT",
            "-javaagent:" + jacocoAgentJar.get().absolutePath +
                "=destfile=" + jacocoExec.get().asFile.absolutePath +
                ",append=true,includes=com.macstab.glassbox.*",
        )
    }
}
