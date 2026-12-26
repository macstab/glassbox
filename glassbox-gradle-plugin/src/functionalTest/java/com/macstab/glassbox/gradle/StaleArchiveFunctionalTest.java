/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An archive that this build did not produce is only checked for an exact opened class: against the
 * current compiler output, an older copy of a class that was narrowed since looks exactly like a
 * widened one, so the widening rule would fail the build on a file nobody asked for.
 */
class StaleArchiveFunctionalTest {

  private static final String WIDENED_SOURCE =
      """
      package com.acme.shop;

      public class Counter {
        public int x;
      }
      """;

  private static final String NARROWED_SOURCE =
      """
      package com.acme.shop;

      import com.macstab.glassbox.GlassBox;

      public class Counter {
        @GlassBox("test") private int x;
      }
      """;

  private static final String FAT_JAR =
      """
      tasks.register<Jar>("fatJar") {
          archiveClassifier = "fat"
          from(sourceSets.main.get().output)
          // Archive tasks are not cached by default ("not worth caching").
          outputs.cacheIf { true }
      }
      """;

  private static final String BUILT_IN_FULL =
      "archives built in this build, checked in full: [shop-1.0.0-fat.jar, shop-1.0.0.jar]";

  private static final String LEFT_OVER =
      "archives left over from earlier builds, checked for exact opened copies only:"
          + " [shop-1.0.0-fat.jar]";

  @TempDir Path dir;

  private FixtureProject project() {
    return FixtureProject.in(dir)
        .build(FAT_JAR)
        .file("src/main/java/com/acme/shop/Counter.java", WIDENED_SOURCE);
  }

  private void narrow() throws IOException {
    Files.writeString(dir.resolve("src/main/java/com/acme/shop/Counter.java"), NARROWED_SOURCE);
  }

  @Test
  void anArchiveFromAnEarlierBuildWithAClassNarrowedSinceIsNoLeak() throws IOException {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "fatJar").build();
    narrow();

    BuildResult result = project.runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak", "--info").build();

    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":fatJar")).isNull();
    assertThat(result.getOutput()).doesNotContain("[GB0601]").contains(LEFT_OVER);
  }

  @Test
  void anArchiveThatIsUpToDateInThisBuildCountsAsBuiltInThisBuild() {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "fatJar", "verifyGlassBoxNoLeak").build();

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "fatJar", "verifyGlassBoxNoLeak", "--info", "--rerun")
            .build();

    assertThat(result.task(":fatJar").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(result.getOutput()).contains(BUILT_IN_FULL);
  }

  @Test
  void aVerdictForAnArchiveCheckedAsLeftOverIsNotReusedOnceItIsBuiltInThisBuild() {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "fatJar").build();
    BuildResult leftOver = project.runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak", "--info").build();
    assertThat(leftOver.getOutput()).contains(LEFT_OVER);

    BuildResult result =
        project.runner(CURRENT_GRADLE, "fatJar", "verifyGlassBoxNoLeak", "--info").build();

    assertThat(result.task(":fatJar").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).contains(BUILT_IN_FULL);
  }

  @Test
  void anArchiveRestoredFromTheBuildCacheCountsAsBuiltInThisBuild() throws IOException {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "fatJar", "--build-cache").build();
    deleteRecursively(dir.resolve("build/libs"));

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "fatJar", "verifyGlassBoxNoLeak", "--build-cache", "--info")
            .build();

    assertThat(result.task(":fatJar").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(result.getOutput()).contains(BUILT_IN_FULL);
  }

  @Test
  void theConfigurationCacheKeepsTheDistinction() throws IOException {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "fatJar").build();
    narrow();

    BuildResult stored =
        project
            .runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak", "--configuration-cache", "--info")
            .build();
    BuildResult reused =
        project
            .runner(
                CURRENT_GRADLE,
                "verifyGlassBoxNoLeak",
                "--configuration-cache",
                "--info",
                "--rerun-tasks")
            .build();

    assertThat(stored.getOutput()).contains("Configuration cache entry stored");
    assertThat(reused.getOutput()).contains("Reusing configuration cache");
    assertThat(reused.getOutput()).doesNotContain("[GB0601]").contains(LEFT_OVER);
  }

  private static void deleteRecursively(Path root) throws IOException {
    try (var paths = Files.walk(root)) {
      for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(path);
      }
    }
  }
}
