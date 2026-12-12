/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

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
 * The result of a transformation.
 *
 * <p>If {@link #hasErrors()} is {@code true}, no output was written.
 *
 * @param widenings every element whose access was widened, ordered by element
 * @param diagnostics every finding, ordered by element and rule
 * @param stats counts of the processed files
 * @param opened every opened element, for the javac plugin ({@link OpenedElements#toJson()})
 * @param durationNanos wall-clock time of the transformation; not part of {@link #toJson()}
 */
public record Report(
    List<Widening> widenings,
    List<Diagnostic> diagnostics,
    Stats stats,
    OpenedElements opened,
    long durationNanos) {

  /** Version of the JSON format written by {@link #toJson()}. */
  public static final int JSON_FORMAT = 1;

  /**
   * Counts of the processed files.
   *
   * @param classes class files read
   * @param rewritten class files written with changed access flags
   * @param copied files copied byte for byte, including resources
   */
  public record Stats(int classes, int rewritten, int copied) {}

  /**
   * Creates a report, copying and ordering the lists.
   *
   * @param widenings the widenings
   * @param diagnostics the diagnostics
   * @param stats the counts
   * @param opened the opened elements
   * @param durationNanos the duration
   */
  public Report {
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
   * Writes the report as deterministic JSON. A finding with a source location carries {@code file}
   * and {@code line}; a {@code line} of {@code 0} means no line is known, only the file.
   *
   * @return the JSON document
   */
  public String toJson() {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", JSON_FORMAT);
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("classes", stats.classes());
    summary.put("rewritten", stats.rewritten());
    summary.put("copied", stats.copied());
    summary.put("widened", widenings.size());
    summary.put("errors", diagnostics(Severity.ERROR).size());
    summary.put("warnings", diagnostics(Severity.WARN).size());
    root.put("summary", summary);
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
