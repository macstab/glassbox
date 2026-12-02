// The Maven plugin is built by the Maven wrapper (its descriptor and integration tests are Maven-native).
// Gradle publishes the GlassBox libraries to build/local-repo and runs the Maven build with the
// invoker integration tests for every supported Maven version and JDK.
plugins {
    id("glassbox.maven-build")
}

description = "Maven plugin (Maven 3 API): runs on Maven 3.9 and Maven 4."

val libraries = listOf("glassbox-annotation", "glassbox-api", "glassbox-rules", "glassbox-core", "glassbox-javac")
val publishLibraries = tasks.register("publishLibraries") {
    description = "Publishes the GlassBox libraries to build/local-repo for the Maven build."
    dependsOn(libraries.map { ":$it:publishAllPublicationsToLocalRepository" })
}

val maven4Version = providers.gradleProperty("glassbox.maven4Version").orElse("4.0.0-rc-7")
val maven4Archive = layout.buildDirectory.file(maven4Version.map { "maven4/apache-maven-$it-bin.tar.gz" })
val downloadMaven4 = tasks.register("downloadMaven4") {
    description = "Downloads the Maven 4 distribution used by the integration tests."
    val version = maven4Version
    val archive = maven4Archive
    inputs.property("version", version)
    outputs.file(archive)
    doLast {
        val target = archive.get().asFile
        target.parentFile.mkdirs()
        val url = java.net.URI(
            "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/${version.get()}/" +
                "apache-maven-${version.get()}-bin.tar.gz",
        ).toURL()
        url.openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
    }
}
val maven4Home = tasks.register<Sync>("unpackMaven4") {
    description = "Unpacks the Maven 4 distribution."
    from(downloadMaven4.map { tarTree(resources.gzip(maven4Archive.get().asFile)) }) {
        eachFile { path = path.substringAfter('/') }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("maven4/home"))
}

val windows = System.getProperty("os.name").lowercase().contains("windows")
val mvnw = rootProject.layout.projectDirectory.file(if (windows) "mvnw.cmd" else "mvnw").asFile.absolutePath
val buildJdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    .map { it.metadata.installationPath.asFile.absolutePath }
val eaJdk = providers.gradleProperty("glassbox.jdkEa").orElse(providers.environmentVariable("GLASSBOX_JDK_EA"))
val itJdks = providers.gradleProperty("glassbox.mavenJdks").orElse("17,21,25,27").get()
    .split(",").map { it.trim() }.filter { it.isNotEmpty() }
val localRepo = rootProject.layout.buildDirectory.dir("local-repo").get().asFile.absolutePath
// Maven's own local repository for this build: it caches a release version once and never again,
// so the GlassBox artifacts are removed from it before every Maven run.
val mavenRepository = rootProject.layout.buildDirectory.dir("m2-repo").get().asFile.absolutePath
// gradle.properties holds the one version of every artifact; the POM takes it as ${revision}.
val glassboxVersion = project.version.toString()

fun jdkHome(jdk: String): Provider<String> =
    if (jdk == "ea") eaJdk
    else javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk.toInt()) }
        .map { it.metadata.installationPath.asFile.absolutePath }

// GlassBox artifacts leave the shared Maven repository once, before all variants: each variant then
// resolves them from build/local-repo again, and the variants never delete under each other's feet.
val cleanMavenRepository = tasks.register("cleanMavenRepository") {
    description = "Removes the GlassBox artifacts from the Maven repository of the integration tests."
    val m2 = mavenRepository
    doLast { File(m2, "com/macstab/glassbox").deleteRecursively() }
}

val integrationTests = buildList {
    val jdks = itJdks + if (eaJdk.isPresent) listOf("ea") else emptyList()
    for (maven in listOf("3", "4")) {
        for (jdk in jdks) {
            val name = "mavenIt${maven}Jdk${jdk.replaceFirstChar { it.uppercase() }}"
            add(tasks.register<Exec>(name) {
                group = LifecycleBasePlugin.VERIFICATION_GROUP
                description = "Builds the Maven plugin and runs its integration tests on Maven $maven and JDK $jdk."
                dependsOn(publishLibraries, cleanMavenRepository, ":unitTests")
                if (maven == "4") {
                    dependsOn(maven4Home)
                }
                val itJavaHome = jdkHome(jdk)
                val itMavenHome = if (maven == "4") {
                    maven4Home.map { it.destinationDir.absolutePath }
                } else {
                    providers.provider { "" }
                }
                inputs.dir("src").withPropertyName("sources")
                inputs.file("pom.xml").withPropertyName("pom")
                inputs.dir(localRepo).withPropertyName("libraries")
                inputs.property("itJavaHome", itJavaHome)
                inputs.property("version", glassboxVersion)
                val reports = layout.buildDirectory.dir("it/$name")
                val buildDirectory = layout.buildDirectory.dir("mvn/$name")
                val variant = name
                outputs.dir(reports)
                // Locals only: the argument provider must not capture the build script.
                val repository = localRepo
                val revision = glassboxVersion
                val m2 = mavenRepository
                workingDir = projectDir
                executable = mvnw
                environment("JAVA_HOME", buildJdk.get())
                argumentProviders.add(CommandLineArgumentProvider {
                    buildList {
                        addAll(listOf("-B", "-ntp", "verify", "-Dglassbox.localRepo=$repository", "-Drevision=$revision", "-Dmaven.repo.local=$m2"))
                        // Own build directory per variant; the shared repository with file locks, safe
                        // for several Maven processes at once.
                        add("-Dglassbox.buildDirectory=${buildDirectory.get().asFile.absolutePath}")
                        add("-Dglassbox.flattenedPom=.flattened-pom-$variant.xml")
                        addAll(listOf("-Daether.syncContext.named.factory=file-lock", "-Daether.syncContext.named.nameMapper=file-gav"))
                        // Windows locks files mandatorily: with several variants resolving at once, the
                        // resolver's default of 5 attempts 50 ms apart gives up on a busy .lock file.
                        addAll(listOf("-Daether.named.file-lock.attempts=100", "-Daether.named.file-lock.sleepMillis=100"))
                        add("-Dglassbox.itJavaHome=${itJavaHome.get()}")
                        add("-Dinvoker.reportsDirectory=${reports.get().asFile.absolutePath}")
                        if (itMavenHome.get().isNotEmpty()) {
                            add("-Dglassbox.itMavenHome=${itMavenHome.get()}")
                        }
                    }
                })
            })
        }
    }
}

tasks.named("check") {
    dependsOn(integrationTests)
}

val mavenExamples = tasks.register<MavenGoldenTest>("mavenExamples") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Builds the Maven examples with and without GlassBox and requires identical jars."
    dependsOn(publishLibraries, cleanMavenRepository, ":unitTests")
    examples = rootProject.layout.projectDirectory.dir("examples")
    exampleNames = listOf("maven-basic", "maven-jpms")
    glassboxVersion = project.version.toString()
    pluginProject = layout.projectDirectory
    libraryRepository = rootProject.layout.buildDirectory.dir("local-repo")
    mavenWrapper = mvnw
    javaHome = buildJdk
    workDirectory = layout.buildDirectory.dir("maven-examples")
}

tasks.named("check") {
    dependsOn(mavenExamples)
}
