import java.util.zip.CRC32
import java.net.URI
import java.util.zip.ZipFile

plugins {
    id("glassbox.java-conventions")
}

description = "NetBeans module: quick fixes, the reflection rewrite and the agent setup for GlassBox."

// The public NetBeans Platform APIs, provided by the IDE at runtime; RELEASE320 = NetBeans 32.
val netbeansVersion = "RELEASE320"
fun netbeans(artifact: String) = "org.netbeans.api:$artifact:$netbeansVersion"

// Bundled into the NBM as netbeans/modules/ext/*.jar, referenced from the module jar's
// Class-Path (glassbox-rules, org.eclipse.jdt.core and its runtime deps) or just copied in for
// InstalledFileLocator (the javac agent).
val bundled: Configuration = configurations.create("bundled") {
    isTransitive = false
}
// org.eclipse.jdt.core needs its own runtime dependencies (ecj, core.resources, core.runtime,
// core.filesystem, text, team.core, …) to run ASTParser with bindings standalone, the same way
// glassbox-jdt-fixes' own tests run it with nothing more than compileOnly(libs.jdt.core) plus
// whatever Gradle resolves transitively; so this configuration stays transitive.
val jdtBundled: Configuration = configurations.create("jdtBundled")

dependencies {
    implementation(project(":glassbox-rules"))
    implementation(project(":glassbox-jdt-fixes"))
    implementation(libs.jdt.core)
    bundled(project(":glassbox-rules"))
    bundled(project(path = ":glassbox-javac-agent", configuration = "shadowRuntimeElements"))
    jdtBundled(libs.jdt.core)
    annotationProcessor(netbeans("org-netbeans-spi-java-hints"))
    annotationProcessor(netbeans("org-openide-modules"))
    compileOnly(netbeans("org-netbeans-spi-java-hints"))
    compileOnly(netbeans("org-netbeans-libs-javacapi"))
    compileOnly(netbeans("org-netbeans-modules-java-source-base"))
    compileOnly(netbeans("org-netbeans-api-java-classpath"))
    compileOnly(netbeans("org-netbeans-modules-projectapi"))
    compileOnly(netbeans("org-netbeans-modules-queries"))
    compileOnly(netbeans("org-openide-filesystems"))
    compileOnly(netbeans("org-openide-loaders"))
    compileOnly(netbeans("org-openide-util"))
    compileOnly(netbeans("org-openide-util-lookup"))
    compileOnly(netbeans("org-openide-modules"))
    compileOnly(netbeans("org-openide-awt"))
    compileOnly(netbeans("org-openide-text"))
    compileOnly(netbeans("org-netbeans-spi-editor-hints"))
    compileOnly(netbeans("org-netbeans-modules-java-source"))

    testImplementation(netbeans("org-netbeans-modules-java-hints-test"))
    testImplementation(netbeans("org-openide-text"))
    testImplementation(netbeans("org-netbeans-modules-nbjunit"))
    testImplementation(netbeans("org-netbeans-libs-junit4"))
    testImplementation("junit:junit:4.13.2")
    testImplementation(netbeans("org-netbeans-modules-java-j2seplatform"))
    testAnnotationProcessor(netbeans("org-netbeans-modules-editor-mimelookup"))
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine")
    testRuntimeOnly("org.netbeans.modules:org-netbeans-core-startup:$netbeansVersion")
    testRuntimeOnly("org.netbeans.modules:org-netbeans-modules-parsing-nb:$netbeansVersion")
    testRuntimeOnly("org.netbeans.modules:org-netbeans-modules-projectapi-nb:$netbeansVersion")
}

// NetBeans 32 (RELEASE320) runs on Java 21 and newer; so does this module.
tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}

// The javac packages NetBeans' java.source bridges into, opened the same way netbeans.conf does.
val javacExports = listOf(
    "api", "code", "comp", "file", "jvm", "main", "model", "parser", "processing", "tree", "util",
).map { "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" }
val javacOpens = listOf("code", "comp", "file", "main", "model", "processing", "tree", "util")
    .map { "--add-opens=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" }

// org-netbeans-modules-java-source-base of RELEASE320 only works on the exact javac it was built
// against (NoJavacHelper checks for SourceVersion.RELEASE_27); the hint tests need that JDK.
tasks.named<Test>("test") {
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(27) }
    jvmArgs(javacExports)
    jvmArgs(javacOpens)
}
tasks.matching { it.name in setOf("testJdk17", "testJdk21", "testJdk27") }.configureEach {
    enabled = false
}

// ------------------------------------------------------------------ NBM packaging
// glassbox-rules is not shaded; it is bundled next to the module jar and reached through
// Class-Path, like the Eclipse plugin bundles glassbox-jdt-fixes and glassbox-rules as libs.

