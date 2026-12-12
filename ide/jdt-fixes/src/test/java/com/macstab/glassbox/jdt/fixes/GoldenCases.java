/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads {@code expected.txt} of a golden case: the findings every implementation must report, one
 * per line, {@code RULEID@file:line message}, the same text for javac, jdt-fixes and IntelliJ. A
 * line {@code n/a <implementation>: <reason>} says that one implementation does not check the case
 * at all.
 */
final class GoldenCases {

  private GoldenCases() {}

  /**
   * The entries of one implementation's line.
   *
   * @param file the case's {@code expected.txt}
   * @param implementation {@code javac}, {@code jdt} or {@code intellij}
   * @return the expected {@code RULEID@file:line message} entries, empty if it is {@code n/a}
   */
  static List<String> expected(Path file, String implementation) throws IOException {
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
