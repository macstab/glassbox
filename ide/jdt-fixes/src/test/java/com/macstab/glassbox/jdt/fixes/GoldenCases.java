/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Reads {@code expected.txt} of a golden case: one line per implementation ({@code javac:}, {@code
 * jdt:}, {@code intellij:}), listing {@code RULEID@file:line} entries, or {@code n/a: <reason>}
 * where the implementation does not check the rule at all.
 */
final class GoldenCases {

  private GoldenCases() {}

  /**
   * The entries of one implementation's line.
   *
   * @param file the case's {@code expected.txt}
   * @param implementation {@code javac}, {@code jdt} or {@code intellij}
   * @return the expected {@code RULEID@file:line} entries, empty if the line is {@code n/a}
   */
  static List<String> expected(Path file, String implementation) throws IOException {
    for (String line : Files.readAllLines(file)) {
      int colon = line.indexOf(':');
      if (colon < 0 || !line.substring(0, colon).strip().equals(implementation)) {
        continue;
      }
      String rest = line.substring(colon + 1).strip();
      return rest.startsWith("n/a") ? List.of() : List.of(rest.split("\\s+"));
    }
    throw new AssertionError("no '" + implementation + ":' line in " + file);
  }
}
