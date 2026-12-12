/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.List;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaModelException;
import org.jspecify.annotations.Nullable;

/**
 * What the Eclipse and VS Code plugins ask of a Java project about GlassBox: the one guard that
 * keeps their fixes and reflection checks out of projects that do not use it.
 */
public final class GlassBoxProjects {

  private GlassBoxProjects() {}

  private static final List<String> ANNOTATIONS =
      List.of("com.macstab.glassbox.GlassBox", "com.macstab.glassbox.api.GlassBoxFor");

  /**
   * Tells whether one of GlassBox's annotations ({@code glassbox-annotation}, {@code glassbox-api})
   * resolves in a project, as a library of any name or as source of the project itself.
   *
   * @param project the project, or {@code null}
   * @return {@code true} if the project uses GlassBox
   */
  public static boolean usesGlassBox(@Nullable IJavaProject project) {
    if (project == null) {
      return false;
    }
    try {
      for (String annotation : ANNOTATIONS) {
        if (project.findType(annotation) != null) {
          return true;
        }
      }
      return false;
    } catch (JavaModelException e) {
      return false;
    }
  }
}
