/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An archive GlassBox cannot read (a tar) is "not checked" ({@code GB0603}). Its own task drops the
 * finding only when it knows nothing GlassBox wrote went into it; {@code verifyGlassBoxNoLeak}
 * drops it only on that word, never on the archive being a task output.
 */
class NotCheckedArchiveFunctionalTest {

  private static final String STAGED_TAR =
      """
      tasks.register<Sync>("stage") {
          from(tasks.named("glassboxClasses"))
          into(layout.buildDirectory.dir("staging"))
      }
      tasks.register<Tar>("stagedTar") {
          archiveClassifier = "staged"
          from(tasks.named("stage"))
          // Archive tasks are not cached by default ("not worth caching").
          outputs.cacheIf { true }
      }
      tasks.assemble { dependsOn("stagedTar") }
      """;

  private static final String REPORT = "build/glassbox/reports/leaks.json";

  @TempDir Path dir;

  private String report() throws IOException {
    return Files.readString(dir.resolve(REPORT));
  }

  @Test
  void aTarOfCopiedOpenedClassesIsReportedByTheAggregateCheck() throws IOException {
    FixtureProject project = FixtureProject.in(dir).build(STAGED_TAR).write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":stagedTar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(report()).contains("GB0603").contains("shop-1.0.0-staged.tar");
  }

  @Test
  void anUpToDateTarOfCopiedOpenedClassesIsStillReported() throws IOException {
    FixtureProject project = FixtureProject.in(dir).build(STAGED_TAR).write();
    project.runner(CURRENT_GRADLE, "build").build();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":stagedTar").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).contains("[GB0603]").contains("shop-1.0.0-staged.tar");
    assertThat(report()).contains("GB0603").contains("shop-1.0.0-staged.tar");
  }

  @Test
  void aTarFromTheBuildCacheOfCopiedOpenedClassesIsStillReported() throws IOException {
    FixtureProject project = FixtureProject.in(dir).build(STAGED_TAR).write();
    project.runner(CURRENT_GRADLE, "--build-cache", "stagedTar").build();
    Files.delete(dir.resolve("build/distributions/shop-1.0.0-staged.tar"));

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "--build-cache", "stagedTar", "verifyGlassBoxNoLeak")
            .build();

    assertThat(result.task(":stagedTar").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(result.getOutput()).contains("[GB0603]").contains("shop-1.0.0-staged.tar");
    assertThat(report()).contains("GB0603").contains("shop-1.0.0-staged.tar");
  }

  @Test
  void aTarOfTheOriginalCompilerOutputStaysQuiet() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Tar>("classesTar") {
                    archiveClassifier = "classes"
                    from(sourceSets.main.get().output)
                }
                tasks.assemble { dependsOn("classesTar") }
                """)
            .file(
                "src/main/java/com/acme/shop/Plain.java",
                "package com.acme.shop; public class Plain {}\n")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":classesTar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).doesNotContain("[GB0603]");
    assertThat(report()).doesNotContain("GB0603");
  }

  @Test
  void theApplicationDistributionTarStaysQuietInTheAggregateCheck() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("application")
            .build("application { mainClass = \"com.acme.shop.PriceCalculator\" }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":distTar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).doesNotContain("[GB0603]");
    assertThat(report()).doesNotContain("GB0603");
  }

  private static final String APPLICATION =
      "application { mainClass = \"com.acme.shop.PriceCalculator\" }";

  private static final String CACHED_DIST_TAR =
      """
      tasks.named("distTar") { outputs.cacheIf { true } }
      """;

  @Test
  void anUpToDateDistributionTarStaysQuietWhileTheAggregateCheckRuns() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir).plugins("application").build(APPLICATION).write();
    project.runner(CURRENT_GRADLE, "build", "distTar").build();
    // Not up to date, so it runs again and reads the archives of this build.
    Files.delete(dir.resolve("build/glassbox/reports/leaks.json"));

    BuildResult result = project.runner(CURRENT_GRADLE, "build", "distTar").build();

    assertThat(result.task(":distTar").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).doesNotContain("[GB0603]");
    assertThat(report()).doesNotContain("GB0603");
  }

  @Test
  void aCachedDistributionTarStaysQuietWhileTheAggregateCheckRuns() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("application")
            .build(APPLICATION + "\n" + CACHED_DIST_TAR)
            .write();
    project.runner(CURRENT_GRADLE, "--build-cache", "distTar").build();
    Files.delete(dir.resolve("build/distributions/shop-1.0.0.tar"));

    BuildResult result =
        project.runner(CURRENT_GRADLE, "--build-cache", "distTar", "verifyGlassBoxNoLeak").build();

    assertThat(result.task(":distTar").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).doesNotContain("[GB0603]");
    assertThat(report()).doesNotContain("GB0603");
  }

  @Test
  void aLeftOverTarGetsNoNotCheckedFindingAndDoesNotForceReruns() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir).plugins("application").build(APPLICATION).write();
    project.runner(CURRENT_GRADLE, "build").build();
    Files.writeString(
        dir.resolve("src/main/java/com/acme/shop/Extra.java"),
        "package com.acme.shop; public class Extra {}\n");

    BuildResult first = project.runner(CURRENT_GRADLE, "check").build();
    BuildResult second = project.runner(CURRENT_GRADLE, "check").build();

    assertThat(first.task(":distTar")).isNull();
    assertThat(first.getOutput()).doesNotContain("[GB0603]");
    assertThat(report()).doesNotContain("GB0603").contains("shop-1.0.0.tar");
    assertThat(second.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
  }
}
