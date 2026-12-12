/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Objects;

/**
 * Where a finding is in the source code.
 *
 * @param file the source file, as the build prints it: an absolute path, so consoles and IDEs link
 *     it
 * @param line the line, starting at 1; {@code 0} if only the file is known
 */
public record SourceLocation(String file, long line) {

  /**
   * Creates a location.
   *
   * @param file the source file
   * @param line the line, {@code 0} if unknown
   */
  public SourceLocation {
    Objects.requireNonNull(file, "file");
    if (line < 0) {
      throw new IllegalArgumentException("line must not be negative: " + line);
    }
  }

  /**
   * Formats the location like javac does: {@code /src/com/acme/Calc.java:12}, or the file alone if
   * the line is unknown.
   *
   * @return the formatted location
   */
  @Override
  public String toString() {
    return line == 0 ? file : file + ":" + line;
  }
}
