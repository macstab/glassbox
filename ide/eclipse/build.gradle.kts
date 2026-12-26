import java.util.Properties
import java.net.URI
import java.io.FileOutputStream
import java.util.zip.ZipFile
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
        "org.eclipse.jdt:org.eclipse.jdt.junit.core:3.15.0",
        "org.eclipse.platform:org.eclipse.ltk.core.refactoring:3.16.0",
        "org.eclipse.platform:org.eclipse.search:3.19.0",
        "org.eclipse.platform:org.eclipse.jface.text:3.31.100",
        "org.eclipse.platform:org.eclipse.jface:3.40.0",
        "org.eclipse.platform:org.eclipse.text:3.14.800",
        "org.eclipse.platform:org.eclipse.ui.workbench:3.140.0",
        "org.eclipse.platform:org.eclipse.ui.ide:3.23.200",
        "org.eclipse.platform:org.eclipse.ui.workbench.texteditor:3.20.200",
        "org.eclipse.platform:org.eclipse.core.runtime:3.35.0",
        "org.eclipse.platform:org.eclipse.core.commands:3.13.0",
        "org.eclipse.platform:org.eclipse.equinox.common:3.21.0",
        "org.eclipse.platform:org.eclipse.core.resources:3.24.100",
        "org.eclipse.platform:org.eclipse.core.jobs:3.15.900",
        "org.eclipse.platform:org.eclipse.osgi:3.24.300",
        "org.eclipse.platform:org.eclipse.swt.gtk.linux.x86_64:3.135.0",
    )) {
        eclipse(module)
    }
    bundled(project(":glassbox-jdt-fixes"))
    bundled(project(":glassbox-rules"))
    bundled(project(path = ":glassbox-jdt", configuration = "shadowRuntimeElements"))
    testImplementation(libs.jdt.core)
    testImplementation(libs.mockito.core)
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}
tasks.matching { it.name == "testJdk17" }.configureEach {
    enabled = false
}

