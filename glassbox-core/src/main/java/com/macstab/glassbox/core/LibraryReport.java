/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Json;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.SourceLocation;

/**
 * The result of {@link LibraryTransformer}.
 *
 * <p>If {@link #hasErrors()} is {@code true}, no output was written.
 *
 * @param replacements the classpath entries the tests use in place of the originals
 * @param widenings every element whose access was widened, ordered by element
 * @param diagnostics every finding, ordered by element and rule
 * @param opened every opened element, for the javac plugin
 * @param durationNanos wall-clock time; not part of {@link #toJson()}
 */
public record LibraryReport(
    List<Replacement> replacements,
    List<Widening> widenings,
    List<Diagnostic> diagnostics,
    OpenedElements opened,
    long durationNanos) {

  /**
   * One classpath entry and its opened copy.
   *
   * @param original the entry on the classpath
   * @param copy the opened copy below the output directory
   */
  public record Replacement(Path original, Path copy) {}

  /**
   * Creates a report, copying and ordering the lists.
   *
   * @param replacements the replaced entries
   * @param widenings the widenings
   * @param diagnostics the diagnostics
   * @param opened the opened elements
   * @param durationNanos the duration
   */
  public LibraryReport {
    replacements = List.copyOf(replacements);
    widenings = widenings.stream().sorted(Widening.ORDER).toList();
    diagnostics = diagnostics.stream().sorted(Diagnostic.ORDER).toList();
  }

  /**
   * Tells whether an error was found.
   *
   * @return {@code true} if a diagnostic has severity {@link Severity#ERROR}
   */
  public boolean hasErrors() {
    return diagnostics.stream().anyMatch(d -> d.severity() == Severity.ERROR);
  }

  /**
   * Returns the diagnostics with the given severity.
   *
   * @param severity the severity
   * @return the matching diagnostics
   */
  public List<Diagnostic> diagnostics(Severity severity) {
    return diagnostics.stream().filter(d -> d.severity() == severity).toList();
  }

  /**
   * Writes the report as deterministic JSON. Replaced entries are named by file name only, so the
   * report does not depend on where the build runs. A finding with a source location carries {@code
   * file} and {@code line}; a {@code line} of {@code 0} means no line is known, only the file.
   *
   * @return the JSON document
   */
  public String toJson() {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", Report.JSON_FORMAT);
    root.put(
        "replaced",
        replacements.stream()
            .map(r -> r.original().getFileName() + " -> " + r.copy().getFileName())
            .toList());
    List<Object> widened = new ArrayList<>();
    for (Widening widening : widenings) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("element", widening.element());
      entry.put("kind", widening.kind().name());
      entry.put("from", widening.from().keyword());
      entry.put("to", widening.to().keyword());
      entry.put("origin", widening.origin());
      entry.put("reason", widening.reason());
      widened.add(entry);
    }
    root.put("widenings", widened);
    List<Object> findings = new ArrayList<>();
    for (Diagnostic diagnostic : diagnostics) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("rule", diagnostic.rule().name());
      entry.put("severity", diagnostic.severity().name());
      entry.put("element", diagnostic.element());
      entry.put("message", diagnostic.message());
      SourceLocation location = diagnostic.location();
      if (location != null) {
        entry.put("file", location.file());
        entry.put("line", location.line());
      }
      findings.add(entry);
    }
    root.put("diagnostics", findings);
    return Json.write(root);
  }
}
