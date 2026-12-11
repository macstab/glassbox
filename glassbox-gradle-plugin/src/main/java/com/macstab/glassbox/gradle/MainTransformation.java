/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.gradle.testing.jacoco.tasks.JacocoReportBase;

/**
 * Registers {@code glassboxPolicy} and {@code glassboxClasses}: writes the policy and copies and
 * opens every {@code @GlassBox} element of the main code. With the {@code jacoco} plugin, also
 * points {@code jacoco<Suite>Report} and {@code jacoco<Suite>CoverageVerification} of the
 * configured suites at the opened classes.
 */
final class MainTransformation {

  private MainTransformation() {}

  /** The providers the other wiring seams build on. */
  record Result(
      Provider<RegularFile> policyFile,
      Provider<Directory> opened,
      Provider<RegularFile> mainAccess,
      Provider<Boolean> transformed) {}

  static Result register(
      Project project,
      GlassBoxExtension extension,
      SourceSetContainer sourceSets,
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
                  task.getModuleName().set(project.getName());
                  task.getProjectVersion()
                      .set(project.provider(() -> String.valueOf(project.getVersion())));
                  task.getTestSourceRoots()
                      .set(
                          extension
                              .getSuites()
                              .map(suites -> testSourceRoots(projectDir, sourceSets, suites)));
                  task.getPolicyFile().set(buildDir.map(dir -> dir.file("policy.json")));
                });
    Provider<RegularFile> policyFile = policy.flatMap(GlassBoxPolicyTask::getPolicyFile);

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
                  task.getPolicyFile().set(policyFile);
                  task.getOutputDirectory().set(buildDir.map(dir -> dir.dir("classes/main")));
                  task.getReportFile().set(buildDir.map(dir -> dir.file("reports/main.json")));
                  task.getAccessFile()
                      .set(buildDir.map(dir -> dir.file("access/opened-main.json")));
                });
    Provider<Directory> opened = classes.flatMap(GlassBoxClassesTask::getOutputDirectory);
    Provider<RegularFile> mainAccess = classes.flatMap(GlassBoxClassesTask::getAccessFile);
    project
        .getPluginManager()
        .withPlugin("jacoco", plugin -> configureJacoco(project, extension, opened));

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
   * JaCoCo identifies classes by a checksum of their bytes, and the tests ran against the opened
   * bytes; with the original classes the report would show no coverage at all.
   */
  private static void configureJacoco(
      Project project, GlassBoxExtension extension, Provider<Directory> opened) {
    project
        .getTasks()
        .withType(JacocoReportBase.class)
        .configureEach(task -> {
          for (String suite : extension.getSuites().get()) {
            String name = GlassBoxGradlePlugin.capitalize(suite);
            if (task.getName().equals("jacoco" + name + "Report")
                || task.getName().equals("jacoco" + name + "CoverageVerification")) {
              task.getClassDirectories().setFrom(opened);
            }
          }
        });
  }

  /**
   * The absolute source directories of the configured suites, every language (the sources that make
   * up a source set, minus its resources). Resolved when the property is queried, after the suites
   * and every source set are configured.
   */
  private static List<String> testSourceRoots(
      File projectDir, SourceSetContainer sourceSets, List<String> suites) {
    Set<File> roots = new LinkedHashSet<>();
    for (String suite : suites) {
      SourceSet sourceSet = sourceSets.findByName(suite);
      if (sourceSet == null) {
        continue;
      }
      Set<File> dirs = new LinkedHashSet<>(sourceSet.getAllSource().getSrcDirs());
      dirs.removeAll(sourceSet.getResources().getSrcDirs());
      roots.addAll(dirs);
    }
    // Relative to the project, so the policy (an input of compilation) does not depend on where the
    // project is checked out and the build cache stays relocatable.
    return roots.stream()
        .map(root -> projectDir.toPath().relativize(root.toPath()).toString().replace('\\', '/'))
        .toList();
  }
}
