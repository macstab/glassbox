import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.file.FileTree
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.nio.file.Files

/**
 * Builds every Maven example twice, with GlassBox and with `-Dglassbox.skip=true` (same POM, because
 * Maven embeds the POM in every jar), and requires byte-identical jars: main, sources, javadoc. With
 * GlassBox the tests must pass as well.
 */
abstract class MavenGoldenTest : DefaultTask() {

    /** The examples directory of the repository. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val examples: DirectoryProperty

    /** Names of the Maven examples to build. */
    @get:Input
    abstract val exampleNames: ListProperty<String>

    /** The GlassBox version under test: the Maven plugin's revision and the examples' glassbox.version. */
    @get:Input
    abstract val glassboxVersion: Property<String>

    /** The Maven plugin project, installed before the examples are built. */
    @get:Internal
    abstract val pluginProject: DirectoryProperty

    /**
     * The plugin's sources, the input of this task: only {@code pom.xml} and {@code src/}, not the
     * build directories the integration tests write in parallel.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val pluginSources: FileTree
        get() = pluginProject.asFileTree.matching { include("pom.xml", "src/**") }

    /** The repository with the GlassBox libraries published by Gradle. */
    @get:Internal
    abstract val libraryRepository: DirectoryProperty

    /** Path of the Maven wrapper script. */
    @get:Input
    abstract val mavenWrapper: Property<String>

    /** JAVA_HOME for the Maven builds. */
    @get:Input
    abstract val javaHome: Property<String>

    /** Working directory with the copies, the local repository and the logs. */
    @get:OutputDirectory
    abstract val workDirectory: DirectoryProperty

    @TaskAction
    fun verify() {
        val work = workDirectory.get().asFile
        work.deleteRecursively()
        work.mkdirs()
        val localRepository = File(work, "m2")
        val settings = File(work, "settings.xml")
        settings.writeText(
            """
            <settings>
              <profiles>
                <profile>
                  <id>glassbox</id>
                  <repositories>
                    <repository>
                      <id>glassbox-local</id>
                      <url>${libraryRepository.get().asFile.toURI()}</url>
                      <snapshots><enabled>true</enabled><updatePolicy>always</updatePolicy></snapshots>
                    </repository>
                  </repositories>
                </profile>
              </profiles>
              <activeProfiles><activeProfile>glassbox</activeProfile></activeProfiles>
            </settings>
            """.trimIndent(),
        )
        val common = listOf(
            "-B", "-ntp", "-s", settings.absolutePath, "-Dmaven.repo.local=${localRepository.absolutePath}",
            "-Drevision=${glassboxVersion.get()}", "-Dglassbox.version=${glassboxVersion.get()}",
        )
        maven(
            pluginProject.get().asFile,
            common + listOf(
                "install", "-DskipTests", "-Dinvoker.skip=true",
                "-Dglassbox.localRepo=${libraryRepository.get().asFile.absolutePath}",
                // Its own build directory, so it runs in parallel with the integration tests.
                "-Dglassbox.buildDirectory=${File(workDirectory.get().asFile, "plugin-target").absolutePath}",
            ),
            File(work, "plugin.log"),
        )
        for (name in exampleNames.get()) {
            val with = copy(name, File(work, "$name/with"))
            val without = copy(name, File(work, "$name/without"))
            maven(with, common + "verify", File(work, "$name-with.log"))
            maven(
                without,
                common + listOf("package", "-Dmaven.test.skip=true", "-Dglassbox.skip=true"),
                File(work, "$name-without.log"),
            )
            val withJars = jars(with)
            val withoutJars = jars(without)
            if (withJars.keys != withoutJars.keys || withJars.none { it.key.endsWith("-sources.jar") }) {
                throw GradleException("$name: produced jars differ: ${withJars.keys} vs ${withoutJars.keys}")
            }
            for ((jar, bytes) in withJars) {
                if (!bytes.contentEquals(withoutJars.getValue(jar))) {
                    throw GradleException("$name: $jar differs between the builds with and without GlassBox")
                }
            }
            logger.lifecycle("GlassBox golden test: $name produces identical jars ${withJars.keys}")
        }
    }

    private fun copy(name: String, target: File): File {
        val source = examples.get().dir(name).asFile
        source.walkTopDown()
            .filter { it.isFile && !it.relativeTo(source).path.startsWith("target") }
            .forEach { file ->
                val destination = File(target, file.relativeTo(source).path)
                destination.parentFile.mkdirs()
                file.copyTo(destination)
            }
        return target
    }

    private fun jars(project: File): Map<String, ByteArray> =
        File(project, "target").listFiles { file -> file.name.endsWith(".jar") }
            .orEmpty()
            .sortedBy { it.name }
            .associate { it.name to Files.readAllBytes(it.toPath()) }

    private fun maven(directory: File, arguments: List<String>, log: File) {
        val wrapper = mavenWrapper.get()
        val command = if (wrapper.endsWith(".cmd")) listOf("cmd", "/c", wrapper) else listOf(wrapper)
        val process = ProcessBuilder(command + arguments)
            .directory(directory)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .apply { environment()["JAVA_HOME"] = javaHome.get() }
            .start()
        if (process.waitFor() != 0) {
            throw GradleException("Maven failed in $directory, see $log:\n" + log.readLines().takeLast(40).joinToString("\n"))
        }
    }
}
