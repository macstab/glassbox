/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static com.macstab.glassbox.jdt.fixes.Fakes.fake;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IJavaProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;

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

  @Test
  void aProjectWithoutALocalDirectoryOrAPolicyFileHasTheDefaultPolicy(@TempDir Path dir) {
    IPath location = fake(IPath.class, "toPath", dir);

    assertThat(new JavaModelProject(project(null)).policy()).isEqualTo(Policy.defaults());
    assertThat(new JavaModelProject(project(location)).policy()).isEqualTo(Policy.defaults());
  }

  private static IJavaProject project(IPath location) {
    return fake(IJavaProject.class, "getProject", fake(IProject.class, "getLocation", location));
  }
}
