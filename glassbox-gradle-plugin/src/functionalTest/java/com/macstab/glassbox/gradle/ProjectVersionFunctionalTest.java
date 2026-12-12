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
 * The project version is not an input of compilation unless the policy requires {@code until}: a
 * release bump must not recompile a project that never looks at the version.
 */
class ProjectVersionFunctionalTest {

  private static final String VERSION_FROM_PROPERTY =
      "version = providers.gradleProperty(\"shopVersion\").orElse(\"1.0.0\").get()";

  private static final String WITH_UNTIL =
      """
      package com.acme.shop;

      import com.macstab.glassbox.GlassBox;

      public class PriceCalculator {
        @GlassBox(value = "exercised by the test", until = "2.0.0") private int rate;
      }
      """;

  @TempDir Path dir;

  @Test
  void aVersionChangeKeepsTheCompilationUpToDateWhenThePolicyDoesNotRequireUntil()
      throws IOException {
    FixtureProject project = FixtureProject.in(dir).build(VERSION_FROM_PROPERTY).write();

    project.runner(CURRENT_GRADLE, "compileJava", "-PshopVersion=1.0.0").build();
    BuildResult bumped =
        project.runner(CURRENT_GRADLE, "compileJava", "-PshopVersion=1.1.0").build();

    assertThat(bumped.task(":glassboxPolicy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(bumped.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(Files.readString(dir.resolve("build/glassbox/project.version")).strip())
        .isEqualTo("1.1.0");
    assertThat(Files.readString(dir.resolve("build/glassbox/policy.json")))
        .doesNotContain("projectVersion");
  }

  @Test
  void aVersionChangeRecompilesAndChecksUntilWhenThePolicyRequiresIt() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(VERSION_FROM_PROPERTY)
            .build("glassbox { requiredAttributes.set(listOf(\"value\", \"until\")) }")
            .file("src/main/java/com/acme/shop/PriceCalculator.java", WITH_UNTIL)
            .write();

    BuildResult before =
        project.runner(CURRENT_GRADLE, "compileJava", "-PshopVersion=1.9.0").build();
    BuildResult expired =
        project.runner(CURRENT_GRADLE, "compileJava", "-PshopVersion=2.0.0").buildAndFail();

    assertThat(before.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(expired.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(expired.getOutput())
        .contains("[GB0502]")
        .contains("expired: until = 2.0.0, project version is 2.0.0");
  }
}
