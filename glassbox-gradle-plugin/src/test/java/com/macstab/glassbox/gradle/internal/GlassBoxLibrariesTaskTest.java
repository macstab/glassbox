/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlassBoxLibrariesTaskTest {

  @TempDir Path dir;

  @Test
  void anUnreadableTestSourcesSnapshotFailsBeforeTheFingerprintIsWritten() throws IOException {
    Project project = ProjectBuilder.builder().withProjectDir(dir.toFile()).build();
    GlassBoxLibrariesTask task =
        project.getTasks().register("glassboxLibrariesTest", GlassBoxLibrariesTask.class).get();
    task.getDeclarationsFile()
        .set(Files.writeString(dir.resolve("declarations.json"), "{\"format\": 1}").toFile());
    task.getPolicyFile().set(Files.writeString(dir.resolve("policy.json"), "{}").toFile());
    // Written by another version of glassboxScan: the format line does not match.
    task.getSourcesSnapshotFile()
        .set(Files.writeString(dir.resolve("test.snapshot"), "x\nformat=0\n").toFile());
    task.getProjectDirectory().set(dir.toFile());
    task.getOutputDirectory().set(dir.resolve("out").toFile());
    task.getReplacementsFile().set(dir.resolve("test.replaced").toFile());
    task.getFingerprintFile().set(dir.resolve("test.fingerprint").toFile());
    task.getAccessFile().set(dir.resolve("test.access").toFile());
    task.getReportFile().set(dir.resolve("test.json").toFile());

    assertThatThrownBy(task::transform)
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("GlassBox: the test sources snapshot of glassboxScan is unreadable");
    assertThat(dir.resolve("test.json")).exists();
    assertThat(dir.resolve("test.fingerprint")).doesNotExist();
  }
}
