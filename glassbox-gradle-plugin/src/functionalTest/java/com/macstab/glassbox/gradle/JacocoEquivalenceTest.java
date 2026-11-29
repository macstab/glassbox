/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Line coverage with GlassBox is identical to the same build without GlassBox. */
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
      """;

  @TempDir Path dir;

  @Test
  void lineCoverageIsIdenticalWithAndWithoutGlassBox() throws IOException {
    FixtureProject with =
        FixtureProject.in(dir.resolve("with"))
            .plugins("jacoco")
            .build(JACOCO)
            .file("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", PUBLIC_API_TEST)
            .write();
    FixtureProject without =
        FixtureProject.in(dir.resolve("without"))
            .withoutGlassBox()
            .plugins("jacoco")
            .build(JACOCO)
            .file("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", PUBLIC_API_TEST)
            .write();

    with.runner(CURRENT_GRADLE, "test", "jacocoTestReport").build();
    without.runner(CURRENT_GRADLE, "test", "jacocoTestReport").build();

    String withCoverage = lineCounter(with.dir());
    String withoutCoverage = lineCounter(without.dir());
    assertThat(withCoverage).isEqualTo(withoutCoverage);
    assertThat(withCoverage).doesNotContain("covered=\"0\"");
  }

  private static String lineCounter(Path project) throws IOException {
    String xml =
        Files.readString(project.resolve("build/reports/jacoco/test/jacocoTestReport.xml"));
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
