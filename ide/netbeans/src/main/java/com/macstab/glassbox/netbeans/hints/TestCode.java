/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;

import org.netbeans.api.java.source.CompilationInfo;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.TestSources;

/**
 * Tells test code from main code: the build's policy ({@link Policy#testSourceRoots()}) if it names
 * test source directories, otherwise a source root below {@code src/} other than {@code src/main/},
 * the same rule the other agents use without a policy yet.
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
    return TestSources.isTest(file.getPath(), policy(file).testSourceRoots());
  }

  /**
   * Tells whether a source folder holds test code: whether a file in it would be.
   *
   * @param folder the folder
   * @return {@code true} for a test source folder
   */
  static boolean isTestFolder(FileObject folder) {
    return TestSources.isTest(folder.getPath() + "/Probe.java", policy(folder).testSourceRoots());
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
