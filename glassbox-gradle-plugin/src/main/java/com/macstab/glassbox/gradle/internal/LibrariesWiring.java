/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

import org.gradle.api.JavaVersion;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.FileTree;
import org.gradle.api.file.RegularFile;
import org.gradle.api.file.SourceDirectorySet;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;

/**
 * Registers {@code glassboxScan<Suite>} and {@code glassboxLibraries<Suite>} for a source set, and
 * looks the libraries task up for the suite wiring and the leak verification.
 */
public final class LibrariesWiring {

  private LibrariesWiring() {}

  /**
   * Registers {@code glassboxScan<Suite>} and {@code glassboxLibraries<Suite>} for a source set.
   * They only run for the configured suites, whose compile and test tasks use their outputs.
   */
  public static void registerLibraryTasks(
      Project project,
      SourceSet suite,
      Provider<Directory> buildDir,
      Provider<RegularFile> policyFile,
      FileCollection mainClasses,
      FileCollection mainOutputs,
      GlassBoxExtension extension) {
    String name = suite.getName();
    // Read lazily: suites from jvm-test-suite set their classpath after the tasks are created.
    Callable<FileCollection> compileClasspath = suite::getCompileClasspath;
    TaskProvider<GlassBoxScanTask> scan =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.SCAN_TASK + TaskNames.capitalize(name),
                GlassBoxScanTask.class,
                task -> {
                  task.setDescription(
                      "Collects the @GlassBoxFor declarations of the " + name + " sources.");
                  // The groovy plugin may be applied after this task is registered, so the Java
                  // files of the Groovy source directories are read lazily.
                  task.getSources()
                      .from(
                          suite.getJava(),
                          project.files((Callable<List<FileTree>>) () -> jointJavaSources(suite)));
                  // Read lazily, like the classpath: the roots are not final at registration. The
                  // snapshot walks every Java file below them, so exactly that tree is an input,
                  // not only what the suite's include/exclude filters leave (getSources above).
                  Supplier<List<File>> roots = () -> javaSourceRoots(suite);
                  task.getSourceRoots().from(project.files((Callable<List<File>>) roots::get));
                  // A files(Callable), not a provider of file trees: Gradle 8's configuration cache
                  // cannot load the latter back.
                  task.getSnapshotSources()
                      .from(
                          project.files(
                              (Callable<List<FileTree>>)
                                  () ->
                                      roots.get().stream()
                                          .<FileTree>map(root ->
                                              project.fileTree(
                                                  root, tree -> tree.include("**/*.java")))
                                          .toList()));
                  // The Groovy sources are only checked for a declaration the scan would ignore.
                  // The groovy plugin may be applied after this task is registered, so read lazily.
                  task.getGroovySources()
                      .from(
                          project.files(
                              (Callable<List<FileTree>>) () -> groovyTrees(project, suite)));
                  task.getSourceRootPaths()
                      .set(
                          project.provider(() ->
                              roots.get().stream()
                                  .map(root -> FileSupport.relative(project.getProjectDir(), root))
                                  .toList()));
                  task.getClasspath().from(project.files(compileClasspath));
                  task.getDeclarationsFile()
                      .set(buildDir.map(dir -> dir.file("declarations/" + name + ".json")));
                  task.getSnapshotFile()
                      .set(buildDir.map(dir -> dir.file("declarations/" + name + ".sources")));
                  task.getBuildDirectoryPath().set(relativeBuildDirectory(project));
                  // What the suite's compile task is configured with, read when the scan runs: the
                  // build script may still change it after this task is registered.
                  Provider<JavaCompile> compile =
                      project.provider(() ->
                          project
                              .getTasks()
                              .named(suite.getCompileJavaTaskName(), JavaCompile.class)
                              .get());
                  task.getEncoding().set(compile.map(c -> c.getOptions().getEncoding()));
                  task.getSourceLevel().set(sourceLevel(compile));
                  task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
                });
    project
        .getTasks()
        .register(
            GlassBoxGradlePlugin.LIBRARIES_TASK + TaskNames.capitalize(name),
            GlassBoxLibrariesTask.class,
            task -> {
              task.setGroup(LifecycleBasePlugin.BUILD_GROUP);
              task.setDescription(
                  "Opens the classes the " + name + " sources declare with @GlassBoxFor.");
              // Registered for every source set, but it only does something for the configured
              // suites: their compile and test tasks are the ones that depend on its outputs.
              task.onlyIf(
                  "the " + name + " source set is a configured suite",
                  t -> extension.getSuites().get().contains(name));
              task.getDeclarationsFile().set(scan.flatMap(GlassBoxScanTask::getDeclarationsFile));
              task.getSourcesSnapshotFile().set(scan.flatMap(GlassBoxScanTask::getSnapshotFile));
              task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
              // The dependencies of compile and test runtime: a project dependency is a class
              // directory for compilation and a jar at runtime. The source-set classpaths are not
              // used, the runtime classpath holds the suite's own output.
              ConfigurationContainer configurations = project.getConfigurations();
              task.getClasspath()
                  .from(
                      project
                          .files(
                              configurations.named(suite.getCompileClasspathConfigurationName()),
                              configurations.named(suite.getRuntimeClasspathConfigurationName()))
                          .filter(new ExcludeFiles(mainOutputs)));
              task.getProjectClasses().from(mainClasses);
              task.getSourceRoots()
                  .from(project.files((Callable<List<File>>) () -> javaSourceRoots(suite)));
              task.getPolicyFile().set(policyFile);
              task.getOutputDirectory().set(buildDir.map(dir -> dir.dir("libraries/" + name)));
              task.getReplacementsFile()
                  .set(buildDir.map(dir -> dir.file("libraries/" + name + ".replaced")));
              task.getFingerprintFile()
                  .set(buildDir.map(dir -> dir.file("libraries/" + name + ".fingerprint")));
              task.getAccessFile()
                  .set(buildDir.map(dir -> dir.file("access/opened-" + name + ".json")));
              task.getReportFile()
                  .set(buildDir.map(dir -> dir.file("reports/" + name + "-libraries.json")));
            });
  }

  /** Every Groovy file below the Groovy source directories of a source set, if it has any. */
  private static List<FileTree> groovyTrees(Project project, SourceSet suite) {
    return groovy(suite).stream()
        .flatMap(directories -> directories.getSourceDirectories().getFiles().stream())
        .sorted()
        .<FileTree>map(root -> project.fileTree(root, tree -> tree.include("**/*.groovy")))
        .toList();
  }

  /**
   * The Java files of the Groovy source directories of a source set: groovyc compiles them jointly
   * with the Groovy files, so their {@code @GlassBoxFor} declarations count like any other.
   */
  private static List<FileTree> jointJavaSources(SourceSet suite) {
    return groovy(suite).stream()
        .<FileTree>map(directories -> directories.matching(files -> files.include("**/*.java")))
        .toList();
  }

  /**
   * Every source directory that holds Java files of the suite, sorted: the Java source directories
   * and the Groovy ones (see {@link #jointJavaSources}).
   */
  private static List<File> javaSourceRoots(SourceSet suite) {
    Set<File> roots = new TreeSet<>(suite.getJava().getSourceDirectories().getFiles());
    groovy(suite)
        .ifPresent(directories -> roots.addAll(directories.getSourceDirectories().getFiles()));
    return List.copyOf(roots);
  }

  /** The Groovy source directories of a source set, if the groovy plugin gave it any. */
  private static Optional<SourceDirectorySet> groovy(SourceSet suite) {
    return suite.getExtensions().findByName("groovy") instanceof SourceDirectorySet directories
        ? Optional.of(directories)
        : Optional.empty();
  }

  /**
   * The Java feature version a compile task compiles for: its release, else its source
   * compatibility, else the language version of its toolchain; absent if none is set.
   */
  private static Provider<Integer> sourceLevel(Provider<JavaCompile> compile) {
    Provider<Integer> sourceCompatibility =
        compile
            .map(JavaCompile::getSourceCompatibility)
            .map(level -> Integer.valueOf(JavaVersion.toVersion(level).getMajorVersion()));
    Provider<Integer> toolchain =
        compile
            .flatMap(JavaCompile::getJavaCompiler)
            .map(javaCompiler -> javaCompiler.getMetadata().getLanguageVersion().asInt());
    return compile
        .flatMap(task -> task.getOptions().getRelease())
        .orElse(sourceCompatibility)
        .orElse(toolchain);
  }

  /**
   * The build directory, relative to the project directory (absolute outside it), as {@code
   * glassboxFingerprint} records it: a source root below it is generated and not fingerprinted.
   */
  private static Provider<String> relativeBuildDirectory(Project project) {
    File projectDir = project.getProjectDir();
    return project
        .getLayout()
        .getBuildDirectory()
        .map(dir -> FileSupport.relative(projectDir, dir.getAsFile()));
  }

  /**
   * The {@code glassboxLibraries<Suite>} task; registered for every source set, so this always
   * succeeds once the whole build is configured. Used where the configured suites are already known
   * at configuration time (the leak verification).
   */
  static TaskProvider<GlassBoxLibrariesTask> librariesTask(Project project, String suiteName) {
    return project
        .getTasks()
        .named(
            GlassBoxGradlePlugin.LIBRARIES_TASK + TaskNames.capitalize(suiteName),
            GlassBoxLibrariesTask.class);
  }

  /**
   * The {@code glassboxLibraries<Suite>} task, looked up by name only when the returned provider is
   * resolved, not when it is built.
   *
   * <p>Needed where a compile or test task of the suite may itself be realized before {@code
   * glassboxLibraries<Suite>} is registered: with a {@code jvm-test-suite} suite and an eager
   * realization of {@code JavaCompile} tasks (for example {@code tasks.withType<JavaCompile> { ...
   * }}, which realizes every matching task from then on, including ones registered later), the
   * suite's compile task can be created, running this lookup, before its sibling {@code
   * glassboxLibraries<Suite>} is registered. {@link #librariesTask} would fail right there;
   * resolving the name later, once the whole build is configured, does not.
   */
  static Provider<GlassBoxLibrariesTask> deferredLibrariesTask(Project project, String suiteName) {
    String name = GlassBoxGradlePlugin.LIBRARIES_TASK + TaskNames.capitalize(suiteName);
    return project.provider(
        () -> project.getTasks().named(name, GlassBoxLibrariesTask.class).get());
  }

  /** The access file of a suite's {@code glassboxLibraries<Suite>} task. */
  static Provider<RegularFile> accessFile(Project project, String suiteName) {
    return deferredLibrariesTask(project, suiteName).flatMap(GlassBoxLibrariesTask::getAccessFile);
  }
}
