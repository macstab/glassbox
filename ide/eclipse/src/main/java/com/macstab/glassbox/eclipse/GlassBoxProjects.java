/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaModelException;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpenedCopies;

/** What the plugin asks of an Eclipse Java project about GlassBox. */
final class GlassBoxProjects {

  private GlassBoxProjects() {}

  /** Whether GlassBox's annotations are on the project's resolved classpath. */
  static boolean usesGlassBox(@Nullable IJavaProject project) {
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
