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
    compileOnly("org.eclipse.platform:org.eclipse.equinox.common:3.21.0") { isTransitive = false }
    compileOnly("org.eclipse.platform:org.eclipse.text:3.14.800") { isTransitive = false }
    testImplementation(libs.jdt.core)
    testImplementation(jdtlsApi.output)
    testImplementation("org.eclipse.platform:org.eclipse.core.resources:3.24.100") { isTransitive = false }
    // The Java model and the workspace need a running language server: the tests mock its entry points.
    testImplementation(libs.mockito.core)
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
            "Bundle-Vendor" to "Macstab GmbH / Christian Schnapka",
            "Bundle-Version" to OsgiVersion.of(project.version.toString()),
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
    dependsOn(":unitTests")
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
    // No coverage agent in the jdt.ls JVM: with JaCoCo's instrumentation and OSGi boot delegation
    // the agent's decisions came too late under load and the test failed; an end-to-end test must
    // run the product as users do.
    commandLine("node", "--test", "test/integration/jdtls.test.js")
    doFirst {
        executable = node.get()
        environment("GLASSBOX_JDTLS_HOME", server.get().asFile.absolutePath)
        environment("GLASSBOX_BUNDLE", plugin.get().asFile.absolutePath)
        environment("GLASSBOX_AGENT", agent.singleFile.absolutePath)
        environment("GLASSBOX_LIBRARIES", libraries.files.joinToString(File.pathSeparator) { it.absolutePath })
        environment("JAVA_HOME", java.get().metadata.installationPath.asFile.absolutePath)
        // On a failure the whole LSP conversation lands here.
        environment("GLASSBOX_IT_LOG", logFile.get().asFile.absolutePath)
    }
}

// ./gradlew :glassbox-jdtls:runVsCode: like runIde for IntelliJ. Packages the extension (ide/vscode, as for a
// release: npm run package), installs it into a VS Code profile of its own (extensions under .sandbox, kept by
// `clean`; user data under ~/.glassbox/sandbox/vscode),
// with Language Support for Java by Red Hat, and opens examples/gradle-basic; the normal VS Code profile is not
// touched. -Pglassbox.code=/path/to/code, -Pglassbox.npm=/path/to/npm if they are not on the PATH.
tasks.register("runVsCode") {
    group = "run"
    description = "Starts VS Code with the packaged GlassBox extension in a sandbox profile."
    dependsOn(":glassbox-jdt:shadowJar", bundle)
    val code = providers.gradleProperty("glassbox.code").orElse("code")
    val npm = providers.gradleProperty("glassbox.npm").orElse("npm")
    val extension = rootProject.file("ide/vscode")
    val example = rootProject.file("examples/gradle-basic")
    val sandbox = layout.projectDirectory.dir(".sandbox")
    val version = project.version.toString()
    val jdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
        .map { it.metadata.installationPath.asFile.absolutePath }
    doLast {
        fun run(vararg command: String) =
            check(ProcessBuilder(*command).directory(extension).inheritIO().start().waitFor() == 0) { command.joinToString(" ") }
        // The extension as users get it: the agent and the server bundle of this build inside, packaged; the
        // README's images stay inside the extension, so its page shows them before they are on GitHub.
        check(
            ProcessBuilder(npm.get(), "run", "package").directory(extension).inheritIO()
                .apply {
                    environment()["GLASSBOX_LOCAL"] = "1"
                    // This build's version, also with -Pversion: the vsix, agent and bundle all carry it.
                    environment()["GLASSBOX_VERSION"] = version
                }.start().waitFor() == 0,
        ) { "npm run package" }
        val vsix = File(extension, "glassbox-$version.vsix")
        val root = sandbox.asFile
        // The user data, with the language server's workspace, lies outside the repository: Eclipse, under the
        // language server, refuses to import a project (here the included GlassBox build of the examples) whose
        // directory contains the workspace, and @GlassBox would stay unresolved.
        val userData = File(System.getProperty("user.home"), ".glassbox/sandbox/vscode")
        // The language server's workspaces start empty: from a cached one it imports only the opened
        // example and drops the projects of the GlassBox build it includes (../..), with @GlassBox then
        // unresolved; a fresh import takes them all.
        File(userData, "User/workspaceStorage").deleteRecursively()
        val profile = listOf(
            "--user-data-dir", userData.absolutePath,
            "--extensions-dir", File(root, "extensions").absolutePath,
        )
        if (File(root, "extensions").listFiles { f -> f.name.startsWith("redhat.java-") }.isNullOrEmpty()) {
            run(code.get(), *profile.toTypedArray(), "--install-extension", "redhat.java")
        }
        run(code.get(), *profile.toTypedArray(), "--install-extension", vsix.absolutePath, "--force")
        // The examples build GlassBox from source, which needs JDK 25; the Gradle build server of Microsoft's
        // Gradle extension (part of the Extension Pack for Java) does not import their composite build, so the
        // projects are imported by the language server's own Gradle support.
        File(userData, "User").apply {
            mkdirs()
            val settings = File(this, "settings.json")
            val jdkHome = jdk.get().replace("\\", "\\\\")
            val wanted = mapOf(
                "java.import.gradle.java.home" to "\"$jdkHome\"",
                "java.gradle.buildServer.enabled" to "\"off\"",
            )
            val text = if (settings.isFile) settings.readText().trim() else "{}"
            val missing = wanted.filterKeys { !text.contains("\"$it\"") }
            if (missing.isNotEmpty()) {
                val body = text.removePrefix("{").removeSuffix("}").trim()
                val entries = missing.map { (key, value) -> "  \"$key\": $value" }
                settings.writeText("{\n" + (if (body.isEmpty()) "" else "  $body,\n") + entries.joinToString(",\n") + "\n}\n")
            }
        }
        logger.lifecycle("VS Code profile ${userData.absolutePath}, extensions ${root.absolutePath}; answer the agent prompt with 'Add', then reload.")
        run(code.get(), *profile.toTypedArray(), "--new-window", example.absolutePath)
    }
}
