/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.project.FileOwnerQuery;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.jdt.fixes.TestUses;

/**
 * Counts the uses in tests of the members {@code @GlassBox} opens in a main file, for the glyph's
 * "N uses in tests", as Eclipse and VS Code show above them. The test sources are parsed with the
 * Eclipse compiler ({@link StandaloneProject}), with the main sources on their source path, so the
 * count needs neither a build nor NetBeans' index.
 */
final class TestUseCounter {

  /**
   * Parsed test files, replaced only when a file's size or last-modified time changes: ECJ-parsing
   * every test file on every run (every keystroke, through {@link OpenedAnnotations}) is the
   * expensive part this counting does, and most runs touch the same, unchanged test files.
   */
  private static final Map<FileObject, Cached> PARSED = new ConcurrentHashMap<>();

  private record Cached(long lastModified, long size, CompilationUnit unit) {}

  private TestUseCounter() {}

  /**
   * The marks with their uses in tests appended to the message ({@link TestUses#label}).
   *
   * @param file the main file
   * @param text its current text
   * @param opened its marks
   * @return the marks with counted messages
   */
  static List<DeclarationChecks.Opened> withUses(
      FileObject file, String text, List<DeclarationChecks.Opened> opened) {
    return withUses(file, text, opened, () -> false);
  }

  /**
   * As {@link #withUses(FileObject, String, List)}, abandoned early (returning {@code null}) once
   * {@code cancelled} answers {@code true}: a caller that runs this off the editor's parser task,
   * where {@code cancelled} is not already stale, should drop the result instead of displaying a
   * count that may no longer match the current text.
   */
  static @Nullable List<DeclarationChecks.Opened> withUses(
      FileObject file,
      String text,
      List<DeclarationChecks.Opened> opened,
      BooleanSupplier cancelled) {
    if (opened.isEmpty()) {
      return opened;
    }
    return withUses(
        file,
        text,
        opened,
        testRoots(file),
        ClassPath.getClassPath(file, ClassPath.SOURCE),
        ClassPath.getClassPath(file, ClassPath.COMPILE),
        cancelled);
  }

  /** As {@link #withUses(FileObject, String, List)}, with the test roots and classpaths given. */
  static List<DeclarationChecks.Opened> withUses(
      FileObject file,
      String text,
      List<DeclarationChecks.Opened> opened,
      List<FileObject> testRoots,
      @Nullable ClassPath mainSources,
      @Nullable ClassPath compile) {
    List<DeclarationChecks.Opened> result =
        withUses(file, text, opened, testRoots, mainSources, compile, () -> false);
    // Never cancelled: always completes.
    return result == null ? opened : result;
  }

  /** As {@link #withUses(FileObject, String, List, List, ClassPath, ClassPath)}, cancellable. */
  static @Nullable List<DeclarationChecks.Opened> withUses(
      FileObject file,
      String text,
      List<DeclarationChecks.Opened> opened,
      List<FileObject> testRoots,
      @Nullable ClassPath mainSources,
      @Nullable ClassPath compile,
      BooleanSupplier cancelled) {
    if (opened.isEmpty()) {
      return opened;
    }
    StandaloneProject main = new StandaloneProject(mainSources, compile);
    CompilationUnit mainUnit = main.parse(text, StandaloneProject.unitName(file));
    Map<DeclarationChecks.Opened, String> keys = new HashMap<>();
    Set<String> names = new LinkedHashSet<>();
    for (DeclarationChecks.Opened mark : opened) {
      String key = TestUses.keyAt(mainUnit, mark.start());
      if (key != null) {
        keys.put(mark, key);
        names.add(text.substring(mark.start(), mark.start() + mark.length()));
      }
    }
    Map<String, Integer> uses = new HashMap<>();
    if (!keys.isEmpty() && !testRoots.isEmpty()) {
      List<FileObject> sourceRoots = new ArrayList<>(testRoots);
      if (mainSources != null) {
        sourceRoots.addAll(List.of(mainSources.getRoots()));
      }
      StandaloneProject tests =
          new StandaloneProject(
              ClassPathSupport.createClassPath(sourceRoots.toArray(FileObject[]::new)), compile);
      Set<String> wanted = Set.copyOf(keys.values());
      for (FileObject root : testRoots) {
        for (FileObject test : javaFiles(root)) {
          if (cancelled.getAsBoolean()) {
            return null;
          }
          String source = textOf(test);
          // Only files that name an opened member at all are parsed.
          if (source != null && names.stream().anyMatch(source::contains)) {
            TestUses.count(parsed(tests, test, source), wanted)
                .forEach((key, count) -> uses.merge(key, count, Integer::sum));
          }
        }
      }
    }
    if (cancelled.getAsBoolean()) {
      return null;
    }
    List<DeclarationChecks.Opened> result = new ArrayList<>();
    for (DeclarationChecks.Opened mark : opened) {
      String key = keys.get(mark);
      result.add(
          key == null
              ? mark
              : new DeclarationChecks.Opened(
                  mark.start(),
                  mark.length(),
                  TestUses.label(mark.message(), uses.getOrDefault(key, 0))));
    }
    return result;
  }

  /** {@code test}, parsed with {@code tests}, reusing the cache while its file is unchanged. */
  private static CompilationUnit parsed(StandaloneProject tests, FileObject test, String source) {
    long lastModified = test.lastModified().getTime();
    long size = test.getSize();
    Cached cached = PARSED.get(test);
    if (cached != null && cached.lastModified() == lastModified && cached.size() == size) {
      return cached.unit();
    }
    CompilationUnit unit = tests.parse(source, StandaloneProject.unitName(test));
    PARSED.put(test, new Cached(lastModified, size, unit));
    return unit;
  }

  /**
   * The test source roots of the file's project: its Java source groups that hold test code, or,
   * without a project, the sibling folders of the main root ({@code src/test/java} next to {@code
   * src/main/java}).
   */
  static List<FileObject> testRoots(FileObject file) {
    List<FileObject> roots = new ArrayList<>();
    Project project = FileOwnerQuery.getOwner(file);
    Sources sources = project == null ? null : project.getLookup().lookup(Sources.class);
    if (sources != null) {
      for (SourceGroup group : sources.getSourceGroups("java")) {
        if (isTestRoot(group.getRootFolder())) {
          roots.add(group.getRootFolder());
        }
      }
      return roots;
    }
    ClassPath source = ClassPath.getClassPath(file, ClassPath.SOURCE);
    FileObject root = source == null ? null : source.findOwnerRoot(file);
    FileObject sets =
        root == null || root.getParent() == null ? null : root.getParent().getParent();
    if (sets != null) {
      for (FileObject set : sets.getChildren()) {
        FileObject java = set.getFileObject("java");
        if (java != null && java.isFolder() && isTestRoot(java)) {
          roots.add(java);
        }
      }
    }
    return roots;
  }

  private static boolean isTestRoot(FileObject root) {
    return TestCode.isTestFolder(root);
  }

  private static List<FileObject> javaFiles(FileObject root) {
    List<FileObject> result = new ArrayList<>();
    collect(root, result);
    return result;
  }

  private static void collect(FileObject folder, List<FileObject> result) {
    for (FileObject child : folder.getChildren()) {
      if (child.isFolder()) {
        collect(child, result);
      } else if ("java".equals(child.getExt())) {
        result.add(child);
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
