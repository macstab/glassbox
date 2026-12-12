/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.testing.Test;

import com.macstab.glassbox.gradle.GlassBoxExtension;

/**
 * Finds the configured suite a test task runs. A test task of a suite is named like its source set
 * ({@code test}, {@code integrationTest}); any other test task ({@code tasks.register<Test>
 * ("testJdk17")}, an extra {@code jvm-test-suite} target) is associated by the class directories it
 * executes, which are only final once the build is configured.
 */
final class TestTaskSuites {

  private TestTaskSuites() {}

  /**
   * The configured suite whose classes the task runs.
   *
   * @throws GradleException if it runs the classes of more than one configured suite
   */
  static Optional<SourceSet> configuredSuite(
      Test task, SourceSetContainer sourceSets, GlassBoxExtension extension) {
    List<String> configured = extension.getSuites().get();
    SourceSet named = sourceSets.findByName(task.getName());
    if (named != null) {
      return configured.contains(named.getName()) ? Optional.of(named) : Optional.empty();
    }
    Set<File> classes = task.getTestClassesDirs().getFiles();
    List<SourceSet> matching = new ArrayList<>();
    for (SourceSet sourceSet : sourceSets) {
      if (!sourceSet.getName().equals(SourceSet.MAIN_SOURCE_SET_NAME)
          && configured.contains(sourceSet.getName())
          && sourceSet.getOutput().getClassesDirs().getFiles().stream()
              .anyMatch(classes::contains)) {
        matching.add(sourceSet);
      }
    }
    if (matching.size() > 1) {
      throw new GradleException(
          "GlassBox: the test task "
              + task.getName()
              + " runs the classes of more than one suite ("
              + String.join(", ", matching.stream().map(SourceSet::getName).toList())
              + "); give every suite its own test task.");
    }
    return matching.stream().findFirst();
  }

  /**
   * Calls {@code action} for every test task that is part of the task graph and runs a configured
   * suite, once the graph is final: then the suite, the class directories and the classpath of the
   * task are, whatever order the build script configured them in.
   */
  static void whenScheduled(
      Project project,
      SourceSetContainer sourceSets,
      GlassBoxExtension extension,
      BiConsumer<Test, SourceSet> action) {
    List<Test> tasks = new ArrayList<>();
    project.getTasks().withType(Test.class).configureEach(tasks::add);
    project
        .getGradle()
        .getTaskGraph()
        .whenReady(graph -> {
          for (Test task : tasks) {
            if (graph.hasTask(task)) {
              configuredSuite(task, sourceSets, extension)
                  .ifPresent(suite -> action.accept(task, suite));
            }
          }
        });
  }
}
