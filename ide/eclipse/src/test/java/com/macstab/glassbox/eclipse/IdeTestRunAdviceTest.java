/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.junit.model.ITestCaseElement;
import org.eclipse.jdt.junit.model.ITestElement;
import org.eclipse.jdt.junit.model.ITestRunSession;
import org.junit.jupiter.api.Test;

/** A JUnit run of Eclipse that fails on an opened member gets the GlassBox explanation. */
class IdeTestRunAdviceTest {

  @Test
  void anIllegalAccessErrorIsAnAccessToAMemberNothingOpened() {
    assertThat(
            IdeTestRunAdvice.isAccessFailure(
                "java.lang.IllegalAccessError: class a.CalcTest tried to access private field"
                    + " a.Calc.state\n\tat a.CalcTest.reads(CalcTest.java:9)"))
        .isTrue();
    assertThat(
            IdeTestRunAdvice.isAccessFailure(
                "java.lang.reflect.InvocationTargetException\nCaused by:"
                    + " java.lang.IllegalAccessError: tried to access method a.Calc.reset()"))
        .isTrue();
    assertThat(IdeTestRunAdvice.isAccessFailure("org.opentest4j.AssertionFailedError: 1 != 2"))
        .isFalse();
    assertThat(IdeTestRunAdvice.isAccessFailure(null)).isFalse();
  }

  @Test
  void theMessageSaysWhyAndWhatToDo() {
    assertThat(IdeTestRunAdvice.MESSAGE)
        .startsWith("GlassBox: ")
        .contains("IllegalAccessError")
        .contains("Run As > Gradle Test")
        .contains("Run As > Maven test");
  }

  private static final String ACCESS_ERROR =
      "java.lang.IllegalAccessError: class a.CalcTest tried to access private field a.Calc.state";

  @Test
  void anAccessFailureInAGlassBoxProjectIsExplainedOncePerRun() {
    IdeTestRunAdvice advice = new IdeTestRunAdvice(project -> true);
    ITestRunSession run = session();

    assertThat(advice.needsExplanation(testCase(run, ACCESS_ERROR))).isTrue();
    assertThat(advice.needsExplanation(testCase(run, ACCESS_ERROR))).isFalse();
    assertThat(advice.needsExplanation(testCase(session(), ACCESS_ERROR))).isTrue();
  }

  @Test
  void aFailureThatIsNoAccessErrorIsNotExplained() {
    IdeTestRunAdvice advice = new IdeTestRunAdvice(project -> true);

    assertThat(advice.needsExplanation(testCase(session(), "AssertionFailedError: 1 != 2")))
        .isFalse();
  }

  @Test
  void aPassingTestCaseIsNotExplained() {
    IdeTestRunAdvice advice = new IdeTestRunAdvice(project -> true);

    assertThat(advice.needsExplanation(testCase(session(), null))).isFalse();
  }

  @Test
  void anAccessFailureOutsideAGlassBoxProjectIsNotExplainedAndTheRunStaysOpenForLater() {
    List<IJavaProject> asked = new ArrayList<>();
    boolean[] glassBox = {false};
    IdeTestRunAdvice advice =
        new IdeTestRunAdvice(project -> {
          asked.add(project);
          return glassBox[0];
        });
    ITestRunSession run = session();

    assertThat(advice.needsExplanation(testCase(run, ACCESS_ERROR))).isFalse();
    glassBox[0] = true;
    assertThat(advice.needsExplanation(testCase(run, ACCESS_ERROR))).isTrue();
    assertThat(asked).hasSize(2).containsOnlyNulls();
  }

  /** A run of the JUnit plugin; the real one comes from a launch. */
  private static ITestRunSession session() {
    return (ITestRunSession)
        Proxy.newProxyInstance(
            IdeTestRunAdviceTest.class.getClassLoader(),
            new Class<?>[] {ITestRunSession.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getLaunchedProject" -> null;
                  case "hashCode" -> System.identityHashCode(proxy);
                  case "equals" -> proxy == args[0];
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  private static ITestCaseElement testCase(ITestRunSession session, String trace) {
    return (ITestCaseElement)
        Proxy.newProxyInstance(
            IdeTestRunAdviceTest.class.getClassLoader(),
            new Class<?>[] {ITestCaseElement.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getTestRunSession" -> session;
                  case "getFailureTrace" ->
                      trace == null ? null : new ITestElement.FailureTrace(trace, null, null);
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }
}
