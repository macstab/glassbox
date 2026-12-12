import java.util.concurrent.TimeUnit
import java.net.URI
import java.util.zip.ZipFile

plugins {
    id("glassbox.java-conventions")
    id("glassbox.publishing")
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
// whatever Gradle resolves transitively; so this configuration stays transitive. But
// ASTParser.setEnvironment(String[], String[], String[], boolean) (StandaloneProject.parse) resolves
// bindings against plain file paths, never against an IWorkspace/IProject or the OSGi extension
// registry: the modules below are never reached and only add ~15 MB of dead weight to the NBM.
val jdtBundled: Configuration = configurations.create("jdtBundled") {
    exclude(group = "org.eclipse.platform", module = "org.eclipse.osgi")
    exclude(group = "net.java.dev.jna")
    exclude(group = "org.eclipse.platform", module = "org.eclipse.core.commands")
    exclude(group = "org.eclipse.platform", module = "org.eclipse.core.expressions")
    exclude(group = "org.eclipse.platform", module = "org.eclipse.equinox.app")
    exclude(group = "org.eclipse.platform", module = "org.eclipse.equinox.registry")
    exclude(group = "org.eclipse.platform", module = "org.eclipse.core.jobs")
    // Only annotations for building bundles; nothing loads them at run time.
    exclude(group = "org.osgi", module = "osgi.annotation")
}

dependencies {
    implementation(project(":glassbox-rules"))
    implementation(project(":glassbox-jdt-fixes"))
    implementation(libs.jdt.core)
    bundled(project(":glassbox-rules"))
    bundled(project(":glassbox-jdt-fixes"))
    bundled(project(path = ":glassbox-javac-agent", configuration = "shadowRuntimeElements"))
    jdtBundled(libs.jdt.core)
    annotationProcessor(netbeans("org-netbeans-spi-java-hints"))
    annotationProcessor(netbeans("org-openide-modules"))
    annotationProcessor(netbeans("org-netbeans-modules-editor-mimelookup"))
    annotationProcessor(netbeans("org-openide-awt"))
    compileOnly(netbeans("org-netbeans-spi-java-hints"))
    compileOnly(netbeans("org-netbeans-libs-javacapi"))
    compileOnly(netbeans("org-netbeans-modules-java-source-base"))
    compileOnly(netbeans("org-netbeans-api-java-classpath"))
    compileOnly(netbeans("org-netbeans-api-progress"))
    compileOnly(netbeans("org-netbeans-modules-projectapi"))
    compileOnly(netbeans("org-netbeans-modules-queries"))
    compileOnly(netbeans("org-openide-filesystems"))
    compileOnly(netbeans("org-openide-loaders"))
    compileOnly(netbeans("org-openide-util"))
    compileOnly(netbeans("org-openide-util-lookup"))
    compileOnly(netbeans("org-openide-modules"))
    compileOnly(netbeans("org-openide-awt"))
    compileOnly(netbeans("org-openide-io"))
    compileOnly(netbeans("org-netbeans-modules-projectuiapi-base"))
    compileOnly(netbeans("org-openide-text"))
    compileOnly(netbeans("org-netbeans-spi-editor-hints"))
    compileOnly(netbeans("org-netbeans-modules-editor-completion"))
    compileOnly(netbeans("org-netbeans-modules-editor-mimelookup"))
    compileOnly(netbeans("org-netbeans-modules-java-source"))

    testImplementation(netbeans("org-netbeans-modules-java-hints-test"))
    testImplementation(netbeans("org-openide-text"))
    testImplementation(netbeans("org-netbeans-modules-editor-completion"))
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
    systemProperty("glassbox.goldenDeclarations", rootDir.resolve("ide/golden/declarations").absolutePath)
}
tasks.matching { it.name in setOf("testJdk17", "testJdk21", "testJdk27", "testJdkEa") }.configureEach {
    enabled = false
}

// ------------------------------------------------------------------ NBM packaging
// glassbox-rules and glassbox-jdt-fixes (the fix engine) are not shaded; they are bundled next to the module jar
// and reached through Class-Path, like the Eclipse plugin bundles them as libs.

val codeNameBase = "com.macstab.glassbox.netbeans"
val moduleDependencies = listOf(
    "org.netbeans.spi.java.hints > 1.68.0.13.4.3.32.6.8",
    "org.netbeans.libs.javacapi > 8.58.0.3",
    "org.netbeans.modules.java.source.base > 2.85.0.6.4.3.8.1",
    "org.netbeans.api.java.classpath/1 > 1.88",
    "org.netbeans.api.progress/1 > 1.82",
    "org.netbeans.modules.projectapi/1 > 1.106",
    "org.netbeans.modules.queries/1 > 1.77",
    "org.openide.filesystems > 9.47",
    "org.openide.loaders > 7.104",
    "org.openide.util > 9.42",
    "org.openide.util.lookup > 8.68",
    "org.openide.modules > 7.82",
    "org.openide.awt > 7.102",
    "org.openide.io > 1.83",
    "org.netbeans.modules.projectuiapi.base/1 > 1.120.0.9",
    "org.openide.text > 6.80",
    "org.netbeans.spi.editor.hints/0 > 1.76",
    "org.netbeans.modules.java.source > 0.199",
    "org.netbeans.modules.editor.completion/1 > 1.70",
    "org.netbeans.modules.editor.mimelookup/1 > 1.70",
)

tasks.jar {
    archiveBaseName = "com-macstab-glassbox-netbeans"
    val version = project.version.toString()
    val codeNameBaseForJar = codeNameBase
    val dependenciesForJar = moduleDependencies.joinToString(", ")
    // "ext/glassbox-rules.jar" is a fixed name (the nbm task renames it); "ext/glassbox-javac-agent.jar"
    // likewise, matched by AgentCheck.AGENT_JAR ("modules/ext/glassbox-javac-agent.jar"). The JDT jars
    // keep their resolved (versioned) names since nothing else needs to name them.
    val classPath =
        (listOf("ext/glassbox-rules.jar", "ext/glassbox-jdt-fixes.jar") + jdtBundled.files.map { "ext/" + it.name })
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
    val distributionName = "com-macstab-glassbox-netbeans-$version.nbm"
    val moduleJar = tasks.jar.flatMap { it.archiveFile }
    val extJars: FileCollection = bundled.filter { true }
    val jdtJars: FileCollection = jdtBundled.filter { true }
    dependsOn(tasks.jar)
    inputs.files(extJars).withPropertyName("extJars").withNormalizer(ClasspathNormalizer::class)
    inputs.files(jdtJars).withPropertyName("jdtJars").withNormalizer(ClasspathNormalizer::class)
    inputs.file(moduleJar).withPropertyName("moduleJar").withNormalizer(ClasspathNormalizer::class)
    val outputFile = layout.buildDirectory.file("nbm-info/Info/info.xml")
    outputs.file(outputFile)
    doLast {
        // The NBM is not built yet (it embeds this file), so the real archive size is not known;
        // the sum of its uncompressed contents is a closer estimate than the "0" this used to say.
        val downloadSize = moduleJar.get().asFile.length() + extJars.files.sumOf { it.length() } +
            jdtJars.files.sumOf { it.length() }
        outputFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE module PUBLIC "-//NetBeans//DTD Module Info 2.0//EN" "http://www.netbeans.org/dtds/module-info-2_0.dtd">
                <module codenamebase="$codeNameBaseForXml" distribution="$distributionName" downloadsize="$downloadSize" homepage="https://github.com/macstab/glassbox" moduleauthor="Macstab GmbH / Christian Schnapka" needsrestart="true" targetcluster="extra">
                    <manifest AutoUpdate-Show-In-Client="true" OpenIDE-Module="$codeNameBaseForXml" OpenIDE-Module-Implementation-Version="$version" OpenIDE-Module-Java-Dependencies="Java &gt; 21" OpenIDE-Module-Long-Description="&lt;p&gt;&lt;b&gt;Test private code directly &amp;mdash; without reflection, and without changing what you ship.&lt;/b&gt;&lt;/p&gt;&lt;p&gt;GlassBox opens private fields, methods, constructors and types for your tests only. This plugin lets NetBeans&#x27; compiler accept the access in tests exactly where the GlassBox build allows it; main code keeps every access check.&lt;/p&gt;&lt;ul&gt;&lt;li&gt;Hints with fixes that open a member with @GlassBox or, for a library class, @GlassBoxFor&lt;/li&gt;&lt;li&gt;Reflection in tests rewritten into plain Java&lt;/li&gt;&lt;li&gt;Completion of opened members, and a glyph in the margin on every opened member&lt;/li&gt;&lt;li&gt;Declaration checks with the rule ids of the build&lt;/li&gt;&lt;/ul&gt;&lt;p&gt;&lt;a href=&quot;https://github.com/macstab/glassbox&quot;&gt;Documentation&lt;/a&gt; &amp;middot; &lt;a href=&quot;https://github.com/macstab/glassbox/blob/main/docs/ide.md&quot;&gt;IDE support&lt;/a&gt;&lt;/p&gt;&lt;p&gt;Created by &lt;a href=&quot;https://www.linkedin.com/in/christian-schnapka/&quot;&gt;Christian Schnapka&lt;/a&gt; (&lt;a href=&quot;https://github.com/nolem&quot;&gt;GitHub&lt;/a&gt;) &amp;middot; &lt;a href=&quot;https://macstab.com&quot;&gt;Macstab GmbH&lt;/a&gt;&lt;/p&gt;" OpenIDE-Module-Module-Dependencies="$dependenciesForXml" OpenIDE-Module-Name="GlassBox" OpenIDE-Module-Short-Description="Test private code directly: GlassBox support for NetBeans." OpenIDE-Module-Display-Category="Java" OpenIDE-Module-Specification-Version="$version"/>
                    <license name="Apache-2.0">
                Licensed under the Apache License, Version 2.0 (the "License");
                you may not use this file except in compliance with the License.
                You may obtain a copy of the License at

                    http://www.apache.org/licenses/LICENSE-2.0

                This module bundles the Eclipse JDT compiler (org.eclipse.jdt.core, ecj and their
                runtime dependencies) under the Eclipse Public License 2.0, unmodified, and the
                OSGi Preferences Service API under the Apache License 2.0; see
                https://www.eclipse.org/legal/epl-2.0/ and THIRD-PARTY-NOTICES in this NBM.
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
        rename("glassbox-jdt-fixes-.*\\.jar", "glassbox-jdt-fixes.jar")
        rename("glassbox-javac-agent-.*\\.jar", "glassbox-javac-agent.jar")
    }
    from(jdtBundled) { into("netbeans/modules/ext") }
    from(moduleConfig) { into("netbeans/config/Modules") }
    // NOTICE and THIRD-PARTY-NOTICES (the bundled Eclipse JDT compiler, EPL-2.0) travel with the
    // NBM; info.xml's own <license> only has room for a pointer to them (see nbmInfoXml).
    from(rootProject.layout.projectDirectory.file("LICENSE"))
    from(rootProject.layout.projectDirectory.file("NOTICE"))
    from(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES"))
}
tasks.named("assemble") { dependsOn(nbm) }

// The Apache NetBeans Plugin Portal lists only plugins on Maven Central, found by groupId and
// artifactId: the NBM is published as com.macstab.glassbox:glassbox-netbeans with packaging nbm.
// It bundles what it needs, so the POM declares no dependencies.
publishing.publications.create<MavenPublication>("nbm") {
    artifactId = "glassbox-netbeans"
    artifact(nbm) { extension = "nbm" }
    artifact(tasks.named("sourcesJar"))
    artifact(tasks.named("javadocJar"))
    pom { packaging = "nbm" }
}

// ./gradlew :glassbox-netbeans:runNetBeans: like runIde for IntelliJ. Downloads the Apache NetBeans IDE once
// per machine (Gradle user home, caches/glassbox-ides), unpacks it into .sandbox, outside build/ so `clean`
// keeps it (unlike IntelliJ's own idea-sandbox, which clean does remove: it lives under ide/intellij/build).
// Installs this module into a user directory of its own, and starts it on JDK 25 with the javac agent; an
// installed NetBeans is not touched. -Pglassbox.netbeansRelease=32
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
        val home = NetBeansSandbox.ensure(root, release.get(), downloads) { logger.lifecycle(it) }
        // The module, fresh from this build, installed as the plugin manager installs an NBM.
        val userdir = File(root, "userdir")
        NetBeansSandbox.installNbm(module.get().asFile, userdir, codeName, moduleVersion)
        val agentJar = agent.singleFile.copyTo(File(root, "glassbox-javac-agent.jar"), overwrite = true)
        val launcher = NetBeansSandbox.launcher(home)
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

// ------------------------------------------------------------------ integration test
// :glassbox-netbeans:netbeansIntegrationTest: the real NetBeans IDE (downloaded once) with the GlassBox module and
// the javac agent compiles test classes the way the editor does, through a probe module (src/e2e): JavaSource,
// nb-javac in NetBeans' module class loader, the default Java platform. The opened members must compile, the
// others not, and messages.log must show no failure. Needs a display (on Linux CI: xvfb-run).

val e2e: SourceSet = sourceSets.create("e2e")
configurations[e2e.compileOnlyConfigurationName].extendsFrom(configurations.compileOnly.get())
dependencies {
    e2e.compileOnlyConfigurationName(netbeans("org-netbeans-modules-java-platform"))
    e2e.compileOnlyConfigurationName(netbeans("org-openide-util-ui"))
    e2e.compileOnlyConfigurationName(netbeans("org-netbeans-modules-autoupdate-services"))
    e2e.annotationProcessorConfigurationName(netbeans("org-openide-modules"))
}

val e2eCodeName = "com.macstab.glassbox.netbeans.e2e"
val e2eJar = tasks.register<Jar>("e2eJar") {
    archiveBaseName = "com-macstab-glassbox-netbeans-e2e"
    destinationDirectory = layout.buildDirectory.dir("e2e")
    from(e2e.output)
    val codeName = e2eCodeName
    manifest {
        attributes(
            "OpenIDE-Module" to codeName,
            "OpenIDE-Module-Specification-Version" to "1.0",
            "OpenIDE-Module-Java-Dependencies" to "Java > 21",
            "OpenIDE-Module-Module-Dependencies" to listOf(
                "org.netbeans.libs.javacapi > 8.58.0.3",
                "org.netbeans.modules.java.source.base > 2.85.0.6.4.3.8.1",
                "org.netbeans.api.java.classpath/1 > 1.88",
                "org.netbeans.modules.java.platform/1 > 1.0",
                "org.openide.filesystems > 9.47",
                "org.openide.modules > 7.82",
                "org.openide.util > 9.42",
                "org.openide.util.lookup > 8.68",
                "org.openide.util.ui > 9.0",
                "org.netbeans.modules.editor.mimelookup/1 > 1.70",
                "org.netbeans.modules.editor.completion/1 > 1.70",
                "org.netbeans.modules.autoupdate.services > 1.0",
            ).joinToString(", "),
        )
    }
}

val netbeansIntegrationTest = tasks.register("netbeansIntegrationTest") {
    group = "verification"
    description = "Compiles test code in a real NetBeans with the GlassBox module and the javac agent."
    dependsOn(":unitTests", nbm, e2eJar)
    val release = netbeansRelease
    val module = nbm.flatMap { it.archiveFile }
    val probe = e2eJar.flatMap { it.archiveFile }
    val agent: FileCollection = bundled.filter { it.name.startsWith("glassbox-javac-agent") }
    val annotations: FileCollection = files(project(":glassbox-annotation").tasks.named("jar"))
    // The fixture's main code compiles against it: built before the test, not only when lying around.
    inputs.files(annotations).withPropertyName("annotations").withNormalizer(ClasspathNormalizer::class)
    val downloads = File(gradle.gradleUserHomeDir, "caches/glassbox-ides")
    val work = layout.buildDirectory.dir("it/netbeans")
    val codeName = codeNameBase
    val probeCodeName = e2eCodeName
    val moduleVersion = project.version.toString()
    val jdk = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
        .map { it.metadata.installationPath.asFile.absolutePath }
    doLast {
        val root = work.get().asFile.also { it.deleteRecursively(); it.mkdirs() }
        val home = NetBeansSandbox.ensure(File(downloads, "netbeans-${release.get()}"), release.get(), downloads) {
            logger.lifecycle(it)
        }
        val userdir = File(root, "userdir")
        NetBeansSandbox.installNbm(module.get().asFile, userdir, codeName, moduleVersion)
        NetBeansSandbox.installJar(probe.get().asFile, userdir, probeCodeName, "1.0")

        // The main code compiled, the test code as sources, as the editor sees a built project.
        val project = File(root, "project")
        fun write(path: String, text: String) = File(project, path).apply { parentFile.mkdirs(); writeText(text.trimIndent() + "\n") }
        val calc = write(
            "src/main/java/com/acme/Calc.java",
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            public class Calc {
              @GlassBox private int state;
              @GlassBox(visibility = GlassBox.PACKAGE) private int nearby;
              @GlassBox(testClasses = "{class}Test") private int own;
              private int hidden;
              @GlassBox private int step() { return 1; }
            }
            """,
        )
        write(
            "src/test/java/com/acme/other/CalcTest.java",
            """
            package com.acme.other;
            class CalcTest {
              int use(com.acme.Calc calc) {
                calc.state = 1;
                return calc.step() + calc.own + calc.nearby + calc.hidden;
              }
            }
            """,
        )
        write(
            "src/test/java/com/acme/other/PricingTest.java",
            """
            package com.acme.other;
            class PricingTest {
              int use(com.acme.Calc calc) { return calc.own; }
            }
            """,
        )
        val classpath = annotations.files.joinToString(File.pathSeparator) { it.absolutePath }
        val mainClasses = File(project, "main-classes").also { it.mkdirs() }
        check(
            javax.tools.ToolProvider.getSystemJavaCompiler().run(
                null, null, null, "--release", "17", "-cp", classpath, "-d", mainClasses.absolutePath, calc.absolutePath,
            ) == 0,
        ) { "Cannot compile the main code of the fixture" }

        val result = File(root, "result.txt")
        val output = File(root, "netbeans-output.txt")
        val process = ProcessBuilder(
            NetBeansSandbox.launcher(home).absolutePath,
            "--nosplash",
            "--userdir", userdir.absolutePath,
            "--cachedir", File(root, "cache").absolutePath,
            "--jdkhome", jdk.get(),
            "-J-javaagent:${agent.singleFile.absolutePath}",
            "-J-Dglassbox.e2e.project=${project.absolutePath}",
            "-J-Dglassbox.e2e.out=${result.absolutePath}",
            "-J-Dglassbox.e2e.classpath=$classpath",
        ).redirectErrorStream(true).redirectOutput(output).start()
        if (!process.waitFor(10, TimeUnit.MINUTES)) {
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            throw GradleException("NetBeans did not finish within 10 minutes; see $output and ${File(userdir, "var/log/messages.log")}")
        }
        val lines = if (result.isFile) result.readLines() else emptyList()
        val log = File(userdir, "var/log/messages.log").let { if (it.isFile) it.readText() else "" }
        val problems = buildList {
            if ("DONE" !in lines) add("the probe did not finish: $lines")
            // The agent publishes the version of its jar, the module's own.
            if ("agent $moduleVersion" !in lines) add("the javac agent is not active or has no version: $lines")
            if ("completion NotOpenedCompletion" !in lines) add("GlassBox's completion is not registered: $lines")
            if ("plugin GlassBox" !in lines) add("Tools > Plugins (Show Details) does not list GlassBox: $lines")
            // With GlassBox: only the members the rules keep closed (nearby: package visibility, hidden: not
            // opened, own: not for PricingTest).
            val errors = lines.filter { it.startsWith("error ") }.map { it.removePrefix("error ") }.sorted()
            val expected = listOf("CalcTest.java:5", "CalcTest.java:5", "PricingTest.java:3")
            if (errors != expected) add("errors $errors, expected $expected")
            if ("ClassCastException" in log) add("messages.log has a ClassCastException")
            // org.eclipse.osgi is no longer bundled (jdtBundled excludes it, see "bundled into the NBM" above),
            // so NetBeans' OSGi support no longer finds an Equinox launcher there to complain about.
            log.lines().filter { it.startsWith("SEVERE") || (it.contains("Exception") && it.contains("macstab")) }
                .forEach { add("messages.log: $it") }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("NetBeans integration test failed:\n" + problems.joinToString("\n") + "\nLog: ${File(userdir, "var/log/messages.log")}")
        }
        logger.lifecycle("NetBeans compiled the test code with GlassBox as expected: $lines")
    }
}
