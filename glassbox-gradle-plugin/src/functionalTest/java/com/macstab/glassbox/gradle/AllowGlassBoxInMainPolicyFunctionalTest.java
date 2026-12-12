/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The IDEs read {@code policy.json}, so {@code allowGlassBoxInMain} has to reach it as the severity
 * of GB0212, with the precedence the build itself uses: the DSL, then {@code -P}, then the
 * environment variable.
 */
class AllowGlassBoxInMainPolicyFunctionalTest {

  private static final String VARIABLE = "GLASSBOX_ALLOW_GLASSBOX_IN_MAIN";
  private static final Pattern GB0212_WARN = Pattern.compile("\"GB0212\"\\s*:\\s*\"WARN\"");
  private static final Pattern GB0212_NONE = Pattern.compile("\"GB0212\"\\s*:\\s*\"NONE\"");

  @TempDir Path dir;

  @Test
  void theDslValueWritesGb0212AsAWarning() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir).build("glassbox { allowGlassBoxInMain = true }").write();

    project.runner(CURRENT_GRADLE, "glassboxPolicy").build();

    assertThat(policy()).containsPattern(GB0212_WARN);
  }

  @Test
  void thePropertyWritesGb0212AsAWarning() throws IOException {
    FixtureProject project = FixtureProject.in(dir).build("").write();

    project.runner(CURRENT_GRADLE, "glassboxPolicy", "-Pglassbox.allowGlassBoxInMain=true").build();

    assertThat(policy()).containsPattern(GB0212_WARN);
  }

  @Test
  void theEnvironmentVariableIsAnInputOfThePolicyTask() throws IOException {
    FixtureProject project = FixtureProject.in(dir).build("").write();

    BuildResult plain = project.runner(CURRENT_GRADLE, "glassboxPolicy").build();
    assertThat(policy()).doesNotContainPattern(GB0212_WARN);
    BuildResult allowed =
        project
            .runner(CURRENT_GRADLE, "glassboxPolicy")
            .withEnvironment(environment("true"))
            .build();
    assertThat(policy()).containsPattern(GB0212_WARN);
    BuildResult plainAgain = project.runner(CURRENT_GRADLE, "glassboxPolicy").build();

    assertThat(plain.task(":glassboxPolicy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(allowed.task(":glassboxPolicy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(plainAgain.task(":glassboxPolicy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(policy()).doesNotContainPattern(GB0212_WARN);
  }

  @Test
  void anExplicitFalseInTheDslBeatsTheEnvironmentVariable() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir).build("glassbox { allowGlassBoxInMain = false }").write();

    project.runner(CURRENT_GRADLE, "glassboxPolicy").withEnvironment(environment("true")).build();

    assertThat(policy()).doesNotContainPattern(GB0212_WARN);
  }

  @Test
  void anExplicitFalsePropertyBeatsTheEnvironmentVariableAndTheDslBeatsTheProperty()
      throws IOException {
    FixtureProject project = FixtureProject.in(dir).build("").write();

    project
        .runner(CURRENT_GRADLE, "glassboxPolicy", "-Pglassbox.allowGlassBoxInMain=false")
        .withEnvironment(environment("true"))
        .build();
    assertThat(policy()).doesNotContainPattern(GB0212_WARN);

    FixtureProject dsl =
        FixtureProject.in(dir).build("glassbox { allowGlassBoxInMain = true }").write();
    dsl.runner(CURRENT_GRADLE, "glassboxPolicy", "-Pglassbox.allowGlassBoxInMain=false").build();
    assertThat(policy()).containsPattern(GB0212_WARN);
  }

  @Test
  void aUserSeverityNoneStaysNoneWhenAllowed() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("glassbox { allowGlassBoxInMain = true; severity(\"GB0212\", \"none\") }")
            .write();

    project.runner(CURRENT_GRADLE, "glassboxPolicy").build();

    assertThat(policy()).containsPattern(GB0212_NONE);
  }

  private String policy() throws IOException {
    return Files.readString(dir.resolve("build/glassbox/policy.json"));
  }

  private static Map<String, String> environment(String value) {
    Map<String, String> environment = new HashMap<>(System.getenv());
    environment.put(VARIABLE, value);
    return environment;
  }
}
