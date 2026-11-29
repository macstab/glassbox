import java.time.Duration

plugins {
    id("glassbox.java-conventions")
}

description = "Eclipse plugin: quick fixes, the reflection rewrite and the agent setup for GlassBox."

// The Eclipse platform at compile time only; Eclipse provides it at runtime. Not transitive: the
// platform's own POMs name SWT by platform properties Gradle cannot resolve.
val eclipse: Configuration = configurations.create("eclipse") {
    isTransitive = false
}
configurations.compileOnly { extendsFrom(eclipse) }
configurations.testImplementation { extendsFrom(eclipse) }

// Bundled into the plugin jar (Bundle-ClassPath).
val bundled: Configuration = configurations.create("bundled") {
    isTransitive = false
}

dependencies {
    implementation(project(":glassbox-jdt-fixes"))
    implementation(project(":glassbox-rules"))
    eclipse(libs.jdt.core)
    for (module in listOf(
        "org.eclipse.jdt:org.eclipse.jdt.ui:3.39.0",
        "org.eclipse.platform:org.eclipse.ltk.core.refactoring:3.16.0",
        "org.eclipse.platform:org.eclipse.jface.text:3.31.100",
        "org.eclipse.platform:org.eclipse.jface:3.40.0",
        "org.eclipse.platform:org.eclipse.text:3.14.800",
        "org.eclipse.platform:org.eclipse.ui.workbench:3.140.0",
        "org.eclipse.platform:org.eclipse.core.runtime:3.35.0",
        "org.eclipse.platform:org.eclipse.equinox.common:3.20.300",
        "org.eclipse.platform:org.eclipse.core.resources:3.24.100",
        "org.eclipse.platform:org.eclipse.core.jobs:3.15.700",
        "org.eclipse.platform:org.eclipse.osgi:3.24.0",
        "org.eclipse.platform:org.eclipse.swt.gtk.linux.x86_64:3.135.0",
    )) {
        eclipse(module)
    }
    bundled(project(":glassbox-jdt-fixes"))
    bundled(project(":glassbox-rules"))
    bundled(project(path = ":glassbox-jdt", configuration = "shadowRuntimeElements"))
    testImplementation(libs.jdt.core)
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}
tasks.matching { it.name == "testJdk17" }.configureEach {
    enabled = false
}

// The installable bundle: drop it into eclipse/dropins.
val bundle = tasks.register<Jar>("bundle") {
    group = "build"
    description = "Builds the Eclipse plugin bundle with its libraries."
    archiveBaseName = "com.macstab.glassbox.eclipse"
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
                name.startsWith("glassbox-jdt") -> "glassbox-jdt-agent.jar"
                else -> name
            }
        }
    }
    val bundleVersion = project.version.toString().replace("-SNAPSHOT", ".qualifier")
    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "com.macstab.glassbox.eclipse;singleton:=true",
            "Bundle-Name" to "GlassBox",
            "Bundle-Vendor" to "Macstab GmbH",
            "Bundle-Version" to bundleVersion,
            "Bundle-RequiredExecutionEnvironment" to "JavaSE-21",
            "Bundle-ActivationPolicy" to "lazy",
            "Bundle-ClassPath" to ".,lib/glassbox-jdt-fixes.jar,lib/glassbox-rules.jar",
            "Require-Bundle" to listOf(
                "org.eclipse.core.runtime",
                "org.eclipse.core.resources",
                "org.eclipse.jdt.core",
                "org.eclipse.jdt.ui",
                "org.eclipse.jface",
                "org.eclipse.jface.text",
                "org.eclipse.ltk.core.refactoring",
                "org.eclipse.text",
                "org.eclipse.ui",
                "org.eclipse.ui.workbench",
            ).joinToString(","),
        )
    }
}
tasks.named("assemble") { dependsOn(bundle) }

// ------------------------------------------------------------------ integration test
// A headless Eclipse (Equinox with JDT and the workbench bundles from Maven Central) runs the
// plugin with the agent on a real workspace; see Scenario.

val itLibrary = sourceSets.create("itLibrary")
val integrationTest = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets.main.get().output + eclipse + configurations.compileClasspath.get()
}
tasks.named<JavaCompile>("compileItLibraryJava") { options.release = 21 }

val swt = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    when {
        os.contains("mac") -> "cocoa.macosx." + if (arm) "aarch64" else "x86_64"
        os.contains("win") -> "win32.win32." + if (arm) "aarch64" else "x86_64"
        else -> "gtk.linux." + if (arm) "aarch64" else "x86_64"
    }
}
val eclipseRuntime: Configuration = configurations.create("eclipseRuntime") {
    exclude(group = "org.eclipse.platform", module = "org.eclipse.swt.\${osgi.platform}")
}
val eclipseRuntimeExtra: Configuration = configurations.create("eclipseRuntimeExtra") {
    isTransitive = false
}
dependencies {
    eclipseRuntime("org.eclipse.jdt:org.eclipse.jdt.ui:3.39.0")
    eclipseRuntime("org.eclipse.platform:org.eclipse.swt.$swt:3.135.0")
    eclipseRuntime("org.apache.felix:org.apache.felix.scr:2.2.12")
    eclipseRuntime("org.osgi:org.osgi.service.component:1.5.1")
    eclipseRuntime("org.osgi:org.osgi.util.promise:1.3.0")
    eclipseRuntime("org.osgi:org.osgi.util.function:1.2.0")
    // The e4 bundles import jakarta.annotation [2.1,3); in one configuration Gradle keeps only 3.x.
    eclipseRuntimeExtra("jakarta.annotation:jakarta.annotation-api:2.1.1")
}

