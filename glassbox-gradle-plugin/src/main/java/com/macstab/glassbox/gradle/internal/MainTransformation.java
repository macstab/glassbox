/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;

import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.file.SourceDirectorySet;
import org.gradle.api.plugins.ExtensionContainer;
import org.gradle.api.plugins.ExtensionsSchema;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;
import com.macstab.glassbox.rules.PolicyFiles;

/**
 * Registers {@code glassboxPolicy}, {@code glassboxFingerprint} and {@code glassboxClasses}: writes
 * the policy, snapshots the main sources before {@code compileJava} reads them, then copies and
 * opens every {@code @GlassBox} element of the main code.
 */
public final class MainTransformation {

  private MainTransformation() {}

  /** The providers the other wiring seams build on. */
  public record Result(
      Provider<RegularFile> policyFile,
      Provider<Directory> opened,
      Provider<RegularFile> mainAccess,
      Provider<Boolean> transformed) {}

  /** Registers the three tasks. */
  public static Result register(
      Project project,
      GlassBoxExtension extension,
      SourceSetContainer sourceSets,
      ConfiguredSuites configuredSuites,
      SourceSet main,
      Provider<Directory> buildDir) {
    File projectDir = project.getProjectDir();
    TaskProvider<GlassBoxPolicyTask> policy =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.POLICY_TASK,
                GlassBoxPolicyTask.class,
                task -> {
                  task.setDescription("Writes the GlassBox policy.");
                  task.getDenyTargets().set(extension.getTargets().getDeny());
                  task.getDenyMemberNames().set(extension.getMembers().getDeny());
                  task.getDenyMemberTypes().set(extension.getMembers().getDenyTypes());
                  task.getTestPackages().set(extension.getAccess().getTestPackages());
                  task.getTestClasses().set(extension.getAccess().getTestClasses());
                  task.getDenyTestPackages().set(extension.getAccess().getDenyTestPackages());
                  task.getDenyTestClasses().set(extension.getAccess().getDenyTestClasses());
                  task.getFrameworkPackages().set(extension.getFrameworkPackages());
                  task.getSeverities().set(extension.getSeverities());
                  task.getAllowAccept().set(extension.getAllowAccept());
                  task.getCloseExpired().set(extension.getCloseExpired());
                  // Includes the environment variable, so it is an input of the task.
                  task.getAllowGlassBoxInMain().set(extension.getAllowGlassBoxInMain());
                  task.getRequiredAttributes().set(extension.getRequiredAttributes());
                  task.getRequiredAudit().set(extension.getRequiredAudit());
                  task.getModuleName().set(project.getName());
                  task.getProjectVersion()
                      .set(project.provider(() -> String.valueOf(project.getVersion())));
                  task.getTestSourceRoots()
                      .set(
                          extension
                              .getSuites()
                              .map(suites ->
                                  testSourceRoots(
                                      projectDir, sourceSets, configuredSuites, suites)));
                  task.getPolicyFile().set(buildDir.map(dir -> dir.file("policy.json")));
                  task.getVersionFile()
                      .set(buildDir.map(dir -> dir.file(PolicyFiles.VERSION_FILE)));
                });
    Provider<RegularFile> policyFile = policy.flatMap(GlassBoxPolicyTask::getPolicyFile);

