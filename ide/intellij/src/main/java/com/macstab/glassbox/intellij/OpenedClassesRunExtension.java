/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.jps.model.java.JavaModuleSourceRootTypes;

import com.intellij.execution.RunConfigurationExtension;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.configurations.ModuleBasedConfiguration;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VirtualFile;
import com.macstab.glassbox.rules.OpenedCopies;

/**
 * JUnit and TestNG runs of IntelliJ IDEA's own test runner (run configurations and gutter runs) use
 * the module output, where nothing is opened. This puts the opened classes of the last Gradle or
 * Maven build in front of it and the {@code @GlassBoxFor} library copies in place of their
 * originals. A missing or stale copy never blocks the run: it starts on the module's own output and
 * a GlassBox notification explains that a test using an opened member will fail. Runs through
 * Gradle or Maven are other run configurations and stay untouched.
 */
public final class OpenedClassesRunExtension extends RunConfigurationExtension {

  /** Created by the platform. */
  public OpenedClassesRunExtension() {}

  /** The run configuration types of IntelliJ IDEA's own test runners. */
  private static final Set<String> TEST_RUNNERS = Set.of("JUnit", "TestNG");

  @Override
  public boolean isApplicableFor(@NotNull RunConfigurationBase<?> configuration) {
    return configuration instanceof ModuleBasedConfiguration<?, ?>
        && TEST_RUNNERS.contains(configuration.getType().getId());
  }

  @Override
  public <T extends RunConfigurationBase<?>> void updateJavaParameters(
      @NotNull T configuration, @NotNull JavaParameters params, @Nullable RunnerSettings settings) {
    Module module =
        ((ModuleBasedConfiguration<?, ?>) configuration).getConfigurationModule().getModule();
    if (module != null) {
      patch(module, params);
    }
  }

  /** The classpath of a test run of the module, with the opened copies of its project. */
  static void patch(Module module, JavaParameters params) {
    List<Path> classpath = params.getClassPath().getPathList().stream().map(Path::of).toList();
    if (!OpenedCopies.usesGlassBox(classpath)) {
      return;
    }
    Application application = ApplicationManager.getApplication();
    Path projectDir = application.runReadAction((Computable<Path>) () -> projectDir(module));
    if (projectDir == null) {
      return;
    }
    List<Path> mainSources =
        application.runReadAction(
            (Computable<List<Path>>) () -> mainSources(module.getProject(), projectDir));
    OpenedCopies.Result result = OpenedCopies.testClasspath(projectDir, mainSources, classpath);
    if (result.warning() != null) {
      warn(module.getProject(), result.warning());
    }
    params.getClassPath().clear();
    for (Path entry : result.classpath()) {
      params.getClassPath().add(entry.toString());
    }
  }

  /** Shows the GlassBox message in a balloon instead of blocking the run. */
  private static void warn(Project project, String message) {
    NotificationGroupManager.getInstance()
        .getNotificationGroup(NativeBuildNotice.GROUP)
        .createNotification(
            "GlassBox: the opened classes are not used for this run",
            message,
            NotificationType.WARNING)
        .notify(project);
  }

  /**
   * The Gradle or Maven project of a module: the one it was imported from, else the nearest one of
   * its content roots on disk.
   */
  private static @Nullable Path projectDir(Module module) {
    String imported = ExternalSystemApiUtil.getExternalProjectPath(module);
    if (imported != null) {
      return Path.of(imported);
    }
    for (VirtualFile root : ModuleRootManager.getInstance(module).getContentRoots()) {
      Path path = root.getFileSystem().getNioPath(root);
      Path dir = path == null ? null : OpenedCopies.projectDir(path);
      if (dir != null) {
        return dir;
      }
    }
    return null;
  }

  /**
   * The main source and resource roots of a project: of every module in it, since Gradle imports a
   * module per source set.
   */
  private static List<Path> mainSources(Project project, Path dir) {
    List<Path> roots = new ArrayList<>();
    for (Module module : ModuleManager.getInstance(project).getModules()) {
      if (Objects.equals(projectDir(module), dir)) {
        for (VirtualFile root :
            ModuleRootManager.getInstance(module)
                .getSourceRoots(JavaModuleSourceRootTypes.PRODUCTION)) {
          Path path = root.getFileSystem().getNioPath(root);
          if (path != null) {
            roots.add(path);
          }
        }
      }
    }
    return roots;
  }
}
