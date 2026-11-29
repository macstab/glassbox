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
 *   <li>{@code verifyGlassBoxNoLeak}: proves that no opened class reached a produced archive; part
 *       of {@code check} and run before every {@code publish*} task.
 * </ul>
 *
 * <p>With the {@code jacoco} plugin, {@code jacoco<Suite>Report} and {@code
 * jacoco<Suite>CoverageVerification} of the configured suites read the opened classes, because the
 * coverage data was recorded against them.
 *
 * <p>Only the compile and test tasks of the configured suites are rewired: they see the opened
 * classes instead of the main class directories and the main jar. The main resources stay on the
 * classpath. {@code jar}, publications and every other consumer of the main source set are never
 * touched.
 */
public final class GlassBoxGradlePlugin implements Plugin<Project> {

  /** The extension name. */
  public static final String EXTENSION = "glassbox";

  /** Name of the transformation task. */
  public static final String CLASSES_TASK = "glassboxClasses";

  /** Name of the policy task. */
  public static final String POLICY_TASK = "glassboxPolicy";

  /** Name of the leak verification task. */
  public static final String VERIFY_TASK = "verifyGlassBoxNoLeak";

  /** Creates the plugin; Gradle instantiates it. */
  public GlassBoxGradlePlugin() {}

  @Override
  public void apply(Project project) {
    GlassBoxExtension extension =
        project.getExtensions().create(EXTENSION, GlassBoxExtension.class);
    extension.getSuites().convention(java.util.List.of(SourceSet.TEST_SOURCE_SET_NAME));
    extension.getSuites().finalizeValueOnRead();
    extension.getFailOnLeak().convention(true);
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
                  task.getArtifacts().from(project.getTasks().withType(Jar.class));
                  task.getMainArtifact().set(mainJar);
                  task.getPolicyFile().set(policyFile);
                  task.getFailOnLeak().set(extension.getFailOnLeak());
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
          if (isSuite) {
            SourceSet suite = sourceSet.get();
            task.setClasspath(rewire(project, suite::getCompileClasspath, opened, mainOutputs));
          }
          if ((isMain || isSuite) && extension.getJavacPlugin().get()) {
            FileCollection access = isSuite ? project.files(mainAccess) : project.files();
            addJavacPlugin(project, task, javacPluginPath, policyFile, access);
          }
        });
    project
        .getTasks()
        .withType(Test.class)
        .configureEach(task -> {
          SourceSet suite = sourceSets.findByName(task.getName());
          if (suite != null && extension.getSuites().get().contains(task.getName())) {
            task.setClasspath(rewire(project, suite::getRuntimeClasspath, opened, mainOutputs));
          }
        });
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
   * Puts the opened classes first and removes the main class directories and the main jar. The
   * source-set classpath is read lazily, because suites from {@code jvm-test-suite} set it after
   * their tasks are created.
   */
  private static FileCollection rewire(
      Project project,
      Callable<FileCollection> original,
      Provider<Directory> opened,
      FileCollection mainOutputs) {
    return project
        .files(opened)
        .plus(project.files(original).filter(new ExcludeFiles(mainOutputs)));
  }

  private static void addJavacPlugin(
      Project project,
      JavaCompile task,
      FileCollection javacPluginPath,
      Provider<RegularFile> policyFile,
      FileCollection accessFiles) {
    FileCollection processorPath = task.getOptions().getAnnotationProcessorPath();
    task.getOptions()
        .setAnnotationProcessorPath(
            processorPath == null ? javacPluginPath : processorPath.plus(javacPluginPath));
    JavacPluginArguments arguments = project.getObjects().newInstance(JavacPluginArguments.class);
    arguments.getPolicyFile().set(policyFile);
    arguments.getAccessFiles().from(accessFiles);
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
