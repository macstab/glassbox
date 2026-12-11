/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.execution.TaskExecutionGraph;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import com.macstab.glassbox.core.LeakVerifier;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;

/**
 * Registers {@code verifyGlassBoxNoLeak}, the {@code check}/publishing-time aggregate check over
 * every archive, and gives every {@link AbstractArchiveTask} (jar, war, zip, tar, bootJar,
 * shadowJar, a custom archive, ...) its own check of exactly the file it just wrote ({@link
 * ArchiveSelfCheck}): producing an archive, alone or as part of any other task, is never possible
 * without checking it, without that check building any other archive of the project. A self-checked
 * archive that is later found {@code UP_TO_DATE} or restored {@code FROM_CACHE} is not re-checked:
 * its content did not change since the build that wrote it, which ran this same check as part of
 * producing it (the check is a plain action of the task, not a separate one that could be skipped
 * on its own); the opened and original classes are deliberately not inputs of archive tasks, so
 * changing them alone never forces every archive to be rebuilt just to be re-checked. The
 * self-check only ever compares against this project's own classes, not the per-suite
 * {@code @GlassBoxFor} library directories {@link GlassBoxVerifyNoLeakTask} also checks (see {@link
 * #register} for why); the aggregate task still covers those, at check/publish time. The aggregate
 * task never depends on an archive task to build it: it only runs after whichever archive tasks are
 * already in the graph ({@code mustRunAfter}) and then checks the output file of every currently
 * registered {@link AbstractArchiveTask} that exists on disk, built in this build or an earlier
 * one; a {@code Zip} the build script makes depend on {@code build} is therefore never a cycle.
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
    // Read by every archive's own self-check below: only this project's own classes (the main
    // compiler output and glassboxClasses output), never the per-suite @GlassBoxFor library
    // directories. A suite that depends on this project's own jar (a same-project integration
    // suite with implementation(project()), a pattern this plugin itself must support) makes its
    // glassboxLibraries<Suite> task depend, transitively, on that very jar; ordering the jar's
    // self-check after that library task, so it could safely read the library task's output,
    // would then be a cycle (jar -> after -> glassboxLibraries<Suite> -> depends on -> jar). The
    // aggregate verifyGlassBoxNoLeak, a separate graph node that runs after every archive task in
    // the graph instead of ordering itself before one, is unaffected and still checks every
    // archive against every library's opened classes too, at check/publish time.
    ConfigurableFileCollection selfCheckOriginals =
        project.files(main.getOutput().getClassesDirs());
    ConfigurableFileCollection selfCheckOpened = project.files(opened);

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
                  // A plain File per archive, never the task's own archiveFile Provider: that
                  // would make verifyGlassBoxNoLeak depend on every archive task, forcing it to
                  // build (and, for one that depends on build in turn, cycle through check). Only
                  // ordered after whichever archive tasks are already in the graph, below.
                  task.getArtifacts()
                      .from(project.files((Callable<List<File>>) () -> archiveFiles(project)));
                  // Ordering only, never a dependency, and only for archive tasks that end up in
                  // the graph for some other reason: if a published Zip or an archive check also
                  // depends on is already being built, its self-check must have written the
                  // final bytes before this reads them from disk above.
                  task.mustRunAfter(project.getTasks().withType(AbstractArchiveTask.class));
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
    // Every archive (jar, war, zip, tar, bootJar, shadowJar, a custom one, ...) checks exactly the
    // file it wrote, right after writing it, regardless of whether verifyGlassBoxNoLeak itself
    // ever runs: producing an archive must not be possible without checking it, but checking one
    // archive must not need any other archive of the project to be built first.
    project
        .getTasks()
        .withType(AbstractArchiveTask.class)
        .configureEach(task -> {
          // A real dependency, unlike opened below: the self-check always reads policy.json, so
          // writing it is not optional the way the opened classes are. Nothing a plain project
          // archive depends on ever depends on an archive in turn, so this adds no cycle; the
          // policy task itself is cheap (it only serializes the extension's configuration).
          task.dependsOn(policyFile);
          // failOnLeak and the policy content decide the self-check's verdict, not just whether
          // an archive needs to exist; without declaring them as inputs, an archive with a leak
          // built once with failOnLeak = false would stay UP_TO_DATE after turning it back on,
          // since nothing about the archive's own content changed, and never get checked again
          // under the stricter setting a later build (or a shared cache entry from one) relies on.
          task.getInputs().property("glassboxFailOnLeak", extension.getFailOnLeak());
          task.getInputs()
              .file(policyFile)
              .withPropertyName("glassboxPolicyFile")
              .withPathSensitivity(PathSensitivity.NONE);
          // Ordering only, never a dependency: glassboxClasses is not forced to run just because
          // an archive does, but if it is already scheduled (for the configured suites' own
          // compilation), the self-check must not run before it has written the opened classes it
          // is about to read.
          task.mustRunAfter(opened);
          task.doLast(
              new ArchiveSelfCheck(
                  selfCheckOriginals,
                  selfCheckOpened,
                  policyFile,
                  extension.getFailOnLeak(),
                  mainJar));
        });
    // Publishing tasks: by category (Gradle's own convention for every publish plugin, not only
    // its own PublishToMaven*/PublishToIvy* types) rather than by the task's own name, which a
    // third-party plugin need not start with "publish" (for example artifactoryPublish). The
    // group a task's own registration block sets is only final once the project is fully
    // evaluated; dependsOn(Provider) defers reading it to when the task graph resolves this
    // task's dependencies, which is after that, without realizing the task any earlier than its
    // own use already would and without missing one registered later (another afterEvaluate, a
    // plugin applied after GlassBox).
    project
        .getTasks()
        .configureEach(
            task -> task.dependsOn(project.provider(() -> publishingDependency(task, verify))));
    requireVerifyForPublishing(project, extension, verify);
  }

  /**
   * The output file of every {@link AbstractArchiveTask} currently registered in the project,
   * whether or not it exists yet: {@link GlassBoxVerifyNoLeakTask#verify()} filters those down to
   * the ones that exist on disk when it runs, built in this build or left over, still useful to
   * check, from an earlier one. This only resolves the configured location (destination directory,
   * base name, version, classifier); it never touches the filesystem, unlike {@code isFile()},
   * which the configuration cache would then treat as a configuration-time read of that file and
   * rebuild its cache entry the moment this same build writes it. Realizing every one of them here,
   * the same as the old, buggy {@code dependsOn} version of this method did, is deliberate: an
   * archive task registered but not otherwise needed in this build is still "currently configured"
   * and must not be mistaken for stale output of a task the build script no longer registers at
   * all. Only called from inside a {@link Callable}, resolved when the task graph is built or
   * {@code verifyGlassBoxNoLeak} runs, which is late enough to see every archive task, even one
   * registered in a later {@code afterEvaluate}.
   *
   * @param project the project
   * @return the archive files, whether or not they exist
   */
  private static List<File> archiveFiles(Project project) {
    List<File> files = new ArrayList<>();
    for (AbstractArchiveTask archive : project.getTasks().withType(AbstractArchiveTask.class)) {
      files.add(archive.getArchiveFile().get().getAsFile());
    }
    return files;
  }

  private static boolean isPublishing(Task task) {
    return task.getName().startsWith("publish") || "publishing".equalsIgnoreCase(task.getGroup());
  }

  private static Object publishingDependency(
      Task task, TaskProvider<GlassBoxVerifyNoLeakTask> verify) {
    return isPublishing(task) ? verify : List.of();
  }

  /**
   * Fails the build if something is published while {@code verifyGlassBoxNoLeak} was excluded
   * ({@code -x}) or disabled ({@code enabled = false}): {@code dependsOn} above only runs the task
   * when it stays part of the graph, and publishing is the one place still relying on it alone, for
   * the checks no archive's own self-check performs (GB0212 on the main runtime classpath, and over
   * every archive at once). Archives themselves need no such guard any more: {@link
   * ArchiveSelfCheck} runs whenever an archive task does, whether or not {@code
   * verifyGlassBoxNoLeak} is part of the graph.
   *
   * <p>An {@code onlyIf} on the task is not checked here: its predicate can read state that is only
   * correct once the tasks it depends on have run, so evaluating it this early, before any task of
   * the graph has executed, can answer either way wrongly; catching it would need to run after
   * every execution instead, which this {@code whenReady} listener, registered once while the graph
   * is built, cannot do. A build with such an {@code onlyIf} that skips the check is not caught.
   *
   * <p>This listener does not run again when the configuration cache reuses a cached graph (a
   * {@code whenReady} action is part of configuration, which a cache hit skips entirely), so the
   * {@code GB0602} warning for {@code failOnLeak = false} is only logged on the build that stores
   * the cache entry, not on one that reuses it.
   */
  private static void requireVerifyForPublishing(
      Project project, GlassBoxExtension extension, TaskProvider<GlassBoxVerifyNoLeakTask> verify) {
    project
        .getGradle()
        .getTaskGraph()
        .whenReady((TaskExecutionGraph graph) -> {
          boolean publishScheduled =
              graph.getAllTasks().stream()
                  .anyMatch(task -> task.getProject().equals(project) && isPublishing(task));
          if (!publishScheduled) {
            return;
          }
          GlassBoxVerifyNoLeakTask verifyTask = verify.get();
          boolean verifyWillRun = graph.hasTask(verifyTask) && verifyTask.getEnabled();
          if (verifyWillRun) {
            return;
          }
          String message =
              "GlassBox: verifyGlassBoxNoLeak was excluded or disabled, but this build publishes"
                  + " an archive; remove -x verifyGlassBoxNoLeak or enabled = false, or accept the"
                  + " risk with glassbox { failOnLeak = false }, which warns on every build instead"
                  + " ("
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

  /**
   * The last action of every archive task: checks exactly the file that task just wrote, with
   * {@link LeakVerifier}, the same way {@link GlassBoxVerifyNoLeakTask} checks every archive at
   * once. A class, so the configuration cache can store it (it must capture only providers and file
   * collections, never the {@link Project} or the archive task itself).
   */
  private static final class ArchiveSelfCheck implements Action<Task> {

    private final FileCollection originals;
    private final FileCollection opened;
    private final Provider<RegularFile> policyFile;
    private final Provider<Boolean> failOnLeak;
    private final Provider<RegularFile> mainJar;

    ArchiveSelfCheck(
        FileCollection originals,
        FileCollection opened,
        Provider<RegularFile> policyFile,
        Provider<Boolean> failOnLeak,
        Provider<RegularFile> mainJar) {
      this.originals = originals;
      this.opened = opened;
      this.policyFile = policyFile;
      this.failOnLeak = failOnLeak;
      this.mainJar = mainJar;
    }

    @Override
    public void execute(Task task) {
      File archive = ((AbstractArchiveTask) task).getArchiveFile().get().getAsFile();
      if (!archive.isFile()) {
        return;
      }
      try {
        Policy policy = PolicyJson.read(Files.readString(policyFile.get().getAsFile().toPath()));
        Path main = mainJar.isPresent() ? mainJar.get().getAsFile().toPath() : null;
        List<Diagnostic> leaks =
            LeakVerifier.verify(
                paths(originals), paths(opened), List.of(archive.toPath()), main, policy);
        LeakReporting.reportOrFail(task.getLogger(), failOnLeak.get(), leaks);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    private static List<Path> paths(FileCollection files) {
      return files.getFiles().stream().map(File::toPath).toList();
    }
  }
}
