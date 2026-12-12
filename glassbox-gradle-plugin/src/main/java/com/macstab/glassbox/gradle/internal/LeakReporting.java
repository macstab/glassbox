/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;

import com.macstab.glassbox.core.LeakOutcome;
import com.macstab.glassbox.rules.Diagnostic;

/**
 * Turns {@link Diagnostic}s found by {@code LeakVerifier} (and {@code TestApiVerifier}) into a
 * build failure or a warning, the same way for {@code verifyGlassBoxNoLeak} and for the self-check
 * every archive task runs on its own output.
 */
public final class LeakReporting {

  private LeakReporting() {}

  /**
   * Fails the build or logs a warning for every finding, as {@link LeakOutcome} decides: a leak
   * fails while {@code failOnLeak} is set, a test API or engine in the main code (GB0212) fails
   * regardless of it.
   *
   * @param logger the task's logger
   * @param fail whether a leak fails the build ({@code glassbox.failOnLeak})
   * @param leaks the findings, with those of the test API check, in any order
   */
  public static void reportOrFail(Logger logger, boolean fail, List<Diagnostic> leaks) {
    LeakOutcome outcome = LeakOutcome.of(leaks, fail);
    if (outcome.messages().isEmpty()) {
      return;
    }
    // All messages are built before any is logged or thrown, so a leak that fails the build
    // never hides a not-checked artifact reported in the same run, or the other way around.
    String message = String.join("\n", outcome.messages());
    if (outcome.fails()) {
      throw new GradleException(message);
    }
    logger.warn(message);
  }
}
