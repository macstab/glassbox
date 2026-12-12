/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;

import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.source.CompilationInfo;
import org.openide.filesystems.FileObject;

/**
 * Whether a file belongs to a project that uses GlassBox: its annotations ({@code
 * glassbox-annotation}, {@code glassbox-api}) are on the classpath, as a library or, in a project
 * that builds them itself, as source. The fixes, hints and searches keep out of every other
 * project, where they could only be noise.
 */
final class GlassBoxProject {

  private static final List<String> ANNOTATIONS =
      List.of("com/macstab/glassbox/GlassBox", "com/macstab/glassbox/api/GlassBoxFor");

  private GlassBoxProject() {}

  /**
   * Tells whether a file is test code of a project that uses GlassBox.
   *
   * @param info the parsed file
   * @return {@code true} if the GlassBox hints apply to it
   */
  static boolean inTests(CompilationInfo info) {
    FileObject file = info.getFileObject();
    return file != null && TestCode.isTestFile(file) && uses(file);
  }

  /**
   * Tells whether a file belongs to a project that uses GlassBox.
   *
   * @param file a file or source root of the project
   * @return {@code true} if one of GlassBox's annotations is on its classpath
   */
  static boolean uses(FileObject file) {
    ClassPath compile = ClassPath.getClassPath(file, ClassPath.COMPILE);
    ClassPath source = ClassPath.getClassPath(file, ClassPath.SOURCE);
    for (String annotation : ANNOTATIONS) {
      if ((compile != null && compile.findResource(annotation + ".class") != null)
          || (source != null && declaredIn(source, annotation))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the source roots declare a type. A root that is not itself the package root but keeps
   * a conventional {@code src/main/java} below it (as {@code StandaloneProject} also accepts, for
   * a harness with one physical root) counts too.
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
