/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoverageWiringTest {

  /** Not JaCoCo execution data: translating it fails, so a test passes only if it is left alone. */
  private static final String NOT_EXECUTION_DATA = "not execution data";

  @TempDir Path dir;

  private Project project;
  private Task task;
  private Path opened;
  private Path original;

  @BeforeEach
  void project() throws IOException {
    project = ProjectBuilder.builder().withProjectDir(dir.toFile()).build();
    task = project.getTasks().register("test").get();
    original = Files.createDirectories(dir.resolve("classes"));
    opened = Files.createDirectories(dir.resolve("opened"));
    Files.write(original.resolve("A.class"), new byte[] {1});
    Files.write(opened.resolve("A.class"), new byte[] {2});
  }

  private CoverageWiring.TranslateCoverage translation(boolean active, File executionData) {
    return new CoverageWiring.TranslateCoverage(
        project.provider(() -> active),
        project.provider(() -> executionData),
        project.files(original),
        project.files(opened));
  }

  private Path executionData() throws IOException {
    return Files.writeString(dir.resolve("test.exec"), NOT_EXECUTION_DATA);
  }

  @Test
  void theDataOfATestTaskWithJacocoDisabledIsLeftAlone() throws IOException {
    Path exec = executionData();

    translation(false, exec.toFile()).execute(task);

    assertThat(exec).hasContent(NOT_EXECUTION_DATA);
  }

  @Test
  void aTestTaskWithoutAnExecutionDataFileOrWhoseFileIsMissingHasNothingToTranslate() {
    translation(true, null).execute(task);
    translation(true, dir.resolve("missing.exec").toFile()).execute(task);

    assertThat(dir.resolve("missing.exec")).doesNotExist();
  }

  @Test
  void withoutOpenedClassesTheDataStaysAsItIs() throws IOException {
    Path exec = executionData();

    new CoverageWiring.TranslateCoverage(
            project.provider(() -> true),
            project.provider(exec::toFile),
            project.files(original),
            project.files())
        .execute(task);

    assertThat(exec).hasContent(NOT_EXECUTION_DATA);
  }

  @Test
  void dataThatCannotBeTranslatedFailsTheTask() throws IOException {
    Path exec = executionData();

    assertThatThrownBy(() -> translation(true, exec.toFile()).execute(task))
        .isInstanceOf(GradleException.class)
        .hasMessageStartingWith("GlassBox: ");
  }
}
