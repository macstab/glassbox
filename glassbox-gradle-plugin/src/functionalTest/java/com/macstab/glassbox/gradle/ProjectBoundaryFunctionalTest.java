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
 * The aggregate verification looks at the archive tasks of its own project only: it never walks the
 * task dependencies of another project or of an included build, which Gradle only allows while
 * holding that project's lock.
 */
class ProjectBoundaryFunctionalTest {

  @TempDir Path dir;

  private FixtureProject twoProjects() {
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
            dependencies { implementation(project(":lib")) }
            publishing {
                publications { create<MavenPublication>("maven") { from(components["java"]) } }
                repositories { maven { url = uri(rootProject.layout.buildDirectory.dir("repo")) } }
            }
            """)
        .file(
            "app/src/main/java/com/acme/app/Main.java",
            "package com.acme.app; public class Main { com.acme.lib.Thing thing; }\n");
  }

  private void assertAppVerifiedAndPublished(BuildResult result) throws IOException {
    assertThat(result.task(":app:verifyGlassBoxNoLeak").getOutcome())
        .isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":app:publish").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // The leak check really ran over app's own jar.
    assertThat(Files.readString(dir.resolve("app/build/glassbox/reports/leaks.json")))
        .contains("app-1.0.jar");
    assertThat(dir.resolve("build/repo/com/acme/app/1.0/app-1.0.jar")).isRegularFile();
  }

  @Test
  void aProjectDependencyIsVerifiedAndPublishedUnderParallelExecution() throws IOException {
    FixtureProject project = twoProjects().write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, ":app:check", ":app:publish", "--parallel").build();

    assertAppVerifiedAndPublished(result);
  }

  @Test
  void aProjectDependencyIsVerifiedAndPublishedUnderParallelExecutionAndTheConfigurationCache()
      throws IOException {
    FixtureProject project = twoProjects().write();

    BuildResult stored =
        project
            .runner(
                CURRENT_GRADLE, ":app:check", ":app:publish", "--parallel", "--configuration-cache")
            .build();
    assertAppVerifiedAndPublished(stored);
    assertThat(stored.getOutput()).contains("Configuration cache entry stored");

    BuildResult reused =
        project
            .runner(
                CURRENT_GRADLE,
                ":app:check",
                ":app:publish",
                "--parallel",
                "--configuration-cache",
                "--rerun-tasks")
            .build();
    assertAppVerifiedAndPublished(reused);
    assertThat(reused.getOutput()).contains("Reusing configuration cache");
  }

  private FixtureProject withIncludedBuild() {
    return FixtureProject.in(dir)
        .settings("includeBuild(\"inc\")")
        .build("dependencies { implementation(\"com.inc:inc:1.0\") }")
        .file("inc/settings.gradle.kts", "rootProject.name = \"inc\"\n")
        .file(
            "inc/build.gradle.kts",
            """
            plugins { java }
            group = "com.inc"
            version = "1.0"
            tasks.withType<JavaCompile>().configureEach { options.release = 17 }
            """)
        .file("inc/src/main/java/com/inc/Util.java", "package com.inc; public class Util {}\n");
  }

  @Test
  void anIncludedBuildDependencyIsVerified() {
    FixtureProject project = withIncludedBuild().write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").build();

    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void anIncludedBuildDependencyIsVerifiedUnderTheConfigurationCache() {
    FixtureProject project = withIncludedBuild().write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check", "--configuration-cache").build();

    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).contains("Configuration cache entry stored");
  }
}