val itLibraryJar = tasks.register<Jar>("itLibraryJar") {
    archiveBaseName = "it-library"
    destinationDirectory = layout.buildDirectory.dir("it")
    from(itLibrary.output)
}
val itFragment = tasks.register<Jar>("itFragment") {
    archiveBaseName = "com.macstab.glassbox.eclipse.it"
    destinationDirectory = layout.buildDirectory.dir("it")
    from(integrationTest.output)
    from(file("fragment.xml"))
    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "com.macstab.glassbox.eclipse.it;singleton:=true",
            "Bundle-Version" to "1.0.0",
            "Fragment-Host" to "com.macstab.glassbox.eclipse",
            "Require-Bundle" to "org.eclipse.equinox.app",
            "Import-Package" to "org.osgi.framework",
        )
    }
}

// The SVG image loader of SWT is not on Maven Central; headless, nothing renders images, so a
// fragment that only provides its capability lets the UI bundles resolve.
val itSvgStub = tasks.register<Jar>("itSvgStub") {
    archiveBaseName = "org.eclipse.swt.svg.stub"
    destinationDirectory = layout.buildDirectory.dir("it")
    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "org.eclipse.swt.svg.stub",
            "Bundle-Version" to "1.0.0",
            "Fragment-Host" to "org.eclipse.swt",
            "Provide-Capability" to "eclipse.swt;image.format=svg",
        )
    }
}

val eclipseIntegrationTest = tasks.register<JavaExec>("eclipseIntegrationTest") {
    group = "verification"
    description = "Runs the plugin in a headless Eclipse with the agent on a real workspace."
    val runtime = files(eclipseRuntime, eclipseRuntimeExtra)
    val plugin = bundle.flatMap { it.archiveFile }
    val fragment = itFragment.flatMap { it.archiveFile }
    val svg = itSvgStub.flatMap { it.archiveFile }
    val library = itLibraryJar.flatMap { it.archiveFile }
    val annotations = files(project(":glassbox-annotation").tasks.named("jar"), project(":glassbox-api").tasks.named("jar"))
    val agent = bundled.filter { it.name.startsWith("glassbox-jdt-") && !it.name.startsWith("glassbox-jdt-fixes") }
    val work = layout.buildDirectory.dir("it/eclipse")
    inputs.files(runtime, plugin, fragment, library, annotations)
    dependsOn(bundle, itFragment, itSvgStub, itLibraryJar, annotations)
    classpath(runtime.filter { it.name.startsWith("org.eclipse.osgi-") })
    mainClass = "org.eclipse.core.runtime.adaptor.EclipseStarter"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    timeout = Duration.ofMinutes(5)
    doFirst {
        val dir = work.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        val bundles = (runtime.files.filter { !it.name.startsWith("org.eclipse.osgi-") } +
            plugin.get().asFile + fragment.get().asFile + svg.get().asFile)
            .joinToString(",") { file ->
                val start = when {
                    file.name.startsWith("org.eclipse.equinox.common-") -> "@2:start"
                    file.name.startsWith("org.apache.felix.scr-") -> "@1:start"
                    file.name.startsWith("org.eclipse.core.runtime-") -> "@start"
                    else -> ""
                }
                "reference:" + file.toURI() + start
            }
        dir.resolve("configuration").mkdirs()
        dir.resolve("configuration/config.ini").writeText(
            "osgi.bundles=" + bundles.replace("\\", "/") + "\n" +
                "osgi.bundles.defaultStartLevel=4\n" +
                "eclipse.application=com.macstab.glassbox.eclipse.scenario\n" +
                "eclipse.ignoreApp=false\n",
        )
        args(
            "-configuration", dir.resolve("configuration").toURI().toString(),
            "-data", dir.resolve("workspace").absolutePath,
            "-consoleLog", "-nosplash",
        )
        jvmArgs("-javaagent:" + agent.singleFile.absolutePath)
        systemProperty("glassbox.it.result", dir.resolve("result.txt").absolutePath)
        systemProperty(
            "glassbox.it.libraries",
            (annotations.files + library.get().asFile).joinToString(File.pathSeparator) { it.absolutePath },
        )
    }
    doLast {
        val result = work.get().asFile.resolve("result.txt")
        val text = if (result.isFile) result.readText() else "no result: the application did not run"
        if (text != "OK") {
            throw GradleException("The Eclipse integration test failed:\n$text")
        }
    }
}
tasks.named("check") { dependsOn(eclipseIntegrationTest) }
