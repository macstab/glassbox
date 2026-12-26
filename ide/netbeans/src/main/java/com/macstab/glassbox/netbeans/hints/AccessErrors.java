/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;
import java.util.Set;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

import org.netbeans.api.java.source.CompilationInfo;

import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Scope;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

/**
 * Tells whether javac reported a "not accessible" error that overlaps a span: the exact diagnostics
 * a quick fix on the error would see. A member or a nested/package type use {@code
 * compiler.err.report.access} or {@code compiler.err.not.def.*}; a constructor use, when the only
 * overload of the right arity is inaccessible, reports {@code compiler.err.cant.apply.symbol(s)}
 * instead; its message depends on the language, so the constructors themselves are checked.
 */
final class AccessErrors {

  private static final Set<String> CODES =
      Set.of(
          "compiler.err.report.access",
          "compiler.err.not.def.public.cant.access",
          "compiler.err.not.def.access.class.intf.cant.access",
          "compiler.err.not.def.public");

  private AccessErrors() {}

  /**
   * Tells whether an access error overlaps a span of the file.
   *
   * @param info the parsed file
   * @param path the tree the span belongs to
   * @param start the span's start, inclusive
   * @param end the span's end, exclusive
   * @return {@code true} if such a diagnostic overlaps
   */
  @SuppressWarnings("rawtypes")
  static boolean at(CompilationInfo info, TreePath path, long start, long end) {
    List<Diagnostic> diagnostics = info.getDiagnostics();
    for (Diagnostic diagnostic : diagnostics) {
      if (diagnostic.getKind() != Diagnostic.Kind.ERROR) {
        continue;
      }
      long diagnosticStart = diagnostic.getStartPosition();
      long diagnosticEnd = diagnostic.getEndPosition();
      if (diagnosticEnd <= start || diagnosticStart >= end) {
        continue;
      }
      String code = diagnostic.getCode();
      if (CODES.contains(code)) {
        return true;
      }
      if (("compiler.err.cant.apply.symbol".equals(code)
              || "compiler.err.cant.apply.symbols".equals(code))
          && onlyInaccessibleConstructorFits(info, path)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the tree is a {@code new} whose arguments fit the arity of an inaccessible constructor
   * and of no accessible one.
   */
  private static boolean onlyInaccessibleConstructorFits(CompilationInfo info, TreePath path) {
    // The type test always holds today: javac resolves the identifier of a new expression to a
    // class
    // symbol, even an error one; kept as the pattern match's guard.
    if (!(path.getLeaf() instanceof NewClassTree newClass)
        || !(info.getTrees().getElement(new TreePath(path, newClass.getIdentifier()))
            instanceof TypeElement type)) {
      return false;
    }
    Trees trees = info.getTrees();
    Scope scope = trees.getScope(path);
    boolean inaccessible = false;
    for (ExecutableElement constructor : ElementFilter.constructorsIn(type.getEnclosedElements())) {
      if (constructor.getParameters().size() != newClass.getArguments().size()) {
        continue;
      }
      if (trees.isAccessible(scope, constructor, (DeclaredType) type.asType())) {
        return false;
      }
      inaccessible = true;
    }
    return inaccessible;
  }
}
