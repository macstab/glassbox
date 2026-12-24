/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.util.ArrayList;
import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;

/**
 * Validates {@code glassbox.suites}: every name must be a test source set of the project. The main
 * source set is not a suite (it is what the suites test), and a name without a source set is a typo
 * that would otherwise be ignored without a word.
 */
final class ConfiguredSuites {

  private ConfiguredSuites() {}

  /**
   * The configured suites, once they are all valid. Called when a value derived from them is
   * queried, after the build script configured the suites and every source set.
   *
   * @param suites the value of {@code glassbox.suites}
   * @param sourceSets the source sets of the project
   * @return {@code suites}
   * @throws GradleException naming every invalid entry
   */
  static List<String> validated(List<String> suites, SourceSetContainer sourceSets) {
    List<String> problems = new ArrayList<>();
    for (String suite : suites) {
      if (suite.equals(SourceSet.MAIN_SOURCE_SET_NAME)) {
        problems.add("\"main\" is the main source set, not a test suite");
      } else if (sourceSets.findByName(suite) == null) {
        problems.add("\"" + suite + "\" is not a source set");
      }
    }
    if (!problems.isEmpty()) {
      throw new GradleException(
          "GlassBox: suites "
              + String.join("; ", problems)
              + ". List only test source sets in glassbox { suites = ... }.");
    }
    return suites;
  }
}
