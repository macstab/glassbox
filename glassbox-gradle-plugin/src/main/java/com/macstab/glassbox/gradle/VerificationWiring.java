/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.concurrent.Callable;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.execution.TaskExecutionGraph;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.jvm.tasks.Jar;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import com.macstab.glassbox.rules.RuleId;

/**
 * Registers {@code verifyGlassBoxNoLeak}: proves that no opened class reached a produced archive;
 * part of {@code check}, a finalizer of every archive task (so {@code assemble}, {@code bootJar} or
 * any other archive alone still runs it) and run before every publishing task.
 */
final class VerificationWiring {

  private VerificationWiring() {}

  static void register(
      Project project,
      GlassBoxExtension extension,
      SourceSetContainer sourceSets,
      SourceSet main,
      Provider<Directory> buildDir,
      Provider<RegularFile> policyFile,
      Provider<Directory> opened,
      Provider<RegularFile> mainJar) {
    TaskProvider<GlassBoxVerifyNoLeakTask> verify =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.VERIFY_TASK,
                GlassBoxVerifyNoLeakTask.class,
                task -> {
                  task.setGroup(LifecycleBasePlugin.VERIFICATION_GROUP);
                  task.setDescription(
                      "Verifies that no GlassBox-opened class reached a produced archive.");
                  task.getOriginalClasses().from(main.getOutput().getClassesDirs());
                  task.getOpenedClasses().set(opened);
                  // Task outputs one by one; a provider of providers does not survive the
                  // configuration cache of Gradle 8.
                  for (String suite : extension.getSuites().get()) {
                    SourceSet sourceSet = sourceSets.findByName(suite);
                    if (sourceSet != null) {
                      task.getLibraryClasses()
                          .from(
                              LibrariesWiring.librariesTask(project, suite)
                                  .flatMap(GlassBoxLibrariesTask::getOutputDirectory));
                    }
                  }
                  task.getArtifacts().from(project.getTasks().withType(Jar.class));
                  task.getMainRuntimeClasspath()
                      .from(project.files((Callable<FileCollection>) main::getRuntimeClasspath));
                  task.getMainArtifact().set(mainJar);
                  task.getPolicyFile().set(policyFile);
                  task.getFailOnLeak().set(extension.getFailOnLeak());
                  task.getAllowGlassBoxInMain().set(extension.getAllowGlassBoxInMain());
                  task.getReportFile().set(buildDir.map(dir -> dir.file("reports/leaks.json")));
                  // Disabling the check (failOnLeak = false) or allowing GB0212 in the main code
                  // only logs a warning; without this, the warning would only appear on the first
                  // build, because every later build would find the task UP_TO_DATE.
                  task.getOutputs()
                      .upToDateWhen(t ->
                          extension.getFailOnLeak().get()
                              && !extension.getAllowGlassBoxInMain().get());
                });
    project
        .getTasks()
        .named(LifecycleBasePlugin.CHECK_TASK_NAME)
        .configure(task -> task.dependsOn(verify));
    // Every archive (jar, war, zip, tar, bootJar, shadowJar, ...) runs the check afterwards, even
    // alone (`assemble`, `bootJar`): producing one must not be possible without it.
    project
        .getTasks()
        .withType(AbstractArchiveTask.class)
        .configureEach(task -> task.finalizedBy(verify));
    // Publishing tasks: by category (Gradle's own convention for every publish plugin, not only
    // its own PublishToMaven*/PublishToIvy* types) rather than by the task's own name, which a
    // third-party plugin need not start with "publish" (for example artifactoryPublish). The
    // group a task's own registration block sets is only final once the project is fully
    // evaluated, so this reconciles after that, at the cost of realizing every task of the
    // project (no configuration avoidance for this one check).
    project.afterEvaluate(evaluated -> {
      for (Task task : evaluated.getTasks()) {
        if (isPublishing(task)) {
          task.dependsOn(verify);
        }
      }
    });
    requireVerifyForArchivesAndPublishing(project, extension, verify);
  }

  private static boolean isPublishing(Task task) {
    return task.getName().startsWith("publish") || "publishing".equalsIgnoreCase(task.getGroup());
  }

  /**
   * Fails the build if an archive is built or something is published while {@code
   * verifyGlassBoxNoLeak} was excluded ({@code -x}), disabled ({@code enabled = false}) or made a
   * no-op ({@code onlyIf}): {@code finalizedBy} and {@code dependsOn} above only run the task when
   * it stays part of the graph; this closes that gap with the same guidance {@code failOnLeak =
   * false} gives everywhere else.
   */
  private static void requireVerifyForArchivesAndPublishing(
      Project project, GlassBoxExtension extension, TaskProvider<GlassBoxVerifyNoLeakTask> verify) {
    project
        .getGradle()
        .getTaskGraph()
        .whenReady((TaskExecutionGraph graph) -> {
          boolean archiveOrPublishScheduled =
              graph.getAllTasks().stream()
                  .anyMatch(task ->
                      task.getProject().equals(project)
                          && (task instanceof AbstractArchiveTask || isPublishing(task)));
          if (!archiveOrPublishScheduled) {
            return;
          }
          GlassBoxVerifyNoLeakTask verifyTask = verify.get();
          boolean verifyWillRun =
              graph.hasTask(verifyTask)
                  && verifyTask.getEnabled()
                  && verifyTask.getOnlyIf().isSatisfiedBy(verifyTask);
          if (verifyWillRun) {
            return;
          }
          String message =
              "GlassBox: verifyGlassBoxNoLeak was excluded, disabled or made a no-op (onlyIf),"
                  + " but this build produces an archive or publishes one; remove -x"
                  + " verifyGlassBoxNoLeak, enabled = false or onlyIf, or accept the risk with"
                  + " glassbox { failOnLeak = false }, which warns on every build instead ("
                  + RuleId.GB0602
                  + ").";
          if (extension.getFailOnLeak().get()) {
            throw new GradleException(message);
          }
          project
              .getLogger()
              .warn(
                  "GlassBox: [{}] leak verification is disabled (glassbox.failOnLeak = false)",
                  RuleId.GB0602);
        });
  }
}
