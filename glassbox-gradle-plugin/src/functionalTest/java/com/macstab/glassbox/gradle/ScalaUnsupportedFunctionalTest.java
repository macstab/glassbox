/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Scala is not supported; a project that applies the scala plugin is told so once. */
class ScalaUnsupportedFunctionalTest {

  private static final String WARNING =
      "GlassBox: Scala is not supported: Scala test code cannot use opened members, and"
          + " @GlassBoxFor in a Java file under a Scala source directory is ignored.";

  @TempDir Path dir;

  @Test
  void aProjectThatAppliesTheScalaPluginGetsOneWarning() {
    BuildResult result =
        FixtureProject.in(dir).plugins("scala").write().runner(CURRENT_GRADLE, "help").build();

    assertThat(result.getOutput()).containsOnlyOnce(WARNING);
  }

  @Test
  void aProjectThatAppliesOnlyTheScalaBasePluginGetsOneWarning() {
    BuildResult result =
        FixtureProject.in(dir)
            .plugins("`scala-base`")
            .write()
            .runner(CURRENT_GRADLE, "help")
            .build();

    assertThat(result.getOutput()).containsOnlyOnce(WARNING);
  }

  @Test
  void aProjectWithoutTheScalaPluginGetsNoWarning() {
    BuildResult result = FixtureProject.in(dir).write().runner(CURRENT_GRADLE, "help").build();

    assertThat(result.getOutput()).doesNotContain("Scala is not supported");
  }
}