    TaskProvider<GlassBoxFingerprintTask> fingerprint =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.FINGERPRINT_TASK,
                GlassBoxFingerprintTask.class,
                task -> {
                  task.setDescription("Snapshots the main sources before compileJava reads them.");
                  task.getSourceRoots().from(sourceDirectoryCollection(project, main));
                  task.getPolicyFile().set(policyFile);
                  task.getVersionFile().set(policy.flatMap(GlassBoxPolicyTask::getVersionFile));
                  task.getSnapshotFile()
                      .set(buildDir.map(dir -> dir.file("fingerprint/main.snapshot")));
                  task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
                  task.getBuildDirectoryPath()
                      .set(
                          project
                              .getLayout()
                              .getBuildDirectory()
                              .map(dir -> FileSupport.relative(projectDir, dir.getAsFile())));
                });
    // Ordering only, never a dependency on its own: a plain compileJava (nothing in this build
    // needs glassboxClasses) must not pay for a snapshot it never uses. glassboxClasses pulls
    // glassboxFingerprint into the graph below (its snapshot file is an input), and only then does
    // this ordering apply, making sure compileJava never reads sources glassboxFingerprint has not
    // snapshotted yet.
    project
        .getTasks()
        .named(main.getCompileJavaTaskName())
        .configure(task -> task.mustRunAfter(fingerprint));
    // The snapshot covers every language (languageSources), but only compileJava is ordered above.
    // Groovy's and Scala's own compile task already depends on compileJava (so it runs after,
    // transitively after the snapshot too), but Kotlin's compileKotlin is the other way round:
    // compileJava depends on it, so it can run, and read the Kotlin sources, before the snapshot
    // exists. Matched by name, lazily, since the Kotlin plugin may not be applied, or may be
    // applied after this plugin.
    project
        .getTasks()
        .matching(task -> task.getName().equals(main.getCompileTaskName("kotlin")))
        .configureEach(task -> task.mustRunAfter(fingerprint));

    TaskProvider<GlassBoxClassesTask> classes =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.CLASSES_TASK,
                GlassBoxClassesTask.class,
                task -> {
                  task.setGroup(LifecycleBasePlugin.BUILD_GROUP);
                  task.setDescription(
                      "Copies the main classes and opens every @GlassBox element for the tests.");
                  task.getClassesDirs().from(main.getOutput().getClassesDirs());
                  task.getAnalysisClasspath().from(main.getCompileClasspath());
                  task.getSourceRoots().from(sourceDirectoryCollection(project, main));
                  task.getPolicyFile().set(policyFile);
                  task.getProjectVersion()
                      .set(policy.flatMap(GlassBoxPolicyTask::getProjectVersion));
                  task.getOutputDirectory().set(buildDir.map(dir -> dir.dir("classes/main")));
                  task.getReportFile().set(buildDir.map(dir -> dir.file("reports/main.json")));
                  task.getAccessFile()
                      .set(buildDir.map(dir -> dir.file("access/opened-main.json")));
                  task.getLocationFile()
                      .set(buildDir.map(dir -> dir.file("opened-classes.location")));
                  task.getLocation()
                      .set(
                          buildDir.map(dir ->
                              FileSupport.relative(
                                  projectDir, dir.dir("classes/main").getAsFile())));
                  task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
                  task.getFingerprintFile()
                      .set(fingerprint.flatMap(GlassBoxFingerprintTask::getSnapshotFile));
                });
    Provider<Directory> opened = classes.flatMap(GlassBoxClassesTask::getOutputDirectory);
    Provider<RegularFile> mainAccess = classes.flatMap(GlassBoxClassesTask::getAccessFile);
    return new Result(policyFile, opened, mainAccess, transformed(project, classes));
  }

  /**
   * Whether {@code glassboxClasses} is part of this build's task graph and enabled, read once the
   * graph is final so a suite's compile or test task can refuse to run on missing or stale opened
   * classes (excluded with {@code -x glassboxClasses}, or disabled). A task must not read {@code
   * Task.getProject()} at execution time under the configuration cache, so this is computed here,
   * from the task graph, and only read back through the returned {@code Provider}.
   */
  private static Provider<Boolean> transformed(
      Project project, TaskProvider<GlassBoxClassesTask> classes) {
    Property<Boolean> transformed = project.getObjects().property(Boolean.class).convention(false);
    project
        .getGradle()
        .getTaskGraph()
        .whenReady(graph -> {
          GlassBoxClassesTask task = classes.get();
          transformed.set(graph.hasTask(task) && task.getEnabled());
        });
    return transformed;
  }

  /**
   * The absolute source directories of the configured suites, every language (see {@link
   * #languageSources}). Resolved when the property is queried, after the suites and every source
   * set are configured.
   *
   * @throws org.gradle.api.GradleException if a suite is main
   */
  private static List<String> testSourceRoots(
      File projectDir,
      SourceSetContainer sourceSets,
      ConfiguredSuites configuredSuites,
      List<String> suites) {
    Set<File> roots = new LinkedHashSet<>();
    for (String suite : configuredSuites.existing(suites)) {
      roots.addAll(sourceDirectories(sourceSets.getByName(suite)));
    }
    // Relative to the project, so the policy (an input of compilation) does not depend on where the
    // project is checked out and the build cache stays relocatable.
    return roots.stream().map(root -> FileSupport.relative(projectDir, root)).toList();
  }

  /**
   * The source directories of a source set as a file collection that keeps the build dependencies
   * of its source directory sets ({@code java.srcDir(generateTask)} stays produced by that task),
   * which the plain {@code File}s of {@link #sourceDirectories} lose. Read lazily, so a language
   * plugin applied after this one still counts.
   */
  private static FileCollection sourceDirectoryCollection(Project project, SourceSet sourceSet) {
    return project.files(
        (Callable<List<FileCollection>>)
            () ->
                languageSources(sourceSet).stream()
                    .map(SourceDirectorySet::getSourceDirectories)
                    .toList());
  }

  /** The source directories of a source set, every language (see {@link #languageSources}). */
  private static Set<File> sourceDirectories(SourceSet sourceSet) {
    Set<File> dirs = new LinkedHashSet<>();
    languageSources(sourceSet).forEach(language -> dirs.addAll(language.getSrcDirs()));
    return dirs;
  }

  /**
   * The source directory sets of a source set's languages: {@code java} and each one a plugin adds
   * as an extension of the source set ({@code groovy}, {@code kotlin}, {@code scala}). Not its
   * resources: a directory that holds both (markup or mapper files next to the classes, as in
   * Wicket or MyBatis) is still a source directory.
   */
  private static List<SourceDirectorySet> languageSources(SourceSet sourceSet) {
    List<SourceDirectorySet> languages = new ArrayList<>();
    languages.add(sourceSet.getJava());
    ExtensionContainer extensions = sourceSet.getExtensions();
    for (ExtensionsSchema.ExtensionSchema schema : extensions.getExtensionsSchema()) {
      if (SourceDirectorySet.class.isAssignableFrom(schema.getPublicType().getConcreteClass())) {
        languages.add((SourceDirectorySet) extensions.getByName(schema.getName()));
      }
    }
    return languages;
  }
}
