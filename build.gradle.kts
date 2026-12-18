plugins {
    base
    jacoco
}

description = "GlassBox – test-only access to private members, without reflection."

// Coverage of all modules together: a module's code is also exercised by the tests of the modules
// that use it (the rule engine by the compiler plugin, the fix engine by the NetBeans hints).
// Modules whose tests run a shaded jar name its classes in "coverageClasses".
val coverageReport = tasks.register<JacocoReport>("coverageReport") {
    description = "Reports the test coverage of all modules together (build/reports/coverage)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    reports {
        html.required = true
        html.outputLocation = layout.buildDirectory.dir("reports/coverage/html")
        csv.required = true
        csv.outputLocation = layout.buildDirectory.file("reports/coverage/coverage.csv")
        xml.required = false
    }
}
// Tasks that run the plugin or an agent in a JVM of their own (a TestKit daemon, a headless
// Eclipse, the jdt.ls started by the VS Code integration test): their JaCoCo agent, wired where
// that task is defined, writes into the same module's build/jacoco/, so the glob above already
// picks their data up. They only need to run before coverageReport does.
val extraCoverageTasks = listOf("functionalTest", "eclipseIntegrationTest")

subprojects {
    val module = this
    pluginManager.withPlugin("jacoco") {
        afterEvaluate {
            coverageReport.configure {
                dependsOn(module.tasks.named("test"))
                for (taskName in extraCoverageTasks) {
                    if (module.tasks.names.contains(taskName)) {
                        dependsOn(module.tasks.named(taskName))
                    }
                }
                executionData.from(
                    module.layout.buildDirectory.dir("jacoco").map { dir ->
                        module.fileTree(dir).include("*.exec")
                    },
                )
                val main = module.the<SourceSetContainer>()["main"]
                sourceDirectories.from(main.allJava.srcDirs)
                classDirectories.from(
                    if (module.extra.has("coverageClasses")) module.extra["coverageClasses"] else main.output.classesDirs,
                )
            }
        }
    }
}

// Per-package floors: the line/branch coverage coverageReport measured when this was written,
// rounded down to the next 5%, so today's build passes and a regression below the rounded value
// fails. Raise a number only after coverageReport shows the package really covers more (see
// CONTRIBUTING.md). A null branch floor means the package has no branches to cover.
val packageCoverageFloors: Map<String, Pair<Int, Int?>> = mapOf(
    "com.macstab.glassbox.agent" to (90 to 95),
    "com.macstab.glassbox.api" to (0 to null),
    "com.macstab.glassbox.core" to (90 to 90),
    "com.macstab.glassbox.core.internal" to (95 to 80),
    "com.macstab.glassbox.eclipse" to (60 to 50),
    "com.macstab.glassbox.gradle" to (90 to 80),
    "com.macstab.glassbox.gradle.internal" to (95 to 90),
    "com.macstab.glassbox.javac" to (85 to 70),
    "com.macstab.glassbox.javac.agent" to (70 to 50),
    "com.macstab.glassbox.jdt" to (70 to 50),
    "com.macstab.glassbox.jdt.fixes" to (75 to 55),
    "com.macstab.glassbox.jdtls" to (30 to 35),
    "com.macstab.glassbox.netbeans" to (55 to 60),
    "com.macstab.glassbox.netbeans.hints" to (75 to 60),
    "com.macstab.glassbox.rules" to (95 to 90),
)

fun minimumFraction(percent: Int) = percent.toBigDecimal().divide(100.toBigDecimal())

val coverageVerification = tasks.register<JacocoCoverageVerification>("coverageVerification") {
    description = "Fails if a package's coverage drops below the floors in packageCoverageFloors."
    executionData.from(coverageReport.map { it.executionData })
    sourceDirectories.from(coverageReport.map { it.sourceDirectories })
    classDirectories.from(coverageReport.map { it.classDirectories })
    violationRules {
        for ((pkg, floors) in packageCoverageFloors) {
            val (lineFloor, branchFloor) = floors
            rule {
                element = "PACKAGE"
                includes = listOf(pkg)
                limit {
                    counter = "LINE"
                    minimum = minimumFraction(lineFloor)
                }
                if (branchFloor != null) {
                    limit {
                        counter = "BRANCH"
                        minimum = minimumFraction(branchFloor)
                    }
                }
            }
        }
    }
}

// Expensive (runs every module's tests plus the TestKit, Eclipse and jdt.ls integration tests), so
// it is not part of check; CI runs it as its own step.
tasks.register("coverageCheck") {
    description = "Runs coverageReport, then fails on a coverage regression in any package."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    dependsOn(coverageReport, coverageVerification)
}

