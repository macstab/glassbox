/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import org.netbeans.api.java.source.CompilationInfo;
import org.openide.filesystems.FileObject;

/**
 * Tells test code from main code: a source root below {@code src/} other than {@code src/main/},
 * the same rule the agents use.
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
    String path = file.getPath().replace('\\', '/');
    int src = path.lastIndexOf("/src/");
    if (src < 0) {
      return false;
    }
    String afterSrc = path.substring(src + "/src/".length());
    return !afterSrc.equals("main") && !afterSrc.startsWith("main/");
  }
}
