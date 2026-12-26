/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * The lines of a source text, found once, so that each use in it asks for its line without scanning
 * or copying the text. A line ends at {@code \n}, {@code \r} or {@code \r\n}.
 */
final class SourceLines {

  private final String source;
  private final int[] starts;

  /**
   * Finds the lines of a source text.
   *
   * @param source the text of a compilation unit
   */
  SourceLines(String source) {
    this.source = source;
    IntStream.Builder found = IntStream.builder().add(0);
    for (int i = 0; i < source.length(); i++) {
      char c = source.charAt(i);
      if (c == '\r' && i + 1 < source.length() && source.charAt(i + 1) == '\n') {
        i++;
      } else if (c != '\r' && c != '\n') {
        continue;
      }
      found.add(i + 1);
    }
    starts = found.build().toArray();
  }

  /**
   * The line an offset is on.
   *
   * @param offset a character offset in the text; one before the start counts as the start
   * @return the 1-based number of the line
   */
  int lineAt(int offset) {
    int found = Arrays.binarySearch(starts, Math.max(offset, 0));
    return found >= 0 ? found + 1 : -found - 1;
  }

  /**
   * The text of a line.
   *
   * @param line the 1-based number of the line, as {@link #lineAt} returns it
   * @return the line without its delimiter and surrounding blanks
   */
  String text(int line) {
    int end = line < starts.length ? starts[line] : source.length();
    return source.substring(starts[line - 1], end).strip();
  }
}