val codeNameBase = "com.macstab.glassbox.netbeans"
val moduleDependencies = listOf(
    "org.netbeans.spi.java.hints > 1.68.0.13.4.3.32.6.8",
    "org.netbeans.libs.javacapi > 8.58.0.3",
    "org.netbeans.modules.java.source.base > 2.85.0.6.4.3.8.1",
    "org.netbeans.api.java.classpath/1 > 1.88",
    "org.netbeans.modules.projectapi/1 > 1.106",
    "org.netbeans.modules.queries/1 > 1.77",
    "org.openide.filesystems > 9.47",
    "org.openide.loaders > 7.104",
    "org.openide.util > 9.42",
    "org.openide.util.lookup > 8.68",
    "org.openide.modules > 7.82",
    "org.openide.awt > 7.102",
    "org.openide.text > 6.80",
    "org.netbeans.spi.editor.hints/0 > 1.76",
    "org.netbeans.modules.java.source > 0.199",
)

tasks.jar {
    archiveBaseName = "com-macstab-glassbox-netbeans"
    val version = project.version.toString()
    val codeNameBaseForJar = codeNameBase
    val dependenciesForJar = moduleDependencies.joinToString(", ")
    // "ext/glassbox-rules.jar" is a fixed name (the nbm task renames it), matched by
    // AgentCheck.AGENT_JAR too; the JDT jars keep their resolved (versioned) names since nothing
    // else needs to name them.
    val classPath =
        (listOf("ext/glassbox-rules.jar") + jdtBundled.files.map { "ext/" + it.name })
            .joinToString(" ")
    manifest {
        attributes(
            "OpenIDE-Module" to codeNameBaseForJar,
            "OpenIDE-Module-Specification-Version" to version,
            "OpenIDE-Module-Implementation-Version" to version,
            "OpenIDE-Module-Localizing-Bundle" to "com/macstab/glassbox/netbeans/Bundle.properties",
            "OpenIDE-Module-Layer" to "com/macstab/glassbox/netbeans/layer.xml",
            "OpenIDE-Module-Module-Dependencies" to dependenciesForJar,
            "OpenIDE-Module-Java-Dependencies" to "Java > 21",
            "Class-Path" to classPath,
        )
    }
}

// ModuleJarTest checks the manifest and the generated hint registration in the actual jar, and
// the ext jars and Class-Path consistency in the actual NBM.
tasks.named<Test>("test") {
    dependsOn(tasks.jar, tasks.named("nbm"))
    val moduleJar = tasks.jar.flatMap { it.archiveFile }
    val nbmFile = tasks.named<Zip>("nbm").flatMap { it.archiveFile }
    inputs.file(moduleJar).withPropertyName("moduleJar").withNormalizer(ClasspathNormalizer::class)
    inputs.file(nbmFile).withPropertyName("nbmFile").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-Dglassbox.netbeans.moduleJar=" + moduleJar.get().asFile.absolutePath,
                "-Dglassbox.netbeans.nbmFile=" + nbmFile.get().asFile.absolutePath,
            )
        },
    )
}

