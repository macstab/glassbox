/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static com.macstab.glassbox.jdt.fixes.Fakes.fake;
import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.junit.jupiter.api.Test;

/** The guard that keeps the fixes out of projects that do not use GlassBox. */
class GlassBoxProjectsTest {

  @Test
  void aProjectUsesGlassBoxWhereOneOfItsAnnotationsResolves() {
    assertThat(
            GlassBoxProjects.usesGlassBox(fake(IJavaProject.class, "findType", fake(IType.class))))
        .isTrue();
  }

  @Test
  void noProjectAProjectWithoutTheAnnotationsAndAnUnreadableOneDoNot() {
    JavaModelException unreadable = new JavaModelException(new IllegalStateException(), 0);

    assertThat(GlassBoxProjects.usesGlassBox(null)).isFalse();
    assertThat(GlassBoxProjects.usesGlassBox(fake(IJavaProject.class))).isFalse();
    assertThat(
            GlassBoxProjects.usesGlassBox(
                fake(IJavaProject.class, "findType", new Fakes.Throws(unreadable))))
        .isFalse();
  }
}
