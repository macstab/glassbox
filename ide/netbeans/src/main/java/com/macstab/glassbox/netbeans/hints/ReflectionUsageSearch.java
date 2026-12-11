/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.ReflectionUsages;

/**
 * The reflective access of test code that {@link ReflectionHint} rewrites, for GlassBox: Find
 * Reflection Usages ({@link FindReflectionUsages}): the same places, found the same way.
 */
final class ReflectionUsageSearch {

  /**
   * One reflective access.
   *
   * @param file the test file
   * @param line its line, from 1
   * @param message what the hint says about it
   */
  record Found(FileObject file, int line, String message) {}

  private ReflectionUsageSearch() {}

  /**
   * The Java source roots of a project.
   *
   * @param project the project
   * @return its roots, test and main
   */
  static List<FileObject> sourceRoots(Project project) {
    List<FileObject> roots = new ArrayList<>();
    Sources sources = project.getLookup().lookup(Sources.class);
    if (sources != null) {
      for (SourceGroup group : sources.getSourceGroups("java")) {
        roots.add(group.getRootFolder());
      }
    }
    return roots;
  }

  /**
   * The reflective access in the test roots among {@code roots}, in file and source order.
   *
   * @param roots source roots; the ones that do not hold test code are skipped
   * @param projects the compiler environment of a file, as {@link ReflectionHint} builds it
   * @return the usages
   */
  static List<Found> in(List<FileObject> roots, Function<FileObject, StandaloneProject> projects) {
    List<Found> found = new ArrayList<>();
    for (FileObject root : roots) {
      if (TestCode.isTestFolder(root)) {
        collect(root, projects, found);
      }
    }
    return found;
  }

  private static void collect(
      FileObject folder, Function<FileObject, StandaloneProject> projects, List<Found> found) {
    FileObject[] children = folder.getChildren();
    Arrays.sort(children, Comparator.comparing(FileObject::getNameExt));
    for (FileObject child : children) {
      if (child.isFolder()) {
        collect(child, projects, found);
        continue;
      }
      String source = "java".equals(child.getExt()) ? textOf(child) : null;
      if (source == null || !ReflectionUsages.mayContain(source)) {
        continue;
      }
      StandaloneProject project = projects.apply(child);
      CompilationUnit unit = project.parse(source, StandaloneProject.unitName(child));
      for (ReflectionUsages.Usage usage : ReflectionUsages.in(unit, source, project)) {
        found.add(new Found(child, unit.getLineNumber(usage.offset()), usage.message()));
      }
    }
  }

  private static @Nullable String textOf(FileObject file) {
    try {
      return file.asText();
    } catch (IOException e) {
      return null;
    }
  }
}