val infoXml = tasks.register("nbmInfoXml") {
    group = "build"
    description = "Generates the NBM descriptor (Info/info.xml)."
    val version = project.version.toString()
    val codeNameBaseForXml = codeNameBase
    val dependenciesForXml = moduleDependencies.joinToString(", ")
    val outputFile = layout.buildDirectory.file("nbm-info/Info/info.xml")
    outputs.file(outputFile)
    doLast {
        outputFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE module PUBLIC "-//NetBeans//DTD Module Info 2.0//EN" "http://www.netbeans.org/dtds/module-info-2_0.dtd">
                <module codenamebase="$codeNameBaseForXml" distribution="com-macstab-glassbox-netbeans.nbm" downloadsize="0" homepage="https://github.com/macstab/glassbox" moduleauthor="Macstab GmbH / Christian Schnapka" needsrestart="false" targetcluster="extra">
                    <manifest AutoUpdate-Show-In-Client="true" OpenIDE-Module="$codeNameBaseForXml" OpenIDE-Module-Implementation-Version="$version" OpenIDE-Module-Java-Dependencies="Java &gt; 21" OpenIDE-Module-Long-Description="&lt;p&gt;&lt;b&gt;Test private code directly &amp;mdash; without reflection, and without changing what you ship.&lt;/b&gt;&lt;/p&gt;&lt;p&gt;GlassBox opens private fields, methods, constructors and types for your tests only. This plugin lets NetBeans&#x27; compiler accept the access in tests exactly where the GlassBox build allows it; main code keeps every access check.&lt;/p&gt;&lt;ul&gt;&lt;li&gt;Hints with fixes that open a member with @GlassBox or, for a library class, @GlassBoxFor&lt;/li&gt;&lt;li&gt;Reflection in tests rewritten into plain Java&lt;/li&gt;&lt;li&gt;Completion of opened members, and a glyph in the margin on every opened member&lt;/li&gt;&lt;li&gt;Declaration checks with the rule ids of the build&lt;/li&gt;&lt;/ul&gt;&lt;p&gt;&lt;a href=&quot;https://github.com/macstab/glassbox&quot;&gt;Documentation&lt;/a&gt; &amp;middot; &lt;a href=&quot;https://github.com/macstab/glassbox/blob/main/docs/ide.md&quot;&gt;IDE support&lt;/a&gt;&lt;/p&gt;&lt;p&gt;Created by &lt;a href=&quot;https://www.linkedin.com/in/christian-schnapka/&quot;&gt;Christian Schnapka&lt;/a&gt; (&lt;a href=&quot;https://github.com/nolem&quot;&gt;GitHub&lt;/a&gt;) &amp;middot; &lt;a href=&quot;https://macstab.com&quot;&gt;Macstab GmbH&lt;/a&gt;&lt;/p&gt;" OpenIDE-Module-Module-Dependencies="$dependenciesForXml" OpenIDE-Module-Name="GlassBox" OpenIDE-Module-Short-Description="Test private code directly: GlassBox support for NetBeans." OpenIDE-Module-Display-Category="Java" OpenIDE-Module-Specification-Version="$version"/>
                    <license name="Apache-2.0">
                Licensed under the Apache License, Version 2.0 (the "License");
                you may not use this file except in compliance with the License.
                You may obtain a copy of the License at

                    http://www.apache.org/licenses/LICENSE-2.0
                    </license>
                </module>
                """.trimIndent(),
            )
        }
    }
}

val moduleConfig = tasks.register("nbmModuleConfig") {
    group = "build"
    description = "Generates the module config (netbeans/config/Modules/*.xml)."
    val version = project.version.toString()
    val codeNameBaseForConfig = codeNameBase
    val outputFile = layout.buildDirectory.file("nbm-config/com-macstab-glassbox-netbeans.xml")
    outputs.file(outputFile)
    doLast {
        outputFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE module PUBLIC "-//NetBeans//DTD Module Status 1.0//EN" "http://www.netbeans.org/dtds/module-status-1_0.dtd">
                <module name="$codeNameBaseForConfig">
                    <param name="autoload">false</param>
                    <param name="eager">false</param>
                    <param name="enabled">true</param>
                    <param name="jar">modules/com-macstab-glassbox-netbeans.jar</param>
                    <param name="reloadable">false</param>
                    <param name="specversion">$version</param>
                </module>
                """.trimIndent(),
            )
        }
    }
}

val nbm = tasks.register<Zip>("nbm") {
    group = "build"
    description = "Builds the NBM: the installable GlassBox NetBeans module."
    archiveFileName = "com-macstab-glassbox-netbeans-${project.version}.nbm"
    destinationDirectory = layout.buildDirectory.dir("nbm")
    val moduleJar = tasks.jar.flatMap { it.archiveFile }
    val extJars = bundled
    from(infoXml) { into("Info") }
    from(moduleJar) {
        into("netbeans/modules")
        rename { "com-macstab-glassbox-netbeans.jar" }
    }
    from(extJars) {
        into("netbeans/modules/ext")
        rename("glassbox-rules-.*\\.jar", "glassbox-rules.jar")
        rename("glassbox-javac-agent-.*\\.jar", "glassbox-javac-agent.jar")
    }
    from(jdtBundled) { into("netbeans/modules/ext") }
    from(moduleConfig) { into("netbeans/config/Modules") }
}
tasks.named("assemble") { dependsOn(nbm) }

