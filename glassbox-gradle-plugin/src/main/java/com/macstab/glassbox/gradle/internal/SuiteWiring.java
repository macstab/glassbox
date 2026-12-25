/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.capabilities.Capability;
import org.gradle.api.execution.TaskExecutionGraph;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.SourceSetOutput;
import org.gradle.api.tasks.compile.AbstractCompile;
import org.gradle.api.tasks.compile.GroovyCompile;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;
import com.macstab.glassbox.javac.GlassBoxPlugin;
import com.macstab.glassbox.rules.Policy;

/**
 * Rewires the compile and test tasks of the configured suites: they see the opened classes instead
 * of the main class directories and the main jar, and the opened library copies instead of the
 * original entries, and the GlassBox javac plugin checks their declarations. If {@code
 * glassboxClasses} is excluded or disabled, those tasks fail with a clear message instead of
 * silently using missing or stale opened classes.
 *
 * <p>{@code extension.getSuites()} and {@code extension.getJavacPlugin()} are read lazily, inside
 * providers evaluated at execution: a compile task may be realized (and the configuration below
 * run) before the {@code glassbox {}} block of the build script, for example by eagerly configuring
 * all {@code JavaCompile} tasks; reading them here directly would freeze the convention value.
 */
public final class SuiteWiring {

  private static final int MINIMUM_COMPILER_JDK = 17;

  private SuiteWiring() {}

  /** Rewires the compile and test tasks of the configured suites. */
  public static void wire(
      Project project,
      GlassBoxExtension extension,
      SourceSetContainer sourceSets,
      Provider<RegularFile> policyFile,
      Provider<Directory> opened,
      Provider<RegularFile> mainAccess,
      Provider<RegularFile> mainJar,
      Provider<Boolean> transformed) {
    FileCollection javacPluginPath = project.files(javacPluginClasspath());
    MainOutput mainOutput = MainOutput.of(project, sourceSets, mainJar);
    // An IDE import reads the classpaths of these tasks into its project model. With the opened
    // copies there, the IDE resolves the tests against the compiled copy (where the members are
    // public) instead of the sources: navigation lands in a .class file. The IDE plugins handle the
    // access themselves, so an import gets the plain classpaths; real builds get the opened ones.
    boolean ideImport =
        project
            .getProviders()
            .systemProperty("idea.sync.active")
            .map(Boolean::parseBoolean)
            .getOrElse(false);

    List<CompileSuite> compiles = new ArrayList<>();
    project
        .getTasks()
        .withType(JavaCompile.class)
        .configureEach(task -> {
          Optional<SourceSet> sourceSet = sourceSetOfCompileTask(sourceSets, task.getName());
          if (sourceSet.isEmpty()) {
            return;
          }
          SourceSet set = sourceSet.get();
          String name = set.getName();
          if (name.equals(SourceSet.MAIN_SOURCE_SET_NAME)) {
            addJavacPlugin(
                project,
                task,
                javacPluginPath,
                policyFile,
                project.files(),
                "main",
                extension.getJavacPlugin(),
                extension);
          } else {
            Provider<Boolean> isSuite = extension.getSuites().map(suites -> suites.contains(name));
            // Explicit, at task-graph time: a jvm-test-suite may realize this compile task before
            // every source set is configured (so glassboxLibraries<Suite> may not exist yet) and
            // before the glassbox {} block sets the configured suites.
            task.dependsOn(isSuite.map(active -> active ? suiteTasks(name) : List.of()));
            // Filled once the task graph is final, for a suite only (see below).
            ConfigurableFileCollection access = project.files();
            addJavacPlugin(
                project,
                task,
                javacPluginPath,
                policyFile,
                access,
                "test",
                extension.getJavacPlugin().zip(isSuite, (enabled, active) -> enabled && active),
                extension);
            compiles.add(new CompileSuite(task, name, access));
          }
        });
    // A Groovy suite compiles against the opened classes too (a @CompileStatic test must see the
    // members), but no javac plugin runs in it: Groovy sources cannot declare @GlassBox elements.
    project
        .getTasks()
        .withType(GroovyCompile.class)
        .configureEach(task -> {
          Optional<SourceSet> sourceSet = sourceSetOfCompileTask(sourceSets, task.getName());
          if (sourceSet.isEmpty()
              || sourceSet.get().getName().equals(SourceSet.MAIN_SOURCE_SET_NAME)) {
            return;
          }
          String name = sourceSet.get().getName();
          task.dependsOn(
              extension
                  .getSuites()
                  .map(suites -> suites.contains(name) ? suiteTasks(name) : List.of()));
          compiles.add(new CompileSuite(task, name, project.files()));
        });
    // Everything that makes a task use the opened classes happens once the task graph is final and
    // only for the tasks in it that belong to a configured suite: the classpaths of every other
    // source set (testFixtures, a custom one) stay untouched and pull no GlassBox task into the
    // graph, and the suite, class directories and classpath of a test task are what the build
    // script finally made of them, whatever order it configured them in. The dependencies are
    // explicit for the same reason: the graph is calculated before this runs.
    project
        .getGradle()
        .getTaskGraph()
        .whenReady(graph -> {
          if (ideImport) {
            return;
          }
          for (CompileSuite compile : compiles) {
            String name = compile.suite();
            if (graph.hasTask(compile.task()) && extension.getSuites().get().contains(name)) {
              requireLibraries(project, graph, compile.task(), name);
              // A compile task keeps what it had: a Groovy task starts from more than the compile
              // classpath (the Java classes of its own suite and their compile task), and a build
              // or another plugin (Kotlin) adds directories straight to a Java task's classpath.
              FileCollection existing = compile.task().getClasspath();
              Callable<FileCollection> original = () -> existing;
              compile
                  .task()
                  .setClasspath(
                      rewire(
                          project, original, opened, mainOutput, sourceSets.getByName(name), name));
              requireTransformed(compile.task(), transformed);
              compile.access().from(mainAccess, LibrariesWiring.accessFile(project, name));
            }
          }
        });
    project
        .getTasks()
        .withType(Test.class)
        .configureEach(task ->
            task.dependsOn(
                project.provider(() ->
                    TestTaskSuites.configuredSuite(task, sourceSets, extension)
                        .map(suite -> suiteTasks(suite.getName()))
                        .orElse(List.of()))));
    TestTaskSuites.whenScheduled(
        project,
        sourceSets,
        extension,
        (task, suite) -> {
          if (ideImport) {
            return;
          }
          requireLibraries(project, project.getGradle().getTaskGraph(), task, suite.getName());
          FileCollection classpath = task.getClasspath();
          task.setClasspath(
              rewire(project, () -> classpath, opened, mainOutput, suite, suite.getName()));
          requireTransformed(task, transformed);
        });
  }

