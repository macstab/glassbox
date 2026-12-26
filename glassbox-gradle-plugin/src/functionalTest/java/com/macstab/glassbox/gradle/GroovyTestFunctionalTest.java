/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The Groovy compile task of a suite sees the opened classes, as its Java compile task does. */
class GroovyTestFunctionalTest {

  @TempDir Path dir;

  @Test
  void aStaticallyCompiledGroovyTestCallsAMemberOpenedByGlassBox() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("groovy")
            .build(
                """
                dependencies { testImplementation("org.apache.groovy:groovy:4.0.26") }
                """)
            .file(
                "src/test/groovy/com/acme/shop/pricing/GroovyPriceTest.groovy",
                """
                package com.acme.shop.pricing

                import com.acme.shop.PriceCalculator
                import groovy.transform.CompileStatic
                import org.junit.jupiter.api.Test

                import static org.junit.jupiter.api.Assertions.assertEquals

                @CompileStatic
                class GroovyPriceTest {
                  @Test
                  void privateMethod() {
                    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN))
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":compileTestGroovy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aStaticallyCompiledGroovyTestSeesTheJavaHelperOfItsOwnSuite() {
    BuildResult result = runGroovyTestUsingJavaHelper("@groovy.transform.CompileStatic");

    assertThat(result.task(":compileTestGroovy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aDynamicGroovyTestSeesTheJavaHelperOfItsOwnSuite() {
    BuildResult result = runGroovyTestUsingJavaHelper("");

    assertThat(result.task(":compileTestGroovy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  private BuildResult runGroovyTestUsingJavaHelper(String annotation) {
    return FixtureProject.in(dir)
        .plugins("groovy")
        .build(GROOVY_DEPENDENCY)
        .file(
            "src/test/java/com/acme/shop/Helper.java",
            "package com.acme.shop; public class Helper { public static int one() { return 1; } }\n")
        .file(
            "src/test/groovy/com/acme/shop/HelperUserTest.groovy",
            """
            package com.acme.shop
            import org.junit.jupiter.api.Test
            import static org.junit.jupiter.api.Assertions.assertEquals
            %s
            class HelperUserTest {
              @Test
              void usesHelper() { assertEquals(1, Helper.one()) }
            }
            """
                .formatted(annotation))
        .write()
        .runner(CURRENT_GRADLE, "test")
        .build();
  }

  private static final String GROOVY_DEPENDENCY =
      """
      dependencies { testImplementation("org.apache.groovy:groovy:4.0.26") }
      """;

  @Test
  void aGroovyTestThatDeclaresGlassBoxForIsReportedAsIgnored() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("groovy")
            .build(GROOVY_DEPENDENCY)
            .file(
                "src/test/groovy/com/acme/shop/DeclaringTest.groovy",
                """
                package com.acme.shop

                import com.macstab.glassbox.api.GlassBoxFor

                @GlassBoxFor(typeName = "java.lang.String", reason = "r")
                class DeclaringTest {
                }
                """)
            .file(
                "src/test/groovy/com/acme/shop/QualifiedTest.groovy",
                """
                package com.acme.shop

                @com.macstab.glassbox.api.GlassBoxFor(typeName = "java.lang.String", reason = "r")
                class QualifiedTest {
                }
                """)
            .file(
                "src/test/groovy/com/acme/shop/PlainTest.groovy",
                """
                package com.acme.shop

                class PlainTest {
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();

    assertThat(result.getOutput())
        .contains("src/test/groovy/com/acme/shop/DeclaringTest.groovy")
        .contains("src/test/groovy/com/acme/shop/QualifiedTest.groovy")
        .contains("@GlassBoxFor is read from Java sources only")
        .doesNotContain("PlainTest.groovy");
  }

  @Test
  void aGroovyTestWithoutGlassBoxForIsNotReported() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("groovy")
            .build(GROOVY_DEPENDENCY)
            .file(
                "src/test/groovy/com/acme/shop/PlainTest.groovy",
                """
                package com.acme.shop

                class PlainTest {
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();

    assertThat(result.getOutput()).doesNotContain("read from Java sources only");
  }
}