// Everything a release needs, in one command: the IntelliJ plugin is a build of its own (the
// IntelliJ Platform plugin needs its own Gradle setup) and the VS Code extension is tested by npm,
// so neither is part of check.
val windows = System.getProperty("os.name").lowercase().contains("windows")
val intellijTest = tasks.register<Exec>("intellijTest") {
    description = "Runs the tests of the IntelliJ plugin (ide/intellij, a separate build)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    workingDir = file("ide/intellij")
    commandLine(if (windows) listOf("cmd", "/c", "..\\..\\gradlew.bat", "test") else listOf("../../gradlew", "test"))
}
val vscodeTest = tasks.register<Exec>("vscodeTest") {
    description = "Runs the unit tests of the VS Code extension (npm test in ide/vscode)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    workingDir = file("ide/vscode")
    val npm = providers.gradleProperty("glassbox.npm").orElse(if (windows) "npm.cmd" else "npm")
    doFirst { commandLine(npm.get(), "test") }
}
tasks.register("checkAll") {
    description = "Runs check, the coverage gate, the IntelliJ plugin tests and the VS Code tests."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    // "check" here would only name the root project's own (empty) check task.
    dependsOn(subprojects.map { "${it.path}:check" })
    dependsOn("coverageCheck", intellijTest, vscodeTest)
}

// Stage 1: compile and every module's unit tests once, on the default JDK. Stage 2, the matrix (the
// other JDKs, the Maven and Gradle variants, the IDE integration tests), starts only when stage 1
// passed: each matrix task depends on ":unitTests" in its own module's build file, and they all run
// in parallel. CI runs the stages as separate jobs and skips the gate there with -x :unitTests.
val unitTests = tasks.register("unitTests") {
    description = "Compiles every module, checks its Javadoc and runs its unit tests on the default JDK."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    // The Maven plugin is built by Maven; its tests are the Maven integration tests of stage 2.
    val modules = subprojects.filter { it.path != ":glassbox-maven-plugin" }
    dependsOn(modules.map { "${it.path}:test" })
    // Javadoc fails on warnings; checked here, not first when a release builds the javadoc jars.
    dependsOn(modules.filter { it.plugins.hasPlugin("java") }.map { "${it.path}:javadoc" })
    // The build's own helpers (build-logic), such as the OSGi version of the IDE bundles.
    dependsOn(gradle.includedBuild("build-logic").task(":test"))
}
listOf(intellijTest, vscodeTest).forEach { it.configure { dependsOn(unitTests) } }

// ./gradlew releaseToCentral: hands what the OSSRH publish tasks and the Maven plugin deploy staged over to
// the Central Portal as one deployment, which is then published by hand on central.sonatype.com
// (RELEASE.md). Local only: it needs the owner's ossrhUsername / ossrhPassword.
tasks.register("releaseToCentral") {
    group = "publishing"
    description = "Hands the staged deployment over to Maven Central via the Central Portal API."
    // Read when the task is configured: the action below touches no project state.
    val centralUsername = providers.gradleProperty("ossrhUsername")
    val centralPassword = providers.gradleProperty("ossrhPassword")
    val releaseGroup = project.group.toString()
    val releaseVersion = project.version.toString()
    doLast {
        val username = centralUsername.orNull
        val password = centralPassword.orNull
        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            throw GradleException("Maven Central credentials missing: add ossrhUsername / ossrhPassword to ~/.gradle/gradle.properties.")
        }
        logger.lifecycle("Handing the staged deployment of $releaseGroup $releaseVersion over to the Central Portal…")
        val apiUrl = "https://ossrh-staging-api.central.sonatype.com/manual/upload/defaultRepository/com.macstab"
        // The Central Portal takes the user token as `Authorization: Bearer base64(user:password)`. The header
        // goes to curl through its config on stdin, not the command line, where every local user could read it;
        // --fail-with-body turns an HTTP error into a failed exit.
        val process = ProcessBuilder("curl", "--fail-with-body", "--config", "-", "-X", "POST", apiUrl)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        process.outputStream.bufferedWriter().use { config ->
            val token = java.util.Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
            config.write("header = \"Authorization: Bearer $token\"\n")
        }
        if (process.waitFor() != 0) {
            throw GradleException("The Central Portal refused the deployment; see the response above.")
        }
        logger.lifecycle("Handed over. Review and publish it on https://central.sonatype.com -> Deployments.")
    }
}
