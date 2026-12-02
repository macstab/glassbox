/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.tools.Diagnostic;

import org.netbeans.api.java.source.CompilationInfo;

/**
 * Tells whether javac reported a "not accessible" error that overlaps a span: the exact diagnostics
 * a quick fix on the error would see. A member or a nested/package type use {@code
 * compiler.err.report.access} or {@code compiler.err.not.def.*}; a constructor use, when the only
 * overload of the right arity is inaccessible, reports {@code compiler.err.cant.apply.symbol(s)}
 * instead, with the reason spelled out in the message.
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
   * @param start the span's start, inclusive
   * @param end the span's end, exclusive
   * @return {@code true} if such a diagnostic overlaps
   */
  @SuppressWarnings("rawtypes")
  static boolean at(CompilationInfo info, long start, long end) {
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
          && mentionsAccess(diagnostic.getMessage(null))) {
        return true;
      }
    }
    return false;
  }

  private static boolean mentionsAccess(String message) {
    String lower = message == null ? "" : message.toLowerCase(Locale.ROOT);
    return lower.contains("access in") || lower.contains("is not public");
  }
}
