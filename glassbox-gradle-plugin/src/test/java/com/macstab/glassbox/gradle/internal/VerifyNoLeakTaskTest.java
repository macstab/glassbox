/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VerifyNoLeakTaskTest {

  @TempDir Path dir;

  private VerifyNoLeakTask task;
  private Path report;
  private ArchivesBuiltInThisBuild builtArchives;

  @BeforeEach
  void task() {
    Project project = ProjectBuilder.builder().withProjectDir(dir.toFile()).build();
    report = dir.resolve("leaks.json");
    builtArchives =
        project
            .getGradle()
            .getSharedServices()
            .registerIfAbsent("built", ArchivesBuiltInThisBuild.class, spec -> {})
            .get();
    task = project.getTasks().register("verify", VerifyNoLeakTask.class).get();
    task.getReportFile().set(report.toFile());
    task.getBuiltArchives().set(builtArchives);
  }

  private void report(String leaks) throws IOException {
    Files.writeString(
        report, "{\"format\":1,\"artifacts\":[],\"exactCopyOnly\":[],\"leaks\":" + leaks + "}");
  }

  @Test
  void withoutAReportNothingWasWarned() {
    assertThat(task.lastRunWarnedNotChecked()).isFalse();
  }

  @Test
  void aReportWithoutFindingsWarnedNothing() throws IOException {
    report("[]");

    assertThat(task.lastRunWarnedNotChecked()).isFalse();
  }

  @Test
  void aReportWithOtherFindingsOnlyWarnedNothingNotChecked() throws IOException {
    report("[{\"rule\":\"GB0602\",\"severity\":\"WARN\",\"entry\":\"a.jar\",\"message\":\"m\"}]");

    assertThat(task.lastRunWarnedNotChecked()).isFalse();
  }

  @Test
  void aReportWithANotCheckedFindingWarned() throws IOException {
    report("[{\"rule\":\"GB0603\",\"severity\":\"WARN\",\"entry\":\"a.tar\",\"message\":\"m\"}]");

    assertThat(task.lastRunWarnedNotChecked()).isTrue();
  }

  @Test
  void aReportOfAnotherShapeWarnedNothing() throws IOException {
    Files.writeString(report, "[]");

    assertThat(task.lastRunWarnedNotChecked()).isFalse();
  }

  @Test
  void aReportWithoutALeaksListOrWithNonEntriesWarnedNothing() throws IOException {
    Files.writeString(report, "{\"format\":1}");
    assertThat(task.lastRunWarnedNotChecked()).isFalse();

    report("[\"GB0603\"]");
    assertThat(task.lastRunWarnedNotChecked()).isFalse();
  }

  @Test
  void anUnreadableReportMustRunAgain() throws IOException {
    Files.writeString(report, "{not json");

    assertThat(task.lastRunWarnedNotChecked()).isTrue();
  }

  @Test
  void anArchiveOfThisBuildHasNothingToMissOnlyWhenNothingOfGlassBoxWentIntoIt() {
    Path tar = dir.resolve("build/dist.tar");
    Path staged = dir.resolve("build/staged.tar");
    assertThat(builtArchives.hasNothingToMiss(tar)).isFalse();

    builtArchives.record(tar.toFile(), () -> false);
    builtArchives.record(staged.toFile(), () -> true);

    assertThat(builtArchives.hasNothingToMiss(tar)).isTrue();
    assertThat(builtArchives.hasNothingToMiss(staged)).isFalse();
    assertThat(builtArchives.hasNothingToMiss(dir.resolve("build/other.tar"))).isFalse();
    assertThat(builtArchives.isBuilt(tar)).isTrue();
    assertThat(builtArchives.isBuilt(dir.resolve("build/other.tar"))).isFalse();
  }
}
