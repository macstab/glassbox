/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.ArrayList;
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
    List<String> messages = new ArrayList<>();
    if (!findings.isEmpty()) {
      messages.add(
          "GlassBox: opened classes leaked into produced artifacts:\n  "
              + findings.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
    }
    if (!notChecked.isEmpty()) {
      messages.add(
          "GlassBox: artifacts not checked:\n  "
              + notChecked.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
    }
    if (messages.isEmpty()) {
      return;
    }
    // Both messages are built before either is logged or thrown, so a leak that fails the build
    // never hides a not-checked artifact reported in the same run, or the other way around.
    String message = String.join("\n", messages);
    if (fail && leaks.stream().anyMatch(d -> d.severity() == Severity.ERROR)) {
      throw new GradleException(message);
    }
    logger.warn(message);
  }
}
