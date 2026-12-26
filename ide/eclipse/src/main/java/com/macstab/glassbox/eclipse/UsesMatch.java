/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.resources.IFile;
import org.eclipse.search.ui.text.Match;

/**
 * A use of an opened member in a test file, with the line it is on for the Search view.
 *
 * @see UsesSearchQuery
 */
final class UsesMatch extends Match {

  private final int line;
  private final String text;

  /**
   * Creates the match.
   *
   * @param file the test file
   * @param offset where the use starts in the file
   * @param length the length of the use
   * @param line the 1-based line of the use
   * @param text the text of that line, without surrounding blanks
   */
  UsesMatch(IFile file, int offset, int length, int line, String text) {
    super(file, offset, length);
    this.line = line;
    this.text = text;
  }

  /** The 1-based line of the use. */
  int line() {
    return line;
  }

  /** The text of the line, without surrounding blanks. */
  String text() {
    return text;
  }
}
