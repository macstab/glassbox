/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.gradle.api.publish.ivy.tasks.PublishToIvyRepository;
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

import com.macstab.glassbox.core.LeakVerifier;
import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;

/**
 * Registers {@code verifyGlassBoxNoLeak}, the {@code check}/publishing-time check over every
 * archive, and gives every {@link AbstractArchiveTask} its own check of exactly the file it wrote
 * ({@link ArchiveSelfCheck}), so no archive is produced unchecked.
 *
 * <p>The aggregate task depends on no archive task but the main {@code jar}; it is only ordered
 * after the archive tasks that are in the graph anyway ({@code mustRunAfter}), and it leaves out an
 * archive whose own dependencies already reach it (a {@code Zip} depending on {@code build}), which
 * only its self-check covers. The self-check compares against this project's own classes only,
 * never the per-suite library directories, to avoid a cycle with a same-project suite that depends
 * on the jar. The reasons, limits and the {@code UP_TO_DATE}/{@code FROM_CACHE} rules are in
 * docs/release-safety.md.
 */
public final class VerificationWiring {

  private VerificationWiring() {}

  /** Registers the verification and the self-check of every archive. */
  public static void register(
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
    // The self-check reads this project's own classes only: not the per-suite library directories,
    // whose task may depend on the very jar being checked (a cycle).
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
    // One per project, in the same class loader rule: it remembers whether this project already
    // announced its switched-off checks in this build.
    Provider<DisabledCheckWarnings> warnings =
        project
            .getGradle()
            .getSharedServices()
            .registerIfAbsent(
                "glassboxDisabledChecks-"
                    + Integer.toHexString(
                        System.identityHashCode(DisabledCheckWarnings.class.getClassLoader()))
                    + "-"
                    + project.getBuildTreePath(),
                DisabledCheckWarnings.class,
                spec -> {
                  spec.getParameters().getFailOnLeak().set(extension.getFailOnLeak());
                  spec.getParameters()
                      .getAllowGlassBoxInMain()
                      .set(extension.getAllowGlassBoxInMain());
                });

    TaskProvider<VerifyNoLeakTask> verify =
        project
            .getTasks()
            .register(
                GlassBoxGradlePlugin.VERIFY_TASK,
                VerifyNoLeakTask.class,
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
                                      ConfiguredSuites.validated(
                                              extension.getSuites().get(), sourceSets)
                                          .stream()
                                          .map(suite ->
                                              LibrariesWiring.librariesTask(project, suite)
                                                  .flatMap(
                                                      GlassBoxLibrariesTask::getOutputDirectory))
                                          .toList()));
                  // A plain File per archive, never its archiveFile provider: that would make this
                  // task depend on (and build) every archive.
                  task.getArtifacts()
                      .from(
                          project.files((Callable<List<File>>) () -> archiveFiles(project, task)));
                  // Ordering only, for the archives already in the graph; see
                  // archivesNotDependingOnVerify.
                  task.mustRunAfter(
                      project.provider(() -> archivesNotDependingOnVerify(project, task)));
                  task.getMainRuntimeClasspath()
                      .from(project.files((Callable<FileCollection>) main::getRuntimeClasspath));
                  task.getMainArtifact().set(mainArtifact);
                  task.getBuiltArchives().set(builtArchives);
                  task.usesService(builtArchives);
                  task.getDisabledCheckWarnings().set(warnings);
                  task.usesService(warnings);
                  task.getPolicyFile().set(policyFile);
                  task.getFailOnLeak().set(extension.getFailOnLeak());
                  task.getAllowGlassBoxInMain().set(extension.getAllowGlassBoxInMain());
                  task.getReportFile().set(buildDir.map(dir -> dir.file("reports/leaks.json")));
                  // Warnings (failOnLeak = false, GB0212 allowed, an archive not checked, another
                  // version of a library class) must show
                  // on every build, and an archive an earlier run could only check for exact copies
                  // needs the full check now.
                  task.getOutputs()
                      .upToDateWhen(t ->
                          extension.getFailOnLeak().get()
                              && !extension.getAllowGlassBoxInMain().get()
                              && !((VerifyNoLeakTask) t).exactCopyOnlyArchiveIsBuiltNow()
                              && !((VerifyNoLeakTask) t).lastRunWarned());
                });
    project
        .getTasks()
        .named(LifecycleBasePlugin.CHECK_TASK_NAME)
        .configure(task -> task.dependsOn(verify));
    // Every archive checks exactly the file it wrote, whether or not verifyGlassBoxNoLeak runs.
    project
        .getTasks()
        .withType(AbstractArchiveTask.class)
        .configureEach(task -> {
          // A real dependency: the self-check always reads policy.json.
          task.dependsOn(policyFile);
          // The verdict depends on failOnLeak and the policy: an archive built under failOnLeak =
          // false must be checked again when it is turned back on.
          task.getInputs().property("glassboxFailOnLeak", extension.getFailOnLeak());
          task.getInputs()
              .file(policyFile)
              .withPropertyName("glassboxPolicyFile")
              .withPathSensitivity(PathSensitivity.NONE);
          // Ordering only: if glassboxClasses is in the graph, it ran before the self-check reads
          // it. Not for an archive glassboxClasses itself needs; see openedUnlessItNeeds.
          task.mustRunAfter(project.provider(() -> openedUnlessItNeeds(project, task, opened)));
          // Which archives belong to this build: recorded by the self-check when the task runs, and
          // by the up-to-date check (always satisfied) when it is UP_TO_DATE or FROM_CACHE.
          task.usesService(builtArchives);
          // Every build that builds an archive announces the switched-off checks: from the
          // up-to-date check when the task is UP_TO_DATE or FROM_CACHE, else from the self-check.
          task.usesService(warnings);
          task.getOutputs()
              .upToDateWhen(
                  new RecordArchive(
                      builtArchives,
                      warnings,
                      buildDir,
                      policyFile,
                      selfCheckOriginals,
                      selfCheckOpened));
          task.doLast(
              new ArchiveSelfCheck(
                  selfCheckOriginals,
                  selfCheckOpened,
                  buildDir,
                  policyFile,
                  extension.getFailOnLeak(),
                  mainArtifact,
                  builtArchives,
                  warnings));
        });
    // Publishing tasks by group, not by name (artifactoryPublish): the group is only final once the
    // project is evaluated, so the dependency is a provider resolved when the graph is built.
    project
        .getTasks()
        .configureEach(
            task -> task.dependsOn(project.provider(() -> publishingDependency(task, verify))));
    requireVerifyForPublishing(project, extension, verify);
  }

  /**
   * The output file of every {@link AbstractArchiveTask} currently registered in the project,
   * whether or not it exists yet: {@link VerifyNoLeakTask#verify()} filters those down to the ones
   * that exist on disk when it runs, built in this build or left over, still useful to check, from
   * an earlier one. This only resolves the configured location (destination directory, base name,
   * version, classifier); it never touches the filesystem, unlike {@code isFile()}, which the
   * configuration cache would then treat as a configuration-time read of that file and rebuild its
   * cache entry the moment this same build writes it. Realizing every one of them here is
   * deliberate: an archive task registered but not otherwise needed in this build is still
   * "currently configured" and must not be mistaken for stale output of a task the build script no
   * longer registers at all. Only called from inside a {@link Callable}, resolved when the task
   * graph is built or {@code verifyGlassBoxNoLeak} runs, which is late enough to see every archive
   * task, even one registered in a later {@code afterEvaluate}. Excludes the archives {@link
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
   * What an archive task is ordered after: {@code glassboxClasses} (through its output {@code
   * opened}), unless {@code glassboxClasses} itself depends on that archive, for example when the
   * main code compiles against a jar of the same project ({@code implementation(files(stubsJar))});
   * ordering that archive after {@code glassboxClasses} would close a cycle. Its self-check then
   * may read an opened directory of an earlier build, which still finds every exact or marked copy.
   * Under Isolated Projects the task dependencies cannot be read, so every archive is ordered
   * after, and Gradle reports such a cycle (docs/release-safety.md).
   *
   * @param project the project
   * @param archive the archive task being ordered
   * @param opened the output directory of {@code glassboxClasses}
   * @return {@code opened}, or nothing if {@code glassboxClasses} depends on {@code archive}
   */
  private static Object openedUnlessItNeeds(
      Project project, Task archive, Provider<Directory> opened) {
    if (isolatedProjects(project)) {
      return opened;
    }
    Task classes = project.getTasks().getByName(GlassBoxGradlePlugin.CLASSES_TASK);
    return dependsOnTransitively(classes, archive, new HashMap<>()) ? List.of() : opened;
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
      // By path, so only tasks that are in the graph (hence realized) are looked at.
      return project.getTasks().getNames().stream()
          .filter(name -> graph.hasTask(project.absoluteProjectPath(name)))
          .anyMatch(name -> isPublishing(project.getTasks().getByName(name)));
    }
    return graph.getAllTasks().stream()
        .anyMatch(task -> task.getProject().equals(project) && isPublishing(task));
  }

  /**
   * Publishers that do not use the publishing group: the Gradle Plugin Portal plugin ({@code
   * publishPlugins}) and the Artifactory plugin, by their exact names.
   */
  private static final Set<String> KNOWN_PUBLISHERS =
      Set.of("publishPlugins", "artifactoryPublish");

  static boolean isPublishing(Task task) {
    // By what a task is, not by its name: a task such as publishDocs publishes no archive. The
    // publishing group also holds generatePomFileFor*Publication and generateMetadataFileFor*,
    // which write a descriptor and publish nothing; other publishers only identify themselves by
    // that group, or, if they set none, by the exact name of a publisher known to leave it out.
    return task instanceof AbstractPublishToMaven
        || task instanceof PublishToIvyRepository
        || ("publishing".equalsIgnoreCase(task.getGroup())
            && !task.getName().startsWith("generate"))
        || KNOWN_PUBLISHERS.contains(task.getName());
  }

  private static Object publishingDependency(Task task, TaskProvider<VerifyNoLeakTask> verify) {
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
   * <p>With {@code failOnLeak = false} it does nothing: the archive tasks of the publication
   * announce {@code GB0602} when they run ({@link DisabledCheckWarnings}). Not logged here, at
   * configuration time: the configuration cache skips this listener when it reuses an entry, and
   * the build that stores one runs its tasks with new service instances, so it would warn twice.
   */
  private static void requireVerifyForPublishing(
      Project project, GlassBoxExtension extension, TaskProvider<VerifyNoLeakTask> verify) {
    project
        .getGradle()
        .getTaskGraph()
        .whenReady((TaskExecutionGraph graph) -> {
          if (!publishScheduled(project, graph)) {
            return;
          }
          VerifyNoLeakTask verifyTask = verify.get();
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
        });
  }

  /**
   * Records an archive task as part of the current build, from the up-to-date check Gradle makes
   * for every task of the graph; never vetoes it. A class, for the same reason as {@link
   * ArchiveSelfCheck}.
   */
  private static final class RecordArchive implements Spec<Task> {

    private final Provider<ArchivesBuiltInThisBuild> builtArchives;
    private final Provider<DisabledCheckWarnings> warnings;
    private final Provider<Directory> glassboxDirectory;
    private final Provider<RegularFile> policyFile;
    private final FileCollection originals;
    private final FileCollection opened;

    RecordArchive(
        Provider<ArchivesBuiltInThisBuild> builtArchives,
        Provider<DisabledCheckWarnings> warnings,
        Provider<Directory> glassboxDirectory,
        Provider<RegularFile> policyFile,
        FileCollection originals,
        FileCollection opened) {
      this.builtArchives = builtArchives;
      this.warnings = warnings;
      this.glassboxDirectory = glassboxDirectory;
      this.policyFile = policyFile;
      this.originals = originals;
      this.opened = opened;
    }

    @Override
    public boolean isSatisfiedBy(Task task) {
      warnings.get().announce(task.getLogger());
      builtArchives
          .get()
          .record(
              ((AbstractArchiveTask) task).getArchiveFile().get().getAsFile(),
              () -> packsGlassBoxFiles(task, glassboxDirectory, policyFile, originals, opened));
      return true;
    }
  }

  /**
   * Whether something GlassBox wrote may have gone into an archive task's output: any input but the
   * policy, which every archive task has, under GlassBox's directory, or a copy of an opened class.
   * Only the inputs decide, so it does not matter whether the task ran.
   */
  private static boolean packsGlassBoxFiles(
      Task task,
      Provider<Directory> glassboxDirectory,
      Provider<RegularFile> policyFile,
      FileCollection originals,
      FileCollection opened) {
    return ArchiveInputs.packsGlassBoxFiles(
        task.getInputs().getFiles().getFiles(),
        glassboxDirectory.get().getAsFile().toPath(),
        policyFile.get().getAsFile().toPath(),
        FileSupport.paths(originals),
        FileSupport.paths(opened));
  }

  /**
   * The last action of every archive task: checks exactly the file that task just wrote, with
   * {@link LeakVerifier}, the same way {@link VerifyNoLeakTask} checks every archive at once. A
   * class, so the configuration cache can store it (it must capture only providers and file
   * collections, never the {@link Project} or the archive task itself).
   */
  static final class ArchiveSelfCheck implements Action<Task> {

    private final FileCollection originals;
    private final FileCollection opened;
    private final Provider<Directory> glassboxDirectory;
    private final Provider<RegularFile> policyFile;
    private final Provider<Boolean> failOnLeak;
    private final Provider<RegularFile> mainJar;
    private final Provider<ArchivesBuiltInThisBuild> builtArchives;
    private final Provider<DisabledCheckWarnings> warnings;

    ArchiveSelfCheck(
        FileCollection originals,
        FileCollection opened,
        Provider<Directory> glassboxDirectory,
        Provider<RegularFile> policyFile,
        Provider<Boolean> failOnLeak,
        Provider<RegularFile> mainJar,
        Provider<ArchivesBuiltInThisBuild> builtArchives,
        Provider<DisabledCheckWarnings> warnings) {
      this.originals = originals;
      this.opened = opened;
      this.glassboxDirectory = glassboxDirectory;
      this.policyFile = policyFile;
      this.failOnLeak = failOnLeak;
      this.mainJar = mainJar;
      this.builtArchives = builtArchives;
      this.warnings = warnings;
    }

    @Override
    public void execute(Task task) {
      warnings.get().announce(task.getLogger());
      File archive = ((AbstractArchiveTask) task).getArchiveFile().get().getAsFile();
      builtArchives.get().record(archive, () -> packsGlassBoxFiles(task));
      if (!archive.isFile()) {
        return;
      }
      Policy policy =
          PolicyJson.read(
              FileSupport.read(policyFile.get().getAsFile().toPath()),
              warning -> task.getLogger().warn("{}", warning));
      Path main = mainJar.isPresent() ? mainJar.get().getAsFile().toPath() : null;
      List<Diagnostic> leaks =
          LeakVerifier.verify(
              FileSupport.paths(originals),
              FileSupport.paths(opened),
              List.of(archive.toPath()),
              main,
              policy);
      // An archive LeakVerifier cannot read (a tar) is only reported as not checked if something
      // GlassBox wrote went into it: of anything else, the jars come from archive tasks that
      // verified them.
      if (LeakReporting.hasNotChecked(leaks, List.of(archive.getName()))
          && !packsGlassBoxFiles(task)) {
        leaks = LeakReporting.withoutNotChecked(leaks, List.of(archive.getName()));
      }
      LeakReporting.reportOrFail(task.getLogger(), failOnLeak.get(), leaks);
    }

    private boolean packsGlassBoxFiles(Task task) {
      return VerificationWiring.packsGlassBoxFiles(
          task, glassboxDirectory, policyFile, originals, opened);
    }
  }
}
