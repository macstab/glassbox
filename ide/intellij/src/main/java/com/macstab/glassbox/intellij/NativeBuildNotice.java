/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.compiler.CompilationStatusListener;
import com.intellij.openapi.compiler.CompileContext;
import com.intellij.openapi.compiler.CompilerMessage;
import com.intellij.openapi.compiler.CompilerMessageCategory;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.OrderEnumerator;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VirtualFile;
import com.macstab.glassbox.rules.OpenedCopies;

/**
 * IntelliJ IDEA's own build (JPS, "Build and run using: IntelliJ IDEA") compiles tests with plain
 * javac, which rejects every use of an opened member ("has private access"): only the build plugins
 * compile tests against the opened classes. The plugin cannot change that compiler, so a failed
 * build with errors in the test sources of a GlassBox module explains it and points to the setting
 * that hands the build to Gradle or Maven. Delegated builds do not report here.
 */
public final class NativeBuildNotice implements CompilationStatusListener {

  static final String GROUP = "GlassBox";

  static final String TITLE = "GlassBox: tests need the Gradle or Maven build";

  static final String TEXT =
      "IntelliJ IDEA's own build compiles tests with plain javac, which rejects members opened with"
          + " @GlassBox or @GlassBoxFor. Build and run with Gradle (Build Tools &gt; Gradle &gt;"
          + " Build and run using: Gradle) or delegate to Maven (Build Tools &gt; Maven &gt; Runner"
          + " &gt; Delegate IDE build/run actions to Maven).";

  private final Project project;
  private @Nullable Notification shown;

  /**
   * Created by the platform for each project.
   *
   * @param project the project
   */
  public NativeBuildNotice(Project project) {
    this.project = project;
  }

  @Override
  public void compilationFinished(
      boolean aborted, int errors, int warnings, @NotNull CompileContext context) {
    if (errors == 0 || (shown != null && !shown.isExpired())) {
      return;
    }
    List<VirtualFile> files =
        Arrays.stream(context.getMessages(CompilerMessageCategory.ERROR))
            .map(CompilerMessage::getVirtualFile)
            .filter(Objects::nonNull)
            .toList();
    if (ApplicationManager.getApplication()
        .runReadAction((Computable<Boolean>) () -> inGlassBoxTests(project, files))) {
      shown =
          NotificationGroupManager.getInstance()
              .getNotificationGroup(GROUP)
              .createNotification(TITLE, TEXT, NotificationType.WARNING)
              .addAction(
                  NotificationAction.createSimpleExpiring(
                      "Open Build Tools settings",
                      () ->
                          ShowSettingsUtil.getInstance()
                              .showSettingsDialog(project, "Build Tools")));
      shown.notify(project);
    }
  }

  /** Whether one of the files is test code of a module with GlassBox on its classpath. */
  static boolean inGlassBoxTests(Project project, Collection<VirtualFile> files) {
    return inGlassBoxTests(project, files, NativeBuildNotice::usesGlassBox);
  }

  /**
   * Looks at each module of the failed test files once: the check reads the whole classpath of the
   * module, and a build of many failed files in one module would repeat it for each.
   */
  static boolean inGlassBoxTests(
      Project project, Collection<VirtualFile> files, Predicate<Module> usesGlassBox) {
    ProjectFileIndex index = ProjectFileIndex.getInstance(project);
    Set<Module> modules = new LinkedHashSet<>();
    for (VirtualFile file : files) {
      Module module = index.getModuleForFile(file);
      if (module != null && index.isInTestSourceContent(file)) {
        modules.add(module);
      }
    }
    return modules.stream().anyMatch(usesGlassBox);
  }

  private static boolean usesGlassBox(Module module) {
    return OpenedCopies.usesGlassBox(
        OrderEnumerator.orderEntries(module)
            .withoutSdk()
            .recursively()
            .classes()
            .getPathsList()
            .getPathList()
            .stream()
            .map(Path::of)
            .toList());
  }
}
