/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.queries.UnitTestForSourceQuery;
import org.netbeans.api.java.source.CompilationInfo;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.TestSources;

/**
 * Tells test code from main code: the build's policy ({@link Policy#testSourceRoots()}) if it names
 * test source directories, otherwise a source root below {@code src/} other than {@code src/main/},
 * the same rule the other agents use without a policy yet, or the project's own test roots.
 */
final class TestCode {

  private TestCode() {}

  /**
   * Tells whether a file is test code.
   *
   * @param info the parsed file
   * @return {@code true} if it is test code
   */
  static boolean isTestFile(CompilationInfo info) {
    FileObject file = info.getFileObject();
    return file != null && isTestFile(file);
  }

  /**
   * Tells whether a file is test code.
   *
   * @param file the file
   * @return {@code true} if it is test code
   */
  static boolean isTestFile(FileObject file) {
    return decide(file, file.getPath(), () -> inTestRoot(file));
  }

  /**
   * Tells whether a source folder holds test code: whether a file in it would be.
   *
   * @param folder the folder
   * @return {@code true} for a test source folder
   */
  static boolean isTestFolder(FileObject folder) {
    return decide(folder, folder.getPath() + "/Probe.java", () -> inTestRoot(folder));
  }

  /**
   * The build's policy is the truth: if it names test source directories, only they decide. Before
   * the first build, the project's own query ({@code UnitTestForSourceQuery}) may call a root test
   * code the {@code src/} layout does not.
   */
  private static boolean decide(FileObject file, String path, BooleanSupplier queryAnswer) {
    List<String> roots = policy(file).testSourceRoots();
    return isTest(file, path, roots) || (roots.isEmpty() && queryAnswer.getAsBoolean());
  }

  /**
   * The policy's rule on the path as NetBeans names it, or, if the file is reached through a
   * symbolic link, on the real path against the real directories: the build writes one spelling,
   * the IDE may use the other.
   */
  private static boolean isTest(FileObject file, String path, List<String> roots) {
    if (TestSources.isTest(path, roots)) {
      return true;
    }
    File local = FileUtil.toFile(file);
    if (local == null) {
      return false;
    }
    try {
      Path real = local.toPath().toRealPath();
      String suffix = path.substring(Math.min(path.length(), file.getPath().length()));
      List<String> realRoots = new ArrayList<>();
      for (String root : roots) {
        realRoots.add(realOrSame(root));
      }
      return TestSources.isTest(
          real.toString().replace(File.separatorChar, '/') + suffix, realRoots);
    } catch (IOException e) {
      return false;
    }
  }

  private static String realOrSame(String path) {
    try {
      return Path.of(path).toRealPath().toString().replace(File.separatorChar, '/');
    } catch (IOException | InvalidPathException e) {
      return path;
    }
  }

  /**
   * Whether the project's own query ({@code UnitTestForSourceQuery}) calls the file's root test.
   */
  private static boolean inTestRoot(FileObject file) {
    ClassPath source = ClassPath.getClassPath(file, ClassPath.SOURCE);
    FileObject root = source == null ? null : source.findOwnerRoot(file);
    return root != null && UnitTestForSourceQuery.findSources(root).length > 0;
  }

  /**
   * The GlassBox policy of the file's project, as the build wrote it, or the defaults.
   *
   * @param file a file of the project
   * @return the policy
   */
  static Policy policy(FileObject file) {
    File local = FileUtil.toFile(file);
    return local == null ? Policy.defaults() : PolicyFiles.near(local.toPath());
  }
}
