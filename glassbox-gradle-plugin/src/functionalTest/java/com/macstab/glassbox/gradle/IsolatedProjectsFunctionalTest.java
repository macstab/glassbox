/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Under Isolated Projects a project may neither read the task dependencies of a task nor the tasks
 * of the task graph that other projects created. The verification looks at its own project's tasks
 * only then, and still finds a leak.
 */
class IsolatedProjectsFunctionalTest {

  static Stream<String> gradleVersions() {
    return FixtureProject.gradleVersions().stream();
  }

  private static final String ISOLATED = "-Dorg.gradle.unsafe.isolated-projects=true";

  @TempDir Path dir;

  private FixtureProject twoProjects(String appBuild) {
    String annotationJar = System.getProperty("glassbox.annotationJar").replace('\\', '/');
    return FixtureProject.in(dir)
        .settings("include(\"app\", \"lib\")")
        .file(
            "lib/build.gradle.kts",
            """
            plugins {
                java
                id("com.macstab.glassbox")
            }
            java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
            """)
        .file(
            "lib/src/main/java/com/acme/lib/Thing.java",
            "package com.acme.lib; public class Thing {}\n")
        .file(
            "app/build.gradle.kts",
            """
            plugins {
                java
                `maven-publish`
                id("com.macstab.glassbox")
            }
            group = "com.acme"
            version = "1.0"
            java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
            dependencies {
                implementation(project(":lib"))
                compileOnly(files("%s"))
            }
            publishing {
                publications { create<MavenPublication>("maven") { from(components["java"]) } }
                repositories { maven { url = uri(layout.buildDirectory.dir("repo")) } }
            }
            %s
            """
                .formatted(annotationJar, appBuild))
        .file(
            "app/src/main/java/com/acme/app/Main.java",
            """
            package com.acme.app;

            import com.macstab.glassbox.GlassBox;

            public class Main {
              @GlassBox("exercised by the test") private int count;
              com.acme.lib.Thing thing;
            }
            """);
  }

  @ParameterizedTest(name = "Gradle {0}")
  @MethodSource("gradleVersions")
  void checkTestAndPublishSucceed(String gradle) throws IOException {
    FixtureProject project = twoProjects("").write();

    BuildResult result =
        project
            .runner(gradle, ":app:check", ":lib:check", ":app:test", ":app:publish", ISOLATED)
            .build();

    assertThat(result.task(":app:verifyGlassBoxNoLeak").getOutcome())
        .isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":lib:verifyGlassBoxNoLeak").getOutcome())
        .isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":app:publish").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(Files.readString(dir.resolve("app/build/glassbox/reports/leaks.json")))
        .contains("app-1.0.jar");
  }

  @ParameterizedTest(name = "Gradle {0}")
  @MethodSource("gradleVersions")
  void aLeakIsStillFound(String gradle) {
    FixtureProject project =
        twoProjects(
                """
                tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                }
                tasks.assemble { dependsOn("leakyJar") }
                """)
            .write();

    BuildResult result = project.runner(gradle, ":app:assemble", ISOLATED).buildAndFail();

    assertThat(result.getOutput())
        .contains("[GB0601] app-1.0-leaky.jar!/com/acme/app/Main.class")
        .contains("GlassBox-opened version");
  }

  @ParameterizedTest(name = "Gradle {0}")
  @MethodSource("gradleVersions")
  void aLeakInAPublishedArchiveStillFailsThePublishing(String gradle) {
    FixtureProject project =
        twoProjects(
                """
                val leakyJar = tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                }
                publishing.publications.named<MavenPublication>("maven") { artifact(leakyJar) }
                """)
            .write();

    BuildResult result = project.runner(gradle, ":app:publish", ISOLATED).buildAndFail();

    assertThat(result.getOutput()).contains("[GB0601] app-1.0-leaky.jar!/com/acme/app/Main.class");
  }

  @ParameterizedTest(name = "Gradle {0}")
  @MethodSource("gradleVersions")
  void publishingWithTheVerificationExcludedStillFailsTheBuild(String gradle) {
    FixtureProject project = twoProjects("").write();

    BuildResult result =
        project
            .runner(gradle, ":app:publish", "-x", ":app:verifyGlassBoxNoLeak", ISOLATED)
            .buildAndFail();

    assertThat(result.getOutput())
        .contains(
            "verifyGlassBoxNoLeak was excluded or disabled, but this build publishes an archive");
  }
}
