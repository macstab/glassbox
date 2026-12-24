/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.function.Consumer;

import org.apache.maven.project.MavenProject;

import com.macstab.glassbox.rules.RuleId;

/**
 * The warnings for a check the POM or the command line turned off ({@code failOnLeak = false},
 * {@code allowGlassBoxInMain = true}). The build extension logs them for every build that runs
 * GlassBox, also one that never reaches {@code glassbox:verify} ({@code mvn package}); {@code
 * glassbox:verify} logs one only if nothing logged it for the project before, for example where
 * only its own execution turns the check off. Each warning appears once per project and build.
 */
final class DisabledChecks {

  /** {@code failOnLeak = false}. */
  static final String LEAK_CHECK =
      "GlassBox: ["
          + RuleId.GB0602
          + "] leak verification is disabled (glassbox.failOnLeak = false)";

  /** {@code allowGlassBoxInMain = true}. */
  static final String TEST_API_CHECK =
      "GlassBox: ["
          + RuleId.GB0212
          + "] the check that GlassBox's test API and engine stay out of the main code is"
          + " disabled (glassbox.allowGlassBoxInMain = true)";

  private static final String LOGGED = "com.macstab.glassbox.maven.logged.";

  private DisabledChecks() {}

  /**
   * Hands {@code warning} to {@code log} unless it was logged for this project already.
   *
   * @param project the project whose context remembers what was logged in this build
   * @param warning {@link #LEAK_CHECK} or {@link #TEST_API_CHECK}
   * @param log the logger to warn with
   */
  static void warnOnce(MavenProject project, String warning, Consumer<String> log) {
    String key = LOGGED + warning;
    if (project.getContextValue(key) == null) {
      project.setContextValue(key, Boolean.TRUE);
      log.accept(warning);
    }
  }
}
