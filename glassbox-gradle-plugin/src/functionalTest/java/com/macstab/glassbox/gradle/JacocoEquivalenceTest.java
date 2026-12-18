/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Line coverage with GlassBox is identical to the same build without GlassBox, in the suite's own
 * report and in the aggregated report of {@code jacoco-report-aggregation}, which reads the main
 * classes of the project, never the opened ones.
 */
class JacocoEquivalenceTest {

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

  private static final String JACOCO =
      """
      jacoco { toolVersion = "0.8.16" }
      tasks.jacocoTestReport { reports { xml.required = true } }
      tasks.withType<JacocoReport>().configureEach { reports { xml.required = true } }
      """;

  private static final String PLUGINS = "jacoco\n`jacoco-report-aggregation`";

  @TempDir Path dir;

  @Test
  void lineCoverageIsIdenticalWithAndWithoutGlassBoxInEveryReport() throws IOException {
    FixtureProject with =
        FixtureProject.in(dir.resolve("with"))
            .plugins(PLUGINS)
            .build(JACOCO)
            .file("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", PUBLIC_API_TEST)
            .write();
    FixtureProject without =
        FixtureProject.in(dir.resolve("without"))
            .withoutGlassBox()
            .plugins(PLUGINS)
            .build(JACOCO)
            .file("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", PUBLIC_API_TEST)
            .write();

    String[] tasks = {
      "test", "jacocoTestReport", "testCodeCoverageReport", "--configuration-cache"
    };
    with.runner(CURRENT_GRADLE, tasks).build();
    without.runner(CURRENT_GRADLE, tasks).build();
    // The translation is part of the test task: the translated data is its up-to-date output.
    BuildResult again = with.runner(CURRENT_GRADLE, tasks).build();
    assertThat(again.getOutput()).contains("Configuration cache entry reused");
    assertThat(again.task(":test").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);

    for (String report :
        List.of("test/jacocoTestReport.xml", "testCodeCoverageReport/testCodeCoverageReport.xml")) {
      String withCoverage = lineCounter(with.dir(), report);
      String withoutCoverage = lineCounter(without.dir(), report);
      assertThat(withCoverage).as(report).isEqualTo(withoutCoverage);
      assertThat(withCoverage).as(report).doesNotContain("covered=\"0\"");
    }
  }

  private static String lineCounter(Path project, String report) throws IOException {
    String xml = Files.readString(project.resolve("build/reports/jacoco/" + report));
    Matcher matcher =
        Pattern.compile("<class name=\"com/acme/shop/PriceCalculator\".*?</class>", Pattern.DOTALL)
            .matcher(xml);
    assertThat(matcher.find()).as("PriceCalculator in the JaCoCo report").isTrue();
    Matcher counter =
        Pattern.compile("<counter type=\"LINE\" missed=\"\\d+\" covered=\"\\d+\"/>")
            .matcher(matcher.group());
    String result = "";
    while (counter.find()) {
      result = counter.group();
    }
    return result;
  }
}
