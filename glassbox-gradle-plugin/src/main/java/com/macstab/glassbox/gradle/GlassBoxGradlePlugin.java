/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.tasks.Jar;

import com.macstab.glassbox.gradle.internal.ConfiguredSuites;
import com.macstab.glassbox.gradle.internal.CoverageWiring;
import com.macstab.glassbox.gradle.internal.ExtensionDefaults;
import com.macstab.glassbox.gradle.internal.LibrariesWiring;
import com.macstab.glassbox.gradle.internal.MainTransformation;
import com.macstab.glassbox.gradle.internal.SuiteWiring;
import com.macstab.glassbox.gradle.internal.VerificationWiring;

/**
 * The {@code com.macstab.glassbox} plugin.
 *
 * <p>Registers:
 *
 * <ul>
 *   <li>{@code glassboxPolicy}: writes the policy for the transformation and the javac plugin,
 *   <li>{@code glassboxFingerprint}: snapshots the main sources before {@code compileJava} reads
 *       them,
 *   <li>{@code glassboxClasses}: copies the main classes to {@code build/glassbox/classes/main} and
 *       opens every {@code @GlassBox} element there,
 *   <li>{@code glassboxScan<Suite>} and {@code glassboxLibraries<Suite>}: collect the
 *       {@code @GlassBoxFor} declarations of a test suite and open the declared classes of
 *       dependencies and other projects in copies of their jars and class directories,
 *   <li>{@code verifyGlassBoxNoLeak}: proves that no opened class reached a produced archive; part
 *       of {@code check} and run before every publishing task (every archive task also checks the
 *       file it writes).
 * </ul>
 *
 * <p>With the {@code jacoco} plugin, the execution data of the configured suites' test tasks is
 * translated to the original classes after the tests ran, so every JaCoCo report reads the main
 * classes.
 *
 * <p>Only the compile and test tasks of the configured suites are rewired: they see the opened
 * classes instead of the main class directories and the main jar, and the opened library copies
 * instead of the original entries. The main resources stay on the classpath. {@code jar},
 * publications and every other consumer of the main source set are never touched.
 *
 * <p>The wiring is split by concern: {@link ExtensionDefaults} sets the extension's conventions,
 * {@link MainTransformation} registers {@code glassboxPolicy}, {@code glassboxFingerprint} and
 * {@code glassboxClasses}, {@link LibrariesWiring} registers {@code glassboxScan<Suite>} and {@code
 * glassboxLibraries<Suite>}, {@link SuiteWiring} rewires the compile and test tasks of the
 * configured suites, {@link CoverageWiring} translates their JaCoCo data, and {@link
 * VerificationWiring} registers {@code verifyGlassBoxNoLeak}. This class only composes them.
 */
public final class GlassBoxGradlePlugin implements Plugin<Project> {

  /** The extension name. */
  public static final String EXTENSION = "glassbox";

  /** Name of the transformation task. */
  public static final String CLASSES_TASK = "glassboxClasses";

  /** Name of the policy task. */
  public static final String POLICY_TASK = "glassboxPolicy";

  /** Name of the task that snapshots the main sources before compilation reads them. */
  public static final String FINGERPRINT_TASK = "glassboxFingerprint";

  /** Prefix of the tasks that collect the {@code @GlassBoxFor} declarations of a suite. */
  public static final String SCAN_TASK = "glassboxScan";

  /** Prefix of the tasks that open the classes declared with {@code @GlassBoxFor}. */
  public static final String LIBRARIES_TASK = "glassboxLibraries";

  /** Name of the leak verification task. */
  public static final String VERIFY_TASK = "verifyGlassBoxNoLeak";

  /** Creates the plugin; Gradle instantiates it. */
  public GlassBoxGradlePlugin() {}

  @Override
  public void apply(Project project) {
    GlassBoxExtension extension =
        project.getExtensions().create(EXTENSION, GlassBoxExtension.class);
    ExtensionDefaults.apply(project, extension);
    project.getPluginManager().withPlugin("java", plugin -> configure(project, extension));
  }

  private static void configure(Project project, GlassBoxExtension extension) {
    SourceSetContainer sourceSets =
        project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
    SourceSet main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
    Provider<Directory> buildDir = project.getLayout().getBuildDirectory().dir("glassbox");
    ConfiguredSuites suites = new ConfiguredSuites(project, sourceSets);

    MainTransformation.Result transformation =
        MainTransformation.register(project, extension, sourceSets, suites, main, buildDir);
    Provider<RegularFile> policyFile = transformation.policyFile();
    Provider<Directory> opened = transformation.opened();
    Provider<RegularFile> mainAccess = transformation.mainAccess();
    Provider<Boolean> transformed = transformation.transformed();

    TaskProvider<Jar> jar = project.getTasks().named(JavaPlugin.JAR_TASK_NAME, Jar.class);
    Provider<RegularFile> mainJar = jar.flatMap(Jar::getArchiveFile);

    VerificationWiring.register(
        project, extension, suites, main, buildDir, policyFile, opened, mainJar);

    FileCollection mainOutputs = project.files(main.getOutput().getClassesDirs(), mainJar);
    FileCollection mainClasses = main.getOutput().getClassesDirs();
    sourceSets.configureEach(sourceSet -> {
      if (!sourceSet.getName().equals(SourceSet.MAIN_SOURCE_SET_NAME)) {
        LibrariesWiring.registerLibraryTasks(
            project, sourceSet, buildDir, policyFile, mainClasses, mainOutputs, extension);
      }
    });

    SuiteWiring.wire(
        project, extension, sourceSets, policyFile, opened, mainAccess, mainJar, transformed);
    // Scala is not supported (README, Limitations); say so once per project. The scala plugin
    // applies scala-base, which a build can also apply alone for its own Scala source sets.
    project
        .getPluginManager()
        .withPlugin(
            "scala-base",
            plugin ->
                project
                    .getLogger()
                    .warn(
                        "GlassBox: Scala is not supported: Scala test code cannot use opened"
                            + " members, and @GlassBoxFor in a Java file under a Scala source"
                            + " directory is ignored."));
    project
        .getPluginManager()
        .withPlugin(
            "jacoco",
            plugin -> CoverageWiring.wire(project, extension, sourceSets, main, opened, buildDir));
  }
}
