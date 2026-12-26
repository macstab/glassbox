/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.api.project.FileOwnerQuery;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;

/**
 * Whether a file belongs to a project that uses GlassBox: its annotations ({@code
 * glassbox-annotation}, {@code glassbox-api}) are on the classpath of the file or of another source
 * root of its project, as a library or, in a project that builds them itself, as source. The fixes,
 * hints and searches keep out of every other project, where they could only be noise.
 */
final class GlassBoxProject {

  private static final List<String> ANNOTATIONS =
      List.of("com/macstab/glassbox/GlassBox", "com/macstab/glassbox/api/GlassBoxFor");

  /**
   * How often {@link #inTests} ran, for tests of the order of the checks (it is the costly one).
   */
  static final AtomicInteger inTestsChecks = new AtomicInteger();

  private GlassBoxProject() {}

  /**
   * Tells whether a file is test code of a project that uses GlassBox.
   *
   * @param info the parsed file
   * @return {@code true} if the GlassBox hints apply to it
   */
  static boolean inTests(CompilationInfo info) {
    inTestsChecks.incrementAndGet();
    FileObject file = info.getFileObject();
    return file != null && TestCode.isTestFile(file) && uses(file);
  }

  /**
   * Tells whether a file belongs to a project that uses GlassBox.
   *
   * @param file a file or source root of the project
   * @return {@code true} if one of GlassBox's annotations is on its classpath or on that of another
   *     source root of its project
   */
  static boolean uses(FileObject file) {
    return uses(file, GlassBoxProject::onClasspath, GlassBoxProject::projectRoots);
  }

  /**
   * The decision of {@link #uses(FileObject)}: Gradle gives the tests their own classpath, without
   * the compileOnly libraries of main, where glassbox-annotation usually is; so the other source
   * roots of the project count too.
   *
   * @param file a file or source root of the project
   * @param onClasspath whether GlassBox's annotations are on the classpath of a file or root
   * @param projectRoots the source roots of the project of a file, none without a project
   * @return {@code true} if the file or one of the roots of its project sees the annotations
   */
  static boolean uses(
      FileObject file,
      Predicate<FileObject> onClasspath,
      Function<FileObject, List<FileObject>> projectRoots) {
    return onClasspath.test(file) || projectRoots.apply(file).stream().anyMatch(onClasspath);
  }

  private static List<FileObject> projectRoots(FileObject file) {
    Project project = FileOwnerQuery.getOwner(file);
    return project == null ? List.of() : ReflectionUsageSearch.sourceRoots(project);
  }

  private static boolean onClasspath(FileObject file) {
    return onClasspath(
        ClassPath.getClassPath(file, ClassPath.COMPILE),
        ClassPath.getClassPath(file, ClassPath.SOURCE));
  }

  /**
   * Whether GlassBox's annotations are compiled on {@code compile} or declared in {@code source}.
   *
   * @param compile the compile classpath of a file, if it has one
   * @param source its source path, if it has one
   * @return {@code true} if one of the annotations is there
   */
  static boolean onClasspath(@Nullable ClassPath compile, @Nullable ClassPath source) {
    for (String annotation : ANNOTATIONS) {
      if ((compile != null && compile.findResource(annotation + ".class") != null)
          || (source != null && declaredIn(source, annotation))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the source roots declare a type. A root that is not itself the package root but keeps a
   * conventional {@code src/main/java} below it (as {@code StandaloneProject} also accepts, for a
   * harness with one physical root) counts too.
   */
  private static boolean declaredIn(ClassPath source, String type) {
    for (FileObject root : source.getRoots()) {
      for (String prefix : List.of("", "src/main/java/")) {
        if (root.getFileObject(prefix + type + ".java") != null) {
          return true;
        }
      }
    }
    return false;
  }
}
