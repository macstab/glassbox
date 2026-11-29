/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Builds the fixture with every supported Gradle version, every consumer toolchain and with the
 * configuration cache on and off.
 *
 * <p>The Gradle daemon runs on the toolchain JDK where the Gradle version supports it; Gradle 8.x
 * cannot run on Java 25, so its daemon uses Java 21.
 */
class CompatibilityMatrixTest {

  static List<Arguments> matrix() {
    List<Arguments> cells = new ArrayList<>();
    for (String gradle : FixtureProject.gradleVersions()) {
      for (int toolchain : new int[] {17, 21, 25}) {
        for (boolean configurationCache : new boolean[] {false, true}) {
          cells.add(Arguments.of(gradle, toolchain, configurationCache));
        }
      }
    }
    return cells;
  }

  @ParameterizedTest(name = "Gradle {0}, toolchain {1}, configuration cache {2}")
  @MethodSource("matrix")
  void buildsTestsAndVerifiesTheArtifacts(
      String gradle, int toolchain, boolean configurationCache, @TempDir Path dir) {
    int daemon = gradle.startsWith("8.") ? Math.min(toolchain, 21) : toolchain;
    FixtureProject project = FixtureProject.in(dir).toolchain(toolchain).daemonJdk(daemon).write();
    String cacheFlag = configurationCache ? "--configuration-cache" : "--no-configuration-cache";

    BuildResult result = project.runner(gradle, "build", cacheFlag).build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    if (configurationCache) {
      BuildResult again = project.runner(gradle, "build", cacheFlag).build();
      assertThat(again.getOutput()).contains("Configuration cache entry reused");
      assertThat(again.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    }
  }
}
