/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

/** Computes the {@code line:col-line:col} span {@code ErrorDescriptionFactory.forTree} reports. */
final class Positions {

  private Positions() {}

  /**
   * The exact span of a marker's first occurrence in the source, 0-indexed, matching the hint
   * engine's own position format.
   *
   * @param source the source text
   * @param marker the exact text of the triggering tree (for example {@code "calc.state"})
   * @return {@code "line:col-line:col"}
   */
  static String span(String source, String marker) {
    int start = source.indexOf(marker);
    if (start < 0) {
      throw new AssertionError("marker not found: " + marker);
    }
    return at(source, start) + "-" + at(source, start + marker.length());
  }

  private static String at(String source, int offset) {
    int line = 0;
    int col = 0;
    for (int i = 0; i < offset; i++) {
      if (source.charAt(i) == '\n') {
        line++;
        col = 0;
      } else {
        col++;
      }
    }
    return line + ":" + col;
  }
}
