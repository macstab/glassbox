/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.List;
import java.util.Set;

import org.apache.maven.execution.MavenSession;

/**
 * What the goals of the build request, as far as the checks of {@link GlassBoxExtension} need it:
 * whether the build can compile tests, and whether it can produce an archive. Only
 * default-lifecycle phases are recognised, by name; a direct plugin goal (for example {@code
 * jar:jar}) is deliberately not: matching that would need a maintained list of every packaging
 * plugin's goals, for a path real builds rarely take alone.
 *
 * <p>Maven 4's phase names are known too: the aggregates {@code all} (tests and packaging) and
 * {@code build} (4.0.0-rc-7: sources, resources, compile, ready, package: it builds the archive,
 * but compiles no tests), {@code unit-test}, and the selectors {@code before:}, {@code after:} and
 * {@code at:}, which name the phase they select (the selector is dropped). Maven 4 (4.0.0-rc-7)
 * runs the packaging for {@code prepare-package} and {@code before:package} too, which Maven 3 does
 * not.
 */
final class RequestedPhases {

  /**
   * Phases at or after {@code package}, where an archive could first be produced; everything before
   * it never produces one. Naming one of them does not mean {@code verify} runs: {@code package}
   * and {@code integration-test} stop before it.
   */
  private static final Set<String> PACKAGE_OR_LATER =
      Set.of(
          "all",
          "build",
          "package",
          "pre-integration-test",
          "integration-test",
          "post-integration-test",
          "verify",
          "install",
          "deploy");

  /**
   * Phases at or after {@code test-compile}, the first one that needs the opened classes {@code
   * glassbox:transform} builds at {@code process-classes}.
   */
  private static final Set<String> TEST_COMPILE_OR_LATER =
      Set.of(
          "all",
          "unit-test",
          "test-compile",
          "process-test-classes",
          "test",
          "prepare-package",
          "package",
          "pre-integration-test",
          "integration-test",
          "post-integration-test",
          "verify",
          "install",
          "deploy");

  /**
   * Phases that run Failsafe's tests under Maven 4's concurrent builder, the only one that asks.
   * Not {@code install} and {@code deploy}: there (4.0.0-rc-7) they are children of {@code
   * after:package}, not of {@code verify}, so the default-bound Failsafe never runs.
   */
  private static final Set<String> INTEGRATION_TEST_OR_LATER =
      Set.of("all", "integration-test", "post-integration-test", "verify");

  /** Selectors Maven 4 puts before a phase name. */
  private static final List<String> SELECTORS = List.of("before:", "after:", "at:");

  private final List<String> phases;

  private RequestedPhases(List<String> goals) {
    this.phases = goals.stream().map(RequestedPhases::phase).toList();
  }

  /**
   * @return the phases the session requests; with no goals, those of the top-level project's {@code
   *     defaultGoal}, which Maven applies itself only after the extension hooks have run
   */
  static RequestedPhases of(MavenSession session) {
    List<String> goals = session.getGoals();
    if (goals.isEmpty()) {
      String defaultGoal = session.getTopLevelProject().getDefaultGoal();
      goals = defaultGoal == null ? List.of() : List.of(defaultGoal.trim().split("\\s+"));
    }
    return new RequestedPhases(goals);
  }

  /**
   * @return whether the goals could build an archive
   */
  boolean mayBuildArchive(boolean maven4) {
    return phases.stream()
        .anyMatch(phase ->
            PACKAGE_OR_LATER.contains(phase) || (maven4 && phase.equals("prepare-package")));
  }

  /**
   * @return whether the goals could compile tests
   */
  boolean mayCompileTests() {
    return phases.stream().anyMatch(TEST_COMPILE_OR_LATER::contains);
  }

  /**
   * @return whether the goals could run the integration tests
   */
  boolean mayRunIntegrationTests() {
    return phases.stream().anyMatch(INTEGRATION_TEST_OR_LATER::contains);
  }

  private static String phase(String goal) {
    for (String selector : SELECTORS) {
      if (goal.startsWith(selector)) {
        return goal.substring(selector.length());
      }
    }
    return goal;
  }
}
