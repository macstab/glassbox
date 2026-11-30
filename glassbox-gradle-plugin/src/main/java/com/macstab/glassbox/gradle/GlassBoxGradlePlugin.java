/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.jvm.tasks.Jar;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.gradle.testing.jacoco.tasks.JacocoReportBase;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Policy;

/**
 * The {@code com.macstab.glassbox} plugin.
 *
 * <p>Registers:
 *
 * <ul>
 *   <li>{@code glassboxPolicy}: writes the policy for the transformation and the javac plugin,
 *   <li>{@code glassboxClasses}: copies the main classes to {@code build/glassbox/classes/main} and
 *       opens every {@code @GlassBox} element there,
 *   <li>{@code glassboxScan<Suite>} and {@code glassboxLibraries<Suite>}: collect the
 *       {@code @GlassBoxFor} declarations of a test suite and open the declared classes of
 *       dependencies and other projects in copies of their jars and class directories,
 *   <li>{@code verifyGlassBoxNoLeak}: proves that no opened class reached a produced archive; part
 *       of {@code check} and run before every {@code publish*} task.
 * </ul>
 *
 * <p>With the {@code jacoco} plugin, {@code jacoco<Suite>Report} and {@code
 * jacoco<Suite>CoverageVerification} of the configured suites read the opened classes, because the
 * coverage data was recorded against them.
 *
 * <p>Only the compile and test tasks of the configured suites are rewired: they see the opened
 * classes instead of the main class directories and the main jar, and the opened library copies
 * instead of the original entries. The main resources stay on the classpath. {@code jar},
 * publications and every other consumer of the main source set are never touched.
 */
public final class GlassBoxGradlePlugin implements Plugin<Project> {

  /** The extension name. */
  public static final String EXTENSION = "glassbox";

  /** Name of the transformation task. */
  public static final String CLASSES_TASK = "glassboxClasses";

  /** Name of the policy task. */
  public static final String POLICY_TASK = "glassboxPolicy";

  /** Prefix of the tasks that collect the {@code @GlassBoxFor} declarations of a suite. */
  public static final String SCAN_TASK = "glassboxScan";

  /** Prefix of the tasks that open the classes declared with {@code @GlassBoxFor}. */
  public static final String LIBRARIES_TASK = "glassboxLibraries";

  /** Name of the leak verification task. */
  public static final String VERIFY_TASK = "verifyGlassBoxNoLeak";

  /** Creates the plugin; Gradle instantiates it. */
  public GlassBoxGradlePlugin() {}

  /** Gradle property that allows GlassBox's test API and engine in the main code (GB0212). */
  static final String ALLOW_IN_MAIN_PROPERTY = "glassbox.allowGlassBoxInMain";

  /** Environment variable with the same effect as {@link #ALLOW_IN_MAIN_PROPERTY}. */
  static final String ALLOW_IN_MAIN_VARIABLE = "GLASSBOX_ALLOW_GLASSBOX_IN_MAIN";

  @Override
  public void apply(Project project) {
    GlassBoxExtension extension =
        project.getExtensions().create(EXTENSION, GlassBoxExtension.class);
    extension.getSuites().convention(java.util.List.of(SourceSet.TEST_SOURCE_SET_NAME));
    extension.getSuites().finalizeValueOnRead();
    extension.getFailOnLeak().convention(true);
    extension
        .getAllowGlassBoxInMain()
        .convention(
            project
                .getProviders()
                .gradleProperty(ALLOW_IN_MAIN_PROPERTY)
                .orElse(project.getProviders().environmentVariable(ALLOW_IN_MAIN_VARIABLE))
                .map(value -> Boolean.parseBoolean(value.trim()))
                .orElse(false));
    extension.getJavacPlugin().convention(true);
    extension.getAllowAccept().convention(true);
    extension.getCloseExpired().convention(false);
    extension.getFrameworkPackages().convention(Policy.DEFAULT_FRAMEWORK_PACKAGES);
    project.getPluginManager().withPlugin("java", plugin -> configure(project, extension));
  }

  private static void configure(Project project, GlassBoxExtension extension) {
    SourceSetContainer sourceSets =
        project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
    SourceSet main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
    Provider<Directory> buildDir = project.getLayout().getBuildDirectory().dir("glassbox");

    TaskProvider<GlassBoxPolicyTask> policy =
        project
            .getTasks()
            .register(
                POLICY_TASK,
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
                  task.getPolicyFile().set(buildDir.map(dir -> dir.file("policy.json")));
                });
    Provider<RegularFile> policyFile = policy.flatMap(GlassBoxPolicyTask::getPolicyFile);

