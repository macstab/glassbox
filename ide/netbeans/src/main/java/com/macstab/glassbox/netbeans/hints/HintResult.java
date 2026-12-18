/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Map;

import org.openide.filesystems.FileObject;

/**
 * What a hint found: the fix's label and the new text of every file it touches, already computed
 * (by {@code glassbox-jdt-fixes}). Package-visible so tests can call {@code OpenForTests.compute} /
 * {@code ReflectionHint.compute} directly and run the fix through a real {@code JavaSource},
 * without needing a {@code HintContext} (which only the hints engine can build).
 *
 * @param label the fix's (and the warning's) text
 * @param newTexts the new text by file
 * @param caret the offset in the new text of the file the hint ran in where the caret goes (the
 *     empty reason of a new declaration), or -1 for none
 */
record HintResult(String label, Map<FileObject, String> newTexts, int caret) {

  /** A result without a place for the caret. */
  HintResult(String label, Map<FileObject, String> newTexts) {
    this(label, newTexts, -1);
  }
}
