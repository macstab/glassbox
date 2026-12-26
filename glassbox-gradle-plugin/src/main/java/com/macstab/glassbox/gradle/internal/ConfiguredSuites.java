/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.logging.Logger;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;

/**
 * Reads {@code glassbox.suites} for one project. The main source set is not a suite (it is what the
 * suites test) and fails the build. A name that is not a source set of the project is ignored with
 * a warning, once per project and name: a multi-project build sets the same suites for every
 * subproject, also for one without, say, an {@code integrationTest} source set.
 */
public final class ConfiguredSuites {

  private final SourceSetContainer sourceSets;
  private final Logger logger;
  private final String projectPath;
  private final Set<String> warned = ConcurrentHashMap.newKeySet();

  /**
   * @param project the project
   * @param sourceSets its source sets
   */
  public ConfiguredSuites(Project project, SourceSetContainer sourceSets) {
    this.sourceSets = sourceSets;
    this.logger = project.getLogger();
    this.projectPath = project.getPath();
  }

  /**
   * The configured suites that are source sets of the project. Called when a value derived from
   * them is queried, after the build script configured the suites and every source set.
   *
   * @param suites the value of {@code glassbox.suites}
   * @return {@code suites} without the names that are not source sets
   * @throws GradleException if {@code suites} names the main source set
   */
  List<String> existing(List<String> suites) {
    if (suites.contains(SourceSet.MAIN_SOURCE_SET_NAME)) {
      throw new GradleException(
          "GlassBox: suites \"main\" is the main source set, not a test suite."
              + " List only test source sets in glassbox { suites = ... }.");
    }
    return suites.stream().filter(this::isSourceSet).toList();
  }

  private boolean isSourceSet(String suite) {
    if (sourceSets.findByName(suite) != null) {
      return true;
    }
    if (warned.add(suite)) {
      logger.warn(
          "GlassBox: suite \"{}\" is not a source set of project '{}' and is ignored",
          suite,
          projectPath);
    }
    return false;
  }
}
