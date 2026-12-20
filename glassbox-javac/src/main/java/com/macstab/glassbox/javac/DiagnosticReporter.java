/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import javax.tools.Diagnostic.Kind;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.Trees;

/** Prints rule diagnostics through javac: one format and one severity mapping for every checker. */
final class DiagnosticReporter {

  private DiagnosticReporter() {}

  /**
   * Prints every diagnostic at a tree as {@code [GB0301] element: message}, as an error, a warning
   * or a note according to its effective severity.
   *
   * @param trees the javac trees
   * @param unit the compilation unit of the tree
   * @param at the tree the diagnostics are attached to
   * @param diagnostics the diagnostics to print
   */
  static void print(Trees trees, CompilationUnitTree unit, Tree at, Diagnostics diagnostics) {
    for (Diagnostic diagnostic : diagnostics.all()) {
      trees.printMessage(kind(diagnostic), diagnostic.format(), at, unit);
    }
  }

  /** The javac kind of a diagnostic's effective severity. */
  static Kind kind(Diagnostic diagnostic) {
    return switch (diagnostic.severity()) {
      case ERROR -> Kind.ERROR;
      case WARN -> Kind.WARNING;
      default -> Kind.NOTE;
    };
  }
}
