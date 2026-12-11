/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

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
}