  /**
   * The main output as a classpath sees it: the class directories and the main jar, which the
   * opened classes replace, and what the opened classes lack: the resources and the other output
   * directories. The jar contains those, so they must stay when the jar goes. The resources
   * directory is read lazily: the build script may still move it after the plugin was applied.
   */
  private record MainOutput(
      FileCollection classes, FileCollection jar, FileCollection resourcesAndDirs) {

    static MainOutput of(
        Project project, SourceSetContainer sourceSets, Provider<RegularFile> mainJar) {
      SourceSetOutput output = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME).getOutput();
      return new MainOutput(
          output.getClassesDirs(),
          project.files(mainJar),
          project.files((Callable<File>) output::getResourcesDir, output.getDirs()));
    }
  }

  private record CompileSuite(
      AbstractCompile task, String suite, ConfigurableFileCollection access) {}

  /** The tasks a suite's compile and test tasks need: the opened main classes and libraries. */
  private static List<String> suiteTasks(String suiteName) {
    return List.of(
        GlassBoxGradlePlugin.CLASSES_TASK,
        GlassBoxGradlePlugin.LIBRARIES_TASK + TaskNames.capitalize(suiteName));
  }

  /**
   * {@code glassboxClasses} is excluded from the task graph ({@code -x glassboxClasses}) or
   * disabled: the suite's classpath above still points at its output directory, but that directory
   * is missing or stale. Checked in {@code doFirst}, not {@code taskGraph.whenReady} here, because
   * a task must not read {@code Task.getProject()} at execution time under the configuration cache;
   * {@code transformed} already carries the one value read from the task graph (see {@link
   * MainTransformation#register}), so this closure only reads providers and the task's own name.
   */
  private static void requireTransformed(Task task, Provider<Boolean> transformed) {
    task.doFirst(started -> {
      if (!transformed.get()) {
        throw new GradleException(
            "GlassBox: the opened classes are needed for "
                + task.getName()
                + ", but "
                + GlassBoxGradlePlugin.CLASSES_TASK
                + " did not run in this build: it is disabled, or excluded with '-x "
                + GlassBoxGradlePlugin.CLASSES_TASK
                + "'.");
      }
    });
  }

  /**
   * Refuses a task of a suite whose {@code glassboxLibraries<Suite>} is not part of the build, as
   * {@link #requireTransformed} does for {@code glassboxClasses}: its replacements are what the
   * classpath is made of, and Gradle only reports that they cannot be read yet. Checked while the
   * graph is made ready, as the classpath is read before the task's own actions start.
   */
  private static void requireLibraries(
      Project project, TaskExecutionGraph graph, Task task, String suiteName) {
    GlassBoxLibrariesTask libraries =
        LibrariesWiring.deferredLibrariesTask(project, suiteName).get();
    if (!graph.hasTask(libraries) || !libraries.getEnabled()) {
      throw new GradleException(
          "GlassBox: the opened classes are needed for "
              + task.getName()
              + ", but "
              + libraries.getName()
              + " did not run in this build: it is disabled, or excluded with '-x "
              + libraries.getName()
              + "'.");
    }
  }

  /**
   * Keeps the order of the original classpath: each library entry is replaced by its opened copy in
   * place, and the main class directories and the main jar by the opened classes, at the position
   * of the first of them. A classpath without a main output gets no opened classes: a suite of its
   * own that does not use the main code must not start to. The main jar also carries the main
   * resources, so they take its place next to the opened classes. The source-set classpath is read
   * lazily, because suites from {@code jvm-test-suite} set it after their tasks are created.
   *
   * <p>A copy only replaces its original on this classpath if the original was part of it: the
   * {@code glassboxLibraries<Suite>} task scans the suite's compile and runtime classpaths
   * together, so a {@code testCompileOnly} or {@code testRuntimeOnly} entry must not gain a copy on
   * the other classpath.
   *
   * <p>{@code glassboxLibraries<Suite>} is looked up by {@link
   * LibrariesWiring#deferredLibrariesTask}, not {@link LibrariesWiring#librariesTask}: the
   * configuration cache must fingerprint it only once that task has run, not while the task graph
   * is still being calculated, and its registration may still be pending when this runs (see {@link
   * LibrariesWiring#deferredLibrariesTask}).
   *
   * <p>Only called for a task of a configured suite, once the task graph is final; the pieces below
   * stay lazy, because the replaced list only exists after {@code glassboxLibraries<Suite>} ran.
   */
  private static FileCollection rewire(
      Project project,
      Callable<FileCollection> original,
      Provider<Directory> opened,
      MainOutput mainOutput,
      SourceSet suite,
      String suiteName) {
    Provider<RegularFile> replacements =
        LibrariesWiring.deferredLibrariesTask(project, suiteName)
            .flatMap(GlassBoxLibrariesTask::getReplacementsFile);
    FileCollection originalFiles = project.files(original);
    FileCollection openedPart = project.files(opened);
    // The pieces, not the record, are captured: a lambda of the configuration cache stores its
    // captured values, and these are file collections it knows.
    FileCollection mainClasses = mainOutput.classes();
    FileCollection mainJar = mainOutput.jar();
    FileCollection mainResources = mainOutput.resourcesAndDirs();
    // A provider of the replacements, so the list is only read once glassboxLibraries<Suite> ran.
    FileCollection ownArtifacts = project.files(ownMainArtifacts(project, suite));
    Provider<List<Object>> inOriginalOrder =
        replacements.map(file ->
            inOriginalOrder(
                originalFiles,
                GlassBoxLibrariesTask.readPairs(file.getAsFile()),
                Set.copyOf(mainClasses.getFiles()),
                Set.copyOf(mainJar.getFiles()),
                Set.copyOf(ownArtifacts.getFiles()),
                openedPart,
                mainResources));
    return project.files(inOriginalOrder);
  }

  /**
   * The classpath entries in their original order: a library by its copy, the first main output by
   * {@code openedPart}, and the main jar also by {@code mainResources}, which it carried. Any other
   * artifact of the project itself ({@code own}: a shadow jar, a Spring Boot jar) stays, with the
   * opened classes right before it, unless they are already in front of an earlier entry: it
   * carries the original classes, which the opened ones must shadow.
   */
  static List<Object> inOriginalOrder(
      Iterable<File> original,
      Map<File, File> replaced,
      Set<File> classes,
      Set<File> jar,
      Set<File> own,
      Object openedPart,
      Object mainResources) {
    List<Object> result = new ArrayList<>();
    boolean opening = false;
    for (File entry : original) {
      boolean isJar = jar.contains(entry);
      if (isJar || classes.contains(entry)) {
        if (!opening) {
          result.add(openedPart);
          opening = true;
        }
        if (isJar) {
          result.add(mainResources);
        }
      } else {
        if (!opening && own.contains(entry)) {
          result.add(openedPart);
          opening = true;
        }
        result.add(replaced.getOrDefault(entry, entry));
      }
    }
    return result;
  }

  /**
   * The artifacts of this very project that the suite resolves, whichever way the classpath lists
   * them: identified by component, not by file, so a jar that replaces the {@code jar} task output
   * or a variant of its own is still known. Evaluated when the classpath is, only handing on files.
   */
  private static Provider<Set<File>> ownMainArtifacts(Project project, SourceSet suite) {
    String buildTreePath = project.getBuildTreePath();
    String name = project.getName();
    ConfigurationContainer configurations = project.getConfigurations();
    Provider<Set<ResolvedArtifactResult>> compile =
        ownArtifacts(
            configurations.getByName(suite.getCompileClasspathConfigurationName()), buildTreePath);
    Provider<Set<ResolvedArtifactResult>> runtime =
        ownArtifacts(
            configurations.getByName(suite.getRuntimeClasspathConfigurationName()), buildTreePath);
    return compile.zip(
        runtime,
        (compiled, run) -> {
          Set<ResolvedArtifactResult> all = new LinkedHashSet<>(compiled);
          all.addAll(run);
          return ownMainArtifacts(all, buildTreePath, name);
        });
  }

  /**
   * Only the artifacts of the project itself are resolved: the view filters by component, so no
   * other artifact is downloaded or transformed, and one that cannot be resolved does not matter.
   */
  private static Provider<Set<ResolvedArtifactResult>> ownArtifacts(
      Configuration configuration, String buildTreePath) {
    return configuration
        .getIncoming()
        .artifactView(view -> view.componentFilter(id -> isProject(id, buildTreePath)))
        .getArtifacts()
        .getResolvedArtifacts();
  }

  static boolean isProject(ComponentIdentifier id, String buildTreePath) {
    return id instanceof ProjectComponentIdentifier project
        && project.getBuildTreePath().equals(buildTreePath);
  }

  /**
   * The files of the artifacts that belong to the project with this build tree path and carry its
   * main classes: those of its default capability, not of a capability such as test fixtures.
   */
  static Set<File> ownMainArtifacts(
      Iterable<ResolvedArtifactResult> artifacts, String buildTreePath, String projectName) {
    Set<File> files = new LinkedHashSet<>();
    for (ResolvedArtifactResult artifact : artifacts) {
      if (isProject(artifact.getId().getComponentIdentifier(), buildTreePath)
          && hasDefaultCapability(artifact, projectName)) {
        files.add(artifact.getFile());
      }
    }
    return files;
  }

  private static boolean hasDefaultCapability(ResolvedArtifactResult artifact, String projectName) {
    for (Capability capability : artifact.getVariant().getCapabilities()) {
      if (!capability.getName().equals(projectName)) {
        return false;
      }
    }
    return true;
  }

  private static void addJavacPlugin(
      Project project,
      JavaCompile task,
      FileCollection javacPluginPath,
      Provider<RegularFile> policyFile,
      FileCollection accessFiles,
      String scope,
      Provider<Boolean> enabled,
      GlassBoxExtension extension) {
    FileCollection processorPath = task.getOptions().getAnnotationProcessorPath();
    task.getOptions()
        .setAnnotationProcessorPath(
            processorPath == null ? javacPluginPath : processorPath.plus(javacPluginPath));
    JavacPluginArguments arguments = project.getObjects().newInstance(JavacPluginArguments.class);
    arguments.getPolicyFile().set(policyFile);
    arguments.getAccessFiles().from(accessFiles);
    arguments.getScope().set(scope);
    arguments.getAllowGlassBoxInMain().set(extension.getAllowGlassBoxInMain());
    arguments.getEnabled().set(enabled);
    Provider<String> projectVersion = project.provider(() -> String.valueOf(project.getVersion()));
    arguments
        .getProjectVersion()
        .set(
            extension
                .getRequiredAttributes()
                .zip(
                    projectVersion,
                    (required, version) -> required.contains("until") ? version : ""));
    task.getOptions().getCompilerArgumentProviders().add(arguments);
    task.doFirst(new RequireJavacPlugin(javacPluginPath, enabled));
  }

  /**
   * The path is read when the task is configured, so a later {@code options.annotationProcessorPath
   * = ...} assignment replaces it and drops the plugin; javac then only reports "plug-in not
   * found". A compiler below JDK 17 cannot load the plugin at all (javac fails with an {@code
   * UnsupportedClassVersionError}), so that is reported first. Checked in {@code doFirst}, a class
   * for the configuration cache.
   */
  static final class RequireJavacPlugin implements Action<Task> {

    private final FileCollection required;
    private final Provider<Boolean> enabled;

    RequireJavacPlugin(FileCollection required, Provider<Boolean> enabled) {
      this.required = required;
      this.enabled = enabled;
    }

    @Override
    public void execute(Task task) {
      JavaCompile compile = (JavaCompile) task;
      if (enabled.get()) {
        requireCompilerFromJdk17(compile);
      }
      FileCollection path = compile.getOptions().getAnnotationProcessorPath();
      if (enabled.get() && (path == null || !path.getFiles().containsAll(required.getFiles()))) {
        throw new GradleException(
            "GlassBox: the annotation processor path of "
                + task.getName()
                + " does not contain the GlassBox javac plugin: something replaced"
                + " options.annotationProcessorPath instead of extending it. Declare processors in"
                + " the annotationProcessor configuration, or add to the path with += instead of"
                + " assigning it.");
      }
    }
  }

  private static void requireCompilerFromJdk17(JavaCompile task) {
    int feature = task.getJavaCompiler().get().getMetadata().getLanguageVersion().asInt();
    if (feature < MINIMUM_COMPILER_JDK) {
      throw new GradleException(
          "GlassBox: "
              + task.getName()
              + " compiles with JDK "
              + feature
              + ", but the GlassBox javac plugin needs a compiler from JDK "
              + MINIMUM_COMPILER_JDK
              + " or newer. Use a JDK "
              + MINIMUM_COMPILER_JDK
              + "+ toolchain and set options.release for the target version, or switch the plugin"
              + " off with glassbox { javacPlugin = false }.");
    }
  }

  private static Optional<SourceSet> sourceSetOfCompileTask(
      SourceSetContainer sourceSets, String taskName) {
    return sourceSets.stream()
        .filter(sourceSet ->
            sourceSet.getCompileJavaTaskName().equals(taskName)
                || sourceSet.getCompileTaskName("groovy").equals(taskName))
        .findFirst();
  }

  /**
   * Returns the classpath roots that contain the GlassBox javac plugin and the rule engine: the
   * plugin jar itself when it is shaded, or separate directories in development.
   */
  private static Set<File> javacPluginClasspath() {
    Set<File> roots = new LinkedHashSet<>();
    roots.add(location(GlassBoxPlugin.class));
    roots.add(location(Policy.class));
    return roots;
  }

  static File location(Class<?> type) {
    try {
      return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toFile();
    } catch (URISyntaxException | NullPointerException e) {
      throw new GradleException("GlassBox: cannot locate the classes of " + type.getName(), e);
    }
  }
}
