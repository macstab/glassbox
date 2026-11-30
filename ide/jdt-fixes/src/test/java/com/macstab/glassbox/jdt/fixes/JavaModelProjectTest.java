/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The single source of truth for test code, wired to the classpath's own notion as a fallback. */
class JavaModelProjectTest {

  @Test
  void aPolicyWithTestSourceRootsOverridesTheClasspathTestAttribute() {
    List<String> roots = List.of("/p/src/test/java");

    // src/testFixtures/java is not named by the policy: main, even though the classpath entry
    // (set by Buildship's import of the Gradle java-test-fixtures plugin) marks it test.
    assertThat(
            JavaModelProject.isTest(roots, "/p/src/testFixtures/java/a/Fixture.java", () -> true))
        .isFalse();
    // Named by the policy: test, regardless of what the classpath entry says.
    assertThat(JavaModelProject.isTest(roots, "/p/src/test/java/a/ATest.java", () -> false))
        .isTrue();
  }

  @Test
  void withoutAPolicyTheClasspathEntryDecides() {
    assertThat(JavaModelProject.isTest(List.of(), "/p/src/test/java/a/ATest.java", () -> true))
        .isTrue();
    assertThat(JavaModelProject.isTest(List.of(), "/p/src/main/java/a/A.java", () -> false))
        .isFalse();
  }

  @Test
  void withoutALocationTheClasspathEntryDecidesEvenWithAPolicy() {
    assertThat(JavaModelProject.isTest(List.of("/p/src/test/java"), null, () -> true)).isTrue();
  }

  @Test
  void aNullUnitIsNeverTest() {
    assertThat(JavaModelProject.isTest(null)).isFalse();
  }
}
