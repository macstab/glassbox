/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.UncheckedIOException;
import java.util.Map;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.ClasspathNormalizer;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.testing.Test;
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension;

import com.macstab.glassbox.core.CoverageTranslator;

/**
 * With the {@code jacoco} plugin, translates the execution data of every configured suite's test
 * task to the original classes, right after the tests ran ({@link CoverageTranslator}): JaCoCo
 * identifies classes by a checksum of their bytes, and the tests ran on the opened classes. Every
 * report then reads the main classes: {@code jacoco<Suite>Report}, {@code
 * jacoco<Suite>CoverageVerification}, {@code jacoco-report-aggregation}, custom {@code
 * JacocoReport} tasks, Sonar and IDEs.
 *
 * <p>The translation is the last action of the test task, so a test task restored from the build
 * cache already holds the translated data. It does not run when tests fail: a report built anyway
 * ({@code --continue}) shows the classes opened in that run as not covered.
 */
final class CoverageWiring {

  private CoverageWiring() {}

  static void wire(
      Project project,
      GlassBoxExtension extension,
      SourceSetContainer sourceSets,
      SourceSet main,
      Provider<Directory> opened,
      Provider<Directory> buildDir) {
    project
        .getTasks()
        .withType(Test.class)
        .configureEach(task -> {
          SourceSet suite = sourceSets.findByName(task.getName());
          JacocoTaskExtension jacoco = task.getExtensions().findByType(JacocoTaskExtension.class);
          if (suite == null || jacoco == null) {
            return;
          }
          String name = suite.getName();
          Provider<Directory> libraries = buildDir.map(dir -> dir.dir("libraries/" + name));
          FileCollection originals =
              project.files(
                  main.getOutput().getClassesDirs(), libraries.map(dir -> dir.dir("original")));
          // The translation maps the opened class ids to these originals, so they are an input of
          // the test task: when only an original changes (the opened bytes stay the same), a task
          // that stayed UP-TO-DATE or came from the cache would keep data translated to the old id.
          task.getInputs()
              .files(originals)
              .withPropertyName("glassboxCoverageOriginals")
              .withNormalizer(ClasspathNormalizer.class);
          task.doLast(
              new TranslateCoverage(
                  extension
                      .getSuites()
                      .map(suites -> suites.contains(name))
                      .zip(project.provider(jacoco::isEnabled), (active, on) -> active && on),
                  project.provider(jacoco::getDestinationFile),
                  originals,
                  project.files(opened, libraries.map(dir -> dir.dir("opened")))));
        });
  }

  /** The last action of a test task; a class, so the configuration cache can store it. */
  private static final class TranslateCoverage implements Action<Task> {

    private final Provider<Boolean> active;
    private final Provider<File> executionData;
    private final FileCollection originals;
    private final FileCollection opened;

    TranslateCoverage(
        Provider<Boolean> active,
        Provider<File> executionData,
        FileCollection originals,
        FileCollection opened) {
      this.active = active;
      this.executionData = executionData;
      this.originals = originals;
      this.opened = opened;
    }

    @Override
    public void execute(Task task) {
      File file = executionData.getOrNull();
      if (!active.get() || file == null || !file.isFile()) {
        return;
      }
      try {
        Map<Long, Long> ids =
            CoverageTranslator.classIds(
                originals.getFiles().stream().map(File::toPath).toList(),
                opened.getFiles().stream().map(File::toPath).toList());
        int translated = CoverageTranslator.translate(file.toPath(), ids);
        if (translated > 0) {
          task.getLogger()
              .info(
                  "GlassBox: translated {} class id(s) in {} to the original classes",
                  translated,
                  file);
        }
      } catch (UncheckedIOException e) {
        throw new GradleException("GlassBox: " + e.getMessage(), e);
      }
    }
  }
}
