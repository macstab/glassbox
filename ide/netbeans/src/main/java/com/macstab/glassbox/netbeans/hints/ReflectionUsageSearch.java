/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.netbeans.spi.project.SubprojectProvider;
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

  private static final Logger LOG = Logger.getLogger(ReflectionUsageSearch.class.getName());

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
   * The projects and, recursively, their subprojects ({@code SubprojectProvider}: the modules of a
   * multi-module build, which the open-projects list does not name), each once.
   *
   * @param projects the projects to start from
   * @return those and all their subprojects, a project before its subprojects
   */
  static List<Project> withSubprojects(Collection<? extends Project> projects) {
    Map<FileObject, Project> byDirectory = new LinkedHashMap<>();
    for (Project project : projects) {
      addWithSubprojects(project, byDirectory);
    }
    return List.copyOf(byDirectory.values());
  }

  private static void addWithSubprojects(Project project, Map<FileObject, Project> found) {
    if (found.putIfAbsent(project.getProjectDirectory(), project) != null) {
      return;
    }
    SubprojectProvider provider = project.getLookup().lookup(SubprojectProvider.class);
    if (provider != null) {
      for (Project subproject : provider.getSubprojects()) {
        addWithSubprojects(subproject, found);
      }
    }
  }

  /**
   * The Java source roots of a project that uses GlassBox; none for any other project.
   *
   * @param project the project
   * @return its roots, test and main, or none
   */
  static List<FileObject> glassBoxRoots(Project project) {
    List<FileObject> roots = sourceRoots(project);
    return roots.stream().anyMatch(GlassBoxProject::uses) ? roots : List.of();
  }

  /**
   * The reflective access in the test roots among {@code roots}, in file and source order.
   *
   * @param roots source roots; the ones that do not hold test code are skipped
   * @param projects the compiler environment of a file, as {@link ReflectionHint} builds it
   * @return the usages
   */
  static List<Found> in(List<FileObject> roots, Function<FileObject, StandaloneProject> projects) {
    return in(roots, projects, () -> false, file -> {});
  }

  /**
   * The same, until {@code cancelled} says stop; a file that cannot be parsed is logged and left
   * out, it does not end the search.
   *
   * @param roots source roots; the ones that do not hold test code are skipped
   * @param projects the compiler environment of a file, as {@link ReflectionHint} builds it
   * @param cancelled asked before each file
   * @param visiting told which file is searched next, for a progress display
   * @return the usages found so far
   */
  static List<Found> in(
      List<FileObject> roots,
      Function<FileObject, StandaloneProject> projects,
      BooleanSupplier cancelled,
      Consumer<FileObject> visiting) {
    List<Found> found = new ArrayList<>();
    for (FileObject root : roots) {
      if (!cancelled.getAsBoolean() && TestCode.isTestFolder(root)) {
        collect(root, projects, cancelled, visiting, found);
      }
    }
    return found;
  }

  private static void collect(
      FileObject folder,
      Function<FileObject, StandaloneProject> projects,
      BooleanSupplier cancelled,
      Consumer<FileObject> visiting,
      List<Found> found) {
    FileObject[] children = folder.getChildren();
    Arrays.sort(children, Comparator.comparing(FileObject::getNameExt));
    for (FileObject child : children) {
      if (cancelled.getAsBoolean()) {
        return;
      }
      if (child.isFolder()) {
        collect(child, projects, cancelled, visiting, found);
        continue;
      }
      String source = "java".equals(child.getExt()) ? textOf(child) : null;
      if (source == null || !ReflectionUsages.mayContain(source)) {
        continue;
      }
      visiting.accept(child);
      try {
        StandaloneProject project = projects.apply(child);
        CompilationUnit unit = project.parse(source, StandaloneProject.unitName(child));
        for (ReflectionUsages.Usage usage : ReflectionUsages.in(unit, source, project)) {
          found.add(new Found(child, unit.getLineNumber(usage.offset()), usage.message()));
        }
      } catch (RuntimeException e) {
        LOG.log(Level.INFO, "GlassBox: cannot search " + child.getPath(), e);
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
