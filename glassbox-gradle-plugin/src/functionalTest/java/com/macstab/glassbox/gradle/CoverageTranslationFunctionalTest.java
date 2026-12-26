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
 * The JaCoCo execution data of a suite that ran on the opened classes is translated to the original
 * classes after the test task; where nothing is to translate, or the data cannot be, the build says
 * so or leaves the task alone.
 */
class CoverageTranslationFunctionalTest {

  private static final String PUBLIC_API_TEST =
      """
      package com.acme.shop.pricing;

      import static org.junit.jupiter.api.Assertions.assertEquals;

      import com.acme.shop.PriceCalculator;
      import java.math.BigDecimal;
      import org.junit.jupiter.api.Test;

      class PriceCalculatorTest {
        @Test
        void price() {
          assertEquals(new BigDecimal("9.0"), new PriceCalculator().price("EUR", BigDecimal.TEN));
        }
      }
      """;

  private static final String TRANSLATED = "GlassBox: translated";

  @TempDir Path dir;

  @Test
  void aTestTaskNotNamedLikeItsSuiteIsTranslatedToo() {
    FixtureProject project =
        fixture(
            """
            tasks.register<Test>("extraTests") {
                useJUnitPlatform()
                testClassesDirs = sourceSets["test"].output.classesDirs
                classpath = sourceSets["test"].runtimeClasspath
            }
            """);

    BuildResult result = project.runner(CURRENT_GRADLE, "extraTests", "--info").build();

    assertThat(result.task(":extraTests").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).contains(TRANSLATED);
  }

  @Test
  void aSuiteWithoutJacocoDataIsNotTranslated() {
    FixtureProject project =
        fixture(
            """
            if (providers.gradleProperty("noJacoco").isPresent) {
                tasks.test { extensions.configure<JacocoTaskExtension> { isEnabled = false } }
            }
            """);

    BuildResult withJacoco = project.runner(CURRENT_GRADLE, "test", "--info").build();
    BuildResult withoutJacoco =
        project.runner(CURRENT_GRADLE, "test", "--info", "-PnoJacoco", "--rerun").build();

    assertThat(withJacoco.getOutput()).contains(TRANSLATED);
    assertThat(withoutJacoco.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(withoutJacoco.getOutput()).doesNotContain(TRANSLATED);
  }

  @Test
  void executionDataThatCannotBeTranslatedFailsTheTestTaskNamingTheFile() {
    // Overwrites the agent's file between the tests and the translation, which is the last action
    // of
    // the task: the plugin's own action is the one in front of which this one is inserted.
    FixtureProject project =
        fixture(
            """
            gradle.taskGraph.whenReady {
                val test = tasks.test.get()
                test.actions.add(test.actions.size - 1, Action<Task> {
                    test.extensions.getByType<JacocoTaskExtension>().destinationFile!!
                        .writeText("this is not execution data")
                })
            }
            """);

    BuildResult result = project.runner(CURRENT_GRADLE, "test").buildAndFail();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput())
        .contains("GlassBox: Cannot translate the JaCoCo execution data")
        .contains("not JaCoCo execution data");
  }

  @Test
  void anOriginalClassThatChangesWhileTheOpenedBytesStayTheSameIsCoveredAgain() throws IOException {
    // @GlassBox private -> protected: both open to the same public bytes, so the test task's own
    // inputs stay equal, yet the execution data must be translated to the new original's id.
    FixtureProject project = fixture("tasks.jacocoTestReport { reports { csv.required = true } }");
    Path source = dir.resolve("src/main/java/com/acme/shop/PriceCalculator.java");
    project.runner(CURRENT_GRADLE, "test", "jacocoTestReport").build();
    Files.writeString(
        source,
        Files.readString(source)
            .replace("private BigDecimal applyDiscount", "protected BigDecimal applyDiscount"));

    BuildResult result = project.runner(CURRENT_GRADLE, "test", "jacocoTestReport").build();

    assertThat(result.task(":test").getOutcome()).isNotEqualTo(TaskOutcome.UP_TO_DATE);
    String row =
        Files.readAllLines(dir.resolve("build/reports/jacoco/test/jacocoTestReport.csv")).stream()
            .filter(line -> line.contains(",PriceCalculator,"))
            .findFirst()
            .orElseThrow();
    assertThat(row.split(",")[4]).as("covered instructions in " + row).isNotEqualTo("0");
  }

  private FixtureProject fixture(String buildScript) {
    return FixtureProject.in(dir)
        .plugins("jacoco")
        .build(buildScript)
        .file("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", PUBLIC_API_TEST)
        .write();
  }
}