    TaskProvider<GlassBoxClassesTask> classes =
        project
            .getTasks()
            .register(
                CLASSES_TASK,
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

    TaskProvider<Jar> jar = project.getTasks().named(JavaPlugin.JAR_TASK_NAME, Jar.class);
    Provider<RegularFile> mainJar = jar.flatMap(Jar::getArchiveFile);

    TaskProvider<GlassBoxVerifyNoLeakTask> verify =
        project
            .getTasks()
            .register(
                VERIFY_TASK,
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
                              librariesTask(project, sourceSet)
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
                });
    project
        .getTasks()
        .named(LifecycleBasePlugin.CHECK_TASK_NAME)
        .configure(task -> task.dependsOn(verify));
    project
        .getTasks()
        .matching(task -> task.getName().startsWith("publish"))
        .configureEach(task -> task.dependsOn(verify));

    FileCollection mainOutputs = project.files(main.getOutput().getClassesDirs(), mainJar);
    FileCollection javacPluginPath = project.files(javacPluginClasspath());

    FileCollection mainClasses = main.getOutput().getClassesDirs();
    sourceSets.configureEach(sourceSet -> {
      if (!sourceSet.getName().equals(SourceSet.MAIN_SOURCE_SET_NAME)) {
        registerLibraryTasks(project, sourceSet, buildDir, policyFile, mainClasses, mainOutputs);
      }
    });