// ./gradlew :glassbox-netbeans:runNetBeans: like runIde for IntelliJ. Downloads the Apache NetBeans IDE once
// per machine (Gradle user home, caches/glassbox-ides), unpacks it into .sandbox (kept by `clean`, as IntelliJ's
// sandbox), installs this module into a user directory of its own, and starts it on JDK 25 with the javac
// agent; an installed NetBeans is not touched. -Pglassbox.netbeansRelease=32
val netbeansRelease = providers.gradleProperty("glassbox.netbeansRelease").orElse("32")
tasks.register("runNetBeans") {
    group = "run"
    description = "Starts a sandbox NetBeans with the GlassBox module and agent (downloaded once)."
    dependsOn(nbm)
    val release = netbeansRelease
    val module = nbm.flatMap { it.archiveFile }
    val agent: FileCollection = bundled.filter { it.name.startsWith("glassbox-javac-agent") }
    val sandbox = layout.projectDirectory.dir(".sandbox")
    val downloads = File(gradle.gradleUserHomeDir, "caches/glassbox-ides")
    val codeName = codeNameBase
    val jdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
        .map { it.metadata.installationPath.asFile.absolutePath }
    val moduleVersion = project.version.toString()
    doLast {
        val root = sandbox.asFile.also { it.mkdirs() }
        val home = File(root, "netbeans")
        if (!File(home, "bin").isDirectory) {
            val archive = File(downloads, "netbeans-${release.get()}-bin.zip")
            if (!archive.isFile) {
                logger.lifecycle("Downloading ${archive.name} (once per machine)…")
                downloads.mkdirs()
                // Into a temporary file first: an interrupted download is never taken for a complete one.
                val partial = File(downloads, "${archive.name}.part")
                // The Apache CDN for current releases, the (much slower) archive for older ones.
                val source = listOf("https://dlcdn.apache.org", "https://archive.apache.org/dist")
                    .map { URI("$it/netbeans/netbeans/${release.get()}/${archive.name}").toURL() }
                    .first { url ->
                        (url.openConnection() as java.net.HttpURLConnection).run {
                            requestMethod = "HEAD"
                            try { responseCode == 200 } finally { disconnect() }
                        }
                    }
                source.openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                check(partial.renameTo(archive)) { "Cannot move $partial to $archive" }
            }
            check(ProcessBuilder("unzip", "-q", "-o", archive.absolutePath, "-d", root.absolutePath).inheritIO().start().waitFor() == 0)
        }
        // The module, fresh from this build: an NBM's netbeans/ folder is a cluster; the user directory is one too.
        val userdir = File(root, "userdir")
        ZipFile(module.get().asFile).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("netbeans/") }.forEach { entry ->
                val target = File(userdir, entry.name.removePrefix("netbeans/"))
                target.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
        // What the plugin manager writes on installation: the module is enabled.
        val moduleJar = module.get().asFile.let { ZipFile(it) }.use { zip ->
            zip.entries().asSequence().map { it.name }.first { it.startsWith("netbeans/modules/") && it.endsWith(".jar") && !it.contains("/ext/") }
                .removePrefix("netbeans/")
        }
        File(userdir, "config/Modules").apply {
            mkdirs()
            File(this, "${codeName.replace('.', '-')}.xml").writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE module PUBLIC "-//NetBeans//DTD Module Status 1.0//EN" "http://www.netbeans.org/dtds/module-status-1_0.dtd">
                <module name="$codeName">
                    <param name="autoload">false</param>
                    <param name="eager">false</param>
                    <param name="enabled">true</param>
                    <param name="jar">$moduleJar</param>
                    <param name="reloadable">false</param>
                </module>
                """.trimIndent() + "\n",
            )
        }
        // The install record the plugin manager writes for an NBM: without it the module runs, but Tools > Plugins
        // does not list it under Installed.
        val tracked = ZipFile(module.get().asFile).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("netbeans/") }
                .map { it.name.removePrefix("netbeans/") }.toSortedSet()
        }
        tracked += "config/Modules/${codeName.replace('.', '-')}.xml"
        val files = tracked.joinToString("\n") { name ->
            val crc = CRC32().apply { update(File(userdir, name).readBytes()) }.value
            "        <file crc=\"$crc\" name=\"$name\"/>"
        }
        File(userdir, "update_tracking").apply {
            mkdirs()
            File(this, "${codeName.replace('.', '-')}.xml").writeText(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<module codename=\"$codeName\">\n" +
                    "    <module_version install_time=\"${System.currentTimeMillis()}\" last=\"true\" origin=\"installer\"" +
                    " specification_version=\"$moduleVersion\">\n$files\n    </module_version>\n</module>\n",
            )
        }
        val agentJar = agent.singleFile.copyTo(File(root, "glassbox-javac-agent.jar"), overwrite = true)
        val windows = System.getProperty("os.name").lowercase().contains("win")
        val launcher = File(home, if (windows) "bin/netbeans64.exe" else "bin/netbeans")
        launcher.setExecutable(true)
        logger.lifecycle("NetBeans: ${launcher.absolutePath}, user directory ${userdir.absolutePath}")
        logger.lifecycle("Open examples/gradle-basic with File > Open Project.")
        ProcessBuilder(
            launcher.absolutePath,
            "--userdir", userdir.absolutePath,
            "--cachedir", File(root, "cache").absolutePath,
            "--jdkhome", jdk.get(),
            "-J-javaagent:${agentJar.absolutePath}",
        ).inheritIO().start().waitFor()
    }
}