// The plugin bundle: installed through the feature of the update site (as runEclipse does) or dropped into eclipse/dropins.
val bundle = tasks.register<Jar>("bundle") {
    group = "build"
    description = "Builds the Eclipse plugin bundle with its libraries."
    archiveBaseName = "com.macstab.glassbox.eclipse"
    archiveVersion = project.version.toString()
    destinationDirectory = layout.buildDirectory.dir("bundle")
    from(sourceSets.main.get().output)
    from(file("plugin.xml"))
    from(file("about.html"))
    // lib/glassbox-jdt-agent.jar bundles ASM (relocated, BSD-3-Clause): NOTICE and
    // THIRD-PARTY-NOTICES travel with the plugin bundle too (RELEASE.md).
    from(rootProject.layout.projectDirectory.file("LICENSE"))
    from(rootProject.layout.projectDirectory.file("NOTICE"))
    from(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES"))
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
    val bundleVersion = OsgiVersion.of(project.version.toString())
    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "com.macstab.glassbox.eclipse;singleton:=true",
            "Bundle-Name" to "GlassBox",
            "Bundle-Vendor" to "Macstab GmbH / Christian Schnapka",
            "Bundle-Version" to bundleVersion,
            "Bundle-RequiredExecutionEnvironment" to "JavaSE-21",
            "Bundle-ActivationPolicy" to "lazy",
            "Bundle-ClassPath" to ".,lib/glassbox-jdt-fixes.jar,lib/glassbox-rules.jar",
            "Require-Bundle" to listOf(
                "org.eclipse.core.runtime;bundle-version=\"3.35.0\"",
                "org.eclipse.core.resources;bundle-version=\"3.24.100\"",
                "org.eclipse.jdt.core;bundle-version=\"3.47.0\"",
                "org.eclipse.jdt.ui;bundle-version=\"3.39.0\"",
                "org.eclipse.jface;bundle-version=\"3.40.0\"",
                "org.eclipse.jface.text;bundle-version=\"3.31.100\"",
                "org.eclipse.ltk.core.refactoring;bundle-version=\"3.16.0\"",
                "org.eclipse.search;bundle-version=\"3.19.0\"",
                "org.eclipse.text;bundle-version=\"3.14.800\"",
                "org.eclipse.ui",
                "org.eclipse.ui.ide;bundle-version=\"3.23.200\"",
                "org.eclipse.ui.workbench;bundle-version=\"3.140.0\"",
                "org.eclipse.ui.workbench.texteditor;bundle-version=\"3.20.200\"",
                // Lower bounds: the versions the integration test runs on.
                // JUnit only for the advice on JUnit runs; without it the rest still works.
                "org.eclipse.jdt.junit.core;resolution:=optional",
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
    eclipseRuntime("org.apache.felix:org.apache.felix.scr:2.3.0")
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
    dependsOn(":unitTests")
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
    // Classes come from bundle jars, but they are the same class files the module's own
    // sourceDirectories describe, so the root coverageReport maps this exec file the same way it
    // maps build/jacoco/test.exec. The JaCoCo runtime needs boot delegation to see them from OSGi.
    val jacocoForkedAgent = tasks.named<Sync>("jacocoForkedAgent")
    val jacocoAgentJar = jacocoForkedAgent.map { it.destinationDir.resolve("jacocoagent.jar") }
    val jacocoExec = layout.buildDirectory.file("jacoco/eclipseIntegrationTest.exec")
    inputs.files(runtime, plugin, fragment, library, annotations, jacocoForkedAgent)
    outputs.file(jacocoExec).optional().withPropertyName("jacocoEclipseIntegrationTest")
    dependsOn(bundle, itFragment, itSvgStub, itLibraryJar, annotations, jacocoForkedAgent)
    classpath(runtime.filter { it.name.startsWith("org.eclipse.osgi-") })
    mainClass = "org.eclipse.core.runtime.adaptor.EclipseStarter"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    timeout = Duration.ofMinutes(5)
    doFirst {
        jacocoExec.get().asFile.delete()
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
                "eclipse.ignoreApp=false\n" +
                "osgi.compatibility.bootdelegation=true\n",
        )
        args(
            "-configuration", dir.resolve("configuration").toURI().toString(),
            "-data", dir.resolve("workspace").absolutePath,
            "-consoleLog", "-nosplash",
        )
        jvmArgs("-javaagent:" + agent.singleFile.absolutePath)
        jvmArgs(
            "-javaagent:" + jacocoAgentJar.get().absolutePath +
                "=destfile=" + jacocoExec.get().asFile.absolutePath +
                ",append=true,inclbootstrapclasses=true,includes=com.macstab.glassbox.*",
        )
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

// ------------------------------------------------------------------ update site
// The p2 repository Eclipse installs from (Help > Install New Software): the GlassBox feature
// with the plugin, published by Eclipse's own p2 publisher in a headless Equinox, in the category
// "GlassBox". updateSiteVerification lets the p2 director read it back.

val p2Runtime: Configuration = configurations.create("p2Runtime") {
    exclude(group = "org.eclipse.platform", module = "org.eclipse.swt.\${osgi.platform}")
}
dependencies {
    p2Runtime("org.eclipse.platform:org.eclipse.equinox.p2.publisher.eclipse:1.6.900")
    p2Runtime("org.eclipse.platform:org.eclipse.equinox.p2.director.app:1.3.1000")
    p2Runtime("org.eclipse.platform:org.eclipse.equinox.p2.updatesite:1.3.900")
    p2Runtime("org.eclipse.platform:org.eclipse.core.runtime:3.35.0")
    p2Runtime("org.apache.felix:org.apache.felix.scr:2.3.0")
    p2Runtime("org.osgi:org.osgi.service.component:1.5.1")
    p2Runtime("org.osgi:org.osgi.util.promise:1.3.0")
    p2Runtime("org.osgi:org.osgi.util.function:1.2.0")
}

val bundleVersion = OsgiVersion.of(project.version.toString())
val FEATURE = "com.macstab.glassbox.eclipse.feature"

val featureJar = tasks.register<Jar>("featureJar") {
    archiveFileName = "${FEATURE}_$bundleVersion.jar"
    destinationDirectory = layout.buildDirectory.dir("update-site/source/features")
    val version = bundleVersion
    val feature = FEATURE
    val xml = layout.buildDirectory.file("update-site/feature.xml")
    inputs.property("version", version)
    doFirst {
        xml.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <feature id="$feature" label="GlassBox" version="$version" provider-name="Macstab GmbH / Christian Schnapka" image="glassbox32.png">
                   <description url="https://github.com/macstab/glassbox">GlassBox: test private code directly, without reflection and without changing what you ship.

                Tests use members opened with @GlassBox and @GlassBoxFor without access errors, exactly where the GlassBox build allows it; main code keeps every access check. Quick fixes open a member, code minings show its uses in tests, declarations are checked while you type, and reflection in tests is rewritten into plain Java.

                Documentation: https://github.com/macstab/glassbox</description>
                   <copyright url="https://macstab.com">Copyright 2026 Macstab GmbH / Christian Schnapka</copyright>
                   <license url="https://www.apache.org/licenses/LICENSE-2.0">Apache License, Version 2.0. The plugin also bundles ASM (BSD-3-Clause, relocated); see THIRD-PARTY-NOTICES in the plugin jar.</license>
                   <plugin id="com.macstab.glassbox.eclipse" version="$version" download-size="0" install-size="0" unpack="false"/>
                </feature>
                """.trimIndent() + "\n",
            )
        }
    }
    from(layout.buildDirectory.file("update-site/feature.xml"))
    from(file("glassbox32.png"))
    from(rootProject.layout.projectDirectory.file("LICENSE"))
    from(rootProject.layout.projectDirectory.file("NOTICE"))
    from(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES"))
}

val updateSiteSource = tasks.register<Copy>("updateSiteSource") {
    dependsOn(featureJar)
    val pluginName = "com.macstab.glassbox.eclipse_$bundleVersion.jar"
    from(bundle) {
        rename { pluginName }
        into("plugins")
    }
    into(layout.buildDirectory.dir("update-site/source"))
}

// Starts an Equinox application and ends the JVM when it returns.
val p2Launcher = sourceSets.create("p2Launcher") {
    compileClasspath += files(p2Runtime).filter { it.name.startsWith("org.eclipse.osgi-") }
}
tasks.named<JavaCompile>("compileP2LauncherJava") { options.release = 21 }

/** Runs an Equinox application of the p2 runtime. */
fun JavaExec.equinox(name: String, application: String, arguments: () -> List<String>) {
    val runtime = files(p2Runtime)
    val work = layout.buildDirectory.dir("update-site/$name")
    inputs.files(runtime)
    classpath(runtime.filter { it.name.startsWith("org.eclipse.osgi-") }, p2Launcher.output)
    mainClass = "com.macstab.glassbox.eclipse.p2.P2Launcher"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    timeout = Duration.ofMinutes(5)
    doFirst {
        val dir = work.get().asFile
        dir.deleteRecursively()
        dir.resolve("configuration").mkdirs()
        val bundles = runtime.files.filter { !it.name.startsWith("org.eclipse.osgi-") }
            .joinToString(",") { file ->
                val start = when {
                    file.name.startsWith("org.eclipse.equinox.common-") -> "@2:start"
                    file.name.startsWith("org.apache.felix.scr-") -> "@1:start"
                    file.name.startsWith("org.eclipse.core.runtime-") -> "@start"
                    else -> ""
                }
                "reference:" + file.toURI() + start
            }
        dir.resolve("configuration/config.ini").writeText(
            "osgi.bundles=" + bundles.replace("\\", "/") + "\n" +
                "osgi.bundles.defaultStartLevel=4\n" +
                "eclipse.application=$application\n" +
                "eclipse.ignoreApp=false\n",
        )
        // EclipseStarter.main keeps the framework running unless this is a system property.
        systemProperty("osgi.noShutdown", "false")
        // As the config.ini of an Eclipse installation: JDK packages such as org.xml.sax.
        systemProperty("osgi.compatibility.bootdelegation", "true")
        args(
            listOf(
                "-configuration", dir.resolve("configuration").toURI().toString(),
                "-data", dir.resolve("workspace").absolutePath,
                "-consoleLog",
            ) + arguments(),
        )
    }
}

val updateSiteRepository = layout.buildDirectory.dir("update-site/repository")

val updateSite = tasks.register<JavaExec>("updateSite") {
    group = "build"
    description = "Builds the Eclipse update site (p2 repository) with the GlassBox feature."
    dependsOn(updateSiteSource)
    val source = layout.buildDirectory.dir("update-site/source")
    val repository = updateSiteRepository
    val category = layout.buildDirectory.file("update-site/category.xml")
    val version = bundleVersion
    val feature = FEATURE
    inputs.dir(source)
    outputs.dir(repository)
    equinox("publish", "org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher") {
        repository.get().asFile.deleteRecursively()
        listOf(
            "-metadataRepository", repository.get().asFile.toURI().toString(),
            "-artifactRepository", repository.get().asFile.toURI().toString(),
            "-source", source.get().asFile.absolutePath,
            "-compress", "-publishArtifacts",
        )
    }
    doLast {
        category.get().asFile.writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <site>
               <feature id="$feature" version="$version"><category name="glassbox"/></feature>
               <category-def name="glassbox" label="GlassBox">
                  <description>Test private code directly: GlassBox support for the Eclipse Java tools, by Macstab GmbH / Christian Schnapka.</description>
               </category-def>
            </site>
            """.trimIndent() + "\n",
        )
    }
}

val updateSiteCategory = tasks.register<JavaExec>("updateSiteCategory") {
    description = "Puts the GlassBox feature into the category GlassBox of the update site."
    dependsOn(updateSite)
    val repository = updateSiteRepository
    val category = layout.buildDirectory.file("update-site/category.xml")
    equinox("category", "org.eclipse.equinox.p2.publisher.CategoryPublisher") {
        listOf(
            "-metadataRepository", repository.get().asFile.toURI().toString(),
            "-categoryDefinition", category.get().asFile.toURI().toString(),
            // A stable id for the category, not one made from the path of category.xml.
            "-categoryQualifier", "com.macstab.glassbox",
            "-compress",
        )
    }
}

val updateSiteZip = tasks.register<Zip>("updateSiteZip") {
    group = "build"
    description = "Packs the Eclipse update site as an archive for Install New Software."
    dependsOn(updateSiteCategory)
    archiveFileName = "glassbox-eclipse-update-site-${project.version}.zip"
    destinationDirectory = layout.buildDirectory.dir("update-site")
    from(updateSiteRepository)
}

val updateSiteVerification = tasks.register<JavaExec>("updateSiteVerification") {
    group = "verification"
    description = "Reads the update site with the p2 director, as Eclipse does when it installs."
    dependsOn(updateSiteCategory)
    val repository = updateSiteRepository
    val listing = layout.buildDirectory.file("update-site/listing.txt")
    val version = bundleVersion
    val feature = FEATURE
    equinox("director", "org.eclipse.equinox.p2.director") {
        listOf("-repository", repository.get().asFile.toURI().toString(), "-list")
    }
    doFirst {
        listing.get().asFile.parentFile.mkdirs()
        standardOutput = FileOutputStream(listing.get().asFile)
    }
    doLast {
        standardOutput.close()
        val text = listing.get().asFile.readText()
        for (unit in listOf("$feature.feature.group=$version", "com.macstab.glassbox.eclipse=$version")) {
            if (!text.contains(unit)) {
                throw GradleException("The update site does not offer $unit:\n$text")
            }
        }
        // The feature is listed under "GlassBox" in Install New Software.
        val content = ZipFile(repository.get().asFile.resolve("content.jar")).use { zip ->
            zip.getInputStream(zip.getEntry("content.xml")).readAllBytes().decodeToString()
        }
        if (!content.contains("org.eclipse.equinox.p2.type.category") || !content.contains("GlassBox")) {
            throw GradleException("The update site has no category GlassBox")
        }
    }
}
tasks.named("check") { dependsOn(updateSiteVerification) }
tasks.named("assemble") { dependsOn(updateSiteZip) }

// ./gradlew :glassbox-eclipse:runEclipse: like runIde for IntelliJ. Downloads the Eclipse IDE for Java
// Developers once per machine (Gradle user home, caches/glassbox-ides), installs it into .sandbox, outside
// build/ so `clean` keeps it (unlike IntelliJ's own idea-sandbox, which clean does remove: it lives under
// ide/intellij/build). Installs the feature from the update site with the p2 director, adds the agent
// (eclipse.ini), and starts it with a workspace of its own (~/.glassbox/sandbox/eclipse-workspace); an
// installed Eclipse is not touched. -Pglassbox.eclipseRelease=2026-09
val eclipseRelease = providers.gradleProperty("glassbox.eclipseRelease").orElse("2026-09")
val runEclipse = tasks.register("runEclipse") {
    group = "run"
    description = "Starts a sandbox Eclipse with the GlassBox plugin and agent (downloaded once)."
    dependsOn(bundle, updateSiteCategory)
    val release = eclipseRelease
    val repository = updateSiteRepository
    val feature = FEATURE
    val featureVersion = bundleVersion
    val plugin = bundle.flatMap { it.archiveFile }
    val agent: FileCollection = bundled.filter { it.name.startsWith("glassbox-jdt-") && !it.name.startsWith("glassbox-jdt-fixes") }
    val sandbox = layout.projectDirectory.dir(".sandbox")
    val downloads = File(gradle.gradleUserHomeDir, "caches/glassbox-ides")
    val gradleJdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
        .map { it.metadata.installationPath.asFile.absolutePath }
    // The JDKs Eclipse compiles the imported projects with: the example targets Java 17, GlassBox itself 25.
    val jdks = listOf(17, 21, 25).associateWith { version ->
        javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(version) }
            .map { it.metadata.installationPath.asFile.absolutePath }
    }
    doLast {
        val root = sandbox.asFile.also { it.mkdirs() }
        val os = System.getProperty("os.name").lowercase()
        val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
        val (archiveName, eclipseHome) = when {
            os.contains("mac") -> "eclipse-java-${release.get()}-R-macosx-cocoa-${if (arm) "aarch64" else "x86_64"}.dmg" to
                File(root, "Eclipse.app/Contents/Eclipse")
            os.contains("win") -> "eclipse-java-${release.get()}-R-win32-x86_64.zip" to File(root, "eclipse")
            else -> "eclipse-java-${release.get()}-R-linux-gtk-${if (arm) "aarch64" else "x86_64"}.tar.gz" to File(root, "eclipse")
        }
        if (!eclipseHome.isDirectory) {
            val archive = File(downloads, archiveName)
            if (!archive.isFile) {
                logger.lifecycle("Downloading $archiveName (once per machine)…")
                downloads.mkdirs()
                // Into a temporary file first: an interrupted download is never taken for a complete one.
                val partial = File(downloads, "$archiveName.part")
                URI("https://download.eclipse.org/technology/epp/downloads/release/${release.get()}/R/$archiveName")
                    .toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                check(partial.renameTo(archive)) { "Cannot move $partial to $archive" }
            }
            when {
                archiveName.endsWith(".dmg") -> {
                    val mount = File(root, "mount")
                    fun run(vararg command: String) = check(ProcessBuilder(*command).inheritIO().start().waitFor() == 0) { command.joinToString(" ") }
                    run("hdiutil", "attach", "-nobrowse", "-quiet", "-mountpoint", mount.absolutePath, archive.absolutePath)
                    try {
                        run("cp", "-R", File(mount, "Eclipse.app").absolutePath, root.absolutePath)
                    } finally {
                        run("hdiutil", "detach", "-quiet", mount.absolutePath)
                    }
                }
                archiveName.endsWith(".zip") -> check(ProcessBuilder("tar", "-xf", archive.absolutePath, "-C", root.absolutePath).inheritIO().start().waitFor() == 0)
                else -> check(ProcessBuilder("tar", "-xzf", archive.absolutePath, "-C", root.absolutePath).inheritIO().start().waitFor() == 0)
            }
        }
        val launcher = when {
            os.contains("mac") -> File(root, "Eclipse.app/Contents/MacOS/eclipse")
            os.contains("win") -> File(eclipseHome, "eclipsec.exe")
            else -> File(eclipseHome, "eclipse")
        }
        // Installed as users install it, from the update site with the p2 director: Help > About > Installation
        // Details then shows the feature with its description, provider, icon and license, not only the bundle.
        File(eclipseHome, "dropins").listFiles { f -> f.name.startsWith("com.macstab.glassbox.eclipse") }?.forEach { it.delete() }
        val installedFeatures = File(eclipseHome, "features").listFiles { f -> f.name.startsWith("${feature}_") }.orEmpty()
        // A feature of the wrong version (the qualifier changed, or a release bump): the plugin copy below would
        // silently miss it (its target name names this build's version), and the stale plugin would keep running.
        if (installedFeatures.none { it.name.startsWith("${feature}_$featureVersion") }) {
            if (installedFeatures.isNotEmpty()) {
                logger.lifecycle("Uninstalling the outdated GlassBox feature…")
                check(
                    ProcessBuilder(
                        launcher.absolutePath, "-nosplash", "-application", "org.eclipse.equinox.p2.director",
                        "-uninstallIU", "$feature.feature.group",
                    ).inheritIO().start().waitFor() == 0,
                ) { "p2 director: uninstalling $feature" }
            }
            logger.lifecycle("Installing the GlassBox feature from the update site…")
            check(
                ProcessBuilder(
                    launcher.absolutePath, "-nosplash", "-application", "org.eclipse.equinox.p2.director",
                    "-repository", repository.get().asFile.toURI().toString(),
                    "-installIU", "$feature.feature.group",
                ).inheritIO().start().waitFor() == 0,
            ) { "p2 director: installing $feature" }
        }
        // The installed bundle replaced by this build's, same name and version: changed code without a reinstall.
        val installedPlugins = File(eclipseHome, "plugins").listFiles { f -> f.name.startsWith("com.macstab.glassbox.eclipse_$featureVersion") }.orEmpty()
        check(installedPlugins.isNotEmpty()) {
            "No installed plugin matches com.macstab.glassbox.eclipse_$featureVersion after installing $feature; " +
                "the p2 director did not install the version this build expected"
        }
        installedPlugins.forEach { plugin.get().asFile.copyTo(it, overwrite = true) }
        val agentJar = agent.singleFile.copyTo(File(root, "glassbox-jdt-agent.jar"), overwrite = true)
        val ini = File(eclipseHome, "eclipse.ini")
        val lines = ini.readLines().filterNot { it.startsWith("-javaagent:") && it.contains("glassbox") }
        ini.writeText((lines + "-javaagent:${agentJar.absolutePath}").joinToString(System.lineSeparator()) + System.lineSeparator())
        // Buildship builds the projects with JDK 25, which the examples need (they build GlassBox from source).
        // Outside the repository: Eclipse refuses to import a project (here the included GlassBox build of the
        // examples) whose directory contains the workspace.
        val workspace = File(System.getProperty("user.home"), ".glassbox/sandbox/eclipse-workspace")
        File(workspace, ".metadata/.plugins/org.eclipse.core.runtime/.settings").apply {
            mkdirs()
            File(this, "org.eclipse.buildship.core.prefs").writeText("eclipse.preferences.version=1\njava.home=${gradleJdk.get().replace("\\", "\\\\")}\n")
            // Installed JREs, JDK 25 the default: Eclipse finds none of them by itself (SDKMAN, Gradle toolchains)
            // and would compile every project with its own runtime, matching no execution environment.
            val type = "org.eclipse.jdt.internal.debug.ui.launcher.StandardVMType"
            val vms = jdks.entries.joinToString("") { (version, home) ->
                "<vm id=\"glassbox-jdk-$version\" name=\"JDK $version\" path=\"${home.get()}\" javadocURL=\"\"/>"
            }
            // The default VM as a composite id, each part preceded by its length.
            val default = listOf(type, "glassbox-jdk-25").joinToString("") { "${it.length},$it" }
            val launching = Properties()
            launching["eclipse.preferences.version"] = "1"
            launching["org.eclipse.jdt.launching.PREF_VM_XML"] =
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>" +
                    "<vmSettings defaultVM=\"$default\" defaultVMConnector=\"\"><vmType id=\"$type\">$vms</vmType></vmSettings>"
            File(this, "org.eclipse.jdt.launching.prefs").outputStream().use { launching.store(it, null) }
        }
        val ide = if (os.contains("win")) File(eclipseHome, "eclipse.exe") else launcher
        logger.lifecycle("Eclipse: ${ide.absolutePath}, workspace ${workspace.absolutePath}")
        logger.lifecycle("Import examples/gradle-basic with File > Import > Gradle > Existing Gradle Project.")
        ProcessBuilder(ide.absolutePath, "-data", workspace.absolutePath, "-clean").inheritIO().start().waitFor()
    }
}
