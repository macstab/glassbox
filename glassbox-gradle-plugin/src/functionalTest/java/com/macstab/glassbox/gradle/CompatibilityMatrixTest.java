/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Builds the fixture with every supported Gradle version, every consumer toolchain and with the
 * configuration cache on and off.
 *
 * <p>Toolchains: the LTS releases, the latest GA release and the newest early-access JDK. The
 * Gradle daemon runs on the toolchain JDK up to the newest LTS that the Gradle version supports
 * (Java 21 for Gradle 8.x, Java 25 for Gradle 9.x); newer toolchains only compile and run the
 * consumer's code.
 */
@Execution(ExecutionMode.CONCURRENT)
class CompatibilityMatrixTest {

  static List<Arguments> matrix() {
    List<Arguments> cells = new ArrayList<>();
    for (String gradle : FixtureProject.gradleVersions()) {
      for (int toolchain : FixtureProject.toolchains()) {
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
    int daemon = gradle.startsWith("8.") ? Math.min(toolchain, 21) : Math.min(toolchain, 25);
    FixtureProject project = FixtureProject.in(dir).toolchain(toolchain).daemonJdk(daemon).write();
    String cacheFlag = configurationCache ? "--configuration-cache" : "--no-configuration-cache";

    BuildResult result =
        FixtureProject.buildConcurrently(project.runner(gradle, "build", cacheFlag));

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    if (configurationCache) {
      BuildResult again =
          FixtureProject.buildConcurrently(project.runner(gradle, "build", cacheFlag));
      assertThat(again.getOutput()).contains("Configuration cache entry reused");
      assertThat(again.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    }
  }
}