    project
        .getTasks()
        .withType(JavaCompile.class)
        .configureEach(task -> {
          Optional<SourceSet> sourceSet = sourceSetOfCompileTask(sourceSets, task.getName());
          if (sourceSet.isEmpty()) {
            return;
          }
          boolean isMain = sourceSet.get().getName().equals(SourceSet.MAIN_SOURCE_SET_NAME);
          boolean isSuite = extension.getSuites().get().contains(sourceSet.get().getName());
          FileCollection access = project.files();
          if (isSuite) {
            SourceSet suite = sourceSet.get();
            TaskProvider<GlassBoxLibrariesTask> libraries = librariesTask(project, suite);
            task.setClasspath(
                rewire(project, suite::getCompileClasspath, opened, mainOutputs, libraries));
            access =
                project.files(mainAccess, libraries.flatMap(GlassBoxLibrariesTask::getAccessFile));
          }
          if ((isMain || isSuite) && extension.getJavacPlugin().get()) {
            addJavacPlugin(
                project, task, javacPluginPath, policyFile, access, isMain ? "main" : "test");
          }
        });
    project
        .getTasks()
        .withType(Test.class)
        .configureEach(task -> {
          SourceSet suite = sourceSets.findByName(task.getName());
          if (suite != null && extension.getSuites().get().contains(task.getName())) {
            task.setClasspath(
                rewire(
                    project,
                    suite::getRuntimeClasspath,
                    opened,
                    mainOutputs,
                    librariesTask(project, suite)));
          }
        });
  }

  /**
   * Registers {@code glassboxScan<Suite>} and {@code glassboxLibraries<Suite>} for a source set.
   * They only run for the configured suites, whose compile and test tasks use their outputs.
   */
  private static void registerLibraryTasks(
      Project project,
      SourceSet suite,
      Provider<Directory> buildDir,
      Provider<RegularFile> policyFile,
      FileCollection mainClasses,
      FileCollection mainOutputs) {
    String name = suite.getName();
    // Read lazily: suites from jvm-test-suite set their classpath after the tasks are created.
    Callable<FileCollection> compileClasspath = suite::getCompileClasspath;
    TaskProvider<GlassBoxScanTask> scan =
        project
            .getTasks()
            .register(
                SCAN_TASK + capitalize(name),
                GlassBoxScanTask.class,
                task -> {
                  task.setDescription(
                      "Collects the @GlassBoxFor declarations of the " + name + " sources.");
                  task.getSources().from(suite.getJava());
                  task.getSourceRoots().from(suite.getJava().getSourceDirectories());
                  task.getClasspath().from(project.files(compileClasspath));
                  task.getDeclarationsFile()
                      .set(buildDir.map(dir -> dir.file("declarations/" + name + ".json")));
                });
    project
        .getTasks()
        .register(
            LIBRARIES_TASK + capitalize(name),
            GlassBoxLibrariesTask.class,
            task -> {
              task.setGroup(LifecycleBasePlugin.BUILD_GROUP);
              task.setDescription(
                  "Opens the classes the " + name + " sources declare with @GlassBoxFor.");
              task.getDeclarationsFile().set(scan.flatMap(GlassBoxScanTask::getDeclarationsFile));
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
              task.getPolicyFile().set(policyFile);
              task.getOutputDirectory().set(buildDir.map(dir -> dir.dir("libraries/" + name)));
              task.getReplacementsFile()
                  .set(buildDir.map(dir -> dir.file("libraries/" + name + ".replaced")));
              task.getAccessFile()
                  .set(buildDir.map(dir -> dir.file("access/opened-" + name + ".json")));
              task.getReportFile()
                  .set(buildDir.map(dir -> dir.file("reports/" + name + "-libraries.json")));
            });
  }

  private static TaskProvider<GlassBoxLibrariesTask> librariesTask(
      Project project, SourceSet suite) {
    return project
        .getTasks()
        .named(LIBRARIES_TASK + capitalize(suite.getName()), GlassBoxLibrariesTask.class);
  }

  /**
   * Points the JaCoCo report and verification tasks of the configured suites at the opened classes.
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
            String name = capitalize(suite);
            if (task.getName().equals("jacoco" + name + "Report")
                || task.getName().equals("jacoco" + name + "CoverageVerification")) {
              task.getClassDirectories().setFrom(opened);
            }
          }
        });
  }

  private static String capitalize(String value) {
    return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
  }

  /**
   * Puts the opened classes first, then the opened library copies, and removes the main class
   * directories, the main jar and the replaced library entries. The source-set classpath is read
   * lazily, because suites from {@code jvm-test-suite} set it after their tasks are created.
   */
  private static FileCollection rewire(
      Project project,
      Callable<FileCollection> original,
      Provider<Directory> opened,
      FileCollection mainOutputs,
      TaskProvider<GlassBoxLibrariesTask> libraries) {
    Provider<RegularFile> replacements =
        libraries.flatMap(GlassBoxLibrariesTask::getReplacementsFile);
    FileCollection copies =
        project.files(
            replacements.map(file -> GlassBoxLibrariesTask.read(file.getAsFile(), false)));
    return project
        .files(opened)
        .plus(copies)
        .plus(
            project
                .files(original)
                .filter(new ExcludeFiles(mainOutputs))
                .filter(new ExcludeReplaced(project.files(replacements))));
  }

  private static void addJavacPlugin(
      Project project,
      JavaCompile task,
      FileCollection javacPluginPath,
      Provider<RegularFile> policyFile,
      FileCollection accessFiles,
      String scope) {
    FileCollection processorPath = task.getOptions().getAnnotationProcessorPath();
    task.getOptions()
        .setAnnotationProcessorPath(
            processorPath == null ? javacPluginPath : processorPath.plus(javacPluginPath));
    JavacPluginArguments arguments = project.getObjects().newInstance(JavacPluginArguments.class);
    arguments.getPolicyFile().set(policyFile);
    arguments.getAccessFiles().from(accessFiles);
    arguments.getScope().set(scope);
    task.getOptions().getCompilerArgumentProviders().add(arguments);
  }

  private static Optional<SourceSet> sourceSetOfCompileTask(
      SourceSetContainer sourceSets, String taskName) {
    return sourceSets.stream()
        .filter(sourceSet -> sourceSet.getCompileJavaTaskName().equals(taskName))
        .findFirst();
  }

  /**
   * Returns the classpath roots that contain the GlassBox javac plugin and the rule engine: the
   * plugin jar itself when it is shaded, or separate directories in development.
   */
  private static Set<File> javacPluginClasspath() {
    Set<File> roots = new LinkedHashSet<>();
    roots.add(location(com.macstab.glassbox.javac.GlassBoxPlugin.class));
    roots.add(location(Policy.class));
    return roots;
  }

  private static File location(Class<?> type) {
    try {
      return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toFile();
    } catch (URISyntaxException | NullPointerException e) {
      throw new GradleException("GlassBox: cannot locate the classes of " + type.getName(), e);
    }
  }

  /**
   * Keeps every classpath entry that {@code glassboxLibraries<Suite>} did not replace by an opened
   * copy. The list is read when the classpath is used, after the task ran. Serializable for the
   * configuration cache.
   */
  static final class ExcludeReplaced implements org.gradle.api.specs.Spec<File> {
    private final FileCollection replacements;
    private transient @Nullable Set<File> resolved;

    ExcludeReplaced(FileCollection replacements) {
      this.replacements = replacements;
    }

    @Override
    public boolean isSatisfiedBy(File file) {
      Set<File> files = resolved;
      if (files == null) {
        files = new LinkedHashSet<>();
        for (File list : replacements) {
          files.addAll(GlassBoxLibrariesTask.read(list, true));
        }
        resolved = files;
      }
      return !files.contains(file);
    }
  }

  /**
   * Keeps every file that is not part of the main output. Serializable for the configuration cache.
   */
  static final class ExcludeFiles implements org.gradle.api.specs.Spec<File> {
    private final FileCollection excluded;
    private transient @Nullable Set<File> resolved;

    ExcludeFiles(FileCollection excluded) {
      this.excluded = excluded;
    }

    @Override
    public boolean isSatisfiedBy(File file) {
      Set<File> files = resolved;
      if (files == null) {
        files = excluded.getFiles();
        resolved = files;
      }
      return !files.contains(file);
    }
  }
}
