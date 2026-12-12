/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import javax.inject.Inject;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.configuration.BuildFeatures;
import org.gradle.api.execution.TaskExecutionGraph;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.provider.Provider;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.bundling.Jar;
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
 * #register} for why); the aggregate task still covers those, at check/publish time, for every
 * archive except the ones described next. The aggregate task depends on no archive task but the
 * main {@code jar} (its {@code mainArtifact} input), and builds no other one: it only runs after
 * whichever archive tasks are already in the graph ({@code mustRunAfter}) and then checks the
 * output file of every one of them that exists on disk, built in this build or an earlier one; a
 * {@code Zip} the build script makes depend on {@code build} is therefore never a cycle through
 * that ordering alone. An archive whose own {@code dependsOn} closure already reaches {@code
 * verifyGlassBoxNoLeak} itself (exactly such a {@code Zip}: it depends on {@code build}, which
 * depends on {@code check}, which depends on {@code verifyGlassBoxNoLeak}) would still be a genuine
 * cycle if ordered after it too, so it is excluded from both the ordering and the aggregate task's
 * inputs instead ({@code archivesNotDependingOnVerify}); it is checked only by its own {@link
 * ArchiveSelfCheck}, never by the aggregate task, in that build or any later one, for as long as
 * the build script keeps that dependency. Its self-check still proves no opened class of this
 * project reached it; only the aggregate task's wider checks (a {@code @GlassBoxFor} library's
 * opened classes, GB0212 on the main runtime classpath) are not available for it. This exclusion is
 * never an input of {@code verifyGlassBoxNoLeak} in the formal, {@code @InputFiles} sense: Gradle's
 * validation of a task's implicit dependencies accepts only {@code dependsOn} and {@code
 * mustRunAfter} for a task ordered after one of its own inputs' producers, and {@code mustRunAfter}
 * is exactly what would make this a cycle; there is no third option that declares the file as an
 * input without also requiring one of those two orderings.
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
    // The main artifact is the enabled jar task's output. A Jar task that replaces a disabled jar
    // at the same path (Shadow) is a regular archive, so only the access it grants is checked.
    Provider<RegularFile> mainArtifact =
        project
            .getTasks()
            .named(JavaPlugin.JAR_TASK_NAME, Jar.class)
            .flatMap(jar -> jar.getEnabled() ? mainJar : project.getObjects().fileProperty());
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

    // One service per class loader of the plugin: registerIfAbsent returns an existing registration
    // of the same name without checking its type, and sibling projects that load the plugin in
    // different class loaders (another plugin applied in one of them) would be handed a service
    // of a class that is not their own. Recording and reading in one project share the loader.
    String serviceName =
        "glassboxArchivesBuilt-"
            + Integer.toHexString(
                System.identityHashCode(ArchivesBuiltInThisBuild.class.getClassLoader()));
    Provider<ArchivesBuiltInThisBuild> builtArchives =
        project
            .getGradle()
            .getSharedServices()
            .registerIfAbsent(serviceName, ArchivesBuiltInThisBuild.class, spec -> {});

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
                  // Task outputs one by one, resolved lazily: this task may be realized (tasks.all
                  // {}) before the glassbox block sets the suites. A provider of providers does not
                  // survive the configuration cache of Gradle 8, a files(Callable) does.
                  task.getLibraryClasses()
                      .from(
                          project.files(
                              (Callable<List<Provider<Directory>>>)
                                  () ->
                                      extension.getSuites().get().stream()
                                          .filter(suite -> sourceSets.findByName(suite) != null)
                                          .map(suite ->
                                              LibrariesWiring.librariesTask(project, suite)
                                                  .flatMap(
                                                      GlassBoxLibrariesTask::getOutputDirectory))
                                          .toList()));
                  // A plain File per archive, never the task's own archiveFile Provider: that
                  // would make verifyGlassBoxNoLeak depend on every archive task, forcing it to
                  // build (and, for one that depends on build in turn, cycle through check). Only
                  // ordered after whichever archive tasks are already in the graph, below; an
                  // archive that depends on verifyGlassBoxNoLeak itself (see
                  // archivesNotDependingOnVerify) is excluded here too, for the same reason it is
                  // excluded from that ordering.
                  task.getArtifacts()
                      .from(
                          project.files((Callable<List<File>>) () -> archiveFiles(project, task)));
                  // Ordering only, never a dependency, and only for archive tasks that end up in
                  // the graph for some other reason: if a published Zip or an archive check also
                  // depends on is already being built, its self-check must have written the
                  // final bytes before this reads them from disk above. An archive whose own
                  // dependsOn closure already reaches verifyGlassBoxNoLeak (for example a Zip the
                  // build script makes depend on build, which depends on check, which depends on
                  // verifyGlassBoxNoLeak) is left out: ordering verifyGlassBoxNoLeak after it too
                  // would be a genuine cycle, not just an unnecessary one. Such an archive is
                  // never checked by the aggregate task, only by its own self-check below; see the
                  // class javadoc.
                  task.mustRunAfter(
                      project.provider(() -> archivesNotDependingOnVerify(project, task)));
                  task.getMainRuntimeClasspath()
                      .from(project.files((Callable<FileCollection>) main::getRuntimeClasspath));
                  task.getMainArtifact().set(mainArtifact);
                  task.getBuiltArchives().set(builtArchives);
                  task.usesService(builtArchives);
                  task.getPolicyFile().set(policyFile);
                  task.getFailOnLeak().set(extension.getFailOnLeak());
                  task.getAllowGlassBoxInMain().set(extension.getAllowGlassBoxInMain());
                  task.getReportFile().set(buildDir.map(dir -> dir.file("reports/leaks.json")));
                  // Disabling the check (failOnLeak = false) or allowing GB0212 in the main code
                  // only logs a warning; without this, the warning would only appear on the first
                  // build, because every later build would find the task UP_TO_DATE. Likewise an
                  // archive an earlier run only checked for exact opened copies, as nothing built
                  // it then, and that is built in this build now: the old verdict does not cover
                  // the full check (widened classes) it gets now.
                  task.getOutputs()
                      .upToDateWhen(t ->
                          extension.getFailOnLeak().get()
                              && !extension.getAllowGlassBoxInMain().get()
                              && !((GlassBoxVerifyNoLeakTask) t).exactCopyOnlyArchiveIsBuiltNow());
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
          // Which archives belong to this build, for verifyGlassBoxNoLeak: recorded by the self-
          // check for an archive that executes, and by the (always satisfied) up-to-date check for
          // one found UP-TO-DATE or FROM-CACHE, which runs no action. Gradle evaluates that check
          // for every enabled task of the graph, before it is skipped or restored.
          task.usesService(builtArchives);
          task.getOutputs().upToDateWhen(new RecordArchive(builtArchives));
          task.doLast(
              new ArchiveSelfCheck(
                  selfCheckOriginals,
                  selfCheckOpened,
                  policyFile,
                  extension.getFailOnLeak(),
                  mainArtifact,
                  builtArchives));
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
   * registered in a later {@code afterEvaluate}. Excludes the archives {@link
   * #archivesNotDependingOnVerify} excludes; see there for why.
   *
   * @param project the project
   * @param verify the aggregate verification task
   * @return the archive files, whether or not they exist
   */
  private static List<File> archiveFiles(Project project, Task verify) {
    List<File> files = new ArrayList<>();
    for (AbstractArchiveTask archive : archivesNotDependingOnVerify(project, verify)) {
      files.add(archive.getArchiveFile().get().getAsFile());
    }
    return files;
  }

  /**
   * Every {@link AbstractArchiveTask} currently registered in the project whose own {@code
   * dependsOn} closure does not already reach {@code verify}: an archive the build script makes
   * depend, transitively, on {@code build} (which depends on {@code check}, which depends on {@code
   * verifyGlassBoxNoLeak}) must never be ordered after {@code verifyGlassBoxNoLeak} ({@code
   * mustRunAfter}) or taken as one of its inputs, either of which would close a genuine cycle back
   * to the archive itself, rather than the harmless one {@code mustRunAfter} (as opposed to {@code
   * dependsOn}) already avoids for every other archive. Such an archive keeps its own {@link
   * ArchiveSelfCheck} (wired unconditionally below, regardless of this exclusion), which is the
   * only check it ever gets; see the class javadoc for the resulting limit.
   *
   * @param project the project
   * @param verify the aggregate verification task
   * @return the archive tasks safe to order {@code verify} after
   */
  private static List<AbstractArchiveTask> archivesNotDependingOnVerify(
      Project project, Task verify) {
    // Copied out of the live withType(...) view before walking any dependsOn closure below: that
    // walk realizes other tasks as a side effect (an archive's own dependsOn closure reaches
    // ordinary, not-yet-realized tasks such as build or jar), and realizing a task while still
    // iterating the live, lazy view that found it is exactly the kind of structural change to the
    // same collection that throws a ConcurrentModificationException.
    List<AbstractArchiveTask> all =
        new ArrayList<>(project.getTasks().withType(AbstractArchiveTask.class));
    // Shared across every archive below, not just within one archive's own walk: archives
    // commonly share a long stretch of the same dependency chain (build, check, classes, ...), so
    // caching each task's answer once, instead of re-walking it fresh per archive, keeps this
    // cheap however many archives the project has.
    Map<Task, Boolean> reachesVerify = new HashMap<>();
    // Isolated Projects does not let a project read the task dependencies of a task, so the walk
    // below is off and every archive is ordered after: one that depends on build closes a cycle,
    // which Gradle reports (docs/release-safety.md).
    if (isolatedProjects(project)) {
      return all;
    }
    List<AbstractArchiveTask> archives = new ArrayList<>();
    for (AbstractArchiveTask archive : all) {
      if (!dependsOnTransitively(archive, verify, reachesVerify)) {
        archives.add(archive);
      }
    }
    return archives;
  }

  /**
   * Whether {@code task}'s own {@code dependsOn} closure reaches {@code target}, walking {@link
   * org.gradle.api.tasks.TaskDependency#getDependencies(Task)} transitively. Deliberately ignores
   * {@code mustRunAfter} and {@code shouldRunAfter}, which {@link Task#getTaskDependencies()} never
   * includes: those are ordering only, never a reason a task could not run without another one
   * having run first, so they are not a cycle risk the way {@code dependsOn} is.
   *
   * <p>The walk stops at the project boundary: a dependency that is a task of another project or of
   * an included build is not followed, and counts as not reaching {@code target}. Following it
   * would resolve that project's task dependencies without holding its lock. The limit: a task of
   * another project that itself depends on this project's {@code build} could close a cycle through
   * {@code verifyGlassBoxNoLeak} that is not seen here; Gradle then reports the cycle, and names
   * it.
   *
   * @param task the task whose dependencies are walked
   * @param target the task being searched for, the same one for every task in {@code
   *     reachesVerify}; the walk never leaves its project
   * @param reachesVerify each task's already-computed answer, reused across archives that share
   *     part of the same dependency graph (correct for a diamond: {@code task} is committed here
   *     only once every one of its own dependencies has been fully walked); a task provisionally
   *     holds {@code false} while its own dependencies are still being walked, which also keeps a
   *     genuine cycle (defensive only, Gradle itself refuses one in a real task graph) from
   *     recursing forever
   * @return whether {@code target} is {@code task} or reachable from it
   */
  private static boolean dependsOnTransitively(
      Task task, Task target, Map<Task, Boolean> reachesVerify) {
    Boolean cached = reachesVerify.get(task);
    if (cached != null) {
      return cached;
    }
    reachesVerify.put(task, false);
    boolean reaches = false;
    for (Task dependency : task.getTaskDependencies().getDependencies(task)) {
      if (dependency.equals(target)) {
        reaches = true;
        break;
      }
      // Never into another project or an included build: resolving their task dependencies from
      // here, while this file collection or provider is resolved, would happen without holding that
      // project's lock (a failure under --parallel and the configuration cache) or resolve
      // configurations of an included build outside its own lock.
      if (dependency.getProject() == target.getProject()
          && dependsOnTransitively(dependency, target, reachesVerify)) {
        reaches = true;
        break;
      }
    }
    reachesVerify.put(task, reaches);
    return reaches;
  }

  /** The Gradle services this wiring asks for, injected by Gradle itself. */
  public abstract static class Services {
    /**
     * @return which incubating build features, such as Isolated Projects, are in use
     */
    @Inject
    public abstract BuildFeatures getBuildFeatures();
  }

  /**
   * Whether the build runs with Isolated Projects, under which a project may neither read the task
   * dependencies of a task nor the tasks of the task graph that other projects created.
   */
  private static boolean isolatedProjects(Project project) {
    return project
        .getObjects()
        .newInstance(Services.class)
        .getBuildFeatures()
        .getIsolatedProjects()
        .getActive()
        .getOrElse(false);
  }

  /**
   * Whether a publishing task of this project is part of the graph. Isolated Projects forbids
   * {@code graph.getAllTasks()}, so the project's own tasks are asked whether they are scheduled.
   */
  private static boolean publishScheduled(Project project, TaskExecutionGraph graph) {
    if (isolatedProjects(project)) {
      return project.getTasks().stream()
          .anyMatch(task -> isPublishing(task) && graph.hasTask(task));
    }
    return graph.getAllTasks().stream()
        .anyMatch(task -> task.getProject().equals(project) && isPublishing(task));
  }

  private static boolean isPublishing(Task task) {
    // The publishing group also holds generatePomFileFor*Publication and
    // generateMetadataFileFor*, which write a descriptor and publish nothing.
    return task.getName().startsWith("publish")
        || ("publishing".equalsIgnoreCase(task.getGroup())
            && !task.getName().startsWith("generate"));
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
          if (!publishScheduled(project, graph)) {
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
   * Records an archive task as part of the current build, from the up-to-date check Gradle makes
   * for every task of the graph; never vetoes it. A class, for the same reason as {@link
   * ArchiveSelfCheck}.
   */
  private static final class RecordArchive implements Spec<Task> {

    private final Provider<ArchivesBuiltInThisBuild> builtArchives;

    RecordArchive(Provider<ArchivesBuiltInThisBuild> builtArchives) {
      this.builtArchives = builtArchives;
    }

    @Override
    public boolean isSatisfiedBy(Task task) {
      builtArchives.get().record(((AbstractArchiveTask) task).getArchiveFile().get().getAsFile());
      return true;
    }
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
    private final Provider<ArchivesBuiltInThisBuild> builtArchives;

    ArchiveSelfCheck(
        FileCollection originals,
        FileCollection opened,
        Provider<RegularFile> policyFile,
        Provider<Boolean> failOnLeak,
        Provider<RegularFile> mainJar,
        Provider<ArchivesBuiltInThisBuild> builtArchives) {
      this.originals = originals;
      this.opened = opened;
      this.policyFile = policyFile;
      this.failOnLeak = failOnLeak;
      this.mainJar = mainJar;
      this.builtArchives = builtArchives;
    }

    @Override
    public void execute(Task task) {
      File archive = ((AbstractArchiveTask) task).getArchiveFile().get().getAsFile();
      builtArchives.get().record(archive);
      if (!archive.isFile()) {
        return;
      }
      try {
        Policy policy =
            PolicyJson.read(
                Files.readString(policyFile.get().getAsFile().toPath()),
                warning -> task.getLogger().warn("{}", warning));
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
