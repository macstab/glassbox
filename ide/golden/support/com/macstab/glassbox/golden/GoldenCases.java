/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.golden;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads {@code expected.txt} of a golden case: the findings every implementation must report, one
 * per line, {@code RULEID@file:line message}, the same text for javac, jdt-fixes, IntelliJ and
 * NetBeans. A line {@code n/a <implementation>: <reason>} says that one implementation does not
 * check the case at all.
 *
 * <p>One source for the tests of jdt-fixes, IntelliJ and NetBeans: each adds this directory to its
 * test sources, since the IntelliJ plugin is a build of its own and cannot share a test fixture
 * project.
 */
public final class GoldenCases {

  private GoldenCases() {}

  /**
   * The entries of one implementation's line.
   *
   * @param file the case's {@code expected.txt}
   * @param implementation {@code javac}, {@code jdt}, {@code intellij} or {@code netbeans}
   * @return the expected {@code RULEID@file:line message} entries, empty if it is {@code n/a}
   * @throws IOException if the file cannot be read
   */
  public static List<String> expected(Path file, String implementation) throws IOException {
    List<String> entries = new ArrayList<>();
    for (String line : Files.readAllLines(file)) {
      if (line.startsWith("n/a " + implementation + ":")) {
        return List.of();
      }
      if (!line.isBlank() && !line.startsWith("n/a ")) {
        entries.add(line.strip());
      }
    }
    return entries;
  }
}
