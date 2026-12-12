/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootEvent;
import com.intellij.openapi.roots.ModuleRootListener;
import com.intellij.openapi.roots.OrderEnumerator;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.macstab.glassbox.rules.OpenedCopies;

import kotlin.Unit;
import kotlin.coroutines.Continuation;

/**
 * Hashes the main sources of the projects that use GlassBox in the background, so the first test
 * run of a session finds the hashes cached. That run checks the opened classes against the sources
 * on the EDT, inside a read action ({@link OpenedClassesRunExtension}); without the warm-up it
 * hashes every main source there. The warm-up asks {@link OpenedCopies#testClasspath} the same
 * question about the module's classpath, so it hashes exactly what a run would, and drops the
 * answer.
 *
 * <p>There is no timing rule: a run that starts before the warm-up has finished hashes what is
 * still missing itself, as before. Runs when the project opens and when the module roots change (a
 * Gradle or Maven import adding GlassBox), on a pooled thread; only the lookup of the modules'
 * classpaths is a read action, and it needs no index, so it does not wait for smart mode.
 */
@Service(Service.Level.PROJECT)
public final class FingerprintWarmUp {

  private final Project project;

  /** The warm-up that is running or last ran. */
  private CompletableFuture<Void> current = CompletableFuture.completedFuture(null);

  /** The one that follows {@link #current}: a request while one runs may see newer modules. */
  private @Nullable CompletableFuture<Void> next;

  /**
   * Created by the platform.
   *
   * @param project the project
   */
  public FingerprintWarmUp(Project project) {
    this.project = project;
  }

  /**
   * Warms the hash cache on a pooled thread. A request while a warm-up runs queues one more run,
   * not one per request.
   *
   * @return completes when the warm-up this request is covered by is over
   */
  synchronized CompletableFuture<Void> schedule() {
    if (project.isDisposed()) {
      return CompletableFuture.completedFuture(null);
    }
    if (current.isDone()) {
      current = CompletableFuture.runAsync(this::warm, AppExecutorUtil.getAppExecutorService());
      return current;
    }
    if (next == null) {
      next =
          current
              .handle((ignored, failure) -> null)
              .thenRunAsync(
                  () -> {
                    start();
                    warm();
                  },
                  AppExecutorUtil.getAppExecutorService());
    }
    return next;
  }

  private synchronized void start() {
    current = next;
    next = null;
  }

  private void warm() {
    Map<Path, List<Path>> projects;
    try {
      projects =
          ReadAction.nonBlocking(() -> projects(project))
              .expireWith(project)
              .executeSynchronously();
    } catch (ProcessCanceledException e) {
      return;
    }
    for (Map.Entry<Path, List<Path>> entry : projects.entrySet()) {
      if (project.isDisposed()) {
        return;
      }
      OpenedCopies.testClasspath(entry.getKey(), entry.getValue());
    }
  }

  /** The Gradle or Maven projects of the modules that use GlassBox, with a classpath of each. */
  private static Map<Path, List<Path>> projects(Project project) {
    Map<Path, List<Path>> result = new LinkedHashMap<>();
    for (Module module : ModuleManager.getInstance(project).getModules()) {
      List<Path> classpath =
          OrderEnumerator.orderEntries(module)
              .withoutSdk()
              .recursively()
              .classes()
              .getPathsList()
              .getPathList()
              .stream()
              .map(Path::of)
              .toList();
      if (OpenedCopies.usesGlassBox(classpath)) {
        Path projectDir = OpenedClassesRunExtension.projectDir(module);
        if (projectDir != null) {
          result.putIfAbsent(projectDir, classpath);
        }
      }
    }
    return result;
  }

  /** Warms up when a project opens. */
  public static final class Activity implements ProjectActivity {

    /** Created by the platform. */
    public Activity() {}

    @Override
    public Object execute(
        @NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
      project.getService(FingerprintWarmUp.class).schedule();
      return Unit.INSTANCE;
    }
  }

  /** Warms up again when the roots of the modules change, for a module that now uses GlassBox. */
  public static final class RootsChanged implements ModuleRootListener {

    private final Project project;

    /**
     * Created by the platform.
     *
     * @param project the project
     */
    public RootsChanged(Project project) {
      this.project = project;
    }

    @Override
    public void rootsChanged(@NotNull ModuleRootEvent event) {
      project.getService(FingerprintWarmUp.class).schedule();
    }
  }
}
