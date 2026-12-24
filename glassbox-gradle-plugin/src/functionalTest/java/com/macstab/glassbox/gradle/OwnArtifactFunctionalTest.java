/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A suite that depends on the project itself gets the project's own artifact, whichever it is: the
 * opened classes go in front of an artifact that is neither the class directories nor the {@code
 * jar} task output (a shadow jar), because that artifact carries the original, unopened classes.
 */
class OwnArtifactFunctionalTest {

  private static final String SHADOW_JAR =
      """
      val shadowJar = tasks.register<Jar>("shadowJar") {
          archiveClassifier = "all"
          from(sourceSets.main.get().output)
      }
      """;

  private static final String REPLACED_RUNTIME_ELEMENTS =
      SHADOW_JAR
          + """
          configurations.runtimeElements {
              outgoing.artifacts.clear()
              outgoing.artifact(shadowJar)
          }
          """;

  private static final String INTEGRATION_TEST =
      """
      package com.acme.shop.it;
      import static org.junit.jupiter.api.Assertions.assertEquals;
      import static org.junit.jupiter.api.Assertions.assertNotNull;
      import com.acme.shop.PriceCalculator;
      import java.math.BigDecimal;
      import org.junit.jupiter.api.Test;
      class OpenedIT {
        @Test void opened() {
          assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
        }
        @Test void resource() {
          assertNotNull(PriceCalculator.class.getResourceAsStream("/app.properties"));
        }
      }
      """;

  @TempDir Path dir;

  @Test
  void aSuiteRequestingTheShadowedVariantCompilesAndRunsAgainstTheOpenedClasses() {
    FixtureProject project =
        project(
            SHADOW_JAR
                + """
                configurations.create("shadowRuntimeElements") {
                    isCanBeResolved = false
                    attributes {
                        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
                        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
                        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
                        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
                    }
                    outgoing.artifact(shadowJar)
                }
                """,
            """
            implementation(project()) {
                attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED)) }
            }
            """);

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aRuntimeElementsArtifactReplacedByAShadowJarStillRunsAgainstTheOpenedClasses() {
    FixtureProject project = project(REPLACED_RUNTIME_ELEMENTS, "implementation(project())");

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void theOwnArtifactWiringWorksWithTheConfigurationCache() {
    FixtureProject project = project(REPLACED_RUNTIME_ELEMENTS, "implementation(project())");

    project
        .runner(CURRENT_GRADLE, "cleanIntegrationTest", "integrationTest", "--configuration-cache")
        .build();
    BuildResult reused =
        project
            .runner(
                CURRENT_GRADLE, "cleanIntegrationTest", "integrationTest", "--configuration-cache")
            .build();

    assertThat(reused.getOutput()).contains("Reusing configuration cache");
    assertThat(reused.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void theMainResourcesOfACustomResourcesDirStayWhenTheOpenedClassesReplaceTheJar() {
    FixtureProject project =
        project(
            """
            sourceSets.main {
                output.setResourcesDir(layout.buildDirectory.dir("custom-resources").get().asFile)
            }
            """,
            "implementation(project())");

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  private FixtureProject project(String script, String suiteDependency) {
    return FixtureProject.in(dir)
        .build(
            script
                + """
                testing {
                    suites {
                        register<JvmTestSuite>("integrationTest") {
                            useJUnitJupiter("6.1.3")
                            dependencies { %s }
                        }
                    }
                }
                glassbox { suites = listOf("test", "integrationTest") }
                """
                    .formatted(suiteDependency))
        .file("src/main/resources/app.properties", "greeting=hello\n")
        .file("src/integrationTest/java/com/acme/shop/it/OpenedIT.java", INTEGRATION_TEST)
        .write();
  }
}
