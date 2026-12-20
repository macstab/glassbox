/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.junit.TestRunListener;
import org.eclipse.jdt.junit.model.ITestCaseElement;
import org.eclipse.jdt.junit.model.ITestElement;
import org.eclipse.jdt.junit.model.ITestRunSession;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.PlatformUI;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;

/**
 * Eclipse's JUnit launches ("Run As > JUnit Test") run on Eclipse's own compiler output, where
 * nothing is opened. Their classpath comes from the classpath provider of each launch
 * configuration, which m2e and Buildship already set, so GlassBox cannot put the opened classes in
 * front without rewriting the user's launch configurations. Instead, a run in a GlassBox project
 * whose test fails with an {@code IllegalAccessError} explains why, once per run, and how to run
 * the tests.
 */
public final class IdeTestRunAdvice extends TestRunListener {

  static final String MESSAGE =
      "GlassBox: Eclipse runs JUnit tests on its own compiler output, where nothing is opened, so"
          + " a test that uses a member opened with @GlassBox or @GlassBoxFor fails with"
          + " IllegalAccessError. Run the tests through Gradle or Maven: Run As > Gradle Test"
          + " (Buildship) or Run As > Maven test (m2e).";

  private final Predicate<@Nullable IJavaProject> usesGlassBox;
  private final BooleanSupplier workbenchRunning;
  private final Runnable warning;

  private volatile @Nullable ITestRunSession explained;

  /** Created by the JUnit plugin. */
  public IdeTestRunAdvice() {
    this(
        GlassBoxProjects::usesGlassBox,
        PlatformUI::isWorkbenchRunning,
        IdeTestRunAdvice::warnInWorkbench);
  }

  /**
   * An advice with its collaborators.
   *
   * @param usesGlassBox whether the launched project uses GlassBox
   * @param workbenchRunning whether a workbench runs to show the explanation in
   * @param warning shows the explanation, without blocking the caller
   */
  IdeTestRunAdvice(
      Predicate<@Nullable IJavaProject> usesGlassBox,
      BooleanSupplier workbenchRunning,
      Runnable warning) {
    this.usesGlassBox = usesGlassBox;
    this.workbenchRunning = workbenchRunning;
    this.warning = warning;
  }

  @Override
  public void testCaseFinished(ITestCaseElement testCase) {
    if (!workbenchRunning.getAsBoolean() || !needsExplanation(testCase)) {
      return;
    }
    warning.run();
  }

  /**
   * The notifier thread is none of the UI's: asks the workbench for its display, never
   * Display.getDefault(), which would create one there.
   */
  private static void warnInWorkbench() {
    Display display = PlatformUI.getWorkbench().getDisplay();
    display.asyncExec(
        () -> MessageDialog.openWarning(display.getActiveShell(), "GlassBox", MESSAGE));
  }

  /**
   * Whether a finished test case calls for the explanation: it failed on an access the run does not
   * see opened, in a GlassBox project, and this run was not explained yet. Remembers the run.
   */
  boolean needsExplanation(ITestCaseElement testCase) {
    ITestRunSession session = testCase.getTestRunSession();
    ITestElement.FailureTrace failure = testCase.getFailureTrace();
    if (session == explained
        || failure == null
        || !isAccessFailure(failure.getTrace())
        || !usesGlassBox.test(session.getLaunchedProject())) {
      return false;
    }
    explained = session;
    return true;
  }

  /** Whether a failure trace is an access the JVM refused: a member the run does not see opened. */
  static boolean isAccessFailure(@Nullable String trace) {
    return trace != null && trace.contains("java.lang.IllegalAccessError");
  }
}
