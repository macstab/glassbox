/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.junit.TestRunListener;
import org.eclipse.jdt.junit.model.ITestCaseElement;
import org.eclipse.jdt.junit.model.ITestElement;
import org.eclipse.jdt.junit.model.ITestRunSession;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpenedCopies;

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

  private @Nullable ITestRunSession explained;

  /** Created by the JUnit plugin. */
  public IdeTestRunAdvice() {}

  @Override
  public void testCaseFinished(ITestCaseElement testCase) {
    ITestRunSession session = testCase.getTestRunSession();
    ITestElement.FailureTrace failure = testCase.getFailureTrace();
    if (session == explained
        || failure == null
        || !isAccessFailure(failure.getTrace())
        || !usesGlassBox(session.getLaunchedProject())) {
      return;
    }
    explained = session;
    Display.getDefault()
        .asyncExec(() ->
            MessageDialog.openWarning(Display.getDefault().getActiveShell(), "GlassBox", MESSAGE));
  }

  /** Whether a failure trace is an access the JVM refused: a member the run does not see opened. */
  static boolean isAccessFailure(@Nullable String trace) {
    return trace != null && trace.contains("java.lang.IllegalAccessError");
  }

  private static boolean usesGlassBox(@Nullable IJavaProject project) {
    if (project == null) {
      return false;
    }
    try {
      List<Path> classpath = new ArrayList<>();
      for (IClasspathEntry entry : project.getResolvedClasspath(true)) {
        IPath path = entry.getPath();
        classpath.add(Path.of(path.toOSString()));
      }
      return OpenedCopies.usesGlassBox(classpath);
    } catch (JavaModelException e) {
      return false;
    }
  }
}
