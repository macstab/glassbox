/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.List;
import java.util.stream.Collectors;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * Turns {@link Diagnostic}s found by {@code LeakVerifier} (and {@code TestApiVerifier}) into a
 * build failure or a warning, the same way for {@code verifyGlassBoxNoLeak} and for the self-check
 * every archive task runs on its own output.
 */
final class LeakReporting {

  private LeakReporting() {}

  /**
   * Fails the build (an error present and {@code fail}) or logs a warning for every leak and every
   * artifact not checked.
   *
   * @param logger the task's logger
   * @param fail whether an error fails the build ({@code glassbox.failOnLeak})
   * @param leaks the findings, in any order
   */
  static void reportOrFail(Logger logger, boolean fail, List<Diagnostic> leaks) {
    // GB0603 (an artifact not checked) is not a leak: it gets its own header, so a result that
    // holds only GB0603 never reads as "opened classes leaked" when none did.
    List<Diagnostic> findings = leaks.stream().filter(d -> d.rule() != RuleId.GB0603).toList();
    List<Diagnostic> notChecked = leaks.stream().filter(d -> d.rule() == RuleId.GB0603).toList();
    if (!findings.isEmpty()) {
      String message =
          "GlassBox: opened classes leaked into produced artifacts:\n  "
              + findings.stream().map(Diagnostic::format).collect(Collectors.joining("\n  "));
      boolean errors = findings.stream().anyMatch(d -> d.severity() == Severity.ERROR);
      if (fail && errors) {
        throw new GradleException(message);
      }
      logger.warn(message);
    }
    if (!notChecked.isEmpty()) {
      String message =
          "GlassBox: artifacts not checked:\n  "
              + notChecked.stream().map(Diagnostic::format).collect(Collectors.joining("\n  "));
      boolean errors = notChecked.stream().anyMatch(d -> d.severity() == Severity.ERROR);
      if (fail && errors) {
        throw new GradleException(message);
      }
      logger.warn(message);
    }
  }
}
