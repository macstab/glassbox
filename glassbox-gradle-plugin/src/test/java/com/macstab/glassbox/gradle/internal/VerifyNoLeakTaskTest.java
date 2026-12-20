/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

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
  void onlyAnArchiveWithANotCheckedFindingIsAskedWhetherItHasAnythingToMiss() {
    Path tar = dir.resolve("app.tar");
    Path other = dir.resolve("other.tar");
    AtomicInteger asked = new AtomicInteger();
    builtArchives.record(tar.toFile(), () -> false);
    builtArchives.record(
        other.toFile(),
        () -> {
          asked.incrementAndGet();
          return false;
        });
    List<Diagnostic> leaks =
        List.of(new Diagnostic(RuleId.GB0603, Severity.WARN, "app.tar", "not checked"));

    assertThat(VerifyNoLeakTask.quietArchives(leaks, List.of(tar, other), builtArchives))
        .containsExactly(tar);
    assertThat(asked).hasValue(0);
  }

  @Test
  void aFileNameSharedWithAnArchiveThatIsNotQuietIsNotQuiet() {
    Path leftOver = dir.resolve("old/shop-1.0.0.tar");
    Path built = dir.resolve("build/shop-1.0.0.tar");
    Path other = dir.resolve("build/other.tar");

    assertThat(
            VerifyNoLeakTask.quietNames(List.of(leftOver, built, other), List.of(leftOver, other)))
        .containsExactly("other.tar");
    assertThat(
            VerifyNoLeakTask.quietNames(List.of(leftOver, built, other), List.of(leftOver, built)))
        .containsExactly("shop-1.0.0.tar");
  }

  @Test
  void withoutAReportNothingWasWarned() {
    assertThat(task.lastRunWarned()).isFalse();
  }

  @Test
  void aReportWithoutFindingsWarnedNothing() throws IOException {
    report("[]");

    assertThat(task.lastRunWarned()).isFalse();
  }

  @Test
  void aReportWithOtherFindingsOnlyWarnedNothing() throws IOException {
    report("[{\"rule\":\"GB0602\",\"severity\":\"WARN\",\"entry\":\"a.jar\",\"message\":\"m\"}]");

    assertThat(task.lastRunWarned()).isFalse();
  }

  @Test
  void aReportWithANotCheckedFindingWarned() throws IOException {
    report("[{\"rule\":\"GB0603\",\"severity\":\"WARN\",\"entry\":\"a.tar\",\"message\":\"m\"}]");

    assertThat(task.lastRunWarned()).isTrue();
  }

  @Test
  void aReportWithAnotherVersionOfAClassWarned() throws IOException {
    report("[{\"rule\":\"GB0604\",\"severity\":\"WARN\",\"entry\":\"a.jar\",\"message\":\"m\"}]");

    assertThat(task.lastRunWarned()).isTrue();
  }

  @Test
  void aReportOfAnotherShapeWarnedNothing() throws IOException {
    Files.writeString(report, "[]");

    assertThat(task.lastRunWarned()).isFalse();
  }

  @Test
  void aReportWithoutALeaksListOrWithNonEntriesWarnedNothing() throws IOException {
    Files.writeString(report, "{\"format\":1}");
    assertThat(task.lastRunWarned()).isFalse();

    report("[\"GB0603\"]");
    assertThat(task.lastRunWarned()).isFalse();
  }

  @Test
  void anUnreadableReportMustRunAgain() throws IOException {
    Files.writeString(report, "{not json");

    assertThat(task.lastRunWarned()).isTrue();
  }

  @Test
  void withoutAReportNoExactCopyOnlyArchiveIsBuiltNow() {
    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isFalse();
  }

  @Test
  void anExactCopyOnlyArchiveOfTheLastRunThatIsBuiltNowMustBeCheckedAgain() throws IOException {
    Path tar = dir.resolve("build/dist.tar");
    Files.writeString(
        report,
        "{\"format\":1,\"exactCopyOnly\":[\"" + tar.toString().replace("\\", "\\\\") + "\"]}");

    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isFalse();

    builtArchives.record(tar.toFile(), () -> false);

    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isTrue();
  }

  @Test
  void aReportOfAnotherShapeOrWithoutAnExactCopyOnlyListNamesNoArchiveBuiltNow()
      throws IOException {
    Files.writeString(report, "[]");
    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isFalse();

    Files.writeString(report, "{\"format\":1,\"exactCopyOnly\":\"dist.tar\"}");
    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isFalse();
  }

  @Test
  void anUnreadableReportMeansAnExactCopyOnlyArchiveMayBeBuiltNow() throws IOException {
    Files.writeString(report, "{not json");

    assertThat(task.exactCopyOnlyArchiveIsBuiltNow()).isTrue();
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
