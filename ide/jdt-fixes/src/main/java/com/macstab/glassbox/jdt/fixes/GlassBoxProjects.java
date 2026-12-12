/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaModelException;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpenedCopies;

/**
 * What the Eclipse and VS Code plugins ask of a Java project about GlassBox: the one guard that
 * keeps their fixes and reflection checks out of projects that do not use it.
 */
public final class GlassBoxProjects {

  private GlassBoxProjects() {}

  /**
   * Tells whether GlassBox's annotations are on a project's resolved classpath.
   *
   * @param project the project, or {@code null}
   * @return {@code true} if the project uses GlassBox
   */
  public static boolean usesGlassBox(@Nullable IJavaProject project) {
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
